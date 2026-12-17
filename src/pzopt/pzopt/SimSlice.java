package pzopt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import zombie.GameTime;
import zombie.MovingObjectUpdateScheduler;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;

/**
 * The capped step's zombies spread over the frames that follow it ({@code simSlice}, 2026-12-15, needs {@code simRateHz},
 * a behaviour change, off by default). Under the cap one frame in n runs the whole step and the frames between run none of
 * it, so the frame times alternate. With this key the step keeps its zombies within {@code simSliceNear} tiles of a player
 * and holds the others that are due; each frame without a step then runs an equal share of the held ones through the game's
 * own scheduler (the same four update calls, the separation, the postupdate with its batches).
 *
 * <p>What stays exact: every held zombie is updated once per step, at the update level the step filed it under, with the
 * step's multiplier, average fps and frame lock ({@link SimCap#enterSlice}), from the simulation's generator state (the
 * per-frame code's draws undone before a slice, as before a step) - never twice and never skipped: what is left when the
 * next step is due runs first ({@link #flush}). What differs: a held zombie sees the player, the near zombies and the
 * zombies of earlier slices after their update of this step instead of in list order, and it moves up to one interval later.
 * {@link SimInterp} blends it over its own two last updates, so its motion stays even.
 *
 * <p>Since 2026-12-17 this is one part of the whole step being spread ({@link StepFiber}, {@code simSliceStep}): the held
 * zombies run inside the step, right after its own objects ({@link #drain}), so what follows them in a step (buildings, entities,
 * Lua ticks) sees every zombie updated, as stock. {@link #frame} alone drives them where there is no continuation.
 */
public final class SimSlice {
   private SimSlice() {
   }

   private static IsoZombie[] held = new IsoZombie[2048];
   private static UpdateSchedulerSimulationLevel[] level = new UpdateSchedulerSimulationLevel[2048];
   private static int n, at;
   private static boolean collecting, running, failed;
   private static IsoCell cell;
   private static float mult, avgFps;
   private static int hz;
   private static int between; // frames without a step since the last step
   private static float expect; // how many of them a step is followed by, smoothed
   private static MethodHandle deletionAddition;

   static int lastCount; // this frame's slice, for the per-frame log
   static long lastNs;
   public static long steps, heldTotal, slices, sliced, flushes, flushed, removed;

   /** Split screen keeps the whole step in its frame: measured slower there (docs/findings-simslice-2026-12-15.md, 4 v 4 on the flip). */
   static boolean allowed() {
      return Config.SIM_SLICE && allowedFor(IsoPlayer.numPlayers);
   }

   static boolean allowedFor(int localPlayers) {
      return localPlayers <= 1;
   }

   /** A Java without continuations, a step that failed or the game's profiler: the step runs whole (the zombies alone gained nothing). */
   static boolean on() {
      return allowed() && !failed && SimCapAb.sliceOn() && (!Config.SIM_SLICE_STEP || StepFiber.on());
   }

   /** The shares: how many of {@code left} zombies frame {@code j} (1-based) of an expected {@code frames} takes, at least {@code min}. */
   static int share(int left, int j, float frames, int min) {
      int rest = Math.max(1, (int)frames - j + 1);
      return Math.min(left, Math.max(min, (left + rest - 1) / rest));
   }

   static float smooth(float expect, int seen) {
      return expect <= 0.0F ? seen : expect + 0.25F * (seen - expect);
   }

   static boolean pending() {
      return at < n;
   }

   /** SimCap.enterStep, game thread, the step's values in place: the step's zombies may be held from here to {@link #endStep}. */
   static void beginStep(float stepMult, float stepAvgFps, int stepHz, boolean capped) {
      expect = smooth(expect, between);
      between = 0;
      collecting = capped && on() && expect >= 1.0F && handle();
      if (collecting) {
         cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
         mult = stepMult;
         avgFps = stepAvgFps;
         hz = stepHz;
         steps++;
      }
   }

   static void endStep() {
      endCollect();
   }

   /** The step's own objects are done: nothing is held from here on. */
   static void endCollect() {
      if (collecting) {
         collecting = false;
         heldTotal += n;
      }
   }

   /** A step is followed by frames without one to spread it over. */
   static boolean spreadable() {
      return on() && expect >= 1.0F;
   }

   private static double nsPerZombie = 4_000.0;

   /** How many zombies fit into {@code leftNs} at their last cost, at least {@code min}; {@code left} = Long.MAX_VALUE takes all. Pure. */
   static int fit(int zombies, long leftNs, double perZombie, int min) {
      if (leftNs == Long.MAX_VALUE) {
         return zombies;
      }
      return (int)Math.min(zombies, Math.max(min, leftNs / Math.max(1.0, perZombie)));
   }

