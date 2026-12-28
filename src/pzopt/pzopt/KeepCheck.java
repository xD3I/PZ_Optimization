package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import zombie.core.textures.Texture;

/**
 * Dev rig ({@code devKeepCheck=N}): the same composite batch drawn the usual way into a buffer of its own and compared on the GPU with the
 * world buffer the kept picture was just copied into, colour and depth, every N frames. The counts are read back at the next check.
 */
final class KeepCheck {
   private KeepCheck() {
   }

   private static final int TILE = 64, HEAD = 16;
   private static int fbo, color, depth, program, buf, w, h, checks, bad, worst, logged;
   private static boolean open;
   private static final long[] sum = new long[HEAD];
   private static int maxColor;
   private static int[] data;

   private static final String COMP = String.join("\n",
      "#version 460",
      "layout(local_size_x = 8, local_size_y = 8) in;",
      "layout(binding = 0) uniform sampler2D wc;",
      "layout(binding = 1) uniform sampler2D wd;",
      "layout(binding = 2) uniform sampler2D rc;",
      "layout(binding = 3) uniform sampler2D rd;",
      "layout(std430, binding = 7) buffer Out { uint n[16]; uint tile[]; };",
      "uniform ivec2 size;",
      "void main() {",
      "  ivec2 p = ivec2(gl_GlobalInvocationID.xy);",
      "  if (any(greaterThanEqual(p, size))) return;",
      "  vec4 a = abs(texelFetch(wc, p, 0) - texelFetch(rc, p, 0)) * 255.0;",
      "  uint c = uint(max(max(a.r, a.g), max(a.b, a.a)) + 0.5);",
      "  float z0 = texelFetch(wd, p, 0).r, z1 = texelFetch(rd, p, 0).r, z = abs(z0 - z1);",
      "  if (c > 0u) { atomicAdd(n[0], 1u); atomicMax(n[7], c); }",
      "  if (c > 1u) atomicAdd(n[1], 1u);",
      "  if (c > 2u) atomicAdd(n[2], 1u);",
      "  if (c > 8u) atomicAdd(n[3], 1u);",
      "  if (z > 3e-7) atomicAdd(n[4], 1u);", // five steps of 24 bits
      "  if (z > 1.6e-5) atomicAdd(n[5], 1u);", // a step of the chunk textures' 16-bit depth, a hundredth of a square
      "  if (z > 1.5e-3) atomicAdd(n[6], 1u);", // a square
      "  if (c > 2u || z > 1.6e-5) atomicAdd(tile[(p.y / 64) * ((size.x + 63) / 64) + p.x / 64], 1u);",
      "}",
      "");

