package pzopt;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * {@code ragdollPile}, the maths: contacts between bodies, which the game's physics library does not have. Every ragdoll is in collision group 8 with mask 7
 * there, so no ragdoll ever meets another, no function changes the mask, and corpses are not in its world at all. Here every body is eleven capsules; before each
 * step of the library the touching ones get the impulses that keep them apart and rub on each other, and the library does the rest (joints, floor, walls, cars).
 *
 * <p>Pure arithmetic, no game class: tools/ragdollrig/PileRest runs it against the library offline. Bodies: 11 x (position, quaternion xyzw), metres, y up. The game
 * side is {@link RagdollHeap}.
 */
public final class RagdollPile {
   public static final int PARTS = 11, PELVIS = 0, SPINE = 1;
   /** kg by RagdollBodyPart: the shares of ragdoll_bodypartinfo.txt of the game's 70 kg. */
   static final float[] MASS = {10.37F, 21.78F, 5.76F, 7.79F, 4.5F, 7.79F, 4.5F, 2.15F, 1.61F, 2.15F, 1.61F};
   /**
    * The capsules: from LOW to HIGH on the body's own long axis (y), and the radius. Joint to joint, as the character is drawn: the library's own thigh
    * ends 8 cm above the knee.
    */
   static final float[] LOW = {-0.13F, -0.09F, 0F, -0.26F, -0.26F, -0.26F, -0.26F, -0.05F, -0.05F, -0.05F, -0.05F};
   static final float[] HIGH = {0.06F, 0.06F, 0F, 0.06F, 0.06F, 0.06F, 0.06F, 0.15F, 0.2F, 0.15F, 0.2F};
   static final float[] RADIUS = {0.09F, 0.11F, 0.1F, 0.065F, 0.055F, 0.065F, 0.055F, 0.05F, 0.045F, 0.05F, 0.045F};

   /** Tunables; the defaults are the shipped ones. */
   public static float friction = 1F;
   public static float slop = 0.01F;       // m two capsules may overlap without being pushed
   public static float stiff = 0.15F;      // share of the overlap taken back a step
   public static float apart = 0.6F;       // m/s at most that overlapping bodies are pushed apart at
   public static float margin = 0.02F;     // m of air from which a contact is foreseen
   public static float learn = 0.7F;       // how much of what the joints and the floor did to a part in the last step is expected again
   public static float lower = 0.85F;      // how far the lower one of two bodies counts as held by what it lies on
   public static float strongest = 4F;     // m/s a part may get in one step
   public static float wakes = 1.5F;       // m/s at which a body that hits a sleeping one wakes it
   public static float shock = 1F;         // m/s a contact may give above the speed its parts meet at: several at once must not shoot a limb away
   public static float restSpeed = 0.12F, restAfter = 0.4F; // m/s, s: from then on a body that lies on others stays as it is
   public static float calm = 25F;         // 1/s, how fast a slow body in the pile loses its speed: flesh does not flow
   public static float calmBelow = 0.8F;   // m/s, from which on it does
   public static float calmTurn = 25F;     // 1/s, the same for the turning of its parts
   public static float deep = 0.4F;        // share of two capsules' radii they may be in each other ...
   public static int patience = 40;        // ... for this many steps: limbs knotted into each other are let go until they are out
   public static int rounds = 8, most = 800; // solver rounds, up to so many contacts; fewer beyond
   public static int cap = 2400;           // contacts a step at most: a crowd blown up on one square
   public static float trust = 1F;         // weight of the newest speed: at the game's own physics origin places come in steps of 8 mm, there a single one says little
   private static final float G = 9.81F, MASS_OF_LENGTH = 1F / 12F;

   /** One body in the pile. */
   public static final class Body {
      /** The eleven bodies now. */
      public final float[] b = new float[PARTS * 7];
      /** Nothing moves it: a corpse, a ragdoll the library has put to sleep. */
      public boolean fixed;
      /** What to hand to the library: an impulse (N s) and an angular impulse about the part's centre, 3 floats a part; only with {@link #pushed}. */
      public final float[] impulse = new float[PARTS * 3], turn = new float[PARTS * 3];
      public boolean pushed;
      /** An angular impulse without a push, 3 floats a part; only with {@link #braked}. */
      public final float[] brake = new float[PARTS * 3];
      public boolean braked;
      /** Not in this step: the game has just pushed it and it must not be read before the library has stepped. */
      public boolean out;
      /** Height no body is held up at, m: a pile does not reach the next floor. */
      public float top = Float.MAX_VALUE;
      /** A moving body hit this fixed one hard. */
      public boolean struck;
      /** Whatever the game side needs to know it by. */
      public Object owner;
      public int id;
      private final float[] was = new float[PARTS * 7], v = new float[PARTS * 3], w = new float[PARTS * 3], ext = new float[PARTS * 3], vs = new float[PARTS * 3], ws = new float[PARTS * 3];
      private final float[] ax = new float[PARTS * 3], end = new float[PARTS * 6];
      private final float[] box = new float[6];
      private final float[] drift = new float[3];
      private float quiet;
      private boolean seen, moved, guessed;
      private int serial, slot;

      /** Whether it touched another body in the last step. */
      public boolean touching() {
         return this.moved;
      }

