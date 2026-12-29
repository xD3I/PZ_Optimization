package pzopt;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.skinnedmodel.advancedanimation.AnimatedModel;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelInstanceRenderData;
import zombie.core.skinnedmodel.model.SkinningData;
import zombie.core.textures.Texture;

/**
 * {@code ragdollLimbs}: a body that has lost a limb, drawn. The limb's bones in the matrix palette of the body and of everything it wears are flattened into a
 * stump ({@link LimbCut.Shape}); for a limb that still flies, the same models are drawn once more with only its bones spread out; the flesh and the bone in the
 * wound are the body's mesh again with a texture of their own. Works on palettes only, so it fits every clothing item, modded ones too, and every pass that draws
 * a character's render data. Runs where the render data is made (game thread or a draw worker); the state it reads changes only between frames.
 */
public final class LimbDraw {
   private LimbDraw() {
   }

   /** A skeleton with the cuts' shapes: one per SkinningData, the body's and each clothing item's. */
   private static final class Rig {
      /** Per bone: bit p = belongs to limb p. */
      final int[] limbs;
      final int[] first = new int[LimbCut.PARTS], stump = new int[LimbCut.PARTS];
      final LimbCut.Shape[] shape = new LimbCut.Shape[LimbCut.PARTS];
      final float[][] bind, unbind; // the modelled place of every bone, and its inverse
      final String[] names;

      Rig(SkinningData s) {
         int n = s.numBones();
         this.limbs = new int[n];
         this.bind = new float[n][];
         this.unbind = new float[n][];
         this.names = new String[n];
         for (Map.Entry<String, Integer> e : s.boneIndices.entrySet()) {
            if (e.getValue() >= 0 && e.getValue() < n) {
               this.names[e.getValue()] = e.getKey();
            }
         }
         for (int b = 0; b < n; b++) {
            Matrix4f o = s.boneOffset.get(b);
            this.bind[b] = o == null ? new float[] {1F, 0F, 0F, 0F, 0F, 1F, 0F, 0F, 0F, 0F, 1F, 0F} : LimbCut.inverse(get(o));
            this.unbind[b] = LimbCut.inverse(this.bind[b]);
         }
         for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
            this.first[p] = index(s, LimbCut.BONE[p]);
            this.stump[p] = index(s, LimbCut.STUMP[p]);
            int next = index(s, LimbCut.NEXT[p]);
            for (int b = 0; b < n && this.first[p] >= 0; b++) {
               for (int a = b, guard = 0; a >= 0 && guard < n; a = s.getParentBoneIdx(a), guard++) {
                  if (a == this.first[p]) {
                     this.limbs[b] |= 1 << p;
                     break;
                  }
               }
            }
            if (this.first[p] < 0 || this.stump[p] < 0 || next < 0 && LimbCut.NEXT[p] != null) {
               continue;
            }
            float[] j = place(this.first[p]), to = next >= 0 ? place(next) : place(this.stump[p]);
            if (next < 0) { // the head: away from the neck
               for (int k = 0; k < 3; k++) {
                  to[k] = 2F * j[k] - to[k];
               }
            }
            float end = 0F;
            for (int b = 0; b < n; b++) {
               if ((this.limbs[b] >> p & 1) != 0) {
                  float[] q = place(b);
                  end = Math.max(end, (float)Math.sqrt((q[0] - j[0]) * (q[0] - j[0]) + (q[1] - j[1]) * (q[1] - j[1]) + (q[2] - j[2]) * (q[2] - j[2])));
               }
            }
            this.shape[p] = new LimbCut.Shape(p, j, to, Math.max(end, 0.15F));
         }
      }

      private float[] place(int bone) {
         return new float[] {this.bind[bone][3], this.bind[bone][7], this.bind[bone][11]};
      }

