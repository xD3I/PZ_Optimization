package pzopt;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Random;
import zombie.pathfind.nativeCode.PathfindNative;

/**
 * pathReach: what the union-find rules out must be out of reach. Random worlds (floors on five levels, walls, solids, stairs, slopes, vehicles) that change
 * as in the game (chunks unloaded and loaded, squares changed, vehicles moved), with every answer compared to (1) a flood fill written out over
 * the same rules, which must agree exactly, and (2) the game's own path finder library, which must find no path wherever the sets say there is none.
 */
public class PathReachTest {
   static final int SIDE = 7, N = SIDE * 8, LOW = 30, LEVELS = 5, OX = 40, OY = 40, GROUND = 32; // levels 30..34 = two basements, ground, two floors
   static final long SOLID = 1, WALL_W = 2, WALL_N = 4, FLOOR = 512, SOLID_TRANS = 1024, WINDOW_N = 4096, PATH_W = 8192, PATH_N = 16384, THUMP_W = 32768, THUMP_N = 65536;
   static final long STAIRS = 504;
   static final int[] DX = {0, -1, -1, -1, 0, 1, 1, 1}, DY = {-1, -1, 0, 1, 1, 1, 0, -1};
   static boolean library;
   static Random r;
   static long[][][] w; // z, y, x
   static byte[][][] slope; // 8 = none
   static boolean[][] loaded;
   static int[][] loadId;
   static float[][] cars; // x, y, z(+32) or null
   static boolean[] carLevel;
   static PathReach reach;
   static final ByteBuffer request = ByteBuffer.allocateDirect(47), path = ByteBuffer.allocateDirect(3072);

   public static void main(String[] args) {
      library = load();
      long asked = 0, no = 0, failed = 0, wrong = 0, differs = 0, failedNs = 0, caughtNs = 0, askNs = 0, foundNs = 0;
      int worlds = args.length > 0 ? Integer.parseInt(args[0]) : 12;
      for (int world = 0; world < worlds; world++) {
         r = new Random(1000 + world);
         make();
         for (int step = 0; step < 12; step++) {
            for (int q = 0; q < 60; q++) {
               int[] a = place(), b = r.nextInt(3) == 0 ? near(a) : place();
               long t0 = System.nanoTime();
               boolean ruledOut = reach.unreachable(OX * 8 + a[0] + 0.5F, OY * 8 + a[1] + 0.5F, a[2] - 32, OX * 8 + b[0] + 0.5F, OY * 8 + b[1] + 0.5F, b[2] - 32);
               askNs += System.nanoTime() - t0;
               asked++;
               if (ruledOut) no++;
               if (ruledOut != floodSaysNo(a, b)) {
                  if (differs++ < 5) System.out.println("differs from the flood fill: world " + world + " step " + step + " " + Arrays.toString(a) + " -> " + Arrays.toString(b) + " sets say no=" + ruledOut);
               }
               if (!library) continue;
               t0 = System.nanoTime();
               int result = search(r.nextInt(3) == 0 ? 1 : 2, a, b);
               long ns = System.nanoTime() - t0;
               if (result == 1) {
                  foundNs += ns;
                  if (ruledOut && wrong++ < 5) System.out.println("WRONG: the library has a path: world " + world + " step " + step + " " + Arrays.toString(a) + " -> " + Arrays.toString(b));
               } else {
                  failed++;
                  failedNs += ns;
                  if (ruledOut) caughtNs += ns;
               }
            }
            change();
         }
         if (library) PathfindNative.destroyWorld();
      }
      System.out.printf("%d questions, %d ruled out, %.2f us each%n", asked, no, askNs / 1e3 / asked);
      if (library) System.out.printf("library: %d of the searches failed (%.1f ms; %.1f ms of it ruled out by the sets), found ones took %.1f ms%n", failed, failedNs / 1e6, caughtNs / 1e6, foundNs / 1e6);
      else System.out.println("comparison with the path finder library skipped: not loadable on this machine");
      if (differs != 0 || wrong != 0) throw new AssertionError(differs + " answers differ from the flood fill, " + wrong + " wrong against the library");
      if (no < asked / 100) throw new AssertionError("only " + no + " questions ruled out: the worlds test nothing");
      System.out.println("PathReachTest ok");
   }

