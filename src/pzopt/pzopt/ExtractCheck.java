package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import zombie.GameTime;
import zombie.characters.IsoGameCharacter;
import zombie.core.opengl.IOpenGLState;
import zombie.core.opengl.Shader;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.iso.fboRenderChunk.FBORenderTrees;
import zombie.iso.sprite.IsoSprite;

/**
 * The frame-packet (extract) rig, {@code devExtractCheck=N} (gtw-extract, 2026-12-04).
 *
 * <p>The question: if the draw list of frame N were recorded beside the update of frame N+1 instead of in front of it,
 * how much of what the draw passes read would that update have changed? Every Nth frame the per-frame translucent tile
 * pass (the largest serial draw pass, stock path only) is recorded three times, into the frame's own draw list each
 * time:
 * <ol>
 * <li>A: at its place in frame N (the real pass; its entries are copied out, per chunk unit and per object);</li>
 * <li>C0: at once after A, from the same inputs (alphas, GL state cache, depth carry put back as they were before A):
 * the control, it must equal A entry for entry, or the rig itself is unsound;</li>
 * <li>C: at the start of frame N+1's world render, after N+1's update has run, with frame N's camera, frame clock, sprite
 * offsets, GL state cache, depth carry and chunk list, and each object's alpha put back to its value before A unless the
 * update wrote it.</li>
 * </ol>
 * C0 and C are rolled back from the draw list at once (as devDrawListCheck does). Every difference between A and C is
 * classified by cause: the chunk left the grid, the unit's square lists or object set changed, the object's square light
 * changed (LightingJNI.update of frame N ran in between), its sprite changed, its alpha was written by the update, or
 * other. The on-screen moving objects of frame N are fingerprinted too (position, facing, alpha, state, square) and
 * compared after N+1's update. Finally the cost of copying what the pass reads into a packet is timed on frame N.
 *
 * <p>Side effects of C: the squares' lazy light refreshes happen a few hundred microseconds earlier in frame N+1 than
 * stock (same values: the native's data only changes at LightingJNI.update); otherwise everything is put back. Dev only.
 */
public final class ExtractCheck {
   private ExtractCheck() {
   }

   public static final int EVERY = Config.DEV_EXTRACT_CHECK;
   public static final boolean ON = EVERY > 0;

   // ---- what one recording of a level's pass holds ----
   static final class Obj {
      IsoObject o;
      int from, to; // entry range (relative to the pass's first entry)
      IsoSprite sprite;
      long light; // the square's light hash after the draw
   }

   static final class Unit {
      IsoChunk chunk;
      boolean gone;
      int from, to, objFrom, objTo;
      int lists; // sizes of the three cached square lists, packed
      int squareObjects; // objects on the unit's listed squares
   }

   static final class Pass {
      final ArrayList<TileRecord.Entry> entries = new ArrayList<>();
      final ArrayList<Unit> units = new ArrayList<>();
      final ArrayList<Obj> objs = new ArrayList<>();
      int trees;
      long ns;
      int n0, post0;
   }

   static final class Level {
      int z, playerIndex;
      ArrayList<IsoChunk> chunks;
      Shader floor, wall;
      long ms;
      IOpenGLState.Value[] gl;
      boolean[] glDirty;
      float nextZ, nextCd;
      ArrayList<IsoObject> alphaObjs = new ArrayList<>();
      float[] pre, post; // alpha, target per object, before and after A
      Pass a;
      boolean tileBatchOpen; // a tile start opened before the pass could take the pass's first tiles (A only; replays start closed)
      int staleSquares; // squares of the pass not yet read by this lighting pass at its start (the refreshes it makes)
      long copyNs; // the packet copy of the pass's inputs, timed
      int copyObjects;
      long lightNs; // the minimal packet: header + the listed squares' light, timed
      int lightSquares;
   }

   static final class Mover {
      IsoMovingObject o;
      float x, y, z, angle, alpha;
      Object state;
      IsoGridSquare sq;
   }

   /** Frame globals the pass reads (the packet's header): camera, clock, sprite offsets. */
   static final class Globals {
      final IsoCamera.FrameState fs = new IsoCamera.FrameState();
      float alphaStep, gox, goy, fpsMul, bias, perObj, mul;
      final float[] cam = new float[23]; // the player camera (zombie.iso.PlayerCamera: offsets, deferred / right-click pan, fixJigglyModels)
      final org.joml.Matrix4f proj = new org.joml.Matrix4f(), mv = new org.joml.Matrix4f();

      void capture() {
         copy(IsoCamera.frameState, this.fs);
         this.alphaStep = IsoSprite.alphaStep;
         this.gox = IsoSprite.globalOffsetX;
         this.goy = IsoSprite.globalOffsetY;
         GameTime gt = GameTime.getInstance();
         this.fpsMul = gt.fpsMultiplier;
         this.bias = gt.multiplierBias;
         this.perObj = gt.perObjectMultiplier;
         this.mul = gt.pzoptMultiplierRaw();
         IsoCamera.cameras[this.fs.playerIndex].pzoptSave(this.cam, this.proj, this.mv);
      }

