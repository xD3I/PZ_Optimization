package pzopt;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import zombie.core.skinnedmodel.model.VertexBufferObject.VertexArray;

/**
 * realHairMods: the hair of other mods (and every hair of the game's that has no strips) moves as pzopt.HairPhysics moves the strips. Its model, its picture and its look stay the author's: nothing of a
 * mod is in our files, the model is read from the graphics card where the game put it, and only a copy of it gets new bone weights.
 *
 * <p>A mod's hair is any mesh: a closed shell of a hundred triangles, or thousands of loose cards; upright or lying down, in metres or in centimetres. So first its places are taken to the game's rest
 * pose by its head bone's bind matrix. Then the way along the hair is found from the mesh alone: what lies on the skull is held, and from there the shortest way over the surface to every other place is how
 * far down the hair that place hangs (loose cards take it over from what they lie beside). The ways to the ends are the strands the locks are made of. Long edges are halved first, so that a coarse shell
 * bends and does not break; at rest the picture is the same.
 */
final class HairMesh {
   private HairMesh() {
   }

   record Made(RealHair.Mesh mesh, HairPhysics.Rig rig) {
   }

   private static final float HELD = 0.032F; // above the skull's widest place, hair this near to it is carried by what is under it
   private static final float ON = 0.004F; // nearer than this to the skull it lies on it, wherever that is
   private static final float CHIN = 0.018F; // a beard's hair farther than this from the jaw hangs
   private static final float CROWN = 0.93F; // what ends under this is a beard: authors keep them where they like
   private static final float EDGE = 0.012F; // no longer edges where the hair hangs
   private static final float BESIDE = 0.008F; // a loose card this near to other hair hangs from it
   private static final float BUNDLE = 0.045F; // locks nearer than this to each other are one: a tail, a plait
   private static final int MOST = 6000; // vertices, beyond which edges stay as long as they are
   private static final int TOO_MANY = 40000; // vertices of a model that is left alone

   /** The mesh's bytes and corners, and its places in the rest pose. */
   private static final class Work {
      final int stride;
      byte[] v;
      float[] p;
      int n;
      int[] e;

      Work(int stride) {
         this.stride = stride;
      }
   }

   /**
    * A model's copy that swings, or null: nothing of it hangs free, or it is not a hair the physics know how to hold.
    * @param bones the model's bones by name
    * @param offsets their bind matrices
    */
   static Made make(String name, VertexArray in, int[] elements, HashMap<String, Integer> bones, List<org.lwjgl.util.vector.Matrix4f> offsets) {
      Matrix4f space = HairPhysics.space(bones, offsets);
      // (a bun is not a reason: authors' styles have long hair beside it, and the bun itself has nothing that hangs)
      if (space == null || name.substring(name.lastIndexOf('/') + 1).matches(".*(mohawk|spike|spiky|flattop|buffont|greasedback).*") || in.numVertices < 8 || in.numVertices > TOO_MANY) {
         return null;
      }
      Work w = new Work(in.buffer.capacity() / in.numVertices);
      w.n = in.numVertices;
      w.v = new byte[w.n * w.stride];
      in.buffer.duplicate().clear().get(0, w.v);
      w.e = elements;
      ByteBuffer b = ByteBuffer.wrap(w.v).order(in.buffer.order());
      w.p = new float[w.n * 3];
      Vector3f q = new Vector3f();
      float high = -1F;
      for (int i = 0; i < w.n; i++) {
         space.transformPosition(q.set(b.getFloat(i * w.stride), b.getFloat(i * w.stride + 4), b.getFloat(i * w.stride + 8)));
         w.p[i * 3] = q.x;
         w.p[i * 3 + 1] = q.y;
         w.p[i * 3 + 2] = q.z;
         high = Math.max(high, q.y);
      }
      boolean beard = name.contains("beards/") || high < CROWN;
      divide(w, in.buffer.order(), beard);
      VertexArray out = new VertexArray(in.format, w.n);
      out.buffer.put(0, w.v, 0, w.n * w.stride);
      RealHair.Mesh m = new RealHair.Mesh(out, w.e);

      int[] node = weld(w);
      int nodes = 0;
      for (int i : node) {
         nodes = Math.max(nodes, i + 1);
      }
      int[] first = new int[nodes]; // a vertex of each place
      for (int i = w.n - 1; i >= 0; i--) {
         first[node[i]] = i;
      }
      float[] p = new float[nodes * 3], hang = new float[nodes];
      for (int i = 0; i < nodes; i++) {
         System.arraycopy(w.p, first[i] * 3, p, i * 3, 3);
         hang[i] = hang(p[i * 3], p[i * 3 + 1], p[i * 3 + 2], beard);
      }
      int[][] near = neighbours(w.e, node, nodes);
      float[] way = new float[nodes];
      int[] from = ways(p, hang, near, way);
      if (from == null) {
         return null;
      }
      boolean[] end = new boolean[nodes];
      Arrays.fill(end, true);
      for (int i = 0; i < nodes; i++) {
         if (from[i] >= 0) {
            end[from[i]] = false;
         }
      }
      List<HairPhysics.Strip> strands = new ArrayList<>();
      for (int i = 0; i < nodes; i++) {
         if (end[i] && hang[i] > 0F && way[i] > 0.015F && way[i] < Float.MAX_VALUE) {
            HairPhysics.Strip s = strand(i, p, from, way, first);
            if (s != null) {
               strands.add(s);
            }
         }
      }
      if (strands.size() < 5) {
         return null;
      }
      HairPhysics.Rig r = HairPhysics.locks(new RealHair.Mesh[] {m}, bones, offsets, strands, beard, BUNDLE);
      if (r == null) {
         return null;
      }
      float[] s = free(p, hang, way, from, near);
      float[] at = new float[3];
      for (int i = 0; i < w.n; i++) {
         int k = node[i];
         if (s[k] > 0.001F) {
            System.arraycopy(p, k * 3, at, 0, 3);
            HairPhysics.follow(r, out.buffer, i * w.stride, at, s[k]);
         }
      }
      HairPhysics.toModel(r, space);
      return new Made(m, r);
   }

