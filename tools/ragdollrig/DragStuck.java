import pzopt.*; import zombie.core.physics.Bullet; import java.nio.*; import java.util.*;
/** The player walks on while a solid tile holds the corpse back (the worst case: straight through it): how hard the hands pull, how fast any part gets, when RagdollDrag's rule lets go. */
public class DragStuck {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); float cx = RigWorld.CX * 8 + 24.5F, cy = cx; int tx = (int)cx - 3, ty = (int)cy; int id = 1;
      for (int wide = 0; wide < 3; wide++) {
         float side = wide == 0 ? 0F : wide == 1 ? .35F : .62F; // how far beside the tile's middle the player walks
         int ch = Math.floorDiv(tx, 8), cv = Math.floorDiv(ty, 8); ByteBuffer bb = ByteBuffer.allocateDirect(4096).order(ByteOrder.LITTLE_ENDIAN); bb.put((byte)8).putShort((short)ch).putShort((short)cv).putShort((short)0).putShort((short)0).putShort((short)0);
         for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) { boolean s = ch * 8 + x == tx && cv * 8 + y == ty; bb.put((byte)x).put((byte)y).put((byte)(s ? 2 : 1)); if (s) bb.put((byte)1); bb.put((byte)7); } bb.put((byte)-1).put((byte)-1); Bullet.ToBullet(bb);
         Set<String> names = new TreeSet<>(); for (String[] k : DragGeometry.KINDS) names.addAll(List.of(k).subList(1, 5)); var clips = RigWorld.clips(names.toArray(new String[0]));
         for (int kind = 0; kind < 4; kind++) {
            String[] K = DragGeometry.KINDS[kind]; float turned = (float)Math.toRadians(Float.parseFloat(K[6])), off = Float.parseFloat(K[5]); var walk = clips.get(K[3]); int n = Drag.PART[kind].length; int[] bones = new int[n]; for (int i = 0; i < n; i++) bones[i] = DragGeometry.bone(Drag.BONE[kind][i]);
            var grip = new RagdollGrip(Drag.PART[kind], Drag.HOLD[kind], Tune.PARTS); var mus = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); var st = new RagdollMuscles.State(); float[] b = new float[77], tg = new float[n * 3], out = new float[33]; float lost = 0, fast = 0, err = 0; int go = -1; float px = 0; int me = id++; double jerk = 0;
            for (int s = 0; s < 900 && go < 0; s++) { px = -s * .0085F; float X = cx + px + (float)Math.cos(turned) * off, Y = cy + side; float[] w = DragGeometry.fk(RigWorld.pose(walk, s * .008F % walk.dur()), X, Y, turned); for (int i = 0; i < n; i++) System.arraycopy(w, bones[i] * 7, tg, i * 3, 3);
               if (s == 0) { RigWorld.add(me, X, Y, turned, walk, 0); Bullet.setRagdollBodyDynamics(me, new float[] {11, .05F, .85F, 1E6F, 0, 0, .9F, .1F}); RigWorld.read(me, b); grip.grab(b, tg); mus.posture(b); } else grip.target(tg, .01F);
               RigWorld.read(me, b); grip.step(b, .01F, 1, (q, jx, jy, jz, rx, ry, rz) -> Bullet.applyImpulse(me, q, new float[] {jx, jy, jz, rx, ry, rz})); st.sinceHit = 1.1F; if (mus.step(st, b, .01F, out)) Tune.couple(me, b, out); fast = Math.max(fast, grip.fastest); err = Math.max(err, grip.error); lost = grip.error > .35F ? lost + .01F : 0; if (lost > .2F || grip.fastest > 14) go = s; Bullet.stepSimulation(.01F, 0, 0F); }
            System.out.printf(Locale.ROOT, "%-12s player %.2f m beside the tile's middle: %s, walked %.1f m, most grip error %.0f cm, fastest part %.1f m/s%n", K[0], side, go < 0 ? "pulled past it" : "let go after " + go * 10 + " ms", -px, err * 100, fast); Bullet.removeRagdoll(me); }
      }
   }
}