      void apply() {
         copy(this.fs, IsoCamera.frameState);
         IsoSprite.alphaStep = this.alphaStep;
         IsoSprite.globalOffsetX = this.gox;
         IsoSprite.globalOffsetY = this.goy;
         GameTime gt = GameTime.getInstance();
         gt.fpsMultiplier = this.fpsMul;
         gt.multiplierBias = this.bias;
         gt.perObjectMultiplier = this.perObj;
         gt.pzoptSetMultiplierRaw(this.mul);
         IsoCamera.cameras[this.fs.playerIndex].pzoptLoad(this.cam, this.proj, this.mv);
      }

      boolean sameCamera(Globals o) {
         return java.util.Arrays.equals(this.cam, o.cam) && this.fs.offX == o.fs.offX && this.fs.offY == o.fs.offY && this.fs.zoom == o.fs.zoom;
      }

      static void copy(IsoCamera.FrameState s, IsoCamera.FrameState d) {
         d.frameCount = s.frameCount;
         d.unPausedAccumulator = s.unPausedAccumulator;
         d.paused = s.paused;
         d.playerIndex = s.playerIndex;
         d.camCharacterX = s.camCharacterX;
         d.camCharacterY = s.camCharacterY;
         d.camCharacterZ = s.camCharacterZ;
         d.camCharacter = s.camCharacter;
         d.camCharacterSquare = s.camCharacterSquare;
         d.camCharacterRoom = s.camCharacterRoom;
         d.offX = s.offX;
         d.offY = s.offY;
         d.offscreenWidth = s.offscreenWidth;
         d.offscreenHeight = s.offscreenHeight;
         d.zoom = s.zoom;
      }
   }

   // ---- the frame being captured ----
   private static int decidedFrame = Integer.MIN_VALUE;
   private static boolean armed; // this frame's translucent passes and moving objects are captured
   private static int armedFrame;
   private static Globals globalsA; // (made on first use: IsoCamera is not loaded by the unit test)
   private static boolean globalsTaken;
   private static final ArrayList<Level> levels = new ArrayList<>();
   private static final ArrayList<Mover> movers = new ArrayList<>();
   private static final IdentityHashMap<IsoMovingObject, Boolean> moverSeen = new IdentityHashMap<>();
   private static long moverCopyNs;

   // ---- the pass being recorded (A, C0 or C) ----
   private static Pass rec;
   private static Unit recUnit;
   private static int objDepth;
   private static Obj recObj;
   private static Level capLevel; // the level A is capturing (levelBegin .. levelEnd)
   private static long rigNs; // this frame's rig time (GtAb section x_rig)

   /** IsoWorld.renderInternal, first thing: the replay of the last armed frame (C), then this frame's arming. */
   public static void worldStart() {
      if (!ON) {
         return;
      }
      long t0 = System.nanoTime();
      rec = null; // (a pass that threw last frame leaves nothing recording)
      capLevel = null;
      try {
         int frame = IsoCamera.frameState.frameCount;
         if (!levels.isEmpty() || !movers.isEmpty()) {
            armed = false; // (C sets frame N's frame count back while it runs)
            if (frame == armedFrame + 1) {
               replayAll();
            } else {
               dropped++;
            }
            clear();
         }
         decidedFrame = frame;
         armed = frame % EVERY == 0 && zombie.characters.IsoPlayer.numPlayers == 1 && !TileRecord.active() && Overrides.enabled();
         if (armed) {
            armedFrame = frame;
            globalsTaken = false;
            moverCopyNs = 0L;
         }
      } catch (Throwable t) {
         fail(t);
      } finally {
         rigNs += System.nanoTime() - t0;
      }
   }

   /** Whether this frame is captured (the translucent pass's stock path and the moving-object pass ask). */
   public static boolean armed() {
      return ON && armed && decidedFrame == IsoCamera.frameState.frameCount;
   }

   private static void fail(Throwable t) {
      Log.warn("extract check: failed, off from now on: " + t);
      t.printStackTrace();
      failed = true;
      armed = false;
      clear();
   }

   private static boolean failed;

   private static void clear() {
      levels.clear();
      movers.clear();
      moverSeen.clear();
      armed = false;
   }

   // ---- A: the real pass of frame N ----

   /** FBORenderCell.renderTranslucentObjects' stock path, before the chunk loop of level z. */
   public static void levelBegin(FBORenderCell cell, List<IsoChunk> chunks, int playerIndex, int z, Shader floor, Shader wall, long ms) {
      if (failed) {
         return;
      }
      long t0 = System.nanoTime();
      try {
         if (!globalsTaken) {
            if (globalsA == null) {
               globalsA = new Globals();
            }
            globalsA.capture();
            globalsTaken = true;
         }
         Level L = new Level();
         L.z = z;
         L.playerIndex = playerIndex;
         L.chunks = new ArrayList<>(chunks);
         L.floor = floor;
         L.wall = wall;
         L.ms = ms;
         IOpenGLState<?>[] gs = TileRecord.GlStates.all();
         L.gl = new IOpenGLState.Value[gs.length];
         L.glDirty = new boolean[gs.length];
         for (int i = 0; i < gs.length; i++) {
            L.gl[i] = gs[i].pzoptNewValue();
            L.glDirty[i] = gs[i].pzoptSnapshot(L.gl[i]);
         }
         L.nextZ = TextureDraw.nextZ;
         L.nextCd = TextureDraw.nextChunkDepth;
         for (IsoChunk chunk : L.chunks) {
            if (chunk == null) {
               continue;
            }
            for (int y = 0; y < 8; y++) {
               for (int x = 0; x < 8; x++) {
                  IsoGridSquare sq = chunk.getGridSquare(x, y, z);
                  if (sq == null) {
                     continue;
                  }
                  if (sq.lighting[playerIndex] instanceof zombie.iso.LightingJNI.JNILighting jl && jl.pzoptStale()) {
                     L.staleSquares++;
                  }
                  for (int k = 0; k < sq.getObjects().size(); k++) {
                     L.alphaObjs.add(sq.getObjects().get(k));
                  }
               }
            }
         }
         L.pre = alphas(L.alphaObjs, playerIndex);
         L.tileBatchOpen = TileBatch.ON && TileBatch.openAt(DrawRecorder.real(), DrawRecorder.real().numSprites);
         capLevel = L;
         begin(new Pass());
      } catch (Throwable t) {
         fail(t);
      } finally {
         rigNs += System.nanoTime() - t0;
      }
   }

