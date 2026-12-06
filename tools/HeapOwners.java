import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Offline reading of a HotSpot heap dump (hprof 1.0.2) for the mc-ferrite census: who holds what, and how much of it
 * is identical. Streaming, three passes, no object graph in memory: per object 30 bytes of side arrays (id, class,
 * size, first referrer, field, content hash), so a 60 M object dump needs about 2.5 GB: run it as a queue cmd job,
 * {@code java -Xmx6g tools/HeapOwners.java <dump.hprof> [top]}.
 *
 * Tables: (1) bytes by owning game class: an object of a library class (java.*, arrays, trove, ...) is booked to the
 * nearest non-library holder up its first-referrer chain, with the field it hangs from; (2) per class, instances with
 * identical shallow content (references compared by identity); (3) per owner field, arrays with identical content;
 * (4) strings by content, by owner field, and the most repeated texts; (5) ArrayList / HashMap emptiness and slack by
 * owner field. Sizes are HotSpot's with compressed references and 12-byte headers (heap under 32 GB).
 */
public final class HeapOwners {
   static final class In {
      final InputStream in;
      final byte[] buf = new byte[1 << 22];
      int pos, lim;
      long total;

      In(String path) throws IOException {
         this.in = new FileInputStream(path);
      }

      boolean fill() throws IOException {
         if (pos < lim) {
            return true;
         }
         int n = in.read(buf, 0, buf.length);
         if (n <= 0) {
            return false;
         }
         pos = 0;
         lim = n;
         return true;
      }

      int u1() throws IOException {
         if (pos >= lim && !fill()) {
            throw new java.io.EOFException();
         }
         total++;
         return buf[pos++] & 0xFF;
      }

      int u2() throws IOException {
         return u1() << 8 | u1();
      }

      int u4() throws IOException {
         if (lim - pos >= 4) {
            int v = (buf[pos] & 0xFF) << 24 | (buf[pos + 1] & 0xFF) << 16 | (buf[pos + 2] & 0xFF) << 8 | buf[pos + 3] & 0xFF;
            pos += 4;
            total += 4;
            return v;
         }
         return u1() << 24 | u1() << 16 | u1() << 8 | u1();
      }

      long u8() throws IOException {
         return (long)u4() << 32 | u4() & 0xFFFFFFFFL;
      }

      void skip(long n) throws IOException {
         while (n > 0) {
            if (pos >= lim && !fill()) {
               throw new java.io.EOFException();
            }
            int k = (int)Math.min(n, lim - pos);
            pos += k;
            total += k;
            n -= k;
         }
      }

      void read(byte[] dst, int off, int len) throws IOException {
         while (len > 0) {
            if (pos >= lim && !fill()) {
               throw new java.io.EOFException();
            }
            int k = Math.min(len, lim - pos);
            System.arraycopy(buf, pos, dst, off, k);
            pos += k;
            total += k;
            off += k;
            len -= k;
         }
      }

      boolean eof() throws IOException {
         return pos >= lim && !fill();
      }

      void close() throws IOException {
         in.close();
      }
   }

   static final class Cls {
      long id, superId, nameId;
      String name = "?";
      byte[] ftypes = new byte[0]; // own instance fields
      long[] fnames = new long[0];
      long[] staticRefs = new long[0]; // values of static reference fields
      long[] staticNames = new long[0];
      // flattened along the super chain (own fields first: the order of an instance dump)
      byte[] types;
      String[] names;
      int[] offs; // offset of each field in the dump's instance bytes
      int realSize; // HotSpot bytes of an instance
      boolean library;
      int index;
   }

   /** -Dvec=lib: org.lwjgl.util.vector.* booked to their holder like library classes (who holds the 6.8 M Vector3f). */
   static final boolean LIB_VECTOR = "lib".equals(System.getProperty("vec"));
   /** -Dlib=prefix,prefix: more classes booked to their holder (e.g. zombie.core.utils.BooleanGrid: who keeps the masks). */
   static final String[] EXTRA_LIB = System.getProperty("lib", "").isEmpty() ? new String[0] : System.getProperty("lib").split(",");

   static boolean extraLib(String name) {
      for (String p : EXTRA_LIB) {
         if (name.startsWith(p)) {
            return true;
         }
      }
      return false;
   }

   static final int[] TYPE_SIZE = {0, 0, 8, 0, 1, 2, 4, 8, 1, 2, 4, 8}; // hprof bytes (ids are 8)
   static final int[] REAL_SIZE = {0, 0, 4, 0, 1, 2, 4, 8, 1, 2, 4, 8}; // HotSpot bytes (compressed refs)
   static final String[] PRIM_NAME = {null, null, null, null, "boolean[]", "char[]", "float[]", "double[]", "byte[]", "short[]", "int[]", "long[]"};

   static final HashMap<Long, String> strings = new HashMap<>();
   static final HashMap<Long, Cls> classById = new HashMap<>();
   static final ArrayList<Cls> classes = new ArrayList<>();
   static final Cls[] primCls = new Cls[12];
   static int idSize;

