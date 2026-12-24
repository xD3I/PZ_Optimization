package pzopt;

import java.util.Arrays;
import java.util.Locale;

/**
 * liquidDistancePct: a wound's blood lands that share of the distance away, as much of it as before; the same at every frame rate; no jet leaves faster
 * than a blow of its strength throws one; what still flows stays where it is when the anchor moves.
 */
public class LiquidDistanceTest {
   private static final float H = 1.2F;

   /** Where the drops come down (LiquidGlsl.BALLISTIC with no wind), a place a drop of each event's middle, as often as it has drops. */
   private static double[] land(float reach, float fps, int[] drops, double[] fastest) {
      LiquidSource s = new LiquidSource();
      s.reach = reach;
      LiquidGpu.Params q = new LiquidGpu.Params();
      q.dt = 1F / fps;
      double[] d = new double[2_000_000];
      int n = 0;
      for (int i = 0; i < 400; i++) {
         s.wound(true, 0.010F, 0F, 0F, H, 0.6F, 0.8F, 1F, 1F, 0.5F);
         while (s.active() > 0) {
            s.emit(q);
            for (int e = 0; e < q.nEvents; e++) {
               float[] a = q.events;
               int o = e * LiquidGpu.EVENT;
               double x = a[o], y = a[o + 1], z = a[o + 2], vx = a[o + 4], vy = a[o + 5], vz = a[o + 6], dt = 1 / 480.0;
               fastest[0] = Math.max(fastest[0], Math.sqrt(vx * vx + vy * vy + vz * vz));
               while (z > 0) {
                  double k = 1 / (1 + Air.DRAG / a[o + 12] * Math.sqrt(vx * vx + vy * vy + vz * vz) * dt);
                  vx *= k;
                  vy *= k;
                  vz = vz * k - Air.GRAVITY * dt;
                  x += vx * dt;
                  y += vy * dt;
                  z += vz * dt;
               }
               for (int k = 0; k < (int)a[o + 10]; k++) {
                  d[n++] = Math.sqrt(x * x + y * y);
               }
            }
         }
      }
      drops[0] = n;
      d = Arrays.copyOf(d, n);
      Arrays.sort(d);
      return d;
   }

   public static void main(String[] args) {
      int[] n = new int[1], n1 = new int[1];
      double[] v = new double[1], was = land(1F, 120F, n1, v);
      double mid = was[was.length / 2], far = was[(int)(was.length * 0.95)];
      Check.check(v[0] < 6F * 1.6, "a jet leaves at " + v[0] + " squares a second");
      StringBuilder line = new StringBuilder();
      for (int pct : new int[] {10, 25, 50, 75, 125, 150, 200}) {
         double[] d = land(pct / 100F, 120F, n, new double[1]);
         double m = d[d.length / 2] / mid, f = d[(int)(d.length * 0.95)] / far;
         line.append(String.format(Locale.ROOT, " %d %%: %.2f m (%.3f, far ones %.3f)", pct, d[d.length / 2], m, f));
         Check.check(Math.abs(m - pct / 100.0) < 0.12 * pct / 100.0 + 0.04 && Math.abs(f - pct / 100.0) < 0.12 * pct / 100.0 + 0.04, "the distance follows:" + line);
         Check.check(Math.abs(n[0] - n1[0]) < 0.01 * n1[0], "as much blood: " + n[0] + " drops, " + n1[0] + " at 100 %");
      }
      for (int fps : new int[] {20, 30, 60, 144, 240, 500}) {
         double[] d = land(1F, fps, n, new double[1]);
         Check.check(Math.abs(d[d.length / 2] / mid - 1) < 0.05 && Math.abs(d[(int)(d.length * 0.95)] / far - 1) < 0.05, fps + " fps: lands at " + d[d.length / 2] + ", " + mid + " at 120");
         Check.check(Math.abs(n[0] - n1[0]) < 0.03 * n1[0], fps + " fps: " + n[0] + " drops, " + n1[0] + " at 120");
      }
      for (float vz : new float[] {-1F, 0F, 0.6F, 3F}) {
         Check.check(LiquidSource.slower(vz, H, 1F) == 1F, "100 %: as thrown");
         Check.check(LiquidSource.slower(vz, H, 0.5F) > 0.5F == vz > 0F || vz == 0F, "half as far: " + LiquidSource.slower(vz, H, 0.5F));
      }
      LiquidSource s = new LiquidSource();
      LiquidGpu.Params q = new LiquidGpu.Params();
      q.dt = LiquidSource.STEP;
      s.jet(LiquidSource.BLOOD, true, 0.010F, 26F, 3F, 0.1F, 0.1F, 0F, 0F, 0.03F, 5F, 0F, 1F, 0.03F, 0.01F, 100F);
      s.shift(-25, 4);
      for (int i = 0; i < 60; i++) {
         s.emit(q);
         for (int e = 0; e < q.nEvents; e++) {
            Check.check(Math.abs(q.events[e * LiquidGpu.EVENT] - 1F) < 0.1F && Math.abs(q.events[e * LiquidGpu.EVENT + 1] - 7F) < 0.1F, "the jet moved with the anchor: " + q.events[e * LiquidGpu.EVENT]);
         }
      }
      System.out.println(String.format(Locale.ROOT, "LiquidDistanceTest: 100 %%: %.2f m, 95 %% within %.2f, fastest %.1f m/s;%s", mid, far, v[0], line));
   }
}
