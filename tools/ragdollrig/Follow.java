import pzopt.*;
import zombie.core.physics.Bullet;
/** Joint gaps and hinge axis error of the fitted table along one fall; arg: a joint to test alone with the game's data for the rest (-1 = all fitted). */
public class Follow {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); float[] b = new float[77], t = RagdollJoints.FITTED; RigWorld.joints(RagdollJoints.upload(true));
      var m = new RagdollMuscles(t, RagdollJoints.MEANT, Tune.PARTS);
      RigWorld.add(1, 324.5F, 324.5F, 0, RigWorld.clips("Zombie_Walk").get("Zombie_Walk"), .4F);
      for (int s = 0; s <= 100; s++) {
         RigWorld.read(1, b);
         if (s < 6 || s == 10 || s == 20 || s == 50 || s == 100) { System.out.printf("%3d", s); for (int j = 0; j < 10; j++) { int o = j*18, A=(int)t[o+1], B=(int)t[o+2]; float[] u = Frames.rot(Frames.q(b,A),t[o+9],t[o+10],t[o+11]), v = Frames.rot(Frames.q(b,B),t[o+12],t[o+13],t[o+14]); double g=0; for (int i=0;i<3;i++){double d=b[A*7+i]+u[i]-b[B*7+i]-v[i]; g+=d*d;}
            float[] za = Frames.rot(RigWorld.qmul(Frames.q(b,A), Start.q(t,o+3)),0,0,1), zb = Frames.rot(RigWorld.qmul(Frames.q(b,B), Start.q(t,o+6)),0,0,1); double dot = za[0]*zb[0]+za[1]*zb[1]+za[2]*zb[2];
            System.out.printf(" | %s %.2f %s", RigWorld.PART[B], Math.sqrt(g), t[o]==4 ? String.format("ax%.0f a%.2f", Math.toDegrees(Math.acos(Math.max(-1,Math.min(1,dot)))), m.hingeAngle(j,b)) : String.format("u%.1f", m.use(j,b))); } System.out.println(); }
         Bullet.stepSimulation(.01F, 0, 0F);
      }
   }
}