   static long[] ids;
   static int n;
   static int[] cls, size, referrer;
   static short[] refField;
   static long[] chash;
   static long minId;
   static int[] bucket;
   static final int SHIFT = 9;

   static int find(long id) {
      if (id < minId) {
         return -1;
      }
      long b = (id - minId) >>> SHIFT;
      if (b >= bucket.length - 1) {
         return -1;
      }
      for (int i = bucket[(int)b], e = bucket[(int)b + 1]; i < e; i++) {
         if (ids[i] == id) {
            return i;
         }
      }
      return -1;
   }

   public static void main(String[] args) throws Exception {
      String path = args[0];
      int top = args.length > 1 ? Integer.parseInt(args[1]) : 45;
      long t0 = System.currentTimeMillis();
      pass(path, 0);
      System.out.printf(Locale.ROOT, "# pass 0: %d classes, %d strings, %d objects, %.0f s%n", classes.size(), strings.size(), n, (System.currentTimeMillis() - t0) / 1e3);
      for (Cls c : classes) {
         String s = strings.get(c.nameId);
         c.name = s == null ? "?" : s.replace('/', '.');
      }
      for (int t = 4; t <= 11; t++) {
         Cls c = new Cls();
         c.name = PRIM_NAME[t];
         c.library = true;
         c.index = classes.size();
         classes.add(c);
         primCls[t] = c;
      }
      for (Cls c : classes) {
         flatten(c);
      }
      ids = new long[n];
      n = 0;
      pass(path, 1);
      Arrays.parallelSort(ids, 0, n);
      minId = n == 0 ? 0 : ids[0];
      long span = n == 0 ? 0 : ids[n - 1] - minId;
      bucket = new int[(int)(span >>> SHIFT) + 3];
      {
         int b = 0;
         for (int i = 0; i < n; i++) {
            int bi = (int)((ids[i] - minId) >>> SHIFT);
            while (b <= bi) {
               bucket[b++] = i;
            }
         }
         while (b < bucket.length) {
            bucket[b++] = n;
         }
      }
      cls = new int[n];
      size = new int[n];
      referrer = new int[n];
      refField = new short[n];
      chash = new long[n];
      Arrays.fill(referrer, -1);
      System.out.printf(Locale.ROOT, "# pass 1: ids sorted, span %d MB, %.0f s%n", span >> 20, (System.currentTimeMillis() - t0) / 1e3);
      // statics are roots with a name: referrer = -(2 + class index)
      for (Cls c : classes) {
         for (int i = 0; i < c.staticRefs.length; i++) {
            int j = find(c.staticRefs[i]);
            if (j >= 0 && referrer[j] == -1) {
               referrer[j] = -(2 + c.index);
               refField[j] = (short)i;
            }
         }
      }
      pass(path, 2);
      System.out.printf(Locale.ROOT, "# pass 2: graph read, %.0f s%n", (System.currentTimeMillis() - t0) / 1e3);
      report(top, path);
      System.out.printf(Locale.ROOT, "# done, %.0f s%n", (System.currentTimeMillis() - t0) / 1e3);
   }

   static void flatten(Cls c) {
      if (c.types != null) {
         return;
      }
      ArrayList<Byte> t = new ArrayList<>();
      ArrayList<String> nm = new ArrayList<>();
      int real = 12;
      int depth = 0;
      for (Cls k = c; k != null && depth < 64; k = classById.get(k.superId), depth++) {
         for (int i = 0; i < k.ftypes.length; i++) {
            t.add(k.ftypes[i]);
            String s = strings.get(k.fnames[i]);
            nm.add(s == null ? "?" : s);
            real += REAL_SIZE[k.ftypes[i]];
         }
      }
      c.types = new byte[t.size()];
      c.names = nm.toArray(new String[0]);
      c.offs = new int[t.size()];
      int off = 0;
      for (int i = 0; i < c.types.length; i++) {
         c.types[i] = t.get(i);
         c.offs[i] = off;
         off += TYPE_SIZE[c.types[i]];
      }
      c.realSize = (real + 7) & ~7;
      String nme = c.name;
      c.library = nme.startsWith("java.") || nme.startsWith("[") || nme.startsWith("gnu.trove.") || nme.startsWith("it.unimi.")
            || nme.startsWith("jdk.") || nme.startsWith("sun.") || nme.startsWith("zombie.util.list.") || nme.startsWith("com.google.")
            || nme.startsWith("org.joml.") || nme.startsWith("javax.") || nme.endsWith("[]")
            || (LIB_VECTOR && nme.startsWith("org.lwjgl.util.vector.")) || extraLib(nme);
   }

   static int fieldIndex(Cls c, String name) {
      for (int i = 0; i < c.names.length; i++) {
         if (c.names[i].equals(name)) {
            return i;
         }
      }
      return -1;
   }

