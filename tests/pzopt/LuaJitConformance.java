package pzopt;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import se.krka.kahlua.luaj.compiler.LuaCompiler;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * luaJit conformance corpus (gtw-lua, 2026-12-04; a tool, not a unit test: test.sh only runs *Test classes).
 *
 * <p>Compiles every function of a Lua corpus (the game's media/lua and the staged mods' Lua) and runs what can run
 * without the game in three headless Kahlua states in lockstep: two interpreter-only states (A1, A2: their agreement
 * marks a result deterministic) and one where every function of the corpus was compiled before its chunk ran (B). Each
 * file's chunk runs in game order (shared, client, server; a mod's files after the game's), {@code require} loads the
 * corpus file it names, {@code Events.X.Add} keeps the handler; then every function reachable from the globals (global
 * functions, functions of global tables called plain and with the table as self, the kept event handlers) is called
 * with no arguments. Each step's results, error messages, error reports and print output are described as in
 * LuaJitDiffTest; a step where A1 = A2 and B differs is a mismatch. A step that hangs (no progress for the timeout) is
 * abandoned with its three states and the corpus is loaded again in fresh states from the next step.
 *
 * <p>Usage: {@code java -Xss8m ... pzopt.LuaJitConformance <report> --game <media/lua> [--mods <mods dir> <id>...]}
 * (read-only on the corpus). luaJitExclude applies (an excluded function is not compiled and is counted).
 */
public class LuaJitConformance {
   static final long STEP_TIMEOUT_MS = Long.getLong("conf.timeoutMs", 15000);
   /** The live trio's number: an abandoned trio that comes back stops at its next step. */
   static volatile int generation;

   record Src(String origin, String rel, Path path, String modId) {
   }

   static final List<Src> files = new ArrayList<>();
   static final Map<String, Src> byModule = new HashMap<>();
   static final Set<String> blacklist = new HashSet<>();

   // ---- results
   static final Map<String, long[]> compileByOrigin = new TreeMap<>(); // origin -> {protos, compiled, refused, threw, excluded, parseFail files, files}
   static final Map<String, Integer> reasons = new TreeMap<>();
   static final Map<String, String> reasonExample = new TreeMap<>();
   static final Map<String, long[]> runByOrigin = new TreeMap<>(); // origin -> {chunk steps, chunk ok, calls, calls ok, nondet, mismatches, timeouts}
   static final List<String> mismatchLines = new ArrayList<>();
   static final AtomicLong steps = new AtomicLong();
   static volatile String current = "";
   static long hangs;
   /** Coverage: every function of the corpus (by origin, "describe" key) and those entered at least once in state A1. */
   static final Map<String, Set<String>> covAll = new TreeMap<>(), covRun = new TreeMap<>();
   static final List<String> addrLines = new ArrayList<>();

   static synchronized void scanCoverage(Trio tr) {
      for (Object[] e : new ArrayList<>(tr.a1Protos)) {
         Prototype p = (Prototype)e[0];
         String o = originGroupCov((String)e[1]);
         String k = e[1] + "|" + LuaJitCompiler.describe(p);
         covAll.computeIfAbsent(o, x -> new HashSet<>()).add(k);
         if (p.pzoptJitCount > 0) {
            covRun.computeIfAbsent(o, x -> new HashSet<>()).add(k);
         }
      }
   }

