package pzopt;

import java.util.ArrayList;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.physics.Bullet;
import zombie.core.physics.RagdollController;
import zombie.core.physics.WorldSimulation;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.AnimatorsBoneTransform;
import zombie.core.skinnedmodel.animation.BoneTransform;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningBoneHierarchy;

/**
 * {@code ragdollDrag}: the corpse a player drags is a ragdoll of ours, held where the hands are ({@link RagdollGrip}) with the fitted joints and
 * muscle tone ({@link RagdollMuscles}), and trails behind. The game knows nothing of it: the corpse's states, its drag clip, its place and the
 * grapple go on as they are, the clip says where the held points are, and only the bones that are drawn are replaced, between the clip's and the
 * model's matrices. So every way out of the drag (laying down, letting go, throwing, quitting) is the game's own, and the body fades back to
 * the clip. Game thread only.
 */
public final class RagdollDrag {
   private static final int N = SkeletonBone.all().length;
   private static final float IN = 0.15F, OUT = 0.3F;   // s, the clip giving way to the body and back
   private static final float LOST = 0.35F;             // m the held points may be off before the hands let go ...
   private static final float LOST_FOR = 0.2F;          // ... and for how long, s of simulation
   private static final float FLUNG = 14F;              // m/s no part of a dragged body reaches by itself
   private static final float AGAIN = 1.5F;             // s of the clip before it is tried again
   private static final float TONE = 1.1F;              // s after a hit whose muscle tone a dragged body keeps
   private static final float SHIFT = 0.12F;            // m, most the drawn body is moved to meet the hands
   private static final int[] TORSO = {7, 9, 1}, FEET = {4, 6};
   private static final String[] TORSO_BONES = {"Bip01_L_UpperArm", "Bip01_R_UpperArm", "Bip01_Spine"}, FEET_BONES = {"Bip01_L_Foot", "Bip01_R_Foot"};
   private static final float[] TORSO_HOLD = {1F, 1F, 0.35F}, FEET_HOLD = {1F, 1F};
   // all parts: damping, never asleep, the friction of cloth over the ground
   private static final float[] DYNAMICS = {RagdollMuscles.PARTS, 0.05F, 0.85F, 1.0E6F, 0F, 0F, 0.9F, 0.1F};

   private RagdollDrag() {
   }

   /** One dragged corpse; AnimationPlayer.pzoptDrag while it lasts. */
   private static final class Held {
      final AnimationPlayer player;
      final IsoZombie body;
      final int id;
      int[] bone, parent, at;       // skeleton bone -> the model's bone, its parent, the held points
      boolean[] below;
      int hip;
      RagdollGrip grip;
      RagdollMuscles muscles;
      final RagdollMuscles.State state = new RagdollMuscles.State();
      final float[] clip = new float[N * 7], clipWorld = new float[N * 7], sim = new float[N * 7], simWorld = new float[N * 7], out = new float[N * 7];
      final float[] parts = new float[RagdollMuscles.PARTS * 7];
      final BoneTransform[] kept = new BoneTransform[N];
      float[] points, hold;
      final RagdollPose.Calm calm = new RagdollPose.Calm(N);
      boolean live, changed;        // a ragdoll is in the world; the player's bones are ours right now
      int steps;
      float weight, idle, lost, wait;

      Held(AnimationPlayer player, IsoZombie body) {
         this.player = player;
         this.body = body;
         this.id = body.getID();
      }
   }

   private static final ArrayList<Held> HELD = new ArrayList<>();
   private static final float[] SPIN = new float[RagdollMuscles.PARTS * 3];
   private static final float[] SKELETON = new float[N * 7];
   private static final Vector3f POS = new Vector3f(), SCALE = new Vector3f();
   private static final Quaternion ROT = new Quaternion();
   private static long drags, steps, frames, lost, flung, ns, errors;
   private static double errorSum, offsetSum;
   private static float errorMost, speedMost;
   private static boolean failed;

   private static boolean on() {
      return Config.RAGDOLL_DRAG && Overrides.enabled() && !failed;
   }

   /** Ragdolls of ours in the physics world, for the game's own limit of them. */
   public static int active() {
      int n = 0;
      for (int i = 0; i < HELD.size(); i++) {
         n += HELD.get(i).live ? 1 : 0;
      }
      return n;
   }

   /** Is this the animation of a corpse in somebody's hands (the setting being on)? Cheap for everybody else. */
   public static boolean wants(AnimationPlayer player) {
      return player.pzoptDrag != null || on() && player.getIsoGameCharacter() instanceof IsoZombie z && z.isReanimatedForGrappleOnly() && dragged(z);
   }

