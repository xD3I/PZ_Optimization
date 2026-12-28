package pzopt;

import java.util.ArrayList;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.IOpenGLState;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;

/**
 * One tile draw unit's recorded draw list (tileRecordParallel, docs/plan-louisville-120-structural.md change A).
 *
 * <p>While a thread records a unit, {@code SpriteRendererStates.getPopulatingActiveState} hands it this recorder's own
 * {@link RecState} instead of the frame's populating state, and {@code IOpenGLState.set} checks this recorder's own GL
 * state cache instead of the game thread's. The game thread then splices the unit into the populating state in stock
 * order ({@link #splice}): the entries move over by reference, and the stream that comes out is the one the stock
 * pass would have written, entry for entry:
 *
 * <ul>
 * <li>The first set of a GL state in a segment is <em>conditional</em>: the recorder cannot know the game thread's
 * cache at that point of the stream, so it records only the value, and the splice runs the stock set there against the
 * game thread's cache (issuing the entry when stock would have).</li>
 * <li>An object a recording thread may not draw is <em>deferred</em>: the recorder notes it, and the splice draws it
 * on the game thread, through the stock path, at its place in the stream. Before it, the game thread's GL cache takes
 * every value the segment set; after it, the recorder's cache counts as unknown again (the deferred object may have
 * changed any state), so the next sets are conditional.</li>
 * <li>A tree flush point: where stock would draw the pending tree batch before a non-tree object
 * ({@code FBORenderCell.renderTranslucent(square, layer)}), the recorder notes it and the splice flushes the game
 * thread's {@code FBORenderTrees.current} there (trees are deferred, so pending trees only exist on the game thread).</li>
 * </ul>
 */
public final class DrawRecorder {
   /** tileRecordMoveRef: this splice moves the translucent units' entry objects instead of copying them (TileRecord sets it per pass). */
   public static boolean moveRef;
   /** IndieGL: SpriteRenderer.glBlendfuncEnabled as the calling thread sees it (a weather-mask recorder keeps its own). */
   public static boolean blendEnabled() {
      if (recording) {
         DrawRecorder r = current();
         if (r != null && r.weatherMask) {
            return r.blendEnabled;
         }
      }
      return SpriteRenderer.glBlendfuncEnabled;
   }

   /** WeatherFxMask's loop: true when the calling thread records the weather mask (the flag is the recorder's). */
   public static boolean setBlendEnabled(boolean v) {
      if (recording) {
         DrawRecorder r = current();
         if (r != null && r.weatherMask) {
            r.blendEnabled = v;
            return true;
         }
      }
      return false;
   }

   /** TileBatch.start: the calling thread records a translucent unit with tileRecordBatchSim (its tile starts stay raw). */
   public static boolean onBatchSimRecorder() {
      DrawRecorder r = current();
      return r != null && r.batchSim;
   }

   /** True while units are being recorded this frame (the game thread sets it around the recording). */
   public static volatile boolean recording;
   private static DrawRecorder gameThreadRecorder; // the unit the game thread is recording (its share of a batch, or every unit with devTileRecordSerial)
   private static Thread gameThread;

   private static int glSlots; // IOpenGLState instances: each gets a slot in every recorder's cache

   /** IOpenGLState's constructor: the next cache slot. */
   public static synchronized int nextGlSlot() {
      return glSlots++;
   }

   /** The populating state the calling thread records into, or null when it records nothing (stock path). */
   public static GenericSpriteRenderState stateForThread() {
      DrawRecorder r = current();
      return r == null ? null : r.state;
   }

   /** The calling thread's recorder while it records a unit, else null (IndieGL keeps its temps there). */
   public static DrawRecorder currentRecorder() {
      return current();
   }

   /** Whether the calling thread records a unit now (it uses its own scratch instead of the game's statics). */
   public static boolean onRecordingThread() {
      return current() != null;
   }

   static DrawRecorder current() {
      Thread t = Thread.currentThread();
      if (t instanceof FrameBatch.Worker w) {
         return (DrawRecorder)w.drawRecorder;
      }
      return t == gameThread ? gameThreadRecorder : null;
   }

   /** Binds {@code r} to the calling thread (null unbinds). */
   static void bind(DrawRecorder r) {
      Thread t = Thread.currentThread();
      if (t instanceof FrameBatch.Worker w) {
         w.drawRecorder = r;
      } else {
         gameThread = t;
         gameThreadRecorder = r;
      }
   }

   /** IOpenGLState.set on a recording thread: true when this recorder took the set (the game thread's cache is untouched). */
   public static boolean glSet(IOpenGLState<?> s, IOpenGLState.Value value) {
      DrawRecorder r = current();
      if (r == null) {
         return false;
      }
      r.set(s, value);
      return true;
   }

   // ---- the recorder ----

   /** A recorder's draw list: the stock render state code, appending to its own arrays. */
   static final class RecState extends GenericSpriteRenderState {
      RecState() {
         super(-1);
      }
   }

