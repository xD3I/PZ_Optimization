package pzopt.ds;

import java.util.*;
import java.util.concurrent.atomic.*;

/** SnapshotChm / SnapshotHashtable under threads: a thread sees its own writes at once, and every write another thread has announced. */
public class SnapshotThreadsTest {
   static void run(String name, Map<String, Integer> m, int writers, int readers, int pause) throws Exception {
      int K = 24; AtomicIntegerArray said = new AtomicIntegerArray(writers * K); AtomicReference<String> bad = new AtomicReference<>(); AtomicInteger live = new AtomicInteger(writers); LongAdder reads = new LongAdder(); List<Thread> ts = new ArrayList<>();
      String[] ks = new String[writers * K]; for (int i = 0; i < ks.length; i++) { ks[i] = "key" + i; m.put(ks[i], 0); }
      for (int w = 0; w < writers; w++) { int id = w; ts.add(new Thread(() -> { Random r = new Random(id); try { for (int s = 1; s <= 6000 && bad.get() == null; s++) { int i = id * K + r.nextInt(K);
            // values only grow; now and then the key is taken out and put back
            if (s % 50 == 0) { m.remove(ks[i]); if (m.get(ks[i]) != null || m.containsKey(ks[i])) bad.set(name + " own remove not seen"); m.put(ks[i], s); } else if (s % 7 == 0) m.merge(ks[i], s, Math::max); else m.put(ks[i], s);
            Integer v = m.get(ks[i]); if (v == null || v != s) bad.set(name + " own write not seen: " + v + " after " + s); said.set(i, s); for (int q = 0; q < pause; q++) { Integer o = m.get(ks[id * K + q % K]); if (o == null) bad.set(name + " own key lost"); } } } finally { live.decrementAndGet(); } })); }
      for (int t = 0; t < readers; t++) { int id = t; ts.add(new Thread(() -> { Random r = new Random(99 + id); while (live.get() > 0 && bad.get() == null) { int i = r.nextInt(ks.length), floor = said.get(i); Integer v = m.get(ks[i]); reads.increment(); if (v != null && v < floor) bad.set(name + " stale: " + v + " after " + floor + " was announced"); } })); }
      for (Thread t : ts) t.start(); for (Thread t : ts) t.join();
      if (bad.get() != null) throw new AssertionError(bad.get());
      for (int i = 0; i < ks.length; i++) if (said.get(i) != 0 && m.get(ks[i]) != said.get(i)) throw new AssertionError(name + " last value");
      System.out.println(name + " " + writers + " writers, " + readers + " readers, " + pause + " reads between writes: " + reads.sum() + " reads OK");
   }
   public static void main(String[] a) throws Exception {
      for (int p : new int[]{0, 300, 2000}) for (int w : new int[]{1, 3}) { run("SnapshotChm", new SnapshotChm<>(), w, 3, p); run("SnapshotHashtable", new SnapshotHashtable<>(), w, 3, p); }
   }
}
