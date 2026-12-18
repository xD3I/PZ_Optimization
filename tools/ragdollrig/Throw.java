import zombie.core.physics.Bullet;
import pzopt.*;

/** How far an explosion's hit throws a body: speed of its centre of mass after the hit and the distance, by joint table, muscles and ragdollSolid's sharing. */
public class Throw {
   static final java.util.Random DICE = new java.util.Random(5);
   public static void main(String[] a) throws Exception {
      RigWorld.open(); int id = 1; var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = mass();
      float imp = a.length > 0 ? Float.parseFloat(a[0]) : 700, up = a.length > 1 ? Float.parseFloat(a[1]) : 70;
      for (int mode = 0; mode < 6; mode++) { boolean fit = (mode & 1) == 1, share = mode >= 4, mus = mode == 3 || mode == 5; if (mode == 2) continue;
         RigWorld.joints(fit ? RagdollJoints.upload(mus) : null); var ms = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS);
         for (int when : new int[] {0, 2}) { double[] v = new double[4]; double trav = 0, top = 0; int n = 0; StringBuilder by = new StringBuilder();
         for (int part = 0; part < 11; part++) { double pt = 0; for (int k = 0; k < 6; k++) { float yaw = k * 1.047F;
            RigWorld.add(id, 324.5F, 324.5F, yaw, c, .1F * k); float[] b = new float[77], o = new float[33]; var s = new RagdollMuscles.State(); RigWorld.read(id, b); double x0 = com(b, M, 0), h0 = com(b, M, 1), px = x0, hi = 0;
            for (int i = 0; i < 400; i++) {
               if (i == when) { Bullet.applyImpulse(id, part, new float[] {imp, up, 0, 0, 0, 0}); if (share && RagdollSolid.spread(part, imp, up, 0, DICE, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0}); }
               if (mus && i != when) { RigWorld.read(id, b); if (ms.step(s, b, .01F, o)) Tune.couple(id, b, o); }
               Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(id, b); double x = com(b, M, 0); int j = i - when; if (j == 0) v[0] += (x - px) / .01; if (j == 2) v[1] += (x - px) / .01; if (j == 10) v[2] += (x - px) / .01; if (j == 30) v[3] += (x - px) / .01; px = x; hi = Math.max(hi, com(b, M, 1) - h0);
            }
            pt += px - x0; trav += px - x0; top += hi; n++; Bullet.removeRagdoll(id++); } by.append(String.format(" %s %.1f", RigWorld.PART[part], pt / 6)); }
         System.out.printf("%-7s %-8s %-6s hit at step %d | centre m/s: 1st %4.1f 3rd %4.1f 0.1 s %4.1f 0.3 s %4.1f | thrown %.2f m, rises %.2f |%s%n", fit ? "fitted" : "game", mus ? "muscles" : "", share ? "shared" : "", when, v[0]/n, v[1]/n, v[2]/n, v[3]/n, trav/n, top/n, by); }
      }
   }
   static float[] mass() throws Exception { var f = RagdollSolid.class.getDeclaredField("MASS"); f.setAccessible(true); return (float[])f.get(null); }
   static double com(float[] b, float[] M, int axis) { double s = 0, m = 0; for (int p = 0; p < 11; p++) { s += b[p*7+axis] * M[p]; m += M[p]; } return s / m; }
}
