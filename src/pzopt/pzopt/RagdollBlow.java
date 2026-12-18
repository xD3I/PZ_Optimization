package pzopt;

/**
 * {@code ragdollMelee}, the maths: how hard a melee blow or a shove pushes a body, where and which way. Sources of the momentum (N s = kg m/s):
 * <ul>
 * <li>Swings: Sprenger et al., "The influence of striking object characteristics on the impact energy", Int J Legal Med 2016 (1,170 blows of 13 people on a pendulum): 67 to
 * 312 J for men by object, the most with one of 1.3 kg. A swing is given 300 J with both hands and 150 J with one, so a heavier weapon is slower but still
 * pushes more: p = sqrt(2 E m). A bat comes to 28 N s, a sledgehammer to 48, a hammer to 17.</li>
 * <li>Stabs: Chadwick et al., "Biomechanics of knife stab attacks", Forensic Sci Int 1999: 69 J (95th percentile) behind a thrust. A spear is a thrust with both hands.</li>
 * <li>Shoves: Feldmann et al., "Forward propagation of a push through a row of people" (arXiv 2503.19104): strong two-handed pushes measured at 75 to 110 N s and more.</li>
 * </ul>
 * One unit of the library's impulse is one N s on the 70 kg body (measured, {@link RagdollSolid#SPEED_PER_IMPULSE}), so these go in as they are.
 *
 * <p>A body that is hit does not sink together where it stands: half of the blow ({@link #stiff}) turns it about its feet like a post, as a standing person's legs and
 * back do, the rest goes to the part that was hit, so the head snaps round before the body follows. Pure arithmetic, no game class: tools/ragdollrig/Blows runs it against the library
 * offline, RagdollBlowTest checks it. Bodies as in {@link RagdollMuscles}: metres, y up, x and z the map's x and y. The game side is {@link RagdollMelee}.
 */
public final class RagdollBlow {
   public static final int PARTS = RagdollMuscles.PARTS;
   public static final int PELVIS = 0, CHEST = 1, HEAD = 2, L_CALF = 4, R_CALF = 6;
   /** How the weapon moves. */
   public static final int SWING = 0, STAB = 1, THRUST = 2, SHOVE = 3;
   /** Which way it goes past the attacker's line to the target. */
   public static final int STRAIGHT = 0, TO_LEFT = 1, TO_RIGHT = 2, DOWN = 3, UP = 4;

   /** Tunables; the defaults are the shipped ones. */
   public static float thud = 0.25F;
   public static float scale = 1.7F;       // of every blow: a shove then throws a body as far as the game's fall clip does (1.5 m)
   public static float stiff = 0.5F;       // share of a blow that turns the whole body about its feet
   public static float twoHands = 300F, oneHand = 150F, stab = 69F, thrust = 93F; // J
   public static float working = 0.65F;    // share of a weapon's weight that moves at the striking end's speed
   public static float shove = 100F;       // N s
   public static float across = 0.6F;      // sine of a swing's angle to the line between the two
   public static float floor = 0.35F;      // share of a blow a body lying on the ground is moved by
   public static float limbs = 0.06F;      // rad/s the limbs that were not hit are thrown at, per N s
   public static float buckle = 1.6F;       // m/s the knees of a body give way at that a weak blow fells
   public static float buckleBelow = 40F;   // N s, times scale: a stronger blow throws it over anyway
   /** Height of a standing body's part from which it is thrown over, m: below, the legs go. */
   private static final float KNEE = 0.6F;

   private RagdollBlow() {
   }

   /** N s of one blow with a weapon of this weight (kg; the game's weights, which count bulk a little). */
   public static float momentum(int kind, float weight, boolean bothHands) {
      float m = working * Math.max(0.1F, Math.min(12F, weight)); // NaN: the least
      m = m > 0F ? m : working * 0.1F;
      return switch (kind) {
         case SHOVE -> shove;
         case STAB -> (float)Math.sqrt(2F * stab * m);
         case THRUST -> (float)Math.sqrt(2F * thrust * m);
         default -> (float)Math.sqrt(2F * (bothHands ? twoHands : oneHand) * m);
      };
   }

   /** The unit direction a blow pushes in, from the attacker's unit direction (fx, fz) to the target: 3 floats, y up. */
   public static void direction(int way, float fx, float fz, float[] out) {
      float s = way == TO_LEFT ? -across : way == TO_RIGHT ? across : 0F; // right of (fx, fz) on the map is (-fz, fx)
      float up = way == DOWN ? -0.7F : way == UP ? 0.6F : 0F;
      float f = (float)Math.sqrt(Math.max(0F, 1F - s * s - up * up));
      out[0] = fx * f - fz * s;
      out[1] = up;
      out[2] = fz * f + fx * s;
   }

