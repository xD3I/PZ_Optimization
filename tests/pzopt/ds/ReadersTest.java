package pzopt.ds;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** The drop-ins that build something inside a read, read by many threads while nobody writes (the stock types allow that): same answers, same order. */
public class ReadersTest {
   static void run(String name, java.util.function.Function<Random, Object[]> make, int rounds) throws Exception {
      int T = 6; ExecutorService p = Executors.newFixedThreadPool(T); AtomicReference<String> bad = new AtomicReference<>(); CyclicBarrier go = new CyclicBarrier(T);
      for (int r = 0; r < rounds && bad.get() == null; r++) {
         Object[] o = make.apply(new Random(r)); List<Future<?>> f = new ArrayList<>(); int round = r;
         for (int t = 0; t < T; t++) f.add(p.submit(() -> { go.await(); for (int k = 0; k < 4; k++) {
               if (o[0] instanceof Map<?, ?> m) { Map<?, ?> h = (Map<?, ?>)o[1]; for (int again = 0; again < 8; again++) for (Object q : (Object[])o[2]) if (m.get(q) != h.get(q) || m.containsKey(q) != h.containsKey(q)) bad.set(name + " round " + round + " get " + q); if (!new ArrayList<>(m.keySet()).equals(new ArrayList<>(h.keySet())) || !new ArrayList<>(m.values()).equals(new ArrayList<>(h.values()))) bad.set(name + " round " + round + " order"); }
               else { List<?> m = (List<?>)o[0], h = (List<?>)o[1]; for (Object q : (Object[])o[2]) if (m.contains(q) != h.contains(q)) bad.set(name + " round " + round + " contains"); } } return null; }));
         for (Future<?> x : f) x.get();
      }
      p.shutdown(); if (bad.get() != null) throw new AssertionError(bad.get()); System.out.println(name + ": " + rounds + " rounds, " + T + " readers OK");
   }
   static Object[] maps(Map<Object, Object> m, Map<Object, Object> h, Random r) {
      int n = 10 + r.nextInt(120); Object[] ks = new Object[n]; for (int i = 0; i < n; i++) { ks[i] = "k" + r.nextInt(5000); if (i % 3 != 0) { Object v = i; m.put(ks[i], v); h.put(ks[i], v); } // one boxed object for both: the readers compare by reference
      }
      // a cache of the older content exists, then a removal through a view, as a frame's game thread would do before the workers start
      for (int i = 0; i < 400; i++) m.get(ks[i % n]); int d = 2 + r.nextInt(3); m.values().removeIf(v -> (Integer)v % d == 0); h.values().removeIf(v -> (Integer)v % d == 0); return new Object[]{m, h, ks};
   }
   public static void main(String[] a) throws Exception {
      run("FlatHashMap", r -> maps(new FlatHashMap<>(), new HashMap<>(), r), pzopt.Rounds.of(20000, 4000)); run("FlatFilterMap", r -> maps(new FlatFilterMap<>(), new HashMap<>(), r), pzopt.Rounds.of(20000, 4000)); run("FilterHashMap", r -> maps(new FilterHashMap<>(), new HashMap<>(), r), pzopt.Rounds.of(20000, 4000)); run("IndexedHashMap", r -> maps(new IndexedHashMap<>(), new HashMap<>(), r), pzopt.Rounds.of(20000, 4000));
      run("IndexedArrayList", r -> { int n = 30 + r.nextInt(100); Object[] ks = new Object[n]; List<Object> l = new IndexedArrayList<>(), h = new ArrayList<>(); for (int i = 0; i < n; i++) { ks[i] = new Object(); l.add(ks[i]); h.add(ks[i]); } for (int i = 0; i < 60; i++) l.contains(ks[i % n]); for (int i = 0; i < n / 4; i++) { l.remove(i); h.remove(i); } return new Object[]{l, h, ks}; }, pzopt.Rounds.of(20000, 4000));
   }
}
