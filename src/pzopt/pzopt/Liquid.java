package pzopt;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoFloorBloodSplat;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWallBloodSplat;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.weather.ClimateManager;

/**
 * liquidBlood (2026-12-22, docs/findings-liquid-physics-2026-12-22.md): blood and rain water as liquids. Wounds throw jets
 * of particles solved on the GPU (pzopt.LiquidGpu: {@code liquidSolver}), what they hit gets a film that runs, pools, sets
 * and dries ({@code liquidFilm}), rain thins it and washes it away. Looks only: the game's own floor splats are made, saved
 * and sent as ever; while the liquid shows a wound its splats are only not drawn ({@link #holds}), and they come back when
 * its film is gone.
 *
 * <p>Game thread: the wounds ({@link #giblet}, {@link #bleed}) become {@link LiquidSource} jets; {@link #frameStart} hands the
 * frame's events, the map's squares round the player and their light over; {@link #queueFilm} and {@link #queueParticles} put
 * the two draws in their places. Nothing is queued while there is no liquid.
 */
public final class Liquid {
   private Liquid() {
   }

   static boolean on() {
      return Config.LIQUID_BLOOD && Overrides.enabled() && !LiquidGpu.failed && !HdrMac.MAC && !zombie.network.GameServer.server;
   }

   static final LiquidSource source = new LiquidSource();
   static final float LEVEL = 2.4494898F;
   private static IsoCell cell;
   private static int lastFrame = -1, anchorX, anchorY;
   private static long lastNs;
   private static double time;
   private static boolean wasLive;
   private static float liveFor, filmFor; // seconds the particles / the film may still need
   private static float dripFor, foldIn; // the same for single drops off a body; seconds until the ring's used part is only theirs
   private static final int FOLD = 2048;  // particles
   private static boolean anchored;
   private static int shiftX, shiftY; // squares the particles have to be moved by
   static long wounds, bleeds, heldSplats, framesLive, gameNs, gameFrames;

   // ------------------------------------------------------------------------------------------------------- the wounds

   private static long lastWoundNs;
   private static float lastWoundX, lastWoundY;

   /**
    * IsoZombieGiblets' constructor: the game throws a piece of gore from (x, y, z) at (vx, vy). Several come from one blow:
    * the first of a moment makes the wound, the rest add to it. True: the liquid shows it, not the game's sprite.
    */
   public static boolean giblet(float x, float y, float z, float vx, float vy) {
      if (!on() || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return false;
      }
      if (IsoPlayer.numPlayers > 1 && (x < winX + 3 || y < winY + 3 || x > winX + WIN - 3 || y > winY + WIN - 3)) {
         return false; // split screen, players far apart: the map is kept round the first, the game's own blood elsewhere
      }
      synchronized (source) {
         long now = System.nanoTime();
         float v = (float)Math.sqrt(vx * vx + vy * vy), dx = v > 1e-3F ? vx / v : 0F, dy = v > 1e-3F ? vy / v : 1F;
         boolean same = now - lastWoundNs < 60_000_000L && Math.abs(x - lastWoundX) + Math.abs(y - lastWoundY) < 0.3F;
         lastWoundNs = now;
         lastWoundX = x;
         lastWoundY = y;
         anchor(x, y, z);
         // the game's height: levels above the floor; a blow lands between the hips and the head
         float h = (z - (float)Math.floor(z)) * LEVEL;
         if (h < 0.35F) {
            h = 1.05F + 0.35F * (float)Math.abs(Math.sin(now * 1e-6));
         }
         float base = (float)Math.floor(z) * LEVEL;
         float part = same ? 0.35F : 1F, much = much();
         source.reach = Config.LIQUID_DISTANCE_PCT / 100F;
         source.wound(Config.LIQUID_SOLVER != LiquidGpu.DROPS, spacing(), x - anchorX, y - anchorY, base + h, dx, dy, Math.min(1.7F, 0.75F + 0.2F * v), part, much);
         wounds++;
         stain(x, y, h, dx, dy, part * much);
         LiquidBody.blow(cell, x, y, (int)Math.floor(z), h, dx, dy, part, much);
         LiquidPlants.jet(x, y, dx, dy, Math.min(1F, part * (0.5F + 0.12F * v)));
         if (groundShown && !LiquidWaters.at(x + dx * 0.5F, y + dy * 0.5F, z)) { // (open water takes the drops themselves)
            ink(x + dx * 0.5F, y + dy * 0.5F, 0.5F, 2.5F * much);
         }
         liveFor = 6F;
         filmFor = filmSeconds();
         touch(x, y, z);
      }
      return true;
   }

   /** liquidBloodPct as a factor: 1 is the amount every size here was chosen at, the menu's 200 %. */
   private static float much() {
      return Config.LIQUID_AMOUNT_PCT / 200F;
   }

   private static long lastHitNs; // the last wound that hit() made

   /**
    * IsoPlayer.hitConsequences on a multiplayer client: a player's shot or blow took health from another player. The game
    * throws no gore for that (CombatManager.attackCollisionCheck and network.fields.hit.Hit.process call splash for everyone
    * but a player), it only bleeds on the floor. Here the liquid gets what splash gives it for a zombie: as many pieces, from
    * the same height, as fast. Every client in range runs this once a hit, from the same packet; nothing is made or sent.
    */
   public static void hit(zombie.characters.IsoGameCharacter c) {
      if (!on() || c.getVehicle() != null) {
         return;
      }
      float x = c.getX(), y = c.getY();
      long now = System.nanoTime();
      if (lastWoundNs != lastHitNs && now - lastWoundNs < 250_000_000L && Math.abs(x - lastWoundX) + Math.abs(y - lastWoundY) < 1F) {
         return; // the hit that killed: the server's own splatter (GameClient.receiveBloodSplatter) came just before it
      }
      int tries, one; // CombatManager.splash: so many tries, one in {@code one} throws a piece
      switch (zombie.SandboxOptions.instance.bloodLevel.getValue()) {
         case 1 -> {
            return;
         }
         case 2 -> {
            tries = 4;
            one = 5;
         }
         case 4 -> {
            tries = 10;
            one = 2;
         }
         case 5 -> {
            tries = 15;
            one = 1;
         }
         default -> {
            tries = 7;
            one = 3;
         }
      }
      int n = 0;
      for (int i = 0; i < tries; i++) {
         n += Math.random() * one < 1.0 ? 1 : 0;
      }
      float vx = c.getHitDir().x * (1.5F + 3.5F * (float)Math.random()), vy = c.getHitDir().y * (1.5F + 3.5F * (float)Math.random());
      for (int i = 0; i < Math.max(1, n); i++) {
         giblet(x, y, c.getZ() + 0.5F, vx, vy);
      }
      lastHitNs = lastWoundNs;
   }

   /** IsoGameCharacter.splatBloodFloorBig: it bleeds onto the floor. Slowly, from where it stands or lies. */
   public static void bleed(float x, float y, float z, boolean lying) {
      if (!on() || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return;
      }
      synchronized (source) {
         anchor(x, y, z);
         float base = (float)Math.floor(z) * LEVEL, a = (float)(Math.random() * 6.2831853), r = (float)Math.random() * 0.18F;
         boolean fluid = Config.LIQUID_SOLVER != LiquidGpu.DROPS;
         source.jet(LiquidSource.BLOOD, fluid, spacing(), x - anchorX + r * (float)Math.cos(a), y - anchorY + r * (float)Math.sin(a), base + (lying ? 0.06F : 0.5F), 0.12F * (float)Math.cos(a), 0.12F * (float)Math.sin(a),
            lying ? 0.05F : -0.3F, 0.022F, (lying ? 5F : 0.6F) * much(), (float)Math.random() * 0.4F, 0.15F, 0.03F, 0.011F, lying ? 90F : 160F);
         bleeds++;
         if (groundShown && !LiquidWaters.at(x, y, z)) {
            ink(x, y, lying ? 6F : 1.5F, 0.8F * much());
         }
         liveFor = Math.max(liveFor, 8F);
         filmFor = filmSeconds();
         touch(x, y, z);
      }
   }

   /** pzopt.LiquidBody: a drop falls off somebody, {@code h} metres over the floor of its level. */
   static void drop(boolean blood, float x, float y, float z, float h, float r) {
      if (!on()) {
         return;
      }
      synchronized (source) {
         anchor(x, y, z);
         source.jet(blood ? LiquidSource.BLOOD : LiquidSource.WATER, false, spacing(), x - anchorX, y - anchorY, (float)Math.floor(z) * LEVEL + h, 0F, 0F, -0.1F, 0.002F, 0.02F, 0F, 1F, 0.03F, r, 60F);
         dripFor = Math.max(dripFor, 1.5F);
         if (blood) {
            filmFor = filmSeconds();
            touch(x, y, z);
         }
      }
   }

   /**
    * Somebody who drips keeps the ring in use for minutes, and the passes look at all of its used part, up to the whole ring for a handful of drops.
    * While nothing but such drops is in the air they go round in its first FOLD places, and the rest is left out once the last drop there has landed.
    */
   private static void fold(float dt) {
      if (liveFor > 0F) {
         foldIn = 0F; // (a splash: it needs the ring)
         return;
      }
      if (foldIn > 0F) {
         foldIn -= dt;
         if (foldIn <= 0F) {
            source.top = source.slot;
         }
      } else if (source.slot > FOLD || source.top > 2 * FOLD) {
         source.slot = 0;
         foldIn = 1.6F; // (longer than a drop falls)
      }
   }

   private static double nearAt;
   private static float nearX, nearY;

   /** pzopt.LiquidBleeding: a drop falls off somebody; the squares round it are looked at once a second (touch), not for every drop. In frameStart. */
   static void drip(float x, float y, float z, float h, float r) {
      source.jet(LiquidSource.BLOOD, false, spacing(), x - anchorX, y - anchorY, (float)Math.floor(z) * LEVEL + h, 0F, 0F, -0.1F, 0.002F, 0.02F, 0F, 1F, 0.03F, r, 60F);
      dripFor = Math.max(dripFor, 0.9F);
      if (time > nearAt || time < nearAt - 2.0 || Math.abs(x - nearX) + Math.abs(y - nearY) > 2F || filmFor <= 0F) {
         nearAt = time + 1.0;
         nearX = x;
         nearY = y;
         touch(x, y, z);
      }
      filmFor = filmSeconds();
   }

   /** pzopt.LiquidBleeding: blood comes onto the ground at (x, y): {@code o} its place from the anchor; returns the floor's height. In frameStart. */
   static float seeps(float x, float y, float z, float[] o) {
      o[0] = x - anchorX;
      o[1] = y - anchorY;
      if (filmFor <= 0F || boxX1 <= boxX0) {
         touch(x, y, z);
      } else {
         boxX0 = Math.max(-31, Math.min(boxX0, o[0] - 4));
         boxX1 = Math.min(31, Math.max(boxX1, o[0] + 4));
         boxY0 = Math.max(-31, Math.min(boxY0, o[1] - 4));
         boxY1 = Math.min(31, Math.max(boxY1, o[1] + 4));
      }
      filmFor = filmSeconds();
      return (float)Math.floor(z) * LEVEL;
   }

   /** The map round the camera has that place. */
   static boolean maps(float x, float y, float z) {
      return winX != Integer.MIN_VALUE && x > winX + 1 && y > winY + 1 && x < winX + WIN - 1 && y < winY + WIN - 1 && z >= winZ - 1 && z < winZ + 3 && Math.abs(x - anchorX) < 31F && Math.abs(y - anchorY) < 31F;
   }

   static void inkAt(float x, float y, float z, float seconds, float mmPerSecond) {
      if (groundShown && !LiquidWaters.at(x, y, z)) {
         ink(x, y, seconds, mmPerSecond);
      }
   }

   private static final int[] SPOTS = new int[96]; // where it bled last: x, y of each
   private static int spots;
   private static boolean holesNear;
   private static double holesAt;

   /** A door or a window stands where blood may hang on the walls (a wall's blood asks the scene's depth where the opening is). */
   private static boolean holes() {
      if (time < holesAt && time > holesAt - 1.0) {
         return holesNear;
      }
      holesAt = time + 0.2;
      holesNear = false;
      int n = Math.min(spots, SPOTS.length / 2);
      for (Long k : fits) {
         if (holesNear) {
            break;
         }
         int x = (int)(k & 0xFFFFF), y = (int)(k >> 20 & 0xFFFFF);
         for (int j = 0; j < n; j++) {
            if (Math.abs(x - SPOTS[j * 2]) < 7 && Math.abs(y - SPOTS[j * 2 + 1]) < 7) {
               holesNear = true;
               break;
            }
         }
      }
      return holesNear;
   }

   /** Game thread: switched on or to another method in the menu: its programs are made now, not at the first blood. */
   static void reconfigure() {
      if (zombie.iso.IsoWorld.instance != null && zombie.iso.IsoWorld.instance.currentCell != null) {
         zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(LiquidGpu::warm);
      }
   }

   /** No blood in the air or on anything. */
   static boolean idle() {
      return liveFor <= 0F && dripFor <= 0F && filmFor <= 0F && (keep == null || !keep.present);
   }

   private static final org.joml.Vector3f CAR = new org.joml.Vector3f();

   /** The cars round the last wounds (at most six), as a body and a cabin on it: the liquid runs down them. */
   private static void cars(LiquidGpu.Params q) {
      q.cars = 0;
      if (liveFor <= 0F && dripFor <= 0F || cell == null) {
         return;
      }
      int n = Math.min(spots, SPOTS.length / 2);
      for (zombie.vehicles.BaseVehicle v : cell.getVehicles()) {
         if (q.cars >= 6) {
            break;
         }
         if (v == null || v.getScript() == null || v.getScript().getExtents() == null) {
            continue;
         }
         boolean near = false;
         for (int j = 0; j < n && !near; j++) {
            near = Math.abs(v.getX() - SPOTS[j * 2]) < 9F && Math.abs(v.getY() - SPOTS[j * 2 + 1]) < 9F;
         }
         if (near && !LiquidCars.has(v)) { // (it has a shape of its own)
            body(v, q.car, q.cars++ * 12);
         }
      }
   }

