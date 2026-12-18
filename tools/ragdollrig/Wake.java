import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;

/** ragdollMelee: does a blow on the ground move a body that ragdollSettle (setRagdollActive false) has put to sleep, with and without waking it? */
public class Wake {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = Throw.mass();
      for (int mode = 0; mode < 3; mode++) { int id = 5 + mode; RigWorld.add(id, RigWorld.X, RigWorld.Y, 1F, c, .2F); float[] b = new float[77], o = new float[33], d = new float[3];
         RigWorld.read(id, b); RagdollBlow.direction(0, 1, 0, d); RagdollBlow.strike(b, 1, 1, 0, 0, 60, false, o); for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[]{o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0});
         for (int i = 0; i < 400; i++) { if (i % 2 == 0) RigWorld.read(id, b); Bullet.stepSimulation(.01F, 0, 0F); }
         Bullet.setRagdollActive(id, false); for (int i = 0; i < 50; i++) Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(id, b); double x0 = Throw.com(b, M, 0), s0 = b[7]; int st = Bullet.getRagdollSimulationState(id);
         if (mode > 0) Bullet.setRagdollActive(id, true); Arrays.fill(o, 0); if (mode < 2) RagdollBlow.strike(b, 1, 1, 0, 0, 100, true, o); for (int p = 0; p < 11; p++) if (o[p*3] != 0) Bullet.applyImpulse(id, p, new float[]{o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0});
         float most = 0, py = b[8]; for (int i = 0; i < 100; i++) { Bullet.stepSimulation(.01F, 0, 0F); if (i % 2 == 0) RigWorld.read(id, b); most = Math.max(most, Math.abs(b[8] - py)); }
         System.out.printf("%s: state asleep %d, after the blow %d; chest moved %.3f m along, centre %.3f m, chest up or down at most %.3f m%n", new String[]{"blow on a sleeping body", "woken, then the blow", "woken, no blow"}[mode], st, Bullet.getRagdollSimulationState(id), b[7] - s0, Throw.com(b, M, 0) - x0, most); Bullet.removeRagdoll(id); }
   }
}
