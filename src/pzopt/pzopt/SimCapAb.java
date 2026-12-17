package pzopt;

/**
 * The within-run A/B of the simulation-rate cap (game-thread wall pass, gtw-simcap 2026-12-04): {@code simRateHz} in
 * {@code devGtAlternateKeys} (or {@code devGtAlternateKeys2}) maps to GtAb bit 45 (40 in gtw-simcap) the way {@link ZombAb} does (that turns
 * GtAb's timers and pzopt-gtab.out on); the "off" half runs the simulation step every frame, the "on" half under the cap.
 */
public final class SimCapAb {
   private SimCapAb() {
   }

   static final String NAME = "simRateHz";

   /** GtAb.parse: this pass's key maps to GtAb bit 45; 0 for any other name. */
   static long bit(String name) {
      return NAME.equals(name) || INTERP.equals(name) || SLICE.equals(name) ? 1L << 45 : 0L; // both on bit 45 (gtw-integ: own bit; 40 in gtw-simcap)
   }

   static final String INTERP = "simInterp";
   static final String SLICE = "simSlice";
   private static final boolean S1 = Config.DEV_GT_ALTERNATE > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS, SLICE);
   private static final boolean S2 = Config.DEV_GT_ALTERNATE2 > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS2, SLICE);

   /** simSlice in its on half (devGtAlternateKeys=simSlice: the cap's whole step in one frame in the off half). */
   static boolean sliceOn() {
      return (!S1 || !GtAb.offPhase1()) && (!S2 || !GtAb.offPhase2());
   }

   static boolean sliceListed() {
      return S1 || S2;
   }

   private static boolean listedIn(String keys) {
      return listedIn(keys, NAME);
   }

   private static boolean listedIn(String keys, String name) {
      if (keys == null || keys.isEmpty()) {
         return false;
      }
      for (String k : keys.split(",")) {
         if (name.equals(k.trim())) {
            return true;
         }
      }
      return false;
   }

   private static final boolean IN1 = Config.DEV_GT_ALTERNATE > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS);
   private static final boolean IN2 = Config.DEV_GT_ALTERNATE2 > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS2);

   private static final boolean I1 = Config.DEV_GT_ALTERNATE > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS, INTERP);
   private static final boolean I2 = Config.DEV_GT_ALTERNATE2 > 0 && listedIn(Config.DEV_GT_ALTERNATE_KEYS2, INTERP);

   /** simInterp in its on half (devGtAlternateKeys=simInterp: the cap alone in the off half; GtAb bit 45). */
   static boolean interpOn() {
      return (!I1 || !GtAb.offPhase1()) && (!I2 || !GtAb.offPhase2());
   }

   /** Is simInterp alternated in this run. */
   static boolean interpListed() {
      return I1 || I2;
   }

   /** Is the cap alternated in this run (its per-frame log then carries the phase). */
   static boolean listed() {
      return IN1 || IN2;
   }

   /** False in the off half of the alternation group the key is listed in: the frame steps the simulation as stock. */
   static boolean on() {
      return (!IN1 || !GtAb.offPhase1()) && (!IN2 || !GtAb.offPhase2());
   }
}
