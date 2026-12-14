package pzopt;

import static pzopt.Check.check;

/** pzopt.BakeSig: two bakes' entries compared with the depth tolerance, the changed share, the cause names. */
public class BakeSigTest {
   static BakeSig.Sig bake(int n, float depth) {
      BakeSig.Sig s = new BakeSig.Sig();
      s.grow(n);
      for (int k = 0; k < n; k++) {
         float x = k % 10 * 10, y = k / 10 * 10;
         float[] xs = {x, x + 10, x + 10, x, y, y, y + 10, y + 10};
         System.arraycopy(xs, 0, s.f, k * BakeSig.F, 8);
         s.f[k * BakeSig.F + 16] = depth + k * 1.0E-3F;
         s.i[k * BakeSig.I + 2] = 5; // a texture
         s.i[k * BakeSig.I + 3] = 0xFF808080;
      }
      return s;
   }

   public static void main(String[] args) {
      BakeSig.Diff d = BakeSig.compare(bake(100, 0.5F), bake(100, 0.5F));
      check(d.changed == 0 && d.area == 0.0F && !d.reordered, "the same bake");
      d = BakeSig.compare(bake(100, 0.5F), bake(100, 0.5F + 1.2E-7F));
      check(d.changed == 0, "a depth's rounding is not a change");
      d = BakeSig.compare(bake(100, 0.5F), bake(100, 0.5F + 1.0E-4F));
      check(d.changed == 100, "a depth moved is one");

      BakeSig.Sig b = bake(100, 0.5F);
      b.i[33 * BakeSig.I + 3] ^= 0x10; // one entry's colour
      d = BakeSig.compare(bake(100, 0.5F), b);
      check(d.changed == 1 && Math.abs(d.area - 0.01F) < 1.0E-4F, "one tile of a hundred: " + d.changed + " " + d.area);
      b.i[44 * BakeSig.I + 3] ^= 0x10; // the next one diagonally: a 2 x 2 box
      d = BakeSig.compare(bake(100, 0.5F), b);
      check(d.changed == 2 && Math.abs(d.area - 0.04F) < 1.0E-4F, "two tiles' box: " + d.area);

      d = BakeSig.compare(bake(100, 0.5F), bake(99, 0.5F));
      check(d.changed == 1 && d.reordered, "an entry gone at the end: " + d.changed);
      BakeSig.Sig e = bake(99, 0.5F);
      e.i[50 * BakeSig.I + 3] = 1;
      d = BakeSig.compare(bake(100, 0.5F), e);
      check(d.changed == 50 && d.reordered, "with the counts different, everything from the first difference on: " + d.changed);
      d = BakeSig.compare(bake(0, 0.0F), bake(0, 0.0F));
      check(d.changed == 0 && d.area == 0.0F, "empty levels");

      int u = BakeSig.uniforms("Uniform1f@4=0.5,9.0,0.0,0.0/7,0 Uniform1i@2=1.0,0.0,0.0,0.0/3,4 ");
      check(u == BakeSig.uniforms("Uniform1f@4=0.50000012,1.0,2.0,0.0/1,0 Uniform1i@2=8.0,0.0,0.0,0.0/3,9 "), "a uniform's rounding, and the pooled setters' stale fields");
      check(u != BakeSig.uniforms("Uniform1f@4=0.6,9.0,0.0,0.0/7,0 Uniform1i@2=1.0,0.0,0.0,0.0/3,4 "), "a float's change");
      check(u != BakeSig.uniforms("Uniform1f@4=0.5,9.0,0.0,0.0/7,0 Uniform1i@2=1.0,0.0,0.0,0.0/4,4 "), "an int's change");

      check(BakeSig.causeName(BakeSig.VIS, 1L << (2 * 8 + 6)).equals("vis 2>6"), "one transition");
      check(BakeSig.causeName(BakeSig.VIS, 1L << (2 * 8 + 6) | 1L << (6 * 8 + 2)).equals("vis mixed"), "both ways");
      check(BakeSig.causeName(BakeSig.VIS, 1L << 6 | 1L << (6 * 8 + 2)).equals("vis seen-state"), "from nothing");
      check(BakeSig.causeName(BakeSig.VERT | BakeSig.DARK, 0L).equals("vert+dark"), "values");

      BakeSig.Row r = new BakeSig.Row();
      r.add(null, 10, 0, 1);
      r.add(BakeSig.compare(bake(100, 0.5F), bake(100, 0.5F)), 100, 0, 3);
      r.add(BakeSig.compare(bake(100, 0.5F), b), 100, 0, 5);
      check(r.first == 1 && r.bakes == 2 && r.same == 1 && r.few == 1 && r.changed == 2, r.text());

      check(FloorDecals.changed(0, true) && !FloorDecals.changed(0, true) && FloorDecals.changed(1, true), "dry: each player's textures once");
      check(FloorDecals.changed(0, false) && !FloorDecals.changed(0, false), "wet again");
      System.out.println("BakeSigTest: ok");
   }
}
