package pzopt;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/** LuaCollide.seen from several threads at once: every pair is new exactly once a frame, and it ends (before 2026-12-27 it could go round for ever). */
public final class LuaCollideTest {
   public static void main(String[] args) throws Exception {
      int threads = 8, pairs = 6000, frames = 60;
      Object[] a = new Object[pairs], b = new Object[pairs];
      for (int i = 0; i < pairs; i++) {
         a[i] = new Object();
         b[i] = new Object();
      }
      long end = System.nanoTime() + 60_000_000_000L;
      for (int f = 1; f <= frames; f++) {
         LuaZombie.frameNo = 1000 + f;
         int n = f % 2 == 0 ? pairs : pairs / 10;
         AtomicInteger fresh = new AtomicInteger();
         CountDownLatch go = new CountDownLatch(1);
         Thread[] t = new Thread[threads];
         for (int k = 0; k < threads; k++) {
            int from = k * n / threads;
            t[k] = new Thread(() -> {
               try {
                  go.await();
               } catch (InterruptedException e) {
                  return;
               }
               for (int r = 0; r < n; r++) {   // every thread reports every pair, each from another start
                  int i = (from + r) % n;
                  if (!LuaCollide.seen(a[i], b[i])) fresh.incrementAndGet();
                  if (!LuaCollide.seen(b[i], a[i])) fresh.incrementAndGet();
               }
            });
            t[k].setDaemon(true);
            t[k].start();
         }
         go.countDown();
         for (Thread x : t) {
            x.join(Math.max(1, (end - System.nanoTime()) / 1_000_000L));
            if (x.isAlive()) throw new AssertionError("frame " + f + ": a thread hangs in " + x.getStackTrace()[0]);
         }
         if (fresh.get() != 2 * n) throw new AssertionError("frame " + f + ": " + fresh.get() + " new pairs instead of " + 2 * n);
      }
      System.out.println("LuaCollideTest: ok, " + frames + " frames, " + threads + " threads");
      System.exit(0);
   }
}
