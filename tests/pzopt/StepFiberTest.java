package pzopt;

/**
 * simSlice, the whole step spread over the frames between (2026-12-17, pzopt.StepFiber): the JDK continuation works on this
 * Java with the launcher's exports, and the time budget ends every step before the next is due with even frames. The frame
 * loop here is a model: a frame is 1.5 ms of drawing plus its part of the step (a head that never pauses, then pieces).
 */
public final class StepFiberTest {
   public static void main(String[] args) {
      Check.check(StepFiber.supported(), "a continuation pauses and resumes on the calling thread");

      locks();

      long iv = 1_000_000_000L / 60;
      double[][] scenes = {{1.5, 1.2, 3.0}, {1.5, 2.5, 4.0}, {3.0, 2.0, 2.0}, {6.0, 1.5, 3.0}, {1.5, 4.0, 1.0}}; // draw, head, tail (ms)
      for (double[] s : scenes) {
         StepFiber.Budget b = new StepFiber.Budget();
         SimCap.Pacer p = new SimCap.Pacer();
         java.util.Random r = new java.util.Random(3);
         long now = 1_000_000_000L, due = 0, start = 0, spent = 0, left = 0, last = 0;
         int steps = 0, late = 0, n = 0;
         double worst = 0, sum = 0, whole = s[0] + s[1] + s[2];
         for (int i = 0; i < 20_000; i++) {
            b.frame(last == 0 ? 0 : now - last);
            last = now;
            long t = now;
            boolean step = p.decide(now, iv);
            long flush = 0;
            if (step) {
               if (left > 0) {
                  late += i > 500 ? 1 : 0;
                  t += left;
                  flush = left;
                  spent += left;
                  left = 0;
               }
               if (steps++ > 0) {
                  b.step(spent);
               }
               start = now;
               due = start + iv;
               long head = (long)(s[1] * 1e6 * (0.9 + 0.2 * r.nextDouble()));
               left = (long)(s[2] * 1e6 * (0.85 + 0.3 * r.nextDouble()));
               t += head;
               long share = b.afterHead(head + flush, StepFiber.Budget.frames(start, due, b.frame));
               long done = Math.min(left, piece(share));
               left -= done;
               spent = done;
               t += done;
            } else if (left > 0) {
               long done = Math.min(left, piece(b.share(spent, StepFiber.Budget.frames(now, due, b.frame))));
               left -= done;
               spent += done;
               t += done;
            }
            t += (long)(s[0] * 1e6 * (0.9 + 0.2 * r.nextDouble()));
            if (i > 500) {
               n++;
               sum += (t - now) / 1e6;
               worst = Math.max(worst, (t - now) / 1e6);
            }
            now = t;
         }
         double floor = Math.max(s[0] + s[1], sum / n); // no frame can be shorter than the one with the head
         // at about two frames a step some steps have no frame between them at all: their rest runs at the head of the next one
         Check.check(late < (20_000.0 / steps > 2.5 ? steps / 50 : steps / 8), String.format("draw %.1f head %.1f tail %.1f ms: %d of %d steps not done in time", s[0], s[1], s[2], late, steps));
         Check.check(worst < floor * 1.1 + 0.8 + (20_000.0 / steps > 2.5 ? 0.0 : 99.0) && worst < whole * (20_000.0 / steps > 2.5 ? 1.0 : 1.1), String.format("  worst frame %.2f ms, mean %.2f, the step's frame unspread %.2f", worst, sum / n, whole));
      }
      Check.check(StepFiber.Budget.frames(0, iv, 0) == 1 && StepFiber.Budget.frames(iv, iv, 2e6) == 1, "at least this frame");

      // the zombies' shares by time
      Check.check(SimSlice.fit(500, Long.MAX_VALUE, 4000, 32) == 500, "a flush takes all");
      Check.check(SimSlice.allowedFor(1) && !SimSlice.allowedFor(2) && !SimSlice.allowedFor(4), "split screen: the step stays whole");
      Check.check(SimSlice.fit(500, 400_000, 4000, 32) == 100 && SimSlice.fit(500, -5, 4000, 32) == 32 && SimSlice.fit(20, 0, 4000, 32) == 20, "what fits, at least the minimum");

      // the even grid: steps starting on 2.3 ms frames, spaced evenly again; a hitch sets it anew
      long g = 0, prev = 0, real = 5_000_000_000L, frame = 2_300_000L;
      double worstGap = 0, worstReal = 0;
      long lastReal = 0;
      for (int i = 0; i < 600; i++) {
         long ideal = 5_000_000_000L + i * iv;
         long now = 5_000_000_000L + (ideal - 5_000_000_000L + frame - 1) / frame * frame;
         g = SimCap.gridNext(g, now, iv);
         if (i > 100) {
            worstGap = Math.max(worstGap, Math.abs(g - prev - iv) / 1e6);
            worstReal = Math.max(worstReal, Math.abs(now - lastReal - iv) / 1e6);
            Check.check(Math.abs(now - g) < 2 * frame, "the grid stays with the steps");
         }
         prev = g;
         lastReal = now;
      }
      Check.check(worstGap < 0.2 && worstReal > 1.0, String.format("step gaps off by %.2f ms at most, the frames' raster %.2f", worstGap, worstReal));
      Check.check(SimCap.gridNext(g, g + 3 * iv, iv) == g + 3 * iv, "after a hitch the grid starts anew");

      // the drawn delay: a zombie updated 8 ms into its steps settles there, a frame more or less moves it little
      float off = 0;
      for (int i = 0; i < 300; i++) {
         off = SimInterp.follow(off, 8_000_000L + (i % 2 == 0 ? 2_000_000L : 0L));
      }
      float next = SimInterp.follow(off, 8_000_000L);
      Check.check(off > 9_000_000f && off <= 10_000_000f && off - next < 100_000f, "the delay covers the later arrivals and barely moves");
      System.out.println("StepFiberTest OK");
   }

   private static int work;

   /** 2026-12-19, the freeze: a step that pauses with the loop's lock free leaves nothing on the thread's lock list; with the lock held no step is spread. */
   private static void locks() {
      synchronized (zombie.MainThread.m_contextLock) {
         Check.check(!StepFiber.on(), "no step is spread while the loop's lock is held");
      }
      Check.check(!StepFiber.loopUnlocked(), "without a simulation interval the loop keeps its lock, as in stock");
      Object a = new Object(), b = new Object();
      LockList.check();
      for (int i = 0; i < 50_000; i++) {
         StepFiber.pauseTwice(() -> shortLocks(a, b), () -> shortLocks(b, a));
         LockList.check();
      }
      Check.check(LockList.checks == 0 || LockList.checks > 50_000 && LockList.bad == 0, "released locks on the list: " + LockList.bad + " of " + LockList.checks);
      System.out.println("lock list: " + LockList.checks + " checks, " + LockList.bad + " with leftovers");
   }

   private static void shortLocks(Object a, Object b) {
      synchronized (a) {
         work++;
         synchronized (b) {
            work++;
         }
      }
   }

   /** Work comes in pieces of 0.15 ms. */
   private static long piece(long share) {
      return share <= 0 ? 0 : (share + 149_999L) / 150_000L * 150_000L;
   }
}
