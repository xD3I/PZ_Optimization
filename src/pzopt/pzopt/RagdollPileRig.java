package pzopt;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Locale;
import zombie.CombatManager;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.combat.ShotDirection;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.RagdollBodyPart;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code ragdoll_pile=N} (2026-12-17, ragdollPile): N zombies stand on one spot in front of the player one after another and are shot dead there by the game's own hit
 * code, each from another side. Then what lies at the bottom is taken away, {@code ragdoll_pile_take} (6) times. Logs where every corpse lies and whether one written
 * to a save and read again is the same. {@code ragdoll_pile_gap_ms} (1300) between two shots, {@code ragdoll_pile_weapon} (Base.Pistol).
 */
final class RagdollPileRig {
   private static int zombies = -1; // -1 = flags not read yet, 0 = off
   private static long nextNs, gapNs;
   private static int px, py, pz, shot, stage, take, taken;
   private static IsoZombie one;
   private static HandWeapon weapon;
   private static Method hit;
   private static String result = "";

   private RagdollPileRig() {
   }

   static boolean active() {
      return zombies < 0 ? Integer.parseInt(HarnessFlags.get("ragdoll_pile", "0").trim()) > 0 : zombies > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (zombies == 0) {
         return;
      }
      try {
         if (zombies < 0) {
            zombies = Integer.parseInt(HarnessFlags.get("ragdoll_pile", "0").trim());
            if (zombies > 0) {
               start(p);
               nextNs = nowNs + 3_000_000_000L;
            }
            return;
         }
         RagdollWatch.tick(nowNs);
         p.setForwardDirection(1F, 0F);
         if (nowNs < nextNs) {
            return;
         }
         switch (stage) {
            case 0 -> {
               var list = LuaManager.GlobalObject.addZombiesInOutfit(px + 2, py, pz, 1, null, 50);
               one = list == null || list.isEmpty() ? null : list.get(0);
               if (one != null) {
                  one.setUseless(true);
                  one.setX(px + 2.5F + (shot % 3 - 1) * 0.12F);
                  one.setY(py + 0.5F + (shot % 2 - 0.5F) * 0.2F);
               }
               nextNs = nowNs + gapNs / 2L;
               stage = 1;
            }
            case 1 -> {
               if (one != null) {
                  shoot(p, one);
               }
               stage = ++shot < zombies ? 0 : 2;
               nextNs = nowNs + (stage == 0 ? gapNs / 2L : 7_000_000_000L);
            }
            case 2 -> {
               report("at rest");
               saved();
               stage = 3;
               nextNs = nowNs + 2_000_000_000L;
            }
            case 3 -> {
               if (taken >= take || !takeLowest()) {
                  stage = 5;
                  return;
               }
               taken++;
               stage = 4;
               nextNs = nowNs + 1_600_000_000L;
            }
            case 4 -> {
               report("after taking " + taken);
               stage = 3;
            }
            default -> {
            }
         }
      } catch (Throwable t) {
         Log.warn("harness: ragdoll pile: " + t);
         zombies = 0;
      }
   }

