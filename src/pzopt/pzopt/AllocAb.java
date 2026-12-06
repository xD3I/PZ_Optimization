package pzopt;

/**
 * The allocation keys of the mc-alloc pass (2026-12-05, Lithium's allocation patches applied to the game): one switch per
 * group of sites, each exact by construction, each readable per frame so that {@code devGtAlternate} can alternate it
 * inside one run ({@code devGtAlternateKeys=allocOwn,...}; the names share GtAb bit 47, as the other passes' helpers
 * share theirs). Not listed in an alternation, a switch is its Config key and folds to a constant.
 */
public final class AllocAb {
   private AllocAb() {
   }

   private static final String[] NAMES = {"allocNoop", "allocStreams", "allocBoxing", "allocStrings", "allocScratch", "allocOwn", "allocItemWeight"};
   private static final long STREAMS = 1L << 1, BOXING = 1L << 2, STRINGS = 1L << 3, SCRATCH = 1L << 4, OWN = 1L << 5, ITEM_WEIGHT = 1L << 6;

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
   private static final boolean ANY = (MASK1 | MASK2) != 0L;

   private static boolean phase(long bit) {
      return ((MASK1 & bit) == 0L || !GtAb.offPhase1()) && ((MASK2 & bit) == 0L || !GtAb.offPhase2());
   }

   private static final boolean K_STREAMS = Config.ALLOC_STREAMS, K_BOXING = Config.ALLOC_BOXING, K_STRINGS = Config.ALLOC_STRINGS,
      K_SCRATCH = Config.ALLOC_SCRATCH, K_OWN = Config.ALLOC_OWN, K_ITEM_WEIGHT = Config.ALLOC_ITEM_WEIGHT;

   /** allocStreams: loops instead of streams, capturing lambdas and iterators. */
   public static boolean streams() {
      return K_STREAMS && (!ANY || phase(STREAMS));
   }

   /** allocBoxing: no boxed numbers, primitive lookups. */
   public static boolean boxing() {
      return K_BOXING && (!ANY || phase(BOXING));
   }

   /** allocStrings: no strings built per call for a lookup or a log line nobody reads. */
   public static boolean strings() {
      return K_STRINGS && (!ANY || phase(STRINGS));
   }

   /** allocScratch: per-owner or per-thread scratch objects and pre-sized buffers instead of a new object per call. */
   public static boolean scratch() {
      return K_SCRATCH && (!ANY || phase(SCRATCH));
   }

   /** allocOwn: the pzopt package's own per-frame allocation. */
   public static boolean own() {
      return K_OWN && (!ANY || phase(OWN));
   }

   /** allocItemWeight: a composed food's extra-ingredient weights from a per-type cache instead of an item created per ingredient per call. */
   public static boolean itemWeight() {
      return K_ITEM_WEIGHT && (!ANY || phase(ITEM_WEIGHT));
   }
}
