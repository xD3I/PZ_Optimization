package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoTrap;

/**
 * Harness rig {@code explosion=zombies,rounds} (2026-12-17, ragdollJoints / ragdollMuscles): a crowd beside the player and the game's own pipe bomb in its
 * middle, set off as a thrown one is (IsoTrap.triggerExplosion). Even rounds stand still, odd rounds walk in on the bomb from all sides. The places and
 * facings come from a fixed seed, so two runs have the same crowd (the body part each blast hits is the game's own dice). {@code explosion_weapon}
 * (Base.PipeBomb). How many fall as ragdolls at once is the game's option maxActiveRagdolls (20 by default, at most 60).
 */
final class ExplosionRig {
   private static int zombies = -1, rounds; // -1 = flags not read yet, 0 = off
   private static int round, stage, kills, ragdolls, blasts;
   private static long nextNs;
   private static int px, py, pz, cx, cy;
   private static float holdX, holdY; // the player stays here
   private static final ArrayList<IsoZombie> crowd = new ArrayList<>();

   private ExplosionRig() {
   }

   static boolean active() {
      return zombies < 0 ? !HarnessFlags.get("explosion", "").isBlank() : zombies > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (zombies == 0) {
         return;
      }
      try {
         if (zombies < 0) {
            String flag = HarnessFlags.get("explosion", "").trim();
            if (flag.isEmpty()) {
               zombies = 0;
               return;
            }
            zombies = Integer.parseInt(flag.split(",")[0].trim());
            rounds = Integer.parseInt(flag.split(",")[1].trim());
            zombie.SystemDisabler.zombiesDontAttack = true;
            px = p.getXi();
            py = p.getYi();
            pz = (int)p.getZ();
            holdX = p.getX();
            holdY = p.getY();
            cx = px + 5; // straight below the player on the screen, 7.07 squares off: the pipe bomb reaches 7 squares from its own, so the player must stay on his (hold)
            cy = py + 5;
            RagdollWatch.start();
            clear();
            nextNs = nowNs + 2_000_000_000L;
            Log.info("harness: explosion: " + rounds + " rounds of " + zombies + " at " + cx + "," + cy + " maxActiveRagdolls=" + zombie.core.Core.getInstance().getMaxActiveRagdolls()
                  + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES);
            return;
         }
         RagdollWatch.tick(nowNs);
         hold(p);
         p.setForwardDirection(0.7071F, 0.7071F); // what is outside the view cone is not drawn
         if (nowNs < nextNs || round >= rounds) {
            return;
         }
         boolean walk = round % 2 == 1;
         switch (stage) {
            case 0 -> {
               clear();
               spawn(walk);
               nextNs = nowNs + 1_000_000_000L;
               stage = 1;
            }
            case 1 -> {
               if (walk) {
                  for (IsoZombie z : crowd) {
                     z.pathToLocation(cx, cy, pz);
                  }
               }
               nextNs = nowNs + (walk ? 5_000_000_000L : 2_000_000_000L);
               stage = 2;
            }
            case 2 -> {
               explode(p);
               nextNs = nowNs + 8_000_000_000L;
               stage = 3;
            }
            default -> {
               round++;
               stage = 0;
            }
         }
      } catch (Throwable t) {
         Log.warn("harness: explosion: " + t);
         zombies = 0;
      }
   }

   /**
    * The harness' god mode and invisibility need Core.debug (PlayerCheats.isCheatAllowed), so here they are off: walkers came to the player, pushed him a square
    * towards the bomb and it wounded him, until he bled to death and the run never ended (pile-expl3, 2026-12-17). He stays where he is (set again in the tick of
    * the blast, before it), and whoever lives after a blast stands still. Walkers still come to him rather than to the bomb: they are harmless (zombiesDontAttack).
    */
   private static void hold(IsoPlayer p) {
      p.setX(holdX);
      p.setY(holdY);
      p.setNextX(holdX);
      p.setNextY(holdY);
      if (stage == 3 || round >= rounds) {
         for (IsoZombie z : crowd) {
            if (!z.isDead()) {
               z.setUseless(true);
               z.setTarget(null);
            }
         }
      }
   }

   private static void explode(IsoPlayer p) {
      int can = 0;
      for (IsoZombie z : crowd) {
         can += z.canRagdoll() ? 1 : 0;
      }
      String type = HarnessFlags.get("explosion_weapon", "Base.PipeBomb").trim();
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoGridSquare sq = cell.getGridSquare(cx, cy, pz);
      if (!(zombie.inventory.InventoryItemFactory.CreateItem(type) instanceof HandWeapon bomb) || sq == null) {
         throw new IllegalArgumentException(type + " is not a weapon, or its square is not loaded");
      }
      double off = Math.hypot(p.getXi() - cx, p.getYi() - cy);
      if (off <= bomb.getExplosionRange()) {
         Log.warn("harness: explosion: the player is " + off + " squares from the bomb, which reaches " + bomb.getExplosionRange());
      }
      long t = System.currentTimeMillis();
      bomb.setAttackTargetSquare(sq);
      new IsoTrap(p, bomb, cell, sq).triggerExplosion();
      int dead = 0;
      for (IsoZombie z : crowd) {
         dead += z.isDead() || z.getHealth() <= 0F ? 1 : 0;
      }
      blasts++;
      kills += dead;
      ragdolls += can;
      Log.info(String.format(Locale.ROOT, "harness: explosion: blast t=%d round=%d %s zombies=%d could ragdoll=%d dead=%d explosive=%b", t, round, round % 2 == 1 ? "walking" : "standing", crowd.size(), can, dead,
            bomb.isExplosive()));
   }

   /** Standing: anywhere within 5 squares of the bomb. Walking: a ring 8 to 12 squares out. */
   private static void spawn(boolean walk) {
      crowd.clear();
      Random r = new Random(1000 + round);
      for (int i = 0; i < zombies; i++) {
         double a = r.nextDouble() * Math.PI * 2, d = walk ? 8 + r.nextDouble() * 4 : 1 + 4 * Math.sqrt(r.nextDouble()), face = r.nextDouble() * Math.PI * 2;
         float x = cx + 0.5F + (float)(Math.cos(a) * d), y = cy + 0.5F + (float)(Math.sin(a) * d);
         var list = LuaManager.GlobalObject.addZombiesInOutfit((int)x, (int)y, pz, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: explosion: no zombie at " + x + "," + y);
            continue;
         }
         IsoZombie z = list.get(0);
         z.setX(x);
         z.setY(y);
         z.setUseless(!walk);
         z.setForwardDirection((float)Math.cos(face), (float)Math.sin(face));
         crowd.add(z);
      }
   }

   /** Every zombie and corpse round the place goes. */
   private static void clear() {
      IsoCell cell = IsoWorld.instance.currentCell;
      crowd.clear();
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         z.removeFromWorld();
         z.removeFromSquare();
      }
      for (int y = cy - 20; y <= cy + 20; y++) {
         for (int x = cx - 20; x <= cx + 20; x++) {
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

   static String summary() {
      return zombies > 0 ? "\nexplosion=blasts " + blasts + " killed " + kills + " could ragdoll " + ragdolls : "";
   }
}
