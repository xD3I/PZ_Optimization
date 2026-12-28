package pzopt;

/**
 * The simulation-rate cap (game-thread wall pass, gtw-simcap 2026-12-04, dev key {@code simRateHz}, a behaviour change,
 * off by default). Stock runs one simulation step per rendered frame with a variable multiplier (60 x the frame time,
 * clamped to 5). Under the cap the step of {@code GameWindow.logic} runs at most {@code simRateHz} times a second and at
 * most once per frame; a frame without a step still runs the UI update, the sound, the object animations, the lighting
 * update, builds the draw list and presents. Each step is one stock itself runs on a machine at that frame rate: its
 * multiplier comes from the time since the last step (stock's 5 clamp), and the step sees the step rate as
 * {@code GameWindow.averageFPS} (the update tiers' fps terms), both put back after the step so the per-frame UI and render
 * code keep the frame's own values. With {@code simLockFps} (default on under the cap) the step also sees the frame lock
 * ({@code PerformanceSettings.getLockFPS()}) as the step rate: stock scales its per-frame chances and frame counters by
 * the lock, so the capped step is exactly a stock player's step at a lock of {@code simRateHz}.
 *
 * <p>Input (mouse, keyboard, controller) is polled with the step, not every frame: the player's update reads one-frame
 * key edges ({@code isKeyPressed}: interact, crouch toggle, reload, rack, zoom) and would miss an edge that a non-step
 * frame polled. Input therefore has the step rate's granularity, as on a machine at that frame rate.
 *
 * <p>Inert (every frame steps) in multiplayer, outside the in-game state, while paused, in the off half of a
 * {@code devGtAlternateKeys=simRateHz} alternation, under a frame limiter at or below the cap, and while the frame rate
 * is at or below the cap (the pacer steps every frame then).
 */
public final class SimCap {
   private SimCap() {
   }

   static final int[] CYCLE = parseCycle(Config.DEV_SIM_RATE_CYCLE);
   /** The key is configured at all (a fixed rate or a cycle). simRateHz is live since 2026-12-06 (GtwLive): read per frame. */
   public static boolean configured() {
      return Config.SIM_RATE_HZ > 0 || CYCLE.length > 0;
   }

   /** The per-frame log is written (pzopt-simcap.out): in measured runs while the cap is configured, or with its dev keys. */
   public static boolean log() {
      return configured() && Config.INSTRUMENT || Config.DEV_SIM_CAP_LOG || Config.DEV_SIM_MOTION_LOG;
   }

   /**
    * The step decision, pure (unit-tested): a debt accumulator in nanoseconds. Each frame adds its length; a frame steps
    * when the debt reaches the interval minus a quarter of it, and the debt then drops by one interval (so it never falls
    * below minus a quarter interval) and is clamped to half an interval above, so a long frame buys at most one extra
    * step, never a streak of catch-up steps. Frames phase-locked to the cap's own rate (a limiter at the cap, with up to +-2 ms of jitter at 60 Hz)
    * step every frame; above the cap the steps average one per interval; at most one step per frame by construction. A
    * limiter at or below the cap does not even ask the pacer (SimCap.frameStart).
    */
   static final class Pacer {
      private long debt;
      private long lastFrameNs;
      private boolean primed;

      void reset() {
         primed = false;
         debt = 0L;
      }

      boolean decide(long nowNs, long intervalNs) {
         if (!primed) {
            primed = true;
            lastFrameNs = nowNs;
            debt = 0L;
            return true;
         }
         long dt = Math.max(0L, nowNs - lastFrameNs);
         lastFrameNs = nowNs;
         debt += dt;
         long tol = intervalNs / 4L;
         if (debt >= intervalNs - tol) {
            debt -= intervalNs;
            if (debt > intervalNs / 2L) {
               debt = intervalNs / 2L;
            }
            return true;
         }
         return false;
      }
   }

