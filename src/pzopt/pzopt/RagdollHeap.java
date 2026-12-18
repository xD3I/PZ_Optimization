package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import org.lwjgl.util.vector.Quaternion;
import org.lwjgl.util.vector.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.core.physics.Bullet;
import zombie.core.physics.RagdollController;
import zombie.core.physics.WorldSimulation;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.animation.TwistableBoneTransform;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningBoneHierarchy;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.id.ObjectIDType;
import zombie.vehicles.BaseVehicle;

/**
 * {@code ragdollPile}, the game's side of {@link RagdollPile}: bodies that fall land on the ones that already lie there. The ragdolls in the physics world are its moving
 * bodies (those the library has put to sleep hold still), the corpses round them its fixed ones, out of the pose each corpse keeps. A dead body that comes to rest on others
 * takes its character's height along, so its corpse lies up there too: a corpse has a height of its own, which the game draws and saves. When what carried a raised corpse is
 * gone (picked up, dragged off, burnt, a car driven away) it sinks onto what is left. Living zombies keep the game's height and get up on the floor. Game thread only.
 */
public final class RagdollHeap {
   private RagdollHeap() {
   }

   private static final float LEVEL = RagdollStairs.LEVEL;
   private static final float LIES = 0.12F;       // m, a pelvis on the floor is this high
   private static final float MOST = 1.3F;        // m over the floor, no body is held up higher
   private static final float MOST_LEVEL = 0.55F; // of a level, the highest a corpse lies over its square's floor
   private static final float RISE = 2F;          // levels/s a dead body's character follows it up and down at
   private static final float LOOK = 0.4F;        // m of air round a body without others: it needs no look every step
   private static final float ALONE = 0.045F;     // s between two looks then
   private static final float NEAR = 0.1F, CHECK = 0.25F, SCAN = 2F; // s: corpses round moving bodies; what holds the raised corpses; all corpses
   private static final int CORPSES = 160;

   /** A ragdoll in the pile; RagdollTension.Live has one. */
   static final class Lying {
      RagdollPile.Body body;
      boolean known;        // the bodies have been read at least once
      float since;          // s since the last look
      float floor = Float.NaN; // what its character stands on, m in the library's height
      float raise;          // of a level, its character over that
      float x = Float.NaN, y; // its character's place, see under
      float z = Float.NaN;  // its character's height when the pose was last taken
      boolean held;         // it lay on another body when it last moved
      boolean rested, ended; // by us; its simulation, by whoever
      float asleep;
   }

   private static final class Corpse {
      final IsoDeadBody corpse;
      final RagdollPile.Body body;
      float z;
      boolean posed;
      float seen;

      Corpse(IsoDeadBody corpse) {
         this.corpse = corpse;
         this.body = PILE.add();
         this.body.fixed = true;
         this.body.owner = corpse;
      }
   }

   private static final class Raised {
      final IsoDeadBody corpse;
      IdentityHashMap<Object, Float> around; // where everything round it was when it was last held
      float to = Float.NaN, speed; // falling to this height

      Raised(IsoDeadBody corpse) {
         this.corpse = corpse;
      }
   }

   private static final RagdollPile PILE = new RagdollPile();
   private static final IdentityHashMap<IsoDeadBody, Corpse> CORPSE = new IdentityHashMap<>();
   private static final IdentityHashMap<IsoDeadBody, Raised> RAISED = new IdentityHashMap<>();
   private static final ArrayList<RagdollPile.Body> GHOSTS = new ArrayList<>(); // ragdolls that have just left the physics world, until their corpse is found
   private static final float[] IMPULSE = new float[6];
   private static float clock, nextNear, nextCheck, nextScan;
   private static int[] bone, parent;
   private static Object skeletonOf;
   private static long steps, contacts, most, rests, struck, sank, raisedCount, moved, nsSolve, ns, nsMost, bodiesMost, fails;
   private static float highest, deepest;
   private static IsoWorld world;

   static boolean on() {
      return Config.RAGDOLL_PILE && Overrides.enabled() && fails < 5L;
   }

   /** Whether this ragdoll has to be looked at in this step; every step only while another body is close. */
   static boolean wants(Lying h, float dt) {
      h.since += dt;
      if (h.body == null || !h.known || h.since >= ALONE || h.held) {
         return true;
      }
      ArrayList<RagdollPile.Body> all = PILE.bodies();
      for (int i = 0; i < all.size(); i++) {
         RagdollPile.Body b = all.get(i);
         if (b != h.body && h.body.near(b, LOOK)) {
            return true;
         }
      }
      return false;
   }

