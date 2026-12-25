package pzopt;
import java.io.*; import java.nio.ByteBuffer; import java.util.*; import zombie.pathfind.nativeCode.PathfindNative;
/** Replays a recorded path finder trace into the real library and asks a wall-aware flood fill (the most able mover, vehicles ignored) about every search. */
public class PathReplay {
   static final Map<Long, long[][]> ch = new HashMap<>(); static final Map<Long, int[]> lo = new HashMap<>(); // chunk -> level -> 64 bits words; {min, max}
   static long key(int x, int y) { return (long)x << 32 | y & 0xFFFFFFFFL; }
   static long sq(int x, int y, int z) { long k = key(x >> 3, y >> 3); int[] m = lo.get(k); if (m == null || z < m[0] || z > m[1]) return -1L; return ch.get(k)[z - m[0]][(y & 7) * 8 + (x & 7)]; } // -1 = none
   static boolean has(long s, long b) { return s != -1L && (s & b) != 0; }
   static boolean walk(long s) { return has(s, 512 | 504); }
   static boolean solid(int x, int y, int z) { long s = sq(x, y, z); if (has(s, 1)) return true; if (!has(s, 1024)) return false;
      if (has(s, 2048 | 4096 | 0x3000000L)) return false; return !has(sq(x, y + 1, z), 4096 | 0x1000000L) && !has(sq(x + 1, y, z), 2048 | 0x2000000L); }
   static boolean openN(int x, int y, int z) { // may anybody cross the north edge of this square, either way
      long s = sq(x, y, z), n = sq(x, y - 1, z); if (!walk(s) || !walk(n)) return false;
      if (has(s, 64) || has(s, 56) || has(n, 56)) return false;
      if ((solid(x, y, z) && !has(s, 131072)) && (solid(x, y - 1, z) && !has(n, 131072))) return false; // solid both sides; one solid side can be left
      boolean path = has(s, 16384) || has(n, 131072 | 524288); boolean wall = has(s, 4) || has(n, 524288);
      return !wall || path; }
   static boolean openW(int x, int y, int z) {
      long s = sq(x, y, z), w = sq(x - 1, y, z); if (!walk(s) || !walk(w)) return false;
      if (has(s, 8) || has(s, 448) || has(w, 448)) return false;
      if ((solid(x, y, z) && !has(s, 131072)) && (solid(x - 1, y, z) && !has(w, 131072))) return false;
      boolean path = has(s, 8192) || has(w, 131072 | 262144); boolean wall = has(s, 2) || has(w, 262144);
      return !wall || path; }
   /** squares reached from a before b is found; -found-count when b is reached */
   static int flood(int[] a, int[] b, int limit) {
      HashSet<Long> seen = new HashSet<>(); ArrayDeque<int[]> q = new ArrayDeque<>(); q.add(a); seen.add(id(a));
      while (!q.isEmpty()) { int[] p = q.poll(); if (p[0] == b[0] && p[1] == b[1] && p[2] == b[2]) return -seen.size(); if (seen.size() > limit) return Integer.MAX_VALUE;
         int x = p[0], y = p[1], z = p[2];
         if (openN(x, y, z)) add(seen, q, x, y - 1, z); if (openN(x, y + 1, z)) add(seen, q, x, y + 1, z); if (openW(x, y, z)) add(seen, q, x - 1, y, z); if (openW(x + 1, y, z)) add(seen, q, x + 1, y, z);
         long s = sq(x, y, z); if (has(s, 64)) add(seen, q, x, y - 1, z + 1); if (has(s, 8)) add(seen, q, x - 1, y, z + 1);
         if (has(sq(x, y + 1, z - 1), 64)) add(seen, q, x, y + 1, z - 1); if (has(sq(x + 1, y, z - 1), 8)) add(seen, q, x + 1, y, z - 1);
      } return seen.size(); }
   static long id(int[] p) { return (long)p[0] << 40 ^ (long)p[1] << 8 ^ p[2]; }
   static void add(HashSet<Long> seen, ArrayDeque<int[]> q, int x, int y, int z) { if (walk(sq(x, y, z))) { int[] p = {x, y, z}; if (seen.add(id(p))) q.add(p); } }
   public static void main(String[] a) throws Exception {
      PathReachTest.library = PathReachTest.load(); ByteBuffer path = ByteBuffer.allocateDirect(3072);
      TreeMap<String, long[]> by = new TreeMap<>(); int n = 0, other = 0; long recNs = 0; Map<String,Integer> goals = new HashMap<>(); int[] ops = new int[9]; List<String> wrong = new ArrayList<>();
      int cars = 0;
      try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(a[0]), 1 << 20))) {
         while (true) { int kind = in.read(); if (kind < 0) break; in.readLong(); int[] v = new int[in.readByte()]; for (int i = 0; i < v.length; i++) v[i] = in.readInt(); byte[] by1 = new byte[in.readInt()]; in.readFully(by1);
            ByteBuffer bb = ByteBuffer.allocateDirect(Math.max(256, by1.length)); bb.put(by1).flip(); ops[kind]++;
            switch (kind) {
               case 0 -> { PathfindNative.initWorld(v[0], v[1], v[2], v[3], false); }
               case 1 -> { PathfindNative.updateChunk(v[0], v[1], v[2], bb); int min = bb.getInt(0), max = bb.getInt(4); long[][] w = new long[max - min + 1][64]; for (int i = 0; i < w.length * 64; i++) w[i / 64][i % 64] = bb.getLong(8 + i * 10); ch.put(key(v[1], v[2]), w); lo.put(key(v[1], v[2]), new int[] {min, max}); }
               case 2 -> { PathfindNative.removeChunk(v[0], v[1]); ch.remove(key(v[0], v[1])); lo.remove(key(v[0], v[1])); }
               case 3 -> { long bits = (long)v[4] << 32 | v[5] & 0xFFFFFFFFL; PathfindNative.updateSquare(v[0], v[1], v[2], v[3], bits, (short)v[6], v[7], Float.intBitsToFloat(v[8]), Float.intBitsToFloat(v[9]));
                  int[] m = lo.get(key(v[1] >> 3, v[2] >> 3)); if (m != null && v[3] >= m[0] && v[3] <= m[1]) ch.get(key(v[1] >> 3, v[2] >> 3))[v[3] - m[0]][(v[2] & 7) * 8 + (v[1] & 7)] = bits; }
               case 4 -> { PathfindNative.addVehicle(bb); cars++; }
               case 5 -> PathfindNative.teleportVehicle(bb);
               case 6 -> { PathfindNative.removeVehicle(v[0]); cars--; }
               case 7 -> PathfindNative.update();
               case 8 -> { path.clear(); long t0 = System.nanoTime(); int res = PathfindNative.findPath(bb, path); long ns = System.nanoTime() - t0; n++; if (res != v[0]) other++; recNs += v[1];
                  int[] s = {(int)Math.floor(bb.getFloat(0)), (int)Math.floor(bb.getFloat(4)), (int)Math.floor(bb.getFloat(8))}, g = {(int)Math.floor(bb.getFloat(12)), (int)Math.floor(bb.getFloat(16)), (int)Math.floor(bb.getFloat(20))};
                  long gs = sq(g[0], g[1], g[2]), ss = sq(s[0], s[1], s[2]); String why;
                  if (gs == -1L) why = "goal not loaded"; else if (ss == -1L) why = "start not loaded"; else if (!walk(gs)) why = "goal without floor"; else if (!walk(ss)) why = "start without floor";
                  else { int f = flood(g, s, 200000); boolean cut = f >= 0; int b = cut ? 0 : 0; if (cut) { int from = flood(s, g, 200000); why = "walls cut it off: smaller side " + (Math.min(f, from) < 10 ? "<10" : Math.min(f, from) < 100 ? "<100" : ">=100") + " squares" + (solid(g[0], g[1], g[2]) ? ", goal solid" : ""); if (res == 1 && wrong.size() < 12) wrong.add(Arrays.toString(s) + "->" + Arrays.toString(g) + " mover " + bb.getInt(24) + " sides " + from + "/" + f + " " + Long.toHexString(ss) + " " + Long.toHexString(gs)); }
                     else why = "connected" + (solid(g[0], g[1], g[2]) ? ", goal solid" : ""); }
                  String t = (bb.getInt(24) == 1 ? "player" : "zombie") + (bb.get(32) != 0 ? " thump" : "") + (bb.get(33) != 0 ? " climb" : "") + (bb.get(29) != 0 ? " crawl" : "");
                  if (res != 1 && why.equals("connected")) { int d = -flood(s, g, 200000); double dist = Math.hypot(s[0]-g[0], s[1]-g[1]);
                     // relax the request one thing at a time: which one makes the library find a way?
                     String fix = "nothing helps"; int[][] tries = {{32,1},{33,1},{29,1},{34,1},{35,1},{45,1},{36,0},{24,1}}; String[] nm = {"canThump","climbFences","canCrawl","hasTarget","canBend","tallFences","minLevel","asPlayer"};
                     ByteBuffer c2 = ByteBuffer.allocateDirect(47);
                     for (int k = 0; k < tries.length; k++) { c2.clear(); c2.put(by1).flip(); if (k == 6) { c2.putInt(36, 0); c2.putInt(40, 63); } else if (k == 7) c2.putInt(24, 1); else c2.put(tries[k][0], (byte)1); path.clear(); if (PathfindNative.findPath(c2, path) == 1) { fix = nm[k]; break; } }
                     if (fix.equals("nothing helps")) { boolean near = false; for (int dx = -1; dx <= 1 && !near; dx++) for (int dy = -1; dy <= 1 && !near; dy++) { c2.clear(); c2.put(by1).flip(); c2.putFloat(12, g[0] + dx + .5f); c2.putFloat(16, g[1] + dy + .5f); path.clear(); near = PathfindNative.findPath(c2, path) == 1; } fix = near ? "a goal one square aside" : "nothing"; 
                        if (fix.equals("nothing")) { boolean st = false; for (int dx = -1; dx <= 1 && !st; dx++) for (int dy = -1; dy <= 1 && !st; dy++) { c2.clear(); c2.put(by1).flip(); c2.putFloat(0, s[0] + dx + .5f); c2.putFloat(4, s[1] + dy + .5f); path.clear(); st = PathfindNative.findPath(c2, path) == 1; } if (st) fix = "a start one square aside"; } }
                     String kk = "  why? helped by: " + fix + (ns > 5e6 ? ", over 5 ms" : ns > 1e6 ? ", 1-5 ms" : ", under 1 ms"); long[] f = by.computeIfAbsent(kk, k -> new long[3]); f[0]++; f[1] += ns; f[2] = Math.max(f[2], ns);
                     if (ns > 5e6 && wrong.size() < 14) wrong.add("SLOW " + Arrays.toString(s) + "->" + Arrays.toString(g) + " flood " + d + " dist " + (int)dist + " levels " + bb.getInt(36) + ".." + bb.getInt(40) + " fix " + fix + " ms " + ns / 1e6); }
                  long[] c = by.computeIfAbsent((res == 1 ? "FOUND  " : "FAILED ") + why, k -> new long[3]); c[0]++; c[1] += ns; c[2] = Math.max(c[2], ns);
                  long[] e = by.computeIfAbsent("mover " + t + (res == 1 ? " found" : " failed"), k -> new long[3]); e[0]++; e[1] += ns;
                  if (res != 1) goals.merge(g[0] + "," + g[1] + "," + (g[2] - 32) + " " + why, 1, Integer::sum); }
            } } } catch (EOFException e) { System.out.println("trace ends early"); }
      System.out.println("ops world/chunk/gone/square/car+/car~/car-/update/search " + Arrays.toString(ops) + "; result differs from the game's in " + other + "; recorded library time " + recNs / 1000000 + " ms");
      by.forEach((k, c) -> System.out.printf("%-75s %6d  %9.1f ms  mean %6.2f max %6.1f%n", k, c[0], c[1] / 1e6, c[1] / 1e6 / c[0], c[2] / 1e6));
      wrong.forEach(w -> System.out.println(w));
      goals.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(12).forEach(e -> System.out.println("failed goal " + e));
   }
}
