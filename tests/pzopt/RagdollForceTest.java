package pzopt;

/** ragdollForce: pellets add up, forces follow the bullets' momentum, the game's own push is replaced, not added to. */
public class RagdollForceTest {
   public static void main(String[] args) {
      float nine = RagdollForce.momentum("base:bullets_9mm", 1F, false), shell = RagdollForce.momentum("base:shotgun_shells", 2.2F, true);
      check(shell > 4F * nine, "a shell carries more than four times a 9 mm");
      check(RagdollForce.momentum("base:bullets_357", 1.4F, false) < shell && RagdollForce.momentum("base:bullets_3030", 2F, false) < shell, "no bullet is a shell");
      check(RagdollForce.momentum("base:cap_gun_cap", 0F, false) == 0F, "a cap gun pushes nobody");
      check(RagdollForce.momentum("mod:rounds", 1.5F, false) > nine && RagdollForce.momentum(null, 0F, false) == 0F, "unknown ammunition by its damage");
      var h = new RagdollForce.Hits();
      boolean first = h.echo(1, 7), second = h.echo(1, 7), third = h.echo(1, 7), other = h.echo(2, 7), later = h.echo(2, 8);
      check(!first && second && !third && !other && !later, "the game's second call for one pellet is not a second pellet");
      var spread = new RagdollForce.Hits();
      int kept = 0;
      for (int part : new int[] {1, 2, 3, 3, 1, 2, 3, 3}) { // a shell's pellets first all for the damage, then all again
         kept += spread.echo(part, 9) ? 0 : 1;
      }
      check(kept == 4, "pellets on several parts counted once, not twice: " + kept);
      for (int i = 0; i < 9; i++) {
         h.add(i < 5 ? 1 : i < 7 ? 8 : 2, 1F, 0F, 0F, shell * RagdollForce.SCALE / 9F);
      }
      check(h.count == 9 && near(h.total, shell * RagdollForce.SCALE), "nine pellets make a shell");
      float[] scratch = new float[33], out = new float[33];
      RagdollForce.instead(h, 2, 80F, 20F, 0F, scratch, out);
      float x = 80F, y = 20F, arm = out[8 * 3];
      for (int p = 0; p < 11; p++) {
         x += out[p * 3];
         y += out[p * 3 + 1];
      }
      check(near(x, shell * RagdollForce.SCALE) && near(y, x * RagdollForce.UP), "with the game's push the body gets the pellets' sum: " + x + " " + y);
      check(arm < h.push[8 * 3], "what the forearm cannot take goes to the body: " + arm);
      h.clear();
      check(h.count == 0 && h.total == 0F && h.push[3] == 0F, "cleared");
      System.out.println("RagdollForceTest OK");
   }

   private static boolean near(float a, float b) {
      return Math.abs(a - b) < 0.02F * Math.abs(b) + 0.01F;
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
