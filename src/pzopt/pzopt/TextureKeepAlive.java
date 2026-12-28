package pzopt;

import java.util.BitSet;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;

/**
 * textureKeepAlive (2026-12-28, on by default, period textureKeepAliveSec): NVIDIA's driver (620.85.02, Linux) moves textures nobody used for minutes out of graphics
 * memory, all of them in one frame, 600 s and again 900 s after the start: 1.2 GB / 428 ms on the render thread with the mod off,
 * 2.3 GB / 680-830 ms with it. AMD (Mesa) does not. While this is on, every texture of the game is read once per period: one
 * compute dispatch reads a texel of eight textures, spread evenly over the period, so none of them counts as unused.
 *
 * <p>A round is skipped while less than {@link #MIN_FREE_KB} of graphics memory is free: there the driver's moving out is wanted.
 * State touched: the program (put back from ShaderHelper's record), texture units 100-107 and shader storage slot 15 (nobody else's).
 * Render thread only.
 */
public final class TextureKeepAlive {
   private static final int UNIT = 100, SLOT = 15, BATCH = 8, MIN_FREE_KB = 1_500_000;
   private static final int GPU_MEMORY_AVAILABLE_NVX = 0x9049;
   public static final boolean ON = Config.TEXTURE_KEEP_ALIVE && Overrides.enabled();
   private static final BitSet live = new BitSet(16384);
   private static int state; // 0 not tried, 1 ready, -1 off
   private static int program, buffer, sampler, cursor, batches, touched;
   private static long nextNs, gapNs, roundNs, cpuNs;
   private static boolean skip, depthChecked;
   private static final BitSet depth24 = new BitSet(), depth16 = new BitSet();
   private static final int[] sinkFbo = new int[2];
   private static int readFbo;

   private TextureKeepAlive() {
   }

   /** TextureID.generateHwId: a texture of this name exists. */
   public static void created(int id) {
      if (ON && id > 0) live.set(id);
   }

   /** TextureID.destroy: the name is about to be deleted. */
   public static void destroyed(int id) {
      if (ON && id > 0) live.clear(id);
   }

   /** TextureFBO.initInternal: a depth buffer of its own, 24 bits + stencil or 16 bits. */
   public static void depthCreated(int id, boolean stencil) {
      if (ON && id > 0) (stencil ? depth24 : depth16).set(id);
   }

   /** TextureFBO: the depth buffer is about to be deleted. */
   public static void depthDestroyed(int id) {
      if (ON && id > 0) {
         depth24.clear(id);
         depth16.clear(id);
      }
   }