   /** The bodies as the library has them now. */
   static void look(Lying h, AnimationPlayer player, IsoGameCharacter c, float[] bodies) {
      if (h.body == null) {
         h.body = PILE.add();
         h.body.owner = h;
         skeleton(player);
      }
      System.arraycopy(bodies, 0, h.body.b, 0, bodies.length);
      h.body.out = false;
      h.body.fixed = false;
      floor(h, c);
      RagdollPile.trust = Math.abs(bodies[0]) > 16000F ? 0.3F : 1F; // far from the physics origin (physicsOriginNear off) places come in steps of 8 mm
      h.body.top = Float.isNaN(h.floor) ? Float.MAX_VALUE : h.floor + MOST;
      RagdollPile.place(h.body, h.since);
      h.since = 0F;
      h.known = true;
      h.asleep = 0F;
   }

   /** No look in this step: it goes on as it was moving ({@code hit}: the game has just pushed it, nobody knows how). */
   static void skip(Lying h, boolean hit, float dt) {
      if (h.body == null || !h.known) {
         return;
      }
      if (hit) {
         h.body.forget();
         h.body.out = true;
      } else if (!h.body.fixed) {
         RagdollPile.predict(h.body, dt);
      }
   }

   /** The library has put it to sleep, or its simulation has ended. */
   static void still(Lying h, float dt, boolean ended) {
      h.ended = ended;
      if (h.body != null && !h.body.fixed) {
         h.body.fixed = true;
         h.body.out = false;
         h.body.forget();
      }
      h.asleep += dt;
   }

   private static void floor(Lying h, IsoGameCharacter c) {
      IsoGridSquare sq = c.getCurrentSquare();
      if (sq == null || !sq.HasStairs() && !sq.hasFloor()) {
         return;
      }
      h.floor = LEVEL * (sq.HasStairs() ? sq.getApparentZ(c.getX() - sq.getX(), c.getY() - sq.getY()) : sq.getZ());
   }

   /** Right before the physics step, every ragdoll has been looked at, skipped or found still. */
   static void step(float dt) {
      if (PILE.size() < 2) {
         return;
      }
      long t0 = System.nanoTime();
      PILE.solve(dt);
      nsSolve += System.nanoTime() - t0;
      ArrayList<RagdollPile.Body> all = PILE.bodies();
      int live = 0;
      for (int i = 0; i < all.size(); i++) {
         RagdollPile.Body b = all.get(i);
         if (!(b.owner instanceof Lying h)) {
            continue;
         }
         live++;
         if (!b.fixed && !b.out) {
            h.held = b.touching();
            if (b.braked) {
               RagdollTension.apply(b.id, b.brake);
            }
            for (int p = 0; b.pushed && p < RagdollPile.PARTS; p++) {
               if (RagdollPile.single(b, p, IMPULSE)) {
                  Bullet.applyImpulse(b.id, p, IMPULSE);
               }
            }
            h.rested = b.rested(dt);
            rests += h.rested ? 1 : 0;
         } else if (b.struck && !h.ended && b.fixed) {
            wake(h);
            struck++;
         }
      }
      steps++;
      contacts += PILE.contacts;
      most = Math.max(most, PILE.contacts);
      bodiesMost = Math.max(bodiesMost, live);
      deepest = Math.max(deepest, PILE.deepest);
      long t = System.nanoTime() - t0;
      ns += t;
      nsMost = Math.max(nsMost, t);
   }

   /** Only a change of the flag wakes a body the library has put to sleep. */
   private static void wake(Lying h) {
      Bullet.setRagdollActive(h.body.id, false);
      Bullet.setRagdollActive(h.body.id, true);
      h.body.fixed = false;
      h.body.forget();
      h.known = false;
   }

   /** A sleeping ragdoll whose support has gone falls on. */
   static void hold(Lying h) {
      if (h.body == null || !h.known || !h.body.fixed || h.ended || h.asleep < 0.1F || Float.isNaN(h.floor) || h.body.low() < h.floor + 0.12F || !h.held) {
         return;
      }
      h.asleep = 0F;
      if (RagdollPile.drop(h.body, PILE.bodies(), h.floor, 0.5F, true) > 0.06F) {
         wake(h);
      }
   }

