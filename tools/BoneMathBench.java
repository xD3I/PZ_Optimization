import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorSpecies;
import org.lwjgl.util.vector.Matrix4f;

/**
 * mc-entity (2026-12-05), C2ME's "native / SIMD math" applied to the bone math: what the Java Vector API and plain
 * scalar rewrites gain on the two matrix operations the worker-side bone pass spends its Matrix4f time in (asprof census of
 * Louisville: Matrix4f.mul from getSkinTransforms / CreateFromQuaternionPositionScale / BoneTransform.mul, and
 * Matrix4f.store(FloatBuffer) from pzoptStorePalette). One "character" = 60 bones (a zombie skeleton is ~60).
 *
 * Run with the game's own JRE: jre64/bin/java --add-modules jdk.incubator.vector -cp projectzomboid.jar tools/BoneMathBench.java
 * Prints ns per character for each variant and whether its result is bit-identical to the stock call.
 */
public final class BoneMathBench {
   static final VectorSpecies<Float> S = FloatVector.SPECIES_128;
   static final int BONES = 60, CHARS = 512;

   static Matrix4f[][] a = new Matrix4f[CHARS][BONES], b = new Matrix4f[CHARS][BONES], d = new Matrix4f[CHARS][BONES];
   static float[][] fa = new float[CHARS][BONES * 16], fb = new float[CHARS][BONES * 16], fd = new float[CHARS][BONES * 16];
   static FloatBuffer[] pal = new FloatBuffer[CHARS];
   static final float[] SCRATCH = new float[BONES * 16];
   static final float[] TA = new float[16], TB = new float[16], TD = new float[16];
   static long sink;

   public static void main(String[] args) {
      java.util.Random r = new java.util.Random(42);
      for (int c = 0; c < CHARS; c++) {
         for (int i = 0; i < BONES; i++) {
            a[c][i] = rnd(r);
            b[c][i] = rnd(r);
            d[c][i] = new Matrix4f();
            store(a[c][i], fa[c], i * 16);
            store(b[c][i], fb[c], i * 16);
         }
         pal[c] = ByteBuffer.allocateDirect(BONES * 64).order(ByteOrder.nativeOrder()).asFloatBuffer();
      }
      // exactness first
      Matrix4f ref = new Matrix4f(), got = new Matrix4f();
      int diffMulFields = 0, diffMulArrays = 0, diffStore = 0;
      for (int c = 0; c < CHARS; c++) {
         for (int i = 0; i < BONES; i++) {
            Matrix4f.mul(a[c][i], b[c][i], ref);
            mulSimdFields(a[c][i], b[c][i], got);
            diffMulFields += differs(ref, got);
            mulSimdArrays(fa[c], fb[c], fd[c], i * 16);
            float[] rf = new float[16];
            store(ref, rf, 0);
            for (int k = 0; k < 16; k++) {
               diffMulArrays += Float.floatToRawIntBits(rf[k]) != Float.floatToRawIntBits(fd[c][i * 16 + k]) ? 1 : 0;
            }
         }
         FloatBuffer p = pal[c];
         p.clear();
         for (int i = 0; i < BONES; i++) {
            a[c][i].store(p);
         }
         float[] stock = new float[BONES * 16];
         p.flip();
         p.get(stock);
         storeBulk(a[c], p);
         float[] bulk = new float[BONES * 16];
         p.get(bulk);
         for (int k = 0; k < stock.length; k++) {
            diffStore += Float.floatToRawIntBits(stock[k]) != Float.floatToRawIntBits(bulk[k]) ? 1 : 0;
         }
      }
      System.out.println("exactness: simd-fields mul " + diffMulFields + " differing matrices, simd-arrays mul " + diffMulArrays
         + " differing floats, bulk store " + diffStore + " differing floats (of " + CHARS * BONES + " matrices)");
      for (int round = 0; round < 3; round++) {
         System.out.println("round " + round);
         bench("mul stock (Matrix4f.mul, fields)", 0);
         bench("mul Vector API, fields in/out", 1);
         bench("mul Vector API, float[] storage", 2);
         bench("mul scalar, float[] storage", 3);
         bench("store stock (Matrix4f.store x60 to direct buffer)", 4);
         bench("store bulk (fields -> float[] -> one put)", 5);
         bench("store absolute puts", 6);
      }
      System.out.println("sink " + sink);
   }

