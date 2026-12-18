package pzopt;

/** A body on a driving car: who rides, and that a ragdoll is drawn evenly at any frame rate. */
public class RagdollRideTest {
   public static void main(String[] a) {
      check(RagdollRide.rides(1F, 0F, 0.95F, 0.05F, 0.08F), "goes with the car");
      check(!RagdollRide.rides(1F, 0F, 0.1F, 0F, 0.08F), "lies on the road while the car drives over it");
      check(!RagdollRide.rides(0.001F, 0F, 0.001F, 0F, 0.08F), "a parked car needs nothing");
      check(!RagdollRide.rides(1F, 0F, 1F, 0.8F, 0.08F), "thrown off to the side");
      for (int fps : new int[] {60, 97, 165, 400, 900}) {
         for (boolean before : new boolean[] {false, true}) {
            double smooth = jump(fps, before, true), stepped = jump(fps, before, false);
            check(smooth < 0.002, fps + " fps, read " + (before ? "before" : "after") + " the step: drawn evenly, worst jump " + smooth);
            check(fps < 100 || stepped > 0.05, fps + " fps: without it the body jumps with every step, " + stepped);
         }
      }
      double glide = capped(true), now = capped(false);
      check(glide < 0.006 && now > 0.02, "60 steps a second, drawn 500 times: " + glide + " against the car, the pose changing at once " + now);
      var t = new RagdollRide.Track();
      t.pose(5, 1F, 1F, 0F);
      check(t.shown(0, 4.3) == 1F, "nothing to go by at the first pose");
      t.pose(6, 9F, 1F, 0F);
      check(t.shown(0, 5.3) == 9F, "a reset is not motion");
      t.pose(7, 9.1F, 1F, 0F);
      check(Math.abs(t.shown(0, 6.25) - 9.025F) < 1.0E-3F, "a quarter of the way through the last step");
      check(Math.abs(t.shown(0, 30.0) - 9.3F) < 1.0E-3F, "a body no longer read stops after two more steps");
      pose();
      System.out.println("RagdollRideTest OK");
   }

   /** A hand 0.5 m from the hip, the arm turning about the hip and the character turning the other way: drawn half way, with its length. */
   private static void pose() {
      float[] before = bones(0F), last = bones(0.4F), out = new float[24];
      RagdollRide.Pose.blend(before, last, last, 0F, 0F, 0F, 0, out);
      check(near(out, before), "the first step as it was");
      RagdollRide.Pose.blend(before, last, last, 0F, 0F, 1F, 0, out);
      check(near(out, last), "the last step as it is");
      RagdollRide.Pose.blend(before, last, last, 0F, 0F, 0.5F, 0, out);
      check(Math.abs(Math.atan2(out[12 + 8], out[12]) - 0.2) < 1.0E-3 && Math.abs(Math.hypot(out[12], out[12 + 8]) - 1.0) < 1.0E-5, "half way, the bone not shrunk");
      RagdollRide.Pose.blend(before, last, last, 0.4F, 0F, 0.3F, 0, out); // the model turned by the same angle: the older pose seen from there is the newer one
      check(near(out, last), "a turn of the character alone moves nothing");
      float[] own = last.clone();
      for (int b = 0; b < 24; b += 12) { // between two steps the game moved the character on: all bones sit 0.1 further back against it
         own[b + 3] -= 0.1F;
      }
      RagdollRide.Pose.blend(before, last, own, 0F, 0F, 1F, 0, out);
      check(near(out, own), "the hip stays where this frame has it");
      var t = new RagdollRide.Track();
      t.pose(5, 1F, 1F, 0F);
      check(t.part(4.3) == 1F, "one pose is shown as it is");
      t.pose(7, 1.1F, 1F, 0F);
      check(Math.abs(t.part(6.0) - 0.5F) < 1.0E-6F && t.part(9.0) == 1F && t.part(2.0) == 0F, "half way through two steps");
   }

   /** Two bones, the hip at the origin of the model's plane and a hand, both turned by {@code a} about the upright axis. */
   private static float[] bones(float a) {
      float s = (float)Math.sin(a), c = (float)Math.cos(a);
      return new float[] {c, 0F, -s, 0F, 0F, 1F, 0F, 1F, s, 0F, c, 0F, c, 0F, -s, 0.5F * c, 0F, 1F, 0F, 1.2F, s, 0F, c, 0.5F * s};
   }

   private static boolean near(float[] a, float[] b) {
      for (int i = 0; i < a.length; i++) {
         if (Math.abs(a[i] - b[i]) > 1.0E-5F) {
            return false;
         }
      }
      return true;
   }

   /** Under the simulation cap: a body and a car at 8.5 squares a second, one or two physics steps a simulation step, the character trailing the body. */
   private static double capped(boolean on) {
      var t = new RagdollRide.Track();
      double car = 0.0, carBefore = 0.0, root = 0.0, rootBefore = 0.0, a = 0.0, b = 0.0, worst = 0.0;
      for (int s = 1; s < 120; s++) {
         carBefore = car;
         rootBefore = root;
         car += s % 3 == 0 ? 0.085 : 0.17;
         root += (car - root) * 0.5;
         for (int f = 0; f < 8; f++) {
            double part = f / 8.0, shownCar = carBefore + (car - carBefore) * part, shownRoot = rootBefore + (root - rootBefore) * part, pose = car - root;
            t.pose(s, (float)(root + pose), 0F, 0F);
            double rel = (on ? t.shown(0, s - 1 + part) : shownRoot + pose) - shownCar;
            if (s > 10) {
               worst = Math.max(worst, Math.abs(rel - 2.0 * a + b));
            }
            b = a;
            a = rel;
         }
      }
      return worst;
   }

   /** The largest second difference (squares) of a body that goes 13.9 squares a second, as drawn. */
   private static double jump(int fps, boolean before, boolean on) {
      var t = new RagdollRide.Track();
      double time = 0.0, carry = 0.0, a = 0.0, b = 0.0, worst = 0.0;
      long steps = 0L, read = 0L;
      for (int f = 0; f < 3 * fps; f++) {
         if (before) {
            read = steps;
         }
         carry += 1.0 / fps;
         while (carry >= 0.01) {
            carry -= 0.01;
            steps++;
         }
         if (!before) {
            read = steps;
         }
         float x = (float)(read * 0.139);
         t.pose(read, x, 0F, 0F);
         double now = on ? t.shown(0, steps - 1 + carry / 0.01) : x;
         if (f > 20) {
            worst = Math.max(worst, Math.abs(now - 2.0 * a + b));
         }
         b = a;
         a = now;
      }
      return worst;
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
