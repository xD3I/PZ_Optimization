package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.Lua.LuaManager;
import zombie.SandboxOptions;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCamera;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.Vector3;

/**
 * Harness rig {@code ragdoll_melee_walk=singles|groups} (2026-12-17, ragdollMelee; the maintainer: standing zombies, the player walks to them, multi-hit too): stations along a road, each with
 * zombies that stand where they are put until they are hit and are left alone from then on. The player walks to one with the game's own walk ({@link Nav}), faces it and swings the weapon through
 * {@code IsoPlayer.AttemptAttack}; who is in reach, how many are hit, the damage and the reaction are the game's. Two rolls are fixed so that two runs can be compared: whether the blow is
 * critical (a critical one knocks down) and how much health the zombies have (next to none where they are to die).
 *
 * <p>{@code singles}: one zombie at a time, at last one with a body at the player's feet. {@code groups}: two to four within one swing, with the sandbox option for several hits switched on (and back
 * afterwards), a weapon that can only hit one, the option switched off, and two bursts of eight struck in one frame, the second over the limit of active ragdolls. A swing the game turns into a
 * shove, one that hits nobody and one that does not end are logged and repeated. One {@code swing} line each, a {@code zombie} line per zombie, totals in pzopt-bench.out.
 */
final class RagdollMeleeWalk {
   private RagdollMeleeWalk() {
   }

   private static final int KNOCK = 0, KILL = 1, STAGGER = 2;
   private static final int FRONT = 0, SIDE = 1, BACK = 2;
   private static final String[] DOES = {"knock down", "kill", "stagger"}, FROM = {"front", "side", "back"};

   /** @param multi the sandbox option for this swing. {@code feet}: the player first steps over the body of the swing before. {@code burst}: the limit of ragdolls, 0 = a real swing. */
   record Stop(String weapon, boolean both, int does, int from, int zombies, boolean multi, boolean feet, int burst) {
      Stop(String weapon, boolean both, int does, int from) {
         this(weapon, both, does, from, 1, false, false, 0);
      }
   }

   private static final String BAT = "Base.BaseballBat", SLEDGE = "Base.Sledgehammer", AXE = "Base.WoodAxe", HAMMER = "Base.Hammer", SWORD = "Base.Katana", KNIFE = "Base.HuntingKnife";
   private static final Stop[] SINGLES = {new Stop(HAMMER, false, KNOCK, FRONT), new Stop(BAT, true, KNOCK, SIDE), new Stop(SLEDGE, true, KNOCK, BACK), new Stop("", false, KNOCK, FRONT),
         new Stop(KNIFE, false, KILL, FRONT), new Stop(BAT, true, KILL, SIDE), new Stop(SLEDGE, true, KILL, FRONT), new Stop(AXE, true, KILL, BACK), new Stop(BAT, true, STAGGER, FRONT),
         new Stop(BAT, true, KNOCK, FRONT, 2, false, true, 0)};
   private static final Stop[] GROUPS = {new Stop(BAT, true, KNOCK, FRONT, 2, true, false, 0), new Stop(BAT, true, KILL, FRONT, 3, true, false, 0), new Stop(SWORD, true, KILL, FRONT, 3, true, false, 0),
         new Stop(AXE, true, KNOCK, SIDE, 3, true, false, 0), new Stop(SLEDGE, true, KNOCK, FRONT, 4, true, false, 0), new Stop(SLEDGE, true, KILL, BACK, 4, true, false, 0),
         new Stop(BAT, true, STAGGER, FRONT, 3, true, false, 0), new Stop(HAMMER, false, KNOCK, FRONT, 3, true, false, 0), new Stop(SLEDGE, true, KNOCK, FRONT, 3, false, false, 0),
         new Stop(BAT, true, KILL, FRONT, 8, true, false, 20), new Stop(BAT, true, KILL, FRONT, 8, true, false, 5)};

