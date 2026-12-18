package zombie.core.math;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector2f;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.UsedFromLua;
import zombie.core.math.interpolators.LerpType;
import zombie.iso.IsoUtils;
import zombie.iso.Vector2;
import zombie.iso.Vector3;
import zombie.util.StringUtils;

@UsedFromLua
public final class PZMath {
   public static final float PI = (float) Math.PI;
   public static final float PI2 = (float) (Math.PI * 2);
   public static final float halfPI = (float) (Math.PI / 2);
   public static final float degToRads = (float) (Math.PI / 180.0);
   public static final float radToDegs = 180.0F / (float)Math.PI;
   public static final long microsToNanos = 1000L;
   public static final long millisToMicros = 1000L;
   public static final long secondsToMillis = 1000L;
   public static long secondsToNanos = 1000000000L;
   private static final double SEGMENT_LENGTH_SQUARED_EPSILON = 1.0E-12;

   public static float almostUnitIdentity(float x) {
      return x * x * (2.0F - x);
   }

   public static float almostIdentity(float x, float m, float n) {
      if (x > m) {
         return x;
      }

      float a = 2.0F * n - m;
      float b = 2.0F * m - 3.0F * n;
      float t = x / m;
      return (a * t + b) * t * t + n;
   }

   public static float gain(float x, float k) {
      float a = (float)(0.5 * Math.pow(2.0F * (x < 0.5F ? x : 1.0F - x), k));
      return x < 0.5F ? a : 1.0F - a;
   }

   public static float clamp(float val, float min, float max) {
      if (val < min) {
         return min;
      } else {
         return val > max ? max : val;
      }
   }

   public static long clamp(long val, long min, long max) {
      if (val < min) {
         return min;
      } else {
         return val > max ? max : val;
      }
   }

   public static int clamp(int val, int min, int max) {
      if (val < min) {
         return min;
      } else {
         return val > max ? max : val;
      }
   }

   public static double clamp(double val, double min, double max) {
      if (val < min) {
         return min;
      } else {
         return val > max ? max : val;
      }
   }

   public static float clampFloat(float val, float min, float max) {
      return clamp(val, min, max);
   }

   public static float clamp_01(float val) {
      return clamp(val, 0.0F, 1.0F);
   }

   public static double clampDouble_01(double val) {
      return clamp(val, 0.0, 1.0);
   }

   public static Quaternion setFromAxisAngle(float ax, float ay, float az, float angleRadians, Quaternion result) {
      result.x = ax;
      result.y = ay;
      result.z = az;
      float n = (float)Math.sqrt(result.x * result.x + result.y * result.y + result.z * result.z);
      float s = (float)(Math.sin(0.5 * angleRadians) / n);
      result.x *= s;
      result.y *= s;
      result.z *= s;
      result.w = (float)Math.cos(0.5 * angleRadians);
      return result;
   }

   public static float lerp(float src, float dest, float alpha) {
      return src + (dest - src) * alpha;
   }

   public static float lerp(float src, float dest, float alpha, LerpType lerpType) {
      return switch (lerpType) {
         case Linear -> lerp(src, dest, alpha);
         case EaseOutQuad -> lerp(src, dest, lerpFunc_EaseOutQuad(alpha));
         case EaseInQuad -> lerp(src, dest, lerpFunc_EaseInQuad(alpha));
         case EaseOutInQuad -> lerp(src, dest, lerpFunc_EaseOutInQuad(alpha));
         default -> throw new UnsupportedOperationException();
      };
   }

   public static float lerpAngle(float src, float dest, float alpha) {
      float diff = getClosestAngle(src, dest);
      float lerped = src + alpha * diff;
      return wrap(lerped, (float) -Math.PI, (float) Math.PI);
   }

