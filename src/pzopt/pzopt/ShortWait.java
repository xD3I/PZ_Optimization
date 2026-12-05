package pzopt;

import java.util.Locale;
import java.util.concurrent.locks.LockSupport;

/**
 * The short wait of the per-frame joins (FrameBatch, CharDraw, LuaGate, VisPolyAsync, AnimParallel), after their spin.
 *
 * <p>They waited with {@code LockSupport.parkNanos(5..20 us)}: on Linux / macOS that sleeps tens of microseconds, but
 * HotSpot's Windows park converts the timeout to whole milliseconds and rounds anything below one up to 1 ms (then the
 * timer resolution), so every slice of a join that outlived its spin cost a millisecond or more. Windows test 2026-10-11
 * (docs/windows-test.md): pixelLight's light gather on the frame workers cost +0.96 ms a frame on the Rosewood drive
 * against +0.28 on Linux, 10 % of the game thread waiting in {@code FrameBatch.run}. On Windows the wait is a
 * {@code Thread.yield()} (SwitchToThread: back at once when no other thread is ready on that core) instead; the joins are
 * short and the waiting thread had nothing else to do. {@code shortWait=yield|park} forces one way for an A/B.
 */
public final class ShortWait {
   private ShortWait() {
   }

   static final boolean YIELD = switch (Config.SHORT_WAIT.toLowerCase(Locale.ROOT)) {
      case "yield" -> true;
      case "park" -> false;
      default -> System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
   };

   static final boolean STATS = WaitStats.ON; // devWaitStats (gtw-fanout): every slice timed and booked to its call site

   // ---- waitWake (gtw-fanout follow-up, 2026-12-04) ----
   // The batchJoinWake pattern for the per-item waits of the zombie pipeline (AnimParallel.waitEval / waitDone,
   // ActionEval.settle): after its spin the waiting thread registers itself once (arm, then re-checks its condition), and
   // the thread that completes an item (an evaluation stamped done, an animator capture done) unparks it, so the wait ends
   // when the item is done instead of when the slice's timer fires. One registered waiter at a time; a second waiter just
   // takes plain slices. A completion while nobody waits costs one volatile read. Live since 2026-12-06 (GtwLive): arm reads the
   // key; a waiter armed while it was on keeps being woken (signal reads only the waiter) and always disarms, so turning it off
   // mid-wait leaves no registered thread behind (its own slices are timed: it never waits longer than a slice anyway).
   private static volatile Thread waiter;
   public static long wakeArmed;

   /** A wait loop after its spin: register this thread as the waiter (true = just armed: re-check the condition first). */
   public static boolean arm() {
      if (!Config.WAIT_WAKE || !FanoutAb.on(FanoutAb.WAIT_WAKE)) {
         return false;
      }
      if (waiter != null) {
         return false; // already this thread, or another waiter: plain slices
      }
      waiter = Thread.currentThread();
      wakeArmed++;
      return true;
   }

   /** After the wait loop, on every exit: no longer the waiter. */
   public static void disarm() {
      if (waiter == Thread.currentThread()) {
         waiter = null;
      }
   }

   /** The completing thread, after its volatile completion write: wake the registered waiter (it re-checks its condition). */
   public static void signal() {
      Thread w = waiter;
      if (w != null) {
         LockSupport.unpark(w);
      }
   }

   /** One slice of a short join wait. */
   public static void pause(long nanos) {
      TimerSlack.apply(); // waitTimerSlackNs (gtw-fanout, live): one volatile read while the key is 0 and no thread holds a slack
      long t0 = STATS ? System.nanoTime() : 0L;
      if (YIELD && FanoutAb.on(FanoutAb.YIELD)) { // in-run A/B name shortWaitYield: with shortWait=yield, its off half parks
         Thread.yield();
      } else {
         LockSupport.parkNanos(nanos);
      }
      if (STATS) {
         WaitStats.paused(nanos, t0, System.nanoTime());
      }
   }
}