   private static final Pacer PACER = new Pacer();
   private static boolean idle; // the key was off (frameStart returned at once) since the last frame that passed through it
   private static boolean active; // this frame is under the cap
   private static boolean step = true; // this frame runs the simulation step
   private static boolean inStep;
   private static int hzNow;
   private static int frameLock; // the player's frame lock while a step runs with simLockFps (0 = not swapped)
   private static long lastStepNs;
   private static long stepDtNs;
   private static float frameMult, frameAvgFps, stepMult, stepAvgFps;
   private static final double[] STEP_FPS = new double[5];
   private static int stepFpsIdx;
   private static boolean stepFpsSeeded;
   private static long cycleT0;
   private static long steps, frames;
   private static long lastInfoMs;

   static int[] parseCycle(String csv) {
      if (csv == null || csv.isBlank()) {
         return new int[0];
      }
      String[] parts = csv.split(",");
      int[] out = new int[parts.length];
      int n = 0;
      for (String p : parts) {
         try {
            int v = Math.max(0, Integer.parseInt(p.trim()));
            out[n++] = v;
         } catch (NumberFormatException e) {
            Log.warn("sim cap: bad devSimRateCycle entry '" + p + "'");
         }
      }
      return java.util.Arrays.copyOf(out, n);
   }

   /** The rate of this moment: the fixed key, or the cycle's entry for the period {@code nowMs} falls in. */
   static int rateAt(long nowMs, long t0Ms, int[] cycle, int fixed, int periodMs) {
      if (cycle.length == 0) {
         return fixed;
      }
      long k = Math.max(0L, nowMs - t0Ms) / Math.max(1, periodMs);
      return cycle[(int)(k % cycle.length)];
   }

   /** Stock's multiplier for a step of {@code dtNs}: 60 / fps, clamped to 5 (FPSTracking.frameStep). */
   /** A step whose measured gap is within 25 % of 1/hz takes the nominal step (simStepNominal). */
   static boolean nominalStep(long dtNs, long intervalNs) {
      return dtNs > 0L && Math.abs(dtNs - intervalNs) * 4L <= intervalNs;
   }

   /** GameWindow.frameStep, around the zombie / animal scene cull: under the cap it runs on step frames only. */
   public static boolean skipCull() {
      return active && !cullNow;
   }

   static float multiplierFor(long dtNs) {
      if (dtNs <= 0L) {
         return 1.0F;
      }
      float m = (float)(60.0 / (1.0E9 / (double)dtNs));
      return Math.min(m, 5.0F);
   }

