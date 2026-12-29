package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;
import zombie.GameTime;
import zombie.ai.states.ZombieOnGroundState;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoLivingCharacter;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.characters.action.ActionContext;
import zombie.characters.action.ActionState;
import zombie.core.physics.RagdollController;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.StartAnimTrackParameters;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.Vector3;

/**
 * {@code ragdollMelee}, the game's side of {@link RagdollBlow}: a zombie that a melee blow or a shove knocks down or kills falls as a ragdoll. The game has the branches for it in every
 * state, but only guns, explosions and cars take them. Nothing here decides who is hit, hurt, knocked down or killed: {@link #struck} runs when the game has settled all that, and only
 * chooses between its two falls.
 *
 * <p>The game's own fall plays first (2026-12-18, the maintainer: "the zombie should first tumble then fall"): the stagger, the stumble or the turn of the clip the blow picked, untouched.
 * The ragdoll takes over only for the fall itself, when the clip brings the head down ({@link #HANDOVER} of its height at the blow, {@link #tick}): the zombie is put into the game's
 * {@code falldown-ragdoll} state, whose ragdoll starts from the pose on the screen with the bones' own speeds (the game's hand-over of every ragdoll), and the clip fades out under it in
 * the node's blend time. The motion the clip gave the character itself goes on in the bodies ({@link RagdollBlow#carry}); the blow is not struck a second time. On a flight of stairs
 * ({@code ragdollStairs}) the body falls at once, as before; with {@code ragdollMeleeAtBlow} (2026-12-18, the maintainer: the shove and tumble ragdolls back as an option) every
 * fall does, the stumble and a shove's push included. The blow waits on the zombie until the ragdoll's bodies are in the world ({@link RagdollTension}).
 *
 * <p>Left to the game's animation: staggering without a fall, climbers, crawlers, whoever lies, sits or plays dead, the paired kills (jaw stab, spear through the body), zombies
 * in a grapple, on slopes, on stairs (unless {@code ragdollStairs}), and everybody above the game's limit of ragdolls. Game thread only.
 */
public final class RagdollMelee {
   private RagdollMelee() {
   }

   /** Reactions of paired or special animations, which have to stay. */
   private static final Set<String> KEEPS = Set.of("KnifeDeath", "HitSpearDeath1", "HitSpearDeath2", "FenceWindow", "Floor", "GettingUpFront");
   /**
    * Seconds from a blow to the start of the downtime in the game's own fall, by the clip the reaction picks (measured: harness/ragdoll-melee.sh with TOUCH, setting off). A shove (no
    * reaction) from the front staggers back for its whole clip ({@code staggerback-knockeddown}, 2.09 s in the rounds of harness/ragdoll-melee.sh), from the side it falls at once.
    */
   static float stockFall(String reaction, boolean behind, String position) {
      if (reaction.isEmpty() && !behind && "FRONT".equals(position)) {
         return 2.09F;
      }
      if (behind) {
         return switch (reaction) {
            case "HeadLeft", "HeadRight" -> 0.98F;
            case "Uppercut" -> 1.41F;
            default -> 1.22F;
         };
      }
      return switch (reaction) {
         case "HeadLeft" -> 1.5F;
         case "HeadRight" -> 1.25F;
         case "HeadTop" -> 1.38F;
         case "Uppercut" -> 1.08F;
         default -> 1.39F;
      };
   }

   /** A hit on a lying zombie plays a clip of this length in the game before its downtime starts again, s. */
   static final float FLOOR_HIT = 0.8F;
   private static final long FRESH_NS = 2_000_000_000L;

