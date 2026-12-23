package pzopt;

import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;

/** Where rain and blood run on the ground (liquidStreams): the map's tiles for pzopt.LiquidStreets. Game thread. */
final class LiquidRivers {
   /** Its bits of a square's ground word (LiquidGlsl.groundAt). */
   static final int BITS = ~0xFFF;
   private static final int N = 128;
   private static final int[] tag = new int[N * N];
   private static final short[] tiles = new short[N * N];
   private static final byte[] roads = new byte[N * N]; // LiquidStreets.road 
   private static final java.util.IdentityHashMap<IsoSprite, Integer> kinds = new java.util.IdentityHashMap<>();
   private static IsoCell cell;

   private LiquidRivers() {
   }

   static boolean on() {
      return Config.LIQUID_STREAMS && Config.LIQUID_GROUND;
   }

   private static int slot(int x, int y) {
      return x & N - 1 | (y & N - 1) << 7;
   }

   private static int name(int x, int y) {
      return (x & 0xFFFF) << 16 | y & 0xFFFF;
   }

   private static final LiquidStreets.Tiles MAP = new LiquidStreets.Tiles() {
      @Override
      public int at(int x, int y) {
         int i = slot(x, y);
         if (tag[i] == name(x, y) && tiles[i] != 0) {
            return tiles[i];
         }
         IsoGridSquare s = cell.getGridSquare(x, y, 0);
         return s == null ? 0 : put(i, x, y, tilesOf(s));
      }

      @Override
      public int road(int x, int y) {
         int i = slot(x, y), t = at(x, y);
         if (t == 0) {
            return 0;
         }
         if (roads[i] == 0) {
            int r = LiquidStreets.road(this, x, y);
            if (r == 0) {
               return 0;
            }
            roads[i] = (byte)r;
         }
         return roads[i];
      }
   };

   private static int put(int i, int x, int y, int t) {
      tag[i] = name(x, y);
      tiles[i] = (short)t;
      roads[i] = 0;
      return t;
   }

   static int ground(IsoGridSquare s, int x, int y, int l) {
      if (l != 0 || !on() || s == null) {
         return 0;
      }
      IsoCell c = IsoWorld.instance.currentCell;
      if (c != cell) {
         cell = c;
         java.util.Arrays.fill(tiles, (short)0);
      }
      int i = slot(x, y), t = tilesOf(s);
      if (tag[i] != name(x, y) || tiles[i] == 0) {
         put(i, x, y, t);
      } else if (tiles[i] != t) { // a floor was laid or taken up
         put(i, x, y, t);
         for (int j = -5; j <= 5; j++) {
            for (int k = -5; k <= 5; k++) {
               roads[slot(x + k, y + j)] = 0;
            }
         }
      }
      return LiquidStreets.word(MAP, x, y);
   }

   /** The word of a square of the ground, wherever it is loaded. */
   static int word(int x, int y) {
      IsoCell c = IsoWorld.instance.currentCell;
      return c == null || !on() ? 0 : ground(c.getGridSquare(x, y, 0), x, y, 0);
   }

   private static final int BENT = 256 | 512; // a slanting kerb's edge, natural ground or a whole footway tile over the floor

   private static int kindOf(IsoSprite sp) {
      if (sp == null) {
         return 0;
      }
      Integer k = kinds.get(sp);
      if (k == null) {
         if (kinds.size() > 20000) {
            kinds.clear();
         }
         kinds.put(sp, k = kind(sp.getName()));
      }
      return k;
   }

   private static int tilesOf(IsoGridSquare s) {
      if (!s.has(IsoFlagType.exterior)) {
         return LiquidStreets.KNOWN;
      }
      int t = LiquidStreets.KNOWN;
      IsoObject floor = s.getFloor();
      java.util.List<IsoObject> os = s.getObjects();
      for (int i = 0; i < os.size(); i++) {
         IsoObject o = os.get(i);
         int k = kindOf(o.getSprite());
         t |= o == floor ? k : k & ~(LiquidStreets.ROAD | LiquidStreets.PATCH);
         java.util.List<zombie.iso.sprite.IsoSpriteInstance> on = o.attachedAnimSprite; // most kerbs and grates are fixed to the floor
         for (int m = 0; on != null && m < on.size(); m++) {
            t |= kindOf(on.get(m).parentSprite) & ~(LiquidStreets.ROAD | LiquidStreets.PATCH);
         }
      }
      if ((t & BENT) == BENT) { // the kerb runs slantwise through the square, with the footway's ground on the larger part
         t = t & ~LiquidStreets.ROAD | LiquidStreets.KERB;
      }
      return t & 0xFF;
   }

   private static final int GRATE = 1 << LiquidStreets.SINK;

   /** By the names of the sheets (counted over ten map cells of seven towns, 2026-12-23). */
   static int kind(String name) {
      if (name == null) {
         return 0;
      }
      int cut = name.lastIndexOf('_'), i = -1;
      if (cut > 0 && cut + 1 < name.length()) {
         i = 0;
         for (int k = cut + 1; k < name.length(); k++) {
            char c = name.charAt(k);
            if (c < '0' || c > '9') {
               return 0;
            }
            i = i * 10 + c - '0';
         }
      }
      if (i < 0) {
         return 0;
      }
      String sheet = name.substring(0, cut);
      switch (sheet) {
         case "blends_street_01":
            return i < 32 ? LiquidStreets.PATCH : i >= 48 && i < 64 ? LiquidStreets.KERB | (i < 56 ? 512 : 0) : LiquidStreets.ROAD; // cracked asphalt and concrete, in roads as in pavements; 48-63 are the pavements: beside a street they stand a kerb higher, with or without its stone
         case "floors_exterior_street_01":
            return i == 16 || i == 17 ? LiquidStreets.ROAD : 0;
         case "street_decoration_01":
            return switch (i) {
               case 13 -> 2 * GRATE;
               case 14 -> GRATE;
               case 15 -> 5 * GRATE;
               case 30 -> 4 * GRATE;
               case 31 -> 3 * GRATE;
               default -> 0;
            };
         default:
            return sheet.startsWith("street_curbs_01") ? sheet.contains("_blend") ? 256 : LiquidStreets.KERB : sheet.equals("blends_natural_01") ? 512 : 0;
      }
   }
}
