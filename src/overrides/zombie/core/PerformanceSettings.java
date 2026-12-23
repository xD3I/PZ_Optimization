package zombie.core;

import zombie.UsedFromLua;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture; // pzopt: preview clip frames for the Optimizations tab
import zombie.iso.IsoPuddles;
import zombie.iso.IsoWater;
import zombie.ui.UIManager;

@UsedFromLua
public final class PerformanceSettings {
   public static int manualFrameSkips;
   private static int lockFps = 60;
   private static boolean uncappedFps;
   public static int waterQuality;
   public static int puddlesQuality;
   public static boolean newRoofHiding = true;
   public static boolean lightingThread = true;
   public static int lightingFps = 15;
   public static boolean auto3DZombies;
   public static final PerformanceSettings instance = new PerformanceSettings();
   public static boolean interpolateAnims = true;
   public static int animationSkip = 1;
   public static boolean modelLighting = true;
   public static int zombieAnimationSpeedFalloffCount = 6;
   public static int zombieBonusFullspeedFalloff = 3;
   public static int baseStaticAnimFramerate = 60;
   public static boolean useFbos;
   public static int numberZombiesBlended = 20;
   public static boolean fboRenderChunk = true;
   public static int fogQuality;
   public static int viewConeOpacity = 3;

   public static int getLockFPS() {
      return lockFps;
   }

   public static void setLockFPS(int lockFPS) {
      lockFps = lockFPS;
   }

   public boolean isFramerateUncapped() {
      return uncappedFps;
   }

   public void setFramerateUncapped(boolean uncappedFPS) {
      uncappedFps = uncappedFPS;
   }

   public int getFramerate() {
      return getLockFPS();
   }

   public void setFramerate(int framerate) {
      setLockFPS(framerate);
   }

   // pzopt: separate frame limiter for the menus (main menu, options); index convention of the
   // Display-options combo, see pzopt.FrameCap. Exposed to Lua because this class is.
   public int getMenuFramerateIndex() {
      return pzopt.FrameCap.menuIndex();
   }

   public void setMenuFramerateIndex(int index) {
      pzopt.FrameCap.setMenuIndex(index);
   }

   public int getMenuFramerateChoices() {
      return pzopt.FrameCap.MENU_CHOICES;
   }

   // pzopt: in-game cap from the extended "Framerate" combo; 0 = uncapped. Core.setFramerate only
   // knows the stock indices and options.ini cannot hold a value above 244.
   public void setGameFramerate(int fps) {
      pzopt.FrameCap.setGameFramerate(fps);
   }

   // pzopt: the "Optimizations" options tab (media/lua/client/pzopt/pzopt_optimizations_options.lua)
   // reads and writes the pzopt.Config keys through these; values are strings as in pzopt.properties.
   // Choices go to Zomboid/pzopt/options.ini (pzopt.UserOptions) and apply on the next launch; the
   // Profiler and Enhancements tabs' keys apply at once (pzopt.Config.reloadLive, pzopt.Enhancements).
   // The tab is offered whenever the build matches, also when the player switched every optimization
   // off (Config.enabled=false), so it can switch them back on.
   public boolean hasPzoptOptions() {
      return pzopt.Overrides.buildMatches();
   }

   // pzopt: the master switch as it is since boot: false = every override on its stock path.
   public boolean isPzoptEnabled() {
      return pzopt.Overrides.enabled();
   }

   public boolean isPzoptOptionKnown(String key) {
      return pzopt.Config.knows(key);
   }

   /** Harness UI rig: a microsecond clock (System.nanoTime / 1000) for timing Lua handlers. */
   public double pzoptMicros() {
      return System.nanoTime() / 1000.0;
   }

   /** Harness UI rig: one interaction happened (name, its handler's microseconds); UiProfile traces the frames after it. */
   public void pzoptUiMark(String name, double handlerUs) {
      pzopt.UiProfile.mark(name, handlerUs);
   }

   /** Harness loop-action rig (ui_script=loopab): the items devLoopActionKeys lets it switch, "" when unset. */
   public String pzoptLoopAbKeys() {
      return pzopt.LoopActionAb.keys();
   }

   /** Harness loop-action rig: the items {@code ids} on (true) or off from the next frame start; "" or why not. */
   public String pzoptLoopAbSet(String ids, boolean on) {
      return pzopt.LoopActionAb.request(ids, on);
   }

   /** Harness loop-action rig: the state asked for last is in force this frame. */
   public boolean pzoptLoopAbReady() {
      return pzopt.LoopActionAb.ready();
   }

