package pzopt;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.luaj.kahluafork.compiler.LexState;
import se.krka.kahlua.vm.ChunkOrigin;
import se.krka.kahlua.vm.Prototype;
import zombie.ZomboidFileSystem;

/**
 * Compiles every Lua file of the game and the active mods on a thread pool
 * during boot, so the serial loads (LoadDirBase at boot, the server Lua at
 * Continue, the map objects.lua files of OnLoadMapZones) get their
 * prototypes from a cache instead of compiling one file at a time
 * (docs/plan-instant-load.md, B4).
 *
 * Exactness: the compiler (org.luaj.kahluafork LexState/FuncState) has no
 * mutable static state; since Build 42.23 each prototype carries the chunk's
 * ChunkOrigin (file name, path, mod id), which the workers leave at NONE and
 * the lookup stamps with the origin of the load that takes the prototype. A
 * prototype is looked up by chunk name plus a SHA-256 of the exact character
 * sequence the game's reader yields (UTF-8 decode of the file), so a changed
 * or unknown file simply compiles as stock. Prototypes are immutable once
 * built, so sharing one between the cache and a closure is safe.
 */
public final class LuaPrecompiler {
   private static final ConcurrentHashMap<String, Future<Prototype>> cache = new ConcurrentHashMap<>();
   private static volatile boolean started;
   private static final AtomicInteger hits = new AtomicInteger();
   private static final AtomicInteger misses = new AtomicInteger();
   private static final AtomicInteger compiled = new AtomicInteger();
   private static final AtomicInteger failed = new AtomicInteger();

   private LuaPrecompiler() {
   }

   public static boolean enabled() {
      return Config.LUA_PRECOMPILE && Overrides.enabled();
   }

   /** Call once the mod list is known (after ZomboidFileSystem.loadModPackFiles). Returns at once. */
   public static synchronized void start() {
      if (!enabled() || started) {
         return;
      }
      started = true;
      long t0 = System.nanoTime();
      List<String> files = new ArrayList<>();
      for (String sub : new String[]{"shared", "client", "server"}) {
         collect("media/lua/" + sub, files);
      }
      collect("media/maps", files); // objects.lua of every map, loaded by OnLoadMapZones at Continue
      int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 2);
      ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
         Thread t = new Thread(r, "pzopt-lua-precompile");
         t.setDaemon(true);
         t.setPriority(Thread.NORM_PRIORITY - 1);
         return t;
      });
      for (String relPath : files) {
         String abs = ZomboidFileSystem.instance.getString(relPath).replace("\\", "/");
         String name = abs.substring(abs.lastIndexOf('/') + 1);
         // the key needs the content, which needs the file read; the read happens on the worker too, so the
         // entry is registered under a provisional key and re-keyed when known (see compileOne)
         pool.submit(() -> compileOne(abs, name));
      }
      pool.shutdown();
      Log.info("lua precompile: " + files.size() + " files queued on " + threads + " threads ("
            + (System.nanoTime() - t0) / 1_000_000 + " ms to list)");
   }

   private static void collect(String relDir, List<String> out) {
      try {
         String[] found = ZomboidFileSystem.instance.resolveAllFiles(relDir, f -> f.getName().toLowerCase().endsWith(".lua"), true);
         for (String f : found) {
            out.add(f);
         }
      } catch (Throwable t) {
         Log.warn("lua precompile: listing " + relDir + ": " + t);
      }
   }

   private static void compileOne(String abs, String name) {
      try {
         String content = readAll(abs);
         String key = key(name, content);
         if (cache.containsKey(key)) {
            return;
         }
         java.util.concurrent.FutureTask<Prototype> task = new java.util.concurrent.FutureTask<>(() -> {
            StringReader reader = new StringReader(content);
            Prototype p = LexState.compile(reader.read(), reader, name, null, ChunkOrigin.NONE);
            compiled.incrementAndGet();
            return p;
         });
         if (cache.putIfAbsent(key, task) == null) {
            task.run();
         }
      } catch (Throwable t) {
         failed.incrementAndGet();
         if (failed.get() <= 5) {
            Log.warn("lua precompile: " + abs + ": " + t);
         }
      }
   }

   /** The exact characters the game's own reader produces for this file. */
   private static String readAll(String abs) throws Exception {
      try (Reader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(abs)), StandardCharsets.UTF_8))) {
         StringBuilder sb = new StringBuilder(1 << 14);
         char[] buf = new char[1 << 14];
         int n;
         while ((n = r.read(buf)) > 0) {
            sb.append(buf, 0, n);
         }
         return sb.toString();
      }
   }

   /** Build 42.23: every prototype of a chunk carries the load's ChunkOrigin (file, path, mod id) as the compiler would set it. */
   private static void stamp(Prototype p, ChunkOrigin origin) {
      p.origin = origin;
      if (p.prototypes != null) {
         for (Prototype child : p.prototypes) {
            if (child != null) {
               stamp(child, origin);
            }
         }
      }
   }

   private static String key(String name, String content) {
      // pzopt: two independent 64-bit hashes over the chars (was SHA-256 over a UTF-16 copy: 0.06 s at Continue alone,
      // the map objects.lua files are megabytes); name and length are part of the key as before
      long h1 = 0xcbf29ce484222325L;
      long h2 = 0x9e3779b97f4a7c15L;
      for (int i = 0, n = content.length(); i < n; i++) {
         char c = content.charAt(i);
         h1 = (h1 ^ c) * 0x100000001b3L;
         h2 = (h2 + c) * 0xff51afd7ed558ccdL;
         h2 ^= h2 >>> 29;
      }
      return name + '|' + content.length() + '|' + Long.toHexString(h1) + Long.toHexString(h2);
   }

   /**
    * The cached prototype for this chunk, or null (not precompiled, still compiling, or failed): the caller then
    * compiles as stock. Called by the LuaCompiler override with the whole file already read.
    */
   public static Prototype lookup(String name, String content, ChunkOrigin origin) {
      if (!started) {
         return null;
      }
      try {
         Future<Prototype> f = cache.get(key(name, content));
         if (f != null && f.isDone()) {
            Prototype p = f.get();
            // Build 42.23: the origin decides whether the chunk's functions count as a mod's (LuaManager.areModCallersAllowed).
            // The first load stamps its origin; a second load of the same characters under another origin (two mods
            // shipping one library file) compiles as stock instead of sharing, so no closure ever shows another file's origin.
            synchronized (p) {
               if (p.origin == ChunkOrigin.NONE && origin != null) {
                  stamp(p, origin);
               } else if (p.origin != origin && !p.origin.equals(origin)) {
                  misses.incrementAndGet();
                  return null;
               }
            }
            hits.incrementAndGet();
            return p;
         }
      } catch (Throwable t) {
         // a failed precompile: stock compile reports the error itself
      }
      misses.incrementAndGet();
      return null;
   }

   public static String stats() {
      return "lua precompile: compiled=" + compiled.get() + " failed=" + failed.get() + " hits=" + hits.get() + " misses=" + misses.get();
   }
}