   /** The ragdoll has left the physics world: it stays where it is for the others until its corpse is there. */
   static void released(Lying h, IsoGameCharacter c) {
      if (h.body == null) {
         return;
      }
      if (h.known && on()) {
         h.body.fixed = true;
         h.body.out = false;
         h.body.forget();
         Ghost g = new Ghost();
         g.until = clock + 0.4F;
         if (c != null && c.isDead()) {
            g.x = c.getX();
            g.y = c.getY();
            g.z = c.getZ();
         }
         h.body.owner = g;
         GHOSTS.add(h.body);
         nextNear = 0F;
      } else {
         PILE.remove(h.body);
      }
      h.body = null;
   }

   private static final class Ghost {
      float until, x = Float.NaN, y, z; // a dead one's character
   }

   /**
    * AnimationPlayer, before the controller's update: the height of a dead body's character. The pose is relative to it and is taken from the library right
    * after, so the body itself does not move; the corpse it becomes keeps both.
    */
   static void follow(Lying h, IsoGameCharacter c, boolean placed, boolean ended) {
      if (h.body == null || !h.known || Float.isNaN(h.floor) || !c.isDead() || c.getVehicle() != null) {
         return;
      }
      if (ended) { // the pose is not taken from the library any more: its character has to stay where it was when it last was
         if (placed) {
            c.setZ(c.getZ() + h.raise);
         } else if (!Float.isNaN(h.z)) {
            c.setZ(h.z);
         }
         if (!Float.isNaN(h.x)) {
            at(c, h.x, h.y);
         }
         return;
      }
      under(h, c);
      float over = h.held ? h.body.b[1] - LIES - h.floor : h.body.low() - h.floor; // alone on a car or a table: only if no part of it is on the floor
      boolean flying = !h.body.fixed && h.body.mean() > 1F;
      float to = over < 0.05F || flying ? 0F : Math.min(MOST_LEVEL, over / LEVEL), go = RISE * zombie.GameTime.getInstance().getTimeDelta();
      if (to == 0F && h.raise == 0F) {
         float pelvis = h.body.b[1] - h.floor;
         if (!placed && pelvis > 0F && pelvis < 0.3F) {
            h.z = h.floor / LEVEL;
            c.setZ(h.z); // the game's own sum of the pelvis' movements, rounded to tenths, is up to 0.3 of a level off
         } else {
            h.z = c.getZ();
         }
         return;
      }
      if (h.raise == 0F && to > 0F) {
         raisedCount++;
      }
      h.raise += Math.max(-go, Math.min(go, to - h.raise));
      highest = Math.max(highest, h.raise);
      h.z = (placed ? c.getZ() : h.floor / LEVEL) + h.raise;
      c.setZ(h.z);
   }

   /**
    * The game moves a ragdoll's character by what its pelvis moves, but not by what that moved before its first look: a body thrown by a blast comes to rest up to a
    * metre from its character, and the corpse's picture, which is taken round the character, is cut off and lies beside its shadow. A slow one's goes under the pelvis.
    */
   private static void under(Lying h, IsoGameCharacter c) {
      if (!h.body.fixed && h.body.mean() > 1F) {
         h.x = Float.NaN;
         return;
      }
      float x = h.body.b[0] + WorldSimulation.instance.offsetX, y = h.body.b[2] + WorldSimulation.instance.offsetY, dx = x - c.getX(), dy = y - c.getY(), d = (float)Math.sqrt(dx * dx + dy * dy);
      if (!(d < 2F)) {
         return;
      }
      if (Float.isNaN(h.x) && d < 0.02F) {
         return; // near enough: the game's
      }
      IsoGridSquare from = c.getCurrentSquare(), to = IsoWorld.instance.currentCell.getGridSquare(Math.floor(x), Math.floor(y), from == null ? 0 : from.getZ());
      if (from == null || to == null || to != from && (Math.abs(to.getX() - from.getX()) > 1 || Math.abs(to.getY() - from.getY()) > 1 || from.isBlockedTo(to) || !to.isFree(false))) {
         return;
      }
      moved += Float.isNaN(h.x) ? 1 : 0;
      h.x = x;
      h.y = y;
      at(c, x, y);
   }

   private static void at(IsoGameCharacter c, float x, float y) {
      c.setX(x);
      c.setY(y);
      c.setNextX(x);
      c.setNextY(y);
   }

