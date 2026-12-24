package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Locale;
import zombie.characters.BodyDamage.BodyDamage;
import zombie.characters.BodyDamage.BodyPart;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.objects.IsoDeadBody;
import zombie.network.GameClient;

/**
 * liquidBleeding (2026-12-24): hurt zombies, players and NPCs go on bleeding after the blow, the more the less health they have left, and
 * who dies near the player bleeds out where he lies, into a puddle that grows. Looks only: it reads health and wounds and writes neither.
 * The blood is laid on the ground's film directly (pzopt.LiquidSeep: no particles, no solver); only the nearest wounded let real drops
 * fall. Only what is in the picture bleeds; the dead beside it are paid in larger portions, so their puddle is there when one looks back.
 */
public final class LiquidBleeding {
   private LiquidBleeding() {
   }

   static boolean on() {
      return Config.LIQUID_BLEEDING && Liquid.on();
   }

   /** IsoGameCharacter.pzoptBleed of the living: how much of his health the blows took. */
   private static final class Wound {
      float full, lost; // his health before the first blow; the share that is gone
      double hitAt;     // the last blow
      final LiquidSeep.Drip drip = new LiquidSeep.Drip();
      BodyPart worst;   // a player: the wound that bleeds most
      double oozeAt, fallAt, at, next; // at: looked at last; next: again then
      float x, y;
   }

   /** Somebody who bleeds out: IsoDeadBody.pzoptBleed, or IsoGameCharacter.pzoptBleed while the body is dragged. */
   private static final class Dead {
      IsoMovingObject body;
      LiquidSeep.Pool pool;
      float x, y;
      double inkAt, at, next;
   }

   private static final double EVERY = 0.03; // seconds between two looks at the same body
   private static long frames, ns;

   private static final ArrayList<IsoGameCharacter> hurt = new ArrayList<>(), others = new ArrayList<>();
   private static final ArrayList<Dead> dead = new ArrayList<>();
   private static final IdentityHashMap<IsoGameCharacter, Boolean> listed = new IdentityHashMap<>();
   private static double time, scanAt, airAt; // airAt: until then no other zombie's drop falls, they are on the ground at once
   private static IsoCell cell;
   static long drops, falls, wells, left; // for the log
   static boolean devRest;                // the rig: everybody holds his blood (what it costs, in one run)
   static float devLost = -1F;            // the rig: the share of health a player has lost (-1: his own)

   // ------------------------------------------------------------------------------------------------------- the hooks

   /** IsoGameCharacter.applyDamage, before the health is taken off: every blow, shot, fall and car on a zombie comes by here, and fire. */
   public static void hurt(IsoGameCharacter c, float damage) {
      if (!Config.LIQUID_BLEEDING || damage <= 0F || !(c instanceof IsoZombie) || !on() || c.isOnFire()) {
         return;
      }
      float h = c.getHealth();
      Wound w = wound(c);
      if (w == null || h <= 0F) {
         return;
      }
      if (w.full < h) { // (nobody gets better: a zombie the game has made anew)
         w.full = h;
      }
      w.lost = Math.min(1F, Math.max(w.lost, 1F - Math.max(0F, h - damage) / w.full));
      w.hitAt = time;
   }

   /**
    * Multiplayer, another machine's zombie or player is hit: its health stays with the machine it belongs to. A zombie's is added up here
    * from the blows this one is told of ({@code damage} of the health it came with); of a player only that he was hit: he bleeds for a minute.
    */
   public static void struck(IsoGameCharacter c, float damage) {
      if (!Config.LIQUID_BLEEDING || !GameClient.client || !on() || c.isOnFire()) {
         return;
      }
      if (c instanceof IsoZombie z ? !z.isRemoteZombie() : !(c instanceof IsoPlayer p) || p.isLocalPlayer()) {
         return;
      }
      Wound w = wound(c);
      if (w != null) {
         w.full = Math.max(0.1F, c.getHealth());
         w.lost = Math.min(c instanceof IsoZombie ? 0.95F : 0.6F, w.lost + (c instanceof IsoZombie ? damage / w.full : 0.2F));
         w.hitAt = time;
      }
   }

