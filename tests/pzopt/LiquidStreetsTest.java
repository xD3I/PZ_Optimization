package pzopt;

/** liquidStreams: the fall that is made up for streets goes to the kerbs and south, never north, and depends on the place alone. */
public class LiquidStreetsTest {
   private static final int G = 1 << LiquidStreets.SINK;

   private static int tile(boolean road, boolean kerb) {
      return LiquidStreets.KNOWN | (road ? LiquidStreets.ROAD : 0) | (kerb ? LiquidStreets.KERB : 0);
   }

   private static double[] fall(int w) {
      double a = (w >> 21 & 31) * Math.PI / 16, m = new double[] {0, 3, 6, 9, 12, 16, 20, 26}[w >>> 26 & 7];
      return new double[] {Math.cos(a) * m, Math.sin(a) * m};
   }

   public static void main(String[] args) {
      // a street to the south (x 0..7), one from west to east (y 40..47), both with kerbs; a country road without (x 100..105); a car park (x 200..229, y 0..29)
      LiquidStreets.Tiles t = (x, y) -> {
         boolean ns = x >= 0 && x < 8, ew = y >= 40 && y < 48 && x < 90, land = x >= 100 && x < 106, lot = x >= 200 && x < 230 && y >= 0 && y < 30;
         return tile(ns || ew || land || lot, !ns && !ew && x < 90) | (x == 0 && y == 10 ? 2 * G : 0);
      };
      int west = LiquidStreets.word(t, 0, 5), east = LiquidStreets.word(t, 7, 5), lane = LiquidStreets.word(t, 2, 5), south = LiquidStreets.word(t, 30, 47), north = LiquidStreets.word(t, 30, 40);
      Check.check(LiquidStreets.gutter(west) && LiquidStreets.gutter(east) && LiquidStreets.gutter(south) && !LiquidStreets.gutter(lane), "gutters lie at the kerbs");
      Check.check(fall(west)[0] < 0 && fall(east)[0] > 0 && fall(lane)[0] < 0, "a crowned road falls to its nearer kerb");
      Check.check(fall(west)[1] > 10 && fall(east)[1] > 10 && fall(lane)[1] > 0, "a street falls to the south");
      Check.check(fall(south)[1] > 0 && fall(south)[0] > 0 && fall(north)[1] > 0, "a street from west to east falls to its south kerb and a little along it");
      Check.check((west & LiquidStreets.W_KERBW) != 0 && (LiquidStreets.word(t, 8, 5) & LiquidStreets.W_KERBW) != 0 && (LiquidStreets.word(t, 30, 48) & LiquidStreets.W_KERBN) != 0, "kerbs");
      Check.check((LiquidStreets.word(t, 0, 10) >> 15 & 15) == 2, "the grate");
      Check.check(LiquidStreets.word(t, 50, 20) == 0, "no street, no word");
      Check.check(!LiquidStreets.gutter(LiquidStreets.word(t, 100, 5)) && (LiquidStreets.word(t, 100, 5) & LiquidStreets.W_KERBW) == 0, "a country road has no gutters");
      int middle = LiquidStreets.word(t, 215, 15);
      Check.check((middle >> 19 & 3) == 3 && fall(middle)[0] == 0 && fall(middle)[1] < 1e-9, "the middle of a car park is level and as uneven as open ground");
      for (int y = -4; y < 60; y++) {
         for (int x = -4; x < 240; x++) {
            int w = LiquidStreets.word(t, x, y);
            Check.check((w & 0xFFF) == 0, "the low bits are the waters'");
            Check.check(fall(w)[1] > -1e-6, "nothing falls to the north: " + x + "," + y);
         }
      }
      // the same however far the map is loaded, as long as what a square looks at is there
      LiquidStreets.Tiles part = (x, y) -> x < 22 && y < 30 && y > -15 && x > -15 ? t.at(x, y) : 0;
      for (int x = -4; x < 12; x++) {
         Check.check(LiquidStreets.word(part, x, 5) == LiquidStreets.word(t, x, 5), "the same from every side");
      }
      LiquidStreets.Words words = (x, y) -> LiquidStreets.word(t, x, y);
      for (float x = -1F; x < 9F; x += 0.05F) { // no step in how uneven the road is, inside of it
         float a = LiquidStreets.rough(words, x, 5.3F), b = LiquidStreets.rough(words, x + 0.01F, 5.3F);
         Check.check(Math.abs(a - b) < 0.05F || x < 0.01F || x > 7.98F, "roughness is smooth at " + x);
      }
      Check.check(LiquidRivers.kind("blends_street_01_80") == LiquidStreets.ROAD && (LiquidRivers.kind("blends_street_01_48") & 0xFF) == LiquidStreets.KERB && LiquidRivers.kind("blends_street_01_5") == LiquidStreets.PATCH, "asphalt, pavement, patches");
      Check.check(LiquidRivers.kind("street_curbs_01_8") == LiquidStreets.KERB && (LiquidRivers.kind("street_curbs_01_blend_sand_8") & 0xFF) == 0 && LiquidRivers.kind("street_decoration_01_13") == 2 * G, "kerbs and drains");
      Check.check(LiquidRivers.kind(null) == 0 && LiquidRivers.kind("x") == 0 && LiquidRivers.kind("a_b") == 0, "any name");
      System.out.println("LiquidStreetsTest ok");
   }
}