      /** Speed of a part, m/s, as of the last {@link RagdollPile#place}. */
      public float speed(int p) {
         return (float)Math.sqrt(this.v[p * 3] * this.v[p * 3] + this.v[p * 3 + 1] * this.v[p * 3 + 1] + this.v[p * 3 + 2] * this.v[p * 3 + 2]);
      }

      /** Turning speed of a part, rad/s. */
      public float spin(int p) {
         return (float)Math.sqrt(this.w[p * 3] * this.w[p * 3] + this.w[p * 3 + 1] * this.w[p * 3 + 1] + this.w[p * 3 + 2] * this.w[p * 3 + 2]);
      }

      /** Speed of the whole body, m/s: the mean of its parts by mass. */
      public float mean() {
         float s = 0F;
         for (int p = 0; p < PARTS; p++) {
            s += this.speed(p) * MASS[p] / 70F;
         }
         return s;
      }

      /** Whether it has come to rest on or against others: the middle of its mass hardly moves for a while. Once a step, {@code dt} after the last call. */
      public boolean rested(float dt) {
         float k = Math.min(1F, dt / 0.15F), s = 0F;
         for (int j = 0; j < 3; j++) {
            float v = 0F;
            for (int p = 0; p < PARTS; p++) {
               v += this.v[p * 3 + j] * MASS[p] / 70F;
            }
            this.drift[j] += (v - this.drift[j]) * k;
            s += this.drift[j] * this.drift[j];
         }
         this.quiet = this.moved && s < restSpeed * restSpeed && this.mean() < 3F * restSpeed ? this.quiet + dt : 0F;
         return this.quiet >= restAfter;
      }

      /** Its number in the pile, the older the lower. */
      public int serialOf() {
         return this.serial;
      }

      /** The speeds are unknown: the next place starts anew. */
      public void forget() {
         this.seen = false;
         this.quiet = 0F;
      }

      /** Lowest point of the capsules, m. */
      public float low() {
         return this.box[1];
      }

      public float high() {
         return this.box[4];
      }

      /** Whether the boxes round two bodies are within {@code m}. */
      public boolean near(Body b, float m) {
         return RagdollPile.near(this, b, m);
      }
   }

   /** What two bodies remember of each other between steps. */
   private static final class Pair {
      long key;
      int stamp;
      final float[] n = new float[PARTS * PARTS * 3];
      final int[] at = new int[PARTS * PARTS];
      final short[] knot = new short[PARTS * PARTS];
   }

   private final ArrayList<Body> bodies = new ArrayList<>();
   private Pair[] table = new Pair[64];
   private int pairs, step, serials;
   // contacts of this step
   private int n;
   private Body[] ca = new Body[64], cb = new Body[64];
   private int[] pa = new int[64], pb = new int[64];
   private float[] f = new float[64 * F];
   private static final int F = 22; // normal 0-2, arms a 3-5 b 6-8, bias 9, mass n 10, jn 11, jt 12-14, most it may be 15, share of a 16, of b 17, overlap 18
   private final float[] pt = new float[8];
   /** Of the last step, for the rig and the harness. */
   public int tests, contacts, knots;
   public float deepest;

   public Body add() {
      Body b = new Body();
      b.serial = ++this.serials;
      this.bodies.add(b);
      return b;
   }

   public void remove(Body b) {
      this.bodies.remove(b);
   }

   public int size() {
      return this.bodies.size();
   }

   public ArrayList<Body> bodies() {
      return this.bodies;
   }

   /** New places are in {@code b.b}, {@code dt} after the last ones. */
   public static void place(Body b, float dt) {
      float[] p = b.b, q = b.was;
      if (b.fixed || !b.seen || !(dt > 0F)) {
         Arrays.fill(b.v, 0F);
         Arrays.fill(b.w, 0F);
         Arrays.fill(b.ext, 0F);
         if (!b.fixed) {
            for (int i = 0; i < PARTS; i++) {
               b.ext[i * 3 + 1] = -G * 0.01F;
            }
         }
         b.seen = !b.fixed;
      } else {
         float k = 1F / dt;
         for (int i = 0; i < PARTS; i++) {
            int o = i * 7, c = i * 3;
            for (int j = 0; j < 3; j++) {
               float v = b.v[c + j] + ((p[o + j] - q[o + j]) * k - b.v[c + j]) * trust, push = b.pushed ? b.impulse[c + j] / MASS[i] : 0F;
               float e = v - b.v[c + j] - push, g = j == 1 ? -G * dt : 0F;
               e = Math.max(g - 1F, Math.min(g + 1F, e));
               b.ext[c + j] = b.guessed ? g : b.ext[c + j] + (e - b.ext[c + j]) * 0.5F; // after a step without a look: not known
               b.v[c + j] = v;
            }
            float x = q[o + 3], y = q[o + 4], z = q[o + 5], w = q[o + 6], X = p[o + 3], Y = p[o + 4], Z = p[o + 5], W = p[o + 6];
            float s = X * x + Y * y + Z * z + W * w < 0F ? -2F * k : 2F * k; // now x was^-1
            b.w[c] = s * (-W * x + X * w - Y * z + Z * y);
            b.w[c + 1] = s * (-W * y + X * z + Y * w - Z * x);
            b.w[c + 2] = s * (-W * z - X * y + Y * x + Z * w);
         }
      }
      System.arraycopy(p, 0, q, 0, p.length);
      b.guessed = false;
      shape(b);
   }