   private static Wound wound(IsoGameCharacter c) {
      if (c.pzoptBleed instanceof Dead) {
         return null; // a body that is dragged
      }
      Wound w = c.pzoptBleed instanceof Wound q ? q : null;
      if (w == null) {
         c.pzoptBleed = w = new Wound();
      }
      if (listed.put(c, Boolean.TRUE) == null) {
         hurt.add(c);
      }
      return w;
   }

   /** IsoGameCharacter.becomeCorpse: somebody died here and now (the map's own bodies and those of a save do not come by here). */
   public static void died(IsoGameCharacter c, IsoDeadBody b) {
      Object was = c.pzoptBleed;
      c.pzoptBleed = null;
      if (b == null || !on() || c.isAnimal() || b.isSkeleton() || c.isOnFire() || c.getVehicle() != null) {
         return;
      }
      if (was instanceof Dead d) { // it was dragged, and is let go
         d.body = b;
         b.pzoptBleed = d;
         return;
      }
      if (c instanceof IsoZombie z && (z.isReanimatedForGrappleOnly() || z.isFakeDead()) || c instanceof IsoPlayer p && !bleeds(p, was)) {
         return;
      }
      if (dead.size() >= 400) {
         dead.remove(0);
      }
      float[] t = new float[4]; // hips and neck, from the body's place
      if (!LiquidBody.trunk(c, t)) {
         t[0] = t[1] = 0F;
         t[2] = 0.5F * c.getForwardDirectionX();
         t[3] = 0.5F * c.getForwardDirectionY();
      }
      Dead d = new Dead();
      d.body = b;
      d.x = b.getX();
      d.y = b.getY();
      d.pool = new LiquidSeep.Pool(t[0], t[1], t[2], t[3], LiquidSeep.POOL_ML * much() * (0.6F + 0.75F * LiquidSeep.RNG.f()), Config.LIQUID_BLEEDING_S);
      b.pzoptBleed = d;
      dead.add(d);
   }

   /** A player bled when he died, or was struck just before (hunger, illness and the cold leave no puddle). */
   private static boolean bleeds(IsoPlayer p, Object was) {
      BodyDamage bd = p.getBodyDamage();
      return bd != null && bd.getNumPartsBleeding() > 0 || was instanceof Wound w && w.lost > 0F && time - w.hitAt < 30.0;
   }

   /** IsoDeadBody.reanimateZombieForGrapple: a body that is dragged is a character for that while; it bleeds on where it is dragged. */
   public static void dragged(IsoDeadBody b, IsoGameCharacter c) {
      if (b.pzoptBleed instanceof Dead d && c != null) {
         d.body = c;
         c.pzoptBleed = d;
         b.pzoptBleed = null;
      }
   }

   // ------------------------------------------------------------------------------------------------------- each frame

   private static float much() {
      return Config.LIQUID_AMOUNT_PCT / 100F;
   }

   /** Liquid.frameStart: does anybody bleed (and is the liquid's frame needed for it)? */
   static boolean busy(IsoCell c) {
      if (!on() || zombie.SandboxOptions.instance.bloodLevel.getValue() == 1 || c == null) {
         clear();
         return false;
      }
      if (c != cell) {
         clear();
         cell = c;
      }
      for (int i = 0; i < 4; i++) {
         player(IsoPlayer.players[i]);
      }
      long now = System.nanoTime();
      if (now - scanNs > 500_000_000L) { // the other players and the NPCs
         scanNs = now;
         others.clear();
         for (IsoMovingObject o : c.getObjectList()) {
            if (o instanceof IsoPlayer p && !p.isLocalPlayer() && !p.isAnimal()) {
               others.add(p);
            }
         }
      }
      for (int i = 0; i < others.size() && !GameClient.client; i++) {
         player((IsoPlayer)others.get(i));
      }
      return !devRest && (!hurt.isEmpty() || !dead.isEmpty());
   }

   private static long scanNs;

   static void clear() {
      if (hurt.isEmpty() && dead.isEmpty() && cell == null) {
         return;
      }
      for (IsoGameCharacter c : hurt) {
         c.pzoptBleed = null;
      }
      hurt.clear();
      others.clear();
      listed.clear();
      for (Dead d : dead) {
         loose(d);
      }
      dead.clear();
      cell = null;
   }

