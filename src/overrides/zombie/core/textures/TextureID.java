package zombie.core.textures;

import java.io.BufferedInputStream;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import org.lwjgl.opengl.GL11;
import org.lwjglx.BufferUtils;
import org.lwjglx.opengl.Display;
import zombie.IndieGL;
import zombie.asset.Asset;
import zombie.asset.AssetManager;
import zombie.asset.AssetPath;
import zombie.asset.AssetType;
import zombie.asset.Asset.State;
import zombie.asset.AssetManager.AssetParams;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.opengl.PZGLUtil;
import zombie.core.opengl.RenderThread;
import zombie.core.utils.BooleanGrid;
import zombie.core.utils.DirectBufferAllocator;
import zombie.core.utils.WrappedBuffer;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.fileSystem.FileSystem.SubTexture;
import zombie.interfaces.IDestroyable;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;

public final class TextureID extends Asset implements IDestroyable, Serializable {
   private static final long serialVersionUID = 4409253583065563738L;
   public static long totalGraphicMemory;
   public static boolean useFiltering;
   public static boolean useCompression = true;
   public static boolean useCompressionOption = true;
   public static float totalMemUsed;
   private static final boolean FREE_MEMORY = true;
   private static final HashMap<Integer, String> TextureIDMap = new HashMap<>();
   protected String pathFileName;
   protected boolean solid;
   protected int width;
   protected int widthHw;
   protected int height;
   protected int heightHw;
   protected transient ImageData data;
   protected transient int id = -1;
   private int glMagFilter = -1;
   private int glMinFilter = -1;
   private int pzoptSentMin = -1, pzoptSentMag = -1; // pzopt: texParamCache, the filters last sent to this GL name (-1 unknown)
   ArrayList<AlphaColorIndex> alphaList;
   int referenceCount;
   BooleanGrid mask;
   protected int flags = 0;
   public TextureID.TextureIDAssetParams assetParams;
   private int format = 6408;
   private int internalFormat = 6408;
   public static final IntBuffer deleteTextureIDS = BufferUtils.createIntBuffer(20);
   public static final AssetType ASSET_TYPE = new AssetType("TextureID");

   public TextureID(AssetPath path, AssetManager manager, TextureID.TextureIDAssetParams params) {
      super(path, manager);
      this.assetParams = params;
      this.flags = params == null ? 0 : this.assetParams.flags;
   }

   protected TextureID() {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      this.onCreated(State.READY);
   }

   public TextureID(int width, int height, int flags) {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = new TextureID.TextureIDAssetParams();
      this.assetParams.flags = flags;
      if ((flags & 16) == 0 && (flags & 512) == 0) {
         this.data = new ImageData(width, height);
      } else {
         if ((flags & 4) != 0) {
            DebugType.General.warn("FBO incompatible with COMPRESS");
            this.assetParams.flags &= -5;
         }

         this.data = new ImageData(width, height, null);
         if (pzopt.ExactFbo.matches(flags, width, height)) this.data.pzoptExactSize(); // pzopt: exactFramebuffers, a full-screen buffer without the power-of-two rounding
      }

      this.width = this.data.getWidth();
      this.height = this.data.getHeight();
      this.widthHw = this.data.getWidthHW();
      this.heightHw = this.data.getHeightHW();
      this.solid = this.data.isSolid();
      RenderThread.queueInvokeOnRenderContext(() -> this.createTexture(false));
      this.onCreated(State.READY);
   }

   public TextureID(int width, int height, int flags, int format, int internalFormat) {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = new TextureID.TextureIDAssetParams();
      this.assetParams.flags = flags;
      if ((flags & 16) == 0 && (flags & 512) == 0) {
         this.data = new ImageData(width, height);
      } else {
         if ((flags & 4) != 0) {
            DebugType.General.warn("FBO incompatible with COMPRESS");
            this.assetParams.flags &= -5;
         }

         this.data = new ImageData(width, height, null);
      }

      this.width = this.data.getWidth();
      this.height = this.data.getHeight();
      this.widthHw = this.data.getWidthHW();
      this.heightHw = this.data.getHeightHW();
      this.solid = this.data.isSolid();
      this.format = format;
      this.internalFormat = internalFormat;
      RenderThread.queueInvokeOnRenderContext(() -> this.createTexture(false));
      this.onCreated(State.READY);
   }

