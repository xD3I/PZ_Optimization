package pzopt;

/**
 * The within-run A/B keys of the fan-out pass (gtw-fanout, 2026-12-04), alternated by GtAb's two groups with their own
 * mask, like {@link ZombAb}: every name here maps to GtAb bit 44 (40 in gtw-fanout) in GtAb's parse (that turns GtAb's timers on), and
 * {@link #on} reads GtAb's phase of the group the key is listed in.
 */
public final class FanoutAb {
   private FanoutAb() {
   }

   private static final String[] NAMES = {"fanoutNoop", "batchInline", "batchMerge", "batchWakeDirect", "fanoutTrim1", "fanoutTrim2", "fanoutTrim3", "batchJoinWake", "waitTimerSlack", "shortWaitYield", "waitWake"};

   public static final long NOOP = 1L; // fanoutNoop: no code reads it (the A/A placebo of this pass)
   public static final long INLINE = 1L << 1; // batchInline
   public static final long MERGE = 1L << 2; // batchMerge
   public static final long WAKE = 1L << 3; // batchWakeDirect
   public static final long TRIM1 = 1L << 4, TRIM2 = 1L << 5, TRIM3 = 1L << 6; // the dispatch / apply trims of task 4
   public static final long JOIN_WAKE = 1L << 7; // batchJoinWake
   public static final long SLACK = 1L << 8; // waitTimerSlack: waitTimerSlackNs (follow-up)
   public static final long YIELD = 1L << 9; // shortWaitYield: shortWait=yield (follow-up reference)
   public static final long WAIT_WAKE = 1L << 10; // waitWake (follow-up)

   /** GtAb.parse: a name of this pass maps to GtAb bit 44 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 44 : 0L;
   }

   private static long own(String name) {
      for (int i = 0; i < NAMES.length; i++) {
         if (NAMES[i].equals(name)) {
            return 1L << i;
         }
      }
      return 0L;
   }

   static long parse(String keys) {
      long m = 0L;
      if (keys == null || keys.isEmpty()) {
         return 0L;
      }
      for (String k : keys.split(",")) {
         m |= own(k.trim());
      }
      return m;
   }

   private static final long MASK1 = Config.DEV_GT_ALTERNATE > 0 ? parse(Config.DEV_GT_ALTERNATE_KEYS) : 0L;
   private static final long MASK2 = Config.DEV_GT_ALTERNATE2 > 0 ? parse(Config.DEV_GT_ALTERNATE_KEYS2) : 0L;

   /** False in the off half of the alternation group a listed key belongs to: the caller takes its old path this frame. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