   private static final float D = 0.70711F, STEP = 4F; // squares between two stations
   private static final int WALK = 0, AIM = 1, SWING = 2, SETTLE = 3;
   private static final float STUCK_S = 4F; // an attack that has not ended by then
   private static final int TRIES = 3;

   private static final class Body {
      IsoZombie z;
      float x, y, h0;                 // where it is put, health before the swing
      float headX, headY, hipX, hipY; // last seen, until it gets up
      float flew;                     // the farthest its hips were from its place
      boolean hit, down, dead, ragdoll, gone, up;
      float lay = -1F, still = -1F, rise = -1F, corpse = -1F, damage;
      long at;
   }

   private static Stop[] stops;
   private static boolean read, on, oldMulti, swung, shoved;
   private static int k, state, tries, legs, oldLimit;
   private static long since, hitNs, lastNs, worstNs, spentNs;
   private static float baseX, baseY, dist, reach;
   private static int inReach;
   private static double frames, frameMs;
   private static final ArrayList<ArrayList<Body>> bodies = new ArrayList<>();
   private static final StringBuilder table = new StringBuilder();
   private static int swings, shoves, missed, stuck, sumHits, sumDown, sumDead, sumRagdolls, sumStagger;
   private static final Vector3 AT = new Vector3();

   static boolean active() {
      return read ? on : !HarnessFlags.get("ragdoll_melee_walk", "").isBlank();
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (!read) {
         read = true;
         String s = HarnessFlags.get("ragdoll_melee_walk", "").trim();
         on = !s.isEmpty();
         if (on) {
            stops = s.equals("groups") ? GROUPS : SINGLES;
            start(p, nowNs);
         }
      }
      if (!on) {
         return;
      }
      try {
         long frame = nowNs - lastNs;
         lastNs = nowNs;
         watch(nowNs);
         if (k >= stops.length) {
            return;
         }
         run(p, nowNs, frame);
      } catch (Throwable t) {
         Log.warn("harness: melee walk: " + t);
         t.printStackTrace();
         on = false;
      }
   }

   private static void start(IsoPlayer p, long nowNs) {
      zombie.SystemDisabler.zombiesDontAttack = true;
      RagdollMeleeRig.clear(p);
      oldMulti = SandboxOptions.instance.multiHitZombies.getValue();
      oldLimit = Core.getInstance().getMaxActiveRagdolls();
      baseX = p.getX();
      baseY = p.getY();
      lastNs = nowNs;
      for (int i = 0; i < stops.length; i++) {
         bodies.add(new ArrayList<>());
      }
      Log.info("harness: melee walk: " + stops.length + " stations from " + baseX + "," + baseY + " melee=" + Config.RAGDOLL_MELEE + " multi-hit option in this save=" + oldMulti + " default="
            + SandboxOptions.instance.multiHitZombies.getDefaultValue() + " ragdoll limit=" + oldLimit);
      spawn(0);
      spawn(1);
      go(p, 0);
      since = nowNs;
   }

   private static float reachOf(Stop s) {
      return s.weapon.equals(SLEDGE) ? 1.15F : s.weapon.equals(KNIFE) || s.weapon.isEmpty() ? 0.85F : 1.02F;
   }

   private static float stopX(int i) {
      return baseX + i * STEP;
   }

   private static void spawn(int i) {
      if (i >= stops.length) {
         return;
      }
      Stop s = stops[i];
      float r = reachOf(s);
      for (int n = 0; n < s.zombies; n++) {
         float away = r, side = 0F;
         if (s.feet) {
            away = r + n * 0.95F;
         } else if (s.zombies == 2) {
            side = n == 0 ? -0.32F : 0.32F;
         } else if (s.zombies == 3) {
            side = (n - 1) * 0.5F;
            away = n == 1 ? r : r - 0.02F;
         } else if (s.zombies > 3) {
            side = (n % 2 == 0 ? -0.36F : 0.36F) * (n % 8 < 4 ? 1F : 2.4F);
            away = r + (n / 2 % 2) * 0.5F;
         }
         Body b = new Body();
         b.x = stopX(i) + away * D + side * D;
         b.y = baseY - away * D + side * D;
         var list = LuaManager.GlobalObject.addZombiesInOutfit((int)b.x, (int)b.y, 0, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: melee walk: no zombie at " + b.x + "," + b.y);
            continue;
         }
         b.z = list.get(0);
         b.z.setUseless(true); // stands, neither walks nor attacks; reacts to blows as ever
         b.headX = b.hipX = b.x;
         b.headY = b.hipY = b.y;
         bodies.get(i).add(b);
      }
   }