   /** The stock chunk loop: unit {@code chunk} starts. */
   public static void unitBegin(IsoChunk chunk) {
      Pass p = rec;
      if (p == null) {
         return;
      }
      Unit u = new Unit();
      u.chunk = chunk;
      u.from = DrawRecorder.real().numSprites - p.n0;
      u.objFrom = p.objs.size();
      fillLists(u, chunk, capLevel != null ? capLevel : replayLevel);
      recUnit = u;
   }

   public static void unitEnd() {
      Pass p = rec;
      Unit u = recUnit;
      if (p == null || u == null) {
         return;
      }
      u.to = DrawRecorder.real().numSprites - p.n0;
      u.objTo = p.objs.size();
      p.units.add(u);
      recUnit = null;
   }

   /** FBORenderCell.renderTranslucent(IsoObject), first thing (true when the rig records objects now). */
   public static boolean objBegin(IsoObject o) {
      Pass p = rec;
      if (p == null) {
         return false;
      }
      if (objDepth++ == 0) {
         Obj ob = new Obj();
         ob.o = o;
         ob.sprite = o.getSprite();
         ob.from = DrawRecorder.real().numSprites - p.n0;
         recObj = ob;
      }
      return true;
   }

   public static void objEnd() {
      Pass p = rec;
      if (p == null) {
         return;
      }
      if (--objDepth == 0 && recObj != null) {
         Obj ob = recObj;
         ob.to = DrawRecorder.real().numSprites - p.n0;
         ob.light = lightHash(ob.o.square, IsoCamera.frameState.playerIndex);
         p.objs.add(ob);
         recObj = null;
      }
   }

   /** After the stock chunk loop of the level: A ends; C0 runs at once; the packet copy is timed. */
   public static void levelEnd(FBORenderCell cell) {
      Level L = capLevel;
      if (L == null) {
         return;
      }
      long t0 = System.nanoTime();
      try {
         GenericSpriteRenderState real = DrawRecorder.real();
         L.a = end(real, false);
         L.post = alphas(L.alphaObjs, L.playerIndex);
         capLevel = null;
         // the packet copy of what this pass reads (lists walked, every listed object's fields and its square's light)
         long c0 = System.nanoTime();
         L.copyObjects = copyPacket(L);
         L.copyNs = System.nanoTime() - c0;
         // the minimal packet the replay showed exact: frame globals + the listed squares' light (objects read live)
         c0 = System.nanoTime();
         if (hdr == null) {
            hdr = new Globals();
         }
         hdr.capture();
         L.lightSquares = copyLight(L);
         L.lightNs = System.nanoTime() - c0;
         // C0, the control: the same pass from the same inputs, now
         Pass c = replay(L, false);
         compare(L, c, true);
         levels.add(L);
      } catch (Throwable t) {
         fail(t);
      } finally {
         capLevel = null;
         rec = null;
         rigNs += System.nanoTime() - t0;
      }
   }

   /** FBORenderCell.pzoptRenderOnScreenObject (both paths of the moving-object pass): one drawn moving object of frame N. */
   public static void mover(IsoMovingObject o, int playerIndex) {
      if (failed || movers.size() >= 8192 || moverSeen.put(o, Boolean.TRUE) != null) {
         return;
      }
      long t0 = System.nanoTime();
      Mover m = new Mover();
      m.o = o;
      fingerprint(m, o, playerIndex);
      movers.add(m);
      long dt = System.nanoTime() - t0;
      moverCopyNs += dt;
      rigNs += dt;
   }

   private static void fingerprint(Mover m, IsoMovingObject o, int playerIndex) {
      m.x = o.getX();
      m.y = o.getY();
      m.z = o.getZ();
      m.alpha = o.getAlpha(playerIndex);
      m.sq = o.getCurrentSquare();
      if (o instanceof IsoGameCharacter chr) {
         m.angle = chr.getAnimAngleRadians();
         m.state = chr.getCurrentState();
      }
   }

   // ---- C: frame N+1, after its update ----

   private static Level replayLevel; // the level C / C0 records (unitBegin reads its z)

   private static void replayAll() {
      Globals now = new Globals();
      now.capture();
      cameraMoved += now.sameCamera(globalsA) ? 0 : 1;
      replays++;
      for (int i = 0; i < levels.size(); i++) {
         Level L = levels.get(i);
         Pass c = replay(L, true);
         compare(L, c, false);
      }
      compareMovers();
      write();
   }

