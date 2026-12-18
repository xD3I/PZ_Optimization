import zombie.core.physics.Bullet; import pzopt.*;
/** What one ragdoll costs a physics step: the two library reads, the maths, and the impulses, each in microseconds. */
public class Cost {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); int N = 24; float[] b = new float[77], out = new float[33], imp = {0.0001F,0,0,0,0.1F,0};
      for (int i = 1; i <= N; i++) RigWorld.add(i, 318F + (i % 6) * 2, 318F + (i / 6) * 3, i, RigWorld.tpose, .1F);
      RagdollMuscles m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); RagdollMuscles.State[] s = new RagdollMuscles.State[N + 1]; for (int i = 1; i <= N; i++) s[i] = new RagdollMuscles.State();
      for (int round = 0; round < 6; round++) { long st = 0, rd = 0, ma = 0, pu = 0, step = 0; int n = 0; for (int k = 0; k < 100; k++) { for (int i = 1; i <= N; i++) { long t0 = System.nanoTime(); Bullet.getRagdollSimulationState(i); long t1 = System.nanoTime(); Bullet.simulateRagdollWithRigidBodyOutput(i, RigWorld.ONE, b); long t2 = System.nanoTime(); m.step(s[i], b, .01F, out); long t3 = System.nanoTime(); for (int p = 0; p < 22; p++) Bullet.applyImpulse(i, p / 2, imp); long t4 = System.nanoTime(); st += t1-t0; rd += t2-t1; ma += t3-t2; pu += t4-t3; n++; } long t = System.nanoTime(); Bullet.stepSimulation(.01F, 0, 0F); step += System.nanoTime() - t; }
         System.out.printf("state %.2f  read %.2f  maths %.2f  22 impulses %.2f  | the library's own step, per ragdoll %.2f us%n", st/1e3/n, rd/1e3/n, ma/1e3/n, pu/1e3/n, step/1e3/n); }
   }
}
