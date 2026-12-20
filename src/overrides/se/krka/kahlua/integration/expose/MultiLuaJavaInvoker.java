package se.krka.kahlua.integration.expose;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.LuaCallFrame;

public class MultiLuaJavaInvoker implements JavaFunction {
   private final List<LuaJavaInvoker> invokers = new ArrayList<>();
   private static final Comparator<? super LuaJavaInvoker> COMPARATOR = new Comparator<LuaJavaInvoker>() {
      public int compare(LuaJavaInvoker o1, LuaJavaInvoker o2) {
         if (o2.getNumMethodParams() == o1.getNumMethodParams()) {
            boolean allInt1 = o1.isAllInt();
            boolean allInt2 = o2.isAllInt();
            return allInt1 ? 1 : (allInt2 ? -1 : 0);
         } else {
            return o2.getNumMethodParams() - o1.getNumMethodParams();
         }
      }
   };

   private int pzoptHits; // pzopt: luaJavaFast
   private int pzoptMisses; // pzopt: luaJavaFast

   /** pzopt: loops=A5, which overload the first two passes pick for a number of arguments of these classes: they look at nothing else. */
   private record PzoptPick(Class<?>[] classes, int exact, int prims, LuaJavaInvoker invoker) { // pzopt: loops=A5
   } // pzopt: loops=A5

   private final PzoptPick[] pzoptPicks = pzopt.LoopAb.A5 ? new PzoptPick[2] : null; // the last two kinds of call // pzopt: loops=A5

