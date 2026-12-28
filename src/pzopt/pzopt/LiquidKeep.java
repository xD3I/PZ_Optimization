package pzopt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * liquidPersist (2026-12-23): brings the liquid's pages from the store to the GPU as the player comes near and takes what changed there
 * back into it ({@link LiquidStore} what there is, {@link LiquidGpu.Errand} how it travels). One a world.
 *
 * <p>Twice a second, while something flows, the GPU's table of pages comes back (no waiting): a page that changed and lies still is
 * read, one that is far and known here is given up. The game's own splats of a chunk are hidden while the chunk is near and its liquid is
 * there, and drawn again when it is left behind: beyond the GPU's pages the game's blood is what one sees.
 *
 * <p>Game thread (the {@link LiquidGpu.Keeper} calls: render thread). No game classes: the lab and the tests run it too.
 */
final class LiquidKeep implements LiquidGpu.Keeper {
   /** What it has to know of the world (pzopt.Liquid; the lab's room). */
   interface World {
      /** The map's word of a square (LiquidGlsl.COMMON), of its door or window; 0: not on the map now. */
      int word(int x, int y, int level);

      int fit(int x, int y, int level);

      /** The game's splats of this chunk are drawn, or left out, from now on. */
      void bake(int cx, int cy);

      /** A page has come (its walls' and doors' passes have to run). */
      void came(LiquidPage p);
   }

   private static final int REACH = 24, MORE = 4; // squares to a chunk's middle: near; no longer near
   private static final int FULL = 880;           // pages on the GPU: from here on less is near
   private static final double EVERY = 0.5, WET_EVERY = 8.0;
   private static final double RUNS = 1.0; // seconds: blood that still runs is known here by then: it may be cleaned before it has come to rest

   private static final class Table {
      int[] pages;
      int film, order;
      long seq;
   }

   private static final class Packed {
      LiquidPage page;
      int order, chg;
      long seq;
   }

   private static final class Unpacked {
      LiquidPage page;
      short[] texels;
   }

   private static final class Given {
      LiquidGpu.Errand errand;
      int order;
   }

   private static final class Wipe {
      long key, seq;
      double until;
   }

   final LiquidStore store;
   private final World world;
   private final ConcurrentLinkedQueue<Object> back = new ConcurrentLinkedQueue<>();
   private final ArrayDeque<Unpacked> ready = new ArrayDeque<>();
   private final HashSet<LiquidPage> there = new HashSet<>();                    // on the GPU, or on their way
   private final ArrayList<LiquidStore.Chunk> hiding = new ArrayList<>();
   private final Set<Integer> hidden = ConcurrentHashMap.newKeySet();
   private final ArrayList<Wipe> wipes = new ArrayList<>();
   private long seq;
   private int x, y, level, reach = REACH, coming, tick;
   private boolean placed, tableOut, takeOut, again, showing = true;
   private double tableAt = -9.0, now;
   private double hours, secondsAnHour;
   private float dryS, setS, lifeHours;
   volatile boolean present; // there is liquid of the store's near
   boolean wetCame;          // a page came that is still wet: the film has to run
   long taken, given, dropped;

   LiquidKeep(LiquidStore store, World world) {
      this.store = store;
      this.world = world;
   }

   /** Once a frame. now: seconds that run on; hours: the world's age; lifeHours: blood older than this is gone (0: never). */
   void frame(int x, int y, int level, double now, double hours, double secondsAnHour, float dryS, float setS, float lifeHours) {
      boolean moved = !this.placed || x >> 3 != this.x >> 3 || y >> 3 != this.y >> 3 || level != this.level;
      boolean jump = !this.placed || Math.abs(x - this.x) > 40 || Math.abs(y - this.y) > 40;
      this.x = x;
      this.y = y;
      this.level = level;
      this.now = now;
      this.hours = hours;
      this.secondsAnHour = secondsAnHour;
      this.dryS = dryS;
      this.setS = setS;
      this.lifeHours = lifeHours;
      this.placed = true;
      boolean came = (moved || (this.tick & 15) == 0) && this.store.around(x, y, 64, jump);
      this.arrivals();
      if (moved || came || jump || (this.tick & 7) == 0) {
         this.near(jump);
      }
      this.tick++;
      this.give();
      if (!this.tableOut && !this.takeOut && (LiquidGpu.stepped || moved || this.again) && now - this.tableAt > (this.again ? 0.05 : EVERY)) {
         this.ask();
      }
   }

