import pzopt.*; import zombie.core.physics.Bullet;
/** ragdollForce per gun: the game's single push against the hits' sum, at the chest and at a forearm; the body is read once per two steps as at 50 fps. */
public class Guns {
   record Gun(String name, String ammo, float dmg, boolean shell, int pellets, float game, float up, float gameArm, float upArm) { }
   public static void main(String[] a) throws Exception { RigWorld.open(); var clip = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); float[] M = Throw.mass();
      Gun[] guns = { new Gun("9 mm", "bullets_9mm", 1, false, 1, 20, 20, 10, 10), new Gun(".357", "bullets_357", 1.4F, false, 1, 80, 40, 80, 40), new Gun("5.56", "bullets_556", 1.6F, false, 1, 50, 40, 40, 20), new Gun(".308", "bullets_308", 2, false, 1, 60, 40, 60, 40),
         new Gun("shotgun, 1 pellet", "shotgun_shells", 2.2F, true, 1, 80, 40, 10, 20), new Gun("shotgun, 4 pellets", "shotgun_shells", 2.2F, true, 4, 80, 40, 10, 20), new Gun("shotgun, 9 pellets", "shotgun_shells", 2.2F, true, 9, 80, 40, 10, 20) };
      for (Gun g : guns) { StringBuilder s = new StringBuilder(String.format("%-20s", g.name));
         for (int part : new int[]{1, 8}) for (int mode = 0; mode < 2; mode++) { RigWorld.joints(mode == 0 ? null : RagdollJoints.upload(true)); var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); double sum = 0, v1 = 0; int n = 24; float gf = part == 1 ? g.game : g.gameArm, gu = part == 1 ? g.up : g.upArm;
            for (int k = 0; k < n; k++) { int id = 100 + k; float[] b = new float[77], o = new float[33], sc = new float[33]; var st = new RagdollMuscles.State(); RigWorld.add(id, 324.5F, 324.5F, k * 0.262F, clip, .3F); double x0 = 0, x5 = 0;
               for (int i = 0; i <= 250; i++) { if (i % 2 == 0) RigWorld.read(id, b); if (i == 4) { x0 = Throw.com(b, M, 0); Bullet.applyImpulse(id, part, new float[]{gf, gu, 0, 0, 0, 0});
                     if (mode == 1) { var h = new RagdollForce.Hits(); float f = RagdollForce.momentum(g.ammo, g.dmg, g.shell) * 18F / (g.shell ? 9 : 1); for (int q = 0; q < g.pellets; q++) h.add(part, 1, 0, 0, f); RagdollForce.instead(h, part, gf, gu, 0, sc, o); for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[]{o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0}); } }
                  if (i == 14) x5 = Throw.com(b, M, 0); if (mode > 0 && i != 4 && i % 2 == 0 && m.step(st, b, .02F, o)) Tune.couple(id, b, o); Bullet.stepSimulation(.01F, 0, 0F); }
               RigWorld.read(id, b); sum += Throw.com(b, M, 0) - x0; v1 += (x5 - x0) / .1; Bullet.removeRagdoll(id); }
            s.append(String.format(" | %s %s %.2f m/s %.2f m", part == 1 ? "chest" : "arm", mode == 0 ? "game" : "new", v1 / n, sum / n)); }
         System.out.println(s); } } }