   /** A step without a look at the body: where it must be by now. */
   public static void predict(Body b, float dt) {
      for (int i = 0; i < PARTS; i++) {
         for (int j = 0; j < 3; j++) {
            b.v[i * 3 + j] += b.pushed ? b.impulse[i * 3 + j] / MASS[i] : 0F;
            b.b[i * 7 + j] += b.v[i * 3 + j] * dt;
         }
      }
      b.guessed = true;
      shape(b);
   }

   /** Capsules and boxes of a pose. */
   static void shape(Body b) {
      float[] p = b.b, bx = b.box;
      Arrays.fill(bx, 0, 3, Float.MAX_VALUE);
      Arrays.fill(bx, 3, 6, -Float.MAX_VALUE);
      for (int i = 0; i < PARTS; i++) {
         int o = i * 7;
         float x = p[o + 3], y = p[o + 4], z = p[o + 5], w = p[o + 6];
         float ux = 2F * (x * y - w * z), uy = 1F - 2F * (x * x + z * z), uz = 2F * (y * z + w * x);
         b.ax[i * 3] = ux;
         b.ax[i * 3 + 1] = uy;
         b.ax[i * 3 + 2] = uz;
         for (int e = 0; e < 2; e++) {
            float t = e == 0 ? LOW[i] : HIGH[i];
            int c = i * 6 + e * 3;
            b.end[c] = p[o] + ux * t;
            b.end[c + 1] = p[o + 1] + uy * t;
            b.end[c + 2] = p[o + 2] + uz * t;
            for (int j = 0; j < 3; j++) {
               bx[j] = Math.min(bx[j], b.end[c + j] - RADIUS[i]);
               bx[j + 3] = Math.max(bx[j + 3], b.end[c + j] + RADIUS[i]);
            }
         }
      }
   }

   private static boolean near(Body a, Body b, float m) {
      float[] p = a.box, q = b.box;
      return p[0] - m <= q[3] && q[0] - m <= p[3] && p[2] - m <= q[5] && q[2] - m <= p[5] && p[1] - m <= q[4] && q[1] - m <= p[4];
   }

   /** The contacts of the last step on one part, for the rig. */
   public String about(Body b, int p) {
      StringBuilder s = new StringBuilder(String.format("v %.2f w %.1f ", b.speed(p), b.spin(p)));
      for (int c = 0; c < this.n; c++) {
         boolean a = this.ca[c] == b && this.pa[c] == p;
         if (a || this.cb[c] == b && this.pb[c] == p) {
            int o = c * F;
            Body other = a ? this.cb[c] : this.ca[c];
            s.append(String.format(" [%d%s/%d n %.2f %.2f %.2f pen %.3f j %.2f]", other.serial, other.fixed ? "z" : "", a ? this.pb[c] : this.pa[c], this.f[o] * (a ? -1 : 1), this.f[o + 1] * (a ? -1 : 1), this.f[o + 2] * (a ? -1 : 1), this.f[o + 18], this.f[o + 11]));
         }
      }
      return s.toString();
   }

   /** Finds the contacts and the impulses for a step of {@code dt}. Every body has been placed; the result is in the bodies. */
   public void solve(float dt) {
      this.step++;
      this.n = 0;
      this.tests = this.knots = 0;
      this.deepest = 0F;
      int size = this.bodies.size();
      for (int i = 0; i < size; i++) {
         Body b = this.bodies.get(i);
         b.pushed = b.braked = b.struck = b.moved = false;
      }
      for (int i = 0; i < size; i++) {
         Body a = this.bodies.get(i);
         for (int j = i + 1; j < size; j++) {
            Body b = this.bodies.get(j);
            if (!(a.fixed && b.fixed) && !a.out && !b.out && near(a, b, margin)) {
               this.pair(a, b, dt);
            }
         }
      }
      this.contacts = this.n;
      if (this.n == 0) {
         return;
      }
      for (int i = 0; i < size; i++) {
         Body b = this.bodies.get(i);
         if (b.moved) {
            float still = b.fixed ? 0F : Math.min(1F, calm * dt) * Math.max(0F, 1F - b.mean() / calmBelow);
            float slow = b.fixed ? 0F : Math.min(1F, calmTurn * dt) * Math.max(0F, 1F - b.mean() / calmBelow);
            for (int p = 0; slow > 0F && p < PARTS; p++) {
               int o = p * 3;
               float al = (b.w[o] * b.ax[o] + b.w[o + 1] * b.ax[o + 1] + b.w[o + 2] * b.ax[o + 2]) * (1F / ROLL[p] - 1F / TIP[p]);
               for (int j = 0; j < 3; j++) {
                  b.brake[o + j] = -slow * (b.w[o + j] / TIP[p] + b.ax[o + j] * al);
               }
            }
            b.braked = slow > 0F;
            for (int p = 0; p < PARTS * 3; p++) {
               float g = p % 3 == 1 ? -G * dt : 0F, stop = -b.v[p] * still;
               b.vs[p] = b.v[p] + stop + (b.fixed ? 0F : g + (b.ext[p] * dt / 0.01F - g) * learn);
               b.ws[p] = b.w[p] * (1F - slow);
               b.impulse[p] = stop * MASS[p / 3];
               b.turn[p] = 0F;
            }
            b.pushed = still > 0F;
         }
      }
      for (int r = 0, all = this.n <= most ? rounds : Math.max(2, rounds * most / this.n); r < all; r++) {
         for (int c = 0; c < this.n; c++) {
            this.relax(c);
         }
      }
      for (int c = 0; c < this.n; c++) {
         this.hand(c);
      }
      for (int i = 0; i < size; i++) {
         Body b = this.bodies.get(i);
         for (int p = 0; b.pushed && p < PARTS; p++) {
            float x = b.impulse[p * 3], y = b.impulse[p * 3 + 1], z = b.impulse[p * 3 + 2], v = (float)Math.sqrt(x * x + y * y + z * z) / MASS[p];
            if (v > strongest) {
               for (int j = 0; j < 3; j++) {
                  b.impulse[p * 3 + j] *= strongest / v;
                  b.turn[p * 3 + j] *= strongest / v;
               }
            }
         }
      }
   }

