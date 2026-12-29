import pzopt.*;
import zombie.core.physics.Bullet;

/** ragdollMomentum: a shot into the chest of a sprinter from the front (RagdollMomentum.against), how much of it stops the whole body: which way it falls, whether its feet go over its head. */
public class Shot {
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      RigWorld.joints(RagdollJoints.upload(true));
      float[] M = Throw.mass(), b = new float[77], o = new float[33], s = new float[33], tuned = RagdollMomentum.share;
      var clips = RigWorld.clips("Zombie_Sprint", "Zombie_Sprint02", "Zombie_Sprint03", "Zombie_Sprint05");
      int id = 5;
      for (float v : new float[] {2.5F, 3.6F, 5F}) for (float q : new float[] {-1F, 0F, .5F, .7F, .8F, .9F, 1F}) for (float push : new float[] {49, 100, 202, 227}) {
         float[] g = new float[33];
         int over = 0;
         double high = 0;
         int n = 0, face = 0, back = 0;
         double far = 0, v0 = 0, v5 = 0, v20 = 0, most = 0, low = 0;
         for (var c : clips.values()) for (int k = 0; k < 6; k++) {
            RigWorld.add(id, 324.5F, 324.5F, k, c, (.1F + .15F * k) * c.dur());
            RigWorld.read(id, b);
            float rx = b[63] - b[49], rz = b[65] - b[51], l = (float)Math.hypot(rx, rz), fx = rz / l, fz = -rx / l; // the way it faces
            if (RagdollMomentum.run(fx * v, fz * v, 100, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {o[p * 3], o[p * 3 + 1], o[p * 3 + 2], 0, 0, 0});
            double x0 = Throw.com(b, M, 0), z0 = Throw.com(b, M, 2), px = x0, pz = z0;
            double down = 3, feet = -9, hip = 0;
            for (int i = 0; i < 300; i++) {
               if (i == 2 && push > 0) { // the game puts the hit on with the update after the start
                  java.util.Arrays.fill(g, 0F);
                  g[3] = -fx * push;
                  g[5] = -fz * push;
                  RagdollMomentum.together = Math.max(0F, q);
                  if (q >= 0F) RagdollMomentum.against(g, fx * v, fz * v, 100F);
                  System.arraycopy(g, 0, o, 0, 33); // as RagdollForce.instead
                  for (int p = 0; p < 11; p++) if (RagdollSolid.spread(p, g[p * 3], g[p * 3 + 1], g[p * 3 + 2], null, s)) for (int m = 0; m < 33; m++) o[m] += s[m];
                  for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {o[p * 3], o[p * 3 + 1], o[p * 3 + 2], 0, 0, 0});
               }
               Bullet.stepSimulation(.01F, 0, 0F);
               if (i != 1) RigWorld.read(id, b);
               double x = Throw.com(b, M, 0), z = Throw.com(b, M, 2), w = ((x - px) * fx + (z - pz) * fz) * 100;
               feet = Math.max(feet, Math.min(b[4 * 7 + 1], b[6 * 7 + 1]) - b[2 * 7 + 1]);
               hip = Math.max(hip, b[1]);
               if (i == 0) v0 += w;
               if (i == 5) v5 += w;
               if (i == 20) v20 += w;
               if (down == 3 && RagdollBlow.down(b)) down = i * .01;
               px = x;
               pz = z;
            }
            far += (px - x0) * fx + (pz - z0) * fz;
            low += down;
            over += feet > .5 ? 1 : 0;
            high += hip;
            float ux = b[14] - b[0], uy = b[15] - b[1], uz = b[16] - b[2], sx = b[63] - b[49], sy = b[64] - b[50], sz = b[65] - b[51]; // hips to head, shoulder to shoulder
            float cx = uy * sz - uz * sy, cy = uz * sx - ux * sz, cz = ux * sy - uy * sx, up = cy / (float)Math.sqrt(cx * cx + cy * cy + cz * cz); // the way the chest looks, its height
            face += up < -.4F ? 1 : 0;
            back += up > .4F ? 1 : 0;
            n++;
            Bullet.removeRagdoll(id++);
         }
         System.out.printf("run %.1f hit %3.0f together %4.1f | 0.2 s %5.2f m/s, goes %5.2f m, down %.2f s | face %2d back %2d of %d | feet over head %2d, hips up to %.2f m%n", v, push, q, v20 / n, far / n, low / n, face, back, n, over, high / n);
      }
   }
}