   final RecState state = new RecState();
   public Object indieGlTemps; // IndieGL's temps for this recorder's thread (IndieGL owns the type)
   public Object isoSpriteScratch, isoObjectScratch, cellScratch, isoGridSquareScratch;
   RenderScratch renderScratch; // the thread's draw modifiers / wall shapers (pzopt.RenderScratch) // IsoSprite's / IsoObject's / FBORenderCell's draw scratch (each class owns its type)
   public float nextZ, nextChunkDepth; // TextureDraw's depth of the next draw on this thread
   private boolean zTouched, cdTouched; // set or taken since the segment started (else the next draw takes what stock left before the segment)
   public Object uniformPool; // ShaderUniformSetter's free list of this recorder (refilled on the game thread before each pass)
   public int uniformPoolSize;
   boolean windowFrameOutline; // FBORenderCell.renderWindowFrameOutline on this recording thread
   public zombie.iso.IsoObject lowestCutawayN, lowestCutawayW; // FBORenderCell.lowestCutawayObjectN / W on this recording thread
   // bakeRecordParallel: a recorder of chunk-texture bake units (pzopt.BakeRecord) sees the bake's render mode (caching, not
   // the translucent pass) and its own unit's texture, offsets and seam-fix tile instead of FBORenderChunkManager's / IsoSprite's
   public boolean bakeUnit;
   // tileRecordBatchSim (f8-render1): a translucent unit records every tile start raw too and is spliced through TileBatch's
   // merge / fold replay like a bake unit (moveBake), so the stream is the stock one with tileVertexDepth's merged starts
   public boolean batchSim;
   boolean swayFloor; // Sway.floorBegin on this recorder's thread: a floor object is being drawn
   // tileRecordWeather (f8-render1): a recorder of the weather mask loop sees WeatherFxMask.isRenderingMask() true and keeps
   // its own SpriteRenderer.glBlendfuncEnabled (the loop flips it around each blend set; the game thread's draws read the static)
   public boolean weatherMask;
   public boolean blendEnabled = true;
   public Object bakeRc; // the unit's FBORenderChunk
   public float bakeXoff, bakeYoff; // FBORenderChunkManager.xoff / yoff as beginRenderChunkLevel sets them for the unit
   public Object seamFix2; // IsoSprite.seamFix2 on this recording thread (the floor seam fix's tile)
   public boolean bakeUnsure; // the unit's render-info pass met an answer that may change by the bake's time (BakeRecord.unsure)
   public int bakeUnitIndex = -1; // devBakeRecordTrace / devBakeRecordCheck (gtw-record): the bake unit this recorder records now
   public boolean gateIn; // devBakeRecordCheck (gtw-record): this worker is inside BakeRecord's check gate
   public boolean bakeDrawPhase; // devBakeRecordCheck (gtw-record): the unit's draws (false: its render-info pass), LightTrace's stock order
   private IOpenGLState<?>[] glState = new IOpenGLState<?>[32]; // by slot, the state objects this recorder has seen
   private IOpenGLState.Value[] glCur = new IOpenGLState.Value[32]; // by slot, this recorder's current value
   private boolean[] glKnown = new boolean[32]; // by slot, set since the unit started / since the last deferred object
   private int[] knownList = new int[32]; // the slots with glKnown set, in the order they were set
   private int knownN;
   private boolean[] glChanged = new boolean[32]; // loops=L28: by slot, set to another value after the segment's first (conditional) set
   private int[] slotKind = new int[32]; // loops=L28: by slot, the value pool its values last went to, plus one

   // events, in stream order: the entry index they apply at, their kind and arguments
   static final byte EV_COND = 1, EV_DEFER = 2, EV_FLUSH = 3, EV_KNOWN = 4, EV_TAKE_Z = 5, EV_TAKE_CD = 6, EV_DEPTH_LEFT = 7, EV_KNOWN_CHECK = 8;
   static final byte EV_GUESS = 9, EV_CAPTURE = 10; // tileRecordDecals: entries that hold only for the light they were drawn with; tileRecordMirrors: an object's quads for the mirrors
   private byte[] evKind = new byte[64];
   private int[] evPos = new int[64];
   private int[] evEnd = new int[64]; // EV_KNOWN: the slot; EV_DEFER: the deferred kind
   private Object[] evA = new Object[64]; // EV_COND: the state object; EV_KNOWN: the value; EV_DEFER: the object / square
   private Object[] evB = new Object[64]; // EV_COND: the value (a copy); EV_DEFER: the second argument
   private float[] evZ = new float[64]; // EV_DEPTH_LEFT: nextZ (unboxed, GC pass 2026-10-14)
   private float[] evCd = new float[64]; // EV_DEPTH_LEFT: nextChunkDepth
   private int events;
   // copies handed to events, reused per unit, one pool per value class (GC pass 2026-10-14: a single pool by position
   // re-made an entry whenever the class at that position changed between units, ~6 MB/s of garbage on Louisville)
   private Class<?>[] valueCls = new Class<?>[8];
   @SuppressWarnings("unchecked")
   private ArrayList<IOpenGLState.Value>[] valuePools = new ArrayList[8];
   private int[] valuesUsed = new int[8];
   private int valueKinds;
   private boolean nonTreeSinceDefer; // a flush point is only needed at the first non-tree object of a segment
   private int postCursor; // splice: the next entry of the recorder's postRender list

   public int units, drawn, defers, conds, condsKept; // dev counters (this recorder's, summed by TileRecord)
   public int lightOrder; // tileRecordLightOrder: objects this recorder deferred after a deferred object of their square (summed by TileRecord)
   int unitWx, unitWy; // devDrawListTrace: the current unit's chunk
   int unitZ; // devDrawListCheck: the current unit's level and pass (LightTrace's stock order)
   boolean unitFloor;
   zombie.iso.IsoGridSquare[] taint = new zombie.iso.IsoGridSquare[8]; // tileRecordLightOrder: squares of the unit a deferred object may refresh at the splice
   int taintN;

   // one recorder per recording thread: its units follow each other in its lists (a recorder per unit spread the
   // pass over ~70 sets of arrays and entries and slowed the rest of the tile render through the caches, 2026-10-06)
   int unitEntry, unitEvent; // where the current unit started

