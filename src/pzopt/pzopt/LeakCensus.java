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
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * devLeakCensus=N (dev, 2026-12-11): every N seconds a line in {@code pzopt-leak.out}: the heap after the last collection
 * (what is alive, nothing forced), the heap in use, resident memory, direct buffers, classes and threads, and the size of
 * every collection on the watch list (the statics that only ever grow on paper: {@code scripts/leak-candidates.py} over the
 * game and over pzopt). A thread of its own reads the sizes without a lock: a count may be one off, never a crash.
 * {@code harness/leaktrend.py <run>} prints what grew. devLeakWatch= adds fields.
 */
public final class LeakCensus {
   /** Class.staticField[.field...]; a name that does not resolve is listed once at the top of the file. */
   static final String[] WATCH = {
      // the world's own population: the yardstick, these follow the place
      "zombie.iso.IsoWorld.instance.currentCell.objectList", "zombie.iso.IsoWorld.instance.currentCell.zombieList",
      "zombie.iso.IsoWorld.instance.currentCell.vehicles", "zombie.iso.IsoWorld.instance.currentCell.processIsoObject",
      "zombie.iso.IsoWorld.instance.currentCell.processItems", "zombie.iso.IsoWorld.instance.currentCell.staticUpdaterObjectList",
      "zombie.iso.IsoWorld.instance.currentCell.lamppostPositions", "zombie.iso.IsoWorld.instance.currentCell.roomList",
      "zombie.iso.IsoWorld.instance.currentCell.buildingList", "zombie.iso.IsoWorld.instance.currentCell.heatSources",
      // pools
      "zombie.iso.IsoChunkMap.chunkStore", "zombie.iso.IsoGridSquare.isoGridSquareCache", "zombie.VirtualZombieManager.instance.reusableZombies",
      // chunk textures: video memory
      "zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.chunks", "zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.toRecycle",
      "zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.sizeChunkStore", "zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.rcIndex",
      // game statics that grow on paper
      "zombie.core.physics.WorldSimulation.instance.physicsObjectMap", "zombie.core.textures.TextureCombiner.instance.fboPool",
      "zombie.core.textures.Texture.nullTextures", "zombie.tileDepth.TileDepthTextureAssignmentManager.instance.modData",
      "zombie.tileDepth.TileGeometryManager.instance.modData", "zombie.seams.SeamManager.instance.modData", "zombie.core.TransactionManager.lightweightData",
      "zombie.core.FishingAction.fishForPickUp", "zombie.popman.animal.AnimalInstanceManager.AnimalMap.idToObjectMap",
      "zombie.vehicles.VehiclesDB2.instance.main.usedIds", "zombie.Lua.LuaEventManager.EventMap", "zombie.core.skinnedmodel.ModelManager.instance.modelSlots",
      "zombie.SoundManager.ambientSoundEffects", "zombie.CollisionManager.instance.contactMap",
      // pzopt
      "pzopt.ChunkAo.INFOS", "pzopt.ChunkAo.PENDING", "pzopt.ChunkAo.COLUMNS", "pzopt.ChunkAo.CHUNK_TREES", "pzopt.ChunkAo.GL.entries", "pzopt.ChunkAo.residentHandles",
      "pzopt.BakeMips.capped", "pzopt.ReliefAux.STATES", "pzopt.Sway.BY_INDEX", "pzopt.LuaStreamDispatch.HANDLERS", "pzopt.LuaZombie.known", "pzopt.LuaEffects.PROTO_SETUPVAL",
      "pzopt.LuaEffects.FNS", "pzopt.UiRetained.tableMods", "pzopt.UiRetained.recs", "pzopt.AnimParallel.nodeSafe", "pzopt.DoorLight.OPENED", "pzopt.BloodWet.wetChunks",
      "pzopt.Stats.enqueued", "pzopt.HordeBatch.VAOS", "pzopt.HordeBatch.FORMAT_BY_MESH"};

   private static Thread thread;

   private LeakCensus() {
   }

   public static void start() {
      if (Config.DEV_LEAK_CENSUS <= 0 || thread != null) {
         return;
      }
      thread = new Thread(LeakCensus::run, "pzopt-leak-census");
      thread.setDaemon(true);
      thread.start();
   }

   private static void run() {
      List<Probe> probes = new ArrayList<>();
      File out = new File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-leak.out");
      long t0 = System.nanoTime();
      try (FileWriter w = new FileWriter(out)) {
         while (true) {
            Thread.sleep(Config.DEV_LEAK_CENSUS * 1000L);
            if (probes.isEmpty()) {
               if (zombie.iso.IsoWorld.instance == null || zombie.iso.IsoWorld.instance.currentCell == null) {
                  continue; // resolving a field initialises its class: not before the first world
               }
               for (String name : watch()) {
                  probes.add(new Probe(name));
               }
            }
            w.write(line((System.nanoTime() - t0) / 1e9, probes));
            w.flush();
         }
      } catch (InterruptedException e) {
         // quitting
      } catch (Throwable t) {
         Log.warn("leak census: " + t);
      }
   }

   static List<String> watch() {
      List<String> l = new ArrayList<>(List.of(WATCH));
      for (String s : Config.DEV_LEAK_WATCH.split("[,;]")) {
         if (!s.isBlank()) {
            l.add(s.trim());
         }
      }
      return l;
   }