   private static void loose(Dead d) {
      if (d.body instanceof IsoDeadBody b && b.pzoptBleed == d) {
         b.pzoptBleed = null;
      } else if (d.body instanceof IsoGameCharacter c && c.pzoptBleed == d) {
         c.pzoptBleed = null;
      }
   }

   /** What a player's open wounds and his health make of it; bandaged or closed ones do not bleed (BodyPart.bleeding). */
   private static void player(IsoPlayer p) {
      if (p == null || p.isDead() || p.pzoptBleed instanceof Dead) {
         return;
      }
      BodyDamage bd = p.getBodyDamage();
      if (bd == null) {
         return;
      }
      int n = 0;
      BodyPart worst = null;
      if (devLost >= 0F || bd.getNumPartsBleeding() > 0) {
         for (int i = 0; i < bd.getBodyParts().size(); i++) {
            BodyPart b = bd.getBodyParts().get(i);
            if (b.bleeding()) {
               n++;
               worst = worst == null || b.getBleedingTime() > worst.getBleedingTime() ? b : worst;
            }
         }
      }
      if (n == 0 && devLost > 0F) { // (the rig: a cut in the arm)
         n = 1;
         worst = bd.getBodyPart(zombie.characters.BodyDamage.BodyPartType.ForeArm_L);
      }
      if (n == 0) {
         if (p.pzoptBleed instanceof Wound w && !GameClient.client) {
            w.lost = 0F;
         }
         return;
      }
      Wound w = wound(p);
      float lost = devLost >= 0F ? devLost : 1F - bd.getHealth() / 100F;
      w.lost = Math.max(0.06F, Math.min(1F, lost)) * Math.min(1F, 0.85F + 0.05F * n);
      w.worst = worst;
      w.hitAt = time;
   }

   private static final float[] VIEW = new float[16];

   /** In whose picture it is: 1, near enough to matter soon: 0, not at all: -1. */
   private static int seen(float x, float y, float z) {
      int best = -1;
      for (int i = 0; i < 4; i++) {
         int o = i * 4;
         if (VIEW[o + 2] <= 0F || Math.abs(z - VIEW[o + 3]) > 3F) {
            continue;
         }
         float dx = x - VIEW[o], dy = y - VIEW[o + 1], u = Math.abs(dx - dy) / VIEW[o + 2], v = Math.abs(dx + dy) * TALL[i];
         best = Math.max(best, u < 1F && v < 1F ? 1 : 0);
      }
      return best;
   }

   private static final float[] FAR = new float[2];
   private static final int GRID = 64, PAGES = 420; // the film has 1,024 pages, a square each: trails take no more than these from the wounds
   private static final double[] stamps = new double[GRID * GRID];
   private static int stamped;
   private static double countAt;

   /** A square may take a drop: the bleeding's share of the film's pages is not used up, or the square is one of them. */
   private static boolean room(float x, float y, boolean near) {
      int k = ((int)Math.floor(x) & GRID - 1) + ((int)Math.floor(y) & GRID - 1) * GRID;
      boolean has = stamps[k] > time;
      if (!has && !near && stamped >= PAGES) {
         left++;
         return false;
      }
      stamped += has ? 0 : 1;
      stamps[k] = time + Config.LIQUID_DRY_S;
      return true;
   }

   /** In Liquid.frameStart, after the map: this frame's blood into {@code q}. */
   static void frame(LiquidGpu.Params q, float dt, boolean water) {
      if (dt <= 0F) {
         return;
      }
      long t0 = System.nanoTime();
      time += dt;
      if (time > countAt) {
         countAt = time + 2.0;
         stamped = 0;
         for (double s : stamps) {
            stamped += s > time ? 1 : 0;
         }
      }
      for (int i = 0; i < 4; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         VIEW[i * 4 + 2] = 0F;
         if (p != null && i < IsoPlayer.numPlayers) {
            float zoom = Core.getInstance().getZoom(i), ts = Core.tileScale;
            VIEW[i * 4] = p.getX();
            VIEW[i * 4 + 1] = p.getY();
            VIEW[i * 4 + 2] = Math.max(1F, IsoCamera.getScreenWidth(i) * 0.7F * zoom / (32F * ts));
            VIEW[i * 4 + 3] = p.getZ();
            TALL[i] = 1F / Math.max(1F, IsoCamera.getScreenHeight(i) * 0.75F * zoom / (16F * ts));
         }
      }
      living(q, water);
      dead(q, water);
      frames++;
      ns += System.nanoTime() - t0;
   }

