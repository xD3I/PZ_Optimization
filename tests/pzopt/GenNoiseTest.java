package pzopt;

import java.util.List;
import java.util.Random;
import zombie.iso.worldgen.WorldGenSimplexGenerator;
import zombie.iso.worldgen.biomes.BiomeNoise;

/**
 * genNoiseMemo / genRegexCache (mc-gen): pzopt.GenNoise must hand back the generator's own doubles for every square,
 * across block evictions, negative coordinates and a change of generator (seed); pzopt.Gen.isProtected must answer
 * as the stock String.matches loop for the globs the worldgen Lua uses.
 */
public class GenNoiseTest {
   public static void main(String[] args) {
      WorldGenSimplexGenerator a = new WorldGenSimplexGenerator(12345L);
      WorldGenSimplexGenerator b = new WorldGenSimplexGenerator(-987654321L);
      GenNoise m = new GenNoise();
      Random r = new Random(7);
      long checks = 0;
      // dense sweep over more blocks than the LRU holds (evictions), twice, with negative coordinates
      for (int pass = 0; pass < 2; pass++) {
         for (int x = -100; x < 140; x += 3) {
            for (int y = -60; y < 200; y += 5) {
               check(m, a, x, y);
               checks++;
            }
         }
      }
      // random access, alternating generators (the memo must drop the other seed's values)
      for (int i = 0; i < 20000; i++) {
         int x = r.nextInt(40000) - 20000;
         int y = r.nextInt(40000) - 20000;
         check(m, (i & 1) == 0 ? a : b, x, y);
         check(m, (i & 1) == 0 ? a : b, x, y);
         checks += 2;
      }
      // repeated calls in one generation block (the real pattern: several getMapBiome per square)
      for (int rep = 0; rep < 7; rep++) {
         for (int x = 8000; x < 8016; x++) {
            for (int y = 11200; y < 11216; y++) {
               check(m, a, x, y);
               checks++;
            }
         }
      }
      // genFastSimplex: GenParams through FastSimplex must equal the generator's own calls
      for (WorldGenSimplexGenerator g : new WorldGenSimplexGenerator[] {a, b}) {
         for (int i = 0; i < 50000; i++) {
            int x = r.nextInt(60000) - 30000;
            int y = r.nextInt(60000) - 30000;
            BiomeNoise want = g.noise(x, y);
            BiomeNoise got = GenParams.biomeNoise(g, x, y);
            if (!want.equals(got) || !same(g.selector(x, y), GenParams.selector(g, x, y))) {
               throw new AssertionError("GenParams differs at " + x + "," + y + ": " + want + " vs " + got);
            }
            checks++;
         }
      }
      if (m.hits == 0 || m.misses == 0) {
         throw new AssertionError("memo never hit or never missed: hits=" + m.hits + " misses=" + m.misses);
      }

      String[] tiles = {"vegetation_groundcover_01_5", "blends_natural_01_64", "e_newgrass_1_12", "f_bushes_1_3", "a.b?c", "Road_x",
            "vegetation_trees_01_8", "", "jumbo_tree_01_1"};
      List<String> globs = List.of("vegetation_*", "e_newgrass_1_*", "f_bush?s_1_3", "a.b?c", "jumbo_tree_0?_1", "Road_*");
      for (String t : tiles) {
         for (int n = 0; n <= globs.size(); n++) {
            List<String> sub = globs.subList(0, n);
            boolean stock = false;
            for (String check : sub) {
               check = "^" + check;
               check = check.replace(".", "\\.");
               check = check.replace("*", ".*");
               check = check.replace("?", ".?");
               if (t.matches(check)) {
                  stock = true;
                  break;
               }
            }
            if (Gen.isProtected(sub, t) != stock) {
               throw new AssertionError("isProtected differs for " + t + " " + sub);
            }
         }
      }
      System.out.println("GenNoiseTest: " + checks + " squares bit-identical (hits " + m.hits + ", misses " + m.misses + "), isProtected ok");
   }

   private static void check(GenNoise m, WorldGenSimplexGenerator g, int x, int y) {
      BiomeNoise want = g.noise(x, y);
      BiomeNoise got = m.noise(g, x, y);
      double ws = g.selector(x, y);
      double gs = m.selector(g, x, y);
      if (!same(want.landscape(), got.landscape()) || !same(want.plant(), got.plant()) || !same(want.bush(), got.bush())
            || !same(want.temperature(), got.temperature()) || !same(want.hygrometry(), got.hygrometry()) || !same(want.ore(), got.ore())
            || !same(ws, gs)) {
         throw new AssertionError("noise differs at " + x + "," + y + ": " + want + " vs " + got + " sel " + ws + " vs " + gs);
      }
   }

   private static boolean same(double p, double q) {
      return Double.doubleToRawLongBits(p) == Double.doubleToRawLongBits(q);
   }
}
