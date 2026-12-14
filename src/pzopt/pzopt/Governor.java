package pzopt;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.network.GameClient;
import zombie.network.GameServer;

/**
 * The quality governor ({@code governor}, off by default, single player; Minecraft-mods pass 2026-12-11, the idea of
 * ServerCore's dynamic settings and GPUShift's fps presets: settings that follow the load). The mod has several switches
 * that trade something for frame time, each with its own controller or none; this one decides which of them is on.
 *
 * <p>Two signals per frame: the game thread's step without the limiter's wait ({@code FrameCap.lastStepNs}) and, of it, the
 * wait for a free render state ({@code LowLatency.handoffWaitNs}). The step against the frame budget says whether the game
 * misses its rate; the share the thread was busy says which wall it hits: the game thread itself, or the render thread /
 * GPU behind the hand-off. Each wall has its own ladder of settings, the least visible first ({@link #RUNGS}). A window
 * that misses the budget three times in a row pulls the wall's next rung; a window with room to spare for
 * {@link Controller#releaseHold} releases the last one. See {@link Controller} for why it does not swing.
 *
 * <p>Nothing is saved: the values go into a layer of {@link Config} under the player's own choices ({@link Config#govern}),
 * so a key the player, a -D, pzopt.properties or a mod's patches set is left alone, and the layer is emptied when the world
 * closes. Target: the frame cap in force, uncapped {@code governorFps} (0 = the governor rests while uncapped).
 */
public final class Governor {
   /** One step of a ladder: the settings it sets, the wall it helps, the share of the step it is expected to give back. */
   record Rung(String name, boolean gpu, float gain, int minFps, String[] keys) {
   }

   /** key, value, ...: a value "@fps" = the target, set only while uncapped (capped, the key's own default follows the cap). */
   static final Rung[] RUNGS = {
      // gains: docs/findings-gtw-ladder-2026-12-04.md (off-screen tier -0.89 ms of 6.2; the ladder's model cap 159 -> 198 fps), findings-gtw-simcap (163 -> 324 fps)
      new Rung("off-screen zombies simulated less often", false, 0.14F, 0, new String[] {"zombieOffscreenMin", "true"}),
      new Rung("zombie ladder (far zombies less often, fewer 3D models)", false, 0.20F, 0, new String[] {"zombieLadder", "true", "zombieLadderTargetFps", "@fps"}),
      new Rung("simulation at 60 Hz", false, 0.0F, 90, new String[] {"simRateHz", "60"}), // gain 0: its step frames still cost a whole step, so the slow frames already show the cost of releasing it
      new Rung("dynamic resolution", true, 0.0F, 0, new String[] {"dynRes", "true", "dynResFps", "@fps"}), // gain 0: its own controller gives the load back first
   };

   static final int WINDOW_MS = 500;

   /**
    * The decision, pure (tests/pzopt/GovernorTest): windows of 500 ms.
    * <ul>
    * <li>Pull: the mean step above {@link #OVER} of the budget in {@link #PULL_WINDOWS} windows in a row, at least
    * {@link #PULL_GAP_NS} after the last change. The mean, because under simRateHz most frames carry no step.</li>
    * <li>Release: the 90th-percentile step below {@link #ROOM} of the budget times (1 - the rung's expected gain), for the
    * rung's hold time. Between the two lines lies (OVER - ROOM) / OVER = 12 % plus the gain, so a released rung does not
    * come back by itself.</li>
    * <li>If it does come back within {@link #REGRET_NS} and twice its hold (the gain was larger than expected, or the
    * scene swings), its hold time doubles, 6 s up to 96 s; a later pull halves it again: at most a few switches a minute in any scene, fewer the longer it swings.</li>
    * </ul>
    */
   static final class Controller {
      static final float OVER = 0.97F, ROOM = 0.85F, BUSY = 0.85F;
      static final int PULL_WINDOWS = 3;
      static final long PULL_GAP_NS = 2_500_000_000L, HOLD_NS = 6_000_000_000L, HOLD_MAX_NS = 96_000_000_000L, REGRET_NS = 60_000_000_000L;
      /** a step longer than this is a load or a stop, not a frame: it ends the window without a decision */
      static final long GAP_NS = 1_000_000_000L;

