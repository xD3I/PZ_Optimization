import zombie.core.physics.Bullet;
/** What the library hands back for the skeleton: bone lengths now against the pose that went in. */
public class Back {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); float[] b = new float[77], sk = new float[245]; RigWorld.add(1, 324.5F, 324.5F, 0, RigWorld.tpose, .1F);
      float[] in = RigWorld.pose(RigWorld.tpose, .1F);
      for (int s = 0; s <= 120; s++) {
         if (s == 0 || s == 10 || s == 120) { Bullet.simulateRagdollWithRigidBodyOutput(1, sk, b); System.out.println("step " + s);
            for (int i : new int[]{0,1,2,3,5,8,9,10,20,21,22}) { float x=sk[i*7],y=sk[i*7+1],z=sk[i*7+2]; System.out.printf("  %-16s in %.3f %.3f %.3f (%.3f) out %.3f %.3f %.3f (%.3f)  rot in %.2f %.2f %.2f %.2f out %.2f %.2f %.2f %.2f%n", RigWorld.BONES[i], in[i*7],in[i*7+1],in[i*7+2],Math.sqrt(in[i*7]*in[i*7]+in[i*7+1]*in[i*7+1]+in[i*7+2]*in[i*7+2]),x,y,z,Math.sqrt(x*x+y*y+z*z),in[i*7+3],in[i*7+4],in[i*7+5],in[i*7+6],sk[i*7+3],sk[i*7+4],sk[i*7+5],sk[i*7+6]); } }
         Bullet.stepSimulation(.01F, 0, 0F);
      }
   }
}
