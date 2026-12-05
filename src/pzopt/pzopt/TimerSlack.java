package pzopt;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * waitTimerSlackNs (gtw-fanout follow-up, 2026-12-04): the timer slack of the threads that take {@link ShortWait} slices.
 *
 * <p>Linux lets the kernel fire a timed sleep up to the thread's timer slack late, to batch wake-ups (50 us by default for
 * a normal thread), so a 20 us {@code parkNanos} sleeps ~60-80 us. {@code prctl(PR_SET_TIMERSLACK, n)} sets the calling
 * thread's slack; each waiting thread sets its own on its first slice (and back to the value it had in the off half of
 * an in-run A/B). It changes only when a sleeping thread wakes, never what it computes. 0 (default) = untouched.
 * Windows has no per-thread slack (a short park there is the 1 ms timer: ShortWait yields instead); macOS coalesces
 * timers by the thread's latency QoS tier ({@code THREAD_LATENCY_QOS_POLICY}), not touched here. Both are no-ops.
 */
final class TimerSlack {
   private TimerSlack() {
   }

   static final int SLACK_NS = Config.WAIT_TIMER_SLACK_NS;
   private static final int PR_SET_TIMERSLACK = 29, PR_GET_TIMERSLACK = 30;
   private static final MethodHandle PRCTL = init();
   private static final ThreadLocal<long[]> STATE = ThreadLocal.withInitial(() -> new long[] {-1L, 0L}); // {applied (0/1, -1 unknown), the thread's own slack}
   static long changes;

   private static MethodHandle init() {
      if (SLACK_NS <= 0 || !System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux")) {
         return null;
      }
      try {
         Linker l = Linker.nativeLinker();
         return l.downcallHandle(l.defaultLookup().find("prctl").orElseThrow(),
               FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
               Linker.Option.firstVariadicArg(1));
      } catch (Throwable t) {
         Log.warn("waitTimerSlackNs: no native prctl (" + t + "); off");
         return null;
      }
   }

   /** ShortWait.pause, before the slice: this thread's slack as the key and its in-run A/B phase want it. */
   static void apply() {
      if (PRCTL == null) {
         return;
      }
      long[] st = STATE.get();
      long want = FanoutAb.on(FanoutAb.SLACK) ? 1L : 0L;
      if (st[0] == want) {
         return;
      }
      try {
         if (st[0] < 0L) {
            st[1] = (int) PRCTL.invokeExact(PR_GET_TIMERSLACK, 0L, 0L, 0L, 0L);
         }
         int r = (int) PRCTL.invokeExact(PR_SET_TIMERSLACK, want == 1L ? (long) SLACK_NS : st[1], 0L, 0L, 0L);
         if (r == 0) {
            changes++;
         }
         st[0] = want;
      } catch (Throwable t) {
         st[0] = want; // do not retry every slice
      }
   }
}
