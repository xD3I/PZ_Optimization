package pzopt;

/**
 * The walls of sound3d on houses built by hand: the straight line through the squares, the way round through openings, the rooms' reverberation.
 * The house: x 20..29, y 20..25 on level 0 (and the same on level 1), a wall down the middle (the edge x = 25) with a doorway at y = 22.
 */
public class SoundPathsTest {
   static final int W = SoundMap.WALL_LIGHT, B = SoundMap.WALL_BRICK;

   private static void fresh() {
      SoundHouse.fresh();
   }

   private static void set(char what, int x, int y, int z, int kind) {
      SoundHouse.set(what, x, y, z, kind);
   }

   private static void house(int middle, int doorway) {
      SoundHouse.house(middle, doorway);
   }

   private static SoundMap map(float x, float y, float z) {
      return SoundHouse.map(x, y, z);
   }

   private static SoundPaths.Way hear(SoundMap m, float lx, float ly, float lz, float sx, float sy, float sz) {
      SoundPaths p = new SoundPaths(m);
      p.listen(lx, ly, lz);
      SoundPaths.Way w = new SoundPaths.Way();
      p.hear(sx, sy, sz, false, w);
      return w;
   }

   private static String show(SoundPaths.Way w) {
      return String.format("loss %.1f %.1f %.1f, %.1f squares, towards %.2f %.2f %.2f, round %.2f", w.loss[0], w.loss[1], w.loss[2], w.distance, w.dirX, w.dirY, w.dirZ, w.round);
   }

   public static void main(String[] args) {
      house(W, SoundMap.DOORWAY);
      SoundMap m = map(22.5F, 24.5F, 0.5F);
      // the same room: nothing in between
      SoundPaths.Way w = hear(m, 22.5F, 24.5F, 0.5F, 24.5F, 20.5F, 0.5F);
      Check.check(w.free && w.loss[1] == 0 && Math.abs(w.distance - Math.hypot(2, 4)) < 1e-3, "same room is free: " + show(w));
      // the next room: the straight line meets the wall, the doorway is close by: heard from the doorway, little lost
      w = hear(m, 24.5F, 25.5F, 0.5F, 25.5F, 25.5F, 0.5F);
      Check.check(!w.free && w.dirY < -0.15F, "next room from the doorway: " + show(w));
      Check.check(w.loss[1] < 9 && w.loss[1] > 2 && w.loss[2] > w.loss[1] && w.loss[0] < w.loss[1], "some of it lost, the high notes most: " + show(w));
      float open = w.loss[1];
      // the door shut: more is lost, and it comes rather through the wall
      house(W, SoundMap.DOOR_WOOD);
      w = hear(map(22.5F, 24.5F, 0.5F), 24.5F, 25.5F, 0.5F, 25.5F, 25.5F, 0.5F);
      Check.check(w.loss[1] > open + 1.5F && w.loss[1] <= 9.01F, "a shut door takes more: " + show(w));
      // a brick wall instead: the shut door is the way in, the sound seems to come from it
      house(B, SoundMap.DOOR_WOOD);
      w = hear(map(22.5F, 24.5F, 0.5F), 22.5F, 25.5F, 0.5F, 27.5F, 25.5F, 0.5F);
      Check.check(w.round > 0.6F && w.dirY < -0.3F && w.dirX > 0.3F, "through the door, not through the bricks: " + show(w));
      // no way round at all: the wall alone
      house(B, B);
      w = hear(map(22.5F, 24.5F, 0.5F), 22.5F, 23.5F, 0.5F, 27.5F, 23.5F, 0.5F);
      Check.check(w.round < 0.4F && Math.abs(w.dirY) < 0.2F && w.loss[1] > 13 && w.loss[1] <= 16.01F, "one brick wall: " + show(w));
      // upstairs: through the wooden floor, from above
      w = hear(map(22.5F, 24.5F, 0.5F), 22.5F, 23.5F, 0.5F, 22.5F, 22.5F, 1.5F);
      Check.check(w.dirZ > 0.8F && w.loss[1] > 9 && w.loss[1] <= 11.01F, "from upstairs: " + show(w));
      // a hole in the floor above: free
      set('f', 22, 22, 1, SoundMap.OPEN);
      set('f', 22, 23, 1, SoundMap.OPEN);
      w = hear(map(22.5F, 24.5F, 0.5F), 22.5F, 23.5F, 0.5F, 22.5F, 22.5F, 1.5F);
      Check.check(w.free && w.dirZ > 0.8F, "through the stairwell: " + show(w));
      // thickness adds up, and the cap holds
      w = hear(map(22.5F, 24.5F, 0.5F), 22.5F, 23.5F, 0.5F, 45.5F, 23.5F, 0.5F);
      Check.check(w.loss[1] <= SoundPaths.CAP[1] && w.loss[1] > 16, "two brick walls: " + show(w));
      // from outside through an open window: from the window
      house(W, SoundMap.DOORWAY);
      set('n', 22, 20, 0, SoundMap.WINDOW_OPEN);
      m = map(28.5F, 12.5F, 0.5F);
      w = hear(m, 27.5F, 18.5F, 0.5F, 21.5F, 24.5F, 0.5F);
      Check.check(w.round > 0.6F && w.dirX < -0.8F, "out of the open window: " + show(w));
      // the sky from inside: through the same window, not through the roof
      SoundPaths p = new SoundPaths(m);
      p.listen(23.5F, 23.5F, 0.5F);
      p.hear(200, 100, 60, true, w);
      Check.check(!w.free && w.loss[1] < 11 && w.dirY < 0, "the helicopter through the window: " + show(w));
      p.listen(40.5F, 23.5F, 0.5F);
      p.hear(200, 100, 60, true, w);
      Check.check(w.free && w.dirZ > 0.5F, "the helicopter in the open: " + show(w));
      // a straight diagonal line crosses what it should: both walls of a corner count once each
      float[] loss = new float[3];
      m.line(18.5F, 18.5F, 0.5F, 21.5F, 21.4F, 0.5F, loss);
      Check.check(loss[1] == SoundMap.MID[B], "one wall at the corner: " + loss[1]);
      // and the same from the other end
      float[] back = new float[3];
      m.line(21.5F, 21.4F, 0.5F, 18.5F, 18.5F, 0.5F, back);
      Check.check(back[1] == loss[1], "the same both ways");

      rooms();
      same();
      speed();
      System.out.println("SoundPathsTest ok");
   }

