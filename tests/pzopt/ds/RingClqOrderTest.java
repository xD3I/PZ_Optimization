package pzopt.ds;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bursts larger than RingClq's ring while consumers find it empty, on more threads than cores so that they lose their core in the middle of
 * a poll: what one producer offered comes out in its order. Argument: seconds (default 4).
 */
public class RingClqOrderTest {
   public static void main(String[] args) throws Exception {
      long end = System.nanoTime() + (args.length > 0 ? Integer.parseInt(args[0]) : 4) * 1_000_000_000L;
      int groups = Math.max(4, Runtime.getRuntime().availableProcessors() / 2);
      AtomicLong taken = new AtomicLong(), wrong = new AtomicLong();
      Thread[] all = new Thread[groups * 4];
      for (int g = 0; g < groups; g++) {
         RingClq<int[]> q = new RingClq<>();
         AtomicLong left = new AtomicLong();
         AtomicBoolean done = new AtomicBoolean();
         int consumers = 1 + g % 3;
         for (int k = 0; k < 4; k++) {
            boolean producer = k == 0;
            if (!producer && k > consumers) {
               continue;
            }
            all[g * 4 + k] = new Thread(producer ? () -> {
               for (int i = 0; System.nanoTime() < end; ) {
                  left.addAndGet(700);
                  for (int b = 0; b < 700; b++) {
                     q.offer(new int[]{i++});
                  }
                  while (left.get() > 0 && System.nanoTime() < end) {
                     Thread.onSpinWait();
                  }
               }
               done.set(true);
            } : () -> {
               int last = -1;
               long n = 0;
               while (true) {
                  boolean stop = done.get();
                  int[] v = q.poll();
                  if (v == null) {
                     if (stop) {
                        break;
                     }
                     continue;
                  }
                  left.decrementAndGet();
                  n++;
                  if (v[0] <= last) {
                     wrong.incrementAndGet();
                  }
                  last = v[0];
               }
               taken.addAndGet(n);
            });
         }
      }
      Arrays.stream(all).filter(t -> t != null).forEach(Thread::start);
      for (Thread t : all) {
         if (t != null) {
            t.join();
         }
      }
      System.out.println("RingClqOrderTest: " + taken + " elements, " + wrong + " out of order");
      if (wrong.get() != 0 || taken.get() == 0) {
         throw new AssertionError("out of order: " + wrong);
      }
   }
}
