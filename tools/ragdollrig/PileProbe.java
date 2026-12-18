import pzopt.*; import zombie.core.physics.Bullet; import java.util.*;
/** Do two ragdolls touch at all in the library? One lies, one is dropped flat on it, against the same drop on bare floor; then asleep bodies, impulses and waking. */
public class PileProbe {
   static float[] z = new float[77];
   static void step(int n, int... ids) { for (int i = 0; i < n; i++) { for (int id : ids) RigWorld.read(id, z); Bullet.stepSimulation(.01F, 0, 0F); } }
   static String h(int id) { float[] b = RigWorld.read(id, new float[77]); StringBuilder s = new StringBuilder(); float m = 9; for (int p = 0; p < 11; p++) { s.append(String.format(" %.2f", b[p*7+1])); m = Math.min(m, b[p*7+1]); } return s + String.format("  lowest %.3f state %d", m, Bullet.getRagdollSimulationState(id)); }
   static void push(int id) { Bullet.applyImpulse(id, 1, new float[]{45, 20, 0, 0, 0, 0}); }
   public static void main(String[] a) throws Exception { RigWorld.open(); var cl = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); RigWorld.joints(RagdollJoints.upload(false));
      RigWorld.add(5, RigWorld.X, RigWorld.Y, 0, cl, 0); step(4, 5); push(5); step(500, 5); System.out.println("lying     " + h(5));
      RigWorld.add(6, RigWorld.X, RigWorld.Y, 0, cl, 0); step(4, 5, 6); push(6); step(500, 5, 6); System.out.println("on it     " + h(6)); System.out.println("under     " + h(5));
      Bullet.removeRagdoll(5); Bullet.removeRagdoll(6);
      RigWorld.add(7, RigWorld.X, RigWorld.Y, 0, cl, 0); float[] p = new float[77], q = new float[77]; step(1, 7); RigWorld.read(7, p); for (int i = 0; i < 3; i++) { Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(7, q); System.out.printf("free fall: pelvis vy %.4f m/s%n", (q[1] - p[1]) / .01); p = q.clone(); }
      push(7); step(500, 7); System.out.println("asleep      " + h(7));
      String[] how = {"nothing", "active true", "active false", "active false, true", "dynamics", "reset dynamics", "updateRagdoll", "dynamics + active false, true"};
      for (String w : how) { float y = RigWorld.read(7, z)[8];
         if (w.equals("active true")) Bullet.setRagdollActive(7, true); if (w.startsWith("active false")) Bullet.setRagdollActive(7, false); if (w.equals("active false, true")) Bullet.setRagdollActive(7, true);
         if (w.startsWith("dynamics")) Bullet.setRagdollBodyDynamics(7, new float[]{11, .05F, .85F, 1e6F, 0, 0, 1.5F, .5F}); if (w.endsWith("false, true")) { Bullet.setRagdollActive(7, false); Bullet.setRagdollActive(7, true); }
         if (w.equals("reset dynamics")) Bullet.resetRagdollBodyDynamics(7);
         if (w.equals("updateRagdoll")) Bullet.updateRagdoll(7, RigWorld.X, 0.01F, RigWorld.Y, 0, 0, 0, 1);
         int s0 = Bullet.getRagdollSimulationState(7); Bullet.applyImpulse(7, 1, new float[]{0, 60, 0, 0, 0, 0}); Bullet.stepSimulation(.01F, 0, 0F); int s1 = Bullet.getRagdollSimulationState(7); float most = 0; for (int i = 0; i < 30; i++) { Bullet.stepSimulation(.01F, 0, 0F); most = Math.max(most, RigWorld.read(7, z)[8] - y); }
         System.out.printf("%-30s state %d, after a push %d, chest rose %.3f m%n", w, s0, s1, most); step(600, 7); System.out.println("   later  " + h(7)); Bullet.resetRagdollBodyDynamics(7); }
   } }