   /**
   * One more run of level L's pass into the frame's draw list, rolled back at once. {@code afterUpdate}: frame N+1 (the
   * objects' alpha goes back to its value before A unless the update wrote it); else the control right after A.
   */
   private static Pass replay(Level L, boolean afterUpdate) {
      GenericSpriteRenderState real = DrawRecorder.real();
      FBORenderCell cell = FBORenderCell.instance;
      IOpenGLState<?>[] gs = TileRecord.GlStates.all();
      IOpenGLState.Value[] curV = new IOpenGLState.Value[gs.length];
      boolean[] curD = new boolean[gs.length];
      for (int i = 0; i < gs.length; i++) {
         curV[i] = gs[i].pzoptNewValue();
         curD[i] = gs[i].pzoptSnapshot(curV[i]);
         gs[i].pzoptRestore(L.gl[i], L.glDirty[i]);
      }
      float nz = TextureDraw.nextZ;
      float ncd = TextureDraw.nextChunkDepth;
      Object tb = TileBatch.snapshot();
      TileBatch.closeForReplay();
      TextureDraw.nextZ = L.nextZ;
      TextureDraw.nextChunkDepth = L.nextCd;
      FBORenderTrees savedTrees = FBORenderTrees.current;
      FBORenderTrees.current = FBORenderTrees.alloc();
      FBORenderTrees.current.init();
      boolean savedTo = cell.renderTranslucentOnly;
      boolean savedWfo = cell.renderWindowFrameOutline;
      cell.renderTranslucentOnly = true;
      cell.renderWindowFrameOutline = false;
      Globals saved = null;
      if (afterUpdate) {
         saved = new Globals();
         saved.capture();
         globalsA.apply();
      }
      int p = L.playerIndex;
      float[] cur = alphas(L.alphaObjs, p);
      int touched = 0;
      for (int i = 0; i < L.alphaObjs.size(); i++) {
         IsoObject o = L.alphaObjs.get(i);
         boolean same = cur[2 * i] == L.post[2 * i] && cur[2 * i + 1] == L.post[2 * i + 1];
         if (same) {
            o.setAlpha(p, L.pre[2 * i]);
            o.setTargetAlpha(p, L.pre[2 * i + 1]);
         } else {
            touched++;
         }
      }
      if (afterUpdate) {
         alphaTouched += touched;
         alphaObjects += L.alphaObjs.size();
      }
      replayLevel = L;
      begin(new Pass());
      Pass out = null;
      long t0 = System.nanoTime();
      try {
         for (int i = 0; i < L.chunks.size(); i++) {
            IsoChunk ch = L.chunks.get(i);
            boolean gone = ch == null || IsoWorld.instance.currentCell.getChunk(ch.wx, ch.wy) != ch;
            unitBegin(gone ? null : ch); // (a chunk that left the grid may be recycled: not read at all)
            if (!gone) {
               cell.pzoptRecordChunkTranslucent(ch, p, L.z, L.floor, L.wall, L.ms);
            }
            if (recUnit != null) {
               recUnit.gone = gone;
            }
            unitEnd();
         }
      } finally {
         replayNs += System.nanoTime() - t0;
         out = end(real, true);
         replayLevel = null;
         FBORenderTrees.current.postRender(); // (the pass's last tree batch: never drawn, back to the pool)
         FBORenderTrees.current = savedTrees;
         cell.renderTranslucentOnly = savedTo;
         cell.renderWindowFrameOutline = savedWfo;
         TextureDraw.nextZ = nz;
         TextureDraw.nextChunkDepth = ncd;
         TileBatch.restore(tb);
         for (int i = 0; i < gs.length; i++) {
            gs[i].pzoptRestore(curV[i], curD[i]);
         }
         for (int i = 0; i < L.alphaObjs.size(); i++) {
            IsoObject o = L.alphaObjs.get(i);
            o.setAlpha(p, cur[2 * i]);
            o.setTargetAlpha(p, cur[2 * i + 1]);
         }
         if (saved != null) {
            saved.apply();
         }
      }
      return out;
   }

   private static void begin(Pass p) {
      p.n0 = DrawRecorder.real().numSprites;
      p.post0 = DrawRecorder.real().postRender.size();
      p.ns = System.nanoTime();
      rec = p;
      recUnit = null;
      recObj = null;
      objDepth = 0;
   }

   /** The recording ends: its entries copied out; {@code rollBack}: removed from the draw list again. */
   private static Pass end(GenericSpriteRenderState real, boolean rollBack) {
      Pass p = rec;
      rec = null;
      p.ns = System.nanoTime() - p.ns;
      p.trees = FBORenderTrees.current == null ? 0 : FBORenderCell.instance.pzoptTreesCount();
      int postRender0 = p.post0;
      for (int i = p.n0; i < real.numSprites; i++) {
         p.entries.add(new TileRecord.Entry(real.sprite[i], real.style[i]));
      }
      if (rollBack) {
         for (int i = p.n0; i < real.numSprites; i++) {
            real.sprite[i].drawer = null;
            real.sprite[i].future = null;
         }
         real.numSprites = p.n0;
         while (real.postRender.size() > postRender0) {
            real.postRender.remove(real.postRender.size() - 1);
         }
      }
      return p;
   }

