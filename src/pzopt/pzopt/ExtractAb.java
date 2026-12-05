package pzopt;

/**
 * The within-run A/B keys of the frame-packet pass (gtw-extract, 2026-12-04), on GtAb bit 43 (bit 40 in gtw-extract; gtw-integ gave each new helper its own bit), like {@link ZombAb}: every name
 * here maps to GtAb bit 43 in GtAb's parse (timers on), and {@link #on} reads GtAb's phase of the group the key is listed in.
 *
 * <ul>
 * <li>{@code extractNoop}: read by nobody (an A/A placebo).</li>
 * <li>{@code extractSkipTranslucent}: the oracle. The "on" half skips the per-frame translucent tile pass (stock path) entirely,
 * as if a frame packet had moved it off the game thread at no cost: the upper bound of what that overlap could free. Dev
 * only; those frames draw no translucent tiles.</li>
 * </ul>
 */
public final class ExtractAb {
   private ExtractAb() {
   }

   private static final String[] NAMES = {"extractNoop", "extractSkipTranslucent"};

   public static final long NOOP = 1L;
   public static final long SKIP_TRANSLUCENT = 1L << 1;

   /** GtAb.parse: a name of this pass maps to GtAb bit 43 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 43 : 0L;
   }

   private static long own(String name) {
      for (int i = 0; i < NAMES.length; i++) {
         if (NAMES[i].equals(name)) {
            return 1L << i;
         }
      }
      return 0L;
   }

   private static long parse(String keys) {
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
   public static final boolean ANY = (MASK1 | MASK2) != 0L;

   /** Whether {@code bit} is listed in either alternation group. */
   public static boolean listed(long bit) {
      return ((MASK1 | MASK2) & bit) != 0L;
   }

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }

   /** The oracle: skip this frame's translucent tile pass (listed and in its "on" half). */
   public static boolean skipTranslucent() {
      return ANY && listed(SKIP_TRANSLUCENT) && on(SKIP_TRANSLUCENT);
   }
}