   private static boolean dragged(IsoZombie z) {
      return z.isBeingGrappled() && RagdollGrip.dragState(z.getCurrentActionContextStateName());
   }

   /**
    * AnimationPlayer, the clip's bones are ready and the model's matrices are not: puts the body's bones in.
    *
    * @return true when {@link #restore} has to put the clip's back
    */
   public static boolean pose(AnimationPlayer player, float dt) {
      Held h = (Held)player.pzoptDrag;
      if (h == null && !on() || AnimParallel.offGameThread() || !wants(player)) {
         return false;
      }
      long t0 = System.nanoTime();
      try {
         return frame(h, player, dt);
      } catch (RuntimeException e) {
         failed = true; // never a frame without a corpse for this
         Log.warn("ragdollDrag: switched off: " + e);
         if (player.pzoptDrag != null) {
            end((Held)player.pzoptDrag);
         }
         return false;
      } finally {
         ns += System.nanoTime() - t0;
      }
   }

   private static boolean frame(Held h, AnimationPlayer player, float dt) {
      IsoZombie z = (IsoZombie)player.getIsoGameCharacter();
      if (h != null && h.body != z) { // a pooled player in other hands
         end(h);
         return false;
      }
      boolean hold = on() && dragged(z);
      if (h == null) {
         if (!hold) {
            return false;
         }
         h = new Held(player, z);
         if (!skeleton(h, RagdollGrip.legsState(z.getCurrentActionContextStateName()))) {
            failed = true;
            Log.warn("ragdollDrag: switched off, the corpse's skeleton is not the one it knows");
            return false;
         }
         player.pzoptDrag = h;
         HELD.add(h);
      }
      h.idle = 0F;
      if (!h.live) {
         h.wait -= dt;
         if (!hold) {
            end(h);
            return false;
         }
         if (h.wait > 0F || player.getRagdollController() != null || !z.pzoptCanBeDraggedRagdoll()) {
            return false;
         }
      }
      read(h);
      float x = z.getX(), y = z.getZ() * 2.44949F, gz = z.getY(), yaw = player.getAngle();
      RagdollPose.world(h.parent, h.clip, x, y, gz, yaw, h.clipWorld);
      for (int i = 0; i < h.at.length; i++) {
         System.arraycopy(h.clipWorld, h.at[i] * 7, h.points, i * 3, 3);
      }
      if (!h.live) {
         start(h, x, y, gz, yaw);
         return false;
      }
      h.grip.target(h.points, dt);
      place(h.id, x, y, gz, yaw);
      boolean let = h.lost > LOST_FOR || h.grip.fastest > FLUNG;
      if (let && h.wait <= 0F) {
         h.wait = AGAIN;
         lost += h.lost > LOST_FOR ? 1 : 0;
         flung += h.lost > LOST_FOR ? 0 : 1;
         Log.info(String.format(java.util.Locale.ROOT, "ragdollDrag: let go, the hands are %.2f m off, fastest part %.1f m/s", h.grip.error, h.grip.fastest));
      }
      boolean back = !hold || h.wait > 0F;
      if (h.steps < 2) {
         return false; // the library has no skeleton before its first step
      }
      h.weight = Math.max(0F, Math.min(1F, h.weight + (back ? -dt / OUT : dt / IN)));
      if (h.weight <= 0F && back) {
         if (hold) {
            drop(h); // tried again in a while
         } else {
            end(h);
         }
         return false;
      }
      output(h, h.sim);
      if (!RagdollTension.finite(h.parts) || !RagdollTension.finite(h.sim)) {
         flung++;
         h.wait = AGAIN;
         drop(h);
         return false;
      }
      RagdollPose.world(h.parent, h.sim, x, y, gz, yaw, h.simWorld);
      offsetSum += RagdollPose.steady(h.calm, h.parent, h.below, h.hip, h.sim, h.simWorld, h.at, h.hold, h.points, SHIFT, dt);
      float w = h.weight * h.weight * (3F - 2F * h.weight);
      RagdollPose.blend(h.parent, h.below, h.hip, h.clip, h.clipWorld, h.sim, h.simWorld, 0F, 0F, 0F, w, h.out);
      write(h);
      frames++;
      return true;
   }

   /** The model's matrices are made: the clip's bones go back, the game blends its next frame from them. */
   public static void restore(AnimationPlayer player) {
      Held h = (Held)player.pzoptDrag;
      if (h == null || !h.changed) {
         return;
      }
      for (int b = 0; b < N; b++) {
         if (h.bone[b] >= 0 && h.below[b]) {
            player.getBoneTransformAt(h.bone[b]).set(h.kept[b]);
         }
      }
      h.changed = false;
   }