      private final boolean[] gpu;
      private final float[] gain;
      private final long[] hold, releasedAt;
      private final int[] stack; // the rungs pulled, in order
      int pulled;
      private final long[] steps = new long[1024];
      private int n;
      private long stepSum, busySum, windowStartNs, changedAt = Long.MIN_VALUE / 2, roomSinceNs;
      private int overRun;
      double lastMean, lastP90, lastBusy; // ns, ns, share
      int pulls, releases;

      Controller(boolean[] gpu, float[] gain) {
         this.gpu = gpu;
         this.gain = gain;
         this.hold = new long[gpu.length];
         this.releasedAt = new long[gpu.length];
         this.stack = new int[gpu.length];
         Arrays.fill(this.hold, HOLD_NS);
         Arrays.fill(this.releasedAt, Long.MIN_VALUE / 2);
      }

      void resetWindow() {
         this.n = 0;
         this.stepSum = this.busySum = 0L;
         this.overRun = 0;
         this.roomSinceNs = 0L;
         this.windowStartNs = 0L;
      }

      /** Everything was released from outside (the world closed). */
      void clear() {
         this.pulled = 0;
         this.resetWindow();
         Arrays.fill(this.hold, HOLD_NS);
      }

      boolean isPulled(int rung) {
         for (int i = 0; i < this.pulled; i++) {
            if (this.stack[i] == rung) {
               return true;
            }
         }
         return false;
      }

      /**
       * One frame: its step, the part of it the game thread was busy, the budget. Returns 0 = nothing, r + 1 = rung r was
       * pulled, -(r + 1) = released. {@code usable[r]}: the rung may be pulled now.
       */
      int frame(long now, long stepNs, long busyNs, double budgetNs, boolean[] usable) {
         if (stepNs <= 0L || stepNs > GAP_NS || budgetNs <= 0.0) {
            this.resetWindow();
            return 0;
         }
         if (this.windowStartNs == 0L) {
            this.windowStartNs = now;
         }
         this.steps[this.n++ & 1023] = stepNs;
         this.stepSum += stepNs;
         this.busySum += Math.min(busyNs, stepNs);
         if (now - this.windowStartNs < WINDOW_MS * 1_000_000L) {
            return 0;
         }
         int c = Math.min(this.n, 1024);
         Arrays.sort(this.steps, 0, c);
         double mean = (double)this.stepSum / this.n;
         double p90 = this.steps[Math.min(c - 1, (int)(c * 0.9))];
         double busy = (double)this.busySum / this.stepSum;
         this.n = 0;
         this.stepSum = this.busySum = 0L;
         this.windowStartNs = now;
         return this.decide(now, mean, p90, busy, budgetNs, usable);
      }

      private int decide(long now, double mean, double p90, double busy, double budget, boolean[] usable) {
         this.lastMean = mean;
         this.lastP90 = p90;
         this.lastBusy = busy;
         if (mean > OVER * budget) {
            this.roomSinceNs = 0L;
            if (++this.overRun < PULL_WINDOWS || now - this.changedAt < PULL_GAP_NS) {
               return 0;
            }
            boolean gpuWall = busy < BUSY;
            for (int r = 0; r < this.gpu.length; r++) {
               if (this.gpu[r] == gpuWall && usable[r] && !this.isPulled(r)) {
                  if (now - this.releasedAt[r] < REGRET_NS + 2L * this.hold[r]) {
                     this.hold[r] = Math.min(HOLD_MAX_NS, this.hold[r] * 2);
                  } else {
                     this.hold[r] = Math.max(HOLD_NS, this.hold[r] / 2);
                  }
                  this.stack[this.pulled++] = r;
                  this.pulls++;
                  this.changedAt = now;
                  this.overRun = 0;
                  return r + 1;
               }
            }
            return 0; // nothing left on this wall's ladder
         }
         this.overRun = 0;
         if (this.pulled == 0) {
            return 0;
         }
         int top = this.stack[this.pulled - 1];
         if (p90 >= ROOM * budget * (1.0 - this.gain[top])) {
            this.roomSinceNs = 0L;
            return 0;
         }
         if (this.roomSinceNs == 0L) {
            this.roomSinceNs = now;
         }
         if (now - this.roomSinceNs < this.hold[top] || now - this.changedAt < this.hold[top]) {
            return 0;
         }
         this.pulled--;
         this.releases++;
         this.releasedAt[top] = now;
         this.changedAt = now;
         this.roomSinceNs = 0L;
         return -(top + 1);
      }
   }

