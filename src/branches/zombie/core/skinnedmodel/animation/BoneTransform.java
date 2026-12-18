package zombie.core.skinnedmodel.animation;

import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.core.skinnedmodel.HelperFunctions;
import zombie.core.skinnedmodel.HelperFunctions.TransformResult_QPS;
import zombie.util.Pool;
import zombie.util.PooledObject;

public class BoneTransform extends PooledObject {
   private boolean matrixValid = true;
   private final Matrix4f matrix = new Matrix4f();
   private final TransformResult_QPS transformResult = new TransformResult_QPS(this.matrix);
   private boolean prsValid = true;
   private final Vector3f pos = new Vector3f();
   private final Quaternion rot = new Quaternion();
   private final Vector3f scale = new Vector3f();
   private static final Pool<BoneTransform> s_pool = new Pool(BoneTransform::new);

   protected BoneTransform() {
      this.setIdentity();
   }

   public void onReleased() {
      this.reset();
   }

   public void setIdentity() {
      this.matrixValid = true;
      this.matrix.setIdentity();
      this.prsValid = true;
      this.pos.set(0.0F, 0.0F, 0.0F);
      this.rot.setIdentity();
      this.scale.set(1.0F, 1.0F, 1.0F);
   }

   public void reset() {
      this.setIdentity();
   }

   public void set(BoneTransform rhs) {
      this.matrixValid = rhs.matrixValid;
      this.prsValid = rhs.prsValid;
      this.pos.set(rhs.pos);
      this.rot.set(rhs.rot);
      this.scale.set(rhs.scale);
      this.matrix.load(rhs.matrix);
   }

   public void set(Vector3f pos, Quaternion rot, Vector3f scale) {
      if (this.matrixValid || !this.prsValid || !this.pos.equals(pos) || !this.rot.equals(rot) || !this.scale.equals(scale)) {
         this.matrixValid = false;
         this.prsValid = true;
         this.pos.set(pos);
         this.rot.set(rot);
         this.scale.set(scale);
      }
   }

   public void set(Matrix4f matrix) {
      this.matrixValid = true;
      this.matrix.load(matrix);
      this.prsValid = false;
   }

   public void mul(Matrix4f a, Matrix4f b) {
      this.matrixValid = true;
      this.prsValid = false;
      Matrix4f.mul(a, b, this.matrix);
   }

   public void getMatrix(Matrix4f result) {
      result.load(this.getValidMatrix_Internal());
   }

   public void getPRS(Vector3f pos, Quaternion rot, Vector3f scale) {
      this.validatePRS();
      pos.set(this.pos);
      rot.set(this.rot);
      scale.set(this.scale);
   }

   public void setPosition(Vector3f position) {
      this.validatePRS();
      this.pos.set(position);
   }

   public void getPosition(Vector3f pos) {
      this.validatePRS();
      pos.set(this.pos);
   }

   public void getRotation(Quaternion rot) {
      this.validatePRS();
      rot.set(this.rot);
   }

   private Matrix4f getValidMatrix_Internal() {
      this.validateMatrix();
      return this.matrix;
   }

   private void validateMatrix() {
      if (!this.matrixValid) {
         this.validateInternal();
         this.matrixValid = true;
         HelperFunctions.CreateFromQuaternionPositionScale(this.pos, this.rot, this.scale, this.transformResult);
      }
   }

   protected void validatePRS() {
      if (!this.prsValid) {
         this.validateInternal();
         this.prsValid = true;
         HelperFunctions.getPosition(this.matrix, this.pos);
         HelperFunctions.getRotation(this.matrix, this.rot);
         this.scale.set(1.0F, 1.0F, 1.0F);
      }
   }

   protected void validateInternal() {
      if (!this.prsValid && !this.matrixValid) {
         throw new RuntimeException("Neither the matrix nor the PosRotScale values in this object are listed as valid.");
      }
   }

   public static void mul(BoneTransform a, Matrix4f b, Matrix4f result) {
      Matrix4f.mul(a.getValidMatrix_Internal(), b, result);
   }

   public static void mul(BoneTransform a, Matrix4f b, BoneTransform result) {
      result.mul(a.getValidMatrix_Internal(), b);
   }

   public static void mul(BoneTransform a, BoneTransform b, BoneTransform result) {
      result.mul(a.getValidMatrix_Internal(), b.getValidMatrix_Internal());
   }

   public static void mul(Matrix4f a, BoneTransform b, BoneTransform result) {
      result.mul(a, b.getValidMatrix_Internal());
   }

   public static BoneTransform alloc() {
      return (BoneTransform)s_pool.alloc();
   }

   /** pzopt: B527, stores without the compare: equal values only left the matrix invalid as it was. */
   private void pzoptBr527_set(Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt
      this.matrixValid = false;
      this.prsValid = true;
      this.pos.set(pos);
      this.rot.set(rot);
      this.scale.set(scale);
   }

   private static boolean pzoptBr527Bits(float a, float b) { // pzopt
      return Float.floatToIntBits(a) == Float.floatToIntBits(b);
   }

   private void pzoptBr527c_set(Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt: check, what the stock method left is what the new one stores
      float px = pos.x, py = pos.y, pz = pos.z, rx = rot.x, ry = rot.y, rz = rot.z, rw = rot.w, sx = scale.x, sy = scale.y, sz = scale.z;
      this.pzoptStock_set(pos, rot, scale);
      boolean same = !this.matrixValid && this.prsValid && pzoptBr527Bits(this.pos.x, px) && pzoptBr527Bits(this.pos.y, py) && pzoptBr527Bits(this.pos.z, pz)
         && pzoptBr527Bits(this.rot.x, rx) && pzoptBr527Bits(this.rot.y, ry) && pzoptBr527Bits(this.rot.z, rz) && pzoptBr527Bits(this.rot.w, rw)
         && pzoptBr527Bits(this.scale.x, sx) && pzoptBr527Bits(this.scale.y, sy) && pzoptBr527Bits(this.scale.z, sz);
      if (same) {
         pzopt.Br.check(527, true, true);
      } else {
         pzopt.Br.check(527, (Object)(this.matrixValid + " " + this.prsValid + " " + this.pos + this.rot + this.scale), (Object)("false true " + px + " " + py + " " + pz + " " + rx + " " + ry + " " + rz + " " + rw + " " + sx + " " + sy + " " + sz));
      }
   }

   private void pzoptStock_set(Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt
      throw new IllegalStateException();
   }

}
