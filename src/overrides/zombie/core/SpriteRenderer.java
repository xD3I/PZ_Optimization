package zombie.core;

import imgui.ImDrawData;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import zombie.UsedFromLua;
import zombie.asset.Asset;
import zombie.core.Styles.AbstractStyle;
import zombie.core.Styles.AdditiveStyle;
import zombie.core.Styles.AlphaOp;
import zombie.core.Styles.LightingStyle;
import zombie.core.Styles.Style;
import zombie.core.Styles.TransparentStyle;
import zombie.core.VBO.GLVertexBufferObject;
import zombie.core.math.PZMath;
import zombie.core.opengl.GLState;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.opengl.RenderThread;
import zombie.core.opengl.Shader;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.profiling.AbstractPerformanceProfileProbe;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.skinnedmodel.ModelManager.ModelSlot;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.sprite.SpriteRendererStates;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureAssetManager;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.core.textures.TextureDraw.GenericDrawer;
import zombie.core.textures.TextureDraw.Type;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.iso.IsoPuddles;
import zombie.iso.PlayerCamera;
import zombie.iso.weather.fx.WeatherFxMask;
import zombie.ui.UIManager;
import zombie.util.list.PZArrayUtil;
import zombie.worldMap.WorldMapImages;

@UsedFromLua
public final class SpriteRenderer {
   public static final SpriteRenderer instance = new SpriteRenderer();
   static final int TEXTURE0_COORD_OFFSET = 8;
   static final int COLOR_OFFSET = 16;
   static final int TEXTURE1_COORD_OFFSET = 20;
   static final int TEXTURE2_COORD_OFFSET = 28;
   static final int VERTEX_SIZE = 36;
   public static final SpriteRenderer.RingBuffer ringBuffer = new SpriteRenderer.RingBuffer();
   public static final int NUM_RENDER_STATES = 3;
   public final SpriteRendererStates states = new SpriteRendererStates();
   private volatile boolean waitingForRenderState;
   public static boolean glBlendfuncEnabled = true;
   private final PerformanceProfileProbe buildStateDrawBuffer = new PerformanceProfileProbe("buildStateDrawBuffer");
   private final PerformanceProfileProbe buildStateUiDrawBuffer = new PerformanceProfileProbe("buildStateUIDrawBuffer(UI)");
   private static long waitTime;
   private final PerformanceProfileProbe waitForReadyState = new PerformanceProfileProbe("waitForReadyState");
   private final PerformanceProfileProbe waitForReadySlotToOpen = new PerformanceProfileProbe("waitForReadySlotToOpen");

   public void create() {
      ringBuffer.create();
   }

   public void clearSprites() {
      this.states.getPopulating().clear();
   }

   public void glDepthMask(boolean b) {
      this.states.getPopulatingActiveState().glDepthMask(b);
   }

   public void renderflipped(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      this.states.getPopulatingActiveState().renderflipped(tex, x, y, width, height, r, g, b, a, texdModifier);
   }

   public void drawModel(ModelSlot model) {
      this.states.getPopulatingActiveState().drawModel(model);
   }

   public void renderQueued() {
      this.states.getPopulatingActiveState().renderQueued();
   }

   public void beginProfile(PerformanceProfileProbe probe) {
      this.states.getPopulatingActiveState().beginProfile(probe);
   }

   public void endProfile(PerformanceProfileProbe probe) {
      this.states.getPopulatingActiveState().endProfile(probe);
   }

   public void drawSkyBox(Shader shader, int playerIndex, int apiId, int bufferId) {
      this.states.getPopulatingActiveState().drawSkyBox(shader, playerIndex, apiId, bufferId);
   }

   public void drawWater(Shader shader, int playerIndex, int firstSquare, int numSquares, boolean bShore) {
      this.states.getPopulatingActiveState().drawWater(shader, playerIndex, firstSquare, numSquares, bShore);
   }

   public void drawPuddles(int playerIndex, int z, int firstSquare, int numSquares) {
      this.states.getPopulatingActiveState().drawPuddles(playerIndex, z, firstSquare, numSquares);
   }

   public void drawParticles(int playerIndex, int var1, int var2) {
      this.states.getPopulatingActiveState().drawParticles(playerIndex, var1, var2);
   }

   public TextureDraw drawGeneric(GenericDrawer gd) {
      return this.states.getPopulatingActiveState().drawGeneric(gd);
   }

   public void glDisable(int a) {
      this.states.getPopulatingActiveState().glDisable(a);
   }

   public void glEnable(int a) {
      this.states.getPopulatingActiveState().glEnable(a);
   }

   public void NewFrame() {
      this.states.getPopulatingActiveState().NewFrame();
   }

   public void glDepthFunc(int a) {
      this.states.getPopulatingActiveState().glDepthFunc(a);
   }

   public void glStencilMask(int a) {
      this.states.getPopulatingActiveState().glStencilMask(a);
   }

   public void glClear(int a) {
      this.states.getPopulatingActiveState().glClear(a);
   }

   public void glBindFramebuffer(int binding, int fbo) {
      this.states.getPopulatingActiveState().glBindFramebuffer(binding, fbo);
   }

   public void glClearColor(int r, int g, int b, int a) {
      this.states.getPopulatingActiveState().glClearColor(r, g, b, a);
   }

   public void glClearDepth(float d) {
      this.states.getPopulatingActiveState().glClearDepth(d);
   }

   public void glStencilFunc(int a, int b, int c) {
      this.states.getPopulatingActiveState().glStencilFunc(a, b, c);
   }

   public void glStencilOp(int a, int b, int c) {
      this.states.getPopulatingActiveState().glStencilOp(a, b, c);
   }

   public void glColorMask(int a, int b, int c, int d) {
      this.states.getPopulatingActiveState().glColorMask(a, b, c, d);
   }

   public void glAlphaFunc(int a, float b) {
      this.states.getPopulatingActiveState().glAlphaFunc(a, b);
   }

   public void glBlendFunc(int a, int b) {
      this.states.getPopulatingActiveState().glBlendFunc(a, b);
   }

   public void glBlendFuncSeparate(int a, int b, int c, int d) {
      this.states.getPopulatingActiveState().glBlendFuncSeparate(a, b, c, d);
   }

   public void glBlendEquation(int a) {
      this.states.getPopulatingActiveState().glBlendEquation(a);
   }

   public void render(
      Texture tex,
      double x1,
      double y1,
      double x2,
      double y2,
      double x3,
      double y3,
      double x4,
      double y4,
      float r,
      float g,
      float b,
      float a,
      Consumer<TextureDraw> texdModifier
   ) {
      this.states.getPopulatingActiveState().render(tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a, texdModifier);
   }

   public void render(
      Texture tex,
      double x1,
      double y1,
      double x2,
      double y2,
      double x3,
      double y3,
      double x4,
      double y4,
      float r1,
      float g1,
      float b1,
      float a1,
      float r2,
      float g2,
      float b2,
      float a2,
      float r3,
      float g3,
      float b3,
      float a3,
      float r4,
      float g4,
      float b4,
      float a4,
      Consumer<TextureDraw> texdModifier
   ) {
      this.states
         .getPopulatingActiveState()
         .render(tex, x1, y1, x2, y2, x3, y3, x4, y4, r1, g1, b1, a1, r2, g2, b2, a2, r3, g3, b3, a3, r4, g4, b4, a4, texdModifier);
   }

   public void render(
      Texture tex,
      double x1,
      double y1,
      double x2,
      double y2,
      double x3,
      double y3,
      double x4,
      double y4,
      double u1,
      double v1,
      double u2,
      double v2,
      double u3,
      double v3,
      double u4,
      double v4,
      float r,
      float g,
      float b,
      float a
   ) {
      this.states.getPopulatingActiveState().render(tex, x1, y1, x2, y2, x3, y3, x4, y4, u1, v1, u2, v2, u3, v3, u4, v4, r, g, b, a);
   }

   public void renderdebug(
      Texture tex,
      float x1,
      float y1,
      float x2,
      float y2,
      float x3,
      float y3,
      float x4,
      float y4,
      float r1,
      float g1,
      float b1,
      float a1,
      float r2,
      float g2,
      float b2,
      float a2,
      float r3,
      float g3,
      float b3,
      float a3,
      float r4,
      float g4,
      float b4,
      float a4,
      Consumer<TextureDraw> texdModifier
   ) {
      this.states
         .getPopulatingActiveState()
         .renderdebug(tex, x1, y1, x2, y2, x3, y3, x4, y4, r1, g1, b1, a1, r2, g2, b2, a2, r3, g3, b3, a3, r4, g4, b4, a4, texdModifier);
   }

   public void renderline(Texture tex, int x1, int y1, int x2, int y2, float r, float g, float b, float a, float thickness) {
      this.states.getPopulatingActiveState().renderline(tex, x1, y1, x2, y2, r, g, b, a, thickness);
   }

   public void renderline(Texture tex, int x1, int y1, int x2, int y2, float r, float g, float b, float a) {
      this.states.getPopulatingActiveState().renderline(tex, x1, y1, x2, y2, r, g, b, a);
   }

   public void renderlinef(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, int thickness) {
      this.states.getPopulatingActiveState().renderlinef(tex, x1, y1, x2, y2, r, g, b, a, thickness);
   }

   public void renderlinef(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, float baseThickness, float topThickness) {
      this.states.getPopulatingActiveState().renderlinef(tex, x1, y1, x2, y2, r, g, b, a, baseThickness, topThickness);
   }

   public void render(Texture tex, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int c1, int c2, int c3, int c4) {
      this.states.getPopulatingActiveState().render(tex, x1, y1, x2, y2, x3, y3, x4, y4, c1, c2, c3, c4);
   }

