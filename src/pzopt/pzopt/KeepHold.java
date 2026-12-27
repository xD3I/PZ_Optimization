package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL45;

/**
 * {@code keepHold} (2026-12-27, with {@code keepEffects}): the last step of the kept picture, which moves the plants, the clouds and the haze over the whole screen
 * ({@link KeepFx#resolve}), runs 120 times a second into a picture of its own; the frames between show that, moved by the camera's whole pixels. The strip the camera
 * uncovered and every rectangle where a texture changed since then are worked out anew in each of them, so nothing that is built, opened or lit is late. Render thread only.
 */
final class KeepHold {
   private static final long HOLD_NS = 1_000_000_000L / Config.DEV_KEEP_HOLD_HZ;
   private static final int REACH = 128, MAX = 32, EDGE = 8; // EDGE: how far beside a changed texture its plants may lean

   private KeepHold() {
   }

   private static int color, depth, fbo, program, uAt, uSize, uBack, vao, w, h;
   private static boolean broken, valid, on;
   private static int x0, y0; // the scroll the picture was made at
   private static float back0, zoom0, share;
   private static long madeNs, madeFrames, shownFrames, directFrames;
   private static int shown; // frames since then
   private static final int[] list = new int[(MAX + 4) * 4], now = new int[(MAX + 4) * 4]; // changed since then, in the picture's pixels; this frame's, in the window's
   private static int listN;
   private static long area;

   /** In place of KeepFx.resolve; {@code changed}: this frame's redrawn rectangles (window pixels), {@code full}: all of it was. The target is the world buffer {@code target}. */
   static void resolve(int c, int d, int scrollX, int scrollY, float back, float zoom, boolean full, int[] changed, int n, int target, int width, int height) {
      if (!Config.KEEP_HOLD || broken) {
         KeepFx.resolve(c, d, scrollX, scrollY, back, zoom, null, 0);
         return;
      }
      long t = System.nanoTime();
      int dx = near(scrollX - x0, width), dy = near(scrollY - y0, height);
      for (int i = 0; i < n && !full; i++) {
         if (listN >= MAX) {
            full = true;
            break;
         }
         int o = listN++ * 4, r = i * 4;
         list[o] = changed[r] + dx - EDGE;
         list[o + 1] = changed[r + 1] + dy - EDGE;
         list[o + 2] = changed[r + 2] + dx + EDGE;
         list[o + 3] = changed[r + 3] + dy + EDGE;
         area += (long)(list[o + 2] - list[o]) * (list[o + 3] - list[o + 1]);
      }
      if (full || width != w || height != h || zoom != zoom0 || t - madeNs >= HOLD_NS || Math.abs(dx) > REACH || Math.abs(dy) > REACH || area > (long)width * height * 3 / 10) {
         // is it worth it? (how many frames one such picture would be shown, whether it is used or not)
         share += (shown - share) * 0.1F;
         on = share >= (on ? 2F : 2.5F);
         shown = 0;
         listN = 0;
         area = 0L;
         x0 = scrollX;
         y0 = scrollY;
         back0 = back;
         zoom0 = zoom;
         madeNs = t;
         dx = dy = 0;
         valid = false;
         if (on && (width != w || height != h || color == 0) && !make(width, height)) {
            KeepFx.resolve(c, d, scrollX, scrollY, back, zoom, null, 0);
            return;
         }
         w = width;
         h = height;
      }
      shown++;
      if (!on) {
         valid = false;
         directFrames++;
         KeepFx.resolve(c, d, scrollX, scrollY, back, zoom, null, 0);
         return;
      }
      boolean fresh = !valid;
      if (fresh) {
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         KeepFx.resolve(c, d, scrollX, scrollY, back, zoom, null, 0);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
         valid = true;
         madeFrames++;
      }
      GL20.glUseProgram(program);
      GL20.glUniform2i(uAt, dx, dy);
      GL20.glUniform2i(uSize, w, h);
      GL20.glUniform1f(uBack, back0 - back);
      GL33.glBindSampler(0, 0);
      GL33.glBindSampler(1, 0);
      GL45.glBindTextureUnit(0, color);
      GL45.glBindTextureUnit(1, depth);
      GL30.glBindVertexArray(vao);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL30.glBindVertexArray(0);
      GL45.glBindTextureUnit(1, 0);
      GL45.glBindTextureUnit(0, 0);
      shownFrames++;
      if (!fresh) {
         int k = 0;
         if (dx != 0) {
            k = clip(k, dx > 0 ? w - dx - EDGE : 0, 0, dx > 0 ? w : -dx + EDGE, h);
         }
         if (dy != 0) {
            k = clip(k, 0, dy > 0 ? h - dy - EDGE : 0, w, dy > 0 ? h : -dy + EDGE);
         }
         for (int i = 0; i < listN; i++) {
            k = clip(k, list[i * 4] - dx, list[i * 4 + 1] - dy, list[i * 4 + 2] - dx, list[i * 4 + 3] - dy);
         }
         if (k > 0) {
            KeepFx.resolve(c, d, scrollX, scrollY, back, zoom, now, k);
         }
      }
      if (shownFrames % 5000 == 0) {
         Log.info("keepHold: made " + madeFrames + ", shown " + shownFrames + ", without it " + directFrames + ", frames each " + Math.round(share * 10F) / 10F);
      }
   }

