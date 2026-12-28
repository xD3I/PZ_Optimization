package zombie.iso.fboRenderChunk;

import gnu.trove.map.hash.TIntObjectHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Stack;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import zombie.IndieGL;
import zombie.core.Core;
import zombie.core.DefaultShader;
import zombie.core.SceneShaderStore;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.debug.DebugOptions;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;
import zombie.iso.PlayerCamera;

public final class FBORenderChunkManager {
   public static FBORenderChunkManager instance = new FBORenderChunkManager();
   final HashMap<Integer, ArrayList<FBORenderChunk>> sizeChunkStore = new HashMap();
   final Stack<FBORenderChunk> toRecycle = new Stack();
   public final HashSet<IsoChunk> chunkFullMap = new HashSet();
   public final HashMap<Integer, FBORenderChunk> chunks = new HashMap();
   public final ArrayList<FBORenderChunk> toRenderThisFrame = new ArrayList();
   private final ArrayList<FBORenderChunk> tempRenderChunks = new ArrayList();
   public FBORenderChunk renderThreadCurrent;
   int rcIndex;
   float yoff;
   float xoff;
   boolean caching;
   public FBORenderChunk renderChunk;
   public Texture combinedTexture;
   public Texture combinedDepthTexture;
   private TextureFBO combinedFbo;
   int pzoptStoreRev; // pzopt: loops=X4, moves when sizeChunkStore loses its lists

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.fboRenderChunk.FBORenderChunkManager"); // pzopt
   }

   public float getYOffset() {
      return this.yoff;
   }

   public float getXOffset() {
      return this.xoff;
   }

   public void gameLoaded() {
      this.recycle();
      boolean playerIndex = false;
      IsoChunkMap chunkMap = IsoWorld.instance.currentCell.chunkMap[0];
      for (int y = 0; y < 8; ++y) {
         for (int x = 0; x < 8; ++x) {
            IsoChunk chunk = chunkMap.getChunk(x, y);
            if (chunk == null) continue;
            FBORenderLevels renderLevels = chunk.getRenderLevels(0);
            chunk.pzoptAllOff = 0L; // pzopt: loops=B15
            for (int level = chunk.minLevel; level <= chunk.maxLevel; ++level) {
               renderLevels.getOrCreateFBOForLevel(level, 1.0f);
               renderLevels.getOrCreateFBOForLevel(level, 0.5f);
            }
         }
      }
   }

   public void recycle() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_X3)) { // pzopt: loops=X3
         this.pzoptRecycle(); // pzopt: loops=X3
         return; // pzopt: loops=X3
      } // pzopt: loops=X3
      for (int i = 0; i < this.toRecycle.size(); ++i) {
         ArrayList<FBORenderChunk> st;
         FBORenderChunk fboRenderChunk = (FBORenderChunk)this.toRecycle.get(i);
         int sizeIndex = fboRenderChunk.h;
         if (fboRenderChunk.submitted) continue;
         if (this.sizeChunkStore.containsKey(sizeIndex)) {
            st = this.sizeChunkStore.get(sizeIndex);
         } else {
            st = new ArrayList<FBORenderChunk>();
            this.sizeChunkStore.put(sizeIndex, st);
         }
         st.add(fboRenderChunk);
         this.toRecycle.remove(fboRenderChunk);
         --i;
      }
   }

   /** pzopt: loops=X3, the same chunks into the same lists in the same order, what still waits for the render thread closed up in one pass. */
   private void pzoptRecycle() { // pzopt: loops=X3
      Stack<FBORenderChunk> waiting = this.toRecycle; // pzopt: loops=X3
      int n = waiting.size(); // pzopt: loops=X3
      if (n == 0) { // pzopt: loops=X3
         return; // pzopt: loops=X3
      } // pzopt: loops=X3
      int w = 0; // pzopt: loops=X3
      int lastSize = -1; // pzopt: loops=X3
      ArrayList<FBORenderChunk> st = null; // pzopt: loops=X3
      for (int i = 0; i < n; i++) { // pzopt: loops=X3
         FBORenderChunk rc = waiting.get(i); // pzopt: loops=X3
         if (rc.submitted) { // pzopt: loops=X3
            if (w != i) waiting.set(w, rc); // pzopt: loops=X3
            w++; // pzopt: loops=X3
            continue; // pzopt: loops=X3
         } // pzopt: loops=X3
         if (st == null || rc.h != lastSize) { // pzopt: loops=X3
            lastSize = rc.h; // pzopt: loops=X3
            st = this.sizeChunkStore.get(lastSize); // pzopt: loops=X3
            if (st == null) this.sizeChunkStore.put(lastSize, st = new ArrayList<>()); // pzopt: loops=X3
         } // pzopt: loops=X3
         st.add(rc); // pzopt: loops=X3
      } // pzopt: loops=X3
      if (w < n) waiting.setSize(w); // pzopt: loops=X3
   } // pzopt: loops=X3

   public boolean endCaching() {
      if (this.caching) {
         this.renderChunk.endMainThread();
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(Core.getInstance().getScreenWidth(), Core.getInstance().getScreenHeight(), Core.getInstance().getCurrentPlayerZoom(), IsoCamera.frameState.playerIndex);
         this.caching = false;
         return true;
      }
      return false;
   }

   public void submitCachesForFrame() {
      FBORenderChunk renderChunk1;
      int i;
      int playerIndex = IsoCamera.frameState.playerIndex;
      TIntObjectHashMap<FBORenderChunk> cachedRenderChunkIndexMap = SpriteRenderer.instance.getPopulatingState().cachedRenderChunkIndexMap;
      this.tempRenderChunks.clear();
      boolean pzoptEmpty = pzopt.LoopAb.on(pzopt.LoopAb.I_X3) && cachedRenderChunkIndexMap.isEmpty(); // pzopt: loops=X3, nothing of another player in it: nothing to take out
      if (!pzoptEmpty) // pzopt: loops=X3
      cachedRenderChunkIndexMap.forEachValue(fboRenderChunk -> {
         this.tempRenderChunks.add(fboRenderChunk);
         return true;
      });
      for (i = 0; i < this.tempRenderChunks.size(); ++i) {
         renderChunk1 = this.tempRenderChunks.get(i);
         if (renderChunk1.getRenderLevels().getPlayerIndex() != playerIndex) continue;
         cachedRenderChunkIndexMap.remove(renderChunk1.index);
      }
      for (i = 0; i < this.toRenderThisFrame.size(); ++i) {
         renderChunk1 = this.toRenderThisFrame.get(i);
         cachedRenderChunkIndexMap.put(renderChunk1.index, renderChunk1);
         renderChunk1.submitted = true;
      }
   }

   public boolean beginRenderChunkLevel(IsoChunk chunk, int level, float cameraZoom, boolean canRender, boolean canClear) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
      this.renderChunk = renderLevels.getOrCreateFBOForLevel(level, cameraZoom);
      int textureWidth = this.renderChunk.w;
      this.xoff = (float)textureWidth / 2.0f;
      this.yoff = (this.renderChunk.getTopLevel() - this.renderChunk.getMinLevel() + 1) * 192;
      this.yoff += (float)(this.renderChunk.getMinLevel() * 192);
      this.yoff += (float)FBORenderLevels.extraHeightForJumboTrees(this.renderChunk.getMinLevel(), this.renderChunk.getTopLevel());
      if (renderLevels.isDirty(level, cameraZoom)) {
         if (level == this.renderChunk.getMinLevel()) {
            this.caching = true;
            SpriteRenderer.instance.glDoEndFrame();
            SpriteRenderer.instance.glDoStartFrameFlipY(this.renderChunk.w, this.renderChunk.h, this.renderChunk.highRes ? 1.0f : 0.0f, playerIndex);
            this.renderChunk.beginMainThread(true);
         }
         return true;
      }
      return false;
   }

   public void endRenderChunkLevel(IsoChunk chunk, int level, float cameraZoom, boolean clearDirty) {
      if (this.renderChunk.isTopLevel(level)) {
         if (this.isCaching()) {
            int playerIndex = IsoCamera.frameState.playerIndex;
            FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
            if (clearDirty) {
               renderLevels.clearDirty(level, cameraZoom);
            }
            this.endCaching();
         }
         this.toRenderThisFrame.add(this.renderChunk);
         this.renderChunk = null;
      }
   }

   public void clearCache() {
      for (IsoChunk chunk : this.chunkFullMap) {
         for (int playerIndex = 0; playerIndex < 4; ++playerIndex) {
            FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
            renderLevels.clearCache();
         }
      }
      this.chunkFullMap.clear();
      this.chunks.clear();
   }

   protected void addToStore(FBORenderChunk val) {
      if (this.toRecycle.contains(val)) {
         return;
      }
      this.toRecycle.add(val);
   }

   public void freeChunk(IsoChunk chunk) {
      for (int playerIndex = 0; playerIndex < 4; ++playerIndex) {
         chunk.getRenderLevels(playerIndex).freeChunk();
      }
   }

   public FBORenderChunk getFullRenderChunk(IsoChunk c, int w, int h) {
      FBORenderChunk rc;
      ArrayList<FBORenderChunk> st = this.sizeChunkStore.get(h);
      boolean isNew = false;
      if (st != null && !st.isEmpty()) {
         rc = st.removeLast();
      } else {
         rc = new FBORenderChunk();
         isNew = true;
      }
      rc.chunk = c;
      rc.w = w;
      rc.h = h;
      if (rc.index == -1) {
         rc.index = this.rcIndex++;
      }
      this.chunkFullMap.add(c);
      this.chunks.put(rc.index, rc);
      if (isNew || rc.tex == null) { // pzopt: chunkShrink, a stored one whose textures were given back
         rc.preInit();
      }
      return rc;
   }

   public boolean isCaching() {
      return this.caching;
   }

   public void renderThreadChunkEnd() {
      if (this.renderThreadCurrent == null) {
         return;
      }
      if (pzopt.FarLod.ON) pzopt.FarLod.endRenderThread(this.renderThreadCurrent); else // pzopt: farLod / chunkShrink, the mipmaps of the texture that was drawn into
      this.renderThreadCurrent.endRenderThread();
      this.renderThreadCurrent = null;
   }

   public void renderThreadChunkStart(int index, boolean bClear) {
      this.renderThreadCurrent = (FBORenderChunk)SpriteRenderer.instance.getRenderingState().cachedRenderChunkIndexMap.get(index);
      if (this.renderThreadCurrent == null) {
         return;
      }
      if (pzopt.FarLod.SHRINK) pzopt.FarLod.beginRenderThread(this.renderThreadCurrent, bClear); else // pzopt: chunkShrink, the shared full-size target
      this.renderThreadCurrent.beginRenderThread(bClear);
   }

   private void checkCombinedFBO() {
      int width = (int)Math.ceil((float)Core.width * 2.5f);
      int height = (int)Math.ceil((float)Core.height * 2.5f);
      if (this.combinedFbo == null || this.combinedFbo.getWidth() != width || this.combinedFbo.getHeight() != height) {
         if (this.combinedFbo != null) {
            this.combinedFbo.destroy();
         }
         this.combinedTexture = new Texture(width, height, 16);
         this.combinedDepthTexture = new Texture(width, height, 512);
         this.combinedFbo = new TextureFBO(this.combinedTexture, this.combinedDepthTexture, false);
      }
   }

   public void startFrame() {
      this.toRenderThisFrame.clear();
   }

   public void endFrame() {
      int offscreenHeight;
      int offscreenWidth;
      int playerIndex;
      if (!DebugOptions.instance.fboRenderChunk.renderChunkTextures.getValue()) {
         instance.submitCachesForFrame();
         SpriteRenderer.instance.releaseFBORenderChunkLock();
         return;
      }
      if (DebugOptions.instance.fboRenderChunk.combinedFbo.getValue() && !this.toRenderThisFrame.isEmpty()) {
         playerIndex = IsoCamera.frameState.playerIndex;
         offscreenWidth = Core.getInstance().getOffscreenWidth(playerIndex);
         offscreenHeight = Core.getInstance().getOffscreenHeight(playerIndex);
         SpriteRenderer.instance.glDoEndFrame();
         this.checkCombinedFBO();
         SpriteRenderer.instance.glDoStartFrameNoZoom(this.combinedTexture.getWidth(), this.combinedTexture.getHeight(), 1.0f, playerIndex);
         SpriteRenderer.instance.glBuffer(10, playerIndex);
         for (int i = 0; i < this.toRenderThisFrame.size(); ++i) {
            FBORenderChunk renderChunk1 = this.toRenderThisFrame.get(i);
            if (renderChunk1.getRenderLevels().getPlayerIndex() != playerIndex) continue;
            renderChunk1.renderInWorldMainThread();
         }
         SpriteRenderer.instance.glBuffer(11, playerIndex);
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(Core.width, Core.height, 1.0f, IsoCamera.frameState.playerIndex);
         IndieGL.enableDepthTest();
         IndieGL.glDepthFunc(519);
         IndieGL.glDepthMask(true);
         IndieGL.glBlendFunc(770, 771);
         float zoom = Core.getInstance().getZoom(playerIndex);
         if (SceneShaderStore.chunkRenderShader != null) {
            IndieGL.StartShader(SceneShaderStore.chunkRenderShader.getID());
            int numSprites = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
            TextureDraw texd = SpriteRenderer.instance.states.getPopulatingActiveState().sprite[numSprites - 1];
            texd.tex1 = this.combinedDepthTexture;
            texd.chunkDepth = 0.0f;
         }
         if (this.combinedTexture.getTextureId() != null) {
            this.combinedTexture.getTextureId().setMinFilter(9729);
            this.combinedTexture.getTextureId().setMagFilter(9729);
         }
         PlayerCamera camera = IsoCamera.cameras[playerIndex];
         this.combinedTexture.rendershader2(0.0f + camera.fixJigglyModelsX, 0.0f + camera.fixJigglyModelsY, Core.width, Core.height, 0, this.combinedTexture.getHeight() - (int)((float)Core.height * zoom), (int)((float)Core.width * zoom), (int)((float)Core.height * zoom), 1.0f, 1.0f, 1.0f, 1.0f);
         if (SceneShaderStore.chunkRenderShader != null) {
            IndieGL.EndShader();
         }
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      }
      if (!DebugOptions.instance.fboRenderChunk.combinedFbo.getValue() && !this.toRenderThisFrame.isEmpty()) {
         playerIndex = IsoCamera.frameState.playerIndex;
         offscreenWidth = Core.getInstance().getOffscreenWidth(playerIndex);
         offscreenHeight = Core.getInstance().getOffscreenHeight(playerIndex);
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrameNoZoom(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
         for (int i = 0; i < this.toRenderThisFrame.size(); ++i) {
            FBORenderChunk renderChunk1 = this.toRenderThisFrame.get(i);
            if (renderChunk1.getRenderLevels().getPlayerIndex() != playerIndex) continue;
            renderChunk1.renderInWorldMainThread();
         }
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      }
      instance.submitCachesForFrame();
      SpriteRenderer.instance.releaseFBORenderChunkLock();
   }

   public void startDrawingCombined() {
      GL11.glEnable(2929);
      GL11.glDepthFunc(519);
      GL11.glDepthMask(true);
      this.combinedFbo.startDrawing(true, false);
      GL11.glClearDepth(1.0);
      GL11.glClear(256);
   }

   public void endDrawingCombined() {
      this.combinedFbo.endDrawing();
      GL20.glUseProgram(0);
      DefaultShader.isActive = false;
      ShaderHelper.forgetCurrentlyBound();
   }

   public void Reset() {
      this.clearCache();
      this.recycle();
      for (ArrayList<FBORenderChunk> renderChunks : this.sizeChunkStore.values()) {
         for (FBORenderChunk renderChunk : renderChunks) {
            if (renderChunk.fbo == null) continue;
            renderChunk.fbo.destroy();
            renderChunk.fbo = null;
         }
         renderChunks.clear();
      }
      this.sizeChunkStore.clear();
      if (pzopt.LoopAb.X4) this.pzoptStoreRev++; // pzopt: loops=X4
      this.renderChunk = null;
   }
}