   /** Harness loop-action rig: one timed call (action, repetition, on / off / warm / fixed, its microseconds), a row of pzopt-loopab.out. */
   public void pzoptLoopAbCall(String action, double rep, String state, double us) {
      pzopt.LoopActionAb.call(action, (int)rep, state, us);
   }

   /** Harness loop-action rig: the next {@code frames} whole frames as rows of {@code action}. */
   public void pzoptLoopAbHold(String action, double rep, String state, double frames) {
      pzopt.LoopActionAb.hold(action, (int)rep, state, (int)frames);
   }

   /** Harness loop-action rig: hold rows still to come. */
   public boolean pzoptLoopAbHolding() {
      return pzopt.LoopActionAb.holding();
   }

   /** Harness loop-action rig: the script is done, rows to disk. */
   public void pzoptLoopAbDone() {
      pzopt.LoopActionAb.done();
   }

   /** Harness UI rig: the input a scripted click / key stands for (uiRetained renders every element fresh, as for a real one). */
   public void pzoptUiInput() {
      pzopt.UiRetained.keyEvents++;
   }

   /** Harness UI rig: put the game's mouse at (x, y) UI pixels (the showcase aim override feeds Mouse.getXA / getYA). */
   public void pzoptUiMouse(double x, double y) {
      pzopt.Showcase.aimXA = (int)x;
      pzopt.Showcase.aimYA = (int)y;
      pzopt.Showcase.aimOverride = true;
   }

   /** Harness UI rig: give the mouse back. */
   public void pzoptUiMouseOff() {
      pzopt.Showcase.aimOverride = false;
      pzopt.Showcase.uiButtonOverride = false;
   }

   /** Harness UI rig: one mouse wheel step (zombie.input.Mouse sees it on its next update). */
   public void pzoptUiWheel(double delta) {
      pzopt.Showcase.uiWheel = (int)delta;
   }

   /** Harness UI rig: hold (true) or release (false) the left mouse button (zombie.input.Mouse sees it on its next update). */
   public void pzoptUiButton(boolean down) {
      pzopt.Showcase.uiButtonDown = down;
      pzopt.Showcase.uiButtonOverride = true;
   }

   // pzopt: the menu's own files in Zomboid/Lua (pzopt.LuaFiles, a fixed list of names; 42.23's getFileReader / getFileWriter are for mods
   // only, and the menu's Lua is the same on every build)
   public String getPzoptLuaFile(String name) {
      return pzopt.LuaFiles.read(name);
   }

   public boolean setPzoptLuaFile(String name, String text) {
      return pzopt.LuaFiles.write(name, text);
   }

   /** The value in force since boot ("" for an unknown key). */
   public String getPzoptOption(String key) {
      String v = pzopt.Config.value(key);
      return v == null ? "" : v;
   }

   public String getPzoptOptionDefault(String key) {
      String v = pzopt.Config.defaultValue(key);
      return v == null ? "" : v;
   }

   /** The value saved from the tab ("" when the default is in force). */
   public String getPzoptOptionSaved(String key) {
      String v = pzopt.UserOptions.get(key);
      return v == null ? "" : v;
   }

   /** "" or what overrides the tab for this key: "pzopt.properties" or "-Dpzopt.<key>". */
   public String getPzoptOptionPinnedBy(String key) {
      String v = pzopt.Config.pinnedBy(key);
      return v == null ? "" : v;
   }

   // pzopt: mod compatibility (2026-10-01). Where a Lua function was loaded from: "game", "pzopt", "mod:<id>", "java" or
   // "other" (pzopt.LuaOrigin; pzopt_ui_fast.lua replaces only the game's own functions).
   public String getPzoptLuaOrigin(Object fn) {
      return pzopt.LuaOrigin.ofFunction(fn);
   }

   /** "" or why mod compatibility switched this key off ("<mod> patches <Class.method>", pzopt.ModCompat). */
   public String getPzoptModCompatReason(String key) {
      String v = pzopt.ModCompat.reason(key);
      return v == null ? "" : v;
   }

   /** One line per Java mod that patches a class we ship ("" when none), for the Optimizations tab. */
   public String getPzoptModCompatSummary() {
      return pzopt.ModCompat.summary();
   }

   // pzopt: the main menu's "PZ Optimization mod compatibility check" (media/lua/client/pzopt/pzopt_mainscreen_compat.lua):
   // the launch's scan per jar file, tab-separated lines (pzopt.ModCompat.details).
   public String getPzoptModCompatDetails() {
      return pzopt.ModCompat.details();
   }

