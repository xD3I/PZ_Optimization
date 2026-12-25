package pzopt;

import java.lang.reflect.Method;
import java.util.ArrayList;
import zombie.scripting.objects.VehicleScript;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehicleParts;
import zombie.vehicles.VirtualVehicle;

/**
 * loops=F5 (issues #161, #173): a vehicle left with its engine, siren or alarm on is simulated off screen (VirtualVehicle) and hands its
 * parts to the vehicle loaded again. adoptParts gives the same models other parts: the kept map must not answer for the old ones
 * (updateAnimationPlayer read the null answer and the game stopped).
 */
public class VehicleAdoptPartsTest {
   private static final String[] NAMES = {"Engine", "DoorFrontLeft", "WindowFrontLeft", "DoorFrontRight", "TrunkDoor", "KI5Bullbar"};

   public static void main(String[] args) throws Exception {
      Check.check(LoopAb.F5 && LoopAb.on(LoopAb.I_F5), "F5 is on by default");
      Method info = BaseVehicle.class.getDeclaredMethod("getModelInfoForPart", VehiclePart.class);
      info.setAccessible(true);
      VehicleScript script = LoopWorld.make(VehicleScript.class);

      BaseVehicle loaded = LoopWorld.make(BaseVehicle.class);
      LoopWorld.put(loaded, "script", script);
      LoopWorld.put(loaded, "models", new ArrayList<BaseVehicle.ModelInfo>());
      VehicleParts before = parts(loaded);
      LoopWorld.put(loaded, "parts", before);
      for (int i = 0; i < before.getPartCount(); i++) {
         BaseVehicle.ModelInfo m = LoopWorld.make(BaseVehicle.ModelInfo.class);
         m.part = before.getPartByIndex(i);
         loaded.models.add(m);
      }
      same(info, loaded, before); // the map is built here, as by the models' first use

      for (int round = 0; round < 3; round++) { // left running and met again, more than once
         VirtualVehicle away = LoopWorld.make(VirtualVehicle.class);
         LoopWorld.put(away, "script", script);
         VehicleParts kept = parts(away);
         VehicleParts old = loaded.getParts();
         loaded.adoptParts(kept);
         Check.check(loaded.getParts() == kept, "the parts were handed over");
         same(info, loaded, kept);
         for (int i = 0; i < old.getPartCount(); i++) {
            Check.check(info.invoke(loaded, old.getPartByIndex(i)) == null, "no model for a part of before, " + NAMES[i]);
         }
      }
      System.out.println("VehicleAdoptPartsTest: ok");
   }

   private static VehicleParts parts(zombie.vehicles.VehiclePartOwner owner) {
      VehicleParts parts = new VehicleParts();
      parts.setOwner(owner);
      for (String name : NAMES) {
         VehiclePart part = new VehiclePart(owner);
         LoopWorld.put(part, "partId", name);
         parts.add(part);
      }
      return parts;
   }

   /** Every part of the vehicle finds the model the game's walk finds: the first one holding it. */
   private static void same(Method info, BaseVehicle v, VehicleParts parts) throws Exception {
      for (int i = 0; i < parts.getPartCount(); i++) {
         VehiclePart part = parts.getPartByIndex(i);
         BaseVehicle.ModelInfo want = null;
         for (BaseVehicle.ModelInfo m : v.models) {
            if (m.part == part) {
               want = m;
               break;
            }
         }
         Check.check(want != null && info.invoke(v, part) == want, "the model of " + NAMES[i]);
      }
   }
}