   static void run(GlModern.Batch b, int target, int sw, int sh) {
      int tw = (sw + TILE - 1) / TILE, th = (sh + TILE - 1) / TILE;
      if (program == 0) {
         int cs = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
         GL20.glShaderSource(cs, COMP);
         GL20.glCompileShader(cs);
         program = GL20.glCreateProgram();
         GL20.glAttachShader(program, cs);
         GL20.glLinkProgram(program);
         if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("keepCheck: " + GL20.glGetShaderInfoLog(cs) + GL20.glGetProgramInfoLog(program));
         }
      }
      if (w != sw || h != sh) {
         w = sw;
         h = sh;
         color = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(color, 1, GL11.GL_RGBA8, w, h);
         depth = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(depth, 1, GL30.GL_DEPTH24_STENCIL8, w, h);
         fbo = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT0, color, 0);
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_DEPTH_STENCIL_ATTACHMENT, depth, 0);
         buf = GL45.glCreateBuffers();
         data = new int[HEAD + tw * th];
         GL45.glNamedBufferStorage(buf, data.length * 4L, GL44_DYNAMIC);
         open = false;
      }
      if (open) {
         GL45.glGetNamedBufferSubData(buf, 0L, data);
         checks++;
         for (int i = 0; i < 7; i++) {
            sum[i] += data[i];
         }
         maxColor = Math.max(maxColor, data[7]);
         int top = 0, topAt = 0;
         for (int i = 0; i < data.length - HEAD; i++) {
            if (data[HEAD + i] > top) {
               top = data[HEAD + i];
               topAt = i;
            }
         }
         worst = Math.max(worst, top);
         if (top > 64) { // more than scattered pixels in one 64 x 64 tile
            bad++;
            look = !b.fx && looked++ < 6; // (KeepDraw knows the plain composite only)
            if (logged++ < 40) {
               int across = (w + TILE - 1) / TILE, tiles = 0;
               for (int i = 0; i < data.length - HEAD; i++) {
                  tiles += data[HEAD + i] > 64 ? 1 : 0;
               }
               Log.info("keepCheck: a patch: " + tiles + " tiles, most (" + top + " px) at window " + topAt % across * TILE + "," + topAt / across * TILE + "; whole picture: colour >1 " + data[1] + ", >2 " + data[2]
                  + ", >8 " + data[3] + "; depth > a 16-bit step " + data[5] + ", > a square " + data[6] + " px; zoom " + b.zoom);
               if (Config.DEV_KEEP_DUMP < 0 && dumps < -Config.DEV_KEEP_DUMP) { // the pair the patch was found in
                  dumps++;
                  runs++;
                  dump(copy, "kept");
                  dump(color, "full");
               }
            }
         }
         if (checks % 50 == 0) {
            double px = (double)w * h * 50 / 100;
            Log.info(String.format(java.util.Locale.ROOT, "keepCheck: 50 frames compared, %d with a patch, worst tile %d px of 4096; %% of the pixels: colour differs %.4f, >1 %.5f, >2 %.5f, >8 %.5f, largest %d; depth >5 steps of 24 bits %.5f, > a 16-bit step %.5f, > a square %.5f",
               bad, worst, sum[0] / px, sum[1] / px, sum[2] / px, sum[3] / px, maxColor, sum[4] / px, sum[5] / px, sum[6] / px));
            java.util.Arrays.fill(sum, 0L);
            bad = maxColor = worst = 0;
         }
      }
      GL45.glClearNamedBufferData(buf, GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (java.nio.ByteBuffer)null);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GlModern.restoreState();
      GL11.glDepthMask(true);
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, KeepPicture.clear);
      GL30.glClearBufferfi(GL30.GL_DEPTH_STENCIL, 0, 1F, 0);
      if (b.fx) {
         KeepFx.full(b); // keepEffects: the enhancements' chunk programs, everything in them
      } else {
         GlModern.drawBatch(b);
      }
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      GL20.glUseProgram(program);
      GL41.glProgramUniform2i(program, GL20.glGetUniformLocation(program, "size"), w, h);
      int[] t = {((Texture)zombie.core.Core.getInstance().getOffscreenBuffer().getTexture()).getID(), FogPass.sceneDepthTexture(target), color, depth};
      for (int i = 0; i < 4; i++) {
         GL33.glBindSampler(i, 0);
         GL45.glBindTextureUnit(i, t[i]);
      }
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, buf);
      GL43.glDispatchCompute((w + 7) / 8, (h + 7) / 8, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
      for (int i = 0; i < 4; i++) {
         GL45.glBindTextureUnit(i, 0);
      }
      if (Config.DEV_KEEP_DUMP > 0 && ++runs % Config.DEV_KEEP_DUMP == 0 && dumps < 12) {
         dumps++;
         dump(t[0], "kept");
         dump(color, "full");
         Log.info("keepCheck: wrote pictures " + runs + ", " + w + "x" + h + ", zoom " + b.zoom);
      }
      if (!Config.DEV_KEEP_FILM.isEmpty()) {
         KeepFilm.film(t[0], color, b.zoom);
      }
      if (Config.DEV_KEEP_DUMP < 0) { // the picture of this check, kept until its counts are read
         if (copy == 0) {
            copy = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
            GL45.glTextureStorage2D(copy, 1, GL11.GL_RGBA8, w, h);
         }
         GL43.glCopyImageSubData(t[0], GL11.GL_TEXTURE_2D, 0, 0, 0, 0, copy, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, w, h, 1);
      }
      open = true;
      if (look) { // the frame before had a patch: this one read back, with every texture at one of the pixels (KeepDraw.explain)
         look = false;
         KeepDraw.check(b, target, w, h);
      }
   }

   private static int runs, dumps, copy;

   private static void dump(int tex, String name) {
      java.nio.ByteBuffer m = org.lwjgl.system.MemoryUtil.memAlloc(w * h * 4);
      try {
         GL45.glGetTextureSubImage(tex, 0, 0, 0, 0, w, h, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, m); // (the world buffer is larger than the screen)
         java.io.File d = FrameCapture.dir();
         d.mkdirs();
         try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(d, "keep-" + runs + "-" + name + ".rgba"))) {
            o.getChannel().write(m);
         }
      } catch (java.io.IOException e) {
         Log.warn("keepCheck: " + e);
      } finally {
         org.lwjgl.system.MemoryUtil.memFree(m);
      }
   }

   private static boolean look;
   private static int looked;

   private static final int GL44_DYNAMIC = org.lwjgl.opengl.GL44.GL_DYNAMIC_STORAGE_BIT;
}