   /** Whether a dead body lies, although its head is higher over its character than the game allows one: it does not sit up, it lies on others. */
   static boolean lies(Lying h, float head) {
      return h.held && h.known && (h.rested || h.body.fixed) && (head * LEVEL - h.body.b[1] < 0.75F);
   }

   /** Once a physics step, also without ragdolls. */
   static void tick(float dt, boolean falling) {
      IsoWorld w = IsoWorld.instance;
      if (world != w || !on()) {
         if (PILE.size() > 0 || !RAISED.isEmpty()) {
            forget();
         }
         world = w;
         return;
      }
      clock += dt;
      try {
         for (int i = GHOSTS.size() - 1; i >= 0; i--) {
            if (((Ghost)GHOSTS.get(i).owner).until < clock) {
               check(GHOSTS.get(i), (Ghost)GHOSTS.get(i).owner);
               PILE.remove(GHOSTS.remove(i));
            }
         }
         if (falling && clock >= nextNear) {
            nextNear = clock + NEAR;
            corpses();
         } else if (!falling && !CORPSE.isEmpty() && clock >= nextNear) {
            nextNear = clock + NEAR;
            old(1F);
         }
         if (clock >= nextScan) {
            nextScan = clock + SCAN;
            scan();
         }
         if (!RAISED.isEmpty()) {
            sink(dt);
         }
      } catch (RuntimeException e) {
         fails++;
         Log.warn("ragdollPile: " + e + (fails < 5L ? "" : ", switched off"));
         forget();
      }
   }

   private static void forget() {
      for (RagdollPile.Body b : new ArrayList<>(PILE.bodies())) {
         if (!(b.owner instanceof Lying)) {
            PILE.remove(b);
         }
      }
      CORPSE.clear();
      RAISED.clear();
      GHOSTS.clear();
      nextNear = nextCheck = nextScan = clock = 0F;
   }

   private static boolean lasting(IsoMovingObject o) {
      return o instanceof IsoDeadBody d && !d.isAnimal() && !d.isOnHook();
   }

   /** Still in the world. */
   private static boolean lies(IsoDeadBody d) {
      IsoGridSquare sq = d.getSquare();
      return sq != null && sq.getStaticMovingObjects().contains(d);
   }

