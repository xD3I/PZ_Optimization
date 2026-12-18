package zombie.core.textures;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.Serializable;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL21;
import org.lwjgl.stb.STBImage;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryUtil;
import zombie.FileRoot;
import zombie.GameWindow;
import zombie.HiddenFromLua;
import zombie.IndieGL;
import zombie.UsedFromLua;
import zombie.ZomboidFileSystem;
import zombie.asset.Asset;
import zombie.asset.AssetManager;
import zombie.asset.AssetPath;
import zombie.asset.AssetType;
import zombie.asset.Asset.State;
import zombie.asset.AssetManager.AssetParams;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.bucket.BucketManager;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.opengl.RenderThread;
import zombie.core.textures.TextureID.TextureIDAssetParams;
import zombie.core.utils.BooleanGrid;
import zombie.core.utils.WrappedBuffer;
import zombie.core.znet.SteamUtils;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.fileSystem.FileSystem;
import zombie.fileSystem.FileSystem.SubTexture;
import zombie.interfaces.IDestroyable;
import zombie.interfaces.ITexture;
import zombie.iso.Vector2;
import zombie.iso.objects.ObjectRenderEffects;
import zombie.network.GameServer;
import zombie.network.ServerGUI;
import zombie.util.StringUtils;
import zombie.util.Type;