   private static final float[] TALL = new float[4];

   private static void living(LiquidGpu.Params q, boolean water) {
      float sum = 0F;
      for (int i = hurt.size() - 1; i >= 0; i--) {
         IsoGameCharacter c = hurt.get(i);
         Wound w = c.pzoptBleed instanceof Wound k ? k : null;
         if (w == null || c.isDead() || w.lost <= 0F || c.getCurrentSquare() == null || c.isOnFire() || c instanceof IsoZombie && c.getHealth() > w.full + 0.01F) {
            listed.remove(c);
            hurt.set(i, hurt.get(hurt.size() - 1));
            hurt.remove(hurt.size() - 1);
            if (w != null && !c.isDead()) { // (a dead one's: died() asks for it)
               c.pzoptBleed = null;
            }
            continue;
         }
         sum += LiquidSeep.drops(now(c, w));
      }
      float few = Math.min(1F, 300F / Math.max(1F, sum));
      for (int i = 0; i < hurt.size(); i++) {
         IsoGameCharacter c = hurt.get(i);
         Wound w = (Wound)c.pzoptBleed;
         if (time < w.next && w.next - time < 1.0) {
            continue;
         }
         float dt = Math.min(0.1F, (float)Math.abs(time - w.at));
         w.at = time;
         w.next = time + EVERY * (0.7F + 0.6F * LiquidSeep.RNG.f()); // (not all of a horde in one frame)
         float x = c.getX(), y = c.getY(), z = c.getZ(), lost = now(c, w), vx = (x - w.x) / dt, vy = (y - w.y) / dt;
         w.x = x;
         w.y = y;
         if (vx * vx + vy * vy > 100F) {
            vx = vy = 0F;
         }
         if (GameClient.client && c instanceof IsoPlayer && time - w.hitAt > 60.0) {
            w.lost = 0F;
         }
         if (lost <= 0F || c.getVehicle() != null || seen(x, y, z) < 1 || !Liquid.maps(x, y, z)) {
            continue;
         }
         double away = away(x, y);
         boolean near = away < 8.0;
         int limb = part(w.worst), n = w.drip.due(lost, dt, few);
         if (near && time > w.oozeAt) { // it runs down him as well
            w.oozeAt = time + 0.5 + 0.7 * LiquidSeep.RNG.f();
            LiquidBody.ooze(c, limb & 15, (limb >> 4) / 16F, lost);
         }
         if (n == 0 || z - Math.floor(z) > 0.1F) {
            continue; // (on the stairs: the ground's film has none)
         }
         boolean falls = near && (c instanceof IsoPlayer || time > airAt) && !c.isOnFloor();
         for (; n > 0; n--) {
            float ml = LiquidSeep.Drip.ml(lost, few, much());
            if (falls && time > w.fallAt && LiquidBody.fall(c, limb & 15, LiquidSeep.radius(ml, q.scale))) {
               LiquidBleeding.falls++;
               airAt = time + 0.08;
               w.fallAt = time + 0.15 + 0.2 * LiquidSeep.RNG.f(); // (enough of them to see it fall; the solver runs while one is in the air)
               continue;
            }
            float a = LiquidSeep.RNG.f() * 6.2832F, r = 0.16F * (float)Math.sqrt(LiquidSeep.RNG.f()), px = x + r * (float)Math.cos(a), py = y + r * (float)Math.sin(a);
            if (!room(px, py, near)) {
               continue;
            }
            drops++;
            float f = Liquid.seeps(px, py, z, FAR);
            if (c.isOnFloor()) {
               LiquidSeep.well(q, FAR[0], FAR[1], f, 0.035F + 0.02F * LiquidSeep.RNG.f(), ml);
            } else {
               LiquidSeep.drop(q, FAR[0], FAR[1], f, vx, vy, ml);
            }
            if (water && LiquidSeep.RNG.f() < 0.2F) {
               Liquid.inkAt(px, py, z, 0.6F, 0.6F * lost * much());
            }
         }
      }
   }

