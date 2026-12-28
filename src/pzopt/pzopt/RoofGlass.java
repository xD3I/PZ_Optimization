package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import zombie.core.Core;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.Texture;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.sprite.IsoSprite;

/**
 * Rain on the glass of roofs (liquidGlassRoofs, with liquidGlass): skylights, glass roofs. The game has them as ordinary roof tiles whose picture is
 * four tenths opaque (no property says glass), drawn into the chunk textures, so they are found by name: TABLE has every such tile with the plane(s)
 * its glass lies in, from the depth map it draws with (harness/glassroof/planes.py). The water is LiquidGlass's own, on a pane that lies along the
 * slope: it runs down the roof. Roofs can have hundreds of glass squares: those of one shape and slope share VARIANTS tiles of water. Game thread.
 */
final class RoofGlass {
   private RoofGlass() {
   }

   private static final float LEVEL = Liquid.LEVEL;
   static final int VARIANTS = 4, MAX = 1024, INST = 12;

   /** One flat piece of a roof tile's glass: its height over the square z = c + a x + b y (levels). */
   static final class Face {
      float a, b, c;
      Face other;       // of the same tile
      boolean low;      // it is there where it is the lower of the two, else the higher
      float gx, gy, s;  // downhill, levels a square
      float ox, oy, w, len, stretch; // its rectangle: the corner in the square, how wide, how long down the slope; that over a square's length
      Pool pool;
   }

   /** The water of all faces of one shape. */
   static final class Pool {
      final LiquidGlass.Pane[] pane = new LiquidGlass.Pane[VARIANTS];
   }

   private static final Face[] NONE = {};
   private static final HashMap<String, Face[]> TABLE = new HashMap<>();
   private static final IdentityHashMap<IsoSprite, Face[]> KNOWN = new IdentityHashMap<>();

   private static Face face(float a, float b, float c) {
      Face f = new Face();
      f.a = a;
      f.b = b;
      f.c = c;
      f.s = (float)Math.sqrt(a * a + b * b);
      f.gx = f.s < 1e-3F ? 0F : -a / f.s;
      f.gy = f.s < 1e-3F ? 1F : -b / f.s;
      f.stretch = (float)Math.sqrt(1F + f.s * LEVEL * f.s * LEVEL);
      f.w = Math.abs(f.gx) + Math.abs(f.gy);
      f.len = f.w * f.stretch;
      f.ox = 0.5F - (-f.gy + f.gx) * f.w * 0.5F; // (across: (-gy, gx))
      f.oy = 0.5F - (f.gx + f.gy) * f.w * 0.5F;
      return f;
   }

   static {
      HashMap<String, Pool> pools = new HashMap<>();
      for (String row : ROWS()) {
         String[] t = row.trim().split(" ");
         Face f = face(Float.parseFloat(t[2]), Float.parseFloat(t[3]), Float.parseFloat(t[4])), g = null;
         String slope = Math.round(f.a * 30F) + "," + Math.round(f.b * 30F) + "," + t[0].substring(0, t[0].lastIndexOf('_')) + "," + t[1];
         f.pool = pools.computeIfAbsent(slope, k -> new Pool());
         if (t.length > 5 && Math.abs(f.a - Float.parseFloat(t[6])) + Math.abs(f.b - Float.parseFloat(t[7])) > 0.06F) { // (else one plane, bent by its depth map)
            g = face(Float.parseFloat(t[6]), Float.parseFloat(t[7]), Float.parseFloat(t[8]));
            f.other = g;
            g.other = f;
            f.low = g.low = t[5].equals("<");
            slope += t[5];
            f.pool = pools.computeIfAbsent(slope, k -> new Pool());
            g.pool = pools.computeIfAbsent(slope + " 2", k -> new Pool());
         }
         TABLE.put(t[0], g == null ? new Face[] {f} : new Face[] {f, g});
      }
   }

   static Face[] of(IsoSprite s) {
      Face[] f = KNOWN.get(s);
      if (f == null) {
         KNOWN.put(s, f = s.getName() == null ? NONE : TABLE.getOrDefault(s.getName(), NONE));
      }
      return f;
   }

   /** What a chunk has of it: looked at again now and then (a roof can burn down or be built). */
   private static final class Seen {
      int wx, wy;
      double at = -1.0;
      final ArrayList<IsoObject> glass = new ArrayList<>();
      final java.util.BitSet hidden = new java.util.BitSet(); // the roof is taken off there, asked every fourth frame
      long asked = -1L;
   }

   private static final IdentityHashMap<IsoChunk, Seen> CHUNKS = new IdentityHashMap<>();
   private static long ns, frames, drawn;
   private static final int[] why = new int[6]; // glass tiles near, off the picture, taken off, dark
   private static int side; // devGlassRoofAlternate

