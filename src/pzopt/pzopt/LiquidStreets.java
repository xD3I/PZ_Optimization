package pzopt;

/**
 * The fall of a street for the liquid (liquidStreams, pzopt.LiquidGroundGlsl): the game's world is flat, so it is made up from
 * the floor tiles. Everything falls to the south ({@link #SOUTH_X}, {@link #SOUTH_Y}), on a crowned road also towards its kerb: water and
 * blood gather there and run south to the next drain. A street that runs from west to east falls across to its south kerb, along
 * which a slight fall leads to the next drain or street. All of it depends on the few squares round a place only, so it is the
 * same from every side and after loading. No game classes in here: pzopt.LiquidRivers reads the map, tools/LiquidLab.java makes one up.
 */
final class LiquidStreets {
   private LiquidStreets() {
   }

   /** The way all streets fall (y grows to the south), and along a south kerb. */
   static final float SOUTH_X = 0F, SOUTH_Y = 1F, KERB_X = 1F;
   /** mm a square: along a gutter, a lane, a south kerb. */
   static final float GUTTER = 20F, LANE = 6F, ALONG = 5F;
   private static final float[] CROWN = {16F, 9F, 5F, 3F, 0F}; // by the squares between a place and the road's edge

   // what a square's tiles say
   static final int KNOWN = 1, ROAD = 2, KERB = 4, PATCH = 8, SINK = 8; // from bit SINK on: 0 none, a grate at its north, west, south, east side 1-4, a manhole 5

   // a square's ground word, bits 12-31 (LiquidGlsl.groundAt)
   static final int W_ROAD = 1 << 12, W_KERBN = 1 << 13, W_KERBW = 1 << 14;
   static final int REACH = 5; // squares a word looks round

   interface Tiles {
      /** The flags above; 0: not known (yet). */
      int at(int x, int y);

      /** {@link #road(Tiles, int, int)}, kept or not. */
      default int road(int x, int y) {
         return LiquidStreets.road(this, x, y);
      }
   }

   private static int raw(Tiles t, int x, int y) {
      int c = t.at(x, y);
      if (c == 0) {
         return 0;
      }
      if ((c & PATCH) == 0) {
         return (c & ROAD) != 0 ? 2 : 1;
      }
      int road = 0, other = 0; // a mended place is what most round it is
      for (int j = -3; j <= 3; j++) {
         for (int i = -3; i <= 3; i++) {
            int n = t.at(x + i, y + j);
            if (n != 0 && (n & PATCH) == 0) {
               if ((n & ROAD) != 0) {
                  road++;
               } else {
                  other++;
               }
            }
         }
      }
      return road > other ? 2 : 1;
   }

   /** 2: a carriageway, a drive or a car park, at least three squares wide; 1: not; 0: not known. */
   static int road(Tiles t, int x, int y) {
      int c = raw(t, x, y);
      if (c < 2) {
         return c;
      }
      boolean open = false;
      for (int k = 0; k < 9; k++) {
         int all = 2;
         for (int m = 0; m < 9 && all == 2; m++) {
            all = raw(t, x + k % 3 - 2 + m % 3, y + k / 3 - 2 + m / 3);
         }
         if (all == 2) {
            return 2;
         }
         open |= all == 0;
      }
      return open ? 0 : 1;
   }

   private static int ray(Tiles t, int x, int y, int dx, int dy, int max) {
      for (int k = 1; k <= max; k++) {
         if (t.road(x + dx * k, y + dy * k) == 1) {
            return k - 1;
         }
      }
      return max;
   }

   private static boolean kerb(Tiles t, int x, int y, int nx, int ny) {
      int a = t.road(x, y), b = t.road(nx, ny);
      return a + b == 3 && ((t.at(x, y) | t.at(nx, ny)) & KERB) != 0;
   }

