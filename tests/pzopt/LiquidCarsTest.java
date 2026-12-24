package pzopt;

import org.joml.Matrix4f;
import org.joml.Vector4f;

/** liquidCars: the matrix a body is baked with puts a place on the texel the shaders look it up at (LiquidCarsGlsl.chartAt), and the five charts fit the layer. */
public class LiquidCarsTest {
   public static void main(String[] args) {
      java.util.Random rnd = new java.util.Random(5);
      for (int car = 0; car < 200; car++) {
         float[] m = new float[LiquidCarsGlsl.VEC * 4];
         float w = 1.4F + rnd.nextFloat(), h = 1F + 1.4F * rnd.nextFloat(), l = 3F + 4F * rnd.nextFloat(), z = rnd.nextFloat() - 0.5F;
         m[7] = w * 0.5F + 0.14F;
         m[11] = -h * 0.5F - 0.35F;
         m[16] = h * 0.5F + 0.22F;
         m[15] = z - l * 0.5F - 0.2F;
         m[17] = z + l * 0.5F + 0.2F;
         m[18] = LiquidCars.scale(m);
         for (int k = 0; k < 5; k++) {
            int[] r = LiquidCarsGpu.rect(m, k);
            Check.check(r[0] >= 0 && r[1] >= 0 && r[0] + r[2] <= LiquidCarsGlsl.W && r[1] + r[3] <= LiquidCarsGlsl.H, "chart " + k + " leaves the layer: " + java.util.Arrays.toString(r));
            for (int o = 0; o < k; o++) {
               int[] q = LiquidCarsGpu.rect(m, o);
               Check.check(r[0] >= q[0] + q[2] || q[0] >= r[0] + r[2] || r[1] >= q[1] + q[3] || q[1] >= r[1] + r[3], "charts " + o + " and " + k + " overlap");
            }
            Matrix4f c = LiquidCarsGpu.chartMatrix(m, k, r, new Matrix4f());
            for (int i = 0; i < 20; i++) {
               float gx = (rnd.nextFloat() * 2F - 1F) * m[7], gy = m[11] + rnd.nextFloat() * (m[16] - m[11]), gz = m[15] + rnd.nextFloat() * (m[17] - m[15]);
               Vector4f p = c.transform(new Vector4f(gx, gy, gz, 1F));
               float x = r[0] + (p.x * 0.5F + 0.5F) * r[2], y = r[1] + (p.y * 0.5F + 0.5F) * r[3];
               float ex = r[0] + m[18] * (k < 3 ? gz - m[15] : gx + m[7]), ey = r[1] + m[18] * (k == 0 ? gx + m[7] : m[16] - gy);
               Check.check(Math.abs(x - ex) < 0.01F && Math.abs(y - ey) < 0.01F && Math.abs(p.z) < 1F && p.w == 1F, "chart " + k + ": " + x + "," + y + " for " + ex + "," + ey);
               float out = k == 0 ? gy : k == 1 ? gx : k == 2 ? -gx : k == 3 ? gz : -gz;
               Check.check(Math.abs(p.z + out / 12F) < 1e-4F, "chart " + k + ": what stands out is not in front");
            }
         }
      }
      System.out.println("LiquidCarsTest ok");
   }
}