   public TextureID(int width, int height, int flags, boolean defered) {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = new TextureID.TextureIDAssetParams();
      this.assetParams.flags = flags;
      if ((flags & 16) == 0 && (flags & 512) == 0) {
         this.data = new ImageData(width, height);
      } else {
         if ((flags & 4) != 0) {
            DebugType.General.warn("FBO incompatible with COMPRESS");
            this.assetParams.flags &= -5;
         }

         this.data = new ImageData(width, height, null);
      }

      this.width = this.data.getWidth();
      this.height = this.data.getHeight();
      this.widthHw = this.data.getWidthHW();
      this.heightHw = this.data.getHeightHW();
      this.solid = this.data.isSolid();
      this.createTexture(false);
      this.onCreated(State.READY);
   }

   public TextureID(ImageData image) {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      this.data = image;
      RenderThread.invokeOnRenderContext(this::createTexture);
      this.onCreated(State.READY);
   }

   public TextureID(int width, int height, ByteBuffer pixels) {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      int bpp = 4;
      int widthHw = PZMath.smallestEncompassingPowerOfTwo(width);
      int heightHw = PZMath.smallestEncompassingPowerOfTwo(height);
      WrappedBuffer wrappedBuffer = DirectBufferAllocator.allocate(widthHw * heightHw * 4);

      for (int y = 0; y < height; y++) {
         wrappedBuffer.getBuffer().put(y * widthHw * 4, pixels, y * width * 4, width * 4);
      }

      wrappedBuffer.getBuffer().flip();
      this.data = new ImageData(width, height, wrappedBuffer);
      RenderThread.invokeOnRenderContext(this::createTexture);
      this.onCreated(State.READY);
   }

   public TextureID(String path, int red, int green, int blue) throws Exception {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      if (path.startsWith("/")) {
         path = path.substring(1);
      }

      int index;
      while ((index = path.indexOf("\\")) != -1) {
         path = path.substring(0, index) + "/" + path.substring(index + 1);
      }

      (this.data = new ImageData(path)).makeTransp((byte)red, (byte)green, (byte)blue);
      if (this.alphaList == null) {
         this.alphaList = new ArrayList<>();
      }

      this.alphaList.add(new AlphaColorIndex(red, green, blue, 0));
      this.pathFileName = path;
      RenderThread.invokeOnRenderContext(this::createTexture);
      this.onCreated(State.READY);
   }

   public TextureID(String path) throws Exception {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      this.data = new ImageData(path);
      if (this.data.getHeight() != -1) {
         this.pathFileName = path;
         RenderThread.invokeOnRenderContext(this::createTexture);
         this.onCreated(State.READY);
      }
   }

   public TextureID(BufferedInputStream b, String path, boolean bDoMask) throws Exception {
      super(null, TextureIDAssetManager.instance);
      this.assetParams = null;
      this.data = new ImageData(b, bDoMask);
      if (bDoMask) {
         this.mask = this.data.mask;
         this.data.mask = null;
      }

      this.pathFileName = path;
      RenderThread.invokeOnRenderContext(this::createTexture);
      this.onCreated(State.READY);
   }

   public static TextureID createSteamAvatar(long steamID) {
      ImageData imageData = ImageData.createSteamAvatar(steamID);
      return imageData == null ? null : new TextureID(imageData);
   }

   public int getID() {
      return this.id;
   }

