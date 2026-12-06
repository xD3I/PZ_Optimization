package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Census of everything that ticks on the world side of the game thread (mc-world, 2026-12-05, dev key
 * {@code devWorldCensus}): how long each per-frame list and manager takes, how many objects it walks, and how many of
 * those ticks changed nothing.
 * <ul>
 * <li>Areas: every {@code GameProfiler.profile("name")} of the game (143 call sites wrap the per-frame lists and managers)
 * and the explicit {@link #begin} / {@link #end} pairs in our overrides are timed on the game thread while the stock
 * profiler is off: calls, inclusive and self time, the worst call, over the harness route window.</li>
 * <li>Lists: every {@code LIST_EVERY}-th frame the objects of the cell's process lists are read field by field (reflection,
 * shallow: primitives by value, references by identity and size) before and after their area, per class: how many are on
 * the list, how many ticks changed no field, and which fields the others changed.</li>
 * <li>Profiler: how often the disabled profiler is asked a frame (per thread kind), and what one disabled call costs
 * (a micro-benchmark on the game thread when the route ends).</li>
 * </ul>
 * Output {@code pzopt-worldcensus.out}. A census run is not a timing run: its own timers sit inside the areas' parents.
 */
public final class WorldCensus {
   private WorldCensus() {
   }

   public static final boolean ON = Config.DEV_WORLD_CENSUS;
   /** The end-of-route micro-benchmark is running: GameProfiler takes its plain (profiler off) path. */
   public static volatile boolean benching;

   private static final int LIST_EVERY = 31;
   private static final int MAX_DEPTH = 64;

   private static final class Area {
      final String key;
      String parent = "";
      long calls, ns, childNs, maxNs;
      long count; // objects walked, where the caller says so

      Area(String key) {
         this.key = key;
      }
   }

   private static final HashMap<String, Area> AREAS = new HashMap<>();
   private static final ArrayList<Area> ORDER = new ArrayList<>();
   private static final Area[] STACK = new Area[MAX_DEPTH];
   private static final long[] START = new long[MAX_DEPTH];
   private static final long[] CHILD = new long[MAX_DEPTH];
   private static int depth, over;
   private static boolean routeOn;
   private static long frames, unbalanced;
   private static long routeStartNs;

   // the disabled profiler's callers, per thread kind (game thread: plain longs; others: adders)
   private static long gtGetInstance, gtIsRunning, gtIsValidThread, gtProfile;
   private static final java.util.concurrent.atomic.LongAdder OTHER_GET_INSTANCE = new java.util.concurrent.atomic.LongAdder();
   private static final java.util.concurrent.atomic.LongAdder OTHER_IS_RUNNING = new java.util.concurrent.atomic.LongAdder();
   private static final java.util.concurrent.atomic.LongAdder OTHER_IS_VALID = new java.util.concurrent.atomic.LongAdder();
   private static final java.util.concurrent.atomic.LongAdder OTHER_PROFILE = new java.util.concurrent.atomic.LongAdder();

   private static boolean game() {
      return Thread.currentThread() == zombie.GameWindow.gameThread;
   }

   /** GameProfiler.getInstance / isRunning / isValidThread / profile(String): one call of the disabled profiler. */
   public static void asked(int what) {
      if (benching || !routeOn) {
         return;
      }
      if (game()) {
         switch (what) {
            case 0 -> gtGetInstance++;
            case 1 -> gtIsRunning++;
            case 2 -> gtIsValidThread++;
            default -> gtProfile++;
         }
      } else {
         switch (what) {
            case 0 -> OTHER_GET_INSTANCE.increment();
            case 1 -> OTHER_IS_RUNNING.increment();
            case 2 -> OTHER_IS_VALID.increment();
            default -> OTHER_PROFILE.increment();
         }
      }
   }

   /** Game thread (any other thread: nothing): a timed area starts. Pairs with {@link #end}. */
   public static void begin(String key) {
      if (!ON || benching || !game()) {
         return;
      }
      if (depth >= MAX_DEPTH) {
         over++;
         return;
      }
      Area a = AREAS.get(key);
      if (a == null) {
         a = new Area(key);
         a.parent = depth > 0 ? STACK[depth - 1].key : "";
         AREAS.put(key, a);
         ORDER.add(a);
      }
      if (routeOn && frames % LIST_EVERY == 0) {
         listBefore(key);
      }
      STACK[depth] = a;
      CHILD[depth] = 0L;
      START[depth++] = System.nanoTime();
   }

