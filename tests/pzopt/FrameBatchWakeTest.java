package pzopt;

import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * batchWakeDirect (gtw-fanout): with the tree wake every index of every batch still runs exactly once, large batches still
 * reach the workers, small ones wake only what they can use, asynchronous batches, streams and the background lane complete.
 */
public class FrameBatchWakeTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.batchWakeDirect", "true");
      System.setProperty("pzopt.batchJoinWake", "true");
      Check.check(FrameBatch.WAKE_DIRECT && FrameBatch.JOIN_WAKE, "the keys are on");
      java.util.Random rnd = new java.util.Random(7);
      for (int round = 0; round < 400; round++) {
         int n = 1 + rnd.nextInt(round % 10 == 0 ? 2000 : 24);
         AtomicIntegerArray hits = new AtomicIntegerArray(n);
         Throwable t = FrameBatch.run(n, i -> hits.incrementAndGet(i));
         Check.check(t == null, "no failure");
         for (int i = 0; i < n; i++) {
            Check.check(hits.get(i) == 1, "round " + round + " index " + i + " ran " + hits.get(i));
         }
         if ((round & 3) == 0) {
            Thread.sleep(1); // let the workers park between some batches
         }
      }
      // a large slow batch fans out to several workers (the tree reaches past the first two)
      java.util.Set<String> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
      Thread.sleep(5);
      FrameBatch.run(200, i -> {
         threads.add(Thread.currentThread().getName());
         Thread.sleep(1);
      });
      Check.check(threads.size() >= Math.min(4, FrameBatch.THREADS + 1), "the tree woke several workers: " + threads);
      // asynchronous batch and join
      AtomicIntegerArray ah = new AtomicIntegerArray(50);
      boolean[] done = new boolean[1];
      FrameBatch.runAsync(50, i -> ah.incrementAndGet(i), f -> done[0] = f == null);
      Thread.sleep(2);
      FrameBatch.join();
      Check.check(done[0], "async completion ran");
      for (int i = 0; i < 50; i++) {
         Check.check(ah.get(i) == 1, "async index " + i);
      }
      // a stream published in steps
      AtomicIntegerArray sh = new AtomicIntegerArray(300);
      Object token = FrameBatch.runStream(i -> sh.incrementAndGet(i), f -> {
      });
      for (int c = 30; c <= 300; c += 30) {
         FrameBatch.publish(token, c);
      }
      FrameBatch.seal(token, 300);
      FrameBatch.join();
      for (int i = 0; i < 300; i++) {
         Check.check(sh.get(i) == 1, "stream index " + i);
      }
      // the background lane still reaches parked workers
      Thread.sleep(5);
      AtomicIntegerArray bh = new AtomicIntegerArray(40);
      java.util.Set<String> bgThreads = java.util.concurrent.ConcurrentHashMap.newKeySet();
      FrameBatch.runBackground(40, i -> {
         bh.incrementAndGet(i);
         bgThreads.add(Thread.currentThread().getName());
      }, f -> {
      });
      Thread.sleep(20);
      FrameBatch.joinBackground();
      for (int i = 0; i < 40; i++) {
         Check.check(bh.get(i) == 1, "background index " + i);
      }
      Check.check(bgThreads.stream().anyMatch(s -> s.startsWith("pzopt-frame-")), "a worker ran background tasks: " + bgThreads);
      Check.check(FrameBatch.wakeDirectBatches > 0, "batches went through the direct wake");
      // batchJoinWake: a join that outlives its spin is woken by the last task (a worker's long task keeps the join waiting).
      // Deterministic (gtw-integ, 2026-12-04; it was a 0.3 ms sleep on index 15, which failed ~1 in 20 runs when the caller
      // itself took index 15 in all 50 rounds): the caller's own tasks wait (bounded) until a worker has started the round's
      // slow task, and that task holds (bounded) until the join has armed; so every round's join is reached while a worker
      // is busy, and a join that never arms shows up as the bound running out, not as luck.
      for (int round = 0; round < 50; round++) {
         final int n = 16;
         AtomicIntegerArray jh = new AtomicIntegerArray(n);
         java.util.concurrent.atomic.AtomicBoolean slowTaken = new java.util.concurrent.atomic.AtomicBoolean();
         java.util.concurrent.CountDownLatch slowStarted = new java.util.concurrent.CountDownLatch(1);
         boolean[] armedInTime = new boolean[1];
         final long armedBefore = FrameBatch.joinWakeArmed;
         Throwable t = FrameBatch.run(n, i -> {
            jh.incrementAndGet(i);
            boolean worker = Thread.currentThread().getName().startsWith("pzopt-frame-");
            if (worker && slowTaken.compareAndSet(false, true)) {
               slowStarted.countDown();
               long deadline = System.nanoTime() + 2_000_000_000L;
               while (FrameBatch.joinWakeArmed == armedBefore && System.nanoTime() < deadline) {
                  Thread.sleep(0, 50_000);
               }
               armedInTime[0] = FrameBatch.joinWakeArmed > armedBefore;
            } else if (!worker) {
               slowStarted.await(2, java.util.concurrent.TimeUnit.SECONDS);
            }
         });
         Check.check(t == null, "no failure (join wake)");
         for (int i = 0; i < n; i++) {
            Check.check(jh.get(i) == 1, "join-wake index " + i);
         }
         Check.check(slowTaken.get(), "round " + round + ": a worker took a task within 2 s");
         Check.check(armedInTime[0], "round " + round + ": the join armed the wake while a worker held its task (2 s bound)");
      }
      Check.check(FrameBatch.joinWakeArmed >= 50, "every join armed the wake: " + FrameBatch.joinWakeArmed);
      System.out.println("FrameBatchWakeTest ok");
   }
}
