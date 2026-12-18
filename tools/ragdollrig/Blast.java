import zombie.core.physics.Bullet;

/** How fast a body part gets when the game puts a hit's whole impulse on it: speed of that part and of the pelvis in the first steps, in m/s. */
public class Blast {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); int id = 1; var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle");
      for (int fit = 0; fit < 2; fit++) { RigWorld.joints(fit == 0 ? null : pzopt.RagdollJoints.upload(false));
      for (float imp : new float[] {30, 90, 200, 700}) for (int part : new int[] {0, 1, 2, 4, 10}) {
         RigWorld.add(id, 324.5F, 324.5F, 0, c, .1F); float[] p = new float[77], b = new float[77]; RigWorld.read(id, p); float[] p0 = p.clone();
         StringBuilder s = new StringBuilder();
         for (int i = 0; i < 12; i++) {
            if (i == 2) Bullet.applyImpulse(id, part, new float[] {imp, imp * .1F, 0, 0, 0, 0});
            Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(id, b); float m = 0, mv = 0; int w = 0;
            for (int q = 0; q < 11; q++) { float v = (float)Math.sqrt(Math.pow(b[q*7]-p[q*7],2)+Math.pow(b[q*7+1]-p[q*7+1],2)+Math.pow(b[q*7+2]-p[q*7+2],2)) / .01F; if (v > m) { m = v; w = q; } }
            if (i >= 2 && i < 8) s.append(String.format(" %5.1f(%s) pelvis %4.1f |", m, RigWorld.PART[w], (b[0]-p[0]) / .01F));
            System.arraycopy(b, 0, p, 0, 77);
         }
         for (int i = 0; i < 300; i++) Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(id, b);
         System.out.printf("%s imp %3.0f on %-7s fastest%s travel %.2f%n", fit == 0 ? "game  " : "fitted", imp, RigWorld.PART[part], s, b[0] - p0[0]); Bullet.removeRagdoll(id++);
      } }
   }
}
