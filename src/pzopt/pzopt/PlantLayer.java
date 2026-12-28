package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL45;
import zombie.core.textures.TextureFBO;

/**
 * {@code plantLayer} (2026-12-27, with {@code plantHold}): the solid 3D trees and plants of a walk are drawn once into a picture of their own, a little larger than the
 * screen; the frames that show the same walk again put that picture into the world, moved by the camera's whole pixels, with the plants' own depth. What is
 * see-through (the round near the player, fading trees) and the falling drops are still drawn every frame. Render thread only.
 */
final class PlantLayer {
   static final int MARGIN = 96; // window pixels beyond each edge

   private PlantLayer() {
   }

   private static int color, depth, fbo, program, uAt, uShift, vao, w, h;
   private static boolean broken;
   private static long serial = -1L; // the walk the picture holds
   private static float offX0, offY0, d00;
   private static int atX, atY; // this frame's shift
   private static final int[] VIEW = new int[4];

   // is it worth it? How many frames show one walk, whichever way they are drawn.
   private static long seen = -1L;
   private static float seenX, seenY, share;
   private static int shown;
   private static boolean on;
   private static long draws, shows, direct;

   /**
    * May the picture be used for this frame? True: {@link #stale} says whether it has to be drawn first.
    * @param align how far from a whole pixel the camera may stand from where the picture was drawn
    */
   static boolean use(long walk, float offX, float offY, float zoom, float screenW, float screenH) {
      if (broken || !Config.PLANT_LAYER || !Config.PLANT_HOLD || !Overrides.enabled() || CoreGl.legacyMac() || CoreGl.active || zoom <= 0F || screenW != (int)screenW || screenH != (int)screenH || RenderScale.active()) {
         return false;
      }
      if (walk != seen) {
         share += (shown - share) * 0.1F;
         on = share >= (on ? 2F : 2.5F);
         shown = 0;
         seen = walk;
         seenX = offX;
         seenY = offY;
      }
      boolean aligned = shift(offX - seenX, offY - seenY, zoom);
      if (aligned) {
         shown++;
      }
      if (!on || !aligned) {
         direct++;
         return false;
      }
      return w == (int)screenW && h == (int)screenH || make((int)screenW, (int)screenH);
   }

   private static boolean shift(float dx, float dy, float zoom) {
      float x = dx / zoom, y = -dy / zoom;
      atX = Math.round(x);
      atY = Math.round(y);
      return Math.abs(x - atX) < 0.02F && Math.abs(y - atY) < 0.02F && Math.abs(atX) <= MARGIN && Math.abs(atY) <= MARGIN;
   }

   /** Does the picture hold another walk, or one drawn from too far away? */
   static boolean stale(long walk, float offX, float offY, float zoom) {
      return walk != serial || !shift(offX - offX0, offY - offY0, zoom);
   }

