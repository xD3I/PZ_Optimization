package pzopt;

import zombie.iso.IsoGridSquare;

/**
 * The 3D plants (pzopt.RealTrees) in the liquid (pzopt.Liquid), the game thread's part: a word a square that says what grows there, for the drops of blood and rain that
 * meet it (LiquidPlantsGlsl.WORDS); which plants may have blood on them, so that only those look for it when they are drawn; the push a jet gives a light one.
 * On while the plants are models and liquidBlood / liquidRain is on; there is no setting of its own.
 */
final class LiquidPlants {
   private LiquidPlants() {
   }

   private static final float[] DENSE = {0.15F, 0.35F, 0.7F, 1.2F, 2F, 3F, 5F, 8F};
   static final int ROUND = 0, CONE = 1, STRAIGHT = 2, VINE = 3, NORTH = 1 << 28, WEST = 1 << 29, REF = 1 << 30, HERE = 1 << 31;

   /** LiquidPlantsGlsl.WORDS: metres; from: where the crown begins, of the height; dense: how much of what goes through is caught a metre (1 / m). */
   static int word(float high, float wide, float from, float stem, float dense, int form) {
      int d = 0;
      for (int i = 1; i < DENSE.length; i++) {
         if (Math.abs(DENSE[i] - dense) < Math.abs(DENSE[d] - dense)) {
            d = i;
         }
      }
      return clamp(Math.round(high * 10F), 1, 127) | clamp(Math.round(wide * 20F), 1, 63) << 7 | clamp(Math.round(from * 31F), 0, 31) << 13 | clamp(Math.round(stem * 100F), 0, 31) << 18 | d << 23 | form << 26 | HERE;
   }

   private static int clamp(int v, int a, int b) {
      return Math.max(a, Math.min(b, v));
   }

   static float wide(int w) {
      return (w >> 7 & 63) * 0.05F;
   }

   /** Are any plants models now? */
   static boolean on() {
      return RealTrees.shown() && Config.DEV_REAL_TREES / 100 != 1;
   }

   private static int at(int x, int y) {
      return LiquidPlantsGlsl.WORDS_AT + (x & 63 | (y & 63) << 6);
   }

   /** Liquid.square, level 0: what grows on this square into the map; a crown reaches over the squares beside its own. True: something changed. */
   static boolean square(IsoGridSquare s, int x, int y, int[] world) {
      int i = at(x, y), w = s == null || !on() ? 0 : RealTrees.liquidWord(s), had = world[i];
      if (w == 0 && had < 0 | (had & REF) == 0) {
         world[i] = 0;
         return had != 0;
      }
      if (w == 0) { // the crown of a neighbour over it stays as long as that one
         int t = world[at(x + (had & 15) - 8, y + (had >> 4 & 15) - 8)];
         if ((t & (HERE | REF)) != HERE) {
            world[i] = 0;
            return true;
         }
         return false;
      }
      boolean changed = had != w;
      world[i] = w;
      return reach(x, y, w, world) | changed;
   }

   static boolean reach(int x, int y, int w, int[] world) {
      int n = Math.min(7, (int)Math.ceil(wide(w) - 0.5F));
      boolean changed = false;
      for (int b = -n; b <= n; b++) {
         for (int a = -n; a <= n; a++) {
            float far = a * a + b * b, r = wide(w) + 0.5F;
            if (a == 0 && b == 0 || far >= r * r) {
               continue;
            }
            int i = at(x + a, y + b), had = world[i], ref = REF | 8 - a | 8 - b << 4;
            if (had == ref || had < 0) {
               continue; // (what grows there itself is not looked past)
            }
            if ((had & REF) != 0) {
               int ox = (had & 15) - 8, oy = (had >> 4 & 15) - 8;
               if (ox * ox + oy * oy <= far && (world[at(x + a + ox, y + b + oy)] & (HERE | REF)) == HERE) {
                  continue; // a nearer one
               }
            }
            world[i] = ref;
            changed = true;
         }
      }
      return changed;
   }

   // ------------------------------------------------------------------------------------------------ which ones may have blood on them

   private static final int[] CHUNK = new int[4096]; // by the chunk's place & 63: its number + 1, 0 none
   private static volatile boolean any;
   private static double sweepAt;
   private static float busyFor; // seconds something may still run on them

   static void clear() {
      java.util.Arrays.fill(CHUNK, 0);
      any = false;
      busyFor = 0F;
   }

   private static int chunk(int cx, int cy) {
      return (cx & 0xFFFF | cy << 16) + 1;
   }

