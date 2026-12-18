package pzopt;

/**
 * Muscle tone for a ragdoll (docs/findings-ragdoll-muscles-2026-12-17.md): the library only offers hard joint limits, so a
 * limb swings freely until it stops dead. Before every physics step this turns the eleven bodies into angular impulses:
 * a pull of every joint towards the neutral posture (strong right after the hit, fading), and a push that grows through the
 * last part of a joint's range, soft where flesh stops the joint and short where bone does (knee and elbow extension).
 * Every impulse goes on the two bodies of a joint with opposite signs: the body as a whole is neither lifted nor turned.
 *
 * <p>Pure arithmetic, no game class: tools/ragdollrig runs the same code against the library offline.
 * Bodies: 11 x (position, quaternion xyzw) in Bullet space (y up); a body's x points right, y up, -z forward.
 */
public final class RagdollMuscles {
   public static final int PARTS = 11, JOINTS = 10;
   /** Floats a joint takes in {@link #joints}: type, part A, part B, axis A, axis B, offset A, offset B, limit. */
   public static final int JOINT_FLOATS = 18;
   private static final int HINGE = 4;

   /** Tunables; the defaults are the shipped ones. */
   public static float tonePull = 60F;      // 1/s2, angular acceleration per radian off neutral right after the hit
   public static float toneRest = 14F;      // ... once the body has gone limp
   public static float toneFade = 0.45F;    // s, time constant from one to the other
   public static float damping = 0.9F;      // of critical, on the joint's own velocity
   public static float limitPush = 420F;    // rad/s2 at the very end of the range
   public static float limitDamp = 22F;     // 1/s, against motion into the limit
   public static float friction = 16F;      // 1/s, of a limp joint: grows over limpAfter, so a body comes to rest instead of creeping
   public static float limpAfter = 1.6F;    // s
   public static float limpLimit = 0.3F;    // the limits' push once limp, of its full strength
   public static float quietFrom = 1.2F, quietTo = 2.4F; // s after the last hit: the muscles let go, so the library can put the body to sleep
   public static float landSpeed = 0.8F;   // m/s: hips and chest slower than this for landTime and the body has landed
   public static float landTime = 0.1F;     // s
   public static float release = 10F;       // once landed, the muscles let go this many times faster, so raised limbs drop at once instead of sinking for seconds
   public static float landFriction = 0.3F; // of the friction, once landed
   public static float press = 50F;         // m/s2 more weight on the limbs and the head of a landed body: the library's damping lets them topple in slow motion
   public static float pressTime = 2.5F;    // s of it at most
   public static float strength = 1F;       // the player's setting
   public static float airPull = 320F;      // 1/s2, the extra pull while thrown through the air, towards the flailing pose
   public static float airReach = 1F;       // size of that motion, 0 = none
   public static float airTurn = 13F;       // rad/s of it at the top of the flight; faster on the way up, slower on the way down

   private static final float SOFT = 0.4F, HARD = 0.1F; // share of the range the push is spread over
   private static final float MAX_RATE = 25F; // rad/s: bodies faster than this are being thrown about by the solver

   private final int[] type = new int[JOINTS], a = new int[JOINTS], b = new int[JOINTS];
   private final float[][] fa = new float[JOINTS][], fb = new float[JOINTS][];
   private final float[] limit = new float[JOINTS * 3], target = new float[JOINTS];
   private final float[][] rest = new float[JOINTS][], manA = new float[JOINTS][], manB = new float[JOINTS][];
   private final float[] armA = new float[JOINTS], armB = new float[JOINTS];
   private final float[] softLo = new float[JOINTS], softHi = new float[JOINTS];
   private final float[] mass = new float[PARTS], axial = new float[PARTS], cross = new float[PARTS];
   public final int joints;
   private float endScale;

   private static final float FAST = 4F; // m/s
   private static final float SPEED_OVER = 0.08F; // s

