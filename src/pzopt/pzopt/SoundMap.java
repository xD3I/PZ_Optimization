package pzopt;

import java.util.Arrays;

/**
 * What {@link Sound3D}'s sound meets on its way: the squares round the player as edges. Every square has a north edge, a west edge and a floor, each a
 * kind with the dB it takes away (low / middle / high: below 400 Hz, to 4 kHz, above). The game thread hands in chunks ({@link Cells}, made by
 * {@link SoundMapScan}); the worker owns the rest. No game class in here: tests build their houses by hand.
 * <p>Coordinates: x, y in squares, z in storeys (a storey is 3 squares high). Edge north of (x, y) lies on the line y, edge west on the line x.
 */
final class SoundMap {
   static final int CHUNKS = 6, SIDE = (CHUNKS * 2 + 1) * 8, BELOW = 2, LEVELS = 6, LAYER = SIDE * SIDE, SIZE = LAYER * LEVELS;
   static final float STOREY = 3.0F;

   // kinds
   static final int OPEN = 0, DOORWAY = 1, WINDOW_OPEN = 2, GLASS = 3, DOOR_WOOD = 4, DOOR_METAL = 5, WALL_LIGHT = 6, WALL_WOOD = 7, WALL_BRICK = 8, WALL_METAL = 9, FLOOR_WOOD = 10, FLOOR_HARD = 11, BOARDED = 12,
         GROUND = 13, KINDS = 14;
   /**
    * dB a kind takes: low, middle, high. A real wall takes 30-50; the game itself plays "behind a wall" as -10 / -14 / -30 for a zombie's voice and
    * -0 / -2 / -12 for doors and furniture (its Occlusion, measured with the banks). One wooden wall is about that, a second one adds to it.
    */
   private static final float[][] LOSS = {{0, 0, 0}, {0, 0, 0}, {0.5F, 1, 2}, {3, 6, 13}, {3, 7, 15}, {5, 10, 20}, {4, 9, 20}, {5, 11, 24}, {8, 16, 32}, {7, 14, 27}, {5, 11, 25}, {8, 16, 32}, {2, 5, 11}, {30, 40, 60}};
   static final float[] LOW = column(0), MID = column(1), HIGH = column(2);
   /** How much of the sound that meets a kind is swallowed (the rest comes back): for the rooms' reverb. */
   static final float[] SWALLOWS = {1, 1, 1, 0.06F, 0.10F, 0.06F, 0.10F, 0.09F, 0.05F, 0.04F, 0.10F, 0.04F, 0.2F, 0.25F};

   /** One chunk's edges, floors and roofs: 64 squares a level from level {@code z0}. Made on the game thread, never changed after. */
   static final class Cells {
      final int wx, wy, z0, levels;
      final byte[] north, west, floor;

      Cells(int wx, int wy, int z0, int levels) {
         this.wx = wx;
         this.wy = wy;
         this.z0 = z0;
         this.levels = levels;
         this.north = new byte[64 * levels];
         this.west = new byte[64 * levels];
         this.floor = new byte[64 * levels];
      }

      boolean same(Cells o) {
         return o != null && this.z0 == o.z0 && Arrays.equals(this.north, o.north) && Arrays.equals(this.west, o.west) && Arrays.equals(this.floor, o.floor);
      }
   }

   private final Cells[] chunks = new Cells[(CHUNKS * 2 + 1) * (CHUNKS * 2 + 1)]; // by chunk coordinate modulo the window
   final byte[] north = new byte[SIZE], west = new byte[SIZE], floor = new byte[SIZE];
   int x0, y0, z0; // the window's corner
   private boolean placed;
   /** Grows with every change of what the window shows. */
   int version;

   private static float[] column(int c) {
      float[] r = new float[KINDS];
      for (int i = 0; i < KINDS; i++) {
         r[i] = LOSS[i][c];
      }
      return r;
   }

   static int slot(int wx, int wy) {
      int n = CHUNKS * 2 + 1;
      return Math.floorMod(wy, n) * n + Math.floorMod(wx, n);
   }

   /** The window round the listener. True when it moved. */
   boolean centre(float x, float y, float z) {
      int cx = ((int) Math.floor(x / 8) - CHUNKS) * 8, cy = ((int) Math.floor(y / 8) - CHUNKS) * 8, cz = (int) Math.floor(z + 0.01F) - BELOW;
      if (this.placed && cx == this.x0 && cy == this.y0 && cz == this.z0) {
         return false;
      }
      this.placed = true;
      this.x0 = cx;
      this.y0 = cy;
      this.z0 = cz;
      for (int wy = cy / 8, j = 0; j <= CHUNKS * 2; j++, wy++) {
         for (int wx = cx / 8, i = 0; i <= CHUNKS * 2; i++, wx++) {
            Cells c = this.chunks[slot(wx, wy)];
            this.write(wx, wy, c != null && c.wx == wx && c.wy == wy ? c : null);
         }
      }
      this.version++;
      return true;
   }

   void clear() {
      Arrays.fill(this.chunks, null);
      this.placed = false; // the next centre() writes the empty window
   }

