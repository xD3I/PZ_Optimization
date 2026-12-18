package pzopt;

import java.util.concurrent.atomic.AtomicLongArray;

/**
 * devLoopCheck: the items of {@link LoopAb} that keep state compute the old answer too and report here whether both agree.
 * Counts per item, a console line every 10 s while checks arrive, the first differences of each item in words.
 */
public final class LoopCheck {
   private LoopCheck() {
   }

   public static final boolean ON = Config.DEV_LOOP_CHECK;
   private static final int N = LoopAb.count();
   private static final AtomicLongArray CHECKS = new AtomicLongArray(N), DIFFS = new AtomicLongArray(N);
   private static volatile long nextLog;

   /** One comparison of item {@code id}: {@code same} = both answers agree. */
   public static void count(int id, boolean same) {
      long n = CHECKS.incrementAndGet(id);
      if (!same) {
         DIFFS.incrementAndGet(id);
      }
      if ((n & 1023L) == 0L) {
         tick();
      }
   }

   /** One comparison; {@code what} describes a difference (asked only for the first few of an item). */
   public static void count(int id, boolean same, java.util.function.Supplier<String> what) {
      if (!same && DIFFS.get(id) < 8L) {
         Log.warn("loop check: " + LoopAb.name(id) + " differs: " + what.get());
      }
      count(id, same);
   }

   private static final AtomicLongArray LARGEST = new AtomicLongArray(N); // double bits, for items that are close and not equal

   /** One comparison of an item that is only close: the largest difference is kept, {@code most} is what counts as the same. */
   public static void close(int id, double difference, double most) {
      long seen;
      while (difference > Double.longBitsToDouble(seen = LARGEST.get(id)) && !LARGEST.compareAndSet(id, seen, Double.doubleToRawLongBits(difference))) {
         Thread.onSpinWait();
      }
      count(id, difference <= most);
   }

   static double largest(int id) {
      return Double.longBitsToDouble(LARGEST.get(id));
   }

   private static void tick() {
      long now = System.currentTimeMillis();
      if (now >= nextLog) {
         nextLog = now + 10000L;
         Log.info("loop check:" + describe());
      }
   }

   static long diffs(int id) {
      return DIFFS.get(id);
   }

   static long checks(int id) {
      return CHECKS.get(id);
   }

   static String describe() {
      if (!ON) {
         return "";
      }
      StringBuilder b = new StringBuilder();
      for (int i = 0; i < N; i++) {
         if (CHECKS.get(i) != 0L) {
            b.append(' ').append(LoopAb.name(i)).append(": ").append(CHECKS.get(i)).append(" checked, ").append(DIFFS.get(i)).append(" different");
            if (LARGEST.get(i) != 0L) {
               b.append(String.format(java.util.Locale.ROOT, ", largest %.6f", largest(i)));
            }
            b.append(';');
         }
      }
      return b.toString();
   }
}