   /** Liquid.touch: blood flies round here. */
   static void touched(float x, float y) {
      if (!on()) {
         return;
      }
      for (int cy = (int)Math.floor(y - 6F) >> 3; cy <= (int)Math.floor(y + 6F) >> 3; cy++) {
         for (int cx = (int)Math.floor(x - 6F) >> 3; cx <= (int)Math.floor(x + 6F) >> 3; cx++) {
            CHUNK[cx & 63 | (cy & 63) << 6] = chunk(cx, cy);
         }
      }
      any = true;
      busyFor = Math.max(busyFor, Config.LIQUID_DRY_S * 2F + 30F);
   }

   /** Does anything stand within three squares of it? */
   static boolean beside(float x, float y, int[] world) {
      if (!on()) {
         return false;
      }
      int cx = (int)Math.floor(x), cy = (int)Math.floor(y);
      for (int i = 0; i < 49; i++) {
         if ((world[at(cx + i % 7 - 3, cy + i / 7 - 3)] & (HERE | REF)) != 0) {
            return true;
         }
      }
      return false;
   }

   /** May the plant on this square have some on it? (from the recording threads too) */
   static boolean near(int x, int y) {
      return any && CHUNK[x >> 3 & 63 | (y >> 3 & 63) << 6] == chunk(x >> 3, y >> 3);
   }

   /** Liquid.frameStart: does anything move on them? What is left far behind is forgotten. */
   static boolean frame(float dt, double time, float x, float y, float rain) {
      if (!any) {
         return false;
      }
      busyFor -= dt;
      if (time > sweepAt || time < sweepAt - 5.0) {
         sweepAt = time + 2.0;
         boolean left = false;
         for (int i = 0; i < CHUNK.length; i++) {
            if (CHUNK[i] != 0) {
               int k = CHUNK[i] - 1;
               if (Math.abs(((short)k & 0xFFFF) * 8 + 4 - x) > 44F || Math.abs((k >>> 16) * 8 + 4 - y) > 44F) {
                  CHUNK[i] = 0; // (its map is given up at the window's edge)
               } else {
                  left = true;
               }
            }
         }
         any = left;
      }
      return busyFor > 0F || rain > 0F;
   }

   // --------------------------------------------------------------------------------------------------------------- a jet's push

   private static final int NUDGES = 8, N = 7;
   private static float[] nudge = new float[NUDGES * N]; // x, y, direction, strength, when (Air.time's low part), number
   private static int nudges;
   private static volatile int last;

   /** A blow's jets fly off at (x, y) along (dx, dy): what light things stand in their way give a little. */
   static void jet(float x, float y, float dx, float dy, float power) {
      if (!on()) {
         return;
      }
      float[] a = nudge.clone();
      int k = nudges++ % NUDGES * N;
      a[k] = x;
      a[k + 1] = y;
      a[k + 2] = dx;
      a[k + 3] = dy;
      a[k + 4] = power;
      a[k + 5] = (float)(Air.time % 4096.0);
      a[k + 6] = nudges;
      nudge = a;
      last = nudges;
   }

   /** The number of the newest blow. */
   static int last() {
      return last;
   }

   /** How hard the blows since number {@code seen} push what stands at (x, y): out = direction x, y, strength 0..1. False: not at all, or not there yet. */
   static boolean push(float x, float y, int seen, float[] out) {
      float[] a = nudge;
      float now = (float)(Air.time % 4096.0);
      out[2] = 0F;
      for (int k = 0; k < a.length; k += N) {
         float age = now - a[k + 5];
         if (a[k + 6] <= seen || age < 0F || age > 1F) {
            continue;
         }
         float rx = x - a[k], ry = y - a[k + 1], along = rx * a[k + 2] + ry * a[k + 3], side = Math.abs(rx * a[k + 3] - ry * a[k + 2]);
         float s = a[k + 4] * hit(along, side);
         if (s > out[2]) {
            out[0] = a[k + 2];
            out[1] = a[k + 3];
            out[2] = s;
         }
      }
      return out[2] > 0.02F;
   }

   /** 1 right before it, less farther off and to the side, 0 behind it and from 3 squares on. */
   static float hit(float along, float side) {
      return along < -0.3F || along > 3F ? 0F : (1F - Math.max(0F, along) / 3F) * Math.max(0F, 1F - side / (0.5F + 0.35F * Math.max(0F, along)));
   }

   // ---------------------------------------------------------------------------------------------------------------- the rain

   private static float drips; // how much falls off the leaves, 0..1

   /** RealTrees.weather: it rises as they fill, and goes on for a minute after the rain. */
   static void rain(float rain, float dt) {
      drips = Liquid.rainOn() && on() ? drip(drips, rain, dt) : 0F;
   }

   static float drip(float had, float rain, float dt) {
      float to = rain > 0F ? Math.min(1F, 0.35F + 0.9F * rain) : 0F;
      return to > had ? Math.min(to, had + dt * (0.03F + 0.12F * rain)) : Math.max(to, had - dt * (0.004F + 0.025F * had));
   }

   static float drips() {
      return drips;
   }
}
