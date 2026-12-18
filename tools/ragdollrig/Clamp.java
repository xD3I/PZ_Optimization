import zombie.core.physics.Bullet;

/** What the library's read call leaves of a body's speed, as on the hood of a driving car: the whole body pushed to one speed, then a read every n steps. */
public class Clamp {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); int id = 1; var c = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = Throw.mass();
      for (float v : new float[] {5, 7, 9, 12, 16}) for (int every : new int[] {1, 1000}) {
         RigWorld.joints(null); RigWorld.add(id, 324.5F, 324.5F, 0, c, .1F); float[] b = new float[77], e = new float[77];
         Bullet.stepSimulation(.01F, 0, 0F);
         for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {v * M[p] / .0143F, 60 * M[p], 0, 0, 0, 0});
         for (int i = 0; i < 6; i++) { Bullet.stepSimulation(.01F, 0, 0F); if (i % every == 0 && i > 0) RigWorld.read(id, b); }
         RigWorld.read(id, b); Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(id, e);
         StringBuilder s = new StringBuilder(String.format("asked %4.0f m/s, read every %4d steps, then:", v, every));
         for (int p = 0; p < 11; p++) s.append(String.format(" %s %.1f", RigWorld.PART[p], (e[p * 7] - b[p * 7]) * 100));
         System.out.println(s); Bullet.removeRagdoll(id++);
      }
   }
}
