package pzopt;

import java.nio.FloatBuffer;
import java.util.Arrays;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjglx.BufferUtils;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.rendering.RenderTarget;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.iso.IsoCamera;

/**
 * The game's cloud layer in one blend ({@code cloudFlatten}, 2026-12-26).
 *
 * <p>Stock lays 16 cloud pictures (512 x 256, drawn eight times as large) over the world, repeated every 8192 x 4096 world
 * pixels: at the widest zoom several blended layers over every pixel, 84 us a frame at 5120 x 2160 on the RTX 4090, in clear
 * weather too. Blending is associative: the 16 are drawn once into a 1024 x 512 half-float tile (the pictures' own
 * resolution) as premultiplied colour and coverage, only when one of them has moved, and the tile goes over the world in one
 * blend. When nothing was drawn into the world buffer after the clouds and the screen pass is ours
 * (pzopt.FinishPass), that pass applies the tile itself with one more fetch, and the blend is saved too.
 *
 * <p>Under a roof the game draws its weather through a mask buffer of its own; that path stays stock.
 */
public final class CloudLayer {
   private static final int W = 1024, H = 512, MAX = 64, FLOATS = 12;

   private CloudLayer() {
   }

   /** Game thread: WeatherFxMask.drawFxLayered draws into the masked particle buffer (stock path). */
   public static boolean layered;

   public static boolean on() {
      return Config.CLOUD_FLATTEN && Overrides.enabled() && !layered && !broken && !CoreGl.legacyMac() && FinishPass.side();
   }

   /** One frame's clouds: filled on the game thread, drawn on the render thread. */
   public static final class Frame extends TextureDraw.GenericDrawer {
      private final Texture[] textures = new Texture[MAX];
      private final float[] v = new float[MAX * FLOATS];
      private int n;
      private float originX, originY, tileW, tileH;
      private volatile boolean fold;
      final float[] uv = new float[4]; // render thread: clip space -> tile (scale, offset)
      private boolean ready;

      public void add(Texture t, float x, float y, float w, float h, float r, float g, float b, float a) {
         if (this.n == MAX) {
            return;
         }
         int p = this.n * FLOATS;
         this.textures[this.n++] = t;
         this.v[p] = x;
         this.v[p + 1] = y;
         this.v[p + 2] = w;
         this.v[p + 3] = h;
         this.v[p + 4] = r;
         this.v[p + 5] = g;
         this.v[p + 6] = b;
         this.v[p + 7] = a;
         this.v[p + 8] = t.getID();
      }

      boolean ready() {
         return this.ready;
      }

      @Override
      public void render() {
         draw(this);
      }
   }

   private static final Frame[] FRAMES = new Frame[16];
   private static int next;

   // the fold: the frame's clouds and where they stand in the draw list
   private static Frame last;
   private static GenericSpriteRenderState lastState;
   private static int lastAt, folds, blends, blocked;

   /** Game thread: a new frame's clouds; the caller adds the particles, then calls {@link #queue}. */
   public static Frame begin(float originX, float originY, float tileW, float tileH) {
      Frame f = FRAMES[next];
      if (f == null) {
         f = FRAMES[next] = new Frame();
      }
      next = (next + 1) % FRAMES.length;
      f.n = 0;
      f.originX = originX;
      f.originY = originY;
      f.tileW = tileW;
      f.tileH = tileH;
      f.fold = false;
      f.ready = false;
      Arrays.fill(f.v, 0F);
      return f;
   }

   public static void queue(Frame f) {
      if (f.n == 0) {
         return;
      }
      SpriteRenderer.instance.drawGeneric(f);
      last = f;
      lastState = SpriteRenderer.instance.states.getPopulatingActiveState();
      lastAt = lastState.numSprites;
   }

   /** Game thread, MultiTextureFBO2.render before it queues anything: may the screen pass apply this frame's clouds? */
   public static void endOfWorld() {
      Frame f = last;
      GenericSpriteRenderState s = lastState;
      last = null;
      lastState = null;
      foldable = null;
      if (f == null || Config.DEV_CLOUD_BLEND || s != SpriteRenderer.instance.states.getPopulatingActiveState()) {
         return;
      }
      for (int i = lastAt; i < s.numSprites; i++) {
         if (draws(s.sprite[i])) {
            if (blocked++ == 200) {
               TextureDraw t = s.sprite[i];
               Log.info("cloudFlatten: drawn after the clouds: " + t.type + " a=" + t.a + " tex=" + (t.tex == null ? "-" : t.tex.getName()) + " drawer=" + t.drawer);
            }
            return;
         }
      }
      foldable = f;
   }

   private static Frame foldable;