   private static void fillLists(Unit u, IsoChunk chunk, Level L) {
      if (chunk == null || L == null) {
         return;
      }
      FBORenderLevels rl = chunk.getRenderLevels(L.playerIndex);
      List<IsoGridSquare> a = rl.getCachedSquares_TranslucentNonFloor(L.z);
      List<IsoGridSquare> b = rl.getCachedSquares_Items(L.z);
      List<IsoGridSquare> c = rl.getCachedSquares_CutawayWindowFrames(L.z);
      u.lists = a.size() | b.size() << 10 | c.size() << 20;
      int n = 0;
      for (int i = 0; i < a.size(); i++) {
         n += a.get(i).getObjects().size();
      }
      u.squareObjects = n;
   }

   private static float[] alphas(ArrayList<IsoObject> objs, int p) {
      float[] v = new float[objs.size() * 2];
      for (int i = 0; i < objs.size(); i++) {
         IsoObject o = objs.get(i);
         v[2 * i] = o.getAlpha(p);
         v[2 * i + 1] = o.getTargetAlpha(p);
      }
      return v;
   }

   private static long lightHash(IsoGridSquare sq, int p) {
      if (sq == null) {
         return 0L;
      }
      return sq.lighting[p] instanceof zombie.iso.LightingJNI.JNILighting jl ? jl.pzoptLightHash() : 1L;
   }

   // ---- the packet copy (its cost) ----
   private static Object[] pkRef = new Object[4096];
   private static float[] pkF = new float[4096 * 4];
   private static long[] pkL = new long[4096];

   private static int copyPacket(Level L) {
      int n = 0;
      int p = L.playerIndex;
      for (int i = 0; i < L.chunks.size(); i++) {
         IsoChunk chunk = L.chunks.get(i);
         if (chunk == null) {
            continue;
         }
         FBORenderLevels rl = chunk.getRenderLevels(p);
         if (!rl.isOnScreen(L.z)) {
            continue;
         }
         n = copyList(rl.getCachedSquares_TranslucentNonFloor(L.z), n, p);
         n = copyList(rl.getCachedSquares_Items(L.z), n, p);
         n = copyList(rl.getCachedSquares_CutawayWindowFrames(L.z), n, p);
      }
      return n;
   }

   private static Globals hdr;
   private static float[] lkF = new float[4096 * 4];
   private static int[] lkI = new int[4096 * 9];

   private static int copyLight(Level L) {
      int n = 0;
      int p = L.playerIndex;
      for (int i = 0; i < L.chunks.size(); i++) {
         IsoChunk chunk = L.chunks.get(i);
         if (chunk == null) {
            continue;
         }
         FBORenderLevels rl = chunk.getRenderLevels(p);
         if (!rl.isOnScreen(L.z)) {
            continue;
         }
         n = copyLightList(rl.getCachedSquares_TranslucentNonFloor(L.z), n, p);
         n = copyLightList(rl.getCachedSquares_Items(L.z), n, p);
         n = copyLightList(rl.getCachedSquares_CutawayWindowFrames(L.z), n, p);
      }
      return n;
   }

   private static int copyLightList(List<IsoGridSquare> squares, int n, int p) {
      for (int i = 0; i < squares.size(); i++) {
         if (squares.get(i).lighting[p] instanceof zombie.iso.LightingJNI.JNILighting jl) {
            if (n + 1 > lkF.length / 4) {
               lkF = java.util.Arrays.copyOf(lkF, lkF.length * 2);
               lkI = java.util.Arrays.copyOf(lkI, lkI.length * 2);
            }
            jl.pzoptCopyLight(lkF, 4 * n, lkI, 9 * n);
            n++;
         }
      }
      return n;
   }

   private static int copyList(List<IsoGridSquare> squares, int n, int p) {
      for (int i = 0; i < squares.size(); i++) {
         IsoGridSquare sq = squares.get(i);
         long light = lightHash(sq, p);
         List<IsoObject> objs = sq.getObjects();
         for (int k = 0; k < objs.size(); k++) {
            IsoObject o = objs.get(k);
            if (n * 2 + 2 > pkRef.length) {
               pkRef = java.util.Arrays.copyOf(pkRef, pkRef.length * 2);
               pkF = java.util.Arrays.copyOf(pkF, pkF.length * 2);
               pkL = java.util.Arrays.copyOf(pkL, pkL.length * 2);
            }
            pkRef[2 * n] = o;
            pkRef[2 * n + 1] = o.getSprite();
            pkF[4 * n] = o.getAlpha(p);
            pkF[4 * n + 1] = o.getTargetAlpha(p);
            pkF[4 * n + 2] = o.getRenderInfo(p).layer.ordinal();
            pkF[4 * n + 3] = o.sx;
            pkL[n] = light;
            n++;
         }
      }
      return n;
   }

   // ---- comparison and causes ----
   // totals since the last write (C = after the update, K = the control C0)
   static long checks, replays, dropped, cameraMoved, alphaTouched, alphaObjects;
   static long kEntries, kDiff, kUnitsDiff;
   static long cEntries, cDiff, cUnits, cUnitsDiff, cObjs, cObjsDiff;
   static long causeGone, causeLists, causeObjSet, causeCount, causeLight, causeSprite, causeAlpha, causeOther, causeNonObj;
   static long objLight, objSprite, objAlpha, objOther, objsLightChanged, causeEffects, objEffects;
   static long trees, treesDiff, tileBatchOpenLevels;
   static long passNs, replayNs, copyNs, copyObjects, staleSquares, squaresListed, lightNs, lightSquares;
   static long mv, mvGone, mvMoved, mvTurned, mvAlpha, mvState, mvSquare, mvSame, mvCopyNs;
   private static final java.util.HashMap<String, long[]> diffKinds = new java.util.HashMap<>();
   private static final java.util.HashMap<String, long[]> diffClasses = new java.util.HashMap<>();
   private static int logged;