   private static void body(zombie.vehicles.BaseVehicle v, float[] a, int k) {
      org.joml.Vector3f e = v.getScript().getExtents();
      org.joml.Vector3f com = v.getScript().getCenterOfMassOffset();
      CarGlass.CabinData cabin = CarGlass.cabinData(v.getScript());
      v.getWorldPos(com.x, 0F, com.z, CAR);
      float x = CAR.x, y = CAR.y;
      v.getWorldPos(com.x, 0F, com.z + 1F, CAR);
      float fx = CAR.x - x, fy = CAR.y - y, l = Math.max(1e-4F, (float)Math.sqrt(fx * fx + fy * fy)), half = e.z * 0.5F;
      String s = String.valueOf(v.getScriptName());
      boolean box = s.contains("Van") || s.contains("Bus") || s.contains("Step") || s.contains("Ambulance");
      a[k] = x - anchorX;
      a[k + 1] = y - anchorY;
      a[k + 2] = fx / l;
      a[k + 3] = fy / l;
      a[k + 4] = half;
      a[k + 5] = e.x * 0.5F;
      a[k + 6] = (float)Math.floor(v.getZ() + 0.01F) * LEVEL;
      a[k + 7] = Math.max(0.5F, v.jniTransform.origin.y + com.y + e.y * 0.5F - a[k + 6]); // the roof over the ground
      a[k + 8] = a[k + 7] * 0.62F; // the bonnet's height
      a[k + 9] = Math.max(-half, box ? -half : cabin.cab0[2] - com.z);
      a[k + 10] = Math.min(half, cabin.cab1[2] - com.z);
   }

   private static final float[] BODY = new float[12];

   /** A blow beside a car: the game's own blood on the side it flies at, as a run over zombie leaves it. */
   private static void stain(float x, float y, float h, float dx, float dy, float amount) {
      if (cell == null || zombie.network.GameClient.client) {
         return;
      }
      for (zombie.vehicles.BaseVehicle v : cell.getVehicles()) {
         if (v == null || v.getScript() == null || Math.abs(v.getX() - x) > 6F || Math.abs(v.getY() - y) > 6F) {
            continue;
         }
         body(v, BODY, 0);
         for (float t = 0F; t < 2F; t += 0.1F) {
            float px = x + dx * t - anchorX - BODY[0], py = y + dy * t - anchorY - BODY[1], s = px * BODY[2] + py * BODY[3], w = -px * BODY[3] + py * BODY[2];
            if (Math.abs(s) < BODY[4] && Math.abs(w) < BODY[5] && h < BODY[7]) {
               String side = BODY[4] - Math.abs(s) < BODY[5] - Math.abs(w) ? s > 0F ? "Front" : "Rear" : v.getLocalPos(x + dx * t, y + dy * t, v.getZ(), CAR).x > 0F ? "Left" : "Right";
               float more = Math.min(1F - v.getBloodIntensity(side), 0.06F * amount * (1F - t * 0.4F));
               if (LiquidCars.has(v)) {
                  LiquidCars.add(v, side, more); // the blood itself is on it: the game's is only its record
               }
               v.setBloodIntensity(side, v.getBloodIntensity(side) + more);
               return;
            }
         }
      }
   }

   private static float filmSeconds() {
      return Config.LIQUID_DRY_S * 3F + 60F;
   }

   static float spacing() {
      return Config.LIQUID_SPACING_MM / 1000F;
   }

   private static void anchor(float x, float y, float z) {
      IsoCell c = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (c != cell) {
         reset(c);
      }
      if (!anchored || Math.abs(x - anchorX) > 24 || Math.abs(y - anchorY) > 24) {
         int nx = (int)Math.floor(x), ny = (int)Math.floor(y);
         if (anchored) { // the particles keep their places
            shiftX += anchorX - nx;
            shiftY += anchorY - ny;
            boxX0 += anchorX - nx;
            boxX1 += anchorX - nx;
            boxY0 += anchorY - ny;
            boxY1 += anchorY - ny;
            source.shift(anchorX - nx, anchorY - ny); // (what bleeds on, too: its blood came out 24 squares away)
         } else {
            boxX0 = boxY0 = boxX1 = boxY1 = 0F;
         }
         anchorX = nx;
         anchorY = ny;
         anchored = true;
      }
   }

   private static void reset(IsoCell c) {
      LiquidBleeding.clear();
      LiquidPlants.clear();
      fits.clear();
      cell = c;
      source.clear();
      anchored = false;
      liveFor = filmFor = dripFor = foldIn = 0F;
      held.clear();
      resetGpu = true;
      LiquidGpu.errands.clear();
      look = new LiquidLook(false);
      if (keep != null) {
         keep.store.close();
      }
      keep = c == null || !persists() ? null : openKeep();
      LiquidWaters.load(keep == null ? null : keep.store.state("waters"));
   }

   // ------------------------------------------------------------------------------------- what stays (pzopt.LiquidKeep)

   private static LiquidKeep keep; // null: the film goes after a while and the game's splats come back
   private static boolean groundBack;

   /** liquidPlaster: plastering a wall takes its blood off, as painting does. */
   public static boolean plasterCleans() {
      return Config.LIQUID_PLASTER && Config.LIQUID_BLOOD && Overrides.enabled();
   }

   /** liquidPersist. In multiplayer the world is the server's: there the liquid is gone after a while, as without it. */
   private static boolean persists() {
      return Config.LIQUID_PERSIST && Overrides.enabled() && !LiquidGpu.failed && !HdrMac.MAC && !zombie.network.GameClient.client && !zombie.network.GameServer.server;
   }

   static boolean keeps() {
      return keep != null;
   }

   private static java.nio.file.Path folder() {
      String f = zombie.ZomboidFileSystem.instance.getFileNameInCurrentSave("pzopt");
      return f == null ? null : java.nio.file.Path.of(f).resolve("liquid");
   }

   private static LiquidKeep openKeep() {
      try {
         LiquidStore store = new LiquidStore(folder());
         LiquidKeep k = new LiquidKeep(store, WORLD);
         LiquidBody.load(store.state("bodies"));
         groundBack = store.state("ground") != null;
         return k;
      } catch (Throwable t) {
         Log.warn("liquid: what lay in this save is not to be read: " + t);
         return null;
      }
   }

   /** The world's keep; also with the liquid switched off, if this save has some. */
   private static LiquidKeep keep() {
      IsoCell c = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (c != null && c != cell && persists() && (on() || groundOn() || java.nio.file.Files.isDirectory(folder()))) {
         reset(c);
      }
      return c == null || c != cell ? null : keep;
   }

   private static final LiquidKeep.World WORLD = new LiquidKeep.World() {
      private boolean in(int x, int y, int l) {
         return x >= winX && x < winX + WIN && y >= winY && y < winY + WIN && l >= winZ - 1 && l <= winZ + 2 && winX != Integer.MIN_VALUE;
      }

      @Override
      public int word(int x, int y, int l) {
         return this.in(x, y, l) ? world[index(x, y, l)] : 0;
      }

      @Override
      public int fit(int x, int y, int l) {
         return this.in(x, y, l) ? world[index(x, y, l) + LiquidGpu.CELLS] : 0;
      }

      @Override
      public void bake(int cx, int cy) {
         IsoChunk c = cell == null ? null : cell.getChunk(cx, cy);
         if (c == null) {
            return;
         }
         c.pzoptBloodVersion++;
         for (int l = c.minLevel; l <= c.maxLevel; l++) {
            c.invalidateRenderChunkLevel(l, 1L);
         }
      }

      @Override
      public void came(LiquidPage p) {
         if (p.face != 0) {
            spot(p.x, p.y);
         }
      }
   };

   /** Each frame of the game: the store follows the player, the rain is counted. */
   private static void keepFrame(float dt) {
      if (keep == null) {
         return;
      }
      ClimateManager cm = ClimateManager.getInstance();
      zombie.GameTime gt = zombie.GameTime.getInstance();
      if (groundBack && zombie.iso.IsoPuddles.getInstance() != null) {
         groundBack = false;
         ground(keep.store.state("ground"));
      }
      keep.store.rain += cm == null || cm.getPrecipitationIsSnow() ? 0.0 : cm.getPrecipitationIntensity() * 0.25 * Config.LIQUID_WASH_PCT / 100.0 * dt;
      int days = zombie.SandboxOptions.instance.bloodSplatLifespanDays.getValue();
      keep.show(on());
      if (!on()) {
         keep.present = false;
         return;
      }
      keep.frame((int)Math.floor(IsoCamera.frameState.camCharacterX), (int)Math.floor(IsoCamera.frameState.camCharacterY), (int)Math.floor(IsoCamera.frameState.camCharacterZ), System.nanoTime() * 1e-9, gt.getWorldAgeHours(),
         gt.getMinutesPerDay() * 60.0 / 24.0, Config.LIQUID_DRY_S, Config.LIQUID_DRY_S * 0.45F, days * 24F);
      if (keep.wetCame) {
         keep.wetCame = false;
         filmFor = Math.max(filmFor, filmSeconds());
      }
      holding |= keep.present;
   }

   /** GameWindow.save: the game is being saved (leaving it: all of the film first), or, {@code all} false, its running save (every half minute). */
   public static void save(boolean all) {
      LiquidKeep k = keep;
      if (k == null || cell == null || IsoWorld.instance == null || IsoWorld.instance.currentCell != cell || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return;
      }
      long t0 = System.nanoTime();
      try {
         synchronized (source) {
            if (all && !LiquidGpu.failed) {
               k.flush(() -> zombie.core.opengl.RenderThread.invokeOnRenderContext(Render::flush));
            }
            k.store.state("bodies", LiquidBody.save());
            k.store.state("waters", LiquidWaters.save());
            if (!groundBack) {
               k.store.state("ground", ground());
            }
            k.store.save();
         }
         if (all) {
            k.store.settle();
            Log.info(String.format(Locale.ROOT, "liquid: saved in %.0f ms: %s", (System.nanoTime() - t0) / 1e6, k.describe()));
         }
      } catch (Throwable t) {
         Log.warn("liquid: not saved: " + t);
      }
   }

   private static final int[] WET = {1, 2, 3}; // IsoPuddles: how wet the ground is, the mud, the puddles' size. The game does not save them.

   private static byte[] ground() {
      zombie.iso.IsoPuddles p = zombie.iso.IsoPuddles.getInstance();
      if (p == null) {
         return null;
      }
      java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(8 + WET.length * 4);
      b.putDouble(zombie.GameTime.getInstance().getWorldAgeHours());
      for (int i : WET) {
         b.putFloat(p.getPuddlesFloat(i).getFinalValue());
      }
      return b.array();
   }

   private static void ground(byte[] was) {
      if (was == null || was.length != 8 + WET.length * 4 || !groundOn()) {
         return;
      }
      zombie.iso.IsoPuddles p = zombie.iso.IsoPuddles.getInstance();
      java.nio.ByteBuffer b = java.nio.ByteBuffer.wrap(was);
      if (Math.abs(zombie.GameTime.getInstance().getWorldAgeHours() - b.getDouble()) > 1.0) {
         return; // (another day's)
      }
      for (int i : WET) {
         float v = b.getFloat();
         if (v >= 0F && v <= 10F && v > p.getPuddlesFloat(i).getFinalValue()) {
            p.getPuddlesFloat(i).setFinalValue(v);
         }
      }
   }

   private static final int FLOOR = 1, SIDES = 0x1FE, THINGS = 8 | 16; // the film's faces, a bit each
   private static LiquidLook look = new LiquidLook(false); // without a store (multiplayer, liquidPersist off): where the blood is

   /** IsoGridSquare.removeBlood: somebody cleaned here, the floor of the squares round it (as the game's splats) and what stands on this one; onlyWall: IsoObject.cleanWallBlood. */
   public static void clean(IsoGridSquare s, boolean onlyWall) {
      if (s == null || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return;
      }
      LiquidKeep k = keep();
      if (k == null && !looks()) {
         return;
      }
      synchronized (source) {
         wipe(k, s.x, s.y, s.z, onlyWall ? SIDES & ~THINGS : FLOOR | SIDES);
         for (int i = 0; i < 9 && !onlyWall; i++) {
            if (i != 4) {
               wipe(k, s.x + i % 3 - 1, s.y + i / 3 - 1, s.z, FLOOR);
               unseen(cell.getGridSquare(s.x + i % 3 - 1, s.y + i / 3 - 1, s.z));
            }
         }
      }
   }

   /** The game's splats on the walls beside a cleaned square that the liquid stands for and has nothing of there: nobody sees them to clean them, and from afar they would be back. */
   private static void unseen(IsoGridSquare s) {
      if (s == null || zombie.network.GameClient.client || blood(s, 2)) { // (in multiplayer they are the server's)
         return;
      }
      for (int i = 0; i < s.getObjects().size(); i++) {
         if (s.getObjects().get(i).wallBloodSplats != null) {
            s.getObjects().get(i).wallBloodSplats.removeIf(Liquid::holds);
         }
      }
   }

   private static void wipe(LiquidKeep k, int x, int y, int level, int faces) {
      if (k != null) {
         k.wipe(x, y, level, faces);
      } else {
         look.wipe(x, y, level, faces);
      }
   }

   /** Nothing is kept, and there is a film. */
   private static boolean looks() {
      return keep == null && on() && filmFor > 0F && IsoWorld.instance != null && IsoWorld.instance.currentCell == cell;
   }

   /** IsoGridSquare.haveBlood...: is there any of the liquid's to be cleaned? 1 the floor, 2 walls and what stands there, 3 either. */
   public static boolean blood(IsoGridSquare s, int where) {
      if (s == null || Thread.currentThread() != zombie.GameWindow.gameThread || !on()) {
         return false;
      }
      LiquidKeep k = keep();
      int faces = (((where & 1) != 0 ? FLOOR : 0) | ((where & 2) != 0 ? SIDES : 0)) & LiquidKeep.faces(WORLD.word(s.x, s.y, s.z), WORLD.fit(s.x, s.y, s.z));
      return k != null ? k.seen(s.x, s.y, s.z, faces) : looks() && look.seen(s.x, s.y, s.z, faces);
   }

   private static boolean resetGpu;
   static String tag = ""; // the rig: the variant's name in the GPU sections

   static String rainState() {
      return "rain " + streamRain + ", level " + groundLevel(null);
   }

   /** The rig (liquid_rig=clean): one small drop at the north wall. h: metres over the floor. */
   static void speck(float x, float y, float z, float h) {
      synchronized (source) {
         anchor(x, y, z);
         source.jet(LiquidSource.BLOOD, false, spacing(), x - anchorX, y - anchorY, (float)Math.floor(z) * LEVEL + h, 0F, -3F, 0F, 0.002F, 0.02F, 0F, 1F, 0.03F, 0.0025F, 60F);
         liveFor = Math.max(liveFor, 3F);
         filmFor = filmSeconds();
         touch(x, y, z);
      }
   }

