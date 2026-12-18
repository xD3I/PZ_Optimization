package zombie.core.skinnedmodel.advancedanimation;

import java.util.ArrayList;
import zombie.util.IPooledObject;
import zombie.util.list.PZArrayUtil;

public class AnimationVariableWhileAliveFlagsContainer {
   private final ArrayList<AnimationVariableWhileAliveFlagCounter> list = new ArrayList<>();

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.advancedanimation.AnimationVariableWhileAliveFlagsContainer"); // pzopt
   }

   private AnimationVariableWhileAliveFlagCounter findCounter(AnimationVariableReference variableReference) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K17)) { // pzopt: loops=K17, PZArrayUtil.find with a capturing lambda written out: no lambda object per call, the size read every step
         ArrayList<AnimationVariableWhileAliveFlagCounter> pzoptList = this.list; // pzopt: loops=K17
         for (int pzoptI = 0; pzoptI < pzoptList.size(); pzoptI++) { // pzopt: loops=K17
            AnimationVariableWhileAliveFlagCounter pzoptItem = pzoptList.get(pzoptI); // pzopt: loops=K17
            if (pzoptItem.getVariableRerefence().equals(variableReference)) { // pzopt: loops=K17, the same equals(AnimationVariableReference) overload
               return pzoptItem; // pzopt: loops=K17
            } // pzopt: loops=K17
         } // pzopt: loops=K17
         return null; // pzopt: loops=K17
      } // pzopt: loops=K17
      return PZArrayUtil.find(this.list, item -> item.getVariableRerefence().equals(variableReference));
   }

   private AnimationVariableWhileAliveFlagCounter getOrCreateCounter(AnimationVariableReference variableReference) {
      AnimationVariableWhileAliveFlagCounter existingCounter = this.findCounter(variableReference);
      if (existingCounter != null) {
         return existingCounter;
      }

      AnimationVariableWhileAliveFlagCounter newCounter = AnimationVariableWhileAliveFlagCounter.alloc(variableReference);
      this.list.add(newCounter);
      return newCounter;
   }

   public boolean incrementWhileAliveFlagOnce(AnimationVariableReference variableReference) {
      AnimationVariableWhileAliveFlagCounter foundCounter = this.getOrCreateCounter(variableReference);
      return foundCounter.getCount() > 0 ? false : foundCounter.increment() > 0;
   }

   public int incrementWhileAliveFlag(AnimationVariableReference variableReference) {
      return this.getOrCreateCounter(variableReference).increment();
   }

   public int decrementWhileAliveFlag(AnimationVariableReference variableReference) {
      AnimationVariableWhileAliveFlagCounter counter = this.findCounter(variableReference);
      if (counter == null) {
         throw new NullPointerException("No counter found for variable: " + variableReference);
      } else {
         return counter.decrement();
      }
   }

   public void clear() {
      IPooledObject.release(this.list);
   }

   public int numCounters() {
      return this.list.size();
   }

   public AnimationVariableWhileAliveFlagCounter getCounterAt(int i) {
      return this.list.get(i);
   }
}