   // side lists filled in pass 2
   static int[] alIdx = new int[1 << 16], alSize = new int[1 << 16], alData = new int[1 << 16];
   static int alN;
   static int[] hmIdx = new int[1 << 16], hmSize = new int[1 << 16], hmTable = new int[1 << 16];
   static int hmN;
   static int[] stIdx = new int[1 << 16], stValue = new int[1 << 16];
   static int stN;

   static long getLong(byte[] b, int o) {
      return (b[o] & 0xFFL) << 56 | (b[o + 1] & 0xFFL) << 48 | (b[o + 2] & 0xFFL) << 40 | (b[o + 3] & 0xFFL) << 32
            | (b[o + 4] & 0xFFL) << 24 | (b[o + 5] & 0xFFL) << 16 | (b[o + 6] & 0xFFL) << 8 | b[o + 7] & 0xFFL;
   }

   static int getInt(byte[] b, int o) {
      return (b[o] & 0xFF) << 24 | (b[o + 1] & 0xFF) << 16 | (b[o + 2] & 0xFF) << 8 | b[o + 3] & 0xFF;
   }

   static long mix(long h, long v) {
      h = (h ^ v) * 0x9E3779B97F4A7C15L;
      return h ^ h >>> 29;
   }

   static long hashBytes(long h, byte[] b, int len) {
      int i = 0;
      for (; i + 8 <= len; i += 8) {
         h = mix(h, getLong(b, i));
      }
      long tail = 0;
      for (; i < len; i++) {
         tail = tail << 8 | b[i] & 0xFF;
      }
      return mix(h, tail ^ len);
   }

   static byte[] scratch = new byte[1 << 20];

   static void pass(String path, int which) throws IOException {
      In in = new In(path);
      // header
      while (in.u1() != 0) {
      }
      idSize = in.u4();
      if (idSize != 8) {
         throw new IOException("id size " + idSize + " not supported");
      }
      in.u8();
      while (!in.eof()) {
         int tag = in.u1();
         in.u4();
         long len = in.u4() & 0xFFFFFFFFL;
         if (tag == 0x01 && which == 0) {
            long id = in.u8();
            int sl = (int)(len - 8);
            byte[] b = new byte[sl];
            in.read(b, 0, sl);
            strings.put(id, new String(b, StandardCharsets.UTF_8));
         } else if (tag == 0x02 && which == 0) {
            in.u4();
            long cid = in.u8();
            in.u4();
            long nameId = in.u8();
            Cls c = classById.get(cid);
            if (c == null) {
               c = new Cls();
               c.id = cid;
               c.index = classes.size();
               classes.add(c);
               classById.put(cid, c);
            }
            c.nameId = nameId;
         } else if (tag == 0x0C || tag == 0x1C) {
            long end = len == 0 ? Long.MAX_VALUE : in.total + len;
            heap(in, end, which);
         } else {
            in.skip(len);
         }
      }
      in.close();
      // keep only the strings that name classes and fields
   }

   static void heap(In in, long end, int which) throws IOException {
      while (in.total < end && !in.eof()) {
         int sub = in.u1();
         switch (sub) {
            case 0xFF, 0x05, 0x07 -> in.skip(8);
            case 0x01 -> in.skip(16);
            case 0x02, 0x03, 0x08 -> in.skip(16);
            case 0x04, 0x06 -> in.skip(12);
            case 0x20 -> classDump(in, which);
            case 0x21 -> {
               long id = in.u8();
               in.u4();
               long cid = in.u8();
               int nb = in.u4();
               if (which == 0) {
                  n++;
                  in.skip(nb);
               } else if (which == 1) {
                  ids[n++] = id;
                  in.skip(nb);
               } else {
                  if (nb > scratch.length) {
                     scratch = new byte[nb];
                  }
                  in.read(scratch, 0, nb);
                  instance(id, cid, nb);
               }
            }
            case 0x22 -> {
               long id = in.u8();
               in.u4();
               int cnt = in.u4();
               long acid = in.u8();
               if (which == 0) {
                  n++;
                  in.skip(8L * cnt);
               } else if (which == 1) {
                  ids[n++] = id;
                  in.skip(8L * cnt);
               } else {
                  int me = find(id);
                  Cls c = classById.get(acid);
                  if (me >= 0) {
                     cls[me] = c == null ? -1 : c.index;
                     size[me] = (int)Math.min(Integer.MAX_VALUE, (16L + 4L * cnt + 7) & ~7L);
                  }
                  long h = 0x1234567L + cnt;
                  long left = 8L * cnt;
                  while (left > 0) {
                     int k = (int)Math.min(left, scratch.length & ~7);
                     in.read(scratch, 0, k);
                     for (int o = 0; o < k; o += 8) {
                        long v = getLong(scratch, o);
                        h = mix(h, v);
                        if (v != 0 && me >= 0) {
                           int j = find(v);
                           if (j >= 0 && referrer[j] == -1 && j != me) {
                              referrer[j] = me;
                              refField[j] = -1;
                           }
                        }
                     }
                     left -= k;
                  }
                  if (me >= 0) {
                     chash[me] = h;
                  }
               }
            }
            case 0x23 -> {
               long id = in.u8();
               in.u4();
               int cnt = in.u4();
               int type = in.u1();
               long bytes = (long)cnt * REAL_SIZE[type];
               if (which == 0) {
                  n++;
                  in.skip(bytes);
               } else if (which == 1) {
                  ids[n++] = id;
                  in.skip(bytes);
               } else {
                  int me = find(id);
                  long h = 0x777L * type + cnt;
                  long left = bytes;
                  while (left > 0) {
                     int k = (int)Math.min(left, scratch.length & ~7);
                     in.read(scratch, 0, k);
                     h = hashBytes(h, scratch, k);
                     left -= k;
                  }
                  if (me >= 0) {
                     cls[me] = primCls[type].index;
                     size[me] = (int)Math.min(Integer.MAX_VALUE, (16L + bytes + 7) & ~7L);
                     chash[me] = h;
                  }
               }
            }
            default -> throw new IOException("unknown heap sub-record 0x" + Integer.toHexString(sub) + " at " + in.total);
         }
      }
   }