   /** One ragdoll's memory between steps. */
   public static final class State {
      final float[] prev = new float[PARTS * 7];
      final float[] omega = new float[PARTS * 3], speed = new float[PARTS * 3], mark = new float[PARTS * 3];
      float since;
      boolean slow;
      public boolean seen;
      /** Seconds since the last hit, and since the ragdoll started. */
      public float sinceHit, age;
      /** A part moved faster than {@link #FAST} at the last step: near the speed the library cuts parts down to when it is read. */
      public boolean fast;
      /** How much the body is flying, 0..1, where its limbs are in the motion, and the lowest any part has been. */
      public float air, phase, floor = Float.MAX_VALUE;
      /** Seconds the torso has been slow. */
      public float landed;
      /** 0..1: lies on a car and moves with it, so its speed over the ground says nothing. */
      public float ride;
      /** Hangs in somebody's hands ({@link RagdollDrag}): neither thrown through the air nor landed. */
      public boolean held;
      /** Bit p: part p has been torn off ({@link RagdollLimbs}), its joint pulls no more. */
      public int cut;

      /** Keeps the muscles from letting go any further than {@code s} seconds after a hit: the body is still falling. */
      public void calm(float s) {
         this.sinceHit = Math.min(this.sinceHit, s);
      }

      public void reset() {
         this.seen = this.fast = false;
         this.sinceHit = this.age = this.air = this.landed = this.since = 0F;
         this.slow = false;
         this.floor = Float.MAX_VALUE;
      }
   }

   /**
    * @param jointData the joints as media/scripts/ragdolls lists them, {@link #JOINT_FLOATS} each
    * @param meant the same joints with frames in the person's own axes ({@link RagdollJoints#MEANT}; the same array for the game's joints)
    * @param parts mass (kg), length and radius of the eleven bodies
    */
   public RagdollMuscles(float[] jointData, float[] meant, float[] parts) {
      for (int p = 0; p < PARTS; p++) {
         float m = parts[p * 3], l = parts[p * 3 + 1], r = parts[p * 3 + 2];
         this.mass[p] = m;
         this.axial[p] = 0.5F * m * r * r;
         this.cross[p] = m * (3F * r * r + l * l) / 12F;
      }
      this.joints = Math.min(JOINTS, jointData.length / JOINT_FLOATS);
      for (int j = 0; j < this.joints; j++) {
         int o = j * JOINT_FLOATS;
         this.type[j] = (int)jointData[o];
         this.a[j] = (int)jointData[o + 1];
         this.b[j] = (int)jointData[o + 2];
         this.fa[j] = euler(jointData[o + 3], jointData[o + 4], jointData[o + 5]);
         this.fb[j] = euler(jointData[o + 6], jointData[o + 7], jointData[o + 8]);
         this.armA[j] = len(jointData[o + 9], jointData[o + 10], jointData[o + 11]);
         this.armB[j] = len(jointData[o + 12], jointData[o + 13], jointData[o + 14]);
         System.arraycopy(meant, o + 15, this.limit, j * 3, 3); // the everyday range; the library's own stop lies further out (RagdollJoints)
         this.manA[j] = euler(meant[o + 3], meant[o + 4], meant[o + 5]);
         this.manB[j] = euler(meant[o + 6], meant[o + 7], meant[o + 8]);
         this.neutral(j);
      }
   }

   /** NASA's neutral body posture, as far as the joint's own limits allow it (75 % of them). */
   private void neutral(int j) {
      float lo = this.limit[j * 3], hi = this.limit[j * 3 + 1];
      int part = this.b[j];
      this.softLo[j] = this.softHi[j] = SOFT;
      if (this.type[j] == HINGE) {
         float want = part == 1 ? 0.2F : part == 4 || part == 6 ? 0.75F : 1.1F;
         this.target[j] = Math.max(lo + 0.1F * (hi - lo), Math.min(hi - 0.25F * (hi - lo), want));
         if (part != 1) {
            this.softLo[j] = HARD; // straight knee or elbow: bone on bone
         }
         return;
      }
      this.rest[j] = this.cone(j, 0F, 0F);
   }

