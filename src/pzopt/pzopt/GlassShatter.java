package pzopt;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Locale;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.TextureDraw;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.objects.IsoBrokenGlass;
import zombie.iso.objects.IsoWindow;

/**
 * glassShatter (2026-12-17, docs/findings-glass-shatter-2026-12-17.md): a house window that breaks throws its glass. The
 * game swaps the window's tile and puts a broken-glass tile on the floor beside it; here the pane's 30-80 pieces
 * (pzopt.GlassShards) fly off it, pushed by what broke it, bounce, come to rest and fade while the game's own tile fades in.
 * Looks only: no game state is written but the new tile's draw alpha, no game random number is drawn, nothing is saved or sent.
 *
 * <p>Game thread: IsoWindow reports what it does ({@link #weapon}, {@link #by}, {@link #side}, {@link #smashed}: the game calls
 * them in either order); {@link #beginFrame} turns a window that broke on a player's screen into a burst: every shard's whole
 * flight computed once, as a few closed-form pieces, into one array. Per frame there is only each burst's age and the light of
 * the squares round it to write. Render thread: all shards of all windows are one glMultiDrawArrays; the vertex shader
 * evaluates each shard's flight from a buffer texture (OpenGL 3.3 features alone: macOS' 4.1 core context, Mesa, NVIDIA). With no
 * shard alive nothing is drawn and nothing is queued.
 *
 * <p>Doors: {@link #removed} sees every door the game takes off its square and throws the glass of the destroyed ones, from
 * the panes of the leaf as it stood, shut or open ({@link DoorPanes}). The game puts no broken glass there: the shards fade.
 */
public final class GlassShatter {
   private GlassShatter() {
   }

   static final int SLOTS = 40; // bursts alive at once
   static final int SHARDS = GlassShards.MAX_SHARDS; // a burst's shards
   static final int SHARD_TEXELS = 2 + GlassShards.MAX_SEGS * 4;
   static final int SLOT_VERTS = SHARDS * 21; // a Voronoi cell has six edges on average: 18 vertices as a fan
   static final int GRID = 5; // the light grid: squares along the wall and away from it
   static final int BURST_TEXELS = 2 + GRID * GRID;

   // ------------------------------------------------------------------------------------------- what the windows report

   private static final class Pending {
      IsoWindow window;
      zombie.iso.sprite.IsoSprite closed;
      boolean smashed, sided, opposite, hadTile;
      IsoGameCharacter by;
      GlassShards.Cause cause;
      float fromX, fromY;
      boolean hasFrom;
      int age;
      int[] door; // a door's glass (DoorPanes), else null
      IsoGridSquare home; // ... its square
      String sprite;
      // where the window / door stood when it was reported (2026-12-18, the maintainer's "shards of glass under my character"):
      // the game pools its squares (IsoGridSquare.isoGridSquareCache) across chunk unloads and world loads, and getCell()
      // answers the current world's cell for any of them, so a square kept past its chunk is another place by spawn time
      IsoCell cellAt;
      IsoGridSquare at;
      int ax, ay, az;
   }

   private static final ArrayList<Pending> pending = new ArrayList<>();
   private static volatile boolean anyPending;
   static long dropped; // reports whose window or door had left the world by spawn time

   private static boolean on() {
      return Config.GLASS_SHATTER && Overrides.enabled() && !zombie.network.GameServer.server && !Gpu.failed;
   }

   private static Pending of(IsoWindow w) {
      for (int i = 0; i < pending.size(); i++) {
         if (pending.get(i).window == w) {
            return pending.get(i);
         }
      }
      Pending p = new Pending();
      p.window = w;
      place(p, w.getSquare());
      pending.add(p);
      anyPending = true;
      return p;
   }

   private static void place(Pending p, IsoGridSquare sq) {
      p.cellAt = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      p.at = sq;
      if (sq != null) {
         p.ax = sq.x;
         p.ay = sq.y;
         p.az = sq.z;
      }
   }

   /**
    * Is {@code sq} still the square the report came from, in the world it came from? A pooled square handed to another
    * chunk (or to the next world's first chunks, which are the ones round the player) has new coordinates, and the cell
    * no longer maps the old ones to it.
    */
   private static boolean stillThere(Pending p, IsoGridSquare sq) {
      IsoCell c = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      return c != null && p.cellAt == c && sq != null && sq == p.at && sq.x == p.ax && sq.y == p.ay && sq.z == p.az
         && c.getGridSquare(p.ax, p.ay, p.az) == sq;
   }

   private static void drop(Pending p, String what) {
      dropped++;
      if (dropped <= 8 || Harness.active()) {
         Log.info(String.format(Locale.ROOT, "glass shatter: a %s reported at %d,%d,%d left the world before its glass flew; dropped (%d so far)", what,
            p.ax, p.ay, p.az, dropped));
      }
   }

   /** IsoWindow.WeaponHit, at its head: who hits it, with what (null: the elbow). */
   public static void weapon(IsoWindow w, IsoGameCharacter owner, HandWeapon weapon) {
      if (!on() || w.isDestroyed()) {
         return;
      }
      synchronized (pending) {
         Pending p = of(w);
         p.by = owner;
         p.cause = weapon != null && weapon.isRanged() ? GlassShards.Cause.BULLET : GlassShards.Cause.MELEE;
      }
   }

   /** IsoWindow.addBrokenGlass(character): whose blow it was (the gunfire path calls it ahead of the smash). */
   public static void by(IsoWindow w, zombie.iso.IsoMovingObject chr) {
      if (!on() || !(chr instanceof IsoGameCharacter c)) {
         return;
      }
      synchronized (pending) {
         Pending p = of(w);
         if (p.by == null) {
            p.by = c;
         }
         if (p.cause == null) {
            p.cause = causeOf(c);
         }
      }
   }

   private static GlassShards.Cause causeOf(IsoGameCharacter c) {
      if (c instanceof IsoZombie) {
         return GlassShards.Cause.ZOMBIE;
      }
      return c.getPrimaryHandItem() instanceof HandWeapon hw && hw.isRanged() ? GlassShards.Cause.BULLET : GlassShards.Cause.MELEE;
   }

   /** IsoWindow.addBrokenGlass(boolean), ahead of the game's own tile: which side the glass falls on. */
   public static void side(IsoWindow w, boolean opposite) {
      if (!on()) {
         return;
      }
      synchronized (pending) {
         Pending p = of(w);
         p.sided = true;
         p.opposite = opposite;
         IsoGridSquare sq = opposite ? w.getOppositeSquare() : w.getSquare();
         p.hadTile = sq != null && sq.getBrokenGlass() != null;
      }
   }

   /**
    * IsoWindow.smashWindow / Thump / the sync from the server, ahead of the swap to the smashed tile: the glass goes now.
    * {@code worldGen}: the map's own ransacked buildings, broken before anyone saw them.
    */
   public static void smashed(IsoWindow w, zombie.iso.sprite.IsoSprite closed, boolean worldGen) {
      if (!on()) {
         return;
      }
      synchronized (pending) {
         Pending p = of(w);
         if (worldGen) {
            pending.remove(p);
            return;
         }
         p.smashed = true;
         p.closed = closed;
      }
   }

   /** A cause the game's own calls do not name (a blast or a car at (x, y)); call it before the window is smashed. */
   public static void blow(IsoWindow w, GlassShards.Cause cause, float x, float y) {
      if (!on() || w.isDestroyed()) {
         return;
      }
      synchronized (pending) {
         Pending p = of(w);
         p.cause = cause;
         p.fromX = x;
         p.fromY = y;
         p.hasFrom = true;
      }
   }

   // ------------------------------------------------------------------------------------------------------------- doors

   private static final StackWalker WALKER = StackWalker.getInstance();