   /** How far a place is from being held, metres of the model: under 0 it is. */
   private static float hang(float x, float y, float z, boolean beard) {
      float skull = HairPhysics.capsule(x, y, z, 0);
      if (beard) {
         return Math.min(Math.min(skull, HairPhysics.capsule(x, y, z, 1)) - CHIN, 0.875F - y);
      }
      return Math.min(Math.max(HairPhysics.EQUATOR - y, skull - HELD), skull - ON);
   }

   // ------------------------------------------------------------------------------------------------------------ the mesh

   /** Halves the long edges of what hangs. An edge's two triangles see the same two places and agree. */
   private static void divide(Work w, java.nio.ByteOrder order, boolean beard) {
      for (int round = 0; round < 4; round++) {
         HashMap<Long, Integer> half = new HashMap<>();
         int n = w.n;
         int[] e = w.e, mid = new int[e.length];
         for (int t = 0; t < e.length; t += 3) {
            for (int k = 0; k < 3; k++) {
               int a = e[t + k], c = e[t + (k + 1) % 3];
               mid[t + k] = -1;
               if (HairPhysics.dist(w.p, a * 3, w.p, c * 3) > EDGE && Math.max(hang(w.p[a * 3], w.p[a * 3 + 1], w.p[a * 3 + 2], beard), hang(w.p[c * 3], w.p[c * 3 + 1], w.p[c * 3 + 2], beard)) > 0F) {
                  long key = (long)Math.min(a, c) << 32 | Math.max(a, c);
                  Integer m = half.get(key);
                  if (m == null) {
                     half.put(key, m = n++);
                  }
                  mid[t + k] = m;
               }
            }
         }
         if (half.isEmpty() || n > MOST) {
            return;
         }
         byte[] v = Arrays.copyOf(w.v, n * w.stride);
         w.p = Arrays.copyOf(w.p, n * 3);
         ByteBuffer d = ByteBuffer.wrap(v).order(order);
         for (var h : half.entrySet()) {
            int a = (int)(h.getKey() >> 32), c = (int)(long)h.getKey(), m = h.getValue();
            middle(d, a * w.stride, c * w.stride, m * w.stride, w.stride);
            for (int k = 0; k < 3; k++) {
               w.p[m * 3 + k] = (w.p[a * 3 + k] + w.p[c * 3 + k]) * 0.5F;
            }
         }
         int[] o = new int[e.length * 4];
         int at = 0;
         for (int t = 0; t < e.length; t += 3) {
            int cut = (mid[t] >= 0 ? 1 : 0) + (mid[t + 1] >= 0 ? 1 : 0) + (mid[t + 2] >= 0 ? 1 : 0), k = 0;
            // turned so that the first edge is cut and, with two cut, the last is not
            while (cut > 0 && cut < 3 && !(mid[t + k] >= 0 && (cut == 1 || mid[t + (k + 2) % 3] < 0))) {
               k++;
            }
            int a = e[t + k], b = e[t + (k + 1) % 3], c = e[t + (k + 2) % 3], x = mid[t + k], y = mid[t + (k + 1) % 3], z = mid[t + (k + 2) % 3];
            int[] f = cut == 0 ? new int[] {a, b, c} : cut == 1 ? new int[] {a, x, c, x, b, c} : cut == 2 ? new int[] {x, b, y, a, x, y, a, y, c} : new int[] {a, x, z, x, b, y, z, y, c, x, y, z};
            System.arraycopy(f, 0, o, at, f.length);
            at += f.length;
         }
         w.v = v;
         w.n = n;
         w.e = Arrays.copyOf(o, at);
      }
   }

