package pzopt;

import org.lwjgl.util.vector.Matrix4f;

/**
 * boneMathFast (mc-entity, 2026-12-05): BoneMath.storeAll writes the same floats at the same buffer positions as one
 * Matrix4f.store per matrix, leaves the same position, and grows its scratch for long skeletons. Values include -0.0, NaN
 * payloads, infinities and subnormals (a raw-bits comparison).
 */
public final class BoneMathTest {
   public static void main(String[] args) {
      java.util.Random r = new java.util.Random(7);
      float[] specials = {-0.0f, 0.0f, Float.NaN, Float.intBitsToFloat(0x7fc01234), Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, -Float.MAX_VALUE};
      int compared = 0;
      for (int bones : new int[] {1, 7, 60, 64, 65, 200}) {
         Matrix4f[] ms = new Matrix4f[bones];
         for (int i = 0; i < bones; i++) {
            Matrix4f m = new Matrix4f();
            float[] f = new float[16];
            for (int k = 0; k < 16; k++) {
               f[k] = r.nextInt(8) == 0 ? specials[r.nextInt(specials.length)] : (r.nextFloat() - 0.5f) * 100f;
            }
            java.nio.FloatBuffer in = java.nio.FloatBuffer.wrap(f);
            m.load(in);
            ms[i] = m;
         }
         for (int offset : new int[] {0, 3}) {
            java.nio.FloatBuffer a = java.nio.ByteBuffer.allocateDirect((offset + bones * 16) * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
            java.nio.FloatBuffer b = java.nio.ByteBuffer.allocateDirect((offset + bones * 16) * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
            a.position(offset);
            b.position(offset);
            for (Matrix4f m : ms) {
               m.store(a);
            }
            BoneMath.storeAll(ms, b);
            check(a.position() == b.position(), "position " + a.position() + " vs " + b.position());
            for (int k = 0; k < offset + bones * 16; k++) {
               check(Float.floatToRawIntBits(a.get(k)) == Float.floatToRawIntBits(b.get(k)), "bones " + bones + " float " + k);
               compared++;
            }
         }
      }
      System.out.println("BoneMathTest: ok, " + compared + " floats bit-identical");
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError("BoneMathTest: " + what);
      }
   }
}
