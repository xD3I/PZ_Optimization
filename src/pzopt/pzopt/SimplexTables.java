package pzopt;

import java.lang.reflect.Field;
import zombie.iso.weather.SimplexNoise;

/** genNoiseGpu: the game's own SimplexNoise tables (perm, permMod12, grad3), read once, packed for the compute shader. */
final class SimplexTables {
   private SimplexTables() {
   }

   /** perm[512], permMod12[512], grad3 as 12 x {x, y, z} ints (the components are -1, 0 or 1). */
   static int[] ints() throws Exception {
      int[] out = new int[512 + 512 + 36];
      short[] perm = (short[])field("perm").get(null);
      short[] pm12 = (short[])field("permMod12").get(null);
      Object[] grad3 = (Object[])field("grad3").get(null);
      for (int i = 0; i < 512; i++) {
         out[i] = perm[i];
         out[512 + i] = pm12[i];
      }
      for (int g = 0; g < 12; g++) {
         Object o = grad3[g];
         for (int c = 0; c < 3; c++) {
            Field f = o.getClass().getDeclaredField(c == 0 ? "x" : c == 1 ? "y" : "z");
            f.setAccessible(true);
            double d = f.getDouble(o);
            if (d != -1.0 && d != 0.0 && d != 1.0 || Double.doubleToRawLongBits(d) == Long.MIN_VALUE) { // -0.0 would differ from the shader's +0.0
               throw new IllegalStateException("grad3 component " + d);
            }
            out[1024 + g * 3 + c] = (int)d;
         }
      }
      return out;
   }

   private static Field field(String name) throws Exception {
      Field f = SimplexNoise.class.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }
}