   /** The vertex between two: everything the mean of both, the bones the four that weigh most. */
   private static void middle(ByteBuffer d, int a, int b, int m, int stride) {
      for (int i = 0; i < stride; i += 4) {
         if (i < 24 || i >= 56) { // (place, normal; pictures)
            d.putFloat(m + i, (d.getFloat(a + i) + d.getFloat(b + i)) * 0.5F);
         }
      }
      float[] bone = new float[8], weight = new float[8];
      int n = 0;
      for (int k = 0; k < 8; k++) {
         int v = (k < 4 ? a : b) + (k & 3) * 4;
         float w = d.getFloat(v + 24) * 0.5F, o = d.getFloat(v + 40);
         int j = 0;
         while (j < n && bone[j] != o) {
            j++;
         }
         if (w > 0F) {
            bone[j] = o;
            weight[j] += w;
            n = Math.max(n, j + 1);
         }
      }
      float sum = 0F;
      for (int k = 0; k < 4; k++) {
         int best = k;
         for (int j = k + 1; j < n; j++) {
            best = weight[j] > weight[best] ? j : best;
         }
         float t = weight[k], o = bone[k];
         weight[k] = weight[best];
         bone[k] = bone[best];
         weight[best] = t;
         bone[best] = o;
         sum += weight[k];
      }
      for (int k = 0; k < 4; k++) {
         d.putFloat(m + 24 + k * 4, sum > 0F ? weight[k] / sum : 0F);
         d.putFloat(m + 40 + k * 4, bone[k]);
      }
   }

   /** Vertices at one place (a seam of the picture, a hard edge) are one place. */
   private static int[] weld(Work w) {
      record Place(int x, int y, int z) {
      }
      HashMap<Place, Integer> at = new HashMap<>();
      int[] node = new int[w.n];
      for (int i = 0; i < w.n; i++) {
         Place k = new Place(Math.round(w.p[i * 3] * 50000F), Math.round(w.p[i * 3 + 1] * 50000F), Math.round(w.p[i * 3 + 2] * 50000F));
         Integer o = at.get(k);
         if (o == null) {
            at.put(k, o = at.size());
         }
         node[i] = o;
      }
      return node;
   }

   private static int[][] neighbours(int[] e, int[] node, int nodes) {
      int[] n = new int[nodes];
      int[][] o = new int[nodes][];
      for (int round = 0; round < 2; round++) {
         for (int t = 0; t < e.length; t += 3) {
            for (int k = 0; k < 3; k++) {
               int a = node[e[t + k]], b = node[e[t + (k + 1) % 3]];
               if (a != b) {
                  if (round == 1) {
                     o[a][n[a]] = b;
                     o[b][n[b]] = a;
                  }
                  n[a]++;
                  n[b]++;
               }
            }
         }
         for (int i = 0; i < nodes && round == 0; i++) {
            o[i] = new int[n[i]];
            n[i] = 0;
         }
      }
      return o;
   }

