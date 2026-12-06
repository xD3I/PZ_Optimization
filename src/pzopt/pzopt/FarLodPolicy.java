package pzopt;

/**
 * farLod (2026-11-28): the pure rules of {@link FarLod}, kept free of game classes so the JVM-only tests reach them.
 *
 * <p>A chunk-level texture holds one texel per screen pixel at zoom 1 (FBORenderLevels sizes it from the tile art, 1024 x
 * 1024 on a 4K+ screen), and the composite draws it at {@code w / zoom} screen pixels, so at the widest zoom (2.5) a texel
 * is 0.4 pixel: 6.25 texels per pixel that the composite's mip chain throws away again. A texture of {@code w >> s} texels
 * still gives at least one texel per pixel while {@code zoom >= 2^s}; {@code startZoom} moves that threshold (a value
 * above 1 per shift keeps more than a texel per pixel).
 */
public final class FarLodPolicy {
   private FarLodPolicy() {
   }

   /** The size shift for a zoom: shift s (texture side divided by 2^s) needs zoom >= startZoom * 2^(s-1); at most maxShift. */
   public static int shiftFor(float zoom, float startZoom, int maxShift) {
      if (!(zoom > 0.0F) || !(startZoom > 0.0F)) {
         return 0;
      }
      int s = 0;
      float need = startZoom;
      while (s < maxShift && zoom >= need - 0.001F) {
         s++;
         need *= 2.0F;
      }
      return s;
   }

   /** Texels of one texture side at a shift, never under 16. */
   public static int physical(int nominal, int shift) {
      return Math.max(Math.min(nominal, 16), nominal >> Math.max(0, shift));
   }

   /**
    * A texture's shift is wrong for this frame when it is coarser than wanted (too few texels per pixel: re-bake soon) or,
    * only when {@code alsoFiner}, finer than wanted (the bake would waste fill; done at its next bake anyway).
    */
   public static boolean mismatch(int have, int want, boolean alsoFiner) {
      return have > want || alsoFiner && have < want;
   }

   /**
    * devFarLodAlternate: whether the period holding {@code nowMs} has the reduced size on (every other period, on first);
    * periodMs <= 0 = always on.
    */
   public static boolean alternateOn(long nowMs, long startMs, int periodMs) {
      if (periodMs <= 0) {
         return true;
      }
      long k = Math.max(0L, nowMs - startMs) / periodMs;
      return (k & 1L) == 0L;
   }

   /** Bytes of a chunk-level texture: RGBA8 with its mip chain capped at {@code mipLevels} extra levels, plus a 32-bit depth. */
   public static long bytes(int w, int h, int mipLevels) {
      long colour = 0L;
      int lw = w, lh = h;
      for (int i = 0; i <= Math.max(0, mipLevels); i++) {
         colour += (long)lw * lh * 4L;
         lw = Math.max(1, lw >> 1);
         lh = Math.max(1, lh >> 1);
      }
      return colour + (long)w * h * 4L;
   }
}
