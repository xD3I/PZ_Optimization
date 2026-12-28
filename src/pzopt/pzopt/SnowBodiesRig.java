package pzopt;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import zombie.CombatManager;
import zombie.Lua.LuaManager;
import zombie.characters.CheatType;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.AnimalDefinitions;
import zombie.characters.animals.IsoAnimal;
import zombie.combat.ShotDirection;
import zombie.core.physics.RagdollBodyPart;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code snow_bodies=N} (2026-12-28, groundTracksBodies): bodies round the player on the ground he stands on (snow: {@code season=winter snow=100}).
 * A zombie each: shot dead, knocked down (it gets up again), struck dead, shot in the leg, and an animal ({@code snow_bodies_animal=sow}); then the player himself
 * falls. At {@code snow_bodies_clear} (16) seconds all but the player are taken out of the world, so that the prints lie open. N = how many of these six to use.
 * {@code snow_bodies_crowd=N}: N zombies in a field in front of the player that all die at second 6 instead (the hitch check).
 */
final class SnowBodiesRig {
   private SnowBodiesRig() {
   }

   private static final float[][] AT = {{-2.1F, 0.4F}, {0.2F, -2.0F}, {2.2F, -0.3F}, {0.6F, 2.3F}, {-1.9F, 2.6F}};
   private static int count = -1, crowd, step;
   private static long startNs;
   private static double clearAt;
   private static final IsoZombie[] z = new IsoZombie[4];
   private static final ArrayList<IsoZombie> field = new ArrayList<>();
   private static IsoAnimal animal;
   private static HandWeapon gun;
   private static Method processHit;

   static boolean active() {
      return count < 0 ? !HarnessFlags.get("snow_bodies", "").isBlank() || !HarnessFlags.get("snow_bodies_crowd", "").isBlank() : count > 0 || crowd > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (count == 0 && crowd == 0) {
         return;
      }
      try {
         if (count < 0) {
            count = Integer.parseInt(HarnessFlags.get("snow_bodies", "0").trim());
            crowd = Integer.parseInt(HarnessFlags.get("snow_bodies_crowd", "0").trim());
            clearAt = Double.parseDouble(HarnessFlags.get("snow_bodies_clear", "16"));
            if (active()) {
               start(p, nowNs);
            }
            return;
         }
         double t = (nowNs - startNs) / 1e9;
         if (crowd > 0) {
            crowd(p, t);
         } else {
            scene(p, t);
         }
      } catch (Throwable e) {
         Log.warn("harness: snow bodies: " + e);
         count = crowd = 0;
      }
   }

