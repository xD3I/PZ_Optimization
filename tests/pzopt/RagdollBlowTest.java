package pzopt;

/** The maths of a melee blow on a body (pzopt.RagdollBlow); no library, no game. */
public final class RagdollBlowTest {
   private static final float[] Y = {0.95F, 1.25F, 1.6F, 0.7F, 0.3F, 0.7F, 0.3F, 1.35F, 1.05F, 1.35F, 1.05F};

   /** A standing body facing -z (north): its left arm at -x. */
   private static float[] body() {
      float[] b = new float[77];
      for (int p = 0; p < 11; p++) {
         b[p * 7] = p == 7 || p == 8 || p == 3 || p == 4 ? -0.2F : p == 9 || p == 10 || p == 5 || p == 6 ? 0.2F : 0F;
         b[p * 7 + 1] = Y[p];
         b[p * 7 + 6] = 1F;
      }
      return b;
   }

   private static float sum(float[] o, int axis) {
      float s = 0F;
      for (int p = 0; p < 11; p++) {
         s += o[p * 3 + axis];
      }
      return s;
   }

   public static void main(String[] args) {
      // momentum
      float bat = RagdollBlow.momentum(RagdollBlow.SWING, 2F, true), sledge = RagdollBlow.momentum(RagdollBlow.SWING, 6F, true), hammer = RagdollBlow.momentum(RagdollBlow.SWING, 1.5F, false);
      float knife = RagdollBlow.momentum(RagdollBlow.STAB, 1F, false), spear = RagdollBlow.momentum(RagdollBlow.THRUST, 2F, true), shove = RagdollBlow.momentum(RagdollBlow.SHOVE, 1F, false);
      Check.check(Math.abs(bat - 28F) < 1F && Math.abs(sledge - 48F) < 1F && Math.abs(hammer - 17F) < 1F, "bat " + bat + " sledgehammer " + sledge + " hammer " + hammer);
      Check.check(knife < hammer && knife < spear && spear < bat && sledge < shove, "a knife hardly pushes, a shove the most: " + knife + " " + spear + " " + shove);
      for (float w : new float[] {Float.NaN, -1F, 0F, 1E9F, Float.POSITIVE_INFINITY}) {
         float j = RagdollBlow.momentum(RagdollBlow.SWING, w, true);
         Check.check(j > 0F && j < 80F, "a mod's weight of " + w + " stays a blow: " + j);
      }

      // direction
      float[] d = new float[3];
      for (int way = 0; way <= 4; way++) {
         RagdollBlow.direction(way, 0.6F, -0.8F, d);
         Check.check(Math.abs(d[0] * d[0] + d[1] * d[1] + d[2] * d[2] - 1F) < 1E-4F && d[0] * 0.6F - d[2] * 0.8F > 0.5F, "a unit away from the attacker, way " + way);
      }
      RagdollBlow.direction(RagdollBlow.TO_LEFT, 0F, -1F, d); // struck towards the north: left is west
      Check.check(d[0] < -0.5F && d[2] < 0F, "to the left");
      RagdollBlow.direction(RagdollBlow.TO_RIGHT, 0F, -1F, d);
      Check.check(d[0] > 0.5F && d[2] < 0F, "to the right");
      RagdollBlow.direction(RagdollBlow.DOWN, 0F, -1F, d);
      Check.check(d[1] < 0F, "from above");

      // a blow to the head: the head gets the most speed, the feet none, and the body no more than the blow has
      float[] b = body(), out = new float[33];
      RagdollBlow.strike(b, RagdollBlow.HEAD, 0F, 0F, 1F, bat, false, out);
      float head = out[2 * 3 + 2] / RagdollSolid.MASS[2], chest = out[1 * 3 + 2] / RagdollSolid.MASS[1], hips = out[2] / RagdollSolid.MASS[0], shin = out[4 * 3 + 2] / RagdollSolid.MASS[4];
      Check.check(head > 2F * chest && chest > hips && hips > shin && shin > 0F, "the higher the faster: " + head + " " + chest + " " + hips + " " + shin);
      Check.check(sum(out, 0) == 0F && sum(out, 1) == 0F, "only the way the blow goes");
      Check.check(head * RagdollSolid.SPEED_PER_IMPULSE < RagdollSolid.partSpeed, "not through a wall");
      float all = sum(out, 2), most = bat * RagdollBlow.scale;
      Check.check(all > 0.5F * most && all < 1.7F * most, "of the order of the blow: " + all + " of " + most);

      // the same blow to the chest throws the head less
      float[] low = new float[33];
      RagdollBlow.strike(b, RagdollBlow.CHEST, 0F, 0F, 1F, bat, false, low);
      Check.check(low[2 * 3 + 2] < out[2 * 3 + 2] * 0.6F && low[1 * 3 + 2] > out[1 * 3 + 2], "chest and head are different blows");

      // the legs: they go, the chest does not
      float[] leg = new float[33];
      RagdollBlow.strike(b, RagdollBlow.L_CALF, 0F, 0F, 1F, bat, false, leg);
      Check.check(leg[4 * 3 + 2] > 0F && leg[5 * 3 + 2] > 0F && leg[1 * 3 + 2] == 0F && leg[2 * 3 + 2] == 0F, "a low one takes the legs");

      // on the ground: a nudge at one place
      float[] lying = new float[33];
      RagdollBlow.strike(b, RagdollBlow.CHEST, 0F, -0.7F, 0.7F, bat, true, lying);
      Check.check(lying[1 * 3 + 2] > 0F && lying[1 * 3 + 1] == 0F && lying[0] == 0F && lying[2 * 3 + 2] == 0F && lying[1 * 3 + 2] < low[1 * 3 + 2], "lying: only the part, not into the floor");

      // the knees: forward, the body down, nothing for a strong blow
      float[] k = new float[33];
      RagdollBlow.knees(b, knife, k);
      Check.check(k[3 * 3 + 2] < 0F && k[5 * 3 + 2] < 0F && Math.abs(k[3 * 3]) < 1E-4F, "it faces north, so do its knees: " + k[3 * 3 + 2]);
      Check.check(sum(k, 1) < 0F && k[4 * 3 + 1] == 0F, "the body sinks, the feet stay");
      java.util.Arrays.fill(k, 0F);
      RagdollBlow.knees(b, shove, k);
      Check.check(sum(k, 1) == 0F && sum(k, 2) == 0F, "a shove throws it over anyway");

      // nonsense changes nothing
      java.util.Arrays.fill(k, 0F);
      RagdollBlow.strike(b, 11, 0F, 0F, 1F, bat, false, k);
      RagdollBlow.strike(b, 2, 0F, 0F, 1F, Float.NaN, false, k);
      RagdollBlow.strike(b, 2, Float.NaN, 0F, 1F, bat, false, k);
      RagdollBlow.strike(b, 2, 0F, 0F, 1F, 0F, false, k);
      RagdollBlow.knees(new float[77], 0F, k);
      for (float v : k) {
         Check.check(v == 0F, "no impulse from bad numbers");
      }

      // several zombies in one swing: the later, the weaker, as the game's damage
      Check.check(RagdollBlow.share(0) == 1F && Math.abs(RagdollBlow.share(1) - 0.7071F) < 1E-3F && RagdollBlow.share(2) < RagdollBlow.share(1) && RagdollBlow.share(9) > 0.2F, "shares of a swing");

      // the thud: not while it stands or sits, only flat
      float[] flat = new float[77];
      Check.check(!RagdollBlow.down(b) && RagdollBlow.down(flat), "standing, flat");
      flat[1 * 7 + 1] = 0.5F;
      Check.check(!RagdollBlow.down(flat), "sitting");

      // the hand-over from a fall clip: every part keeps its own speed, no faster than carryMost
      float[] c = new float[33], v = new float[33];
      for (int p = 0; p < 11; p++) {
         v[p * 3] = 1.2F;
         v[p * 3 + 1] = -0.2F * p;
         v[p * 3 + 2] = -0.5F;
      }
      RagdollBlow.carry(v, c);
      for (int p = 0; p < 11; p++) {
         float u = RagdollSolid.SPEED_PER_IMPULSE / RagdollSolid.MASS[p];
         Check.check(Math.abs(c[p * 3] * u - 1.2F) < 1E-3F && Math.abs(c[p * 3 + 1] * u + 0.2F * p) < 1E-3F && Math.abs(c[p * 3 + 2] * u + 0.5F) < 1E-3F, "part " + p + " keeps its speed");
      }
      Check.check(Math.abs(sum(c, 0) * RagdollSolid.SPEED_PER_IMPULSE - 1.2F) < 0.01F, "the whole body: 70 kg at 1.2 m/s");
      java.util.Arrays.fill(c, 0F);
      java.util.Arrays.fill(v, 0F);
      v[2 * 3 + 1] = -30F;
      RagdollBlow.carry(v, c);
      Check.check(Math.abs(c[2 * 3 + 1] / RagdollSolid.MASS[2] * RagdollSolid.SPEED_PER_IMPULSE + RagdollBlow.carryMost) < 1E-3F && sum(c, 0) == 0F && c[1] == 0F, "a jump of a bone is not a throw, and moves only its part");
      java.util.Arrays.fill(c, 0F);
      v[2 * 3 + 1] = Float.NaN;
      RagdollBlow.carry(v, c);
      RagdollBlow.carry(new float[33], c);
      for (float x : c) {
         Check.check(x == 0F, "standing still or bad numbers: nothing");
      }
      System.out.println("RagdollBlowTest ok");
   }
}