   /** The rig (liquid_pour): about so many litres of blood poured out at a place on the ground, in three seconds. */
   static void pour(float x, float y, float litres) {
      synchronized (source) {
         anchor(x, y, 0F);
         source.jet(LiquidSource.BLOOD, false, spacing(), x - anchorX, y - anchorY, 0.9F, 0F, 0F, -0.5F, 0.04F, 3F, 0F, 1F, 0.03F, 0.012F, 700F * litres);
         liveFor = Math.max(liveFor, 8F);
         filmFor = filmSeconds();
         lastWoundX = x;
         lastWoundY = y;
         touch(x, y, 0F);
      }
   }

   /** The rig: as if nothing had bled yet, the same chances again. */
   /** The map's words of a square (rig log). */
   static String words(int x, int y, int l) {
      int i = index(x, y, l);
      return Integer.toHexString(world[i]) + "/" + Integer.toHexString(light[i]);
   }

   static void restart(String name) {
      synchronized (source) {
         release(true);
         LiquidKeep k = keep;
         reset(cell);
         if (keep != null && k != null) { // (an empty one, and nothing of it gets into the save)
            k.show(false);
            keep.store.close();
            keep = new LiquidKeep(new LiquidStore(null), WORLD);
         }
         source.reseed();
         tag = name;
      }
   }

   // ------------------------------------------------------------------------------------------------ the game's own splats

   private static final class Held {
      IsoChunk chunk;
      IsoFloorBloodSplat splat;
      IsoObject wall; // (or one of its wall splats)
      IsoWallBloodSplat wallSplat;
      boolean north;
      double until;
   }

   private static final Map<Object, Boolean> held = Collections.synchronizedMap(new IdentityHashMap<>());
   private static final ArrayDeque<Held> heldOrder = new ArrayDeque<>();
   private static final ArrayDeque<Held> newWalls = new ArrayDeque<>(); // wall splats of this frame's blows
   private static volatile boolean holding;

   /** IsoChunk.addBloodSplat, a new splat of the running game: does the liquid show it? */
   public static boolean hold(IsoChunk chunk, IsoFloorBloodSplat b) {
      if (!on() || !anchored || filmFor <= 0F || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return false;
      }
      float x = chunk.wx * 8 + b.x - anchorX, y = chunk.wy * 8 + b.y - anchorY;
      if (x < boxX0 - 3 || x > boxX1 + 3 || y < boxY0 - 3 || y > boxY1 + 3) {
         return false; // no liquid there
      }
      if (keep != null) {
         keep.hold(chunk.wx, chunk.wy, Float.floatToRawIntBits(b.worldAge));
         holding = true;
         heldSplats++;
         return keep.hides(Float.floatToRawIntBits(b.worldAge));
      }
      Held h = new Held();
      h.chunk = chunk;
      h.splat = b;
      h.until = time + Math.max(Config.LIQUID_DRY_S * 4F, filmSeconds());
      held.put(b, Boolean.TRUE);
      synchronized (heldOrder) {
         heldOrder.add(h);
      }
      holding = true;
      heldSplats++;
      return true;
   }

   /**
    * IsoGridSquare.DoSplat, a new splat on a wall. The game lays it before it tells of the wound, so it is only left out for now:
    * {@link #walls} decides at the frame's start. True: not to be drawn, no new bake.
    */
   public static boolean holdWall(IsoObject wall, IsoWallBloodSplat b, boolean north) {
      if (!on() || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return false;
      }
      Held h = new Held();
      h.wall = wall;
      h.wallSplat = b;
      h.north = north;
      held.put(b, Boolean.TRUE);
      newWalls.add(h);
      holding = true;
      return true;
   }

   /** The new wall splats: where the liquid is and knows the wall it shows the blow, elsewhere the game's splat is drawn. */
   private static void walls() {
      for (int n = newWalls.size(); n > 0; n--) {
         Held h = newWalls.poll();
         IsoGridSquare s = h.wall.getSquare();
         boolean near = false, known = false;
         if (s != null && on() && anchored && filmFor > 0F) {
            int x = s.getX(), y = s.getY(), l = s.getZ();
            float a = x + 0.5F - anchorX, b = y + 0.5F - anchorY;
            near = a >= boxX0 - 3 && a <= boxX1 + 3 && b >= boxY0 - 3 && b <= boxY1 + 3 && x >= winX && x < winX + WIN && y >= winY && y < winY + WIN && l >= winZ - 1 && l <= winZ + 2;
            known = near && (world[index(x, y, l)] & (h.north ? 2 | 8 : 4 | 16)) != 0; // (8, 16 alone: a fence of wire or bars)
         }
         if (known && keep != null) {
            keep.hold(s.getX() >> 3, s.getY() >> 3, Float.floatToRawIntBits(h.wallSplat.worldAge));
            held.remove(h.wallSplat);
            heldSplats++;
            if (!keep.hides(Float.floatToRawIntBits(h.wallSplat.worldAge))) {
               s.invalidateRenderChunkLevel(1L);
            }
         } else if (known) {
            held.put(h.wallSplat, Boolean.TRUE); // (the first wound in a world has emptied it)
            h.until = time + Math.max(Config.LIQUID_DRY_S * 4F, filmSeconds());
            synchronized (heldOrder) {
               heldOrder.add(h);
            }
            heldSplats++;
         } else if (near && fill > 0) {
            newWalls.add(h); // the map is still coming in
         } else {
            held.remove(h.wallSplat);
            if (s != null) {
               s.invalidateRenderChunkLevel(1L);
            }
         }
      }
   }

   /** Any of these the game draws itself? */
   public static boolean drawn(java.util.List<IsoWallBloodSplat> splats) {
      for (int i = 0; i < splats.size(); i++) {
         if (!holds(splats.get(i))) {
            return true;
         }
      }
      return false;
   }

   /** The bakes: leave this splat (of a floor, of a wall) out. */
   public static boolean holds(Object b) {
      if (!holding) {
         return false;
      }
      LiquidKeep k = keep;
      if (k != null && (b instanceof IsoFloorBloodSplat f ? k.hides(Float.floatToRawIntBits(f.worldAge)) : b instanceof IsoWallBloodSplat w && k.hides(Float.floatToRawIntBits(w.worldAge)))) {
         return true;
      }
      return held.containsKey(b);
   }

   /** No film is drawn any more: the game's splats are back, and what is on the pages does not return beside them with the next wound. */
   private static void ended() {
      if (holding && keep == null) {
         release(true);
         look = new LiquidLook(false);
         resetGpu = true;
      }
   }

   private static void release(boolean all) {
      if (!holding) {
         return;
      }
      synchronized (heldOrder) {
         while (!heldOrder.isEmpty() && (all || heldOrder.peek().until < time)) {
            Held h = heldOrder.poll();
            if (h.wall != null) {
               if (held.remove(h.wallSplat) != null && h.wall.getSquare() != null) {
                  h.wall.getSquare().invalidateRenderChunkLevel(1L);
               }
            } else if (held.remove(h.splat) != null && h.chunk.pzoptBlood != null | h.chunk.floorBloodSplats.size() > 0) {
               h.chunk.pzoptBloodVersion++;
               h.chunk.invalidateRenderChunkLevel((int)Math.floor(h.splat.z), 1L);
            }
         }
         holding = !heldOrder.isEmpty() || !newWalls.isEmpty() || keep != null && keep.present;
      }
   }

   // ------------------------------------------------------------------------------------------------- the map round it

   private static final int[] world = new int[LiquidGpu.WORLD], light = new int[LiquidGpu.CELLS];
   private static float boxX0, boxY0, boxX1, boxY1; // where liquid may be, relative to the anchor
   private static boolean worldDirty, lightDirty, landDirty;
   private static int row, lrow;
   static final int WIN = 60; // squares a side: the map kept round the camera (64 are there, by the square's number & 63)
   private static int winX = Integer.MIN_VALUE, winY, winZ;

   private static void spot(int x, int y) {
      for (int j = Math.min(spots, SPOTS.length / 2) - 1; j >= 0; j--) {
         if (Math.abs(x - SPOTS[j * 2]) < 4 && Math.abs(y - SPOTS[j * 2 + 1]) < 4) {
            return;
         }
      }
      int at = spots++ % (SPOTS.length / 2);
      SPOTS[at * 2] = x;
      SPOTS[at * 2 + 1] = y;
      holesAt = 0.0;
   }

   private static void touch(float x, float y, float z) {
      int at = spots++ % (SPOTS.length / 2);
      SPOTS[at * 2] = (int)x;
      SPOTS[at * 2 + 1] = (int)y;
      LiquidCars.near(x, y);
      LiquidPlants.touched(x, y);
      if (LiquidPlants.beside(x, y, world)) {
         dripFor = Math.max(dripFor, 12F); // (it goes on falling off the leaves)
      }
      holesAt = 0.0;
      float a = x - anchorX, b = y - anchorY;
      if (filmFor <= 0F || boxX1 <= boxX0) {
         boxX0 = a - 4;
         boxX1 = a + 4;
         boxY0 = b - 4;
         boxY1 = b + 4;
      }
      boxX0 = Math.max(-31, Math.min(boxX0, a - 4));
      boxX1 = Math.min(31, Math.max(boxX1, a + 4));
      boxY0 = Math.max(-31, Math.min(boxY0, b - 4));
      boxY1 = Math.min(31, Math.max(boxY1, b + 4));
      int ix = (int)Math.floor(x), iy = (int)Math.floor(y);
      for (int j = -4; j <= 4 && winX != Integer.MIN_VALUE; j++) { // the squares round the wound are there at once
         if (iy + j >= winY && iy + j < winY + WIN && ix - 5 >= winX && ix + 5 < winX + WIN) {
            cells(ix - 5, ix + 5, iy + j);
         }
      }
   }

   /** The map's window follows the camera: what is new comes in at once when little is, else a few rows a frame. */
   private static void window(int playerIndex, float dt) {
      int x = (int)Math.floor(IsoCamera.frameState.camCharacterX) - WIN / 2, y = (int)Math.floor(IsoCamera.frameState.camCharacterY) - WIN / 2, z = (int)Math.floor(IsoCamera.frameState.camCharacterZ);
      int dx = x - winX, dy = y - winY;
      if (winX == Integer.MIN_VALUE || z != winZ || Math.abs(dx) > 8 || Math.abs(dy) > 8) {
         winX = x;
         winY = y;
         winZ = z;
         java.util.Arrays.fill(world, 0);
         LiquidWaters.forget();
         java.util.Arrays.fill(light, 0);
         worldDirty = lightDirty = true;
         fill = WIN;
      } else {
         winX = x;
         winY = y;
         for (int i = 0; i < WIN && dx != 0; i++) {
            int a = dx > 0 ? x + WIN - dx : x, b = dx > 0 ? x + WIN - 1 : x - dx - 1;
            cells(a, b, y + i);
            lights(a, b, y + i, playerIndex);
         }
         for (int j = 0; j < Math.abs(dy); j++) {
            int r = dy > 0 ? y + WIN - 1 - j : y + j;
            cells(x, x + WIN - 1, r);
            lights(x, x + WIN - 1, r, playerIndex);
         }
      }
      int c = FBORenderCutaways.getInstance().pzoptCollapsed(playerIndex);
      opened = c != 0;
      if (c != collapsed) { // the player went into a building, or out: the rain in front of its rooms at once
         collapsed = c;
         for (int j = 0; j < WIN; j++) {
            for (int i = 0; i < WIN; i++) {
               int k = index(x + i, y + j, winZ), w = world[k];
               if ((w & 128) != 0) {
                  int u = w & ~OPENED | (open(cell.getGridSquare(x + i, y + j, winZ)) ? OPENED : 0);
                  if (u != w) {
                     world[k] = u;
                     worldDirty = true;
                  }
               }
            }
         }
      }
      // the middle rows first (where the player is), then round and round
      rowsOwed = Math.min(4F, rowsOwed + dt * 60F); // the whole map a second, the light twice
      for (int k = fill > 0 ? 6 : (int)rowsOwed; k > 0; k--) {
         rowsOwed = Math.max(0F, rowsOwed - 1F);
         int r = fill > 0 ? y + WIN / 2 + ((WIN - fill & 1) == 0 ? (WIN - fill) / 2 : -(WIN - fill + 1) / 2) : y + row++ % WIN;
         fill = Math.max(0, fill - 1);
         if (r < y || r >= y + WIN) {
            r = y;
         }
         cells(x, x + WIN - 1, r);
         lights(x, x + WIN - 1, r, playerIndex);
      }
      lightsOwed = Math.min(4F, lightsOwed + dt * 60F);
      for (; lightsOwed >= 1F; lightsOwed -= 1F) {
         lights(x, x + WIN - 1, y + lrow++ % WIN, playerIndex);
      }
   }

   private static final int PLATED = 1 << 30; // a wall with a vent, a switch, a sign on it: LiquidDrawGlsl.FILM_V
   private static final int PROUD = 1 << 31;  // a wall whose picture stands out from its edge (logs, a toilet's partition); with PLATED further
   private static boolean plated;            // skin()'s square is one
   private static final int OPENED = 1 << 29; // a room whose roof (or the floor over it) is not drawn: LiquidRainGlsl.indoors
   private static int collapsed;
   private static boolean opened;

   private static boolean open(IsoGridSquare s) {
      if (!opened || s == null || s.isOutside() || !s.TreatAsSolidFloor()) {
         return false;
      }
      IsoGridSquare up = cell.getGridSquare(s.x, s.y, s.z + 1);
      return up == null ? s.associatedBuilding != null && FBORenderCutaways.getInstance().pzoptCollapsed(0, s.associatedBuilding) : FBORenderCutaways.getInstance().pzoptSquareHidden(0, up);
   }

   private static boolean tops; // furniture blood can lie on was seen
   private static int fill;
   private static float rowsOwed, lightsOwed;

   private static int index(int x, int y, int l) {
      return x & 63 | (y & 63) << 6 | (l & 7) << 12;
   }

   private static void cells(int x0, int x1, int y) {
      if (cell == null) {
         return;
      }
      for (int l = winZ - 1; l <= winZ + 2; l++) {
         for (int x = x0; x <= x1; x++) {
            square(x, y, l);
         }
      }
   }

