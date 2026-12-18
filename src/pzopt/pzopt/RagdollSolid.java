package pzopt;

/**
 * {@code ragdollSolid} (2026-12-17), the maths: why ragdolls end up stuck in fences and cars, and what keeps them out. Two causes, both measured with the game's
 * own library (tools/ragdollrig/Clipping, Blast): (1) the game puts a hit's whole impulse on one body part; a pipe bomb (700) throws a forearm at 274 m/s,
 * 2.7 m in one physics step, through any wall (0.1 m thick). {@link #spread} leaves that part what it can take and gives the rest to the whole body by mass, up to
 * what the game's hit comes to in the end. (2) A part that is past a wall when the ragdoll starts is held there by the wall: {@link #shift} says how far the body has to
 * start back from it. The game side is {@link RagdollTension}.
 */
public final class RagdollSolid {
   public static final int PARTS = 11;
   /** ragdoll_bodypartinfo.txt, by RagdollBodyPart; they add up to one. */
   static final float[] MASS = {0.1481F, 0.3111F, 0.0823F, 0.11125F, 0.0643F, 0.11125F, 0.0643F, 0.03075F, 0.02295F, 0.03075F, 0.02295F};
   /** Speed an impulse of 1 gives a mass of 1 in the library, m/s (measured). */
   static final float SPEED_PER_IMPULSE = 0.0143F;
   /** The most a hit may throw its one part at, m/s: 0.12 m a step, less than a wall and the limb are thick. */
   public static float partSpeed = 12F;
   /**
    * The most a shared hit may throw the whole body at, m/s: what the library's speed limit for one part (Ragdoll::clampVelocity, at every read, so once a frame)
    * leaves of a pipe bomb's 10 m/s at usual frame rates.
    */
   public static float bodySpeed = 5F;
   /** How much the parts' shares of a hit differ, 0 = all alike, 1 = from nothing to double. */
   public static float uneven = 0.75F;
   /** Room between a limb's centre and the wall's middle at the start: half the wall, the limb's radius, a little air. */
   public static float clearance = 0.12F;
   /** The furthest a body starts back. */
   public static float maxShift = 0.45F;

   private RagdollSolid() {
   }

   /**
    * The impulses to add to an impulse (jx, jy, jz) the game has put on one part, 3 floats a part into {@code out}.
    * False: the part can take it, nothing to add. With {@code dice} every part's share differs, so the body tumbles instead of gliding like a statue.
    */
   public static boolean spread(int part, float jx, float jy, float jz, java.util.Random dice, float[] out) {
      if (part < 0 || part >= PARTS) {
         return false;
      }
      float j = (float)Math.sqrt(jx * jx + jy * jy + jz * jz), most = partSpeed * MASS[part] / SPEED_PER_IMPULSE;
      if (!(j > most) || Float.isInfinite(j)) {
         return false;
      }
      float keep = Math.max(most / j, Math.min(1F, bodySpeed / (j * SPEED_PER_IMPULSE))), rest = keep - most / j, all = 0F;
      for (int p = 0; p < PARTS; p++) {
         out[p] = MASS[p] * (dice == null ? 1F : 1F + uneven * (2F * dice.nextFloat() - 1F));
         all += out[p];
      }
      for (int p = PARTS - 1; p >= 0; p--) { // from the end: the shares are still in out[0..10]
         float s = rest * out[p] / all - (p == part ? 1F - most / j : 0F);
         out[p * 3] = jx * s;
         out[p * 3 + 1] = jy * s;
         out[p * 3 + 2] = jz * s;
      }
      return true;
   }

   /** A part this close to the body's lowest one lies on the ground, m. */
   static final float LOW = 0.12F;

   /**
    * Whether a part of a pose (7 floats a body) is further than {@code m} ({@code ground} for one that lies on the ground: the joints let it creep for seconds)
    * from where {@code last} (3 floats a body) has it; only then {@code last} becomes this pose, so a slow topple adds up.
    */
   public static boolean moved(float[] last, float[] b, float m, float ground) {
      boolean far = false;
      float low = Float.MAX_VALUE;
      for (int p = 0; p < PARTS; p++) {
         low = Math.min(low, b[p * 7 + 1]);
      }
      for (int p = 0; p < PARTS; p++) {
         float x = b[p * 7], y = b[p * 7 + 1], z = b[p * 7 + 2], dx = x - last[p * 3], dy = y - last[p * 3 + 1], dz = z - last[p * 3 + 2];
         float most = y - low < LOW ? ground : m;
         far |= !(dx * dx + dy * dy + dz * dz <= most * most);
      }
      for (int p = 0; far && p < PARTS; p++) {
         last[p * 3] = b[p * 7];
         last[p * 3 + 1] = b[p * 7 + 1];
         last[p * 3 + 2] = b[p * 7 + 2];
      }
      return far;
   }

   /** Half the length of each body along its own y axis, without the round ends. */
   static final float[] HALF = {0.06F, 0.08F, 0.06F, 0.19F, 0.175F, 0.19F, 0.175F, 0.12F, 0.15F, 0.12F, 0.15F};

   /** How far body {@code p} of a pose (7 floats a body: x y z, quaternion x y z w) reaches from its centre along world x (axis 0) or z (axis 2). */
   public static float reach(float[] b, int p, int axis) {
      int o = p * 7;
      float x = b[o + 3], y = b[o + 4], z = b[o + 5], w = b[o + 6];
      return HALF[p] * Math.abs(axis == 0 ? 2F * (x * y - w * z) : 2F * (y * z + w * x));
   }

   /**
    * How far, signed, a body must start back from a wall at {@code wall} along one axis so that this part is clear of it: {@code inside} is where the character
    * stands (a leaning pelvis can be past the wall too), {@code part} the part's centre, {@code reach} how far it sticks out from there.
    */
   public static float shift(float wall, float inside, float part, float reach) {
      float side = inside < wall ? -1F : 1F, past = (wall - part) * side + reach + clearance;
      return past <= 0F ? 0F : side * Math.min(maxShift, past);
   }
}