   private static void go(IsoPlayer p, int i) {
      state = WALK;
      tries = 0;
      swung = false;
      dist = 0F;
      legs = i == 0 ? 1 : 0;
      equip(p, stops[i]);
      Showcase.aimOverride = false;
      Showcase.holdButtons = false;
      if (i == 0) {
         legs = 2;
         Nav.go(p, stopX(0), baseY, 0, "station 0");
      } else { // round the next group, not through the bodies
         Nav.go(p, stopX(i) - STEP * 0.5F, baseY + 1F, 0, "way to station " + i);
         legs = 1;
      }
   }

   private static void equip(IsoPlayer p, Stop s) {
      HandWeapon w = s.weapon.isEmpty() ? null : RagdollMeleeRig.weapon(p, s.weapon);
      p.setPrimaryHandItem(w);
      p.setSecondaryHandItem(s.both ? w : null);
   }

   private static void run(IsoPlayer p, long nowNs, long frame) {
      Stop s = stops[k];
      ArrayList<Body> group = bodies.get(k);
      float t = (nowNs - since) * 1.0E-9F;
      switch (state) {
         case WALK -> {
            Nav.frame(p, nowNs);
            if (Nav.status() == Nav.WALKING && t < 12F) {
               return;
            }
            if (Nav.status() != Nav.ARRIVED) {
               Log.warn("harness: melee walk: leg to station " + k + " not finished, goes on from " + p.getX() + "," + p.getY());
               Nav.cancel();
            }
            since = nowNs;
            if (legs == 1) {
               legs = 2;
               Nav.go(p, stopX(k), baseY, 0, "station " + k);
               return;
            }
            state = AIM;
         }
         case AIM -> {
            aim(p);
            frames++;
            frameMs += frame * 1.0E-6;
            if (t > 0.9F && (p.isAiming() || s.burst > 0) && !p.isAttackStarted()) {
               swing(p, s, group, nowNs);
               state = SWING;
               since = nowNs;
               worstNs = 0L;
               spentNs = RagdollTension.nanos();
            }
         }
         case SWING -> {
            aim(p);
            worstNs = Math.max(worstNs, frame);
            shoved |= !s.weapon.isEmpty() && (p.isDoShove() || p.isPerformingShoveAnimation());
            boolean late = t > STUCK_S;
            if (p.isAttackStarted() && !late) {
               return;
            }
            if (late) {
               stuck++;
               Log.warn("harness: melee walk: STUCK attack at station " + k + " after " + t + " s, state " + p.getCurrentActionContextStateName() + " shove=" + p.isDoShove());
               if (t < 12F && p.isAttackStarted()) {
                  return;
               }
            }
            int hit = 0;
            for (Body b : group) {
               hit += b.hit && b.at >= hitNs ? 1 : 0;
            }
            shoves += shoved ? 1 : 0;
            missed += hit == 0 ? 1 : 0;
            if ((hit == 0 || shoved) && ++tries < TRIES && group.stream().anyMatch(b -> !b.hit)) {
               Log.warn("harness: melee walk: station " + k + " " + (shoved ? "the game made it a shove" : "hit nobody") + ", attack took " + t + " s, in reach " + inReach + ": again");
               dist += shoved ? -0.12F : 0.12F; // towards the target when nobody was hit
               state = WALK;
               legs = 2;
               since = nowNs;
               Showcase.aimOverride = false;
               Showcase.holdButtons = false;
               Nav.go(p, stopX(k) + dist * D, baseY - dist * D, 0, "again station " + k);
               return;
            }
            Showcase.aimOverride = false;
            Showcase.holdButtons = false;
            state = SETTLE;
         }
         default -> {
            worstNs = t < 2.5F ? Math.max(worstNs, frame) : worstNs;
            if (t < 3.4F) {
               return;
            }
            result(s, group);
            if (s.feet && !swung) { // the second half: the body of the first lies at the player's feet, the other one stands behind it
               swung = true;
               tries = 0;
               state = WALK;
               legs = 2;
               dist = 0.95F;
               since = nowNs;
               Nav.go(p, stopX(k) + dist * D, baseY - dist * D, 0, "over the body, station " + k);
               return;
            }
            SandboxOptions.instance.multiHitZombies.setValue(oldMulti);
            Core.getInstance().setMaxActiveRagdolls(oldLimit);
            if (++k < stops.length) {
               spawn(k + 1);
               go(p, k);
            } else {
               Log.info("harness: melee walk: done; " + totals() + " nav: " + Nav.summary());
            }
            since = nowNs;
         }
      }
   }

