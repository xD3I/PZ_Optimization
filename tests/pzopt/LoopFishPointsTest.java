package pzopt;

/** FishNoiseWalkTest with loops=L5: the walk over the kept per-chunk masks writes the stock loop's keys. */
public class LoopFishPointsTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L5");
      Check.check(LoopAb.L5, "loops=L5 is on");
      FishNoiseWalkTest.main(args);
      System.out.println("LoopFishPointsTest: ok");
   }
}