   static void reset() {
      CHUNKS.clear();
      for (Face[] t : TABLE.values()) {
         for (Face f : t) {
            java.util.Arrays.fill(f.pool.pane, null);
         }
      }
   }

   static boolean on() {
      return Config.LIQUID_GLASS_ROOFS && side == 0;
   }

   /** devGlassRoofAlternate=N: every N frames without it, the GPU sections' names say which (.on / .off). */
   static String alternate(long frame) {
      if (Config.DEV_GLASS_ROOF_ALTERNATE <= 0) {
         return "";
      }
      side = (int)(frame / Config.DEV_GLASS_ROOF_ALTERNATE & 1L);
      return side == 0 ? ".on" : ".off";
   }

   private static void scan(IsoChunk c, Seen s, double time) {
      s.wx = c.wx;
      s.wy = c.wy;
      s.at = time;
      s.glass.clear();
      s.asked = -1L;
      for (int z = Math.max(1, c.minLevel); z <= c.maxLevel; z++) {
         IsoGridSquare[] q = c.getSquaresForLevel(z);
         for (int i = 0; q != null && i < q.length; i++) {
            if (q[i] == null) {
               continue;
            }
            java.util.List<IsoObject> o = q[i].getObjects();
            for (int k = 0; k < o.size(); k++) {
               IsoSprite sp = o.get(k).getSprite();
               if (sp != null && of(sp) != NONE) {
                  s.glass.add(o.get(k));
               }
            }
         }
      }
   }

   /** Where the windows were just drawn: every square of roof glass in the picture, with its water. */
   static void collect(LiquidGlassGpu.Frame f, int playerIndex, ArrayList<IsoChunk> chunks, IsoCell cell, double time, int anchorX, int anchorY, float soaked, boolean rains) {
      f.nRoof = 0;
      if (!on() || !rains && soaked < 0.05F) {
         return;
      }
      long t0 = System.nanoTime();
      int scans = 2, camZ = (int)Math.floor(IsoCamera.frameState.camCharacterZ);
      float a32 = 32F * Core.tileScale, a16 = 16F * Core.tileScale, ox = IsoCamera.frameState.offX, oy = IsoCamera.frameState.offY, zoom = Core.getInstance().getZoom(playerIndex);
      float day = zombie.core.opengl.RenderSettings.getInstance().getAmbientForPlayer(playerIndex);
      float ww = IsoCamera.getScreenWidth(playerIndex) * zoom, wh = IsoCamera.getScreenHeight(playerIndex) * zoom;
      for (int i = 0; i < chunks.size(); i++) {
         IsoChunk c = chunks.get(i);
         Seen s = CHUNKS.get(c);
         if (s == null) {
            CHUNKS.put(c, s = new Seen());
         }
         if (s.at < 0.0 || s.wx != c.wx || s.wy != c.wy || time - s.at > 3.0) {
            if (scans-- <= 0) {
               if (s.wx != c.wx || s.wy != c.wy) {
                  continue;
               }
            } else {
               scan(c, s, time);
            }
         }
         boolean ask = s.asked < 0L || (frames + i & 3L) == 0L || frames - s.asked > 3L;
         if (ask) {
            s.asked = frames;
         }
         for (int k = 0; k < s.glass.size() && f.nRoof < MAX; k++) {
            IsoObject o = s.glass.get(k);
            IsoGridSquare q = o.square;
            why[0]++;
            if (q == null || o.getSprite() == null) {
               continue;
            }
            float sx = (q.x - q.y) * a32 - ox, sy = (q.x + q.y - 6 * q.z) * a16 - oy;
            if (sx < -2F * a32 || sx > ww + 2F * a32 || sy < -8F * a16 || sy > wh + 8F * a16) {
               why[1]++;
               continue;
            }
            if (ask) {
               s.hidden.set(k, q.z > camZ && FBORenderCutaways.getInstance().pzoptSquareHidden(playerIndex, q));
            }
            if (s.hidden.get(k)) {
               why[2]++;
               continue; // the roof is taken off
            }
            IsoGridSquare.ILighting lt = q.lighting[playerIndex];
            ColorInfo l = lt == null ? null : lt.lightInfo();
            float sky = o.getSprite().forceAmbient ? day : 0F, lr = Math.max(sky, l == null ? 0F : l.r), lg = Math.max(sky, l == null ? 0F : l.g), lb = Math.max(sky, l == null ? 0F : l.b); // (ForceAmbient: most roof tiles are drawn with the day's own light)
            float bright = Math.max(lr, Math.max(lg, lb)), show = Math.max(0F, Math.min(1F, (bright - 0.02F) / 0.10F));
            if (show <= 0F) {
               why[3]++;
               continue;
            }
            for (Face p : of(o.getSprite())) {
               int v = (q.x * 73856093 ^ q.y * 19349663 ^ q.z * 83492791) >>> 5 & VARIANTS - 1;
               LiquidGlass.Pane w = p.pool.pane[v];
               for (int o2 = 0; (w == null || w.tile < 0) && o2 < VARIANTS && LiquidGlass.roofTiles > 12; o2++) { // (first a tile for every shape, then the variants)
                  if (p.pool.pane[o2] != null && p.pool.pane[o2].tile >= 0) {
                     w = p.pool.pane[o2];
                  }
               }
               if (w == null) {
                  w = LiquidGlass.roof(p, v, o.getSprite().getTextureForCurrentFrame(o.getDir()));
                  p.pool.pane[v] = w;
               }
               LiquidGlass.roofSeen(w);
               if (w.tile < 0 || f.nRoof >= MAX) {
                  continue;
               }
               int at = f.nRoof++ * INST;
               f.roof[at] = q.x + p.ox - anchorX;
               f.roof[at + 1] = q.y + p.oy - anchorY;
               f.roof[at + 2] = (q.z + p.c + p.a * p.ox + p.b * p.oy) * LEVEL;
               f.roof[at + 3] = w.tile;
               f.roof[at + 4] = p.gx;
               f.roof[at + 5] = p.gy;
               f.roof[at + 6] = p.s * LEVEL / p.stretch; // down per length of the slope
               f.roof[at + 7] = q.z;
               f.roof[at + 8] = lr * 0.9F;
               f.roof[at + 9] = lg * 0.9F;
               f.roof[at + 10] = lb * 0.9F;
               f.roof[at + 11] = show * show * (3F - 2F * show);
            }
         }
      }
      if (CHUNKS.size() > 1500) {
         CHUNKS.clear();
      }
      ns += System.nanoTime() - t0;
      frames++;
      drawn += f.nRoof;
   }

