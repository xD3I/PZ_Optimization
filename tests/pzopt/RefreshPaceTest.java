package pzopt;

import java.util.ArrayDeque;
import java.util.Random;

/** RefreshPace against a simulated window server: every refresh a new picture, wherever the deadline is, and the ways out. */
public class RefreshPaceTest {
   private static int frames, once, dropped;
   private static double end;
   private static int slips = 40; // one picture in so many gets in after the deadline

   /** One loop of {@code n} frames: work and jitter in ms, the server's deadline in ms before the glass (direct: at once), the panel's real period. */
   private static void run(RefreshPace p, int n, double work, double jitter, double deadlineMs, double panel, boolean direct, long seed) {
      Random r = new Random(seed);
      double now = 1000.0 + r.nextDouble();
      double origin = r.nextDouble() * panel;
      ArrayDeque<double[]> flight = new ArrayDeque<>();
      frames = once = dropped = 0;
      double last = 0.0;
      for (int i = 0; i < n; i++) {
         double done = now + (work + r.nextDouble() * jitter) / 1e3;
         double dl = i < n / 4 ? deadlineMs + 0.2 * panel * 1e3 : r.nextInt(slips) == 0 ? deadlineMs - 0.35 * panel * 1e3 : deadlineMs; // moves with the load, and single pictures slip through
         double at = direct ? done + 0.002 : origin + Math.ceil((done + dl / 1e3 - origin) / panel) * panel;
         double[] before = flight.peekLast();
         if (!direct && before != null && Math.abs(before[0] - at) < 1e-6) {
            before[2] = 1.0; // replaced before the glass
         }
         flight.add(new double[] {at, done, 0.0});
         now = done;
         if (flight.size() > 8) {
            double[] o = flight.poll();
            boolean count = i > n / 2;
            if (o[2] != 0.0) {
               p.missed(now);
               dropped += count ? 1 : 0;
            } else {
               p.shown(o[0], o[1]);
               frames += count ? 1 : 0;
               once += count && o[0] - last < 1.5 * panel ? 1 : 0;
               last = o[0];
            }
         }
         if (p.pacing(now)) {
            now += p.pause(now);
         }
      }
      end = now;
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what + ": shown " + frames + ", after one refresh " + once + ", dropped " + dropped);
      }
   }

   public static void main(String[] args) {
      for (double hz : new double[] {60.0, 120.0, 144.0}) {
         double period = 1.0 / hz;
         for (double deadline = 1.1 * period * 1e3; deadline < 2.4 * period * 1e3; deadline += 0.13 * period * 1e3) {
            for (long seed = 1; seed <= 4; seed++) {
               RefreshPace p = new RefreshPace();
               p.reset(period);
               run(p, 6000, 0.4 * period * 1e3, 0.3 * period * 1e3, deadline, period, false, seed);
               String where = hz + " Hz, deadline " + deadline + " ms, seed " + seed;
               check(p.state() == RefreshPace.State.PACING, where + " " + p.state());
               check(once >= 0.95 * frames && dropped <= 0.05 * frames, where);
            }
         }
      }
      RefreshPace p = new RefreshPace();
      slips = 8;
      for (double deadline = 9.5; deadline < 18.0; deadline += 0.7) { // a window server that often lets pictures through late, and uneven frames
         for (long seed = 1; seed <= 5; seed++) {
            p.reset(1.0 / 120.0);
            run(p, 8000, 3.0, 5.0, deadline, 1.0 / 120.0, false, seed);
            check(dropped <= 0.06 * (frames + dropped), "late pictures let through, deadline " + deadline + " ms, seed " + seed);
         }
      }
      slips = 40;
      p = new RefreshPace();
      check(!p.pacing(1.0), "no refresh rate: the layer waits");

      p.reset(1.0 / 120.0); // a frame that takes longer than a refresh is never held
      double now = 5.0;
      for (int i = 0; i < 200; i++) {
         now += 0.0101;
         double w = p.pause(now);
         check(i < 2 || w == 0.0, "late frame " + i + " waits " + w);
         p.shown(now + 0.016, now);
      }

      p.reset(1.0 / 120.0);
      run(p, 400, 3, 2, 0, 1.0 / 120.0, true, 7);
      check(p.state() == RefreshPace.State.DIRECT && !p.pacing(1e9), "a way past the window server gets the layer's wait " + p.state());
      p.reset(1.0 / 120.0);
      check(p.pacing(0.0), "a new window learns again");

      run(p, 1200, 3, 1, 14, 1.0 / 60.0, false, 9); // low power mode: says 120 Hz, shows 60
      check(p.state() == RefreshPace.State.DROPPING && !p.pacing(end), "half the pictures dropped " + p.state());
      check(p.pacing(end + 31.0), "asks again after 30 s");

      p.reset(1.0 / 120.0); // hidden window: nothing is shown
      for (int i = 0; i < 5000; i++) {
         p.missed(i / 120.0);
      }
      check(p.pacing(50.0), "a hidden window changes nothing");
      System.out.println("RefreshPaceTest ok");
   }
}
