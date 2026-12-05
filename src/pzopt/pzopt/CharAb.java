package pzopt;

/**
 * Within-run A/B of the characters-draw keys (gtw-chars, 2026-12-04), alternated by GtAb's groups like pzopt.ZombAb: every
 * name here maps to GtAb bit 42 in GtAb's parse (its timers on) and {@link #on} reads the phase of the group the name is
 * listed in ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}). {@code harness/gtab.py} splits the frames by phase.
 * <ul>
 * <li>{@code charNoop}: read by nobody (an A/A placebo that turns the timers on);
 * <li>{@code devCharDrawSkip}: the "on" half skips the zombies of the moving-objects loop (an oracle: the most a recorder of
 * that loop could take off the game thread; the zombies are not drawn in that half);
 * <li>{@code charRecordParallel}: the "off" half runs the stock loop.
 * </ul>
 */
public final class CharAb {
   private CharAb() {
   }

   private static final String[] NAMES = {"charNoop", "devCharDrawSkip", "charRecordParallel"};
   public static final long NOOP = 1L, SKIP = 1L << 1, RECORD = 1L << 2;

   /** GtAb.parse: a name of this pass shares GtAb bit 42 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 42 : 0L;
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

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
