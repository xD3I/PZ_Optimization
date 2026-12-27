package pzopt;

/**
 * The simulation-rate cap's step decision (gtw-simcap 2026-12-04, pzopt.SimCap.Pacer):
 * <ol>
 * <li>inert at the cap's own rate: a 60 fps limiter with jitter (frames of 13.3 to 20 ms, the limiter's catch-up included)
 *     steps every frame at a 60 Hz cap;</li>
 * <li>inert below the cap (40 fps) and up to 0.9 intervals a frame (66 fps at 60 Hz);</li>
 * <li>above the cap the steps average the cap's rate (170, 240, 500 fps at 60 Hz; 170 fps at 30, 20, 10 Hz), within 2 %;</li>
 * <li>never two steps in one frame and never a catch-up streak after a long frame (one step, then the rate again);</li>
 * <li>the multiplier of a step is stock's (60 x the step's length, clamped to 5); the rate cycle picks its entry by period.</li>
 * </ol>
 */
public final class SimCapTest {
   private static void drawnClock() {
         java.util.Random r = new java.util.Random(7);
         long iv = 1_000_000_000L / 240, now = 1_000_000_000L, lastStep = now, at = 0L, world = 0L, debt = 0L;
         double drawn = -1.0;
         for (int i = 0; i < 20_000; i++) {
            now += 500_000L + r.nextInt(400_000) + (r.nextInt(60) == 0 ? r.nextInt(6_000_000) : 0);
            if (now - lastStep + debt >= iv) {
               long gap = now - lastStep;
               debt = Math.min(iv, debt + gap - iv);
               long dt = SimCap.nominalStep(gap, iv) ? iv : gap;
               world += dt;
               lastStep = now;
               at = SimCap.simAtNext(at, now, dt, iv);
            }
            double d = world + (double)Math.max(-iv / 4L, Math.min(iv * 3L / 2L, now - at));
            Check.check(i < 20 || d >= drawn - 1.0, "drawn time goes back by " + (drawn - d) + " ns at frame " + i);
            drawn = d;
         }
   }

