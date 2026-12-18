package pzopt;

import zombie.scripting.objects.VehiclePart;

/**
 * loops=F6: the game's 64 named vehicle parts by number. {@link #of} turns a part name into its number with one multiply and one
 * compare (the slot table has no two names in one slot), so a vehicle can keep its parts in a plain array beside its map.
 */
public final class PartIds {
   private static final String[] NAMES = names();
   public static final int COUNT = NAMES.length;
   private static final int BITS = 10;
   private static final byte[] SLOT = new byte[1 << BITS];
   private static final int MUL = multiplier();

   private PartIds() {
   }

   private static String[] names() {
      VehiclePart[] all = VehiclePart.values();
      String[] n = new String[all.length];
      for (int i = 0; i < n.length; i++) {
         n[i] = all[i].toString();
      }
      return n;
   }

   /** The first odd multiplier that gives every name a slot of its own; fills {@link #SLOT} for it. */
   private static int multiplier() {
      if (COUNT > 127) {
         throw new IllegalStateException("part names: " + COUNT);
      }
      for (int mul = 0x9E3779B1, tries = 0; tries < 1_000_000; mul += 0x3C6EF372, tries++) {
         java.util.Arrays.fill(SLOT, (byte)-1);
         int i = 0;
         for (; i < COUNT; i++) {
            int at = NAMES[i].hashCode() * mul >>> 32 - BITS;
            if (SLOT[at] >= 0) {
               break;
            }
            SLOT[at] = (byte)i;
         }
         if (i == COUNT) {
            return mul;
         }
      }
      java.util.Arrays.fill(SLOT, (byte)-1); // no name has a number then: every question goes to the map
      return 1;
   }

   /** The ordinal of the part with this exact name, -1 for any other name. */
   public static int of(String name) {
      int at = SLOT[name.hashCode() * MUL >>> 32 - BITS];
      return at >= 0 && NAMES[at].equals(name) ? at : -1;
   }

   /** "Tire" + wheel without making a string for the four usual wheels. */
   public static String tire(String wheel) {
      if (wheel != null) {
         switch (wheel) {
            case "FrontLeft": return "TireFrontLeft";
            case "FrontRight": return "TireFrontRight";
            case "RearLeft": return "TireRearLeft";
            case "RearRight": return "TireRearRight";
         }
      }
      return "Tire" + wheel;
   }

   /** "Suspension" + wheel, the same. */
   public static String suspension(String wheel) {
      if (wheel != null) {
         switch (wheel) {
            case "FrontLeft": return "SuspensionFrontLeft";
            case "FrontRight": return "SuspensionFrontRight";
            case "RearLeft": return "SuspensionRearLeft";
            case "RearRight": return "SuspensionRearRight";
         }
      }
      return "Suspension" + wheel;
   }
}