   /**
    * The ragdoll takes over when the clip has brought the head down to this share of its height at the blow (the game's own test for "down" is a head under 1 m, RagdollController).
    * Measured on the game's clips (harness/ragdoll-melee.sh, setting off, run flip-shove-stock): the head passes 85 % 0.3 s before it is under 30 % (on the ground), in every knock-down
    * and in the head-hit deaths: the shove from the front at 1.0 s after its stagger back (which dips the head to 92 % at most), the head hits at 0.37 (0.24 from behind). The ragdoll
    * takes 0.3 to 0.35 s from there to the ground, the clip's own time: at 72 % (run flip-shove-new) every body was down 0.08 to 0.14 s after the clip's.
    */
   static final float HANDOVER = 0.85F;
   /** ... for the two death clips that first sink to the knees (the axe from above, HeadTop: the head at 57 to 69 % from 0.14 to 0.8 s; the stab from behind: 68 % from 0.45 to 0.85 s): the fall after. */
   static final float HANDOVER_KNEEL = 0.5F;
   /**
    * Share for the shove from the front: its clip sits the body down backwards, the head at about 2 m/s, slower than a ragdoll drops; handed over at 85 % it landed 0.12 s early
    * (run flip-shove-new4), at 60 % the rest of the way is as long as the clip's.
    */
   static final float HANDOVER_SIT = 0.6F;
   /** s: the clip goes on under the ragdoll for at least this long after the blow (a head snapped back by the blow is not a fall). */
   private static final float HANDOVER_FIRST = 0.15F;
   /** s: how quickly the character's speed over the map is followed. */
   private static final float SPEED_S = 0.06F;

   /** One blow, kept by the zombie (IsoZombie.pzoptBlow) until its ragdoll takes it. */
   public static final class Blow {
      int part, way;
      float x, z, j;      // the attacker's direction on the map, N s
      boolean dead, head;
      float stock;        // s, see stockFall
      long at;            // nanoTime
      boolean held;       // the game's fall clip plays; the ragdoll takes over in tick
      float since = 0F;   // s of game time since the blow (held)
      float head0;        // m, the head over the zombie's own floor at the blow
      float share;        // of head0: the ragdoll takes over below it
      float px, py, vx, vz; // the character on the map: last place, speed m/s
      final float[] parts = new float[RagdollMuscles.PARTS * 3], speed = new float[RagdollMuscles.PARTS * 3]; // the parts' bones: last place (x, height m, y), speed m/s
      boolean seen;       // parts has a place
      boolean armed;      // AnimationPlayer: the next ragdoll track starts at once ...
      boolean skip;       // ... and the clip of its node is not played
      boolean heard;      // the clip has played its thud already
      float force = 1F;   // the menu's force for this kind of blow (ragdollShoveForcePct / ragdollMeleeForcePct): j and the carried clip motion
   }

   private static final ArrayList<Blow> WAITING = new ArrayList<>(); // zombies that will be ragdolls, the game does not count them yet
   private static int swingFrame = -1, hit; // which zombie of one swing this is, see RagdollBlow.share
   private static IsoGameCharacter swinger;
   private static long falls, kills, floorHits, full, left;

   public static boolean on() {
      return Config.RAGDOLL_MELEE && Overrides.enabled();
   }

