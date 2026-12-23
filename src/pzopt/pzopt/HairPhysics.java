package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import zombie.characters.IsoGameCharacter;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.weather.ClimateManager;

/**
 * realHairPhysics: the free ends of realHair's strips swing. Head turns, steps, running, falling and the wind move them; the head, the neck, the
 * shoulders and the back stop them.
 *
 * <p>When a style is loaded its strips are grouped into at most twelve locks ({@link #rig}). A lock is a chain of three or four joints from where the
 * hair leaves the skull to its tip; every strip follows the two locks nearest to it. The joints are bones: they take slots of the shader's bone palette
 * that no hair uses (fingers, legs, the slots past the skeleton), and only the hair's own copy of the palette is written. So the game's skinning draws
 * the swing, alone or in the horde batch, with no shader of its own, and the vanilla mesh still draws right with the same palette.
 *
 * <p>A joint's state is its distance from where the animation alone would put it, so that at rest the hair is exactly the style as it was combed. The head's
 * movement reaches it as a push from the change of its smoothed speed: a head that moves in steps (the simulation's rate below the frame rate) carries
 * its hair along without a tremble. Lengths are model units (1.5 squares), seconds, y up.
 *
 * <p>The laws are the liquid blood's and the rain's (pzopt.Air): their clock, their 9.81 m/s2, their wind with its gusts, eddies and shelter, their drag. A
 * lock takes the air like the lightest of their drops. Rain that soaks a body (pzopt.LiquidBody) soaks its hair: heavier, slower, closer to the skin.
 */
public final class HairPhysics {
   private HairPhysics() {
   }

   static final int MAX_LOCKS = 12;
   static final int SLOTS = 60; // MatrixPalette[60] of the game's character programs
   private static final int STRIDE = 64; // a vertex of RealHair.meshes: place 0, normal 12, weights 24, bones 40, picture 56 (a mod's may have more pictures after it)
   private static final float UNIT = 1.5F; // a model unit in metres (squares)
   static final float G = Air.GRAVITY / UNIT;
   static final float EQUATOR = 0.905F; // the skull is widest here: below it the hair hangs
   private static final float STAND = 0.018F; // farther than this off the skull it is free above it too (a ponytail past its band)
   static final float SHORTEST = 0.035F; // a style whose free ends are shorter than this stays as it is
   private static final float STIFF = 0.09F; // under this length a strand holds itself more than its weight bends it
   private static final float DAMP = 0.30F; // of the critical damping
   static final float AIR = Air.DRAG / Air.LEAST_RADIUS * UNIT; // (a speed in units is UNIT times less, squared, an acceleration once)
   private static final float FIRMER = 5.0F; // a joint bent aside by its whole length is held this many times more firmly than one hardly bent: sway stays loose, a fast turn does not throw the hair out flat
   private static final float JOLT = 0.35F; // how much of the walk's starts and stops the hair feels: the game's people stop within a frame or two, which would throw it over the head
   private static final float TOGETHER = 260F, NEAR = 0.040F; // neighbouring locks hold each other, the more the closer they lie (a ponytail stays one tail)
   private static final float THICK = 0.050F; // the most hair between a lock's middle and the skin
   private static final float CAUGHT = 0.3F; // seconds a lock hangs where only the body keeps it before it slips free
   private static final float SMOOTH = 0.030F; // seconds, the head's speed
   private static final float MAX_SPEED = 8.0F, STEP = 1.0F / 120.0F, LONGEST = 0.05F, FORGET = 0.25F;

   /** What the hair cannot pass: capsules between two points of the rest pose, each held by a bone; the last number is the radius. */
   private static final Object[][] BODY = {
      {"Bip01_Head", 0F, 0.916F, 0.000F, "Bip01_Head", 0F, 0.916F, 0.046F, 0.060F}, // the skull
      {"Bip01_Head", 0F, 0.868F, 0.004F, "Bip01_Neck", 0F, 0.795F, 0.036F, 0.044F}, // jaw and neck
      {"Bip01_L_UpperArm", 0.105F, 0.768F, 0.040F, "Bip01_R_UpperArm", -0.105F, 0.768F, 0.040F, 0.043F}, // the shoulders
      {"Bip01_Spine1", 0.045F, 0.745F, 0.036F, "Bip01_Spine1", 0.040F, 0.620F, 0.016F, 0.060F}, // chest and back
      {"Bip01_Spine1", -0.045F, 0.745F, 0.036F, "Bip01_Spine1", -0.040F, 0.620F, 0.016F, 0.060F},
   };

   /**
    * The bind matrices of BODY's bones in the game's own skeleton (rows; a place of the rest pose to a place seen from the bone). A model has them only for the bones that hold some of its vertices and
    * the importer leaves the others the identity: without these a capsule on such a bone lay a head's height away from the body (the shoulders under most long hair).
    */
   static final java.util.Map<String, org.joml.Matrix4f> BIND = java.util.Map.of(
      "Bip01_Head", bind(0F, 1F, 0F, -0.824644F, 1F, 0F, 0F, 0F, 0F, 0F, -1F, 0.029302F),
      "Bip01_Neck", bind(0F, 0.968422F, -0.249316F, -0.757624F, 1F, 0F, 0F, 0F, 0F, -0.249316F, -0.968422F, 0.233975F),
      "Bip01_L_UpperArm", bind(0.989156F, -0.109749F, 0.097599F, -0.021124F, 0.119042F, 0.988323F, -0.095118F, -0.767247F, -0.08602F, 0.105705F, 0.99067F, -0.109613F),
      "Bip01_R_UpperArm", bind(-0.989156F, -0.109749F, 0.097596F, -0.021124F, 0.119042F, -0.988322F, 0.095118F, 0.767247F, 0.086017F, 0.105705F, 0.99067F, -0.109613F),
      "Bip01_Spine1", bind(0F, 0.981764F, 0.190104F, -0.65424F, 1F, 0F, 0F, 0F, 0F, 0.190104F, -0.981764F, -0.10893F));

   private static org.joml.Matrix4f bind(float a, float b, float c, float d, float e, float f, float g, float h, float i, float j, float k, float l) {
      return new org.joml.Matrix4f(a, e, i, 0F, b, f, j, 0F, c, g, k, 0F, d, h, l, 1F);
   }

   /** A bone's bind matrix in a model (the importer's are for row vectors). */
   private static org.joml.Matrix4f bind(List<org.lwjgl.util.vector.Matrix4f> offsets, int bone) {
      org.lwjgl.util.vector.Matrix4f m = offsets.get(bone);
      return new org.joml.Matrix4f(m.m00, m.m10, m.m20, m.m30, m.m01, m.m11, m.m21, m.m31, m.m02, m.m12, m.m22, m.m32, m.m03, m.m13, m.m23, m.m33);
   }

   /** From a model's own space (its author's axes and scale) to the game's rest pose, by where its head bone is; null: it has no head bone. */
   static org.joml.Matrix4f space(HashMap<String, Integer> bones, List<org.lwjgl.util.vector.Matrix4f> offsets) {
      Integer head = bones.get("Bip01_Head");
      if (head == null || head >= offsets.size()) {
         return null;
      }
      org.joml.Matrix4f o = bind(offsets, head), t = BIND.get("Bip01_Head").invert(new org.joml.Matrix4f()).mul(o);
      return o.equals(new org.joml.Matrix4f(), 1e-6F) || !t.isFinite() || Math.abs(t.determinant()) < 1e-12F ? null : t;
   }