   private static void square(int x, int y, int l) {
            IsoGridSquare s = cell.getGridSquare(x, y, l);
            int w = l == winZ && s == null ? 0 : 128, fit = 0;
            if (s != null) {
               if (s.TreatAsSolidFloor()) {
                  w |= 1;
               }
               // the props of the walls on its north and west edge; an open window or door lets liquid through
               if (s.has(IsoFlagType.collideN) || s.has(IsoFlagType.WallN) || s.has(IsoFlagType.WallNW) || s.has(IsoFlagType.windowN)) {
                  w |= 2;
               }
               if (s.has(IsoFlagType.collideW) || s.has(IsoFlagType.WallW) || s.has(IsoFlagType.WallNW) || s.has(IsoFlagType.windowW)) {
                  w |= 4;
               }
               if (s.has(IsoFlagType.exterior)) {
                  w |= 64;
               }
               IsoObject n = null, v = null;
               if (!s.getSpecialObjects().isEmpty()) {
                  n = s.getDoorOrWindow(true);
                  v = s.getDoorOrWindow(false);
               }
               if ((w & 6) != 0 || n != null || v != null) {
                  w = n == null ? w : hole(s, n, w, 2, 8, s.has(IsoFlagType.WallN) || s.has(IsoFlagType.WallNW));
                  w = v == null ? w : hole(s, v, w, 4, 16, s.has(IsoFlagType.WallW) || s.has(IsoFlagType.WallNW));
                  int open = w & 24;
                  boolean rail = rails(s);
                  w |= (w & 6) == 0 || stand == 0F ? 0 : stand < 0.31F ? PROUD : PROUD | PLATED;
                  if (rail) {
                     w = rail(w, railN, 2, 8, open);
                     w = rail(w, railW, 4, 16, open);
                     if (x - anchorX >= boxX0 && x - anchorX <= boxX1 && y - anchorY >= boxY0 && y - anchorY <= boxY1 || keep != null && keep.present) {
                        railsAt = time;
                     }
                  }
                  if (rail || n != null || v != null) {
                     fit = fitting(rail ? s : null, n, v) | ((w & ~open & 10) == 10 ? railN - 1 : 0) << 28;
                     fit |= (w & ~open & 20) == 20 ? Math.max(fit >>> 28, railW - 1) << 28 : 0;
                  }
                  if (n != null || v != null) {
                     tops = true;
                     if (fits.size() < 4096) {
                        fits.add((long)(x & 0xFFFFF) | (long)(y & 0xFFFFF) << 20 | (long)(l + 64) << 40);
                     }
                  }
               }
               IsoObject floor = s.getFloor();
               if (floor != null && floor.getProperties() != null && floor.getProperties().has(zombie.core.properties.IsoPropertyType.GRASS_FLOOR)) {
                  w |= 1 << 27; // a lawn: the blades stand in what lies on it
               }
               if (s.has(IsoFlagType.exterior) && zombie.iso.fboRenderChunk.FBORenderSnow.getInstance().gridSquareIsSnow(x, y, l)) {
                  w |= 1 << 28; // snow: it soaks in
               }
               plant = 0;
               plated = false;
               int skin = s.getObjects().size() > 1 ? skin(s) : 0;
               if (plated && (w & 6) != 0) {
                  w |= PLATED;
               }
               if (skin != 0) {
                  w |= skin << 16 | (plant != 0 ? 1 << 26 : 0);
                  fit |= plant;
                  tops = true;
               }
               if (s.isSolidTrans() || s.isSolid()) {
                  int top = 0;
                  java.util.List<IsoObject> os = s.getObjects();
                  for (int i = 0; i < os.size(); i++) {
                     IsoObject o = os.get(i);
                     if (o.getProperties() != null && (o.getProperties().isTable() || o.getProperties().getSurface() >= 28)) { // a table, a counter; not a chair's seat
                        top = Math.max(top, (int)(o.getSurfaceOffsetNoTable() / 96F * 255F));
                     }
                  }
                  if (top > 0) {
                     w |= 32 | Math.min(255, top) << 8;
                  }
               }
            }
            int i = index(x, y, l);
            if (l == winZ && open(s)) {
               w |= OPENED;
            }
            if (world[i] != w) {
               world[i] = w;
               worldDirty = true;
            }
            if (world[i + LiquidGpu.CELLS] != fit) {
               world[i + LiquidGpu.CELLS] = fit;
               worldDirty = true;
            }
            int land = LiquidWaters.ground(s, x, y, l) & LiquidWaters.BITS | (s == null ? 0 : LiquidRivers.ground(s, x, y, l) & LiquidRivers.BITS);
            if (world[i + 2 * LiquidGpu.CELLS] != land) {
               world[i + 2 * LiquidGpu.CELLS] = land;
               worldDirty = landDirty = true;
            }
            if (l == 0 && LiquidPlants.square(s, x, y, world)) {
               worldDirty = true;
            }
   }

   /** The squares with a door or a window, seen since the world came in (x, y 20 bits, level + 64). */
   private static final java.util.LinkedHashSet<Long> fits = new java.util.LinkedHashSet<>();

   /** 0 shut, 1 it stands open (a window: or it is broken), 2 a window's whole pane. */
   static int state(IsoObject o) {
      if (o instanceof zombie.iso.objects.IsoDoor d) {
         return d.isOpen() ? 1 : 0;
      }
      if (o instanceof zombie.iso.objects.IsoWindow w) {
         return w.isOpen() || w.isSmashed() || w.isGlassRemoved() || w.isDestroyed() ? 1 : 2;
      }
      return o instanceof zombie.iso.objects.IsoThumpable t && (t.isWindow() || t.isOpen()) ? 1 : 0;
   }

   private static boolean pane(IsoObject o) {
      return o instanceof zombie.iso.objects.IsoWindow || o instanceof zombie.iso.objects.IsoThumpable t && t.isWindow();
   }

   /** What a door or a window makes of its edge of the square: shut a wall, open none; a window's opening lets through what comes at its height. */
   private static int hole(IsoGridSquare s, IsoObject o, int w, int wall, int gap, boolean solid) {
      boolean open = state(o) == 1;
      return pane(o) ? w | wall | (open ? gap : 0) : open && !solid ? w & ~wall : w | wall;
   }

   // ---- fences: what stands on an edge of a square and is no wall. Their blood goes where a door's does, on the picture itself (the
   // fit skins); the map says how high one closes its edge (OPENN / OPENW with the wall's bit: up to the fifteenths of a level in the
   // second word's top four bits; without it: it lets through what misses its picture).
   private static final int THROUGH = 1, WALL = 17; // of an edge: 0 nothing, 1 wire, bars, pickets, 2 .. 16 closed up to n - 1 fifteenths, 17 a wall
   private static final java.util.IdentityHashMap<zombie.iso.sprite.IsoSprite, Integer> RAILS = new java.util.IdentityHashMap<>();
   private static int railN, railW;
   private static float stand; // how far the walls rails() saw stand before their edge (TileDepthFix.stand)
   private static double railsAt = -9.0; // when one was last seen where blood may be

   /** What each edge of the square is closed by; a fence among it? */
   private static boolean rails(IsoGridSquare s) {
      railN = railW = 0;
      stand = 0F;
      boolean any = false;
      java.util.List<IsoObject> os = s.getObjects();
      for (int i = 0; i < os.size(); i++) {
         int f = rail(os.get(i));
         railN = Math.max(railN, f & 31);
         railW = Math.max(railW, f >> 5);
         any |= fence(f);
         if (((f & 31) == WALL || f >> 5 == WALL) && os.get(i).getSprite().depthTexture != null) {
            stand = Math.max(stand, os.get(i).getSprite().depthTexture.pzoptStand);
         }
      }
      return any;
   }

   private static boolean fence(int f) {
      return (f & 31) % WALL != 0 || (f >> 5) % WALL != 0;
   }

   /** A fence's edge in the square's word; open: a broken window's gap has the height already. */
   private static int rail(int w, int r, int wall, int gap, int open) {
      return (w & wall) == 0 || r == 0 || r == WALL ? w : r == THROUGH || open != 0 ? w & ~wall | gap : w | gap;
   }

   /** THROUGH .. WALL of the object's north edge | of its west edge << 5; 0: it stands on neither. */
   private static int rail(IsoObject o) {
      zombie.iso.sprite.IsoSprite sp = o == null ? null : o.getSprite();
      if (sp == null || sp.getProperties() == null || o instanceof zombie.iso.IsoMovingObject) {
         return 0;
      }
      Integer had = RAILS.get(sp);
      if (had == null) {
         zombie.core.textures.Texture t = sp.getTextureForCurrentFrame(o.getDir(), o);
         if (t != null && (!t.isReady() || t.getMask() == null)) { // (still loading)
            return 0;
         }
         zombie.core.properties.PropertyContainer p = sp.getProperties();
         String sound = p.get(zombie.core.properties.IsoPropertyType.DOOR_SOUND);
         boolean gate = sound != null && sound.contains("Gate");
         had = edge(p, t, true, gate) | edge(p, t, false, gate) << 5;
         RAILS.put(sp, had);
         if (fence(had) && LiquidRig.active()) {
            Log.info("harness: liquid: fence " + sp.getName() + " N " + (had & 31) + " W " + (had >> 5));
         }
      }
      // what a player built is a wall unless it is made as a fence
      return had != 0 && o instanceof zombie.iso.objects.IsoThumpable t && !t.isDoor() && !t.isHoppable() && !low(sp.getProperties()) ? (had & 31) != 0 ? (had >> 5 != 0 ? WALL << 5 : 0) | WALL : WALL << 5 : had;
   }

   private static boolean low(zombie.core.properties.PropertyContainer p) {
      return p.has(zombie.core.properties.IsoPropertyType.FENCE_TYPE_LOW) || p.has(zombie.core.properties.IsoPropertyType.FENCE_TYPE_HIGH) || p.has(IsoFlagType.HoppableN) || p.has(IsoFlagType.HoppableW)
         || p.has(IsoFlagType.TallHoppableN) || p.has(IsoFlagType.TallHoppableW);
   }

   private static int edge(zombie.core.properties.PropertyContainer p, zombie.core.textures.Texture t, boolean north, boolean gate) {
      boolean wall = p.has(north ? IsoFlagType.WallN : IsoFlagType.WallW) || p.has(IsoFlagType.WallNW);
      if (p.has(north ? IsoFlagType.doorN : IsoFlagType.doorW)) {
         return gate ? shape(t, north) : 0; // (Liquid.hole knows the doors)
      }
      if (!wall && !p.has(north ? IsoFlagType.collideN : IsoFlagType.collideW)) {
         return 0;
      }
      if (p.has(north ? IsoFlagType.WindowN : IsoFlagType.WindowW) || p.has(north ? IsoFlagType.windowN : IsoFlagType.windowW) || p.has(north ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW)
         || wall && !low(p)) {
         return WALL;
      }
      return shape(t, north);
   }

   /** How high the picture closes the edge, from its columns between the tile's middle and its side. */
   private static int shape(zombie.core.textures.Texture t, boolean north) {
      if (t == null || t.getWidthOrig() != 64 * Core.tileScale) {
         return WALL;
      }
      int half = 32 * Core.tileScale, level = 96 * Core.tileScale, n = 0, full = 0;
      int[] tops = new int[half];
      for (int k = 1; k < half - 1; k++) {
         int x = north ? half + k : half - 1 - k, foot = level + k / 2, top = 0;
         for (int h = 1; h <= level; h++) {
            if (t.isMaskSet(x, foot - h)) {
               top = h;
               full++;
            }
         }
         if (top > 0) {
            tops[n++] = top;
         }
      }
      if (n == 0) {
         return THROUGH; // nothing to be seen: nothing to hang on
      }
      java.util.Arrays.sort(tops, 0, n);
      int top = tops[n / 2];
      return full < 0.8F * top * (half - 2) ? THROUGH : top > 0.93F * level ? WALL : 1 + Math.max(1, Math.min(15, Math.round(15F * top / level)));
   }

   /** The skin of the doors, windows and fences on a square's edges, and how the doors stand. s: it has fences; else null. */
   private static int fitting(IsoGridSquare s, IsoObject n, IsoObject v) {
      int bits = n != null || v != null ? 4096 : 0, k = 0;
      for (int i = 0; s != null && i < s.getObjects().size() && k < standing.length - 2; i++) {
         IsoObject o = s.getObjects().get(i);
         if (o != n && o != v && fence(rail(o)) && depth(o) != null) {
            standing[k++] = o;
         }
      }
      for (IsoObject o : new IsoObject[] {n, v}) {
         if (o == null) {
            continue;
         }
         int st = state(o);
         bits |= st == 1 ? 2048 : st == 2 ? 1024 : 0;
         if ((st != 1 || !pane(o)) && o.getSprite() != null && depth(o) != null) {
            standing[k++] = o;
         }
      }
      return bits | layer(k, false);
   }

   /** Doors open and panes break: where blood is, their squares are looked at every frame (the map comes round once a second). */
   private static void fittings(int playerIndex) {
      if (fits.isEmpty() || idle()) {
         return;
      }
      int left = 256;
      for (java.util.Iterator<Long> it = fits.iterator(); it.hasNext() && left > 0; left--) {
         long k = it.next();
         int x = (int)(k & 0xFFFFF), y = (int)(k >> 20 & 0xFFFFF), l = (int)(k >> 40) - 64;
         if (x < winX || x >= winX + WIN || y < winY || y >= winY + WIN || l < winZ - 1 || l > winZ + 2) {
            it.remove();
         } else if (x - anchorX >= boxX0 && x - anchorX <= boxX1 && y - anchorY >= boxY0 && y - anchorY <= boxY1 && (filmFor > 0F || liveFor > 0F || dripFor > 0F) || keep != null && keep.blood(x, y, l, 0x1E0, 0F)) {
            IsoGridSquare s = cell.getGridSquare(x, y, l);
            IsoObject n = s == null ? null : s.getDoorOrWindow(true), v = s == null ? null : s.getDoorOrWindow(false);
            int i = index(x, y, l), had = world[i + LiquidGpu.CELLS];
            if (n == null && v == null ? (had & 4096) != 0 : (had & 0x1FFF) != fitting(rails(s) ? s : null, n, v)) {
               again.add(k);
            } else if (light[i] != 0 && (n != null || v != null)) {
               int w = light[i] & ~(31 << 24) | (cutFence(s, world[i], had, light[i] >> 29) ? 0 : shown(n, v, playerIndex)) << 24;
               if (w != light[i]) {
                  light[i] = w;
                  lightDirty = true;
               }
            }
         }
      }
      for (long k : again) {
         square((int)(k & 0xFFFFF), (int)(k >> 20 & 0xFFFFF), (int)(k >> 40) - 64);
      }
      again.clear();
   }

   private static final java.util.ArrayList<Long> again = new java.util.ArrayList<>();

   /** How much of a door or a window is drawn (it fades near the player), 0 .. 31. */
   private static int shown(IsoObject n, IsoObject v, int playerIndex) {
      float a = Math.min(n == null ? 1F : n.getAlpha(playerIndex), v == null ? 1F : v.getAlpha(playerIndex));
      return Math.max(0, Math.min(31, Math.round(a * 31F)));
   }