   static String originGroupCov(String o) {
      return o.startsWith("mod:") ? "mods (all)" : o;
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.luaJit", "true");
      System.setProperty("pzopt.luaJitThreshold", "1000000000");
      System.setProperty("pzopt.luaJitLoopThreshold", "1000000000");
      Path report = Path.of(args[0]);
      for (int i = 1; i < args.length; i++) {
         if (args[i].equals("--game")) {
            addRoot("game", Path.of(args[++i]), null);
         } else if (args[i].equals("--mods")) {
            Path mods = Path.of(args[++i]);
            while (i + 1 < args.length && !args[i + 1].startsWith("--")) {
               String id = args[++i];
               for (Path lua : modLuaDirs(mods.resolve(id))) {
                  addRoot("mod:" + id, lua, id);
               }
            }
         }
      }
      // the game picks a mod's file over the game's at the same path: require resolves to the last added
      System.out.println("conformance: " + files.size() + " files");
      int start = 0;
      long t0 = System.nanoTime();
      List<Target> targets = null;
      int targetStart = 0;
      while (true) {
         generation++;
         Trio trio = new Trio(generation);
         final int fs = start;
         final List<Target> tg = targets;
         final int ts = targetStart;
         Thread th = new Thread(null, () -> trio.runAll(fs, tg, ts), "conf", 64L << 20);
         th.setDaemon(true);
         th.start();
         long last = steps.get();
         long lastT = System.currentTimeMillis();
         while (th.isAlive()) {
            th.join(200);
            long s = steps.get();
            if (s != last) {
               last = s;
               lastT = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - lastT > STEP_TIMEOUT_MS) {
               break;
            }
         }
         if (!th.isAlive()) {
            break;
         }
         // a hang: abandon the trio (its thread keeps the states), blacklist the step, start again after it
         hangs++;
         String step = current;
         blacklist.add(step);
         run(trio.originOfCurrent)[6]++;
         scanCoverage(trio);
         System.out.println("conformance: step hung, abandoned: " + step);
         if (hangs > 40) {
            System.out.println("conformance: too many hangs, stopping");
            break;
         }
         if (trio.inCalls) {
            start = files.size(); // the files load again (no compile counting the second time), then the calls go on
            targets = trio.targets;
            targetStart = trio.targetIndex + 1;
         } else {
            start = trio.fileIndex + 1;
            targets = null;
            targetStart = 0;
         }
         // the next trio loads every file (they define the globals) but counts only from `start`
      }
      double secs = (System.nanoTime() - t0) / 1e9;
      write(report, secs);
      System.out.println("conformance: done in " + String.format(Locale.ROOT, "%.1f", secs) + " s -> " + report);
      System.exit(0);
   }

   static long[] comp(String origin) {
      return compileByOrigin.computeIfAbsent(originGroup(origin), k -> new long[7]);
   }

   static long[] run(String origin) {
      return runByOrigin.computeIfAbsent(originGroup(origin == null ? "?" : origin), k -> new long[7]);
   }

   static String originGroup(String o) {
      return o;
   }

   static List<Path> modLuaDirs(Path mod) throws Exception {
      List<Path> out = new ArrayList<>();
      Path common = mod.resolve("common/media/lua");
      if (Files.isDirectory(common)) {
         out.add(common);
      }
      Path best = null;
      String bestV = null;
      if (Files.isDirectory(mod)) {
         try (Stream<Path> s = Files.list(mod)) {
            for (Path d : (Iterable<Path>)s::iterator) {
               String n = d.getFileName().toString();
               if (n.startsWith("42") && Files.isDirectory(d.resolve("media/lua")) && (bestV == null || cmpVersion(n, bestV) > 0)) {
                  best = d;
                  bestV = n;
               }
            }
         }
      }
      if (best != null) {
         out.add(best.resolve("media/lua"));
      } else if (out.isEmpty() && Files.isDirectory(mod.resolve("media/lua"))) {
         out.add(mod.resolve("media/lua"));
      }
      return out;
   }

   static int cmpVersion(String a, String b) {
      String[] x = a.split("\\."), y = b.split("\\.");
      for (int i = 0; i < Math.max(x.length, y.length); i++) {
         int p = i < x.length ? parse(x[i]) : 0, q = i < y.length ? parse(y[i]) : 0;
         if (p != q) {
            return Integer.compare(p, q);
         }
      }
      return 0;
   }

   static int parse(String s) {
      try {
         return Integer.parseInt(s.replaceAll("[^0-9]", ""));
      } catch (NumberFormatException e) {
         return 0;
      }
   }

