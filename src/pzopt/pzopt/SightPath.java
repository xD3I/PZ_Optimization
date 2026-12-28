package pzopt;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;

/**
 * The way to the nearest square a target can be seen from (HordeTactics.sightWalk): a breadth-first search over the
 * squares, no game classes, so it is tested on a drawn map (SightPathTest).
 */
final class SightPath {
   interface Ground {
      /** the player can stand in the middle of this square */
      boolean stand(int x, int y);

      /** no wall between two squares that share an edge */
      boolean open(int x0, int y0, int x1, int y1);

      /** a shot from this square reaches the target, from a distance worth shooting at */
      boolean view(int x, int y);
   }

   private static final int[][] STEPS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

   /** the squares the last search could walk to, nearest first */
   final ArrayList<int[]> reached = new ArrayList<>();

   /** The squares to walk, the first one next to (sx, sy), the last one with the view; null when no view can be reached. */
   ArrayList<int[]> find(int sx, int sy, int radius, Ground g) {
      reached.clear();
      ArrayDeque<int[]> queue = new ArrayDeque<>();
      HashMap<Long, int[]> from = new HashMap<>();
      int[] start = {sx, sy};
      queue.add(start);
      from.put(key(sx, sy), start);
      while (!queue.isEmpty()) {
         int[] c = queue.poll();
         if (c != start) {
            reached.add(c);
            if (g.view(c[0], c[1])) {
               ArrayList<int[]> path = new ArrayList<>();
               for (int[] n = c; n != start; n = from.get(key(n[0], n[1]))) path.add(0, n);
               return path;
            }
         }
         for (int[] s : STEPS) {
            int nx = c[0] + s[0], ny = c[1] + s[1];
            if (Math.abs(nx - sx) > radius || Math.abs(ny - sy) > radius || from.containsKey(key(nx, ny)) || !g.stand(nx, ny)) continue;
            boolean way = s[0] == 0 || s[1] == 0 ? g.open(c[0], c[1], nx, ny)
                  // over a corner: both squares beside it free, no wall on either way round
                  : g.stand(nx, c[1]) && g.stand(c[0], ny) && g.open(c[0], c[1], nx, c[1]) && g.open(nx, c[1], nx, ny) && g.open(c[0], c[1], c[0], ny) && g.open(c[0], ny, nx, ny);
            if (!way) continue;
            int[] n = {nx, ny};
            from.put(key(nx, ny), c);
            queue.add(n);
         }
      }
      return null;
   }

   private static long key(int x, int y) {
      return ((long)x << 32) | (y & 0xFFFFFFFFL);
   }
}
