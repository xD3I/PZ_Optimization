package pzopt;

/**
 * Level of detail (2026-12-05, mc-lod, the Voxy pass): the pure rules of {@link Lod}, {@link LodStore} and {@link LodCensus},
 * free of game classes so the JVM-only tests reach them.
 *
 * <p>Geometry (IsoUtils.XToScreen / YToScreen at 2x tiles): a square (x, y, z) is at world pixel ((x - y) * 64,
 * (x + y) * 32 - z * 192). The ground diamond of chunk (wx, wy) therefore has the bounding box
 * x in [(8u - 8) * 64, (8u + 8) * 64], y in [8v * 32, (8v + 16) * 32] with u = wx - wy, v = wx + wy: 1024 x 512 world
 * pixels, half of it the diamond (262,144 world pixels). The view is the world-pixel rectangle
 * [offX, offX + screenW * zoom] x [offY, offY + screenH * zoom].
 */
public final class LodPolicy {
   private LodPolicy() {
   }

   /** World pixels of one chunk's ground diamond. */
   public static final float DIAMOND_AREA = 1024.0F * 512.0F / 2.0F;

   /**
    * The (u, v) ranges of the chunks whose ground-diamond bounding box meets the view, into {@code out} as
    * {uMin, uMax, vMin, vMax} (inclusive; a chunk exists for every pair with u + v even: wx = (u + v) / 2, wy = (v - u) / 2).
    */
   public static void viewRange(float offX, float offY, float viewW, float viewH, int[] out) {
      out[0] = (int)Math.floor(offX / 512.0F - 1.0F) + 1; // (8u + 8) * 64 > offX
      out[1] = (int)Math.ceil((offX + viewW) / 512.0F + 1.0F) - 1; // (8u - 8) * 64 < offX + viewW
      out[2] = (int)Math.floor(offY / 256.0F - 2.0F) + 1; // (8v + 16) * 32 > offY
      out[3] = (int)Math.ceil((offY + viewH) / 256.0F) - 1; // 8v * 32 < offY + viewH
   }

   /** Whether the ground diamond's centre of chunk (wx, wy) is inside the view (an unbiased area count at the screen edge). */
   public static boolean centreInView(int wx, int wy, float offX, float offY, float viewW, float viewH) {
      float cx = (wx - wy) * 512.0F; // ((8wx + 4) - (8wy + 4)) * 64
      float cy = (wx + wy) * 256.0F + 256.0F; // ((8wx + 4) + (8wy + 4)) * 32
      return cx >= offX && cx < offX + viewW && cy >= offY && cy < offY + viewH;
   }

   /** Whether the ground diamond's bounding box of chunk (wx, wy) meets the view. */
   public static boolean inView(int wx, int wy, float offX, float offY, float viewW, float viewH) {
      float x0 = (wx - wy) * 512.0F - 512.0F;
      float y0 = (wx + wy) * 256.0F;
      return x0 + 1024.0F > offX && x0 < offX + viewW && y0 + 512.0F > offY && y0 < offY + viewH;
   }

   /** Share (0-1) of the view that {@code chunks} ground diamonds cover. */
   public static float share(int chunks, float viewW, float viewH) {
      return viewW <= 0.0F || viewH <= 0.0F ? 0.0F : chunks * DIAMOND_AREA / (viewW * viewH);
   }

   /** Texels of a chunk texture per screen pixel it covers: (zoom / 2^shift)^2 (one texel a pixel at zoom 1, full size). */
   public static float texelsPerPixel(float zoom, int shift) {
      float a = zoom / (1 << Math.max(0, shift));
      return a * a;
   }

   /** Most level pairs of a chunk that get an impostor: levels 0-1 .. 14-15. */
   public static final int MAX_SETS = 8;

   /** A chunk's key: wx and wy as 27-bit two's complement fields (bits 27-53 and 0-26); the top bits stay clear. */
   public static long key(int wx, int wy) {
      return (long)(wx & 0x7FFFFFF) << 27 | wy & 0x7FFFFFF;
   }

   /** The key of one level pair ({@code set} = its bottom level / 2, 0..15) of a chunk. */
   public static long key(int wx, int wy, int set) {
      return (long)(set & 0xF) << 54 | key(wx, wy);
   }

   public static int keyX(long key) {
      return (int)(key << 10 >> 37);
   }

   public static int keyY(long key) {
      return (int)(key << 37 >> 37);
   }

   public static int keySet(long key) {
      return (int)(key >>> 54) & 0xF;
   }

   /**
    * The colour factor that brings an impostor captured under ambient light {@code captured} to the light of now
    * (a lower-resolution stand-in follows the time of day; lamps and windows baked into it scale with it, which is wrong
    * and accepted): now / captured within [1/4, 4]; 1 when either is unknown.
    */
   public static float relight(float captured, float now) {
      if (!(captured > 0.0F) || !(now > 0.0F)) {
         return 1.0F;
      }
      return Math.max(0.25F, Math.min(4.0F, now / captured));
   }

   /**
    * Whether a fresh capture of a level pair is worth a disk write: nothing on disk yet, its content changed while loaded
    * (the bake's dirty flags held an object, item, blood, corpse or tree bit), or the light it was written under differs
    * from now by more than a quarter (the time of day moved on).
    */
   public static boolean worthWriting(boolean onDisk, long bakeDirtyFlags, float writtenLight, float lightNow) {
      if (!onDisk) {
         return true;
      }
      if ((bakeDirtyFlags & CONTENT_FLAGS) != 0L) {
         return true;
      }
      float r = writtenLight > 0.0F ? lightNow / writtenLight : 2.0F;
      return r > 1.25F || r < 0.8F;
   }

   /** FBORenderChunk's dirty bits that mean the level's content changed: blood, corpse, item add / remove / modify, object add / remove / modify, trees. */
   public static final long CONTENT_FLAGS = 1L | 2L | 4L | 8L | 16L | 64L | 128L | 256L | 4096L;

   /** The mip level of a chunk texture of side {@code texSide} that is {@code px} texels wide, or -1 when none is. */
   public static int sourceLevel(int texSide, int px) {
      for (int l = 0; l < 12; l++) {
         if (texSide >> l == px) {
            return l;
         }
         if (texSide >> l < px) {
            break;
         }
      }
      return -1;
   }

   /** Area of the intersection of two rectangles given as x, y, w, h (0 when apart). */
   public static float clipArea(float x, float y, float w, float h, float cx, float cy, float cw, float ch) {
      float x0 = Math.max(x, cx), y0 = Math.max(y, cy);
      float x1 = Math.min(x + w, cx + cw), y1 = Math.min(y + h, cy + ch);
      return x1 > x0 && y1 > y0 ? (x1 - x0) * (y1 - y0) : 0.0F;
   }
}