   private static int clip(int k, int ax, int ay, int bx, int by) {
      ax = Math.max(0, ax);
      ay = Math.max(0, ay);
      bx = Math.min(w, bx);
      by = Math.min(h, by);
      if (bx <= ax || by <= ay) {
         return k;
      }
      now[k * 4] = ax;
      now[k * 4 + 1] = ay;
      now[k * 4 + 2] = bx;
      now[k * 4 + 3] = by;
      return k + 1;
   }

   /** A difference of two scrolls, which run round at {@code size}: the short way. */
   static int near(int v, int size) {
      v = Math.floorMod(v, size);
      return v > size / 2 ? v - size : v;
   }

   static final String FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D C;",
      "uniform sampler2D D;",
      "uniform ivec2 at;",
      "uniform ivec2 size;",
      "uniform float back;",
      "layout(location = 0) out vec4 colour;",
      "void main() {",
      "  ivec2 p = clamp(ivec2(gl_FragCoord.xy) + at, ivec2(0), size - 1);", // (what the camera uncovered is drawn right after)
      "  float d = texelFetch(D, p, 0).r;",
      "  colour = texelFetch(C, p, 0);",
      "  gl_FragDepth = d >= 1.0 ? 1.0 : d + back;",
      "}",
      "");

   private static boolean make(int width, int height) {
      if (CoreGl.active || !org.lwjgl.opengl.GL.getCapabilities().OpenGL45) { // (keepEffects asks for more, so this should not happen)
         broken = true;
         Log.info("keepHold: needs OpenGL 4.5, off");
         return false;
      }
      if (program == 0) {
         program = Shaders.program("keepHold", KeepPicture.COPY_VERT, FRAG);
         if (program == 0) {
            broken = true;
            return false;
         }
         uAt = GL20.glGetUniformLocation(program, "at");
         uSize = GL20.glGetUniformLocation(program, "size");
         uBack = GL20.glGetUniformLocation(program, "back");
         GL45.glProgramUniform1i(program, GL20.glGetUniformLocation(program, "C"), 0);
         GL45.glProgramUniform1i(program, GL20.glGetUniformLocation(program, "D"), 1);
         vao = GL45.glCreateVertexArrays();
      }
      if (color != 0) {
         GL30.glDeleteFramebuffers(fbo);
         GL11.glDeleteTextures(color);
         GL11.glDeleteTextures(depth);
      }
      color = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
      GL45.glTextureStorage2D(color, 1, GL11.GL_RGBA8, width, height);
      depth = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
      GL45.glTextureStorage2D(depth, 1, GL30.GL_DEPTH_COMPONENT32F, width, height);
      for (int t : new int[] {color, depth}) {
         GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      }
      fbo = GL45.glCreateFramebuffers();
      GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT0, color, 0);
      GL45.glNamedFramebufferTexture(fbo, GL30.GL_DEPTH_ATTACHMENT, depth, 0);
      if (GL45.glCheckNamedFramebufferStatus(fbo, GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
         broken = true;
         Log.warn("keepHold: no framebuffer, off");
         return false;
      }
      Log.info("keepHold: " + width + " x " + height);
      return true;
   }
}
