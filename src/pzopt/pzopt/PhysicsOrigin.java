package pzopt;

/**
 * {@code physicsOriginNear}: the physics library's zero point beside the player instead of 64,000 squares away. The game puts it at
 * the lowest map cell (-250), so a body at square 8,027 sits at 72,027, where a float only resolves 7.8 mm: every body of a
 * ragdoll (and every car) jumps between places 7.8 mm apart, and the solver keeps pushing against its own rounding. The library
 * takes the origin as a parameter and the game's Java converts with the same two fields everywhere, so only they change.
 * Chosen once when a world loads; a player who walks to the far corner of the map is still 20,000 squares from it (2 mm) at worst.
 */
public final class PhysicsOrigin {
   private PhysicsOrigin() {
   }

   private static final int CELL = 256; // squares

   /** The whole cell in the middle of a chunk grid that starts at chunk {@code first}, in squares. */
   public static int near(int first, int chunks) {
      return Math.floorDiv((first + chunks / 2) * 8, CELL) * CELL;
   }

   /** Millimetres between two neighbouring positions at a square, with the physics origin at {@code origin}. */
   public static float step(float square, float origin) {
      return Math.ulp(square - origin) * 1000F;
   }

   public static void log(float x, float y) {
      Log.info("physics origin at " + (int)x + "," + (int)y + " (the game's: -64000,-64000)");
   }
}
