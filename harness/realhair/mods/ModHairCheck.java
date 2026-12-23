package pzopt;

import java.io.DataOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.joml.Matrix4f;
import zombie.core.skinnedmodel.model.SkinningData;

/**
 * ModHairCheck <game dir> <list> [film dir]: every hair model of a list (mod TAB file TAB texture) through pzopt.HairMesh, as the game would hand it over, and through ten seconds of made-up movement
 * (HairPhysicsFilm's). A line a style: its locks, how far it is from the game's own mesh at rest, how much the longest swing stretches an edge, whether it comes to rest, how long it took to make.
 */
public final class ModHairCheck {
   static final int BONES = 60;

   static Matrix4f j(org.lwjgl.util.vector.Matrix4f a) {
      return new Matrix4f(a.m00, a.m10, a.m20, a.m30, a.m01, a.m11, a.m21, a.m31, a.m02, a.m12, a.m22, a.m32, a.m03, a.m13, a.m23, a.m33);
   }

   /** The palette the game would make for this model: its own bind matrix, then the bone (the head turned about its joint, the rest raised). */
   static void pose(FloatBuffer p, ModHair h, SkinningData human, float yaw, float pitch, float roll, float y) {
      p.clear();
      p.limit(Math.min(BONES, h.offset.size()) * 16);
      Matrix4f head = new Matrix4f().translate(0F, 0.8246F + y, 0.03F).rotateY(yaw).rotateX(pitch).rotateZ(roll).translate(0F, -0.8246F, -0.03F), id = new Matrix4f().translate(0F, y, 0F);
      for (var e : h.bones.entrySet()) {
         int i = e.getValue();
         if (i >= BONES) {
            continue;
         }
         Integer hb = human.boneIndices.get(e.getKey());
         Matrix4f m = new Matrix4f(e.getKey().startsWith("Bip01_Head") ? head : id);
         if (hb != null && !j(human.boneOffset.get(hb)).equals(new Matrix4f(), 1e-6F)) {
            m.mul(j(human.boneOffset.get(hb)).invert()).mul(j(h.offset.get(i)));
         } else { // (a bone the body model does not hold a vertex with: as if its rest were the model's)
            m.mul(HairPhysics.space(h.bones, h.offset));
         }
         p.put(i * 16, m.m00()).put(i * 16 + 1, m.m10()).put(i * 16 + 2, m.m20()).put(i * 16 + 3, m.m30()).put(i * 16 + 4, m.m01()).put(i * 16 + 5, m.m11()).put(i * 16 + 6, m.m21()).put(i * 16 + 7, m.m31())
            .put(i * 16 + 8, m.m02()).put(i * 16 + 9, m.m12()).put(i * 16 + 10, m.m22()).put(i * 16 + 11, m.m32()).put(i * 16 + 12, 0F).put(i * 16 + 13, 0F).put(i * 16 + 14, 0F).put(i * 16 + 15, 1F);
      }
   }

   static void skin(RealHair.Mesh m, FloatBuffer p, float[] out) {
      ByteBuffer b = m.vertices().buffer;
      int s = HairPhysics.stride(m);
      for (int i = 0; i < m.vertices().numVertices; i++) {
         float x = b.getFloat(i * s), y = b.getFloat(i * s + 4), z = b.getFloat(i * s + 8);
         for (int a = 0; a < 3; a++) {
            float t = 0F;
            for (int k = 0; k < 4; k++) {
               float w = b.getFloat(i * s + 24 + k * 4);
               if (w > 0F) {
                  int q = (int)b.getFloat(i * s + 40 + k * 4) * 16 + a * 4;
                  t += w * (p.get(q) * x + p.get(q + 1) * y + p.get(q + 2) * z + p.get(q + 3));
               }
            }
            out[i * 3 + a] = t;
         }
      }
   }

