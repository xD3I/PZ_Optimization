package pzopt;

/**
 * Houses built by hand for SoundPathsTest and the offline rig (tools/sound3d/pzopt/Bed.java).
 * The house: x 20..29, y 20..25 on level 0 (and the same on level 1), a wall down the middle (the edge x = 25) with a doorway at y = 22.
 */
final class SoundHouse {
   static final int W = SoundMap.WALL_LIGHT, B = SoundMap.WALL_BRICK;
   static SoundMap.Cells[][] world;

   static void fresh() {
      world = new SoundMap.Cells[13][13];
      for (int y = 0; y < 13; y++) {
         for (int x = 0; x < 13; x++) {
            world[y][x] = new SoundMap.Cells(x - 3, y - 3, -2, 8);
            java.util.Arrays.fill(world[y][x].floor, 2 * 64, 3 * 64, (byte) SoundMap.GROUND);
         }
      }
   }

   static void set(char what, int x, int y, int z, int kind) {
      SoundMap.Cells c = world[Math.floorDiv(y, 8) + 3][Math.floorDiv(x, 8) + 3];
      (what == 'n' ? c.north : what == 'w' ? c.west : c.floor)[(z + 2) * 64 + (y & 7) * 8 + (x & 7)] = (byte) kind;
   }

   static void house(int middle, int doorway) {
      fresh();
      for (int z = 0; z < 2; z++) {
         for (int x = 20; x < 30; x++) {
            set('n', x, 20, z, B);
            set('n', x, 26, z, B);
         }
         for (int y = 20; y < 26; y++) {
            set('w', 20, y, z, B);
            set('w', 30, y, z, B);
            set('w', 25, y, z, y == 22 ? doorway : middle);
         }
      }
      for (int y = 20; y < 26; y++) {
         for (int x = 20; x < 30; x++) {
            set('f', x, y, 0, SoundMap.FLOOR_WOOD);
            set('f', x, y, 1, SoundMap.FLOOR_WOOD);
            set('f', x, y, 2, SoundMap.FLOOR_WOOD);
         }
      }
   }

   static SoundMap map(float x, float y, float z) {
      SoundMap m = new SoundMap();
      m.centre(x, y, z);
      for (SoundMap.Cells[] row : world) {
         for (SoundMap.Cells c : row) {
            m.put(c);
         }
      }
      return m;
   }
}