   /** A tall fence the cutaway took away before the player (what one sees through stays: IsoGridSquare.calculateWallAlphaAndCircleStencilEdge). */
   private static boolean cutFence(IsoGridSquare s, int w, int fit, int cut) {
      return (cut & 1) != 0 && (w & 8) != 0 && ((w & 2) == 0 || fit >>> 28 != 0) && !s.has(IsoFlagType.transparentN) || (cut & 2) != 0 && (w & 16) != 0 && ((w & 4) == 0 || fit >>> 28 != 0) && !s.has(IsoFlagType.transparentW);
   }

   private static final java.util.HashMap<Long, Integer> SKINS = new java.util.HashMap<>();
   private static final java.util.ArrayList<LiquidGpu.Skin> newSkins = new java.util.ArrayList<>();
   private static final IsoObject[] standing = new IsoObject[16];

   /**
    * What stands on a square, as a layer of the skins (LiquidGpu.Skin): every tile there that is no floor, wall, door,
    * window or tree and has a depth map of its own. 0: nothing (or no layer left).
    */
   private static int skin(IsoGridSquare s) {
      java.util.List<IsoObject> os = s.getObjects();
      int n = 0;
      IsoObject grows = null;
      for (int i = 0; i < os.size() && n < standing.length; i++) {
         IsoObject o = os.get(i);
         zombie.iso.sprite.IsoSprite sp = o == null ? null : o.getSprite();
         if (sp != null && plant(o, sp)) {
            if (RealTrees.hasBush(o) || GrassReal.HIDE_TUFTS && GrassReal.hideObject(o)) {
               continue; // (a model: LiquidPlants; a tuft the blades stand for: nothing of its picture is there to hold any)
            }
            if (grows == null || sp.isBush && !grows.getSprite().isBush) {
               grows = o; // one a square: a bush before the grass under it
            }
            continue;
         }
         plated |= sp != null && plate(o, sp);
         if (sp == null || sp.depthTexture == null || sp.depthTexture.isEmpty() || sp.getProperties() == null || o instanceof zombie.iso.objects.IsoDoor || o instanceof zombie.iso.objects.IsoWindow
            || o instanceof zombie.iso.objects.IsoCurtain || o instanceof zombie.iso.objects.IsoTree || o instanceof zombie.iso.objects.IsoWorldInventoryObject || o instanceof zombie.iso.IsoMovingObject) {
            continue;
         }
         zombie.core.properties.PropertyContainer p = sp.getProperties();
         if (sp.cutN || sp.cutW || fence(rail(o)) || p.has(IsoFlagType.solidfloor) || p.has(IsoFlagType.WallN) || p.has(IsoFlagType.WallW) || p.has(IsoFlagType.WallNW) || p.has(IsoFlagType.WallSE) || p.has(IsoFlagType.DoorWallN)
            || p.has(IsoFlagType.DoorWallW) || p.has(IsoFlagType.WindowN) || p.has(IsoFlagType.WindowW) || p.has(IsoFlagType.water)
            // flat on a wall or on the floor (a switch's map is the whole wall's), and what grows: the wall or the floor under it catches the blood
            || p.has(IsoFlagType.attachedN) || p.has(IsoFlagType.attachedW) || p.has(IsoFlagType.attachedNW) || p.has(IsoFlagType.attachedFloor) || p.has(IsoFlagType.FloorOverlay)
            || p.has(IsoFlagType.vegitation) || p.has(IsoFlagType.canBeCut) || p.has(IsoFlagType.canBeRemoved) || flat(sp.getName())) {
            continue;
         }
         standing[n++] = o;
      }
      return n != 0 ? layer(n, true) : grows != null ? plantLayer(s, grows) : 0;
   }

   private static int plant; // the square's plant, as the shaders read it (LiquidGlsl.fitAt, bits 13 ..); 0: what stands there is no plant

   /** A bush, a fern, a tuft of grass, a crop: what grows and stands up. Not a tree, a vine on a wall, litter or a floor's own grass. */
   private static boolean plant(IsoObject o, zombie.iso.sprite.IsoSprite sp) {
      if (sp.getProperties() == null || o instanceof zombie.iso.objects.IsoTree || o instanceof zombie.iso.IsoMovingObject || o instanceof zombie.iso.objects.IsoWorldInventoryObject) {
         return false;
      }
      zombie.core.properties.PropertyContainer p = sp.getProperties();
      if (sp.solidfloor || p.has(IsoFlagType.solidfloor) || p.has(IsoFlagType.FloorOverlay) || p.has(IsoFlagType.attachedFloor) || p.has(IsoFlagType.attachedN) || p.has(IsoFlagType.attachedW)
         || p.has(IsoFlagType.attachedNW) || p.has(IsoFlagType.WallOverlay) || p.has(IsoFlagType.WallN) || p.has(IsoFlagType.WallW) || p.has(IsoFlagType.WallNW)) {
         return false;
      }
      String name = sp.getName();
      if (sp.isBush) {
         return true;
      }
      if (name == null) {
         return false;
      }
      return name.startsWith("e_newgrass") || name.startsWith("d_plants") || name.startsWith("f_bushes") || name.startsWith("vegetation_foliage") || name.startsWith("vegetation_groundcover")
         || name.startsWith("vegetation_farm") || p.has(IsoFlagType.vegitation) && !flat(name);
   }

   private static final int PLANT_SKINS = 384; // layers the plants may take: the furniture keeps the rest

   /**
    * A plant's skin: its sprite and what the season hangs on it (erosion draws a bush as its branches plus its leaves), each
    * by its own depth map, or by the one the game takes when there is none (the whole tile's), cut out by the picture.
    */
   private static int plantLayer(IsoGridSquare s, IsoObject o) {
      zombie.iso.sprite.IsoSprite base = o.getSprite();
      zombie.core.textures.Texture pic = base.getTextureForCurrentFrame(o.getDir(), o);
      int n = o.attachedAnimSprite == null ? 0 : Math.min(7, o.attachedAnimSprite.size());
      long key = 7919L;
      for (int i = -1; i < n; i++) {
         zombie.iso.sprite.IsoSprite sp = i < 0 ? base : o.attachedAnimSprite.get(i).parentSprite;
         key = key * 1000003L + (sp == null ? 0 : System.identityHashCode(sp));
      }
      key = key * 1000003L + Math.round(o.getRenderYOffset() * 4F);
      Integer had = SKINS.get(key);
      if (had == null) {
         LiquidGpu.Skin k = new LiquidGpu.Skin();
         StringBuilder b = LiquidRig.active() ? new StringBuilder("harness: liquid: plant skin ") : null;
         for (int i = -1; i < n; i++) {
            zombie.iso.sprite.IsoSprite sp = i < 0 ? base : o.attachedAnimSprite.get(i).parentSprite;
            zombie.core.textures.Texture art = sp == null ? null : sp.getTextureForCurrentFrame(o.getDir(), o);
            if (art == null || art.getWidthOrig() != 64 * Core.tileScale) {
               continue;
            }
            boolean own = sp.depthTexture != null && !sp.depthTexture.isEmpty();
            zombie.tileDepth.TileDepthTexture d = own ? sp.depthTexture : zombie.tileDepth.TileDepthTextureManager.getInstance().getDefaultDepthTexture();
            if (d == null || d.isEmpty()) {
               continue;
            }
            k.maps.add(d.getTexture());
            k.arts.add(art);
            k.lift.add(o.getRenderYOffset() * Core.tileScale);
            if (b != null) {
               b.append(sp.getName()).append(own ? " " : " (no map) ");
            }
         }
         if (k.maps.isEmpty()) {
            SKINS.put(key, had = 0); // (nothing to cut out: the ground takes the blood)
         } else {
            int slot = slot(PLANT_SKINS);
            if (slot == 0) {
               return 0;
            }
            k.layer = slot;
            newSkins.add(k);
            if (b != null) {
               Log.info(b.append("-> ").append(k.layer).toString());
            }
            SKINS.put(key, had = k.layer);
         }
      }
      if (had != 0) {
         USED[had] = time;
         boolean moves = base.moveWithWind || base.isBush;
         int ts = Core.tileScale;
         plant = (moves ? Math.max(1, Math.round(Sway.ampOf(base.isBush, Sway.stiffOf(base), ts) * 31F)) : 0) << 13 | ((int)Sway.phaseOf(s.x, s.y, o.getObjectIndex()) & 15) << 18
            | (base.isBush ? 1 << 22 : 0) | Math.max(1, Math.min(31, Math.round(Sway.heightOf(pic, ts) * 2F / ts / 8F))) << 23;
      }
      return had;
   }

   private static int layers; // skins made so far
   private static final double[] USED = new double[LiquidGpu.SKINS]; // when a square last had it
   private static double fullUntil;

   /** A layer for a new skin: a free one, else the one no square has had for longest (the window comes round once a second). 0: none. */
   private static int slot(int max) {
      if (layers < Math.min(max, LiquidGpu.SKINS - 1)) {
         return ++layers;
      }
      if (time < fullUntil) {
         return 0;
      }
      java.util.Map.Entry<Long, Integer> old = null;
      for (java.util.Map.Entry<Long, Integer> e : SKINS.entrySet()) {
         if (e.getValue() > 0 && time - USED[e.getValue()] > 4.0 && (old == null || USED[e.getValue()] < USED[old.getValue()])) {
            old = e;
         }
      }
      if (old == null) {
         fullUntil = time + 0.5;
         return 0;
      }
      SKINS.remove(old.getKey());
      LiquidGpu.READY.set(old.getValue(), 0);
      return old.getValue();
   }

   private static boolean flat(String name) {
      return name != null && (name.startsWith("e_newgrass") || name.startsWith("d_") || name.startsWith("f_") || name.startsWith("blends_") || name.startsWith("brokenglass") || name.startsWith("walls_") || name.startsWith("floors_"));
   }

   /** A small thing on a wall whose depth map is the whole wall's: the game lays its own blood on the wall by that map, a little before the wall. */
   private static boolean plate(IsoObject o, zombie.iso.sprite.IsoSprite sp) {
      if (sp.depthTexture == null || sp.depthTexture.isEmpty() || sp.cutN || sp.cutW || sp.solidfloor || o instanceof zombie.iso.objects.IsoDoor || o instanceof zombie.iso.objects.IsoWindow) {
         return false;
      }
      zombie.core.textures.Texture map = sp.depthTexture.getTexture(), t = art(o);
      return map != null && t != null && t.getWidth() * t.getHeight() * 2 < map.getWidth() * map.getHeight();
   }

   /** The picture that cuts out a tile's depth map; null: not a tile's size, the map alone. */
   private static zombie.core.textures.Texture art(IsoObject o) {
      zombie.core.textures.Texture t = o.getSprite().getTextureForCurrentFrame(o.getDir(), o);
      return t == null || t.getWidthOrig() != 64 * Core.tileScale ? null : t;
   }

   /** An object's depth map; a fence without one of its own: a wall's. */
   private static zombie.core.textures.Texture depth(IsoObject o) {
      zombie.tileDepth.TileDepthTexture d = o.getSprite().depthTexture;
      if (d != null && !d.isEmpty()) {
         return d.getTexture();
      }
      int f = rail(o);
      return !fence(f) ? null : zombie.tileDepth.TileDepthMapManager.instance.getTextureForPreset((f & 31) == 0 ? zombie.tileDepth.TileDepthMapManager.TileDepthPreset.WWall
         : f >> 5 == 0 ? zombie.tileDepth.TileDepthMapManager.TileDepthPreset.NWall : zombie.tileDepth.TileDepthMapManager.TileDepthPreset.NWWall);
   }

   /** The skin of the first n of standing. cut: by their pictures (not doors and windows: a pane is see-through and still takes blood; fences and gates always). */
   private static int layer(int n, boolean cut) {
      if (n == 0) {
         return 0;
      }
      long key = n;
      for (int i = 0; i < n; i++) {
         key = key * 1000003L + System.identityHashCode(depth(standing[i])) * 31L + Math.round(standing[i].getRenderYOffset() * 4F);
         key = key * 31L + System.identityHashCode(cut || fence(rail(standing[i])) ? art(standing[i]) : null);
      }
      Integer had = SKINS.get(key);
      if (had == null) {
         int slot = slot(LiquidGpu.SKINS);
         if (slot == 0) {
            java.util.Arrays.fill(standing, 0, n, null);
            return 0;
         }
         LiquidGpu.Skin k = new LiquidGpu.Skin();
         k.layer = slot;
         for (int i = 0; i < n; i++) {
            k.maps.add(depth(standing[i]));
            k.lift.add(standing[i].getRenderYOffset() * Core.tileScale);
            k.arts.add(cut || fence(rail(standing[i])) ? art(standing[i]) : null); // (a map can be wider than its picture: a hydrant's foot had a rim of blood on nothing)
         }
         k.cut = 0.05F;
         newSkins.add(k);
         if (LiquidRig.active()) {
            StringBuilder b = new StringBuilder("harness: liquid: skin ").append(k.layer).append(':');
            for (int i = 0; i < n; i++) {
               b.append(' ').append(standing[i].getSprite().getName());
            }
            Log.info(b.toString());
         }
         SKINS.put(key, had = k.layer);
      }
      USED[had] = time;
      java.util.Arrays.fill(standing, 0, n, null);
      return had;
   }

   private static int c8(float v) {
      return Math.max(0, Math.min(255, (int)(v * 255F + 0.5F)));
   }

   private static void lights(int x0, int x1, int y, int playerIndex) {
      if (cell == null) {
         return;
      }
      for (int l = winZ - 1; l <= winZ + 2; l++) {
         for (int x = x0; x <= x1; x++) {
            IsoGridSquare s = cell.getGridSquare(x, y, l);
            int w = 0;
            if (s != null && !(s.z > IsoCamera.frameState.camCharacterZ && (s.z > (int)IsoCamera.frameState.camCharacterZ + 1 || FBORenderCutaways.getInstance().pzoptSquareHidden(playerIndex, s)))) {
               IsoGridSquare.ILighting lt = s.lighting[playerIndex];
               ColorInfo c = lt == null || !s.isSeen(playerIndex) ? null : lt.lightInfo();
               if (c != null) {
                  int cut = s.getPlayerCutawayFlag(playerIndex, System.currentTimeMillis());
                  w = c8(c.r) | c8(c.g) << 8 | c8(c.b) << 16 | (128 | (cut & 3) << 5) << 24;
                  int k = index(x, y, l), fit = world[k + LiquidGpu.CELLS];
                  if (fit != 0 && !cutFence(s, world[k], fit, cut)) {
                     w |= shown(s.getDoorOrWindow(true), s.getDoorOrWindow(false), playerIndex) << 24;
                  }
               }
            }
            int i = index(x, y, l);
            if (light[i] != w) {
               light[i] = w;
               lightDirty = true;
            }
         }
      }
   }