   void put(Cells c) {
      int s = slot(c.wx, c.wy);
      Cells was = this.chunks[s];
      this.chunks[s] = c;
      if (this.placed && this.inside(c.wx * 8, c.wy * 8) && !(was != null && was.wx == c.wx && was.wy == c.wy && c.same(was))) {
         this.write(c.wx, c.wy, c);
         this.version++;
      }
   }

   private boolean inside(int x, int y) {
      return x >= this.x0 && y >= this.y0 && x < this.x0 + SIDE && y < this.y0 + SIDE;
   }

   private void write(int wx, int wy, Cells c) {
      for (int l = 0; l < LEVELS; l++) {
         int from = c == null ? -1 : this.z0 + l - c.z0;
         for (int y = 0; y < 8; y++) {
            int at = this.index(wx * 8, wy * 8 + y, this.z0 + l);
            if (from < 0 || from >= c.levels) {
               Arrays.fill(this.north, at, at + 8, (byte) 0);
               Arrays.fill(this.west, at, at + 8, (byte) 0);
               Arrays.fill(this.floor, at, at + 8, (byte) (c == null && this.z0 + l == 0 ? GROUND : 0));
            } else {
               System.arraycopy(c.north, from * 64 + y * 8, this.north, at, 8);
               System.arraycopy(c.west, from * 64 + y * 8, this.west, at, 8);
               System.arraycopy(c.floor, from * 64 + y * 8, this.floor, at, 8);
            }
         }
      }
   }

   boolean has(int x, int y, int z) {
      return this.inside(x, y) && z >= this.z0 && z < this.z0 + LEVELS;
   }

   int index(int x, int y, int z) {
      return (z - this.z0) * LAYER + (y - this.y0) * SIDE + x - this.x0;
   }

   /** Nothing over a square up to the window's top. */
   boolean sky(int x, int y, int z) {
      for (int l = z + 1; l < this.z0 + LEVELS; l++) {
         if (this.floor[this.index(x, y, l)] != OPEN) {
            return false;
         }
      }
      return true;
   }

   /** What a straight line through the squares meets: {low, middle, high} added to {@code loss}. Outside the window there is nothing. */
   void line(float ax, float ay, float az, float bx, float by, float bz, float[] loss) {
      double dx = bx - ax, dy = by - ay, dz = bz - az;
      int x = (int) Math.floor(ax), y = (int) Math.floor(ay), z = (int) Math.floor(az);
      int ex = (int) Math.floor(bx), ey = (int) Math.floor(by), ez = (int) Math.floor(bz);
      int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
      double tx = dx == 0 ? 9 : (x + (dx > 0 ? 1 : 0) - ax) / dx, ty = dy == 0 ? 9 : (y + (dy > 0 ? 1 : 0) - ay) / dy, tz = dz == 0 ? 9 : (z + (dz > 0 ? 1 : 0) - az) / dz;
      double ix = dx == 0 ? 0 : sx / dx, iy = dy == 0 ? 0 : sy / dy, iz = dz == 0 ? 0 : sz / dz;
      for (int n = Math.abs(ex - x) + Math.abs(ey - y) + Math.abs(ez - z); n > 0; n--) {
         int kind;
         if (tx <= ty && tx <= tz) {
            kind = this.edge(this.west, dx > 0 ? x + 1 : x, y, z);
            x += sx;
            tx += ix;
         } else if (ty <= tz) {
            kind = this.edge(this.north, x, dy > 0 ? y + 1 : y, z);
            y += sy;
            ty += iy;
         } else {
            kind = this.edge(this.floor, x, y, dz > 0 ? z + 1 : z);
            z += sz;
            tz += iz;
         }
         if (kind != 0) {
            loss[0] += LOW[kind];
            loss[1] += MID[kind];
            loss[2] += HIGH[kind];
         }
      }
   }

   /** How far a level ray gets before it meets something solid (a pane, a door, a wall), at most {@code most} squares; 0 = nothing met. */
   float wall(float ax, float ay, float az, float dx, float dy, float most) {
      int x = (int) Math.floor(ax), y = (int) Math.floor(ay), z = (int) Math.floor(az), sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1;
      double tx = Math.abs(dx) < 1e-6 ? 1e9 : (x + (dx > 0 ? 1 : 0) - ax) / dx, ty = Math.abs(dy) < 1e-6 ? 1e9 : (y + (dy > 0 ? 1 : 0) - ay) / dy;
      while (Math.min(tx, ty) < most) {
         if (tx <= ty) {
            if (this.edge(this.west, dx > 0 ? x + 1 : x, y, z) >= GLASS) {
               return (float) Math.max(tx, 0.1);
            }
            x += sx;
            tx += sx / dx;
         } else {
            if (this.edge(this.north, x, dy > 0 ? y + 1 : y, z) >= GLASS) {
               return (float) Math.max(ty, 0.1);
            }
            y += sy;
            ty += sy / dy;
         }
      }
      return 0;
   }

   private int edge(byte[] of, int x, int y, int z) {
      return this.has(x, y, z) ? of[this.index(x, y, z)] : 0;
   }
}
