package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.Keyframe;

/**
 * mc-ferrite: KeyframeShare hands out one object per bit-identical value (raw bits: -0.0 / 0.0 and NaN payloads stay
 * apart), never changes a value, and the table grows past its first size; shareClips keeps every keyframe's floats.
 * StringShare.lowerTrim returns the stock text and one instance per text.
 */
public class FerriteShareTest {
   public static void main(String[] args) {
      KeyframeShare s = new KeyframeShare();
      Vector3f a = s.vec(1.0F, 2.0F, 3.0F);
      Check.check(a == s.vec(1.0F, 2.0F, 3.0F), "same bits, same instance");
      Check.check(a != s.vec(1.0F, 2.0F, 3.0001F), "different value, different instance");
      Check.check(s.vec(0.0F, 0.0F, 0.0F) != s.vec(-0.0F, 0.0F, 0.0F), "-0.0 kept apart from 0.0");
      float nan1 = Float.intBitsToFloat(0x7fc00001), nan2 = Float.intBitsToFloat(0x7fc00002);
      Check.check(s.vec(nan1, 0, 0) != s.vec(nan2, 0, 0), "NaN payloads kept apart");
      Check.check(Float.floatToRawIntBits(s.vec(nan1, 0, 0).x) == 0x7fc00001, "NaN payload kept");
      Quaternion q = s.quat(0.1F, 0.2F, 0.3F, 0.9F);
      Check.check(q == s.quat(0.1F, 0.2F, 0.3F, 0.9F), "quaternion shared");
      Check.check(s.quat(1.0F, 2.0F, 3.0F, 0.0F) != (Object)s.vec(1.0F, 2.0F, 3.0F), "quaternion and vector never mixed");

      // many values: growth keeps every entry findable and every value exact
      Random r = new Random(7);
      KeyframeShare g = new KeyframeShare();
      ArrayList<float[]> vals = new ArrayList<>();
      ArrayList<Object> got = new ArrayList<>();
      for (int i = 0; i < 20000; i++) {
         float[] v = {r.nextInt(50) * 0.5F, r.nextInt(50) * 0.25F, r.nextInt(3), r.nextFloat()};
         vals.add(v);
         got.add(i % 2 == 0 ? g.vec(v[0], v[1], v[2]) : g.quat(v[0], v[1], v[2], v[3]));
      }
      for (int i = 0; i < vals.size(); i++) {
         float[] v = vals.get(i);
         if (i % 2 == 0) {
            Vector3f x = (Vector3f)got.get(i);
            Check.check(x.x == v[0] && x.y == v[1] && x.z == v[2], "vector value kept at " + i);
            Check.check(x == g.vec(v[0], v[1], v[2]), "vector found after growth at " + i);
         } else {
            Quaternion x = (Quaternion)got.get(i);
            Check.check(x.x == v[0] && x.y == v[1] && x.z == v[2] && x.w == v[3], "quaternion value kept at " + i);
            Check.check(x == g.quat(v[0], v[1], v[2], v[3]), "quaternion found after growth at " + i);
         }
      }

      // shareClips: same floats on every keyframe, fewer distinct objects
      ArrayList<Keyframe> frames = new ArrayList<>();
      for (int t = 0; t < 10; t++) {
         for (int b = 0; b < 3; b++) {
            Keyframe kf = new Keyframe();
            kf.bone = b;
            kf.time = t / 10.0F;
            kf.position = new Vector3f(b, 0.0F, b == 0 ? t : 0.0F);
            kf.rotation = new Quaternion(0.0F, 0.0F, b == 1 ? t * 0.01F : 0.0F, 1.0F);
            kf.scale = new Vector3f(1.0F, 1.0F, 1.0F);
            frames.add(kf);
         }
      }
      float[][] before = new float[frames.size()][];
      for (int i = 0; i < frames.size(); i++) {
         Keyframe k = frames.get(i);
         before[i] = new float[]{k.position.x, k.position.y, k.position.z, k.rotation.x, k.rotation.y, k.rotation.z, k.rotation.w, k.scale.x, k.scale.y, k.scale.z};
      }
      AnimationClip clip = new AnimationClip(1.0F, frames, "test", true);
      HashMap<String, AnimationClip> clips = new HashMap<>();
      clips.put("test", clip);
      KeyframeShare.shareClips(clips);
      java.util.IdentityHashMap<Object, Boolean> distinct = new java.util.IdentityHashMap<>();
      for (int i = 0; i < frames.size(); i++) {
         Keyframe k = frames.get(i);
         float[] now = {k.position.x, k.position.y, k.position.z, k.rotation.x, k.rotation.y, k.rotation.z, k.rotation.w, k.scale.x, k.scale.y, k.scale.z};
         Check.check(java.util.Arrays.equals(now, before[i]), "keyframe " + i + " floats unchanged");
         distinct.put(k.position, true);
         distinct.put(k.rotation, true);
         distinct.put(k.scale, true);
      }
      // positions: bone 0 moves (10), bones 1 and 2 constant (2); rotations: bone 1 turns (10, its t=0 is the identity the others use); scale 1
      Check.check(distinct.size() == 10 + 2 + 10 + 1, "distinct objects after sharing: " + distinct.size());

      // StringShare
      String k1 = new String("IsTurning ");
      String k2 = new String("isturning");
      String l1 = StringShare.lowerTrim(k1);
      String l2 = StringShare.lowerTrim(k2);
      Check.check(l1.equals(k1.toLowerCase().trim()) && l2.equals(k2.toLowerCase().trim()), "stock text");
      Check.check(l1 == l2, "one instance per text");
      Check.check(StringShare.lowerTrim(new String("IsTurning ")) == l1, "repeat input hits the cache");
      System.out.println("FerriteShareTest ok (" + KeyframeShare.summary() + "; " + StringShare.summary() + ")");
   }
}