   public boolean bind() {
      if (this.id == -1 && this.data == null) {
         Texture.getErrorTexture().bind();
         return true;
      } else {
         this.debugBoundTexture();
         return this.id != -1 && this.id == Texture.lastTextureID ? false : this.bindalways();
      }
   }

   public boolean bindalways() {
      this.bindInternal();
      return true;
   }

   private void bindInternal() {
      if (this.id == -1) {
         this.generateHwId(this.data != null && this.data.data != null);
      }

      this.assignFilteringFlags();
      Texture.lastlastTextureID = Texture.lastTextureID;
      Texture.lastTextureID = this.id;
      Texture.bindCount++;
   }

   private void debugBoundTexture() {
      if (DebugOptions.instance.checks.boundTextures.getValue() && Texture.lastTextureID != -1) {
         int unit = GL11.glGetInteger(34016);
         if (unit == 33984) {
            int current = GL11.glGetInteger(32873);
            if (current != Texture.lastTextureID) {
               String currentName = null;
               String lastName = null;

               for (Asset asset : TextureIDAssetManager.instance.getAssetTable().values()) {
                  TextureID textureID = (TextureID)asset;
                  if (textureID.id == Texture.lastTextureID) {
                     lastName = textureID.getPath().getPath();
                  }

                  if (textureID.id == current) {
                     currentName = textureID.getPath().getPath();
                  }
               }

               DebugType.General
                  .error(
                     "Texture.lastTextureID %d name=%s != GL_TEXTURE_BINDING_2D %d name=%s",
                     new Object[]{Texture.lastTextureID, lastName, current, currentName}
                  );
            }
         }
      }
   }

   public void destroy() {
      assert Thread.currentThread() == RenderThread.renderThread;
      if (this.id != -1) {
         if (deleteTextureIDS.position() == deleteTextureIDS.capacity()) {
            deleteTextureIDS.flip();
            GL11.glDeleteTextures(deleteTextureIDS);
            deleteTextureIDS.clear();
         }

         pzopt.GlModern.textureDestroyed(this.id); // pzopt: compositeMdi's bindless measuring variant (devMdiCycle kall), the texture's handles die with it
         deleteTextureIDS.put(this.id);
         this.id = -1;
      }
   }

   public void freeMemory() {
      this.data = null;
   }

   public WrappedBuffer getData() {
      this.bind();
      WrappedBuffer bb = DirectBufferAllocator.allocate(this.heightHw * this.widthHw * 4);
      GL11.glGetTexImage(3553, 0, 6408, 5121, bb.getBuffer());
      GL11.glBindTexture(3553, Texture.lastTextureID = 0); // pzopt: decompiler fix, the jar binds the assigned value (dup), not a second constant
      return bb;
   }

   public void setData(ByteBuffer bdata) {
      if (bdata == null) {
         this.freeMemory();
      } else {
         this.bind();
         GL11.glTexSubImage2D(3553, 0, 0, 0, this.widthHw, this.heightHw, 6408, 5121, bdata);
         if (this.data != null) {
            MipMapLevel wb = this.data.getData();
            ByteBuffer buf = wb.getBuffer();
            bdata.flip();
            buf.clear();
            buf.put(bdata);
            buf.flip();
         }
      }
   }

   public ImageData getImageData() {
      return this.data;
   }

   public void setImageData(ImageData data) {
      data = this.limitMaxSize(data);
      this.data = data;
      this.width = data.getWidth();
      this.height = data.getHeight();
      this.widthHw = data.getWidthHW();
      this.heightHw = data.getHeightHW();
      if (data.mask != null) {
         this.mask = data.mask;
         data.mask = null;
      }

      RenderThread.queueInvokeOnRenderContext(this::createTexture);
   }

