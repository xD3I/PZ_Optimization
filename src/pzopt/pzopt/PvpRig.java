package pzopt;

import java.util.Locale;
import zombie.CombatManager;
import zombie.characters.CheatType;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCamera;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoUtils;

/**
 * Harness rig {@code pvp_rig=shoot|victim} (2026-12-23, harness/mp/pvp-mp.sh): one player shoots another in multiplayer,
 * through the game's own input (the mouse on the target, right button held, left pressed) and the real packets. The shooter
 * takes the firearm the server gave it ({@code additem}); from {@code pvp_after} (6) seconds after it sees the other player
 * it fires {@code pvp_shots} (4) rounds {@code pvp_gap} (5) seconds apart, with {@code pvp_kill} (false) then one a second until
 * the other is dead. Both sides take their god mode and invisibility off. Either side logs what its own liquid did
 * ({@code harness: pvp: blood ...}) and takes game screenshots 0.12, 0.5 and 3 s after a hit (Screenshots/pzopt-pvp-NN-*.png).
 */
final class PvpRig {
   private PvpRig() {
   }

   private static String mode;
   private static long seenNs, nextNs, releaseNs, hitNs;
   private static int fired, hits, shot = 3;
   private static long wounds, bleeds;
   private static boolean wasDead, told;
   private static final zombie.iso.Vector3 bone = new zombie.iso.Vector3();
   private static final float[] SHOTS = {0.12F, 0.5F, 3F};

   static boolean active() {
      if (mode == null) {
         mode = HarnessFlags.get("pvp_rig", "").trim();
      }
      return !mode.isEmpty();
   }

   private static double number(String flag, String standard) {
      return Double.parseDouble(HarnessFlags.get(flag, standard).trim());
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (!active()) {
         return;
      }
      try {
         step(p, nowNs);
      } catch (Throwable t) {
         Log.warn("harness: pvp: " + t);
         mode = "";
      }
   }

   private static IsoPlayer other(IsoPlayer p) {
      for (IsoMovingObject o : p.getCell().getObjectList()) {
         if (o instanceof IsoPlayer q && q != p && !q.isAnimal() && !q.isLocalPlayer()) {
            return q;
         }
      }
      return null;
   }

