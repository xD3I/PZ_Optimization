package pzopt;

/** pixelLight, pplUnseenAmbient: a never seen square bakes white at the corners the native lights and black at the others, and bakes again when that changes (the light itself is the composite's: with both it came twice). */
public class PixelLightUnseenTest {
   public static void main(String[] args) {
      int black = 0xFF000000;
      Check.check(PixelLight.lit(black, black, black, black) == 0 && PixelLight.lit(0, 0, 0, 0) == 0, "black, whatever the alpha");
      Check.check(PixelLight.lit(black | 1, black, 0xFF000100, black | 0xBE0000) == 13, "one bit a corner, any channel");
      Check.check(PixelLight.lit(0xFFBEBDBE, 0xFFBEBDBE, 0xFFBEBDBE, 0xFFBEBDBE) == PixelLight.lit(0xFF7F7E7F, 0xFF8F8D8F, -1, 0xFF010101), "how bright does not matter: no new bake while the light eases");
      Check.check(PixelLight.litMean(black, 0xFFBEBDBE, black, 0xFFBEBDBE) == 0xBEBDBE && PixelLight.litMean(black, black, black, black) == 0 && PixelLight.litMean(-1, -1, -1, -1) == 0xFFFFFF, "the light between the corners that have some");
      System.out.println("PixelLightUnseenTest ok");
   }
}
