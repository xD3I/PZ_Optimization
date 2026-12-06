package pzopt;

/**
 * Census counters and timers of the Lithium entity-side pass (mc-entity, 2026-12-05): extra columns of pzopt-gtab.out after
 * the fan-out pass's (written whenever GtAb's rows are, zeros unless {@code devEntCensus}). Any thread adds into its own
 * slot; the game thread folds the slots' growth since the last frame into the row (a task still running at the fold lands
 * in the next row: sums over a phase are right to within one frame).
 */
public final class EntTiming {
   private EntTiming() {
   }

   public static final int LOS_NS = 0; // LosUtil.lineClear, all threads
   public static final int LOS_N = 1; // calls
   public static final int LOS_STEPS = 2; // squares stepped
   public static final int LOS_BLOCKED = 3; // calls that ended blocked
   public static final int EVAL_NS = 4; // action-context transition evaluation (ActionEval tasks and inline updates)
   public static final int EVAL_N = 5; // contexts evaluated
   public static final int EVAL_SKIP = 6; // contexts whose evaluation actionEvalChange skipped
   public static final int EVAL_COND = 7; // conditions tested
   public static final int BONE_NS = 8; // the bone math of one character (AnimationPlayer update), all threads
   public static final int BONE_N = 9; // characters
   public static final int SQ_N = 10; // IsoCell.getGridSquare calls from the instrumented callers
   public static final int SQ_FAST = 11; // of them answered by squareAccessFast
   public static final int TRIG_N = 12; // trig calls in the instrumented entity paths
   public static final int NEAR_NS = 13; // neighbour retrieval (separation's object walk)
   public static final int NEAR_N = 14; // neighbours visited
   public static final int X0 = 15, X1 = 16, X2 = 17, X3 = 18, X4 = 19, X5 = 20, X6 = 21, X7 = 22;
   public static final int N = 23;

   public static final String HEADER = " e_los_ns e_los_n e_los_steps e_los_blocked e_eval_ns e_eval_n e_eval_skip e_eval_cond e_bone_ns e_bone_n e_sq_n e_sq_fast e_trig_n e_near_ns e_near_n e_x0 e_x1 e_x2 e_x3 e_x4 e_x5 e_x6 e_x7";

   /** devEntCensus with GtAb's rows on: the hooks count and time (about 40 ns a timed call: a census, not a production path). */
   public static final boolean ON = Config.DEV_ENT_CENSUS && GtAb.TIMING;

   private static final java.util.concurrent.CopyOnWriteArrayList<long[]> SLOTS = new java.util.concurrent.CopyOnWriteArrayList<>();
   private static final Tl<long[]> SLOT = new Tl<>(() -> {
      long[] s = new long[N * 2]; // [0, N) the running totals, [N, 2N) the game thread's last fold
      SLOTS.add(s);
      return s;
   });

   public static long begin() {
      return ON ? System.nanoTime() : 0L;
   }

   public static void end(int col, long t) {
      if (t != 0L) {
         SLOT.get()[col] += System.nanoTime() - t;
      }
   }

   /** The timed call's slot too (one thread-local read for a timer and its counters). */
   public static void end(int col, long t, int countCol, long count) {
      if (t != 0L) {
         long[] s = SLOT.get();
         s[col] += System.nanoTime() - t;
         s[countCol] += count;
      }
   }

   public static void add(int col, long v) {
      if (ON) {
         SLOT.get()[col] += v;
      }
   }

   /** Tests and totals: the sum of a column over every thread since the start. */
   public static long total(int col) {
      long v = 0L;
      for (long[] s : SLOTS) {
         v += s[col];
      }
      return v;
   }

   /** GtAb.frame (game thread): append the growth of every column since the last frame. */
   static void append(StringBuilder sb) {
      for (int i = 0; i < N; i++) {
         long v = 0L;
         if (ON) {
            for (long[] s : SLOTS) {
               long cur = s[i];
               v += cur - s[N + i];
               s[N + i] = cur;
            }
         }
         sb.append(' ').append(v);
      }
   }
}
