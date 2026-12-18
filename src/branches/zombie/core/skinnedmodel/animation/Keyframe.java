package zombie.core.skinnedmodel.animation;

import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.core.math.PZMath;

public final class Keyframe {
   public Quaternion rotation;
   public Vector3f position;
   public Vector3f scale = new Vector3f(1.0F, 1.0F, 1.0F);
   public int bone;
   public String boneName;
   public float time = -1.0F;

   public Keyframe() {
   }

   public Keyframe(Vector3f pos, Quaternion rotation, Vector3f scale) {
      this.position = new Vector3f(pos);
      this.rotation = new Quaternion(rotation);
      this.scale = new Vector3f(scale);
   }

   public void set(Keyframe keyframe) {
      this.setPosition(keyframe.position);
      this.setRotation(keyframe.rotation);
      this.setScale(keyframe.scale);
      this.time = keyframe.time;
      this.bone = keyframe.bone;
      this.boneName = keyframe.boneName;
   }

   public void set(Vector3f pos, Quaternion rot, Vector3f scale) {
      this.setPosition(pos);
      this.setRotation(rot);
      this.setScale(scale);
   }

   public void get(Vector3f pos, Quaternion rot, Vector3f scale) {
      setIfNotNull(pos, this.position, 0.0F, 0.0F, 0.0F);
      setIfNotNull(rot, this.rotation);
      setIfNotNull(scale, this.scale, 1.0F, 1.0F, 1.0F);
   }

   public void setScale(Vector3f scale) {
      if (scale == null) {
         this.scale = null;
      } else {
         if (this.scale == null) {
            this.scale = new Vector3f();
         }

         this.scale.set(scale);
      }
   }

   public void setRotation(Quaternion rot) {
      if (rot == null) {
         this.rotation = null;
      } else {
         if (this.rotation == null) {
            this.rotation = new Quaternion();
         }

         this.rotation.set(rot);
      }
   }

   public void setPosition(Vector3f pos) {
      if (pos == null) {
         this.position = null;
      } else {
         if (this.position == null) {
            this.position = new Vector3f();
         }

         this.position.set(pos);
      }
   }

   public void clear() {
      this.time = -1.0F;
      this.position = null;
      this.rotation = null;
   }

   public void setIdentity() {
      setIdentity(this.position, this.rotation, this.scale);
   }

   public static void setIdentity(Vector3f pos, Quaternion rot, Vector3f scale) {
      setIfNotNull(pos, 0.0F, 0.0F, 0.0F);
      setIdentityIfNotNull(rot);
      setIfNotNull(scale, 1.0F, 1.0F, 1.0F);
   }

   public static Keyframe lerp(Keyframe a, Keyframe b, float time, Keyframe result) {
      lerp(a, b, time, result.position, result.rotation, result.scale);
      result.bone = b.bone;
      result.boneName = b.boneName;
      result.time = time;
      return result;
   }

   public static void setIfNotNull(Vector3f to, Vector3f val, float defaultX, float defaultY, float defaultZ) {
      if (to != null) {
         if (val != null) {
            to.set(val);
         } else {
            to.set(defaultX, defaultY, defaultZ);
         }
      }
   }

   public static void setIfNotNull(Vector3f to, float x, float y, float z) {
      if (to != null) {
         to.set(x, y, z);
      }
   }

   public static void setIfNotNull(Quaternion to, Quaternion val) {
      if (to != null) {
         if (val != null) {
            to.set(val);
         } else {
            to.setIdentity();
         }
      }
   }

   public static void setIdentityIfNotNull(Quaternion to) {
      if (to != null) {
         to.setIdentity();
      }
   }

   public static void lerp(Keyframe a, Keyframe b, float time, Vector3f pos, Quaternion rot, Vector3f scale) {
      if (b.time == a.time) {
         b.get(pos, rot, scale);
      } else {
         float del = (time - a.time) / (b.time - a.time);
         if (pos != null) {
            PZMath.lerp(pos, a.position, b.position, del);
         }

         if (rot != null) {
            PZMath.slerp(rot, a.rotation, b.rotation, del);
         }

         if (scale != null) {
            PZMath.lerp(scale, a.scale, b.scale, del);
         }
      }
   }

   /** pzopt: B584 (conditions pass), all three asked for (every caller): no test for each. */
   private static void pzoptBr584_lerp(Keyframe a, Keyframe b, float time, Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt
      float ta = a.time, tb = b.time;
      if (ta == tb || pos == null || rot == null || scale == null) {
         pzoptStock_lerp(a, b, time, pos, rot, scale);
         return;
      }
      float del = (time - ta) / (tb - ta);
      PZMath.lerp(pos, a.position, b.position, del);
      PZMath.slerp(rot, a.rotation, b.rotation, del);
      PZMath.lerp(scale, a.scale, b.scale, del);
   }

   private static void pzoptBr584c_lerp(Keyframe a, Keyframe b, float time, Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt: check, ours into vectors of its own first
      if (pos == null || rot == null || scale == null) {
         pzoptStock_lerp(a, b, time, pos, rot, scale);
         return;
      }
      Vector3f p = new Vector3f(), s = new Vector3f();
      Quaternion r = new Quaternion();
      pzoptBr584_lerp(a, b, time, p, r, s);
      pzoptStock_lerp(a, b, time, pos, rot, scale);
      pzopt.Br.check(584, true, Float.compare(p.x, pos.x) == 0 && Float.compare(p.y, pos.y) == 0 && Float.compare(p.z, pos.z) == 0 && Float.compare(r.x, rot.x) == 0
         && Float.compare(r.y, rot.y) == 0 && Float.compare(r.z, rot.z) == 0 && Float.compare(r.w, rot.w) == 0 && Float.compare(s.x, scale.x) == 0 && Float.compare(s.y, scale.y) == 0
         && Float.compare(s.z, scale.z) == 0);
   }

   private static void pzoptStock_lerp(Keyframe a, Keyframe b, float time, Vector3f pos, Quaternion rot, Vector3f scale) { // pzopt
      throw new IllegalStateException();
   }

}