   private ImageData limitMaxSize(ImageData data) {
      if (this.assetParams == null) {
         return data;
      }

      int flags = this.assetParams.flags;
      int allFlags = 384;
      if ((flags & 384) == 0) {
         return data;
      }

      int maxSize = Core.getInstance().getMaxTextureSizeFromFlags(flags);
      if (data.getWidth() <= maxSize && data.getHeight() <= maxSize) {
         return data;
      }

      data.preserveTransparentColor = true;
      MipMapLevel mml = data.getData();
      int level = 0;

      while (mml.width > maxSize || mml.height > maxSize) {
         mml = data.getMipMapData(++level);
      }

      WrappedBuffer wrappedBuffer = DirectBufferAllocator.allocate(mml.getBuffer().capacity());
      mml.getBuffer().rewind();
      wrappedBuffer.getBuffer().put(mml.getBuffer());
      wrappedBuffer.getBuffer().rewind();
      ImageData newData = new ImageData(data.getWidth() >> level, data.getHeight() >> level, wrappedBuffer);
      newData.alphaPaddingDone = true;
      data.dispose();
      return newData;
   }

   public String getPathFileName() {
      return this.pathFileName;
   }

   public boolean isDestroyed() {
      return this.id == -1;
   }

   public boolean isSolid() {
      return this.solid;
   }

   private void createTexture() {
      if (this.data != null) {
         this.createTexture(true);
      }
   }

   private void createTexture(boolean setPixels) {
      if (this.id == -1) {
         this.width = this.data.getWidth();
         this.height = this.data.getHeight();
         this.widthHw = this.data.getWidthHW();
         this.heightHw = this.data.getHeightHW();
         this.solid = this.data.isSolid();
         this.generateHwId(setPixels);
      }
   }