   static void classDump(In in, int which) throws IOException {
      long cid = in.u8();
      in.u4();
      long superId = in.u8();
      in.skip(8 * 5);
      in.u4(); // instance size
      int cp = in.u2();
      for (int i = 0; i < cp; i++) {
         in.u2();
         int t = in.u1();
         in.skip(TYPE_SIZE[t]);
      }
      int ns = in.u2();
      long[] srefs = new long[ns];
      long[] snames = new long[ns];
      int sr = 0;
      for (int i = 0; i < ns; i++) {
         long nameId = in.u8();
         int t = in.u1();
         if (t == 2) {
            long v = in.u8();
            if (v != 0) {
               srefs[sr] = v;
               snames[sr++] = nameId;
            }
         } else {
            in.skip(TYPE_SIZE[t]);
         }
      }
      int nf = in.u2();
      byte[] ft = new byte[nf];
      long[] fn = new long[nf];
      for (int i = 0; i < nf; i++) {
         fn[i] = in.u8();
         ft[i] = (byte)in.u1();
      }
      if (which == 0) {
         Cls c = classById.get(cid);
         if (c == null) {
            c = new Cls();
            c.id = cid;
            c.index = classes.size();
            classes.add(c);
            classById.put(cid, c);
         }
         c.superId = superId;
         c.ftypes = ft;
         c.fnames = fn;
         c.staticRefs = Arrays.copyOf(srefs, sr);
         c.staticNames = Arrays.copyOf(snames, sr);
      }
   }

   static Cls arrayListCls, hashMapCls, stringCls;
   static int alSizeF = -1, alDataF = -1, hmSizeF = -1, hmTableF = -1, stValueF = -1;

   static void instance(long id, long cid, int nb) {
      int me = find(id);
      Cls c = classById.get(cid);
      if (me < 0 || c == null) {
         return;
      }
      cls[me] = c.index;
      size[me] = c.realSize;
      long h = 0x51ED27L + c.index;
      byte[] t = c.types;
      int o = 0;
      for (int i = 0; i < t.length && o < nb; i++) {
         int ts = TYPE_SIZE[t[i]];
         long v;
         switch (ts) {
            case 8 -> v = getLong(scratch, o);
            case 4 -> v = getInt(scratch, o);
            case 2 -> v = (scratch[o] & 0xFF) << 8 | scratch[o + 1] & 0xFF;
            default -> v = scratch[o];
         }
         h = mix(h, v);
         if (t[i] == 2 && v != 0) {
            int j = find(v);
            if (j >= 0 && referrer[j] == -1 && j != me) {
               referrer[j] = me;
               refField[j] = (short)i;
            }
         }
         o += ts;
      }
      chash[me] = h;
      String name = c.name;
      if (name.equals("java.util.ArrayList")) {
         if (arrayListCls == null) {
            arrayListCls = c;
            alSizeF = fieldIndex(c, "size");
            alDataF = fieldIndex(c, "elementData");
         }
         if (alN == alIdx.length) {
            alIdx = Arrays.copyOf(alIdx, alN * 2);
            alSize = Arrays.copyOf(alSize, alN * 2);
            alData = Arrays.copyOf(alData, alN * 2);
         }
         alIdx[alN] = me;
         alSize[alN] = getInt(scratch, c.offs[alSizeF]);
         alData[alN++] = find(getLong(scratch, c.offs[alDataF]));
      } else if (name.equals("java.util.HashMap")) {
         if (hashMapCls == null) {
            hashMapCls = c;
            hmSizeF = fieldIndex(c, "size");
            hmTableF = fieldIndex(c, "table");
         }
         if (hmN == hmIdx.length) {
            hmIdx = Arrays.copyOf(hmIdx, hmN * 2);
            hmSize = Arrays.copyOf(hmSize, hmN * 2);
            hmTable = Arrays.copyOf(hmTable, hmN * 2);
         }
         hmIdx[hmN] = me;
         hmSize[hmN] = getInt(scratch, c.offs[hmSizeF]);
         hmTable[hmN++] = find(getLong(scratch, c.offs[hmTableF]));
      } else if (name.equals("java.lang.String")) {
         if (stringCls == null) {
            stringCls = c;
            stValueF = fieldIndex(c, "value");
         }
         if (stN == stIdx.length) {
            stIdx = Arrays.copyOf(stIdx, stN * 2);
            stValue = Arrays.copyOf(stValue, stN * 2);
         }
         stIdx[stN] = me;
         stValue[stN++] = find(getLong(scratch, c.offs[stValueF]));
      }
   }

