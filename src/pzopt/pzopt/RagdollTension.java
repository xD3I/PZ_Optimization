package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Random;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.RagdollBuilder;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.Bullet;
import zombie.core.physics.RagdollBodyPart;
import zombie.core.physics.RagdollController;
import zombie.core.physics.WorldSimulation;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.Vector3;
import zombie.scripting.objects.PhysicsHitReactionScript;
import zombie.scripting.objects.RagdollBodyPartInfo;
import zombie.scripting.objects.RagdollConstraint;
import zombie.scripting.objects.RagdollScript;

/**
 * {@code ragdollJoints}: uploads {@link RagdollJoints} in place of the game's joint table. {@code ragdollMuscles}: the game's side of {@link RagdollMuscles}. Knows the live ragdolls, reads their bodies before every physics
 * step and hands the joints' angular impulses to the library as pairs of opposite impulses; after a shot the limbs the bullet
 * did not touch are thrown as well. {@code ragdollStairs}: the same for {@link RagdollStairs}, plus which falls become ragdolls there ({@link #wantsStairs}). Game thread only, like every ragdoll call; nothing here touches the game's random numbers
 * or what a hit does.
 */
public final class RagdollTension {
   private RagdollTension() {
   }

   private static final Random RANDOM = new Random();

   private static final class Live {
      final RagdollController controller;
      final RagdollMuscles.State state = new RagdollMuscles.State();
      boolean pending;
      float dx, dy, dz, speed;
      int part;
      boolean placed;         // ragdollSolid has looked at its start
      boolean hit;            // the game has put a hit on it since the last step: no read before the next one
      boolean fresh;          // the game has read it since the last step: one more read costs it nothing
      float unread;           // s of steps since the last read
      final float[] rest = new float[RagdollMuscles.PARTS * 3]; // ragdollSettle: the bodies at the last look
      float sinceLook;
      int still;
      boolean settled;
      final RagdollRide ride = new RagdollRide();
      final RagdollLimbs.Body limbs = new RagdollLimbs.Body();
      final RagdollStairs.State stairs = new RagdollStairs.State();
      final float[] dice = {RANDOM.nextFloat(), RANDOM.nextFloat()};
      boolean shot;              // a shot or an explosion has put its impulse on the body
      int dynamics;              // what the library has for it, RagdollStairs.STOCK ..
      float z = Float.NaN;       // the character's own height, see follow
      RagdollMelee.Blow felled;  // ragdollMelee: the blow it falls from
      RagdollMelee.Blow blow;    // ... one its bodies have not got yet
      float age;                 // s of game time since it started
      boolean down;              // ... it has come to lie
      boolean thud;              // ... and was heard
      final RagdollHeap.Lying heap = new RagdollHeap.Lying(); // ragdollPile
      final AnimationPlayer player;

      Live(RagdollController controller, AnimationPlayer player) {
         this.controller = controller;
         this.player = player;
      }
   }

   private static final ArrayList<Live> LIVE = new ArrayList<>();
   private static final IdentityHashMap<RagdollController, Live> BY_CONTROLLER = new IdentityHashMap<>();
   private static final float[] SKELETON = new float[245];
   private static final float[] BODIES = new float[RagdollMuscles.PARTS * 7];
   private static final float[] SPIN = new float[RagdollMuscles.PARTS * 3];
   private static final float[] IMPULSE = new float[6];
   private static final float[] DICE = new float[4];
   private static final float[] SPREAD = new float[RagdollMuscles.PARTS * 3];
   private static final float LOOK_S = 0.1F;   // ragdollSettle: s between two looks at a body
   private static final float STILL_M = 0.015F; // m a part may move in all the looks together (a float resolves 8 mm at the map's coordinates)
   private static final float STILL_GROUND_M = 0.05F; // ... one that lies on the ground already
   private static final int STILL_LOOKS = 3;
   // ragdollMelee, once the game's own fall would be over: a corpse after 1.3 s (median) to 2.4 s instead of 1.6 to 4.6 (tools/ragdollrig/Loot.java), the game's clips take 1.1 to 1.5
   private static final float FELLED_M = 0.03F, FELLED_GROUND_M = 0.08F;
   private static final int FELLED_LOOKS = 2;
   private static final float ARM = 0.1F; // m, lever of an impulse pair
   private static final float KICK = 6F;  // rad/s a rifle round gives a limb it did not hit
   private static final Vector3 HEAD = new Vector3(), PELVIS = new Vector3(), LEFT = new Vector3(), RIGHT = new Vector3();
   private static RagdollMuscles muscles;
   private static boolean fitted;      // the joint table the library has now
   private static float[] gameJoints;  // the scripts' table, RagdollMuscles.JOINT_FLOATS a joint, in joint order
   private static long stairFalls, stairPushes, stairSettled, spreads, moves, settles, ragdolls, steps, reads, kicks, uploads, ns, nsRead, nsMaths;

   private static boolean solid() {
      return Config.RAGDOLL_SOLID && Overrides.enabled();
   }

   private static boolean muscles() {
      return Config.RAGDOLL_MUSCLES && Overrides.enabled();
   }

   private static boolean stairs() {
      return Config.RAGDOLL_STAIRS && Overrides.enabled();
   }