   private static void step(IsoPlayer p, long nowNs) {
      if (p.isGodMod() || p.isInvisible()) {
         for (CheatType c : new CheatType[] {CheatType.GOD_MODE, CheatType.INVISIBLE}) {
            p.getCheats().set(c, false);
            p.setExtraInfoFlag(c, false);
         }
         zombie.network.packets.INetworkPacket.send(zombie.network.PacketTypes.PacketType.Cheats, p);
         Log.info("harness: pvp: god mode and invisibility off: " + !p.isGodMod() + " " + !p.isInvisible());
      }
      IsoPlayer q = other(p);
      watch(p, q, nowNs);
      if (q != null && seenNs == 0L) {
         seenNs = nowNs;
         nextNs = nowNs + (long)(number("pvp_after", "6") * 1e9);
         Log.info(String.format(Locale.ROOT, "harness: pvp: %s at %.1f,%.1f sees %s at %.1f,%.1f, liquid %b bodies %b", mode, p.getX(), p.getY(), q.getUsername(), q.getX(), q.getY(), Liquid.on(), Config.LIQUID_BODIES));
      }
      if (q == null || !"shoot".equals(mode)) {
         return;
      }
      HandWeapon gun = null;
      for (InventoryItem i : p.getInventory().getItems()) {
         if (i instanceof HandWeapon w && w.isAimedFirearm()) {
            gun = w;
         }
      }
      if (gun == null) {
         if (!told) {
            told = true;
            Log.info("harness: pvp: no firearm yet");
         }
         return;
      }
      if (p.getPrimaryHandItem() != gun) {
         p.setPrimaryHandItem(gun);
         p.setSecondaryHandItem(gun.isTwoHandWeapon() ? gun : null);
         Log.info("harness: pvp: took " + gun.getFullType());
      }
      gun.setCurrentAmmoCount(Math.max(1, gun.getMaxAmmo()));
      gun.setContainsClip(true);
      gun.setRoundChambered(true);
      gun.setJammed(false);
      int shots = (int)number("pvp_shots", "4");
      if (q.isDead() || nowNs < seenNs + 2_000_000_000L || fired >= shots && !Boolean.parseBoolean(HarnessFlags.get("pvp_kill", "false").trim())) {
         Showcase.aimOverride = Showcase.holdButtons = Showcase.fireDown = false;
         return;
      }
      CombatManager.getBoneWorldPos(q, "Bip01_Spine1", bone);
      float zoom = zombie.core.Core.getInstance().getZoom(0);
      Showcase.aimXA = Math.round((IsoUtils.XToScreen(bone.x, bone.y, bone.z, 0) - IsoCamera.getOffX(0)) / zoom);
      Showcase.aimYA = Math.round((IsoUtils.YToScreen(bone.x, bone.y, bone.z, 0) - IsoCamera.getOffY(0)) / zoom);
      Showcase.aimOverride = Showcase.holdButtons = true;
      if (Showcase.fireDown) {
         if (nowNs > releaseNs) {
            Showcase.fireDown = false;
         }
      } else if (nowNs >= nextNs) {
         Showcase.fireDown = true;
         releaseNs = nowNs + 150_000_000L;
         fired++;
         nextNs = nowNs + (long)((fired < shots ? number("pvp_gap", "5") : fired == shots ? 6.0 : 1.0) * 1e9);
         Log.info(String.format(Locale.ROOT, "harness: pvp: trigger %d epoch_ms=%d aiming %b at %.1f squares, mouse %d,%d", fired, System.currentTimeMillis(), p.isAiming(), Math.hypot(q.getX() - p.getX(), q.getY() - p.getY()), Showcase.aimXA, Showcase.aimYA));
      }
   }

   /** What the liquid of this client did since the last look. */
   private static void watch(IsoPlayer p, IsoPlayer q, long nowNs) {
      IsoPlayer v = "victim".equals(mode) ? p : q;
      boolean dead = v != null && v.isDead();
      if (dead && !wasDead) {
         Log.info("harness: pvp: the victim is dead epoch_ms=" + System.currentTimeMillis());
      }
      wasDead |= dead;
      if (Liquid.wounds != wounds || Liquid.bleeds != bleeds) {
         Log.info(String.format(Locale.ROOT, "harness: pvp: blood epoch_ms=%d wounds +%d bleeds +%d (%d / %d) bodies: %s", System.currentTimeMillis(), Liquid.wounds - wounds, Liquid.bleeds - bleeds, Liquid.wounds, Liquid.bleeds, LiquidBody.stats()));
         if (nowNs - hitNs > 1_000_000_000L && shot >= SHOTS.length) {
            hitNs = nowNs;
            hits++;
            shot = 0;
         }
         wounds = Liquid.wounds;
         bleeds = Liquid.bleeds;
      }
      if (shot < SHOTS.length && hits <= 12 && nowNs - hitNs > SHOTS[shot] * 1e9) {
         String name = String.format(Locale.ROOT, "pzopt-pvp-%02d-%s.png", hits, shot == 0 ? "a" : shot == 1 ? "b" : "c");
         shot++;
         zombie.core.Core.getInstance().TakeFullScreenshot(name);
         Log.info("harness: pvp: picture " + name + " epoch_ms=" + System.currentTimeMillis());
      }
   }

   static void end() {
      if (active()) {
         Showcase.aimOverride = Showcase.holdButtons = Showcase.fireDown = false;
         Log.info("harness: pvp: end, fired " + fired + ", " + Liquid.stats());
         Log.info("harness: pvp: end, bodies: " + LiquidBody.stats());
      }
   }
}