   /**
    * IsoGridSquare.transmitRemoveItemFromSquare, ahead of the removal: every way to destroy a door ends there (blows, zombies,
    * forcing it, a sledgehammer), and so does taking one down whole, which throws nothing. The game does not hand the
    * reason on, so it is read off the calls that led here. {@code group}: the game takes a garage door's other sections off
    * in this same call, they are not reported again.
    */
   public static void removed(IsoObject o, boolean group) {
      if (!on() || !(o instanceof zombie.iso.objects.IsoDoor) && !(o instanceof zombie.iso.objects.IsoThumpable)) {
         return;
      }
      java.util.ArrayList<IsoObject> all = null;
      if (group && zombie.iso.IsoObjectUtils.isObjectMultiSquare(o)) {
         all = new java.util.ArrayList<>();
         zombie.iso.IsoObjectUtils.getAllMultiTileObjects(o, all);
      }
      boolean glass = panes(o) != null;
      for (int i = 0; all != null && i < all.size(); i++) {
         glass |= panes(all.get(i)) != null;
      }
      IsoGridSquare sq = o.getSquare();
      if (!glass || sq == null) {
         return;
      }
      long t0 = System.nanoTime();
      boolean destroyed = o instanceof zombie.iso.objects.IsoDoor d ? d.isDestroyed() : ((zombie.iso.objects.IsoThumpable)o).isDestroyed();
      String how = WALKER.walk(f -> f.limit(32).map(GlassShatter::reason).filter(java.util.Objects::nonNull).findFirst().orElse(""));
      if (how.equals("world") || !destroyed && !how.equals("car") && !sledgehammer()) {
         return; // a ransacked house being made, a door taken down or moved
      }
      GlassShards.Cause cause = null;
      IsoGameCharacter by = null;
      switch (how) {
         case "car" -> cause = GlassShards.Cause.VEHICLE;
         case "zombie" -> {
            cause = GlassShards.Cause.ZOMBIE;
            by = nearest(sq, true);
         }
         case "animal" -> cause = GlassShards.Cause.MELEE;
         case "blow", "" -> {
            if (how.equals("blow") || !destroyed) { // destroyed by nobody we know (a mod): gentle
               by = nearest(sq, false);
               cause = by == null ? null : destroyed ? causeOf(by) : GlassShards.Cause.MELEE;
            }
         }
      }
      if (all == null || all.isEmpty()) {
         shatter(o, cause, by);
      } else {
         for (IsoObject part : all) {
            shatter(part, cause, by);
         }
      }
      if (Harness.active()) {
         Log.info(String.format(Locale.ROOT, "glass shatter: a door is destroyed (%s), cause %s found in %.0f us", how, cause, (System.nanoTime() - t0) / 1e3));
      }
   }

   static int[] panes(IsoObject o) {
      return o.getSprite() == null ? null : DoorPanes.of(o.getSprite().getName());
   }

   static void shatter(IsoObject o, GlassShards.Cause cause, IsoGameCharacter by) {
      if (panes(o) == null || o.getSquare() == null) {
         return;
      }
      Pending p = new Pending();
      p.door = panes(o);
      p.home = o.getSquare();
      place(p, p.home);
      p.sprite = o.getSprite().getName();
      p.smashed = true;
      p.hadTile = true; // the game leaves no broken glass for a door
      p.cause = cause;
      p.by = by;
      synchronized (pending) {
         pending.add(p);
         anyPending = true;
      }
   }

   /** What a call on the way to the removal says about its reason, null: nothing. */
   static String reason(StackWalker.StackFrame f) {
      String c = f.getClassName();
      if (c.startsWith("zombie.randomizedWorld.")) {
         return "world";
      }
      if (!c.startsWith("zombie.iso.")) {
         return null;
      }
      return switch (f.getMethodName()) {
         case "Thump" -> "zombie";
         case "WeaponHit", "damageCheck", "failForceOpen", "forceStruggleDamage" -> "blow";
         case "animalHit" -> "animal";
         case "HitByVehicle" -> "car";
         default -> null;
      };
   }