   private void generateHwId(boolean setPixels) {
      long pzoptT0 = pzopt.Config.DEV_TEX_LOAD_STATS ? System.nanoTime() : 0L; // pzopt: devTexLoadStats, the upload's render-thread time
      float pzoptMem0 = totalMemUsed; // pzopt: devTexLoadStats, its bytes in the game's own accounting
      pzopt.TexCompress.pollStagingIfLow(); // pzopt: texCompress, releases GPU staging ranges whose fence signalled (tail pass: only when the staging buffer runs low; once a frame after the swap otherwise)
      this.id = pzopt.GlNames.texture(); // pzopt: glNoSync, a pooled name instead of a driver round trip
      this.pzoptSentMin = this.pzoptSentMag = -1; // pzopt: texParamCache, a new name has the GL defaults
      Texture.totalTextureID++;
      if (pzopt.Config.DEV_TEX_CENSUS) { // pzopt: devTexCensus (tail pass), which textures are created during play
         pzopt.TexCensus.add(this.pathFileName, this.width, this.height); // pzopt
      } // pzopt
      GL11.glBindTexture(3553, Texture.lastTextureID = this.id);
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      int flags;
      if (this.assetParams == null) {
         flags = useCompressionOption ? 4 : 0;
      } else {
         flags = this.assetParams.flags;
      }

      boolean bFilterMinNearest = (flags & 1) != 0;
      boolean bFilterMagNearest = (flags & 2) != 0;
      boolean filterFbo = (flags & 16) != 0;
      boolean bFilterMipMaps = (flags & 64) != 0 && !filterFbo && setPixels;
      boolean bUseCompression = (flags & 4) != 0;
      int type = 5121;
      if (bUseCompression && this.internalFormat == 6408 && Display.capabilities.GL_ARB_texture_compression) {
         this.internalFormat = 34030;
      }

      if ((flags & 512) != 0) {
         this.internalFormat = 33189;
         this.glMagFilter = 9728;
         this.glMinFilter = 9728;
         this.format = 6402;
         type = 5123;
      } else {
         this.glMagFilter = bFilterMagNearest ? 9728 : 9729;
         this.glMinFilter = bFilterMipMaps ? 9987 : (bFilterMinNearest ? 9728 : 9729);
      }

      GL11.glTexParameteri(3553, 10241, this.glMinFilter);
      GL11.glTexParameteri(3553, 10240, this.glMagFilter);
      if ((flags & 32) != 0) {
         GL11.glTexParameteri(3553, 10242, 33071);
         GL11.glTexParameteri(3553, 10243, 33071);
      } else {
         GL11.glTexParameteri(3553, 10242, 10497);
         GL11.glTexParameteri(3553, 10243, 10497);
      }

      if (setPixels && this.internalFormat == 34030 && pzopt.TexCompress.upload(this.data, bFilterMipMaps, this.widthHw, this.heightHw)) { // pzopt: texCompress, BC3 levels instead of the driver compressing GL_COMPRESSED_RGBA
         totalMemUsed = totalMemUsed + this.widthHw * this.heightHw * 4; // pzopt: the stock path's accounting (it counts the RGBA bytes)
         PZGLUtil.checkGLErrorThrowTexture("TextureID.texCompress.end", new Object[0]); // pzopt
      } else if (setPixels) { // pzopt: was if (setPixels)
         if (bFilterMipMaps) {
            PZGLUtil.checkGLErrorThrowTexture("TextureID.mipMaps.start", new Object[0]);
            int mipMapCount = this.data.getMipMapCount();
            int mipLevelStart = PZMath.min(0, mipMapCount - 1);
            int mipLevelEnd = mipMapCount;

            for (int mipLevel = mipLevelStart; mipLevel < mipLevelEnd; mipLevel++) {
               MipMapLevel mipMap = this.data.getMipMapData(mipLevel);
               int mipWidth = mipMap.width;
               int mipHeight = mipMap.height;
               totalMemUsed = totalMemUsed + mipMap.getDataSize();
               GL11.glTexImage2D(3553, mipLevel - mipLevelStart, this.internalFormat, mipWidth, mipHeight, 0, 6408, 5121, mipMap.getBuffer());
               PZGLUtil.checkGLErrorThrowTexture("TextureID.mipMaps[%d].end", new Object[]{mipLevel});
            }

            PZGLUtil.checkGLErrorThrowTexture("TextureID.mipMaps.end", new Object[0]);
         } else {
            PZGLUtil.checkGLErrorThrowTexture("TextureID.noMips.start", new Object[0]);
            totalMemUsed = totalMemUsed + this.widthHw * this.heightHw * 4;
            GL11.glTexImage2D(3553, 0, this.internalFormat, this.widthHw, this.heightHw, 0, 6408, 5121, this.data.getData().getBuffer());
            PZGLUtil.checkGLErrorThrowTexture("TextureID.noMips.end", new Object[0]);
         }
      } else {
         GL11.glTexImage2D(3553, 0, this.internalFormat, this.widthHw, this.heightHw, 0, this.format, type, (ByteBuffer)null);
         totalMemUsed = totalMemUsed + this.widthHw * this.heightHw * 4;
      }

      if (this.data != null) {
         this.data.dispose();
      }

      this.data = null;
      if (this.assetParams != null) {
         this.assetParams.subTexture = null;
         this.assetParams = null;
      }

      if (pzoptT0 != 0L) { // pzopt: devTexLoadStats
         pzopt.TexLoadStats.add(this.pathFileName != null ? this.pathFileName : this.getPath() == null ? null : this.getPath().getPath(), this.width, this.height, // pzopt
            System.nanoTime() - pzoptT0, (long)(totalMemUsed - pzoptMem0)); // pzopt
      } // pzopt
      TextureIDMap.put(this.id, this.pathFileName);
      PZGLUtil.checkGLErrorThrowTexture("generateHwId id:%d pathFileName:%s", new Object[]{this.id, this.pathFileName});
   }

