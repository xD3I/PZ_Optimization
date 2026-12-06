package pzopt;

/**
 * The within-run A/B keys of the C2ME pass (mc-c2me, 2026-12-05), alternated by GtAb's two groups with their own mask, as
 * {@link IslandsAb} does: every name here maps to GtAb bit 47 in GtAb's parse (that turns GtAb's timers on; bits 40-47 are
 * shared between passes, since only the listed keys alternate), and {@link #on} reads GtAb's phase of the group the key is
 * listed in ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}). A key that is not listed reads as on: its Config
 * value alone decides.
 */
public final class C2meAb {
   private C2meAb() {
   }

   private static final String[] NAMES = {"c2meNoop", "handoffBudgetPct", "handoffMidSplit", "bakeAhead", "handoffChunkRand", "animalCellAhead", "handoffNearestFirst",
      "lootAhead", "lightingRelitFarBudget", "unloadSpread", "handoffPreSplit"};

   public static final long NOOP = 1L; // c2meNoop: no code reads it (the A/A placebo of this pass)
   public static final long BUDGET_PCT = 1L << 1; // handoffBudgetPct
   public static final long MID_SPLIT = 1L << 2; // handoffMidSplit
   public static final long BAKE_AHEAD = 1L << 3; // bakeAheadMs
   public static final long CHUNK_RAND = 1L << 4; // handoffChunkRand
   public static final long ANIMAL_AHEAD = 1L << 5; // animalCellAhead
   public static final long NEAREST_FIRST = 1L << 6; // luaLoadNearestFirst (the existing key, alternated under this name)
   public static final long LOOT_AHEAD = 1L << 7; // reserved
   public static final long LIGHT_COALESCE = 1L << 8; // lightingRelitFarBudget
   public static final long UNLOAD_SPREAD = 1L << 9; // reserved
   public static final long PRE_SPLIT = 1L << 10; // handoffPreSplit

   /** GtAb.parse: a name of this pass shares GtAb bit 47 (timers on); 0 for any other name. */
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

   /** False in the off half of the alternation group a listed key belongs to: the caller takes its old path this frame. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
