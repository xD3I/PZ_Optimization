package pzopt;

/**
 * A ragdoll held at a few points by something that moves (docs/findings-ragdoll-drag-2026-12-17.md): the physics library has no
 * way to pin a body, so before every physics step this works out the impulses that make each held point of a body follow its target, the
 * way a joint solver would: what the point's velocity lacks, times the mass that resists there, a few rounds over all points. Every
 * impulse is bounded (a person's grip), so a body that is stuck pulls out of the hands instead of being torn along, and {@link #error}
 * tells the caller when to let go.
 *
 * <p>Pure arithmetic, no game class: tools/ragdollrig/Drag runs the same code against the library offline. Spaces as in
 * {@link RagdollMuscles}: 11 x (position, quaternion xyzw), metres, y up.
 */
public final class RagdollGrip {
   /** Tunables; the defaults are the shipped ones. */
   public static float follow = 25F;      // 1/s, how fast a point closes what is left to its target
   public static float carry = 1.6F;      // the mass a held body seems to have, in its own masses: the rest of the corpse hangs on it
   public static float maxForce = 1400F;  // N a held point can take at full hold
   public static float maxSpeed = 7F;     // m/s a point is pulled at, whatever the distance
   public static float maxLift = 0.35F;   // m a target may run ahead of its point
   private static final int ROUNDS = 8;

   private final int[] part;
   private final float[] hold;                 // 0..1, how firmly
   private final float[] anchor;               // the held point in its body's frame
   private final float[] mass, axial, cross;   // the eleven bodies
   private final float[] goal, speed, aim;     // the newest target, its velocity, the target of the step
   private final float[] prev = new float[RagdollMuscles.PARTS * 7];
   private final float[] spin = new float[3];
   private boolean held, seen;
   /** Mean distance of the points from their targets before the last step, m (each weighted by its hold). */
   public float error;
   /** The fastest of the eleven bodies before the last step, m/s. */
   public float fastest;

   /**
    * @param part the bodies held, one entry a point
    * @param hold how firmly, 0..1
    * @param parts mass (kg), length and radius of the eleven bodies, as {@link RagdollMuscles} takes them
    */
   public RagdollGrip(int[] part, float[] hold, float[] parts) {
      this.part = part;
      this.hold = hold;
      this.anchor = new float[part.length * 3];
      this.goal = new float[part.length * 3];
      this.speed = new float[part.length * 3];
      this.aim = new float[part.length * 3];
      int n = RagdollMuscles.PARTS;
      this.mass = new float[n];
      this.axial = new float[n];
      this.cross = new float[n];
      for (int p = 0; p < n; p++) {
         float m = parts[p * 3], l = parts[p * 3 + 1], r = parts[p * 3 + 2];
         this.mass[p] = m;
         this.axial[p] = 0.5F * m * r * r;
         this.cross[p] = m * (3F * r * r + l * l) / 12F;
      }
   }

   /** Is this action state of a corpse one of the four it is dragged in? The game hands the names out in lower case, its files have capitals. */
   static boolean dragState(String state) {
      return state.regionMatches(true, 0, "corpseDragged", 0, 13);
   }

   /** ... and one of the two in which it is held by the legs? */
   static boolean legsState(String state) {
      return state.regionMatches(true, 0, "corpseDraggedLegs", 0, 17);
   }

   /** Takes hold: the points {@code world} (3 floats each) of the bodies as they lie now. */
   public void grab(float[] body, float[] world) {
      for (int i = 0; i < this.part.length; i++) {
         int p = this.part[i] * 7;
         float[] l = RagdollMuscles.rotate(RagdollMuscles.conj(quat(body, p)), world[i * 3] - body[p], world[i * 3 + 1] - body[p + 1], world[i * 3 + 2] - body[p + 2]);
         System.arraycopy(l, 0, this.anchor, i * 3, 3);
      }
      System.arraycopy(world, 0, this.goal, 0, this.goal.length);
      System.arraycopy(world, 0, this.aim, 0, this.aim.length);
      java.util.Arrays.fill(this.speed, 0F);
      this.held = true;
      this.seen = false;
      this.error = 0F;
   }