   /** Game thread: the innermost open area ends. */
   public static void end() {
      if (!ON || benching || !game()) {
         return;
      }
      long now = System.nanoTime();
      if (over > 0) {
         over--;
         return;
      }
      if (depth == 0) {
         unbalanced++;
         return;
      }
      Area a = STACK[--depth];
      long d = now - START[depth];
      if (routeOn) {
         a.calls++;
         a.ns += d;
         a.childNs += CHILD[depth];
         if (d > a.maxNs) {
            a.maxNs = d;
         }
      }
      if (depth > 0) {
         CHILD[depth - 1] += d;
      }
      if (routeOn && frames % LIST_EVERY == 0) {
         listAfter(a.key);
      }
   }

   /** Game thread: objects walked by the innermost open area (a count for its row). */
   public static void count(long n) {
      if (ON && routeOn && depth > 0 && game()) {
         STACK[depth - 1].count += n;
      }
   }

   /** Game thread: a named count per frame without a timer (a list's size, calls of a poll). */
   public static void tally(String key, long n) {
      if (!ON || !routeOn || !game()) {
         return;
      }
      Area a = AREAS.get(key);
      if (a == null) {
         a = new Area(key);
         a.parent = "(count)";
         AREAS.put(key, a);
         ORDER.add(a);
      }
      a.calls++;
      a.count += n;
   }

   /** Pacing.stepStart: a frame starts. */
   public static void frame() {
      if (!ON) {
         return;
      }
      if (depth != 0 || over != 0) {
         unbalanced++;
         depth = 0;
         over = 0;
      }
      if (routeOn) {
         frames++;
      }
   }

   /** Harness: the route starts, the counters restart. */
   public static void routeStart() {
      if (!ON) {
         return;
      }
      for (Area a : ORDER) {
         a.calls = a.ns = a.childNs = a.maxNs = a.count = 0L;
      }
      frames = 0L;
      gtGetInstance = gtIsRunning = gtIsValidThread = gtProfile = 0L;
      OTHER_GET_INSTANCE.reset();
      OTHER_IS_RUNNING.reset();
      OTHER_IS_VALID.reset();
      OTHER_PROFILE.reset();
      LISTS.clear();
      routeStartNs = System.nanoTime();
      routeOn = true;
   }

   // ---- the process lists, object by object ----

   private static final class ClassStat {
      long present, ticks, noop;
      final HashMap<String, long[]> changed = new HashMap<>();
   }

   private static final HashMap<String, HashMap<Class<?>, ClassStat>> LISTS = new HashMap<>();
   private static final HashMap<Class<?>, Field[]> FIELDS = new HashMap<>();
   private static Object[] snapObj = new Object[0];
   private static long[][] snapVal = new long[0][];
   private static int snapN;
   private static String snapKey;

   private static List<?>[] listsOf(String key) {
      zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
      zombie.iso.IsoCell c = w == null ? null : w.currentCell;
      if (c == null) {
         return null;
      }
      return switch (key) {
         case "IsoObject" -> new List<?>[] {c.getProcessIsoObjects()};
         case "Static Updaters" -> new List<?>[] {c.getStaticUpdaterObjectList()};
         case "Items" -> new List<?>[] {c.getProcessItems(), c.getProcessWorldItems()};
         default -> null;
      };
   }