   /** A style's locks. */
   public static final class Rig {
      int locks, joints; // joints a lock, the fixed one at its root included
      int[] slot; // a joint's place in the palette, -1 = a root
      float[] rest; // xyz a joint
      int[] bone; // three a joint
      float[] weight;
      float[] stiff; // the spring, 1/s2: its weight's part (hang) and the hair's own
      float[] hang;
      float[] damp;
      float[] firm; // FIRMER over the square of the joint's free length
      float[] thick; // a joint is the middle of its lock: how much hair lies between it and the skin
      float[] under; // 0 .. 1: a joint that hangs where a backpack sits
      int[] beside; // two a joint: the nearest joints of other locks (-1: none near)
      float[] hold; // how firmly they hold each other, 1/s2
      int[] body; // two bones a capsule
      float[] ends; // BODY's capsules as this model's palette wants them: two places a capsule
      final float[] up = {0F, 1F, 0F}; // the rest pose's up in the model's own space
      float[] length; // a lock's, while the rig is made
      int top; // the palette's matrices the hair draw needs
      int need; // the skeleton's bones that must be in it
   }

   /** One hair on one head. */
   public static final class State {
      Rig rig;
      double last = -1.0; // Air's seconds (in a menu the clock's), < 0 = starts anew
      float shelter; // how much of the wind reaches it
      double looked; // when that was found
      IsoGridSquare square; // and where
      float wet; // 0 dry .. 1 dripping
      boolean pack; // a backpack is on it
      double packLooked = -9.0;
      final float[] wind = new float[4]; // where the head is in the world (x, y, metres over its floor) for the wind; [3]: there is any
      int frame = -1;
      float x, y, z; // the character's place
      final float[] way = new float[3]; // its smoothed speed, the part the joints do not feel as a jolt: the air still does
      float[] at, off, speed, from, head; // xyz a joint: where the animation puts it, the distance from there, that distance's speed, the last `at`, the smoothed speed of `at`
      float[] base; // 3x4 a joint: the animation's matrix
      float[] held; // seconds a joint has been caught
      float worst; // the largest distance since the last look (rigs)

      State(Rig r) {
         this.rig = r;
         int n = r.slot.length * 3;
         this.at = new float[n];
         this.off = new float[n];
         this.speed = new float[n];
         this.from = new float[n];
         this.head = new float[n];
         this.base = new float[r.slot.length * 12];
         this.held = new float[r.slot.length];
      }

      /** A joint that lies still on the body though all that pulls at it pulls it home (it went round the neck and its length keeps it there). a: what pulls but the spring. */
      private boolean home(int k, float ax, float ay, float az, float stiff) {
         int i = k * 3;
         float x = this.off[i], y = this.off[i + 1], z = this.off[i + 2], o = x * x + y * y + z * z, v = this.speed[i] * this.speed[i] + this.speed[i + 1] * this.speed[i + 1] + this.speed[i + 2] * this.speed[i + 2];
         ax -= stiff * x;
         ay -= stiff * y;
         az -= stiff * z;
         return o > 2.5E-5F && v < 0.01F && -(ax * x + ay * y + az * z) > 0.7F * (float)Math.sqrt(o * (ax * ax + ay * ay + az * az));
      }
   }

   // -------------------------------------------------------------------------------------------------------- the locks of a style

   static final class Strip {
      int[] v; // its vertices, root to tip
      float[] s; // how far past the free start each lies
      float free; // the free length
      float[] row, arc; // the middle line: xyz a row, its free length
      int[] rowV; // a vertex of each row
      float[] a, b, c; // the free start, its middle, the tip
   }

   static float capsule(float x, float y, float z, int body) {
      return capsule(x, y, z, BODY[body]);
   }

   private static float capsule(float x, float y, float z, Object[] c) {
      float ax = (Float)c[1], ay = (Float)c[2], az = (Float)c[3], dx = (Float)c[5] - ax, dy = (Float)c[6] - ay, dz = (Float)c[7] - az, px = x - ax, py = y - ay, pz = z - az;
      float t = Math.max(0F, Math.min(1F, (px * dx + py * dy + pz * dz) / (dx * dx + dy * dy + dz * dz)));
      px -= t * dx;
      py -= t * dy;
      pz -= t * dz;
      return (float)Math.sqrt(px * px + py * py + pz * pz) - (Float)c[8];
   }

   private static List<Strip> strips(RealHair.Mesh m, boolean beard) {
      int n = m.vertices().numVertices, stride = STRIDE;
      ByteBuffer b = m.vertices().buffer;
      int[] p = new int[n];
      Arrays.setAll(p, i -> i);
      int[] e = m.elements();
      for (int i = 0; i < e.length; i += 3) {
         join(p, e[i], e[i + 1]);
         join(p, e[i], e[i + 2]);
      }
      HashMap<Integer, ArrayList<Integer>> parts = new HashMap<>();
      for (int i = 0; i < n; i++) {
         parts.computeIfAbsent(root(p, i), k -> new ArrayList<>()).add(i);
      }
      ArrayList<Integer> order = new ArrayList<>(parts.keySet());
      order.sort(null);
      List<Strip> out = new ArrayList<>();
      for (Integer key : order) {
         ArrayList<Integer> q = parts.get(key);
         boolean cap = false;
         for (int v : q) {
            cap |= cap(b, v); // (the layer under the strips: under)
         }
         if (cap || q.size() < 4) {
            continue;
         }
         q.sort((g, h) -> Float.compare(along(b, stride, g), along(b, stride, h)));
         Strip s = new Strip();
         s.v = q.stream().mapToInt(Integer::intValue).toArray();
         int[] of = new int[s.v.length];
         float[] row = new float[s.v.length * 3];
         int rows = 0, count = 0;
         float was = -1F;
         s.rowV = new int[s.v.length];
         for (int i = 0; i < s.v.length; i++) {
            float t = along(b, stride, s.v[i]);
            if (i == 0 || t - was > 1e-3F) {
               was = t;
               count = 0;
               s.rowV[rows++] = s.v[i];
            }
            of[i] = rows - 1;
            count++;
            for (int k = 0; k < 3; k++) {
               float c = b.getFloat(s.v[i] * stride + k * 4);
               row[(rows - 1) * 3 + k] += (c - row[(rows - 1) * 3 + k]) / count;
            }
         }
         s.row = Arrays.copyOf(row, rows * 3);
         float[] arc = new float[rows], hang = new float[rows];
         for (int i = 0; i < rows; i++) {
            float x = row[i * 3], y = row[i * 3 + 1], z = row[i * 3 + 2];
            arc[i] = i == 0 ? 0F : arc[i - 1] + dist(row, i * 3, row, i * 3 - 3);
            hang[i] = beard ? 1F : Math.max(EQUATOR - y, capsule(x, y, z, BODY[0]) - STAND);
         }
         int f = rows;
         while (f > 0 && hang[f - 1] >= 0F) {
            f--;
         }
         float start = f == 0 ? 0F : f == rows ? arc[rows - 1] : arc[f - 1] + (arc[f] - arc[f - 1]) * hang[f - 1] / (hang[f - 1] - hang[f]);
         for (int i = 0; i < rows; i++) {
            arc[i] -= start;
         }
         s.arc = arc;
         s.free = Math.max(0F, arc[rows - 1]);
         s.s = new float[s.v.length];
         for (int i = 0; i < of.length; i++) {
            s.s[i] = arc[of[i]];
         }
         s.a = point(s, 0F);
         s.b = point(s, s.free * 0.5F);
         s.c = point(s, s.free);
         out.add(s);
      }
      return out;
   }

   /** How far a place of the rest pose is off the skin. */
   private static float body(float[] p) {
      float d = Float.MAX_VALUE;
      for (Object[] c : BODY) {
         d = Math.min(d, capsule(p[0], p[1], p[2], c));
      }
      return d;
   }

   private static boolean cap(ByteBuffer b, int v) {
      float u = b.getFloat(v * STRIDE + 56);
      return u - (float)Math.floor(u) > 0.9375F;
   }