   static void addRoot(String origin, Path luaDir, String modId) throws Exception {
      for (String sub : new String[] {"shared", "client", "server"}) {
         Path d = luaDir.resolve(sub);
         if (!Files.isDirectory(d)) {
            continue;
         }
         List<Path> ps = new ArrayList<>();
         try (Stream<Path> s = Files.walk(d)) {
            s.filter(p -> p.toString().endsWith(".lua") && Files.isRegularFile(p)).forEach(ps::add);
         }
         ps.sort((p, q) -> d.relativize(p).toString().toLowerCase(Locale.ROOT).compareTo(d.relativize(q).toString().toLowerCase(Locale.ROOT)));
         for (Path p : ps) {
            String rel = d.relativize(p).toString().replace('\\', '/');
            String origin2 = origin.equals("game") && rel.toLowerCase(Locale.ROOT).startsWith("pzopt/") ? "pzopt" : origin;
            Src src = new Src(origin2, sub + "/" + rel, p, modId);
            files.add(src);
            byModule.put(rel.substring(0, rel.length() - 4).toLowerCase(Locale.ROOT), src);
         }
      }
   }

   record Target(String path, boolean self, String origin) {
   }

   /** Three states in lockstep: A1, A2 interpret, B runs every corpus function compiled. */
   static final class Trio {
      final LuaVm a1 = new LuaVm(), a2 = new LuaVm(), b = new LuaVm();
      final LuaVm[] all = {a1, a2, b};
      final Map<LuaVm, Set<Src>> loaded = new IdentityHashMap<>();
      final Map<LuaVm, StringBuilder> sink = new IdentityHashMap<>();
      boolean counting = true;
      int fileIndex;
      boolean inCalls;
      List<Target> targets;
      int targetIndex;
      String originOfCurrent;
      final IdentityHashMap<Prototype, Boolean> compiledSeen = new IdentityHashMap<>();
      final int gen;

      Trio(int gen) {
         this.gen = gen;
         for (LuaVm vm : all) {
            loaded.put(vm, new HashSet<>());
            sink.put(vm, new StringBuilder());
            vm.thread.pzoptJitDepth = vm == b ? 0 : 1_000_000;
            install(vm);
         }
      }

      void install(LuaVm vm) {
         StringBuilder out = sink.get(vm);
         vm.env.rawset("print", (JavaFunction)(LuaCallFrame cf, int n) -> {
            for (int i = 0; i < n; i++) {
               out.append(i > 0 ? "\t" : "").append(se.krka.kahlua.vm.KahluaUtil.tostring(cf.get(i), cf.getThread()));
            }
            out.append('\n');
            return 0;
         });
         vm.env.rawset("require", (JavaFunction)(LuaCallFrame cf, int n) -> {
            Object a = n > 0 ? cf.get(0) : null;
            if (!(a instanceof String name)) {
               return 0;
            }
            Src s = byModule.get(name.replace('.', '/').replace('\\', '/').toLowerCase(Locale.ROOT));
            if (s == null) {
               return 0;
            }
            Object r = loadRun(vm, s, false);
            return r == null ? 0 : cf.push(r);
         });
         try {
            String prelude = """
                  Events = setmetatable({}, {__index = function(t, k)
                    local e = {handlers = {}}
                    e.Add = function(f) table.insert(e.handlers, f) end
                    e.Remove = function(f) for i = #e.handlers, 1, -1 do if e.handlers[i] == f then table.remove(e.handlers, i) end end end
                    rawset(t, k, e)
                    return e
                  end})
                  getText = function(s, ...) return s end
                  getTextOrNull = function(s, ...) return s end
                  """;
            vm.run(LuaCompiler.loadstring(prelude, "conf_prelude", vm.env));
         } catch (Exception e) {
            throw new RuntimeException(e);
         }
      }