   // ---- owners ----

   /** The nearest non-library holder of object i: returns its class index (or -1 unreferenced, -2-k static of class k) and sets ownerFieldOut. */
   static String ownerFieldOut;
   static final HashMap<Long, String> fieldTextCache = new HashMap<>();

   static int owner(int i) {
      int cur = i;
      String via = null;
      for (int depth = 0; depth < 24; depth++) {
         int r = referrer[cur];
         if (r == -1) {
            ownerFieldOut = via == null ? "(root)" : via;
            return -1;
         }
         if (r <= -2) {
            Cls sc = classes.get(-2 - r);
            int f = refField[cur] & 0xFFFF;
            String fn = f < sc.staticNames.length ? strings.get(sc.staticNames[f]) : "?";
            ownerFieldOut = "static " + fn;
            return r;
         }
         Cls rc = cls[r] < 0 ? null : classes.get(cls[r]);
         if (rc == null) {
            ownerFieldOut = "?";
            return -1;
         }
         if (!rc.library) {
            int f = refField[cur];
            ownerFieldOut = f < 0 || f >= rc.names.length ? "[]" : rc.names[f];
            return rc.index;
         }
         cur = r;
      }
      ownerFieldOut = "(deep)";
      return -1;
   }

   static String ownerName(int o) {
      if (o == -1) {
         return "(no game holder)";
      }
      if (o <= -2) {
         return classes.get(-2 - o).name;
      }
      return classes.get(o).name;
   }

   static final class Agg {
      String owner, field, what;
      long bytes, count;
   }

   static String mbs(long b) {
      return String.format(Locale.ROOT, "%.1f", b / (1024.0 * 1024.0));
   }

