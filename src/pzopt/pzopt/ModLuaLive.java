package pzopt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import se.krka.kahlua.integration.expose.LuaJavaInvoker;
import se.krka.kahlua.integration.expose.MultiLuaJavaInvoker;
import se.krka.kahlua.vm.Coroutine;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaThread;
import se.krka.kahlua.vm.LuaCallFrame;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;

/**
 * The performance overlay's mod panel (2026-12-20): what each mod's Lua costs right now, where in the mod it goes, and the flame
 * graph of it, over the last {@link #WINDOW} seconds. {@link ModLuaProfile} measures a benchmark pass from its start to its end;
 * this is the same measurement on a sliding window, for a player with a modded save and the overlay open.
 *
 * <p><b>How.</b> A daemon thread reads the main Lua thread's live call frames {@code overlayModsHz} times a second (a racy
 * read-only walk: no safepoint, nothing runs on the game thread; a torn read mislabels or drops one sample) and weights each
 * sample by the real time since the previous one, so a coarse timer (Windows) only lowers the resolution. The weight is capped at
 * four times the usual step: a pause of every Java thread (garbage collection) is not charged to the function it interrupted.
 *
 * <p><b>Whose cost.</b> Two figures a mod: its <i>own</i> time (the innermost Lua function on the stack is the mod's, with the Java
 * it is calling), and the time <i>with the game's code it calls</i> (the mod's function is the nearest mod function on the stack).
 * The table is sorted by the first; a mod that wraps a vanilla window's render has a small own time and a large second one, most
 * of which the game would spend anyway. The flame graph shows the second, with the game's functions drawn dark.
 *
 * <p><b>Frames.</b> {@link #frame} marks every game-thread frame; the time of a mod in the slowest 1 % of the window's frames and
 * in its worst single frame say whether it is behind the stutters, which a mean hides.
 *
 * <p>Runs only while the overlay is shown in a save with the panel on ({@link #want}).
 */
final class ModLuaLive {
   static final int WINDOW = 5;
   private static final int MAX_DEPTH = 40;
   private static final int FRAMES = 4096;
   static Supplier<KahluaThread> threadSource = () -> zombie.Lua.LuaManager.thread;

   // ---- what the panel reads

   static final class Func {
      String name, file, event;
      double ms;
   }

   static final class Mod {
      String id, name;
      /** Milliseconds a frame: its own code, with the game code it calls, in the slowest 1 % of frames, in its worst frame. */
      double own, with, slow, max;
      double calls;
      List<Func> functions = List.of();
      boolean mod;
   }

   static final class View {
      double frameMs, slowFrameMs;
      int frames, slowFrames;
      double luaMs, modsMs;
      /** Every origin that ran Lua, mods first (by own time), then the game, PZ Optimization and unknown sources. */
      List<Mod> origins = List.of();
      int modsRan;
      List<ProfPanel.Box> flame = List.of();
      double flameMs;
      boolean counted = true;
   }

   private static volatile View view;

   static View view() {
      return view;
   }

   // ---- frames (game thread)

   private static final long[] frameStart = new long[FRAMES];
   private static volatile int frame;
   private static volatile boolean running;
   private static volatile Thread sampler;
   private static volatile int generation;
   private static volatile IdentityHashMap<Prototype, int[]> callsIn;
   private static volatile int callsInFrames; // the game frames callsIn covers: calls a frame = calls / these, not / the window's
   private static long callsTakenNs;
   private static int callsTakenFrame;

   /** Whether the panel is open: starts and stops the measurement (game thread, each frame; a comparison when nothing changes). */
   static void want(boolean on) {
      if (on == running) {
         return;
      }
      running = on;
      generation++;
      view = null;
      callsIn = null;
      ModLuaProfile.live(on);
      if (on) {
         frame = callsTakenFrame = 0;
         frameStart[0] = callsTakenNs = System.nanoTime();
         int gen = generation;
         Thread t = new Thread(() -> loop(gen), "pzopt-overlay-modlua");
         t.setDaemon(true);
         sampler = t;
         t.start();
         Log.info("overlay: mod Lua panel sampling at " + hz() + " Hz");
      } else if (sampler != null) {
         LockSupport.unpark(sampler);
         sampler = null;
      }
   }

