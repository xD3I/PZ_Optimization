package pzopt;

import jassimp.AiPostProcessSteps;
import jassimp.AiScene;
import jassimp.Jassimp;
import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.skinnedmodel.model.jassimp.ImportedSkeleton;
import zombie.core.skinnedmodel.model.jassimp.JAssImpImporter;
import zombie.core.skinnedmodel.model.jassimp.ProcessedAiScene;
import zombie.core.skinnedmodel.model.jassimp.ProcessedAiSceneParams;

/** A hair model file as the game's own importer gives it (FileTask_LoadMesh.loadX / loadFBX / loadGLTF), outside the game. */
final class ModHair {
   final VertexBufferObject.VertexArray vertices;
   final int[] elements;
   final HashMap<String, Integer> bones;
   final List<Matrix4f> offset;
   final SkinningData skin;

   private static Object get(Object o, String name) throws Exception {
      Field f = o.getClass().getDeclaredField(name);
      f.setAccessible(true);
      return f.get(o);
   }

   @SuppressWarnings("unchecked")
   ModHair(File file, SkinningData to) throws Exception {
      EnumSet<AiPostProcessSteps> steps = EnumSet.of(AiPostProcessSteps.FIND_INSTANCES, AiPostProcessSteps.MAKE_LEFT_HANDED, AiPostProcessSteps.LIMIT_BONE_WEIGHTS, AiPostProcessSteps.TRIANGULATE,
         AiPostProcessSteps.OPTIMIZE_MESHES, AiPostProcessSteps.REMOVE_REDUNDANT_MATERIALS, AiPostProcessSteps.JOIN_IDENTICAL_VERTICES);
      AiScene scene = Jassimp.importFile(file.getPath(), steps);
      ProcessedAiSceneParams p = ProcessedAiSceneParams.create();
      p.scene = scene;
      p.mode = JAssImpImporter.LoadMode.Normal;
      p.skinnedTo = to;
      ProcessedAiScene s = ProcessedAiScene.process(p);
      Object mesh = get(s, "skinnedMesh");
      if (mesh == null) {
         throw new IllegalStateException("no bones");
      }
      this.vertices = (VertexBufferObject.VertexArray)get(mesh, "vertices");
      this.elements = (int[])get(mesh, "elements");
      ImportedSkeleton k = (ImportedSkeleton)get(s, "skeleton");
      this.bones = (HashMap<String, Integer>)get(k, "boneIndices");
      this.offset = (List<Matrix4f>)get(k, "skinOffsetMatrices");
      this.skin = new SkinningData(new HashMap<>(), (List<Matrix4f>)get(k, "bindPose"), (List<Matrix4f>)get(k, "invBindPose"), this.offset, (ArrayList<Integer>)get(k, "skeletonHierarchy"), this.bones);
   }

   static SkinningData human(File media) throws Exception {
      return new ModHair(new File(media, "models_X/Skinned/MaleBody.x"), null).skin;
   }

   static void natives(File game) {
      Jassimp.setLibraryLoader(new jassimp.JassimpLibraryLoader() {
         @Override
         public void loadLibrary() {
            System.load(new File(game, "natives/libjassimp64.so").getPath());
         }
      });
   }
}
