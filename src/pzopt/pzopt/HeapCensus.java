package pzopt;

import java.io.File;
import java.io.FileWriter;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import zombie.ZomboidFileSystem;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

/**
 * dev (mc-ferrite census): what stays alive. At fixed points of a harness run ({@code devHeapCensus=preworld,worldready,
 * routestart,routeend} or {@code all}) writes {@code pzopt-heap-<point>.out}: the memory pools after a full collection, the
 * process's resident memory, the loaded world's counts (chunks, squares, objects, list sizes, property-container sharing
 * potential) and the JVM's class histogram (GC.class_histogram through the DiagnosticCommand MBean, which forces a full
 * GC: never in a timed run). {@code pzopt-heapfields-<point>.out}: per field of IsoGridSquare / IsoObject, how many loaded
 * instances hold the default (null, zero, empty), for the layout and shared-empty techniques. {@code devHeapDump=<point>=
 * <absolute path>} writes a live-object heap dump there (several GB: analyse it in a queue job, then delete it).
 */
public final class HeapCensus {
   private static final String POINTS = Config.DEV_HEAP_CENSUS;
   private static final String DUMP = Config.DEV_HEAP_DUMP;
   private static final HashSet<String> done = new HashSet<>();

   private HeapCensus() {
   }

   public static boolean on() {
      return !POINTS.isEmpty() || !DUMP.isEmpty();
   }

   private static boolean wants(String point) {
      if (POINTS.isEmpty()) {
         return false;
      }
      if ("all".equals(POINTS)) {
         return true;
      }
      for (String p : POINTS.split(",")) {
         if (p.trim().equals(point)) {
            return true;
         }
      }
      return false;
   }