   static boolean load() {
      String shaders = System.getProperty("pzopt.shaders", "/games/steamapps/common/ProjectZomboid/projectzomboid/media/shaders");
      File game = new File(shaders).getParentFile().getParentFile();
      for (String name : new String[] {"natives/libPZPathFind64.so", "libPZPathFind.dylib", "natives/libPZPathFind.dylib", "linux64/libPZPathFind64.so"}) {
         File f = new File(game, name);
         if (!f.isFile()) continue;
         try {
            System.load(f.getAbsolutePath());
            return true;
         } catch (UnsatisfiedLinkError e) {
            System.out.println(f + ": " + e.getMessage());
         }
      }
      return false;
   }

   // ---------------------------------------------------------------- the world

   static void make() {
      w = new long[LEVELS][N][N];
      slope = new byte[LEVELS][N][N];
      for (byte[][] z : slope) for (byte[] row : z) Arrays.fill(row, (byte)8);
      loaded = new boolean[SIDE][SIDE];
      loadId = new int[SIDE][SIDE];
      cars = new float[4][];
      carLevel = new boolean[64];
      reach = new PathReach();
      double floors = 0.15 + r.nextDouble() * 0.6;
      for (int z = 0; z < LEVELS; z++) {
         boolean ground = z + LOW == GROUND;
         for (int y = 0; y < N; y++) for (int x = 0; x < N; x++) w[z][y][x] = ground && r.nextInt(50) != 0 ? FLOOR : 0;
         if (!ground) for (int k = 0, n = (int)(floors * 40); k < n; k++) { // rooms
            int x0 = r.nextInt(N), y0 = r.nextInt(N), ww = 1 + r.nextInt(12), hh = 1 + r.nextInt(12);
            for (int y = y0; y < Math.min(N, y0 + hh); y++) for (int x = x0; x < Math.min(N, x0 + ww); x++) w[z][y][x] |= FLOOR;
         }
         for (int k = 0; k < 90; k++) wall(z, r.nextInt(N), r.nextInt(N), 1 + r.nextInt(9), r.nextBoolean(), r.nextInt(6));
         for (int k = 0; k < 40; k++) w[z][r.nextInt(N)][r.nextInt(N)] |= r.nextBoolean() ? SOLID : SOLID_TRANS;
      }
      for (int k = 0; k < 12; k++) { // two floors of a level that touch at the corner of four chunks only
         int z = r.nextInt(LEVELS), cx = (1 + r.nextInt(SIDE - 1)) * 8, cy = (1 + r.nextInt(SIDE - 1)) * 8, side = r.nextInt(2);
         if (z + LOW == GROUND) continue;
         for (int y = -4; y < 4; y++) for (int x = -4; x < 4; x++) w[z][cy + y][cx + x] = (x < 0 ^ y < 0) == (side == 1) && Math.abs(x) < 4 && Math.abs(y) < 4 ? FLOOR : 0;
      }
      for (int k = 0, n = r.nextInt(14); k < n; k++) stair();
      for (int k = 0, n = r.nextInt(5); k < n; k++) {
         int z = r.nextInt(LEVELS - 1), y = 1 + r.nextInt(N - 2), x = 1 + r.nextInt(N - 2), d = r.nextInt(4) * 2;
         slope[z][y][x] = (byte)d;
         w[z][y][x] |= FLOOR;
         if (r.nextInt(4) != 0) w[z + 1][y + DY[d]][x + DX[d]] |= FLOOR;
      }
      if (library) PathfindNative.initWorld(0, 0, 10, 10, false);
      for (int cy = 0; cy < SIDE; cy++) for (int cx = 0; cx < SIDE; cx++) if (r.nextInt(12) != 0) sendChunk(cx, cy);
      if (r.nextInt(2) == 0) for (int i = 0; i < cars.length; i++) moveCar(i);
      if (library) PathfindNative.update();
   }

   static void wall(int z, int x, int y, int len, boolean north, int kind) {
      long bits = north ? WALL_N : WALL_W;
      if (kind == 1) bits |= north ? PATH_N : PATH_W;
      if (kind == 2) bits |= north ? PATH_N | THUMP_N : PATH_W | THUMP_W;
      if (kind == 3 && north) bits |= PATH_N | WINDOW_N;
      for (int i = 0; i < len; i++) {
         int xx = north ? x + i : x, yy = north ? y : y + i;
         if (xx < N && yy < N) w[z][yy][xx] |= bits;
      }
   }

   static void stair() {
      int z = r.nextInt(LEVELS - 1), y = 1 + r.nextInt(N - 4), x = 1 + r.nextInt(N - 4);
      boolean north = r.nextBoolean();
      for (int i = 0; i < 3; i++) w[z][north ? y + i : y][north ? x : x + i] = (north ? 64L : 8L) << i | (r.nextBoolean() ? FLOOR : 0);
      int fx = north ? x : x + 3, fy = north ? y + 3 : y;
      if (r.nextInt(5) != 0) w[z][fy][fx] = FLOOR;
      if (r.nextInt(5) != 0) w[z + 1][north ? y - 1 : y][north ? x : x - 1] = FLOOR;
   }

