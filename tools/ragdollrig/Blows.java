import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;

/**
 * ragdollMelee offline: how a standing zombie falls from a blow of each weapon, from the front, the side and behind, against the game's fall clips.
 * Arguments: key=value of RagdollBlow's tunables, joints=0 for the game's joints, muscles=0.
 */
public class Blows {
   static float[][] fk(RigWorld.Clip c, float t) { // bone places in the model's own space, metres
      float[][] p = new float[RigWorld.N][], q = new float[RigWorld.N][];
      for (int i = 0; i < RigWorld.N; i++) {
         float[] s = c.sample(i, t), l = {s[0], s[1], s[2]}, r = {s[3], s[4], s[5], s[6]}; int a = RigWorld.PARENT[i];
         if (a < 0) { p[i] = l; q[i] = r; continue; }
         float[] v = turn(q[a], l); p[i] = new float[]{p[a][0] + v[0], p[a][1] + v[1], p[a][2] + v[2]}; q[i] = RigWorld.qmul(q[a], r);
      }
      for (float[] v : p) for (int k = 0; k < 3; k++) v[k] *= 1.5F;
      return p;
   }
   static float[] turn(float[] q, float[] v) { float[] r = RigWorld.qmul(RigWorld.qmul(q, new float[]{v[0], v[1], v[2], 0}), new float[]{-q[0], -q[1], -q[2], q[3]}); return new float[]{r[0], r[1], r[2]}; }

   static void clip(String name, RigWorld.Clip c) { // where the head goes, in the zombie's own forward / right / up, and when the pelvis is down
      if (c == null) { System.out.println(name + ": not in the clip cache"); return; }
      float[][] a = fk(c, 0); int up = 0; float most = 0; for (int k = 0; k < 3; k++) if (Math.abs(a[6][k] - a[22][k]) > most) { most = Math.abs(a[6][k] - a[22][k]); up = k; }
      float us = Math.signum(a[6][up] - a[22][up]); float[] u = new float[3], r = new float[3]; u[up] = us; for (int k = 0; k < 3; k++) r[k] = k == up ? 0 : a[14][k] - a[8][k];
      float n = (float)Math.sqrt(r[0]*r[0]+r[1]*r[1]+r[2]*r[2]); for (int k = 0; k < 3; k++) r[k] /= n; float[] f = {u[1]*r[2]-u[2]*r[1], u[2]*r[0]-u[0]*r[2], u[0]*r[1]-u[1]*r[0]};
      StringBuilder s = new StringBuilder(String.format("%-34s %.2f s", name, c.dur())); float down = -1, head = -1;
      for (float t = 0; t <= c.dur(); t += .02F) { float[][] p = fk(c, t); float pz = (p[2][up] - (a[22][up])) * us, hz = (p[6][up] - a[22][up]) * us; if (down < 0 && pz < .35F) down = t; if (head < 0 && hz < .45F) head = t;
         if (Math.abs(t % .1F) < .0199F && t < .5F || t + .02F > c.dur()) { float fw = 0, ri = 0, pf = 0; for (int k = 0; k < 3; k++) { fw += (p[6][k] - a[6][k]) * f[k]; ri += (p[6][k] - a[6][k]) * r[k]; pf += (p[2][k] - a[2][k]) * f[k]; } s.append(String.format(" | %.2f: head fwd %+.2f right %+.2f, pelvis fwd %+.2f", t, fw, ri, pf)); } }
      System.out.println(s + String.format(" || pelvis down %.2f s, head down %.2f s", down, head));
   }

