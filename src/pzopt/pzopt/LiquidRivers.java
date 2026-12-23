package pzopt;

/** Where rain and blood run on the ground: along the kerbs to the gutters and drains (pzopt.Liquid). */
final class LiquidRivers {
   /** Its bits of a square's ground word (LiquidGlsl.groundAt). */
   static final int BITS = ~0xFFF;

   private LiquidRivers() {
   }

   static int ground(zombie.iso.IsoGridSquare s, int x, int y, int l) {
      return 0;
   }
}