   /** Once a round: one pixel copied out of every depth buffer (those of the screen-size weather, sky and outline images lie idle for hours). */
   private static int touchDepths(BitSet ids, int format) {
      int n = 0;
      if (ids.isEmpty()) return n;
      if (readFbo == 0) {
         readFbo = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferDrawBuffer(readFbo, GL11.GL_NONE);
         GL45.glNamedFramebufferReadBuffer(readFbo, GL11.GL_NONE);
      }
      int k = format == GL30.GL_DEPTH24_STENCIL8 ? 0 : 1;
      if (sinkFbo[k] == 0) {
         int rb = GL45.glCreateRenderbuffers();
         GL45.glNamedRenderbufferStorage(rb, format, 1, 1);
         sinkFbo[k] = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferDrawBuffer(sinkFbo[k], GL11.GL_NONE);
         GL45.glNamedFramebufferReadBuffer(sinkFbo[k], GL11.GL_NONE);
         GL45.glNamedFramebufferRenderbuffer(sinkFbo[k], GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, rb);
      }
      for (int id = ids.nextSetBit(0); id >= 0; id = ids.nextSetBit(id + 1), n++) {
         GL45.glNamedFramebufferRenderbuffer(readFbo, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, id);
         GL45.glBlitNamedFramebuffer(readFbo, sinkFbo[k], 0, 0, 1, 1, 0, 0, 1, 1, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
      }
      GL45.glNamedFramebufferRenderbuffer(readFbo, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, 0);
      if (Config.INSTRUMENT && !depthChecked) {
         depthChecked = true;
         Log.info("textureKeepAlive: depth buffers read, GL error " + GL11.glGetError());
      }
      return n;
   }

   /** Once a frame, after the swap. */
   public static void afterSwap() {
      if (Config.DEV_GPU_CENSUS_SEC > 0 && !counted) census();
      if (!ON || state < 0) return;
      long now = System.nanoTime();
      if (now < nextNs && state == 1) return;
      if (state == 0 && !init()) return;
      if (cursor < 0 || batches == 0) beginRound(now);
      nextNs = now + gapNs;
      if (!skip) dispatch();
      if (--batches <= 0) endRound();
      cpuNs += System.nanoTime() - now;
   }

   private static boolean counted;

   /** devGpuCensusSec: that long after the start, every buffer, renderbuffer and texture outside the game's list with its size (what the reads do not reach). */
   private static void census() {
      long up = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
      if (up < Config.DEV_GPU_CENSUS_SEC * 1000L) return;
      counted = true;
      java.util.List<Object[]> rows = new java.util.ArrayList<>();
      long[] sum = new long[4];
      int[] n = new int[4];
      for (int id = 1; id < 60000; id++) {
         if (GL15.glIsBuffer(id)) {
            long b = GL45.glGetNamedBufferParameteri64(id, GL15.GL_BUFFER_SIZE);
            sum[0] += b;
            n[0]++;
            if (b > 1 << 20) rows.add(new Object[]{b, "buffer " + id + " usage 0x" + Integer.toHexString(GL45.glGetNamedBufferParameteri(id, GL15.GL_BUFFER_USAGE)) + " storage 0x" + Integer.toHexString(GL45.glGetNamedBufferParameteri(id, 0x8220))});
         }
         if (GL30.glIsRenderbuffer(id)) {
            long b = 4L * GL45.glGetNamedRenderbufferParameteri(id, GL30.GL_RENDERBUFFER_WIDTH) * GL45.glGetNamedRenderbufferParameteri(id, GL30.GL_RENDERBUFFER_HEIGHT);
            sum[1] += b;
            n[1]++;
            if (b > 1 << 20) rows.add(new Object[]{b, "renderbuffer " + id});
         }
         if (GL11.glIsTexture(id)) {
            int w = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_WIDTH), h = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_HEIGHT);
            int d = Math.max(1, GL45.glGetTextureLevelParameteri(id, 0, 0x8071)), f = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
            long b;
            if (GL45.glGetTextureLevelParameteri(id, 0, 0x86A1) != 0) {
               b = GL45.glGetTextureLevelParameteri(id, 0, 0x86A0);
            } else {
               int bits = 0;
               for (int q : new int[]{0x805C, 0x805D, 0x805E, 0x805F, 0x884A, 0x88F1}) bits += GL45.glGetTextureLevelParameteri(id, 0, q);
               b = (long)w * h * d * bits / 8;
            }
            int k = live.get(id) ? 2 : 3;
            sum[k] += b;
            n[k]++;
            if (k == 3 && b > 1 << 20) rows.add(new Object[]{b, "texture " + id + " " + w + "x" + h + "x" + d + " format 0x" + Integer.toHexString(f)});
         }
      }
      while (GL11.glGetError() != 0) {
      }
      Log.info("gpuCensus: buffers " + n[0] + " = " + (sum[0] >> 20) + " MB, renderbuffers " + n[1] + " = " + (sum[1] >> 20) + " MB, listed textures " + n[2] + " = "
            + (sum[2] >> 20) + " MB, other textures " + n[3] + " = " + (sum[3] >> 20) + " MB (without mipmaps)");
      rows.sort((x, y) -> Long.compare((Long)y[0], (Long)x[0]));
      for (int i = 0; i < Math.min(60, rows.size()); i++) Log.info("gpuCensus: " + ((Long)rows.get(i)[0] >> 20) + " MB " + rows.get(i)[1]);
   }

   private static void beginRound(long now) {
      cursor = 0;
      touched = 0;
      cpuNs = 0L;
      roundNs = now;
      batches = Math.max(1, (live.cardinality() + BATCH - 1) / BATCH);
      gapNs = Config.TEXTURE_KEEP_ALIVE_SEC * 1_000_000_000L / batches;
      skip = GL11.glGetInteger(GPU_MEMORY_AVAILABLE_NVX) < MIN_FREE_KB;
   }

   private static void endRound() {
      int depths = skip ? 0 : touchDepths(depth24, GL30.GL_DEPTH24_STENCIL8) + touchDepths(depth16, GL14.GL_DEPTH_COMPONENT16);
      if (Config.INSTRUMENT) {
         Log.info("textureKeepAlive: " + (skip ? "skipped, little graphics memory free" : touched + " textures and " + depths + " depth buffers read") + " in "
               + (System.nanoTime() - roundNs) / 1_000_000_000L + " s, " + cpuNs / 1000L + " us of the render thread");
      }
      batches = 0;
   }

   private static void dispatch() {
      int n = 0;
      for (int id = live.nextSetBit(cursor); id >= 0 && n < BATCH; id = live.nextSetBit(id + 1)) {
         GL45.glBindTextureUnit(UNIT + n++, id);
         cursor = id + 1;
      }
      if (n == 0) return;
      touched += n;
      GL20.glUseProgram(program);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, SLOT, buffer);
      GL43.glDispatchCompute(1, 1, 1);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, SLOT, 0);
      GL20.glUseProgram(GlState.recordedProgram());
      for (int i = 0; i < n; i++) GL45.glBindTextureUnit(UNIT + i, 0);
   }

   private static boolean init() {
      state = -1;
      String vendor = String.valueOf(GL11.glGetString(GL11.GL_VENDOR));
      if (!vendor.startsWith("NVIDIA") || !GL.getCapabilities().OpenGL45 || !GL.getCapabilities().GL_NVX_gpu_memory_info) {
         Log.info("textureKeepAlive: off, only NVIDIA's driver needs it (" + vendor + ")");
         return false;
      }
      int s = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
      GL20.glShaderSource(s, "#version 430\n"
            + "layout(local_size_x = 1) in;\n"
            + "layout(binding = " + UNIT + ") uniform sampler2D t[" + BATCH + "];\n"
            + "layout(std430, binding = " + SLOT + ") buffer Sink { vec4 sink; };\n"
            + "void main() {\n"
            + "  vec4 v = vec4(0.0);\n"
            + "  for (int i = 0; i < " + BATCH + "; i++) v += textureLod(t[i], vec2(0.5), 0.0);\n"
            + "  if (v.x < -1.0e30) sink = v;\n" // never true, but the reads stay
            + "}\n");
      GL20.glCompileShader(s);
      program = GL20.glCreateProgram();
      GL20.glAttachShader(program, s);
      GL20.glLinkProgram(program);
      GL20.glDeleteShader(s);
      if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
         Log.warn("textureKeepAlive: off, shader: " + GL20.glGetProgramInfoLog(program));
         return false;
      }
      buffer = GL45.glCreateBuffers();
      GL45.glNamedBufferData(buffer, 16L, GL15.GL_STATIC_DRAW);
      sampler = GL33.glGenSamplers(); // its own filter: a texture without mipmaps is read too
      GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      for (int i = 0; i < BATCH; i++) GL33.glBindSampler(UNIT + i, sampler);
      Log.info("textureKeepAlive: every texture read once in " + Config.TEXTURE_KEEP_ALIVE_SEC + " s");
      state = 1;
      return true;
   }
}