   /**
    * {@code ragdollStairs}: a zombie that has been knocked down or killed on a flight of stairs and is still on its feet. Stock ragdolls only gunshots, explosions and cars;
    * IsoGameCharacter.usePhysicHitReaction answers yes for these as well, so the game's own action states take the ragdoll branch they already have. Whether a
    * ragdoll is possible at all stays the game's decision (canRagdoll: single player, its option, its limit; some transitions do not ask it themselves). Pure: frame workers evaluate the variable too.
    */
   public static boolean wantsStairs(IsoGameCharacter c) {
      return Config.RAGDOLL_STAIRS && c instanceof zombie.characters.IsoZombie z && (z.isKnockedDown() || z.isDead()) && !z.isOnFloor() && Overrides.enabled() && flightSquare(z) != null && z.canRagdoll();
   }

   static boolean onFlight(IsoGameCharacter c) {
      return flightSquare(c) != null;
   }

   private static Live live(RagdollController rc) {
      return BY_CONTROLLER.get(rc);
   }

   /** The melee blow a ragdoll falls from, null for every other one. */
   /** Spent on ragdolls since the start, ns (harness). */
   static long nanos() {
      return ns;
   }

   static RagdollMelee.Blow fellBy(RagdollController rc) {
      Live l = live(rc);
      return l == null ? null : l.felled;
   }

   /** ragdollMelee: one more blow on a ragdoll. A living one that lies still already is woken up for it. */
   static void struck(RagdollController rc, RagdollMelee.Blow b) {
      Live l = live(rc);
      if (l == null || !rc.isInitialized()) {
         return;
      }
      if (l.settled || !rc.getRagdollStateData().isSimulating) {
         if (b.dead) {
            return; // about to be a corpse
         }
         l.settled = false;
         rc.getRagdollStateData().isSimulating = true;
         rc.setActive(true);
      }
      l.still = 0;
      l.blow = b;
   }

   /** The stairs square a character is on (also just above its top step, where the landing ends). */
   private static IsoGridSquare flightSquare(IsoGameCharacter c) {
      IsoGridSquare sq = c.getCurrentSquare();
      if (sq == null || sq.HasStairs()) {
         return sq;
      }
      if (sq.getZ() > 0 && c.getZ() - sq.getZ() < 0.3F) {
         sq = sq.getCell().getGridSquare(sq.getX(), sq.getY(), sq.getZ() - 1);
         if (sq != null && sq.HasStairs()) {
            return sq;
         }
      }
      return null;
   }

   private static RagdollStairs.Flight flight(IsoGridSquare sq) {
      boolean north = sq.HasStairsNorth();
      IsoObjectType type = sq.getStairs();
      int index = type == IsoObjectType.stairsBN || type == IsoObjectType.stairsBW ? 0 : type == IsoObjectType.stairsMN || type == IsoObjectType.stairsMW ? 1 : 2;
      return RagdollStairs.flight(north, index, sq.getX() - WorldSimulation.instance.offsetX, sq.getY() - WorldSimulation.instance.offsetY, sq.getZ());
   }

   /** The flight a ragdoll is on now, its character follows the body; once on one, the fall is this setting's to the end. */
   private static void findFlight(Live l, IsoGameCharacter c) {
      if (!stairs() || !(c instanceof zombie.characters.IsoZombie)) {
         l.stairs.flight = null;
         return;
      }
      IsoGridSquare sq = flightSquare(c);
      l.stairs.flight = sq == null ? null : flight(sq);
      l.stairs.last = sq == null ? l.stairs.last : l.stairs.flight;
      if (sq != null && !l.stairs.stairs) {
         l.stairs.stairs = true;
         stairFalls++;
      }
   }

   private static final java.util.Set<String> KEEPS_REACTION = java.util.Set.of("bumped", "eatbody", "getdown", "grappled", "hitreaction", "hitreaction-hit"); // and every getup

   /**
    * IsoGameCharacter.hasHitReaction, for a blow that knocked a living zombie down on stairs: no. With one, its states wait for the standing hit clip to end before the fall
    * (the game's own knockeddown clips are for zombies that do not ragdoll, and it has no ragdoll branch for a melee reaction). Only in states that let a knocked down zombie fall without one.
    */
   public static boolean dropsReaction(IsoGameCharacter c) {
      if (!Config.RAGDOLL_STAIRS || c.isDead() || !wantsStairs(c)) {
         return false;
      }
      String state = c.getCurrentActionContextStateName();
      return state != null && !state.isEmpty() && !KEEPS_REACTION.contains(state) && !state.startsWith("getup");
   }

   /** Off = the game's own height for the character, for the harness to measure the difference (flag ragdoll_stairs_follow=false). */
   static boolean follows = true;

   /**
    * Keeps the character of a body on stairs at the height of the steps under it. The game moves it along with the pelvis, but rounds its height to a tenth of a level after every
    * frame's movement, so at high frame rates it never leaves the height it fell at: a body at the foot of the flight belonged to a character up in the air, which rose to that height
    * to get up, and left its corpse there. The pose is relative to the character and is taken from the library right after this, so the body itself does not move.
    */
   private static void follow(Live l, IsoGameCharacter c) {
      if (l.stairs.last == null || !follows) {
         return;
      }
      int level = Math.round(l.stairs.last.floor() / RagdollStairs.LEVEL);
      float z = c.getZ();
      IsoGridSquare sq = c.getCell().getGridSquare(c.getX(), c.getY(), level);
      if (sq != null && sq.HasStairs()) {
         z = sq.getApparentZ(c.getX() - sq.getX(), c.getY() - sq.getY());
      } else if (l.stairs.last.up(c.getX() - WorldSimulation.instance.offsetX, c.getY() - WorldSimulation.instance.offsetY) >= RagdollStairs.RUN) {
         return; // on the landing
      } else if (sq != null && sq.hasFloor()) {
         z = level;
      }
      float most = 4F * zombie.GameTime.getInstance().getTimeDelta(); // beside the flight it goes down as a body falls
      l.z = Float.isNaN(l.z) ? c.getZ() : l.z;
      l.z += Math.max(-most, Math.min(most, z - l.z));
      c.setZ(l.z);
   }