   private static void compare(Level L, Pass c, boolean control) {
      Pass a = L.a;
      if (control && L.tileBatchOpen) {
         tileBatchOpenLevels++;
      }
      if (control) {
         kEntries += a.entries.size();
         for (int u = 0; u < a.units.size(); u++) {
            Unit ua = a.units.get(u), uc = c.units.get(u);
            int d = unitDiff(a, c, ua, uc, null);
            kDiff += d;
            kUnitsDiff += d > 0 ? 1 : 0;
            if (d > 0 && logged++ < 20) {
               Log.info("extract check: CONTROL differs in a unit of " + (ua.to - ua.from) + " entries: " + firstDiff(a, c, ua, uc));
            }
         }
         return;
      }
      checks++;
      passNs += a.ns;
      copyNs += L.copyNs;
      copyObjects += L.copyObjects;
      lightNs += L.lightNs;
      lightSquares += L.lightSquares;
      staleSquares += L.staleSquares;
      cEntries += a.entries.size();
      trees += a.trees;
      treesDiff += a.trees != c.trees ? 1 : 0;
      for (int u = 0; u < a.units.size(); u++) {
         Unit ua = a.units.get(u), uc = c.units.get(u);
         int n = ua.to - ua.from;
         cUnits++;
         cObjs += ua.objTo - ua.objFrom;
         if (uc.gone) {
            if (n > 0) {
               cUnitsDiff++;
               cDiff += n;
               causeGone += n;
               cObjsDiff += ua.objTo - ua.objFrom;
            }
            continue;
         }
         boolean sameObjs = ua.objTo - ua.objFrom == uc.objTo - uc.objFrom;
         for (int k = 0; sameObjs && k < ua.objTo - ua.objFrom; k++) {
            sameObjs = a.objs.get(ua.objFrom + k).o == c.objs.get(uc.objFrom + k).o;
         }
         int nc = uc.to - uc.from;
         if (!sameObjs || n != nc) {
            int d = Math.max(n, nc);
            cUnitsDiff++;
            cDiff += d;
            cObjsDiff += Math.max(ua.objTo - ua.objFrom, uc.objTo - uc.objFrom);
            if (ua.lists != uc.lists) {
               causeLists += d; // the chunk level's square lists changed (a re-bake rebuilt them)
            } else if (ua.squareObjects != uc.squareObjects || !sameObjs) {
               causeObjSet += d; // objects added / removed / reordered on the listed squares
            } else {
               causeCount += d; // same objects, a different number of entries
            }
            if (logged++ < 20) {
               Log.info("extract check: unit structure differs: entries " + n + "/" + nc + " objects " + (ua.objTo - ua.objFrom) + "/" + (uc.objTo - uc.objFrom) + " lists " + ua.lists + "/" + uc.lists);
            }
            continue;
         }
         int d = unitDiff(a, c, ua, uc, L);
         if (d > 0) {
            cUnitsDiff++;
            cDiff += d;
         }
         // per object: what changed between A and C (whether or not its entries differ)
         for (int k = 0; k < ua.objTo - ua.objFrom; k++) {
            Obj oa = a.objs.get(ua.objFrom + k), oc = c.objs.get(uc.objFrom + k);
            if (oa.light != oc.light) {
               objsLightChanged++;
            }
         }
      }
   }

   /** Entries of unit ua (in a) and uc (in c) that differ, attributed to their object's cause when L is given. */
   private static int unitDiff(Pass a, Pass c, Unit ua, Unit uc, Level L) {
      int n = ua.to - ua.from;
      if (n != uc.to - uc.from) {
         return Math.max(n, uc.to - uc.from);
      }
      int d = 0;
      int k = ua.objFrom;
      Obj lastCounted = null;
      for (int i = 0; i < n; i++) {
         String why = diff(a.entries.get(ua.from + i), c.entries.get(uc.from + i));
         if (why == null) {
            continue;
         }
         d++;
         if (L == null) {
            continue;
         }
         int idx = ua.from + i;
         while (k < ua.objTo && a.objs.get(k).to <= idx) {
            k++;
         }
         String kind = why.split(" ")[0] + (why.startsWith("draw ") ? " " + why.split(" ")[1] : "");
         count(diffKinds, kind);
         if (k < ua.objTo && a.objs.get(k).from <= idx) {
            Obj oa = a.objs.get(k);
            Obj oc = c.objs.get(uc.objFrom + (k - ua.objFrom));
            String cause;
            if (oa.light != oc.light) {
               causeLight++;
               cause = "light";
            } else if (oa.sprite != oc.sprite) {
               causeSprite++;
               cause = "sprite";
            } else if (alphaWritten(L, oa.o)) {
               causeAlpha++;
               cause = "alpha";
            } else if (oa.o.getWindRenderEffects() != null || oa.o.getObjectRenderEffects() != null) {
               causeEffects++; // the object's render effects (wind sway, shake): their offsets step in the update
               cause = "effects";
            } else {
               causeOther++;
               cause = "other";
            }
            if (oa != lastCounted) {
               lastCounted = oa;
               cObjsDiff++;
               switch (cause) {
                  case "light" -> objLight++;
                  case "sprite" -> objSprite++;
                  case "alpha" -> objAlpha++;
                  case "effects" -> objEffects++;
                  default -> objOther++;
               }
               count(diffClasses, oa.o.getClass().getSimpleName() + ":" + cause);
               if (cause.equals("other") && logged++ < 40) {
                  TileRecord.Entry xa = a.entries.get(ua.from + i), xc = c.entries.get(uc.from + i);
                  Log.info("extract check: other difference on " + oa.o.getClass().getSimpleName() + " " + (oa.sprite == null ? "" : oa.sprite.getName()) + ": " + why
                     + " dx=" + (xc.xy[0] - xa.xy[0]) + " dy=" + (xc.xy[4] - xa.xy[4]) + " dcol0=" + Integer.toHexString(xa.col0) + "/" + Integer.toHexString(xc.col0));
               }
            }
         } else {
            causeNonObj++;
         }
      }
      return d;
   }