   /** GameWindow.frameStep, game thread, right after FPSTracking: does this frame step the simulation. */
   public static void frameStart() {
      // simRateHz live (2026-12-06): this is the switch-over point. A rate set while the game runs is taken here, a new rate
      // starts from a step (PACER.reset below); a rate set to 0 makes this frame (and every one after it) step as stock, the
      // values of a step in progress given back first (exitStep), the frozen generator dropped (frameEnd).
      boolean log = log();
      if (!configured() && !log && !active && !inStep) {
         idle = true; // every frame steps as stock without passing here: lastStepNs / STEP_FPS go stale
         finishPaused();
         flushHeldOutlines();
         return;
      }
      cullNow = false;
      boolean resume = idle; // the first frame after such a stretch: its step is the stock step of this frame (below)
      idle = false;
      long now = System.nanoTime();
      exitStep(); // a step whose exit was skipped (pause toggled between frameStart and logic) gives its values back
      frameStartNs = now;
      frameCpuStart = log ? THREADS.getCurrentThreadCpuTime() : 0L;
      logicNs = renderNs = 0L;
      long ms = System.currentTimeMillis();
      if (cycleT0 == 0L) {
         cycleT0 = ms;
      }
      int hz = configured() ? rateAt(ms, cycleT0, CYCLE, Config.SIM_RATE_HZ, Config.DEV_SIM_RATE_CYCLE_MS) : 0;
      boolean on = hz > 0 && Overrides.enabled() && !zombie.network.GameClient.client && !zombie.network.GameServer.server
         && zombie.GameWindow.isIngameState() && !zombie.GameTime.isGamePaused() && SimCapAb.on()
         && (!Config.EXTRA_FRAMES || zombie.characters.IsoPlayer.numPlayers <= 1) // extraFrames places one player's camera only: split screen steps every frame
         && (FrameCap.uncappedNow() || FrameCap.lockNow() > hz); // a limiter at or below the cap: every frame steps (exactly inert)
      if (on && hz != hzNow) {
         PACER.reset(); // a new rate starts from a step
      }
      hzNow = on ? hz : 0;
      frameMult = zombie.GameTime.instance.fpsMultiplier;
      frameAvgFps = zombie.GameWindow.averageFPS;
      if (!on) {
         active = false;
         step = true;
         PACER.reset();
      } else {
         active = true;
         step = PACER.decide(now, 1_000_000_000L / hz);
      }
      StepFiber.frameStart(lastFrameStartNs == 0L ? 0L : now - lastFrameStartNs);
      if (!active || step) {
         finishPaused(); // simSlice: before this frame's input and UI, as a step ends before the next frame's in stock
         flushHeldOutlines(); // before the step's CombatManager.update sets this step's melee targets again
      }
      if (step) {
         stepDtNs = lastStepNs == 0L || resume ? 0L : now - lastStepNs;
         lastStepNs = now;
         gridNs = gridNext(gridNs, now, hz > 0 ? 1_000_000_000L / hz : 0L);
         double fps = stepDtNs > 0L ? 1.0E9 / (double)stepDtNs : (double)zombie.GameWindow.averageFPS;
         if (!stepFpsSeeded || resume) {
            java.util.Arrays.fill(STEP_FPS, fps);
            stepFpsSeeded = true;
         }
         STEP_FPS[stepFpsIdx] = fps;
         stepFpsIdx = (stepFpsIdx + 1) % STEP_FPS.length;
         double sum = 0.0;
         for (double f : STEP_FPS) {
            sum += f;
         }
         stepAvgFps = (float)(sum / STEP_FPS.length);
         stepMult = multiplierFor(stepDtNs);
         if (resume) {
            stepMult = frameMult; // the frames before stepped every frame (cap off): this step covers this frame alone, as stock
         }
         if (active && Config.SIM_STEP_NOMINAL && nominalStep(stepDtNs, 1_000_000_000L / hz)) {
            // the pacer steps on frame boundaries, so a step's measured gap is off by up to a frame (sd 0.73 ms against a
            // locked game's 0.28 at 60 Hz); its debt keeps the steps at hz a second, so each takes its nominal 1/hz s
            stepMult = (float)(60.0 / hz);
            stepAvgFps = hz;
         }
         simAtNs = simAtNext(simAtNs, now, (long)(stepMult / 60.0 * 1.0E9), hz > 0 ? 1_000_000_000L / hz : 0L);
         steps++;
      }
      frames++;
      if (configured() && ms - lastInfoMs > 10_000L) {
         lastInfoMs = ms;
         Log.info("sim cap: rate " + hzNow + " Hz (configured " + Config.SIM_RATE_HZ + (CYCLE.length > 0 ? ", cycle " + Config.DEV_SIM_RATE_CYCLE : "") + "), " + steps + " steps in "
            + frames + " frames so far, lockFps " + zombie.core.PerformanceSettings.getLockFPS() + ", generator restored before " + freezeRestores + " steps"
            + (Config.SIM_SLICE ? "; " + SimSlice.describe() : "") + (Config.EXTRA_FRAMES ? "; " + ExtraFrame.describe() : ""));
      }
   }

   /** This frame is under the cap (simInterp, the motion log). */
   public static boolean activeNow() {
      return active;
   }

   /** This frame ran (or runs) a simulation step. */
   public static boolean stepNow() {
      return step;
   }

   /** The cap's step interval now (ns; 0 when off). */
   public static long intervalNs() {
      return hzNow > 0 ? 1_000_000_000L / hzNow : 0L;
   }

   private static long gridNs; // the step's place in time when it is drawn: the steps' even spacing without the frames' raster

   /**
    * Steps start on frames, so their gaps are off by up to a frame although each moves the world by 1/hz s; drawn between
    * their real times, motion speeds up and slows down with it. The grid advances by the interval and follows the real
    * times slowly; a gap of more than half an interval sets it anew. Pure.
    */
   static long gridNext(long gridNs, long nowNs, long intervalNs) {
      long next = gridNs + intervalNs;
      long off = nowNs - next;
      if (gridNs == 0L || intervalNs <= 0L || Math.abs(off) > intervalNs / 2L) {
         return nowNs;
      }
      return next + off / 16L;
   }

