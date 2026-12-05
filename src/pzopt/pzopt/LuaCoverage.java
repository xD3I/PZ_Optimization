package pzopt;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import se.krka.kahlua.vm.LuaClosure;
import zombie.Lua.Event;
import zombie.Lua.LuaEventManager;
import zombie.ZomboidFileSystem;

/**
 * devLuaCoverage (gtw-lua, 2026-12-04, measurement only, default off): listener coverage of the Lua events over the
 * harness route. For every event the game asks to fire, how many of those dispatches found at least one listener, one
 * of the game's own Lua (media/lua), one of ours (pzopt's Lua and the harness mod) and one of a mod's. Written to
 * {@code Zomboid/pzopt-luacoverage.out} at the route's end; {@code .gtw-lua/coverage.py} prints it.
 *
 * <p>Where a dispatch is counted (each once): {@code LuaEventManager.triggerEvent} on the thread that runs it (a frame
 * worker's captured event when the game thread replays it), except for the three events that have their own entry
 * point: OnZombieUpdate at {@code LuaZombie.update} (every zombie update, whatever path the event then takes, the
 * silent skip of a listener-less worker update included), LoadGridsquare at {@code LuaStreamDispatch.loadGridsquare},
 * LoadChunk at {@code LuaStreamDispatch.loadChunk}. A dispatch's listeners are classified once a frame on the game
 * thread (lists change at load, rarely later; {@code changes} counts the frames whose classification differed from the
 * one before). Read-only: nothing a mod sees changes; off, every hook is a static final test.
 */
public final class LuaCoverage {
   public static final boolean ON = Config.DEV_LUA_COVERAGE;

   private LuaCoverage() {
   }

   private static final class Ctr {
      final String name;
      final LongAdder pending = new LongAdder();
      long fires, any, game, ours, mod;
      int nGame = -1, nOurs = -1, nMod = -1, maxGame, maxOurs, maxMod, changes;
      int lastSize = -1;
      Object lastFirst, lastLast;

      Ctr(String name) {
         this.name = name;
      }
   }

   private static final ConcurrentHashMap<String, Ctr> MAP = new ConcurrentHashMap<>();
   private static volatile boolean armed;
   private static long frames, startNs;

   private static Ctr ctr(String e) {
      Ctr c = MAP.get(e);
      return c != null ? c : MAP.computeIfAbsent(e, Ctr::new);
   }

   /** LuaEventManager.triggerEvent (any overload, after the worker check): one dispatch of this event. */
   public static void fire(String event) {
      if (!armed || event == null) {
         return;
      }
      if (event.equals("OnZombieUpdate") || event.equals("LoadGridsquare") || event.equals("LoadChunk")) {
         return; // counted at their own entry points (fireOwn)
      }
      ctr(event).pending.increment();
   }

   /** The own entry points of OnZombieUpdate / LoadGridsquare / LoadChunk (any thread). */
   public static void fireOwn(String event) {
      if (armed) {
         ctr(event).pending.increment();
      }
   }

   /** Harness route start (game thread). */
   static void routeStart() {
      if (!ON) {
         return;
      }
      MAP.clear();
      frames = 0;
      startNs = System.nanoTime();
      armed = true;
   }

   /** Every route frame (game thread): the dispatches since the last frame classified by the listener lists now. */
   static void onFrame() {
      if (!armed) {
         return;
      }
      frames++;
      drain();
   }

   private static void drain() {
      for (Ctr c : MAP.values()) {
         long n = c.pending.sumThenReset();
         if (n == 0) {
            continue;
         }
         classify(c);
         c.fires += n;
         if (c.nGame + c.nOurs + c.nMod > 0) {
            c.any += n;
         }
         if (c.nGame > 0) {
            c.game += n;
         }
         if (c.nOurs > 0) {
            c.ours += n;
         }
         if (c.nMod > 0) {
            c.mod += n;
         }
      }
   }