   public static Vector3f lerp(Vector3f out, Vector3f a, Vector3f b, float t) {
      out.set(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
      return out;
   }

   public static Vector3 lerp(Vector3 out, Vector3 a, Vector3 b, float t) {
      out.set(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
      return out;
   }

   public static Vector2 lerp(Vector2 out, Vector2 a, Vector2 b, float t) {
      out.set(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t);
      return out;
   }

   public static float c_lerp(float src, float dest, float alpha) {
      float t2 = (float)(1.0 - Math.cos(alpha * (float) Math.PI)) / 2.0F;
      return src * (1.0F - t2) + dest * t2;
   }

   public static Quaternion slerp(Quaternion result, Quaternion from, Quaternion to, float alpha) {
      double dot = from.x * to.x + from.y * to.y + from.z * to.z + from.w * to.w;
      double absDot = dot < 0.0 ? -dot : dot;
      double scale0 = 1.0F - alpha;
      double scale1 = alpha;
      if (1.0 - absDot > 0.1) {
         double angle = org.joml.Math.acos(absDot);
         double sinAngle = org.joml.Math.sin(angle);
         double invSinAngle = 1.0 / sinAngle;
         scale0 = org.joml.Math.sin(angle * (1.0 - alpha)) * invSinAngle;
         scale1 = org.joml.Math.sin(angle * alpha) * invSinAngle;
      }

      if (dot < 0.0) {
         scale1 = -scale1;
      }

      result.set(
         (float)(scale0 * from.x + scale1 * to.x),
         (float)(scale0 * from.y + scale1 * to.y),
         (float)(scale0 * from.z + scale1 * to.z),
         (float)(scale0 * from.w + scale1 * to.w)
      );
      return result;
   }

   public static float sqrt(float val) {
      return org.joml.Math.sqrt(val);
   }

   public static float lerpFunc_EaseOutQuad(float x) {
      return x * x;
   }

   public static float lerpFunc_EaseInQuad(float x) {
      float revX = 1.0F - x;
      return 1.0F - revX * revX;
   }

   public static float lerpFunc_EaseOutInQuad(float x) {
      return x < 0.5F ? lerpFunc_EaseOutQuad(x) * 2.0F : 0.5F + lerpFunc_EaseInQuad(2.0F * x - 1.0F) / 2.0F;
   }

   public static double tryParseDouble(String varStr, double defaultVal) {
      if (StringUtils.isNullOrWhitespace(varStr)) {
         return defaultVal;
      }

      try {
         return Double.parseDouble(varStr.trim());
      } catch (NumberFormatException ignored) {
         return defaultVal;
      }
   }

   public static float tryParseFloat(String varStr, float defaultVal) {
      if (StringUtils.isNullOrWhitespace(varStr)) {
         return defaultVal;
      }

      try {
         return Float.parseFloat(varStr.trim());
      } catch (NumberFormatException ignored) {
         return defaultVal;
      }
   }

   public static boolean canParseFloat(String varStr) {
      if (StringUtils.isNullOrWhitespace(varStr)) {
         return false;
      }

      try {
         Float.parseFloat(varStr.trim());
         return true;
      } catch (NumberFormatException ignored) {
         return false;
      }
   }

   public static int tryParseInt(String varStr, int defaultVal) {
      if (StringUtils.isNullOrWhitespace(varStr)) {
         return defaultVal;
      }

      try {
         return Integer.parseInt(varStr.trim());
      } catch (NumberFormatException ignored) {
         return defaultVal;
      }
   }

   public static float pow(float a, float b) {
      return (float)Math.pow(a, b);
   }

   public static float squared(float a) {
      return a * a;
   }

   public static float degToRad(float degrees) {
      return (float) (Math.PI / 180.0) * degrees;
   }

   public static float radToDeg(float radians) {
      return (180.0F / (float)Math.PI) * radians;
   }

   public static float getClosestAngle(float radsA, float radsB) {
      float angleA = wrap(radsA, (float) (Math.PI * 2));
      float angleB = wrap(radsB, (float) (Math.PI * 2));
      float diff = angleB - angleA;
      return wrap(diff, (float) -Math.PI, (float) Math.PI);
   }

   public static float getClosestAngleDegrees(float degsA, float degsB) {
      float radsA = degToRad(degsA);
      float radsB = degToRad(degsB);
      float closestAngleRads = getClosestAngle(radsA, radsB);
      return radToDeg(closestAngleRads);
   }

   public static int sign(float val) {
      return val > 0.0F ? 1 : (val < 0.0F ? -1 : 0);
   }

   public static int fastfloor(double val) {
      int xi = (int)val;
      return val < xi ? xi - 1 : xi;
   }

   public static int fastfloor(float val) {
      int xi = (int)val;
      return val < xi ? xi - 1 : xi;
   }

   public static int coorddivision(int value, int divisor) {
      return fastfloor((float)value / divisor);
   }

   public static int coordmodulo(int value, int divisor) {
      return value - fastfloor((float)value / divisor) * divisor;
   }

   public static float coordmodulof(float value, int divisor) {
      return value - fastfloor(value / divisor) * divisor;
   }

   public static float floor(float val) {
      return fastfloor(val);
   }

   public static double floor(double val) {
      return fastfloor(val);
   }

   public static float ceil(float val) {
      return val >= 0.0F ? (int)(val + 0.9999999F) : (int)(val - 1.0E-7F);
   }

   public static float frac(float val) {
      float whole = floor(val);
      return val - whole;
   }

   public static float wrap(float val, float range) {
      if (range == 0.0F) {
         return 0.0F;
      } else if (range < 0.0F) {
         return 0.0F;
      } else if (val < 0.0F) {
         float multipleNegative = -val / range;
         float fracUp = 1.0F - frac(multipleNegative);
         return fracUp * range;
      } else {
         float multiple = val / range;
         float frac = frac(multiple);
         return frac * range;
      }
   }

   public static float wrap(float val, float min, float max) {
      float realMax = max(max, min);
      float realMin = min(max, min);
      float range = realMax - realMin;
      float relVal = val - realMin;
      float wrappedRelVal = wrap(relVal, range);
      return realMin + wrappedRelVal;
   }

   public static float max(float a, float b) {
      return a > b ? a : b;
   }

   public static float max(float a, float b, float c) {
      return max(a, max(b, c));
   }

   public static float max(float a, float b, float c, float d) {
      return max(a, max(b, max(c, d)));
   }

   public static float max(float a, float b, float c, float d, float e) {
      return max(a, max(b, max(c, max(d, e))));
   }

   public static int max(int a, int b) {
      return a > b ? a : b;
   }

   public static int max(int a, int b, int c) {
      return max(a, max(b, c));
   }

   public static int max(int a, int b, int c, int d) {
      return max(a, b, max(c, d));
   }

   public static int max(int a, int b, int c, int d, int e) {
      return max(a, b, c, max(d, e));
   }

   public static float min(float a, float b) {
      return a > b ? b : a;
   }

   public static float min(float a, float b, float c) {
      return min(a, min(b, c));
   }

   public static float min(float a, float b, float c, float d) {
      return min(a, min(b, min(c, d)));
   }

   public static float min(float a, float b, float c, float d, float e) {
      return min(a, min(b, min(c, min(d, e))));
   }

   public static int min(int a, int b) {
      return a > b ? b : a;
   }

   public static int min(int a, int b, int c) {
      return max(a, max(b, c));
   }

   public static int min(int a, int b, int c, int d) {
      return max(a, b, max(c, d));
   }

   public static int min(int a, int b, int c, int d, int e) {
      return max(a, b, c, max(d, e));
   }

   public static float abs(float val) {
      return val * sign(val);
   }

   public static int abs(int val) {
      return val * sign(val);
   }

   public static boolean equal(float a, float b) {
      float delta = 1.0E-7F;
      return equal(a, b, 1.0E-7F);
   }

   public static boolean equal(float a, float b, float delta) {
      float diff = b - a;
      float absDiff = abs(diff);
      return absDiff < delta;
   }

   public static Matrix4f convertMatrix(org.joml.Matrix4f src, Matrix4f dst) {
      if (dst == null) {
         dst = new Matrix4f();
      }

      dst.m00 = src.m00();
      dst.m01 = src.m01();
      dst.m02 = src.m02();
      dst.m03 = src.m03();
      dst.m10 = src.m10();
      dst.m11 = src.m11();
      dst.m12 = src.m12();
      dst.m13 = src.m13();
      dst.m20 = src.m20();
      dst.m21 = src.m21();
      dst.m22 = src.m22();
      dst.m23 = src.m23();
      dst.m30 = src.m30();
      dst.m31 = src.m31();
      dst.m32 = src.m32();
      dst.m33 = src.m33();
      return dst;
   }

   public static org.joml.Matrix4f convertMatrix(Matrix4f src, org.joml.Matrix4f dst) {
      if (dst == null) {
         dst = new org.joml.Matrix4f();
      }

      return dst.set(
         src.m00, src.m01, src.m02, src.m03, src.m10, src.m11, src.m12, src.m13, src.m20, src.m21, src.m22, src.m23, src.m30, src.m31, src.m32, src.m33
      );
   }

   public static float step(float from, float to, float delta) {
      if (from > to) {
         return max(from + delta, to);
      } else {
         return from < to ? min(from + delta, to) : from;
      }
   }

   public static float angleBetween(Vector2 va, Vector2 vb) {
      float vax = va.x;
      float vay = va.y;
      float vbx = vb.x;
      float vby = vb.y;
      return angleBetween(vax, vay, vbx, vby);
   }

   public static float angleBetween(float ax, float ay, float bx, float by) {
      float vaLength = sqrt(ax * ax + ay * ay);
      if (vaLength == 0.0F) {
         return 0.0F;
      }

      float vbLength = sqrt(bx * bx + by * by);
      if (vbLength == 0.0F) {
         return 0.0F;
      }

      ax /= vaLength;
      ay /= vaLength;
      bx /= vbLength;
      by /= vbLength;
      return angleBetweenNormalized(ax, bx, ay, by);
   }

   public static float angleBetweenNormalized(float ax, float bx, float ay, float by) {
      float dot = clamp(ax * bx + ay * by, -1.0F, 1.0F);
      float absAngle = acosf(dot);
      float cross = ax * by - ay * bx;
      int angleSign = sign(cross);
      return absAngle * angleSign;
   }

   public static float acosf(float a) {
      return (float)Math.acos(a);
   }

   public static float calculateBearing(Vector3 fromPosition, Vector2 fromForward, Vector3 toPosition) {
      float toTargetX = toPosition.x - fromPosition.x;
      float toTargetY = toPosition.y - fromPosition.y;
      return angleBetween(fromForward.x, fromForward.y, toTargetX, toTargetY) * (180.0F / (float)Math.PI);
   }

   public static Vector3f rotateVector(Vector3f vector, Quaternion quaternion, Vector3f result) {
      float qx = quaternion.x;
      float qy = quaternion.y;
      float qz = quaternion.z;
      float qw = quaternion.w;
      float vx = vector.x;
      float vy = vector.y;
      float vz = vector.z;
      return rotateVector(vx, vy, vz, qx, qy, qz, qw, result);
   }

   public static Vector3f rotateVector(float vx, float vy, float vz, float qx, float qy, float qz, float qw, Vector3f result) {
      float dotUU = qx * qx + qy * qy + qz * qz;
      float dotUV = qx * vx + qy * vy + qz * vz;
      float crossUVx = qy * vz - qz * vy;
      float crossUVy = -(qx * vz - qz * vx);
      float crossUVz = qx * vy - qy * vx;
      result.x = 2.0F * dotUV * qx + (qw * qw - dotUU) * vx + 2.0F * qw * crossUVx;
      result.y = 2.0F * dotUV * qy + (qw * qw - dotUU) * vy + 2.0F * qw * crossUVy;
      result.z = 2.0F * dotUV * qz + (qw * qw - dotUU) * vz + 2.0F * qw * crossUVz;
      return result;
   }

   public static Vector2 rotateVector(float vx, float vy, float qx, float qy, float qz, float qw, Vector2 result) {
      float dotUU = qx * qx + qy * qy + qz * qz;
      float dotUV = qx * vx + qy * vy;
      float crossUVx = -(qz * vy);
      float crossUVy = qz * vx;
      result.x = 2.0F * dotUV * qx + (qw * qw - dotUU) * vx + 2.0F * qw * crossUVx;
      result.y = 2.0F * dotUV * qy + (qw * qw - dotUU) * vy + 2.0F * qw * crossUVy;
      return result;
   }

   public static Vector3 cross(Vector3 a, Vector3 b, Vector3 out) {
      return cross(a.x, a.y, a.z, b.x, b.y, b.z, out);
   }

   private static Vector3 cross(float ux, float uy, float uz, float vx, float vy, float vz, Vector3 out) {
      float crossUVx = uy * vz - uz * vy;
      float crossUVy = -(ux * vz - uz * vx);
      float crossUVz = ux * vy - uy * vx;
      return out.set(crossUVx, crossUVy, crossUVz);
   }

   public static float getLength(float x, float y) {
      return sqrt(getLengthSq(x, y));
   }

   public static float getLengthSq(float x, float y) {
      return x * x + y * y;
   }

   public static boolean isBetween(float value, float min, float max) {
      return value >= min && value < max;
   }

   public static boolean isNullOrZero(Vector2 vec) {
      return vec == null || isZero(vec);
   }

   private static boolean isZero(Vector2 vec) {
      return vec.x == 0.0F && vec.y == 0.0F;
   }

   public static int smallestEncompassingPowerOfTwo(int input) {
      return input <= 1 ? 1 : 1 << 32 - Integer.numberOfLeadingZeros(input - 1);
   }

   public static PZMath.SideOfLine testSideOfLine(float x1, float y1, float x2, float y2, float px, float py) {
      float d = (px - x1) * (y2 - y1) - (py - y1) * (x2 - x1);
      return d > 0.0F ? PZMath.SideOfLine.Left : (d < 0.0F ? PZMath.SideOfLine.Right : PZMath.SideOfLine.OnLine);
   }

   public static <E> void normalize(List<E> list, PZMath.FloatGet<E> floatGet, PZMath.FloatSet<E> floatSet) {
      float[] values = new float[list.size()];

      for (int i = 0; i < list.size(); i++) {
         values[i] = floatGet.get(list.get(i));
      }

      normalize(values);

      for (int i = 0; i < list.size(); i++) {
         floatSet.set(list.get(i), values[i]);
      }
   }

   public static <E> void normalize(E[] list, PZMath.FloatGet<E> floatGet, PZMath.FloatSet<E> floatSet) {
      float[] values = new float[list.length];

      for (int i = 0; i < list.length; i++) {
         values[i] = floatGet.get(list[i]);
      }

      normalize(values);

      for (int i = 0; i < list.length; i++) {
         floatSet.set(list[i], values[i]);
      }
   }

   public static float[] normalize(float[] weights) {
      int n = weights.length;
      float total = 0.0F;
      int i = n;

      while (--i >= 0) {
         total += weights[i];
      }

      if (total != 0.0F) {
         i = n;

         while (--i >= 0) {
            weights[i] /= total;
         }
      }

      return weights;
   }

   public static ArrayList<Double> normalize(ArrayList<Double> list) {
      float[] values = new float[list.size()];

      for (int i = 0; i < list.size(); i++) {
         values[i] = list.get(i).floatValue();
      }

      normalize(values);
      list.clear();

      for (int i = 0; i < values.length; i++) {
         list.add((double)values[i]);
      }

      return list;
   }

   public static float roundFloatPos(float number, int scale) {
      int pow = 10;

      for (int i = 1; i < scale; i++) {
         pow *= 10;
      }

      float tmp = number * pow;
      return (float)((int)(tmp - (int)tmp >= 0.5F ? tmp + 1.0F : tmp)) / pow;
   }

   public static float roundFloat(float value, int scale) {
      int pow = 10;

      for (int i = 1; i < scale; i++) {
         pow *= 10;
      }

      float tmp = value * pow;
      float tmpSub = tmp - (int)tmp;
      return (float)((int)(value >= 0.0F ? (tmpSub >= 0.5F ? tmp + 1.0F : tmp) : (tmpSub >= -0.5F ? tmp : tmp - 1.0F))) / pow;
   }

   public static int nextPowerOfTwo(int value) {
      if (value == 0) {
         return 1;
      }

      value = --value | value >> 1;
      value |= value >> 2;
      value |= value >> 4;
      value |= value >> 8;
      value |= value >> 16;
      return value + 1;
   }

   public static float roundToNearest(float val) {
      int sign = sign(val);
      return floor(val + 0.5F * sign);
   }

   public static int roundToInt(float val) {
      return (int)(roundToNearest(val) + 1.0E-4F);
   }

   public static float roundToIntPlus05(float val) {
      return floor(val) + 0.5F;
   }

   public static float roundFromEdges(float val) {
      float threshold = 0.2F;
      float valInt = fastfloor(val);
      float valfrac = val - valInt;
      if (valfrac < 0.2F) {
         return valInt + 0.2F;
      } else {
         return valfrac > 0.8F ? valInt + 1.0F - 0.2F : val;
      }
   }

   public static Vector3 closestVector3(float lx0, float ly0, float lz0, float lx1, float ly1, float lz1, float x, float y, float z) {
      Vector3 a = new Vector3(lx0, ly0, lz0);
      Vector3 b = new Vector3(lx1, ly1, lz1);
      Vector3 p = new Vector3(x, y, z);
      float abX = b.x - a.x;
      float abY = b.y - a.y;
      float abZ = b.z - a.z;
      float apX = p.x - a.x;
      float apY = p.y - a.y;
      float apZ = p.z - a.z;
      float dotProductAPAB = apX * abX + apY * abY + apZ * abZ;
      float dotProductABAB = abX * abX + abY * abY + abZ * abZ;
      float projectionScalar = dotProductAPAB / dotProductABAB;
      projectionScalar = org.joml.Math.max(0.0F, org.joml.Math.min(1.0F, projectionScalar));
      float closestX = a.x + projectionScalar * abX;
      float closestY = a.y + projectionScalar * abY;
      float closestZ = a.z + projectionScalar * abZ;
      return new Vector3(closestX, closestY, closestZ);
   }

   public static float isLeft(float x0, float y0, float x1, float y1, float x2, float y2) {
      return (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0);
   }

   public static boolean intersectLineSegments(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, Vector2f intersection) {
      float d = (y4 - y3) * (x2 - x1) - (x4 - x3) * (y2 - y1);
      if (d == 0.0F) {
         return false;
      }

      float yd = y1 - y3;
      float xd = x1 - x3;
      float ua = ((x4 - x3) * yd - (y4 - y3) * xd) / d;
      if (!(ua < 0.0F) && !(ua > 1.0F)) {
         float ub = ((x2 - x1) * yd - (y2 - y1) * xd) / d;
         if (!(ub < 0.0F) && !(ub > 1.0F)) {
            if (intersection != null) {
               intersection.set(x1 + (x2 - x1) * ua, y1 + (y2 - y1) * ua);
            }

            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public static boolean intersectLineSegments(Vector2f p1, Vector2f p2, Vector2f q1, Vector2f q2, Vector2f intersection) {
      return intersectLineSegments(p1.x, p1.y, p2.x, p2.y, q1.x, q1.y, q2.x, q2.y, intersection);
   }

   public static boolean lineSegmentsIntersect(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4) {
      return intersectLineSegments(x1, y1, x2, y2, x3, y3, x4, y4, null);
   }

   public static boolean lineSegmentsIntersect(Vector2f p1, Vector2f p2, Vector2f q1, Vector2f q2) {
      return intersectLineSegments(p1, p2, q1, q2, null);
   }

   public static double closestPointOnLineSegment(float x1, float y1, float x2, float y2, float px, float py, double endpointSnapEpsilon, Vector2f out) {
      double dx = x2 - x1;
      double dy = y2 - y1;
      double segmentLengthSquared = dx * dx + dy * dy;
      if (segmentLengthSquared < 1.0E-12) {
         if (out != null) {
            out.set(x1, y1);
         }

         double ddx = px - x1;
         double ddy = py - y1;
         return ddx * ddx + ddy * ddy;
      } else {
         double u = ((px - x1) * dx + (py - y1) * dy) / segmentLengthSquared;
         if (u <= endpointSnapEpsilon) {
            if (out != null) {
               out.set(x1, y1);
            }

            double ddx = px - x1;
            double ddy = py - y1;
            return ddx * ddx + ddy * ddy;
         } else if (u >= 1.0 - endpointSnapEpsilon) {
            if (out != null) {
               out.set(x2, y2);
            }

            double ddx = px - x2;
            double ddy = py - y2;
            return ddx * ddx + ddy * ddy;
         } else {
            double xu = x1 + u * dx;
            double yu = y1 + u * dy;
            if (out != null) {
               out.set((float)xu, (float)yu);
            }

            double ddx = px - xu;
            double ddy = py - yu;
            return ddx * ddx + ddy * ddy;
         }
      }
   }

   public static double closestPointsOnLineSegments(float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, Vector2f p1, Vector2f p2) {
      double eta = 1.0E-6;
      float rx = x3 - x1;
      float ry = y3 - y1;
      float ux = x2 - x1;
      float uy = y2 - y1;
      float vx = x4 - x3;
      float vy = y4 - y3;
      float ru = rx * ux + ry * uy;
      float rv = rx * vx + ry * vy;
      float uu = ux * ux + uy * uy;
      float uv = ux * vx + uy * vy;
      float vv = vx * vx + vy * vy;
      float det = uu * vv - uv * uv;
      float s;
      float t;
      if (det < 1.0E-6 * uu * vv) {
         s = clamp_01(ru / uu);
         t = 0.0F;
      } else {
         s = clamp_01((ru * vv - rv * uv) / det);
         t = clamp_01((ru * uv - rv * uu) / det);
      }

      float newS = clamp_01((t * uv + ru) / uu);
      float newT = clamp_01((s * uv - rv) / vv);
      p1.set(x1 + newS * ux, y1 + newS * uy);
      p2.set(x3 + newT * vx, y3 + newT * vy);
      return IsoUtils.DistanceToSquared(p1.x, p1.y, p2.x, p2.y);
   }

   public interface FloatGet<E> {
      float get(E var1);
   }

   public interface FloatSet<E> {
      void set(E var1, float var2);
   }

   public enum SideOfLine {
      Left,
      OnLine,
      Right;
   }

   /** pzopt: B210, round down without a compare: the same answer except below -2^31, where the stock one wraps round. */
   private static int pzoptBr210p_fastfloor(double val) { // pzopt
      return (int)Math.floor(val);
   }

   private static int pzoptBr210p_fastfloor(float val) { // pzopt: B210
      return (int)Math.floor(val);
   }

   /** pzopt: B208, the whole-number ones by the compiler's min / max, sign by signum; the float min / max / clamp are no exact match (NaN, -0.0) and stay. */
   private static int pzoptBr208p_clamp(int val, int min, int max) { // pzopt
      return val < min ? min : Math.min(val, max);
   }

   private static int pzoptBr208p_max(int a, int b) { // pzopt: B208
      return Math.max(a, b);
   }

   private static int pzoptBr208p_min(int a, int b) { // pzopt: B208
      return Math.min(a, b);
   }

   private static int pzoptBr208p_sign(float val) { // pzopt: B208
      return (int)Math.signum(val);
   }

}