   private static float along(ByteBuffer b, int stride, int v) {
      float t = b.getFloat(v * stride + 60);
      return (t - (float)Math.floor(t)) * 2F;
   }

   private static int root(int[] p, int i) {
      while (p[i] != i) {
         p[i] = p[p[i]];
         i = p[i];
      }
      return i;
   }

   private static void join(int[] p, int a, int b) {
      a = root(p, a);
      b = root(p, b);
      p[Math.max(a, b)] = Math.min(a, b);
   }

   static float dist(float[] a, int i, float[] b, int j) {
      float x = a[i] - b[j], y = a[i + 1] - b[j + 1], z = a[i + 2] - b[j + 2];
      return (float)Math.sqrt(x * x + y * y + z * z);
   }

   /** The strip's middle line at a free length. */
   static float[] point(Strip s, float at) {
      int i = 1;
      while (i < s.arc.length - 1 && s.arc[i] < at) {
         i++;
      }
      float t = Math.max(0F, Math.min(1F, (at - s.arc[i - 1]) / Math.max(1e-6F, s.arc[i] - s.arc[i - 1])));
      float[] o = new float[3];
      for (int k = 0; k < 3; k++) {
         o[k] = s.row[i * 3 - 3 + k] + (s.row[i * 3 + k] - s.row[i * 3 - 3 + k]) * t;
      }
      return o;
   }

   private static float apart(Strip a, Strip b) {
      float x = dist(a.a, 0, b.a, 0), y = dist(a.c, 0, b.c, 0);
      return x * x + 0.6F * y * y;
   }

   /**
    * A style's locks from its strips, and the strips' vertices handed over to them in every level of detail. Null = nothing hangs free; the meshes are then untouched.
    * @param bones the skeleton's bones by name
    */
   static Rig rig(String name, RealHair.Mesh[] m, HashMap<String, Integer> bones, List<org.lwjgl.util.vector.Matrix4f> offsets) {
      if (held(name)) {
         return null;
      }
      boolean beard = name.contains("beards/");
      List<Strip> all = strips(m[0], beard);
      Rig r = locks(m, bones, offsets, all, beard, 0F);
      for (int l = 0; r != null && l < m.length; l++) {
         for (Strip s : l == 0 ? all : strips(m[l], beard)) {
            follow(r, r.length, m[l], s);
         }
         under(r, r.length, m[l], beard);
      }
      return r;
   }

   /** Held by pins, wax or grease. */
   static boolean held(String name) {
      return name.substring(name.lastIndexOf('/') + 1).matches(".*(bun|mohawk|spike|spiky|flattop|buffont|greasedback).*");
   }

   static int stride(RealHair.Mesh m) {
      return m.vertices().buffer.capacity() / m.vertices().numVertices;
   }

   /**
    * The locks of a style whose strips are known (rest pose, metres of the model); the vertices are not handed over yet. Null: nothing hangs free.
    * @param offsets the model's bind matrices, null = the rest pose's (the tests)
    * @param bundle locks nearer to each other than this all the way are one (a closed mesh would tear between them; strips may part)
    */
   static Rig locks(RealHair.Mesh[] m, HashMap<String, Integer> bones, List<org.lwjgl.util.vector.Matrix4f> offsets, List<Strip> all, boolean beard, float bundle) {
      float[] len = new float[all.size()];
      for (int i = 0; i < len.length; i++) {
         len[i] = all.get(i).free;
      }
      Arrays.sort(len);
      float p90 = len.length == 0 ? 0F : len[(int)(len.length * 0.9F)];
      if (p90 < SHORTEST) {
         return null;
      }
      // the bones the hair and the capsules need, then the free slots, the ones past the skeleton first
      boolean[] used = new boolean[SLOTS];
      int need = 0;
      for (RealHair.Mesh q : m) {
         ByteBuffer b = q.vertices().buffer;
         int stride = stride(q);
         for (int i = 0; i < q.vertices().numVertices; i++) {
            for (int k = 0; k < 4; k++) {
               if (b.getFloat(i * stride + 24 + k * 4) > 0F) {
                  int bone = (int)b.getFloat(i * stride + 40 + k * 4);
                  if (bone >= SLOTS) {
                     return null;
                  }
                  used[bone] = true;
                  need = Math.max(need, bone + 1);
               }
            }
         }
      }
      Rig r = new Rig();
      r.body = new int[BODY.length * 2];
      r.ends = new float[BODY.length * 6];
      for (int i = 0; i < r.body.length; i++) {
         Integer bone = bones.get((String)BODY[i / 2][(i & 1) * 4]);
         if (bone == null || bone >= SLOTS) {
            return null;
         }
         r.body[i] = bone;
         Object[] c = BODY[i / 2];
         org.joml.Vector3f e = new org.joml.Vector3f((Float)c[(i & 1) * 4 + 1], (Float)c[(i & 1) * 4 + 2], (Float)c[(i & 1) * 4 + 3]);
         if (offsets != null) {
            org.joml.Matrix4f own = bind(offsets, bone);
            if (Math.abs(own.determinant()) < 1e-12F) {
               return null;
            }
            own.invert().transformPosition(BIND.get((String)c[(i & 1) * 4]).transformPosition(e));
         }
         r.ends[i * 3] = e.x;
         r.ends[i * 3 + 1] = e.y;
         r.ends[i * 3 + 2] = e.z;
         used[bone] = true;
         need = Math.max(need, bone + 1);
      }
      r.need = need;
      int free = 0;
      int[] slots = new int[SLOTS];
      for (int i = SLOTS - 1; i >= 0; i--) {
         if (!used[i]) {
            slots[free++] = i;
         }
      }
      List<Strip> lead = new ArrayList<>();
      for (Strip s : all) {
         if (s.free > Math.max(0.03F, p90 * 0.45F)) {
            lead.add(s);
         }
      }
      int moving = p90 > 0.15F ? 4 : 3, locks = Math.max(1, Math.min(Math.min(MAX_LOCKS, free / moving), lead.size() / 5));
      int[] of = group(lead, locks);
      locks = bundle > 0F ? bundles(lead, of, locks, bundle) : locks;
      r.locks = locks;
      r.joints = moving + 1;
      int n = locks * r.joints;
      r.slot = new int[n];
      r.rest = new float[n * 3];
      r.bone = new int[n * 3];
      r.weight = new float[n * 3];
      r.stiff = new float[n];
      r.damp = new float[n];
      r.thick = new float[n];
      r.under = new float[n];
      r.hang = new float[n];
      r.firm = new float[n];
      float[] length = r.length = new float[locks];
      int taken = 0;
      for (int g = 0; g < locks; g++) {
         List<Strip> own = new ArrayList<>();
         for (int i = 0; i < of.length; i++) {
            if (of[i] == g) {
               own.add(lead.get(i));
            }
         }
         own.sort((a, b) -> Float.compare(b.free, a.free)); // the longest first
         float l = length[g] = own.get(own.size() / 4).free;
         for (int j = 0; j <= moving; j++) {
            int k = g * r.joints + j;
            float s = l * j / moving;
            float[] w = new float[SLOTS], at = new float[3];
            int c = 0;
            for (Strip q : own) {
               if (q.free >= s * 0.98F || c == 0) {
                  float[] o = point(q, s);
                  for (int a = 0; a < 3; a++) {
                     at[a] += o[a];
                  }
                  weights(m[0], q, s, w);
                  c++;
               }
            }
            for (int a = 0; a < 3; a++) {
               r.rest[k * 3 + a] = at[a] / c;
            }
            top(w, 3, r.bone, r.weight, k * 3);
            r.slot[k] = j == 0 ? -1 : slots[taken++];
            if (j > 0) {
               float q = STIFF / s;
               r.stiff[k] = Math.min(2500F, G / s * (1F + q * q));
               r.hang[k] = Math.min(r.stiff[k], G / s);
               r.damp[k] = 2F * DAMP * (float)Math.sqrt(r.stiff[k]);
               r.firm[k] = FIRMER / (s * s);
               r.under[k] = beard || Math.abs(r.rest[k * 3]) > 0.10F ? 0F : Math.max(0F, Math.min(1F, Math.min((0.845F - r.rest[k * 3 + 1]) / 0.045F, (r.rest[k * 3 + 2] - 0.03F) / 0.02F)));
               float[] in = new float[own.size()];
               c = 0;
               for (Strip o : own) {
                  if (o.free >= s * 0.98F) {
                     in[c++] = body(point(o, s));
                  }
               }
               Arrays.sort(in, 0, c);
               r.thick[k] = beard || c == 0 ? 0F : Math.max(0F, Math.min(THICK, body(new float[] {r.rest[k * 3], r.rest[k * 3 + 1], r.rest[k * 3 + 2]}) - in[c / 12]) + 0.004F);
            }
         }
      }
      r.beside = new int[n * 2];
      r.hold = new float[n * 2];
      Arrays.fill(r.beside, -1);
      for (int k = 0; k < n; k++) {
         for (int o = 0; o < n && k % r.joints > 0; o++) {
            if (o % r.joints > 0 && o / r.joints != k / r.joints) {
               float d = (float)Math.hypot(r.rest[k * 3] - r.rest[o * 3], Math.hypot(r.rest[k * 3 + 1] - r.rest[o * 3 + 1], r.rest[k * 3 + 2] - r.rest[o * 3 + 2])), v = TOGETHER * Math.max(0F, 1F - d / NEAR);
               int e = r.hold[k * 2] <= r.hold[k * 2 + 1] ? k * 2 : k * 2 + 1; // the looser of the two found
               if (v > r.hold[e]) {
                  r.hold[e] = v;
                  r.beside[e] = o;
               }
            }
         }
      }
      r.top = need;
      for (int k = 0; k < n; k++) {
         r.top = Math.max(r.top, r.slot[k] + 1);
      }
      return r;
   }

