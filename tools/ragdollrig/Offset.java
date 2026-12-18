import pzopt.*; import zombie.core.physics.Bullet; import java.util.*;
/** How fine the library's numbers are where the game's map lies: the distinct x a falling, pushed body takes over 20 steps, and the skeleton's. */
public class Offset {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); float cx = RigWorld.CX * 8 + 24.5F, cy = RigWorld.CY * 8 + 24.5F; var c = RigWorld.clips("Bob_WalkBwdDragged").get("Bob_WalkBwdDragged");
      RigWorld.add(1, cx, cy, 0, c, 0); Bullet.stepSimulation(.01F, 0, 0F); for (int p = 0; p < 11; p++) Bullet.applyImpulse(1, p, new float[] {.3F * Tune.PARTS[p * 3], 0, 0, 0, 0, 0});
      float[] b = new float[77], s = new float[245];
      for (int i = 0; i < 12; i++) { Bullet.stepSimulation(.01F, 0, 0F); Bullet.simulateRagdollWithRigidBodyOutput(1, s, b); System.out.printf(Locale.ROOT, "step %2d  raw x %.5f z %.5f y %.5f   skeleton bone 5 %.5f %.5f %.5f%n", i, b[7], b[9], b[8], s[35], s[36], s[37]); }
   }
}