   /** Does this command put anything into the world buffer? State changes and our GPU timer marks do not. */
   private static boolean draws(TextureDraw t) {
      switch (t.type) {
         case glDoStartFrame: case glDoStartFrameText: case glLoadIdentity: case glStencilFunc: case glAlphaFunc: case glStencilOp: case glEnable: case glDisable: case glColorMask: case glStencilMask: case glBlendFunc: case glDoEndFrame:
         case glTexParameteri: case glBind: case glViewport: case glBlendEquation: case glIgnoreStyles: case glClearColor: case glBlendFuncSeparate: case glDepthMask:
         case doCoreIntParam: case pushIsoView: case popIsoView: case glDepthFunc: case glClearDepth: case BeginProfile: case EndProfile: case DrawSkyBox: case releaseFBORenderChunkLock:
            return false; // DrawSkyBox: into the sky box's own buffer
         case glBuffer:
            return t.a != 0; // 0 = the end of the world buffer
         case StartShader:
            return t.a != 0;
         default:
            // the outline pass: it draws only when something was outlined, which the render thread knows by then (see draw)
            return !(t.drawer != null && (GpuSections.isMark(t.drawer) || t.drawer instanceof zombie.core.skinnedmodel.model.ModelOutlines.Drawer));
      }
   }

   /** Game thread: the clouds a screen pass of ours will take ({@link #takeFold}); {@link Frame#ready} tells the render thread whether it did. */
   static Frame foldable() {
      return foldable;
   }

   /** Game thread, the screen pass is ours: its clouds, whose own blend is then skipped; null = none, or blended already. */
   static Frame takeFold() {
      Frame f = foldable;
      foldable = null;
      if (f != null) {
         f.fold = true;
         folds++;
      }
      return f;
   }

   // ------------------------------------------------------------------------------------------------ render thread

   private static volatile boolean broken;
   private static int tileProgram, blendProgram, fbo, tex, vbo, redraws, frames;
   private static int[] bu;
   private static final float[] have = new float[MAX * FLOATS];
   private static int haveN = -1;
   private static long drawnNs;
   private static final Matrix4f mvp = new Matrix4f();
   private static FloatBuffer staging;

   static int tileTexture() {
      return tex;
   }

