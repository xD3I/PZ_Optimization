package pzopt;

/** {@code ragdollLimbs}: what tears a limb off, and the matrices a body without it is drawn with. */
public final class LimbCutTest {
   private static int failures;

   public static void main(String[] args) {
      strength();
      waist();
      matrices();
      shapes();
      if (failures > 0) {
         System.err.println(failures + " failure(s)");
         System.exit(1);
      }
      System.out.println("LimbCutTest: all passed");
   }

   private static float[] shell(int part, int pellets) {
      RagdollForce.Hits h = new RagdollForce.Hits();
      float pellet = RagdollForce.momentum("base:shotgun_shells", 0F, true) * RagdollForce.SCALE / 9F;
      for (int i = 0; i < 9; i++) {
         h.add(i < pellets ? part : 1, 0.6F, 0F, 0.8F, pellet);
      }
      return h.push;
   }

   /** Parts a pipe bomb takes off a standing body on average. */
   private static float blown(float far) {
      float[] height = {1F, 1.25F, 1.6F, 0.7F, 0.3F, 0.7F, 0.3F, 1.3F, 1F, 1.3F, 1F}, force = new float[LimbCut.PARTS], luck = new float[LimbCut.PARTS];
      java.util.Random r = new java.util.Random(7);
      int n = 0, of = 4000;
      for (int i = 0; i < of; i++) {
         for (int p = 0; p < LimbCut.PARTS; p++) {
            force[p] = LimbCut.blast(70F, far, height[p] - 0.2F);
            luck[p] = 0.35F + r.nextFloat() * 1.45F;
         }
         int off = LimbCut.blown(force, luck, 0, 80F + r.nextFloat() * 45F, false);
         check("never both parts of a limb", (off >> 1 & off & 0b01010101000) == 0);
         n += Integer.bitCount(off);
      }
      return n / (float)of;
   }

   private static void strength() {
      float at1 = LimbCut.lump(1F), at4 = LimbCut.lump(4F), at8 = LimbCut.lump(8F);
      for (int p = LimbCut.HEAD; p < LimbCut.PARTS; p++) {
         boolean leg = p > 2 && p < 7;
         int both = 1 << p | (leg ? 1 << LimbCut.beside(p) : 0);
         for (float pct : new float[] {80F, 100F, 125F}) {
            check("a shell at 1 m, part " + p + " at " + pct, LimbCut.torn(shell(p, 9), 0, pct, at1, false) == both);
            for (String a : new String[] {"base:bullets_9mm", "base:bullets_45"}) { // the game's side asks for shells only
               RagdollForce.Hits h = new RagdollForce.Hits();
               h.add(p, 1F, 0F, 0F, RagdollForce.momentum(a, 0F, false) * RagdollForce.SCALE);
               check("a pistol never takes part " + p + " " + a, LimbCut.torn(h.push, 0, pct, 1F, false) == 0);
            }
         }
         check("a few pellets far away do not take part " + p, LimbCut.torn(shell(p, 4), 0, 100F, at8, false) == 0);
         check("at 4 m one at most, part " + p, Integer.bitCount(LimbCut.torn(shell(p, 9), 0, 80F, at4, false)) <= 1);
         check("at 8 m none for most, part " + p, LimbCut.torn(shell(p, 9), 0, 100F, at8, false) == 0 || p == 4 || p == 6 || p == 8 || p == 10);
      }
      check("nothing off the trunk", LimbCut.torn(shell(0, 9), 0, 100F, at1, false) == 0 && LimbCut.torn(shell(1, 9), 0, 100F, at1, false) == 0);
      check("not twice, but the other leg", LimbCut.torn(shell(7, 9), 1 << 7, 100F, at1, false) == 0 && LimbCut.torn(shell(3, 9), 1 << 5, 100F, at1, false) == 1 << 3);
      check("one cut a limb", LimbCut.torn(shell(8, 9), 1 << 7, 100F, at1, false) == 0 && !LimbCut.may(1 << 4, 3) && LimbCut.may(1 << 4, 5));
      check("the other calf is gone: nothing left for the thigh over it", LimbCut.torn(shell(3, 9), 1 << 6, 100F, at1, false) == 1 << 3);
      check("siblings", LimbCut.sibling(3) == 4 && LimbCut.sibling(4) == 3 && LimbCut.sibling(9) == 10 && LimbCut.sibling(2) == 0);
      check("beside", LimbCut.beside(3) == 5 && LimbCut.beside(5) == 3 && LimbCut.beside(4) == 6 && LimbCut.beside(6) == 4 && LimbCut.beside(2) == 0 && LimbCut.beside(7) == 0);
      float[] last = new float[3];
      int n = 0;
      for (float d : new float[] {0.8F, 2F, 4F}) {
         last[n++] = blown(d);
      }
      System.out.println("pipe bomb, parts off at 0.8 / 2 / 4 squares: " + java.util.Arrays.toString(last));
      check("a pipe bomb leaves a torso, takes some, takes none", last[0] > 4.3F && last[1] > 0.4F && last[1] < 2.5F && last[2] == 0F);
      check("a car at 40, 80 and 110 km/h", LimbCut.car(40F, 100F) == 0 && LimbCut.car(80F, 100F) == 1 && LimbCut.car(110F, 100F) == 2 && LimbCut.car(130F, 100F) == 3);
   }

