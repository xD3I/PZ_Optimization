package pzopt;

/**
 * The dual-evaluation counters of the mc-world pass (2026-12-05): each exact key's dev check computes the stock answer in
 * the same frame and reports here; the totals go to the console ("world check ...") and to {@code pzopt-worldcheck.out}
 * when the harness route ends. Any thread.
 */
public final class WorldCheck {
   private WorldCheck() {
   }

   public static final int PROFILER_OFF = 0, SLEEP = 1, POLL = 2, SECTION = 3, CHANCE = 4, CACHE = 5, SPARE1 = 6, SPARE2 = 7;
   private static final String[] NAMES = {"profilerOffSkip", "sleep", "poll", "section", "chance", "cache", "spare1", "spare2"};
   private static final java.util.concurrent.atomic.LongAdder[] CHECKS = new java.util.concurrent.atomic.LongAdder[NAMES.length];
   private static final java.util.concurrent.atomic.LongAdder[] DIFFS = new java.util.concurrent.atomic.LongAdder[NAMES.length];
   private static final java.util.concurrent.atomic.AtomicInteger LOGGED = new java.util.concurrent.atomic.AtomicInteger();

   static {
      for (int i = 0; i < NAMES.length; i++) {
         CHECKS[i] = new java.util.concurrent.atomic.LongAdder();
         DIFFS[i] = new java.util.concurrent.atomic.LongAdder();
      }
   }

   /** One check of key {@code id}; {@code different} = the new path's answer was not the stock one. */
   public static void count(int id, boolean different) {
      CHECKS[id].increment();
      if (different) {
         DIFFS[id].increment();
      }
   }

   /** As {@link #count}, with a description of the first few differences for the console. */
   public static void count(int id, boolean different, Object what) {
      CHECKS[id].increment();
      if (different) {
         DIFFS[id].increment();
         if (LOGGED.getAndIncrement() < 40) {
            Log.warn("world check " + NAMES[id] + " DIFFERENT: " + what);
         }
      }
   }

   public static long checks(int id) {
      return CHECKS[id].sum();
   }

   public static long diffs(int id) {
      return DIFFS[id].sum();
   }

   /** Harness.writeSummary: the totals since the game started (the checks run from the first frame). */
   public static void write(java.io.File dir) {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < NAMES.length; i++) {
         long c = CHECKS[i].sum();
         if (c != 0L) {
            sb.append("world check ").append(NAMES[i]).append(": checks ").append(c).append(" different ").append(DIFFS[i].sum()).append('\n');
         }
      }
      if (sb.length() == 0) {
         return;
      }
      Log.info(sb.toString().trim().replace("\n", "; "));
      try {
         java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-worldcheck.out").toPath(), sb.toString());
      } catch (java.io.IOException e) {
         Log.warn("world check: " + e);
      }
   }
}
