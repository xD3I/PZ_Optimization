package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;

/**
 * What {@link KeepPicture} draws, in GL 3.3 for every machine (2026-12-27): one draw a chunk texture and piece, the piece's viewport and scissor
 * set around it, and the copy. macOS has 4.1 core (no storage buffers, multi-bind, direct state access, nor a viewport index from the vertex
 * shader); NVIDIA before Maxwell 2 has a 4.6 driver without that index.
 *
 * <p>It also draws the whole composite this way ({@link #drawBatch}) in the frames that cannot use the kept picture, where compositeMdi's
 * multi-draw does not exist (macOS).
 */
final class KeepDraw {
   private KeepDraw() {
   }

   private static int program, copyProgram, uMvp, uRec, uDepth, uCopy, uBack, vao;
   private static final int[] samplers = new int[4];
   static volatile boolean broken; // render thread: its programs do not work; the game's own composite stays
   private static final float[] M16 = new float[16], rec = new float[8], one = {1F};

   static final String VERT = String.join("\n",
      "#version 330",
      "uniform mat4 ModelViewProjection;",
      "uniform vec4 rec[2];", // rectangle, texture coordinates
      "out vec2 texCoord;",
      "void main() {",
      "  int c = gl_VertexID == 3 ? 0 : (gl_VertexID == 4 ? 2 : (gl_VertexID == 5 ? 3 : gl_VertexID));", // the composite's two triangles
      "  bool left = c == 0 || c == 3;",
      "  bool top = c < 2;",
      "  texCoord = vec2(left ? rec[1].x : rec[1].z, top ? rec[1].y : rec[1].w);",
      "  gl_Position = ModelViewProjection * vec4(left ? rec[0].x : rec[0].z, top ? rec[0].y : rec[0].w, 0.0, 1.0);",
      "}",
      "");