   /** The picture is the target, empty; the plants are drawn with a view of {@link #width} x {@link #height}. */
   static void begin(long walk, float offX, float offY, float d0) {
      serial = walk;
      offX0 = offX;
      offY0 = offY;
      d00 = d0;
      atX = atY = 0;
      draws++;
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glColorMask(true, true, true, true);
      GL11.glDepthMask(true);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GL11.glViewport(0, 0, width(), height());
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, NOTHING);
      GL30.glClearBufferfv(GL11.GL_DEPTH, 0, FAR);
   }

   private static final float[] NOTHING = {0F, 0F, 0F, 0F}, FAR = {1F};

   static void end() {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, TextureFBO.lastID);
      GL11.glViewport(0, 0, w, h);
   }

   static int width() {
      return w + 2 * MARGIN;
   }

   static int height() {
      return h + 2 * MARGIN;
   }

   /** The picture into the world, behind what stands before it. {@code d0}: the depth of the walk's origin in this frame. */
   static void show(float d0) {
      shows++;
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL11.glDepthMask(true);
      GL11.glColorMask(true, true, true, true);
      GL20.glUseProgram(program);
      GL20.glUniform2i(uAt, atX + MARGIN, atY + MARGIN);
      GL20.glUniform1f(uShift, d0 - d00);
      GL33.glBindSampler(0, 0);
      GL33.glBindSampler(1, 0);
      GL45.glBindTextureUnit(0, color);
      GL45.glBindTextureUnit(1, depth);
      GL30.glBindVertexArray(vao);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL30.glBindVertexArray(0);
      GL45.glBindTextureUnit(0, 0);
      GL45.glBindTextureUnit(1, 0);
      if (shows % 5000 == 0) {
         Log.info("plantLayer: drawn " + draws + ", shown " + shows + ", plants drawn directly " + direct + ", frames a walk " + Math.round(share * 10F) / 10F);
      }
   }

   static final String FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D C;",
      "uniform sampler2D D;",
      "uniform ivec2 at;",
      "uniform float shift;",
      "layout(location = 0) out vec4 colour;",
      "void main() {",
      "  ivec2 p = ivec2(gl_FragCoord.xy) + at;",
      "  float d = texelFetch(D, p, 0).r;",
      "  if (d >= 1.0) discard;",
      "  colour = texelFetch(C, p, 0);",
      "  gl_FragDepth = d + shift;",
      "}",
      "");

   private static boolean make(int sw, int sh) {
      if (program == 0) {
         if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL45) {
            broken = true;
            Log.info("plantLayer: needs OpenGL 4.5, off");
            return false;
         }
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, VIEW);
         if (VIEW[0] != 0 || VIEW[1] != 0 || VIEW[2] != sw || VIEW[3] != sh) {
            broken = true; // a view this was not written for
            Log.info("plantLayer: the view is " + VIEW[2] + " x " + VIEW[3] + " at " + VIEW[0] + ", " + VIEW[1] + ", not " + sw + " x " + sh + "; off");
            return false;
         }
         program = Shaders.program("plantLayer", KeepPicture.COPY_VERT, FRAG);
         if (program == 0) {
            broken = true;
            return false;
         }
         uAt = GL20.glGetUniformLocation(program, "at");
         uShift = GL20.glGetUniformLocation(program, "shift");
         GL45.glProgramUniform1i(program, GL20.glGetUniformLocation(program, "C"), 0);
         GL45.glProgramUniform1i(program, GL20.glGetUniformLocation(program, "D"), 1);
         vao = GL45.glCreateVertexArrays();
      }
      if (color != 0) {
         GL30.glDeleteFramebuffers(fbo);
         GL11.glDeleteTextures(color);
         GL11.glDeleteTextures(depth);
      }
      w = sw;
      h = sh;
      serial = -1L;
      color = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
      GL45.glTextureStorage2D(color, 1, GL11.GL_RGBA8, width(), height());
      depth = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
      GL45.glTextureStorage2D(depth, 1, GL30.GL_DEPTH_COMPONENT32F, width(), height());
      for (int t : new int[] {color, depth}) {
         GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      }
      fbo = GL45.glCreateFramebuffers();
      GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT0, color, 0);
      GL45.glNamedFramebufferTexture(fbo, GL30.GL_DEPTH_ATTACHMENT, depth, 0);
      if (GL45.glCheckNamedFramebufferStatus(fbo, GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
         broken = true;
         Log.warn("plantLayer: no framebuffer, off");
         return false;
      }
      Log.info("plantLayer: " + width() + " x " + height());
      return true;
   }

   // ------------------------------------------------------------------------------------------------ dev: is the moved picture the drawn one?

   private static int c2, d2, f2;
   private static java.nio.ByteBuffer a, b;

   /** Is it this frame's turn (devPlantLayerCheck)? Then the plants are drawn a second time between {@link #checkBegin} and {@link #checkEnd}. */
   static boolean checkNow() {
      return Config.DEV_PLANT_LAYER_CHECK > 0 && shows % Config.DEV_PLANT_LAYER_CHECK == 0 && shows > 0 && (atX != 0 || atY != 0 || shows % (2L * Config.DEV_PLANT_LAYER_CHECK) == 0);
   }

   static void checkBegin() {
      if (f2 == 0) {
         c2 = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(c2, 1, GL11.GL_RGBA8, width(), height());
         d2 = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(d2, 1, GL30.GL_DEPTH_COMPONENT32F, width(), height());
         f2 = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferTexture(f2, GL30.GL_COLOR_ATTACHMENT0, c2, 0);
         GL45.glNamedFramebufferTexture(f2, GL30.GL_DEPTH_ATTACHMENT, d2, 0);
         a = org.lwjgl.system.MemoryUtil.memAlloc(width() * height() * 4);
         b = org.lwjgl.system.MemoryUtil.memAlloc(width() * height() * 4);
      }
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glColorMask(true, true, true, true);
      GL11.glDepthMask(true);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, f2);
      GL11.glViewport(0, 0, width(), height());
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, NOTHING);
      GL30.glClearBufferfv(GL11.GL_DEPTH, 0, FAR);
   }

   static void checkEnd(float d0) {
      end();
      int bytes = width() * height() * 4, far = 0, any = 0, plant = 0, cover = 0, off = 0, max = 0;
      GL45.glGetTextureImage(color, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes, org.lwjgl.system.MemoryUtil.memAddress(a));
      GL45.glGetTextureImage(c2, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, bytes, org.lwjgl.system.MemoryUtil.memAddress(b));
      for (int y = MARGIN; y < h + MARGIN; y++) {
         for (int x = MARGIN; x < w + MARGIN; x++) {
            int p = a.getInt(((y + atY) * width() + x + atX) * 4), q = b.getInt((y * width() + x) * 4);
            if (q != 0 || p != 0) {
               plant++;
               if (p != q) {
                  if (p == 0 || q == 0) {
                     cover++;
                  }
                  int m = 0;
                  for (int k = 0; k < 24; k += 8) {
                     m = Math.max(m, Math.abs((p >> k & 255) - (q >> k & 255)));
                  }
                  any++;
                  far += m > 8 ? 1 : 0;
                  max = Math.max(max, m);
               }
            }
         }
      }
      float worst = 0F;
      GL45.glGetTextureImage(depth, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, bytes, org.lwjgl.system.MemoryUtil.memAddress(a));
      GL45.glGetTextureImage(d2, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, bytes, org.lwjgl.system.MemoryUtil.memAddress(b));
      a.order(java.nio.ByteOrder.nativeOrder());
      b.order(java.nio.ByteOrder.nativeOrder());
      for (int y = MARGIN; y < h + MARGIN; y++) {
         for (int x = MARGIN; x < w + MARGIN; x++) {
            float p = a.getFloat(((y + atY) * width() + x + atX) * 4), q = b.getFloat((y * width() + x) * 4);
            if (p < 1F && q < 1F) {
               float e = Math.abs(p + d0 - d00 - q);
               worst = Math.max(worst, e);
               off += e > 1.5E-5F ? 1 : 0;
            }
         }
      }
      a.order(java.nio.ByteOrder.BIG_ENDIAN);
      b.order(java.nio.ByteOrder.BIG_ENDIAN);
      Log.info("plantLayer check: moved by " + atX + ", " + atY + "; " + plant + " plant pixels, " + any + " differ, " + cover + " in coverage, " + far + " by more than 8 of 255, largest " + max + "; depth: " + off
         + " more than a 16-bit step, largest " + worst);
   }
}
