import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.*;
import java.util.List;
import pzopt.*;
import zombie.core.physics.Bullet;
/**
 * A corpse dragged by RagdollGrip over the floor, against the library, with the player's path as the game moves it (frames at some rate, the physics in 10 ms steps).
 * Prints grip error and limb speeds; with a file name also a contact sheet. args: [kind 0-3 | all] [scene walk|turns|jerk|spin|long|all] [fps] [sheet.png] [key=value of RagdollGrip / RagdollMuscles]
 */
public class Drag {
   static final int[][] PART = {{1, 1, 1}, {1, 1, 1}, {4, 6}, {4, 6}};
   static final String[][] BONE = {{"Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_Spine"}, {"Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_Spine"}, {"Bip01_L_Foot", "Bip01_R_Foot"}, {"Bip01_L_Foot", "Bip01_R_Foot"}};
   static final float[][] HOLD = {{1, 1, .35F}, {1, 1, .35F}, {1, 1}, {1, 1}};
   static final int[] T = {0, 60, 130, 200, 260, 320, 380, 450, 520, 600, 700}; static final int W = 330, H = 230;
   static float friction = .9F, rolling = .1F, spinDamp = .85F; static final boolean LOG = Boolean.getBoolean("log"); static int[] under = new int[11]; static boolean tension = true;