   private void assignFilteringFlags() {
      GL11.glBindTexture(3553, this.id);
      if (pzopt.Config.TEX_PARAM_CACHE) { // pzopt: texParamCache, the filters the stock sequence below leaves, sent only when they changed
         this.pzoptAssignFilteringCached(); // pzopt
         return; // pzopt
      } // pzopt
      if (this.width == 1 && this.height == 1) {
         GL11.glTexParameteri(3553, 10241, 9728);
         GL11.glTexParameteri(3553, 10240, 9728);
      } else {
         if (PerformanceSettings.fboRenderChunk
            && Core.getInstance().getOffscreenBuffer() != null
            && this == ((Texture)Core.getInstance().getOffscreenBuffer().getTexture()).dataid) {
            this.glMinFilter = Core.getInstance().getScreenFilter();
            this.glMagFilter = this.glMinFilter;
         }

         GL11.glTexParameteri(3553, 10241, this.glMinFilter);
         GL11.glTexParameteri(3553, 10240, pzopt.SpriteFilter.magFilter(this.glMagFilter)); // pzopt: sprite filter, a chunk texture in the composite
         if ((this.flags & 64) != 0
            && DebugOptions.instance.isoSprite.nearestMagFilterAtMinZoom.getValue()
            && this.isMinZoomLevel()
            && this.glMagFilter != 9728) {
            GL11.glTexParameteri(3553, 10240, 9728);
         }

         if (PerformanceSettings.fboRenderChunk
            && (!DebugOptions.instance.fboRenderChunk.mipMaps.getValue() || FBORenderChunkManager.instance.renderThreadCurrent != null)
            && (this.flags & 64) != 0) {
            GL11.glTexParameteri(3553, 10241, 9728);
            GL11.glTexParameteri(3553, 10240, 9728);
         }

         if (DebugOptions.instance.isoSprite.forceLinearMagFilter.getValue() && this.glMagFilter != 9729) {
            GL11.glTexParameteri(3553, 10240, 9729);
         }

         if (DebugOptions.instance.isoSprite.forceNearestMagFilter.getValue() && this.glMagFilter != 9728) {
            GL11.glTexParameteri(3553, 10240, 9728);
         }

         if (DebugOptions.instance.isoSprite.forceNearestMipMapping.getValue() && this.glMinFilter == 9987) {
            GL11.glTexParameteri(3553, 10241, 9986);
         }

         if (DebugOptions.instance.isoSprite.textureWrapClampToEdge.getValue()) {
            GL11.glTexParameteri(3553, 10242, 33071);
            GL11.glTexParameteri(3553, 10243, 33071);
         }

         if (DebugOptions.instance.isoSprite.textureWrapRepeat.getValue()) {
            GL11.glTexParameteri(3553, 10242, 10497);
            GL11.glTexParameteri(3553, 10243, 10497);
         }

         PZGLUtil.checkGLErrorThrowTexture("assignFilteringFlags id:%d pathFileName:%s", new Object[]{this.id, this.pathFileName});
      }
   }