   /** Starts a unit on the calling thread (its first entry / event are {@link #unitEntry} / {@link #unitEvent}). */
   void beginUnit(GenericSpriteRenderState real) {
      this.unitNotReady = false; // (gtw-record)
      if (this.state.numSprites == 0 && this.events == 0) {
         this.state.defaultStyle = real.defaultStyle;
      }
      for (int q = 0; q < this.knownN; q++) {
         this.glKnown[this.knownList[q]] = false;
      }
      this.knownN = 0;
      this.nonTreeSinceDefer = false;
      this.nextZ = 0.0F;
      this.nextChunkDepth = 0.0F;
      this.zTouched = false;
      this.cdTouched = false;
      this.guess = null;
      this.captureObj = null;
      this.swayFloor = false;
      this.unitEntry = this.state.numSprites;
      this.unitEvent = this.events;
      this.units++;
      bind(this);
   }

   /** Ends the unit on the calling thread: what it set goes to the game thread's cache at the end of its splice. */
   void endUnit() {
      if ((this.bakeUnit || this.batchSim) && TileBatch.ON) {
         this.classify(this.unitEntry, this.state.numSprites);
      }
      this.knownToEvents();
      this.depthLeft();
      bind(null);
   }

   // ---- TextureDraw's "depth of the next draw" (nextZ / nextChunkDepth): stock leaves an unconsumed value (its draw was
   // skipped: no texture, zero alpha) to whichever draw comes next in the stream, across objects and units. A segment
   // records where it first takes the value it inherited and what it leaves; the splice carries the real one through. ----

   /** TextureDraw.pzoptSetNextZ on this recorder's thread. */
   public void depthSetZ(float z) {
      this.nextZ = z;
      this.zTouched = true;
   }

   public void depthSetChunkDepth(float d) {
      this.nextChunkDepth = d;
      this.cdTouched = true;
   }

   /** TextureDraw's Create on this recorder's thread: the draw at the next entry takes the depth (and the values reset). */
   public void depthTake(TextureDraw texd) {
      if (!this.zTouched) {
         this.zTouched = true;
         this.event(EV_TAKE_Z); // its z is the inherited value, patched at the splice
      }
      if (!this.cdTouched) {
         this.cdTouched = true;
         this.event(EV_TAKE_CD);
      }
      texd.z = this.nextZ;
      texd.chunkDepth = this.nextChunkDepth;
      this.nextZ = 0.0F;
      this.nextChunkDepth = 0.0F;
   }

   /** End of a segment: what it leaves for the next draw of the stream (only the values it touched; the rest pass through). */
   private void depthLeft() {
      if (this.zTouched || this.cdTouched) {
         int ev = this.event(EV_DEPTH_LEFT);
         this.evEnd[ev] = (this.zTouched ? 1 : 0) | (this.cdTouched ? 2 : 0);
         this.evZ[ev] = this.nextZ;
         this.evCd[ev] = this.nextChunkDepth;
      }
      this.nextZ = 0.0F;
      this.nextChunkDepth = 0.0F;
      this.zTouched = false;
      this.cdTouched = false;
   }

   /** The splice's carried depth (the game thread's TextureDraw statics are put back from it after each level). */
   static float carryZ, carryCd;

   /** Every state value this segment set, as events that put it in the game thread's cache at this point of the splice. */
   private void knownToEvents() {
      for (int q = 0; q < this.knownN; q++) {
         int slot = this.knownList[q];
         boolean same = LoopAb.on(LoopAb.I_L28) && !this.glChanged[slot];
         if (same && !LoopCheck.ON) {
            // loops=L28: the segment set this state once. Its conditional set leaves the cache at that value whether it issues
            // the entry or not, and nothing but this segment touches the cache in between: telling the cache again does nothing
            this.glKnown[slot] = false;
            continue;
         }
         int ev = this.event(same ? EV_KNOWN_CHECK : EV_KNOWN);
         this.evEnd[ev] = slot;
         this.evA[ev] = this.copyOf(this.glState[slot], this.glCur[slot]);
         this.glKnown[slot] = false;
      }
      this.knownN = 0;
   }

   int eventCount() {
      return this.events;
   }

   private int[] movedIdx = new int[256]; // bakeRecordParallel: recorder slots whose entry object moved into the frame's list
   private TextureDraw[] movedObj = new TextureDraw[256]; // and the frame's spare object each slot takes back

   /** Game thread, no unit recording: the moved slots take their spare objects (see move). */
   void fixMoved() {
      for (int i = 0; i < this.movedN; i++) {
         TextureDraw spare = this.movedObj[i];
         spare.drawer = null; // (f8-render1: cleared here instead of in moveBake: the frame's spare objects are cold, a miss each)
         spare.future = null;
         this.state.sprite[this.movedIdx[i]] = spare;
         this.movedObj[i] = null;
      }
      this.movedN = 0;
   }

   /** tileRecordBatchSim: the recorder's thread puts its moved slots right before its next unit (TileRecord.record). */
   void fixMovedIfAny() {
      if (this.movedN != 0) {
         this.fixMoved();
      }
   }

   private int movedN;

   // bakeRecordParallel: what the splice needs of each entry, written by the recording thread at the unit's end so the game
   // thread reads one byte per entry instead of the entry object (each one another core's cache line)
   static final byte K_PLAIN = 0, K_VDSTART = 1, K_VDDRAW = 2, K_MASK = 3, K_FUNC = 4;
   // loops=L7: a fixed-function state entry other than the depth mask / function; a program end. loops=L8: a tile start that owns no drawer
   static final byte K_STATE = 5, K_END = 6, K_VDSTART_CLEAN = 7;
   static final byte K_SWAYSTART = 8; // a program start other than a merged tile start that needs its sway uniform at the splice (Sway.splicedStart)
   private static final int A_SWAY = 1 << 30, A_FLOOR = 1 << 29, A_PROGRAM = A_FLOOR - 1; // a start's argument: the program, whether it is a patched one, whether it draws a floor

   /** The argument of a recorded start: its program and what the sway needs to know of it. */
   private int startArg(TextureDraw e) {
      if (!this.batchSim || !Sway.frameOn || e.a <= 0 || e.d == 0) {
         return e.a;
      }
      return e.a | A_SWAY | (e.d == 2 ? A_FLOOR : 0);
   }
   private byte[] kind = new byte[16384];
   private int[] kindArg = new int[16384];

