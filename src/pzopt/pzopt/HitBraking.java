package pzopt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import org.joml.Vector3f;
import zombie.core.physics.WorldSimulation;
import zombie.iso.IsoWorld;
import zombie.vehicles.BaseVehicle;

/**
 * {@code hitBrakingFix}: a character that touches a car brakes it at most 60 times a second. The game gives the car one braking impulse of a fixed
 * size on every update for as long as they touch, so the same zombie brakes a car eight times as hard at 480 updates a second as at 60. Each
 * impulse stays the game's; above 60 updates a second only some updates get one. At 60 and below nothing changes.
 * <p>Hedges, bushes and the smallest trees brake a car the same way ({@code BaseVehicle.checkCollisionWithPlant}): theirs only count in 60 updates a
 * second. They are taken out of the car's list of waiting impulses right after the update that made them, so {@code BaseVehicle} stays the game's.
 */
public final class HitBraking {
   private HitBraking() {
   }

   static final double STEP = 1.0 / 60.0;
   /** Seconds of simulation so far, the clock of the physics (fast forward counts in full). */
   private static double now;
   private static int asked, given, plantsAsked, plantsGiven;
   private static double plantsNext;
   private static int physicsFrame = -1;
   private static final HashMap<Integer, Integer> looked = new HashMap<>(); // car -> impulses of its list already looked at
   private static MethodHandle getList, getImpulse;
   private static boolean broken;

   /** WorldSimulation.updatePhysic, once per game update. */
   public static void tick(float seconds) {
      now += seconds;
      if (Config.HIT_BRAKING_FIX && !broken) {
         try {
            plants();
         } catch (Throwable e) {
            broken = true;
            Log.warn("hitBrakingFix: off for plants after " + e);
         }
      }
   }

   /** Takes the plants' impulses out of every car's list in the updates that do not count. The physics empties a list with its next step. */
   private static void plants() throws Throwable {
      double next = next(now, plantsNext);
      boolean count = next >= 0.0;
      if (count) {
         plantsNext = next;
      }
      int frame = WorldSimulation.instance.getBulletFrameNo();
      if (frame != physicsFrame) {
         physicsFrame = frame;
         looked.clear();
      }
      if (getList == null) {
         Field f = BaseVehicle.class.getDeclaredField("impulsesFromHitObjects");
         f.setAccessible(true);
         Field g = Class.forName("zombie.vehicles.BaseVehicle$VehicleImpulse", false, BaseVehicle.class.getClassLoader()).getDeclaredField("impulse");
         g.setAccessible(true);
         getImpulse = MethodHandles.lookup().unreflectGetter(g);
         getList = MethodHandles.lookup().unreflectGetter(f);
      }
      for (BaseVehicle car : IsoWorld.instance.currentCell.getVehicles()) {
         ArrayList<?> list = (ArrayList<?>)getList.invoke(car);
         if (list.isEmpty()) {
            continue;
         }
         int from = Math.min(looked.getOrDefault((int)car.vehicleId, 0), list.size());
         for (int i = list.size() - 1; i >= from; i--) {
            if (ofPlant((Vector3f)getImpulse.invoke(list.get(i)), car.jniLinearVelocity, car.getFudgedMass())) {
               plantsAsked++;
               if (count) {
                  plantsGiven++;
               } else {
                  list.remove(i);
               }
            }
         }
         looked.put((int)car.vehicleId, list.size());
      }
   }

   /** Is this impulse one of {@code applyImpulseFromHitPlant}: straight against the car's velocity, 2.5 % or 10 % of its momentum? Everything else the car hits pushes from its own place. */
   static boolean ofPlant(Vector3f impulse, Vector3f velocity, float mass) {
      return against(impulse, velocity, -0.025F * mass) || against(impulse, velocity, -0.1F * mass);
   }

   private static boolean against(Vector3f impulse, Vector3f velocity, float by) {
      float off = Math.abs(impulse.x - velocity.x * by) + Math.abs(impulse.y - velocity.y * by) + Math.abs(impulse.z - velocity.z * by);
      return off <= 1.0E-4F * velocity.length() * Math.abs(by) && impulse.lengthSquared() > 0F;
   }

   /** May this character brake this car now? {@code c.pzoptBrakeNext} is when it may again. */
   public static boolean allow(zombie.characters.IsoGameCharacter c, BaseVehicle car) {
      asked++;
      double next = c.pzoptBrakeCar == car.vehicleId ? next(now, c.pzoptBrakeNext) : now + STEP;
      if (next < 0.0) {
         return false;
      }
      c.pzoptBrakeCar = car.vehicleId;
      c.pzoptBrakeNext = next;
      given++;
      return true;
   }

   /** The time of the next impulse if one is due at {@code now}, else -1. Up to half a step early counts as due (uneven frames), and the way made up for is at most one step: 60 a second on average. */
   static double next(double now, double due) {
      if (now < due - STEP / 2.0) {
         return -1.0;
      }
      return now > due + STEP ? now + STEP : due + STEP;
   }

   static String report() {
      return !Config.HIT_BRAKING_FIX ? "" : "\nhit_braking=" + (Config.HIT_BRAKING_FIX ? "fix" : "game") + " asked " + asked + " given " + given + " plants asked " + plantsAsked + " given " + plantsGiven + (broken ? " BROKEN" : "");
   }
}