   private PzoptPick pzoptPick(LuaCallFrame callFrame, int nArguments) { // pzopt: loops=A5
      for (int p = 0; p < 2; p++) { // pzopt: loops=A5
         PzoptPick pick = this.pzoptPicks[p]; // pzopt: loops=A5
         if (pick == null || pick.classes.length != nArguments) continue; // pzopt: loops=A5
         int i = 0; // pzopt: loops=A5
         for (; i < nArguments; i++) { // pzopt: loops=A5
            Object o = callFrame.get(i); // pzopt: loops=A5
            if ((o == null ? null : o.getClass()) != pick.classes[i]) break; // pzopt: loops=A5
         } // pzopt: loops=A5
         if (i == nArguments) { // pzopt: loops=A5
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_A5, this.pzoptFind(callFrame, nArguments).invoker == pick.invoker); // pzopt: loops=A5
            return pick; // pzopt: loops=A5
         } // pzopt: loops=A5
      } // pzopt: loops=A5
      PzoptPick pick = this.pzoptFind(callFrame, nArguments); // pzopt: loops=A5
      this.pzoptPicks[1] = this.pzoptPicks[0]; // pzopt: loops=A5
      this.pzoptPicks[0] = pick; // pzopt: loops=A5
      return pick; // pzopt: loops=A5
   } // pzopt: loops=A5

   private PzoptPick pzoptFind(LuaCallFrame callFrame, int nArguments) { // pzopt: loops=A5
      Class<?>[] classes = new Class<?>[nArguments]; // pzopt: loops=A5
      for (int i = 0; i < nArguments; i++) { // pzopt: loops=A5
         Object o = callFrame.get(i); // pzopt: loops=A5
         classes[i] = o == null ? null : o.getClass(); // pzopt: loops=A5
      } // pzopt: loops=A5
      int inS = this.invokers.size(); // pzopt: loops=A5
      for (int n = 0; n < inS; n++) { // pzopt: loops=A5
         if (this.invokers.get(n).matchesArgumentTypes(callFrame, nArguments)) return new PzoptPick(classes, n, inS, this.invokers.get(n)); // pzopt: loops=A5
      } // pzopt: loops=A5
      for (int n = 0; n < inS; n++) { // pzopt: loops=A5
         if (this.invokers.get(n).matchesArgumentTypesOrPrimitives(callFrame, nArguments)) return new PzoptPick(classes, inS, n, this.invokers.get(n)); // pzopt: loops=A5
      } // pzopt: loops=A5
      return new PzoptPick(classes, inS, inS, null); // pzopt: loops=A5
   } // pzopt: loops=A5

   public int call(LuaCallFrame callFrame, int nArguments) {
      if (pzopt.LuaJavaFast.ON && pzopt.LuaJavaFast.active() && this.pzoptMisses >= 0) { // pzopt: luaJavaFast
         int r = this.pzoptTryFast(callFrame, nArguments); // pzopt: luaJavaFast, -1 = the stock passes below
         if (r >= 0) { // pzopt: luaJavaFast
            this.pzoptHits++; // pzopt: luaJavaFast
            return r; // pzopt: luaJavaFast
         } // pzopt: luaJavaFast
         if (++this.pzoptMisses > 1024 && this.pzoptMisses > 4 * this.pzoptHits) { // pzopt: luaJavaFast, mostly shapes it does not cover
            this.pzoptMisses = -1; // pzopt: luaJavaFast, off for this function
         } // pzopt: luaJavaFast
      } // pzopt: luaJavaFast
      MethodArguments methodArguments = null;
      int inS = this.invokers.size();
      int best = -1;

      PzoptPick pzoptPick = pzopt.LoopAb.on(pzopt.LoopAb.I_A5) ? this.pzoptPick(callFrame, nArguments) : null; // pzopt: loops=A5
      for (int n = pzoptPick == null ? 0 : pzoptPick.exact; n < inS; n++) { // pzopt: loops=A5, from the one that matches on
         LuaJavaInvoker invoker = this.invokers.get(n);
         if (invoker.matchesArgumentTypes(callFrame, nArguments)) {
            methodArguments = invoker.prepareCall(callFrame, nArguments);
            boolean bValid = methodArguments.isValid();
            if (bValid) {
               int val = invoker.call(methodArguments);
               ReturnValues.put(methodArguments.getReturnValues());
               MethodArguments.put(methodArguments);
               return val;
            }

            best = n;
            break;
         }
      }

      if (best == -1) {
         for (int n = pzoptPick == null ? 0 : pzoptPick.prims; n < inS; n++) { // pzopt: loops=A5
            LuaJavaInvoker invoker = this.invokers.get(n);
            if (invoker.matchesArgumentTypesOrPrimitives(callFrame, nArguments)) {
               methodArguments = invoker.prepareCall(callFrame, nArguments);
               boolean bValid = methodArguments.isValid();
               if (bValid) {
                  int val = invoker.call(methodArguments);
                  ReturnValues.put(methodArguments.getReturnValues());
                  MethodArguments.put(methodArguments);
                  return val;
               }

               best = n;
               break;
            }
         }
      }

      for (int n = 0; n < inS; n++) {
         if (n != best) {
            LuaJavaInvoker invoker = this.invokers.get(n);
            methodArguments = invoker.prepareCall(callFrame, nArguments);
            boolean bValid = methodArguments.isValid();
            if (bValid) {
               int val = invoker.call(methodArguments);
               ReturnValues.put(methodArguments.getReturnValues());
               MethodArguments.put(methodArguments);
               return val;
            }

            MethodArguments.put(methodArguments);
         }
      }

      if (methodArguments != null) {
         methodArguments.assertValid();
         MethodArguments.put(methodArguments);
      }

      throw new RuntimeException("No implementation found for function: " + this.getMethodSignature(callFrame, nArguments) + ")");
   }

   /**
    * pzopt: luaJavaFast. The overload stock's first two passes pick (the first with exactly the argument classes, else the
    * first that takes them as primitives), called through its generated class; -1 when that one has none yet or this call
    * needs its stock path (then the stock passes run from the start: nothing was changed).
    */
   private int pzoptTryFast(LuaCallFrame callFrame, int nArguments) { // pzopt: luaJavaFast
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_A5)) { // pzopt: loops=A5
         LuaJavaInvoker pick = this.pzoptPick(callFrame, nArguments).invoker; // pzopt: loops=A5
         return pick == null ? -1 : pick.pzoptTryFast(callFrame, nArguments); // pzopt: loops=A5
      } // pzopt: loops=A5
      int inS = this.invokers.size(); // pzopt: luaJavaFast
      for (int n = 0; n < inS; n++) { // pzopt: luaJavaFast
         LuaJavaInvoker invoker = this.invokers.get(n); // pzopt: luaJavaFast
         if (invoker.matchesArgumentTypes(callFrame, nArguments)) { // pzopt: luaJavaFast
            return invoker.pzoptTryFast(callFrame, nArguments); // pzopt: luaJavaFast
         } // pzopt: luaJavaFast
      } // pzopt: luaJavaFast
      for (int n = 0; n < inS; n++) { // pzopt: luaJavaFast
         LuaJavaInvoker invoker = this.invokers.get(n); // pzopt: luaJavaFast
         if (invoker.matchesArgumentTypesOrPrimitives(callFrame, nArguments)) { // pzopt: luaJavaFast
            return invoker.pzoptTryFast(callFrame, nArguments); // pzopt: luaJavaFast
         } // pzopt: luaJavaFast
      } // pzopt: luaJavaFast
      return -1; // pzopt: luaJavaFast
   } // pzopt: luaJavaFast

   /** pzopt: luaJitDirectArgs, the overload pzoptTryFast would call for argument values x (stock's first two passes), or null (none, or this function's fast path is off). */
   public LuaJavaInvoker pzoptSelect(Object[] x) { // pzopt: luaJitDirectArgs
      if (this.pzoptMisses < 0) { // pzopt: luaJitDirectArgs
         return null; // pzopt: luaJitDirectArgs
      } // pzopt: luaJitDirectArgs
      int inS = this.invokers.size(); // pzopt: luaJitDirectArgs
      for (int n = 0; n < inS; n++) { // pzopt: luaJitDirectArgs
         if (this.invokers.get(n).pzoptMatches(x, false)) { // pzopt: luaJitDirectArgs
            return this.invokers.get(n); // pzopt: luaJitDirectArgs
         } // pzopt: luaJitDirectArgs
      } // pzopt: luaJitDirectArgs
      for (int n = 0; n < inS; n++) { // pzopt: luaJitDirectArgs
         if (this.invokers.get(n).pzoptMatches(x, true)) { // pzopt: luaJitDirectArgs
            return this.invokers.get(n); // pzopt: luaJitDirectArgs
         } // pzopt: luaJitDirectArgs
      } // pzopt: luaJitDirectArgs
      return null; // pzopt: luaJitDirectArgs
   } // pzopt: luaJitDirectArgs

   public String getMethodSignature(LuaCallFrame callFrame, int nArguments) {
      String methodName = this.getMethodName();
      String methodArgs = this.getParametersString(callFrame, nArguments);
      return methodName + "(" + methodArgs + ")";
   }

   public String getMethodName() {
      return !this.invokers.isEmpty() ? this.invokers.getFirst().toString() : "!noname!";
   }

   public String getParametersString(LuaCallFrame callFrame, int nArguments) {
      StringBuilder returnVal = new StringBuilder();

      for (int i = 0; i < nArguments; i++) {
         Object o = callFrame.get(i);
         Class<?> parameterType = o != null ? o.getClass() : null;
         if (!returnVal.isEmpty()) {
            returnVal.append(", ");
         }

         returnVal.append(parameterType);
         returnVal.append(' ');
         returnVal.append(o);
      }

      return returnVal.toString();
   }

   public void addInvoker(LuaJavaInvoker invoker) {
      if (!this.invokers.contains(invoker)) {
         this.invokers.add(invoker);
         Collections.sort(this.invokers, COMPARATOR);
         if (pzopt.LoopAb.A5) this.pzoptPicks[0] = this.pzoptPicks[1] = null; // pzopt: loops=A5
      }
   }

   public List<LuaJavaInvoker> getInvokers() {
      return this.invokers;
   }

   @Override
   public boolean equals(Object o) {
      if (this == o) {
         return true;
      } else if (o != null && this.getClass() == o.getClass()) {
         MultiLuaJavaInvoker that = (MultiLuaJavaInvoker)o;
         return this.invokers.equals(that.invokers);
      } else {
         return false;
      }
   }

   @Override
   public int hashCode() {
      return this.invokers.hashCode();
   }

   @Override
   public String toString() {
      return this.getMethodName();
   }

   /** pzopt: overlayMods, the overloads' common name for the mod Lua flame graph (pzopt.ModLuaLive). */
   public String pzoptName() { // pzopt: overlayMods
      return this.invokers.isEmpty() ? "Java" : this.invokers.get(0).pzoptName(); // pzopt: overlayMods
   } // pzopt: overlayMods
}
