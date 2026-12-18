import java.util.*;
import zombie.core.physics.Bullet;
/** The authored drag clips: where the player's hands are and which part of the corpse they hold, the bodies the library builds from that pose, and the spaces of both. */
public class DragGeometry {
   /** type, player walk / idle clip, corpse walk / idle clip, forward offset, yaw (deg) */
   static final String[][] KINDS = {
         {"head-onback", "Bob_WalkBwdDrag_Person", "Bob_IdleDrag_Person", "Bob_WalkBwdDragged", "Bob_IdleDragged", "0.3", "0"},
         {"head-onfront", "Bob_WalkBwdDrag_Person", "Bob_IdleDrag_Person", "Bob_WalkBwdDragged_FromFront", "Bob_IdleDragged_FromFront", "-0.3", "180"},
         {"legs-onback", "Bob_WalkBwdDrag_PersonLegs", "Bob_IdleDrag_PersonLegs", "Bob_IdleDragged_OnBackLegs", "Bob_WalkBwdDragged_OnBackLegs", "-0.3", "180"},
         {"legs-onfront", "Bob_WalkBwdDrag_PersonLegs", "Bob_IdleDrag_PersonLegs", "Bob_WalkBwdDragged_OnFrontLegs", "Bob_IdleDragged_OnFrontLegs", "0.7", "0"}};

   /** Bone positions and rotations in the library's world (metres, y up) of a clip pose for a character at (x, y) facing yaw: 7 floats a bone. */
   static float[] fk(float[] pose, float x, float y, float yaw) {
      float[] out = new float[RigWorld.N * 7];
      float[] root = RigWorld.qmul(RigWorld.axis(0, 1, 0, -yaw), new float[] {.70710678F, 0, .70710678F, 0}); // the model's axes (x left, y up, z back) into the world's
      for (int b = 0; b < RigWorld.N; b++) {
         int p = RigWorld.PARENT[b];
         float[] pr = p < 0 ? root : new float[] {out[p*7+3], out[p*7+4], out[p*7+5], out[p*7+6]};
         float[] v = Frames.rot(pr, pose[b*7], pose[b*7+1], pose[b*7+2]);
         for (int i = 0; i < 3; i++) out[b*7+i] = v[i] + (p < 0 ? new float[] {x, .01F, y}[i] : out[p*7+i]);
         float[] q = RigWorld.qmul(pr, new float[] {pose[b*7+3], pose[b*7+4], pose[b*7+5], pose[b*7+6]});
         System.arraycopy(q, 0, out, b*7+3, 4);
      }
      return out;
   }
   static int bone(String n) { return Arrays.asList(RigWorld.BONES).indexOf(n); }
   static String v(float[] a, int o) { return String.format("%6.2f %5.2f %6.2f", a[o] - 324.5F, a[o+1], a[o+2] - 324.5F); }
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      Set<String> names = new TreeSet<>(); for (String[] k : KINDS) names.addAll(List.of(k).subList(1, 5));
      var clips = RigWorld.clips(names.toArray(new String[0])); for (String n : names) System.out.println(n + " " + (clips.get(n) == null ? "MISSING" : clips.get(n).dur()));
      int id = 1;
      for (String[] k : KINDS) {
         for (int w = 1; w <= 2; w++) {
            var pc = clips.get(k[w]); var cc = clips.get(k[w + 2]); if (pc == null || cc == null) continue;
            for (float f = 0; f < 1; f += .34F) {
               float yaw = (float)Math.toRadians(Float.parseFloat(k[6])), fwd = Float.parseFloat(k[5]) * (float)Math.cos(yaw); // the offset is along the corpse's own facing
               float[] pl = fk(RigWorld.pose(pc, f * pc.dur()), 324.5F, 324.5F, 0), cp = fk(RigWorld.pose(cc, f * cc.dur()), 324.5F + fwd, 324.5F, yaw);
               System.out.println(k[0] + " " + (w == 1 ? "walk" : "idle") + " " + f + "  player head " + v(pl, bone("Bip01_Head") * 7) + "  bip " + v(pl, 7));
               for (String s : new String[] {"L", "R"}) {
                  int h = bone("Bip01_" + s + "_Hand") * 7; List<String> near = new ArrayList<>(); Map<Double,String> m = new TreeMap<>();
                  for (int b = 0; b < 28; b++) m.put(Math.sqrt(Math.pow(cp[b*7]-pl[h],2)+Math.pow(cp[b*7+1]-pl[h+1],2)+Math.pow(cp[b*7+2]-pl[h+2],2)) + b*1e-7, RigWorld.BONES[b]);
                  int c = 0; for (var e : m.entrySet()) { if (c++ < 4) near.add(String.format("%s %.2f", e.getValue().replace("Bip01_",""), e.getKey())); }
                  System.out.println("   " + s + " hand " + v(pl, h) + "  nearest " + near);
               }
               System.out.print("   corpse"); for (String n : new String[] {"Bip01", "Bip01_Pelvis", "Bip01_Head", "Bip01_L_UpperArm", "Bip01_L_Hand", "Bip01_R_Hand", "Bip01_L_Foot", "Bip01_R_Foot"}) System.out.print("  " + n.replace("Bip01_","") + " " + v(cp, bone(n)*7)); System.out.println();
               float[] b = new float[77]; RigWorld.add(id, 324.5F + fwd, 324.5F, yaw, cc, f * cc.dur()); RigWorld.read(id, b);
               System.out.print("   bodies"); for (int p = 0; p < 11; p++) System.out.print("  " + RigWorld.PART[p] + " " + v(b, p*7)); System.out.println(); Bullet.removeRagdoll(id++);
            }
         }
      }
   }
}
