package zombie.iso;

import zombie.UsedFromLua;
import zombie.core.math.PZMath;

@UsedFromLua
public final class Vector2 implements Cloneable {
   public float x;
   public float y;

   public Vector2() {
      this.x = 0.0F;
      this.y = 0.0F;
   }

   public Vector2(Vector2 other) {
      this.x = other.x;
      this.y = other.y;
   }

   public Vector2(float x, float y) {
      this.x = x;
      this.y = y;
   }

   public static Vector2 fromLengthDirection(float length, float direction) {
      Vector2 v = new Vector2();
      v.setLengthAndDirection(direction, length);
      return v;
   }

   public static float dot(float x, float y, float tx, float ty) {
      return x * tx + y * ty;
   }

   public static Vector2 addScaled(Vector2 a, Vector2 b, float scale, Vector2 result) {
      result.set(a.x + b.x * scale, a.y + b.y * scale);
      return result;
   }

   public void rotate(float radians) {
      double rx = this.x * Math.cos(radians) - this.y * Math.sin(radians);
      double ry = this.x * Math.sin(radians) + this.y * Math.cos(radians);
      this.x = (float)rx;
      this.y = (float)ry;
   }

   public Vector2 add(Vector2 other) {
      this.x = this.x + other.x;
      this.y = this.y + other.y;
      return this;
   }

   public Vector2 aimAt(Vector2 other) {
      this.setLengthAndDirection(this.angleTo(other), this.getLength());
      return this;
   }

   public float angleTo(Vector2 other) {
      return (float)Math.atan2(other.y - this.y, other.x - this.x);
   }

   public float angleBetween(Vector2 other) {
      float dot = this.dot(other) / (this.getLength() * other.getLength());
      if (dot < -1.0F) {
         dot = -1.0F;
      }

      if (dot > 1.0F) {
         dot = 1.0F;
      }

      return (float)Math.acos(dot);
   }

   public Vector2 clone() {
      return new Vector2(this);
   }

   public float distanceTo(Vector2 other) {
      return (float)Math.sqrt(Math.pow(other.x - this.x, 2.0) + Math.pow(other.y - this.y, 2.0));
   }

   public float dot(Vector2 other) {
      return this.x * other.x + this.y * other.y;
   }

   public float dot(float otherX, float otherY) {
      return this.x * otherX + this.y * otherY;
   }

   @Override
   public boolean equals(Object other) {
      return !(other instanceof Vector2 v) ? false : v.x == this.x && v.y == this.y;
   }

   public float getDirection() {
      return getDirection(this.x, this.y);
   }

   public static float getDirection(float x, float y) {
      float angle = (float)Math.atan2(y, x);
      return PZMath.wrap(angle, (float) -Math.PI, (float) Math.PI);
   }

   @Deprecated
   public float getDirectionNeg() {
      return (float)Math.atan2(this.x, this.y);
   }

   public Vector2 setDirection(float directionRadians) {
      this.setLengthAndDirection(directionRadians, this.getLength());
      return this;
   }

   public float getLength() {
      return (float)Math.sqrt(this.x * this.x + this.y * this.y);
   }

   public float getLengthSquared() {
      return this.x * this.x + this.y * this.y;
   }

   public Vector2 setLength(float length) {
      this.normalize();
      this.x *= length;
      this.y *= length;
      return this;
   }

   public float setMaxLength(float maxLength) {
      float length = this.getLength();
      if (length > maxLength) {
         this.setLength(maxLength);
         return maxLength;
      } else {
         return length;
      }
   }

   public float normalize() {
      float lengthSq = this.getLengthSquared();
      if (PZMath.equal(lengthSq, 1.0F, 1.0E-5F)) {
         return 1.0F;
      } else if (lengthSq == 0.0F) {
         this.x = 0.0F;
         this.y = 0.0F;
         return 0.0F;
      } else {
         float length = (float)Math.sqrt(lengthSq);
         this.x /= length;
         this.y /= length;
         return length;
      }
   }

