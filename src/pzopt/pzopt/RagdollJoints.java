package pzopt;

/**
 * {@code ragdollJoints}: ragdoll joints that fit the skeleton. The game's table (media/scripts/ragdolls/ragdoll_constraints.txt)
 * is written for bodies whose x axis points to the right; the library builds them with x pointing forward, so in the first 0.1 s
 * the solver turns every zombie's trunk a quarter against its legs, throws its arms up and pulls the shoulders out. Here every pivot is the
 * skeleton's own joint and every hinge bends the way the limb does, in the bodies' real axes, with a person's ranges.
 *
 * <p>Both tables are printed by tools/ragdollrig/Fit (the game's T-pose, the bodies the library builds from it). One joint a
 * row: type (4 hinge, 5 cone and twist), part A, part B, axis A, axis B (Euler), pivot in A, pivot in B, limits.
 */
public final class RagdollJoints {
   private RagdollJoints() {
   }

   /** Sum over the game's table (42.23) the fit was made against, see {@link #sum}. */
   private static final int GAME_TABLE = -1273877618;

   /** Is this the joint table the fit was made against? A mod's or an update's own joints are left alone. */
   public static boolean fits(float[] table) {
      return sum(table) == GAME_TABLE;
   }

   /** Order-dependent sum of a table rounded to 1e-3. */
   public static int sum(float[] table) {
      int h = 17;
      for (float f : table) {
         h = h * 31 + Math.round(f * 1000F);
      }
      return h;
   }

   /**
    * In the bodies' axes, as the library takes them. The limits here are where a joint stops for good: as far as weight or a blow can force
    * it, past the range a person moves it themselves (MEANT), where {@link RagdollMuscles} already pushes back.
    */
   public static final float[] FITTED = {
      4F, 0F, 1F,   0.0056F, -0.0748F, -0.0752F,  0.0122F, -0.1095F, -0.1108F,  0.0071F, 0.0597F, 0.0005F,  -0.0011F, -0.1196F, -0.0001F, -0.7500F, 1.1000F, 0.0000F, // pelvis - spine
      5F, 1F, 2F,   -1.6773F, -0.0283F, 1.3122F,  0.0000F, 0.0000F, 3.1416F,  -0.0100F, 0.0761F, -0.0011F,  0.0589F, -0.0000F, 0.0126F, 0.7500F, 0.7500F, 1.0500F, // spine - head
      5F, 0F, 3F,   1.6406F, -0.0274F, -1.1967F,  1.5136F, 0.0000F, -1.5708F,  0.0054F, -0.1772F, -0.0826F,  0.0006F, 0.0791F, 0.0011F, 0.6000F, 1.1000F, 0.6000F, // pelvis - l_thigh
      4F, 3F, 4F,   0.0000F, 0.0572F, 0.0000F,  0.0000F, 0.1528F, -0.0000F,  0.0006F, -0.2771F, 0.0011F,  0.0015F, 0.0677F, 0.0009F, -0.1700F, 2.4500F, 0.0000F, // l_thigh - l_calf
      5F, 0F, 5F,   1.6406F, -0.0274F, -1.1967F,  1.5255F, -0.0000F, -1.5708F,  -0.0070F, -0.1772F, 0.0825F,  0.0005F, 0.0791F, -0.0012F, 0.6000F, 1.1000F, 0.6000F, // pelvis - r_thigh
      4F, 5F, 6F,   -0.0000F, 0.0453F, 0.0000F,  -0.0000F, 0.1211F, -0.0000F,  0.0005F, -0.2771F, -0.0012F,  0.0012F, 0.0677F, -0.0013F, -0.1700F, 2.4500F, 0.0000F, // r_thigh - r_calf
      5F, 1F, 7F,   2.3498F, 0.6186F, -1.1687F,  -1.5654F, -0.0000F, 1.5707F,  0.0030F, 0.0396F, -0.1548F,  0.0000F, -0.0503F, -0.0099F, 1.3500F, 1.3500F, 1.4500F, // spine - l_arm
      4F, 7F, 8F,   0.0000F, 0.0054F, -0.0001F,  -0.0000F, -0.0069F, 0.0000F,  0.0001F, 0.1553F, -0.0099F,  -0.0001F, -0.0501F, -0.0099F, -0.1700F, 2.5500F, 0.0000F, // l_arm - l_fore
      5F, 1F, 9F,   1.0552F, -0.6887F, -1.3296F,  -0.1225F, 0.0001F, 1.5708F,  -0.0309F, 0.0396F, 0.1517F,  0.0099F, -0.0503F, 0.0011F, 1.3500F, 1.3500F, 1.4500F, // spine - r_arm
      4F, 9F, 10F,   -0.0006F, 1.4483F, -0.0006F,  -0.0001F, -1.3641F, 0.0001F,  0.0099F, 0.1553F, 0.0011F,  -0.0097F, -0.0501F, 0.0019F, -0.1700F, 2.5500F, 0.0000F, // r_arm - r_fore
   };

