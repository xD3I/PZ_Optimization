import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;
/** Stock against muscles over many falls: hits of several strengths on several parts, facings and clips. */
public class Tune {
   static float[] joints() throws Exception {
      var l = RigWorld.script("ragdoll_constraints.txt");
      l.sort(Comparator.comparingInt(m -> Integer.parseInt(m.get("joint"))));
      return RigWorld.pack(l, "constraintType", "constraintPartA", "constraintPartB", "*constraintAxisA", "*constraintAxisB", "*constraintPositionOffsetA", "*constraintPositionOffsetB", "*constraintLimit");
   }
   // mass, length, radius; lengths of the calculateLength parts as the library takes them from the T-pose
   static final float[] PARTS = {10.4F, .2F, .12F, 21.8F, .3F, .12F, 5.8F, .2F, .1F, 7.8F, .45F, .055F, 4.5F, .46F, .055F, 7.8F, .45F, .055F, 4.5F, .46F, .055F, 2.15F, .3F, .055F, 1.6F, .41F, .055F, 2.15F, .3F, .055F, 1.6F, .41F, .055F};
   static final String[] CLIPS = {"Zombie_Walk", "Zombie_Idle", "Zombie_Lunge"};

   static class Sum { double jerk, over, overMax, hard, bang, falls, settle, peak, turn, travel, sleepN, limitN, use; int n, bad; double[] ang = new double[10]; }

