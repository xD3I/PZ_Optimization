package pzopt;

/**
 * The within-run A/B keys of the serial-islands pass (gtw-islands, 2026-12-04), alternated by GtAb's two groups with their own
 * mask, as {@link ZombAb} does: every name here maps to GtAb bit 41 in GtAb's parse (that turns GtAb's timers on; bits 40-47
 * are shared between passes, since only the listed keys alternate), and {@link #on} reads GtAb's phase of the group the key
 * is listed in ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}).
 */
public final class IslandsAb {
   private IslandsAb() {
   }

   private static final String[] NAMES = {"islandsNoop", "animalLosSnapshotExact"};

   public static final long NOOP = 1L; // islandsNoop: no code reads it (an A/A placebo of this pass)
   public static final long SNAPSHOT_EXACT = 1L << 1; // animalLosSnapshotExact

   /** GtAb.parse: a name of this pass shares GtAb bit 41 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 41 : 0L;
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

   /** False in the off half of the alternation group a listed key belongs to: the caller takes its old path this frame. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
