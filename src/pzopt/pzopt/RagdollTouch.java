package pzopt;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import zombie.CombatManager;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.network.fields.hit.HitInfo;
import zombie.combat.ShotDirection;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.RagdollBodyPart;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;

/**
 * Harness rig {@code ragdoll_touch=N} (2026-12-17): how long a ragdolling zombie cannot be hit or looted. N zombies one after another within reach of the
 * player, each shot by the game's own hit code (even ones survive and are knocked down, odd ones die); every frame the game's own targeting code is asked
 * whether a crowbar swing at the zombie would find it. {@code ragdoll_touch_s} (9) seconds each. One "touch" line per change and one "touch end" line per
 * zombie in the console; the player only turns, the swing is never made. {@code ragdoll_touch_blow=true}: struck by a melee blow or shoved instead (RagdollMeleeRig's
 * cases in turn), and {@code ragdoll_touch_stomp=true} hits every living one on the floor once more 1.5 s after it fell.
 */
final class RagdollTouch {
   private RagdollTouch() {
   }

   private static int count = -1; // -1 = flags not read yet, 0 = off
   private static int index;
   private static long spawnNs, shotNs, lengthNs, lastNs;
   private static IsoZombie z;
   private static boolean survives, found;
   private static HandWeapon gun, bar;
   private static Method processHit;
   private static String last = "";
   private static float zMin, zMax;
   private static double noNs, floorNoNs, corpseS;
   private static double sumNo, sumCorpse, maxNo, maxCorpse;
   private static int nAlive, nDead;
   private static boolean stomped = true;
   private static double riseS = -1.0;

   static boolean active() {
      return count < 0 ? Integer.parseInt(HarnessFlags.get("ragdoll_touch", "0").trim()) > 0 : count > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (count == 0) {
         return;
      }
      try {
         if (count < 0) {
            count = Integer.parseInt(HarnessFlags.get("ragdoll_touch", "0").trim());
            if (count > 0) {
               start(p);
               spawnNs = nowNs + 2_000_000_000L;
            }
            return;
         }
         if (index >= count) {
            return;
         }
         if (z == null) {
            if (nowNs >= spawnNs) {
               spawn(p, nowNs);
            }
            return;
         }
         if (shotNs == 0L) {
            z.setForwardDirection(-0.7071F, -0.7071F);
            face(p, z.getX(), z.getY());
            if (nowNs - spawnNs > 1_200_000_000L) {
               shoot(p, nowNs);
            }
            return;
         }
         sample(p, nowNs);
         if (nowNs - shotNs > lengthNs) {
            end(p, nowNs);
         }
      } catch (Throwable t) {
         Log.warn("harness: ragdoll touch: " + t);
         count = 0;
      }
   }

