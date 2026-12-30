package pzopt;

/**
 * {@code ragdollLimbs}, the maths: which limbs a body can lose, what tears one off, and how the one skinned mesh of a body and its clothes is drawn as two. No
 * new meshes: the bones of a limb that is gone are flattened onto a plane through its joint, carried by the bone the limb hung on (the stump); the limb is the
 * same mesh once more with every other bone drawn together into that joint. The wound is the limb's own mesh flattened onto the plane a third time, with the
 * texture of flesh. Matrices are affine, 12 floats, three rows of four (Matrix4f read as mRC, column 3 the place). Pure arithmetic; the offline rig and the unit
 * test use it as the game does. The game's side: {@link RagdollLimbs}, {@link LimbDraw}.
 */
public final class LimbCut {
   private LimbCut() {
   }

   /**
    * RagdollBodyPart: 1 everything above the waist (ragdollHalves), 2 head, 3 / 5 thighs, 4 / 6 calves, 7 / 9 upper arms, 8 / 10 forearms; the joint a part hangs on
    * is RagdollJoint part - 1. The waist is cut between Bip01_Spine, which the thighs hang on in the game's skeleton, and Bip01_Spine1 (tools/ragdollrig/Half).
    */
   public static final int PARTS = 11, FIRST = 1;
   static final int WAIST = 1;
   /** The parts that go with the upper half. */
   static final int UPPER = 1 << 2 | 1 << 7 | 1 << 8 | 1 << 9 | 1 << 10;
   static final int HEAD = 2;
   /** The first bone of the limb, the bone the stump goes with, the bone its axis points to (null: away from the stump's bone). */
   static final String[] BONE = {null, "Bip01_Spine1", "Bip01_Head", "Bip01_L_Thigh", "Bip01_L_Calf", "Bip01_R_Thigh", "Bip01_R_Calf", "Bip01_L_UpperArm", "Bip01_L_Forearm", "Bip01_R_UpperArm", "Bip01_R_Forearm"};
   static final String[] STUMP = {null, "Bip01_Spine", "Bip01_Neck", "Bip01_Pelvis", "Bip01_L_Thigh", "Bip01_Pelvis", "Bip01_R_Thigh", "Bip01_L_Clavicle", "Bip01_L_UpperArm", "Bip01_R_Clavicle", "Bip01_R_UpperArm"};
   static final String[] NEXT = {null, "Bip01_Neck", null, "Bip01_L_Calf", "Bip01_L_Foot", "Bip01_R_Calf", "Bip01_R_Foot", "Bip01_L_Forearm", "Bip01_L_Hand", "Bip01_R_Forearm", "Bip01_R_Hand"};
   /** How much of the limb's first bone stays on the body. */
   static final float[] STAY = {0F, 0F, 0F, 0.22F, 0F, 0.22F, 0F, 0.18F, 0F, 0.18F, 0F};
   /** How wide the flesh is, of the limb's widest. */
   static final float[] CAP = {0F, 0.72F, 0.45F, 0.62F, 0.66F, 0.62F, 0.66F, 0.78F, 0.85F, 0.78F, 0.85F};

   /** What an instance of a body's model is drawn as: kind + part. 0 = as the state says. */
   public static final int LIMB = 16, CAP_BODY = 32, CAP_LIMB = 48, BONE_BODY = 64, BONE_LIMB = 80;

   /**
    * What it takes to tear a part off, in {@link RagdollForce}'s units on that one part (a whole shotgun shell is 227, a 9 mm 49, a .308 144): most of the pellets
    * of one shell. By the girth of what has to tear.
    */
   /** How wide the limb's own flesh stays when it is pressed into the stump: a head or a calf is wider than the neck or knee it sat on. */
   static final float[] PRESS = {0F, 0.8F, 0.45F, 0.8F, 0.7F, 0.8F, 0.7F, 0.95F, 0.95F, 0.95F, 0.95F};
   /** The flesh on the limb: how wide, and how far inside its end (mesh units, a man is 1 tall): where the limb has its full width. */
   static final float[] LID = {0F, 0.74F, 0.6F, 0.66F, 0.62F, 0.66F, 0.62F, 0.86F, 0.92F, 0.86F, 0.92F};
   static final float[] INSIDE = {0F, 0.02F, 0.008F, 0.05F, 0.042F, 0.05F, 0.042F, 0.016F, 0.008F, 0.016F, 0.008F};
   static final float[] STRENGTH = {0F, 360F, 150F, 175F, 155F, 175F, 155F, 160F, 135F, 160F, 135F};