   private static boolean skeleton(Held h, boolean legs) {
      SkinningBoneHierarchy all = h.player.getSkinningData() == null ? null : h.player.getSkinningData().getSkeletonBoneHierarchy();
      if (all == null || N != 35) {
         return false;
      }
      SkeletonBone[] bones = SkeletonBone.all();
      h.bone = new int[N];
      h.parent = new int[N];
      for (int b = 0; b < N; b++) {
         SkinningBone s = all.getBone(bones[b]);
         h.bone[b] = s == null ? -1 : s.index;
         h.parent[b] = -1;
         for (int p = 0; s != null && s.parent != null && p < N; p++) {
            h.parent[b] = bones[p] == s.parent.skeletonBone ? p : h.parent[b];
         }
         h.kept[b] = BoneTransform.alloc();
      }
      h.hip = find(bones, "Bip01_Pelvis");
      String[] names = legs ? FEET_BONES : TORSO_BONES;
      h.at = new int[names.length];
      for (int i = 0; i < names.length; i++) {
         h.at[i] = find(bones, names[i]);
         if (h.at[i] < 0 || h.bone[h.at[i]] < 0) {
            return false;
         }
      }
      if (h.hip < 0 || h.bone[h.hip] < 0 || h.parent[h.hip] < 0) {
         return false;
      }
      h.below = RagdollPose.below(h.parent, h.hip);
      h.points = new float[names.length * 3];
      float[] parts = RagdollTension.parts();
      h.hold = legs ? FEET_HOLD : TORSO_HOLD;
      h.grip = new RagdollGrip(legs ? FEET : TORSO, h.hold, parts);
      return true;
   }

   private static int find(SkeletonBone[] bones, String name) {
      for (int i = 0; i < bones.length; i++) {
         if (bones[i].name().equals(name)) {
            return i;
         }
      }
      return -1;
   }

   private static void read(Held h) {
      for (int b = 0; b < N; b++) {
         int o = b * 7;
         if (h.bone[b] < 0) {
            java.util.Arrays.fill(h.clip, o, o + 7, 0F);
            h.clip[o + 6] = 1F;
            continue;
         }
         AnimatorsBoneTransform t = h.player.getBoneTransformAt(h.bone[b]);
         t.getPosition(POS);
         t.getRotation(ROT);
         h.clip[o] = -POS.x * 1.5F;
         h.clip[o + 1] = -POS.y * 1.5F;
         h.clip[o + 2] = -POS.z * 1.5F;
         h.clip[o + 3] = ROT.x;
         h.clip[o + 4] = ROT.y;
         h.clip[o + 5] = ROT.z;
         h.clip[o + 6] = ROT.w;
      }
   }

   private static void write(Held h) {
      for (int b = 0; b < N; b++) {
         if (h.bone[b] < 0 || !h.below[b]) {
            continue;
         }
         int o = b * 7;
         AnimatorsBoneTransform t = h.player.getBoneTransformAt(h.bone[b]);
         t.getPRS(POS, ROT, SCALE);
         h.kept[b].set(t);
         POS.set(-h.out[o] / 1.5F, -h.out[o + 1] / 1.5F, -h.out[o + 2] / 1.5F);
         ROT.set(h.out[o + 3], h.out[o + 4], h.out[o + 5], h.out[o + 6]);
         t.set(POS, ROT, SCALE);
      }
      h.changed = true;
   }

   /** The game's own order (RagdollController.initialize), from the clip's pose as it is. */
   private static void start(Held h, float x, float y, float z, float yaw) {
      RagdollTension.dragJoints();
      h.muscles = RagdollTension.build();
      Quaternion local = RagdollController.getRagdollLocalRotation(new Quaternion());
      float s = (float)Math.sin(-yaw / 2), c = (float)Math.cos(-yaw / 2);
      Bullet.addRagdoll(h.id, x, y, z, 0F, s, 0F, c);
      Bullet.setRagdollLocalTransformRotation(h.id, local.x, local.y, local.z, local.w);
      place(h.id, x, y, z, yaw);
      Bullet.updateRagdollSkeletonTransforms(h.id, N, h.clip);
      java.util.Arrays.fill(SKELETON, 0F);
      Bullet.updateRagdollSkeletonPreviousTransforms(h.id, N, 1F / 60F, SKELETON); // starts at rest
      Bullet.setRagdollBodyDynamics(h.id, DYNAMICS);
      Bullet.setRagdollActive(h.id, true);
      h.live = true;
      h.steps = 0;
      h.weight = h.lost = h.wait = 0F;
      h.state.seen = false;
      h.state.held = true;
      h.calm.forget();
      output(h, SKELETON);
      h.muscles.posture(h.parts);
      h.grip.grab(h.parts, h.points);
      h.grip.fastest = 0F;
      drags++;
   }

