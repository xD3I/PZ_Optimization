package pzopt;

import java.lang.reflect.Method;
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

/**
 * Harness rig {@code ragdoll_rig=N} (2026-12-17, ragdollJoints / ragdollMuscles): N rows of six zombies in front of the player, each zombie
 * shot dead by the game's own hit code on a fixed body part at a fixed time, so two runs fall shot for shot. Row 1 faces the
 * shooter, row 2 stands sideways, row 3 turns its back, row 4 walks. {@code ragdoll_rig_weapon} (Base.AssaultRifle), {@code ragdoll_rig_gap_ms}
 * (900) between shots. Several weapons (comma separated) take a row each, every row facing the shooter; a shotgun's hit is {@code ragdoll_rig_pellets} (7) calls
 * of the hit code, as CombatManager makes one per pellet: four on the aimed part, the others beside it. The shots are logged with their epoch time for the side-by-side video; the route must not move the player.
 */
final class RagdollRig {
   private static final int ROW = 6;
   private static final RagdollBodyPart[] PARTS = {RagdollBodyPart.BODYPART_SPINE, RagdollBodyPart.BODYPART_LEFT_UPPER_LEG, RagdollBodyPart.BODYPART_HEAD,
         RagdollBodyPart.BODYPART_RIGHT_UPPER_ARM, RagdollBodyPart.BODYPART_PELVIS, RagdollBodyPart.BODYPART_RIGHT_LOWER_LEG};
   private static int rows = -1; // -1 = flags not read yet, 0 = off
   private static long nextNs, gapNs;
   private static int row, shot, kills, ragdolls;
   private static boolean spawned;
   private static int px, py, pz;
   private static HandWeapon weapon;
   private static HandWeapon[] weapons;
   private static int pellets;
   private static final RagdollBodyPart[] BESIDE = {RagdollBodyPart.BODYPART_SPINE, RagdollBodyPart.BODYPART_LEFT_LOWER_ARM, RagdollBodyPart.BODYPART_PELVIS};
   private static Method hit;
   private static final ArrayList<IsoZombie> line = new ArrayList<>();

   private RagdollRig() {
   }

   static boolean active() {
      return rows < 0 ? Integer.parseInt(HarnessFlags.get("ragdoll_rig", "0").trim()) > 0 : rows > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (rows == 0) {
         return;
      }
      try {
         if (rows < 0) {
            rows = Integer.parseInt(HarnessFlags.get("ragdoll_rig", "0").trim());
            if (rows > 0) {
               start(p);
               nextNs = nowNs + 3_000_000_000L;
            }
            return;
         }
         RagdollWatch.tick(nowNs);
         p.setForwardDirection(0.7071F, 0.7071F); // at the row: what is outside the view cone is not drawn
         hold();
         if (nowNs < nextNs || row >= rows) {
            return;
         }
         if (!spawned) {
            clear();
            spawn();
            spawned = true;
            shot = 0;
            nextNs = nowNs + 2_500_000_000L;
         } else if (shot < line.size()) {
            shoot(p, line.get(shot), PARTS[shot % PARTS.length]);
            shot++;
            nextNs = nowNs + (shot < line.size() ? gapNs : 4_000_000_000L);
         } else {
            spawned = false;
            row++;
         }
      } catch (Throwable t) {
         Log.warn("harness: ragdoll rig: " + t);
         rows = 0;
      }
   }

