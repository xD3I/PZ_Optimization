package pzopt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import zombie.GameProfiler;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.iso.IsoCamera;
import zombie.iso.sprite.IsoSprite;

/**
 * The whole capped step spread over the frames that follow it ({@code simSlice}, 2026-12-17, needs {@code simRateHz}).
 * The step ({@code GameStateMachine.update}) runs as a one-shot continuation of the JDK (jdk.internal.vm.Continuation, the
 * mechanism under virtual threads) mounted on the game thread itself: at a safe point past the frame's budget it pauses, the
 * frame goes on to its UI, sound and drawing, and the next frame resumes it exactly where it stopped. Same thread, same
 * order of work, never two things at once, no code of the step rewritten.
 *
 * <p>The head of a step (physics, chunk map, items, objects: the player, the camera, the vehicles, the animals and the near
 * zombies, with their postupdate) never pauses: nothing is drawn with an object between its update and its postupdate. From
 * there on ({@link #headDone}) the step may pause between two shares of the far zombies ({@link SimSlice#drain}) and at the
 * areas of {@link #area}: the game's own profiler marks around the managers that follow (buildings, databases, entities, animals,
 * radio, game time, Lua ticks, ambient sound, models).
 *
 * <p>A step always ends before anything that assumes it has: {@link #finish} runs the rest in one go at the start of the
 * next step's frame (before input and UI), when the cap goes off, the game is paused or saved. Values the step reads that belong to
 * the frame (multiplier, average fps, frame lock, generator, the current player and camera character, the fade step) are
 * swapped at every pause and resume.
 *
 * <p>The thread must hold no lock where the step is mounted (2026-12-19, a player's freeze). A pause moves the JVM's list of the
 * locks this thread holds (eight entries) into the continuation, those of the code around the step included; they are then let go
 * without their entry, the next mount brings it back, and released locks fill the list until the thread waits for one of them for
 * ever or crashes (Java 28, 25), as soon as the JVM has turned that lock from a monitor into a light one. The game's loop held MainThread.m_contextLock around every frame, a lock nothing else takes:
 * {@link #loopUnlocked}. {@link #on} refuses to spread a step while it is held.
 */
public final class StepFiber {
   private StepFiber() {
   }

   /** jdk.internal.vm.Continuation through a trusted lookup (the game's launcher exports jdk.internal.misc to the class path). */
   private static final class Jdk {
      static final Object SCOPE;
      static final MethodHandle NEW, RUN, DONE, YIELD;

      static {
         try {
            Class<?> uc = Class.forName("jdk.internal.misc.Unsafe");
            Object u = uc.getMethod("getUnsafe").invoke(null);
            Field f = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
            Object base = uc.getMethod("staticFieldBase", Field.class).invoke(u, f);
            long off = (long)uc.getMethod("staticFieldOffset", Field.class).invoke(u, f);
            MethodHandles.Lookup l = (MethodHandles.Lookup)uc.getMethod("getReference", Object.class, long.class).invoke(u, base, off);
            Class<?> cc = Class.forName("jdk.internal.vm.Continuation");
            Class<?> sc = Class.forName("jdk.internal.vm.ContinuationScope");
            SCOPE = l.findConstructor(sc, MethodType.methodType(void.class, String.class)).invoke("pzopt-step");
            NEW = l.findConstructor(cc, MethodType.methodType(void.class, sc, Runnable.class)).asType(MethodType.methodType(Object.class, Object.class, Runnable.class));
            RUN = l.findVirtual(cc, "run", MethodType.methodType(void.class)).asType(MethodType.methodType(void.class, Object.class));
            DONE = l.findVirtual(cc, "isDone", MethodType.methodType(boolean.class)).asType(MethodType.methodType(boolean.class, Object.class));
            YIELD = l.findStatic(cc, "yield", MethodType.methodType(boolean.class, sc)).asType(MethodType.methodType(boolean.class, Object.class));
         } catch (Throwable t) {
            throw new ExceptionInInitializerError(t);
         }
      }
   }

   private static int supported; // 0 not asked, 1 yes, -1 no

   static boolean supported() {
      if (supported == 0) {
         try {
            int[] n = new int[1];
            Object c = (Object)Jdk.NEW.invokeExact(Jdk.SCOPE, (Runnable)() -> {
               n[0]++;
               pause();
               n[0]++;
            });
            Jdk.RUN.invokeExact(c);
            boolean half = n[0] == 1 && !(boolean)Jdk.DONE.invokeExact(c);
            Jdk.RUN.invokeExact(c);
            supported = half && n[0] == 2 && (boolean)Jdk.DONE.invokeExact(c) ? 1 : -1;
         } catch (Throwable t) {
            supported = -1;
            Log.warn("simSlice: no continuation on this Java (" + t + "), the step stays in one frame");
         }
      }
      return supported > 0;
   }

