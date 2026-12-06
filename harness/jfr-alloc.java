// Allocation census from a --jfr run (mc-alloc, 2026-12-05): jdk.ObjectAllocationSample events of the route window, their
// weights summed (the JVM's estimate of the bytes each sample stands for), by thread, by cause class and by site.
//
//   java harness/jfr-alloc.java <run-dir> [--top N] [--thread substr] [--grep substr] [--depth D] [--all] [--fold]
//
// A site is (object type, the JDK leaf under the first game frame, the first D game / pzopt / Kahlua frames with their line
// numbers). Cause classes: enum-values (a values() frame allocating an array), boxing (java.lang number types), stream /
// lambda / iterator, string (builders, concat, format), growth (ArrayList.grow, Arrays.copyOf, HashMap.resize ...), kahlua
// (first frames inside the Lua VM), scratch (a game or math object newed by game code), array (a fresh primitive / object
// array newed by game code), other. --all: the whole recording instead of the route window. --thread / --grep narrow the
// site table (thread name / any frame or type). --fold: sites by cause and game frames only (no type, leaf or line). Raise the sample rate with
//   --jfr-setting jdk.ObjectAllocationSample#throttle=2000/s
import java.nio.file.*;
import java.util.*;
import jdk.jfr.consumer.*;

public class JfrAlloc {
   static final class Agg {
      double bytes;
      int n;
   }

   static void add(Map<String, Agg> m, String k, double w) {
      Agg a = m.computeIfAbsent(k, x -> new Agg());
      a.bytes += w;
      a.n++;
   }

   static boolean app(String cls) {
      return cls.startsWith("zombie.") || cls.startsWith("pzopt.") || cls.startsWith("se.krka.") || cls.startsWith("fmod.") || cls.startsWith("org.lwjglx.") || cls.startsWith("astar.")
         || cls.startsWith("org.joml.") || cls.startsWith("org.luaj.") || cls.startsWith("N3D") || cls.startsWith("zombie");
   }

   static String shortCls(String c) {
      int i = c.lastIndexOf('.');
      return i < 0 ? c : c.substring(i + 1);
   }

   static String threadGroup(String t) {
      if (t == null) return "?";
      if (t.equals("MainThread")) return "game thread";
      if (t.equals("main")) return "render thread";
      if (t.startsWith("pzopt-frame")) return "frame workers";
      String s = t.replaceAll("[-_#]?\\d+$", "").replaceAll("\\d+", "N");
      return s;
   }

