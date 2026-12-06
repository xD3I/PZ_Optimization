package pzopt;

/**
 * actionEvalChange (mc-entity, 2026-12-05; Lithium's "AI memory change tracking" applied to the action-state transitions).
 *
 * <p>A zombie's transition evaluation reads character variables through the conditions of every transition of its state.
 * Most of them are callbacks computed from fields on demand, so there is no writer to version: the only change signal is
 * the value itself. What can be tracked is the READ SET of one evaluation:
 * <ul>
 * <li>mode 1: every variable is read once per evaluation. The conditions of a state name the same few variables again and
 * again (one lookup object per condition side); the first read of a variable in an evaluation is kept in this thread's
 * table under the variable's number and later reads of that variable are served from it.</li>
 * <li>mode 2: on top of mode 1, a context whose last evaluation changed nothing keeps, per transition, the operand values of
 * the condition that transition failed at (its witness), and skips the next evaluation in the same state while every kept
 * value is equal (a transition fails at its witness whatever its other conditions read).</li>
 * <li>mode 3 (the first draft, measured -1.5 % a context: checking the whole set cost what the skip saved): as mode 2,
 * keeping every variable of the state: a context whose last evaluation changed nothing keeps the values that evaluation's state
 * reads; the next evaluation in the same state reads the set first and, when every value is equal, is skipped (same
 * values, same state, same conditions: the same "nothing passes").</li>
 * </ul>
 * Only the worker-side evaluation (ActionContext.pzoptEvaluateInner, served by the game thread's snapshot for callbacks with
 * side effects) uses it: there nothing writes a zombie's variables while its transitions evaluate. An inline evaluation on
 * the game thread calls impure callbacks directly, as stock does, and never sees the table. Dual check: devActionEvalCheck
 * (the game thread evaluates every batched context again, without the table, and compares the resulting containers).
 */
public final class EvalMemo {
   private EvalMemo() {
   }

   public static final int MODE = Config.ACTION_EVAL_CHANGE;
   private static final int CAP = 1024; // variable numbers above it are read the old way (the action XML names a few hundred)

   /** One thread's table: the values of the variables read so far in the evaluation it runs. */
   public static final class M {
      public final Object[] vals = new Object[CAP];
      public final int[] stamp = new int[CAP];
      public int epoch;
      public boolean active;
      public java.util.IdentityHashMap<Object, Object> snapshot; // the evaluated context's game-thread snapshot
      public int asked, read; // this evaluation: operand values asked, of them read from the character (census)
   }

   private static final Tl<M> TL = new Tl<>(M::new);
   private static final java.util.concurrent.ConcurrentHashMap<String, Integer> IDS = new java.util.concurrent.ConcurrentHashMap<>();
   private static final java.util.concurrent.atomic.AtomicInteger NEXT = new java.util.concurrent.atomic.AtomicInteger(1);

   /** The number of the variable {@code name} of {@code source} (null: the character itself); -1 = never kept. */
   public static int id(String source, String name) {
      if (name == null || name.isBlank()) {
         return -1;
      }
      String key = (source == null ? "" : source.toLowerCase(java.util.Locale.ROOT)) + '\u0000' + name.toLowerCase(java.util.Locale.ROOT);
      Integer id = IDS.get(key);
      if (id == null) {
         id = IDS.computeIfAbsent(key, k -> NEXT.getAndIncrement());
      }
      return id < CAP ? id : -1;
   }

   /** The evaluating thread, before a context's transitions: a fresh table, or null while the key is off. */
   public static M begin(java.util.IdentityHashMap<Object, Object> snapshot) {
      if (MODE <= 0 || !EntityAb.on(EntityAb.EVAL_CHANGE)) {
         return null;
      }
      M m = TL.get();
      if (++m.epoch == 0) { // wrapped: no stale stamp may match
         java.util.Arrays.fill(m.stamp, 0);
         m.epoch = 1;
      }
      m.active = true;
      m.snapshot = snapshot;
      m.asked = 0;
      m.read = 0;
      return m;
   }

   public static void end(M m) {
      if (m != null) {
         m.active = false;
         m.snapshot = null;
         if (EntTiming.ON) {
            EntTiming.add(EntTiming.EVAL_COND, m.asked);
            EntTiming.add(EntTiming.X0, m.read);
         }
      }
   }

   /** The table of the evaluation this thread is in, or null. */
   public static M current() {
      if (MODE <= 0) {
         return null;
      }
      M m = TL.get();
      return m.active ? m : null;
   }
}