   /** IsoWorld.updateWorld, inside the step (StepFiber), right after its own postupdate: the held zombies in shares, the step may pause between two. */
   public static void drain() {
      if (!StepFiber.inFiber()) {
         return;
      }
      StepFiber.headDone();
      while (pending()) {
         StepFiber.point("held zombies");
         int k = fit(n - at, StepFiber.left(), nsPerZombie, Config.SIM_SLICE_MIN);
         if (n - at - k < Config.SIM_SLICE_MIN / 2) {
            k = n - at; // no tiny rest
         }
         long t0 = System.nanoTime();
         run(k);
         nsPerZombie += 0.1 * ((double)(System.nanoTime() - t0) / k - nsPerZombie);
         slices++;
         sliced += k;
         lastCount += k;
      }
      StepFiber.point("(after the zombies)");
   }

   /**
    * MovingObjectUpdateScheduler, game thread, while the step files its objects: true = this zombie, due this step, is held
    * for one of the next frames (the caller files it nowhere).
    */
   public static boolean hold(IsoMovingObject o, UpdateSchedulerSimulationLevel sim, boolean due) {
      if (!collecting || !due || !(o instanceof IsoZombie z) || near(z)) {
         return false;
      }
      if (n == held.length) {
         held = java.util.Arrays.copyOf(held, n * 2);
         level = java.util.Arrays.copyOf(level, n * 2);
      }
      held[n] = z;
      level[n++] = sim;
      return true;
   }

   private static boolean near(IsoZombie z) {
      float r = Config.SIM_SLICE_NEAR;
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p != null) {
            float dx = p.getX() - z.getX(), dy = p.getY() - z.getY();
            if (dx * dx + dy * dy < r * r) {
               return true;
            }
         }
      }
      return false;
   }

   /** MovingObjectUpdateScheduler.removeObject: a held zombie that leaves the world is not updated any more. */
   public static void removed(IsoMovingObject o) {
      for (int i = at; i < n; i++) {
         if (held[i] == o) {
            held[i] = null;
            removed++;
         }
      }
   }

   /** GameWindow.logic, a frame without a step (not paused): its share of the held zombies. */
   public static void frame() {
      lastCount = 0;
      lastNs = 0L;
      between++;
      if (StepFiber.pending()) {
         StepFiber.frame();
         return;
      }
      if (!pending()) {
         return;
      }
      long t0 = System.nanoTime();
      int k = share(n - at, between, expect, Config.SIM_SLICE_MIN);
      SimCap.enterSlice(mult, avgFps, hz, true);
      try {
         run(k);
      } finally {
         SimCap.exitSlice(true);
      }
      slices++;
      sliced += k;
      lastCount = k;
      lastNs = System.nanoTime() - t0;
   }

   /** SimCap.enterStep, before the next step's values go in: what the frames between did not reach. */
   static void flush() {
      lastCount = 0;
      lastNs = 0L;
      if (!pending()) {
         return;
      }
      flushes++;
      flushed += n - at;
      SimCap.enterSlice(mult, avgFps, hz, false);
      try {
         run(n - at);
      } finally {
         SimCap.exitSlice(false);
      }
   }

   private static void drop() {
      java.util.Arrays.fill(held, 0, n, null);
      n = at = 0;
   }

   private static void run(int k) {
      IsoCell c = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (c == null || c != cell || running) {
         drop(); // another world
         return;
      }
      running = true;
      MovingObjectUpdateScheduler s = MovingObjectUpdateScheduler.instance;
      try {
         s.pzoptBeginSlice();
         for (int end = at + k; at < end; at++) {
            IsoZombie z = held[at];
            held[at] = null;
            if (z != null) {
               if (z.getCurrentSquare() == null) {
                  z.setCurrentSquareFromPosition();
               }
               s.pzoptAdd(z, level[at]);
            }
         }
         // IsoCell.updateInternal's order around the objects: additions and removals queued, then applied, then the postupdate
         c.setSafeToAdd(false);
         try {
            s.update();
         } finally {
            c.setSafeToAdd(true);
         }
         deletionAddition.invokeExact(c);
         s.postupdate();
      } catch (Throwable t) {
         failed = true;
         drop();
         Log.warn("simSlice: off, the whole step in one frame from now on: " + t);
         zombie.core.logger.ExceptionLogger.logException(t);
      } finally {
         running = false;
         if (at >= n) {
            n = at = 0;
         }
      }
   }

   private static boolean handle() {
      if (deletionAddition == null) {
         try {
            var m = IsoCell.class.getDeclaredMethod("ObjectDeletionAddition");
            m.setAccessible(true);
            deletionAddition = MethodHandles.lookup().unreflect(m);
         } catch (ReflectiveOperationException | RuntimeException e) {
            failed = true;
            Log.warn("simSlice: off, " + e);
            return false;
         }
      }
      return true;
   }

   public static String describe() {
      return "sim slice: steps=" + steps + " held=" + heldTotal + " slices=" + slices + " sliced=" + sliced + " flushes=" + flushes
         + " flushed=" + flushed + " removed=" + removed + " expect=" + expect + (failed ? " FAILED" : "") + " | " + StepFiber.describe();
   }
}