   private void classify(int from, int to) {
      if (to > this.kind.length) {
         int len = Math.max(to, this.kind.length * 2);
         this.kindArg = java.util.Arrays.copyOf(this.kindArg, len);
         this.kind = java.util.Arrays.copyOf(this.kind, len);
      }
      TextureDraw[] sprites = this.state.sprite;
      if (LoopAb.L7 || LoopAb.L8) {
         this.classifyFine(sprites, from, to);
         return;
      }
      for (int k = from; k < to; k++) {
         TextureDraw e = sprites[k];
         TextureDraw.Type t = e.type;
         byte kd = K_PLAIN;
         if (t == TextureDraw.Type.StartShader) {
            int arg = this.startArg(e);
            this.kindArg[k] = arg;
            if (e.pzoptVDStart) {
               kd = K_VDSTART;
            } else if ((arg & A_SWAY) != 0) {
               kd = K_SWAYSTART;
            }
         } else if (t == TextureDraw.Type.glDraw) {
            if (e.pzoptVD) {
               kd = K_VDDRAW;
            }
         } else if (t == TextureDraw.Type.glDepthMask) {
            kd = K_MASK;
            this.kindArg[k] = e.a;
         } else if (t == TextureDraw.Type.glDepthFunc) {
            kd = K_FUNC;
            this.kindArg[k] = e.a;
         }
         this.kind[k] = kd;
      }
   }

   /** classify with loops=L7 / L8: the same kinds plus the state entries and program ends (L7) and the starts without a drawer (L8). */
   private void classifyFine(TextureDraw[] sprites, int from, int to) {
      byte[] kinds = this.kind;
      int[] args = this.kindArg;
      for (int k = from; k < to; k++) {
         TextureDraw e = sprites[k];
         TextureDraw.Type t = e.type;
         byte kd;
         if (t == TextureDraw.Type.glDraw) {
            kd = e.pzoptVD ? K_VDDRAW : K_PLAIN;
         } else if (t == TextureDraw.Type.StartShader) {
            if (e.pzoptVDStart) {
               kd = LoopAb.L8 && e.drawer == null && e.future == null ? K_VDSTART_CLEAN : K_VDSTART;
            } else {
               kd = e.a == 0 ? K_END : K_PLAIN;
            }
            int arg = this.startArg(e);
            if (kd == K_PLAIN && (arg & A_SWAY) != 0) {
               kd = K_SWAYSTART;
            }
            args[k] = arg;
         } else {
            kd = TileBatch.KIND_OF[t.ordinal()];
            if (kd == K_MASK || kd == K_FUNC) {
               args[k] = e.a;
            }
         }
         kinds[k] = kd;
      }
   }

   /**
    * loops=L8: moveBake with the arrays, the post list and the capacity looked at once per run of entries. An entry that can
    * have no postRender is not compared with the post list, a style slot is written only when it changes, and a dropped start
    * without a drawer is not touched at all (the object is in the recording core's cache).
    */
   private void moveBakeFast(GenericSpriteRenderState real, int from, int to) {
      RecState rec = this.state;
      TextureDraw[] src = rec.sprite;
      zombie.core.Styles.Style[] srcStyle = rec.style;
      byte[] kinds = this.kind;
      int[] args = this.kindArg;
      ArrayList<TextureDraw> post = rec.postRender;
      int postN = post.size();
      int cursor = this.postCursor;
      int moved = this.movedN;
      if (moved + to - from > this.movedIdx.length) {
         int len = Math.max(moved + to - from, this.movedIdx.length * 2);
         this.movedIdx = java.util.Arrays.copyOf(this.movedIdx, len);
         this.movedObj = java.util.Arrays.copyOf(this.movedObj, len);
      }
      int[] movedIdx = this.movedIdx;
      TextureDraw[] movedObj = this.movedObj;
      TextureDraw[] dst = real.sprite;
      zombie.core.Styles.Style[] dstStyle = real.style;
      for (int k = from; k < to; k++) {
         TextureDraw e = src[k];
         byte kd = kinds[k];
         boolean start = kd == K_VDSTART || kd == K_VDSTART_CLEAN;
         boolean posted = (start || kd == K_PLAIN || kd == K_SWAYSTART) && cursor < postN && post.get(cursor) == e;
         if (posted) {
            cursor++;
         }
         if (start && TileBatch.spliceStart(real, args[k] & A_PROGRAM, (args[k] & A_FLOOR) != 0 ? 1 : 0)) {
            if (kd == K_VDSTART) {
               e.drawer = null;
               e.future = null;
            }
            continue;
         }
         int n = real.numSprites;
         TextureDraw spare = n < dst.length ? dst[n] : null;
         if (spare == null) {
            real.CheckSpriteSlots();
            dst = real.sprite;
            dstStyle = real.style;
            spare = dst[n];
         }
         dst[n] = e;
         movedIdx[moved] = k;
         movedObj[moved++] = spare;
         zombie.core.Styles.Style style = srcStyle[k];
         if (dstStyle[n] != style) {
            dstStyle[n] = style;
         }
         real.numSprites = n + 1;
         if (posted) {
            real.postRender.add(e);
         }
         if ((start || kd == K_SWAYSTART) && (args[k] & A_SWAY) != 0) {
            Sway.splicedStart(e, args[k] & A_PROGRAM, (args[k] & A_FLOOR) != 0);
         }
         if (start) {
            TileBatch.spliceStarted(real, args[k] & A_PROGRAM, (args[k] & A_FLOOR) != 0 ? 1 : 0, n);
         } else {
            TileBatch.spliceMoved(real, n, kd, args[k]);
         }
      }
      this.postCursor = cursor;
      this.movedN = moved;
   }

