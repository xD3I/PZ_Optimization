package pzopt;

import static pzopt.Check.check;

/** pzopt.FarLodPolicy: the texture size shift per zoom, the physical sizes, the re-bake rule and the dev alternation. */
public class FarLodPolicyTest {
   public static void main(String[] args) {
      // the stock zoom steps: half size from 2.0 (still >= 1 texel a screen pixel), never below it
      float[] zooms = {0.25F, 0.5F, 0.75F, 1.0F, 1.25F, 1.5F, 1.75F, 1.99F, 2.0F, 2.25F, 2.5F};
      int[] want = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1};
      for (int i = 0; i < zooms.length; i++) {
         int s = FarLodPolicy.shiftFor(zooms[i], 2.0F, 1);
         check(s == want[i], "zoom " + zooms[i] + " -> shift " + s + ", want " + want[i]);
         float texelsPerPixel = zooms[i] / (1 << s);
         check(s == 0 || texelsPerPixel >= 0.999F, "zoom " + zooms[i] + ": a reduced texture keeps >= 1 texel a pixel (" + texelsPerPixel + ")");
      }
      check(FarLodPolicy.shiftFor(2.0F - 1e-4F, 2.0F, 1) == 1, "float noise at the threshold still counts as the threshold");
      check(FarLodPolicy.shiftFor(4.0F, 2.0F, 1) == 1, "maxShift caps the halvings");
      check(FarLodPolicy.shiftFor(4.0F, 2.0F, 2) == 2, "a second halving from twice the threshold");
      check(FarLodPolicy.shiftFor(3.9F, 2.0F, 2) == 1, "not before it");
      check(FarLodPolicy.shiftFor(2.5F, 2.5F, 1) == 1 && FarLodPolicy.shiftFor(2.25F, 2.5F, 1) == 0, "farLodZoomPct moves the threshold");
      check(FarLodPolicy.shiftFor(2.5F, 2.0F, 0) == 0, "maxShift 0 = stock size");
      check(FarLodPolicy.shiftFor(Float.NaN, 2.0F, 1) == 0 && FarLodPolicy.shiftFor(0.0F, 2.0F, 1) == 0, "no zoom, no reduction");

      check(FarLodPolicy.physical(1024, 0) == 1024 && FarLodPolicy.physical(1024, 1) == 512 && FarLodPolicy.physical(1024, 2) == 256, "physical sides");
      check(FarLodPolicy.physical(64, 3) == 16 && FarLodPolicy.physical(8, 2) == 8, "never under 16 texels (or the nominal size)");

      check(FarLodPolicy.mismatch(1, 0, false), "a reduced texture at a zoom that needs full size re-bakes");
      check(!FarLodPolicy.mismatch(0, 1, false), "a full-size texture zoomed out stays until its own next bake");
      check(FarLodPolicy.mismatch(0, 1, true), "unless asked to convert");
      check(!FarLodPolicy.mismatch(1, 1, true) && !FarLodPolicy.mismatch(0, 0, false), "the right size never re-bakes");

      check(FarLodPolicy.alternateOn(5000L, 1000L, 0), "no alternation: always on");
      check(FarLodPolicy.alternateOn(1000L, 1000L, 500) && FarLodPolicy.alternateOn(1499L, 1000L, 500), "first period on");
      check(!FarLodPolicy.alternateOn(1500L, 1000L, 500) && !FarLodPolicy.alternateOn(1999L, 1000L, 500), "second period off");
      check(FarLodPolicy.alternateOn(2000L, 1000L, 500), "third on");
      check(FarLodPolicy.alternateOn(900L, 1000L, 500), "a clock before the start counts as the first period");

      long full = FarLodPolicy.bytes(1024, 1024, 3);
      long half = FarLodPolicy.bytes(512, 512, 3);
      check(full == 4L * (1024 * 1024 + 512 * 512 + 256 * 256 + 128 * 128) + 4L * 1024 * 1024, "full-size bytes " + full);
      check(half * 4 == full, "a half-side texture is a quarter of the memory");
      System.out.println("FarLodPolicyTest ok");
   }
}
