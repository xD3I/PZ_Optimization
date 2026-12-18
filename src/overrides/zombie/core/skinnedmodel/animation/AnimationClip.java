package zombie.core.skinnedmodel.animation;

import java.util.ArrayList;
import java.util.List;
import zombie.iso.Vector2;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public final class AnimationClip {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.animation.AnimationClip");
   }

   public final String name;
   public final boolean isRagdoll;
   public final boolean keepLastFrame;
   private final float duration;
   private final AnimationClip.KeyframeByBoneIndexElement[] keyFramesByBoneIndex;
   private final List<Keyframe> rootMotionKeyframes = new ArrayList<>();
   private final Keyframe[] keyframeArray;
   private boolean isRagdollSimulationActive;

   public AnimationClip(float duration, List<Keyframe> keyframes, String name, boolean bKeepLastFrame) {
      this(duration, keyframes, name, bKeepLastFrame, false);
   }

   public AnimationClip(float duration, List<Keyframe> keyframes, String name, boolean bKeepLastFrame, boolean isRagdoll) {
      this.name = name;
      this.isRagdoll = isRagdoll;
      this.duration = duration;
      this.keepLastFrame = bKeepLastFrame;
      this.keyframeArray = keyframes.toArray(new Keyframe[0]);
      this.keyFramesByBoneIndex = new AnimationClip.KeyframeByBoneIndexElement[60];
      this.recalculateKeyframesByBoneIndex();
   }

   public Keyframe getKeyframe(int keyframeIndex) {
      return this.keyframeArray[keyframeIndex];
   }

   public Keyframe[] getBoneFramesAt(int idx) {
      return this.keyFramesByBoneIndex[idx].keyframes;
   }

   public int getRootMotionFrameCount() {
      return this.rootMotionKeyframes.size();
   }

   public Keyframe getRootMotionFrameAt(int idx) {
      return this.rootMotionKeyframes.get(idx);
   }

   public Keyframe[] getKeyframes() {
      return this.keyframeArray;
   }

   public float getDuration() {
      return this.duration;
   }

   private AnimationClip.KeyframeByBoneIndexElement getKeyframesForBone(int boneIdx) {
      return this.keyFramesByBoneIndex[boneIdx];
   }

   private AnimationClip.KeyframeByBoneIndexElement getKeyframesForBone(String boneName) {
      ArrayList<Keyframe> bkf = new ArrayList<>();

      for (Keyframe keyframe : this.keyframeArray) {
         if (StringUtils.equalsIgnoreCase(keyframe.boneName, boneName)) {
            bkf.add(keyframe);
         }
      }

      if (!this.keepLastFrame && bkf.size() > 1) {
         bkf.removeLast();
      }

      return new AnimationClip.KeyframeByBoneIndexElement(bkf);
   }

   public Keyframe[] getKeyframesForBone(int boneIdx, Keyframe[] keyframesForBone) {
      AnimationClip.KeyframeByBoneIndexElement allFrames = this.getKeyframesForBone(boneIdx);
      int numKeyframes = allFrames.keyframes.length;
      if (PZArrayUtil.lengthOf(keyframesForBone) < numKeyframes) {
         keyframesForBone = (Keyframe[])PZArrayUtil.newInstance(Keyframe.class, keyframesForBone, numKeyframes, false, Keyframe::new);
      }

      PZArrayUtil.arrayCopy(keyframesForBone, allFrames.keyframes);
      return keyframesForBone;
   }

   public boolean isRagdollSimulationActive() {
      return this.isRagdollSimulationActive;
   }

   public void setRagdollSimulationActive(boolean val) {
      this.isRagdollSimulationActive = val;
   }

   public Vector2 getTotalTranslation(String boneName, BoneAxis deferredBoneAxis, Vector2 outTranslation) {
      AnimationClip.KeyframeByBoneIndexElement boneFrames = this.getKeyframesForBone(boneName);
      Keyframe[] keyframeArray = boneFrames.keyframes;
      float x = keyframeArray[keyframeArray.length - 1].position.x - keyframeArray[0].position.x;
      float y;
      if (deferredBoneAxis == BoneAxis.Y) {
         y = -keyframeArray[keyframeArray.length - 1].position.z + keyframeArray[0].position.z;
      } else {
         y = keyframeArray[keyframeArray.length - 1].position.y - keyframeArray[0].position.y;
      }

      outTranslation.set(x, y);
      return outTranslation;
   }

   public float getTranslationLength(String boneName, BoneAxis deferredBoneAxis) {
      AnimationClip.KeyframeByBoneIndexElement boneFrames = this.getKeyframesForBone(boneName);
      Keyframe[] keyframeArray = boneFrames.keyframes;
      float x = keyframeArray[keyframeArray.length - 1].position.x - keyframeArray[0].position.x;
      float y;
      if (deferredBoneAxis == BoneAxis.Y) {
         y = -keyframeArray[keyframeArray.length - 1].position.z + keyframeArray[0].position.z;
      } else {
         y = keyframeArray[keyframeArray.length - 1].position.y - keyframeArray[0].position.y;
      }

      return (float)Math.sqrt(x * x + y * y);
   }

   public void recalculateKeyframesByBoneIndex() {
      long pzoptT = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_KEYFRAMES) : 0L; // pzopt: devDsCost
      if (pzopt.Ds.keyframesOn()) { // pzopt: dsKeyframes, one pass over the keyframes instead of one per bone
         this.pzoptByBone(); // pzopt
      } else { // pzopt
         this.pzoptByBoneStock(); // pzopt
      } // pzopt
      if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_KEYFRAMES, pzoptT); // pzopt
      if (pzopt.Ds.CHECK) { // pzopt
         AnimationClip.KeyframeByBoneIndexElement[] ours = this.keyFramesByBoneIndex.clone(); // pzopt
         this.pzoptByBoneStock(); // pzopt
         for (int i = 0; i < 60; i++) pzopt.Ds.check(pzopt.Ds.F_KEYFRAMES, java.util.Arrays.equals(this.keyFramesByBoneIndex[i].keyframes, ours[i].keyframes), "keyframes of a bone", i, ours[i].keyframes.length); // pzopt
      } // pzopt
   }

   private void pzoptByBone() { // pzopt
      int[] count = new int[60]; // pzopt
      for (Keyframe keyframe : this.keyframeArray) { // pzopt
         if (keyframe.bone >= 0 && keyframe.bone < 60) count[keyframe.bone]++; // pzopt
      } // pzopt
      Keyframe[][] frames = new Keyframe[60][]; // pzopt
      for (int i = 0; i < 60; i++) { // pzopt
         if (!this.keepLastFrame && count[i] > 1) count[i]--; // pzopt: the bone's last one is left out
         frames[i] = new Keyframe[count[i]]; // pzopt
         count[i] = 0; // pzopt
      } // pzopt
      for (Keyframe keyframe : this.keyframeArray) { // pzopt
         int bone = keyframe.bone; // pzopt
         if (bone >= 0 && bone < 60 && count[bone] < frames[bone].length) frames[bone][count[bone]++] = keyframe; // pzopt
      } // pzopt
      for (int i = 0; i < 60; i++) { // pzopt
         this.keyFramesByBoneIndex[i] = new AnimationClip.KeyframeByBoneIndexElement(frames[i]); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptByBoneStock() { // pzopt: the stock body
      ArrayList<Keyframe> bkf = new ArrayList<>();

      for (int boneIdx = 0; boneIdx < 60; boneIdx++) {
         bkf.clear();

         for (Keyframe keyframe : this.keyframeArray) {
            if (keyframe.bone == boneIdx) {
               bkf.add(keyframe);
            }
         }

         if (!this.keepLastFrame && bkf.size() > 1) {
            bkf.removeLast();
         }

         this.keyFramesByBoneIndex[boneIdx] = new AnimationClip.KeyframeByBoneIndexElement(bkf);
      }
   }

   private static class KeyframeByBoneIndexElement {
      final Keyframe[] keyframes;

      KeyframeByBoneIndexElement(Keyframe[] keyframes) { // pzopt: dsKeyframes
         this.keyframes = keyframes; // pzopt
      } // pzopt

      KeyframeByBoneIndexElement(List<Keyframe> keyframes) {
         this.keyframes = keyframes.toArray(new Keyframe[0]);
      }
   }
}