   /** bakeRecordParallel's splice of entries [from, to): the entry objects move into the frame's list (see move). */
   private void moveBake(GenericSpriteRenderState real, int from, int to) {
      RecState rec = this.state;
      boolean tiles = TileBatch.ON;
      TextureDraw[] sprites = rec.sprite;
      for (int k = from; k < to; k++) {
         real.CheckSpriteSlots();
         int n = real.numSprites;
         TextureDraw src = sprites[k];
         byte kd = tiles ? this.kind[k] : K_PLAIN;
         if (LoopAb.L8 && kd == K_VDSTART_CLEAN) { // (an alternating run's off half)
            kd = K_VDSTART;
         }
         int arg = this.kindArg[k];
         if (kd == K_VDSTART && TileBatch.spliceStart(real, arg & A_PROGRAM, (arg & A_FLOOR) != 0 ? 1 : 0)) {
            if (this.postCursor < rec.postRender.size() && rec.postRender.get(this.postCursor) == src) {
               this.postCursor++; // stock never recorded this start: nothing to run after the frame
            }
            src.drawer = null;
            src.future = null;
            continue;
         }
         // the entry object itself moves into the frame's list (a copy of every field cost more); the frame's spare slot
         // object (past numSprites: in no postRender list) goes to the recorder's slot at the frame's end (fixMoved: the
         // recorder's thread may be growing its arrays for another unit now)
         TextureDraw spare = real.sprite[n];
         real.sprite[n] = src;
         if (this.movedN == this.movedIdx.length) {
            this.movedIdx = java.util.Arrays.copyOf(this.movedIdx, this.movedN * 2);
            this.movedObj = java.util.Arrays.copyOf(this.movedObj, this.movedN * 2);
         }
         this.movedIdx[this.movedN] = k;
         this.movedObj[this.movedN++] = spare; // its drawer / future are cleared in fixMoved
         real.style[n] = rec.style[k];
         real.numSprites = n + 1;
         if (this.postCursor < rec.postRender.size() && rec.postRender.get(this.postCursor) == src) {
            real.postRender.add(src);
            this.postCursor++;
         }
         if (tiles) {
            if ((kd == K_VDSTART || kd == K_SWAYSTART) && (arg & A_SWAY) != 0) {
               Sway.splicedStart(src, arg & A_PROGRAM, (arg & A_FLOOR) != 0);
            }
            if (kd == K_VDSTART) {
               TileBatch.spliceStarted(real, arg & A_PROGRAM, (arg & A_FLOOR) != 0 ? 1 : 0, n);
            } else {
               TileBatch.spliceMoved(real, n, kd, this.kindArg[k]);
            }
         }
      }
   }

   /** bakeRecordParallel: the splice of a unit starts at its own postRender entries (units the frame did not splice left theirs). */
   void seekPost(int p) {
      this.postCursor = p;
   }

   int postSize() {
      return this.state.postRender.size();
   }

   /** After every unit of the pass was spliced: the lists start empty for the next pass. */
   void reset() {
      for (int ev = 0; ev < this.events; ev++) {
         this.evA[ev] = null;
         this.evB[ev] = null;
      }
      this.events = 0;
      this.guessUsed = 0;
      java.util.Arrays.fill(this.valuesUsed, 0, this.valueKinds, 0);
      this.state.numSprites = 0;
      this.state.postRender.clear(); // queued on the frame's copies by move()
      this.postCursor = 0;
   }

   private IOpenGLState.Value copyOf(IOpenGLState<?> s, IOpenGLState.Value v) {
      Class<?> cls = v.getClass();
      int k = LoopAb.L28 ? this.slotKind[s.pzoptSlot] - 1 : -1; // loops=L28: a state's values are of one class, its pool is found by the slot
      if (k < 0 || this.valueCls[k] != cls) {
         k = 0;
         while (k < this.valueKinds && this.valueCls[k] != cls) {
            k++;
         }
         if (LoopAb.on(LoopAb.I_L28)) {
            this.slotKind[s.pzoptSlot] = k + 1;
         }
      }
      if (k == this.valueKinds) {
         if (k == this.valueCls.length) {
            this.valueCls = java.util.Arrays.copyOf(this.valueCls, k * 2);
            this.valuePools = java.util.Arrays.copyOf(this.valuePools, k * 2);
            this.valuesUsed = java.util.Arrays.copyOf(this.valuesUsed, k * 2);
         }
         this.valueCls[k] = cls;
         this.valuePools[k] = new ArrayList<>();
         this.valueKinds++;
      }
      ArrayList<IOpenGLState.Value> pool = this.valuePools[k];
      int used = this.valuesUsed[k]++;
      IOpenGLState.Value c;
      if (used < pool.size()) {
         c = pool.get(used);
      } else {
         c = s.pzoptNewValue();
         if (c.getClass() != cls) { // never seen: a state whose default value is of another class than its values
            c.set(v);
            return c;
         }
         pool.add(c);
      }
      c.set(v);
      return c;
   }