   /** What one body has lost. Written by the game thread. */
   public static final class State {
      /** Bit p: part p is off. */
      public int mask;
      /** Where a limb is that still belongs to the ragdoll: from where its bones are to where it is, seen from the bone it hung on. */
      final float[][] at = new float[PARTS][], last = new float[PARTS][], before = new float[PARTS][], shown = new float[PARTS][];
      /** How the limb's first bone sat on the body when it was cut (position, quaternion; the game's units). */
      final float[][] sat = new float[PARTS][];
      /** The head's bone is headTo x (its body seen from the spine's) x headFrom, in the library's units; the last one. */
      float[] headTo, headFrom, headAt;
      /** A blade is about to take this part, towards this angle on the map. */
      volatile int wish;
      /** It does not cut but smash its way through: a sledgehammer, a pickaxe. */
      boolean wishCrush;
      /** A blast's parts that wait for a frame with time left (many bodies at once), and the speed each flies off with (x y z a part). */
      int later;
      final float[] laterFly = new float[PARTS * 3];
      float wishAngle, wishBack;
      /** What the body looked like when it was cut. */
      LimbGround.Look look;
      /** A limb lying on its own: its part, and the place of its bones by name. Nothing else of the body is drawn. */
      public int lone;
      java.util.Map<String, float[]> bones;

      public boolean off(int part) {
         return (this.mask >> part & 1) != 0;
      }

      /** Whether this limb is drawn with the body. */
      boolean flies(int part) {
         return this.off(part) && this.shown[part] != null;
      }
   }

   /** What the parts below a cut are drawn together to round its axis: arms stretched out to the sides must not show round a waist. */
   private static float under(int part) {
      return part == WAIST ? 0.12F : 0.35F;
   }

   static final int NONE = 0, EDGE = 1, BLUNT = 2;

   /**
    * ragdollHalves: how likely a killing critical blow with a hand weapon goes through the waist, by the game's own numbers of it (so other mods' weapons too): its
    * greatest damage and both hands on it. At 100 %: a katana 0.65; a sword, a wood axe 0.52; a sledgehammer 0.31; a machete 0.25; a pickaxe 0.24; an axe, a short
    * sword never. Something blunt has to be as heavy as a sledgehammer, and loses a fifth. {@code pct}: how much this body takes (ragdollLimbsPct and its build).
    */
   static float halves(int kind, float damage, float weight, boolean bothHands, float pct) {
      if (kind == NONE || kind == BLUNT && (damage < 2.5F || weight < 4F || !bothHands)) {
         return 0F;
      }
      float power = damage * (kind == BLUNT ? 0.8F : bothHands ? 1F : 0.75F) * 100F / pct;
      return power < 2.1F ? 0F : Math.min(0.65F, 0.2F + (power - 2.1F) * 0.35F);
   }

   /** The other part of the same limb: only one cut a limb. */
   static int sibling(int part) {
      return part < 3 ? 0 : (part & 1) == 1 ? part + 1 : part - 1;
   }

   static boolean may(int mask, int part) {
      int s = sibling(part);
      if (part == WAIST ? (mask & UPPER) != 0 : (UPPER >> part & 1) != 0 && (mask >> WAIST & 1) != 0) { // the upper half comes off whole, and stays whole
         return false;
      }
      return part >= FIRST && part < PARTS && (mask >> part & 1) == 0 && (s == 0 || (mask >> s & 1) == 0);
   }

   /**
    * What a shell's pellets do to one part, by the distance: close up they arrive as one lump (2.1 at 1 m, 1.6 at 2), from 4 m on they are spread and slowed
    * (0.9 at 4 m, 0.6 at 8). The game puts all nine on the part the sights are on out to 8 m (flip-limbs-aim1, flip-limbs-4).
    */
   static float lump(float far) {
      float x = Math.max(0F, far) / 2.5F;
      return 0.55F + 1.65F / (1F + x * x * x);
   }

   /** Where the force goes that is left over once {@code part} is off: to the other leg. An arm's and the head's goes past or into the trunk. */
   static int beside(int part) {
      return part < 3 || part > 6 ? 0 : part < 5 ? part + 2 : part - 2;
   }

   /**
    * The parts (a bit each) that the pushes (three floats a part) tear off. {@code pct}: how much a limb takes, 100 = {@link #STRENGTH}; {@code times}: what the
    * pushes count for ({@link #lump}). All the pellets of a shell that meet one body meet the same part (the game takes the part the sights are on for each of
    * them), so what one leg does not need goes on to the other. {@code waist}: a whole shell into the belly or the chest up close cuts the body in half.
    */
   static int torn(float[] push, int mask, float pct, float times, boolean waist) {
      float[] f = new float[PARTS];
      for (int p = FIRST; p < PARTS; p++) {
         f[p] = (float)Math.sqrt(push[p * 3] * push[p * 3] + push[p * 3 + 1] * push[p * 3 + 1] + push[p * 3 + 2] * push[p * 3 + 2]) * times;
      }
      f[WAIST] = waist ? f[WAIST] + times * (float)Math.sqrt(push[0] * push[0] + push[1] * push[1] + push[2] * push[2]) : 0F;
      int off = 0;
      while (true) {
         int best = 0;
         float most = 1F;
         for (int p = FIRST; p < PARTS; p++) {
            float r = f[p] / (STRENGTH[p] * pct / 100F);
            if (r >= most && may(mask | off, p)) {
               most = r;
               best = p;
            }
         }
         if (best == 0) {
            return off;
         }
         off |= 1 << best;
         int s = sibling(best), n = beside(best);
         float left = f[best] - STRENGTH[best] * pct / 100F + f[s];
         f[best] = f[s] = 0F;
         if (n != 0) {
            f[may(mask | off, n) ? n : sibling(n)] += left;
         }
      }
   }

