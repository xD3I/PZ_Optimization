import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;

/** ragdollMelee: when a felled body counts as lying still, for limits of movement (m per look, m for a part on the ground, looks of 0.1 s), and how far it would still have sunk: what freezes in the air. */
public class Loot {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); var set = RigWorld.clips(Tune.CLIPS); int id = 10;
      float[][] lim = {{.015F, .05F, 3}, {.02F, .06F, 2}, {.03F, .08F, 2}, {.04F, .1F, 2}, {.05F, .12F, 2}};
      float[][] at = new float[lim.length][], sink = new float[lim.length][], worst = new float[lim.length][]; int N = 120; for (int l = 0; l < lim.length; l++) { at[l] = new float[N]; sink[l] = new float[N]; }
      for (int k = 0; k < N; k++) { var r = new Random(k * 31 + 5); var c = set.get(Tune.CLIPS[k % 3]); id++; RigWorld.add(id, RigWorld.X, RigWorld.Y, r.nextFloat() * 6.28F, c, r.nextFloat() * .8F * c.dur());
         float[] b = new float[77], o = new float[33], d = new float[3]; var st = new RagdollMuscles.State(); RigWorld.read(id, b); double h = r.nextFloat() * 6.28; float j = new float[]{9.5F, 17, 28, 34, 48, 100}[k % 6]; int way = k % 6 == 3 ? 3 : k % 6 == 0 || k % 6 == 5 ? 0 : 1, part = k % 6 == 0 || k % 6 == 5 ? 1 : 2;
         RagdollBlow.direction(way, (float)Math.cos(h), (float)Math.sin(h), d); float[][] last = new float[lim.length][33], pose = new float[lim.length][]; int[] still = new int[lim.length];
         for (int i = 0; i < 700; i++) { if (i % 2 == 0) { RigWorld.read(id, b); Arrays.fill(o, 0);
               if (i == 0) { RagdollBlow.strike(b, part, d[0], d[1], d[2], j, false, o); RagdollBlow.knees(b, j, o); for (int q = 0; q < 11; q++) Bullet.applyImpulse(id, q, new float[]{o[q*3], o[q*3+1], o[q*3+2], 0, 0, 0}); m.step(st, b, .02F, o); m.kick(b, part, d[0], d[1], d[2], RagdollBlow.limbSpeed(j), new float[]{r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()}, o); Tune.couple(id, b, o); }
               else if (Bullet.getRagdollSimulationState(id) == 1) { if (m.step(st, b, .02F, o)) Tune.couple(id, b, o); if (RagdollMuscles.landing(st)) for (int q = 2; q < 11; q++) Bullet.applyImpulse(id, q, new float[]{0, -RagdollMuscles.weight(q, .02F), 0, 0, 0, 0}); } }
            if (i % 10 == 0) for (int l = 0; l < lim.length; l++) if (pose[l] == null) { if (RagdollSolid.moved(last[l], b, lim[l][0], lim[l][1])) still[l] = 0; else if (++still[l] >= lim[l][2] && (l == 0 || i > 120)) { pose[l] = b.clone(); at[l][k] = i * .01F; } }
            Bullet.stepSimulation(.01F, 0, 0F); }
         RigWorld.read(id, b); for (int l = 0; l < lim.length; l++) { if (pose[l] == null) { at[l][k] = 7; continue; } float w = 0; for (int q = 0; q < 11; q++) w = Math.max(w, pose[l][q*7+1] - b[q*7+1]); sink[l][k] = w; }
         Bullet.removeRagdoll(id); }
      for (int l = 0; l < lim.length; l++) { Arrays.sort(at[l]); Arrays.sort(sink[l]); System.out.printf("%.3f %.2f m, %.0f looks: still after %.2f s (median), %.2f (9 of 10), %.2f (latest); a part would have sunk %.1f cm (median), %.1f (9 of 10), %.1f (most)%n", lim[l][0], lim[l][1], lim[l][2], at[l][N/2], at[l][N*9/10], at[l][N-1], 100*sink[l][N/2], 100*sink[l][N*9/10], 100*sink[l][N-1]); }
   }
}