   /** A place of a mod's hair goes with the two locks nearest to it, there where it lies beside them; near its own root (s: the way from it) less. */
   static void follow(Rig r, ByteBuffer d, int v, float[] p, float s) {
      float[] near = new float[r.locks], at = new float[r.locks];
      Pair e = Pair.of(near, beside(r, r.length, p, near, at));
      s = Math.min(s, at[e.one] * e.share + (e.two < 0 ? 0F : at[e.two] * (1F - e.share)));
      if (s > 0F) {
         bind(r, r.length, d, v, s, e);
      }
   }

   /** The rig was made in the rest pose's space: from here on in the model's own. */
   static void toModel(Rig r, org.joml.Matrix4f space) {
      org.joml.Matrix4f back = space.invert(new org.joml.Matrix4f());
      org.joml.Vector3f v = new org.joml.Vector3f();
      for (int i = 0; i < r.rest.length; i += 3) {
         back.transformPosition(v.set(r.rest[i], r.rest[i + 1], r.rest[i + 2]));
         r.rest[i] = v.x;
         r.rest[i + 1] = v.y;
         r.rest[i + 2] = v.z;
      }
      back.transformDirection(v.set(0F, 1F, 0F));
      r.up[0] = v.x;
      r.up[1] = v.y;
      r.up[2] = v.z;
   }

   /** k-means over where the strips leave the head and where they end, the first centres as far apart as possible. */
   private static int[] group(List<Strip> s, int k) {
      int n = s.size();
      float[][] c = new float[k][6];
      int[] of = new int[n];
      float[] near = new float[n];
      Arrays.fill(near, Float.MAX_VALUE);
      int next = 0;
      for (int i = 1; i < n; i++) {
         if (s.get(i).free > s.get(next).free) {
            next = i;
         }
      }
      for (int g = 0; g < k; g++) {
         Strip q = s.get(next);
         System.arraycopy(q.a, 0, c[g], 0, 3);
         System.arraycopy(q.c, 0, c[g], 3, 3);
         for (int i = 0; i < n; i++) {
            near[i] = Math.min(near[i], apart(s.get(i), q));
            next = near[i] > near[next] ? i : next;
         }
      }
      for (int round = 0; round < 12; round++) {
         float[][] sum = new float[k][7];
         for (int i = 0; i < n; i++) {
            Strip q = s.get(i);
            float best = Float.MAX_VALUE;
            for (int g = 0; g < k; g++) {
               float d = sq(q.a, c[g], 0) + 0.6F * sq(q.c, c[g], 3);
               if (d < best) {
                  best = d;
                  of[i] = g;
               }
            }
            for (int a = 0; a < 3; a++) {
               sum[of[i]][a] += q.a[a];
               sum[of[i]][a + 3] += q.c[a];
            }
            sum[of[i]][6]++;
         }
         for (int g = 0; g < k; g++) {
            for (int a = 0; a < 6 && sum[g][6] > 0F; a++) {
               c[g][a] = sum[g][a] / sum[g][6];
            }
         }
      }
      int[] count = new int[k];
      for (int g : of) {
         count[g]++;
      }
      for (int g = 0; g < k; g++) { // (an empty one takes a strip of the fullest)
         if (count[g] == 0) {
            int most = 0;
            for (int h = 0; h < k; h++) {
               most = count[h] > count[most] ? h : most;
            }
            for (int i = 0; i < n; i++) {
               if (of[i] == most) {
                  of[i] = g;
                  count[g]++;
                  count[most]--;
                  break;
               }
            }
         }
      }
      return of;
   }

   /** Joins the groups whose hair lies within a bundle's width of each other: the shorter's longest strand all along beside the longer's. The nearest first; their new number. */
   private static int bundles(List<Strip> s, int[] of, int k, float bundle) {
      while (k > 1) {
         Strip[] line = new Strip[k];
         for (int i = 0; i < of.length; i++) {
            line[of[i]] = line[of[i]] == null || s.get(i).free > line[of[i]].free ? s.get(i) : line[of[i]];
         }
         float best = bundle;
         int one = -1, two = -1;
         for (int g = 0; g < k; g++) {
            for (int h = g + 1; h < k; h++) {
               Strip a = line[g].free < line[h].free ? line[g] : line[h], b = a == line[g] ? line[h] : line[g];
               float far = 0F;
               for (int t = 0; t <= 4 && far < best; t++) {
                  far = Math.max(far, off(point(a, a.free * t * 0.25F), b));
               }
               if (far < best) {
                  best = far;
                  one = g;
                  two = h;
               }
            }
         }
         if (one < 0) {
            break;
         }
         k--;
         for (int i = 0; i < of.length; i++) {
            of[i] = of[i] == two ? one : of[i] == k ? two : of[i];
         }
      }
      return k;
   }

   /** How far a place is from a strand's free part. */
   private static float off(float[] p, Strip s) {
      float best = Float.MAX_VALUE;
      float[] a = s.a;
      for (int t = 1; t <= 6; t++) {
         float[] b = point(s, s.free * t / 6F);
         float x = b[0] - a[0], y = b[1] - a[1], z = b[2] - a[2], u = Math.max(0F, Math.min(1F, ((p[0] - a[0]) * x + (p[1] - a[1]) * y + (p[2] - a[2]) * z) / (x * x + y * y + z * z + 1e-12F)));
         x = p[0] - a[0] - u * x;
         y = p[1] - a[1] - u * y;
         z = p[2] - a[2] - u * z;
         best = Math.min(best, x * x + y * y + z * z);
         a = b;
      }
      return (float)Math.sqrt(best);
   }

   private static float sq(float[] p, float[] c, int at) {
      float x = p[0] - c[at], y = p[1] - c[at + 1], z = p[2] - c[at + 2];
      return x * x + y * y + z * z;
   }

