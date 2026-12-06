package pzopt;

/**
 * Within-run A/B of the mc-visible keys (2026-12-05, "only what can be seen is animated, walked and drawn"), alternated by
 * GtAb's two groups like {@link CharAb}: every name here maps to GtAb bit 47 in GtAb's parse (its timers on) and
 * {@link #on} reads the phase of the group the name is listed in ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}).
 * <ul>
 * <li>{@code visNoop}: read by nobody (an A/A placebo that turns the timers on);
 * <li>{@code visSquareCull}, {@code visSplashCull}, {@code visSplashIdle}, {@code visItemMinPx}, {@code visTreeCull},
 * {@code visSplashBatch}: the
 * "off" half runs the stock path (the key itself must be set, the alternation only switches it off);
 * <li>{@code visAll}: every key above at once.
 * </ul>
 */
public final class VisAb {
   private VisAb() {
   }

   private static final String[] NAMES = {"visNoop", "visSquareCull", "visSplashCull", "visSplashIdle", "visItemMinPx", "visTreeCull", "visSplashBatch"};
   public static final long NOOP = 1L, SQUARE = 1L << 1, SPLASH = 1L << 2, SPLASH_IDLE = 1L << 3, ITEM_PX = 1L << 4, TREE = 1L << 5, SPLASH_BATCH = 1L << 6;
   private static final long ALL = SQUARE | SPLASH | SPLASH_IDLE | ITEM_PX | TREE | SPLASH_BATCH;

   /** GtAb.parse: a name of this pass shares GtAb bit 47 (timers on); 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 47 : 0L;
   }

   private static long own(String name) {
      if ("visAll".equals(name)) {
         return ALL;
      }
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

   /** One of this pass's names alternates in group 1 (VisCensus then books its timers by that group's phase). */
   static final boolean LISTED1 = MASK1 != 0L;

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }

   /** 1 while group 1 is in its "on" half (or nothing of this pass alternates there), 0 in its "off" half. */
   static int phase1() {
      return LISTED1 && GtAb.offPhase1() ? 0 : 1;
   }
}