   /** The last step's time on the even grid (see gridNext). */
   static long gridNs() {
      return gridNs;
   }

   private static long simAtNs; // extraFrames: when the time the world has reached is drawn

   /**
    * extraFrames: the drawing clock goes on by exactly what a step moved the world (a late step takes its measured gap, not
    * 1/hz s), so what is drawn between steps never runs backwards; it follows the real times slowly, as gridNext. Pure.
    */
   static long simAtNext(long simAtNs, long nowNs, long simulatedNs, long intervalNs) {
      long next = simAtNs + simulatedNs;
      long off = nowNs - next;
      if (simAtNs == 0L || intervalNs <= 0L || Math.abs(off) > intervalNs) {
         return nowNs;
      }
      return next + off / 16L;
   }

   /** The last step's place on that clock: taken when the step moves the physics (a spread step may do so in a later frame). */
   static long simAtNs() {
      return simAtNs;
   }

   /** extraFrames: how long after such a place this frame is (ns), at most one and a half intervals. */
   static long sinceNs(long atNs) {
      long iv = intervalNs();
      if (iv <= 0L || atNs == 0L) {
         return 0L;
      }
      return Math.max(-iv / 4L, Math.min(iv * 3L / 2L, frameStartNs - atNs));
   }

   /** extraFrames acts on this frame: the cap is on and drawing goes on between its steps. */
   static boolean extra() {
      return active && Config.EXTRA_FRAMES;
   }

   private static boolean cullNow; // the step ended in this frame: the scene cull that belongs to it runs in this frame's draw

   /** The step is complete (in its own frame, or in a later one with simSlice). */
   static void stepComplete() {
      cullNow = true;
   }

   /** simSlice: a step still in progress ends here, with its own values. */
   static void finishPaused() {
      if (StepFiber.pending()) {
         if (!active) {
            frameMult = zombie.GameTime.instance.fpsMultiplier;
            frameAvgFps = zombie.GameWindow.averageFPS;
         }
         StepFiber.finish();
         SimInterp.slicesMoved();
      }
   }

   /** The start of this frame (System.nanoTime, taken by frameStart; 0 before the first). */
   public static long frameStartNs() {
      return frameStartNs;
   }

   /** GameWindow.frameStep, before renderInternal: interpolated drawing (simInterp) and the motion log. */
   public static void beforeRender() {
      long t = frameStartNs != 0L ? frameStartNs : System.nanoTime();
      if (active) {
         // the object fades (IsoObject.renderOverlaySprites) step IsoSprite.alphaStep once per drawn frame; the cell update
         // sets it from the step's multiplier, so under the cap it is put at the frame's own, as stock at this frame rate
         zombie.iso.sprite.IsoSprite.alphaStep = 0.075F * zombie.GameTime.getInstance().getThirtyFPSMultiplier();
      }
      SimInterp.beforeRender(t);
   }

   /** GameWindow.frameStep, right after renderInternal: the simulation's values back. */
   public static void afterRender() {
      SimInterp.afterRender();
   }

   /**
    * The input poll (Mouse.update) runs with the step but before {@link #enterStep}, so the game's "real seconds since the
    * last update" there is still the frame's own (1/60 x the frame's multiplier). Under the cap the poll's timers (the aim
    * hold, timeRightPressed) get the step's seconds: at 600 fps the frame's own made the 0.15 s aim hold take ~1.5 s and
    * the horde-shoot player never raised the gun (gtw-simcap-hs-B1 / C1, 0 shots).
    */
   public static float inputSeconds(float frameSeconds) {
      return active && step ? 0.016666668F * stepMult : frameSeconds;
   }

   // ---- outlines set by the step, held across the frames without one ----
   // The melee target outline (CombatManager.highlightTargets) is set in the step and cleared by the object's renderlast
   // after every drawn frame, so under the cap it showed on step frames only and flickered at the frame rate / step rate
   // beat (2026-12-06). Under the cap renderlast leaves it set and the next step frame clears it right before the step sets
   // the targets again: a step's outline stays on screen until the next step, as on a stock game at the step rate.
   private static zombie.iso.IsoMovingObject[] heldObj = new zombie.iso.IsoMovingObject[16];
   private static int[] heldIdx = new int[16];
   private static int heldN;