   /** What the library gets: the fitted joints, with the forced range only when muscles push back inside it. 22 floats a joint, joint order. */
   public static float[] upload(boolean muscles) {
      int n = RagdollMuscles.JOINT_FLOATS;
      float[] t = new float[RagdollMuscles.JOINTS * 22]; // RagdollScript.uploadConstraints: joint, the 18 floats, an unused second limit
      for (int j = 0; j < RagdollMuscles.JOINTS; j++) {
         t[j * 22] = j;
         System.arraycopy(FITTED, j * n, t, j * 22 + 1, n);
         if (!muscles) {
            System.arraycopy(MEANT, j * n + 15, t, j * 22 + 16, 3);
         }
      }
      return t;
   }

   /** The same joints in the person's axes (x right, y up, -z forward; an arm's y runs to the hand): what an angle means, with the everyday range. */
   public static final float[] MEANT = {
      4F, 0F, 1F,   0.0000F, 1.5705F, 0.0000F,  0.0000F, 1.5705F, 0.0000F,  0.0071F, 0.0597F, 0.0005F,  -0.0011F, -0.1196F, -0.0001F,  -0.5000F, 0.9000F, 0.0000F, // pelvis - spine
      5F, 1F, 2F,   0.0000F, 0.1500F, 1.5708F,  0.0000F, 0.0000F, 1.5708F,  -0.0100F, 0.0761F, -0.0011F,  0.0589F, -0.0000F, 0.0126F,  0.6000F, 0.6000F, 0.9000F, // spine - head
      5F, 0F, 3F,   0.0000F, 0.4500F, -1.5708F,  0.0000F, -0.0000F, -1.5708F,  0.0054F, -0.1772F, -0.0826F,  0.0006F, 0.0791F, 0.0011F,  0.4500F, 0.9000F, 0.4500F, // pelvis - l_thigh
      4F, 3F, 4F,   0.0000F, 1.5705F, 0.0000F,  0.0000F, 1.5705F, 0.0000F,  0.0006F, -0.2771F, 0.0011F,  0.0015F, 0.0677F, 0.0009F,  -0.0500F, 2.3000F, 0.0000F, // l_thigh - l_calf
      5F, 0F, 5F,   0.0000F, 0.4500F, -1.5708F,  0.0000F, -0.0000F, -1.5708F,  -0.0070F, -0.1772F, 0.0825F,  0.0005F, 0.0791F, -0.0012F,  0.4500F, 0.9000F, 0.4500F, // pelvis - r_thigh
      4F, 5F, 6F,   0.0000F, 1.5705F, 0.0000F,  0.0000F, 1.5705F, 0.0000F,  0.0005F, -0.2771F, -0.0012F,  0.0012F, 0.0677F, -0.0013F,  -0.0500F, 2.3000F, 0.0000F, // r_thigh - r_calf
      5F, 1F, 7F,   0.3735F, 0.3406F, -2.2766F,  0.0000F, 0.0000F, 1.5708F,  0.0030F, 0.0396F, -0.1548F,  0.0000F, -0.0503F, -0.0099F,  1.1500F, 1.1500F, 1.2000F, // spine - l_arm
      4F, 7F, 8F,   0.0000F, 1.5705F, 0.0000F,  0.0000F, 1.5705F, 0.0000F,  0.0001F, 0.1553F, -0.0099F,  -0.0001F, -0.0501F, -0.0099F,  -0.0500F, 2.4000F, 0.0000F, // l_arm - l_fore
      5F, 1F, 9F,   -0.3735F, 0.3406F, -0.8650F,  0.0000F, 0.0000F, 1.5708F,  -0.0309F, 0.0396F, 0.1517F,  0.0099F, -0.0503F, 0.0011F,  1.1500F, 1.1500F, 1.2000F, // spine - r_arm
      4F, 9F, 10F,   0.0000F, 1.5705F, 0.0000F,  0.0000F, 1.5705F, 0.0000F,  0.0099F, 0.1553F, 0.0011F,  -0.0097F, -0.0501F, 0.0019F,  -0.0500F, 2.4000F, 0.0000F, // r_arm - r_fore
   };
}
