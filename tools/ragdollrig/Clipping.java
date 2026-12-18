import java.nio.*;
import java.util.*;
import zombie.core.physics.Bullet;

/**
 * Where ragdolls end up stuck in a wall or a parked car. walls: a fence line (the library's WallN box, 0.1 thick) beside the body, shot at it.
 * car: a static CarNormal, the body shot at it. A part counts as through when its centre is on the other side of the fence than the pelvis's, or inside
 * a car box. Arguments: wall | car | probe.
 */
public class Clipping {
   static final int WY = RigWorld.CY * 8 + 4, WX = RigWorld.CX * 8 + 4; // the fence runs along the north edge of this row of squares
   static final String[] CLIPS = {"Zombie_FenceClaw", "Zombie_Idle", "Zombie_Walk1"};
   static float[][] BOX = {{0, .1575F, -.0055F, .8681F, .3187F, 2.5385F, 0}, {0, .3626F, .3113F, .8022F, .1758F, .4945F, 41}, {0, .3846F, -.602F, .8022F, .3956F, .1868F, 44},
         {0, .4554F, -.1758F, .8022F, .2747F, .7143F, 0}};

   static void chunk(int wx, int wy, boolean wall) {
      ByteBuffer bb = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
      bb.put((byte)8).putShort((short)wx).putShort((short)wy).putShort((short)0).putShort((short)0).putShort((short)0);
      for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
         boolean w = wall && wy * 8 + y == WY;
         bb.put((byte)x).put((byte)y).put((byte)(w ? 2 : 1)).put((byte)7);
         if (w) bb.put((byte)2);
      }
      bb.put((byte)-1).put((byte)-1);
      Bullet.ToBullet(bb);
   }

   static void fence(boolean on) {
      for (int wx = RigWorld.CX - 1; wx <= RigWorld.CX + 1; wx++) chunk(wx, WY / 8, on);
   }

   static void carScript() {
      float s = 1.82F; // CarNormal modelScale
      float[] p = new float[200];
      int n = 0;
      for (float v : new float[] {s, 800, .3F, 30, 2.83F, 2.88F, 10, .2F, 140, 4, 4}) p[n++] = v;
      float[][] w = {{1, .3626F, -.3022F, .8516F}, {1, -.3626F, -.3022F, .8516F}, {0, .3626F, -.3022F, -.6099F}, {0, -.3626F, -.3022F, -.6099F}};
      for (float[] q : w) { for (float v : q) p[n++] = v; p[n++] = .15F; }
      p[n++] = 4;
      for (float[] b : BOX) { p[n++] = 1; for (int i = 0; i < 6; i++) p[n++] = b[i]; p[n++] = b[6]; p[n++] = 0; p[n++] = 0; }
      Bullet.defineVehicleScript("Rig.Car", p);
   }

   /** Depth of a point inside the car (0 = outside), the car standing at cx, h, cz along the z axis. */
   static float inCar(float x, float y, float z, float cx, float h, float cz, float s) {
      float best = 0;
      for (float[] b : BOX) {
         float dx = (x - cx) - b[0] * s, dy = (y - h) - b[1] * s, dz = (z - cz) - b[2] * s, a = (float)Math.toRadians(b[6]), c = (float)Math.cos(a), si = (float)Math.sin(a);
         float ly = dy * c + dz * si, lz = -dy * si + dz * c;
         best = Math.max(best, Math.min(b[3] * s / 2 - Math.abs(dx), Math.min(b[4] * s / 2 - Math.abs(ly), b[5] * s / 2 - Math.abs(lz))));
      }
      return best;
   }

   public static void main(String[] a) throws Exception {
      RigWorld.open(); for (String kv : a) if (kv.contains("=")) pzopt.RagdollSolid.class.getField(kv.split("=")[0]).setFloat(null, Float.parseFloat(kv.split("=")[1]));
      Map<String, RigWorld.Clip> clips = RigWorld.clips(CLIPS);
      System.out.println("clips " + clips.keySet());
      if (a[0].equals("probe")) { // where the fence box is: a body standing on each side, pushed at it
         fence(true);
         int id = 1;
         for (float y : new float[] {323.4F, 324.6F}) {
            RigWorld.add(id, 324.5F, y, 0, RigWorld.tpose, .1F);
            float[] b = new float[77];
            for (int i = 0; i < 300; i++) { if (i < 120) Bullet.applyImpulse(id, 0, new float[] {0, 0, y < 324 ? 3 : -3, 0, 0, 0}); Bullet.stepSimulation(.01F, 0, 0F); }
            RigWorld.read(id, b);
            System.out.printf("from %.1f pelvis ends at z %.3f%n", y, b[2]); id++;
         }
         return;
      }
      boolean car = a[0].equals("car"), fix = a.length > 1 && a[1].equals("fix");
      float hc = 0, s = 1.82F;
      if (car) { carScript(); Bullet.addVehicle(1, 324.5F, 324.5F, .8F, 0, 0, 0, 1, "Rig.Car"); Bullet.setVehicleStatic(1, true); Bullet.stepSimulation(.01F, 0, 0F);
         float[] v = new float[200]; Bullet.getOwnVehiclePhysics(1, v); hc = v[2]; System.out.println("car at " + Arrays.toString(Arrays.copyOf(v, 7))); }
      else fence(true);
      for (boolean fitted : new boolean[] {false, true}) {
         RigWorld.joints(fitted ? pzopt.RagdollJoints.upload(false) : null);
         int id = 10 + (fitted ? 5000 : 0);
         for (String cn : clips.keySet()) for (float dist : car ? new float[] {1.0F, 1.2F, 1.5F} : new float[] {.15F, .3F, .5F, .8F, 1.5F}) for (float imp : new float[] {0, 30, 90, 700}) {
            int n = 0, through = 0, parts = 0, startThrough = 0, crossed = 0, shifted = 0; float deep = 0, most = 0, travel = 0;
            Random r = new Random(5);
            for (int k = 0; k < 24; k++) {
               boolean face = k % 2 == 0; float yaw = (face ? (float)Math.PI / 2 : r.nextFloat() * 6.28F);
               float px = car ? 324.5F + dist : WX + .3F + r.nextFloat(), py = car ? 324F + r.nextFloat() : WY + dist, pw = car ? r.nextFloat() * 6.28F : yaw, pt = r.nextFloat() * .8F;
               RigWorld.add(id, px, py, pw, clips.get(cn), pt);
               if (fix && !car) { // as the game side does it: read the bodies, move the root, upload the pose again, before any step
                  float[] q = new float[77]; RigWorld.read(id, q); float sh = 0;
                  for (int p = 0; p < 11; p++) { float d = pzopt.RagdollSolid.shift(WY, py, q[p*7+2] + RigWorld.OY, pzopt.RagdollSolid.reach(q, p, 2)); if (Math.abs(d) > Math.abs(sh)) sh = d; }
                  if (sh != 0) { shifted++; most = Math.max(most, Math.abs(sh)); Bullet.removeRagdoll(id); RigWorld.add(id, px, py + sh, pw, clips.get(cn), pt); } } // RagdollController.reinitialize: out of the world and in again
               float[] b = new float[77]; boolean st = false; float side0 = 0;
               for (int i = 0; i < 400; i++) {
                  if (i == 1) { RigWorld.read(id, b); side0 = b[2] + RigWorld.OY - WY; for (int p = 0; p < 11; p++) st |= car ? inCar(b[p*7], b[p*7+1], b[p*7+2], 324.5F, hc, 324.5F, s) > .02F : (b[p*7+2] + RigWorld.OY - WY) * side0 < 0; }
                  if (i == 2 && imp > 0) { int hp = new int[] {0, 1, 2, 7, 10, 4}[k / 2 % 6]; float[] j = car ? new float[] {-imp, imp * .1F, 0, 0, 0, 0} : new float[] {0, imp * .1F, -imp, 0, 0, 0}; Bullet.applyImpulse(id, hp, j);
                     float[] o = new float[33]; if (fix && pzopt.RagdollSolid.spread(hp, j[0], j[1], j[2], Throw.DICE, o)) for (int p = 0; p < 11; p++) Bullet.applyImpulse(id, p, new float[] {o[p*3], o[p*3+1], o[p*3+2], 0, 0, 0}); }
                  Bullet.stepSimulation(.01F, 0, 0F);
               }
               RigWorld.read(id, b); int t = 0; travel += (float)Math.hypot(b[0] - px, b[2] - py);
               for (int p = 0; p < 11; p++) if (car) { float d = inCar(b[p*7], b[p*7+1], b[p*7+2], 324.5F, hc, 324.5F, s); if (d > .03F) t++; deep = Math.max(deep, d); } else if ((b[p*7+2] + RigWorld.OY - WY) * (b[2] + RigWorld.OY - WY) < 0) t++;
               if (!(b[0] == b[0])) throw new IllegalStateException("the world has gone NaN at body " + id); n++; parts += t; if (t > 0) through++; if (st) startThrough++; if (!car && (b[2] + RigWorld.OY - WY) * side0 < 0) crossed++;
               Bullet.removeRagdoll(id++);
            }
            System.out.printf("%-7s %-17s dist %.2f imp %3.0f | %d falls: split at start %2d, split at rest %2d (parts %.1f), whole body crossed %d, travel %.2f%s%n", fitted ? "fitted" : "game", cn, dist, imp, n, startThrough, through, through == 0 ? 0F : (float)parts / through, crossed, travel / n, car ? " deepest " + deep : shifted > 0 ? String.format(", started back %d (most %.2f)", shifted, most) : "");
         }
      }
   }
}