   /** What a blast has to be at a part to take it: 1 = a pipe bomb (the game's explosion power 70) one square away. */
   static final float[] BLAST = {0F, 1.3F, 0.68F, 0.68F, 0.46F, 0.68F, 0.46F, 0.58F, 0.41F, 0.58F, 0.41F};

   /** The blast at a part {@code flat} squares away over the ground and {@code up} m above or below it; a standing body is hit all over, so the height counts for less. */
   static float blast(float power, float flat, float up) {
      return Math.min(2F, Math.max(0F, power) / 70F) / (float)Math.pow(Math.max(0.3F, flat * flat + 0.4F * up * up), 0.7);
   }

   /** The parts a blast takes, {@code force} and {@code luck} (0.35 to 1.8) for each of them. The {@code waist} first, then a whole leg or arm before the half of one. */
   static int blown(float[] force, float[] luck, int mask, float pct, boolean waist) {
      int off = 0;
      for (int p = FIRST; p < PARTS; p++) { // a thigh comes before its calf
         if ((p != WAIST || waist) && may(mask | off, p) && force[p] * luck[p] * 100F / pct >= BLAST[p]) {
            off |= 1 << p;
         }
      }
      return off;
   }

   /** How many limbs a car takes that meets a body at {@code kmh}. */
   static int car(float kmh, float pct) {
      float f = kmh * kmh / (60F * 60F) * 100F / pct;
      return f >= 4F ? 3 : f >= 2.2F ? 2 : f >= 1F ? 1 : 0;
   }

   // ---- matrices ----

   static float[] one() {
      return new float[] {1F, 0F, 0F, 0F, 0F, 1F, 0F, 0F, 0F, 0F, 1F, 0F};
   }

   static float[] mul(float[] a, float[] b, float[] out) {
      for (int r = 0; r < 3; r++) {
         float x = a[r * 4], y = a[r * 4 + 1], z = a[r * 4 + 2], w = a[r * 4 + 3];
         for (int c = 0; c < 4; c++) {
            out[r * 4 + c] = x * b[c] + y * b[4 + c] + z * b[8 + c] + (c == 3 ? w : 0F);
         }
      }
      return out;
   }

   static float[] inverse(float[] m) {
      double a = m[0], b = m[1], c = m[2], d = m[4], e = m[5], f = m[6], g = m[8], h = m[9], i = m[10];
      double A = e * i - f * h, B = f * g - d * i, C = d * h - e * g, n = a * A + b * B + c * C;
      double s = Math.abs(n) < 1.0E-18 ? 0.0 : 1.0 / n;
      float[] o = {(float)(A * s), (float)((c * h - b * i) * s), (float)((b * f - c * e) * s), 0F, (float)(B * s), (float)((a * i - c * g) * s), (float)((c * d - a * f) * s), 0F,
            (float)(C * s), (float)((b * g - a * h) * s), (float)((a * e - b * d) * s), 0F};
      for (int r = 0; r < 3; r++) {
         o[r * 4 + 3] = -(o[r * 4] * m[3] + o[r * 4 + 1] * m[7] + o[r * 4 + 2] * m[11]);
      }
      return o;
   }

   /** Place and turn (quaternion xyzw) as the game makes a bone's matrix of them (math convention, v' = q v q*). */
   static float[] matrix(float x, float y, float z, float qx, float qy, float qz, float qw) {
      float n = qx * qx + qy * qy + qz * qz + qw * qw, s = n > 0F ? 2F / n : 0F;
      return new float[] {1F - s * (qy * qy + qz * qz), s * (qx * qy - qw * qz), s * (qx * qz + qw * qy), x, s * (qx * qy + qw * qz), 1F - s * (qx * qx + qz * qz), s * (qy * qz - qw * qx), y,
            s * (qx * qz - qw * qy), s * (qy * qz + qw * qx), 1F - s * (qx * qx + qy * qy), z};
   }