   private Pair remembered(Body a, Body b) {
      long key = (long)a.serial << 32 | b.serial;
      int m = this.table.length - 1, h = (int)(key * 0x9E3779B97F4A7C15L >>> 40) & m;
      for (; this.table[h] != null; h = h + 1 & m) {
         if (this.table[h].key == key) {
            return this.table[h];
         }
      }
      Pair p = new Pair();
      p.key = key;
      this.table[h] = p;
      if (++this.pairs * 2 > m) {
         this.sweep();
      }
      return p;
   }

   /** Bigger table, without the pairs that have not met for a second. */
   private void sweep() {
      Pair[] old = this.table;
      int live = 0;
      for (Pair p : old) {
         live += p != null && (p.stamp == 0 || this.step - p.stamp < 100) ? 1 : 0;
      }
      int size = 64;
      while (size < live * 4) {
         size *= 2;
      }
      this.table = new Pair[size];
      this.pairs = live;
      for (Pair p : old) {
         if (p != null && (p.stamp == 0 || this.step - p.stamp < 100)) {
            int h = (int)(p.key * 0x9E3779B97F4A7C15L >>> 40) & size - 1;
            while (this.table[h] != null) {
               h = h + 1 & size - 1;
            }
            this.table[h] = p;
         }
      }
   }

   private void pair(Body a, Body b, float dt) {
      Pair mem = null;
      float[] ea = a.end, eb = b.end, bb = b.box;
      for (int i = 0; i < PARTS; i++) {
         int o = i * 6;
         float r = RADIUS[i] + margin;
         if (Math.min(ea[o], ea[o + 3]) - r > bb[3] || Math.max(ea[o], ea[o + 3]) + r < bb[0] || Math.min(ea[o + 2], ea[o + 5]) - r > bb[5]
               || Math.max(ea[o + 2], ea[o + 5]) + r < bb[2] || Math.min(ea[o + 1], ea[o + 4]) - r > bb[4] || Math.max(ea[o + 1], ea[o + 4]) + r < bb[1]) {
            continue;
         }
         float mx = (ea[o] + ea[o + 3]) * 0.5F, my = (ea[o + 1] + ea[o + 4]) * 0.5F, mz = (ea[o + 2] + ea[o + 5]) * 0.5F, ha = (HIGH[i] - LOW[i]) * 0.5F;
         for (int j = 0; j < PARTS; j++) {
            int q = j * 6;
            float dx = (eb[q] + eb[q + 3]) * 0.5F - mx, dy = (eb[q + 1] + eb[q + 4]) * 0.5F - my, dz = (eb[q + 2] + eb[q + 5]) * 0.5F - mz;
            float reach = ha + (HIGH[j] - LOW[j]) * 0.5F + r + RADIUS[j];
            if (dx * dx + dy * dy + dz * dz > reach * reach) {
               continue;
            }
            this.tests++;
            closest(ea, o, eb, q, this.pt);
            float d = this.pt[6];
            if (d >= r + RADIUS[j]) {
               continue;
            }
            if (mem == null) {
               mem = this.remembered(a, b);
               mem.stamp = this.step;
               a.moved = b.moved = true;
            }
            this.contact(a, b, i, j, mem, dt);
            float c = a.ax[i * 3] * b.ax[j * 3] + a.ax[i * 3 + 1] * b.ax[j * 3 + 1] + a.ax[i * 3 + 2] * b.ax[j * 3 + 2];
            if (Math.abs(c) > 0.94F && this.beside(ea, o, eb, q)) { // side by side: held at both ends of where they lie along each other
               this.contact(a, b, i, j, mem, dt);
            }
         }
      }
   }