   /** The pose a cone joint is pulled to; with {@code air} the limbs reach and circle ({@code phase}) like those of someone falling. */
   private float[] cone(int j, float air, float phase) {
      // the rotation wanted of B against A in the person's own axes (x right, y up, -z forward)
      int part = this.b[j];
      float[] want;
      if (part == 2) {
         want = rotvec(-0.3F + 0.5F * air, 0F, 0F); // head slightly forward; back while falling
      } else if (part == 3 || part == 5) {
         float kick = (float)Math.sin(part == 3 ? phase : phase + 2.7F);
         want = rotvec(0.6F + air * 0.6F * kick, 0F, (part == 3 ? -1F : 1F) * (0.12F + 0.25F * air)); // thighs forward, a little apart
      } else {
         // the arm's y runs to the hand: from straight out to the side, down and forward
         float side = part == 7 ? -1F : 1F;
         float turn = part == 7 ? phase * 0.9F : phase * 1.1F + 1.9F;
         float forward = 0.6F + air * 0.8F * (float)Math.cos(turn), up = -0.7F + air * (0.7F + 0.8F * (float)Math.sin(turn));
         want = mul(mul(rotvec(0F, side * forward, 0F), rotvec(0F, 0F, side * up)), rotvec(0F, 0F, side * -1.5707964F));
      }
      return this.clampToRange(j, mul(mul(conj(this.manA[j]), want), this.manB[j]));
   }

   /** The strength of the pull this long after the last hit. */
   public static float tone(float sinceHit) {
      return (toneRest + (tonePull - toneRest) * (float)Math.exp(-sinceHit / toneFade)) * strength;
   }

   /** Makes the pose {@code body} lies in the posture the joints are pulled to, as far as their everyday range allows it. */
   public void posture(float[] body) {
      for (int j = 0; j < this.joints; j++) {
         if (this.type[j] == HINGE) {
            float lo = this.limit[j * 3], hi = this.limit[j * 3 + 1];
            this.target[j] = Math.max(lo + 0.05F * (hi - lo), Math.min(hi - 0.1F * (hi - lo), this.hingeAngle(j, body)));
         } else {
            this.rest[j] = this.clampToRange(j, this.relative(j, body));
         }
      }
   }

   /** The body has landed and its raised limbs are still coming down ({@link #weight}). */
   public static boolean landing(State s) {
      return s.landed >= landTime && s.landed <= landTime + pressTime;
   }

   /** The impulse downwards a limb or the head gets in a step while {@link #landing}. */
   public static float weight(int part, float dt) {
      return part < 2 ? 0F : press * dt * RagdollSolid.MASS[part] / RagdollSolid.SPEED_PER_IMPULSE;
   }

   /** The muscles have let go since the last hit: {@link #step} has nothing to do. */
   public boolean quiet(State s) {
      return s.sinceHit >= quietTo && !landing(s);
   }

