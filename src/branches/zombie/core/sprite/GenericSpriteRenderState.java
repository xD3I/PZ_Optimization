package zombie.core.sprite;

import gnu.trove.map.hash.TIntObjectHashMap;
import imgui.ImDrawData;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import zombie.core.Color;
import zombie.core.SpriteRenderer.WallShaderTexRender;
import zombie.core.Styles.AbstractStyle;
import zombie.core.Styles.Style;
import zombie.core.Styles.TransparentStyle;
import zombie.core.math.PZMath;
import zombie.core.opengl.Shader;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.skinnedmodel.ModelManager.ModelSlot;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.core.textures.TextureDraw.GenericDrawer;
import zombie.core.textures.TextureDraw.Type;
import zombie.iso.fboRenderChunk.FBORenderChunk;

public abstract class GenericSpriteRenderState {
   private static final int INITIAL_SLOTS = 2048;
   private static final int RELEASE_PER_FRAME = 8;
   public final int index;
   public TextureDraw[] sprite = new TextureDraw[2048];
   public Style[] style = new Style[2048];
   public int numSprites;
   private int liveSprites;
   public TextureFBO fbo;
   public boolean rendered;
   private boolean isRendering;
   public final ArrayList<TextureDraw> postRender = new ArrayList<>();
   public AbstractStyle defaultStyle = TransparentStyle.instance;
   public boolean cursorVisible = true;
   public final TIntObjectHashMap<FBORenderChunk> cachedRenderChunkIndexMap = new TIntObjectHashMap();
   public static final byte UVCA_NONE = -1;
   public static final byte UVCA_CIRCLE = 1;
   public static final byte UVCA_NOCIRCLE = 2;
   public static final byte UVCA_DEPTHTEXTURE = 3;
   private byte useVertColorsArray = -1;
   private int texture2Color0;
   private int texture2Color1;
   private int texture2Color2;
   private int texture2Color3;
   private WallShaderTexRender wallShaderTexRender;
   private Texture texture1Cutaway;
   private int texture1CutawayX;
   private int texture1CutawayY;
   private int texture1CutawayW;
   private int texture1CutawayH;
   private Texture texture2Cutaway;

   protected GenericSpriteRenderState(int index) {
      this.index = index;
   }

   public void onRendered() {
      this.isRendering = false;
      this.rendered = true;
   }

   public void onRenderAcquired() {
      this.isRendering = true;
   }

   public boolean isRendering() {
      return this.isRendering;
   }

   public void onReady() {
      this.rendered = false;
   }

   public boolean isReady() {
      return !this.rendered;
   }

   public boolean isRendered() {
      return this.rendered;
   }

   public void CheckSpriteSlots() {
      if (this.numSprites == this.sprite.length) {
         int newLength = this.numSprites * 3 / 2 + 1;
         this.sprite = Arrays.copyOf(this.sprite, newLength);
         this.style = Arrays.copyOf(this.style, newLength);
      }

      if (this.sprite[this.numSprites] == null) {
         this.sprite[this.numSprites] = new TextureDraw();
         this.liveSprites = this.numSprites + 1;
      }
   }

   public static void clearSprites(List<TextureDraw> postRender) {
      for (int i = 0; i < postRender.size(); i++) {
         postRender.get(i).postRender();
      }

      postRender.clear();
   }

   public void clear() {
      clearSprites(this.postRender);
      this.releaseUnusedSprites();
      this.numSprites = 0;
      this.cachedRenderChunkIndexMap.clear();
   }

   private void releaseUnusedSprites() {
      for (int n = 0; n < 8 && this.liveSprites > this.numSprites; n++) {
         this.sprite[--this.liveSprites] = null;
      }
   }