   private static void rooms() {
      house(W, SoundMap.DOORWAY);
      SoundMap m = map(22.5F, 24.5F, 0.5F);
      SoundPaths p = new SoundPaths(m);
      SoundSpace.Finder f = new SoundSpace.Finder(m, p);
      SoundSpace a = f.at(21, 24, 0), b = f.at(28, 21, 0), out = f.at(40, 24, 0);
      Check.check(a != b && a == f.at(24, 20, 0) && a.squares == 30 && b.squares == 30, "a room ends at its doorway: " + a.squares);
      Check.check(out.outdoors && f.at(40, 24, 1) == out && !a.outdoors, "outside is one space");
      Check.check(a.decay > 0.25F && a.decay < 1.0F, "a furnished room rings for about half a second: " + a.decay);
      // the same room opened up rings shorter, a big hard hall much longer
      for (int y = 20; y < 26; y++) set('w', 20, y, 0, SoundMap.DOORWAY);
      m = map(22.5F, 24.5F, 0.5F);
      SoundSpace o = new SoundSpace.Finder(m, new SoundPaths(m)).at(21, 24, 0);
      Check.check(o.decay < a.decay * 0.8F && o.level < a.level, "open doors let it out: " + o.decay);
      fresh();
      for (int y = 10; y < 40; y++) {
         for (int x = 10; x < 40; x++) {
            set('f', x, y, 0, SoundMap.FLOOR_HARD);
            set('f', x, y, 2, SoundMap.FLOOR_HARD);
         }
      }
      for (int i = 10; i < 40; i++) {
         for (int z = 0; z < 2; z++) {
            set('n', i, 10, z, B);
            set('n', i, 40, z, B);
            set('w', 10, i, z, B);
            set('w', 40, i, z, B);
         }
      }
      m = map(22.5F, 24.5F, 0.5F);
      p = new SoundPaths(m);
      f = new SoundSpace.Finder(m, p);
      SoundSpace hall = f.at(20, 20, 0);
      Check.check(hall.squares == 900 && hall.decay > 1.3F && hall.delay > a.delay, "a hall two storeys high: " + hall.decay + " s, " + hall.delay + " ms");
      // a roof and a porch in front of the house, their edge read as a wall (as the parapet was until 2026-12-28) and as nothing (SoundMapScan.frame)
      SoundSpace[] porch = new SoundSpace[2];
      float[][] echo = new float[2][];
      for (int i = 0; i < 2; i++) {
         int edge = i == 0 ? W : SoundMap.OPEN;
         house(W, SoundMap.DOORWAY);
         for (int x = 20; x < 30; x++) {
            set('n', x, 20, 2, edge);
            set('n', x, 26, 2, edge);
         }
         for (int y = 20; y < 26; y++) {
            set('w', 20, y, 2, edge);
            set('w', 30, y, 2, edge);
            set('w', 33, y, 0, edge);
            for (int x = 30; x < 33; x++) {
               set('f', x, y, 0, SoundMap.FLOOR_WOOD);
               set('f', x, y, 1, SoundMap.FLOOR_WOOD);
               if (y == 20) set('n', x, 20, 0, edge);
               if (y == 25) set('n', x, 26, 0, edge);
            }
         }
         SoundMap h = map(25.5F, 23.5F, 2.5F);
         SoundSpace.Finder g = new SoundSpace.Finder(h, new SoundPaths(h));
         g.listen(25.5F, 23.5F, 2.53F);
         Check.check(g.at(25, 23, 2).outdoors, "a roof is under the sky");
         echo[i] = new float[]{g.outside().decay, g.outside().level};
         porch[i] = g.at(31, 23, 0);
         System.out.printf("  edge %s: roof %.2f s %.1f dB, porch of %d squares %.2f s %.1f dB%n", i == 0 ? "a wall" : "low", echo[i][0], echo[i][1], porch[i].squares, porch[i].decay, porch[i].level);
      }
      Check.check(echo[1][0] < 0.6F && echo[1][1] < echo[0][1] - 5, "a roof without walls hardly answers");
      Check.check(!porch[1].outdoors && porch[1].squares == 18 && porch[1].decay < porch[0].decay, "a porch keeps its roof");
      m = map(22.5F, 24.5F, 0.5F);
      p = new SoundPaths(m);
      f = new SoundSpace.Finder(m, p);
      // a street between walls answers, a field hardly
      f.listen(100.5F, 24.5F, 0.5F);
      float field = f.outside().level;
      f.listen(44.5F, 24.5F, 0.5F);
      Check.check(f.outside().level > field + 2, "walls answer: " + field + " / " + f.outside().level);
   }