   static void report(int top, String path) throws IOException {
      PrintStream out = System.out;
      // owner of every object, as an index into a table of (owner, field)
      HashMap<String, Integer> keyIndex = new HashMap<>();
      ArrayList<String> keyOwner = new ArrayList<>();
      ArrayList<String> keyField = new ArrayList<>();
      int[] okey = new int[n];
      HashMap<Long, Integer> fast = new HashMap<>(); // (owner class, field text id) -> key
      long totalBytes = 0;
      for (int i = 0; i < n; i++) {
         totalBytes += size[i];
         Cls c = cls[i] < 0 ? null : classes.get(cls[i]);
         String ownerText;
         String fieldText;
         if (c != null && !c.library) {
            ownerText = c.name;
            fieldText = "(self)";
         } else {
            int o = owner(i);
            ownerText = ownerName(o);
            fieldText = ownerFieldOut;
         }
         String k = ownerText + "\u0000" + fieldText;
         Integer ki = keyIndex.get(k);
         if (ki == null) {
            ki = keyOwner.size();
            keyIndex.put(k, ki);
            keyOwner.add(ownerText);
            keyField.add(fieldText);
         }
         okey[i] = ki;
      }
      out.printf(Locale.ROOT, "objects=%d bytes=%s MB (HotSpot sizes)%n", n, mbs(totalBytes));

      // (1) bytes by owner class, and by owner.field / object class
      HashMap<String, long[]> byOwner = new HashMap<>();
      HashMap<Long, long[]> byKeyCls = new HashMap<>();
      for (int i = 0; i < n; i++) {
         long[] a = byOwner.computeIfAbsent(keyOwner.get(okey[i]), x -> new long[2]);
         a[0] += size[i];
         a[1]++;
         long[] b = byKeyCls.computeIfAbsent((long)okey[i] << 24 | (cls[i] & 0xFFFFFFL), x -> new long[2]);
         b[0] += size[i];
         b[1]++;
      }
      ArrayList<Map.Entry<String, long[]>> owners = new ArrayList<>(byOwner.entrySet());
      owners.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
      HashMap<String, ArrayList<Map.Entry<Long, long[]>>> detail = new HashMap<>();
      for (Map.Entry<Long, long[]> e : byKeyCls.entrySet()) {
         detail.computeIfAbsent(keyOwner.get((int)(e.getKey() >>> 24)), x -> new ArrayList<>()).add(e);
      }
      out.println("\n== 1. bytes by owning class (library objects booked to their nearest game-class holder) ==");
      out.println("owner | MB | objects | top parts: field -> class MB (count)");
      for (int i = 0; i < Math.min(top * 2, owners.size()); i++) {
         Map.Entry<String, long[]> e = owners.get(i);
         ArrayList<Map.Entry<Long, long[]>> d = detail.get(e.getKey());
         d.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
         StringBuilder sb = new StringBuilder();
         for (int j = 0; j < Math.min(7, d.size()); j++) {
            long key = d.get(j).getKey();
            int ci = (int)(key & 0xFFFFFFL);
            String cn = ci == 0xFFFFFF ? "?" : classes.get(ci).name;
            sb.append(keyField.get((int)(key >>> 24))).append(" -> ").append(shortName(cn)).append(' ').append(mbs(d.get(j).getValue()[0]))
                  .append(" (").append(d.get(j).getValue()[1]).append("); ");
         }
         out.printf(Locale.ROOT, "%s | %s | %d | %s%n", e.getKey(), mbs(e.getValue()[0]), e.getValue()[1], sb);
      }

      // (2) identical shallow content per class; (3) identical arrays per owner field
      long[] sortA = new long[n];
      for (int i = 0; i < n; i++) {
         sortA[i] = (long)(cls[i] & 0x3FFFFF) << 42 | chash[i] & 0x3FFFFFFFFFFL;
      }
      Arrays.parallelSort(sortA);
      long[] clsInst = new long[classes.size() + 1];
      long[] clsDistinct = new long[classes.size() + 1];
      for (int i = 0; i < n; i++) {
         int ci = (int)(sortA[i] >>> 42);
         if (ci >= clsInst.length) {
            continue;
         }
         clsInst[ci]++;
         if (i == 0 || sortA[i] != sortA[i - 1]) {
            clsDistinct[ci]++;
         }
      }
      long[] clsBytes = new long[classes.size() + 1];
      for (int i = 0; i < n; i++) {
         if (cls[i] >= 0) {
            clsBytes[cls[i]] += size[i];
         }
      }
      Integer[] order = new Integer[classes.size()];
      for (int i = 0; i < order.length; i++) {
         order[i] = i;
      }
      long[] wasted = new long[classes.size()];
      for (int i = 0; i < wasted.length; i++) {
         wasted[i] = clsInst[i] == 0 ? 0 : (long)((double)clsBytes[i] * (clsInst[i] - clsDistinct[i]) / clsInst[i]);
      }
      Arrays.sort(order, (a, b) -> Long.compare(wasted[b], wasted[a]));
      out.println("\n== 2. instances with identical shallow content, per class (references by identity; arrays by content) ==");
      out.println("class | instances | MB | distinct contents | MB in repeats (average size x repeats)");
      for (int i = 0; i < Math.min(top, order.length); i++) {
         int ci = order[i];
         if (wasted[ci] <= 0) {
            break;
         }
         out.printf(Locale.ROOT, "%s | %d | %s | %d | %s%n", classes.get(ci).name, clsInst[ci], mbs(clsBytes[ci]), clsDistinct[ci], mbs(wasted[ci]));
      }
      // arrays per owner key
      int arrays = 0;
      for (int i = 0; i < n; i++) {
         Cls c = cls[i] < 0 ? null : classes.get(cls[i]);
         if (c != null && (c.name.endsWith("[]") || c.name.startsWith("["))) {
            sortA[arrays++] = (long)(okey[i] & 0x3FFFFF) << 42 | chash[i] & 0x3FFFFFFFFFFL;
         }
      }
      Arrays.parallelSort(sortA, 0, arrays);
      long[] kInst = new long[keyOwner.size()];
      long[] kDistinct = new long[keyOwner.size()];
      long[] kBytes = new long[keyOwner.size()];
      for (int i = 0; i < arrays; i++) {
         int ki = (int)(sortA[i] >>> 42);
         if (ki >= kInst.length) {
            continue;
         }
         kInst[ki]++;
         if (i == 0 || sortA[i] != sortA[i - 1]) {
            kDistinct[ki]++;
         }
      }
      for (int i = 0; i < n; i++) {
         Cls c = cls[i] < 0 ? null : classes.get(cls[i]);
         if (c != null && (c.name.endsWith("[]") || c.name.startsWith("["))) {
            kBytes[okey[i]] += size[i];
         }
      }
      Integer[] korder = new Integer[keyOwner.size()];
      long[] kWasted = new long[keyOwner.size()];
      for (int i = 0; i < korder.length; i++) {
         korder[i] = i;
         kWasted[i] = kInst[i] == 0 ? 0 : (long)((double)kBytes[i] * (kInst[i] - kDistinct[i]) / kInst[i]);
      }
      Arrays.sort(korder, (a, b) -> Long.compare(kWasted[b], kWasted[a]));
      out.println("\n== 3. arrays with identical content, per owner field (all array types under that field together) ==");
      out.println("owner.field | arrays | MB | distinct contents | MB in repeats");
      for (int i = 0; i < Math.min(top, korder.length); i++) {
         int ki = korder[i];
         if (kWasted[ki] <= 0) {
            break;
         }
         out.printf(Locale.ROOT, "%s.%s | %d | %s | %d | %s%n", keyOwner.get(ki), keyField.get(ki), kInst[ki], mbs(kBytes[ki]), kDistinct[ki], mbs(kWasted[ki]));
      }
      sortA = null;

      // (4) strings
      long[] sh = new long[stN];
      long strBytes = 0;
      for (int i = 0; i < stN; i++) {
         int v = stValue[i];
         sh[i] = v < 0 ? 0 : chash[v];
         strBytes += size[stIdx[i]] + (v < 0 ? 0 : size[v]);
      }
      long[] sorted = sh.clone();
      Arrays.parallelSort(sorted);
      long distinct = 0;
      for (int i = 0; i < stN; i++) {
         if (i == 0 || sorted[i] != sorted[i - 1]) {
            distinct++;
         }
      }
      // distinct value arrays (strings that already share their byte[])
      long[] va = new long[stN];
      for (int i = 0; i < stN; i++) {
         va[i] = stValue[i];
      }
      Arrays.parallelSort(va);
      long distinctArrays = 0;
      for (int i = 0; i < stN; i++) {
         if (i == 0 || va[i] != va[i - 1]) {
            distinctArrays++;
         }
      }
      out.println("\n== 4. strings ==");
      out.printf(Locale.ROOT, "String instances=%d, their value arrays=%d, distinct contents=%d, MB (String + byte[])=%s%n", stN, distinctArrays, distinct, mbs(strBytes));
      // by owner field: instances, distinct, MB, MB in repeats
      long[] sk = new long[stN];
      long[] skBytes = new long[keyOwner.size()];
      long[] skInst = new long[keyOwner.size()];
      long[] skDistinct = new long[keyOwner.size()];
      for (int i = 0; i < stN; i++) {
         int ki = okey[stIdx[i]];
         sk[i] = (long)(ki & 0x3FFFFF) << 42 | sh[i] & 0x3FFFFFFFFFFL;
         skBytes[ki] += size[stIdx[i]] + (stValue[i] < 0 ? 0 : size[stValue[i]]);
      }
      Arrays.parallelSort(sk);
      for (int i = 0; i < stN; i++) {
         int ki = (int)(sk[i] >>> 42);
         if (ki >= skInst.length) {
            continue;
         }
         skInst[ki]++;
         if (i == 0 || sk[i] != sk[i - 1]) {
            skDistinct[ki]++;
         }
      }
      long[] skWasted = new long[keyOwner.size()];
      for (int i = 0; i < korder.length; i++) {
         korder[i] = i;
         skWasted[i] = skInst[i] == 0 ? 0 : (long)((double)skBytes[i] * (skInst[i] - skDistinct[i]) / skInst[i]);
      }
      Arrays.sort(korder, (a, b) -> Long.compare(skWasted[b], skWasted[a]));
      long totalWasted = 0;
      for (long w : skWasted) {
         totalWasted += w;
      }
      out.printf(Locale.ROOT, "MB in repeats within one owner field, all fields: %s%n", mbs(totalWasted));
      out.println("owner.field | strings | MB | distinct contents | MB in repeats");
      for (int i = 0; i < Math.min(top, korder.length); i++) {
         int ki = korder[i];
         if (skWasted[ki] <= 0) {
            break;
         }
         out.printf(Locale.ROOT, "%s.%s | %d | %s | %d | %s%n", keyOwner.get(ki), keyField.get(ki), skInst[ki], mbs(skBytes[ki]), skDistinct[ki], mbs(skWasted[ki]));
      }
      // the most repeated contents: runs in sorted, top by count; texts read back in one more pass
      ArrayList<long[]> runs = new ArrayList<>();
      for (int i = 0; i < stN; ) {
         int j = i;
         while (j < stN && sorted[j] == sorted[i]) {
            j++;
         }
         if (j - i >= 50) {
            runs.add(new long[] {sorted[i], j - i});
         }
         i = j;
      }
      runs.sort((a, b) -> Long.compare(b[1], a[1]));
      HashMap<Long, Long> wantHash = new HashMap<>(); // content hash -> count
      for (int i = 0; i < Math.min(top, runs.size()); i++) {
         wantHash.put(runs.get(i)[0], runs.get(i)[1]);
      }
      HashMap<Long, Long> wantId = new HashMap<>(); // array object id -> content hash
      for (int i = 0; i < stN && !wantHash.isEmpty(); i++) {
         int v = stValue[i];
         if (v >= 0 && wantHash.containsKey(chash[v]) && !wantId.containsValue(chash[v])) {
            wantId.put(ids[v], chash[v]);
         }
      }
      HashMap<Long, String> texts = readArrays(path, wantId);
      out.println("most repeated string contents: count | bytes each | text");
      for (int i = 0; i < Math.min(top, runs.size()); i++) {
         String t = texts.get(runs.get(i)[0]);
         out.printf(Locale.ROOT, "%d | %s%n", runs.get(i)[1], t == null ? "?" : t);
      }

      // (5) ArrayList and HashMap by owner field
      out.println("\n== 5. ArrayList by owner field ==");
      out.println("owner.field | lists | empty | MB of lists | MB of backing arrays | MB of backing arrays of empty lists | unused slots MB");
      collections(out, top, okey, keyOwner, keyField, alN, alIdx, alSize, alData, 4);
      out.println("\n== 5b. HashMap by owner field ==");
      out.println("owner.field | maps | empty | MB of maps | MB of tables | MB of tables of empty maps | -");
      collections(out, top, okey, keyOwner, keyField, hmN, hmIdx, hmSize, hmTable, 0);
   }