   private void ask() {
      this.tableAt = this.now;
      this.tableOut = true;
      this.again = false;
      this.send(new LiquidGpu.Errand(this, LiquidGpu.Errand.TABLE));
   }

   private void send(LiquidGpu.Errand e) {
      e.seq = this.seq;
      LiquidGpu.errands.add(e);
   }

   private boolean near(int cx, int cy, int more) {
      return Math.abs(cx * 8 + 4 - this.x) <= this.reach + more && Math.abs(cy * 8 + 4 - this.y) <= this.reach + more;
   }

   private boolean levelNear(int l) {
      return l >= this.level - 1 && l <= this.level + 2;
   }

   /** What is near comes, and the game's splats there go when it has; what is far no longer hides them. */
   private void near(boolean jump) {
      boolean any = false;
      int r = this.reach + MORE + 8;
      for (int cy = this.y - r >> 3; cy <= this.y + r >> 3; cy++) {
         for (int cx = this.x - r >> 3; cx <= this.x + r >> 3; cx++) {
            LiquidStore.Chunk c = this.store.chunk(cx, cy);
            if (c == null) {
               continue;
            }
            boolean n = this.near(cx, cy, c.near ? MORE : 0);
            if (n && !c.near) {
               c.nearSince = jump ? this.now - 9.0 : this.now;
            }
            c.near = n;
            if (!n) {
               continue;
            }
            boolean all = true;
            for (Iterator<LiquidPage> it = c.pages.values().iterator(); it.hasNext();) {
               LiquidPage p = it.next();
               if (this.lifeHours > 0F && this.hours - p.laid > this.lifeHours) { // (as the game's splats: the sandbox option)
                  it.remove();
                  this.store.need(cx, cy).dirty = true;
                  if (p.state == LiquidPage.THERE) {
                     this.there.remove(p);
                     this.drop(p.x, p.y, p.level, p.face, -1);
                  }
                  continue;
               }
               any = true;
               if (p.state != LiquidPage.AWAY) {
                  all &= p.state == LiquidPage.THERE;
               } else if (this.levelNear(p.level) && this.fits(p)) {
                  all = false;
                  if (this.coming < (jump ? 1024 : 64)) {
                     this.fetch(p);
                  }
               }
            }
            any |= !c.born.isEmpty() && c.hidden;
            if (!c.hidden && this.showing && !c.born.isEmpty() && (all || this.now - c.nearSince > 2.0)) {
               c.hidden = true;
               this.hiding.add(c);
               this.hidden.addAll(c.born);
               this.world.bake(cx, cy);
            }
         }
      }
      boolean less = false;
      for (Iterator<LiquidStore.Chunk> it = this.hiding.iterator(); it.hasNext();) {
         LiquidStore.Chunk c = it.next();
         if (!c.near || !this.near(c.cx, c.cy, MORE)) {
            c.near = c.hidden = false;
            it.remove();
            less = true;
            this.world.bake(c.cx, c.cy);
         }
      }
      if (less) {
         this.rehide();
      }
      this.present = any;
   }

   private void rehide() {
      HashSet<Integer> all = new HashSet<>();
      this.hiding.forEach(c -> all.addAll(c.born));
      this.hidden.retainAll(all);
   }

   /** The map knows the square and what the page lies on is there and has its shape. */
   private boolean fits(LiquidPage p) {
      int w = this.world.word(p.x, p.y, p.level);
      if ((w & 128) == 0) {
         return false;
      }
      switch (p.face) {
         case 0:
            return (w & 1) != 0;
         case 1:
            return (w & (2 | 8)) != 0;
         case 2:
            return (w & (4 | 16)) != 0;
         default:
            int f = p.face < 5 ? 0 : this.world.fit(p.x, p.y, p.level), k = p.face < 5 ? w >> 16 & 1023 : (f & 2048) != 0 == p.face > 6 ? f & 1023 : 0;
            return k > 0 && k < LiquidGpu.SKINS && LiquidGpu.READY.get(k) != 0;
      }
   }

