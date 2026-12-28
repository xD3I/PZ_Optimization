package pzopt;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.Keyframe;

/**
 * The file format of pzopt.AnimClipCache (version 2, 2026-12-25): bytes from and to the clips of one animation source.
 *
 * Version 1 wrote every keyframe out in full, its bone name included, and read it back value by value through a
 * DataInputStream: 184 MB and 3.3 thread-seconds for the game's 2.9 million keyframes on the desktop. Here a file holds
 * each bone name, each distinct position / scale and each distinct rotation once, and a keyframe is a time and four ints:
 *
 *   int magic, version, header length (big endian, like the header)
 *   header   clip count; per clip: map key, name, duration, keepLastFrame, isRagdoll, keyframe count;
 *            bone name count, bone names; vector count, quaternion count
 *   floats   3 per vector, 4 per quaternion, one time per keyframe (little endian, as all that follows)
 *   ints     4 per keyframe: bone index << 16 | bone name, position, rotation, scale
 *
 * Values are told apart by their raw float bits, so every keyframe reads exactly the floats that were written. The
 * keyframes of a file share the objects of equal values. That is safe because clip keyframes are read-only after load
 * (docs/override-edits.md, ferriteKeyframeShare); ragdoll clips are written to, so their keyframes get objects of their own.
 */
public final class AnimClipFormat {
   private static final int MAGIC = 0x505A4143; // "PZAC"
   public static final int VERSION = 2;

   private AnimClipFormat() {
   }

   public static byte[] write(Map<String, AnimationClip> clips) throws IOException {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream(1024);
      DataOutputStream header = new DataOutputStream(bytes);
      header.writeInt(clips.size());
      int total = 0;
      for (Map.Entry<String, AnimationClip> e : clips.entrySet()) {
         AnimationClip clip = e.getValue();
         header.writeUTF(e.getKey());
         header.writeUTF(clip.name == null ? "" : clip.name);
         header.writeFloat(clip.getDuration());
         header.writeBoolean(clip.keepLastFrame);
         header.writeBoolean(clip.isRagdoll);
         header.writeInt(clip.getKeyframes().length);
         total += clip.getKeyframes().length;
      }
      LinkedHashMap<String, Integer> names = new LinkedHashMap<>();
      Values vectors = new Values(3);
      Values quats = new Values(4);
      float[] times = new float[total];
      int[] keys = new int[total * 4];
      int k = 0;
      for (AnimationClip clip : clips.values()) {
         for (Keyframe kf : clip.getKeyframes()) {
            String boneName = kf.boneName == null ? "" : kf.boneName;
            Integer name = names.get(boneName);
            if (name == null) {
               name = names.size();
               names.put(boneName, name);
            }
            if (kf.bone != (short)kf.bone || name > 0xFFFF) {
               throw new IOException("bone " + kf.bone + ", " + names.size() + " bone names");
            }
            times[k] = kf.time;
            keys[k * 4] = kf.bone << 16 | name;
            keys[k * 4 + 1] = vectors.add(kf.position.x, kf.position.y, kf.position.z, 0.0F);
            keys[k * 4 + 2] = quats.add(kf.rotation.x, kf.rotation.y, kf.rotation.z, kf.rotation.w);
            keys[k * 4 + 3] = vectors.add(kf.scale.x, kf.scale.y, kf.scale.z, 0.0F);
            k++;
         }
      }
      header.writeInt(names.size());
      for (String name : names.keySet()) {
         header.writeUTF(name);
      }
      header.writeInt(vectors.count);
      header.writeInt(quats.count);
      byte[] h = bytes.toByteArray();
      int floats = vectors.count * 3 + quats.count * 4 + total;
      ByteBuffer out = ByteBuffer.allocate(Math.addExact(12 + h.length, Math.multiplyExact(4, Math.addExact(floats, keys.length))));
      out.putInt(MAGIC).putInt(VERSION).putInt(h.length).put(h).order(ByteOrder.LITTLE_ENDIAN);
      out.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().put(vectors.data, 0, vectors.count * 3).put(quats.data, 0, quats.count * 4).put(times);
      out.position(out.position() + floats * 4);
      out.slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(keys);
      return out.array();
   }

