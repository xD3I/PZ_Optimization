package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import zombie.core.textures.TextureDraw;

/**
 * glViewportMemo (x3d-draw, 2026-12-26). Render thread. With per-pixel light on, every chunk texture's shader start of the composite asked the driver
 * for the viewport (PixelLight.Gl.mapping: 0.29 ms a frame of the render thread in Louisville, NVIDIA), and the reflections' frame start asked once
 * a frame which framebuffer is bound (0.13 ms: the first question of a frame waits for the driver's own thread).
 *
 * <p>The viewport of the world pass is a function of the command that set it (glDoStartFrame*, glViewport, glBuffer: their arguments and the bound
 * framebuffer), and whatever draws in between puts it back (the tiles after it would land elsewhere otherwise). So the answer is kept per such
 * command: asked the first time the command appears with these arguments, and again every {@link #REASK} frames. With the upscaler on (its viewport
 * moves by a fraction of a pixel every frame) the answer is kept only until the next command that may change it.
 *
 * <p>devGlQueryCheck asks the driver as well and counts the differences. devGlQueryAlternate=N switches the memo off and on every N ms and logs the
 * render thread's time in the world list, both halves.
 */
public final class GlQuery {
   public static final boolean ON = Config.GL_VIEWPORT_MEMO && Overrides.enabled();
   private static final int REASK = 120, SLOTS = 8;
   private static final long CHANGES = bits(TextureDraw.Type.glBuffer, TextureDraw.Type.glDoStartFrame, TextureDraw.Type.glDoStartFrameText, TextureDraw.Type.glDoEndFrame,
         TextureDraw.Type.glViewport, TextureDraw.Type.glDoStartFrameFx, TextureDraw.Type.glDoEndFrameFx, TextureDraw.Type.FBORenderChunkEnd, TextureDraw.Type.FBORenderChunkStart,
         TextureDraw.Type.glDoStartFrameNoZoom, TextureDraw.Type.glDoStartFrameFlipY, TextureDraw.Type.glBindFramebuffer);

   private GlQuery() {
   }

   private static long bits(TextureDraw.Type... t) {
      long m = 0L;
      for (TextureDraw.Type x : t) {
         m |= 1L << x.ordinal();
      }
      return m;
   }

   private static int type, a, b, c, d; // the last command that may have moved the viewport
   private static float f;
   private static boolean fresh; // cur[] answers for it
   private static final float[] cur = new float[4];
   private static final int[][] keys = new int[SLOTS][];
   private static final float[][] values = new float[SLOTS][4];
   private static final int[] age = new int[SLOTS];
   private static int next;
   private static long asked, served, checks, wrong, lastLog;

   /** Render thread, TextureDraw.run, every command. */
   public static void op(TextureDraw t) {
      int o = t.type.ordinal();
      if ((CHANGES >>> o & 1L) != 0L) {
         type = o;
         a = t.a;
         b = t.b;
         c = t.c;
         d = t.d;
         f = t.f1;
         fresh = false;
      }
   }

   /** Render thread, inside a command of the world pass: x, y, width, height of the viewport. */
   public static void viewport(float[] out) {
      if (!ON || off) {
         GL11.glGetFloatv(GL11.GL_VIEWPORT, out);
         return;
      }
      if (!fresh) {
         find();
         fresh = true;
      }
      served++;
      System.arraycopy(cur, 0, out, 0, 4);
      if (Config.DEV_GL_QUERY_CHECK) {
         float[] g = new float[4];
         GL11.glGetFloatv(GL11.GL_VIEWPORT, g);
         checks++;
         if (!java.util.Arrays.equals(g, cur) && wrong++ < 20) {
            Log.info("gl query: viewport kept " + java.util.Arrays.toString(cur) + " driver " + java.util.Arrays.toString(g) + " after " + TextureDraw.Type.values()[type] + " " + a + "," + b
                  + "," + c + "," + d);
         }
      }
   }

   private static void find() {
      if (RenderScale.active()) {
         asked++;
         GL11.glGetFloatv(GL11.GL_VIEWPORT, cur);
         return;
      }
      int fbo = zombie.core.textures.TextureFBO.lastID, fi = Float.floatToRawIntBits(f), w = zombie.core.Core.getInstance().getScreenWidth(), h = zombie.core.Core.getInstance().getScreenHeight();
      for (int i = 0; i < SLOTS; i++) {
         int[] k = keys[i];
         if (k != null && k[0] == type && k[1] == a && k[2] == b && k[3] == c && k[4] == d && k[5] == fi && k[6] == fbo && k[7] == w && k[8] == h) {
            if (++age[i] > REASK) {
               ask(i);
            }
            System.arraycopy(values[i], 0, cur, 0, 4);
            return;
         }
      }
      int i = next;
      next = (next + 1) % SLOTS;
      keys[i] = new int[] {type, a, b, c, d, fi, fbo, w, h};
      ask(i);
      System.arraycopy(values[i], 0, cur, 0, 4);
   }

   private static void ask(int i) {
      asked++;
      age[i] = 0;
      GL11.glGetFloatv(GL11.GL_VIEWPORT, values[i]);
   }

   private static int fboLast, fboValue = -1, fboAge;

   /** Render thread, once a frame in the world pass: the framebuffer bound for drawing (ShadowAtlas.worldFbo's rule: asked again when the game binds another, and every REASK frames). */
   static int worldFbo() {
      if (!ON || off) {
         return GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
      }
      int last = zombie.core.textures.TextureFBO.lastID;
      if (fboValue < 0 || last != fboLast || ++fboAge > REASK) {
         asked++;
         fboValue = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
         fboLast = last;
         fboAge = 0;
      } else if (Config.DEV_GL_QUERY_CHECK) {
         checks++;
         int g = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
         if (g != fboValue && wrong++ < 20) {
            Log.info("gl query: framebuffer kept " + fboValue + " driver " + g + " (TextureFBO.lastID " + last + ")");
         }
      }
      return fboValue;
   }

   // ---- dev: the memo off and on within one run
   private static final int PERIOD = Config.DEV_GL_QUERY_ALTERNATE;
   private static boolean off;
   private static int skip;
   private static final long[] sum = new long[2], n = new long[2];

   /** Render thread, RingStats.end: the frame's time in the world list. */
   static void frame(long ns) {
      if (PERIOD > 0) {
         if (skip > 0) {
            skip--;
         } else {
            sum[off ? 0 : 1] += ns;
            n[off ? 0 : 1]++;
         }
         long k = System.currentTimeMillis() / PERIOD & 3L; // ABBA
         boolean o = k == 0L || k == 3L;
         if (o != off) {
            off = o;
            fresh = false;
            fboValue = -1;
            skip = 2;
         }
      }
      long now = System.nanoTime();
      if (now - lastLog > 5_000_000_000L) {
         lastLog = now;
         if (served + asked > 0) {
            Log.info(String.format(java.util.Locale.ROOT, "gl query: served %d asked %d checks %d wrong %d%s", served, asked, checks, wrong, PERIOD > 0 && n[0] > 0 && n[1] > 0
                  ? String.format(java.util.Locale.ROOT, " | world list ms/frame off %.4f (%d) on %.4f (%d)", sum[0] / 1e6 / n[0], n[0], sum[1] / 1e6 / n[1], n[1]) : ""));
         }
         served = asked = 0L;
         sum[0] = sum[1] = n[0] = n[1] = 0L;
      }
   }
}