   // ------------------------------------------------------------------------------------------------------------ the way along the hair

   /** The shortest way over the hair from where it is held to every place, and the place each one is reached from (-1: held). Null: nothing is held, or nothing hangs. */
   private static int[] ways(float[] p, float[] hang, int[][] near, float[] way) {
      int nodes = hang.length;
      int[] from = new int[nodes], part = parts(near);
      Arrays.fill(from, -1);
      Arrays.fill(way, Float.MAX_VALUE);
      int held = 0;
      for (int i = 0; i < nodes; i++) {
         if (hang[i] <= 0F) {
            way[i] = 0F;
            held++;
         }
      }
      if (held == 0 || held == nodes) {
         return null;
      }
      int[][] beside = beside(p, part);
      PriorityQueue<long[]> q = new PriorityQueue<>((a, b) -> Long.compare(a[0], b[0]));
      for (int i = 0; i < nodes; i++) {
         if (way[i] == 0F) {
            q.add(new long[] {0L, i});
         }
      }
      float[] gap = new float[nodes]; // of an unreached place: how far off the reached hair is
      int[] to = new int[nodes];
      Arrays.fill(gap, Float.MAX_VALUE);
      boolean[] told = new boolean[nodes];
      while (true) {
         while (!q.isEmpty()) {
            long[] t = q.poll();
            int i = (int)t[1];
            if (t[0] > key(way[i])) {
               continue;
            }
            for (int s = 0; s < 2; s++) {
               for (int o : s == 0 ? near[i] : beside[i]) {
                  float d = HairPhysics.dist(p, i * 3, p, o * 3);
                  if (way[i] == 0F && hang[o] > 0F) {
                     d *= hang[o] / (hang[o] - Math.min(0F, hang[i])); // (it is let go somewhere on this edge)
                  }
                  if (way[i] + d < way[o]) {
                     way[o] = way[i] + d;
                     from[o] = i;
                     q.add(new long[] {key(way[o]), o});
                  }
               }
            }
         }
         // a card that nothing touches: the nearest of them hangs from what is nearest to it
         int best = -1;
         for (int i = 0; i < nodes; i++) {
            if (way[i] < Float.MAX_VALUE) {
               if (!told[i]) {
                  told[i] = true;
                  for (int o = 0; o < nodes; o++) {
                     if (way[o] == Float.MAX_VALUE) {
                        float d = HairPhysics.dist(p, i * 3, p, o * 3);
                        if (d < gap[o]) {
                           gap[o] = d;
                           to[o] = i;
                        }
                     }
                  }
               }
            }
         }
         for (int o = 0; o < nodes; o++) {
            if (way[o] == Float.MAX_VALUE && (best < 0 || gap[o] < gap[best])) {
               best = o;
            }
         }
         if (best < 0) {
            return from;
         }
         for (int o = 0; o < nodes; o++) {
            if (part[o] == part[best] && gap[o] < gap[best] + BESIDE) {
               way[o] = way[to[o]] + gap[o];
               from[o] = to[o];
               q.add(new long[] {key(way[o]), o});
            }
         }
      }
   }

   private static long key(float way) {
      return (long)(way * 1e9);
   }

   private static int[] parts(int[][] near) {
      int[] part = new int[near.length], todo = new int[near.length];
      Arrays.fill(part, -1);
      for (int i = 0; i < part.length; i++) {
         if (part[i] < 0) {
            int n = 0;
            todo[n++] = i;
            part[i] = i;
            while (n > 0) {
               for (int o : near[todo[--n]]) {
                  if (part[o] < 0) {
                     part[o] = i;
                     todo[n++] = o;
                  }
               }
            }
         }
      }
      return part;
   }