   /** ragdollHalves: a whole shell into the trunk from close up, and nothing less. */
   private static void waist() {
      for (int p = 0; p < 2; p++) {
         for (float pct : new float[] {80F, 100F, 125F}) {
            check("a shell at 1 m into part " + p + " cuts the body in half at " + pct, LimbCut.torn(shell(p, 9), 0, pct, LimbCut.lump(1F), true) == 1 << LimbCut.WAIST);
            check("not from 3 m on, part " + p + " at " + pct, LimbCut.torn(shell(p, 9), 0, pct, LimbCut.lump(3F), true) == 0);
         }
         RagdollForce.Hits h = new RagdollForce.Hits();
         h.add(p, 1F, 0F, 0F, RagdollForce.momentum("base:bullets_45", 0F, false) * RagdollForce.SCALE);
         check("a pistol never does", LimbCut.torn(h.push, 0, 80F, 1F, true) == 0);
      }
      float[] chance = {LimbCut.halves(LimbCut.EDGE, 8F, 2F, true, 100F), LimbCut.halves(LimbCut.EDGE, 3F, 2F, true, 100F), LimbCut.halves(LimbCut.BLUNT, 3F, 6F, true, 100F),
            LimbCut.halves(LimbCut.EDGE, 3F, 2F, false, 100F), LimbCut.halves(LimbCut.EDGE, 2.2F, 3F, true, 100F)};
      System.out.println("through the waist: katana, sword, sledgehammer, machete, pickaxe " + java.util.Arrays.toString(chance));
      for (int i = 0; i < chance.length; i++) {
         check("each may, the stronger the more often: " + i, chance[i] >= 0.2F && chance[i] <= 0.65F && (i == 0 || chance[i] < chance[i - 1]));
      }
      check("an axe, a short sword, a hand axe do not", LimbCut.halves(LimbCut.EDGE, 2F, 3F, true, 100F) == 0F && LimbCut.halves(LimbCut.EDGE, 2F, 1.5F, false, 100F) == 0F && LimbCut.halves(LimbCut.EDGE, 1.5F, 1.5F, false, 80F) == 0F);
      check("nor a baseball bat, a dumb bell, a spear, a knife", LimbCut.halves(LimbCut.BLUNT, 1.1F, 2F, true, 80F) == 0F && LimbCut.halves(LimbCut.BLUNT, 1F, 5F, false, 80F) == 0F && LimbCut.halves(LimbCut.NONE, 1.7F, 3F, true, 80F) == 0F);
      check("a shell into a leg takes the legs, not the waist", LimbCut.torn(shell(3, 9), 0, 100F, LimbCut.lump(1F), true) == (1 << 3 | 1 << 5));
      check("the upper half comes off whole", !LimbCut.may(1 << 7, LimbCut.WAIST) && !LimbCut.may(1 << LimbCut.HEAD, LimbCut.WAIST) && LimbCut.may(1 << 4, LimbCut.WAIST));
      check("and stays whole, the legs may still go", !LimbCut.may(2, LimbCut.HEAD) && !LimbCut.may(2, 10) && LimbCut.may(2, 3) && LimbCut.may(2, 6) && !LimbCut.may(2, LimbCut.WAIST));
      float[] force = new float[LimbCut.PARTS], luck = new float[LimbCut.PARTS];
      java.util.Random r = new java.util.Random(3);
      int[] n = new int[2];
      for (int i = 0; i < 4000; i++) {
         for (int k = 0; k < 2; k++) {
            for (int p = 0; p < LimbCut.PARTS; p++) {
               force[p] = LimbCut.blast(70F, k == 0 ? 0.6F : 1.5F, 0.8F);
               luck[p] = 0.35F + r.nextFloat() * 1.45F;
            }
            int off = LimbCut.blown(force, luck, 0, 100F, true);
            n[k] += off >> LimbCut.WAIST & 1;
            check("a half keeps its arms and head", (off >> LimbCut.WAIST & 1) == 0 || (off & LimbCut.UPPER) == 0);
         }
      }
      System.out.println("pipe bomb, bodies cut in half of 4000 at 0.6 / 1.5 squares: " + n[0] + " / " + n[1]);
      check("a bomb at its feet halves some", n[0] > 400 && n[0] < 2800 && n[1] == 0);
      int[] real = new int[3]; // as in the game (2026-12-30): a pipe bomb of 90, the chest 1.05 m above it
      for (int i = 0; i < 12000; i++) {
         float f = LimbCut.blast(90F, new float[] {0.75F, 1.1F, 2F}[i % 3], 1.05F);
         java.util.Arrays.fill(force, 0F);
         force[LimbCut.WAIST] = f;
         luck[LimbCut.WAIST] = 0.35F + r.nextFloat() * 1.45F;
         real[i % 3] += LimbCut.blown(force, luck, 0, 100F, true) >> LimbCut.WAIST & 1;
      }
      System.out.println("pipe bomb of 90, halved of 4000 at 0.75 / 1.1 / 2 squares: " + java.util.Arrays.toString(real));
      check("within a square often, two squares off never", real[0] > 1200 && real[0] < 2800 && real[1] > 200 && real[1] < real[0] && real[2] == 0);
      LimbCut.Shape s = new LimbCut.Shape(LimbCut.WAIST, new float[] {0F, 1F, 0F}, new float[] {0F, 1.3F, 0F}, 0.5F); // arms out to the sides, as modelled
      float[] hand = at(s.capBody[1], 0.45F, 1.28F, 0F), belly = at(s.capBody[0], 0.09F, 1.02F, 0F), stump = at(s.below, 0.45F, 1.28F, 0F);
      check("no hands round the waist", Math.abs(hand[0]) < 0.06F && Math.abs(stump[0]) < 0.02F && Math.abs(belly[0]) > 0.05F);
      check("the wound lies flat on the cut", Math.abs(hand[1] - 1F) < 0.01F && Math.abs(belly[1] - 1F) < 0.01F);
   }

