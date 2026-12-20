package pzopt;

import java.io.BufferedWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * OverlayRecorder: the figures of a recording, its MangoHud-format file, the summary written and read back, and the result
 * card laid out inside every screen.
 */
public final class OverlayRecorderTest {
   public static void main(String[] args) throws Exception {
      // 990 frames of 4 ms and 10 of 20 ms
      int n = 1000;
      float[] v = new float[n * 8];
      for (int i = 0; i < n; i++) {
         v[i * 8] = i % 100 == 50 ? 20F : 4F;
         v[i * 8 + 3] = 50F; // GPU load
         v[i * 8 + 6] = 10F;
         v[i * 8 + 7] = 30F;
      }
      OverlayRecorder.Summary s = OverlayRecorder.summarize(v, 1000.0 / 240);
      double ms = 990 * 4 + 10 * 20;
      near(s.seconds, ms / 1000, 1e-6, "seconds");
      near(s.fps, 1000 * n / ms, 1e-6, "average fps = frames / time");
      near(s.p50, 4, 1e-6, "median");
      near(s.p99, 4, 1e-6, "p99: the 990th of 1000 frames");
      near(s.p999, 20, 1e-6, "p99.9");
      near(s.low1, 250, 1e-6, "1 % low = 1000 / p99");
      near(s.max, 20, 1e-6, "longest");
      Check.check(s.spikes == 10, "spikes: frames over twice the median: " + s.spikes);
      near(s.gpu, 50, 1e-4, "GPU load weighted by time");
      near(s.watts, 40, 1e-4, "power");
      Check.check(s.sliceMean.length == 400 && s.sliceMax.length == 400, "the graph's slices");
      float top = 0;
      for (float f : s.sliceMax) {
         top = Math.max(top, f);
      }
      Check.check(top == 20F, "every long frame stays visible in the slices: " + top);

      // the frame file: MangoHud's layout, one row a frame
      long[] end = new long[n];
      long t = 1_000_000_000L;
      for (int i = 0; i < n; i++) {
         t += (long)(v[i * 8] * 1e6);
         end[i] = t;
      }
      StringWriter sw = new StringWriter();
      try (BufferedWriter w = new BufferedWriter(sw)) {
         OverlayRecorder.writeFrames(w, Map.of("cpu", "Some CPU, 8 cores", "gpu", "Some GPU", "ram_gb", "31.0", "gl", "4.6"), v, end, 1_000_000_000L, 1_700_000_000_000L);
      }
      String[] l = sw.toString().split("\n");
      Check.check(l[0].equals("v1") && l[2].contains("SYSTEM INFO") && l[3].equals("os,cpu,gpu,ram,kernel,driver,cpuscheduler"), "MangoHud's head");
      Check.check(l[4].split(",", -1).length == 7 && l[4].contains("Some CPU  8 cores"), "the system line, its commas taken out: " + l[4]);
      Check.check(l[5].contains("FRAME METRICS"), "the frame section");
      String mango = "fps,frametime,cpu_load,cpu_power,gpu_load,cpu_temp,gpu_temp,gpu_core_clock,gpu_mem_clock,gpu_vram_used,gpu_power,ram_used,swap_used,process_rss,cpu_mhz,elapsed";
      Check.check(l[6].startsWith(mango + ","), "MangoHud's columns first, in its order");
      int cols = l[6].split(",").length;
      Check.check(l.length == 7 + n, "a row a frame: " + (l.length - 7));
      for (int i = 7; i < l.length; i++) {
         String[] c = l[i].split(",");
         Check.check(c.length == cols, "row " + i + " has every column");
         for (String x : c) {
            Double.parseDouble(x);
         }
      }
      String[] r50 = l[7 + 50].split(",");
      near(Double.parseDouble(r50[0]), 50, 1e-3, "fps of a 20 ms frame");
      near(Double.parseDouble(r50[1]), 20, 1e-4, "its frame time");
      Check.check(Long.parseLong(r50[15]) == end[50] - 1_000_000_000L, "elapsed in ns from the start, as MangoHud");

      // the summary file, read back
      s.modsMs = 0.5;
      String csv = OverlayRecorder.summaryCsv(s);
      Check.check(csv.startsWith("0.1% Min FPS,1% Min FPS,97% Percentile FPS,Average FPS,GPU Load,CPU Load,"), "MangoHud's summary columns first: " + csv.lines().findFirst().orElse(""));
      OverlayRecorder.Summary back = OverlayRecorder.parse(csv);
      Check.check(back != null && back.frames == n && back.spikes == 10, "read back");
      near(back.fps, s.fps, 1e-3, "fps read back");
      near(back.p999, s.p999, 1e-3, "p99.9 read back");
      near(back.modsMs, 0.5, 1e-3, "mods read back");
      Check.check(OverlayRecorder.parse("fps,frametime\n1,2\n") == null, "another file is not taken for a summary");

      // the card and the badge inside the screen at every size
      byte[] ttf = Files.readAllBytes(Path.of("src/media/ui/pzopt/fonts/MartianMono-sWdRg.ttf"));
      int[][] screens = {{1280, 720}, {1280, 800}, {1366, 768}, {1920, 1080}, {2560, 1080}, {2560, 1440}, {3840, 2160}, {5120, 2160}, {800, 600}};
      int checked = 0;
      for (int[] sc : screens) {
         for (float scale : new float[] {1F, 1.25F, 1.5F}) {
            ProfPanel.font(ProfFont.forCell(ttf, ProfPanel.cellFor(sc[1], scale)));
            for (int k = 0; k < 4; k++) {
               ProfPanel p = new ProfPanel();
               OverlayRecorder.Summary now = OverlaySample.recording(1, k % 2 == 0), before = k >= 2 ? OverlaySample.recording(2, true) : null;
               p.card(now, before, "Zomboid/pzopt/recordings", "F8", sc[0], sc[1]);
               inside(p, sc, "card " + sc[0] + "x" + sc[1] + " x" + scale + " #" + k);
               checked++;
            }
            ProfPanel p = new ProfPanel();
            p.badge("recording 12:34 / 60:00", sc[0], sc[1], new int[] {0, 0, sc[0], sc[1] / 2});
            inside(p, sc, "badge " + sc[0] + "x" + sc[1]);
         }
      }
      System.out.println("OverlayRecorderTest ok, " + checked + " cards");
   }

   private static void inside(ProfPanel p, int[] sc, String what) {
      Check.check(p.count > 0, what + ": something drawn");
      for (int i = 0; i < p.count; i++) {
         int o = i * ProfPanel.STRIDE;
         int x = p.list[o], y = p.list[o + 1], w = p.list[o + 2], h = p.list[o + 3];
         Check.check(x >= 0 && y >= 0 && x + w <= sc[0] && y + h <= sc[1], what + ": record " + i + " at " + x + "," + y + " " + w + "x" + h + " outside the screen");
      }
   }

   private static void near(double a, double b, double tol, String what) {
      Check.check(Math.abs(a - b) <= tol, what + ": " + a + " vs " + b);
   }
}
