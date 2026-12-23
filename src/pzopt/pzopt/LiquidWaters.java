package pzopt;

/** Rivers, ponds, pools and every other water of the map as liquid (pzopt.Liquid). */
final class LiquidWaters {
   /** Its bits of a square's ground word (LiquidGlsl.groundAt). */
   static final int BITS = 0xFFF;

   private LiquidWaters() {
   }

   static int ground(zombie.iso.IsoGridSquare s, int x, int y, int l) {
      return 0;
   }
}
