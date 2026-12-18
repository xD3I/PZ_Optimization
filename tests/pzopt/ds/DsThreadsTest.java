package pzopt.ds;

import java.lang.reflect.Constructor;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import pzopt.Ds;
import zombie.characters.CharacterStat;
import zombie.characters.traits.CharacterTraits;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.ItemTag;

/**
 * Several threads write and read the containers of the pass where the thread review (2026-12-17) found them weaker than the game's: another
 * key's value, an entry that is missing while another one is removed, two writers, views built inside a read, numbers given twice.
 * An argument picks the tests whose name contains it (a control run on older classes goes test by test).
 */
public class DsThreadsTest {
   interface Job {
      void run(int thread) throws Exception;
   }

   static int fails;
   static String only;
   static volatile boolean stop;

   static boolean wanted(String name) {
      return only == null || name.contains(only);
   }

   /** Runs the jobs at once; what they throw counts as wrong. */
   static void together(AtomicLong wrong, String[] first, Job... jobs) throws Exception {
      AtomicInteger ready = new AtomicInteger();
      Thread[] ts = new Thread[jobs.length];
      for (int i = 0; i < jobs.length; i++) {
         int id = i;
         ts[i] = new Thread(() -> {
            ready.incrementAndGet();
            while (ready.get() < jobs.length) {
               Thread.onSpinWait();
            }
            try {
               jobs[id].run(id);
            } catch (Throwable t) {
               wrong.incrementAndGet();
               first[0] = t.toString();
            }
         });
         ts[i].setDaemon(true);
         ts[i].start();
      }
      for (Thread t : ts) {
         t.join();
      }
   }

   static void done(String name, long asked, AtomicLong wrong, String[] first) {
      if (wrong.get() != 0) {
         fails++;
      }
      System.out.println("DsThreadsTest " + name + ": " + asked + " asked, " + wrong.get() + " wrong" + (first[0] != null ? ", e.g. " + first[0] : ""));
   }

   static String[] names(String p, int n) {
      String[] s = new String[n];
      for (int i = 0; i < n; i++) {
         s[i] = (p + i).intern();
      }
      return s;
   }

   /** The table is emptied and filled with other names in the same slots: a name's answer is its own value or null. */
   static void reusedSlots() throws Exception {
      NameTable<String> t = new NameTable<>(4);
      String[] k = names("k", 64);
      AtomicLong wrong = new AtomicLong(), asked = new AtomicLong();
      String[] first = {null};
      stop = false;
      Job read = id -> {
         long n = 0;
         for (int i = id; !stop; i++, n++) {
            String v = t.get(k[i & 63]);
            if (v != null && v != k[i & 63]) {
               wrong.incrementAndGet();
               first[0] = k[i & 63] + " -> " + v;
            }
         }
         asked.addAndGet(n);
      };
      together(wrong, first, id -> {
         for (int r = 0; r < 3000000; r++) {
            t.clear();
            t.put(k[r & 63], k[r & 63]);
            t.put(k[r * 7 & 63], k[r * 7 & 63]);
         }
         stop = true;
      }, read, read, read);
      done("other names in reused slots", asked.get(), wrong, first);
   }

   /** One entry comes and goes; all the others are always found and always with their own value. */
   static <K> void steady(String name, Map<K, Object> m, K[] keys, int changes, boolean throughView) throws Exception {
      int n = keys.length - 8;
      for (int i = 0; i < n; i++) {
         m.put(keys[i], "v" + keys[i]);
      }
      Object[] v = new Object[n];
      for (int i = 0; i < n; i++) {
         v[i] = m.get(keys[i]);
      }
      AtomicLong wrong = new AtomicLong(), asked = new AtomicLong();
      String[] first = {null};
      stop = false;
      Job read = id -> {
         long c = 0;
         for (int i = id * 31; !stop; i++, c++) {
            int at = i % n;
            Object x = m.get(keys[at]);
            if (x != v[at]) {
               wrong.incrementAndGet();
               first[0] = keys[at] + " -> " + x;
            }
         }
         asked.addAndGet(c);
      };
      together(wrong, first, id -> {
         try {
            for (int r = 0; r < changes; r++) {
               K k = keys[n + (r & 7)];
               m.put(k, "x" + k);
               if (throughView) {
                  for (Iterator<K> it = m.keySet().iterator(); it.hasNext();) {
                     if (it.next().equals(k)) {
                        it.remove();
                     }
                  }
               } else {
                  m.remove(k);
               }
            }
         } finally {
            stop = true;
         }
      }, read, read, read);
      done(name, asked.get(), wrong, first);
   }