   public Vector2 set(Vector2 other) {
      this.x = other.x;
      this.y = other.y;
      return this;
   }

   public Vector2 set(float x, float y) {
      this.x = x;
      this.y = y;
      return this;
   }

   public Vector2 setLengthAndDirection(float direction, float length) {
      this.x = (float)(Math.cos(direction) * length);
      this.y = (float)(Math.sin(direction) * length);
      return this;
   }

   public Vector2 mul(float m) {
      return this.set(this.x * m, this.y * m);
   }

   @Override
   public String toString() {
      return String.format("Vector2 (X: %f, Y: %f) (L: %f, D:%f)", this.x, this.y, this.getLength(), this.getDirection());
   }

   public float getX() {
      return this.x;
   }

   public void setX(float x) {
      this.x = x;
   }

   public float getY() {
      return this.y;
   }

   public void setY(float y) {
      this.y = y;
   }

   public int floorX() {
      return PZMath.fastfloor(this.getX());
   }

   public int floorY() {
      return PZMath.fastfloor(this.getY());
   }

   public void tangent() {
      double nx = this.x * Math.cos(Math.toRadians(90.0)) - this.y * Math.sin(Math.toRadians(90.0));
      double ny = this.x * Math.sin(Math.toRadians(90.0)) + this.y * Math.cos(Math.toRadians(90.0));
      this.x = (float)nx;
      this.y = (float)ny;
   }

   public void scale(float scale) {
      scale(this, scale);
   }

   public static Vector2 scale(Vector2 val, float scale) {
      val.x *= scale;
      val.y *= scale;
      return val;
   }

   public static Vector2 moveTowards(Vector2 currentVector, Vector2 targetVector, float maxDistanceDelta) {
      float toVectorX = targetVector.x - currentVector.x;
      float toVectorY = targetVector.y - currentVector.y;
      float sqDistance = toVectorX * toVectorX + toVectorY * toVectorY;
      if (sqDistance != 0.0F && (!(maxDistanceDelta >= 0.0F) || !(sqDistance <= maxDistanceDelta * maxDistanceDelta))) {
         float distance = (float)Math.sqrt(sqDistance);
         return new Vector2(currentVector.x + toVectorX / distance * maxDistanceDelta, currentVector.y + toVectorY / distance * maxDistanceDelta);
      } else {
         return targetVector;
      }
   }

   /** pzopt: B569 (conditions pass), the distance from 1 by Math.abs (no test) instead of the sign's two. */
   private float pzoptBr569_normalize() { // pzopt
      float x = this.x, y = this.y, sq = x * x + y * y;
      if (Math.abs(1.0F - sq) < 1.0E-5F) {
         return 1.0F;
      }
      if (sq == 0.0F) {
         this.x = 0.0F;
         this.y = 0.0F;
         return 0.0F;
      }
      float length = (float)Math.sqrt(sq);
      this.x = x / length;
      this.y = y / length;
      return length;
   }

   /**
    * pzopt: B569, check mode. Both forms on private copies of one input: the game (with entityUpdateParallel) normalizes static scratch vectors on several
    * threads at once (IsoGameCharacter.getDotWithForwardDirection), so this vector can change between two computations on it; that is counted apart.
    */
   private float pzoptBr569c_normalize() { // pzopt
      float x = this.x, y = this.y;
      Vector2 a = new Vector2(x, y), b = new Vector2(x, y);
      float stock = a.pzoptStock_normalize(), ours = b.pzoptBr569_normalize();
      pzopt.Br.check(569, true, Float.compare(stock, ours) == 0 && Float.compare(a.x, b.x) == 0 && Float.compare(a.y, b.y) == 0);
      if (Float.compare(x, this.x) != 0 || Float.compare(y, this.y) != 0) {
         pzopt.Br.moved();
      }
      this.x = a.x;
      this.y = a.y;
      return stock;
   }

   private float pzoptStock_normalize() { // pzopt
      throw new IllegalStateException();
   }

}
