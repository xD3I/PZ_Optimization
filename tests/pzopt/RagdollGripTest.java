package pzopt;

/** {@code ragdollDrag}: the grip holds a point without adding energy, and the drawn pose is the body's where it should be. */
public final class RagdollGripTest {
   private static final int N = RagdollMuscles.PARTS;
   private static int checks;

   public static void main(String[] args) {
      follows();
      bounded();
      still();
      pose();
      check(RagdollGrip.dragState("corpsedragged-onback") && RagdollGrip.dragState("corpseDraggedLegs-onfront") && !RagdollGrip.dragState("corpsedropped-onback") && !RagdollGrip.dragState("corpsePickUp-onback") && !RagdollGrip.dragState(""), "the drag states");
      check(RagdollGrip.legsState("corpsedraggedlegs-onback") && !RagdollGrip.legsState("corpsedragged-onback"), "held by the legs");
      steady();
      System.out.println("RagdollGripTest: " + checks + " checks passed");
   }

   private static float[] parts() {
      float[] p = new float[N * 3];
      for (int i = 0; i < N; i++) {
         p[i * 3] = 8F;
         p[i * 3 + 1] = 0.3F;
         p[i * 3 + 2] = 0.08F;
      }
      return p;
   }

   /** Eleven free rods, moved by what the grip pushes and gravity (semi-implicit Euler, the spin about the centre as a vector). */
   private static final class Free {
      final float[] b = new float[N * 7], v = new float[N * 3], w = new float[N * 3];
      float most;

      Free() {
         for (int p = 0; p < N; p++) {
            this.b[p * 7] = p;
            this.b[p * 7 + 1] = 1F;
            this.b[p * 7 + 6] = 1F;
         }
      }

      void push(int p, float jx, float jy, float jz, float rx, float ry, float rz) {
         this.v[p * 3] += jx / 8F;
         this.v[p * 3 + 1] += jy / 8F;
         this.v[p * 3 + 2] += jz / 8F;
         float i = 8F * (3F * 0.08F * 0.08F + 0.09F) / 12F;
         this.w[p * 3] += (ry * jz - rz * jy) / i;
         this.w[p * 3 + 1] += (rz * jx - rx * jz) / i;
         this.w[p * 3 + 2] += (rx * jy - ry * jx) / i;
         this.most = Math.max(this.most, (float)Math.sqrt(jx * jx + jy * jy + jz * jz));
      }

      void move(float dt, float gravity) {
         for (int p = 0; p < N; p++) {
            this.v[p * 3 + 1] -= p == 7 ? gravity * dt : 0F; // only the held one falls
            for (int k = 0; k < 3; k++) {
               this.b[p * 7 + k] += this.v[p * 3 + k] * dt;
               this.w[p * 3 + k] *= 0.99F;
            }
            float x = this.w[p * 3] * dt / 2, y = this.w[p * 3 + 1] * dt / 2, z = this.w[p * 3 + 2] * dt / 2, n = (float)Math.sqrt(1F + x * x + y * y + z * z);
            float[] q = RagdollPose.mul(new float[] {x / n, y / n, z / n, 1F / n}, new float[] {this.b[p * 7 + 3], this.b[p * 7 + 4], this.b[p * 7 + 5], this.b[p * 7 + 6]});
            System.arraycopy(q, 0, this.b, p * 7 + 3, 4);
         }
      }
   }

   /** A moving hand is followed closely, with the body hanging from it. */
   private static void follows() {
      Free f = new Free();
      RagdollGrip g = new RagdollGrip(new int[] {7}, new float[] {1F}, parts());
      float[] hand = {7F, 1.15F, 0F};
      g.grab(f.b, hand);
      float most = 0F;
      for (int i = 0; i < 600; i++) {
         hand[0] += i > 100 && i < 400 ? 0.01F : 0F;
         g.target(hand, 0.01F);
         g.step(f.b, 0.01F, 1F, f::push);
         f.move(0.01F, 9.8F);
         most = i > 20 ? Math.max(most, g.error) : most;
      }
      check(most < 0.06F, "the hand is never far off: " + most);
      check(g.error < 0.03F, "and close when it stands: " + g.error);
      check(g.fastest < 3F, "nothing flies: " + g.fastest);
   }