   /** Threads that fill one map at once: afterwards nothing is lost and no key has another's value. */
   static <K> void writers(String name, java.util.function.Supplier<Map<K, Object>> make, K[] keys, int rounds) throws Exception {
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      for (int r = 0; r < rounds; r++) {
         Map<K, Object> m = make.get();
         Job write = id -> {
            for (int i = id; i < keys.length; i += 4) {
               m.put(keys[i], keys[i]);
            }
         };
         together(wrong, first, write, write, write, write);
         for (K k : keys) {
            if (m.get(k) != k) {
               wrong.incrementAndGet();
               first[0] = k + " -> " + m.get(k);
            }
         }
      }
      done(name, (long)rounds * keys.length, wrong, first);
   }

   /** The walk order is asked for while an entry is added: once the writer is done, the order has all of them. */
   static void order() throws Exception {
      String[] k = names("o", 40);
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      int rounds = 4000;
      for (int r = 0; r < rounds; r++) {
         NameMap<Object> m = new NameMap<>(Ds.F_SHADER_PARAMS, -1, 64, false, false, false);
         for (int i = 0; i < 30; i++) {
            m.put(k[i], k[i]);
         }
         Job ask = id -> {
            for (int i = 0; i < 12; i++) {
               try {
                  m.order();
               } catch (RuntimeException e) { // the walk of a map that changes throws in the game's HashMap too
               }
            }
         };
         together(wrong, first, id -> {
            for (int i = 30; i < 40; i++) {
               m.put(k[i], k[i]);
            }
         }, ask, ask);
         if (m.order().names.length != 40 || Arrays.asList(m.order().names).contains(null)) {
            wrong.incrementAndGet();
            first[0] = m.order().names.length + " names instead of 40";
         }
      }
      done("walk order after a put", rounds, wrong, first);
   }

   static final class Param extends OperandKey {
      Param(int slot) {
         dsNumber(slot);
      }
   }

   /** Two threads look at the views at once; nobody writes. */
   static void views() throws Exception {
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      int rounds = 4000;
      for (int r = 0; r < rounds; r++) {
         SlotMap<Param, Object> m = new SlotMap<>();
         for (int i = 1; i <= 12; i++) {
            m.put(new Param(i), i);
         }
         Job look = id -> {
            for (int i = 0; i < 4; i++) {
               int sum = 0;
               for (Map.Entry<Param, Object> e : m.entrySet()) {
                  sum += (Integer)e.getValue();
               }
               if (sum != 78 || m.size() != 12) {
                  wrong.incrementAndGet();
                  first[0] = "sum " + sum + " instead of 78";
               }
            }
         };
         together(wrong, first, look, look, look);
      }
      done("state parameter views", rounds, wrong, first);
   }

   /** Somebody asks for the whole map (two threads at once) while others ask for one trait. */
   static void traits() throws Exception {
      CharacterTrait own = CharacterTrait.ASTHMATIC, other = CharacterTrait.OUTDOORSMAN;
      int n = new CharacterTraits().getTraits().size();
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      int rounds = 6000;
      for (int r = 0; r < rounds; r++) {
         CharacterTraits t = new CharacterTraits();
         t.add(own);
         Job whole = id -> {
            Map<CharacterTrait, Boolean> m = t.getTraits();
            int c = 0;
            for (Map.Entry<CharacterTrait, Boolean> e : m.entrySet()) {
               c += e.getValue() == (e.getKey() == own) ? 1 : 1000000;
            }
            if (c != n || m.size() != n) {
               wrong.incrementAndGet();
               first[0] = c + " / " + m.size() + " traits instead of " + n;
            }
         };
         Job one = id -> {
            for (int i = 0; i < 60; i++) {
               if (!t.get(own) || t.get(other)) {
                  wrong.incrementAndGet();
               }
            }
         };
         together(wrong, first, whole, whole, one, one);
      }
      done("traits while the map is handed out", rounds, wrong, first);
   }