   public static void main(String[] args) {
      long iv60 = 1_000_000_000L / 60;

      // 1. frames phase-locked to a 60 fps limiter with +-2 ms of jitter, a late frame now and then and the limiter's
      //    catch-up after it: every frame steps
      SimCap.Pacer p = new SimCap.Pacer();
      java.util.Random r = new java.util.Random(42);
      long t0 = 1_000_000_000L;
      int frames = 0, steps = 0;
      for (int i = 0; i < 20_000; i++) {
         long noise = (long)((r.nextDouble() - 0.5) * 2.0 * 2_000_000L);
         if (i % 97 == 50) {
            noise = 3_300_000L; // a late frame; the next one is back on its slot (catch-up)
         }
         frames++;
         if (p.decide(t0 + i * iv60 + noise, iv60)) {
            steps++;
         }
      }
      Check.check(steps == frames, "60 fps limiter with jitter, 60 Hz cap: " + steps + " steps in " + frames + " frames (inert)");

      // 2. below the cap and at it: every frame
      for (double fps : new double[] {30.0, 40.0, 59.0, 60.0}) {
         SimCap.Pacer q = new SimCap.Pacer();
         long dt = (long)(1.0E9 / fps);
         long tt = 0L;
         int s = 0;
         for (int i = 0; i < 5000; i++) {
            tt += dt;
            if (q.decide(tt, iv60)) {
               s++;
            }
         }
         Check.check(s == 5000, fps + " fps at a 60 Hz cap: " + s + " steps in 5000 frames (inert)");
      }

      // 3. above the cap: the steps average the cap
      int[][] cases = {{170, 60}, {240, 60}, {500, 60}, {113, 60}, {170, 30}, {170, 20}, {170, 10}, {400, 120}};
      for (int[] c : cases) {
         SimCap.Pacer q = new SimCap.Pacer();
         long iv = 1_000_000_000L / c[1];
         java.util.Random rr = new java.util.Random(7);
         long tt = 0L;
         int s = 0;
         int n = c[0] * 60; // a minute of frames
         int run = 0;
         for (int i = 0; i < n; i++) {
            long dt = (long)(1.0E9 / c[0] * (0.7 + 0.6 * rr.nextDouble())); // +-30 % frame jitter
            tt += dt;
            if (q.decide(tt, iv)) {
               s++;
            }
         }
         double rate = s / (tt / 1.0E9);
         Check.check(Math.abs(rate - c[1]) / c[1] < 0.02, c[0] + " fps at a " + c[1] + " Hz cap: " + rate + " steps/s");
      }

      // 4. a long frame (100 ms) at 170 fps buys one step, not a streak
      SimCap.Pacer q = new SimCap.Pacer();
      long tt = 0L;
      long dt170 = 1_000_000_000L / 170;
      for (int i = 0; i < 1000; i++) {
         tt += dt170;
         q.decide(tt, iv60);
      }
      tt += 100_000_000L;
      Check.check(q.decide(tt, iv60), "the frame after a 100 ms stall steps");
      int streak = 0;
      for (int i = 0; i < 3; i++) {
         tt += dt170;
         if (q.decide(tt, iv60)) {
            streak++;
         }
      }
      Check.check(streak <= 1, "no catch-up streak after the stall: " + streak + " steps in the next 3 frames of 5.9 ms");

      // 5. multiplier and the rate cycle
      Check.check(Math.abs(SimCap.multiplierFor(iv60) - 1.0F) < 1.0E-4F, "a 60 Hz step's multiplier is 1");
      Check.check(Math.abs(SimCap.multiplierFor(1_000_000_000L / 20) - 3.0F) < 1.0E-4F, "a 20 Hz step's multiplier is 3");
      Check.check(SimCap.multiplierFor(1_000_000_000L) == 5.0F, "stock's clamp at 5");
      int[] cyc = SimCap.parseCycle("60, 30,x,20,10");
      Check.check(cyc.length == 4 && cyc[0] == 60 && cyc[3] == 10, "cycle parse skips a bad entry");
      Check.check(SimCap.rateAt(1000L, 1000L, cyc, 0, 700) == 60 && SimCap.rateAt(1700L, 1000L, cyc, 0, 700) == 30
         && SimCap.rateAt(1000L + 4 * 700L, 1000L, cyc, 0, 700) == 60, "cycle by period");
      Check.check(SimCap.rateAt(5000L, 1000L, new int[0], 45, 700) == 45, "no cycle: the fixed rate");
      // 6. simInterp's blend: the state of (now - one interval) between the last two steps, clamped
      long iv = iv60;
      Check.check(SimInterp.alpha(1_000L + iv, 1_000L, 1_000L + iv, iv) == 0f, "on the step frame the blend shows the previous step");
      Check.check(Math.abs(SimInterp.alpha(1_000L + iv + iv / 2, 1_000L, 1_000L + iv, iv) - 0.5f) < 1e-4f, "half an interval later: halfway");
      Check.check(SimInterp.alpha(1_000L + 3 * iv, 1_000L, 1_000L + iv, iv) == 1f, "a late next step: held at the last step");
      Check.check(SimInterp.alpha(5_000L, 0L, 1_000L, iv) == 1f, "no previous step: the last step");
      // 7. a character blends over its own update gap (tiered zombies move every 2nd-4th step)
      long g0 = 10_000_000L;
      Check.check(SimInterp.prevChangeNs(2, g0, g0 + 2 * iv, iv) == g0, "a 1/2-tier zombie: its previous change");
      Check.check(SimInterp.prevChangeNs(1, g0, g0 + iv, iv) == g0, "moved every step: the last step");
      Check.check(SimInterp.prevChangeNs(9, g0, g0 + 9 * iv, iv) == g0 + 8 * iv, "starts moving after a stop: one interval back");
      Check.check(SimInterp.charAlpha(g0 + 2 * iv, g0, g0 + 2 * iv) == 0f, "gap 2, on its update: the previous position");
      Check.check(Math.abs(SimInterp.charAlpha(g0 + 3 * iv, g0, g0 + 2 * iv) - 0.5f) < 1e-4f, "gap 2, one step on: halfway");
      Check.check(SimInterp.charAlpha(g0 + 9 * iv, g0, g0 + 2 * iv) == 1f, "stopped: held at its last position");
      Check.check(SimInterp.charAlpha(g0, 0L, g0) == 1f, "new: where it is");
      // the horde scenes' burn=false must not fail the scene setup (Scene.apply reads burn=N)
      Check.check(Scene.parseBurn("false") == 0 && Scene.parseBurn(" true ") == 0 && Scene.parseBurn("") == 0 && Scene.parseBurn("12") == 12, "burn=false is no burning crowd");
      // 9. simSlice's shares: every held zombie on one of the expected frames, evenly; a late step leaves none behind but the flush's
      int left = 1800, most = 0, least = 9999;
      for (int j = 1; j <= 4; j++) {
         int k = SimSlice.share(left, j, 4.4F, 32);
         left -= k;
         most = Math.max(most, k);
         least = Math.min(least, k);
      }
      Check.check(left == 0 && most - least <= 1, "simSlice: 1,800 held zombies in four even shares, left " + left);
      Check.check(SimSlice.share(40, 1, 4.4F, 32) == 32 && SimSlice.share(8, 2, 4.4F, 32) == 8, "simSlice: at least the minimum a frame");
      Check.check(SimSlice.share(10, 7, 4.4F, 1) == 10, "simSlice: past the expected frames the rest at once");
      // 8. simStepNominal: within 25 % of 1/hz the nominal step
      Check.check(SimCap.nominalStep(15_400_000L, iv60) && SimCap.nominalStep(17_900_000L, iv60), "a frame early or late: nominal");
      Check.check(!SimCap.nominalStep(25_000_000L, iv60) && !SimCap.nominalStep(0L, iv60), "a long gap: measured");
      // 9. the input poll's seconds: off the cap the frame's own (the aim hold under the cap gets the step's, checked in game)
      Check.check(SimCap.inputSeconds(0.0017F) == 0.0017F, "no cap: the frame's own seconds");
      // extraFrames: over late and early steps the drawn time (what the world reached + time since) never goes back
      drawnClock();
      System.out.println("SimCapTest OK");
   }
}
