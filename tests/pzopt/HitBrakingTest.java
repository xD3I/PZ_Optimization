package pzopt;

/** hitBrakingFix: 60 impulses a second above 60 updates a second, every update at 60 and below. */
public class HitBrakingTest {
   public static void main(String[] a) {
      check(count(500, 0.0) == 60, "500 updates a second: " + count(500, 0.0));
      check(count(144, 0.0) == 60, "144 updates a second: " + count(144, 0.0));
      check(count(90, 0.0) == 60, "90 updates a second: " + count(90, 0.0));
      check(count(60, 0.0) == 60 && count(60, 0.15) == 60, "60 a second, even and uneven: all of them");
      check(count(50, 0.1) == 50 && count(30, 0.1) == 30 && count(10, 0.1) == 10, "below 60 every update, as in the game");
      double due = HitBraking.next(100.0, 0.0);
      check(due > 100.016 && HitBraking.next(100.002, due) < 0.0, "a new touch counts at once, the update after it does not");
      org.joml.Vector3f v = new org.joml.Vector3f(9.3F, -0.02F, 4.1F);
      check(HitBraking.ofPlant(new org.joml.Vector3f(v).mul(-0.1F * 1150F), v, 1150F) && HitBraking.ofPlant(new org.joml.Vector3f(v).mul(-0.025F * 1150F), v, 1150F), "a hedge ahead and one beside");
      check(!HitBraking.ofPlant(new org.joml.Vector3f(-1F, 0F, -0.3F).mul(0.8F * 80F * 10F), v, 1150F), "not a zombie");
      check(!HitBraking.ofPlant(new org.joml.Vector3f(0F, 575000F, 0F), v, 1150F) && !HitBraking.ofPlant(new org.joml.Vector3f(), new org.joml.Vector3f(), 1150F), "not a mine, not a car at rest");
      System.out.println("HitBrakingTest OK");
   }

   /** Impulses in one second of touching at this many updates a second, every other update early or late by a part of its length. */
   private static int count(int perSecond, double uneven) {
      double due = 0.0;
      int n = 0;
      for (int i = 0; i < perSecond * 10; i++) {
         double next = HitBraking.next(50.0 + (i + (i % 2 == 0 ? uneven : -uneven)) / perSecond, due);
         if (next >= 0.0) {
            due = next;
            n++;
         }
      }
      return Math.round(n / 10F);
   }

   private static void check(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }
}