   private static String line(double sec, List<Probe> probes) {
      StringBuilder sb = new StringBuilder(2048);
      sb.append(String.format(Locale.ROOT, "t=%.0f epoch_ms=%d", sec, System.currentTimeMillis()));
      long used = 0L, after = 0L;
      for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
         if (p.getType() == java.lang.management.MemoryType.HEAP) {
            MemoryUsage u = p.getUsage(), c = p.getCollectionUsage();
            used += u == null ? 0L : u.getUsed();
            after += c == null ? 0L : c.getUsed();
         }
      }
      long gcs = 0L;
      for (GarbageCollectorMXBean g : ManagementFactory.getGarbageCollectorMXBeans()) {
         gcs += Math.max(0L, g.getCollectionCount());
      }
      put(sb, "heap_after_gc_mb", after >> 20);
      put(sb, "heap_used_mb", used >> 20);
      put(sb, "gcs", gcs);
      for (BufferPoolMXBean b : ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class)) {
         put(sb, "buffers." + b.getName().replace(' ', '_') + "_kb", b.getMemoryUsed() >> 10);
         put(sb, "buffers." + b.getName().replace(' ', '_') + "_n", b.getCount());
      }
      put(sb, "classes", ManagementFactory.getClassLoadingMXBean().getLoadedClassCount());
      put(sb, "threads", ManagementFactory.getThreadMXBean().getThreadCount());
      put(sb, "rss_mb", rssMb());
      for (Probe p : probes) {
         long v = p.size();
         if (v >= 0L) {
            put(sb, p.name, v);
         } else if (!p.reported) {
            p.reported = true;
            sb.append(" unresolved:").append(p.name);
         }
      }
      return sb.append('\n').toString();
   }

   private static void put(StringBuilder sb, String k, long v) {
      sb.append(' ').append(k).append('=').append(v);
   }

   private static long rssMb() {
      try {
         for (String l : Files.readAllLines(new File("/proc/self/status").toPath())) {
            if (l.startsWith("VmRSS")) {
               return Long.parseLong(l.replaceAll("[^0-9]", "")) >> 10;
            }
         }
      } catch (Throwable t) {
         // not Linux
      }
      return 0L;
   }

   /** One watched field path, resolved at each reading (the objects in between are replaced at a world exit). */
   static final class Probe {
      final String name;
      boolean reported;
      private Class<?> owner;
      private String[] path;
      private final Map<String, Field> fields = new HashMap<>();

      Probe(String name) {
         this.name = name;
         String[] parts = name.split("\\.");
         for (int n = parts.length - 1; n > 0 && this.owner == null; n--) {
            try {
               this.owner = Class.forName(String.join(".", java.util.Arrays.copyOf(parts, n)), false, LeakCensus.class.getClassLoader());
               this.path = java.util.Arrays.copyOfRange(parts, n, parts.length);
            } catch (Throwable t) {
               // a shorter class name
            }
         }
      }

      /** Entries held, a number's value, 0 for null; -1: no such field. */
      long size() {
         try {
            Object o = null;
            Class<?> c = this.owner;
            for (String f : this.path == null ? new String[0] : this.path) {
               if (c == null) {
                  return 0L; // a null on the way
               }
               Field field = field(c, f);
               if (field == null || o == null && !Modifier.isStatic(field.getModifiers())) {
                  return -1L;
               }
               o = field.get(o);
               c = o == null ? null : o.getClass();
            }
            return this.path == null ? -1L : sizeOf(o);
         } catch (Throwable t) {
            return -1L;
         }
      }

      private Field field(Class<?> c, String n) {
         String k = c.getName() + '.' + n;
         if (!this.fields.containsKey(k)) {
            Field found = null;
            for (Class<?> k2 = c; k2 != null && found == null; k2 = k2.getSuperclass()) {
               try {
                  found = k2.getDeclaredField(n);
                  found.setAccessible(true);
               } catch (Throwable t) {
                  found = null;
               }
            }
            this.fields.put(k, found);
         }
         return this.fields.get(k);
      }
   }

   static long sizeOf(Object o) throws Exception {
      if (o == null) {
         return 0L;
      }
      if (o instanceof Number n) {
         return n.longValue();
      }
      if (o instanceof Map<?, ?> m) {
         long n = 0L;
         for (Object v : m.values().toArray()) { // a map of lists (a pool by size) counts what the lists hold
            n += v instanceof Collection<?> c ? c.size() : 1L;
         }
         return n;
      }
      if (o instanceof Collection<?> c) {
         return c.size();
      }
      if (o.getClass().isArray()) {
         if (o.getClass().getComponentType().isPrimitive()) {
            return Array.getLength(o);
         }
         long n = 0L;
         for (Object e : (Object[])o) {
            n += e == null ? 0L : 1L;
         }
         return n;
      }
      Method size = o.getClass().getMethod("size"); // Trove, PZArrayList
      size.setAccessible(true);
      return ((Number)size.invoke(o)).longValue();
   }

   /** For the test: the last value of each key of a census line. */
   static Map<String, Long> parse(String line) {
      Map<String, Long> m = new LinkedHashMap<>();
      for (String s : line.trim().split(" ")) {
         int i = s.indexOf('=');
         if (i > 0) {
            m.put(s.substring(0, i), Math.round(Double.parseDouble(s.substring(i + 1))));
         }
      }
      return m;
   }
}
