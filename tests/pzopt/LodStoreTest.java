package pzopt;

import static pzopt.Check.check;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;

/** pzopt.LodStore / LodMap / the LodPolicy keys (mc-lod, 2026-12-05): impostors on disk per save, bounded; the lookup map. */
public class LodStoreTest {
   private static ByteBuffer image(int px, int n, int seed) {
      ByteBuffer b = ByteBuffer.allocateDirect(px * px * 4 * n);
      for (int i = 0; i < b.capacity(); i++) {
         b.put(i, (byte)(i * 31 + seed + i / 7));
      }
      return b;
   }

   private static LodStore.Loaded take(LodStore s) throws Exception {
      long end = System.currentTimeMillis() + 5000L;
      for (;;) {
         LodStore.Loaded l = s.poll();
         if (l != null || System.currentTimeMillis() > end) {
            return l;
         }
         Thread.sleep(2L);
      }
   }

   private static void rm(File f) {
      File[] c = f.listFiles();
      if (c != null) {
         for (File x : c) {
            rm(x);
         }
      }
      f.delete();
   }

   public static void main(String[] args) throws Exception {
      // keys
      int[][] cs = {{0, 0}, {1, -1}, {-1, 1}, {1001, 1401}, {-70000, 65000}, {(1 << 26) - 1, -(1 << 26)}};
      for (int[] c : cs) {
         for (int set = 0; set < 16; set += 5) {
            long k = LodPolicy.key(c[0], c[1], set);
            check(k >= 0L, "the sign bit stays clear");
            check(LodPolicy.keyX(k) == c[0] && LodPolicy.keyY(k) == c[1] && LodPolicy.keySet(k) == set, "key round trip " + c[0] + "," + c[1] + "," + set);
            check((k & (1L << 54) - 1) == LodPolicy.key(c[0], c[1]), "the chunk key is the low part");
         }
      }
      check(LodPolicy.sourceLevel(1024, 128) == 3 && LodPolicy.sourceLevel(512, 128) == 2 && LodPolicy.sourceLevel(1024, 256) == 2 && LodPolicy.sourceLevel(128, 128) == 0,
         "the bake's mip level that is the impostor");
      check(LodPolicy.sourceLevel(64, 128) == -1 && LodPolicy.sourceLevel(1000, 128) == -1, "no level of that size");
      check(LodPolicy.relight(0.5F, 1.0F) == 2.0F && LodPolicy.relight(1.0F, 0.1F) == 0.25F && LodPolicy.relight(0.0F, 1.0F) == 1.0F, "relight within [1/4, 4]");
      check(LodPolicy.worthWriting(false, 0L, 0F, 1F), "nothing on disk: write");
      check(!LodPolicy.worthWriting(true, 512L | 32L | 1024L, 0.8F, 0.8F), "a re-created / re-lit level under the same light: no write");
      check(LodPolicy.worthWriting(true, 64L, 0.8F, 0.8F) && LodPolicy.worthWriting(true, 4096L, 0.8F, 0.8F), "an object or tree change: write");
      check(LodPolicy.worthWriting(true, 32L, 0.4F, 0.8F) && LodPolicy.worthWriting(true, 32L, 0.8F, 0.5F) && !LodPolicy.worthWriting(true, 32L, 0.8F, 0.9F), "the light moved by more than a quarter: write");

      // the map
      LodMap<String> m = new LodMap<>(4);
      java.util.HashMap<Long, String> ref = new java.util.HashMap<>();
      java.util.Random rnd = new java.util.Random(7);
      for (int i = 0; i < 20000; i++) {
         long k = LodPolicy.key(rnd.nextInt(60) - 30, rnd.nextInt(60) - 30);
         int op = rnd.nextInt(3);
         if (op == 0) {
            m.put(k, "v" + i);
            ref.put(k, "v" + i);
         } else if (op == 1) {
            String a = m.remove(k), b = ref.remove(k);
            check(a == null ? b == null : a.equals(b), "remove agrees");
         } else {
            String a = m.get(k), b = ref.get(k);
            check(a == null ? b == null : a.equals(b), "get agrees");
         }
         check(m.size() == ref.size(), "size agrees");
      }
      int[] n = {0};
      m.forEach(v -> n[0]++);
      check(n[0] == ref.size(), "forEach visits every value");
      m.clearAll();
      check(m.size() == 0 && m.get(LodPolicy.key(0, 0)) == null, "clearAll empties the map");
      m.put(LodPolicy.key(3, -4), "x");
      check("x".equals(m.get(LodPolicy.key(3, -4))) && m.size() == 1, "usable after clearAll");

      // the store
      File root = Files.createTempDirectory("pzlod").toFile();
      try {
         int px = 8, raw = px * px * 4;
         LodStore s = new LodStore(root, "save-a", px, 64L << 20);
         s.drain();
         check(s.ready() && s.indexed() == 0, "a new store is empty");
         long[] keys = {LodPolicy.key(10, 20, 0), LodPolicy.key(10, 20, 1), LodPolicy.key(-40, 7, 0), LodPolicy.key(300, 300, 0)};
         float[][] metas = new float[keys.length][LodStore.META];
         for (int i = 0; i < keys.length; i++) {
            metas[i][0] = 1024F;
            metas[i][7] = 0.5F + i;
         }
         ByteBuffer px1 = image(px, keys.length, 3);
         boolean[] doneFlag = {false};
         s.write(keys, metas, px1, () -> doneFlag[0] = true);
         s.drain();
         check(doneFlag[0] && s.indexed() == 4 && s.written == 4, "four records written");
         check(new File(s.dir(), "r_0_1.lod").isFile() && new File(s.dir(), "r_-3_0.lod").isFile() && new File(s.dir(), "r_18_18.lod").isFile(), "one log per 16 x 16 chunks");
         check(s.has(keys[1]) && !s.has(LodPolicy.key(10, 20, 2)) && s.meta(keys[3])[7] == 3.5F, "the index answers has / meta");
         s.request(keys[2]);
         LodStore.Loaded l = take(s);
         check(l != null && l.key == keys[2] && l.pixels != null && l.pixels.remaining() == raw, "a read comes back");
         for (int i = 0; i < raw; i++) {
            check(l.pixels.get(i) == px1.get(2 * raw + i), "the pixels survive the round trip");
         }
         s.recycle(l.pixels);
         s.request(LodPolicy.key(1, 1, 0));
         l = take(s);
         check(l != null && l.pixels == null, "a key not on disk reads as a miss");
         // a newer record replaces the older one, also after a reopen
         ByteBuffer px2 = image(px, 1, 99);
         float[][] m2 = {new float[LodStore.META]};
         m2[0][7] = 9F;
         s.write(new long[] {keys[0]}, m2, px2, null);
         s.close();
         s = new LodStore(root, "save-a", px, 64L << 20);
         s.drain();
         check(s.indexed() == 4 && s.meta(keys[0])[7] == 9F, "the reopened index holds the newest record of each key");
         s.request(keys[0]);
         l = take(s);
         check(l != null && l.pixels != null && l.pixels.get(5) == px2.get(5), "and reads its pixels");
         s.close();
         // another impostor side: the logs are dropped
         s = new LodStore(root, "save-a", 16, 64L << 20);
         s.drain();
         check(s.indexed() == 0 && s.deletedFiles == 3, "logs of another impostor side are deleted");
         s.close();
         // the cap: other saves' logs go first, then the oldest of this save
         int big = 64, braw = big * big * 4;
         LodStore other = new LodStore(root, "save-b", big, 64L << 20);
         java.util.Random r2 = new java.util.Random(1);
         ByteBuffer noise = ByteBuffer.allocateDirect(braw * 40);
         for (int i = 0; i < noise.capacity(); i++) {
            noise.put(i, (byte)r2.nextInt());
         }
         long[] k40 = new long[40];
         float[][] m40 = new float[40][LodStore.META];
         for (int i = 0; i < 40; i++) {
            k40[i] = LodPolicy.key(i * 16, 0, 0);
         }
         other.write(k40, m40, noise, null);
         other.close();
         check(new File(root, "save-b").list().length == 40, "40 logs of another save (" + new File(root, "save-b").list().length + ")");
         LodStore capped = new LodStore(root, "save-c", big, 1L << 20); // 1 MiB cap: the 40 x ~16 KiB of noise mostly stay
         capped.drain();
         long before = capped.diskBytes;
         for (int i = 0; i < 40; i++) {
            k40[i] = LodPolicy.key(i * 16, 1600, 0);
         }
         capped.write(k40, m40, noise, null);
         for (int i = 0; i < 40; i++) {
            k40[i] = LodPolicy.key(i * 16, 3200, 0);
         }
         capped.write(k40.clone(), m40, noise, null);
         capped.drain();
         check(before > 600 << 10 && capped.diskBytes <= 1L << 20, "the root stays under the cap: " + before + " -> " + capped.diskBytes);
         check(!new File(root, "save-b").exists(), "the other save's logs went first, its empty folder too");
         check(capped.deletedFiles >= 40 && capped.indexed() < 80 && capped.indexed() > 0, "then this save's oldest: " + capped.indexed() + " left of 80");
         capped.close();
         // compaction: rewriting one key many times keeps its log near one record
         LodStore c = new LodStore(root, "save-d", big, 64L << 20);
         long kk = LodPolicy.key(5, 5, 0);
         for (int i = 0; i < 200; i++) {
            ByteBuffer one = noise.duplicate();
            one.position(0).limit(braw);
            c.write(new long[] {kk}, new float[][] {new float[LodStore.META]}, one.slice(), null);
         }
         c.drain();
         long len = new File(c.dir(), "r_0_0.lod").length();
         check(c.compactions > 0 && len < 3L << 20, "the log was compacted: " + len + " bytes after 200 rewrites of one " + braw + "-byte image, " + c.compactions + " compactions");
         c.request(kk);
         l = take(c);
         check(l != null && l.pixels != null && l.pixels.get(100) == noise.get(100), "and still reads");
         c.close();
      } finally {
         rm(root);
      }
      System.out.println("LodStoreTest ok");
   }
}
