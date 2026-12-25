package pzopt;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * pathReach: "is there any way at all from here to there?" answered by a disjoint set union (union-find) before the path finder searches.
 *
 * <p>The game's path finder (libPZPathFind64, an A* over the walkable regions of the loaded chunks) learns that a goal cannot be reached only by
 * visiting everything that can: 8 ms at 19 chunks a side, 17 ms at 27, against 0.06-0.2 ms for a goal in the open. One thread answers every request, so
 * a crowd after a player on a roof without stairs keeps everybody else's path waiting.
 *
 * <p>The sets hold MORE connections than the path finder has, so "in different sets" is proof and "in the same set" means nothing (the search runs):
 * the levels of its graph are joined by stairs and slopes only, so the whole ground level is one element (walls, solids, vehicles and missing floor
 * ignored), and on the other levels squares with floor or stairs that touch, diagonals included, are one. A level that ever held a vehicle is one element
 * too: the path finder walks round vehicles in a graph of its own. A square it has no node for is never judged.
 *
 * <p>A disjoint set cannot take a connection back. It need not here: with a chunk gone or a floor taken out, the old sets still hold every connection
 * that is left, so a "no" stays proof; only a "maybe" given while something was taken away is asked again after a rebuild (about a thousand elements).
 *
 * <p>Everything but {@link #vehicleOn}, {@link #asked} and {@link #describe} runs on the path finder's thread, in the order the library gets the same data.
 */
public final class PathReach {
   private static final int CPW = 8, LEVELS = 64, GROUND = 32;
   private static final long FLOOR = 512L | 504L, STAIR_TOP_W = 8L, STAIR_TOP_N = 64L;
   private static final long COL0 = 0x0101010101010101L, COL7 = COL0 << 7;
   private static final int[] SLOPE_DX = {0, -1, -1, -1, 0, 1, 1, 1}, SLOPE_DY = {-1, -1, 0, 1, 1, 1, 0, -1}; // IsoDirections: N NW W SW S SE E NE

   /** What is known of one level of a chunk: bit y * 8 + x. */
   private static final class Level {
      long walk; // floor or stairs
      long up; // a staircase's top step or a slope: leads one level up
      byte[] upTo; // for those squares the side it leads to: (dy + 1) * 3 + dx + 1
      long[] part = NONE; // the connected parts, each a mask
      int[] node = NO_NODE; // their elements
   }

   private static final class Chunk {
      final int wx, wy;
      int loadId, min, max;
      Level[] levels;

      Chunk(int wx, int wy) {
         this.wx = wx;
         this.wy = wy;
      }

      Level level(int z) {
         return z < this.min || z > this.max ? null : this.levels[z - this.min];
      }
   }

   private static final long[] NONE = new long[0];
   private static final int[] NO_NODE = new int[0];

   private final HashMap<Long, Chunk> chunks = new HashMap<>();
   private int[] parent = new int[4096]; // elements 0..63 are whole levels
   private int[] size = new int[4096];
   private int nodes, live;
   private boolean stale; // a connection may have gone since the sets were built
   private long whole; // the levels that are one element
   private volatile long vehicleLevels = 1L << GROUND;
   private int rebuilds;

   public PathReach() {
      this.clearSets();
   }

   // ---------------------------------------------------------------- the disjoint sets

   private void clearSets() {
      for (int i = 0; i < LEVELS; i++) {
         this.parent[i] = i;
         this.size[i] = 1;
      }
      this.nodes = LEVELS;
      this.live = 0;
      this.stale = false;
   }

   private int add() {
      if (this.nodes == this.parent.length) {
         this.parent = Arrays.copyOf(this.parent, this.nodes * 2);
         this.size = Arrays.copyOf(this.size, this.nodes * 2);
      }
      this.parent[this.nodes] = this.nodes;
      this.size[this.nodes] = 1;
      return this.nodes++;
   }

   private int find(int a) {
      int[] p = this.parent;
      while (p[a] != a) a = p[a] = p[p[a]]; // path halving
      return a;
   }

   private void union(int a, int b) {
      a = this.find(a);
      b = this.find(b);
      if (a == b) return;
      if (this.size[a] < this.size[b]) {
         int t = a;
         a = b;
         b = t;
      }
      this.parent[b] = a;
      this.size[a] += this.size[b];
   }

   // ---------------------------------------------------------------- the world, as the library is told about it

   private static long key(int wx, int wy) {
      return (long)wx << 32 | wy & 0xFFFFFFFFL;
   }

   /** The buffer of ChunkUpdateTask: levels min..max (+ 32), 64 x (bits, cost) a level, then the slopes. Read by index, its position stays. */
   public void chunk(int loadId, int wx, int wy, ByteBuffer bb) {
      this.takeVehicleLevels();
      Chunk old = this.chunks.get(key(wx, wy));
      if (old != null) this.drop(old);
      Chunk c = new Chunk(wx, wy);
      int at = bb.position();
      c.loadId = loadId;
      c.min = bb.getInt(at);
      c.max = bb.getInt(at + 4);
      at += 8;
      c.levels = new Level[c.max - c.min + 1];
      for (int i = 0; i < c.levels.length; i++) {
         Level l = c.levels[i] = new Level();
         for (int s = 0; s < 64; s++, at += 10) set(l, s, bb.getLong(at), 8);
      }
      int slopes = bb.getShort(at);
      at += 2;
      for (int i = 0; i < slopes; i++, at += 12) {
         Level l = c.level(bb.get(at + 2));
         if (l != null) slope(l, bb.get(at + 1) << 3 | bb.get(at), bb.get(at + 3));
      }
      this.chunks.put(key(wx, wy), c);
      for (int i = 0; i < c.levels.length; i++) this.parts(c.levels[i], c.min + i);
      this.link(c);
      if (this.nodes > 8192 && this.nodes > 4 * (this.live + LEVELS)) this.rebuild();
   }

   public void remove(int wx, int wy) {
      Chunk c = this.chunks.remove(key(wx, wy));
      if (c != null) this.drop(c);
   }

   /** z + 32 and slope 8 = none, as the library gets them. */
   public void square(int loadId, int x, int y, int z, long bits, int slope) {
      Chunk c = this.chunks.get(key(x >> 3, y >> 3));
      if (c == null) return;
      Level l = c.level(z);
      if (l == null) {
         if (z < 0 || z >= LEVELS || (bits & FLOOR) == 0L && slope == 8) return;
         int min = Math.min(z, c.min), max = Math.max(z, c.max); // the library makes the missing levels
         Level[] levels = new Level[max - min + 1];
         for (int i = 0; i < levels.length; i++) {
            Level had = c.level(min + i);
            levels[i] = had != null ? had : new Level();
         }
         c.levels = levels;
         c.min = min;
         c.max = max;
         l = c.level(z);
      }
      int s = (y & 7) << 3 | x & 7;
      long bit = 1L << s, walk = l.walk, up = l.up;
      byte to = l.upTo == null ? 0 : l.upTo[s];
      if (loadId != c.loadId) { // for another load of this chunk: the library may ignore it, so it may only add
         if ((bits & FLOOR) != 0L) l.walk |= bit;
         if ((bits & (STAIR_TOP_N | STAIR_TOP_W)) != 0L) slope(l, s, (bits & STAIR_TOP_N) != 0L ? 0 : 2);
         else if (slope >= 0 && slope < 8) slope(l, s, slope);
      } else {
         set(l, s, bits, slope);
      }
      if (l.walk == walk && l.up == up && (l.upTo == null ? 0 : l.upTo[s]) == to) return;
      this.takeVehicleLevels();
      this.live -= l.node.length;
      this.stale = true;
      this.parts(l, z);
      this.link(c);
   }

   private static void set(Level l, int s, long bits, int slope) {
      long bit = 1L << s;
      if ((bits & FLOOR) != 0L) l.walk |= bit;
      else l.walk &= ~bit;
      l.up &= ~bit;
      if (l.upTo != null) l.upTo[s] = 0;
      if ((bits & STAIR_TOP_N) != 0L) slope(l, s, 0);
      else if ((bits & STAIR_TOP_W) != 0L) slope(l, s, 2);
      else if (slope >= 0 && slope < 8) slope(l, s, slope);
   }

   private static void slope(Level l, int s, int direction) {
      if (l.upTo == null) l.upTo = new byte[64];
      l.up |= 1L << s;
      l.upTo[s] = (byte)((SLOPE_DY[direction & 7] + 1) * 3 + SLOPE_DX[direction & 7] + 1);
   }

   /** Any thread: a vehicle stands on this level (the game's z). */
   public void vehicleOn(float z) {
      long bits = 0L;
      for (int i = -1; i <= 1; i++) { // on a ramp it belongs to either level
         int level = (int)Math.floor(z + i * 0.5F) + GROUND;
         if (level >= 0 && level < LEVELS) bits |= 1L << level;
      }
      if ((bits & ~this.vehicleLevels) != 0L) {
         synchronized (this) {
            this.vehicleLevels |= bits;
         }
      }
   }

   private void takeVehicleLevels() {
      long now = this.vehicleLevels;
      if (now != this.whole) {
         this.whole = now;
         this.rebuild();
      }
   }

   private void drop(Chunk c) {
      for (Level l : c.levels) this.live -= l.node.length;
      this.stale = true;
   }

   // ---------------------------------------------------------------- chunk levels to elements

   private static long spread(long m) {
      long row = m | (m & ~COL7) << 1 | (m & ~COL0) >>> 1;
      return row | row << 8 | row >>> 8;
   }

   /** The connected parts of a level, found with whole-board steps. */
   private void parts(Level l, int z) {
      l.part = NONE;
      l.node = NO_NODE;
      if ((this.whole >>> z & 1L) != 0L) return;
      long left = l.walk;
      while (left != 0L) {
         long part = Long.lowestOneBit(left), grown;
         while ((grown = spread(part) & left) != part) part = grown;
         left &= ~part;
         int n = l.part.length;
         l.part = Arrays.copyOf(l.part, n + 1);
         l.node = Arrays.copyOf(l.node, n + 1);
         l.part[n] = part;
         l.node[n] = this.add();
         this.live++;
      }
   }

   private void link(Chunk c) {
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            Chunk o = dx == 0 && dy == 0 ? c : this.chunks.get(key(c.wx + dx, c.wy + dy));
            if (o == null) continue;
            if (o != c) this.join(c, o, dx, dy);
            this.stairs(o);
         }
      }
   }

   private void join(Chunk c, Chunk o, int dx, int dy) {
      for (int z = Math.max(c.min, o.min), top = Math.min(c.max, o.max); z <= top; z++) {
         Level a = c.level(z), b = o.level(z);
         for (int i = 0; i < a.part.length; i++) {
            long reach = shifted(a.part[i], dx, dy);
            if (reach == 0L) continue;
            for (int j = 0; j < b.part.length; j++) {
               if ((reach & b.part[j]) != 0L) this.union(a.node[i], b.node[j]);
            }
         }
      }
   }

   /** The squares of the chunk at (dx, dy) that touch a square of this part. */
   private static long shifted(long m, int dx, int dy) {
      if (dx == 1) m = (m & COL7) >>> 7;
      else if (dx == -1) m = (m & COL0) << 7;
      if (dy == 1) m >>>= 56;
      else if (dy == -1) m <<= 56;
      if (dy == 0) m |= m << 8 | m >>> 8;
      if (dx == 0) m |= (m & ~COL7) << 1 | (m & ~COL0) >>> 1;
      return m;
   }

   /** Every staircase and slope of the chunk joins what is round its foot with what is round the square it leads to. */
   private void stairs(Chunk c) {
      for (int z = c.min; z <= c.max; z++) {
         Level l = c.level(z);
         for (long m = l.up; m != 0L; m &= m - 1L) {
            int s = Long.numberOfTrailingZeros(m), to = l.upTo[s];
            int x = c.wx * CPW + (s & 7), y = c.wy * CPW + (s >> 3);
            int first = -1;
            for (int k = 0; k < 18; k++) {
               boolean above = k >= 9;
               int nx = x + k % 9 % 3 - 1 + (above ? to % 3 - 1 : 0), ny = y + k % 9 / 3 - 1 + (above ? to / 3 - 1 : 0);
               int n = this.node(nx, ny, above ? z + 1 : z);
               if (n < 0) continue;
               if (first < 0) first = n;
               else this.union(first, n);
            }
         }
      }
   }

   private void rebuild() {
      this.clearSets();
      this.rebuilds++;
      for (Chunk c : this.chunks.values()) {
         for (int i = 0; i < c.levels.length; i++) this.parts(c.levels[i], c.min + i);
      }
      for (Chunk c : this.chunks.values()) {
         this.stairs(c);
         for (int k = 0; k < 4; k++) { // each pair of chunks once: E, SW, S, SE
            int dx = k == 0 ? 1 : k - 2, dy = k == 0 ? 0 : 1;
            Chunk o = this.chunks.get(key(c.wx + dx, c.wy + dy));
            if (o != null) this.join(c, o, dx, dy);
         }
      }
   }

   private int node(int x, int y, int z) {
      Chunk c = this.chunks.get(key(x >> 3, y >> 3));
      Level l = c == null ? null : c.level(z);
      long bit = 1L << ((y & 7) << 3 | x & 7);
      if (l == null || (l.walk & bit) == 0L) return -1;
      if ((this.whole >>> z & 1L) != 0L) return z;
      for (int i = 0; i < l.part.length; i++) {
         if ((l.part[i] & bit) != 0L) return l.node[i];
      }
      return -1;
   }

   /** True: no path exists, whoever walks. False: not known. The game's coordinates. */
   public boolean unreachable(float x1, float y1, float z1, float x2, float y2, float z2) {
      this.takeVehicleLevels();
      int ax = (int)Math.floor(x1), ay = (int)Math.floor(y1), az = (int)Math.floor(z1 + 32.0F);
      int bx = (int)Math.floor(x2), by = (int)Math.floor(y2), bz = (int)Math.floor(z2 + 32.0F);
      if (az == bz && (this.whole >>> az & 1L) != 0L) return false; // nearly every request: both on the ground
      int a = this.node(ax, ay, az), b = this.node(bx, by, bz);
      if (a < 0 || b < 0) return false;
      if (this.find(a) != this.find(b)) return true;
      if (!this.stale) return false;
      this.rebuild();
      return this.find(this.node(ax, ay, az)) != this.find(this.node(bx, by, bz));
   }

   // ---------------------------------------------------------------- the game's side

   public static volatile PathReach world = new PathReach();
   public static final boolean ON = Overrides.enabled() && Config.PATH_REACH;
   public static final boolean TIMED = !"off".equals(Config.DEV_PATH_REACH), CHECK = "check".equals(Config.DEV_PATH_REACH), RECORD = "record".equals(Config.DEV_PATH_REACH);
   public static final boolean FED = (ON || CHECK) && !RECORD;

   private static final ConcurrentHashMap<Object, Long> ASKED = new ConcurrentHashMap<>();
   private static final int[] WAITS = new int[240]; // answers by waiting time, 8 steps a doubling from 1 us
   private static long requests, failed, skipped, libraryNs, failedNs, sureNs, askNs, feedNs, wrong, waitNs, answers, mostNs;
   private static int logged;

   public static void newWorld(int minX, int minY, int width, int height) {
      world = new PathReach();
      ASKED.clear();
      if (RECORD) trace(0, null, minX, minY, width, height);
   }

   private static java.io.DataOutputStream tape;

   /** Dev (record): everything the library is given, in order, for tools/pathreplay: kind (byte), ns (long), count (byte) ints, bytes (int + that many). 0 world, 1 chunk, 2 chunk gone, 3 square, 4 / 5 / 6 vehicle added / moved / gone, 7 update, 8 search. */
   public static synchronized void trace(int kind, ByteBuffer bb, int... args) {
      try {
         if (tape == null) tape = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(zombie.ZomboidFileSystem.instance.getCacheDir() + java.io.File.separator + "pzopt-pathtrace.bin"), 1 << 20));
         tape.writeByte(kind);
         tape.writeLong(System.nanoTime());
         tape.writeByte(args.length);
         for (int v : args) tape.writeInt(v);
         byte[] bytes = new byte[bb == null ? 0 : bb.limit()];
         if (bb != null) bb.get(0, bytes);
         tape.writeInt(bytes.length);
         tape.write(bytes);
      } catch (java.io.IOException e) {
         Log.warn("path reach: trace: " + e);
      }
   }

   public static void traceSearch(Object request, ByteBuffer bb, int result, long ns, int queued) {
      Long asked = ASKED.get(request);
      long wait = asked == null ? 0L : System.nanoTime() - asked;
      trace(8, bb, result, (int)Math.min(Integer.MAX_VALUE, ns), (int)Math.min(Integer.MAX_VALUE, wait / 1000L), queued);
   }

   /** Path finder's thread, instead of the library's search: true = answered here, there is no path. */
   public static boolean noWay(float x1, float y1, float z1, float x2, float y2, float z2) {
      if (!FED) return false;
      if (!TIMED) return world.unreachable(x1, y1, z1, x2, y2, z2);
      long t0 = System.nanoTime();
      boolean no = world.unreachable(x1, y1, z1, x2, y2, z2);
      askNs += System.nanoTime() - t0;
      if (no) skipped++;
      return no;
   }

   /** Dev: one search of the library, its time and result, and whether the sets had ruled it out. */
   public static void searched(float x1, float y1, float z1, float x2, float y2, float z2, int result, long ns, boolean ruledOut) {
      requests++;
      libraryNs += ns;
      if (result != 1) {
         failed++;
         failedNs += ns;
      }
      if (ruledOut) {
         sureNs += ns;
         if (result == 1) wrong++;
      }
      if (logged < 60 && (ruledOut && result == 1 || result != 1 && ns > 1_000_000L && !ruledOut)) {
         logged++;
         Log.info(String.format("path reach: %s from %.1f,%.1f,%.1f to %.1f,%.1f,%.1f, %.2f ms", ruledOut ? "WRONG, a path exists" : "a long search failed", x1, y1, z1, x2, y2, z2, ns / 1e6));
      }
   }

   public static void fed(long ns) {
      feedNs += ns;
   }

   public static void asked(Object request) {
      ASKED.put(request, System.nanoTime());
   }

   public static void answered(Object request, boolean cancelled) {
      Long t = ASKED.remove(request);
      if (t == null || cancelled) return;
      long ns = System.nanoTime() - t;
      answers++;
      waitNs += ns;
      mostNs = Math.max(mostNs, ns);
      WAITS[(int)Math.min(WAITS.length - 1, Math.max(0.0, Math.log(ns / 1000.0) / Math.log(2.0) * 8.0))]++;
   }

   private static double wait(double share) {
      long n = 0L;
      for (int i = 0; i < WAITS.length; i++) {
         if ((n += WAITS[i]) >= share * answers && n > 0L) return Math.pow(2.0, (i + 1) / 8.0) / 1000.0;
      }
      return 0.0;
   }

   /** Dev: the largest floors above ground near a place that nothing leads up to, "x,y,z squares" (a start= for a run; read off the path finder's thread, at the end of a run). */
   private static String islands(int x, int y) {
      PathReach w = world;
      HashMap<Integer, int[]> found = new HashMap<>();
      int ground = w.find(GROUND);
      for (Chunk c : w.chunks.values().toArray(new Chunk[0])) {
         if (Math.abs(c.wx * CPW - x) > 64 || Math.abs(c.wy * CPW - y) > 64) continue;
         for (int z = Math.max(c.min, GROUND + 1); z <= c.max; z++) {
            Level l = c.level(z);
            for (int i = 0; i < l.part.length; i++) {
               int root = w.find(l.node[i]), n = Long.bitCount(l.part[i]);
               if (root == ground) continue;
               int[] f = found.computeIfAbsent(root, k -> new int[5]);
               f[0] += n;
               if (n > f[4]) {
                  int s = Long.numberOfTrailingZeros(l.part[i] & 0x00003C3C3C3C0000L) & 63;
                  f[1] = c.wx * CPW + (s & 7);
                  f[2] = c.wy * CPW + (s >> 3);
                  f[3] = z - GROUND;
                  f[4] = n;
               }
            }
         }
      }
      return found.values().stream().sorted((p, q) -> q[0] - p[0]).limit(12).map(f -> f[1] + "," + f[2] + "," + f[3] + " " + f[0]).collect(java.util.stream.Collectors.joining("; "));
   }

   /** For pzopt-bench.out. */
   public static String describe() {
      if (RECORD) synchronized (PathReach.class) {
         try {
            if (tape != null) tape.flush();
         } catch (java.io.IOException e) {
            Log.warn("path reach: trace: " + e);
         }
      }
      PathReach w = world;
      if (TIMED && FED && zombie.characters.IsoPlayer.getInstance() != null) {
         try {
            Log.info("path reach: floors no way leads up to: " + islands((int)zombie.characters.IsoPlayer.getInstance().getX(), (int)zombie.characters.IsoPlayer.getInstance().getY()));
         } catch (RuntimeException e) {
            Log.info("path reach: floors not read, the path finder was changing them: " + e);
         }
      }
      return String.format(java.util.Locale.ROOT, "on=%b mode=%s searches=%d failed=%d ruled_out=%d wrong=%d search_ms=%.1f failed_ms=%.1f ruled_out_ms=%.2f ask_ms=%.2f feed_ms=%.2f answers=%d wait_ms_mean=%.2f p50=%.2f p99=%.2f max=%.1f chunks=%d elements=%d rebuilds=%d",
         ON, Config.DEV_PATH_REACH, requests, failed, skipped, wrong, libraryNs / 1e6, failedNs / 1e6, sureNs / 1e6, askNs / 1e6, feedNs / 1e6, answers, answers == 0L ? 0.0 : waitNs / 1e6 / answers, wait(0.5), wait(0.99), mostNs / 1e6,
         w.chunks.size(), w.live, w.rebuilds);
   }
}