   public void render(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      if (!WeatherFxMask.isRenderingMask()) {
         this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, texdModifier);
      } else {
         float x1 = PZMath.floor(x);
         float y1 = PZMath.floor(y);
         float x2 = PZMath.ceil(x + width);
         float y2 = PZMath.ceil(y + height);
         this.states.getPopulatingActiveState().render(tex, x1, y1, x2 - x1, y2 - y1, r, g, b, a, texdModifier);
      }
   }

   public void render(
      Texture tex, Texture tex2, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier
   ) {
      if (!WeatherFxMask.isRenderingMask()) {
         this.states.getPopulatingActiveState().render(tex, tex2, x, y, width, height, r, g, b, a, texdModifier);
      } else {
         float x1 = PZMath.floor(x);
         float y1 = PZMath.floor(y);
         float x2 = PZMath.ceil(x + width);
         float y2 = PZMath.ceil(y + height);
         this.states.getPopulatingActiveState().render(tex, tex2, x1, y1, x2 - x1, y2 - y1, r, g, b, a, texdModifier);
      }
   }

   public void renderi(Texture tex, int x, int y, int width, int height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, texdModifier);
   }

   public void renderClamped(
      Texture tex,
      int x,
      int y,
      int width,
      int height,
      int clampMinX,
      int clampMinY,
      int clampWidth,
      int clampHeight,
      float r,
      float g,
      float b,
      float a,
      Consumer<TextureDraw> texdModifier
   ) {
      int x1 = PZMath.clamp(x, clampMinX, clampMinX + clampWidth);
      int y1 = PZMath.clamp(y, clampMinY, clampMinY + clampHeight);
      int x2 = PZMath.clamp(x + width, clampMinX, clampMinX + clampWidth);
      int y2 = PZMath.clamp(y + height, clampMinY, clampMinY + clampHeight);
      if (x1 != x2 && y1 != y2) {
         int dx1 = x1 - x;
         int dx2 = x + width - x2;
         int dy1 = y1 - y;
         int dy2 = y + height - y2;
         if (dx1 == 0 && dx2 == 0 && dy1 == 0 && dy2 == 0) {
            this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, texdModifier);
         } else {
            float u0 = 0.0F;
            float v0 = 0.0F;
            float u1 = 1.0F;
            float v1 = 1.0F;
            if (tex != null) {
               u0 = (float)dx1 / width;
               v0 = (float)dy1 / height;
               u1 = (float)(width - dx2) / width;
               v1 = (float)(height - dy2) / height;
               float uSpan = tex.getXEnd() - tex.getXStart();
               float vSpan = tex.getYEnd() - tex.getYStart();
               u0 = tex.getXStart() + u0 * uSpan;
               u1 = tex.getXStart() + u1 * uSpan;
               v0 = tex.getYStart() + v0 * vSpan;
               v1 = tex.getYStart() + v1 * vSpan;
            }

            x = x1;
            y = y1;
            width = x2 - x1;
            height = y2 - y1;
            this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, u0, v0, u1, v0, u1, v1, u0, v1, texdModifier);
         }
      }
   }

   public void renderRect(int x, int y, int width, int height, float r, float g, float b, float a) {
      this.states.getPopulatingActiveState().renderRect(x, y, width, height, r, g, b, a);
   }

   public void renderPoly(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) {
      this.states.getPopulatingActiveState().renderPoly(x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a);
   }

   public void renderPoly(Texture tex, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) {
      this.states.getPopulatingActiveState().renderPoly(tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a);
   }

   public void renderPoly(
      Texture tex,
      float x1,
      float y1,
      float x2,
      float y2,
      float x3,
      float y3,
      float x4,
      float y4,
      float r,
      float g,
      float b,
      float a,
      float u1,
      float v1,
      float u2,
      float v2,
      float u3,
      float v3,
      float u4,
      float v4
   ) {
      this.states.getPopulatingActiveState().renderPoly(tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a, u1, v1, u2, v2, u3, v3, u4, v4);
   }

   public void render(
      Texture tex,
      float x,
      float y,
      float width,
      float height,
      float r,
      float g,
      float b,
      float a,
      float u1,
      float v1,
      float u2,
      float v2,
      float u3,
      float v3,
      float u4,
      float v4
   ) {
      this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, u1, v1, u2, v2, u3, v3, u4, v4, null);
   }

   public void render(
      Texture tex,
      float x,
      float y,
      float width,
      float height,
      float r,
      float g,
      float b,
      float a,
      float u1,
      float v1,
      float u2,
      float v2,
      float u3,
      float v3,
      float u4,
      float v4,
      Consumer<TextureDraw> texdModifier
   ) {
      this.states.getPopulatingActiveState().render(tex, x, y, width, height, r, g, b, a, u1, v1, u2, v2, u3, v3, u4, v4, texdModifier);
   }

   private void buildDrawBuffer(TextureDraw[] sprites, Style[] styles, int numSprites) {
      TextureDraw lastSprite = null;

      for (int i = 0; i < numSprites; i++) {
         TextureDraw sprite = sprites[i];
         Style style = styles[i];
         if (pzopt.Cull.BAKE_CENSUS) { // pzopt: devCullBakeCensus, the bake's sprites in submission order
            pzopt.Cull.bakeSprite(sprite); // pzopt
         } // pzopt
         ringBuffer.add(sprite, lastSprite, style);
         lastSprite = sprite;
      }
   }

   public void prePopulating() {
      long pzoptT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
      this.states.getPopulating().prePopulating();
      pzopt.GtAb.end(pzopt.GtAb.S_PREPOP, pzoptT); // pzopt
   }

   public void postRender() {
      SpriteRenderState renderState = this.states.getRendering();
      if (renderState.numSprites == 0 && renderState.stateUi.numSprites == 0) {
         renderState.onRendered();
      } else {
         TextureFBO.reset();
         IsoPuddles.VBOs.startFrame();
         GLStateRenderThread.startFrame();
         AbstractPerformanceProfileProbe var2 = this.buildStateUiDrawBuffer.profile();

         try {
            this.buildStateUIDrawBuffer(renderState);
         } catch (Throwable var8) {
            if (var2 != null) {
               try {
                  var2.close();
               } catch (Throwable var6) {
                  var8.addSuppressed(var6);
               }
            }

            throw var8;
         }

         if (var2 != null) {
            var2.close();
         }

         if (!UIManager.useUiFbo) {
            WorldMapImages.startFrame();
         }

         var2 = this.buildStateDrawBuffer.profile();

         try {
            this.buildStateDrawBuffer(renderState);
         } catch (Throwable var7) {
            if (var2 != null) {
               try {
                  var2.close();
               } catch (Throwable var5) {
                  var7.addSuppressed(var5);
               }
            }

            throw var7;
         }

         if (var2 != null) {
            var2.close();
         }

         if (!UIManager.useUiFbo) {
            WorldMapImages.endFrame();
         }

         renderState.onRendered();
         Core.getInstance().setLastRenderedFBO(renderState.fbo);
         this.notifyRenderStateQueue();
      }
   }

   private void buildStateDrawBuffer(SpriteRenderState renderState) {
      long pzoptT = pzopt.RingStats.begin(false); // pzopt: instrumented runs, the vertex path's cost (pzopt.RingStats)
      ringBuffer.begin();
      this.buildDrawBuffer(renderState.sprite, renderState.style, renderState.numSprites);
      ringBuffer.render();
      pzopt.RingStats.end(false, pzoptT); // pzopt
   }

   private void buildStateUIDrawBuffer(SpriteRenderState renderState) {
      if (renderState.stateUi.numSprites > 0) {
         WorldMapImages.startFrame();
         long pzoptT = pzopt.RingStats.begin(true); // pzopt: instrumented runs, the vertex path's cost (pzopt.RingStats)
         ringBuffer.begin();
         renderState.stateUi.active = true;
         this.buildDrawBuffer(renderState.stateUi.sprite, renderState.stateUi.style, renderState.stateUi.numSprites);
         ringBuffer.render();
         pzopt.RingStats.end(true, pzoptT); // pzopt
         WorldMapImages.endFrame();
      }

      renderState.stateUi.active = false;
   }

   public void notifyRenderStateQueue() {
      synchronized (this.states) {
         pzopt.WaitStats.notified(); // pzopt: devWaitStats (gtw-fanout follow-up), the render thread's notify time
         this.states.notifyAll();
      }
   }

   public void glBuffer(int i, int p) {
      this.states.getPopulatingActiveState().glBuffer(i, p);
   }

   public void glDoStartFrame(int w, int h, float zoom, int player) {
      this.states.getPopulatingActiveState().glDoStartFrame(w, h, zoom, player);
   }

   public void FBORenderChunkStart(int index, boolean bClear) {
      if (bClear && pzopt.CamCull.ON) pzopt.CamCull.bakeStart(index); // pzopt: zombieCameraCull, a clearing bake makes the texture's depth grid stale
      if (pzopt.BakeSame.ON) pzopt.BakeSame.drawnInto(index, bClear); // pzopt: bakeSkipSame, what the texture held is gone from here on
      this.states.getPopulatingActiveState().FBORenderChunkStart(index, bClear);
   }

   public void FBORenderChunkEnd() {
      this.states.getPopulatingActiveState().FBORenderChunkEnd();
   }

   public void glDoStartFrame(int w, int h, float zoom, int player, boolean isTextFrame) {
      this.states.getPopulatingActiveState().glDoStartFrame(w, h, zoom, player, isTextFrame);
   }

   public void glDoStartFrameFlipY(int w, int h, float zoom, int player) {
      this.states.getPopulatingActiveState().glDoStartFrameFlipY(w, h, zoom, player);
   }

   public void glDoStartFrameNoZoom(int w, int h, float zoom, int player) {
      this.states.getPopulatingActiveState().glDoStartFrameNoZoom(w, h, zoom, player);
   }

   public void glDoStartFrameFx(int w, int h, int player) {
      this.states.getPopulatingActiveState().glDoStartFrameFx(w, h, player);
   }

   public void glIgnoreStyles(boolean b) {
      this.states.getPopulatingActiveState().glIgnoreStyles(b);
   }

   public void glDoEndFrame() {
      this.states.getPopulatingActiveState().glDoEndFrame();
   }

   public void pushIsoView(float ox, float oy, float oz, float useangle, boolean vehicle) {
      this.states.getPopulatingActiveState().pushIsoView(ox, oy, oz, useangle, vehicle);
   }

   public void popIsoView() {
      this.states.getPopulatingActiveState().popIsoView();
   }

   public void glDoEndFrameFx(int player) {
      this.states.getPopulatingActiveState().glDoEndFrameFx(player);
   }

   public void doCoreIntParam(int id, float val) {
      this.states.getPopulatingActiveState().doCoreIntParam(id, val);
   }

   public void glTexParameteri(int a, int b, int c) {
      this.states.getPopulatingActiveState().glTexParameteri(a, b, c);
   }

   public void StartShader(int iD, int playerIndex) {
      this.states.getPopulatingActiveState().StartShader(iD, playerIndex);
   }

   public void StartShader(int iD, int playerIndex, ShaderUniformSetter uniforms) {
      this.states.getPopulatingActiveState().StartShader(iD, playerIndex, uniforms);
   }

   public void EndShader() {
      this.states.getPopulatingActiveState().EndShader();
   }

   public void setCutawayTexture(Texture tex, int x, int y, int w, int h) {
      this.states.getPopulatingActiveState().setCutawayTexture(tex, x, y, w, h);
   }

   public void clearCutawayTexture() {
      this.states.getPopulatingActiveState().clearCutawayTexture();
   }

   public void setCutawayTexture2(Texture tex, int x, int y, int w, int h) {
      this.states.getPopulatingActiveState().setCutawayTexture2(tex, x, y, w, h);
   }

   public void setUseVertColorsArray(byte whichShader, int c0, int c1, int c2, int c3) {
      this.states.getPopulatingActiveState().setUseVertColorsArray(whichShader, c0, c1, c2, c3);
   }

   public void clearUseVertColorsArray() {
      this.states.getPopulatingActiveState().clearUseVertColorsArray();
   }

   public void setExtraWallShaderParams(SpriteRenderer.WallShaderTexRender wallTexRender) {
      this.states.getPopulatingActiveState().setExtraWallShaderParams(wallTexRender);
   }

   public void ShaderUpdate1i(int shaderID, int uniform, int uniformValue) {
      this.states.getPopulatingActiveState().ShaderUpdate1i(shaderID, uniform, uniformValue);
   }

   public void ShaderUpdate1f(int shaderID, int uniform, float uniformValue) {
      this.states.getPopulatingActiveState().ShaderUpdate1f(shaderID, uniform, uniformValue);
   }

   public void ShaderUpdate2f(int shaderID, int uniform, float value1, float value2) {
      this.states.getPopulatingActiveState().ShaderUpdate2f(shaderID, uniform, value1, value2);
   }

   public void ShaderUpdate3f(int shaderID, int uniform, float value1, float value2, float value3) {
      this.states.getPopulatingActiveState().ShaderUpdate3f(shaderID, uniform, value1, value2, value3);
   }

   public void ShaderUpdate4f(int shaderID, int uniform, float value1, float value2, float value3, float value4) {
      this.states.getPopulatingActiveState().ShaderUpdate4f(shaderID, uniform, value1, value2, value3, value4);
   }

   public void glLoadIdentity() {
      this.states.getPopulatingActiveState().glLoadIdentity();
   }

   public void glGenerateMipMaps(int a) {
      this.states.getPopulatingActiveState().glGenerateMipMaps(a);
   }

   public void glBind(int a) {
      this.states.getPopulatingActiveState().glBind(a);
   }

   public void releaseFBORenderChunkLock() {
      this.states.getPopulatingActiveState().releaseFBORenderChunkLock();
   }

   public void glViewport(int x, int y, int width, int height) {
      this.states.getPopulatingActiveState().glViewport(x, y, width, height);
   }

   public void render(ImDrawData drawData) {
      this.states.getPopulatingActiveState().render(drawData);
   }

   public void startOffscreenUI() {
      this.states.getPopulating().stateUi.active = true;
      this.states.getPopulating().stateUi.defaultStyle = TransparentStyle.instance;
      GLState.startFrame();
   }

   public void stopOffscreenUI() {
      this.states.getPopulating().stateUi.active = false;
   }

   public static long getWaitTime() {
      return waitTime;
   }

   public void pushFrameDown() {
      synchronized (this.states) {
         long startTime = System.nanoTime();
         AbstractPerformanceProfileProbe var4 = this.waitForReadySlotToOpen.profile();

         try {
            long pzoptT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
            long pzoptW = pzopt.WaitStats.ON ? System.nanoTime() : 0L; // pzopt: devWaitStats (gtw-fanout follow-up)
            this.waitForReadySlotToOpen();
            pzopt.WaitStats.handoff(pzoptW); // pzopt: devWaitStats, the hand-off's wait and wake latency
            pzopt.GtAb.end(pzopt.GtAb.S_HANDOFF, pzoptT); // pzopt
         } catch (Throwable var9) {
            if (var4 != null) {
               try {
                  var4.close();
               } catch (Throwable var8) {
                  var9.addSuppressed(var8);
               }
            }

            throw var9;
         }

         if (var4 != null) {
            var4.close();
         }

         waitTime = System.nanoTime() - startTime;
         if (pzopt.DrawCensus.ON) pzopt.DrawCensus.frame(this.states.getPopulating()); // pzopt: devDrawCensus
         this.states.movePopulatingToReady();
         this.notifyRenderStateQueue();
      }
   }

   public SpriteRenderState acquireStateForRendering(BooleanSupplier waitCallback) {
      synchronized (this.states) {
         AbstractPerformanceProfileProbe var3 = this.waitForReadyState.profile();

         Object var4;
         label49: {
            try {
               if (!this.waitForReadyState(waitCallback)) {
                  var4 = null;
                  break label49;
               }
            } catch (Throwable var8) {
               if (var3 != null) {
                  try {
                     var3.close();
                  } catch (Throwable var7) {
                     var8.addSuppressed(var7);
                  }
               }

               throw var8;
            }

            if (var3 != null) {
               var3.close();
            }

            this.states.moveReadyToRendering();
            this.notifyRenderStateQueue();
            return this.states.getRendering();
         }

         if (var3 != null) {
            var3.close();
         }

         return (SpriteRenderState)var4;
      }
   }

   private boolean waitForReadyState(BooleanSupplier waitCallback) {
      if (RenderThread.isRunning() && this.states.getReady() == null) {
         if (!RenderThread.isWaitForRenderState() && !this.isWaitingForRenderState()) {
            return false;
         }

         while (this.states.getReady() == null) {
            try {
               if (!waitCallback.getAsBoolean()) {
                  return false;
               }

               this.states.wait();
            } catch (InterruptedException var3) {
            }
         }

         return true;
      } else {
         return true;
      }
   }

   private void waitForReadySlotToOpen() {
      if (this.states.getReady() != null && RenderThread.isRunning()) {
         this.waitingForRenderState = true;

         while (this.states.getReady() != null) {
            try {
               this.states.wait();
            } catch (InterruptedException var2) {
            }
         }

         this.waitingForRenderState = false;
      }
   }

   public int getMainStateIndex() {
      return this.states.getPopulatingActiveState().index;
   }

   public int getRenderStateIndex() {
      return this.states.getRenderingActiveState().index;
   }

   public boolean getDoAdditive() {
      return this.states.getPopulatingActiveState().defaultStyle == AdditiveStyle.instance;
   }

   public void setDefaultStyle(AbstractStyle style) {
      this.states.getPopulatingActiveState().defaultStyle = style;
   }

   public void setDoAdditive(boolean bDoAdditive) {
      this.states.getPopulatingActiveState().defaultStyle = (AbstractStyle)(bDoAdditive ? AdditiveStyle.instance : TransparentStyle.instance);
   }

   public void initFromIsoCamera(int nPlayer) {
      this.states.getPopulating().playerCamera[nPlayer].initFromIsoCamera(nPlayer);
   }

   public void setRenderingPlayerIndex(int player) {
      this.states.getRendering().playerIndex = player;
   }

   public int getRenderingPlayerIndex() {
      return this.states.getRendering().playerIndex;
   }

   public PlayerCamera getRenderingPlayerCamera(int userId) {
      return this.states.getRendering().playerCamera[userId];
   }

   public SpriteRenderState getRenderingState() {
      return this.states.getRendering();
   }

   public SpriteRenderState getPopulatingState() {
      return this.states.getPopulating();
   }

   public boolean isMaxZoomLevel() {
      return this.getPlayerZoomLevel() >= this.getPlayerMaxZoom();
   }

   public boolean isMinZoomLevel() {
      return this.getPlayerZoomLevel() <= this.getPlayerMinZoom();
   }

   public float getPlayerZoomLevel() {
      SpriteRenderState renderingState = this.states.getRendering();
      int userId = renderingState.playerIndex;
      return renderingState.zoomLevel[userId];
   }

   public float getPlayerMaxZoom() {
      SpriteRenderState renderingState = this.states.getRendering();
      return renderingState.maxZoomLevel;
   }

   public float getPlayerMinZoom() {
      SpriteRenderState renderingState = this.states.getRendering();
      return renderingState.minZoomLevel;
   }

   public boolean isWaitingForRenderState() {
      return this.waitingForRenderState;
   }

   public static final class RingBuffer {
      GLVertexBufferObject[] vbo;
      GLVertexBufferObject[] ibo;
      long bufferSize;
      long bufferSizeInVertices;
      long indexBufferSize;
      int numBuffers;
      int sequence = -1;
      int mark = -1;
      FloatBuffer currentVertices;
      ShortBuffer currentIndices;
      FloatBuffer[] vertices;
      ByteBuffer[] verticesBytes;
      ShortBuffer[] indices;
      ByteBuffer[] indicesBytes;
      Texture lastRenderedTexture0;
      Texture currentTexture0;
      Texture lastRenderedTexture1;
      Texture currentTexture1;
      Texture lastRenderedTexture2;
      Texture currentTexture2;
      boolean shaderChangedTexture1;
      byte lastUseAttribArray;
      byte currentUseAttribArray;
      Style lastRenderedStyle;
      Style currentStyle;
      SpriteRenderer.RingBuffer.StateRun[] stateRun;
      public boolean restoreVbos;
      public boolean restoreBoundTextures;
      int vertexCursor;
      int indexCursor;
      int numRuns;
      private TextureDraw[] pzoptOps = pzopt.Ds.RING_OPS ? new TextureDraw[4096] : null; // pzopt: dsRingOps, this buffer's commands between sprites, in order; a run holds a range of it
      private int pzoptOpCursor; // pzopt: dsRingOps
      private boolean pzoptFlatOps; // pzopt: dsRingOps, this frame's form (render thread, latched in begin)
      SpriteRenderer.RingBuffer.StateRun currentRun;
      public static boolean ignoreStyles;
      final PerformanceProfileProbe drawRangleElements = new PerformanceProfileProbe("Render Style");
      boolean pzoptShared; // pzopt: ringSharedIndex, this frame draws through the static index buffer (pzopt.RingIndex)
      int pzoptPad; // pzopt: devRingPad, extra floats a vertex this frame
      boolean pzoptSplit; // pzopt: devRingSplit, every sprite quad its own draw this frame

      RingBuffer() {
      }

      void create() {
         GL20.glEnableVertexAttribArray(0);
         GL20.glEnableVertexAttribArray(1);
         GL20.glEnableVertexAttribArray(2);
         GL20.glEnableVertexAttribArray(3);
         GL20.glEnableVertexAttribArray(4);
         this.bufferSize = Core.debug ? 262144L : 65536L;
         this.numBuffers = Core.debug ? 256 : 128;
         this.bufferSizeInVertices = this.bufferSize / 36L;
         this.indexBufferSize = this.bufferSizeInVertices * 3L;
         this.vertices = new FloatBuffer[this.numBuffers];
         this.verticesBytes = new ByteBuffer[this.numBuffers];
         this.indices = new ShortBuffer[this.numBuffers];
         this.indicesBytes = new ByteBuffer[this.numBuffers];
         this.stateRun = new SpriteRenderer.RingBuffer.StateRun[5000];

         for (int n = 0; n < 5000; n++) {
            this.stateRun[n] = new SpriteRenderer.RingBuffer.StateRun();
         }

         this.vbo = new GLVertexBufferObject[this.numBuffers];
         this.ibo = new GLVertexBufferObject[this.numBuffers];

         for (int i = 0; i < this.numBuffers; i++) {
            this.vbo[i] = new GLVertexBufferObject(this.bufferSize, GLVertexBufferObject.funcs.GL_ARRAY_BUFFER(), GLVertexBufferObject.funcs.GL_STREAM_DRAW());
            this.vbo[i].create();
            this.ibo[i] = new GLVertexBufferObject(
               this.indexBufferSize, GLVertexBufferObject.funcs.GL_ELEMENT_ARRAY_BUFFER(), GLVertexBufferObject.funcs.GL_STREAM_DRAW()
            );
            this.ibo[i].create();
         }
      }

      /** pzopt: B2, the usual quad (texture 0 only, not flipped) written straight; the rest through the general writer. */
      void pzoptBr2_add(TextureDraw draw, TextureDraw prevDraw, Style newStyle) { // pzopt
         if (newStyle == null) { // pzopt
            return; // pzopt
         } // pzopt
         if (this.pzoptShared || this.pzoptPad != 0) { // pzopt
            this.pzoptAdd(draw, prevDraw, newStyle); // pzopt
            return; // pzopt
         } // pzopt
         if (this.vertexCursor + 4 > this.bufferSizeInVertices || this.indexCursor + 6 > this.indexBufferSize) { // pzopt
            SpriteRenderer.ringBuffer.render(); // pzopt
            SpriteRenderer.ringBuffer.next(); // pzopt
         } // pzopt
         if (!this.prepareCurrentRun(draw, prevDraw, newStyle)) { // pzopt
            return; // pzopt
         } // pzopt
         FloatBuffer floats = this.currentVertices; // pzopt
         if (draw.tex != null && draw.tex1 == null && draw.tex2 == null && !draw.flipped) { // pzopt
            float a = draw.pzoptVD ? draw.pzoptVDFront : 0.0F, b = draw.pzoptVD ? draw.pzoptVDFar : 0.0F; // pzopt
            floats.put(draw.x0).put(draw.y0).put(draw.u0).put(draw.v0).put(Float.intBitsToFloat(draw.getColor(0))).put(0.0F).put(0.0F).put(a).put(b); // pzopt
            floats.put(draw.x1).put(draw.y1).put(draw.u1).put(draw.v1).put(Float.intBitsToFloat(draw.getColor(1))).put(0.0F).put(0.0F).put(a).put(b); // pzopt
            floats.put(draw.x2).put(draw.y2).put(draw.u2).put(draw.v2).put(Float.intBitsToFloat(draw.getColor(2))).put(0.0F).put(0.0F).put(a).put(b); // pzopt
            floats.put(draw.x3).put(draw.y3).put(draw.u3).put(draw.v3).put(Float.intBitsToFloat(draw.getColor(3))).put(0.0F).put(0.0F).put(a).put(b); // pzopt
         } else { // pzopt
            pzoptBr2Quad(floats, draw); // pzopt
         } // pzopt
         if (draw.getColor(0) == draw.getColor(2)) { // pzopt
            this.currentIndices.put((short)this.vertexCursor); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)this.vertexCursor); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
         } else { // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 0)); // pzopt
         } // pzopt

         this.indexCursor += 6; // pzopt
         this.vertexCursor += 4; // pzopt
         this.currentRun.endIndex += 6; // pzopt
         this.currentRun.length += 4; // pzopt
      } // pzopt

      private static void pzoptBr2Quad(FloatBuffer floats, TextureDraw draw) { // pzopt
         boolean hasTex = draw.tex != null, t1 = draw.tex1 != null, t2 = draw.tex2 != null, flipped = draw.flipped; // pzopt
         float vdA = draw.pzoptVD ? draw.pzoptVDFront : 0.0F, vdB = draw.pzoptVD ? draw.pzoptVDFar : 0.0F; // pzopt
         pzoptBr2Vertex(floats, draw.x0, draw.y0, hasTex ? (flipped ? draw.u1 : draw.u0) : 0.0F, hasTex ? draw.v0 : 0.0F, draw.getColor(0), // pzopt
            t1 ? draw.tex1U0 : 0.0F, t1 ? draw.tex1V0 : 0.0F, t2 ? draw.tex2U0 : vdA, t2 ? draw.tex2V0 : vdB); // pzopt
         pzoptBr2Vertex(floats, draw.x1, draw.y1, hasTex ? (flipped ? draw.u0 : draw.u1) : 0.0F, hasTex ? draw.v1 : 0.0F, draw.getColor(1), // pzopt
            t1 ? draw.tex1U1 : 0.0F, t1 ? draw.tex1V1 : 0.0F, t2 ? draw.tex2U1 : vdA, t2 ? draw.tex2V1 : vdB); // pzopt
         pzoptBr2Vertex(floats, draw.x2, draw.y2, hasTex ? (flipped ? draw.u3 : draw.u2) : 0.0F, hasTex ? draw.v2 : 0.0F, draw.getColor(2), // pzopt
            t1 ? draw.tex1U2 : 0.0F, t1 ? draw.tex1V2 : 0.0F, t2 ? draw.tex2U2 : vdA, t2 ? draw.tex2V2 : vdB); // pzopt
         pzoptBr2Vertex(floats, draw.x3, draw.y3, hasTex ? (flipped ? draw.u2 : draw.u3) : 0.0F, hasTex ? draw.v3 : 0.0F, draw.getColor(3), // pzopt
            t1 ? draw.tex1U3 : 0.0F, t1 ? draw.tex1V3 : 0.0F, t2 ? draw.tex2U3 : vdA, t2 ? draw.tex2V3 : vdB); // pzopt
      } // pzopt

      private static void pzoptBr2Vertex(FloatBuffer f, float x, float y, float u, float v, int color, float u1, float v1, float u2, float v2) { // pzopt
         f.put(x).put(y).put(u).put(v).put(Float.intBitsToFloat(color)).put(u1).put(v1).put(u2).put(v2); // pzopt
      } // pzopt

      private final float[] pzoptBr3Scratch = new float[36]; // pzopt: B3, the quad's 36 floats (render thread only)

      /** pzopt: B3, the quad's floats into an array and one bulk put. */
      void pzoptBr3_add(TextureDraw draw, TextureDraw prevDraw, Style newStyle) { // pzopt
         if (newStyle == null) { // pzopt
            return; // pzopt
         } // pzopt
         if (this.pzoptShared || this.pzoptPad != 0) { // pzopt
            this.pzoptAdd(draw, prevDraw, newStyle); // pzopt
            return; // pzopt
         } // pzopt
         if (this.vertexCursor + 4 > this.bufferSizeInVertices || this.indexCursor + 6 > this.indexBufferSize) { // pzopt
            SpriteRenderer.ringBuffer.render(); // pzopt
            SpriteRenderer.ringBuffer.next(); // pzopt
         } // pzopt
         if (!this.prepareCurrentRun(draw, prevDraw, newStyle)) { // pzopt
            return; // pzopt
         } // pzopt
         FloatBuffer floats = this.currentVertices; // pzopt
         float[] s = this.pzoptBr3Scratch; // pzopt
         boolean hasTex = draw.tex != null, t1 = draw.tex1 != null, t2 = draw.tex2 != null, flipped = draw.flipped; // pzopt
         float vdA = draw.pzoptVD ? draw.pzoptVDFront : 0.0F, vdB = draw.pzoptVD ? draw.pzoptVDFar : 0.0F; // pzopt
         s[0] = draw.x0; s[1] = draw.y0; s[2] = hasTex ? (flipped ? draw.u1 : draw.u0) : 0.0F; s[3] = hasTex ? draw.v0 : 0.0F; s[4] = Float.intBitsToFloat(draw.getColor(0)); // pzopt
         s[5] = t1 ? draw.tex1U0 : 0.0F; s[6] = t1 ? draw.tex1V0 : 0.0F; s[7] = t2 ? draw.tex2U0 : vdA; s[8] = t2 ? draw.tex2V0 : vdB; // pzopt
         s[9] = draw.x1; s[10] = draw.y1; s[11] = hasTex ? (flipped ? draw.u0 : draw.u1) : 0.0F; s[12] = hasTex ? draw.v1 : 0.0F; s[13] = Float.intBitsToFloat(draw.getColor(1)); // pzopt
         s[14] = t1 ? draw.tex1U1 : 0.0F; s[15] = t1 ? draw.tex1V1 : 0.0F; s[16] = t2 ? draw.tex2U1 : vdA; s[17] = t2 ? draw.tex2V1 : vdB; // pzopt
         s[18] = draw.x2; s[19] = draw.y2; s[20] = hasTex ? (flipped ? draw.u3 : draw.u2) : 0.0F; s[21] = hasTex ? draw.v2 : 0.0F; s[22] = Float.intBitsToFloat(draw.getColor(2)); // pzopt
         s[23] = t1 ? draw.tex1U2 : 0.0F; s[24] = t1 ? draw.tex1V2 : 0.0F; s[25] = t2 ? draw.tex2U2 : vdA; s[26] = t2 ? draw.tex2V2 : vdB; // pzopt
         s[27] = draw.x3; s[28] = draw.y3; s[29] = hasTex ? (flipped ? draw.u2 : draw.u3) : 0.0F; s[30] = hasTex ? draw.v3 : 0.0F; s[31] = Float.intBitsToFloat(draw.getColor(3)); // pzopt
         s[32] = t1 ? draw.tex1U3 : 0.0F; s[33] = t1 ? draw.tex1V3 : 0.0F; s[34] = t2 ? draw.tex2U3 : vdA; s[35] = t2 ? draw.tex2V3 : vdB; // pzopt
         floats.put(s, 0, 36); // pzopt
         if (draw.getColor(0) == draw.getColor(2)) { // pzopt
            this.currentIndices.put((short)this.vertexCursor); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)this.vertexCursor); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
         } else { // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 2)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 1)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 3)); // pzopt
            this.currentIndices.put((short)(this.vertexCursor + 0)); // pzopt
         } // pzopt

         this.indexCursor += 6; // pzopt
         this.vertexCursor += 4; // pzopt
         this.currentRun.endIndex += 6; // pzopt
         this.currentRun.length += 4; // pzopt
      } // pzopt

      /** pzopt: B4, the vertex writes in their own small method (pzoptAdd's writer with no pad and the stock indices). */
      void pzoptBr4_add(TextureDraw draw, TextureDraw prevDraw, Style newStyle) { // pzopt
         if (newStyle != null) { // pzopt
            this.pzoptAdd(draw, prevDraw, newStyle); // pzopt
         } // pzopt
      } // pzopt

      void add(TextureDraw draw, TextureDraw prevDraw, Style newStyle) {
         if (newStyle != null) {
            if (this.pzoptShared || this.pzoptPad != 0) { // pzopt: ringSharedIndex / devRingPad, this frame's form of the vertex writes
               this.pzoptAdd(draw, prevDraw, newStyle); // pzopt
               return; // pzopt
            } // pzopt
            if (this.vertexCursor + 4 > this.bufferSizeInVertices || this.indexCursor + 6 > this.indexBufferSize) {
               SpriteRenderer.ringBuffer.render();
               SpriteRenderer.ringBuffer.next();
            }

            if (this.prepareCurrentRun(draw, prevDraw, newStyle)) {
               FloatBuffer floats = this.currentVertices;
               AlphaOp alphaOp = newStyle.getAlphaOp();
               floats.put(draw.x0);
               floats.put(draw.y0);
               if (draw.tex == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  if (draw.flipped) {
                     floats.put(draw.u1);
                  } else {
                     floats.put(draw.u0);
                  }

                  floats.put(draw.v0);
               }

               int color = draw.getColor(0);
               alphaOp.op(color, 255, floats);
               if (draw.tex1 == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  floats.put(draw.tex1U0);
                  floats.put(draw.tex1V0);
               }

               if (draw.tex2 == null) {
                  floats.put(draw.pzoptVD ? draw.pzoptVDFront : 0.0F); // pzopt: tileVertexDepth, the tile's depth pair rides in the empty third texture's slot (pzopt.TileBatch)
                  floats.put(draw.pzoptVD ? draw.pzoptVDFar : 0.0F); // pzopt: tileVertexDepth
               } else {
                  floats.put(draw.tex2U0);
                  floats.put(draw.tex2V0);
               }

               floats.put(draw.x1);
               floats.put(draw.y1);
               if (draw.tex == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  if (draw.flipped) {
                     floats.put(draw.u0);
                  } else {
                     floats.put(draw.u1);
                  }

                  floats.put(draw.v1);
               }

               color = draw.getColor(1);
               alphaOp.op(color, 255, floats);
               if (draw.tex1 == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  floats.put(draw.tex1U1);
                  floats.put(draw.tex1V1);
               }

               if (draw.tex2 == null) {
                  floats.put(draw.pzoptVD ? draw.pzoptVDFront : 0.0F); // pzopt: tileVertexDepth, the tile's depth pair rides in the empty third texture's slot (pzopt.TileBatch)
                  floats.put(draw.pzoptVD ? draw.pzoptVDFar : 0.0F); // pzopt: tileVertexDepth
               } else {
                  floats.put(draw.tex2U1);
                  floats.put(draw.tex2V1);
               }

               floats.put(draw.x2);
               floats.put(draw.y2);
               if (draw.tex == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  if (draw.flipped) {
                     floats.put(draw.u3);
                  } else {
                     floats.put(draw.u2);
                  }

                  floats.put(draw.v2);
               }

               color = draw.getColor(2);
               alphaOp.op(color, 255, floats);
               if (draw.tex1 == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  floats.put(draw.tex1U2);
                  floats.put(draw.tex1V2);
               }

               if (draw.tex2 == null) {
                  floats.put(draw.pzoptVD ? draw.pzoptVDFront : 0.0F); // pzopt: tileVertexDepth, the tile's depth pair rides in the empty third texture's slot (pzopt.TileBatch)
                  floats.put(draw.pzoptVD ? draw.pzoptVDFar : 0.0F); // pzopt: tileVertexDepth
               } else {
                  floats.put(draw.tex2U2);
                  floats.put(draw.tex2V2);
               }

               floats.put(draw.x3);
               floats.put(draw.y3);
               if (draw.tex == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  if (draw.flipped) {
                     floats.put(draw.u2);
                  } else {
                     floats.put(draw.u3);
                  }

                  floats.put(draw.v3);
               }

               color = draw.getColor(3);
               alphaOp.op(color, 255, floats);
               if (draw.tex1 == null) {
                  floats.put(0.0F);
                  floats.put(0.0F);
               } else {
                  floats.put(draw.tex1U3);
                  floats.put(draw.tex1V3);
               }

               if (draw.tex2 == null) {
                  floats.put(draw.pzoptVD ? draw.pzoptVDFront : 0.0F); // pzopt: tileVertexDepth, the tile's depth pair rides in the empty third texture's slot (pzopt.TileBatch)
                  floats.put(draw.pzoptVD ? draw.pzoptVDFar : 0.0F); // pzopt: tileVertexDepth
               } else {
                  floats.put(draw.tex2U3);
                  floats.put(draw.tex2V3);
               }

               if (draw.getColor(0) == draw.getColor(2)) {
                  this.currentIndices.put((short)this.vertexCursor);
                  this.currentIndices.put((short)(this.vertexCursor + 1));
                  this.currentIndices.put((short)(this.vertexCursor + 2));
                  this.currentIndices.put((short)this.vertexCursor);
                  this.currentIndices.put((short)(this.vertexCursor + 2));
                  this.currentIndices.put((short)(this.vertexCursor + 3));
               } else {
                  this.currentIndices.put((short)(this.vertexCursor + 1));
                  this.currentIndices.put((short)(this.vertexCursor + 2));
                  this.currentIndices.put((short)(this.vertexCursor + 3));
                  this.currentIndices.put((short)(this.vertexCursor + 1));
                  this.currentIndices.put((short)(this.vertexCursor + 3));
                  this.currentIndices.put((short)(this.vertexCursor + 0));
               }

               this.indexCursor += 6;
               this.vertexCursor += 4;
               this.currentRun.endIndex += 6;
               this.currentRun.length += 4;
            }
         }
      }

      /**
       * pzopt: ringSharedIndex / devRingPad. add() with the quad's vertices in the order one static index pattern draws
       * (0,1,2, 0,2,3): a quad stock indexes 1,2,3, 1,3,0 (first and third colour differ) is written rotated by one vertex,
       * which gives the same two triangles in the same vertex order. With a pad, unused floats follow every vertex.
       */
      private void pzoptAdd(TextureDraw draw, TextureDraw prevDraw, Style newStyle) { // pzopt
         int pad = this.pzoptPad; // pzopt
         if (this.vertexCursor + 4 > this.bufferSize / (36L + 4L * pad) || this.indexCursor + 6 > this.indexBufferSize) { // pzopt
            SpriteRenderer.ringBuffer.render(); // pzopt
            SpriteRenderer.ringBuffer.next(); // pzopt
         } // pzopt
         if (!this.prepareCurrentRun(draw, prevDraw, newStyle)) { // pzopt
            return; // pzopt
         } // pzopt
         FloatBuffer floats = this.currentVertices; // pzopt
         AlphaOp alphaOp = newStyle.getAlphaOp(); // pzopt
         boolean normal = draw.getColor(0) == draw.getColor(2); // pzopt
         boolean rotate = this.pzoptShared && !normal; // pzopt
         boolean hasTex = draw.tex != null, t1 = draw.tex1 != null, t2 = draw.tex2 != null, flipped = draw.flipped; // pzopt
         float vdA = draw.pzoptVD ? draw.pzoptVDFront : 0.0F, vdB = draw.pzoptVD ? draw.pzoptVDFar : 0.0F; // pzopt
         if (!rotate) { // pzopt
            pzoptVertex(floats, alphaOp, pad, draw.x0, draw.y0, hasTex ? (flipped ? draw.u1 : draw.u0) : 0.0F, hasTex ? draw.v0 : 0.0F, draw.getColor(0), // pzopt
               t1 ? draw.tex1U0 : 0.0F, t1 ? draw.tex1V0 : 0.0F, t2 ? draw.tex2U0 : vdA, t2 ? draw.tex2V0 : vdB); // pzopt
         } // pzopt
         pzoptVertex(floats, alphaOp, pad, draw.x1, draw.y1, hasTex ? (flipped ? draw.u0 : draw.u1) : 0.0F, hasTex ? draw.v1 : 0.0F, draw.getColor(1), // pzopt
            t1 ? draw.tex1U1 : 0.0F, t1 ? draw.tex1V1 : 0.0F, t2 ? draw.tex2U1 : vdA, t2 ? draw.tex2V1 : vdB); // pzopt
         pzoptVertex(floats, alphaOp, pad, draw.x2, draw.y2, hasTex ? (flipped ? draw.u3 : draw.u2) : 0.0F, hasTex ? draw.v2 : 0.0F, draw.getColor(2), // pzopt
            t1 ? draw.tex1U2 : 0.0F, t1 ? draw.tex1V2 : 0.0F, t2 ? draw.tex2U2 : vdA, t2 ? draw.tex2V2 : vdB); // pzopt
         pzoptVertex(floats, alphaOp, pad, draw.x3, draw.y3, hasTex ? (flipped ? draw.u2 : draw.u3) : 0.0F, hasTex ? draw.v3 : 0.0F, draw.getColor(3), // pzopt
            t1 ? draw.tex1U3 : 0.0F, t1 ? draw.tex1V3 : 0.0F, t2 ? draw.tex2U3 : vdA, t2 ? draw.tex2V3 : vdB); // pzopt
         if (rotate) { // pzopt: the first vertex last = stock's 1,2,3, 1,3,0
            pzoptVertex(floats, alphaOp, pad, draw.x0, draw.y0, hasTex ? (flipped ? draw.u1 : draw.u0) : 0.0F, hasTex ? draw.v0 : 0.0F, draw.getColor(0), // pzopt
               t1 ? draw.tex1U0 : 0.0F, t1 ? draw.tex1V0 : 0.0F, t2 ? draw.tex2U0 : vdA, t2 ? draw.tex2V0 : vdB); // pzopt
         } // pzopt
         if (!this.pzoptShared) { // pzopt: the stock index writes
            int v = this.vertexCursor; // pzopt
            if (normal) { // pzopt
               this.currentIndices.put((short)v).put((short)(v + 1)).put((short)(v + 2)).put((short)v).put((short)(v + 2)).put((short)(v + 3)); // pzopt
            } else { // pzopt
               this.currentIndices.put((short)(v + 1)).put((short)(v + 2)).put((short)(v + 3)).put((short)(v + 1)).put((short)(v + 3)).put((short)v); // pzopt
            } // pzopt
         } // pzopt
         this.indexCursor += 6; // pzopt
         this.vertexCursor += 4; // pzopt
         this.currentRun.endIndex += 6; // pzopt
         this.currentRun.length += 4; // pzopt
      } // pzopt

      private static void pzoptVertex(FloatBuffer floats, AlphaOp alphaOp, int pad, float x, float y, float u, float v, int color, float u1, float v1, float u2, float v2) { // pzopt
         floats.put(x); // pzopt
         floats.put(y); // pzopt
         floats.put(u); // pzopt
         floats.put(v); // pzopt
         alphaOp.op(color, 255, floats); // pzopt
         floats.put(u1); // pzopt
         floats.put(v1); // pzopt
         floats.put(u2); // pzopt
         floats.put(v2); // pzopt
         for (int i = 0; i < pad; i++) { // pzopt
            floats.put(0.0F); // pzopt
         } // pzopt
      } // pzopt

      private boolean prepareCurrentRun(TextureDraw draw, TextureDraw prevDraw, Style newStyle) {
         Texture newTexture0 = draw.tex;
         Texture newTexture1 = draw.tex1;
         Texture newTexture2 = draw.tex2;
         byte newUseAttribArray = draw.useAttribArray;
         if (this.isStateChanged(draw, prevDraw, newStyle, newTexture0, newTexture1, newTexture2, newUseAttribArray) || this.pzoptSplit && draw.type == Type.glDraw) { // pzopt: devRingSplit, every sprite quad its own draw (the price of a draw)
            if (pzopt.RingStats.ON) pzopt.RingStats.runStart(draw, this.currentRun == null, newUseAttribArray != this.currentUseAttribArray, newTexture0 != this.currentTexture0, newTexture1 != this.currentTexture1, newTexture2 != this.currentTexture2); // pzopt: instrumented runs, why the batcher starts a new draw (census)
            this.currentRun = this.stateRun[this.numRuns];
            this.currentRun.start = this.vertexCursor;
            this.currentRun.length = 0;
            this.currentRun.style = newStyle;
            this.currentRun.texture0 = newTexture0;
            this.currentRun.z = draw.z;
            this.currentRun.chunkDepth = draw.chunkDepth;
            this.currentRun.texture1 = newTexture1;
            this.currentRun.texture2 = newTexture2;
            this.currentRun.useAttribArray = newUseAttribArray;
            this.currentRun.indices = this.currentIndices;
            this.currentRun.startIndex = this.indexCursor;
            this.currentRun.endIndex = this.indexCursor;
            this.currentRun.pzoptOpStart = this.currentRun.pzoptOpEnd = this.pzoptOpCursor; // pzopt: dsRingOps
            this.numRuns++;
            if (this.numRuns == this.stateRun.length) {
               this.growStateRuns();
            }

            this.currentStyle = newStyle;
            this.currentTexture0 = newTexture0;
            this.currentTexture1 = newTexture1;
            this.currentTexture2 = newTexture2;
            this.currentUseAttribArray = newUseAttribArray;
         }

         if (draw.type != Type.glDraw) {
            if (pzopt.RingStats.ON) pzopt.RingStats.op(draw); // pzopt: instrumented runs, the commands between sprites (census)
            if (pzopt.Ds.RING_OPS) { // pzopt: dsRingOps
               long pzoptT = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_RING_ADD) : 0L; // pzopt: devDsCost
               this.pzoptAddOp(draw); // pzopt
               if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_RING_ADD, pzoptT); // pzopt
            } else // pzopt
            this.currentRun.ops.add(draw);
            return false;
         } else {
            if (pzopt.RingStats.ON) pzopt.RingStats.quad(draw); // pzopt: instrumented runs, the sprite quads by what they carry (census)
            return true;
         }
      }

      /** pzopt: dsRingOps, a command joins the current run: runs are filled one after the other, so each is a range of one array. */

      private void pzoptAddOp(TextureDraw draw) { // pzopt
         if (!this.pzoptFlatOps || pzopt.Ds.CHECK) { // pzopt
            this.currentRun.ops.add(draw); // pzopt
         } // pzopt
         if (this.pzoptFlatOps && pzopt.Ds.V_RING_INLINE) { // pzopt: dsRingOps:inline, the first command in the run itself, a list only for the rest
            StateRun run = this.currentRun; // pzopt
            if (run.pzoptOpEnd++ == run.pzoptOpStart) { // pzopt
               run.pzoptFirst = draw; // pzopt
            } else { // pzopt
               if (run.pzoptRest == null) run.pzoptRest = new ArrayList<>(); // pzopt
               else if (run.pzoptOpEnd - run.pzoptOpStart == 2) run.pzoptRest.clear(); // pzopt: left over only after an exception inside a command
               run.pzoptRest.add(draw); // pzopt
            } // pzopt
         } else if (this.pzoptFlatOps) { // pzopt
            int i = this.pzoptOpCursor; // pzopt
            if (i == this.pzoptOps.length) { // pzopt
               this.pzoptOps = java.util.Arrays.copyOf(this.pzoptOps, i * 2); // pzopt
            } // pzopt
            this.pzoptOps[i] = draw; // pzopt
            this.currentRun.pzoptOpEnd = this.pzoptOpCursor = i + 1; // pzopt
         } // pzopt
      } // pzopt

      private boolean isStateChanged(
         TextureDraw draw, TextureDraw prevDraw, Style newStyle, Texture newTexture0, Texture newTexture1, Texture newTexture2, byte newUseAttribArray
      ) {
         if (this.currentRun == null) {
            return true;
         }

         if (draw.type == Type.DrawModel) {
            return true;
         }

         if (newUseAttribArray != this.currentUseAttribArray) {
            return true;
         }

         if (newTexture0 != this.currentTexture0) {
            return true;
         }

         if (newTexture1 != this.currentTexture1) {
            return true;
         }

         if (newTexture2 != this.currentTexture2) {
            return true;
         }

         if (prevDraw != null) {
            if (prevDraw.type == Type.DrawModel) {
               return true;
            }

            if (draw.type == Type.glDraw && prevDraw.type != Type.glDraw) {
               return true;
            }

            if (draw.type != Type.glDraw && prevDraw.type == Type.glDraw) {
               return true;
            }
         }

         if (newStyle != this.currentStyle) {
            if (this.currentStyle == null) {
               return true;
            }

            if (newStyle.getStyleID() != this.currentStyle.getStyleID()) {
               return true;
            }
         }

         return false;
      }

      /** pzopt: B5, the same questions with the type read once and the four plain compares joined without branches. */
      private boolean pzoptBr5p_isStateChanged( // pzopt
         TextureDraw draw, TextureDraw prevDraw, Style newStyle, Texture newTexture0, Texture newTexture1, Texture newTexture2, byte newUseAttribArray // pzopt
      ) { // pzopt
         if (this.currentRun == null) { // pzopt
            return true; // pzopt
         } // pzopt
         Type t = draw.type; // pzopt
         if (t == Type.DrawModel // pzopt
            | newUseAttribArray != this.currentUseAttribArray // pzopt
            | newTexture0 != this.currentTexture0 // pzopt
            | newTexture1 != this.currentTexture1 // pzopt
            | newTexture2 != this.currentTexture2) { // pzopt
            return true; // pzopt
         } // pzopt
         if (prevDraw != null) { // pzopt
            Type p = prevDraw.type; // pzopt
            if (p == Type.DrawModel || t == Type.glDraw != (p == Type.glDraw)) { // pzopt
               return true; // pzopt
            } // pzopt
         } // pzopt
         Style cs = this.currentStyle; // pzopt
         return newStyle != cs && (cs == null || newStyle.getStyleID() != cs.getStyleID()); // pzopt
      } // pzopt

      private void next() {
         this.sequence++;
         if (this.sequence == this.numBuffers) {
            this.sequence = 0;
         }

         if (this.sequence == this.mark) {
            DebugType.General.error("Buffer overrun.");
         }

         this.vbo[this.sequence].bind();
         ByteBuffer buf = this.vbo[this.sequence].map();
         if (this.vertices[this.sequence] == null || this.verticesBytes[this.sequence] != buf) {
            this.verticesBytes[this.sequence] = buf;
            this.vertices[this.sequence] = buf.asFloatBuffer();
         }

         if (!this.pzoptShared) { // pzopt: ringSharedIndex, no index buffer to map this frame
         this.ibo[this.sequence].bind();
         ByteBuffer ibuf = this.ibo[this.sequence].map();
         if (this.indices[this.sequence] == null || this.indicesBytes[this.sequence] != ibuf) {
            this.indicesBytes[this.sequence] = ibuf;
            this.indices[this.sequence] = ibuf.asShortBuffer();
         }
         } // pzopt

         this.currentVertices = this.vertices[this.sequence];
         this.currentVertices.clear();
         this.currentIndices = this.indices[this.sequence];
         if (this.currentIndices != null) this.currentIndices.clear(); // pzopt: ringSharedIndex, the buffer may never have been mapped
         this.vertexCursor = 0;
         this.indexCursor = 0;
         this.numRuns = 0;
         this.pzoptOpCursor = 0; // pzopt: dsRingOps
         this.currentRun = null;
      }

      void begin() {
         this.currentStyle = null;
         this.currentTexture0 = null;
         this.currentTexture1 = null;
         this.currentUseAttribArray = -1;
         this.pzoptFlatOps = pzopt.Ds.ringForm(); // pzopt: dsRingOps
         if (pzopt.RingIndex.ON || pzopt.RingIndex.ALT) { // pzopt: ringSharedIndex / devRingPad / devGlAlternate, this frame's form
            pzopt.RingIndex.frameStart(); // pzopt
            this.pzoptShared = pzopt.RingIndex.shared; // pzopt
            this.pzoptPad = pzopt.RingIndex.pad; // pzopt
            this.pzoptSplit = pzopt.RingIndex.split; // pzopt
         } // pzopt
         this.next();
         this.mark = this.sequence;
      }

      void render() {
         long pzoptT = pzopt.RingStats.renderBegin(this.vertexCursor, this.indexCursor); // pzopt: instrumented runs, the quads this buffer carries and the time its runs take
         this.vbo[this.sequence].unmap();
         if (!this.pzoptShared) this.ibo[this.sequence].unmap(); // pzopt: ringSharedIndex, nothing was mapped
         this.restoreVbos = true;

         for (int i = 0; i < this.numRuns; i++) {
            this.stateRun[i].render();
         }

         Model.modelDrawCounts.clear();
         pzopt.RingStats.renderEnd(pzoptT); // pzopt
      }

      void growStateRuns() {
         SpriteRenderer.RingBuffer.StateRun[] newStateRun = new SpriteRenderer.RingBuffer.StateRun[(int)(this.stateRun.length * 1.5F)];
         System.arraycopy(this.stateRun, 0, newStateRun, 0, this.stateRun.length);

         for (int i = this.numRuns; i < newStateRun.length; i++) {
            newStateRun[i] = new SpriteRenderer.RingBuffer.StateRun();
         }

         this.stateRun = newStateRun;
      }

      public void shaderChangedTexture1() {
         this.shaderChangedTexture1 = true;
      }

      public void checkShaderChangedTexture1() {
         if (this.shaderChangedTexture1) {
            this.shaderChangedTexture1 = false;
            this.lastRenderedTexture1 = null;
            GL13.glActiveTexture(33985);
            GL11.glDisable(3553);
            GL13.glActiveTexture(33984);
         }
      }

      private void drawElements(int start, int length, int startIndex, int endIndex) {
         ShaderHelper.setModelViewProjection();
         GL12.glDrawRangeElements(4, start, start + length, endIndex - startIndex, 5123, startIndex * 2L);
         pzopt.DrawStats.ringDraws++; // pzopt: instrumented runs, the batcher's draw calls
      }

      public void debugBoundTexture(Texture texture0, int unit) {
         if (GL11.glGetInteger(34016) == unit) {
            int current = GL11.glGetInteger(32873);
            String currentName = null;
            if (texture0 == null && current != 0) {
               for (Asset asset : TextureAssetManager.instance.getAssetTable().values()) {
                  Texture texture = (Texture)asset;
                  if (texture.getID() == current) {
                     currentName = texture.getPath().getPath();
                     break;
                  }
               }

               DebugType.General.error("SpriteRenderer.lastBoundTexture0=null doesn't match OpenGL texture id=" + current + " " + currentName);
            } else if (texture0 != null && texture0.getID() != -1 && current != texture0.getID()) {
               for (Asset asset : TextureAssetManager.instance.getAssetTable().values()) {
                  Texture texture = (Texture)asset;
                  if (texture.getID() == current) {
                     currentName = texture.getName();
                     break;
                  }
               }

               DebugType.General
                  .error("SpriteRenderer.lastBoundTexture0 id=" + texture0.getID() + " doesn't match OpenGL texture id=" + current + " " + currentName);
            }
         }
      }

      private class StateRun {
         float z;
         float chunkDepth;
         Texture texture0;
         Texture texture1;
         Texture texture2;
         byte useAttribArray = -1;
         Style style;
         int start;
         int length;
         ShortBuffer indices;
         int startIndex;
         int endIndex;
         final ArrayList<TextureDraw> ops = new ArrayList<>();
         int pzoptOpStart; // pzopt: dsRingOps, the run's range of RingBuffer.pzoptOps
         int pzoptOpEnd; // pzopt: dsRingOps
         TextureDraw pzoptFirst; // pzopt: dsRingOps:inline
         ArrayList<TextureDraw> pzoptRest; // pzopt: dsRingOps:inline, made when a run first has a second command

         @Override
         public String toString() {
            String nl = System.lineSeparator();
            return this.getClass().getSimpleName()
               + "{ "
               + nl
               + "  ops:"
               + PZArrayUtil.arrayToString(this.ops, "{", "}", ", ")
               + nl
               + "  texture0:"
               + this.texture0
               + nl
               + "  texture1:"
               + this.texture1
               + nl
               + "  useAttribArray:"
               + this.useAttribArray
               + nl
               + "  style:"
               + this.style
               + nl
               + "  start:"
               + this.start
               + nl
               + "  length:"
               + this.length
               + nl
               + "  indices:"
               + this.indices
               + nl
               + "  startIndex:"
               + this.startIndex
               + nl
               + "  endIndex:"
               + this.endIndex
               + nl
               + "}";
         }

         /** pzopt: dsRingOps, render()'s command branch over the run's range. */
         private void pzoptRunOps() { // pzopt
            TextureDraw[] all = RingBuffer.this.pzoptOps; // pzopt
            int end = this.pzoptOpEnd; // pzopt
            if (pzopt.Ds.V_RING_INLINE) { // pzopt: the first, then the rest
               int rest = end - this.pzoptOpStart - 1; // pzopt
               if (pzopt.Ds.CHECK) { // pzopt: devDsCheck
                  boolean same = this.ops.size() == rest + 1 && this.ops.get(0) == this.pzoptFirst; // pzopt
                  for (int i = 0; same && i < rest; i++) same = this.ops.get(i + 1) == this.pzoptRest.get(i); // pzopt
                  pzopt.Ds.check(pzopt.Ds.F_RING_OPS, same, "a run's commands", this.ops.size(), rest + 1); // pzopt
                  this.ops.clear(); // pzopt
               } // pzopt
               this.pzoptFirst.run(); // pzopt
               if (rest > 0) { // pzopt
                  for (int i = 0; i < rest; i++) this.pzoptRest.get(i).run(); // pzopt
                  this.pzoptRest.clear(); // pzopt
               } // pzopt
               this.pzoptOpEnd = this.pzoptOpStart; // pzopt: as ops.clear()
               return; // pzopt
            } // pzopt
            if (pzopt.Ds.CHECK) { // pzopt: devDsCheck
               boolean same = this.ops.size() == end - this.pzoptOpStart; // pzopt
               for (int i = this.pzoptOpStart; same && i < end; i++) { // pzopt
                  same = this.ops.get(i - this.pzoptOpStart) == all[i]; // pzopt
               } // pzopt
               pzopt.Ds.check(pzopt.Ds.F_RING_OPS, same, "a run's commands", this.ops.size(), end - this.pzoptOpStart); // pzopt
               this.ops.clear(); // pzopt
            } // pzopt
            for (int i = this.pzoptOpStart; i < end; i++) { // pzopt
               all[i].run(); // pzopt
            } // pzopt
            this.pzoptOpEnd = this.pzoptOpStart; // pzopt: as ops.clear()
         } // pzopt

         void pzoptBr7_render() { // pzopt: B7, the ops-only run stays small
            if (this.style != null) { // pzopt
               if (pzopt.Ds.RING_OPS && this.pzoptOpEnd > this.pzoptOpStart) { // pzopt: dsRingOps (merge: the run's commands live in the ring range)
                  this.pzoptRunOps(); // pzopt
                  return; // pzopt
               } // pzopt
               int n = this.ops.size(); // pzopt
               if (n > 0) { // pzopt
                  for (int i = 0; i < n; i++) { // pzopt
                     this.ops.get(i).run(); // pzopt
                  } // pzopt

                  this.ops.clear(); // pzopt
               } else { // pzopt
                  this.pzoptBr7Draw(); // pzopt: B7, the draw run in its own method
               } // pzopt
            } // pzopt
         } // pzopt

         private void pzoptBr7Draw() { // pzopt: B7
               if (pzopt.MovingProf.active) pzopt.MovingProf.sprites(this.texture0, this.length); // pzopt: devMovingProf, a sprite batch of the moving pass (dev rig)
               if (pzopt.HordeDraw.LOG) pzopt.HordeDraw.other(); // pzopt: horde model draws, dev: a sprite batch between character draws
               if (pzopt.HordeBatch.pending != 0) pzopt.HordeBatch.beforeSprites(); // pzopt: hordeBatch, an exact run of zombie draws ends before a sprite batch
               if (pzopt.AtlasBatch.pending != 0) pzopt.AtlasBatch.beforeSprites(); // pzopt: atlasBatch, a run of atlas quads ends before a sprite batch
               if (this.style != RingBuffer.this.lastRenderedStyle) { // pzopt
                  if (RingBuffer.this.lastRenderedStyle != null // pzopt
                     && ( // pzopt
                        !SpriteRenderer.RingBuffer.ignoreStyles // pzopt
                           || RingBuffer.this.lastRenderedStyle != AdditiveStyle.instance // pzopt
                              && RingBuffer.this.lastRenderedStyle != TransparentStyle.instance // pzopt
                              && RingBuffer.this.lastRenderedStyle != LightingStyle.instance // pzopt
                     )) { // pzopt
                     RingBuffer.this.lastRenderedStyle.resetState(); // pzopt
                  } // pzopt

                  if (this.style != null // pzopt
                     && ( // pzopt
                        !SpriteRenderer.RingBuffer.ignoreStyles // pzopt
                           || this.style != AdditiveStyle.instance && this.style != TransparentStyle.instance && this.style != LightingStyle.instance // pzopt
                     )) { // pzopt
                     this.style.setupState(); // pzopt
                  } // pzopt

                  RingBuffer.this.lastRenderedStyle = this.style; // pzopt
               } // pzopt

               if (RingBuffer.this.lastRenderedTexture0 != null && RingBuffer.this.lastRenderedTexture0.getID() != Texture.lastTextureID) { // pzopt
                  RingBuffer.this.restoreBoundTextures = true; // pzopt
               } // pzopt

               if (RingBuffer.this.restoreBoundTextures) { // pzopt
                  Texture.lastTextureID = 0; // pzopt
                  GL11.glBindTexture(3553, 0); // pzopt
                  if (this.texture0 == null) { // pzopt
                     GL11.glDisable(3553); // pzopt
                  } // pzopt

                  if (DefaultShader.isActive) { // pzopt
                     SceneShaderStore.defaultShader.setTextureActive(false); // pzopt
                  } // pzopt

                  RingBuffer.this.lastRenderedTexture0 = null; // pzopt
                  RingBuffer.this.lastRenderedTexture1 = null; // pzopt
                  RingBuffer.this.lastRenderedTexture2 = null; // pzopt
                  RingBuffer.this.restoreBoundTextures = false; // pzopt
               } // pzopt

               if (DefaultShader.isActive) { // pzopt
                  SceneShaderStore.defaultShader.setZ(this.z); // pzopt
                  SceneShaderStore.defaultShader.setChunkDepth(this.chunkDepth); // pzopt
               } // pzopt

               if (this.texture0 != RingBuffer.this.lastRenderedTexture0) { // pzopt
                  if (this.texture0 != null) { // pzopt
                     if (RingBuffer.this.lastRenderedTexture0 == null) { // pzopt
                        GL11.glEnable(3553); // pzopt
                     } // pzopt

                     this.texture0.bind(); // pzopt
                     if (DefaultShader.isActive) { // pzopt
                        SceneShaderStore.defaultShader.setTextureActive(true); // pzopt
                     } // pzopt
                  } else { // pzopt
                     GL11.glDisable(3553); // pzopt
                     Texture.lastTextureID = 0; // pzopt
                     GL11.glBindTexture(3553, 0); // pzopt
                     if (DefaultShader.isActive) { // pzopt
                        SceneShaderStore.defaultShader.setTextureActive(false); // pzopt
                     } // pzopt
                  } // pzopt

                  RingBuffer.this.lastRenderedTexture0 = this.texture0; // pzopt
               } // pzopt

               if (DebugOptions.instance.checks.boundTextures.getValue()) { // pzopt
                  RingBuffer.this.debugBoundTexture(RingBuffer.this.lastRenderedTexture0, 33984); // pzopt
               } // pzopt

               if (this.texture1 != RingBuffer.this.lastRenderedTexture1) { // pzopt
                  GL13.glActiveTexture(33985); // pzopt
                  if (this.texture1 != null) { // pzopt
                     GL11.glBindTexture(3553, this.texture1.getID()); // pzopt
                  } else { // pzopt
                     GL11.glDisable(3553); // pzopt
                  } // pzopt

                  GL13.glActiveTexture(33984); // pzopt
                  RingBuffer.this.lastRenderedTexture1 = this.texture1; // pzopt
               } // pzopt

               if (this.texture2 != RingBuffer.this.lastRenderedTexture2) { // pzopt
                  GL13.glActiveTexture(33986); // pzopt
                  if (this.texture2 != null) { // pzopt
                     GL11.glBindTexture(3553, this.texture2.getID()); // pzopt
                  } else { // pzopt
                     GL11.glDisable(3553); // pzopt
                  } // pzopt

                  GL13.glActiveTexture(33984); // pzopt
                  RingBuffer.this.lastRenderedTexture2 = this.texture2; // pzopt
               } // pzopt

               if (this.length != 0) { // pzopt
                  if (this.length == -1) { // pzopt
                     RingBuffer.this.restoreVbos = true; // pzopt
                  } else { // pzopt
                     if (RingBuffer.this.restoreVbos) { // pzopt
                        RingBuffer.this.restoreVbos = false; // pzopt
                        RingBuffer.this.vbo[RingBuffer.this.sequence].bind(); // pzopt
                        if (RingBuffer.this.pzoptShared) pzopt.RingIndex.bindIndices(); else // pzopt: ringSharedIndex, the static index buffer
                        RingBuffer.this.ibo[RingBuffer.this.sequence].bind(); // pzopt
                        GL13.glActiveTexture(33984); // pzopt
                        int pzoptStride = 36 + 4 * RingBuffer.this.pzoptPad; // pzopt: devRingPad, the vertex stride of this frame
                        GL20.glVertexAttribPointer(0, 2, 5126, false, pzoptStride, 0L); // pzopt
                        GL20.glVertexAttribPointer(1, 2, 5126, false, pzoptStride, 8L); // pzopt
                        GL20.glVertexAttribPointer(2, 4, 5121, true, pzoptStride, 16L); // pzopt
                        GL20.glVertexAttribPointer(3, 2, 5126, false, pzoptStride, 20L); // pzopt
                        GL20.glVertexAttribPointer(4, 2, 5126, false, pzoptStride, 28L); // pzopt
                     } // pzopt

                     assert GL11.glGetInteger(34964) == RingBuffer.this.vbo[RingBuffer.this.sequence].getID(); // pzopt
                     if (this.style.getRenderSprite()) { // pzopt
                        try (AbstractPerformanceProfileProbe i = RingBuffer.this.drawRangleElements.profile()) { // pzopt: decompiler fix, the jar's try-with-resources (Vineflower's expansion compiled to other bytecode)
                           RingBuffer.this.drawElements(this.start, this.length, this.startIndex, this.endIndex); // pzopt
                        } // pzopt: decompiler fix
                     } else { // pzopt
                        this.style.render(this.start, this.startIndex); // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt
         } // pzopt

         void pzoptBr6_render() { // pzopt: B6, DefaultShader.isActive read once after the style is set up
            if (this.style != null) { // pzopt
               if (pzopt.Ds.RING_OPS && this.pzoptOpEnd > this.pzoptOpStart) { // pzopt: dsRingOps (merge: the run's commands live in the ring range)
                  this.pzoptRunOps(); // pzopt
                  return; // pzopt
               } // pzopt
               int n = this.ops.size(); // pzopt
               if (n > 0) { // pzopt
                  for (int i = 0; i < n; i++) { // pzopt
                     this.ops.get(i).run(); // pzopt
                  } // pzopt

                  this.ops.clear(); // pzopt
               } else { // pzopt
                  if (pzopt.MovingProf.active) pzopt.MovingProf.sprites(this.texture0, this.length); // pzopt: devMovingProf, a sprite batch of the moving pass (dev rig)
                  if (pzopt.HordeDraw.LOG) pzopt.HordeDraw.other(); // pzopt: horde model draws, dev: a sprite batch between character draws
                  if (pzopt.HordeBatch.pending != 0) pzopt.HordeBatch.beforeSprites(); // pzopt: hordeBatch, an exact run of zombie draws ends before a sprite batch
                  if (pzopt.AtlasBatch.pending != 0) pzopt.AtlasBatch.beforeSprites(); // pzopt: atlasBatch, a run of atlas quads ends before a sprite batch
                  if (this.style != RingBuffer.this.lastRenderedStyle) { // pzopt
                     if (RingBuffer.this.lastRenderedStyle != null // pzopt
                        && ( // pzopt
                           !SpriteRenderer.RingBuffer.ignoreStyles // pzopt
                              || RingBuffer.this.lastRenderedStyle != AdditiveStyle.instance // pzopt
                                 && RingBuffer.this.lastRenderedStyle != TransparentStyle.instance // pzopt
                                 && RingBuffer.this.lastRenderedStyle != LightingStyle.instance // pzopt
                        )) { // pzopt
                        RingBuffer.this.lastRenderedStyle.resetState(); // pzopt
                     } // pzopt

                     if (this.style != null // pzopt
                        && ( // pzopt
                           !SpriteRenderer.RingBuffer.ignoreStyles // pzopt
                              || this.style != AdditiveStyle.instance && this.style != TransparentStyle.instance && this.style != LightingStyle.instance // pzopt
                        )) { // pzopt
                        this.style.setupState(); // pzopt
                     } // pzopt

                     RingBuffer.this.lastRenderedStyle = this.style; // pzopt
                  } // pzopt

                  if (RingBuffer.this.lastRenderedTexture0 != null && RingBuffer.this.lastRenderedTexture0.getID() != Texture.lastTextureID) { // pzopt
                     RingBuffer.this.restoreBoundTextures = true; // pzopt
                  } // pzopt

                  boolean pzoptBr6Act = DefaultShader.isActive; // pzopt: B6, nothing below sets it
                  if (RingBuffer.this.restoreBoundTextures) { // pzopt
                     Texture.lastTextureID = 0; // pzopt
                     GL11.glBindTexture(3553, 0); // pzopt
                     if (this.texture0 == null) { // pzopt
                        GL11.glDisable(3553); // pzopt
                     } // pzopt

                     if (pzoptBr6Act) { // pzopt
                        SceneShaderStore.defaultShader.setTextureActive(false); // pzopt
                     } // pzopt

                     RingBuffer.this.lastRenderedTexture0 = null; // pzopt
                     RingBuffer.this.lastRenderedTexture1 = null; // pzopt
                     RingBuffer.this.lastRenderedTexture2 = null; // pzopt
                     RingBuffer.this.restoreBoundTextures = false; // pzopt
                  } // pzopt

                  if (pzoptBr6Act) { // pzopt
                     SceneShaderStore.defaultShader.setZ(this.z); // pzopt
                     SceneShaderStore.defaultShader.setChunkDepth(this.chunkDepth); // pzopt
                  } // pzopt

                  if (this.texture0 != RingBuffer.this.lastRenderedTexture0) { // pzopt
                     if (this.texture0 != null) { // pzopt
                        if (RingBuffer.this.lastRenderedTexture0 == null) { // pzopt
                           GL11.glEnable(3553); // pzopt
                        } // pzopt

                        this.texture0.bind(); // pzopt
                        if (pzoptBr6Act) { // pzopt
                           SceneShaderStore.defaultShader.setTextureActive(true); // pzopt
                        } // pzopt
                     } else { // pzopt
                        GL11.glDisable(3553); // pzopt
                        Texture.lastTextureID = 0; // pzopt
                        GL11.glBindTexture(3553, 0); // pzopt
                        if (pzoptBr6Act) { // pzopt
                           SceneShaderStore.defaultShader.setTextureActive(false); // pzopt
                        } // pzopt
                     } // pzopt

                     RingBuffer.this.lastRenderedTexture0 = this.texture0; // pzopt
                  } // pzopt

                  if (DebugOptions.instance.checks.boundTextures.getValue()) { // pzopt
                     RingBuffer.this.debugBoundTexture(RingBuffer.this.lastRenderedTexture0, 33984); // pzopt
                  } // pzopt

                  if (this.texture1 != RingBuffer.this.lastRenderedTexture1) { // pzopt
                     GL13.glActiveTexture(33985); // pzopt
                     if (this.texture1 != null) { // pzopt
                        GL11.glBindTexture(3553, this.texture1.getID()); // pzopt
                     } else { // pzopt
                        GL11.glDisable(3553); // pzopt
                     } // pzopt

                     GL13.glActiveTexture(33984); // pzopt
                     RingBuffer.this.lastRenderedTexture1 = this.texture1; // pzopt
                  } // pzopt

                  if (this.texture2 != RingBuffer.this.lastRenderedTexture2) { // pzopt
                     GL13.glActiveTexture(33986); // pzopt
                     if (this.texture2 != null) { // pzopt
                        GL11.glBindTexture(3553, this.texture2.getID()); // pzopt
                     } else { // pzopt
                        GL11.glDisable(3553); // pzopt
                     } // pzopt

                     GL13.glActiveTexture(33984); // pzopt
                     RingBuffer.this.lastRenderedTexture2 = this.texture2; // pzopt
                  } // pzopt

                  if (this.length != 0) { // pzopt
                     if (this.length == -1) { // pzopt
                        RingBuffer.this.restoreVbos = true; // pzopt
                     } else { // pzopt
                        if (RingBuffer.this.restoreVbos) { // pzopt
                           RingBuffer.this.restoreVbos = false; // pzopt
                           RingBuffer.this.vbo[RingBuffer.this.sequence].bind(); // pzopt
                           if (RingBuffer.this.pzoptShared) pzopt.RingIndex.bindIndices(); else // pzopt: ringSharedIndex, the static index buffer
                           RingBuffer.this.ibo[RingBuffer.this.sequence].bind(); // pzopt
                           GL13.glActiveTexture(33984); // pzopt
                           int pzoptStride = 36 + 4 * RingBuffer.this.pzoptPad; // pzopt: devRingPad, the vertex stride of this frame
                           GL20.glVertexAttribPointer(0, 2, 5126, false, pzoptStride, 0L); // pzopt
                           GL20.glVertexAttribPointer(1, 2, 5126, false, pzoptStride, 8L); // pzopt
                           GL20.glVertexAttribPointer(2, 4, 5121, true, pzoptStride, 16L); // pzopt
                           GL20.glVertexAttribPointer(3, 2, 5126, false, pzoptStride, 20L); // pzopt
                           GL20.glVertexAttribPointer(4, 2, 5126, false, pzoptStride, 28L); // pzopt
                        } // pzopt

                        assert GL11.glGetInteger(34964) == RingBuffer.this.vbo[RingBuffer.this.sequence].getID(); // pzopt
                        if (this.style.getRenderSprite()) { // pzopt
                           try (AbstractPerformanceProfileProbe i = RingBuffer.this.drawRangleElements.profile()) { // pzopt: decompiler fix, the jar's try-with-resources (Vineflower's expansion compiled to other bytecode)
                              RingBuffer.this.drawElements(this.start, this.length, this.startIndex, this.endIndex); // pzopt
                           } // pzopt: decompiler fix
                        } else { // pzopt
                           this.style.render(this.start, this.startIndex); // pzopt
                        } // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt
            } // pzopt
         } // pzopt

         void render() {
            if (this.style != null) {
               if (pzopt.Ds.RING_OPS && this.pzoptOpEnd > this.pzoptOpStart) { // pzopt: dsRingOps
                  this.pzoptRunOps(); // pzopt
                  return; // pzopt
               } // pzopt
               int n = this.ops.size();
               if (n > 0) {
                  for (int i = 0; i < n; i++) {
                     this.ops.get(i).run();
                  }

                  this.ops.clear();
               } else {
                  if (pzopt.MovingProf.active) pzopt.MovingProf.sprites(this.texture0, this.length); // pzopt: devMovingProf, a sprite batch of the moving pass (dev rig)
                  if (pzopt.HordeDraw.LOG) pzopt.HordeDraw.other(); // pzopt: horde model draws, dev: a sprite batch between character draws
                  if (pzopt.HordeBatch.pending != 0) pzopt.HordeBatch.beforeSprites(); // pzopt: hordeBatch, an exact run of zombie draws ends before a sprite batch
                  if (pzopt.AtlasBatch.pending != 0) pzopt.AtlasBatch.beforeSprites(); // pzopt: atlasBatch, a run of atlas quads ends before a sprite batch
                  if (this.style != RingBuffer.this.lastRenderedStyle) {
                     if (RingBuffer.this.lastRenderedStyle != null
                        && (
                           !SpriteRenderer.RingBuffer.ignoreStyles
                              || RingBuffer.this.lastRenderedStyle != AdditiveStyle.instance
                                 && RingBuffer.this.lastRenderedStyle != TransparentStyle.instance
                                 && RingBuffer.this.lastRenderedStyle != LightingStyle.instance
                        )) {
                        RingBuffer.this.lastRenderedStyle.resetState();
                     }

                     if (this.style != null
                        && (
                           !SpriteRenderer.RingBuffer.ignoreStyles
                              || this.style != AdditiveStyle.instance && this.style != TransparentStyle.instance && this.style != LightingStyle.instance
                        )) {
                        this.style.setupState();
                     }

                     RingBuffer.this.lastRenderedStyle = this.style;
                  }

                  if (RingBuffer.this.lastRenderedTexture0 != null && RingBuffer.this.lastRenderedTexture0.getID() != Texture.lastTextureID) {
                     RingBuffer.this.restoreBoundTextures = true;
                  }

                  if (RingBuffer.this.restoreBoundTextures) {
                     Texture.lastTextureID = 0;
                     GL11.glBindTexture(3553, 0);
                     if (this.texture0 == null) {
                        GL11.glDisable(3553);
                     }

                     if (DefaultShader.isActive) {
                        SceneShaderStore.defaultShader.setTextureActive(false);
                     }

                     RingBuffer.this.lastRenderedTexture0 = null;
                     RingBuffer.this.lastRenderedTexture1 = null;
                     RingBuffer.this.lastRenderedTexture2 = null;
                     RingBuffer.this.restoreBoundTextures = false;
                  }

                  if (DefaultShader.isActive) {
                     SceneShaderStore.defaultShader.setZ(this.z);
                     SceneShaderStore.defaultShader.setChunkDepth(this.chunkDepth);
                  }

                  if (this.texture0 != RingBuffer.this.lastRenderedTexture0) {
                     if (this.texture0 != null) {
                        if (RingBuffer.this.lastRenderedTexture0 == null) {
                           GL11.glEnable(3553);
                        }

                        this.texture0.bind();
                        if (DefaultShader.isActive) {
                           SceneShaderStore.defaultShader.setTextureActive(true);
                        }
                     } else {
                        GL11.glDisable(3553);
                        Texture.lastTextureID = 0;
                        GL11.glBindTexture(3553, 0);
                        if (DefaultShader.isActive) {
                           SceneShaderStore.defaultShader.setTextureActive(false);
                        }
                     }

                     RingBuffer.this.lastRenderedTexture0 = this.texture0;
                  }

                  if (DebugOptions.instance.checks.boundTextures.getValue()) {
                     RingBuffer.this.debugBoundTexture(RingBuffer.this.lastRenderedTexture0, 33984);
                  }

                  if (this.texture1 != RingBuffer.this.lastRenderedTexture1) {
                     GL13.glActiveTexture(33985);
                     if (this.texture1 != null) {
                        GL11.glBindTexture(3553, this.texture1.getID());
                     } else {
                        GL11.glDisable(3553);
                     }

                     GL13.glActiveTexture(33984);
                     RingBuffer.this.lastRenderedTexture1 = this.texture1;
                  }

                  if (this.texture2 != RingBuffer.this.lastRenderedTexture2) {
                     GL13.glActiveTexture(33986);
                     if (this.texture2 != null) {
                        GL11.glBindTexture(3553, this.texture2.getID());
                     } else {
                        GL11.glDisable(3553);
                     }

                     GL13.glActiveTexture(33984);
                     RingBuffer.this.lastRenderedTexture2 = this.texture2;
                  }

                  if (this.length != 0) {
                     if (this.length == -1) {
                        RingBuffer.this.restoreVbos = true;
                     } else {
                        if (RingBuffer.this.restoreVbos) {
                           RingBuffer.this.restoreVbos = false;
                           RingBuffer.this.vbo[RingBuffer.this.sequence].bind();
                           if (RingBuffer.this.pzoptShared) pzopt.RingIndex.bindIndices(); else // pzopt: ringSharedIndex, the static index buffer
                           RingBuffer.this.ibo[RingBuffer.this.sequence].bind();
                           GL13.glActiveTexture(33984);
                           int pzoptStride = 36 + 4 * RingBuffer.this.pzoptPad; // pzopt: devRingPad, the vertex stride of this frame
                           GL20.glVertexAttribPointer(0, 2, 5126, false, pzoptStride, 0L); // pzopt
                           GL20.glVertexAttribPointer(1, 2, 5126, false, pzoptStride, 8L); // pzopt
                           GL20.glVertexAttribPointer(2, 4, 5121, true, pzoptStride, 16L); // pzopt
                           GL20.glVertexAttribPointer(3, 2, 5126, false, pzoptStride, 20L); // pzopt
                           GL20.glVertexAttribPointer(4, 2, 5126, false, pzoptStride, 28L); // pzopt
                        }

                        assert GL11.glGetInteger(34964) == RingBuffer.this.vbo[RingBuffer.this.sequence].getID();
                        if (this.style.getRenderSprite()) {
                           try (AbstractPerformanceProfileProbe i = RingBuffer.this.drawRangleElements.profile()) { // pzopt: decompiler fix, the jar's try-with-resources (Vineflower's expansion compiled to other bytecode)
                              RingBuffer.this.drawElements(this.start, this.length, this.startIndex, this.endIndex);
                           } // pzopt: decompiler fix
                        } else {
                           this.style.render(this.start, this.startIndex);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   public enum WallShaderTexRender {
      All,
      LeftOnly,
      RightOnly;
   }

   private static final class s_performance {
      static final PerformanceProfileProbe ringBufferBegin = new PerformanceProfileProbe("RingBuffer.begin");
      static final PerformanceProfileProbe ringBufferNext = new PerformanceProfileProbe("RingBuffer.next");
      static final PerformanceProfileProbe ringBufferRender = new PerformanceProfileProbe("RingBuffer.render");
      static final PerformanceProfileProbe spriteRendererBuildDrawBuffer = new PerformanceProfileProbe("SpriteRenderer.buildDrawBuffer");
   }
}
