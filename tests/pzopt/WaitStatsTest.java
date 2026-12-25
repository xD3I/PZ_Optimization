package pzopt;

// test.sh: alone (measures short waits)
/**
 * devWaitStats + waitTimerSlackNs (gtw-fanout follow-up): ShortWait slices are booked to their call site with what they
 * asked and what they slept, the hand-off timing books a wait and its wake latency, and on Linux the slack key sets the
 * waiting thread's timer slack through prctl; waitWake's signal ends a registered waiter's slice.
 */
public class WaitStatsTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.devWaitStats", "true");
      System.setProperty("pzopt.waitTimerSlackNs", "1000");
      System.setProperty("pzopt.waitWake", "true");
      Check.check(WaitStats.ON && ShortWait.STATS, "the instrument is on");
      WaitStats.frame();
      WaitStats.routeStart();
      WaitStats.frame();
      for (int i = 0; i < 200; i++) {
         ShortWait.pause(20_000L);
      }
      // the hand-off: a "render thread" notifies 300 us into the wait
      long t0 = System.nanoTime();
      Thread r = new Thread(() -> {
         while (System.nanoTime() - t0 < 300_000L) {
            Thread.onSpinWait();
         }
         WaitStats.notified();
      });
      r.start();
      r.join();
      WaitStats.handoff(t0);
      java.io.File dir = java.nio.file.Files.createTempDirectory("waitstats").toFile();
      WaitStats.write(dir);
      String out = java.nio.file.Files.readString(new java.io.File(dir, "pzopt-waits.out").toPath());
      Check.check(out.contains("WaitStatsTest.main:"), "the slices are booked to their caller:\n" + out);
      Check.check(out.contains("200.000"), "200 slices in the one frame:\n" + out);
      Check.check(out.contains("phase 0: waits 1.000/f"), "one hand-off wait:\n" + out);
      boolean linux = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux");
      if (linux) {
         Check.check(TimerSlack.changes == 1, "the slack was set once: " + TimerSlack.changes);
      }
      System.out.println(out);
      // waitWake: a 5 ms slice of a registered waiter ends when the completing thread signals (~0.3 ms in)
      int quick = 0;
      for (int round = 0; round < 20; round++) {
         java.util.concurrent.atomic.AtomicBoolean done = new java.util.concurrent.atomic.AtomicBoolean();
         Thread w = new Thread(() -> {
            long s0 = System.nanoTime();
            while (System.nanoTime() - s0 < 300_000L) {
               Thread.onSpinWait();
            }
            done.set(true);
            ShortWait.signal();
         });
         long s0 = System.nanoTime();
         w.start();
         while (!done.get()) {
            if (ShortWait.arm()) {
               continue;
            }
            ShortWait.pause(5_000_000L);
         }
         ShortWait.disarm();
         long took = System.nanoTime() - s0;
         w.join();
         if (took < 2_500_000L) {
            quick++;
         }
      }
      Check.check(ShortWait.wakeArmed == 20, "every wait armed once: " + ShortWait.wakeArmed);
      Check.check(quick >= 15, "the signal ended the 5 ms slices early: " + quick + " of 20");
      ShortWait.signal(); // nobody armed: a no-op
      System.out.println("WaitStatsTest ok");
   }
}