   // ------------------------------------------------------------------------------------------------------- the frame

   private static final Frame[] FRAMES = new Frame[8];
   private static int frameIndex;
   private static Frame cur, first; // of the view being drawn; of the first player's

   static final class Frame {
      final LiquidGpu.Params q;
      final int[] world, light;
      final Ssr.View view = new Ssr.View();
      float jx, jy, jd, bx0, by0, bx1, by1, bz1;
      boolean reset, tops, holes, fits;
      String tag = "";
      LiquidGlassGpu.Frame glass;
      final Step glassSim = new Step(this, 7), glassDraw = new Step(this, 8), eavesDraw = new Step(this, 9);
      RoofDrips.Frame eaves;

      Frame() {
         this.q = new LiquidGpu.Params();
         this.world = new int[LiquidGpu.WORLD];
         this.light = new int[LiquidGpu.CELLS];
      }

      /** This frame's liquid in another player's half of the screen. */
      Frame(Frame a) {
         this.q = a.q.viewed();
         this.world = a.world;
         this.light = a.light;
         this.bx0 = a.bx0;
         this.bx1 = a.bx1;
         this.by0 = a.by0;
         this.by1 = a.by1;
         this.bz1 = a.bz1;
         this.tops = a.tops;
         this.fits = a.fits;
         this.holes = a.holes;
         this.tag = a.tag;
      }

      final Step sim = new Step(this, 0), film = new Step(this, 1), parts = new Step(this, 2), rainStep = new Step(this, 3), groundStep = new Step(this, 4), fitStep = new Step(this, 5), waterStep = new Step(this, 6);
   }

   static final class Step extends TextureDraw.GenericDrawer {
      final Frame f;
      final int what;

      Step(Frame f, int what) {
         this.f = f;
         this.what = what;
      }

      @Override
      public void render() {
         Render.run(this.f, this.what);
      }
   }

   /** liquidRain: 0 off (the game's own rain), 1 falling drops, 2 with crowns where they land, 3 with runoff from the roofs. */
   static boolean rainOn() {
      return Config.LIQUID_RAIN > 0 && Overrides.enabled() && !LiquidGpu.failed && !HdrMac.MAC && !zombie.network.GameServer.server && zombie.characters.IsoPlayer.numPlayers < 2;
   }

   private static float rainNow() {
      ClimateManager cm = ClimateManager.getInstance();
      return cm == null || cm.getPrecipitationIsSnow() ? 0F : cm.getPrecipitationIntensity();
   }

   /** The game's own rain streaks (true) and splash sprites are left out while the liquid's fall. */
   public static boolean replacesRain() {
      return Config.LIQUID_RAIN > 0 && rainOn() && rainShown;
   }

   private static volatile boolean rainShown, groundShown;

   /** liquidGround: the shallow water in place of the game's puddles. */
   static boolean groundOn() {
      return Config.LIQUID_GROUND && Overrides.enabled() && !LiquidGpu.failed && !HdrMac.MAC && !zombie.network.GameServer.server && zombie.characters.IsoPlayer.numPlayers < 2;
   }

   /** The four nearest torches and headlights that reach the liquid. */
   private static void torches(LiquidGpu.Params q) {
      q.torches = 0;
      java.util.ArrayList<zombie.characters.IsoGameCharacter.TorchInfo> all = zombie.iso.LightingJNI.pzoptTorches();
      for (int i = 0; all != null && i < all.size() && q.torches < 4; i++) {
         zombie.characters.IsoGameCharacter.TorchInfo t = all.get(i);
         float x = TorchSource.x(t) - anchorX, y = TorchSource.y(t) - anchorY, len = (float)Math.sqrt(t.angleX * t.angleX + t.angleY * t.angleY);
         if (t.id == 0 || t.strength < 0.3F || len < 1e-4F || Math.abs(x) > 32F + t.dist || Math.abs(y) > 32F + t.dist) {
            continue;
         }
         boolean car = t.id >= 4096 || t.focusing > 0;
         int k = q.torches++ * 4;
         q.torchP[k] = x;
         q.torchP[k + 1] = y;
         q.torchP[k + 2] = (float)Math.floor(t.z + 0.01F) - Math.round(q.orgZ);
         q.torchP[k + 3] = Math.max(1F, t.dist);
         q.torchD[k] = t.angleX / len;
         q.torchD[k + 1] = t.angleY / len;
         q.torchD[k + 2] = t.cone ? t.dot : -2F;
         q.torchD[k + 3] = t.strength;
         q.torchC[k] = t.r;
         q.torchC[k + 1] = t.g;
         q.torchC[k + 2] = t.b;
         q.torchC[k + 3] = car ? 1F : 0F;
      }
   }

   public static boolean replacesPuddles() {
      return Config.LIQUID_GROUND && groundShown;
   }

   /** Where the simulated water lies (the least x and y of WIN squares), for the game's puddles that go on beyond it (PuddleCache.beyond). */
   static int waterX() {
      return winX;
   }

   static int waterY() {
      return winY;
   }

   /** The wind for all of it (pzopt.Air: the hair hangs in the same one). */
   private static void wind(LiquidGpu.Params q) {
      q.windX = Air.windX;
      q.windY = Air.windY;
      q.airTime = Air.time;
      System.arraycopy(Air.gust, 0, q.gust, 0, 4);
      q.windGone = (float)Air.windGone;
   }

   /**
    * Where drops may land and be seen: the picture's own rectangle in u = x - y, v = x + y (a square of the world is a diamond on the screen and left
    * its corners dry), wider by what falls slanting, lower by what is still in the air over the lower edge. Whole steps of 4: a change moves every drop.
    */
   private static void rainField(LiquidGpu.Params q, int playerIndex, float zoom) {
      q.rainField[2] = 0F;
      if (q.rainDrops <= 0) {
         return;
      }
      float ku = 32F * Core.tileScale, kv = 16F * Core.tileScale, f = 0.8F * Math.min(1F, 9F / Math.max(1F, (float)Math.hypot(q.windX, q.windY))) * 1.65F * (q.rainTop / 8.5F);
      float wu = (q.windX - q.windY) * f, wv = (q.windX + q.windY) * f, au = anchorX - anchorY, av = anchorX + anchorY;
      float u0 = IsoCamera.frameState.offX / ku - au, v0 = IsoCamera.frameState.offY / kv - av + 6F * winZ;
      float u1 = u0 + IsoCamera.getScreenWidth(playerIndex) * zoom / ku, v1 = v0 + IsoCamera.getScreenHeight(playerIndex) * zoom / kv + 6F * 3.4F;
      u0 += Math.min(0F, wu) - 1F;
      v0 += Math.min(0F, wv) - 1F;
      u1 += Math.max(0F, wu) + 1F;
      v1 += Math.max(0F, wv) + 1F;
      q.rainField[0] = u0;
      q.rainField[1] = v0;
      q.rainField[2] = (float)Math.ceil((u1 - u0) / 4F) * 4F;
      q.rainField[3] = (float)Math.ceil((v1 - v0) / 4F) * 4F;
      q.rainDrops = (int)(q.rainDrops * Math.max(1F, q.rainField[2] * q.rainField[3] * 0.5F / (4F * q.rainHalf * q.rainHalf))); // (as dense as before)
      if (Config.INSTRUMENT && framesLive % 600 == 0) {
         Log.info(String.format(Locale.ROOT, "liquid: rain field %.1f %.1f %.0f x %.0f, old half %.1f, wind %.1f %.1f, player %.1f %.1f, drops %d, far light %.2f", u0, v0, q.rainField[2], q.rainField[3], q.rainHalf, q.windX, q.windY, q.rainX, q.rainY, q.rainDrops, q.far[0]));
      }
      // the light out there: the mean of the open squares along the map's rim
      int n = 0, r = 0, g = 0, b = 0;
      for (int i = 2; i < WIN - 2; i++) {
         for (int side = 0; side < 4; side++) {
            int k = index(winX + (side == 0 ? 2 : side == 1 ? WIN - 3 : i), winY + (side == 2 ? 2 : side == 3 ? WIN - 3 : i), winZ), c = light[k];
            if (c < 0 && (world[k] & 64) != 0) {
               n++;
               r += c & 255;
               g += c >> 8 & 255;
               b += c >> 16 & 255;
            }
         }
      }
      if (n > 0) {
         FAR[0] = r / 255F / n;
         FAR[1] = g / 255F / n;
         FAR[2] = b / 255F / n;
         FAR[3] = 1F;
      }
      System.arraycopy(FAR, 0, q.far, 0, 4);
   }

   private static final float[] FAR = new float[4];

   private static long[] poolBits = new long[0];
   private static int[] poolLevel = new int[0];
   private static zombie.iso.IsoChunk[] poolOf = new zombie.iso.IsoChunk[0];
   private static int poolsLeft;

   /** Game thread, once a frame before pools(): a new water level reaches the chunks a few at a time. */
   static void poolsBudget() {
      poolsLeft = 6;
   }

   /** The squares of a chunk's ground floor that hold simulated water (a bit each), for the reflections' square map. */
   static long pools(zombie.iso.IsoChunk ch, int slot) {
      if (slot >= poolBits.length) {
         int n = Math.max(slot + 1, 1024);
         poolBits = java.util.Arrays.copyOf(poolBits, n);
         poolLevel = java.util.Arrays.copyOf(poolLevel, n);
         poolOf = java.util.Arrays.copyOf(poolOf, n);
      }
      float level = groundLevel(null);
      boolean streams = LiquidRivers.on() && level > 1F, run = streams && streamRain > 0.05F; // streets are smoother and have water in their gutters while it rains
      int key = Math.round(level) + 1 + (ch.wx * 31 + ch.wy) * 64 ^ (streams ? 1 << 30 : 0) ^ (run ? 1 << 29 : 0);
      boolean same = poolOf[slot] == ch;
      if (same && poolLevel[slot] == key || poolsLeft <= 0) {
         return same ? poolBits[slot] : 0L;
      }
      poolsLeft--;
      long bits = 0L;
      for (int i = 0; i < 64; i++) {
         zombie.iso.IsoGridSquare sq = ch.getGridSquare(i & 7, i >> 3, 0);
         if (sq == null || !sq.isOutside()) {
            continue;
         }
         float x = ch.wx * 8 + (i & 7), y = ch.wy * 8 + (i >> 3);
         int g = streams ? LiquidRivers.word((int)x, (int)y) : 0;
         if (run && LiquidStreets.gutter(g)) {
            bits |= 1L << i;
            continue;
         }
         for (int k = 0; k < 5; k++) {
            float px = x + (k == 4 ? 0.5F : 0.12F + 0.76F * (k & 1)), py = y + (k == 4 ? 0.5F : 0.12F + 0.76F * (k >> 1));
            if (LiquidGroundGlsl.depth(level, px, py, g == 0 ? 1F : LiquidStreets.rough(LiquidRivers::word, px, py)) > 0.5F) {
               bits |= 1L << i;
               break;
            }
         }
      }
      poolOf[slot] = ch;
      poolLevel[slot] = key;
      poolBits[slot] = bits;
      return bits;
   }

   /** The game's own measure of how wet it is, as a level on the ground's height scale (0..56 mm). */
   static float groundLevel(ClimateManager cm) {
      zombie.iso.IsoPuddles p = zombie.iso.IsoPuddles.getInstance();
      return p == null || winZ > 0 && !anchored ? 0F : 40F * Math.min(1F, p.getPuddlesSizeFinalValue());
   }

   /** What wades: each moving character and car presses the water away under it and throws some of it up. */
   private static void pushes(LiquidGpu.Params q, float dt) {
      q.nPushes = 0;
      int i = 0;
      for (zombie.iso.IsoMovingObject o : cell.getObjectList()) {
         i++;
         if (!(o instanceof zombie.vehicles.BaseVehicle)) {
            wade(q, o, i, false, dt);
         }
      }
      for (zombie.vehicles.BaseVehicle v : cell.getVehicles()) {
         wade(q, v, ++i, true, dt);
      }
      if (plungeNext != null && q.water != null) {
         plunge(q, plungeNext[0], plungeNext[1]);
         plungeNext = null;
      }
      for (int k = 0; k < sunk.length && q.nPushes < 64; k += 3) {
         if (time < sunk[k + 2] && time > sunk[k + 2] - 1.0) {
            int e = q.nPushes++ * 4;
            q.pushes[e] = (float)(sunk[k] - anchorX);
            q.pushes[e + 1] = (float)(sunk[k + 1] - anchorY);
            q.pushes[e + 2] = 0.55F;
            q.pushes[e + 3] = 60F;
         }
      }
      for (int k = 0; k < inks.length && q.nPushes < 64; k += 4) { // what bled into it
         if (inks[k + 2] > 0F) {
            inks[k + 2] -= dt;
            int e = q.nPushes++ * 4;
            q.pushes[e] = inks[k] - anchorX;
            q.pushes[e + 1] = inks[k + 1] - anchorY;
            q.pushes[e + 2] = -0.45F;
            q.pushes[e + 3] = inks[k + 3];
         }
      }
   }

   private static float streamRain; // the rain that feeds the streams of the streets
   private static final float[] inks = new float[64];
   private static int ink;

   static void ink(float x, float y, float seconds, float mmPerSecond) {
      inks[ink] = x;
      inks[ink + 1] = y;
      inks[ink + 2] = seconds;
      inks[ink + 3] = mmPerSecond;
      ink = ink + 4 & 63;
   }

