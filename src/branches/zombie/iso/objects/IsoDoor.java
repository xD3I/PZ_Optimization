package zombie.iso.objects;

import zombie.core.properties.IsoPropertyType;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoObject;

/**
 * pzopt: conditions pass donor (B540). Only the pzoptBr members are taken into the jar's IsoDoor; the rest is a stub for the
 * compiler (the jar's own isOpen is what the copied bytecode calls).
 */
public class IsoDoor extends IsoObject {
   public boolean isOpen() {
      throw new UnsupportedOperationException("donor stub");
   }

   /** pzopt: B540, the DoubleDoor number kept on the property container (PropertyContainer.pzoptBr540Int) instead of parsed each call. */
   public static int pzoptBr540_getDoubleDoorIndex(IsoObject oneOfFour) {
      if (oneOfFour == null || oneOfFour.getSquare() == null) {
         return -1;
      }
      PropertyContainer props = oneOfFour.getProperties();
      if (props == null) {
         return -1;
      }
      int ddIndex = props.pzoptBr540Int(IsoPropertyType.DOUBLE_DOOR, 0);
      if (ddIndex < 1 || ddIndex > 8) {
         return -1;
      }
      IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      if (door == null && thump == null) {
         return -1;
      }
      boolean open = door == null ? thump.open : door.isOpen();
      if (open) {
         return ddIndex >= 5 ? ddIndex - 4 : -1;
      }
      return ddIndex;
   }

   /** pzopt: B540, check form: the kept number against the game's parse. */
   public static int pzoptBr540c_getDoubleDoorIndex(IsoObject oneOfFour) {
      if (oneOfFour != null && oneOfFour.getSquare() != null && oneOfFour.getProperties() != null) {
         PropertyContainer props = oneOfFour.getProperties();
         int kept = props.pzoptBr540Int(IsoPropertyType.DOUBLE_DOOR, 0);
         pzopt.Br.check(540, props.has(IsoPropertyType.DOUBLE_DOOR) ? Integer.parseInt(props.get(IsoPropertyType.DOUBLE_DOOR)) : Integer.MIN_VALUE, kept);
      }
      return pzoptStock_getDoubleDoorIndex(oneOfFour);
   }

   public static int pzoptStock_getDoubleDoorIndex(IsoObject oneOfFour) {
      throw new UnsupportedOperationException("filled by the agent");
   }

   /** pzopt: B540, the GarageDoor number kept on the property container. */
   public static int pzoptBr540_getGarageDoorIndex(IsoObject oneOfThree) {
      if (oneOfThree == null || oneOfThree.getSquare() == null) {
         return -1;
      }
      PropertyContainer props = oneOfThree.getProperties();
      if (props == null) {
         return -1;
      }
      int ddIndex = props.pzoptBr540Int(IsoPropertyType.GARAGE_DOOR, 1);
      if (ddIndex < 1 || ddIndex > 6) {
         return -1;
      }
      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      if (door == null && thump == null) {
         return -1;
      }
      boolean open = door == null ? thump.open : door.isOpen();
      if (open) {
         return ddIndex >= 4 ? ddIndex - 3 : -1;
      }
      return ddIndex;
   }

   public static int pzoptBr540c_getGarageDoorIndex(IsoObject oneOfThree) {
      if (oneOfThree != null && oneOfThree.getSquare() != null && oneOfThree.getProperties() != null) {
         PropertyContainer props = oneOfThree.getProperties();
         int kept = props.pzoptBr540Int(IsoPropertyType.GARAGE_DOOR, 1);
         pzopt.Br.check(540, props.has(IsoPropertyType.GARAGE_DOOR) ? Integer.parseInt(props.get(IsoPropertyType.GARAGE_DOOR)) : Integer.MIN_VALUE, kept);
      }
      return pzoptStock_getGarageDoorIndex(oneOfThree);
   }

   public static int pzoptStock_getGarageDoorIndex(IsoObject oneOfThree) {
      throw new UnsupportedOperationException("filled by the agent");
   }
}