   /** The skeleton and the eleven bodies; the library hands the bodies out where it keeps them, off by the map's offset (in steps of 8 mm there). */
   private static void output(Held h, float[] skeleton) {
      Bullet.simulateRagdollWithRigidBodyOutput(h.id, skeleton, h.parts);
      for (int p = 0; p < h.parts.length; p += 7) {
         h.parts[p] += WorldSimulation.instance.offsetX;
         h.parts[p + 2] += WorldSimulation.instance.offsetY;
      }
   }

   private static void place(int id, float x, float y, float z, float yaw) {
      Bullet.updateRagdoll(id, x, y, z, 0F, (float)Math.sin(-yaw / 2), 0F, (float)Math.cos(-yaw / 2));
   }

   /** WorldSimulation, right before every Bullet step (RagdollTension.beforeStep). */
   static void beforeStep(float dt) {
      if (HELD.isEmpty()) {
         return;
      }
      long t0 = System.nanoTime();
      for (int i = HELD.size() - 1; i >= 0; i--) {
         Held h = HELD.get(i);
         h.idle += dt;
         if (h.idle > 0.5F) { // its animation is not asked for any more: became a corpse again, went out of the world
            end(h);
            continue;
         }
         if (!h.live) {
            continue;
         }
         if (Bullet.getRagdollSimulationState(h.id) != 1) {
            Bullet.setRagdollActive(h.id, true);
         }
         output(h, SKELETON);
         if (!RagdollTension.finite(h.parts)) {
            flung++;
            h.wait = AGAIN;
            drop(h);
            continue;
         }
         int id = h.id;
         if (h.grip.step(h.parts, dt, 1F, (p, jx, jy, jz, rx, ry, rz) -> RagdollTension.push(id, p, jx, jy, jz, rx, ry, rz))) {
            errors++;
            errorSum += h.grip.error;
            errorMost = Math.max(errorMost, h.grip.error);
            speedMost = Math.max(speedMost, h.grip.fastest);
         }
         h.lost = h.grip.error > LOST ? h.lost + dt : 0F;
         h.state.sinceHit = TONE;
         if (h.muscles.step(h.state, h.parts, dt, SPIN)) {
            RagdollTension.apply(id, SPIN);
         }
         h.steps++;
         steps++;
      }
      ns += System.nanoTime() - t0;
   }

   /** The game makes a ragdoll of its own for this character, or the player goes back to its pool. */
   public static void release(AnimationPlayer player) {
      if (player.pzoptDrag != null) {
         end((Held)player.pzoptDrag);
      }
   }

   /** WorldSimulation.destroy, before the physics world goes. */
   static void beforeDestroy() {
      for (int i = HELD.size() - 1; i >= 0; i--) {
         end(HELD.get(i));
      }
   }

   private static void drop(Held h) {
      if (h.live) {
         h.live = false;
         h.weight = 0F;
         Bullet.resetRagdollBodyDynamics(h.id);
         Bullet.removeRagdoll(h.id);
      }
   }

   private static void end(Held h) {
      restore(h.player);
      drop(h);
      HELD.remove(h);
      if (h.player.pzoptDrag == h) {
         h.player.pzoptDrag = null;
      }
   }

   /** For the harness: the dragged corpse's points as drawn, the clip's, and how far along the fade is. */
   static String state() {
      if (HELD.isEmpty()) {
         return "clip";
      }
      Held h = HELD.get(0);
      return String.format(java.util.Locale.ROOT, "%s weight=%.2f error_cm=%.1f fastest=%.1f head=%.2f,%.2f,%.2f feet_up=%.2f,%.2f", h.live ? "ragdoll" : "clip", h.weight, h.grip.error * 100F, h.grip.fastest,
            h.parts[14] - h.body.getX(), h.parts[16] - h.body.getY(), h.parts[15], h.parts[29], h.parts[43]);
   }

   /** For the harness summary. */
   public static String stats() {
      return String.format(java.util.Locale.ROOT, "drags=%d live=%d steps=%d frames=%d grip_cm_mean=%.2f grip_cm_max=%.1f drawn_shift_cm=%.2f fastest=%.1f let_go=%d flung=%d us_per_frame=%.0f%s", drags, HELD.size(), steps, frames,
            errors == 0L ? 0.0 : errorSum / errors * 100.0, errorMost * 100F, frames == 0L ? 0.0 : offsetSum / frames * 100.0, speedMost, lost, flung, frames == 0L ? 0.0 : ns / 1000.0 / frames, failed ? " FAILED" : "");
   }
}