   /** The ground word of a square (bits 12-31), 0 where nothing is made up. */
   static int word(Tiles t, int x, int y) {
      int c = t.at(x, y), w = (c >> SINK & 15) << 15, r = t.road(x, y);
      if (kerb(t, x, y, x, y - 1)) {
         w |= W_KERBN;
      }
      if (kerb(t, x, y, x - 1, y)) {
         w |= W_KERBW;
      }
      if (r != 2) {
         return w;
      }
      int no = ray(t, x, y, 0, -1, REACH), so = ray(t, x, y, 0, 1, REACH), we = ray(t, x, y, -1, 0, REACH), ea = ray(t, x, y, 1, 0, REACH), near = Math.min(Math.min(no, so), Math.min(we, ea));
      if (near == REACH) { // the middle of a crossing, or of a car park: that one lies level, with the puddles it had
         boolean corner = false;
         for (int k = 0; k < 4 && !corner; k++) {
            corner = ray(t, x, y, (k & 1) * 2 - 1, (k & 2) - 1, REACH + 2) < REACH + 2;
         }
         if (!corner) {
            return w | W_ROAD | 3 << 19;
         }
      }
      boolean kw = we == 0 && (w & W_KERBW) != 0, ke = ea == 0 && kerb(t, x, y, x + 1, y), ks = so == 0 && kerb(t, x, y, x, y + 1), gutter = kw || ke || ks;
      float gx = we == ea ? 0F : we < ea ? -CROWN[Math.min(we, 4)] : CROWN[Math.min(ea, 4)], gy = CROWN[Math.min(so, 4)], south = kw || ke ? GUTTER : LANE;
      gx += SOUTH_X * south + (ks && !ke ? KERB_X * ALONG : 0F);
      gy = Math.max(gy, SOUTH_Y * south);
      return w | W_ROAD | (gutter ? 0 : 1) << 19 | fall(gx, gy);
   }

   private static final float[] STEEP = {0F, 3F, 6F, 9F, 12F, 16F, 20F, 26F};

   private static int fall(float x, float y) {
      double m = Math.hypot(x, y);
      int k = 0;
      for (int i = 1; i < 8; i++) {
         if (Math.abs(STEEP[i] - m) < Math.abs(STEEP[k] - m)) {
            k = i;
         }
      }
      return ((int)Math.round(Math.atan2(y, x) / (Math.PI / 16)) & 31) << 21 | k << 26;
   }

   private static final float[] ROUGH = {0.2F, 0.4F, 0.7F, 1F};

   interface Words {
      int at(int x, int y);
   }

   /** How uneven the ground is at a place, against open ground (LiquidGroundGlsl's roughAt). */
   static float rough(Words t, float x, float y) {
      int ix = (int)Math.floor(x), iy = (int)Math.floor(y), g = t.at(ix, iy);
      if ((g & W_ROAD) == 0) {
         return 1F;
      }
      float px = x - ix - 0.5F, py = y - iy - 0.5F, sum = 0F, all = 0F;
      for (int k = 0; k < 4; k++) {
         int q = k == 0 ? g : t.at(ix + ((k & 1) == 0 ? 0 : px < 0F ? -1 : 1), iy + ((k & 2) == 0 ? 0 : py < 0F ? -1 : 1));
         if ((q & W_ROAD) != 0) {
            float m = ((k & 1) == 0 ? 1F - Math.abs(px) : Math.abs(px)) * ((k & 2) == 0 ? 1F - Math.abs(py) : Math.abs(py));
            sum += m * ROUGH[q >> 19 & 3];
            all += m;
         }
      }
      return sum / all;
   }

   /** A gutter: the rain of the road and the pavement runs in it. */
   static boolean gutter(int g) {
      return (g & (W_ROAD | 3 << 19)) == W_ROAD;
   }

   /** After a buffer W with the squares' words. */
   static final String GLSL = """
      const uint ROAD = 4096u, KERBN = 8192u, KERBW = 16384u;
      const float STEEP[8] = float[8](0.0, 3.0, 6.0, 9.0, 12.0, 16.0, 20.0, 26.0), ROUGH[4] = float[4](0.2, 0.4, 0.7, 1.0);
      // which way and how steeply a square falls (mm a square)
      vec2 fallOf(uint g) { if ((g & ROAD) == 0u) return vec2(0.0); float a = float((g >> 21) & 31u) * 0.19634954; return vec2(cos(a), sin(a)) * STEEP[(g >> 26) & 7u]; }
      bool gutter(uint g) { return (g & (ROAD | 1572864u)) == ROAD; }
      int sinkOf(uint g) { return int(g >> 15) & 15; }
      // where a grate lies in its square and half its sides, as its picture has it
      vec4 sinkAt(int k) { return k == 1 ? vec4(0.49, 0.26, 0.29, 0.12) : k == 2 ? vec4(0.25, 0.50, 0.12, 0.29) : k == 3 ? vec4(0.49, 0.79, 0.29, 0.12) : k == 4 ? vec4(0.78, 0.50, 0.12, 0.29) : vec4(0.5, 0.5, 0.2, 0.2); }
      // how far a place is inside its square's grate, 0 .. 1
      float sinkIn(int k, vec2 f) { vec4 s = sinkAt(k); vec2 e = s.zw + 0.07 - abs(f - s.xy); return smoothstep(0.0, 0.06, min(e.x, e.y)); }
      """;
}