   record Blow(String name, int kind, float weight, boolean both, int way, int part) { }
   public static void main(String[] a) throws Exception {
      boolean joints = true, muscles = true, clips = false;
      for (String kv : a) { String[] s = kv.split("="); switch (s[0]) { case "joints" -> joints = !s[1].equals("0"); case "muscles" -> muscles = !s[1].equals("0"); case "clips" -> clips = true; default -> RagdollBlow.class.getField(s[0]).setFloat(null, Float.parseFloat(s[1])); } }
      RigWorld.open();
      if (clips) { String[] w = {"Zombie_HitDeath_HeadLeft", "Zombie_HitDeath_HeadRight", "Zombie_HitDeath_HeadTop", "Zombie_HitDeath_HeadTopBehind", "Zombie_HitDeath_Uppercut", "Zombie_StaggerBackFall", "Zombie_PushedFwdOver_FromBehind", "Zombie_Death", "Zombie_DeathFwd"}; var m = RigWorld.clips(w); for (String n : w) clip(n, m.get(n)); return; }
      RigWorld.joints(joints ? RagdollJoints.upload(muscles) : null); var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS);
      var set = RigWorld.clips(Tune.CLIPS); float[] M = Throw.mass(); int id = 10;
      Blow[] blows = { new Blow("nothing", 1, 0, false, 0, 1), new Blow("knife stab, chest", RagdollBlow.STAB, .7F, false, 0, 1), new Blow("hammer, head", 0, 1.5F, false, 1, 2), new Blow("bat, head", 0, 2, true, 1, 2), new Blow("fire axe, head, overhead", 0, 3, true, 3, 2), new Blow("sledge, head", 0, 6, true, 1, 2),
         new Blow("sledge, chest", 0, 6, true, 1, 1), new Blow("spear, chest", RagdollBlow.THRUST, 2, true, 0, 1), new Blow("shove, chest", RagdollBlow.SHOVE, 1, true, 0, 1), new Blow("bat, shin", 0, 2, true, 1, 4) };
      System.out.printf("%-26s %5s | %-5s | %s%n", "blow", "N s", "from", "fwd = away from the attacker, m: body centre and head after 0.1 0.3 s, at rest; peak head speed; head down, pelvis down, at rest after s; lies on its back %");
      { var c = set.get("Zombie_Lunge"); RigWorld.add(9, RigWorld.X, RigWorld.Y, .7F, c, .5F * c.dur()); float[] b = RigWorld.read(9, new float[77]); float rx = b[9*7] - b[7*7], rz = b[9*7+2] - b[7*7+2]; System.out.printf("check: a lunging zombie's forearms are %.2f m ahead of its chest%n", ((b[8*7] + b[10*7]) / 2 - b[7]) * rz - ((b[8*7+2] + b[10*7+2]) / 2 - b[9]) * rx); Bullet.removeRagdoll(9); }
      for (Blow w : blows) for (int face = 0; face < 3; face++) { double[] v = new double[12]; int n = 0;
         for (int k = 0; k < 24; k++) { var r = new Random(k * 31 + 5); var c = set.get(Tune.CLIPS[k % 3]); id++;
            RigWorld.add(id, RigWorld.X, RigWorld.Y, k * .8F, c, r.nextFloat() * .8F * c.dur()); float[] b = new float[77], o = new float[33], d = new float[3], p = new float[77]; var st = new RagdollMuscles.State(); RigWorld.read(id, b);
            float rx = b[9*7] - b[7*7], rz = b[9*7+2] - b[7*7+2], l = (float)Math.hypot(rx, rz), fx = rz / l, fz = -rx / l; // the zombie's forward = up x right
            float ax = face == 0 ? -fx : face == 1 ? -rx / l : fx, az = face == 0 ? -fz : face == 1 ? -rz / l : fz; // the blow comes from the front, its right, behind
            float j = w.name.equals("nothing") ? 0 : RagdollBlow.momentum(w.kind, w.weight, w.both); RagdollBlow.direction(w.way, ax, az, d); double c0 = along(b, M, ax, az), h0 = b[14] * ax + b[16] * az; float peak = 0; int hd = -1, pd = -1, rest = 0; float[] dice = {r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()};
            System.arraycopy(b, 0, p, 0, 77); float[] old = b.clone();
            for (int i = 0; i < 400; i++) { if (i % 2 == 0) { RigWorld.read(id, b); Arrays.fill(o, 0);
                  if (i == 0 && j > 0) { float[] s = new float[33]; RagdollBlow.strike(b, w.part, d[0], d[1], d[2], j, false, s); RagdollBlow.knees(b, j, s); for (int q = 0; q < 11; q++) Bullet.applyImpulse(id, q, new float[]{s[q*3], s[q*3+1], s[q*3+2], 0, 0, 0}); if (muscles) { m.step(st, b, .02F, o); m.kick(b, w.part, d[0], d[1], d[2], RagdollBlow.limbSpeed(j), dice, o); Tune.couple(id, b, o); } }
                  else if (muscles && Bullet.getRagdollSimulationState(id) == 1 && m.step(st, b, .02F, o)) Tune.couple(id, b, o); }
               double hs = Math.sqrt(Math.pow(b[14] - old[14], 2) + Math.pow(b[15] - old[15], 2) + Math.pow(b[16] - old[16], 2)) / .02; if (i % 2 == 0) { if (i > 0 && i < 20) peak = Math.max(peak, (float)hs); System.arraycopy(b, 0, old, 0, 77); }
               if (i == 10) { v[0] += along(b, M, ax, az) - c0; v[1] += b[14] * ax + b[16] * az - h0; } if (i == 30) { v[2] += along(b, M, ax, az) - c0; v[3] += b[14] * ax + b[16] * az - h0; }
               if (hd < 0 && b[15] < .45F) hd = i; if (pd < 0 && b[1] < .3F) pd = i; if (i % 10 == 0) { if (RagdollSolid.moved(p, b, .015F, .05F)) rest = i; }
               Bullet.stepSimulation(.01F, 0, 0F); }
            v[4] += along(b, M, ax, az) - c0; v[5] += b[14] * ax + b[16] * az - h0; v[6] += peak; v[7] += (hd < 0 ? 400 : hd) * .01; v[8] += (pd < 0 ? 400 : pd) * .01; v[9] += rest * .01; float sx = b[9*7] - b[7*7], sz = b[9*7+2] - b[7*7+2], ux = b[14] - b[0], uz = b[16] - b[2]; if (sx * uz - sz * ux > 0) v[10]++; n++; Bullet.removeRagdoll(id); }
         System.out.printf("%-26s %5.1f | %-5s | centre %+.2f %+.2f %+.2f  head %+.2f %+.2f %+.2f | %4.1f m/s | %.2f %.2f %.2f | back %3.0f%n", w.name, w.name.equals("nothing") ? 0 : RagdollBlow.momentum(w.kind, w.weight, w.both), new String[]{"front", "side", "back"}[face], v[0]/n, v[2]/n, v[4]/n, v[1]/n, v[3]/n, v[5]/n, v[6]/n, v[7]/n, v[8]/n, v[9]/n, 100*v[10]/n); }
   }
   static double along(float[] b, float[] M, float x, float z) { return Throw.com(b, M, 0) * x + Throw.com(b, M, 2) * z; }
}
