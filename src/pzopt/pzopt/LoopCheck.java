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

   private static final int[] CALLS = new int[N]; // round 11 visit checks: a plain counter per item, a lost count only moves a sample

   /** Round 11: a visit check of item {@code id} is due (every 64th call while devLoopCheck is on). */
   public static boolean due(int id) {
      return ON && (++CALLS[id] & 63) == 0;
   }

   /** Round 11: one more element in a running hash of a walk's visits (identity and order). */
   public static long mix(long hash, Object o) {
      return hash * 0x9E3779B97F4A7C15L + System.identityHashCode(o) + 1L;
   }

   /** Round 11: the visits of the game's iterator over {@code it}, as {@link #mix} folds them (the count in the low bits is not needed: the order is). */
   public static long iterated(Iterable<?> it) {
      long h = 0L;
      for (Object o : it) {
         h = mix(h, o);
      }
      return h;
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