   public void glDepthMask(boolean b) {
      this.CheckSpriteSlots();
      TextureDraw.glDepthMask(this.sprite[this.numSprites], b);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void renderflipped(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      this.render(tex, x, y, width, height, r, g, b, a, texdModifier);
      this.sprite[this.numSprites - 1].flipped = true;
   }

   public void drawSkyBox(Shader shader, int playerIndex, int apiId, int bufferId) {
      this.CheckSpriteSlots();
      TextureDraw.drawSkyBox(this.sprite[this.numSprites], shader, playerIndex, apiId, bufferId);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void drawWater(Shader shader, int playerIndex, int firstSquare, int numSquares, boolean bShore) {
      this.CheckSpriteSlots();
      shader.startMainThread(this.sprite[this.numSprites], playerIndex);
      TextureDraw.drawWater(this.sprite[this.numSprites], shader, playerIndex, firstSquare, numSquares, bShore);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void drawPuddles(int playerIndex, int z, int firstSquare, int numSquares) {
      this.CheckSpriteSlots();
      TextureDraw.drawPuddles(this.sprite[this.numSprites], playerIndex, z, firstSquare, numSquares);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void drawParticles(int playerIndex, int var1, int var2) {
      this.CheckSpriteSlots();
      TextureDraw.drawParticles(this.sprite[this.numSprites], playerIndex, var1, var2);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void glDisable(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glDisable(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void NewFrame() {
      this.CheckSpriteSlots();
      TextureDraw.NewFrame(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDepthFunc(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glDepthFunc(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glEnable(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glEnable(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glStencilMask(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glStencilMask(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glClear(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glClear(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glBindFramebuffer(int binding, int fbo) {
      this.CheckSpriteSlots();
      TextureDraw.glBindFramebuffer(this.sprite[this.numSprites], binding, fbo);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glClearColor(int r, int g, int b, int a) {
      this.CheckSpriteSlots();
      TextureDraw.glClearColor(this.sprite[this.numSprites], r, g, b, a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glClearDepth(float d) {
      this.CheckSpriteSlots();
      TextureDraw.glClearDepth(this.sprite[this.numSprites], d);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glStencilFunc(int a, int b, int c) {
      this.CheckSpriteSlots();
      TextureDraw.glStencilFunc(this.sprite[this.numSprites], a, b, c);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glStencilOp(int a, int b, int c) {
      this.CheckSpriteSlots();
      TextureDraw.glStencilOp(this.sprite[this.numSprites], a, b, c);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glColorMask(int a, int b, int c, int d) {
      this.CheckSpriteSlots();
      TextureDraw.glColorMask(this.sprite[this.numSprites], a, b, c, d);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glAlphaFunc(int a, float b) {
      this.CheckSpriteSlots();
      TextureDraw.glAlphaFunc(this.sprite[this.numSprites], a, b);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glBlendFunc(int a, int b) {
      this.CheckSpriteSlots();
      TextureDraw.glBlendFunc(this.sprite[this.numSprites], a, b);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glBlendFuncSeparate(int a, int b, int c, int d) {
      this.CheckSpriteSlots();
      TextureDraw.glBlendFuncSeparate(this.sprite[this.numSprites], a, b, c, d);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glBlendEquation(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glBlendEquation(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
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
      double depth,
      float r,
      float g,
      float b,
      float a,
      Consumer<TextureDraw> texdModifier
   ) {
      this.render(tex, x1, y1, x2, y2, x3, y3, x4, y4, depth, r, g, b, a, r, g, b, a, r, g, b, a, r, g, b, a, texdModifier);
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
      this.render(tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a, r, g, b, a, r, g, b, a, r, g, b, a, texdModifier);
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
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      int c = Color.colorToABGR(r, g, b, a);
      TextureDraw.Create(
         this.sprite[this.numSprites],
         tex,
         (float)x1,
         (float)y1,
         (float)x2,
         (float)y2,
         (float)x3,
         (float)y3,
         (float)x4,
         (float)y4,
         c,
         c,
         c,
         c,
         (float)u1,
         (float)v1,
         (float)u2,
         (float)v2,
         (float)u3,
         (float)v3,
         (float)u4,
         (float)v4,
         null
      );
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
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
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      TextureDraw.Create(
         this.sprite[this.numSprites],
         tex,
         (float)x1,
         (float)y1,
         (float)x2,
         (float)y2,
         (float)x3,
         (float)y3,
         (float)x4,
         (float)y4,
         r1,
         g1,
         b1,
         a1,
         r2,
         g2,
         b2,
         a2,
         r3,
         g3,
         b3,
         a3,
         r4,
         g4,
         b4,
         a4,
         texdModifier
      );
      if (this.useVertColorsArray != -1) {
         TextureDraw texd = this.sprite[this.numSprites];
         texd.useAttribArray = this.useVertColorsArray;
         texd.tex1Col0 = this.texture2Color0;
         texd.tex1Col1 = this.texture2Color1;
         texd.tex1Col2 = this.texture2Color2;
         texd.tex1Col3 = this.texture2Color3;
      }

      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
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
      double depth,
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
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      TextureDraw.Create(
         this.sprite[this.numSprites],
         tex,
         (float)x1,
         (float)y1,
         (float)x2,
         (float)y2,
         (float)x3,
         (float)y3,
         (float)x4,
         (float)y4,
         r1,
         g1,
         b1,
         a1,
         r2,
         g2,
         b2,
         a2,
         r3,
         g3,
         b3,
         a3,
         r4,
         g4,
         b4,
         a4,
         texdModifier
      );
      TextureDraw texd = this.sprite[this.numSprites];
      if (this.useVertColorsArray != -1) {
         texd.useAttribArray = this.useVertColorsArray;
         texd.tex1Col0 = this.texture2Color0;
         texd.tex1Col1 = this.texture2Color1;
         texd.tex1Col2 = this.texture2Color2;
         texd.tex1Col3 = this.texture2Color3;
      }

      texd.z = (float)depth;
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void setUseVertColorsArray(byte whichShader, int c0, int c1, int c2, int c3) {
      this.useVertColorsArray = whichShader;
      this.texture2Color0 = c0;
      this.texture2Color1 = c1;
      this.texture2Color2 = c2;
      this.texture2Color3 = c3;
   }

   public void clearUseVertColorsArray() {
      this.useVertColorsArray = -1;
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
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      TextureDraw.Create(
         this.sprite[this.numSprites], tex, x1, y1, x2, y2, x3, y3, x4, y4, r1, g1, b1, a1, r2, g2, b2, a2, r3, g3, b3, a3, r4, g4, b4, a4, texdModifier
      );
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void renderline(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, float thickness) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      if (x1 <= x2 && y1 <= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 + thickness,
            y1 - thickness,
            x2 + thickness,
            y2 - thickness,
            x2 - thickness,
            y2 + thickness,
            x1 - thickness,
            y1 + thickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 >= x2 && y1 >= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 + thickness,
            y1 - thickness,
            x1 - thickness,
            y1 + thickness,
            x2 - thickness,
            y2 + thickness,
            x2 + thickness,
            y2 - thickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 >= x2 && y1 <= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x2 - thickness,
            y2 - thickness,
            x1 - thickness,
            y1 - thickness,
            x1 + thickness,
            y1 + thickness,
            x2 + thickness,
            y2 + thickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 <= x2 && y1 >= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 - thickness,
            y1 - thickness,
            x1 + thickness,
            y1 + thickness,
            x2 + thickness,
            y2 + thickness,
            x2 - thickness,
            y2 - thickness,
            r,
            g,
            b,
            a
         );
      }

      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void renderline(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, float baseThickness, float topThickness) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      if (x1 <= x2 && y1 <= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 + baseThickness,
            y1 - baseThickness,
            x2 + topThickness,
            y2 - topThickness,
            x2 - topThickness,
            y2 + topThickness,
            x1 - baseThickness,
            y1 + baseThickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 >= x2 && y1 >= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 + baseThickness,
            y1 - baseThickness,
            x1 - baseThickness,
            y1 + baseThickness,
            x2 - topThickness,
            y2 + topThickness,
            x2 + topThickness,
            y2 - topThickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 >= x2 && y1 <= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x2 - topThickness,
            y2 - topThickness,
            x1 - baseThickness,
            y1 - baseThickness,
            x1 + baseThickness,
            y1 + baseThickness,
            x2 + topThickness,
            y2 + topThickness,
            r,
            g,
            b,
            a
         );
      } else if (x1 <= x2 && y1 >= y2) {
         TextureDraw.Create(
            this.sprite[this.numSprites],
            tex,
            x1 - baseThickness,
            y1 - baseThickness,
            x1 + baseThickness,
            y1 + baseThickness,
            x2 + topThickness,
            y2 + topThickness,
            x2 - topThickness,
            y2 - topThickness,
            r,
            g,
            b,
            a
         );
      }

      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void renderline(Texture tex, int x1, int y1, int x2, int y2, float r, float g, float b, float a) {
      this.renderline(tex, x1, y1, x2, y2, r, g, b, a, 1.0F);
   }

   public void renderlinef(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, int thickness) {
      this.renderline(tex, x1, y1, x2, y2, r, g, b, a, thickness);
   }

   public void renderlinef(Texture tex, float x1, float y1, float x2, float y2, float r, float g, float b, float a, float baseThickness, float topThickness) {
      this.renderline(tex, x1, y1, x2, y2, r, g, b, a, baseThickness, topThickness);
   }

   public void render(Texture tex, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, int c1, int c2, int c3, int c4) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      TextureDraw.Create(this.sprite[this.numSprites], tex, x1, y1, x2, y2, x3, y3, x4, y4, c1, c2, c3, c4);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void render(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      if (tex == null || tex.isReady()) {
         if (a != 0.0F) {
            this.CheckSpriteSlots();
            this.sprite[this.numSprites].reset();
            TextureDraw texd;
            if (this.texture1Cutaway == null && this.texture2Cutaway == null) {
               int col0 = Color.colorToABGR(r, g, b, a);
               float x1 = x;
               float y1 = y;
               float x2 = x + width;
               float y2 = y + height;
               if (this.wallShaderTexRender == null) {
                  texd = TextureDraw.Create(this.sprite[this.numSprites], tex, x1, y1, x2, y1, x2, y2, x1, y2, col0, col0, col0, col0, texdModifier);
               } else {
                  texd = TextureDraw.Create(this.sprite[this.numSprites], tex, this.wallShaderTexRender, x1, y1, x2 - x1, y2 - y1, r, g, b, a, texdModifier);
               }
            } else {
               Texture tex0 = tex;
               Texture tex1 = this.texture1Cutaway;
               Texture tex2 = this.texture2Cutaway;
               float tex0OffsetX = tex0 == null ? 0.0F : tex0.offsetX;
               float tex0OffsetY = tex0 == null ? 0.0F : tex0.offsetY;
               int tex0Width = tex0 == null ? 128 : tex0.getWidth();
               int tex0Height = tex0 == null ? 256 : tex0.getHeight();
               float tex1OffsetX = tex1 == null ? 0.0F : this.texture1CutawayX % 128;
               float tex1OffsetY = tex1 == null ? 0.0F : this.texture1CutawayY % 226;
               int tex1Width = tex1 == null ? 128 : this.texture1CutawayW;
               int tex1Height = tex1 == null ? 226 : this.texture1CutawayH;
               float tex2OffsetX = tex2 == null ? 0.0F : tex2.offsetX;
               float tex2OffsetY = tex2 == null ? 0.0F : tex2.offsetY;
               int tex2Width = tex2 == null ? 128 : tex2.getWidth();
               int tex2Height = tex2 == null ? 256 : tex2.getHeight();
               float x3;
               float x0 = x3 = PZMath.max(tex0OffsetX, tex1OffsetX, tex2OffsetX);
               float x2;
               float x1 = x2 = PZMath.min(tex0OffsetX + tex0Width, tex1OffsetX + tex1Width, tex2OffsetX + tex2Width);
               float y1;
               float y0 = y1 = PZMath.max(tex0OffsetY, tex1OffsetY, tex2OffsetY);
               float y3;
               float y2 = y3 = PZMath.min(tex0OffsetY + tex0Height, tex1OffsetY + tex1Height, tex2OffsetY + tex2Height);
               if (this.wallShaderTexRender == WallShaderTexRender.LeftOnly) {
                  x1 = x2 = PZMath.min(x1, 63.0F);
               }

               if (this.wallShaderTexRender == WallShaderTexRender.RightOnly) {
                  x0 = x3 = PZMath.max(x0, 63.0F);
               }

               int col0 = Color.colorToABGR(r, g, b, a);
               float u0 = 0.0F;
               float v0 = 0.0F;
               float u1 = 1.0F;
               float v1 = 0.0F;
               float u2 = 1.0F;
               float v2 = 1.0F;
               float u3 = 0.0F;
               float v3 = 1.0F;
               if (tex0 != null) {
                  int widthHW = tex0.getWidthHW();
                  int heightHW = tex0.getHeightHW();
                  u0 = (tex0.getXStart() * widthHW + (x0 - tex0OffsetX)) / widthHW;
                  u1 = (tex0.getXStart() * widthHW + (x1 - tex0OffsetX)) / widthHW;
                  u2 = (tex0.getXStart() * widthHW + (x2 - tex0OffsetX)) / widthHW;
                  u3 = (tex0.getXStart() * widthHW + (x3 - tex0OffsetX)) / widthHW;
                  v0 = (tex0.getYStart() * heightHW + (y0 - tex0OffsetY)) / heightHW;
                  v1 = (tex0.getYStart() * heightHW + (y1 - tex0OffsetY)) / heightHW;
                  v2 = (tex0.getYStart() * heightHW + (y2 - tex0OffsetY)) / heightHW;
                  v3 = (tex0.getYStart() * heightHW + (y3 - tex0OffsetY)) / heightHW;
               }

               float left = x - tex0OffsetX;
               float top = y - tex0OffsetY;
               texd = TextureDraw.Create(
                  this.sprite[this.numSprites],
                  tex0,
                  left + x0,
                  top + y0,
                  left + x1,
                  top + y1,
                  left + x2,
                  top + y2,
                  left + x3,
                  top + y3,
                  col0,
                  col0,
                  col0,
                  col0,
                  u0,
                  v0,
                  u1,
                  v1,
                  u2,
                  v2,
                  u3,
                  v3,
                  texdModifier
               );
               if (tex1 != null) {
                  int widthHW = tex1.getWidthHW();
                  int heightHW = tex1.getHeightHW();
                  texd.tex1 = tex1;
                  texd.tex1U0 = (this.texture1CutawayX + (x0 - tex1OffsetX)) / widthHW;
                  texd.tex1U1 = (this.texture1CutawayX + (x1 - tex1OffsetX)) / widthHW;
                  texd.tex1U2 = (this.texture1CutawayX + (x2 - tex1OffsetX)) / widthHW;
                  texd.tex1U3 = (this.texture1CutawayX + (x3 - tex1OffsetX)) / widthHW;
                  texd.tex1V0 = (this.texture1CutawayY + (y0 - tex1OffsetY)) / heightHW;
                  texd.tex1V1 = (this.texture1CutawayY + (y1 - tex1OffsetY)) / heightHW;
                  texd.tex1V2 = (this.texture1CutawayY + (y2 - tex1OffsetY)) / heightHW;
                  texd.tex1V3 = (this.texture1CutawayY + (y3 - tex1OffsetY)) / heightHW;
               }

               if (tex2 != null) {
                  int widthHW = tex2.getWidthHW();
                  int heightHW = tex2.getHeightHW();
                  texd.tex2 = tex2;
                  texd.tex2U0 = (tex2.getXStart() * widthHW + (x0 - tex2OffsetX)) / widthHW;
                  texd.tex2U1 = (tex2.getXStart() * widthHW + (x1 - tex2OffsetX)) / widthHW;
                  texd.tex2U2 = (tex2.getXStart() * widthHW + (x2 - tex2OffsetX)) / widthHW;
                  texd.tex2U3 = (tex2.getXStart() * widthHW + (x3 - tex2OffsetX)) / widthHW;
                  texd.tex2V0 = (tex2.getYStart() * heightHW + (y0 - tex2OffsetY)) / heightHW;
                  texd.tex2V1 = (tex2.getYStart() * heightHW + (y1 - tex2OffsetY)) / heightHW;
                  texd.tex2V2 = (tex2.getYStart() * heightHW + (y2 - tex2OffsetY)) / heightHW;
                  texd.tex2V3 = (tex2.getYStart() * heightHW + (y3 - tex2OffsetY)) / heightHW;
               }
            }

            if (this.useVertColorsArray != -1) {
               texd.useAttribArray = this.useVertColorsArray;
               texd.tex1Col0 = this.texture2Color0;
               texd.tex1Col1 = this.texture2Color1;
               texd.tex1Col2 = this.texture2Color2;
               texd.tex1Col3 = this.texture2Color3;
            }

            this.style[this.numSprites] = this.defaultStyle;
            this.numSprites++;
         }
      }
   }

   public void render(
      Texture tex, Texture tex2, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier
   ) {
      if (tex == null || tex.isReady()) {
         if (a != 0.0F) {
            this.CheckSpriteSlots();
            this.sprite[this.numSprites].reset();
            int col0 = Color.colorToABGR(r, g, b, a);
            float x1 = x;
            float y1 = y;
            float x2 = x + width;
            float y2 = y + height;
            TextureDraw texd;
            if (this.wallShaderTexRender == null) {
               texd = TextureDraw.Create(this.sprite[this.numSprites], tex, x1, y1, x2, y1, x2, y2, x, y2, col0, col0, col0, col0, texdModifier);
            } else {
               texd = TextureDraw.Create(this.sprite[this.numSprites], tex, this.wallShaderTexRender, x1, y1, x2 - x1, y2 - y1, r, g, b, a, texdModifier);
            }

            texd.tex1 = tex2;
            texd.tex1U0 = tex2.getXStart();
            texd.tex1U1 = tex2.getXEnd();
            texd.tex1U2 = tex2.getXEnd();
            texd.tex1U3 = tex2.getXStart();
            texd.tex1V0 = tex2.getYStart();
            texd.tex1V1 = tex2.getYStart();
            texd.tex1V2 = tex2.getYEnd();
            texd.tex1V3 = tex2.getYEnd();
            if (this.useVertColorsArray != -1) {
               texd.useAttribArray = this.useVertColorsArray;
               texd.tex1Col0 = this.texture2Color0;
               texd.tex1Col1 = this.texture2Color1;
               texd.tex1Col2 = this.texture2Color2;
               texd.tex1Col3 = this.texture2Color3;
            }

            if (this.texture1Cutaway != null) {
               texd.tex1 = this.texture1Cutaway;
               float uSpan = this.texture1Cutaway.xEnd - this.texture1Cutaway.xStart;
               float vSpan = this.texture1Cutaway.yEnd - this.texture1Cutaway.yStart;
               float u1 = (float)this.texture1CutawayX / this.texture1Cutaway.getWidth();
               float u2 = (float)(this.texture1CutawayX + this.texture1CutawayW) / this.texture1Cutaway.getWidth();
               float v1 = (float)this.texture1CutawayY / this.texture1Cutaway.getHeight();
               float v2 = (float)(this.texture1CutawayY + this.texture1CutawayH) / this.texture1Cutaway.getHeight();
               texd.tex1U0 = texd.tex1U3 = this.texture1Cutaway.xStart + u1 * uSpan;
               texd.tex1V0 = texd.tex1V1 = this.texture1Cutaway.yStart + v1 * vSpan;
               texd.tex1U1 = texd.tex1U2 = this.texture1Cutaway.xStart + u2 * uSpan;
               texd.tex1V2 = texd.tex1V3 = this.texture1Cutaway.yStart + v2 * vSpan;
            }

            if (this.texture2Cutaway != null) {
               texd.tex2 = this.texture2Cutaway;
               texd.tex2U0 = texd.tex2U3 = this.texture2Cutaway.xStart;
               texd.tex2V0 = texd.tex2V1 = this.texture2Cutaway.yStart;
               texd.tex2U1 = texd.tex2U2 = this.texture2Cutaway.xEnd;
               texd.tex2V2 = texd.tex2V3 = this.texture2Cutaway.yEnd;
               if (this.wallShaderTexRender == WallShaderTexRender.LeftOnly) {
                  texd.tex2U1 = texd.tex2U0 * 0.5F + texd.tex2U1 * 0.5F;
                  texd.tex2U2 = texd.tex2U2 * 0.5F + texd.tex2U3 * 0.5F;
               }

               if (this.wallShaderTexRender == WallShaderTexRender.RightOnly) {
                  texd.tex2U0 = texd.tex2U0 * 0.5F + texd.tex2U1 * 0.5F;
                  texd.tex2U3 = texd.tex2U2 * 0.5F + texd.tex2U3 * 0.5F;
               }
            }

            this.style[this.numSprites] = this.defaultStyle;
            this.numSprites++;
         }
      }
   }

   public void renderRect(int x, int y, int width, int height, float r, float g, float b, float a) {
      if (a != 0.0F) {
         this.CheckSpriteSlots();
         this.sprite[this.numSprites].reset();
         TextureDraw.Create(this.sprite[this.numSprites], null, x, y, width, height, r, g, b, a, null);
         this.style[this.numSprites] = this.defaultStyle;
         this.numSprites++;
      }
   }

   public void renderPoly(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].reset();
      TextureDraw.Create(this.sprite[this.numSprites], null, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void renderPoly(Texture tex, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) {
      if (tex == null || tex.isReady()) {
         this.CheckSpriteSlots();
         this.sprite[this.numSprites].reset();
         TextureDraw.Create(this.sprite[this.numSprites], tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a);
         if (tex != null) {
            float xend = tex.getXEnd();
            float xstart = tex.getXStart();
            float yend = tex.getYEnd();
            float ystart = tex.getYStart();
            TextureDraw texd = this.sprite[this.numSprites];
            texd.u0 = xstart;
            texd.u1 = xend;
            texd.u2 = xend;
            texd.u3 = xstart;
            texd.v0 = ystart;
            texd.v1 = ystart;
            texd.v2 = yend;
            texd.v3 = yend;
         }

         this.style[this.numSprites] = this.defaultStyle;
         this.numSprites++;
      }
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
      if (tex == null || tex.isReady()) {
         this.CheckSpriteSlots();
         this.sprite[this.numSprites].reset();
         TextureDraw.Create(this.sprite[this.numSprites], tex, x1, y1, x2, y2, x3, y3, x4, y4, r, g, b, a);
         if (tex != null) {
            TextureDraw texd = this.sprite[this.numSprites];
            texd.u0 = u1;
            texd.u1 = u2;
            texd.u2 = u3;
            texd.u3 = u4;
            texd.v0 = v1;
            texd.v1 = v2;
            texd.v2 = v3;
            texd.v3 = v4;
         }

         this.style[this.numSprites] = this.defaultStyle;
         this.numSprites++;
      }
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
      if (a != 0.0F) {
         this.CheckSpriteSlots();
         this.sprite[this.numSprites].reset();
         TextureDraw.Create(this.sprite[this.numSprites], tex, x, y, width, height, r, g, b, a, u1, v1, u2, v2, u3, v3, u4, v4, texdModifier);
         this.style[this.numSprites] = this.defaultStyle;
         this.numSprites++;
      }
   }

   public void glBuffer(int i, int p) {
      this.CheckSpriteSlots();
      TextureDraw.glBuffer(this.sprite[this.numSprites], i, p);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoStartFrame(int w, int h, float zoom, int player) {
      this.glDoStartFrame(w, h, zoom, player, false);
   }

   public void glDoStartFrame(int w, int h, float zoom, int player, boolean isTextFrame) {
      this.CheckSpriteSlots();
      TextureDraw.glDoStartFrame(this.sprite[this.numSprites], w, h, zoom, player, isTextFrame);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoStartFrameNoZoom(int w, int h, float zoom, int player) {
      this.CheckSpriteSlots();
      TextureDraw.glDoStartFrameNoZoom(this.sprite[this.numSprites], w, h, zoom, player);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoStartFrameFlipY(int w, int h, float zoom, int player) {
      this.CheckSpriteSlots();
      TextureDraw.glDoStartFrameFlipY(this.sprite[this.numSprites], w, h, zoom, player);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoStartFrameFx(int w, int h, int player) {
      this.CheckSpriteSlots();
      TextureDraw.glDoStartFrameFx(this.sprite[this.numSprites], w, h, player);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glIgnoreStyles(boolean b) {
      this.CheckSpriteSlots();
      TextureDraw.glIgnoreStyles(this.sprite[this.numSprites], b);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void pushIsoView(float ox, float oy, float oz, float useangle, boolean vehicle) {
      this.CheckSpriteSlots();
      TextureDraw.pushIsoView(this.sprite[this.numSprites], ox, oy, oz, useangle, vehicle);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void popIsoView() {
      this.CheckSpriteSlots();
      TextureDraw.popIsoView(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoEndFrame() {
      this.CheckSpriteSlots();
      TextureDraw.glDoEndFrame(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glDoEndFrameFx(int player) {
      this.CheckSpriteSlots();
      TextureDraw.glDoEndFrameFx(this.sprite[this.numSprites], player);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void doCoreIntParam(int id, float val) {
      this.CheckSpriteSlots();
      TextureDraw.doCoreIntParam(this.sprite[this.numSprites], id, val);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glTexParameteri(int a, int b, int c) {
      this.CheckSpriteSlots();
      TextureDraw.glTexParameteri(this.sprite[this.numSprites], a, b, c);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void setCutawayTexture(Texture tex, int x, int y, int w, int h) {
      this.texture1Cutaway = tex;
      this.texture1CutawayX = x;
      this.texture1CutawayY = y;
      this.texture1CutawayW = w;
      this.texture1CutawayH = h;
   }

   public void clearCutawayTexture() {
      this.texture1Cutaway = null;
      this.texture2Cutaway = null;
   }

   public void setCutawayTexture2(Texture tex, int x, int y, int w, int h) {
      this.texture2Cutaway = tex;
   }

   public void setExtraWallShaderParams(WallShaderTexRender wallTexRender) {
      this.wallShaderTexRender = wallTexRender;
   }

   public void ShaderUpdate1i(int shaderID, int uniform, int uniformValue) {
      this.CheckSpriteSlots();
      TextureDraw.ShaderUpdate1i(this.sprite[this.numSprites], shaderID, uniform, uniformValue);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void ShaderUpdate1f(int shaderID, int uniform, float uniformValue) {
      this.CheckSpriteSlots();
      TextureDraw.ShaderUpdate1f(this.sprite[this.numSprites], shaderID, uniform, uniformValue);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void ShaderUpdate2f(int shaderID, int uniform, float value1, float value2) {
      this.CheckSpriteSlots();
      TextureDraw.ShaderUpdate2f(this.sprite[this.numSprites], shaderID, uniform, value1, value2);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void ShaderUpdate3f(int shaderID, int uniform, float value1, float value2, float value3) {
      this.CheckSpriteSlots();
      TextureDraw.ShaderUpdate3f(this.sprite[this.numSprites], shaderID, uniform, value1, value2, value3);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void ShaderUpdate4f(int shaderID, int uniform, float value1, float value2, float value3, float value4) {
      this.CheckSpriteSlots();
      TextureDraw.ShaderUpdate4f(this.sprite[this.numSprites], shaderID, uniform, value1, value2, value3, value4);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glLoadIdentity() {
      this.CheckSpriteSlots();
      TextureDraw.glLoadIdentity(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glGenerateMipMaps(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glGenerateMipMaps(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void glBind(int a) {
      this.CheckSpriteSlots();
      TextureDraw.glBind(this.sprite[this.numSprites], a);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void glViewport(int x, int y, int width, int height) {
      this.CheckSpriteSlots();
      TextureDraw.glViewport(this.sprite[this.numSprites], x, y, width, height);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void drawModel(ModelSlot model) {
      this.CheckSpriteSlots();
      TextureDraw.drawModel(this.sprite[this.numSprites], model);
      assert this.sprite[this.numSprites].drawer != null;
      ArrayList<TextureDraw> postRender = this.postRender;
      postRender.add(this.sprite[this.numSprites]);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
      model.renderRefCount++;
   }

   public TextureDraw drawGeneric(GenericDrawer gd) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].type = Type.DrawModel;
      this.sprite[this.numSprites].drawer = gd;
      this.style[this.numSprites] = this.defaultStyle;
      ArrayList<TextureDraw> postRender = this.postRender;
      postRender.add(this.sprite[this.numSprites]);
      this.numSprites++;
      return this.sprite[this.numSprites - 1];
   }

   public void render(ImDrawData drawData) {
      this.CheckSpriteSlots();
      this.sprite[this.numSprites].type = Type.DrawImGui;
      this.sprite[this.numSprites].imDrawData = drawData;
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void drawQueued(ModelSlot model) {
      this.CheckSpriteSlots();
      TextureDraw.DrawQueued(this.sprite[this.numSprites], model);
      assert this.sprite[this.numSprites].drawer != null;
      ArrayList<TextureDraw> postRender = this.postRender;
      postRender.add(this.sprite[this.numSprites]);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
      model.renderRefCount++;
   }

   public void renderQueued() {
      this.CheckSpriteSlots();
      TextureDraw.RenderQueued(this.sprite[this.numSprites]);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void beginProfile(PerformanceProfileProbe probe) {
      this.CheckSpriteSlots();
      TextureDraw.BeginProfile(this.sprite[this.numSprites], probe);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void endProfile(PerformanceProfileProbe probe) {
      this.CheckSpriteSlots();
      TextureDraw.EndProfile(this.sprite[this.numSprites], probe);
      this.style[this.numSprites] = this.defaultStyle;
      this.numSprites++;
   }

   public void StartShader(int iD, int playerIndex) {
      this.CheckSpriteSlots();
      TextureDraw.StartShader(this.sprite[this.numSprites], iD);
      if (iD != 0 && Shader.ShaderMap.containsKey(iD)) {
         ((Shader)Shader.ShaderMap.get(iD)).startMainThread(this.sprite[this.numSprites], playerIndex);
         ArrayList<TextureDraw> postRender = this.postRender;
         postRender.add(this.sprite[this.numSprites]);
      }

      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void StartShader(int iD, int playerIndex, ShaderUniformSetter uniforms) {
      this.CheckSpriteSlots();
      TextureDraw.StartShader(this.sprite[this.numSprites], iD, uniforms);
      if (iD != 0 && Shader.ShaderMap.containsKey(iD)) {
         ((Shader)Shader.ShaderMap.get(iD)).startMainThread(this.sprite[this.numSprites], playerIndex);
         ArrayList<TextureDraw> postRender = this.postRender;
         postRender.add(this.sprite[this.numSprites]);
      }

      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void EndShader() {
      this.CheckSpriteSlots();
      TextureDraw.StartShader(this.sprite[this.numSprites], 0);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void FBORenderChunkStart(int index, boolean bClear) {
      this.CheckSpriteSlots();
      TextureDraw.FBORenderChunkStart(this.sprite[this.numSprites], index, bClear);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void FBORenderChunkEnd() {
      this.CheckSpriteSlots();
      TextureDraw.FBORenderChunkEnd(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void releaseFBORenderChunkLock() {
      this.CheckSpriteSlots();
      TextureDraw.releaseFBORenderChunkLock(this.sprite[this.numSprites]);
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   /** pzopt: B236 / B341, the shader looked up once. */
   public void pzoptBr236_StartShader(int iD, int playerIndex) {
      this.CheckSpriteSlots();
      TextureDraw draw = this.sprite[this.numSprites];
      TextureDraw.StartShader(draw, iD);
      Shader shader = iD == 0 ? null : Shader.ShaderMap.get(iD);
      if (shader != null) {
         shader.startMainThread(draw, playerIndex);
         this.postRender.add(draw);
      }
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void pzoptBr236c_StartShader(int iD, int playerIndex) { // pzopt: check, the map holds no empty places
      pzopt.Br.check(236, iD != 0 && Shader.ShaderMap.containsKey(iD), iD != 0 && Shader.ShaderMap.get(iD) != null);
      this.pzoptStock_StartShader(iD, playerIndex);
   }

   public void pzoptStock_StartShader(int iD, int playerIndex) { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B236 / B341, the shader looked up once. */
   public void pzoptBr236_StartShader(int iD, int playerIndex, ShaderUniformSetter uniforms) {
      this.CheckSpriteSlots();
      TextureDraw draw = this.sprite[this.numSprites];
      TextureDraw.StartShader(draw, iD, uniforms);
      Shader shader = iD == 0 ? null : Shader.ShaderMap.get(iD);
      if (shader != null) {
         shader.startMainThread(draw, playerIndex);
         this.postRender.add(draw);
      }
      this.style[this.numSprites] = TransparentStyle.instance;
      this.numSprites++;
   }

   public void pzoptBr236c_StartShader(int iD, int playerIndex, ShaderUniformSetter uniforms) { // pzopt: check, the map holds no empty places
      pzopt.Br.check(236, iD != 0 && Shader.ShaderMap.containsKey(iD), iD != 0 && Shader.ShaderMap.get(iD) != null);
      this.pzoptStock_StartShader(iD, playerIndex, uniforms);
   }

   public void pzoptStock_StartShader(int iD, int playerIndex, ShaderUniformSetter uniforms) { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B235, the plain sprite (no cutaway texture) in a method small enough to inline, the cutaway arithmetic behind it. */
   public void pzoptBr235_render(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      if (this.texture1Cutaway != null || this.texture2Cutaway != null || this.wallShaderTexRender != null || this.useVertColorsArray != -1) {
         this.pzoptStock_render(tex, x, y, width, height, r, g, b, a, texdModifier);
      } else if (a != 0.0F && (tex == null || tex.isReady())) {
         this.CheckSpriteSlots();
         int n = this.numSprites;
         TextureDraw draw = this.sprite[n];
         draw.reset();
         int col = Color.colorToABGR(r, g, b, a);
         float x2 = x + width, y2 = y + height;
         TextureDraw.Create(draw, tex, x, y, x2, y, x2, y2, x, y2, col, col, col, col, texdModifier);
         this.style[this.numSprites] = this.defaultStyle;
         this.numSprites++;
      }
   }

   public void pzoptStock_render(Texture tex, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) { // pzopt
      throw new IllegalStateException();
   }

}
