import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import pzopt.*;
import zombie.core.physics.Bullet;
/** Contact sheet: the same shot without (top) and with muscles (bottom), side view across the shot. args: out.png clip part impulse yaw */
public class Sheet {
   static final int[] T = {0, 8, 16, 25, 35, 45, 60, 80, 110, 160, 300}; static final int W = 230, H = 300;
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); var clip = RigWorld.clips(a[1]).get(a[1]);
      int part = Integer.parseInt(a[2]); float imp = Float.parseFloat(a[3]), yaw = Float.parseFloat(a[4]);
      var img = new BufferedImage(W * T.length, H * 3, BufferedImage.TYPE_INT_RGB); Graphics2D g = img.createGraphics();
      g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(Color.WHITE); g.fillRect(0, 0, W * T.length, H * 3);
      for (int mode = 0; mode < 3; mode++) { RigWorld.joints(mode == 0 ? null : RagdollJoints.upload(mode == 2));
         int id = 1 + mode; float[] b = new float[77], out = new float[33]; var s = new RagdollMuscles.State();
         RigWorld.add(id, 324.5F, 324.5F, yaw, clip, 0.3F); int k = 0;
         for (int i = 0; i <= 300; i++) {
            RigWorld.read(id, b);
            if (k < T.length && T[k] == i) draw(g, b, k++ * W, mode * H, (new String[]{"stock ", "fitted joints ", "fitted + muscles "}[mode]) + i * 10 + " ms");
            if (i == 2) { Bullet.applyImpulse(id, part, new float[]{imp, imp * .2F, 0, 0, 0, 0}); if (mode == 2) { java.util.Arrays.fill(out, 0); m.kick(b, part, 1, 0, 0, 6F * Math.min(2.5F, imp / 30F), new float[]{.8F, .3F, .6F, .2F}, out); Tune.couple(id, b, out); } }
            if (mode == 2 && Bullet.getRagdollSimulationState(id) == 1 && m.step(s, b, .01F, out)) Tune.couple(id, b, out);
            Bullet.stepSimulation(.01F, 0, 0F);
         }
         Bullet.removeRagdoll(id);
      }
      javax.imageio.ImageIO.write(img, "png", new File(a[0]));
   }
   static void draw(Graphics2D g, float[] b, int ox, int oy, String label) {
      g.setColor(Color.LIGHT_GRAY); g.drawRect(ox, oy, W, H); g.setColor(Color.BLACK); g.drawString(label, ox + 6, oy + 14); g.drawLine(ox, oy + H - 20, ox + W, oy + H - 20);
      float[] len = {.2F, .3F, .2F, .4F, .42F, .4F, .42F, .26F, .28F, .26F, .28F};
      for (int p = 0; p < 11; p++) {
         float[] u = Frames.rot(Frames.q(b, p), 0, len[p] / 2, 0); Color c = p < 3 ? Color.DARK_GRAY : p == 3 || p == 4 || p == 7 || p == 8 ? new Color(30, 90, 220) : new Color(220, 70, 30);
         g.setColor(c); g.setStroke(new BasicStroke(p == 2 ? 16 : p < 2 ? 20 : 9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
         g.drawLine(x(b[p*7]-u[0], b[p*7+2]-u[2], ox), y(b[p*7+1]-u[1], b[p*7+2]-u[2], oy), x(b[p*7]+u[0], b[p*7+2]+u[2], ox), y(b[p*7+1]+u[1], b[p*7+2]+u[2], oy)); g.setStroke(new BasicStroke(1));
      }
   }
   static int x(float x, float z, int ox) { return ox + W / 2 - 40 + Math.round((x - 324.5F + (z - 324.5F) * .35F) * 130); }
   static int y(float y, float z, int oy) { return oy + H - 24 - Math.round((y - (z - 324.5F) * .25F) * 130); }
}
