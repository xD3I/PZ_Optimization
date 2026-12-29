import pzopt.*;
import zombie.core.physics.Bullet;

/**
 * What a running body keeps of its run when its ragdoll starts (ragdollMomentum): as the game does it, with the run in every part alike, and with the feet held back.
 * Pushed by nothing, a 9 mm and a shotgun shell from the front, in several sprint clips; the speed of its centre, how far it goes and whether it lies on its face.
 */
public class Run {
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      RigWorld.joints(RagdollJoints.upload(true));
      float[] M = Throw.mass(), b = new float[77], o = new float[33], s = new float[33], tuned = RagdollMomentum.share;
      var clips = RigWorld.clips("Zombie_Sprint", "Zombie_Sprint02", "Zombie_Sprint03", "Zombie_Sprint05");
      int id = 5;
      for (float v : new float[] {1F, 2.5F, 3.6F, 5F}) for (int mode = a.length > 0 ? 0 : 2; mode < (a.length > 0 ? 6 : 3); mode++) for (float push : new float[] {0, 49, 147, 227, 681}) {
         float h = mode < 2 ? 0F : mode == 2 ? 1F : (mode - 2) * .25F; // 3..5: a quarter, half, three quarters of the way
         RagdollMomentum.share = new float[11];
         for (int p = 0; p < 11; p++) RagdollMomentum.share[p] = 1 + (tuned[p] - 1) * h;
         int n = 0, face = 0, back = 0;
         double far = 0, v0 = 0, v5 = 0, v20 = 0, most = 0, low = 0;
         for (var c : clips.values()) for (int k = 0; k < 6; k++) {
            RigWorld.add(id, 324.5F, 324.5F, k, c, (.1F + .15F * k) * c.dur());
            RigWorld.read(id, b);
            float rx = b[63] - b[49], rz = b[65] - b[51], l = (float)Math.hypot(rx, rz), fx = rz / l, fz = -rx / l; // the way it faces
            if (mode > 0 && RagdollMomentum.run(fx * v, fz * v, 100, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {o[p * 3], o[p * 3 + 1], o[p * 3 + 2], 0, 0, 0});
            double x0 = Throw.com(b, M, 0), z0 = Throw.com(b, M, 2), px = x0, pz = z0;
            double down = 3;
            for (int i = 0; i < 300; i++) {
               if (i == 2 && push > 0) { // the game puts the hit on with the update after the start
                  Bullet.applyImpulse(id, 1, new float[] {-fx * push, 0, -fz * push, 0, 0, 0});
                  if (RagdollSolid.spread(1, -fx * push, 0, -fz * push, null, s)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {s[p * 3], s[p * 3 + 1], s[p * 3 + 2], 0, 0, 0});
               }
               Bullet.stepSimulation(.01F, 0, 0F);
               if (i != 1) RigWorld.read(id, b);
               double x = Throw.com(b, M, 0), z = Throw.com(b, M, 2), w = ((x - px) * fx + (z - pz) * fz) * 100;
               if (i == 0) v0 += w;
               if (i == 5) v5 += w;
               if (i == 20) v20 += w;
               if (down == 3 && RagdollBlow.down(b)) down = i * .01;
               px = x;
               pz = z;
            }
            far += (px - x0) * fx + (pz - z0) * fz;
            low += down;
            float ux = b[14] - b[0], uy = b[15] - b[1], uz = b[16] - b[2], sx = b[63] - b[49], sy = b[64] - b[50], sz = b[65] - b[51]; // hips to head, shoulder to shoulder
            float cx = uy * sz - uz * sy, cy = uz * sx - ux * sz, cz = ux * sy - uy * sx, up = cy / (float)Math.sqrt(cx * cx + cy * cy + cz * cz); // the way the chest looks, its height
            face += up < -.4F ? 1 : 0;
            back += up > .4F ? 1 : 0;
            n++;
            Bullet.removeRagdoll(id++);
         }
         System.out.printf("run %.1f m/s %-10s hit %3.0f | centre 1st step %5.2f, 0.05 s %5.2f, 0.2 s %5.2f m/s | goes %5.2f m, down after %.2f s | on its face %2d, back %2d, side %2d of %d%n", v, new String[] {"game", "all alike", "feet held", "a quarter", "half", "3 quarters"}[mode], push,
               v0 / n, v5 / n, v20 / n, far / n, low / n, face, back, n - face - back, n);
      }
   }
}
