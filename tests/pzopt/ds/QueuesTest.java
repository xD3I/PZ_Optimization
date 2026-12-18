package pzopt.ds;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** RingQueue against ArrayDeque; MpscQueue: one thread against ArrayDeque, then four producers (nothing lost, FIFO per producer). */
public class QueuesTest {
   static void eq(Object a, Object b, String w) { if (!Objects.equals(a, b)) throw new AssertionError(w + ": " + a + " != " + b); }

   public static void main(String[] args) throws Exception {
      Random r = new Random(7);
      RingQueue<Integer> q = new RingQueue<>(2); MpscQueue<Integer> m = new MpscQueue<>(8); ArrayDeque<Integer> d = new ArrayDeque<>(), e = new ArrayDeque<>();
      for (int i = 0; i < 2_000_000; i++) {
         boolean up = (i / 5000 & 1) == 0;
         if (r.nextInt(10) < (up ? 6 : 4)) { q.offer(i); d.add(i); m.offer(i); e.add(i); } else { eq(q.poll(), d.poll(), "ring " + i); eq(m.poll(), e.poll(), "mpsc " + i); }
         eq(q.size(), d.size(), "size"); eq(q.peek(), d.peek(), "peek");
         if (i % 5000 == 0) { int j = 0; for (Integer x : d) eq(q.get(j++), x, "get"); }
         if (i % 700000 == 699999) { q.clear(); d.clear(); }
      }
      for (int round = 0; round < 20; round++) {
         int P = 4, N = 50000; MpscQueue<int[]> s = new MpscQueue<>(round % 2 == 0 ? 8 : 1024); Thread[] ts = new Thread[P]; AtomicInteger done = new AtomicInteger();
         for (int p = 0; p < P; p++) { int id = p; (ts[p] = new Thread(() -> { for (int i = 0; i < N; i++) s.offer(new int[]{id, i}); done.incrementAndGet(); })).start(); }
         int[] next = new int[P]; int got = 0; long end = System.nanoTime() + 60_000_000_000L;
         while (got < P * N) { int[] v = s.poll(); if (v == null) { if (System.nanoTime() > end) throw new AssertionError("lost elements: " + got + " of " + P * N); Thread.onSpinWait(); continue; } if (v[1] != next[v[0]]++) throw new AssertionError("order of producer " + v[0]); got++; }
         if (s.poll() != null) throw new AssertionError("extra element");
         for (Thread t : ts) t.join();
      }
      System.out.println("QueuesTest: OK");
   }
}
