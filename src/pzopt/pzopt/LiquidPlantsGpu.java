package pzopt;

import java.nio.ByteBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.system.MemoryUtil;

/** The liquid on the 3D plants, on the graphics card (render thread): the maps of the blood on them, their step, what falls off wet crowns. LiquidPlantsGlsl. */
final class LiquidPlantsGpu {
   private LiquidPlantsGpu() {
   }

   private static int map, dep, table, args; // the maps, what landed since the last step, which plant has which, the step's list
   private static float owed;
   private static int tick;
   static long steps;

   /** Is there any map (blood came near a plant since the world began)? */
   static boolean made() {
      return map != 0;
   }

   private static int array(int internal) {
      int t = GL11.glGenTextures();
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, t);
      GL42.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, internal, LiquidPlantsGlsl.W, LiquidPlantsGlsl.H, LiquidPlantsGlsl.SLOTS);
      int f = internal == GL30.GL_R32UI ? GL11.GL_NEAREST : GL11.GL_LINEAR;
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, f);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, f);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      return t;
   }

   /** 19 MB, at the first need (or at world entry: warm). */
   private static void make() {
      if (map != 0) {
         return;
      }
      int d = array(GL30.GL_R32UI);
      table = LiquidGpu.tex2(GL30.GL_R32UI, 64, 80);
      args = LiquidGpu.buffer(16L + LiquidPlantsGlsl.SLOTS * 4L);
      dep = d;
      map = array(GL30.GL_RGBA16F);
      clear();
   }

   static void clear() {
      if (map == 0) {
         return;
      }
      if (org.lwjgl.opengl.GL.getCapabilities().glClearTexImage != 0L) {
         GL44.glClearTexImage(table, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (ByteBuffer)null);
         GL44.glClearTexImage(dep, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (ByteBuffer)null);
      } else {
         ByteBuffer none = MemoryUtil.memCalloc(LiquidPlantsGlsl.W * LiquidPlantsGlsl.H * 4);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, table);
         GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 64, 80, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, none);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, dep);
         for (int i = 0; i < LiquidPlantsGlsl.SLOTS; i++) {
            GL12.glTexSubImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, i, LiquidPlantsGlsl.W, LiquidPlantsGlsl.H, 1, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, none);
         }
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
         MemoryUtil.memFree(none);
      }
   }

   /** World entry: the programs and the maps, not at the first blow. */
   static void warm() {
      if (Config.LIQUID_BLOOD && RealTrees.wanted()) {
         LiquidGpu.compute("plantList", LiquidPlantsGlsl.LIST);
         LiquidGpu.compute("plantStep", LiquidPlantsGlsl.STEP);
         make();
         RealTrees.bloodPrograms();
      }
   }

   /** For LiquidFilmGlsl.DEPOSIT (its program in use). */
   static void bindLand(LiquidGpu.Params q) {
      if (q.plants) {
         make();
         GL42.glBindImageTexture(4, table, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         GL42.glBindImageTexture(5, dep, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      }
   }

   /** Within LiquidGpu.film, after the drops have landed: at most thirty times a second. */
   static void step(LiquidGpu.Params q, float dt, int now) {
      if (map == 0 || !q.plants || !q.plantStep) {
         return;
      }
      owed = Math.min(owed + dt, 0.1F);
      if (owed < 0.0325F) {
         return;
      }
      steps++;
      tick++;
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.bind(3, LiquidGpu.words());
      LiquidGpu.bind(4, args);
      GL42.glBindImageTexture(0, table, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      LiquidGpu.use(LiquidGpu.compute("plantList", LiquidPlantsGlsl.LIST));
      LiquidGpu.i4("uAnchor", q.anchorX, q.anchorY, 0, 0);
      LiquidGpu.i4("uNow", now, q.mapX, q.mapY, tick);
      LiquidGpu.u1("uRain", q.rain);
      LiquidGpu.i1("uPass", 0);
      GL43.glDispatchCompute(1, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.i1("uPass", 1);
      GL43.glDispatchCompute(LiquidPlantsGlsl.SLOTS / 64, 1, 1);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
      GL42.glBindImageTexture(1, map, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(2, dep, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      LiquidGpu.use(LiquidGpu.compute("plantStep", LiquidPlantsGlsl.STEP));
      LiquidGpu.i4("uAnchor", q.anchorX, q.anchorY, 0, 0);
      LiquidGpu.i4("uNow", now, q.mapX, q.mapY, tick);
      LiquidGpu.u4("uPl", owed, q.rain, Math.max(5F, q.dryS), q.live ? 1F : 0F);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, args);
      GL43.glDispatchComputeIndirect(0L);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.bind(4, 0);
      owed = 0F;
   }

   /** RealTrees' own drawing: the maps on unit 3, the table on unit 4 (unit 0 is the active one after it). */
   static void look(boolean on) {
      GL13.glActiveTexture(GL13.GL_TEXTURE4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, on ? table : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE3);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, on ? map : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      if (on) {
         GL33.glBindSampler(3, 0);
         GL33.glBindSampler(4, 0);
      }
   }

   // ------------------------------------------------------------------------------------------------------- drops off the leaves

   static final int DRIP = 12, EACH = 8; // floats a row, drops a row
   private static int dripProgram, dripVao, dripRing;
   private static final int[] dripRows = new int[3], du = new int[4];
   static long drips;

   /** In RealTrees' space, after its plants. {@code n} rows (LiquidPlantsGlsl.DRIP_V); px: of the screen, a square of x - y. */
   static void drawDrips(ByteBuffer rows, int n, float[] view, float[] depth, float windX, float windY, float clock, float px) {
      if (dripProgram == 0) {
         dripProgram = AmbientOcclusion.link(LiquidPlantsGlsl.DRIP_V, LiquidPlantsGlsl.DRIP_F);
         if (dripProgram == 0) {
            throw new IllegalStateException("the leaves' drops did not compile");
         }
         String[] names = {"uView", "uDepth", "uWind", "uPx"};
         for (int i = 0; i < 4; i++) {
            du[i] = GL20.glGetUniformLocation(dripProgram, names[i]);
         }
         dripVao = GL30.glGenVertexArrays();
         GL30.glBindVertexArray(dripVao);
         for (int i = 4; i < 7; i++) {
            GL20.glEnableVertexAttribArray(i);
            GL33.glVertexAttribDivisor(i, EACH);
         }
         GL15.glGenBuffers(dripRows);
      }
      dripRing = (dripRing + 1) % dripRows.length;
      GL30.glBindVertexArray(dripVao);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, dripRows[dripRing]);
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, rows, GL15.GL_STREAM_DRAW);
      for (int i = 0; i < 3; i++) {
         GL20.glVertexAttribPointer(4 + i, 4, GL11.GL_FLOAT, false, DRIP * 4, i * 16L);
      }
      GL20.glUseProgram(dripProgram);
      GL20.glUniform4f(du[0], view[0], view[1], view[2], view[3]);
      GL20.glUniform4f(du[1], depth[0], depth[1], depth[2], 0F);
      GL20.glUniform4f(du[2], windX, windY, 0F, clock);
      GL20.glUniform4f(du[3], px, px, 0.00002F, 0F);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL11.glDepthMask(false);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, n * EACH);
      GL11.glDepthMask(true);
      GL11.glDisable(GL11.GL_BLEND);
      drips += n;
   }

   /** Millilitres on the plants, maps in use (the rig's log: a stall). */
   static String describe() {
      if (map == 0) {
         return "no plant has any";
      }
      java.nio.IntBuffer t = org.lwjgl.BufferUtils.createIntBuffer(64 * 80);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, table);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, t);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      java.nio.FloatBuffer f = org.lwjgl.BufferUtils.createFloatBuffer(LiquidPlantsGlsl.W * LiquidPlantsGlsl.H * LiquidPlantsGlsl.SLOTS * 4);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, map);
      GL11.glGetTexImage(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      int used = 0;
      double wet = 0, dry = 0, most = 0;
      StringBuilder at = new StringBuilder();
      int texels = LiquidPlantsGlsl.W * LiquidPlantsGlsl.H;
      for (int s = 0; s < LiquidPlantsGlsl.SLOTS; s++) {
         int row = (64 + s / 16) * 64 + s % 16 * 4;
         if (t.get(row + 2) != 3) {
            continue;
         }
         used++;
         double here = 0;
         for (int i = 0; i < texels; i++) {
            int k = (s * texels + i) * 4;
            wet += f.get(k) + f.get(k + 2);
            dry += f.get(k + 1) + f.get(k + 3);
            here += f.get(k) + f.get(k + 2) + f.get(k + 1) + f.get(k + 3);
            most = Math.max(most, Math.max(f.get(k), f.get(k + 2)));
         }
         if (used <= 12) {
            at.append(' ').append(t.get(row) & 0xFFFF).append(',').append(t.get(row) >>> 16).append(':').append(Math.round(here));
         }
      }
      return String.format(java.util.Locale.ROOT, "%d maps, wet %.0f, dried %.0f (texels x mm), the thickest %.2f mm, steps %d, drops off them %d;%s", used, wet, dry, most, steps, t.get(76 * 64 + 1), at);
   }
}