      /** Loads and runs one corpus file in one state, once (require and the file loop share the set); its first return value. */
      Object loadRun(LuaVm vm, Src s, boolean top) {
         if (!loaded.get(vm).add(s)) {
            return null;
         }
         LuaClosure c;
         try {
            String src = Files.readString(s.path(), StandardCharsets.UTF_8);
            c = loadFile(src, s, vm.env);
         } catch (Throwable e) {
            if (vm == b && counting) {
               comp(s.origin())[5]++;
            }
            return null;
         }
         if (vm == b) {
            if (counting) {
               comp(s.origin())[6]++;
            }
            compileTree(c.prototype, s.origin(), counting);
         } else if (vm == a1) {
            collect(c.prototype, s.origin());
         }
         Object[] r = vm.thread.pcall(c, new Object[0]);
         return r.length > 1 && Boolean.TRUE.equals(r[0]) ? r[1] : null;
      }

      final List<Object[]> a1Protos = new ArrayList<>();

      void collect(Prototype p, String origin) {
         a1Protos.add(new Object[] {p, origin});
         if (p.prototypes != null) {
            for (Prototype q : p.prototypes) {
               collect(q, origin);
            }
         }
      }

      void compileTree(Prototype p, String origin, boolean count) {
         if (compiledSeen.put(p, Boolean.TRUE) != null) {
            return;
         }
         long[] cc = count ? comp(origin) : new long[7];
         cc[0]++;
         if (LuaJit.excluded(p)) {
            cc[4]++;
         } else {
            try {
               if (LuaJit.compileNow(p)) {
                  cc[1]++;
               } else {
                  String why = p.pzoptJitWhy == null ? "refused (no reason)" : p.pzoptJitWhy;
                  boolean threw = p.pzoptJitWhy != null && p.pzoptJitWhy.contains("Exception") || why.contains("Error");
                  cc[threw ? 3 : 2]++;
                  String k = (threw ? "threw: " : "refused: ") + why.replaceAll("[0-9]+", "N");
                  k = k.length() > 140 ? k.substring(0, 140) : k;
                  if (count) {
                     reasons.merge(k, 1, Integer::sum);
                     reasonExample.putIfAbsent(k, LuaJitCompiler.describe(p));
                  }
               }
            } catch (Throwable e) {
               cc[3]++;
               String k = "threw: " + String.valueOf(e).replaceAll("[0-9]+", "N");
               k = k.length() > 140 ? k.substring(0, 140) : k;
               if (count) {
                  reasons.merge(k, 1, Integer::sum);
                  reasonExample.putIfAbsent(k, LuaJitCompiler.describe(p));
               }
            }
         }
         if (p.prototypes != null) {
            for (Prototype q : p.prototypes) {
               compileTree(q, origin, count);
            }
         }
      }