   /** The end of the stretch two nearly parallel capsules share that is further from the closest points already found. */
   private boolean beside(float[] a, int o, float[] b, int q) {
      float ux = a[o + 3] - a[o], uy = a[o + 4] - a[o + 1], uz = a[o + 5] - a[o + 2], l = ux * ux + uy * uy + uz * uz;
      if (l < 0.003F) {
         return false;
      }
      float s0 = ((b[q] - a[o]) * ux + (b[q + 1] - a[o + 1]) * uy + (b[q + 2] - a[o + 2]) * uz) / l, s1 = ((b[q + 3] - a[o]) * ux + (b[q + 4] - a[o + 1]) * uy + (b[q + 5] - a[o + 2]) * uz) / l;
      float lo = Math.max(0F, Math.min(s0, s1)), hi = Math.min(1F, Math.max(s0, s1)), s = this.pt[7];
      float t = s - lo > hi - s ? lo : hi;
      if (hi <= lo || Math.abs(t - s) * (float)Math.sqrt(l) < 0.06F) {
         return false;
      }
      float px = a[o] + ux * t, py = a[o + 1] + uy * t, pz = a[o + 2] + uz * t, u = (t - s0) / (s1 - s0);
      u = Math.max(0F, Math.min(1F, u));
      this.pt[0] = px;
      this.pt[1] = py;
      this.pt[2] = pz;
      for (int k = 0; k < 3; k++) {
         this.pt[3 + k] = b[q + k] + (b[q + 3 + k] - b[q + k]) * u;
      }
      float x = this.pt[3] - px, y = this.pt[4] - py, z = this.pt[5] - pz;
      this.pt[6] = (float)Math.sqrt(x * x + y * y + z * z);
      return true;
   }

