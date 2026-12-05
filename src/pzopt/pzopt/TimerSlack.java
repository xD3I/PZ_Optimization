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
 * Live since 2026-12-06 ({@link #apply}).
 */
final class TimerSlack {
   private TimerSlack() {
   }

   private static final int PR_SET_TIMERSLACK = 29, PR_GET_TIMERSLACK = 30;
   private static final boolean LINUX = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux");
   private static volatile MethodHandle prctl; // made on first need (the key may be switched on while the game runs)
   private static volatile boolean broken;
   /** Some thread holds a slack of ours: apply() keeps running while the key is 0 so each such thread gets its own back. */
   private static volatile boolean touched;
   // per thread: {the slack of ours it holds now (-1 = its own, untouched), its own slack (read once, before the first change)}
   private static final ThreadLocal<long[]> STATE = ThreadLocal.withInitial(() -> new long[] {-1L, -1L});
   static long changes;

   private static MethodHandle handle() {
      MethodHandle h = prctl;
      if (h != null || broken || !LINUX) {
         return h;
      }
      synchronized (TimerSlack.class) {
         if (prctl == null && !broken) {
            try {
               Linker l = Linker.nativeLinker();
               prctl = l.downcallHandle(l.defaultLookup().find("prctl").orElseThrow(),
                     FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG),
                     Linker.Option.firstVariadicArg(1));
            } catch (Throwable t) {
               broken = true;
               Log.warn("waitTimerSlackNs: no native prctl (" + t + "); off");
            }
         }
         return prctl;
      }
   }

   /**
    * ShortWait.pause, before the slice: this thread's slack as the key and its in-run A/B phase want it. Live since 2026-12-06
    * (GtwLive): a new value is taken at the thread's next slice; with the key back at 0 every thread that holds one of ours
    * sets its own slack back at its next slice (a thread that never waits again keeps it: it only shifts when a sleep of that
    * thread wakes). While the key is 0 and no thread was ever changed this is one volatile read and one static read.
    */
   static void apply() {
      int slack = Config.WAIT_TIMER_SLACK_NS;
      if (slack <= 0 && !touched || !LINUX) {
         return;
      }
      long[] st = STATE.get();
      long want = slack > 0 && FanoutAb.on(FanoutAb.SLACK) ? slack : -1L;
      if (st[0] == want) {
         return;
      }
      MethodHandle h = handle();
      if (h == null) {
         return;
      }
      try {
         if (st[1] < 0L) {
            st[1] = (int) h.invokeExact(PR_GET_TIMERSLACK, 0L, 0L, 0L, 0L);
         }
         touched = true;
         int r = (int) h.invokeExact(PR_SET_TIMERSLACK, want >= 0L ? want : st[1], 0L, 0L, 0L);
         if (r == 0) {
            changes++;
         }
         st[0] = want;
      } catch (Throwable t) {
         st[0] = want; // do not retry every slice
      }
   }

   /** This thread's timer slack as the kernel has it (prctl PR_GET_TIMERSLACK; -1 off Linux or without prctl; tests). */
   static long kernelSlack() {
      MethodHandle h = handle();
      if (h == null) {
         return -1L;
      }
      try {
         return (int) h.invokeExact(PR_GET_TIMERSLACK, 0L, 0L, 0L, 0L);
      } catch (Throwable t) {
         return -1L;
      }
   }

   /** The slack of ours this thread holds (-1 = its own; tests). */
   static long held() {
      return STATE.get()[0];
   }
}