   private void set(IOpenGLState<?> s, IOpenGLState.Value value) {
      int slot = s.pzoptSlot;
      if (slot >= this.glCur.length) {
         int n = Math.max(slot + 1, this.glCur.length * 2);
         this.glState = java.util.Arrays.copyOf(this.glState, n);
         this.glCur = java.util.Arrays.copyOf(this.glCur, n);
         this.glKnown = java.util.Arrays.copyOf(this.glKnown, n);
         this.glChanged = java.util.Arrays.copyOf(this.glChanged, n);
         this.slotKind = java.util.Arrays.copyOf(this.slotKind, n);
      }
      if (this.glCur[slot] == null) {
         this.glCur[slot] = s.pzoptNewValue();
         this.glState[slot] = s;
      }
      if (!this.glKnown[slot]) {
         // the first set of the segment: whether stock issues it depends on the game thread's cache at this point of
         // the stream, which only the splice knows
         // the splice issues the entry itself, into the frame's list, when the game thread's cache would (most do not:
         // writing them here and dropping them at the splice cost more than the whole stock pass's state handling)
         int ev = this.event(EV_COND);
         this.evA[ev] = s;
         this.evB[ev] = this.copyOf(s, value);
         this.glCur[slot].set(value);
         this.glKnown[slot] = true;
         this.glChanged[slot] = false;
         if (this.knownN == this.knownList.length) {
            this.knownList = java.util.Arrays.copyOf(this.knownList, this.knownN * 2);
         }
         this.knownList[this.knownN++] = slot;
         this.conds++;
      } else if (!value.equals(this.glCur[slot])) {
         this.glCur[slot].set(value);
         this.glChanged[slot] = true;
         s.pzoptEmit(value);
      }
   }

   private int event(byte kind) {
      int ev = this.events;
      if (ev == this.evKind.length) {
         int n = ev * 2;
         this.evKind = java.util.Arrays.copyOf(this.evKind, n);
         this.evPos = java.util.Arrays.copyOf(this.evPos, n);
         this.evEnd = java.util.Arrays.copyOf(this.evEnd, n);
         this.evA = java.util.Arrays.copyOf(this.evA, n);
         this.evB = java.util.Arrays.copyOf(this.evB, n);
         this.evZ = java.util.Arrays.copyOf(this.evZ, n);
         this.evCd = java.util.Arrays.copyOf(this.evCd, n);
      }
      this.evKind[ev] = kind;
      this.evPos[ev] = this.state.numSprites;
      this.events = ev + 1;
      return ev;
   }

   /** Defers a draw to the game thread at this point of the stream ({@code kind} is the caller's). */
   void defer(int kind, Object a, Object b) {
      // the game thread's cache must hold what this segment set before the deferred draw runs against it; after it,
      // the next sets are conditional again
      this.knownToEvents();
      this.depthLeft();
      int ev = this.event(EV_DEFER);
      this.evEnd[ev] = kind;
      this.evA[ev] = a;
      this.evB[ev] = b;
      this.nonTreeSinceDefer = false;
      this.defers++;
   }

   // ---- tileRecordDecals: an object drawn with a copy of its square's light; right as long as the square still has that light at the splice ----

   static final class Guess {
      zombie.iso.IsoGridSquare sq; // whose light
      final zombie.core.textures.ColorInfo light = new zombie.core.textures.ColorInfo();
      boolean floor; // drawn FBORenderCell.renderFloor's way: with the square's corner lights
      final int[] vert = new int[4];
      Boolean outline;
   }

   private final ArrayList<Guess> guessPool = new ArrayList<>();
   private int guessUsed;
   Guess guess; // the object being drawn now
   private int guessEv;
   boolean wantGuess, wantCapture; // TileRecord.deferReason's answer for the object asked last
   private zombie.iso.IsoObject captureObj; // tileRecordMirrors: the object being drawn now
   private int captureFrom;
   public static long guessKept, guessRedone, captures; // game thread

   void beginGuess(zombie.iso.IsoObject o, zombie.iso.IsoGridSquare sq, zombie.core.textures.ColorInfo live, boolean floor) {
      // as at a deferral: the game thread may have to draw the object itself here, so the segment's values go to its cache and the next sets are conditional
      this.knownToEvents();
      this.depthLeft();
      if (this.guessUsed == this.guessPool.size()) {
         this.guessPool.add(new Guess());
      }
      Guess g = this.guessPool.get(this.guessUsed++);
      g.sq = sq;
      g.floor = floor;
      if (floor) {
         int p = zombie.iso.IsoCamera.frameState.playerIndex;
         for (int c = 0; c < 4; c++) {
            g.vert[c] = sq.getVertLight(c, p);
         }
      } else {
         g.light.set(live);
      }
      g.outline = this.windowFrameOutline ? Boolean.TRUE : Boolean.FALSE;
      this.guessEv = this.event(EV_GUESS);
      this.evA[this.guessEv] = o;
      this.evB[this.guessEv] = g;
      this.guess = g;
   }

   void beginCapture(zombie.iso.IsoObject o) {
      this.captureObj = o;
      this.captureFrom = this.state.numSprites;
   }

   /** The object begun last is drawn. */
   void endObject() {
      if (this.captureObj != null) {
         int ev = this.event(EV_CAPTURE);
         this.evEnd[ev] = this.captureFrom;
         this.evA[ev] = this.captureObj;
         this.captureObj = null;
      }
      if (this.guess != null) {
         this.knownToEvents();
         this.depthLeft();
         this.evEnd[this.guessEv] = this.events; // the first event after the object
         this.guess = null;
      }
   }

   private static boolean sameLight(Guess g) {
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      if (g.floor) {
         return g.sq.getVertLight(0, p) == g.vert[0] && g.sq.getVertLight(1, p) == g.vert[1] && g.sq.getVertLight(2, p) == g.vert[2] && g.sq.getVertLight(3, p) == g.vert[3];
      }
      zombie.core.textures.ColorInfo now = g.sq.getLightInfo(p);
      return now != null && now.r == g.light.r && now.g == g.light.g && now.b == g.light.b && now.a == g.light.a;
   }

   /** Splice: entries [from, to) are not used (their object is drawn again, the stock way). */
   private void skip(int from, int to) {
      ArrayList<TextureDraw> post = this.state.postRender;
      for (int k = from; k < to; k++) {
         TextureDraw e = this.state.sprite[k];
         if (this.postCursor < post.size() && post.get(this.postCursor) == e) {
            this.postCursor++;
         }
         e.drawer = null;
         e.future = null;
      }
   }