   /**
    * Adds this step's angular impulses (33 floats, world space) for a ragdoll to {@code out}, which it clears first.
    *
    * @return false when there is nothing to apply
    */
   public boolean step(State s, float[] body, float dt, float[] out) {
      java.util.Arrays.fill(out, 0F);
      if (!s.seen) {
         System.arraycopy(body, 0, s.prev, 0, s.prev.length);
         for (int i = 0; i < s.mark.length; i++) {
            s.mark[i] = body[i / 3 * 7 + i % 3];
         }
         s.since = 0F;
         s.seen = true;
         return false;
      }
      s.fast = false;
      for (int p = 0; p < PARTS; p++) {
         omega(s.prev, body, p * 7 + 3, dt, s.omega, p * 3);
         float x = body[p * 7] - s.prev[p * 7], y = body[p * 7 + 1] - s.prev[p * 7 + 1], z = body[p * 7 + 2] - s.prev[p * 7 + 2];
         s.fast |= x * x + y * y + z * z > FAST * FAST * dt * dt;
      }
      float vx = (body[0] - s.prev[0]) / dt, vy = (body[1] - s.prev[1]) / dt, vz = (body[2] - s.prev[2]) / dt; // the pelvis
      System.arraycopy(body, 0, s.prev, 0, s.prev.length);
      s.age += dt;
      if ((s.since += dt) >= SPEED_OVER) { // a position only resolves 8 mm at the map's coordinates: 0.8 m/s in one step
         for (int p = 0; p < PARTS; p++) {
            for (int i = 0; i < 3; i++) {
               s.speed[p * 3 + i] = (body[p * 7 + i] - s.mark[p * 3 + i]) / s.since;
               s.mark[p * 3 + i] = body[p * 7 + i];
            }
         }
         s.since = 0F;
         s.slow = !s.held && s.age > 0.3F && slow(s, 0) && slow(s, 3); // hips and chest
      }
      s.landed = s.slow ? s.landed + dt : 0F;
      boolean down = s.landed >= landTime;
      s.sinceHit += down ? dt * release : dt;
      this.fly(s, vy, vx * vx + vy * vy + vz * vz, body, dt);
      float quiet = Math.max(0F, Math.min(1F, (quietTo - s.sinceHit) / (quietTo - quietFrom)));
      float ramp = quiet * Math.min(1F, Math.max(0F, (s.age - 0.03F) / 0.12F)); // the library first pulls the joints together
      if (ramp <= 0F) {
         return false;
      }
      float k = tone(s.sinceHit) + airPull * s.air * strength;
      float limp = Math.min(1F, s.sinceHit / limpAfter);
      float c = 2F * damping * (float)Math.sqrt(k) + friction * limp * strength * (down ? landFriction : 1F);
      this.endScale = strength * (1F + (limpLimit - 1F) * limp);
      for (int j = 0; j < this.joints; j++) {
         if ((s.cut >> j + 1 & 1) != 0) {
            continue;
         }
         if (this.type[j] == HINGE) {
            this.hinge(j, s, body, k, c, dt * ramp, out);
         } else {
            this.cone(j, s, body, k, c, dt * ramp, out);
         }
      }
      return true;
   }

   /** The angle of hinge {@code j}, as the library measures it against the script's limits. */
   public float hingeAngle(int j, float[] body) {
      float[] r = this.relative(j, body);
      return -2F * (float)Math.atan2(r[3] < 0F ? -r[2] : r[2], Math.abs(r[3]));
   }

   /** How far joint {@code j} is into its range: 1 = at a limit (hinges: distance from the middle). */
   public float use(int j, float[] body) {
      if (this.type[j] == HINGE) {
         float lo = this.limit[j * 3], hi = this.limit[j * 3 + 1];
         return Math.abs(this.hingeAngle(j, body) - (lo + hi) * 0.5F) / ((hi - lo) * 0.5F);
      }
      float[] w = new float[3];
      swingTwist(this.relative(j, body), w);
      return Math.max(swingUse(j, w), Math.abs(w[0]) / this.limit[j * 3 + 2]);
   }

   private float swingUse(int j, float[] w) {
      float y = w[1] / this.limit[j * 3 + 1], z = w[2] / this.limit[j * 3];
      return (float)Math.sqrt(y * y + z * z);
   }

   private float[] relative(int j, float[] body) {
      return mul(conj(mul(quat(body, this.a[j]), this.fa[j])), mul(quat(body, this.b[j]), this.fb[j]));
   }

   private static boolean slow(State s, int o) {
      return s.speed[o] * s.speed[o] + s.speed[o + 1] * s.speed[o + 1] + s.speed[o + 2] * s.speed[o + 2] < landSpeed * landSpeed;
   }