   /** pzopt: texParamCache, assignFilteringFlags' result (the last value of each filter its sequence sets) sent only on change. */
   private void pzoptAssignFilteringCached() { // pzopt
      int min, mag; // pzopt
      boolean screen = false; // pzopt
      if (this.width == 1 && this.height == 1) { // pzopt
         min = mag = 9728; // pzopt
      } else { // pzopt
         if (PerformanceSettings.fboRenderChunk && Core.getInstance().getOffscreenBuffer() != null // pzopt
            && this == ((Texture)Core.getInstance().getOffscreenBuffer().getTexture()).dataid) { // pzopt
            this.glMinFilter = Core.getInstance().getScreenFilter(); // pzopt
            this.glMagFilter = this.glMinFilter; // pzopt
            screen = true; // pzopt: the offscreen buffer is never cached (the upscalers set its filters directly)
         } // pzopt
         min = this.glMinFilter; // pzopt
         mag = pzopt.SpriteFilter.magFilter(this.glMagFilter); // pzopt: sprite filter, a chunk texture in the composite
         if ((this.flags & 64) != 0 && DebugOptions.instance.isoSprite.nearestMagFilterAtMinZoom.getValue() && this.isMinZoomLevel() && this.glMagFilter != 9728) { // pzopt
            mag = 9728; // pzopt
         } // pzopt
         if (PerformanceSettings.fboRenderChunk // pzopt
            && (!DebugOptions.instance.fboRenderChunk.mipMaps.getValue() || FBORenderChunkManager.instance.renderThreadCurrent != null) && (this.flags & 64) != 0) { // pzopt
            min = mag = 9728; // pzopt
         } // pzopt
         if (DebugOptions.instance.isoSprite.forceLinearMagFilter.getValue() && this.glMagFilter != 9729) { // pzopt
            mag = 9729; // pzopt
         } // pzopt
         if (DebugOptions.instance.isoSprite.forceNearestMagFilter.getValue() && this.glMagFilter != 9728) { // pzopt
            mag = 9728; // pzopt
         } // pzopt
         if (DebugOptions.instance.isoSprite.forceNearestMipMapping.getValue() && this.glMinFilter == 9987) { // pzopt
            min = 9986; // pzopt
         } // pzopt
         if (DebugOptions.instance.isoSprite.textureWrapClampToEdge.getValue()) { // pzopt
            GL11.glTexParameteri(3553, 10242, 33071); // pzopt
            GL11.glTexParameteri(3553, 10243, 33071); // pzopt
         } // pzopt
         if (DebugOptions.instance.isoSprite.textureWrapRepeat.getValue()) { // pzopt
            GL11.glTexParameteri(3553, 10242, 10497); // pzopt
            GL11.glTexParameteri(3553, 10243, 10497); // pzopt
         } // pzopt
      } // pzopt
      if (screen || min != this.pzoptSentMin) { // pzopt
         GL11.glTexParameteri(3553, 10241, min); // pzopt
         this.pzoptSentMin = screen ? -1 : min; // pzopt
      } else { // pzopt
         pzopt.DrawStats.texParamSkips++; // pzopt
      } // pzopt
      if (screen || mag != this.pzoptSentMag) { // pzopt
         GL11.glTexParameteri(3553, 10240, mag); // pzopt
         this.pzoptSentMag = screen ? -1 : mag; // pzopt
      } else { // pzopt
         pzopt.DrawStats.texParamSkips++; // pzopt
      } // pzopt
   } // pzopt

   public void setMagFilter(int filter) {
      this.glMagFilter = filter;
   }

   public void setMinFilter(int filter) {
      this.glMinFilter = filter;
   }

   int getMinFilter() {
      return this.glMinFilter;
   }

   int getMagFilter() {
      return this.glMagFilter;
   }

   public boolean hasMipMaps() {
      return this.glMinFilter == 9987;
   }

   private boolean isMaxZoomLevel() {
      return IndieGL.isMaxZoomLevel();
   }

   private boolean isMinZoomLevel() {
      return IndieGL.isMinZoomLevel();
   }

   public void setAssetParams(AssetParams params) {
      this.assetParams = (TextureID.TextureIDAssetParams)params;
      this.flags = this.assetParams == null ? 0 : this.assetParams.flags;
   }

   public AssetType getType() {
      return ASSET_TYPE;
   }

   public static final class TextureIDAssetParams extends AssetParams {
      SubTexture subTexture;
      int flags = 0;
   }

   /** pzopt: B69 (conditions pass), an id that exists asks only whether it is bound; the two -1 questions lie behind it. */
   private boolean pzoptBr69_bind() { // pzopt
      int id = this.id; // pzopt
      if (id != -1) { // pzopt
         this.debugBoundTexture(); // pzopt
         return id != Texture.lastTextureID && this.bindalways(); // pzopt
      } // pzopt
      return this.pzoptStock_bind(); // pzopt
   } // pzopt