   static void bench(String name, int which) {
      long best = Long.MAX_VALUE;
      for (int rep = 0; rep < 40; rep++) {
         long t = System.nanoTime();
         for (int c = 0; c < CHARS; c++) {
            run(which, c);
         }
         best = Math.min(best, System.nanoTime() - t);
      }
      System.out.printf("  %-52s %8.1f ns a character (%d bones), %.2f ns a matrix%n", name, best / (double)CHARS, BONES, best / (double)CHARS / BONES);
   }

   static void run(int which, int c) {
      Matrix4f[] ac = a[c], bc = b[c], dc = d[c];
      switch (which) {
         case 0 -> { for (int i = 0; i < BONES; i++) Matrix4f.mul(ac[i], bc[i], dc[i]); sink += Float.floatToRawIntBits(dc[7].m12); }
         case 1 -> { for (int i = 0; i < BONES; i++) mulSimdFields(ac[i], bc[i], dc[i]); sink += Float.floatToRawIntBits(dc[7].m12); }
         case 2 -> { for (int i = 0; i < BONES; i++) mulSimdArrays(fa[c], fb[c], fd[c], i * 16); sink += Float.floatToRawIntBits(fd[c][119]); }
         case 3 -> { for (int i = 0; i < BONES; i++) mulScalarArrays(fa[c], fb[c], fd[c], i * 16); sink += Float.floatToRawIntBits(fd[c][119]); }
         case 4 -> { FloatBuffer p = pal[c]; p.clear(); for (int i = 0; i < BONES; i++) ac[i].store(p); p.flip(); sink += p.limit(); }
         case 5 -> { storeBulk(ac, pal[c]); sink += pal[c].limit(); }
         case 6 -> { storeAbs(ac, pal[c]); sink += pal[c].limit(); }
         default -> throw new IllegalStateException();
      }
   }

   static Matrix4f rnd(java.util.Random r) {
      Matrix4f m = new Matrix4f();
      m.m00 = r.nextFloat(); m.m01 = r.nextFloat(); m.m02 = r.nextFloat(); m.m03 = 0f;
      m.m10 = r.nextFloat(); m.m11 = r.nextFloat(); m.m12 = r.nextFloat(); m.m13 = 0f;
      m.m20 = r.nextFloat(); m.m21 = r.nextFloat(); m.m22 = r.nextFloat(); m.m23 = 0f;
      m.m30 = r.nextFloat() * 10f; m.m31 = r.nextFloat() * 10f; m.m32 = r.nextFloat() * 10f; m.m33 = 1f;
      return m;
   }

   static void store(Matrix4f m, float[] f, int o) {
      f[o] = m.m00; f[o + 1] = m.m01; f[o + 2] = m.m02; f[o + 3] = m.m03;
      f[o + 4] = m.m10; f[o + 5] = m.m11; f[o + 6] = m.m12; f[o + 7] = m.m13;
      f[o + 8] = m.m20; f[o + 9] = m.m21; f[o + 10] = m.m22; f[o + 11] = m.m23;
      f[o + 12] = m.m30; f[o + 13] = m.m31; f[o + 14] = m.m32; f[o + 15] = m.m33;
   }

   static void load(Matrix4f m, float[] f, int o) {
      m.m00 = f[o]; m.m01 = f[o + 1]; m.m02 = f[o + 2]; m.m03 = f[o + 3];
      m.m10 = f[o + 4]; m.m11 = f[o + 5]; m.m12 = f[o + 6]; m.m13 = f[o + 7];
      m.m20 = f[o + 8]; m.m21 = f[o + 9]; m.m22 = f[o + 10]; m.m23 = f[o + 11];
      m.m30 = f[o + 12]; m.m31 = f[o + 13]; m.m32 = f[o + 14]; m.m33 = f[o + 15];
   }

