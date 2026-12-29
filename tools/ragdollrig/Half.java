import zombie.core.physics.Bullet;

/**
 * The waist joint let go (ragdollLimbsWaist): which body each bone of the skeleton follows once the library has cut pelvis from spine. The upper half is thrown,
 * so a bone that stays with the legs and one that goes with the chest are metres apart.
 */
public class Half {
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      RigWorld.joints(pzopt.RagdollJoints.upload(true));
      var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle");
      float[] b = new float[77], w0 = new float[RigWorld.N * 7], w = new float[RigWorld.N * 7];
      for (int cut = 0; cut < 2; cut++) {
         RigWorld.add(3, 324.5F, 324.5F, 0, c, .1F);
         for (int i = 0; i < 200; i++) {
            if (i == 2 && cut == 1) {
               Bullet.detachConstraint(3, 0);
            }
            if (i == 3) {
               for (int p : new int[] {1, 2, 7, 8, 9, 10}) {
                  float m = Throw.mass()[p] / .0143F;
                  Bullet.applyImpulse(3, p, new float[] {4 * m, 2 * m, 0, 0, 0, 0});
               }
            }
            Bullet.stepSimulation(.01F, 0, 0F);
            RigWorld.read(3, b);
            if (i == 1) {
               pzopt.RagdollPose.world(RigWorld.PARENT, RigWorld.ONE, 324.5F, .01F, 324.5F, 0F, w0);
            }
         }
         pzopt.RagdollPose.world(RigWorld.PARENT, RigWorld.ONE, 324.5F, .01F, 324.5F, 0F, w);
         System.out.printf("%s: spine body %.2f m from the pelvis, l_thigh %.2f, head %.2f, l_fore %.2f%n", cut == 1 ? "cut" : "whole", Cut.dist(b, 7, b, 0), Cut.dist(b, 21, b, 0), Cut.dist(b, 14, b, 0), Cut.dist(b, 56, b, 0));
         for (int k = 0; k < RigWorld.N; k++) {
            int near = 0;
            for (int p = 1; p < 11; p++) {
               near = Cut.dist(w, k * 7, b, p * 7) < Cut.dist(w, k * 7, b, near * 7) ? p : near;
            }
            System.out.printf("  %-18s pelvis %.2f spine %.2f nearest %-7s %.2f%n", RigWorld.BONES[k], Cut.dist(w, k * 7, b, 0), Cut.dist(w, k * 7, b, 7), RigWorld.PART[near], Cut.dist(w, k * 7, b, near * 7));
         }
         Bullet.removeRagdoll(3);
      }
   }
}
