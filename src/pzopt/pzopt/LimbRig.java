package pzopt;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Locale;
import zombie.CombatManager;
import zombie.Lua.LuaManager;
import zombie.characters.IsoGameCharacter;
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
 * Harness rig {@code limb_rig=1:leg,4:leg,1:arm,bomb,axe,pistol,away} (2026-12-17, ragdollLimbs), one round each. {@code <metres>:leg} / {@code :arm} = zombies that
 * far in front of the player, shot with a shotgun through the game's own hit code at the left thigh and the right calf / the left upper arm, the head and the right
 * forearm, with as many pellets on them as the game gives at that distance ({@link #pellets}). {@code axe} / {@code pistol} = a row of six, a critical hit with
 * {@code limb_rig_axe} (Base.Axe) / one 9 mm each. {@code bomb} = a pipe bomb in a group of twenty, 0.7 to 4.5 squares away from it. {@code away} = the player 300
 * squares off and back, so the place is saved and loaded, with the bodies and limbs of the round before. The bodies stay {@code limb_rig_rest_s} (6) after the last
 * one. {@code cut:Katana} = {@code axe} with that weapon. {@code loot} = the halved bodies lying there are looted one by one. {@code <metres>:waist} = the chest and the belly (ragdollHalves). {@code run:pistol} / {@code run:gun} / {@code run:axe} = six sprinters come at the player, each is
 * shot in the chest or struck {@code limb_rig_near} (4) squares away (ragdollMomentum). {@code aim} = real shots: the player holds the sights on a calf, a thigh, the place between the legs, an arm, the belly and the head of one zombie at a time,
 * {@code limb_rig_far} (1,2,3,4,6) squares away, and pulls the trigger once; the log's {@code ragdollLimbs: shell} lines say how many pellets met which part. Every shot is an event of its own in the log ({@code round=}), the bomb too.
 */
final class LimbRig {
   private static final RagdollBodyPart[] ROW = {RagdollBodyPart.BODYPART_LEFT_UPPER_ARM, RagdollBodyPart.BODYPART_RIGHT_LOWER_ARM, RagdollBodyPart.BODYPART_HEAD,
         RagdollBodyPart.BODYPART_LEFT_UPPER_LEG, RagdollBodyPart.BODYPART_RIGHT_LOWER_LEG, RagdollBodyPart.BODYPART_RIGHT_UPPER_ARM};
   private static final RagdollBodyPart[] LEG = {RagdollBodyPart.BODYPART_LEFT_UPPER_LEG, RagdollBodyPart.BODYPART_RIGHT_LOWER_LEG};
   private static final RagdollBodyPart[] ARM = {RagdollBodyPart.BODYPART_LEFT_UPPER_ARM, RagdollBodyPart.BODYPART_HEAD, RagdollBodyPart.BODYPART_RIGHT_LOWER_ARM};
   private static final float[] RINGS = {0.7F, 0.8F, 1F, 1.2F, 1.2F, 1.4F, 1.5F, 1.7F, 1.8F, 2F, 2F, 2.2F, 2.4F, 2.6F, 2.8F, 3F, 3.3F, 3.6F, 4F, 4.5F};
   private static final RagdollBodyPart[] WAIST = {RagdollBodyPart.BODYPART_SPINE, RagdollBodyPart.BODYPART_PELVIS}, CHEST = {RagdollBodyPart.BODYPART_SPINE};
   private static RagdollBodyPart[] parts = ROW;
   private static boolean running;
   private static int event;
   private static String[] rounds; // null = flags not read yet
   private static int round, shot, kills, stage;
   private static long nextNs, gapNs, restNs;
   private static int px, py, pz;
   private static float x0, y0;
   private static HandWeapon gun, axe, pistol, blade;
   private static Method hit;
   private static final ArrayList<IsoZombie> line = new ArrayList<>();

   private LimbRig() {
   }

   static boolean active() {
      return rounds == null ? !HarnessFlags.get("limb_rig", "").isBlank() : rounds.length > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (rounds != null && rounds.length == 0) {
         return;
      }
      try {
         if (rounds == null) {
            String flag = HarnessFlags.get("limb_rig", "").trim();
            rounds = flag.isEmpty() ? new String[0] : flag.split(",");
            if (rounds.length > 0) {
               start(p);
               nextNs = nowNs + 2_500_000_000L;
            }
            return;
         }
         if (stage < 10) {
            p.setForwardDirection(-0.7071F, -0.7071F);
         }
         for (int i = shot; i < line.size(); i++) {
            if (!running && !line.get(i).isDead()) {
               line.get(i).setForwardDirection(0.7071F, 0.7071F);
            }
         }
         if (aimed != null) {
            sights(p);
         }
         if (nowNs < nextNs || round >= rounds.length) {
            return;
         }
         String what = rounds[round].trim();
         if (what.equals("away")) {
            switch (stage) {
               case 0 -> {
                  Log.info("harness: limb rig: away t=" + System.currentTimeMillis() + RagdollLimbs.stats());
                  line.clear();
                  move(p, x0 - 300F, y0);
                  nextNs = nowNs + 7_000_000_000L;
                  stage = 10;
               }
               case 10 -> {
                  Log.info("harness: limb rig: there" + RagdollLimbs.stats());
                  move(p, x0, y0);
                  nextNs = nowNs + 8_000_000_000L;
                  stage = 11;
               }
               default -> {
                  Log.info("harness: limb rig: back t=" + System.currentTimeMillis() + RagdollLimbs.stats());
                  stage = 0;
                  round++;
                  nextNs = nowNs + 3_000_000_000L;
               }
            }
            return;
         }
         if (what.equals("loot")) {
            if (loot(p, nowNs)) {
               stage = 0;
               round++;
               nextNs = nowNs + 2_000_000_000L;
            }
            return;
         }
         if (what.equals("aim")) {
            if (aim(p, nowNs)) {
               stage = 0;
               round++;
            }
            return;
         }
         if (stage == 0) {
            clear();
            spawn(what);
            shot = 0;
            stage = 1;
            nextNs = nowNs + 1_800_000_000L;
         } else if (what.equals("bomb") && shot < line.size()) {
            bomb(p);
            shot = line.size();
            nextNs = nowNs + restNs;
         } else if (running && shot < line.size()) {
            meet(p, nowNs, what.substring(4));
         } else if (shot < line.size()) {
            kill(p, line.get(shot), parts[shot % parts.length], what);
            shot++;
            nextNs = nowNs + (shot < line.size() ? gapNs : restNs);
         } else {
            stage = 0;
            round++;
         }
      } catch (Throwable t) {
         Log.warn("harness: limb rig: " + t);
         rounds = new String[0];
      }
   }

   private static float[] far;
   private static final String[][] AT = {{"Bip01_L_Calf"}, {"Bip01_R_Thigh", "Bip01_R_Calf"}, {"Bip01_L_Calf", "Bip01_R_Calf"}, {"Bip01_L_Forearm"}, {"Bip01_Spine"}, {"Bip01_Head"}};
   private static final String[] CALLED = {"calf", "thigh", "legs", "arm", "belly", "head"};
   private static IsoZombie aimed;
   private static final zombie.iso.Vector3 bone = new zombie.iso.Vector3();

   private static final ArrayList<zombie.iso.objects.IsoDeadBody> bodies = new ArrayList<>();

   /** The player goes to every corpse without its upper half and takes everything off it with the game's own Loot all (pzopt_harness_loot.lua answers). */
   private static boolean loot(IsoPlayer p, long nowNs) {
      if (stage < 20) {
         bodies.clear();
         for (int y = (int)y0 - 9; y <= (int)y0 + 9; y++) {
            for (int x = (int)x0 - 9; x <= (int)x0 + 9; x++) {
               var g = IsoWorld.instance.currentCell.getGridSquare(x, y, pz);
               for (int i = 0; g != null && i < g.getStaticMovingObjects().size(); i++) {
                  if (g.getStaticMovingObjects().get(i) instanceof zombie.iso.objects.IsoDeadBody b && (RagdollLimbs.mask(b) & 1 << LimbCut.WAIST) != 0) {
                     bodies.add(b);
                  }
               }
            }
         }
         Log.info("harness: limb rig: loot: " + bodies.size() + " halved bodies");
         stage = 20;
      } else if (stage == 21) { // it stands there and the loot window has seen the body
         LuaManager.env.rawset("PzoptLootBody", bodies.get(0));
         stage = 22;
         return false;
      } else if (stage == 22) {
         if (LuaManager.env.rawget("PzoptLootBody") != null) {
            return false; // still at it
         }
         var b = bodies.remove(0);
         Log.info("harness: limb rig: looted: left=" + (b.getContainer() == null ? -1 : b.getContainer().getItems().size()) + " worn=" + b.getWornItems().size() + " cut=" + Integer.toBinaryString(RagdollLimbs.mask(b))
               + " there=" + (b.getSquare() != null && b.getSquare().getStaticMovingObjects().contains(b)));
         stage = 20;
      }
      if (bodies.isEmpty()) {
         move(p, x0, y0);
         return true;
      }
      var b = bodies.get(0);
      move(p, b.getX() + 0.8F, b.getY() + 0.8F);
      stage = 21;
      nextNs = nowNs + 1_500_000_000L;
      return false;
   }

   /** The game's mouse on the bone, the right button held (zombie.input.Mouse override, as Showcase). */
   private static void sights(IsoPlayer p) {
      float x = 0F, y = 0F, z = 0F;
      String[] at = AT[shot % AT.length];
      for (String b : at) {
         CombatManager.getBoneWorldPos(aimed, b, bone);
         x += bone.x / at.length;
         y += bone.y / at.length;
         z += bone.z / at.length;
      }
      float zoom = zombie.core.Core.getInstance().getZoom(0);
      Showcase.aimXA = Math.round((zombie.iso.IsoUtils.XToScreen(x, y, z, 0) - zombie.iso.IsoCamera.getOffX(0)) / zoom);
      Showcase.aimYA = Math.round((zombie.iso.IsoUtils.YToScreen(x, y, z, 0) - zombie.iso.IsoCamera.getOffY(0)) / zoom);
      Showcase.aimOverride = Showcase.holdButtons = true;
   }

   private static boolean aim(IsoPlayer p, long nowNs) {
      switch (stage) {
         case 0 -> {
            if (far == null) {
               String[] f = HarnessFlags.get("limb_rig_far", "1,2,3,4,6").split(",");
               far = new float[f.length];
               for (int i = 0; i < f.length; i++) {
                  far[i] = Float.parseFloat(f[i].trim());
               }
            }
            if (shot >= far.length * AT.length) {
               shot = 0;
               return true;
            }
            clear();
            float d = far[shot / AT.length];
            spawn(x0 - 0.7071F * d, y0 - 0.7071F * d);
            hold(p, gun);
            gun.setCurrentAmmoCount(gun.getMaxAmmo());
            gun.setRoundChambered(true);
            gun.setJammed(false);
            nextNs = nowNs + 500_000_000L;
            stage = 1;
         }
         case 1 -> {
            aimed = line.isEmpty() ? null : line.get(0);
            nextNs = nowNs + 1_000_000_000L;
            stage = 2;
         }
         case 2 -> {
            if (aimed != null) {
               aimed.setHealth(0.01F);
               Log.info(String.format(Locale.ROOT, "harness: limb rig: kill t=%d round=%d aim %s at %.1f m, real %.2f aiming=%b", System.currentTimeMillis(), event++, CALLED[shot % AT.length], far[shot / AT.length],
                     Math.hypot(aimed.getX() - p.getX(), aimed.getY() - p.getY()), p.isAiming()));
            }
            Showcase.fireDown = true;
            nextNs = nowNs + 150_000_000L;
            stage = 3;
         }
         case 3 -> {
            Showcase.fireDown = false;
            nextNs = nowNs + 700_000_000L;
            stage = 4;
         }
         default -> {
            Log.info("harness: limb rig: dead=" + (aimed != null && aimed.isDead()) + " rounds left=" + gun.getCurrentAmmoCount());
            aimed = null;
            Showcase.aimOverride = Showcase.holdButtons = false;
            shot++;
            stage = 0;
         }
      }
      return false;
   }

   private static void start(IsoPlayer p) throws ReflectiveOperationException {
      gapNs = (long)(Float.parseFloat(HarnessFlags.get("limb_rig_gap_ms", "1100")) * 1e6);
      restNs = (long)(Float.parseFloat(HarnessFlags.get("limb_rig_rest_s", "6")) * 1e9);
      zombie.SystemDisabler.zombiesDontAttack = true;
      p.setGodMod(true); // the bomb goes off 6 squares away: the player stays safe whatever the harness mode
      px = p.getXi();
      py = p.getYi();
      pz = (int)p.getZ();
      x0 = p.getX();
      y0 = p.getY();
      gun = weapon(p, HarnessFlags.get("limb_rig_gun", "Base.Shotgun"));
      axe = weapon(p, HarnessFlags.get("limb_rig_axe", "Base.Axe"));
      pistol = weapon(p, "Base.Pistol");
      hit = CombatManager.class.getDeclaredMethod("processTargetedHit", HandWeapon.class, IsoGameCharacter.class, IsoGameCharacter.class, RagdollBodyPart.class, ShotDirection.class);
      hit.setAccessible(true);
      clear();
      Log.info("harness: limb rig: " + String.join(",", rounds) + " at " + px + "," + py + " limbs=" + Config.RAGDOLL_LIMBS + " pct=" + Config.RAGDOLL_LIMBS_PCT);
   }

   private static HandWeapon weapon(IsoPlayer p, String type) {
      if (p.getInventory().AddItem(type.trim()) instanceof HandWeapon w) {
         return w;
      }
      throw new IllegalArgumentException(type + " is not a weapon");
   }

   private static void move(IsoPlayer p, float x, float y) {
      p.setX(x);
      p.setY(y);
      p.setLastX(x);
      p.setLastY(y);
      p.setNextX(x);
      p.setNextY(y);
   }

   private static void clear() {
      IsoCell cell = IsoWorld.instance.currentCell;
      line.clear();
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         z.removeFromWorld();
         z.removeFromSquare();
      }
      for (int y = py - 14; y <= py + 14; y++) {
         for (int x = px - 14; x <= px + 14; x++) {
            var g = cell.getGridSquare(x, y, pz);
            if (g != null) {
               for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                  if (o instanceof zombie.iso.objects.IsoDeadBody b) {
                     g.removeCorpse(b, false);
                  }
               }
               g.removeBlood(false, false);
            }
         }
      }
   }

   private static long giveUpNs;

   /** The next sprinter that has come near enough is shot or struck. */
   private static void meet(IsoPlayer p, long nowNs, String with) throws ReflectiveOperationException {
      float near = Float.parseFloat(HarnessFlags.get("limb_rig_near", "4"));
      if (giveUpNs == 0L) {
         giveUpNs = nowNs + 15_000_000_000L;
      }
      IsoZombie next = null;
      for (int i = shot; i < line.size(); i++) {
         IsoZombie z = line.get(i);
         if (Math.hypot(z.getX() - p.getX(), z.getY() - p.getY()) < near || nowNs > giveUpNs) {
            next = z;
            line.set(i, line.get(shot));
            line.set(shot, z);
            break;
         }
      }
      if (next != null) {
         kill(p, next, CHEST[0], with);
         shot++;
         nextNs = nowNs + (shot < line.size() ? 200_000_000L : restNs);
         giveUpNs = shot < line.size() ? giveUpNs : 0L;
      }
   }

   private static void sprinters(IsoPlayer p) {
      for (int i = 0; i < 6; i++) { // one after the other, side by side
         float d = 13F + 2.5F * i, side = (i % 3 - 1) * 1.6F;
         spawn(x0 - 0.7071F * d - 0.7071F * side, y0 - 0.7071F * d + 0.7071F * side);
      }
      for (IsoZombie z : line) {
         z.setUseless(false);
         z.doZombieSpeed(1);
         z.setTarget(p);
         z.pathToCharacter(p);
      }
   }

   private static void spawn(String what) {
      running = what.startsWith("run:");
      if (running) {
         sprinters(IsoPlayer.getInstance());
         return;
      }
      blade = what.startsWith("cut:") ? weapon(IsoPlayer.getInstance(), "Base." + what.substring(4)) : axe;
      int colon = blade != axe ? -1 : what.indexOf(':');
      boolean bomb = what.equals("bomb");
      parts = colon < 0 ? ROW : what.endsWith("arm") ? ARM : what.endsWith("waist") ? WAIST : LEG;
      for (int i = 0, n = bomb ? RINGS.length : parts.length; i < n; i++) {
         float x = px - 3.5F + i, y = py + 1.5F - i;
         if (bomb) {
            double a = i * 2.39996; // all round, none behind another
            x = px - 4.5F + (float)Math.cos(a) * RINGS[i];
            y = py - 4.5F + (float)Math.sin(a) * RINGS[i];
         } else if (colon > 0) {
            float d = Float.parseFloat(what.substring(0, colon));
            double a = Math.PI * 1.25 + (i - (n - 1) / 2F) * (n == 2 ? 1.2 : 0.9) / Math.max(1F, d * 0.6F); // up the screen from the player
            x = x0 + (float)Math.cos(a) * d;
            y = y0 + (float)Math.sin(a) * d;
         }
         spawn(x, y);
      }
   }

   private static void spawn(float x, float y) {
      String outfit = HarnessFlags.get("limb_rig_outfit", "").trim();
      var list = LuaManager.GlobalObject.addZombiesInOutfit((int)x, (int)y, pz, 1, outfit.isEmpty() ? null : outfit, 50);
      if (list == null || list.isEmpty()) {
         Log.warn("harness: limb rig: no zombie at " + x + "," + y);
         return;
      }
      IsoZombie z = list.get(0);
      z.setX(x);
      z.setY(y);
      z.setUseless(true);
      line.add(z);
   }

   /** As ExplosionRig. */
   private static void bomb(IsoPlayer p) {
      IsoCell cell = IsoWorld.instance.currentCell;
      var sq = cell.getGridSquare(px - 5, py - 5, pz); // far enough up the screen that what flies stays in the view cone
      HandWeapon bomb = (HandWeapon)zombie.inventory.InventoryItemFactory.CreateItem("Base.PipeBomb");
      long t = System.currentTimeMillis();
      bomb.setAttackTargetSquare(sq);
      new zombie.iso.objects.IsoTrap(p, bomb, cell, sq).triggerExplosion();
      int dead = 0;
      for (IsoZombie z : line) {
         dead += z.isDead() || z.getHealth() <= 0F ? 1 : 0;
      }
      kills += dead;
      Log.info("harness: limb rig: kill t=" + t + " round=" + event++ + " bomb zombies=" + line.size() + " dead=" + dead);
   }

   /** How many of a shell's nine pellets meet a body the sights are on, all of them on the same part. */
   private static int pellets(float far) {
      return far < 3F ? 9 : far < 5F ? 8 : 4;
   }

   private static void hold(IsoPlayer p, HandWeapon w) {
      if (p.getPrimaryHandItem() != w) {
         p.setPrimaryHandItem(w);
         p.setSecondaryHandItem(w.isTwoHandWeapon() ? w : null);
      }
   }

   private static void kill(IsoPlayer p, IsoZombie z, RagdollBodyPart part, String what) throws ReflectiveOperationException {
      boolean can = z.canRagdoll();
      if (what.equals("axe") || what.startsWith("cut:")) {
         HandWeapon w = what.equals("axe") ? axe : blade;
         hold(p, w);
         p.setCriticalHit(true);
         z.Hit(w, p, 10F, false, 1F, false);
         p.setCriticalHit(false);
      } else {
         boolean small = what.equals("pistol");
         HandWeapon w = small ? pistol : gun;
         int n = small ? 1 : pellets((float)Math.hypot(z.getX() - p.getX(), z.getY() - p.getY()));
         hold(p, w);
         BallisticsTarget t = z.ensureExistsBallisticsTarget(z);
         t.add();
         z.setUsePhysicHitReaction(can);
         z.Hit(w, p, 10F, false, 1F, false); // also hits the part the sights are on: dropped, the rig picks the parts
         z.setUsePhysicHitReaction(can);
         t.setCombatDamageDataProcessed(true);
         for (int i = n * 2 - 1; i >= 0; i--) { // each twice, as the game does
            hit.invoke(CombatManager.getInstance(), w, p, z, part, ShotDirection.NORTH);
         }
      }
      kills += z.isDead() || z.getHealth() <= 0F ? 1 : 0;
      Log.info(String.format(Locale.ROOT, "harness: limb rig: kill t=%d round=%d %s i=%d part=%s canRagdoll=%b health=%.2f state=%s", System.currentTimeMillis(), event++, what, shot, part, can, z.getHealth(),
            z.getCurrentActionContextStateName()));
   }

   static String summary() {
      return rounds != null && rounds.length > 0 ? "\nlimb_rig=rounds " + round + " killed " + kills : "";
   }
}