   /** IsoZombie.hitConsequences, at its end: damage, reaction and knock-down are decided. */
   public static void struck(IsoZombie z, HandWeapon weapon, IsoGameCharacter wielder) {
      if (!Config.RAGDOLL_MELEE || weapon == null || wielder == null || weapon.isRanged() || weapon.isExplosive() || !Overrides.enabled()) {
         return;
      }
      int frame = IsoCamera.frameState.frameCount;
      hit = frame == swingFrame && wielder == swinger ? hit + 1 : 0; // a swing strikes all its zombies in one frame, the nearest first
      swingFrame = frame;
      swinger = wielder;
      RagdollRun.hit(z);
      String reaction = z.getHitReaction() == null ? "" : z.getHitReaction();
      RagdollController rc = z.getRagdollController();
      if (rc != null) {
         again(z, rc, weapon, wielder, reaction);
         return;
      }
      boolean dead = z.isDead();
      if (!dead && !z.isKnockedDown() || !mayFall(z, reaction)) {
         return;
      }
      if (RagdollController.getNumberOfActiveSimulations() + RagdollDrag.active() + waiting() >= Core.getInstance().getMaxActiveRagdolls()) {
         full++;
         return;
      }
      Blow b = blow(z, weapon, wielder, reaction);
      b.dead = dead;
      if (z.pzoptBlow != null) {
         WAITING.remove(z.pzoptBlow); // a second blow before the first one's fall
      }
      z.pzoptBlow = b;
      WAITING.add(b);
      falls++;
      kills += dead ? 1 : 0;
      // ragdollMeleeAtBlow: the ragdoll from the blow on, the shove's push and the stumble too (the first ragdollMelee, before the hand-over)
      float h = Config.RAGDOLL_MELEE_AT_BLOW || RagdollRun.fast(z) || RagdollTension.onFlight(z) || z.usePhysicHitReaction() ? Float.NaN : headHeight(z); // on stairs, at a run (ragdollMomentum), or a limb torn off (ragdollLimbs): the game's ragdoll branch at once
      if (h > 0.8F) { // the game's own fall clip plays first, tick hands it over
         b.held = true;
         b.head0 = h;
         b.share = handoverShare(reaction, z.isHitFromBehind(), z.getPlayerAttackPosition());
         b.px = z.getX();
         b.py = z.getY();
         if (!HELD.contains(z)) {
            HELD.add(z);
         }
         return;
      }
      z.setUsePhysicHitReaction(true); // on stairs, a limb off, or no pose to read: the ragdoll's own branches at once
      z.setHitReaction(""); // its clip would have to end first
      if (!dead) {
         z.setStaggerBack(true); // the way to the fall from the states that have no other
      }
   }

   private static final ArrayList<IsoZombie> HELD = new ArrayList<>(); // zombies whose fall clip plays, held blows
   private static final Vector3 AT = new Vector3();
   private static long handovers, lateHandovers, dropped;

   /** The animated head over the zombie's own floor, m; NaN without a pose. */
   private static float headHeight(IsoZombie z) {
      AnimationPlayer a = z.getAnimationPlayer();
      if (a == null || !a.isReady() || a.getSkeletonBoneHierarchy() == null) {
         return Float.NaN;
      }
      SkinningBone bone = a.getSkeletonBoneHierarchy().getBone(SkeletonBone.Bip01_Head);
      if (bone == null) {
         return Float.NaN;
      }
      Model.boneToWorldCoords(z, bone, AT);
      return (AT.z - z.getZ()) * RagdollStairs.LEVEL;
   }

   /** The animated bones of the ragdoll's parts, in its order (RagdollBodyPart). */
   private static final SkeletonBone[] PART_BONES = {SkeletonBone.Bip01_Pelvis, SkeletonBone.Bip01_Spine1, SkeletonBone.Bip01_Head, SkeletonBone.Bip01_L_Thigh, SkeletonBone.Bip01_L_Calf,
         SkeletonBone.Bip01_R_Thigh, SkeletonBone.Bip01_R_Calf, SkeletonBone.Bip01_L_UpperArm, SkeletonBone.Bip01_L_Forearm, SkeletonBone.Bip01_R_UpperArm, SkeletonBone.Bip01_R_Forearm};

   /** Follows the speed of every part's bone on the screen (what the ragdoll is to carry on with). */
   private static void parts(IsoZombie z, Blow b, float dt) {
      AnimationPlayer a = z.getAnimationPlayer();
      if (!(dt > 0F) || a == null || !a.isReady() || a.getSkeletonBoneHierarchy() == null) {
         return;
      }
      float k = Math.min(1F, dt / SPEED_S);
      for (int p = 0; p < PART_BONES.length; p++) {
         SkinningBone bone = a.getSkeletonBoneHierarchy().getBone(PART_BONES[p]);
         if (bone == null) {
            continue;
         }
         Model.boneToWorldCoords(z, bone, AT);
         float x = AT.x, y = AT.z * RagdollStairs.LEVEL, w = AT.y;
         if (b.seen) {
            b.speed[p * 3] += ((x - b.parts[p * 3]) / dt - b.speed[p * 3]) * k;
            b.speed[p * 3 + 1] += ((y - b.parts[p * 3 + 1]) / dt - b.speed[p * 3 + 1]) * k;
            b.speed[p * 3 + 2] += ((w - b.parts[p * 3 + 2]) / dt - b.speed[p * 3 + 2]) * k;
         }
         b.parts[p * 3] = x;
         b.parts[p * 3 + 1] = y;
         b.parts[p * 3 + 2] = w;
      }
      b.seen = true;
   }

