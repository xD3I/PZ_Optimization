package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.skinnedmodel.animation.AnimationPlayer;
import zombie.core.skinnedmodel.model.Model;
import zombie.core.skinnedmodel.model.SkeletonBone;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.Vector3;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code ragdoll_melee=N} (2026-12-17, ragdollMelee): N rounds of four zombies in a row, struck one after another through the game's own hit code, always
 * towards the right of the picture: rounds 0 to 2 knock them down (hammer, bat, sledgehammer, shove), 3 to 5 kill them (knife, bat, sledgehammer, fire axe from above); they face the
 * blow, stand side on, or have it in the back. {@code ragdoll_melee_first} starts at a later round.
 * {@code ragdoll_melee_special=true}: two rounds instead of those that must stay the game's animation (a crawler, one sitting against a wall, one playing dead, a blow that only staggers;
 * then killed: a crawler, one sitting, the stab in the neck, the spear through the body) and one of kills and knock-downs out of the eating and the walking state. Logged: the blow with its epoch time for the side-by-side video, every change of state, and
 * for each case the seconds until it lay, could not move any more, got up, stood, or was a corpse, how far it went and whether the thud was heard. {@link #blow} also strikes for RagdollTouch.
 */
final class RagdollMeleeRig {
   private RagdollMeleeRig() {
   }

   record Case(String name, String weapon, String reaction, boolean both) { }

   static final Case[] KNOCK = {new Case("hammer", "Base.Hammer", "HeadLeft", false), new Case("bat", "Base.BaseballBat", "HeadLeft", true), new Case("sledge", "Base.Sledgehammer", "HeadLeft", true), new Case("shove", "", "", false)};
   static final Case[] KILL = {new Case("knife", "Base.HuntingKnife", "Uppercut", false), new Case("bat", "Base.BaseballBat", "HeadLeft", true), new Case("sledge", "Base.Sledgehammer", "HeadLeft", true), new Case("axe from above", "Base.Axe", "HeadTop", true)};
   static final Case[][] SPECIAL = {{new Case("crawler", "Base.BaseballBat", "HeadLeft", true), new Case("sitting", "Base.BaseballBat", "HeadLeft", true), new Case("playing dead", "Base.BaseballBat", "HeadLeft", true), new Case("stagger", "Base.BaseballBat", "HeadLeft", true)},
         {new Case("crawler", "Base.BaseballBat", "HeadLeft", true), new Case("sitting", "Base.BaseballBat", "HeadLeft", true), new Case("knife in the neck", "Base.HuntingKnife", "KnifeDeath", false), new Case("spear through", "Base.SpearCrafted", "HitSpearDeath1", true)},
         {new Case("eating", "Base.BaseballBat", "HeadLeft", true), new Case("eating, killed", "Base.BaseballBat", "HeadLeft", true), new Case("walking", "", "", false), new Case("walking, killed", "Base.Sledgehammer", "HeadLeft", true)}};
   private static boolean special;
   private static final String[] FROM = {"front", "side", "back"};
   private static final int ROW = 4;
   private static final float GAP = 1.9F, D = 0.70711F;
   static final SkeletonBone[] BONES = {SkeletonBone.Bip01_Pelvis, SkeletonBone.Bip01_Spine1, SkeletonBone.Bip01_Head, SkeletonBone.Bip01_L_Hand, SkeletonBone.Bip01_R_Hand,
         SkeletonBone.Bip01_L_Calf, SkeletonBone.Bip01_R_Calf, SkeletonBone.Bip01_L_Foot, SkeletonBone.Bip01_R_Foot};
   private static int rounds = -1, round, struck; // -1 = flags not read yet, 0 = off
   private static boolean spawned;
   private static long nextNs, lastNs;
   private static final ArrayList<Fall> falls = new ArrayList<>();
   private static final Vector3 AT = new Vector3();
   private static final StringBuilder table = new StringBuilder();

   private static final class Fall {
      IsoZombie z;
      Case c;
      int i;
      float x0, y0, x1, y1;
      long at;
      String state = "";
      boolean ragdoll, fed;
      float lay = -1F, still = -1F, rise = -1F, up = -1F, corpse = -1F, thud = -1F, over = -9F, jump, last = Float.NaN;
      float head0 = Float.NaN, head90 = -1F, head72 = -1F, head50 = -1F, head30 = -1F; // the head's height at the blow, and when it was first below these shares of it
      float down = -1F, timer = -1F, pad; // the downtime: when it started (onground, onground-ragdoll), the game's drawn reanimate timer (ticks), ragdollMelee's padding (s)
      final StringBuilder trace = new StringBuilder(); // t:head every 0.05 s for 2.5 s after the blow, m
      float traceT = -1F;
   }

   /** RagdollMelee.down: the seconds it adds to a ragdoll's downtime, so that the game's own draw can be told from it. */
   static void padded(IsoZombie z, float s) {
      if (rounds <= 0) {
         return;
      }
      for (Fall f : falls) {
         if (f.z == z) {
            f.pad += s;
            if (f.timer >= 0F) { // read before the padding: keep the draw
               return;
            }
         }
      }
   }

   static boolean active() {
      return rounds < 0 ? Integer.parseInt(HarnessFlags.get("ragdoll_melee", "0").trim()) > 0 : rounds > 0;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (rounds == 0) {
         return;
      }
      try {
         if (rounds < 0) {
            special = Boolean.parseBoolean(HarnessFlags.get("ragdoll_melee_special", "false"));
            rounds = Math.min(special ? SPECIAL.length : 6, Integer.parseInt(HarnessFlags.get("ragdoll_melee", "0").trim()));
            if (rounds > 0) {
               round = Integer.parseInt(HarnessFlags.get("ragdoll_melee_first", "0").trim());
               zombie.SystemDisabler.zombiesDontAttack = true;
               RagdollWatch.start();
               clear(p);
               nextNs = nowNs + 3_000_000_000L;
               Log.info("harness: ragdoll melee: rounds " + round + ".." + (rounds - 1) + " at " + p.getXi() + "," + p.getYi() + " melee=" + Config.RAGDOLL_MELEE + " joints=" + Config.RAGDOLL_JOINTS + " muscles=" + Config.RAGDOLL_MUSCLES + " settle=" + Config.RAGDOLL_SETTLE);
            }
            return;
         }
         p.setForwardDirection(-D, -D); // at the row
         var cam = zombie.iso.IsoCamera.cameras[0];
         cam.deferedX = -2F;
         cam.deferedY = -2F;
         zombie.ui.UIManager.setVisibleAllUI(false);
         for (Fall f : falls) {
            if (f.at == 0L && !f.z.isRagdoll()) { // until its turn it stands where it was put
               f.z.setX(f.x0);
               f.z.setY(f.y0);
               face(f.z, special ? 0 : round % 3);
               prepare(f, p);
            }
         }
         look(nowNs);
         lastNs = nowNs;
         if (nowNs < nextNs || round >= rounds) {
            return;
         }
         if (!spawned) {
            clear(p);
            spawn(p);
            spawned = true;
            struck = 0;
            nextNs = nowNs + 1_800_000_000L;
         } else if (struck < falls.size()) {
            Fall f = falls.get(struck++);
            f.x1 = f.z.getX();
            f.y1 = f.z.getY();
            f.at = nowNs;
            float[] h0 = height(f.z);
            f.head0 = h0 == null ? Float.NaN : h0[2];
            String s = blow(p, f.z, f.c, kills(f), D, -D);
            Log.info(String.format(Locale.ROOT, "harness: ragdoll melee: struck t=%d round=%d i=%d (%s, %s, from the %s) %s", System.currentTimeMillis(), round, f.i, f.c.name, kills(f) ? "killed" : "knocked down", FROM[special ? 0 : round % 3], s));
            nextNs = nowNs + (struck < falls.size() ? 900_000_000L : round >= 3 && !special ? 4_500_000_000L : 8_500_000_000L);
         } else {
            end();
            spawned = false;
            round++;
         }
      } catch (Throwable t) {
         Log.warn("harness: ragdoll melee: " + t);
         rounds = 0;
      }
   }

   /** Strikes a zombie as a swing from (x - dx, y - dy) would: the player is there only for this call. */
   static String blow(IsoPlayer p, IsoZombie z, Case c, boolean kill, float dx, float dy) {
      HandWeapon w = c.weapon.isEmpty() ? p.bareHands : weapon(p, c.weapon);
      float x = p.getX(), y = p.getY(), fx = p.getForwardDirectionX(), fy = p.getForwardDirectionY();
      p.setPrimaryHandItem(c.weapon.isEmpty() ? null : w);
      p.setSecondaryHandItem(c.both ? w : null);
      p.setX(z.getX() - dx * 0.8F);
      p.setY(z.getY() - dy * 0.8F);
      p.setForwardDirection(dx, dy);
      z.setHitFromBehind(p.isBehind(z));
      z.setPlayerAttackPosition(z.testDotSide(p));
      z.setHealth(kill ? 1F : 50F);
      p.setVariable("ZombieHitReaction", c.reaction); // what the swing's animation sets
      p.setCriticalHit(!"stagger".equals(c.name)); // always fells it
      if (c.reaction.equals("KnifeDeath")) { // CombatManager.processWeaponKnifeDeath
         z.setCloseKilled(true);
         z.setKnifeDeath(true);
      }
      p.setDoShove(c.weapon.isEmpty());
      z.Hit(w, p, kill ? 50F : 0.5F, false, 1F, false);
      p.setDoShove(false);
      p.setCriticalHit(false);
      p.clearVariable("ZombieHitReaction");
      p.setX(x);
      p.setY(y);
      p.setForwardDirection(fx, fy);
      return String.format(Locale.ROOT, "behind=%b position=%s dead=%b knockedDown=%b staggerBack=%b usePhysic=%b canRagdoll=%b state=%s reaction=%s", z.isHitFromBehind(), z.getPlayerAttackPosition(), z.isDead(), z.isKnockedDown(), z.isStaggerBack(),
            z.usePhysicHitReaction(), z.canRagdoll(), z.getCurrentActionContextStateName(), z.getHitReaction());
   }

   static HandWeapon weapon(IsoPlayer p, String type) {
      var have = p.getInventory().getFirstTypeRecurse(type);
      if ((have != null ? have : p.getInventory().AddItem(type)) instanceof HandWeapon w) {
         w.setCondition(w.getConditionMax());
         return w;
      }
      throw new IllegalArgumentException(type + " is not a weapon");
   }

   private static void face(IsoZombie z, int from) {
      z.setForwardDirection(from == 0 ? -D : D, from == 2 ? -D : D); // the blow goes (D, -D), to the right of the picture
   }

   private static boolean kills(Fall f) {
      return special ? round == 1 || f.c.name.endsWith("killed") : round >= 3;
   }

   /** The special rounds' zombies, every frame until their turn. */
   private static void prepare(Fall f, IsoPlayer p) {
      if (!special) {
         return;
      }
      IsoZombie z = f.z;
      if (f.c.name.equals("crawler") && !z.isCrawling()) {
         z.toggleCrawling();
      } else if (f.c.name.equals("sitting") && !z.isSitAgainstWall()) {
         z.setSitAgainstWall(true);
      } else if (f.c.name.equals("playing dead") && !z.isFakeDead()) {
         z.setFakeDead(true);
      } else if (f.c.name.startsWith("eating")) {
         if (!f.fed && z.getCurrentSquare() != null) {
            f.fed = true;
            z.bodyToEat = LuaManager.GlobalObject.createRandomDeadBody(z.getCurrentSquare(), 5);
         }
      } else if (f.c.name.startsWith("walking")) {
         z.setUseless(false);
         z.setVariable("bMoving", true);
      }
   }

   private static void spawn(IsoPlayer p) {
      falls.clear();
      for (int i = 0; i < ROW; i++) { // from the right: each falls into the free space its neighbour left
         float u = (1.5F - i) * GAP - 0.6F;
         float x = p.getX() - 2.6F + u, y = p.getY() - 2.6F - u;
         var list = LuaManager.GlobalObject.addZombiesInOutfit((int)x, (int)y, 0, 1, null, 50);
         if (list == null || list.isEmpty()) {
            Log.warn("harness: ragdoll melee: no zombie at " + x + "," + y);
            continue;
         }
         Fall f = new Fall();
         f.z = list.get(0);
         f.z.setUseless(true);
         f.x0 = x;
         f.y0 = y;
         f.c = (special ? SPECIAL[round] : round >= 3 ? KILL : KNOCK)[ROW - 1 - i];
         f.i = ROW - 1 - i;
         falls.add(f);
      }
   }

   /** Every zombie and corpse about goes. */
   static void clear(IsoPlayer p) {
      IsoCell cell = IsoWorld.instance.currentCell;
      for (IsoZombie z : new ArrayList<>(cell.getZombieList())) {
         z.removeFromWorld();
         z.removeFromSquare();
      }
      for (int y = p.getYi() - 12; y <= p.getYi() + 12; y++) {
         for (int x = p.getXi() - 12; x <= p.getXi() + 12; x++) {
            IsoGridSquare g = cell.getGridSquare(x, y, 0);
            if (g != null) {
               for (IsoMovingObject o : new ArrayList<>(g.getStaticMovingObjects())) {
                  if (o instanceof IsoDeadBody b) {
                     g.removeCorpse(b, false);
                  }
               }
            }
         }
      }
   }

   /** Height of the lowest bone and of the pelvis over the ground, m. */
   private static float[] height(IsoZombie z) {
      AnimationPlayer a = z.getAnimationPlayer();
      if (a == null || !a.isReady()) {
         return null;
      }
      float low = 9F, pelvis = 0F, head = 0F;
      for (SkeletonBone sk : BONES) {
         var b = a.getSkeletonBoneHierarchy().getBone(sk);
         if (b != null) {
            Model.boneToWorldCoords(z, b.index, AT);
            low = Math.min(low, AT.z * RagdollStairs.LEVEL);
            pelvis = sk == SkeletonBone.Bip01_Pelvis ? AT.z * RagdollStairs.LEVEL : pelvis;
            head = sk == SkeletonBone.Bip01_Head ? AT.z * RagdollStairs.LEVEL : head;
         }
      }
      return new float[] {low, pelvis, head};
   }

   private static void look(long nowNs) {
      RagdollWatch.tick(nowNs);
      for (Fall f : falls) {
         if (f.at == 0L) {
            continue;
         }
         float t = (nowNs - f.at) * 1.0E-9F;
         if (!IsoWorld.instance.currentCell.getZombieList().contains(f.z)) {
            if (f.corpse < 0F) {
               f.corpse = t;
               Log.info(String.format(Locale.ROOT, "harness: ragdoll melee: round=%d i=%d t=%.2f corpse", round, f.i, t));
            }
            continue;
         }
         f.x1 = f.z.getX();
         f.y1 = f.z.getY();
         String s = f.z.getCurrentActionContextStateName();
         s = s == null ? "" : s;
         if (!s.equals(f.state)) {
            f.state = s;
            Log.info(String.format(Locale.ROOT, "harness: ragdoll melee: round=%d i=%d t=%.2f state=%s at %.2f,%.2f,%.2f onFloor=%b ragdoll=%b reanimate=%.1f reaction=%s", round, f.i, t, s, f.z.getX(), f.z.getY(), f.z.getZ(), f.z.isOnFloor(), f.z.isRagdoll(), f.z.getReanimateTimer(), f.z.getHitReaction()));
         }
         f.ragdoll |= f.z.isRagdoll();
         if (f.lay < 0F && f.z.isOnFloor()) {
            f.lay = t;
         }
         if (f.still < 0F && f.lay >= 0F && (s.equals("onground") || s.equals("onground-ragdoll") && !f.z.isRagdollSimulationActive())) {
            f.still = t;
         }
         if (f.down < 0F && s.startsWith("onground")) {
            f.down = t;
         }
         if (f.down >= 0F && f.timer < 0F && !f.z.isDead()) { // the frame after the draw; ragdollMelee may have padded it already in this one
            f.timer = Math.max(0F, f.z.getReanimateTimer() - f.pad * 30F);
         }
         if (f.rise < 0F && s.startsWith("getup")) {
            f.rise = t;
         }
         if (f.rise >= 0F && f.up < 0F && !s.startsWith("getup")) {
            f.up = t;
         }
         if (f.thud < 0F && f.z.getEmitter().isPlaying("BodyHitGround")) {
            f.thud = t;
         }
         float[] h = height(f.z);
         if (h != null && !Float.isNaN(f.head0)) {
            float hd = h[2];
            f.head90 = f.head90 < 0F && hd < 0.9F * f.head0 ? t : f.head90;
            f.head72 = f.head72 < 0F && hd < 0.72F * f.head0 ? t : f.head72;
            f.head50 = f.head50 < 0F && hd < 0.5F * f.head0 ? t : f.head50;
            f.head30 = f.head30 < 0F && hd < 0.3F * f.head0 ? t : f.head30;
            if (t < 2.5F && t - f.traceT >= 0.05F) {
               f.traceT = t;
               f.trace.append(String.format(Locale.ROOT, " %.2f:%.2f", t, hd));
            }
         }
         if (h != null) {
            if (f.rise >= 0F && t - f.rise < 3F) {
               f.over = Math.max(f.over, h[0]);
               f.jump = Float.isNaN(f.last) ? f.jump : Math.max(f.jump, Math.abs(h[1] - f.last));
            }
            f.last = h[1];
         }
      }
   }

   private static void end() {
      for (Fall f : falls) {
         String line = String.format(Locale.ROOT, "round=%d %s from the %s, %s: ragdoll=%b on the floor %.2f s, lies still %.2f, gets up %.2f, stands %.2f, corpse %.2f, thud %.2f, went %.2f to the right %.2f to the front; getting up: lowest bone at most %.0f cm up, pelvis at most %.0f cm a frame", round,
               f.c.name, FROM[special ? 0 : round % 3], kills(f) ? "killed" : "knocked down", f.ragdoll, f.lay, f.still, f.rise, f.up, f.corpse, f.thud, ((f.x1 - f.x0) - (f.y1 - f.y0)) * D, ((f.x1 - f.x0) + (f.y1 - f.y0)) * D, f.over * 100F, f.jump * 100F);
         float lie = f.timer < 0F ? Float.NaN : f.timer / 30F; // the game's random 1 to 3 s on the ground, the same draw in both builds' distributions: taken out of the times below
         line += String.format(Locale.ROOT, "; head %.2f m at the blow, under 90%% %.2f s, 72%% %.2f, 50%% %.2f, 30%% %.2f; downtime from %.2f s, drawn %.2f s, padded %.2f s; without the draw: gets up %.2f, stands %.2f", f.head0, f.head90, f.head72, f.head50,
               f.head30, f.down, lie, f.pad, f.rise < 0F ? -1F : f.rise - lie, f.up < 0F ? -1F : f.up - lie);
         Log.info("harness: ragdoll melee: end " + line);
         Log.info("harness: ragdoll melee: head round=" + round + " i=" + f.i + f.trace);
         table.append("\nragdoll_melee ").append(line);
      }
   }

   static String summary() {
      return rounds > 0 ? table.toString() : "";
   }
}