   /** Whether the body is flying: the pelvis fast and well above the lowest place it has been, or dropping; eased over a few hundredths of a second. */
   private void fly(State s, float vy, float speed2, float[] body, float dt) {
      for (int p = 0; p < PARTS; p++) {
         s.floor = Math.min(s.floor, body[p * 7 + 1]);
      }
      float thrown = clamp01((float)Math.sqrt(speed2) / 2F - 1F) * clamp01((body[1] - s.floor - 0.3F) / 0.3F), drop = clamp01((-vy - 2.5F) / 1.5F);
      float want = s.age < 0.02F || airReach <= 0F ? 0F : s.held ? 0F : Math.max(thrown, drop) * (1F - s.ride);
      s.air += (want - s.air) * Math.min(1F, dt / 0.03F);
      if (s.air < 0.02F) {
         s.air = 0F;
         return;
      }
      if (s.phase == 0F) {
         s.phase = 1F + Math.abs(body[0] * 37F + body[2] * 23F) % 6.2831853F; // no two bodies alike
      }
      s.phase += airTurn * Math.max(0.6F, Math.min(1.5F, 1F + 0.25F * vy)) * dt;
   }

   private static float clamp01(float v) {
      return v < 0F ? 0F : Math.min(v, 1F);
   }

   private void hinge(int j, State s, float[] body, float k, float c, float dt, float[] out) {
      float[] omega = s.omega;
      float[] axis = rotate(mul(quat(body, this.a[j]), this.fa[j]), 0F, 0F, 1F);
      int a = this.a[j] * 3, b = this.b[j] * 3;
      float rate = 0F;
      for (int i = 0; i < 3; i++) {
         rate -= axis[i] * (omega[b + i] - omega[a + i]);
      }
      if (Math.abs(rate) > MAX_RATE) {
         return;
      }
      float angle = this.hingeAngle(j, body), lo = this.limit[j * 3], hi = this.limit[j * 3 + 1];
      float want = this.target[j];
      if (s.air > 0F) {
         int part = this.b[j];
         float swing = part == 1 ? -0.5F : part == 4 ? 0.7F * (float)Math.sin(s.phase - 1.2F) : part == 6 ? 0.7F * (float)Math.sin(s.phase + 1.5F)
               : 0.6F * (float)Math.sin(part == 8 ? s.phase : s.phase * 1.2F + 2F);
         want = Math.max(lo + 0.1F * (hi - lo), Math.min(hi - 0.2F * (hi - lo), want + swing * s.air * airReach));
      }
      float accel = k * (want - angle) - c * rate
            + end((lo + this.softLo[j] * (hi - lo) - angle) / (this.softLo[j] * (hi - lo)), -rate)
            - end((angle - hi + this.softHi[j] * (hi - lo)) / (this.softHi[j] * (hi - lo)), rate);
      this.apply(j, body, -axis[0] * accel * dt, -axis[1] * accel * dt, -axis[2] * accel * dt, out);
   }

   private void cone(int j, State s, float[] body, float k, float c, float dt, float[] out) {
      float[] omega = s.omega;
      int a = this.a[j] * 3, b = this.b[j] * 3;
      float ox = omega[b] - omega[a], oy = omega[b + 1] - omega[a + 1], oz = omega[b + 2] - omega[a + 2];
      if (ox * ox + oy * oy + oz * oz > MAX_RATE * MAX_RATE) {
         return;
      }
      float[] rel = this.relative(j, body), w = new float[3];
      float[] goal = s.air > 0F ? this.cone(j, s.air * airReach, s.phase) : this.rest[j];
      float[] err = log(mul(goal, conj(rel))); // what is left to the neutral posture, in the joint's frame
      float[] frame = mul(quat(body, this.a[j]), this.fa[j]);
      float[] v = rotate(conj(frame), ox, oy, oz);
      float x = k * err[0] - c * v[0], y = k * err[1] - c * v[1], z = k * err[2] - c * v[2];
      swingTwist(rel, w);
      float span = this.limit[j * 3 + 2], p = (Math.abs(w[0]) / span - 1F + SOFT) / SOFT, side = Math.signum(w[0]);
      x -= side * end(p, side * v[0]);
      float use = this.swingUse(j, w);
      if (use > 1F - SOFT) {
         float ny = w[1], nz = w[2], n = (float)Math.sqrt(ny * ny + nz * nz);
         ny /= n;
         nz /= n;
         float push = end((use - 1F + SOFT) / SOFT, ny * v[1] + nz * v[2]);
         y -= ny * push;
         z -= nz * push;
      }
      float[] t = rotate(frame, x * dt, y * dt, z * dt);
      this.apply(j, body, t[0], t[1], t[2], out);
   }

