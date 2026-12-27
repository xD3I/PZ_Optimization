package pzopt;

/** pixelLight's lattice above the ground: which light an empty square shows (PixelLight.airLends, the half black tree crowns). */
public final class AirLightTest {
   public static void main(String[] args) {
      // the fault: never seen air over ground in plain view takes the ground's light
      Check.check(PixelLight.airLends(0.0F, 1.0F, true) == 1.0F, "black air over lit ground");
      Check.check(PixelLight.airLends(0.5F, 1.0F, true) == 1.0F, "half faded air over lit ground");
      // what was right stays: air in sight, air over ground just as dark, air over a room
      Check.check(PixelLight.airLends(1.0F, 1.0F, true) == 1.0F, "air in sight");
      Check.check(PixelLight.airLends(0.0F, 0.0F, true) == 0.0F, "nothing seen here");
      Check.check(PixelLight.airLends(0.6F, 0.4F, true) == 0.6F, "ground darker than the air");
      Check.check(PixelLight.airLends(0.0F, 1.0F, false) == 0.0F, "over a room");
      System.out.println("AirLightTest ok");
   }
}