   private static Field[] fields(Class<?> c) {
      Field[] f = FIELDS.get(c);
      if (f == null) {
         ArrayList<Field> l = new ArrayList<>();
         for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field x : k.getDeclaredFields()) {
               if (Modifier.isStatic(x.getModifiers())) {
                  continue;
               }
               try {
                  x.setAccessible(true);
                  l.add(x);
               } catch (Throwable t) {
                  // a field we may not read is left out of the signature
               }
            }
         }
         f = l.toArray(new Field[0]);
         FIELDS.put(c, f);
      }
      return f;
   }

   private static long value(Field f, Object o) {
      try {
         Class<?> t = f.getType();
         if (t == int.class) {
            return f.getInt(o);
         } else if (t == float.class) {
            return Float.floatToRawIntBits(f.getFloat(o));
         } else if (t == boolean.class) {
            return f.getBoolean(o) ? 1L : 0L;
         } else if (t == long.class) {
            return f.getLong(o);
         } else if (t == double.class) {
            return Double.doubleToRawLongBits(f.getDouble(o));
         } else if (t == short.class) {
            return f.getShort(o);
         } else if (t == byte.class) {
            return f.getByte(o);
         } else if (t == char.class) {
            return f.getChar(o);
         }
         Object v = f.get(o);
         if (v == null) {
            return 0L;
         }
         if (v instanceof String s) {
            return s.hashCode() | 1L << 61;
         } else if (v instanceof Number n) {
            return Double.doubleToRawLongBits(n.doubleValue());
         } else if (v instanceof Boolean b) {
            return b ? 3L : 2L;
         }
         long h = System.identityHashCode(v);
         if (v instanceof java.util.Collection<?> c) {
            h = h * 31L + c.size();
         } else if (v instanceof java.util.Map<?, ?> m) {
            h = h * 31L + m.size();
         }
         return h | 1L << 62;
      } catch (Throwable t) {
         return -1L;
      }
   }

   private static void listBefore(String key) {
      List<?>[] lists = listsOf(key);
      if (lists == null) {
         return;
      }
      int n = 0;
      for (List<?> l : lists) {
         n += l.size();
      }
      if (snapObj.length < n) {
         snapObj = new Object[n + 64];
         snapVal = new long[n + 64][];
      }
      HashMap<Class<?>, ClassStat> stats = LISTS.computeIfAbsent(key, k -> new HashMap<>());
      int i = 0;
      for (List<?> l : lists) {
         for (int j = 0, m = l.size(); j < m; j++) {
            Object o = l.get(j);
            if (o == null) {
               continue;
            }
            Field[] fs = fields(o.getClass());
            long[] v = new long[fs.length];
            for (int k = 0; k < fs.length; k++) {
               v[k] = value(fs[k], o);
            }
            snapObj[i] = o;
            snapVal[i++] = v;
            stats.computeIfAbsent(o.getClass(), c -> new ClassStat()).present++;
         }
      }
      snapN = i;
      snapKey = key;
      stats.computeIfAbsent(WorldCensus.class, c -> new ClassStat()).present++; // the number of sampled frames of this list
   }

   private static void listAfter(String key) {
      if (snapKey == null || !snapKey.equals(key)) {
         return;
      }
      snapKey = null;
      HashMap<Class<?>, ClassStat> stats = LISTS.get(key);
      for (int i = 0; i < snapN; i++) {
         Object o = snapObj[i];
         long[] before = snapVal[i];
         snapObj[i] = null;
         snapVal[i] = null;
         Field[] fs = fields(o.getClass());
         ClassStat s = stats.get(o.getClass());
         s.ticks++;
         boolean any = false;
         for (int k = 0; k < fs.length; k++) {
            if (value(fs[k], o) != before[k]) {
               any = true;
               s.changed.computeIfAbsent(fs[k].getName(), x -> new long[1])[0]++;
            }
         }
         if (!any) {
            s.noop++;
         }
      }
      snapN = 0;
   }

   // ---- what one call of the disabled profiler costs ----

   private static double[] bench() {
      double[] r = new double[9];
      if (!game()) {
         return r;
      }
      benching = true;
      try {
         zombie.core.profiling.PerformanceProfileProbe probe = new zombie.core.profiling.PerformanceProfileProbe("pzoptWorldCensusBench");
         final int n = 2_000_000;
         long sink = 0L;
         for (int round = 0; round < 6; round++) { // the first rounds warm the JIT up, the best of the rest counts
            long t0 = System.nanoTime();
            for (int i = 0; i < n; i++) {
               zombie.GameProfiler.ProfileArea a = zombie.GameProfiler.getInstance().profile("pzoptWorldCensusBench");
               if (a != null) {
                  a.close();
                  sink++;
               }
            }
            long t1 = System.nanoTime();
            for (int i = 0; i < n; i++) {
               zombie.core.profiling.AbstractPerformanceProfileProbe p = probe.profile();
               p.close();
            }
            long t2 = System.nanoTime();
            for (int i = 0; i < n; i++) {
               if (zombie.GameProfiler.getInstance() == null) {
                  sink++;
               }
            }
            long t3 = System.nanoTime();
            for (int i = 0; i < n; i++) {
               sink += System.identityHashCode(probe) & 1; // a floor: the loop with a cheap intrinsic
            }
            long t4 = System.nanoTime();
            if (round >= 2) {
               double a = (t1 - t0) / (double)n, b = (t2 - t1) / (double)n, c = (t3 - t2) / (double)n, d = (t4 - t3) / (double)n;
               r[0] = r[0] == 0.0 ? a : Math.min(r[0], a);
               r[1] = r[1] == 0.0 ? b : Math.min(r[1], b);
               r[2] = r[2] == 0.0 ? c : Math.min(r[2], c);
               r[3] = r[3] == 0.0 ? d : Math.min(r[3], d);
            }
         }
         // profilerOffSkip both ways with the product code: GtAb's phase forced on (key path) and off (stock path); meaningful
         // when the run alternates profilerOffSkip (devGtAlternateKeys), else both loops take the same path
         boolean o1 = GtAb.offPhase1(), o2 = GtAb.offPhase2();
         try {
            for (int round = 0; round < 6; round++) {
               GtAb.benchPhase(false, false);
               long t0 = System.nanoTime();
               for (int i = 0; i < n; i++) {
                  zombie.core.profiling.AbstractPerformanceProfileProbe p = probe.profile();
                  p.close();
               }
               GtAb.benchPhase(true, true);
               long t1 = System.nanoTime();
               for (int i = 0; i < n; i++) {
                  zombie.core.profiling.AbstractPerformanceProfileProbe p = probe.profile();
                  p.close();
               }
               long t2 = System.nanoTime();
               if (round >= 2) {
                  double a = (t1 - t0) / (double)n, b = (t2 - t1) / (double)n;
                  r[4] = r[4] == 0.0 ? a : Math.min(r[4], a);
                  r[5] = r[5] == 0.0 ? b : Math.min(r[5], b);
               }
            }
         } finally {
            GtAb.benchPhase(o1, o2);
         }
         // checkLightsSet: one stale sweep over the cell's lamp list (each lamp asked once, as when the native holds them all)
         zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.currentCell;
         if (cell != null) {
            java.util.Stack<zombie.iso.IsoLightSource> lights = cell.getLamppostPositions();
            int lamps = lights.size();
            r[8] = lamps;
            final int passes = 2000;
            for (int round = 0; round < 6; round++) {
               long t0 = System.nanoTime();
               for (int k = 0; k < passes; k++) {
                  for (int i = 0; i < lamps; i++) {
                     if (!lights.contains(lights.get(i))) {
                        sink++;
                     }
                  }
               }
               long t1 = System.nanoTime();
               for (int k = 0; k < passes; k++) {
                  WorldPoll.fillLights(lights);
                  for (int i = 0; i < lamps; i++) {
                     if (!WorldPoll.inLights(lights.get(i), lights)) {
                        sink++;
                     }
                  }
               }
               long t2 = System.nanoTime();
               if (round >= 2) {
                  double a = (t1 - t0) / 1e3 / passes, b = (t2 - t1) / 1e3 / passes;
                  r[6] = r[6] == 0.0 ? a : Math.min(r[6], a);
                  r[7] = r[7] == 0.0 ? b : Math.min(r[7], b);
               }
            }
         }
         if (sink == 42L) {
            Log.info("world census bench sink " + sink);
         }
      } finally {
         benching = false;
      }
      return r;
   }

   private static String benchLine(double[] b) {
      return String.format(java.util.Locale.ROOT, "bench ns per call, game thread: getInstance().profile(key) %.2f | probe.profile()+close() %.2f | getInstance() %.2f | loop floor %.2f\n"
         + "bench profilerOffSkip ns per probe start+end: phase on %.2f | phase off (stock) %.2f\n"
         + "bench checkLightsSet us per stale sweep over %.0f lamps: contains (stock) %.2f | identity set %.2f\n", b[0], b[1], b[2], b[3], b[4], b[5], b[8], b[6], b[7]);
   }

   /** Harness.writeSummary: pzopt-worldcensus.out. */
   public static void write(java.io.File dir) {
      if (!ON) {
         if (Config.DEV_PROFILER_BENCH) { // without the census the profiler's code is the players' code
            double[] b = bench();
            try {
               java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-profbench.out").toPath(), benchLine(b));
            } catch (java.io.IOException e) {
               Log.warn("profiler bench: " + e);
            }
         }
         return;
      }
      if (!routeOn) {
         return;
      }
      routeOn = false;
      long f = Math.max(1L, frames);
      double secs = (System.nanoTime() - routeStartNs) / 1e9;
      StringBuilder sb = new StringBuilder(1 << 14);
      sb.append("# devWorldCensus: route window, frames ").append(frames).append(", seconds ").append(String.format(java.util.Locale.ROOT, "%.2f", secs)).append(", unbalanced ").append(unbalanced).append('\n');
      sb.append("# area <key> | parent | calls/frame | incl us/frame | self us/frame | us/call | max us | objects/frame\n");
      ArrayList<Area> sorted = new ArrayList<>(ORDER);
      sorted.sort((x, y) -> Long.compare(y.ns, x.ns));
      for (Area a : sorted) {
         if (a.calls == 0L) {
            continue;
         }
         sb.append(String.format(java.util.Locale.ROOT, "area %s | %s | %.3f | %.2f | %.2f | %.2f | %.1f | %.2f\n", a.key, a.parent, a.calls / (double)f, a.ns / 1e3 / f,
            (a.ns - a.childNs) / 1e3 / f, a.ns / 1e3 / a.calls, a.maxNs / 1e3, a.count / (double)f));
      }
      sb.append("# list <area> | class | mean on list | sampled ticks | no-op ticks | changed fields (ticks)\n");
      for (var e : LISTS.entrySet()) {
         ClassStat frameStat = e.getValue().get(WorldCensus.class);
         long sampled = frameStat == null ? 1L : Math.max(1L, frameStat.present);
         for (var c : e.getValue().entrySet()) {
            if (c.getKey() == WorldCensus.class) {
               sb.append("list ").append(e.getKey()).append(" | (sampled frames) | ").append(sampled).append('\n');
               continue;
            }
            ClassStat s = c.getValue();
            sb.append(String.format(java.util.Locale.ROOT, "list %s | %s | %.2f | %d | %d |", e.getKey(), c.getKey().getName(), s.present / (double)sampled, s.ticks, s.noop));
            ArrayList<java.util.Map.Entry<String, long[]>> ch = new ArrayList<>(s.changed.entrySet());
            ch.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
            for (int i = 0; i < ch.size() && i < 12; i++) {
               sb.append(' ').append(ch.get(i).getKey()).append(':').append(ch.get(i).getValue()[0]);
            }
            sb.append('\n');
         }
      }
      sb.append("# profiler off: calls per frame (game thread | other threads)\n");
      sb.append(String.format(java.util.Locale.ROOT, "prof getInstance | %.1f | %.1f\n", gtGetInstance / (double)f, OTHER_GET_INSTANCE.sum() / (double)f));
      sb.append(String.format(java.util.Locale.ROOT, "prof isRunning | %.1f | %.1f\n", gtIsRunning / (double)f, OTHER_IS_RUNNING.sum() / (double)f));
      sb.append(String.format(java.util.Locale.ROOT, "prof isValidThread | %.1f | %.1f\n", gtIsValidThread / (double)f, OTHER_IS_VALID.sum() / (double)f));
      sb.append(String.format(java.util.Locale.ROOT, "prof profile(String) | %.1f | %.1f\n", gtProfile / (double)f, OTHER_PROFILE.sum() / (double)f));
      if (Config.DEV_PROFILER_BENCH) {
         sb.append("# with the census on, the census's own counters are inside these calls\n").append(benchLine(bench()));
      }
      try {
         java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-worldcensus.out").toPath(), sb.toString());
      } catch (java.io.IOException e) {
         Log.warn("world census: " + e);
      }
   }
}
