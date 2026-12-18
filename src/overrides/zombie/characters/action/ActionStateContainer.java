package zombie.characters.action;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import zombie.core.profiling.AbstractPerformanceProfileProbe;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.skinnedmodel.advancedanimation.AnimationVariableHandle;
import zombie.core.skinnedmodel.advancedanimation.IAnimationVariableSlot;
import zombie.debug.DebugType;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public final class ActionStateContainer {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.characters.action.ActionStateContainer"); // pzopt
   }

   private ActionState currentState;
   private final ArrayList<ActionState> childStates = new ArrayList<>();
   private ActionTransition transitionUsedForThisState;
   private final PerformanceProfileProbe evaluateCurrentStateTransitions = new PerformanceProfileProbe("ActionStateContainer.evaluateCurrentStateTransitions");
   private final PerformanceProfileProbe evaluateSubStateTransitions = new PerformanceProfileProbe("ActionStateContainer.evaluateSubStateTransitions");

   public void evaluateCurrentState(ActionContext actionContext) {
      if (this.currentState != null) {
         try (AbstractPerformanceProfileProbe var2 = this.evaluateCurrentStateTransitions.profile()) {
            this.evaluateCurrentStateTransitions(actionContext);
         }

         try (AbstractPerformanceProfileProbe var9 = this.evaluateSubStateTransitions.profile()) {
            this.evaluateSubStateTransitions(actionContext);
         }
      }
   }

   public ActionState peekNextState(ActionContext actionContext) {
      ActionState result = null;
      ActionGroup actionGroup = actionContext.getGroup();

      for (int i = 0; i < this.currentState.transitions.size(); i++) {
         ActionTransition nextTransition = this.currentState.transitions.get(i);
         String transitionTo = this.getTransitionTo(actionContext, nextTransition);
         if (!StringUtils.isNullOrWhitespace(transitionTo) && nextTransition.passes(actionContext, this.currentState)) {
            ActionState nextState = actionGroup.findState(transitionTo);
            if (nextState != null && !this.hasChildState(nextState) && (!nextTransition.asSubstate || this.currentStateSupportsChildState(nextState))) {
               result = nextState;
               break;
            }
         }
      }

      for (int subStateIdx = 0; subStateIdx < this.childStateCount(); subStateIdx++) {
         ActionState nextState = null;
         ActionState subState = this.getChildStateAt(subStateIdx);

         for (int transIdx = 0; transIdx < subState.transitions.size(); transIdx++) {
            ActionTransition subTransition = subState.transitions.get(transIdx);
            if (subTransition.passes(actionContext, subState)) {
               if (subTransition.transitionOut) {
                  break;
               }

               String transitionTo = this.getTransitionTo(actionContext, subTransition);
               if (!StringUtils.isNullOrWhitespace(transitionTo)) {
                  ActionState nextSubState = actionGroup.findState(transitionTo);
                  if (nextSubState != null && !this.hasChildState(nextSubState)) {
                     if (this.currentStateSupportsChildState(nextSubState)) {
                        break;
                     }

                     if (subTransition.forceParent) {
                        nextState = nextSubState;
                        break;
                     }
                  }
               }
            }
         }

         if (nextState != this.currentState && nextState != null) {
            result = nextState;
         }
      }

      return result;
   }

   private String getTransitionTo(ActionContext actionContext, ActionTransition transition) {
      return transition.transitionOut ? actionContext.peekPreviousStateName() : transition.transitionTo;
   }

   private void evaluateCurrentStateTransitions(ActionContext actionContext) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L25)) { // pzopt: loops=L25
         this.pzoptCurrentStateTransitions(actionContext); // pzopt: loops=L25
         return; // pzopt: loops=L25
      } // pzopt: loops=L25
      for (int i = 0; i < this.currentState.transitions.size(); i++) {
         ActionTransition nextTransition = this.currentState.transitions.get(i);
         if (!nextTransition.asSubstate) {
            String transitionTo = this.getTransitionTo(actionContext, nextTransition);
            if (StringUtils.isNullOrWhitespace(transitionTo)) {
               DebugType.ActionSystem.warn("%s> Transition's target state not specified: \"%s\"", actionContext.getOwner().getUID(), transitionTo);
            } else if (nextTransition.passes(actionContext, this.currentState)) {
               ActionState nextState = actionContext.getGroup().findState(transitionTo);
               if (nextState != null) {
                  this.setCurrentState(nextState, nextTransition);
                  break;
               }

               DebugType.ActionSystem.warn("%s> Transition's target state not found: \"%s\"", actionContext.getOwner().getUID(), transitionTo);
            }
         }
      }

      for (int i = 0; i < this.currentState.transitions.size(); i++) {
         ActionTransition nextTransition = this.currentState.transitions.get(i);
         if (nextTransition.asSubstate) {
            String transitionTo = this.getTransitionTo(actionContext, nextTransition);
            if (StringUtils.isNullOrWhitespace(transitionTo)) {
               DebugType.ActionSystem.warn("%s> Transition's target state not specified: \"%s\"", actionContext.getOwner().getUID(), transitionTo);
            } else if (nextTransition.passes(actionContext, this.currentState)) {
               ActionState nextSubState = actionContext.getGroup().findState(transitionTo);
               if (nextSubState == null) {
                  DebugType.ActionSystem.warn("%s> Transition's target state not found: \"%s\"", actionContext.getOwner().getUID(), transitionTo);
               } else {
                  this.tryInsertChildState(actionContext, nextSubState);
               }
            }
         }
      }
   }

   /** pzopt: loops=L25, no target name at all; the first character settles it for every real name. */
   private static boolean pzoptBlank(String s) { // pzopt: loops=L25
      if (s != null && !s.isEmpty()) { // pzopt: loops=L25
         char c = s.charAt(0); // pzopt: loops=L25
         if (c > ' ' && c < 127) { // pzopt: loops=L25
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L25, !StringUtils.isNullOrWhitespace(s)); // pzopt: devLoopCheck
            return false; // pzopt: loops=L25
         } // pzopt: loops=L25
      } // pzopt: loops=L25
      return StringUtils.isNullOrWhitespace(s); // pzopt: loops=L25
   } // pzopt: loops=L25

   /** pzopt: loops=L25, the game's two walks over the state's transitions; the second one only when the first saw a sub-state transition. */
   private void pzoptCurrentStateTransitions(ActionContext actionContext) { // pzopt: loops=L25
      boolean subs = false; // pzopt: loops=L25
      ActionState state = this.currentState; // pzopt: loops=L25
      for (int i = 0; i < state.transitions.size(); i++) { // pzopt: loops=L25
         ActionTransition nextTransition = state.transitions.get(i); // pzopt: loops=L25
         if (nextTransition.asSubstate) { // pzopt: loops=L25
            subs = true; // pzopt: loops=L25
            continue; // pzopt: loops=L25
         } // pzopt: loops=L25
         String transitionTo = this.getTransitionTo(actionContext, nextTransition); // pzopt: loops=L25
         if (pzoptBlank(transitionTo)) { // pzopt: loops=L25
            DebugType.ActionSystem.warn("%s> Transition's target state not specified: \"%s\"", actionContext.getOwner().getUID(), transitionTo); // pzopt: loops=L25
         } else if (nextTransition.passes(actionContext, state)) { // pzopt: loops=L25
            ActionState nextState = actionContext.getGroup().findState(transitionTo); // pzopt: loops=L25
            if (nextState != null) { // pzopt: loops=L25
               this.setCurrentState(nextState, nextTransition); // pzopt: loops=L25
               subs = true; // another state's transitions: looked at // pzopt: loops=L25
               break; // pzopt: loops=L25
            } // pzopt: loops=L25
            DebugType.ActionSystem.warn("%s> Transition's target state not found: \"%s\"", actionContext.getOwner().getUID(), transitionTo); // pzopt: loops=L25
         } // pzopt: loops=L25
      } // pzopt: loops=L25
      if (!subs) { // pzopt: loops=L25
         if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck, the second walk would have met nothing
            boolean none = state == this.currentState; // pzopt: devLoopCheck
            for (int i = 0; i < state.transitions.size(); i++) none &= !state.transitions.get(i).asSubstate; // pzopt: devLoopCheck
            pzopt.LoopCheck.count(pzopt.LoopAb.I_L25, none); // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
         return; // pzopt: loops=L25
      } // pzopt: loops=L25
      state = this.currentState; // pzopt: loops=L25
      for (int i = 0; i < state.transitions.size(); i++) { // pzopt: loops=L25
         ActionTransition nextTransition = state.transitions.get(i); // pzopt: loops=L25
         if (!nextTransition.asSubstate) { // pzopt: loops=L25
            continue; // pzopt: loops=L25
         } // pzopt: loops=L25
         String transitionTo = this.getTransitionTo(actionContext, nextTransition); // pzopt: loops=L25
         if (pzoptBlank(transitionTo)) { // pzopt: loops=L25
            DebugType.ActionSystem.warn("%s> Transition's target state not specified: \"%s\"", actionContext.getOwner().getUID(), transitionTo); // pzopt: loops=L25
         } else if (nextTransition.passes(actionContext, state)) { // pzopt: loops=L25
            ActionState nextSubState = actionContext.getGroup().findState(transitionTo); // pzopt: loops=L25
            if (nextSubState == null) { // pzopt: loops=L25
               DebugType.ActionSystem.warn("%s> Transition's target state not found: \"%s\"", actionContext.getOwner().getUID(), transitionTo); // pzopt: loops=L25
            } else { // pzopt: loops=L25
               this.tryInsertChildState(actionContext, nextSubState); // pzopt: loops=L25
            } // pzopt: loops=L25
         } // pzopt: loops=L25
      } // pzopt: loops=L25
   } // pzopt: loops=L25

   private void evaluateSubStateTransitions(ActionContext actionContext) {
      for (int subStateIdx = 0; subStateIdx < this.childStateCount(); subStateIdx++) {
         ActionState nextState = null;
         ActionState subState = this.getChildStateAt(subStateIdx);

         for (int transIdx = 0; transIdx < subState.transitions.size(); transIdx++) {
            ActionTransition subTransition = subState.transitions.get(transIdx);
            if (subTransition.passes(actionContext, subState)) {
               if (subTransition.transitionOut) {
                  this.removeChildStateAt(subStateIdx);
                  subStateIdx--;
                  break;
               }

               if (!StringUtils.isNullOrWhitespace(subTransition.transitionTo)) {
                  ActionState nextSubState = actionContext.getGroup().findState(subTransition.transitionTo);
                  if (nextSubState == null) {
                     DebugType.ActionSystem
                        .warn("%s> Transition's target state not found: \"%s\"", actionContext.getOwner().getUID(), subTransition.transitionTo);
                  } else if (!this.hasChildState(nextSubState)) {
                     if (this.currentStateSupportsChildState(nextSubState)) {
                        ActionState previousSubState = this.childStates.set(subStateIdx, nextSubState);
                        DebugType.ActionSystem
                           .trace(
                              "%s> Transition passes. SubState \"%s\" replaced with: \"%s\"",
                              actionContext.getOwner().getUID(),
                              previousSubState.getName(),
                              subTransition.transitionTo
                           );
                        break;
                     }

                     if (subTransition.forceParent) {
                        nextState = nextSubState;
                        break;
                     }
                  }
               }
            }
         }

         if (nextState != this.currentState && nextState != null) {
            this.setCurrentState(nextState, null);
         }
      }
   }

   public boolean canTransitionToState(ActionGroup actionGroup, String stateName) {
      return this.canTransitionToState(actionGroup, stateName, true);
   }

   public boolean canTransitionToState(ActionGroup actionGroup, String stateName, boolean allowSubState) {
      ActionState nextState = actionGroup.findState(stateName);
      if (nextState == null) {
         return false;
      }

      for (int i = 0; i < this.currentState.transitions.size(); i++) {
         ActionTransition nextTransition = this.currentState.transitions.get(i);
         if (StringUtils.equalsIgnoreCase(stateName, nextTransition.transitionTo)) {
            return true;
         }
      }

      if (!allowSubState) {
         return false;
      }

      if (!this.currentStateSupportsChildState(nextState)) {
         return false;
      }

      for (int subStateIdx = 0; subStateIdx < this.childStateCount(); subStateIdx++) {
         ActionState subState = this.getChildStateAt(subStateIdx);

         for (int transIdx = 0; transIdx < subState.transitions.size(); transIdx++) {
            ActionTransition subTransition = subState.transitions.get(transIdx);
            if (!subTransition.transitionOut && StringUtils.equalsIgnoreCase(stateName, subTransition.transitionTo)) {
               return true;
            }
         }
      }

      return false;
   }

   protected boolean currentStateSupportsChildState(ActionState child) {
      return this.currentState != null && this.currentState.canHaveSubState(child);
   }

   public boolean hasChildState(ActionState child) {
      int indexOf = this.indexOfChildState(state -> state == child);
      return indexOf > -1;
   }

   public void setPlaybackStateSnapshot(ActionContext actionContext, ActionStateSnapshot snapshot) {
      ActionGroup actionGroup = actionContext.getGroup();
      if (actionGroup != null) {
         if (snapshot.stateName == null) {
            DebugType.General.warn("Snapshot not valid. Missing root state name.");
         } else {
            ActionState rootState = actionGroup.findState(snapshot.stateName);
            this.setCurrentState(rootState, null);
            if (PZArrayUtil.isNullOrEmpty(snapshot.childStateNames)) {
               while (this.childStateCount() > 0) {
                  this.removeChildStateAt(0);
               }
            } else {
               for (int i = 0; i < this.childStateCount(); i++) {
                  String childName = this.getChildStateAt(i).getName();
                  boolean childExists = StringUtils.contains(snapshot.childStateNames, childName, StringUtils::equalsIgnoreCase);
                  if (!childExists) {
                     this.removeChildStateAt(i);
                     i--;
                  }
               }

               for (int i = 0; i < snapshot.childStateNames.length; i++) {
                  String childName = snapshot.childStateNames[i];
                  ActionState childState = actionGroup.findState(childName);
                  this.tryAddChildState(childState);
               }
            }
         }
      }
   }

   public ActionStateSnapshot getPlaybackStateSnapshot() {
      if (this.currentState == null) {
         return null;
      }

      ActionStateSnapshot snapshot = new ActionStateSnapshot();
      snapshot.stateName = this.currentState.getName();
      snapshot.childStateNames = new String[this.childStates.size()];

      for (int i = 0; i < snapshot.childStateNames.length; i++) {
         snapshot.childStateNames[i] = this.childStates.get(i).getName();
      }

      return snapshot;
   }

   public boolean setCurrentState(ActionState nextState, ActionTransition transitionUsed) {
      if (nextState == this.currentState) {
         return false;
      }

      this.currentState = nextState;
      this.transitionUsedForThisState = transitionUsed;

      for (int i = 0; i < this.childStates.size(); i++) {
         ActionState subState = this.childStates.get(i);
         if (!this.currentState.canHaveSubState(subState)) {
            this.removeChildStateAt(i);
            i--;
         }
      }

      return true;
   }

   private boolean tryAddChildState(ActionState nextState) {
      if (this.hasChildState(nextState)) {
         return false;
      }

      this.childStates.add(nextState);
      return true;
   }

   private boolean tryInsertChildState(ActionContext actionContext, ActionState nextState) {
      if (this.hasChildState(nextState)) {
         return false;
      }

      if (!this.currentStateSupportsChildState(nextState)) {
         DebugType.ActionSystem
            .trace(
               "%s> Transition's target state \"%s\" not supported by parent: \"%s\"",
               actionContext.getOwner().getUID(),
               nextState.getName(),
               this.currentState.getName()
            );
         return false;
      }

      int insertAt = -1;
      ActionState upperState = this.currentState;

      for (int i = 0; i < this.childStates.size(); i++) {
         ActionState lowerState = this.childStates.get(i);
         if (nextState.canHaveSubState(lowerState)) {
            insertAt = i;
            break;
         }

         upperState = lowerState;
         if (!upperState.canHaveSubState(nextState)) {
            DebugType.ActionSystem
               .trace(
                  "%s> Transition's target state \"%s\" not supported by parent: \"%s\"",
                  actionContext.getOwner().getUID(),
                  nextState.getName(),
                  upperState.getName()
               );
            return false;
         }
      }

      if (insertAt > -1) {
         this.childStates.add(insertAt, nextState);
      } else {
         this.childStates.add(nextState);
      }

      return true;
   }

   public void removeChildStateAt(int subStateIdx) {
      this.childStates.remove(subStateIdx);
   }

   public ActionState getRootState() {
      return this.currentState;
   }

   public boolean hasChildStates() {
      return this.childStateCount() > 0;
   }

   public int childStateCount() {
      return this.childStates.size();
   }

   public void foreachChildState(Consumer<ActionState> consumer) {
      for (int i = 0; i < this.childStateCount(); i++) {
         ActionState child = this.getChildStateAt(i);
         consumer.accept(child);
      }
   }

   public int indexOfChildState(Predicate<ActionState> predicate) {
      int indexOf = -1;

      for (int i = 0; i < this.childStateCount(); i++) {
         ActionState child = this.getChildStateAt(i);
         if (predicate.test(child)) {
            indexOf = i;
            break;
         }
      }

      return indexOf;
   }

   public ActionState getChildStateAt(int idx) {
      if (idx >= 0 && idx < this.childStateCount()) {
         return this.childStates.get(idx);
      } else {
         throw new IndexOutOfBoundsException(String.format("Index %d out of bounds. childCount: %d", idx, this.childStateCount()));
      }
   }

   public List<ActionState> getChildStates() {
      return this.childStates;
   }

   public String getCurrentStateName() {
      return this.currentState == null ? null : this.currentState.getName();
   }

   public IAnimationVariableSlot getVariable(AnimationVariableHandle handle) {
      for (int i = this.childStates.size() - 1; i >= 0; i--) {
         ActionState childState = this.childStates.get(i);
         IAnimationVariableSlot childSlot = childState.getVariable(handle);
         if (childSlot != null) {
            return childSlot;
         }
      }

      ActionState currentState = this.getRootState();
      return currentState == null ? null : currentState.getVariable(handle);
   }

   public boolean hasStateVariables() {
      for (int i = this.childStates.size() - 1; i >= 0; i--) {
         ActionState childState = this.childStates.get(i);
         if (childState.hasStateVariables()) {
            return true;
         }
      }

      ActionState currentState = this.getRootState();
      return currentState == null ? false : currentState.hasStateVariables();
   }

   public void set(ActionStateContainer actionStateContainer) {
      this.currentState = actionStateContainer.currentState;
      this.transitionUsedForThisState = actionStateContainer.transitionUsedForThisState;
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_J6)) { // pzopt: loops=J6, PZArrayUtil.copy with the identity cloner written out: clear, then add(get(i)) with the size read every step
         ArrayList<ActionState> pzoptTarget = this.childStates; // pzopt: loops=J6
         ArrayList<ActionState> pzoptSource = actionStateContainer.childStates; // pzopt: loops=J6
         if (pzoptTarget != pzoptSource) { // pzopt: loops=J6
            pzoptTarget.clear(); // pzopt: loops=J6
            for (int pzoptI = 0; pzoptI < pzoptSource.size(); pzoptI++) pzoptTarget.add(pzoptSource.get(pzoptI)); // pzopt: loops=J6
         } // pzopt: loops=J6
         return; // pzopt: loops=J6
      } // pzopt: loops=J6
      PZArrayUtil.copy(this.childStates, actionStateContainer.childStates);
   }

   public void clear() {
      this.currentState = null;
      this.transitionUsedForThisState = null;
      this.childStates.clear();
   }

   public boolean equalTo(ActionStateContainer rhs) {
      return this.currentState == rhs.currentState && this.subStatesEqual(rhs);
   }

   public boolean subStatesEqual(ActionStateContainer rhs) {
      boolean pzoptOwn = pzopt.LoopAb.on(pzopt.LoopAb.I_J7); // pzopt: loops=J7
      if (pzoptOwn && !pzopt.LoopCheck.ON) return this.pzoptSubStatesEqual(rhs); // pzopt: loops=J7
      boolean pzoptSame = PZArrayUtil.sequenceEqual(this.childStates, rhs.childStates, PZArrayUtil.Comparators::referencesEqual); // pzopt: loops=J7, kept for the check
      if (pzoptOwn) pzopt.LoopCheck.count(pzopt.LoopAb.I_J7, pzoptSame == this.pzoptSubStatesEqual(rhs)); // pzopt: devLoopCheck
      return pzoptSame; // pzopt: loops=J7
   }

   /** pzopt: loops=J7, PZArrayUtil.sequenceEqual with Comparators.referencesEqual written out: same sizes, then == pair by pair. */
   private boolean pzoptSubStatesEqual(ActionStateContainer rhs) { // pzopt: loops=J7
      ArrayList<ActionState> a = this.childStates; // pzopt: loops=J7
      ArrayList<ActionState> b = rhs.childStates; // pzopt: loops=J7
      if (a.size() != b.size()) return false; // pzopt: loops=J7
      for (int i = 0, n = a.size(); i < n; i++) { // pzopt: loops=J7
         if (a.get(i) != b.get(i)) return false; // pzopt: loops=J7
      } // pzopt: loops=J7
      return true; // pzopt: loops=J7
   } // pzopt: loops=J7

   public ActionTransition getTransitionUsedForThisState() {
      return this.transitionUsedForThisState;
   }
}
