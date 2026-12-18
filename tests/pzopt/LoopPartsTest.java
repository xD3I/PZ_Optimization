package pzopt;

import java.util.Arrays;
import java.util.Random;

/** The loop pass' small pieces against the loops they replace: key parsing, rain splash slots, puddle flag masks, corner depths. */
public class LoopPartsTest {
   public static void main(String[] args) {
      keys();
      splashes();
      masks();
      depths();
      System.out.println("LoopPartsTest: ok");
   }

   private static void keys() {
      long[] none = LoopAb.parse("none");
      Check.check(none[0] == 0L && none[1] == 0L, "none");
      long[] two = LoopAb.parse("L6, F5");
      Check.check(two[0] == 1L << LoopAb.I_L6 && two[1] == 1L << LoopAb.I_F5 - 64, "two ids");
      long[] all = LoopAb.parse("all");
      Check.check(Long.bitCount(all[0]) + Long.bitCount(all[1]) >= 81, "all");
      Check.check(LoopAb.L6 && LoopAb.on(LoopAb.I_L6), "on by default (loops=exact holds L6)");
   }

   private static void splashes() {
      Random r = new Random(11);
      long starts = 0;
      for (int n : new int[] {1, 2, 3, 5, 12, 48, 100, 333, 800, 4000}) {
         for (float advance : new float[] {0.01F, 0.04F, 0.3F, 1.5F}) {
            float[] f = new float[64], g;
            byte[] a = new byte[64], b;
            for (int i = 0; i < 64; i++) {
               f[i] = r.nextBoolean() ? -1.0F : r.nextFloat();
            }
            g = f.clone();
            b = a.clone();
            long live = RainSplashes.liveOf(f);
            long seed = r.nextLong() | 1L;
            for (int frame = 0; frame < 4000; frame++) {
               RainSplashes.seed(seed);
               RainSplashes.stepScan(g, b, n, advance);
               long after = RainSplashes.seed();
               RainSplashes.seed(seed);
               live = RainSplashes.step(f, a, live, n, advance);
               Check.check(RainSplashes.seed() == after, "the same random draws, n=" + n + " frame " + frame);
               Check.check(Arrays.equals(f, g) && Arrays.equals(a, b), "the same slots, n=" + n + " frame " + frame);
               Check.check(live == RainSplashes.liveOf(f), "the mask, n=" + n + " frame " + frame);
               seed = after;
               for (int i = 0; i < 64; i++) {
                  starts += a[i] >> 1;
                  a[i] = b[i] = 0;
               }
            }
         }
      }
      Check.check(starts > 10000, "splashes started: " + starts);
   }

   private static void masks() {
      Random r = new Random(3);
      byte[] flags = new byte[64];
      for (int c = 0; c < 20000; c++) {
         r.nextBytes(flags);
         long want = 0L;
         for (int i = 0; i < 64; i++) {
            want |= (long)(flags[i] & 1) << i;
         }
         Check.check(PuddleCache.flagMask64(flags) == want, "flag mask");
      }
   }

   private static void depths() {
      Random r = new Random(5);
      float[] out = new float[32];
      for (int c = 0; c < 200000; c++) {
         int camX = r.nextInt(16000) - 200, camY = r.nextInt(16000) - 200;
         int x = camX + r.nextInt(160) - 80, y = camY + r.nextInt(160) - 80, z = r.nextInt(64) - 32;
         float jx = c % 5 == 0 ? 0.0F : (r.nextFloat() - 0.5F) * 0.2F, jy = c % 7 == 0 ? 0.0F : (r.nextFloat() - 0.5F) * 0.2F;
         SquareDepth.corners(out, 7, 8, camX, camY, x, y, z, jx, jy, 0.001F);
         Check.check(SquareDepth.sameAsStock(out, 7, 8, camX, camY, x, y, z, jx, jy, 0.001F), "depth of " + x + "," + y + "," + z + " from " + camX + "," + camY);
      }
   }
}