      void runAll(int countFrom, List<Target> tg, int tStart) {
         // phase 1: every file in order (files before countFrom load again uncounted after a hang)
         for (fileIndex = 0; fileIndex < files.size(); fileIndex++) {
            if (gen != generation) {
               return;
            }
            Src s = files.get(fileIndex);
            counting = fileIndex >= countFrom && tg == null;
            if (blacklist.contains("file " + s.rel() + " " + s.origin())) {
               continue;
            }
            current = "file " + s.rel() + " " + s.origin();
            originOfCurrent = s.origin();
            String[] d = new String[3];
            for (int v = 0; v < 3; v++) {
               LuaVm vm = all[v];
               d[v] = step(vm, () -> {
                  if (loaded.get(vm).contains(s)) {
                     return new Object[] {"(already loaded by require)"};
                  }
                  LuaClosure c;
                  try {
                     c = loadFile(Files.readString(s.path(), StandardCharsets.UTF_8), s, vm.env);
                  } catch (Throwable e) {
                     if (vm == b && counting) {
                        comp(s.origin())[5]++;
                     }
                     return new Object[] {"(parse error) " + e.getMessage()};
                  }
                  loaded.get(vm).add(s);
                  if (vm == b) {
                     if (counting) {
                        comp(s.origin())[6]++;
                     }
                     compileTree(c.prototype, s.origin(), counting);
                  } else if (vm == a1) {
                     collect(c.prototype, s.origin());
                  }
                  return vm.thread.pcall(c, new Object[0]);
               });
            }
            if (gen != generation) {
               return;
            }
            steps.incrementAndGet();
            if (counting) {
               judge(s.origin(), "file " + s.rel(), d, false);
            }
         }
         // phase 2: the calls
         inCalls = true;
         targets = tg != null ? tg : targets(a1);
         for (targetIndex = tStart; targetIndex < targets.size(); targetIndex++) {
            if (gen != generation) {
               return;
            }
            Target t = targets.get(targetIndex);
            String name = "call " + t.path() + (t.self() ? " (self)" : "");
            if (blacklist.contains(name)) {
               continue;
            }
            current = name;
            originOfCurrent = t.origin();
            String[] d = new String[3];
            for (int v = 0; v < 3; v++) {
               LuaVm vm = all[v];
               d[v] = step(vm, () -> {
                  Object[] fs = resolve(vm, t);
                  if (fs == null) {
                     return new Object[] {"(unresolved)"};
                  }
                  return vm.thread.pcall(fs[0], fs[1] == null ? new Object[0] : new Object[] {fs[1]});
               });
            }
            if (gen != generation) {
               return;
            }
            steps.incrementAndGet();
            judge(t.origin(), name, d, true);
         }
         scanCoverage(this);
      }

      String step(LuaVm vm, java.util.concurrent.Callable<Object[]> body) {
         KahluaThread.m_errors_list.clear();
         zombie.ui.UIManager.defaultthread = vm.thread;
         zombie.Lua.LuaManager.thread = vm.thread;
         zombie.Lua.LuaManager.env = vm.env;
         StringBuilder out = sink.get(vm);
         out.setLength(0);
         StringBuilder sb = new StringBuilder();
         try {
            Object[] res = body.call();
            if (res.length == 1 && res[0] instanceof String s0 && s0.startsWith("(")) {
               sb.append(s0);
            } else {
               LuaJitDiffTest.describe(sb, res);
            }
         } catch (Throwable e) {
            sb.append("java:").append(e.getClass().getName()).append(':').append(e.getMessage());
         }
         for (String e : new ArrayList<>(KahluaThread.m_errors_list)) {
            sb.append(" | report: ").append(LuaJitDiffTest.firstLines(e));
         }
         if (out.length() > 0) {
            sb.append(" | print: ").append(out.length() > 2000 ? out.substring(0, 2000) : out);
         }
         String r = sb.toString().replaceAll("0x[0-9a-f]+", "0x?").replaceAll("@[0-9a-f]+", "@?");
         return r.length() > 4000 ? r.substring(0, 4000) : r;
      }

      void judge(String origin, String what, String[] d, boolean call) {
         long[] rr = run(origin);
         rr[call ? 2 : 0]++;
         boolean ok = !d[0].startsWith("false") && !d[0].startsWith("(") && !d[0].startsWith("java:");
         if (ok) {
            rr[call ? 3 : 1]++;
         }
         if (!d[0].equals(d[1])) {
            rr[4]++;
            return;
         }
         if (!d[0].equals(d[2])) {
            // a VM-made message cut at a fixed length after a table address: the address width moves the cut (A1 = A2 by chance)
            String x = d[0].length() < d[2].length() ? d[0] : d[2], y = x == d[0] ? d[2] : d[0];
            if (y.startsWith(x) && x.contains("0x?")) {
               rr[4]++;
               addrLines.add(origin + " " + what);
               return;
            }
            rr[5]++;
            if (mismatchLines.size() < 60) {
               mismatchLines.add("MISMATCH " + origin + " " + what + "\n  interp: " + d[0] + "\n  jit:    " + d[2]);
            }
         }
      }
   }