   /** A hand that is suddenly elsewhere pulls no harder than a hand can. */
   private static void bounded() {
      Free f = new Free();
      RagdollGrip g = new RagdollGrip(new int[] {7, 9}, new float[] {1F, 0.5F}, parts());
      g.grab(f.b, new float[] {7F, 1F, 0F, 9F, 1F, 0F});
      for (int i = 0; i < 300; i++) {
         g.target(new float[] {57F, 1F, 0F, 59F, 1F, 0F}, 0.01F);
         g.step(f.b, 0.01F, 1F, f::push);
         f.move(0.01F, 0F);
      }
      check(f.most <= RagdollGrip.maxForce * 0.01F * 1.001F, "impulse " + f.most);
      check(g.fastest < RagdollGrip.maxSpeed * 1.3F, "speed " + g.fastest);
      check(g.error > 1F, "and the caller can see it is far off: " + g.error);
   }

   /** Nothing is pushed while the body is where it is held, and nothing without a hold. */
   private static void still() {
      Free f = new Free();
      RagdollGrip g = new RagdollGrip(new int[] {1}, new float[] {1F}, parts());
      check(!g.step(f.b, 0.01F, 1F, f::push), "not held yet");
      g.grab(f.b, new float[] {1F, 1.1F, 0F});
      for (int i = 0; i < 50; i++) {
         g.target(new float[] {1F, 1.1F, 0F}, 0.01F);
         g.step(f.b, 0.01F, 1F, f::push);
         f.move(0.01F, 0F);
      }
      check(f.most < 1.0E-4F, "at rest: " + f.most);
      float[] off = new float[3];
      g.offset(f.b, new float[] {1.5F, 1.1F, 0F}, 0.1F, off);
      check(Math.abs(off[0] - 0.1F) < 1.0E-4F && Math.abs(off[1]) < 1.0E-4F, "the drawn shift is capped: " + off[0]);
   }

   /** Root 0 - carrier 1 - hip 2 - knee 3, and a prop 4 on the carrier. */
   private static void pose() {
      int[] parent = {-1, 0, 1, 2, 1};
      boolean[] below = RagdollPose.below(parent, 2);
      check(!below[0] && !below[1] && below[2] && below[3] && !below[4], "what hangs on the hip");
      float[] clip = {0, 0, 0, 0.5F, 0.5F, 0.5F, 0.5F, 0.1F, 0.6F, 0, 0, 0.6F, 0, 0.8F, 0, 0, 0, 0, 0, 0, 1, 0, 0.4F, 0, 0.6F, 0, 0, 0.8F, 0.2F, 0, 0, 0, 0, 0, 1};
      float[] sim = clip.clone();
      sim[7] = sim[8] = 0F; // the library keeps the carrier at the root and the way to the hip on the hip
      sim[14] = 0.3F;
      sim[15] = 0.2F;
      sim[17] = 0.28F;
      sim[20] = 0.96F;
      sim[24] = 0F;
      sim[27] = 1F;
      float[] cw = new float[35], sw = new float[35], out = new float[35], ow = new float[35];
      RagdollPose.world(parent, clip, 5, 0, 9, 0.7F, cw);
      RagdollPose.world(parent, sim, 5, 0, 9, 0.7F, sw);
      RagdollPose.blend(parent, below, 2, clip, cw, sim, sw, 0.1F, 0.02F, -0.03F, 1F, out);
      RagdollPose.world(parent, out, 5, 0, 9, 0.7F, ow);
      for (int b = 2; b < 4; b++) {
         check(Math.abs(ow[b * 7] - sw[b * 7] - 0.1F) < 1.0E-4F && Math.abs(ow[b * 7 + 1] - sw[b * 7 + 1] - 0.02F) < 1.0E-4F && Math.abs(ow[b * 7 + 2] - sw[b * 7 + 2] + 0.03F) < 1.0E-4F, "the body's place, bone " + b);
         float d = 0F;
         for (int k = 3; k < 7; k++) {
            d += ow[b * 7 + k] * sw[b * 7 + k];
         }
         check(Math.abs(d) > 0.9999F, "and its turn, bone " + b + " " + d);
      }
      check(Math.abs(ow[28] - cw[28]) < 1.0E-6F, "the prop stays with the clip");
      RagdollPose.blend(parent, below, 2, clip, cw, sim, sw, 0.1F, 0.02F, -0.03F, 0F, out);
      for (int i = 0; i < 35; i++) {
         check(Math.abs(out[i] - clip[i]) < 1.0E-5F, "nothing of it at weight 0: " + i);
      }
   }