   /** Is a player's sledgehammer (the game's ISDestroyStuffAction) at work right now? It takes the object off without destroying it. */
   private static boolean sledgehammer() {
      // its Lua function is among the calls that led here
      se.krka.kahlua.vm.KahluaThread t = zombie.Lua.LuaManager.thread;
      se.krka.kahlua.vm.Coroutine co = t == null ? null : t.currentCoroutine;
      for (int i = co == null ? -1 : co.getCallframeTop() - 1; i >= 0; i--) {
         se.krka.kahlua.vm.LuaCallFrame f = co.getCallFrame(i);
         if (f != null && f.closure != null && f.closure.prototype != null && f.closure.prototype.origin != null) {
            String file = f.closure.prototype.origin.filename();
            if (file != null && file.endsWith("ISDestroyStuffAction.lua")) {
               return true;
            }
         }
      }
      // compiled by luaJit it has no frame: the player's action tells
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p == null || p.getCharacterActions().isEmpty()
            || !(p.getCharacterActions().get(0) instanceof zombie.characters.CharacterTimedActions.LuaTimedActionNew a) || a.getTable() == null) {
            continue;
         }
         se.krka.kahlua.vm.KahluaTable type = a.getTable().getMetatable(); // the action's class
         if (type != null && "ISDestroyStuffAction".equals(type.rawget("Type"))) {
            return true;
         }
      }
      return false;
   }

   private static IsoGameCharacter nearest(IsoGridSquare sq, boolean zombies) {
      IsoGameCharacter best = null;
      float bestD = 1e9F, x = sq.x + 0.5F, y = sq.y + 0.5F;
      if (!zombies) {
         for (int i = 0; i < IsoPlayer.numPlayers; i++) {
            IsoPlayer p = IsoPlayer.players[i];
            float d = p == null || p.isDead() ? 1e9F : Math.abs(p.getX() - x) + Math.abs(p.getY() - y) + 4F * Math.abs(p.getZ() - sq.z);
            if (d < bestD) {
               bestD = d;
               best = p;
            }
         }
         return best;
      }
      for (int j = -1; j <= 1; j++) {
         for (int i = -1; i <= 1; i++) {
            IsoGridSquare s = sq.getCell().getGridSquare(sq.x + i, sq.y + j, sq.z);
            for (int k = 0; s != null && k < s.getMovingObjects().size(); k++) {
               if (s.getMovingObjects().get(k) instanceof IsoZombie z && !z.isDead()) {
                  float d = Math.abs(z.getX() - x) + Math.abs(z.getY() - y);
                  if (d < bestD) {
                     bestD = d;
                     best = z;
                  }
               }
            }
         }
      }
      return best;
   }

   /** One burst a pane of the door's leaf, where the leaf stands. */
   private static void spawnDoor(Pending p) {
      int edge = p.door[0];
      IsoGridSquare h = p.home, sq = h, opp;
      if (!stillThere(p, h)) {
         drop(p, "door");
         return;
      }
      IsoCell c = h.getCell();
      boolean north = edge == DoorPanes.N || edge == DoorPanes.S;
      if (edge == DoorPanes.E || edge == DoorPanes.S) { // the far edge is the next square's near one
         sq = c.getGridSquare(h.x + (north ? 0 : 1), h.y + (north ? 1 : 0), h.z);
         opp = h;
      } else {
         opp = c.getGridSquare(h.x - (north ? 0 : 1), h.y - (north ? 1 : 0), h.z);
      }
      if (sq == null) {
         return;
      }
      GlassShards.Cause cause = p.cause;
      long made0 = spawnNs, shards0 = shardsMade;
      float hitUp = new GlassShards.Rng(nextId * 0x2545F4914F6CDD1DL + h.x * 13L + h.y).range(0.42F, 0.62F); // hands, up the level
      for (int i = 1; i < p.door.length; i++) {
         float[] pane = unpack(p.door[i]);
         // a bullet makes its hole in one pane; what else the leaf has just falls out of it
         p.cause = cause == GlassShards.Cause.BULLET && (hitUp < pane[2] - 0.05F || hitUp > pane[3] + 0.05F) ? GlassShards.Cause.UNKNOWN : cause;
         spawn(p, sq, opp, north, pane, p.sprite, hitUp);
      }
      if (Config.INSTRUMENT || Harness.active()) {
         Log.info(String.format(Locale.ROOT, "glass shatter: door %s at %d,%d,%d, leaf on its %s edge: %d panes, %d shards, made in %.0f us", p.sprite, h.x, h.y, h.z,
            "WNES".charAt(edge), p.door.length - 1, shardsMade - shards0, (spawnNs - made0) / 1e3));
      }
   }

   // ------------------------------------------------------------------------------------------------------------ bursts

   private static final class Burst {
      int slot, shards, verts;
      int ox, oy, z; // the window's square
      int gx, gy; // the light grid's first square
      long id;
      double age;
      float end; // seconds: the last shard has faded
      float rest; // seconds: the last shard lies still
      float settle; // seconds: most of them do; the game's tile starts to fade in
      GlassShards.Cause cause;
      boolean north, opposite;
      boolean door; // no tile of the game's will come
      final float[] doorLight = new float[3]; // the brighter side's
      IsoGridSquare landing;
      IsoObject tile;
      int tileState; // 0 none, 1 held (not drawn), 2 fading in, 3 the game's again
      final float[] light = new float[GRID * GRID * 4];
      int lightAge = -1;
      float[] shardData, vertData; // handed to the render thread once
      boolean uploaded;
      String log;
   }

   private static final ArrayList<Burst> live = new ArrayList<>();
   private static final boolean[] slotUsed = new boolean[SLOTS];
   private static long nextId = 1;
   private static int lastFrame = -1;
   private static long lastNs;
   private static IsoCell cell;

   static final float TILE_FADE = 0.7F; // seconds: the game's tile fades in over the resting shards

   // the rig's and the log's counters
   static long bursts, shardsMade, skippedOff, evicted, spawnNs, spawnMaxNs, frameNs, frames, drawnShards;
   static volatile String section = "glassShatter"; // the GPU section's name (the rig names its phases)

   /** Any broken-glass tile waiting for its shards (read by the chunk bakes, on their workers too). */
   public static volatile boolean holding;
   private static volatile IsoObject[] held = new IsoObject[0], fading = new IsoObject[0];

   /** FBORenderCell.calculateObjectRenderLayer: 0 the game's own layer, 1 not drawn yet, 2 fading in (drawn per frame). */
   public static int tileState(IsoObject o) {
      if (!(o instanceof IsoBrokenGlass)) {
         return 0;
      }
      for (IsoObject h : held) {
         if (h == o) {
            return 1;
         }
      }
      for (IsoObject h : fading) {
         if (h == o) {
            return 2;
         }
      }
      return 0;
   }

   private static void publishTiles() {
      int h = 0, f = 0;
      for (Burst b : live) {
         h += b.tileState == 1 ? 1 : 0;
         f += b.tileState == 2 ? 1 : 0;
      }
      IsoObject[] hs = new IsoObject[h], fs = new IsoObject[f];
      for (Burst b : live) {
         if (b.tileState == 1) {
            hs[--h] = b.tile;
         } else if (b.tileState == 2) {
            fs[--f] = b.tile;
         }
      }
      held = hs;
      fading = fs;
      holding = hs.length + fs.length > 0;
   }

   private static void tile(Burst b, int state) {
      b.tileState = state;
      publishTiles();
      IsoObject t = b.tile;
      if (t == null || t.getSquare() == null) {
         return;
      }
      if (state == 2) {
         setAlpha(t, 0F);
      } else if (state == 3) {
         setAlpha(t, 1F);
      }
      t.getSquare().invalidateRenderChunkLevel(FBORenderChunk.DIRTY_OBJECT_MODIFY);
   }

   private static void setAlpha(IsoObject t, float a) {
      for (int p = 0; p < IsoPlayer.numPlayers; p++) {
         t.setAlpha(p, a);
      }
   }

   /** FBORenderCell, top of a player's world pass (game thread), before the frame's bakes. */
   public static void beginFrame(int playerIndex) {
      if (live.isEmpty() && !anyPending) {
         return;
      }
      int frame = IsoCamera.frameState.frameCount;
      long now = System.nanoTime();
      if (frame != lastFrame) {
         lastFrame = frame;
         float dt = lastNs == 0L ? 0F : Math.min(0.1F, (now - lastNs) * 1e-9F);
         lastNs = now;
         if (IsoWorld.instance == null || IsoWorld.instance.currentCell != cell) {
            cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
            clear();
            synchronized (pending) { // reports of the last world: their windows and squares are gone or pooled
               for (int i = pending.size() - 1; i >= 0; i--) {
                  if (pending.get(i).cellAt != cell) {
                     pending.remove(i);
                  }
               }
               anyPending = !pending.isEmpty();
            }
         }
         if (zombie.GameTime.isGamePaused()) {
            dt = 0F;
         }
         update(dt);
      }
      if (anyPending) {
         spawnPending();
      }
      long ns = System.nanoTime() - now;
      frameNs += ns;
      frames++;
   }

   static void clear() {
      while (!live.isEmpty()) {
         remove(live.size() - 1);
      }
   }

   private static void remove(int i) {
      Burst b = live.get(i);
      if (b.tileState == 1 || b.tileState == 2) {
         tile(b, 3);
      }
      slotUsed[b.slot] = false;
      live.remove(i);
      publishTiles();
      if (live.isEmpty()) {
         lastNs = 0L;
      }
   }

   private static void update(float dt) {
      for (int i = live.size() - 1; i >= 0; i--) {
         Burst b = live.get(i);
         b.age += dt;
         if (b.tileState == 0 && b.age < 1.0 && b.landing != null) {
            IsoObject t = b.landing.getBrokenGlass(); // the server's tile can come a moment after its smash
            if (t != null && b.age < b.settle) {
               b.tile = t;
               tile(b, 1);
            }
         }
         if (b.tileState == 1 && b.age >= b.settle) {
            tile(b, 2);
         }
         if (b.tileState == 2) {
            float a = (float)(b.age - b.settle) / TILE_FADE;
            if (a >= 1F) {
               tile(b, 3);
            } else {
               setAlpha(b.tile, a);
            }
         }
         if (b.age >= b.end) {
            if (Config.INSTRUMENT || Harness.active()) {
               Log.info(b.log + " epoch_ms=" + System.currentTimeMillis());
            }
            remove(i);
         }
      }
   }

   private static void spawnPending() {
      synchronized (pending) {
         for (int i = pending.size() - 1; i >= 0; i--) {
            Pending p = pending.get(i);
            if (p.smashed) {
               pending.remove(i);
               try {
                  if (p.door != null) {
                     spawnDoor(p);
                  } else {
                     spawn(p);
                  }
               } catch (Throwable t) {
                  Log.warn("glass shatter: a window's shards failed: " + t);
               }
            } else if (++p.age > 2) {
               pending.remove(i); // hit, not broken
            }
         }
         anyPending = !pending.isEmpty();
      }
   }

   /** The wall rectangle of the window's glass: along the edge from the square's north-west corner, up the level (0..1 each). */
   static float[] pane(String closedSprite) {
      int b = PaneArt.pane(closedSprite);
      if (b == 0) {
         return new float[] {0.2F, 0.8F, 0.36F, 0.78F}; // a mod's window: the size of the game's common one
      }
      return unpack(b);
   }

   static float[] unpack(int b) {
      return new float[] {(b & 255) / 250F, (b >> 8 & 255) / 250F, (b >> 16 & 255) / 250F, (b >>> 24) / 250F};
   }

   /** Is the window on a player's screen, on a level that is drawn, in a place the player has seen? */
   private static boolean visible(IsoGridSquare sq, IsoGridSquare other) {
      for (int p = 0; p < IsoPlayer.numPlayers; p++) {
         IsoPlayer pl = IsoPlayer.players[p];
         if (pl == null || pl.isDead() && IsoPlayer.numPlayers > 1) {
            continue;
         }
         if (!sq.isSeen(p) && (other == null || !other.isSeen(p))) {
            continue;
         }
         float zoom = Core.getInstance().getZoom(p), ts = Core.tileScale;
         float sx = ((sq.x - sq.y) * 32F * ts - IsoCamera.cameras[p].getOffX()) / zoom;
         float sy = ((sq.x + sq.y) * 16F * ts - sq.z * 96F * ts - IsoCamera.cameras[p].getOffY()) / zoom;
         float m = 160F * ts / zoom;
         if (sx < -m || sy < -m || sx > IsoCamera.getScreenWidth(p) + m || sy > IsoCamera.getScreenHeight(p) + m) {
            continue;
         }
         return true;
      }
      return false;
   }

   private static void spawn(Pending p) {
      IsoWindow w = p.window;
      IsoGridSquare sq = w.getSquare();
      // (sq.getCell() is never null: IsoGridSquare.getCell() answers the current world's cell for any square, pooled ones too)
      if (!stillThere(p, sq) || w.getObjectIndex() < 0) {
         drop(p, "window");
         return;
      }
      String name = p.closed != null ? p.closed.getName() : null;
      spawn(p, sq, w.getOppositeSquare(), w.isNorth(), pane(name), name, -1F);
   }

   /** {@code sq}: the square south / east of the pane's plane, {@code opp} the one beyond it; {@code hitUp}: where a door was hit, up the level. */
   private static void spawn(Pending p, IsoGridSquare sq, IsoGridSquare opp, boolean north, float[] pane, String name, float hitUp) {
      if (!visible(sq, opp)) {
         skippedOff++;
         return;
      }
      long t0 = System.nanoTime();
      IsoGameCharacter by = p.by;
      if (by == null && !p.hasFrom) {
         by = shooter(sq, north); // gunfire through a window at someone behind it: the game smashes it without a word
         if (by != null && p.cause == null) {
            p.cause = causeOf(by);
         }
      }
      GlassShards.Cause cause = p.cause == null ? GlassShards.Cause.UNKNOWN : p.cause;
      float plane = north ? sq.y : sq.x;
      if (!p.sided) {
         // away from what broke it; with nobody to ask, where the game's tile lies, else out of the building
         if (p.hasFrom) {
            p.opposite = (north ? p.fromY : p.fromX) >= plane;
         } else if (by != null) {
            p.opposite = (north ? by.getY() : by.getX()) >= plane;
         } else if (opp != null && opp.getBrokenGlass() != null) {
            p.opposite = true;
         } else if (sq.getBrokenGlass() == null) {
            p.opposite = sq.getRoom() != null;
         }
         p.hadTile = true; // not one the game has just put there
      }
      if (p.door != null && (opp == null || sq.isWallTo(opp) || sq.isWindowTo(opp))) {
         p.opposite = opp == p.home && opp != null; // an open leaf against a wall: into its own square
      }
      long id = nextId++;
      GlassShards.Rng r = new GlassShards.Rng(id * 0x632BE59BD9B4E019L + sq.x * 31L + sq.y * 17L + sq.z);
      float width = pane[1] - pane[0], height = (pane[3] - pane[2]) * GlassShards.LEVEL;
      // where it was hit: the striker's place along the wall, at the height of hands; a shot: its line through the pane
      float hitA = 0.5F, hitH = r.range(0.35F, 0.7F), lean = 0F;
      float fx = p.hasFrom ? p.fromX : by != null ? by.getX() : Float.NaN, fy = p.hasFrom ? p.fromY : by != null ? by.getY() : Float.NaN;
      if (!Float.isNaN(fx)) {
         float across = Math.abs((north ? fy : fx) - plane), alongFrom = (north ? fx - sq.x : fy - sq.y);
         if (cause == GlassShards.Cause.BULLET && by != null) {
            zombie.iso.Vector2 d = by.getForwardDirection(new zombie.iso.Vector2());
            float dn = Math.abs(north ? d.y : d.x), da = north ? d.x : d.y;
            if (dn > 0.15F) {
               lean = Math.max(-1.5F, Math.min(1.5F, da / dn));
               alongFrom += across * lean;
            }
            hitH = r.range(0.4F, 0.75F);
         } else if (across > 0.05F) {
            lean = Math.max(-1F, Math.min(1F, (0.5F - alongFrom) / Math.max(0.4F, across)));
         }
         hitA = (alongFrom - pane[0]) / Math.max(0.05F, width) + r.range(-0.08F, 0.08F);
      }
      hitA = Math.max(0.12F, Math.min(0.88F, hitA));
      if (hitUp >= 0F) {
         hitH = Math.max(0.12F, Math.min(0.88F, (hitUp - pane[2]) / Math.max(0.02F, pane[3] - pane[2])));
      }
      Burst b = new Burst();
      b.id = id;
      b.ox = sq.x;
      b.oy = sq.y;
      b.z = sq.z;
      b.north = north;
      b.opposite = p.opposite;
      b.cause = cause;
      b.door = p.door != null;
      b.landing = p.opposite ? opp : sq;
      build(b, sq, pane, width, height, hitA, hitH, lean, r);
      if (b.shards == 0) {
         return;
      }
      int cap = Math.max(SHARDS, Config.GLASS_SHATTER_MAX);
      int alive = b.shards;
      for (Burst o : live) {
         alive += o.shards;
      }
      while (!live.isEmpty() && (alive > cap || live.size() >= SLOTS)) {
         alive -= live.get(0).shards; // the oldest first
         remove(0);
         evicted++;
      }
      for (int s = 0; s < SLOTS; s++) {
         if (!slotUsed[s]) {
            b.slot = s;
            slotUsed[s] = true;
            break;
         }
      }
      for (int s = 0; s < b.shards; s++) {
         b.shardData[s * SHARD_TEXELS * 4] = b.slot;
      }
      for (int v = 0; v < b.verts; v++) {
         b.vertData[v * 4 + 3] += b.slot * SHARDS;
      }
      live.add(b);
      if (lastNs == 0L) {
         lastNs = System.nanoTime();
      }
      if (p.sided && !p.hadTile && b.landing != null && b.landing.getBrokenGlass() != null) {
         b.tile = b.landing.getBrokenGlass();
         tile(b, 1);
      } else if (p.sided && p.hadTile || !zombie.network.GameClient.client) {
         b.tileState = 3; // old glass on the floor stays as it is
      }
      bursts++;
      shardsMade += b.shards;
      long ns = System.nanoTime() - t0;
      spawnNs += ns;
      spawnMaxNs = Math.max(spawnMaxNs, ns);
      if (Config.INSTRUMENT || Harness.active()) {
         Log.info(String.format(Locale.ROOT, "glass shatter: burst %d %s at %d,%d,%d %s (%s) -> %s, %d shards %d triangles, hit %.2f,%.2f lean %.2f, rest %.2f s, tile %s, made in %.0f us epoch_ms=%d",
            b.id, cause, sq.x, sq.y, sq.z, north ? "N" : "W", name != null ? name : "?",
            b.landing == null ? "no square" : b.landing.x + "," + b.landing.y + "," + b.landing.z, b.shards, b.verts / 3, hitA, hitH, lean, b.rest,
            b.tile != null ? "held to " + String.format(Locale.ROOT, "%.2f s", b.settle) : "none", ns / 1e3, System.currentTimeMillis()));
      }
   }

   /** A player attacking on a line through this window (the gunfire path that names nobody), else null. */
   private static IsoGameCharacter shooter(IsoGridSquare sq, boolean north) {
      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         IsoPlayer p = IsoPlayer.players[i];
         if (p == null || !p.isAttacking() && !p.isAiming()) {
            continue;
         }
         zombie.iso.Vector2 d = p.getForwardDirection(new zombie.iso.Vector2());
         float wx = sq.x + (north ? 0.5F : 0F) - p.getX(), wy = sq.y + (north ? 0F : 0.5F) - p.getY();
         float dist = (float)Math.hypot(wx, wy);
         if (dist < 0.01F || dist < 40F && (wx * d.x + wy * d.y) / dist > 0.85F) {
            return p;
         }
      }
      return null;
   }

   private static final GlassShards.Pattern[] PATTERNS = new GlassShards.Pattern[48];
   private static volatile boolean patternsAsked;

   private static final float[] ASPECT = {0.62F, 0.5F, 0.7F, 0.42F};
   private static final int[] PIECES = {44, 68, 18, 78};

   /**
    * The prepared patterns: 12 small-pane ones, 12 large-pane ones, then for doors 12 for a peephole-sized light and 12 for a
    * pane as high as the leaf; impacts left / middle / right, low / high, two of each.
    */
   static GlassShards.Pattern prepared(int i) {
      GlassShards.Pattern p = PATTERNS[i];
      if (p == null) {
         int k = i % 12;
         p = GlassShards.pattern(0.25F + 0.25F * (k % 3), 0.38F + 0.27F * (k / 3 % 2), ASPECT[i / 12], PIECES[i / 12], 7919L * (i + 1));
         PATTERNS[i] = p;
      }
      return p;
   }

   static void prepareAll() {
      for (int i = 0; i < PATTERNS.length; i++) {
         prepared(i);
      }
      World none = new World(null, 0, 0, 0, true); // no map behind it: every lookup answers "nothing there"
      // the flights' code compiled before the first window needs it (cold, the first one took 4 ms of its frame)
      GlassShards.World flat = new GlassShards.World() {
         @Override
         public float floor(int x, int y, float h) {
            return Math.max(0F, none.floor(x, y, h));
         }

         @Override
         public boolean wall(int x, int y, int nx, int ny, float h) {
            return none.wall(x, y, nx, ny, h) || nx > 3 || nx < -3 || ny > 3 || y + ny == -1;
         }
      };
      GlassShards.Rng r = new GlassShards.Rng(11);
      GlassShards.Flight f = new GlassShards.Flight();
      float[] push = new float[5], q0 = GlassShards.paneQuat(true);
      for (int i = 0; i < 6000; i++) {
         GlassShards.push(GlassShards.Cause.values()[i % 6], r.f(), r.f(), r.f(), 0F, r, push);
         GlassShards.fly(flat, r, 0.5F, 0.03F, 1.4F, push[3], push[0], push[1], push[2], q0, push[4], 0.05F, f);
      }
   }

   private static void build(Burst b, IsoGridSquare sq, float[] pane, float width, float height, float hitA, float hitH, float lean, GlassShards.Rng r) {
      int kind = width * height > 1.05F ? 1 : 0;
      if (b.door) {
         kind = width * height > 1.05F ? 3 : width * height < 0.3F ? 2 : 0;
      }
      int col = hitA < 0.375F ? 0 : hitA < 0.625F ? 1 : 2, row = hitH < 0.515F ? 0 : 1;
      GlassShards.Pattern pat = prepared(12 * kind + col + 3 * row + 6 * (int)(r.f() * 2F));
      World world = new World(sq.getCell(), b.ox, b.oy, b.z, b.north);
      int n = pat.cells.length;
      float dir = b.opposite ? -1F : 1F; // off the pane: south / east of it is the window's own square
      float[] shard = new float[n * SHARD_TEXELS * 4], vert = new float[SLOT_VERTS * 4];
      float[] q0 = GlassShards.paneQuat(b.north), c = new float[2], push = new float[5];
      GlassShards.Flight f = new GlassShards.Flight();
      float sill = pane[2] * GlassShards.LEVEL;
      float[] rests = new float[n];
      int made = 0, v = 0, inTile = 0, below = 0, bounced = 0;
      float minA = 9F, maxA = -9F, minO = 9F, maxO = -9F;
      for (int i = 0; i < n; i++) {
         float[] cell = pat.cells[i];
         int m = cell.length / 2;
         if (v + m * 3 > SLOT_VERTS) {
            break;
         }
         GlassShards.centre(cell, c);
         float along = pane[0] + c[0] * width, up = sill + c[1] * height;
         float da = (c[0] - hitA) * width, dh = (c[1] - hitH) * height, dist = (float)Math.hypot(da, dh);
         float radius = 0F;
         for (int k = 0; k < m; k++) {
            radius = Math.max(radius, (float)Math.hypot((cell[k * 2] - c[0]) * width, (cell[k * 2 + 1] - c[1]) * height));
         }
         GlassShards.push(b.cause, dist, dist > 1e-3F ? da / dist : 0F, dist > 1e-3F ? dh / dist : 0F, lean, r, push);
         float off = dir * 0.03F, voff = dir * push[1];
         float x = b.north ? along : off, y = b.north ? off : along;
         GlassShards.fly(world, r, x, y, up, push[3], b.north ? push[0] : voff, b.north ? voff : push[0], push[2], q0, push[4], radius, f);
         int o = made * SHARD_TEXELS * 4;
         // header: slot | rest | when it fades, for how long || pieces | tint, own lie-down height | size
         rests[made] = f.rest;
         shard[o + 1] = f.rest;
         shard[o + 4] = f.n;
         shard[o + 5] = r.f();
         shard[o + 6] = r.f();
         shard[o + 7] = radius;
         System.arraycopy(f.seg, 0, shard, o + 8, f.n * GlassShards.SEG);
         // a fan from the first corner; the third value is the distance from the rim, for the bright broken edge: each
         // triangle of a centre fan has its rim edge at 0 and the centre at the cell's inner radius
         float inner = innerRadius(cell, c, width, height);
         for (int k = 0; k < m && v + 3 <= SLOT_VERTS; k++) {
            int k2 = (k + 1) % m;
            v = vertex(vert, v, 0F, 0F, inner, made);
            v = vertex(vert, v, (cell[k * 2] - c[0]) * width, (cell[k * 2 + 1] - c[1]) * height, 0F, made);
            v = vertex(vert, v, (cell[k2 * 2] - c[0]) * width, (cell[k2 * 2 + 1] - c[1]) * height, 0F, made);
         }
         // where it ended (the rig's log)
         int lo = o + 8 + (f.n - 1) * GlassShards.SEG;
         float ex = shard[lo] + shard[lo + 4] * 0.5F / shard[lo + 7], ey = shard[lo + 1] + shard[lo + 5] * 0.5F / shard[lo + 7], ez = shard[lo + 2];
         float ea = b.north ? ex : ey, eo = (b.north ? ey : ex) * dir;
         minA = Math.min(minA, ea);
         maxA = Math.max(maxA, ea);
         minO = Math.min(minO, eo);
         maxO = Math.max(maxO, eo);
         inTile += ea >= 0F && ea < 1F && eo >= 0F && eo < 1F ? 1 : 0;
         below += ez < -0.05F ? 1 : 0;
         bounced += f.bounces;
         b.rest = Math.max(b.rest, f.rest);
         made++;
      }
      float[] sorted = java.util.Arrays.copyOf(rests, made);
      java.util.Arrays.sort(sorted);
      b.settle = made == 0 ? 0F : sorted[(int)(made * 0.85F)];
      // the fade: those on the game's tile go as it comes; the others lie a while longer
      for (int s = 0; s < made; s++) {
         int o = s * SHARD_TEXELS * 4, lo = o + 8 + ((int)shard[o + 4] - 1) * GlassShards.SEG;
         float ex = shard[lo], ey = shard[lo + 1];
         float ea = b.north ? ex : ey, eo = (b.north ? ey : ex) * dir;
         boolean onTile = !b.door && ea >= 0F && ea < 1F && eo >= 0F && eo < 1F;
         float from = Math.max(shard[o + 1], b.settle) + (onTile ? 0.35F + 1.2F * r.f() : 2.5F + 4F * r.f());
         shard[o + 2] = from;
         shard[o + 3] = onTile ? 1.2F : 2F;
         b.end = Math.max(b.end, from + shard[o + 3]);
      }
      b.shards = made;
      b.verts = v;
      b.shardData = java.util.Arrays.copyOf(shard, made * SHARD_TEXELS * 4);
      b.vertData = java.util.Arrays.copyOf(vert, v * 4);
      // the light grid: along the wall -2..2, off it 0..4 on the side the glass falls to
      int a0 = -(GRID / 2), o0 = b.opposite ? -GRID : 0;
      b.gx = b.north ? a0 : o0;
      b.gy = b.north ? o0 : a0;
      if (Config.INSTRUMENT || Harness.active()) {
         b.log = String.format(Locale.ROOT, "glass shatter: burst %d %s done after %.2f s: %d shards, last at rest %.2f s, ended %.2f..%.2f along the wall, %.2f..%.2f off it, "
            + "%d on the tile's square, %d on a lower floor, %d bounces", b.id, b.cause, b.end, made, b.rest, minA, maxA, minO, maxO, inTile, below, bounced);
      }
   }

   private static float innerRadius(float[] cell, float[] c, float width, float height) {
      float best = Float.MAX_VALUE;
      int m = cell.length / 2;
      for (int k = 0; k < m; k++) {
         int k2 = (k + 1) % m;
         float ax = (cell[k * 2] - c[0]) * width, ay = (cell[k * 2 + 1] - c[1]) * height;
         float bx = (cell[k2 * 2] - c[0]) * width, by = (cell[k2 * 2 + 1] - c[1]) * height;
         float l = (float)Math.hypot(bx - ax, by - ay);
         if (l > 1e-4F) {
            best = Math.min(best, Math.abs(ax * by - ay * bx) / l);
         }
      }
      return best == Float.MAX_VALUE ? 0F : best;
   }

   private static int vertex(float[] out, int v, float x, float y, float rim, int shard) {
      out[v * 4] = x;
      out[v * 4 + 1] = y;
      out[v * 4 + 2] = rim;
      out[v * 4 + 3] = shard;
      return v + 1;
   }

   /** The map round a window, in its own frame: (0, 0) the window's square, z up from its level's floor, in squares. */
   private static final class World implements GlassShards.World {
      final IsoCell cell;
      final int ox, oy, z;
      final boolean north;

      World(IsoCell cell, int ox, int oy, int z, boolean north) {
         this.cell = cell;
         this.ox = ox;
         this.oy = oy;
         this.z = z;
         this.north = north;
      }

      private IsoGridSquare at(int x, int y, int l) {
         return this.cell == null ? null : this.cell.getGridSquare(this.ox + x, this.oy + y, this.z + l);
      }

      private static int level(float h) {
         return (int)Math.floor(h / GlassShards.LEVEL + 1e-3F);
      }

      @Override
      public float floor(int x, int y, float h) {
         int top = Math.min(0, level(h));
         for (int l = top; l >= -8 && this.z + l >= -32; l--) {
            IsoGridSquare s = this.at(x, y, l);
            if (s == null) {
               continue;
            }
            float base = l * GlassShards.LEVEL;
            float on = surface(s);
            if (on > 0F && base + on <= h + 0.02F) {
               return base + on;
            }
            if (s.TreatAsSolidFloor()) {
               return base;
            }
         }
         return top * GlassShards.LEVEL; // no square (the edge of the loaded map): its own level
      }

      /** The height of the furniture's top on a square (a counter, a table), 0 without. */
      private static float surface(IsoGridSquare s) {
         float best = 0F;
         java.util.List<IsoObject> os = s.getObjects();
         for (int i = 0; i < os.size(); i++) {
            IsoObject o = os.get(i);
            if (o.getProperties() != null && o.getProperties().getSurface() > 0 && (s.isSolidTrans() || s.isSolid())) {
               best = Math.max(best, o.getSurfaceOffsetNoTable());
            }
         }
         return best / 96F * GlassShards.LEVEL;
      }

      @Override
      public boolean wall(int x, int y, int nx, int ny, float h) {
         // back through the window it came from: the sill, the frame
         if (this.north ? x == 0 && nx == 0 && y + ny == -1 : y == 0 && ny == 0 && x + nx == -1) {
            return true;
         }
         int l = Math.min(0, level(h));
         IsoGridSquare a = this.at(x, y, l), b = this.at(nx, ny, l);
         if (a == null || b == null) {
            return b == null && l == 0 && this.z == 0 && this.cell != null; // the end of the loaded map; high up, open air has no squares
         }
         if (a.isWallTo(b) || a.isWindowTo(b) || a.isDoorTo(b)) {
            return true;
         }
         float on = surface(b);
         return on > 0F && l * GlassShards.LEVEL + on > h;
      }
   }

   /**
    * What a shut door hid from the player is black to the game at first and fades up to its light once the door is gone. Its
    * glass does not turn black there: for that second it keeps the light of the door's brighter side.
    */
   private static void doorLight(Burst b, int playerIndex) {
      float keep = 0.8F * Math.min(1F, 2F - (float)b.age * 1.4F);
      if (keep <= 0F) {
         return;
      }
      for (int k = 0; k < 2; k++) {
         IsoGridSquare s = cell.getGridSquare(b.ox - (b.north ? 0 : k), b.oy - (b.north ? k : 0), b.z);
         IsoGridSquare.ILighting lt = s == null || !s.isSeen(playerIndex) ? null : s.lighting[playerIndex];
         ColorInfo c = lt == null ? null : lt.lightInfo();
         if (c != null && c.r + c.g + c.b > b.doorLight[0] + b.doorLight[1] + b.doorLight[2]) {
            b.doorLight[0] = c.r;
            b.doorLight[1] = c.g;
            b.doorLight[2] = c.b;
         }
      }
      for (int o = 0; o < b.light.length; o += 4) {
         for (int k = 0; k < 3; k++) {
            b.light[o + k] = Math.max(b.light[o + k], keep * b.doorLight[k]);
         }
      }
   }

   private static void light(Burst b, int playerIndex) {
      for (int j = 0; j < GRID; j++) {
         for (int i = 0; i < GRID; i++) {
            int o = (j * GRID + i) * 4;
            IsoGridSquare s = cell.getGridSquare(b.ox + b.gx + i, b.oy + b.gy + j, b.z);
            for (int l = b.z - 1; l >= b.z - 4 && (s == null || !s.TreatAsSolidFloor()); l--) {
               IsoGridSquare d = cell.getGridSquare(b.ox + b.gx + i, b.oy + b.gy + j, l); // outside an upper window: the ground's light
               s = d != null ? d : s;
            }
            ColorInfo c = null;
            if (s != null && s.isSeen(playerIndex)) {
               IsoGridSquare.ILighting lt = s.lighting[playerIndex];
               c = lt == null ? null : lt.lightInfo();
            }
            b.light[o] = c == null ? 0F : c.r;
            b.light[o + 1] = c == null ? 0F : c.g;
            b.light[o + 2] = c == null ? 0F : c.b;
            b.light[o + 3] = s != null && s.getRoom() == null ? 1F : 0F; // under the sky
         }
      }
   }

   // ------------------------------------------------------------------------------------------------------------- draw

   private static final Frame[] FRAMES = new Frame[16];
   private static int frameIndex;

   /** FBORenderCell, after every level of a player's world (game thread). */
   public static void draw(int playerIndex) {
      if (Config.GLASS_SHATTER && !patternsAsked) {
         patternsAsked = true;
         Thread t = new Thread(GlassShatter::prepareAll, "pzopt-glass-patterns");
         t.setDaemon(true);
         t.start();
      }
      if (live.isEmpty() || Gpu.failed) {
         return;
      }
      long t0 = System.nanoTime();
      Frame f = FRAMES[frameIndex & 15];
      if (f == null) {
         f = FRAMES[frameIndex & 15] = new Frame();
      }
      frameIndex++;
      f.n = 0;
      f.uploads.clear();
      f.top = 0;
      f.view.capture(playerIndex);
      zombie.iso.PlayerCamera cam = IsoCamera.cameras[playerIndex];
      // the chunk textures' own sub-pixel shift this frame (GrassTrails.groundPointSampled): the shards move with the walls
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
      Sky.update(-1F);
      for (int i = 0; i < 3; i++) {
         f.sun[i] = (float)Sky.sun[i];
      }
      int shards = 0;
      for (int i = 0; i < live.size(); i++) {
         Burst b = live.get(i);
         if (!b.uploaded) {
            b.uploaded = true;
            f.uploads.add(b);
         }
         IsoGridSquare sq = cell == null ? null : cell.getGridSquare(b.ox, b.oy, b.z);
         if (sq == null || b.z > IsoCamera.frameState.camCharacterZ && FBORenderCutaways.getInstance().pzoptSquareHidden(playerIndex, sq)) {
            continue; // unloaded, or its floor is cut away
         }
         if (b.lightAge < 0 || IsoPlayer.numPlayers > 1 || ++b.lightAge >= 8) { // the light of 25 squares, every 8th frame
            light(b, playerIndex);
            if (b.door) {
               doorLight(b, playerIndex);
            }
            b.lightAge = b.lightAge < 0 ? b.slot & 7 : 0;
         }
         int o = b.slot * BURST_TEXELS * 4;
         f.data[o] = b.ox - f.view.ox;
         f.data[o + 1] = b.oy - f.view.oy;
         f.data[o + 2] = b.z;
         f.data[o + 3] = (float)b.age;
         f.data[o + 4] = b.gx;
         f.data[o + 5] = b.gy;
         f.data[o + 6] = b.north ? 0F : 1F;
         f.data[o + 7] = 0F;
         System.arraycopy(b.light, 0, f.data, o + 8, b.light.length);
         f.first[f.n] = b.slot * SLOT_VERTS;
         f.count[f.n] = b.verts;
         f.n++;
         f.top = Math.max(f.top, b.slot + 1);
         shards += b.shards;
      }
      drawnShards = shards;
      if (f.n > 0 || !f.uploads.isEmpty()) {
         String sec = section;
         GpuSections.begin(sec);
         SpriteRenderer.instance.drawGeneric(f);
         GpuSections.end(sec);
      }
      frameNs += System.nanoTime() - t0;
   }

   /** Bursts and shards alive (the rig). */
   static int alive() {
      int n = 0;
      for (Burst b : live) {
         n += b.shards;
      }
      return n;
   }

   static int aliveBursts() {
      return live.size();
   }

   public static String stats() {
      return String.format(Locale.ROOT, "glass shatter: %d windows, %d shards, %d off screen, %d cut short by the cap, %d gone before they flew, made in %.0f us a window (worst %.0f)",
         bursts, shardsMade, skippedOff, evicted, dropped, bursts == 0 ? 0.0 : spawnNs / 1e3 / bursts, spawnMaxNs / 1e3);
   }

   static final class Frame extends TextureDraw.GenericDrawer {
      final Ssr.View view = new Ssr.View();
      final float[] data = new float[SLOTS * BURST_TEXELS * 4];
      final int[] first = new int[SLOTS], count = new int[SLOTS];
      final ArrayList<Burst> uploads = new ArrayList<>();
      final float[] sun = new float[3];
      float jx, jy, jd;
      int n, top;

      @Override
      public void render() {
         Gpu.draw(this);
      }
   }

   // ------------------------------------------------------------------------------------------------ GPU (render thread)

   static final class Gpu {
      static volatile boolean failed;
      private static boolean ready;
      private static int program, vao, vbo, shardBuf, shardTex, burstBuf, burstTex;
      private static int uMapA, uMapB, uVp, uSun;
      private static final int[] VPI = new int[4];
      private static final float[] VP = new float[4], MAP = new float[6];
      private static long vpKey = Long.MIN_VALUE;
      private static FloatBuffer up;

      private static boolean init() {
         if (ready || failed) {
            return ready;
         }
         try {
            if (CoreGl.legacyMac()) {
               throw new IllegalStateException("needs OpenGL 3.3");
            }
            program = Shaders.program("glass shatter", VERT, FRAG);
            if (program == 0) {
               throw new IllegalStateException("the program did not link");
            }
            GL20.glUseProgram(program);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "uShards"), 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "uBursts"), 1);
            uMapA = GL20.glGetUniformLocation(program, "uMapA");
            uMapB = GL20.glGetUniformLocation(program, "uMapB");
            uVp = GL20.glGetUniformLocation(program, "uVp");
            uSun = GL20.glGetUniformLocation(program, "uSun");
            GL20.glUseProgram(0);
            vbo = GL15.glGenBuffers();
            vao = GL30.glGenVertexArrays();
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, (long)SLOTS * SLOT_VERTS * 16L, GL15.GL_DYNAMIC_DRAW);
            GL20.glEnableVertexAttribArray(0);
            GL20.glVertexAttribPointer(0, 4, GL11.GL_FLOAT, false, 16, 0L);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            shardBuf = GL15.glGenBuffers();
            shardTex = bufferTexture(shardBuf, (long)SLOTS * SHARDS * SHARD_TEXELS * 16L);
            burstBuf = GL15.glGenBuffers();
            burstTex = bufferTexture(burstBuf, (long)SLOTS * BURST_TEXELS * 16L);
            up = BufferUtils.createFloatBuffer(Math.max(SHARDS * SHARD_TEXELS * 4, Math.max(SLOT_VERTS * 4, SLOTS * BURST_TEXELS * 4)));
            ready = true;
            Log.info("glass shatter: program linked, " + SLOTS + " windows of " + SHARDS + " shards, " + (SLOTS * (SLOT_VERTS * 16L + SHARDS * SHARD_TEXELS * 16L) >> 10) + " KB");
         } catch (Throwable t) {
            failed = true;
            Log.warn("glass shatter: off: " + t);
         }
         return ready;
      }

      private static int bufferTexture(int buf, long bytes) {
         GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, buf);
         GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, bytes, GL15.GL_DYNAMIC_DRAW);
         int t = GL11.glGenTextures();
         GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, t);
         GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, buf);
         GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
         GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
         return t;
      }

      private static void put(int target, int buf, long offset, float[] data, int floats) {
         up.clear();
         up.put(data, 0, floats).flip();
         GL15.glBindBuffer(target, buf);
         GL15.glBufferSubData(target, offset, up);
         GL15.glBindBuffer(target, 0);
      }

      static void draw(Frame f) {
         if (!init()) {
            return;
         }
         for (int i = 0; i < f.uploads.size(); i++) {
            Burst b = f.uploads.get(i);
            put(GL15.GL_ARRAY_BUFFER, vbo, (long)b.slot * SLOT_VERTS * 16L, b.vertData, b.vertData.length);
            put(GL31.GL_TEXTURE_BUFFER, shardBuf, (long)b.slot * SHARDS * SHARD_TEXELS * 16L, b.shardData, b.shardData.length);
            b.vertData = null;
            b.shardData = null;
         }
         if (f.n > 0) {
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, burstBuf);
            GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, (long)SLOTS * BURST_TEXELS * 16L, GL15.GL_DYNAMIC_DRAW); // a new store: last frame's may still be read
            GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
            put(GL31.GL_TEXTURE_BUFFER, burstBuf, 0L, f.data, f.top * BURST_TEXELS * 4);
            // (no glGet a frame on the render thread: NVIDIA's threaded driver syncs on it)
            long key = ((long)Core.getInstance().getOffscreenWidth(0) << 32 | Core.getInstance().getOffscreenHeight(0)) * 31L
               + Float.floatToIntBits(RenderScale.scaleX()) * 7L + Float.floatToIntBits(RenderScale.scaleY()) + IsoPlayer.numPlayers * 1013L;
            if (key != vpKey || IsoPlayer.numPlayers > 1) {
               vpKey = key;
               GL11.glGetIntegerv(GL11.GL_VIEWPORT, VPI);
               for (int i = 0; i < 4; i++) {
                  VP[i] = VPI[i];
               }
            }
            f.view.mapping(VP, MAP);
            MAP[1] -= f.jx - f.jy;
            MAP[3] -= f.jx + f.jy;
            MAP[5] -= f.jd;
            GL20.glUseProgram(program);
            GL20.glUniform4f(uMapA, MAP[0], MAP[1], MAP[2], MAP[3]);
            GL20.glUniform4f(uMapB, MAP[4], MAP[5], 0F, 0F);
            GL20.glUniform4f(uVp, VP[0], VP[1], VP[2], VP[3]);
            GL20.glUniform3f(uSun, f.sun[0], f.sun[1], f.sun[2]);
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, burstTex);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, shardTex);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_STENCIL_TEST);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glColorMask(true, true, true, false);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA); // the colour comes multiplied by its alpha, the glints added
            GL30.glBindVertexArray(vao);
            if (f.n == 1) {
               GL11.glDrawArrays(GL11.GL_TRIANGLES, f.first[0], f.count[0]);
            } else {
               GL14.glMultiDrawArrays(GL11.GL_TRIANGLES, f.n == SLOTS ? f.first : java.util.Arrays.copyOf(f.first, f.n), f.n == SLOTS ? f.count : java.util.Arrays.copyOf(f.count, f.n));
            }
            GL30.glBindVertexArray(0);
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
            GL20.glUseProgram(0);
            GL11.glColorMask(true, true, true, true);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
         }
         // back to the sprite renderer's state
         GL11.glEnable(GL11.GL_BLEND);
         GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
         GLStateRenderThread.restore();
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         SpriteRenderer.ringBuffer.restoreVbos = true;
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      }
   }

   static final String VERT = String.join("\n",
      "#version 330",
      "layout(location = 0) in vec4 aV;", // the corner in the shard's own plane (squares), its distance from the rim, the shard
      "uniform samplerBuffer uShards;", // each shard's header and the pieces of its flight (GlassShards)
      "uniform samplerBuffer uBursts;", // each window's place, age and the light of the squares round it
      "uniform vec4 uMapA;",
      "uniform vec4 uMapB;",
      "uniform vec4 uVp;",
      "out vec3 vN;",
      "out vec4 vLight;", // the square's light, under the sky
      "out vec3 vE;", // distance from the rim, alpha, tint
      "vec3 turn(vec4 q, vec3 v) { vec3 t = 2.0 * cross(q.xyz, v); return v + q.w * t + cross(q.xyz, t); }",
      "void main() {",
      "   int s = int(aV.w + 0.5) * " + SHARD_TEXELS + ";",
      "   vec4 h0 = texelFetch(uShards, s), h1 = texelFetch(uShards, s + 1);",
      "   int b = int(h0.x + 0.5) * " + BURST_TEXELS + ";",
      "   vec4 b0 = texelFetch(uBursts, b), b1 = texelFetch(uBursts, b + 1);",
      "   float t = b0.w;",
      "   float a = 1.0 - smoothstep(h0.z, h0.z + h0.w, t);",
      "   vE = vec3(aV.z, a, h1.y);",
      "   if (a <= 0.0) { gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vN = vec3(0.0, 0.0, 1.0); vLight = vec4(0.0); return; }",
      "   int n = int(h1.x + 0.5), p = s + 2;",
      "   vec4 s0 = texelFetch(uShards, p);",
      "   for (int i = 1; i < n; i++) {",
      "      vec4 c = texelFetch(uShards, s + 2 + i * 4);",
      "      if (t < c.w) break;",
      "      s0 = c; p = s + 2 + i * 4;",
      "   }",
      "   vec4 s1 = texelFetch(uShards, p + 1), q = texelFetch(uShards, p + 2), w = texelFetch(uShards, p + 3);",
      "   float d = max(0.0, t - s0.w);",
      "   vec3 pos;",
      "   if (s1.w >= 0.0) { d = min(d, 1.0 / max(s1.w, 1e-4)); pos = s0.xyz + s1.xyz * (d - 0.5 * s1.w * d * d); }",
      "   else pos = s0.xyz + s1.xyz * d - vec3(0.0, 0.0, " + (GlassShards.G * 0.5F) + " * d * d);",
      "   float om = length(w.xyz);",
      "   vec3 v = turn(q, vec3(aV.xy, 0.0)), nn = turn(q, vec3(0.0, 0.0, 1.0));",
      "   if (om > 1e-5) { float ha = 0.5 * om * d; vec4 r = vec4(w.xyz / om * sin(ha), cos(ha)); v = turn(r, v); nn = turn(r, nn); }",
      "   vec3 g = pos + v;",
      // the light of the square it is over
      "   ivec2 cell = clamp(ivec2(floor(pos.xy)) - ivec2(floor(b1.xy + 0.5)), ivec2(0), ivec2(" + (GRID - 1) + "));",
      "   vLight = texelFetch(uBursts, b + 2 + cell.y * " + GRID + " + cell.x);",
      "   vN = nn;",
      // squares -> screen and depth: u = x - y, v = x + y - 6 levels, depth along x + y + 2 levels
      "   float x = g.x + b0.x, y = g.y + b0.y, l = g.z / " + GlassShards.LEVEL + " + b0.z;",
      "   vec2 px = vec2((x - y - uMapA.y) / uMapA.x, (x + y - 6.0 * l - uMapA.w) / uMapA.z);",
      "   float dep = (x + y + 2.0 * l + 0.03 - uMapB.y) / uMapB.x;",
      "   gl_Position = vec4((px - uVp.xy) / uVp.zw * 2.0 - 1.0, dep * 2.0 - 1.0, 1.0);",
      "}");

   static final String FRAG = String.join("\n",
      "#version 330",
      "in vec3 vN;",
      "in vec4 vLight;",
      "in vec3 vE;",
      "uniform vec3 uSun;", // towards the sun (x east, y south, z up)
      "out vec4 fragColor;",
      "const vec3 V = vec3(0.6123724, 0.6123724, 0.5);", // towards the camera
      "void main() {",
      "   vec3 n = normalize(vN);",
      "   float nv = dot(n, V);",
      "   if (nv < 0.0) { n = -n; nv = -nv; }",
      "   float fres = 0.04 + 0.96 * pow(1.0 - nv, 5.0);",
      // what the pane mirrors: bright above, the ground's shade below
      "   vec3 r = 2.0 * nv * n - V;",
      "   float sky = smoothstep(-0.25, 0.75, r.z);",
      // the broken edge shows the glass's thickness: a pale green line about a pixel wide
      "   float edge = 1.0 - smoothstep(0.6, 1.6, vE.x / max(fwidth(vE.x), 1e-6));",
      "   vec3 tint = mix(vec3(0.50, 0.62, 0.64), vec3(0.62, 0.72, 0.72), vE.z);",
      "   float a = 0.22 + 0.12 * vE.z + 0.40 * fres;",
      "   vec3 c = tint * (0.55 + 0.75 * sky);",
      "   float rim = edge * (0.25 + 0.75 * sky * sky) * (0.6 + 0.4 * vE.z);", // it catches the light from above, dark sides stay dark
      "   c = mix(c, vec3(0.80, 0.95, 0.90), rim * 0.8);",
      "   a = mix(a, 0.58, rim);",
      "   vec3 light = vLight.rgb;",
      // the sun on it: a flash while it turns through the mirror angle
      "   float up = max(0.0, uSun.z);",
      "   vec3 h = normalize(uSun + V);",
      "   float g = up > 0.0 ? pow(abs(dot(n, h)), 90.0) * smoothstep(0.02, 0.2, up) * vLight.a : 0.0;",
      "   float lamp = pow(max(0.0, r.z), 24.0) * (1.0 - vLight.a) * 0.6;", // indoors the lamp on the ceiling
      "   vec3 col = light * (c * a + vec3(1.0, 0.97, 0.9) * g * 1.1 + vec3(1.0, 0.96, 0.88) * lamp);",
      "   fragColor = vec4(col, a) * vE.y;",
      "}");
}