   /** A game-thread frame ends and the next one starts (no Lua is running). */
   static void frame(long nowNs) {
      if (!running) {
         return;
      }
      int f = frame + 1;
      frameStart[f & FRAMES - 1] = nowNs;
      frame = f;
      ModLuaProfile.liveFrame();
      if (nowNs - callsTakenNs >= 1_000_000_000L && callsIn == null) {
         callsTakenNs = nowNs;
         callsInFrames = f - callsTakenFrame;
         callsTakenFrame = f;
         callsIn = ModLuaProfile.takeLiveCalls();
      }
   }

   private static int hz() {
      return Math.max(100, Math.min(4000, Config.OVERLAY_MODS_HZ));
   }

   // ---- samples (sampler thread only)

   /** A function of the flame graph or its aggregate: {@code key} is a mod id, an event name, a Prototype or a Java function. */
   static final class Node {
      final Object key;
      final int tone;
      long ns;
      HashMap<Object, Node> kids;

      Node(Object key, int tone) {
         this.key = key;
         this.tone = tone;
      }

      Node kid(Object k, int tone) {
         if (kids == null) {
            kids = new HashMap<>(4);
         }
         Node n = kids.get(k);
         if (n == null) {
            kids.put(k, n = new Node(k, tone));
         }
         return n;
      }
   }

   private static final class FnTime {
      long ns;
      final HashMap<String, long[]> events = new HashMap<>(2);
   }

   /** One second of samples. */
   private static final class Second {
      final Node root = new Node("", ProfPanel.T_ROOT);
      final IdentityHashMap<Prototype, FnTime> own = new IdentityHashMap<>();
      final HashMap<String, int[]> calls = new HashMap<>(); // origin -> handler and UI calls
      int callFrames; // the game frames those calls were counted over
      int firstFrame;
      // one entry a sample with Lua: the frame it was taken in, its origin, its weight
      int n;
      int[] frames = new int[256], origins = new int[256], ns = new int[256];

      void add(int f, int origin, long w) {
         if (n == frames.length) {
            frames = Arrays.copyOf(frames, n * 2);
            origins = Arrays.copyOf(origins, n * 2);
            ns = Arrays.copyOf(ns, n * 2);
         }
         frames[n] = f;
         origins[n] = origin;
         ns[n++] = (int)Math.min(w, Integer.MAX_VALUE);
      }
   }

   /** What a function's file says about it, looked up once. */
   private static final class Info {
      final String origin;
      final int index;
      final boolean mod, file;

      Info(String origin, int index, boolean file) {
         this.origin = origin;
         this.index = index;
         this.mod = origin.startsWith("mod:");
         this.file = file;
      }
   }

   private static final Object LOCK = new Object(); // the sampler that was just told to stop and its successor
   private static final IdentityHashMap<Prototype, Info> infos = new IdentityHashMap<>();
   private static final HashMap<String, Integer> originIndex = new HashMap<>();
   private static final ArrayList<String> originIds = new ArrayList<>();

   private static Info info(Prototype p) {
      Info i = infos.get(p);
      if (i == null) {
         if (infos.size() > 50000) {
            infos.clear(); // Lua reloaded many times over: the old functions go
         }
         String file = p.origin == null ? null : p.origin.filename();
         boolean has = file != null && !file.isEmpty();
         String o = has ? LuaOrigin.of(file) : "other";
         Integer at = originIndex.get(o);
         if (at == null) {
            originIndex.put(o, at = originIds.size());
            originIds.add(o);
         }
         infos.put(p, i = new Info(o, at, has));
      }
      return i;
   }