   /** The push back at {@code p} (0 = start of the soft zone, 1 = the limit) while moving into it at {@code speed}. */
   private float end(float p, float speed) {
      if (p <= 0F) {
         return 0F;
      }
      p = Math.min(p, 2F); // past 1 = forced beyond the everyday range, like a stretch under load: the push keeps growing
      return (limitPush * p * p + (speed > 0F ? limitDamp * Math.min(p, 1F) * speed : 0F)) * this.endScale;
   }

   private float[] clampToRange(int j, float[] q) {
      float[] w = new float[3];
      swingTwist(q, w);
      float use = this.swingUse(j, w), s = use > 0.6F ? 0.6F / use : 1F, span = this.limit[j * 3 + 2] * 0.6F;
      return mul(rotvec(0F, w[1] * s, w[2] * s), rotvec(Math.max(-span, Math.min(span, w[0])), 0F, 0F));
   }

   /** A wanted change of the relative angular velocity as equal and opposite angular impulses. */
   private void apply(int j, float[] body, float x, float y, float z, float[] out) {
      float n = len(x, y, z);
      if (n < 1.0E-5F) {
         return;
      }
      int a = this.a[j], b = this.b[j];
      float mu = this.mass[a] * this.mass[b] / (this.mass[a] + this.mass[b]);
      float inv = 1F / this.inertia(a, body, x / n, y / n, z / n, mu * this.armA[j] * this.armA[j])
            + 1F / this.inertia(b, body, x / n, y / n, z / n, mu * this.armB[j] * this.armB[j]);
      out[b * 3] += x / inv;
      out[b * 3 + 1] += y / inv;
      out[b * 3 + 2] += z / inv;
      out[a * 3] -= x / inv;
      out[a * 3 + 1] -= y / inv;
      out[a * 3 + 2] -= z / inv;
   }

   /** Part {@code p}'s moment of inertia about a world axis; {@code pivot} = what swinging it round the joint adds across it. */
   private float inertia(int p, float[] body, float x, float y, float z, float pivot) {
      float[] l = rotate(quat(body, p), 0F, 1F, 0F);
      float d = l[0] * x + l[1] * y + l[2] * z;
      d *= d;
      return this.axial[p] * d + (this.cross[p] + pivot) * (1F - d);
   }

   /** An angular impulse that changes part {@code p}'s spin by about {@code (x, y, z)} rad/s, added to {@code out}. */
   public void spin(int p, float[] body, float x, float y, float z, float[] out) {
      float n = len(x, y, z);
      if (n > 1.0E-5F) {
         float i = this.inertia(p, body, x / n, y / n, z / n, 0F);
         out[p * 3] += x * i;
         out[p * 3 + 1] += y * i;
         out[p * 3 + 2] += z * i;
      }
   }

