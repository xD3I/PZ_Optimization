package pzoptagent;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * pzopt/pzopt.patch (2026-12-27, docs/plan-load-patches.md): what we changed in the game's classes, without the classes. The game's part
 * is copied from the player's own projectzomboid.jar when a class loads; the jar is never written, nothing is unpacked, no installer step
 * is needed. Written by tools/patch (pzpatch.Pack), which has the reasons and the checks; this side only copies bytes and compares sums.
 *
 * All or nothing: check() compares every class with the jar's own directory before the first one loads. A jar that differs in one of them
 * gets no patch at all, so the game runs stock and never as a mixture.
 *
 * pzopt/overrides/ holds only classes the jar does not have. Files there that the patch file does not name (left by an older release that was
 * copied over by hand) are ignored.
 */
final class Patches {
   static final int MAGIC = 0x505A5054, VERSION = 1;

   record Entry(String name, boolean added, int stockLength, int stockCrc, int length, int crc, int at, int size, String branches) {
   }

   private final Path base;
   private final byte[] raw;
   private final Map<String, Entry> entries = new LinkedHashMap<>();
   final String revision;

   private Patches(Path base, byte[] raw) throws IOException {
      this.base = base;
      this.raw = raw;
      ByteArrayInputStream bytes = new ByteArrayInputStream(raw);
      DataInputStream in = new DataInputStream(bytes);
      this.revision = in.readUTF();
      int n = in.readInt();
      List<Object[]> rows = new ArrayList<>(n);
      for (int i = 0; i < n; i++) {
         rows.add(new Object[]{in.readUTF(), in.readBoolean(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readUTF()});
      }
      int at = raw.length - bytes.available();
      for (Object[] r : rows) {
         this.entries.put((String)r[0], new Entry((String)r[0], (Boolean)r[1], (Integer)r[2], (Integer)r[3], (Integer)r[4], (Integer)r[5], at, (Integer)r[6], (String)r[7]));
         at += (Integer)r[6];
      }
      if (at != raw.length) {
         throw new IOException("pzopt.patch is damaged");
      }
   }

   /** [base] = the folder pzopt/ of the game. */
   static Patches load(Path base) throws IOException {
      byte[] file = Files.readAllBytes(base.resolve("pzopt.patch"));
      DataInputStream in = new DataInputStream(new ByteArrayInputStream(file));
      if (in.readInt() != MAGIC || in.readInt() != VERSION) {
         throw new IOException("pzopt.patch is not of this version of PZ Optimization");
      }
      byte[] raw = new byte[in.readInt()];
      int crc = in.readInt();
      Inflater inf = new Inflater();
      try {
         inf.setInput(file, 16, file.length - 16);
         int n = 0;
         while (n < raw.length) {
            int k = inf.inflate(raw, n, raw.length - n);
            if (k == 0) {
               break;
            }
            n += k;
         }
         if (n != raw.length || crc(raw) != crc) {
            throw new IOException("pzopt.patch is damaged");
         }
      } catch (java.util.zip.DataFormatException e) {
         throw new IOException("pzopt.patch is damaged", e);
      } finally {
         inf.end();
      }
      return new Patches(base, raw);
   }

   Set<String> names() {
      return this.entries.keySet();
   }

   boolean has(String name) {
      return this.entries.containsKey(name);
   }

   /** One of the jar's classes that we change (false for a class of our own). */
   boolean patches(String name) {
      Entry e = this.entries.get(name);
      return e != null && !e.added;
   }

   /** The classes the jar does not have. */
   List<String> added() {
      return this.entries.values().stream().filter(Entry::added).map(Entry::name).toList();
   }

   /** class -> the ids of the condition forms it has ("17,272"), for those that have any. */
   Map<String, String> branches() {
      Map<String, String> r = new LinkedHashMap<>();
      this.entries.values().stream().filter(e -> !e.branches.isEmpty()).forEach(e -> r.put(e.name, e.branches));
      return r;
   }

   /** What does not fit: classes of the jar that are not the ones the patches were made from, files of ours that are missing or changed. */
   List<String> check(ZipFile jar) throws IOException {
      List<String> bad = new ArrayList<>();
      for (Entry e : this.entries.values()) {
         ZipEntry z = jar.getEntry(e.name + ".class");
         if (e.added) {
            Path f = file(e.name);
            if (z != null) {
               bad.add(e.name + " (now in the jar)");
            } else if (!Files.isRegularFile(f) || Files.size(f) != e.length) {
               bad.add("pzopt/overrides/" + e.name + ".class (missing or changed)");
            }
         } else if (z == null || z.getSize() != e.stockLength || (int)z.getCrc() != e.stockCrc) {
            bad.add(e.name);
         }
      }
      return bad;
   }

   private Path file(String name) {
      return this.base.resolve("overrides").resolve(name + ".class");
   }

   /** Our form of a class. [stock]: the jar's bytes; bytes another agent has changed already are refused. */
   byte[] bytes(String name, byte[] stock) throws IOException {
      Entry e = this.entries.get(name);
      byte[] out;
      if (e.added) {
         out = Files.readAllBytes(file(name));
      } else {
         if (!fits(name, stock)) {
            throw new IOException("not the jar's bytes");
         }
         out = apply(this.raw, e.at, e.size, stock, e.length);
      }
      if (out.length != e.length || crc(out) != e.crc) {
         throw new IOException("the result is not the one that was built");
      }
      return out;
   }

   boolean fits(String name, byte[] stock) {
      Entry e = this.entries.get(name);
      return stock != null && stock.length == e.stockLength && crc(stock) == e.stockCrc;
   }

   /** [bytes of ours: count, bytes] [copy from the jar's class: count, how far from the end of the last copy], again and again. */
   static byte[] apply(byte[] ops, int at, int size, byte[] stock, int length) throws IOException {
      byte[] out = new byte[length];
      int[] p = {at};
      int n = 0, from = 0, end = at + size;
      try {
         while (p[0] < end) {
            int own = number(ops, p);
            System.arraycopy(ops, p[0], out, n, own);
            p[0] += own;
            n += own;
            int copy = number(ops, p);
            if (copy > 0) {
               int d = number(ops, p);
               from += d >>> 1 ^ -(d & 1);
               System.arraycopy(stock, from, out, n, copy);
               n += copy;
               from += copy;
            }
         }
      } catch (IndexOutOfBoundsException e) {
         throw new IOException("pzopt.patch is damaged", e);
      }
      if (n != length) {
         throw new IOException("pzopt.patch is damaged");
      }
      return out;
   }

   private static int number(byte[] b, int[] p) {
      int v = 0;
      for (int s = 0; ; s += 7) {
         byte x = b[p[0]++];
         v |= (x & 127) << s;
         if (x >= 0) {
            return v;
         }
      }
   }

   static int crc(byte[] b) {
      CRC32 c = new CRC32();
      c.update(b, 0, b.length);
      return (int)c.getValue();
   }
}
