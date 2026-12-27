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

   /** A slanting kerb: its square is no road, but its word says where the kerb runs and on which side the road goes on up to it (or its water ends in one-tile steps). */
   private static void bends() {
      for (int p = 0; p < LiquidStreets.PICTURES; p++) {
         int kind = LiquidRivers.kind("street_curbs_01_blend_dirt_" + p), bend = kind >>> LiquidStreets.BEND;
         Check.check(bend == p + 1 && bend == LiquidRivers.kind("street_curbs_01_blend_medium_grass_" + p) >>> LiquidStreets.BEND, "the picture of a slanting kerb, the same for every ground: " + p);
         for (int s = 0; s < 4; s++) { // the road on one side of the square, wide enough to be one; then on two
            for (int two = 0; two < 2; two++) {
               int side = s;
               boolean both = two == 1;
               LiquidStreets.Tiles t = (x, y) -> {
                  boolean w = x < 0, e = x > 0, n = y < 0, so = y > 0;
                  boolean road = side == 0 ? w || both && n : side == 1 ? e || both && so : side == 2 ? n || both && e : so || both && w;
                  return x == 0 && y == 0 ? tile(false, true) | bend << LiquidStreets.BEND : tile(road, !road);
               };
               int w = LiquidStreets.word(t, 0, 0), to = w >>> LiquidStreets.W_BEND;
               Check.check((w & LiquidStreets.W_ROAD) == 0 && !LiquidStreets.gutter(w) && LiquidStreets.rough((x, y) -> w, 0.5F, 0.5F) == 1F, "still no road");
               if (to == 0) {
                  continue; // the road is behind this kerb: nothing to go on
               }
               boolean west = to == LiquidStreets.WEST, east = to == LiquidStreets.EAST, north = to == LiquidStreets.NORTH, south = to == LiquidStreets.SOUTH;
               Check.check(!west || t.road(-1, 0) == 2, "a road to the west");
               Check.check(!east || t.road(1, 0) == 2, "a road to the east");
               Check.check(!north || t.road(0, -1) == 2, "a road to the north");
               Check.check(!south || t.road(0, 1) == 2, "a road to the south");
               Check.check(to <= LiquidStreets.BOTH, "one of the sides");
               if (!both && to != LiquidStreets.BOTH) { // the kerb faces away from the road: nearer to it is less far behind the kerb
                  float at = LiquidStreets.behind(w, 0.5F, 0.5F), nearer = LiquidStreets.behind(w, west ? 0.4F : east ? 0.6F : 0.5F, north ? 0.4F : south ? 0.6F : 0.5F);
                  Check.check(nearer < at, "the road's side of kerb " + p);
               }
            }
         }
      }
      // two pictures that belong together (a slant of one square in two): the kerb goes on from one square to the next
      int[][] pairs = {{4, 5}, {7, 6}, {16, 17}, {23, 22}, {0, 1}, {3, 2}, {18, 19}, {21, 20}};
      for (int[] q : pairs) {
         float best = 9F;
         for (int side = 0; side < 4; side++) { // where the kerb leaves the one square and enters the other
            best = Math.min(best, Math.abs(cross(word(q[0]), side) - cross(word(q[1]), side ^ 1)));
         }
         Check.check(best < 0.12F, "kerbs " + q[0] + " and " + q[1] + " join: " + best);
      }
      // a kerb that faces north and slants, two squares along for one down, the road south of it: no gutter, as along any north kerb; one that faces west has it without a gap
      LiquidStreets.Tiles north = (x, y) -> {
         int edge = Math.floorDiv(x, 2) + 10, in = Math.floorMod(x, 2); // the square with the kerb in this column
         return y == edge ? tile(false, true) | (in == 0 ? 16 : 17) + 1 << LiquidStreets.BEND : tile(y > edge, y < edge);
      }, west = (x, y) -> north.at(y, x) == 0 ? 0 : x == Math.floorDiv(y, 2) + 10 ? tile(false, true) | (Math.floorMod(y, 2) == 0 ? 7 : 6) + 1 << LiquidStreets.BEND : tile(x > Math.floorDiv(y, 2) + 10, x < Math.floorDiv(y, 2) + 10);
      for (int k = 0; k < 12; k++) {
         int e = Math.floorDiv(k, 2) + 10;
         Check.check((LiquidStreets.word(north, k, e + 1) & LiquidStreets.W_ROAD) != 0 && !LiquidStreets.gutter(LiquidStreets.word(north, k, e + 1)), "no gutter at a step of a slanting north kerb");
         Check.check(LiquidStreets.word(north, k, e) >>> LiquidStreets.W_BEND == LiquidStreets.SOUTH, "its road lies to the south");
         Check.check(LiquidStreets.gutter(LiquidStreets.word(west, e + 1, k)), "a gutter all along a slanting west kerb");
         Check.check(LiquidStreets.word(west, e, k) >>> LiquidStreets.W_BEND == LiquidStreets.EAST, "its road lies to the east");
      }
      Check.check((LiquidRivers.kind("street_decoration_01_31") & (LiquidRivers.kind("street_curbs_01_blend_sand_8") | LiquidRivers.kind("blends_natural_01_24"))) == 0, "a south grate is no slanting kerb");
      Check.check(LiquidRivers.kind("street_curbs_01_blend_sand_" + LiquidStreets.PICTURES) >>> LiquidStreets.BEND == 0, "no picture known");
   }

   private static int word(int picture) { // road all round but behind the kerb
      LiquidStreets.Tiles t = (x, y) -> x == 0 && y == 0 ? tile(false, true) | picture + 1 << LiquidStreets.BEND : tile(true, false);
      return LiquidStreets.word(t, 0, 0);
   }

   /** Where the kerb of a word crosses a side of its square (0 west, 1 east, 2 north, 3 south), 9 if it does not. */
   private static float cross(int w, int side) {
      for (float k = 0F; k < 1F; k += 0.01F) {
         float x = side == 0 ? 0F : side == 1 ? 1F : k, y = side == 2 ? 0F : side == 3 ? 1F : k, l = 0.01F;
         if (LiquidStreets.behind(w, x, y) < 0F != LiquidStreets.behind(w, side < 2 ? x : x + l, side < 2 ? y + l : y) < 0F) {
            return k;
         }
      }
      return side * 100F + 9F;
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
      bends();
      System.out.println("LiquidStreetsTest ok");
   }
}