   private static void start(IsoPlayer p) throws ReflectiveOperationException {
      gapNs = (long)(Float.parseFloat(HarnessFlags.get("ragdoll_rig_gap_ms", "900")) * 1e6);
      zombie.SystemDisabler.zombiesDontAttack = true;
      px = p.getXi();
      py = p.getYi();
      pz = (int)p.getZ();
      String type = HarnessFlags.get("ragdoll_rig_weapon", "Base.AssaultRifle").trim();
      String[] types = type.split(",");
      pellets = Integer.parseInt(HarnessFlags.get("ragdoll_rig_pellets", "7").trim());
      weapons = new HandWeapon[types.length];
      for (int i = 0; i < types.length; i++) {
         if (!(p.getInventory().AddItem(types[i].trim()) instanceof HandWeapon w)) {
            throw new IllegalArgumentException(types[i] + " is not a weapon");
         }
         weapons[i] = w;
      }
      hold(p, 0);
      hit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, zombie.characters.IsoGameCharacter.class, zombie.characters.IsoGameCharacter.class,
            RagdollBodyPart.class, ShotDirection.class);
      hit.setAccessible(true);
      RagdollWatch.start();
      clear();
      Log.info("harness: ragdoll rig: " + rows + " rows at " + px + "," + py + " " + type + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES);
   }

   /** Every zombie and corpse that is not part of the row goes. */
   private static void clear() {
      IsoCell cell = IsoWorld.instance.currentCell;
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         if (!line.contains(z)) {
            z.removeFromWorld();
            z.removeFromSquare();
         }
      }
      for (int y = py - 12; y <= py + 12; y++) {
         for (int x = px - 12; x <= px + 12; x++) {
            var g = cell.getGridSquare(x, y, pz);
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

   /** A row across the screen below the player (one step of it = one square right and one up the map), so nobody hides another. */
   private static void spawn() {
      line.clear();
      for (int i = 0; i < ROW; i++) {
         var list = LuaManager.GlobalObject.addZombiesInOutfit(px - 1 + i, py + 4 - i, pz, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: ragdoll rig: no zombie at " + (px - 1 + i) + "," + (py + 4 - i));
            continue;
         }
         IsoZombie z = list.get(0);
         z.setUseless(row != 3 || weapons.length > 1);
         line.add(z);
      }
   }

   private static void hold(IsoPlayer p, int row) {
      HandWeapon w = weapons[row % weapons.length];
      if (w != weapon) {
         weapon = w;
         p.setPrimaryHandItem(w);
         p.setSecondaryHandItem(w.isTwoHandWeapon() ? w : null);
      }
   }

   /** The standing rows keep their facing until they are shot. */
   private static void hold() {
      for (int i = shot; i < line.size(); i++) {
         IsoZombie z = line.get(i);
         int face = weapons.length > 1 ? 0 : row;
         if (!z.isDead() && face < 3) {
            z.setForwardDirection(face == 0 ? -0.7071F : 0.7071F, face == 2 ? 0.7071F : -0.7071F); // to the shooter, across the screen, to the camera
         }
      }
   }

   private static void shoot(IsoPlayer p, IsoZombie z, RagdollBodyPart part) throws ReflectiveOperationException {
      hold(p, row);
      BallisticsTarget t = z.ensureExistsBallisticsTarget(z); // as the aiming code keeps one for every zombie under the sights
      t.add();
      boolean can = z.canRagdoll();
      z.setUsePhysicHitReaction(can);
      boolean turned = weapons.length == 1;
      z.setHitFromBehind(turned && row == 2);
      int n = weapon.isRangeFalloff() ? pellets : 1;
      z.Hit(weapon, p, 10F, false, 1F, false); // also hits the part the sights are on: dropped, the rig picks the parts
      z.setUsePhysicHitReaction(can);
      t.setCombatDamageDataProcessed(true);
      for (int i = n * 2 - 1; i >= 0; i--) { // the aimed part last: the one the game pushes; each twice, as the game does
         hit.invoke(CombatManager.getInstance(), weapon, p, z, i / 2 < 4 ? part : BESIDE[i / 2 % BESIDE.length], turned && row == 1 ? ShotDirection.LEFT : ShotDirection.NORTH);
      }
      ragdolls += can ? 1 : 0;
      kills += z.isDead() || z.getHealth() <= 0F ? 1 : 0;
      Log.info(String.format(Locale.ROOT, "harness: ragdoll rig: shot t=%d row=%d i=%d part=%s weapon=%s hits=%d canRagdoll=%b health=%.2f state=%s", System.currentTimeMillis(), row, shot, part, weapon.getFullType(), n, can,
            z.getHealth(), z.getCurrentActionContextStateName()));
   }

   static String summary() {
      return rows > 0 ? "\nragdoll_rig=rows " + row + " shots killed " + kills + " could ragdoll " + ragdolls : "";
   }
}
