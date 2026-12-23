package pzopt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

/**
 * liquidPersist (2026-12-23): the liquid that lies in the world, all of it, wherever the player is. The GPU has 1024 pages round the
 * camera (pzopt.LiquidGpu); this has every page of the world by its chunk and lies in the save's own folder
 * ({@code <save>/pzopt/liquid/}): a file for each 64 x 64 squares, written with the game's saves, and {@code state.bin} for what has
 * no place (how wet the ground is, the bodies). With a chunk's pages goes which of the game's own splats the liquid stands for:
 * their time of birth. What is brought and taken when: pzopt.LiquidKeep.
 *
 * <p>No game classes, no OpenGL. Game thread; packing and files run on a thread of its own ({@link #later}).
 */
final class LiquidStore {
   private static final int MAGIC = 0x505A4C51, VERSION = 1; // "PZLQ"
   private static final int SIDE = 3; // a region: 8 x 8 chunks
   private static final int MOST_BORN = 4096;

   static final class Region {
      final int rx, ry;
      final HashMap<Long, Chunk> chunks = new HashMap<>();
      boolean dirty;

      Region(int rx, int ry) {
         this.rx = rx;
         this.ry = ry;
      }

      Chunk chunk(int cx, int cy) {
         return this.chunks.computeIfAbsent(key(cx, cy), k -> new Chunk(cx, cy));
      }
   }

   static final class Chunk {
      final int cx, cy;
      final HashMap<Long, LiquidPage> pages = new HashMap<>();
      final HashSet<Integer> born = new HashSet<>(); // the game's splats that are not drawn while the liquid is near: the bits of their worldAge
      // LiquidKeep's
      boolean near, hidden;
      double nearSince;

      Chunk(int cx, int cy) {
         this.cx = cx;
         this.cy = cy;
      }
   }

