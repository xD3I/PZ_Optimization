package pzopt;

import org.lwjgl.util.vector.Matrix4f;

/**
 * boneMathFast (mc-entity, 2026-12-05; C2ME's native math, the scalar half). The worker-side skin palette store
 * (AnimationPlayer.pzoptStorePalette) wrote each bone matrix with Matrix4f.store(FloatBuffer): sixteen relative puts into a
 * direct buffer, each with its position and bounds bookkeeping and a memory-session check (asprof census, Louisville:
 * 0.13 ms of worker CPU a frame). Here the matrices go into a thread's float[] in the same column order and the buffer takes
 * them in one bulk put: the same floats at the same positions, the position left at the end as the loop left it.
 * Bit-identical by construction (plain loads and stores, no arithmetic); {@code BoneMathTest} compares both.
 */
public final class BoneMath {
   private BoneMath() {
   }

   public static final boolean FAST = Config.BONE_MATH_FAST;

   private static final Tl<float[][]> SCRATCH = new Tl<>(() -> new float[][] {new float[64 * 16]});

   /** transforms[i] stored at floats [16 i, 16 i + 16) from the buffer's position, as Matrix4f.store would, in one put. */
   public static void storeAll(Matrix4f[] transforms, java.nio.FloatBuffer buffer) {
      int floats = transforms.length * 16;
      float[][] holder = SCRATCH.get();
      float[] s = holder[0];
      if (s.length < floats) {
         s = holder[0] = new float[floats];
      }
      for (int i = 0, o = 0; i < transforms.length; i++, o += 16) {
         Matrix4f m = transforms[i];
         s[o] = m.m00;
         s[o + 1] = m.m01;
         s[o + 2] = m.m02;
         s[o + 3] = m.m03;
         s[o + 4] = m.m10;
         s[o + 5] = m.m11;
         s[o + 6] = m.m12;
         s[o + 7] = m.m13;
         s[o + 8] = m.m20;
         s[o + 9] = m.m21;
         s[o + 10] = m.m22;
         s[o + 11] = m.m23;
         s[o + 12] = m.m30;
         s[o + 13] = m.m31;
         s[o + 14] = m.m32;
         s[o + 15] = m.m33;
      }
      buffer.put(s, 0, floats);
   }
}