   /**
    * How long the step may run in a frame, pure (unit-tested). The work after the head is expected to cost what it did in
    * the last steps; what is left of it is shared out over the frames that still start before the next step is due.
    */
   static final class Budget {
      static final long MIN_NS = 100_000L;
      double cost; // the pausable work of a step (ns), smoothed
      double frame; // a frame's length (ns), smoothed

      void step(long tailNs) {
         cost = cost <= 0.0 ? tailNs : cost + 0.2 * (tailNs - cost);
      }

      void frame(long ns) {
         if (ns > 0L) {
            double v = Math.min(ns, frame <= 0.0 ? ns : 4.0 * frame); // one hitch does not set the plan
            frame = frame <= 0.0 ? v : frame + 0.1 * (v - frame);
         }
      }

      /** Frames from now until the next step, this one included, less a fifth (at least three quarters of one) kept back for late frames and dear pieces; at least this one. */
      static double frames(long nowNs, long dueNs, double frameNs) {
         if (frameNs <= 0.0) {
            return 1.0;
         }
         double n = (double)(dueNs - nowNs) / frameNs;
         return Math.max(1.0, n - Math.max(0.75, 0.2 * n));
      }

      /** The step's own frame, its head took {@code headNs}: what the pausable work may add so that the frames come out even. */
      long afterHead(long headNs, double frames) {
         return Math.max(0L, (long)((headNs + cost) / frames) - headNs);
      }

      /** A frame after it, {@code spentNs} of the pausable work done. */
      long share(long spentNs, double frames) {
         double left = Math.max(cost * 1.1 - spentNs, cost * 0.125);
         return Math.max(MIN_NS, (long)(left / frames));
      }
   }

   private static final Budget BUDGET = new Budget();
   /** The step is running inside the continuation right now and past its head: {@link #area} may pause it. Game thread. */
   public static boolean open;
   private static Object fiber; // the paused or running step, null = none
   private static boolean running, finishing, failed, yielded;
   private static float mult, avgFps;
   private static int hz;
   private static long dueNs, stepStartNs, deadline, spentNs, mountNs;
   private static Thread thread;
   // what the last finished step left as current (drawing and UI between two parts of a step see these)
   private static IsoPlayer donePlayer;
   private static IsoGameCharacter doneCamera;
   private static IsoPlayer partPlayer;
   private static IsoGameCharacter partCamera;
   private static float partAlphaStep;

   static int lastParts; // this frame's part of a step, for the per-frame log: 0 none, 1 the head, 2 a later part, 3 its last one
   static long lastNs;
   public static long steps, parts, whole, flushes, flushedNs, pinned;

   /** MainThread.mainLoop, before every turn: the loop's own lock stays free, a step may pause in this turn. Stock without a simulation interval. */
   public static boolean loopUnlocked() {
      if (Config.DEV_FIBER_LOCKS) {
         LockList.check();
      }
      return !Config.DEV_FIBER_HOLD_LOCK && (fiber != null || Config.SIM_RATE_HZ > 0 && Config.SIM_SLICE && Config.SIM_SLICE_STEP && Overrides.enabled());
   }

   static boolean on() {
      return (!Thread.holdsLock(zombie.MainThread.m_contextLock) || Config.DEV_FIBER_HOLD_LOCK) && Config.SIM_SLICE && Config.SIM_SLICE_STEP && !failed && SimCapAb.sliceOn() && GameProfiler.pzoptNeverRan() && supported();
   }

   static boolean pending() {
      return fiber != null && !running;
   }

   /** SimCap.frameStart, every frame that passes under the cap. */
   static void frameStart(long wallNs) {
      lastParts = 0;
      lastNs = frameFlushNs = 0L;
      BUDGET.frame(wallNs);
   }

   /** GameWindow.logic, a step frame with the step's values in place: the step as a continuation; false = the caller runs it. */
   public static boolean begin(Runnable step) {
      if (fiber != null || !SimCap.activeNow() || !SimSlice.spreadable() || !on()) {
         return false;
      }
      mult = GameTime.instance.fpsMultiplier;
      avgFps = GameWindow.averageFPS;
      long iv = SimCap.intervalNs();
      hz = (int)Math.round(1.0E9 / iv);
      stepStartNs = SimCap.frameStartNs();
      dueNs = stepStartNs + iv;
      thread = Thread.currentThread();
      spentNs = 0L;
      headNs = 0L;
      steps++;
      try {
         fiber = (Object)Jdk.NEW.invokeExact(Jdk.SCOPE, step);
      } catch (Throwable t) {
         failed = true;
         fiber = null;
         Log.warn("simSlice: the step in one frame from now on: " + t);
         return false;
      }
      segment(System.nanoTime(), "(start)");
      deadline = Long.MAX_VALUE; // the head; headDone sets the frame's share
      lastParts = 1;
      mount();
      if (fiber == null) {
         whole++;
      }
      return true;
   }

