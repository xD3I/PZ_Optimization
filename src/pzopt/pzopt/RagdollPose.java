package pzopt;

/**
 * Bone poses as the physics library keeps them (7 floats a bone: position, quaternion xyzw, relative to the parent; metres), for laying a
 * simulated body over an authored clip. Pure arithmetic; the offline rig and the unit test use it as the game does.
 */
public final class RagdollPose {
   private static final float R = 0.70710678F;

   private RagdollPose() {
   }

   /** World positions and rotations of every bone (y up) for a character at (x, y up, z) facing yaw; parents may come in any order. */
   public static void world(int[] parent, float[] pose, float x, float y, float z, float yaw, float[] out) {
      float s = (float)Math.sin(-yaw / 2), c = (float)Math.cos(-yaw / 2);
      float[] root = mul(new float[] {0F, s, 0F, c}, new float[] {R, 0F, R, 0F}); // the model's axes into the world's, then the facing
      boolean[] done = new boolean[parent.length];
      for (int b = 0; b < parent.length; b++) {
         bone(b, parent, pose, root, x, y, z, out, done);
      }
   }

   private static void bone(int b, int[] parent, float[] pose, float[] root, float x, float y, float z, float[] out, boolean[] done) {
      if (done[b]) {
         return;
      }
      done[b] = true;
      int p = parent[b], o = b * 7;
      float[] q = root;
      float px = x, py = y, pz = z;
      if (p >= 0) {
         bone(p, parent, pose, root, x, y, z, out, done);
         q = quat(out, p * 7);
         px = out[p * 7];
         py = out[p * 7 + 1];
         pz = out[p * 7 + 2];
      }
      float[] v = RagdollMuscles.rotate(q, pose[o], pose[o + 1], pose[o + 2]);
      out[o] = px + v[0];
      out[o + 1] = py + v[1];
      out[o + 2] = pz + v[2];
      System.arraycopy(mul(q, quat(pose, o)), 0, out, o + 3, 4);
   }

   /**
    * The pose to draw: the bones from {@code hip} down out of {@code sim}, moved by (dx, dy, dz) in the world, the rest (and the way to the hip)
    * from {@code clip}, {@code w} of the way from the clip to it. {@code clipWorld} / {@code simWorld}: both poses through {@link #world}.
    */
   public static void blend(int[] parent, boolean[] below, int hip, float[] clip, float[] clipWorld, float[] sim, float[] simWorld, float dx, float dy, float dz, float w, float[] out) {
      for (int b = 0; b < parent.length; b++) {
         int o = b * 7;
         if (!below[b]) {
            System.arraycopy(clip, o, out, o, 7);
            continue;
         }
         float[] to = {sim[o], sim[o + 1], sim[o + 2], sim[o + 3], sim[o + 4], sim[o + 5], sim[o + 6]};
         if (b == hip) { // where the simulation has the hip, seen from the clip's bone above it
            int p = parent[hip] * 7;
            float[] back = RagdollMuscles.conj(quat(clipWorld, p));
            float[] v = RagdollMuscles.rotate(back, simWorld[o] + dx - clipWorld[p], simWorld[o + 1] + dy - clipWorld[p + 1], simWorld[o + 2] + dz - clipWorld[p + 2]);
            float[] q = mul(back, quat(simWorld, o));
            System.arraycopy(v, 0, to, 0, 3);
            System.arraycopy(q, 0, to, 3, 4);
         }
         float dot = clip[o + 3] * to[3] + clip[o + 4] * to[4] + clip[o + 5] * to[5] + clip[o + 6] * to[6], s = dot < 0F ? -w : w, n = 0F;
         for (int k = 0; k < 7; k++) {
            out[o + k] = clip[o + k] * (1F - w) + to[k] * (k < 3 ? w : s);
            n += k < 3 ? 0F : out[o + k] * out[o + k];
         }
         n = (float)Math.sqrt(n);
         for (int k = 3; k < 7; k++) {
            out[o + k] /= n;
         }
      }
   }

   /** What {@link #steady} remembers of one body. */
   public static final class Calm {
      /** Seconds a slow turn is smoothed over, and how much less per rad/s; the library works in steps of 8 mm where the game's map lies. */
      public static float slow = 0.12F, quick = 3F;
      private static final float JOINT = 0.3F; // s, where a joint sits on its bone hardly changes
      private final float[] q, turn, at;
      private boolean seen;