   /** A non-tree object is about to draw: stock flushes the pending trees here, the first time in a segment. */
   void flushPoint() {
      if (!this.nonTreeSinceDefer) {
         this.nonTreeSinceDefer = true;
         // gtw-record (2026-12-04): the tree flush at the splice draws the pending trees (boulders among them) with their own
         // state sets on the game thread's cache, so, as at a deferral, the segment's values go into that cache first and the
         // next sets are conditional again (before, a known set was emitted against a cache the flush had already moved to
         // that value: one extra glDepthFunc after a boulder in 1.3 % of the spin's checked passes)
         this.knownToEvents();
         this.event(EV_FLUSH);
      }
   }

   // devDrawListCheck (gtw-record): tree flushes at the splice, and those that changed the game thread's depth function /
   // depth mask / blend cache (what the recorder cannot see)
   public static long flushes, flushStateChanges;
   private static final IOpenGLState.Value[] flushPre = new IOpenGLState.Value[3];

   /** Runs a deferred draw on the game thread during the splice. */
   public interface Deferred {
      void run(int kind, Object a, Object b);

      void flushTrees();
   }

   /**
    * Game thread: appends one unit (entries [entryFrom, entryTo), events [evFrom, evTo) of this recorder) to
    * {@code real} in stream order, runs its deferred draws, and leaves the game thread's GL cache as the stock pass
    * would have.
    */
   void splice(GenericSpriteRenderState real, Deferred deferred, int entryFrom, int entryTo, int evFrom, int evTo) {
      if ((this.bakeUnit || this.batchSim) && TileBatch.ON) {
         TileBatch.spliceBegin(real); // bakeRecordParallel; tileRecordBatchSim
      }
      int i = entryFrom;
      for (int ev = evFrom; ev < evTo; ev++) {
         int pos = this.evPos[ev];
         this.move(real, i, pos);
         i = pos;
         switch (this.evKind[ev]) {
            case EV_COND: {
               @SuppressWarnings("unchecked")
               IOpenGLState<IOpenGLState.Value> s = (IOpenGLState<IOpenGLState.Value>)this.evA[ev];
               IOpenGLState.Value v = (IOpenGLState.Value)this.evB[ev];
               if (s.pzoptWouldEmit(v)) {
                  s.pzoptAdopt(v);
                  s.pzoptEmit(v); // the stock set, against the game thread's cache, into the frame's list
                  this.condsKept++;
               }
               break;
            }
            case EV_KNOWN:
               this.glState[this.evEnd[ev]].pzoptAdopt((IOpenGLState.Value)this.evA[ev]);
               break;
            case EV_KNOWN_CHECK: // devLoopCheck: what loops=L28 leaves out must find the value in the cache already
               LoopCheck.count(LoopAb.I_L28, !this.glState[this.evEnd[ev]].pzoptWouldEmit((IOpenGLState.Value)this.evA[ev]));
               break;
            case EV_DEFER:
               TextureDraw.nextZ = carryZ; // the deferred draw takes the carried depth through the statics, as stock
               TextureDraw.nextChunkDepth = carryCd;
               int pzoptD0 = real.numSprites;
               deferred.run(this.evEnd[ev], this.evA[ev], this.evB[ev]);
               if (Config.DEV_DRAW_LIST_CHECK > 0) {
                  markDeferred(pzoptD0, real.numSprites, this.evA[ev]); // devDrawListCheck (gtw-record): which entries a deferred draw wrote
               }
               carryZ = TextureDraw.nextZ;
               carryCd = TextureDraw.nextChunkDepth;
               break;
            case EV_GUESS: {
               Guess g = (Guess)this.evB[ev];
               if (sameLight(g)) {
                  guessKept++;
                  break;
               }
               guessRedone++;
               int end = this.evEnd[ev];
               int endPos = end < evTo ? this.evPos[end] : entryTo;
               this.skip(pos, endPos);
               zombie.iso.IsoObject o = (zombie.iso.IsoObject)this.evA[ev];
               o.setAlphaAndTarget(zombie.iso.IsoCamera.frameState.playerIndex, 1.0F); // TileRecord.guessable: what the object had before the recorded draw
               TextureDraw.nextZ = carryZ;
               TextureDraw.nextChunkDepth = carryCd;
               int d0 = real.numSprites;
               deferred.run(TileRecord.DEFER_OBJECT, o, g.outline);
               if (Config.DEV_DRAW_LIST_CHECK > 0) {
                  markDeferred(d0, real.numSprites, o);
               }
               carryZ = TextureDraw.nextZ;
               carryCd = TextureDraw.nextChunkDepth;
               i = endPos;
               ev = end - 1;
               break;
            }
            case EV_CAPTURE:
               captures++;
               Mirrors.captureRecorded((zombie.iso.IsoObject)this.evA[ev], this.state.sprite, this.evEnd[ev], pos);
               break;
            case EV_TAKE_Z:
               this.state.sprite[pos].z = carryZ; // still the recorder's entry: move() copies it below
               carryZ = 0.0F;
               break;
            case EV_TAKE_CD:
               this.state.sprite[pos].chunkDepth = carryCd;
               carryCd = 0.0F;
               break;
            case EV_DEPTH_LEFT: {
               int m = this.evEnd[ev];
               if ((m & 1) != 0) {
                  carryZ = this.evZ[ev];
               }
               if ((m & 2) != 0) {
                  carryCd = this.evCd[ev];
               }
               break;
            }
            case EV_FLUSH:
               if (Config.DEV_DRAW_LIST_CHECK > 0) {
                  flushProbe(true);
               }
               deferred.flushTrees();
               if (Config.DEV_DRAW_LIST_CHECK > 0) {
                  flushProbe(false);
               }
               break;
            default:
               break;
         }
      }
      this.move(real, i, entryTo);
      if ((this.bakeUnit || this.batchSim) && TileBatch.ON) {
         TileBatch.spliceEnd(); // (gtw-record) the fold's scan bookkeeping is the splice's only
      }
   }