   private static void classify(Ctr c) {
      Event e = LuaEventManager.pzoptEvent(c.name);
      int g = 0, o = 0, m = 0;
      if (e != null) {
         synchronized (LuaEventManager.pzoptEventLock()) {
            ArrayList<LuaClosure> cb = e.callbacks;
            int size = cb.size();
            Object first = size > 0 ? cb.get(0) : null, last = size > 0 ? cb.get(size - 1) : null;
            if (size == c.lastSize && first == c.lastFirst && last == c.lastLast) {
               return; // same list as last time (the counts stand)
            }
            c.lastSize = size;
            c.lastFirst = first;
            c.lastLast = last;
            for (int i = 0; i < size; i++) {
               String origin = LuaOrigin.ofFunction(cb.get(i));
               if (origin.equals("game")) {
                  g++;
               } else if (origin.equals("pzopt") || origin.equals("mod:pzopt-harness")) {
                  o++;
               } else {
                  m++;
               }
            }
         }
      } else if (c.lastSize == -2) {
         return;
      } else {
         c.lastSize = -2;
      }
      if (c.nGame >= 0 && (g != c.nGame || o != c.nOurs || m != c.nMod)) {
         c.changes++;
      }
      c.nGame = g;
      c.nOurs = o;
      c.nMod = m;
      c.maxGame = Math.max(c.maxGame, g);
      c.maxOurs = Math.max(c.maxOurs, o);
      c.maxMod = Math.max(c.maxMod, m);
   }

   /** Harness route end (game thread): pzopt-luacoverage.out in the user folder. Never throws. */
   static void routeEnd() {
      if (!armed) {
         return;
      }
      armed = false;
      try {
         drain();
         double secs = (System.nanoTime() - startNs) / 1e9;
         StringBuilder sb = new StringBuilder();
         sb.append("# pzopt Lua listener coverage over the route (pzopt.LuaCoverage, devLuaCoverage)\n");
         sb.append(String.format(Locale.ROOT, "frames=%d\nseconds=%.3f\n", frames, secs));
         sb.append("event\tfires\tper_frame\tany_pct\tgame_pct\tours_pct\tmod_pct\tn_game\tn_ours\tn_mod\tmax_game\tmax_ours\tmax_mod\tchanges\n");
         List<Ctr> rows = new ArrayList<>(MAP.values());
         rows.sort((a, b) -> Long.compare(b.fires, a.fires));
         java.util.HashSet<String> seen = new java.util.HashSet<>();
         for (Ctr c : rows) {
            seen.add(c.name);
            double f = Math.max(1, c.fires);
            sb.append(String.format(Locale.ROOT, "%s\t%d\t%.3f\t%.2f\t%.2f\t%.2f\t%.2f\t%d\t%d\t%d\t%d\t%d\t%d\t%d\n", c.name, c.fires,
                  c.fires / (double)Math.max(1, frames), 100.0 * c.any / f, 100.0 * c.game / f, 100.0 * c.ours / f, 100.0 * c.mod / f,
                  Math.max(0, c.nGame), Math.max(0, c.nOurs), Math.max(0, c.nMod), c.maxGame, c.maxOurs, c.maxMod, c.changes));
         }
         // events with listeners that never fired over the route (fires 0)
         Map<String, Event> all = eventMap();
         if (all != null) {
            List<String> names;
            synchronized (LuaEventManager.pzoptEventLock()) {
               names = new ArrayList<>(all.keySet());
            }
            names.sort(null);
            for (String n : names) {
               if (seen.contains(n)) {
                  continue;
               }
               Ctr c = new Ctr(n);
               classify(c);
               if (c.nGame + c.nOurs + c.nMod > 0) {
                  sb.append(String.format(Locale.ROOT, "%s\t0\t0\t0\t0\t0\t0\t%d\t%d\t%d\t%d\t%d\t%d\t0\n", n, c.nGame, c.nOurs, c.nMod, c.maxGame,
                        c.maxOurs, c.maxMod));
               }
            }
         }
         File out = new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt-luacoverage.out");
         Files.writeString(out.toPath(), sb.toString(), StandardCharsets.UTF_8);
         Log.info(String.format(Locale.ROOT, "lua coverage: %d events fired over %d frames -> %s", rows.size(), frames, out.getName()));
      } catch (Throwable t) {
         Log.warn("lua coverage: could not write the results: " + t);
      }
   }

   @SuppressWarnings("unchecked")
   private static Map<String, Event> eventMap() {
      try {
         Field f = LuaEventManager.class.getDeclaredField("EventMap");
         f.setAccessible(true);
         return (HashMap<String, Event>)f.get(null);
      } catch (Throwable t) {
         return null;
      }
   }
}
