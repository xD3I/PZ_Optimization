import pzopt.*; import zombie.core.physics.Bullet; import java.util.*;
/** Bodies falling onto a lying one: how much each part jumps about against its own motion (second difference over 20 ms, mm; turn in degrees), by time after the last hit. */
public class Pile {
   static final String[] N = {"pelvis","spine","head","lthigh","lcalf","rthigh","rcalf","larm","lfore","rarm","rfore"};
   public static void main(String[] a) throws Exception { RigWorld.open(); var cl = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float press = RagdollMuscles.press; RigWorld.add(5, RigWorld.X, RigWorld.Y, 0, cl, 0); float[] w0 = RigWorld.read(5, new float[77]); for (int i = 0; i < 300; i++) { Bullet.stepSimulation(.01F, 0, 0F); RigWorld.read(5, w0); } System.out.printf("origin '%s': map %.2f, physics %.3f %.3f %.3f after 3 s, float step %.3f mm%n", RigWorld.ORIGIN, RigWorld.X, w0[0], w0[1], w0[2], Math.ulp(w0[0]) * 1000); Bullet.removeRagdoll(5);
      for (int bodies : new int[]{1, 2, 3}) for (String mode : (a.length > 0 ? a[0] : "game,fitted,game+mus,fitted+mus-press,fitted+mus").split(",")) {
         boolean mus = mode.contains("mus"); RagdollMuscles.press = mode.contains("-press") ? 0F : press; RigWorld.joints(mode.startsWith("fitted") ? RagdollJoints.upload(mus) : null);
         var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); double[] sum = new double[4], big = new double[4], turn = new double[4]; long[] n = new long[4]; int[] who = new int[11]; double sleep = 0, total = 0; List<Double> all = new ArrayList<>();
         for (int run = 0; run < 16; run++) { float yaw = run * .39F; int[] id = new int[bodies]; float[][] b = new float[bodies][77]; var st = new RagdollMuscles.State[bodies]; float[][][] h = new float[bodies][3][]; float[] o = new float[33];
            int every = 150, end = (bodies - 1) * every + 500, last = (bodies - 1) * every;
            for (int i = 0; i < end; i++) {
               for (int k = 0; k < bodies; k++) { int t = i - k * every; if (t < 0) continue;
                  if (t == 0) { id[k] = 10 + run * 10 + k; st[k] = new RagdollMuscles.State(); double d = k == 0 ? 0 : .9; RigWorld.add(id[k], RigWorld.X + (float)(Math.cos(k * 2.1) * d), RigWorld.Y + (float)(Math.sin(k * 2.1) * d), yaw + k, cl, .1F * run); }
                  RigWorld.read(id[k], b[k]);
                  if (t == 4) { float x = k == 0 ? 1 : -(float)Math.cos(k * 2.1), z = k == 0 ? 0 : -(float)Math.sin(k * 2.1); Bullet.applyImpulse(id[k], 1, new float[]{45 * x, 20, 45 * z, 0, 0, 0}); if (mus) { Arrays.fill(o, 0); m.kick(b[k], 1, x, 0, z, 9, new float[]{.3F, .7F, .5F, .4F}, o); Tune.couple(id[k], b[k], o); } }
                  else if (mus && Bullet.getRagdollSimulationState(id[k]) == 1) { if (m.step(st[k], b[k], .01F, o)) Tune.couple(id[k], b[k], o); if (RagdollMuscles.landing(st[k])) for (int p = 2; p < 11; p++) Bullet.applyImpulse(id[k], p, new float[]{0, -RagdollMuscles.weight(p, .01F), 0, 0, 0, 0}); }
                  if (i % 2 == 0) { h[k][2] = h[k][1]; h[k][1] = h[k][0]; h[k][0] = b[k].clone(); int w = (i - last) / 100; if (h[k][2] != null && i - last >= 100 && w < 5) { w--; n[w]++; total++; if (Bullet.getRagdollSimulationState(id[k]) != 1) sleep++; double worst = 0, tw = 0; int wp = 0; for (int p = 0; p < 11; p++) { double s = 0; for (int q = 0; q < 3; q++) { double e = h[k][0][p*7+q] - 2 * h[k][1][p*7+q] + h[k][2][p*7+q]; s += e * e; } s = Math.sqrt(s) * 1000; if (s > worst) { worst = s; wp = p; } tw = Math.max(tw, Math.abs(ang(h[k][0], h[k][1], p) - ang(h[k][1], h[k][2], p))); } sum[w] += worst; turn[w] += tw; all.add(worst); if (worst > 5) { big[w]++; who[wp]++; } } }
               }
               Bullet.stepSimulation(.01F, 0, 0F); }
            for (int k = 0; k < bodies; k++) Bullet.removeRagdoll(id[k]); }
         Collections.sort(all); StringBuilder s = new StringBuilder(); for (int w = 0; w < 4; w++) s.append(String.format(" | %d-%d s: %.2f mm, %.1f deg, >5 mm %.0f%%", w + 1, w + 2, sum[w] / n[w], turn[w] / n[w], 100 * big[w] / n[w])); StringBuilder ww = new StringBuilder(); for (int p = 0; p < 11; p++) if (who[p] > 0) ww.append(" " + N[p] + " " + who[p]);
         System.out.printf("%d bodies %-17s%s | p99 %.1f mm, asleep %.0f%% |%s%n", bodies, mode, s, all.get(all.size() * 99 / 100), 100 * sleep / total, ww); } }
   static double ang(float[] a, float[] b, int p) { double d = 0; for (int i = 3; i < 7; i++) d += a[p*7+i] * b[p*7+i]; return Math.toDegrees(2 * Math.acos(Math.min(1, Math.abs(d)))); } }