   static int differs(Matrix4f x, Matrix4f y) {
      float[] p = new float[16], q = new float[16];
      store(x, p, 0);
      store(y, q, 0);
      for (int k = 0; k < 16; k++) {
         if (Float.floatToRawIntBits(p[k]) != Float.floatToRawIntBits(q[k])) {
            return 1;
         }
      }
      return 0;
   }

   /** dest column j = left.col0 * r[j][0] + left.col1 * r[j][1] + left.col2 * r[j][2] + left.col3 * r[j][3], mul then add (no FMA) in stock's order. */
   static void mulSimdArrays(float[] l, float[] r, float[] dst, int o) {
      FloatVector c0 = FloatVector.fromArray(S, l, o), c1 = FloatVector.fromArray(S, l, o + 4), c2 = FloatVector.fromArray(S, l, o + 8), c3 = FloatVector.fromArray(S, l, o + 12);
      for (int j = 0; j < 4; j++) {
         int rj = o + j * 4;
         c0.mul(r[rj]).add(c1.mul(r[rj + 1])).add(c2.mul(r[rj + 2])).add(c3.mul(r[rj + 3])).intoArray(dst, rj);
      }
   }

   static void mulSimdFields(Matrix4f left, Matrix4f right, Matrix4f dest) {
      store(left, TA, 0);
      store(right, TB, 0);
      mulSimdArrays2(TA, TB, TD);
      load(dest, TD, 0);
   }

   static void mulSimdArrays2(float[] l, float[] r, float[] dst) {
      FloatVector c0 = FloatVector.fromArray(S, l, 0), c1 = FloatVector.fromArray(S, l, 4), c2 = FloatVector.fromArray(S, l, 8), c3 = FloatVector.fromArray(S, l, 12);
      for (int j = 0; j < 4; j++) {
         int rj = j * 4;
         c0.mul(r[rj]).add(c1.mul(r[rj + 1])).add(c2.mul(r[rj + 2])).add(c3.mul(r[rj + 3])).intoArray(dst, rj);
      }
   }

   static void mulScalarArrays(float[] l, float[] r, float[] dst, int o) {
      for (int j = 0; j < 4; j++) {
         int rj = o + j * 4;
         float x = r[rj], y = r[rj + 1], z = r[rj + 2], w = r[rj + 3];
         dst[rj] = l[o] * x + l[o + 4] * y + l[o + 8] * z + l[o + 12] * w;
         dst[rj + 1] = l[o + 1] * x + l[o + 5] * y + l[o + 9] * z + l[o + 13] * w;
         dst[rj + 2] = l[o + 2] * x + l[o + 6] * y + l[o + 10] * z + l[o + 14] * w;
         dst[rj + 3] = l[o + 3] * x + l[o + 7] * y + l[o + 11] * z + l[o + 15] * w;
      }
   }

   static void storeBulk(Matrix4f[] ms, FloatBuffer p) {
      float[] s = SCRATCH;
      for (int i = 0; i < ms.length; i++) {
         store(ms[i], s, i * 16);
      }
      p.clear();
      p.put(s, 0, ms.length * 16);
      p.flip();
   }

   static void storeAbs(Matrix4f[] ms, FloatBuffer p) {
      p.clear();
      for (int i = 0; i < ms.length; i++) {
         Matrix4f m = ms[i];
         int o = i * 16;
         p.put(o, m.m00); p.put(o + 1, m.m01); p.put(o + 2, m.m02); p.put(o + 3, m.m03);
         p.put(o + 4, m.m10); p.put(o + 5, m.m11); p.put(o + 6, m.m12); p.put(o + 7, m.m13);
         p.put(o + 8, m.m20); p.put(o + 9, m.m21); p.put(o + 10, m.m22); p.put(o + 11, m.m23);
         p.put(o + 12, m.m30); p.put(o + 13, m.m31); p.put(o + 14, m.m32); p.put(o + 15, m.m33);
      }
      p.position(ms.length * 16);
      p.flip();
   }
}