   /** Two copied entries (TileRecord.Entry), compared as devDrawListCheck compares an entry with a live one: null = the same. */
   static String diff(TileRecord.Entry x, TileRecord.Entry y) {
      if (x.type != y.type) {
         return "type " + x.type + " vs " + y.type;
      }
      if (x.style != y.style) {
         return x.type + " style";
      }
      switch (x.type) {
         case glDraw:
            if (x.flipped != y.flipped || x.singleCol != y.singleCol || x.useAttribArray != y.useAttribArray) {
               return "draw flags";
            }
            if (x.col0 != y.col0 || x.col1 != y.col1 || x.col2 != y.col2 || x.col3 != y.col3) {
               return (x.col0 & 0xFFFFFF) != (y.col0 & 0xFFFFFF) || (x.col1 & 0xFFFFFF) != (y.col1 & 0xFFFFFF) || (x.col2 & 0xFFFFFF) != (y.col2 & 0xFFFFFF)
                  || (x.col3 & 0xFFFFFF) != (y.col3 & 0xFFFFFF) ? "draw colours" : "draw alpha";
            }
            if (Float.floatToIntBits(x.z) != Float.floatToIntBits(y.z) || Float.floatToIntBits(x.chunkDepth) != Float.floatToIntBits(y.chunkDepth)) {
               return "draw depth";
            }
            if (!java.util.Arrays.equals(x.xy, y.xy)) {
               return "draw position";
            }
            if (!java.util.Arrays.equals(x.uv, y.uv)) {
               return "draw uv";
            }
            if (x.tex != y.tex || x.tex1 != y.tex1 || x.tex2 != y.tex2) {
               return "draw texture";
            }
            if (x.tex1 != null && (!java.util.Arrays.equals(x.t1, y.t1) || x.tex1Col0 != y.tex1Col0 || x.tex1Col1 != y.tex1Col1 || x.tex1Col2 != y.tex1Col2 || x.tex1Col3 != y.tex1Col3)) {
               return "draw tex1";
            }
            if (x.tex2 != null && !java.util.Arrays.equals(x.t2, y.t2)) {
               return "draw tex2";
            }
            return drawerDiff(x, y);
         case glDepthFunc: case glEnable: case glDisable: case glStencilMask: case glBlendEquation: case glDepthMask: case glBind:
         case glGenerateMipMaps: case glIgnoreStyles: case glClear:
            return x.a != y.a ? "state " + x.type : null;
         case glBlendFunc: case glBuffer: case glBindFramebuffer: case FBORenderChunkStart:
            return x.a != y.a || x.b != y.b ? "state " + x.type : null;
         case glStencilFunc: case glStencilOp: case glTexParameteri: case glDoStartFrameFx:
            return x.a != y.a || x.b != y.b || x.c != y.c ? "state " + x.type : null;
         case glBlendFuncSeparate: case glViewport:
            return x.a != y.a || x.b != y.b || x.c != y.c || x.d != y.d ? "state " + x.type : null;
         case glAlphaFunc: case doCoreIntParam:
            return x.a != y.a || Float.floatToIntBits(x.f1) != Float.floatToIntBits(y.f1) ? "state " + x.type : null;
         case glColorMask:
            return x.a != y.a || x.b != y.b || x.c != y.c || Float.floatToIntBits(x.xy[0]) != Float.floatToIntBits(y.xy[0]) ? "state " + x.type : null;
         case StartShader:
            if (x.a != y.a || x.c != y.c) {
               return "shader id";
            }
            return drawerDiff(x, y);
         case ShaderUpdate:
            if (x.a != y.a || x.b != y.b || x.c != y.c) {
               return "shader update";
            }
            if (x.c == -1) {
               return x.d != y.d ? "shader update" : null;
            }
            for (int k = 0; k < Math.min(4, Math.max(0, x.c)); k++) {
               if (Float.floatToIntBits(x.uv[k]) != Float.floatToIntBits(y.uv[k])) {
                  return "shader update";
               }
            }
            return null;
         default:
            return drawerDiff(x, y);
      }
   }

   private static String drawerDiff(TileRecord.Entry x, TileRecord.Entry y) {
      if (x.drawerClass != y.drawerClass) {
         return "drawer class";
      }
      if (!java.util.Objects.equals(x.uniformsText, y.uniformsText)) {
         return "drawer uniforms";
      }
      return null;
   }