   static void change() {
      for (int k = 0, n = r.nextInt(12); k < n; k++) {
         int z = r.nextInt(LEVELS), y = r.nextInt(N), x = r.nextInt(N);
         switch (r.nextInt(4)) {
            case 0 -> w[z][y][x] = 0;
            case 1 -> w[z][y][x] |= FLOOR;
            case 2 -> { // a staircase taken away
               for (int i = 0; i < 400 && (w[z][y][x] & 72) == 0; i++) { z = r.nextInt(LEVELS); y = r.nextInt(N); x = r.nextInt(N); }
               w[z][y][x] &= ~STAIRS;
            }
            default -> w[z][y][x] ^= r.nextBoolean() ? WALL_N : WALL_W;
         }
         if (!loaded[y >> 3][x >> 3]) continue;
         int id = loadId[y >> 3][x >> 3];
         reach.square(id, OX * 8 + x, OY * 8 + y, z + LOW, w[z][y][x], slope[z][y][x]);
         if (library) PathfindNative.updateSquare((short)id, OX * 8 + x, OY * 8 + y, z + LOW, w[z][y][x], (short)0, slope[z][y][x], 0.0F, slope[z][y][x] == 8 ? 0.0F : 1.0F);
      }
      for (int k = 0, n = r.nextInt(4); k < n; k++) {
         int cx = r.nextInt(SIDE), cy = r.nextInt(SIDE);
         if (loaded[cy][cx] && r.nextInt(3) != 0) {
            loaded[cy][cx] = false;
            if (library) PathfindNative.removeChunk(OX + cx, OY + cy);
            reach.remove(OX + cx, OY + cy);
         } else if (!loaded[cy][cx]) sendChunk(cx, cy);
      }
      if (cars[0] != null) moveCar(r.nextInt(cars.length));
      if (library) PathfindNative.update();
   }