   private static void loop(int gen) {
      Second[] ring = new Second[WINDOW];
      int seconds = 0;
      Second cur = new Second();
      cur.firstFrame = 0;
      long last = System.nanoTime(), next = last, secondEnd = last + 1_000_000_000L;
      long usual = 1_000_000_000L / hz(), statNs = 0L, statWall = last;
      int stat = 0;
      Object[] scratch = new Object[MAX_DEPTH];
      while (running && generation == gen) {
         long period = 1_000_000_000L / hz();
         next += period;
         long now = System.nanoTime();
         if (next > now) {
            LockSupport.parkNanos(next - now);
         } else if (now - next > 8 * period) {
            next = now; // fell far behind: no burst to catch up
         }
         now = System.nanoTime();
         long dt = now - last;
         last = now;
         long w = Math.min(dt, 4 * usual);
         usual += (Math.min(dt, 8 * usual) - usual) / 64;
         try {
            synchronized (LOCK) {
               sample(cur, frame, w, scratch);
            }
         } catch (RuntimeException e) {
            // a torn read of the live frames: this sample is dropped
         }
         statNs += System.nanoTime() - now;
         stat++;
         if (now >= secondEnd) {
            secondEnd = now + 1_000_000_000L;
            try {
               synchronized (LOCK) {
                  if (generation != gen) {
                     break;
                  }
                  takeCalls(cur);
                  ring[seconds++ % WINDOW] = cur;
                  cur = new Second();
                  cur.firstFrame = frame;
                  view = publish(ring);
               }
            } catch (RuntimeException e) {
               Log.warn("overlay: mod Lua panel: " + e);
            }
            if (now - statWall >= 10_000_000_000L) {
               report(stat, statNs, now - statWall);
               stat = 0;
               statNs = 0L;
               statWall = now;
            }
            last = next = System.nanoTime();
         }
      }
   }

   private static void report(int samples, long ns, long wall) {
      View v = view;
      if (v == null) {
         return;
      }
      StringBuilder b = new StringBuilder();
      for (Mod m : v.origins.subList(0, Math.min(5, v.origins.size()))) {
         b.append(b.isEmpty() ? "" : ", ").append(m.id).append(' ').append(ModLuaProfile.f3(m.own));
      }
      Log.info(String.format(java.util.Locale.ROOT, "mod Lua panel: %d samples in %.0f s, %.2f %% of one core; frame %.2f ms, Lua %.3f ms, mods %.3f ms (%s)",
            samples, wall / 1e9, 100.0 * ns / wall, v.frameMs, v.luaMs, v.modsMs, b));
   }

   private static void takeCalls(Second s) {
      IdentityHashMap<Prototype, int[]> in = callsIn;
      if (in == null) {
         return;
      }
      for (Map.Entry<Prototype, int[]> e : in.entrySet()) {
         s.calls.computeIfAbsent(info(e.getKey()).origin, k -> new int[1])[0] += e.getValue()[0];
      }
      s.callFrames += callsInFrames;
      callsIn = null; // the game thread fills the next one
   }

   /** One sample of the Lua stack into {@code s} ({@code scratch}: the stack, innermost first). */
   private static void sample(Second s, int f, long w, Object[] scratch) {
      KahluaThread t = threadSource.get();
      Coroutine c = t == null ? null : t.currentCoroutine;
      if (c == null) {
         return;
      }
      LuaCallFrame[] st = c.getCallframeStack();
      int top = Math.min(c.getCallframeTop(), st.length);
      int n = 0, nearest = -1;
      Prototype self = null, entry = null;
      for (int i = top - 1; i >= 0; i--) {
         LuaCallFrame fr = st[i];
         if (fr == null) {
            continue;
         }
         LuaClosure cl = fr.closure;
         Prototype p = cl == null ? null : cl.prototype;
         if (p == null) {
            JavaFunction j = fr.javaFunction;
            if (j != null && n == 0) {
               scratch[n++] = j; // the Java call in progress: the leaf
            }
            continue;
         }
         entry = p;
         Info in = info(p);
         if (!in.file) {
            continue; // Kahlua's own Lua library (table.sort): its caller's time
         }
         if (self == null) {
            self = p;
         }
         if (n < MAX_DEPTH) {
            if (nearest < 0 && in.mod) {
               nearest = n;
            }
            scratch[n++] = p;
         }
      }
      if (self == null) {
         return;
      }
      String event = ModLuaProfile.label(entry);
      Info si = info(self);
      s.add(f, si.index, w);
      FnTime ft = s.own.get(self);
      if (ft == null) {
         s.own.put(self, ft = new FnTime());
      }
      ft.ns += w;
      ft.events.computeIfAbsent(event, k -> new long[1])[0] += w;
      if (nearest < 0) {
         return;
      }
      Node node = s.root;
      node.ns += w;
      node = node.kid(info((Prototype)scratch[nearest]).origin, ProfPanel.T_MOD);
      node.ns += w;
      node = node.kid(event, ProfPanel.T_EVENT);
      node.ns += w;
      for (int i = n - 1; i >= 0; i--) {
         Object k = scratch[i];
         node = node.kid(k, k instanceof Prototype p ? info(p).mod ? ProfPanel.T_MOD_FN : ProfPanel.T_GAME_FN : ProfPanel.T_JAVA);
         node.ns += w;
      }
   }

