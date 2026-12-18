package zombie.core.skinnedmodel;

import java.util.List;
import java.util.Stack;
import java.util.concurrent.atomic.AtomicBoolean;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import org.lwjgl.util.vector.Vector4f;
import zombie.core.Color;
import zombie.core.math.PZMath;
import zombie.core.skinnedmodel.model.VertexPositionNormalTangentTextureSkin;
import zombie.popman.ObjectPool;

public final class HelperFunctions {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.HelperFunctions"); // pzopt: override marker
   } // pzopt: override marker

   // pzopt: loops=L15. Every thread that skins characters took one global spin lock per matrix. Each thread keeps up to
   // PZOPT_OWN of them; the shared stack gives and takes the rest, so matrices freed on another thread cannot pile up there.
   private static final int PZOPT_OWN = 16; // pzopt: loops=L15

   private static final class PzoptMatrices { // pzopt: loops=L15
      final Matrix4f[] m = new Matrix4f[PZOPT_OWN]; // pzopt: loops=L15
      int n; // pzopt: loops=L15
   } // pzopt: loops=L15

   private static final ThreadLocal<PzoptMatrices> pzoptOwn = ThreadLocal.withInitial(PzoptMatrices::new); // pzopt: loops=L15

   private static final Vector3f s_zero3 = new Vector3f(0.0F, 0.0F, 0.0F);
   private static final Quaternion s_identityQ = new Quaternion();
   private static final Stack<Matrix4f> MatrixStack = new Stack<>();
   private static final AtomicBoolean MatrixLock = new AtomicBoolean(false);
   private static final ObjectPool<Vector3f> VectorPool = new ObjectPool<>(Vector3f::new, "HelperFunctions.VectorPool");
   private static final ObjectPool<Quaternion> QuaternionPool = new ObjectPool<>(Quaternion::new, "HelperFunctions.QuaternionPool");

   public static int ToRgba(Color color) {
      return (int)color.a << 24 | (int)color.b << 16 | (int)color.g << 8 | (int)color.r;
   }

   public static void returnMatrix(Matrix4f mat) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L15)) { // pzopt: loops=L15
         PzoptMatrices own = pzoptOwn.get(); // pzopt: loops=L15
         if (own.n < PZOPT_OWN) { // pzopt: loops=L15
            own.m[own.n++] = mat; // pzopt: loops=L15
            return; // pzopt: loops=L15
         } // pzopt: loops=L15
      } // pzopt: loops=L15
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      assert !MatrixStack.contains(mat);
      MatrixStack.push(mat);
      MatrixLock.set(false);
   }

   public static Matrix4f getMatrix() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L15)) { // pzopt: loops=L15
         PzoptMatrices own = pzoptOwn.get(); // pzopt: loops=L15
         if (own.n > 0) { // pzopt: loops=L15
            Matrix4f m = own.m[--own.n]; // pzopt: loops=L15
            own.m[own.n] = null; // pzopt: loops=L15
            return m; // pzopt: loops=L15
         } // pzopt: loops=L15
      } // pzopt: loops=L15
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      Matrix4f result;
      if (MatrixStack.isEmpty()) {
         result = new Matrix4f();
      } else {
         result = MatrixStack.pop();
      }

      MatrixLock.set(false);
      return result;
   }

   public static Matrix4f getMatrix(Matrix4f copyFrom) {
      Matrix4f result = getMatrix();
      result.load(copyFrom);
      return result;
   }

   public static Vector3f allocVector3f(float x, float y, float z) {
      Vector3f result = allocVector3f();
      result.set(x, y, z);
      return result;
   }

   public static Vector3f allocVector3f() {
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      Vector3f result = VectorPool.alloc();
      MatrixLock.set(false);
      return result;
   }

   public static void releaseVector3f(Vector3f v) {
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      VectorPool.release(v);
      MatrixLock.set(false);
   }

   public static Quaternion allocQuaternion(float x, float y, float z, float w) {
      Quaternion result = allocQuaternion();
      result.set(x, y, z, w);
      return result;
   }

   public static Quaternion allocQuaternion() {
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      Quaternion result = QuaternionPool.alloc();
      MatrixLock.set(false);
      return result;
   }

   public static void releaseQuaternion(Quaternion q) {
      while (!MatrixLock.compareAndSet(false, true)) {
         Thread.onSpinWait();
      }

      QuaternionPool.release(q);
      MatrixLock.set(false);
   }

   public static Matrix4f CreateFromQuaternion(Quaternion q) {
      Matrix4f result = getMatrix();
      CreateFromQuaternion(q, result);
      return result;
   }

   public static Matrix4f CreateFromQuaternion(Quaternion q, Matrix4f result) {
      result.setIdentity();
      float qLenSq = q.lengthSquared();
      if (qLenSq > 0.0F && qLenSq < 0.99999F || qLenSq > 1.00001F) {
         float qLen = (float)Math.sqrt(qLenSq);
         float invQLen = 1.0F / qLen;
         q.scale(invQLen);
      }

      float xx = q.x * q.x;
      float xy = q.x * q.y;
      float xz = q.x * q.z;
      float wx = q.x * q.w;
      float yy = q.y * q.y;
      float yz = q.y * q.z;
      float wy = q.y * q.w;
      float zz = q.z * q.z;
      float wz = q.z * q.w;
      result.m00 = 1.0F - 2.0F * (yy + zz);
      result.m10 = 2.0F * (xy - wz);
      result.m20 = 2.0F * (xz + wy);
      result.m30 = 0.0F;
      result.m01 = 2.0F * (xy + wz);
      result.m11 = 1.0F - 2.0F * (xx + zz);
      result.m21 = 2.0F * (yz - wx) * 1.0F;
      result.m31 = 0.0F;
      result.m02 = 2.0F * (xz - wy);
      result.m12 = 2.0F * (yz + wx);
      result.m22 = 1.0F - 2.0F * (xx + yy);
      result.m32 = 0.0F;
      result.m03 = 0.0F;
      result.m13 = 0.0F;
      result.m23 = 0.0F;
      result.m33 = 1.0F;
      result.m30 = 0.0F;
      result.m31 = 0.0F;
      result.m32 = 0.0F;
      result.transpose();
      return result;
   }

   public static Matrix4f CreateFromQuaternionPositionScale(Vector3f position, Quaternion rotation, Vector3f scale, Matrix4f result) {
      Matrix4f scl = getMatrix();
      Matrix4f rot = getMatrix();
      CreateFromQuaternionPositionScale(position, rotation, scale, result, rot, scl);
      returnMatrix(scl);
      returnMatrix(rot);
      return result;
   }

   public static float getAngle(float v1x, float v1y, float v2x, float v2y) {
      float crossz = v1x * v2y - v1y * v2x;
      float dotab = v1x * v2x + v1y * v2y;
      float v1length = PZMath.sqrt(v1x * v1x + v1y * v1y);
      float v2length = PZMath.sqrt(v2x * v2x + v2y * v2y);
      float cosAngle = dotab / (v1length * v2length);
      if (cosAngle < -1.0F) {
         cosAngle = -1.0F;
      } else if (cosAngle > 1.0F) {
         cosAngle = 1.0F;
      }

      return (float)Math.acos(cosAngle) * PZMath.sign(crossz);
   }

   public static void CreateFromQuaternionPositionScale(
      Vector3f position, Quaternion rotation, Vector3f scale, HelperFunctions.TransformResult_QPS transformResult
   ) {
      CreateFromQuaternionPositionScale(position, rotation, scale, transformResult.result, transformResult.rot, transformResult.scl);
   }

   private static void CreateFromQuaternionPositionScale(
      Vector3f position, Quaternion rotation, Vector3f scale, Matrix4f result, Matrix4f reusableRotation, Matrix4f reusableScale
   ) {
      reusableScale.setIdentity();
      reusableScale.scale(scale);
      CreateFromQuaternion(rotation, reusableRotation);
      Matrix4f.mul(reusableScale, reusableRotation, result);
      setPosition(result, position);
   }

   public static void TransformVertices(VertexPositionNormalTangentTextureSkin[] vertices, List<Matrix4f> boneTransforms) {
      Vector3 newPos = new Vector3();
      Vector3 newNorm = new Vector3();

      for (VertexPositionNormalTangentTextureSkin vert : vertices) {
         newPos.reset();
         newNorm.reset();
         Vector3 vertPos = vert.position;
         Vector3 vertNorm = vert.normal;
         ApplyBlendBone(vert.blendWeights.x, boneTransforms.get(vert.blendIndices.x), vertPos, vertNorm, newPos, newNorm);
         ApplyBlendBone(vert.blendWeights.y, boneTransforms.get(vert.blendIndices.y), vertPos, vertNorm, newPos, newNorm);
         ApplyBlendBone(vert.blendWeights.z, boneTransforms.get(vert.blendIndices.z), vertPos, vertNorm, newPos, newNorm);
         ApplyBlendBone(vert.blendWeights.w, boneTransforms.get(vert.blendIndices.w), vertPos, vertNorm, newPos, newNorm);
         vertPos.set(newPos);
         vertNorm.set(newNorm);
      }
   }

   public static void ApplyBlendBone(float weight, Matrix4f transform, Vector3 vertPos, Vector3 vertNorm, Vector3 newPos, Vector3 newNorm) {
      if (weight > 0.0F) {
         float inX = vertPos.x();
         float inY = vertPos.y();
         float inZ = vertPos.z();
         float x = transform.m00 * inX + transform.m01 * inY + transform.m02 * inZ + transform.m03;
         float y = transform.m10 * inX + transform.m11 * inY + transform.m12 * inZ + transform.m13;
         float z = transform.m20 * inX + transform.m21 * inY + transform.m22 * inZ + transform.m23;
         newPos.add(x * weight, y * weight, z * weight);
         inX = vertNorm.x();
         inY = vertNorm.y();
         inZ = vertNorm.z();
         x = transform.m00 * inX + transform.m01 * inY + transform.m02 * inZ;
         y = transform.m10 * inX + transform.m11 * inY + transform.m12 * inZ;
         z = transform.m20 * inX + transform.m21 * inY + transform.m22 * inZ;
         newNorm.add(x * weight, y * weight, z * weight);
      }
   }

   public static Vector3f getXAxis(Matrix4f matrix, Vector3f axis) {
      axis.set(matrix.m00, matrix.m10, matrix.m20);
      return axis;
   }

   public static void setXAxis(Matrix4f matrix, Vector3f axis) {
      matrix.m00 = axis.x;
      matrix.m10 = axis.y;
      matrix.m20 = axis.z;
   }

   public static Vector3f getYAxis(Matrix4f matrix, Vector3f axis) {
      axis.set(matrix.m01, matrix.m11, matrix.m21);
      return axis;
   }

   public static void setYAxis(Matrix4f matrix, Vector3f axis) {
      matrix.m01 = axis.x;
      matrix.m11 = axis.y;
      matrix.m21 = axis.z;
   }

   public static Vector3f getZAxis(Matrix4f matrix, Vector3f axis) {
      axis.set(matrix.m02, matrix.m12, matrix.m22);
      return axis;
   }

   public static void setZAxis(Matrix4f matrix, Vector3f axis) {
      matrix.m02 = axis.x;
      matrix.m12 = axis.y;
      matrix.m22 = axis.z;
   }

   public static Vector3f getPosition(Matrix4f matrix, Vector3f pos) {
      pos.set(matrix.m03, matrix.m13, matrix.m23);
      return pos;
   }

   public static zombie.iso.Vector3 getPosition(Matrix4f matrix, zombie.iso.Vector3 pos) {
      pos.set(matrix.m03, matrix.m13, matrix.m23);
      return pos;
   }

   public static void setPosition(Matrix4f matrix, Vector3f pos) {
      matrix.m03 = pos.x;
      matrix.m13 = pos.y;
      matrix.m23 = pos.z;
   }

   public static void setPosition(Matrix4f matrix, float x, float y, float z) {
      matrix.m03 = x;
      matrix.m13 = y;
      matrix.m23 = z;
   }

   public static Quaternion getRotation(Matrix4f matrix, Quaternion rot) {
      return Quaternion.setFromMatrix(matrix, rot);
   }

   public static Vector3f transform(Quaternion rotation, Vector3f vector, Vector3f result) {
      rotation.normalise();
      float s = rotation.w;
      float vX = rotation.x;
      float vY = rotation.y;
      float vZ = rotation.z;
      float s2 = s * s;
      float v2 = vX * vX + vY * vY + vZ * vZ;
      float pX = vector.x;
      float pY = vector.y;
      float pZ = vector.z;
      float vCrossPx = vY * pZ - vZ * pY;
      float vCrossPy = vZ * pX - vX * pZ;
      float vCrossPz = vX * pY - vY * pX;
      float vDotP = pX * vX + pY * vY + pZ * vZ;
      float rX = (s2 - v2) * pX + 2.0F * s * vCrossPx + 2.0F * vX * vDotP;
      float rY = (s2 - v2) * pY + 2.0F * s * vCrossPy + 2.0F * vY * vDotP;
      float rZ = (s2 - v2) * pZ + 2.0F * s * vCrossPz + 2.0F * vZ * vDotP;
      result.set(rX, rY, rZ);
      return result;
   }

   public static Vector4f transform(Matrix4f matrix, Vector4f vector, Vector4f result) {
      float x = matrix.m00 * vector.x + matrix.m01 * vector.y + matrix.m02 * vector.z + matrix.m03 * vector.w;
      float y = matrix.m10 * vector.x + matrix.m11 * vector.y + matrix.m12 * vector.z + matrix.m13 * vector.w;
      float z = matrix.m20 * vector.x + matrix.m21 * vector.y + matrix.m22 * vector.z + matrix.m23 * vector.w;
      float w = matrix.m30 * vector.x + matrix.m31 * vector.y + matrix.m32 * vector.z + matrix.m33 * vector.w;
      result.x = x;
      result.y = y;
      result.z = z;
      result.w = w;
      return result;
   }

   public static Vector3f transformVector(Matrix4f matrix, Vector3f vector, Vector3f result) {
      float x = matrix.m00 * vector.x + matrix.m01 * vector.y + matrix.m02 * vector.z;
      float y = matrix.m10 * vector.x + matrix.m11 * vector.y + matrix.m12 * vector.z;
      float z = matrix.m20 * vector.x + matrix.m21 * vector.y + matrix.m22 * vector.z;
      result.x = x;
      result.y = y;
      result.z = z;
      return result;
   }

   public static float getRotationY(Matrix4f matrix) {
      float xaxisX = 1.0F;
      float xaxisY = 0.0F;
      float xaxisZ = 0.0F;
      float rxaxisX = matrix.m00 * 1.0F + matrix.m01 * 0.0F + matrix.m02 * 0.0F;
      float rxaxisZ = matrix.m20 * 1.0F + matrix.m21 * 0.0F + matrix.m22 * 0.0F;
      xaxisZ = 0.0F;
      float zaxisY = 0.0F;
      float zaxisZ = 1.0F;
      xaxisX = matrix.m00 * 0.0F + matrix.m01 * 0.0F + matrix.m02 * 1.0F;
      xaxisY = matrix.m20 * 0.0F + matrix.m21 * 0.0F + matrix.m22 * 1.0F;
      xaxisZ = (rxaxisX + xaxisY) / 2.0F;
      zaxisY = (rxaxisZ - xaxisX) / 2.0F;
      zaxisZ = PZMath.sqrt(xaxisZ * xaxisZ + zaxisY * zaxisY);
      float normC = xaxisZ / zaxisZ;
      float normS = zaxisY / zaxisZ;
      return (float)Math.atan2(-normS, normC);
   }

   public static float getRotationY(Quaternion rotation) {
      rotation.normalise();
      float qs = rotation.w;
      float vX = rotation.x;
      float vY = rotation.y;
      float vZ = rotation.z;
      float s2 = qs * qs;
      float v2 = vX * vX + vY * vY + vZ * vZ;
      float xaxisX = 1.0F;
      float xaxisY = 0.0F;
      float xaxisZ = 0.0F;
      float vCrossPx = vY * 0.0F - vZ * 0.0F;
      float vCrossPz = vX * 0.0F - vY * 1.0F;
      float vDotP = 1.0F * vX + 0.0F * vY + 0.0F * vZ;
      float rxaxisX = (s2 - v2) * 1.0F + 2.0F * qs * vCrossPx + 2.0F * vX * vDotP;
      float rxaxisZ = (s2 - v2) * 0.0F + 2.0F * qs * vCrossPz + 2.0F * vZ * vDotP;
      xaxisZ = 0.0F;
      vCrossPx = 0.0F;
      vCrossPz = 1.0F;
      vDotP = vY * 1.0F - vZ * 0.0F;
      float vCrossPzx = vX * 0.0F - vY * 0.0F;
      float vDotPx = 0.0F * vX + 0.0F * vY + 1.0F * vZ;
      xaxisX = (s2 - v2) * 0.0F + 2.0F * qs * vDotP + 2.0F * vX * vDotPx;
      xaxisY = (s2 - v2) * 1.0F + 2.0F * qs * vCrossPzx + 2.0F * vZ * vDotPx;
      xaxisZ = (rxaxisX + xaxisY) / 2.0F;
      vCrossPx = (rxaxisZ - xaxisX) / 2.0F;
      vCrossPz = PZMath.sqrt(xaxisZ * xaxisZ + vCrossPx * vCrossPx);
      vDotP = xaxisZ / vCrossPz;
      vCrossPzx = vCrossPx / vCrossPz;
      return (float)Math.atan2(-vCrossPzx, vDotP);
   }

   public static float getRotationZ(Quaternion rotation) {
      float s = rotation.w;
      float vX = rotation.x;
      float vY = rotation.y;
      float vZ = rotation.z;
      float s2 = s * s;
      float v2 = vX * vX + vY * vY + vZ * vZ;
      float pX = 1.0F;
      float vCrossPy = vZ * 1.0F;
      float vDotP = 1.0F * vX;
      float rX = (s2 - v2) * 1.0F + 2.0F * vX * vDotP;
      float rY = 2.0F * s * vCrossPy + 2.0F * vY * vDotP;
      return (float)Math.atan2(rY, rX);
   }

   public static Vector3f ToEulerAngles(Quaternion rot, Vector3f angles) {
      double sinrCosp = 2.0 * (rot.w * rot.x + rot.y * rot.z);
      double cosrCosp = 1.0 - 2.0 * (rot.x * rot.x + rot.y * rot.y);
      angles.x = (float)Math.atan2(sinrCosp, cosrCosp);
      double sinp = 2.0 * (rot.w * rot.y - rot.z * rot.x);
      if (Math.abs(sinp) >= 1.0) {
         angles.y = (float)Math.copySign((float) (Math.PI / 2), sinp);
      } else {
         angles.y = (float)Math.asin(sinp);
      }

      double sinyCosp = 2.0 * (rot.w * rot.z + rot.x * rot.y);
      double cosyCosp = 1.0 - 2.0 * (rot.y * rot.y + rot.z * rot.z);
      angles.z = (float)Math.atan2(sinyCosp, cosyCosp);
      return angles;
   }

   public static Quaternion ToQuaternion(double roll, double pitch, double yaw, Quaternion result) {
      double cy = Math.cos(yaw * 0.5);
      double sy = Math.sin(yaw * 0.5);
      double cp = Math.cos(pitch * 0.5);
      double sp = Math.sin(pitch * 0.5);
      double cr = Math.cos(roll * 0.5);
      double sr = Math.sin(roll * 0.5);
      result.w = (float)(cy * cp * cr + sy * sp * sr);
      result.x = (float)(cy * cp * sr - sy * sp * cr);
      result.y = (float)(sy * cp * sr + cy * sp * cr);
      result.z = (float)(sy * cp * cr - cy * sp * sr);
      return result;
   }

   public static Vector3f getZero3() {
      s_zero3.set(0.0F, 0.0F, 0.0F);
      return s_zero3;
   }

   public static Quaternion getIdentityQ() {
      s_identityQ.setIdentity();
      return s_identityQ;
   }

   public static Quaternion setFromAxisAngle(float axisX, float axisY, float axisZ, float angleRads, Quaternion result) {
      result.x = axisX;
      result.y = axisY;
      result.z = axisZ;
      float n = (float)Math.sqrt(result.x * result.x + result.y * result.y + result.z * result.z);
      float s = (float)(Math.sin(0.5 * angleRads) / n);
      result.x *= s;
      result.y *= s;
      result.z *= s;
      result.w = (float)Math.cos(0.5 * angleRads);
      return result;
   }

   public static class TransformResult_QPS {
      public final Matrix4f result;
      final Matrix4f rot;
      final Matrix4f scl;

      public TransformResult_QPS() {
         this.result = new Matrix4f();
         this.rot = new Matrix4f();
         this.scl = new Matrix4f();
      }

      public TransformResult_QPS(Matrix4f result) {
         this.result = result;
         this.rot = new Matrix4f();
         this.scl = new Matrix4f();
      }
   }
}
