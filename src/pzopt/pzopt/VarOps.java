package pzopt;

import zombie.characters.IsoZombie;

/**
 * conditionDirect (x3d anim, 2026-12-26). The variables a zombie's action-state conditions ask for most, read by calling the
 * zombie's own getter.
 *
 * <p>The game keeps every variable of every character as a slot object that holds a lambda that holds the character: a condition
 * walks character, action context, state container, state, variable source, slot array, slot and lambda to call {@code isDead()}
 * on the zombie it started from, and the slot and the lambda are that zombie's own, so each comes from main memory. Here the
 * condition's name becomes a number once and a switch calls the same getter. The names are audited pure callbacks
 * ({@link ActionEval#PURE_CALLBACKS}; bBeingGrappled etc. stay with the slots).
 *
 * <p>Only while {@code IsoZombie.pzoptVarOps} says the slots are the ones the constructor registered (a later registration, by a
 * mod, clears it for good: IsoGameCharacter.setVariable(slot)), no state of the zombie's container shadows game variables, and
 * only inside an evaluation on a worker (ActionContext.pzoptEvaluateInner). devConditionDirectCheck reads both and counts.
 */
public final class VarOps {
   private VarOps() {
   }

   public static final boolean ENABLED = Config.CONDITION_DIRECT && Overrides.enabled();
   public static final boolean CHECK = ENABLED && Config.DEV_CONDITION_DIRECT_CHECK;

   private static final java.util.concurrent.atomic.LongAdder checked = new java.util.concurrent.atomic.LongAdder(), different = new java.util.concurrent.atomic.LongAdder(),
      evaluations = new java.util.concurrent.atomic.LongAdder(), withStateVariables = new java.util.concurrent.atomic.LongAdder(), replaced = new java.util.concurrent.atomic.LongAdder();

   /** The variable's number, 0 = not one of these. */
   public static int op(String name) {
      switch (name.toLowerCase(java.util.Locale.ENGLISH)) {
         case "bonfloor": return 1;
         case "bknockeddown": return 2;
         case "hashitreaction": return 3;
         case "bdead": return 4;
         case "usephysichitreaction": return 5;
         case "bclient": return 6;
         case "bfakedead": return 7;
         case "bstaggerback": return 8;
         case "isvehiclecollision": return 9;
         case "useragdollvehiclecollision": return 10;
         case "canragdoll": return 11;
         case "isfacingtarget": return 12;
         case "bumped": return 13;
         case "bfalling": return 14;
         case "isragdollfall": return 15;
         case "issimulationactive": return 16;
         case "fallonfront": return 17;
         case "bcrawling": return 18;
         case "issitting": return 19;
         case "alerted": return 20;
         case "isragdoll": return 21;
         case "bmoving": return 22;
         case "bgetupfromcrawl": return 23;
         case "bbecomecrawler": return 24;
         default: return 0;
      }
   }

   /** What the slot's callback calls (IsoGameCharacter / IsoZombie.registerVariableCallbacks). */
   public static boolean read(IsoZombie z, int op) {
      switch (op) {
         case 1: return z.isOnFloor();
         case 2: return z.isKnockedDown();
         case 3: return z.hasHitReaction();
         case 4: return z.isDead();
         case 5: return z.usePhysicHitReaction();
         case 6: return zombie.network.GameClient.client && z.isRemoteZombie();
         case 7: return z.pzoptFakeDead();
         case 8: return z.isStaggerBack();
         case 9: return z.isVehicleCollision();
         case 10: return z.useRagdollVehicleCollision();
         case 11: return z.canRagdoll();
         case 12: return z.isFacingTarget();
         case 13: return z.isBumped();
         case 14: return z.isFalling();
         case 15: return z.isRagdollFall();
         case 16: return z.isRagdollSimulationActive();
         case 17: return z.isFallOnFront();
         case 18: return z.isCrawling();
         case 19: return z.isSitAgainstWall();
         case 20: return z.alerted;
         case 21: return z.isRagdoll();
         case 22: return z.isMoving();
         case 23: return z.shouldGetUpFromCrawl();
         case 24: return z.isBecomeCrawler();
         default: throw new IllegalArgumentException("op " + op);
      }
   }

   /** The evaluating thread, before a context's transitions: may this zombie's conditions read it directly. */
   public static boolean begin(IsoZombie z, boolean stateVariables) {
      if (!z.pzoptVarOps || !AnimAb.on(AnimAb.CONDITION_DIRECT)) {
         return false;
      }
      if (CHECK) {
         evaluations.increment();
         if (stateVariables) {
            withStateVariables.increment();
         }
      }
      return !stateVariables;
   }

   public static void replaced() {
      replaced.increment();
   }

   /** devConditionDirectCheck: the slot's value and ours. */
   public static Object check(Object stock, boolean ours, int op) {
      checked.increment();
      if (!Boolean.valueOf(ours).equals(stock)) {
         different.increment();
         if (different.sum() <= 10) {
            Log.error("conditionDirect: variable " + op + " slot " + stock + ", read " + ours);
         }
      }
      return stock;
   }

   public static String report() {
      return "conditionDirect: on=" + ENABLED + " replacedSlots=" + replaced.sum() + " checked evaluations=" + evaluations.sum() + " withStateVariables=" + withStateVariables.sum()
         + " reads=" + checked.sum() + " different=" + different.sum();
   }
}
