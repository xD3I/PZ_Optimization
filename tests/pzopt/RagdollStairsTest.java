package pzopt;

/** The maths of a fall on stairs (pzopt.RagdollStairs); no library, no game. */
public final class RagdollStairsTest {
   private static float[] body(float x, float y, float z) {
      float[] b = new float[77];
      for (int p = 0; p < 11; p++) {
         b[p * 7] = x;
         b[p * 7 + 1] = y + 0.1F * p;
         b[p * 7 + 2] = z;
         b[p * 7 + 6] = 1F;
      }
      return b;
   }

   public static void main(String[] args) {
      // a flight to the north over y = 10 (top), 11, 12 (bottom), one level up; seen from each of its squares
      RagdollStairs.Flight f = RagdollStairs.flight(true, 0, 5F, 12F, 1);
      Check.check(f.equals(RagdollStairs.flight(true, 1, 5F, 11F, 1)) && f.equals(RagdollStairs.flight(true, 2, 5F, 10F, 1)), "the three squares name the same flight");
      float low = f.surface(5.5F, 12.9F), high = f.surface(5.5F, 10.05F), top = 2F * RagdollStairs.LEVEL;
      Check.check(low > RagdollStairs.LEVEL && low < RagdollStairs.LEVEL + 0.2F, "the first step is just above the floor: " + low);
      Check.check(high < top && high > top - 0.25F, "the last one just below the next: " + high);
      Check.check(Float.isNaN(f.surface(4.9F, 11F)) && Float.isNaN(f.surface(5.5F, 13.1F)) && Float.isNaN(f.surface(5.5F, 9.9F)), "nothing beside, before and behind it");
      float last = 0F;
      int steps = 0;
      for (float z = 12.97F; z > 10.01F; z -= 0.01F) {
         float s = f.surface(5.5F, z);
         Check.check(s >= last, "the steps only go up");
         steps += s > last ? 1 : 0;
         last = s;
      }
      Check.check(steps == 12, "twelve steps: " + steps);
      RagdollStairs.Flight w = RagdollStairs.flight(false, 2, 10F, 5F, 1);
      Check.check(w.surface(12.9F, 5.5F) == low && w.surface(10.05F, 5.5F) == high, "a flight to the west is the same, turned");

      // lying: the head close to the step below it, whatever the character's own height
      Check.check(RagdollStairs.lies(f, 5.5F, high + 0.2F, 10.05F), "a head resting on the last step lies");
      Check.check(!RagdollStairs.lies(f, 5.5F, high + 1.5F, 10.05F) && !RagdollStairs.lies(f, 5.5F, low + 1.5F, 12.9F), "one at standing height does not");
      Check.check(!RagdollStairs.lies(f, 4.5F, high, 10.05F), "beside the flight the game's answer stands");

      // lost footing: down the flight, the head more than the pelvis, the same for both directions
      float[] dice = {0.5F, 0.5F}, out = new float[33], outW = new float[33];
      RagdollStairs.State s = new RagdollStairs.State();
      s.flight = f;
      float[] b = body(5.5F, low + 0.3F, 12.9F);
      Check.check(RagdollStairs.step(s, b, 0.01F, false, 0F, 0F, dice, out), "a body without a hit's impulse is pushed");
      Check.check(out[2] > 0F && out[32] / RagdollStairs.MASS[10] > out[2] / RagdollStairs.MASS[0], "south, the higher the faster");
      Check.check(out[0] == 0F && out[1] == 0F, "neither sideways nor up");
      Check.check(s.dynamics == RagdollStairs.SLICK && s.friction > RagdollStairs.slickLow && s.friction < RagdollStairs.slickHigh, "and slides better");
      RagdollStairs.State sw = new RagdollStairs.State();
      sw.flight = w;
      RagdollStairs.step(sw, body(12.9F, low + 0.3F, 5.5F), 0.01F, false, 0F, 0F, dice, outW);
      Check.check(Math.abs(outW[0] - out[2]) < 1E-4F && outW[2] == 0F, "east on the one to the west");
      float plain = out[2];
      RagdollStairs.State s2 = new RagdollStairs.State();
      s2.flight = f;
      RagdollStairs.step(s2, b, 0.01F, false, 0F, 1F, dice, out); // struck from upstairs
      float from = out[2];
      s2 = new RagdollStairs.State();
      s2.flight = f;
      RagdollStairs.step(s2, b, 0.01F, false, 0F, -1F, dice, out); // struck from downstairs
      Check.check(from > plain && out[2] < plain && out[2] > 0F, "a blow from upstairs adds to it, one from downstairs takes away, never all of it");
      s2 = new RagdollStairs.State();
      s2.flight = f;
      Check.check(!RagdollStairs.step(s2, b, 0.01F, true, 0F, 0F, dice, out), "a shot has its own push");

      // tumbling, then lying still
      for (int i = 1; i < 60; i++) {
         RagdollStairs.step(s, body(5.5F, low + 0.3F, 12.9F + i * 0.02F), 0.01F, false, 0F, 0F, dice, out);
      }
      Check.check(Math.abs(s.speed - 2F) < 0.1F && s.dynamics == RagdollStairs.SLICK, "2 m/s reads as " + s.speed);
      for (int i = 0; i < 200; i++) {
         RagdollStairs.step(s, body(5.5F, low + 0.3F, 14F), 0.01F, false, 0F, 0F, dice, out);
      }
      Check.check(s.dynamics == RagdollStairs.SETTLE && RagdollStairs.dynamics(s)[7 - 1] == 1.5F, "a body that lies still is calmed down, with the game's friction");

      // a limb inside the steps goes out by the nearer side
      b = body(5.5F, low + 1F, 12.5F);
      b[10 * 7] = 5.9F;
      b[10 * 7 + 1] = f.surface(5.9F, 12.5F) - 0.2F;
      java.util.Arrays.fill(out, 0F);
      Check.check(RagdollStairs.putOut(f, b, 0.01F, out) && out[30] > 0F && out[0] == 0F, "only the arm, to the east");
      b[10 * 7 + 1] = f.surface(5.9F, 12.5F) + 0.05F;
      Check.check(!RagdollStairs.putOut(f, b, 0.01F, out), "on the step it is left alone");

      float sum = 0F;
      for (float m : RagdollStairs.MASS) {
         sum += m;
      }
      Check.check(Math.abs(sum - 1F) < 1E-3F, "the parts' shares add up to the body: " + sum);
      // beside the flight, an arm under it: the steps are the last flight's
      RagdollStairs.State beside = new RagdollStairs.State();
      float[] arm = body(6.4F, RagdollStairs.LEVEL + 0.1F, 10.5F);
      arm[70] = 5.9F; // the last part, under the upper steps
      arm[71] = RagdollStairs.LEVEL + 0.1F;
      Check.check(!RagdollStairs.step(beside, arm, 0.01F, true, 0F, 0F, dice, out), "no flight known: nothing to put out");
      beside.last = f;
      Check.check(RagdollStairs.step(beside, arm, 0.01F, true, 0F, 0F, dice, out) && out[30] > 0F && out[0] == 0F, "the arm goes back out to its side, the rest stays");
   }
}