   // pzopt: the screen's "Mods' per-frame Lua" list (luaTickModsEveryFrame / luaTickModsCapped): one tab-separated line per
   // mod with OnTick / OnPlayerUpdate / OnTickEvenPaused handlers (pzopt.LuaTick.modsReport)
   public String getPzoptLuaTickMods() {
      return pzopt.LuaTick.modsReport();
   }

   /** "" removes the key (default on the next launch). */
   public void setPzoptOption(String key, String value) {
      if (pzopt.Config.knows(key)) {
         pzopt.UserOptions.set(key, value);
      }
   }

   // pzopt: the tabs' "Export settings" / "Import settings..." buttons: the export text with its header, written beside
   // options.ini (Zomboid/pzopt/settings-export.ini; the path, or "" when the write failed) and read back for the import.
   public String getPzoptSettingsExportText(String body) {
      return pzopt.UserOptions.exportText(body);
   }

   public String pzoptSettingsExportWrite(String text) {
      return pzopt.UserOptions.exportWrite(text);
   }

   public String getPzoptSettingsExportFile() {
      return pzopt.UserOptions.exportRead();
   }

   // pzopt: the tab's stock-vs-optimized preview clips (animated GIFs under media/ui/pzopt/compare/), decoded and
   // held as textures by pzopt.GifTextures. The Lua draws the frame returned for its clock and frees the clips
   // when the options screen closes.
   /** The frame of the GIF at {@code path} (media-relative) for {@code nowMs}, or null while it loads / if missing. */
   public Texture getPzoptGifFrame(String path, double nowMs) {
      return pzopt.GifTextures.frame(path, (long) nowMs);
   }

   /** "loading", "ready", "missing" or "error". */
   public String getPzoptGifState(String path) {
      return pzopt.GifTextures.state(path);
   }

   public int getPzoptGifWidth(String path) {
      return pzopt.GifTextures.width(path);
   }

   public int getPzoptGifHeight(String path) {
      return pzopt.GifTextures.height(path);
   }

   public void releasePzoptGifs() {
      pzopt.GifTextures.releaseAll();
   }

   // pzopt: the built-in benchmark (media/lua/client/pzopt/pzopt_benchmark.lua): one string command in, tab-separated
   // lines out (pzopt.Benchmark.call: scenarios, menu, start, report, history, open, share, hud, abort, ...).
   public String pzoptBenchmark(String cmd, String arg) {
      return pzopt.Benchmark.call(cmd, arg == null ? "" : arg);
   }

   // pzopt: the main menu's "PZ Optimization update" item (media/lua/client/pzopt/pzopt_mainscreen_update.lua)
   // polls pzopt.Updater through these: one release check per boot, then the download + install on a
   // daemon thread; state names in Updater.State. The game restarts to load the new classes.
   public void pzoptUpdateCheck() {
      pzopt.Updater.check();
   }

   /** "idle", "checking", "up-to-date", "available", "downloading", "installing", "installed" or "error". */
   public String getPzoptUpdateState() {
      return pzopt.Updater.state();
   }

   public String getPzoptUpdateTag() {
      return pzopt.Updater.tag();
   }

   public String getPzoptUpdateNotes() {
      return pzopt.Updater.notes();
   }

   public String getPzoptUpdatePublished() {
      return pzopt.Updater.published();
   }

   public String getPzoptUpdatePageUrl() {
      return pzopt.Updater.pageUrl();
   }

   // pzopt: "workshop" (the Steam Workshop copy on disk, no download), "github" or "" (issue #16)
   public String getPzoptUpdateSource() {
      return pzopt.Updater.source();
   }

   public String getPzoptUpdateInstalledCommit() {
      return pzopt.Updater.installedCommit();
   }

   public String getPzoptUpdateMessage() {
      return pzopt.Updater.message();
   }

   public int getPzoptUpdateProgress() {
      return pzopt.Updater.progress();
   }

   public boolean canPzoptUpdateInstall() {
      return pzopt.Updater.canInstall();
   }

   public boolean pzoptUpdateInstall() {
      return pzopt.Updater.install();
   }

   // pzopt: the devUpdateDrive rig's mode for the menu Lua: "", "drive" or "restarted:<ms since the press>"
   public String getPzoptUpdateDrive() {
      return pzopt.Updater.drive();
   }

   // pzopt: "Restart game" after an update: a helper relaunches the game once this process ends (pzopt.Restart)
   public boolean pzoptRestartGame() {
      return pzopt.Restart.relaunch();
   }