   /** The window moves in chunks, what it holds stays what it was. */
   private static void same() {
      house(W, SoundMap.DOORWAY);
      SoundMap a = map(22.5F, 24.5F, 0.5F), b = map(30.5F, 24.5F, 0.5F);
      a.centre(30.5F, 24.5F, 0.5F);
      Check.check(a.x0 == b.x0 && java.util.Arrays.equals(a.west, b.west) && java.util.Arrays.equals(a.north, b.north) && java.util.Arrays.equals(a.floor, b.floor), "moved window");
      int v = a.version;
      a.put(SoundHouse.world[5][5]);
      Check.check(a.version == v, "the same chunk again changes nothing");
      a.centre(30.5F, 24.5F, 1.5F);
      Check.check(a.version == v + 1 && a.west[a.index(25, 24, 1)] == W, "up the stairs");
   }

   private static void speed() {
      house(W, SoundMap.DOORWAY);
      SoundMap m = map(22.5F, 24.5F, 0.5F);
      SoundPaths p = new SoundPaths(m);
      SoundPaths.Way w = new SoundPaths.Way();
      long flood = 0, hear = 0;
      for (int r = 0; r < 60; r++) {
         long t = System.nanoTime();
         p.listen(21.5F + r % 2, 24.5F, 0.5F);
         long u = System.nanoTime();
         for (int i = 0; i < 200; i++) {
            p.hear(26.5F + i % 20, 10.5F + i % 13, 0.5F, false, w);
         }
         if (r >= 40) {
            flood += u - t;
            hear += System.nanoTime() - u;
         }
      }
      System.out.printf("  flood %.2f ms over %d squares, %.1f us a sound%n", flood / 20e6, p.settled, hear / 20e3 / 200);
   }
}
