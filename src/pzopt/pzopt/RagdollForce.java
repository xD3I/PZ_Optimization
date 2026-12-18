package pzopt;

import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.physics.BallisticsTarget;
import zombie.core.physics.RagdollBodyPart;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCamera;
import zombie.scripting.objects.AmmoType;

/**
 * {@code ragdollForce} (docs/findings-ragdoll-muscles-2026-12-17.md): a shot pushes a falling body with the momentum of what hit it. The game keeps one hit per
 * character until the ragdoll's next update, so of a shotgun's nine pellets only the last one pushes, with the force of a full shell however many landed; its force
 * table also misses .357 and .30-30 (they get the default, as strong as a shell) and gives a shell in the arm the force of a 9 mm. Here every hit is added up
 * ({@link Hits}, one per BallisticsTarget) at its own body part, and RagdollTension applies the sum instead of the game's single push. Game thread only.
 */
public final class RagdollForce {
   private RagdollForce() {
   }

   /** Impulse in the library's units for one N s of bullet; 9 mm comes to 49 (the game's table: 20), a whole shell to 227 (80). */
   static final float SCALE = 18F;
   /** Upward share; the game gives a pistol as much up as forward. */
   static final float UP = 0.4F;
   /** What a bullet that has gone through a body still pushes the next one with. */
   static final float PIERCED = 0.5F;

   /** N s at the muzzle: bullet mass x speed. A shell is nine 3.5 g pellets at 400 m/s. Unknown ammunition (mods) by the weapon's damage. */
   public static float momentum(String ammo, float maxDamage, boolean shell) {
      String id = ammo == null ? "" : ammo.substring(ammo.indexOf(':') + 1);
      return switch (id) {
         case "bullets_9mm" -> 2.7F;
         case "bullets_38" -> 2.8F;
         case "bullets_556", "bullets_223" -> 3.7F;
         case "bullets_45" -> 3.9F;
         case "bullets_357" -> 4.5F;
         case "bullets_44" -> 6.7F;
         case "bullets_3030" -> 7.5F;
         case "bullets_308" -> 8F;
         case "shotgun_shells" -> 12.6F;
         case "cap_gun_cap" -> 0F;
         default -> Math.max(0F, Math.min(20F, maxDamage * (shell ? 5.7F : 3.2F)));
      };
   }

   /** The hits on one character since its ragdoll last took them. */
   public static final class Hits {
      final float[] push = new float[RagdollMuscles.PARTS * 3];
      float total;
      int count;
      int echoFrame = -1;
      final byte[] echoCalls = new byte[RagdollMuscles.PARTS + 1];

      /**
       * CombatManager runs its hit code twice for each bullet or pellet that meets a zombie, once for the damage and once from IsoZombie.hitConsequences, with the
       * same body part in the same frame: true for the second one. A shell's pellets may come first all for the damage and then all again, on different parts,
       * so the calls are counted per part and frame and every second one is the echo (before, only a call right after its twin was: pellets spread over parts
       * counted twice, 14-18 hits for 9 pellets, the limbs agent's find of 2026-12-18).
       */
      public boolean echo(int part, int frame) {
         if (this.echoFrame != frame) {
            this.echoFrame = frame;
            java.util.Arrays.fill(this.echoCalls, (byte)0);
         }
         int p = Math.max(0, Math.min(this.echoCalls.length - 1, part));
         return (this.echoCalls[p]++ & 1) == 1;
      }

      public void clear() {
         java.util.Arrays.fill(this.push, 0F);
         this.total = 0F;
         this.count = 0;
      }

      /** One bullet or pellet of force {@code f} on {@code part}; {@code dx}, {@code dy}, {@code dz} is the horizontal direction in the library's axes. */
      public void add(int part, float dx, float dy, float dz, float f) {
         this.push[part * 3] += dx * f;
         this.push[part * 3 + 1] += dy * f + f * UP;
         this.push[part * 3 + 2] += dz * f;
         this.total += f;
         this.count++;
      }
   }

   private static IsoGameCharacter lastAttacker, lastTarget;
   private static int lastFrame = -1, through;
   private static long hits, merged, pierced;

   public static boolean on() {
      return Config.RAGDOLL_FORCE && Overrides.enabled();
   }

   /** BallisticsTarget.setCombatDamageDataProcessed(false): CombatManager has filled in one hit; {@code consumed}: the ragdoll has taken the ones before. */
   public static void hit(BallisticsTarget t, Hits h, boolean consumed) {
      if (consumed) {
         h.clear();
      }
      if (!on() && !RagdollLimbs.on()) {
         return;
      }
      BallisticsTarget.CombatDamageData d = t.getCombatDamageData();
      HandWeapon w = d.handWeapon;
      if (w == null || w.getAmmoType() == null || d.bodyPart == null || d.bodyPart == RagdollBodyPart.BODYPART_COUNT || d.attacker == null || d.target == null) {
         return; // explosions stay the game's (ragdollSolid shares them)
      }
      if (d.target instanceof IsoZombie && d.attacker.isLocal() && h.echo(d.bodyPart.ordinal(), IsoCamera.frameState.frameCount)) {
         return;
      }
      boolean shell = w.isRangeFalloff();
      float f = momentum(w.getAmmoType().toString(), w.getMaxDamage(), shell) * SCALE * Config.RAGDOLL_FORCE_PCT / 100F;
      if (shell) {
         f /= Math.max(1, w.getProjectileCount());
      } else {
         int frame = IsoCamera.frameState.frameCount;
         if (frame != lastFrame || d.attacker != lastAttacker) {
            through = 0;
         } else if (d.target != lastTarget) {
            through++; // the same shot has gone through somebody
            pierced++;
         }
         lastFrame = frame;
         lastAttacker = d.attacker;
         lastTarget = d.target;
         f *= (float)Math.pow(PIERCED, through);
      }
      float x = d.target.getX() - d.attacker.getX(), y = d.target.getY() - d.attacker.getY(), z = d.target.getZ() - d.attacker.getZ();
      float n = (float)Math.sqrt(x * x + y * y + z * z);
      if (!(n > 1.0E-4F) || !(f > 0F)) {
         return;
      }
      h.add(d.bodyPart.ordinal(), x / n, 0F, y / n, f);
      hits++;
      if (h.count > 1) {
         merged++;
      }
   }

   /**
    * What has to be added to the game's own push {@code gx, gy, gz} on {@code part} so that the body gets the hits' sum, with no part thrown faster than
    * {@link RagdollSolid#partSpeed}.
    */
   public static void instead(Hits h, int part, float gx, float gy, float gz, float[] scratch, float[] out) {
      System.arraycopy(h.push, 0, out, 0, out.length);
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         if (RagdollSolid.spread(p, h.push[p * 3], h.push[p * 3 + 1], h.push[p * 3 + 2], null, scratch)) {
            for (int i = 0; i < out.length; i++) {
               out[i] += scratch[i];
            }
         }
      }
      out[part * 3] -= gx;
      out[part * 3 + 1] -= gy;
      out[part * 3 + 2] -= gz;
   }

   public static String stats() {
      return " force hits=" + hits + " merged=" + merged + " pierced=" + pierced;
   }
}
