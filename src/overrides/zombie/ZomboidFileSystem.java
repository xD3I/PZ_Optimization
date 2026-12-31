package zombie;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileFilter;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.net.URI;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import javax.xml.bind.JAXBException;
import zombie.Lua.LuaEventManager;
import zombie.core.Core;
import zombie.core.GameMode;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.znet.SteamUtils;
import zombie.core.znet.SteamWorkshop;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.gameStates.ChooseGameInfo;
import zombie.gameStates.ChooseGameInfo.Mod;
import zombie.gameStates.ChooseGameInfo.PackFile;
import zombie.gameStates.ChooseGameInfo.TileDef;
import zombie.iso.IsoWorld;
import zombie.iso.enums.ChunkGenerationStatus;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.modding.ActiveMods;
import zombie.modding.ActiveModsFile;
import zombie.network.CoopMaster;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.util.PZXmlUtil;
import zombie.util.ResettableLazyValue;
import zombie.util.StringUtils;

public final class ZomboidFileSystem {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.ZomboidFileSystem");
   }

   private final pzopt.FileList pzoptFiles = new pzopt.FileList(); // pzopt: fileListFast, which paths of loadList are ordinary files
   private static final String UNTRUSTED_MOD_ID = "<untrusted>";
   public static final ZomboidFileSystem instance = new ZomboidFileSystem();
   private final List<String> loadList = new ArrayList<>();
   private final Map<String, String> modIdToDir = new HashMap<>();
   private final Map<String, Mod> modDirToMod = new HashMap<>();
   private volatile List<String> modFolders;
   private List<String> modFoldersOrder;
   public final Map<String, String> activeFileMap = new HashMap<>();
   private final Set<String> allAbsolutePaths = new HashSet<>();
   private final ResettableLazyValue<List<Path>> allowedPrefixes = new ResettableLazyValue(() -> {
      List<String> knownBases = new ArrayList<>();
      instance.getAllModFolders(knownBases);
      knownBases.add(instance.getCacheDir());
      knownBases.add(instance.base.absoluteFile.getAbsolutePath());
      return knownBases.stream().map(ZomboidFileSystem::normalizeToPath).toList().reversed();
   });
   public final ZomboidFileSystem.PZFolder base = new ZomboidFileSystem.PZFolder();
   private final ZomboidFileSystem.PZFolder workdir = new ZomboidFileSystem.PZFolder();
   private File localWorkdir;
   private final ZomboidFileSystem.PZFolder anims = new ZomboidFileSystem.PZFolder();
   private final ZomboidFileSystem.PZFolder animsX = new ZomboidFileSystem.PZFolder();
   private final ZomboidFileSystem.PZFolder animSets = new ZomboidFileSystem.PZFolder();
   private final ZomboidFileSystem.PZFolder actiongroups = new ZomboidFileSystem.PZFolder();
   private File cacheDir;
   private final ConcurrentHashMap<String, String> relativeMap = new ConcurrentHashMap<>();
   public final ThreadLocal<Boolean> ignoreActiveFileMap = ThreadLocal.withInitial(() -> Boolean.FALSE);
   private final ConcurrentHashMap<String, URI> canonicalUriMap = new ConcurrentHashMap<>();
   private final List<String> mods = new ArrayList<String>() {
      @Override
      public boolean contains(Object modId) {
         return this.indexOf(modId) >= 0;
      }

      @Override
      public int indexOf(Object modId) {
         return super.indexOf(modId instanceof String oldOrCurrentModId ? ChooseGameInfo.resolveModId(oldOrCurrentModId) : modId);
      }
   };
   private final Set<String> loadedPacks = new HashSet<>();
   private FileGuidTable fileGuidTable;
   private boolean fileGuidTableWatcherActive;
   private final PredicatedFileWatcher modFileWatcher = new PredicatedFileWatcher(this::isModFile, this::onModFileChanged);
   private final Set<String> watchedModFolders = new HashSet<>();
   private long modsChangedTime;
   private static String startupTimeStamp;
   private static final SimpleDateFormat s_dateTimeSdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm");
   private static final SimpleDateFormat s_dateOnlySdf = new SimpleDateFormat("yyyy-MM-dd");

   private ZomboidFileSystem() {
   }

   public boolean isInitialized() {
      return this.base.absoluteFile != null;
   }

   public void init() throws IOException {
      this.base.set(new File("./"));
      this.workdir.set(new File(this.base.canonicalFile, "media"));
      this.localWorkdir = this.base.canonicalFile.toPath().relativize(this.workdir.canonicalFile.toPath()).toFile();
      this.anims.set(new File(this.workdir.canonicalFile, "anims"));
      this.animsX.set(new File(this.workdir.canonicalFile, "anims_X"));
      this.animSets.set(new File(this.workdir.canonicalFile, "AnimSets"));
      this.actiongroups.set(new File(this.workdir.canonicalFile, "actiongroups"));
      this.searchFolders(this.workdir.canonicalFile);

      for (int n = 0; n < this.loadList.size(); n++) {
         String rel = this.pzoptFiles.relative(this.base.lowercaseUri, n, this.loadList.get(n)); // pzopt: fileListFast
         if (rel == null) rel = this.getRelativeFile(this.loadList.get(n)); // pzopt: fileListFast
         File file = new File(this.loadList.get(n)).getAbsoluteFile();
         String abs = file.getAbsolutePath();
         if (!this.pzoptFiles.isFile(n) && file.isDirectory()) { // pzopt: fileListFast
            abs = abs + File.separator;
         }

         this.activeFileMap.put(rel.toLowerCase(Locale.ENGLISH), abs);
         this.allAbsolutePaths.add(abs);
      }

      this.loadList.clear();
   }

   public File getCanonicalFile(File parent, String child) {
      if (!parent.isDirectory()) {
         return new File(parent, child);
      }

      File[] files = parent.listFiles((dir, name) -> name.equalsIgnoreCase(child));
      return files != null && files.length != 0 ? files[0] : new File(parent, child);
   }

   public String getGameModeCacheDir() {
      if (Core.getInstance().getGameMode() == null) {
         Core.getInstance().setGameMode(GameMode.SANDBOX);
      }

      String cacheDirRoot = this.getSaveDir();
      return cacheDirRoot + File.separator + Core.getInstance().getGameMode();
   }

   public String getCurrentSaveDir() {
      return this.getGameModeCacheDir() + File.separator + Core.gameSaveWorld();
   }

   public String getFileNameInCurrentSave(String fileName) {
      return this.getCurrentSaveDir() + File.separator + fileName;
   }

   public String getFileNameInCurrentSave(String subDir, String fileName) {
      return this.getFileNameInCurrentSave(subDir + File.separator + fileName);
   }

   public String getFileNameInCurrentSave(String subDir1, String subDir2, String fileName) {
      return this.getFileNameInCurrentSave(subDir1 + File.separator + subDir2 + File.separator + fileName);
   }

   public File getFileInCurrentSave(String fileName) {
      return new File(this.getFileNameInCurrentSave(fileName));
   }

   public File getFileInCurrentSave(String subDir, String fileName) {
      return new File(this.getFileNameInCurrentSave(subDir, fileName));
   }

   public File getFileInCurrentSave(String subDir1, String subDir2, String fileName) {
      return new File(this.getFileNameInCurrentSave(subDir1, subDir2, fileName));
   }

   public String getSaveDir() {
      String savesDir = this.getCacheDirSub("Saves");
      ensureFolderExists(savesDir);
      return savesDir;
   }

   public String getSaveDirSub(String subPath) {
      return this.getSaveDir() + File.separator + subPath;
   }

   public String getScreenshotDir() {
      String dir = this.getCacheDirSub("Screenshots");
      ensureFolderExists(dir);
      return dir;
   }

   public String getScreenshotDirSub(String subPath) {
      return this.getScreenshotDir() + File.separator + subPath;
   }

   public void setCacheDir(String dir) {
      dir = dir.replace("/", File.separator);
      this.cacheDir = new File(dir).getAbsoluteFile();
      ensureFolderExists(this.cacheDir);
   }

   public String getCacheDir() {
      if (this.cacheDir == null) {
         String cacheDirRoot = System.getProperty("deployment.user.cachedir");
         if (cacheDirRoot == null || System.getProperty("os.name").startsWith("Win")) {
            cacheDirRoot = System.getProperty("user.home");
         }

         String cacheDirPath = cacheDirRoot + File.separator + "Zomboid";
         this.setCacheDir(cacheDirPath);
      }

      return this.cacheDir.getPath();
   }

   public String getCacheDirSub(String subPath) {
      return this.getCacheDir() + File.separator + subPath;
   }

   public String getMessagingDir() {
      String messagingDir = this.getCacheDirSub("messaging");
      ensureFolderExists(messagingDir);
      return messagingDir;
   }

   public String getMessagingDirSub(String subPath) {
      return this.getMessagingDir() + File.separator + subPath;
   }

   public URI getMediaLowercaseURI() {
      return this.workdir.lowercaseUri;
   }

   public File getMediaRootFile() {
      assert this.workdir.canonicalFile != null;
      return this.workdir.canonicalFile;
   }

   public String getMediaRootPath() {
      return this.workdir.canonicalFile.getPath();
   }

   public File getMediaFile(String subPath) {
      assert this.workdir.canonicalFile != null;
      return new File(this.workdir.canonicalFile, subPath);
   }

   public String getMediaPath(String subPath) {
      return this.getMediaFile(subPath).getPath();
   }

   public String getAbsoluteWorkDir() {
      return this.workdir.canonicalFile.getPath();
   }

   public String getLocalWorkDir() {
      return this.localWorkdir.getPath();
   }

   public String getLocalWorkDirSub(String subPath) {
      return this.getLocalWorkDir() + File.separator + subPath;
   }

   public File getAnimsXFile() {
      return this.animsX.canonicalFile;
   }

   public String getAnimSetsPath() {
      return this.animSets.canonicalFile.getPath();
   }

   public String getActionGroupsPath() {
      return this.actiongroups.canonicalFile.getPath();
   }

   public static boolean ensureFolderExists(String path) {
      return ensureFolderExists(new File(path).getAbsoluteFile());
   }

   public static boolean ensureFolderExists(File directory) {
      return directory.isDirectory() || directory.mkdirs();
   }

   public void searchFolders(File fo) {
      if (!GameServer.server) {
         Thread.yield();
         Core.getInstance().DoFrameReady();
      }

      if (fo.isDirectory()) {
         String path = fo.getAbsolutePath().replace("\\", "/").replace("./", "");
         if (path.contains("media/maps/")) {
            this.loadList.add(path);
            this.pzoptFiles.added(this.loadList.size() - 1, fo, path); // pzopt: fileListFast
         }

         File[] pzoptList = pzopt.FileList.list(fo); // pzopt: fileListFast, the entries with their kind from one listing
         if (pzoptList != null) { // pzopt: fileListFast
            for (File f : pzoptList) this.searchFolders(f); // pzopt: fileListFast
            return; // pzopt: fileListFast
         } // pzopt: fileListFast

         String[] internalNames = fo.list();

         for (int i = 0; i < internalNames.length; i++) {
            this.searchFolders(new File(fo.getAbsolutePath() + File.separator + internalNames[i]));
         }
      } else {
         this.loadList.add(fo.getAbsolutePath().replace("\\", "/").replace("./", ""));
         this.pzoptFiles.added(this.loadList.size() - 1, fo, this.loadList.get(this.loadList.size() - 1)); // pzopt: fileListFast
      }
   }

   public Object[] getAllPathsContaining(String str) {
      ArrayList<String> loadList = new ArrayList<>();

      for (Entry<String, String> entry : this.activeFileMap.entrySet()) {
         if (entry.getKey().contains(str)) {
            loadList.add(entry.getValue());
         }
      }

      return loadList.toArray();
   }

   public Object[] getAllPathsContaining(String str, String str2) {
      ArrayList<String> loadList = new ArrayList<>();

      for (Entry<String, String> entry : this.activeFileMap.entrySet()) {
         if (entry.getKey().contains(str) && entry.getKey().contains(str2)) {
            loadList.add(entry.getValue());
         }
      }

      return loadList.toArray();
   }

   public synchronized String getString(String str) {
      if (this.ignoreActiveFileMap.get()) {
         return str;
      }

      String lower = str.toLowerCase(Locale.ENGLISH);
      String relative = this.relativeMap.get(lower);
      if (relative != null) {
         lower = relative;
      } else {
         String ostr = lower;
         String var6 = this.getRelativeFile(str);
         lower = var6.toLowerCase(Locale.ENGLISH);
         this.relativeMap.put(ostr, lower);
      }

      String absolute = this.activeFileMap.get(lower);
      return absolute != null ? absolute : str;
   }

   public synchronized String getDirectoryString(String str) {
      String absPath = this.getString(str);
      if (absPath != str) {
         return absPath;
      } else {
         return str.endsWith("/") ? this.getString(str.substring(0, str.length() - 1)) : this.getString(str + "/");
      }
   }

   public synchronized boolean isKnownFile(String str) {
      if (this.allAbsolutePaths.contains(str)) {
         return true;
      }

      String lower = str.toLowerCase(Locale.ENGLISH);
      String relative = this.relativeMap.get(lower);
      if (relative != null) {
         lower = relative;
      } else {
         String ostr = lower;
         String var6 = this.getRelativeFile(str);
         lower = var6.toLowerCase(Locale.ENGLISH);
         this.relativeMap.put(ostr, lower);
      }

      String absolute = this.activeFileMap.get(lower);
      return absolute != null;
   }

   public String getAbsolutePath(String rel) {
      String lower = rel.toLowerCase(Locale.ENGLISH);
      return this.activeFileMap.get(lower);
   }

   public void Reset() {
      this.loadList.clear();
      this.activeFileMap.clear();
      this.allAbsolutePaths.clear();
      this.canonicalUriMap.clear();
      this.modIdToDir.clear();
      this.modDirToMod.clear();
      this.mods.clear();
      ActiveMods.Reset();
      if (this.fileGuidTable != null) {
         this.fileGuidTable.clear();
         this.fileGuidTable = null;
      }

      this.resetModFolders();
   }

   public File getCanonicalFile(File file) {
      try {
         return file.getCanonicalFile();
      } catch (Exception e) {
         return file.getAbsoluteFile();
      }
   }

   public File getCanonicalFile(String path) {
      return this.getCanonicalFile(new File(path));
   }

   public String getCanonicalPath(File file) {
      try {
         return file.getCanonicalPath();
      } catch (Exception e) {
         return file.getAbsolutePath();
      }
   }

   public String getCanonicalPath(String path) {
      return this.getCanonicalPath(new File(path));
   }

   public URI getCanonicalURI(String path) {
      URI uri = this.canonicalUriMap.get(path);
      if (uri == null) {
         uri = this.getCanonicalFile(path).toURI();
         this.canonicalUriMap.put(path, uri);
      }

      return uri;
   }

   public void resetModCaches() {
      this.modIdToDir.clear();
      this.modDirToMod.clear();
      this.resetModFolders();
      ChooseGameInfo.Reset();
   }

   public void resetModFolders() {
      this.modFolders = null;
      this.allowedPrefixes.reset();
   }

   public void getInstalledItemModsFolders(List<String> out) {
      if (SteamUtils.isSteamModeEnabled()) {
         String[] folders = SteamWorkshop.instance.GetInstalledItemFolders();
         if (folders != null) {
            for (String folder : folders) {
               File file = new File(folder + File.separator + "mods");
               if (file.exists()) {
                  out.add(file.getAbsolutePath());
               }
            }
         }
      }
   }

   public void getStagedItemModsFolders(List<String> out) {
      if (SteamUtils.isSteamModeEnabled()) {
         List<String> folders = SteamWorkshop.instance.getStageFolders();

         for (int i = 0; i < folders.size(); i++) {
            File file = new File(folders.get(i) + File.separator + "Contents" + File.separator + "mods");
            if (file.exists()) {
               out.add(file.getAbsolutePath());
            }
         }
      }
   }

   public String getModVersionDirName(Path modDir) {
      int gameVersion = Core.getInstance().getGameVersion().getInt();
      String versionDirName = Core.getInstance().getBreakModGameVersion().toString();
      int bestVersion = Core.getInstance().getBreakModGameVersion().getInt();
      String[] dirFileNames = modDir.toFile().list();
      if (dirFileNames != null) {
         for (String name : dirFileNames) {
            int version = this.getGameVersionIntFromName(name);
            if (version >= bestVersion && version <= gameVersion) {
               versionDirName = name;
               bestVersion = version;
            }
         }
      }

      return versionDirName;
   }

   private void getAllModFoldersAux(String folder, List<String> out) {
      Path dir = FileSystems.getDefault().getPath(folder);
      if (Files.exists(dir)) {
         try (DirectoryStream<Path> dstrm = Files.newDirectoryStream(dir, x$0 -> Files.isDirectory(x$0))) {
            for (Path path : dstrm) {
               if (path.getFileName().toString().equalsIgnoreCase("examplemod")) {
                  DebugType.Mod.println("refusing to list " + path.getFileName());
               } else {
                  String commonDirName = "common";
                  String versionDirName = this.getModVersionDirName(path);
                  if (Files.exists(path.resolve("common", "mod.info")) || Files.exists(path.resolve(versionDirName, "mod.info"))) {
                     String absolutePath = path.toAbsolutePath().toString();
                     Path commonDirMedia = path.resolve("common", "media");
                     Path versionDirMedia = path.resolve(versionDirName, "media");
                     if (!this.watchedModFolders.contains(absolutePath)) {
                        this.watchedModFolders.add(absolutePath);
                        DebugFileWatcher.instance.addDirectory(absolutePath);
                        if (Files.exists(commonDirMedia)) {
                           DebugFileWatcher.instance.addDirectoryRecurse(commonDirMedia.toAbsolutePath().toString());
                        }

                        if (Files.exists(versionDirMedia)) {
                           DebugFileWatcher.instance.addDirectoryRecurse(versionDirMedia.toAbsolutePath().toString());
                        }
                     }

                     out.add(absolutePath);
                  }
               }
            }
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
         }
      }
   }

   public void setModFoldersOrder(String s) {
      this.modFoldersOrder = new ArrayList<>(Arrays.asList(s.split(",")));
   }

   public synchronized void getAllModFolders(List<String> out) {
      List<String> result = this.modFolders;
      if (result == null) {
         result = new ArrayList<>();
         if (this.modFoldersOrder == null) {
            this.setModFoldersOrder("workshop,steam,mods");
         }

         List<String> modsFolders = new ArrayList<>();

         for (int i = 0; i < this.modFoldersOrder.size(); i++) {
            String s = this.modFoldersOrder.get(i);
            if ("workshop".equals(s)) {
               this.getStagedItemModsFolders(modsFolders);
            }

            if ("steam".equals(s)) {
               this.getInstalledItemModsFolders(modsFolders);
            }

            if ("mods".equals(s)) {
               File file = new File(instance.getCacheDirSub("mods"));
               if (!file.exists()) {
                  file.mkdirs();
               }

               modsFolders.add(file.getAbsolutePath());
            }
         }

         for (int j = 0; j < modsFolders.size(); j++) {
            String folder = modsFolders.get(j);
            if (!this.watchedModFolders.contains(folder)) {
               this.watchedModFolders.add(folder);
               DebugFileWatcher.instance.addDirectory(folder);
            }

            this.getAllModFoldersAux(folder, result);
         }

         DebugFileWatcher.instance.add(this.modFileWatcher);
         this.modFolders = result;
      }

      out.clear();
      out.addAll(result);
   }

   public int getGameVersionIntFromName(String name) {
      if (name == null) {
         return 0;
      } else {
         String[] parts = name.split("\\.");
         if (parts.length == 1) {
            return PZMath.tryParseInt(parts[0], 0) * 1000 * 1000;
         } else {
            return parts.length >= 2 ? PZMath.tryParseInt(parts[0], 0) * 1000 * 1000 + Math.clamp(PZMath.tryParseInt(parts[1], 0), 0, 999) * 1000 : 0;
         }
      }
   }

   public ArrayList<Mod> getWorkshopItemMods(long itemID) {
      ArrayList<Mod> mods = new ArrayList<>();
      if (!SteamUtils.isSteamModeEnabled()) {
         return mods;
      }

      String folder = SteamWorkshop.instance.GetItemInstallFolder(itemID);
      if (folder == null) {
         return mods;
      }

      File file = new File(folder + File.separator + "mods");
      if (file.exists() && file.isDirectory()) {
         File[] files = file.listFiles();

         for (File file2 : files) {
            if (file2.isDirectory()) {
               Mod modInfo = ChooseGameInfo.readModInfo(file2.getAbsolutePath());
               if (modInfo != null) {
                  mods.add(modInfo);
               }
            }
         }

         return mods;
      } else {
         return mods;
      }
   }

   public void setModIdToDir(String id, String dir) {
      this.modIdToDir.putIfAbsent(id, dir);
   }

   public Mod searchForModInfo(File path, String modSearched, ArrayList<Mod> mods) {
      if (path.isDirectory()) {
         String[] internalNames = path.list();
         if (internalNames == null) {
            return null;
         }

         for (int i = 0; i < internalNames.length; i++) {
            File file = new File(path.getAbsolutePath() + File.separator + internalNames[i]);
            Mod result = this.searchForModInfo(file, modSearched, mods);
            if (result != null) {
               return result;
            }
         }
      } else if (path.getAbsolutePath().endsWith("mod.info")) {
         Mod mod = ChooseGameInfo.readModInfo(path.getAbsoluteFile().getParent());
         if (mod == null) {
            return null;
         }

         if (!mod.getId().equals("\\")) {
            this.modIdToDir.put(mod.getId(), mod.getDir());
            mods.add(mod);
         }

         if (mod.getId().equals(modSearched)) {
            return mod;
         }
      }

      return null;
   }

   public void loadMod(String modId) {
      if (this.getModDir(modId) != null) {
         if (CoopMaster.instance != null) {
            CoopMaster.instance.update();
         }

         DebugType.Mod.println("loading " + modId);
         Mod mod = this.getModInfoForDir(this.getModDir(modId));
         this.loadList.clear();
         File modPathbase = new File(mod.getCommonDir().toLowerCase(Locale.ENGLISH));
         URI modPathbaseURI = modPathbase.toURI();
         this.searchFolders(new File(mod.getCommonDir()));

         for (int n = 0; n < this.loadList.size(); n++) {
            String rel = this.pzoptFiles.relative(modPathbaseURI, n, this.loadList.get(n)); // pzopt: fileListFast
            if (rel == null) rel = this.getRelativeFile(modPathbaseURI, this.loadList.get(n)); // pzopt: fileListFast
            rel = rel.toLowerCase(Locale.ENGLISH);
            if (this.activeFileMap.containsKey(rel) && !rel.endsWith("mod.info") && !rel.endsWith("poster.png")) {
               DebugType.Mod.println("mod \"" + modId + "\" overrides " + rel);
            }

            String absPath = new File(this.loadList.get(n)).getAbsolutePath();
            this.activeFileMap.put(rel, absPath);
            this.allAbsolutePaths.add(absPath);
         }

         this.loadList.clear();
         modPathbase = new File(mod.getVersionDir().toLowerCase(Locale.ENGLISH));
         modPathbaseURI = modPathbase.toURI();
         this.searchFolders(new File(mod.getVersionDir()));

         for (int n = 0; n < this.loadList.size(); n++) {
            String rel = this.pzoptFiles.relative(modPathbaseURI, n, this.loadList.get(n)); // pzopt: fileListFast
            if (rel == null) rel = this.getRelativeFile(modPathbaseURI, this.loadList.get(n)); // pzopt: fileListFast
            rel = rel.toLowerCase(Locale.ENGLISH);
            if (this.activeFileMap.containsKey(rel) && !rel.endsWith("mod.info") && !rel.endsWith("poster.png")) {
               DebugType.Mod.println("mod \"" + modId + "\" overrides " + rel);
            }

            String absPath = new File(this.loadList.get(n)).getAbsolutePath();
            this.activeFileMap.put(rel, absPath);
            this.allAbsolutePaths.add(absPath);
         }

         this.loadList.clear();
      }
   }

   private ArrayList<String> readLoadedDotTxt() {
      String path = Core.getMyDocumentFolder() + File.separator + "mods" + File.separator + "loaded.txt";
      File file = new File(path);
      if (!file.exists()) {
         return null;
      }

      ArrayList<String> modIDs = new ArrayList<>();

      try (
         FileReader fr = new FileReader(path);
         BufferedReader br = new BufferedReader(fr);
      ) {
         for (String str = br.readLine(); str != null; str = br.readLine()) {
            str = str.trim();
            if (!str.isEmpty()) {
               modIDs.add(str);
            }
         }
      } catch (Exception e) {
         ExceptionLogger.logException(e);
         modIDs = null;
      }

      try {
         file.delete();
      } catch (Exception e) {
         ExceptionLogger.logException(e);
      }

      return modIDs;
   }

   private ActiveMods readDefaultModsTxt() {
      ActiveMods activeMods = ActiveMods.getById("default");
      ArrayList<String> modIDs = this.readLoadedDotTxt();
      if (modIDs != null) {
         activeMods.getMods().addAll(modIDs);
         this.saveModsFile();
      }

      activeMods.clear();
      String path = Core.getMyDocumentFolder() + File.separator + "mods" + File.separator + "default.txt";

      try {
         ActiveModsFile activeModsFile = new ActiveModsFile();
         if (activeModsFile.read(path, activeMods)) {
         }
      } catch (Exception e) {
         ExceptionLogger.logException(e);
      }

      return activeMods;
   }

   public void loadMods(String activeMods) {
      if (Core.optionModsEnabled) {
         if (GameClient.client) {
            ArrayList<String> toLoad = new ArrayList<>();
            this.loadTranslationMods(toLoad);
            toLoad.addAll(GameClient.instance.serverMods);
            this.loadMods(toLoad);
         } else {
            ActiveMods activeMods1 = ActiveMods.getById(activeMods);
            if (!"default".equalsIgnoreCase(activeMods)) {
               ActiveMods.setLoadedMods(activeMods1);
               this.loadMods(activeMods1.getMods());
            } else {
               try {
                  activeMods1 = this.readDefaultModsTxt();
                  activeMods1.checkMissingMods();
                  activeMods1.checkMissingMaps();
                  ActiveMods.setLoadedMods(activeMods1);
                  this.loadMods(activeMods1.getMods());
               } catch (Exception e) {
                  ExceptionLogger.logException(e);
               }
            }
         }
      }
   }

   private boolean isValidTranslationModSubDir(ZomboidFileSystem.PZFolder pzFolder) {
      this.loadList.clear();
      this.searchFolders(pzFolder.canonicalFile);

      for (String path : this.loadList) {
         String rel = this.getRelativeFile(pzFolder.lowercaseUri, path);
         if (rel.startsWith("media/")) {
            if (!rel.startsWith("media/lua/shared/translate/")) {
               return false;
            }

            if (!rel.endsWith(".txt") && !rel.endsWith(".json")) {
               return false;
            }
         }
      }

      return true;
   }

   private boolean isTranslationMod(String modId) {
      Mod info = ChooseGameInfo.getAvailableModDetails(modId);
      return info == null ? false : this.isValidTranslationModSubDir(info.baseFile.common) && this.isValidTranslationModSubDir(info.baseFile.version);
   }

   private void loadTranslationMods(List<String> toLoad) {
      if (GameClient.client) {
         ActiveMods activeMods = this.readDefaultModsTxt();
         List<String> mods = new ArrayList<>();
         if (this.loadModsAux(activeMods.getMods(), mods) == null) {
            for (String modId : mods) {
               if (this.isTranslationMod(modId)) {
                  DebugType.Mod.println("loading translation mod \"" + modId + "\"");
                  if (!toLoad.contains(modId)) {
                     toLoad.add(modId);
                  }
               }
            }
         }
      }
   }

   private String loadModAndRequired(String modId, List<String> ordered) {
      if (modId.isEmpty()) {
         return null;
      }

      if (modId.equalsIgnoreCase("examplemod")) {
         DebugType.Mod.warn("refusing to load " + modId);
         return null;
      }

      Mod info = ChooseGameInfo.getAvailableModDetails(modId);
      if (info == null) {
         if (GameServer.server) {
            GameServer.ServerMods.remove(modId);
         }

         DebugType.Mod.warn("required mod \"" + modId + "\" not found");
         return modId;
      } else {
         String currentModId = info.getId();
         if (ordered.contains(currentModId)) {
            return null;
         }

         if (info.getRequire() != null) {
            String reqId = this.loadModsAux(info.getRequire(), ordered);
            if (reqId != null) {
               return reqId;
            }
         }

         ordered.add(currentModId);
         return null;
      }
   }

   public String loadModsAux(List<String> toLoad, List<String> ordered) {
      for (String modId : toLoad) {
         String failId = this.loadModAndRequired(modId, ordered);
         if (failId != null) {
            return failId;
         }
      }

      return null;
   }

   public void loadMods(List<String> toLoad) {
      this.mods.clear();

      for (String modId : toLoad) {
         this.loadModAndRequired(modId, this.mods);
      }

      for (String modId : this.mods) {
         this.loadMod(modId);
      }
   }

   public List<String> getModIDs() {
      return this.mods;
   }

   public String getModDir(String modId) {
      return this.modIdToDir.get(modId);
   }

   public String getModStorageDir(String modId) {
      return this.getCacheDirSub("mod_storage") + File.separator + modId;
   }

   public String getModIdForFile(String path) {
      Path filePath = normalizeToPath(path);

      for (Entry<String, String> modIdAndDir : this.modIdToDir.entrySet()) {
         if (filePath.startsWith(normalizeToPath(modIdAndDir.getValue()))) {
            return modIdAndDir.getKey();
         }
      }

      return !filePath.startsWith(normalizeToPath(this.workdir.absoluteFile.getPath()))
            && !filePath.startsWith(normalizeToPath(this.workdir.canonicalFile.getPath()))
         ? "<untrusted>"
         : null;
   }

   public Mod getModInfoForDir(String modDir) {
      Mod modInfo = this.modDirToMod.get(modDir);
      if (modInfo == null) {
         modInfo = new Mod(modDir);
         this.modDirToMod.put(modDir, modInfo);
      }

      return modInfo;
   }

   public ChunkGenerationStatus isModded(String path) {
      for (String lookup : this.modDirToMod.keySet()) {
         if (path.startsWith(lookup)) {
            return ChunkGenerationStatus.MODDED;
         }
      }

      return ChunkGenerationStatus.CORE;
   }

   public String getRelativeFile(File file) {
      return this.getRelativeFile(this.base.lowercaseUri, file.getAbsolutePath());
   }

   public String getRelativeFile(String string) {
      return this.getRelativeFile(this.base.lowercaseUri, string);
   }

   public String getRelativeFile(URI root, File file) {
      return this.getRelativeFile(root, file.getAbsolutePath());
   }

   public String getRelativeFile(URI root, String string) {
      String absolutePath = new File(string).getAbsolutePath();
      URI uri = new File(absolutePath.toLowerCase(Locale.ENGLISH)).toURI();
      URI rel = root.relativize(uri);
      if (rel.equals(uri)) {
         return string;
      }

      String relPath = rel.getPath();
      if (string.endsWith("/") && !relPath.endsWith("/")) {
         relPath = relPath + "/";
      }

      return relPath;
   }

   public String getAnimName(URI mediaURI, File file) {
      String relativePath = this.getRelativeFile(mediaURI, file);
      String animName = relativePath.toLowerCase(Locale.ENGLISH);
      int dotIndex = animName.lastIndexOf(46);
      if (dotIndex > -1) {
         animName = animName.substring(0, dotIndex);
      }

      if (animName.startsWith("anims/")) {
         animName = animName.substring("anims/".length());
      } else if (animName.startsWith("anims_x/")) {
         animName = animName.substring("anims_x/".length());
      }

      return animName;
   }

   public String resolveRelativePath(String srcFilePath, String relativePath) {
      Path srcPath = Paths.get(srcFilePath);
      Path srcFolder = srcPath.getParent();
      Path destPath = srcFolder.resolve(relativePath);
      String result = destPath.toString();
      return this.getRelativeFile(result);
   }

   public void saveModsFile() {
      try {
         ensureFolderExists(Core.getMyDocumentFolder() + File.separator + "mods");
         String path = Core.getMyDocumentFolder() + File.separator + "mods" + File.separator + "default.txt";
         ActiveModsFile activeModsFile = new ActiveModsFile();
         activeModsFile.write(path, ActiveMods.getById("default"));
      } catch (Exception e) {
         ExceptionLogger.logException(e);
      }
   }

   public void loadModPackFiles() {
      for (String modId : this.mods) {
         try {
            Mod info = ChooseGameInfo.getAvailableModDetails(modId);
            if (info != null) {
               for (PackFile pack : info.getPacks()) {
                  String rel = this.getRelativeFile("media/texturepacks/" + pack.name + ".pack");
                  rel = rel.toLowerCase(Locale.ENGLISH);
                  if (!this.activeFileMap.containsKey(rel)) {
                     DebugType.Mod.warn("pack file \"" + pack.name + "\" needed by " + modId + " not found");
                  } else {
                     String fileName = instance.getString("media/texturepacks/" + pack.name + ".pack");
                     if (!this.loadedPacks.contains(fileName)) {
                        GameWindow.LoadTexturePack(pack.name, pack.flags, modId);
                        this.loadedPacks.add(fileName);
                     }
                  }
               }
            }
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
         }
      }

      GameWindow.setTexturePackLookup();
   }

   public void loadModTileDefs() {
      Set<Integer> usedFileNumbers = new HashSet<>();

      for (String modId : this.mods) {
         try {
            Mod info = ChooseGameInfo.getAvailableModDetails(modId);
            if (info != null) {
               for (TileDef tileDef : info.getTileDefs()) {
                  if (usedFileNumbers.contains(tileDef.fileNumber)) {
                     DebugType.Mod.error("tiledef fileNumber " + tileDef.fileNumber + " used by more than one mod");
                  } else {
                     String name = tileDef.name;
                     String rel = this.getRelativeFile("media/" + name + ".tiles");
                     rel = rel.toLowerCase(Locale.ENGLISH);
                     if (!this.activeFileMap.containsKey(rel)) {
                        DebugType.Mod.error("tiledef file \"" + tileDef.name + "\" needed by " + modId + " not found");
                     } else {
                        name = this.activeFileMap.get(rel);
                        IsoWorld.instance.LoadTileDefinitions(IsoSpriteManager.instance, name, tileDef.fileNumber);
                        usedFileNumbers.add(tileDef.fileNumber);
                     }
                  }
               }
            }
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
         }
      }
   }

   public void loadModTileDefPropertyStrings() {
      Set<Integer> usedFileNumbers = new HashSet<>();

      for (String modId : this.mods) {
         try {
            Mod info = ChooseGameInfo.getAvailableModDetails(modId);
            if (info != null) {
               for (TileDef tileDef : info.getTileDefs()) {
                  if (usedFileNumbers.contains(tileDef.fileNumber)) {
                     DebugType.Mod.error("tiledef fileNumber " + tileDef.fileNumber + " used by more than one mod");
                  } else {
                     String name = tileDef.name;
                     String rel = this.getRelativeFile("media/" + name + ".tiles");
                     rel = rel.toLowerCase(Locale.ENGLISH);
                     if (!this.activeFileMap.containsKey(rel)) {
                        DebugType.Mod.error("tiledef file \"" + tileDef.name + "\" needed by " + modId + " not found");
                     } else {
                        name = this.activeFileMap.get(rel);
                        IsoWorld.instance.LoadTileDefinitionsPropertyStrings(IsoSpriteManager.instance, name, tileDef.fileNumber);
                        usedFileNumbers.add(tileDef.fileNumber);
                     }
                  }
               }
            }
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
         }
      }
   }

   public void loadFileGuidTable() {
      File file = instance.getMediaFile("fileGuidTable.xml");

      try (FileInputStream adrFile = new FileInputStream(file)) {
         this.fileGuidTable = (FileGuidTable)PZXmlUtil.unmarshal(FileGuidTable.class, adrFile);
         this.fileGuidTable.setModID("game");
      } catch (JAXBException | IOException e) {
         System.err.println("Failed to load file Guid table.");
         ExceptionLogger.logException(e);
         return;
      }

      try {
         for (String modID : this.getModIDs()) {
            Mod mod = ChooseGameInfo.getAvailableModDetails(modID);
            if (mod != null) {
               try (FileInputStream fis = new FileInputStream(mod.getCommonDir() + "/media/fileGuidTable.xml")) {
                  FileGuidTable table = (FileGuidTable)PZXmlUtil.unmarshal(FileGuidTable.class, fis);
                  table.setModID(modID);
                  table.dropEntriesWithUnsafePaths(modID);
                  this.fileGuidTable.mergeFrom(table);
               } catch (FileNotFoundException var15) {
               } catch (Exception ex) {
                  ExceptionLogger.logException(ex);
               }

               try (FileInputStream fis = new FileInputStream(mod.getVersionDir() + "/media/fileGuidTable.xml")) {
                  FileGuidTable table = (FileGuidTable)PZXmlUtil.unmarshal(FileGuidTable.class, fis);
                  table.setModID(modID);
                  table.dropEntriesWithUnsafePaths(modID);
                  this.fileGuidTable.mergeFrom(table);
               } catch (FileNotFoundException var11) {
               } catch (Exception ex) {
                  ExceptionLogger.logException(ex);
               }
            }
         }
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }

      this.fileGuidTable.loaded();
      if (!this.fileGuidTableWatcherActive) {
         DebugFileWatcher.instance.add(new PredicatedFileWatcher("media/fileGuidTable.xml", entryKey -> this.loadFileGuidTable()));
         this.fileGuidTableWatcherActive = true;
      }
   }

   public FileGuidTable getFileGuidTable() {
      if (this.fileGuidTable == null) {
         this.loadFileGuidTable();
      }

      return this.fileGuidTable;
   }

   public String getFilePathFromGuid(String guid) {
      FileGuidTable table = this.getFileGuidTable();
      return table != null ? table.getFilePathFromGuid(guid) : null;
   }

   public String getGuidFromFilePath(String path) {
      FileGuidTable table = this.getFileGuidTable();
      return table != null ? table.getGuidFromFilePath(path) : null;
   }

   public String resolveFileOrGUID(String source) {
      String fileName = source;
      String guidFileName = this.getFilePathFromGuid(source);
      if (guidFileName != null) {
         fileName = guidFileName;
      }

      String lower = fileName.toLowerCase(Locale.ENGLISH);
      return this.activeFileMap.containsKey(lower) ? this.activeFileMap.get(lower) : fileName;
   }

   public boolean isValidFilePathGuid(String source) {
      return this.getFilePathFromGuid(source) != null;
   }

   public static File[] listAllDirectories(String rootPath, FileFilter filter, boolean recursive) {
      File root = new File(rootPath).getAbsoluteFile();
      return listAllDirectories(root, filter, recursive);
   }

   public static File[] listAllDirectories(File root, FileFilter filter, boolean recursive) {
      if (!root.isDirectory()) {
         return new File[0];
      }

      ArrayList<File> result = new ArrayList<>();
      listAllDirectoriesInternal(root, filter, recursive, result);
      return result.toArray(new File[0]);
   }

   private static void listAllDirectoriesInternal(File folder, FileFilter filter, boolean recursive, ArrayList<File> result) {
      File[] list = folder.listFiles();
      if (list != null) {
         for (File listedFile : list) {
            if (!listedFile.isFile() && listedFile.isDirectory()) {
               if (filter.accept(listedFile)) {
                  result.add(listedFile);
               }

               if (recursive) {
                  listAllFilesInternal(listedFile, filter, true, result);
               }
            }
         }
      }
   }

   public static File[] listAllFiles(String folderPath, FileFilter filter, boolean recursive) {
      File folder = new File(folderPath).getAbsoluteFile();
      return listAllFiles(folder, filter, recursive);
   }

   public static File[] listAllFiles(File folder, FileFilter filter, boolean recursive) {
      if (folder != null && folder.isDirectory()) {
         ArrayList<File> result = new ArrayList<>();
         listAllFilesInternal(folder, filter, recursive, result);
         return result.toArray(new File[0]);
      } else {
         return new File[0];
      }
   }

   public static File[] listAllFiles(File folder) {
      return listAllFiles(folder, file -> true, false);
   }

   private static void listAllFilesInternal(File folder, FileFilter filter, boolean recursive, ArrayList<File> result) {
      File[] list = folder.listFiles();
      if (list != null) {
         for (File listedFile : list) {
            if (listedFile.isFile()) {
               if (filter.accept(listedFile)) {
                  result.add(listedFile);
               }
            } else if (listedFile.isDirectory() && recursive) {
               listAllFilesInternal(listedFile, filter, true, result);
            }
         }
      }
   }

   public void walkGameAndModFiles(String relPath, boolean recursive, ZomboidFileSystem.IWalkFilesVisitor consumer) {
      this.walkGameAndModFilesInternal(this.base.canonicalFile, relPath, recursive, consumer);
      List<String> modIDs = this.getModIDs();

      for (int n = 0; n < modIDs.size(); n++) {
         String modID = modIDs.get(n);
         Mod mod = ChooseGameInfo.getAvailableModDetails(modID);
         if (mod != null) {
            this.walkGameAndModFilesInternal(new File(mod.getCommonDir()), relPath, recursive, consumer);
            this.walkGameAndModFilesInternal(new File(mod.getVersionDir()), relPath, recursive, consumer);
         }
      }
   }

   private void walkGameAndModFilesInternal(File rootFile, String relPath, boolean recursive, ZomboidFileSystem.IWalkFilesVisitor consumer) {
      File fo = new File(rootFile, relPath);
      if (fo.isDirectory()) {
         File[] list = pzopt.FileList.list(fo); // pzopt: fileListFast, isFile / isDirectory of these cost nothing
         if (list == null) list = fo.listFiles(); // pzopt: fileListFast
         if (list != null) {
            for (File listedFile : list) {
               consumer.visit(listedFile, relPath);
               if (recursive && listedFile.isDirectory()) {
                  this.walkGameAndModFilesInternal(rootFile, relPath + "/" + listedFile.getName(), true, consumer);
               }
            }
         }
      }
   }

   public String[] resolveAllDirectories(String relPath, FileFilter filter, boolean recursive) {
      ArrayList<String> result = new ArrayList<>();
      this.walkGameAndModFiles(relPath, recursive, (file, relPath2) -> {
         if (file.isDirectory() && filter.accept(file)) {
            String relPath3 = relPath2 + "/" + file.getName();
            if (!result.contains(relPath3)) {
               result.add(relPath3);
            }
         }
      });
      return result.toArray(new String[0]);
   }

   public String[] resolveAllFiles(String relPath, FileFilter filter, boolean recursive) {
      ArrayList<String> result = new ArrayList<>();
      this.walkGameAndModFiles(relPath, recursive, (file, relPath2) -> {
         if (file.isFile() && filter.accept(file)) {
            String relPath3 = relPath2 + "/" + file.getName();
            if (!result.contains(relPath3)) {
               result.add(relPath3);
            }
         }
      });
      return result.toArray(new String[0]);
   }

   public String normalizeFolderPath(String path) {
      path = path.toLowerCase(Locale.ENGLISH).replace('\\', '/');
      path = path + "/";
      return path.replace("///", "/").replace("//", "/");
   }

   public static String processFilePath(String filePath, char separatorChar) {
      if (separatorChar != '\\') {
         filePath = filePath.replace('\\', separatorChar);
      }

      if (separatorChar != '/') {
         filePath = filePath.replace('/', separatorChar);
      }

      return filePath;
   }

   public boolean tryDeleteFile(String filePath) {
      if (StringUtils.isNullOrWhitespace(filePath)) {
         return false;
      }

      try {
         return this.deleteFile(filePath);
      } catch (IOException e) {
         DebugType.FileIO.printException(e, String.format("Failed to delete file: \"%s\"", filePath), LogSeverity.General);
         return false;
      }
   }

   public static boolean deleteDirectory(String dirPath) {
      File directoryToBeDeleted = new File(dirPath);
      File[] allContents = directoryToBeDeleted.listFiles();
      if (allContents != null) {
         for (File file : allContents) {
            deleteDirectory(file.getAbsolutePath());
         }
      }

      return directoryToBeDeleted.delete();
   }

   public boolean deleteFile(String filePath) throws IOException {
      File file = new File(filePath).getAbsoluteFile();
      if (!file.isFile()) {
         throw new FileNotFoundException(String.format("File path not found: \"%s\"", filePath));
      } else if (file.delete()) {
         DebugType.FileIO.debugln("File deleted successfully: \"%s\"", new Object[]{filePath});
         return true;
      } else {
         DebugType.FileIO.debugln("Failed to delete file: \"%s\"", new Object[]{filePath});
         return false;
      }
   }

   public void update() {
      if (this.modsChangedTime != 0L) {
         long now = System.currentTimeMillis();
         if (this.modsChangedTime <= now) {
            this.modsChangedTime = 0L;
            this.resetModCaches();

            for (String modID : this.getModIDs()) {
               ChooseGameInfo.getModDetails(modID);
            }

            LuaEventManager.triggerEvent("OnModsModified");
         }
      }
   }

   private boolean isModFile(String path) {
      if (this.modsChangedTime > 0L) {
         return false;
      }

      if (this.modFolders == null) {
         return false;
      }

      path = path.toLowerCase().replace('\\', '/');
      if (path.endsWith("/mods/default.txt")) {
         return false;
      }

      for (int i = 0; i < this.modFolders.size(); i++) {
         String path1 = this.modFolders.get(i).toLowerCase().replace('\\', '/');
         if (path.startsWith(path1)) {
            return true;
         }
      }

      return false;
   }

   private void onModFileChanged(String path) {
      this.modsChangedTime = System.currentTimeMillis() + 2000L;
   }

   public void cleanMultiplayerSaves() {
      DebugType.FileIO.println("Start cleaning save fs");
      String cacheDirRoot = this.getSaveDir();
      String saveDirRoot = cacheDirRoot + File.separator + "Multiplayer" + File.separator;
      File mpDir = new File(saveDirRoot);
      if (!mpDir.exists()) {
         mpDir.mkdir();
      }

      try {
         File[] mpDirFiles = mpDir.listFiles();

         for (File saveDir : mpDirFiles) {
            DebugType.FileIO.println("Checking " + saveDir.getAbsoluteFile() + " dir");
            if (saveDir.isDirectory()) {
               File mapBin = new File(saveDir + File.separator + "map.bin");
               if (mapBin.exists()) {
                  DebugType.FileIO.println("Processing dir: %s", new Object[]{saveDir.getAbsoluteFile()});

                  try {
                     Stream<Path> files = Files.walk(saveDir.toPath());
                     files.forEach(file -> {
                        if (file.getFileName().toString().matches("map_\\d+_\\d+.bin")) {
                           DebugType.FileIO.println("Delete %s", new Object[]{file.getFileName().toString()});
                           file.toFile().delete();
                        }
                     });
                  } catch (IOException e) {
                     throw new RuntimeException(e);
                  }
               }
            }
         }
      } catch (RuntimeException e) {
         DebugType.FileIO.printException(e, e.toString(), LogSeverity.Warning);
      }
   }

   public void resetDefaultModsForNewRelease(String versionStr) {
      ensureFolderExists(this.getCacheDirSub("mods"));
      String path = this.getCacheDirSub("mods") + File.separator + "reset-mods-" + versionStr + ".txt";
      File file = new File(path);
      if (!file.exists()) {
         try (
            FileWriter fr = new FileWriter(file);
            BufferedWriter br = new BufferedWriter(fr);
         ) {
            String contents = "If this file does not exist, default.txt will be reset to empty (no mods active).";
            br.write("If this file does not exist, default.txt will be reset to empty (no mods active).");
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
            return;
         }

         ActiveMods activeMods = ActiveMods.getById("default");
         activeMods.clear();
         this.saveModsFile();
      }
   }

   public static synchronized String getStartupTimeStamp() {
      if (startupTimeStamp == null) {
         startupTimeStamp = getDateTimeStampStringNow();
      }

      return startupTimeStamp;
   }

   public static String getDateTimeStampStringNow() {
      return getTimeStampStringNow(s_dateTimeSdf);
   }

   public static String getDateTimeStampString(Date time) {
      return getTimeStampString(time, s_dateTimeSdf);
   }

   public static String getDateStampString(Date time) {
      return getTimeStampString(time, s_dateOnlySdf);
   }

   public static String getTimeStampString(Date time, SimpleDateFormat format) {
      return format.format(time);
   }

   public static String getTimeStampStringNow(SimpleDateFormat format) {
      Date time = Calendar.getInstance().getTime();
      return getTimeStampString(time, format);
   }

   public static String getFileExtension(String path) {
      String fileName = new File(path).getName();
      int dotIndex = fileName.lastIndexOf(46);
      return dotIndex < 0 ? "" : fileName.substring(dotIndex + 1);
   }

   private static Path normalizeToPath(String path) {
      return Path.of(Path.of(path).normalize().toAbsolutePath().normalize().toString().toLowerCase());
   }

   public void validatePrefix(String input) {
      if (this.isInitialized()) {
         Path inputPath = normalizeToPath(input);
         List<Path> allowedPrefixes = (List<Path>)this.allowedPrefixes.get();
         int size = allowedPrefixes.size();

         for (int i = 0; i < size; i++) {
            Path allowedPrefix = allowedPrefixes.get(i);
            if (inputPath.startsWith(allowedPrefix)) {
               return;
            }
         }

         throw new IllegalArgumentException("Invalid prefix found for: %s".formatted(input));
      }
   }

   public static boolean isPlainFolderName(String name) {
      return name != null && !name.contains("/") && !name.contains("\\") && !StringUtils.containsDoubleDot(name) && processStringToValidFileName(name) != null;
   }

   public static boolean isPlainRelativePath(String path) {
      if (path == null) {
         return false;
      }

      for (String part : path.split("[/\\\\]", -1)) {
         if (!isPlainFolderName(part)) {
            return false;
         }
      }

      return true;
   }

   public static String getFileName(String filePath) {
      if (StringUtils.isNullOrWhitespace(filePath)) {
         return "";
      }

      int lastSlashIndex = PZMath.max(filePath.lastIndexOf(92), filePath.lastIndexOf(47));
      return lastSlashIndex == -1 ? filePath.trim() : filePath.substring(lastSlashIndex + 1).trim();
   }

   public static String getFileNameNoExtension(String filePath) {
      String fileName = getFileName(filePath);
      if (StringUtils.isNullOrWhitespace(fileName)) {
         return "";
      }

      int lastDotIdx = fileName.lastIndexOf(46);
      return lastDotIdx == -1 ? fileName : fileName.substring(0, lastDotIdx).trim();
   }

   public static String processStringToValidFileName(String fileNameRaw) {
      if (StringUtils.isNullOrEmpty(fileNameRaw)) {
         return null;
      }

      String fileNameTrimmedWhitespace = fileNameRaw.trim();
      if (StringUtils.isNullOrEmpty(fileNameTrimmedWhitespace)) {
         return null;
      }

      String fileNameTrimmedTrailingDots = trimTrailingDots(fileNameTrimmedWhitespace);
      if (StringUtils.isNullOrEmpty(fileNameTrimmedTrailingDots)) {
         return null;
      }

      String fileNameValidCharsOnly = ensureOnlyValidCharacters(fileNameTrimmedTrailingDots);
      if (StringUtils.isNullOrEmpty(fileNameValidCharsOnly)) {
         return null;
      }

      String fileNameSingleDots = ensureOnlySingleDots(fileNameValidCharsOnly);
      if (StringUtils.isNullOrEmpty(fileNameSingleDots)) {
         return null;
      }

      String fileNameMaxLength = ensureMaxLength(fileNameSingleDots);
      if (StringUtils.isNullOrEmpty(fileNameMaxLength)) {
         return null;
      }

      String fileNameTrimmedTrailingDots2 = trimTrailingDots(fileNameMaxLength);
      return StringUtils.isNullOrEmpty(fileNameTrimmedTrailingDots2) ? null : fileNameTrimmedTrailingDots2;
   }

   private static String trimTrailingDots(String fileNameRaw) {
      int fileNameRawLength = fileNameRaw.length();
      int fileNameLength = fileNameRawLength;

      for (int i = fileNameLength - 1; i >= 0; fileNameLength = i--) {
         char c = fileNameRaw.charAt(i);
         if (c != '.') {
            break;
         }
      }

      return fileNameLength == fileNameRawLength ? fileNameRaw : fileNameRaw.substring(0, fileNameLength);
   }

   private static String ensureOnlyValidCharacters(String fileNameRaw) {
      int length = fileNameRaw.length();
      StringBuilder stringBuilder = new StringBuilder(length);

      for (int i = 0; i < length; i++) {
         char c = fileNameRaw.charAt(i);
         if (isValidFileNameCharacter(c)) {
            stringBuilder.append(c);
         } else {
            stringBuilder.append('_');
         }
      }

      return stringBuilder.toString();
   }

   private static String ensureOnlySingleDots(String fileNameRaw) {
      int length = fileNameRaw.length();
      StringBuilder stringBuilder = new StringBuilder(length);

      for (int i = 0; i < length; i++) {
         char c = fileNameRaw.charAt(i);
         if (i > 0 && fileNameRaw.charAt(i - 1) == '.' && c == '.') {
            stringBuilder.append('_');
         } else {
            stringBuilder.append(c);
         }
      }

      return stringBuilder.toString();
   }

   private static String ensureMaxLength(String fileNameRaw) {
      int maxLength = 255;
      return fileNameRaw.length() <= 255 ? fileNameRaw : fileNameRaw.substring(0, 255);
   }

   private static boolean isValidFileNameCharacter(char c) {
      return c == '.' || c == '_' || c == '-' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
   }

   public interface IWalkFilesVisitor {
      void visit(File var1, String var2);
   }

   public static final class PZFolder {
      public File absoluteFile;
      public File canonicalFile;
      public URI canonicalUri;
      public URI lowercaseUri;

      public void set(File file) throws IOException {
         this.absoluteFile = file.getAbsoluteFile();
         this.canonicalFile = this.absoluteFile.getCanonicalFile();
         this.canonicalUri = this.canonicalFile.toURI();
         this.lowercaseUri = new File(this.canonicalFile.getPath().toLowerCase(Locale.ENGLISH)).toURI();
      }

      public void setWithCatch(File file) {
         try {
            this.set(file);
         } catch (IOException ex) {
            this.canonicalFile = null;
            this.canonicalUri = null;
            this.lowercaseUri = null;
            ExceptionLogger.logException(ex);
         }
      }
   }

   public static final class PZModFolder {
      public ZomboidFileSystem.PZFolder common = new ZomboidFileSystem.PZFolder();
      public ZomboidFileSystem.PZFolder version = new ZomboidFileSystem.PZFolder();

      public void setWithCatch(File commonFile, File versionFile) {
         this.common.setWithCatch(commonFile);
         this.version.setWithCatch(versionFile);
      }
   }
}
