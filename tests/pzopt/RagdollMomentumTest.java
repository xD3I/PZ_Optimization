package pzopt;

/** {@code ragdollMomentum}: a ragdoll gets the speed its zombie ran at, no more, and with the feet held back. */
public final class RagdollMomentumTest {
   private static int failures;

   public static void main(String[] args) {
      float[] j = new float[RagdollSolid.PARTS * 3];
      for (float v : new float[] {0.5F, 1.2F, 2.5F, 5F, 8F}) {
         check("runs at " + v, RagdollMomentum.run(0.6F * v, -0.8F * v, 100F, j));
         float x = 0F, y = 0F, z = 0F, m = 0F;
         for (int p = 0; p < RagdollSolid.PARTS; p++) {
            x += j[p * 3] * RagdollSolid.SPEED_PER_IMPULSE;
            y += Math.abs(j[p * 3 + 1]);
            z += j[p * 3 + 2] * RagdollSolid.SPEED_PER_IMPULSE;
            m += RagdollSolid.MASS[p];
         }
         check("the whole body has the zombie's speed " + v + ": " + x / m + "," + z / m, Math.abs(x / m - 0.6F * v) < 0.01F * v && Math.abs(z / m + 0.8F * v) < 0.01F * v && y == 0F);
         check("the head leads, the calves drag at " + v, speed(j, 2) > speed(j, 0) && speed(j, 0) > speed(j, 4) && speed(j, 4) > 0.6F * v);
      }
      RagdollMomentum.run(3F, 0F, 100F, j);
      float whole = j[3];
      RagdollMomentum.run(3F, 0F, 50F, j);
      check("half of it", Math.abs(j[3] - whole / 2F) < 0.01F);
      check("standing: nothing", !RagdollMomentum.run(0.1F, 0.1F, 100F, j) && !RagdollMomentum.run(0F, 0F, 100F, j));
      check("put somewhere else, or nonsense: nothing", !RagdollMomentum.run(40F, 0F, 100F, j) && !RagdollMomentum.run(Float.NaN, 0F, 100F, j));
      for (float pct : new float[] {100F, 300F}) {
         float[] shot = new float[33];
         shot[3] = -49F * pct / 100F;
         shot[4] = 17F * pct / 100F;
         shot[5] = 30F;
         RagdollMomentum.against(shot, 3.6F, 0F, pct);
         float x = 0F, z = 0F;
         for (int p = 0; p < RagdollSolid.PARTS; p++) {
            x += shot[p * 3];
            z += shot[p * 3 + 2];
         }
         check("a pistol at " + pct + " % takes as much off the run as at 100, all of what goes across it", Math.abs(x + 49F) < 0.1F && Math.abs(z - 30F) < 0.01F);
         check("nor is it lifted more", Math.abs(shot[4] - 17F) < 0.1F);
         check("most of it off the whole body: the legs too", shot[4 * 3] < 0F && shot[2 * 3] < 0F && shot[3] < shot[2 * 3]);
         java.util.Arrays.fill(shot, 0F);
         shot[3] = 147F;
         RagdollMomentum.against(shot, 3.6F, 0F, pct);
         check("from behind it counts whole, where it hit", shot[3] == 147F && shot[0] == 0F);
         shot[3] = -147F;
         RagdollMomentum.against(shot, 0.5F, 0F, pct);
         check("into one that stands: as it is", shot[3] == -147F && shot[0] == 0F);
      }
      if (failures > 0) {
         System.err.println(failures + " failure(s)");
         System.exit(1);
      }
      System.out.println("RagdollMomentumTest: all passed");
   }

   private static float speed(float[] j, int p) {
      return (float)Math.hypot(j[p * 3], j[p * 3 + 2]) * RagdollSolid.SPEED_PER_IMPULSE / RagdollSolid.MASS[p];
   }

   private static void check(String what, boolean ok) {
      if (!ok) {
         failures++;
         System.err.println("FAIL " + what);
      }
   }
}