@UsedFromLua
public class Texture extends Asset implements IDestroyable, ITexture, Serializable {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.textures.Texture");
   }

   private static final ThreadLocal<PNGSize> pngSize = ThreadLocal.withInitial(PNGSize::new);
   public static final HashSet<String> nullTextures = new HashSet<>();
   private static final ObjectRenderEffects objRen = ObjectRenderEffects.alloc();
   public static final AssetType ASSET_TYPE = new AssetType("Texture");
   public static int bindCount;
   public static boolean doingQuad;
   public static float lr;
   public static float lg;
   public static float lb;
   public static float la;
   public static int lastlastTextureID = -2;
   public static int totalTextureID;
   private static Texture white;
   private static Texture errorTexture;
   private static Texture mipmap;
   public static int lastTextureID = -1;
   public static boolean warnFailFindTexture = true;
   private static final Map<String, Texture> textures = new HashMap<>();
   private static final Map<String, Texture> s_sharedTextureTable = pzopt.Ds.SHARED_TEXTURES ? new pzopt.ds.NameMap<>(pzopt.Ds.F_SHARED_TEXTURES, -1, 4096) : new HashMap<>(); // pzopt: dsSharedTextures
   private static volatile boolean pzoptNullAndShared; // pzopt: dsSharedTextures, a name may be in both tables: the null one is asked first, as stock
   private static final Map<Long, Texture> steamAvatarMap = new HashMap<>();
   private static final Set<Long> steamAvatarMissingMap = new HashSet<>();
   public boolean flip;
   public float offsetX;
   public float offsetY;
   public boolean bindAlways;
   public float xEnd = 1.0F;
   public float yEnd = 1.0F;
   public float xStart;
   public float yStart;
   protected TextureID dataid;
   protected Mask mask;
   protected String name;
   protected boolean solid;
   protected int width;
   protected int height;
   protected int heightOrig;
   protected int widthOrig;
   private int realWidth;
   private int realHeight;
   private boolean destroyed;
   private Texture splitIconTex;
   private int splitX = -1;
   private int splitY;
   private int splitW;
   private int splitH;
   protected SubTexture subTexture;
   public Texture.TextureAssetParams assetParams;

   public Texture(AssetPath path, AssetManager manager, Texture.TextureAssetParams params) {
      super(path, manager);
      this.assetParams = params;
      this.name = path == null ? null : path.getPath();
      if (params != null && params.subTexture != null) {
         SubTexture sub = params.subTexture;
         this.splitX = sub.info.x;
         this.splitY = sub.info.y;
         this.splitW = sub.info.w;
         this.splitH = sub.info.h;
         this.width = this.splitW;
         this.height = this.splitH;
         this.offsetX = sub.info.ox;
         this.offsetY = sub.info.oy;
         this.widthOrig = sub.info.fx;
         this.heightOrig = sub.info.fy;
         this.name = sub.info.name;
         this.subTexture = sub;
      }

      TextureIDAssetParams assetParams1 = new TextureIDAssetParams();
      if (this.assetParams != null && this.assetParams.subTexture != null) {
         assetParams1.subTexture = this.assetParams.subTexture;
         String packName = assetParams1.subTexture.packName;
         String pageName = assetParams1.subTexture.pageName;
         FileSystem fileSystem = this.getAssetManager().getOwner().getFileSystem();
         assetParams1.flags = fileSystem.getTexturePackFlags(packName);
         assetParams1.flags = assetParams1.flags | (fileSystem.getTexturePackAlpha(packName, pageName) ? 8 : 0);
         AssetPath assetPath = new AssetPath("@pack@/" + packName + "/" + pageName);
         this.dataid = (TextureID)TextureIDAssetManager.instance.load(assetPath, assetParams1);
      } else {
         if (this.assetParams == null) {
            assetParams1.flags = assetParams1.flags | (TextureID.useCompressionOption ? 4 : 0);
         } else {
            assetParams1.flags = this.assetParams.flags;
         }

         this.dataid = (TextureID)this.getAssetManager().getOwner().get(TextureID.ASSET_TYPE).load(this.getPath(), assetParams1);
      }

      this.onCreated(State.EMPTY);
      if (this.dataid != null) {
         this.addDependency(this.dataid);
      }
   }

   public Texture(TextureID data, String name) {
      super(null, TextureAssetManager.instance);
      this.dataid = data;
      this.dataid.referenceCount++;
      if (data.isReady()) {
         this.solid = this.dataid.solid;
         this.width = data.width;
         this.height = data.height;
         this.xEnd = (float)this.width / data.widthHw;
         this.yEnd = (float)this.height / data.heightHw;
      } else {
         assert false;
      }

      this.name = name;
      this.assetParams = null;
      this.onCreated(data.getState());
      this.addDependency(data);
   }

   public Texture(TextureID data, String name, int splitX, int splitY, int splitW, int splitH) {
      super(null, TextureAssetManager.instance);
      this.dataid = data;
      this.dataid.referenceCount++;
      if (data.isReady()) {
         this.solid = this.dataid.solid;
         this.width = data.width;
         this.height = data.height;
         this.xEnd = (float)this.width / data.widthHw;
         this.yEnd = (float)this.height / data.heightHw;
      }

      this.name = name;
      this.splitX = splitX;
      this.splitY = splitY;
      this.splitW = splitW;
      this.splitH = splitH;
      if (data.isReady()) {
         this.setRegion(splitX, splitY, splitW, splitH);
      }

      this.assetParams = null;
      this.onCreated(data.getState());
      this.addDependency(data);
   }

   public void TexDeferedCreation(int w, int h, int flags, int format, int internalFormat) {
      this.dataid = new TextureID(w, h, flags, format, internalFormat);
      TextureID data = this.dataid;
      this.dataid.referenceCount++;
      if (data.isReady()) {
         this.solid = this.dataid.solid;
         this.width = data.width;
         this.height = data.height;
         this.xEnd = (float)this.width / data.widthHw;
         this.yEnd = (float)this.height / data.heightHw;
      } else {
         assert false;
      }

      this.assetParams = null;
      this.onCreated(data.getState());
      this.addDependency(data);
   }

   public void TexDeferedCreation(int w, int h, int flags) {
      this.TexDeferedCreation(w, h, flags, 6408, 6408);
   }

   public Texture(String file) throws Exception {
      this(new TextureID(file), file);
      this.setUseAlphaChannel(true);
   }

   public Texture(String name, BufferedInputStream b, boolean bDoMask) throws Exception {
      this(new TextureID(b, name, bDoMask), name);
      if (bDoMask) {
         this.createMask(this.dataid.mask);
         this.dataid.mask = null;
         this.dataid.data = null;
      }
   }

   public Texture(String file, boolean bDelete, boolean bUseAlpha) throws Exception {
      this(new TextureID(file), file);
      this.setUseAlphaChannel(bUseAlpha);
      if (bDelete) {
         this.dataid.data = null;
      }
   }

   public Texture(String file, boolean useAlphaChannel) throws Exception {
      this(new TextureID(file), file);
      this.setUseAlphaChannel(useAlphaChannel);
   }

   public Texture(int width, int height, String name, int flags) {
      this(new TextureID(width, height, flags), name);
   }

   public Texture(int width, int height, int flags) {
      this(new TextureID(width, height, flags), null);
   }

   public Texture(int width, int height, int flags, int format, int internalFormat) {
      this(new TextureID(width, height, flags, format, internalFormat), null);
   }

   public Texture(int width, int height, int flags, boolean deferCreation) {
      super(null, TextureAssetManager.instance);
      int widthHW = PZMath.smallestEncompassingPowerOfTwo(width);
      int heightHW = PZMath.smallestEncompassingPowerOfTwo(height);
      this.xEnd = (float)width / widthHW;
      this.yEnd = (float)height / heightHW;
      this.isDefered = true;
   }

   public Texture(String file, int red, int green, int blue) throws Exception {
      this(new TextureID(file, red, green, blue), file);
   }

   public Texture(Texture t) {
      this(t.dataid, t.name + "(copy)");
      this.width = t.width;
      this.height = t.height;
      this.name = t.name;
      this.xStart = t.xStart;
      this.yStart = t.yStart;
      this.xEnd = t.xEnd;
      this.yEnd = t.yEnd;
      this.solid = t.solid;
   }

   public Texture() {
      super(null, TextureAssetManager.instance);
      this.assetParams = null;
      this.onCreated(State.EMPTY);
   }

   public static String processFilePath(String filePath) {
      return filePath.replaceAll("\\\\", "/");
   }

   public static void bindNone() {
      IndieGL.glDisable(3553);
      lastTextureID = -1;
      bindCount--;
   }

   public static Texture getWhite() {
      if (white == null) {
         white = new Texture(32, 32, "white", 0);
         RenderThread.invokeOnRenderContext(() -> {
            GL11.glBindTexture(3553, lastTextureID = white.getID());
            GL11.glTexParameteri(3553, 10241, 9728);
            GL11.glTexParameteri(3553, 10240, 9728);
            ByteBuffer pixels = MemoryUtil.memAlloc(white.width * white.height * 4);

            for (int i = 0; i < white.width * white.height * 4; i++) {
               pixels.put((byte)-1);
            }

            pixels.flip();
            GL11.glTexImage2D(3553, 0, 6408, white.width, white.height, 0, 6408, 5121, pixels);
            MemoryUtil.memFree(pixels);
         });
         s_sharedTextureTable.put("white.png", white);
         s_sharedTextureTable.put("media/white.png", white);
         s_sharedTextureTable.put("media/ui/white.png", white);
      }

      return white;
   }

   public static Texture getErrorTexture() {
      if (errorTexture == null) {
         errorTexture = new Texture(32, 32, "EngineErrorTexture", 0);
         RenderThread.invokeOnRenderContext(() -> {
            GL11.glBindTexture(3553, lastTextureID = errorTexture.getID());
            GL11.glTexParameteri(3553, 10241, 9728);
            GL11.glTexParameteri(3553, 10240, 9728);
            int bpp = 4;
            ByteBuffer pixels = MemoryUtil.memAlloc(errorTexture.width * errorTexture.height * 4);
            pixels.position(errorTexture.width * errorTexture.height * 4);
            int span = errorTexture.width * 4;
            boolean rowStartRed = true;
            boolean red = rowStartRed;
            int numSquares = 8;
            int pixelsPerSquare = errorTexture.width / 8;

            for (int index = 0; index < 64; index++) {
               int row = index / 8;
               int col = index % 8;
               if (row > 0 && col == 0) {
                  rowStartRed = !rowStartRed;
                  red = rowStartRed;
               }

               int rgba = red ? -16776961 : -1;
               red = !red;

               for (int y = 0; y < pixelsPerSquare; y++) {
                  for (int x = 0; x < pixelsPerSquare; x++) {
                     pixels.putInt((row * pixelsPerSquare + y) * span + (col * pixelsPerSquare + x) * 4, rgba);
                  }
               }
            }

            pixels.flip();
            GL11.glTexImage2D(3553, 0, 6408, errorTexture.width, errorTexture.height, 0, 6408, 5121, pixels);
            MemoryUtil.memFree(pixels);
         });
         s_sharedTextureTable.put("EngineErrorTexture.png", errorTexture);
      }

      return errorTexture;
   }

   private static void initEngineMipmapTextureLevel(int level, int width, int height, int r, int g, int b, int a) {
      ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4);
      MemoryUtil.memSet(pixels, 255);

      for (int i = 0; i < width * height; i++) {
         pixels.put((byte)(r & 0xFF));
         pixels.put((byte)(g & 0xFF));
         pixels.put((byte)(b & 0xFF));
         pixels.put((byte)(a & 0xFF));
      }

      pixels.flip();
      GL11.glTexImage2D(3553, level, 6408, width, height, 0, 6408, 5121, pixels);
      MemoryUtil.memFree(pixels);
   }

   public static Texture getEngineMipmapTexture() {
      if (mipmap == null) {
         mipmap = new Texture(256, 256, "EngineMipmapTexture", 0);
         mipmap.dataid.setMinFilter(9984);
         RenderThread.invokeOnRenderContext(() -> {
            GL11.glBindTexture(3553, lastTextureID = mipmap.getID());
            GL11.glTexParameteri(3553, 10241, 9984);
            GL11.glTexParameteri(3553, 10240, 9728);
            GL11.glTexParameteri(3553, 33085, 6);
            initEngineMipmapTextureLevel(0, mipmap.width, mipmap.height, 255, 0, 0, 255);
            initEngineMipmapTextureLevel(1, mipmap.width / 2, mipmap.height / 2, 0, 255, 0, 255);
            initEngineMipmapTextureLevel(2, mipmap.width / 4, mipmap.height / 4, 0, 0, 255, 255);
            initEngineMipmapTextureLevel(3, mipmap.width / 8, mipmap.height / 8, 255, 255, 0, 255);
            initEngineMipmapTextureLevel(4, mipmap.width / 16, mipmap.height / 16, 255, 0, 255, 255);
            initEngineMipmapTextureLevel(5, mipmap.width / 32, mipmap.height / 32, 0, 0, 0, 255);
            initEngineMipmapTextureLevel(6, mipmap.width / 64, mipmap.height / 64, 255, 255, 255, 255);
         });
      }

      return mipmap;
   }

   public static void clearTextures() {
      textures.clear();
   }

   public static Texture getSharedTexture(String name) {
      int flags = 0;
      flags |= TextureID.useCompression ? 4 : 0;
      return getSharedTexture(name, flags);
   }

   public static Texture getSharedTexture(String name, int flags) {
      if (GameServer.server && !ServerGUI.isCreated()) {
         return null;
      }

      try {
         return getSharedTextureInternal(name, flags);
      } catch (Exception ex) {
         DebugType.FileIO.printException(ex, "Failed to load shared texture: " + name, LogSeverity.Error);
         return null;
      }
   }

   public static Texture trygetTexture(String name) {
      if (GameServer.server && !ServerGUI.isCreated()) {
         return null;
      }

      Texture texture = getSharedTexture(name);
      if (texture == null) {
         if (StringUtils.containsDoubleDot(name)) {
            DebugType.FileIO.error("Failed to load texture: " + name);
            return null;
         }

         String fileName = "media/textures/" + name;
         if (!name.endsWith(".png")) {
            fileName = fileName + ".png";
         }

         texture = s_sharedTextureTable.get(fileName);
         if (texture != null) {
            return texture;
         }

         String path = ZomboidFileSystem.instance.getString(fileName);
         if (!path.equals(fileName)) {
            int flags = 0;
            flags |= TextureID.useCompression ? 4 : 0;
            Texture.TextureAssetParams assetParams = new Texture.TextureAssetParams();
            assetParams.flags = flags;
            texture = (Texture)TextureAssetManager.instance.load(new AssetPath(path), assetParams);
            BucketManager.Shared().AddTexture(fileName, texture);
            setSharedTextureInternal(fileName, texture);
         }
      }

      return texture;
   }

   private static void onTextureFileChanged(String fileName) {
      DebugType.General.println("Texture.onTextureFileChanged> " + fileName);
   }

   public static void onTexturePacksChanged() {
      nullTextures.clear();
      s_sharedTextureTable.clear();
   }

   private static void setSharedTextureInternal(String fileName, Texture texture) {
      if (pzopt.Ds.SHARED_TEXTURES) pzoptNoteShared(fileName, texture); // pzopt: dsSharedTextures
      s_sharedTextureTable.put(fileName, texture);
   }

   private static void pzoptNoteShared(String fileName, Texture texture) { // pzopt: dsSharedTextures
      if (!pzoptNullAndShared && (texture == null || nullTextures.contains(fileName))) pzoptNullAndShared = true; // pzopt
   } // pzopt

   private static Texture getSharedTextureInternal(String name, int flags) {
      if (GameServer.server && !ServerGUI.isCreated()) {
         return null;
      }

      long pzoptT = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_SHARED_TEXTURES) : 0L; // pzopt: devDsCost
      boolean pzoptFirst = pzopt.Ds.sharedTexturesOn() && !pzoptNullAndShared; // pzopt: dsSharedTextures, the table first: one probe for a texture that exists
      Texture texture = pzoptFirst ? s_sharedTextureTable.get(name) : null; // pzopt
      boolean pzoptNone = texture == null && nullTextures.contains(name); // pzopt
      if (!pzoptFirst && !pzoptNone) texture = s_sharedTextureTable.get(name); // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_SHARED_TEXTURES, pzoptT); // pzopt
      if (pzopt.Ds.CHECK && pzoptFirst) pzopt.Ds.check(pzopt.Ds.F_SHARED_TEXTURES, nullTextures.contains(name), pzoptNone, name); // pzopt
      if (pzoptNone) { // pzopt
         return null;
      }

      if (texture != null) {
         return texture;
      }

      String subname = name.replace("\\", "/");
      if (!subname.endsWith(".txt") && !subname.contains("/mods/")) {
         if (subname.endsWith(".png")) {
            subname = subname.substring(0, subname.lastIndexOf("."));
         }

         subname = subname.substring(subname.lastIndexOf("/") + 1);
         Texture tex = TexturePackPage.getTexture(subname);
         if (tex != null) {
            setSharedTextureInternal(name, tex);
            return tex;
         }

         SubTexture fsSubTex = (SubTexture)GameWindow.texturePackTextures.get(subname);
         if (fsSubTex != null) {
            Texture.TextureAssetParams assetParams = new Texture.TextureAssetParams();
            assetParams.subTexture = fsSubTex;
            String assetPath = "@pack/" + fsSubTex.packName + "/" + fsSubTex.pageName + "/" + fsSubTex.info.name;
            Texture t = (Texture)TextureAssetManager.instance.load(new AssetPath(assetPath), assetParams);
            if (t == null) {
               nullTextures.add(name);
               DebugType.FileIO.warn(name + " is a null texture.");
            } else {
               setSharedTextureInternal(name, t);
            }

            return t;
         }
      }

      if (TexturePackPage.subTextureMap.containsKey(name)) {
         return (Texture)TexturePackPage.subTextureMap.get(name);
      }

      SubTexture fsSubTex = (SubTexture)GameWindow.texturePackTextures.get(name);
      if (fsSubTex != null) {
         Texture.TextureAssetParams assetParams = new Texture.TextureAssetParams();
         assetParams.subTexture = fsSubTex;
         String assetPath = "@pack/" + fsSubTex.packName + "/" + fsSubTex.pageName + "/" + fsSubTex.info.name;
         Texture t = (Texture)TextureAssetManager.instance.load(new AssetPath(assetPath), assetParams);
         if (t == null) {
            nullTextures.add(name);
            DebugType.FileIO.warn(name + " is a null texture.");
         } else {
            setSharedTextureInternal(name, t);
         }

         return t;
      } else if (BucketManager.Shared().HasTexture(name)) {
         Texture t = BucketManager.Shared().getTexture(name);
         setSharedTextureInternal(name, t);
         return t;
      } else if (name.lastIndexOf(46) == -1) {
         nullTextures.add(name);
         return null;
      } else {
         String path = ZomboidFileSystem.instance.getString(name);
         ZomboidFileSystem.instance.validatePrefix(path);
         boolean bExists = path != name;
         if (!bExists && !new File(path).exists()) {
            nullTextures.add(name);
            DebugType.FileIO.warn(name + " is a null texture.");
            return null;
         } else {
            Texture.TextureAssetParams assetParams = new Texture.TextureAssetParams();
            assetParams.flags = flags;
            Texture t = (Texture)TextureAssetManager.instance.load(new AssetPath(path), assetParams);
            BucketManager.Shared().AddTexture(name, t);
            setSharedTextureInternal(name, t);
            return t;
         }
      }
   }

   public static Texture getTexture(String name) {
      if (!name.contains(".txt")) {
         String subname = name;
         subname = subname.replace(".png", "");
         subname = subname.substring(name.lastIndexOf("/") + 1);
         Texture tex = TexturePackPage.getTexture(subname);
         if (tex != null) {
            return tex;
         }
      }

      if (BucketManager.Active().HasTexture(name)) {
         return BucketManager.Active().getTexture(name);
      }

      try {
         Texture t = new Texture(name);
         BucketManager.Active().AddTexture(name, t);
         return t;
      } catch (Exception ex) {
         DebugType.FileIO.printException(ex, "Failed to load texture: " + name, LogSeverity.Error);
         return null;
      }
   }

   public static Texture getSteamAvatar(long steamID) {
      if (steamAvatarMap.containsKey(steamID)) {
         return steamAvatarMap.get(steamID);
      } else if (steamAvatarMissingMap.contains(steamID)) {
         return null;
      } else {
         TextureID textureID = TextureID.createSteamAvatar(steamID);
         if (textureID == null) {
            steamAvatarMissingMap.add(steamID);
            return null;
         } else {
            Texture texture = new Texture(textureID, "SteamAvatar" + SteamUtils.convertSteamIDToString(steamID));
            steamAvatarMap.put(steamID, texture);
            return texture;
         }
      }
   }

   public static void steamAvatarChanged(long steamID) {
      Texture texture = steamAvatarMap.get(steamID);
      if (texture != null) {
         steamAvatarMap.remove(steamID);
      }

      steamAvatarMissingMap.remove(steamID);
   }

   public static void forgetTexture(String name) {
      BucketManager.Shared().forgetTexture(name);
      s_sharedTextureTable.remove(name);
   }

   public static void reload(String name) {
      if (name != null && !name.isEmpty()) {
         Texture tex = s_sharedTextureTable.get(name);
         if (tex == null) {
            tex = (Texture)Type.tryCastTo((Asset)TextureAssetManager.instance.getAssetTable().get(name), Texture.class);
            if (tex == null) {
               return;
            }
         }

         tex.reloadFromFile(name);
      }
   }

   public static int[] flipPixels(int[] imgPixels, int imgw, int imgh) {
      int[] flippedPixels = null;
      if (imgPixels != null) {
         flippedPixels = new int[imgw * imgh];

         for (int y = 0; y < imgh; y++) {
            for (int x = 0; x < imgw; x++) {
               flippedPixels[(imgh - y - 1) * imgw + x] = imgPixels[y * imgw + x];
            }
         }
      }

      return flippedPixels;
   }

   public void reloadFromFile(String name) {
      if (this.dataid != null) {
         TextureIDAssetParams assetParams = new TextureIDAssetParams();
         assetParams.flags = this.dataid.flags;
         this.dataid.getAssetManager().reload(this.dataid, assetParams);
      } else if (name != null && !name.isEmpty()) {
         File file = new File(name);
         if (file.exists()) {
            try {
               ImageData imageData = new ImageData(file.getAbsolutePath());
               if (imageData.getWidthHW() != this.getWidthHW() || imageData.getHeightHW() != this.getHeightHW()) {
                  return;
               }

               RenderThread.invokeOnRenderContext(imageData, lImageData -> {
                  GL11.glBindTexture(3553, lastTextureID = this.dataid.id);
                  int internalFormat = 6408;
                  GL11.glTexImage2D(3553, 0, 6408, this.getWidthHW(), this.getHeightHW(), 0, 6408, 5121, lImageData.getData().getBuffer());
               });
            } catch (Throwable t) {
               ExceptionLogger.logException(t, name);
            }
         }
      }
   }

   public void bind() {
      this.bind(3553);
   }

   public void bind(int unit) {
      if (!this.isDestroyed() && this.isValid() && this.isReady()) {
         if (this.bindAlways) {
            this.dataid.bindalways();
         } else {
            this.dataid.bind();
         }
      } else {
         getErrorTexture().bind(unit);
      }
   }

   public void copyMaskRegion(Texture from, int x, int y, int width, int height) {
      if (from.getMask() != null) {
         new Mask(from, this, x, y, width, height);
      }
   }

   public void createMask() {
      new Mask(this);
   }

   public void createMask(boolean[] mask) {
      new Mask(this, mask);
   }

   public void createMask(BooleanGrid mask) {
      new Mask(this, mask);
   }

   public void createMask(WrappedBuffer buf) {
      new Mask(this, buf);
   }

   public void destroy() {
      if (!this.destroyed) {
         if (this.dataid != null && --this.dataid.referenceCount == 0) {
            if (lastTextureID == this.dataid.id) {
               lastTextureID = -1;
            }

            this.dataid.destroy();
         }

         this.destroyed = true;
      }
   }

   public boolean equals(Texture other) {
      return other.xStart == this.xStart
         && other.xEnd == this.xEnd
         && other.yStart == this.yStart
         && other.yEnd == this.yEnd
         && other.width == this.width
         && other.height == this.height
         && other.solid == this.solid
         && (
            this.dataid == null
               || other.dataid == null
               || other.dataid.pathFileName == null
               || this.dataid.pathFileName == null
               || other.dataid.pathFileName.equals(this.dataid.pathFileName)
         );
   }

   public WrappedBuffer getData() {
      return this.dataid.getData();
   }

   public void setData(ByteBuffer data) {
      this.dataid.setData(data);
   }

   public int getHeight() {
      if (!this.isReady() && this.height <= 0 && !(this instanceof SmartTexture)) {
         this.syncReadSize();
      }

      return this.height;
   }

   public void setHeight(int height) {
      this.height = height;
   }

   public int getHeightHW() {
      if (!this.isReady() && this.height <= 0 && !(this instanceof SmartTexture) && this.splitX == -1) {
         this.syncReadSize();
      }

      return this.dataid.heightHw;
   }

   public int getHeightOrig() {
      return this.heightOrig == 0 ? this.getHeight() : this.heightOrig;
   }

   public int getID() {
      return this.dataid == null ? 0 : this.dataid.id;
   }

   public Mask getMask() {
      return this.mask;
   }

   public void setMask(Mask mask) {
      this.mask = mask;
   }

   public boolean isMaskSet(int x, int y) {
      return this.getMask() == null || this.getMask().get(x - (int)this.getOffsetX(), y - (int)this.getOffsetY());
   }

   public String getName() {
      return this.name;
   }

   public void setName(String name) {
      if (name != null) {
         if (name.equals(this.name)) {
            if (!textures.containsKey(name)) {
               textures.put(name, this);
            }
         } else {
            textures.remove(this.name);
            this.name = name;
            textures.put(name, this);
         }
      }
   }

   public TextureID getTextureId() {
      return this.dataid;
   }

   public boolean getUseAlphaChannel() {
      return !this.solid;
   }

   public void setUseAlphaChannel(boolean value) {
      this.dataid.solid = this.solid = !value;
   }

   public int getX() {
      return this.splitX;
   }

   public int getY() {
      return this.splitY;
   }

   public int getWidth() {
      if (!this.isReady() && this.width <= 0 && !(this instanceof SmartTexture)) {
         this.syncReadSize();
      }

      return this.width;
   }

   public void setWidth(int width) {
      this.width = width;
   }

   public int getWidthHW() {
      if (!this.isReady() && this.width <= 0 && !(this instanceof SmartTexture) && this.splitX == -1) {
         this.syncReadSize();
      }

      return this.dataid.widthHw;
   }

   public int getWidthOrig() {
      return this.widthOrig == 0 ? this.getWidth() : this.widthOrig;
   }

   public float getXEnd() {
      return this.xEnd;
   }

   public float getXStart() {
      return this.xStart;
   }

   public float getYEnd() {
      return this.yEnd;
   }

   public float getYStart() {
      return this.yStart;
   }

   public float getOffsetX() {
      return this.offsetX;
   }

   public void setOffsetX(int offset) {
      this.offsetX = offset;
   }

   public float getOffsetY() {
      return this.offsetY;
   }

   public void setOffsetY(int offset) {
      this.offsetY = offset;
   }

   public boolean isCollisionable() {
      return this.mask != null;
   }

   public boolean isDestroyed() {
      return this.destroyed;
   }

   public boolean isSolid() {
      return this.solid;
   }

   public boolean isValid() {
      return this.dataid != null;
   }

   public void makeTransp(int red, int green, int blue) {
      this.setAlphaForeach(red, green, blue, 0);
   }

   public void render(float x, float y, float width, float height) {
      this.render(x, y, width, height, 1.0F, 1.0F, 1.0F, 1.0F, null);
   }

   public void render(float x, float y) {
      this.render(x, y, this.width, this.height, 1.0F, 1.0F, 1.0F, 1.0F, null);
   }

   public void render(float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      x += this.offsetX;
      y += this.offsetY;
      SpriteRenderer.instance.render(this, x, y, width, height, r, g, b, a, texdModifier);
   }

   public void render(
      ObjectRenderEffects dr, float x, float y, float width, float height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier
   ) {
      float ox = this.offsetX + x;
      float oy = this.offsetY + y;
      objRen.x1 = ox + dr.x1 * width;
      objRen.y1 = oy + dr.y1 * height;
      objRen.x2 = ox + width + dr.x2 * width;
      objRen.y2 = oy + dr.y2 * height;
      objRen.x3 = ox + width + dr.x3 * width;
      objRen.y3 = oy + height + dr.y3 * height;
      objRen.x4 = ox + dr.x4 * width;
      objRen.y4 = oy + height + dr.y4 * height;
      SpriteRenderer.instance.render(this, objRen.x1, objRen.y1, objRen.x2, objRen.y2, objRen.x3, objRen.y3, objRen.x4, objRen.y4, r, g, b, a, texdModifier);
   }

   public void rendershader2(float x, float y, float width, float height, int texx, int texy, int texWidth, int texHeight, float r, float g, float b, float a) {
      if (a != 0.0F) {
         float sx = (float)texx / this.getWidthHW();
         float ey = (float)texy / this.getHeightHW();
         float ex = (float)(texx + texWidth) / this.getWidthHW();
         float sy = (float)(texy + texHeight) / this.getHeightHW();
         if (this.flip) {
            float temp = ex;
            ex = sx;
            sx = temp;
            x += this.widthOrig - this.offsetX - this.width;
         } else {
            x += this.offsetX;
         }

         y += this.offsetY;
         r = PZMath.clamp(r, 0.0F, 1.0F);
         g = PZMath.clamp(g, 0.0F, 1.0F);
         b = PZMath.clamp(b, 0.0F, 1.0F);
         a = PZMath.clamp(a, 0.0F, 1.0F);
         if (!(x + width <= 0.0F)) {
            if (!(y + height <= 0.0F)) {
               if (!(x >= Core.getInstance().getScreenWidth())) {
                  if (!(y >= Core.getInstance().getScreenHeight())) {
                     lr = r;
                     lg = g;
                     lb = b;
                     la = a;
                     SpriteRenderer.instance.render(this, x, y, width, height, r, g, b, a, sx, sy, ex, sy, ex, ey, sx, ey);
                  }
               }
            }
         }
      }
   }

   public void renderdiamond(float x, float y, float width, float height, int l, int u, int r, int d) {
      SpriteRenderer.instance.render(null, x, y, x + width / 2.0F, y - height / 2.0F, x + width, y, x + width / 2.0F, y + height / 2.0F, l, u, r, d);
   }

   public void renderwallnw(float x, float y, float width, float height, int u, int d, int u2, int d2, int r, int r2) {
      lr = -1.0F;
      lg = -1.0F;
      lb = -1.0F;
      la = -1.0F;
      if (this.flip) {
         x += this.widthOrig - this.offsetX - this.width;
      } else {
         x += this.offsetX;
      }

      y += this.offsetY;
      int scale = 2;
      float xPad = 0.0F;
      float yPad = 0.0F;
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.walls.lightingOldDebug.getValue()) {
         d2 = -65536;
         d = -65536;
         u2 = -65536;
         u = -65536;
      }

      float x1 = x - width / 2.0F - 0.0F;
      float y1 = y - 192.0F + height / 2.0F - 1.0F - 0.0F;
      float x2 = x + 0.0F;
      float y2 = y - 192.0F - 2.0F - 0.0F;
      float x3 = x + 0.0F;
      float y3 = y + 4.0F + 0.0F;
      float x4 = x - width / 2.0F - 0.0F;
      float y4 = y + height / 2.0F + 4.0F + 0.0F;
      SpriteRenderer.instance.render(this, x1, y1, x2, y2, x3, y3, x4, y4, d2, u2, u, d);
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.walls.lightingOldDebug.getValue()) {
         u = u2 = r = r2 = -256; // pzopt: decompiler fix (one chained assignment in the jar)
      }

      x1 = x - 0.0F;
      y1 = y - 192.0F - 0.0F;
      x2 = x + width / 2.0F + 0.0F;
      y2 = y - 192.0F + height / 2.0F - 0.0F;
      x3 = x + width / 2.0F + 0.0F;
      y3 = y + height / 2.0F + 5.0F + 0.0F;
      x4 = x - 0.0F;
      y4 = y + 5.0F + 0.0F;
      SpriteRenderer.instance.render(this, x1, y1, x2, y2, x3, y3, x4, y4, u2, r2, r, u);
   }

   public void renderwallw(float x, float y, float width, float height, int u, int d, int u2, int d2) {
      lr = -1.0F;
      lg = -1.0F;
      lb = -1.0F;
      la = -1.0F;
      if (this.flip) {
         x += this.widthOrig - this.offsetX - this.width;
      } else {
         x += this.offsetX;
      }

      y += this.offsetY;
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.walls.lightingOldDebug.getValue()) {
         u = d = -16711936; // pzopt: decompiler fix (one chained assignment in the jar)
         u2 = d2 = -16728064; // pzopt: decompiler fix (one chained assignment in the jar)
      }

      float xPad = 0.0F;
      float yPad = 0.0F;
      int scale = 2;
      float x1 = x - width / 2.0F - 0.0F;
      float y1 = y - 192.0F + height / 2.0F - 1.0F - 0.0F;
      float x2 = x + 2.0F + 0.0F;
      float y2 = y - 192.0F - 3.0F - 0.0F;
      float x3 = x + 2.0F + 0.0F;
      float y3 = y + 3.0F + 0.0F;
      float x4 = x - width / 2.0F - 0.0F;
      float y4 = y + height / 2.0F + 4.0F + 0.0F;
      SpriteRenderer.instance.render(this, x1, y1, x2, y2, x3, y3, x4, y4, d2, u2, u, d);
   }

   public void renderwalln(float x, float y, float width, float height, int u, int d, int u2, int d2) {
      lr = -1.0F;
      lg = -1.0F;
      lb = -1.0F;
      la = -1.0F;
      if (this.flip) {
         x += this.widthOrig - this.offsetX - this.width;
      } else {
         x += this.offsetX;
      }

      y += this.offsetY;
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.walls.lightingOldDebug.getValue()) {
         u = d = -16776961; // pzopt: decompiler fix (one chained assignment in the jar)
         u2 = d2 = -16777024; // pzopt: decompiler fix (one chained assignment in the jar)
      }

      float xPad = 0.0F;
      float yPad = 0.0F;
      int scale = 2;
      float x1 = x - 6.0F - 0.0F;
      float y1 = y - 192.0F - 3.0F - 0.0F;
      float x2 = x + width / 2.0F + 0.0F;
      float y2 = y - 192.0F + height / 2.0F - 0.0F;
      float x3 = x + width / 2.0F + 0.0F;
      float y3 = y + height / 2.0F + 5.0F + 0.0F;
      float x4 = x - 6.0F - 0.0F;
      float y4 = y + 2.0F + 0.0F;
      SpriteRenderer.instance.render(this, x1, y1, x2, y2, x3, y3, x4, y4, u2, d2, d, u);
   }

   public void renderstrip(int x, int y, int width, int height, float r, float g, float b, float a, Consumer<TextureDraw> texdModifier) {
      if (!(a <= 0.0F)) {
         r = PZMath.clamp(r, 0.0F, 1.0F);
         g = PZMath.clamp(g, 0.0F, 1.0F);
         b = PZMath.clamp(b, 0.0F, 1.0F);
         a = PZMath.clamp(a, 0.0F, 1.0F);
         if (this.flip) {
            x = (int)(x + (this.widthOrig - this.offsetX - this.width));
         } else {
            x = (int)(x + this.offsetX);
         }

         y = (int)(y + this.offsetY);

         try {
            SpriteRenderer.instance.renderi(this, x, y, width, height, r, g, b, a, texdModifier);
         } catch (Exception ex) {
            doingQuad = false;
            Logger.getLogger(GameWindow.class.getName()).log(Level.SEVERE, null, ex);
         }
      }
   }

   public void setAlphaForeach(int red, int green, int blue, int alpha) {
      ImageData imageData = this.getTextureId().getImageData();
      if (imageData != null) {
         imageData.makeTransp((byte)red, (byte)green, (byte)blue, (byte)alpha);
      } else {
         WrappedBuffer wb = this.getData();
         this.setData(makeTransp(wb.getBuffer(), red, green, blue, alpha, this.getWidthHW(), this.getHeightHW()));
         wb.dispose();
      }

      AlphaColorIndex alphaColorIndex = new AlphaColorIndex(red, green, blue, alpha);
      if (this.dataid.alphaList == null) {
         this.dataid.alphaList = new ArrayList();
      }

      if (!this.dataid.alphaList.contains(alphaColorIndex)) {
         this.dataid.alphaList.add(alphaColorIndex);
      }
   }

   private static ByteBuffer makeTransp(ByteBuffer data, int red, int green, int blue, int alpha, int widthHW, int heightHW) {
      data.rewind();

      for (int y = 0; y < heightHW; y++) {
         for (int x = 0; x < widthHW; x++) {
            byte r = data.get();
            byte g = data.get();
            byte b = data.get();
            if (r == (byte)red && g == (byte)green && b == (byte)blue) {
               data.put((byte)alpha);
            } else {
               data.get();
            }
         }
      }

      data.rewind();
      return data;
   }

   public void setCustomizedTexture() {
      this.dataid.pathFileName = null;
   }

   public void setNameOnly(String name) {
      this.name = name;
   }

   public void setRegion(int x, int y, int width, int height) {
      if (x >= 0 && x <= this.getWidthHW() && y >= 0 && y <= this.getHeightHW() && width > 0 && height > 0) {
         if (width + x > this.getWidthHW()) {
            width = this.getWidthHW() - x;
         }

         if (height > this.getHeightHW()) {
            height = this.getHeightHW() - y;
         }

         this.xStart = (float)x / this.getWidthHW();
         this.yStart = (float)y / this.getHeightHW();
         this.xEnd = (float)(x + width) / this.getWidthHW();
         this.yEnd = (float)(y + height) / this.getHeightHW();
         this.width = width;
         this.height = height;
      }
   }

   public Texture splitIcon() {
      if (this.splitIconTex == null) {
         if (!this.dataid.isReady()) {
            this.splitIconTex = new Texture();
            this.splitIconTex.name = this.name + "_Icon";
            this.splitIconTex.dataid = this.dataid;
            this.splitIconTex.dataid.referenceCount++;
            this.splitIconTex.splitX = this.splitX;
            this.splitIconTex.splitY = this.splitY;
            this.splitIconTex.splitW = this.splitW;
            this.splitIconTex.splitH = this.splitH;
            this.splitIconTex.width = this.width;
            this.splitIconTex.height = this.height;
            this.splitIconTex.offsetX = 0.0F;
            this.splitIconTex.offsetY = 0.0F;
            this.splitIconTex.widthOrig = 0;
            this.splitIconTex.heightOrig = 0;
            this.splitIconTex.addDependency(this.dataid);
            setSharedTextureInternal(this.splitIconTex.name, this.splitIconTex);
            return this.splitIconTex;
         }

         this.splitIconTex = new Texture(this.getTextureId(), this.name + "_Icon");
         float tx = this.xStart * this.getWidthHW();
         float ty = this.yStart * this.getHeightHW();
         float tEx = this.xEnd * this.getWidthHW() - tx;
         float tEy = this.yEnd * this.getHeightHW() - ty;
         this.splitIconTex.setRegion((int)tx, (int)ty, (int)tEx, (int)tEy);
         this.splitIconTex.offsetX = 0.0F;
         this.splitIconTex.offsetY = 0.0F;
         setSharedTextureInternal(this.name + "_Icon", this.splitIconTex);
      }

      return this.splitIconTex;
   }

   public Texture split(int xOffset, int yOffset, int width, int height) {
      Texture tex = new Texture(this.getTextureId(), this.name + "_" + xOffset + "_" + yOffset);
      this.splitX = xOffset;
      this.splitY = yOffset;
      this.splitW = width;
      this.splitH = height;
      if (this.getTextureId().isReady()) {
         tex.setRegion(xOffset, yOffset, width, height);
      } else {
         assert false;
      }

      return tex;
   }

   public Texture split(String name, int xOffset, int yOffset, int width, int height) {
      Texture tex = new Texture(this.getTextureId(), name);
      tex.setRegion(xOffset, yOffset, width, height);
      return tex;
   }

   public Texture[] split(int xOffset, int yOffset, int row, int coloumn, int width, int height, int spaceX, int spaceY) {
      Texture[] temp = new Texture[row * coloumn];

      for (int y = 0; y < row; y++) {
         for (int x = 0; x < coloumn; x++) {
            temp[x + y * coloumn] = new Texture(this.getTextureId(), this.name + "_" + row + "_" + coloumn);
            temp[x + y * coloumn].setRegion(xOffset + x * width + spaceX * x, yOffset + y * height + spaceY * y, width, height);
            temp[x + y * coloumn].copyMaskRegion(this, xOffset + x * width + spaceX * x, yOffset + y * height + spaceY * y, width, height);
         }
      }

      return temp;
   }

   public Texture[][] split2D(int[] xstep, int[] ystep) {
      if (xstep != null && ystep != null) {
         Texture[][] texts = new Texture[xstep.length][ystep.length];
         float oldy = 0.0F;
         float newH = 0.0F;

         for (int y = 0; y < ystep.length; y++) {
            oldy += newH;
            newH = (float)ystep[y] / this.getHeightHW();
            float oldx = 0.0F;

            for (int x = 0; x < xstep.length; x++) {
               float newW = (float)xstep[x] / this.getWidthHW();
               Texture ttext = texts[x][y] = new Texture(this);
               ttext.width = xstep[x];
               ttext.height = ystep[y];
               ttext.xStart = oldx;
               ttext.xEnd = oldx += newW;
               ttext.yStart = oldy;
               ttext.yEnd = oldy + newH;
            }
         }

         return texts;
      } else {
         return null;
      }
   }

   @Override
   public String toString() {
      return this.getClass().getSimpleName() + "{ name:\"" + this.name + "\", w:" + this.getWidth() + ", h:" + this.getHeight() + " }";
   }

   public void saveMask(String name) {
      this.mask.save(name);
   }

   public void saveToZomboidDirectory(String filename) {
      String filename2 = FileRoot.SCREENSHOTS.resolve(filename);
      RenderThread.invokeOnRenderContext(() -> this.saveOnRenderThread(filename2));
   }

   public void saveToCurrentSavefileDirectory(String filename) {
      String filename2 = FileRoot.CURRENT_SAVE.resolve(filename);
      RenderThread.invokeOnRenderContext(() -> this.saveOnRenderThread(filename2));
   }

   @HiddenFromLua
   public void saveOnRenderThread(String filename) {
      if (this.getID() == -1) {
         throw new IllegalStateException("texture hasn't been uploaded to the GPU");
      }

      GL11.glPixelStorei(3333, 1);
      GL13.glActiveTexture(33984);
      GL11.glEnable(3553);
      this.bind();
      int width = this.getWidth();
      int height = this.getHeight();
      int widthHW = this.getWidthHW();
      int heightHW = this.getHeightHW();
      int bpp = 4;
      ByteBuffer buffer = MemoryUtil.memAlloc(widthHW * heightHW * 4);
      GL21.glGetTexImage(3553, 0, 6408, 5121, buffer);

      try {
         ZomboidFileSystem.instance.validatePrefix(filename);
         File file = new File(filename);
         if (ZomboidFileSystem.ensureFolderExists(file.getParentFile())) {
            STBImageWrite.stbi_flip_vertically_on_write(true);
            if (!STBImageWrite.stbi_write_png(file.getAbsolutePath(), width, height, 4, buffer, widthHW * 4)) {
               throw new RuntimeException("Failed to write image: %s".formatted(STBImage.stbi_failure_reason()));
            }

            STBImageWrite.stbi_flip_vertically_on_write(false);
         }
      } catch (Exception e) {
         ExceptionLogger.logException(e);
      }

      MemoryUtil.memFree(buffer);
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
   }

   public void loadMaskRegion(ByteBuffer cache) {
      if (cache != null) {
         this.mask = new Mask();
         this.mask.mask = new BooleanGrid(this.width, this.height);
         this.mask.mask.LoadFromByteBuffer(cache);
      }
   }

   public void saveMaskRegion(ByteBuffer cache) {
      if (cache != null) {
         this.mask.mask.PutToByteBuffer(cache);
      }
   }

   public int getRealWidth() {
      return this.realWidth;
   }

   public void setRealWidth(int realWidth) {
      this.realWidth = realWidth;
   }

   public int getRealHeight() {
      return this.realHeight;
   }

   public void setRealHeight(int realHeight) {
      this.realHeight = realHeight;
   }

   public Vector2 getUVScale(Vector2 uvScale) {
      uvScale.set(1.0F, 1.0F);
      if (this.dataid == null) {
         return uvScale;
      }

      if (this.dataid.heightHw != this.dataid.height || this.dataid.widthHw != this.dataid.width) {
         uvScale.x = (float)this.dataid.width / this.dataid.widthHw;
         uvScale.y = (float)this.dataid.height / this.dataid.heightHw;
      }

      return uvScale;
   }

   private void syncReadSize() {
      PNGSize pngSize = Texture.pngSize.get();
      String fileName = this.name;
      if (this.dataid != null && this.dataid.getPath() != null && this.dataid.getPath().isValid()) {
         fileName = this.dataid.getPath().getPath();
      }

      ZomboidFileSystem.instance.validatePrefix(fileName);
      pngSize.readSize(fileName);
      this.width = pngSize.width;
      this.height = pngSize.height;
   }

   public AssetType getType() {
      return ASSET_TYPE;
   }

   public void onBeforeReady() {
      if (this.assetParams != null) {
         this.assetParams.subTexture = null;
         this.assetParams = null;
      }

      this.solid = this.dataid.solid;
      if (this.splitX == -1) {
         this.width = this.dataid.width;
         this.height = this.dataid.height;
         this.xEnd = (float)this.width / this.dataid.widthHw;
         this.yEnd = (float)this.height / this.dataid.heightHw;
         if (this.dataid.mask != null) {
            this.createMask(this.dataid.mask);
         }
      } else {
         this.setRegion(this.splitX, this.splitY, this.splitW, this.splitH);
         if (this.dataid.mask != null) {
            this.mask = new Mask(this.dataid.mask, this.splitX, this.splitY, this.splitW, this.splitH);
         }
      }
   }

   public static void collectAllIcons(HashMap<String, String> map, HashMap<String, String> mapFull) {
      for (Entry<String, Texture> entry : s_sharedTextureTable.entrySet()) {
         if (entry.getKey().startsWith("media/ui/Container_") || entry.getKey().startsWith("Item_")) {
            String val = "";
            if (entry.getKey().startsWith("Item_")) {
               val = entry.getKey().replaceFirst("Item_", "");
            } else if (entry.getKey().startsWith("media/ui/Container_")) {
               String var5 = entry.getKey().replaceFirst("media/ui/Container_", "");
               val = var5.replaceAll("\\.png", "");
               DebugType.General.debugln("Adding %s, value = %s", new Object[]{val.toLowerCase(), entry.getKey()});
            }

            map.put(val.toLowerCase(), val);
            mapFull.put(val.toLowerCase(), entry.getKey());
         }
      }
   }

   public static final class TextureAssetParams extends AssetParams {
      int flags = 0;
      SubTexture subTexture;
   }

   /** pzopt: B218, the size that is known before the state questions. */
   public int pzoptBr218p_getHeight() {
      return this.height > 0 ? this.height : this.pzoptStock_getHeight();
   }

   public int pzoptStock_getHeight() { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B218, the size that is known before the state questions. */
   public int pzoptBr218p_getWidth() {
      return this.width > 0 ? this.width : this.pzoptStock_getWidth();
   }

   public int pzoptStock_getWidth() { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B218, the size that is known before the state questions. */
   public int pzoptBr218p_getHeightHW() {
      return this.height > 0 || this.splitX != -1 ? this.dataid.heightHw : this.pzoptStock_getHeightHW();
   }

   public int pzoptStock_getHeightHW() { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B218, the size that is known before the state questions. */
   public int pzoptBr218p_getWidthHW() {
      return this.width > 0 || this.splitX != -1 ? this.dataid.widthHw : this.pzoptStock_getWidthHW();
   }

   public int pzoptStock_getWidthHW() { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B220, plain text cut off by its length, no pattern. */
   public static void pzoptBr220_collectAllIcons(HashMap<String, String> map, HashMap<String, String> mapFull) {
      for (Entry<String, Texture> entry : s_sharedTextureTable.entrySet()) {
         String key = entry.getKey(), val;
         if (key.startsWith("Item_")) {
            val = key.substring(5);
         } else if (key.startsWith("media/ui/Container_")) {
            val = key.substring(19).replace(".png", "");
            DebugType.General.debugln("Adding %s, value = %s", new Object[]{val.toLowerCase(), key});
         } else {
            continue;
         }
         String lower = val.toLowerCase();
         map.put(lower, val);
         mapFull.put(lower, key);
      }
   }

   public static void pzoptBr220c_collectAllIcons(HashMap<String, String> map, HashMap<String, String> mapFull) { // pzopt: check
      HashMap<String, String> a = new HashMap<>(map), b = new HashMap<>(mapFull);
      pzoptBr220_collectAllIcons(a, b);
      pzoptStock_collectAllIcons(map, mapFull);
      pzopt.Br.check(220, a.equals(map) && b.equals(mapFull), true);
   }

   public static void pzoptStock_collectAllIcons(HashMap<String, String> map, HashMap<String, String> mapFull) { // pzopt
      throw new IllegalStateException();
   }

}