   static float handoverShare(String reaction, boolean behind, String position) {
      if (Config.DEV_RAGDOLL_MELEE_HANDOVER > 0) {
         return Config.DEV_RAGDOLL_MELEE_HANDOVER / 100F;
      }
      if (reaction.isEmpty() && !behind && "FRONT".equals(position)) {
         return HANDOVER_SIT;
      }
      if ("HeadTop".equals(reaction) || "Uppercut".equals(reaction) && behind) {
         return HANDOVER_KNEEL;
      }
      return HANDOVER;
   }

   /**
    * WorldSimulation, once a frame before the physics: the zombies whose fall clip plays. A clip that has brought the head down hands the body to the ragdoll; one that has ended
    * (the zombie lies, gets up, another hit's state, or the game made it a ragdoll itself) keeps its zombie, the blow is dropped.
    */
   public static void tick() {
      RagdollRun.tick();
      if (HELD.isEmpty()) {
         return;
      }
      float dt = GameTime.getInstance().getTimeDelta();
      boolean on = on();
      for (int i = HELD.size() - 1; i >= 0; i--) {
         IsoZombie z = HELD.get(i);
         Blow b = z.pzoptBlow;
         if (b == null || !b.held) {
            HELD.remove(i);
            continue;
         }
         String state = z.getCurrentActionContextStateName();
         boolean falling = state != null && (state.startsWith("hitreaction") && !state.contains("onfloor") || state.startsWith("knockeddown") || state.startsWith("staggerback") || state.startsWith("falldown")) && !state.contains("ragdoll");
         if (!on || !falling && b.since > 0.25F || z.getCurrentSquare() == null || !z.canRagdoll() || b.since > b.stock + 0.5F) { // the state of the hit comes a frame or two after the blow
            HELD.remove(i);
            WAITING.remove(b);
            z.pzoptBlow = null;
            dropped++;
            continue;
         }
         b.since += dt;
         if (dt > 0F) {
            float a = Math.min(1F, dt / SPEED_S);
            b.vx += ((z.getX() - b.px) / dt - b.vx) * a;
            b.vz += ((z.getY() - b.py) / dt - b.vz) * a;
         }
         float h = headHeight(z);
         parts(z, b, dt);
         b.px = z.getX();
         b.py = z.getY();
         b.heard |= z.getEmitter() != null && z.getEmitter().isPlaying("BodyHitGround");
         boolean late = b.since >= b.stock - 0.25F; // the clip is all but over: now or never
         if (b.since < HANDOVER_FIRST || !falling || !late && !(h < b.head0 * b.share)) {
            continue;
         }
         ActionContext ac = z.getActionContext();
         ActionState fall = ac == null || ac.getGroup() == null ? null : ac.getGroup().findState("falldown-ragdoll");
         HELD.remove(i);
         if (fall == null) {
            WAITING.remove(b);
            z.pzoptBlow = null;
            dropped++;
            continue;
         }
         handovers++;
         lateHandovers += late && !(h < b.head0 * b.share) ? 1 : 0;
         b.armed = true;
         b.at = System.nanoTime(); // the ragdoll is counted against the limit until it exists
         z.setUsePhysicHitReaction(true);
         z.setOnFloor(false); // the ragdoll says when it is down (RagdollController: the head under 1 m)
         ac.setCurrentState(fall);
         if (Config.DEV_RAGDOLL_SOLID) {
            Log.info(String.format(Locale.ROOT, "ragdollMelee: hand-over after %.2f s from %s, head %.2f of %.2f m, the character at %.2f,%.2f m/s, pelvis %.2f,%.2f,%.2f, head %.2f,%.2f,%.2f m/s (x, up, y)", b.since, state, h,
                  b.head0, b.vx, b.vz, b.speed[0], b.speed[1], b.speed[2], b.speed[6], b.speed[7], b.speed[8]));
         }
      }
   }

