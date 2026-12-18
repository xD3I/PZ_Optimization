package pzopt;

import java.io.File;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Locale;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.RagdollBuilder;
import zombie.core.physics.Bullet;
import zombie.core.physics.RagdollController;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.model.SkinningBone;

/**
 * {@code devRagdollTrace=N}: the first N ragdolls of a session written to {@code pzopt-ragdoll-trace.out}, for the offline rig
 * (tools/ragdollrig): the library's set-up data, each ragdoll's start pose and its eleven bodies before every physics step.
 */
final class RagdollTrace {
   private RagdollTrace() {
   }

   private static final int LIMIT = Config.DEV_RAGDOLL_TRACE;
   private static final int MAX_STEPS = 600;
   private static final IdentityHashMap<RagdollController, int[]> STEPS = new IdentityHashMap<>();
   private static PrintWriter out;
   private static int count;
   private static boolean failed;

   static boolean on() {
      return LIMIT > 0 && !failed;
   }

   /** A controller about to enter the Bullet world: its character's place, facing and pose (game thread). */
   static void created(AnimationPlayer player, RagdollController rc) {
      if (!on() || count >= LIMIT || player.getIsoGameCharacter() == null) {
         return;
      }
      try {
         if (out == null) {
            out = new PrintWriter(new File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-ragdoll-trace.out"));
            out.println("hierarchy " + join((int[])statik("boneHierarchy")));
            out.println("tpose " + join((float[])statik("boneTransformData")));
            out.println("mass " + RagdollBuilder.instance.getMass());
         }
         IsoGameCharacter c = player.getIsoGameCharacter();
         int serial = ++count;
         STEPS.put(rc, new int[] {serial, 0});
         Vector3f p = new Vector3f();
         Quaternion q = new Quaternion();
         StringBuilder sb = new StringBuilder();
         var bones = player.getSkeletonBoneHierarchy();
         for (SkeletonBone sk : SkeletonBone.all()) {
            SkinningBone b = bones.getBone(sk);
            p.set(0F, 0F, 0F);
            q.setIdentity();
            if (b != null) {
               player.getBoneTransformAt(b.index).getPosition(p);
               player.getBoneTransformAt(b.index).getRotation(q);
            }
            for (float f : new float[] {-p.x * 1.5F, -p.y * 1.5F, -p.z * 1.5F, q.x, q.y, q.z, q.w}) {
               sb.append(' ').append(f);
            }
         }
         out.printf(Locale.ROOT, "add %d %f %f %f %f dead=%b%n", serial, c.getX(), c.getY(), c.getZ(), c.getAnimAngleRadians(), c.isDead());
         out.println("pose " + serial + sb);
         out.flush();
      } catch (Exception e) {
         failed = true;
         Log.warn("ragdoll trace: " + e);
      }
   }

   /** The bodies of a traced ragdoll before a physics step. */
   static void step(RagdollController rc, float[] bodies, float dt) {
      int[] s = STEPS.get(rc);
      if (s == null || s[1] >= MAX_STEPS) {
         return;
      }
      out.println("body " + s[0] + " " + s[1]++ + " " + dt + " " + Bullet.getRagdollSimulationState(rc.getID()) + " " + join(bodies));
   }

   static void released(RagdollController rc) {
      int[] s = STEPS.remove(rc);
      if (s != null) {
         out.println("end " + s[0]);
         out.flush();
      }
   }

   private static Object statik(String name) throws ReflectiveOperationException {
      Field f = RagdollBuilder.class.getDeclaredField(name);
      f.setAccessible(true);
      return f.get(null);
   }

   private static String join(float[] a) {
      StringBuilder sb = new StringBuilder(a.length * 10);
      for (float f : a) {
         sb.append(f).append(' ');
      }
      return sb.toString().trim();
   }

   private static String join(int[] a) {
      StringBuilder sb = new StringBuilder();
      for (int f : a) {
         sb.append(f).append(' ');
      }
      return sb.toString().trim();
   }
}