   private static long headNs;
   private static long frameFlushNs; // the rest of the last step this frame began with: part of its head

   /**
    * IsoWorld.updateWorld, right after the step's own postupdate: the player, the camera, the vehicles and the near zombies are
    * complete, from here the step may pause.
    */
   public static void headDone() {
      if (!running || headNs != 0L) {
         return;
      }
      long now = System.nanoTime();
      headNs = Math.max(1L, now - mountNs);
      SimSlice.endCollect();
      segment(now, "(after the head)");
      deadline = finishing ? Long.MAX_VALUE : now + BUDGET.afterHead(headNs + frameFlushNs, Budget.frames(stepStartNs, dueNs, BUDGET.frame));
      open = true;
   }

   /** GameWindow.logic, a frame without a step (not paused): this frame's share of the step in progress. */
   static void frame() {
      if (!pending()) {
         return;
      }
      long now = System.nanoTime();
      deadline = now + BUDGET.share(spentNs, Budget.frames(now, dueNs, BUDGET.frame));
      SimCap.enterSlice(mult, avgFps, hz, true);
      try {
         resume();
      } finally {
         SimCap.exitSlice(true);
      }
      lastParts = fiber == null ? 3 : 2;
      lastNs = System.nanoTime() - now;
   }

   /** Unit test: {@code inside} runs in a continuation around two pauses, {@code between} on the thread while it is paused. */
   static void pauseTwice(Runnable inside, Runnable between) {
      try {
         Object c = (Object)Jdk.NEW.invokeExact(Jdk.SCOPE, (Runnable)() -> {
            for (int i = 0; i < 2; i++) {
               inside.run();
               pause();
            }
            inside.run();
         });
         while (!(boolean)Jdk.DONE.invokeExact(c)) {
            Jdk.RUN.invokeExact(c);
            between.run();
         }
      } catch (Throwable t) {
         throw new IllegalStateException(t);
      }
   }

   /** The rest of the step in progress, now and without a pause (the next step is due, the cap went off, pause, save). */
   public static void finish() {
      if (!pending()) {
         return;
      }
      long t0 = System.nanoTime();
      deadline = Long.MAX_VALUE;
      finishing = true;
      SimCap.enterSlice(mult, avgFps, hz, true);
      try {
         while (fiber != null) {
            resume();
         }
      } finally {
         finishing = false;
         SimCap.exitSlice(true);
      }
      flushes++;
      lastNs = System.nanoTime() - t0;
      flushedNs += lastNs;
      frameFlushNs = lastNs;
   }

   private static void resume() {
      IsoPlayer p = IsoPlayer.getInstance();
      IsoGameCharacter c = IsoCamera.getCameraCharacter();
      float a = IsoSprite.alphaStep;
      IsoPlayer.setInstance(partPlayer);
      IsoCamera.setCameraCharacter(partCamera);
      IsoSprite.alphaStep = partAlphaStep;
      open = true;
      mount();
      if (fiber != null) {
         IsoPlayer.setInstance(p);
         IsoCamera.setCameraCharacter(c);
      }
      IsoSprite.alphaStep = a;
   }

   private static void mount() {
      running = true;
      yielded = false;
      parts++;
      mountNs = segStart = System.nanoTime();
      boolean first = headNs == 0L;
      try {
         Jdk.RUN.invokeExact(fiber);
      } catch (Throwable t) {
         fiber = null; // the step threw, as GameStateMachine.update would have: the caller sees it
         SimSlice.endCollect();
         StepFiber.<RuntimeException>rethrow(t);
      } finally {
         running = false;
         open = false;
      }
      long now = System.nanoTime();
      long tail = now - mountNs - (first ? headNs : 0L);
      spentNs += Math.max(0L, tail);
      if (yielded) {
         if (first) { // drawing sees what the last whole step left, not where this one stands
            if (donePlayer != null && doneCamera != null && IsoPlayer.numPlayers > 1) {
               IsoPlayer.setInstance(donePlayer);
               IsoCamera.setCameraCharacter(doneCamera);
            }
         }
         return;
      }
      segment(now, "");
      fiber = null;
      if (headNs != 0L) {
         BUDGET.step(spentNs);
      }
      donePlayer = IsoPlayer.getInstance();
      doneCamera = IsoCamera.getCameraCharacter();
      SimCap.stepComplete();
   }

