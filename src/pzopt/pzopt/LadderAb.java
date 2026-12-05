package pzopt;

/**
 * Within-run A/B of the zombie fidelity pass (gtw-ladder, 2026-12-04), on GtAb's alternation like ZombAb: a name here in
 * {@code devGtAlternateKeys} (or {@code devGtAlternateKeys2}) maps to GtAb bit 46 (40 in gtw-ladder) (its timers on) and {@link #on} reads that
 * group's phase. "zombieLadder" alternates the ladder's tier drops (not its model cap: the controller and ZombieLod keep
 * running), "zombieRateFloor" the rate floor, "zombieOffscreenMin" the off-screen rung, "zombieTierLatch" the latch on stock's
 * own tier changes, "zombieTiers" stock's own update tiers (the off half classifies every object at the full tier, as with
 * the game's tieredZombieUpdates off).
 */
public final class LadderAb {
   private LadderAb() {
   }

   private static final String[] NAMES = {"zombieLadder", "zombieRateFloor", "zombieTiers", "zombieOffscreenMin", "zombieTierLatch", "zombieForceTier", "zombieSeparateScale", "zombieGroupTick"};
   public static final long LADDER = 1L, FLOOR = 1L << 1, TIERS = 1L << 2, OFFSCREEN = 1L << 3, LATCH = 1L << 4, FORCE = 1L << 5, SEPARATE = 1L << 6, GROUP = 1L << 7;

   /** GtAb.parse: a name of this pass maps to GtAb bit 46; 0 for any other name. */
   static long bit(String name) {
      return own(name) != 0L ? 1L << 46 : 0L;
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
