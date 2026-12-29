package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

/** Render thread's side of pzopt.LiquidGlass: the tiles with the water on each pane, its steps, and the drawing on the panes of houses. */
final class LiquidGlassGpu {
   private LiquidGlassGpu() {
   }

   static final int TILES = LiquidGlassGlsl.TILES, PANE = LiquidGlassGlsl.PANE, MOVERS = LiquidGlassGlsl.MOVERS, TW = LiquidGlassGlsl.TW, TH = LiquidGlassGlsl.TH;
   static volatile boolean failed;

   /** A pane that gets a tile this frame: where its glass is comes from its picture. */
   static final class Fresh {
      int tile, tex;
      zombie.core.textures.Texture of; // its texture (the lab: tex)
      byte[] mask;                     // or, a car's: the glass itself
      zombie.core.textures.Texture cover; // a curtain that hangs before it
      final float[] coverIso = new float[4], coverUv = new float[4];
      final float[] iso = new float[4], uv = new float[4];
      RoofGlass.Face roof;             // a roof's glass: where it is comes from its plane
   }

   static final class Frame {
      final float[] pane = new float[TILES * PANE * 4];
      final java.util.ArrayList<Fresh> fresh = new java.util.ArrayList<>();
      final int[] step = new int[TILES]; // the tiles to step
      int nStep;
      float dt;                          // seconds
      final int[] warm = new int[TILES]; // those that came just now: a few steps more
      int nWarm;
      float dry = 0.05F, fade = 1F;
      final int[] tiles = new int[TILES]; // those to draw, with each picture's rectangle: filled while the windows draw
      final float[] iso = new float[TILES * 4];
      int n, placed;                      // the first `placed` of them are drawn at their windows' places (LiquidFront)
      final int[] house = new int[TILES * 4], at = new int[TILES * 4]; // the panes the rain can wash blood off
      int nHouse;
      final float[] roof = new float[RoofGlass.MAX * RoofGlass.INST]; // the squares of roof glass: corner, tile | downhill, fall, level | light, strength
      int nRoof;
      String tag = "";
   }

   static int map, heads, stain; // stain: the blood that lies on the panes themselves
   private static int bP, bM, bL, number;
   private static float acc, age;
   static long steps, stepped, drawn;

   private static boolean init() {
      if (map != 0) {
         return true;
      }
      map = LiquidGpu.tex2(GL30.GL_RGBA16F, LiquidGlassGlsl.COLS * TW, LiquidGlassGlsl.ROWS * TH);
      heads = LiquidGpu.tex2(GL30.GL_R32UI, LiquidGlassGlsl.COLS * TW, LiquidGlassGlsl.ROWS * TH);
      stain = LiquidGpu.tex2(GL30.GL_R16F, LiquidGlassGlsl.COLS * TW, LiquidGlassGlsl.ROWS * TH);
      bP = LiquidGpu.buffer(TILES * PANE * 16L);
      bM = LiquidGpu.buffer(TILES * MOVERS * (long)LiquidGlassGlsl.MV * 16L);
      bL = LiquidGpu.buffer(TILES * 4L);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      return true;
   }

   static void warm() {
      LiquidGpu.compute("glassStep", LiquidGlassGlsl.STEP);
      LiquidGpu.compute("glassAge", LiquidGlassGlsl.AGE);
      LiquidGpu.compute("glassMask", LiquidGlassGlsl.MASK);
      LiquidGpu.compute("glassWash", LiquidGlassGlsl.HOUSE_WASH);
      LiquidGpu.draw("glass", LiquidGlassGlsl.DRAW_V, LiquidGlassGlsl.DRAW_F);
      LiquidGpu.draw("glassRoof", LiquidGlassGlsl.ROOF_V, LiquidGlassGlsl.ROOF_F);
      LiquidGpu.draw("glassDrips", LiquidGlassGlsl.DRIP_V, LiquidRainGlsl.CROWN_F);
   }

   private static final java.nio.FloatBuffer PF = org.lwjgl.BufferUtils.createFloatBuffer(TILES * PANE * 4);
   private static final java.nio.IntBuffer PI = org.lwjgl.BufferUtils.createIntBuffer(TILES);

   private static final float[] ISO1 = new float[4];

