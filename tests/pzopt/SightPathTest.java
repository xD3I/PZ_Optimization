package pzopt;

import java.util.ArrayList;

/**
 * The walk to a line of sight on the horde bench's own building (Riverside pier, from the map files, 2026-12-26): three
 * characters a square: west edge, north edge (| - wall, D door, w window), the square (S furniture, f bush, . free).
 */
public class SightPathTest {
   private static final int X0 = 6424, Y0 = 5180;
   private static final String[] MAP = {
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  S  S  S  S  S  S  S  S  S  S  S  S  S  S  S",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  S  S  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S| .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S| .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S  S  S  S  S  .  .  .  .  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  f  f  f  f  f  f  f  f  f  f  f  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         " -. D. -. -S -S -S -S|-S -S|-. -.|-. -.| f  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  S  .  .  .  .  .| .  .| .  .| .  .| f  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  S  .  .  .  .  . -. D.|-S D. -. D.| .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .D .  .  .  .D .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  S|-S D. -. -. -. -. -.  .  .  .  .| .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         " D. -S| S  .  .  .  .  .  S  .  .  .  .| .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .| S  S  S  S  S  S  S  .  .  .  .| f  f  f  f  f  f  f  .  .  .  .  .  .  .  .",
         " -. -.  .  .  .  .  .  .  .  .  .  .  . -. -.| .  .  .  .  f  .  .  .  .  .  .  .  .",
         "  S  .  .  .  .  .  .  .  .  .  .  .  .  S  S| .  .  S  S  f  .  .  .  .  .  .  .  .",
         "  .  .  .  S  .  .  .  .  .  .  S  .  .  .  .| .  .  S  S  f  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .w .  .  .  .  f  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S| S  .  .  .| S  S  S  S  S  Sw .  .  S  S  f  .  .  .  .  .  .  .  .",
         "  S  S  S  S  S| .  .  .  .| S  S  S  S  S  S| .  .  S  S  f  .  .  .  .  .  .  .  .",
         " w. w. -. w. w. -. D. D. -. w. w. -. w. w. -.  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  S  .  S  S  .  .  .  .  .  .  S  S  .  S  S  .  S  S  .  f  .  .  .  .  .  .  .  .",
         "  .  .  S  S  .  .  .  .  .  .  S  S  .  S  S  .  S  S  .  f  .  .  .  .  .  .  .  .",
         "  f  f  f  f  f  .  .  .  .  f  f  f  f  f  f  f  f  f  f  f  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  S  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
         "  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .  .",
   };

   private static char at(int x, int y, int part) {
      int i = (x - X0) * 3 + part;
      return y < Y0 || y >= Y0 + MAP.length || i < 0 || i >= MAP[0].length() ? (part == 2 ? 'S' : ' ') : MAP[y - Y0].charAt(i);
   }

   /** what the edge between two neighbouring squares holds */
   private static char edge(int x0, int y0, int x1, int y1) {
      return x0 != x1 ? at(Math.max(x0, x1), y0, 0) : at(x0, Math.max(y0, y1), 1);
   }

   /** walls and closed doors stop a shot, a window does not; the squares between as in LosUtil.lineClear */
   private static boolean sees(int x0, int y0, int x1, int y1) {
      int n = Math.max(Math.abs(x1 - x0), Math.abs(y1 - y0));
      int px = x0, py = y0;
      for (int i = 1; i <= n; i++) {
         int x = (int)Math.floor(x0 + 0.5D + (x1 - x0) * (double)i / n), y = (int)Math.floor(y0 + 0.5D + (y1 - y0) * (double)i / n);
         boolean blocked = x != px && y != py ? (shut(px, py, x, py) || shut(x, py, x, y)) && (shut(px, py, px, y) || shut(px, y, x, y)) : shut(px, py, x, y);
         if (blocked) return false;
         px = x;
         py = y;
      }
      return true;
   }

   private static boolean shut(int x0, int y0, int x1, int y1) {
      char e = edge(x0, y0, x1, y1);
      return e == '|' || e == '-' || e == 'D';
   }

   private static SightPath.Ground ground(int zx, int zy) {
      return new SightPath.Ground() {
         @Override
         public boolean stand(int x, int y) {
            return at(x, y, 2) == '.';
         }

         @Override
         public boolean open(int x0, int y0, int x1, int y1) {
            return edge(x0, y0, x1, y1) == ' ';
         }

         @Override
         public boolean view(int x, int y) {
            double r = Math.hypot(x - zx, y - zy);
            return r >= 2.5D && r <= 8.5D && sees(x, y, zx, zy);
         }
      };
   }

   public static void main(String[] args) {
      SightPath s = new SightPath();
      // horde-stock4223-14: the player at 6436,5194, the zombie at the side door 6437,5199, a row of bushes between: 443 rounds into the wall
      Check.check(!sees(6436, 5194, 6437, 5199), "the wall is between them");
      ArrayList<int[]> path = s.find(6436, 5194, 28, ground(6437, 5199));
      Check.check(path != null, "a way to see the zombie at the side door");
      int[] end = path.get(path.size() - 1);
      Check.check(path.size() <= 4 && sees(end[0], end[1], 6437, 5199), "a few steps to the east: " + path.size() + " squares to " + end[0] + "," + end[1]);
      int px = 6436, py = 5194;
      for (int[] c : path) {
         Check.check(Math.abs(c[0] - px) <= 1 && Math.abs(c[1] - py) <= 1 && at(c[0], c[1], 2) == '.', "a step onto a free square: " + c[0] + "," + c[1]);
         px = c[0];
         py = c[1];
      }
      // from where every fight starts the side door is in plain sight down the building's east wall
      Check.check(sees(6437, 5188, 6437, 5199), "seen from the north along the wall");
      // horde-1224-14: the zombie inside the building at 6434,5198, 496 rounds into the wall
      Check.check(!sees(6436, 5194, 6434, 5198), "the north rooms are between them");
      path = s.find(6436, 5194, 28, ground(6434, 5198));
      if (path != null) {
         end = path.get(path.size() - 1);
         Check.check(sees(end[0], end[1], 6434, 5198), "the end sees the one inside");
         System.out.println("the zombie inside: " + path.size() + " squares to " + end[0] + "," + end[1]);
      } else {
         Check.check(s.reached.size() > 100, "no view, but the open ground is known for the last resort: " + s.reached.size());
         System.out.println("the zombie inside: seen from nowhere, " + s.reached.size() + " squares reached");
      }
      // shut in on every side: no way, and the search ends
      Check.check(s.find(6436, 5194, 28, new SightPath.Ground() {
         @Override
         public boolean stand(int x, int y) {
            return at(x, y, 2) == '.';
         }

         @Override
         public boolean open(int x0, int y0, int x1, int y1) {
            return edge(x0, y0, x1, y1) == ' ';
         }

         @Override
         public boolean view(int x, int y) {
            return false;
         }
      }) == null, "no view anywhere: null");
      System.out.println("SightPathTest ok");
   }
}