   // ---- the window

   private static View publish(Second[] ring) {
      View v = new View();
      // the frames of the window: complete ones only
      int last = frame, first = Integer.MAX_VALUE;
      for (Second s : ring) {
         if (s != null) {
            first = Math.min(first, s.firstFrame);
         }
      }
      first = Math.max(first, last - FRAMES + 16);
      int nf = last - first;
      if (nf <= 0) {
         return v;
      }
      float[] dur = new float[nf];
      for (int i = 0; i < nf; i++) {
         dur[i] = (frameStart[first + i + 1 & FRAMES - 1] - frameStart[first + i & FRAMES - 1]) / 1e6F;
      }
      v.frames = nf;
      v.frameMs = (frameStart[last & FRAMES - 1] - frameStart[first & FRAMES - 1]) / 1e6 / nf;
      float[] sorted = dur.clone();
      Arrays.sort(sorted);
      v.slowFrames = Math.min(nf, Math.max(3, nf / 100));
      float slowest = sorted[nf - v.slowFrames];
      double sum = 0;
      for (int i = nf - v.slowFrames; i < nf; i++) {
         sum += sorted[i];
      }
      v.slowFrameMs = sum / v.slowFrames;

      int no = originIds.size();
      long[][] per = new long[no][];
      long[] own = new long[no];
      HashMap<String, int[]> calls = new HashMap<>();
      int callFrames = 0;
      IdentityHashMap<Prototype, FnTime> fns = new IdentityHashMap<>();
      Node root = new Node("", ProfPanel.T_ROOT);
      for (Second s : ring) {
         if (s == null) {
            continue;
         }
         for (int i = 0; i < s.n; i++) {
            int o = s.origins[i], f = s.frames[i] - first;
            if (f < 0 || f >= nf) {
               continue; // the frame in progress
            }
            own[o] += s.ns[i];
            if (per[o] == null) {
               per[o] = new long[nf];
            }
            per[o][f] += s.ns[i];
         }
         for (Map.Entry<String, int[]> e : s.calls.entrySet()) {
            calls.computeIfAbsent(e.getKey(), k -> new int[1])[0] += e.getValue()[0];
         }
         callFrames += s.callFrames;
         for (Map.Entry<Prototype, FnTime> e : s.own.entrySet()) {
            FnTime t = fns.computeIfAbsent(e.getKey(), k -> new FnTime());
            t.ns += e.getValue().ns;
            for (Map.Entry<String, long[]> x : e.getValue().events.entrySet()) {
               t.events.computeIfAbsent(x.getKey(), k -> new long[1])[0] += x.getValue()[0];
            }
         }
         merge(s.root, root);
      }
      HashMap<String, List<Func>> byOrigin = new HashMap<>();
      for (Map.Entry<Prototype, FnTime> e : fns.entrySet()) {
         Prototype p = e.getKey();
         Func fn = new Func();
         fn.name = fnName(p);
         fn.file = fileName(p);
         fn.ms = e.getValue().ns / 1e6 / nf;
         long best = -1;
         for (Map.Entry<String, long[]> x : e.getValue().events.entrySet()) {
            if (x.getValue()[0] > best) {
               best = x.getValue()[0];
               fn.event = x.getKey();
            }
         }
         byOrigin.computeIfAbsent(info(p).origin, k -> new ArrayList<>()).add(fn);
      }
      ArrayList<Mod> mods = new ArrayList<>();
      for (int o = 0; o < no; o++) {
         if (own[o] == 0L) {
            continue;
         }
         Mod m = new Mod();
         m.id = originIds.get(o);
         m.mod = m.id.startsWith("mod:");
         m.name = name(m.id);
         m.own = own[o] / 1e6 / nf;
         long slow = 0L, max = 0L;
         int slowN = 0;
         for (int i = 0; i < nf; i++) {
            max = Math.max(max, per[o][i]);
            if (dur[i] >= slowest) {
               slow += per[o][i];
               slowN++;
            }
         }
         m.slow = slow / 1e6 / Math.max(1, slowN);
         m.max = max / 1e6;
         Node k = root.kids == null ? null : root.kids.get(m.id);
         m.with = Math.max(m.own, k == null ? 0 : k.ns / 1e6 / nf);
         int[] nc = calls.get(m.id);
         m.calls = nc == null || callFrames == 0 ? 0 : (double)nc[0] / callFrames;
         List<Func> f = byOrigin.getOrDefault(m.id, List.of());
         f.sort((a, b) -> Double.compare(b.ms, a.ms));
         m.functions = f.size() > 12 ? new ArrayList<>(f.subList(0, 12)) : f;
         v.luaMs += m.own;
         if (m.mod) {
            v.modsMs += m.own;
            v.modsRan++;
         }
         mods.add(m);
      }
      mods.sort((a, b) -> a.mod != b.mod ? a.mod ? -1 : 1 : Double.compare(b.own, a.own));
      v.origins = mods;
      v.counted = ModLuaProfile.on;
      v.flameMs = root.ns / 1e6 / nf;
      v.flame = boxes(root);
      return v;
   }