   private void fetch(LiquidPage p) {
      p.state = LiquidPage.COMING;
      this.coming++;
      this.there.add(p);
      int w = this.world.word(p.x, p.y, p.level);
      boolean open = (w & 64) != 0 && p.face != 1 && p.face != 2;
      double s = Math.max(0.0, this.hours - p.hours) * this.secondsAnHour, washed = open ? Math.max(0.0, this.store.rain - p.rain) : 0.0;
      float dry = this.dryS, set = this.setS;
      LiquidPage c = new LiquidPage(p.x, p.y, p.level, p.face); // (the page itself is the game thread's)
      c.data = p.data;
      c.m = p.m;
      this.store.later(() -> {
         Unpacked u = new Unpacked();
         u.page = p;
         short[] t = new short[LiquidPage.SHORTS];
         u.texels = c.decode(t, s, washed, dry, set) ? t : null;
         this.back.add(u);
      });
   }

   private void give() {
      while (!this.ready.isEmpty()) {
         int n = Math.min(LiquidFilmGlsl.GIVEN, this.ready.size());
         LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.GIVE);
         e.pages = new LiquidPage[n];
         e.texels = new short[n][];
         for (int i = 0; i < n; i++) {
            Unpacked u = this.ready.poll();
            e.pages[i] = u.page;
            e.texels[i] = u.texels;
            this.wetCame |= u.page.wet();
            this.world.came(u.page);
         }
         this.send(e);
         if (this.ready.size() < 64) {
            break; // a dispatch a frame, but for a whole street at once
         }
      }
   }

   private void drop(int x, int y, int level, int face, int chg) {
      LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.DROP);
      e.drops = new int[] {x & 0xFFFF | y << 16, level + 64 << 4 | face, chg, 0};
      this.send(e);
   }

   @Override
   public void table(int[] pages, int film, int order, long seq) {
      Table t = new Table();
      t.pages = pages;
      t.film = film;
      t.order = order;
      t.seq = seq;
      this.back.add(t);
   }

   @Override
   public void given(LiquidGpu.Errand e, int order) {
      Given g = new Given();
      g.errand = e;
      g.order = order;
      e.texels = null;
      this.back.add(g);
   }

   @Override
   public void taken(int[] pages, short[][] texels, int order, long seq) {
      this.store.later(() -> {
         int k = LiquidFilmGlsl.PAGE;
         for (int i = 0; i < texels.length; i++) {
            int o = i * k;
            if (pages[o + 6] == 0 || pages[o + 5] != 0) {
               continue; // it has gone meanwhile
            }
            Packed p = new Packed();
            p.page = new LiquidPage(pages[o] & 0xFFFF, pages[o] >>> 16, (pages[o + 1] >>> 4) - 64, pages[o + 1] & 15);
            p.page.encode(texels[i], pages[o + 12] & 0xFFFFFFFFL | (long)pages[o + 13] << 32);
            p.order = order;
            p.chg = pages[o + 22];
            p.seq = seq;
            this.back.add(p);
         }
         this.back.add(Boolean.TRUE);
      });
   }

   private boolean wiped(long key, long seq) {
      for (Wipe w : this.wipes) {
         if (w.key == key && w.seq > seq) {
            return true;
         }
      }
      return false;
   }

   private final java.util.HashMap<Long, Double> runs = new java.util.HashMap<>();  // pages in the last table that are not known here yet: since when
   private final java.util.HashMap<Long, Double> water = new java.util.HashMap<>(); // pages read that had only clean water on them, and when

   private void arrivals() {
      if (this.runs.size() > 2048) {
         this.runs.clear();
      }
      if (this.water.size() > 1500) {
         this.water.values().removeIf(w -> this.now - w > WET_EVERY);
      }
      this.wipes.removeIf(w -> w.until < this.now);
      for (Object o; (o = this.back.poll()) != null;) {
         if (o instanceof Table t) {
            this.tableOut = false;
            this.table(t, false);
         } else if (o instanceof Packed p) {
            this.packed(p);
         } else if (o instanceof Unpacked u) {
            this.coming = Math.max(0, this.coming - 1);
            LiquidPage p = u.page;
            if (this.store.page(p.x, p.y, p.level, p.face) != p) {
               this.there.remove(p); // cleaned meanwhile
            } else if (u.texels == null) {
               this.there.remove(p);
               this.store.remove(p.x, p.y, p.level, p.face);
            } else {
               this.ready.add(u);
            }
         } else if (o instanceof Given g) {
            for (LiquidPage p : g.errand.pages) {
               p.state = LiquidPage.THERE;
               p.order = g.order;
               p.chg = 0;
               p.takenAt = this.now;
               this.given++;
            }
         } else {
            this.takeOut = false;
         }
      }
   }

   private void packed(Packed k) {
      LiquidPage p = k.page, had = this.store.page(p.x, p.y, p.level, p.face);
      if (this.wiped(p.key(), k.seq) || had != null && (had.state != LiquidPage.THERE || k.order < had.order)) {
         return; // (what is on the GPU is not yet all of it: it is added there first)
      }
      this.taken++;
      if (had != null) {
         this.there.remove(had);
      }
      if (p.data == null) {
         if (had != null) {
            this.store.remove(p.x, p.y, p.level, p.face);
         } else if (!this.near(p.x >> 3, p.y >> 3, MORE)) {
            this.drop(p.x, p.y, p.level, p.face, k.chg);
         }
         this.water.put(p.key(), this.now);
         return;
      }
      p.hours = this.hours;
      p.rain = this.store.rain;
      p.laid = had == null || p.ml > had.ml * 1.03F + 0.05F ? this.hours : had.laid;
      p.state = LiquidPage.THERE;
      p.order = k.order;
      p.chg = k.chg;
      p.takenAt = this.now;
      this.there.add(p);
      this.store.put(p);
   }

   /** What the GPU has: what to read, what to give up. all: read everything that changed (a save). */
   private void table(Table t, boolean all) {
      int k = LiquidFilmGlsl.PAGE, n = t.pages.length / k, used = 0;
      for (int i = 0; i < n; i++) {
         used += t.pages[i * k + 6] != 0 ? 1 : 0;
      }
      LiquidTracks.used = used;
      boolean full = used > FULL;
      if (full && this.reach > 8) {
         this.reach -= 4;
      } else if (used < FULL / 2 && this.reach < REACH) {
         this.reach += 4;
      }
      HashSet<Long> seen = new HashSet<>(used * 2);
      int[] take = new int[LiquidGpu.TAKEN], drops = new int[256];
      int takes = 0, nd = 0;
      for (int i = 0; i < n; i++) {
         int o = i * k;
         if (t.pages[o + 6] == 0) {
            continue;
         }
         int px = t.pages[o] & 0xFFFF, py = t.pages[o] >>> 16, l = (t.pages[o + 1] >>> 4) - 64, face = t.pages[o + 1] & 15, chg = t.pages[o + 22];
         int still = t.film - t.pages[o + 3], dry = t.film - t.pages[o + 7];
         long key = LiquidPage.key(px, py, l, face);
         seen.add(key);
         if (t.pages[o + 5] != 0 || this.wiped(key, t.seq)) {
            continue;
         }
         LiquidPage p = this.store.page(px, py, l, face);
         boolean far = !this.near(px >> 3, py >> 3, MORE) || l < this.level - 2 || l > this.level + 3;
         if (p != null && (p.state != LiquidPage.THERE || t.order < p.order)) {
            if (far && p.state == LiquidPage.AWAY && this.fits(p) && this.coming < 64) {
               this.fetch(p); // new blood on old: they have to come together before it can be read
            }
            continue;
         }
         if ((t.pages[o + 12] | t.pages[o + 13]) == 0) { // nothing on it (any more)
            if (p != null && chg != p.chg) {
               this.there.remove(p);
               this.store.remove(px, py, l, face);
               p = null;
            }
            if (p == null && still > 60 && nd + 4 <= drops.length) {
               nd = this.drop(drops, nd, t.pages, o, chg);
            }
            continue;
         }
         if (p != null) {
            this.runs.remove(key);
         }
         if (p == null || p.chg != chg) {
            // (the rain changes every page it falls on all the time: those only now and then, and clean water is not asked for again at once)
            boolean rest = dry > 40 && t.film - chg > 40;
            Double clean = p == null && !this.water.isEmpty() ? this.water.get(key) : null;
            boolean now = all || full || far || still > 40 && (p == null ? clean == null || this.now - clean > WET_EVERY : rest || this.now - p.takenAt > WET_EVERY)
               || still <= 40 && clean == null && (p == null ? this.now - this.runs.computeIfAbsent(key, q -> this.now) >= RUNS : !p.seen() && this.now - p.takenAt > 2.0 * RUNS);
            if (now && takes < take.length) {
               take[takes++] = i;
               if (all && takes == take.length) {
                  this.take(take, takes);
                  takes = 0;
               }
            } else if (now) {
               this.again = true;
            }
         } else if (far && still > 2) {
            if (nd + 4 <= drops.length) {
               nd = this.drop(drops, nd, t.pages, o, chg);
            } else {
               this.again = true;
            }
         }
      }
      if (takes > 0) {
         this.take(take, takes);
      }
      if (nd > 0) {
         LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.DROP);
         e.drops = java.util.Arrays.copyOf(drops, nd);
         this.dropped += nd / 4;
         this.send(e);
         this.again = true; // (the next table tells which are gone)
      }
      for (Iterator<LiquidPage> it = this.there.iterator(); it.hasNext();) {
         LiquidPage p = it.next();
         if (p.state == LiquidPage.THERE && p.order <= t.order && !seen.contains(p.key())) {
            p.state = LiquidPage.AWAY;
            it.remove();
         }
      }
   }

   private int drop(int[] drops, int nd, int[] pages, int o, int chg) {
      drops[nd] = pages[o];
      drops[nd + 1] = pages[o + 1];
      drops[nd + 2] = chg;
      drops[nd + 3] = 0;
      return nd + 4;
   }

   private void take(int[] slots, int n) {
      LiquidGpu.Errand e = new LiquidGpu.Errand(this, LiquidGpu.Errand.TAKE);
      e.slots = java.util.Arrays.copyOf(slots, n);
      this.takeOut = true;
      this.send(e);
   }

   /** A splat of the game's, laid now, that the liquid stands for (the bits of its worldAge). */
   void hold(int cx, int cy, int born) {
      LiquidStore.Chunk c = this.store.hold(cx, cy, born);
      if (this.near(cx, cy, 0)) {
         if (!c.hidden) {
            c.near = c.hidden = true;
            this.hiding.add(c);
            this.hidden.addAll(c.born);
            this.world.bake(cx, cy);
         } else {
            this.hidden.add(born);
         }
         this.present = true;
      }
   }

   boolean hides(int born) {
      return this.showing && this.hidden.contains(born);
   }

   /** The liquid is drawn, or is not (switched off): the game's splats in its place. */
   void show(boolean on) {
      if (on == this.showing) {
         return;
      }
      this.showing = on;
      if (!on) {
         this.hiding.forEach(c -> {
            c.hidden = false;
            this.world.bake(c.cx, c.cy);
         });
         this.hiding.clear();
         this.hidden.clear();
      }
   }

   /** Cleaned: faces, a bit each. */
   void wipe(int x, int y, int level, int faces) {
      this.seq++;
      for (int f = 0; f < 9; f++) {
         if ((faces >> f & 1) == 0) {
            continue;
         }
         LiquidPage p = this.store.page(x, y, level, f);
         if (p != null) {
            this.there.remove(p);
         }
         this.store.remove(x, y, level, f);
         Wipe w = new Wipe();
         w.key = LiquidPage.key(x, y, level, f);
         w.seq = this.seq;
         w.until = this.now + 20.0;
         this.wipes.add(w);
         this.drop(x, y, level, f, -1);
      }
   }

   /** Blood to be seen on one of these faces, a bit each? */
   boolean seen(int x, int y, int level, int faces) {
      LiquidStore.Chunk c = this.store.need(x >> 3, y >> 3).chunks.get(LiquidStore.key(x >> 3, y >> 3));
      for (int f = 0; c != null && f < 9; f++) {
         LiquidPage p = (faces >> f & 1) == 0 ? null : c.pages.get(LiquidPage.key(x, y, level, f));
         if (p != null && p.seen()) {
            return true;
         }
      }
      return false;
   }

   /** Which faces a square has now, a bit each, by the map's words of it (LiquidGlsl.COMMON): blood on a wall that is gone, or on the side of a door that stands the other way, is not drawn. */
   static int faces(int word, int fit) {
      if ((word & 128) == 0) {
         return 0x1FF; // the map does not know it
      }
      return word & 1 | ((word & (2 | 8)) != 0 ? 2 : 0) | ((word & (4 | 16)) != 0 ? 4 : 0) | ((word >> 16 & 1023) != 0 ? 8 | 16 : 0) | ((fit & 1023) == 0 ? 0 : (fit & 2048) != 0 ? 128 | 256 : 32 | 64);
   }

   /** Blood on one of these faces (ml or more of it)? */
   boolean blood(int x, int y, int level, int faces, float ml) {
      LiquidStore.Chunk c = this.store.need(x >> 3, y >> 3).chunks.get(LiquidStore.key(x >> 3, y >> 3));
      for (int f = 0; c != null && f < 9; f++) {
         if ((faces >> f & 1) != 0) {
            LiquidPage p = c.pages.get(LiquidPage.key(x, y, level, f));
            if (p != null && p.ml >= ml) {
               return true;
            }
         }
      }
      return false;
   }

   /** Before a save: all that changed on the GPU is in the store. gl: runs LiquidGpu.flush on the render thread and waits. */
   void flush(Runnable gl) {
      if (!this.placed) {
         return;
      }
      for (int round = 0; round < 3; round++) {
         this.ask();
         gl.run();
         this.store.settle();
         Table last = null;
         for (Iterator<Object> it = this.back.iterator(); it.hasNext();) {
            if (it.next() instanceof Table t) {
               it.remove();
               last = t;
            }
         }
         this.arrivals();
         this.tableOut = false;
         if (last == null) {
            return; // (no film was ever made)
         }
         long had = this.taken;
         this.table(last, true);
         gl.run();
         this.store.settle();
         this.arrivals();
         this.takeOut = false;
         this.give(); // (what was on its way to new blood on the same square)
         if (this.taken == had) {
            return;
         }
      }
   }

   /** The GPU's pages are gone. */
   void lost() {
      this.there.forEach(p -> p.state = LiquidPage.AWAY);
      this.there.clear();
      this.ready.clear();
      this.back.clear();
      this.coming = 0;
      this.tableOut = this.takeOut = false;
   }

   /** The lab: what is near and not on the GPU. */
   void missing() {
      for (int cy = this.y - 40 >> 3; cy <= this.y + 40 >> 3; cy++) {
         for (int cx = this.x - 40 >> 3; cx <= this.x + 40 >> 3; cx++) {
            LiquidStore.Chunk c = this.store.chunk(cx, cy);
            for (LiquidPage p : c == null ? java.util.List.<LiquidPage>of() : c.pages.values()) {
               if (p.state != LiquidPage.THERE) {
                  System.out.println("missing " + (p.x - this.x) + "," + (p.y - this.y) + "," + p.level + " face " + p.face + " state " + p.state + " " + p.ml + " ml, fits " + this.fits(p) + " word " + Integer.toHexString(this.world.word(p.x, p.y, p.level)));
               }
            }
         }
      }
   }

   String describe() {
      return this.store.describe() + "; " + this.taken + " taken, " + this.given + " given, " + this.dropped + " given up, " + this.hiding.size() + " chunks' splats hidden, near " + this.reach;
   }
}