   /** A new frame's targets; {@code dt} = seconds since the last ones. */
   public void target(float[] world, float dt) {
      for (int i = 0; i < this.goal.length; i++) {
         float v = dt > 1.0E-4F ? (world[i] - this.goal[i]) / dt : 0F;
         this.speed[i] = Math.max(-maxSpeed, Math.min(maxSpeed, v));
         this.goal[i] = world[i];
      }
   }

   /** Where the held point {@code i} is now. */
   public void point(int i, float[] body, float[] out, int at) {
      int p = this.part[i] * 7;
      float[] r = RagdollMuscles.rotate(quat(body, p), this.anchor[i * 3], this.anchor[i * 3 + 1], this.anchor[i * 3 + 2]);
      out[at] = body[p] + r[0];
      out[at + 1] = body[p + 1] + r[1];
      out[at + 2] = body[p + 2] + r[2];
   }

   /** What has to be added to the bodies so the held points lie on {@code world} on average: drawing with it hides the 10 ms steps. */
   public void offset(float[] body, float[] world, float max, float[] out) {
      float[] at = new float[3];
      float w = 0F;
      out[0] = out[1] = out[2] = 0F;
      for (int i = 0; i < this.part.length; i++) {
         this.point(i, body, at, 0);
         for (int k = 0; k < 3; k++) {
            out[k] += (world[i * 3 + k] - at[k]) * this.hold[i];
         }
         w += this.hold[i];
      }
      float d = (float)Math.sqrt(out[0] * out[0] + out[1] * out[1] + out[2] * out[2]) / w, s = d > max ? max / d / w : 1F / w;
      for (int k = 0; k < 3; k++) {
         out[k] *= s;
      }
   }

   /** Impulses on the held bodies this step; the sink gets (part, impulse, lever from the body's centre), world space. */
   public interface Sink {
      void push(int part, float jx, float jy, float jz, float rx, float ry, float rz);
   }

