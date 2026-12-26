package rig;

import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;

/**
 * Replays a recording of the lighting library's calls (devLightRecord) outside the game.
 *   java -cp out rig.Replay <recording> <first engine> [second engine]
 * engines: native:<path to libLighting64.so> (each gets its own copy and class loader), java.
 * With two, every square of every level is compared after each swap. -Dmax=N stops after N updates, -Dskip=N compares from there,
 * -Dreadall=true reads every square (else three in four, so the "dirty" bit of an unread square is carried on as in the game).
 */
public final class Replay {
   static Engine open(String spec, Path tmp) throws Exception {
      if (spec.equals("java")) return new Engine.Java();
      Path lib = Files.createTempFile(tmp, "light", ".so");
      Files.copy(Path.of(spec.substring(7)), lib, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      var url = Replay.class.getProtectionDomain().getCodeSource().getLocation();
      // child first for the binding class and the adapter, so that each copy of the library has its own LightingJNI
      ClassLoader cl = new java.net.URLClassLoader(new java.net.URL[]{url}, Replay.class.getClassLoader()) {
         @Override protected Class<?> loadClass(String n, boolean r) throws ClassNotFoundException {
            if (n.equals("zombie.iso.LightingJNI") || n.equals("rig.Engine$Native") || n.equals("rig.Loader")) {
               Class<?> c = findLoadedClass(n);
               return c != null ? c : findClass(n);
            }
            return super.loadClass(n, r);
         }
      };
      cl.loadClass("rig.Loader").getMethod("load", String.class).invoke(null, lib.toString());
      return (Engine)cl.loadClass("rig.Engine$Native").getConstructor().newInstance();
   }

   public static void main(String[] a) throws Exception {
      byte[] all;
      try (var in = new GZIPInputStream(new FileInputStream(a[0]), 1 << 16)) {
         all = in.readAllBytes();
      } catch (java.io.EOFException e) {
         throw new IllegalStateException("truncated recording", e);
      }
      ByteBuffer b = ByteBuffer.wrap(all);
      Path tmp = Files.createTempDirectory("lightrig");
      Engine e1 = open(a[1], tmp), e2 = a.length > 2 ? open(a[2], tmp) : null;
      int max = Integer.getInteger("max", Integer.MAX_VALUE), skip = Integer.getInteger("skip", 0);
      boolean readAll = Boolean.getBoolean("readall");
      int px = 0, wx = 0, wy = 0, w = 0, counter = -1, updates = 0, sets = 0, scrolls = 0, squares = 0, pushes = 0;
      float srcUpdate = 0;
      long[] t1 = new long[1 << 16], t2 = new long[1 << 16], real = new long[1 << 16];
      byte[] kind = new byte[1 << 16];
      int n = 0;
      boolean global = false, computed = false;
      long begin = 0, end = 0, push1 = 0, push2 = 0;
      Fuzz fuzz = Long.getLong("fuzz") == null ? null : new Fuzz();
      Engine[] both = {e1, e2};
      Compare cmp = new Compare();
      cmp.javaEngine = a.length > 2 && (a[1].equals("java") || a[2].equals("java"));
      int heapEvery = Integer.getInteger("heap", 0), heapNext = heapEvery; // -Dheap=N: what the engine keeps and allocates, every N updates
      long alloc = 0;
      while (b.hasRemaining()) {
         int op = b.get();
         if (op == 0) break;
         if (heapEvery > 0 && n >= heapNext) {
            heapNext += heapEvery;
            System.gc();
            long now = ((com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes(), used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            System.out.printf("after %d updates: heap in use %.1f MB (without the recording), allocated since the last line %.1f MB%n", n, (used - all.length) / 1e6, (now - alloc) / 1e6);
            alloc = now;
         }
         int at = b.position();
         if (op == Engine.STATEBEGINUPDATE) {
            px = b.getInt(at); wx = b.getInt(at + 4); wy = b.getInt(at + 8); w = b.getInt(at + 12);
         } else if (op == Engine.CHUNKBEGINUPDATE) sets++;
         else if (op >= Engine.SCROLLLEFT && op <= Engine.SCROLLDOWN || op == Engine.TELEPORT) scrolls++;
         else if (op == Engine.SQUAREBEGINUPDATE) squares++;
         else if (op == Engine.STATEENDFRAME) srcUpdate = Math.max(srcUpdate, b.getFloat(at + 29));
         boolean upd = op == Engine.DOLIGHTINGUPDATENEW;
         if (op == Engine.STATEENDUPDATE && e2 != null) cmp.done(e1, e2, wx, wy, w, n); // chunkLightingDone answers only inside begin / end
         boolean waiting = upd && e1.WaitingForMain();
         if (fuzz != null && fuzz.handle(op, b, both)) continue;
         long s = System.nanoTime();
         Engine.replay(op, b, e1);
         long d1 = System.nanoTime() - s, d2 = 0;
         if (e2 != null) {
            int stop = b.position();
            b.position(at);
            s = System.nanoTime();
            Engine.replay(op, b, e2);
            d2 = System.nanoTime() - s;
            if (b.position() != stop) throw new IllegalStateException();
         }
         if (!upd) { push1 += d1; push2 += d2; }
         if (upd && !waiting && e1.WaitingForMain()) {
            if (begin == 0) begin = b.getLong(at + 9);
            end = b.getLong(at + 9);
            real[n] = b.getLong(at + 17); t1[n] = d1; t2[n] = d2;
            computed = true;
            n++;
         }
         if (op == Engine.STATEENDUPDATE) {
            int c = e1.stateUpdateCounter(px);
            if (e2 != null && e2.stateUpdateCounter(px) != c) throw new IllegalStateException("update counter " + c + " / " + e2.stateUpdateCounter(px) + " after update " + n);
            if (c != counter) {
               counter = c;
               // what the NEXT computed update will work on: everything pushed until this swap
               kind[n] = (byte)((sets > 0 ? 1 : 0) | (scrolls > 0 ? 2 : 0) | (srcUpdate > 30 ? 4 : 0));
               pushes += sets;
               sets = scrolls = 0; srcUpdate = 0;
               if (e2 != null && n >= skip) {
                  // a push took the square from under the player: the library hands out older sight values for that update (JavaLight keeps the last ones)
                  if (cmp.javaEngine && !pzopt.JavaLight.onSquare(px)) { cmp.midAir++; cmp.quiet = true; }
                  cmp.run(e1, e2, px, wx, wy, w, c, n, readAll);
                  cmp.quiet = false;
               }
               if (n >= max) break;
            }
         }
      }
      double secs = (end - begin) / 1e9;
      System.out.printf("%d MB, %d updates in %.1f s = %.1f/s, %d chunk pushes, %d squares; pushes %.1f ms / %.1f ms%n", all.length >> 20, n, secs, n / secs, pushes, squares, push1 / 1e6, push2 / 1e6);
      print("in game  ", real, kind, n);
      print(a[1].length() > 6 ? "native   " : a[1] + "     ", t1, kind, n);
      if (e2 != null) print(a[2].length() > 6 ? "native 2 " : a[2] + "     ", t2, kind, n);
      if (a[1].equals("java") || a.length > 2 && a[2].equals("java")) {
         long[] g = pzopt.JavaLight.stages(0);
         String[] nm = {"push + links", "lines of sight", "sight", "sources + sun", "lamps", "torches", "colours", "publish"};
         StringBuilder sb = new StringBuilder("java, ms an update:");
         for (int k = 0; k < 8; k++) sb.append(String.format(" %s %.2f;", nm[k], g[k] / 1e6 / n));
         System.out.println(sb);
      }
      if (e2 != null) cmp.print();
      if (System.getProperty("csv") != null) {
         var sb = new StringBuilder("i,kind,real_us,first_us,second_us\n");
         for (int i = 0; i < n; i++) sb.append(i).append(',').append(kind[i]).append(',').append(real[i] / 1000).append(',').append(t1[i] / 1000).append(',').append(t2[i] / 1000).append('\n');
         Files.writeString(Path.of(System.getProperty("csv")), sb);
      }
      System.exit(cmp.bad > 0 ? 1 : 0);
   }

   static void print(String what, long[] t, byte[] kind, int n) {
      StringBuilder sb = new StringBuilder(what);
      String[] name = {"nothing pushed", "chunks", "scroll", "scroll+chunks", "lights", "lights+chunks", "lights+scroll", "all"};
      int from = Math.min(n, Integer.getInteger("warm", 30)); // the load and the JIT's first compiles
      long[] s = Arrays.copyOfRange(t, from, n);
      Arrays.sort(s);
      if (s.length == 0) return;
      sb.append(String.format("mean %.2f ms p50 %.2f p99 %.2f max %.2f |", Arrays.stream(s).average().orElse(0) / 1e6, s[s.length / 2] / 1e6, s[(int)(s.length * 0.99)] / 1e6, s[s.length - 1] / 1e6));
      for (int k = 0; k < 8; k++) {
         long sum = 0; int c = 0;
         for (int i = from; i < n; i++) if (kind[i] == k) { sum += t[i]; c++; }
         if (c > 0) sb.append(String.format(" %s %d x %.2f;", name[k], c, sum / 1e6 / c));
      }
      System.out.println(sb);
   }

   /** Every output of every square, and what differs. */
   static final class Compare {
      boolean javaEngine, quiet;
      int midAir;
      long apart;
      long emptyChunk;
      long seen, read, bad, dirtyBad, chunkBad, roomBad, lit;
      final long[] field = new long[64];
      final int[] big = new int[64];
      final long[][] hist = new long[64][4];
      int printed;
      final int[] x1 = new int[64], x2 = new int[64];
      long extraChunks, extraSquares;
      final long[] r1 = new long[4096], r2 = new long[4096];

      void done(Engine a, Engine b, int wx, int wy, int w, int n) {
         for (int cy = 0; cy < w; cy++) for (int cx = 0; cx < w; cx++) {
            boolean d = a.chunkLightingDone(wx + cx, wy + cy), d2 = b.chunkLightingDone(wx + cx, wy + cy);
            if (d != d2) fail("chunkLightingDone", n, wx + cx, wy + cy, 32, d ? 1 : 0, d2 ? 1 : 0);
         }
      }

      void run(Engine a, Engine b, int p, int wx, int wy, int w, int c, int n, boolean all) {
         // the game's window may already have moved on: read (and so clear) the flags round it too, or the library shows them again later for other chunks
         for (int z = 0; z < 64; z++) for (int cy = -8; cy < w + 8; cy++) for (int cx = -8; cx < w + 8; cx++) if (cx < 0 || cy < 0 || cx >= w || cy >= w) {
            a.getChunkDirty(p, wx + cx, wy + cy, z);
            b.getChunkDirty(p, wx + cx, wy + cy, z);
         }
         for (int z = 0; z < 64; z++) {
            for (int cy = 0; cy < w; cy++) {
               for (int cx = 0; cx < w; cx++) {
                  boolean cd = a.getChunkDirty(p, wx + cx, wy + cy, z), cd2 = b.getChunkDirty(p, wx + cx, wy + cy, z);
                  if (cd != cd2 && javaEngine && !pzopt.JavaLight.existsAny(p, wx + cx, wy + cy, z)) emptyChunk++;
                  else if (cd2 && !cd) extraChunks++; // a flag of the second engine alone only makes the game read once more
                  else if (cd != cd2) { if (!quiet) chunkBad++; fail("chunk dirty", n, cx, cy, z, cd ? 1 : 0, cd2 ? 1 : 0); }
                  for (int i = 0; i < 64; i++) {
                     int x = (wx + cx) * 8 + (i & 7), y = (wy + cy) * 8 + (i >> 3);
                     if (javaEngine && !pzopt.JavaLight.exists(p, x, y, z)) continue; // the library keeps old values where no square is
                     boolean d = a.getSquareDirty(p, x, y, z), d2 = b.getSquareDirty(p, x, y, z);
                     if (d2 && !d) extraSquares++; else if (d != d2) { if (!quiet) dirtyBad++; fail("square dirty", n, x, y, z, d ? 1 : 0, d2 ? 1 : 0); }
                     if (!all && (x * 7 + y * 13 + c * 31 & 3) == 0) continue;
                     boolean g = a.getSquareLighting(p, x, y, z, x1), g2 = b.getSquareLighting(p, x, y, z, x2);
                     seen++;
                     if (g != g2) { fail("present", n, x, y, z, g ? 1 : 0, g2 ? 1 : 0); continue; }
                     if (!g) continue;
                     read++;
                     int len = 14 + 6 * Math.min(5, Math.max(x1[13], x2[13]));
                     if (x1[13] > 0) lit++;
                     for (int k = 0; k < len; k++) {
                        if (x1[k] != x2[k]) {
                           if (!quiet) field[k]++;
                           int delta;
                           if (k == 1 || k >= 5 && k < 13 || k == 4) {
                              delta = 0;
                              for (int s = 0; s < 24; s += 8) delta = Math.max(delta, Math.abs((x1[k] >> s & 255) - (x2[k] >> s & 255)));
                              hist[k][delta <= 1 ? 0 : delta <= 4 ? 1 : delta <= 16 ? 2 : 3]++;
                           } else delta = Math.abs(x1[k] - x2[k]);
                           big[k] = Math.max(big[k], delta);
                           fail("field " + k, n, x, y, z, x1[k], x2[k]);
                        }
                     }
                  }
               }
            }
         }
         int q = a.getVisibleRoomCount(p), q2 = b.getVisibleRoomCount(p);
         a.getVisibleRooms(p, r1); b.getVisibleRooms(p, r2);
         if (q != q2 || !Arrays.equals(r1, 0, Math.min(q, 4096), r2, 0, Math.min(q, 4096))) { if (!quiet) roomBad++; fail("visible rooms", n, 0, 0, 0, q, q2); }
      }

      void fail(String what, int n, int x, int y, int z, int v1, int v2) {
         if (quiet) { apart++; return; }
         bad++;
         if (printed++ < Integer.getInteger("show", 12)) System.out.printf("update %d: %s at %d,%d,%d: %x / %x%n", n, what, x, y, z - 32, v1, v2);
      }

      void print() {
         System.out.printf("flags of the second engine alone: %d squares, %d chunk levels%n", extraSquares, extraChunks);
         if (midAir > 0) System.out.printf("%d updates with no square under the player, counted apart: %d differences%n", midAir, apart);
         System.out.printf("compared %d squares present in both (%d with lamps or torches): %d differences, %d square dirty, %d chunk dirty, %d room lists; %d chunk levels without a square marked dirty by one of them%n", read, lit, bad, dirtyBad, chunkBad, roomBad, emptyChunk);
         String[] nm = {"vis bits", "info rgb", "darkMulti", "targetDarkMulti", "lightLevel"};
         for (int k = 0; k < 44; k++) if (field[k] > 0) System.out.printf("  %s: %d (%.5f %%), largest %d%s%n", k < 5 ? nm[k] : k < 13 ? "vert " + (k - 5) : k == 13 ? "light count" : "light " + (k - 14) / 6 + " field " + (k - 14) % 6,
            field[k], 100.0 * field[k] / read, big[k], hist[k][0] + hist[k][1] + hist[k][2] + hist[k][3] > 0 ? ", by <=1 / <=4 / <=16 / more: " + Arrays.toString(hist[k]) : "");
      }
   }
}