   static void sendChunk(int cx, int cy) {
      ByteBuffer b = ByteBuffer.allocateDirect(8 + LEVELS * 640 + 2 + 64 * LEVELS * 12), s = ByteBuffer.allocate(64 * LEVELS * 12);
      b.putInt(LOW).putInt(LOW + LEVELS - 1);
      int slopes = 0;
      for (int z = 0; z < LEVELS; z++) for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
         b.putLong(w[z][cy * 8 + y][cx * 8 + x]).putShort((short)0);
         byte d = slope[z][cy * 8 + y][cx * 8 + x];
         if (d == 8) continue;
         s.put((byte)x).put((byte)y).put((byte)(z + LOW)).put(d).putFloat(0.0F).putFloat(1.0F);
         slopes++;
      }
      b.putShort((short)slopes).put(s.flip()).flip();
      loadId[cy][cx] = 1 + (loadId[cy][cx] + 1) % 1000;
      loaded[cy][cx] = true;
      if (library) PathfindNative.updateChunk((short)loadId[cy][cx], OX + cx, OY + cy, b);
      reach.chunk(loadId[cy][cx], OX + cx, OY + cy, b);
   }

   static void moveCar(int i) {
      boolean fresh = cars[i] == null;
      int z = r.nextInt(6) != 0 ? GROUND : LOW + r.nextInt(LEVELS);
      float x = OX * 8 + 4 + r.nextFloat() * (N - 8), y = OY * 8 + 4 + r.nextFloat() * (N - 8);
      cars[i] = new float[] {x, y, z};
      reach.vehicleOn(z - 32);
      for (int d = -1; d <= 1; d++) if (Math.floor(z - 32 + d * 0.5) + 32 >= 0) carLevel[(int)Math.floor(z - 32 + d * 0.5) + 32] = true;
      if (!library) return;
      ByteBuffer b = ByteBuffer.allocateDirect(256);
      b.putInt(i + 1);
      for (float grow : new float[] {0.0F, 0.3F}) {
         float hw = 0.9F + grow, hl = 2.2F + grow;
         b.putFloat(x - hw).putFloat(y - hl).putFloat(x + hw).putFloat(y - hl).putFloat(x + hw).putFloat(y + hl).putFloat(x - hw).putFloat(y + hl).putFloat(z);
      }
      b.putFloat(1.0F).put((byte)0);
      if (fresh) PathfindNative.addVehicle(b);
      else PathfindNative.teleportVehicle(b);
   }

   static int[] place() {
      for (int i = 0; ; i++) {
         int z = r.nextInt(LEVELS), y = r.nextInt(N), x = r.nextInt(N);
         if ((w[z][y][x] & (FLOOR | STAIRS)) != 0 || i > 20 && r.nextInt(8) == 0) return new int[] {x, y, z + LOW};
      }
   }

   /** A place a few squares away, for the connections only neighbours have. */
   static int[] near(int[] a) {
      for (int i = 0; i < 40; i++) {
         int x = a[0] + r.nextInt(11) - 5, y = a[1] + r.nextInt(11) - 5;
         if (walk(x, y, a[2])) return new int[] {x, y, a[2]};
      }
      return place();
   }

   static int search(int mover, int[] a, int[] b) {
      request.clear();
      request.putFloat(OX * 8 + a[0] + 0.5F).putFloat(OY * 8 + a[1] + 0.5F).putFloat(a[2]).putFloat(OX * 8 + b[0] + 0.5F).putFloat(OY * 8 + b[1] + 0.5F).putFloat(b[2]);
      request.putInt(mover).put((byte)0);
      for (int i = 0; i < 7; i++) request.put((byte)(r.nextInt(3) == 0 ? 0 : 1)); // crawls, thumps, climbs, has a target, bends
      request.putInt(0).putInt(63).put((byte)0).put((byte)r.nextInt(2)).put((byte)0);
      path.clear();
      return PathfindNative.findPath(request, path);
   }

   // ---------------------------------------------------------------- the same rules, written out

   static boolean walk(int x, int y, int z) {
      return z >= LOW && z < LOW + LEVELS && x >= 0 && y >= 0 && x < N && y < N && loaded[y >> 3][x >> 3] && (w[z - LOW][y][x] & (FLOOR | STAIRS)) != 0;
   }

   static boolean whole(int z) {
      return z == GROUND || carLevel[z];
   }

   static boolean floodSaysNo(int[] a, int[] b) {
      if (!walk(a[0], a[1], a[2]) || !walk(b[0], b[1], b[2])) return false;
      boolean[][][] seen = new boolean[LEVELS][N][N];
      boolean[] levelSeen = new boolean[LEVELS];
      ArrayDeque<int[]> q = new ArrayDeque<>();
      q.add(a);
      seen[a[2] - LOW][a[1]][a[0]] = true;
      while (!q.isEmpty()) {
         int[] p = q.poll();
         int x = p[0], y = p[1], z = p[2];
         if (x == b[0] && y == b[1] && z == b[2]) return false;
         if (whole(z) && !levelSeen[z - LOW]) {
            levelSeen[z - LOW] = true;
            for (int yy = 0; yy < N; yy++) for (int xx = 0; xx < N; xx++) visit(seen, q, xx, yy, z);
         }
         for (int d = 0; d < 8; d++) visit(seen, q, x + DX[d], y + DY[d], z);
         // a staircase or slope whose foot or head is within a square of here
         for (int dz = -1; dz <= 0; dz++) for (int yy = Math.max(0, y - 2); yy <= Math.min(N - 1, y + 2); yy++) for (int xx = Math.max(0, x - 2); xx <= Math.min(N - 1, x + 2); xx++) {
            int foot = z + dz;
            if (foot < LOW || foot >= LOW + LEVELS || !loaded[yy >> 3][xx >> 3]) continue;
            long bits = w[foot - LOW][yy][xx];
            int to = (bits & 64) != 0 ? 0 : (bits & 8) != 0 ? 2 : slope[foot - LOW][yy][xx];
            if (to == 8) continue;
            int hx = xx + DX[to], hy = yy + DY[to];
            boolean here = dz == 0 ? Math.abs(xx - x) <= 1 && Math.abs(yy - y) <= 1 : Math.abs(hx - x) <= 1 && Math.abs(hy - y) <= 1;
            if (!here) continue;
            for (int ey = -1; ey <= 1; ey++) for (int ex = -1; ex <= 1; ex++) {
               visit(seen, q, xx + ex, yy + ey, foot);
               visit(seen, q, hx + ex, hy + ey, foot + 1);
            }
         }
      }
      return true;
   }

   static void visit(boolean[][][] seen, ArrayDeque<int[]> q, int x, int y, int z) {
      if (!walk(x, y, z) || seen[z - LOW][y][x]) return;
      seen[z - LOW][y][x] = true;
      q.add(new int[] {x, y, z});
   }
}
