package pzopt;

/**
 * How many random rounds a test runs: all of them with {@code scripts/test.sh --full} (every release), else a part. The seeds
 * are the same, so the quick run is the beginning of the full one and a failure there shows in both.
 */
public final class Rounds {
   public static final boolean FULL = Boolean.getBoolean("pzopt.testFull");

   private Rounds() {
   }

   public static int of(int full, int quick) {
      return FULL ? full : Math.min(full, quick);
   }
}
