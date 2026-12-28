package pzopt;

import java.util.ArrayList;
import java.util.List;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.IOpenGLState;
import zombie.core.opengl.Shader;
import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.sprite.IsoSprite;

/**
 * The per-frame translucent tile pass recorded per chunk (tileRecordParallel, docs/plan-louisville-120-structural.md
 * change A): each on-screen chunk's translucent objects of the level are one unit, recorded into its own
 * {@link DrawRecorder} and spliced into the frame's draw list in stock chunk order.
 *
 * <p>Phase A1 ({@code devTileRecordSerial}): every unit is recorded on the game thread, one after the other, so the
 * recorder / splice machinery can be checked against the stock pass ({@code devDrawListCheck}) and its overhead
 * measured before any worker records a unit. Phase A2 ({@code tileRecordParallel}): the units on the frame workers.
 */
public final class TileRecord {
   private TileRecord() {
   }

   public static final int DEFER_OBJECT = 0; // FBORenderCell.renderTranslucent(IsoObject) on the game thread
   public static final int DEFER_ITEMS = 1; // FBORenderCell.renderWorldInventoryObjects(square, renderSquare, false)
   public static final int DEFER_MASK = 2; // tileRecordWeather: WeatherFxMask's open door / objects / characters (DEFER_MASK + 0..2)

   private static final ArrayList<DrawRecorder> recorders = new ArrayList<>(); // every thread's recorder (reset after each pass)
   private static final ThreadLocal<DrawRecorder> threadRecorder = ThreadLocal.withInitial(() -> {
      DrawRecorder r = new DrawRecorder();
      synchronized (recorders) {
         recorders.add(r);
      }
      return r;
   });
   // per recorded unit of the pass: its recorder and its entry / event ranges there
   private static DrawRecorder[] unitRec = new DrawRecorder[64];
   private static int[] unitEntryFrom = new int[64], unitEntryTo = new int[64], unitEvFrom = new int[64], unitEvTo = new int[64];
   // f8-render1: each unit's first postRender entry in its recorder: a recorder's units are spliced in another order than
   // recorded (a level's floor units before its translucent ones, the weather parts last), and the splice's postRender
   // cursor must start at the unit's own entries, or a model's DrawModel entry missed the frame's postRender (its drawer
   // never released, left on the entry object for the next StartShader: devDrawListCheck "drawer" differences)
   private static int[] unitPostFrom = new int[64];
   private static boolean failed;
   private static int[] work = new int[64];
   private static final int UNIFORM_POOL = 512; // ShaderUniformSetter entries each recorder holds at a pass start (a tile-depth draw takes four)

   // dev counters, logged with the periodic FBORenderCell line
   static long passes, units, drawn, defers, conds, condsKept, checks, checkEntries, checkMismatches, recordNanos, spliceNanos, stockNanos;
   static long lightOrderDefers, checkLate; // tileRecordLightOrder: objects deferred to keep stock's light refresh order; devDrawListCheck: differences of draws on a native-late square
   private static int countLogged; // (gtw-record)
   private static int checkLogged, lateLogged;

   /**
    * tileRecordParallel was on at some point of this session (at boot, or switched on while the game runs: GtwLive). A
    * recorder's entries leave ShaderUniformSetter drawers on TextureDraw slot objects that a later start without uniforms must
    * drop (TextureDraw.StartShader); that clearing stays on for the session once a recorder may have run, also after the key
    * goes off again (it only drops a drawer a recorder left). Written by the game thread before any recording of the session;
    * the workers that record read it after FrameBatch's publication of their batch.
    */
   public static boolean everOn = Config.TILE_RECORD_PARALLEL;

   /**
    * tileRecordParallel changed while the game runs (GtwLive, game thread, between two frames: the pass reads the key per frame
    * in {@link #startFrame} and per level in {@link #active}, as the in-run A/B's halves do). Nothing recorded is kept across
    * frames: off, the next frame's translucent pass is the stock one; on, the next frame records from scratch.
    */
   static void keyChanged() {
      if (Config.TILE_RECORD_PARALLEL) {
         everOn = true;
      }
   }

   /** Whether this frame's translucent pass goes through the recorders. */
   public static boolean active() {
      return (Config.TILE_RECORD_PARALLEL || Config.DEV_TILE_RECORD_SERIAL) && !failed && Overrides.enabled() && GtAb.on(GtAb.TILE_RECORD)
         && (Config.TILE_RECORD_VISUALS || !Config.MIRRORS && !PixelLight.ACTIVE && !Sway.frameOn) && zombie.characters.IsoPlayer.numPlayers == 1;
   }

   /**
    * Whether a recording thread may draw {@code o} itself. Everything else is deferred to the game thread at its place
    * in the stream. A1 keeps the A2 rule so its counts and overhead are the real ones: plain tiles, windows, doors,
    * curtains and window frames, with no light-on overlay (the power check walks generators and rooms), no clock hands,
    * no roof seam joining (it draws the neighbour square's roof tile, often another chunk's unit) and no 3D model.
    */
   static boolean eligible(IsoObject o) {
      return deferReason(o) < 0;
   }

   private static boolean mirrorsOn, decalsOn; // this frame's tileRecordMirrors / tileRecordDecals

   /** tileRecordDecals: a plain, opaque, settled decal: only its square's light can change what it draws between the recording and the splice. */
   private static boolean guessable(DrawRecorder r, IsoObject o) {
      if (r == null || !decalsOn || !r.batchSim || o.getClass() != IsoObject.class || o.neverDoneAlpha) {
         return false;
      }
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      if (o.getAlpha(p) != 1.0F || o.getTargetAlpha(p) != 1.0F || o.square.getPlayerCutawayFlag(p, 0L) != 0) {
         return false; // (a cut-away square: its alpha rule asks isCanSee, the square's light refresh)
      }
      zombie.core.properties.PropertyContainer props = o.sprite.getProperties();
      if (props.has(IsoFlagType.transparentFloor) ? !floorsOn : o.sprite.solidfloor || guessSquare(o, p).getLightInfo(p) == null) {
         return false;
      }
      r.wantGuess = true;
      return true;
   }

   /** The square whose light FBORenderCell.renderMinusFloor_NotDoorOrWall draws {@code o} with. */
   private static IsoGridSquare guessSquare(IsoObject o, int p) {
      if (zombie.iso.fboRenderChunk.FBORenderCutaways.getInstance().isForceRenderSquare(p, o.square)) {
         IsoGridSquare below = zombie.iso.IsoWorld.instance.currentCell.getGridSquare(o.square.x, o.square.y, o.square.z - 1);
         if (below != null) {
            return below;
         }
      }
      return o.square;
   }

   /** FBORenderCell.sanitizeLightInfo on a recording thread: the copy the object being drawn is recorded with, else {@code live}. */
   public static zombie.core.textures.ColorInfo light(IsoGridSquare sq, zombie.core.textures.ColorInfo live) {
      DrawRecorder r = DrawRecorder.current();
      return r != null && r.guess != null && !r.guess.floor && r.guess.sq == sq ? r.guess.light : live;
   }

   /** FBORenderCell.renderFloor on a recording thread: the same for a corner light. */
   public static int vertLight(IsoGridSquare sq, int corner, int live) {
      DrawRecorder r = DrawRecorder.current();
      return r != null && r.guess != null && r.guess.floor && r.guess.sq == sq ? r.guess.vert[corner] : live;
   }

   /** FBORenderCell.renderTranslucent(IsoObject), after the object drew. */
   public static void endObject() {
      DrawRecorder r = DrawRecorder.current();
      if (r != null) {
         r.endObject();
      }
   }

   private static boolean modelsOn; // this frame's translucent units may draw 3D sprite models (tileRecordModels, GtAb)

   /**
    * tileRecordModels (f8-render1): a static 3D sprite model (a door) a recording thread may draw: its model and texture
    * loaded and ready (nothing loads or creates), no animation (player or palette frame), no render effects, no highlight or
    * outline. IsoObjectModelDrawer's pools are locked and it reads the recorder's render mode (override); IsoObject.renderModel
    * scales a copy of the light on a recording thread.
    */
   static boolean modelRecordable(IsoObject o) {
      zombie.iso.SpriteModel sm = o.getSpriteModel();
      if (sm == null || sm.getTextureName() != null) {
         modelWhy[0]++;
         return false;
      }
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      if (o.isHighlighted(p) || o.isOutlineHighlight(p) || o.getObjectRenderEffectsToApply() != null) {
         modelWhy[1]++;
         return false;
      }
      zombie.scripting.objects.ModelScript ms = zombie.scripting.ScriptManager.instance.getModelScript(sm.modelScriptName);
      if (ms == null || ms.getModelManagerKey() == null) {
         modelWhy[2]++;
         return false;
      }
      zombie.core.skinnedmodel.model.Model m = zombie.core.skinnedmodel.ModelManager.instance.tryGetLoadedModel(ms.getModelManagerKey(), false);
      if (m == null || m.isFailure() || !m.isReady() || m.mesh == null || !m.mesh.isReady() || m.tex != null && !m.tex.isReady()) {
         modelWhy[3]++;
         return false;
      }
      if (zombie.core.skinnedmodel.model.IsoObjectAnimations.getInstance().getAnimationPlayer(o) != null) {
         modelWhy[4]++;
         return false;
      }
      return true;
   }

   static final long[] modelWhy = new long[5]; // dev: why a model stayed on the game thread (texture name, highlight / effects, script, not loaded, animating); racy counts

   static final String[] REASONS = {"deferAll", "class", "noSprite", "lightOn", "roof", "model", "clock", "floorPath", "wallPath", "fascia", "attached", "cold", "mirror", "seam", "lightOrder", "water"};

   static final java.util.concurrent.atomic.AtomicLongArray reasons = new java.util.concurrent.atomic.AtomicLongArray(REASONS.length);
   /**
    * The dev census of deferred objects by class and reason (instrumented runs). f8-render1: counted per class without
    * building a key string per deferred object (the census allocated a string per defer on every bench run: ~80 a frame
    * with both recorders on, more ZGC work in the measured frames); the strings are made when the line is written.
    */
   static final class Census {
      final String prefix;
      final String[] reasons;
      private final java.util.concurrent.ConcurrentHashMap<Class<?>, java.util.concurrent.atomic.LongAdder[]> map = new java.util.concurrent.ConcurrentHashMap<>();

      Census(String prefix, String[] reasons) {
         this.prefix = prefix;
         this.reasons = reasons;
      }

      void add(Class<?> c, int why) {
         java.util.concurrent.atomic.LongAdder[] a = this.map.get(c);
         if (a == null) {
            a = this.map.computeIfAbsent(c, k -> {
               java.util.concurrent.atomic.LongAdder[] x = new java.util.concurrent.atomic.LongAdder[this.reasons.length];
               for (int i = 0; i < x.length; i++) {
                  x[i] = new java.util.concurrent.atomic.LongAdder();
               }
               return x;
            });
         }
         a[why].increment();
      }

      void into(java.util.Map<String, java.util.concurrent.atomic.LongAdder> out) {
         for (java.util.Map.Entry<Class<?>, java.util.concurrent.atomic.LongAdder[]> e : this.map.entrySet()) {
            for (int i = 0; i < this.reasons.length; i++) {
               if (e.getValue()[i].sum() > 0) {
                  out.put(this.prefix + e.getKey().getSimpleName() + ":" + this.reasons[i], e.getValue()[i]);
               }
            }
         }
      }
   }

   static final Census tileCensus = new Census("", REASONS);

   /** The census as "[bake:[floor:]]Class:reason" -> count (made when a line is written). */
   static java.util.Map<String, java.util.concurrent.atomic.LongAdder> deferClasses() {
      java.util.Map<String, java.util.concurrent.atomic.LongAdder> m = new java.util.HashMap<>();
      tileCensus.into(m);
      BakeRecord.floorCensus.into(m);
      BakeRecord.objectCensus.into(m);
      return m;
   }

   /**
    * -1 when a recording thread may draw {@code o}, else the index of the first reason it may not (REASONS). The rule
    * keeps the workers on the path that was audited for them: a plain tile through renderMinusFloor_NotDoorOrWall ->
    * IsoObject.render -> IsoSprite's tile-depth draw, with its overlay and attached sprites. Off it: other classes
    * (windows / doors / light switches / appliances), the floor and the door / wall paths (IsoGridSquare's wall lighting,
    * not made thread-safe), light-on overlays (the power check walks generators and rooms), roof seam joins (they draw
    * the neighbour square's roof tile, often another unit's; a roof sprite's lazy init runs on the game thread first),
    * 3D sprite models, clocks (they swap their shared sprite's texture while drawing), fascia (cutaway building
    * queries) and children / wall blood splats.
    */
   // devDrawListCheck (gtw-record): recorded draws of a sprite instance that was still fading when read (the recorder only
   // takes converged ones; the street-lamp alpha difference of the drive)
   static long unconverged;
   private static int unconvergedLogged;

   private static int alphaWritesLogged;
   static long lampAlphaWrites;