      public Calm(int bones) {
         this.q = new float[bones * 4];
         this.turn = new float[bones * 3];
         this.at = new float[bones * 3];
      }

      public void forget() {
         this.seen = false;
      }

      private void place(int b, float[] a, int from, float dt) {
         float f = this.seen ? 1F - (float)Math.exp(-dt / JOINT) : 1F;
         for (int k = 0; k < 3; k++) {
            a[from + k] = this.at[b * 3 + k] += (a[from + k] - this.at[b * 3 + k]) * f;
         }
      }

      /** One rotation, smoothed in place: long when it hardly turns (the smoothed turn, noise cancels out of it), hardly at all when it turns fast. */
      private void one(int b, float[] a, int at, float dt) {
         int o = b * 4, w = b * 3;
         if (!this.seen) {
            System.arraycopy(a, at, this.q, o, 4);
            this.turn[w] = this.turn[w + 1] = this.turn[w + 2] = 0F;
            return;
         }
         float[] old = {this.q[o], this.q[o + 1], this.q[o + 2], this.q[o + 3]}, d = mul(quat4(a, at), RagdollMuscles.conj(old));
         float s = d[3] < 0F ? -2F : 2F, k = 1F - (float)Math.exp(-dt / 0.05F), v = 0F;
         for (int i = 0; i < 3; i++) { // what is left to the newest pose, per second: for a steady turn that is the turn
            this.turn[w + i] += (d[i] * s / 0.05F - this.turn[w + i]) * k;
            v += this.turn[w + i] * this.turn[w + i];
         }
         float f = 1F - (float)Math.exp(-dt * (1F + quick * (float)Math.sqrt(v) * 4F) / slow), dot = d[3] < 0F ? -1F : 1F, n = 0F;
         for (int i = 0; i < 4; i++) {
            this.q[o + i] += (a[at + i] * dot - this.q[o + i]) * f;
            n += this.q[o + i] * this.q[o + i];
         }
         n = (float)Math.sqrt(n);
         for (int i = 0; i < 4; i++) {
            a[at + i] = this.q[o + i] /= n;
         }
      }
   }

   /**
    * Makes the simulated pose fit to be drawn, in place: every joint's turn smoothed, its place on its bone kept still, and the body put so that the {@code held}
    * bones lie on {@code points} on average (moved by at most {@code max}; farther off it stays behind).
    *
    * @return how far it was moved, m
    */
   public static float steady(Calm calm, int[] parent, boolean[] below, int hip, float[] sim, float[] simWorld, int[] held, float[] hold, float[] points, float max, float dt) {
      for (int b = 0; b < parent.length; b++) {
         if (below[b] && b != hip) {
            calm.place(b, sim, b * 7, dt);
            calm.one(b, sim, b * 7 + 3, dt);
         }
      }
      calm.one(hip, simWorld, hip * 7 + 3, dt);
      calm.seen = true;
      boolean[] done = new boolean[parent.length];
      for (int b = 0; b < parent.length; b++) {
         done[b] = !below[b] || b == hip;
      }
      for (int b = 0; b < parent.length; b++) {
         bone(b, parent, sim, null, 0F, 0F, 0F, simWorld, done);
      }
      float[] d = new float[3];
      float w = 0F;
      for (int i = 0; i < held.length; i++) {
         for (int k = 0; k < 3; k++) {
            d[k] += (points[i * 3 + k] - simWorld[held[i] * 7 + k]) * hold[i];
         }
         w += hold[i];
      }
      float far = (float)Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]) / w, s = far > max ? max / far / w : 1F / w;
      for (int b = 0; b < parent.length; b++) {
         for (int k = 0; below[b] && k < 3; k++) {
            simWorld[b * 7 + k] += d[k] * s;
         }
      }
      return Math.min(far, max);
   }

   private static float[] quat4(float[] a, int at) {
      return new float[] {a[at], a[at + 1], a[at + 2], a[at + 3]};
   }

   /** {@code hip} and everything that hangs on it. */
   public static boolean[] below(int[] parent, int hip) {
      boolean[] b = new boolean[parent.length];
      for (int i = 0; i < b.length; i++) {
         for (int p = i; p >= 0 && !b[i]; p = parent[p]) {
            b[i] = p == hip;
         }
      }
      return b;
   }

   static float[] mul(float[] a, float[] b) {
      return new float[] {a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
            a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]};
   }

   private static float[] quat(float[] b, int at) {
      return new float[] {b[at + 3], b[at + 4], b[at + 5], b[at + 6]};
   }
}