   /**
    * (gtw-record) A recorded unit reached state another pass creates lazily (IsoGridSquare.getWater's init): the unit goes the
    * stock way. Thrown by TileRecord.record after the unit (never from inside stock code: IsoPuddlesGeometry.recalcIfNeeded
    * catches and logs every Throwable and would have gone on with half-made geometry).
    */
   public static final class NotReady extends RuntimeException {
      NotReady() {
         super("a lazily created field is not made yet", null, false, false);
      }
   }

   static final NotReady NOT_READY = new NotReady();
   public static long waterNotReady; // (racy count, dev only)
   /** The unit met lazily created state (made under a lock meanwhile): it goes the stock way at its splice. */
   public boolean unitNotReady;

   /** IsoGridSquare.getWater while recorders run and the geometry is not made / current: marks the calling thread's unit. */
   public static void waterNotReady() {
      DrawRecorder r = current();
      if (r != null) {
         waterNotReady++;
         r.unitNotReady = true;
      }
   }

   // devDrawListCheck (gtw-record): the entries of the frame's list a deferred draw wrote at the splice, and its object
   static Object[] deferredBy = new Object[4096];

   private static void markDeferred(int from, int to, Object a) {
      if (to > deferredBy.length) {
         deferredBy = java.util.Arrays.copyOf(deferredBy, Math.max(to, deferredBy.length * 2));
      }
      for (int i = from; i < to; i++) {
         deferredBy[i] = a == null ? "?" : a;
      }
   }

   static void clearDeferred(int from) {
      java.util.Arrays.fill(deferredBy, Math.min(from, deferredBy.length), deferredBy.length, null);
   }

   private static void flushProbe(boolean before) {
      IOpenGLState<?>[] st = {zombie.core.opengl.GLState.DepthFunc, zombie.core.opengl.GLState.DepthMask, zombie.core.opengl.GLState.BlendFuncSeparate};
      if (before) {
         flushes++;
         for (int k = 0; k < st.length; k++) {
            if (flushPre[k] == null) {
               flushPre[k] = st[k].pzoptNewValue();
            }
            flushPre[k].set(st[k].pzoptCurrent());
         }
         return;
      }
      for (int k = 0; k < st.length; k++) {
         if (!flushPre[k].equals(st[k].pzoptCurrent())) {
            flushStateChanges++;
            return;
         }
      }
   }

   /** Copies entries [from, to) of the recorder to the end of {@code real} (each recorder keeps its own TextureDraw objects). */
   private void move(GenericSpriteRenderState real, int from, int to) {
      if (this.bakeUnit || this.batchSim && TileBatch.ON) {
         if (TileBatch.ON && LoopAb.on(LoopAb.I_L8)) {
            if (from < to) {
               this.moveBakeFast(real, from, to);
            }
            return;
         }
         this.moveBake(real, from, to);
         return;
      }
      RecState rec = this.state;
      boolean tiles = this.bakeUnit && TileBatch.ON; // bakeRecordParallel: the unit recorded every tile start; merged / folded here as stock would
      for (int k = from; k < to; k++) {
         real.CheckSpriteSlots();
         int n = real.numSprites;
         TextureDraw src = rec.sprite[k];
         boolean vdStart = tiles && src.type == TextureDraw.Type.StartShader && src.pzoptVDStart;
         if (vdStart && TileBatch.spliceStart(real, src.a, Sway.startKey())) {
            if (this.postCursor < rec.postRender.size() && rec.postRender.get(this.postCursor) == src) {
               this.postCursor++; // stock never recorded this start: nothing to run after the frame
            }
            src.drawer = null;
            src.future = null;
            continue;
         }
         if (moveRef && !tiles) {
            // tileRecordMoveRef (f8-render1): the entry object itself goes into the frame's list and the frame's spare
            // object (past numSprites: in no postRender list) takes its slot in the recorder; the units are all recorded
            // (the batch is joined) before any splice, so no recording thread touches these arrays now. The entry keeps
            // its drawer: it is the frame's entry now (a copy of every field was most of the splice's cost)
            TextureDraw spare = real.sprite[n];
            spare.drawer = null;
            spare.future = null;
            real.sprite[n] = src;
            rec.sprite[k] = spare;
            real.style[n] = rec.style[k];
            real.numSprites = n + 1;
            if (this.postCursor < rec.postRender.size() && rec.postRender.get(this.postCursor) == src) {
               real.postRender.add(src);
               this.postCursor++;
            }
            continue;
         }
         real.sprite[n].pzoptCopyFrom(src);
         real.style[n] = rec.style[k];
         real.numSprites = n + 1;
         // a StartShader entry the recorder's state queued for postRender: the frame's copy is the one to queue
         if (this.postCursor < rec.postRender.size() && rec.postRender.get(this.postCursor) == src) {
            real.postRender.add(real.sprite[n]);
            this.postCursor++;
         }
         // the frame's copy owns the drawer (a StartShader's uniform chain is released by its postRender): the
         // recorder's entry lets go, as a stock entry's postRender would (a stale chain on a later StartShader
         // without uniforms was released twice and looped the pool, 2026-10-06)
         src.drawer = null;
         src.future = null;
         if (tiles) {
            if (vdStart) {
               TileBatch.spliceStarted(real, src.a, Sway.startKey());
            } else if (real.sprite[n].type == TextureDraw.Type.glDraw && real.sprite[n].pzoptVD) {
               TileBatch.spliceDraw(real, n);
            }
         }
      }
   }

   /** The populating state of the frame (what the splice appends to). */
   static GenericSpriteRenderState real() {
      return SpriteRenderer.instance.states.getPopulatingActiveState();
   }
}