   /** IsoObject.setAlpha while recorders run (devDrawListCheck): a light-on-sprite object's alpha changing, and by whom. */
   public static void alphaWrite(IsoObject o, float before, float after) {
      if (o.sprite == null || Math.abs(before - after) < 0.001F || !o.sprite.getProperties().has(IsoFlagType.HasLightOnSprite)) {
         return;
      }
      lampAlphaWrites++;
      if (alphaWritesLogged++ < 30) {
         DrawRecorder r = DrawRecorder.current();
         String who = r == null ? Thread.currentThread().getName() : (r.bakeUnit ? "bake recorder" : "tile recorder") + " unit " + r.unitWx + "," + r.unitWy;
         Log.info("tile record: lamp alpha " + before + " -> " + after + " " + o.sprite.name + " at " + o.square + " (chunk "
            + (o.square == null || o.square.chunk == null ? "?" : o.square.chunk.wx + "," + o.square.chunk.wy) + ") by " + who + " via "
            + StackWalker.getInstance().walk(f -> f.skip(2).limit(7).map(x -> x.getClassName().substring(x.getClassName().lastIndexOf('.') + 1) + "." + x.getMethodName())
               .collect(java.util.stream.Collectors.joining(" < "))));
      }
   }

   public static void unconvergedAlpha(zombie.iso.sprite.IsoSpriteInstance inst, IsoObject obj) {
      unconverged++;
      if (unconvergedLogged++ < 12) {
         zombie.iso.sprite.IsoSprite sp = inst.getParentSprite();
         Log.info("tile record: a recorded draw read a fading sprite instance: " + (sp == null ? "?" : sp.name) + " alpha=" + inst.alpha + " target="
            + inst.targetAlpha + " shared def=" + (sp != null && sp.def == inst) + " obj=" + (obj == null ? "null" : obj.getClass().getSimpleName() + " "
            + (obj.sprite == null ? "-" : obj.sprite.name) + " at " + obj.square) + " via " + StackWalker.getInstance().walk(f -> f.skip(2).limit(7)
               .map(x -> x.getClassName().substring(x.getClassName().lastIndexOf('.') + 1) + "." + x.getMethodName())
               .collect(java.util.stream.Collectors.joining(" < "))));
      }
   }

   static int deferReason(IsoObject o) {
      return deferReason(o, false);
   }

   /**
    * {@code bake}: bakeRecordParallel's object pass. A bake draws a roof tile's joined neighbour (FBORenderCell's
    * renderJoinedRoofTile: another chunk's or level's object, its render info recomputed) only where the tile can have a
    * seam (a chunk edge, a level-below join): only those roof tiles stay on the game thread there.
    */
   static int deferReason(IsoObject o, boolean bake) {
      if (Config.DEV_TILE_RECORD_DEFER_ALL) {
         return 0;
      }
      DrawRecorder rec = bake ? null : DrawRecorder.current();
      if (rec != null) {
         rec.wantCapture = false;
         rec.wantGuess = false;
      }
      if (LiquidGlass.capturable(o)) {
         return 12; // liquidGlass takes a window's quad as it draws (game-thread state)
      }
      if (Config.MIRRORS && Mirrors.capturable(o)) {
         if (rec == null || !mirrorsOn || !rec.batchSim) {
            return 12; // mirrors capture a window / mirror / reflective prop's quad as it draws (game-thread state)
         }
         rec.wantCapture = true; // tileRecordMirrors: recorded, its quads go to the mirrors at the splice
      }
      if (o.square != null && !o.square.pzoptWaterReady()) {
         return 15; // (gtw-record) the square's water geometry is not made yet (IsoGridSquare.getWater's lazy init, single-threaded): the game thread draws it
      }
      if (!bake && RealTrees.recordable(o)) {
         return -1; // realBushes and the like: a model, none of its pictures are drawn; it asks for its square's light itself (wild flowers count as floor decals: they were all sent back by the next rule)
      }
      if (!bake && o.sprite != null && FloorDecals.onFloor(o.sprite) && decalLightUnread(o) && !guessable(rec, o)) {
         return 14; // (gtw-record) a floor decal reads its square's light unrefreshed (getLightInfo): a square not read in this pass may be refreshed before it in stock order by a draw this recording does not see (another unit's, a deferred one's at the splice)
      }
      if (!(rec != null && rec.wantGuess) && lightTainted(o)) { // (tileRecordDecals: the splice compares the light itself)
         return 14; // tileRecordLightOrder: an object deferred before it in its unit may refresh its square's light at the splice (gtw-record: a bake unit's too)
      }
      if (!bake && floorsOn && o.sprite != null && o.sprite.getProperties().has(IsoFlagType.transparentFloor)) {
         // tileRecordFloors (f8-render1): a transparent floor goes FBORenderCell.renderFloor's way; bakeRecordParallel made
         // that path per thread (floor shapers, seam fix, offsets), so the same rule as a bake's floors decides
         return BakeRecord.floorReason(o) < 0 ? -1 : 7;
      }
      Class<?> c = o.getClass();
      boolean window = c == zombie.iso.objects.IsoWindow.class;
      boolean door = c == zombie.iso.objects.IsoDoor.class;
      if (c != IsoObject.class && c != zombie.iso.objects.IsoLightSwitch.class && !window && !door) {
         return 1;
      }
      if (door && (((zombie.iso.objects.IsoDoor)o).HasCurtains() != null || o.getProperties() != null && o.getProperties().has(zombie.core.properties.IsoPropertyType.DOUBLE_DOOR))) {
         return 1; // a curtained door draws through IsoDoor's static colour scratch; a double door asks its master half (maybe another unit's) for its model
      }
      IsoSprite s = o.sprite;
      if (s == null || o.square == null) {
         return 2;
      }
      if (bake && seamWall(o)) {
         return 13; // FBORenderCell.renderSeamFix2_Wall's seam tile: TileSeamModifier.setupWallDepth reads IsoSprite.seamFix2, the game thread's
      }
      zombie.core.properties.PropertyContainer props = s.getProperties();
      if (props.has(IsoFlagType.HasLightOnSprite)
         && (c != zombie.iso.objects.IsoLightSwitch.class || o.getOnOverlay() == null
            && (!bake && lightUnread(o) ? ((zombie.iso.objects.IsoLightSwitch)o).pzoptOverlayIfSeen() : o.shouldShowOnOverlay()))) {
         // (tileRecordLightOrder: shouldShowOnOverlay reads IsoGridSquare.isSeen, the square's lazy light refresh; stock runs
         // it after the switch's draw, in hasAnimatedAttachments: asked here first, it rewrote the light the switch and every
         // object of the square drawn after it read. On a square not read in this lighting pass the switch is asked only the
         // power part: a switch that could show its overlay is deferred, one that cannot is recorded and its own stock code
         // refreshes the square after its draw, as in stock.)
         // a plain object's power check walks containers and fuel pipes; a light switch's own check reads its memo and
         // the squares around (IsoLightSwitch override), but its "on" overlay instance comes from the shared sprite pool,
         // made on the game thread first (once)
         return 3;
      }
      if (!s.pzoptRoofKnown() || s.getRoofProperties() != null && (!bake || zombie.iso.fboRenderChunk.FBORenderCell.pzoptRoofJoinPossible(o.square, s)
         || BakeRecord.roofJoinTarget(o.square))) {
         return 4; // (bake: a tile that may draw a neighbour's joined, or be drawn joined by one, on the game thread at its splice)
      }
      boolean model = o.getSpriteModel() != null;
      if (model && (bake || !modelsOn || !modelRecordable(o))) {
         return 5;
      }
      if (s.name != null && zombie.scripting.ScriptManager.instance.getClockScript(s.name) != null) {
         return 6;
      }
      if (props.has(IsoFlagType.transparentFloor) || s.solidfloor) {
         return 7;
      }
      zombie.iso.SpriteDetails.IsoObjectType t = s.getTileType();
      boolean wallPath = s.cutN || s.cutW || t == zombie.iso.SpriteDetails.IsoObjectType.doorFrW || t == zombie.iso.SpriteDetails.IsoObjectType.doorFrN
         || t == zombie.iso.SpriteDetails.IsoObjectType.doorW || t == zombie.iso.SpriteDetails.IsoObjectType.doorN || o.getType() == zombie.iso.SpriteDetails.IsoObjectType.doorFrW
         || o.getType() == zombie.iso.SpriteDetails.IsoObjectType.doorFrN;
      if (wallPath && !Config.TILE_RECORD_WALLS) {
         return 8;
      }
      if (!door && (t == zombie.iso.SpriteDetails.IsoObjectType.doorW || t == zombie.iso.SpriteDetails.IsoObjectType.doorN)) {
         return 8; // a door tile that is not an IsoDoor (IsoThumpable / plain): keep it off the workers
      }
      if (o.isFascia()) {
         return 9;
      }
      if (o.pzoptHasChildrenOrSplats()) {
         return 10;
      }
      if (!o.pzoptSpritesWarm() && !(model && s.def != null)) {
         return 11; // (tileRecordModels: a recordable model draws no sprite, so its sprites need not be warm)
      }
      return -1;
   }

   /**
    * bakeRecordParallel: an object whose wall draw may add a seam tile (FBORenderCell.renderSeamFix2_Wall's conditions: a
    * north / west wall or window on the chunk's east / south edge with a wall, window frame or door wall on the next square;
    * the tileset exclusions left out, so a few more stay than need to).
    */
   static boolean seamWall(IsoObject o) {
      zombie.iso.IsoGridSquare sq = o.square;
      boolean ex = Math.floorMod(sq.x, 8) == 7, ey = Math.floorMod(sq.y, 8) == 7;
      if (!ex && !ey) {
         return false;
      }
      zombie.core.properties.PropertyContainer p = o.sprite.getProperties();
      if (p.has(IsoFlagType.HoppableN) || p.has(IsoFlagType.HoppableW)) {
         return false;
      }
      boolean nw = p.has(IsoFlagType.WallNW);
      if (ey && (nw || p.has(IsoFlagType.WallW) || p.has(IsoFlagType.WindowW))) {
         zombie.iso.IsoGridSquare s = sq.getAdjacentSquare(zombie.iso.IsoDirections.S);
         if (s != null && ((s.getWallType() & 4) != 0 || s.getWindowFrame(zombie.iso.objects.GridSquareEdgeFacingDirection.EAST_WEST) != null
            || s.has(IsoFlagType.DoorWallW))) {
            return true;
         }
      }
      if (ex && (nw || p.has(IsoFlagType.WallN) || p.has(IsoFlagType.WindowN))) {
         zombie.iso.IsoGridSquare e = sq.getAdjacentSquare(zombie.iso.IsoDirections.E);
         if (e != null && ((e.getWallType() & 1) != 0 || e.getWindowFrame(zombie.iso.objects.GridSquareEdgeFacingDirection.NORTH_SOUTH) != null
            || e.has(IsoFlagType.DoorWallN))) {
            return true;
         }
      }
      return false;
   }

   /**
    * tileRecordLightOrder (f8-twofix, 2026-10-14). A translucent draw reads its square's cached light (getLightInfo: the
    * JNILighting's ColorInfo by reference; getVertLight: its cached corners); the lazy refresh (JNILighting.update, the
    * first light read of the square in a lighting pass, by whatever code asks first) rewrites it in place. A unit runs its
    * objects' stock code in stock order, so the refreshes that code makes come at stock's place for the draws after them,
    * except two: the defer rule's own light question ({@code shouldShowOnOverlay} of a light switch, before its draw where
    * stock asks after it), and a deferred object's stock code, which refreshes at the splice, after the unit's later draws
    * read the square on the worker. So: a light switch on a square the pass has not read is deferred without asking
    * ({@link #lightUnread}), and once an object on such a square is deferred, the unit's later objects on that square are
    * deferred too ({@link #lightTainted}): they draw at the splice after it, as in stock. (Not narrowed to the chunk levels
    * getChunkDirty marks: asked at the unit start it said clean for units whose lamps then refreshed to new values,
    * twofix-lo-on2 / on3.)
    */
   static boolean lightUnread(IsoObject o) {
      if (!Config.TILE_RECORD_LIGHT_ORDER) {
         return false;
      }
      DrawRecorder r = DrawRecorder.current();
      return r != null && !r.bakeUnit && stale(o.square, zombie.iso.IsoCamera.frameState.playerIndex);
   }

   /**
    * (gtw-record, 2026-12-04) A floor decal (floorDecalsPerFrame: drawn per frame on a square with puddles) takes its colour from
    * its square's cached light (FBORenderCell.sanitizeLightInfo: getLightInfo, no refresh; the level below's on a force-render
    * square), the ColorInfo the square's lazy refresh rewrites in place. Read before that square's refresh in this lighting
    * pass, the value is the last pass's; stock may have refreshed it earlier in its order through a draw the recording does
    * not see in time (a deferred object of an earlier unit run at the splice, another unit's neighbour read). The spin check
    * showed one such decal drawn black where stock drew it grey (3 runs in 3 without the light trace). Deferred, it draws at
    * the splice at its stock place.
    */
   static boolean decalLightUnread(IsoObject o) {
      if (!Config.TILE_RECORD_LIGHT_ORDER) {
         return false;
      }
      DrawRecorder r = DrawRecorder.current();
      if (r == null || r.bakeUnit) {
         return false;
      }
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      IsoGridSquare sq = o.square;
      if (stale(sq, p)) {
         return true;
      }
      IsoGridSquare below = sq.z > 0 ? zombie.iso.IsoWorld.instance.currentCell.getGridSquare(sq.x, sq.y, sq.z - 1) : null;
      return below != null && stale(below, p);
   }

