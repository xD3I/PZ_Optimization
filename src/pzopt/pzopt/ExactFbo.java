package pzopt;

/**
 * Full-screen framebuffers at the screen's own size ({@code exactFramebuffers}, off by default).
 *
 * <p>The game rounds every framebuffer's two sides up to a power of two, a rule from before OpenGL 2.0: at 5120x2160 the
 * world buffer, the offscreen UI, the rain mask pair and the outline buffers are 8192x4096 each, three times the pixels the
 * screen shows, every one with a depth buffer of the same size. Nothing is ever drawn into the rest. Every reader goes
 * through the texture's HW size (Texture.xEnd / getWidthHW, the screen shader's TextureSize), so the picture is the same.
 *
 * <p>Only the buffers whose makers ask for it ({@link #next}): the world buffer, the offscreen UI, the rain mask pair and the
 * thumbnail's copy of the world. Not the outline buffers: their shader divides its radius by the width asked for and applies
 * it to the rounded texture, so an outline is 1.6 x 1.9 times as thick at 5120x2160 as its radius says, and would get thinner.
 * The upscaler's supersampling (dynResMaxPct above 100) draws into the spare part and keeps the rounded world buffer.
 */
public final class ExactFbo {
   static final int FBO_FLAG = 16; // Texture's "this is a framebuffer" flag
   static volatile int sceneW, sceneH; // the world buffer's size as asked for; 0 = rounded as stock

   private ExactFbo() {}

   /** MultiTextureFBO2.create: is the world buffer made at this size? Also what {@link #matches} compares with. */
   public static boolean scene(int w, int h) {
      boolean on = Config.EXACT_FRAMEBUFFERS && Overrides.enabled() && w > 0 && h > 0 && Config.DYN_RES_MAX_PCT <= 100;
      sceneW = on ? w : 0;
      sceneH = on ? h : 0;
      if (on) {
         Log.info("exact framebuffers: " + w + "x" + h + " instead of " + pow2(w) + "x" + pow2(h) + ", " + savedMb(w, h)
            + " MB less for each buffer with a depth + stencil buffer");
      }
      return on;
   }

   private static volatile Thread asking; // the thread whose next framebuffer texture may be exact

   /** Right before one {@code new Texture(w, h, flags)} of a buffer that may be exact, on the thread that makes it. */
   public static void next() {
      if (sceneW != 0) {
         asking = Thread.currentThread();
      }
   }

   /** TextureID(width, height, flags): the framebuffer {@link #next} announced, if it is the world buffer's size. No game class is touched here (it runs at boot). */
   public static boolean matches(int flags, int w, int h) {
      if (asking != Thread.currentThread()) {
         return false;
      }
      asking = null;
      return sceneW != 0 && (flags & FBO_FLAG) != 0 && w == sceneW && h == sceneH;
   }

   /**
    * The width or height the world buffer would have as stock, for the one reader that scales by it: the vision cone's pass finds the
    * depth of a shadow at pixel / this size in a half-size depth texture the game still rounds up, so both sides have to be rounded.
    * With the exact size it read 0.8 instead of 0.5 texels a pixel at 5120x2160: no darkening out of sight, or in the wrong place.
    */
   public static int visionSize(int worldSize) {
      return sceneW != 0 && (worldSize == sceneW || worldSize == sceneH) ? pow2(worldSize) : worldSize;
   }

   static int pow2(int n) {
      int p = 1;
      while (p < n) {
         p <<= 1;
      }
      return p;
   }

   /** Colour RGBA8 + depth-stencil D24S8 (8 bytes a pixel) the rounding costs one buffer, in MB (10^6). */
   static long savedMb(int w, int h) {
      return ((long)pow2(w) * pow2(h) - (long)w * h) * 8L / 1_000_000L;
   }
}
