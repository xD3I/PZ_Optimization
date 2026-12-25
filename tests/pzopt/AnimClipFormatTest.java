package pzopt;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Random;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.Keyframe;

/** animClipCache: every float bit of the clips survives the file, equal values share an object outside ragdoll clips, a damaged file is refused. */
public class AnimClipFormatTest {
   private static final float[] ODD = {0.0F, -0.0F, 1.0F, Float.NaN, Float.intBitsToFloat(0x7FC00001), Float.MIN_VALUE, Float.NEGATIVE_INFINITY};

   public static void main(String[] args) throws Exception {
      Random r = new Random(7);
      HashMap<String, AnimationClip> clips = new HashMap<>();
      clips.put("empty", new AnimationClip(0.0F, new ArrayList<>(), "Empty", false, false));
      clips.put("Walk", clip(r, "Walk ü", 5000, true, false));
      clips.put("walk2", clip(r, "", 700, false, false));
      clips.put("rag", clip(r, "Rag", 300, false, true));
      byte[] file = AnimClipFormat.write(clips);
      HashMap<String, AnimationClip> back = AnimClipFormat.read(file, String::intern);
      Check.check(back.keySet().equals(clips.keySet()), "map keys");
      for (String key : clips.keySet()) {
         AnimationClip a = clips.get(key);
         AnimationClip b = back.get(key);
         Check.check(a.name.equals(b.name) && bits(a.getDuration()) == bits(b.getDuration()) && a.keepLastFrame == b.keepLastFrame && a.isRagdoll == b.isRagdoll, key);
         Check.check(same(a.getKeyframes(), b.getKeyframes()), key + ": keyframes");
         for (int bone = 0; bone < 60; bone++) {
            Check.check(same(a.getBoneFramesAt(bone), b.getBoneFramesAt(bone)), key + ": keyframes of bone " + bone);
         }
      }
      Keyframe[] walk = back.get("Walk").getKeyframes();
      Check.check(walk[0].scale == walk[1].scale && walk[0].boneName == walk[60].boneName, "equal values share an object");
      Keyframe[] rag = back.get("rag").getKeyframes();
      for (int i = 1; i < rag.length; i++) {
         Check.check(rag[i].scale != rag[i - 1].scale && rag[i].scale != rag[i].position, "a ragdoll keyframe owns its objects");
      }
      Check.check(AnimClipFormat.read(new byte[0], String::intern) == null, "empty file");
      byte[] other = file.clone();
      other[7]++;
      Check.check(AnimClipFormat.read(other, String::intern) == null, "another version");
      for (int cut : new int[] {13, 40, file.length / 2, file.length - 1}) {
         try {
            AnimClipFormat.read(Arrays.copyOf(file, cut), String::intern);
            throw new AssertionError("FAILED: a file cut at " + cut + " was read");
         } catch (IOException | RuntimeException expected) {
         }
      }
      ArrayList<Keyframe> far = new ArrayList<>();
      far.add(frame(1, 1, 1, 1, 1, 1, 1, 1));
      far.get(0).bone = 40000;
      try {
         AnimClipFormat.write(new HashMap<>(java.util.Map.of("far", new AnimationClip(1.0F, far, "far", true, false))));
         throw new AssertionError("FAILED: a bone index past 16 bits was written");
      } catch (IOException expected) {
      }
      System.out.println("AnimClipFormatTest ok");
   }

   private static AnimationClip clip(Random r, String name, int n, boolean keepLast, boolean ragdoll) {
      ArrayList<Keyframe> frames = new ArrayList<>();
      for (int i = 0; i < n; i++) {
         Keyframe k = i % 9 == 0 ? frame(ODD[r.nextInt(7)], ODD[r.nextInt(7)], ODD[r.nextInt(7)], ODD[r.nextInt(7)], ODD[r.nextInt(7)], ODD[r.nextInt(7)], ODD[r.nextInt(7)], i)
            : frame(r.nextFloat(), r.nextInt(3), -1.0F, r.nextFloat(), r.nextInt(2), 0.0F, 1.0F, i * 0.033F);
         k.bone = i % 60 - (i % 7 == 0 ? 1 : 0); // -1 = no bone of the mesh
         k.boneName = "Bip01_" + i % 60;
         frames.add(k);
      }
      return new AnimationClip(n * 0.033F, frames, name, keepLast, ragdoll);
   }

   private static Keyframe frame(float x, float y, float z, float qx, float qy, float qz, float qw, float time) {
      Keyframe k = new Keyframe(new Vector3f(x, y, z), new Quaternion(qx, qy, qz, qw), new Vector3f(1.0F, 1.0F, 1.0F));
      k.time = time;
      k.boneName = "b";
      return k;
   }

   private static boolean same(Keyframe[] a, Keyframe[] b) {
      if (a.length != b.length) {
         return false;
      }
      for (int i = 0; i < a.length; i++) {
         if (a[i].bone != b[i].bone || !a[i].boneName.equals(b[i].boneName) || !Arrays.equals(values(a[i]), values(b[i]))) {
            return false;
         }
      }
      return true;
   }

   private static int[] values(Keyframe k) {
      return new int[] {bits(k.time), bits(k.position.x), bits(k.position.y), bits(k.position.z), bits(k.rotation.x), bits(k.rotation.y), bits(k.rotation.z),
         bits(k.rotation.w), bits(k.scale.x), bits(k.scale.y), bits(k.scale.z)};
   }

   private static int bits(float f) {
      return Float.floatToRawIntBits(f);
   }
}
