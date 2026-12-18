import java.util.*;
import pzopt.*;
import zombie.core.physics.Bullet;

/** ragdollMelee: when the sound of the falling body comes, and how fast the chest was when it did. */
public class Thud {
   public static void main(String[] a) throws Exception {
      RigWorld.open(); RigWorld.joints(RagdollJoints.upload(true)); var m = new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, Tune.PARTS); var set = RigWorld.clips(Tune.CLIPS); int id = 10;
      float[] js = {9.5F, 17, 28, 48, 100}; for (int q0 = 0; q0 < js.length; q0++) { var at = new ArrayList<Float>(); int none = 0, first = 0;
         for (int k = 0; k < 24; k++) { var r = new Random(k * 31 + 5); var c = set.get(Tune.CLIPS[k % 3]); id++; RigWorld.add(id, RigWorld.X, RigWorld.Y, r.nextFloat() * 6.28F, c, r.nextFloat() * .8F * c.dur());
            float[] b = new float[77], o = new float[33], d = new float[3]; var st = new RagdollMuscles.State(); double h = r.nextFloat() * 6.28; int way = q0 == 0 || q0 == 4 ? 0 : 1, part = way == 0 ? 1 : 2; RagdollBlow.direction(way, (float)Math.cos(h), (float)Math.sin(h), d); float t = -1;
            for (int i = 0; i < 300 && t < 0; i++) { if (i % 2 == 0) { RigWorld.read(id, b); Arrays.fill(o, 0); if (RagdollBlow.down(b)) t = i * .01F;
                  if (i == 0) { RagdollBlow.strike(b, part, d[0], d[1], d[2], js[q0], false, o); RagdollBlow.knees(b, js[q0], o); for (int q = 0; q < 11; q++) Bullet.applyImpulse(id, q, new float[]{o[q*3], o[q*3+1], o[q*3+2], 0, 0, 0}); m.step(st, b, .02F, o); m.kick(b, part, d[0], d[1], d[2], RagdollBlow.limbSpeed(js[q0]), new float[]{r.nextFloat(), r.nextFloat(), r.nextFloat(), r.nextFloat()}, o); Tune.couple(id, b, o); } else if (m.step(st, b, .02F, o)) Tune.couple(id, b, o); }
               Bullet.stepSimulation(.01F, 0, 0F); }
            Bullet.removeRagdoll(id); if (t < 0) none++; else at.add(t); }
         Collections.sort(at); System.out.printf("%.1f N s: thud %.2f .. %.2f .. %.2f s, none in %d of 24%n", js[q0], at.get(0), at.get(at.size()/2), at.get(at.size()-1), none); }
   }
}