   static String stats() {
      return String.format(java.util.Locale.ROOT, "roof glass: %d tiles known, %.1f faces a frame, game thread %.2f us a frame", TABLE.size(), frames == 0 ? 0.0 : (double)drawn / frames, frames == 0 ? 0.0 : ns / 1e3 / frames) + ", chunks " + CHUNKS.size() + ", near / off / hidden / dark " + java.util.Arrays.toString(why);
   }

   /** name, the glass's shape in the square, its plane(s): slope along x, along y, height at the north corner (levels). < the lower of two counts, > the higher. */
   private static String[] ROWS() {
      return """
         roofs_02_32 0 .000 -.334 .360
         roofs_02_33 0 .000 -.333 .693
         roofs_02_34 0 .000 -.334 1.027
         roofs_02_35 1 -.336 .000 1.023
         roofs_02_36 1 -.336 .000 .690
         roofs_02_37 1 -.336 .000 .356
         roofs_02_40 0 .000 -.333 .360 < -.336 .000 .356
         roofs_02_41 0 .000 -.333 .693 < -.336 .000 .690
         roofs_02_42 0 .000 -.333 1.027 < -.336 .000 1.023
         roofs_02_43 0 .000 -.333 .360 > -.336 .000 .356
         roofs_02_44 0 .000 -.333 .693 > -.336 .000 .690
         roofs_02_45 0 .000 -.333 1.027 > -.336 .000 1.023
         roofs_02_46 2 -.336 .000 .690
         roofs_02_47 3 .000 -.333 .693
         roofs_02_50 1 .000 .000 .335
         roofs_02_51 1 .000 .000 .335
         roofs_02_54 1 .000 .000 .000
         roofs_02_55 1 .000 .000 .000
         roofs_02_56 4 .000 -.333 .360
         roofs_02_57 4 .000 -.333 .693
         roofs_02_58 4 .000 -.333 1.026
         roofs_02_59 4 -.336 .000 1.023
         roofs_02_60 4 -.336 .000 .689
         roofs_02_61 4 -.336 .000 .356
         roofs_02_78 2 -.335 .000 1.022
         roofs_02_79 3 .000 -.333 1.027
         roofs_30_04_0 0 .000 -.170 .187
         roofs_30_04_1 0 .000 -.170 .358
         roofs_30_04_2 0 .000 -.170 .524
         roofs_30_04_3 0 .000 -.170 .690
         roofs_30_04_4 0 .000 -.168 .851
         roofs_30_04_5 0 .000 -.170 1.021
         roofs_30_04_8 0 -.170 .000 1.019
         roofs_30_04_9 0 -.170 .000 .853
         roofs_30_04_10 0 -.170 .000 .687
         roofs_30_04_11 0 -.170 .000 .521
         roofs_30_04_12 0 -.170 .000 .355
         roofs_30_04_13 0 -.170 .000 .184
         roofs_30_04_16 5 .168 .000 .017
         roofs_30_04_17 6 .166 .000 .189
         roofs_30_04_18 7 .167 .000 .354
         roofs_30_04_19 7 .167 .000 .520
         roofs_30_04_20 5 .168 .000 .686
         roofs_30_04_21 5 .168 .000 .851
         roofs_30_04_24 5 .000 .168 .849
         roofs_30_04_25 5 .000 .168 .683
         roofs_30_04_26 8 .000 .167 .518
         roofs_30_04_27 9 .000 .167 .352
         roofs_30_04_28 10 .000 .166 .187
         roofs_30_04_29 5 .000 .168 .014
         roofs_30_04_32 0 .000 -.170 .187 > -.170 .000 .184
         roofs_30_04_33 0 .000 -.170 .358 > -.170 .000 .355
         roofs_30_04_34 0 .000 -.170 .524 > -.169 .000 .521
         roofs_30_04_35 0 .000 -.170 .690 > -.169 .000 .687
         roofs_30_04_36 0 .000 -.170 .855 > -.170 .000 .852
         roofs_30_04_37 0 .000 -.170 1.021 > -.169 .000 1.018
         roofs_30_04_48 5 .167 .000 .018 > .000 .167 .016
         roofs_30_04_49 7 .161 .000 .193 > .000 .161 .191
         roofs_30_04_50 7 .165 .000 .356 > .000 .165 .354
         roofs_30_04_51 5 .165 .000 .522 > .000 .165 .520
         roofs_30_04_52 5 .166 .000 .687 > .000 .166 .685
         roofs_30_04_53 5 .167 .000 .853 > .000 .167 .850
         roofs_30_04_58 11 .110 -.611 1.184 < .000 .000 .675
         roofs_30_04_64 0 .000 -.170 .187 < -.170 .000 .184
         roofs_30_04_65 0 .000 -.170 .358 < -.170 .000 .355
         roofs_30_04_66 0 .000 -.170 .524 < -.170 .000 .521
         roofs_30_04_67 0 .000 -.170 .690 < -.170 .000 .687
         roofs_30_04_68 0 .000 -.170 .855 < -.170 .000 .853
         roofs_30_04_69 0 .000 -.170 1.021 < -.170 .000 1.019
         roofs_30_04_88 7 .000 .170 .848 < .170 .000 .851
         roofs_30_04_89 7 .000 .169 .682 < .169 .000 .685
         roofs_30_04_90 7 .000 .169 .517 < .169 .000 .519
         roofs_30_04_91 7 .000 .169 .350 < .169 .000 .353
         roofs_30_04_92 12 .000 .170 .185 < .170 .000 .187
         roofs_30_04_93 7 .000 .170 .014 < .170 .000 .016
         roofs_shallow_01_96 5 -.088 -.048 .297 > -.092 .000 .279
         roofs_shallow_01_97 5 -.088 -.053 .397 > -.092 .000 .376
         roofs_shallow_01_98 13 .124 .000 .261
         roofs_shallow_01_99 14 .128 .000 .141
         roofs_shallow_01_100 15 .000 .125 .140
         roofs_shallow_01_101 16 .000 .124 .258
         roofs_shallow_01_102 5 .000 -.093 .378
         roofs_shallow_01_103 5 .000 -.093 .281
         roofs_shallow_01_104 17 -.090 -.046 .398 < -.084 .053 .324
         roofs_shallow_01_105 18 -.072 -.030 .284 < .000 .084 .151
         roofs_shallow_01_106 19 .000 .130 .253 < .129 .000 .256
         roofs_shallow_01_107 20 .000 .132 .136 < .131 .000 .138
         roofs_shallow_01_108 5 -.046 -.047 .364
         roofs_shallow_01_109 5 -.046 -.047 .267
         roofs_shallow_01_110 21 .047 -.052 .211
         roofs_shallow_01_111 21 .000 -.092 .377 < .138 .000 .253
         roofs_shallow_01_112 5 -.047 -.057 .299
         roofs_shallow_01_113 5 -.048 -.059 .398
         roofs_shallow_01_114 22 .053 .053 .289
         roofs_shallow_01_115 19 .059 .055 .166
         roofs_shallow_01_116 23 .000 .125 .142 > -.090 .000 .278
         roofs_shallow_01_117 24 -.040 .079 .319
         roofs_shallow_01_118 25 .075 -.033 .320
         roofs_shallow_01_119 26 .126 .000 .143 > .000 -.091 .280
         """.strip().split("\n");
   }
}
