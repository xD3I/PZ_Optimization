package pzopt;

import java.util.ArrayList;

/** {@code ragdollPile}: bodies push each other apart gently and equally, come to rest on each other, are held by fixed ones, and a corpse's place is worked out right. */
public final class RagdollPileTest {
   private static final int N = RagdollPile.PARTS;
   private static int checks;

   public static void main(String[] args) {
      apart();
      momentum();
      rests();
      top();
      out();
      drops();
      bones();
      single();
      System.out.println("RagdollPileTest: " + checks + " checks passed");
   }

   private static void flat(RagdollPile.Body b, float x, float y, float z) {
      RagdollPile.lying(x, y, z, 1F, 0F, b.b);
   }

   /** Every part falls on its own and stands on the floor; the pile's pushes are applied as the library does. */
   private static void move(RagdollPile pile, float[][] v, float dt, float gravity) {
      for (int i = 0; i < pile.size(); i++) {
         RagdollPile.Body b = pile.bodies().get(i);
         for (int p = 0; p < N && !b.fixed; p++) {
            for (int j = 0; j < 3; j++) {
               v[i][p * 3 + j] += (b.pushed ? b.impulse[p * 3 + j] / RagdollPile.MASS[p] : 0F) + (b.braked ? b.brake[p * 3 + j] * 0F : 0F) - (j == 1 ? gravity * dt : 0F);
               b.b[p * 7 + j] += v[i][p * 3 + j] * dt;
            }
            if (b.b[p * 7 + 1] < RagdollPile.RADIUS[p] && gravity > 0F) {
               b.b[p * 7 + 1] = RagdollPile.RADIUS[p];
               v[i][p * 3 + 1] = Math.max(0F, v[i][p * 3 + 1]);
            }
         }
      }
      for (RagdollPile.Body b : pile.bodies()) {
         RagdollPile.place(b, dt);
      }
      pile.solve(dt);
   }

   private static RagdollPile two(float dy, float dz, float[][] v) {
      RagdollPile pile = new RagdollPile();
      flat(pile.add(), 0F, 0F, 0F);
      flat(pile.add(), 0F, dy, dz);
      for (RagdollPile.Body b : pile.bodies()) {
         RagdollPile.place(b, 0F);
      }
      pile.solve(0.01F);
      return pile;
   }

   private static void apart() {
      float[][] v = new float[2][N * 3];
      RagdollPile pile = two(0.04F, 0.02F, v);
      float before = RagdollPile.overlap(pile.bodies().get(0), pile.bodies().get(1), null), fastest = 0F;
      for (int i = 0; i < 300; i++) {
         move(pile, v, 0.01F, 0F);
         for (float s : v[0]) {
            fastest = Math.max(fastest, Math.abs(s));
         }
      }
      float after = RagdollPile.overlap(pile.bodies().get(0), pile.bodies().get(1), null);
      check(before > 0.1F, "two bodies in one place overlap: " + before);
      check(after < before * 0.4F, "they come apart: " + before + " -> " + after);
      check(fastest < 2F, "gently: " + fastest);
   }

   private static void momentum() {
      float[][] v = new float[2][N * 3];
      RagdollPile pile = two(0.12F, 0.03F, v);
      float x = 0F, y = 0F, z = 0F, most = 0F;
      for (RagdollPile.Body b : pile.bodies()) {
         for (int p = 0; p < N; p++) {
            x += b.impulse[p * 3];
            y += b.impulse[p * 3 + 1];
            z += b.impulse[p * 3 + 2];
            most = Math.max(most, Math.abs(b.impulse[p * 3 + 1]));
         }
      }
      check(most > 0.01F, "there is a push");
      check(Math.abs(x) + Math.abs(y) + Math.abs(z) < 0.02F, "what one body gets the other gives: " + x + " " + y + " " + z);
   }

   /** A body over a fixed one stays up there and is still in the end. */
   private static void rests() {
      RagdollPile pile = new RagdollPile();
      RagdollPile.Body low = pile.add(), high = pile.add();
      low.fixed = true;
      flat(low, 0F, 0F, 0F);
      flat(high, 0F, 0.35F, 0F);
      RagdollPile.place(low, 0F);
      RagdollPile.place(high, 0F);
      pile.solve(0.01F);
      float[][] v = new float[2][N * 3];
      boolean rested = false;
      for (int i = 0; i < 400; i++) {
         move(pile, v, 0.01F, 9.81F);
         rested |= high.rested(0.01F);
      }
      check(high.b[1] > 0.2F && high.b[1] < 0.35F, "the pelvis lies on the other's: " + high.b[1]);
      check(high.speed(0) < 0.05F, "and is still: " + high.speed(0));
      check(high.touching(), "touching");
      check(rested, "and has come to rest");
      check(!low.pushed, "a fixed body gets no pushes");
   }

