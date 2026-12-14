package pzopt;

/**
 * Within-run A/B of the unseen-characters keys (mc-entcull, 2026-12-05), alternated by GtAb's groups like pzopt.CharAb: every
 * name here maps to GtAb bit 47 in GtAb's parse (its timers on) and {@link #on} reads the phase of the group the name is
 * listed in ({@code devGtAlternateKeys} / {@code devGtAlternateKeys2}). {@code harness/gtabsec.py} splits the frames by phase.
 * <ul>
 * <li>{@code entCullNoop}: read by nobody (an A/A placebo that turns the timers on);
 * <li>{@code unseenNoDraw}: the "off" half keeps every on-screen zombie in the draw loop's list;
 * <li>{@code unseenNoBones}: the "off" half runs the full bone math of the unseen zombies that keep a model;
 * <li>{@code zombieUnseenMin}: the "off" half leaves the on-screen unseen zombies at stock's tier;
 * <li>{@code zombieCameraCull}: the "off" half draws the zombies a building hides from the camera (pzopt.CamCull).
 * </ul>
 */
public final class EntCullAb {
   private EntCullAb() {
   }

   private static final String[] NAMES = {"entCullNoop", "unseenNoDraw", "unseenNoBones", "zombieUnseenMin", "zombieCameraCull"};
   public static final long NOOP = 1L, NO_DRAW = 1L << 1, NO_BONES = 1L << 2, UNSEEN_MIN = 1L << 3, CAM_CULL = 1L << 4;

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

   /** False in the off half of the alternation group a listed key belongs to. */
   public static boolean on(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }
}