   /** Adds the strip's bone weights at a free length. */
   private static void weights(RealHair.Mesh m, Strip s, float at, float[] w) {
      int i = 0;
      while (i < s.arc.length - 1 && s.arc[i] < at) {
         i++;
      }
      ByteBuffer b = m.vertices().buffer;
      int v = s.rowV[i] * stride(m);
      for (int k = 0; k < 4; k++) {
         w[(int)b.getFloat(v + 40 + k * 4)] += b.getFloat(v + 24 + k * 4);
      }
   }

   private static void top(float[] w, int n, int[] bone, float[] weight, int at) {
      float sum = 0F;
      for (int k = 0; k < n; k++) {
         int best = 0;
         for (int i = 1; i < w.length; i++) {
            best = w[i] > w[best] ? i : best;
         }
         bone[at + k] = best;
         weight[at + k] = Math.max(0F, w[best]);
         sum += weight[at + k];
         w[best] = -1F;
      }
      for (int k = 0; k < n; k++) {
         weight[at + k] /= sum;
      }
   }

   /** A strip's free vertices follow its two nearest locks: the whole strip alike, so that it bends and does not shear. */
   private static void follow(Rig r, float[] length, RealHair.Mesh m, Strip s) {
      if (s.free <= 0.004F) {
         return;
      }
      int one = 0;
      float[] near = new float[r.locks];
      for (int g = 0; g < r.locks; g++) {
         near[g] = 1F / (1e-5F + square(r, length, g, s.a, 0F) + square(r, length, g, s.b, s.free * 0.5F) + square(r, length, g, s.c, s.free));
         one = near[g] > near[one] ? g : one;
      }
      Pair e = Pair.of(near, one);
      for (int i = 0; i < s.v.length; i++) {
         if (s.s[i] > 0F) {
            bind(r, length, m.vertices().buffer, s.v[i] * STRIDE, s.s[i], e);
         }
      }
   }

   /** The dark layer under the strips lies on the skull, but where the hair hangs it hangs inside it: there each of its vertices goes with the locks nearest to it. */
   private static void under(Rig r, float[] length, RealHair.Mesh m, boolean beard) {
      ByteBuffer b = m.vertices().buffer;
      float[] near = new float[r.locks], at = new float[r.locks], p = new float[3];
      for (int v = 0; v < m.vertices().numVertices && !beard; v++) {
         if (!cap(b, v)) {
            continue;
         }
         for (int a = 0; a < 3; a++) {
            p[a] = b.getFloat(v * STRIDE + a * 4);
         }
         float off = capsule(p[0], p[1], p[2], BODY[0]), free = Math.min(Math.max(EQUATOR - p[1], off - STAND), off - 0.004F) / 0.02F;
         if (free <= 0F) {
            continue;
         }
         int one = beside(r, length, p, near, at);
         Pair e = Pair.of(near, one);
         float s = (at[e.one] * e.share + (e.two < 0 ? 0F : at[e.two] * (1F - e.share))) * Math.min(1F, free);
         if (s > 0F) {
            bind(r, length, b, v * STRIDE, s, e);
         }
      }
   }

   /** For every lock how near a place is to it (one over the square) and how far along it; the nearest one. */
   private static int beside(Rig r, float[] length, float[] p, float[] near, float[] at) {
      int one = 0;
      for (int g = 0; g < r.locks; g++) {
         float best = Float.MAX_VALUE;
         for (int j = 0; j < r.joints - 1; j++) {
            int k = (g * r.joints + j) * 3;
            float x = r.rest[k + 3] - r.rest[k], y = r.rest[k + 4] - r.rest[k + 1], z = r.rest[k + 5] - r.rest[k + 2];
            float t = Math.max(0F, Math.min(1F, ((p[0] - r.rest[k]) * x + (p[1] - r.rest[k + 1]) * y + (p[2] - r.rest[k + 2]) * z) / (x * x + y * y + z * z + 1e-9F)));
            float dx = p[0] - r.rest[k] - t * x, dy = p[1] - r.rest[k + 1] - t * y, dz = p[2] - r.rest[k + 2] - t * z, d = dx * dx + dy * dy + dz * dz;
            if (d < best) {
               best = d;
               at[g] = (j + t) * length[g] / (r.joints - 1);
            }
         }
         near[g] = 1F / (1e-5F + best);
         one = near[g] > near[one] ? g : one;
      }
      return one;
   }

   /** The two nearest locks and the first one's share; it changes without a step where another becomes the second. */
   private record Pair(int one, int two, float share) {
      static Pair of(float[] near, int one) {
         int two = -1;
         float third = 0F;
         for (int g = 0; g < near.length; g++) {
            if (g != one && (two < 0 || near[g] > near[two])) {
               two = g;
            }
         }
         for (int g = 0; g < near.length; g++) {
            third = g != one && g != two ? Math.max(third, near[g]) : third;
         }
         float a = near[one] - third * 0.999F, b = two < 0 ? 0F : near[two] - third * 0.999F;
         return new Pair(one, two, a / (a + b));
      }
   }

   /** A vertex (at byte v) goes with two locks, s along them; the root's share stays with the bones it had. */
   private static void bind(Rig r, float[] length, ByteBuffer d, int v, float s, Pair e) {
      int moving = r.joints - 1, chains = 0;
      float[] w = new float[SLOTS], mine = new float[4];
      int[] bone = new int[4];
      float kept = 0F;
      for (int q = 0; q < 2; q++) {
         int g = q == 0 ? e.one : e.two;
         float part = q == 0 ? e.share : 1F - e.share;
         if (part <= 0.004F) {
            continue;
         }
         float t = Math.min(moving, s / length[g] * moving);
         int j = Math.min(moving - 1, (int)t);
         float f = t - j;
         if (j == 0) {
            kept += part * (1F - f);
         } else {
            w[r.slot[g * r.joints + j]] += part * (1F - f);
            chains++;
         }
         w[r.slot[g * r.joints + j + 1]] += part * f;
         chains++;
      }
      if (kept > 0F && chains < 4) {
         int n = 4 - chains;
         float[] own = new float[SLOTS], ow = new float[n];
         int[] ob = new int[n];
         for (int k = 0; k < 4; k++) {
            own[(int)d.getFloat(v + 40 + k * 4)] += d.getFloat(v + 24 + k * 4);
         }
         top(own, n, ob, ow, 0);
         for (int k = 0; k < n; k++) {
            w[ob[k]] += kept * ow[k];
         }
      }
      top(w, 4, bone, mine, 0);
      for (int k = 0; k < 4; k++) {
         d.putFloat(v + 24 + k * 4, mine[k]);
         d.putFloat(v + 40 + k * 4, bone[k]);
      }
   }

   private static float square(Rig r, float[] length, int g, float[] p, float s) {
      float t = Math.min(r.joints - 1, s / length[g] * (r.joints - 1)), sum = 0F;
      int j = Math.min(r.joints - 2, (int)t), k = (g * r.joints + j) * 3;
      for (int a = 0; a < 3; a++) {
         float d = p[a] - (r.rest[k + a] + (r.rest[k + 3 + a] - r.rest[k + a]) * (t - j));
         sum += d * d;
      }
      return sum;
   }

   // ------------------------------------------------------------------------------------------------------------ a frame

