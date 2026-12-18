import zombie.core.physics.Bullet;

/**
 * Bullet.detachConstraint (ragdollLimbs): does a cut joint let its part go, does the skeleton the library hands out follow the part, is the joint whole again
 * when the same id comes back, and does cutting the same joint twice, or a body that is then removed, do any harm.
 */
public class Cut {
   static final int[][] LIMB = {{}, {}, {5, 6}, {20, 21, 22, 23}, {21, 22, 23}, {24, 25, 26, 27}, {25, 26, 27}, {8, 9, 10, 11, 12}, {9, 10, 11, 12}, {14, 15, 16, 17, 18}, {15, 16, 17, 18}}; // the bones of every part and below, RigWorld.BONES

   public static void main(String[] a) throws Exception {
      RigWorld.open();
      RigWorld.joints(pzopt.RagdollJoints.upload(true));
      var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle");
      float[] b = new float[77];
      for (int cut = 0; cut < 2; cut++) {
         for (int part = 2; part < 11; part++) {
            int id = 7;
            RigWorld.add(id, 324.5F, 324.5F, 0, c, .1F);
            for (int i = 0; i < 300; i++) {
               if (i == 2 && cut == 1) {
                  Bullet.detachConstraint(id, part - 1);
               }
               if (i == 3) {
                  Bullet.applyImpulse(id, part, new float[] {30, 12, 5, 0, 0, 0});
               }
               Bullet.stepSimulation(.01F, 0, 0F);
               RigWorld.read(id, b);
            }
            float[] w = new float[RigWorld.N * 7];
            pzopt.RagdollPose.world(RigWorld.PARENT, RigWorld.ONE, 324.5F, .01F, 324.5F, 0F, w);
            StringBuilder s = new StringBuilder();
            for (int bone : LIMB[part]) {
               s.append(String.format(" %s %.2f", RigWorld.BONES[bone].substring(6), dist(w, bone * 7, b, part * 7)));
            }
            System.out.printf("%-5s %-7s part to pelvis %5.2f m; its bones to the part:%s; pelvis bone to pelvis %.2f, neck to spine %.2f%n", cut == 1 ? "cut" : "whole", RigWorld.PART[part], dist(b, part * 7, b, 0), s,
                  dist(w, 14, b, 0), dist(w, 35, b, 7));
            Bullet.removeRagdoll(id); // the next one has the same id
         }
      }
      // many bodies, every joint cut, twice, also after the body is asleep; ids used again
      for (int round = 0; round < 300; round++) {
         for (int id = 1; id <= 6; id++) {
            RigWorld.add(id, 320.5F + id, 324.5F, 0, c, .1F);
         }
         for (int i = 0; i < 40; i++) {
            if (i == round % 40) {
               for (int id = 1; id <= 6; id++) {
                  for (int j = 0; j < 10; j++) {
                     if ((round + id + j) % 3 != 0) {
                        Bullet.detachConstraint(id, j);
                        if (round % 2 == 0) {
                           Bullet.detachConstraint(id, j);
                        }
                     }
                  }
               }
            }
            Bullet.stepSimulation(.01F, 0, 0F);
         }
         for (int id = 1; id <= 6; id++) {
            RigWorld.read(id, b);
            if (!Float.isFinite(b[0])) {
               System.out.println("not finite in round " + round);
            }
            Bullet.removeRagdoll(id);
         }
      }
      System.out.println("300 rounds of 6 bodies with about 40 cuts each: done");
   }

   static float dist(float[] a, int i, float[] b, int j) {
      return (float)Math.sqrt(Math.pow(a[i] - b[j], 2) + Math.pow(a[i + 1] - b[j + 1], 2) + Math.pow(a[i + 2] - b[j + 2], 2));
   }
}