   private static float[] turn(float ax, float ay, float az, float a, float x, float y, float z) {
      float s = (float)Math.sin(a / 2F);
      return LimbCut.matrix(x, y, z, ax * s, ay * s, az * s, (float)Math.cos(a / 2F));
   }

   private static void matrices() {
      float[] m = turn(0F, 0F, 1F, (float)Math.PI / 2F, 1F, 2F, 3F), x = LimbCut.mul(m, new float[] {1F, 0F, 0F, 1F, 0F, 1F, 0F, 0F, 0F, 0F, 1F, 0F}, new float[12]);
      near("a quarter turn about z takes x to y", new float[] {x[3], x[7], x[11]}, new float[] {1F, 3F, 3F}, 1.0E-5F);
      float[] a = LimbCut.mul(turn(0.6F, 0.8F, 0F, 1.1F, 0.3F, -2F, 5F), turn(0F, 0.6F, 0.8F, -2.2F, 1F, 4F, 0.2F), new float[12]);
      near("inverse", LimbCut.mul(a, LimbCut.inverse(a), new float[12]), LimbCut.one(), 1.0E-5F);
      // a limb: cut where it sat, drawn where the simulation has it, whatever the body above it does
      float[] up = turn(0F, 1F, 0F, 0.7F, 0.1F, 0.9F, 0.2F), sat = turn(1F, 0F, 0F, 0.4F, 0F, 0.2F, 0F), is = turn(0F, 0F, 1F, 2F, 1.5F, -0.8F, 0.6F);
      float[] d = LimbCut.mul(is, LimbCut.inverse(sat), new float[12]), away = LimbCut.mul(LimbCut.mul(up, d, new float[12]), LimbCut.inverse(up), new float[12]);
      near("the limb's place", LimbCut.mul(away, LimbCut.mul(up, sat, new float[12]), new float[12]), LimbCut.mul(up, is, new float[12]), 1.0E-4F);
      float[] b = LimbCut.blend(LimbCut.one(), turn(0F, 0F, 1F, 1F, 2F, 0F, 0F), 0.5F, new float[12]);
      near("half way there", new float[] {b[3], (float)Math.atan2(b[4], b[0])}, new float[] {1F, 0.5F}, 1.0E-3F);
      near("an axis keeps its length", new float[] {(float)Math.sqrt(b[0] * b[0] + b[4] * b[4] + b[8] * b[8])}, new float[] {1F}, 1.0E-4F);
   }

