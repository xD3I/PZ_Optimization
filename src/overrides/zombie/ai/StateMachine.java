package zombie.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.Lua.LuaEventManager;
import zombie.ai.states.StateManager;
import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.network.GameClient;
import zombie.util.Lambda;
import zombie.util.list.PZArrayUtil;

public final class StateMachine {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.ai.StateMachine"); // pzopt
   }

   private boolean isLocked;
   public int activeStateChanged;
   private State currentState;
   private State previousState;
   private final IsoGameCharacter owner;
   private final List<StateMachine.SubstateSlot> subStates = new ArrayList<>();

   public StateMachine(IsoGameCharacter owner) {
      this.owner = owner;
   }

   public void changeState(State newState, Iterable<State> subStates, boolean restart) {
      if (pzopt.ZombieLate.held() && this.owner instanceof zombie.characters.IsoZombie pzoptZ) { // pzopt: zombieLateApply (f8-zomb3), a held zombie's state change waits for its apply
         pzopt.ZombieLate.touch(pzoptZ, pzopt.ZombieLate.R_STATE); // pzopt
      } // pzopt
      pzopt.ActionEval.settle(this.owner, pzopt.ActionEval.S_STATE); // pzopt: f8-streamfix, a zombie's state changes after its evaluation task (stock order)
      if (this.isLocked) {
         DebugType.Action.warn("StateMachine is locked. Cannot change state to: %s", new Object[]{newState});
      } else {
         this.changeRootState(newState, restart);
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_J3)) { // pzopt: loops=J3
            this.pzoptChangeSubstates(subStates); // pzopt: loops=J3
            return; // pzopt: loops=J3
         } // pzopt: loops=J3
         PZArrayUtil.forEach(this.subStates, subStateSlot -> subStateSlot.shouldBeActive = false);
         PZArrayUtil.forEach(subStates, Lambda.consumer(this, (subState, lThis) -> {
            if (subState != null) {
               lThis.ensureSubstateActive(subState);
            }
         }));
         Lambda.forEachFrom(PZArrayUtil::forEach, this.subStates, this, (subStateSlot, lThis) -> {
            if (!subStateSlot.shouldBeActive && !subStateSlot.isEmpty()) {
               lThis.removeSubstate(subStateSlot);
            }
         });
      }
   }

   /**
    * pzopt: loops=J3, changeState's three walks as PZArrayUtil.forEach makes them (the count read once at each walk's start, get(i)),
    * without the pooled Lambda.consumer / Lambda.forEachFrom captures and the shared helper's megamorphic consumer. The Iterable
    * of new substates is walked as PZArrayUtil.forEach(Iterable) does: by index when it is a List, else by its iterator.
    */
   private void pzoptChangeSubstates(Iterable<State> subStates) { // pzopt: loops=J3
      List<StateMachine.SubstateSlot> slots = this.subStates; // pzopt: loops=J3
      for (int i = 0, n = slots.size(); i < n; i++) { // pzopt: loops=J3
         slots.get(i).shouldBeActive = false; // pzopt: loops=J3
      } // pzopt: loops=J3
      if (subStates instanceof List<State> list) { // pzopt: loops=J3
         for (int i = 0, n = list.size(); i < n; i++) { // pzopt: loops=J3
            State subState = list.get(i); // pzopt: loops=J3
            if (subState != null) this.ensureSubstateActive(subState); // pzopt: loops=J3
         } // pzopt: loops=J3
      } else if (subStates != null) { // pzopt: loops=J3
         for (State subState : subStates) { // pzopt: loops=J3
            if (subState != null) this.ensureSubstateActive(subState); // pzopt: loops=J3
         } // pzopt: loops=J3
      } // pzopt: loops=J3
      for (int i = 0, n = slots.size(); i < n; i++) { // pzopt: loops=J3
         StateMachine.SubstateSlot slot = slots.get(i); // pzopt: loops=J3
         if (!slot.shouldBeActive && !slot.isEmpty()) this.removeSubstate(slot); // pzopt: loops=J3
      } // pzopt: loops=J3
   } // pzopt: loops=J3

   private void changeRootState(State newState, boolean restart) {
      if (this.currentState == newState) {
         if (restart) {
            this.stateEnter(this.currentState);
         }
      } else {
         State previousState = this.currentState;
         if (previousState != null) {
            this.stateExit(previousState);
         }

         this.previousState = previousState;
         this.currentState = newState;
         if (newState != null) {
            this.stateEnter(newState);
         }

         LuaEventManager.triggerEvent("OnAIStateChange", this.getOwner(), this.currentState, this.previousState);
      }
   }

   private void ensureSubstateActive(State subState) {
      if (subState != this.currentState) {
         StateMachine.SubstateSlot existingSlot = this.getExistingSlot(subState);
         if (existingSlot != null) {
            existingSlot.shouldBeActive = true;
         } else {
            StateMachine.SubstateSlot emptySlot = pzopt.LoopAb.on(pzopt.LoopAb.I_J3) ? this.pzoptFirstEmpty() : (StateMachine.SubstateSlot)PZArrayUtil.find(this.subStates, StateMachine.SubstateSlot::isEmpty); // pzopt: loops=J3
            if (emptySlot != null) {
               emptySlot.setState(subState);
               emptySlot.shouldBeActive = true;
            } else {
               StateMachine.SubstateSlot newSlot = new StateMachine.SubstateSlot(subState);
               this.subStates.add(newSlot);
            }

            this.stateEnter(subState);
         }
      }
   }

   private StateMachine.SubstateSlot getExistingSlot(State subState) {
      boolean pzoptOwn = pzopt.LoopAb.on(pzopt.LoopAb.I_J3); // pzopt: loops=J3
      if (pzoptOwn && !pzopt.LoopCheck.ON) return this.pzoptExistingSlot(subState); // pzopt: loops=J3
      StateMachine.SubstateSlot pzoptFound = (StateMachine.SubstateSlot)PZArrayUtil.find(this.subStates, Lambda.predicate(subState, (s, lSubState) -> s.getState() == lSubState)); // pzopt: loops=J3, kept for the check
      if (pzoptOwn) pzopt.LoopCheck.count(pzopt.LoopAb.I_J3, pzoptFound == this.pzoptExistingSlot(subState)); // pzopt: devLoopCheck
      return pzoptFound; // pzopt: loops=J3
   }

   /** pzopt: loops=J3, PZArrayUtil.indexOf(List, Predicate)'s walk (the size read every step) for the slot holding the state. */
   private StateMachine.SubstateSlot pzoptExistingSlot(State subState) { // pzopt: loops=J3
      for (int i = 0; i < this.subStates.size(); i++) { // pzopt: loops=J3
         StateMachine.SubstateSlot slot = this.subStates.get(i); // pzopt: loops=J3
         if (slot.getState() == subState) return slot; // pzopt: loops=J3
      } // pzopt: loops=J3
      return null; // pzopt: loops=J3
   } // pzopt: loops=J3

   /** pzopt: loops=J3, the same walk for the first empty slot. */
   private StateMachine.SubstateSlot pzoptFirstEmpty() { // pzopt: loops=J3
      for (int i = 0; i < this.subStates.size(); i++) { // pzopt: loops=J3
         StateMachine.SubstateSlot slot = this.subStates.get(i); // pzopt: loops=J3
         if (slot.isEmpty()) return slot; // pzopt: loops=J3
      } // pzopt: loops=J3
      return null; // pzopt: loops=J3
   } // pzopt: loops=J3

   private void removeSubstate(State substate) {
      StateMachine.SubstateSlot slot = this.getExistingSlot(substate);
      if (slot != null) {
         this.removeSubstate(slot);
      }
   }

   private void removeSubstate(StateMachine.SubstateSlot substateSlot) {
      State subState = substateSlot.getState();
      substateSlot.setState(null);
      this.stateExit(subState);
   }

   public boolean isSubstate(State substate) {
      for (int i = 0; i < this.subStates.size(); i++) {
         StateMachine.SubstateSlot slot = this.subStates.get(i);
         if (slot.getState() == substate) {
            return true;
         }
      }

      return false;
   }

   public State getCurrent() {
      return this.currentState;
   }

   public State getPrevious() {
      return this.previousState;
   }

   public int getSubStateCount() {
      return this.subStates.size();
   }

   public State getSubStateAt(int idx) {
      return this.subStates.get(idx).getState();
   }

   public void visitSubStates(Consumer<State> visitor) {
      PZArrayUtil.forEach(this.subStates, visitor, StateMachine.SubstateSlot::visitState);
   }

   public boolean statesMatch(State rootState, List<State> subStates) {
      return rootState == this.getCurrent() && this.subStatesMatch(subStates);
   }

   private boolean subStatesMatch(List<State> subStates) {
      if (subStates.size() != this.getSubStateCount()) {
         return false;
      }

      boolean equals = true;
      int i = 0;

      for (int count = this.getSubStateCount(); i < count; i++) {
         State valA = this.getSubStateAt(i);
         State valB = subStates.get(i);
         if (valA != valB) {
            equals = false;
            break;
         }
      }

      return equals;
   }

   public void revertToPreviousState(State sender) {
      if (this.isSubstate(sender)) {
         this.removeSubstate(sender);
      } else if (this.currentState != sender) {
         DebugType.ActionSystem.warn("The sender %s is not an active state in this state machine.", new Object[]{String.valueOf(sender)});
      } else {
         this.changeRootState(this.previousState, false);
      }
   }

   public void update() {
      if (this.currentState != null) {
         this.stateExecute(this.currentState);
      }

      for (int i = 0; i < this.subStates.size(); i++) {
         StateMachine.SubstateSlot subState = this.subStates.get(i);
         if (!subState.isEmpty()) {
            this.stateExecute(subState.state);
         }
      }

      this.logCurrentState();
   }

   private void logCurrentState() {
      if (this.getOwner().isAnimationRecorderActive()) {
         this.getOwner().getAnimationRecorder().logAIState(this.currentState, this.subStates);
      }
   }

   private void stateExecute(State state) {
      try {
         state.execute(this.getOwner());
      } catch (Exception e) {
         DebugType.Multiplayer.printException(e, "State execute error: " + state.getName(), LogSeverity.Error);
      }
   }

   private void stateEnter(State state) {
      try {
         state.enter(this.getOwner());
      } catch (Exception e) {
         DebugType.Multiplayer.printException(e, "State enter error: " + state.getName(), LogSeverity.Error);
      }

      if (GameClient.client) {
         if (this.getOwner().getStateMachine().isSubstate(state)) {
            StateManager.enterSubState(this.getOwner(), state);
         } else {
            StateManager.enterState(this.getOwner(), state);
         }
      }
   }

   private void stateExit(State state) {
      try {
         state.exit(this.getOwner());
      } catch (Exception e) {
         DebugType.Multiplayer.printException(e, "State exit error: " + state.getName(), LogSeverity.Error);
      }

      if (GameClient.client) {
         if (this.getOwner().getStateMachine().isSubstate(state)) {
            StateManager.exitSubState(this.getOwner(), state);
         } else {
            StateManager.exitState(this.getOwner(), state);
         }
      }
   }

   public final void stateAnimEvent(int stateLayer, AnimLayer layer, AnimationTrack track, AnimEvent event) {
      if (stateLayer <= 0) {
         if (this.currentState != null) {
            this.currentState.animEvent(this.getOwner(), layer, track, event);
         }

         if (stateLayer == 0) {
            return;
         }
      }

      if (pzopt.LoopAb.on(pzopt.LoopAb.I_J2)) { // pzopt: loops=J2, PZArrayUtil.forEach's walk (count read once, get(i)) without the pooled capture of five values
         IsoGameCharacter pzoptOwner = this.getOwner(); // pzopt: loops=J2
         for (int pzoptI = 0, pzoptN = this.subStates.size(); pzoptI < pzoptN; pzoptI++) { // pzopt: loops=J2
            StateMachine.SubstateSlot pzoptSlot = this.subStates.get(pzoptI); // pzopt: loops=J2
            if (!pzoptSlot.isEmpty()) pzoptSlot.state.animEvent(pzoptOwner, layer, track, event); // pzopt: loops=J2
         } // pzopt: loops=J2
         return; // pzopt: loops=J2
      } // pzopt: loops=J2
      Lambda.forEachFrom(PZArrayUtil::forEach, this.subStates, this.getOwner(), layer, track, event, (StateMachine.SubstateSlot subState, IsoGameCharacter lOwner, AnimLayer lLayer, AnimationTrack lTrack, AnimEvent lEvent) -> { // pzopt: decompiler fix, the lambda's parameter types (javap: lambda$stateAnimEvent$0)
         if (!subState.isEmpty()) {
            subState.state.animEvent(lOwner, lLayer, lTrack, lEvent);
         }
      });
   }

   public boolean isLocked() {
      return this.isLocked;
   }

   public void setLocked(boolean lock) {
      this.isLocked = lock;
   }

   public IsoGameCharacter getOwner() {
      return this.owner;
   }

   public UpdateSchedulerSimulationLevel getMinimumSimulationLevel() {
      if (this.currentState == null) {
         return UpdateSchedulerSimulationLevel.minimum();
      }

      UpdateSchedulerSimulationLevel minLevel = this.currentState.getMinimumSimulationLevel();

      if (pzopt.Config.STATE_MACHINE_NO_ITER && pzopt.Overrides.enabled()) { // pzopt: stateMachineNoIter, the same walk by index: the
         // iterator was 10 % of the sampled allocation once tiered updates classify every object every frame
         for (int pzoptI = 0, pzoptN = this.subStates.size(); pzoptI < pzoptN; pzoptI++) { // pzopt
            StateMachine.SubstateSlot subStateSlot = this.subStates.get(pzoptI); // pzopt
            if (!subStateSlot.isEmpty()) { // pzopt
               minLevel = minLevel.max(subStateSlot.getState().getMinimumSimulationLevel()); // pzopt
            } // pzopt
         } // pzopt
         return minLevel; // pzopt
      } // pzopt
      for (StateMachine.SubstateSlot subStateSlot : this.subStates) {
         if (!subStateSlot.isEmpty()) {
            minLevel = minLevel.max(subStateSlot.getState().getMinimumSimulationLevel());
         }
      }

      return minLevel;
   }

   public static class SubstateSlot {
      private State state;
      boolean shouldBeActive;

      SubstateSlot(State state) {
         this.state = state;
         this.shouldBeActive = true;
      }

      public State getState() {
         return this.state;
      }

      public void visitState(Consumer<State> visitor) {
         visitor.accept(this.state);
      }

      void setState(State state) {
         this.state = state;
      }

      public boolean isEmpty() {
         return this.state == null;
      }
   }

   /** pzopt: B455 (conditions pass), no child state (most characters) answers at once; the slots' field read directly. */
   private boolean pzoptBr455p_isSubstate(State substate) { // pzopt
      List<StateMachine.SubstateSlot> slots = this.subStates; // pzopt
      return !slots.isEmpty() && pzoptBr455Find(slots, substate); // pzopt
   } // pzopt

   private static boolean pzoptBr455Find(List<StateMachine.SubstateSlot> slots, State substate) { // pzopt
      for (int i = 0; i < slots.size(); i++) { // pzopt: the length asked each time as the game does, a list cut by another thread ends the loop
         if (slots.get(i).state == substate) { // pzopt
            return true; // pzopt
         } // pzopt
      } // pzopt
      return false; // pzopt
   } // pzopt

}
