package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.joml.Matrix3f;

/**
 * loops=L18: the map's shore zones sorted into 256-square cells, so a square only looks at the zones that touch its own cell
 * (in the order they were added: the first one that holds the square answers, as in the game). Never changed after it is made.
 */
public final class ShoreZones {
   private static final float[] NONE = new float[0];
   private static final int MOST = 1 << 18; // cells filled in all: a map that needs more keeps the game's search

   private record Cell(int x, int y, float[] zones) {
   }

   private final HashMap<Long, float[]> cells = new HashMap<>();
   private Cell last = new Cell(Integer.MIN_VALUE, 0, NONE); // one reference: a second thread sees an old or the new cell, never half of one

   /** The zones it was made of: another number in the game's list and it is made again. */
   public final int count;

   private ShoreZones(int count) {
      this.count = count;
   }

   /** Null when a zone is too large to sort in. */
   public static ShoreZones of(List<Matrix3f> zones) {
      HashMap<Long, ArrayList<Matrix3f>> at = new HashMap<>();
      int filled = 0;
      for (int i = 0; i < zones.size(); i++) {
         Matrix3f z = zones.get(i);
         if (!(z.m00 <= z.m02 && z.m01 <= z.m10)) {
            continue; // holds no square
         }
         if (!(Math.abs(z.m00) < 1.0E7F && Math.abs(z.m01) < 1.0E7F && Math.abs(z.m02) < 1.0E7F && Math.abs(z.m10) < 1.0E7F)) {
            return null;
         }
         int x0 = (int)Math.floor(z.m00) >> 8, x1 = (int)Math.floor(z.m02) >> 8, y0 = (int)Math.floor(z.m01) >> 8, y1 = (int)Math.floor(z.m10) >> 8;
         if ((x1 - x0 + 1L) * (y1 - y0 + 1L) > MOST - filled) {
            return null;
         }
         filled += (x1 - x0 + 1) * (y1 - y0 + 1);
         for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
               at.computeIfAbsent(key(x, y), k -> new ArrayList<>()).add(z);
            }
         }
      }
      ShoreZones s = new ShoreZones(zones.size());
      at.forEach((k, list) -> {
         float[] f = new float[list.size() * 5];
         int n = 0;
         for (Matrix3f z : list) {
            f[n++] = z.m00;
            f[n++] = z.m02;
            f[n++] = z.m01;
            f[n++] = z.m10;
            f[n++] = z.m11;
         }
         s.cells.put(k, f);
      });
      return s;
   }

   private static long key(int x, int y) {
      return (long)x << 32 | y & 0xFFFFFFFFL;
   }

   public int shore(int x, int y) {
      int cx = x >> 8, cy = y >> 8;
      Cell c = this.last;
      if (c.x != cx || c.y != cy) {
         float[] z = this.cells.get(key(cx, cy));
         this.last = c = new Cell(cx, cy, z == null ? NONE : z);
      }
      float[] z = c.zones;
      for (int i = 0; i < z.length; i += 5) {
         if (z[i] <= x && z[i + 1] >= x && z[i + 2] <= y && z[i + 3] >= y) {
            return (int)z[i + 4];
         }
      }
      return 1;
   }
}