   private static void list(int[] a, int from, int n) {
      PI.clear();
      PI.put(a, from, n).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bL);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, PI, GL15.GL_STREAM_DRAW); // (a new one each time: nothing waits for the last)
      LiquidGpu.bind(10, bL);
   }

   private static void images() {
      GL42.glBindImageTexture(0, map, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, heads, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL42.glBindImageTexture(2, stain, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R16F);
   }

   private static final int WET = GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT;

   private static final int[] HOUSE = new int[TILES * 4], AT = new int[TILES * 4];
   private static int nHouse;
   private static float washDt;

   /** Within LiquidGpu.film, the pages bound: the running drops take the blood off the windows of houses (the panes as the last frame left them). */
   static void washHouses(LiquidGpu.Params q, float dt, int filmA) {
      washDt += dt;
      if (nHouse == 0 || map == 0 || failed || washDt < 0.06F) {
         return;
      }
      LiquidGpu.use(LiquidGpu.compute("glassWash", LiquidGlassGlsl.HOUSE_WASH));
      LiquidGpu.filmUniforms(q);
      LiquidGpu.u1("uDt", Math.min(washDt, 0.4F));
      washDt = 0F;
      GL20.glUniform4iv(LiquidGpu.loc("uHp"), HOUSE);
      GL20.glUniform4iv(LiquidGpu.loc("uHt"), AT);
      textures(true);
      GL42.glBindImageTexture(0, filmA, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(5, stain, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
      GL43.glDispatchCompute(8, 16, nHouse);
      GL42.glMemoryBarrier(WET | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      textures(false);
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(5, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
   }

   /** At the frame's start, before anything is drawn. */
   static void sim(Frame f) {
      nHouse = f.nHouse;
      System.arraycopy(f.house, 0, HOUSE, 0, nHouse * 4);
      System.arraycopy(f.at, 0, AT, 0, nHouse * 4);
      if (failed || !init()) {
         return;
      }
      if (f.nStep == 0 && f.fresh.isEmpty()) {
         return;
      }
      PF.clear();
      PF.put(f.pane).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bP);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, PF, GL15.GL_STREAM_DRAW);
      LiquidGpu.bind(8, bP);
      LiquidGpu.bind(9, bM);
      images();
      if (!f.fresh.isEmpty()) {
         LiquidGpu.use(LiquidGpu.compute("glassMask", LiquidGlassGlsl.MASK));
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         for (Fresh n : f.fresh) {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, n.mask != null ? mask(n.mask) : n.of != null ? n.of.getID() : n.tex);
            LiquidGpu.i1("uCar", n.mask != null ? 1 : n.roof != null ? 3 : 0);
            if (n.roof != null) {
               RoofGlass.Face q = n.roof, o = q.other;
               n.iso[0] = n.of.getOffsetX();
               n.iso[1] = n.of.getOffsetY();
               n.iso[2] = n.of.getOffsetX() + n.of.getWidth();
               n.iso[3] = n.of.getOffsetY() + n.of.getHeight();
               for (int i = 0; i < 4; i++) { // the picture's rectangle in its frame: 128 x 256, the square's north corner at 64, 192
                  n.iso[i] = (i & 1) == 0 ? n.iso[i] / n.of.getWidthOrig() * 2F - 1F : n.iso[i] / n.of.getHeightOrig() * 8F - 6F;
               }
               n.uv[0] = n.of.getXStart();
               n.uv[1] = n.of.getYStart();
               n.uv[2] = n.of.getXEnd();
               n.uv[3] = n.of.getYEnd();
               LiquidGpu.u4("uFace", q.a, q.b, q.c, q.stretch);
               LiquidGpu.u4("uDown", q.gx, q.gy, q.ox, q.oy);
               LiquidGpu.u4("uFace2", o == null ? 0F : o.a, o == null ? 0F : o.b, o == null ? 0F : o.c, o == null ? 0F : q.low ? -1F : 1F);
            }
            LiquidGpu.i1("uTile", n.tile);
            LiquidGpu.u4("uIso", n.iso[0], n.iso[1], n.iso[2], n.iso[3]);
            LiquidGpu.u4("uTex", n.uv[0], n.uv[1], n.uv[2], n.uv[3]);
            GL43.glDispatchCompute(TW / 8, TH / 8, 1);
         }
         GL42.glMemoryBarrier(WET);
         for (Fresh n : f.fresh) {
            if (n.cover != null) {
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, n.cover.getID());
               LiquidGpu.i1("uCar", 2);
               LiquidGpu.i1("uTile", n.tile);
               LiquidGpu.u4("uIso", n.coverIso[0], n.coverIso[1], n.coverIso[2], n.coverIso[3]);
               LiquidGpu.u4("uTex", n.coverUv[0], n.coverUv[1], n.coverUv[2], n.coverUv[3]);
               GL43.glDispatchCompute(TW / 8, TH / 8, 1);
            }
         }
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL42.glMemoryBarrier(WET);
      }
      final float h = 1F / 60F;
      acc = Math.min(acc + f.dt, 6.2F * h); // (down to 10 frames a second the drops keep their pace)
      int n = (int)(acc / h);
      acc -= n * h;
      if (n > 0 && f.nStep > 0) {
         list(f.step, 0, f.nStep);
         for (int i = 0; i < n; i++) {
            step(f, f.nStep, h, false);
         }
         age += n * h;
         if (age > 0.13F) { // (all tiles 7 times a second)
            LiquidGpu.use(LiquidGpu.compute("glassAge", LiquidGlassGlsl.AGE));
            LiquidGpu.u4("uT", age, number, 0F, 0F);
            LiquidGpu.u4("uD", 0F, f.dry, 0F, 0F);
            GL43.glDispatchCompute(TW / 8, TH / 8, f.nStep);
            GL42.glMemoryBarrier(WET);
            age = 0F;
         }
      }
      if (f.nWarm > 0 && f.dt > 0F) {
         list(f.warm, 0, f.nWarm);
         for (int i = 0; i < Math.max(1, Math.min(8, 40 / f.nWarm)); i++) {
            step(f, f.nWarm, h, true);
         }
      }
      GL42.glMemoryBarrier(WET | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(2, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      for (int i = 8; i < 11; i++) {
         LiquidGpu.bind(i, 0);
      }
      GL20.glUseProgram(0);
   }

   private static int maskTex;
   private static boolean told;

   private static int mask(byte[] m) {
      if (maskTex == 0) {
         maskTex = LiquidGpu.tex2(GL30.GL_R8, TW, TH);
      }
      java.nio.ByteBuffer b = org.lwjgl.BufferUtils.createByteBuffer(m.length);
      b.put(m).flip();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, maskTex);
      if (Config.INSTRUMENT && !told) {
         told = true;
         Log.info("rain on glass: unpack state before the first mask: row " + GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH) + " skip " + GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS) + "," + GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS)
            + " align " + GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT) + " buffer " + GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER_BINDING));
      }
      GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, 0); // (whatever was left there would garble it)
      GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
      GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
      GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 0);
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
      GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, TW, TH, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, b);
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
      return maskTex;
   }

   private static void step(Frame f, int n, float h, boolean warm) {
      LiquidGpu.use(LiquidGpu.compute("glassStep", LiquidGlassGlsl.STEP));
      number = number + 1 & 0xFFFFF;
      LiquidGpu.u4("uD", 0.0125F, f.dry, 0F, 0F);
      for (int k = 0; k < 2; k++) {
         LiquidGpu.u4("uT", h, number, k, warm ? 1F : 0F);
         GL43.glDispatchCompute(n, 1, 1);
         GL42.glMemoryBarrier(WET);
      }
      steps++;
      stepped += n;
   }

   /** The water on the panes of houses, within LiquidGpu.state's blending: the tiles in list with each picture's rectangle. */
   static void draw(LiquidGpu.Params q, Frame f, int from, int n, boolean drips, int dev) {
      if (failed || map == 0 || n <= 0) {
         return;
      }
      float[] iso = f.iso;
      if (from > 0 || n == 1) {
         iso = n == 1 ? ISO1 : new float[n * 4];
         System.arraycopy(f.iso, from * 4, iso, 0, n * 4);
      }
      LiquidGpu.state();
      LiquidGpu.bind(4, LiquidGpu.lights());
      LiquidGpu.bind(8, bP);
      LiquidGpu.bind(9, bM);
      list(f.tiles, from, n);
      LiquidGpu.use(LiquidGpu.draw("glass", LiquidGlassGlsl.DRAW_V, LiquidGlassGlsl.DRAW_F));
      LiquidGpu.view(q);
      GL20.glUniform4fv(LiquidGpu.loc("uIso"), iso);
      LiquidGpu.u4("uGl", 1F, f.fade, dev, 0F);
      LiquidGpu.ask(q);
      textures(true);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, n);
      textures(false);
      if (drips) {
         LiquidGpu.use(LiquidGpu.draw("glassDrips", LiquidGlassGlsl.DRIP_V, LiquidRainGlsl.CROWN_F));
         LiquidGpu.view(q);
         LiquidGpu.u4("uRainS", 0.0075F, 1F, 0F, 0F);
         LiquidGpu.ask(q);
         GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, n * MOVERS);
      }
      LiquidGpu.done();
      drawn += n;
   }

   private static final java.nio.FloatBuffer RF = org.lwjgl.BufferUtils.createFloatBuffer(RoofGlass.MAX * RoofGlass.INST);
   private static int bR;

   /** The water on the glass of roofs: every square of it with the tile it shares. */
   static void drawRoofs(LiquidGpu.Params q, Frame f, int dev) {
      if (failed || map == 0 || f.nRoof == 0) {
         return;
      }
      if (bR == 0) {
         bR = LiquidGpu.buffer(16L);
      }
      LiquidGpu.state();
      LiquidGpu.bind(4, LiquidGpu.lights());
      LiquidGpu.bind(8, bP);
      RF.clear();
      RF.put(f.roof, 0, f.nRoof * RoofGlass.INST).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bR);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, RF, GL15.GL_STREAM_DRAW);
      LiquidGpu.bind(10, bR);
      LiquidGpu.use(LiquidGpu.draw("glassRoof", LiquidGlassGlsl.ROOF_V, LiquidGlassGlsl.ROOF_F));
      LiquidGpu.view(q);
      LiquidGpu.u4("uGl", 1F, f.fade, dev, 0F);
      LiquidGpu.ask(q);
      textures(true);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, f.nRoof);
      textures(false);
      LiquidGpu.done();
      drawn += f.nRoof;
   }

   static void textures(boolean on) {
      GL13.glActiveTexture(GL13.GL_TEXTURE9);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, on ? map : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE11);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, on ? heads : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   static String describe() {
      return String.format(java.util.Locale.ROOT, "%d steps, %.1f panes each, %d drawn%s", steps, steps == 0 ? 0.0 : (double)stepped / steps, drawn, failed ? " (failed)" : "");
   }
}
