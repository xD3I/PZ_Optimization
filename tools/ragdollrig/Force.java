import pzopt.*; import zombie.core.physics.Bullet;
/** How far a shot throws a body, by force on one part, with the game's single impulse and shared out, with or without muscles. args: force:up:part ... */
public class Force {
   public static void main(String[] a) throws Exception { RigWorld.open(); var clip = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = Throw.mass();
      for (int mode = 0; mode < 3; mode++) { RigWorld.joints(mode == 0 ? null : RagdollJoints.upload(true)); var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS);
         for (String s : a) { String[] v = s.split(":"); float f = Float.parseFloat(v[0]), up = Float.parseFloat(v[1]); int part = Integer.parseInt(v[2]); double sum = 0, v1 = 0; int n = 12;
            for (int k = 0; k < n; k++) { int id = 100 + k; float[] b = new float[77], o = new float[33]; var st = new RagdollMuscles.State(); RigWorld.add(id, 324.5F, 324.5F, k * 0.52F, clip, .3F); double x0 = 0, x5 = 0;
               for (int i = 0; i <= 250; i++) { boolean hit = i == 4; if (i % 2 == 0 && i <= 250) RigWorld.read(id, b); if (i == 4) x0 = Throw.com(b, M, 0); if (i == 14) x5 = Throw.com(b, M, 0);
                  if (hit) { if (mode == 2) { if (RagdollSolid.spread(part, f, up, 0, Throw.DICE, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[]{o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0}); } Bullet.applyImpulse(id, part, new float[]{f, up, 0, 0, 0, 0}); }
                  if (mode > 0 && !hit && i % 2 == 0 && m.step(st, b, .02F, o)) Tune.couple(id, b, o); Bullet.stepSimulation(.01F, 0, 0F); }
               RigWorld.read(id, b); sum += Throw.com(b, M, 0) - x0; v1 += (x5 - x0) / .1; Bullet.removeRagdoll(id); }
            System.out.printf("%-22s force %5.0f up %4.0f part %2d: speed %.2f m/s, moved %.2f m%n", new String[]{"game", "new joints+muscles", "new, shared"}[mode], f, up, part, v1 / n, sum / n); } } } }