   // pzopt: the Optimizations tab's "Uninstall PZ Optimization" button (pzopt.Uninstall): "" when it can run, else why not;
   // the press starts the helper that deletes the files once the game has quit, then the Lua quits it
   public String getPzoptUninstallUnavailable() {
      return pzopt.Uninstall.unavailableReason();
   }

   public boolean pzoptUninstall() {
      return pzopt.Uninstall.start();
   }

   public String getPzoptUninstallMessage() {
      return pzopt.Uninstall.message();
   }

   // pzopt: the Enhancements tab's "Install DLSS files" button polls pzopt.UpscalerDeps through these: one check
   // of what this machine needs, then the download into natives/ on a daemon thread; states in UpscalerDeps.State.
   public void pzoptUpscalerDepsCheck() {
      pzopt.UpscalerDeps.check();
   }

   /** "idle", "checking", "unsupported", "missing", "installed", "downloading", "installing", "done" or "error". */
   public String getPzoptUpscalerDepsState() {
      return pzopt.UpscalerDeps.state();
   }

   public String getPzoptUpscalerDepsMessage() {
      return pzopt.UpscalerDeps.message();
   }

   public int getPzoptUpscalerDepsProgress() {
      return pzopt.UpscalerDeps.progress();
   }

   public boolean pzoptUpscalerDepsInstall() {
      return pzopt.UpscalerDeps.install();
   }

   // pzopt: the "Performance overlay" item of the main and pause menus (media/lua/client/pzopt/pzopt_mainscreen_overlay.lua),
   // the same toggle as the key binding; with overlaySampling off the toggle shows the restart notice instead.
   public void togglePzoptOverlay() {
      pzopt.Overlay.toggle();
   }

   public boolean isPzoptOverlayVisible() {
      return pzopt.Overlay.isVisible();
   }

   public boolean isPzoptOverlaySampling() {
      return pzopt.Overlay.isSampling();
   }

   // pzopt: the overlay's recorder (pzopt.OverlayRecorder), the menu's "Record frame times" row: start (after a countdown of at
   // least delay seconds, the time to close the menu) or end a recording
   public void togglePzoptRecording(int delay) { // pzopt: overlayRecord
      pzopt.Overlay.toggleRecording(delay); // pzopt: overlayRecord
   } // pzopt: overlayRecord

   public boolean isPzoptRecording() { // pzopt: overlayRecord
      return pzopt.Overlay.isRecording(); // pzopt: overlayRecord
   } // pzopt: overlayRecord

   // pzopt: English text for a UI_ translation key the game's UI.json lacks (pzopt_keybinding.lua: the overlay binding's
   // row in Options > Key Bindings showed its raw key). Translator only reads fixed files from the game dir and enabled
   // mods; every loadFiles() that clears the map is followed by a Lua reload, which puts the text back. A translation
   // a mod or language pack ships wins.
   public void pzoptDefaultUiText(String key, String text) {
      if (key != null && key.startsWith("UI_") && text != null) {
         Translator.BY_NAME.get("UI").putIfAbsent(key, text);
      }
   }

   public void setLightingQuality(int lighting) {
   }

   public int getLightingQuality() {
      return 0;
   }

   public void setWaterQuality(int water) {
      waterQuality = water;
      IsoWater.getInstance().applyWaterQuality();
   }

   public int getWaterQuality() {
      return waterQuality;
   }

   public void setPuddlesQuality(int puddles) {
      puddlesQuality = puddles;
      if (puddles > 2 || puddles < 0) {
         puddlesQuality = 0;
      }

      IsoPuddles.getInstance().applyPuddlesQuality();
   }

   public int getPuddlesQuality() {
      return puddlesQuality;
   }

   public void setNewRoofHiding(boolean enabled) {
      newRoofHiding = enabled;
   }

   public boolean getNewRoofHiding() {
      return newRoofHiding;
   }

   public void setLightingFPS(int fps) {
      fps = Math.max(1, Math.min(120, fps));
      lightingFps = fps;
      System.out.println("LightingFPS set to " + lightingFps);
   }

   public int getLightingFPS() {
      return lightingFps;
   }

   public int getUIRenderFPS() {
      return UIManager.useUiFbo ? Core.getInstance().getOptionUIRenderFPS() : lockFps;
   }

   public int getFogQuality() {
      return fogQuality;
   }

   public void setFogQuality(int fogQuality) {
      PerformanceSettings.fogQuality = PZMath.clamp(fogQuality, 0, 2);
   }

   public int getViewConeOpacity() {
      return viewConeOpacity;
   }

   public void setViewConeOpacity(int viewConeOpacity) {
      PerformanceSettings.viewConeOpacity = PZMath.clamp(viewConeOpacity, 0, 5);
   }
}