   /** Player: x, y, yaw (the way they face; they walk backwards), moving. */
   static float[] path(String scene, float t) {
      float x = 0, y = 0, yaw = 0, v = 0, dt = .01F; Random r = new Random(5); float want = 0, speed = .85F, turn = 6F; float next = 0; 
      for (float s = 0; s < t; s += dt) {
         switch (scene) {
            case "walk": want = 0; v = s > .5F ? speed : 0; break;
            case "turns": v = s < .5F || s > 5.6F && s < 6.6F ? 0 : speed; want = s < 2.2F ? 0 : s < 3.6F ? 1.57F : s < 4.6F ? 3.14F : 4.1F; break;
            case "jerk": v = (int)(s / .35F) % 2 == 0 ? 0 : 1.6F; want = (int)(s / 1.4F) % 2 == 0 ? 0 : .6F; break;
            case "spin": v = 0; want = s * 5F; turn = 9F; break;
            case "push": v = s < 2 ? speed : -speed; break; // the player walks at the corpse
            default: if (s >= next) { next = s + .4F + r.nextFloat() * 2F; want += (r.nextFloat() - .5F) * 5F; v = r.nextFloat() < .25F ? 0 : .4F + r.nextFloat(); turn = 2F + r.nextFloat() * 7F; }
         }
         float d = want - yaw; yaw += Math.signum(d) * Math.min(Math.abs(d), turn * dt); x -= Math.cos(yaw) * v * dt; y -= Math.sin(yaw) * v * dt;
      }
      return new float[] {x, y, yaw, v};
   }
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true));
      for (int i = 4; i < a.length; i++) { String[] kv = a[i].split("="); if (kv[0].equals("tension")) { tension = Float.parseFloat(kv[1]) > 0; continue; } if (kv[0].equals("friction")) { friction = Float.parseFloat(kv[1]); continue; } if (kv[0].equals("spinDamp")) { spinDamp = Float.parseFloat(kv[1]); continue; } Class<?> c = null; for (Class<?> x : new Class<?>[] {RagdollGrip.class, RagdollMuscles.class}) try { x.getField(kv[0]); c = x; } catch (NoSuchFieldException e) { } c.getField(kv[0]).setFloat(null, Float.parseFloat(kv[1])); }
      Set<String> names = new TreeSet<>(); for (String[] k : DragGeometry.KINDS) names.addAll(List.of(k).subList(1, 5)); var clips = RigWorld.clips(names.toArray(new String[0]));
      String[] scenes = a.length < 2 || a[1].equals("all") ? new String[] {"walk", "turns", "jerk", "spin", "push", "long"} : new String[] {a[1]}; int id = 1; float fps = a.length > 2 ? Float.parseFloat(a[2]) : 90;
      for (int k = 0; k < 4; k++) if (a.length == 0 || a[0].equals("all") || a[0].equals("" + k)) for (String s : scenes) run(id++, k, s, fps, a.length > 3 && !a[3].equals("-") ? a[3] : null, clips);
   }
   static void run(int id, int kind, String scene, float fps, String sheet, Map<String, RigWorld.Clip> clips) throws Exception {
      String[] K = DragGeometry.KINDS[kind]; float off = Float.parseFloat(K[5]), turned = (float)Math.toRadians(Float.parseFloat(K[6])), cx = RigWorld.CX * 8 + 24.5F, cy = RigWorld.CY * 8 + 24.5F, length = scene.equals("long") ? Float.parseFloat(System.getProperty("secs", "60")) : 7; // the rig has floor from tile 320 on
      var walk = clips.get(K[3]); int[] bones = new int[PART[kind].length]; for (int i = 0; i < bones.length; i++) bones[i] = DragGeometry.bone(BONE[kind][i]);
      var grip = new RagdollGrip(PART[kind], HOLD[kind], Tune.PARTS); var mus = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); var st = new RagdollMuscles.State();
      float acc = 0, dtf = 1 / fps; float[] b = new float[77], prev = new float[77], out = new float[33], tg = new float[bones.length * 3], at = new float[3]; int step = 0, sh = 0; long ns = 0;
      List<Float> err = new ArrayList<>(), vel = new ArrayList<>(), slip = new ArrayList<>(); float low = 9, high = 0, over = 0, worst = 0; int overN = 0, n = 0, asleep = 0; float path = 0; float[] last = path(scene, 0);
      BufferedImage img = sheet == null ? null : new BufferedImage(W * T.length, H * 2, BufferedImage.TYPE_INT_RGB); Graphics2D g = img == null ? null : img.createGraphics(); if (g != null) { g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON); g.setColor(Color.WHITE); g.fillRect(0, 0, W * T.length, H * 2); }
      for (float t = 0; t < length; t += dtf) {
         float[] p = scene.equals("long") ? (last = walkOn(last, t, dtf)) : path(scene, t); float yaw = p[2] + turned, X = cx + p[0] + (float)Math.cos(yaw) * off, Y = cy + p[1] + (float)Math.sin(yaw) * off; // a frame: the character is put, the clip advances
         float ct = (t * .8F) % walk.dur(); float[] w = DragGeometry.fk(RigWorld.pose(walk, ct), X, Y, yaw); for (int i = 0; i < bones.length; i++) System.arraycopy(w, bones[i] * 7, tg, i * 3, 3);
         if (t == 0) { RigWorld.add(id, X, Y, yaw, walk, ct); RigWorld.read(id, b); Bullet.setRagdollBodyDynamics(id, new float[] {11, .05F, spinDamp, 1E6F, 0, 0, friction, rolling}); grip.grab(b, tg); mus.posture(b); System.arraycopy(b, 0, prev, 0, 77); } else { grip.target(tg, dtf); float[] q = RigWorld.axis(0, 1, 0, -yaw); Bullet.updateRagdoll(id, X, .01F, Y, q[0], q[1], q[2], q[3]); }
         acc += dtf;
         while (acc >= .01F) { acc -= .01F; RigWorld.read(id, b); long n0 = System.nanoTime();
            if (Bullet.getRagdollSimulationState(id) != 1) { asleep++; Bullet.setRagdollActive(id, true); }
            grip.step(b, .01F, 1F, (q, jx, jy, jz, rx, ry, rz) -> Bullet.applyImpulse(id, q, new float[] {jx, jy, jz, rx, ry, rz}));
            st.sinceHit = 1.1F; if (tension && mus.step(st, b, .01F, out)) Tune.couple(id, b, out); ns += System.nanoTime() - n0;
            if (step > 20) { err.add(grip.error); for (int q = 0; q < 11; q++) { float v = 0; for (int i = 0; i < 3; i++) { float e = b[q*7+i] - prev[q*7+i]; v += e * e; } vel.add((float)Math.sqrt(v) / .01F); if (b[q*7+1] < -.04F && under[q]++ % 40 == 0 && LOG) System.out.printf(Locale.ROOT, "   under the floor: %s step %d at %.2f %.2f %.2f for %d%n", RigWorld.PART[q], step, b[q*7] - cx, b[q*7+1], b[q*7+2] - cy, under[q]); if (b[q*7+1] >= -.04F) under[q] = 0; low = Math.min(low, b[q*7+1]); high = Math.max(high, b[q*7+1]); } for (int j = 0; j < 10; j++) { float u = mus.use(j, b); n++; if (u > 1.02F) overN++; worst = Math.max(worst, u); } }
            System.arraycopy(b, 0, prev, 0, 77);
            if (g != null && sh < T.length && T[sh] == step) { float[] pl = DragGeometry.fk(RigWorld.pose(clips.get(K[1]), ct), cx + p[0], cy + p[1], p[2]); float[] au = new float[77]; RigWorld.add(90000 + id, X, Y, yaw, walk, ct); RigWorld.read(90000 + id, au); Bullet.removeRagdoll(90000 + id);
               for (int m = 0; m < 2; m++) { g.setClip(sh * W, m * H, W, H); g.setColor(Color.LIGHT_GRAY); g.drawRect(sh * W, m * H, W, H); g.setColor(Color.BLACK); g.drawString((m == 0 ? "clip " : "ragdoll ") + step * 10 + " ms", sh * W + 6, m * H + 14); player(g, pl, sh * W, m * H, cx + p[0], cy + p[1]); bodies(g, m == 0 ? au : b, sh * W, m * H, cx + p[0], cy + p[1]); } sh++; }
            step++; Bullet.stepSimulation(.01F, 0, 0F); }
      }
      Bullet.removeRagdoll(id); err.sort(null); vel.sort(null);
      System.out.printf(Locale.ROOT, "%-12s %-5s grip error cm mean %.1f p95 %.1f max %.1f | body speed m/s p50 %.2f p99 %.2f max %.2f | centres %.2f..%.2f m | past everyday range %.1f%% most %.1fx | asleep %d | %.0f us/step%n", K[0], scene, 100 * mean(err), 100 * q(err, .95F), 100 * q(err, 1), q(vel, .5F), q(vel, .99F), q(vel, 1), low, high, 100F * overN / n, worst, asleep, ns / 1000F / step);
      if (g != null) javax.imageio.ImageIO.write(img, "png", new File(sheet.replace(".png", "-" + kind + "-" + scene + ".png")));
   }
   static Random R = new Random(11); static float want, vv, trn = 4, nxt;
   static float[] walkOn(float[] l, float t, float dt) { if (t == 0) { R = new Random(11); want = vv = 0; nxt = 0; } if (t >= nxt) { nxt = t + .4F + R.nextFloat() * 2; want = l[2] + (R.nextFloat() - .5F) * 5; vv = R.nextFloat() < .25F ? 0 : .4F + R.nextFloat(); trn = 2 + R.nextFloat() * 7; } float d = want - l[2], yaw = l[2] + Math.signum(d) * Math.min(Math.abs(d), trn * dt); float x = l[0] - (float)Math.cos(yaw) * vv * dt, y = l[1] - (float)Math.sin(yaw) * vv * dt; if (Math.hypot(x, y) > 14) { want = yaw = (float)Math.atan2(y, x); } return new float[] {x, y, yaw, vv}; }
   static float mean(List<Float> l) { double s = 0; for (float f : l) s += f; return (float)(s / l.size()); }
   static float q(List<Float> l, float p) { return l.get(Math.min(l.size() - 1, (int)(p * l.size()))); }
   static final float S = 115;
   static int x(float x, float z, float px, float pz, int ox) { return ox + W / 2 + Math.round((x - px + (z - pz) * .35F) * S); }
   static int y(float y, float z, float pz, int oy) { return oy + H - 45 - Math.round((y - (z - pz) * .3F) * S); }
   static void bodies(Graphics2D g, float[] b, int ox, int oy, float px, float pz) {
      float[] len = {.2F, .3F, .2F, .4F, .42F, .4F, .42F, .26F, .28F, .26F, .28F};
      for (int p = 0; p < 11; p++) { float[] u = Frames.rot(Frames.q(b, p), 0, len[p] / 2, 0); g.setColor(p < 3 ? Color.DARK_GRAY : p == 3 || p == 4 || p == 7 || p == 8 ? new Color(30, 90, 220) : new Color(220, 70, 30)); g.setStroke(new BasicStroke(p == 2 ? 16 : p < 2 ? 18 : 8, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
         g.drawLine(x(b[p*7]-u[0], b[p*7+2]-u[2], px, pz, ox), y(b[p*7+1]-u[1], b[p*7+2]-u[2], pz, oy), x(b[p*7]+u[0], b[p*7+2]+u[2], px, pz, ox), y(b[p*7+1]+u[1], b[p*7+2]+u[2], pz, oy)); } g.setStroke(new BasicStroke(1));
   }
   static void player(Graphics2D g, float[] f, int ox, int oy, float px, float pz) {
      g.setColor(new Color(60, 170, 60)); g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
      for (int b = 2; b < 28; b++) { if (b == 19) continue; int p = RigWorld.PARENT[b]; if (p < 1) continue; g.drawLine(x(f[p*7], f[p*7+2], px, pz, ox), y(f[p*7+1], f[p*7+2], pz, oy), x(f[b*7], f[b*7+2], px, pz, ox), y(f[b*7+1], f[b*7+2], pz, oy)); }
      g.setColor(new Color(0, 110, 0)); for (String s : new String[] {"Bip01_L_Hand", "Bip01_R_Hand", "Bip01_Head"}) { int b = DragGeometry.bone(s) * 7; g.fillOval(x(f[b], f[b+2], px, pz, ox) - 5, y(f[b+1], f[b+2], pz, oy) - 5, 10, 10); } g.setStroke(new BasicStroke(1));
   }
}
