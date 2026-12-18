package pzopt;

import gnu.trove.list.array.TFloatArrayList;
import java.util.Random;
import zombie.ai.astar.AStarPathFinder;
import zombie.characters.IsoPlayer;
import zombie.pathfind.PathFindBehavior2;

/**
 * Harness rig {@code path_many=N}: the player asks the path finder for the nearest of N places, as the game does for a walk to the water, to a bed or
 * round a car ({@code ISPathFindAction:pathToNearest}), again as soon as the answer is there. The player does not walk: the answer is dropped. The way
 * to reach loops=E8 without a player's clicks. Places are 3 to 30 squares away; a line with the number of answers every 5 s.
 */
final class ManyPathsRig {
   private static int places = -1; // -1 = flag not read yet, 0 = off
   private static int asked, found, failed, silent;
   private static long logNs, askedNs;
   private static boolean leftCar; // the car-exit line is printed once
   private static final Random RANDOM = new Random(8);

   private ManyPathsRig() {
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (places < 0) places = Integer.parseInt(HarnessFlags.get("path_many", "0").trim());
      if (places == 0) return;
      if (p.getVehicle() != null) {
         // the bench save seats the player in a car (2026-12-18: the r8 / build 42 runs waited here for good); the rig walks, so out first
         if (!leftCar) Log.info("harness: path_many=" + places + ": leaving the " + p.getVehicle().getScriptName() + " first");
         leftCar = true;
         p.getVehicle().exit(p);
         return;
      }
      PathFindBehavior2 behaviour = p.getPathFindBehavior2();
      AStarPathFinder.PathFindProgress progress = p.getFinder().progress;
      if (asked == 0) {
         // the first request goes out whatever state the finder is in (2026-12-17: the r8 check runs never sent one)
         Log.info("harness: path_many=" + places + ": first request, finder state " + progress);
      } else if (progress == AStarPathFinder.PathFindProgress.notyetfound) {
         if (nowNs - askedNs < 2_000_000_000L) return;
         silent++; // no answer within 2 s: asked again
      } else if (progress == AStarPathFinder.PathFindProgress.found) {
         found++;
      } else if (progress == AStarPathFinder.PathFindProgress.failed) {
         failed++;
      }
      behaviour.reset();
      p.setPath2(null);
      TFloatArrayList xyz = new TFloatArrayList(places * 3);
      for (int i = 0; i < places; i++) {
         double angle = RANDOM.nextDouble() * Math.PI * 2.0, far = 3.0 + RANDOM.nextDouble() * 27.0;
         xyz.add((float)(Math.floor(p.getX() + Math.cos(angle) * far) + 0.5));
         xyz.add((float)(Math.floor(p.getY() + Math.sin(angle) * far) + 0.5));
         xyz.add((float)Math.floor(p.getZ()));
      }
      behaviour.pathToNearest(xyz);
      behaviour.update(); // sends the request
      asked++;
      askedNs = nowNs;
      if (nowNs - logNs > 5_000_000_000L) {
         logNs = nowNs;
         Log.info("harness: path_many=" + places + ": " + asked + " asked, " + found + " found, " + failed + " without a path, " + silent + " without an answer in 2 s");
      }
   }
}