   /**
    * The impulses of one blow on a body, 3 floats a part added to {@code out}: {@code j} N s in the unit direction d on {@code part}. {@code lying}: it is on the ground
    * already, nothing turns about its feet.
    */
   public static void strike(float[] b, int part, float dx, float dy, float dz, float j, boolean lying, float[] out) {
      if (part < 0 || part >= PARTS || !(j > 0F) || !Float.isFinite(j + dx + dy + dz)) {
         return;
      }
      j *= scale;
      if (lying) {
         local(part, dx, Math.max(0F, dy), dz, j * floor, out);
         return;
      }
      float low = Math.min(b[L_CALF * 7 + 1], b[R_CALF * 7 + 1]) - 0.3F, h = b[part * 7 + 1] - low; // the feet
      local(part, dx, dy, dz, j * (1F - stiff), out);
      float flat = (float)Math.sqrt(dx * dx + dz * dz);
      if (h < KNEE || !(flat > 0F)) { // the legs go from under it: the hips after them, the upper body stays behind
         for (int p = 3; p <= 6; p++) {
            add(p, dx * j * stiff * 0.25F, 0F, dz * j * stiff * 0.25F, out);
         }
         return;
      }
      float inertia = 0F; // over the body's mass
      for (int p = 0; p < PARTS; p++) {
         float y = Math.max(0F, b[p * 7 + 1] - low);
         inertia += RagdollSolid.MASS[p] * y * y;
      }
      float turn = j * stiff * h / Math.max(0.3F, inertia); // speed at 1 m over the feet, as an impulse on the whole body
      for (int p = 0; p < PARTS; p++) {
         float y = Math.max(0F, b[p * 7 + 1] - low);
         add(p, dx * turn * y * RagdollSolid.MASS[p], 0F, dz * turn * y * RagdollSolid.MASS[p], out);
      }
   }

   /**
    * The knees give: what fells somebody whom the blow itself hardly moves (a knife). In the library a body without a push stands on its own legs for more than a second,
    * its joints' friction holds it. The knees go the way the body faces, the hips down and a little back; less for a stronger blow. Adds to {@code out}.
    */
   public static void knees(float[] b, float j, float[] out) {
      float share = buckle * Math.max(0F, 1F - j / buckleBelow);
      float rx = b[9 * 7] - b[7 * 7], rz = b[9 * 7 + 2] - b[7 * 7 + 2], n = (float)Math.sqrt(rx * rx + rz * rz); // from shoulder to shoulder
      if (!(share > 0F) || !(n > 0.05F)) {
         return;
      }
      float fx = rz / n, fz = -rx / n;
      for (int p = 0; p < PARTS; p++) {
         boolean thigh = p == 3 || p == 5, calf = p == 4 || p == 6;
         float m = RagdollSolid.MASS[p] / RagdollSolid.SPEED_PER_IMPULSE * share, f = thigh ? 1F : calf ? 0.6F : p == PELVIS ? -0.3F : 0F;
         add(p, fx * f * m, calf ? 0F : -0.8F * m, fz * f * m, out);
      }
   }

   /** The part that was hit, no faster than it can go through a wall; what it cannot take goes to the part it hangs on. */
   private static void local(int part, float dx, float dy, float dz, float j, float[] out) {
      for (int p = part, n = 0; n < 6 && j > 0F; n++) {
         float most = RagdollSolid.partSpeed * 0.75F * RagdollSolid.MASS[p] / RagdollSolid.SPEED_PER_IMPULSE, now = Math.min(j, most);
         add(p, dx * now, dy * now, dz * now, out);
         j -= now;
         p = PARENT[p];
      }
   }

   private static final int[] PARENT = {1, 0, 1, 0, 3, 0, 5, 1, 7, 1, 9};

   private static void add(int p, float x, float y, float z, float[] out) {
      out[p * 3] += x;
      out[p * 3 + 1] += y;
      out[p * 3 + 2] += z;
   }

   /** m/s: no part leaves the game's fall clip faster (the clips drop a head at up to 4 m/s; a jump of the character is not a throw). */
   public static float carryMost = 4F;

   /**
    * The motion a body still has when its ragdoll takes over from the game's fall clip: what each part was doing on the screen, the clip's travel over the map (its deferred
    * movement), its tipping and its collapse, at once. {@code vel}: 3 floats a part, m/s, y up, x and z the map's x and y (the animated bones of the parts over the last frames).
    * As impulses (3 floats a part, N s) added to {@code out}; each part at most {@link #carryMost}.
    */
   public static void carry(float[] vel, float[] out) {
      for (int p = 0; p < PARTS; p++) {
         float x = vel[p * 3], y = vel[p * 3 + 1], z = vel[p * 3 + 2], s = (float)Math.sqrt(x * x + y * y + z * z);
         if (!(s > 0.01F) || !Float.isFinite(s)) {
            continue;
         }
         float m = RagdollSolid.MASS[p] / RagdollSolid.SPEED_PER_IMPULSE * Math.min(1F, carryMost / s);
         add(p, x * m, y * m, z * m, out);
      }
   }

   /** rad/s for {@link RagdollMuscles#kick}. */
   public static float limbSpeed(float j) {
      return Math.min(6F, limbs * j * scale);
   }

   /** Of the blow's momentum, for the first, second, third zombie of one swing: the game gives the second half of the first one's damage, the third a third; momentum goes with the root of the energy. */
   public static float share(int hit) {
      return hit <= 0 ? 1F : (float)Math.sqrt(1.0 / (hit + 1));
   }

   /** Hips and chest have come down to the ground (no higher than {@link #thud} m over the lowest part). */
   public static boolean down(float[] b) {
      float low = b[1];
      for (int p = 1; p < RagdollMuscles.PARTS; p++) {
         low = Math.min(low, b[p * 7 + 1]);
      }
      return b[1] - low < thud && b[7 + 1] - low < thud;
   }
}