   /** The corpses round the bodies that move. */
   private static void corpses() {
      ArrayList<RagdollPile.Body> all = PILE.bodies();
      float ox = WorldSimulation.instance.offsetX, oy = WorldSimulation.instance.offsetY;
      for (int i = 0; i < all.size(); i++) {
         RagdollPile.Body b = all.get(i);
         if (!(b.owner instanceof Lying h) || h.ended || Float.isNaN(h.floor)) {
            continue;
         }
         int x = (int)Math.floor(b.b[0] + ox), y = (int)Math.floor(b.b[2] + oy), z = (int)Math.floor(h.floor / LEVEL + 0.01F);
         for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
               IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(x + dx, y + dy, z);
               if (sq == null || sq.getStaticMovingObjects().isEmpty()) {
                  continue;
               }
               ArrayList<IsoMovingObject> l = sq.getStaticMovingObjects();
               for (int k = 0; k < l.size(); k++) {
                  if (lasting(l.get(k))) {
                     corpse((IsoDeadBody)l.get(k));
                  }
               }
            }
         }
      }
      old(0.5F);
   }

   private static Corpse corpse(IsoDeadBody d) {
      Corpse c = CORPSE.get(d);
      if (c == null) {
         if (CORPSE.size() >= CORPSES) {
            return null;
         }
         c = new Corpse(d);
         CORPSE.put(d, c);
      }
      c.seen = clock;
      if (!c.posed || c.z != d.getZ()) {
         c.posed = true;
         c.z = d.getZ();
         pose(d, c.body.b);
         RagdollPile.place(c.body, 0F);
      }
      return c;
   }

   /** Harness evidence: a corpse's own pose against the ragdoll it was a moment ago. */
   private static void check(RagdollPile.Body ragdoll, Ghost g) {
      if (!Config.DEV_RAGDOLL_SOLID || Float.isNaN(g.x)) {
         return;
      }
      IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(g.x, g.y, g.z);
      for (int k = 0; sq != null && k < sq.getStaticMovingObjects().size(); k++) {
         if (sq.getStaticMovingObjects().get(k) instanceof IsoDeadBody d && Math.abs(d.getX() - g.x) + Math.abs(d.getY() - g.y) < 0.001F) {
            float[] a = ragdoll.b, b = body(d).b;
            float off = 0F;
            for (int p = 0; p < RagdollPile.PARTS; p++) {
               off = Math.max(off, (float)Math.sqrt((a[p * 7] - b[p * 7]) * (a[p * 7] - b[p * 7]) + (a[p * 7 + 1] - b[p * 7 + 1]) * (a[p * 7 + 1] - b[p * 7 + 1]) + (a[p * 7 + 2] - b[p * 7 + 2]) * (a[p * 7 + 2] - b[p * 7 + 2])));
            }
            Log.info(String.format(java.util.Locale.ROOT, "ragdollPile: corpse at %.2f,%.2f,%.3f pelvis %.2f m (ragdoll's %.2f), its parts at most %.3f m from the ragdoll's", d.getX(), d.getY(), d.getZ(), b[1], a[1], off));
            return;
         }
      }
      Log.info(String.format(java.util.Locale.ROOT, "ragdollPile: no corpse yet at %.2f,%.2f,%.3f", g.x, g.y, g.z));
   }

   private static void old(float after) {
      for (Iterator<Corpse> i = CORPSE.values().iterator(); i.hasNext();) {
         Corpse c = i.next();
         if (c.seen < clock - after || !lies(c.corpse)) {
            PILE.remove(c.body);
            i.remove();
         }
      }
   }

   /** The eleven bodies of a corpse, where the library would have them. */
   private static void pose(IsoDeadBody d, float[] out) {
      float x = d.getX() - WorldSimulation.instance.offsetX, y = d.getZ() * LEVEL, z = d.getY() - WorldSimulation.instance.offsetY, yaw = d.getAngle();
      TwistableBoneTransform[] t = d.getDiedBoneTransforms();
      if (t == null || t.length == 0 || bone == null) {
         float way = d.isFallOnFront() ? 1F : -1F;
         RagdollPile.lying(x, y, z, (float)Math.cos(yaw) * way, (float)Math.sin(yaw) * way, out);
         return;
      }
      int n = bone.length;
      float[] pose = new float[n * 7], in = new float[n * 7];
      Vector3f p = new Vector3f();
      Quaternion q = new Quaternion();
      for (int b = 0; b < n; b++) {
         int o = b * 7;
         pose[o + 6] = 1F;
         if (bone[b] < 0 || bone[b] >= t.length) {
            continue;
         }
         t[bone[b]].getPosition(p);
         t[bone[b]].getRotation(q);
         pose[o] = -p.x * 1.5F;
         pose[o + 1] = -p.y * 1.5F;
         pose[o + 2] = -p.z * 1.5F;
         pose[o + 3] = q.x;
         pose[o + 4] = q.y;
         pose[o + 5] = q.z;
         pose[o + 6] = q.w;
      }
      RagdollPose.world(parent, pose, x, y, z, yaw, in);
      RagdollPile.fromBones(in, out);
   }

   /** The model's bone of every skeleton bone, as RagdollDrag; humans share one skeleton. */
   private static void skeleton(AnimationPlayer player) {
      Object of = player == null ? null : player.getSkinningData();
      if (of == null || of == skeletonOf || bone != null) {
         return;
      }
      SkinningBoneHierarchy all = player.getSkinningData().getSkeletonBoneHierarchy();
      SkeletonBone[] bones = SkeletonBone.all();
      if (all == null || bones.length != 35) {
         return;
      }
      int[] at = new int[bones.length], up = new int[bones.length];
      for (int b = 0; b < bones.length; b++) {
         SkinningBone s = all.getBone(bones[b]);
         at[b] = s == null ? -1 : s.index;
         up[b] = -1;
         for (int p = 0; s != null && s.parent != null && p < bones.length; p++) {
            up[b] = bones[p] == s.parent.skeletonBone ? p : up[b];
         }
      }
      skeletonOf = of;
      parent = up;
      bone = at;
   }

   /** Corpses above their square's floor, from this session or a save. */
   private static void scan() {
      for (Object o : ObjectIDType.DeadBody.getObjects()) {
         if (o instanceof IsoDeadBody d && over(d) > 0.02F && !RAISED.containsKey(d) && lasting(d)) {
            RAISED.put(d, new Raised(d));
         }
      }
   }

   /** Of a level, over the floor of its square; 0 on stairs and slopes, they have their own heights. */
   private static float over(IsoDeadBody d) {
      float z = d.getZ();
      if (z == (float)Math.floor(z)) {
         return 0F;
      }
      IsoGridSquare sq = d.getSquare();
      return sq == null || sq.HasStairs() || sq.hasSlopedSurface() || !sq.hasFloor() ? 0F : z - sq.getZ();
   }

   private static void sink(float dt) {
      boolean check = clock >= nextCheck;
      if (check) {
         nextCheck = clock + CHECK;
      }
      IsoDeadBody lost = null;
      for (Iterator<Raised> i = RAISED.values().iterator(); i.hasNext();) {
         Raised r = i.next();
         IsoDeadBody d = r.corpse;
         if (!lies(d)) {
            i.remove();
            continue;
         }
         if (!Float.isNaN(r.to)) {
            r.speed += 9.81F / LEVEL * dt;
            float z = Math.max(r.to, d.getZ() - r.speed * dt);
            d.setZ(z);
            if (z == r.to) {
               r.to = Float.NaN;
               r.speed = 0F;
               r.around = null;
            }
            continue;
         }
         if (!check) {
            continue;
         }
         float over = over(d);
         if (over <= 0F) {
            i.remove();
            continue;
         }
         if (ragdolls(d) || bone == null && d.getDiedBoneTransforms() != null) {
            continue; // not now: one may still be pushing, or no ragdoll has shown the skeleton's bones yet
         }
         IdentityHashMap<Object, Float> before = r.around;
         r.around = around(d);
         if (before != null && lost(before, r.around)) {
            lost = d;
         }
      }
      if (lost != null) {
         settle(lost);
      }
   }

   private static boolean lost(IdentityHashMap<Object, Float> before, IdentityHashMap<Object, Float> now) {
      for (var e : before.entrySet()) {
         if (!e.getValue().equals(now.get(e.getKey()))) {
            return true;
         }
      }
      return false;
   }

   /**
    * Something round this corpse has gone: which of the raised ones near it are still held, from the floor up. Two that only hold each other are not. Those
    * that are not held sink, one after another, onto what is.
    */
   private static void settle(IsoDeadBody at) {
      ArrayList<Raised> left = new ArrayList<>();
      ArrayList<RagdollPile.Body> bodies = new ArrayList<>();
      ArrayList<Float> rooms = new ArrayList<>();
      java.util.Set<IsoDeadBody> up = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
      for (Raised r : RAISED.values()) {
         IsoDeadBody d = r.corpse;
         if (left.size() < 48 && d.getSquare().getZ() == at.getSquare().getZ() && Math.abs(d.getX() - at.getX()) < 6F && Math.abs(d.getY() - at.getY()) < 6F && over(d) > 0F && Float.isNaN(r.to)) {
            left.add(r);
            up.add(d);
            bodies.add(body(d));
            rooms.add(car(d) ? 0F : over(d) * LEVEL);
         }
      }
      for (int i = 0; i < left.size(); i++) { // on those that lie on the floor
         IsoDeadBody d = left.get(i).corpse;
         for (IsoDeadBody o : near(d)) {
            if (!up.contains(o)) {
               rooms.set(i, room(bodies.get(i), body(o), rooms.get(i)));
            }
         }
      }
      while (!left.isEmpty()) {
         int next = 0;
         for (int i = 1; i < left.size(); i++) {
            next = rooms.get(i) < rooms.get(next) ? i : next;
         }
         Raised r = left.remove(next);
         RagdollPile.Body b = bodies.remove(next);
         float room = rooms.remove(next), over = over(r.corpse) * LEVEL;
         if (Config.DEV_RAGDOLL_SOLID) {
            Log.info(String.format(java.util.Locale.ROOT, "ragdollPile: corpse at %.2f,%.2f,%.3f has %.3f m of room", r.corpse.getX(), r.corpse.getY(), r.corpse.getZ(), room));
         }
         IsoDeadBody d = r.corpse;
         if (room > 0.04F) {
            sank++;
            r.to = room >= over - 0.02F ? d.getSquare().getZ() : d.getZ() - room / LEVEL;
            for (int p = 0; p < RagdollPile.PARTS; p++) {
               b.b[p * 7 + 1] -= room;
            }
            RagdollPile.place(b, 0F);
            if (Config.DEV_RAGDOLL_SOLID) {
               Log.info(String.format(java.util.Locale.ROOT, "ragdollPile: corpse at %.2f,%.2f sinks from %.3f to %.3f", d.getX(), d.getY(), d.getZ(), r.to));
            }
         }
         for (int i = 0; i < left.size(); i++) {
            rooms.set(i, room(bodies.get(i), b, rooms.get(i)));
         }
      }
   }

   private static float room(RagdollPile.Body me, RagdollPile.Body other, float most) {
      ONE.clear();
      ONE.add(other);
      // limbs that hung down beside the body under it go through the floor rather than hold the rest up
      return RagdollPile.drop(me, ONE, Float.NEGATIVE_INFINITY, most, false);
   }

   private static final ArrayList<RagdollPile.Body> ONE = new ArrayList<>();

   private static RagdollPile.Body body(IsoDeadBody d) {
      RagdollPile.Body b = new RagdollPile.Body();
      b.fixed = true;
      pose(d, b.b);
      RagdollPile.place(b, 0F);
      return b;
   }

   /** The other corpses within two squares. */
   private static ArrayList<IsoDeadBody> near(IsoDeadBody d) {
      ArrayList<IsoDeadBody> l = new ArrayList<>();
      IsoGridSquare at = d.getSquare();
      for (int dy = -2; dy <= 2; dy++) {
         for (int dx = -2; dx <= 2; dx++) {
            IsoGridSquare sq = at.getCell().getGridSquare(at.getX() + dx, at.getY() + dy, at.getZ());
            for (int k = 0; sq != null && k < sq.getStaticMovingObjects().size(); k++) {
               if (sq.getStaticMovingObjects().get(k) instanceof IsoDeadBody o && o != d && lasting(o)) {
                  l.add(o);
               }
            }
         }
      }
      return l;
   }

   /** Every corpse and car round it, with a number that changes when it moves. */
   private static IdentityHashMap<Object, Float> around(IsoDeadBody d) {
      IdentityHashMap<Object, Float> m = new IdentityHashMap<>();
      for (IsoDeadBody o : near(d)) {
         m.put(o, o.getX() * 3F + o.getY() * 5F + o.getZ() * 64F);
      }
      for (BaseVehicle v : IsoWorld.instance.currentCell.getVehicles()) {
         if (Math.abs(v.getX() - d.getX()) < 5F && Math.abs(v.getY() - d.getY()) < 5F) {
            m.put(v, (float)((int)(v.getX() * 4F) * 7919 + (int)(v.getY() * 4F)));
         }
      }
      return m;
   }

   private static boolean ragdolls(IsoDeadBody d) {
      float x = d.getX() - WorldSimulation.instance.offsetX, y = d.getY() - WorldSimulation.instance.offsetY;
      ArrayList<RagdollPile.Body> all = PILE.bodies();
      for (int i = 0; i < all.size(); i++) {
         RagdollPile.Body b = all.get(i);
         if (!(b.owner instanceof IsoDeadBody) && Math.abs(b.b[0] - x) < 2F && Math.abs(b.b[2] - y) < 2F) {
            return true;
         }
      }
      return false;
   }

   private static boolean car(IsoDeadBody d) {
      IsoGridSquare at = d.getSquare();
      for (BaseVehicle v : IsoWorld.instance.currentCell.getVehicles()) {
         if (Math.abs(v.getX() - d.getX()) < 5F && Math.abs(v.getY() - d.getY()) < 5F && v.getZi() == at.getZ()) {
            for (int dy = -1; dy <= 1; dy++) {
               for (int dx = -1; dx <= 1; dx++) {
                  if (v.isIntersectingSquare(at.getX() + dx, at.getY() + dy, at.getZ())) {
                     return true;
                  }
               }
            }
         }
      }
      return false;
   }

   static String stats() {
      return "steps " + steps + " contacts " + (steps == 0L ? 0L : contacts / steps) + " (most " + most + ") bodies most " + bodiesMost + " rested " + rests + " woken " + struck + " raised " + raisedCount + String.format(java.util.Locale.ROOT, " (highest %.2f m) deepest %.2f m", highest * LEVEL, deepest)
            + " moved " + moved + " sank " + sank + " us " + (steps == 0L ? 0L : ns / steps / 1000L) + " (maths " + (steps == 0L ? 0L : nsSolve / steps / 1000L) + ", most " + nsMost / 1000L + ")" + " fails " + fails;
   }
}