   /** The functions to call, from state A1's globals (string keys sorted; each function once, by its prototype). */
   static List<Target> targets(LuaVm vm) {
      List<Target> out = new ArrayList<>();
      IdentityHashMap<Prototype, Boolean> seen = new IdentityHashMap<>();
      TreeMap<String, Object> g = strings(vm.env);
      for (Map.Entry<String, Object> e : g.entrySet()) {
         if (e.getValue() instanceof LuaClosure c && seen.put(c.prototype, Boolean.TRUE) == null) {
            out.add(new Target(e.getKey(), false, originOf(c)));
         }
      }
      for (Map.Entry<String, Object> e : g.entrySet()) {
         if (e.getValue() instanceof KahluaTable t && t != vm.env && !e.getKey().equals("Events") && !e.getKey().equals("_G")
               && !e.getKey().equals("package")) {
            for (Map.Entry<String, Object> f : strings(t).entrySet()) {
               if (f.getValue() instanceof LuaClosure c && seen.put(c.prototype, Boolean.TRUE) == null) {
                  out.add(new Target(e.getKey() + "." + f.getKey(), false, originOf(c)));
                  out.add(new Target(e.getKey() + "." + f.getKey(), true, originOf(c)));
               }
            }
         }
      }
      if (vm.env.rawget("Events") instanceof KahluaTable ev) {
         for (Map.Entry<String, Object> e : strings(ev).entrySet()) {
            if (e.getValue() instanceof KahluaTable et && et.rawget("handlers") instanceof KahluaTable hs) {
               for (int i = 1; i <= hs.len(); i++) {
                  if (hs.rawget((double)i) instanceof LuaClosure c && seen.put(c.prototype, Boolean.TRUE) == null) {
                     out.add(new Target("Events." + e.getKey() + "#" + i, false, originOf(c)));
                  }
               }
            }
         }
      }
      return out;
   }

   /** Build 42.21 keeps the file alone in the prototype (no ChunkOrigin). */
   static LuaClosure loadFile(String src, Src s, KahluaTable env) throws java.io.IOException {
      org.luaj.kahluafork.compiler.FuncState.currentFile = s.path().getFileName().toString();
      org.luaj.kahluafork.compiler.FuncState.currentfullFile = s.path().toString();
      return LuaCompiler.loadstring(src, s.rel(), env);
   }

   static String originOf(LuaClosure c) {
      String file = c.prototype.filename;
      if (file == null) {
         return "?";
      }
      String o = LuaOrigin.of(file); // the mod's folder; the game's tree given by --game is not this process's own
      if (o.startsWith("mod:")) {
         return o;
      }
      return file.toLowerCase(Locale.ROOT).contains("/pzopt/") ? "pzopt" : file.startsWith("conf_") ? "prelude" : "game";
   }

   static TreeMap<String, Object> strings(KahluaTable t) {
      TreeMap<String, Object> m = new TreeMap<>();
      KahluaTableIterator it = t.iterator();
      while (it.advance()) {
         if (it.getKey() instanceof String k) {
            m.put(k, it.getValue());
         }
      }
      return m;
   }

   /** {function, self or null} of a target in one state. */
   static Object[] resolve(LuaVm vm, Target t) {
      String p = t.path();
      if (p.startsWith("Events.")) {
         int h = p.indexOf('#');
         Object e = vm.env.rawget("Events") instanceof KahluaTable ev ? ev.rawget(p.substring(7, h)) : null;
         Object hs = e instanceof KahluaTable et ? et.rawget("handlers") : null;
         Object f = hs instanceof KahluaTable ht ? ht.rawget(Double.valueOf(p.substring(h + 1))) : null;
         return f instanceof LuaClosure ? new Object[] {f, null} : null;
      }
      int dot = p.indexOf('.');
      if (dot < 0) {
         Object f = vm.env.rawget(p);
         return f instanceof LuaClosure ? new Object[] {f, null} : null;
      }
      Object tb = vm.env.rawget(p.substring(0, dot));
      Object f = tb instanceof KahluaTable tt ? tt.rawget(p.substring(dot + 1)) : null;
      return f instanceof LuaClosure ? new Object[] {f, t.self() ? tb : null} : null;
   }