   private static void start(IsoPlayer p, long nowNs) throws ReflectiveOperationException {
      startNs = nowNs;
      zombie.SystemDisabler.zombiesDontAttack = true;
      p.getCheats().set(CheatType.GOD_MODE, true);
      gun = (HandWeapon)p.getInventory().AddItem("Base.AssaultRifle");
      p.setPrimaryHandItem(null);
      p.setSecondaryHandItem(null);
      processHit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, IsoGameCharacter.class, IsoGameCharacter.class, RagdollBodyPart.class, ShotDirection.class);
      processHit.setAccessible(true);
      remove(p, true);
      log("start at " + p.getX() + "," + p.getY());
   }

   private static void log(String s) {
      Log.info("harness: snow bodies: t=" + System.currentTimeMillis() + " " + s);
   }

   private static boolean due(int n, double t, double at) {
      if (step == n && t >= at) {
         step++;
         return true;
      }
      return false;
   }

   private static void scene(IsoPlayer p, double t) {
      if (due(0, t, 1.0)) {
         for (int i = 0; i < Math.min(4, count); i++) {
            z[i] = spawn(p.getX() + AT[i][0], p.getY() + AT[i][1]);
            z[i].setForwardDirection(i == 0 ? 0.7F : i == 1 ? -1F : i == 2 ? 0F : 0.4F, i == 0 ? 0.7F : i == 1 ? 0.2F : i == 2 ? 1F : -0.9F);
         }
         if (count > 4) {
            String type = HarnessFlags.get("snow_bodies_animal", "sow").trim();
            AnimalDefinitions d = AnimalDefinitions.getDef(type);
            if (d == null) {
               log("no animal " + type);
            } else {
               animal = new IsoAnimal(IsoWorld.instance.currentCell, (int)Math.floor(p.getX() + AT[4][0]), (int)Math.floor(p.getY() + AT[4][1]), 0, type, d.getRandomBreed());
               animal.addToWorld();
            }
         }
      }
      if (due(1, t, 3.0) && z[0] != null) {
         shoot(p, z[0], RagdollBodyPart.BODYPART_SPINE, true);
      }
      if (due(2, t, 3.6) && z[1] != null) {
         z[1].setUseless(false); // (a useless one never gets up)
         log("knocked down " + RagdollMeleeRig.blow(p, z[1], RagdollMeleeRig.KNOCK[1], false, 0.3F, -0.95F));
      }
      if (due(3, t, 4.2) && z[2] != null) {
         log("struck dead " + RagdollMeleeRig.blow(p, z[2], RagdollMeleeRig.KILL[1], true, 0.9F, -0.4F));
      }
      if (due(4, t, 4.8) && z[3] != null) {
         shoot(p, z[3], RagdollBodyPart.BODYPART_LEFT_UPPER_LEG, true);
      }
      if (animal != null && step <= 5) { // it stays where the picture is
         animal.setX(p.getX() + AT[4][0]);
         animal.setY(p.getY() + AT[4][1]);
      }
      if (due(5, t, 5.4) && animal != null) {
         animal.setHealth(0F);
         animal.Kill(p);
         log("animal " + animal.getX() + "," + animal.getY());
      }
      if (due(6, t, clearAt)) {
         where(p);
         remove(p, true);
         log("all taken away; " + SnowBodies.stats());
      }
      if (due(7, t, clearAt + 5.0) && count > 5) {
         p.setBumpStaggered(true);
         p.setBumpFall(true);
         p.setBumpFallType("pushedFront");
         p.setBumpType("stagger");
         p.setBumpDone(false);
         log("the player falls");
      }
   }

   private static void crowd(IsoPlayer p, double t) {
      if (due(0, t, 1.0)) {
         int side = (int)Math.ceil(Math.sqrt(crowd));
         for (int i = 0; i < crowd; i++) {
            field.add(spawn(p.getX() + 2F + i % side * 0.9F, p.getY() - 1F - i / side * 0.9F));
         }
      }
      if (due(1, t, 6.0)) {
         for (IsoZombie o : field) {
            shoot(p, o, RagdollBodyPart.BODYPART_SPINE, true);
         }
         log(field.size() + " shot at once; " + SnowBodies.stats());
      }
      if (due(2, t, 14.0)) {
         log(SnowBodies.stats());
      }
      if (due(3, t, clearAt)) {
         remove(p, true);
         log("all taken away; " + SnowBodies.stats());
      }
   }

   private static IsoZombie spawn(float x, float y) {
      var list = LuaManager.GlobalObject.addZombiesInOutfit((int)Math.floor(x), (int)Math.floor(y), 0, 1, null, 50);
      IsoZombie o = list.get(0);
      o.setX(x);
      o.setY(y);
      o.setUseless(true);
      return o;
   }

   private static void shoot(IsoPlayer p, IsoZombie o, RagdollBodyPart part, boolean kill) {
      try {
         o.ensureExistsBallisticsTarget(o).add();
         o.setUsePhysicHitReaction(o.canRagdoll());
         o.setHitFromBehind(false);
         processHit.invoke(CombatManager.getInstance(), gun, p, o, part, ShotDirection.NORTH);
         o.Hit(gun, p, kill ? 10F : 0.5F, false, 1F, false);
         if (crowd == 0) {
            log("shot dead=" + o.isDead() + " canRagdoll=" + o.canRagdoll());
         }
      } catch (ReflectiveOperationException e) {
         throw new IllegalStateException(e);
      }
   }

   private static void where(IsoPlayer p) {
      StringBuilder s = new StringBuilder("lying:");
      for (int y = p.getYi() - 6; y <= p.getYi() + 6; y++) {
         for (int x = p.getXi() - 6; x <= p.getXi() + 6; x++) {
            var g = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
            for (int i = 0; g != null && i < g.getStaticMovingObjects().size(); i++) {
               if (g.getStaticMovingObjects().get(i) instanceof IsoDeadBody b) {
                  s.append(String.format(Locale.ROOT, " %.2f,%.2f,%.2f%s", b.getX(), b.getY(), b.getZ(), b.isAnimal() ? " animal" : ""));
               }
            }
         }
      }
      if (z[1] != null) {
         s.append(String.format(Locale.ROOT, "; knocked down: %.2f,%.2f %s", z[1].getX(), z[1].getY(), z[1].getCurrentActionContextStateName()));
      }
      log(s.toString());
   }

   private static void remove(IsoPlayer p, boolean all) {
      for (IsoZombie o : new ArrayList<>(IsoWorld.instance.currentCell.getZombieList())) {
         o.removeFromWorld();
         o.removeFromSquare();
      }
      for (int y = p.getYi() - 40; y <= p.getYi() + 40; y++) {
         for (int x = p.getXi() - 40; x <= p.getXi() + 40; x++) {
            var g = IsoWorld.instance.currentCell.getGridSquare(x, y, 0);
            if (g != null && !g.getStaticMovingObjects().isEmpty()) {
               for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                  if (o instanceof IsoDeadBody b) {
                     g.removeCorpse(b, false);
                  }
               }
            }
         }
      }
   }
}