   static void collections(PrintStream out, int top, int[] okey, ArrayList<String> keyOwner, ArrayList<String> keyField, int cn, int[] idx, int[] sz, int[] data, int slot) {
      int k = keyOwner.size();
      long[] lists = new long[k], empty = new long[k], selfB = new long[k], backB = new long[k], backEmptyB = new long[k], slack = new long[k];
      for (int i = 0; i < cn; i++) {
         int ki = okey[idx[i]];
         lists[ki]++;
         selfB[ki] += size[idx[i]];
         int d = data[i];
         if (sz[i] == 0) {
            empty[ki]++;
         }
         if (d >= 0 && referrer[d] == idx[i]) { // the backing array is this list's own (not the JDK's shared empty one)
            backB[ki] += size[d];
            if (sz[i] == 0) {
               backEmptyB[ki] += size[d];
            }
            if (slot > 0) {
               slack[ki] += Math.max(0, size[d] - 16 - (long)slot * sz[i]);
            }
         }
      }
      Integer[] order = new Integer[k];
      for (int i = 0; i < k; i++) {
         order[i] = i;
      }
      Arrays.sort(order, (a, b) -> Long.compare(selfB[b] + backB[b], selfB[a] + backB[a]));
      long tl = 0, te = 0, ts = 0, tb = 0, tbe = 0, tsl = 0;
      for (int i = 0; i < k; i++) {
         tl += lists[i];
         te += empty[i];
         ts += selfB[i];
         tb += backB[i];
         tbe += backEmptyB[i];
         tsl += slack[i];
      }
      out.printf(Locale.ROOT, "ALL | %d | %d | %s | %s | %s | %s%n", tl, te, mbs(ts), mbs(tb), mbs(tbe), mbs(tsl));
      for (int i = 0; i < Math.min(top, k); i++) {
         int ki = order[i];
         if (lists[ki] == 0) {
            break;
         }
         out.printf(Locale.ROOT, "%s.%s | %d | %d | %s | %s | %s | %s%n", keyOwner.get(ki), keyField.get(ki), lists[ki], empty[ki], mbs(selfB[ki]), mbs(backB[ki]), mbs(backEmptyB[ki]), mbs(slack[ki]));
      }
   }