   /** The clips of a file, bone names passed through {@code boneName}; null when it is another version's file. A damaged file throws. */
   public static HashMap<String, AnimationClip> read(byte[] file, UnaryOperator<String> boneName) throws IOException {
      ByteBuffer in = ByteBuffer.wrap(file);
      if (in.remaining() < 12 || in.getInt() != MAGIC || in.getInt() != VERSION) {
         return null;
      }
      int headerLength = in.getInt();
      DataInputStream header = new DataInputStream(new ByteArrayInputStream(file, 12, headerLength));
      int n = header.readInt();
      String[] mapKey = new String[n];
      String[] name = new String[n];
      float[] duration = new float[n];
      boolean[] keepLast = new boolean[n];
      boolean[] ragdoll = new boolean[n];
      int[] count = new int[n];
      int total = 0;
      for (int c = 0; c < n; c++) {
         mapKey[c] = header.readUTF();
         name[c] = header.readUTF();
         duration[c] = header.readFloat();
         keepLast[c] = header.readBoolean();
         ragdoll[c] = header.readBoolean();
         count[c] = header.readInt();
         total += count[c];
      }
      String[] bones = new String[header.readInt()];
      for (int i = 0; i < bones.length; i++) {
         bones[i] = boneName.apply(header.readUTF());
      }
      int nv = header.readInt();
      int nq = header.readInt();
      long floats = nv * 3L + nq * 4L + total;
      if (file.length != 12L + headerLength + 4L * (floats + total * 4L)) {
         throw new IOException("length " + file.length + ", " + nv + " vectors, " + nq + " quaternions, " + total + " keyframes");
      }
      // copied into arrays in one go: the first files of a boot are read by the interpreter, where a buffer access per value is slow
      float[] f = new float[(int)floats];
      int[] keys = new int[total * 4];
      ByteBuffer body = in.slice(12 + headerLength, file.length - 12 - headerLength).order(ByteOrder.LITTLE_ENDIAN);
      body.asFloatBuffer().get(f);
      body.position(f.length * 4).slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(keys);
      Vector3f[] vectors = new Vector3f[nv];
      int p = 0;
      for (int i = 0; i < nv; i++, p += 3) {
         vectors[i] = new Vector3f(f[p], f[p + 1], f[p + 2]);
      }
      Quaternion[] quats = new Quaternion[nq];
      for (int i = 0; i < nq; i++, p += 4) {
         quats[i] = new Quaternion(f[p], f[p + 1], f[p + 2], f[p + 3]);
      }
      HashMap<String, AnimationClip> clips = new HashMap<>(n * 2);
      int k = 0;
      for (int c = 0; c < n; c++) {
         ArrayList<Keyframe> frames = new ArrayList<>(count[c]);
         boolean own = ragdoll[c];
         for (int i = 0; i < count[c]; i++, k += 4) {
            Keyframe kf = new Keyframe();
            kf.bone = keys[k] >> 16;
            kf.boneName = bones[keys[k] & 0xFFFF];
            kf.time = f[p++];
            kf.position = own ? new Vector3f(vectors[keys[k + 1]]) : vectors[keys[k + 1]];
            kf.rotation = own ? new Quaternion(quats[keys[k + 2]]) : quats[keys[k + 2]];
            kf.scale = own ? new Vector3f(vectors[keys[k + 3]]) : vectors[keys[k + 3]];
            frames.add(kf);
         }
         clips.put(mapKey[c], new AnimationClip(duration[c], frames, name[c], keepLast[c], ragdoll[c]));
      }
      return clips;
   }

   /** The distinct tuples of {@code width} floats, by raw bits, numbered in the order they came. */
   private static final class Values {
      final int width;
      float[] data = new float[1024];
      int count;
      private int[] table = new int[1024]; // number + 1, 0 = free

      Values(int width) {
         this.width = width;
      }

      int add(float a, float b, float c, float d) {
         int i = find(a, b, c, d);
         if (table[i] != 0) {
            return table[i] - 1;
         }
         int at = count * width;
         if (at + width > data.length) {
            data = Arrays.copyOf(data, data.length * 2);
         }
         data[at] = a;
         data[at + 1] = b;
         data[at + 2] = c;
         if (width == 4) {
            data[at + 3] = d;
         }
         table[i] = ++count;
         if (count * 2 > table.length) {
            table = new int[table.length * 2];
            for (int v = 0; v < count; v++) {
               at = v * width;
               table[find(data[at], data[at + 1], data[at + 2], width == 4 ? data[at + 3] : 0.0F)] = v + 1;
            }
         }
         return count - 1;
      }

      /** The slot of this tuple, or the free one it belongs in. */
      private int find(float a, float b, float c, float d) {
         int h = ((bits(a) * 31 + bits(b)) * 31 + bits(c)) * 31 + bits(d);
         h *= 0x9E3779B9;
         int i = (h ^ h >>> 15) & table.length - 1;
         while (table[i] != 0) {
            int at = (table[i] - 1) * width;
            if (bits(data[at]) == bits(a) && bits(data[at + 1]) == bits(b) && bits(data[at + 2]) == bits(c) && (width == 3 || bits(data[at + 3]) == bits(d))) {
               break;
            }
            i = i + 1 & table.length - 1;
         }
         return i;
      }

      private static int bits(float v) {
         return Float.floatToRawIntBits(v);
      }
   }
}