   private static Controller controller;
   private static final boolean[] usable = new boolean[RUNGS.length];
   private static String lastChange = "none";

   private Governor() {
   }

   private static Controller controller() {
      if (controller == null) {
         boolean[] gpu = new boolean[RUNGS.length];
         float[] gain = new float[RUNGS.length];
         for (int i = 0; i < RUNGS.length; i++) {
            gpu[i] = RUNGS[i].gpu;
            gain[i] = RUNGS[i].gain;
         }
         controller = new Controller(gpu, gain);
      }
      return controller;
   }

   /** The rate aimed for now: the cap, uncapped governorFps. */
   static int targetFps(boolean uncapped, int lock, int own) {
      return uncapped ? own : lock;
   }

   /** Game thread, at the start of every step (Pacing.stepStart): the step before it. */
   static void frame(long now) {
      if (!Config.GOVERNOR || !Overrides.enabled()) {
         return;
      }
      Controller c = controller();
      if (!GameWindow.isIngameState() || GameClient.client || GameServer.server) {
         if (c.pulled > 0) {
            releaseAll("world closed");
         }
         c.resetWindow();
         return;
      }
      if (GameTime.isGamePaused()) {
         c.resetWindow();
         return;
      }
      boolean uncapped = FrameCap.uncappedNow();
      int fps = targetFps(uncapped, FrameCap.lockNow(), Config.GOVERNOR_FPS);
      for (int i = 0; i < RUNGS.length; i++) {
         usable[i] = fps >= RUNGS[i].minFps;
      }
      long step = FrameCap.lastStepNs;
      int d = c.frame(now, step, step - LowLatency.handoffWaitNs, fps <= 0 ? 0.0 : 1.0e9 / fps, usable);
      if (d == 0) {
         return;
      }
      Rung r = RUNGS[Math.abs(d) - 1];
      int set = apply(r, d > 0, uncapped, fps);
      lastChange = (d > 0 ? "+ " : "- ") + r.name;
      Log.info(String.format(java.util.Locale.ROOT, "governor: %s %s (mean step %.2f ms, p90 %.2f, game thread busy %.0f %%, target %d fps)%s",
         d > 0 ? "on:" : "off:", r.name, c.lastMean / 1e6, c.lastP90 / 1e6, c.lastBusy * 100.0, fps, set == 0 ? ", set already by the player or a mod: nothing changed" : ""));
   }

   /** Sets (or takes back) a rung's keys; returns how many changed. */
   private static int apply(Rung r, boolean on, boolean uncapped, int fps) {
      Map<String, String> changed = new LinkedHashMap<>();
      for (int i = 0; i < r.keys.length; i += 2) {
         String v = r.keys[i + 1];
         if (v.equals("@fps")) {
            v = uncapped ? Integer.toString(fps) : null;
         }
         if (on && v == null) {
            continue;
         }
         if (Config.govern(r.keys[i], on ? v : null)) {
            changed.put(r.keys[i], v);
         }
      }
      if (changed.isEmpty()) {
         return 0;
      }
      Config.reloadLive(changed.keySet().iterator().next()); // reads every live key again
      for (String k : changed.keySet()) {
         if (Enhancements.owns(k)) {
            Enhancements.apply(k);
         } else if (GtwLive.owns(k)) {
            GtwLive.apply(k);
         }
      }
      return changed.size();
   }

   private static void releaseAll(String why) {
      Controller c = controller();
      for (int i = 0; i < RUNGS.length; i++) {
         if (c.isPulled(i)) {
            apply(RUNGS[i], false, false, 0);
         }
      }
      c.clear();
      lastChange = "all off (" + why + ")";
      Log.info("governor: every setting back to the player's (" + why + ")");
   }

   /** pzopt-bench.out's governor= line. */
   public static String describe() {
      if (!Config.GOVERNOR) {
         return "off";
      }
      Controller c = controller();
      StringBuilder b = new StringBuilder("pulls ").append(c.pulls).append(", releases ").append(c.releases).append(", last ").append(lastChange).append(", on now:");
      for (int i = 0; i < RUNGS.length; i++) {
         if (c.isPulled(i)) {
            b.append(" [").append(RUNGS[i].name).append(']');
         }
      }
      return b.toString();
   }
}