   private static void merge(Node from, Node to) {
      to.ns += from.ns;
      if (from.kids != null) {
         for (Node k : from.kids.values()) {
            merge(k, to.kid(k.key, k.tone));
         }
      }
   }

   /** The flame graph in fractions of its width, root at depth 0, biggest first from the left. */
   private static List<ProfPanel.Box> boxes(Node root) {
      ArrayList<ProfPanel.Box> out = new ArrayList<>(256);
      if (root.ns > 0L) {
         place(root, 0F, 1F, 0, out);
      }
      return out;
   }

   private static void place(Node n, float x0, float x1, int depth, ArrayList<ProfPanel.Box> out) {
      if (x1 - x0 < 0.001F) {
         return;
      }
      out.add(new ProfPanel.Box(x0, x1, depth, depth == 0 ? "mod Lua" : boxName(n), n.tone));
      if (n.kids == null) {
         return;
      }
      ArrayList<Node> kids = new ArrayList<>(n.kids.values());
      kids.sort((a, b) -> Long.compare(b.ns, a.ns));
      float x = x0;
      for (Node k : kids) {
         float w = (x1 - x0) * ((float)k.ns / Math.max(1L, n.ns));
         place(k, x, x + w, depth + 1, out);
         x += w;
      }
   }

   private static String boxName(Node n) {
      if (n.key instanceof Prototype p) {
         return fnName(p) + "  " + fileName(p);
      }
      if (n.key instanceof JavaFunction j) {
         return javaName(j);
      }
      return n.tone == ProfPanel.T_MOD ? name((String)n.key) : n.key.toString();
   }

   private static String fnName(Prototype p) {
      return p.name == null || p.name.isBlank() ? "(file)" : p.name;
   }

   /** {@code MyMod_Main.lua:123}: the file's own name and the function's first line. */
   private static String fileName(Prototype p) {
      String f = p.origin == null ? null : p.origin.filename();
      if (f == null) {
         return "?";
      }
      f = f.substring(Math.max(f.lastIndexOf('/'), f.lastIndexOf('\\')) + 1);
      return p.lines != null && p.lines.length > 0 ? f + ":" + p.lines[0] : f;
   }

   private static String javaName(JavaFunction j) {
      if (j instanceof LuaJavaInvoker i) {
         return i.pzoptName();
      }
      if (j instanceof MultiLuaJavaInvoker m) {
         return m.pzoptName();
      }
      String s = j.toString(), c = j.getClass().getName();
      return s == null || s.startsWith(c + "@") ? c.substring(c.lastIndexOf('.') + 1) : s; // the Kahlua library functions print their name
   }

   private static final HashMap<String, String> names = new HashMap<>();

   /** The mod's name as its mod.info has it, its id when there is none or the overlay's face cannot write it. */
   private static String name(String origin) {
      return names.computeIfAbsent(origin, o -> switch (o) {
         case "game" -> "Project Zomboid";
         case "pzopt" -> "PZ Optimization";
         case "other" -> "unknown source";
         default -> {
            String id = o.substring(4), n = null;
            try {
               n = ModLuaProfile.modName.apply(id);
            } catch (Throwable ignored) {
               // the mod's folder is gone, or no game (tests)
            }
            yield n == null || n.isBlank() || !ProfPanel.writable(n) ? id : n;
         }
      });
   }
}