   private static void wade(LiquidGpu.Params q, zombie.iso.IsoMovingObject o, int i, boolean car, float dt) {
      float dx = o.getX() - o.getLastX(), dy = o.getY() - o.getLastY(), v = dx * dx + dy * dy;
      if (q.water != null && q.nPushes < 64 && LiquidWaters.fell(q, o)) {
         plunge(q, o.getX(), o.getY());
         return;
      }
      if (q.nPushes >= 64 || v < 1e-7F || v > 4F || o.getZ() > q.winZ + 0.3F || o.getZ() < q.winZ || Math.abs(o.getX() - winX - WIN / 2) > WIN / 2 || Math.abs(o.getY() - winY - WIN / 2) > WIN / 2) {
         return;
      }
      float deep = q.water == null ? 0F : LiquidWaters.deep(o.getX(), o.getY());
      if (deep <= 0F && !q.ground) {
         return;
      }
      int k = q.nPushes++ * 4;
      float l = (float)Math.sqrt(v), speed = Math.min(30F, l / Math.max(dt, 1e-3F)), ux = dx / l, uy = dy / l;
      double beat = time * (1.5 + speed) * 0.9 + i * 0.37;
      float side = car ? 0F : 0.12F * ((int)beat % 2 == 0 ? 1F : -1F), x = o.getX() - uy * side, y = o.getY() + ux * side; // the feet alternate; a car's whole floor
      q.pushes[k] = x - anchorX;
      q.pushes[k + 1] = y - anchorY;
      q.pushes[k + 2] = car ? 1.1F : deep > 0F ? 0.28F : 0.2F;
      q.pushes[k + 3] = car ? 55F : deep > 0F ? Math.min(32F, 8F + deep * 0.5F) : 16F;
      if (car ? speed < 2F : (int)beat == (int)(beat - dt * (1.5 + speed) * 0.9)) {
         return;
      }
      float depth = deep > 0F ? deep : LiquidGroundGlsl.depth(q.groundLevel, x, y), z = q.winZ * LEVEL;
      if (deep <= 0F && LiquidRivers.on()) {
         int g = LiquidRivers.word((int)Math.floor(x), (int)Math.floor(y));
         depth = Math.max(depth * (g == 0 ? 1F : LiquidStreets.rough(LiquidRivers::word, x, y)), LiquidStreets.gutter(g) ? 9F * Math.min(1F, streamRain) : 0F);
      }
      if (depth < 1.5F) {
         return;
      }
      liveFor = Math.max(liveFor, 2F);
      float some = Math.min(1F, depth / 10F);
      if (car) { // both sides, sheets thrown out and back
         for (int s = -1; s <= 1; s += 2) {
            float out = 1.2F + 0.16F * speed;
            source.jet(LiquidSource.WATER, false, spacing(), x - anchorX - uy * s * 0.8F, y - anchorY + ux * s * 0.8F, z + 0.08F, -uy * s * out + ux * speed * 0.25F, ux * s * out + uy * speed * 0.25F, 1.2F + 0.10F * speed, 0.25F, Math.max(dt, 0.008F), 0F, 1F,
               0.55F, 0.009F, 5000F * some * Math.min(1F, speed / 12F));
         }
      } else {
         source.jet(LiquidSource.WATER, false, spacing(), x - anchorX, y - anchorY, z + 0.03F, ux * speed * 0.35F, uy * speed * 0.35F, 0.9F + 0.25F * speed, 0.07F, 0.03F, 0F, 1F, 0.75F, 0.0065F, 1100F * some * Math.min(2F, 0.4F + 0.4F * speed));
      }
   }

   private static final double[] sunk = new double[24]; // x, y, until when
   private static int sinks;
   static float[] plungeNext; // (the harness: where somebody falls in)

   /** A body comes down into deep water: it goes under, the water closes over it, a crown goes up. */
   private static void plunge(LiquidGpu.Params q, float x, float y) {
      for (int k = 0; k < sunk.length; k += 3) { // the same body, still sinking
         if (Math.abs(time - sunk[k + 2]) < 0.8 && Math.hypot(x - sunk[k], y - sunk[k + 1]) < 0.7) {
            return;
         }
      }
      sunk[sinks] = x;
      sunk[sinks + 1] = y;
      sunk[sinks + 2] = time + 0.35; // (some steps of the field, however many frames that is)
      sinks = (sinks + 3) % sunk.length;
      liveFor = Math.max(liveFor, 2F);
      source.jet(LiquidSource.WATER, false, spacing(), x - anchorX, y - anchorY, q.winZ * LEVEL + 0.05F, 0F, 0F, 2.6F, 0.28F, 0.06F, 0F, 1F, 0.8F, 0.009F, 6000F);
   }

   private static float eavesOwed;
   private static final java.util.ArrayList<int[]> eaves = new java.util.ArrayList<>();
   private static int eavesFrame = -1000;

   /** Water off the roofs: from the south and east edges, where it falls in front of the wall. */
   private static void runoff(float rain, float dt) {
      if (frameIndex - eavesFrame > 90) {
         eavesFrame = frameIndex;
         eaves.clear();
         for (int l = winZ; l <= winZ + 1; l++) {
            for (int y = winY + 1; y < winY + WIN - 1; y++) {
               for (int x = winX + 1; x < winX + WIN - 1; x++) {
                  if (!room(x, y, l) || room(x, y, l + 1)) {
                     continue; // not the top room under a roof
                  }
                  if (Config.ROOF_DRIPS && RoofDrips.sloped(cell.getGridSquare(x, y, l + 1))) {
                     continue; // roofDrips has its water
                  }
                  if (!room(x, y + 1, l)) {
                     eaves.add(new int[] {x, y, l, 0});
                  }
                  if (!room(x + 1, y, l)) {
                     eaves.add(new int[] {x, y, l, 1});
                  }
               }
            }
         }
      }
      if (eaves.isEmpty()) {
         return;
      }
      boolean fluid = Config.LIQUID_SOLVER != LiquidGpu.DROPS;
      eavesOwed = Math.min(40F, eavesOwed + dt * rain * eaves.size() * 1.6F);
      java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
      for (; eavesOwed >= 1F; eavesOwed -= 1F) {
         int[] e = eaves.get(r.nextInt(eaves.size()));
         if ((world[index(e[0], e[1], winZ)] & OPENED) != 0) {
            continue; // the player is inside: this roof is not drawn, its water would fall in front of the rooms
         }
         // the water finds the same few places on an edge again and again
         int h = (e[0] * 73856093 ^ e[1] * 19349663 ^ e[3] * 83492791) >>> 3;
         float at = ((h & 255) / 255F + (r.nextInt(3) == 0 ? r.nextFloat() : 0F)) % 1F, z = (e[2] + 1) * LEVEL - 0.05F;
         float x = e[3] == 0 ? e[0] + at : e[0] + 1.12F, y = e[3] == 0 ? e[1] + 1.12F : e[1] + at;
         source.jet(LiquidSource.WATER, fluid && (h >> 8 & 3) == 0, spacing(), x - anchorX, y - anchorY, z, e[3] == 0 ? 0F : 0.25F, e[3] == 0 ? 0.25F : 0F, -0.4F, fluid ? 0.014F : 0.02F, 0.08F + 0.12F * r.nextFloat(), 0F, 0.4F, 0.08F,
            0.009F, 45F);
         float bx = x - anchorX, by = y - anchorY;
         if (bx > boxX1 || bx < boxX0 || by > boxY1 || by < boxY0) {
            boxX0 = Math.min(boxX0, bx - 2F);
            boxX1 = Math.max(boxX1, bx + 2F);
            boxY0 = Math.min(boxY0, by - 2F);
            boxY1 = Math.max(boxY1, by + 2F);
         }
      }
      liveFor = Math.max(liveFor, 2F);
      filmFor = Math.max(filmFor, 5F);
   }

   private static boolean room(int x, int y, int l) {
      int w = world[index(x, y, l)];
      return (w & 129) == 129 && (w & 64) == 0;
   }

   /** The sun (towards it, its strength) and the sky's light now. */
   static void sky(float[] sun, float[] sky) {
      ClimateManager cm = ClimateManager.getInstance();
      float day = cm == null ? 1F : cm.getDayLightStrength(), cloud = cm == null ? 0F : cm.getCloudIntensity(), s = 0.05F + 0.9F * day;
      Sky.update(-1F);
      for (int i = 0; i < 3; i++) {
         sun[i] = (float)Sky.sun[i];
      }
      sun[3] = day * (1F - 0.85F * cloud);
      sky[0] = 0.62F * s;
      sky[1] = 0.70F * s;
      sky[2] = 0.80F * s;
      sky[3] = 1F;
   }

   /** FBORenderCell, the frame's start: the physics (compute work belongs ahead of the frame's draws). */
   public static void frameStart(int playerIndex) {
      cur = null;
      if (playerIndex != 0) {
         return; // (the frame's liquid was made with the first player's view)
      }
      if (Overrides.enabled()) {
         Air.frame();
      }
      first = null;
      if (holding && !on()) {
         release(true);
      }
      boolean raining = Config.LIQUID_RAIN > 0 && rainOn() && rainNow() > 0.01F;
      rainShown = raining;
      groundShown &= groundOn();
      boolean waters = LiquidWaters.wanted(), wet = groundOn() && groundLevel(null) > 1F || waters;
      IsoCell c = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (c != cell && (on() || raining || wet)) {
         reset(c);
      }
      LiquidBody.update(c, rainNow());
      LiquidCars.frame(c, rainNow());
      boolean drips = rainOn() && (LiquidGlass.frame(c, rainNow(), glassDt()) | LiquidCars.drips()), bleeds = LiquidBleeding.busy(c), eave = rainOn() && RoofDrips.frame(c, rainNow(), glassDt());
      float ran = keep == null || lastNs == 0L || zombie.GameTime.isGamePaused() ? 0F : Math.min(0.1F, (System.nanoTime() - lastNs) * 1e-9F) * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
      synchronized (source) {
         keepFrame(ran);
      }
      tracks();
      LiquidFront.frame(raining || drips || eave);
      if (!on() && !raining && !wet && !drips && !eave) {
         lastNs = keep == null ? lastNs : System.nanoTime();
         walls();
         return;
      }
      if (idle() && !raining && !wet && !drips && !eave && !bleeds && !LiquidCars.busy() && LiquidGpu.errands.isEmpty()) {
         lastNs = keep == null ? lastNs : System.nanoTime();
         walls();
         ended();
         return;
      }
      long t0 = System.nanoTime();
      synchronized (source) {
         float dt = lastNs == 0L ? 0F : Math.min(0.1F, (t0 - lastNs) * 1e-9F);
         lastNs = t0;
         dt = zombie.GameTime.isGamePaused() ? 0F : dt * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
         time += dt;
         liveFor -= dt;
         dripFor -= dt;
         filmFor -= dt;
         if (source.pours()) {
            liveFor = Math.max(liveFor, 5F);
         }
         Frame f = FRAMES[frameIndex & 7];
         if (f == null) {
            f = FRAMES[frameIndex & 7] = new Frame();
         }
         frameIndex++;
         if (raining || wet || drips || eave || filmFor <= 0F && liveFor <= 0F && dripFor <= 0F || Math.abs(IsoCamera.frameState.camCharacterX - anchorX) > 32F || Math.abs(IsoCamera.frameState.camCharacterY - anchorY) > 32F) { // (gone far, or come back, while it was still wet)
            anchor(IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterY, IsoCamera.frameState.camCharacterZ);
         }
         window(playerIndex, dt);
         if (keep == null && filmFor > 0F && on()) {
            look.frame(time);
         }
         walls();
         fittings(playerIndex);
         if (raining && Config.LIQUID_RAIN >= 3) {
            runoff(rainNow(), dt);
         }
         LiquidGpu.Params q = f.q;
         q.solver = Config.LIQUID_SOLVER;
         q.film = Config.LIQUID_FILM;
         q.surface = Config.LIQUID_SURFACE;
         q.spacing = spacing();
         q.reach = Config.LIQUID_DISTANCE_PCT / 100F;
         q.dt = Math.min(dt, 0.05F);
         q.whole = dt;
         q.time = time;
         q.frame = frameIndex;
         q.anchorX = anchorX;
         q.anchorY = anchorY;
         q.mapX = winX;
         q.mapY = winY;
         if (bleeds) {
            LiquidBleeding.frame(q, dt, groundShown);
         }
         q.plants = LiquidPlants.on();
         q.plantStep = LiquidPlants.frame(dt, time, IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterY, rainNow());
         q.live = liveFor > 0F || dripFor > 0F;
         q.wipe = q.live && !wasLive;
         wasLive = q.live;
         if (q.wipe) { // nothing was in the air: the ring starts at its front again, and only its used part is stepped and drawn
            source.slot = source.top = 0;
            foldIn = 0F;
         }
         fold(dt);
         source.emit(q);
         q.top = source.top <= 0 ? 0 : Math.max(source.top, q.plantStep ? FOLD : 0); // (the drops off the leaves lie in the first so many)
         q.filmLive = filmFor > 0F || keep != null && keep.present;
         q.skins.addAll(newSkins);
         newSkins.clear();
         q.world = q.light = null;
         if (worldDirty) {
            System.arraycopy(world, 0, f.world, 0, world.length);
            q.world = f.world;
            q.land = landDirty;
            worldDirty = landDirty = false;
         }
         if (lightDirty) {
            System.arraycopy(light, 0, f.light, 0, light.length);
            q.light = f.light;
            lightDirty = false;
         }
         q.gx = lastWoundX - anchorX;
         q.gy = lastWoundY - anchorY;
         q.gz = 0F;
         ClimateManager cm = ClimateManager.getInstance();
         float rain = cm == null ? 0F : cm.getPrecipitationIntensity();
         q.rain = (cm != null && cm.getPrecipitationIsSnow() ? 0F : rain) * 0.25F * Config.LIQUID_WASH_PCT / 100F;
         q.dryS = Config.LIQUID_DRY_S;
         q.setS = Config.LIQUID_DRY_S * 0.45F;
         q.devView = Config.DEV_LIQUID_VIEW;
         q.targetScale = Config.LIQUID_SURFACE_SCALE;
         sky(q.sun, q.sky);
         torches(q);
         q.shiftX = shiftX;
         q.shiftY = shiftY;
         shiftX = shiftY = 0;
         q.rainDrops = raining ? (int)(Config.LIQUID_RAIN_DROPS * Math.min(1F, 0.12F + rain)) : 0;
         q.drips = drips;
         q.crown = Config.LIQUID_RAIN >= 2 ? Config.LIQUID_RAIN_CROWN + 1 : 0;
         float zoom = Core.getInstance().getZoom(playerIndex);
         q.rainX = IsoCamera.frameState.camCharacterX - anchorX;
         q.rainY = IsoCamera.frameState.camCharacterY - anchorY;
         q.rainHalf = Math.max(10F, Math.min(64F, 0.62F * Math.max(IsoCamera.getScreenWidth(playerIndex) / 2F, IsoCamera.getScreenHeight(playerIndex)) * zoom / (32F * Core.tileScale)));
         q.rainZ = winZ;
         q.open = opened;
         q.rainTop = (winZ + 3.4F) * LEVEL;
         wind(q);
         q.rainHalf = Math.min(64F, q.rainHalf + 0.3F * (float)Math.hypot(q.windX, q.windY)); // (what lands beside the picture crosses it slanting)
         rainField(q, playerIndex, zoom);
         q.snowfall = cm != null && cm.getPrecipitationIsSnow() ? rain * 0.03F * Config.LIQUID_WASH_PCT / 100F : 0F; // (a stain is covered in about a minute of heavy snow)
         q.filmStep = filmFor > 0F || q.rain + q.snowfall > 0F;
         q.ground = groundOn() && groundLevel(cm) > 1F && cell.getSnowTarget() <= 0;
         groundShown = q.ground;
         q.water = null;
         if (q.ground || waters) {
            q.winX = winX;
            q.winY = winY;
            q.winZ = waters ? LiquidWaters.level(winZ, q.ground) : 0;
            q.water = waters ? LiquidWaters.fill(cell, winX, winY, q.winZ, filmFor > 0F) : null;
            q.groundLevel = q.ground ? groundLevel(cm) : -1000F; // (no rain has fallen: rivers and pools alone)
            q.rainNow = streamRain = rain;
            pushes(q, dt);
         }
         f.tag = tag;
         f.tops = tops;
         f.fits = !fits.isEmpty() || time < railsAt + 2.0;
         cars(q);
         f.holes = holes();
         f.reset = resetGpu;
         resetGpu = false;
         f.bx0 = boxX0;
         f.bx1 = boxX1;
         f.by0 = boxY0;
         f.by1 = boxY1;
         f.bz1 = 3.2F;
         release(false);
         if (filmFor <= 0F) {
            ended();
         }
         framesLive++;
         cur = first = f;
         SpriteRenderer.instance.drawGeneric(f.sim);
         f.glass = LiquidGlass.queue(rainNow(), dt, anchorX, anchorY);
         if (f.glass != null) {
            SpriteRenderer.instance.drawGeneric(f.glassSim);
         }
      }
      gameNs += System.nanoTime() - t0;
      gameFrames++;
   }

