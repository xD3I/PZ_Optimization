import pzopt.*; import zombie.core.physics.Bullet; import java.util.*;
/** Native facts RagdollDrag relies on: the skeleton the library gives follows the root it is told, without moving the bodies; what a joint table uploaded under a live ragdoll does to it. */
public class DragPose {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); var c = RigWorld.clips("Bob_WalkBwdDragged").get("Bob_WalkBwdDragged"); float x = 344.5F, y = 344.5F; float[] b = new float[77], b2 = new float[77];
      RigWorld.joints(RagdollJoints.upload(true));
      float[] in = RigWorld.pose(c, 0); RigWorld.add(1, x, y, .3F, c, 0);
      for (int k = 0; k < 3; k++) { float dx = k == 1 ? .4F : 0, dy = k == 1 ? -.3F : 0, yaw = k == 1 ? 1.4F : .3F; if (k == 2) for (int i = 0; i < 60; i++) Bullet.stepSimulation(.01F, 0, 0F);
         turn(1, x + dx, y + dy, yaw); RigWorld.read(1, b); float[] o = RigWorld.ONE.clone(), w = DragGeometry.fk(o, x + dx, y + dy, yaw);
         System.out.println(k == 0 ? "at the start" : k == 1 ? "root moved" : "after 0.6 s");
         for (int i : new int[] {0, 1, 2, 3, 34}) { System.out.printf("   %-16s in", RigWorld.BONES[i]); for (int q = 0; q < 7; q++) System.out.printf(" %6.3f", in[i*7+q]); System.out.print("   out"); for (int q = 0; q < 7; q++) System.out.printf(" %6.3f", o[i*7+q]); System.out.printf("   world %.3f %.3f %.3f%n", w[i*7] - x, w[i*7+1], w[i*7+2] - y); }
         System.out.printf("   pelvis body %.3f %.3f %.3f  l_calf body %.3f %.3f %.3f, its bone's middle %.3f %.3f %.3f%n", b[0] - x, b[1], b[2] - y, b[28] - x, b[29], b[30] - y, (w[21*7] + w[22*7]) / 2 - x, (w[21*7+1] + w[22*7+1]) / 2, (w[21*7+2] + w[22*7+2]) / 2 - y); }
      Bullet.removeRagdoll(1);
      for (int h : new int[] {6, 10, 20}) { float[] same = new float[2], mid = new float[2], first = new float[2]; for (int rep = 0; rep < 6; rep++) { float[][] r = new float[4][]; for (int k = 0; k < 4; k++) { int id = 100 + rep * 4 + k; RigWorld.joints(k == 3 ? RagdollJoints.upload(true) : null); RigWorld.add(id, x, y, .3F, c, 0); for (int i = 0; i < h; i++) { if (k == 2 && i == 1) RigWorld.joints(RagdollJoints.upload(true)); Bullet.stepSimulation(.01F, 0, 0F); } r[k] = RigWorld.read(id, new float[77]).clone(); Bullet.removeRagdoll(id); }
         for (int k = 1; k < 4; k++) { float m = 0; for (int p = 0; p < 11; p++) m = Math.max(m, dist(r[0], p * 7, r[k], p * 7)); float[] t = k == 1 ? same : k == 2 ? mid : first; t[0] += m / 6; t[1] = Math.max(t[1], m); } }
         System.out.printf("%d steps, game joints vs: again %.4f (max %.4f), table changed under it at step 1 %.4f (max %.4f), new table from the start %.4f (max %.4f)%n", h, same[0], same[1], mid[0], mid[1], first[0], first[1]); }
   }
   static void turn(int id, float x, float y, float yaw) { float[] q = RigWorld.axis(0, 1, 0, -yaw); Bullet.updateRagdoll(id, x, .01F, y, q[0], q[1], q[2], q[3]); }
   static float dist(float[] a, int i, float[] b, int j) { float s = 0; for (int k = 0; k < 3; k++) s += (a[i+k] - b[j+k]) * (a[i+k] - b[j+k]); return (float)Math.sqrt(s); }
}