   /** IsoMovingObject.renderlast, game thread, instead of clearing its outline: true = held until the next step. */
   public static boolean holdOutline(zombie.iso.IsoMovingObject obj, int playerIndex) {
      if (!active) {
         return false;
      }
      for (int i = 0; i < heldN; i++) {
         if (heldObj[i] == obj && heldIdx[i] == playerIndex) {
            return true;
         }
      }
      if (heldN == heldObj.length) {
         heldObj = java.util.Arrays.copyOf(heldObj, heldN * 2);
         heldIdx = java.util.Arrays.copyOf(heldIdx, heldN * 2);
      }
      heldObj[heldN] = obj;
      heldIdx[heldN] = playerIndex;
      heldN++;
      return true;
   }

   /** The held outlines cleared as renderlast would have (a step frame, or the cap off). */
   static void flushHeldOutlines() {
      for (int i = 0; i < heldN; i++) {
         heldObj[i].setOutlineHighlight(heldIdx[i], false);
         heldObj[i] = null;
      }
      heldN = 0;
      AimPointer.flushSpread(); // the crosshair's hit chance, set by the step and reset by its draw
   }

   /** GameWindow.logic: this frame skips the simulation step (the cap is on and the step is not due). */
   public static boolean skipStep() {
      return active && !step;
   }

   /** GameWindow.logic, right before the step's in-game part: the step's multiplier and fps in place. */
   public static void enterStep() {
      if (!active && SimSlice.pending() && !zombie.GameTime.isGamePaused()) {
         SimSlice.flush(); // the cap went off with zombies held
      }
      if (active && step) {
         freezeRestore(); // what frames without a step wrote into the simulation's generator, undone
         if (!zombie.GameTime.isGamePaused()) {
            SimSlice.flush(); // simSlice: the last step's zombies the frames between did not reach, with that step's values
            SimSlice.beginStep(stepMult, stepAvgFps, hzNow, true);
         }
         SimLeak.beforeStep(); // the state the step starts from, before its own multiplier / fps / lock go in
         zombie.GameTime.instance.fpsMultiplier = stepMult;
         zombie.GameWindow.averageFPS = stepAvgFps;
         if (Config.SIM_LOCK_FPS) {
            frameLock = zombie.core.PerformanceSettings.getLockFPS();
            zombie.core.PerformanceSettings.setLockFPS(hzNow); // the step's chances and counters at the step rate
         }
         inStep = true;
      }
   }

   /** GameWindow.logic, after the step: the frame's own multiplier and fps back (the UI, the sound, the render). */
   public static void exitStep() {
      if (inStep) {
         zombie.GameTime.instance.fpsMultiplier = frameMult;
         zombie.GameWindow.averageFPS = frameAvgFps;
         if (frameLock > 0) {
            zombie.core.PerformanceSettings.setLockFPS(frameLock);
            frameLock = 0;
         }
         inStep = false;
         SimSlice.endStep();
         if (StepFiber.pending()) {
            freezeCapture(); // the step goes on from here in the next frame, whatever this frame's drawing rolls
         } else {
            stepComplete();
         }
         SimInterp.afterStep(frameStartNs);
         SimLeak.afterStep();
      }
   }

   private static int sliceLock;

   /** simSlice: a share of a step runs now, with that step's multiplier, average fps and frame lock; {@code frame}: on a frame without a step. */
   static void enterSlice(float mult, float avg, int hz, boolean frame) {
      if (frame) {
         freezeRestore(); // the simulation's generator as the step (or the last slice) left it
      }
      zombie.GameTime.instance.fpsMultiplier = mult;
      zombie.GameWindow.averageFPS = avg;
      if (Config.SIM_LOCK_FPS && hz > 0) {
         sliceLock = zombie.core.PerformanceSettings.getLockFPS();
         zombie.core.PerformanceSettings.setLockFPS(hz);
      }
   }