   static String shortName(String n) {
      int i = n.lastIndexOf('.');
      return i < 0 ? n : n.substring(i + 1);
   }

   /** One more pass: the text of the byte[] objects in want (object id -> content hash); returns content hash -> "bytes | text". */
   static HashMap<Long, String> readArrays(String path, HashMap<Long, Long> want) throws IOException {
      HashMap<Long, String> res = new HashMap<>();
      if (want.isEmpty()) {
         return res;
      }
      In in = new In(path);
      while (in.u1() != 0) {
      }
      in.u4();
      in.u8();
      while (!in.eof() && res.size() < want.size()) {
         int tag = in.u1();
         in.u4();
         long len = in.u4() & 0xFFFFFFFFL;
         if (tag != 0x0C && tag != 0x1C) {
            in.skip(len);
            continue;
         }
         long end = len == 0 ? Long.MAX_VALUE : in.total + len;
         while (in.total < end && !in.eof()) {
            int sub = in.u1();
            switch (sub) {
               case 0xFF, 0x05, 0x07 -> in.skip(8);
               case 0x01, 0x02, 0x03, 0x08 -> in.skip(16);
               case 0x04, 0x06 -> in.skip(12);
               case 0x20 -> classDump(in, 9);
               case 0x21 -> {
                  in.skip(8 + 4 + 8);
                  in.skip(in.u4() & 0xFFFFFFFFL);
               }
               case 0x22 -> {
                  in.skip(8 + 4);
                  int cnt = in.u4();
                  in.skip(8 + 8L * cnt);
               }
               case 0x23 -> {
                  long id = in.u8();
                  in.u4();
                  int cnt = in.u4();
                  int type = in.u1();
                  long bytes = (long)cnt * REAL_SIZE[type];
                  Long h = want.get(id);
                  if (h != null && bytes < 4096) {
                     byte[] b = new byte[(int)bytes];
                     in.read(b, 0, b.length);
                     String s = new String(b, StandardCharsets.ISO_8859_1).replace('\n', ' ');
                     res.put(h, bytes + " | " + (s.length() > 100 ? s.substring(0, 100) + "..." : s));
                  } else {
                     in.skip(bytes);
                  }
               }
               default -> throw new IOException("unknown heap sub-record 0x" + Integer.toHexString(sub));
            }
         }
      }
      in.close();
      return res;
   }
}