   static final String TILE_VERT = String.join("\n",
      "#version 330",
      "layout (location = 0) in vec4 posUv;",
      "layout (location = 1) in vec4 tint;",
      "out vec2 uv;",
      "out vec4 c;",
      "void main() {",
      "  gl_Position = vec4(posUv.xy * 2.0 - 1.0, 0.0, 1.0);",
      "  uv = posUv.zw;",
      "  c = tint;",
      "}",
      "");
   static final String TILE_FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D tex;",
      "in vec2 uv;",
      "in vec4 c;",
      "layout (location = 0) out vec4 colour;",
      "void main() {",
      "  vec4 t = textureLod(tex, uv, 0.0) * c;",
      "  colour = vec4(t.rgb * t.a, t.a);",
      "}",
      "");
   static final String BLEND_VERT = String.join("\n",
      "#version 330",
      "layout (location = 0) in vec3 position; // the full-screen quad, 0..1",
      "uniform vec4 cloudUv;",
      "out vec2 uv;",
      "void main() {",
      "  vec2 p = position.xy * 2.0 - 1.0;",
      "  gl_Position = vec4(p, 0.0, 1.0);",
      "  uv = p * cloudUv.xy + cloudUv.zw;",
      "}",
      "");
   static final String BLEND_FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D tex;",
      "in vec2 uv;",
      "layout (location = 0) out vec4 colour;",
      "void main() { colour = textureLod(tex, uv, 0.0); }",
      "");

   private static void draw(Frame f) {
      boolean fold = f.fold && !zombie.core.skinnedmodel.model.ModelOutlines.instance.dirty; // an outline comes after the clouds in stock: blended before it then
      String section = fold ? "clouds.tile" : "clouds.blend";
      GpuSections.markNow(section, false);
      int before = FinishPass.save();
      try {
         if (tileProgram == 0) {
            tileProgram = Shaders.program("cloudFlatten", TILE_VERT, TILE_FRAG);
            blendProgram = Shaders.program("cloudFlatten", BLEND_VERT, BLEND_FRAG);
            if (tileProgram == 0 || blendProgram == 0) {
               broken = true;
               return;
            }
            bu = new int[] {GL20.glGetUniformLocation(blendProgram, "cloudUv")};
         }
         int n = f.n * FLOATS;
         long now = System.nanoTime();
         if (haveN != f.n || now - drawnNs >= 8_000_000L && Arrays.mismatch(have, 0, n, f.v, 0, n) >= 0) { // they drift by a fraction of a pixel a frame
            drawnNs = now;
            tile(f);
            System.arraycopy(f.v, 0, have, 0, n);
            haveN = f.n;
            redraws++;
         }
         // clip space -> the game's offscreen pixels -> the tile
         mvp.set(Core.getInstance().projectionMatrixStack.peek()).mul(Core.getInstance().modelViewMatrixStack.peek());
         f.uv[0] = 1F / (mvp.m00() * f.tileW);
         f.uv[1] = 1F / (mvp.m11() * f.tileH);
         f.uv[2] = (-mvp.m30() / mvp.m00() - f.originX) / f.tileW;
         f.uv[3] = (-mvp.m31() / mvp.m11() - f.originY) / f.tileH;
         f.ready = fold;
         if (!fold) {
            blends++;
            GL20.glUseProgram(blendProgram);
            GL20.glUniform4f(bu[0], f.uv[0], f.uv[1], f.uv[2], f.uv[3]);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDepthMask(false);
            RenderTarget.DrawFullScreenQuad();
         }
         if (++frames == 600 || frames % 20000 == 0) {
            Log.info("cloudFlatten: frames=" + frames + " tile redrawn=" + redraws + " blended=" + blends + " in the screen pass=" + folds);
         }
      } catch (Throwable t) {
         broken = true;
         Log.warn("cloudFlatten: failed, the game's clouds from now on: " + t);
      } finally {
         FinishPass.restore(before);
         GpuSections.markNow(section, true);
      }
   }

   private static void tile(Frame f) {
      if (tex == 0) {
         tex = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, W, H, 0, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (java.nio.ByteBuffer)null);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         fbo = GL30.glGenFramebuffers();
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
         vbo = GL15.glGenBuffers();
         staging = BufferUtils.createFloatBuffer(MAX * 9 * 6 * 8);
      }
      GL11.glPushAttrib(GL11.GL_VIEWPORT_BIT | GL11.GL_COLOR_BUFFER_BIT);
      try {
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GL11.glViewport(0, 0, W, H);
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_DEPTH_TEST);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDisable(GL11.GL_CULL_FACE);
         GL11.glColorMask(true, true, true, true);
         GL11.glClearColor(0F, 0F, 0F, 0F);
         GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
         GL11.glEnable(GL11.GL_BLEND);
         GL14.glBlendEquation(GL14.GL_FUNC_ADD);
         GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
         GL20.glUseProgram(tileProgram);
         staging.clear();
         int[] first = new int[f.n + 1];
         int vertices = 0;
         for (int i = 0; i < f.n; i++) {
            first[i] = vertices;
            int p = i * FLOATS;
            float x0 = f.v[p] / f.tileW, y0 = f.v[p + 1] / f.tileH, w = f.v[p + 2] / f.tileW, h = f.v[p + 3] / f.tileH;
            Texture t = f.textures[i];
            for (int cy = -1; cy <= 1; cy++) { // the copies that reach over the tile's edges
               for (int cx = -1; cx <= 1; cx++) {
                  float x = x0 + cx, y = y0 + cy;
                  if (x >= 1F || y >= 1F || x + w <= 0F || y + h <= 0F) {
                     continue;
                  }
                  corner(x, y, t.getXStart(), t.getYStart(), f.v, p);
                  corner(x + w, y, t.getXEnd(), t.getYStart(), f.v, p);
                  corner(x + w, y + h, t.getXEnd(), t.getYEnd(), f.v, p);
                  corner(x, y, t.getXStart(), t.getYStart(), f.v, p);
                  corner(x + w, y + h, t.getXEnd(), t.getYEnd(), f.v, p);
                  corner(x, y + h, t.getXStart(), t.getYEnd(), f.v, p);
                  vertices += 6;
               }
            }
         }
         first[f.n] = vertices;
         staging.flip();
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
         GL15.glBufferData(GL15.GL_ARRAY_BUFFER, staging, GL15.GL_STREAM_DRAW);
         GL20.glEnableVertexAttribArray(0);
         GL20.glEnableVertexAttribArray(1);
         for (int i = 2; i < 5; i++) {
            GL20.glDisableVertexAttribArray(i);
         }
         GL20.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 32, 0L);
         GL20.glVertexAttribPointer(1, 4, GL11.GL_FLOAT, false, 32, 16L);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         for (int i = 0; i < f.n; i++) {
            if (first[i + 1] > first[i]) {
               f.textures[i].getTextureId().bind();
               GL11.glDrawArrays(GL11.GL_TRIANGLES, first[i], first[i + 1] - first[i]);
            }
         }
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         for (int i = 0; i < 5; i++) {
            GL20.glEnableVertexAttribArray(i);
         }
      } finally {
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, TextureFBO.lastID);
         GL11.glPopAttrib();
      }
   }

   private static void corner(float x, float y, float u, float v, float[] f, int p) {
      staging.put(x).put(y).put(u).put(v).put(f[p + 4]).put(f[p + 5]).put(f[p + 6]).put(f[p + 7]);
   }
}