   static void couple(int id, float[] b, float[] o) {
      for (int p = 0; p < 11; p++) {
         float x = o[p*3], y = o[p*3+1], z = o[p*3+2], n = (float)Math.sqrt(x*x+y*y+z*z);
         if (n < 1e-4F) continue;
         float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z), ux = ax <= ay && ax <= az ? 1 : 0, uy = ux == 0 && ay <= az ? 1 : 0, uz = ux + uy == 0 ? 1 : 0;
         float rx = y*uz - z*uy, ry = z*ux - x*uz, rz = x*uy - y*ux, rn = (float)Math.sqrt(rx*rx+ry*ry+rz*rz)/.1F; rx/=rn; ry/=rn; rz/=rn;
         float k = .5F/.01F, jx = (y*rz-z*ry)*k, jy = (z*rx-x*rz)*k, jz = (x*ry-y*rx)*k;
         Bullet.applyImpulse(id, p, new float[]{jx,jy,jz,rx,ry,rz});
         Bullet.applyImpulse(id, p, new float[]{-jx,-jy,-jz,-rx,-ry,-rz});
      }
   }
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      var ms = new RagdollMuscles[]{new RagdollMuscles(joints(), joints(), PARTS), new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, PARTS)};
      var clips = RigWorld.clips(CLIPS);
      for (String kv : a) { var f = RagdollMuscles.class.getField(kv.split("=")[0]); f.setFloat(null, Float.parseFloat(kv.split("=")[1])); }
      for (int mode = Integer.getInteger("from", 0); mode < 4; mode++) {
         var m = ms[mode / 2]; RigWorld.joints(mode < 2 ? null : RagdollJoints.upload(mode == 3));
         Sum t = new Sum(); Random r = new Random(7); int id = 1 + mode * 1000;
         for (String c : CLIPS) for (int dir = 0; dir < 8; dir++) for (int part : new int[]{1, 2, 3, 7}) for (float imp : new float[]{30, 90}) {
            float yaw = r.nextFloat() * 6.28F, h = dir * .785F; float[] d = {(float)Math.cos(h), 0, (float)Math.sin(h)}, dice = {r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()};
            fall(m, clips.get(c), id++, yaw, r.nextFloat() * .8F, part, d, imp, mode % 2 == 1, dice, t);
         }
         System.out.printf("%s falls %d bad %d | fastest limb spin, first 0.2 s %.1f rad/s | joint-steps at a limit %.1f%%, past the everyday range %.1f%% (most %.2f x) | mean use %.2f | bangs/fall %.1f (peak stop %.1f rad/s) | floor after %.2f s | rest after %.2f s | asleep %d | turn after rest %.1f deg | travel %.2f m%n   mean hinge angles at rest (waist knees elbows): %.2f %.2f %.2f %.2f %.2f%n",
            new String[]{"stock         ", "stock+muscles ", "fitted        ", "fitted+muscles"}[mode], t.n, t.bad, t.jerk/t.n, 100*t.limitN/t.hard, 100*t.over/t.hard, t.overMax, t.use/t.hard, t.bang/t.n, t.peak/Math.max(1,t.bang), t.falls/t.n, t.settle/t.n, (int)t.sleepN, Math.toDegrees(t.turn/t.n), t.travel/t.n, t.ang[0]/t.n, t.ang[3]/t.n, t.ang[5]/t.n, t.ang[7]/t.n, t.ang[9]/t.n);
      }
   }
   static float spin(float[] a, float[] b, int p) { float d = 0; for (int i = 3; i < 7; i++) d += a[p*7+i] * b[p*7+i]; return 2F * (float)Math.acos(Math.min(1F, Math.abs(d))) / .01F; }
   static void fall(RagdollMuscles m, RigWorld.Clip clip, int id, float yaw, float phase, int part, float[] d, float imp, boolean on, float[] dice, Sum t) {
      RigWorld.add(id, 324.5F, 324.5F, yaw, clip, phase * clip.dur());
      float[] b = new float[77], out = new float[33], last = new float[10], rate = new float[10]; var s = new RagdollMuscles.State();
      float x0 = 0, z0 = 0; int floor = -1, rest = -1; float[] p = new float[77], prevQ = new float[77]; RigWorld.read(id, prevQ);
      for (int i = 0; i < 600; i++) {
         RigWorld.read(id, b);
         if (i == 0) { x0 = b[0]; z0 = b[2]; System.arraycopy(b, 0, p, 0, 77); }
         if (i == 2) { Bullet.applyImpulse(id, part, new float[]{d[0]*imp, imp*.2F, d[2]*imp, 0, 0, 0}); if (on) { java.util.Arrays.fill(out, 0); m.kick(b, part, d[0], d[1], d[2], 6F * Math.min(2.5F, imp / 30F), dice, out); couple(id, b, out); } }
         float move = 0; for (int q = 0; q < 11; q++) { float v = 0; for (int k = 0; k < 3; k++) { float e = b[q*7+k]-p[q*7+k]; v += e*e; } move = Math.max(move, (float)Math.sqrt(v)/.01F); if (!(b[q*7+1] > -.3F && b[q*7+1] < 4F)) { t.bad++; break; } }
         System.arraycopy(b, 0, p, 0, 77);
         if (floor < 0 && b[1] < .25F) floor = i;
         if (move > .25F) rest = i;
         if (i < 20 && i != 3) { float v = 0; for (int q = 0; q < 11; q++) v = Math.max(v, spin(prevQ, b, q)); t.jerk += v / 19; } System.arraycopy(b, 0, prevQ, 0, 77);
         if (i > 15) for (int j = 0; j < 10; j++) {
            float u = m.use(j, b), w = (u - last[j]) / .01F;
            if (i > 16 && i < 250) { t.hard++; t.use += Math.min(u, 2); if (u > 1.02F) t.over++; t.overMax = Math.max(t.overMax, u); if (u > .97F) t.limitN++; if (last[j] < 1.02F && rate[j] > 4 && w < rate[j] * .3F && u > .9F) { t.bang++; t.peak += rate[j]; } }
            last[j] = u; rate[j] = w;
         }
         if (on && Bullet.getRagdollSimulationState(id) == 1 && m.step(s, b, .01F, out)) couple(id, b, out);
         Bullet.stepSimulation(.01F, 0, 0F);
      }
      t.n++; t.falls += (floor < 0 ? 600 : floor) * .01; t.settle += rest * .01; if (Bullet.getRagdollSimulationState(id) != 1) t.sleepN++;
      t.travel += Math.hypot(b[0]-x0, b[2]-z0); for (int j : new int[]{0,3,5,7,9}) t.ang[j] += m.hingeAngle(j, b);
      Bullet.removeRagdoll(id);
   }
}