   /** The share of his health he has lost, as he bleeds now: a zombie's blood gets less again when nobody strikes it. */
   private static float now(IsoGameCharacter c, Wound w) {
      if (c instanceof IsoZombie || GameClient.client && c instanceof IsoPlayer p && !p.isLocalPlayer()) {
         return w.lost * (0.45F + 0.55F * (float)Math.exp(-(time - w.hitAt) / 60.0));
      }
      return w.lost;
   }

   private static void dead(LiquidGpu.Params q, boolean water) {
      for (int i = dead.size() - 1; i >= 0; i--) {
         Dead d = dead.get(i);
         if (time < d.next && d.next - time < 1.0) {
            continue;
         }
         float dt = d.at == 0.0 || time < d.at ? 0.01F : (float)(time - d.at);
         d.at = time;
         d.next = time + 2.0 * EVERY * (0.7F + 0.6F * LiquidSeep.RNG.f());
         IsoMovingObject b = d.body;
         boolean there = b instanceof IsoDeadBody k ? k.getStaticMovingObjectIndex() >= 0 || k.getSquare() == null && d.pool.age < 0.5F : b.getCurrentSquare() != null;
         boolean over = d.pool.age > d.pool.all && (d.pool.done > 0.99F * d.pool.ml || d.pool.age > d.pool.all + 600F);
         if (!there || over || b instanceof IsoGameCharacter c && c.isOnFire()) {
            loose(d);
            dead.remove(i);
            continue;
         }
         float x = b.getX(), y = b.getY(), z = b.getZ();
         int s = b instanceof IsoGameCharacter c && c.getVehicle() != null || z - Math.floor(z) > 0.1F || !Liquid.maps(x, y, z) ? -1 : seen(x, y, z);
         if (s < 0) {
            d.pool.age += dt; // (owed: it lies there when one comes back)
            continue;
         }
         float gone = Math.abs(x - d.x) + Math.abs(y - d.y), gx = x - d.x, gy = y - d.y;
         d.x = x;
         d.y = y;
         boolean near = away(x, y) < 10.0;
         int was = q.nSeeps;
         float f = Liquid.seeps(x, y, z, FAR);
         if (gone > 0.15F * dt && gone < 1F) { // dragged: another puddle begins where it is let go
            d.pool.smear(q, FAR[0], FAR[1], f, dt, gx, gy);
         } else {
            if (gone > 0.05F) {
               d.pool.moved();
            }
            d.pool.step(q, FAR[0], FAR[1], f, dt, s == 0 ? 3F : near ? 0.2F : 0.7F);
         }
         if (q.nSeeps > was) {
            wells += q.nSeeps - was;
            room(x, y, true);
            if (water && time > d.inkAt) {
               d.inkAt = time + 1.5;
               Liquid.inkAt(x, y, z, 1.6F, 0.8F * much() * d.pool.ebb());
            }
         }
      }
   }

   private static double away(float x, float y) {
      double a = 1e9;
      for (int i = 0; i < 4; i++) {
         if (VIEW[i * 4 + 2] > 0F) {
            a = Math.min(a, Math.abs(x - VIEW[i * 4]) + Math.abs(y - VIEW[i * 4 + 1]));
         }
      }
      return a;
   }

   // by BodyPartType: the limb of LiquidBody.LIMBS, and how far down it in sixteenths << 4; 15: none of them (a zombie: where it has blood on it)
   private static final int[] PART = {7 | 240, 9 | 240, 7 | 96, 9 | 96, 6 | 128, 8 | 128, 192, 96, 1 | 240, 1 | 48, 16, 2 | 128, 4 | 128, 3 | 128, 5 | 128, 3 | 240, 5 | 240};

   private static int part(BodyPart b) {
      return b == null || b.getIndex() < 0 || b.getIndex() >= PART.length ? 15 : PART[b.getIndex()];
   }

   static String describe() {
      return String.format(Locale.ROOT, "bleeding: %d hurt, %d dead, %d drops, %d of them fell, %d welled up, %d squares, %d left out, %.1f us a frame", hurt.size(), dead.size(), drops, falls, wells, stamped, left, frames == 0L ? 0.0 : ns / 1e3 / frames);
   }
}
