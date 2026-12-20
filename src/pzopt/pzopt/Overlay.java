package pzopt;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Arrays;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GLCapabilities;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.Styles.TransparentStyle;
import zombie.core.Styles.UIFBOStyle;
import zombie.core.opengl.RenderThread;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.core.textures.TextureID;
import zombie.core.textures.IGLFramebufferObject;
import zombie.input.GameKeyboard;
import zombie.input.JoypadManager;
import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * In-game performance overlay and frame log, so a measurement reads the same on every platform
 * without MangoHud or RivaTuner. The stock game only has the debug {@code FPSGraph} ("Display
 * FPS" key, in-game only): bars of frames per second, no frame-time tail, no utilization, no log.
 *
 * Three hooks, all in {@code RenderThread.lockStepRenderStep}: {@link #gpuBegin()} /
 * {@link #gpuEnd()} wrap {@code SpriteRenderer.postRender()} with a {@code GL_TIME_ELAPSED} query
 * (the frame's GPU work; the swap is outside it), and {@link #onSwap()} after {@code Display.update}
 * records the presented frame time, the instant MangoHud logs. {@link #draw()} runs on the game
 * thread from {@code Display.imguiEndFrame()}, which {@code Core.EndFrameUI} calls after the UI
 * composite and right before it hands the frame to the render thread, so the overlay sits on
 * top of the menus, the loading screen and the world alike. (After {@code states.render()} in
 * {@code GameWindow.renderInternal} is too late: the hand-off has happened.)
 *
 * What it shows, over a sliding window of {@link #WINDOW_NS}: fps (coloured against the cap, see
 * {@link #fpsColor}) and mean frame time, p99 / p99.9 / max, 1 %-low fps, frame-to-frame jitter, spikes (frames above twice the median), and the
 * utilization the objective asks for: GPU busy share (timer queries), the game thread's and the
 * render thread's CPU share of one core, the process's share of all cores and the whole machine's
 * (JMX), plus the heap, and the power draw with the energy per frame ({@link Power}, {@code overlayPower}). A verdict line names what is saturated when the frame rate is under the
 * cap; "below cap, nothing saturated" is itself the finding. A bar graph of the last frames sits
 * underneath with the cap's budget marked.
 *
 * The GPU number is the GPU-timeline span of the frame's draw commands. Those are submitted in
 * one burst by the render thread, so the span is the GPU's busy time unless the render thread
 * itself is the bottleneck, in which case it tracks the render thread's CPU share (shown next
 * to it) instead. Reading it against that column tells the two apart.
 *
 * Config: {@code overlaySampling=true} (Profiler tab, off by default) turns the measurement on
 * at all; without it the toggle key shows a notice pointing at the tick box and the restart.
 * {@code overlay=true} shows it from boot (and implies sampling); the key bound to "Toggle performance overlay"
 * (Options > Key Bindings, default F9; {@code overlayKey=<lwjgl code>} is the fallback when the
 * binding is missing), or L3 + R3 on a controller (both stick buttons, pressed together), toggles it any time. {@code overlayLog=true}, or any harness run, writes
 * {@code Zomboid/pzopt-overlay.out}: one CSV row per presented frame in MangoHud's column names
 * (fps, frametime in ms, cpu_load, gpu_load, plus game_load, render_load, gpu_ms, elapsed in ns,
 * epoch_ms), which harness/analyze.py reads like a MangoHud log. {@code overlayFont} is the
 * text size ({@code auto}: by the screen's height, see {@link #faceScale}); {@code overlayCorner} one of tl, tr, bl, br.
 *
 * The panels and their design are {@link ProfPanel}'s (2026-12-20, the profiler of MHW_Optimization: docs/media-style.md),
 * written in {@link ProfFont}; what each mod's Lua costs is {@link ModLuaLive}'s. This class measures, fills
 * {@link ProfPanel.Data} and draws the list.
 *
 * Cost: one nanoTime and a ring write per frame on the render thread, two GL query calls per
 * frame, a stats pass and a layout every {@link #refreshNs} on the game thread (sorting at most a few
 * thousand floats; every string, width and cut of the panel is made there, not per frame), and a daemon
 * thread that samples the CPU / GPU utilization every {@link #UTIL_NS} (the JMX load calls are slow on
 * Windows and must never run on the game thread). While visible, the panel itself: with
 * {@code overlayTexture} (default) it is drawn into a texture at each layout and costs one quad plus the
 * frame-graph bars per frame; without it every glyph, bar and flame box is a sprite every frame (thousands
 * with every element on), which cost 12 % of the frame rate on a game-thread-bound laptop (2026-09-23).
 */
public final class Overlay {
   /**
    * The overlay is a measuring tool, not an optimization: it only needs the build to match, and it works with the
    * master switch off ({@code enabled=false}) so the stock game can be profiled the same way. The Optimizations tab
    * has no say over it; its settings are the Profiler tab's alone.
    */
   private static final boolean ACTIVE = Overrides.buildMatches();
   /**
    * Whether the overlay measures anything: the presented-frame ring, the GL timer queries and the
    * utilization sampler thread. Off unless {@code overlaySampling=true} (the Profiler tab),
    * something that needs the numbers ({@code overlay}, {@code overlayLog}) or a harness run; with
    * it off the toggle key only shows {@link #NOTICE}. Like every setting of the Profiler tab it follows
    * the tab while the game runs ({@link #reconfigure}); the fields below are set by {@link #configure}.
    */
   private static volatile boolean sampling;
   private static volatile boolean logFrames;
   private static final long NOTICE_NS = 8_000_000_000L;
   private static final String[] NOTICE = {
      "Performance overlay: sampling is off.",
      "Tick \"Sample frame times and utilization\" under Options > PZ Optimization > Tools > Performance overlay,",
      "apply, then toggle the overlay again (no restart needed)."
   };
   /** The same with the Tools master switch off (profilerEnabled=false, 2026-09-28). */
   private static final String[] NOTICE_MASTER = {
      "Performance overlay: the profiler is switched off.",
      "Tick \"Profiler enabled (master switch)\" on the home page of Options > PZ Optimization,",
      "apply, then toggle the overlay again (no restart needed)."
   };

   private static String[] notice() {
      return Config.PROFILER_ENABLED ? NOTICE : NOTICE_MASTER;
   }
   private static long noticeUntilNs;
   private static final long WINDOW_NS = 5_000_000_000L;
   private static long refreshNs;
   /** Frame-graph redraws into the panel texture, from {@code overlayGraphHz}; 0 = the bars are drawn live every frame. */
   private static long graphNs;
   private static final long UTIL_NS = 500_000_000L;
   private static final int RING = 8192;
   /** Frames in the frame-time graph (2 px each), from {@code overlayGraph}; 0 = no graph. */
   private static int graphFrames;
   private static final int QUERIES = 8;
   private static final String BIND = "Toggle performance overlay";

   // --- ring of presented frames, written by the render thread, read by the game thread ---
   private static final float[] frameMs = new float[RING];
   private static final long[] frameEndNs = new long[RING];
   private static final float[] gpuMs = new float[RING];
   // the built-in benchmark's extra columns (BenchRecorder): render-thread time from the frame's acquire to the swap's
   // return, and the game thread's last completed step, per presented frame
   private static final boolean BENCH = BenchPlan.active();
   private static final float[] renderMs = new float[RING];
   private static final float[] stepMs = new float[RING];
   private static final float[] presentMs = new float[RING];
   private static long renderStartNs;
   static volatile long swapCallNs;
   private static volatile int head; // frames recorded so far; slot = (head - 1) & (RING - 1) is the newest
   private static long lastSwapNs;
   private static volatile long renderThreadId = -1L;

   // --- GPU timer queries (render thread only) ---
   private static int gpuState; // 0 untried, 1 running, -1 unavailable
   private static final int[] queryIds = new int[QUERIES];
   private static QueryBuf queryBuf; // pacingQueryBuffer (tail2)
   private static final long[] queryFrame = new long[QUERIES]; // head value the query belongs to, -1 free
   private static int queryNext;
   private static int activeQuery = -1;
   private static float pendingGpuMs; // the most recent completed query, attributed to the next frame's slot

   // --- utilization, sampled by a daemon thread every UTIL_NS, never on the game thread ---
   // On Windows the JDK serves OperatingSystemMXBean.getProcessCpuLoad() / getCpuLoad() through PDH:
   // every call re-enumerates the "Process" performance object (every process on the machine) and
   // collects the counter query once per 500 ms. Cheap on Linux (/proc), 5-50 ms on an older
   // Windows PC, and it ran here on the game thread even with the overlay hidden: the reported
   // "micro stutter every half second". The sampler thread also reads the thread CPU times.
   private static volatile float gameLoad, renderLoad, processLoad, systemLoad;
   private static volatile float gpuLoad; // last-second GPU busy share, 0..100
   private static volatile long gameThreadId = -1L;
   private static Thread utilThread;
   private static final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
   private static final com.sun.management.OperatingSystemMXBean os = osBean();

   // --- display ---
   private static final int WHITE = ProfPanel.WHITE, GREEN = 0x73FF73FF, AMBER = 0xFFCC4DFF, RED = 0xFF7373FF, BLUE = 0x73B3FFFF;
   /**
    * The four tints of the fps number and, green / yellow / red, of the verdict line ({@code overlayFpsColor}, off by default:
    * the panel is monochrome); names or RRGGBB hex, see {@link #color}.
    */
   private static int tierBlue, tierGreen, tierYellow, tierRed;
   private static volatile boolean visible;
   private static boolean drawFailed;
   private static long lastStatsNs;
   /** What the panel shows, filled at each refresh, and the panel laid out from it ({@link ProfPanel}). */
   private static final ProfPanel.Data data = new ProfPanel.Data();
   private static final ProfPanel panel = new ProfPanel();
   private static volatile int profileSubs; // sub-phases shown per phase; -1 = no tree (read by the sampler thread too)
   private static final int PROFILE_HOT = 2;  // hot methods hinted per sub-phase
   private static int statsShown; // 0 off, 1 fps, 2 tails, 3 full
   /** The last {@code overlay} ("show from boot") value seen: ticking or unticking it in the tab shows / hides the overlay at once. */
   private static boolean shownFromBoot;

   static {
      configure();
      visible = sampling && Config.OVERLAY;
      shownFromBoot = Config.OVERLAY;
   }

   /** Derives the overlay's settings from the Profiler tab's keys (Config's live keys). */
   private static void configure() {
      sampling = ACTIVE && (Config.OVERLAY_SAMPLING || Config.OVERLAY || Config.OVERLAY_LOG || Harness.REQUESTED);
      logFrames = sampling && (Config.OVERLAY_LOG || Harness.REQUESTED);
      refreshNs = Math.max(50, Math.min(2000, Config.OVERLAY_REFRESH_MS)) * 1_000_000L;
      graphNs = Config.OVERLAY_GRAPH_HZ <= 0 ? 0L : 1_000_000_000L / Math.min(1000, Config.OVERLAY_GRAPH_HZ);
      graphFrames = graphBars();
      tierBlue = color(Config.OVERLAY_FPS_COLOR_BLUE, BLUE);
      tierGreen = color(Config.OVERLAY_FPS_COLOR_GREEN, GREEN);
      tierYellow = color(Config.OVERLAY_FPS_COLOR_YELLOW, AMBER);
      tierRed = color(Config.OVERLAY_FPS_COLOR_RED, RED);
      profileSubs = treeSubs();
      statsShown = statsLines();
      useTexture = Config.OVERLAY_TEXTURE;
   }

   /**
    * A Profiler-tab key changed (UserOptions.set, game thread, after Config.reloadLive): the new values apply from
    * the next frame. Turning sampling on starts the samplers at the next draw; "show from boot" shows / hides the
    * overlay now; the panel is laid out again in the new font, corner and elements, with fresh stats.
    */
   static void reconfigure() {
      boolean wasLogging = logFrames;
      configure();
      if (Config.OVERLAY != shownFromBoot) {
         shownFromBoot = Config.OVERLAY;
         visible = Config.OVERLAY;
      }
      if (!sampling) {
         visible = false;
      }
      if (wasLogging && !logFrames) {
         flushLog();
      }
      faceCell = 0; // overlayFont
      drawFailed = false;
      textureFailed = false;
      laidOut = false;
      panel.reset();
      lastStatsNs = 0L;
      noticeUntilNs = 0L;
      if (sampling && gameThreadId >= 0) {
         GameThreadProfile.start(gameThreadId); // the tree / flame graph / verdict may have been switched on
      }
      Log.info("overlay: Profiler settings applied (sampling " + sampling + ", visible " + visible + ", log " + logFrames + ")");
   }

   private static int graphBars() {
      String v = Config.OVERLAY_GRAPH.trim().toLowerCase(java.util.Locale.ROOT);
      if (v.equals("off")) {
         return 0;
      }
      try {
         return Math.max(60, Math.min(RING - 64, Integer.parseInt(v)));
      } catch (NumberFormatException e) {
         return 240;
      }
   }

   private static int number(String v, int off, int other) {
      v = v.trim();
      try {
         return v.equalsIgnoreCase("off") ? off : Integer.parseInt(v);
      } catch (NumberFormatException e) {
         return other;
      }
   }

   private static int treeSubs() {
      String v = Config.OVERLAY_TREE.trim().toLowerCase(java.util.Locale.ROOT);
      if (v.equals("off")) {
         return -1;
      }
      try {
         return Math.max(0, Math.min(20, Integer.parseInt(v)));
      } catch (NumberFormatException e) {
         return 5;
      }
   }

   private static int statsLines() {
      switch (Config.OVERLAY_STATS.trim().toLowerCase(java.util.Locale.ROOT)) {
         case "off": return 0;
         case "fps": return 1;
         case "tails": return 2;
         default: return 3;
      }
   }
   // --- log ---
   private static BufferedWriter log;
   private static boolean logFailed;
   private static long logStartNs, logStartEpochMs, lastLogFlushNs;
   private static final StringBuilder logLine = new StringBuilder(160);

   private Overlay() {
   }

   private static com.sun.management.OperatingSystemMXBean osBean() {
      try {
         java.lang.management.OperatingSystemMXBean b = ManagementFactory.getOperatingSystemMXBean();
         return b instanceof com.sun.management.OperatingSystemMXBean ? (com.sun.management.OperatingSystemMXBean)b : null;
      } catch (Throwable t) {
         return null;
      }
   }

   // ------------------------------------------------------------------ render thread hooks

   /** Before {@code SpriteRenderer.postRender()}: start the frame's GL_TIME_ELAPSED query. */
   public static void gpuBegin() {
      if (BENCH) {
         renderStartNs = System.nanoTime();
      }
      if (BENCH || OverlayRecorder.active()) {
         BenchSystem.captureGl(); // once: the system line of a recording, a benchmark's setup
      }
      if (!sampling || gpuState < 0) {
         return;
      }
      try {
         if (gpuState == 0) {
            GLCapabilities caps = GL.getCapabilities();
            if (!caps.OpenGL33 && !caps.GL_ARB_timer_query || !CoreGl.timerQueries()) {
               gpuState = -1;
               Log.info("overlay: no GL timer queries, GPU load unavailable");
               return;
            }
            GL15.glGenQueries(queryIds);
            Arrays.fill(queryFrame, -1L);
            queryBuf = QueryBuf.create(QUERIES, "overlay"); // pacingQueryBuffer (tail2)
            gpuState = 1;
         }
         collectQueries();
         int q = queryNext;
         if (queryFrame[q] != -1L) {
            return; // every query object is still in flight; skip this frame
         }
         GL15.glBeginQuery(GL33.GL_TIME_ELAPSED, queryIds[q]);
         activeQuery = q;
      } catch (Throwable t) {
         gpuState = -1;
         Log.warn("overlay: GPU timer queries disabled: " + t);
      }
   }

   /** After {@code SpriteRenderer.postRender()}, before the swap. */
   public static void gpuEnd() {
      if (activeQuery < 0) {
         return;
      }
      try {
         GL15.glEndQuery(GL33.GL_TIME_ELAPSED);
         if (queryBuf != null) { // pacingQueryBuffer (tail2): the result lands in mapped memory, no per-frame polling
            queryBuf.request(activeQuery, queryIds[activeQuery]);
         }
         queryFrame[activeQuery] = head;
         queryNext = (activeQuery + 1) % QUERIES;
      } catch (Throwable t) {
         gpuState = -1;
         Log.warn("overlay: GPU timer queries disabled: " + t);
      }
      activeQuery = -1;
   }

   /** Reads every finished query, attributing its GPU time to the frame slot it was issued for. */
   private static void collectQueries() {
      for (int i = 0; i < QUERIES; i++) {
         long f = queryFrame[i];
         if (f == -1L) {
            continue;
         }
         long ns;
         if (queryBuf != null) { // pacingQueryBuffer (tail2): read from client memory
            ns = queryBuf.get(i);
            if (ns == -1L) {
               continue;
            }
         } else {
            if (GL15.glGetQueryObjecti(queryIds[i], GL15.GL_QUERY_RESULT_AVAILABLE) == 0) {
               continue;
            }
            ns = GL33.glGetQueryObjecti64(queryIds[i], GL15.GL_QUERY_RESULT);
         }
         queryFrame[i] = -1L;
         if (f < head) { // slot already written by onSwap: fill it in (still within the ring)
            gpuMs[(int)(f & (RING - 1))] = ns / 1e6f;
         } else {
            pendingGpuMs = ns / 1e6f;
         }
      }
   }

   /** After {@code Display.update(true)}: one presented frame. */
   public static void onSwap() {
      if (!sampling) {
         lastSwapNs = 0L; // sampling switched on later: the gap is not a frame
         return;
      }
      long now = System.nanoTime();
      if (renderThreadId < 0) {
         renderThreadId = Thread.currentThread().threadId();
      }
      if (lastSwapNs != 0L) {
         float ms = (now - lastSwapNs) / 1e6f;
         int h = head;
         int slot = h & (RING - 1);
         frameMs[slot] = ms;
         frameEndNs[slot] = now;
         gpuMs[slot] = pendingGpuMs;
         if (BENCH) {
            long sw = swapCallNs >= renderStartNs ? swapCallNs : now;
            renderMs[slot] = renderStartNs != 0L ? (sw - renderStartNs) / 1e6f : 0f;
            presentMs[slot] = (now - sw) / 1e6f;
            // the game thread's own work: its step minus the wait at the frame hand-off (render thread / GPU / v-sync)
            stepMs[slot] = Math.max(0L, FrameCap.lastStepNs - LowLatency.handoffWaitNs) / 1e6f;
         }
         pendingGpuMs = 0f;
         head = h + 1;
         if (h >= LOG_LAG && (logFrames || OverlayRecorder.active())) {
            logFrame(h - LOG_LAG); // the query for that frame has resolved by now (at most QUERIES in flight)
         }
      }
      lastSwapNs = now;
   }

   /** Rows are written {@link #LOG_LAG} frames late so gpu_ms is the frame's own timer-query result. */
   private static final int LOG_LAG = QUERIES;

   private static void logFrame(int frame) {
      int slot = frame & (RING - 1);
      long end = frameEndNs[slot];
      float ms = frameMs[slot];
      OverlayRecorder.onFrame(ms, gpuMs[slot], end, systemLoad, gpuLoad, gameLoad, renderLoad);
      if (logFailed || !logFrames) {
         return;
      }
      if (BENCH) {
         BenchRecorder.onFrame(ms, gpuMs[slot], renderMs[slot], stepMs[slot], presentMs[slot], end);
      }
      try {
         if (log == null) {
            String dir = ZomboidFileSystem.instance.getCacheDir();
            if (dir == null) {
               return;
            }
            log = new BufferedWriter(new FileWriter(new File(dir, "pzopt-overlay.out"), false), 1 << 16);
            logStartNs = end;
            logStartEpochMs = System.currentTimeMillis() - (System.nanoTime() - end) / 1_000_000L;
            log.write("fps,frametime,gpu_ms,cpu_load,gpu_load,game_load,render_load,elapsed,epoch_ms\n");
            Log.info("overlay: logging presented frames to " + new File(dir, "pzopt-overlay.out"));
         }
         long elapsed = end - logStartNs;
         StringBuilder b = logLine;
         b.setLength(0);
         b.append(String.format(java.util.Locale.ROOT, "%.1f,%.4f,%.3f,%.1f,%.1f,%.1f,%.1f,", 1000f / ms, ms, gpuMs[slot], systemLoad, gpuLoad, gameLoad, renderLoad));
         b.append(elapsed).append(',').append(logStartEpochMs + elapsed / 1_000_000L).append('\n');
         log.write(b.toString());
         long now = end;
         if (now - lastLogFlushNs > 1_000_000_000L) {
            log.flush();
            lastLogFlushNs = now;
         }
      } catch (IOException | RuntimeException e) {
         logFailed = true;
         Log.warn("overlay: log stopped: " + e);
      }
   }

   /** The latest utilization the sampler thread measured: process, machine, game thread, render thread, GPU busy (%). */
   static float[] loads() {
      return new float[] {processLoad, systemLoad, gameLoad, renderLoad, gpuLoad};
   }

   /** Flush the frame log (called at quit from the harness; safe to call any time). */
   public static void flushLog() {
      BufferedWriter w = log;
      if (w != null) {
         try {
            w.flush();
         } catch (IOException ignored) {
         }
      }
   }

   // ------------------------------------------------------------------ game thread

   public static boolean isVisible() {
      return visible;
   }

   public static void setVisible(boolean on) {
      visible = on;
   }

   /** Whether the overlay measures (and so can be shown) now; without it a toggle only shows {@link #NOTICE}. */
   public static boolean isSampling() {
      return sampling;
   }

   /**
    * The toggle key, the L3 + R3 chord or the PZ Optimization screen's Profiler > Performance overlay row (game thread):
    * show / hide; while the measuring is off it is switched on first (or the notice says why it cannot be).
    */
   public static void toggle() {
      if (!ACTIVE) {
         return;
      }
      if (sampling) {
         visible = !visible;
         panel.reset();
         Log.info("overlay: " + (visible ? "shown" : "hidden"));
         return;
      }
      // the measuring is off (overlaySampling or the Profiler master switch): switch it on, saved like the Profiler tab
      // does (UserOptions: both keys apply at once, Config.reloadLive + reconfigure), then show the overlay (2026-10-18;
      // the key, the L3 + R3 chord and the PZ Optimization screen's toggle all come here)
      String turned = enableMeasuring();
      if (sampling) {
         visible = true;
         panel.reset();
         Log.info("overlay: measuring switched on (" + turned + ") and shown");
      } else {
         noticeUntilNs = System.nanoTime() + NOTICE_NS;
         String[] notice = notice();
         Log.info("overlay: sampling is off (" + (Config.PROFILER_ENABLED ? "overlaySampling" : "profilerEnabled") + "=false"
               + (turned.isEmpty() ? "" : ", tried " + turned) + "); " + notice[1] + " " + notice[2]);
      }
   }

   /** Saves profilerEnabled / overlaySampling on (unless a pin decides them); returns the keys it changed. */
   static String enableMeasuring() {
      StringBuilder changed = new StringBuilder();
      for (String key : new String[] { "profilerEnabled", "overlaySampling" }) {
         if ("true".equals(Config.value(key)) || Config.pinnedBy(key) != null) {
            continue;
         }
         UserOptions.set(key, "true".equals(Config.defaultValue(key)) ? "" : "true");
         changed.append(changed.length() == 0 ? "" : ", ").append(key);
      }
      return changed.toString();
   }

   /** Whether the frame log is being written (harness runs, {@code overlayLog}): the game-thread profile samples for it too. */
   static boolean logging() {
      return logFrames;
   }

   /** From {@code Display.imguiEndFrame()} every game-thread frame: toggle key, stats refresh, draw. */
   public static void draw() {
      if (!ACTIVE) {
         return;
      }
      long now = System.nanoTime();
      if (toggled()) {
         if (OverlayRecorder.card(now) != null) {
            OverlayRecorder.dismiss(); // the key puts the result away first
         } else {
            toggle();
         }
      }
      if (recordPressed()) {
         OverlayRecorder.toggle(Math.max(0, Config.OVERLAY_RECORD_DELAY));
      }
      boolean world = inGame();
      OverlayRecorder.gameFrame(now, world);
      if (!sampling) {
         ModLuaLive.want(false);
         if (noticeUntilNs > now && !drawFailed) {
            try {
               renderNotice();
            } catch (Throwable t) {
               drawFailed = true;
               Log.warn("overlay: draw failed, overlay off: " + t);
            }
         }
         return;
      }
      if (gameThreadId < 0) {
         gameThreadId = Thread.currentThread().threadId();
         startUtilSampler();
         GameThreadProfile.start(gameThreadId); // what the game thread does, for the verdict and the log
         Log.info("overlay: panel " + (useTexture ? "texture" : "sprites") + ", refresh " + refreshNs / 1_000_000L + " ms, graph "
               + (graphNs == 0 ? "every frame" : 1_000_000_000L / graphNs + " Hz") + ", profile view on the sampler thread");
      }
      boolean shown = visible && !drawFailed;
      ModLuaLive.want(shown && modLua());
      ModLuaLive.frame(now);
      if (!shown) {
         laidOut = false;
         drawRecorder(now, false);
         return;
      }
      try {
         Core core = Core.getInstance();
         int sw = core.getScreenWidth(), sh = core.getScreenHeight();
         if (!face(sh)) {
            return; // rasterised on its own thread, a few frames
         }
         boolean relayout = !laidOut || sw != laidOutW || sh != laidOutH;
         if (now - lastStatsNs >= refreshNs) {
            lastStatsNs = now;
            refreshStats(now);
            relayout = true;
         }
         if (relayout) {
            laidOutW = sw;
            laidOutH = sh;
            laidOut = true;
            if (!panel.layout(data, sw, sh)) {
               textureValid = false;
               return;
            }
            textureValid = useTexture && !textureFailed && renderToTexture(sh);
            lastGraphNs = now;
         } else if (textureValid && graphNs > 0 && now - lastGraphNs >= graphNs) {
            lastGraphNs = now;
            renderGraphToTexture();
         }
         if (panel.count == 0) {
            drawRecorder(now, true);
            return;
         }
         if (textureValid) {
            emitTexture();
         } else {
            emit(panel.list, panel.count, 0, 0);
            emitBars(0, 0);
         }
         drawRecorder(now, true);
      } catch (Throwable t) {
         drawFailed = true; // a UI class missing: try again after a settings change rather than every frame
         Log.warn("overlay: draw failed, overlay off: " + t);
      }
   }

   // --- the recorder's badge and result card (OverlayRecorder): a few dozen sprites, laid out when they change ---
   private static final ProfPanel recorderPanel = new ProfPanel();
   private static String badgeShown;
   private static OverlayRecorder.Summary cardShown;
   private static int recorderW, recorderH, recorderAt;

   private static void drawRecorder(long now, boolean overlayShown) {
      if (drawFailed) {
         return;
      }
      try {
         OverlayRecorder.Summary card = OverlayRecorder.card(now);
         String badge = card == null ? OverlayRecorder.badge(now, overlayShown) : null;
         if (card == null && badge == null) {
            cardShown = null;
            badgeShown = null;
            return;
         }
         Core core = Core.getInstance();
         int sw = core.getScreenWidth(), sh = core.getScreenHeight();
         if (!face(sh)) {
            return;
         }
         int[] avoid = overlayShown && panel.count > 0 ? new int[] {panel.x, panel.y, panel.w, panel.h} : null;
         int at = avoid == null ? 0 : (avoid[0] * 31 + avoid[1]) * 31 + avoid[3];
         if (card != cardShown || !java.util.Objects.equals(badge, badgeShown) || sw != recorderW || sh != recorderH || at != recorderAt) {
            recorderAt = at;
            cardShown = card;
            badgeShown = badge;
            recorderW = sw;
            recorderH = sh;
            if (card != null) {
               recorderPanel.card(card, OverlayRecorder.previous(), "Zomboid/pzopt/recordings", recordKeyName(), sw, sh);
            } else {
               recorderPanel.count = 0;
               recorderPanel.badge(badge, sw, sh, avoid);
            }
         }
         emit(recorderPanel.list, recorderPanel.count, 0, 0);
      } catch (Throwable t) {
         drawFailed = true;
         Log.warn("overlay: recorder draw failed: " + t);
      }
   }

   private static final String RECORD_BIND = "Record frame times";

   /** The record key's edge: the binding (F8 by default), else {@code overlayRecordKey} when the binding is missing. */
   private static boolean recordPressed() {
      try {
         if (GameKeyboard.isKeyPressed(RECORD_BIND)) {
            return true;
         }
         Core core = Core.getInstance();
         if (core != null && core.getKeyBinding(RECORD_BIND).keyValue() == 0) {
            int k = Config.OVERLAY_RECORD_KEY;
            return k > 0 && k < 256 && GameKeyboard.isKeyPressed(k);
         }
      } catch (Throwable ignored) {
      }
      return false;
   }

   private static String recordKeyName() {
      try {
         int k = Core.getInstance().getKey(RECORD_BIND);
         String n = zombie.core.input.Input.getKeyName(k > 0 ? k : Config.OVERLAY_RECORD_KEY);
         return n == null || n.isEmpty() ? "The record key" : n;
      } catch (Throwable t) {
         return "The record key";
      }
   }

   /** The menu's row and the key binding: start or end a recording (game thread); the countdown at least {@code delay} s. */
   public static void toggleRecording(int delay) {
      if (ACTIVE) {
         OverlayRecorder.toggle(Math.max(delay, Config.OVERLAY_RECORD_DELAY));
      }
   }

   public static boolean isRecording() {
      return OverlayRecorder.active();
   }

   /** The notice that measuring is off (a recording cannot start). */
   static void showNotice() {
      noticeUntilNs = System.nanoTime() + NOTICE_NS;
   }


   /** Whether the mod Lua panel has something to measure: it is switched on and a save with mods is running. */
   private static boolean modLua() {
      return !Config.OVERLAY_FPS_ONLY && data.mods > 0 && data.modsEnabled && inGame;
   }

   private static boolean inGame; // at the last refresh

   /** The mods of the running game other than ours and the harness's. */
   static boolean otherMods() {
      try {
         for (String id : zombie.ZomboidFileSystem.instance.getModIDs()) {
            String k = id.toLowerCase(java.util.Locale.ROOT);
            if (!k.startsWith("pzopt") && !k.startsWith("pz_optimization")) {
               return true;
            }
         }
      } catch (Throwable t) {
         // no file system yet: no mods either
      }
      return false;
   }

   /** Whether some controller held both stick buttons last frame: the chord toggles once per press, not every frame. */
   private static boolean padChordWasDown;

   /** L3 + R3 held together on one enabled controller (the pad's own stick-button mapping, JoypadManager's poll of this frame). */
   private static boolean padChordDown() {
      for (JoypadManager.Joypad pad : JoypadManager.instance.joypadsController) {
         if (pad != null && !pad.isDisabled() && pad.isL3Pressed() && pad.isR3Pressed()) {
            return true;
         }
      }
      return false;
   }

   private static boolean toggled() {
      try {
         if (GameKeyboard.isKeyPressed(BIND)) {
            return true;
         }
         boolean chord = padChordDown();
         boolean chordPressed = chord && !padChordWasDown;
         padChordWasDown = chord;
         if (chordPressed) {
            return true;
         }
         Core core = Core.getInstance();
         if (core != null && core.getKeyBinding(BIND).keyValue() == 0) {
            int k = Config.OVERLAY_KEY; // binding not registered (Lua not installed): raw fallback key
            return k > 0 && k < 256 && GameKeyboard.isKeyPressed(k);
         }
      } catch (Throwable ignored) {
      }
      return false;
   }

   /** Starts the utilization sampler once the game thread is known (its id is what it samples). */
   private static synchronized void startUtilSampler() {
      if (utilThread != null) {
         return;
      }
      Thread t = new Thread(Overlay::utilLoop, "pzopt-overlay-util");
      t.setDaemon(true);
      t.setPriority(Thread.MIN_PRIORITY);
      t.start();
      utilThread = t;
   }

   /** The sampler thread: thread CPU shares, process / machine load, GPU busy share, every UTIL_NS. */
   private static void utilLoop() {
      long sampledNs = 0L, gameCpuNs = 0L, renderCpuNs = 0L;
      int round = 0;
      while (true) {
         try {
            Thread.sleep(UTIL_NS / 1_000_000L);
         } catch (InterruptedException e) {
            return;
         }
         if (!sampling) { // switched off in the Profiler tab: idle until it is on again
            sampledNs = 0L;
            gameCpuNs = 0L;
            renderCpuNs = 0L;
            continue;
         }
         long now = System.nanoTime();
         long dt = now - sampledNs;
         long g = 0L, r = 0L;
         try {
            if (!threads.isThreadCpuTimeEnabled()) {
               threads.setThreadCpuTimeEnabled(true);
            }
            long gid = gameThreadId;
            long rid = renderThreadId;
            g = gid >= 0 ? threads.getThreadCpuTime(gid) : 0L;
            r = rid >= 0 ? threads.getThreadCpuTime(rid) : 0L;
         } catch (Throwable ignored) {
         }
         if (sampledNs != 0L && dt > 0) {
            if (g > 0 && gameCpuNs > 0) {
               gameLoad = Math.min(100f, 100f * (g - gameCpuNs) / dt);
            }
            if (r > 0 && renderCpuNs > 0) {
               renderLoad = Math.min(100f, 100f * (r - renderCpuNs) / dt);
            }
         }
         gameCpuNs = g;
         renderCpuNs = r;
         sampledNs = now;
         // The PDH-backed calls: only while someone reads the numbers (the overlay or the frame log),
         // and off the game thread either way.
         if (os != null && (visible || logFrames || OverlayRecorder.active())) {
            try {
               double p = os.getProcessCpuLoad();
               double s = os.getCpuLoad();
               if (p >= 0) {
                  processLoad = (float)(p * 100);
               }
               if (s >= 0) {
                  systemLoad = (float)(s * 100);
               }
            } catch (Throwable ignored) {
            }
         }
         gpuLoad = gpuBusyShare(now);
         if (visible && Config.OVERLAY_THREADS && !Config.OVERLAY_FPS_ONLY) {
            if (round++ % 4 == 0) {
               sampleThreads(now);
            }
         } else {
            threadCpu = null;
            threadView = null;
         }
         // watts (pzopt.Power): for the power line while shown, and pzopt-power.out whenever the frame log is on
         if ((visible && Config.OVERLAY_POWER) || logFrames || OverlayRecorder.active()) {
            Power.sample(framesLastSecond(now), logFrames);
         }
      }
   }

   /** Every Java thread's CPU time at the last sample, and the busiest of them over the 2 s before it ({@code overlayThreads}). */
   private static java.util.HashMap<Long, Long> threadCpu;
   private static long threadCpuNs;
   private static volatile Object[] threadView; // String[] names, float[] shares of a core

   private static void sampleThreads(long now) {
      try {
         java.util.HashMap<Long, Long> cpu = new java.util.HashMap<>();
         java.util.ArrayList<long[]> busy = new java.util.ArrayList<>(); // id, CPU ns
         for (long id : threads.getAllThreadIds()) {
            long ns = threads.getThreadCpuTime(id);
            if (ns < 0L) {
               continue;
            }
            cpu.put(id, ns);
            Long before = threadCpu == null ? null : threadCpu.get(id);
            if (before != null && ns - before > (now - threadCpuNs) / 50L) {
               busy.add(new long[] {id, ns - before});
            }
         }
         if (threadCpu != null) {
            busy.sort((a, b) -> Long.compare(b[1], a[1]));
            int n = Math.min(8, busy.size()), k = 0;
            String[] names = new String[n];
            float[] loads = new float[n];
            for (int i = 0; i < n; i++) {
               java.lang.management.ThreadInfo info = threads.getThreadInfo(busy.get(i)[0]);
               if (info != null) {
                  names[k] = info.getThreadName();
                  loads[k++] = Math.min(100f, 100f * busy.get(i)[1] / Math.max(1L, now - threadCpuNs));
               }
            }
            threadView = new Object[] {Arrays.copyOf(names, k), Arrays.copyOf(loads, k)};
         }
         threadCpu = cpu;
         threadCpuNs = now;
      } catch (Throwable t) {
         threadView = null; // no CPU times on this JVM
      }
   }

   /** Frames presented in the last second (reads the ring the render thread writes). */
   private static int framesLastSecond(long now) {
      int h = head;
      int n = 0;
      for (int i = 1; i <= Math.min(h, RING - 64); i++) {
         if (now - frameEndNs[(h - i) & (RING - 1)] > 1_000_000_000L) {
            break;
         }
         n++;
      }
      return n;
   }

   /** GPU busy share over the last second of presented frames (reads the ring the render thread writes). */
   private static float gpuBusyShare(long now) {
      int h = head;
      long gpuSum = 0L;
      long wall = 0L;
      for (int i = 1; i <= Math.min(h, RING - 64); i++) {
         int slot = (h - i) & (RING - 1);
         if (now - frameEndNs[slot] > 1_000_000_000L) {
            break;
         }
         gpuSum += (long)(gpuMs[slot] * 1000f);
         wall += (long)(frameMs[slot] * 1000f);
      }
      return wall > 0 ? Math.min(100f, 100f * gpuSum / wall) : 0f;
   }

   private static void refreshStats(long now) {
      ProfPanel.Data d = data;
      d.fpsOnly = Config.OVERLAY_FPS_ONLY;
      d.stats = statsShown;
      d.graph = graphFrames;
      d.tree = profileSubs >= 0;
      String flame = Config.OVERLAY_FLAME.trim().toLowerCase(java.util.Locale.ROOT);
      d.flame = !flame.equals("off");
      d.flameWide = flame.equals("right-wide");
      d.flameBelow = flame.equals("below");
      d.flameDepth = Math.max(4, Config.OVERLAY_FLAME_DEPTH);
      d.mods = Math.max(0, number(Config.OVERLAY_MODS, 0, 8));
      d.modFunctions = Math.max(0, number(Config.OVERLAY_MODS_FUNCTIONS, 0, 3));
      d.modFlame = Config.OVERLAY_MODS_FLAME;
      d.right = Config.OVERLAY_CORNER.trim().endsWith("r");
      d.bottom = Config.OVERLAY_CORNER.trim().startsWith("b");
      // the game-thread tree, the flame graphs and the mods only once a save is loading or playing: in the menus the
      // stacks are just menu UI, and the second column would sit over the menu / Workshop screens
      boolean world = inGame();
      if (world && !inGame) {
         d.modsEnabled = otherMods();
      }
      inGame = world;
      d.lua = world ? ModLuaLive.view() : null;
      Object[] tv = threadView;
      d.threads = Config.OVERLAY_THREADS && tv != null;
      if (d.threads) {
         d.threadNames = (String[])tv[0];
         d.threadLoads = (float[])tv[1];
      }
      GameThreadProfile.View v = world ? GameThreadProfile.view() : null;
      d.stacks = v == null ? 0 : v.stacks;
      d.waitPct = v == null ? 0f : v.waitPct;
      d.rows = v == null ? java.util.List.of() : v.rows;
      d.flameBoxes = v == null ? java.util.List.of() : v.flame;
      int h = head;
      int n = Math.min(h, RING - 64);
      float[] win = new float[n];
      int count = 0;
      int lastSecond = 0;
      float sumMs = 0f;
      float jitter = 0f;
      float prev = -1f;
      for (int i = 1; i <= n; i++) {
         int slot = (h - i) & (RING - 1);
         long age = now - frameEndNs[slot];
         if (age > WINDOW_NS) {
            break;
         }
         float ms = frameMs[slot];
         win[count++] = ms;
         sumMs += ms;
         if (age <= 1_000_000_000L) {
            lastSecond++;
         }
         if (prev >= 0f) {
            jitter += Math.abs(ms - prev);
         }
         prev = ms;
      }
      if (count == 0) {
         d.waiting = true;
         d.verdict = "";
         d.power = "";
         d.graph = 0;
         d.fpsColor = WHITE;
         return;
      }
      d.waiting = false;
      float mean = sumMs / count;
      float[] sorted = Arrays.copyOf(win, count);
      Arrays.sort(sorted);
      float p50 = pct(sorted, 50), p99 = pct(sorted, 99), p999 = pct(sorted, 99.9f), max = sorted[count - 1];
      int spikes = 0;
      for (int i = 0; i < count; i++) {
         if (win[i] > 2f * p50) {
            spikes++;
         }
      }
      boolean uncapped = FrameCap.uncappedNow();
      int cap = uncapped ? 0 : FrameCap.lockNow();
      float fps = lastSecond;
      Runtime rt = Runtime.getRuntime();
      float heapUsed = (rt.totalMemory() - rt.freeMemory()) / 1073741824f;
      float heapMax = rt.maxMemory() / 1073741824f;
      int cores = Config.CPUS; // the machine's, not the calling thread's affinity mask (corePlacement)
      d.budgetMs = 1000f / (cap > 0 ? cap : 240);
      d.cap = cap;
      d.capNote = Vrr.overlayText() + DynRes.overlayText(); // pzopt dynRes: the render scale
      d.fps = fps;
      d.fpsColor = fpsColor(fps, cap);
      d.mean = mean;
      d.p50 = p50;
      d.p99 = p99;
      d.p999 = p999;
      d.max = max;
      d.low1 = p99 > 0 ? 1000f / p99 : 0f;
      d.jitter = count > 1 ? jitter / (count - 1) : 0f;
      d.spikes = spikes;
      d.frames = count;
      d.seconds = (int)(WINDOW_NS / 1_000_000_000L);
      d.gpu = gpuState < 0 ? -1f : gpuLoad;
      d.game = gameLoad;
      d.render = renderLoad;
      d.process = processLoad;
      d.machine = systemLoad;
      d.cores = cores;
      d.heapUsed = heapUsed;
      d.heapMax = heapMax;
      d.power = Config.OVERLAY_POWER ? Power.overlayLine(fps) : ""; // watts per rail and energy per frame (pzopt.Power)
      // verdict against the objective: at the cap, or what is saturated, or nothing is
      String verdictMode = Config.OVERLAY_VERDICT.trim().toLowerCase(java.util.Locale.ROOT);
      if (verdictMode.equals("off")) {
         d.verdict = "";
      } else if (cap > 0 && fps >= cap * 0.98f) {
         d.verdict = "at the cap";
         d.verdictTone = 0;
      } else {
         float top = Math.max(gameLoad, Math.max(renderLoad, gpuState < 0 ? 0f : gpuLoad));
         if (top >= 90f) {
            String who = top == gameLoad ? "game thread" : top == renderLoad ? "render thread" : "GPU";
            d.verdict = (cap > 0 ? "below cap: " : "") + who + " bound";
            if (top == gameLoad && verdictMode.equals("detailed") && world) {
               String detail = v == null ? "" : v.detail; // the two biggest sub-phases, e.g. "chunk bakes 21 %, zombies 9 %"
               if (!detail.isEmpty()) {
                  d.verdict += ": " + detail;
               }
            }
            d.verdictTone = 1;
         } else {
            d.verdict = (cap > 0 ? "below cap, " : "") + "nothing saturated: waits or sync";
            d.verdictTone = 2;
         }
      }
      // colour-coded values (overlayFpsColor): the verdict in the fps number's tiers, as before the monochrome panel
      d.verdictColor = !Config.OVERLAY_FPS_COLOR ? 0 : d.verdictTone == 0 ? tierGreen : d.verdictTone == 1 ? tierYellow : tierRed;
   }

   /**
    * Colour of the fps number (Config {@code overlayFps*}). Defaults: with a cap and follow-cap on,
    * blue at the cap (98 %: the verdict's tolerance, the limiter never lands exactly on it), green
    * within 10 % of it, yellow within 50 %, red further below. Uncapped, or follow-cap off: blue above
    * 300 fps, green 150-300, yellow 100-150, red under 100. Off: white like the rest of the line.
    */
   static int fpsColor(float fps, int cap) {
      if (!Config.OVERLAY_FPS_COLOR) {
         return WHITE;
      }
      if (cap > 0 && Config.OVERLAY_FPS_FOLLOW_CAP) {
         float pct = fps * 100f / cap;
         return pct >= Config.OVERLAY_FPS_CAP_BLUE_PCT ? tierBlue
               : pct >= Config.OVERLAY_FPS_CAP_GREEN_PCT ? tierGreen
               : pct >= Config.OVERLAY_FPS_CAP_YELLOW_PCT ? tierYellow : tierRed;
      }
      return fps > Config.OVERLAY_FPS_BLUE_ABOVE ? tierBlue
            : fps >= Config.OVERLAY_FPS_GREEN_ABOVE ? tierGreen
            : fps >= Config.OVERLAY_FPS_YELLOW_ABOVE ? tierYellow : tierRed;
   }

   /** A colour name from the options tab or RRGGBB hex; {@code fallback} for anything else. */
   static int color(String spec, int fallback) {
      if (spec == null) {
         return fallback;
      }
      switch (spec.trim().toLowerCase(java.util.Locale.ROOT)) {
         case "blue": return BLUE;
         case "green": return GREEN;
         case "yellow": return AMBER;
         case "red": return RED;
         case "white": return WHITE;
         case "cyan": return 0x73FFFFFF;
         case "lime": return 0xB3FF4DFF;
         case "orange": return 0xFF994DFF;
         case "magenta": return 0xFF80FFFF;
         case "purple": return 0xB380FFFF;
         default:
            String hex = spec.trim().startsWith("#") ? spec.trim().substring(1) : spec.trim();
            if (hex.length() == 6) {
               try {
                  return Integer.parseInt(hex, 16) << 8 | 255;
               } catch (NumberFormatException ignored) {
               }
            }
            Log.warn("overlay: unknown colour '" + spec + "', using the default");
            return fallback;
      }
   }

   private static float pct(float[] sorted, float p) {
      if (sorted.length == 0) {
         return 0f;
      }
      int i = (int)Math.ceil(p / 100f * sorted.length) - 1;
      return sorted[Math.max(0, Math.min(sorted.length - 1, i))];
   }

   // --- the face (ProfFont): rasterised on its own thread for the wanted size, then uploaded as one texture ---
   private static int faceCell; // the cell width asked for; 0 = none yet
   private static volatile ProfFont faceReady;
   private static Texture faceTexture;
   private static boolean faceMissing;

   /**
    * {@code overlayFont}: the text size, {@code auto} (by the screen's height) or a step around it. The UIFont names of
    * the panel before 2026-12-20 are still read.
    */
   private static float faceScale() {
      return switch (Config.OVERLAY_FONT.trim().toLowerCase(java.util.Locale.ROOT)) {
         case "small", "codesmall" -> 0.8f;
         case "large", "codelarge" -> 1.25f;
         case "xlarge" -> 1.5f;
         default -> 1f;
      };
   }

   /** Whether the panel's face is ready in the size this screen wants; asks for it otherwise (game thread). */
   private static boolean face(int screenH) {
      int cell = ProfPanel.cellFor(screenH, faceScale());
      if (cell != faceCell) {
         faceCell = cell;
         Thread t = new Thread(() -> {
            try (java.io.InputStream in = faceFile()) {
               ProfFont f = ProfFont.forCell(in.readAllBytes(), cell);
               if (faceCell == cell) {
                  faceReady = f;
               }
            } catch (Throwable e) {
               faceMissing = true;
               Log.warn("overlay: the panel's font cannot be read, no panel: " + e);
            }
         }, "pzopt-overlay-font");
         t.setDaemon(true);
         t.start();
      }
      ProfFont f = faceReady;
      if (f != null && f != ProfPanel.font()) {
         TextureID id = new TextureID(ProfFont.ATLAS, ProfFont.ATLAS, 16 | 32, GL11.GL_RGBA, GL11.GL_RGBA8); // as GifTextures.ClipTexture: no pixel buffer, clamped
         Texture old = faceTexture;
         faceTexture = new Texture(id, "pzopt-overlay-font");
         RenderThread.queueInvokeOnRenderContext(() -> upload(id, f.atlas, old));
         ProfPanel.font(f);
         laidOut = false;
      }
      return ProfPanel.font() != null && ProfPanel.font().cell == cell;
   }

   private static java.io.InputStream faceFile() throws java.io.IOException {
      String rel = "ui/pzopt/fonts/MartianMono-sWdRg.ttf"; // src/media, OFL
      java.io.File f = zombie.ZomboidFileSystem.instance.getMediaFile(rel);
      return new java.io.FileInputStream(f != null && f.isFile() ? f : new java.io.File("media/" + rel));
   }

   /** Render thread: the coverage as white with alpha. */
   private static void upload(TextureID id, byte[] coverage, Texture old) {
      java.nio.ByteBuffer px = org.lwjgl.system.MemoryUtil.memAlloc(coverage.length * 4);
      try {
         for (int i = 0; i < coverage.length; i++) {
            px.putInt(i * 4, 0x00FFFFFF | coverage[i] << 24);
         }
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, Texture.lastTextureID = id.getID());
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
         GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, ProfFont.ATLAS, ProfFont.ATLAS, GL11.GL_RGBA, org.lwjgl.opengl.GL12.GL_UNSIGNED_INT_8_8_8_8_REV, px);
      } finally {
         org.lwjgl.system.MemoryUtil.memFree(px);
      }
      if (old != null) {
         old.destroy();
      }
   }

   /** The toggle key with sampling off: {@link #NOTICE} in the overlay's corner for {@link #NOTICE_NS}. */
   private static void renderNotice() {
      Core core = Core.getInstance();
      if (!face(core.getScreenHeight())) {
         if (faceMissing) {
            TextManager.instance.DrawString(UIFont.CodeMedium, 20, 20, notice()[0] + " " + notice()[1], 1.0, 1.0, 1.0, 1.0);
         }
         return;
      }
      String corner = Config.OVERLAY_CORNER.trim();
      panel.notice(notice(), corner.endsWith("r"), corner.startsWith("b"), core.getScreenWidth(), core.getScreenHeight());
      emit(panel.list, panel.count, 0, 0);
   }

   private static boolean inGame() {
      try {
         return FrameCap.inGame();
      } catch (Throwable t) {
         return true; // state machine not up yet or a missing class: do not hide anything
      }
   }

   /** Sub-phases per phase the tree shows (-1 = no tree), hot methods per sub-phase, whether the flame graph shows: for the sampler thread's view. */
   static int treeSubsConfigured() {
      return profileSubs;
   }

   static int treeHotConfigured() {
      return PROFILE_HOT;
   }

   static boolean flameConfigured() {
      return !"off".equalsIgnoreCase(Config.OVERLAY_FLAME.trim());
   }

   // --- drawing the panel's list ---
   private static int laidOutW, laidOutH;
   private static boolean laidOut;
   private static final float INV = 1f / 255f, TEXEL = 1f / ProfFont.ATLAS;
   /** The frame graph's records: the plot (5), then two a frame. */
   private static int[] graphList = new int[0];

   /** Rectangles and glyphs, one batch: every record samples the face's atlas ({@link ProfPanel#list}). */
   private static void emit(int[] q, int count, int ox, int oy) {
      SpriteRenderer sr = SpriteRenderer.instance;
      Texture tex = faceTexture;
      for (int i = 0, o = 0; i < count; i++, o += ProfPanel.STRIDE) {
         int x0 = q[o] - ox, y0 = q[o + 1] - oy, x1 = x0 + q[o + 2], y1 = y0 + q[o + 3], c = q[o + 8];
         float u0 = q[o + 4] * TEXEL, v0 = q[o + 5] * TEXEL, u1 = u0 + q[o + 6] * TEXEL, v1 = v0 + q[o + 7] * TEXEL;
         sr.render(tex, x0, y0, x1, y0, x1, y1, x0, y1, u0, v0, u1, v0, u1, v1, u0, v1, (c >>> 24) * INV, (c >> 16 & 255) * INV, (c >> 8 & 255) * INV, (c & 255) * INV);
      }
   }

   private static void emitBars(int ox, int oy) {
      if (panel.graphN <= 0) {
         return;
      }
      int need = (panel.graphN * 2 + 8) * ProfPanel.STRIDE;
      if (graphList.length < need) {
         graphList = new int[need];
      }
      emit(graphList, panel.bars(ringFrames, graphList, ox, oy), 0, 0);
   }

   private static final ProfPanel.Frames ringFrames = new ProfPanel.Frames() {
      private int at;

      @Override
      public int count() {
         at = head; // the render thread goes on writing: one look at it per drawing
         return Math.min(at, RING - 64);
      }

      @Override
      public float ms(int i) {
         return frameMs[at - i & RING - 1];
      }

      @Override
      public float gpuMs(int i) {
         return gpuMs[at - i & RING - 1];
      }
   };

   // --- the panel texture (overlayTexture): the draw list rendered once per layout, one quad per frame ---
   // Everything but the frame-graph bars changes only at the 4 Hz stats refresh, yet as sprites it is a few thousand
   // quads (one per glyph) through the game thread, the render thread and the GPU every frame. With the texture the
   // panel is drawn into an offscreen buffer at each layout, like the stock offscreen UI (UIManager.uiFbo: the same
   // UIFBOStyle premultiplied blend into a transparent target, the same flipped additive composite), and each frame
   // costs one textured quad plus the live bars on top of it.
   private static boolean useTexture;
   private static boolean textureFailed;
   private static boolean textureValid;
   private static TextureFBO panelFbo;
   private static int texH; // the texture's height: the panel's rounded up, so a row more does not make a new one

   /** Renders the laid-out list into the panel texture (re-created when the panel size changes); false = draw sprites. */
   private static boolean renderToTexture(int screenH) {
      int w = panel.w, h = texH = Math.max(panel.h, Math.min(screenH, (panel.h + 255) / 256 * 256));
      try {
         TextureFBO fbo = panelFbo;
         if (fbo == null || fbo.getTexture().getWidth() != w || fbo.getTexture().getHeight() != h) {
            if (fbo != null) {
               TextureFBO old = fbo;
               RenderThread.invokeOnRenderContext(old::destroy);
            }
            fbo = new TextureFBO(new Texture(w, h, 16), false); // blocks until the render thread made it: only when the size changes
            panelFbo = fbo;
         }
         intoTexture(fbo, new PanelTarget(fbo, PanelTarget.CLEAR_ALL, 0, 0, 0, 0), () -> {
            emit(panel.list, panel.count, panel.x, panel.y);
            if (graphNs > 0) {
               emitBars(panel.x, panel.y);
            }
         });
         return true;
      } catch (Throwable t) {
         textureFailed = true;
         Log.warn("overlay: panel texture disabled, drawing sprites: " + t);
         return false;
      }
   }

   private static void intoTexture(TextureFBO fbo, PanelTarget clear, Runnable draw) {
      SpriteRenderer sr = SpriteRenderer.instance;
      sr.drawGeneric(clear);
      sr.glDoStartFrameFx(panel.w, texH, -1); // viewport 0,0,w,h and a w x h ortho projection; the end pops both
      sr.setDefaultStyle(UIFBOStyle.instance);
      draw.run();
      sr.setDefaultStyle(TransparentStyle.instance);
      sr.glDoEndFrameFx(-1);
      sr.drawGeneric(new PanelTarget(fbo, PanelTarget.UNBIND, 0, 0, 0, 0));
   }

   /** Every frame with the panel texture: the texture (premultiplied, flipped like the stock UI buffer), then the bars. */
   private static void emitTexture() {
      SpriteRenderer sr = SpriteRenderer.instance;
      sr.setDoAdditive(true);
      sr.renderi((Texture)panelFbo.getTexture(), panel.x, panel.y + texH, panel.w, -texH, 1f, 1f, 1f, 1f, null);
      sr.setDoAdditive(false);
      if (graphNs == 0) {
         emitBars(0, 0);
      }
   }

   private static long lastGraphNs;

   /**
    * Between layouts, {@code overlayGraphHz} times a second: only the graph's rectangle of the panel texture is
    * cleared and redrawn (the plot, then the bars), so a frame never draws the bars itself.
    */
   private static void renderGraphToTexture() {
      TextureFBO fbo = panelFbo;
      if (panel.graphN <= 0 || fbo == null) {
         return;
      }
      try {
         int rx = panel.graphX - panel.x, ry = panel.graphY - panel.y, rh = panel.graphH;
         intoTexture(fbo, new PanelTarget(fbo, PanelTarget.CLEAR_RECT, rx, texH - ry - rh, panel.graphW, rh), () -> { // GL rows count from the bottom
            int[] plot = new int[5 * ProfPanel.STRIDE];
            emit(plot, panel.plot(plot, panel.x, panel.y), 0, 0);
            emitBars(panel.x, panel.y);
         });
      } catch (Throwable t) {
         textureFailed = true;
         textureValid = false;
         Log.warn("overlay: panel texture disabled, drawing sprites: " + t);
      }
   }

   /**
    * Render thread: binds the panel buffer and clears it (or only a rectangle of it) to transparent, or puts back the buffer that was bound. Through {@link TextureFBO#getFuncs()}, which
    * picks the core / ARB / EXT entry points: macOS only has GL 2.1.
    */
   private static final class PanelTarget extends TextureDraw.GenericDrawer {
      static final int CLEAR_ALL = 0, CLEAR_RECT = 1, UNBIND = 2;
      private static int previous;
      private final TextureFBO fbo;
      private final int mode, x, y, w, h;

      PanelTarget(TextureFBO fbo, int mode, int x, int y, int w, int h) {
         this.fbo = fbo;
         this.mode = mode;
         this.x = x;
         this.y = y;
         this.w = w;
         this.h = h;
      }

      @Override
      public void render() {
         IGLFramebufferObject funcs = TextureFBO.getFuncs();
         if (mode == UNBIND) {
            funcs.glBindFramebuffer(funcs.GL_FRAMEBUFFER(), previous);
            return;
         }
         previous = GL11.glGetInteger(0x8CA6); // GL_FRAMEBUFFER_BINDING (= _EXT)
         funcs.glBindFramebuffer(funcs.GL_FRAMEBUFFER(), fbo.getBufferId());
         boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
         if (mode == CLEAR_RECT) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            GL11.glScissor(x, y, w, h);
         } else {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
         }
         GL11.glClearColor(0f, 0f, 0f, 0f);
         GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
         GL11.glClearColor(0f, 0f, 0f, 1f);
         if (scissor) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
         } else {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
         }
      }
   }
}
