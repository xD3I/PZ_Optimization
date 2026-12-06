package pzopt;

/**
 * Within-run A/B of the Lithium entity-side pass (mc-entity, 2026-12-05), on GtAb's alternation like ZombAb / LadderAb: a
 * name here in {@code devGtAlternateKeys} (or {@code devGtAlternateKeys2}) maps to GtAb bit 47 (its timers on) and
 * {@link #on} reads that group's phase. Each name is the Config key it alternates; "entNoop" is read by no code (the A/A
 * placebo of this pass, which also turns pzopt.EntTiming's columns on).
 */
public final class EntityAb {
   private EntityAb() {
   }

   private static final String[] NAMES = {"entNoop", "actionEvalChange", "neighbourGrid", "lineClearFast", "squareAccessFast", "entityMathFast", "charChangeTrack", "clientOnlySkip", "boneMathFast", "boneMathSimd", "entX1", "entX2", "entX3", "entX4"};
   public static final long NOOP = 1L, EVAL_CHANGE = 1L << 1, NEIGHBOUR = 1L << 2, LINE_CLEAR = 1L << 3, SQUARE = 1L << 4, MATH = 1L << 5, CHANGE_TRACK = 1L << 6, CLIENT_ONLY = 1L << 7, BONE_FAST = 1L << 8, BONE_SIMD = 1L << 9, X1 = 1L << 10, X2 = 1L << 11, X3 = 1L << 12, X4 = 1L << 13;

   /** GtAb.parse: a name of this pass maps to GtAb bit 47; 0 for any other name. */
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
   /** No key of this pass alternates: {@link #on} is constantly true and callers can skip the phase read. */
   public static final boolean IDLE = (MASK1 | MASK2) == 0L;

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return IDLE || ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
