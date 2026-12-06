package pzopt;

import java.util.Random;
import zombie.erosion.utils.Noise2D;
import zombie.iso.weather.SimplexNoise;
import zombie.iso.worldgen.WorldGenSimplexGenerator;

/**
 * mc-gen T4: pzopt.FastSimplex.noise(x, y, z) must return SimplexNoise.noise(x, y, z) bit for bit, over the inputs the
 * world generator uses ((square + offset) / 128 or / 16 at a fixed depth) and over random doubles. Also prints the
 * kernel costs the census needs (ns per call, this JVM, not a game run): stock and rewritten 3D simplex, one
 * WorldGenSimplexGenerator square (6 layers + selector), and the erosion Noise2D.layeredNoise (3 layers).
 */
public class FastSimplexTest {
   public static void main(String[] args) {
      if (!FastSimplex.ready()) {
         throw new AssertionError("FastSimplex tables not loaded");
      }
      Random r = new Random(42);
      long n = 0;
      for (int x = -3000; x < 3000; x += 7) {
         for (int y = -3000; y < 3000; y += 11) {
            for (double depth : new double[] {0.13, 0.77, 0.5}) {
               same((x + 0.3141) / 128.0, (y + 0.2718) / 128.0, depth);
               same((x + 0.3141) / 16.0, (y + 0.2718) / 16.0, depth);
               n += 2;
            }
         }
      }
      for (int i = 0; i < 2_000_000; i++) {
         same((r.nextDouble() - 0.5) * 2e5, (r.nextDouble() - 0.5) * 2e5, r.nextDouble());
         n++;
      }
      // integer lattice points and exact simplex boundaries
      for (int i = -50; i < 50; i++) {
         for (int j = -50; j < 50; j++) {
            same(i, j, 0.0);
            same(i / 3.0, j / 3.0, i / 6.0);
            n += 2;
         }
      }
      System.out.println("FastSimplexTest: " + n + " samples bit-identical");

      // kernel costs (informative)
      double sink = 0;
      int reps = 3_000_000;
      for (int warm = 0; warm < 3; warm++) {
         sink += time("stock", reps, true) + time("fast", reps, false);
      }
      long t0 = System.nanoTime();
      for (int i = 0; i < reps; i++) {
         sink += SimplexNoise.noise((i & 1023) / 128.0 + 0.31, (i >> 10) / 128.0 + 0.27, 0.5);
      }
      long t1 = System.nanoTime();
      for (int i = 0; i < reps; i++) {
         sink += FastSimplex.noise((i & 1023) / 128.0 + 0.31, (i >> 10) / 128.0 + 0.27, 0.5);
      }
      long t2 = System.nanoTime();
      WorldGenSimplexGenerator g = new WorldGenSimplexGenerator(12345L);
      int sq = 500_000;
      for (int i = 0; i < sq; i++) {
         sink += g.noise(i & 1023, i >> 10).ore() + g.selector(i & 1023, i >> 10);
      }
      long t3 = System.nanoTime();
      Noise2D e = new Noise2D();
      e.addLayer(1, 0.5F, 3.0F);
      e.addLayer(2, 2.0F, 5.0F);
      e.addLayer(3, 5.0F, 8.0F);
      for (int i = 0; i < reps; i++) {
         sink += e.layeredNoise((i & 1023) / 10.0F, (i >> 10) / 10.0F);
      }
      long t4 = System.nanoTime();
      System.out.printf("FastSimplexTest timing: SimplexNoise.noise3 %.1f ns, FastSimplex %.1f ns, WorldGenSimplexGenerator square (noise+selector, 7 evals + record) %.1f ns, erosion Noise2D.layeredNoise (3 layers) %.1f ns (sink %.3f)%n",
            (t1 - t0) / (double)reps, (t2 - t1) / (double)reps, (t3 - t2) / (double)sq, (t4 - t3) / (double)reps, sink);
   }

   private static double time(String what, int reps, boolean stock) {
      double s = 0;
      for (int i = 0; i < reps; i++) {
         double x = (i & 1023) / 128.0 + 0.31;
         double y = (i >> 10) / 128.0 + 0.27;
         s += stock ? SimplexNoise.noise(x, y, 0.5) : FastSimplex.noise(x, y, 0.5);
      }
      return s;
   }

   private static void same(double x, double y, double z) {
      double a = SimplexNoise.noise(x, y, z);
      double b = FastSimplex.noise(x, y, z);
      if (Double.doubleToRawLongBits(a) != Double.doubleToRawLongBits(b)) {
         throw new AssertionError("differs at " + x + "," + y + "," + z + ": " + a + " vs " + b);
      }
   }
}
