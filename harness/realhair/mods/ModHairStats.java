package pzopt;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.skinnedmodel.model.SkinningData;

/** ModHairStats <game dir> <list of files>: one line a model */
public final class ModHairStats {
   static String m(Matrix4f a) { return String.format(Locale.ROOT, "[%.3f %.3f %.3f %.3f | %.3f %.3f %.3f %.3f | %.3f %.3f %.3f %.3f]", a.m00, a.m10, a.m20, a.m30, a.m01, a.m11, a.m21, a.m31, a.m02, a.m12, a.m22, a.m32); }
   /** The importer's matrices are for row vectors: as a column-vector matrix. */
   static org.joml.Matrix4f j(Matrix4f a) { return new org.joml.Matrix4f(a.m00, a.m10, a.m20, a.m30, a.m01, a.m11, a.m21, a.m31, a.m02, a.m12, a.m22, a.m32, a.m03, a.m13, a.m23, a.m33); }
   public static void main(String[] a) throws Exception {
      File game = new File(a[0]);
      ModHair.natives(game);
      SkinningData human = ModHair.human(new File(game, "media"));
      System.out.println("human bones " + human.boneIndices.size());
      for (String b : new String[] {"Bip01_Head", "Bip01_Neck", "Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_Spine1"}) System.out.println(b + " " + human.boneIndices.get(b) + " " + java.util.Arrays.toString(j(human.boneOffset.get(human.boneIndices.get(b))).get(new float[16])));
      org.joml.Matrix4f hv = j(human.boneOffset.get(human.boneIndices.get("Bip01_Head"))).invert();
      for (String f : Files.readAllLines(Path.of(a[1]))) {
         String[] q = f.split("\t");
         try {
            ModHair h = new ModHair(new File(q[1]), human);
            ByteBuffer v = h.vertices.buffer; int n = h.vertices.numVertices, s = v.capacity() / n;
            int hi = h.bones.get("Bip01_Head");
            org.joml.Matrix4f t0 = new org.joml.Matrix4f(hv).mul(j(h.offset.get(hi))); Matrix4f t = new Matrix4f(); t.m00 = t0.m00(); t.m01 = t0.m01(); t.m02 = t0.m02(); t.m10 = t0.m10(); t.m11 = t0.m11(); t.m12 = t0.m12(); t.m20 = t0.m20(); t.m21 = t0.m21(); t.m22 = t0.m22(); t.m30 = t0.m30(); t.m31 = t0.m31(); t.m32 = t0.m32();
            float[] lo = {9, 9, 9}, up = {-9, -9, -9}; TreeMap<Integer, Integer> used = new TreeMap<>();
            for (int i = 0; i < n; i++) {
               float x = v.getFloat(i * s), y = v.getFloat(i * s + 4), z = v.getFloat(i * s + 8);
               float[] p = {t.m00 * x + t.m10 * y + t.m20 * z + t.m30, t.m01 * x + t.m11 * y + t.m21 * z + t.m31, t.m02 * x + t.m12 * y + t.m22 * z + t.m32};
               for (int k = 0; k < 3; k++) { lo[k] = Math.min(lo[k], p[k]); up[k] = Math.max(up[k], p[k]); }
               for (int k = 0; k < 4; k++) if (v.getFloat(i * s + 24 + k * 4) > 0) used.merge((int)v.getFloat(i * s + 40 + k * 4), 1, Integer::sum);
            }
            StringBuilder ub = new StringBuilder(); for (var e : h.bones.entrySet()) if (used.containsKey(e.getValue())) ub.append(e.getKey().replace("Bip01_", "")).append(':').append(used.get(e.getValue())).append(' ');
            int id = 0; for (String b : new String[] {"Bip01_Neck", "Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_Spine1"}) { Matrix4f o = h.offset.get(h.bones.get(b)); if (o.m00 == 1 && o.m11 == 1 && o.m22 == 1 && o.m30 == 0) id++; }
            System.out.println(String.format(Locale.ROOT, "%s\t%s\tv=%d\tt=%d\tstride=%d\tbones=%d\tscale=%.4f\tlo=%.3f,%.3f,%.3f\tup=%.3f,%.3f,%.3f\tmissing=%d\t%s\t%s", q[0], new File(q[1]).getName(), n, h.elements.length / 3, s, h.bones.size(),
               Math.sqrt(t.m00 * t.m00 + t.m01 * t.m01 + t.m02 * t.m02), lo[0], lo[1], lo[2], up[0], up[1], up[2], id, ub, m(t)));
         } catch (Throwable e) { System.out.println(q[0] + "\t" + q[1] + "\tFAILED " + e); }
      }
   }
}