   public static void main(String[] a) throws Exception {
      Path run = Path.of(a[0]);
      int top = 40, depth = 3;
      String thr = null, grep = null;
      boolean all = false, fold = false;
      int group = 0, phase = -1;
      for (int i = 1; i < a.length; i++) {
         switch (a[i]) {
            case "--top" -> top = Integer.parseInt(a[++i]);
            case "--depth" -> depth = Integer.parseInt(a[++i]);
            case "--thread" -> thr = a[++i];
            case "--grep" -> grep = a[++i];
            case "--all" -> all = true;
            case "--fold" -> fold = true;
            case "--group" -> group = Integer.parseInt(a[++i]);
            case "--phase" -> phase = Integer.parseInt(a[++i]);
            default -> throw new IllegalArgumentException(a[i]);
         }
      }
      long from = Long.MIN_VALUE, to = Long.MAX_VALUE;
      if (!all) {
         for (String l : Files.readAllLines(run.resolve("pzopt-bench.out"))) {
            if (l.startsWith("route_start_epoch_ms=")) from = Long.parseLong(l.substring(l.indexOf('=') + 1).trim());
            if (l.startsWith("route_end_epoch_ms=")) to = Long.parseLong(l.substring(l.indexOf('=') + 1).trim());
         }
      }
      // --phase 0|1 [--group 1|2]: only the samples taken while a within-run alternation group (pzopt-gtab.out's phase
      // column, bit group-1) was off / on: each sample goes to the frame that ended next after it; the MB/s divide by the
      // wall time of that phase's frames in the window
      long[] gtT = new long[0];
      int[] gtP = new int[0];
      double phaseSecs = 0;
      if (phase >= 0) {
         int bit = Math.max(0, group - 1);
         List<long[]> rows = new ArrayList<>();
         for (String l : Files.readAllLines(run.resolve("pzopt-gtab.out"))) {
            if (l.startsWith("#") || l.isBlank()) continue;
            String[] f = l.trim().split("\\s+");
            if (f.length < 5) continue;
            long t = Long.parseLong(f[0]);
            int ph = (Integer.parseInt(f[1]) >> bit) & 1;
            long wall = Long.parseLong(f[4]);
            rows.add(new long[] {t, ph, wall});
            if (t >= from && t < to && ph == phase) phaseSecs += wall / 1e9;
         }
         gtT = new long[rows.size()];
         gtP = new int[rows.size()];
         for (int i = 0; i < rows.size(); i++) {
            gtT[i] = rows.get(i)[0];
            gtP[i] = (int)rows.get(i)[1];
         }
      }
      Map<String, Agg> byThread = new HashMap<>(), byCause = new HashMap<>(), bySite = new HashMap<>(), byPkg = new HashMap<>(), byType = new HashMap<>(), byCauseThread = new HashMap<>();
      double total = 0;
      long n = 0, first = Long.MAX_VALUE, last = Long.MIN_VALUE;
      try (RecordingFile rf = new RecordingFile(run.resolve("pzopt.jfr"))) {
         while (rf.hasMoreEvents()) {
            RecordedEvent ev = rf.readEvent();
            if (!ev.getEventType().getName().equals("jdk.ObjectAllocationSample")) continue;
            long ms = ev.getStartTime().toEpochMilli();
            if (ms < from || ms >= to) continue;
            if (phase >= 0) {
               int k = Arrays.binarySearch(gtT, ms);
               if (k < 0) k = -k - 1;
               if (k >= gtT.length || gtP[k] != phase) continue;
            }
            first = Math.min(first, ms);
            last = Math.max(last, ms);
            double w = ev.getLong("weight");
            RecordedThread t = ev.getThread("eventThread");
            String tn = t == null ? null : t.getJavaName() != null ? t.getJavaName() : t.getOSName();
            String tg = threadGroup(tn);
            RecordedClass oc = ev.getClass("objectClass");
            String type = oc == null ? "?" : oc.getName();
            total += w;
            n++;
            add(byThread, tg, w);
            add(byType, type, w);
            RecordedStackTrace st = ev.getStackTrace();
            List<RecordedFrame> fr = st == null ? List.of() : st.getFrames();
            String leaf = "", jdkAbove = "";
            List<String> appFrames = new ArrayList<>();
            String firstAppCls = "?", firstAppMethod = "";
            boolean sawStream = false, sawString = false, sawGrow = false, sawBox = false, sawFormat = false;
            StringBuilder allFrames = new StringBuilder();
            for (int i = 0; i < fr.size(); i++) {
               RecordedMethod m = fr.get(i).getMethod();
               String cls = m.getType() == null ? "" : m.getType().getName();
               String name = cls + "." + m.getName();
               if (grep != null) allFrames.append(name).append(' ');
               if (appFrames.isEmpty() && !app(cls)) {
                  if (i == 0) leaf = shortCls(cls) + "." + m.getName();
                  jdkAbove = shortCls(cls) + "." + m.getName();
                  if (cls.startsWith("java.util.stream.") || cls.contains("Spliterator")) sawStream = true;
                  if (cls.equals("java.lang.StringBuilder") || cls.equals("java.lang.AbstractStringBuilder") || cls.equals("java.lang.StringConcatHelper") || cls.equals("java.lang.String") || cls.startsWith("java.lang.StringLatin") || cls.startsWith("java.lang.StringUTF")
                     || cls.equals("java.lang.Integer") && m.getName().equals("toString") || cls.equals("java.lang.Float") && m.getName().equals("toString") || cls.equals("java.lang.Double") && m.getName().equals("toString") || cls.startsWith("jdk.internal.math."))
                     sawString = true;
                  if (cls.equals("java.util.Formatter") || m.getName().equals("format")) sawFormat = true;
                  if (m.getName().equals("grow") || m.getName().equals("copyOf") || m.getName().equals("resize") || m.getName().equals("ensureCapacity") || m.getName().equals("ensureCapacityInternal") || m.getName().equals("copyOfRange") || m.getName().equals("newCapacity")) sawGrow = true;
                  if (m.getName().equals("valueOf") && cls.startsWith("java.lang.")) sawBox = true;
                  continue;
               }
               if (!app(cls)) {
                  if (appFrames.size() < depth) continue;
                  break;
               }
               if (appFrames.isEmpty()) {
                  firstAppCls = cls;
                  firstAppMethod = m.getName();
               }
               if (appFrames.size() < depth) appFrames.add(shortCls(cls) + "." + m.getName() + ":" + fr.get(i).getLineNumber());
               else break;
            }
            String cause;
            boolean boxedType = type.equals("java.lang.Integer") || type.equals("java.lang.Float") || type.equals("java.lang.Double") || type.equals("java.lang.Long") || type.equals("java.lang.Short") || type.equals("java.lang.Byte") || type.equals("java.lang.Character") || type.equals("java.lang.Boolean");
            if (firstAppMethod.equals("values") && type.startsWith("[L") && leaf.isEmpty() || jdkAbove.equals("Enum.values") || leaf.equals("Object.clone") && firstAppMethod.equals("values")) cause = "enum-values";
            else if (boxedType) cause = firstAppCls.startsWith("se.krka.") ? "kahlua-boxing" : "boxing";
            else if (type.contains("$$Lambda") || type.contains("Lambda$") || sawStream || type.startsWith("java.util.stream.") || type.endsWith("$Itr") || type.endsWith("Iterator") || type.contains("Spliterator") || type.endsWith("$ListItr") || type.contains("$KeyIterator") || type.contains("$ValueIterator") || type.contains("$EntryIterator") || type.contains("$HashIterator") || type.endsWith("$SubList") || type.equals("java.util.Optional")) cause = "stream-lambda-iterator";
            else if (sawString || sawFormat || type.equals("java.lang.String") || type.equals("java.lang.StringBuilder")) cause = "string";
            else if (sawGrow) cause = "growth";
            else if (firstAppCls.startsWith("se.krka.")) cause = "kahlua";
            else if (leaf.isEmpty() && type.startsWith("[")) cause = "array";
            else if (leaf.isEmpty()) cause = "scratch";
            else cause = "other-jdk";
            add(byCause, cause, w);
            add(byCauseThread, cause + " @ " + tg, w);
            String pkg = firstAppCls.startsWith("pzopt.") ? "pzopt" : firstAppCls.startsWith("se.krka.") ? "kahlua" : firstAppCls.contains(".") ? firstAppCls.substring(0, firstAppCls.lastIndexOf('.')) : firstAppCls;
            add(byPkg, pkg, w);
            if (thr != null && (tn == null || !tn.contains(thr))) continue;
            if (fold) {
               StringBuilder fb = new StringBuilder(cause).append(" | ");
               for (int i = 0; i < appFrames.size(); i++) fb.append(i == 0 ? "" : " < ").append(appFrames.get(i).replaceAll(":-?\\d+$", ""));
               if (grep != null && !(allFrames + type).contains(grep)) continue;
               add(bySite, fb.append(" | ").append(tg).toString(), w);
               continue;
            }
            String site = type + " | " + cause + " | " + (leaf.isEmpty() ? "new" : leaf.equals(jdkAbove) ? leaf : leaf + " < " + jdkAbove) + " | " + String.join(" < ", appFrames) + " | " + tg;
            if (grep != null && !(allFrames + type).contains(grep)) continue;
            add(bySite, site, w);
         }
      }
      double secs = phase >= 0 ? phaseSecs : all ? (last - first) / 1000.0 : (to - from) / 1000.0;
      System.out.printf("samples %d, window %.1f s, sampled allocation %.1f MB = %.1f MB/s%n", n, secs, total / 1e6, total / 1e6 / secs);
      print("by thread", byThread, total, secs, 14);
      print("by cause", byCause, total, secs, 14);
      print("by cause and thread", byCauseThread, total, secs, 24);
      print("by package of the first game frame", byPkg, total, secs, 24);
      print("by object type", byType, total, secs, 30);
      print("sites (type | cause | JDK leaf | game frames | thread)", bySite, total, secs, top);
   }

   static void print(String title, Map<String, Agg> m, double total, double secs, int top) {
      System.out.println("\n== " + title + " ==");
      List<Map.Entry<String, Agg>> l = new ArrayList<>(m.entrySet());
      l.sort((x, y) -> Double.compare(y.getValue().bytes, x.getValue().bytes));
      double cum = 0;
      for (int i = 0; i < Math.min(top, l.size()); i++) {
         Agg g = l.get(i).getValue();
         cum += g.bytes;
         System.out.printf("%7.2f MB/s %5.1f%% (cum %5.1f%%) n=%-5d %s%n", g.bytes / 1e6 / secs, 100 * g.bytes / total, 100 * cum / total, g.n, l.get(i).getKey());
      }
   }
}