   static void write(Path report, double secs) throws Exception {
      try (PrintStream o = new PrintStream(Files.newOutputStream(report), true, StandardCharsets.UTF_8)) {
         o.printf(Locale.ROOT, "# luaJit conformance corpus (pzopt.LuaJitConformance), %.1f s, %d files, %d hung steps%n", secs, files.size(), hangs);
         o.println("## compile: origin\tfiles\tparse_fail\tfunctions\tcompiled\trefused\tthrew\texcluded");
         long[] tot = new long[7];
         Map<String, long[]> grouped = group(compileByOrigin);
         for (Map.Entry<String, long[]> e : grouped.entrySet()) {
            long[] v = e.getValue();
            o.printf(Locale.ROOT, "%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n", e.getKey(), v[6], v[5], v[0], v[1], v[2], v[3], v[4]);
         }
         for (long[] v : compileByOrigin.values()) {
            for (int i = 0; i < 7; i++) {
               tot[i] += v[i];
            }
         }
         o.printf(Locale.ROOT, "TOTAL\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n", tot[6], tot[5], tot[0], tot[1], tot[2], tot[3], tot[4]);
         o.println("## not compiled, by reason (count, example)");
         reasons.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue())
               .forEach(e -> o.println(e.getValue() + "\t" + e.getKey() + "\t" + reasonExample.get(e.getKey())));
         o.println("## run: origin\tchunks\tchunks_ok\tcalls\tcalls_ok\tnondeterministic\tmismatches\thung");
         long[] rt = new long[7];
         for (Map.Entry<String, long[]> e : group(runByOrigin).entrySet()) {
            long[] v = e.getValue();
            o.printf(Locale.ROOT, "%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n", e.getKey(), v[0], v[1], v[2], v[3], v[4], v[5], v[6]);
         }
         for (long[] v : runByOrigin.values()) {
            for (int i = 0; i < 7; i++) {
               rt[i] += v[i];
            }
         }
         o.printf(Locale.ROOT, "TOTAL\t%d\t%d\t%d\t%d\t%d\t%d\t%d%n", rt[0], rt[1], rt[2], rt[3], rt[4], rt[5], rt[6]);
         o.println("## run coverage: origin\tfunctions\tentered at least once (state A1)\tpercent");
         for (Map.Entry<String, Set<String>> e : covAll.entrySet()) {
            int n = e.getValue().size(), r = covRun.getOrDefault(e.getKey(), Set.of()).size();
            o.printf(Locale.ROOT, "%s\t%d\t%d\t%.1f%n", e.getKey(), n, r, 100.0 * r / Math.max(1, n));
         }
         o.println("## nondeterministic by address width (a cut message after a table address)");
         addrLines.forEach(o::println);
         o.println("## hung steps");
         blacklist.forEach(o::println);
         o.println("## mismatches (first 60)");
         mismatchLines.forEach(o::println);
         o.println("## luaJit: " + LuaJit.summary());
      }
   }

   /** game, pzopt, prelude as they are; the mods summed into "mods" plus each mod's row. */
   static Map<String, long[]> group(Map<String, long[]> m) {
      Map<String, long[]> out = new LinkedHashMap<>();
      long[] mods = new long[7];
      for (Map.Entry<String, long[]> e : m.entrySet()) {
         if (e.getKey().startsWith("mod:")) {
            for (int i = 0; i < 7; i++) {
               mods[i] += e.getValue()[i];
            }
         } else {
            out.put(e.getKey(), e.getValue());
         }
      }
      out.put("mods (all)", mods);
      for (Map.Entry<String, long[]> e : m.entrySet()) {
         if (e.getKey().startsWith("mod:")) {
            out.put(e.getKey(), e.getValue());
         }
      }
      return out;
   }
}