   static boolean lightTainted(IsoObject o) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null || r.taintN == 0 || !r.bakeUnit && !Config.TILE_RECORD_LIGHT_ORDER) {
         return false;
      }
      for (int i = 0; i < r.taintN; i++) {
         if (r.taint[i] == o.square) {
            r.lightOrder++;
            if (r.bakeUnit) {
               BakeRecord.taintDefers++; // (racy count, dev only)
            }
            return true;
         }
      }
      return false;
   }

   /**
    * A deferred object (or a square's deferred items) whose square the pass has not read: the unit's later objects on it follow it.
    * gtw-record (2026-12-04): a bake unit's too (bakeRecordParallel; devBakeRecordCheck's re-run read the light a deferred
    * object's stock code refreshed where the recording had drawn the square's later objects with the old one).
    */
   static void taint(DrawRecorder r, IsoGridSquare sq) {
      if (!r.bakeUnit && !Config.TILE_RECORD_LIGHT_ORDER || sq == null || !stale(sq, zombie.iso.IsoCamera.frameState.playerIndex)) {
         return;
      }
      for (int i = 0; i < r.taintN; i++) {
         if (r.taint[i] == sq) {
            return;
         }
      }
      if (r.taintN == r.taint.length) {
         r.taint = java.util.Arrays.copyOf(r.taint, r.taintN * 2);
      }
      r.taint[r.taintN++] = sq;
   }

   private static boolean stale(IsoGridSquare sq, int p) {
      return sq != null && sq.lighting[p] instanceof zombie.iso.LightingJNI.JNILighting jl && jl.pzoptStaleSync();
   }


   /** FBORenderCell.renderTranslucent(IsoObject): true when the calling thread records and {@code o} is deferred instead. */
   public static boolean deferObject(IsoObject o) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null) {
         return false;
      }
      int why = deferReason(o);
      if (Config.DEV_DRAW_LIST_CHECK > 0) {
         Mirrors.note(o, (why < 0 ? "recorded" : "deferred " + why) + " unit " + r.unitWx + "," + r.unitWy + "," + r.unitZ + (r.unitFloor ? " floor" : "") + " wantCapture " + r.wantCapture);
      }
      if (why < 0) {
         r.drawn++;
         if (Config.DEV_DRAW_LIST_CHECK > 0 && LightTrace.on && !r.bakeUnit && o.sprite != null && FloorDecals.onFloor(o.sprite)) {
            watchDraw(o, r); // (gtw-record) devDrawListCheck: who refreshes the light of a square a recorded draw read unrefreshed
         }
         if (r.wantGuess) {
            int p = zombie.iso.IsoCamera.frameState.playerIndex;
            boolean floorDraw = o.sprite.getProperties().has(IsoFlagType.transparentFloor);
            IsoGridSquare sq = floorDraw ? o.square : guessSquare(o, p);
            r.beginGuess(o, sq, sq.getLightInfo(p), floorDraw);
            taint(r, o.square); // a later object of the square would refresh its light on this thread, before the splice compares it: that one is deferred
         }
         if (r.wantCapture) { // (RealTrees.isBush says nothing here: an object the game made from a former bush keeps the bush's state, stock's plant test then says no and the mirrors ask; no plant's picture is a reflector)
            Mirrors.beforeRecorded(o);
            r.beginCapture(o);
         }
         return false;
      }
      if (Config.INSTRUMENT) { // dev census
         reasons.incrementAndGet(why);
         tileCensus.add(o.getClass(), why);
      }
      taint(r, o.square); // tileRecordLightOrder
      if (TileBatch.noteOn) {
         deferWhy.put(o, REASONS[why]); // (gtw-record) devDrawListCheck: the around-print names it
      }
      r.defer(DEFER_OBJECT, o, r.windowFrameOutline ? Boolean.TRUE : Boolean.FALSE); // drawn with the flag stock had set around it
      return true;
   }

   /** A roof tile deferred with its layer test: drawn at the splice only if its render info is still in {@code layer} then. */
   record LayerIf(zombie.iso.fboRenderChunk.ObjectRenderLayer layer, boolean outline) {
   }

   static long roofLayerDefers; // (racy count, dev only)
   static final java.util.Map<IsoObject, String> deferWhy = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>()); // devDrawListCheck

   /**
    * (gtw-record, 2026-12-04) FBORenderCell.renderTranslucent(square, layer) on a recording thread: a roof tile on a square a W
    * / N neighbour chunk's roof may draw joined (FBORenderCell.pzoptRoofJoinTarget: its E / S edge, same level or the level
    * above). That joined draw (renderJoinedRoofTile, at the neighbour's splice: roof tiles are deferred) recomputes this
    * tile's render info, its layer included, and in stock order it may come before this chunk's pass reads the layer. The
    * spin check showed it both ways on an overhang roof fading between 0.05 and 1: a roof tile drawn by the recording that
    * stock skipped, and one stock drew that the recording skipped (2,048-2,148 shifted entries, one pass in most spin
    * runs). Such a tile is deferred whatever its layer now and its layer is tested at the splice, in stock order.
    */
   public static boolean deferRoofIf(IsoObject o, IsoGridSquare sq, zombie.iso.fboRenderChunk.ObjectRenderLayer layer) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null || r.bakeUnit || o.sprite == null || o instanceof zombie.iso.objects.IsoTree) {
         return false;
      }
      if (o.sprite.pzoptRoofKnown() && o.sprite.getRoofProperties() == null || !zombie.iso.fboRenderChunk.FBORenderCell.pzoptRoofJoinTarget(sq)) {
         return false;
      }
      roofLayerDefers++;
      if (Config.INSTRUMENT) {
         reasons.incrementAndGet(4);
      }
      taint(r, sq); // tileRecordLightOrder (if drawn at the splice, its stock code may refresh the square)
      if (TileBatch.noteOn) {
         deferWhy.put(o, "roofLayer");
      }
      if (Config.DEV_DRAW_LIST_CHECK > 0) {
         Mirrors.note(o, "roof layer deferral");
      }
      r.defer(DEFER_OBJECT, o, new LayerIf(layer, r.windowFrameOutline));
      return true;
   }

   /** FBORenderCell.renderOneLevel_Translucent's renderWindowFrameOutline flag: true when the calling thread records (its recorder keeps it). */
   public static boolean setWindowFrameOutline(boolean v) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null) {
         return false;
      }
      r.windowFrameOutline = v;
      return true;
   }

   /** FBORenderCell.pzoptWindowFrameOutline: the recorder's flag. */
   public static boolean windowFrameOutline(DrawRecorder r) {
      return r.windowFrameOutline;
   }

   /** FBORenderCell.renderOneLevel_Translucent's items: true when the calling thread records (the items are deferred). */
   public static boolean deferItems(IsoGridSquare square, IsoGridSquare renderSquare) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null) {
         return false;
      }
      taint(r, square); // tileRecordLightOrder
      r.defer(DEFER_ITEMS, square, renderSquare);
      return true;
   }

   /**
    * FBORenderCell.renderTranslucent(square, layer), before a non-tree object: true when the calling thread records
    * (the tree flush happens at splice time on the game thread), false for the stock check.
    */
   public static boolean treeFlushPoint() {
      DrawRecorder r = DrawRecorder.current();
      if (r == null) {
         return false;
      }
      r.flushPoint();
      return true;
   }

   /** FBORenderCell.renderTranslucentObjects: the chunk loop, recorded per chunk and spliced in order. */
   public static void translucentPass(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms) {
      if (spliceFrameLevel(cell, chunks, playerIndex, z, floorShader, wallShader, ms)) {
         return;
      }
      dropWeather();
      if (failed) { // (f8-render1: a batch timed out this frame: the stock pass)
         for (int i = 0; i < chunks.size(); i++) {
            cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
         }
         return;
      }
      int n = chunks.size();
      GenericSpriteRenderState real = DrawRecorder.real();
      passes++;
      modelsOn = Config.TILE_RECORD_MODELS && GtAb.on(GtAb.TILE_MODELS);
      mirrorsOn = Config.TILE_RECORD_MIRRORS && TileBatch.ON && GtAb.on(GtAb.TILE_X3D);
      decalsOn = Config.TILE_RECORD_DECALS && TileBatch.ON && GtAb.on(GtAb.TILE_X3D);
      boolean check = Config.DEV_DRAW_LIST_CHECK > 0 && zombie.iso.IsoCamera.frameState.frameCount % Config.DEV_DRAW_LIST_CHECK == 0;
      Check snap = null;
      if (check) {
         snap = Check.stock(cell, chunks, playerIndex, z, floorShader, wallShader, ms, real);
      }
      long t0 = System.nanoTime();
      // units with nothing to draw at this level (most on-screen chunks) are not recorded: their stock call, a few
      // state entries, runs at its place in the splice
      int w = 0;
      grow(n);
      for (int i = TranslucentIndex.next(0, chunks, z, 0, n); i < n; i = TranslucentIndex.next(0, chunks, z, i + 1, n)) { // loops=B53
         if (cell.pzoptTranslucentWork(chunks.get(i), playerIndex, z)) {
            work[w++] = i;
         }
      }
      final int nw = w;
      FAIL.begin(nw); // (gtw-record)
      final int[] wk = work;
      prepareDispatch(nw);
      DrawRecorder.recording = true;
      Throwable failure = null;
      try {
         if (Config.TILE_RECORD_PARALLEL && nw > 1) {
            failure = FrameBatch.runWithin(nw, k -> record(cell, k, chunks.get(wk[k]), playerIndex, z, floorShader, wallShader, ms, real, false), timeoutNs());
         } else {
            for (int k = 0; k < nw; k++) {
               record(cell, k, chunks.get(wk[k]), playerIndex, z, floorShader, wallShader, ms, real, false);
            }
         }
      } catch (Throwable t) {
         failure = t;
      } finally {
         DrawRecorder.recording = false;
      }
      long t1 = System.nanoTime();
      if (failure instanceof FrameBatch.Timeout) {
         // a recording unit hangs: nothing of this pass is spliced, the stock pass draws the level, the stock path from now on
         timedOut(failure.getMessage());
         for (int i = 0; i < n; i++) {
            cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
         }
         return;
      }
      DrawRecorder.moveRef = Config.TILE_RECORD_MOVE_REF && GtAb.on(GtAb.TILE_MOVE_REF);
      Deferred deferred = new Deferred(cell);
      DrawRecorder.carryZ = TextureDraw.nextZ; // the stream's carried next-draw depth
      DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
      int k = 0;
      for (int i = TranslucentIndex.next(0, chunks, z, 0, n); i < n; i = TranslucentIndex.next(0, chunks, z, i + 1, n)) { // loops=B53
         if (k < nw && wk[k] == i) {
            DrawRecorder r = unitRec[k];
            LightingDefer.applyOne(k); // the unit's lazy-lighting side effects (level invalidations, puddle / cutaway / room hooks), as stock ran them during its draws
            if (r != null && FAIL.usable(k)) {
               r.seekPost(unitPostFrom[k]); // (f8-render1: the unit's own postRender entries)
               r.splice(real, deferred, unitEntryFrom[k], unitEntryTo[k], unitEvFrom[k], unitEvTo[k]);
            } else if (r != null) {
               FAIL.redone++; // (gtw-record) the unit threw: its chunk level the stock way, at its place
               TextureDraw.nextZ = DrawRecorder.carryZ;
               TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
               cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
               DrawRecorder.carryZ = TextureDraw.nextZ;
               DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
            }
            unitRec[k] = null;
            k++;
         } else {
            TextureDraw.nextZ = DrawRecorder.carryZ;
            TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
            cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
            DrawRecorder.carryZ = TextureDraw.nextZ;
            DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
         }
      }
      TranslucentIndex.depthEnd(0, chunks); // loops=B53
      TextureDraw.nextZ = DrawRecorder.carryZ;
      TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
      collectCounters();
      long t2 = System.nanoTime();
      recordNanos += t1 - t0;
      spliceNanos += t2 - t1;
      if (GtAb.TIMING) {
         GtAb.add(GtAb.S_TL_RECORD, t1 - t0);
         GtAb.add(GtAb.S_TL_SPLICE, t2 - t1);
      }
      if (failure == null) {
         failure = FAIL.failure(); // (gtw-record) a unit's exception, caught in record(): this pass was drawn the stock way
      }
      if (failure != null) {
         failed = true;
         FAIL.failedFrames++;
         Log.warn("tileRecordParallel: a unit failed, the stock pass from now on: " + failure);
         failure.printStackTrace();
      }
      if (snap != null) {
         snap.compare(real);
      }
   }

   /**
    * Game thread, before units record: what the recording threads read or take. IsoSprite's screen offset (lazily set
    * by the first draw of a frame, the same value from any thread), each recorder's uniform pool, the lazy-lighting
    * effect lists of {@code n} units.
    */
   private static void prepareDispatch(int n) {
      zombie.iso.IsoGridSquare.pzoptWarmCutawayTextures();
      if (zombie.iso.sprite.IsoSprite.globalOffsetX == -1.0F) {
         zombie.iso.sprite.IsoSprite.globalOffsetX = -zombie.iso.IsoCamera.frameState.offX;
         zombie.iso.sprite.IsoSprite.globalOffsetY = -zombie.iso.IsoCamera.frameState.offY;
      }
      synchronized (recorders) {
         for (int q = 0; q < recorders.size(); q++) {
            ShaderUniformSetter.pzoptRefill(recorders.get(q), UNIFORM_POOL);
         }
      }
      LightingDefer.prepare(n);
   }

   /**
    * (gtw-record, 2026-12-04) What the splice does with units that threw. A unit that reached lazily created state another
    * pass makes later in the frame ({@link DrawRecorder.NotReady}: IsoGridSquare.getWater's init) is drawn the stock way at
    * its place in the splice. Any other exception (a bug) makes every unit of the frame go the stock way, and the recorder
    * off from the next frame (logged once). Before, a unit that threw was spliced as far as it had recorded (its later draws
    * missing for that frame) and the rest of the batch's tasks still ran. Unit test: tests/pzopt/TileRecordFailuresTest.
    */
   // ---- devDrawListCheck light watch (gtw-record, 2026-12-04) ----
   // On a checked frame: every square (and its S / E / SE corners) a recorded object drew on while the square was not yet
   // refreshed in this lighting pass, and the first refresh of it after the draw: which thread, which unit, from where. A
   // colour difference prints the watched squares of its sprite. Light on purpose (one map put per such draw): the full
   // trace (devDrawListTrace) moved the timing enough that the difference never showed with it.
   static final class Watch {
      final String sprite;
      final int x, y, z, unitWx, unitWy;
      final String drawThread;
      volatile String refresher;

      Watch(String sprite, IsoGridSquare sq, DrawRecorder r) {
         this.sprite = sprite;
         this.x = sq.x;
         this.y = sq.y;
         this.z = sq.z;
         this.unitWx = r.unitWx;
         this.unitWy = r.unitWy;
         this.drawThread = Thread.currentThread().getName();
      }
   }

   static final java.util.concurrent.ConcurrentHashMap<IsoGridSquare, java.util.List<Watch>> watch = new java.util.concurrent.ConcurrentHashMap<>();
   static volatile boolean watchOn;
   private static int watchLogged;
   static int startLogged;
   static long watchRefreshed;

   private static void watchDraw(IsoObject o, DrawRecorder r) {
      IsoGridSquare sq = o.square;
      if (sq == null || o.sprite == null) {
         return;
      }
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      watchOn = true;
      watchOne(o.sprite.name, sq, sq, r, p);
      watchOne(o.sprite.name, sq, sq.getAdjacentSquare(zombie.iso.IsoDirections.S), r, p);
      watchOne(o.sprite.name, sq, sq.getAdjacentSquare(zombie.iso.IsoDirections.E), r, p);
      watchOne(o.sprite.name, sq, sq.getAdjacentSquare(zombie.iso.IsoDirections.SE), r, p);
   }

   private static void watchOne(String name, IsoGridSquare own, IsoGridSquare sq, DrawRecorder r, int p) {
      if (sq != null && stale(sq, p)) {
         watch.computeIfAbsent(sq, k -> java.util.Collections.synchronizedList(new ArrayList<>())).add(new Watch(name + (sq == own ? "" : " (corner)"), sq, r));
      }
   }

   /** LightingJNI.JNILighting.update on a checked frame: the square's light was just refreshed (tick before -> after). */
   public static void watchRefresh(IsoGridSquare sq, int before, int after) {
      if (!watchOn || before == after || sq == null) {
         return;
      }
      java.util.List<Watch> l = watch.get(sq);
      if (l == null) {
         return;
      }
      DrawRecorder r = DrawRecorder.current();
      String who = Thread.currentThread().getName() + (r == null ? "" : (r.bakeUnit ? " bake unit " : " tile unit ") + r.unitWx + "," + r.unitWy + " z" + r.unitZ
         + (r.unitFloor ? " floor" : "")) + " tick " + before + "->" + after + " via " + StackWalker.getInstance().walk(f -> f.skip(3).limit(9)
            .map(x -> x.getClassName().substring(x.getClassName().lastIndexOf('.') + 1) + "." + x.getMethodName() + ":" + x.getLineNumber())
            .collect(java.util.stream.Collectors.joining(" < ")));
      synchronized (l) {
         for (Watch w : l) {
            if (w.refresher == null) {
               w.refresher = who;
               watchRefreshed++;
            }
         }
      }
   }

   /** A colour difference of {@code tex}: the watched squares of that sprite (first 12 lines a run). */
   static void watchReport(String tex) {
      if (watchLogged >= 12) {
         return;
      }
      for (java.util.Map.Entry<IsoGridSquare, java.util.List<Watch>> e : watch.entrySet()) {
         synchronized (e.getValue()) {
            for (Watch w : e.getValue()) {
               if (tex != null && w.sprite.startsWith(tex) && watchLogged++ < 12) {
                  Log.info("tile record light watch: " + w.sprite + " drawn by " + w.drawThread + " unit " + w.unitWx + "," + w.unitWy + " read square " + w.x + "," + w.y + ","
                     + w.z + " unrefreshed; first refresh after: " + (w.refresher == null ? "none before the check" : w.refresher));
               }
            }
         }
      }
   }

   // ---- devDrawListCheck roof probe (gtw-record, 2026-12-04) ----
   // The one class left on the spin: a joined roof tile (roofs_03_38) drawn by one side only. On checked frames, every roof
   // tile's own draw and joined draw on the game thread (the deferred draws at the splice, and the check's stock re-run)
   // with its alpha state; printed for a pass that differs.
   public static volatile boolean roofProbeOn;
   private static final ArrayList<String> roofLog = new ArrayList<>();
   private static int roofLogged;

   public static void roofProbe(String what, IsoObject o, IsoObject o2, IsoGridSquare sq2, zombie.iso.fboRenderChunk.ObjectRenderInfo ri) {
      if (DrawRecorder.current() != null || roofLog.size() > 400 || sq2 == null) {
         return; // the game thread only (roofs are deferred)
      }
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      boolean inFrame = frameChunks != null && frameChunks.contains(sq2.chunk);
      roofLog.add((LightTrace.stockRun ? "re-run " : "splice ") + what + " " + (o2.sprite == null ? "-" : o2.sprite.name) + "@" + sq2.x + "," + sq2.y + "," + sq2.z
         + (o2 == o ? "" : " by " + o.square.x + "," + o.square.y + "," + o.square.z) + " alpha=" + o2.getAlpha(p) + " target=" + o2.getTargetAlpha(p) + " ri=" + ri.targetAlpha + "/" + ri.layer
         + " never=" + o2.neverDoneAlpha + (inFrame ? "" : " chunk not in the frame list"));
   }

   static void roofReport() {
      for (int i = 0; i < roofLog.size() && roofLogged < 60; i++) {
         if (roofLog.get(i).contains("roofs_03_38") || roofLog.get(i).contains(" by ")) {
            roofLogged++;
            Log.info("tile record roof probe: " + roofLog.get(i));
         }
      }
   }

   static final class Failures {
      private volatile Throwable failure;
      private boolean[] skipped = new boolean[64];
      private int units;
      long redone, failedFrames; // counters (game thread)

      /** A frame's (or a synchronous pass's) units [0, n) are about to record. */
      void begin(int n) {
         this.failure = null;
         if (this.skipped.length < n) {
            this.skipped = new boolean[Math.max(n, this.skipped.length * 2)];
         } else {
            java.util.Arrays.fill(this.skipped, 0, Math.min(Math.max(this.units, n), this.skipped.length), false);
         }
         this.units = n;
      }

      /** Recording thread: unit k threw {@code t} (the batch's join publishes the write to the game thread). */
      void thrown(int k, Throwable t) {
         if (t instanceof DrawRecorder.NotReady && k >= 0 && k < this.skipped.length) {
            this.skipped[k] = true;
            return;
         }
         synchronized (this) {
            if (this.failure == null) {
               this.failure = t;
            }
         }
      }

      /** Game thread, at unit k's splice: its recording may be spliced (else the stock pass draws its chunk level). */
      boolean usable(int k) {
         return this.failure == null && !(k >= 0 && k < this.skipped.length && this.skipped[k]);
      }

      Throwable failure() {
         return this.failure;
      }
   }

   static final Failures FAIL = new Failures();

   private static void grow(int n) {
      if (work.length < n) {
         int m = Math.max(n, work.length * 2);
         work = new int[m];
         unitRec = new DrawRecorder[m];
         unitEntryFrom = new int[m];
         unitEntryTo = new int[m];
         unitEvFrom = new int[m];
         unitPostFrom = new int[m];
         unitEvTo = new int[m];
         unitZ = new int[m];
         unitFloor = new boolean[m];
      }
   }

   private static void collectCounters() {
      synchronized (recorders) {
         for (int q = 0; q < recorders.size(); q++) {
            DrawRecorder r = recorders.get(q);
            r.reset();
            units += r.units;
            defers += r.defers;
            conds += r.conds;
            condsKept += r.condsKept;
            drawn += r.drawn;
            lightOrderDefers += r.lightOrder;
            r.units = r.defers = r.conds = r.condsKept = r.drawn = r.lightOrder = 0;
         }
      }
   }

   // ---- tileRecordAsync: every level's units recorded in one batch while the game thread draws the rest of the frame ----

   private static boolean frameOn; // this frame's units were dispatched by startFrame
   private static boolean framePending; // their batch has not been joined yet
   private static int frameUnits, frameMinZ, frameMaxZ, frameLevelsSpliced;
   private static int[] levelFrom = new int[64], levelTo = new int[64]; // per level (z - frameMinZ), its units [from, to) (chunk order)
   private static int[] unitZ = new int[64];
   private static boolean[] unitFloor = new boolean[64]; // tileRecordFloors: the unit is a chunk's translucent floor pass of its level
   private static int[] floorFrom = new int[64], floorTo = new int[64]; // per level, its floor units [from, to) (floor chunk order)
   private static List<IsoChunk> frameFloorChunks; // the frame's chunksWithTranslucentFloor when its floor units were dispatched
   private static boolean floorsOn; // this frame's translucent floor passes are recorded (tileRecordFloors, GtAb)
   private static AlphaSnap asyncSnapFloor; // devDrawListCheck, async: the floor chunks' objects' alpha at dispatch
   private static List<IsoChunk> frameChunks;
   private static volatile Throwable frameFailure;
   private static AlphaSnap asyncSnap; // devDrawListCheck, async: the objects' alpha at dispatch

   /** The alpha / target alpha / first-fade flag of every object on the given levels of the chunks (devDrawListCheck). */
   static final class AlphaSnap {
      final ArrayList<IsoObject> objects = new ArrayList<>();
      final ArrayList<float[]> alphas = new ArrayList<>();

      static AlphaSnap capture(List<IsoChunk> chunks, int minZ, int maxZ, int playerIndex) {
         AlphaSnap a = new AlphaSnap();
         for (IsoChunk chunk : chunks) {
            if (chunk == null) {
               continue;
            }
            for (int z = minZ; z <= maxZ; z++) {
               for (int y = 0; y < 8; y++) {
                  for (int x = 0; x < 8; x++) {
                     IsoGridSquare sq = chunk.getGridSquare(x, y, z);
                     if (sq == null) {
                        continue;
                     }
                     for (int k = 0; k < sq.getObjects().size(); k++) {
                        IsoObject o = sq.getObjects().get(k);
                        a.objects.add(o);
                        zombie.iso.fboRenderChunk.ObjectRenderInfo ri = o.getRenderInfo(playerIndex);
                        a.alphas.add(new float[]{o.getAlpha(playerIndex), o.getTargetAlpha(playerIndex), o.neverDoneAlpha ? 1.0F : 0.0F, z, ri.targetAlpha, ri.layer.ordinal(),
                           ri.cutaway ? 1.0F : 0.0F, ri.cutawayOutline ? 1.0F : 0.0F}); // (gtw-record) + the render info a joined roof draw recomputes (renderJoinedRoofTile) // (gtw-record) + the first-fade flag: updateAlpha's first call zeroes the alpha (a lamp's on overlay drawn after it read 1/255 in the recording, 255 in a re-run the recording had already cleared the flag for)
                     }
                  }
               }
            }
         }
         return a;
      }

      void restore(int playerIndex) {
         this.restore(playerIndex, Integer.MIN_VALUE);
      }

      /** Level {@code onlyZ}'s objects only (MIN_VALUE: every level). */
      void restore(int playerIndex, int onlyZ) {
         for (int i = 0; i < this.objects.size(); i++) {
            IsoObject o = this.objects.get(i);
            float[] v = this.alphas.get(i);
            if (onlyZ != Integer.MIN_VALUE && v[3] != onlyZ) {
               continue;
            }
            o.setAlpha(playerIndex, v[0]);
            o.setTargetAlpha(playerIndex, v[1]);
            o.neverDoneAlpha = v[2] != 0.0F;
            zombie.iso.fboRenderChunk.ObjectRenderInfo ri = o.getRenderInfo(playerIndex);
            ri.targetAlpha = v[4];
            ri.layer = zombie.iso.fboRenderChunk.ObjectRenderLayer.values()[(int)v[5]];
            ri.cutaway = v[6] != 0.0F;
            ri.cutawayOutline = v[7] != 0.0F;
         }
      }
   }
   static long asyncFrames, asyncJoinNanos, asyncDispatchNanos;

   /**
    * FBORenderCell.performRenderTiles, after the chunk composite (the per-level square lists of the frame are final):
    * every level's units of the translucent pass are handed to the frame workers at once and recorded while the game
    * thread draws the players, corpses, moving objects, water and attachments. The first translucent pass joins the
    * batch; each level is spliced at its own pass, in stock order.
    */
   public static void startFrame(FBORenderCell cell, List<IsoChunk> chunks, List<IsoChunk> floorChunks, int playerIndex, int minZ, int maxZ, Shader floorShader, Shader wallShader,
         long ms) {
      frameOn = false;
      asyncSnap = null;
      asyncSnapFloor = null;
      frameFloorChunks = null;
      floorsOn = false;
      dropWeather(); // a weather unit last frame's mask pass never took
      weatherIdx = -1;
      if (!Config.TILE_RECORD_PARALLEL || !Config.TILE_RECORD_ASYNC || !active()) {
         return;
      }
      boolean floors = Config.TILE_RECORD_FLOORS && floorChunks != null && GtAb.on(GtAb.TILE_FLOORS);
      modelsOn = Config.TILE_RECORD_MODELS && GtAb.on(GtAb.TILE_MODELS);
      mirrorsOn = Config.TILE_RECORD_MIRRORS && TileBatch.ON && GtAb.on(GtAb.TILE_X3D);
      decalsOn = Config.TILE_RECORD_DECALS && TileBatch.ON && GtAb.on(GtAb.TILE_X3D);
      long t0 = System.nanoTime();
      int levels = maxZ - minZ + 1;
      if (levels <= 0 || levels > 64) {
         return;
      }
      int n = chunks.size();
      int nf = floors ? floorChunks.size() : 0;
      grow((n + nf) * levels + WEATHER_MAX_PARTS); // (+ the weather mask parts)
      FAIL.begin((n + nf) * levels + WEATHER_MAX_PARTS); // (gtw-record)
      if (watchOn) {
         watch.clear(); // (gtw-record) devDrawListCheck's light watch is per frame
         watchOn = false;
      }
      if (TileBatch.noteOn || !TileBatch.notes.isEmpty()) {
         TileBatch.noteOn = false; // (gtw-record) the start notes are per checked frame
         TileBatch.notes.clear();
         deferWhy.clear();
      }
      int u = 0;
      for (int z = minZ; z <= maxZ; z++) {
         levelFrom[z - minZ] = u;
         for (int i = TranslucentIndex.next(0, chunks, z, 0, n); i < n; i = TranslucentIndex.next(0, chunks, z, i + 1, n)) { // loops=B53: from bit to bit
            if (cell.pzoptTranslucentWork(chunks.get(i), playerIndex, z)) {
               work[u] = i;
               unitZ[u] = z;
               unitFloor[u] = false;
               u++;
            }
         }
         levelTo[z - minZ] = u;
      }
      if (floors) {
         for (int z = minZ; z <= maxZ; z++) {
            floorFrom[z - minZ] = u;
            for (int i = TranslucentIndex.next(1, floorChunks, z, 0, nf); i < nf; i = TranslucentIndex.next(1, floorChunks, z, i + 1, nf)) { // loops=B53
               if (cell.pzoptTranslucentFloorWork(floorChunks.get(i), playerIndex, z)) {
                  work[u] = i;
                  unitZ[u] = z;
                  unitFloor[u] = true;
                  u++;
               }
            }
            floorTo[z - minZ] = u;
         }
      }
      int nPlayerW = playerIndex;
      if (Config.TILE_RECORD_WEATHER && GtAb.on(GtAb.TILE_WEATHER) && zombie.iso.weather.fx.WeatherFxMask.pzoptMaskRecordable(playerIndex)) {
         // tileRecordWeather: the weather mask's wall / floor loop, recorded with the rest and spliced in WeatherFxMask.drawFxMask
         weatherIdx = u;
         weatherList = zombie.iso.weather.fx.WeatherFxMask.pzoptMaskList(playerIndex);
         weatherCount = zombie.iso.weather.fx.WeatherFxMask.pzoptMaskCount(playerIndex);
         weatherParts = Math.max(1, Math.min(WEATHER_MAX_PARTS, weatherCount / 24)); // a few parts: one long unit held up the first translucent join
         for (int p = 0; p < weatherParts; p++) {
            weatherFrom[p] = weatherCount * p / weatherParts;
            weatherTo[p] = weatherCount * (p + 1) / weatherParts;
            work[u] = 0;
            unitZ[u] = 0;
            unitFloor[u] = false;
            u++;
         }
      }
      if (u == 0) {
         return;
      }
      floorsOn = floors;
      frameFloorChunks = floors ? floorChunks : null;
      frameUnits = u;
      frameMinZ = minZ;
      frameMaxZ = maxZ;
      frameLevelsSpliced = 0;
      frameChunks = chunks;
      frameFailure = null;
      prepareDispatch(u);
      if (Config.DEV_DRAW_LIST_CHECK > 0 && zombie.iso.IsoCamera.frameState.frameCount % Config.DEV_DRAW_LIST_CHECK == 0) {
         asyncSnap = AlphaSnap.capture(chunks, minZ, maxZ, playerIndex); // the objects' alpha before the units record (the check re-runs stock from it)
         if (floors) {
            asyncSnapFloor = AlphaSnap.capture(floorChunks, minZ, maxZ, playerIndex);
         }
         LightTrace.begin(); // the recording's light refreshes are undone for the check's stock re-runs (devDrawListTrace: logged)
         TileBatch.noteOn = true; // (gtw-record) the start notes for the around-print
      }
      final GenericSpriteRenderState real = DrawRecorder.real();
      final int[] wk = work;
      final int[] uz = unitZ;
      final boolean[] uf = unitFloor;
      DrawRecorder.recording = true;
      frameOn = true;
      framePending = true;
      asyncFrames++;
      final int wIdx = weatherIdx;
      final int wParts = weatherParts;
      FrameBatch.runAsync(u, task -> {
         // the weather unit (the longest single unit) is the batch's first task, so a worker starts it at once: as the last
         // one it was still running at the first translucent pass's join (r1-wab: that join 0.04 -> 0.16 ms)
         int k = wIdx < 0 ? task : task < wParts ? wIdx + task : task - wParts;
         if (wIdx >= 0 && k >= wIdx && k < wIdx + wParts) {
            recordWeather(k, k - wIdx, nPlayerW, real);
         } else {
            record(cell, k, (uf[k] ? floorChunks : chunks).get(wk[k]), playerIndex, uz[k], floorShader, wallShader, ms, real, uf[k]);
         }
      }, failure -> {
         DrawRecorder.recording = false;
         framePending = false;
         frameFailure = failure;
      });
      asyncDispatchNanos += System.nanoTime() - t0;
   }

   /** The pass of level z: true when startFrame recorded it (it was spliced here), false = the caller's own path. */
   static boolean spliceFrameLevel(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms) {
      if (!frameOn || chunks != frameChunks || z < frameMinZ || z > frameMaxZ) {
         return false;
      }
      long t0 = System.nanoTime();
      if (framePending) {
         if (!FrameBatch.joinWithin(timeoutNs())) {
            timedOut("the frame's recording batch");
            return false; // this level and the rest of the frame: the stock passes
         }
         if (framePending) { // joined through another batch user's join: the completion ran there
            DrawRecorder.recording = false;
            framePending = false;
         }
      }
      long t1 = System.nanoTime();
      asyncJoinNanos += t1 - t0;
      GenericSpriteRenderState real = DrawRecorder.real();
      passes++;
      DrawRecorder.moveRef = Config.TILE_RECORD_MOVE_REF && GtAb.on(GtAb.TILE_MOVE_REF);
      Check snap = null;
      if (asyncSnap != null) {
         // devDrawListCheck in async mode: the stock pass of this level from the objects' state before the units
         // recorded, rolled back, then the splice; the objects get their after-recording state back in between
         // (gtw-record) only this level goes back to its dispatch state (the levels spliced before it are drawn already, as
         // stock has them at this pass: the re-run draws their roof tiles joined to this level's), and every level gets its
         // after-recording state back after the re-run (the re-run's joined draws stepped the alpha of the level below,
         // which the splice's own joined draw then read: a roof's joined tile drawn by one side only, once a spin run)
         AlphaSnap post = AlphaSnap.capture(chunks, frameMinZ, frameMaxZ, playerIndex);
         roofLog.clear(); // (gtw-record) the roof probe of this level's re-run and splice
         roofProbeOn = true;
         asyncSnap.restore(playerIndex, z);
         snap = Check.stock(cell, chunks, playerIndex, z, floorShader, wallShader, ms, real);
         post.restore(playerIndex);
         t1 = System.nanoTime();
      }
      Deferred deferred = new Deferred(cell);
      int from = levelFrom[z - frameMinZ];
      int to = levelTo[z - frameMinZ];
      int k = from;
      int n = chunks.size();
      DrawRecorder.carryZ = TextureDraw.nextZ; // the stream's carried next-draw depth
      DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
      TranslucentIndex.check(cell, 0, chunks, playerIndex, z); // devLoopCheck
      for (int i = TranslucentIndex.next(0, chunks, z, 0, n); i < n; i = TranslucentIndex.next(0, chunks, z, i + 1, n)) { // loops=B53: from bit to bit
         if (k < to && work[k] == i) {
            DrawRecorder r = unitRec[k];
            LightingDefer.applyOne(k);
            if (r != null && FAIL.usable(k)) {
               r.seekPost(unitPostFrom[k]); // (f8-render1: the unit's own postRender entries)
               r.splice(real, deferred, unitEntryFrom[k], unitEntryTo[k], unitEvFrom[k], unitEvTo[k]);
            } else if (r != null) {
               // (gtw-record) the unit threw: its chunk level the stock way, at its place (its refreshes' side effects applied above)
               FAIL.redone++;
               TextureDraw.nextZ = DrawRecorder.carryZ;
               TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
               cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
               DrawRecorder.carryZ = TextureDraw.nextZ;
               DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
            }
            unitRec[k] = null;
            k++;
         } else {
            TextureDraw.nextZ = DrawRecorder.carryZ;
            TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
            cell.pzoptRecordChunkTranslucent(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
            DrawRecorder.carryZ = TextureDraw.nextZ;
            DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
         }
      }
      TranslucentIndex.depthEnd(0, chunks); // loops=B53
      TextureDraw.nextZ = DrawRecorder.carryZ;
      TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
      long t2 = System.nanoTime();
      recordNanos += t1 - t0;
      spliceNanos += t2 - t1;
      if (GtAb.TIMING) {
         GtAb.add(GtAb.S_TL_RECORD, t1 - t0);
         GtAb.add(GtAb.S_TL_SPLICE, t2 - t1);
      }
      if (snap != null) {
         roofProbeOn = false;
         long before = checkMismatches;
         snap.compare(real);
         if (checkMismatches != before) {
            roofReport(); // (gtw-record) the roof probe of a differing pass
         }
      }
      if (++frameLevelsSpliced == frameMaxZ - frameMinZ + 1) {
         endFrame();
      }
      return true;
   }

   /**
    * tileRecordFloors: the translucent floor pass of level z (FBORenderCell.renderTranslucentFloorObjects): true when
    * startFrame recorded it (spliced here in chunk order), false = the caller's own path.
    */
   public static boolean spliceFloorLevel(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms) {
      if (!frameOn || !floorsOn || chunks != frameFloorChunks || z < frameMinZ || z > frameMaxZ) {
         return false;
      }
      long t0 = System.nanoTime();
      if (framePending) {
         if (!FrameBatch.joinWithin(timeoutNs())) {
            timedOut("the frame's recording batch");
            return false;
         }
         if (framePending) {
            DrawRecorder.recording = false;
            framePending = false;
         }
      }
      long t1 = System.nanoTime();
      asyncJoinNanos += t1 - t0;
      GenericSpriteRenderState real = DrawRecorder.real();
      floorPasses++;
      DrawRecorder.moveRef = Config.TILE_RECORD_MOVE_REF && GtAb.on(GtAb.TILE_MOVE_REF);
      Check snap = null;
      if (asyncSnapFloor != null) {
         // (gtw-record) only this level goes back to its dispatch state (the levels spliced before it are drawn already, as
         // stock has them at this pass: the re-run draws their roof tiles joined to this level's), and every level gets its
         // after-recording state back after the re-run (the re-run's joined draws stepped the alpha of the level below,
         // which the splice's own joined draw then read: a roof's joined tile drawn by one side only, once a spin run)
         AlphaSnap post = AlphaSnap.capture(chunks, frameMinZ, frameMaxZ, playerIndex);
         asyncSnapFloor.restore(playerIndex, z);
         snap = Check.stock(cell, chunks, playerIndex, z, floorShader, wallShader, ms, real, true);
         post.restore(playerIndex);
         t1 = System.nanoTime();
      }
      Deferred deferred = new Deferred(cell);
      int from = floorFrom[z - frameMinZ];
      int to = floorTo[z - frameMinZ];
      int k = from;
      int n = chunks.size();
      DrawRecorder.carryZ = TextureDraw.nextZ;
      DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
      TranslucentIndex.check(cell, 1, chunks, playerIndex, z); // devLoopCheck
      for (int i = TranslucentIndex.next(1, chunks, z, 0, n); i < n; i = TranslucentIndex.next(1, chunks, z, i + 1, n)) { // loops=B53: from bit to bit
         if (k < to && work[k] == i) {
            DrawRecorder r = unitRec[k];
            LightingDefer.applyOne(k);
            if (r != null && FAIL.usable(k)) {
               r.seekPost(unitPostFrom[k]); // (f8-render1: the unit's own postRender entries)
               r.splice(real, deferred, unitEntryFrom[k], unitEntryTo[k], unitEvFrom[k], unitEvTo[k]);
            } else if (r != null) {
               // (gtw-record) the unit threw: its chunk level the stock way, at its place (its refreshes' side effects applied above)
               FAIL.redone++;
               TextureDraw.nextZ = DrawRecorder.carryZ;
               TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
               cell.pzoptRecordChunkTranslucentFloor(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
               DrawRecorder.carryZ = TextureDraw.nextZ;
               DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
            }
            unitRec[k] = null;
            k++;
         } else {
            TextureDraw.nextZ = DrawRecorder.carryZ;
            TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
            cell.pzoptRecordChunkTranslucentFloor(chunks.get(i), playerIndex, z, floorShader, wallShader, ms);
            DrawRecorder.carryZ = TextureDraw.nextZ;
            DrawRecorder.carryCd = TextureDraw.nextChunkDepth;
         }
      }
      TranslucentIndex.depthEnd(1, chunks); // loops=B53
      TextureDraw.nextZ = DrawRecorder.carryZ;
      TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
      long t2 = System.nanoTime();
      floorSpliceNanos += t2 - t1;
      if (GtAb.TIMING) {
         GtAb.add(GtAb.S_TL_RECORD, t1 - t0);
         GtAb.add(GtAb.S_TL_SPLICE, t2 - t1);
      }
      if (snap != null) {
         snap.compare(real);
      }
      return true;
   }

   static long floorPasses, floorSpliceNanos;

   // ---- tileRecordWeather (f8-render1): the weather mask's loop ----
   private static int weatherIdx = -1; // the frame's weather unit (-1 none)
   private static Object weatherList; // the mask array and count it recorded (the splice checks they are unchanged)
   private static int weatherCount;
   private static boolean weatherWaiting; // recorded, endFrame passed, not spliced yet (the recorders keep their entries)
   private static final int WEATHER_MAX_PARTS = 4;
   private static int weatherParts; // the loop is recorded in this many units [weatherIdx, weatherIdx + weatherParts), masks split evenly
   private static final int[] weatherFrom = new int[WEATHER_MAX_PARTS], weatherTo = new int[WEATHER_MAX_PARTS];
   private static final boolean[] weatherBlendEnd = new boolean[WEATHER_MAX_PARTS]; // each part's glBlendfuncEnabled at its end
   private static final int[] weatherDefersPart = new int[WEATHER_MAX_PARTS]; // deferred calls per part (the check skips frames with any)
   static long weatherSpliced, weatherDropped, weatherNanos;

   private static void recordWeather(int k, int part, int nPlayer, GenericSpriteRenderState real) {
      DrawRecorder r = threadRecorder.get();
      r.batchSim = Config.TILE_RECORD_BATCH_SIM && TileBatch.ON;
      r.fixMovedIfAny();
      LightingDefer.begin(k);
      r.beginUnit(real);
      r.taintN = 0; // (tileRecordLightOrder)
      unitRec[k] = r;
      unitEntryFrom[k] = r.unitEntry;
      unitEvFrom[k] = r.unitEvent;
      unitPostFrom[k] = r.postSize();
      int defers0 = r.defers;
      r.weatherMask = true;
      r.blendEnabled = true; // (the loop sets it before every blend set)
      try {
         zombie.iso.weather.fx.WeatherFxMask.pzoptMaskLoop(nPlayer, weatherFrom[part], weatherTo[part]);
      } finally {
         weatherBlendEnd[part] = r.blendEnabled;
         weatherDefersPart[part] = r.defers - defers0;
         r.weatherMask = false;
         r.endUnit();
         LightingDefer.end();
         unitEntryTo[k] = r.state.numSprites;
         unitEvTo[k] = r.eventCount();
      }
   }

   private static boolean weatherRecorded() {
      for (int p = 0; p < weatherParts; p++) {
         if (unitRec[weatherIdx + p] == null) {
            return false;
         }
      }
      return true;
   }

   /** WeatherFxMask's loop on a recording thread: a call the game thread makes at this place of the stream (0 open door, 1 objects, 2 characters). */
   public static boolean deferMask(int kind, Object mask) {
      DrawRecorder r = DrawRecorder.current();
      if (r == null || !r.weatherMask) {
         return false;
      }
      r.defer(DEFER_MASK + kind, mask, r.blendEnabled ? Boolean.TRUE : Boolean.FALSE);
      return true;
   }

   /**
    * WeatherFxMask.drawFxMask, in place of the mask loop: true when this frame's weather unit was spliced here (the masks
    * are the ones it recorded), false = the stock loop.
    */
   public static boolean spliceWeather(int nPlayer) {
      if (!weatherWaiting || weatherIdx < 0) {
         return false;
      }
      if (zombie.iso.weather.fx.WeatherFxMask.pzoptMaskList(nPlayer) != weatherList || zombie.iso.weather.fx.WeatherFxMask.pzoptMaskCount(nPlayer) != weatherCount) {
         dropWeather();
         return false;
      }
      long t0 = System.nanoTime();
      GenericSpriteRenderState real = DrawRecorder.real();
      DrawRecorder.moveRef = Config.TILE_RECORD_MOVE_REF && GtAb.on(GtAb.TILE_MOVE_REF);
      Check snap = null;
      int defers = 0;
      for (int p = 0; p < weatherParts; p++) {
         defers += weatherDefersPart[p];
      }
      if (Config.DEV_DRAW_LIST_CHECK > 0 && defers == 0 && zombie.iso.IsoCamera.frameState.frameCount % Config.DEV_DRAW_LIST_CHECK == 0) {
         boolean b0 = zombie.core.SpriteRenderer.glBlendfuncEnabled;
         snap = Check.stockRun(() -> zombie.iso.weather.fx.WeatherFxMask.pzoptMaskLoop(nPlayer), real);
         zombie.core.SpriteRenderer.glBlendfuncEnabled = b0;
      }
      Deferred deferred = new Deferred(null);
      DrawRecorder.carryZ = zombie.core.textures.TextureDraw.nextZ;
      DrawRecorder.carryCd = zombie.core.textures.TextureDraw.nextChunkDepth;
      for (int p = 0; p < weatherParts; p++) {
         int k = weatherIdx + p;
         DrawRecorder r = unitRec[k];
         LightingDefer.applyOne(k);
         if (r != null) {
            r.seekPost(unitPostFrom[k]); // (f8-render1: the unit's own postRender entries)
            r.splice(real, deferred, unitEntryFrom[k], unitEntryTo[k], unitEvFrom[k], unitEvTo[k]);
         }
         unitRec[k] = null;
      }
      zombie.core.textures.TextureDraw.nextZ = DrawRecorder.carryZ;
      zombie.core.textures.TextureDraw.nextChunkDepth = DrawRecorder.carryCd;
      zombie.core.SpriteRenderer.glBlendfuncEnabled = weatherBlendEnd[weatherParts - 1]; // where stock's loop left the flag
      if (snap != null) {
         snap.compare(real);
      }
      weatherIdx = -1;
      weatherWaiting = false;
      collectCounters();
      weatherSpliced++;
      weatherNanos += System.nanoTime() - t0;
      return true;
   }

   /** A weather unit nothing took (the mask pass did not run, or its masks changed): its entries go with the recorders' reset. */
   private static void dropWeather() {
      if (!weatherWaiting) {
         return;
      }
      if (weatherIdx >= 0) {
         for (int p = 0; p < weatherParts; p++) {
            unitRec[weatherIdx + p] = null;
         }
      }
      weatherIdx = -1;
      weatherWaiting = false;
      weatherDropped++;
      collectCounters();
   }

   static long timeoutNs() {
      return Config.RECORD_WAIT_TIMEOUT_MS * 1_000_000L;
   }

   /**
    * A recording batch did not finish within recordWaitTimeoutMs: tileRecordParallel is off for the rest of the session
    * (failed), this frame's remaining passes take the stock path. DrawRecorder.recording stays as it is (a worker still in
    * the batch keeps drawing into its own recorder, never into the frame's state); nothing recorded this frame is spliced.
    */
   private static void timedOut(String what) {
      failed = true;
      frameOn = false;
      framePending = false;
      floorsOn = false;
      frameChunks = null;
      frameFloorChunks = null;
      weatherIdx = -1;
      weatherWaiting = false;
      Log.warn("tileRecordParallel: " + what + " did not finish in " + Config.RECORD_WAIT_TIMEOUT_MS + " ms; the stock passes from now on");
   }

   /** FBORenderCell.performRenderTiles after the level loop (and spliceFrameLevel after the last level): the frame's units are done. */
   public static void endFrame() {
      if (!frameOn) {
         return;
      }
      if (framePending) {
         if (!FrameBatch.joinWithin(timeoutNs())) {
            timedOut("the frame's recording batch");
            return;
         }
         DrawRecorder.recording = false;
         framePending = false;
      }
      frameOn = false;
      LightTrace.end();
      frameChunks = null;
      frameFloorChunks = null;
      floorsOn = false;
      for (int k = 0; k < frameUnits; k++) {
         if (weatherIdx < 0 || k < weatherIdx || k >= weatherIdx + weatherParts) {
            unitRec[k] = null;
         }
      }
      if (weatherIdx >= 0 && frameFailure == null && FAIL.failure() == null && weatherRecorded()) { // (gtw-record: a failed frame's weather unit too)
         weatherWaiting = true; // the recorders keep their entries until the mask pass splices (or drops) the weather unit
      } else {
         weatherIdx = -1;
         collectCounters();
      }
      Throwable f = frameFailure != null ? frameFailure : FAIL.failure(); // (gtw-record) a unit's exception, caught in record()
      if (f != null) {
         failed = true;
         FAIL.failedFrames++;
         Log.warn("tileRecordParallel: a unit failed, the stock pass from now on: " + f);
         f.printStackTrace();
      }
   }

   private static void record(FBORenderCell cell, int k, IsoChunk chunk, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms,
         GenericSpriteRenderState real, boolean floor) {
      DrawRecorder r = threadRecorder.get();
      r.batchSim = Config.TILE_RECORD_BATCH_SIM && TileBatch.ON;
      r.fixMovedIfAny(); // the slots the last frame's splices moved out take their spare objects, on this recorder's own thread
      if (Config.DEV_RECORD_STALL_MS > 0 && k == 0 && asyncFrames == 600 && Thread.currentThread() instanceof FrameBatch.Worker) {
         try {
            Thread.sleep(Config.DEV_RECORD_STALL_MS); // devRecordStallMs: a hung unit
         } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
         }
      }
      LightingDefer.begin(k);
      r.beginUnit(real);
      r.taintN = 0; // tileRecordLightOrder
      r.unitZ = z; // devDrawListCheck: the unit's place in stock order (LightTrace)
      r.unitFloor = floor;
      r.unitWx = chunk.wx; // devDrawListTrace
      r.unitWy = chunk.wy;
      unitRec[k] = r;
      unitEntryFrom[k] = r.unitEntry;
      unitEvFrom[k] = r.unitEvent;
      unitPostFrom[k] = r.postSize();
      try {
         if (floor) {
            cell.pzoptRecordChunkTranslucentFloor(chunk, playerIndex, z, floorShader, wallShader, ms);
         } else {
            cell.pzoptRecordChunkTranslucent(chunk, playerIndex, z, floorShader, wallShader, ms);
         }
         if (r.unitNotReady) {
            throw DrawRecorder.NOT_READY; // (gtw-record) a square's water geometry was made on this thread: the stock way at the splice
         }
      } catch (Throwable t) {
         FAIL.thrown(k, t); // (gtw-record) the splice draws it (or the frame) the stock way
      } finally {
         r.endUnit();
         LightingDefer.end();
         unitEntryTo[k] = r.state.numSprites;
         unitEvTo[k] = r.eventCount();
      }
   }

   /** Game thread, at splice time: the deferred draws, through the stock path. */
   private static final class Deferred implements DrawRecorder.Deferred {
      final FBORenderCell cell;

      Deferred(FBORenderCell cell) {
         this.cell = cell;
      }

      @Override
      public void run(int kind, Object a, Object b) {
         if (kind == DEFER_OBJECT) {
            IsoObject o = (IsoObject)a;
            if (o.sprite != null && !o.sprite.pzoptRoofKnown()) {
               o.sprite.getRoofProperties(); // the sprite's lazy roof init, here on the game thread (a window or wall never reaches it on its own path), so the next frame can record it
            }
            boolean outline = b == Boolean.TRUE;
            if (Config.DEV_DRAW_LIST_CHECK > 0) {
               Mirrors.note(o, "drawn at the splice" + (b instanceof LayerIf ? " if its layer holds" : ""));
            }
            if (b instanceof LayerIf li) { // (gtw-record) deferRoofIf: stock's layer test, now
               if (o.getRenderInfo(zombie.iso.IsoCamera.frameState.playerIndex).layer != li.layer()) {
                  return;
               }
               this.cell.pzoptFlushTrees(); // what stock's loop does before a non-tree object of the layer
               outline = li.outline();
            }
            if (outline) {
               this.cell.renderWindowFrameOutline = true;
            }
            this.cell.renderTranslucent((IsoObject)a);
            if (outline) {
               this.cell.renderWindowFrameOutline = false;
            }
         } else if (kind >= DEFER_MASK) {
            zombie.core.SpriteRenderer.glBlendfuncEnabled = b == Boolean.TRUE; // the loop's flag at this point, as stock had it
            zombie.iso.weather.fx.WeatherFxMask.pzoptMaskDeferred(kind - DEFER_MASK, (zombie.iso.weather.fx.WeatherFxMask)a);
         } else {
            this.cell.pzoptRenderItemsTranslucent((IsoGridSquare)a, (IsoGridSquare)b);
         }
      }

      @Override
      public void flushTrees() {
         this.cell.pzoptFlushTrees();
      }
   }

   static long stockPasses, stockPassNanos;

   /** FBORenderCell.renderTranslucentObjects: one stock pass took {@code ns} (the A/B's other half). */
   public static void stockPass(long ns) {
      stockPasses++;
      stockPassNanos += ns;
   }

   public static String describe() {
      String s = "tile record: async frames=" + asyncFrames + " dispatch ms=" + asyncDispatchNanos / 1_000_000L + " join ms=" + asyncJoinNanos / 1_000_000L + " stock passes=" + stockPasses + " stock us/pass=" + (stockPasses == 0 ? 0 : stockPassNanos / 1000L / stockPasses)
         + " recorded us/pass=" + (passes == 0 ? 0 : (recordNanos + spliceNanos) / 1000L / passes) + " passes=" + passes + " units=" + units + " drawn=" + drawn + " defers=" + defers + " conds=" + conds + " kept=" + condsKept
         + " record ms=" + recordNanos / 1_000_000L + " splice ms=" + spliceNanos / 1_000_000L + " floor passes=" + floorPasses + " floor splice ms=" + floorSpliceNanos / 1_000_000L + " weather spliced=" + weatherSpliced + " dropped=" + weatherDropped + " weather ms=" + weatherNanos / 1_000_000L + " model kept: tex=" + modelWhy[0] + " hl=" + modelWhy[1] + " script=" + modelWhy[2] + " load=" + modelWhy[3] + " anim=" + modelWhy[4]
         + (checks > 0 ? " check passes=" + checks + " entries=" + checkEntries + " mismatches=" + checkMismatches + " stock ms=" + stockNanos / 1_000_000L + " tree flushes=" + DrawRecorder.flushes + " that moved the GL cache=" + DrawRecorder.flushStateChanges + " unconverged instance reads=" + unconverged + " lamp alpha writes while recording=" + lampAlphaWrites : "") + " units redone stock=" + FAIL.redone + " failed frames=" + FAIL.failedFrames + " water not ready=" + DrawRecorder.waterNotReady + " light watch refreshes=" + watchRefreshed + " roof layer defers=" + roofLayerDefers + " stale start drawers=" + TileBatch.staleDrawers + " (recorder entries " + TileBatch.staleRecorder + ")"
         + " decals kept=" + DrawRecorder.guessKept + " redone=" + DrawRecorder.guessRedone + " mirror captures=" + DrawRecorder.captures + (checks > 0 ? " checked=" + Mirrors.recordChecks + " wrong=" + Mirrors.recordWrong : "")
         + " lightOrder defers=" + lightOrderDefers + (checks > 0 ? " check late-light differences=" + checkLate : "") + LightTrace.describeTotals();
      if (Config.INSTRUMENT) {
         s += " defer reasons:";
         for (int i = 0; i < REASONS.length; i++) {
            s += " " + REASONS[i] + "=" + reasons.get(i);
         }
         s += " classes:" + deferClasses().entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum())).limit(12)
            .map(e -> " " + e.getKey() + "=" + e.getValue().sum()).collect(java.util.stream.Collectors.joining());
      }
      return s;
   }

   /** The game thread's GL state caches (GLState's), for the check's snapshot and roll-back. */
   static final class GlStates {
      private static IOpenGLState<?>[] all;

      static IOpenGLState<?>[] all() {
         if (all == null) {
            all = new IOpenGLState<?>[]{zombie.core.opengl.GLState.AlphaFunc, zombie.core.opengl.GLState.AlphaTest, zombie.core.opengl.GLState.Blend,
               zombie.core.opengl.GLState.BlendFunc, zombie.core.opengl.GLState.BlendFuncSeparate, zombie.core.opengl.GLState.ColorMask,
               zombie.core.opengl.GLState.DepthFunc, zombie.core.opengl.GLState.DepthMask, zombie.core.opengl.GLState.DepthTest,
               zombie.core.opengl.GLState.ScissorTest, zombie.core.opengl.GLState.StencilFunc, zombie.core.opengl.GLState.StencilMask,
               zombie.core.opengl.GLState.StencilOp, zombie.core.opengl.GLState.StencilTest};
         }
         return all;
      }
   }

   // ---- devDrawListCheck: the stock pass and the recorded one back to back in one frame, compared entry by entry ----

   static final class Check {
      int n0;
      int postRender0;
      int mirrors0 = -1; // the reflectors captured before the stock re-run (-1: a check without one)
      int traceFrom, traceTo; // devDrawListTrace: this stock re-run's events
      int sFrom, sTo; // LightTrace: this stock re-run's object draws
      final ArrayList<Entry> stock = new ArrayList<>();
      IOpenGLState<?>[] glStates;
      IOpenGLState.Value[] glValues;
      boolean[] glDirty;
      final ArrayList<IsoObject> objects = new ArrayList<>();
      final ArrayList<float[]> alphas = new ArrayList<>();

      static Check stock(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms, GenericSpriteRenderState real) {
         return stock(cell, chunks, playerIndex, z, floorShader, wallShader, ms, real, false);
      }

      static Check stock(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floorShader, Shader wallShader, long ms, GenericSpriteRenderState real,
            boolean floor) {
         Check c = new Check();
         c.n0 = real.numSprites;
         DrawRecorder.clearDeferred(c.n0); // (gtw-record) the provenance marks of the recorded list
         c.postRender0 = real.postRender.size();
         c.glStates = GlStates.all();
         c.glValues = new IOpenGLState.Value[c.glStates.length];
         c.glDirty = new boolean[c.glStates.length];
         for (int i = 0; i < c.glStates.length; i++) {
            c.glValues[i] = c.glStates[i].pzoptNewValue();
            c.glDirty[i] = c.glStates[i].pzoptSnapshot(c.glValues[i]);
         }
         for (IsoChunk chunk : chunks) {
            if (chunk == null) {
               continue;
            }
            for (int y = 0; y < 8; y++) {
               for (int x = 0; x < 8; x++) {
                  IsoGridSquare sq = chunk.getGridSquare(x, y, z);
                  if (sq == null) {
                     continue;
                  }
                  for (int k = 0; k < sq.getObjects().size(); k++) {
                     IsoObject o = sq.getObjects().get(k);
                     c.objects.add(o);
                     c.alphas.add(new float[]{o.getAlpha(playerIndex), o.getTargetAlpha(playerIndex)});
                  }
               }
            }
         }
         float nz = TextureDraw.nextZ;
         float ncd = TextureDraw.nextChunkDepth;
         zombie.iso.fboRenderChunk.FBORenderTrees trees = cell.pzoptTreesSnapshot();
         int treeCount = cell.pzoptTreesCount();
         Object tb = TileBatch.snapshot(); // the open tile start and the programs known to say "rigid" (Sway): the rolled-back pass moved both
         Object clean = Sway.cleanSnapshot();
         c.mirrors0 = Mirrors.captureCount();
         long t0 = System.nanoTime();
         c.traceFrom = LightTrace.mark();
         c.sFrom = LightTrace.sMark();
         ArrayList<Object> lightPost = LightTrace.undo(LightTrace.key(z, floor)); // the squares the recording refreshed at or after this pass's place, as before it
         LightTrace.stockRun = true;
         try {
            int kind = floor ? TranslucentIndex.FLOORS : TranslucentIndex.OBJECTS, n = chunks.size();
            for (int i = TranslucentIndex.next(kind, chunks, z, 0, n); i < n; i = TranslucentIndex.next(kind, chunks, z, i + 1, n)) { // loops=B53: as the pass
               IsoChunk chunk = chunks.get(i);
               if (floor) {
                  cell.pzoptRecordChunkTranslucentFloor(chunk, playerIndex, z, floorShader, wallShader, ms);
               } else {
                  cell.pzoptRecordChunkTranslucent(chunk, playerIndex, z, floorShader, wallShader, ms);
               }
            }
            TranslucentIndex.depthEnd(kind, chunks); // loops=B53
         } finally {
            LightTrace.stockRun = false;
            LightTrace.redo(lightPost);
         }
         c.traceTo = LightTrace.mark();
         c.sTo = LightTrace.sMark();
         stockNanos += System.nanoTime() - t0;
         for (int i = c.n0; i < real.numSprites; i++) {
            c.stock.add(new Entry(real.sprite[i], real.style[i]));
         }
         // roll the stock pass back: the frame keeps the recorded one
         for (int i = c.n0; i < real.numSprites; i++) {
            real.sprite[i].drawer = null; // (f8-render1: a rolled-back entry object keeps no drawer: the next entry made in it, a
            real.sprite[i].future = null; // StartShader, showed the stock model drawer as a false "drawer" difference)
         }
         real.numSprites = c.n0;
         while (real.postRender.size() > c.postRender0) {
            real.postRender.remove(real.postRender.size() - 1);
         }
         for (int i = 0; i < c.glStates.length; i++) {
            c.glStates[i].pzoptRestore(c.glValues[i], c.glDirty[i]);
         }
         cell.pzoptTreesRestore(trees, treeCount);
         TileBatch.restore(tb);
         Sway.cleanRestore(clean);
         Mirrors.stockRunDone(c.mirrors0);
         TextureDraw.nextZ = nz;
         TextureDraw.nextChunkDepth = ncd;
         for (int i = 0; i < c.objects.size(); i++) {
            IsoObject o = c.objects.get(i);
            float[] a = c.alphas.get(i);
            o.setAlpha(playerIndex, a[0]);
            o.setTargetAlpha(playerIndex, a[1]);
         }
         return c;
      }

      /** tileRecordWeather's check: the stock run of {@code body} into the frame's list, rolled back (GL caches too). */
      static Check stockRun(Runnable body, GenericSpriteRenderState real) {
         Check c = new Check();
         c.n0 = real.numSprites;
         DrawRecorder.clearDeferred(c.n0); // (gtw-record) the provenance marks of the recorded list
         c.postRender0 = real.postRender.size();
         c.glStates = GlStates.all();
         c.glValues = new IOpenGLState.Value[c.glStates.length];
         c.glDirty = new boolean[c.glStates.length];
         for (int i = 0; i < c.glStates.length; i++) {
            c.glValues[i] = c.glStates[i].pzoptNewValue();
            c.glDirty[i] = c.glStates[i].pzoptSnapshot(c.glValues[i]);
         }
         float nz = TextureDraw.nextZ;
         float ncd = TextureDraw.nextChunkDepth;
         Object tb = TileBatch.snapshot();
         long t0 = System.nanoTime();
         body.run();
         stockNanos += System.nanoTime() - t0;
         for (int i = c.n0; i < real.numSprites; i++) {
            c.stock.add(new Entry(real.sprite[i], real.style[i]));
         }
         for (int i = c.n0; i < real.numSprites; i++) {
            real.sprite[i].drawer = null;
            real.sprite[i].future = null;
         }
         real.numSprites = c.n0;
         while (real.postRender.size() > c.postRender0) {
            real.postRender.remove(real.postRender.size() - 1);
         }
         for (int i = 0; i < c.glStates.length; i++) {
            c.glStates[i].pzoptRestore(c.glValues[i], c.glDirty[i]);
         }
         TileBatch.restore(tb);
         TextureDraw.nextZ = nz;
         TextureDraw.nextChunkDepth = ncd;
         return c;
      }

      /** (gtw-record) entries i-6..i+6 on both sides: type, program, merged start, uniform chain, vertex depth, the start's note, deferral. */
      private String startContext(GenericSpriteRenderState real, int i, int m) {
         StringBuilder ctx = new StringBuilder();
         for (int j = Math.max(0, i - 6); j < Math.min(m, i + 7); j++) {
            Entry se = this.stock.get(j);
            TextureDraw re = real.sprite[this.n0 + j];
            Object dby = this.n0 + j < DrawRecorder.deferredBy.length ? DrawRecorder.deferredBy[this.n0 + j] : null;
            ctx.append(" [").append(j).append(j == i ? "*" : "").append(" stock ").append(se.describe()).append(" | rec ").append(describe(re));
            if (dby != null) {
               ctx.append(" deferred:").append(dby instanceof IsoObject o && o.sprite != null ? o.sprite.name + "@" + o.square.x + "," + o.square.y + "," + o.square.z + " why=" + deferWhy.get(o)
                  : dby.getClass().getSimpleName());
            }
            ctx.append(']');
         }
         return ctx.toString();
      }

      static String describe(TextureDraw t) {
         StringBuilder b = new StringBuilder().append(t.type);
         if (t.type == TextureDraw.Type.glDraw) {
            b.append(' ').append(t.tex instanceof zombie.core.textures.Texture x ? x.getName() : "-").append(" z=").append(t.z).append(" vd=").append(t.pzoptVD);
            if (t.pzoptVD) {
               b.append(" pair=").append(t.pzoptVDFront).append('/').append(t.pzoptVDFar);
            }
         } else {
            b.append('(').append(t.a).append(',').append(t.b).append(')');
            if (t.type == TextureDraw.Type.StartShader) {
               b.append(" vdStart=").append(t.pzoptVDStart).append(" chain=")
                  .append(t.drawer instanceof ShaderUniformSetter u ? "[" + u.pzoptDescribe() + "]" : t.drawer == null ? "none" : t.drawer.getClass().getSimpleName());
               String note = TileBatch.note(t);
               if (note != null) {
                  b.append(" note=").append(note);
               }
            }
         }
         return b.toString();
      }

      void compare(GenericSpriteRenderState real) {
         checks++;
         if (this.mirrors0 >= 0) {
            Mirrors.stockRunCompare(this.mirrors0);
         }
         int n = real.numSprites - this.n0;
         checkEntries += this.stock.size();
         int bad = 0, late = 0;
         String first = null;
         if (n != this.stock.size()) {
            bad++;
            first = "entry count stock=" + this.stock.size() + " recorded=" + n;
         }
         String firstEntry = null;
         int m = Math.min(n, this.stock.size());
         for (int i = 0; i < m; i++) {
            String d = this.stock.get(i).diff(real.sprite[this.n0 + i], real.style[this.n0 + i]);
            if (d != null && n == this.stock.size() && LightTrace.lateSquare(this.sFrom, this.sTo, this.n0 + i) != null) {
               // the native lighting thread wrote this draw's square between the recording and the re-run (LightTrace)
               checkLate++;
               late++;
               LightTrace.explain(this.traceFrom, this.traceTo, this.n0 + i, d, true);
               continue;
            }
            if (d != null) {
               LightTrace.explain(this.traceFrom, this.traceTo, this.n0 + i, d, false);
            }
            if (d != null) {
               bad++;
               if (d.startsWith("draw colours") && watchOn) {
                  TextureDraw rt = real.sprite[this.n0 + i];
                  watchReport(rt.tex == null ? null : rt.tex.getName()); // (gtw-record) the light watch of this sprite's squares
               }
               if (firstEntry == null && d.startsWith("StartShader drawer") && startLogged++ < 12) {
                  firstEntry = "start class around:" + startContext(real, i, m); // (gtw-record) the start class's around-print
               }
               if (first == null) {
                  first = "entry " + i + "/" + m + ": " + d;
               } else if (firstEntry == null && n != this.stock.size()) { // (gtw-record) a count difference: where the lists part
                  StringBuilder ctx = new StringBuilder();
                  for (int j = Math.max(0, i - 4); j < Math.min(m, i + 14); j++) {
                     Entry se = this.stock.get(j);
                     TextureDraw re = real.sprite[this.n0 + j];
                     boolean sd = se.type == TextureDraw.Type.glDraw, rd = re.type == TextureDraw.Type.glDraw;
                     Object dby = this.n0 + j < DrawRecorder.deferredBy.length ? DrawRecorder.deferredBy[this.n0 + j] : null;
                     ctx.append(" [").append(j).append(" stock ").append(se.type).append(sd ? "" : "(" + se.a + "," + se.b + ")").append(sd && se.tex instanceof zombie.core.textures.Texture t ? " " + t.getName() + " z=" + se.z : "")
                        .append(" rec ").append(re.type).append(rd ? "" : "(" + re.a + "," + re.b + ")").append(rd && re.tex != null ? " " + re.tex.getName() + " z=" + re.z : "")
                        .append(dby == null ? "" : " deferred:" + (dby instanceof IsoObject o && o.sprite != null ? o.sprite.name + "@" + o.square : dby.getClass().getSimpleName())).append(']');
                  }
                  ctx.append(" | trees pending at the splice: ").append(DrawRecorder.flushes).append(" folded=").append(TileBatch.folded).append(" cache func now=").append(TileBatch.funcNowDebug());
                  firstEntry = "entry " + i + "/" + m + ": " + d + " around:" + ctx;
               }
            }
         }
         if (bad > 0) {
            checkMismatches += bad;
            boolean count = n != this.stock.size();
            if (count ? countLogged++ < 10 : checkLogged++ < 20) { // (gtw-record: each class its own cap)
               Log.info("tile record check: " + bad + " differences in a pass of " + this.stock.size() + " entries, first: " + first + (firstEntry != null ? "; " + firstEntry : ""));
            }
         }
         if (late > 0 && lateLogged++ < 20) {
            Log.info("tile record check: " + late + " late-light differences in a pass of " + this.stock.size() + " entries (draws of squares the native lighting thread wrote between the recording and the re-run)");
         }
      }
   }

   /** A copy of a TextureDraw's fields (the stock pass's entries are reused by the recorded one). */
   static final class Entry {
      final TextureDraw.Type type;
      final Object style;
      final boolean flipped, singleCol;
      final int a, b, c, d, col0, col1, col2, col3, tex1Col0, tex1Col1, tex1Col2, tex1Col3;
      final float f1, z, chunkDepth;
      final float[] xy, uv, t1, t2, vars;
      final Object tex, tex1, tex2;
      final byte useAttribArray;
      final Class<?> drawerClass;
      final ShaderUniformSetter uniforms;
      final String uniformsText;
      final boolean vd, vdStart; // (gtw-record) the around-print of the start class
      final float vdFront, vdFar;
      final String note;

      Entry(TextureDraw t, Object style) {
         this.type = t.type;
         this.style = style;
         this.flipped = t.flipped;
         this.singleCol = t.singleCol;
         this.a = t.a;
         this.b = t.b;
         this.c = t.c;
         this.d = t.d;
         this.col0 = t.col0;
         this.col1 = t.col1;
         this.col2 = t.col2;
         this.col3 = t.col3;
         this.tex1Col0 = t.tex1Col0;
         this.tex1Col1 = t.tex1Col1;
         this.tex1Col2 = t.tex1Col2;
         this.tex1Col3 = t.tex1Col3;
         this.f1 = t.f1;
         this.z = t.z;
         this.chunkDepth = t.chunkDepth;
         this.xy = new float[]{t.x0, t.x1, t.x2, t.x3, t.y0, t.y1, t.y2, t.y3};
         this.uv = new float[]{t.u0, t.u1, t.u2, t.u3, t.v0, t.v1, t.v2, t.v3};
         this.t1 = new float[]{t.tex1U0, t.tex1U1, t.tex1U2, t.tex1U3, t.tex1V0, t.tex1V1, t.tex1V2, t.tex1V3};
         this.t2 = new float[]{t.tex2U0, t.tex2U1, t.tex2U2, t.tex2U3, t.tex2V0, t.tex2V1, t.tex2V2, t.tex2V3};
         this.vars = t.vars == null ? null : t.vars.clone();
         this.tex = t.tex;
         this.tex1 = t.tex1;
         this.tex2 = t.tex2;
         this.useAttribArray = t.useAttribArray;
         this.drawerClass = t.drawer == null ? null : t.drawer.getClass();
         // a uniform chain is pooled: copy it so the stock entry's chain can be released and reused
         this.uniforms = t.drawer instanceof ShaderUniformSetter u ? u : null;
         this.uniformsText = this.uniforms == null ? null : this.uniforms.pzoptDescribe();
         this.vd = t.pzoptVD;
         this.vdStart = t.pzoptVDStart;
         this.vdFront = t.pzoptVDFront;
         this.vdFar = t.pzoptVDFar;
         this.note = t.type == TextureDraw.Type.StartShader ? TileBatch.note(t) : null;
      }

      String describe() {
         StringBuilder b = new StringBuilder().append(this.type);
         if (this.type == TextureDraw.Type.glDraw) {
            b.append(' ').append(this.tex instanceof zombie.core.textures.Texture x ? x.getName() : "-").append(" z=").append(this.z).append(" vd=").append(this.vd);
            if (this.vd) {
               b.append(" pair=").append(this.vdFront).append('/').append(this.vdFar);
            }
         } else {
            b.append('(').append(this.a).append(',').append(this.b).append(')');
            if (this.type == TextureDraw.Type.StartShader) {
               b.append(" vdStart=").append(this.vdStart).append(" chain=").append(this.uniformsText != null ? "[" + this.uniformsText + "]" : this.drawerClass == null ? "none" : this.drawerClass.getSimpleName());
               if (this.note != null) {
                  b.append(" note=").append(this.note);
               }
            }
         }
         return b.toString();
      }

      String diff(TextureDraw t, Object style) {
         if (t.type != this.type) {
            return "type " + this.type + " vs " + t.type;
         }
         if (style != this.style) {
            return this.type + " style";
         }
         // a TextureDraw is reused: each entry type sets only its own fields, the rest are stale from an earlier use
         switch (this.type) {
            case glDraw:
               return this.diffDraw(t);
            case glDepthFunc: case glEnable: case glDisable: case glStencilMask: case glBlendEquation: case glDepthMask: case glBind:
            case glGenerateMipMaps: case glIgnoreStyles: case glClear:
               return t.a != this.a ? this.type + " a=" + this.a + "/" + t.a : null;
            case glBlendFunc: case glBuffer: case glBindFramebuffer: case FBORenderChunkStart:
               return t.a != this.a || t.b != this.b ? this.type + " args" : null;
            case glStencilFunc: case glStencilOp: case glTexParameteri: case glDoStartFrameFx:
               return t.a != this.a || t.b != this.b || t.c != this.c ? this.type + " args" : null;
            case glBlendFuncSeparate: case glViewport:
               return t.a != this.a || t.b != this.b || t.c != this.c || t.d != this.d ? this.type + " args" : null;
            case glAlphaFunc: case doCoreIntParam:
               return t.a != this.a || Float.floatToIntBits(t.f1) != Float.floatToIntBits(this.f1) ? this.type + " args" : null;
            case glColorMask:
               return t.a != this.a || t.b != this.b || t.c != this.c || Float.floatToIntBits(t.x0) != Float.floatToIntBits(this.xy[0]) ? this.type + " args" : null;
            case StartShader:
               if (t.a != this.a || t.c != this.c) {
                  return "StartShader id=" + this.a + "/" + t.a + " c=" + this.c + "/" + t.c;
               }
               return this.diffDrawer(t);
            case ShaderUpdate:
               if (t.a != this.a || t.b != this.b || t.c != this.c) {
                  return "ShaderUpdate args";
               }
               if (this.c == -1) {
                  return t.d != this.d ? "ShaderUpdate int" : null;
               }
               for (int k = 0; k < Math.min(4, Math.max(0, this.c)); k++) {
                  float a = k == 0 ? t.u0 : k == 1 ? t.u1 : k == 2 ? t.u2 : t.u3;
                  if (Float.floatToIntBits(a) != Float.floatToIntBits(this.uv[k])) {
                     return "ShaderUpdate float " + k;
                  }
               }
               return null;
            default:
               return this.diffDrawer(t);
         }
      }

      private String diffDrawer(TextureDraw t) {
         Class<?> dc = t.drawer == null ? null : t.drawer.getClass();
         if (dc != this.drawerClass) {
            return this.type + " drawer " + this.drawerClass + " vs " + dc;
         }
         if (this.uniforms != null && !this.uniforms.pzoptSameChain((ShaderUniformSetter)t.drawer)) {
            return this.type + " uniforms stock [" + this.uniformsText + "] recorded [" + ((ShaderUniformSetter)t.drawer).pzoptDescribe() + "]";
         }
         return null;
      }

      private String diffDraw(TextureDraw t) {
         if (t.flipped != this.flipped || t.singleCol != this.singleCol || t.useAttribArray != this.useAttribArray) {
            return "draw flags flipped " + this.flipped + "/" + t.flipped + " singleCol " + this.singleCol + "/" + t.singleCol + " attrib " + this.useAttribArray + "/"
               + t.useAttribArray + " tex " + texName(t.tex);
         }
         if (t.col0 != this.col0 || t.col1 != this.col1 || t.col2 != this.col2 || t.col3 != this.col3) {
            return "draw colours " + Integer.toHexString(this.col0) + "/" + Integer.toHexString(t.col0) + " tex " + texName(t.tex);
         }
         if (Float.floatToIntBits(t.z) != Float.floatToIntBits(this.z) || Float.floatToIntBits(t.chunkDepth) != Float.floatToIntBits(this.chunkDepth)) {
            return "draw depth z=" + this.z + "/" + t.z + " chunkDepth=" + this.chunkDepth + "/" + t.chunkDepth + " tex " + texName(t.tex) + " tex1 " + texName(t.tex1);
         }
         if (!same(this.xy, t.x0, t.x1, t.x2, t.x3, t.y0, t.y1, t.y2, t.y3)) {
            return "draw position " + this.xy[0] + "," + this.xy[4] + " vs " + t.x0 + "," + t.y0;
         }
         if (!same(this.uv, t.u0, t.u1, t.u2, t.u3, t.v0, t.v1, t.v2, t.v3)) {
            return "draw uv";
         }
         if (t.tex != this.tex || t.tex1 != this.tex1 || t.tex2 != this.tex2) {
            return "draw texture";
         }
         if (this.tex1 != null && (!same(this.t1, t.tex1U0, t.tex1U1, t.tex1U2, t.tex1U3, t.tex1V0, t.tex1V1, t.tex1V2, t.tex1V3)
            || t.tex1Col0 != this.tex1Col0 || t.tex1Col1 != this.tex1Col1 || t.tex1Col2 != this.tex1Col2 || t.tex1Col3 != this.tex1Col3)) {
            return "draw tex1";
         }
         if (this.tex2 != null && !same(this.t2, t.tex2U0, t.tex2U1, t.tex2U2, t.tex2U3, t.tex2V0, t.tex2V1, t.tex2V2, t.tex2V3)) {
            return "draw tex2";
         }
         return this.diffDrawer(t);
      }

      private static String texName(zombie.core.textures.Texture t) {
         return t == null ? "null" : t.getName();
      }

      private static boolean same(float[] a, float... b) {
         for (int i = 0; i < a.length; i++) {
            if (Float.floatToIntBits(a[i]) != Float.floatToIntBits(b[i])) {
               return false;
            }
         }
         return true;
      }
   }
}
