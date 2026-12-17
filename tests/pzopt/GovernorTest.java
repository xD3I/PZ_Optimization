package pzopt;

import java.io.BufferedReader;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * pzopt.Governor's controller against a game model: each frame has a game-thread cost and a GPU cost (ms); pulled rungs cut
 * the game thread's by their true gain (which may differ from the expected one), dynamic resolution the GPU's; the step is
 * the larger. Checks: it settles (no limit cycle) under any constant load, never more than a few switches a minute, gives
 * everything back when the load goes, never pulls the wrong wall's ladder, ignores hitches. Arguments: pzopt-overlay.out files
 * to replay (recorded frames), [target fps first].
 */
public class GovernorTest {
   static final class Sim {
      final Governor.Controller c;
      final double[] trueGain;
      final double budget;
      long now = 1_000_000_000L;
      int frames, missed, missedStock, switches;
      long lastSwitch, firstPull;
      final List<String> log = new ArrayList<>();

      Sim(double fps, double... trueGain) {
         int n = Governor.RUNGS.length;
         boolean[] gpu = new boolean[n];
         float[] gain = new float[n];
         for (int i = 0; i < n; i++) {
            gpu[i] = Governor.RUNGS[i].gpu();
            gain[i] = Governor.RUNGS[i].gain();
         }
         this.c = new Governor.Controller(gpu, gain);
         this.trueGain = trueGain;
         this.budget = 1e9 / fps;
      }

      final boolean[] usable = {true, true, true, true};
      double debt;

      void frame(double gameMs, double gpuMs) {
         double g = gameMs;
         for (int r = 0; r < 4; r++) {
            if (r != 2 && !Governor.RUNGS[r].gpu() && this.c.isPulled(r)) {
               g *= 1 - this.trueGain[r];
            }
         }
         if (this.c.isPulled(2)) { // simulation at 60 Hz: the share trueGain[2] of a step is simulation, only in the frames that step
            double frameMs = Math.max(g, Math.max(gpuMs, this.budget / 1e6));
            this.debt += frameMs;
            if (this.debt < 1000.0 / 60) {
               g *= 1 - this.trueGain[2];
            } else {
               this.debt = Math.min(this.debt - 1000.0 / 60, 8);
            }
         }
         double p = gpuMs;
         if (this.c.isPulled(3)) {
            p = Math.min(p, Math.max(p * (1 - this.trueGain[3]), this.budget * 0.9 / 1e6)); // its own controller: 90 % of the budget
         }
         double step = Math.max(g, p);
         this.frames++;
         if (step * 1e6 > this.budget) {
            this.missed++;
         }
         if (Math.max(gameMs, gpuMs) * 1e6 > this.budget) {
            this.missedStock++;
         }
         this.now += (long)Math.max(step * 1e6, this.budget);
         int d = this.c.frame(this.now, (long)(step * 1e6), (long)(g * 1e6), this.budget, this.usable);
         if (d != 0) {
            this.switches++;
            this.lastSwitch = this.now;
            if (d > 0 && this.firstPull == 0L) {
               this.firstPull = this.now;
            }
            this.log.add(String.format(java.util.Locale.ROOT, "%.1f s %+d", (this.now - 1_000_000_000L) / 1e9, d));
         }
      }

      double seconds() {
         return (this.now - 1_000_000_000L) / 1e9;
      }
   }

   static double noise(Random r) { // frame to frame: +-8 %, one frame in 60 a 2x spike, one in 2000 a 200 ms stall
      double n = 1 + r.nextGaussian() * 0.08;
      int k = r.nextInt(2000);
      return k == 0 ? 25 : k < 33 ? n * 2 : Math.max(0.3, n);
   }