   /** Seconds t of the movement: yaw, pitch, up, angle, speed, wind. */
   static float[] act(float t) {
      float[] o = new float[6];
      if (t >= 0.5F && t < 3F) {
         o[4] = Math.min(2.6F, (t - 0.5F) * 9F);
         o[2] = 0.014F * (float)Math.sin((t - 0.5F) * 18F);
         o[1] = -0.12F;
         o[0] = 0.05F * (float)Math.sin((t - 0.5F) * 9F);
      } else if (t >= 4.2F && t < 5.6F) {
         o[3] = Math.min(1F, (t - 4.2F) / 0.35F) * (float)Math.PI;
      } else if (t >= 5.6F) {
         o[3] = (float)Math.PI;
         if (t < 7.2F) {
            o[0] = 0.75F * (float)Math.sin((t - 5.6F) * 10F) * Math.min(1F, (7.2F - t) * 4F);
         } else if (t < 8.6F) {
            o[1] = -0.9F * Math.min(1F, (t - 7.2F) * 3F) * Math.min(1F, (8.6F - t) * 4F);
         } else if (t < 10F) {
            o[5] = 5F;
         }
      }
      return o;
   }

   public static void main(String[] a) throws Exception {
      File game = new File(a[0]);
      ModHair.natives(game);
      SkinningData human = ModHair.human(new File(game, "media"));
      List<String> list = Files.readAllLines(Path.of(a[1]));
      for (String l : list) {
         String[] c = l.split("\t");
         String name = new File(c[1]).getName().replaceAll("\\.[^.]*$", "");
         String folder = new File(c[1]).getParentFile().getName().toLowerCase(Locale.ROOT);
         try {
            ModHair h = new ModHair(new File(c[1]), human);
            long t0 = System.nanoTime();
            HairMesh.Made m = HairMesh.make("skinned/" + folder + "/" + name.toLowerCase(Locale.ROOT), h.vertices, h.elements, h.bones, h.offset);
            double ms = (System.nanoTime() - t0) / 1e6;
            if (m == null) {
               System.out.println(c[0] + "\t" + name + "\tstill\t" + h.vertices.numVertices + "\t" + String.format(Locale.ROOT, "%.0f", ms));
               continue;
            }
            HairPhysics.Rig r = m.rig();
            HairPhysics.State q = new HairPhysics.State(r);
            FloatBuffer p = org.lwjgl.BufferUtils.createFloatBuffer(960);
            int n = m.mesh().vertices().numVertices;
            // at rest: the triangles of the copy are the original's, so its first vertices must lie where the original's do
            float[] rest = new float[n * 3], was = new float[h.vertices.numVertices * 3], v = new float[n * 3];
            pose(p, h, human, 0.4F, 0.2F, 0F, 0F);
            skin(new RealHair.Mesh(h.vertices, h.elements), p, was);
            p.limit(960);
            HairPhysics.step(q, p, -1F, 0.7F, 0F, 0F, 0F);
            skin(m.mesh(), p, v);
            float off = 0F, stretch = 0F, most = 0F;
            for (int i = 0; i < was.length; i++) {
               off = Math.max(off, Math.abs(was[i] - v[i]));
            }
            pose(p, h, human, 0F, 0F, 0F, 0F);
            p.limit(960);
            q = new HairPhysics.State(r);
            HairPhysics.step(q, p, -1F, 0F, 0F, 0F, 0F);
            skin(m.mesh(), p, rest);
            ByteBuffer out = a.length > 2 ? ByteBuffer.allocate(300 * (n * 12 + 80)).order(ByteOrder.LITTLE_ENDIAN) : null;
            int frames = 0, bad = 0;
            long edges = 0, torn = 0;
            int[] e = m.mesh().elements();
            for (int f = 0; f < 1680; f++) {
               float t = f / 120F;
               float[] o = act(t);
               Air.blow(o[5], 1F);
               Air.time = t;
               Air.gust[0] = t * 0.4F;
               q.wind[3] = 1F;
               pose(p, h, human, o[0], o[1], 0F, o[2]);
               p.limit(960);
               HairPhysics.step(q, p, f == 0 ? -1F : 1F / 120F, o[3], 0F, 0F, -o[4] / 120F);
               for (int i = 0; i < q.off.length; i++) {
                  most = Math.max(most, Math.abs(q.off[i]));
               }
               if (f % 5 == 0 && t < 10F) {
                  skin(m.mesh(), p, v);
                  for (int i = 0; i < e.length; i++) {
                     int x = e[i] * 3, y = e[i % 3 == 2 ? i - 2 : i + 1] * 3;
                     float d0 = HairPhysics.dist(rest, x, rest, y), d = HairPhysics.dist(v, x, v, y);
                     if (!(d < 1F)) {
                        bad++;
                     }
                     stretch = Math.max(stretch, d - d0); // metres of the model longer
                     edges++;
                     torn += d - d0 > 0.02F && d > 2F * d0 ? 1 : 0;
                  }
                  if (out != null) {
                     out.putFloat(o[3]);
                     for (int i = 0; i < 12; i++) { // the head's movement, for the body (its rest pose is the game's)
                        Matrix4f hm = new Matrix4f().translate(0F, 0.8246F + o[2], 0.03F).rotateY(o[0]).rotateX(o[1]).translate(0F, -0.8246F, -0.03F);
                        out.putFloat(hm.get(i % 4, i / 4));
                     }
                     out.putFloat(o[2]);
                     for (float x : v) {
                        out.putFloat(x);
                     }
                     frames++;
                  }
               }
            }
            float left = 0F;
            for (float o : q.off) {
               left = Math.max(left, Math.abs(o));
            }
            int moved = 0;
            java.util.HashSet<Integer> slots = new java.util.HashSet<>();
            for (int k : r.slot) {
               slots.add(k);
            }
            ByteBuffer b = m.mesh().vertices().buffer;
            for (int i = 0; i < n; i++) {
               moved += slots.contains((int)b.getFloat(i * HairPhysics.stride(m.mesh()) + 40)) ? 1 : 0;
            }
            float len = 0F;
            for (float x : r.length) {
               len = Math.max(len, x);
            }
            System.out.println(String.format(Locale.ROOT, "%s\t%s\tmoves\t%d->%d\t%.0f ms\tlocks=%dx%d\tlen=%.3f\tmoved=%d%%\trest=%.5f\tstretch=%.4f\tmost=%.3f\tleft=%.4f\tbad=%d\ttorn=%.3f", c[0], name, h.vertices.numVertices, n, ms, r.locks, r.joints - 1, len, moved * 100 / n, off, stretch, most, left, bad, torn * 1000.0 / Math.max(1, edges)));
            if (out != null) {
               try (DataOutputStream d = new DataOutputStream(Files.newOutputStream(Path.of(a[2], name + ".film")))) {
                  int s = HairPhysics.stride(m.mesh());
                  ByteBuffer hd = ByteBuffer.allocate(16 + n * 20 + e.length * 4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).putInt(frames).putInt(e.length).putInt(0);
                  Matrix4f sp = HairPhysics.space(h.bones, h.offset);
                  for (int i = 0; i < n; i++) {
                     org.joml.Vector3f nn = sp.transformDirection(new org.joml.Vector3f(b.getFloat(i * s + 12), b.getFloat(i * s + 16), b.getFloat(i * s + 20))).normalize();
                     hd.putFloat(nn.x).putFloat(nn.y).putFloat(nn.z).putFloat(b.getFloat(i * s + 56)).putFloat(b.getFloat(i * s + 60));
                  }
                  for (int x : e) {
                     hd.putInt(x);
                  }
                  d.write(hd.array());
                  d.write(out.array(), 0, out.position());
               }
            }
         } catch (Throwable e) {
            System.out.println(c[0] + "\t" + name + "\tFAILED " + e);
            e.printStackTrace();
         }
      }
   }
}