   /** Called on the game thread at a route point; each point is taken once. */
   public static void at(String point) {
      if (!on()) {
         return;
      }
      synchronized (done) {
         if (!done.add(point)) {
            return;
         }
      }
      long t0 = System.nanoTime();
      try {
         File dir = new File(ZomboidFileSystem.instance.getCacheDir());
         if (wants(point)) {
            StringBuilder sb = new StringBuilder(1 << 20);
            sb.append("point=").append(point).append('\n');
            sb.append("epoch_ms=").append(System.currentTimeMillis()).append('\n');
            memory(sb, "before_gc");
            String histo = histogram();
            memory(sb, "after_gc");
            StringBuilder fields = new StringBuilder(1 << 16);
            try {
               world(sb, fields);
            } catch (Throwable t) {
               sb.append("world_census_error=").append(t).append('\n');
               Log.warn("heap census: world walk: " + t);
            }
            sb.append("ferrite.keyframe_share=").append(KeyframeShare.ON).append(' ').append(KeyframeShare.summary()).append('\n');
            sb.append("ferrite.slot_keys=").append(StringShare.SLOT_KEYS).append(' ').append(StringShare.summary()).append('\n');
            sb.append("== histogram ==\n").append(histo);
            write(new File(dir, "pzopt-heap-" + point + ".out"), sb);
            if (fields.length() > 0) {
               write(new File(dir, "pzopt-heapfields-" + point + ".out"), fields);
            }
         }
         if (DUMP.startsWith(point + "=")) {
            String path = DUMP.substring(point.length() + 1).trim();
            File f = new File(path);
            if (f.getParentFile() != null) {
               f.getParentFile().mkdirs();
            }
            f.delete();
            ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean.class).dumpHeap(path, true);
            Log.info("heap census: dump " + path + " " + f.length() / (1024 * 1024) + " MB");
         }
      } catch (Throwable t) {
         Log.warn("heap census " + point + ": " + t);
      }
      Log.info(String.format(Locale.ROOT, "heap census: %s took %.1f s", point, (System.nanoTime() - t0) / 1e9));
   }

   private static void write(File f, CharSequence text) throws java.io.IOException {
      try (FileWriter w = new FileWriter(f)) {
         w.append(text);
      }
   }

   private static String histogram() throws Exception {
      Object out = ManagementFactory.getPlatformMBeanServer().invoke(
            new javax.management.ObjectName("com.sun.management:type=DiagnosticCommand"), "gcClassHistogram",
            new Object[] {new String[0]}, new String[] {String[].class.getName()});
      return String.valueOf(out);
   }

   private static void memory(StringBuilder sb, String tag) {
      MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
      MemoryUsage non = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
      sb.append(tag).append(".heap_used_mb=").append(mb(heap.getUsed())).append('\n');
      sb.append(tag).append(".heap_committed_mb=").append(mb(heap.getCommitted())).append('\n');
      sb.append(tag).append(".heap_max_mb=").append(mb(heap.getMax())).append('\n');
      sb.append(tag).append(".nonheap_used_mb=").append(mb(non.getUsed())).append('\n');
      for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
         MemoryUsage u = p.getUsage();
         if (u != null) {
            sb.append(tag).append(".pool.").append(p.getName().replace(' ', '_')).append("_mb=").append(mb(u.getUsed())).append('\n');
         }
      }
      for (BufferPoolMXBean b : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
         sb.append(tag).append(".buffers.").append(b.getName().replace(' ', '_')).append("_mb=").append(mb(b.getMemoryUsed()))
               .append(" count=").append(b.getCount()).append('\n');
      }
      for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) {
         sb.append(tag).append(".gc.").append(g.getName().replace(' ', '_')).append("=").append(g.getCollectionCount())
               .append(" ms=").append(g.getCollectionTime()).append('\n');
      }
      try {
         for (String line : Files.readAllLines(new File("/proc/self/status").toPath())) {
            if (line.startsWith("VmRSS") || line.startsWith("RssAnon") || line.startsWith("RssFile") || line.startsWith("RssShmem")
                  || line.startsWith("VmHWM") || line.startsWith("VmSize") || line.startsWith("VmSwap")) {
               sb.append(tag).append(".proc.").append(line.replaceAll("\\s+", " ")).append('\n');
            }
         }
      } catch (Throwable t) {
         // not Linux
      }
   }

   private static String mb(long bytes) {
      return String.format(Locale.ROOT, "%.1f", bytes / (1024.0 * 1024.0));
   }

   // ---- the loaded world ----

   private static final class Key {
      final long[] k;
      final int h;

      Key(long[] src, int n) {
         this.k = Arrays.copyOf(src, n);
         this.h = Arrays.hashCode(this.k);
      }

      @Override
      public int hashCode() {
         return this.h;
      }

      @Override
      public boolean equals(Object o) {
         return o instanceof Key other && Arrays.equals(this.k, other.k);
      }
   }

   private static void world(StringBuilder sb, StringBuilder fieldsOut) {
      IsoWorld world = IsoWorld.instance;
      IsoCell cell = world == null ? null : world.currentCell;
      ArrayList<IsoGridSquare> squares = new ArrayList<>(1 << 18);
      ArrayList<IsoObject> objects = new ArrayList<>(1 << 20);
      int chunks = 0;
      int levels = 0;
      if (cell != null && cell.chunkMap[0] != null) {
         IsoChunkMap map = cell.chunkMap[0];
         IsoChunk[] cs = map.getChunks();
         IdentityHashMap<IsoChunk, Boolean> seen = new IdentityHashMap<>();
         for (IsoChunk c : cs) {
            if (c == null || seen.put(c, Boolean.TRUE) != null) {
               continue;
            }
            chunks++;
            IsoGridSquare[][] sq = c.squares;
            if (sq == null) {
               continue;
            }
            for (IsoGridSquare[] level : sq) {
               if (level == null) {
                  continue;
               }
               boolean any = false;
               for (IsoGridSquare s : level) {
                  if (s != null) {
                     any = true;
                     squares.add(s);
                     List<IsoObject> os = s.getObjects();
                     for (int i = 0; i < os.size(); i++) {
                        objects.add(os.get(i));
                     }
                  }
               }
               if (any) {
                  levels++;
               }
            }
         }
         sb.append("world.chunk_grid_width=").append(IsoChunkMap.chunkGridWidth).append('\n');
      }
      sb.append("world.chunks=").append(chunks).append('\n');
      sb.append("world.chunk_levels_with_squares=").append(levels).append('\n');
      sb.append("world.squares=").append(squares.size()).append('\n');
      sb.append("world.objects=").append(objects.size()).append('\n');
      // list sizes per square
      int[] objHist = new int[10];
      long special = 0, moving = 0, staticMoving = 0, worldObj = 0;
      int specialEmpty = 0, movingEmpty = 0, staticEmpty = 0, worldEmpty = 0;
      // property containers of squares: sizes, capacities, distinct contents
      int[] propSize = new int[12];
      HashMap<Integer, int[]> propCap = new HashMap<>();
      HashMap<Key, int[]> distinct = new HashMap<>();
      long[] scratch = new long[600];
      long propSlots = 0;
      for (IsoGridSquare s : squares) {
         objHist[Math.min(9, s.getObjects().size())]++;
         int n = s.getSpecialObjects().size();
         special += n;
         if (n == 0) specialEmpty++;
         n = s.getMovingObjects().size();
         moving += n;
         if (n == 0) movingEmpty++;
         n = s.getStaticMovingObjects().size();
         staticMoving += n;
         if (n == 0) staticEmpty++;
         n = s.getWorldObjects().size();
         worldObj += n;
         if (n == 0) worldEmpty++;
         PropertyContainer p = s.getProperties();
         propSize[Math.min(11, p.size())]++;
         propCap.computeIfAbsent(p.capacity(), k -> new int[1])[0]++;
         propSlots += p.capacity();
         int len = p.pzoptKey(scratch, 0);
         if (len >= 0) {
            distinct.computeIfAbsent(new Key(scratch, len), k -> new int[1])[0]++;
         }
      }
      sb.append("squares.objects_per_square_hist(0..9+)=").append(Arrays.toString(objHist)).append('\n');
      sb.append("squares.special_objects=").append(special).append(" empty_lists=").append(specialEmpty).append('\n');
      sb.append("squares.moving_objects=").append(moving).append(" empty_lists=").append(movingEmpty).append('\n');
      sb.append("squares.static_moving_objects=").append(staticMoving).append(" empty_lists=").append(staticEmpty).append('\n');
      sb.append("squares.world_objects=").append(worldObj).append(" empty_lists=").append(worldEmpty).append('\n');
      sb.append("squares.properties_size_hist(0..11+)=").append(Arrays.toString(propSize)).append('\n');
      sb.append("squares.properties_capacity=").append(capText(propCap)).append(" slots_total=").append(propSlots).append('\n');
      sb.append("squares.properties_distinct_contents=").append(distinct.size()).append(" of ").append(squares.size()).append('\n');
      sb.append("squares.properties_top_shared=").append(topShares(distinct)).append('\n');
      // property containers of sprites
      IdentityHashMap<IsoSprite, Boolean> sprites = new IdentityHashMap<>();
      for (IsoSprite sp : IsoSpriteManager.instance.namedMap.values()) {
         sprites.put(sp, Boolean.TRUE);
      }
      for (Object sp : IsoSpriteManager.instance.intMap.values()) {
         if (sp instanceof IsoSprite s) {
            sprites.put(s, Boolean.TRUE);
         }
      }
      int[] spSize = new int[12];
      HashMap<Integer, int[]> spCap = new HashMap<>();
      HashMap<Key, int[]> spDistinct = new HashMap<>();
      long spSlots = 0;
      for (IsoSprite sp : sprites.keySet()) {
         PropertyContainer p = sp.getProperties();
         if (p == null) {
            continue;
         }
         spSize[Math.min(11, p.size())]++;
         spCap.computeIfAbsent(p.capacity(), k -> new int[1])[0]++;
         spSlots += p.capacity();
         int len = p.pzoptKey(scratch, 0);
         if (len >= 0) {
            spDistinct.computeIfAbsent(new Key(scratch, len), k -> new int[1])[0]++;
         }
      }
      sb.append("sprites.count=").append(sprites.size()).append(" named=").append(IsoSpriteManager.instance.namedMap.size())
            .append(" int=").append(IsoSpriteManager.instance.intMap.size()).append('\n');
      sb.append("sprites.properties_size_hist(0..11+)=").append(Arrays.toString(spSize)).append('\n');
      sb.append("sprites.properties_capacity=").append(capText(spCap)).append(" slots_total=").append(spSlots).append('\n');
      sb.append("sprites.properties_distinct_contents=").append(spDistinct.size()).append(" of ").append(sprites.size()).append('\n');
      // objects by exact class
      HashMap<Class<?>, int[]> byClass = new HashMap<>();
      for (IsoObject o : objects) {
         byClass.computeIfAbsent(o.getClass(), k -> new int[1])[0]++;
      }
      ArrayList<Map.Entry<Class<?>, int[]>> cl = new ArrayList<>(byClass.entrySet());
      cl.sort((a, b) -> b.getValue()[0] - a.getValue()[0]);
      sb.append("objects.by_class=");
      for (int i = 0; i < Math.min(30, cl.size()); i++) {
         sb.append(cl.get(i).getKey().getSimpleName()).append(':').append(cl.get(i).getValue()[0]).append(' ');
      }
      sb.append('\n');
      fieldCensus(fieldsOut, IsoGridSquare.class, squares);
      fieldCensus(fieldsOut, IsoObject.class, objects);
      fieldCensus(fieldsOut, IsoSprite.class, new ArrayList<>(sprites.keySet()));
   }

   private static String capText(HashMap<Integer, int[]> caps) {
      ArrayList<Integer> keys = new ArrayList<>(caps.keySet());
      keys.sort(null);
      StringBuilder sb = new StringBuilder();
      for (Integer k : keys) {
         sb.append(k).append(':').append(caps.get(k)[0]).append(' ');
      }
      return sb.toString().trim();
   }

   private static String topShares(HashMap<Key, int[]> distinct) {
      ArrayList<int[]> counts = new ArrayList<>(distinct.values());
      counts.sort((a, b) -> b[0] - a[0]);
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < Math.min(12, counts.size()); i++) {
         sb.append(counts.get(i)[0]).append(' ');
      }
      return sb.toString().trim();
   }

   // ---- per-field defaults over the loaded instances of a class (fields declared from base upward to Object) ----

   private static final int TOP = 12;

   private static final class FieldStat {
      final Field f;
      long nulls, zeros, emptyColl, collItems, emptyStr;
      final HashMap<Object, long[]> top = new HashMap<>(); // primitive values / small-array contents / array lengths
      long other;
      IdentityHashMap<Object, Boolean> ident = new IdentityHashMap<>();
      HashSet<String> strings; // String fields: distinct contents
      boolean identFull;

      FieldStat(Field f) {
         this.f = f;
      }

      void tally(Object key) {
         long[] c = this.top.get(key);
         if (c != null) {
            c[0]++;
         } else if (this.top.size() < 64) {
            this.top.put(key, new long[] {1});
         } else {
            this.other++;
         }
      }
   }

   private static void fieldCensus(StringBuilder out, Class<?> base, List<?> instances) {
      if (instances.isEmpty()) {
         return;
      }
      ArrayList<FieldStat> stats = new ArrayList<>();
      for (Class<?> c = base; c != null && c != Object.class; c = c.getSuperclass()) {
         for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
               continue;
            }
            try {
               f.setAccessible(true);
               stats.add(new FieldStat(f));
            } catch (Throwable t) {
               out.append("# cannot open ").append(f).append('\n');
            }
         }
      }
      for (Object o : instances) {
         for (FieldStat s : stats) {
            Object v;
            try {
               v = s.f.get(o);
            } catch (Throwable t) {
               continue;
            }
            Class<?> type = s.f.getType();
            if (type.isPrimitive()) {
               boolean zero = v instanceof Boolean b ? !b : v instanceof Character ch ? ch == 0 : ((Number)v).doubleValue() == 0.0;
               if (zero) {
                  s.zeros++;
               }
               s.tally(v);
            } else if (v == null) {
               s.nulls++;
            } else {
               if (!s.identFull) {
                  s.ident.put(v, Boolean.TRUE);
                  if (s.ident.size() > 2_000_000) {
                     s.identFull = true;
                  }
               }
               if (v instanceof Collection<?> col) {
                  if (col.isEmpty()) {
                     s.emptyColl++;
                  }
                  s.collItems += col.size();
               } else if (v instanceof Map<?, ?> m) {
                  if (m.isEmpty()) {
                     s.emptyColl++;
                  }
                  s.collItems += m.size();
               } else if (v instanceof String str) {
                  if (str.isEmpty()) {
                     s.emptyStr++;
                  }
                  if (s.strings == null) {
                     s.strings = new HashSet<>();
                  }
                  if (s.strings.size() < 2_000_000) {
                     s.strings.add(str);
                  }
               } else if (type.isArray()) {
                  int len = Array.getLength(v);
                  if (len <= 8) {
                     s.tally(arrayText(v, len));
                  } else {
                     s.tally("len=" + len);
                  }
               }
            }
         }
      }
      long n = instances.size();
      out.append("== ").append(base.getName()).append(" instances=").append(n).append(" ==\n");
      out.append("# field | type | declared in | default (null / zero) | distinct identities | notes\n");
      for (FieldStat s : stats) {
         Class<?> type = s.f.getType();
         out.append(s.f.getName()).append(" | ").append(type.getSimpleName()).append(" | ").append(s.f.getDeclaringClass().getSimpleName()).append(" | ");
         if (type.isPrimitive()) {
            out.append("zero=").append(s.zeros).append(" (").append(pct(s.zeros, n)).append(") | - | top ").append(topText(s, n));
         } else {
            out.append("null=").append(s.nulls).append(" (").append(pct(s.nulls, n)).append(") | ")
                  .append(s.identFull ? ">2000000" : String.valueOf(s.ident.size())).append(" | ");
            if (Collection.class.isAssignableFrom(type) || Map.class.isAssignableFrom(type) || s.emptyColl > 0 || s.collItems > 0) {
               out.append("empty=").append(s.emptyColl).append(" (").append(pct(s.emptyColl, n - s.nulls)).append(" of non-null) items=").append(s.collItems).append(' ');
            }
            if (s.strings != null) {
               out.append("distinct_contents=").append(s.strings.size()).append(" empty=").append(s.emptyStr).append(' ');
            }
            if (!s.top.isEmpty()) {
               out.append("contents ").append(topText(s, n - s.nulls));
            }
         }
         out.append('\n');
         s.ident = null;
         s.strings = null;
      }
   }

   private static String arrayText(Object arr, int len) {
      StringBuilder sb = new StringBuilder("[");
      for (int i = 0; i < len; i++) {
         Object e = Array.get(arr, i);
         if (i > 0) {
            sb.append(',');
         }
         sb.append(e == null ? "null" : e instanceof Number || e instanceof Boolean ? e.toString() : "obj");
      }
      return sb.append(']').toString();
   }

   private static String pct(long a, long n) {
      return n <= 0 ? "-" : String.format(Locale.ROOT, "%.1f%%", 100.0 * a / n);
   }

   private static String topText(FieldStat s, long n) {
      ArrayList<Map.Entry<Object, long[]>> e = new ArrayList<>(s.top.entrySet());
      e.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < Math.min(TOP, e.size()); i++) {
         sb.append(e.get(i).getKey()).append('=').append(pct(e.get(i).getValue()[0], n)).append(' ');
      }
      if (e.size() > TOP || s.other > 0) {
         sb.append("(+").append(e.size() - Math.min(TOP, e.size())).append(" more values, ").append(s.other).append(" untallied)");
      }
      return sb.toString().trim();
   }
}
