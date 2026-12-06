package pzopt;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Level of detail (2026-12-05, mc-lod, Voxy's "LoDs built as you explore, kept on disk"): the impostors of one save on disk.
 * No game classes: the JVM-only tests drive it.
 *
 * <p>Layout: {@code <root>/<save id>/r_<rx>_<ry>.lod}, one append-only log per region of 16 x 16 chunks. A record is a
 * fixed header (magic, version, impostor side, the entry key, eight floats of geometry and light, the compressed length)
 * and the deflated RGBA pixels. A newer record of a key replaces the older one; a log whose dead records pass half its
 * size (and 1 MiB) is rewritten from its live records. The index (key to file position) is built by scanning the record
 * headers when the store opens.
 *
 * <p>Bounded: after every write batch, and when it opens, the worker sums the files under {@code <root>} (every save) and
 * deletes the least recently written logs, other saves' first, until the total is under {@code maxBytes}; a save folder left
 * empty is removed. A record with another version or impostor side makes its whole log invalid (deleted when opened).
 *
 * <p>Threads: every method here may be called from the game or render thread; file work runs on one daemon thread at the
 * lowest priority. Reads come back through {@link #poll}.
 */
public final class LodStore {
   static final int MAGIC = 0x4C4F4452; // "LODR"
   static final int VERSION = 1;
   /** Floats of an entry's geometry and light kept with its pixels: w, h, yOff, u0, v0, u1, v1, light. */
   public static final int META = 8;
   static final int HEADER = 4 + 4 + 4 + 8 + 4 * META + 4; // magic, version, px, key, meta floats, compressed length
   private static final int REGION_SHIFT = 4;

   /** Where a key's newest record is. */
   static final class Loc {
      final File file;
      final long offset; // of the record header
      final int compLen;
      final float[] meta;

      Loc(File file, long offset, int compLen, float[] meta) {
         this.file = file;
         this.offset = offset;
         this.compLen = compLen;
         this.meta = meta;
      }
   }

   /** A read that finished: the pixels (px * px * 4 bytes, position 0) or null when the record was gone or bad. */
   public static final class Loaded {
      public long key;
      public float[] meta;
      public ByteBuffer pixels;
   }

   private final File root;
   private final File dir;
   private final int px;
   private final long maxBytes;
   private final ConcurrentHashMap<Long, Loc> index = new ConcurrentHashMap<>();
   private final LinkedBlockingQueue<Runnable> jobs = new LinkedBlockingQueue<>();
   private final ConcurrentLinkedQueue<Loaded> done = new ConcurrentLinkedQueue<>();
   private final ConcurrentLinkedQueue<ByteBuffer> bufferPool = new ConcurrentLinkedQueue<>();
   private final HashMap<File, long[]> fileStats = new HashMap<>(); // worker: file -> {size, live bytes}
   private final Thread worker;
   private volatile boolean ready;
   private volatile boolean closed;
   // counters (any thread reads)
   public volatile long written, writtenBytes, writtenRaw, read, readMiss, compactions, deletedFiles, diskBytes, writeNs, readNs;

   /** Opens (creating it) the folder of save {@code id} under {@code root}; the index is ready a moment later ({@link #ready}). */
   public LodStore(File root, String id, int px, long maxBytes) {
      this.root = root;
      this.dir = new File(root, id);
      this.px = px;
      this.maxBytes = Math.max(1L << 20, maxBytes);
      this.worker = new Thread(this::run, "pzopt-lod-io");
      this.worker.setDaemon(true);
      this.worker.setPriority(Thread.MIN_PRIORITY);
      this.jobs.add(this::scan);
      this.worker.start();
   }

   public boolean ready() {
      return this.ready;
   }

   public File dir() {
      return this.dir;
   }

   public int indexed() {
      return this.index.size();
   }

   /** The metadata of a key's record on disk, or null. */
   public float[] meta(long key) {
      Loc l = this.index.get(key);
      return l == null ? null : l.meta;
   }

   public boolean has(long key) {
      return this.index.containsKey(key);
   }

   /** Queue a read of {@code key}; the result arrives through {@link #poll} (pixels null when it could not be read). */
   public void request(long key) {
      this.jobs.add(() -> this.load(key));
   }

   public Loaded poll() {
      return this.done.poll();
   }

   /** Give a {@link Loaded}'s pixel buffer back once it was uploaded. */
   public void recycle(ByteBuffer b) {
      if (b != null && this.bufferPool.size() < 64) {
         b.clear();
         this.bufferPool.add(b);
      }
   }

   /**
    * Queue a batch of writes. {@code pixels} holds {@code keys.length} images of px * px * 4 bytes one after the other and
    * must stay untouched until {@code whenDone} runs on the worker (a mapped pixel buffer is read in place).
    */
   public void write(long[] keys, float[][] metas, ByteBuffer pixels, Runnable whenDone) {
      this.jobs.add(() -> {
         try {
            this.store(keys, metas, pixels);
         } finally {
            if (whenDone != null) {
               whenDone.run();
            }
         }
      });
   }

   /** Stop after the queued work (tests; the game's worker is a daemon thread and dies with the JVM). */
   public void close() {
      this.jobs.add(() -> this.closed = true);
      try {
         this.worker.join(10000L);
      } catch (InterruptedException e) {
         Thread.currentThread().interrupt();
      }
   }

   /** Wait until everything queued so far has run (tests). */
   public void drain() {
      Object lock = new Object();
      boolean[] flag = {false};
      this.jobs.add(() -> {
         synchronized (lock) {
            flag[0] = true;
            lock.notifyAll();
         }
      });
      synchronized (lock) {
         long end = System.currentTimeMillis() + 10000L;
         while (!flag[0] && System.currentTimeMillis() < end) {
            try {
               lock.wait(100L);
            } catch (InterruptedException e) {
               Thread.currentThread().interrupt();
               return;
            }
         }
      }
   }

   // ---- worker ----
   private void run() {
      while (!this.closed) {
         try {
            this.jobs.take().run();
         } catch (InterruptedException e) {
            return;
         } catch (Throwable t) {
            Log.warn("lod store: " + t);
         }
      }
   }

   static long regionOf(long key) {
      int wx = LodPolicy.keyX(key), wy = LodPolicy.keyY(key);
      return (long)(wx >> REGION_SHIFT) << 32 | (wy >> REGION_SHIFT) & 0xFFFFFFFFL;
   }

   private File fileOf(long key) {
      return new File(this.dir, "r_" + (LodPolicy.keyX(key) >> REGION_SHIFT) + "_" + (LodPolicy.keyY(key) >> REGION_SHIFT) + ".lod");
   }

   private void scan() {
      this.dir.mkdirs();
      File[] files = this.dir.listFiles((d, n) -> n.endsWith(".lod"));
      if (files != null) {
         for (File f : files) {
            if (!this.scanFile(f)) {
               f.delete();
               this.deletedFiles++;
            }
         }
      }
      this.enforceCap();
      this.ready = true;
   }

   /** Reads the record headers of one log into the index; false when the log is not this version / impostor side. */
   private boolean scanFile(File f) {
      long live = 0L;
      ArrayList<Long> keys = new ArrayList<>();
      try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
         long len = in.length(), pos = 0L;
         byte[] h = new byte[HEADER];
         while (pos + HEADER <= len) {
            in.seek(pos);
            in.readFully(h);
            ByteBuffer b = ByteBuffer.wrap(h);
            if (b.getInt() != MAGIC) {
               break; // a torn tail: what was read so far stands
            }
            if (b.getInt() != VERSION || b.getInt() != this.px) {
               return false;
            }
            long key = b.getLong();
            float[] meta = new float[META];
            for (int i = 0; i < META; i++) {
               meta[i] = b.getFloat();
            }
            int comp = b.getInt();
            if (comp <= 0 || pos + HEADER + comp > len) {
               break;
            }
            Loc old = this.index.put(key, new Loc(f, pos, comp, meta));
            if (old != null && old.file.equals(f)) {
               live -= HEADER + old.compLen;
            } else {
               keys.add(key);
            }
            live += HEADER + comp;
            pos += HEADER + comp;
         }
         this.fileStats.put(f, new long[] {len, live});
         return true;
      } catch (IOException e) {
         for (Long k : keys) {
            this.index.remove(k);
         }
         return false;
      }
   }

   private void load(long key) {
      long t0 = System.nanoTime();
      Loaded r = new Loaded();
      r.key = key;
      Loc l = this.index.get(key);
      if (l != null) {
         r.meta = l.meta;
         try (RandomAccessFile in = new RandomAccessFile(l.file, "r")) {
            byte[] comp = new byte[l.compLen];
            in.seek(l.offset + HEADER);
            in.readFully(comp);
            int raw = this.px * this.px * 4;
            byte[] out = new byte[raw];
            Inflater inf = new Inflater();
            inf.setInput(comp);
            int n = 0;
            while (n < raw && !inf.finished()) {
               int k = inf.inflate(out, n, raw - n);
               if (k == 0 && (inf.needsInput() || inf.needsDictionary())) {
                  break;
               }
               n += k;
            }
            inf.end();
            if (n == raw) {
               ByteBuffer b = this.bufferPool.poll();
               if (b == null || b.capacity() != raw) {
                  b = ByteBuffer.allocateDirect(raw);
               }
               b.clear();
               b.put(out).flip();
               r.pixels = b;
            }
         } catch (IOException | java.util.zip.DataFormatException e) {
            r.pixels = null;
         }
      }
      if (r.pixels == null) {
         this.readMiss++;
      } else {
         this.read++;
      }
      this.readNs += System.nanoTime() - t0;
      this.done.add(r);
   }

   private void store(long[] keys, float[][] metas, ByteBuffer pixels) {
      long t0 = System.nanoTime();
      int raw = this.px * this.px * 4;
      byte[] in = new byte[raw];
      byte[] comp = new byte[raw + raw / 8 + 64];
      Deflater def = new Deflater(Deflater.BEST_SPEED);
      // records grouped by log so each log is opened once
      Integer[] order = new Integer[keys.length];
      for (int i = 0; i < order.length; i++) {
         order[i] = i;
      }
      Arrays.sort(order, Comparator.comparingLong(i -> regionOf(keys[i])));
      File open = null;
      RandomAccessFile out = null;
      ByteBuffer h = ByteBuffer.allocate(HEADER);
      try {
         this.dir.mkdirs();
         for (Integer oi : order) {
            int i = oi;
            ByteBuffer src = pixels.duplicate();
            src.position(i * raw).limit(i * raw + raw);
            src.get(in);
            def.reset();
            def.setInput(in);
            def.finish();
            int n = def.deflate(comp);
            if (!def.finished()) {
               continue; // did not fit (never for this bound): skipped
            }
            File f = this.fileOf(keys[i]);
            if (!f.equals(open)) {
               if (out != null) {
                  out.close();
               }
               out = new RandomAccessFile(f, "rw");
               open = f;
            }
            long pos = out.length();
            h.clear();
            h.putInt(MAGIC).putInt(VERSION).putInt(this.px).putLong(keys[i]);
            for (int m = 0; m < META; m++) {
               h.putFloat(metas[i][m]);
            }
            h.putInt(n);
            out.seek(pos);
            out.write(h.array());
            out.write(comp, 0, n);
            long[] st = this.fileStats.computeIfAbsent(f, k -> new long[2]);
            Loc old = this.index.put(keys[i], new Loc(f, pos, n, metas[i].clone()));
            if (old != null) {
               long[] os = this.fileStats.get(old.file);
               if (os != null) {
                  os[1] -= HEADER + old.compLen;
               }
            }
            st[0] = pos + HEADER + n;
            st[1] += HEADER + n;
            this.written++;
            this.writtenBytes += HEADER + n;
            this.writtenRaw += raw;
         }
      } catch (IOException e) {
         Log.warn("lod store: write failed: " + e);
      } finally {
         def.end();
         if (out != null) {
            try {
               out.close();
            } catch (IOException ignored) {
            }
         }
      }
      this.compact();
      this.enforceCap();
      this.writeNs += System.nanoTime() - t0;
   }

   /** Logs whose dead records pass half their size and 1 MiB: rewritten from their live records. */
   private void compact() {
      for (File f : new ArrayList<>(this.fileStats.keySet())) {
         long[] st = this.fileStats.get(f);
         long dead = st[0] - st[1];
         if (dead < (1L << 20) || dead * 2 < st[0]) {
            continue;
         }
         File tmp = new File(f.getPath() + ".tmp");
         ArrayList<long[]> moved = new ArrayList<>(); // key, new offset
         HashMap<Long, Loc> olds = new HashMap<>();
         try (RandomAccessFile in = new RandomAccessFile(f, "r"); RandomAccessFile out = new RandomAccessFile(tmp, "rw")) {
            out.setLength(0L);
            for (java.util.Map.Entry<Long, Loc> e : this.index.entrySet()) {
               Loc l = e.getValue();
               if (!l.file.equals(f)) {
                  continue;
               }
               byte[] rec = new byte[HEADER + l.compLen];
               in.seek(l.offset);
               in.readFully(rec);
               moved.add(new long[] {e.getKey(), out.getFilePointer()});
               olds.put(e.getKey(), l);
               out.write(rec);
            }
         } catch (IOException e) {
            tmp.delete();
            continue;
         }
         if (!f.delete() || !tmp.renameTo(f)) {
            tmp.delete();
            continue;
         }
         long live = 0L;
         for (long[] m : moved) {
            Loc l = olds.get(m[0]);
            this.index.put(m[0], new Loc(f, m[1], l.compLen, l.meta));
            live += HEADER + l.compLen;
         }
         st[0] = live;
         st[1] = live;
         this.compactions++;
      }
   }

   /** The whole root (every save) under maxBytes: the least recently written logs go, other saves' first. */
   private void enforceCap() {
      ArrayList<File> all = new ArrayList<>();
      long total = 0L;
      File[] saves = this.root.listFiles(File::isDirectory);
      if (saves != null) {
         for (File s : saves) {
            File[] fs = s.listFiles((d, n) -> n.endsWith(".lod") || n.endsWith(".tmp"));
            if (fs != null) {
               for (File f : fs) {
                  all.add(f);
                  total += f.length();
               }
            }
         }
      }
      if (total > this.maxBytes) {
         File mine = this.dir;
         all.sort(Comparator.comparing((File f) -> f.getParentFile().equals(mine)).thenComparingLong(File::lastModified));
         for (File f : all) {
            if (total <= this.maxBytes * 9 / 10) {
               break;
            }
            long len = f.length();
            if (f.delete()) {
               total -= len;
               this.deletedFiles++;
               if (f.getParentFile().equals(mine)) {
                  this.fileStats.remove(f);
                  this.index.values().removeIf(l -> l.file.equals(f));
               }
            }
         }
         if (saves != null) {
            for (File s : saves) {
               if (!s.equals(mine)) {
                  String[] left = s.list();
                  if (left != null && left.length == 0) {
                     s.delete();
                  }
               }
            }
         }
      }
      this.diskBytes = total;
   }

   public String stats() {
      return "disk " + (this.diskBytes >> 10) + " KiB under " + this.root.getName() + "/ (cap " + (this.maxBytes >> 20) + " MiB), indexed " + this.index.size() + ", written " + this.written
         + " (" + (this.writtenBytes >> 10) + " KiB of " + (this.writtenRaw >> 10) + " raw, " + this.writeNs / 1000000L + " ms of worker), read " + this.read + " miss " + this.readMiss + " ("
         + this.readNs / 1000000L + " ms), compactions " + this.compactions + ", logs deleted " + this.deletedFiles;
   }
}
