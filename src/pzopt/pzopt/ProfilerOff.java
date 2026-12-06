package pzopt;

/**
 * profilerOffSkip (mc-world, 2026-12-05; Lithium's "profiler lookups skipped when off"): the game's performance probes
 * ({@code AbstractPerformanceProfileProbe}, 66 call sites, among them every zombie's update and postupdate) return at once
 * from start() and end() while no thread has ever run the game's profiler. Exact: until some thread's profiler runs, the
 * stock start() can only store false into a field that is false and the stock end() can only return.
 */
public final class ProfilerOff {
   private ProfilerOff() {
   }

   public static final boolean CHECK = Config.DEV_PROFILER_OFF_CHECK;

   /** Any thread: the probe's start / end may return at once. */
   public static boolean skip() {
      return Config.PROFILER_OFF_SKIP && zombie.GameProfiler.pzoptNeverRan() && Overrides.enabled() && WorldAb.on(WorldAb.PROFILER_OFF_SKIP);
   }

   /** devProfilerOffCheck: one skipped start / end; {@code stockActs} = the stock code would have done something there. */
   public static void checked(boolean stockActs) {
      WorldCheck.count(WorldCheck.PROFILER_OFF, stockActs);
   }
}
