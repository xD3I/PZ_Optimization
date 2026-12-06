package pzopt;

/**
 * Within-run A/B of the level-of-detail keys (2026-12-05, mc-lod), alternated by GtAb's groups like pzopt.ZombAb: every name
 * here maps to GtAb bit 47 in GtAb's parse (its timers on) and {@link #on} reads the phase of the group the name is listed in
 * ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}). {@code harness/gtabsec.py} splits the frames by phase.
 * <ul>
 * <li>{@code lodNoop}: no code reads it (the A/A placebo);
 * <li>{@code lodImpostors}: the "off" half captures as configured but draws no impostor (the holes stay black);
 * <li>{@code lodBeyond}: the "off" half draws no impostor outside the chunk grid;
 * <li>{@code lodMerge}: the "off" half draws every impostor as its own quad (no merged tiles).
 * </ul>
 */
public final class LodAb {
   private LodAb() {
   }

   private static final String[] NAMES = {"lodNoop", "lodImpostors", "lodBeyond", "lodMerge"};
   public static final long NOOP = 1L, IMPOSTORS = 1L << 1, BEYOND = 1L << 2, MERGE = 1L << 3;

   /** GtAb.parse: a name of this pass takes GtAb bit 47 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 47 : 0L;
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

   /** Is {@code bit} listed in either alternation group (the key is then forced on for the run and follows {@link #on}). */
   public static boolean listed(long bit) {
      return ((MASK1 | MASK2) & bit) != 0L;
   }

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