   /** AnimationPlayer.play: the ragdoll track of the node the hand-over has put the zombie in starts at once (the game's own start as a ragdoll). */
   public static float ragdollStart(AnimationPlayer player, StartAnimTrackParameters params) {
      if (params.isRagdoll && Config.RAGDOLL_MELEE && player.getIsoGameCharacter() instanceof IsoZombie z && z.pzoptBlow != null && z.pzoptBlow.armed) {
         z.pzoptBlow.armed = false;
         z.pzoptBlow.skip = true;
         return 0F;
      }
      return params.ragdollStartTime;
   }

   /** AnimationPlayer.play: ... and the clip of that node is not played, as the game does for a node that starts as a ragdoll. */
   public static boolean skipClip(AnimationPlayer player, StartAnimTrackParameters params) {
      if (!params.isRagdoll && Config.RAGDOLL_MELEE && player.getIsoGameCharacter() instanceof IsoZombie z && z.pzoptBlow != null && z.pzoptBlow.skip) {
         z.pzoptBlow.skip = false;
         return true;
      }
      return false;
   }

   private static boolean mayFall(IsoZombie z, String reaction) {
      if (z.isOnFloor() || z.isCrawling() || z.isProne() || z.isFakeDead() || z.isSitAgainstWall() || z.isCloseKilled() || z.isKnifeDeath() || z.isJawStabAttach() || z.isReanimatedForGrappleOnly()
            || z.isBeingGrappled() || z.getVehicle() != null || KEEPS.contains(reaction)) {
         left++;
         return false;
      }
      String state = z.getCurrentActionContextStateName();
      IsoGridSquare sq = z.getCurrentSquare();
      if (sq == null || state != null && (state.startsWith("climb") || state.contains("fence") || state.contains("window") || state.startsWith("falling") || state.contains("ragdoll") || state.startsWith("vehicle"))
            || sq.hasSlopedSurface() || RagdollTension.onFlight(z) && !Config.RAGDOLL_STAIRS || !z.canRagdoll() || z.isUnderVehicle()) {
         left++;
         return false;
      }
      return true;
   }

   private static int waiting() {
      long now = System.nanoTime();
      WAITING.removeIf(b -> now - b.at > (b.held && !b.armed && !b.skip ? 4_000_000_000L : 300_000_000L)); // a held blow counts while its clip plays
      return WAITING.size();
   }