   /** {@code part} of the way from one place to the next; the axes keep their length. */
   static float[] blend(float[] a, float[] b, float part, float[] out) {
      if (part >= 1F || a == null) {
         System.arraycopy(b, 0, out, 0, 12);
         return out;
      }
      for (int c = 0; c < 4; c++) {
         float x = a[c] + (b[c] - a[c]) * part, y = a[4 + c] + (b[4 + c] - a[4 + c]) * part, z = a[8 + c] + (b[8 + c] - a[8 + c]) * part;
         if (c < 3) {
            float to = (float)Math.sqrt(b[c] * b[c] + b[4 + c] * b[4 + c] + b[8 + c] * b[8 + c]), n = (float)Math.sqrt(x * x + y * y + z * z);
            if (n < 0.2F * to) { // turned right round in a step
               x = b[c];
               y = b[4 + c];
               z = b[8 + c];
               n = to;
            }
            x *= to / n;
            y *= to / n;
            z *= to / n;
         }
         out[c] = x;
         out[4 + c] = y;
         out[8 + c] = z;
      }
      return out;
   }

   /**
    * In the pose the mesh was modelled in: points round the axis {@code n} (length 1) through {@code j}, {@code wide} times as far from it, {@code along} times as
    * far down it, moved down it by {@code shift}.
    */
   static float[] squash(float[] j, float[] n, float wide, float along, float shift) {
      float[] m = new float[12], u = along < 0F ? across(n) : new float[3]; // turned over, not mirrored: a mirrored triangle shows its back
      for (int r = 0; r < 3; r++) {
         float t = j[r] + shift * n[r];
         for (int c = 0; c < 3; c++) {
            m[r * 4 + c] = (r == c ? wide : 0F) + (along - wide) * n[r] * n[c] - 2F * wide * u[r] * u[c];
            t -= m[r * 4 + c] * j[c];
         }
         m[r * 4 + 3] = t;
      }
      return m;
   }

   /** A direction across {@code n}. */
   static float[] across(float[] n) {
      float[] u = Math.abs(n[0]) < 0.6F ? new float[] {0F, n[2], -n[1]} : new float[] {-n[2], 0F, n[0]};
      float l = (float)Math.sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2]);
      for (int k = 0; k < 3; k++) {
         u[k] /= l;
      }
      return u;
   }

   /** The shapes of one cut in the modelled pose. */
   static final class Shape {
      /** The stump: the limb's first bone, the bones below it. The flesh and the bone in it, on the body and on the limb. The rest of the body, for the limb. */
      final float[] first, below, rest;
      /** The rest of the body for the wounds: gathered in their own plane. */
      final float[] restBody, restLimb;
      /** [0] for the limb's first bone, [1] for the ones below it: a foot or a hand would stick out of the wound. */
      final float[][] capBody, capLimb, boneBody, boneLimb;

      /** {@code joint}, {@code next}: the places of the limb's first bone and of the one its axis points to; {@code end}: how far the limb reaches. */
      Shape(int part, float[] joint, float[] next, float end) {
         float[] n = {next[0] - joint[0], next[1] - joint[1], next[2] - joint[2]};
         float l = (float)Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
         for (int k = 0; k < 3; k++) {
            n[k] /= Math.max(1.0E-5F, l);
         }
         float cut = STAY[part] * l, thin = 0.006F / Math.max(0.05F, end), stick = (part == HEAD ? 0.008F : 0.028F) / Math.max(0.05F, end); // a small head on the neck would be a small head
         this.first = squash(joint, n, PRESS[part], STAY[part], 0F);
         this.below = squash(joint, n, 0.02F, 0F, cut - 0.004F); // to a point: a shoe or a glove would show round the wound
         this.capBody = pair(part, joint, n, CAP[part], thin, cut + 0.001F);
         this.capLimb = pair(part, joint, n, LID[part], -thin, INSIDE[part]);
         this.boneBody = pair(part, joint, n, part == HEAD || part == WAIST ? 0.16F : 0.2F, stick, cut + 0.002F);
         this.boneLimb = pair(part, joint, n, part == HEAD || part == WAIST ? 0.16F : 0.2F, -stick, INSIDE[part] - 0.002F);
         this.restBody = squash(joint, n, 1.0E-3F, 1.0E-3F, cut + 0.001F);
         this.restLimb = squash(joint, n, 1.0E-3F, 1.0E-3F, INSIDE[part] + 0.002F);
         this.rest = squash(joint, n, 1.0E-3F, 1.0E-3F, INSIDE[part] + 0.05F); // into the limb: its end is a funnel, not a cone in front of the flesh
      }

      private static float[][] pair(int part, float[] j, float[] n, float wide, float along, float shift) {
         return new float[][] {squash(j, n, wide, along, shift), squash(j, n, wide * under(part), along, shift)};
      }
   }
}