   private static void aim(IsoPlayer p) {
      p.setTargetAndCurrentDirection(D, -D);
      float zoom = Core.getInstance().getZoom(0), x = p.getX() + 1.3F * D, y = p.getY() - 1.3F * D;
      Showcase.aimXA = Math.round((IsoUtils.XToScreen(x, y, p.getZ(), 0) - IsoCamera.getOffX(0)) / zoom);
      Showcase.aimYA = Math.round((IsoUtils.YToScreen(x, y, p.getZ(), 0) - IsoCamera.getOffY(0)) / zoom);
      Showcase.aimOverride = true;
      Showcase.holdButtons = true;
      Showcase.fireDown = false;
   }

   private static void swing(IsoPlayer p, Stop s, ArrayList<Body> group, long nowNs) {
      SandboxOptions.instance.multiHitZombies.setValue(s.multi);
      boolean shove = s.weapon.isEmpty();
      HandWeapon w = shove ? p.bareHands : (HandWeapon)p.getPrimaryHandItem();
      for (Body b : group) {
         if (!b.hit) {
            b.z.setHealth(s.does == KILL ? 0.01F : 50F);
            b.h0 = b.z.getHealth();
         }
      }
      inReach = 0;
      int lying = 0;
      for (ArrayList<Body> g : bodies) {
         for (Body b : g) {
            if (!b.gone && !b.z.isDead() && reaches(p, w, b.z)) {
               inReach += b.z.isOnFloor() ? 0 : 1;
               lying += b.z.isOnFloor() ? 1 : 0;
            }
         }
      }
      shoved = false;
      hitNs = nowNs;
      p.setLastHitCount(-1);
      swings++;
      Log.info(String.format(Locale.ROOT, "harness: ragdoll melee: struck t=%d round=%d i=0 station %d: %s x%d, %s from the %s, in reach %d standing %d lying, multi-hit %b, weapon can hit %d, %.2f from the first",
            System.currentTimeMillis(), swung ? k + 50 : k, k, name(s), s.zombies, DOES[s.does], FROM[s.from], inReach, lying, s.multi, w.getMaxHitCount(), dist(p, group)));
      if (s.burst > 0) {
         Core.getInstance().setMaxActiveRagdolls(s.burst);
         var c = new RagdollMeleeRig.Case("bat", s.weapon, "HeadLeft", true);
         long t0 = System.nanoTime();
         for (Body b : group) {
            float dx = b.x - p.getX(), dy = b.y - p.getY(), n = (float)Math.hypot(dx, dy);
            RagdollMeleeRig.blow(p, b.z, c, true, dx / n, dy / n);
         }
         Log.info(String.format(Locale.ROOT, "harness: melee walk: burst of %d in one frame, limit %d: %.2f ms for the blows", group.size(), Core.getInstance().getMaxActiveRagdolls(), (System.nanoTime() - t0) * 1.0E-6));
         return;
      }
      if (shove) {
         p.setDoShove(true);
      }
      p.AttemptAttack();
      p.setCriticalHit(s.does != STAGGER && !(s.weapon.equals(KNIFE))); // the roll, fixed
   }

