package pzopt;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * loops=X1: the matrices of a vehicle (BaseVehicle.updateTransform). The game builds a rotation from three angles (six sines
 * and cosines) and multiplies it out for every part model of every loaded car, every frame, although a part's own placement
 * never changes and most cars are parked. Here a part keeps its placement matrix, made by the same calls, as long as its
 * numbers are bit for bit the same, and a part whose placement and car did not change keeps the result it has.
 * The results are exact except the sign of a zero in the bottom row (see check).
 * Game thread only.
 */
public final class VehicleXf {
   /** One model: its own placement and what its result was made from. */
   public static final class Part {
      private final Matrix4f local = new Matrix4f();
      private final int[] key = new int[8];
      private final int[] wheel = new int[5];
      private boolean has;
      private long serial; // of the vehicle matrix the result was made with (0: none)

      /** Something else wrote the result. */
      public void lose() {
         this.serial = 0L;
      }

      /** Brings the placement up to date; true when it is the one the result was made with. */
      boolean place(Vector3f offset, Vector3f rotate, int yz, float sx, float s) {
         int[] k = this.key;
         int ox = bits(offset.x), oy = bits(offset.y), oz = bits(offset.z), rx = bits(rotate.x), ry = bits(rotate.y), rz = bits(rotate.z);
         int kx = bits(sx), ks = bits(s);
         if (this.has && k[0] == ox && k[1] == oy && k[2] == oz && k[3] == rx && k[4] == ry && k[5] == rz && k[6] == kx && k[7] == ks) {
            return true; // yz follows from the model being a wheel or not, which never changes
         }
         k[0] = ox;
         k[1] = oy;
         k[2] = oz;
         k[3] = rx;
         k[4] = ry;
         k[5] = rz;
         k[6] = kx;
         k[7] = ks;
         build(this.local, offset, rotate, yz, sx, s);
         this.has = true;
         return false;
      }
   }

   private static final float RAD = (float) (Math.PI / 180.0);
   private final Part body = new Part();
   private final int[] chassisKey = new int[9];
   private long serial = 1L;
   private boolean known;

   /** The game's own code wrote the matrices (an alternating run): start over. */
   public void lose() {
      this.known = false;
   }

   private static int bits(float f) {
      return Float.floatToRawIntBits(f);
   }

   private static void build(Matrix4f m, Vector3f offset, Vector3f rotate, int yz, float sx, float s) {
      Quaternionf q = new Quaternionf();
      if (yz == 0) { // the body: the angles as they are
         q.rotationXYZ(rotate.x * RAD, rotate.y * RAD, rotate.z * RAD);
      } else {
         q.rotationXYZ(rotate.x * RAD, rotate.y * RAD * yz, rotate.z * RAD * yz);
      }
      m.translationRotateScale(offset.x * -1.0F, offset.y, offset.z, q.x, q.y, q.z, q.w, sx, s, s);
   }

   /** The body's matrix and the matrix its parts hang on. */
   public void chassis(Quaternionf rot, Matrix4f rotM, Vector3f offset, Vector3f rotate, float scale, float sx, float s, Matrix4f render, Matrix4f vehicle) {
      int[] k = this.chassisKey;
      int a = bits(rot.x), b = bits(rot.y), c = bits(rot.z), d = bits(rot.w), e = bits(offset.x), f = bits(offset.y), g = bits(offset.z), h = bits(scale);
      boolean same = this.known && k[0] == a && k[1] == b && k[2] == c && k[3] == d && k[4] == e && k[5] == f && k[6] == g && k[7] == h;
      if (!same) {
         k[0] = a;
         k[1] = b;
         k[2] = c;
         k[3] = d;
         k[4] = e;
         k[5] = f;
         k[6] = g;
         k[7] = h;
         this.known = true;
         this.serial++;
         vehicle.translationRotateScale(offset.x * -1.0F, offset.y, offset.z, 0.0F, 0.0F, 0.0F, 1.0F, scale);
         rotM.mul(vehicle, vehicle);
      } else if (LoopCheck.ON) {
         Matrix4f v = new Matrix4f().translationRotateScale(offset.x * -1.0F, offset.y, offset.z, 0.0F, 0.0F, 0.0F, 1.0F, scale);
         rotM.mul(v, v);
         check("chassis", v, vehicle);
      }
      if (this.body.place(offset, rotate, 0, sx, s) && this.body.serial == this.serial) {
         if (LoopCheck.ON) {
            Matrix4f m = new Matrix4f();
            build(m, offset, rotate, 0, sx, s);
            rotM.mul(m, m);
            check("body", m, render);
         }
         return;
      }
      this.body.serial = this.serial;
      rotM.mul(this.body.local, render);
   }

   /** A part that does not move on the car. */
   public void fixed(Part p, Vector3f offset, Vector3f rotate, int yz, float sx, float s, Matrix4f vehicle, Matrix4f render) {
      if (p.place(offset, rotate, yz, sx, s) && p.serial == this.serial) {
         if (LoopCheck.ON) {
            Matrix4f m = new Matrix4f();
            build(m, offset, rotate, yz, sx, s);
            vehicle.mul(m, m);
            check("fixed", m, render);
         }
         return;
      }
      p.serial = this.serial;
      vehicle.mul(p.local, render);
   }

   /** A wheel: moved to (x, y, z), turned by its steering and its rotation. */
   public void wheel(Part p, Vector3f offset, Vector3f rotate, int yz, float sx, float s, float x, float y, float z, float steering, float rotation, Matrix4f vehicle, Matrix4f render) {
      int[] w = p.wheel;
      int a = bits(x), b = bits(y), c = bits(z), d = bits(steering), e = bits(rotation);
      boolean same = p.place(offset, rotate, yz, sx, s) && p.serial == this.serial && w[0] == a && w[1] == b && w[2] == c && w[3] == d && w[4] == e;
      if (same) {
         if (LoopCheck.ON) {
            Matrix4f l = new Matrix4f();
            build(l, offset, rotate, yz, sx, s);
            Matrix4f m = new Matrix4f().translation(x, y, z);
            m.rotateY(steering * -1.0F);
            m.rotateX(rotation);
            m.mul(l);
            vehicle.mul(m, m);
            check("wheel", m, render);
         }
         return;
      }
      w[0] = a;
      w[1] = b;
      w[2] = c;
      w[3] = d;
      w[4] = e;
      p.serial = this.serial;
      render.translation(x, y, z);
      render.rotateY(steering * -1.0F);
      render.rotateX(rotation);
      render.mul(p.local);
      vehicle.mul(render, render);
   }

   private static void check(String kind, Matrix4f now, Matrix4f kept) {
      boolean values = true; // the sign of a zero in the bottom row (m03, m13, m23) is what the pooled chassis matrix last held, in the game's own code too
      for (int c = 0; c < 4; c++) {
         for (int r = 0; r < 4; r++) {
            float x = now.get(c, r), y = kept.get(c, r);
            values &= Float.floatToRawIntBits(x) == Float.floatToRawIntBits(y) || r == 3 && x == 0.0F && y == 0.0F;
         }
      }
      LoopCheck.count(LoopAb.I_X1, values && now.properties() == kept.properties(), () -> {
         StringBuilder b = new StringBuilder(kind).append(" properties ").append(now.properties()).append(" kept ").append(kept.properties());
         for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
               float x = now.get(c, r), y = kept.get(c, r);
               if (Float.floatToRawIntBits(x) != Float.floatToRawIntBits(y)) b.append(" m").append(c).append(r).append(' ').append(x).append(" kept ").append(y);
            }
         }
         return b.toString();
      });
   }
}
