package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.core.skinnedmodel.model.VertexBufferObject;

/** realHairMods: a made-up mod's hair (a cap and one tail behind the head, in its author's own axes and scale): the tail is one lock and swings whole, the cap stays; the picture at rest is the same. */
public class HairMeshTest {
   static VertexBufferObject.VertexFormat format() {
      VertexBufferObject.VertexFormat f = new VertexBufferObject.VertexFormat(5);
      f.setElement(0, VertexBufferObject.VertexType.VertexArray, 12);
      f.setElement(1, VertexBufferObject.VertexType.NormalArray, 12);
      f.setElement(2, VertexBufferObject.VertexType.BlendWeightArray, 16);
      f.setElement(3, VertexBufferObject.VertexType.BlendIndexArray, 16);
      f.setElement(4, VertexBufferObject.VertexType.TextureCoordArray, 8);
      f.calculate();
      return f;
   }

   /** Rings of eight, one under the other, closed to a tube: places of the rest pose. */
   static void tube(List<float[]> v, List<Integer> e, float[][] centre, float[] radius) {
      int at = v.size();
      for (int r = 0; r < centre.length; r++) {
         for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            v.add(new float[] {centre[r][0] + radius[r] * (float)Math.cos(a), centre[r][1], centre[r][2] + radius[r] * (float)Math.sin(a)});
         }
      }
      for (int r = 0; r + 1 < centre.length; r++) {
         for (int i = 0; i < 8; i++) {
            int a = at + r * 8 + i, b = at + r * 8 + (i + 1) % 8;
            e.addAll(List.of(a, b, a + 8, b, b + 8, a + 8));
         }
      }
   }

   static org.lwjgl.util.vector.Matrix4f row(Matrix4f m) {
      org.lwjgl.util.vector.Matrix4f o = new org.lwjgl.util.vector.Matrix4f();
      o.m00 = m.m00(); o.m10 = m.m01(); o.m20 = m.m02(); o.m30 = m.m03();
      o.m01 = m.m10(); o.m11 = m.m11(); o.m21 = m.m12(); o.m31 = m.m13();
      o.m02 = m.m20(); o.m12 = m.m21(); o.m22 = m.m22(); o.m32 = m.m23();
      o.m03 = m.m30(); o.m13 = m.m31(); o.m23 = m.m32(); o.m33 = m.m33();
      return o;
   }

   /** The game's palette for this author's model: its space to the rest pose, then the pose. */
   static FloatBuffer pose(Matrix4f author, float yaw) {
      FloatBuffer p = org.lwjgl.BufferUtils.createFloatBuffer(960);
      Matrix4f h = new Matrix4f().translate(0F, 0.8246F, 0.03F).rotateY(yaw).translate(0F, -0.8246F, -0.03F);
      p.limit(HairPhysicsTest.NAMES.length * 16);
      for (int i = 0; i < HairPhysicsTest.NAMES.length; i++) {
         Matrix4f m = (HairPhysicsTest.NAMES[i].startsWith("Bip01_Head") ? new Matrix4f(h) : new Matrix4f()).mul(author);
         for (int a = 0; a < 16; a++) {
            p.put(i * 16 + a, m.get(a % 4, a / 4));
         }
      }
      return p;
   }

   public static void main(String[] args) {
      HashMap<String, Integer> bones = HairPhysicsTest.bones();
      Matrix4f author = new Matrix4f().rotateX((float)Math.PI / 2F).scale(0.01F); // (centimetres, z up)
      List<org.lwjgl.util.vector.Matrix4f> offsets = new ArrayList<>();
      for (String n : HairPhysicsTest.NAMES) {
         Matrix4f b = HairPhysics.BIND.get(n);
         offsets.add(row(b == null ? new Matrix4f() : new Matrix4f(b).mul(author)));
      }
      List<float[]> v = new ArrayList<>();
      List<Integer> e = new ArrayList<>();
      tube(v, e, new float[][] {{0F, 0.975F, 0.02F}, {0F, 0.95F, 0.02F}, {0F, 0.92F, 0.02F}}, new float[] {0.01F, 0.05F, 0.07F});
      int cap = v.size();
      float[][] c = new float[9][];
      float[] r = new float[9];
      for (int i = 0; i < 9; i++) {
         c[i] = new float[] {0F, 0.92F - i * 0.03F, -0.055F - Math.min(3, i) * 0.012F};
         r[i] = i == 8 ? 0.004F : 0.015F;
      }
      tube(v, e, c, r);
      VertexBufferObject.VertexArray in = new VertexBufferObject.VertexArray(format(), v.size());
      Matrix4f back = author.invert(new Matrix4f());
      int head = bones.get("Bip01_Head");
      for (int i = 0; i < v.size(); i++) {
         Vector3f q = back.transformPosition(new Vector3f(v.get(i)));
         in.buffer.putFloat(i * 64, q.x).putFloat(i * 64 + 4, q.y).putFloat(i * 64 + 8, q.z).putFloat(i * 64 + 24, 1F).putFloat(i * 64 + 40, head);
      }
      int[] elements = e.stream().mapToInt(Integer::intValue).toArray();
      Check.check(HairMesh.make("skinned/hair/x_mohawk", in, elements, bones, offsets) == null, "a mohawk is held");
      Check.check(HairMesh.make("skinned/hair/x", in, elements, new HashMap<>(), offsets) == null, "no head bone, no swinging");
      HairMesh.Made m = HairMesh.make("skinned/hair/x_tail", in, elements, bones, offsets);
      Check.check(m != null, "the tail swings");
      HairPhysics.Rig rig = m.rig();
      Check.check(rig.locks == 1, "one tail is one lock: " + rig.locks);
      int n = m.mesh().vertices().numVertices;
      ByteBuffer b = m.mesh().vertices().buffer;
      for (int i = 0; i < n; i++) {
         float w = 0F;
         for (int k = 0; k < 4; k++) {
            w += b.getFloat(i * 64 + 24 + k * 4);
         }
         Check.check(Math.abs(w - 1F) < 1e-3F, "vertex weights " + w);
      }
      HairPhysics.State s = HairPhysicsTest.state(rig);
      Air.blow(0F, 1F);
      FloatBuffer p = pose(author, 0F);
      p.limit(960);
      HairPhysics.step(s, p, -1F, 0F, 0F, 0F, 0F);
      float[] rest = new float[n * 3], at = new float[n * 3];
      HairPhysicsTest.skin(m.mesh(), p, rest);
      for (int i = 0; i < v.size() * 3; i++) {
         Check.check(Math.abs(rest[i] - v.get(i / 3)[i % 3]) < 1e-3F, "as the mod made it at rest, vertex " + i / 3 + ": " + rest[i] + " / " + v.get(i / 3)[i % 3]);
      }
      float tip = 0F, still = 0F, longer = 0F;
      int[] q = m.mesh().elements();
      for (int f = 0; f < 240; f++) {
         float yaw = 0.7F * (float)Math.sin(f / 120F * 9F);
         p = pose(author, yaw);
         p.limit(960);
         HairPhysics.step(s, p, 1F / 120F, 0F, 0F, 0F, 0F);
         HairPhysicsTest.skin(m.mesh(), p, at);
         Matrix4f h = new Matrix4f().translate(0F, 0.8246F, 0.03F).rotateY(yaw).translate(0F, -0.8246F, -0.03F);
         for (int i = 0; i < v.size(); i++) {
            Vector3f o = h.transformPosition(new Vector3f(v.get(i)));
            float d = o.distance(at[i * 3], at[i * 3 + 1], at[i * 3 + 2]);
            still = i < cap ? Math.max(still, d) : still;
            tip = i >= cap ? Math.max(tip, d) : tip;
         }
         for (int i = 0; i < q.length; i++) {
            int x = q[i] * 3, y = q[i % 3 == 2 ? i - 2 : i + 1] * 3;
            longer = Math.max(longer, HairPhysics.dist(at, x, at, y) - HairPhysics.dist(rest, x, rest, y));
         }
      }
      Check.check(still < 1e-3F, "the cap stays on the head: " + still);
      Check.check(tip > 0.02F, "the tail swings: " + tip);
      Check.check(longer < 0.02F, "and stays whole: " + longer);
      System.out.println("HairMeshTest: " + v.size() + " -> " + n + " vertices, tip " + tip + " m, longest stretch " + longer + " m");
   }
}
