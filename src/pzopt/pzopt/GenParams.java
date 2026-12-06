package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import zombie.iso.worldgen.WorldGenSimplexGenerator;
import zombie.iso.worldgen.biomes.BiomeNoise;

/**
 * genFastSimplex (mc-gen T4): a WorldGenSimplexGenerator's seven layers (six BiomeNoise layers and the selector) read
 * once by reflection and evaluated through pzopt.FastSimplex with the stock expression
 * {@code noise((x + offsetX) / scale, (y + offsetY) / scale, depth)}; the selector as stock {@code (n + 1.0) / 2.0}.
 * Bit-identical to the generator's own calls (FastSimplexTest covers the kernel, GenNoiseTest the generator).
 */
public final class GenParams {
   private GenParams() {
   }

   private static volatile WorldGenSimplexGenerator owner;
   private static volatile double[] p; // 7 x {offsetX, offsetY, depth, scale}: tree, plant, bush, temperature, hygrometry, ore, selector

   public static boolean ready() {
      return FastSimplex.ready();
   }

   private static double rec(Object record, String name) throws Exception {
      for (RecordComponent c : record.getClass().getRecordComponents()) {
         if (c.getName().equals(name)) {
            Method m = c.getAccessor();
            m.setAccessible(true);
            return (Double)m.invoke(record);
         }
      }
      throw new NoSuchFieldException(name);
   }

   /** The generator's layer parameters, or null when they cannot be read (the caller then uses the generator). */
   public static double[] of(WorldGenSimplexGenerator gen) {
      if (gen == owner) {
         return p;
      }
      synchronized (GenParams.class) {
         if (gen == owner) {
            return p;
         }
         double[] q = null;
         try {
            Field fn = WorldGenSimplexGenerator.class.getDeclaredField("noises");
            Field fs = WorldGenSimplexGenerator.class.getDeclaredField("selector");
            fn.setAccessible(true);
            fs.setAccessible(true);
            Object noises = fn.get(gen);
            String[] names = {"tree", "plant", "bush", "temperature", "hygrometry", "ore"};
            Object[] g = new Object[7];
            for (int i = 0; i < 6; i++) {
               for (RecordComponent c : noises.getClass().getRecordComponents()) {
                  if (c.getName().equals(names[i])) {
                     Method m = c.getAccessor();
                     m.setAccessible(true);
                     g[i] = m.invoke(noises);
                  }
               }
            }
            g[6] = fs.get(gen);
            q = new double[28];
            for (int i = 0; i < 7; i++) {
               q[i * 4] = rec(g[i], "offsetX");
               q[i * 4 + 1] = rec(g[i], "offsetY");
               q[i * 4 + 2] = rec(g[i], "depth");
               q[i * 4 + 3] = rec(g[i], "scale");
            }
         } catch (Exception e) {
            Log.info("genFastSimplex: generator parameters unreadable, stock noise used: " + e);
            q = null;
         }
         p = q;
         owner = gen;
         return q;
      }
   }

   private static double layer(double[] q, int i, int x, int y) {
      int o = i * 4;
      return FastSimplex.noise(((double)x + q[o]) / q[o + 3], ((double)y + q[o + 1]) / q[o + 3], q[o + 2]);
   }

   /** gen.noise(x, y) through FastSimplex. */
   public static BiomeNoise biomeNoise(WorldGenSimplexGenerator gen, int x, int y) {
      double[] q = of(gen);
      if (q == null) {
         return gen.noise(x, y);
      }
      return new BiomeNoise(layer(q, 0, x, y), layer(q, 1, x, y), layer(q, 2, x, y), layer(q, 3, x, y), layer(q, 4, x, y), layer(q, 5, x, y));
   }

   /** gen.selector(x, y) through FastSimplex. */
   public static double selector(WorldGenSimplexGenerator gen, int x, int y) {
      double[] q = of(gen);
      if (q == null) {
         return gen.selector(x, y);
      }
      return (layer(q, 6, x, y) + 1.0) / 2.0;
   }
}