   /** Four threads construct at once: every object has a number of its own, below the count, and a stat's default is at its number. */
   static void numbers() throws Exception {
      Constructor<ItemTag> tag = ItemTag.class.getDeclaredConstructor(String.class);
      tag.setAccessible(true);
      Constructor<CharacterTrait> trait = CharacterTrait.class.getDeclaredConstructor();
      trait.setAccessible(true);
      Constructor<CharacterStat> stat = CharacterStat.class.getDeclaredConstructor(String.class, float.class, float.class, float.class);
      stat.setAccessible(true);
      int each = 500;
      CharacterStat[] stats = new CharacterStat[4 * each];
      int[][] got = new int[3][4 * each];
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      Job make = id -> {
         for (int i = 0; i < each; i++) {
            int at = id * each + i;
            got[0][at] = tag.newInstance("t").pzoptIndex;
            got[1][at] = trait.newInstance().pzoptIndex;
            stats[at] = stat.newInstance("s" + at, 0.0F, 1.0F, (float)at);
            got[2][at] = stats[at].pzoptIndex;
         }
      };
      together(wrong, first, make, make, make, make);
      for (int[] a : got) {
         int d = a.length - (int)Arrays.stream(a).distinct().count();
         if (d != 0) {
            wrong.addAndGet(d);
            first[0] = d + " numbers given twice";
         }
      }
      java.lang.reflect.Field f = CharacterStat.class.getDeclaredField("pzoptDefaults");
      f.setAccessible(true);
      float[] all = (float[])f.get(null);
      for (int i = 0; i < stats.length; i++) {
         int at = stats[i].pzoptIndex;
         if (at >= all.length || all[at] != i) {
            wrong.incrementAndGet();
            first[0] = "stat " + i + " has no default or another's";
         }
      }
      done("numbers of tags, traits and stats", 3L * got[0].length, wrong, first);
   }

   /** A poll that starts after an offer returned must not say empty while something is in the queue. */
   static void ring() throws Exception {
      RingClq<Integer> q = new RingClq<>();
      int each = 1500000;
      AtomicInteger offered = new AtomicInteger();
      AtomicLong wrong = new AtomicLong();
      String[] first = {null};
      Job offer = id -> {
         for (int i = 0; i < each; i++) {
            q.offer(i);
            offered.incrementAndGet();
         }
      };
      together(wrong, first, id -> {
         for (int taken = 0; taken < 3 * each;) {
            boolean some = offered.get() > taken;
            if (q.poll() != null) {
               taken++;
            } else if (some) {
               wrong.incrementAndGet();
               first[0] = "empty with at least one offer complete";
            }
         }
      }, offer, offer, offer);
      done("ring queue polls", 3L * each, wrong, first);
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.dsFast", "true"); // before Config loads
      only = args.length > 0 ? args[0] : null;
      String[] k = names("name", 1500);
      Integer[] ints = new Integer[1500];
      Long[] longs = new Long[1500];
      for (int i = 0; i < ints.length; i++) {
         ints[i] = 1000 + i * 3;
         longs[i] = 1000003L * i; // the first one is 0
      }
      if (wanted("reused")) reusedSlots();
      if (wanted("names-steady")) steady("names-steady, one name removed", new NameMap<>(Ds.F_SHARED_TEXTURES, -1, 4096, false, false, false), k, 3000, false);
      if (wanted("direct-steady")) steady("direct-steady, the variant that holds the array", new NameMap<>(Ds.F_SHARED_TEXTURES, -1, 4096, true, false, false), k, 3000, false);
      if (wanted("numbers-steady")) steady("numbers-steady, one key removed", new NumMap<>(Integer.class, Ds.F_SHARED_CHUNKS, 0, 4096), ints, 200000, false);
      if (wanted("view-steady")) steady("view-steady, one key removed through a view", new NumMap<>(Integer.class, Ds.F_SHARED_CHUNKS, 0, 4096), ints, 3000, true);
      if (wanted("indexed-steady")) steady("indexed-steady, the variant's map", new IndexedHashMap<>(8192), ints, 200000, false);
      if (wanted("names-writers")) writers("names-writers", () -> new NameMap<>(Ds.F_SHARED_TEXTURES, -1, 16, false, false, false), k, 400);
      if (wanted("numbers-writers")) writers("numbers-writers", () -> new NumMap<>(Long.class, Ds.F_SHARED_CHUNKS, 0, 16), longs, 400);
      if (wanted("ids-writers")) writers("ids-writers", () -> new IntKeyMap<>(Ds.F_SHADER_BY_ID, -1), ints, 400);
      if (wanted("order")) order();
      if (wanted("views")) views();
      if (wanted("traits")) traits();
      if (wanted("numbered")) numbers();
      if (wanted("ring")) ring();
      if (fails != 0) {
         throw new AssertionError(fails + " tests with wrong answers");
      }
      System.out.println("DsThreadsTest ok");
   }
}