   static void exitSlice(boolean frame) {
      zombie.GameTime.instance.fpsMultiplier = frameMult;
      zombie.GameWindow.averageFPS = frameAvgFps;
      if (sliceLock > 0) {
         zombie.core.PerformanceSettings.setLockFPS(sliceLock);
         sliceLock = 0;
      }
      if (frame) {
         freezeCapture(); // the next slice or step goes on from here, whatever this frame's drawing rolls
      }
   }

   // ---- the simulation's state per-frame code writes, frozen across frames without a step ----
   // The leak detector (devSimLeakCheck) found two: per-frame code (the sound tick, item and animation set-up of the draw)
   // draws from the game's shared generator, and the vision cone's lerp (LightingJNI.calculateVisionCone, a fixed step per
   // call) runs on every frame. A 60 fps player runs that code once per step, so under the cap the generator's state after a
   // step frame is kept and put back before the next step, and the cone eases in frames with a step only (calculateVisionCone
   // asks skipStep). The cone was kept and put back here too until 2026-12-27: with a step spread over two frames its easing
   // was undone every time, so it never arrived and its edge jumped between frames by how often the frame had asked.
   private static java.lang.reflect.Field caCells, caIndex, randId;
   private static Object ca;
   private static boolean frozen, freezeBroken;
   private static int[] savedCells;
   private static int savedIndex, savedId;
   static long freezeRestores;

