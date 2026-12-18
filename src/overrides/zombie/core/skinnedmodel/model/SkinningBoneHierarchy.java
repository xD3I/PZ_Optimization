package zombie.core.skinnedmodel.model;

import java.util.ArrayList;
import java.util.Map.Entry;
import java.util.function.Predicate;
import zombie.debug.DebugType;
import zombie.util.Lambda;
import zombie.util.StringUtils;
import zombie.util.list.PZArrayUtil;

public final class SkinningBoneHierarchy {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.model.SkinningBoneHierarchy"); // pzopt
   }

   private boolean boneHierarchyValid;
   private SkinningBone[] allBones;
   private SkinningBone[] rootBones;

   public boolean isValid() {
      return this.boneHierarchyValid;
   }

   public void buildBoneHierarchy(SkinningData data) {
      this.rootBones = new SkinningBone[0];
      this.allBones = new SkinningBone[data.numBones()];
      PZArrayUtil.arrayPopulate(this.allBones, SkinningBone::new);

      for (Entry<String, Integer> entry : data.boneIndices.entrySet()) {
         int idx = entry.getValue();
         String boneName = entry.getKey();
         SkinningBone bone = this.allBones[idx];
         bone.index = idx;
         bone.name = boneName;
         bone.skeletonBone = StringUtils.tryParseEnum(SkeletonBone.class, boneName, SkeletonBone.None);
         bone.children = new SkinningBone[0];
         if (bone.skeletonBone == SkeletonBone.None) {
            DebugType.Ragdoll.warn("SkeletonBone not resolved for bone: %s, defaulting to SkeletonBone.None", boneName);
         }
      }

      for (int i = 0; i < data.numBones(); i++) {
         SkinningBone bone = this.allBones[i];
         int parentIdx = data.getParentBoneIdx(i);
         if (parentIdx > -1) {
            bone.parent = this.allBones[parentIdx];
            bone.parent.children = PZArrayUtil.add(bone.parent.children, bone);
         } else {
            this.rootBones = PZArrayUtil.add(this.rootBones, bone);
         }
      }

      this.boneHierarchyValid = true;
   }

   public int numRootBones() {
      return this.rootBones.length;
   }

   public SkinningBone getBoneAt(int boneIdx) {
      return this.allBones[boneIdx];
   }

   public SkinningBone getBone(SkeletonBone bone) {
      boolean pzoptOwn = pzopt.LoopAb.on(pzopt.LoopAb.I_J1); // pzopt: loops=J1
      if (pzoptOwn && !pzopt.LoopCheck.ON) return this.pzoptBone(bone); // pzopt: loops=J1
      SkinningBone pzoptFound = this.getBone(Lambda.predicate(bone, (skinningBone, skeletonBone) -> skinningBone.skeletonBone == skeletonBone)); // pzopt: loops=J1, the game's search kept for the check
      if (pzoptOwn) pzopt.LoopCheck.count(pzopt.LoopAb.I_J1, pzoptFound == this.pzoptBone(bone)); // pzopt: devLoopCheck
      return pzoptFound; // pzopt: loops=J1
   }

   public SkinningBone getBone(String name) {
      boolean pzoptOwn = pzopt.LoopAb.on(pzopt.LoopAb.I_J1); // pzopt: loops=J1
      if (pzoptOwn && !pzopt.LoopCheck.ON) return this.pzoptBone(name); // pzopt: loops=J1
      SkinningBone pzoptFound = this.getBone(Lambda.predicate(name, (skinningBone, boneName) -> StringUtils.equalsIgnoreCase(skinningBone.name, boneName))); // pzopt: loops=J1
      if (pzoptOwn) pzopt.LoopCheck.count(pzopt.LoopAb.I_J1, pzoptFound == this.pzoptBone(name)); // pzopt: devLoopCheck
      return pzoptFound; // pzopt: loops=J1
   }

   /**
    * pzopt: loops=J1, the first bone of the given skeleton bone, as PZArrayUtil.find over allBones with the pooled Lambda.predicate:
    * the same walk from the start, without the pool's allocation and release and without the shared helper's megamorphic test
    * (ballistics targets ask for every skeleton bone of every character a frame: 1.7 % of the game thread in the shoot scene).
    */
   private SkinningBone pzoptBone(SkeletonBone bone) { // pzopt: loops=J1
      SkinningBone[] all = this.allBones; // pzopt: loops=J1
      for (int i = 0, n = PZArrayUtil.lengthOf(all); i < n; i++) { // pzopt: loops=J1
         if (all[i].skeletonBone == bone) return all[i]; // pzopt: loops=J1
      } // pzopt: loops=J1
      return null; // pzopt: loops=J1
   } // pzopt: loops=J1

   /** pzopt: loops=J1, the same for a bone name (StringUtils.equalsIgnoreCase as the game's predicate). */
   private SkinningBone pzoptBone(String name) { // pzopt: loops=J1
      SkinningBone[] all = this.allBones; // pzopt: loops=J1
      for (int i = 0, n = PZArrayUtil.lengthOf(all); i < n; i++) { // pzopt: loops=J1
         if (StringUtils.equalsIgnoreCase(all[i].name, name)) return all[i]; // pzopt: loops=J1
      } // pzopt: loops=J1
      return null; // pzopt: loops=J1
   } // pzopt: loops=J1

   public SkinningBone getBone(Predicate<SkinningBone> predicate) {
      return PZArrayUtil.find(this.allBones, predicate);
   }

   public SkinningBone getRootBoneAt(int idx) {
      return this.rootBones[idx];
   }

   public SkinningBoneHierarchy getSubHierarchy(String boneName) {
      SkinningBone foundBone = this.getBone(boneName);
      return getSubHierarchy(foundBone);
   }

   public SkinningBoneHierarchy getSubHierarchy(int boneIdx) {
      SkinningBone foundBone = this.getBoneAt(boneIdx);
      return getSubHierarchy(foundBone);
   }

   public static SkinningBoneHierarchy getSubHierarchy(SkinningBone rootBone) {
      if (rootBone == null) {
         return null;
      } else {
         ArrayList<SkinningBone> allBones = new ArrayList<>();
         populateSubHierarchy(rootBone, allBones);
         SkinningBoneHierarchy subHierarchy = new SkinningBoneHierarchy();
         subHierarchy.allBones = allBones.toArray(new SkinningBone[0]);
         subHierarchy.rootBones = new SkinningBone[]{rootBone.toRoot()};
         subHierarchy.boneHierarchyValid = true;
         return subHierarchy;
      }
   }

   private static void populateSubHierarchy(SkinningBone rootBone, ArrayList<SkinningBone> allBones) {
      allBones.add(rootBone);

      for (SkinningBone childBone : rootBone.children) {
         populateSubHierarchy(childBone, allBones);
      }
   }

   public int numBones() {
      return PZArrayUtil.lengthOf(this.allBones);
   }
}
