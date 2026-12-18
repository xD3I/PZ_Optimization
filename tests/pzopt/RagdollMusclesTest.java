package pzopt;

import java.util.Arrays;

/** The ragdoll joint tables and the muscle controller (pzopt.RagdollJoints, pzopt.RagdollMuscles); no library, no game. */
public final class RagdollMusclesTest {
   private static final float[] PARTS = {10.4F, .2F, .12F, 21.8F, .3F, .12F, 5.8F, .2F, .1F, 7.8F, .45F, .055F, 4.5F, .46F, .055F, 7.8F, .45F, .055F, 4.5F, .46F, .055F,
         2.15F, .3F, .055F, 1.6F, .41F, .055F, 2.15F, .3F, .055F, 1.6F, .41F, .055F};

   public static void main(String[] args) {
      int floats = RagdollMuscles.JOINTS * RagdollMuscles.JOINT_FLOATS;
      Check.check(RagdollJoints.FITTED.length == floats && RagdollJoints.MEANT.length == floats, "ten joints of " + RagdollMuscles.JOINT_FLOATS + " floats");
      Check.check(!RagdollJoints.fits(RagdollJoints.FITTED), "another joint table than the game's is left alone");

      RagdollMuscles m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, PARTS);
      float[] body = new float[77], out = new float[33];
      for (int p = 0; p < 11; p++) {
         body[p * 7 + 6] = 1F;
      }
      RagdollMuscles.State s = new RagdollMuscles.State();
      Check.check(!m.step(s, body, 0.01F, out), "nothing on the first step: no velocity is known yet");
      for (int i = 0; i < 30; i++) {
         m.step(s, body, 0.01F, out);
      }
      float sum = 0F, size = 0F;
      for (int i = 0; i < 33; i++) {
         sum += out[i];
         size += Math.abs(out[i]);
      }
      Check.check(size > 1E-3F, "a body off the neutral posture is pulled");
      for (int i = 0; i < 3; i++) {
         float t = 0F;
         for (int p = 0; p < 11; p++) {
            t += out[p * 3 + i];
         }
         Check.check(Math.abs(t) < 1E-4F * size, "the joints' impulses cancel over the body (axis " + i + ": " + t + " of " + size + ")");
      }
      float strong = RagdollMuscles.tone(0F), late = RagdollMuscles.tone(2F);
      Check.check(strong > 3F * late && late > 0F, "the pull fades after the hit (" + strong + " -> " + late + ")");

      // a shin turned about its own hinge axis reads as that angle
      int knee = 3;
      float[] fa = RagdollMuscles.euler(RagdollJoints.FITTED[knee * 18 + 3], RagdollJoints.FITTED[knee * 18 + 4], RagdollJoints.FITTED[knee * 18 + 5]);
      float[] fb = RagdollMuscles.euler(RagdollJoints.FITTED[knee * 18 + 6], RagdollJoints.FITTED[knee * 18 + 7], RagdollJoints.FITTED[knee * 18 + 8]);
      for (float want : new float[] {0F, 0.7F, 1.9F}) {
         float[] q = RagdollMuscles.mul(RagdollMuscles.mul(fa, RagdollMuscles.rotvec(0F, 0F, -want)), RagdollMuscles.conj(fb));
         System.arraycopy(q, 0, body, 4 * 7 + 3, 4);
         Check.check(Math.abs(m.hingeAngle(knee, body) - want) < 1E-3F, "knee angle " + want + " reads " + m.hingeAngle(knee, body));
      }

      // a shot from behind (+x): the limb it hit is left alone, the others turn
      Arrays.fill(out, 0F);
      m.kick(body, 7, 1F, 0F, 0F, 6F, new float[] {0.5F, 0.5F, 0.5F, 0.5F}, out);
      Check.check(out[21] == 0F && out[22] == 0F && out[23] == 0F, "the hit arm gets no extra turn");
      Check.check(Math.abs(out[27]) + Math.abs(out[28]) + Math.abs(out[29]) > 0F, "the other arm does");
   }
}
