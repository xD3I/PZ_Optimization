package pzopt;

/**
 * {@code ragdollMomentum}, the maths: the run a body still has when its ragdoll starts. The game hands the ragdoll the bones' motion within the character and leaves
 * out the character's own over the map, so a sprinter that is shot drops where it stands (tools/ragdollrig/Run: 0.00 m/s out of every sprint clip). The feet are on
 * the ground while the rest goes on: that is what turns a runner over onto its face. The game's side: {@link RagdollRun}.
 */
public final class RagdollMomentum {
   private RagdollMomentum() {
   }

   /**
    * Of the character's speed, by RagdollBodyPart: held back at the feet, more towards the head. {@link #shares} keeps the whole body's momentum as it was. Shot from
    * the front at 5 m/s it lies on its face 24 times of 24 and 2.3 m on, in the game never and 0.7 m back; held back twice as much it dives (down in 0.26 s, not 0.4).
    */
   public static float[] share = {0.975F, 1.075F, 1.15F, 0.9F, 0.725F, 0.9F, 0.725F, 1.1F, 1.1F, 1.1F, 1.1F};
   /** Below this speed, m/s, a body just falls: a shuffle is no run. From here to {@link #whole} it turns over more and more. */
   public static float slow = 0.3F, whole = 2.5F;
   /** Nothing on two legs is faster, m/s: a jump of the character over the map is no run. */
   public static final float MOST = 9F;

   /** What each part gets of the speed {@code v}. */
   static float shares(int part, float v) {
      float all = 0F, mass = 0F, turn = Math.max(0F, Math.min(1F, (v - slow) / (whole - slow)));
      for (int p = 0; p < RagdollSolid.PARTS; p++) {
         all += share[p] * RagdollSolid.MASS[p];
         mass += RagdollSolid.MASS[p];
      }
      return 1F + (share[part] * mass / all - 1F) * turn;
   }

   /** The impulses (3 floats a part, y up) that give a body the speed {@code vx, vz} m/s over the map, {@code pct} % of it. False: too slow to matter. */
   public static boolean run(float vx, float vz, float pct, float[] out) {
      float v = (float)Math.sqrt(vx * vx + vz * vz);
      if (!(v > slow) || !(v <= MOST)) {
         return false;
      }
      for (int p = 0; p < RagdollSolid.PARTS; p++) {
         float m = RagdollSolid.MASS[p] / RagdollSolid.SPEED_PER_IMPULSE * shares(p, v) * pct / 100F;
         out[p * 3] = vx * m;
         out[p * 3 + 1] = 0F;
         out[p * 3 + 2] = vz * m;
      }
      return true;
   }

   /** Of what a shot takes off the run, how much it takes off every part alike and not off the part it met. */
   public static float together = 0.8F;

   /**
    * A shot's {@code push} (3 floats a part) into a body that runs at {@code vx, vz}. What goes against the run counts at most as at 100 % of ragdollForcePct: a pistol
    * takes 0.7 m/s off a sprinter's 3.6 and it falls on; at 300 % it would take 2.1 and turn it over backwards (21 of 24), as only a shotgun should. And most of what
    * it takes off the run goes off the whole body: with the chest stopped and the legs running on, a shell turned sprinters heels over head.
    */
   public static void against(float[] push, float vx, float vz, float forcePct) {
      float v = (float)Math.hypot(vx, vz);
      if (!(v > 1F)) {
         return;
      }
      float x = vx / v, z = vz / v, less = forcePct > 100F ? 1F - 100F / forcePct : 0F, all = 0F, mass = 0F;
      for (int p = 0; p < RagdollSolid.PARTS; p++) {
         mass += RagdollSolid.MASS[p];
         float along = push[p * 3] * x + push[p * 3 + 2] * z;
         if (along < 0F) {
            push[p * 3] -= along * less * x;
            push[p * 3 + 1] *= 1F - less; // the lift every shot gives (RagdollForce.Hits.add): a body that is only stopped hopped half a metre
            push[p * 3 + 2] -= along * less * z;
            all -= along * (1F - less);
         }
      }
      float even = Math.min(all, mass * v / RagdollSolid.SPEED_PER_IMPULSE) * together;
      if (!(even > 0F)) {
         return;
      }
      for (int p = 0; p < RagdollSolid.PARTS; p++) {
         float along = push[p * 3] * x + push[p * 3 + 2] * z, back = (along < 0F ? -along * even / all : 0F) - even * RagdollSolid.MASS[p] / mass;
         push[p * 3] += back * x;
         push[p * 3 + 2] += back * z;
      }
   }
}