   public static void main(String[] args) throws Exception {
      Random r = new Random(5);
      int worst = 0;
      // constant loads, wrong gain guesses included: settles, few switches
      for (double load = 0.4; load <= 2.5; load += 0.05) {
         for (double[] g : new double[][] {{.14, .2, .5, .5}, {.0, .0, .1, .1}, {.35, .45, .6, .6}}) {
            for (boolean gpu : new boolean[] {false, true}) {
               Sim s = new Sim(120, g);
               double ms = 1000.0 / 120 * load;
               while (s.seconds() < 300) {
                  double n = noise(r);
                  s.frame(gpu ? Math.min(ms * 0.5, 4) : ms * n, gpu ? ms * n : Math.min(ms * 0.5, 4));
               }
               int late = (int)s.log.stream().filter(l -> Double.parseDouble(l.substring(0, l.indexOf(' '))) > 150).count();
               String what = "load " + load + (gpu ? " gpu " : " game ") + java.util.Arrays.toString(g) + ": " + s.log;
               Check.check(s.switches <= 12, "few switches in 300 s at a constant " + what);
               Check.check(late <= 4, "settled after 150 s at a constant " + what);
               Check.check(load > 0.9 || s.switches == 0, "nothing pulled with room, " + what);
               Check.check(load < 1.2 || s.switches > 0, "pulled when it misses, " + what);
               for (String l : s.log) {
                  Check.check(l.endsWith("4") == gpu, "the wall's own ladder, " + what);
               }
               worst = Math.max(worst, s.switches);
            }
         }
      }
      // load swinging across the line at several periods: bounded switches a minute
      double worstPerMin = 0;
      for (double period = 2; period <= 120; period *= 1.5) {
         Sim s = new Sim(120, .14, .2, .5, .5);
         while (s.seconds() < 600) {
            double load = 1.0 + 0.6 * Math.signum(Math.sin(s.seconds() * 2 * Math.PI / period));
            s.frame(1000.0 / 120 * load * noise(r), 3);
         }
         worstPerMin = Math.max(worstPerMin, s.switches / (s.seconds() / 60));
         Check.check(s.switches / (s.seconds() / 60) <= 8, "a load swinging every " + period + " s: " + s.switches + " switches in " + s.seconds() + " s");
      }
      // a fight of a minute: pulled within a few seconds, all back within a minute and a half after it
      Sim f = new Sim(120, .14, .2, .5, .5);
      while (f.seconds() < 30) {
         f.frame(5 * noise(r), 3);
      }
      Check.check(f.switches == 0, "calm: nothing");
      while (f.seconds() < 90) {
         f.frame(14 * noise(r), 3);
      }
      Check.check(f.c.pulled == 3 && f.firstPull < 33_500_000_000L + 1_000_000_000L, "the fight pulls the game thread's ladder, the first rung within 3.5 s: " + f.log);
      while (f.seconds() < 180) {
         f.frame(5 * noise(r), 3);
      }
      Check.check(f.c.pulled == 0, "the calm after it gives everything back: " + f.log);
      // hitches alone, and stops (a load of seconds), pull nothing
      Sim h = new Sim(120, .14, .2, .5, .5);
      for (int i = 0; i < 20000; i++) {
         h.frame(i % 50 == 0 ? 60 : i % 5000 == 0 ? 4000 : 5, 3);
      }
      Check.check(h.switches == 0, "hitches pull nothing: " + h.log);
      // no target (uncapped, governorFps 0): nothing; a rung the minimum fps forbids is skipped
      Governor.Controller c = new Governor.Controller(new boolean[] {false, false, false, true}, new float[4]);
      for (int i = 0; i < 10000; i++) {
         Check.check(c.frame(i * 20_000_000L, 20_000_000L, 20_000_000L, 0.0, new boolean[] {true, true, true, true}) == 0, "no target, no change");
      }
      for (int i = 10000; i < 20000; i++) {
         Check.check(c.frame(i * 20_000_000L, 20_000_000L, 20_000_000L, 8e6, new boolean[] {true, true, false, true}) != 3, "an unusable rung is never pulled");
      }
      Check.check(c.pulled == 2, "the usable ones are");
      Check.check(Governor.targetFps(true, 60, 0) == 0 && Governor.targetFps(false, 60, 200) == 60 && Governor.targetFps(true, 60, 200) == 200, "target");
      // the layer under the player's choices
      Check.check(Config.govern("notAKey", "true") == false, "only live keys");
      Check.check(Config.govern("zombieOffscreenMin", "true") && Config.reloadLive("zombieOffscreenMin") && Config.ZOMBIE_OFFSCREEN_MIN, "a live key's value applies");
      Check.check(Config.govern("zombieOffscreenMin", null) && Config.reloadLive("zombieOffscreenMin") && !Config.ZOMBIE_OFFSCREEN_MIN, "and is taken back");
      System.setProperty("pzopt.zombieLadder", "false");
      Check.check(!Config.govern("zombieLadder", "true"), "a pinned key is left alone");
      Config.govern("zombieLadder", null);
      System.clearProperty("pzopt.zombieLadder");
      for (int rep = 0; rep < 5; rep++) {
         long t = System.nanoTime();
         for (int i = 0; i < 200; i++) {
            Config.reloadLive("simRateHz");
         }
         if (args.length > 0) {
            System.out.printf(java.util.Locale.ROOT, "Config.reloadLive: %.1f us%n", (System.nanoTime() - t) / 1e3 / 200);
         }
      }
      System.out.printf(java.util.Locale.ROOT, "GovernorTest ok (constant loads: at most %d switches in 300 s; swinging loads: at most %.1f a minute)%n", worst, worstPerMin);
      if (args.length > 1) {
         replay(args);
      }
   }

   /** args[0] = target fps; the rest pzopt-overlay.out files: fps,frametime,gpu_ms,cpu_load,gpu_load,game_load,... */
   static void replay(String[] args) throws Exception {
      double fps = Double.parseDouble(args[0]);
      for (int a = 1; a < args.length; a++) {
         List<double[]> rows = new ArrayList<>();
         try (BufferedReader in = new BufferedReader(new FileReader(args[a]))) {
            String line = in.readLine();
            while ((line = in.readLine()) != null) {
               String[] p = line.split(",");
               try {
                  rows.add(new double[] {Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[5]) / 100});
               } catch (RuntimeException e) {
                  // a cut line
               }
            }
         }
         rows = rows.subList(Math.max(0, (int)(rows.size() * 0.4)), rows.size()); // past the boot and the load
         Sim s = new Sim(fps, .14, .2, .5, .5);
         int i = 0, loops = 0;
         while (loops < 6) { // the recording six times over
            double[] row = rows.get(i);
            if (row[0] < 1000) {
               s.frame(Math.min(row[0], row[0] * Math.max(row[2], 0.05)), Math.max(row[1], row[2] < 0.85 ? row[0] * 0.95 : 0));
            }
            if (++i == rows.size()) {
               i = 0;
               loops++;
            }
         }
         String n = args[a].replaceAll(".*/runs/", "").replaceAll("/pzopt-overlay.out", "");
         System.out.printf(java.util.Locale.ROOT, "%-46s %6d frames, target %.0f: %5.1f min, %2d switches (%.1f/min), frames over budget %.1f -> %.1f %%, on at the end %d: %s%n", n, s.frames, fps,
            s.seconds() / 60, s.switches, s.switches / (s.seconds() / 60), 100.0 * s.missedStock / s.frames, 100.0 * s.missed / s.frames, s.c.pulled,
            s.log.size() > 12 ? s.log.subList(0, 12) + " ..." : s.log);
      }
   }
}
