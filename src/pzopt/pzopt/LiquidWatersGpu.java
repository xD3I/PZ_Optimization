package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

/** The render thread's half of pzopt.LiquidWaters: the squares' buffer, the dug bed, the surface texture, the water shader's uniforms. */
final class LiquidWatersGpu {
   private LiquidWatersGpu() {
   }

   /** What a frame's field gets to know of the waters in it (pzopt.LiquidGpu.Params.water). */
   static final class Water {
      int[] map;    // null: unchanged; two words a square (LiquidWatersGlsl.SPLASH)
      boolean sums; // say how much blood is in each square
   }

   private static int buffer, surface, sums, random, digFor;
   private static boolean mapped, fresh, counting; // fresh: the bed must be dug anew; counting: the sums are asked for (most frames have no step to do it in)
   private static ByteBuffer read;
   private static final IntBuffer UP = BufferUtils.createIntBuffer(LiquidWatersGlsl.SPLASH);

   /** Bound for the ground's and the film's passes, whether there is water or not. */
   static void bindTo(int at) {
      if (buffer == 0) {
         buffer = LiquidGpu.buffer((LiquidWatersGlsl.SPLASH + 512L * 512L * 2L) * 4L);
      }
      LiquidGpu.bind(at, buffer);
   }

   /** Every frame, step or not: the squares' words, when they changed. */
   static void take(LiquidGpu.Params q) {
      counting |= q.water != null && q.water.sums;
      int[] m = q.water == null ? null : q.water.map;
      if (q.water == null && mapped) {
         mapped = false;
         LiquidGpu.zero(buffer);
         fresh = true;
         return;
      }
      if (m == null) {
         return;
      }
      bindTo(11);
      if (!mapped) {
         mapped = true;
         LiquidGpu.zero(buffer); // (the film may have run into water nobody was simulating)
      }
      UP.clear();
      UP.put(m).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, buffer);
      GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, UP);
      fresh = true;
   }

   /** Before a step. True: the bed has to be dug anew. */
   static boolean map() {
      bindTo(11);
      boolean was = fresh;
      fresh = false;
      return was;
   }

   static void dig(LiquidGpu.Params q) {
      if (q.water == null) {
         return;
      }
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
      LiquidGpu.use(LiquidGpu.compute("watersBed", LiquidWatersGlsl.BED)); // (the bed is still image 0)
      GL43.glDispatchCompute(64, 64, 1);
   }

   /** After the ground's steps: what the picture reads. Units 0 and 2 hold the state and the bed. */
   static void surface(LiquidGpu.Params q, int state, int bed) {
      if (q.water == null) {
         return;
      }
      if (surface == 0) {
         surface = LiquidGpu.tex2(GL30.GL_RGBA16F, 512, 512);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, surface);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, bed);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, state);
      LiquidGpu.bind(11, buffer);
      LiquidGpu.use(LiquidGpu.compute("watersSurface", LiquidWatersGlsl.SURFACE));
      GL42.glBindImageTexture(0, surface, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      GL43.glDispatchCompute(64, 64, 1);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      LiquidGpu.p("waters surface");
      if (counting) {
         counting = false;
         if (sums == 0) { // the game thread reads it as it stands: a square's two numbers name the square (no waiting for the GPU)
            sums = GL15.glGenBuffers();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, sums);
            GL44.glBufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, 4096L * 8L, GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT | GL44.GL_CLIENT_STORAGE_BIT);
            read = GL30.glMapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0L, 4096L * 8L, GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT);
            if (read != null) {
               read.order(ByteOrder.nativeOrder());
            }
         }
         LiquidGpu.use(LiquidGpu.compute("watersSum", LiquidWatersGlsl.SUM));
         LiquidGpu.i4("uWin", q.winX, q.winY, q.winZ, 0);
         LiquidGpu.bind(5, sums);
         GL43.glDispatchCompute(64, 64, 1);
         GL42.glMemoryBarrier(GL44.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT);
         LiquidGpu.p("waters sums");
      }
   }

   /** Any thread: the blood in the water of a square (mm) as last summed; -1: not this square's. */
   static float blood(int x, int y) {
      ByteBuffer b = read;
      int i = (x & 63 | (y & 63) << 6) * 8;
      return b == null || b.getInt(i) != (x & 0xFFFF | y << 16) ? -1F : b.getFloat(i + 4);
   }

   private static final float[] MAP = new float[4], OFF = new float[4];
   private static final HashMap<Integer, int[]> LOC = new HashMap<>();

   /** Before the frame's water is drawn: where its pixels lie in the field. */
   static void look(LiquidGpu.Params q) {
      MAP[0] = q.map[0];
      MAP[1] = q.map[1];
      MAP[2] = q.map[2];
      MAP[3] = q.map[3] + 6F * q.winZ;
      double ox = (double)q.anchorX - q.orgX, oy = (double)q.anchorY - q.orgY;
      OFF[0] = (float)(ox - 64.0 * Math.floor(ox / 64.0));
      OFF[1] = (float)(oy - 64.0 * Math.floor(oy / 64.0));
      OFF[2] = (float)(ox - q.winX);
      OFF[3] = (float)(oy - q.winY);
   }

   static final int SURFACE_UNIT = 21, RANDOM_UNIT = 22; // (the water program: the game 0-2, HDR 3-8, Ssr 13-15, clouds 16)

   /** The water program is bound (WaterShader.updateWaterParams). field: this draw's squares lie on the field's level. */
   static void uniforms(int program, boolean field, float slopes, int dev) {
      if (random == 0) {
         random = random();
      }
      int[] l = LOC.computeIfAbsent(program, p -> new int[] {GL20.glGetUniformLocation(p, "pzLqMap"), GL20.glGetUniformLocation(p, "pzLqOff"), GL20.glGetUniformLocation(p, "pzLqP"), GL20.glGetUniformLocation(p, "pzLqSurf"),
         GL20.glGetUniformLocation(p, "pzLqRnd")});
      GL20.glUniform4f(l[0], MAP[0], MAP[1], MAP[2], MAP[3]);
      GL20.glUniform4f(l[1], OFF[0], OFF[1], OFF[2], OFF[3]);
      GL20.glUniform4f(l[2], field && surface != 0 ? 1F : 0F, slopes, 1F / LiquidWatersGlsl.DEEP_MM, dev);
      GL20.glUniform1i(l[3], SURFACE_UNIT);
      GL20.glUniform1i(l[4], RANDOM_UNIT);
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + SURFACE_UNIT);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, surface);
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + RANDOM_UNIT);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, random);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   /** 256 x 256 random numbers that repeat, each with its three neighbours (LiquidWatersGlsl.LOOK, pzLqNoise). */
   private static int random() {
      java.util.Random r = new java.util.Random(42L);
      float[] v = new float[65536];
      for (int i = 0; i < v.length; i++) {
         v[i] = r.nextFloat();
      }
      FloatBuffer b = BufferUtils.createFloatBuffer(v.length * 4);
      for (int i = 0; i < v.length; i++) {
         int x = i & 255, y = i >> 8, x1 = x + 1 & 255, y1 = (y + 1 & 255) << 8;
         b.put(v[i]).put(v[y << 8 | x1]).put(v[y1 | x]).put(v[y1 | x1]);
      }
      b.flip();
      int t = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA16, 256, 256);
      GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 256, 256, GL11.GL_RGBA, GL11.GL_FLOAT, b);
      return t;
   }
}
