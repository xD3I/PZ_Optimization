package pzopt;

import java.util.Random;
import zombie.characterTextures.BloodBodyPartType;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.Bullet;
import zombie.core.physics.RagdollBodyPart;
import zombie.core.physics.RagdollController;
import zombie.core.physics.WorldSimulation;
import zombie.core.skinnedmodel.animation.AnimationClip;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.Keyframe;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;
import zombie.inventory.types.HandWeapon;
import zombie.iso.objects.IsoZombieGiblets;
import zombie.scripting.objects.PhysicsHitReactionScript;
import zombie.scripting.objects.WeaponCategory;
import zombie.vehicles.BaseVehicle;

/**
 * {@code ragdollLimbs}: a blow that is too much for one part tears it off a dead zombie. The library lets go of the part's joint (Bullet.detachConstraint, which the
 * game never calls) and it flies on as the body it already was. {@code ragdollHalves}: the waist is one of those joints. The game's own bones stay as if nothing had happened: the corpse, its saved pose, its shadow and
 * everything else that reads them need no change. Where the limb really is, is kept beside them ({@link LimbCut.State#at}) and only the drawing knows ({@link
 * LimbDraw}). When the body becomes a corpse the limb stays on the ground as a thing of its own ({@link LimbGround}). Single player only, as the game's ragdolls.
 * Game thread only, {@link #ask} and {@link #wantsFall} excepted.
 */
public final class RagdollLimbs {
   private RagdollLimbs() {
   }

   /** In the mod data of the zombie and its corpse: the parts that are off. The game ignores it, with and without the mod. */
   static final String KEY = "pzoptCut";
   private static final Random RANDOM = new Random();
   private static final int[] PARENT = {-1, 0, 1, 0, 3, 0, 5, 1, 7, 1, 9};
   private static final float[] SKELETON = new float[245], BODIES = new float[LimbCut.PARTS * 7], SCRATCH = new float[LimbCut.PARTS * 3], PUSHED = new float[LimbCut.PARTS * 3];
   private static Keyframe[] frames;
   private static long shots, blasts, cars, blades, cuts, nsPose;

   /** What one ragdoll has been through. */
   static final class Body {
      boolean blast, car;
      float kmh, sinceCar;
   }

   static boolean on() {
      return Config.RAGDOLL_LIMBS && Overrides.enabled() && !zombie.network.GameClient.client && !zombie.network.GameServer.server;
   }

   /** Some bodies take more than others: 0.8 .. 1.25 of {@code ragdollLimbsPct}, the same every time for one zombie. */
   private static float pct(IsoGameCharacter c) {
      int h = c instanceof IsoZombie z ? z.getPersistentOutfitID() * 0x9E3779B9 : 0;
      return Config.RAGDOLL_LIMBS_PCT * (0.8F + (h >>> 24) / 255F * 0.45F);
   }

   private static LimbCut.State state(AnimationPlayer player) {
      if (!(player.pzoptCut instanceof LimbCut.State)) {
         player.pzoptCut = new LimbCut.State();
      }
      return (LimbCut.State)player.pzoptCut;
   }

