package pzopt;

/** ragdollSolid / ragdollSettle maths: a shared hit keeps its total, a body starts on its own side of a wall, a slow topple is not "still". */
public class RagdollSolidTest {
   public static void main(String[] a) {
      float[] out = new float[33];
      check(!RagdollSolid.spread(1, 30F, 0F, 0F, new java.util.Random(1L), out), "a rifle hit on the spine is left alone");
      check(RagdollSolid.spread(8, 700F, 70F, 0F, new java.util.Random(1L), out), "a pipe bomb on a forearm is shared");
      float x = 0F, y = 0F;
      for (int p = 0; p < 11; p++) {
         x += out[p * 3];
         y += out[p * 3 + 1];
      }
      float whole = (float)Math.hypot(700F + x, 70F + y) * RagdollSolid.SPEED_PER_IMPULSE;
      check(near(whole, RagdollSolid.bodySpeed), "the whole body leaves at " + whole + " m/s");
      float left = (float)Math.hypot(700F + out[24], 70F + out[25]) * RagdollSolid.SPEED_PER_IMPULSE / RagdollSolid.MASS[8];
      check(left < 25F, "the forearm leaves at " + left + " m/s");
      check(!RagdollSolid.spread(11, 700F, 0F, 0F, new java.util.Random(1L), out) && !RagdollSolid.spread(1, Float.NaN, 0F, 0F, new java.util.Random(1L), out), "no part, no number");

      check(RagdollSolid.shift(5F, 4.8F, 4.5F, 0.1F) == 0F, "clear of the wall");
      check(near(RagdollSolid.shift(5F, 4.8F, 5.1F, 0.1F), -0.32F), "a part past the wall: back by the overlap, its reach and the clearance");
      check(near(RagdollSolid.shift(5F, 5.2F, 4.9F, 0.1F), 0.32F), "the same from the other side");
      check(near(RagdollSolid.shift(5F, 4.9F, 6F, 0.1F), -RagdollSolid.maxShift), "never further than maxShift");

      float[] b = new float[77], last = new float[33];
      for (int p = 0; p < 11; p++) {
         b[p * 7] = 72030F + p;
         b[p * 7 + 6] = 1F;
      }
      check(RagdollSolid.moved(last, b, 0.015F, 0.015F), "the first look only remembers");
      check(!RagdollSolid.moved(last, b, 0.015F, 0.015F), "still");
      boolean seen = false;
      for (int i = 0; i < 5; i++) {
         b[1] += 0.005F;
         seen |= RagdollSolid.moved(last, b, 0.015F, 0.015F);
      }
      check(seen, "a slow topple adds up");
      b[0] += 0.03F;
      check(!RagdollSolid.moved(last, b, 0.015F, 0.05F), "a limb on the ground may creep");
      b[1] += 1F;
      RagdollSolid.moved(last, b, 0.015F, 0.05F);
      b[0] += 0.03F;
      check(RagdollSolid.moved(last, b, 0.015F, 0.05F), "a raised one may not");
      b[0] = Float.NaN;
      check(RagdollSolid.moved(last, b, 0.015F, 0.015F), "not a number is not still");
      System.out.println("RagdollSolidTest OK");
   }

   private static boolean near(float a, float b) {
      return Math.abs(a - b) < 1.0E-3F;
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