   /** The drawn body: on the hands exactly, calm when the simulated one shivers, not left behind when it turns fast. */
   private static void steady() {
      int[] parent = {-1, 0, 1, 2, 3}, held = {3};
      boolean[] below = RagdollPose.below(parent, 2);
      var calm = new RagdollPose.Calm(5);
      var r = new java.util.Random(3);
      float[] point = {5F, 1F, 9F}, sw = new float[35], raw = new float[35], was = new float[3], rawWas = new float[3];
      float shiver = 0F, rawShiver = 0F, behind = 0F;
      for (int f = 0; f < 600; f++) {
         float turn = f < 400 ? 0.3F : 0.3F + (f - 400) / 120F * 4F; // still, then 4 rad/s
         float[] sim = new float[35];
         for (int b = 0; b < 5; b++) {
            float a = (b == 3 ? turn : 0.1F) + (b > 1 ? (r.nextFloat() - 0.5F) * 0.03F : 0F);
            sim[b * 7 + 1] = b == 0 ? 0F : 0.4F;
            sim[b * 7 + 5] = (float)Math.sin(a / 2);
            sim[b * 7 + 6] = (float)Math.cos(a / 2);
         }
         RagdollPose.world(parent, sim, 5F, 0F, 9F, 0.7F, sw);
         System.arraycopy(sw, 0, raw, 0, 35);
         RagdollPose.steady(calm, parent, below, 2, sim, sw, held, new float[] {1F}, point, 9F, 1F / 120F);
         for (int k = 0; k < 3; k++) {
            check(Math.abs(sw[21 + k] - point[k]) < 1.0E-4F, "the held bone is in the hand");
         }
         float a = 0F, c = 0F, d = 0F;
         for (int k = 0; k < 3; k++) { // the far end seen from the held bone
            float at = sw[28 + k] - sw[21 + k], rawAt = raw[28 + k] - raw[21 + k];
            a += Math.abs(at - was[k]);
            c += Math.abs(rawAt - rawWas[k]);
            d += (at - rawAt) * (at - rawAt);
            was[k] = at;
            rawWas[k] = rawAt;
         }
         if (f > 100 && f < 400) {
            shiver += a;
            rawShiver += c;
         }
         behind = f > 450 ? Math.max(behind, (float)Math.sqrt(d)) : behind;
      }
      check(shiver < 0.3F * rawShiver, "calm: " + shiver + " of " + rawShiver);
      check(behind < 0.06F, "keeps up: " + behind);
      var fresh = new RagdollPose.Calm(5);
      float[] sim = new float[35];
      for (int b = 0; b < 5; b++) {
         sim[b * 7 + 1] = 0.4F;
         sim[b * 7 + 6] = 1F;
      }
      RagdollPose.world(parent, sim, 5F, 0F, 9F, 0.7F, sw);
      float x = sw[14];
      float far = RagdollPose.steady(fresh, parent, below, 2, sim, sw, held, new float[] {1F}, new float[] {sw[21] + 2F, sw[22], sw[23]}, 0.12F, 0.01F);
      check(Math.abs(far - 0.12F) < 1.0E-5F && Math.abs(sw[14] - x - 0.12F) < 1.0E-4F, "never moved farther than allowed");
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
      checks++;
   }
}
