package pzopt;

/** physicsOriginNear: a whole cell beside the chunk grid, also left of and above square 0, and what it does for the resolution. */
public class PhysicsOriginTest {
   public static void main(String[] args) {
      check(PhysicsOrigin.near(1003 - 6, 13) == 7936, "Rosewood's chunk 1003 lies in the cell from 7936");
      check(PhysicsOrigin.near(-6, 13) == 0, "the grid's middle at chunk 0");
      check(PhysicsOrigin.near(-20, 13) == -256, "left of square 0: the cell below, not towards zero");
      for (int c = -2000; c < 3000; c += 7) {
         int o = PhysicsOrigin.near(c, 19), mid = (c + 9) * 8;
         check(o % 256 == 0 && mid - o >= 0 && mid - o < 256, "chunk " + c + " -> " + o);
      }
      check(PhysicsOrigin.step(8027F, -64000F) > 7F, "the game's origin: 7.8 mm");
      check(PhysicsOrigin.step(8027F, 7936F) < 0.01F, "beside the player: under 0.01 mm");
      check(PhysicsOrigin.step(19000F, 0F) < 2F, "the far corner of the map: under 2 mm");
      System.out.println("PhysicsOriginTest OK");
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