   private static Blow blow(IsoZombie z, HandWeapon weapon, IsoGameCharacter wielder, String reaction) {
      Blow b = new Blow();
      b.at = System.nanoTime();
      b.stock = stockFall(reaction, z.isHitFromBehind(), z.getPlayerAttackPosition());
      boolean shove = wielder instanceof IsoLivingCharacter l && (weapon == l.bareHands || l.isDoShove());
      String swing = weapon.getSwingAnim();
      int kind = shove ? RagdollBlow.SHOVE : "Stab".equals(swing) ? RagdollBlow.STAB : "Spear".equals(swing) ? RagdollBlow.THRUST : RagdollBlow.SWING;
      boolean both = weapon.isTwoHandWeapon() && wielder.getSecondaryHandItem() == weapon;
      b.force = (kind == RagdollBlow.SHOVE ? Config.RAGDOLL_SHOVE_FORCE_PCT : Config.RAGDOLL_MELEE_FORCE_PCT) / 100F; // ragdollShoveForcePct / ragdollMeleeForcePct
      b.j = RagdollBlow.momentum(kind, weapon.getWeight(), both) * RagdollBlow.share(hit) * b.force;
      b.way = kind != RagdollBlow.SWING ? RagdollBlow.STRAIGHT : switch (reaction) {
         case "HeadLeft" -> RagdollBlow.TO_LEFT; // the ordinary swing goes from the attacker's right to the left
         case "HeadRight" -> RagdollBlow.TO_RIGHT;
         case "HeadTop" -> RagdollBlow.DOWN;
         case "Uppercut" -> RagdollBlow.UP;
         default -> RagdollBlow.STRAIGHT;
      };
      b.head = reaction.startsWith("Head") || reaction.equals("Uppercut");
      boolean low = wielder.getZ() < z.getZ() - 0.3F; // from below: steps, a ramp
      b.part = low ? ((int)(b.at >> 10) & 1) == 0 ? RagdollBlow.L_CALF : RagdollBlow.R_CALF : b.head && (kind == RagdollBlow.SWING || z.getHitHeadWhileOnFloor() > 0) ? RagdollBlow.HEAD : RagdollBlow.CHEST;
      float x = z.getX() - wielder.getX(), y = z.getY() - wielder.getY(), n = (float)Math.sqrt(x * x + y * y);
      if (n < 0.05F) {
         x = wielder.getForwardDirectionX();
         y = wielder.getForwardDirectionY();
         n = (float)Math.sqrt(x * x + y * y);
      }
      b.x = n > 0F ? x / n : 1F;
      b.z = n > 0F ? y / n : 0F;
      return b;
   }

   /** A blow on a body that is a ragdoll already: falling, or lying and still one. Only for those that a blow felled. */
   private static void again(IsoZombie z, RagdollController rc, HandWeapon weapon, IsoGameCharacter wielder, String reaction) {
      Blow first = RagdollTension.fellBy(rc);
      if (first == null) {
         return; // shot: the game's business
      }
      Blow b = blow(z, weapon, wielder, reaction);
      b.dead = z.isDead();
      if (z.getHitHeadWhileOnFloor() > 0) {
         b.part = RagdollBlow.HEAD;
      }
      floorHits++;
      z.setUsePhysicHitReaction(true); // processHit has put it back; the ragdoll goes on
      z.setHitReaction("");
      z.setStaggerBack(false);
      if (!z.isDead() && "onground-ragdoll".equals(z.getCurrentActionContextStateName())) { // as onground -> hitreaction-onfloor -> onground does
         ZombieOnGroundState.startReanimateTimer(z);
         z.setReanimateTimer(z.getReanimateTimer() + FLOOR_HIT * 30F);
      }
      RagdollTension.struck(rc, b);
   }

   /** RagdollTension.created: the blow this ragdoll falls from, null for a shot or a car. */
   static Blow take(IsoGameCharacter c) {
      if (!(c instanceof IsoZombie z) || z.pzoptBlow == null) {
         return null;
      }
      Blow b = z.pzoptBlow;
      z.pzoptBlow = null;
      WAITING.remove(b);
      HELD.remove(z);
      return on() && System.nanoTime() - b.at < FRESH_NS ? b : null;
   }

   /**
    * The game starts a ragdoll's downtime when its head comes down, about 0.3 s after the blow, and the fall clip's when the clip is over. The same length for both: what is
    * missing of the clip goes onto the timer, once.
    */
   static void down(IsoZombie z, Blow b, float age) {
      float missing = b.stock - age;
      if (missing > 0F) {
         z.setReanimateTimer(z.getReanimateTimer() + missing * 30F);
      }
      RagdollMeleeRig.padded(z, Math.max(0F, missing));
   }

   static String stats() {
      return String.format(Locale.ROOT, " melee falls=%d kills=%d floor_hits=%d over_limit=%d left=%d handovers=%d late=%d dropped=%d", falls, kills, floorHits, full, left, handovers, lateHandovers, dropped);
   }
}
