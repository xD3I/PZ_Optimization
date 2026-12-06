package pzopt;

import java.util.concurrent.atomic.AtomicLong;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;

/**
 * mc-ferrite (FerriteCore's deduplication, 2026-12-05, key {@code ferriteKeyframeShare}): the keyframes of the animation
 * clips are 355 MB of the 1.77 GB live heap at the end of the Louisville route (3.1 M Keyframe, each with its own
 * position, rotation and scale objects), and most of those vectors repeat (a bone that does not move keeps one position
 * for the whole clip; scale is 1,1,1 nearly everywhere). One instance per bit-identical value is handed out instead,
 * within one cache file (one table per {@link AnimClipCache#read} call, dropped when the file is read: nothing is retained
 * and no lock is shared between the file-pool threads).
 *
 * Safe because clip keyframes are read-only after load: the game samples them through {@code Keyframe.get} /
 * {@code Keyframe.lerp} into scratch objects; the writers of keyframe vectors are the importer (before the clip exists, not
 * on this path), the per-character ragdoll clip and the static scratch keys (neither comes from the cache); stock
 * {@code CopyFrames} already shares a scale vector between keyframes. Equality is by raw float bits, so -0.0 and 0.0 or
 * two NaN payloads stay distinct: every keyframe reads exactly the floats it read before.
 */
public final class KeyframeShare {
   public static final boolean ON = Config.FERRITE_KEYFRAME_SHARE;
   private static final AtomicLong VECTORS = new AtomicLong();
   private static final AtomicLong VECTORS_NEW = new AtomicLong();
   private static final AtomicLong QUATS = new AtomicLong();
   private static final AtomicLong QUATS_NEW = new AtomicLong();
   private static final AtomicLong SHARE_NS = new AtomicLong();
   private static final AtomicLong SHARE_THREAD = new AtomicLong();

   private Object[] table = new Object[1024];
   private int count;
   private long vectors;
   private long vectorsNew;
   private long quats;
   private long quatsNew;

   /** A vector with exactly these components, shared with every earlier request of the same bits through this table. */
   public Vector3f vec(float x, float y, float z) {
      vectors++;
      int bx = Float.floatToRawIntBits(x);
      int by = Float.floatToRawIntBits(y);
      int bz = Float.floatToRawIntBits(z);
      int h = mix((bx * 31 + by) * 31 + bz);
      Object[] t = table;
      int mask = t.length - 1;
      for (int i = h & mask; ; i = (i + 1) & mask) {
         Object o = t[i];
         if (o == null) {
            Vector3f v = new Vector3f(x, y, z);
            vectorsNew++;
            insert(i, v);
            return v;
         }
         if (o instanceof Vector3f v
            && Float.floatToRawIntBits(v.x) == bx
            && Float.floatToRawIntBits(v.y) == by
            && Float.floatToRawIntBits(v.z) == bz) {
            return v;
         }
      }
   }

   /** A quaternion with exactly these components, shared through this table. */
   public Quaternion quat(float x, float y, float z, float w) {
      quats++;
      int bx = Float.floatToRawIntBits(x);
      int by = Float.floatToRawIntBits(y);
      int bz = Float.floatToRawIntBits(z);
      int bw = Float.floatToRawIntBits(w);
      int h = mix(((bx * 31 + by) * 31 + bz) * 31 + bw + 0x5bd1e995);
      Object[] t = table;
      int mask = t.length - 1;
      for (int i = h & mask; ; i = (i + 1) & mask) {
         Object o = t[i];
         if (o == null) {
            Quaternion q = new Quaternion(x, y, z, w);
            quatsNew++;
            insert(i, q);
            return q;
         }
         if (o instanceof Quaternion q
            && Float.floatToRawIntBits(q.x) == bx
            && Float.floatToRawIntBits(q.y) == by
            && Float.floatToRawIntBits(q.z) == bz
            && Float.floatToRawIntBits(q.w) == bw) {
            return q;
         }
      }
   }

   /**
    * The clips of one imported file (the stock importer's path, a cache miss: the first boot of a build): their keyframe
    * vectors replaced by shared ones of the same bits, on the asset thread before the clips are announced to anyone.
    */
   public static void shareClips(java.util.Map<String, zombie.core.skinnedmodel.animation.AnimationClip> clips) {
      if (clips == null) {
         return;
      }
      long t0 = System.nanoTime();
      KeyframeShare share = new KeyframeShare();
      for (zombie.core.skinnedmodel.animation.AnimationClip clip : clips.values()) {
         if (clip == null || clip.isRagdoll) {
            continue;
         }
         zombie.core.skinnedmodel.animation.Keyframe[] frames = clip.getKeyframes();
         if (frames == null) {
            continue;
         }
         for (zombie.core.skinnedmodel.animation.Keyframe kf : frames) {
            if (kf == null) {
               continue;
            }
            Vector3f p = kf.position;
            if (p != null) {
               kf.position = share.vec(p.x, p.y, p.z);
            }
            Quaternion q = kf.rotation;
            if (q != null) {
               kf.rotation = share.quat(q.x, q.y, q.z, q.w);
            }
            Vector3f s = kf.scale;
            if (s != null) {
               kf.scale = share.vec(s.x, s.y, s.z);
            }
         }
      }
      share.done();
      SHARE_NS.addAndGet(System.nanoTime() - t0);
      SHARE_THREAD.set(Thread.currentThread().getId());
   }

   /** Adds this file's counts to the process totals (call once, after the file is read). */
   public void done() {
      VECTORS.addAndGet(vectors);
      VECTORS_NEW.addAndGet(vectorsNew);
      QUATS.addAndGet(quats);
      QUATS_NEW.addAndGet(quatsNew);
   }

   /** "vectors=N created=M quats=N created=M" since boot, for the census. */
   public static String summary() {
      return "vectors=" + VECTORS.get() + " created=" + VECTORS_NEW.get() + " quats=" + QUATS.get() + " created=" + QUATS_NEW.get()
         + " importShareMs=" + SHARE_NS.get() / 1000000 + " importThread=" + threadName(SHARE_THREAD.get());
   }

   private static String threadName(long id) {
      if (id == 0) {
         return "-";
      }
      for (Thread t : Thread.getAllStackTraces().keySet()) {
         if (t.getId() == id) {
            return t.getName().replace(' ', '_');
         }
      }
      return "id" + id;
   }

   private void insert(int slot, Object o) {
      table[slot] = o;
      if (++count * 2 > table.length) {
         Object[] old = table;
         Object[] t = new Object[old.length * 2];
         int mask = t.length - 1;
         for (Object e : old) {
            if (e != null) {
               int i = hashOf(e) & mask;
               while (t[i] != null) {
                  i = (i + 1) & mask;
               }
               t[i] = e;
            }
         }
         table = t;
      }
   }

   private static int hashOf(Object o) {
      if (o instanceof Vector3f v) {
         int bx = Float.floatToRawIntBits(v.x);
         int by = Float.floatToRawIntBits(v.y);
         int bz = Float.floatToRawIntBits(v.z);
         return mix((bx * 31 + by) * 31 + bz);
      }
      Quaternion q = (Quaternion)o;
      int bx = Float.floatToRawIntBits(q.x);
      int by = Float.floatToRawIntBits(q.y);
      int bz = Float.floatToRawIntBits(q.z);
      int bw = Float.floatToRawIntBits(q.w);
      return mix(((bx * 31 + by) * 31 + bz) * 31 + bw + 0x5bd1e995);
   }

   private static int mix(int h) {
      h *= 0x9E3779B9;
      return h ^ (h >>> 16);
   }
}
