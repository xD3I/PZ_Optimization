package zombie.vehicles;

import org.joml.Vector2f;
import zombie.pathfind.VehiclePoly;

public final class PolyPolyIntersect {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.vehicles.PolyPolyIntersect"); // pzopt: override marker
   } // pzopt: override marker

   private static final Vector2f tempVector2f_1 = new Vector2f();
   private static final Vector2f tempVector2f_2 = new Vector2f();
   private static final Vector2f tempVector2f_3 = new Vector2f();

   /** pzopt: loops=L21, the same test with the corners read once: the edges of p against both corner sets. */
   private static boolean pzoptApart(VehiclePoly p, VehiclePoly a, VehiclePoly b) {
      float ax1 = a.x1, ay1 = a.y1, ax2 = a.x2, ay2 = a.y2, ax3 = a.x3, ay3 = a.y3, ax4 = a.x4, ay4 = a.y4; // pzopt: loops=L21
      float bx1 = b.x1, by1 = b.y1, bx2 = b.x2, by2 = b.y2, bx3 = b.x3, by3 = b.y3, bx4 = b.x4, by4 = b.y4; // pzopt: loops=L21
      float px = p.x1, py = p.y1; // pzopt: loops=L21
      for (int i = 0; i < 4; i++) { // pzopt: loops=L21
         float qx = i == 0 ? p.x2 : i == 1 ? p.x3 : i == 2 ? p.x4 : p.x1; // pzopt: loops=L21
         float qy = i == 0 ? p.y2 : i == 1 ? p.y3 : i == 2 ? p.y4 : p.y1; // pzopt: loops=L21
         float nx = qy - py, ny = px - qx; // pzopt: loops=L21
         px = qx; // pzopt: loops=L21
         py = qy; // pzopt: loops=L21
         double a1 = nx * ax1 + ny * ay1, a2 = nx * ax2 + ny * ay2, a3 = nx * ax3 + ny * ay3, a4 = nx * ax4 + ny * ay4; // pzopt: loops=L21
         double b1 = nx * bx1 + ny * by1, b2 = nx * bx2 + ny * by2, b3 = nx * bx3 + ny * by3, b4 = nx * bx4 + ny * by4; // pzopt: loops=L21
         if (pzoptMax(a1, a2, a3, a4) < pzoptMin(b1, b2, b3, b4) || pzoptMax(b1, b2, b3, b4) < pzoptMin(a1, a2, a3, a4)) {
            return true; // pzopt: loops=L21
         } // pzopt: loops=L21
      } // pzopt: loops=L21
      return false; // pzopt: loops=L21
   } // pzopt: loops=L21

   private static double pzoptMin(double a, double b, double c, double d) {
      double m = Double.MAX_VALUE; // the stock start value and compares: a value that is not a number is passed over // pzopt: loops=L21
      if (a < m) m = a; // pzopt: loops=L21
      if (b < m) m = b; // pzopt: loops=L21
      if (c < m) m = c; // pzopt: loops=L21
      if (d < m) m = d; // pzopt: loops=L21
      return m; // pzopt: loops=L21
   } // pzopt: loops=L21

   private static double pzoptMax(double a, double b, double c, double d) {
      double m = Double.NEGATIVE_INFINITY; // pzopt: loops=L21
      if (a > m) m = a; // pzopt: loops=L21
      if (b > m) m = b; // pzopt: loops=L21
      if (c > m) m = c; // pzopt: loops=L21
      if (d > m) m = d; // pzopt: loops=L21
      return m; // pzopt: loops=L21
   } // pzopt: loops=L21

   /** pzopt: loops=L21, for the unit test: the new form. */
   public static boolean pzoptIntersects(VehiclePoly a, VehiclePoly b) {
      return !pzoptApart(a, a, b) && !pzoptApart(b, a, b);
   } // pzopt: loops=L21

   public static boolean intersects(VehiclePoly a, VehiclePoly b) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L21)) { // pzopt: loops=L21
         return pzoptIntersects(a, b); // pzopt: loops=L21
      } // pzopt: loops=L21
      for (int pn = 0; pn < 2; pn++) {
         VehiclePoly polygon = pn == 0 ? a : b;

         for (int i1 = 0; i1 < 4; i1++) {
            int i2 = (i1 + 1) % 4;
            Vector2f p1 = getPoint(polygon, i1, tempVector2f_1);
            Vector2f p2 = getPoint(polygon, i2, tempVector2f_2);
            Vector2f normal = tempVector2f_3.set(p2.y - p1.y, p1.x - p2.x);
            double minA = Double.MAX_VALUE;
            double maxA = Double.NEGATIVE_INFINITY;

            for (int i = 0; i < 4; i++) {
               Vector2f p = getPoint(a, i, tempVector2f_1);
               double projected = normal.x * p.x + normal.y * p.y;
               if (projected < minA) {
                  minA = projected;
               }

               if (projected > maxA) {
                  maxA = projected;
               }
            }

            double minB = Double.MAX_VALUE;
            double maxB = Double.NEGATIVE_INFINITY;

            for (int i = 0; i < 4; i++) {
               Vector2f p = getPoint(b, i, tempVector2f_1);
               double projected = normal.x * p.x + normal.y * p.y;
               if (projected < minB) {
                  minB = projected;
               }

               if (projected > maxB) {
                  maxB = projected;
               }
            }

            if (maxA < minB || maxB < minA) {
               return false;
            }
         }
      }

      return true;
   }

   private static Vector2f getPoint(VehiclePoly p, int i, Vector2f v) {
      if (i == 0) {
         return v.set(p.x1, p.y1);
      } else if (i == 1) {
         return v.set(p.x2, p.y2);
      } else if (i == 2) {
         return v.set(p.x3, p.y3);
      } else {
         return i == 3 ? v.set(p.x4, p.y4) : null;
      }
   }
}