   private final Path dir; // null: kept in memory only
   private final HashMap<Long, Region> regions = new HashMap<>();
   private final HashSet<Long> asked = new HashSet<>();
   private final ConcurrentLinkedQueue<Region> arrived = new ConcurrentLinkedQueue<>();
   private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
      Thread t = new Thread(r, "pzopt-liquid-store");
      t.setDaemon(true);
      return t;
   });
   private final HashMap<String, byte[]> state = new HashMap<>();
   double rain; // mm of rain so far, in this world
   volatile long written;

   LiquidStore(Path dir) {
      this.dir = dir;
      byte[] all = dir == null ? null : read(dir.resolve("state.bin"));
      if (all != null) {
         try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(all))) {
            this.rain = in.readDouble();
            for (int n = in.readInt(); n > 0; n--) {
               String k = in.readUTF();
               byte[] b = new byte[in.readInt()];
               in.readFully(b);
               this.state.put(k, b);
            }
         } catch (IOException | RuntimeException e) {
            Log.warn("liquid: state.bin of this save is not readable: " + e);
         }
      }
   }

   byte[] state(String key) {
      return this.state.get(key);
   }

   void state(String key, byte[] v) {
      if (v == null || v.length == 0) {
         this.state.remove(key);
      } else {
         this.state.put(key, v);
      }
   }

   static long key(int x, int y) {
      return (long)x << 32 | y & 0xFFFFFFFFL;
   }

   /** The chunk's entry, or null: nothing there, or its region is not read yet. */
   Chunk chunk(int cx, int cy) {
      Region r = this.regions.get(key(cx >> SIDE, cy >> SIDE));
      return r == null ? null : r.chunks.get(key(cx, cy));
   }

   boolean known(int cx, int cy) {
      return this.regions.containsKey(key(cx >> SIDE, cy >> SIDE));
   }

   /** The chunk's region, read now if it is not there yet. */
   Region need(int cx, int cy) {
      int rx = cx >> SIDE, ry = cy >> SIDE;
      Region r = this.regions.get(key(rx, ry));
      if (r == null) {
         r = this.load(rx, ry);
         this.regions.put(key(rx, ry), r);
         this.asked.remove(key(rx, ry));
      }
      return r;
   }

   LiquidPage page(int x, int y, int level, int face) {
      Chunk c = this.chunk(x >> 3, y >> 3);
      return c == null ? null : c.pages.get(LiquidPage.key(x, y, level, face));
   }

   void put(LiquidPage p) {
      Region r = this.need(p.x >> 3, p.y >> 3);
      r.chunk(p.x >> 3, p.y >> 3).pages.put(p.key(), p);
      r.dirty = true;
   }

   boolean remove(int x, int y, int level, int face) {
      Region r = this.need(x >> 3, y >> 3);
      Chunk c = r.chunks.get(key(x >> 3, y >> 3));
      boolean had = c != null && c.pages.remove(LiquidPage.key(x, y, level, face)) != null;
      r.dirty |= had;
      return had;
   }

   /** The liquid stands for the game's splats laid at this moment in this chunk. */
   Chunk hold(int cx, int cy, int born) {
      Region r = this.need(cx, cy);
      Chunk c = r.chunk(cx, cy);
      if (c.born.add(born)) {
         r.dirty = true;
         if (c.born.size() > MOST_BORN) { // the oldest quarter: the game has long dropped them (it keeps 1000 a chunk)
            int[] all = c.born.stream().mapToInt(Integer::intValue).sorted().toArray();
            for (int i = 0; i < MOST_BORN / 4; i++) {
               c.born.remove(all[i]);
            }
         }
      }
      return c;
   }

   /** The regions within {@code reach} squares: asked for, or ({@code now}) read at once; far ones without news leave the memory. True: one has come. */
   boolean around(int x, int y, int reach, boolean now) {
      int s = SIDE + 3;
      for (int ry = y - reach >> s; ry <= y + reach >> s; ry++) {
         for (int rx = x - reach >> s; rx <= x + reach >> s; rx++) {
            long k = key(rx, ry);
            if (this.regions.containsKey(k)) {
               continue;
            }
            if (now) {
               this.need(rx << SIDE, ry << SIDE);
            } else if (this.asked.add(k)) {
               int a = rx, b = ry;
               this.later(() -> this.arrived.add(this.load(a, b)));
            }
         }
      }
      boolean came = false;
      for (Region r; (r = this.arrived.poll()) != null;) {
         if (this.asked.remove(key(r.rx, r.ry))) { // (else it was needed at once meanwhile)
            this.regions.put(key(r.rx, r.ry), r);
            came = true;
         }
      }
      for (Iterator<Region> it = this.regions.values().iterator(); this.dir != null && it.hasNext();) {
         Region r = it.next();
         if (!r.dirty && Math.max(Math.abs((r.rx << s) + 32 - x), Math.abs((r.ry << s) + 32 - y)) > reach + 128) {
            it.remove();
         }
      }
      return came;
   }

   /** On the store's thread, in order. */
   void later(Runnable r) {
      this.io.execute(() -> {
         try {
            r.run();
         } catch (Throwable t) {
            Log.warn("liquid: the store: " + t);
         }
      });
   }

   /** Everything handed to the store's thread is done (or five seconds are over). */
   void settle() {
      try {
         this.io.submit(() -> {
         }).get(5L, TimeUnit.SECONDS);
      } catch (Exception e) {
         Log.warn("liquid: the store is late: " + e);
      }
   }

   /** What changed goes to disk; the bytes are made here, the files written on the store's thread. */
   void save() {
      if (this.dir == null) {
         return;
      }
      for (Region r : this.regions.values()) {
         if (r.dirty) {
            r.dirty = false;
            r.chunks.values().removeIf(c -> c.pages.isEmpty() && c.born.isEmpty() && !c.near && !c.hidden);
            byte[] b = r.chunks.values().stream().allMatch(c -> c.pages.isEmpty() && c.born.isEmpty()) ? null : bytes(r);
            Path f = this.file(r.rx, r.ry);
            this.later(() -> this.write(f, b));
         }
      }
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(o)) {
         out.writeDouble(this.rain);
         out.writeInt(this.state.size());
         for (var e : this.state.entrySet()) {
            out.writeUTF(e.getKey());
            out.writeInt(e.getValue().length);
            out.write(e.getValue());
         }
      } catch (IOException e) {
         throw new IllegalStateException(e);
      }
      this.later(() -> this.write(this.dir.resolve("state.bin"), o.toByteArray()));
   }

   /** What is still to be written is written; then its thread ends. */
   void close() {
      this.io.shutdown();
   }

   private Path file(int rx, int ry) {
      return this.dir.resolve("r_" + rx + "_" + ry + ".bin");
   }

   private static byte[] bytes(Region r) {
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      try (DataOutputStream out = new DataOutputStream(o)) {
         out.writeInt(r.chunks.size());
         for (Chunk c : r.chunks.values()) {
            out.writeInt(c.cx);
            out.writeInt(c.cy);
            out.writeInt(c.pages.size());
            for (LiquidPage p : c.pages.values()) {
               out.writeInt(p.x);
               out.writeInt(p.y);
               out.writeByte(p.level);
               out.writeByte(p.face);
               out.writeLong(p.m);
               out.writeDouble(p.hours);
               out.writeDouble(p.rain);
               out.writeDouble(p.laid);
               out.writeFloat(p.ml);
               out.writeInt(p.data.length);
               out.write(p.data);
            }
            out.writeInt(c.born.size());
            for (int b : c.born) {
               out.writeInt(b);
            }
         }
      } catch (IOException e) {
         throw new IllegalStateException(e);
      }
      return o.toByteArray();
   }

   private Region load(int rx, int ry) {
      Region r = new Region(rx, ry);
      byte[] all = this.dir == null ? null : read(this.file(rx, ry));
      if (all == null) {
         return r;
      }
      try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(all))) {
         for (int n = in.readInt(); n > 0; n--) {
            Chunk c = r.chunk(in.readInt(), in.readInt());
            for (int k = in.readInt(); k > 0; k--) {
               LiquidPage p = new LiquidPage(in.readInt(), in.readInt(), in.readByte(), in.readByte());
               p.m = in.readLong();
               p.hours = in.readDouble();
               p.rain = in.readDouble();
               p.laid = in.readDouble();
               p.ml = in.readFloat();
               p.data = new byte[in.readInt()];
               in.readFully(p.data);
               c.pages.put(p.key(), p);
            }
            for (int k = in.readInt(); k > 0; k--) {
               c.born.add(in.readInt());
            }
         }
      } catch (IOException | RuntimeException e) {
         Log.warn("liquid: " + this.file(rx, ry) + " is not readable, the blood there is lost: " + e);
         return new Region(rx, ry);
      }
      return r;
   }

   /** Magic, version, length, the bytes, their CRC. Null: no such file, or not one of ours. */
   private static byte[] read(Path f) {
      if (!Files.isRegularFile(f)) {
         return null;
      }
      try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(f)))) {
         if (in.readInt() != MAGIC || in.readInt() != VERSION) {
            Log.warn("liquid: " + f + " is of another version, left out");
            return null;
         }
         int n = in.readInt();
         if (n < 0 || n > Files.size(f)) {
            throw new IOException("length " + n);
         }
         byte[] b = new byte[n];
         in.readFully(b);
         CRC32 c = new CRC32();
         c.update(b);
         if ((int)c.getValue() != in.readInt()) {
            throw new IOException("checksum");
         }
         return b;
      } catch (IOException e) {
         Log.warn("liquid: " + f + " is not readable: " + e);
         return null;
      }
   }

   private void write(Path f, byte[] b) {
      try {
         if (b == null) {
            Files.deleteIfExists(f);
            return;
         }
         if (!Files.isDirectory(this.dir.getParent().getParent())) {
            return; // the save itself is gone (a dead character's): not to be made again
         }
         Files.createDirectories(this.dir);
         Path t = f.resolveSibling(f.getFileName() + ".tmp");
         try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(t)))) {
            CRC32 c = new CRC32();
            c.update(b);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(b.length);
            out.write(b);
            out.writeInt((int)c.getValue());
         }
         Files.move(t, f, StandardCopyOption.REPLACE_EXISTING);
         this.written += b.length;
      } catch (IOException e) {
         Log.warn("liquid: " + f + " could not be written: " + e);
      }
   }

   String describe() {
      int n = 0, t = 0, s = 0;
      long b = 0;
      for (Region r : this.regions.values()) {
         for (Chunk c : r.chunks.values()) {
            for (LiquidPage p : c.pages.values()) {
               n++;
               t += p.state == LiquidPage.THERE ? 1 : 0;
               b += p.data.length;
            }
            s += c.born.size();
         }
      }
      return n + " pages in " + this.regions.size() + " regions (" + b / 1024 + " kB), " + t + " on the GPU, " + s + " moments of splats held, " + this.written / 1024 + " kB written";
   }
}