   private static void start(IsoPlayer p) throws ReflectiveOperationException {
      lengthNs = (long)(Float.parseFloat(HarnessFlags.get("ragdoll_touch_s", "9")) * 1e9);
      zombie.SystemDisabler.zombiesDontAttack = true;
      gun = (HandWeapon)p.getInventory().AddItem("Base.AssaultRifle");
      bar = (HandWeapon)p.getInventory().AddItem("Base.Crowbar");
      p.setPrimaryHandItem(bar);
      p.setSecondaryHandItem(null);
      processHit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, zombie.characters.IsoGameCharacter.class, zombie.characters.IsoGameCharacter.class,
            RagdollBodyPart.class, ShotDirection.class);
      processHit.setAccessible(true);
      RagdollWatch.start();
      clear(p);
      Log.info("harness: ragdoll touch: " + count + " zombies at " + p.getX() + "," + p.getY() + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES);
   }

   private static void clear(IsoPlayer p) {
      for (IsoZombie o : new ArrayList<>(IsoWorld.instance.currentCell.getZombieList())) {
         o.removeFromWorld();
         o.removeFromSquare();
      }
      for (int y = -6; y <= 6; y++) {
         for (int x = -6; x <= 6; x++) {
            var g = IsoWorld.instance.currentCell.getGridSquare(p.getXi() + x, p.getYi() + y, (int)p.getZ());
            if (g != null) {
               for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                  if (o instanceof zombie.iso.objects.IsoDeadBody b) {
                     g.removeCorpse(b, false);
                  }
               }
            }
         }
      }
   }

   private static void spawn(IsoPlayer p, long nowNs) {
      clear(p);
      var list = LuaManager.GlobalObject.addZombiesInOutfit(p.getXi() + 1, p.getYi(), (int)p.getZ(), 1, null, 50);
      if (list == null || list.isEmpty()) {
         throw new IllegalStateException("no zombie");
      }
      z = list.get(0);
      z.setUseless(true);
      z.setX(p.getX() + 0.8F);
      z.setY(p.getY());
      survives = index % 2 == 0;
      spawnNs = nowNs;
      shotNs = 0L;
      last = "";
      zMin = Float.MAX_VALUE;
      zMax = -Float.MAX_VALUE;
      noNs = floorNoNs = 0.0;
      corpseS = -1.0;
   }

   private static void shoot(IsoPlayer p, long nowNs) throws ReflectiveOperationException {
      if (Boolean.parseBoolean(HarnessFlags.get("ragdoll_touch_blow", "false"))) {
         var c = (survives ? RagdollMeleeRig.KNOCK : RagdollMeleeRig.KILL)[index / 2 % 4];
         float dx = z.getX() - p.getX(), dy = z.getY() - p.getY(), d = Math.max(0.01F, (float)Math.hypot(dx, dy));
         String s = RagdollMeleeRig.blow(p, z, c, !survives, dx / d, dy / d);
         p.setPrimaryHandItem(bar);
         p.setSecondaryHandItem(null);
         shotNs = lastNs = nowNs;
         stomped = !Boolean.parseBoolean(HarnessFlags.get("ragdoll_touch_stomp", "false"));
         riseS = -1.0;
         Log.info("harness: ragdoll touch: blow i=" + index + " " + c.name() + " survives=" + survives + " " + s);
         return;
      }
      BallisticsTarget t = z.ensureExistsBallisticsTarget(z);
      t.add();
      boolean can = z.canRagdoll();
      z.setUsePhysicHitReaction(can);
      z.setHitFromBehind(false);
      if (survives) {
         z.setHealth(1000F);
         z.setAlwaysKnockedDown(true);
      }
      processHit.invoke(CombatManager.getInstance(), gun, p, z, RagdollBodyPart.BODYPART_SPINE, ShotDirection.NORTH);
      z.Hit(gun, p, survives ? 0.5F : 10F, false, 1F, false);
      shotNs = lastNs = nowNs;
      Log.info(String.format(Locale.ROOT, "harness: ragdoll touch: shot i=%d survives=%b canRagdoll=%b health=%.2f dead=%b state=%s", index, survives, can, z.getHealth(), z.isDead(),
            z.getCurrentActionContextStateName()));
   }

   private static void face(IsoPlayer p, float x, float y) {
      float dx = x - p.getX(), dy = y - p.getY(), d = (float)Math.hypot(dx, dy);
      if (d > 0.01F) {
         p.setForwardDirection(dx / d, dy / d);
      }
   }

   private static void sample(IsoPlayer p, long nowNs) {
      double dt = nowNs - lastNs, t = (nowNs - shotNs) / 1e9;
      lastNs = nowNs;
      boolean inWorld = IsoWorld.instance.currentCell.getZombieList().contains(z);
      if (!inWorld) {
         if (corpseS < 0.0) {
            corpseS = t;
            Log.info(String.format(Locale.ROOT, "harness: ragdoll touch: i=%d t=%.2f corpse", index, t));
         }
         return;
      }
      if (riseS < 0.0 && String.valueOf(z.getCurrentActionContextStateName()).startsWith("getup")) {
         riseS = t;
      }
      if (!stomped && survives && t > 1.5 && z.isOnFloor()) {
         stomped = true;
         p.setAimAtFloor(true);
         p.setDoShove(true);
         p.setVariable("ZombieHitReaction", "Floor");
         z.Hit(p.bareHands, p, 0.5F, false, 1F, false);
         p.clearVariable("ZombieHitReaction");
         p.setDoShove(false);
         p.setAimAtFloor(false);
         Log.info(String.format(Locale.ROOT, "harness: ragdoll touch: stomp i=%d t=%.2f state=%s reaction=%s reanimate=%.1f", index, t, z.getCurrentActionContextStateName(), z.getHitReaction(), z.getReanimateTimer()));
      }
      var rc = z.getRagdollController();
      boolean calculated = z.isRagdoll() && rc != null && rc.getRagdollStateData().isCalculated;
      if (calculated) {
         face(p, rc.getPelvisPositionX(), rc.getPelvisPositionY());
      } else {
         face(p, z.getX(), z.getY());
      }
      CombatManager c = CombatManager.getInstance();
      p.getAttackVars().isProcessed = false;
      c.calculateAttackVars(p);
      c.calculateHitInfoList(p);
      found = false;
      var hits = p.getHitInfoList(); // Build 42.21: a PZArrayList, whose iterator throws: by index
      for (int i = 0; i < hits.size(); i++) {
         found |= ((HitInfo)hits.get(i)).getObject() == z;
      }
      zMin = Math.min(zMin, z.getZ());
      zMax = Math.max(zMax, z.getZ());
      if (!found) {
         noNs += dt;
         floorNoNs += z.isOnFloor() ? dt : 0.0;
      }
      var sq = z.getCurrentSquare();
      String why = (found ? "HITTABLE" : "REFUSED") + " ragdoll=" + z.isRagdoll() + " sim=" + z.isRagdollSimulationActive() + " floor=" + z.isOnFloor() + " dead=" + z.isDead()
            + " aimFloor=" + p.getAttackVars().aimAtFloor + " shove=" + p.getAttackVars().doShove + " zfloor=" + (int)Math.floor(z.getZ()) + " square=" + (sq == null ? "null" : String.valueOf(sq.getZ()))
            + " state=" + z.getCurrentActionContextStateName() + " reaction=" + z.getHitReaction();
      if (!why.equals(last)) {
         last = why;
         Log.info(String.format(Locale.ROOT, "harness: ragdoll touch: i=%d t=%.2f z=%.2f dist=%.2f %s", index, t, z.getZ(), Math.hypot(z.getX() - p.getX(), z.getY() - p.getY()), why));
      }
   }

   private static void end(IsoPlayer p, long nowNs) {
      Log.info(String.format(Locale.ROOT, "harness: ragdoll touch: end i=%d survives=%b refused_s=%.2f refused_on_floor_s=%.2f rise_s=%.2f corpse_s=%.2f z=%.2f..%.2f", index, survives, noNs / 1e9,
            floorNoNs / 1e9, riseS, corpseS, zMin, zMax));
      if (survives) {
         nAlive++;
         sumNo += noNs / 1e9;
         maxNo = Math.max(maxNo, noNs / 1e9);
      } else {
         nDead++;
         double c = corpseS < 0.0 ? (nowNs - shotNs) / 1e9 : corpseS;
         sumCorpse += c;
         maxCorpse = Math.max(maxCorpse, c);
      }
      z = null;
      index++;
      spawnNs = nowNs + 300_000_000L;
      clear(p);
   }

   static String summary() {
      return count > 0 ? String.format(Locale.ROOT, "%nragdoll_touch=living %d refused_s mean %.2f max %.2f; dead %d corpse_s mean %.2f max %.2f", nAlive, sumNo / Math.max(1, nAlive), maxNo,
            nDead, sumCorpse / Math.max(1, nDead), maxCorpse) : "";
   }
}