   /** RagdollTension.beforeUpdate: what has happened to this body since the last update, before the game's own push. */
   static void before(RagdollController rc, Body b, RagdollMuscles.State muscles) {
      IsoGameCharacter c = rc.getGameCharacterObject();
      AnimationPlayer player = c == null ? null : c.getAnimationPlayer();
      if (player == null) {
         return;
      }
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      if (s != null && s.flies(LimbCut.HEAD) && s.headTo != null) {
         long t0 = System.nanoTime();
         Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES); // the game does the same right after: nothing is slowed by it
         if (RagdollTension.finite(BODIES)) {
            s.headAt = LimbCut.mul(LimbCut.mul(s.headTo, LimbCut.mul(LimbCut.inverse(part(1)), part(LimbCut.HEAD), new float[12]), new float[12]), s.headFrom, new float[12]);
         }
         nsPose += System.nanoTime() - t0;
      }
      if (!on() || !(c instanceof IsoZombie z) || !z.isDead()) {
         return;
      }
      if (s != null && s.wish != 0) {
         int p = s.wish;
         s.wish = 0;
         if (tear(rc, z, player, 1 << p, !s.wishCrush) != 0) {
            blades++;
            float a = s.wishAngle;
            if (p == LimbCut.WAIST) { // a blade: the upper half slides off to the side of the swing; a sledgehammer takes it along
               float v = s.wishCrush ? 2.1F : 1.3F, to = s.wishCrush ? s.wishBack : a;
               shove(rc, p, (float)Math.cos(to) * v, s.wishCrush ? 1.2F : 0.8F, (float)Math.sin(to) * v, 0F, 0F, 0F);
            } else {
               shove(rc, p, (float)Math.cos(a) * 2.5F, 2.2F, (float)Math.sin(a) * 2.5F, 0F, 0F, 0F);
               float m = RagdollSolid.MASS[1] / 0.0143F * 2.2F, back = s.wishBack; // the blow itself: without it the body sinks on its knees and stays there
               RagdollTension.push(rc.getID(), 1, (float)Math.cos(back) * m, 0F, (float)Math.sin(back) * m, 0F, 0.1F, 0F);
            }
         }
      }
      if (s != null && s.later != 0 && !busy()) { // a blast's parts held back from a full frame
         int off = tear(rc, z, player, s.later, false);
         s.later = 0;
         blasts += Integer.bitCount(off);
         held++;
         for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
            if ((off >> p & 1) != 0) {
               shove(rc, p, s.laterFly[p * 3], s.laterFly[p * 3 + 1], s.laterFly[p * 3 + 2], 0F, 0F, 0F);
            }
         }
      }
      struck(rc, z, player, b);
      car(rc, z, player, b);
      s = (LimbCut.State)player.pzoptCut;
      muscles.cut = s == null ? 0 : s.mask;
   }

   private static void struck(RagdollController rc, IsoZombie z, AnimationPlayer player, Body b) {
      BallisticsTarget t = z.getBallisticsTarget();
      BallisticsTarget.CombatDamageData d = t == null || t.getCombatDamageDataProcessed() ? null : t.getCombatDamageData();
      if (d == null || d.bodyPart == null || d.bodyPart == RagdollBodyPart.BODYPART_COUNT || d.handWeapon == null || d.target == null || d.attacker == null) {
         return;
      }
      if (d.handWeapon.getAmmoType() != null) {
         shot(rc, z, player, t, d);
      } else if (d.handWeapon.isExplosive() && !b.blast) {
         b.blast = true;
         blast(rc, z, player, d);
      }
   }

   private static void shot(RagdollController rc, IsoZombie z, AnimationPlayer player, BallisticsTarget t, BallisticsTarget.CombatDamageData d) {
      RagdollForce.Hits h = t.pzoptHits();
      if (h == null || h.count == 0 || !d.handWeapon.isRangeFalloff()) { // only shot; one bullet goes through
         return;
      }
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      float scale = Config.RAGDOLL_FORCE_PCT / 100F, ax = d.target.getX() - d.attacker.getX(), ay = d.target.getY() - d.attacker.getY(), az = d.target.getZ() - d.attacker.getZ();
      float far = (float)Math.sqrt(ax * ax + ay * ay + az * az), l = Math.max(1.0E-3F, far);
      int off = LimbCut.torn(h.push, s == null ? 0 : s.mask, pct(z) * scale, LimbCut.lump(far), Config.RAGDOLL_HALVES);
      if (Config.DEV_RAGDOLL_SOLID) {
         StringBuilder line = new StringBuilder(String.format(java.util.Locale.ROOT, "ragdollLimbs: shell far=%.2f hits=%d aimed=%d torn=%d parts=%d id=%d forces", far, h.count, d.bodyPart.ordinal(), off, Integer.bitCount(off), rc.getID()));
         for (int i = 0; i < LimbCut.PARTS; i++) {
            line.append(' ').append(Math.round(Math.hypot(Math.hypot(h.push[i * 3], h.push[i * 3 + 1]), h.push[i * 3 + 2]) / scale));
         }
         Log.info(line.toString());
      }
      off = off == 0 ? 0 : tear(rc, z, player, off, false);
      if (off == 0) {
         return;
      }
      shots += Integer.bitCount(off);
      // what the parts are about to be pushed with in this update, the game's own push included: taken back, they get a speed of their own
      if (RagdollForce.on()) {
         RagdollForce.instead(h, 0, 0F, 0F, 0F, SCRATCH, PUSHED);
      } else {
         java.util.Arrays.fill(PUSHED, 0F);
         float f = PhysicsHitReactionScript.getImpulse(d.bodyPart, d.handWeapon.getAmmoType());
         int q = d.bodyPart.ordinal() * 3;
         PUSHED[q] = ax / l * f;
         PUSHED[q + 1] = PhysicsHitReactionScript.getUpwardImpulse(d.bodyPart, d.handWeapon.getAmmoType());
         PUSHED[q + 2] = ay / l * f;
      }
      float flat = Math.max(1.0E-3F, (float)Math.hypot(ax, ay));
      if ((off >> LimbCut.WAIST & 1) != 0) {
         float v = 1.4F + RANDOM.nextFloat() * 0.9F;
         halves(rc, ax / flat * v, 1.1F + RANDOM.nextFloat() * 0.6F, ay / flat * v, PUSHED);
      }
      for (int p = LimbCut.HEAD; p < LimbCut.PARTS; p++) {
         if ((off >> p & 1) != 0) {
            boolean own = h.push[p * 3] != 0F || h.push[p * 3 + 2] != 0F; // the one that was hit flies on, the one beside it goes its own way
            float v = own ? 4F + RANDOM.nextFloat() * 2F : 2.5F + RANDOM.nextFloat() * 1.5F, a = (RANDOM.nextFloat() - 0.5F) * (own ? 0.4F : 1.6F);
            float cos = (float)Math.cos(a), sin = (float)Math.sin(a), cx = ax / flat, cy = ay / flat;
            shove(rc, p, (cx * cos - cy * sin) * v, 2F + RANDOM.nextFloat() * 1.2F, (cx * sin + cy * cos) * v, PUSHED[p * 3], PUSHED[p * 3 + 1], PUSHED[p * 3 + 2]);
         }
      }
   }

   private static final float[] FORCE = new float[LimbCut.PARTS], LUCK = new float[LimbCut.PARTS];

   /** Every part by itself: how far it is from the blast, and where it flies. */
   private static void blast(RagdollController rc, IsoZombie z, AnimationPlayer player, BallisticsTarget.CombatDamageData d) {
      var from = new zombie.iso.Vector3(d.attacker.getX(), d.attacker.getY(), d.attacker.getZ());
      var sq = d.handWeapon.getAttackTargetSquare(from);
      if (sq != null) { // its corner
         from.x = sq.getX() + 0.5F;
         from.y = sq.getY() + 0.5F;
         from.z = sq.getZ();
      }
      float power = d.handWeapon.getExplosionPower(), far = (float)Math.hypot(z.getX() - from.x, z.getY() - from.y);
      if (far > 8F || power <= 0F) {
         return;
      }
      Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES);
      if (!RagdollTension.finite(BODIES)) {
         return;
      }
      float foot = z.getZ() * 2.44949F, blast = (from.z - z.getZ()) * 2.44949F + 0.2F;
      float[] out = new float[LimbCut.PARTS * 2];
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         float x = BODIES[p * 7] - BODIES[0] + z.getX() - from.x, y = BODIES[p * 7 + 2] - BODIES[2] + z.getY() - from.y, flat = (float)Math.hypot(x, y);
         out[p * 2] = x / Math.max(0.05F, flat);
         out[p * 2 + 1] = y / Math.max(0.05F, flat);
         FORCE[p] = LimbCut.blast(power, flat, BODIES[p * 7 + 1] - foot - blast);
         LUCK[p] = 0.35F + RANDOM.nextFloat() * 1.45F;
      }
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      int off = LimbCut.blown(FORCE, LUCK, s == null ? 0 : s.mask, pct(z), Config.RAGDOLL_HALVES);
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(String.format(java.util.Locale.ROOT, "ragdollLimbs: blast power=%.0f far=%.2f torn=%d parts=%d id=%d", power, far, off, Integer.bitCount(off), rc.getID()));
      }
      if (off == 0) {
         return;
      }
      LimbCut.State held = state(player);
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         float v = 3.5F + 3F * Math.min(1F, FORCE[p]) + RANDOM.nextFloat() * 2F, a = (RANDOM.nextFloat() - 0.5F) * 0.9F, cos = (float)Math.cos(a), sin = (float)Math.sin(a);
         held.laterFly[p * 3] = (out[p * 2] * cos - out[p * 2 + 1] * sin) * v;
         held.laterFly[p * 3 + 1] = 2.5F + RANDOM.nextFloat() * 2.5F;
         held.laterFly[p * 3 + 2] = (out[p * 2] * sin + out[p * 2 + 1] * cos) * v;
      }
      if (busy()) { // a crowd in one blast: the rest of the bodies lose their parts in the next frames, a few milliseconds' worth a frame
         held.later = off;
         return;
      }
      off = tear(rc, z, player, off, false);
      blasts += Integer.bitCount(off);
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if ((off >> p & 1) != 0) {
            shove(rc, p, held.laterFly[p * 3], held.laterFly[p * 3 + 1], held.laterFly[p * 3 + 2], 0F, 0F, 0F);
         }
      }
   }

   private static void car(RagdollController rc, IsoZombie z, AnimationPlayer player, Body b) {
      var data = rc.getRagdollStateData();
      BaseVehicle v = data.lastCollidedVehicle;
      if (b.car || v == null) {
         return;
      }
      b.sinceCar += zombie.GameTime.getInstance().getTimeDelta();
      if (data.isContactingVehicle) {
         b.sinceCar = 0F;
         b.kmh = Math.max(b.kmh, Math.abs(v.getCurrentSpeedKmHour()));
      } else if (b.sinceCar > 1F) {
         b.car = true;
         return;
      }
      int n = LimbCut.car(b.kmh, pct(z));
      if (n == 0) {
         return;
      }
      b.car = true;
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info("ragdollLimbs: car kmh=" + b.kmh + " parts=" + n + " id=" + rc.getID());
      }
      for (int i = 0; i < n; i++) {
         int p = nearest(rc, z, player, v.getX(), v.getY(), 0.4F, true);
         if (p == 0 || tear(rc, z, player, 1 << p, false) == 0) {
            return;
         }
         cars++;
         float dx = z.getX() - v.getX(), dy = z.getY() - v.getY(), l = Math.max(0.2F, (float)Math.hypot(dx, dy)), w = Math.min(8F, b.kmh / 3.6F * 0.35F);
         shove(rc, p, dx / l * w, 2.5F + RANDOM.nextFloat() * 1.5F, dy / l * w, 0F, 0F, 0F);
      }
   }

   /** The limb nearest to a place on the map, {@code up} m over the character's feet; {@code low}: a car, the legs first. */
   private static int nearest(RagdollController rc, IsoZombie z, AnimationPlayer player, float x, float y, float up, boolean low) {
      Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES);
      if (!RagdollTension.finite(BODIES)) {
         return 0;
      }
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      int best = 0;
      float least = Float.MAX_VALUE;
      for (int p = LimbCut.HEAD; p < LimbCut.PARTS; p++) {
         if (!LimbCut.may(s == null ? 0 : s.mask, p)) {
            continue;
         }
         float dx = BODIES[p * 7] - BODIES[0] + z.getX() - x, dy = BODIES[p * 7 + 2] - BODIES[2] + z.getY() - y, dz = BODIES[p * 7 + 1] - z.getZ() * 2.44949F - up;
         float f = (dx * dx + dy * dy + dz * dz) * (low && (p < 3 || p > 6) ? 3F : 1F) * (0.7F + 0.6F * RANDOM.nextFloat());
         if (f < least) {
            least = f;
            best = p;
         }
      }
      return best;
   }

   /** Speed {@code vx, vy, vz} m/s for a part that has come off (y up) and what hangs on it, less the push it is getting anyway. */
   private static void shove(RagdollController rc, int part, float vx, float vy, float vz, float jx, float jy, float jz) {
      if (part == LimbCut.WAIST) {
         halves(rc, vx, vy, vz, null);
         return;
      }
      int id = rc.getID(), child = LimbCut.sibling(part) > part ? LimbCut.sibling(part) : 0;
      float m = RagdollSolid.MASS[part] / 0.0143F;
      float[] r = new float[3];
      for (int i = 0; i < 3; i++) {
         r[i] = (RANDOM.nextFloat() - 0.5F) * 0.16F;
      }
      RagdollTension.push(id, part, vx * m, vy * m, vz * m, r[0], r[1], r[2]);
      if (jx != 0F || jy != 0F || jz != 0F) {
         RagdollTension.push(id, part, -jx, -jy, -jz, 0F, 0F, 0F);
         int up = PARENT[part];
         float n = (float)Math.sqrt(jx * jx + jy * jy + jz * jz), k = Math.min(0.3F, 2.5F * RagdollSolid.MASS[up] / 0.0143F / Math.max(1F, n)); // the body feels some of it
         RagdollTension.push(id, up, jx * k, jy * k, jz * k, 0F, 0F, 0F);
      }
      if (child != 0) {
         m = RagdollSolid.MASS[child] / 0.0143F;
         RagdollTension.push(id, child, vx * m, vy * m, vz * m, 0F, 0F, 0F);
      }
   }

   /**
    * The body in two ({@code ragdollHalves}): the upper half goes over backwards at {@code vx, vy, vz} m/s, head first, and the knees of the legs give (without the
    * weight on them they would stand for a second). {@code pushed}: what the parts are getting anyway in this update, 3 floats each, taken back; the legs keep a third.
    */
   private static void halves(RagdollController rc, float vx, float vy, float vz, float[] pushed) {
      int id = rc.getID();
      Bullet.simulateRagdollWithRigidBodyOutput(id, SKELETON, BODIES); // before the pushes: reading cuts speeds down
      if (RagdollTension.finite(BODIES)) {
         java.util.Arrays.fill(SCRATCH, 0F);
         RagdollBlow.knees(BODIES, 0F, SCRATCH);
         for (int p : new int[] {0, 3, 4, 5, 6}) {
            RagdollTension.push(id, p, SCRATCH[p * 3], SCRATCH[p * 3 + 1], SCRATCH[p * 3 + 2], 0F, 0F, 0F);
         }
      }
      for (int p = 0; p < LimbCut.PARTS; p++) {
         boolean upper = p == LimbCut.WAIST || (LimbCut.UPPER >> p & 1) != 0;
         float m = RagdollSolid.MASS[p] / 0.0143F, lean = p == LimbCut.HEAD ? 1.7F : p == LimbCut.WAIST ? 0.9F : 1.2F, back = pushed == null ? 0F : upper ? 1F : 0.67F;
         float x = upper ? vx * m * lean : 0F, y = upper ? vy * m : 0F, z = upper ? vz * m * lean : 0F;
         if (back > 0F) {
            x -= pushed[p * 3] * back;
            y -= pushed[p * 3 + 1] * back;
            z -= pushed[p * 3 + 2] * back;
         }
         if (x != 0F || y != 0F || z != 0F) {
            RagdollTension.push(id, p, x, y, z, 0F, 0F, 0F);
         }
      }
   }

   private static float[] part(int p) {
      int o = p * 7;
      return LimbCut.matrix(BODIES[o], BODIES[o + 1], BODIES[o + 2], BODIES[o + 3], BODIES[o + 4], BODIES[o + 5], BODIES[o + 6]);
   }

   private static int tearFrame = -1, bits;
   private static long held;
   /** What the cuts of one frame may take before the rest of a blast waits for the next ones. */
   private static final long BUDGET_NS = 2_000_000L;

   private static boolean busy() {
      return tearFrame == zombie.iso.IsoCamera.frameState.frameCount && nsFrame >= BUDGET_NS;
   }
   private static long nsTear, nsMess, nsFrame, nsFrameMost, bodies;

   /** Limbs off a body that is in the simulation, a bit each; what came off. */
   private static int tear(RagdollController rc, IsoZombie z, AnimationPlayer player, int parts, boolean clean) {
      long t0 = System.nanoTime();
      LimbCut.State s = state(player);
      int off = 0;
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if ((parts >> p & 1) == 0 || !LimbCut.may(s.mask, p) || !LimbDraw.fits(player, p) || p == LimbCut.HEAD && !head(rc, z, player, s)) {
            continue;
         }
         Bullet.detachConstraint(rc.getID(), p - 1);
         s.sat[p] = null; // taken with the next pose
         s.at[p] = LimbCut.one();
         s.shown[p] = LimbCut.one();
         s.last[p] = s.before[p] = null;
         s.mask |= 1 << p;
         off |= 1 << p;
         cuts++;
      }
      int frame = zombie.iso.IsoCamera.frameState.frameCount;
      if (frame != tearFrame) {
         tearFrame = frame;
         nsFrame = 0;
         bits = 0;
      }
      if (off != 0) {
         LimbDraw.textures();
         z.getModData().rawset(KEY, (double)s.mask);
         long m0 = System.nanoTime();
         mess(z, s, off, clean);
         nsMess += System.nanoTime() - m0;
         Log.info("ragdollLimbs: parts " + Integer.toBinaryString(off) + " off id=" + rc.getID() + " lost=" + Integer.bitCount(s.mask));
      }
      long t = System.nanoTime() - t0;
      bodies += off != 0 ? 1 : 0;
      nsTear += t;
      nsFrame += t;
      nsFrameMost = Math.max(nsFrameMost, nsFrame);
      return off;
   }

   private static final BloodBodyPartType[][] BLOODY = {null, {BloodBodyPartType.Torso_Lower, BloodBodyPartType.Torso_Upper, BloodBodyPartType.Back, BloodBodyPartType.Groin}, {BloodBodyPartType.Head, BloodBodyPartType.Neck, BloodBodyPartType.Torso_Upper, BloodBodyPartType.Back},
         {BloodBodyPartType.UpperLeg_L, BloodBodyPartType.Groin}, {BloodBodyPartType.UpperLeg_L, BloodBodyPartType.LowerLeg_L}, {BloodBodyPartType.UpperLeg_R, BloodBodyPartType.Groin},
         {BloodBodyPartType.UpperLeg_R, BloodBodyPartType.LowerLeg_R}, {BloodBodyPartType.UpperArm_L, BloodBodyPartType.Torso_Upper}, {BloodBodyPartType.UpperArm_L, BloodBodyPartType.ForeArm_L},
         {BloodBodyPartType.UpperArm_R, BloodBodyPartType.Torso_Upper}, {BloodBodyPartType.UpperArm_R, BloodBodyPartType.ForeArm_R}};

   /** Blood on the body and its clothes round the wounds, on the ground, pieces of flesh: all the game's own. Many bodies in one frame share the pieces and the noise. */
   private static void mess(IsoZombie z, LimbCut.State s, int parts, boolean clean) {
      HumanVisual body = z.getHumanVisual();
      ItemVisuals worn = new ItemVisuals();
      z.getItemVisuals(worn);
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if ((parts >> p & 1) == 0) {
            continue;
         }
         for (BloodBodyPartType b : BLOODY[p]) {
            body.setBlood(b, 1F);
            for (int i = 0; i < worn.size(); i++) {
               ItemVisual v = (ItemVisual)worn.get(i);
               v.setBlood(b, Math.max(v.getBlood(b), 0.85F));
            }
         }
         float h = p == LimbCut.HEAD ? 0.55F : p > 6 ? 0.45F : p == LimbCut.WAIST ? 0.38F : p == 3 || p == 5 ? 0.3F : 0.15F;
         for (int i = 0, n = clean ? p == LimbCut.WAIST ? 6 : 3 : p == LimbCut.WAIST ? 12 : Integer.bitCount(parts) > 1 ? 4 : 6; i < n && bits < 48; i++, bits++) {
            new IsoZombieGiblets(i % 3 == 0 ? IsoZombieGiblets.GibletType.B : IsoZombieGiblets.GibletType.A, z.getCell(), z.getX(), z.getY(), z.getZ() + h, (RANDOM.nextFloat() - 0.5F) * 0.7F, (RANDOM.nextFloat() - 0.5F) * 0.7F);
         }
      }
      z.resetModelNextFrame();
      s.look = new LimbGround.Look(z, body, worn);
      z.splatBloodFloorBig();
      if (tearSounds != tearFrame) { // one a frame
         tearSounds = tearFrame;
         z.getEmitter().playSoundImpl(clean ? "HeadSlice" : "HeadSmash", z);
      }
   }

   private static int tearSounds = -2;

   /**
    * The library leaves the head's bone on the neck, only its body flies: the bone's place comes from the body's, as it sat on it when it was cut. T = to x (head seen
    * from the spine) x from.
    */
   private static boolean head(RagdollController rc, IsoZombie z, AnimationPlayer player, LimbCut.State s) {
      SkeletonBone[] all = SkeletonBone.all();
      int[] parent = new int[all.length];
      var skeleton = player.getSkeletonBoneHierarchy();
      for (int b = 0; b < all.length; b++) {
         SkinningBone bone = skeleton == null ? null : skeleton.getBone(all[b]);
         parent[b] = -1;
         for (int q = 0; bone != null && bone.parent != null && q < all.length; q++) {
            SkinningBone o = skeleton.getBone(all[q]);
            parent[b] = o != null && o.index == bone.parent.index ? q : parent[b];
         }
      }
      float yaw = z.getAnimAngleRadians(), x = z.getX(), y = z.getZ() * 2.44949F, gz = z.getY();
      Bullet.updateRagdoll(rc.getID(), x, y, gz, 0F, (float)Math.sin(-yaw / 2), 0F, (float)Math.cos(-yaw / 2)); // as the game does before its own read
      Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES);
      if (!RagdollTension.finite(BODIES) || !RagdollTension.finite(SKELETON)) {
         return false;
      }
      float[] world = new float[245];
      RagdollPose.world(parent, SKELETON, x, y, gz, yaw, world);
      int n = SkeletonBone.Bip01_Neck.ordinal() * 7, h = SkeletonBone.Bip01_Head.ordinal() * 7;
      float[] neck = LimbCut.matrix(world[n], world[n + 1], world[n + 2], world[n + 3], world[n + 4], world[n + 5], world[n + 6]), spine = part(1), head = part(LimbCut.HEAD);
      float ox = WorldSimulation.instance.offsetX, oy = WorldSimulation.instance.offsetY; // the bodies are away from the map by the world's corner, one way or the other
      float sign = Math.abs(spine[3] + ox - neck[3]) < Math.abs(spine[3] - ox - neck[3]) || Math.abs(spine[11] + oy - neck[11]) < Math.abs(spine[11] - oy - neck[11]) ? 1F : -1F;
      spine[3] += sign * ox;
      head[3] += sign * ox;
      spine[11] += sign * oy;
      head[11] += sign * oy;
      float far = (float)Math.sqrt((spine[3] - neck[3]) * (spine[3] - neck[3]) + (spine[7] - neck[7]) * (spine[7] - neck[7]) + (spine[11] - neck[11]) * (spine[11] - neck[11]));
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info("ragdollLimbs: neck " + far + " m from the spine's body, id=" + rc.getID());
      }
      if (!(far < 1.2F)) {
         return false;
      }
      float[] seen = LimbCut.mul(LimbCut.inverse(spine), neck, new float[12]); // the neck on the spine's body
      float[] own = LimbCut.matrix(SKELETON[h], SKELETON[h + 1], SKELETON[h + 2], SKELETON[h + 3], SKELETON[h + 4], SKELETON[h + 5], SKELETON[h + 6]);
      s.headTo = LimbCut.inverse(seen);
      s.headFrom = LimbCut.mul(LimbCut.inverse(LimbCut.mul(LimbCut.inverse(spine), head, new float[12])), LimbCut.mul(seen, own, new float[12]), new float[12]);
      s.headAt = null;
      return true;
   }

   /** AnimationPlayer, after the controller has put the simulated pose into its clip: what is off goes back on the body, and where it really is, beside it. */
   static void after(RagdollController rc) {
      IsoGameCharacter c = rc.getGameCharacterObject();
      AnimationPlayer player = c == null ? null : c.getAnimationPlayer();
      LimbCut.State s = player == null ? null : (LimbCut.State)player.pzoptCut;
      if (s == null || s.mask == 0) {
         return;
      }
      long t0 = System.nanoTime();
      AnimationClip clip = player.getRagdollSimulationAnimationClip();
      for (int p = LimbCut.FIRST; clip != null && p < LimbCut.PARTS; p++) {
         if (!s.flies(p)) {
            continue;
         }
         int bone = player.getSkinningBoneIndex(LimbCut.BONE[p], -1);
         if (bone < 0) {
            continue;
         }
         frames = clip.getKeyframesForBone(bone, frames);
         Keyframe k = frames[1];
         float[] now = {k.position.x, k.position.y, k.position.z, k.rotation.x, k.rotation.y, k.rotation.z, k.rotation.w};
         if (s.sat[p] == null) {
            s.sat[p] = now;
         } else if (p != LimbCut.HEAD && java.util.Arrays.equals(now, s.sat[p])) { // no new pose: this is the one put there the last time
            continue;
         }
         float[] a = s.sat[p], t = p != LimbCut.HEAD ? LimbCut.matrix(now[0], now[1], now[2], now[3], now[4], now[5], now[6]) : s.headAt == null ? null : s.headAt.clone();
         if (t != null) {
            if (p == LimbCut.HEAD) { // the library's units
               t[3] /= -1.5F;
               t[7] /= -1.5F;
               t[11] /= -1.5F;
            }
            s.at[p] = LimbCut.mul(t, LimbCut.inverse(LimbCut.matrix(a[0], a[1], a[2], a[3], a[4], a[5], a[6])), new float[12]);
            s.shown[p] = s.at[p];
            s.headAt = p == LimbCut.HEAD ? null : s.headAt;
         }
         for (int f = 0; f < 2; f++) {
            frames[f].position.set(a[0], a[1], a[2]);
            frames[f].rotation.set(a[3], a[4], a[5], a[6]);
         }
      }
      nsPose += System.nanoTime() - t0;
   }

   /** RagdollRide: {@code first} = the first frame of a new step; the limbs {@code part} of the way between the two last ones. */
   static void show(AnimationPlayer player, boolean first, float part) {
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      if (s == null || s.mask == 0) {
         return;
      }
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if (!s.flies(p)) {
            continue;
         }
         if (first) {
            s.before[p] = s.last[p];
            s.last[p] = s.at[p];
         }
         s.shown[p] = part >= 1F || s.before[p] == null ? s.at[p] : LimbCut.blend(s.before[p], s.last[p], part, new float[12]);
      }
   }

   static void unshow(AnimationPlayer player) {
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      for (int p = LimbCut.FIRST; s != null && p < LimbCut.PARTS; p++) {
         if (s.flies(p)) {
            s.shown[p] = s.at[p];
         }
      }
   }

   /** IsoZombie.hitConsequences, the blow is dealt: a heavy blade that kills with a critical hit takes a head or an arm; ragdollHalves: it, a pickaxe or a sledgehammer may go through the waist. */
   public static void hit(IsoZombie z, HandWeapon w, IsoGameCharacter by) {
      if (!on() || w == null || by == null || w.isRanged() || !z.isDead() || !by.isCriticalHit() || !z.hasAnimationPlayer() || !z.canRagdoll()) {
         return;
      }
      boolean edge = w.isOfWeaponCategory(WeaponCategory.AXE) || w.isOfWeaponCategory(WeaponCategory.LONG_BLADE), pick = w.hasTag(zombie.scripting.objects.ItemTag.PICK_AXE);
      int kind = edge ? LimbCut.EDGE : w.isOfWeaponCategory(WeaponCategory.BLUNT) ? LimbCut.BLUNT : LimbCut.NONE;
      float half = Config.RAGDOLL_HALVES && !z.isOnFloor() ? LimbCut.halves(kind, w.getMaxDamage(), w.getWeight(), w.isTwoHandWeapon(), pct(z)) : 0F; // one on the ground is struck from above
      boolean through = half > 0F && RANDOM.nextFloat() < half;
      if (!through && !heavyBlade(w, pct(z))) {
         return;
      }
      AnimationPlayer player = z.getAnimationPlayer();
      if (player.getRagdollController() != null || !LimbDraw.fits(player, LimbCut.HEAD)) {
         return;
      }
      LimbCut.State s = state(player);
      int h = (z.getPersistentOutfitID() * 0x9E3779B9) >>> 30, p = h < 2 ? LimbCut.HEAD : h == 2 ? 7 : 9;
      if (s.mask == 0) {
         s.wish = through ? LimbCut.WAIST : p;
         s.wishCrush = through && (pick || kind == LimbCut.BLUNT);
         s.wishBack = (float)Math.atan2(z.getY() - by.getY(), z.getX() - by.getX());
         s.wishAngle = s.wishBack + (h % 2 == 0 ? 0.9F : -0.9F);
      }
   }

   private static boolean heavyBlade(HandWeapon w, float pct) {
      return (w.isOfWeaponCategory(WeaponCategory.AXE) || w.isOfWeaponCategory(WeaponCategory.LONG_BLADE)) && w.getMaxDamage() * 100F >= 1.9F * pct; // an axe (2.0) does it to about every other body
   }

   /** IsoGameCharacter.usePhysicHitReaction: a zombie that is about to lose a limb to a blade falls as a ragdoll. Pure. */
   public static boolean wantsFall(IsoGameCharacter c) {
      return Config.RAGDOLL_LIMBS && c instanceof IsoZombie && c.hasAnimationPlayer() && c.getAnimationPlayer().pzoptCut instanceof LimbCut.State s && s.wish != 0 && c.isDead() && c.canRagdoll();
   }

   /** Where a character's render data is made: whether the one this player animates was cut before (a corpse that is dragged, a body out of a save). */
   public static void ask(AnimationPlayer player, IsoGameCharacter c) {
      if (player == null || player.pzoptCutAsked || c == null) {
         return;
      }
      player.pzoptCutAsked = true;
      if (player.pzoptCut == null && Config.RAGDOLL_LIMBS && c instanceof IsoZombie && c.hasModData()) {
         player.pzoptCut = still(mask(c.getModData()), 0, null);
      }
   }

   static int mask(se.krka.kahlua.vm.KahluaTable t) {
      return t != null && t.rawget(KEY) instanceof Double d ? d.intValue() & (1 << LimbCut.PARTS) - 1 & -(1 << LimbCut.FIRST) : 0;
   }

   /** DeadBodyAtlas: the parts a corpse has lost, 0 with the setting off. */
   public static int mask(zombie.iso.IsoObject body) {
      return Config.RAGDOLL_LIMBS && body != null && body.hasModData() ? mask(body.getModData()) : 0;
   }

   /** A body that lost its limbs earlier: they are not with it. */
   public static LimbCut.State still(int mask, int lone, java.util.Map<String, float[]> bones) {
      if (mask == 0 && lone == 0) {
         return null;
      }
      LimbDraw.textures();
      LimbCut.State s = new LimbCut.State();
      s.mask = mask;
      s.lone = lone;
      s.bones = bones;
      return s;
   }

   /** IsoGameCharacter.removeFromWorld, also when it becomes a corpse: its limbs stay where they lie. */
   public static void leave(IsoGameCharacter c, AnimationPlayer player) {
      LimbCut.State s = (LimbCut.State)player.pzoptCut;
      if (s == null || s.mask == 0 || s.look == null || !c.isDead()) {
         return;
      }
      for (int p = LimbCut.FIRST; p < LimbCut.PARTS; p++) {
         if (s.flies(p)) {
            LimbGround.lay(c, player, s, p);
            s.shown[p] = null;
         }
      }
   }

   static String stats() {
      return " cuts=" + cuts + " shots=" + shots + " blasts=" + blasts + " cars=" + cars + " blades=" + blades + " pose_ms=" + nsPose / 1000000F + " torn_bodies=" + bodies + " held=" + held + " tear_ms=" + nsTear / 1000000F + " mess_ms=" + nsMess / 1000000F + " tear_frame_max_ms=" + nsFrameMost / 1000000F + LimbGround.stats() + LimbDraw.stats();
   }
}