   /** AnimationPlayer.initRagdollController: the controller is bound to its character, its bodies are not in the world yet. */
   public static void created(AnimationPlayer player, RagdollController rc) {
      RagdollDrag.release(player); // one ragdoll a character
      if (LIVE.isEmpty() && RagdollDrag.active() == 0) {
         joints(Config.RAGDOLL_JOINTS || Config.RAGDOLL_STAIRS || Config.RAGDOLL_MELEE, Config.RAGDOLL_MUSCLES); // the library has one table for all ragdolls: no joint of the old table is in use
      }
      Live l = new Live(rc, player); // also with the setting off: it applies at once
      LIVE.add(l);
      BY_CONTROLLER.put(rc, l);
      ragdolls++;
      IsoGameCharacter c = player.getIsoGameCharacter();
      if (c != null) {
         l.felled = l.blow = RagdollMelee.take(c);
         if (l.felled != null && l.felled.held) { // ragdollMelee: it takes over from the game's fall clip, its time runs from the blow
            l.age = l.felled.since;
            l.thud = l.felled.heard;
         }
         findFlight(l, c);
         if (l.stairs.flight != null && (c.getBallisticsTarget() == null || c.getBallisticsTarget().getCombatDamageDataProcessed())) {
            c.setHitReaction(""); // a blow's clip: the ragdoll plays instead (the game clears it itself after a shot)
         }
      }
      RagdollTrace.created(player, rc);
   }

   private static long total; // steps of physics so far

   /** VehicleSmooth.beforeRender, {@code t} = its cars' place between the last two steps: the ragdolls at the same moment. */
   static void draw(float t) {
      for (int i = 0; i < LIVE.size(); i++) {
         Live l = LIVE.get(i);
         l.ride.draw(l.controller, total - 1 + (double)t);
      }
   }

   /** 0..1, how much this character's ragdoll moves with a car (harness). */
   static float riding(RagdollController rc) {
      Live l = BY_CONTROLLER.get(rc);
      return l == null ? 0F : l.ride.share;
   }

   /** AnimationPlayer.releaseRagdollController. */
   public static void released(RagdollController rc) {
      Live l = BY_CONTROLLER.remove(rc);
      if (l != null) {
         LIVE.remove(l);
         RagdollHeap.released(l.heap, rc.getGameCharacterObject());
      }
      RagdollTrace.released(rc);
   }

