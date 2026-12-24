package pzopt;

import java.util.ArrayList;
import java.util.Locale;
import zombie.characters.BodyDamage.BodyPart;
import zombie.characters.BodyDamage.BodyPartType;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;

/**
 * Harness rig {@code liquid_rig=bleed} (2026-12-24, pzopt.LiquidBleeding). {@code bleed_steps}, each {@code what[:args]@second of the route}:
 * {@code row:0.15/0.4/0.7/0.95} (zombies side by side up the screen that have lost those shares of their health to a blow),
 * {@code hurt:N:R:lost} (N of them standing within R squares), {@code dead:N:R} (N that die there a second later), {@code kill} (all of the rig's),
 * {@code walk:lost:dx/dy} (the player has lost that share, a cut in the arm, and walks), {@code lost:x} (-1: his own health),
 * {@code cut} (a real wound in the arm and half his health, god mode off), {@code bandage}, {@code drag:dx/dy} (the nearest body is dragged there as the
 * game drags it, and let go), {@code on}, {@code off} (liquidBleeding; the GPU sections and the log carry the word), {@code rest}, {@code go} (the same,
 * but nobody is forgotten: what the bleeding of a horde costs, in one run), {@code log}.
 */
final class LiquidBleedRig {
   private LiquidBleedRig() {
   }

   private static String[] steps;
   private static int at, turns;
   private static long startNs, walkNs, gameNs0, gameFrames0;
   private static final ArrayList<IsoZombie> mine = new ArrayList<>(), dying = new ArrayList<>();
   private static final ArrayList<Float> losts = new ArrayList<>();
   private static final ArrayList<IsoZombie> fresh = new ArrayList<>();
   private static long freshNs, dieNs;
   private static IsoZombie dragged;
   private static float dragX, dragY;
   private static long dragNs, lastNs;

   static boolean active() {
      return "bleed".equals(HarnessFlags.get("liquid_rig", "").trim());
   }

   static boolean begun() {
      return steps != null;
   }

   static void start(long nowNs) {
      steps = HarnessFlags.get("bleed_steps", "").trim().split("[, ]+");
      startNs = nowNs;
      gameNs0 = Liquid.gameNs;
      gameFrames0 = Liquid.gameFrames;
   }

   static void tick(IsoPlayer p, long nowNs) {
      if (steps == null || p == null) {
         return;
      }
      float dt = Math.min(0.1F, (nowNs - lastNs) * 1e-9F);
      lastNs = nowNs;
      if (!fresh.isEmpty() && nowNs > freshNs) {
         for (int i = 0; i < fresh.size(); i++) {
            IsoZombie z = fresh.get(i);
            zombie.CombatManager.getInstance().applyDamage(z, z.getHealth() * losts.get(i));
         }
         fresh.clear();
         losts.clear();
      }
      if (!dying.isEmpty() && nowNs > dieNs) {
         for (IsoZombie z : dying) {
            z.Kill(null);
         }
         dying.clear();
      }
      for (IsoZombie z : mine) {
         if (!z.isDead()) {
            z.setTarget(null);
         }
      }
      if (walkNs != 0L) {
         Nav.frame(p, nowNs);
      }
      if (dragged != null) {
         float dx = dragX - dragged.getX(), dy = dragY - dragged.getY(), l = (float)Math.sqrt(dx * dx + dy * dy);
         if (l < 0.05F || nowNs > dragNs) {
            letGo();
         } else {
            float k = Math.min(1F, 0.7F * dt / l);
            dragged.setX(dragged.getX() + dx * k);
            dragged.setY(dragged.getY() + dy * k);
         }
      }
      double t = (nowNs - startNs) / 1e9;
      while (at < steps.length) {
         int k = steps[at].indexOf('@');
         if (k < 0 || t < Double.parseDouble(steps[at].substring(k + 1))) {
            return;
         }
         String s = steps[at++].substring(0, k);
         try {
            step(p, s.split(":"), nowNs);
         } catch (Exception e) {
            Log.warn("harness: bleed: " + s + ": " + e);
         }
         Log.info(String.format(Locale.ROOT, "harness: bleed: %s at %.1f s, player %.2f,%.2f,%.1f epoch_ms=%d | %s", s, t, p.getX(), p.getY(), p.getZ(), System.currentTimeMillis(), LiquidBleeding.describe()));
      }
   }

   private static void spawn(float x, float y, int z, float lost) {
      var list = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit((int)Math.floor(x), (int)Math.floor(y), z, 1, null, 50);
      if (list == null || list.isEmpty()) {
         Log.warn("harness: bleed: no zombie at " + x + "," + y);
         return;
      }
      IsoZombie q = list.get(0);
      q.setX(x);
      q.setY(y);
      q.setUseless(true);
      mine.add(q);
      if (lost > 0F) {
         fresh.add(q);
         losts.add(lost);
      } else {
         dying.add(q);
      }
   }