   /**
    * A hair about to be drawn as strips: its joints a frame further, written into its own palette. False = this palette cannot take them (the hair stays the game's mesh this frame).
    * @param c the character in the world, null on the character screen and in portraits
    * @param still a kept picture, or the physics are off: the hair as it was combed
    */
   static boolean apply(zombie.core.skinnedmodel.advancedanimation.AnimatedModel.AnimatedModelInstanceRenderData d, Rig r, IsoGameCharacter c, boolean still, boolean world) {
      FloatBuffer p = d.matrixPalette;
      if (p == null || p.position() != 0 || p.limit() < r.need * 16 || p.capacity() < r.top * 16) {
         return false;
      }
      p.limit(Math.max(p.limit(), r.top * 16));
      State s = d.modelInstance.pzoptHairState;
      if (s == null || s.rig != r) {
         s = d.modelInstance.pzoptHairState = new State(r);
      }
      if (still) {
         s.last = -1.0;
         Arrays.fill(s.off, 0F);
         step(s, p, 0F, 0F, 0F, 0F, 0F);
         return true;
      }
      boolean seated = c != null && c.getVehicle() != null; // (a seat's own transform is not the walking one: only the head's own movement counts)
      float angle = seated || d.modelInstance.animPlayer == null ? 0F : d.modelInstance.animPlayer.getRenderedAngle();
      int frame = IsoCamera.frameState.frameCount;
      if (world && s.frame == frame && s.last >= 0.0) { // the second list of the same frame, or another player's view
         step(s, p, 0F, angle, 0F, 0F, 0F);
         return true;
      }
      s.frame = frame;
      double now = world ? Air.time : System.nanoTime() * 1e-9;
      float dt = s.last < 0.0 ? -1F : (float)(now - s.last), x = c == null ? 0F : c.getX(), y = c == null ? 0F : c.getY(), z = c == null ? 0F : c.getZ();
      s.last = now;
      if (Math.abs(now - s.packLooked) > 0.5) {
         s.packLooked = now;
         s.pack = pack(d.modelInstance.parent);
      }
      float mx = 0F, my = 0F, mz = 0F;
      s.wind[3] = 0F;
      s.wet = world && c != null && c.pzoptLiquid instanceof LiquidBody.State w && LiquidBody.on() ? w.soak : 0F;
      if (world && c != null && !seated) {
         mx = (x - s.x) / UNIT;
         my = (z - s.z) * Liquid.LEVEL / UNIT;
         mz = (y - s.y) / UNIT;
         if (Math.abs(mx) + Math.abs(mz) + Math.abs(my) > 1F) { // put somewhere else
            mx = my = mz = 0F;
         }
         IsoGridSquare q = c.getCurrentSquare();
         if (q != s.square || now - s.looked > 0.5) { // (a door may have opened)
            s.square = q;
            s.looked = now;
            s.shelter = Air.shelter(q, x, y);
         }
         s.wind[0] = x;
         s.wind[1] = y;
         s.wind[2] = 0F;
         s.wind[3] = s.shelter;
      }
      s.x = x;
      s.y = y;
      s.z = z;
      step(s, p, dt, angle, mx, my, mz);
      return true;
   }

   private static final String[] PACKS = {"schoolbag", "alice_pack", "hikingbag", "hydrationbackpack", "duffelbag", "slingbag", "riflecase"};

   /** Does the body this hair is on wear something on its back (the worn models are m_... and f_...)? The hair under it is held. */
   private static boolean pack(zombie.core.skinnedmodel.model.ModelInstance body) {
      for (int i = 0; body != null && i < body.sub.size(); i++) {
         zombie.core.skinnedmodel.model.ModelInstance m = body.sub.get(i);
         String n = m == null || m.model == null ? null : m.model.name;
         if (n == null || !n.regionMatches(true, 0, "skinned", 0, 7) && n.toLowerCase(java.util.Locale.ROOT).indexOf("backpacks") < 0) {
            continue;
         }
         n = n.toLowerCase(java.util.Locale.ROOT);
         if (n.contains("backpacks") && !n.contains("hand")) {
            for (String p : PACKS) {
               if (n.contains(p)) {
                  return true;
               }
            }
         }
      }
      return false;
   }

   /** Game thread: the tip of one of a character's locks, metres round it (x, y, up), for a drop to fall from. False: no long hair, or not seen lately. */
   static boolean tip(IsoGameCharacter c, float pick, float[] o) {
      zombie.core.skinnedmodel.model.ModelInstance m = Near.model(c);
      for (int i = 0; m != null && i < m.sub.size(); i++) {
         State s = m.sub.get(i).pzoptHairState;
         if (s != null && s.last >= 0.0 && Air.time - s.last < 0.2 && s.rig.joints > 2) {
            int k = ((int)(pick * s.rig.locks * 0.999F) + 1) * s.rig.joints * 3 - 3;
            o[0] = (s.at[k] + s.off[k]) * UNIT;
            o[1] = (s.at[k + 2] + s.off[k + 2]) * UNIT;
            o[2] = (s.at[k + 1] + s.off[k + 1]) * UNIT;
            tips++;
            return true;
         }
      }
      return false;
   }

   static long tips; // drops that fell from hair