   private static boolean alphaWritten(Level L, IsoObject o) {
      int i = L.alphaObjs.indexOf(o);
      if (i < 0) {
         return false;
      }
      int p = L.playerIndex;
      return o.getAlpha(p) != L.post[2 * i] || o.getTargetAlpha(p) != L.post[2 * i + 1];
   }

   private static String firstDiff(Pass a, Pass c, Unit ua, Unit uc) {
      int n = ua.to - ua.from;
      if (n != uc.to - uc.from) {
         return "entry count " + n + "/" + (uc.to - uc.from);
      }
      for (int i = 0; i < n; i++) {
         String w = diff(a.entries.get(ua.from + i), c.entries.get(uc.from + i));
         if (w != null) {
            return "entry " + i + ": " + w;
         }
      }
      return "?";
   }

   private static void count(java.util.HashMap<String, long[]> m, String k) {
      m.computeIfAbsent(k, x -> new long[1])[0]++;
   }

   private static void compareMovers() {
      int p = IsoCamera.frameState.playerIndex;
      Mover now = new Mover();
      mvCopyNs += moverCopyNs;
      for (int i = 0; i < movers.size(); i++) {
         Mover m = movers.get(i);
         mv++;
         IsoMovingObject o = m.o;
         if (!o.isExistInTheWorld() || o.getCurrentSquare() == null) {
            mvGone++;
            continue;
         }
         fingerprint(now, o, p);
         boolean moved = now.x != m.x || now.y != m.y || now.z != m.z;
         boolean turned = now.angle != m.angle;
         boolean alpha = now.alpha != m.alpha;
         boolean state = now.state != m.state;
         boolean square = now.sq != m.sq;
         mvMoved += moved ? 1 : 0;
         mvTurned += turned ? 1 : 0;
         mvAlpha += alpha ? 1 : 0;
         mvState += state ? 1 : 0;
         mvSquare += square ? 1 : 0;
         mvSame += !moved && !turned && !alpha && !state && !square ? 1 : 0;
      }
   }

   // ---- output: one row per check in pzopt-extract.out ----
   private static java.io.Writer out;

   private static void write() {
      try {
         if (out == null) {
            java.io.File f = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-extract.out");
            out = new java.io.BufferedWriter(new java.io.FileWriter(f, false));
            out.write("# devExtractCheck " + EVERY + ": one row per checked frame (frame N's translucent pass A vs its re-run C after frame N+1's update; K = the control re-run right after A)\n");
            out.write("# epoch_ms levels camMoved kEntries kDiff kUnitsDiff entries diff units unitsDiff objs objsDiff gone lists objSet count light sprite alpha other nonObj objLight objSprite objAlpha objOther objsLightChanged alphaTouched alphaObjects trees treesDiff passNs replayNs copyNs copyObjects staleSquares movers mvGone mvMoved mvTurned mvAlpha mvState mvSquare mvSame mvCopyNs tileBatchOpen lightNs lightSquares effects objEffects\n");
         }
         StringBuilder sb = new StringBuilder(256);
         sb.append(System.currentTimeMillis()).append(' ').append(levels.size()).append(' ').append(cameraMoved);
         long[] v = {kEntries, kDiff, kUnitsDiff, cEntries, cDiff, cUnits, cUnitsDiff, cObjs, cObjsDiff, causeGone, causeLists, causeObjSet, causeCount, causeLight, causeSprite,
            causeAlpha, causeOther, causeNonObj, objLight, objSprite, objAlpha, objOther, objsLightChanged, alphaTouched, alphaObjects, trees, treesDiff, passNs, replayNs, copyNs,
            copyObjects, staleSquares, mv, mvGone, mvMoved, mvTurned, mvAlpha, mvState, mvSquare, mvSame, mvCopyNs, tileBatchOpenLevels, lightNs, lightSquares, causeEffects, objEffects};
         for (long x : v) {
            sb.append(' ').append(x);
         }
         sb.append('\n');
         out.write(sb.toString());
         if (replays % 20 == 0) {
            StringBuilder k = new StringBuilder("# kinds");
            diffKinds.forEach((key, c) -> k.append(' ').append(key.replace(' ', '_')).append('=').append(c[0]));
            k.append("\n# classes");
            diffClasses.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).limit(24)
               .forEach(e -> k.append(' ').append(e.getKey()).append('=').append(e.getValue()[0]));
            out.write(k.append('\n').toString());
         }
         out.flush();
      } catch (java.io.IOException e) {
         Log.warn("extract check: " + e);
      }
      cameraMoved = 0;
      kEntries = kDiff = kUnitsDiff = cEntries = cDiff = cUnits = cUnitsDiff = cObjs = cObjsDiff = 0;
      causeGone = causeLists = causeObjSet = causeCount = causeLight = causeSprite = causeAlpha = causeOther = causeNonObj = 0;
      objLight = objSprite = objAlpha = objOther = objsLightChanged = alphaTouched = alphaObjects = trees = treesDiff = 0;
      passNs = replayNs = copyNs = copyObjects = staleSquares = lightNs = lightSquares = causeEffects = objEffects = 0;
      mv = mvGone = mvMoved = mvTurned = mvAlpha = mvState = mvSquare = mvSame = mvCopyNs = tileBatchOpenLevels = 0;
   }

   /** GtAb section x_rig: the rig's own time this frame (taken out of the frame map's readings). */
   public static long takeRigNs() {
      long v = rigNs;
      rigNs = 0L;
      return v;
   }
}
