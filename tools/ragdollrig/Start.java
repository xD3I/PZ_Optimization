import pzopt.*;
import zombie.core.physics.Bullet;
/** Joint gaps (m) and bend-axis error (degrees) in the frame a ragdoll starts, per pose, for the fitted table. */
public class Start {
   static float[] q(float[] t, int o) { return RigWorld.qmul(RigWorld.axis(0,0,1,t[o+2]), RigWorld.qmul(RigWorld.axis(0,1,0,t[o+1]), RigWorld.axis(1,0,0,t[o]))); }
   public static void main(String[] a) throws Exception {
      RigWorld.open(); var clips = RigWorld.clips("Zombie_Walk","Zombie_Idle","Zombie_Lunge","Zombie_Idle_FloorOnBack"); clips.put("TPose", RigWorld.tpose); float[] b = new float[77]; int id = 1; float[] t = RagdollJoints.FITTED;
      for (var c : clips.entrySet()) for (float yaw : new float[]{0, 1.3F}) {
         RigWorld.add(id, 324.5F, 324.5F, yaw, c.getValue(), Math.min(.4F, c.getValue().dur())); RigWorld.read(id, b); StringBuilder s = new StringBuilder();
         for (int j = 0; j < 10; j++) { int o = j*18, A = (int)t[o+1], B = (int)t[o+2]; float[] u = Frames.rot(Frames.q(b,A), t[o+9],t[o+10],t[o+11]), v = Frames.rot(Frames.q(b,B), t[o+12],t[o+13],t[o+14]); double g = 0; for (int i = 0; i < 3; i++) { double d = b[A*7+i]+u[i]-b[B*7+i]-v[i]; g += d*d; }
            float[] za = Frames.rot(RigWorld.qmul(Frames.q(b,A), q(t,o+3)),0,0,1), zb = Frames.rot(RigWorld.qmul(Frames.q(b,B), q(t,o+6)),0,0,1); double dot = za[0]*zb[0]+za[1]*zb[1]+za[2]*zb[2];
            s.append(String.format(" %s %.2f/%.0f", RigWorld.PART[B], Math.sqrt(g), Math.toDegrees(Math.acos(Math.max(-1,Math.min(1,dot)))))); }
         System.out.printf("%-24s %.1f%s%n", c.getKey(), yaw, s); Bullet.removeRagdoll(id++);
      }
   }
}
