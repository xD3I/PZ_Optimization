package pzopt;

// test.sh: alone (the inline decision is an estimate from measured times)
import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * batchInline + devBatchStats (gtw-fanout): a batch under the task threshold or the cost estimate runs on the calling
 * thread alone in index order; an expensive one still fans out; every index runs once either way; failures surface; the
 * instrument names the call site and writes its table.
 */
public class FrameBatchInlineTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.batchInline", "true");
      System.setProperty("pzopt.batchInlineTasks", "4");
      System.setProperty("pzopt.batchInlineUs", "20");
      System.setProperty("pzopt.devBatchStats", "true");
      Thread me = Thread.currentThread();

      // 1. at most batchInlineTasks tasks: inline, in index order, on this thread
      java.util.List<Integer> order = new java.util.ArrayList<>();
      java.util.Set<Thread> threads = java.util.concurrent.ConcurrentHashMap.newKeySet();
      Throwable t = FrameBatch.run(4, i -> {
         order.add(i); // unsynchronized on purpose: only this thread may run them
         threads.add(Thread.currentThread());
      });
      Check.check(t == null, "no failure");
      Check.check(order.equals(java.util.List.of(0, 1, 2, 3)), "inline batch ran in index order: " + order);
      Check.check(threads.size() == 1 && threads.contains(me), "inline batch ran on the calling thread only: " + threads);
      Check.check(FrameBatch.inlined == 1, "counted as inlined: " + FrameBatch.inlined);

      // 2. an expensive site fans out, and keeps fanning out (its estimate is far over 20 us)
      for (int round = 0; round < 3; round++) {
         int n = 64;
         AtomicIntegerArray hits = new AtomicIntegerArray(n);
         java.util.Set<Thread> ts = java.util.concurrent.ConcurrentHashMap.newKeySet();
         t = FrameBatch.run(n, i -> {
            hits.incrementAndGet(i);
            ts.add(Thread.currentThread());
            Thread.sleep(1);
         });
         Check.check(t == null, "no failure (expensive)");
         for (int i = 0; i < n; i++) {
            Check.check(hits.get(i) == 1, "expensive index " + i + " ran once");
         }
         Check.check(ts.size() > 1, "the expensive batch fanned out in round " + round + ": " + ts.size() + " threads");
      }
      Check.check(FrameBatch.inlined == 1, "no expensive batch ran inline: " + FrameBatch.inlined);

      // 3. a cheap site with 32 tasks: the first batch has no estimate (fans out), later ones run inline by the estimate
      // until the code is warm the estimate stays high: up to 20 times 400 batches (the flip needs more than the desktop)
      int rounds = 400, sum = 0, tries = 0;
      long went = 0;
      while (went < rounds / 2 && tries++ < 20) {
         long before = FrameBatch.inlined;
         for (int round = 0; round < rounds; round++) {
            int n = 32;
            AtomicIntegerArray hits = new AtomicIntegerArray(n);
            t = FrameBatch.run(n, i -> hits.incrementAndGet(i));
            Check.check(t == null, "no failure (cheap)");
            for (int i = 0; i < n; i++) {
               Check.check(hits.get(i) == 1, "cheap index " + i + " ran once in round " + round);
               sum += hits.get(i);
            }
         }
         went = FrameBatch.inlined - before;
      }
      Check.check(sum == 32 * rounds * tries, "every cheap task ran");
      Check.check(went >= rounds / 2, "the cheap site went inline by its estimate: " + went + " of " + rounds + " in try " + tries);

      // 4. a failure inside an inline batch is returned and every other index still runs
      AtomicIntegerArray hits = new AtomicIntegerArray(3);
      t = FrameBatch.run(3, i -> {
         hits.incrementAndGet(i);
         if (i == 1) {
            throw new IllegalStateException("task 1");
         }
      });
      Check.check(t instanceof IllegalStateException, "the inline task's exception is returned: " + t);
      Check.check(hits.get(0) == 1 && hits.get(1) == 1 && hits.get(2) == 1, "the other inline tasks ran");

      // 5. an asynchronous batch of a caller outside the plain fork-join owners is never deferred
      AtomicIntegerArray ah = new AtomicIntegerArray(2);
      boolean[] done = new boolean[1];
      FrameBatch.runAsync(2, i -> ah.incrementAndGet(i), f -> done[0] = f == null);
      FrameBatch.join();
      Check.check(done[0] && ah.get(0) == 1 && ah.get(1) == 1, "async batch completed");
      Check.check(FrameBatch.asyncDeferred == 0, "not deferred (owner not listed)");

      // 6. the instrument's table names this test as the site owner
      BatchStats.routeStart();
      BatchStats.frame();
      FrameBatch.run(2, i -> {
      });
      FrameBatch.run(40, i -> Thread.sleep(1));
      java.io.File dir = java.nio.file.Files.createTempDirectory("batchstats").toFile();
      BatchStats.write(dir);
      String out = java.nio.file.Files.readString(new java.io.File(dir, "pzopt-batches.out").toPath());
      Check.check(out.contains("FrameBatchInlineTest.main:"), "the site is named after its caller:\n" + out);
      Check.check(out.contains("total:"), "the table has its total line");
      System.out.println("FrameBatchInlineTest ok");
   }
}
