import zombie.core.physics.Bullet;
public class Probe {
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      System.out.println("version " + Bullet.getPZBulletVersion());
      RigWorld.add(1, 324.5F, 324.5F, 0F, RigWorld.tpose, 0.1F);
      float[] b = new float[77];
      for (int s = 0; s <= 400; s++) {
         if (s == 0 || s == 1 || s == 20 || s == 50 || s == 100 || s == 200 || s == 400) {
            RigWorld.read(1, b);
            System.out.println("step " + s + " state " + Bullet.getRagdollSimulationState(1));
            for (int p = 0; p < 11; p++) System.out.printf("  %-8s pos %.3f %.3f %.3f  rot %.3f %.3f %.3f %.3f%n", RigWorld.PART[p], b[p*7], b[p*7+1], b[p*7+2], b[p*7+3], b[p*7+4], b[p*7+5], b[p*7+6]);
         }
         Bullet.stepSimulation(0.01F, 0, 0F);
      }
   }
}
