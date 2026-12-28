package pzopt;

import java.util.Arrays;

/**
 * Holds a loop to a display's refresh when the presentation itself does not wait (HdrMac with vsync on). A CAMetalLayer that waits for the
 * display holds each of its three drawables until the picture has been shown: ~41 ms from taking one to the glass with the game's 1920x1200
 * window (M1 Pro, 120 Hz), so the game ran at 3 / 41 ms = 75 fps. Presented without that wait the window server still changes pictures only on
 * a refresh, and what keeps the game at the refresh rate is this class.
 *
 * <p>Fed with the time each picture reached the glass and the time the GPU finished it: the first gives the grid of refreshes, the smallest
 * differences give the window server's deadline (14-17 ms before the glass there, moving with the load), and the slots are placed so that the GPU finishes a picture half a refresh before its
 * deadline: as much room for an early one as for a late one. A frame that is late does not wait. Plain arithmetic in seconds, one thread, no
 * macOS call (tests/pzopt/RefreshPaceTest).
 */
final class RefreshPace {
   static final int WINDOW = 32;
   /** Pictures shown sooner after the GPU than this share of a refresh do not pass the window server: they could tear. */
   private static final double DIRECT = 0.75;
   private static final double RETRY_S = 30.0;
   /** The deadline is the FEW-th smallest way to the glass of the last LONG pictures (single ones slip through later than the rest), and no
    * less than the FEW-th largest minus a refresh: a picture that misses its deadline waits for the next one. */
   private static final int LONG = 256, FEW = 5;
   /** What the deadline rises by per LONG pictures, share of a refresh: it may have moved, and only pictures close to it show where it is. */
   private static final double FORGET = 0.024;

   enum State { PACING, DIRECT, DROPPING }

   private double period;
   private double grid;
   private double next;
   private double phase;
   private double deadline = Double.MAX_VALUE;
   private double shortest, longest;
   private final double[] window = new double[WINDOW];
   private final double[] ways = new double[LONG];
   private int shown, missed, bad, seen;
   private State state = State.PACING;
   private double droppedAt;

   /** A new window, display or refresh rate: learn again. */
   void reset(double refreshSeconds) {
      period = refreshSeconds;
      grid = next = phase = droppedAt = 0.0;
      deadline = Double.MAX_VALUE;
      shown = missed = bad = seen = 0;
      state = State.PACING;
   }

   double period() {
      return period;
   }

   /** Whether the caller presents without the display's wait and holds the rate here; false: let the layer wait. */
   boolean pacing(double now) {
      if (period <= 0.0) {
         return false;
      }
      if (state == State.DROPPING && now - droppedAt > RETRY_S) {
         reset(period);
      }
      return state == State.PACING;
   }

   State state() {
      return state;
   }

   /** The window server's deadline before the glass, seconds; 0 until learned. */
   double deadline() {
      return deadline == Double.MAX_VALUE ? 0.0 : deadline;
   }

   /** Dev: what the deadline was read from, ms. */
   String ways() {
      return String.format(java.util.Locale.ROOT, "%.1f to %.1f", shortest * 1e3, longest * 1e3);
   }

   /** A picture reached the glass at {@code at}; the GPU had finished it at {@code done} (one clock for both). */
   void shown(double at, double done) {
      grid = at;
      double x = at - done;
      if (x > 0.0 && x < 8.0 * period) {
         window[shown++] = x;
         ways[seen++] = x;
         if (seen == LONG) {
            seen = 0;
            Arrays.sort(ways);
            shortest = ways[FEW - 1];
            longest = ways[LONG - FEW];
            deadline = Math.min(deadline == Double.MAX_VALUE ? deadline : deadline + FORGET * period, shortest);
            deadline = Math.max(deadline, longest - period);
         }
      }
      count(at);
   }

   /** A picture was replaced before the glass (or the window is hidden: nothing is shown at all then). */
   void missed(double now) {
      missed++;
      count(now);
   }

   private void count(double now) {
      if (shown + missed < WINDOW) {
         return;
      }
      if (shown >= 4) {
         Arrays.sort(window, 0, shown);
         double middle = window[shown / 2];
         if (middle < DIRECT * period) {
            state = State.DIRECT;
         }
         double early = middle - (deadline == Double.MAX_VALUE ? window[1] : deadline) - 0.5 * period;
         phase += Math.max(-0.15 * period, Math.min(0.15 * period, 0.5 * early));
         bad = missed > WINDOW / 4 ? bad + 1 : 0;
         if (bad == 4) {
            deadline = Double.MAX_VALUE; // the deadline has moved
            seen = 0;
         } else if (bad >= 12 && state == State.PACING) { // the panel runs slower than it says (low power mode)
            state = State.DROPPING;
            droppedAt = now;
         }
      }
      shown = missed = 0;
   }

   /** Seconds to wait at {@code now} before the frame is handed over; 0 for a late one. */
   double pause(double now) {
      next += period;
      if (now > next + period || next > now + 2.0 * period) {
         next = grid + phase + Math.floor((now - grid - phase) / period) * period; // too late for its slot, or the clock's first call
      } else {
         double off = (next - grid - phase) / period;
         next -= 0.2 * period * (off - Math.rint(off));
      }
      return Math.max(0.0, next - now);
   }
}
