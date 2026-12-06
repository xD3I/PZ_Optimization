package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Random;

/** mc-alloc (2026-12-05): allocOwn's address-space reads and palette compare give the stock answers; Boxes gives the same values. */
public final class AllocOwnTest {
   private static FloatBuffer direct(int n) {
      return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
   }

   public static void main(String[] args) {
      Random r = new Random(7);
      FloatBuffer a = direct(4096);
      FloatBuffer b = direct(4096);
      int cases = 0;
      for (int it = 0; it < 20000; it++) {
         int len = 1 + r.nextInt(1000);
         int ia = r.nextInt(4096 - len);
         int ib = r.nextInt(4096 - len);
         for (int t = 0; t < len; t++) {
            float v = r.nextInt(4) == 0 ? 0.0F : r.nextFloat() * 100.0F - 50.0F;
            a.put(ia + t, v);
            b.put(ib + t, v);
         }
         a.position(r.nextInt(64));
         int at = r.nextInt(len);
         switch (r.nextInt(5)) {
            case 0 -> { }
            case 1 -> b.put(ib + at, Math.nextUp(b.get(ib + at)));
            case 2 -> { a.put(ia + at, 0.0F); b.put(ib + at, -0.0F); }
            case 3 -> { a.put(ia + at, Float.intBitsToFloat(0x7fc00001)); b.put(ib + at, Float.intBitsToFloat(0x7fc00002)); }
            default -> b.put(ib + len - 1, b.get(ib + len - 1) + 1.0F);
         }
         Check.check(HordeBatch.sameBitsLongs(a, ia, b, ib, len) == HordeBatch.sameBitsAll(a, ia, b, ib, len), "sameBitsAll differs at case " + it);
         cases++;
      }
      ByteBuffer raw = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder());
      for (int i = 0; i < 16; i++) {
         raw.put(i, (byte)(i * 37 - 100));
      }
      for (int i = 0; i < 6; i++) {
         raw.putFloat(16 + 4 * i, r.nextFloat() * 2.0F - 1.0F);
      }
      long base = org.lwjgl.system.MemoryUtil.memAddress0(raw);
      for (int i = 0; i < 16; i++) {
         Check.check(AllocOwn.getByte(base + i) == raw.get(i), "getByte " + i);
      }
      for (int i = 0; i < 6; i++) {
         Check.check(Float.floatToRawIntBits(AllocOwn.getFloat(base + 16 + 4L * i)) == Float.floatToRawIntBits(raw.getFloat(16 + 4 * i)), "getFloat " + i);
      }
      for (long v = -5; v < 20000; v++) {
         Check.check(Boxes.ofLong(v).longValue() == v, "Boxes.ofLong " + v);
      }
      Check.check(Boxes.ofLong(500L) == Boxes.ofLong(500L), "Boxes table shared");
      System.out.println("AllocOwnTest: " + cases + " palette compares identical, pad reads and boxes identical");
   }
}