   /**
    * @param strength 0..1, the hands closing or opening
    * @return false when nothing was held (or this is the first step, which only remembers the bodies)
    */
   public boolean step(float[] body, float dt, float strength, Sink sink) {
      if (!this.held) {
         return false;
      }
      if (!this.seen) {
         System.arraycopy(body, 0, this.prev, 0, this.prev.length);
         this.seen = true;
         return false;
      }
      float q2 = 0F;
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         float x = body[p * 7] - this.prev[p * 7], y = body[p * 7 + 1] - this.prev[p * 7 + 1], z = body[p * 7 + 2] - this.prev[p * 7 + 2];
         q2 = Math.max(q2, x * x + y * y + z * z);
      }
      this.fastest = (float)Math.sqrt(q2) / dt;
      int n = this.part.length;
      float[] v = new float[RagdollMuscles.PARTS * 3], w = new float[RagdollMuscles.PARTS * 3];
      for (int i = 0; i < n; i++) {
         int p = this.part[i];
         for (int k = 0; k < 3; k++) {
            v[p * 3 + k] = (body[p * 7 + k] - this.prev[p * 7 + k]) / dt;
         }
         RagdollMuscles.omega(this.prev, body, p * 7 + 3, dt, this.spin, 0);
         System.arraycopy(this.spin, 0, w, p * 3, 3);
      }
      System.arraycopy(body, 0, this.prev, 0, this.prev.length);
      float[] lever = new float[n * 3], want = new float[n * 3], total = new float[n * 3];
      float sum = 0F, weight = 0F;
      for (int i = 0; i < n; i++) {
         int p = this.part[i] * 7, o = i * 3;
         float[] r = RagdollMuscles.rotate(quat(body, p), this.anchor[o], this.anchor[o + 1], this.anchor[o + 2]);
         float d2 = 0F;
         for (int k = 0; k < 3; k++) {
            lever[o + k] = r[k];
            this.aim[o + k] += this.speed[o + k] * dt; // between two frames the target moves on at its speed
            float behind = this.goal[o + k] - this.aim[o + k];
            this.aim[o + k] += behind * Math.min(1F, 40F * dt);
            float d = this.aim[o + k] - body[p + k] - r[k];
            d2 += d * d;
            want[o + k] = d;
         }
         float d = (float)Math.sqrt(d2);
         sum += d * this.hold[i];
         weight += this.hold[i];
         float s = d > maxLift ? maxLift / d : 1F, q = 0F;
         for (int k = 0; k < 3; k++) {
            want[o + k] = want[o + k] * s * follow + this.speed[o + k];
            q += want[o + k] * want[o + k];
         }
         q = (float)Math.sqrt(q);
         if (q > maxSpeed) {
            for (int k = 0; k < 3; k++) {
               want[o + k] *= maxSpeed / q;
            }
         }
      }
      this.error = weight > 0F ? sum / weight : 0F;
      for (int round = 0; round < ROUNDS; round++) {
         for (int i = 0; i < n; i++) {
            this.solve(i, body, v, w, lever, want, total, maxForce * dt * this.hold[i] * strength);
         }
      }
      for (int i = 0; i < n; i++) {
         int o = i * 3;
         if (total[o] != 0F || total[o + 1] != 0F || total[o + 2] != 0F) {
            sink.push(this.part[i], total[o], total[o + 1], total[o + 2], lever[o], lever[o + 1], lever[o + 2]);
         }
      }
      return true;
   }

   /** One round for one point: the impulse that takes what its velocity lacks, given what the others did already. */
   private void solve(int i, float[] body, float[] v, float[] w, float[] lever, float[] want, float[] total, float max) {
      int p = this.part[i], a = p * 3, o = i * 3;
      float rx = lever[o], ry = lever[o + 1], rz = lever[o + 2];
      float dx = want[o] - (v[a] + w[a + 1] * rz - w[a + 2] * ry), dy = want[o + 1] - (v[a + 1] + w[a + 2] * rx - w[a] * rz), dz = want[o + 2] - (v[a + 2] + w[a] * ry - w[a + 1] * rx);
      float d = (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
      if (d < 1.0E-5F || !(max > 0F)) {
         return;
      }
      float nx = dx / d, ny = dy / d, nz = dz / d, m = this.mass[p] * carry;
      float[] up = RagdollMuscles.rotate(quat(body, p * 7), 0F, 1F, 0F);
      float[] t = this.turn(p, up, ry * nz - rz * ny, rz * nx - rx * nz, rx * ny - ry * nx);
      float give = 1F / m + (t[1] * rz - t[2] * ry) * nx + (t[2] * rx - t[0] * rz) * ny + (t[0] * ry - t[1] * rx) * nz;
      float jx = total[o] + dx / give * this.hold[i], jy = total[o + 1] + dy / give * this.hold[i], jz = total[o + 2] + dz / give * this.hold[i];
      float j = (float)Math.sqrt(jx * jx + jy * jy + jz * jz), s = j > max ? max / j : 1F;
      jx = jx * s - total[o];
      jy = jy * s - total[o + 1];
      jz = jz * s - total[o + 2];
      total[o] += jx;
      total[o + 1] += jy;
      total[o + 2] += jz;
      v[a] += jx / m;
      v[a + 1] += jy / m;
      v[a + 2] += jz / m;
      t = this.turn(p, up, ry * jz - rz * jy, rz * jx - rx * jz, rx * jy - ry * jx);
      w[a] += t[0];
      w[a + 1] += t[1];
      w[a + 2] += t[2];
   }

   /** The turn an angular impulse gives a body (a rod along {@code up}). */
   private float[] turn(int p, float[] up, float x, float y, float z) {
      float along = x * up[0] + y * up[1] + z * up[2], ia = 1F / (this.axial[p] * carry), ic = 1F / (this.cross[p] * carry);
      float k = along * (ia - ic);
      return new float[] {x * ic + up[0] * k, y * ic + up[1] * k, z * ic + up[2] * k};
   }

   private static float[] quat(float[] b, int at) {
      return new float[] {b[at + 3], b[at + 4], b[at + 5], b[at + 6]};
   }
}