   /** AnimationPlayer, before the controller's update: remembers a shot the game is about to put on one body, and shares what that body cannot take. */
   public static void beforeUpdate(RagdollController rc) {
      Live l = BY_CONTROLLER.get(rc);
      if (l == null || !rc.isInitialized()) { // not in the world yet: the game keeps the hit for the next update
         return;
      }
      l.fresh = true;
      l.ride.look(rc);
      l.ride.read = total;
      l.ride.rootX = rc.getGameCharacterObject().getX();
      l.ride.rootY = rc.getGameCharacterObject().getY();
      l.state.ride = RagdollRide.FLY ? l.ride.share : 0F;
      RagdollLimbs.before(rc, l.limbs, l.state);
      boolean solid = solid();
      boolean force = RagdollForce.on();
      boolean stairs = stairs();
      IsoGameCharacter c = rc.getGameCharacterObject();
      l.age += zombie.GameTime.getInstance().getTimeDelta();
      if (l.felled != null && !l.down && c instanceof zombie.characters.IsoZombie z && "onground-ragdoll".equals(z.getCurrentActionContextStateName())) {
         l.down = true;
         if (!z.isDead()) {
            RagdollMelee.down(z, l.felled, l.age);
         }
      }
      boolean pile = RagdollHeap.on();
      if (!solid && !force && !muscles() && !Config.RAGDOLL_SETTLE && !stairs && !pile) {
         return;
      }
      if (stairs && c != null) {
         findFlight(l, c);
         follow(l, c);
      }
      if (pile && c != null) {
         RagdollHeap.follow(l.heap, c, stairs && follows && l.stairs.last != null, l.settled || !rc.getRagdollStateData().isSimulating);
      }
      BallisticsTarget t = c == null ? null : c.getBallisticsTarget();
      if (t == null || t.getCombatDamageDataProcessed()) {
         return;
      }
      BallisticsTarget.CombatDamageData d = t.getCombatDamageData();
      if (d == null || d.bodyPart == RagdollBodyPart.BODYPART_COUNT || d.handWeapon == null || d.target == null || d.attacker == null) {
         return;
      }
      float impulse, up; // as RagdollController.simulateHitReaction
      float x = d.attacker.getX(), y = d.attacker.getY(), z = d.attacker.getZ();
      if (d.handWeapon.getAmmoType() != null) {
         impulse = PhysicsHitReactionScript.getImpulse(d.bodyPart, d.handWeapon.getAmmoType());
         up = PhysicsHitReactionScript.getUpwardImpulse(d.bodyPart, d.handWeapon.getAmmoType());
      } else if (d.handWeapon.isExplosive()) {
         impulse = PhysicsHitReactionScript.getImpulse(d.bodyPart, d.handWeapon.getPhysicsObject());
         up = PhysicsHitReactionScript.getUpwardImpulse(d.bodyPart, d.handWeapon.getPhysicsObject());
         var from = new zombie.iso.Vector3(x, y, z);
         d.handWeapon.getAttackTargetSquare(from);
         x = from.x;
         y = from.y;
         z = from.z;
      } else {
         return;
      }
      l.hit = true;
      l.shot = true;
      RagdollForce.Hits hits = force ? t.pzoptHits() : null;
      boolean runs = false;
      boolean summed = hits != null && hits.count > 0 && d.handWeapon.getAmmoType() != null;
      if (summed) {
         float dx = d.target.getX() - x, dy = d.target.getY() - y, dz = d.target.getZ() - z, n = (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
         if (n > 1.0E-4F) {
            runs = RagdollRun.against(rc, hits);
            RagdollForce.instead(hits, d.bodyPart.ordinal(), dx / n * impulse, up, dy / n * impulse, SPIN, SPREAD);
            for (int p = 0; p < RagdollMuscles.PARTS; p++) {
               push(rc.getID(), p, SPREAD[p * 3], SPREAD[p * 3 + 1], SPREAD[p * 3 + 2], 0F, 0F, 0F);
            }
         }
         if (Config.DEV_RAGDOLL_SOLID) {
            Log.info("ragdollForce: " + d.handWeapon.getAmmoType() + " hits=" + hits.count + " force=" + Math.round(hits.total) + " game=" + impulse + " part=" + d.bodyPart + " id=" + rc.getID());
         }
         impulse = runs ? Math.min(50F, hits.total) : hits.total;
         hits.clear();
      } else if (solid) {
         float dx = d.target.getX() - x, dy = d.target.getY() - y, dz = d.target.getZ() - z, n = (float)Math.sqrt(dx * dx + dy * dy + dz * dz);
         if (n > 1.0E-4F && RagdollSolid.spread(d.bodyPart.ordinal(), dx / n * impulse, up, dy / n * impulse, RANDOM, SPREAD)) {
            for (int p = 0; p < RagdollMuscles.PARTS; p++) {
               push(rc.getID(), p, SPREAD[p * 3], SPREAD[p * 3 + 1], SPREAD[p * 3 + 2], 0F, 0F, 0F);
            }
            spreads++;
            if (Config.DEV_RAGDOLL_SOLID) {
               Log.info("ragdollSolid: spread " + impulse + " up " + up + " on " + d.bodyPart + " id=" + rc.getID());
            }
         }
      }
      Vector3f v = new Vector3f(d.target.getX() - x, 0F, d.target.getY() - y);
      if (!muscles() && !l.stairs.stairs || v.lengthSquared() < 1.0E-4F || !(impulse > 0F)) {
         return;
      }
      v.normalize();
      l.dx = v.x;
      l.dy = v.y;
      l.dz = v.z;
      l.part = d.bodyPart.ordinal();
      l.speed = KICK * Math.min(2.5F, impulse / (summed ? 50F : 30F));
      l.pending = true;
   }

   /** AnimationPlayer, after the controller's update: the bodies may have entered the world in it, not stepped yet. */
   public static void afterUpdate(RagdollController rc) {
      if (!rc.isInitialized()) {
         return;
      }
      RagdollLimbs.after(rc);
      Live l = BY_CONTROLLER.get(rc);
      if (l == null || l.placed) {
         return;
      }
      l.placed = true;
      if (solid()) {
         clear(rc);
      }
      l.hit |= RagdollRun.start(rc); // as a hit: no read before the next step
   }

   /** Moves a ragdoll that starts with a part past a wall beside it back to the side its character stands on. */
   private static void clear(RagdollController rc) {
      IsoGameCharacter c = rc.getGameCharacterObject();
      IsoGridSquare here = c == null ? null : c.getCurrentSquare();
      var world = zombie.core.physics.WorldSimulation.instance;
      if (here == null || world == null || c.getVehicle() != null) {
         return;
      }
      Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES);
      if (!finite(BODIES)) {
         return;
      }
      float cx = c.getX(), cy = c.getY(), mx = 0F, my = 0F;
      int sx = here.getX(), sy = here.getY(), sz = here.getZ();
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         float x = BODIES[p * 7] + world.offsetX, y = BODIES[p * 7 + 2] + world.offsetY; // the bodies sit at the map place minus the world corner (IsoChunk: getX() - offsetX)
         float rx = RagdollSolid.reach(BODIES, p, 0), ry = RagdollSolid.reach(BODIES, p, 2);
         int row = within((int)Math.floor(y), sy), column = within((int)Math.floor(x), sx);
         if (wall(sx, row, sz, false)) { // the square's west edge
            mx = further(mx, RagdollSolid.shift(sx, cx, x, rx));
         }
         if (wall(sx + 1, row, sz, false)) {
            mx = further(mx, RagdollSolid.shift(sx + 1, cx, x, rx));
         }
         if (wall(column, sy, sz, true)) {
            my = further(my, RagdollSolid.shift(sy, cy, y, ry));
         }
         if (wall(column, sy + 1, sz, true)) {
            my = further(my, RagdollSolid.shift(sy + 1, cy, y, ry));
         }
      }
      float nx = cx + mx, ny = cy + my;
      if (mx == 0F && my == 0F) {
         return;
      }
      if ((int)Math.floor(nx) != sx || (int)Math.floor(ny) != sy) { // only into a square it could have walked to
         IsoGridSquare g = IsoWorld.instance.currentCell.getGridSquare((int)Math.floor(nx), (int)Math.floor(ny), sz);
         if (g == null || g != here && here.isBlockedTo(g) || !g.isFree(false)) {
            return;
         }
      }
      boolean physics = c.usePhysicHitReaction();
      c.setX(nx);
      c.setY(ny);
      c.setNextX(nx);
      c.setNextY(ny);
      rc.reinitialize(); // out of the world and in again: the library keeps the old place when a body is only moved
      c.setUsePhysicHitReaction(physics);
      moves++;
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(String.format(java.util.Locale.ROOT, "ragdollSolid: start moved %.2f,%.2f at %.2f,%.2f id=%d", mx, my, cx, cy, rc.getID()));
      }
   }

   /** The row or column of a part, at most one past the character's own: the parts of one body reach no further. */
   private static int within(int v, int own) {
      return Math.max(own - 1, Math.min(own + 1, v));
   }

   private static float further(float a, float b) {
      return Math.abs(b) > Math.abs(a) ? b : a;
   }

   /** Whether the library has a wall on this square's north or west edge (IsoChunk.calcPhysics; a closed door too, which it leaves out beside a ragdoll). */
   private static boolean wall(int x, int y, int z, boolean north) {
      IsoGridSquare g = IsoWorld.instance.currentCell.getGridSquare(x, y, z);
      if (g == null) {
         return false;
      }
      var p = g.getProperties();
      return north ? p.has(IsoFlagType.collideN) || p.has(IsoFlagType.windowN) || p.has(IsoFlagType.DoorWallN) && p.has(IsoFlagType.doorN) && !p.has(IsoFlagType.open)
            : p.has(IsoFlagType.collideW) || p.has(IsoFlagType.windowW) || p.has(IsoFlagType.DoorWallW) && p.has(IsoFlagType.doorW) && !p.has(IsoFlagType.open);
   }

   /**
    * {@code ragdollSettle}: ends the simulation of a dead character whose bodies all stay where they are, as the controller does after its timers
    * (RagdollController.updateSimulationTimeout); the next state turns it into the corpse. {@code ragdollStairs}: every body that tumbled, dead or alive.
    */
   private static void settle(Live l, float dt) {
      RagdollController rc = l.controller;
      if (l.settled || (l.sinceLook += dt) < LOOK_S) {
         return;
      }
      l.sinceLook = 0F;
      var data = rc.getRagdollStateData();
      boolean awake = Bullet.getRagdollSimulationState(rc.getID()) == 1;
      boolean tumbled = stairs() && l.stairs.stairs && (!awake || l.stairs.still >= RagdollStairs.settleAfter); // ragdollStairs: the living too, they lay for up to 15 s
      tumbled |= l.felled != null; // ragdollMelee: as soon as the game's fall clip would be over
      if (!tumbled && !(Config.RAGDOLL_SETTLE && rc.getGameCharacterObject().isDead()) || !data.isSimulating || !data.isCalculated) {
         return;
      }
      if (awake) {
         Bullet.simulateRagdollWithRigidBodyOutput(rc.getID(), SKELETON, BODIES);
         boolean over = l.felled != null && l.age > l.felled.stock - FELLED_LOOKS * LOOK_S;
         if (RagdollSolid.moved(l.rest, BODIES, over ? FELLED_M : STILL_M, over ? FELLED_GROUND_M : STILL_GROUND_M)) {
            l.still = 0;
            return;
         }
         if (++l.still < (over ? FELLED_LOOKS : STILL_LOOKS) || data.isContactingVehicle) {
            return;
         }
      } // else the library has put it to sleep already
      end(l, "ragdollSettle");
   }

   private static void end(Live l, String who) {
      RagdollController rc = l.controller;
      l.settled = true;
      rc.getRagdollStateData().isSimulating = false;
      rc.setActive(false);
      settles++;
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(who + ": still id=" + rc.getID());
      }
   }

   /**
    * AnimationPlayer, after the controller's postUpdate. That calls a body upright while its head is 0.4 of a level above its character, which one lying up the steps always
    * is: it never became a corpse, and a living zombie never got up. The same limit, over the step below the head; which side it lies on by the game's own formula,
    * which it leaves out for an upright body (it takes the answer up with its next update).
    */
   public static void afterPostUpdate(RagdollController rc) {
      boolean stairs = stairs(), pile = RagdollHeap.on();
      if (!stairs && !pile || !rc.isUpright()) {
         return;
      }
      Live l = BY_CONTROLLER.get(rc);
      IsoGameCharacter c = rc.getGameCharacterObject();
      stairs &= l != null && l.stairs.last != null;
      pile &= l != null && l.heap.body != null;
      if (!stairs && !pile || c == null || !rc.getRagdollStateData().isCalculated) {
         return;
      }
      rc.getHeadPosition(HEAD);
      if (!(pile && RagdollHeap.lies(l.heap, HEAD.z)) && !(stairs && RagdollStairs.lies(l.stairs.last, HEAD.x - WorldSimulation.instance.offsetX, HEAD.z * RagdollStairs.LEVEL, HEAD.y - WorldSimulation.instance.offsetY))) {
         return;
      }
      c.setOnFloor(true);
      if (c.isFullyRagdolling()) {
         Model.boneToWorldCoords(c, RagdollBuilder.instance.leftShoulder, LEFT);
         Model.boneToWorldCoords(c, RagdollBuilder.instance.rightShoulder, RIGHT);
         rc.getPelvisPosition(PELVIS);
         float cx = (LEFT.x + RIGHT.x) * 0.5F, cy = (LEFT.y + RIGHT.y) * 0.5F;
         float rx = RIGHT.x - cx, ry = RIGHT.y - cy, ux = cx - PELVIS.x, uy = cy - PELVIS.y, z = rx * uy - ry * ux;
         if (z != 0F) { // flat, so the game's normalised z is 1 or -1
            c.setFallOnFront(z < 0F);
         }
      }
   }

   /** WorldSimulation, right before every Bullet step. */
   public static void beforeStep(float dt) {
      RagdollDrag.beforeStep(dt);
      boolean pile = RagdollHeap.on();
      RagdollHeap.tick(dt, !LIVE.isEmpty());
      boolean all = muscles(), stairs = stairs(), trace = RagdollTrace.on(), settle = Config.RAGDOLL_SETTLE && Overrides.enabled();
      total++;
      for (int i = 0; i < LIVE.size(); i++) {
         LIVE.get(i).ride.stepped += dt;
      }
      boolean melee = Config.RAGDOLL_MELEE && Overrides.enabled();
      if (LIVE.isEmpty() || !all && !stairs && !trace && !settle && !melee && !pile) {
         return;
      }
      long t0 = System.nanoTime();
      if ((all || stairs || melee) && muscles == null) {
         muscles = build();
      }
      for (int i = 0; i < LIVE.size(); i++) {
         Live l = LIVE.get(i);
         RagdollController rc = l.controller;
         l.unread += dt;
         step(l, rc, all, stairs, trace, settle, pile, dt);
      }
      if (pile) {
         RagdollHeap.step(dt);
         for (int i = 0; i < LIVE.size(); i++) {
            Live l = LIVE.get(i);
            var data = l.controller.getRagdollStateData();
            if (l.heap.rested && !l.settled && data.isSimulating && data.isCalculated && !data.isContactingVehicle) {
               end(l, "ragdollPile");
            } else if (!l.settled) {
               RagdollHeap.hold(l.heap);
            }
         }
      }
      ns += System.nanoTime() - t0;
   }

   private static void step(Live l, RagdollController rc, boolean all, boolean stairs, boolean trace, boolean settle, boolean pile, float dt) {
      // The library's read call also cuts every part's speed to its limit (Ragdoll::clampVelocity). The game reads once a frame and puts a hit on after it,
      // so a read here between a hit and its step takes the hit away, and one more read between the steps of a frame slows a thrown body.
      if (l.hit) {
         l.hit = false;
         l.fresh = false;
         RagdollHeap.skip(l.heap, true, dt);
         l.heap.since += dt;
         return;
      }
      pile &= rc.isInitialized() && rc.getGameCharacterObject() != null;
      boolean look = pile && RagdollHeap.wants(l.heap, dt);
      if (!l.fresh && l.state.fast) {
         RagdollHeap.skip(l.heap, false, dt);
         return;
      }
      boolean afterGame = l.fresh;
      float since = l.unread;
      l.fresh = false;
      l.unread = 0F;
      if ((settle || stairs && l.stairs.stairs || l.felled != null) && afterGame && rc.isInitialized() && rc.getGameCharacterObject() != null) {
         settle(l, since);
      }
      boolean down = stairs && l.stairs.stairs, on = all || down || l.felled != null;
      boolean ended = pile && (l.settled || !rc.getRagdollStateData().isSimulating);
      if (pile && (ended || Bullet.getRagdollSimulationState(rc.getID()) != 1)) {
         RagdollHeap.still(l.heap, dt, ended);
         look = false;
      }
      if (!on && !trace && !look) {
         if (pile) {
            RagdollHeap.skip(l.heap, false, dt);
         }
         return;
      }
      if (!rc.isInitialized() || rc.getGameCharacterObject() == null || Bullet.getRagdollSimulationState(rc.getID()) != 1) { // 1 = moving, else asleep
         l.state.seen = false;
         return;
      }
      if (!trace && !look && !down && !l.pending && l.blow == null && muscles.quiet(l.state)) { // the muscles have let go: nothing to read until the next hit
         l.state.seen = false;
         RagdollHeap.skip(l.heap, false, dt);
         return;
      }
      int id = rc.getID();
      reads++;
      long r0 = System.nanoTime();
      Bullet.simulateRagdollWithRigidBodyOutput(id, SKELETON, BODIES);
      long r1 = System.nanoTime();
      nsRead += r1 - r0;
      if (trace) {
         RagdollTrace.step(rc, BODIES, dt);
      }
      if (!finite(BODIES)) {
         return;
      }
      if (pile && !l.settled) {
         RagdollHeap.look(l.heap, l.player, rc.getGameCharacterObject(), BODIES);
         l.heap.body.id = id;
      }
      if (!on) {
         return;
      }
      if (since > 0.031F) {
         l.state.seen = false; // too long ago for a turning speed
      }
      if (down) {
         onStairs(l, id, since);
      }
      if (l.blow != null) {
         blow(l, id, down);
      }
      boolean act = muscles.step(l.state, BODIES, since, SPIN);
      nsMaths += System.nanoTime() - r1;
      if (l.felled != null && !l.thud && RagdollBlow.down(BODIES)) { // the game has the sound half-way through the fall's clip, and a ragdoll has left that state by then
         l.thud = true;
         IsoGameCharacter c = rc.getGameCharacterObject();
         if (!c.getEmitter().isPlaying("BodyHitGround")) {
            c.getEmitter().playSound("BodyHitGround");
         }
      }
      if (l.pending) {
         l.pending = false;
         l.state.sinceHit = 0F;
         for (int k = 0; k < DICE.length; k++) {
            DICE[k] = RANDOM.nextFloat();
         }
         muscles.kick(BODIES, l.part, l.dx, l.dy, l.dz, l.speed, DICE, SPIN);
         kicks++;
         act = true;
      }
      if (act) {
         steps++;
         apply(id, SPIN);
      }
      if (RagdollMuscles.landing(l.state)) {
         for (int p = 2; p < RagdollMuscles.PARTS; p++) {
            push(id, p, 0F, -RagdollMuscles.weight(p, Math.min(0.02F, since)), 0F, 0F, 0F, 0F);
         }
      }
   }

   /** ragdollMelee: the bodies get a blow; the limbs it did not hit follow with the muscles' kick of the same step. */
   private static void blow(Live l, int id, boolean stairs) {
      RagdollMelee.Blow b = l.blow;
      l.blow = null;
      java.util.Arrays.fill(SPREAD, 0F);
      if (b == l.felled && b.held) { // the clip has played the blow out: the body goes on with the clip's own motion, no second push
         RagdollBlow.carry(b.speed, SPREAD);
         for (int p = 0; p < RagdollMuscles.PARTS; p++) {
            if (SPREAD[p * 3] != 0F || SPREAD[p * 3 + 1] != 0F || SPREAD[p * 3 + 2] != 0F) {
               push(id, p, SPREAD[p * 3] * b.force, SPREAD[p * 3 + 1] * b.force, SPREAD[p * 3 + 2] * b.force, 0F, 0F, 0F); // (the menu's force: 1 = the clip's own speeds)
            }
         }
         blows++;
         if (Config.DEV_RAGDOLL_SOLID) {
            Log.info(String.format(java.util.Locale.ROOT, "ragdollMelee: carried the clip's speeds, head %.2f,%.2f,%.2f m/s, id=%d", b.speed[6], b.speed[7], b.speed[8], id));
         }
         return;
      }
      RagdollBlow.direction(b.way, b.x, b.z, DIR);
      boolean lying = BODIES[1] - Math.min(BODIES[RagdollBlow.L_CALF * 7 + 1], BODIES[RagdollBlow.R_CALF * 7 + 1]) < 0.25F;
      float j = stairs && b == l.felled ? b.j * 0.5F : b.j; // on stairs the lost footing carries a part of it
      RagdollBlow.strike(BODIES, b.part, DIR[0], DIR[1], DIR[2], j, lying, SPREAD);
      if (b == l.felled) {
         RagdollBlow.knees(BODIES, j, SPREAD);
      }
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         if (SPREAD[p * 3] != 0F || SPREAD[p * 3 + 1] != 0F || SPREAD[p * 3 + 2] != 0F) {
            push(id, p, SPREAD[p * 3], SPREAD[p * 3 + 1], SPREAD[p * 3 + 2], 0F, 0F, 0F);
         }
      }
      blows++;
      if (!lying) {
         l.dx = DIR[0];
         l.dy = DIR[1];
         l.dz = DIR[2];
         l.part = b.part;
         l.speed = RagdollBlow.limbSpeed(j);
         l.pending = true;
      }
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(String.format(java.util.Locale.ROOT, "ragdollMelee: %.1f N s on part %d way %d lying=%b id=%d", b.j, b.part, b.way, lying, id));
      }
   }

   private static final float[] DIR = new float[3];
   private static long blows;

   /** One step of a fall on a flight of stairs. */
   private static void onStairs(Live l, int id, float dt) {
      RagdollStairs.State s = l.stairs;
      float hx = 0F, hz = 0F;
      if (s.age == 0F && !l.shot) {
         IsoGameCharacter c = l.controller.getGameCharacterObject();
         var from = c.getAttackedBy();
         if (from != null && c.getHitForce() > 0F) {
            hx = c.getX() - from.getX();
            hz = c.getY() - from.getY();
            float n = (float)Math.sqrt(hx * hx + hz * hz);
            hx = n > 0.01F && n < 4F ? hx / n : 0F;
            hz = n > 0.01F && n < 4F ? hz / n : 0F;
         }
      }
      if (RagdollStairs.step(s, BODIES, dt, l.shot, hx, hz, l.dice, SPIN)) {
         stairPushes++;
         for (int p = 0; p < RagdollMuscles.PARTS; p++) {
            if (SPIN[p * 3] != 0F || SPIN[p * 3 + 2] != 0F) {
               push(id, p, SPIN[p * 3], SPIN[p * 3 + 1], SPIN[p * 3 + 2], 0F, 0F, 0F);
            }
         }
      }
      if (s.dynamics != l.dynamics) {
         l.dynamics = s.dynamics;
         float[] d = RagdollStairs.dynamics(s);
         if (d == null) {
            Bullet.resetRagdollBodyDynamics(id);
         } else {
            Bullet.setRagdollBodyDynamics(id, d);
         }
         stairSettled += s.dynamics == RagdollStairs.SETTLE ? 1 : 0;
      }
      if (s.speed > RagdollStairs.moving) {
         l.state.calm(RagdollStairs.tone);
      }
   }

   /** An angular impulse T on a body as +J at r and -J at -r with r across T: 2 (r x J) = T, and no push. */
   static void apply(int id, float[] spin) {
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         float x = spin[p * 3], y = spin[p * 3 + 1], z = spin[p * 3 + 2];
         float n = (float)Math.sqrt(x * x + y * y + z * z);
         if (!(n > 1.0E-4F) || n > 100F) {
            continue;
         }
         float ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
         float rx, ry, rz; // T x the axis it leans on least
         if (ax <= ay && ax <= az) {
            rx = 0F;
            ry = z;
            rz = -y;
         } else if (ay <= az) {
            rx = -z;
            ry = 0F;
            rz = x;
         } else {
            rx = y;
            ry = -x;
            rz = 0F;
         }
         float s = ARM / (float)Math.sqrt(rx * rx + ry * ry + rz * rz);
         rx *= s;
         ry *= s;
         rz *= s;
         float k = 0.5F / (ARM * ARM);
         float jx = (y * rz - z * ry) * k, jy = (z * rx - x * rz) * k, jz = (x * ry - y * rx) * k;
         push(id, p, jx, jy, jz, rx, ry, rz);
         push(id, p, -jx, -jy, -jz, -rx, -ry, -rz);
      }
   }

   static void push(int id, int part, float jx, float jy, float jz, float rx, float ry, float rz) {
      IMPULSE[0] = jx;
      IMPULSE[1] = jy;
      IMPULSE[2] = jz;
      IMPULSE[3] = rx;
      IMPULSE[4] = ry;
      IMPULSE[5] = rz;
      Bullet.applyImpulse(id, part, IMPULSE);
   }

   static boolean finite(float[] b) {
      float s = 0F;
      for (float f : b) {
         s += f;
      }
      return Float.isFinite(s);
   }

   /**
    * Gives the library the joint table the setting asks for. Again for every first ragdoll: a new world may have put the game's back.
    * The library takes a table after the first only as a live update.
    */
   private static void joints(boolean want, boolean muscles) {
      want &= Overrides.enabled();
      if (!want && !fitted) {
         return;
      }
      if (gameJoints == null) {
         gameJoints = scriptJoints();
      }
      if (want && !RagdollJoints.fits(gameJoints)) {
         if (uploads++ == 0L) {
            Log.warn("ragdollJoints: the ragdoll scripts are not the ones the joints were fitted to (a mod or a game update); left alone");
         }
         want = false;
      }
      if (want) {
         Bullet.defineRagdollConstraints(RagdollJoints.upload(muscles), true);
         uploads++;
      } else if (fitted) {
         RagdollScript.uploadConstraints(true);
         uploads++;
      }
      if (want != fitted) {
         fitted = want;
         RagdollTension.muscles = null;
      }
   }

   /**
    * A dragged corpse ({@link RagdollDrag}) hangs in the fitted joints whatever the other settings say, unless other ragdolls are in the world: a
    * table changed under them throws them about. Until the corpse is let go, bodies that fall get the same joints.
    */
   static void dragJoints() {
      if (LIVE.isEmpty() && RagdollDrag.active() == 0) {
         joints(true, true);
      }
   }

   /** The joints as the game's (or a mod's) ragdoll scripts define them. */
   private static float[] scriptJoints() {
      float[] j = new float[RagdollMuscles.JOINTS * RagdollMuscles.JOINT_FLOATS];
      for (RagdollConstraint c : RagdollScript.getRagdollConstraintList()) {
         if (c.joint < 0 || c.joint >= RagdollMuscles.JOINTS) {
            continue;
         }
         int o = c.joint * RagdollMuscles.JOINT_FLOATS;
         j[o] = c.constraintType;
         j[o + 1] = c.constraintPartA;
         j[o + 2] = c.constraintPartB;
         o += 3;
         for (var v : new zombie.iso.Vector3[] {c.constraintAxisA, c.constraintAxisB, c.constraintPositionOffsetA, c.constraintPositionOffsetB, c.constraintLimit}) {
            j[o++] = v.x;
            j[o++] = v.y;
            j[o++] = v.z;
         }
      }
      return j;
   }

   /** Mass (kg), length and radius (m) of the eleven bodies. */
   static float[] parts() {
      // lengths of the bodies the library measures from the skeleton
      float[] length = {0.2F, 0.3F, 0.2F, 0.45F, 0.46F, 0.45F, 0.46F, 0.3F, 0.41F, 0.3F, 0.41F};
      float[] parts = new float[RagdollMuscles.PARTS * 3];
      for (RagdollBodyPartInfo p : RagdollScript.getRagdollBodyPartInfoList()) {
         if (p.part >= 0 && p.part < RagdollMuscles.PARTS) {
            parts[p.part * 3] = p.mass * RagdollBuilder.instance.getMass();
            parts[p.part * 3 + 1] = length[p.part];
            parts[p.part * 3 + 2] = p.radius;
         }
      }
      return parts;
   }

   /** The muscles of the joint table the library has now. */
   static RagdollMuscles build() {
      if (gameJoints == null) {
         gameJoints = scriptJoints();
      }
      float[] parts = parts();
      return fitted ? new RagdollMuscles(RagdollJoints.FITTED, RagdollJoints.MEANT, parts) : new RagdollMuscles(gameJoints, gameJoints, parts);
   }

   /** For the harness summary. */
   public static String stats() {
      RagdollRide.write();
      return "ragdolls=" + ragdolls + " reads=" + reads + " steps=" + steps + " kicks=" + kicks + " spreads=" + spreads + " moved=" + moves + " settled=" + settles + RagdollForce.stats() + " joints=" + (fitted ? "fitted" : "game") + " uploads=" + uploads + RagdollMelee.stats() + " blows=" + blows + " stairs=" + stairFalls + " stairs_pushes=" + stairPushes + " stairs_settled=" + stairSettled + " total_ms=" + ns / 1000000L + " read_ms=" + nsRead / 1000000L + " maths_ms=" + nsMaths / 1000000L + " us_per_ragdoll_step=" + (reads == 0L ? 0L : ns / 100L / reads / 10.0);
   }
}
