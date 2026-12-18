package zombie.iso;

import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix3f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import zombie.core.math.PZMath;
import zombie.debug.DebugLog;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.util.FastTrig360;

public final class IsoWaterFlow {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.IsoWaterFlow"); // pzopt
   }

   private static final float MIN_DISTANCE = 0.1F;
   private static final float IGNORE_DISTANCE_FACTOR = 10.0F;
   private static final List<WaterFlowObject> POINTS = new ArrayList<>();
   private static final List<Matrix3f> ZONES = new ArrayList<>();
   private static final WaterFlowLookup LOOKUP = new WaterFlowLookup();
   private static final WaterFlowObject TEMP_POINT = new WaterFlowObject();
   private static final List<WaterFlowObject> NEAREST_MULTIPLE = new ArrayList<>();
   private static final Vector3f TEMP_VEC3F = new Vector3f();

   public static void addFlow(float x, float y, float flow, float speed) {
      int degrees = (360 - (int)flow - 45) % 360;
      if (degrees < 0) {
         degrees += 360;
      }

      flow = (float)Math.toRadians(degrees);
      WaterFlowObject point = new WaterFlowObject((int)x, (int)y, flow, speed);
      POINTS.add(point);
      LOOKUP.insert(point);
   }

   public static void addZone(float x1, float y1, float x2, float y2, float shore, float waterGround) {
      if (x1 > x2 || y1 > y2 || shore > 1.0) {
         DebugLog.log("ERROR IsoWaterFlow: Invalid waterzone (" + x1 + ", " + y1 + ", " + x2 + ", " + y2 + ")");
      }

      ZONES.add(new Matrix3f(x1, y1, x2, y2, shore, waterGround, 0.0F, 0.0F, 0.0F));
      if (pzopt.LoopAb.L18) pzoptShores = null; // pzopt: loops=L18
   }

   private static volatile pzopt.ShoreZones pzoptShores; // pzopt: loops=L18, the zones by map cell; null after a zone was added or all were dropped
   private static boolean pzoptUnsorted; // pzopt: loops=L18, a zone too large for the sorting: the search below stays

   public static int getShore(int x, int y) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L18) && !pzoptUnsorted) { // pzopt: loops=L18
         pzopt.ShoreZones shores = pzoptShores; // pzopt: loops=L18
         if (shores == null || shores.count != ZONES.size()) { // pzopt: loops=L18
            shores = pzopt.ShoreZones.of(ZONES); // pzopt: loops=L18
            pzoptShores = shores; // pzopt: loops=L18
            pzoptUnsorted = shores == null; // pzopt: loops=L18
         } // pzopt: loops=L18
         if (shores != null) { // pzopt: loops=L18
            int shore = shores.shore(x, y); // pzopt: loops=L18
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L18, shore == pzoptShore(x, y)); // pzopt: loops=L18
            return shore; // pzopt: loops=L18
         } // pzopt: loops=L18
      } // pzopt: loops=L18
      for (int i = 0; i < ZONES.size(); i++) {
         Matrix3f zone = ZONES.get(i);
         if (zone.m00 <= x && zone.m02 >= x && zone.m01 <= y && zone.m10 >= y) {
            return (int)zone.m11;
         }
      }

      return 1;
   }

   private static int pzoptShore(int x, int y) { // pzopt: devLoopCheck, the game's search
      for (int i = 0; i < ZONES.size(); i++) { // pzopt: loops=L18
         Matrix3f zone = ZONES.get(i); // pzopt: loops=L18
         if (zone.m00 <= x && zone.m02 >= x && zone.m01 <= y && zone.m10 >= y) return (int)zone.m11; // pzopt: loops=L18
      } // pzopt: loops=L18
      return 1; // pzopt: loops=L18
   } // pzopt: loops=L18

   private static float trigonometricCircleMethod(float angle1, float weight1, float angle2, float weight2) {
      float x = weight1 * FastTrig360.cos(angle1) + weight2 * FastTrig360.cos(angle2);
      float y = weight1 * FastTrig360.sin(angle1) + weight2 * FastTrig360.sin(angle2);
      return PZMath.wrap(FastTrig360.approximateAtan2(y, x), 0.0F, (float) (Math.PI * 2));
   }

   private static void blendDistFlowSpeed(float distA, float radiansA, float speedA, float distB, float radiansB, float speedB, Vector3f out) {
      float distA2 = PZMath.max(distA, 0.1F);
      float distB2 = PZMath.max(distB, 0.1F);
      float dist = distA2 + distB2;
      out.x = trigonometricCircleMethod(radiansA, 1.0F - distA2 / dist, radiansB, 1.0F - distB2 / dist);
      out.y = speedA * (1.0F - distA2 / dist) + speedB * (1.0F - distB2 / dist);
      out.z = distA2 * (1.0F - distA2 / dist) + distB2 * (1.0F - distB2 / dist);
   }

   /** pzopt: loops=L37, the offsets of the shore test that can lower the speed, nearest first, and what each makes of it. */
   private static final int[] pzoptDx = new int[45], pzoptDy = new int[45]; // pzopt: loops=L37
   private static final float[] pzoptSlow = new float[45]; // pzopt: loops=L37

   static { // pzopt: loops=L37
      int n = 0; // pzopt: loops=L37
      for (int d = 0; d < 16; d++) { // pzopt: loops=L37
         for (int dx = -5; dx < 5; dx++) { // pzopt: loops=L37
            for (int dy = -5; dy < 5; dy++) { // pzopt: loops=L37
               if (dx * dx + dy * dy == d) { // pzopt: loops=L37
                  pzoptDx[n] = dx; // pzopt: loops=L37
                  pzoptDy[n] = dy; // pzopt: loops=L37
                  pzoptSlow[n++] = (float)Math.min(1.0F, Math.max(0.0, Math.sqrt(dx * dx + dy * dy)) / 4.0); // pzopt: loops=L37
               } // pzopt: loops=L37
            } // pzopt: loops=L37
         } // pzopt: loops=L37
      } // pzopt: loops=L37
   } // pzopt: loops=L37

   /** pzopt: loops=L37, 1 or the share of the nearest square that is no water. */
   private static float pzoptShore(IsoCell cell, int x, int y) { // pzopt: loops=L37
      for (int i = 0; i < 45; i++) { // pzopt: loops=L37
         IsoGridSquare square = cell.getGridSquare(x + pzoptDx[i], y + pzoptDy[i], 0); // pzopt: loops=L37
         if (square == null || !square.getProperties().has(IsoFlagType.water)) return pzoptSlow[i]; // pzopt: loops=L37
      } // pzopt: loops=L37
      return 1.0F; // pzopt: loops=L37
   } // pzopt: loops=L37

   public static Vector2f getFlow(IsoGridSquare square, int ax, int ay, Vector2f out) {
      if (POINTS.isEmpty()) {
         return out.set(0.0F, 0.0F);
      }

      WaterFlowObject object = TEMP_POINT;
      object.x = square.getX() + ax;
      object.y = square.getY() + ay;
      LOOKUP.nearestMultiple(object, 3, NEAREST_MULTIPLE);
      WaterFlowObject objectA = NEAREST_MULTIPLE.getFirst();
      float distA = PZMath.sqrt(objectA.distSq(object));
      float flow = objectA.radians;
      float speed = objectA.speed;
      if (NEAREST_MULTIPLE.size() > 1) {
         WaterFlowObject objectB = NEAREST_MULTIPLE.get(1);
         float distB = PZMath.sqrt(objectB.distSq(object));
         if (distA * 10.0F >= distB) {
            if (NEAREST_MULTIPLE.size() > 2) {
               WaterFlowObject objectC = NEAREST_MULTIPLE.get(2);
               float distC = PZMath.sqrt(objectC.distSq(object));
               if (distB * 10.0F >= distC) {
                  blendDistFlowSpeed(distB, objectB.radians, objectB.speed, distC, objectC.radians, objectC.speed, TEMP_VEC3F);
                  blendDistFlowSpeed(distA, objectA.radians, objectA.speed, TEMP_VEC3F.z, TEMP_VEC3F.x, TEMP_VEC3F.y, TEMP_VEC3F);
                  flow = TEMP_VEC3F.x;
                  speed = TEMP_VEC3F.y;
               } else {
                  blendDistFlowSpeed(distA, objectA.radians, objectA.speed, distB, objectB.radians, objectB.speed, TEMP_VEC3F);
                  flow = TEMP_VEC3F.x;
                  speed = TEMP_VEC3F.y;
               }
            } else {
               blendDistFlowSpeed(distA, objectA.radians, objectA.speed, distB, objectB.radians, objectB.speed, TEMP_VEC3F);
               flow = TEMP_VEC3F.x;
               speed = TEMP_VEC3F.y;
            }
         }
      }

      float s = 1.0F;
      IsoCell cell = square.getCell();

      boolean pzoptNearest = pzopt.LoopAb.on(pzopt.LoopAb.I_L37); // pzopt: loops=L37
      if (pzoptNearest && !pzopt.LoopCheck.ON) s = pzoptShore(cell, square.x + ax, square.y + ay); // pzopt: loops=L37
      for (int dx = pzoptNearest && !pzopt.LoopCheck.ON ? 5 : -5; dx < 5; dx++) { // pzopt: loops=L37
         for (int dy = -5; dy < 5; dy++) {
            IsoGridSquare square1 = cell.getGridSquare(square.x + ax + dx, square.y + ay + dy, 0);
            if (square1 == null || !square1.getProperties().has(IsoFlagType.water)) {
               s = (float)Math.min(s, Math.max(0.0, Math.sqrt(dx * dx + dy * dy)) / 4.0);
            }
         }
      }

      if (pzoptNearest && pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L37, s == pzoptShore(cell, square.x + ax, square.y + ay)); // pzopt: devLoopCheck
      speed *= s;
      return out.set(flow, speed);
   }

   public static List<WaterFlowObject> getPoints() {
      return POINTS;
   }

   public static WaterFlowObject getNearest(int x, int y) {
      TEMP_POINT.x = x;
      TEMP_POINT.y = y;
      return LOOKUP.nearest(TEMP_POINT);
   }

   public static List<WaterFlowObject> getNearestMultiple(int x, int y, int max) {
      TEMP_POINT.x = x;
      TEMP_POINT.y = y;
      return LOOKUP.nearestMultiple(TEMP_POINT, max, NEAREST_MULTIPLE);
   }

   public static void Reset() {
      POINTS.clear();
      ZONES.clear();
      if (pzopt.LoopAb.L18) pzoptShores = null; // pzopt: loops=L18
      if (pzopt.LoopAb.L18) pzoptUnsorted = false; // pzopt: loops=L18
      LOOKUP.clear();
   }
}
