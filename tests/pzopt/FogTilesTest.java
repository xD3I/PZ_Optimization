package pzopt;

/** fogTilesPerFrame: when the fog takes the Translucent tiles out of the bake and when they return (no game needed). */
public final class FogTilesTest {
   public static void main(String[] a) {
      check(!FogTiles.next(false, 0F), "no fog: baked");
      check(!FogTiles.next(false, 0.01F), "a trace of fog: still baked");
      check(FogTiles.next(false, 0.02F), "fog: per frame");
      check(FogTiles.next(true, 0.01F), "thinning: stays per frame");
      check(!FogTiles.next(true, 0.005F), "gone: baked again");
      check(!FogTiles.next(true, 0F), "none: baked again");
      boolean f = false;
      int flips = 0;
      for (int i = 0; i < 10000; i++) { // faint fog hovering round either threshold: at most one change
         boolean n = FogTiles.next(f, 0.012F + 0.0075F * (float)Math.sin(i * 0.7));
         if (n != f) flips++;
         f = n;
      }
      check(flips <= 1, "hovering fog flips " + flips);
      System.out.println("FogTilesTest OK");
   }

   private static void check(boolean ok, String what) {
      if (!ok) throw new AssertionError(what);
   }
}