   private static void top() {
      float[][] v = new float[2][N * 3];
      RagdollPile pile = two(0.12F, 0.03F, v);
      pile.bodies().get(1).top = 0.05F;
      pile.solve(0.01F);
      check(!pile.bodies().get(0).pushed && !pile.bodies().get(1).pushed, "nothing is held up above the limit");
   }

   private static void out() {
      float[][] v = new float[2][N * 3];
      RagdollPile pile = two(0.12F, 0.03F, v);
      pile.bodies().get(1).out = true;
      pile.solve(0.01F);
      check(!pile.bodies().get(0).pushed && !pile.bodies().get(1).pushed, "a body the game has just hit is left alone");
   }

   private static void drops() {
      RagdollPile.Body a = new RagdollPile.Body(), b = new RagdollPile.Body();
      a.fixed = b.fixed = true;
      flat(a, 0F, 0.4F, 0F);
      flat(b, 0F, 0F, 0F);
      RagdollPile.place(a, 0F);
      RagdollPile.place(b, 0F);
      ArrayList<RagdollPile.Body> l = new ArrayList<>();
      l.add(a);
      float free = RagdollPile.drop(a, l, 0F, 1F, false);
      check(Math.abs(free - 0.4F) < 0.02F, "nothing below: down to the floor: " + free);
      l.add(b);
      float held = RagdollPile.drop(a, l, 0F, 1F, false);
      check(held > 0.1F && held < 0.3F, "onto the one below: " + held);
      flat(a, 0F, 0.4F - held, 0F);
      RagdollPile.place(a, 0F);
      check(RagdollPile.drop(a, l, 0F, 1F, false) <= 0.041F, "and then it is held");
      flat(a, 3F, 0.4F, 0F);
      RagdollPile.place(a, 0F);
      check(RagdollPile.drop(a, l, 0F, 1F, false) > 0.38F, "one beside it does not hold it");
   }

   /** A bone along the world's x axis: its body's long axis is that, and the centre lies on it. */
   private static void bones() {
      float[] world = new float[35 * 7], out = new float[N * 7];
      for (int b = 0; b < 35; b++) {
         world[b * 7] = 5F;
         world[b * 7 + 1] = 1F;
         world[b * 7 + 6] = 1F;
      }
      RagdollPile.fromBones(world, out);
      check(Math.abs(out[3 * 7] - (5F - 0.089F)) < 1.0E-4F && Math.abs(out[3 * 7 + 1] - 1F) < 1.0E-4F, "the thigh's centre");
      float[] y = axis(out, 3);
      check(y[0] > 0.999F, "the thigh's axis: " + y[0]);
      y = axis(out, 7);
      check(y[0] < -0.999F, "the arm's axis: " + y[0]);
      RagdollPile.lying(0F, 0F, 0F, 0F, 1F, out);
      check(axis(out, 0)[2] > 0.999F, "a lying body's trunk points to its head");
      for (int p = 0; p < N; p++) {
         check(out[p * 7 + 1] >= RagdollPile.RADIUS[p] - 1.0E-5F, "it lies on the floor, not in it");
      }
   }

   private static float[] axis(float[] b, int p) {
      float x = b[p * 7 + 3], y = b[p * 7 + 4], z = b[p * 7 + 5], w = b[p * 7 + 6];
      return new float[] {2F * (x * y - w * z), 1F - 2F * (x * x + z * z), 2F * (y * z + w * x)};
   }

   /** One impulse at one point does what the push and the turn do together. */
   private static void single() {
      RagdollPile.Body b = new RagdollPile.Body();
      b.impulse[3] = 1F;
      b.impulse[4] = 2F;
      b.turn[3] = 0.2F; // at right angles to the push
      b.turn[4] = -0.1F;
      b.turn[5] = 0.3F;
      float[] o = new float[6];
      check(RagdollPile.single(b, 1, o), "there is one");
      float tx = o[4] * o[2] - o[5] * o[1], ty = o[5] * o[0] - o[3] * o[2], tz = o[3] * o[1] - o[4] * o[0];
      check(Math.abs(tx - 0.2F) < 1.0E-4F && Math.abs(ty + 0.1F) < 1.0E-4F && Math.abs(tz - 0.3F) < 1.0E-4F, "its turn: " + tx + " " + ty + " " + tz);
      check(!RagdollPile.single(b, 2, o), "and none where nothing pushes");
   }

   private static void check(boolean ok, String what) {
      checks++;
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