   /** Dev (hair_rig_free): how far the tips of a character's locks are from where they hang at rest (mean, metres), how wet they are, the wind on them (m/s). */
   static boolean lean(IsoGameCharacter c, float[] o) {
      zombie.core.skinnedmodel.model.ModelInstance m = Near.model(c);
      for (int i = 0; m != null && i < m.sub.size(); i++) {
         State s = m.sub.get(i).pzoptHairState;
         if (s != null && s.last >= 0.0 && s.rig.joints > 2) {
            float d = 0F;
            for (int l = 1; l <= s.rig.locks; l++) {
               int k = l * s.rig.joints * 3 - 3;
               d += (float)Math.sqrt(s.off[k] * s.off[k] + s.off[k + 1] * s.off[k + 1] + s.off[k + 2] * s.off[k + 2]);
            }
            o[0] = d / s.rig.locks * UNIT;
            o[1] = s.wet;
            float[] w = new float[3];
            if (s.wind[3] > 0F) {
               Air.at(s.wind[0], s.wind[1], s.wind[2] + 1.6F, s.wind[3], w);
            }
            o[2] = (float)Math.sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2]);
            return true;
         }
      }
      return false;
   }

   /** (A class of its own: the tests run without the game's characters.) */
   private static final class Near {
      static zombie.core.skinnedmodel.model.ModelInstance model(IsoGameCharacter c) {
         return c.getModelInstance();
      }
   }

   /**
    * One frame. The joints are moved in the world's directions round the character (x and z along the squares, y up), the palette is the model's: x' = -x cos - z sin, z' = -x sin + z cos,
    * its own inverse. dt < 0 = the first frame: the hair starts at rest where it is; 0 = nothing moves, the palette is written as the hair stands.
    */
   static void step(State s, FloatBuffer p, float dt, float angle, float mx, float my, float mz) {
      Rig r = s.rig;
      int n = r.slot.length, joints = r.joints;
      float sin = (float)Math.sin(angle), cos = (float)Math.cos(angle);
      float[] at = s.at, off = s.off, speed = s.speed, from = s.from, head = s.head, base = s.base;
      System.arraycopy(at, 0, from, 0, n * 3);
      for (int k = 0; k < n; k++) {
         int b = k * 12;
         for (int a = 0; a < 12; a++) {
            base[b + a] = 0F;
         }
         for (int q = k * 3; q < k * 3 + 3; q++) {
            float w = r.weight[q];
            if (w > 0F) {
               int m = r.bone[q] * 16;
               for (int a = 0; a < 12; a++) {
                  base[b + a] += w * p.get(m + a);
               }
            }
         }
         float x = r.rest[k * 3], y = r.rest[k * 3 + 1], z = r.rest[k * 3 + 2];
         float px = base[b] * x + base[b + 1] * y + base[b + 2] * z + base[b + 3], pz = base[b + 8] * x + base[b + 9] * y + base[b + 10] * z + base[b + 11];
         at[k * 3] = -px * cos - pz * sin;
         at[k * 3 + 1] = base[b + 4] * x + base[b + 5] * y + base[b + 6] * z + base[b + 7];
         at[k * 3 + 2] = -px * sin + pz * cos;
      }
      if (dt < 0F || dt > FORGET) {
         Arrays.fill(off, 0F);
         Arrays.fill(speed, 0F);
         Arrays.fill(head, 0F);
         Arrays.fill(s.way, 0F);
      } else if (dt > 0F) {
         move(s, p, dt, sin, cos, mx, my, mz);
      }
      for (int g = 0; g < n; g += joints) {
         for (int j = 1; j < joints; j++) {
            int k = g + j, i = k * 3, b = k * 12;
            // from the lock's direction as animated to its direction now, both the mean of the pieces before and after the joint
            float ax = 0F, ay = 0F, az = 0F, bx = 0F, by = 0F, bz = 0F;
            for (int e = k; e <= k + 1 && e < g + joints; e++) {
               int o = e * 3;
               float dx = at[o] - at[o - 3], dy = at[o + 1] - at[o - 2], dz = at[o + 2] - at[o - 1], l = 1F / (float)Math.sqrt(dx * dx + dy * dy + dz * dz + 1e-12F);
               ax += dx * l;
               ay += dy * l;
               az += dz * l;
               dx += off[o] - off[o - 3];
               dy += off[o + 1] - off[o - 2];
               dz += off[o + 2] - off[o - 1];
               l = 1F / (float)Math.sqrt(dx * dx + dy * dy + dz * dz + 1e-12F);
               bx += dx * l;
               by += dy * l;
               bz += dz * l;
            }
            float l = 1F / (float)Math.sqrt(ax * ax + ay * ay + az * az + 1e-12F), h = 1F / (float)Math.sqrt(bx * bx + by * by + bz * bz + 1e-12F);
            float a0 = (-ax * cos - az * sin) * l, a1 = ay * l, a2 = (-ax * sin + az * cos) * l, b0 = (-bx * cos - bz * sin) * h, b1 = by * h, b2 = (-bx * sin + bz * cos) * h;
            float v0 = a1 * b2 - a2 * b1, v1 = a2 * b0 - a0 * b2, v2 = a0 * b1 - a1 * b0, c = a0 * b0 + a1 * b1 + a2 * b2, f = 1F / Math.max(0.05F, 1F + c);
            float q00 = c + f * v0 * v0, q01 = f * v0 * v1 - v2, q02 = f * v0 * v2 + v1, q10 = f * v0 * v1 + v2, q11 = c + f * v1 * v1, q12 = f * v1 * v2 - v0, q20 = f * v0 * v2 - v1,
               q21 = f * v1 * v2 + v0, q22 = c + f * v2 * v2;
            float wxx = at[i] + off[i], wzz = at[i + 2] + off[i + 2], x = -wxx * cos - wzz * sin, y = at[i + 1] + off[i + 1], z = -wxx * sin + wzz * cos;
            float r0 = r.rest[i], r1 = r.rest[i + 1], r2 = r.rest[i + 2];
            int m = r.slot[k] * 16;
            row(p, m, q00, q01, q02, base, b, r0, r1, r2, x);
            row(p, m + 4, q10, q11, q12, base, b, r0, r1, r2, y);
            row(p, m + 8, q20, q21, q22, base, b, r0, r1, r2, z);
            p.put(m + 12, 0F).put(m + 13, 0F).put(m + 14, 0F).put(m + 15, 1F);
         }
      }
   }

   /** A row of the joint's matrix: turned by q, the rest place r going to t. */
   private static void row(FloatBuffer p, int m, float q0, float q1, float q2, float[] base, int b, float r0, float r1, float r2, float t) {
      float x = q0 * base[b] + q1 * base[b + 4] + q2 * base[b + 8], y = q0 * base[b + 1] + q1 * base[b + 5] + q2 * base[b + 9], z = q0 * base[b + 2] + q1 * base[b + 6] + q2 * base[b + 10];
      p.put(m, x).put(m + 1, y).put(m + 2, z).put(m + 3, t - x * r0 - y * r1 - z * r2);
   }

   private static final ThreadLocal<float[]> AT = ThreadLocal.withInitial(() -> new float[3]);

   private static void move(State s, FloatBuffer p, float dt, float sin, float cos, float mx, float my, float mz) {
      Rig r = s.rig;
      int n = r.slot.length, joints = r.joints;
      float[] at = s.at, off = s.off, speed = s.speed, from = s.from, head = s.head, base = s.base, held = s.held;
      float[] cap = new float[BODY.length * 7]; // the capsules now: two ends and the radius
      for (int c = 0; c < BODY.length; c++) {
         for (int e = 0; e < 2; e++) {
            int m = r.body[c * 2 + e] * 16;
            int o = (c * 2 + e) * 3;
            float x = r.ends[o], y = r.ends[o + 1], z = r.ends[o + 2];
            float px = p.get(m) * x + p.get(m + 1) * y + p.get(m + 2) * z + p.get(m + 3), pz = p.get(m + 8) * x + p.get(m + 9) * y + p.get(m + 10) * z + p.get(m + 11);
            cap[c * 7 + e * 3] = -px * cos - pz * sin;
            cap[c * 7 + e * 3 + 1] = p.get(m + 4) * x + p.get(m + 5) * y + p.get(m + 6) * z + p.get(m + 7);
            cap[c * 7 + e * 3 + 2] = -px * sin + pz * cos;
         }
         cap[c * 7 + 6] = (Float)BODY[c][8];
      }
      float used = Math.min(dt, LONGEST), blend = 1F - (float)Math.exp(-dt / SMOOTH);
      int steps = Math.max(1, (int)Math.ceil(used / STEP));
      float h = used / steps;
      float[] push = new float[n * 3];
      for (int k = 0; k < n; k++) {
         int i = k * 3;
         float vx = (at[i] - from[i] + mx * JOLT) / dt, vy = (at[i + 1] - from[i + 1] + my * JOLT) / dt, vz = (at[i + 2] - from[i + 2] + mz * JOLT) / dt, v = (float)Math.sqrt(vx * vx + vy * vy + vz * vz);
         if (v > MAX_SPEED) {
            v = MAX_SPEED / v;
            vx *= v;
            vy *= v;
            vz *= v;
         }
         push[i] = (vx - head[i]) * blend;
         push[i + 1] = (vy - head[i + 1]) * blend;
         push[i + 2] = (vz - head[i + 2]) * blend;
      }
      float[] way = s.way;
      float rest = (1F - JOLT) / dt, wmx = mx * rest, wmy = my * rest, wmz = mz * rest, wm = (float)Math.sqrt(wmx * wmx + wmy * wmy + wmz * wmz), wl = wm > MAX_SPEED ? MAX_SPEED / wm : 1F;
      way[0] += (wmx * wl - way[0]) * blend;
      way[1] += (wmy * wl - way[1]) * blend;
      way[2] += (wmz * wl - way[2]) * blend;
      float[] air3 = new float[n]; // the wind at each lock, units a second along the world's x, up, z
      for (int g = 0; g < n && s.wind[3] > 0F; g += joints) {
         int i = (g + joints / 2) * 3;
         Air.at(s.wind[0] + (at[i] + off[i]) * UNIT, s.wind[1] + (at[i + 2] + off[i + 2]) * UNIT, s.wind[2] + (at[i + 1] + off[i + 1]) * UNIT, s.wind[3], AT.get());
         float[] w = AT.get();
         air3[g] = w[0] / UNIT;
         air3[g + 1] = w[2] / UNIT;
         air3[g + 2] = w[1] / UNIT;
      }
      // rain: the lock carries its own weight in water again, its hairs lie together (a smaller face to the air), the water between them slows it and holds it to the skin
      float wet = s.wet, light = 1F / (1F + wet), take = AIR * light * (1F - 0.5F * wet), slow = 1F + wet, cling = (float)Math.exp(-h * 25F * wet);
      for (int q = 0; q < steps; q++) {
         float part = 1F / steps;
         for (int g = 0; g < n; g += joints) {
            float ux = air3[g], uy = air3[g + 1], uz = air3[g + 2];
            for (int a = 0; a < 3; a++) {
               head[g * 3 + a] += push[g * 3 + a] * part;
            }
            for (int j = 1; j < joints; j++) {
               int k = g + j, i = k * 3, b = k * 12;
               for (int a = 0; a < 3; a++) {
                  head[i + a] += push[i + a] * part;
               }
               // the weight that combed the style went down the head; what is felt is how far the head is from upright
               float u0 = r.up[0], u1 = r.up[1], u2 = r.up[2], dn0 = base[b] * u0 + base[b + 1] * u1 + base[b + 2] * u2, dn1 = base[b + 4] * u0 + base[b + 5] * u1 + base[b + 6] * u2, dn2 = base[b + 8] * u0 + base[b + 9] * u1 + base[b + 10] * u2; // the animated up
               float gx = G * (-dn0 * cos - dn2 * sin), gy = G * (dn1 - 1F), gz = G * (-dn0 * sin + dn2 * cos);
               float vx = way[0] + head[i] + speed[i], vy = way[1] + head[i + 1] + speed[i + 1], vz = way[2] + head[i + 2] + speed[i + 2]; // LiquidGlsl.blow, for a lock
               float rx = ux - vx, ry = uy - vy, rz = uz - vz, air = take * h * (float)Math.sqrt(rx * rx + ry * ry + rz * rz), still = 1F / (1F + air) - 1F, along = 1F - 1F / (1F + air * Air.TAKE);
               float bent = 1F + r.firm[k] * (off[i] * off[i] + off[i + 1] * off[i + 1] + off[i + 2] * off[i + 2]), stiff = (r.hang[k] + (r.stiff[k] - r.hang[k]) * light) * bent, hold = 1F / (1F + h * r.damp[k] * slow);
               speed[i] = (speed[i] - push[i] * part + vx * still + ux * along + h * (gx - stiff * off[i])) * hold;
               speed[i + 1] = (speed[i + 1] - push[i + 1] * part + vy * still + uy * along + h * (gy - stiff * off[i + 1])) * hold;
               speed[i + 2] = (speed[i + 2] - push[i + 2] * part + vz * still + uz * along + h * (gz - stiff * off[i + 2])) * hold;
               float pin = s.pack ? r.under[k] : 0F;
               for (int e = k * 2; e < k * 2 + 2; e++) {
                  if (r.beside[e] >= 0) {
                     int o = r.beside[e] * 3;
                     float hh = r.hold[e] * slow * h;
                     speed[i] += hh * (off[o] - off[i]);
                     speed[i + 1] += hh * (off[o + 1] - off[i + 1]);
                     speed[i + 2] += hh * (off[o + 2] - off[i + 2]);
                  }
               }
               float x = at[i] + off[i] + h * speed[i], y = at[i + 1] + off[i + 1] + h * speed[i + 1], z = at[i + 2] + off[i + 2] + h * speed[i + 2];
               if (pin > 0F) { // between the pack and the back
                  pin = 1F - 0.5F * pin;
                  x = at[i] + (x - at[i]) * pin;
                  y = at[i + 1] + (y - at[i + 1]) * pin;
                  z = at[i + 2] + (z - at[i + 2]) * pin;
                  speed[i] *= pin;
                  speed[i + 1] *= pin;
                  speed[i + 2] *= pin;
               }
               boolean touch = false;
               for (int c = 0; c < cap.length; c += 7) {
                  float ex = cap[c + 3] - cap[c], ey = cap[c + 4] - cap[c + 1], ez = cap[c + 5] - cap[c + 2], ll = 1F / (ex * ex + ey * ey + ez * ez + 1e-9F), rad = cap[c + 6] + r.thick[k];
                  float t = Math.max(0F, Math.min(1F, ((x - cap[c]) * ex + (y - cap[c + 1]) * ey + (z - cap[c + 2]) * ez) * ll));
                  float nx = x - cap[c] - t * ex, ny = y - cap[c + 1] - t * ey, nz = z - cap[c + 2] - t * ez, d2 = nx * nx + ny * ny + nz * nz;
                  if (d2 < rad * rad) { // inside: out again, but never farther than the style itself lies
                     float t2 = Math.max(0F, Math.min(1F, ((at[i] - cap[c]) * ex + (at[i + 1] - cap[c + 1]) * ey + (at[i + 2] - cap[c + 2]) * ez) * ll));
                     float mx2 = at[i] - cap[c] - t2 * ex, my2 = at[i + 1] - cap[c + 1] - t2 * ey, mz2 = at[i + 2] - cap[c + 2] - t2 * ez, d = (float)Math.sqrt(d2) + 1e-6F;
                     float least = Math.min(rad, 0.999F * (float)Math.sqrt(mx2 * mx2 + my2 * my2 + mz2 * mz2));
                     if (held[k] > CAUGHT) { // it slips through
                        least *= Math.max(0F, 1F - (held[k] - CAUGHT) * 2F);
                        held[k] = Math.min(1F, held[k] + h);
                     } else if (d < least + 0.004F && s.home(k, gx + (vx * still + ux * along) / h, gy + (vy * still + uy * along) / h, gz + (vz * still + uz * along) / h, stiff)) {
                        held[k] += h;
                     }
                     touch = true;
                     if (d < least) {
                        float in = 1F / d, o = (least - d) * in, vn = (speed[i] * nx + speed[i + 1] * ny + speed[i + 2] * nz) * in * in;
                        x += nx * o;
                        y += ny * o;
                        z += nz * o;
                        if (vn < 0F) {
                           speed[i] -= vn * nx;
                           speed[i + 1] -= vn * ny;
                           speed[i + 2] -= vn * nz;
                        }
                        speed[i] *= cling;
                        speed[i + 1] *= cling;
                        speed[i + 2] *= cling;
                     }
                  }
               }
               if (!touch) {
                  held[k] = 0F;
               }
               // as long as the animated piece is
               float px = at[i - 3] + off[i - 3], py = at[i - 2] + off[i - 2], pz = at[i - 1] + off[i - 1], lx = at[i] - at[i - 3], ly = at[i + 1] - at[i - 2], lz = at[i + 2] - at[i - 1];
               float dx = x - px, dy = y - py, dz = z - pz, l = (float)Math.sqrt(lx * lx + ly * ly + lz * lz) / (float)Math.sqrt(dx * dx + dy * dy + dz * dz + 1e-12F);
               off[i] = px + dx * l - at[i];
               off[i + 1] = py + dy * l - at[i + 1];
               off[i + 2] = pz + dz * l - at[i + 2];
               float inv = 1F / (dx * dx + dy * dy + dz * dz + 1e-12F);
               float vr = ((speed[i] - speed[i - 3]) * dx + (speed[i + 1] - speed[i - 2]) * dy + (speed[i + 2] - speed[i - 1]) * dz) * inv;
               speed[i] -= vr * dx;
               speed[i + 1] -= vr * dy;
               speed[i + 2] -= vr * dz;
            }
         }
      }
      float worst = 0F;
      for (int i = 0; i < n * 3; i++) {
         worst = Math.max(worst, Math.abs(off[i]));
         if (!(Math.abs(off[i]) < 3F) || !(Math.abs(speed[i]) < 200F)) { // a broken pose: anew
            Arrays.fill(off, 0F);
            Arrays.fill(speed, 0F);
            Arrays.fill(head, 0F);
            break;
         }
      }
      s.worst = Math.max(s.worst, worst);
   }
}