   static final String FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D DIFFUSE;",
      "uniform sampler2D DEPTH;",
      "uniform vec3 place; // the texture's depth, then what the target makes of it: scale, offset",
      "in vec2 texCoord;",
      "layout(location = 0) out vec4 fragColor;",
      "void main() {",
      "  fragColor = texture(DIFFUSE, texCoord);",
      "  gl_FragDepth = (place.x + texture(DEPTH, texCoord).r) * place.y + place.z;",
      "}",
      "");

   /** The batch's textures, the programs and the samplers exist. */
   static boolean ready(GlModern.Batch b) {
      GlModern.create(b, b.n);
      if (broken || program != 0) {
         return !broken;
      }
      int p = Shaders.program("keepDraw", VERT, FRAG), c = Shaders.program("keepDraw", KeepPicture.COPY_VERT, KeepPicture.COPY_FRAG);
      if (p == 0 || c == 0) {
         broken = true;
         return false;
      }
      uMvp = GL20.glGetUniformLocation(p, "ModelViewProjection");
      uRec = GL20.glGetUniformLocation(p, "rec");
      if (uRec < 0) {
         uRec = GL20.glGetUniformLocation(p, "rec[0]");
      }
      uDepth = GL20.glGetUniformLocation(p, "place");
      GL20.glUseProgram(p);
      GL20.glUniform1i(GL20.glGetUniformLocation(p, "DIFFUSE"), 0);
      GL20.glUniform1i(GL20.glGetUniformLocation(p, "DEPTH"), 1);
      uCopy = GL20.glGetUniformLocation(c, "at");
      uBack = GL20.glGetUniformLocation(c, "back");
      GL20.glUseProgram(c);
      GL20.glUniform1i(GL20.glGetUniformLocation(c, "C"), 0);
      GL20.glUniform1i(GL20.glGetUniformLocation(c, "D"), 1);
      GL20.glUseProgram(0);
      vao = GL30.glGenVertexArrays();
      GL13.glActiveTexture(GL13.GL_TEXTURE0); // the colour's wrap / anisotropy as the chunk textures have them (all are made alike)
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, b.color[0].getID());
      int ws = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S), wt = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T);
      float aniso = org.lwjgl.opengl.GL.getCapabilities().GL_ARB_texture_filter_anisotropic || org.lwjgl.opengl.GL.getCapabilities().GL_EXT_texture_filter_anisotropic
         ? GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, 0x84FE) : 1F;
      Texture.lastTextureID = -1;
      for (int f = 0; f < 4; f++) {
         int s = GL33.glGenSamplers();
         GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MIN_FILTER, (f & 1) != 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST);
         GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MAG_FILTER, (f & 2) != 0 ? GL11.GL_LINEAR : GL11.GL_NEAREST);
         GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_S, ws);
         GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_T, wt);
         if (aniso > 1F) {
            GL33.glSamplerParameterf(s, 0x84FE, aniso);
         }
         samplers[f] = s;
      }
      Log.info("keepPicture: drawing ready (colour wrap 0x" + Integer.toHexString(ws) + "/0x" + Integer.toHexString(wt) + ", anisotropy " + aniso + ")");
      program = p;
      copyProgram = c;
      return true;
   }

   /** A texture of the picture. */
   static int texture(int internal, int format, int type, int w, int h) {
      int t = GL11.glGenTextures();
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, format, type, (java.nio.ByteBuffer)null);
      Texture.lastTextureID = -1;
      return t;
   }

   /** A framebuffer of two textures, bound; the caller binds the world's again. */
   static int framebuffer(int color, int depth, int depthPoint) {
      int f = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, f);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, color, 0);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, depthPoint, GL11.GL_TEXTURE_2D, depth, 0);
      int s = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
      if (s != GL30.GL_FRAMEBUFFER_COMPLETE) {
         throw new IllegalStateException("framebuffer 0x" + Integer.toHexString(s));
      }
      return f;
   }

   private static int boundFilter;

   private static void begin(float[] matrix) {
      GL20.glUseProgram(program);
      GL20.glUniformMatrix4fv(uMvp, false, matrix);
      GL30.glBindVertexArray(vao);
      GL33.glBindSampler(1, 0);
      boundFilter = -1;
   }

   private static void quad(GlModern.Batch b, int i, float back, float scale, float offset) {
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, b.depth[i] == null ? 0 : b.depth[i].getID());
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, b.color[i].getID());
      if (b.filter[i] != boundFilter) {
         boundFilter = b.filter[i];
         GL33.glBindSampler(0, samplers[boundFilter]);
      }
      int o = i * GlModern.REC_FLOATS;
      System.arraycopy(b.recs, o, rec, 0, 8);
      GL20.glUniform4fv(uRec, rec);
      GL20.glUniform3f(uDepth, b.recs[o + 8] + back, scale, offset);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
   }

   private static void end() {
      GL33.glBindSampler(0, 0);
      GL30.glBindVertexArray(0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   /** The pieces of one pass (KeepPicture.piece) cleared and drawn again in the picture, whose framebuffer is bound; the count of quads. */
   static int redraw(GlModern.Batch b, int[] piece, int n, double[] win, float back, int guard, int w, int h, float[] matrix) {
      int quads = 0;
      begin(matrix);
      for (int k = 0; k < n; k++) {
         int p = k * 6;
         GL11.glViewport(piece[p + 4] - guard, piece[p + 5] - guard, w, h);
         GL11.glScissor(piece[p] + piece[p + 4], piece[p + 1] + piece[p + 5], piece[p + 2] - piece[p], piece[p + 3] - piece[p + 1]);
         GL30.glClearBufferfv(GL11.GL_COLOR, 0, KeepPicture.clear);
         GL30.glClearBufferfv(GL11.GL_DEPTH, 0, one);
         for (int i = 0; i < b.n; i++) {
            int o = i * 4;
            if (win[o] < piece[p + 2] && win[o + 2] > piece[p] && win[o + 1] < piece[p + 3] && win[o + 3] > piece[p + 1]) {
               quad(b, i, back, 0.5F, 0.25F);
               quads++;
            }
         }
      }
      end();
      return quads;
   }

   /** The picture into the bound world buffer; the caller has set the depth state. */
   static void copy(int color, int depth, int scrollX, int scrollY, int w, int h, float back) {
      GL20.glUseProgram(copyProgram);
      GL20.glUniform4i(uCopy, scrollX, scrollY, w, h);
      GL20.glUniform1f(uBack, back);
      GL33.glBindSampler(0, 0);
      GL33.glBindSampler(1, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, depth);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, color);
      GL30.glBindVertexArray(vao);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL30.glBindVertexArray(0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   /** The whole composite into the bound world buffer (blend, depth test and viewport are the stream's), as GlModern.drawBatch. */
   static void drawBatch(GlModern.Batch b) {
      if (!ready(b)) {
         return; // this frame's ground is lost; the game thread goes back to the game's composite
      }
      GlModern.matrix();
      GlModern.restoreState();
      begin(GlModern.MVP.get(M16));
      for (int i = 0; i < b.n; i++) {
         quad(b, i, 0F, 1F, 0F);
      }
      end();
      ShaderHelper.forgetCurrentlyBound();
      ShaderHelper.glUseProgramObjectARB(0);
      GlModern.restoreState();
      Texture.lastTextureID = 0;
      SpriteRenderer.ringBuffer.restoreVbos = true;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      SpriteRenderer.ringBuffer.shaderChangedTexture1();
   }

   // ------------------------------------------------------------------------------------------------ dev: devKeepCheck without compute shaders

   private static int explained, samples, cFbo, cW, cH, checks, bad, worst, maxColor, logged;
   private static java.nio.ByteBuffer c0, c1;
   private static java.nio.FloatBuffer z0, z1;
   private static final long[] sum = new long[7];

   /** Each texture alone at one pixel. */
   private static void explain(GlModern.Batch b, int x, int y, int into, int target) {
      Log.info("keepCheck: guard " + KeepPicture.G + ", right box " + java.util.Arrays.toString(KeepPicture.box) + ", scroll " + KeepPicture.scrollX + "," + KeepPicture.scrollY);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, into);
      GlModern.matrix();
      GlModern.restoreState();
      GL11.glDepthMask(true);
      java.nio.ByteBuffer c = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder());
      java.nio.FloatBuffer z = java.nio.ByteBuffer.allocateDirect(4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
      for (int i = 0; i < b.n; i++) {
         if (x + 0.5 > KeepPicture.win[i * 4] && x + 0.5 < KeepPicture.win[i * 4 + 2] && y + 0.5 > KeepPicture.win[i * 4 + 1] && y + 0.5 < KeepPicture.win[i * 4 + 3]) {
            GL30.glClearBufferfv(GL11.GL_COLOR, 0, KeepPicture.clear);
            GL30.glClearBufferfi(GL30.GL_DEPTH_STENCIL, 0, 1F, 0);
            begin(GlModern.MVP.get(M16));
            quad(b, i, 0F, 1F, 0F);
            end();
            GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, c);
            GL11.glReadPixels(x, y, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, z);
            Log.info(String.format(java.util.Locale.ROOT, "keepCheck: at %d,%d texture %d of %d: index %d, %s, depth %.6f (own place %.6f), colour %08x, filter %d, window %.2f %.2f %.2f %.2f", x, y, i, b.n, b.index[i],
               KeepPicture.history(b.index[i]), z.get(0), b.recs[i * GlModern.REC_FLOATS + 8], c.getInt(0), b.filter[i], KeepPicture.win[i * 4], KeepPicture.win[i * 4 + 1], KeepPicture.win[i * 4 + 2],
               KeepPicture.win[i * 4 + 3]));
         }
      }
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
      GlModern.restoreState();
   }

   /** As KeepCheck, read back and compared on the processor (slow frames: a picture check, never a measurement). */
   static void check(GlModern.Batch b, int target, int w, int h) {
      if (cW != w || cH != h) {
         cW = w;
         cH = h;
         int c = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, w, h);
         int d = texture(GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH_STENCIL, GL30.GL_UNSIGNED_INT_24_8, w, h);
         cFbo = framebuffer(c, d, GL30.GL_DEPTH_STENCIL_ATTACHMENT);
         c0 = java.nio.ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder());
         c1 = java.nio.ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder());
         z0 = java.nio.ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
         z1 = java.nio.ByteBuffer.allocateDirect(w * h * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
      }
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, cFbo);
      GlModern.restoreState();
      GL11.glDepthMask(true);
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, KeepPicture.clear);
      GL30.glClearBufferfi(GL30.GL_DEPTH_STENCIL, 0, 1F, 0);
      drawBatch(b);
      GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
      GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, c1);
      GL11.glReadPixels(0, 0, w, h, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, z1);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
      GL11.glReadPixels(0, 0, w, h, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, c0);
      GL11.glReadPixels(0, 0, w, h, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, z0);
      int tw = (w + 63) / 64;
      int[] tile = new int[tw * ((h + 63) / 64)];
      int two = 0, far = 0, steps = 0, sx = -1, sy = 0;
      for (int y = 0; y < h; y++) {
         for (int x = 0; x < w; x++) {
            int i = y * w + x, a = c0.getInt(i * 4), q = c1.getInt(i * 4), c = 0;
            if (a != q) {
               for (int k = 0; k < 32; k += 8) {
                  c = Math.max(c, Math.abs((a >>> k & 255) - (q >>> k & 255)));
               }
               sum[0]++;
               sum[1] += c > 1 ? 1 : 0;
               sum[2] += c > 2 ? 1 : 0;
               sum[3] += c > 8 ? 1 : 0;
               maxColor = Math.max(maxColor, c);
            }
            float z = Math.abs(z0.get(i) - z1.get(i));
            if (z > 1.5e-3F && far++ % 97 == 0 && samples < 60) { // what kind of pixel it is
               samples++;
               sx = x;
               sy = y;
               Log.info(String.format(java.util.Locale.ROOT, "keepCheck: check %d, window %d,%d: depth kept %.6f, in full %.6f, colour %08x / %08x, texel %d,%d", checks, x, y, z0.get(i), z1.get(i), a, q,
                  Math.floorMod(x + KeepPicture.scrollX, KeepPicture.PW), Math.floorMod(y + KeepPicture.scrollY, KeepPicture.PH)));
            }
            sum[4] += z > 3e-7F ? 1 : 0;
            sum[5] += z > 1.6e-5F ? 1 : 0;
            sum[6] += z > 1.5e-3F ? 1 : 0;
            if (c > 2 || z > 1.6e-5F) {
               tile[y / 64 * tw + x / 64]++;
               two += c > 2 ? 1 : 0;
               steps += z > 1.6e-5F ? 1 : 0;
            }
         }
      }
      if (sx >= 0 && explained++ < 8) {
         explain(b, sx, sy, cFbo, target);
      }
      if (explained == 30) { // a mismatch in the same place for 30 checks: does it outlive a picture drawn whole?
         KeepPicture.again();
         Log.info("keepCheck: the picture is drawn whole");
         explained = -30;
      }
      checks++;
      int top = 0, at = 0, tiles = 0;
      for (int i = 0; i < tile.length; i++) {
         tiles += tile[i] > 64 ? 1 : 0;
         if (tile[i] > top) {
            top = tile[i];
            at = i;
         }
      }
      worst = Math.max(worst, top);
      if (top > 64) {
         bad++;
         if (logged++ < 40) {
            Log.info("keepCheck: a patch: " + tiles + " tiles, most (" + top + " px) at window " + at % tw * 64 + "," + at / tw * 64 + "; colour >2 " + two + " px, depth > a 16-bit step " + steps + " px; zoom " + b.zoom);
         }
      }
      if (checks % 25 == 0) {
         double px = (double)w * h * 25 / 100;
         Log.info(String.format(java.util.Locale.ROOT, "keepCheck: 25 frames compared, %d with a patch, worst tile %d px of 4096; %% of the pixels: colour differs %.4f, >1 %.5f, >2 %.5f, >8 %.5f, largest %d; depth >5 steps of 24 bits %.5f, > a 16-bit step %.5f, > a square %.5f",
            bad, worst, sum[0] / px, sum[1] / px, sum[2] / px, sum[3] / px, maxColor, sum[4] / px, sum[5] / px, sum[6] / px));
         java.util.Arrays.fill(sum, 0L);
         bad = maxColor = worst = 0;
      }
   }
}