   private static boolean freezeFields() {
      if (ca != null) {
         return true;
      }
      if (freezeBroken) {
         return false;
      }
      try {
         randId = zombie.core.random.RandAbstract.class.getDeclaredField("id");
         randId.setAccessible(true);
         java.lang.reflect.Field rf = zombie.core.random.RandAbstract.class.getDeclaredField("rand");
         rf.setAccessible(true);
         Object r = rf.get(zombie.core.random.RandStandard.INSTANCE);
         for (int depth = 0; depth < 4 && r != null && !(r instanceof org.uncommons.maths.random.CellularAutomatonRNG); depth++) {
            Object next = null;
            for (java.lang.reflect.Field f : r.getClass().getDeclaredFields()) {
               if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) && java.util.Random.class.isAssignableFrom(f.getType())) {
                  f.setAccessible(true);
                  next = f.get(r);
                  if (next instanceof org.uncommons.maths.random.CellularAutomatonRNG) {
                     break;
                  }
               }
            }
            r = next;
         }
         if (!(r instanceof org.uncommons.maths.random.CellularAutomatonRNG)) {
            throw new IllegalStateException("no CellularAutomatonRNG behind Rand");
         }
         caCells = org.uncommons.maths.random.CellularAutomatonRNG.class.getDeclaredField("cells");
         caCells.setAccessible(true);
         caIndex = org.uncommons.maths.random.CellularAutomatonRNG.class.getDeclaredField("currentCellIndex");
         caIndex.setAccessible(true);
         ca = r;
         return true;
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("sim cap: leak freeze off: " + e);
         freezeBroken = true;
         return false;
      }
   }

   private static void freezeCapture() {
      if (!freezeFields()) {
         return;
      }
      try {
         int[] cells = (int[])caCells.get(ca);
         if (savedCells == null || savedCells.length != cells.length) {
            savedCells = new int[cells.length];
         }
         synchronized (ca) {
            System.arraycopy(cells, 0, savedCells, 0, cells.length);
            savedIndex = caIndex.getInt(ca);
         }
         savedId = randId.getInt(zombie.core.random.RandStandard.INSTANCE);
         frozen = true;
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("sim cap: leak freeze off: " + e);
         freezeBroken = true;
         frozen = false;
      }
   }

   private static void freezeRestore() {
      if (!frozen || ca == null) {
         return;
      }
      frozen = false;
      try {
         int[] cells = (int[])caCells.get(ca);
         if (caIndex.getInt(ca) != savedIndex || !java.util.Arrays.equals(cells, savedCells)) {
            System.arraycopy(savedCells, 0, cells, 0, cells.length);
            caIndex.setInt(ca, savedIndex);
            freezeRestores++;
         }
         randId.setInt(zombie.core.random.RandStandard.INSTANCE, savedId);
      } catch (ReflectiveOperationException | RuntimeException e) {
         Log.warn("sim cap: leak freeze off: " + e);
         freezeBroken = true;
      }
   }

   // ---- per-frame log (pzopt-simcap.out) ----
   private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();
   private static long frameStartNs, frameCpuStart, lastFrameStartNs, logicNs, renderNs;
   private static final StringBuilder OUT = new StringBuilder(1 << 16);
   private static java.io.Writer writer;
   private static int rows;
   private static long lastFlushMs;

   /** GameWindow.frameStep: logic() took {@code ns}. */
   public static void logicDone(long t0) {
      if (t0 != 0L) {
         logicNs = System.nanoTime() - t0;
      }
   }

   /** GameWindow.frameStep: renderInternal() took {@code ns}. */
   public static void renderDone(long t0) {
      if (t0 != 0L) {
         renderNs = System.nanoTime() - t0;
      }
   }

   /** GameWindow.frameStep: a section starts (0 without the log). */
   public static long t() {
      return log() ? System.nanoTime() : 0L;
   }

   /** GameWindow.frameStep's finally: one row for this frame. */
   public static void frameEnd() {
      SimInterp.afterRender(); // a render that threw: the simulation's values back before the next step
      if (active && step && !StepFiber.pending()) {
         freezeCapture(); // the state after a whole step frame, as a 60 fps player's next step finds it
      } else if (!active) {
         frozen = false;
      }
      SimLeak.frameEnd(active, step);
      if (!log() || frameStartNs == 0L) {
         return;
      }
      if (zombie.iso.IsoWorld.instance == null || zombie.iso.IsoWorld.instance.currentCell == null) {
         lastFrameStartNs = frameStartNs;
         return;
      }
      long now = System.nanoTime();
      long cpu = THREADS.getCurrentThreadCpuTime() - frameCpuStart;
      long wall = lastFrameStartNs == 0L ? 0L : frameStartNs - lastFrameStartNs;
      lastFrameStartNs = frameStartNs;
      long ms = System.currentTimeMillis();
      OUT.append(ms).append(' ').append(SimCapAb.listed() ? (SimCapAb.on() ? 1 : 0) : SimCapAb.interpListed() ? (SimCapAb.interpOn() ? 1 : 0) : SimCapAb.sliceListed() ? (SimCapAb.sliceOn() ? 1 : 0) : 1).append(' ').append(active ? 1 : 0).append(' ')
         .append(step ? 1 : 0).append(' ').append(hzNow).append(' ').append(wall).append(' ').append(now - frameStartNs).append(' ')
         .append(logicNs).append(' ').append(renderNs).append(' ').append(cpu).append(' ').append(step ? stepDtNs : 0L).append(' ')
         .append(step ? (active ? stepMult : frameMult) : frameMult).append(' ').append(zombie.core.PerformanceSettings.getLockFPS())
         .append(' ').append(SimInterp.costNs).append(' ').append(SimInterp.lastAlpha >= 0f ? 1 : 0)
         .append(' ').append(SimSlice.lastCount).append(' ').append(SimSlice.lastNs).append(' ').append(StepFiber.lastParts).append(' ').append(StepFiber.lastNs).append('\n');
      SimInterp.costNs = 0L;
      if (++rows % 500 == 0 || ms - lastFlushMs > 2000L) {
         lastFlushMs = ms;
         flush();
      }
   }

   private static void flush() {
      try {
         if (writer == null) {
            java.io.File f = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-simcap.out");
            writer = new java.io.BufferedWriter(new java.io.FileWriter(f, false));
            writer.write("# epoch_ms ab_on capped step rate_hz frame_wall_ns framestep_ns logic_ns render_ns gt_cpu_ns step_dt_ns fps_mult lock_fps interp_ns interp_shown slice_n slice_ns part part_ns"
               + "  (simRateHz " + Config.SIM_RATE_HZ + ", cycle '" + Config.DEV_SIM_RATE_CYCLE + "' every " + Config.DEV_SIM_RATE_CYCLE_MS + " ms)\n");
         }
         writer.write(OUT.toString());
         writer.flush();
      } catch (java.io.IOException e) {
         Log.warn("sim cap: " + e);
      }
      OUT.setLength(0);
   }
}
