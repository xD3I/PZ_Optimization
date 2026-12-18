import java.awt.*; import java.awt.image.BufferedImage; import java.io.File; import pzopt.*; import zombie.core.physics.Bullet;
/** Contact sheet of one blast: the game, muscles without and with the falling motion; the view follows the body. args: out.png part yaw */
public class Air { static final int[] T = {2, 8, 14, 20, 26, 32, 38, 46, 56, 70, 100, 200};
   public static void main(String[] a) throws Exception { RigWorld.open(); var clip = RigWorld.clips("Zombie_Idle").get("Zombie_Idle"); int part = Integer.parseInt(a[1]); float yaw = Float.parseFloat(a[2]); float[] M = Throw.mass();
      var img = new BufferedImage(Sheet.W * T.length, Sheet.H * 3, BufferedImage.TYPE_INT_RGB); Graphics2D g = img.createGraphics(); g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(Color.WHITE); g.fillRect(0, 0, img.getWidth(), img.getHeight());
      for (int mode = 0; mode < 3; mode++) { RigWorld.joints(mode == 0 ? null : RagdollJoints.upload(true)); RagdollMuscles.airReach = mode == 2 ? 1 : 0; var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS);
         int id = 1 + mode, k = 0; float[] b = new float[77], o = new float[33]; var s = new RagdollMuscles.State(); RigWorld.add(id, 324.5F, 324.5F, yaw, clip, .3F);
         for (int i = 0; i <= 200; i++) { RigWorld.read(id, b);
            if (k < T.length && T[k] == i) { float[] c = b.clone(); float dx = (float)Throw.com(b, M, 0) - 324.8F; for (int p = 0; p < 11; p++) c[p*7] -= dx; Sheet.draw(g, c, k++ * Sheet.W, mode * Sheet.H, new String[]{"game ", "muscles ", "+ falling motion "}[mode] + (i - 2) * 10 + " ms, " + String.format("%.1f m", dx + .3F)); }
            if (i == 2) { Bullet.applyImpulse(id, part, new float[]{700, 70, 0, 0, 0, 0}); if (mode > 0 && RagdollSolid.spread(part, 700, 70, 0, Throw.DICE, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[]{o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0}); }
            if (mode > 0 && i != 2 && m.step(s, b, .01F, o)) Tune.couple(id, b, o); if (mode > 0 && i == 3) { java.util.Arrays.fill(o, 0); m.kick(b, part, 1, 0, 0, 15, new float[] {.2F, .7F, .9F, .4F}, o); Tune.couple(id, b, o); } Bullet.stepSimulation(.01F, 0, 0F); }
         Bullet.removeRagdoll(id); }
      javax.imageio.ImageIO.write(img, "png", new File(a[0])); } }