   @SuppressWarnings("unchecked")
   private static <T extends Throwable> void rethrow(Throwable t) throws T {
      throw (T)t;
   }

   /** ns left of this frame's share (negative: past it). */
   static long left() {
      return deadline == Long.MAX_VALUE ? Long.MAX_VALUE : deadline - System.nanoTime();
   }

   static boolean inFiber() {
      return running;
   }

   /** Inside the step, past its head, no lists open: pauses when the share is used up or the next piece would overrun it by half. */
   static void point(String next) {
      long now = System.nanoTime();
      segment(now, next);
      if (open && now + (long)(0.5 * expected(next)) >= deadline) {
         partPlayer = IsoPlayer.getInstance();
         partCamera = IsoCamera.getCameraCharacter();
         partAlphaStep = IsoSprite.alphaStep;
         yielded = true;
         if (!pause()) {
            yielded = false;
            pinned++;
         }
         segStart = System.nanoTime();
      }
   }

   private static boolean pause() {
      try {
         boolean ignored = (boolean)Jdk.YIELD.invokeExact(Jdk.SCOPE);
         return true;
      } catch (IllegalStateException e) {
         return false; // pinned (a native frame on the stack): no pause here
      } catch (Throwable t) {
         throw new IllegalStateException(t);
      }
   }

   /** GameProfiler.profile(key) while {@link #running()}: the game's own marks around the pieces of a step. */
   public static void area(String key) {
      if (Thread.currentThread() != thread || !running) {
         return;
      }
      switch (key) {
         case "SpottedRooms", "Items", "IsoObject", "Objects", "Static Updaters", "Update Dead Bodies", "Update Fish", "Update Weather", "Update Climate", "Animation", // the head
            "Update Buildings", "Update Static", "Update DBs", "Update VA", "Load Animal Defs", "Update DZ", "GEM Update", "Animal", "Radio", "Stuff", "On Tick", "Update Model" -> point(key);
         default -> {
         }
      }
   }

   /** Read by GameProfiler.profile before {@link #area}. */
   public static boolean running() {
      return running;
   }

   // ---- the pieces between two possible pauses: their expected length, and the log that says what still runs in one go ----
   private static final class Seg {
      final String name;
      long n, sum, max, over1, over2;
      double ema;

      Seg(String name) {
         this.name = name;
      }
   }

   private static final java.util.HashMap<String, Seg> SEGS = new java.util.HashMap<>();
   private static Seg seg;
   private static long segStart;

   private static double expected(String key) {
      Seg s = SEGS.get(key);
      return s == null ? 0.0 : s.ema;
   }

   private static void segment(long now, String next) {
      if (seg != null) {
         long d = now - segStart;
         seg.n++;
         seg.sum += d;
         seg.ema += (d - seg.ema) * (seg.n < 10 ? 1.0 / seg.n : 0.1);
         if (d > seg.max) {
            seg.max = d;
         }
         if (d > 1_000_000L) {
            seg.over1++;
            if (d > 2_000_000L) {
               seg.over2++;
            }
         }
      }
      seg = next.isEmpty() ? null : SEGS.computeIfAbsent(next, Seg::new);
      segStart = now;
   }

   /** Harness, the route starts: the log counts from here. */
   public static void resetLog() {
      for (Seg s : SEGS.values()) {
         s.n = s.sum = s.max = s.over1 = s.over2 = 0L;
      }
      steps = parts = whole = flushes = flushedNs = pinned = 0L;
   }

   public static String describe() {
      StringBuilder b = new StringBuilder(512);
      b.append("step spread: steps=").append(steps).append(" parts=").append(parts).append(" whole=").append(whole).append(" flushes=").append(flushes)
         .append(String.format(java.util.Locale.ROOT, " flushedMs=%.1f pinned=%d tail=%.2fms frame=%.2fms", flushedNs / 1e6, pinned, BUDGET.cost / 1e6, BUDGET.frame / 1e6))
         .append(failed ? " FAILED" : "").append(supported < 0 ? " UNSUPPORTED" : "");
      SEGS.values().stream().filter(s -> s.n > 0).sorted((x, y) -> Long.compare(y.sum, x.sum)).limit(14)
         .forEach(s -> b.append(String.format(java.util.Locale.ROOT, "; %s n=%d mean=%.3f max=%.2f >1ms=%d >2ms=%d", s.name, s.n, s.sum / 1e6 / s.n, s.max / 1e6, s.over1, s.over2)));
      return b.toString();
   }
}