   /** For each place the nearest one of other pieces, when it is near enough. */
   private static int[][] beside(float[] p, int[] part) {
      HashMap<Long, List<Integer>> grid = new HashMap<>();
      int n = part.length;
      for (int i = 0; i < n; i++) {
         grid.computeIfAbsent(cell(p, i, 0, 0, 0), k -> new ArrayList<>()).add(i);
      }
      int[][] o = new int[n][0];
      for (int i = 0; i < n; i++) {
         float least = BESIDE;
         int best = -1;
         for (int c = 0; c < 27; c++) {
            for (int k : grid.getOrDefault(cell(p, i, c % 3 - 1, c / 3 % 3 - 1, c / 9 - 1), List.of())) {
               if (part[k] != part[i]) {
                  float d = HairPhysics.dist(p, i * 3, p, k * 3);
                  if (d < least) {
                     least = d;
                     best = k;
                  }
               }
            }
         }
         if (best >= 0) {
            o[i] = Arrays.copyOf(o[i], o[i].length + 1);
            o[i][o[i].length - 1] = best;
            o[best] = Arrays.copyOf(o[best], o[best].length + 1);
            o[best][o[best].length - 1] = i;
         }
      }
      return o;
   }

   private static long cell(float[] p, int i, int x, int y, int z) {
      return ((long)Math.floor(p[i * 3] / BESIDE) + x + 1000L) * 100_000_000L + ((long)Math.floor(p[i * 3 + 1] / BESIDE) + y + 1000L) * 10_000L + (long)Math.floor(p[i * 3 + 2] / BESIDE) + z + 1000L;
   }

   /** The way to an end as a strand; null: it does not hang (a tuft that stands, hair combed up). */
   private static HairPhysics.Strip strand(int end, float[] p, int[] from, float[] way, int[] first) {
      int n = 1;
      for (int i = end; from[i] >= 0; i = from[i]) {
         n++;
      }
      if (n < 3) {
         return null;
      }
      HairPhysics.Strip s = new HairPhysics.Strip();
      s.row = new float[n * 3];
      s.rowV = new int[n];
      s.arc = new float[n];
      int k = n;
      float let = 0F;
      for (int i = end; i >= 0; i = from[i]) {
         k--;
         System.arraycopy(p, i * 3, s.row, k * 3, 3);
         s.rowV[k] = first[i];
         let = from[i] >= 0 ? way[i] : let;
      }
      for (int round = 0; round < 3; round++) { // (a shortest way over triangles goes in zigzag)
         float[] was = s.row.clone();
         for (int i = 3; i < n * 3 - 3; i++) {
            s.row[i] = (was[i - 3] + 2F * was[i] + was[i + 3]) * 0.25F;
         }
      }
      for (int i = 1; i < n; i++) {
         s.arc[i] = s.arc[i - 1] + HairPhysics.dist(s.row, i * 3, s.row, i * 3 - 3);
      }
      float start = Math.max(0F, s.arc[1] - let);
      for (int i = 0; i < n; i++) {
         s.arc[i] -= start;
      }
      s.free = s.arc[n - 1];
      if (s.free < 0.01F) {
         return null;
      }
      s.a = HairPhysics.point(s, 0F);
      s.b = HairPhysics.point(s, s.free * 0.5F);
      s.c = HairPhysics.point(s, s.free);
      return s.a[1] - s.c[1] > 0.4F * s.free ? s : null;
   }

   /** How far down a lock each place moves with it: its way along the hair, but no more than it hangs under where it is held (what stands up is stiff), even from place to place. */
   private static float[] free(float[] p, float[] hang, float[] way, int[] from, int[][] near) {
      int n = way.length;
      float[] s = new float[n], high = new float[n];
      Integer[] order = new Integer[n];
      Arrays.setAll(order, i -> i);
      Arrays.sort(order, (a, b) -> Float.compare(way[a], way[b]));
      for (int i : order) {
         high[i] = from[i] < 0 ? p[i * 3 + 1] : high[from[i]];
         s[i] = hang[i] <= 0F ? 0F : Math.max(0F, Math.min(way[i], (high[i] - p[i * 3 + 1]) * 1.6F));
      }
      for (int round = 0; round < 6; round++) {
         float[] was = s.clone();
         for (int i = 0; i < n; i++) {
            if (hang[i] > 0F && near[i].length > 0) {
               float sum = 0F;
               for (int o : near[i]) {
                  sum += was[o];
               }
               s[i] = 0.5F * was[i] + 0.5F * sum / near[i].length;
            }
         }
      }
      return s;
   }
}
