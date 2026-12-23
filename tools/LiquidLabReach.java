package pzopt;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import org.lwjgl.BufferUtils;

/**
 * liquid-lab.sh /tmp/x scene=reach blow=bat|katana|shot|shotgun|kill|... : how far from the wound its drops come down on open flat ground. The gore the game
 * throws for a blow is played back (CombatManager.splash: about 7 tries, one in 3 a piece, hit direction x the weapon's PushBackMod x 1.5 to 5), each
 * piece as Liquid.giblet takes it. Per blow type: every drop, the drops of the jets and of the mist, and the furthest drop of each blow.
 */
final class LiquidLabReach {
   static String blow = "bat,katana,shot,shotgun,kill,gore";
   static int blows = 40;
   static float reach = 1F; // liquidDistancePct / 100

   static void run(LiquidGpu.Params q, int fps, float much) {
      for (int l = 0; l < 2; l++) for (int i = 0; i < 4096; i++) { // open ground under the sky, nothing on it
         q.world[i | l << 12] = 128 | 64 | (l == 0 ? 1 : 0);
         q.world[32768 + (i | l << 12)] = 0;
      }
      FloatBuffer P = BufferUtils.createFloatBuffer(q.particles * 4), V = BufferUtils.createFloatBuffer(q.particles * 4), X = BufferUtils.createFloatBuffer(q.particles * 4);
      System.out.printf(Locale.ROOT, "blow       amount wind fps | drops a blow | all: median  95 %%  99 %%   max | jets: 50   95   max | mist: 50   95   max | furthest of a blow: median  90 %% | over 3 m, 5 m, 10 m (%%)%n");
      for (String name : blow.split(",")) {
         float push = switch (name) { case "shot" -> 0.3F; case "shotgun" -> 0.8F; case "strong" -> 1F; default -> 0.5F; };
         Random r = new Random(7);
         LiquidSource s = new LiquidSource();
         ArrayList<Float> jets = new ArrayList<>(), mist = new ArrayList<>(), far = new ArrayList<>();
         double t = 0;
         s.reach = reach;
         q.reach = reach;
         for (int b = 0; b < blows; b++) {
            s.clear();
            s.slot = s.top = 0;
            q.wipe = true;
            int n = 0, tries = name.equals("gore") ? 15 : 7, one = name.equals("gore") ? 1 : 3;
            for (int i = 0; i < tries; i++) {
               n += r.nextInt(one) == 0 ? 1 : 0;
            }
            float a = r.nextFloat() * 6.2831853F, hx = (float)Math.cos(a), hy = (float)Math.sin(a), ax = push * (1.5F + 3.5F * r.nextFloat()), ay = push * (1.5F + 3.5F * r.nextFloat());
            float[][] g = new float[Math.max(1, n) + (name.equals("kill") ? 2 : 0)][];
            for (int i = 0; i < g.length; i++) {
               g[i] = i < Math.max(1, n) ? new float[] {hx * ax, hy * ay} : new float[] {hx * push * 1.5F, hy * push * 1.5F};
            }
            for (int i = 0; i < g.length; i++) {
               float v = (float)Math.hypot(g[i][0], g[i][1]);
               s.wound(true, q.spacing, 0.5F, 0.5F, 0.5F * 2.4494898F, g[i][0] / v, g[i][1] / v, Math.min(1.7F, 0.75F + 0.2F * v), i == 0 ? 1F : 0.35F, much);
            }
            float[] was = new float[q.particles];
            boolean[] fine = new boolean[q.particles];
            float most = 0F;
            for (int f = 0; f < 4 * fps; f++) {
               q.frame++;
               q.time = t;
               q.dt = 1F / fps;
               q.gust[0] = (float)(t * q.gust[2]);
               q.gust[1] = (float)(t * q.gust[3]);
               q.gx = q.gy = 0.5F;
               s.emit(q);
               LiquidGpu.sim(q);
               q.world = q.light = null;
               q.land = false;
               t += q.dt;
               int top = LiquidGpu.particles(P, V, X), alive = 0;
               for (int i = 0; i < top; i++) {
                  float left = P.get(i * 4 + 3);
                  if (left > 0F) {
                     alive++;
                     if (was[i] <= 0F) {
                        fine[i] = V.get(i * 4 + 3) > 1.5F;
                     }
                  } else if (was[i] > 0F) {
                     float d = (float)Math.hypot(P.get(i * 4) - 0.5F, P.get(i * 4 + 1) - 0.5F);
                     (fine[i] ? mist : jets).add(d);
                     most = Math.max(most, d);
                  }
                  was[i] = left;
               }
               if (alive == 0 && s.active() == 0) {
                  break;
               }
            }
            far.add(most);
         }
         float[] j = sorted(jets), m = sorted(mist), w = sorted(far), all = new float[j.length + m.length];
         System.arraycopy(j, 0, all, 0, j.length);
         System.arraycopy(m, 0, all, j.length, m.length);
         Arrays.sort(all);
         System.out.printf(Locale.ROOT, "%-9s %5.0f %% %4.1f %3d | %6.0f | %5.2f %5.2f %5.2f %5.2f | %5.2f %5.2f %5.2f | %5.2f %5.2f %5.2f | %5.2f %5.2f | %4.1f %4.1f %4.1f%n", name, much * 200F, Math.hypot(q.windX, q.windY), fps, (double)all.length / blows,
            at(all, 0.5), at(all, 0.95), at(all, 0.99), at(all, 1), at(j, 0.5), at(j, 0.95), at(j, 1), at(m, 0.5), at(m, 0.95), at(m, 1), at(w, 0.5), at(w, 0.9), over(all, 3F), over(all, 5F), over(all, 10F));
      }
   }

   private static float[] sorted(ArrayList<Float> l) {
      float[] a = new float[l.size()];
      for (int i = 0; i < a.length; i++) {
         a[i] = l.get(i);
      }
      Arrays.sort(a);
      return a;
   }

   private static float at(float[] a, double p) {
      return a.length == 0 ? 0F : a[(int)Math.round((a.length - 1) * p)];
   }

   private static double over(float[] a, float d) {
      int n = 0;
      for (float x : a) {
         n += x > d ? 1 : 0;
      }
      return 100.0 * n / Math.max(1, a.length);
   }
}
