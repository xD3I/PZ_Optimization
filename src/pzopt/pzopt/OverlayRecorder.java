package pzopt;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Records a benchmark run from inside the game, as MangoHud's logging does (2026-12-20): the key "Record frame times" (F8 by
 * default), the menu's row or {@code overlayRecordAuto} starts it, the key again or {@code overlayRecordSeconds} ends it, and the
 * result is shown on a card next to the previous recording's. Works with the overlay shown or hidden; hidden, nothing is drawn
 * while it records, so the overlay's own cost is not in the numbers.
 *
 * <p>Files in {@code Zomboid/pzopt/recordings/}, named by the start time:
 * <ul>
 * <li>{@code <time>.csv}: one row per presented frame in MangoHud's file format (its header, the system's line, its columns; 0 for
 *     what this overlay does not measure, as MangoHud writes it), so tools that read MangoHud logs read it. After MangoHud's
 *     columns: gpu_ms, game_load, render_load, epoch_ms.
 * <li>{@code <time>_summary.csv}: a head row and a value row, MangoHud's figures first, then the rest of the card's.
 * <li>{@code <time>_mods.csv}: with mods, each mod's Lua over the run ({@link ModLuaProfile}).
 * </ul>
 *
 * <p>The render thread appends a frame to arrays in memory ({@link #onFrame}); the sorting and the files are done on a thread of
 * their own after the end.
 */
final class OverlayRecorder {
   private static final int CHUNK = 4096, LONGEST_S = 3600;
   private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
   private static final long CARD_NS = 30_000_000_000L, STARTED_NS = 2_000_000_000L;

   /** 4,096 frames of a recording. */
   private static final class Chunk {
      final long[] end = new long[CHUNK];
      /** Per frame: ms, GPU ms, then the loads (CPU of the machine, GPU, game thread, render thread) and the watts (CPU, GPU). */
      final float[] v = new float[CHUNK * 8];
      int n;
   }

   /** One recording. */
   private static final class Run {
      final long startNs, startEpochMs;
      final String name;
      final ArrayList<Chunk> chunks = new ArrayList<>();
      /** Where it ends; LONG.MAX while only the key ends it. */
      volatile long stopNs;
      /** The render thread has seen a frame past the end: nothing is appended any more. */
      volatile boolean complete;
      boolean mods;
      ModLuaProfile.Result lua;
      Map<String, String> system;

      Run(long now, int seconds) {
         startNs = now;
         startEpochMs = System.currentTimeMillis();
         name = LocalDateTime.now().format(NAME);
         stopNs = seconds > 0 ? now + seconds * 1_000_000_000L : Long.MAX_VALUE;
      }
   }

   /** The figures of a recording: the summary file's row and the card's columns. */
   static final class Summary {
      double seconds, fps, low1, low01, fps97, mean, p50, p99, p999, max, jitter, gpu, cpu, game, render, watts;
      int frames, spikes;
      /** The run's frame times over the card's width: the mean and the worst of each slice. */
      float[] sliceMean = {}, sliceMax = {};
      double budgetMs;
      String file = "";
      /** The heaviest mods: name, ms a frame. */
      List<String[]> mods = List.of();
      double modsMs;
   }

   private static volatile Run run;
   private static long dueNs; // the countdown's end, 0 = none
   private static long endedNs;
   private static volatile Summary done, previous;
   private static volatile long shownUntilNs;
   private static volatile boolean writing;
   private static volatile Thread writer;
   private static boolean previousRead, autoDone, hooked;
   private static long inGameNs;

   private OverlayRecorder() {
   }

   /** Counting down, recording or writing: the load and power samplers run for it. */
   static boolean active() {
      return run != null || dueNs != 0L;
   }

   static boolean recording() {
      return active();
   }

   /** The key or the menu's row (game thread): starts, or ends what runs. {@code delay}: seconds of countdown. */
   static void toggle(int delay) {
      Run r = run;
      if (dueNs != 0L) {
         dueNs = 0L;
         Log.info("recording: countdown cancelled");
      } else if (r != null) {
         if (r.stopNs > System.nanoTime()) {
            r.stopNs = System.nanoTime();
         }
      } else if (!writing) {
         if (!Overlay.isSampling()) {
            String turned = Overlay.enableMeasuring();
            if (!Overlay.isSampling()) {
               Overlay.showNotice();
               return;
            }
            Log.info("recording: measuring switched on (" + turned + ")");
         }
         shownUntilNs = 0L;
         dueNs = System.nanoTime() + Math.max(0, delay) * 1_000_000_000L;
      }
   }

   private static void begin(long now) {
      dueNs = 0L;
      Run r = new Run(now, Math.max(0, Math.min(LONGEST_S, Config.OVERLAY_RECORD_SECONDS)));
      if (Config.OVERLAY_RECORD_SECONDS <= 0) {
         r.stopNs = now + LONGEST_S * 1_000_000_000L; // the key was forgotten: an hour is the end
      }
      // a harness route or a benchmark pass measures the mods itself (and drives the profile's frames)
      if (Overlay.otherMods() && !ModLuaProfile.active() && !Harness.active() && !BenchPlan.active()) {
         try {
            ModLuaProfile.start();
            r.mods = ModLuaProfile.active();
         } catch (Throwable t) {
            Log.warn("recording: the mods' Lua is not measured: " + t);
         }
      }
      run = r;
      if (!hooked) {
         hooked = true;
         try {
            Runtime.getRuntime().addShutdownHook(new Thread(OverlayRecorder::atExit, "pzopt-recording-exit"));
         } catch (RuntimeException e) {
            // shutting down already
         }
      }
      Log.info("recording: started, " + (Config.OVERLAY_RECORD_SECONDS > 0 ? Config.OVERLAY_RECORD_SECONDS + " s" : "until the key is pressed again"));
   }

   /** Once a game-thread frame. */
   static void gameFrame(long now, boolean inGame) {
      if (Config.OVERLAY_RECORD_AUTO > 0 && !autoDone) {
         if (!inGame) {
            inGameNs = 0L;
         } else if (inGameNs == 0L) {
            inGameNs = now;
         } else if (now - inGameNs >= Config.OVERLAY_RECORD_AUTO * 1_000_000_000L) {
            autoDone = true;
            if (!active()) {
               toggle(0);
            }
         }
      }
      if (dueNs != 0L && now >= dueNs) {
         begin(now);
      }
      Run r = run;
      if (r == null) {
         return;
      }
      if (r.mods) {
         ModLuaProfile.onFrame(now);
      }
      if (now > r.stopNs && endedNs == 0L) {
         endedNs = now;
         if (r.mods) {
            r.lua = ModLuaProfile.stop();
         }
      }
      // the last frames come a few presented frames later (their GPU time); half a second without any ends it too
      if (endedNs != 0L && (r.complete || now - endedNs > 500_000_000L)) {
         endedNs = 0L;
         run = null;
         writing = true;
         Thread t = new Thread(() -> finish(r), "pzopt-recording");
         writer = t;
         t.start();
      }
   }

   /** The game quits while it records (MangoHud writes its log at exit too): what was recorded is written. */
   private static void atExit() {
      Thread w = writer;
      if (writing && w != null) {
         try {
            w.join(5000); // System.exit does not wait for it
         } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
         }
         return;
      }
      Run r = run;
      if (r == null) {
         return;
      }
      run = null;
      synchronized (r) {
         r.complete = true;
      }
      finish(r);
   }

   /** Render thread, every presented frame once its GPU time is known. */
   static void onFrame(float ms, float gpu, long end, float cpuLoad, float gpuLoad, float gameLoad, float renderLoad) {
      Run r = run;
      if (r == null || r.complete || end - (long)(ms * 1e6F) < r.startNs) {
         return; // the frame that was already under way at the start is left out
      }
      synchronized (r) { // uncontended but for the last frame: finish() copies under the same lock
         append(r, ms, gpu, end, cpuLoad, gpuLoad, gameLoad, renderLoad);
      }
   }

   private static void append(Run r, float ms, float gpu, long end, float cpuLoad, float gpuLoad, float gameLoad, float renderLoad) {
      if (r.complete) {
         return;
      }
      if (end > r.stopNs) {
         r.complete = true;
         return;
      }
      Chunk c = r.chunks.isEmpty() ? null : r.chunks.get(r.chunks.size() - 1);
      if (c == null || c.n == CHUNK) {
         r.chunks.add(c = new Chunk());
      }
      int o = c.n * 8;
      c.end[c.n++] = end;
      c.v[o] = ms;
      c.v[o + 1] = gpu;
      c.v[o + 2] = cpuLoad;
      c.v[o + 3] = gpuLoad;
      c.v[o + 4] = gameLoad;
      c.v[o + 5] = renderLoad;
      c.v[o + 6] = zero(Float.isNaN(Power.cpuW) ? Power.socW : Power.cpuW);
      c.v[o + 7] = zero(Power.gpuW);
   }

   private static float zero(float v) {
      return Float.isNaN(v) ? 0F : v;
   }

   static File folder() {
      return new File(UserOptions.zomboidDir(), "pzopt/recordings");
   }

   private static void finish(Run r) {
      try {
         try {
            r.system = BenchSystem.describe(); // here: it may start a process (the CPU's name on Windows / macOS)
         } catch (Throwable t) {
            r.system = Map.of();
         }
         ArrayList<Chunk> cs;
         int n = 0;
         synchronized (r) {
            r.complete = true; // a frame of the render thread after the half-second wait is not appended
            cs = new ArrayList<>(r.chunks);
         }
         for (Chunk c : cs) {
            n += c.n;
         }
         if (n < 10) {
            Log.warn("recording: only " + n + " frames, nothing written");
            return;
         }
         float[] v = new float[n * 8];
         long[] end = new long[n];
         int at = 0;
         for (Chunk c : cs) {
            System.arraycopy(c.v, 0, v, at * 8, c.n * 8);
            System.arraycopy(c.end, 0, end, at, c.n);
            at += c.n;
         }
         File dir = folder();
         if (!previousRead) {
            previousRead = true;
            previous = newest(dir);
         } else if (done != null) {
            previous = done;
         }
         Summary s = summarize(v, 1000.0 / (FrameCap.uncappedNow() || FrameCap.lockNow() <= 0 ? 240 : FrameCap.lockNow()));
         if (r.lua != null) {
            s.modsMs = r.lua.mods;
            ArrayList<String[]> m = new ArrayList<>();
            for (ModLuaProfile.Origin o : r.lua.origins) {
               if (o.id.startsWith("mod:") && m.size() < 5) {
                  String id = o.id.substring(4), name = o.name == null ? "" : o.name;
                  if (name.endsWith(" (" + id + ")")) {
                     name = name.substring(0, name.length() - id.length() - 3); // the summary's "Name (id)"
                  }
                  name = name.isBlank() || !ProfPanel.writable(name) ? id : name;
                  m.add(new String[] {name, String.format(Locale.ROOT, "%.3f", o.ms)});
               }
            }
            s.mods = m;
         }
         dir.mkdirs();
         s.file = r.name + ".csv";
         writeFrames(new File(dir, s.file), r, v, end);
         Files.writeString(new File(dir, r.name + "_summary.csv").toPath(), summaryCsv(s), StandardCharsets.UTF_8);
         if (r.lua != null) {
            writeMods(new File(dir, r.name + "_mods.csv"), r.lua);
         }
         done = s;
         shownUntilNs = System.nanoTime() + CARD_NS;
         Log.info(String.format(Locale.ROOT, "recording: %d frames in %.1f s, average %.1f fps, 1%% low %.1f, p99 %.2f ms, p99.9 %.2f, worst %.1f: %s",
               s.frames, s.seconds, s.fps, s.low1, s.p99, s.p999, s.max, new File(dir, s.file)));
      } catch (Throwable t) {
         Log.warn("recording: could not be written: " + t);
      } finally {
         writing = false;
      }
   }

   /** The figures over frames of eight values each ({@link Chunk#v}). */
   static Summary summarize(float[] v, double budgetMs) {
      Summary s = new Summary();
      int n = s.frames = v.length / 8;
      float[] ms = new float[n];
      double sum = 0, jitter = 0, gpu = 0, cpu = 0, game = 0, render = 0, watts = 0;
      for (int i = 0; i < n; i++) {
         int o = i * 8;
         ms[i] = v[o];
         sum += v[o];
         jitter += i == 0 ? 0 : Math.abs(v[o] - v[o - 8]);
         // weighted by the frame's length: a load is a share of time
         cpu += v[o + 2] * v[o];
         gpu += v[o + 3] * v[o];
         game += v[o + 4] * v[o];
         render += v[o + 5] * v[o];
         watts += (v[o + 6] + v[o + 7]) * v[o];
      }
      s.budgetMs = budgetMs;
      s.seconds = sum / 1000;
      s.mean = sum / n;
      s.fps = 1000 * n / sum;
      s.jitter = jitter / Math.max(1, n - 1);
      s.cpu = cpu / sum;
      s.gpu = gpu / sum;
      s.game = game / sum;
      s.render = render / sum;
      s.watts = watts / sum;
      int slices = Math.min(n, 400);
      s.sliceMean = new float[slices];
      s.sliceMax = new float[slices];
      double t = 0;
      double[] w = new double[slices];
      for (int i = 0; i < n; i++) {
         int k = Math.min(slices - 1, (int)(t / sum * slices));
         t += ms[i];
         s.sliceMean[k] += ms[i] * ms[i];
         w[k] += ms[i];
         s.sliceMax[k] = Math.max(s.sliceMax[k], ms[i]);
      }
      for (int k = 0; k < slices; k++) {
         s.sliceMean[k] = w[k] > 0 ? (float)(s.sliceMean[k] / w[k]) : k > 0 ? s.sliceMean[k - 1] : 0F; // a slice inside one long frame
         s.sliceMax[k] = w[k] > 0 ? s.sliceMax[k] : k > 0 ? s.sliceMax[k - 1] : 0F;
      }
      float[] sorted = ms.clone();
      Arrays.sort(sorted);
      s.p50 = pct(sorted, 50);
      s.p99 = pct(sorted, 99);
      s.p999 = pct(sorted, 99.9);
      s.max = sorted[n - 1];
      s.low1 = 1000 / s.p99;
      s.low01 = 1000 / s.p999;
      s.fps97 = 1000 / pct(sorted, 3);
      for (float f : ms) {
         if (f > 2 * s.p50) {
            s.spikes++;
         }
      }
      return s;
   }

   private static double pct(float[] sorted, double p) {
      return sorted[Math.max(0, Math.min(sorted.length - 1, (int)Math.ceil(p / 100 * sorted.length) - 1))];
   }

   // ------------------------------------------------------------------ files

   private static void writeFrames(File f, Run r, float[] v, long[] end) throws IOException {
      Map<String, String> sys = r.system == null ? Map.of() : r.system;
      try (BufferedWriter w = Files.newBufferedWriter(f.toPath(), StandardCharsets.UTF_8)) {
         writeFrames(w, sys, v, end, r.startNs, r.startEpochMs);
      }
   }

   static void writeFrames(BufferedWriter w, Map<String, String> sys, float[] v, long[] end, long startNs, long startEpochMs) throws IOException {
      double ramKb = 0;
      try {
         ramKb = Double.parseDouble(sys.getOrDefault("ram_gb", "0")) * 1048576;
      } catch (NumberFormatException e) {
         // unknown
      }
      w.write("v1\nPZ_Optimization " + sys.getOrDefault("pzopt_build", "") + "\n---------------------SYSTEM INFO---------------------\n");
      w.write("os,cpu,gpu,ram,kernel,driver,cpuscheduler\n");
      w.write(String.join(",", cell(System.getProperty("os.name", "")), cell(sys.get("cpu")), cell(sys.get("gpu")), String.format(Locale.ROOT, "%.0f", ramKb),
            cell(System.getProperty("os.version", "")), cell(sys.get("gl")), cell(sys.get("power_profile"))));
      w.write("\n--------------------FRAME METRICS--------------------\n");
      w.write("fps,frametime,cpu_load,cpu_power,gpu_load,cpu_temp,gpu_temp,gpu_core_clock,gpu_mem_clock,gpu_vram_used,gpu_power,ram_used,swap_used,process_rss,cpu_mhz,elapsed"
            + ",gpu_ms,game_load,render_load,epoch_ms\n");
      StringBuilder b = new StringBuilder(160);
      for (int i = 0; i < end.length; i++) {
         int o = i * 8;
         b.setLength(0);
         num(b, 1000.0 / v[o], 3).append(',');
         num(b, v[o], 5).append(',');
         num(b, v[o + 2], 1).append(',');
         num(b, v[o + 6], 1).append(',');
         num(b, v[o + 3], 0).append(",0,0,0,0,0,");
         num(b, v[o + 7], 1).append(",0,0,0,0,").append(end[i] - startNs).append(',');
         num(b, v[o + 1], 3).append(',');
         num(b, v[o + 4], 1).append(',');
         num(b, v[o + 5], 1).append(',').append(startEpochMs + (end[i] - startNs) / 1_000_000L).append('\n');
         w.append(b);
      }
   }

   /** A number with a fixed count of decimals (String.format is 50 times slower, and a recording has up to a million rows). */
   private static StringBuilder num(StringBuilder b, double v, int decimals) {
      long scale = 1;
      for (int i = 0; i < decimals; i++) {
         scale *= 10;
      }
      long n = Math.round(Math.max(0, v) * scale);
      b.append(n / scale);
      if (decimals > 0) {
         String f = Long.toString(n % scale);
         b.append('.').append("0".repeat(decimals - f.length())).append(f);
      }
      return b;
   }

   private static String cell(String s) {
      return s == null ? "" : s.replace(',', ' ').replace('\n', ' ').trim();
   }

   private static Map<String, Double> figures(Summary s) {
      LinkedHashMap<String, Double> m = new LinkedHashMap<>();
      m.put("0.1% Min FPS", s.low01);
      m.put("1% Min FPS", s.low1);
      m.put("97% Percentile FPS", s.fps97);
      m.put("Average FPS", s.fps);
      m.put("GPU Load", s.gpu);
      m.put("CPU Load", s.cpu);
      m.put("Average Frame Time", s.mean);
      m.put("Median Frame Time", s.p50);
      m.put("p99 Frame Time", s.p99);
      m.put("p99.9 Frame Time", s.p999);
      m.put("Longest Frame Time", s.max);
      m.put("Jitter", s.jitter);
      m.put("Spikes", (double)s.spikes);
      m.put("Game Thread Load", s.game);
      m.put("Render Thread Load", s.render);
      m.put("Power W", s.watts);
      m.put("Mod Lua ms", s.modsMs);
      m.put("Frames", (double)s.frames);
      m.put("Seconds", s.seconds);
      return m;
   }

   static String summaryCsv(Summary s) {
      Map<String, Double> m = figures(s);
      StringBuilder b = new StringBuilder(String.join(",", m.keySet())).append('\n');
      String sep = "";
      for (double d : m.values()) {
         b.append(sep).append(String.format(Locale.ROOT, "%.3f", d));
         sep = ",";
      }
      return b.append('\n').toString();
   }

   /** The figures of a summary file; null when it is not one of ours. */
   static Summary parse(String text) {
      String[] l = text.split("\n");
      if (l.length < 2) {
         return null;
      }
      String[] k = l[0].trim().split(","), v = l[1].trim().split(",");
      LinkedHashMap<String, Double> m = new LinkedHashMap<>();
      try {
         for (int i = 0; i < Math.min(k.length, v.length); i++) {
            m.put(k[i], Double.parseDouble(v[i]));
         }
      } catch (NumberFormatException e) {
         return null;
      }
      if (!m.keySet().containsAll(figures(new Summary()).keySet())) {
         return null;
      }
      Summary s = new Summary();
      s.low01 = m.get("0.1% Min FPS");
      s.low1 = m.get("1% Min FPS");
      s.fps97 = m.get("97% Percentile FPS");
      s.fps = m.get("Average FPS");
      s.gpu = m.get("GPU Load");
      s.cpu = m.get("CPU Load");
      s.mean = m.get("Average Frame Time");
      s.p50 = m.get("Median Frame Time");
      s.p99 = m.get("p99 Frame Time");
      s.p999 = m.get("p99.9 Frame Time");
      s.max = m.get("Longest Frame Time");
      s.jitter = m.get("Jitter");
      s.spikes = m.get("Spikes").intValue();
      s.game = m.get("Game Thread Load");
      s.render = m.get("Render Thread Load");
      s.watts = m.get("Power W");
      s.modsMs = m.get("Mod Lua ms");
      s.frames = m.get("Frames").intValue();
      s.seconds = m.get("Seconds");
      return s;
   }

   /** The last recording of an earlier session, to compare the first one of this session with. */
   private static Summary newest(File dir) {
      String[] names = dir.list((d, n) -> n.endsWith("_summary.csv"));
      if (names == null || names.length == 0) {
         return null;
      }
      Arrays.sort(names);
      try {
         return parse(Files.readString(new File(dir, names[names.length - 1]).toPath(), StandardCharsets.UTF_8));
      } catch (IOException e) {
         return null;
      }
   }

   private static void writeMods(File f, ModLuaProfile.Result r) throws IOException {
      StringBuilder b = new StringBuilder("mod,id,ms_per_frame,percent_of_frame,p99_ms,calls_per_frame\n");
      for (ModLuaProfile.Origin o : r.origins) {
         b.append(cell(o.name)).append(',').append(cell(o.id)).append(String.format(Locale.ROOT, ",%.4f,%.2f,%.3f,%.1f\n", o.ms, o.pct, o.p99Ms, o.callsPerFrame));
      }
      Files.writeString(f.toPath(), b.toString(), StandardCharsets.UTF_8);
   }

   // ------------------------------------------------------------------ on screen

   /** The line at the top of the screen: the countdown, the clock while the overlay is shown, "recording" at a hidden start; or null. */
   static String badge(long now, boolean overlayShown) {
      if (dueNs != 0L) {
         return "recording in " + Math.max(1, (dueNs - now + 999_999_999L) / 1_000_000_000L);
      }
      Run r = run;
      if (r != null) {
         if (!overlayShown && now - r.startNs > STARTED_NS) {
            return null; // the overlay is hidden: nothing is drawn over the run being measured
         }
         int s = Config.OVERLAY_RECORD_SECONDS;
         long t = Math.max(0, (Math.min(now, r.stopNs) - r.startNs) / 1_000_000_000L);
         return "recording " + clock(t) + (s > 0 ? " / " + clock(Math.min(s, LONGEST_S)) : "");
      }
      return writing ? "writing the recording" : null;
   }

   private static String clock(long s) {
      return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
   }

   /** The result to show, or null. */
   static Summary card(long now) {
      return now < shownUntilNs && !active() ? done : null;
   }

   static Summary previous() {
      return previous;
   }

   /** The overlay's key: puts the card away early. */
   static void dismiss() {
      shownUntilNs = 0L;
   }
}
