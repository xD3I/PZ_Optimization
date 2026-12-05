package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * devWaitStats (gtw-fanout follow-up, 2026-12-04): what the game thread's timed waits ask for and what they get.
 *
 * <p>Every {@link ShortWait#pause} slice is timed (asked, slept) and booked to its call site (the first frame outside
 * ShortWait / WaitStats, class.method:line), separately for the game thread and for the other threads, and per phase of
 * GtAb's group 1 (index 0 = the group's key off or no alternation, 1 = on), so a run whose group 1 alternates a wait key
 * shows its effect on the slices directly. The frame hand-off to the render thread ({@code SpriteRenderer.pushFrameDown},
 * an untimed monitor wait the render thread's notify ends) is timed too, with its wake latency: the return from the wait
 * minus the render thread's last notify. Output {@code pzopt-waits.out} (route window) and per-frame GtAb columns.
 * Dev only: the call-site walk costs a few microseconds after every slice.
 */
public final class WaitStats {
   private WaitStats() {
   }

   public static final boolean ON = Config.DEV_WAIT_STATS;
   public static final String HEADER = ON ? " w_n w_asked w_slept w_ho_wait w_ho_lat" : "";
   private static final StackWalker SW = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
   private static final int BUCKETS = 400; // 1 us buckets

   private static final class Site {
      final String name;
      final long[] n = new long[2], asked = new long[2], slept = new long[2];
      final long[][] hist = new long[2][BUCKETS];

      Site(String name) {
         this.name = name;
      }
   }

   private static volatile Thread game;
   private static boolean routeOn;
   private static final long[] frames = new long[2];
   private static final Map<String, Site> GT = new HashMap<>(); // game thread only
   private static final Map<String, Site> OTHER = new HashMap<>(); // under WaitStats.class
   // the hand-off
   private static volatile long lastNotify;
   private static final long[] hoN = new long[2], hoWait = new long[2], hoLatN = new long[2], hoLat = new long[2];
   private static final long[][] hoHist = new long[2][BUCKETS];
   // this frame's columns (game thread)
   private static long cN, cAsked, cSlept, cHo, cHoLat;

   private static int phase() {
      return Config.DEV_GT_ALTERNATE > 0 && !GtAb.offPhase1() ? 1 : 0;
   }

   /** Pacing.stepStart, on the game thread. */
   public static void frame() {
      if (!ON) {
         return;
      }
      game = Thread.currentThread();
      if (routeOn) {
         frames[phase()]++;
      }
   }

   public static void routeStart() {
      if (!ON) {
         return;
      }
      GT.clear();
      synchronized (WaitStats.class) {
         OTHER.clear();
      }
      java.util.Arrays.fill(frames, 0L);
      for (int p = 0; p < 2; p++) {
         hoN[p] = hoWait[p] = hoLatN[p] = hoLat[p] = 0L;
         java.util.Arrays.fill(hoHist[p], 0L);
      }
      routeOn = true;
   }

   /** ShortWait.pause: one slice, asked {@code nanos}, from t0 to t1. */
   static void paused(long nanos, long t0, long t1) {
      if (!routeOn) {
         return;
      }
      String where = SW.walk(s -> s.filter(f -> f.getDeclaringClass() != WaitStats.class && f.getDeclaringClass() != ShortWait.class)
            .findFirst().map(f -> f.getClassName().replace("pzopt.", "") + "." + f.getMethodName() + ":" + f.getLineNumber()).orElse("?"));
      long slept = t1 - t0;
      int p = phase();
      if (Thread.currentThread() == game) {
         book(GT.computeIfAbsent(where, Site::new), p, nanos, slept);
         cN++;
         cAsked += nanos;
         cSlept += slept;
      } else {
         synchronized (WaitStats.class) {
            book(OTHER.computeIfAbsent(where + " [" + Thread.currentThread().getName() + "]", Site::new), p, nanos, slept);
         }
      }
   }

   private static void book(Site s, int p, long nanos, long slept) {
      s.n[p]++;
      s.asked[p] += nanos;
      s.slept[p] += slept;
      s.hist[p][(int) Math.min(BUCKETS - 1, slept / 1000L)]++;
   }

   /** SpriteRenderer.notifyRenderStateQueue: the render thread opened (or may have opened) the ready slot. */
   public static void notified() {
      if (ON && Thread.currentThread() != game) {
         lastNotify = System.nanoTime();
      }
   }

   /** SpriteRenderer.pushFrameDown, game thread, after waitForReadySlotToOpen (t0 = before it). */
   public static void handoff(long t0) {
      if (!ON || !routeOn || t0 == 0L) {
         return;
      }
      long t1 = System.nanoTime();
      long w = t1 - t0;
      if (w < 2_000L) {
         return; // the slot was open: no wait
      }
      int p = phase();
      hoN[p]++;
      hoWait[p] += w;
      cHo += w;
      long n = lastNotify;
      if (n > t0 && n <= t1) {
         long lat = t1 - n;
         hoLatN[p]++;
         hoLat[p] += lat;
         cHoLat += lat;
         hoHist[p][(int) Math.min(BUCKETS - 1, lat / 1000L)]++;
      }
   }

   /** GtAb.frame: this frame's columns (ns; counts as is), then reset. */
   static void append(StringBuilder sb) {
      if (!ON) {
         return;
      }
      sb.append(' ').append(cN).append(' ').append(cAsked).append(' ').append(cSlept).append(' ').append(cHo).append(' ').append(cHoLat);
      cN = cAsked = cSlept = cHo = cHoLat = 0L;
   }

   private static String pct(long[] h, long n, double q) {
      if (n == 0) {
         return "-";
      }
      long want = (long) Math.ceil(n * q), acc = 0;
      for (int i = 0; i < h.length; i++) {
         acc += h[i];
         if (acc >= want) {
            return i + 1 >= BUCKETS ? ">" + (BUCKETS - 1) : String.valueOf(i + 1);
         }
      }
      return "-";
   }

   /** Harness.writeSummary: pzopt-waits.out. */
   public static void write(java.io.File dir) {
      if (!ON || !routeOn) {
         return;
      }
      StringBuilder sb = new StringBuilder();
      sb.append("# devWaitStats: route window; phase 0 = group 1's key off (or no alternation), 1 = on; per frame of that phase; slept p50/p90 per slice in us (1 us buckets, upper edge)\n");
      sb.append("# frames: ").append(frames[0]).append(" / ").append(frames[1]).append('\n');
      for (int pass = 0; pass < 2; pass++) {
         Map<String, Site> m = pass == 0 ? GT : OTHER;
         List<Site> list;
         if (pass == 0) {
            list = new ArrayList<>(m.values());
         } else {
            synchronized (WaitStats.class) {
               list = new ArrayList<>(m.values());
            }
         }
         list.sort((a, b) -> Long.compare(b.slept[0] + b.slept[1], a.slept[0] + a.slept[1]));
         sb.append(pass == 0 ? "== game thread: ShortWait slices\n" : "== other threads: ShortWait slices (per frame of the game thread)\n");
         sb.append(String.format("%-4s %8s %9s %9s %9s %9s %6s %6s  %s%n", "ph", "n/f", "asked/f", "slept/f", "over/f", "over/n", "p50", "p90", "site"));
         long[] tn = new long[2], ta = new long[2], ts = new long[2];
         for (Site s : list) {
            for (int p = 0; p < 2; p++) {
               if (s.n[p] == 0) {
                  continue;
               }
               double f = Math.max(1, frames[p]);
               sb.append(String.format("%-4d %8.3f %9.2f %9.2f %9.2f %9.2f %6s %6s  %s%n", p, s.n[p] / f, s.asked[p] / f / 1000.0, s.slept[p] / f / 1000.0,
                     (s.slept[p] - s.asked[p]) / f / 1000.0, (s.slept[p] - s.asked[p]) / (double) s.n[p] / 1000.0, pct(s.hist[p], s.n[p], 0.5), pct(s.hist[p], s.n[p], 0.9), s.name));
               tn[p] += s.n[p];
               ta[p] += s.asked[p];
               ts[p] += s.slept[p];
            }
         }
         for (int p = 0; p < 2; p++) {
            double f = Math.max(1, frames[p]);
            sb.append(String.format("total phase %d: %.3f slices/f, asked %.2f us/f, slept %.2f us/f, over %.2f us/f%n", p, tn[p] / f, ta[p] / f / 1000.0, ts[p] / f / 1000.0, (ts[p] - ta[p]) / f / 1000.0));
         }
      }
      sb.append("== frame hand-off (SpriteRenderer.pushFrameDown waiting for the render thread)\n");
      for (int p = 0; p < 2; p++) {
         double f = Math.max(1, frames[p]);
         sb.append(String.format("phase %d: waits %.3f/f, wait %.2f us/f (%.2f us a wait); wake latency after the render thread's notify: %d waits, mean %.2f us, p50 %s, p90 %s, %.2f us/f%n",
               p, hoN[p] / f, hoWait[p] / f / 1000.0, hoN[p] == 0 ? 0.0 : hoWait[p] / (double) hoN[p] / 1000.0, hoLatN[p],
               hoLatN[p] == 0 ? 0.0 : hoLat[p] / (double) hoLatN[p] / 1000.0, pct(hoHist[p], hoLatN[p], 0.5), pct(hoHist[p], hoLatN[p], 0.9), hoLat[p] / f / 1000.0));
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-waits.out").toPath(), sb.toString());
      } catch (java.io.IOException e) {
         Log.warn("devWaitStats: " + e);
      }
   }
}