   /** The game's test (CombatManager.getNearestMeleeTargetPosAndDot): the nearest bone within the weapon's range, any bone within its arc. */
   private static boolean reaches(IsoPlayer p, HandWeapon w, IsoZombie z) {
      AnimationPlayer a = z.getAnimationPlayer();
      if (a == null || !a.isReady()) {
         return false;
      }
      float dot = -1F, near = 99F, x = 0F, y = 0F;
      for (SkeletonBone sk : RagdollMeleeRig.BONES) {
         Vector3 v = bone(z, a, sk);
         dot = Math.max(dot, p.getDotWithForwardDirection(v));
         float d = (float)Math.hypot(v.x - p.getX(), v.y - p.getY());
         if (d < near) {
            near = d;
            x = v.x;
            y = v.y;
         }
      }
      return dot >= w.getMinAngle() / (z.isProne() ? 1.5F : 1F) && dot <= w.getMaxAngle() && p.isMeleeAttackRange(w, z, AT.set(x, y, 0F));
   }

   private static float dist(IsoPlayer p, ArrayList<Body> group) {
      float n = 99F;
      for (Body b : group) {
         if (!b.hit) {
            n = Math.min(n, (float)Math.hypot(b.z.getX() - p.getX(), b.z.getY() - p.getY()));
         }
      }
      return n;
   }

   private static String name(Stop s) {
      return s.weapon.isEmpty() ? "shove" : s.weapon.substring(5);
   }

   private static final Vector3 bone(IsoZombie z, AnimationPlayer a, SkeletonBone sk) {
      var b = a.getSkeletonBoneHierarchy().getBone(sk);
      if (b != null) {
         Model.boneToWorldCoords(z, b.index, AT);
      }
      return AT;
   }

   /** Every frame: those not hit yet stay where they were put, the others are only looked at. */
   private static void watch(long nowNs) {
      var list = IsoWorld.instance.currentCell.getZombieList();
      for (int i = 0; i < bodies.size(); i++) {
         int from = stops[i].from;
         for (Body b : bodies.get(i)) {
            IsoZombie z = b.z;
            if (b.gone) {
               continue;
            }
            String st = z.getCurrentActionContextStateName();
            st = st == null ? "" : st;
            if (!b.hit) {
               String r = z.getHitReaction();
               if (i == k && state >= SWING && (z.isDead() || z.getHealth() < b.h0 - 1.0E-5F || z.isKnockedDown() || z.isStaggerBack() || r != null && !r.isEmpty())) {
                  b.hit = true;
                  b.at = nowNs;
               } else {
                  z.setX(b.x);
                  z.setY(b.y);
                  z.setForwardDirection(from == FRONT ? -D : D, from == BACK ? -D : D);
                  continue;
               }
            }
            float t = (nowNs - b.at) * 1.0E-9F;
            if (!list.contains(z)) {
               b.gone = true;
               b.corpse = t;
               continue;
            }
            b.dead |= z.isDead();
            b.down |= z.isKnockedDown() && !z.isDead();
            b.ragdoll |= z.isRagdoll();
            b.damage = b.h0 - z.getHealth();
            b.lay = b.lay < 0F && z.isOnFloor() ? t : b.lay;
            b.still = b.still < 0F && b.lay >= 0F && (st.equals("onground") || st.equals("onground-ragdoll") && !z.isRagdollSimulationActive()) ? t : b.still;
            b.rise = b.rise < 0F && st.startsWith("getup") ? t : b.rise;
            AnimationPlayer a = z.getAnimationPlayer();
            if (b.rise < 0F && a != null && a.isReady()) {
               Vector3 v = bone(z, a, SkeletonBone.Bip01_Head);
               b.headX = v.x;
               b.headY = v.y;
               v = bone(z, a, SkeletonBone.Bip01_Pelvis);
               b.hipX = v.x;
               b.hipY = v.y;
               b.flew = Math.max(b.flew, (float)Math.hypot(b.hipX - b.x, b.hipY - b.y));
            }
         }
      }
   }

