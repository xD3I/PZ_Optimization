import java.nio.*;
import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;

/**
 * A flight of stairs (the library's own: 12 treads and risers over three squares, going up to the north) and the falls on it.
 * Arguments: key=value of RagdollStairs' tunables, or "joints" (does a new joint table reach a live ragdoll?).
 */
public class Stairs {
   static final int MY = RigWorld.CY * 8 + 4, MX = MY; // the middle square of the flight
   static final float LEVEL = 2.44949F;
   static final String[] CLIPS = {"Zombie_Walk", "Zombie_Idle", "Zombie_Lunge"};

   static void chunk(int wx, int wy, int level) {
      ByteBuffer bb = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN);
      bb.put((byte)8).putShort((short)wx).putShort((short)wy).putShort((short)0).putShort((short)1).putShort((short)level);
      for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
         int sx = wx * 8 + x, sy = wy * 8 + y; boolean mid = level == 0 && sx == MX && sy == MY, flight = sx == MX && Math.abs(sy - MY) <= 1;
         boolean floor = level == 0 || sy < MY - 1; // upstairs the floor starts behind the flight
         boolean wall = walls != 0 && Math.abs(sy - MY) <= 1 && (sx == MX || sx == MX + 1);
         bb.put((byte)x).put((byte)y).put((byte)((floor ? 1 : 0) + (mid ? 1 : 0) + (wall ? 1 : 0)));
         if (floor) bb.put((byte)7);
         if (wall) bb.put((byte)3); // WallW + 1: both sides of the flight
         if (mid) bb.put((byte)8); // StairsMiddleNorth + 1
      }
      bb.put((byte)-1).put((byte)-1);
      Bullet.ToBullet(bb);
   }

   static void open() throws Exception {
      RigWorld.open();
      for (int wx = RigWorld.CX - 2; wx <= RigWorld.CX + 2; wx++) for (int wy = RigWorld.CY - 2; wy <= RigWorld.CY + 2; wy++) { Bullet.setChunkMinMaxLevel(wx, wy, 0, 1); chunk(wx, wy, 0); chunk(wx, wy, 1); }
   }

   /** The game's getApparentZ for a point of the flight, in metres. */
   static float apparent(float z) {
      float s = MY + 2 - z; // squares up the flight
      return LEVEL * (s <= 0 ? 0 : s >= 3 ? 1 : s < 1 ? .01F + s * .4233F : s < 2 ? .4333F + (s - 1) * .3333F : .7666F + (s - 2) * .2334F);
   }

   /** Top of the step under a point, in metres (the floor beside and before the flight). */
   static float surface(float x, float z) {
      if (z < MY - 1) return LEVEL;
      if (x < MX || x > MX + 1 || z > MY + 1.975F) return 0.02F;
      int i = Math.min(11, (int)((MY + 1.975F - z) / .25F));
      return .152F + .2041F * i;
   }

   static void add(int id, float x, float z, float yaw, RigWorld.Clip c, float t) {
      float[] q = RigWorld.axis(0, 1, 0, -yaw), lr = RigWorld.localRot(); float h = apparent(z);
      Bullet.addRagdoll(id, x, h, z, q[0], q[1], q[2], q[3]);
      Bullet.setRagdollLocalTransformRotation(id, lr[0], lr[1], lr[2], lr[3]);
      Bullet.updateRagdoll(id, x, h, z, q[0], q[1], q[2], q[3]);
      Bullet.updateRagdollSkeletonTransforms(id, RigWorld.N, RigWorld.pose(c, t));
      Bullet.updateRagdollSkeletonPreviousTransforms(id, RigWorld.N, 1F / 60, RigWorld.velocity(c, t, 1F / 60));
      Bullet.setRagdollActive(id, true);
   }

   public static void main(String[] a) throws Exception {
      for (String kv : a) if (kv.contains("=")) {
         String k = kv.split("=")[0]; float v = Float.parseFloat(kv.split("=")[1]);
         try { Stairs.class.getDeclaredField(k).setFloat(null, v); } catch (NoSuchFieldException e) { RagdollStairs.class.getField(k).setFloat(null, v); }
      }
      open();
      var clips = RigWorld.clips(CLIPS);
      if (a.length > 0 && a[0].equals("surface")) { // probe the steps: a limp body dropped along the flight
         for (float z = MY - 2.5F; z < MY + 3.5F; z += .25F) {
            int id = (int)(z * 100);
            add(id, MX + .5F, z, 0, RigWorld.tpose, .1F); float[] b = new float[77];
            for (int i = 0; i < 30; i++) Bullet.stepSimulation(.01F, 0, 0F);
            RigWorld.read(id, b); System.out.printf("up %.2f apparent %.2f surface %.2f calves %.2f %.2f%n", MY + 2 - z, apparent(z), surface(MX + .5F, z), b[4*7+1], b[6*7+1]); Bullet.removeRagdoll(id);
         }
         return;
      }
      if (a.length > 0 && a[0].equals("joints")) {
         float[][] end = new float[3][77];
         for (int k = 0; k < 3; k++) { // 0: game's joints; 1: the fitted table arrives after 0.3 s; 2: fitted from the start
            RigWorld.joints(k == 2 ? RagdollJoints.upload(false) : null);
            add(1 + k, MX + .5F, MY - .5F, 1F, clips.get("Zombie_Walk"), .3F);
            for (int i = 0; i < 100; i++) { if (i == 30 && k == 1) RigWorld.joints(RagdollJoints.upload(false)); Bullet.stepSimulation(.01F, 0, 0F); }
            RigWorld.read(1 + k, end[k]); Bullet.removeRagdoll(1 + k);
            System.out.printf("%s: pelvis %.4f %.4f %.4f%n", new String[]{"game", "game, fitted table after 0.3 s", "fitted"}[k], end[k][0], end[k][1], end[k][2]);
         }
         return;
      }
      var ms = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS);
      int id = 100;
      System.out.println("24 falls a row, 10 s each; walls on both sides of the flight: " + (walls != 0) + ", distance from the library's origin: " + (RigWorld.FAR ? "72 km" : "0.3 km"));
      for (int mode = only < 0 ? 0 : (int)only; mode < (only < 0 ? 2 : only + 1); mode++) {
         RigWorld.joints(mode == 0 ? null : RagdollJoints.upload(full != 0));
         for (int where = 0; where < 3; where++) for (int face = 0; face < 3; face++) {
            Random r = new Random(11); float run = 0, peak = 0, rest = 0, deep = 0; int n = 0, below = 0, asleep = 0, bad = 0, onSteps = 0, off = 0, bodies = 0;
            for (int k = 0; k < 24; k++) {
               float z = MY - .5F + where + (r.nextFloat() - .5F) * .6F, x = MX + .35F + r.nextFloat() * .3F;
               float yaw = new float[]{(float)Math.PI / 2, -(float)Math.PI / 2, 0}[face] + (r.nextFloat() - .5F) * .6F; // facing down (south), up (north), across
               RigWorld.Clip c = clips.get(CLIPS[k % 3]);
               add(id, x, z, yaw, c, r.nextFloat() * .8F * c.dur());
               float[] b = new float[77], out = new float[33], p = new float[77]; int last = 0;
               var s = new RagdollMuscles.State(); var st = new RagdollStairs.State(); st.flight = RagdollStairs.flight(true, 0, MX, MY + 1, 0); float[] dice = {r.nextFloat(), r.nextFloat()}; int dyn = 0;
               for (int i = 0; i < 1000; i++) {
                  if (i % (int)every != 0) { Bullet.stepSimulation(.01F, 0, 0F); continue; } // a read cuts the parts' speeds (Ragdoll::clampVelocity): once a frame, as in the game
                  RigWorld.read(id, b); float v = 0;
                  if (i % 10 == 0) { // over 0.1 s: the far world moves in steps of 8 mm
                     if (i > 0) for (int q = 0; q < 11; q++) { float e = 0; for (int j = 0; j < 3; j++) { float d = b[q*7+j] - p[q*7+j]; e += d * d; } v = Math.max(v, (float)Math.sqrt(e) * 10); }
                     if (v > .25F) last = i; peak = Math.max(peak, v); System.arraycopy(b, 0, p, 0, 77); if (!(v < 60)) { bad++; break; }
                  }
                  if (i == 0 && shot != 0) Bullet.applyImpulse(id, 1, new float[]{0, 0, -shot, 0, 0, 0}); // a shot in the chest from the foot of the flight
                  if (mode == 1 && Bullet.getRagdollSimulationState(id) == 1) {
                     if (RagdollStairs.step(st, b, .01F * every, shot != 0, 0, up, dice, out)) for (int q = 0; q < 11; q++) if (out[q*3] != 0 || out[q*3+2] != 0) Bullet.applyImpulse(id, q, new float[]{out[q*3], out[q*3+1], out[q*3+2], 0, 0, 0});
                     if (st.dynamics != dyn) { dyn = st.dynamics; float[] d = RagdollStairs.dynamics(st); if (d == null) Bullet.resetRagdollBodyDynamics(id); else Bullet.setRagdollBodyDynamics(id, d); }
                     if (st.speed > RagdollStairs.moving) s.calm(RagdollStairs.tone);
                     if (ms.step(s, b, .01F * every, out)) Tune.couple(id, b, out);
                  }
                  Bullet.stepSimulation(.01F, 0, 0F);
               }
               n++; run += b[2] - z; rest += last * .01F; if (Bullet.getRagdollSimulationState(id) != 1) asleep++; if (b[0] < MX || b[0] > MX + 1) off++; else if (b[1] > .35F) onSteps++;
               boolean in = false;
               for (int q = 0; q < 11; q++) { float d = surface(b[q*7], b[q*7+2]) - b[q*7+1]; if (d > .02F) { below++; in = true; } deep = Math.max(deep, d); }
               if (in) bodies++;
               Bullet.removeRagdoll(id++);
            }
            System.out.printf("%-14s from %-6s facing %-6s: down the flight %5.2f m, at rest on the steps %2d, beside the flight %2d, at rest after %.2f s, asleep %2d, fastest part %4.1f m/s, blown up %d, bodies with parts in the steps %d (%d parts, deepest %.2f m)%n", mode == 0 ? "game" : "ragdollStairs",
                  new String[]{"top", "middle", "bottom"}[where], new String[]{"down", "up", "across"}[face], run / n, onSteps, off, rest / n, asleep, peak, bad, bodies, below, deep);
         }
      }
   }
   /** walls: both sides of the flight closed; only: 0 = the game, 1 = ragdollStairs; full: the joints' full range; up: the blow, +1 = it came from upstairs; shot: impulse of a shot from downstairs; every: physics steps a frame. */
   static float every = 2, shot, walls = 1, only = -1, full, up;
}