   /**
    * The limbs' answer to a hit along the unit vector {@code d}: arms thrown with it, thighs against it (the feet hold), each limb with
    * its own share ({@code dice}, 4 x 0..1), the hit part left to the hit itself.
    */
   public void kick(float[] body, int hitPart, float dx, float dy, float dz, float speed, float[] dice, float[] out) {
      int[] limb = {7, 9, 3, 5};
      for (int i = 0; i < 4; i++) {
         int p = limb[i];
         if (p == hitPart || p + 1 == hitPart) {
            continue;
         }
         float[] tip = rotate(quat(body, p), 0F, i < 2 ? 1F : -1F, 0F);
         float s = speed * (0.4F + 1.2F * dice[i]) * (i < 2 ? 1F : -0.6F);
         this.spin(p, body, (tip[1] * dz - tip[2] * dy) * s, (tip[2] * dx - tip[0] * dz) * s, (tip[0] * dy - tip[1] * dx) * s, out);
      }
   }

   // ---- quaternions (x, y, z, w)

   static void omega(float[] prev, float[] now, int o, float dt, float[] out, int at) {
      float px = -prev[o], py = -prev[o + 1], pz = -prev[o + 2], pw = prev[o + 3], x = now[o], y = now[o + 1], z = now[o + 2], w = now[o + 3];
      float[] d = log(new float[] {w * px + x * pw + y * pz - z * py, w * py - x * pz + y * pw + z * px, w * pz + x * py - y * px + z * pw,
            w * pw - x * px - y * py - z * pz});
      out[at] = d[0] / dt;
      out[at + 1] = d[1] / dt;
      out[at + 2] = d[2] / dt;
   }

   /** Swing (rotation vector in y, z) and twist (about x, into w[0]) with swing applied after twist. */
   private static float[] swingTwist(float[] q, float[] w) {
      float x = q[0], c = q[3];
      if (c < 0F) {
         x = -x;
         c = -c;
      }
      w[0] = 2F * (float)Math.atan2(x, c);
      float[] s = log(mul(q, rotvec(-w[0], 0F, 0F)));
      w[1] = s[1];
      w[2] = s[2];
      return w;
   }

   static float[] log(float[] q) {
      float s = len(q[0], q[1], q[2]), w = q[3], f;
      if (s < 1.0E-6F) {
         f = w < 0F ? -2F : 2F;
      } else {
         f = 2F * (float)Math.atan2(w < 0F ? -s : s, Math.abs(w)) / s;
      }
      return new float[] {q[0] * f, q[1] * f, q[2] * f};
   }

   static float[] rotvec(float x, float y, float z) {
      float a = len(x, y, z), s = a < 1.0E-6F ? 0.5F : (float)Math.sin(a * 0.5F) / a;
      return new float[] {x * s, y * s, z * s, (float)Math.cos(a * 0.5F)};
   }

   /** btMatrix3x3::setEulerZYX: about x first, then y, then z. */
   static float[] euler(float x, float y, float z) {
      return mul(rotvec(0F, 0F, z), mul(rotvec(0F, y, 0F), rotvec(x, 0F, 0F)));
   }

   private static float[] quat(float[] body, int p) {
      return new float[] {body[p * 7 + 3], body[p * 7 + 4], body[p * 7 + 5], body[p * 7 + 6]};
   }

   static float[] conj(float[] q) {
      return new float[] {-q[0], -q[1], -q[2], q[3]};
   }

   static float[] mul(float[] a, float[] b) {
      return new float[] {a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1], a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
            a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3], a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2]};
   }

   static float[] rotate(float[] q, float x, float y, float z) {
      float tx = 2F * (q[1] * z - q[2] * y), ty = 2F * (q[2] * x - q[0] * z), tz = 2F * (q[0] * y - q[1] * x);
      return new float[] {x + q[3] * tx + q[1] * tz - q[2] * ty, y + q[3] * ty + q[2] * tx - q[0] * tz, z + q[3] * tz + q[0] * ty - q[1] * tx};
   }

   private static float len(float x, float y, float z) {
      return (float)Math.sqrt(x * x + y * y + z * z);
   }
}