      private static int index(SkinningData s, String name) {
         Integer i = name == null ? null : s.boneIndices.get(name);
         return i == null ? -1 : i;
      }
   }

   private static final ConcurrentHashMap<SkinningData, Rig> RIGS = new ConcurrentHashMap<>();

   private static Rig rig(SkinningData s) {
      Rig r = RIGS.get(s);
      return r != null ? r : RIGS.computeIfAbsent(s, Rig::new);
   }

   static float[] get(Matrix4f m) {
      return new float[] {m.m00, m.m01, m.m02, m.m03, m.m10, m.m11, m.m12, m.m13, m.m20, m.m21, m.m22, m.m23};
   }

   /** Whether this skeleton has everything a cut of {@code part} needs. */
   static boolean fits(AnimationPlayer player, int part) {
      SkinningData s = player.getSkinningData();
      return s != null && rig(s).shape[part] != null;
   }

   static LimbCut.State state(ModelInstance m) {
      LimbCut.State s = m == null || m.animPlayer == null || !Config.RAGDOLL_LIMBS ? null : (LimbCut.State)m.animPlayer.pzoptCut;
      return s == null || s.mask == 0 && s.lone == 0 ? null : s;
   }

   /** The instance's piece, with what the state says for the plain ones. */
   private static int piece(int piece, LimbCut.State s) {
      return piece == 0 && s.lone != 0 ? LimbCut.LIMB + s.lone : piece;
   }

   /** From where the pose has limb {@code part} to where it is (model space); null = it is where the pose has it. */
   private static float[] away(AnimationPlayer player, SkinningData main, Rig body, LimbCut.State s, int part, int bone) {
      if (s.lone == part) {
         float[] at = s.bones.get(body.names[bone]);
         return at == null ? null : LimbCut.mul(at, LimbCut.inverse(get(player.getModelTransformAt(bone))), new float[12]);
      }
      if (s.shown[part] == null) {
         return null;
      }
      float[] up = get(player.getModelTransformAt(main.getParentBoneIdx(body.first[part])));
      return LimbCut.mul(LimbCut.mul(up, s.shown[part], new float[12]), LimbCut.inverse(up), new float[12]);
   }

   /** Where the bones of a limb that is off are now (model space), by name. */
   static void where(AnimationPlayer player, LimbCut.State s, int part, Map<String, float[]> out) {
      SkinningData main = player.getSkinningData();
      Rig body = main == null ? null : rig(main);
      for (int b = 0; body != null && b < body.limbs.length; b++) {
         if ((body.limbs[b] >> part & 1) != 0 && body.names[b] != null) {
            float[] m = get(player.getModelTransformAt(b)), away = away(player, main, body, s, part, b);
            out.put(body.names[b], away == null ? m : LimbCut.mul(away, m, new float[12]));
         }
      }
   }

   /** DeadBodyAtlas, how big the picture of a limb on its own is: the place of bone {@code i}, null = not one of its own. */
   public static Matrix4f lies(AnimationPlayer player, Map<String, float[]> bones, int i) {
      SkinningData main = player.getSkinningData();
      float[] at = main == null ? null : bones.get(rig(main).names[i]);
      if (at == null) {
         return null;
      }
      Matrix4f m = new Matrix4f();
      m.m03 = at[3];
      m.m13 = at[7];
      m.m23 = at[11];
      return m;
   }

   /** AnimatedModelInstanceRenderData.initMatrixPalette, the palette just stored: the body's, or what its piece is drawn as. */
   public static void palette(AnimatedModel.AnimatedModelInstanceRenderData d) {
      LimbCut.State s = state(d.modelInstance);
      if (s == null || d.matrixPalette == null || !(d.modelInstance.model.tag instanceof SkinningData skin)) {
         return;
      }
      AnimationPlayer player = d.modelInstance.animPlayer;
      SkinningData main = player.getSkinningData();
      if (main == null) {
         return;
      }
      Rig body = rig(main), r = rig(skin);
      FloatBuffer f = d.matrixPalette;
      int n = Math.min(r.limbs.length, f.limit() / 16), piece = piece(d.pzoptPiece, s), kind = piece & ~15, part = piece & 15;
      if (kind == 0) {
         for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
            if (s.off(p) && body.shape[p] != null) {
               float[] up = skin(player, body, body.stump[p]), first = LimbCut.mul(up, body.shape[p].first, new float[12]), below = LimbCut.mul(up, body.shape[p].below, new float[12]);
               for (int b = 0; b < n; b++) {
                  if ((r.limbs[b] >> p & 1) != 0) {
                     put(f, b, b == r.first[p] ? first : below);
                  }
               }
            }
         }
         return;
      }
      LimbCut.Shape shape = body.shape[part];
      if (shape == null) {
         return;
      }
      boolean onBody = kind == LimbCut.CAP_BODY || kind == LimbCut.BONE_BODY;
      float[] joint = skin(player, body, onBody ? body.stump[part] : body.first[part]);
      if (!onBody) {
         float[] away = away(player, main, body, s, part, body.first[part]);
         joint = away == null ? joint : LimbCut.mul(away, joint, new float[12]);
      }
      float[] rest = LimbCut.mul(joint, kind == LimbCut.LIMB ? shape.rest : onBody ? shape.restBody : shape.restLimb, new float[12]);
      float[] flat = null, under = null;
      if (kind != LimbCut.LIMB) {
         float[][] two = kind == LimbCut.CAP_BODY ? shape.capBody : kind == LimbCut.CAP_LIMB ? shape.capLimb : kind == LimbCut.BONE_BODY ? shape.boneBody : shape.boneLimb;
         flat = LimbCut.mul(joint, two[0], new float[12]);
         under = LimbCut.mul(joint, two[1], new float[12]);
      }
      float[] whole = s.lone == part ? null : away(player, main, body, s, part, body.first[part]); // the same for every bone of a limb that flies
      for (int b = 0; b < n; b++) {
         if ((r.limbs[b] >> part & 1) == 0) {
            put(f, b, rest);
         } else if (flat != null) {
            put(f, b, b == r.first[part] ? flat : under);
         } else {
            int own = r == body ? b : index(main, r.names[b]);
            float[] away = own < 0 ? null : s.lone == part ? away(player, main, body, s, part, own) : whole;
            if (away != null) {
               put(f, b, LimbCut.mul(away, get(f, b), new float[12]));
            }
         }
      }
   }

   private static int index(SkinningData s, String name) {
      Integer i = name == null ? null : s.boneIndices.get(name);
      return i == null ? -1 : i;
   }

   /** From the modelled pose to where the body's bone is: the palette's matrix of it. */
   private static float[] skin(AnimationPlayer player, Rig body, int bone) {
      return LimbCut.mul(get(player.getModelTransformAt(bone)), body.unbind[bone], new float[12]);
   }

   private static void put(FloatBuffer f, int bone, float[] m) {
      for (int i = 0; i < 12; i++) {
         f.put(bone * 16 + i, m[i]);
      }
   }

   private static float[] get(FloatBuffer f, int bone) {
      float[] m = new float[12];
      for (int i = 0; i < 12; i++) {
         m[i] = f.get(bone * 16 + i);
      }
      return m;
   }

   /** transformToParent, an item fixed to a bone (a hat, a knife in the back): {@code bone} = that bone's name. It goes with the limb or stays with the body. */
   public static void attach(AnimatedModel.AnimatedModelInstanceRenderData d, AnimatedModel.AnimatedModelInstanceRenderData parent, String bone) {
      LimbCut.State s = state(parent.modelInstance);
      if (s == null || parent.modelInstance.model.isStatic) {
         return;
      }
      AnimationPlayer player = parent.modelInstance.animPlayer;
      SkinningData main = player.getSkinningData();
      if (main == null) {
         return;
      }
      Rig body = rig(main);
      int b = index(main, bone), in = b < 0 ? 0 : body.limbs[b] & s.mask, piece = piece(d.pzoptPiece, s), part = piece & 15;
      if (piece == 0 ? in != 0 : (in >> part & 1) == 0) {
         d.xfrm.scale(0F);
         d.xfrm.m33(1F);
         return;
      }
      if (piece != 0) {
         float[] m = away(player, main, body, s, part, b);
         if (m != null) {
            org.joml.Matrix4f a = new org.joml.Matrix4f(m[0], m[4], m[8], 0F, m[1], m[5], m[9], 0F, m[2], m[6], m[10], 0F, m[3], m[7], m[11], 1F);
            d.xfrm.transpose();
            a.mul(d.xfrm, d.xfrm);
            d.xfrm.transpose();
         }
      }
   }

   /** The pieces to draw beside the body's own models: kind + part. */
   private static int[] pieces(LimbCut.State s) {
      int[] out = new int[LimbCut.PARTS * 5];
      int n = 0;
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if (s.lone == p) {
            out[n++] = LimbCut.CAP_LIMB + p;
            out[n++] = LimbCut.BONE_LIMB + p;
         } else if (s.lone == 0 && s.off(p)) {
            out[n++] = LimbCut.CAP_BODY + p;
            out[n++] = LimbCut.BONE_BODY + p;
            if (s.flies(p)) {
               out[n++] = LimbCut.LIMB + p;
               out[n++] = LimbCut.CAP_LIMB + p;
               out[n++] = LimbCut.BONE_LIMB + p;
            }
         }
      }
      return java.util.Arrays.copyOf(out, n);
   }

   /** Makes one more render data of the same model; the two kinds of owner keep their own pools and counts. */
   public interface Maker {
      AnimatedModel.AnimatedModelInstanceRenderData make(ModelInstance m, AnimatedModel.AnimatedModelInstanceRenderData parent, int piece);
   }

   /** The render data {@code list} of a character, the body first: adds the flying limbs and the wounds. */
   public static void extra(List<? extends AnimatedModel.AnimatedModelInstanceRenderData> list, Maker maker) {
      if (list.isEmpty()) {
         return;
      }
      AnimatedModel.AnimatedModelInstanceRenderData first = list.get(0);
      LimbCut.State s = state(first.modelInstance);
      if (s == null || first.modelInstance.model.isStatic || !(first.modelInstance.model.tag instanceof SkinningData)) {
         return;
      }
      long t0 = System.nanoTime();
      List<AnimatedModel.AnimatedModelInstanceRenderData> own = new ArrayList<>(list);
      boolean bare = first.modelInstance.model.name != null && first.modelInstance.model.name.toLowerCase(java.util.Locale.ROOT).contains("skeleton"); // no flesh on bones
      for (int piece : pieces(s)) {
         int kind = piece & ~15;
         if (kind != LimbCut.LIMB && bare) {
            continue;
         }
         MADE.increment();
         if (kind != LimbCut.LIMB) {
            maker.make(first.modelInstance, null, piece);
            continue;
         }
         AnimatedModel.AnimatedModelInstanceRenderData[] made = new AnimatedModel.AnimatedModelInstanceRenderData[own.size()];
         for (int i = 0; i < made.length; i++) {
            AnimatedModel.AnimatedModelInstanceRenderData d = own.get(i);
            if (i > 0 && !covers(d.modelInstance, piece & 15)) {
               continue;
            }
            AnimatedModel.AnimatedModelInstanceRenderData parent = d.parent;
            for (int k = 0; k < i; k++) {
               parent = own.get(k) == d.parent && made[k] != null ? made[k] : parent;
            }
            made[i] = maker.make(d.modelInstance, parent, piece);
         }
      }
      NS.add(System.nanoTime() - t0);
   }

   private static final ConcurrentHashMap<zombie.scripting.objects.Item, Integer> COVERS = new ConcurrentHashMap<>();
   private static final zombie.characterTextures.BloodBodyPartType[][] ON = new zombie.characterTextures.BloodBodyPartType[LimbCut.PARTS][];

   static {
      var b = zombie.characterTextures.BloodBodyPartType.class;
      String[][] on = {null, {"Head", "Neck", "Torso_Upper", "Torso_Lower", "Back", "UpperArm_L", "ForeArm_L", "Hand_L", "UpperArm_R", "ForeArm_R", "Hand_R"}, {"Head", "Neck"}, {"UpperLeg_L", "LowerLeg_L", "Foot_L", "Groin"}, {"LowerLeg_L", "Foot_L"}, {"UpperLeg_R", "LowerLeg_R", "Foot_R", "Groin"},
            {"LowerLeg_R", "Foot_R"}, {"UpperArm_L", "ForeArm_L", "Hand_L"}, {"ForeArm_L", "Hand_L"}, {"UpperArm_R", "ForeArm_R", "Hand_R"}, {"ForeArm_R", "Hand_R"}};
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         ON[p] = new zombie.characterTextures.BloodBodyPartType[on[p].length];
         for (int i = 0; i < on[p].length; i++) {
            ON[p][i] = Enum.valueOf(b, on[p][i]);
         }
      }
   }

   /**
    * Whether a model can have anything on limb {@code part}: a worn item by the body parts its blood covers (a hat is not drawn again with a leg), hair and beards
    * only with the head or the upper half. Items that say nothing (mods) are drawn with every limb; static ones go by the bone they hang on ({@link #attach}).
    */
   static boolean covers(ModelInstance m, int part) {
      if (m.model == null || m.model.isStatic) {
         return true;
      }
      var v = m.getItemVisual();
      var item = v == null ? null : v.getScriptItem();
      if (item == null) {
         String name = m.model.name == null ? "" : m.model.name.toLowerCase(java.util.Locale.ROOT);
         return part == LimbCut.HEAD || part == LimbCut.WAIST || !(name.contains("hair") || name.contains("beard"));
      }
      Integer bits = COVERS.get(item);
      if (bits == null) {
         var parts = item.getBloodClothingType() == null ? null : zombie.characterTextures.BloodClothingType.getCoveredParts(item.getBloodClothingType());
         int b = parts == null || parts.isEmpty() ? -1 : 0;
         for (int p = LimbCut.FIRST; b != -1 && p < LimbCut.PARTS; p++) {
            for (var t : ON[p]) {
               b |= parts.contains(t) ? 1 << p : 0;
            }
         }
         COVERS.put(item, bits = b);
      }
      return (bits >> part & 1) != 0;
   }

   /** The character's models as drawn in the world (ModelSlotRenderData). */
   public static void slot(ArrayList<ModelInstanceRenderData> list) {
      extra(list, (m, parent, piece) -> {
         ModelInstanceRenderData d = ModelInstanceRenderData.alloc();
         d.initModel(m, parent);
         d.pzoptPiece = piece;
         palette2(d);
         list.add(d);
         return d;
      });
   }

   /** The palette once more, now that the piece is known. */
   public static void palette2(AnimatedModel.AnimatedModelInstanceRenderData d) {
      if (!d.modelInstance.model.isStatic) {
         d.initMatrixPalette();
      }
   }

   private static final java.util.concurrent.atomic.LongAdder NS = new java.util.concurrent.atomic.LongAdder(), MADE = new java.util.concurrent.atomic.LongAdder();

   static String stats() {
      return " pieces=" + MADE.sum() + " pieces_ms=" + NS.sum() / 1000000F;
   }

   private static Texture flesh, bone;

   /** Game thread, at the first cut. */
   static void textures() {
      if (flesh == null) {
         flesh = Texture.getSharedTexture("media/ui/pzopt/limbs/flesh.png");
         bone = Texture.getSharedTexture("media/ui/pzopt/limbs/bone.png");
      }
   }

   /** The texture an instance is drawn with. */
   public static Texture texture(int piece, Texture own) {
      Texture t = piece < LimbCut.CAP_BODY ? null : piece < LimbCut.BONE_BODY ? flesh : bone;
      return t == null || !t.isReady() ? own : t;
   }
}
