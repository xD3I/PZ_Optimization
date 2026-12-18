import zombie.core.physics.Bullet; import pzopt.*;
/** The library's read call limits the bodies' speed: what is left of a hit when a body is read between the hit and the step, and by how often it is read after it. */
public class Loss { public static void main(String[] a) throws Exception { RigWorld.open(); int id = 1; var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = Throw.mass();
  for (int imp : new int[] {30, 90, 200, 700}) for (int part : new int[] {1, 8}) for (int every : new int[] {-1, 1, 2, 3, 100}) { RigWorld.joints(null);
    RigWorld.add(id, 324.5F, 324.5F, 0, c, .1F); float[] b = new float[77]; RigWorld.read(id, b); double x0 = Throw.com(b, M, 0);
    for (int i = 0; i < 400; i++) { if (i > 0 && every > 0 && (i - 2) % every == 0) RigWorld.read(id, b); if (i == 2) { Bullet.applyImpulse(id, part, new float[] {imp, imp * .1F, 0, 0, 0, 0}); if (every < 0) RigWorld.read(id, b); } if (every < 0 && i != 2) RigWorld.read(id, b);
      Bullet.stepSimulation(.01F, 0, 0F); }
    RigWorld.read(id, b); System.out.printf("hit %3d on %-6s %-38s thrown %.2f m%n", imp, RigWorld.PART[part], every < 0 ? "read between hit and step" : "read every " + every + " steps, before the hit", Throw.com(b, M, 0) - x0); Bullet.removeRagdoll(id++); } } }
