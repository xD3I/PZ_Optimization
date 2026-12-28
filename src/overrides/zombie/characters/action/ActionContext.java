package zombie.characters.action;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Stack;
import java.util.function.Consumer;
import java.util.function.Function;
import zombie.ai.states.StateManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.action.conditions.CharacterVariableCondition;
import zombie.characters.action.conditions.CharacterVariableCondition.Factory;
import zombie.core.profiling.AbstractPerformanceProfileProbe;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.advancedanimation.IAnimatable;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot;
import zombie.debug.DebugType;
import zombie.network.GameClient;
import zombie.util.list.PZArrayUtil;
import zombie.util.list.PZArrayUtil.IListConverter1Param;

public final class ActionContext {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoaded("zombie.characters.action.ActionContext");
   }

   // pzopt: actionEvalParallel (pzopt.ActionEval). The transition evaluation of an eligible zombie runs on a frame worker
   // between the postupdate loop and the animator updates: pzoptEvaluate() does the evaluate half of updateInternal
   // into the "next" container and stamps the batch generation; update() in the same generation, while the batch is
   // being applied, does the transfer half only. Anything else (another generation, an update() from elsewhere) is stock.
   private int pzoptEvaluatedGeneration;
   private ActionStateContainer pzoptCheckContainer; // devActionEvalCheck scratch
   private final java.util.Map<Object, Object> pzoptSnapshot = pzopt.Ds.SNAPSHOT ? new pzopt.ds.SnapshotMap() : new java.util.IdentityHashMap<>(); // pzopt: lookup -> value read on the game thread
   private static final java.util.IdentityHashMap<ActionState, Object[]> pzoptStateLookups = new java.util.IdentityHashMap<>(); // game thread only; null = a state with an unsupported condition
   private static final java.util.IdentityHashMap<ActionState, Object[]> pzoptStateAllLookups = new java.util.IdentityHashMap<>(); // devActionEvalCheck only: the same states' unfiltered operands
   private static final java.util.IdentityHashMap<ActionState, int[]> pzoptStateDuplicates = new java.util.IdentityHashMap<>(); // per operand: the earlier operand of the state naming the same variable, or -1
   private Object[] pzoptSnapshotScratch = new Object[16]; // the values read for this state, so a repeated variable is read once

   /** animatorPipeline: the generation whose evaluation has finished (stamped or not), set last by the evaluating thread. */
   public volatile int pzoptEvalDone;
   public int pzoptTaskGen; // pzopt: f8-streamfix, the generation whose evaluation went to an asynchronous task (game thread; ActionEval.settle)
   public volatile int pzoptTaskClaim; // pzopt: f8-streamfix, the generation whose evaluation a thread has taken (ActionEval.claim: the task or settle, never both)
   public volatile int pzoptRaceWrites; // pzopt: devStreamRace (gtw-lateapply), guarded writes so far (ActionEval.settle bumps it; an evaluation compares it before and after)
   public volatile int pzoptRaceHold; // pzopt: devStreamRace, 1 a writer asks the task to hold, 2 the task holds inside its evaluation, 3 released into setCurrentState's gap

   /** pzopt: headOnWorker, an evaluation task that left the zombie to the game thread: done, unstamped. */
   public void pzoptMarkEvalDone() {
      this.pzoptEvalDone = pzopt.ActionEval.generation();
      pzopt.ShortWait.signal(); // pzopt: waitWake (gtw-fanout), a game thread waiting for this evaluation wakes now
   }

   /** Worker (or the game thread at the join): the evaluate half of updateInternal, result in nextActionStateContainer. */
   public void pzoptEvaluate() {
      try {
         this.pzoptEvaluateInner();
      } finally {
         if (!pzopt.ActionEval.deferEvalDone()) { // pzopt: postupdateFuse, a stream task marks it after its fused tail decided
            this.pzoptEvalDone = pzopt.ActionEval.generation();
            pzopt.ShortWait.signal(); // pzopt: waitWake (gtw-fanout), a game thread waiting for this evaluation wakes now
         } // pzopt
      }
   }

   /**
    * pzopt: postupdateFuse, a frame worker right after this frame's evaluation: update() for a context whose evaluation
    * changes nothing, which is then (pzoptApplyEvaluated's transfer of an equal container) only the stamp consumed and the
    * context's events cleared: no transition, no pending state-changed callbacks, no recorder. False: the game thread runs
    * update() in its apply loop as before.
    */
   public boolean pzoptUpdateNoChange() { // pzopt
      if (this.pzoptEvaluatedGeneration != pzopt.ActionEval.generation() || this.statesChanged || pzopt.Config.DEV_ACTION_EVAL_CHECK // pzopt
         || this.owner.isAnimationRecorderActive() || !this.actionStateContainer.equalTo(this.nextActionStateContainer)) { // pzopt
         return false; // pzopt
      } // pzopt
      this.pzoptEvaluatedGeneration = 0; // pzopt
      this.clearActionContextEvents(); // pzopt
      return true; // pzopt
   } // pzopt

   private void pzoptEvaluateInner() {
      this.nextActionStateContainer.set(this.actionStateContainer);
      int pzoptRaceSeq = pzopt.ActionEval.RACE ? pzopt.ActionEval.raceEnter(this) : 0; // pzopt: devStreamRace (gtw-lateapply), the write count now, and a writer's hold
      long pzoptEntT = pzopt.EntTiming.begin(); // pzopt: devEntCensus (mc-entity)
      pzopt.EvalMemo.M pzoptMemo = pzopt.EvalMemo.begin(this.pzoptSnapshot); // pzopt: actionEvalChange (mc-entity), null while off
      pzopt.ActionEval.enterSnapshot(this.pzoptSnapshot);
      zombie.characters.IsoZombie pzoptDirectZ = pzopt.VarOps.ENABLED && this.owner instanceof zombie.characters.IsoZombie pzoptOwnerZ ? pzoptOwnerZ : null; // pzopt: conditionDirect (x3d anim)
      if (pzoptDirectZ != null) { pzoptDirectZ.pzoptVarDirect = pzopt.VarOps.begin(pzoptDirectZ, this.hasStateVariables()); } // pzopt
      try {
         if (pzoptMemo == null || pzopt.EvalMemo.MODE < 2 || !this.pzoptChgUnchanged(pzoptMemo)) { // pzopt: actionEvalChange mode 2, an unchanged read set skips the transitions
            this.nextActionStateContainer.evaluateCurrentState(this);
            if (pzoptMemo != null && pzopt.EvalMemo.MODE >= 2) { // pzopt
               this.pzoptChgRemember(pzoptMemo); // pzopt
            } // pzopt
         } // pzopt
      } catch (pzopt.AnimParallel.ImpureTouch e) {
         pzopt.ActionEval.guardedFallbacks++; // guardedCallbacks: a side effect ahead; unstamped, update() evaluates it on the game thread
         this.pzoptChgState = null; // pzopt: actionEvalChange, nothing kept from an abandoned evaluation
         return;
      } finally {
         if (pzoptDirectZ != null) { pzoptDirectZ.pzoptVarDirect = false; } // pzopt: conditionDirect
         pzopt.EvalMemo.end(pzoptMemo); // pzopt
         pzopt.EntTiming.end(pzopt.EntTiming.EVAL_NS, pzoptEntT, pzopt.EntTiming.EVAL_N, 1L); // pzopt
         pzopt.ActionEval.exitSnapshot();
         if (pzopt.ActionEval.RACE) { // pzopt: devStreamRace, a write that overlapped this evaluation
            pzopt.ActionEval.raceExit(this, pzoptRaceSeq); // pzopt
         } // pzopt
      }
      this.pzoptEvaluatedGeneration = pzopt.ActionEval.generation();
   }

   // pzopt: actionEvalChange mode 2 (mc-entity, 2026-12-05). The values of the variables the root state's transitions
   // read, as the last evaluation that changed nothing found them. A state qualifies when every condition of every
   // transition is a variable comparison (an event condition reads the context's events, which are not in the set) and
   // the context has no sub-states. The next evaluation in the same state reads the set (through the thread's table, so
   // a following full evaluation reads nothing twice) and is skipped when every value is equal: CharacterVariableCondition
   // .passes is a function of its two operand values, so no transition passes this time either, and the "next" container
   // stays the copy of the current one, which is what the evaluation produced last time. A context whose set keeps
   // changing (a distance in a condition) stops trying for a while.
   // Mode 2 keeps less (2026-12-05 17:45, after the first draft, now mode 3, measured -1.5 % a context): a transition fails at
   // its first failing condition whatever the others read, so the kept set is, per transition, the operands of that
   // condition only (the witness). Equal witness values: every transition still fails, nothing passes.
   private ActionState pzoptChgState; // pzopt
   private Object[] pzoptChgOps; // pzopt: the kept operands (lookups)
   private int pzoptChgN; // pzopt: how many
   private Object[] pzoptChgVals; // pzopt
   private byte pzoptChgMiss; // pzopt: consecutive evaluations that found the set changed
   private byte pzoptChgWait; // pzopt: evaluations to leave alone after four such
   private static final java.util.concurrent.ConcurrentHashMap<ActionState, Object[]> pzoptChgOperands = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt: per state, one operand per distinct variable; empty = does not qualify
   private static final Object[] PZOPT_CHG_NONE = new Object[0]; // pzopt

   private static Object[] pzoptChgOperands(ActionState state) { // pzopt
      Object[] ops = pzoptChgOperands.get(state); // pzopt
      if (ops == null) { // pzopt
         java.util.ArrayList<Object> list = new java.util.ArrayList<>(); // pzopt
         boolean ok = true; // pzopt
         for (int i = 0; ok && i < state.transitions.size(); i++) { // pzopt
            ActionTransition transition = state.transitions.get(i); // pzopt
            if (transition.transitionOut) { // pzopt: its target is the context's previous state, which is not in the set: a passing transition whose target was missing could find one next time
               ok = false; // pzopt
               break; // pzopt
            } // pzopt
            for (int c = 0; c < transition.conditions.size(); c++) { // pzopt
               if (!(transition.conditions.get(c) instanceof CharacterVariableCondition variableCondition)) { // pzopt
                  ok = false; // pzopt
                  break; // pzopt
               } // pzopt
               for (int side = 0; side < 2; side++) { // pzopt
                  Object lookup = side == 0 ? variableCondition.pzoptLhsLookup() : variableCondition.pzoptRhsLookup(); // pzopt
                  boolean known = lookup == null; // pzopt
                  for (int j = 0; !known && j < list.size(); j++) { // pzopt
                     known = CharacterVariableCondition.pzoptSameVariable(list.get(j), lookup); // pzopt
                  } // pzopt
                  if (!known) { // pzopt
                     list.add(lookup); // pzopt
                  } // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
         ops = ok && !list.isEmpty() && list.size() <= 48 ? list.toArray() : PZOPT_CHG_NONE; // pzopt
         pzoptChgOperands.put(state, ops); // pzopt
      } // pzopt
      return ops; // pzopt
   } // pzopt

   /** pzopt: actionEvalChange mode 2, the evaluating thread: the root state's read set equals the kept one (the evaluation is skipped). */
   private boolean pzoptChgUnchanged(pzopt.EvalMemo.M m) { // pzopt
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      if (root == null || root != this.pzoptChgState || this.actionStateContainer.childStateCount() != 0) { // pzopt
         return false; // pzopt
      } // pzopt
      Object[] ops = this.pzoptChgOps; // pzopt: the witnesses' operands (mode 2), every operand of the state (mode 3)
      Object[] vals = this.pzoptChgVals; // pzopt
      for (int i = 0; i < this.pzoptChgN; i++) { // pzopt
         if (!java.util.Objects.equals(CharacterVariableCondition.pzoptMemoRead(ops[i], this.owner, m), vals[i])) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt
      this.pzoptChgMiss = 0; // pzopt
      if (pzopt.EntTiming.ON) { // pzopt
         pzopt.EntTiming.add(pzopt.EntTiming.EVAL_SKIP, 1L); // pzopt
      } // pzopt
      return true; // pzopt
   } // pzopt

   /** pzopt: actionEvalChange mode 2, the evaluating thread after a full evaluation: keep the read set of one that changed nothing. */
   private void pzoptChgRemember(pzopt.EvalMemo.M m) { // pzopt
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      boolean was = root != null && root == this.pzoptChgState; // pzopt
      this.pzoptChgState = null; // pzopt
      if (this.pzoptChgWait > 0) { // pzopt
         this.pzoptChgWait--; // pzopt
         return; // pzopt
      } // pzopt
      if (was && ++this.pzoptChgMiss >= 4) { // pzopt: the set changed four evaluations running
         this.pzoptChgMiss = 0; // pzopt
         this.pzoptChgWait = 32; // pzopt
         return; // pzopt
      } // pzopt
      if (!was) { // pzopt
         this.pzoptChgMiss = 0; // pzopt
      } // pzopt
      if (root == null || this.actionStateContainer.childStateCount() != 0 || !this.actionStateContainer.equalTo(this.nextActionStateContainer)) { // pzopt
         return; // pzopt
      } // pzopt
      Object[] all = pzoptChgOperands(root); // pzopt
      if (all.length == 0) { // pzopt
         return; // pzopt
      } // pzopt
      Object[] ops = this.pzoptChgOps; // pzopt
      Object[] vals = this.pzoptChgVals; // pzopt
      int cap = pzopt.EvalMemo.MODE >= 3 ? all.length : 2 * root.transitions.size(); // pzopt
      if (ops == null || ops.length < cap) { // pzopt
         ops = this.pzoptChgOps = new Object[cap]; // pzopt
         vals = this.pzoptChgVals = new Object[cap]; // pzopt
      } // pzopt
      int n = 0; // pzopt
      if (pzopt.EvalMemo.MODE >= 3) { // pzopt: mode 3 (the first draft): every variable the state's conditions name
         for (int i = 0; i < all.length; i++) { // pzopt
            ops[n] = all[i]; // pzopt
            vals[n++] = CharacterVariableCondition.pzoptMemoRead(all[i], this.owner, m); // pzopt
         } // pzopt
      } else { // pzopt: mode 2: per transition, the operands of its first failing condition (the evaluation stopped there)
         for (int i = 0; i < root.transitions.size(); i++) { // pzopt
            ActionTransition transition = root.transitions.get(i); // pzopt
            CharacterVariableCondition witness = null; // pzopt
            for (int c = 0; c < transition.conditions.size(); c++) { // pzopt
               CharacterVariableCondition condition = (CharacterVariableCondition)transition.conditions.get(c); // pzopt: pzoptChgOperands checked the type
               if (!condition.passes(this, root)) { // pzopt: the values are in the thread's table already (the evaluation read them)
                  witness = condition; // pzopt
                  break; // pzopt
               } // pzopt
            } // pzopt
            if (witness == null) { // pzopt: this transition passes (its target missing, or the state itself): keep nothing
               return; // pzopt
            } // pzopt
            for (int side = 0; side < 2; side++) { // pzopt
               Object lookup = side == 0 ? witness.pzoptLhsLookup() : witness.pzoptRhsLookup(); // pzopt
               if (lookup != null) { // pzopt
                  ops[n] = lookup; // pzopt
                  vals[n++] = CharacterVariableCondition.pzoptMemoRead(lookup, this.owner, m); // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
      this.pzoptChgN = n; // pzopt
      if (pzopt.EntTiming.ON) { // pzopt
         pzopt.EntTiming.add(pzopt.EntTiming.X3, 1L); // pzopt: sets kept
         pzopt.EntTiming.add(pzopt.EntTiming.X4, n); // pzopt: operands in them
      } // pzopt
      this.pzoptChgState = root; // pzopt
   } // pzopt

   /**
    * Game thread, right where stock would have evaluated: reads every variable of the current state's (and sub-states')
    * conditions whose callback is not an audited pure read — the ones with side effects (a target cleared, a thump
    * target dropped, the eat-body scan) or shared scratch (the lunge line test's point pool, the turn-direction vectors)
    * — into the snapshot the worker serves instead of calling them. Their side effects thus happen here, in order,
    * as in stock; a callback that stock would have short-circuited past is called once more than stock.
    */
   /** pzopt: zombie redesign census, the last snapshot read no side-effecting callback value. */
   public boolean pzoptSnapshotEmpty() { // pzopt
      return this.pzoptSnapshot.isEmpty(); // pzopt
   } // pzopt

   public void pzoptSnapshot() {
      if (!this.pzoptSnapshot.isEmpty()) { // pzopt: zombie redesign (f8-zomb2), IdentityHashMap.clear fills its whole table: a third of the submit
         this.pzoptSnapshot.clear();
      } // pzopt
      IAnimatable owner = this.getOwner();
      // pzopt: no state of this container defines a variable, so none can shadow a game variable and the operands
      // resolve straight to the character's slot array; checked once here instead of walked per operand.
      this.pzoptDirectVariables = !this.actionStateContainer.hasStateVariables();
      this.pzoptSnapshotState(this.actionStateContainer.getRootState(), owner);

      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) {
         this.pzoptSnapshotState(this.actionStateContainer.getChildStateAt(i), owner);
      }
   }

   private boolean pzoptDirectVariables;

   private void pzoptSnapshotState(ActionState state, IAnimatable owner) {
      boolean pzoptDs = pzopt.Ds.snapshotOn(); // pzopt: dsSnapshot, the state's own fields instead of the identity maps
      Object[] lookups = pzoptDs ? state == null ? null : state.pzoptLookups : pzoptStateLookups.get(state); // pzopt: dsSnapshot
      if (pzoptDs && pzopt.Ds.CHECK) { // pzopt: devDsCheck
         pzopt.Ds.checkSame(pzopt.Ds.F_SNAPSHOT, pzoptStateLookups.get(state), lookups, "state operands"); // pzopt
      } // pzopt
      if (lookups == null) {
         return;
      }

      int[] duplicates = pzoptDs ? state.pzoptDuplicates : pzoptStateDuplicates.get(state); // pzopt: dsSnapshot
      if (this.pzoptSnapshotScratch.length < lookups.length) {
         this.pzoptSnapshotScratch = new Object[lookups.length];
      }

      for (int i = 0; i < lookups.length; i++) {
         // pzopt: a state that tests the same variable in several transitions used to resolve and call it once per
         // transition; the side-effecting callbacks stock reads here are exactly the ones worth reading once.
         int duplicate = duplicates == null ? -1 : duplicates[i];
         Object value = duplicate >= 0
            ? this.pzoptSnapshotScratch[duplicate]
            : CharacterVariableCondition.pzoptSnapshotValue(lookups[i], owner, this.pzoptDirectVariables);
         this.pzoptSnapshotScratch[i] = value;
         if (value != null) {
            this.pzoptSnapshot.put(lookups[i], value);
         }
      }

      if (pzopt.Config.DEV_ACTION_EVAL_CHECK && pzopt.Config.ACTION_SNAPSHOT_FILTER) {
         this.pzoptCheckFilter(state, owner, lookups); // the rig of actionSnapshotFilter: what the name filter left out
      }
   }

   /**
    * pzopt: devActionEvalCheck rig for actionSnapshotFilter. Resolves every operand the filter dropped and counts the
    * ones that do resolve to a callback with side effects, i.e. the reads the filter wrongly moved to a worker.
    */
   private void pzoptCheckFilter(ActionState state, IAnimatable owner, Object[] kept) {
      Object[] all = pzoptStateAllLookups.get(state);
      if (all == null) {
         return;
      }

      for (Object lookup : all) {
         boolean wasKept = false;
         for (Object k : kept) {
            if (k == lookup) {
               wasKept = true;
               break;
            }
         }

         if (!wasKept && CharacterVariableCondition.pzoptSnapshotValue(lookup, owner) != null) {
            pzopt.ActionEval.filterMisses++;
            this.pzoptSnapshot.put(lookup, CharacterVariableCondition.pzoptSnapshotValue(lookup, owner));
         }
      }
   }

   /**
    * Whether the current state and its sub-states only have transition conditions that read the character and this
    * context (variable compares, event tests), so the evaluation may run off the game thread. Cached per state: the
    * states are the action group's shared definitions.
    */

   private volatile pzopt.BrMemo pzoptBr428Safe; // pzopt: B428 (pzoptBr428_pzoptOffThreadSafe), the root state and its answer when it has no child states
   private volatile pzopt.BrMemo pzoptBr428Clean; // pzopt: B428 (pzoptBr428_pzoptCleanSafe), the root state when it was found clean and alone

   public boolean pzoptBr428_pzoptOffThreadSafe() { // pzopt: B428, a lone root state's answer kept
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      pzopt.BrMemo m = this.pzoptBr428Safe; // pzopt
      boolean alone = this.actionStateContainer.childStateCount() == 0; // pzopt
      if (alone && m != null && m.key == root && root != null) { // pzopt
         return m.answer; // pzopt
      } // pzopt
      if (root == null || !pzoptStateSafe(root)) { // pzopt
         if (alone && root != null) this.pzoptBr428Safe = new pzopt.BrMemo(root, 0, false); // pzopt
         return false; // pzopt
      } // pzopt

      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) { // pzopt
         if (!pzoptStateSafe(this.actionStateContainer.getChildStateAt(i))) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt

      if (alone) this.pzoptBr428Safe = new pzopt.BrMemo(root, 0, true); // pzopt
      return true; // pzopt
   } // pzopt

   public boolean pzoptBr428_pzoptCleanSafe() { // pzopt: B428, a lone root state found clean is kept
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      pzopt.BrMemo m = this.pzoptBr428Clean; // pzopt
      boolean alone = this.actionStateContainer.childStateCount() == 0; // pzopt
      if (alone && m != null && m.key == root && root != null) { // pzopt
         return true; // pzopt
      } // pzopt
      if (root == null || pzoptCleanStates.get(root) != Boolean.TRUE) { // pzopt
         return false; // pzopt
      } // pzopt
      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) { // pzopt
         if (pzoptCleanStates.get(this.actionStateContainer.getChildStateAt(i)) != Boolean.TRUE) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt
      if (alone) this.pzoptBr428Clean = new pzopt.BrMemo(root, 0, true); // pzopt
      return true; // pzopt
   } // pzopt

   private static boolean pzoptBr428Fresh(ActionState root) { // pzopt: B428, the stock answer for a lone root
      return root != null && pzoptStateSafe(root); // pzopt
   } // pzopt

   public boolean pzoptBr428c_pzoptOffThreadSafe() { // pzopt: B428, a lone root state's answer kept
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      pzopt.BrMemo m = this.pzoptBr428Safe; // pzopt
      boolean alone = this.actionStateContainer.childStateCount() == 0; // pzopt
      if (alone && m != null && m.key == root && root != null) { // pzopt
            pzopt.Br.check(428, pzoptBr428Fresh(root), m.answer); // pzopt: B428, check form
         return m.answer; // pzopt
      } // pzopt
      if (root == null || !pzoptStateSafe(root)) { // pzopt
         if (alone && root != null) this.pzoptBr428Safe = new pzopt.BrMemo(root, 0, false); // pzopt
         return false; // pzopt
      } // pzopt

      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) { // pzopt
         if (!pzoptStateSafe(this.actionStateContainer.getChildStateAt(i))) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt

      if (alone) this.pzoptBr428Safe = new pzopt.BrMemo(root, 0, true); // pzopt
      return true; // pzopt
   } // pzopt

   public boolean pzoptBr428c_pzoptCleanSafe() { // pzopt: B428, a lone root state found clean is kept
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      pzopt.BrMemo m = this.pzoptBr428Clean; // pzopt
      boolean alone = this.actionStateContainer.childStateCount() == 0; // pzopt
      if (alone && m != null && m.key == root && root != null) { // pzopt
            pzopt.Br.check(428, pzoptCleanStates.get(root) == Boolean.TRUE, true); // pzopt: B428, check form
         return true; // pzopt
      } // pzopt
      if (root == null || pzoptCleanStates.get(root) != Boolean.TRUE) { // pzopt
         return false; // pzopt
      } // pzopt
      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) { // pzopt
         if (pzoptCleanStates.get(this.actionStateContainer.getChildStateAt(i)) != Boolean.TRUE) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt
      if (alone) this.pzoptBr428Clean = new pzopt.BrMemo(root, 0, true); // pzopt
      return true; // pzopt
   } // pzopt

   public boolean pzoptOffThreadSafe() {
      ActionState root = this.actionStateContainer.getRootState();
      if (root == null || !pzoptStateSafe(root)) {
         return false;
      }

      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) {
         if (!pzoptStateSafe(this.actionStateContainer.getChildStateAt(i))) {
            return false;
         }
      }

      return true;
   }

   private static final Object[] PZOPT_UNSAFE_STATE = new Object[0];

   /** The state's variable lookups (for the snapshot), or the UNSAFE marker when a condition type cannot run on a worker. */
   // pzopt: postupdateClean (f8-zomb2), the states found safe with no snapshot operand, readable from a frame worker
   private static final java.util.concurrent.ConcurrentHashMap<ActionState, Boolean> pzoptCleanStates = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt

   /**
    * pzopt: postupdateClean / dsSnapshot: the state was found clean on the game thread. The flag is a plain field written once on the
    * game thread; a worker that does not see it yet takes the game thread's path, as with the map.
    */
   private static boolean pzoptCleanState(ActionState state) { // pzopt
      if (!pzopt.Ds.snapshotOn()) { // pzopt
         return pzoptCleanStates.get(state) == Boolean.TRUE; // pzopt
      } // pzopt
      return state != null && state.pzoptClean; // pzopt
   } // pzopt

   /** pzopt: postupdateClean, a frame worker: the current state and sub-states are safe and need no snapshot (known on the game thread). */
   public boolean pzoptCleanSafe() { // pzopt
      ActionState root = this.actionStateContainer.getRootState(); // pzopt
      if (root == null || !pzoptCleanState(root)) { // pzopt
         return false; // pzopt
      } // pzopt
      for (int i = 0; i < this.actionStateContainer.childStateCount(); i++) { // pzopt
         if (!pzoptCleanState(this.actionStateContainer.getChildStateAt(i))) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt
      return true; // pzopt
   } // pzopt

   /** pzopt: postupdateClean, a frame worker: pzoptSnapshot() of a context whose states have no snapshot operand (the map ends empty). */
   public void pzoptSnapshotClear() { // pzopt
      if (!this.pzoptSnapshot.isEmpty()) { // pzopt
         this.pzoptSnapshot.clear(); // pzopt
      } // pzopt
      this.pzoptDirectVariables = !this.actionStateContainer.hasStateVariables(); // pzopt
   } // pzopt

   private static boolean pzoptStateSafe(ActionState state) {
      Object[] known = pzopt.Ds.snapshotOn() ? state.pzoptLookups : pzoptStateLookups.get(state); // pzopt: dsSnapshot
      if (known != null) {
         return known != PZOPT_UNSAFE_STATE;
      }

      java.util.ArrayList<Object> lookups = new java.util.ArrayList<>();
      java.util.ArrayList<Object> allLookups = new java.util.ArrayList<>(); // devActionEvalCheck only
      boolean safe = true;

      for (int i = 0; safe && i < state.transitions.size(); i++) {
         ActionTransition transition = state.transitions.get(i);

         for (int c = 0; c < transition.conditions.size(); c++) {
            IActionCondition condition = transition.conditions.get(c);
            if (condition instanceof CharacterVariableCondition variableCondition) {
               Object lhs = variableCondition.pzoptLhsLookup();
               Object rhs = variableCondition.pzoptRhsLookup();
               if (lhs != null && (!pzopt.Config.ACTION_SNAPSHOT_FILTER || CharacterVariableCondition.pzoptNeedsSnapshot(lhs))) {
                  lookups.add(lhs); // pzopt: actionSnapshotFilter, only the operands that can be an impure callback
               }

               if (rhs != null && (!pzopt.Config.ACTION_SNAPSHOT_FILTER || CharacterVariableCondition.pzoptNeedsSnapshot(rhs))) {
                  lookups.add(rhs);
               }

               if (pzopt.Config.DEV_ACTION_EVAL_CHECK) {
                  if (lhs != null) {
                     allLookups.add(lhs);
                  }

                  if (rhs != null) {
                     allLookups.add(rhs);
                  }
               }
            } else if (!(condition instanceof zombie.characters.action.conditions.EventOccurred)
               && !(condition instanceof zombie.characters.action.conditions.EventNotOccurred)) {
               safe = false;
               break;
            }
         }
      }

      if (safe) {
         // pzopt: which operands name a variable an earlier operand of this state already names
         int[] duplicates = new int[lookups.size()];
         for (int i = 0; i < duplicates.length; i++) {
            duplicates[i] = -1;

            for (int j = 0; j < i; j++) {
               if (CharacterVariableCondition.pzoptSameVariable(lookups.get(j), lookups.get(i))) {
                  duplicates[i] = j;
                  break;
               }
            }
         }

         pzoptStateDuplicates.put(state, duplicates);
         state.pzoptDuplicates = duplicates; // pzopt: dsSnapshot
      }

      Object[] pzoptOps = safe ? lookups.toArray() : PZOPT_UNSAFE_STATE; // pzopt
      pzoptStateLookups.put(state, pzoptOps); // pzopt
      state.pzoptLookups = pzoptOps; // pzopt: dsSnapshot
      if (safe && lookups.isEmpty()) { // pzopt: postupdateClean, readable from the workers
         pzoptCleanStates.put(state, Boolean.TRUE); // pzopt
         state.pzoptClean = true; // pzopt: dsSnapshot
      } // pzopt
      if (pzopt.Config.DEV_ACTION_EVAL_CHECK && safe) {
         pzoptStateAllLookups.put(state, allLookups.toArray());
      }

      return safe;
   }

   /** Game thread, phase 2: apply the worker's evaluation (the transfer half of updateInternal); false = not evaluated this batch. */
   private boolean pzoptApplyEvaluated() {
      if (this.pzoptEvaluatedGeneration != pzopt.ActionEval.generation() || !pzopt.ActionEval.applying()) {
         return false;
      }

      this.pzoptEvaluatedGeneration = 0;
      if (pzopt.Config.DEV_ACTION_EVAL_CHECK) {
         if (this.pzoptCheckContainer == null) {
            this.pzoptCheckContainer = new ActionStateContainer();
         }

         this.pzoptCheckContainer.set(this.actionStateContainer);
         pzopt.ActionEval.enterSnapshot(this.pzoptSnapshot);
         try {
            this.pzoptCheckContainer.evaluateCurrentState(this);
         } finally {
            pzopt.ActionEval.exitSnapshot();
         }
         pzopt.ActionEval.checks++;
         if (!this.pzoptCheckContainer.equalTo(this.nextActionStateContainer)) {
            pzopt.ActionEval.mismatches++;
            if (pzopt.ActionEval.mismatches <= 20) {
               pzopt.Log.warn("devActionEvalCheck: " + this.getOwner() + " worker " + this.nextActionStateContainer.getRootState().getName()
                  + " vs game thread " + this.pzoptCheckContainer.getRootState().getName() + " (from " + this.actionStateContainer.getRootState().getName() + ")");
            }
         }
      }

      this.transferActionState(this.nextActionStateContainer);
      return true;
   }

   private final IAnimatable owner;
   private ActionGroup actionGroup;
   private final int actionStateHistoryMaxSize = 6;
   private final Stack<ActionState> actionStateHistory = new Stack<>();
   private final ActionStateContainer previousActionStateContainer = new ActionStateContainer();
   private final ActionStateContainer actionStateContainer = new ActionStateContainer();
   private final ActionStateContainer nextActionStateContainer = new ActionStateContainer();
   private boolean statesChanged;
   private final Set<IActionStateChanged> onStateChanged = new HashSet<>();
   private final ActionContextEvents occurredAnimEvents = new ActionContextEvents();
   private final PerformanceProfileProbe updateInternal = new PerformanceProfileProbe("ActionContext.update");
   private final PerformanceProfileProbe postUpdateInternal = new PerformanceProfileProbe("ActionContext.postUpdate");

   public ActionContext(IAnimatable owner) {
      this.owner = owner;
   }

   public IAnimatable getOwner() {
      return this.owner;
   }

   public void update() {
      pzopt.ActionEval.settle(this, pzopt.ActionEval.S_CONTEXT); // pzopt: f8-streamfix, never beside this context's own evaluation task
      AbstractPerformanceProfileProbe var1 = this.updateInternal.profile();

      try {
         this.updateInternal();
      } catch (Throwable var7) {
         if (var1 != null) {
            try {
               var1.close();
            } catch (Throwable var5) {
               var7.addSuppressed(var5);
            }
         }

         throw var7;
      }

      if (var1 != null) {
         var1.close();
      }

      var1 = this.postUpdateInternal.profile();

      try {
         this.postUpdateInternal();
      } catch (Throwable var6) {
         if (var1 != null) {
            try {
               var1.close();
            } catch (Throwable var4) {
               var6.addSuppressed(var4);
            }
         }

         throw var6;
      }

      if (var1 != null) {
         var1.close();
      }
   }

   private void updateInternal() {
      if (this.pzoptApplyEvaluated()) { // pzopt: actionEvalParallel, evaluated on a worker already
         return;
      }

      this.nextActionStateContainer.set(this.actionStateContainer);
      this.nextActionStateContainer.evaluateCurrentState(this);
      this.transferActionState(this.nextActionStateContainer);
   }

   private void transferActionState(ActionStateContainer nextActionStateContainer) {
      if (!this.actionStateContainer.equalTo(nextActionStateContainer)) {
         this.previousActionStateContainer.set(this.actionStateContainer);
         this.actionStateContainer.set(nextActionStateContainer);
         this.updateHistory(
            this.previousActionStateContainer.getRootState(),
            this.actionStateContainer.getRootState(),
            this.actionStateContainer.getTransitionUsedForThisState()
         );
         boolean rootStateChanged = this.previousActionStateContainer.getRootState() != nextActionStateContainer.getRootState();
         boolean subStatesChanged = !this.previousActionStateContainer.subStatesEqual(nextActionStateContainer);
         if (rootStateChanged) {
            DebugType.ActionSystem
               .trace(
                  "%s>  State changed from \"%s\" to \"%s\",", new Object[]{this.getOwner().getUID(), this.peekPreviousStateName(), this.getCurrentStateName()}
               );
            if (GameClient.client) {
               StateManager.exitState(this.owner, this.previousActionStateContainer.getRootState());
               StateManager.enterState(this.owner, this.actionStateContainer.getRootState());
            }
         }

         if (subStatesChanged) {
            for (int subStatei = 0; subStatei < this.previousActionStateContainer.childStateCount(); subStatei++) {
               ActionState oldSubState = this.previousActionStateContainer.getChildStateAt(subStatei);
               if (!nextActionStateContainer.hasChildState(oldSubState)) {
                  DebugType.ActionSystem.trace("%s> SubState exited. \"%s\"", new Object[]{this.getOwner().getUID(), oldSubState.getName()});
                  if (GameClient.client) {
                     StateManager.exitSubState(this.owner, oldSubState);
                  }
               }
            }

            for (int subStatei = 0; subStatei < nextActionStateContainer.childStateCount(); subStatei++) {
               ActionState nextSubState = nextActionStateContainer.getChildStateAt(subStatei);
               if (!this.previousActionStateContainer.hasChildState(nextSubState)) {
                  ActionState upperState = subStatei > 0 ? nextActionStateContainer.getChildStateAt(subStatei - 1) : nextActionStateContainer.getRootState();
                  DebugType.ActionSystem
                     .trace(
                        "%s> Transition passes. SubState \"%s\" added to parent state: \"%s\"",
                        new Object[]{this.getOwner().getUID(), nextSubState.getName(), upperState.getName()}
                     );
                  if (GameClient.client) {
                     StateManager.enterSubState(this.owner, nextSubState);
                  }
               }
            }
         }

         this.onStatesChanged();
      }
   }

   private void updateHistory(ActionState previousState, ActionState currentState, ActionTransition transitionUsed) {
      if (currentState == null) {
         DebugType.ActionSystem.error("Current state is null.");
      } else if (previousState != currentState) {
         if (previousState == null) {
            DebugType.ActionSystem.debugln("Previous state null. Resetting history. Entering state: %s", new Object[]{currentState.getName()});
            this.actionStateHistory.clear();
         } else {
            if (!this.actionStateHistory.isEmpty() && transitionUsed != null && transitionUsed.transitionOut) {
               ActionState previousStateInHistory = this.peekPreviousState();
               if (previousStateInHistory == currentState) {
                  this.popPreviousState();
                  DebugType.ActionSystem
                     .debugln("TransitionOut success. Returning from: %s to: %s", new Object[]{previousState.getName(), currentState.getName()});
                  return;
               }

               DebugType.ActionSystem
                  .error(
                     "TransitionOut mismatch. Previous state \"%s\" != inHistory \"%s\"",
                     new Object[]{currentState.getName(), previousStateInHistory.getName()}
                  );
               this.actionStateHistory.clear();
            }

            this.pushPreviousState(previousState);
         }
      }
   }

   private void postUpdateInternal() {
      this.clearActionContextEvents();
      this.invokeAnyStateChangedEvents();
      this.logCurrentState();
   }

   public ActionState peekNextState() {
      return this.actionStateContainer.peekNextState(this);
   }

   public boolean canTransitionToState(String stateName) {
      return this.canTransitionToState(stateName, true);
   }

   public boolean canTransitionToState(String stateName, boolean allowSubState) {
      return this.actionStateContainer.canTransitionToState(this.getGroup(), stateName, allowSubState);
   }

   public void setPlaybackStateSnapshot(ActionStateSnapshot snapshot) {
      pzopt.ActionEval.settle(this, pzopt.ActionEval.S_CONTEXT); // pzopt: f8-streamfix, the clear below raced with an evaluation task of this context
      this.nextActionStateContainer.clear();
      this.nextActionStateContainer.setPlaybackStateSnapshot(this, snapshot);
      this.transferActionState(this.nextActionStateContainer);
   }

   public ActionStateSnapshot getPlaybackStateSnapshot() {
      return this.actionStateContainer.getPlaybackStateSnapshot();
   }

   public void setCurrentState(ActionState nextState) {
      pzopt.ActionEval.settle(this, pzopt.ActionEval.S_CONTEXT); // pzopt: f8-streamfix, the clear below raced with an evaluation task of this context (setGroup: resetForReuse)
      this.nextActionStateContainer.clear();
      if (pzopt.ActionEval.RACE) { // pzopt: devStreamRace (gtw-lateapply), a task held over this write evaluates the cleared container now (the 2026-10 NPE)
         pzopt.ActionEval.raceGap(this); // pzopt
      } // pzopt
      this.nextActionStateContainer.setCurrentState(nextState, null);
      this.transferActionState(this.nextActionStateContainer);
   }

   private void onStatesChanged() {
      this.statesChanged = true;
   }

   public void logCurrentState() {
      if (this.owner.isAnimationRecorderActive()) {
         this.owner
            .getAnimationRecorder()
            .logActionState(this.actionGroup, this.actionStateContainer.getRootState(), this.actionStateContainer.getChildStates());
         this.owner
            .getAnimationRecorder()
            .logVariable("actionStateHistory", PZArrayUtil.arrayToString(this.actionStateHistory, ActionState::getName, "", "", ";"));
      }
   }

   private void invokeAnyStateChangedEvents() {
      if (this.statesChanged) {
         this.statesChanged = false;
         pzopt.ZombTiming.add(pzopt.ZombTiming.X2, 1L); // pzopt: zombie redesign census, state changes a frame

         for (IActionStateChanged callback : this.onStateChanged) {
            callback.actionStateChanged(this);
         }

         if (this.owner instanceof IsoZombie isoZombie) {
            isoZombie.getNetworkCharacterAI().extraUpdate();
         }
      }
   }

   public void clearActionContextEvents() {
      pzopt.ActionEval.settle(this, pzopt.ActionEval.S_EVENT); // pzopt: f8-streamfix, the events an evaluation task of this context reads
      this.occurredAnimEvents.clear();
   }

   public ActionState getCurrentState() {
      return this.actionStateContainer.getRootState();
   }

   public void setGroup(ActionGroup group) {
      this.actionGroup = group;
      this.setDefaultState();
   }

   public ActionGroup getGroup() {
      return this.actionGroup;
   }

   public void setDefaultState() {
      this.setCurrentState(this.actionGroup.getInitialState());
   }

   public void reportEvent(String event) {
      this.reportEvent(null, event);
   }

   public void reportEvent(String state, String event) {
      pzopt.ActionEval.settle(this, pzopt.ActionEval.S_EVENT); // pzopt: f8-streamfix, the events an evaluation task of this context reads (and its fused update clears)
      this.occurredAnimEvents.add(event, state);
      if (state == null && GameClient.client && this.owner instanceof IsoPlayer player && player.isLocalPlayer()) {
         player.getNetworkCharacterAI().getState().reportEvent(state, event);
      }
   }

   public ActionState getChildStateAt(int idx) {
      return this.actionStateContainer.getChildStateAt(idx);
   }

   public boolean hasChildStates() {
      return this.actionStateContainer.hasChildStates();
   }

   public int childStateCount() {
      return this.actionStateContainer.childStateCount();
   }

   private List<ActionState> getChildStates() {
      return this.actionStateContainer.getChildStates();
   }

   public void visitChildStates(Consumer<ActionState> visitor) {
      PZArrayUtil.forEach(this.getChildStates(), visitor);
   }

   public <E> List<E> getChildStates(Function<ActionState, E> converter) {
      return PZArrayUtil.listConvert(this.getChildStates(), converter);
   }

   public <E> List<E> getChildStates(List<E> dest, Function<ActionState, E> converter) {
      return PZArrayUtil.listConvert(this.getChildStates(), dest, converter);
   }

   public <E, T1> List<E> getChildStates(List<E> dest, T1 v1, IListConverter1Param<ActionState, E, T1> converter) {
      return PZArrayUtil.listConvert(this.getChildStates(), dest, v1, converter);
   }

   public String getCurrentStateName() {
      return this.actionStateContainer.getRootState() != null ? this.actionStateContainer.getCurrentStateName() : this.actionGroup.getDefaultState().getName();
   }

   public String peekPreviousStateName() {
      return this.getStateNameOrDefault(this.peekPreviousState());
   }

   public ActionState popPreviousState() {
      return !this.actionStateHistory.isEmpty() ? this.actionStateHistory.pop() : null;
   }

   public ActionState peekPreviousState() {
      return !this.actionStateHistory.isEmpty() ? this.actionStateHistory.peek() : null;
   }

   private void pushPreviousState(ActionState currentState) {
      if (currentState != null && this.peekPreviousState() != currentState) {
         this.actionStateHistory.push(currentState);
      }

      while (this.actionStateHistory.size() >= 6) {
         this.actionStateHistory.removeFirst();
      }
   }

   private String getStateNameOrDefault(ActionState previousState) {
      return previousState != null ? previousState.getName() : this.actionGroup.getDefaultState().getName();
   }

   public boolean hasEventOccurred(String eventName) {
      return this.hasEventOccurred(eventName, null);
   }

   public boolean hasEventOccurred(String eventName, String stateName) {
      return this.occurredAnimEvents.contains(eventName, stateName);
   }

   /** pzopt: B175, clearEvent of the three ActiveAnim events under one hold of their lock (the monitor of occurredAnimEvents, which clearEvent is synchronized on). */
   public void pzoptBr175ClearActiveAnim() { // pzopt: B175
      synchronized (this.occurredAnimEvents) { // pzopt
         this.occurredAnimEvents.clearEvent("ActiveAnimFinished"); // pzopt
         this.occurredAnimEvents.clearEvent("ActiveAnimFinishing"); // pzopt
         this.occurredAnimEvents.clearEvent("ActiveAnimLooped"); // pzopt
      } // pzopt
   } // pzopt

   public void clearEvent(String eventName) {
      this.occurredAnimEvents.clearEvent(eventName);
   }

   public void getEvents(HashMap<String, String> events) {
      this.occurredAnimEvents.get(events);
   }

   public IAnimationVariableSlot getVariable(AnimationVariableHandle handle) {
      return this.actionStateContainer.getVariable(handle);
   }

   public boolean hasStateVariables() {
      return this.actionStateContainer.hasStateVariables();
   }

   public void addOnStateChanged(IActionStateChanged callback) {
      this.onStateChanged.add(callback);
   }

   static {
      Factory factory = new Factory();
      IActionCondition.registerFactory("isTrue", factory);
      IActionCondition.registerFactory("isFalse", factory);
      IActionCondition.registerFactory("compare", factory);
      IActionCondition.registerFactory("gtr", factory);
      IActionCondition.registerFactory("less", factory);
      IActionCondition.registerFactory("equals", factory);
      IActionCondition.registerFactory("lessEqual", factory);
      IActionCondition.registerFactory("gtrEqual", factory);
      IActionCondition.registerFactory("notEquals", factory);
      IActionCondition.registerFactory("eventOccurred", new zombie.characters.action.conditions.EventOccurred.Factory());
      IActionCondition.registerFactory("eventNotOccurred", new zombie.characters.action.conditions.EventNotOccurred.Factory());
      IActionCondition.registerFactory("lua", new zombie.characters.action.conditions.LuaCall.Factory());
   }
}