   /** liquidTracks: whoever moves tells pzopt.LiquidTracks while blood may be wet, and as long as what they print dries before the film stops. */
   private static void tracks() {
      boolean may = Config.LIQUID_TRACKS && on() && !idle() && winX != Integer.MIN_VALUE;
      if (may && LiquidTracks.used != 0 && rainNow() > 0.01F) { // (it wets dried blood again)
         filmFor = Math.max(filmFor, 60F);
      }
      may &= filmFor > 45F;
      LiquidTracks.frame(may, IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterY, winZ);
      if (may) {
         GroundMovers.wantEvents();
      }
   }

   private static void view(Frame f, int playerIndex) {
      f.view.capture(playerIndex);
      zombie.iso.PlayerCamera cam = IsoCamera.cameras[playerIndex];
      float zoom = Core.getInstance().getZoom(playerIndex), sx = cam.fixJigglyModelsX, sy = cam.fixJigglyModelsY, k = 64F * Core.tileScale;
      if (GrassTrails.groundPointSampled(zoom)) {
         sx = (float)Math.ceil(sx - 0.5F);
         sy = (float)Math.ceil(sy - 0.5F);
      }
      sx *= zoom;
      sy *= zoom;
      f.jx = (sx + 2F * sy) / k;
      f.jy = (sx - 2F * sy) / -k;
      f.jd = cam.fixJigglyModelsSquareX + cam.fixJigglyModelsSquareY;
      f.q.orgX = anchorX - f.view.ox;
      f.q.orgY = anchorY - f.view.oy;
      f.q.orgZ = 0F;
   }

   /** After the puddles, before what stands on the floor. */
   public static void queueFilm(int playerIndex) {
      if (playerIndex != 0) { // split screen: one liquid, drawn in every view
         cur = first == null ? null : new Frame(first);
      }
      if (cur == null) {
         return;
      }
      view(cur, playerIndex);
      if (cur.q.ground) {
         SpriteRenderer.instance.drawGeneric(cur.groundStep);
      }
      if (cur.q.water != null) {
         SpriteRenderer.instance.drawGeneric(cur.waterStep);
      }
      if (cur.q.filmLive) {
         SpriteRenderer.instance.drawGeneric(cur.film);
      }
   }

   private static float glassDt() {
      return lastNs == 0L || zombie.GameTime.isGamePaused() ? 0F : Math.min(0.1F, (System.nanoTime() - lastNs) * 1e-9F) * Math.min(4F, Math.max(0F, zombie.GameTime.getInstance().getTrueMultiplier()));
   }

   private static final int GLASS_AT = 100;

   /** LiquidGlass.end: the water on the frame's i-th pane is drawn here and now, before what is drawn after its window (LiquidFront). */
   static boolean glassAt(int i) {
      if (cur == null || cur.glass == null) {
         return false;
      }
      SpriteRenderer.instance.drawGeneric(new Step(cur, GLASS_AT + i));
      return true;
   }

   /** After the windows of every level: the rain on them (liquidGlass). */
   public static void queueGlass(int playerIndex, java.util.ArrayList<zombie.iso.IsoChunk> chunks) {
      if (playerIndex == 0 && cur != null && cur.glass != null) {
         LiquidGlass.roofs(playerIndex, chunks, anchorX, anchorY);
      }
      if (playerIndex == 0 && cur != null && cur.glass != null && cur.glass.n - cur.glass.placed + cur.glass.nRoof > 0) {
         SpriteRenderer.instance.drawGeneric(cur.glassDraw);
      }
      if (playerIndex == 0 && cur != null && (cur.eaves = RoofDrips.collect(playerIndex, chunks, anchorX, anchorY, winZ, cur.q.windX, cur.q.windY)) != null) {
         SpriteRenderer.instance.drawGeneric(cur.eavesDraw);
      }
   }

   /** After the characters and the walls. */
   public static void queueParticles(int playerIndex) {
      if (cur == null) {
         return;
      }
      if (cur.q.filmLive && (cur.fits || cur.tops)) {
         SpriteRenderer.instance.drawGeneric(cur.fitStep);
      }
      if (cur.q.live) {
         SpriteRenderer.instance.drawGeneric(cur.parts);
      }
      if (cur.q.rainDrops > 0 || cur.q.drips) {
         SpriteRenderer.instance.drawGeneric(cur.rainStep);
      }
   }

   public static String stats() {
      return String.format(Locale.ROOT, "liquid: %d wounds, %d bleeds, %d particles emitted, %d splats held, %d frames, game thread %.1f us a frame, %d solver steps%s", wounds, bleeds, source.emittedTotal,
         heldSplats, framesLive, gameFrames == 0 ? 0.0 : gameNs / 1e3 / gameFrames, LiquidGpu.steps, LiquidGpu.failed ? " (failed)" : "") + (LiquidTracks.marks == 0 ? "" : "\nliquid: tracks: " + LiquidTracks.stats()) + (Config.LIQUID_GLASS ? "\nliquid: " + LiquidGlass.stats() : "") + (Config.ROOF_DRIPS ? "\nliquid: " + RoofDrips.stats() : "") + (Config.LIQUID_CARS ? "\nliquid: " + LiquidCars.describe() : "") + (Config.LIQUID_BLEEDING ? "\nliquid: " + LiquidBleeding.describe() : "") + (Config.LIQUID_WATERS ? "\nliquid: " + LiquidWaters.describe() : "") + (keep == null ? "" : "\nliquid: kept: " + keep.describe());
   }

   // ------------------------------------------------------------------------------------------------- the render thread

   private static final class Render {
      private static final int[] VPI = new int[4];
      private static final float[] VP = new float[4];
      private static long vpKey = Long.MIN_VALUE;

      /** What is dirty on the GPU, for a save. */
      static void flush() {
         try {
            LiquidGpu.flush();
         } catch (Throwable t) {
            Log.warn("liquid: the film could not be read: " + t);
         }
         after();
      }

      private static void after() {
         GL15.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, 0);
         GLStateRenderThread.restore();
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         zombie.core.textures.Texture.lastTextureID = -1;
         SpriteRenderer.ringBuffer.restoreVbos = true;
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      }

      static void run(Frame f, int what) {
         LiquidGpu.Params q = f.q;
         try {
            if (what == 0) {
               if (f.reset && LiquidRig.active()) { // (it waits for the GPU: not in the section's time)
                  Log.info("harness: liquid: before " + f.tag + ": " + LiquidGpu.faces() + "; plants: " + LiquidPlantsGpu.describe());
               }
               LiquidGpu.tag = f.tag;
               GpuSections.markNow("liquidSim" + f.tag, false);
               if (f.reset) {
                  LiquidGpu.clear();
                  LiquidTracks.clear();
               }
               LiquidGpu.sim(q);
               if (q.filmLive && !LiquidGpu.failed) {
                  LiquidTracks.run(q);
               }
               LiquidGpu.endPasses();
               GpuSections.markNow("liquidSim" + f.tag, true);
            } else if (what == 7) {
               GpuSections.markNow("liquidGlassSim" + f.tag + f.glass.tag, false);
               LiquidGlassGpu.sim(f.glass);
               GpuSections.markNow("liquidGlassSim" + f.tag + f.glass.tag, true);
            } else {
               // (no glGet a frame on the render thread: NVIDIA's threaded driver syncs on it)
               long key = ((long)Core.getInstance().getOffscreenWidth(0) << 32 | Core.getInstance().getOffscreenHeight(0)) * 31L + Float.floatToIntBits(RenderScale.scaleX()) * 7L
                  + Float.floatToIntBits(RenderScale.scaleY()) + IsoPlayer.numPlayers * 1013L;
               if (key != vpKey || IsoPlayer.numPlayers > 1) {
                  vpKey = key;
                  GL11.glGetIntegerv(GL11.GL_VIEWPORT, VPI);
                  for (int i = 0; i < 4; i++) {
                     VP[i] = VPI[i];
                  }
               }
               f.view.mapping(VP, q.map);
               q.map[1] -= f.jx - f.jy;
               q.map[3] -= f.jx + f.jy;
               q.map[5] -= f.jd;
               System.arraycopy(VP, 0, q.vp, 0, 4);
               if (what == 1) {
                  int scene = 0;
                  boolean own = LiquidGpu.ownDepth();
                  if ((own ? f.holes : f.tops) && q.filmLive) {
                     GpuSections.markNow("liquidCopy" + f.tag, false); // (AMD: a copy of the scene's depth; NVIDIA: nothing)
                     scene = AmdSafe.fresh(TextureFBO.lastID, FogPass.sceneDepthTexture(TextureFBO.lastID));
                     LiquidGpu.endPasses();
                     GpuSections.markNow("liquidCopy" + f.tag, true);
                  }
                  GpuSections.markNow("liquidFilm" + f.tag, false);
                  LiquidGpu.drawFilm(q, scene, false);
                  if (own && f.tops) {
                     LiquidGpu.drawFilm(q, 0, true, true);
                  }
                  LiquidGpu.endPasses();
                  GpuSections.markNow("liquidFilm" + f.tag, true);
               } else if (what == 5 && !f.fits && LiquidGpu.ownDepth()) {
                  // (the furniture's pass had the shadows)
               } else if (what == 5) {
                  GpuSections.markNow("liquidDoors" + f.tag, false);
                  LiquidGpu.drawFilm(q, 0, true);
                  LiquidGpu.endPasses();
                  GpuSections.markNow("liquidDoors" + f.tag, true);
               } else if (what == 8) {
                  GpuSections.markNow("liquidGlassDraw" + f.tag + f.glass.tag, false);
                  LiquidGlassGpu.draw(q, f.glass, f.glass.placed, f.glass.n - f.glass.placed, Config.LIQUID_RAIN >= 2, Config.DEV_LIQUID_VIEW == 12 ? 1 : 0);
                  LiquidGlassGpu.drawRoofs(q, f.glass, Config.DEV_LIQUID_VIEW == 12 ? 1 : 0);
                  GpuSections.markNow("liquidGlassDraw" + f.tag + f.glass.tag, true);
               } else if (what >= GLASS_AT) {
                  GpuSections.markNow("liquidGlassDraw" + f.tag + f.glass.tag, false);
                  LiquidGlassGpu.draw(q, f.glass, what - GLASS_AT, 1, Config.LIQUID_RAIN >= 2, Config.DEV_LIQUID_VIEW == 12 ? 1 : 0);
                  GpuSections.markNow("liquidGlassDraw" + f.tag + f.glass.tag, true);
               } else if (what == 9) {
                  GpuSections.markNow("roofDrips" + f.tag, false);
                  RoofDrips.draw(q, f.eaves);
                  GpuSections.markNow("roofDrips" + f.tag, true);
               } else if (what == 4) {
                  GpuSections.markNow("liquidGround" + f.tag, false);
                  LiquidGpu.drawGround(q);
                  LiquidGpu.endPasses();
                  GpuSections.markNow("liquidGround" + f.tag, true);
               } else if (what == 6) {
                  LiquidWatersGpu.look(q); // (the game's water pass draws it, next)
               } else if (what == 3) {
                  GpuSections.markNow("liquidRain" + f.tag, false);
                  LiquidGpu.drawRain(q);
                  LiquidGpu.endPasses();
                  GpuSections.markNow("liquidRain" + f.tag, true);
               } else {
                  rect(f);
                  GpuSections.markNow("liquidParticles" + f.tag, false);
                  LiquidGpu.drawParticles(q, TextureFBO.lastID);
                  LiquidGpu.endPasses();
                  GpuSections.markNow("liquidParticles" + f.tag, true);
               }
            }
         } catch (Throwable t) {
            LiquidGpu.failed = true;
            Log.warn("liquid: off: " + t);
         }
         after();
      }

      /** The window px the liquid's box may cover. */
      private static void rect(Frame f) {
         LiquidGpu.Params q = f.q;
         float x0 = 1e9F, y0 = 1e9F, x1 = -1e9F, y1 = -1e9F;
         for (int k = 0; k < 8; k++) {
            float x = ((k & 1) == 0 ? f.bx0 - 1 : f.bx1 + 2) + q.orgX, y = ((k & 2) == 0 ? f.by0 - 1 : f.by1 + 2) + q.orgY, z = ((k & 4) == 0 ? -0.5F : f.bz1) / LEVEL + winZ;
            float px = (x - y - q.map[1]) / q.map[0], py = (x + y - 6F * z - q.map[3]) / q.map[2];
            x0 = Math.min(x0, px);
            x1 = Math.max(x1, px);
            y0 = Math.min(y0, py);
            y1 = Math.max(y1, py);
         }
         x0 = Math.max(x0, q.vp[0]);
         y0 = Math.max(y0, q.vp[1]);
         x1 = Math.min(x1, q.vp[0] + q.vp[2]);
         y1 = Math.min(y1, q.vp[1] + q.vp[3]);
         q.rect[0] = (int)x0;
         q.rect[1] = (int)y0;
         q.rect[2] = (int)Math.max(0F, x1 - x0);
         q.rect[3] = (int)Math.max(0F, y1 - y0);
      }
   }
}