   private static void start(IsoPlayer p) throws ReflectiveOperationException {
      gapNs = (long)(Float.parseFloat(HarnessFlags.get("ragdoll_pile_gap_ms", "1300")) * 1e6);
      take = Integer.parseInt(HarnessFlags.get("ragdoll_pile_take", "6").trim());
      zombie.SystemDisabler.zombiesDontAttack = true;
      px = p.getXi();
      py = p.getYi();
      pz = (int)p.getZ();
      String type = HarnessFlags.get("ragdoll_pile_weapon", "Base.Pistol").trim();
      if (!(p.getInventory().AddItem(type) instanceof HandWeapon w)) {
         throw new IllegalArgumentException(type + " is not a weapon");
      }
      weapon = w;
      p.setPrimaryHandItem(w);
      p.setSecondaryHandItem(w.isTwoHandWeapon() ? w : null);
      hit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, zombie.characters.IsoGameCharacter.class, zombie.characters.IsoGameCharacter.class,
            RagdollBodyPart.class, ShotDirection.class);
      hit.setAccessible(true);
      RagdollWatch.start();
      IsoCell cell = IsoWorld.instance.currentCell;
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         z.removeFromWorld();
         z.removeFromSquare();
      }
      for (IsoDeadBody d : corpses(12)) {
         d.getSquare().removeCorpse(d, false);
      }
      Log.info("harness: ragdoll pile: " + zombies + " at " + (px + 2) + "," + py + " " + type + " pile=" + Config.RAGDOLL_PILE + " near=" + Config.PHYSICS_ORIGIN_NEAR);
   }

   private static ArrayList<IsoDeadBody> corpses(int r) {
      ArrayList<IsoDeadBody> l = new ArrayList<>();
      for (int y = py - r; y <= py + r; y++) {
         for (int x = px + 2 - r; x <= px + 2 + r; x++) {
            var g = IsoWorld.instance.currentCell.getGridSquare(x, y, pz);
            for (int i = 0; g != null && i < g.getStaticMovingObjects().size(); i++) {
               IsoMovingObject o = g.getStaticMovingObjects().get(i);
               if (o instanceof IsoDeadBody b) {
                  l.add(b);
               }
            }
         }
      }
      return l;
   }

   private static void shoot(IsoPlayer p, IsoZombie z) throws ReflectiveOperationException {
      BallisticsTarget t = z.ensureExistsBallisticsTarget(z);
      t.add();
      boolean can = z.canRagdoll();
      float x = p.getX(), y = p.getY();
      double a = shot * 2.4; // from all sides, so that they stay on the spot
      p.setX(px + 2.5F + 2.5F * (float)Math.cos(a)); // the game takes the way of the push from the shooter's place
      p.setY(py + 0.5F + 2.5F * (float)Math.sin(a));
      z.setUsePhysicHitReaction(can);
      z.Hit(weapon, p, 10F, false, 1F, false);
      z.setUsePhysicHitReaction(can);
      t.setCombatDamageDataProcessed(true);
      RagdollBodyPart part = shot % 3 == 0 ? RagdollBodyPart.BODYPART_SPINE : shot % 3 == 1 ? RagdollBodyPart.BODYPART_HEAD : RagdollBodyPart.BODYPART_PELVIS;
      hit.invoke(CombatManager.getInstance(), weapon, p, z, part, ShotDirection.NORTH);
      hit.invoke(CombatManager.getInstance(), weapon, p, z, part, ShotDirection.NORTH);
      p.setX(x);
      p.setY(y);
      Log.info(String.format(Locale.ROOT, "harness: ragdoll rig: shot t=%d row=0 i=%d part=%s canRagdoll=%b health=%.2f from %.1f,%.1f", System.currentTimeMillis(), shot, part, can, z.getHealth(), x, y));
   }

   private static void report(String when) {
      ArrayList<IsoDeadBody> l = corpses(4);
      float top = 0F;
      StringBuilder s = new StringBuilder();
      for (IsoDeadBody d : l) {
         top = Math.max(top, d.getZ() - pz);
         s.append(String.format(Locale.ROOT, " %.2f,%.2f,%.3f", d.getX() - px, d.getY() - py, d.getZ() - pz));
      }
      int live = 0;
      for (IsoZombie z : IsoWorld.instance.currentCell.getZombieList()) {
         live += Math.abs(z.getX() - px) < 8F && Math.abs(z.getY() - py) < 8F ? 1 : 0;
      }
      String line = when + ": corpses " + l.size() + ", not yet " + live + String.format(Locale.ROOT, ", highest %.3f of a level (%.2f m) | x,y,z", top, top * RagdollStairs.LEVEL);
      result += "\nragdoll_pile=" + line;
      Log.info("harness: ragdoll pile: t=" + System.currentTimeMillis() + " " + line + s);
   }

   /** One corpse through the game's own save and load. */
   private static void saved() throws java.io.IOException {
      IsoDeadBody high = null;
      for (IsoDeadBody d : corpses(4)) {
         high = high == null || d.getZ() > high.getZ() ? d : high;
      }
      if (high == null) {
         return;
      }
      IsoPlayer p = IsoPlayer.getInstance();
      String can = " | the highest: canBeGrabbed " + high.canBeGrabbed() + ", in the square's list " + high.getSquare().getDeadBodys().contains(high) + ", the mouse finds it "
            + high.isMouseOver(zombie.iso.IsoUtils.XToScreenExact(high.getX(), high.getY(), high.getZ(), 0), zombie.iso.IsoUtils.YToScreenExact(high.getX(), high.getY(), high.getZ(), 0)) + ", the corpse to pick up nearby "
            + (p.findClosestCorpseOnGroundToPickup() != null);
      ByteBuffer b = ByteBuffer.allocate(1 << 20);
      high.save(b, false);
      b.flip();
      b.get(); // serialised
      b.get(); // class id
      IsoDeadBody copy = new IsoDeadBody(IsoWorld.instance.currentCell);
      copy.load(b, IsoWorld.getWorldVersion(), false);
      int bones = high.getDiedBoneTransforms() == null ? 0 : high.getDiedBoneTransforms().length, back = copy.getDiedBoneTransforms() == null ? 0 : copy.getDiedBoneTransforms().length;
      String line = String.format(Locale.ROOT, "saved at %.3f with %d bones, loaded at %.3f with %d", high.getZ(), bones, copy.getZ(), back) + can;
      result += "\nragdoll_pile=" + line;
      Log.info("harness: ragdoll pile: " + line);
   }

   private static boolean takeLowest() {
      IsoDeadBody low = null;
      float most = -1F;
      ArrayList<IsoDeadBody> l = corpses(4);
      for (IsoDeadBody d : l) { // of those on the floor, the one nearest to the highest
         float near = 0F;
         for (IsoDeadBody o : l) {
            near += o != d && Math.hypot(o.getX() - d.getX(), o.getY() - d.getY()) < 1F ? o.getZ() - pz : 0F;
         }
         if (d.getZ() - pz < 0.035F && near > most) {
            most = near;
            low = d;
         }
      }
      if (low == null) {
         return false;
      }
      Log.info(String.format(Locale.ROOT, "harness: ragdoll pile: t=%d takes the corpse at %.2f,%.2f", System.currentTimeMillis(), low.getX() - px, low.getY() - py));
      low.getSquare().removeCorpse(low, false);
      return true;
   }

   static String summary() {
      return zombies > 0 ? result : "";
   }
}