   private static void step(IsoPlayer p, String[] a, long nowNs) throws Exception {
      float px = p.getX(), py = p.getY();
      int pz = p.getZi();
      switch (a[0]) {
         case "row" -> {
            String[] l = a[1].split("/");
            for (int i = 0; i < l.length; i++) {
               float u = (i - (l.length - 1) / 2F) * 1.3F;
               spawn(px - 1.6F + u, py - 1.6F - u, pz, Float.parseFloat(l[i]));
            }
            freshNs = nowNs + 700_000_000L;
         }
         case "hurt", "dead" -> {
            int n = Integer.parseInt(a[1]);
            float r = Float.parseFloat(a[2]);
            for (int i = 0; i < n; i++) {
               float d = 1.2F + (r - 1.2F) * (float)Math.sqrt((i + 0.5F) / n), w = i * 2.39996F, x = px + d * (float)Math.cos(w), y = py + d * (float)Math.sin(w);
               if (Nav.canStand(x, y, pz)) {
                  spawn(x, y, pz, a[0].equals("dead") ? 0F : Float.parseFloat(a[3]));
               }
            }
            freshNs = dieNs = nowNs + 700_000_000L;
         }
         case "kill" -> {
            dying.addAll(mine);
            dieNs = nowNs;
         }
         case "walk" -> {
            LiquidBleeding.devLost = Float.parseFloat(a[1]);
            String[] d = a[2].split("/");
            walkNs = nowNs;
            Nav.go(p, px + Float.parseFloat(d[0]), py + Float.parseFloat(d[1]), pz, "bleed");
         }
         case "lost" -> LiquidBleeding.devLost = Float.parseFloat(a[1]);
         case "cut" -> {
            p.getCheats().set(zombie.characters.CheatType.GOD_MODE, false);
            BodyPart b = p.getBodyDamage().getBodyPart(BodyPartType.ForeArm_R);
            b.setCut(true);
            p.getBodyDamage().ReduceGeneralHealth(a.length > 1 ? Float.parseFloat(a[1]) : 50F);
            state(p, b);
         }
         case "bandage" -> {
            BodyPart b = p.getBodyDamage().getBodyPart(BodyPartType.ForeArm_R);
            b.setBandaged(true, 10F, false, "Base.Bandage");
            state(p, b);
         }
         case "drag" -> drag(p, a[1].split("/"), nowNs);
         case "on", "off" -> {
            turn(nowNs);
            Config.LIQUID_BLEEDING = a[0].equals("on");
            Liquid.tag = "." + a[0];
         }
         case "rest", "go" -> {
            turn(nowNs);
            LiquidBleeding.devRest = a[0].equals("rest");
            Liquid.tag = "." + a[0];
         }
         default -> {
            state(p, p.getBodyDamage().getBodyPart(BodyPartType.ForeArm_R));
            Log.info(Liquid.stats());
            Log.info("harness: bleed: bodies: " + LiquidBody.stats());
         }
      }
   }

   private static void turn(long nowNs) {
      long n = Liquid.gameFrames - gameFrames0;
      if (n > 0) {
         Log.info(String.format(Locale.ROOT, "harness: bleed: turn %d %s: game thread %.1f us a frame over %d frames", turns, Liquid.tag, (Liquid.gameNs - gameNs0) / 1e3 / n, n));
      }
      turns++;
      gameNs0 = Liquid.gameNs;
      gameFrames0 = Liquid.gameFrames;
   }

   private static void state(IsoPlayer p, BodyPart b) {
      Log.info(String.format(Locale.ROOT, "harness: bleed: the player's health %.1f, parts bleeding %d, forearm bleeding %b (%.1f), bandaged %b", p.getBodyDamage().getHealth(), p.getBodyDamage().getNumPartsBleeding(), b.bleeding(), b.getBleedingTime(),
         b.bandaged()));
   }

   private static void drag(IsoPlayer p, String[] d, long nowNs) throws Exception {
      IsoDeadBody best = null;
      double near = 1e9;
      for (int y = -8; y <= 8; y++) {
         for (int x = -8; x <= 8; x++) {
            var s = IsoWorld.instance.currentCell.getGridSquare(p.getXi() + x, p.getYi() + y, p.getZi());
            for (int i = 0; s != null && i < s.getStaticMovingObjects().size(); i++) {
               IsoMovingObject o = s.getStaticMovingObjects().get(i);
               if (o instanceof IsoDeadBody b && b.pzoptBleed != null && b.DistToSquared(p) < near) {
                  near = b.DistToSquared(p);
                  best = b;
               }
            }
         }
      }
      if (best == null) {
         Log.warn("harness: bleed: no body that bleeds");
         return;
      }
      var m = IsoDeadBody.class.getDeclaredMethod("reanimateZombieForGrapple");
      m.setAccessible(true);
      dragX = best.getX() + Float.parseFloat(d[0]);
      dragY = best.getY() + Float.parseFloat(d[1]);
      dragNs = nowNs + 12_000_000_000L;
      dragged = (IsoZombie)m.invoke(best);
      Log.info("harness: bleed: dragged, bleeds on: " + (dragged != null && dragged.pzoptBleed != null) + ", the body: " + (best.pzoptBleed != null));
   }

   private static void letGo() {
      IsoZombie z = dragged;
      dragged = null;
      try {
         Object had = z.pzoptBleed;
         if (had == null) { // (the game has laid it down by itself)
            Log.info("harness: bleed: let go by the game, " + z.isDead() + ", " + LiquidBleeding.describe() + " near " + z.getX() + "," + z.getY());
            return;
         }
         var m = zombie.characters.IsoGameCharacter.class.getDeclaredMethod("becomeCorpse");
         m.setAccessible(true);
         IsoDeadBody b = had == null ? null : (IsoDeadBody)m.invoke(z);
         Log.info("harness: bleed: let go, bleeds on: " + (b != null && b.pzoptBleed == had));
      } catch (Exception e) {
         Log.warn("harness: bleed: let go: " + e);
      }
   }

   static void end() {
      if (steps != null) {
         turn(System.nanoTime());
      }
   }
}
