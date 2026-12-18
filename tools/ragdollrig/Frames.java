import zombie.core.physics.Bullet;
/** Body frames and joint coordinates right after a pose is handed to the library, per facing and clip. */
public class Frames {
   static float[] conj(float[] q) { return new float[] {-q[0], -q[1], -q[2], q[3]}; }
   static float[] q(float[] b, int p) { return new float[] {b[p*7+3], b[p*7+4], b[p*7+5], b[p*7+6]}; }
   static float[] rot(float[] q, float x, float y, float z) { float[] r = RigWorld.qmul(RigWorld.qmul(q, new float[] {x, y, z, 0}), conj(q)); return r; }
   static float[] rv(float[] q) { double s = Math.sqrt(q[0]*q[0]+q[1]*q[1]+q[2]*q[2]), w = q[3]; if (w < 0) { w = -w; s = -s; } double a = 2*Math.atan2(Math.abs(s), w), k = Math.abs(s) < 1e-6 ? 0 : a / s; return new float[] {(float)(q[0]*k), (float)(q[1]*k), (float)(q[2]*k)}; }
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      float[] b = new float[77];
      int id = 1;
      for (int y = 0; y < 4; y++) {
         RigWorld.add(id, 324.5F, 324.5F, (float)(y * Math.PI / 2), RigWorld.tpose, 0.1F);
         RigWorld.read(id, b);
         float[] px = rot(q(b, 0), 1, 0, 0), py = rot(q(b, 0), 0, 1, 0), tx = rot(q(b, 3), 1, 0, 0);
         System.out.printf("yaw %d hips r-l %.2f %.2f %.2f | pelvis bodyX %.2f %.2f %.2f bodyY %.2f %.2f %.2f | l_thigh bodyX %.2f %.2f %.2f%n", y * 90, b[35]-b[21], b[36]-b[22], b[37]-b[23],
               px[0], px[1], px[2], py[0], py[1], py[2], tx[0], tx[1], tx[2]);
         Bullet.removeRagdoll(id++);
      }
      int[][] J = {{0, 1}, {1, 2}, {0, 3}, {3, 4}, {0, 5}, {5, 6}, {1, 7}, {7, 8}, {1, 9}, {9, 10}};
      var clips = RigWorld.clips("Zombie_Idle", "Zombie_Walk", "Zombie_Idle_FloorOnBack", "Zombie_Idle_FloorOnFront", "Zombie_Lunge");
      clips.put("TPose", RigWorld.tpose);
      for (var c : clips.entrySet()) {
         RigWorld.add(id, 324.5F, 324.5F, 0F, c.getValue(), Math.min(0.1F, c.getValue().dur()));
         RigWorld.read(id, b);
         System.out.println(c.getKey() + "  state " + Bullet.getRagdollSimulationState(id));
         for (int[] j : J) { float[] r = rv(RigWorld.qmul(conj(q(b, j[0])), q(b, j[1]))); float[] d = new float[3]; for (int i = 0; i < 3; i++) d[i] = b[j[1]*7+i] - b[j[0]*7+i];
            System.out.printf("   %-7s>%-7s rel rotvec (parent frame) %6.2f %6.2f %6.2f   offset %.2f %.2f %.2f%n", RigWorld.PART[j[0]], RigWorld.PART[j[1]], r[0], r[1], r[2], d[0], d[1], d[2]); }
         Bullet.removeRagdoll(id++);
      }
   }
}