   private void contact(Body a, Body b, int i, int j, Pair mem, float dt) {
      float[] pt = this.pt;
      float nx = pt[3] - pt[0], ny = pt[4] - pt[1], nz = pt[5] - pt[2], d = pt[6], r = RADIUS[i] + RADIUS[j];
      if (d >= r + margin || this.n >= cap) {
         return;
      }
      int m = i * PARTS + j, k = m * 3;
      boolean held = mem.at[m] >= this.step - 2 && mem.at[m] > 0;
      if (held && nx * mem.n[k] + ny * mem.n[k + 1] + nz * mem.n[k + 2] < 0F) { // the middle lines have passed each other: back, not on
         d = nx * mem.n[k] + ny * mem.n[k + 1] + nz * mem.n[k + 2];
         nx = mem.n[k];
         ny = mem.n[k + 1];
         nz = mem.n[k + 2];
      } else if (d < 0.015F) {
         if (held) {
            nx = mem.n[k];
            ny = mem.n[k + 1];
            nz = mem.n[k + 2];
         } else { // out of each other the way the bodies lie
            nx = b.b[7] + b.b[0] - a.b[7] - a.b[0];
            ny = b.b[8] + b.b[1] - a.b[8] - a.b[1];
            nz = b.b[9] + b.b[2] - a.b[9] - a.b[2];
            float l = (float)Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l < 0.01F) {
               nx = 0F;
               ny = 1F;
               nz = 0F;
            } else {
               nx /= l;
               ny /= l;
               nz /= l;
            }
         }
      } else {
         nx /= d;
         ny /= d;
         nz /= d;
      }
      mem.n[k] = nx;
      mem.n[k + 1] = ny;
      mem.n[k + 2] = nz;
      if ((pt[1] + pt[4]) * 0.5F > Math.min(a.top, b.top)) {
         return;
      }
      boolean again = mem.at[m] == this.step;
      mem.at[m] = this.step;
      if (!held) {
         mem.knot[m] = 0;
      } else if (!again && d < r * (1F - deep) && (i > 1 || j > 1)) {
         mem.knot[m]++;
      }
      if (mem.knot[m] > patience) {
         this.knots++;
         return;
      }
      if (this.n == this.ca.length) {
         int c = this.n * 2;
         this.ca = Arrays.copyOf(this.ca, c);
         this.cb = Arrays.copyOf(this.cb, c);
         this.pa = Arrays.copyOf(this.pa, c);
         this.pb = Arrays.copyOf(this.pb, c);
         this.f = Arrays.copyOf(this.f, c * F);
      }
      int c = this.n++, o = c * F;
      this.ca[c] = a;
      this.cb[c] = b;
      this.pa[c] = i;
      this.pb[c] = j;
      float[] f = this.f;
      float pen = r - d, half = (RADIUS[i] - RADIUS[j]) * 0.5F;
      this.deepest = Math.max(this.deepest, pen);
      f[o] = nx;
      f[o + 1] = ny;
      f[o + 2] = nz;
      float cx = (pt[0] + pt[3]) * 0.5F + nx * half, cy = (pt[1] + pt[4]) * 0.5F + ny * half, cz = (pt[2] + pt[5]) * 0.5F + nz * half;
      f[o + 3] = cx - a.b[i * 7];
      f[o + 4] = cy - a.b[i * 7 + 1];
      f[o + 5] = cz - a.b[i * 7 + 2];
      f[o + 6] = cx - b.b[j * 7];
      f[o + 7] = cy - b.b[j * 7 + 1];
      f[o + 8] = cz - b.b[j * 7 + 2];
      f[o + 9] = pen < 0F ? pen / dt : Math.min(apart, Math.max(0F, pen - slop) * stiff / dt);
      float down = Math.max(0F, (Math.abs(ny) - 0.3F) / 0.7F) * lower;
      f[o + 16] = a.fixed ? 0F : ny > 0F ? 1F - down : 1F;
      f[o + 17] = b.fixed ? 0F : ny < 0F ? 1F - down : 1F;
      f[o + 10] = 1F / (this.give(a, i, f, o + 3, o, o + 16) + this.give(b, j, f, o + 6, o, o + 17));
      f[o + 11] = f[o + 12] = f[o + 13] = f[o + 14] = 0F;
      int va = i * 3, vb = j * 3;
      float meet = (a.v[va] - b.v[vb]) * nx + (a.v[va + 1] - b.v[vb + 1]) * ny + (a.v[va + 2] - b.v[vb + 2]) * nz;
      f[o + 15] = (Math.max(0F, meet) + shock) * f[o + 10];
      f[o + 18] = pen;
      if (a.fixed || b.fixed) {
         Body mv = a.fixed ? b : a;
         int p = a.fixed ? j : i;
         float s = (mv.v[p * 3] * nx + mv.v[p * 3 + 1] * ny + mv.v[p * 3 + 2] * nz) * (a.fixed ? -1F : 1F);
         if (s > wakes && mv.mean() > wakes) {
            (a.fixed ? a : b).struck = true;
         }
      }
   }

   /** Inverse inertia about the long axis and across it. */
   private static final float[] ROLL = new float[PARTS], TIP = new float[PARTS];

   static {
      for (int i = 0; i < PARTS; i++) {
         float r = RADIUS[i], l = HIGH[i] - LOW[i] + 2F * r;
         ROLL[i] = 1F / (MASS[i] * 0.5F * r * r);
         TIP[i] = 1F / (MASS[i] * (l * l * MASS_OF_LENGTH + 0.25F * r * r));
      }
   }

   /** How much a unit impulse along the direction at {@code dir} moves the contact point of this part that way. */
   private float give(Body b, int p, float[] f, int arm, int dir, int share) {
      if (b.fixed) {
         return 0F;
      }
      float rx = f[arm], ry = f[arm + 1], rz = f[arm + 2], nx = f[dir], ny = f[dir + 1], nz = f[dir + 2];
      float tx = ry * nz - rz * ny, ty = rz * nx - rx * nz, tz = rx * ny - ry * nx;
      float al = tx * b.ax[p * 3] + ty * b.ax[p * 3 + 1] + tz * b.ax[p * 3 + 2], tt = tx * tx + ty * ty + tz * tz;
      return (1F / MASS[p] + (tt - al * al) * TIP[p] + al * al * ROLL[p]) * f[share];
   }

   private static void push(Body b, int p, float[] f, int arm, float jx, float jy, float jz, float share) {
      if (share == 0F) {
         return;
      }
      float k = share / MASS[p], rx = f[arm], ry = f[arm + 1], rz = f[arm + 2];
      int o = p * 3;
      b.vs[o] += jx * k;
      b.vs[o + 1] += jy * k;
      b.vs[o + 2] += jz * k;
      float tx = ry * jz - rz * jy, ty = rz * jx - rx * jz, tz = rx * jy - ry * jx, ax = b.ax[o], ay = b.ax[o + 1], az = b.ax[o + 2];
      float al = (tx * ax + ty * ay + tz * az) * (ROLL[p] - TIP[p]);
      b.ws[o] += (tx * TIP[p] + ax * al) * share;
      b.ws[o + 1] += (ty * TIP[p] + ay * al) * share;
      b.ws[o + 2] += (tz * TIP[p] + az * al) * share;
   }

   private void relax(int c) {
      Body a = this.ca[c], b = this.cb[c];
      int i = this.pa[c], j = this.pb[c], o = c * F, p = i * 3, q = j * 3;
      float[] f = this.f;
      float nx = f[o], ny = f[o + 1], nz = f[o + 2];
      float vx = b.vs[q] + b.ws[q + 1] * f[o + 8] - b.ws[q + 2] * f[o + 7] - a.vs[p] - a.ws[p + 1] * f[o + 5] + a.ws[p + 2] * f[o + 4];
      float vy = b.vs[q + 1] + b.ws[q + 2] * f[o + 6] - b.ws[q] * f[o + 8] - a.vs[p + 1] - a.ws[p + 2] * f[o + 3] + a.ws[p] * f[o + 5];
      float vz = b.vs[q + 2] + b.ws[q] * f[o + 7] - b.ws[q + 1] * f[o + 6] - a.vs[p + 2] - a.ws[p] * f[o + 4] + a.ws[p + 1] * f[o + 3];
      float vn = vx * nx + vy * ny + vz * nz, was = f[o + 11], now = Math.max(0F, Math.min(f[o + 15], was + (f[o + 9] - vn) * f[o + 10]));
      f[o + 11] = now;
      float dj = now - was;
      float tx = vx - vn * nx, ty = vy - vn * ny, tz = vz - vn * nz, jx = f[o + 12], jy = f[o + 13], jz = f[o + 14], most = now * friction, m = f[o + 10];
      float kx = jx - tx * m, ky = jy - ty * m, kz = jz - tz * m, l = (float)Math.sqrt(kx * kx + ky * ky + kz * kz);
      if (l > most) {
         float s = most / l;
         kx *= s;
         ky *= s;
         kz *= s;
      }
      f[o + 12] = kx;
      f[o + 13] = ky;
      f[o + 14] = kz;
      float gx = nx * dj + kx - jx, gy = ny * dj + ky - jy, gz = nz * dj + kz - jz;
      push(a, i, f, o + 3, -gx, -gy, -gz, f[o + 16]);
      push(b, j, f, o + 6, gx, gy, gz, f[o + 17]);
   }

   private void hand(int c) {
      int o = c * F;
      float[] f = this.f;
      float x = f[o] * f[o + 11] + f[o + 12], y = f[o + 1] * f[o + 11] + f[o + 13], z = f[o + 2] * f[o + 11] + f[o + 14];
      if (x == 0F && y == 0F && z == 0F) {
         return;
      }
      give(this.ca[c], this.pa[c], f, o + 3, -x, -y, -z);
      give(this.cb[c], this.pb[c], f, o + 6, x, y, z);
   }

   private static void give(Body b, int p, float[] f, int arm, float x, float y, float z) {
      if (b.fixed) {
         return;
      }
      int o = p * 3;
      float rx = f[arm], ry = f[arm + 1], rz = f[arm + 2];
      b.pushed = true;
      b.impulse[o] += x;
      b.impulse[o + 1] += y;
      b.impulse[o + 2] += z;
      b.turn[o] += ry * z - rz * y;
      b.turn[o + 1] += rz * x - rx * z;
      b.turn[o + 2] += rx * y - ry * x;
   }

   /** Closest points of two segments (6 floats each): points 0-2 and 3-5, distance 6, place on the first 7. */
   static void closest(float[] a, int o, float[] b, int q, float[] out) {
      float ux = a[o + 3] - a[o], uy = a[o + 4] - a[o + 1], uz = a[o + 5] - a[o + 2], vx = b[q + 3] - b[q], vy = b[q + 4] - b[q + 1], vz = b[q + 5] - b[q + 2];
      float rx = a[o] - b[q], ry = a[o + 1] - b[q + 1], rz = a[o + 2] - b[q + 2];
      float aa = ux * ux + uy * uy + uz * uz, e = vx * vx + vy * vy + vz * vz, ff = vx * rx + vy * ry + vz * rz, s, t;
      if (aa < 1.0E-8F && e < 1.0E-8F) {
         s = t = 0F;
      } else if (aa < 1.0E-8F) {
         s = 0F;
         t = clamp(ff / e);
      } else {
         float c = ux * rx + uy * ry + uz * rz;
         if (e < 1.0E-8F) {
            t = 0F;
            s = clamp(-c / aa);
         } else {
            float bb = ux * vx + uy * vy + uz * vz, den = aa * e - bb * bb;
            s = den > 1.0E-6F * aa * e ? clamp((bb * ff - c * e) / den) : 0.5F;
            t = (bb * s + ff) / e;
            if (t < 0F) {
               t = 0F;
               s = clamp(-c / aa);
            } else if (t > 1F) {
               t = 1F;
               s = clamp((bb - c) / aa);
            }
         }
      }
      out[0] = a[o] + ux * s;
      out[1] = a[o + 1] + uy * s;
      out[2] = a[o + 2] + uz * s;
      out[3] = b[q] + vx * t;
      out[4] = b[q + 1] + vy * t;
      out[5] = b[q + 2] + vz * t;
      float x = out[3] - out[0], y = out[4] - out[1], z = out[5] - out[2];
      out[6] = (float)Math.sqrt(x * x + y * y + z * z);
      out[7] = s;
   }

   private static float clamp(float v) {
      return v < 0F ? 0F : v > 1F ? 1F : v;
   }

   /** Deepest overlap of two bodies' capsules now, m (0: none); {@code who}, if given, gets the two parts. */
   public static float overlap(Body a, Body b, int[] who) {
      float[] pt = new float[8];
      float most = 0F;
      if (!near(a, b, 0F)) {
         return 0F;
      }
      for (int i = 0; i < PARTS; i++) {
         for (int j = 0; j < PARTS; j++) {
            closest(a.end, i * 6, b.end, j * 6, pt);
            float d = RADIUS[i] + RADIUS[j] - pt[6];
            if (d > most) {
               most = d;
               if (who != null) {
                  who[0] = i;
                  who[1] = j;
               }
            }
         }
      }
      return most;
   }

   /**
    * The one impulse at one point that does what an impulse and an angular impulse do together, as the library takes it: J at r = (J x L) / J^2. 6 floats
    * into {@code out}; the twist about J itself is left out.
    */
   public static boolean single(Body b, int p, float[] out) {
      int o = p * 3;
      float x = b.impulse[o], y = b.impulse[o + 1], z = b.impulse[o + 2], n = x * x + y * y + z * z;
      if (!(n > 1.0E-8F)) {
         return false;
      }
      float lx = b.turn[o], ly = b.turn[o + 1], lz = b.turn[o + 2], k = 1F / n;
      float rx = (y * lz - z * ly) * k, ry = (z * lx - x * lz) * k, rz = (x * ly - y * lx) * k, r = (float)Math.sqrt(rx * rx + ry * ry + rz * rz), most = 0.3F;
      if (r > most) {
         rx *= most / r;
         ry *= most / r;
         rz *= most / r;
      }
      out[0] = x;
      out[1] = y;
      out[2] = z;
      out[3] = rx;
      out[4] = ry;
      out[5] = rz;
      return true;
   }

   /**
    * Where the library's bodies sit on the skeleton (tools/ragdollrig/PileFit): the bone of each part (an index of SkeletonBone), the body's centre in the
    * bone's space (the library's, metres), and which way along the bone's x axis the body's long axis points. The head's body turns freely about the bone, it is a ball here.
    */
   static final int[] BONE = {2, 4, 6, 20, 21, 24, 25, 8, 9, 14, 15};
   static final float[] ALONG = {-0.167F, -0.109F, 0.006F, -0.089F, -0.078F, -0.089F, -0.078F, -0.051F, -0.051F, -0.051F, -0.051F};
   static final float[] ASIDE = {0.013F, -0.009F, -0.006F, 0F, 0F, 0F, 0F, 0F, 0F, 0F, 0F};
   static final float[] TILT = {0.075F, -0.081F, 0F, 0F, 0F, 0F, 0F, 0F, 0F, 0F, 0F};
   static final float[] WAY = {-1F, -1F, -1F, 1F, 1F, 1F, 1F, -1F, -1F, -1F, -1F};

   /** The eleven bodies of a pose: the bones in the world (7 floats each, RagdollPose.world). */
   public static void fromBones(float[] world, float[] out) {
      for (int p = 0; p < PARTS; p++) {
         int o = BONE[p] * 7;
         float x = world[o + 3], y = world[o + 4], z = world[o + 5], w = world[o + 6];
         float[] c = turn(x, y, z, w, ALONG[p], 0F, ASIDE[p]), a = turn(x, y, z, w, WAY[p] * (float)Math.sqrt(1F - TILT[p] * TILT[p]), 0F, TILT[p]);
         out[p * 7] = world[o] + c[0];
         out[p * 7 + 1] = world[o + 1] + c[1];
         out[p * 7 + 2] = world[o + 2] + c[2];
         upright(a[0], a[1], a[2], out, p * 7 + 3);
      }
   }

   private static float[] turn(float qx, float qy, float qz, float qw, float x, float y, float z) {
      float tx = 2F * (qy * z - qz * y), ty = 2F * (qz * x - qx * z), tz = 2F * (qx * y - qy * x);
      return new float[] {x + qw * tx + qy * tz - qz * ty, y + qw * ty + qz * tx - qx * tz, z + qw * tz + qx * ty - qy * tx};
   }

   /** The shortest turn that takes the y axis to (x, y, z). */
   private static void upright(float x, float y, float z, float[] out, int at) {
      float w = 1F + y, qx = z, qz = -x;
      if (w < 1.0E-4F) {
         qx = 1F;
         w = qz = 0F;
      }
      float n = 1F / (float)Math.sqrt(qx * qx + qz * qz + w * w);
      out[at] = qx * n;
      out[at + 1] = 0F;
      out[at + 2] = qz * n;
      out[at + 3] = w * n;
   }

   /** A body lying flat with its pelvis at (x, y, z) and its head towards (dx, dz), for a corpse that died by an animation: its pose is not kept. */
   public static void lying(float x, float y, float z, float dx, float dz, float[] out) {
      float[] along = {0F, 0.3F, 0.53F, -0.27F, -0.65F, -0.27F, -0.65F, 0.28F, 0.05F, 0.28F, 0.05F}, side = {0F, 0F, 0F, 0.09F, 0.1F, -0.09F, -0.1F, 0.2F, 0.25F, -0.2F, -0.25F};
      for (int p = 0; p < PARTS; p++) {
         out[p * 7] = x + dx * along[p] - dz * side[p];
         out[p * 7 + 1] = y + RADIUS[p];
         out[p * 7 + 2] = z + dz * along[p] + dx * side[p];
         float way = p > 6 ? -1F : 1F; // an arm's long axis runs down it
         upright(dx * way, 0F, dz * way, out, p * 7 + 3);
      }
   }

   /**
    * How far a body that keeps its pose can sink before something holds it, m, at most {@code most}: its trunk (and {@code thighs}) on any part of the others, or any
    * part on the floor at {@code floor}. 0.0 when it is held already.
    */
   public static float drop(Body b, ArrayList<Body> others, float floor, float most, boolean thighs) {
      float room = Math.min(most, Math.max(0F, b.low() - floor));
      float[] pt = new float[8], e = new float[6];
      for (int k = 0; k < others.size() && room > 0F; k++) {
         Body o = others.get(k);
         if (o == b || o.box[0] > b.box[3] || b.box[0] > o.box[3] || o.box[2] > b.box[5] || b.box[2] > o.box[5] || o.box[1] > b.box[4] || o.box[4] < b.box[1] - room) {
            continue;
         }
         for (int i = 0; i < PARTS; i++) {
            if (i != PELVIS && i != SPINE && (!thighs || i != 3 && i != 5)) {
               continue;
            }
            for (int j = 0; j < PARTS; j++) {
               float r = RADIUS[i] + RADIUS[j] - 0.015F;
               for (float t = 0F; t < room;) {
                  for (int c = 0; c < 6; c++) {
                     e[c] = b.end[i * 6 + c] - (c % 3 == 1 ? t : 0F);
                  }
                  closest(e, 0, o.end, j * 6, pt);
                  if (pt[6] < r && pt[1] - pt[4] > 0.3F * pt[6]) {
                     room = t;
                  }
                  t += Math.max(0.02F, pt[6] - r); // it comes no nearer than it sinks
               }
            }
         }
      }
      return room;
   }
}
