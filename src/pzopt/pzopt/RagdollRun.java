package pzopt;

import java.util.Locale;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.core.physics.RagdollController;

/**
 * {@code ragdollMomentum}, the game's side of {@link RagdollMomentum}: how fast every zombie moves over the map, and that speed for its ragdoll. The speed is the one
 * it had when it was hit: the hit's own animation state stops it within the few frames until the ragdoll exists.
 */
public final class RagdollRun {
   private RagdollRun() {
   }

   /** s over which a zombie's speed is taken: its gait pushes it along in steps. */
   private static final float OVER_S = 0.12F;
   /** s a hit's speed is kept for the ragdoll that follows it. */
   private static final double KEEP_S = 0.6;
   /** m/s from which a melee blow fells it as a ragdoll at once: the game's fall clip would stop it dead first. */
   private static final float FAST = 2.2F;

   /** One zombie's; only its own update writes it (a frame worker's too), a hit reads it on the game thread. */
   public static final class Speed {
      float x, y, vx, vy, hitX, hitY;
      double at = -1.0, hit = -1.0, fell = -1.0;
   }

   private static volatile double clock; // s of game time
   private static final float[] OUT = new float[RagdollMuscles.PARTS * 3];
   private static long runs, slow;
   private static float most;

   static boolean on() {
      return Config.RAGDOLL_MOMENTUM && Overrides.enabled();
   }

   /** Once a frame, before the physics. */
   static void tick() {
      clock += zombie.GameTime.getInstance().getTimeDelta();
   }

   /** IsoZombie.update, at its end. Far zombies are not updated every frame: the time is the one since their last update. */
   public static void updated(IsoZombie z) {
      if (!Config.RAGDOLL_MOMENTUM) {
         return;
      }
      Speed s = z.pzoptSpeed;
      if (s == null) {
         z.pzoptSpeed = s = new Speed();
      }
      double now = clock;
      float dt = (float)(now - s.at), x = z.getX(), y = z.getY();
      if (dt <= 0F) {
         return;
      }
      float vx = (x - s.x) / dt, vy = (y - s.y) / dt;
      if (s.at < 0.0 || dt > 1F || vx * vx + vy * vy > RagdollMomentum.MOST * RagdollMomentum.MOST) { // new here, or put somewhere else
         s.vx = s.vy = 0F;
      } else {
         float k = Math.min(1F, dt / OVER_S);
         s.vx += (vx - s.vx) * k;
         s.vy += (vy - s.vy) * k;
      }
      s.x = x;
      s.y = y;
      s.at = now;
   }

   /** A shot, a blast or a blow has met it. */
   public static void hit(IsoGameCharacter c) {
      if (on() && c instanceof IsoZombie z && z.pzoptSpeed != null && z.getRagdollController() == null) {
         Speed s = z.pzoptSpeed;
         double now = clock;
         if (now - s.hit > 0.2 || s.vx * s.vx + s.vy * s.vy > s.hitX * s.hitX + s.hitY * s.hitY) { // the next pellets of a shell find it slowed down already
            s.hitX = s.vx;
            s.hitY = s.vy;
            s.hit = now;
         }
      }
   }

   /** RagdollMelee.struck, after {@link #hit}: it runs too fast for the game's fall on the spot. */
   static boolean fast(IsoZombie z) {
      Speed s = z.pzoptSpeed;
      return on() && s != null && clock - s.hit < KEEP_S && s.hitX * s.hitX + s.hitY * s.hitY > FAST * FAST;
   }

   /** RagdollTension.afterUpdate, the ragdoll's bodies are in the world and have not moved yet. True: they have a push the library may not be read before. */
   static boolean start(RagdollController rc) {
      if (!on() || !(rc.getGameCharacterObject() instanceof IsoZombie z) || z.pzoptSpeed == null || z.getVehicle() != null) {
         return false;
      }
      Speed s = z.pzoptSpeed;
      boolean hit = s.hit >= 0.0 && clock - s.hit < KEEP_S;
      float vx = hit ? s.hitX : s.vx, vy = hit ? s.hitY : s.vy;
      s.hit = -1.0;
      s.hitX = vx;
      s.hitY = vy;
      s.fell = clock;
      s.vx = s.vy = 0F;
      if (!RagdollMomentum.run(vx, vy, Config.RAGDOLL_MOMENTUM_PCT, OUT)) {
         slow++;
         return false;
      }
      for (int p = 0; p < RagdollMuscles.PARTS; p++) {
         RagdollTension.push(rc.getID(), p, OUT[p * 3], OUT[p * 3 + 1], OUT[p * 3 + 2], 0F, 0F, 0F);
      }
      float v = (float)Math.hypot(vx, vy);
      runs++;
      most = Math.max(most, v);
      if (Config.DEV_RAGDOLL_SOLID) {
         Log.info(String.format(Locale.ROOT, "ragdollMomentum: falls on at %.2f m/s (%.2f,%.2f) id=%d", v, vx, vy, rc.getID()));
      }
      return true;
   }

   /** RagdollTension, the hits its ragdoll is about to take: the ones of the shot that felled it. True: it runs, and its limbs are not thrown about more than by a rifle round. */
   static boolean against(RagdollController rc, RagdollForce.Hits h) {
      if (on() && rc.getGameCharacterObject() instanceof IsoZombie z && z.pzoptSpeed instanceof Speed s && s.fell >= 0.0 && clock - s.fell < 0.3) {
         float share = Config.RAGDOLL_MOMENTUM_PCT / 100F;
         RagdollMomentum.against(h.push, s.hitX * share, s.hitY * share, Config.RAGDOLL_FORCE_PCT);
         return s.hitX * s.hitX + s.hitY * s.hitY > FAST * FAST;
      }
      return false;
   }

   static String stats() {
      return String.format(Locale.ROOT, " momentum runs=%d slow=%d fastest=%.2f", runs, slow, most);
   }
}