   private boolean pzoptStock_bind() { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

   private boolean pzoptBr69c_bind() { // pzopt: check, the answer (bound now or not) told beforehand
      int id = this.id; // pzopt
      boolean ours = id == -1 || id != Texture.lastTextureID; // pzopt
      boolean stock = this.pzoptStock_bind(); // pzopt
      pzopt.Br.check(69, stock, ours); // pzopt
      return stock; // pzopt
   } // pzopt

   /** pzopt: B70, the seven debug options and the offscreen buffer's texture asked once a render frame. */
   private static int pzoptBr70Frame = -1; // pzopt
   private static boolean pzoptBr70Plain, pzoptBr70MinZoom; // pzopt
   private static TextureID pzoptBr70Screen; // pzopt

   private static void pzoptBr70Refresh() { // pzopt
      zombie.debug.options.IsoSprite o = DebugOptions.instance.isoSprite; // pzopt
      pzoptBr70Plain = DebugOptions.instance.fboRenderChunk.mipMaps.getValue() && !o.forceLinearMagFilter.getValue() && !o.forceNearestMagFilter.getValue() // pzopt
         && !o.forceNearestMipMapping.getValue() && !o.textureWrapClampToEdge.getValue() && !o.textureWrapRepeat.getValue(); // pzopt
      pzoptBr70MinZoom = o.nearestMagFilterAtMinZoom.getValue(); // pzopt
      pzoptBr70Screen = Core.getInstance().getOffscreenBuffer() == null ? null : ((Texture)Core.getInstance().getOffscreenBuffer().getTexture()).dataid; // pzopt
      pzoptBr70Frame = pzopt.Br.renderFrames; // pzopt
   } // pzopt

   /** pzopt: B70, the filters of a plain texture: min in the high half, mag in the low one; -1 = the long way. */
   private int pzoptBr70Filters() { // pzopt
      if (pzoptBr70Frame != pzopt.Br.renderFrames) { // pzopt
         pzoptBr70Refresh(); // pzopt
      } // pzopt
      if (!pzoptBr70Plain || this == pzoptBr70Screen) { // pzopt
         return -1; // pzopt
      } // pzopt
      if (this.width == 1 && this.height == 1) { // pzopt
         return 9728 << 16 | 9728; // pzopt
      } // pzopt
      int mag = this.glMagFilter; // pzopt
      if ((this.flags & 64) != 0) { // pzopt
         if (FBORenderChunkManager.instance.renderThreadCurrent != null) { // pzopt
            return 9728 << 16 | 9728; // pzopt
         } // pzopt
         if (mag != 9728 && pzoptBr70MinZoom && this.isMinZoomLevel()) { // pzopt
            return this.glMinFilter << 16 | 9728; // pzopt
         } // pzopt
      } // pzopt
      return this.glMinFilter << 16 | pzopt.SpriteFilter.magFilter(mag); // pzopt
   } // pzopt

   private void pzoptBr70_pzoptAssignFilteringCached() { // pzopt
      int f = this.pzoptBr70Filters(); // pzopt
      if (f == -1) { // pzopt
         this.pzoptStock_pzoptAssignFilteringCached(); // pzopt
         return; // pzopt
      } // pzopt
      int min = f >>> 16, mag = f & 65535; // pzopt
      if (min != this.pzoptSentMin) { // pzopt
         GL11.glTexParameteri(3553, 10241, min); // pzopt
         this.pzoptSentMin = min; // pzopt
      } // pzopt
      if (mag != this.pzoptSentMag) { // pzopt
         GL11.glTexParameteri(3553, 10240, mag); // pzopt
         this.pzoptSentMag = mag; // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr70c_pzoptAssignFilteringCached() { // pzopt: check, the filters the game's body sent
      int f = this.pzoptBr70Filters(); // pzopt
      this.pzoptStock_pzoptAssignFilteringCached(); // pzopt
      if (f != -1) { // pzopt
         pzopt.Br.check(70, this.pzoptSentMin << 16 | this.pzoptSentMag & 65535, f); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptStock_pzoptAssignFilteringCached() { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