   private static float[] at(float[] m, float x, float y, float z) {
      return new float[] {m[0] * x + m[1] * y + m[2] * z + m[3], m[4] * x + m[5] * y + m[6] * z + m[7], m[8] * x + m[9] * y + m[10] * z + m[11]};
   }

   private static float det(float[] m) {
      return m[0] * (m[5] * m[10] - m[6] * m[9]) - m[1] * (m[4] * m[10] - m[6] * m[8]) + m[2] * (m[4] * m[9] - m[5] * m[8]);
   }

   private static void shapes() {
      float[] joint = {0.2F, 1.4F, 0F}, next = {0.2F, 1.1F, 0F}; // an arm that hangs down
      for (int p : new int[] {7, 8}) {
         LimbCut.Shape s = new LimbCut.Shape(p, joint, next, 0.5F);
         float stay = LimbCut.STAY[p] * 0.3F;
         float[] hand = at(s.below, 0.25F, 0.9F, 0.05F), cap = at(s.capBody[0], 0.24F, 1.2F, 0F), lid = at(s.capLimb[0], 0.24F, 1.2F, 0F), body = at(s.rest, 0F, 1.7F, 0.3F);
         check("part " + p + ": the hand ends at the cut", Math.abs(hand[1] - (1.4F - stay)) < 0.01F && Math.abs(hand[0] - 0.2F) < 0.03F);
         check("part " + p + ": the flesh covers the cut, just outside it", cap[1] < hand[1] && cap[1] > hand[1] - 0.02F && Math.abs(cap[0] - 0.2F) > 0.8F * LimbCut.CAP[p] * 0.04F);
         check("part " + p + ": the limb's own lies on its upper end", Math.abs(lid[1] - (1.4F - LimbCut.INSIDE[p])) < 0.003F);
         check("part " + p + ": the body is drawn together inside the limb, behind its wound", Math.hypot(body[0] - 0.2F, body[2]) < 0.003F && body[1] < lid[1] - 0.03F);
         check("part " + p + ": nothing is turned inside out", det(s.capBody[0]) > 0F && det(s.capLimb[0]) > 0F && det(s.boneBody[0]) > 0F && det(s.boneLimb[0]) > 0F);
      }
   }

   private static void near(String what, float[] a, float[] b, float by) {
      boolean ok = a.length == b.length;
      for (int i = 0; ok && i < a.length; i++) {
         ok = Math.abs(a[i] - b[i]) <= by;
      }
      check(what + " " + java.util.Arrays.toString(a) + " / " + java.util.Arrays.toString(b), ok);
   }

   private static void check(String what, boolean ok) {
      if (!ok) {
         failures++;
         System.err.println("FAIL " + what);
      }
   }
}