   private static void result(Stop s, ArrayList<Body> group) {
      int hit = 0, down = 0, dead = 0, rag = 0, stag = 0;
      float damage = 0F, near = 99F;
      StringBuilder each = new StringBuilder();
      IsoPlayer p = IsoPlayer.getInstance();
      for (Body b : group) {
         if (!b.hit || b.at < hitNs) {
            continue;
         }
         hit++;
         down += b.down && !b.dead ? 1 : 0;
         dead += b.dead ? 1 : 0;
         rag += b.ragdoll ? 1 : 0;
         stag += !b.down && !b.dead ? 1 : 0;
         damage += b.damage;
         float ax = b.x - p.getX(), ay = b.y - p.getY(), fx = b.headX - b.x, fy = b.headY - b.y;
         for (Body o : group) {
            if (o != b && o.hit && (b.down || b.dead) && (o.down || o.dead)) {
               near = Math.min(near, (float)Math.hypot(b.hipX - o.hipX, b.hipY - o.hipY));
            }
         }
         each.append(String.format(Locale.ROOT, "\nmelee_walk zombie station=%d%s %s damage=%.2f ragdoll=%b placed %.2f from the player at %.0f deg of the swing, head fell %.2f at %.0f deg from the line attacker-zombie, hips at most %.2f away, lay %.2f still %.2f rise %.2f corpse %.2f", k,
               swung ? "b" : "", b.dead ? "dead" : b.down ? "down" : "staggered", b.damage, b.ragdoll, Math.hypot(ax, ay), angle(D, -D, ax, ay), Math.hypot(fx, fy), angle(ax, ay, fx, fy), b.flew, b.lay, b.still, b.rise, b.corpse));
      }
      sumHits += hit;
      sumDown += down;
      sumDead += dead;
      sumRagdolls += rag;
      sumStagger += stag;
      String line = String.format(Locale.ROOT, "\nmelee_walk swing station=%d%s weapon=%s wants=%s from=%s multi=%b zombies=%d in_reach=%d hit=%d (game counts %d) down=%d dead=%d staggered=%d ragdolls=%d damage=%.2f nearest_hips=%.2f shoved=%b tries=%d longest_frame_ms=%.1f mean_frame_ms=%.1f ragdoll_ms=%.2f", k,
            swung ? "b" : "", name(s), DOES[s.does].replace(' ', '-'), FROM[s.from], s.multi, s.zombies, inReach, hit, p.getLastHitCount(), down, dead, stag, rag, damage, near > 90F ? -1F : near, shoved, tries + 1, worstNs * 1.0E-6, frameMs / Math.max(1, frames),
            (RagdollTension.nanos() - spentNs) * 1.0E-6);
      table.append(line).append(each);
      Log.info("harness: melee walk:" + line.substring(1).replace("melee_walk", ""));
   }

   /** Degrees from (ax, ay) to (bx, by), positive to the right of somebody who looks along the first. */
   private static double angle(float ax, float ay, float bx, float by) {
      return Math.toDegrees(Math.atan2(ax * by - ay * bx, ax * bx + ay * by));
   }

   private static String totals() {
      return String.format(Locale.ROOT, "swings=%d shoves_instead=%d hit_nobody=%d stuck=%d hits=%d down=%d dead=%d staggered=%d ragdolls=%d", swings, shoves, missed, stuck, sumHits, sumDown, sumDead, sumStagger, sumRagdolls);
   }

   static String summary() {
      return on ? "\nmelee_walk " + totals() + table : "";
   }
}
