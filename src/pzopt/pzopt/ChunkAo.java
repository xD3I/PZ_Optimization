package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import zombie.core.Core;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDepthHelper;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * Ambient occlusion baked into the chunk textures (Config {@code ambientOcclusion}, {@code aoMode=chunk}): nothing on
 * a frame that bakes nothing, nothing while the camera moves (the textures are only composited).
 *
 * <p>The static world lives in the chunk-level textures, drawn when they bake and composited every frame. A texture's
 * depth gives the AO of its pixels in the orthographic view space {@link AmbientOcclusion} uses (texel pixels over
 * {@code 32 sqrt(2) tileScale textureScale} per square, {@link AmbientOcclusion#UNITS_PER_DEPTH} squares per unit of
 * depth); the result is kept per texture (R8 at {@code aoScalePct} % per axis) and multiplied into its colour.
 * Occluders across the chunk's edge (a wall on the neighbour's boundary squares over this chunk's floor) come from the
 * eight neighbour textures of the same level pair and zoom, each at its composite offset and depth offset, the nearest
 * winning as in the composite.
 *
 * <ul>
 *   <li>Every bake ends (its framebuffer still bound, before the stock mipmap build) with one multiply of the AO the
 *       texture has. The AO depends on the depth alone, so the frequent lighting-only re-bakes cost that multiply and
 *       nothing else; a texture whose AO is 1 everywhere (an occlusion query on its first multiply) skips it.</li>
 *   <li>A new texture computes its AO inside its first bake (aoArrivalInBake: whatever the frame's slack, the bake
 *       scheduler bounds those bakes); a bake that changes objects, cutaways or trees does too, up to
 *       {@code aoBakeBudget} a frame; the rest wait for {@code aoComputeBudget} deferred computes a frame (before the
 *       composite), each applied onto the texture as a ratio new / old (blend DST_COLOR, SRC_COLOR = 2 src dst, so it
 *       darkens and lightens) with the mip levels the current zoom samples.</li>
 *   <li>A chunk with nothing but floor on the texture's levels, and nothing standing on its neighbours' borders facing
 *       it, is skipped (its AO is 1).</li>
 *   <li>When a texture gets its first AO, the neighbours computed without it are refreshed, when something but floor
 *       stands on its border squares facing them (a chunk that baked before its neighbour still gets its walls).</li>
 * </ul>
 * A compute is two passes: AO at {@code aoScalePct} % of the texture (ground-truth-style horizon AO with 32-sector
 * visibility bitmasks, reading the nine depth textures directly) and a 4x4 depth-aware box. On NVIDIA every pass and
 * framebuffer switch costs microseconds whatever its size, so the design counts passes, not texels
 * (docs/findings-ambient-occlusion-2026-09-24.md).
 */
public final class ChunkAo {
   /**
    * Dirty flags that change what a texture's depth holds: all but blood (1), lighting (32) and redraw (1024). Redraw is
    * mostly a level coming back on screen, the water shader toggling, a light switch or a stove (the storm run set it
    * 6,000 times in 25 s); its two geometric causes are small: the seam tiles after a neighbour chunk loads (the
    * neighbour refresh covers those) and the upper-level occlusion set.
    */
   private static final long GEOMETRY_FLAGS = 0x7FFFL & ~(32L | 1L | 1024L);
   private static final int SETTLE_FRAMES = 8;
   /** Chunk-texture depth per unit of (x + y + 2z) within the chunk: IsoDepthHelper.calculateDepth's 0.023093667 / 16. */
   private static final float SQUARE_DEPTH_HALF = 0.023093667F / 16.0F;
   private static final double COMPUTE_NS_ESTIMATE = 60_000.0; // a compute's GPU time with its pass overheads (desktop, 50 %)
   private static final double COMPUTE_NS_ESTIMATE_SUN = 90_000.0; // the same with the sun march (cs-walk-*: kernel ~58 us against ~35)

   private static volatile boolean failed;
   private static long computed;
   private static long multiplied;
   private static long refreshes;
   private static long treeCardComputes;
   private static long treeRequeued;
   private static long deferredPeak;
   private static long skippedEmpty;
   private static long computedInBake;
   private static long mipRebakes;
   private static long refreshesSkipped;
   private static long bareSkipped;
   private static long heavyFrames;
   private static long sunRequeued;
   private static long pendingPeakAll; // deferredPeak since launch (stats() restarts that one)
   private static long arrivalsOverBudget; // first AOs computed in their bake past aoBakeBudget / the slack (aoArrivalInBake)
   // latency of a texture's first AO from its first bake: count, sum, max, and buckets 0 (in the bake) / <=10 / <=50 /
   // <=100 / <=250 / <=500 / <=1000 / >1000 ms; texture-frames composited without it, frames with at least one
   private static long firstAos;
   private static double firstAoMsSum;
   private static double firstAoMsMax;
   private static final long[] FIRST_AO_MS = new long[8];
   private static final int[] FIRST_AO_EDGES = {0, 10, 50, 100, 250, 500, 1000};
   private static long shownWithoutAo;
   private static long framesShowingWithoutAo;
   private static int lastMipLevels;
   private static int budgetLeft = 4; // game thread: computes left this frame (bakes first, then flush)
   private static volatile long frames; // game thread: frames rendered (flush runs once a frame)
   static long joinPasses; // aoJoinDepth: pre-passes run (render thread)

   private ChunkAo() {
   }

   // dev (devAoAlternate): bits the kernel and the passes read; a change re-bakes every texture (reconfigure)
   static final int DEV_VIEW = 1, DEV_CLASS_VIEW = 2, DEV_OFF = 4, DEV_FACING_VIEW = 8, DEV_NO_EDGE_SHADE = 256, DEV_SOFT_EDGE_SHADE = 512, DEV_EDGE_SHADE_PLANAR = 1024;
   static volatile int devBits;
   private static long altT0;

   // kernel switches (devK): normals from 4-texel differences where the 2-texel ones snap to no plane (aoWideNormals), faces
   // between two furniture squares taken for the run's front (aoJoinFaces), occluders flattened towards the radius (aoFalloff)
   static final int K_ANGLE = 16, K_WIDE = 32, K_JOIN = 64, K_FALLOFF = 128, K_LIFT = 4096, K_FURN_LEVEL = 16384;

   /** The kernel's switches: devAoAlternate's bits while it runs, else the keys. */
   static int kernelBits() {
      if (!Config.DEV_AO_ALTERNATE.isEmpty()) {
         return devBits;
      }
      return (Config.AO_WIDE_NORMALS ? K_WIDE : 0) | (Config.AO_JOIN_FACES ? K_JOIN | (Config.AO_JOIN_DEPTH ? K_LIFT : 0) : 0) | (Config.AO_FALLOFF ? K_FALLOFF : 0) | (Config.SUN_FURNITURE_LEVEL ? K_FURN_LEVEL : 0);
   }

   /** aoEdgeShadeLeaves, or devAoAlternate's bit while it runs. */
   static boolean edgeShadeLeaves() {
      return Config.DEV_AO_ALTERNATE.isEmpty() ? Config.AO_EDGE_SHADE_LEAVES : (devBits & DEV_EDGE_SHADE_PLANAR) != 0;
   }

   /** devAoView, or the AO view of devAoAlternate's bits (1 when any view bit is set). */
   static int aoView() {
      return Config.DEV_AO_VIEW > 0 ? Config.DEV_AO_VIEW : (devBits & (DEV_VIEW | DEV_CLASS_VIEW | DEV_FACING_VIEW)) != 0 ? 1 : 0;
   }

   /** devAoAlternate=start,periodSec,maskA,maskB,...: from start seconds after the first frame the masks in turn (game thread). */
   private static void devAlternate() {
      if (Config.DEV_AO_ALTERNATE.isEmpty()) {
         return;
      }
      long now = System.nanoTime();
      if (altT0 == 0L) {
         altT0 = now;
      }
      String[] a = Config.DEV_AO_ALTERNATE.split(",");
      double t = (now - altT0) / 1.0e9 - Double.parseDouble(a[0].trim());
      if (t < 0.0 || a.length < 3) {
         return;
      }
      int m = Integer.parseInt(a[2 + (int)((long)(t / Double.parseDouble(a[1].trim())) % (a.length - 2))].trim());
      if (m != devBits) {
         devBits = m;
         Log.info("chunk ao: dev bits " + m + " epoch_ms=" + System.currentTimeMillis());
         reconfigure();
      }
   }

   /**
    * An AO key changed on the Enhancements tab (game thread, after Config's live reload). A texture's colour has its AO
    * multiplied in, so every loaded chunk texture bakes again (flagged as an object change: the bake budgets spread it over
    * the next frames), computing its AO with the new settings, or none when AO is now off. The per-texture state is
    * dropped here; the render thread drops the kept AO textures at its first job of the new generation and skips the
    * jobs queued under the old one (a draw queued from the options screen's Apply can miss the frame's list).
    */
   static void reconfigure() {
      failed = false;
      INFOS.clear();
      PENDING.clear();
      VISIBLE.clear();
      generation++;
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      int chunks = 0;
      if (cell != null) {
         for (int p = 0; p < 4; p++) {
            zombie.iso.IsoChunkMap cm = cell.getChunkMap(p);
            if (cm == null || cm.ignore || cm.getChunks() == null) {
               continue;
            }
            for (IsoChunk c : cm.getChunks()) {
               if (c != null) {
                  c.getRenderLevels(p).invalidateAll(FBORenderChunk.DIRTY_OBJECT_MODIFY);
                  chunks++;
               }
            }
         }
      }
      Log.info("chunk ao: settings applied (" + (enabled() ? "on" : "off") + "), " + chunks + " chunks bake again");
   }

   /**
    * The world is gone (pzopt.WorldExit, game thread, after its last frame): the game destroys every chunk texture and the
    * next world's get new indices (FBORenderChunkManager.rcIndex only counts up), so nothing here is ever looked up again.
    * Kept, they were ~550 textures (RG8 512 x 512 with two mip levels, 0.66 MB each, resident while the cloud shadows read
    * them) per quit to the menu, and stale Infos queued computes for pooled chunks. As in reconfigure, the render thread
    * deletes its textures at the first job of the new generation.
    */
   static void worldExit() {
      INFOS.clear();
      PENDING.clear();
      STAGED.clear();
      stagedSince = -1L;
      VISIBLE.clear();
      synchronized (COLUMNS) {
         COLUMNS.clear(); // the next world's chunks at these coordinates are another save's
         COLUMN_MS.clear();
      }
      synchronized (CHUNK_TREES) {
         CHUNK_TREES.clear();
      }
      generation++;
   }

   /** devLeakCensus: {textures known to the game thread, kept terms on the render thread (a racy read), resident handles}. */
   static long[] census() {
      return new long[] {INFOS.size(), GL.entries.size(), residentHandles};
   }

   private static volatile int generation; // bumped by reconfigure (game thread); jobs carry the one they were queued in
   private static int appliedGeneration; // render thread

   public static boolean enabled() {
      return Overrides.enabled() && (Config.AO || Config.SUN_SHADOWS) && "chunk".equals(Config.AO_MODE) && !failed; // sun shadows share the kernel and the kept term
   }

   public static String stats() {
      String s = "chunk ao: computed=" + computed + " (in bakes " + computedInBake + ") multiplied=" + multiplied + " skipped (no occlusion)=" + skippedEmpty + " neighbour refreshes=" + refreshes + " (skipped, bare border " + refreshesSkipped + ") border changes=" + borderRefreshes + " bare textures=" + bareSkipped + " slow frames without computes=" + heavyFrames + " zoom-out re-bakes=" + mipRebakes + " pending=" + PENDING.size()
         + " pending peak=" + deferredPeak + " first AO: " + firstAos + " (in bakes " + FIRST_AO_MS[0] + ", over budget " + arrivalsOverBudget + ", >100 ms "
         + (FIRST_AO_MS[4] + FIRST_AO_MS[5] + FIRST_AO_MS[6] + FIRST_AO_MS[7]) + String.format(java.util.Locale.ROOT, ", max %.0f ms)", firstAoMsMax)
         + " shown without AO=" + shownWithoutAo + " join passes=" + joinPasses + (SunShadow.enabled() ? " sun requeued=" + sunRequeued + " downwind=" + downwindQueued + " step applies=" + stepApplies + " (textures " + stepAppliedTextures + ", staged " + stagedTerms + ", applied " + appliedTerms + ", fades " + fades + ", stage allocs " + stageAllocs + ", fade allocs " + fadeAllocs + ", forced " + stepApplyForced + ", staged now " + STAGED.size() + ") far computes=" + farComputes + " column builds=" + columnBuilds + " roof columns=" + roofColumnsFound + " tree card computes=" + treeCardComputes + " tree requeues=" + treeRequeued + " | " + TreeSilhouette.stats() + " | " + SunShadow.stats() : "") + (CloudShadow.wanted() ? " | " + CloudShadow.stats() : "") + (failed ? " FAILED" : "");
      if (Config.DEV_AO_TIMING) {
         StringBuilder sb = new StringBuilder(s).append(" | geometry bakes by flag:");
         for (int b = 0; b < 15; b++) {
            if (FLAG_TALLY[b] > 0) {
               sb.append(' ').append(FLAG_NAMES[b]).append('=').append(FLAG_TALLY[b]);
            }
         }
         s = sb.toString();
      }
      deferredPeak = PENDING.size();
      return s;
   }

   /** Does this bake change the texture's depth (or create it)? Called before FBORenderChunkManager.endRenderChunkLevel. */
   public static boolean geometryDirty(FBORenderLevels levels, int level, float zoom) {
      boolean dirty = levels.isDirty(level, GEOMETRY_FLAGS, zoom);
      if (!Config.DEV_AO_TRACE.isEmpty()) {
         traceFlags = 0L;
         for (int b = 0; b < 15; b++) {
            if (levels.isDirty(level, 1L << b, zoom)) {
               traceFlags |= 1L << b;
            }
         }
      }
      if (dirty && Config.DEV_AO_TIMING) {
         for (int b = 0; b < 15; b++) {
            if ((GEOMETRY_FLAGS & (1L << b)) != 0 && levels.isDirty(level, 1L << b, zoom)) {
               FLAG_TALLY[b]++;
            }
         }
      }
      return dirty;
   }

   private static long traceFlags; // devAoTrace: the dirty flags of the bake geometryDirty just looked at
   private static java.util.HashSet<Long> traceChunks;

   /** devAoTrace: is this chunk traced? */
   private static boolean traced(IsoChunk c) {
      if (Config.DEV_AO_TRACE.isEmpty() || c == null) {
         return false;
      }
      if ("all".equals(Config.DEV_AO_TRACE)) {
         return true;
      }
      if (traceChunks == null) {
         traceChunks = new java.util.HashSet<>();
         for (String part : Config.DEV_AO_TRACE.split(";")) {
            String[] xy = part.trim().split(",");
            if (xy.length == 2) {
               traceChunks.add(((long)Integer.parseInt(xy[0].trim()) << 32) | (Integer.parseInt(xy[1].trim()) & 0xFFFFFFFFL));
            }
         }
      }
      return traceChunks.contains(((long)c.wx << 32) | (c.wy & 0xFFFFFFFFL));
   }

   private static String flagNames(long flags) {
      StringBuilder sb = new StringBuilder();
      for (int b = 0; b < 15; b++) {
         if ((flags & (1L << b)) != 0) {
            sb.append(sb.length() == 0 ? "" : "+").append(FLAG_NAMES[b]);
         }
      }
      return sb.length() == 0 ? "none" : sb.toString();
   }

   private static void trace(IsoChunk c, FBORenderChunk rc, String what) {
      Log.info("chunk ao trace: frame " + frames + " chunk " + c.wx + "," + c.wy + " tex " + rc.index + " level " + rc.getMinLevel() + " " + what + " epoch_ms=" + System.currentTimeMillis());
   }

   private static final long[] FLAG_TALLY = new long[15]; // dev: which dirty flags made bakes recompute
   private static final String[] FLAG_NAMES = {"blood", "corpse", "itemAdd", "itemRemove", "itemModify", "lighting", "objectAdd", "objectRemove",
      "objectModify", "create", "redraw", "cutaways", "trees", "obscuring", "redoCutaways"};

   // ------------------------------------------------------------------------------------------------ game thread

   /** What the game thread knows of a texture (by FBORenderChunk.index). */
   private static final class Info {
      long key;
      boolean has; // a compute was issued: the texture's bakes multiply its AO in
      int mask; // the neighbour slots (3x3, centre excluded) that were in the context of that compute
      boolean pending;
      boolean bare; // skipped as bare: its colour holds no AO (no multiply; its next compute starts from none)
      boolean sunStale; // queued only because the sun moved: computes on sunComputeBudget, a trickle
      boolean staged; // sunStepSync: its sun-step term is staged on the render thread, waiting for the step's apply
      int mipLevels; // mip levels 1.. that carry the AO (a bake's stock mipmap build after the in-bake multiply: all)
      long readyFrame; // a neighbour refresh waits a few frames: one refresh for a whole streaming wave
      long bornNs; // the first bake of this owner (latency counters)
      boolean landed; // its first AO was issued (or it is bare): shown without AO until then
      IsoChunk chunk;
      FBORenderChunk rc;
      int minLevel;
      float zoom;
      int playerIndex;
      final long[] sig = new long[9]; // aoBorderRefresh: the objects on each border facing a neighbour (3x3 slots; the centre: the whole chunk, for sun shadows)
      boolean sigValid;
      long bakeComputeFrame = -1L; // aoBorderRefresh: the frame (flush count) of its last compute inside a bake
   }

   private static final HashMap<Integer, Info> INFOS = new HashMap<>();
   private static final ArrayList<Info> PENDING = new ArrayList<>();
   private static final ArrayList<Info> STAGED = new ArrayList<>(); // sunStepSync: staged sun-step terms not applied yet
   private static long stagedSince = -1L; // the frame the oldest of them was staged
   private static long stepApplies, stepAppliedTextures, stepApplyForced;
   private static final float[] STAGED_SUN = new float[4]; // the sun the newest staged term was computed with (world xyz, strength)
   private static final java.util.HashSet<Integer> VISIBLE = new java.util.HashSet<>();

   /** Game thread (BakeSame): the texture holds its light term (or needs none). */
   static boolean has(int index) {
      Info i = INFOS.get(index);
      return i != null && i.has;
   }

   /** dev (BakeSame's check): what is known of a texture's term. */
   static String describe(int index) {
      Info i = INFOS.get(index);
      return i == null ? "no ao" : "ao has=" + i.has + " bare=" + i.bare + " pending=" + i.pending + " staged=" + i.staged + " sunStale=" + i.sunStale + " in-bake compute " + (frames - i.bakeComputeFrame) + " frames ago";
   }

   private static long keyOf(IsoChunk c, int minLevel, FBORenderChunk rc) {
      return (((long)c.wx * 73856093L) ^ ((long)c.wy * 19349663L) ^ ((long)minLevel * 83492791L)) * 31L + rc.w * 7919L + rc.h;
   }

   /**
    * Game thread, at the end of a texture's bake (its top level, trees drawn), before FBORenderChunkManager.endRenderChunkLevel
    * closes it: multiply the texture's AO in while its framebuffer is bound, and queue a compute when it has none or the
    * bake changed its depth.
    */
   public static void bakeEnd(FBORenderChunk rc, IsoChunk c, int playerIndex, float zoom, boolean geometry) {
      if (!enabled() || rc == null || rc.tex == null || rc.depth == null || !zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.isCaching()) {
         return;
      }
      int minLevel = rc.getMinLevel();
      long key = keyOf(c, minLevel, rc);
      if (geometry) {
         synchronized (COLUMNS) {
            COLUMNS.remove(columnKey(c.wx, c.wy)); // its column heights for the far-field march
         }
         treesMaybeChanged(c);
         downwindRefresh(c);
      }
      Info info = INFOS.get(rc.index);
      if (info == null) {
         if (INFOS.size() > 8192) {
            INFOS.clear();
            PENDING.clear();
         }
         info = new Info();
         INFOS.put(rc.index, info);
      }
      if (geometry || info.key != key) {
         info.staged = false; // its next compute starts from this bake (the render thread drops the staged term too)
      }
      if (info.key != key) {
         info.key = key;
         info.has = false;
         info.mask = 0;
         info.bare = false;
         info.bornNs = System.nanoTime();
         info.landed = false;
         info.sigValid = false;
      }
      info.chunk = c;
      info.rc = rc;
      info.minLevel = minLevel;
      info.zoom = zoom;
      info.playerIndex = playerIndex;
      if (geometry && Config.AO_BORDER_REFRESH) {
         borderRefresh(info, c, minLevel, rc.getTopLevel(), playerIndex, zoom);
      }
      if ((geometry || !info.has) && bare(c, minLevel, rc.getTopLevel(), playerIndex, zoom)) {
         // nothing but floor here and nothing standing on the neighbours' borders facing us: the AO is 1 everywhere.
         // No compute and no multiply; a neighbour that later brings occluders to our border refreshes us (from no AO).
         info.has = true;
         info.bare = true;
         info.mask = presentMask(c, minLevel, playerIndex, zoom);
         info.mipLevels = 3;
         if (info.pending) {
            info.pending = false;
            PENDING.remove(info);
         }
         info.landed = true;
         bareSkipped++;
         if (traced(c)) {
            trace(c, rc, "bake " + flagNames(traceFlags) + " geometry=" + geometry + ": bare, no AO");
         }
         if (CloudShadow.wanted()) {
            Job job = obtain();
            job.kind = Job.MARK_BARE;
            job.index = rc.index;
            job.key = key;
            job.colorTex = rc.depth.getID(); // MARK_BARE: keyed by the depth texture like the kept terms
            job.bareOutdoors = allOutdoors(c, minLevel, rc.getTopLevel());
            SpriteRenderer.instance.drawGeneric(job);
         }
         return;
      }
      // a texture's first AO goes into its first bake whatever the slack: queued, a new chunk showed its ground and grass
      // without the AO shading for up to a second at 120 km/h, then darkened (the bake scheduler bounds these bakes)
      boolean arrival = !info.has && Config.AO_ARRIVAL_IN_BAKE;
      if ((geometry || !info.has) && (budgetLeft > 0 || arrival) && rc.fbo != null) {
         // within this frame's budget, or a first AO: compute now, inside the bake (no ratio, no mipmap passes)
         if (budgetLeft > 0) {
            budgetLeft--;
         } else {
            arrivalsOverBudget++;
         }
         Job job = obtain();
         job.kind = Job.COMPUTE_IN_BAKE;
         job.fresh = true; // the bake just drew the colour
         info.bare = false;
         job.index = rc.index;
         job.key = key;
         job.w = rc.w;
         job.h = rc.h;
         job.fbo = 0;
         job.colorTex = rc.tex.getID();
         job.mipmaps = false;
         info.mask = context(job, rc, c, playerIndex, zoom, true);
         info.has = true;
         info.bakeComputeFrame = frames;
         landed(info, true);
         info.mipLevels = 3;
         info.sunStale = false;
         if (info.pending) {
            info.pending = false;
            PENDING.remove(info);
         }
         computed++;
         computedInBake++;
         if (traced(c)) {
            trace(c, rc, "bake " + flagNames(traceFlags) + " geometry=" + geometry + ": AO computed in the bake");
         }
         SpriteRenderer.instance.drawGeneric(job);
         return;
      }
      if (info.has && !info.bare) {
         info.mipLevels = 3; // multiplied before the bake's mipmap build
         Job job = obtain();
         job.kind = Job.MULTIPLY;
         job.index = rc.index;
         job.key = key;
         job.w = rc.w;
         job.h = rc.h;
         job.n = 0;
         job.addSource(rc.depth.getID(), 0.0F, 0.0F, rc.w, rc.h, 0.0F); // aoEdgeAware: the depth-aware read
         SpriteRenderer.instance.drawGeneric(job);
      }
      if (geometry || !info.has) {
         info.sunStale = false; // it needs a compute of its own now, at the normal budget
      }
      if (traced(c)) {
         trace(c, rc, "bake " + flagNames(traceFlags) + " geometry=" + geometry + ": " + (info.has && !info.bare ? "old AO multiplied" : "no AO")
            + ((geometry || !info.has) ? (info.pending ? ", compute already queued" : ", compute queued") : ""));
      }
      if ((geometry || !info.has) && !info.pending) {
         info.pending = true;
         info.readyFrame = 0L; // (a settle for new textures did not reduce the neighbour refreshes: 2,239 vs 2,272)
         PENDING.add(info);
         deferredPeak = Math.max(deferredPeak, PENDING.size());
         pendingPeakAll = Math.max(pendingPeakAll, PENDING.size());
      }
   }

   /**
    * Game thread, once per frame after the bakes and before the composite: issue up to aoComputeBudget queued computes,
    * oldest first. A texture that is dirty again waits for its bake; one recycled to another chunk is dropped.
    */
   public static void flush(int playerIndex) {
      devAlternate();
      runMasks();
      inTiles = false;
      frames++;
      TreeSilhouette.tick();
      if (SunShadow.update() && enabled()) {
         // the sun moved a step (or its strength changed): every kept term with shadows is stale; the textures on screen
         // compute first, a few a frame (each applied as new / old); bare textures have no caster in reach at any hour
         for (Info info : INFOS.values()) {
            if (info.has && !info.bare && !info.pending && info.rc != null) {
               info.pending = true;
               info.sunStale = true;
               info.readyFrame = 0L;
               PENDING.add(info);
               sunRequeued++;
            }
         }
         deferredPeak = Math.max(deferredPeak, PENDING.size());
      }
      // a frame after one that missed the cap gets no in-bake computes and one deferred compute every 8 frames (6 a frame
      // added ~1.4 ms at p99 on the capped 120 km/h drive, which is game-thread bound and over the cap most frames; one
      // every slow frame, aoSlowFrameComputes=1, barely shortened the queue and one of two runs read p99 16.1 ms)
      // under a cap the number follows the slack the last frame left (~60 us of GPU a compute)
      int cap = FrameCap.uncappedNow() ? 0 : FrameCap.lockNow();
      int fit = Integer.MAX_VALUE;
      if (Config.AO_SKIP_SLOW_FRAMES && cap > 0 && FrameCap.lastStepNs > 0L) {
         double slackNs = 1.0e9 / cap - FrameCap.lastStepNs;
         fit = slackNs <= 0.0 ? 0 : (int)(slackNs / (SunShadow.enabled() ? COMPUTE_NS_ESTIMATE_SUN : COMPUTE_NS_ESTIMATE));
      }
      boolean heavy = fit == 0;
      int slow = Config.AO_SLOW_FRAME_COMPUTES > 0 ? Config.AO_SLOW_FRAME_COMPUTES : frames % 8 == 0 ? 1 : 0; // default: one every 8 slow frames
      int budget = heavy ? slow : Math.min(fit, Math.max(1, Config.AO_COMPUTE_BUDGET)); // deferred computes this frame
      budgetLeft = heavy ? 0 : Math.min(fit, Math.max(1, Config.AO_BAKE_BUDGET)); // the next frame's bakes
      if (heavy) {
         heavyFrames++;
      }
      if (!enabled()) {
         return;
      }
      int needed = mipLevelsNeeded(playerIndex);
      if (needed > lastMipLevels) {
         // zoomed out past what the deferred computes gave the mipmaps: those textures re-bake (lighting only), and the
         // in-bake multiply before the stock mipmap build puts the AO in every level
         for (Info info : INFOS.values()) {
            if (info.has && info.playerIndex == playerIndex && info.mipLevels < needed && info.rc != null && info.rc.chunk == info.chunk) {
               info.chunk.getRenderLevels(playerIndex).invalidateLevel(info.minLevel, 32L);
               info.mipLevels = 3;
               mipRebakes++;
            }
         }
      }
      lastMipLevels = needed;
      if (PENDING.isEmpty()) {
         applyStaged(playerIndex, false);
         restoreWorldFrame(playerIndex); // bakeNoSync
         return;
      }
      VISIBLE.clear();
      java.util.ArrayList<FBORenderChunk> shown = zombie.iso.fboRenderChunk.FBORenderChunkManager.instance.toRenderThisFrame;
      int withoutAo = 0;
      for (int i = 0; i < shown.size(); i++) {
         VISIBLE.add(shown.get(i).index);
         Info si = INFOS.get(shown.get(i).index);
         if (si != null && !si.landed) {
            withoutAo++; // on screen without its first AO (every one waiting is in PENDING)
         }
      }
      shownWithoutAo += withoutAo;
      if (withoutAo > 0) {
         framesShowingWithoutAo++;
      }
      int sunBudget = heavy ? 0 : Math.max(0, Config.SUN_COMPUTE_BUDGET); // sun-step recomputes: a trickle (a step would otherwise burst every texture's compute into a few frames)
      for (int pass = 0; pass < 2 && budget > 0; pass++) { // the textures composited this frame first
         for (int i = 0; i < PENDING.size() && budget > 0; i++) { // (budget 0: nothing this frame)
            Info info = PENDING.get(i);
            if (info.playerIndex != playerIndex || frames < info.readyFrame || info.rc == null || (pass == 0) != VISIBLE.contains(info.rc.index)) {
               continue;
            }
            FBORenderChunk rc = info.rc;
            FBORenderLevels levels = info.chunk.getRenderLevels(playerIndex);
            boolean owned = rc != null && rc.chunk == info.chunk && rc.isInit && rc.getMinLevel() == info.minLevel
               && levels.getFBOForLevel(info.minLevel, info.zoom) == rc && keyOf(info.chunk, info.minLevel, rc) == info.key;
            if (!owned) {
               info.pending = false;
               PENDING.remove(i--);
               continue;
            }
            if (levels.isDirty(info.minLevel, info.zoom)) {
               continue; // it bakes again first; its bakeEnd keeps it queued
            }
            if (info.sunStale && (sunBudget <= 0 || pass == 1 && !Config.SUN_STALE_OFFSCREEN)) {
               continue; // off screen a stale step waits until the texture shows again (1.5 deg: invisible for the frames it takes)
            }
            int fbo = FogPass.fboId(rc.fbo);
            if (fbo <= 0) {
               continue;
            }
            Job job = obtain();
            job.kind = Job.COMPUTE;
            job.fresh = info.bare; // a bare texture's colour holds no AO: the ratio starts from none
            job.stage = Config.SUN_STEP_SYNC && info.sunStale && !info.bare;
            if (!job.stage) {
               BakeSame.relit(info.rc.index); // bakeSkipSame: the texture's colour takes the new term as a ratio
            }
            if (job.stage) {
               System.arraycopy(SunShadow.cWorld, 0, STAGED_SUN, 0, 3);
               STAGED_SUN[3] = SunShadow.cDir[3];
               if (!info.staged) {
                  info.staged = true;
                  STAGED.add(info);
               }
               if (stagedSince < 0L) {
                  stagedSince = frames;
               }
            } else {
               info.staged = false; // a compute of its own (a refresh, a first term) supersedes a staged one
            }
            info.bare = false;
            job.index = rc.index;
            job.key = info.key;
            job.w = rc.w;
            job.h = rc.h;
            job.fbo = fbo;
            job.colorTex = rc.tex.getID();
            job.mipmaps = zombie.debug.DebugOptions.instance.fboRenderChunk.mipMaps.getValue() && !rc.highRes;
            job.mipLevels = job.mipmaps ? needed : 0;
            info.mipLevels = job.mipLevels;
            info.mask = context(job, rc, info.chunk, playerIndex, info.zoom, true);
            info.has = true;
            landed(info, false);
            info.pending = false;
            if (info.sunStale) {
               info.sunStale = false;
               sunBudget--;
            }
            PENDING.remove(i--);
            budget--;
            computed++;
            if (traced(info.chunk)) {
               trace(info.chunk, rc, "deferred compute (fresh=" + job.fresh + ")");
            }
            SpriteRenderer.instance.drawGeneric(job);
            queuedAfterBakes = true; // bakeNoSync: the job leaves the viewport to restoreWorldFrame
         }
      }
      applyStaged(playerIndex, true);
      restoreWorldFrame(playerIndex); // bakeNoSync
   }

   /**
    * sunStepSync, game thread after the frame's computes: once no texture on screen waits for its sun-step compute (or the
    * oldest staged term waited sunStepSyncMaxFrames), every staged term still owned by its texture is applied in one job, so
    * the step shows on the whole screen in one frame. withVisible: VISIBLE holds this frame's composited textures.
    */
   private static void applyStaged(int playerIndex, boolean withVisible) {
      boolean waiting = false;
      if (withVisible) {
         for (int i = 0; i < PENDING.size() && !waiting; i++) {
            Info p = PENDING.get(i);
            waiting = p.sunStale && p.playerIndex == playerIndex && p.rc != null && VISIBLE.contains(p.rc.index);
         }
      }
      if (STAGED.isEmpty()) {
         if (!waiting) {
            SunShadow.syncShown(); // nothing on screen needs the step: the per-frame passes take it
         }
         return;
      }
      boolean forced = waiting && frames - stagedSince >= Math.max(1, Config.SUN_STEP_SYNC_MAX_FRAMES);
      if (waiting && !forced) {
         return;
      }
      Job job = null;
      for (int i = 0; i < STAGED.size(); i++) {
         Info info = STAGED.get(i);
         if (info.playerIndex != playerIndex) {
            continue;
         }
         STAGED.remove(i--);
         if (!info.staged) {
            continue;
         }
         info.staged = false;
         if (!owned(info)) {
            continue;
         }
         if (job == null) {
            job = obtain();
            job.kind = Job.APPLY_STAGED;
         }
         if (job.applyN == job.applyIdx.length) {
            job.applyIdx = java.util.Arrays.copyOf(job.applyIdx, job.applyN * 2);
            job.applyKey = java.util.Arrays.copyOf(job.applyKey, job.applyN * 2);
         }
         BakeSame.relit(info.rc.index); // bakeSkipSame
         job.applyIdx[job.applyN] = info.rc.index;
         job.applyKey[job.applyN] = info.key;
         job.applyN++;
      }
      stagedSince = STAGED.isEmpty() ? -1L : frames;
      if (job != null) {
         stepApplies++;
         stepAppliedTextures += job.applyN;
         if (forced) {
            stepApplyForced++;
         }
         SpriteRenderer.instance.drawGeneric(job);
         queuedAfterBakes = true; // bakeNoSync: the job leaves the viewport to restoreWorldFrame
         SunShadow.stepApplied(STAGED_SUN, STAGED_SUN[3]); // the per-frame passes follow the step the textures now show
      }
   }

   /** The texture is still its chunk's texture of that level pair and zoom (not recycled to another chunk). */
   private static boolean owned(Info info) {
      FBORenderChunk rc = info.rc;
      if (rc == null || info.chunk == null) {
         return false;
      }
      FBORenderLevels levels = info.chunk.getRenderLevels(info.playerIndex);
      return rc.chunk == info.chunk && rc.isInit && rc.getMinLevel() == info.minLevel
         && levels.getFBOForLevel(info.minLevel, info.zoom) == rc && keyOf(info.chunk, info.minLevel, rc) == info.key;
   }

   /** Latency counters: the texture's first AO was issued now (inside its bake, or deferred). */
   private static void landed(Info info, boolean inBake) {
      if (info.landed) {
         return;
      }
      info.landed = true;
      double ms = inBake ? 0.0 : (System.nanoTime() - info.bornNs) / 1.0e6;
      int b = 0;
      if (!inBake) {
         b = FIRST_AO_EDGES.length;
         for (int i = 1; i < FIRST_AO_EDGES.length; i++) {
            if (ms <= FIRST_AO_EDGES[i]) {
               b = i;
               break;
            }
         }
      }
      FIRST_AO_MS[b]++;
      firstAos++;
      firstAoMsSum += ms;
      firstAoMsMax = Math.max(firstAoMsMax, ms);
   }

   /** The first-AO latency counters since launch, for the harness summary (ao_latency=). */
   public static String latency() {
      return "first_aos=" + firstAos + " in_bake=" + FIRST_AO_MS[0] + " le10ms=" + FIRST_AO_MS[1] + " le50ms=" + FIRST_AO_MS[2] + " le100ms=" + FIRST_AO_MS[3]
         + " le250ms=" + FIRST_AO_MS[4] + " le500ms=" + FIRST_AO_MS[5] + " le1000ms=" + FIRST_AO_MS[6] + " gt1000ms=" + FIRST_AO_MS[7]
         + String.format(java.util.Locale.ROOT, " mean_ms=%.1f max_ms=%.1f", firstAos > 0 ? firstAoMsSum / firstAos : 0.0, firstAoMsMax)
         + " shown_without_ao=" + shownWithoutAo + " frames_showing_without_ao=" + framesShowingWithoutAo + " frames=" + frames
         + " arrivals_over_budget=" + arrivalsOverBudget + " heavy_frames=" + heavyFrames + " pending_peak=" + pendingPeakAll;
   }

   /**
    * Fills the job's context sources (the texture itself first) and returns the neighbour slots present. With refresh,
    * a neighbour whose own AO was computed without this texture in its context is queued to compute again.
    */
   private static int context(Job job, FBORenderChunk rc, IsoChunk c, int playerIndex, float zoom, boolean refresh) {
      int s = FBORenderLevels.getTextureScale(zoom);
      int minLevel = rc.getMinLevel();
      job.ppu = AmbientOcclusion.PX_PER_UNIT * Core.tileScale * s;
      job.n = 0;
      job.isoHalfW = rc.w * 0.5F;
      job.isoInvSA = 1.0F / (s * 32.0F * Core.tileScale);
      job.isoS = s;
      job.isoTop = FBORenderChunk.PIXELS_PER_LEVEL * (rc.getTopLevel() - minLevel + 1) + FBORenderLevels.extraHeightForJumboTrees(minLevel, rc.getTopLevel());
      job.sun = SunShadow.enabled() && SunShadow.cDir[3] > 0F;
      boolean deferMasks = inTiles && Config.AO_CONTEXT_PARALLEL && Config.DEV_AO_DUMP_TREE <= 0 && GtAb.on(GtAb.AO_CONTEXT); // aoContextParallel
      if (!deferMasks) {
         job.vegetation = vegetationWanted() && vegetationMask(job.veg, c, minLevel, rc.getTopLevel());
         job.nTrees = job.sun && Config.SUN_SHADOW_TREES || Config.AO && Config.AO_TREE_CANOPY_PCT > 0 ? collectTrees(job, c, minLevel, rc.getTopLevel()) : 0;
         job.trees = job.nTrees > 0;
      }
      System.arraycopy(SunShadow.cWorld, 0, job.sunWorld, 0, 4);
      job.treeDump = 0;
      if (Config.DEV_AO_DUMP_TREE > 0 && treeComputes < Config.DEV_AO_DUMP_TREE && (hasTree(c, minLevel) || job.nTrees > 0)) {
         job.treeDump = ++treeComputes;
         job.dumpWhere = c.wx + "," + c.wy + "," + minLevel + "," + rc.getTopLevel();
      } else if (!Config.DEV_AO_DUMP_CHUNK.isEmpty() && dumpChunk(c)) {
         job.treeDump = ++treeComputes; // devAoDumpChunk: the same dump, into the same numbered directories
         job.dumpWhere = c.wx + "," + c.wy + "," + minLevel + "," + rc.getTopLevel();
      }
      if (job.sun) {
         System.arraycopy(SunShadow.cDir, 0, job.sunDir, 0, 4);
         System.arraycopy(SunShadow.cPerp, 0, job.sunPerp, 0, 4);
         float wz = SunShadow.cWorld[2], wh = (float)Math.sqrt(SunShadow.cWorld[0] * SunShadow.cWorld[0] + SunShadow.cWorld[1] * SunShadow.cWorld[1]);
         job.sunTanElev = wz / Math.max(1e-3F, wh);
         if (!deferMasks) {
            exteriorMask(job.ext, c, minLevel);
            wallMask(job.wall, c, minLevel);
            job.far = Config.SUN_SHADOW_FAR && farGrid(job, c, minLevel) && packFar(job);
         }
      } else {
         job.far = false;
      }
      if (!deferMasks && Config.AO && Config.AO_ROOF_SKIP) {
         roofLevels(job.roofLv, c, minLevel);
      }
      if (!deferMasks) {
         job.lift = Config.AO && (kernelBits() & K_JOIN) != 0 && blockMask(job.block, job.blockH, c, minLevel) && (kernelBits() & K_LIFT) != 0;
      }
      if (deferMasks) { // aoContextParallel: the pure world reads above, for every bake of the frame at once on the workers (flush)
         job.maskChunk = c;
         job.maskMinLevel = minLevel;
         job.maskTopLevel = rc.getTopLevel();
         MASK_JOBS.add(job);
      }
      boolean sunReach = SunShadow.enabled(); // a shadow reaches a whole chunk: any caster here matters to every neighbour
      int casters = -1; // lazily: does anything but floor stand in this chunk (sun shadows)
      job.addSource(rc.depth.getID(), 0.0F, 0.0F, rc.w, rc.h, 0.0F);
      float ox = originX(c, minLevel, rc.w, s);
      float oy = originY(c, minLevel, rc.getTopLevel());
      float depthC = IsoDepthHelper.getChunkDepthData(c.wx, c.wy, c.wx, c.wy, minLevel).depthStart;
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      int mask = 0;
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dy == 0) {
               continue;
            }
            IsoChunk nc = cell == null ? null : cell.getChunk(c.wx + dx, c.wy + dy);
            if (nc == null) {
               continue;
            }
            FBORenderLevels levels = nc.getRenderLevels(playerIndex);
            FBORenderChunk nrc = levels.getFBOForLevel(minLevel, zoom);
            if (nrc == null || nrc == rc || !nrc.isInit || nrc.depth == null || nrc.getMinLevel() != minLevel || nrc.depth.getID() <= 0
                  || levels.isDirty(minLevel, 512L, zoom)) { // not baked yet: its texture holds a previous owner's picture
               continue;
            }
            float nox = originX(nc, minLevel, nrc.w, s);
            float noy = originY(nc, minLevel, nrc.getTopLevel());
            float depthN = IsoDepthHelper.getChunkDepthData(c.wx, c.wy, nc.wx, nc.wy, minLevel).depthStart;
            job.addSource(nrc.depth.getID(), (nox - ox) * s, (noy - oy) * s, nrc.w, nrc.h, depthN - depthC);
            mask |= slot(dx, dy);
            Info ni = INFOS.get(nrc.index);
            boolean reach = false;
            if (refresh && ni != null && ni.has && !ni.pending && ni.key == keyOf(nc, minLevel, nrc) && (ni.mask & slot(-dx, -dy)) == 0) {
               if (sunReach && casters < 0) {
                  casters = occluders(c, minLevel, rc.getTopLevel()) ? 1 : 0;
               }
               reach = sunReach ? casters == 1 : borderOccluders(c, minLevel, rc.getTopLevel(), dx, dy);
            }
            if (refresh && ni != null && ni.has && !ni.pending && ni.key == keyOf(nc, minLevel, nrc) && (ni.mask & slot(-dx, -dy)) == 0
                  && !reach) {
               ni.mask |= slot(-dx, -dy); // nothing stands on our border facing it: its AO is already right
               refreshesSkipped++;
            }
            if (refresh && ni != null && ni.has && !ni.pending && ni.key == keyOf(nc, minLevel, nrc) && (ni.mask & slot(-dx, -dy)) == 0
                  && reach) {
               ni.pending = true;
               ni.readyFrame = frames + SETTLE_FRAMES; // more neighbours of the same wave may still arrive: one refresh for all
               PENDING.add(ni);
               refreshes++;
            }
         }
      }
      return mask;
   }

   // ---- aoContextParallel (2026-09-27, the game-thread offload pass) ----
   private static boolean inTiles; // game thread: between tilesBegin and flush, context() defers the masks
   private static final java.util.ArrayList<Job> MASK_JOBS = new java.util.ArrayList<>();
   public static long maskBatches, maskJobs;

   /** Game thread, the top of performRenderTiles: the bakes about to run defer their masks to flush's batch. */
   public static void tilesBegin() {
      runMasks(); // (anything left from a frame that never reached flush)
      inTiles = enabled();
   }

   /**
    * Game thread, in flush (after the bakes, before the frame is handed to the render thread): the deferred jobs' masks, one
    * frame-worker task per job. They read squares and objects only (the caches above are locked); the jobs were queued in
    * the bakes and are first read by the render thread when it draws this frame's state, after this returns.
    */
   private static void runMasks() {
      int n = MASK_JOBS.size();
      if (n == 0) {
         return;
      }
      maskBatches++;
      maskJobs += n;
      Throwable t = n == 1 ? runMask(0) : FrameBatch.run(n, ChunkAo::runMaskTask);
      if (t != null) {
         Log.warn("aoContextParallel: a mask task failed: " + t);
      }
      MASK_JOBS.clear();
   }

   private static void runMaskTask(int i) throws Throwable {
      Throwable t = runMask(i);
      if (t != null) {
         throw t;
      }
   }

   private static Throwable runMask(int i) {
      Job job = MASK_JOBS.get(i);
      IsoChunk c = job.maskChunk;
      try {
         int minLevel = job.maskMinLevel, topLevel = job.maskTopLevel;
         job.vegetation = vegetationWanted() && vegetationMask(job.veg, c, minLevel, topLevel);
         job.nTrees = job.sun && Config.SUN_SHADOW_TREES || Config.AO && Config.AO_TREE_CANOPY_PCT > 0 ? collectTrees(job, c, minLevel, topLevel) : 0;
         job.trees = job.nTrees > 0;
         if (job.sun) {
            exteriorMask(job.ext, c, minLevel);
            wallMask(job.wall, c, minLevel);
            job.far = Config.SUN_SHADOW_FAR && farGrid(job, c, minLevel) && packFar(job);
         }
         if (Config.AO && Config.AO_ROOF_SKIP) {
            roofLevels(job.roofLv, c, minLevel);
         }
         job.lift = Config.AO && (kernelBits() & K_JOIN) != 0 && blockMask(job.block, job.blockH, c, minLevel) && (kernelBits() & K_LIFT) != 0;
         return null;
      } catch (Throwable t) {
         job.vegetation = false; // a job without masks still draws (AO without vegetation / sun terms) rather than garbage
         job.lift = false;
         job.trees = false;
         job.nTrees = 0;
         job.far = false;
         return t;
      } finally {
         job.maskChunk = null;
      }
   }

   /**
    * The mip levels the composite samples now: the chunk textures are drawn at 1 / zoom of their size into an offscreen
    * buffer at the render scale, so a texel covers zoom / renderScale pixels; trilinear filtering reads floor(log2) + 1.
    */
   private static int mipLevelsNeeded(int playerIndex) {
      float minification = Core.getInstance().getZoom(playerIndex) / Math.max(0.1F, RenderScale.bakeScale()); // dynRes: the lowest scale
      if (minification <= 1.01F) {
         return 0;
      }
      return Math.min(3, (int)Math.floor(Math.log(minification) / Math.log(2.0)) + 1);
   }

   /**
    * Does anything but floor stand on the chunk's border squares facing the neighbour at (dx, dy) (a column, a row, or the
    * corner square), on the texture's levels? Only those can occlude the neighbour's side within the AO radius (< 1 square).
    */
   private static boolean borderOccluders(IsoChunk c, int minLevel, int topLevel, int dx, int dy) {
      for (int z = minLevel; z <= topLevel; z++) {
         for (int i = 0; i < 8; i++) {
            int x = dx < 0 ? 0 : dx > 0 ? 7 : i;
            int y = dy < 0 ? 0 : dy > 0 ? 7 : i;
            zombie.iso.IsoGridSquare sq = c.getGridSquare(x, y, z);
            if (sq != null) {
               java.util.List<zombie.iso.IsoObject> objects = sq.getObjects();
               for (int k = 0; k < objects.size(); k++) {
                  zombie.iso.IsoObject o = objects.get(k);
                  if (o != null && (!o.isFloor() || o.hasAttachedAnimSprites())) { // grass and bushes often hang off the floor object
                     return true;
                  }
               }
            }
            if (dx != 0 && dy != 0) {
               break; // the corner square alone
            }
         }
      }
      return false;
   }

   private static final long[] SIG = new long[9];
   static long borderRefreshes;

   /**
    * aoBorderRefresh (game thread, a bake that changes the texture's depth): the neighbours' AO took this chunk's border
    * squares as context, and the existing refresh only covers a neighbour computed without this chunk at all. So the objects
    * on each border facing a neighbour (with sun shadows: in the whole chunk) are fingerprinted; where that changed since the
    * texture's last geometry bake (a double gate opened or closed, a wall built or removed, a gate's leaves ending their swing into the bake), the neighbour's AO computes
    * again, after this bake; so does one whose AO was computed in an earlier bake of the same frame with something on our
    * border (it read our depth before this bake redrew it: two chunks re-baked together, a gate across their seam). The
    * first bake of a texture only records them (streaming arrivals cost nothing here).
    */
   private static void borderRefresh(Info info, IsoChunk c, int minLevel, int topLevel, int playerIndex, float zoom) {
      boolean sun = SunShadow.enabled();
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            SIG[(dy + 1) * 3 + dx + 1] = dx == 0 && dy == 0 ? (sun ? signature(c, minLevel, topLevel, 0, 0, playerIndex) : 0L) : signature(c, minLevel, topLevel, dx, dy, playerIndex);
         }
      }
      if (!info.sigValid) {
         System.arraycopy(SIG, 0, info.sig, 0, 9);
         info.sigValid = true;
         return;
      }
      boolean whole = sun && SIG[4] != info.sig[4];
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      for (int dy = -1; dy <= 1 && cell != null; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            int k = (dy + 1) * 3 + dx + 1;
            if (k == 4) {
               continue;
            }
            IsoChunk nc = cell.getChunk(c.wx + dx, c.wy + dy);
            FBORenderChunk nrc = nc == null ? null : nc.getRenderLevels(playerIndex).getFBOForLevel(minLevel, zoom);
            Info ni = nrc == null ? null : INFOS.get(nrc.index);
            if (ni == null || !ni.has || ni.pending || ni.chunk != nc || ni.key != keyOf(nc, minLevel, nrc)) {
               continue; // not computed yet (its first compute takes us as we are now) or already queued
            }
            // a neighbour whose AO was computed in an earlier bake of this frame read our depth before this bake redrew it
            boolean sameFrame = ni.bakeComputeFrame == frames && !ni.bare && SIG[k] != 1L;
            if (!whole && SIG[k] == info.sig[k] && !sameFrame) {
               continue;
            }
            ni.pending = true;
            ni.readyFrame = 0L; // this frame's flush, after this bake
            PENDING.add(ni);
            borderRefreshes++;
            if (traced(nc)) {
               trace(nc, nrc, "queued: neighbour " + c.wx + "," + c.wy + (sameFrame && SIG[k] == info.sig[k] ? " re-baked after it this frame" : " changed its border"));
            }
         }
      }
      System.arraycopy(SIG, 0, info.sig, 0, 9);
   }

   /**
    * The objects standing on the chunk's border squares facing (dx, dy) on the texture's levels (dx = dy = 0: on every
    * square of the chunk), as a hash of their identities, sprites (a toggled door keeps its object, swaps its sprite) and
    * whether they draw per frame instead of baking (animating, faded).
    */
   private static long signature(IsoChunk c, int minLevel, int topLevel, int dx, int dy, int playerIndex) {
      boolean whole = dx == 0 && dy == 0;
      int n = whole ? 64 : dx != 0 && dy != 0 ? 1 : 8; // the chunk, the corner square, or a border line
      long h = 1L;
      for (int z = minLevel; z <= topLevel; z++) {
         for (int i = 0; i < n; i++) {
            int x = whole ? i & 7 : dx < 0 ? 0 : dx > 0 ? 7 : i;
            int y = whole ? i >> 3 : dy < 0 ? 0 : dy > 0 ? 7 : i;
            zombie.iso.IsoGridSquare sq = c.getGridSquare(x, y, z);
            if (sq == null) {
               continue;
            }
            java.util.List<zombie.iso.IsoObject> objects = sq.getObjects();
            for (int k = 0; k < objects.size(); k++) {
               zombie.iso.IsoObject o = objects.get(k);
               if (o != null && (!o.isFloor() || o.hasAttachedAnimSprites())) {
                  // animating or faded: drawn per frame, out of the bake's depth (a gate's leaves swing for ~0.3 s after a
                  // toggle; the bake at the swing's end puts them in with the same objects and sprites)
                  int perFrame = (o.isAnimating() ? 1 : 0) | (o.getAlpha(playerIndex) < 1.0F ? 2 : 0);
                  h = h * 1_000_003L + ((long)(z * 64 + y * 8 + x) << 40) + System.identityHashCode(o) * 31L
                     + (o.getSprite() == null ? 0 : o.getSprite().getID()) * 4L + perFrame;
               }
            }
         }
      }
      return h;
   }

   /**
    * No object but floor on the texture's levels of this chunk, and none on the present neighbours' borders facing it
    * (with sun shadows: none anywhere in the present neighbours, a shadow reaches across a whole chunk).
    */
   private static boolean bare(IsoChunk c, int minLevel, int topLevel, int playerIndex, float zoom) {
      if (occluders(c, minLevel, topLevel)) {
         return false;
      }
      boolean sun = SunShadow.enabled();
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            IsoChunk nc = (dx == 0 && dy == 0) || cell == null ? null : cell.getChunk(c.wx + dx, c.wy + dy);
            if (nc != null && nc.getRenderLevels(playerIndex).getFBOForLevel(minLevel, zoom) != null
                  && (sun ? occluders(nc, minLevel, topLevel) : borderOccluders(nc, minLevel, topLevel, -dx, -dy))) {
               return false;
            }
         }
      }
      // a low sun throws the shadows of walls, solid objects, upper floors and trees further than the neighbours (the far
      // field, the tree cards): a texture with such a caster within their reach is not bare (a bare texture takes no sun
      // term at all: a long shadow across open ground stopped on its chunk's edge, 2026-09-27)
      if (sun && cell != null && Config.SUN_SHADOW_BARE_FAR && (Config.SUN_SHADOW_FAR || Config.SUN_SHADOW_TREES)) {
         int reach = Math.max(1, Math.max(Config.SUN_SHADOW_FAR ? (Math.min(64, Math.min(FAR_MARGIN, Config.SUN_SHADOW_FAR_SQUARES)) + 7) / 8 : 1, // (at most 8 chunks: the scan's cost; downwindRefresh reaches further)
            Config.SUN_SHADOW_TREES && Config.SUN_SHADOW_TREE_CARDS ? Math.min(6, Config.SUN_SHADOW_TREE_REACH) : 1));
         for (int dy = -reach; dy <= reach; dy++) {
            for (int dx = -reach; dx <= reach; dx++) {
               if (Math.abs(dx) <= 1 && Math.abs(dy) <= 1) {
                  continue;
               }
               IsoChunk nc = cell.getChunk(c.wx + dx, c.wy + dy);
               if (nc == null) {
                  continue;
               }
               if (Config.SUN_SHADOW_TREES && chunkTrees(nc).length > 0) {
                  return false;
               }
               if (Config.SUN_SHADOW_FAR) {
                  byte[] col = columns(cell, nc.wx, nc.wy);
                  if (col != null) {
                     for (byte h : col) {
                        if (h != 0) {
                           return false;
                        }
                     }
                  }
               }
            }
         }
      }
      return true;
   }

   /** Is every square of these levels that has a floor outdoors (a bare texture under the cloud shadows)? */
   private static boolean allOutdoors(IsoChunk c, int minLevel, int topLevel) {
      for (int z = minLevel; z <= topLevel; z++) {
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               zombie.iso.IsoGridSquare sq = c.getGridSquare(x, y, z);
               if (sq != null && sq.getFloor() != null && !sq.isOutside()) {
                  return false;
               }
            }
         }
      }
      return true;
   }

   /**
    * Render thread (CloudShadow, per composite draw), sunStepFadeMs: while the last applied sun step eases in, this chunk
    * texture's old term handle (out[0]) and kept term handle (out[1]) and the share of the change still to come; else 0.
    */
   static float stepFade(int depthTex, long[] out) {
      return GL.stepFade(depthTex, out);
   }

   /** Render thread (KeepFx): the term before the sun step that eases in now for this chunk texture (by its depth texture), 0 none. */
   static int fadeTerm(int depthTex) {
      return GL.fadeTerm(depthTex);
   }

   /** Render thread (KeepFx): the share of the newest sun step still to come (0: it is done). */
   static float fadeRest() {
      return Config.SUN_STEP_FADE_MS > 0 && GL.fadeNewest != 0L ? GL.rest(GL.fadeNewest, System.nanoTime()) : 0F;
   }

   /** Render thread (CloudShadow, per composite draw): the kept term of a chunk texture by its depth texture, -1 bare open ground, -2 none. */
   static int cloudTerm(int colourTex) {
      return GL.cloudTerm(colourTex);
   }

   /** Render thread (CloudShadow with bindless textures): the kept term's resident handle, -1 bare open ground, -2 none. */
   static long cloudHandle(int depthTex) {
      return GL.cloudHandle(depthTex);
   }

   static long residentHandles;
   static long stagedTerms, appliedTerms, fades, stageAllocs, fadeAllocs; // render thread: sunStepSync terms staged / applied, step fades
   static final int FAR_UNIT = 9; // the kernel's sources use units 0..8
   static final int TREE_UNIT = 10; // sunShadowTreeCards: the trees' silhouettes (a 2D array texture)
   static final int JOIN_UNIT = 11; // aoJoinDepth: the context depth with the furniture runs' insides lifted onto their fronts
   static long farComputes;
   static long keptMipBuilds;

   /** Does anything but floor stand in this chunk on these levels (grass and bushes hanging off floor objects count)? */
   private static boolean occluders(IsoChunk c, int minLevel, int topLevel) {
      for (int z = minLevel; z <= topLevel; z++) {
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               zombie.iso.IsoGridSquare sq = c.getGridSquare(x, y, z);
               if (sq == null) {
                  continue;
               }
               java.util.List<zombie.iso.IsoObject> objects = sq.getObjects();
               for (int k = 0; k < objects.size(); k++) {
                  zombie.iso.IsoObject o = objects.get(k);
                  if (o != null && (!o.isFloor() || o.hasAttachedAnimSprites())) { // grass and bushes often hang off the floor object
                     return true;
                  }
               }
            }
         }
      }
      return false;
   }

   /**
    * sunShadows: which squares around the chunk are outdoors (IsoFlagType.exterior), as bits (row-major, 16 x 16 from
    * VEG_MARGIN squares before the chunk's corner), plane 0 = the texture's lower level, 1 = the upper. Rooms have a
    * roof the texture does not show: the sun never reaches them.
    */
   private static void exteriorMask(int[] ext, IsoChunk c, int minLevel) {
      java.util.Arrays.fill(ext, 0);
      roofColumns(ext, c, minLevel);
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      for (int plane = 0; plane < 2; plane++) {
         for (int y = 0; y < VEG_SIDE; y++) {
            for (int x = 0; x < VEG_SIDE; x++) {
               IsoGridSquare sq = cell.getGridSquare(x0 + x, y0 + y, minLevel + plane);
               // a square that is not loaded (or not there: open air on the upper level) counts as outdoors
               if (sq == null || sq.isOutside()) {
                  int bit = y * VEG_SIDE + x;
                  ext[plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
            }
         }
      }
   }

   /**
    * The squares with a wall on their west edge (its visible face looks east) or their north edge (it looks south), per
    * level of the texture, 16 x 16 bits from 4 squares before the chunk. The sun term takes a wall pixel's normal from
    * these instead of the depth: a wall's painted depth (DEPTH16 steps, brick relief, window recesses) often misses the
    * plane snap, and an unsnapped east wall was then taken as facing a western sun, with cast shadows marched onto it.
    */
   /**
    * aoJoinFaces: the squares of the texture's two levels holding furniture (a counter, a cabinet, an appliance: blockObject).
    * Each such sprite's depth is a box of its square, so a run of them has a face between every two of its squares in the
    * depth wherever a sprite's opaque pixels reach past its neighbour's box: the kernel takes those faces for the run's front.
    */
   private static boolean blockMask(int[] m, int[] h, IsoChunk c, int minLevel) {
      java.util.Arrays.fill(m, 0);
      java.util.Arrays.fill(h, 0);
      boolean anyH = false;
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return false;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      boolean log = Config.DEV_AO_BLOCK_LOG && !Config.DEV_AO_DUMP_CHUNK.isEmpty() && dumpChunkListed(c) && BLOCK_LOGGED.add(((long)c.wx << 32) ^ c.wy ^ ((long)minLevel << 56));
      for (int plane = 0; plane < 2; plane++) {
         for (int y = 0; y < VEG_SIDE; y++) {
            for (int x = 0; x < VEG_SIDE; x++) {
               IsoGridSquare sq = cell.getGridSquare(x0 + x, y0 + y, minLevel + plane);
               if (sq == null) {
                  continue;
               }
               java.util.List<IsoObject> objs = sq.getObjects(); // 42.22: a List (PZArrayList is gone)
               int block = 0;
               int top = 0;
               for (int i = 0; i < objs.size(); i++) {
                  IsoObject o = objs.get(i);
                  int b = blockObject(o);
                  block |= b;
                  if ((b & 1) != 0 && o.getContainer() != null) {
                     top = Math.max(top, surfacePx(o)); // a closed box (a counter, a fridge, a stove): not a table's open legs
                  }
                  if (log && x >= VEG_MARGIN && y >= VEG_MARGIN && x < VEG_MARGIN + 8 && y < VEG_MARGIN + 8) {
                     zombie.iso.sprite.IsoSprite sp = o.getSprite();
                     zombie.core.properties.PropertyContainer pc = sp == null ? null : sp.getProperties();
                     Log.info("chunk ao: block " + (x0 + x) + "," + (y0 + y) + "," + (minLevel + plane) + " " + (sp == null ? "-" : sp.getName()) + " type=" + (sp == null ? "-" : sp.getType())
                        + (pc == null ? "" : " solid=" + pc.has(IsoFlagType.solid) + " solidtrans=" + pc.has(IsoFlagType.solidtrans) + " Surface=" + pc.get("Surface") + " IsTable=" + pc.has("IsTable")
                           + " IsHigh=" + pc.has("IsHigh") + " IsLow=" + pc.has("IsLow") + " Facing=" + pc.get("Facing") + " floor=" + o.isFloor() + " container=" + (o.getContainer() != null)) + " -> " + b);
                  }
               }
               int bit = y * VEG_SIDE + x;
               if ((block & 1) != 0) {
                  m[plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
               if ((block & 2) != 0) {
                  m[16 + plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
               if (top > 0) {
                  int k = plane * 256 + bit;
                  h[k >> 2] |= Math.min(255, top) << ((k & 3) * 8);
                  anyH = true;
               }
            }
         }
      }
      return anyH;
   }

   /** A furniture sprite's Surface (px above its floor at 1x, 96 a level), 0 when it has none or it does not parse. */
   private static int surfacePx(IsoObject o) {
      zombie.iso.sprite.IsoSprite sp = o.getSprite();
      String v = sp == null ? null : sp.getProperties().get("Surface");
      if (v == null) {
         return 0;
      }
      try {
         return Math.max(0, Integer.parseInt(v.trim()));
      } catch (NumberFormatException e) {
         return 0;
      }
   }

   private static final java.util.HashSet<Long> BLOCK_LOGGED = new java.util.HashSet<>(); // devAoBlockLog: chunks logged

   /**
    * 1: a piece of furniture standing on its square up to a surface (counters, cabinets, a fridge, a stove: solid or
    * solidtrans with a Surface); 2: a wall cabinet (IsHigh, a container); 0: anything else: floors, walls, doors, windows,
    * trees, curtains, stairs (their sprite types), seats (a stool's square beside a counter's end does not hide its side).
    */
   private static int blockObject(IsoObject o) {
      zombie.iso.sprite.IsoSprite sp = o.getSprite();
      if (sp == null || o.isFloor()) {
         return 0;
      }
      zombie.iso.SpriteDetails.IsoObjectType t = sp.getType();
      if (t != zombie.iso.SpriteDetails.IsoObjectType.MAX && t != zombie.iso.SpriteDetails.IsoObjectType.normal && t != zombie.iso.SpriteDetails.IsoObjectType.isMoveAbleObject) {
         return 0;
      }
      zombie.core.properties.PropertyContainer pc = sp.getProperties();
      if (pc.has("BedType") || pc.has("SeatMaterial") || pc.has(IsoFlagType.solidfloor)) {
         return 0;
      }
      if (pc.has("IsHigh")) {
         return o.getContainer() != null ? 2 : 0;
      }
      return (pc.has(IsoFlagType.solid) || pc.has(IsoFlagType.solidtrans)) && pc.has("Surface") ? 1 : 0;
   }

   private static boolean dumpChunkListed(IsoChunk c) {
      String v = Config.DEV_AO_DUMP_CHUNK;
      int k = v.indexOf(':');
      if (k >= 0) {
         v = v.substring(0, k);
      }
      for (String e : v.split("/")) {
         String[] p = e.split(",");
         try {
            if (c.wx == Integer.parseInt(p[0].trim()) && c.wy == Integer.parseInt(p[1].trim())) {
               return true;
            }
         } catch (RuntimeException ex) {
            return false;
         }
      }
      return false;
   }

   private static void wallMask(int[] wall, IsoChunk c, int minLevel) {
      java.util.Arrays.fill(wall, 0);
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      for (int plane = 0; plane < 2; plane++) {
         for (int y = 0; y < VEG_SIDE; y++) {
            for (int x = 0; x < VEG_SIDE; x++) {
               IsoGridSquare sq = cell.getGridSquare(x0 + x, y0 + y, minLevel + plane);
               if (sq == null) {
                  continue;
               }
               int bit = y * VEG_SIDE + x;
               if (sq.has(IsoFlagType.cutW) || sq.has(IsoFlagType.WallW) || sq.has(IsoFlagType.WallNW) || sq.has(IsoFlagType.DoorWallW)
                     || sq.has(IsoFlagType.WindowW) || sq.has(IsoFlagType.WallWTrans)) {
                  wall[plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
               if (sq.has(IsoFlagType.cutN) || sq.has(IsoFlagType.WallN) || sq.has(IsoFlagType.WallNW) || sq.has(IsoFlagType.DoorWallN)
                     || sq.has(IsoFlagType.WindowN) || sq.has(IsoFlagType.WallNTrans)) {
                  wall[16 + plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
            }
         }
      }
   }

   // ------------------------------------------------------------------------------------------------ far field (sunShadowFar)

   static final int FAR_MARGIN = 96, FAR_SIDE = 8 + 2 * FAR_MARGIN; // 200 x 200 squares round the chunk (72 before 2026-10-07)
   private static final HashMap<Long, byte[]> COLUMNS = new HashMap<>();
   private static final HashMap<Long, Long> COLUMN_MS = new HashMap<>();
   private static long columnBuilds;

   private static long columnKey(int wx, int wy) {
      return (long)wx << 32 ^ wy & 0xFFFFFFFFL;
   }

   /**
    * A chunk's 8 x 8 column tops (quarter levels above level 0): walls and solid objects to their level's top, upper floors and
    * roof tiles just above their level. Not trees: the kernel's crown proxies already shade them out to two chunks (as columns
    * they came out twice, as blocks: sky-low1 vs sky-low2). Cached per chunk; a geometry bake drops it, and it is
    * rebuilt after a minute anyway (a chunk reloaded with changes).
    * A wall stands on its square's west or north edge, so a building's south and east outer walls belong to the outdoor
    * squares in front of them: such a wall raises the indoor square behind it instead (a column on the outdoor square
    * shaded the facade itself, a grey band with streaks down the windows: pxw-*). Windows and door walls count as walls
    * (as in wallMask: without them each window was a gap in the column wall).
    */
   private static byte[] columns(zombie.iso.IsoCell cell, int wx, int wy) {
      long key = columnKey(wx, wy);
      long now = System.currentTimeMillis();
      byte[] b;
      synchronized (COLUMNS) { // aoContextParallel: the mask tasks share this cache
         b = COLUMNS.get(key);
         Long t = COLUMN_MS.get(key);
         if (b != null && t != null && now - t < 60_000L) {
            return b;
         }
      }
      IsoChunk c = cell.getChunk(wx, wy);
      if (c == null) {
         return null;
      }
      b = new byte[128]; // [0, 64) column tops, [64, 128) bush tops (sunShadowFar: low soft casters past the near march)
      boolean[] held = new boolean[64], below = new boolean[64]; // the level's squares that stand as a column / the level under it
      for (int z = Math.max(0, c.minLevel); z <= Math.min(c.maxLevel, 60); z++) {
         boolean[] t = below;
         below = held;
         held = t;
         java.util.Arrays.fill(held, false);
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               IsoGridSquare sq = c.getGridSquare(x, y, z);
               if (sq == null) {
                  continue;
               }
               int top = 0;
               int gx = wx * 8 + x, gy = wy * 8 + y;
               boolean in = inside(cell, gx, gy, z);
               // its own west / north wall, unless the square is outdoors and the other side inside; the south / east
               // neighbour's wall when that one is outdoors and this square inside. A corner post (WallSE: the piece on the
               // square diagonally outside a building's south-east corner) is no wall of the square
               boolean post = sq.has(IsoFlagType.WallSE);
               // the wall's height from its sprite (CapsuleShadow.edgeTop: a building wall one level, a picket fence half, a
               // chain-link or a railing 0): every wall edge a whole level shaded a van 9 squares behind a chain-link fence
               // at dusk, and threw fences' shadows as walls'
               float wt = 0F;
               if (!post) {
                  if (solidEdgeW(sq) && (in || !inside(cell, gx - 1, gy, z))) wt = Math.max(wt, CapsuleShadow.edgeTop(sq, false));
                  if (solidEdgeN(sq) && (in || !inside(cell, gx, gy - 1, z))) wt = Math.max(wt, CapsuleShadow.edgeTop(sq, true));
               }
               if (wt <= 0.05F && in) {
                  IsoGridSquare e = cell.getGridSquare(gx + 1, gy, z), s = cell.getGridSquare(gx, gy + 1, z);
                  if (e != null && !e.has(IsoFlagType.WallSE) && solidEdgeW(e) && !inside(cell, gx + 1, gy, z)) wt = Math.max(wt, CapsuleShadow.edgeTop(e, false));
                  if (s != null && !s.has(IsoFlagType.WallSE) && solidEdgeN(s) && !inside(cell, gx, gy + 1, z)) wt = Math.max(wt, CapsuleShadow.edgeTop(s, true));
               }
               boolean wall = wt > 0.05F;
               // a roof or an upper floor is a column only over something standing (an indoor square, a solid object, a
               // column of the level under it): an eave or a balcony over open ground is a thin slab, and as a column from
               // the ground up it shaded the facade under it down to the storey seam (a band that stopped there: pxw-*)
               IsoGridSquare under = z > c.minLevel ? c.getGridSquare(x, y, z - 1) : null;
               boolean held0 = below[y * 8 + x] || indoor(under) || under != null && (under.has(IsoFlagType.solid) || under.has(IsoFlagType.solidtrans));
               if (wall) {
                  top = z * 4 + Math.max(1, Math.round(Math.min(1F, wt) * 4F));
               } else if (sq.has(IsoFlagType.solid) || sq.has(IsoFlagType.solidtrans)) {
                  // a solid object (a dumpster, a tank, a crate stack) stands about half a level tall: as a whole level it threw
                  // an 18-square shadow at an 8 deg sun, and the characters' far shade put a van beside one in its shadow
                  top = z * 4 + 2;
               } else if (held0 && roof(sq)) {
                  top = z * 4 + 2;
               } else if (held0 && z > 0 && sq.getFloor() != null) {
                  top = z * 4 + 1;
               }
               held[y * 8 + x] = top > 0;
               if (top > (b[y * 8 + x] & 0xFF)) {
                  b[y * 8 + x] = (byte)Math.min(255, top);
               }
               int bush = bushTop(sq, z);
               if (bush > (b[64 + y * 8 + x] & 0xFF)) {
                  b[64 + y * 8 + x] = (byte)Math.min(255, bush);
               }
            }
         }
      }
      synchronized (COLUMNS) {
         if (COLUMNS.size() > 4096) {
            COLUMNS.clear();
            COLUMN_MS.clear();
         }
         COLUMNS.put(key, b);
         COLUMN_MS.put(key, now);
         columnBuilds++;
      }
      return b;
   }

   /** The column top on a square (quarter levels above level 0, the far field's map), 0 none or not loaded. Any thread. */
   static int columnTop(int x, int y) {
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return 0;
      }
      byte[] col = columns(cell, Math.floorDiv(x, 8), Math.floorDiv(y, 8));
      return col == null ? 0 : col[Math.floorMod(y, 8) * 8 + Math.floorMod(x, 8)] & 0xFF;
   }

   /** A bush or hedge on the square: its top in quarter levels above level 0 (half a level), else 0. */
   private static int bushTop(IsoGridSquare sq, int z) {
      java.util.List<IsoObject> objects = sq.getObjects(); // 42.22: a List (PZArrayList is gone)
      for (int i = 0; i < objects.size(); i++) {
         IsoObject o = objects.get(i);
         if (!(o instanceof IsoTree) && o.getSprite() != null && o.getSprite().isBush) {
            return z * 4 + 2;
         }
      }
      return 0;
   }

   /**
    * A wall edge for the far field's columns: not a see-through one (a chain-link or bar fence, WallWTrans / WallNTrans): as a
    * full-height opaque column it threw a wall's shadow 18+ squares at dusk, and put a van beside one in its shade (the van
    * then cast none, 2026-10-07). Their own shadows come from the near march.
    */
   static boolean solidEdgeW(IsoGridSquare sq) {
      return edgeW(sq) && !(sq.has(IsoFlagType.WallWTrans) && !sq.has(IsoFlagType.WallW) && !sq.has(IsoFlagType.cutW));
   }

   static boolean solidEdgeN(IsoGridSquare sq) {
      return edgeN(sq) && !(sq.has(IsoFlagType.WallNTrans) && !sq.has(IsoFlagType.WallN) && !sq.has(IsoFlagType.cutN));
   }

   static boolean edgeW(IsoGridSquare sq) {
      return sq.has(IsoFlagType.cutW) || sq.has(IsoFlagType.WallW) || sq.has(IsoFlagType.WallNW) || sq.has(IsoFlagType.DoorWallW)
         || sq.has(IsoFlagType.WindowW) || sq.has(IsoFlagType.WallWTrans);
   }

   static boolean edgeN(IsoGridSquare sq) {
      return sq.has(IsoFlagType.cutN) || sq.has(IsoFlagType.WallN) || sq.has(IsoFlagType.WallNW) || sq.has(IsoFlagType.DoorWallN)
         || sq.has(IsoFlagType.WindowN) || sq.has(IsoFlagType.WallNTrans);
   }

   /** Inside a building (the exterior mask's rule: a square that is not there counts as outdoors). */
   private static boolean indoor(IsoGridSquare sq) {
      return sq != null && !sq.isOutside();
   }

   /** Inside a building's footprint: indoors on this level or the one under it (a gable wall stands on the attic level, whose
    * squares under the roof are not indoors). */
   private static boolean inside(zombie.iso.IsoCell cell, int x, int y, int z) {
      return indoor(cell.getGridSquare(x, y, z)) || z > 0 && indoor(cell.getGridSquare(x, y, z - 1));
   }

   private static boolean farDumped;

   /** dev (devFarDump=x,y,r): the column tops round x, y once every chunk there is loaded (rows north to south). */
   private static void farDump(zombie.iso.IsoCell cell) {
      String[] p = Config.DEV_FAR_DUMP.split(",");
      int x0 = Integer.parseInt(p[0].trim()), y0 = Integer.parseInt(p[1].trim()), r = Integer.parseInt(p[2].trim());
      StringBuilder sb = new StringBuilder("far columns round " + x0 + "," + y0 + " (quarter levels, base 36; row = y, first column x = " + (x0 - r) + "):");
      for (int y = y0 - r; y <= y0 + r; y++) {
         sb.append('\n').append(y).append(' ');
         for (int x = x0 - r; x <= x0 + r; x++) {
            byte[] col = columns(cell, Math.floorDiv(x, 8), Math.floorDiv(y, 8));
            if (col == null) {
               return; // not loaded yet: the next job tries again
            }
            int h = col[Math.floorMod(y, 8) * 8 + Math.floorMod(x, 8)] & 0xFF;
            sb.append(h == 0 ? '.' : Character.forDigit(Math.min(35, h), 36));
         }
      }
      farDumped = true;
      Log.info(sb.toString());
   }

   private static long downwindQueued;

   /**
    * sunShadowFar, a chunk baked with its geometry (streamed in, or changed): at a low sun its walls, bushes and trees throw
    * shadows several chunks away from the sun, onto textures computed without them (the chunk was not loaded, or stood
    * otherwise). Those textures, in a band downwind as far as a FAR_TALLEST caster's shadow reaches, compute again as a sun
    * step does (staged, applied together, eased in). Bare ones too: a new caster may end their bareness.
    */
   private static void downwindRefresh(IsoChunk c) {
      if (!Config.SUN_SHADOW_FAR || !SunShadow.enabled() || SunShadow.cDir[3] <= 0F) {
         return;
      }
      float sx = SunShadow.cWorld[0], sy = SunShadow.cWorld[1], sz = SunShadow.cWorld[2];
      float sl = (float)Math.sqrt(sx * sx + sy * sy);
      if (sl < 1e-3F) {
         return;
      }
      float need = Math.min(Math.min(FAR_MARGIN, Config.SUN_SHADOW_FAR_SQUARES), FAR_TALLEST * sl / Math.max(1e-3F, sz));
      if (need < 12F) {
         return; // a high sun: the near march and the neighbours' refreshes cover it
      }
      float dx = -sx / sl, dy = -sy / sl; // away from the sun
      float ox = c.wx * 8 + 4F, oy = c.wy * 8 + 4F;
      for (Info info : INFOS.values()) {
         if (info.chunk == null || info.chunk == c || info.pending || info.rc == null || !info.has) {
            continue;
         }
         float rx = info.chunk.wx * 8 + 4F - ox, ry = info.chunk.wy * 8 + 4F - oy;
         float along = rx * dx + ry * dy, across = Math.abs(rx * dy - ry * dx);
         if (along < 4F || along > need + 8F || across > 10F) {
            continue;
         }
         info.pending = true;
         info.sunStale = true;
         info.readyFrame = 0L;
         PENDING.add(info);
         downwindQueued++;
      }
   }

   /** The tallest caster the far field expects (squares): what decides how far towards the sun the window is filled. */
   private static final float FAR_TALLEST = 24F;

   /**
    * The column heights round the chunk, above the texture's lowest level, into the job; with sunShadowFarTrees the trees'
    * crowns too (G: their tops, splatted over the crown's radius); false when nothing stands up. Only the part of the window
    * towards the sun that a FAR_TALLEST caster's shadow could cross from is filled (a high sun: the chunks next door).
    */
   private static boolean farGrid(Job job, IsoChunk c, int minLevel) {
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return false;
      }
      if (!Config.DEV_FAR_DUMP.isEmpty() && !farDumped) {
         farDump(cell);
      }
      java.util.Arrays.fill(job.farH, (byte)0);
      java.util.Arrays.fill(job.farT, (byte)0);
      java.util.Arrays.fill(job.farL, (byte)-1);
      java.util.Arrays.fill(job.farP, (byte)0);
      job.farTrees = false;
      int x0 = c.wx * 8 - FAR_MARGIN, y0 = c.wy * 8 - FAR_MARGIN;
      int base = minLevel * 4;
      int max = 0;
      // towards the sun on the ground, and how far a FAR_TALLEST caster's shadow reaches at this height
      float swx = job.sunWorld[0], swy = job.sunWorld[1], swl = (float)Math.sqrt(swx * swx + swy * swy);
      float need = Math.min(FAR_MARGIN, FAR_TALLEST / Math.max(0.02F, job.sunTanElev));
      float ux = swl > 1e-3F ? swx / swl * need : 0F, uy = swl > 1e-3F ? swy / swl * need : 0F;
      int lx0 = Math.max(0, (int)Math.floor(FAR_MARGIN + Math.min(0F, ux) - 4F)), lx1 = Math.min(FAR_SIDE - 1, (int)Math.ceil(FAR_MARGIN + 8 + Math.max(0F, ux) + 4F));
      int ly0 = Math.max(0, (int)Math.floor(FAR_MARGIN + Math.min(0F, uy) - 4F)), ly1 = Math.min(FAR_SIDE - 1, (int)Math.ceil(FAR_MARGIN + 8 + Math.max(0F, uy) + 4F));
      boolean trees = Config.SUN_SHADOW_FAR_TREES && Config.SUN_SHADOW_TREES && job.sun;
      for (int cy = Math.floorDiv(y0 + ly0, 8); cy <= Math.floorDiv(y0 + ly1, 8); cy++) {
         for (int cx = Math.floorDiv(x0 + lx0, 8); cx <= Math.floorDiv(x0 + lx1, 8); cx++) {
            if (trees) {
               IsoChunk tc = cell.getChunk(cx, cy);
               if (tc != null) {
                  max = Math.max(max, farTrees(job, tc, x0, y0, base, minLevel));
               }
            }
            byte[] col = columns(cell, cx, cy);
            if (col == null) {
               continue;
            }
            for (int y = 0; y < 8; y++) {
               int gy = cy * 8 + y - y0;
               if (gy < 0 || gy >= FAR_SIDE) {
                  continue;
               }
               for (int x = 0; x < 8; x++) {
                  int gx = cx * 8 + x - x0;
                  if (gx < 0 || gx >= FAR_SIDE) {
                     continue;
                  }
                  int h = (col[y * 8 + x] & 0xFF) - base;
                  if (h > 0) {
                     job.farH[gy * FAR_SIDE + gx] = (byte)h;
                     max = Math.max(max, h);
                  }
                  int hp = (col[64 + y * 8 + x] & 0xFF) - base;
                  if (hp > 0) {
                     job.farP[gy * FAR_SIDE + gx] = (byte)hp;
                     max = Math.max(max, hp);
                  }
               }
            }
         }
      }
      if (anyBush(job.farP)) {
         blurBushes(job);
      }
      job.farMaxH = max * 0.25F * 2.4494897F;
      return max > 0;
   }

   private static boolean anyBush(byte[] p) {
      for (byte b : p) {
         if (b != 0) {
            return true;
         }
      }
      return false;
   }

   /**
    * The bush map spread 3 x 3 (the tops kept where a bush stands, a third of its neighbours' around): a hedge is one square
    * deep, and the far march's steps (a square or more) sampled it as a ladder of dark rungs along the shadow.
    */
   private static void blurBushes(Job job) {
      byte[] p = job.farP, t = job.farScratch;
      System.arraycopy(p, 0, t, 0, p.length);
      for (int y = 1; y < FAR_SIDE - 1; y++) {
         for (int x = 1; x < FAR_SIDE - 1; x++) {
            int o = y * FAR_SIDE + x;
            if ((t[o] & 0xFF) != 0) {
               continue;
            }
            int m = 0;
            for (int dy = -1; dy <= 1; dy++) {
               for (int dx = -1; dx <= 1; dx++) {
                  m = Math.max(m, t[o + dy * FAR_SIDE + dx] & 0xFF);
               }
            }
            if (m > 0) {
               p[o] = (byte)Math.max(1, m * 2 / 3);
            }
         }
      }
   }

   /**
    * sunShadowFarTrees: a chunk's trees on the texture's levels into the job's crown map (G of the far field): each tree's
    * top (quarter levels above the texture's lowest level) over the squares within its crown's radius, and the
    * leaves it carries (A). Returns the tallest.
    */
   private static int farTrees(Job job, IsoChunk tc, int x0, int y0, int base, int minLevel) {
      Object[] entry = chunkTreeEntry(tc);
      float[] t = (float[])entry[1], leaves = (float[])entry[3];
      int max = 0;
      for (int k = 0; k + 3 < t.length; k += 4) {
         int z = (int)t[k + 2];
         if (z < minLevel || z > minLevel + 1) {
            continue;
         }
         float lv = t[k + 3];
         int top = Math.min(255, Math.round((z + lv) * 4F) - base);
         if (top <= 0) {
            continue;
         }
         float rc = lv >= 4.5F ? 3.3F : lv >= 3.5F ? 2.4F : lv >= 2F ? 1.5F : 0.6F;
         float fx = t[k] + 0.5F - x0, fy = t[k + 1] + 0.5F - y0;
         int r = (int)Math.ceil(rc);
         for (int gy = Math.max(0, (int)fy - r); gy <= Math.min(FAR_SIDE - 1, (int)fy + r); gy++) {
            for (int gx = Math.max(0, (int)fx - r); gx <= Math.min(FAR_SIDE - 1, (int)fx + r); gx++) {
               float ddx = gx + 0.5F - fx, ddy = gy + 0.5F - fy;
               if (ddx * ddx + ddy * ddy > rc * rc) {
                  continue;
               }
               int o = gy * FAR_SIDE + gx;
               if (top > (job.farT[o] & 0xFF)) {
                  job.farT[o] = (byte)top;
                  job.farL[o] = (byte)Math.round(leaves[k / 4] * 255F);
               }
            }
         }
         max = Math.max(max, top);
         job.farTrees = true;
      }
      return max;
   }

   /**
    * Game thread, right after farGrid: the far field's four planes interleaved as the texture takes them, so the render
    * thread uploads one block (it built them byte by byte per baked texture: ~3 % of the render thread, 2026-10-09).
    */
   private static boolean packFar(Job job) {
      byte[] o = job.farRGBA, h = job.farH, t = job.farT, p = job.farP, l = job.farL;
      for (int i = 0, k = 0; i < FAR_SIDE * FAR_SIDE; i++, k += 4) {
         o[k] = h[i];
         o[k + 1] = t[i];
         o[k + 2] = p[i];
         o[k + 3] = l[i];
      }
      return true;
   }

   /** The neighbour slots whose texture of this level pair and zoom exists and is baked. */
   private static int presentMask(IsoChunk c, int minLevel, int playerIndex, float zoom) {
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      int mask = 0;
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            IsoChunk nc = (dx == 0 && dy == 0) || cell == null ? null : cell.getChunk(c.wx + dx, c.wy + dy);
            if (nc == null) {
               continue;
            }
            FBORenderLevels levels = nc.getRenderLevels(playerIndex);
            FBORenderChunk nrc = levels.getFBOForLevel(minLevel, zoom);
            if (nrc != null && nrc.isInit && !levels.isDirty(minLevel, 512L, zoom)) {
               mask |= slot(dx, dy);
            }
         }
      }
      return mask;
   }

   private static int treeComputes; // dev (devAoDumpTree)
   private static int chunkComputes; // dev (devAoDumpChunk)

   /** Dev (devAoDumpChunk = "wx,wy/wx,wy/...[:N]"): is this compute one of the first N (8) of those chunks? */
   private static boolean dumpChunk(IsoChunk c) {
      try {
         String v = Config.DEV_AO_DUMP_CHUNK;
         int n = 8;
         int k = v.indexOf(':');
         if (k >= 0) {
            n = Integer.parseInt(v.substring(k + 1).trim());
            v = v.substring(0, k);
         }
         for (String e : v.split("/")) {
            String[] p = e.split(",");
            if (c.wx == Integer.parseInt(p[0].trim()) && c.wy == Integer.parseInt(p[1].trim())) {
               return chunkComputes++ < n;
            }
         }
         return false;
      } catch (RuntimeException e) {
         return false;
      }
   }

   /** Does a tree stand in this chunk on the texture's levels (dev: devAoDumpTree)? */
   private static boolean hasTree(IsoChunk c, int minLevel) {
      for (int y = 0; y < 8; y++) {
         for (int x = 0; x < 8; x++) {
            IsoGridSquare sq = c.getGridSquare(x, y, minLevel);
            if (sq != null && sq.getTree() != null) {
               return true;
            }
         }
      }
      return false;
   }

   /** The vegetation mask covers the chunk and this many squares around it (neighbours' tree crowns reach in). */
   private static final int VEG_MARGIN = 4;
   private static final int VEG_SIDE = 8 + 2 * VEG_MARGIN; // 16: 256 bits, 8 ints a plane
   private static final int TREE_REACH = 3; // a baked tree's crown spans up to 7 squares along its screen row

   /**
    * aoStrengthVegetationPct / aoStrengthPlantPct / aoPlantLeafOcclusion: which squares around the chunk hold vegetation, as bits (row-major, 16 x 16 from VEG_MARGIN
    * squares before the chunk's corner): planes 0-2 for the texture's first three levels (bushes, grass, flowers: sprites
    * flagged isBush / canBeRemoved / vegitation), plane 3 for tree crowns at any height (the tree's square and the squares
    * its crown covers along its screen row, x + k, y - k). The kernel reconstructs each "object" pixel's square from its
    * depth and texture position and looks it up. Nothing to build (false) when vegetation and objects share a strength.
    */
   /** The kernel tells trees and plants apart: their strengths differ from the objects', or plants skip their leaves' taps. */
   private static boolean vegetationWanted() {
      return Config.AO && (!Config.AO_PLANT_LEAF_OCCLUSION || Config.AO_STRENGTH_VEGETATION_PCT != Config.AO_STRENGTH_OBJECT_PCT
         || Config.AO_STRENGTH_PLANT_PCT != Config.AO_STRENGTH_OBJECT_PCT);
   }

   private static boolean vegetationMask(int[] veg, IsoChunk c, int minLevel, int topLevel) {
      java.util.Arrays.fill(veg, 0);
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return false;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      boolean any = false;
      for (int z = minLevel; z <= topLevel; z++) {
         int plane = Math.min(2, z - minLevel);
         for (int y = y0 - TREE_REACH; y < y0 + VEG_SIDE + TREE_REACH; y++) {
            for (int x = x0 - TREE_REACH; x < x0 + VEG_SIDE + TREE_REACH; x++) {
               IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq == null) {
                  continue;
               }
               java.util.List<IsoObject> objects = sq.getObjects(); // 42.22: a List (PZArrayList is gone)
               for (int i = 0; i < objects.size(); i++) {
                  IsoObject o = objects.get(i);
                  if (o instanceof IsoTree) {
                     for (int k = -TREE_REACH; k <= TREE_REACH; k++) {
                        any |= markVegetation(veg, 3, x + k - x0, y - k - y0);
                        any |= markVegetation(veg, 3, x + k + 1 - x0, y - k - y0);
                     }
                  } else if (isVegetation(o.getSprite())) {
                     any |= markVegetation(veg, plane, x - x0, y - y0);
                  }
               }
            }
         }
      }
      return any;
   }

   /** sunShadowTrees / aoTreeCanopyPct: a compute sees the trees of the chunks this far around its own (shadows ~2 chunks long at a low sun). */
   private static final int TREE_CHUNK_REACH = 2;
   static final int MAX_TREES = 32;
   private static final java.util.HashMap<Long, Object[]> CHUNK_TREES = new java.util.HashMap<>(); // chunk (wx, wy) -> chunkTreeEntry's array

   /**
    * The trees round the texture as crown proxies for the kernel (nearest first, at most MAX_TREES): treeA = (centre x, y
    * relative to the chunk's corner, crown centre height, horizontal radius), treeB = (vertical radius, top, foot height,
    * card x + y), heights in squares above the texture's lowest level. A crown is an ellipsoid centred on the tree's card
    * (TreeBake draws the sprite as a camera-facing card through the square's south corner, x + y = the square's + 2), sized
    * from the sprite (IsoTree.renderInner's JUMBO sizes). Every texture a tree reaches gets the same proxy, so the copies of
    * one tree in neighbouring textures shade alike (a march through the sampled depths differed per texture: seams). Returns
    * the count.
    */
   private static int collectTrees(Job job, IsoChunk c, int minLevel, int topLevel) {
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return 0;
      }
      float ccx = c.wx * 8 + 4F, ccy = c.wy * 8 + 4F;
      int n = 0;
      float[] dist = job.treeDist; // (per job: the mask tasks run in parallel)
      // sunShadowTreeCards: a tree further out takes part when its sun shadow (its foot to where its top's shadow lands,
      // widened by the crown) crosses the chunk; nearer ones as before (the crown proxies: the tree's own shade, the sky)
      boolean cards = job.sun && Config.SUN_SHADOW_TREES && Config.SUN_SHADOW_TREE_CARDS;
      job.cards = false;
      boolean farTreesOn = Config.SUN_SHADOW_FAR && Config.SUN_SHADOW_FAR_TREES;
      float sx = SunShadow.cWorld[0], sy = SunShadow.cWorld[1], sz = SunShadow.cWorld[2];
      float sl = (float)Math.sqrt(sx * sx + sy * sy);
      float run = sl / Math.max(0.035F, sz); // squares of shadow along the ground per square of height
      float dxs = sl > 1e-3F ? -sx / sl : 0F, dys = sl > 1e-3F ? -sy / sl : 0F; // away from the sun on the ground
      float bx0 = c.wx * 8 - 1F, by0 = c.wy * 8 - 1F, bx1 = c.wx * 8 + 9F, by1 = c.wy * 8 + 9F;
      int reach = cards ? Math.max(TREE_CHUNK_REACH, Math.min(6, Config.SUN_SHADOW_TREE_REACH)) : TREE_CHUNK_REACH;
      for (int dy = -reach; dy <= reach; dy++) {
         for (int dx = -reach; dx <= reach; dx++) {
            IsoChunk nc = dx == 0 && dy == 0 ? c : cell.getChunk(c.wx + dx, c.wy + dy);
            if (nc == null) {
               continue;
            }
            Object[] entry = chunkTreeEntry(nc);
            float[] t = (float[])entry[1];
            IsoTree[] trees = (IsoTree[])entry[2];
            float[] leaves = (float[])entry[3];
            boolean near = Math.abs(dx) <= TREE_CHUNK_REACH && Math.abs(dy) <= TREE_CHUNK_REACH;
            for (int k = 0; k + 3 < t.length; k += 4) {
               int z = (int)t[k + 2];
               if (z < minLevel || z > topLevel) {
                  continue;
               }
               float fx = t[k] + 0.5F, fy = t[k + 1] + 0.5F;
               float d = (float)Math.hypot(fx - ccx, fy - ccy);
               if (cards) {
                  float lv = t[k + 3];
                  float hs = lv * 2.4494897F;
                  float rc = lv >= 4.5F ? 3.3F : lv >= 3.5F ? 2.4F : lv >= 2F ? 1.5F : 0.6F;
                  float len = Math.min(farTreesOn ? Math.max(4, Config.SUN_SHADOW_TREE_CARD_FAR) + 1F : 48F, hs * run); // (the far field's crowns past the cards' reach)
                  boolean hits = segmentNearBox(fx, fy, fx + dxs * len, fy + dys * len, rc + 0.5F, bx0, by0, bx1, by1);
                  if (!hits && !near) {
                     continue;
                  }
                  if (!hits) {
                     d += 1000F; // a crown proxy only (its sky, its own shade): after every tree whose shadow lands here
                  }
               } else if (!near) {
                  continue;
               }
               int at;
               if (n < MAX_TREES) {
                  at = n++;
               } else {
                  at = 0; // the farthest kept one makes room
                  for (int q = 1; q < MAX_TREES; q++) {
                     if (dist[q] > dist[at]) at = q;
                  }
                  if (d >= dist[at]) {
                     continue;
                  }
               }
               dist[at] = d;
               float levels = t[k + 3];
               float hSq = levels * 2.4494897F;
               float foot = (z - minLevel) * 2.4494897F;
               float rh = levels >= 4.5F ? 3.3F : levels >= 3.5F ? 2.4F : levels >= 2F ? 1.5F : 0.6F;
               float sum = t[k] - c.wx * 8 + t[k + 1] - c.wy * 8 + 2F;
               float lat = t[k] - c.wx * 8 - (t[k + 1] - c.wy * 8);
               job.treeA[at * 4] = (sum + lat) * 0.5F;
               job.treeA[at * 4 + 1] = (sum - lat) * 0.5F;
               job.treeA[at * 4 + 2] = foot + 0.6F * hSq;
               job.treeA[at * 4 + 3] = rh;
               job.treeL[at] = leaves[k / 4];
               job.treeB[at * 4] = 0.4F * hSq;
               job.treeB[at * 4 + 1] = foot + hSq;
               job.treeB[at * 4 + 2] = foot;
               job.treeB[at * 4 + 3] = sum;
               // the card: its foot (the square's centre, where the sprite's trunk stands), the silhouette's layer and mapping
               int layer = cards && d < 1000F ? TreeSilhouette.layerFor(trees[k / 4], job.treeMap, 0) : -1;
               job.treeC[at * 4] = fx - c.wx * 8;
               job.treeC[at * 4 + 1] = fy - c.wy * 8;
               job.treeC[at * 4 + 2] = foot;
               job.treeC[at * 4 + 3] = layer;
               job.treeD[at * 4] = layer >= 0 ? job.treeMap[0] : 0F;
               job.treeD[at * 4 + 1] = layer >= 0 ? job.treeMap[1] : 0F;
               job.treeD[at * 4 + 2] = layer >= 0 ? job.treeMap[2] : 0F;
               job.treeD[at * 4 + 3] = 0F;
            }
         }
      }
      for (int i = 0; i < n; i++) {
         if (job.treeC[i * 4 + 3] >= 0F) {
            job.cards = true;
         }
      }
      return n;
   }

   /** Does the segment (x0, y0)-(x1, y1) come within r of the box [bx0, bx1] x [by0, by1] (slabs of the box grown by r)? */
   private static boolean segmentNearBox(float x0, float y0, float x1, float y1, float r, float bx0, float by0, float bx1, float by1) {
      float ax0 = bx0 - r, ay0 = by0 - r, ax1 = bx1 + r, ay1 = by1 + r;
      float t0 = 0F, t1 = 1F;
      float dx = x1 - x0, dy = y1 - y0;
      if (Math.abs(dx) < 1e-6F) {
         if (x0 < ax0 || x0 > ax1) {
            return false;
         }
      } else {
         float ta = (ax0 - x0) / dx, tb = (ax1 - x0) / dx;
         t0 = Math.max(t0, Math.min(ta, tb));
         t1 = Math.min(t1, Math.max(ta, tb));
      }
      if (Math.abs(dy) < 1e-6F) {
         if (y0 < ay0 || y0 > ay1) {
            return false;
         }
      } else {
         float ta = (ay0 - y0) / dy, tb = (ay1 - y0) / dy;
         t0 = Math.max(t0, Math.min(ta, tb));
         t1 = Math.min(t1, Math.max(ta, tb));
      }
      return t0 <= t1;
   }

   /** A chunk's trees on any level: x, y, z, sprite height in levels per tree; cached 600 frames (trees are rarely felled). */
   private static float[] chunkTrees(IsoChunk c) {
      return (float[])chunkTreeEntry(c)[1];
   }

   /**
    * A bake that changed a chunk's geometry: its trees are read again (planted, felled, grown: the cache held the old ones
    * for up to 600 frames); when they differ, every texture in the trees' shadow reach computes again (a tree's shadow falls
    * on textures that did not bake: a felled tree's shadow stayed, a new one's never came).
    */
   private static void treesMaybeChanged(IsoChunk c) {
      long key = ((long)c.wx << 32) ^ (c.wy & 0xFFFFFFFFL);
      Object[] old = CHUNK_TREES.remove(key);
      if (old == null || !Config.SUN_SHADOWS && !(Config.AO && Config.AO_TREE_CANOPY_PCT > 0)) {
         return;
      }
      Object[] fresh = chunkTreeEntry(c);
      // (a turned season too: the shade follows the leaves, TreeLeaves; and a change that a compute between the sprites'
      // change and this bake has already read: the textures computed before it hold the old trees)
      if (!(Boolean)old[4] && sameTrees(old, fresh)) {
         return;
      }
      int reach = Math.max(TREE_CHUNK_REACH, Config.SUN_SHADOW_TREE_CARDS ? Math.min(6, Config.SUN_SHADOW_TREE_REACH) : 0);
      for (Info info : INFOS.values()) {
         if (info.has && !info.pending && info.rc != null && info.chunk != null && Math.abs(info.chunk.wx - c.wx) <= reach
               && Math.abs(info.chunk.wy - c.wy) <= reach) {
            info.pending = true;
            info.readyFrame = frames + SETTLE_FRAMES;
            PENDING.add(info);
            treeRequeued++;
         }
      }
   }

   private static boolean sameTrees(Object[] a, Object[] b) {
      return java.util.Arrays.equals((float[])a[1], (float[])b[1]) && java.util.Arrays.equals((float[])a[3], (float[])b[3]);
   }

   /**
    * chunkTrees with the trees themselves: {frame, float[] x, y, z, levels, IsoTree[] (one per four floats), float[] the leaves
    * each carries (TreeLeaves), Boolean: differs from the entry it replaced (treesMaybeChanged)}.
    */
   private static Object[] chunkTreeEntry(IsoChunk c) {
      long key = ((long)c.wx << 32) ^ (c.wy & 0xFFFFFFFFL);
      Object[] e;
      synchronized (CHUNK_TREES) { // aoContextParallel: the mask tasks share this cache
         e = CHUNK_TREES.get(key);
         if (e != null && frames - (Long)e[0] < 600L) {
            return e;
         }
      }
      float[] out = new float[16];
      IsoTree[] objs = new IsoTree[4];
      float[] leaves = new float[4];
      int n = 0;
      for (int z = c.minLevel; z <= c.maxLevel; z++) {
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               IsoGridSquare sq = c.getGridSquare(x, y, z);
               IsoTree t = sq == null ? null : sq.getTree();
               if (t == null) {
                  continue;
               }
               if (n + 4 > out.length) {
                  out = java.util.Arrays.copyOf(out, out.length * 2);
                  objs = java.util.Arrays.copyOf(objs, objs.length * 2);
                  leaves = java.util.Arrays.copyOf(leaves, leaves.length * 2);
               }
               out[n] = sq.x;
               out[n + 1] = sq.y;
               out[n + 2] = z;
               out[n + 3] = treeLevels(t);
               objs[n / 4] = t;
               leaves[n / 4] = TreeLeaves.of(t);
               n += 4;
            }
         }
      }
      out = java.util.Arrays.copyOf(out, n);
      objs = java.util.Arrays.copyOf(objs, n / 4);
      leaves = java.util.Arrays.copyOf(leaves, n / 4);
      Object[] entry = new Object[] {frames, out, objs, leaves, Boolean.FALSE};
      if (e != null && ((Boolean)e[4] || !sameTrees(e, entry))) {
         entry[4] = Boolean.TRUE;
      }
      synchronized (CHUNK_TREES) {
         if (CHUNK_TREES.size() > 4096) {
            CHUNK_TREES.clear();
         }
         CHUNK_TREES.put(key, entry);
      }
      return entry;
   }

   /** A tree sprite's height above its foot in levels (IsoTree.renderInner's JUMBO sizes: 15, 11, 7 floor heights of 32 px, else 3). */
   static float treeLevels(IsoTree t) {
      zombie.core.textures.Texture tex = t.getSprite() != null ? t.getSprite().getTextureForCurrentFrame(t.getDir(), t) : null;
      String tn = tex != null && tex.getName() != null ? tex.getName() : t.getSprite() != null ? t.getSprite().name : null;
      float floors = tn == null ? 3F : tn.contains("JUMBOXXL") ? 15F : tn.contains("JUMBOXL") ? 11F : tn.contains("JUMBO") ? 7F : 3F;
      return floors / 3F;
   }

   /**
    * Plane 2 of the exterior mask (ints 16..23): the columns (x, y) with a roof tile on the texture's levels or the one
    * above. Roof sprites' depth is a staircase whose steps snap to the floor / wall planes: the sun term shaded every
    * tile's riser and cast each step onto the next (an egg-crate pattern, cs-bt-on*); pixels over a roof column take none.
    */
   private static void roofColumns(int[] ext, IsoChunk c, int minLevel) {
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      for (int y = 0; y < VEG_SIDE; y++) {
         for (int x = 0; x < VEG_SIDE; x++) {
            for (int z = minLevel; z <= minLevel + 2; z++) {
               IsoGridSquare sq = cell.getGridSquare(x0 + x, y0 + y, z);
               if (sq != null && roof(sq)) {
                  int bit = y * VEG_SIDE + x;
                  ext[16 + (bit >> 5)] |= 1 << (bit & 31);
                  roofColumnsFound++;
                  break;
               }
            }
         }
      }
   }

   private static long roofColumnsFound;

   /**
    * aoRoofSkip: the squares with a roof tile on the texture's lower level (ints 0..7) and its upper level (8..15), 16 x 16 bits
    * from VEG_MARGIN squares before the chunk's corner (the exterior mask's layout). Per level, so the ground under an eave
    * keeps its AO.
    */
   private static void roofLevels(int[] r, IsoChunk c, int minLevel) {
      java.util.Arrays.fill(r, 0);
      zombie.iso.IsoCell cell = IsoWorld.instance.currentCell;
      if (cell == null) {
         return;
      }
      int x0 = c.wx * 8 - VEG_MARGIN;
      int y0 = c.wy * 8 - VEG_MARGIN;
      for (int l = 0; l < 2; l++) {
         for (int y = 0; y < VEG_SIDE; y++) {
            for (int x = 0; x < VEG_SIDE; x++) {
               IsoGridSquare sq = cell.getGridSquare(x0 + x, y0 + y, minLevel + l);
               if (sq != null && roof(sq)) {
                  int bit = y * VEG_SIDE + x;
                  r[l * 8 + (bit >> 5)] |= 1 << (bit & 31);
               }
            }
         }
      }
   }

   /** Does a roof tile stand on this square? */
   private static boolean roof(IsoGridSquare sq) {
      java.util.List<IsoObject> objects = sq.getObjects();
      for (int k = 0; k < objects.size(); k++) {
         IsoObject o = objects.get(k);
         if (o != null && roofSprite(o.getSprite())) {
            return true;
         }
      }
      return false;
   }

   /**
    * A roof tile: a sprite with a RoofGroup, from the roofs_ sheets, or typed WestRoofB / M / T by its tile definition and
    * not a movable. The military tents (Louisville checkpoint), trailers, the bunker and the small church carry their roofs
    * in their own sheets without a RoofGroup (Discord 2026-10-06); the wall-hung movables of walls_decoration_01 are typed
    * WestRoofT too.
    */
   static boolean roofSprite(IsoSprite sp) {
      if (sp == null) {
         return false;
      }
      zombie.core.properties.PropertyContainer p = sp.getProperties();
      if (p != null && p.get("RoofGroup") != null || sp.getName() != null && sp.getName().startsWith("roofs_")) {
         return true;
      }
      zombie.iso.SpriteDetails.IsoObjectType t = sp.getTileType();
      return (t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofB || t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofM
         || t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofT) && (p == null || !p.has("IsMoveAble"));
   }

   /** A roof tile of its own sheet: typed WestRoofB / M / T without a RoofGroup or a roofs_ name (the military tents). */
   static boolean ownSheetRoof(IsoSprite sp) {
      return roofSprite(sp) && (sp.getProperties() == null || sp.getProperties().get("RoofGroup") == null)
         && (sp.getName() == null || !sp.getName().startsWith("roofs_"));
   }

   private static boolean isVegetation(IsoSprite sprite) {
      return sprite != null && !sprite.solidfloor
         && (sprite.isBush || sprite.canBeRemoved || sprite.getProperties().has(IsoFlagType.vegitation));
   }

   private static boolean markVegetation(int[] veg, int plane, int lx, int ly) {
      if (lx < 0 || ly < 0 || lx >= VEG_SIDE || ly >= VEG_SIDE) {
         return false;
      }
      int bit = ly * VEG_SIDE + lx;
      veg[plane * 8 + (bit >> 5)] |= 1 << (bit & 31);
      return true;
   }

   private static int slot(int dx, int dy) {
      return 1 << ((dy + 1) * 3 + dx + 1);
   }

   /** The texture's left edge in world pixels (FBORenderChunk.renderInWorldMainThread without the camera). */
   private static float originX(IsoChunk c, int minLevel, int textureW, int s) {
      return IsoUtils.XToScreen(c.wx * 8, c.wy * 8, minLevel, 0) - textureW / (float)s / 2.0F;
   }

   /** The texture's top edge in world pixels. */
   private static float originY(IsoChunk c, int minLevel, int topLevel) {
      return IsoUtils.YToScreen(c.wx * 8, c.wy * 8, minLevel, 0) - FBORenderChunk.PIXELS_PER_LEVEL * (topLevel - minLevel + 1)
         - FBORenderLevels.extraHeightForJumboTrees(minLevel, topLevel);
   }

   // ------------------------------------------------------------------------------------------------ jobs

   private static final ArrayDeque<Job> POOL = new ArrayDeque<>();

   private static Job obtain() {
      Job j;
      synchronized (POOL) {
         j = POOL.poll();
      }
      if (j == null) {
         j = new Job();
      }
      j.generation = generation;
      j.stage = false;
      j.applyN = 0;
      return j;
   }

   /** A multiply inside a bake, or a compute with its context sources (index 0 = the texture itself). */
   static final class Job extends TextureDraw.GenericDrawer {
      static final int MULTIPLY = 0;
      static final int COMPUTE = 1;
      static final int COMPUTE_IN_BAKE = 2; // inside the bake: the colour was just drawn, so compute and multiply, no ratio
      static final int MARK_BARE = 3; // the texture was found bare (no compute): the composite's cloud shadows take it as open ground or not
      static final int APPLY_STAGED = 4; // sunStepSync: the staged sun-step terms of the listed textures onto their colour, all in this job
      int kind;
      boolean stage; // sunStepSync, a sun-step compute: its term is kept aside (staged), not applied
      int applyN; // APPLY_STAGED: the textures (index, key) the game thread found still owned
      int[] applyIdx = new int[64];
      long[] applyKey = new long[64];
      boolean bareOutdoors; // MARK_BARE: every square of its levels is outdoors
      int generation; // ChunkAo.generation when it was queued: a job of older settings is skipped
      boolean fresh;
      int index;
      long key;
      int w;
      int h;
      int fbo; // compute: the texture's framebuffer
      int colorTex;
      boolean mipmaps;
      int mipLevels; // deferred compute: levels 1..mipLevels get the ratio too
      float ppu;
      int n;
      final int[] srcTex = new int[9];
      final float[] srcX = new float[9]; // the source's texel offset from this texture (rows top-down)
      final float[] srcY = new float[9];
      final int[] srcW = new int[9];
      final int[] srcH = new int[9];
      final float[] srcDepth = new float[9]; // added to the source's depth to put it in this texture's depth
      final int[] veg = new int[32]; // vegetation squares, 4 planes of 16 x 16 bits (vegetationMask)
      boolean vegetation; // the mask has a square set (the tree / plant strengths, plants' leaves not shading each other)
      boolean trees; // sunShadowTrees / aoTreeCanopyPct: crown proxies in reach (collectTrees)
      int nTrees;
      final float[] treeA = new float[MAX_TREES * 4], treeB = new float[MAX_TREES * 4];
      final float[] treeL = new float[MAX_TREES]; // the leaves each crown carries, 0..1 of a full summer crown's optical depth (TreeLeaves)
      final float[] treeDist = new float[MAX_TREES]; // collectTrees' scratch
      IsoChunk maskChunk; // aoContextParallel: the chunk whose masks a task fills
      int maskMinLevel, maskTopLevel;
      final float[] treeC = new float[MAX_TREES * 4], treeD = new float[MAX_TREES * 4]; // sunShadowTreeCards: foot x, y, height, layer (-1 none); u per square, v of the foot, v per square of height
      boolean cards; // a tree in treeC has a silhouette layer
      final float[] treeMap = new float[3]; // collectTrees' scratch for TreeSilhouette.layerFor
      final float[] sunWorld = new float[4]; // the direction to the sun in world squares (x east, y south, z up)
      int treeDump; // dev (devAoDumpTree): > 0 = this compute's texture holds a tree and is the Nth such: dump it
      String dumpWhere = ""; // dev: the chunk wx, wy and the texture's levels
      boolean sun; // sun shadows: sunDir / sunPerp / ext are set
      final float[] sunDir = new float[4]; // SunShadow.dir: view-space direction to the sun, w = strength
      final float[] sunPerp = new float[4]; // SunShadow.perp: across it, w = tan of the penumbra angle
      final int[] ext = new int[24]; // exterior squares, 2 planes of 16 x 16 bits, then the roof columns (exteriorMask)
      final int[] roofLv = new int[16]; // aoRoofSkip: squares with a roof tile on the texture's lower / upper level, 2 planes of 16 x 16 bits (roofLevels)
      final int[] wall = new int[32]; // wall edges (wallMask): W walls on levels 0, 1, then N walls on levels 0, 1; 16 x 16 bits each
      final int[] blockH = new int[128]; // aoJoinDepth: the standing furniture's top (its Surface, px at 1x) per square of levels 0, 1; 8 bits each, 16 x 16 from 4 squares before the chunk
      boolean lift; // aoJoinDepth: some square has a top (the pre-pass runs)
      final int[] block = new int[32]; // aoJoinFaces: squares holding furniture (blockMask): standing on levels 0, 1, then hanging (wall cabinets) on levels 0, 1; 16 x 16 bits each
      boolean far; // sunShadowFar: farH holds the column heights around the chunk
      final byte[] farH = new byte[FAR_SIDE * FAR_SIDE]; // column tops above the texture's lowest level, quarter levels, FAR_MARGIN squares before the chunk
      final byte[] farT = new byte[FAR_SIDE * FAR_SIDE]; // sunShadowFarTrees: crown tops the same way (0: no crown)
      final byte[] farL = new byte[FAR_SIDE * FAR_SIDE]; // the leaves those crowns carry, 255 = full (also where none stands: the read is bilinear)
      final byte[] farP = new byte[FAR_SIDE * FAR_SIDE]; // bush tops the same way
      final byte[] farScratch = new byte[FAR_SIDE * FAR_SIDE];
      final byte[] farRGBA = new byte[FAR_SIDE * FAR_SIDE * 4]; // the four planes interleaved for the upload (packFar, game thread)
      boolean farTrees; // farT has a crown
      float farMaxH; // the tallest column, squares
      float sunTanElev; // tan of the sun's elevation (the march length)
      float isoHalfW; // texels from the texture's left edge to the chunk corner's screen x
      float isoInvSA; // units of (x - y) per texel
      float isoS; // texels per world pixel
      float isoTop; // world pixels from the texture's top edge to the chunk corner at the lowest level

      void addSource(int tex, float x, float y, int sw, int sh, float depth) {
         this.srcTex[this.n] = tex;
         this.srcX[this.n] = x;
         this.srcY[this.n] = y;
         this.srcW[this.n] = sw;
         this.srcH[this.n] = sh;
         this.srcDepth[this.n] = depth;
         this.n++;
      }

      @Override
      public void render() {
         long bakeLogT0 = BakeLog.ON ? System.nanoTime() : 0L; // bake timing: the render thread's time in AO jobs (pzopt-bakes.out "ra" rows)
         try {
            this.renderJob();
         } finally {
            if (BakeLog.ON) {
               BakeLog.rtAo(bakeLogT0, this.kind);
            }
         }
      }

      private void renderJob() {
         try {
            if (this.generation != ChunkAo.generation) {
               return; // queued before the AO settings changed: its texture bakes again under the new ones
            }
            if (appliedGeneration != ChunkAo.generation) {
               appliedGeneration = ChunkAo.generation;
               GL.clear(); // the kept AO of the old settings
            }
            if (this.kind == MULTIPLY) {
               GL.multiply(this);
            } else if (this.kind == MARK_BARE) {
               GL.markBare(this);
            } else if (this.kind == APPLY_STAGED) {
               GL.applyStaged(this);
            } else { // COMPUTE, COMPUTE_IN_BAKE
               GL.compute(this);
            }
         } catch (Throwable t) {
            fail("render: " + t);
         }
      }

      @Override
      public void postRender() {
         synchronized (POOL) {
            if (POOL.size() < 256) {
               POOL.push(this);
            }
         }
      }
   }

   private static void fail(String why) {
      if (!failed) {
         failed = true;
         Log.warn("chunk ao: " + why + "; off for the rest of the session");
      }
   }

   // ------------------------------------------------------------------------------------------------ render thread

   private static final Gl GL = new Gl();
   /** bakeNoSync: the multiplies' occlusion queries still to read, read after the swap (render thread). */
   private static final java.util.ArrayList<Entry> PENDING_QUERIES = new java.util.ArrayList<>();

   /**
    * bakeNoSync, render thread right after the swap (GlNames.refill): the "anything drawn" answers of the multiplies queued
    * since; read there instead of at the texture's next bake, where the read waited for the driver thread to work off the
    * bakes queued before it. A query not ready yet is asked again after the next swap.
    */
   static void pollQueries() {
      if (!Config.BAKE_NO_SYNC || PENDING_QUERIES.isEmpty()) {
         return;
      }
      for (int i = PENDING_QUERIES.size() - 1; i >= 0; i--) {
         Entry e = PENDING_QUERIES.get(i);
         if (!e.queryPending || e.query == 0) {
            PENDING_QUERIES.remove(i);
            continue;
         }
         if (GL15.glGetQueryObjecti(e.query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            e.empty = GL15.glGetQueryObjecti(e.query, GL15.GL_QUERY_RESULT) == 0;
            e.queryPending = false;
            PENDING_QUERIES.remove(i);
         }
      }
      if (PENDING_QUERIES.size() > 4096) {
         PENDING_QUERIES.clear(); // a bound: an entry left pending is multiplied as before
      }
   }

   /** bakeNoSync, game thread: AO jobs after the bakes leave the viewport alone; the stock state comes back as after a bake. */
   private static boolean queuedAfterBakes;

   private static void restoreWorldFrame(int playerIndex) {
      if (queuedAfterBakes && Config.BAKE_NO_SYNC && zombie.characters.IsoPlayer.numPlayers == 1) {
         queuedAfterBakes = false;
         // what FBORenderChunkManager.endCaching issues after every bake: the world pass's viewport and matrices
         SpriteRenderer.instance.glDoStartFrame(zombie.core.Core.getInstance().getScreenWidth(), zombie.core.Core.getInstance().getScreenHeight(),
            zombie.core.Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      }
      queuedAfterBakes = false;
   }

   /** The AO kept for one FBORenderChunk (by index): R8 at the AO scale, and the texture it was computed for. */
   private static final class Entry {
      int tex;
      int fbo;
      int aw;
      int ah;
      long key;
      boolean valid;
      boolean checked; // the first multiply since the compute ran under an occlusion query
      int query;
      boolean queryPending;
      boolean empty; // that multiply changed no pixel: the texture has no occlusion, its bakes skip the multiply
      int colorTex; // the chunk texture's depth it was computed for (the composite's draw carries it: looked up by that)
      long handle; // cloudShadows with bindless textures: the kept term's resident handle (0: none yet)
      boolean q; // G holds the direct-sun share (the compute had the sun term)
      // sunStepSync: a sun-step term computed but not applied yet (stageTex, aw x ah RG8 from the pool) and what its apply needs
      int stageTex;
      int stageFbo;
      boolean staged;
      long stageKey;
      int sFbo, sW, sH, sColorTex, sDepthTex, sMipLevels;
      boolean sMipmaps, sSun;
      // sunStepFadeMs: the kept term before the last applied step (aw x ah RG8, its bindless handle resident while it fades)
      int fadeTex;
      int fadeFbo;
      long fadeHandle;
      long fadeT0; // when its fade began (render thread nanoTime)
   }

   private static final class Gl {
      private long noSyncChecks, noSyncMismatches;
      private final int[] checkViewport = new int[4];

      /**
       * The framebuffer bound when a job starts, with this.viewport set to the viewport to put back (bakeNoSync: from records
       * instead of two glGets; viewport[2] = -1 = leave it, flush() queues a stock glDoStartFrame behind its jobs). A job
       * inside a bake finds the texture's framebuffer (TextureFBO.startDrawing records it) and the bake's viewport, set by its
       * glDoStartFrameFlipY(w, h): the whole texture for one player.
       */
      private int saveState(Job job, boolean inBake) {
         if (!Config.BAKE_NO_SYNC || zombie.characters.IsoPlayer.numPlayers > 1) {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, this.viewport);
            return GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
         }
         int fbo = zombie.core.textures.TextureFBO.lastID;
         if (inBake) {
            this.viewport[0] = 0;
            this.viewport[1] = 0;
            this.viewport[2] = job.w;
            this.viewport[3] = job.h;
         } else {
            this.viewport[2] = -1;
         }
         if (Config.DEV_BAKE_NO_SYNC_CHECK > 0 && ++this.noSyncChecks % Config.DEV_BAKE_NO_SYNC_CHECK == 0) {
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, this.checkViewport);
            int real = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            boolean vpOk = !inBake || java.util.Arrays.equals(this.checkViewport, this.viewport);
            if (real != fbo || !vpOk) {
               if (this.noSyncMismatches++ < 20) {
                  Log.warn("bake no-sync check: job kind " + job.kind + " inBake=" + inBake + " recorded fbo " + fbo + " viewport "
                     + java.util.Arrays.toString(this.viewport) + ", driver fbo " + real + " viewport " + java.util.Arrays.toString(this.checkViewport));
               }
               if (inBake) {
                  System.arraycopy(this.checkViewport, 0, this.viewport, 0, 4);
               }
               return real;
            }
         }
         return fbo;
      }

      private final HashMap<Integer, Entry> entries = new HashMap<>();
      /** Render thread: kept terms by the colour texture they were computed for (CloudShadow reads them per composite draw). */
      private final HashMap<Integer, Entry> byColour = new HashMap<>();
      /** Render thread: textures found bare (no compute): 1 = every square outdoors (fully sunlit), 0 = some indoors. */
      private final HashMap<Integer, Integer> bareByColour = new HashMap<>();
      private int aoProgram;
      private int aoOnlyProgram; // AO_PASS: no sun code (its registers)
      private final int[] uAoOnly = new int[31];
      private int joinProgram; // aoJoinDepth: the pre-pass (JOIN_PASS)
      private final int[] uJoin = new int[31];
      private final float[] joinBox = new float[4];
      private int joinTex;
      private int joinFbo;
      private int joinW;
      private int joinH;
      private int blurProgram;
      private int mulProgram;
      private static final float EDGE_TOLERANCE_SQUARES = 0.12F; // aoEdgeAware: a depth step of this many squares halves a tap's weight (roughly)
      private int ratioProgram;
      private int copyProgram;
      private int mipFbo;
      private int quadVbo;
      // shared scratch, grown to the largest texture: the context depth (R32F), the raw AO (RG32F: AO, depth), the new AO (R8)
      private final FloatBuffer rects = BufferUtils.createFloatBuffer(36);
      private final FloatBuffer offs = BufferUtils.createFloatBuffer(9);
      private int rawTex;
      private int rawFbo;
      private int newTex;
      private int newFbo;
      private int rawW;
      private int rawH;
      private final int[] viewport = new int[4];
      private final int[] uAo = new int[31];
      private final int[] uBlur = new int[4];
      private final int[] uMul = new int[5];
      private final int[] uRatio = new int[7];
      private final int[] uCopy = new int[2];
      private boolean logged;
      private boolean cardsBound; // this compute's kernel reads the tree silhouettes

      private static float scale() {
         return Math.max(25, Math.min(100, Config.AO_SCALE_PCT)) / 100.0F; // AO texels per texture texel
      }

      private Entry entry(int index, int aw, int ah) {
         Entry e = this.entries.get(index);
         if (e == null) {
            if (this.entries.size() > 8192) {
               this.clear();
            }
            e = new Entry();
            this.entries.put(index, e);
         }
         if (e.aw != aw || e.ah != ah) {
            this.dropStage(e);
            this.releaseFade(e);
            if (e.tex != 0) {
               release(e);
               GL30.glDeleteFramebuffers(e.fbo);
               GL11.glDeleteTextures(e.tex);
            }
            e.tex = keptTexture(aw, ah); // R: AO x sun, G: the direct-sun share (cloud shadows); levels 1-2 for the composite's read
            e.fbo = fbo(e.tex);
            e.aw = aw;
            e.ah = ah;
            e.valid = false;
         }
         return e;
      }

      private void begin() {
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDisable(GL11.GL_DEPTH_TEST);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDepthMask(false);
         GL11.glColorMask(true, true, true, true);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.quadVbo);
         GL20.glEnableVertexAttribArray(0);
         for (int i = 1; i < 5; i++) {
            GL20.glDisableVertexAttribArray(i);
         }
         GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }

      /** Inside a bake (the texture's framebuffer bound): its colour times the AO it has, if it has one for this texture. */
      void multiply(Job job) {
         if (failed || (this.aoProgram == 0 && !this.init())) {
            return;
         }
         float sc = scale();
         int aw = Math.max(1, (int)Math.ceil(job.w * sc));
         int ah = Math.max(1, (int)Math.ceil(job.h * sc));
         Entry e = this.entries.get(job.index);
         if (e == null || !e.valid || e.key != job.key || e.aw != aw || e.ah != ah) {
            return; // a compute is queued
         }
         boolean dev = aoView() > 0;
         if (e.queryPending && !Config.BAKE_NO_SYNC && GL15.glGetQueryObjecti(e.query, GL15.GL_QUERY_RESULT_AVAILABLE) != 0) { // bakeNoSync: read after the swap (pollQueries)
            e.empty = GL15.glGetQueryObjecti(e.query, GL15.GL_QUERY_RESULT) == 0;
            e.queryPending = false;
         }
         if (e.empty && !dev) {
            skippedEmpty++;
            return;
         }
         this.saveState(job, true); // the bake's viewport (bakeNoSync: no driver round trip)
         this.stamp(0);
         this.begin();
         this.drawMultiply(job, e, sc, aw, ah);
         this.stamp(1);
         this.collect(false);
         restore(this.viewport);
      }

      /**
       * aoEdgeAware: the texture's own depth on unit 2 for the multiply's depth-aware read of the half-resolution AO (the
       * bilinear read put the occlusion of the wall behind a thin object onto its edge); off, or no depth: plain bilinear.
       */
      private void edgeUniforms(int depthLoc, int eLoc, int pnLoc, Job job, float sc) {
         boolean on = (Config.AO_EDGE_AWARE || Config.AO_EDGE_SHADE) && job.n > 0 && job.srcTex[0] > 0;
         if (on) {
            GL13.glActiveTexture(GL13.GL_TEXTURE2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, job.srcTex[0]);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
         }
         GL20.glUniform1i(depthLoc, 2);
         GL20.glUniform4f(eLoc, on && Config.AO_EDGE_AWARE ? 1.0F : 0.0F, sc, AmbientOcclusion.UNITS_PER_DEPTH / EDGE_TOLERANCE_SQUARES, on && Config.AO_EDGE_SHADE && (devBits & DEV_NO_EDGE_SHADE) == 0 ? ((devBits & DEV_SOFT_EDGE_SHADE) != 0 ? 2.0F : 1.0F) : 0.0F);
         // aoEdgeShadeLeaves: no edge shade on a texel of a wall / floor / furniture face (the fridge's rim took the shade of
         // the wall behind it, a window frame a dotted line): texels per square and the row sign for its normal
         GL20.glUniform4f(pnLoc, job.ppu, Config.AO_CHUNK_FLIP ? -1.0F : 1.0F, edgeShadeLeaves() ? 1.0F : 0.0F, 0.0F);
      }

      /** The texture's colour (its framebuffer bound) times its AO; the first time after a compute under an occlusion query. */
      private void drawMultiply(Job job, Entry e, float sc, int aw, int ah) {
         boolean dev = aoView() > 0;
         GL11.glViewport(0, 0, job.w, job.h);
         GL20.glUseProgram(this.mulProgram);
         GL20.glUniform1i(this.uMul[0], 0);
         GL20.glUniform4f(this.uMul[1], sc / aw, sc / ah, 1.0F, aoView());
         this.edgeUniforms(this.uMul[2], this.uMul[3], this.uMul[4], job, sc);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.tex);
         GL11.glEnable(GL11.GL_BLEND);
         if (aoView() > 0) {
            GL11.glBlendFunc(GL11.GL_DST_ALPHA, GL11.GL_ZERO); // the AO term alone, premultiplied by the texture's alpha
         } else {
            GL11.glBlendFunc(GL11.GL_ZERO, GL11.GL_SRC_COLOR);
         }
         GL11.glColorMask(true, true, true, false);
         boolean check = !e.checked && !dev && !Config.BAKE_NO_SYNC; // bakeNoSync: no "anything drawn" query (beginning one inside a bake waited for the driver thread); an empty term is multiplied like any other
         if (check) {
            if (e.query == 0) {
               e.query = GlNames.query(); // bakeNoSync: pooled
            }
            GL15.glBeginQuery(GL33.GL_ANY_SAMPLES_PASSED, e.query);
         }
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         if (check) {
            GL15.glEndQuery(GL33.GL_ANY_SAMPLES_PASSED);
            e.checked = true;
            e.queryPending = true;
            if (Config.BAKE_NO_SYNC) {
               PENDING_QUERIES.add(e); // read after the swap (pollQueries)
            }
         }
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glColorMask(true, true, true, true);
         multiplied++;
      }

      /** The kernel's uniforms for one variant (the sources stay bound on units 0..8; rects / offs filled and flipped). */
      private void kernelUniforms(int[] u, Job job, float geoX) {
         GL20.glUniform4fv(u[0], this.rects);
         GL20.glUniform1fv(u[1], this.offs);
         GL20.glUniform1i(u[4], job.n);
         float radius = Math.max(0.05F, Config.AO_RADIUS_PCT / 100.0F);
         GL20.glUniform4f(u[2], geoX, job.ppu, Config.AO_CHUNK_FLIP ? -1.0F : 1.0F, 0.0F);
         GL20.glUniform4f(u[3], radius * job.ppu, Math.max(0.01F, Config.AO_THICKNESS_PCT / 100.0F), AmbientOcclusion.UNITS_PER_DEPTH, radius);
         if (job.vegetation) {
            GL30.glUniform1uiv(u[6], job.veg);
         }
         GL20.glUniform4f(u[7], job.isoHalfW, job.isoInvSA, job.isoS, job.isoTop); // (the vegetation and the exterior lookups)
         GL20.glUniform4f(u[9], Config.AO ? 1.0F : 0.0F, Config.DEV_SUN_VIEW, Config.SUN_SHADOW_TREES && Config.SUN_SHADOW_TREE_CARDS ? 1.0F : 0.0F, Config.AO_ROOF_SKIP ? (Config.DEV_AO_ROOF_VIEW ? 2.0F : 1.0F) : 0.0F);
         if (Config.AO && Config.AO_ROOF_SKIP && u[23] >= 0) {
            GL30.glUniform1uiv(u[23], job.roofLv); // aoRoofSkip: the roof squares of the texture's two levels
         }
         if (job.sun) {
            GL20.glUniform4f(u[10], job.sunDir[0], job.sunDir[1], job.sunDir[2], job.sunDir[3]);
            GL20.glUniform4f(u[11], job.sunPerp[0], job.sunPerp[1], job.sunPerp[2], job.sunPerp[3]);
            // the march reaches as far as a caster of the texture's two levels (4.9 squares tall) throws a shadow at this sun
            // height, at most sunShadowLengthPct; the steps shrink with it (a high sun: short shadows, fewer samples as dense)
            float maxLen = Math.max(0.5F, Config.SUN_SHADOW_LENGTH_PCT / 100.0F);
            float len = Math.max(1.0F, Math.min(maxLen, 2.0F * 2.4494897F / Math.max(0.05F, job.sunTanElev)));
            int steps = Math.max(8, Math.min(32, Math.round(Math.max(1, Config.SUN_SHADOW_STEPS) * Math.min(len, maxLen) / maxLen)));
            GL20.glUniform4f(u[12], len * job.ppu, Math.max(0.05F, Config.SUN_SHADOW_THICKNESS_PCT / 100.0F), steps, 1.0F);
            GL30.glUniform1uiv(u[13], job.ext);
            if (u[18] >= 0) {
               GL30.glUniform1uiv(u[18], job.wall);
            }
            // the far field: from where the near march stops to where the tallest column's shadow ends (low sun only)
            float farEnd = Math.min(Math.max(0, Math.min(FAR_MARGIN, Config.SUN_SHADOW_FAR_SQUARES)), (job.farMaxH + 0.5F) / Math.max(0.02F, job.sunTanElev));
            // (also inside the near range when a column stands above the texture's two levels: the near march only sees them)
            boolean tall = job.farMaxH > 2.0F * 2.4494897F + 0.25F;
            boolean far = job.far && (farEnd > len + 0.5F || tall) && u[19] >= 0;
            if (u[19] >= 0) {
               // w < 0: the near march stops short of the shadows it would see (a low sun): its last stretch fades and the far
               // field takes over the walls, columns and bushes there (the near march ended them on a dotted line)
               boolean capped = far && len < 2.0F * 2.4494897F / Math.max(0.05F, job.sunTanElev) - 0.5F;
               float reachF = Math.max(1, Math.min(FAR_MARGIN, Config.SUN_SHADOW_FAR_SQUARES));
               GL20.glUniform4f(u[19], far ? 1.0F : 0.0F, len, farEnd, capped ? -reachF : reachF);
            }
            if (far) {
               this.uploadFar(job);
               farComputes++;
            }
            if (u[24] >= 0) {
               // sunShadowFarTrees: the cards cast up to sunShadowTreeCardFar along the ground, the far field's crowns past it
               boolean ft = far && job.farTrees;
               float cf = Math.max(4, Config.SUN_SHADOW_TREE_CARD_FAR);
               GL20.glUniform4f(u[24], ft ? 1.0F : 0.0F, cf - 4.0F, cf, Math.max(0, Config.SUN_SHADOW_TREE_FAR_DENSITY_PCT) / 100.0F);
            }
            GL20.glUniform4f(u[17], job.sunWorld[0], job.sunWorld[1], job.sunWorld[2], 0.0F);
            // sunShadowTrees: foliage optical depth per square of crown on the sun's path, the crown's half depth around its card
         } else {
            GL20.glUniform4f(u[10], 0.0F, 0.0F, 0.0F, 0.0F);
            if (u[24] >= 0) {
               GL20.glUniform4f(u[24], 0.0F, 0.0F, 0.0F, 0.0F);
            }
         }
         // the trees (sunShadowTrees / aoTreeCanopyPct): crown proxies; sunTree x the crowns' optical depth for the sun per square
         // of crown crossed (0: no sun on trees), y for the sky above, z the proxies in use; sunWorld the sun in world squares
         boolean sunTrees = job.trees && job.sun && Config.SUN_SHADOW_TREES;
         GL20.glUniform4f(u[14], sunTrees ? Math.max(0, Config.SUN_SHADOW_CANOPY_PCT) / 100.0F : 0.0F,
            job.trees && Config.AO ? Math.max(0, Config.AO_TREE_CANOPY_PCT) / 100.0F : 0.0F, job.nTrees,
            sunTrees && this.cardsBound ? Math.max(0, Math.min(100, Config.SUN_SHADOW_TREE_OPACITY_PCT)) / 100.0F : 0.0F);
         if (job.trees) {
            GL20.glUniform4fv(u[15], job.treeA);
            GL20.glUniform4fv(u[16], job.treeB);
            GL20.glUniform4fv(u[30], job.treeL);
            if (u[20] >= 0) {
               GL20.glUniform4fv(u[20], job.treeC);
               GL20.glUniform4fv(u[21], job.treeD);
            }
            GL20.glUniform4f(u[17], job.sunWorld[0], job.sunWorld[1], job.sunWorld[2], 0.0F);
         }
         GL20.glUniform4f(u[8], 16.0F * Core.tileScale, 96.0F * Core.tileScale, SQUARE_DEPTH_HALF, job.vegetation ? 1.0F : 0.0F);
         // the strengths go into the kept AO (so the multiply / ratio passes run at 1); read per compute: the Enhancements tab changes them live
         GL20.glUniform4f(u[5], strength(Config.AO_STRENGTH_FLOOR_PCT), strength(Config.AO_STRENGTH_WALL_PCT), strength(Config.AO_STRENGTH_OBJECT_PCT),
            strength(Config.AO_STRENGTH_VEGETATION_PCT));
         GL20.glUniform4f(u[22], strength(Config.AO_STRENGTH_PLANT_PCT), Config.AO_PLANT_LEAF_OCCLUSION ? 0.0F : 1.0F, 0.0F, 0.0F);
         if (u[25] >= 0) {
            GL20.glUniform1i(u[25], kernelBits()); // the kernel switches (and devAoAlternate's views)
         }
         if (u[26] >= 0 && (kernelBits() & K_JOIN) != 0) {
            GL30.glUniform1uiv(u[26], job.block); // aoJoinFaces
         }
      }

      private static float strength(int pct) {
         return Math.max(0.0F, pct / 100.0F);
      }

      /** Outside the bakes: the texture's AO from its context, applied onto its colour as new / old, then kept. */
      void compute(Job job) {
         boolean inBake = job.kind == Job.COMPUTE_IN_BAKE;
         if (failed || job.srcTex[0] <= 0 || job.fbo <= 0 && !inBake) {
            return;
         }
         if (this.aoProgram == 0 && !this.init()) {
            fail("shaders did not compile");
            return;
         }
         int previousFbo = this.saveState(job, inBake); // the framebuffer and viewport bound (bakeNoSync: no driver round trip)
         if (inBake) {
            job.fbo = previousFbo; // the texture's own framebuffer, bound by the bake
         }
         float sc = scale();
         int aw = Math.max(1, (int)Math.ceil(job.w * sc));
         int ah = Math.max(1, (int)Math.ceil(job.h * sc));
         float ppuAo = job.ppu * sc; // AO texels per square
         Entry e = this.entry(job.index, aw, ah);
         boolean hadOld = e.valid && e.key == job.key && !job.fresh;
         boolean stage = job.stage && hadOld && !inBake; // (a first term has nothing on screen to keep in step with)
         if (!stage) {
            KeepPicture.touch(job.index); // keepPicture: its colour changes outside a bake
            this.dropStage(e);
            this.releaseFade(e); // its kept term changes now: the fade's old / new would not hold
         }
         this.stamp(0);
         this.begin();
         if (!this.ensureScratch(aw, ah)) {
            fail("scratch buffers incomplete");
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
            restore(this.viewport);
            return;
         }
         // 1. (no context pass) 2. AO at the reduced size: the kernel reads the texture's own depth and its neighbours'
         // directly, each at its offset (a rect test per source per tap, one fetch where it covers the tap)
         this.stamp(4);
         // sunShadowTreeCards: looks asked for since the last compute drawn into their layers (their own framebuffer and
         // texture unit 0: before this compute binds its sources), the silhouettes bound on TREE_UNIT
         this.cardsBound = job.sun && job.cards && TreeSilhouette.bind(TREE_UNIT);
         if (this.cardsBound) {
            treeCardComputes++;
         }
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.rawFbo);
         GL11.glViewport(0, 0, aw, ah);
         int[] uK = job.sun ? this.uAo : this.uAoOnly; // no sun now (off, night): the variant without the sun code
         GL20.glUseProgram(job.sun ? this.aoProgram : this.aoOnlyProgram);
         this.rects.clear();
         this.offs.clear();
         for (int i = 0; i < 9; i++) {
            boolean has = i < job.n;
            this.rects.put(has ? job.srcX[i] : 0.0F).put(has ? job.srcY[i] : 0.0F).put(has ? job.srcW[i] : 0.0F).put(has ? job.srcH[i] : 0.0F);
            this.offs.put(has ? job.srcDepth[i] : 0.0F);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, has ? job.srcTex[i] : 0);
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         this.rects.flip();
         this.offs.flip();
         // aoJoinDepth: the context with the furniture runs' insides lifted onto their fronts, once per compute, read by the
         // kernel for its depth, normals and taps (only where some square of the masks holds closed furniture)
         int margin = (int)Math.ceil(Math.max(0.05F, Config.AO_RADIUS_PCT / 100.0F) * job.ppu) + 8;
         int jw = (int)job.srcW[0] + 2 * margin, jh = (int)job.srcH[0] + 2 * margin;
         boolean lift = job.lift && job.n > 0 && this.joinProgram != 0 && liftBox(job, margin, jw, jh, this.joinBox) && this.ensureJoin(jw, jh);
         float[] jb = this.joinBox;
         if (lift) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.joinFbo);
            GL11.glViewport((int)jb[0], (int)jb[1], (int)(jb[2] - jb[0]), (int)(jb[3] - jb[1])); // only the runs' footprint changes
            GL20.glUseProgram(this.joinProgram);
            int[] u = this.uJoin;
            GL20.glUniform4fv(u[0], this.rects);
            GL20.glUniform1fv(u[1], this.offs);
            GL20.glUniform1i(u[4], job.n);
            GL20.glUniform4f(u[2], 1.0F / sc, job.ppu, Config.AO_CHUNK_FLIP ? -1.0F : 1.0F, 0.0F);
            GL20.glUniform4f(u[7], job.isoHalfW, job.isoInvSA, job.isoS, job.isoTop);
            GL20.glUniform4f(u[8], 16.0F * Core.tileScale, 96.0F * Core.tileScale, SQUARE_DEPTH_HALF, 0.0F);
            GL30.glUniform1uiv(u[27], job.blockH);
            GL20.glUniform4f(u[28], 1.0F, margin, jw, jh);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            joinPasses++;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.rawFbo);
            GL11.glViewport(0, 0, aw, ah);
            GL20.glUseProgram(job.sun ? this.aoProgram : this.aoOnlyProgram);
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + JOIN_UNIT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, lift ? this.joinTex : 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         this.kernelUniforms(uK, job, 1.0F / sc);
         if (uK[28] >= 0) {
            GL20.glUniform4f(uK[28], lift ? 1.0F : 0.0F, margin, jw, jh);
            GL20.glUniform4f(uK[29], jb[0], jb[1], jb[2], jb[3]);
         }
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         if (lift) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + JOIN_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
         }
         if (this.cardsBound) {
            TreeSilhouette.unbind(TREE_UNIT);
         }
         if (this.farPrev >= 0) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + FAR_UNIT);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.farPrev);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            this.farPrev = -1;
         }
         for (int i = 8; i >= 1; i--) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0);

         this.stamp(5);
         // 3. 4x4 depth-aware box into the new AO (in a bake straight into the texture's kept AO)
         boolean direct = inBake || !hadOld; // nothing to keep for a ratio: straight into the texture's AO
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, direct ? e.fbo : this.newFbo);
         GL20.glUseProgram(this.blurProgram);
         GL20.glUniform1i(this.uBlur[0], 0);
         GL20.glUniform4f(this.uBlur[1], AmbientOcclusion.UNITS_PER_DEPTH, 1.0F / ppuAo, aw - 1, ah - 1);
         GL20.glUniform1f(this.uBlur[2], (devBits & DEV_CLASS_VIEW) != 0 ? 2.0F : Config.DEV_SUN_VIEW > 0 ? 1.0F : 0.0F); // dev class view: unblurred
         GL20.glUniform1f(this.uBlur[3], job.sun ? job.sunDir[3] : 0.0F);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.rawTex);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         if (Config.DEV_AO_DUMP_FRAME > 0 && computed == Config.DEV_AO_DUMP_FRAME || job.treeDump > 0) {
            java.io.File dumpDir = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir());
            if (job.treeDump > 0) {
               dumpDir = new java.io.File(dumpDir, "pzopt-chunkao/" + job.treeDump); // devAoDumpTree: one directory per compute
               dumpDir.mkdirs();
            }
            this.dump(job, aw, ah, sc, dumpDir);
            this.dumpTerm(direct ? e.fbo : this.newFbo, aw, ah, dumpDir);
         }
         this.stamp(1);
         if (stage) {
            // 4''. sunStepSync: keep the new term aside; applyStaged puts it on the colour with the rest of the step
            if (!this.stageInto(e, aw, ah)) {
               this.dropStage(e);
            } else {
               e.staged = true;
               e.stageKey = job.key;
               e.sFbo = job.fbo;
               e.sW = job.w;
               e.sH = job.h;
               e.sColorTex = job.colorTex;
               e.sDepthTex = job.n > 0 ? job.srcTex[0] : 0;
               e.sMipmaps = job.mipmaps;
               e.sMipLevels = job.mipLevels;
               e.sSun = job.sun;
               stagedTerms++;
            }
            this.stamp(2);
            this.stamp(3);
            this.collect(true);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
            restore(this.viewport);
            return;
         }
         if (inBake) {
            // 4'. the bake just drew the colour: multiply the new AO in, the stock mipmap build follows at the bake's end
            e.key = job.key;
            e.valid = true;
            e.checked = false;
            e.queryPending = false;
            e.empty = false;
            this.keep(e, job);
            this.keptMips(e, job);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
            this.stamp(2);
            this.drawMultiply(job, e, sc, aw, ah);
            this.stamp(3);
            this.collect(true);
            restore(this.viewport);
            return;
         }

         // 4. onto the texture: colour * new / old (old = 1 for a texture that had none)
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, job.fbo);
         GL11.glViewport(0, 0, job.w, job.h);
         GL20.glUseProgram(this.ratioProgram);
         GL20.glUniform1i(this.uRatio[0], 0);
         GL20.glUniform1i(this.uRatio[1], 1);
         GL20.glUniform4f(this.uRatio[2], sc / aw, sc / ah, 1.0F, hadOld ? 1.0F : 0.0F);
         GL20.glUniform4f(this.uRatio[3], direct ? 1.0F : (float)aw / this.rawW, direct ? 1.0F : (float)ah / this.rawH, aoView(), 0.0F);
         this.edgeUniforms(this.uRatio[4], this.uRatio[5], this.uRatio[6], job, sc);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.tex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, direct ? e.tex : this.newTex);
         GL11.glEnable(GL11.GL_BLEND);
         if (aoView() > 0) {
            GL11.glBlendFunc(GL11.GL_DST_ALPHA, GL11.GL_ZERO);
         } else {
            GL11.glBlendFunc(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR); // 2 src dst: src = ratio / 2 darkens and lightens
         }
         GL11.glColorMask(true, true, true, false);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         this.stamp(2);
         if (job.mipmaps && job.mipLevels > 0 && job.colorTex > 0 && !Config.DEV_AO_NO_MIPS) {
            // the bake's mipmaps get the same ratio level by level (glGenerateMipmap costs ~65 us on a 1024 texture)
            if (this.mipFbo == 0) {
               this.mipFbo = GlNames.bakeFramebuffer(); // bakeNoSync: pooled
            }
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.mipFbo);
            GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            // levels 1..3 only: every level is a framebuffer re-attachment (~3 us each on NVIDIA), and at the widest zoom with
            // the upscaler at 50 % the composite samples between levels 2 and 3; smaller levels show no AO detail anyway
            int levels = Math.min(job.mipLevels + 1, 32 - Integer.numberOfLeadingZeros(Math.max(job.w, job.h)));
            for (int k = 1; k < levels; k++) {
               GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, job.colorTex, k);
               GL11.glViewport(0, 0, Math.max(1, job.w >> k), Math.max(1, job.h >> k));
               GL20.glUniform4f(this.uRatio[2], sc / aw * (1 << k), sc / ah * (1 << k), 1.0F, hadOld ? 1.0F : 0.0F);
               GL20.glUniform4f(this.uRatio[5], 0.0F, sc, 0.0F, 0.0F); // mip levels: plain bilinear (the depth is level 0's)
               GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            }
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
         }
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glColorMask(true, true, true, true);

         // 5. keep the new AO (a first compute wrote it in place already)
         if (!direct) {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, e.fbo);
            GL11.glViewport(0, 0, aw, ah);
            GL20.glUseProgram(this.copyProgram);
            GL20.glUniform1i(this.uCopy[0], 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.newTex);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         }
         e.key = job.key;
         e.valid = true;
         e.checked = false;
         e.queryPending = false;
         e.empty = false;
         this.keep(e, job);
         this.keptMips(e, job);
         this.stamp(3);
         this.collect(true);
         if (!this.logged) {
            this.logged = true;
            Log.info(String.format("chunk ao: first texture %dx%d, AO %dx%d, %.1f AO texels per square, %d depth sources",
               job.w, job.h, aw, ah, ppuAo, job.n));
         }
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
         restore(this.viewport);
      }

      // dev (devAoTiming): GPU time per job from timestamp queries, 64 jobs in flight
      private int[] queries;
      private int slot;
      private final boolean[] pending = new boolean[64];
      private final boolean[] slotCompute = new boolean[64];
      private final int[] slotBits = new int[64]; // devAoAlternate's bits when the job ran: a phase's jobs get their own line
      private int accBits = -1;
      private long computeNs;
      private long applyNs;
      private long mipNs;
      private long ctxNs;
      private long kernelNs;
      private long computeJobs;
      private long mulNs;
      private long mulJobs;
      private long allNs; // every job's GPU time since the last line
      private long lastFrames = -1;

      private void stamp(int k) {
         if (!Config.DEV_AO_TIMING) {
            return;
         }
         if (this.queries == null) {
            this.queries = new int[64 * 6];
            GL15.glGenQueries(this.queries);
         }
         GL33.glQueryCounter(this.queries[this.slot * 6 + k], GL33.GL_TIMESTAMP);
      }

      private void collect(boolean compute) {
         if (!Config.DEV_AO_TIMING) {
            return;
         }
         if (!compute) {
            GL33.glQueryCounter(this.queries[this.slot * 6 + 2], GL33.GL_TIMESTAMP);
            GL33.glQueryCounter(this.queries[this.slot * 6 + 3], GL33.GL_TIMESTAMP);
         }
         this.pending[this.slot] = true;
         this.slotCompute[this.slot] = compute;
         this.slotBits[this.slot] = devBits;
         this.slot = (this.slot + 1) & 63;
         if (this.pending[this.slot]) {
            int b = this.slot * 6;
            if (GL15.glGetQueryObjecti(this.queries[b + 3], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
               long t0 = GL33.glGetQueryObjecti64(this.queries[b], GL15.GL_QUERY_RESULT);
               long t1 = GL33.glGetQueryObjecti64(this.queries[b + 1], GL15.GL_QUERY_RESULT);
               long t2 = GL33.glGetQueryObjecti64(this.queries[b + 2], GL15.GL_QUERY_RESULT);
               long t3 = GL33.glGetQueryObjecti64(this.queries[b + 3], GL15.GL_QUERY_RESULT);
               if (this.slotBits[this.slot] != this.accBits) {
                  if (this.computeJobs + this.mulJobs > 0) {
                     this.timingLine();
                  }
                  this.accBits = this.slotBits[this.slot];
               }
               this.allNs += t3 - t0;
               if (this.slotCompute[this.slot]) {
                  this.computeNs += t1 - t0;
                  long t4 = GL33.glGetQueryObjecti64(this.queries[b + 4], GL15.GL_QUERY_RESULT);
                  long t5 = GL33.glGetQueryObjecti64(this.queries[b + 5], GL15.GL_QUERY_RESULT);
                  this.ctxNs += t4 - t0;
                  this.kernelNs += t5 - t4;
                  this.applyNs += t2 - t1;
                  this.mipNs += t3 - t2;
                  this.computeJobs++;
               } else {
                  this.mulNs += t1 - t0;
                  this.mulJobs++;
               }
               if ((this.computeJobs + this.mulJobs) % 200 == 0) {
                  this.timingLine();
               }
            }
            this.pending[this.slot] = false;
         }
      }

      private void timingLine() {
         double cj = Math.max(1L, this.computeJobs);
         long f = frames;
         double perFrame = this.lastFrames < 0 || f <= this.lastFrames ? -1.0 : this.allNs / 1e3 / (f - this.lastFrames);
         this.lastFrames = f;
         this.allNs = 0L;
         Log.info(String.format("chunk ao gpu" + (Config.DEV_AO_ALTERNATE.isEmpty() ? "" : " (dev bits " + this.accBits + ")") + " us/frame=%.2f | us/job: compute=%.1f (context %.1f, kernel %.1f) + apply %.1f + mips/copy %.1f (%d jobs) multiply=%.1f (%d jobs) | %s",
            perFrame, this.computeNs / 1e3 / cj, this.ctxNs / 1e3 / cj, this.kernelNs / 1e3 / cj, this.applyNs / 1e3 / cj, this.mipNs / 1e3 / cj,
            this.computeJobs, this.mulJobs == 0 ? 0.0 : this.mulNs / 1e3 / this.mulJobs, this.mulJobs, stats()));
         this.computeNs = this.applyNs = this.mipNs = this.mulNs = this.ctxNs = this.kernelNs = 0L;
         this.computeJobs = this.mulJobs = 0L;
      }

      /** Dev (devAoDumpFrame = the Nth computed texture): its raw AO (AO, depth) to ~/Zomboid/pzopt-chunkao-*. */
      private void dump(Job job, int aw, int ah, float sc, java.io.File dir) {
         try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, this.rawFbo);
            FloatBuffer raw = BufferUtils.createFloatBuffer(aw * ah * 2);
            GL11.glReadPixels(0, 0, aw, ah, GL30.GL_RG, GL11.GL_FLOAT, raw);
            write(new java.io.File(dir, "pzopt-chunkao-raw.bin"), raw);
            FloatBuffer raw4 = BufferUtils.createFloatBuffer(aw * ah * 4); // AO, depth, sun (-1: none), 1
            GL11.glReadPixels(0, 0, aw, ah, GL11.GL_RGBA, GL11.GL_FLOAT, raw4);
            write(new java.io.File(dir, "pzopt-chunkao-raw4.bin"), raw4);
            StringBuilder sb = new StringBuilder();
            sb.append("w=").append(job.w).append("\nh=").append(job.h).append("\naw=").append(aw).append("\nah=").append(ah).append("\nsc=").append(sc)
               .append("\nppu=").append(job.ppu).append('\n');
            for (int i = 0; i < job.n; i++) {
               sb.append("src").append(i).append('=').append(job.srcX[i]).append(',').append(job.srcY[i]).append(',').append(job.srcW[i]).append(',')
                  .append(job.srcH[i]).append(',').append(job.srcDepth[i]).append('\n');
            }
            // the kernel's inputs for harness/contact/kernel_rig.py --dump: the source depth textures at full size and the uniforms
            sb.append("iso0=").append(job.isoHalfW).append(',').append(job.isoInvSA).append(',').append(job.isoS).append(',').append(job.isoTop).append('\n');
            sb.append("iso1=").append(16.0F * Core.tileScale).append(',').append(96.0F * Core.tileScale).append(',').append(SQUARE_DEPTH_HALF).append(',').append(job.vegetation ? 1 : 0).append('\n');
            sb.append("chunk=").append(job.dumpWhere).append('\n');
            sb.append("nTrees=").append(job.nTrees).append("\ntreeA=").append(java.util.Arrays.toString(job.treeA).replaceAll("[\\[\\] ]", ""))
               .append("\ntreeB=").append(java.util.Arrays.toString(job.treeB).replaceAll("[\\[\\] ]", ""))
               .append("\ntreeL=").append(java.util.Arrays.toString(job.treeL).replaceAll("[\\[\\] ]", ""))
               .append("\nsunWorld=").append(job.sunWorld[0]).append(',').append(job.sunWorld[1]).append(',').append(job.sunWorld[2]).append('\n');
            sb.append("treeC=").append(java.util.Arrays.toString(job.treeC).replaceAll("[\\[\\] ]", ""))
               .append("\ntreeD=").append(java.util.Arrays.toString(job.treeD).replaceAll("[\\[\\] ]", ""))
               .append("\ncards=").append(this.cardsBound ? 1 : 0).append("\ntreeOpacity=").append(Config.SUN_SHADOW_TREE_OPACITY_PCT / 100.0F)
               .append("\nsilSize=").append(TreeSilhouette.SIZE).append("\nsilLayers=").append(TreeSilhouette.LAYERS).append('\n');
            if (this.cardsBound) {
               TreeSilhouette.dump(new java.io.File(dir, "pzopt-chunkao-treesil.bin"));
            }
            sb.append("veg=").append(java.util.Arrays.toString(job.veg).replaceAll("[\\[\\] ]", "")).append('\n');
            sb.append("ext=").append(java.util.Arrays.toString(job.ext).replaceAll("[\\[\\] ]", "")).append('\n');
            sb.append("sun=").append(job.sun ? 1 : 0).append("\nsunDir=").append(job.sunDir[0]).append(',').append(job.sunDir[1]).append(',').append(job.sunDir[2]).append(',').append(job.sunDir[3])
               .append("\nsunPerp=").append(job.sunPerp[0]).append(',').append(job.sunPerp[1]).append(',').append(job.sunPerp[2]).append(',').append(job.sunPerp[3])
               .append("\nsunTanElev=").append(job.sunTanElev).append('\n');
            for (int i = 0; i < job.n; i++) {
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, job.srcTex[i]);
               FloatBuffer db = BufferUtils.createFloatBuffer(job.srcW[i] * job.srcH[i]);
               GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, db);
               write(new java.io.File(dir, "pzopt-chunkao-src" + i + ".bin"), db);
            }
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-chunkao-dump.txt").toPath(), sb.toString());
            Log.info("chunk ao: dumped texture " + job.index + " (" + job.n + " sources) to " + dir);
         } catch (Throwable t) {
            Log.warn("chunk ao: dump failed: " + t);
         }
      }

      /** Dev (devAoDumpFrame): the blurred term (R8 as floats) next to the raw dump. */
      private void dumpTerm(int outFbo, int aw, int ah, java.io.File dir) {
         try {
            int prev = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, outFbo);
            FloatBuffer o = BufferUtils.createFloatBuffer(aw * ah);
            GL11.glReadPixels(0, 0, aw, ah, GL11.GL_RED, GL11.GL_FLOAT, o);
            write(new java.io.File(dir, "pzopt-chunkao-term.bin"), o);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prev);
         } catch (Throwable t) {
            Log.warn("chunk ao: term dump failed: " + t);
         }
      }

      private static void write(java.io.File f, FloatBuffer b) throws java.io.IOException {
         ByteBuffer bb = ByteBuffer.allocate(b.capacity() * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
         bb.asFloatBuffer().put(b);
         java.nio.file.Files.write(f.toPath(), bb.array());
      }

      private static void restore(int[] viewport) {
         if (viewport[2] >= 0) { // bakeNoSync: after the bakes the viewport is left to the glDoStartFrame flush() queues behind its jobs
            GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
         }
         GL11.glColorMask(true, true, true, true);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         for (int i = 0; i < 5; i++) {
            GL20.glEnableVertexAttribArray(i);
         }
         // Raw binds bypass ShaderHelper; invalidate its cached ID before restoring the default shader.
         ShaderHelper.forgetCurrentlyBound();
         ShaderHelper.glUseProgramObjectARB(0);
         GL11.glEnable(GL11.GL_DEPTH_TEST);
         GL11.glDepthMask(true);
         GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
         GLStateRenderThread.restore();
         SpriteRenderer.ringBuffer.restoreVbos = true;
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      }

      private void clear() {
         this.releaseFades();
         for (Entry e : this.entries.values()) {
            this.dropStage(e);
            if (e.tex != 0) {
               release(e);
               GL30.glDeleteFramebuffers(e.fbo);
               GL11.glDeleteTextures(e.tex);
            }
         }
         this.entries.clear();
         this.byColour.clear();
         this.bareByColour.clear();
      }

      /** A compute kept its term for this colour texture (the composite's cloud shadows find it by that). */
      private void keep(Entry e, Job job) {
         int depth = job.srcTex[0]; // the texture's own depth: the composite's draw carries it (texd.tex1)
         if (e.colorTex != depth && e.colorTex > 0 && this.byColour.get(e.colorTex) == e) {
            this.byColour.remove(e.colorTex);
         }
         e.colorTex = depth;
         e.q = job.sun;
         if (depth > 0) {
            this.byColour.put(depth, e);
            this.bareByColour.remove(depth);
         }
      }

      private final java.util.ArrayList<int[]> stagePool = new java.util.ArrayList<>(); // free {tex, fbo, w, h}
      private final Job applyScratch = new Job();

      /**
       * An RG8 texture (linear, clamped) and its framebuffer for the staged / fading terms, without a GL query (a glGet or a
       * framebuffer status check per allocation stalled NVIDIA's threaded driver: ~300 us of GPU idle a staged term while
       * the pool was short). Leaves texture unit 0 and the framebuffer unbound; the callers bind what they draw with.
       */
      private static int quietTexture(int w, int h) {
         int tex = GlNames.bakeTexture(); // bakeNoSync: pooled
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG8, w, h, 0, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 33071);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 33071);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         return tex;
      }

      private static int quietFbo(int tex) {
         int fbo = GlNames.bakeFramebuffer(); // bakeNoSync: pooled
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
         GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
         return fbo;
      }

      /** The scratch's new term (aw x ah of it) into the entry's staging texture. */
      private boolean stageInto(Entry e, int aw, int ah) {
         if (e.stageTex == 0) {
            for (int i = this.stagePool.size() - 1; i >= 0; i--) {
               int[] t = this.stagePool.get(i);
               if (t[2] == aw && t[3] == ah) {
                  this.stagePool.remove(i);
                  e.stageTex = t[0];
                  e.stageFbo = t[1];
                  break;
               }
            }
            if (e.stageTex == 0) {
               stageAllocs++;
               e.stageTex = quietTexture(aw, ah);
               e.stageFbo = quietFbo(e.stageTex);
            }
         }
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, e.stageFbo);
         GL11.glViewport(0, 0, aw, ah);
         GL20.glUseProgram(this.copyProgram);
         GL20.glUniform1i(this.uCopy[0], 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.newTex);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         return true;
      }

      /** The entry's staged term is not wanted any more: its texture back to the pool. */
      private void dropStage(Entry e) {
         e.staged = false;
         if (e.stageTex == 0) {
            return;
         }
         if (this.stagePool.size() < 160) {
            this.stagePool.add(new int[] {e.stageTex, e.stageFbo, e.aw, e.ah});
         } else {
            GL30.glDeleteFramebuffers(e.stageFbo);
            GL11.glDeleteTextures(e.stageTex);
         }
         e.stageTex = 0;
         e.stageFbo = 0;
      }

      /**
       * sunStepSync: every listed texture's staged term onto its colour (new / old, as a compute would have), then kept;
       * the whole step shows in this frame. Entries whose texture moved on since (another key, a compute of their own)
       * are skipped.
       */
      void applyStaged(Job job) {
         if (failed || this.ratioProgram == 0) {
            return;
         }
         int previousFbo = this.saveState(job, false); // bakeNoSync: no driver round trip
         long now = System.nanoTime();
         this.releaseFinishedFades(now);
         boolean fade = Config.SUN_STEP_FADE_MS > 0 && CloudShadow.stepFadeSupported();
         this.begin();
         float sc = scale();
         Job j = this.applyScratch;
         int applied = 0;
         for (int k = 0; k < job.applyN; k++) {
            Entry e = this.entries.get(job.applyIdx[k]);
            if (e == null || !e.staged || e.stageTex == 0 || !e.valid || e.stageKey != job.applyKey[k] || e.key != job.applyKey[k] || e.sFbo <= 0) {
               continue;
            }
            KeepPicture.touch(job.applyIdx[k]); // keepPicture
            int aw = e.aw, ah = e.ah;
            j.n = e.sDepthTex > 0 ? 1 : 0;
            j.srcTex[0] = e.sDepthTex;
            j.w = e.sW;
            j.h = e.sH;
            j.sun = e.sSun;
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, e.sFbo);
            GL11.glViewport(0, 0, e.sW, e.sH);
            GL20.glUseProgram(this.ratioProgram);
            GL20.glUniform1i(this.uRatio[0], 0);
            GL20.glUniform1i(this.uRatio[1], 1);
            GL20.glUniform4f(this.uRatio[2], sc / aw, sc / ah, 1.0F, 1.0F);
            GL20.glUniform4f(this.uRatio[3], 1.0F, 1.0F, aoView(), 0.0F);
            this.edgeUniforms(this.uRatio[4], this.uRatio[5], this.uRatio[6], j, sc);
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.tex);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.stageTex);
            GL11.glEnable(GL11.GL_BLEND);
            if (aoView() > 0) {
               GL11.glBlendFunc(GL11.GL_DST_ALPHA, GL11.GL_ZERO);
            } else {
               GL11.glBlendFunc(GL11.GL_DST_COLOR, GL11.GL_SRC_COLOR);
            }
            GL11.glColorMask(true, true, true, false);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            if (e.sMipmaps && e.sMipLevels > 0 && e.sColorTex > 0 && !Config.DEV_AO_NO_MIPS) {
               if (this.mipFbo == 0) {
                  this.mipFbo = GlNames.bakeFramebuffer(); // bakeNoSync: pooled
               }
               GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.mipFbo);
               GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
               int levels = Math.min(e.sMipLevels + 1, 32 - Integer.numberOfLeadingZeros(Math.max(e.sW, e.sH)));
               for (int m = 1; m < levels; m++) {
                  GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, e.sColorTex, m);
                  GL11.glViewport(0, 0, Math.max(1, e.sW >> m), Math.max(1, e.sH >> m));
                  GL20.glUniform4f(this.uRatio[2], sc / aw * (1 << m), sc / ah * (1 << m), 1.0F, 1.0F);
                  GL20.glUniform4f(this.uRatio[5], 0.0F, sc, 0.0F, 0.0F);
                  GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
               }
               GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, 0, 0);
            }
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glColorMask(true, true, true, true);
            if (fade) {
               this.keepForFade(e, aw, ah, now);
            }
            // the staged term becomes the kept one
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, e.fbo);
            GL11.glViewport(0, 0, aw, ah);
            GL20.glUseProgram(this.copyProgram);
            GL20.glUniform1i(this.uCopy[0], 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.stageTex);
            GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
            e.checked = false;
            e.queryPending = false;
            e.empty = false;
            this.keep(e, j);
            this.keptMips(e, j);
            this.dropStage(e);
            applied++;
         }
         appliedTerms += applied;
         if (fade && applied > 0) {
            fades++;
         }
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFbo);
         restore(this.viewport);
      }

      private final java.util.ArrayList<Entry> fading = new java.util.ArrayList<>();
      private final java.util.ArrayList<long[]> fadePool = new java.util.ArrayList<>(); // free {tex, fbo, w, h, handle}
      /** The share of an entry's step change still to come at this time (1 at its apply, 0 done). */
      private static float remaining(Entry e, long now) {
         return rest(e.fadeT0, now);
      }

      private long fadeNewest; // when the newest sun step began to ease in

      int fadeTerm(int depthTex) {
         if (this.fading.isEmpty()) {
            return 0;
         }
         Entry e = this.byColour.get(depthTex);
         return e != null && e.fadeTex != 0 && e.valid && e.colorTex == depthTex && e.fadeT0 == this.fadeNewest ? e.fadeTex : 0;
      }

      private static float rest(long t0, long now) {
         float t = (now - t0) / (1.0e6F * Math.max(1, Config.SUN_STEP_FADE_MS));
         if (t >= 1F) {
            return 0F;
         }
         t = Math.max(0F, t);
         return 1F - t * t * (3F - 2F * t); // ease in and out
      }

      /**
       * The entry's kept term (level 0) into a fade texture, resident for the composite while the step eases in. A step that
       * comes while the last one still eases starts from what shows: the old term is the mix the composite draws now
       * (old x remaining + kept x (1 - remaining)), so nothing jumps.
       */
      private void keepForFade(Entry e, int aw, int ah, long now) {
         float rest = e.fadeTex != 0 ? remaining(e, now) : 0F;
         if (e.fadeTex == 0) {
            for (int i = this.fadePool.size() - 1; i >= 0; i--) {
               long[] t = this.fadePool.get(i);
               if (t[2] == aw && t[3] == ah) {
                  this.fadePool.remove(i);
                  e.fadeTex = (int)t[0];
                  e.fadeFbo = (int)t[1];
                  e.fadeHandle = t[4];
                  break;
               }
            }
            if (e.fadeTex == 0) {
               fadeAllocs++;
               e.fadeTex = quietTexture(aw, ah);
               e.fadeFbo = quietFbo(e.fadeTex);
               e.fadeHandle = org.lwjgl.opengl.ARBBindlessTexture.glGetTextureHandleARB(e.fadeTex);
            }
         }
         if (e.fadeHandle == 0L) {
            this.releaseFade(e);
            return;
         }
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, e.fadeFbo);
         GL11.glViewport(0, 0, aw, ah);
         GL20.glUseProgram(this.copyProgram);
         GL20.glUniform1i(this.uCopy[0], 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.tex);
         if (rest > 0F) {
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendColor(0F, 0F, 0F, rest);
            GL11.glBlendFunc(GL14.GL_ONE_MINUS_CONSTANT_ALPHA, GL14.GL_CONSTANT_ALPHA); // kept x (1 - rest) + old x rest
            GL11.glColorMask(true, true, false, false);
         }
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         if (rest > 0F) {
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glColorMask(true, true, true, true);
         }
         e.fadeT0 = now;
         this.fadeNewest = now;
         if (Config.BAKE_NO_SYNC ? FADE_RESIDENT.add(e.fadeHandle) : !org.lwjgl.opengl.ARBBindlessTexture.glIsTextureHandleResidentARB(e.fadeHandle)) {
            org.lwjgl.opengl.ARBBindlessTexture.glMakeTextureHandleResidentARB(e.fadeHandle); // bakeNoSync: residency from our own record, not a driver query
         }
         if (!this.fading.contains(e)) {
            this.fading.add(e);
         }
      }

      /** bakeNoSync: the fade textures' bindless handles this class made resident (instead of glIsTextureHandleResidentARB). */
      private static final java.util.HashSet<Long> FADE_RESIDENT = new java.util.HashSet<>();

      private void releaseFade(Entry e) {
         if (e.fadeTex == 0) {
            return;
         }
         this.fading.remove(e);
         if (e.fadeHandle != 0L) {
            CloudShadow.stepOldReleased(e.fadeHandle);
            if (Config.BAKE_NO_SYNC ? FADE_RESIDENT.remove(e.fadeHandle) : org.lwjgl.opengl.ARBBindlessTexture.glIsTextureHandleResidentARB(e.fadeHandle)) {
               org.lwjgl.opengl.ARBBindlessTexture.glMakeTextureHandleNonResidentARB(e.fadeHandle); // bakeNoSync: our own record
            }
         }
         if (e.fadeHandle != 0L && this.fadePool.size() < 160) {
            this.fadePool.add(new long[] {e.fadeTex, e.fadeFbo, e.aw, e.ah, e.fadeHandle});
         } else {
            GL30.glDeleteFramebuffers(e.fadeFbo);
            GL11.glDeleteTextures(e.fadeTex);
         }
         e.fadeTex = 0;
         e.fadeFbo = 0;
         e.fadeHandle = 0L;
      }

      private void releaseFades() {
         while (!this.fading.isEmpty()) {
            this.releaseFade(this.fading.get(this.fading.size() - 1));
         }
      }

      private void releaseFinishedFades(long now) {
         for (int i = this.fading.size() - 1; i >= 0; i--) {
            Entry e = this.fading.get(i);
            if (remaining(e, now) <= 0F) {
               this.releaseFade(e);
            }
         }
      }

      /** ChunkAo.stepFade on the render thread. */
      float stepFade(int depthTex, long[] out) {
         if (this.fading.isEmpty()) {
            return 0F;
         }
         Entry e = this.byColour.get(depthTex);
         if (e == null || e.fadeTex == 0 || !e.valid || e.colorTex != depthTex) {
            return 0F;
         }
         float rest = remaining(e, System.nanoTime());
         if (rest <= 0F) {
            return 0F;
         }
         long h = this.cloudHandle(depthTex);
         if (h <= 0L) {
            return 0F;
         }
         out[0] = e.fadeHandle;
         out[1] = h;
         return rest;
      }

      private void markBare(Job job) {
         if (job.colorTex > 0) {
            Entry e = this.byColour.remove(job.colorTex);
            if (e != null) {
               e.valid = false; // its colour holds no AO now
            }
            Integer was = this.bareByColour.put(job.colorTex, job.bareOutdoors ? 1 : 0);
            if (e != null || was == null || was != (job.bareOutdoors ? 1 : 0)) {
               KeepPicture.touch(job.index); // keepEffects: its share of direct sun
            }
         }
      }

      /** Render thread: the kept term's GL texture for a chunk texture (by its depth), -1 bare and all outdoors, -2 nothing known / no sun share. */
      int cloudTerm(int depthTex) {
         Entry e = this.byColour.get(depthTex);
         if (e != null && e.valid && e.q && e.colorTex == depthTex) {
            return e.tex;
         }
         Integer b = this.bareByColour.get(depthTex);
         return b != null && b == 1 ? -1 : -2;
      }

      /** The same as a bindless handle (made resident on first use; > 0), or -1 / -2 like cloudTerm. */
      long cloudHandle(int depthTex) {
         Entry e = this.byColour.get(depthTex);
         if (e != null && e.valid && e.q && e.colorTex == depthTex) {
            if (e.handle == 0L) {
               e.handle = org.lwjgl.opengl.ARBBindlessTexture.glGetTextureHandleARB(e.tex);
               if (e.handle != 0L) {
                  org.lwjgl.opengl.ARBBindlessTexture.glMakeTextureHandleResidentARB(e.handle);
                  residentHandles++;
               }
            }
            return e.handle != 0L ? e.handle : -2L;
         }
         Integer b = this.bareByColour.get(depthTex);
         return b != null && b == 1 ? -1L : -2L;
      }

      /** Before a kept texture is deleted: its bindless handle out of residency. */
      private static void release(Entry e) {
         if (e.handle != 0L) {
            CloudShadow.handleReleased(e.handle); // no program keeps sampling it
            org.lwjgl.opengl.ARBBindlessTexture.glMakeTextureHandleNonResidentARB(e.handle);
            e.handle = 0L;
            residentHandles--;
         }
      }

      /**
       * aoJoinDepth: the pre-pass's box (x0, y0, x1, y1 in its texels, the texture's texel + margin): the footprint of the
       * squares that can be lifted (a top and a neighbour of the same height), from their corners at floor and top; false
       * when there is none or it misses the texture.
       */
      private static boolean liftBox(Job job, int margin, int jw, int jh, float[] box) {
         float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
         float ix = 16.0F * Core.tileScale, iy = 96.0F * Core.tileScale;
         boolean flip = Config.AO_CHUNK_FLIP;
         for (int plane = 0; plane < 2; plane++) {
            for (int sy = 0; sy < VEG_SIDE; sy++) {
               for (int sx = 0; sx < VEG_SIDE; sx++) {
                  int h = liftH(job.blockH, plane, sx, sy);
                  if (h == 0 || !sameH(h, liftH(job.blockH, plane, sx - 1, sy)) && !sameH(h, liftH(job.blockH, plane, sx + 1, sy))
                        && !sameH(h, liftH(job.blockH, plane, sx, sy - 1)) && !sameH(h, liftH(job.blockH, plane, sx, sy + 1))) {
                     continue;
                  }
                  float wx = sx - VEG_MARGIN, wy = sy - VEG_MARGIN;
                  for (int k = 0; k < 8; k++) {
                     float x = wx + (k & 1), y = wy + ((k >> 1) & 1), zl = plane + ((k & 4) != 0 ? h / 96.0F : 0.0F);
                     float cx = job.isoHalfW + (x - y) / job.isoInvSA;
                     float r = (ix * (x + y) - iy * zl + job.isoTop) * job.isoS;
                     float cy = flip ? r : job.srcH[0] - r;
                     x0 = Math.min(x0, cx);
                     x1 = Math.max(x1, cx);
                     y0 = Math.min(y0, cy);
                     y1 = Math.max(y1, cy);
                  }
               }
            }
         }
         if (x0 > x1) {
            return false;
         }
         box[0] = Math.max(0.0F, (float)Math.floor(x0) - 2.0F + margin);
         box[1] = Math.max(0.0F, (float)Math.floor(y0) - 2.0F + margin);
         box[2] = Math.min(jw, (float)Math.ceil(x1) + 2.0F + margin);
         box[3] = Math.min(jh, (float)Math.ceil(y1) + 2.0F + margin);
         return box[2] > box[0] && box[3] > box[1];
      }

      private static int liftH(int[] h, int plane, int sx, int sy) {
         if (sx < 0 || sy < 0 || sx >= VEG_SIDE || sy >= VEG_SIDE) {
            return 0;
         }
         int k = plane * 256 + sy * VEG_SIDE + sx;
         return (h[k >> 2] >>> ((k & 3) * 8)) & 255;
      }

      private static boolean sameH(int h, int n) {
         return n > 0 && Math.abs(n - h) * (2.4494897F / 96.0F) < 0.15F;
      }

      /** aoJoinDepth: the lifted context's target (RG32F), grown to fit. */
      private boolean ensureJoin(int w, int h) {
         if (this.joinTex == 0 || this.joinW < w || this.joinH < h) {
            if (this.joinTex != 0) {
               GL30.glDeleteFramebuffers(this.joinFbo);
               GL11.glDeleteTextures(this.joinTex);
            }
            this.joinW = Math.max(w, this.joinW);
            this.joinH = Math.max(h, this.joinH);
            this.joinTex = texture(this.joinW, this.joinH, GL30.GL_RG32F, GL30.GL_RG, GL11.GL_FLOAT, false);
            this.joinFbo = fbo(this.joinTex);
            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
               GL30.glDeleteFramebuffers(this.joinFbo);
               GL11.glDeleteTextures(this.joinTex);
               this.joinTex = 0;
               this.joinW = this.joinH = 0;
               return false;
            }
         }
         return true;
      }

      private boolean ensureScratch(int aw, int ah) {
         boolean ok = true;
         if (this.rawTex == 0 || this.rawW < aw || this.rawH < ah) {
            if (this.rawTex != 0) {
               GL30.glDeleteFramebuffers(this.rawFbo);
               GL11.glDeleteTextures(this.rawTex);
               GL30.glDeleteFramebuffers(this.newFbo);
               GL11.glDeleteTextures(this.newTex);
            }
            this.rawW = Math.max(aw, this.rawW);
            this.rawH = Math.max(ah, this.rawH);
            this.rawTex = texture(this.rawW, this.rawH, GL30.GL_RGBA32F, GL11.GL_RGBA, GL11.GL_FLOAT, false); // AO, depth, sun (-1: none), -
            this.rawFbo = fbo(this.rawTex);
            ok &= GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
            this.newTex = texture(this.rawW, this.rawH, GL30.GL_RG8, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, true);
            this.newFbo = fbo(this.newTex);
            ok &= GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE;
         }
         return ok;
      }

      private static int texture(int w, int h, int internal, int format, int type, boolean linear) {
         int previous = Config.BAKE_NO_SYNC ? 0 : GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D); // bakeNoSync: inside a job, whose restore() unbinds units 0 / 1 anyway
         int tex = GlNames.bakeTexture();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, format, type, (ByteBuffer)null);
         int filter = linear ? GL11.GL_LINEAR : GL11.GL_NEAREST;
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, filter);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, filter);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 33071);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 33071);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
         return tex;
      }

      private int farTex;
      private final ByteBuffer farBuf = BufferUtils.createByteBuffer(FAR_SIDE * FAR_SIDE * 4);

      /** The job's column heights into the far-field texture on FAR_UNIT (R8, FAR_SIDE squares a side, bilinear). */
      private int farPrev = -1; // the texture FAR_UNIT held before a far-field compute (pixelLight's torch mask lives there)

      private void uploadFar(Job job) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + FAR_UNIT);
         this.farPrev = Config.BAKE_NO_SYNC ? 0 : GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D); // bakeNoSync: pixelLight binds its mask on this unit at each composite draw that reads it
         if (this.farTex == 0) {
            this.farTex = GlNames.bakeTexture();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.farTex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, FAR_SIDE, FAR_SIDE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 33071);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 33071);
         } else {
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.farTex);
         }
         this.farBuf.clear();
         this.farBuf.put(job.farRGBA); // R columns, G crowns, B bushes, A the crowns' leaves (interleaved by packFar on the game thread)
         this.farBuf.flip();
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
         GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, FAR_SIDE, FAR_SIDE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, this.farBuf);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }

      /**
       * A kept term: RG8, levels 0-2 (the composite reads the share a level or two down: a chunk texture's full-size term
       * per pixel was ~50 MB of texture reads a frame at 5K; the bake passes read level 0 with textureLod).
       */
      private static int keptTexture(int w, int h) {
         int previous = Config.BAKE_NO_SYNC ? 0 : GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D); // bakeNoSync: as texture()
         int tex = GlNames.bakeTexture();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         for (int k = 0; k <= 2; k++) {
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, k, GL30.GL_RG8, Math.max(1, w >> k), Math.max(1, h >> k), 0, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)null);
         }
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL, 0);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 2);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 33071);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 33071);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, previous);
         return tex;
      }

      /** After a kept term with the sun share was written: its levels 1-2 for the composite's cloud read. */
      private void keptMips(Entry e, Job job) {
         if (!job.sun || !CloudShadow.supported() || !Config.CLOUD_TERM_MIPS) {
            return;
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, e.tex);
         GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
         keptMipBuilds++;
      }

      private static int fbo(int tex) {
         int fbo = GlNames.bakeFramebuffer(); // bakeNoSync: pooled
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
         GL20.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
         return fbo;
      }

      /** A kernel variant's uniform locations, in uAo's order (and its sources on units 0..8). */
      private static void locate(int program, int[] u) {
         String[] names = {"rect", "off", "geo", "params", "nSrc", "strength", "veg", "iso0", "iso1", "mode", "sunDir", "sunPerp", "sunPar", "ext", "sunTree", "treeA", "treeB", "sunWorld", "wallm", "farPar", "treeC", "treeD", "plantPar", "roofLv", "farTree", "devK", "blockm", "blockh", "joinR", "joinB", "treeL"};
         for (int i = 0; i < names.length; i++) {
            u[i] = GL20.glGetUniformLocation(program, names[i]);
         }
         GL20.glUseProgram(program);
         GL20.glUniform1i(GL20.glGetUniformLocation(program, "farH"), FAR_UNIT);
         GL20.glUniform1i(GL20.glGetUniformLocation(program, "treeSil"), TREE_UNIT);
         for (int i = 0; i < 9; i++) {
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "Src" + i), i);
         }
         GL20.glUniform1i(GL20.glGetUniformLocation(program, "JoinD"), JOIN_UNIT);
         GL20.glUseProgram(0);
      }

      /**
       * How far past a drawn edge an empty texel gets the share (render thread, at link): the composite's bilinear cloud
       * read of the kept term's level L touches texels up to 2^(L+1) - 1 from a drawn one; the stock 1.20 composite without
       * bindless reads with a bias (up to level 2). 1 (the drawn neighbours alone) without the mip read.
       */
      private static int shareFillRadius() {
         if (!Config.CLOUD_SHADOWS || !Config.CLOUD_TERM_MIPS) {
            return 1;
         }
         boolean explicit = Config.CLOUD_BINDLESS && org.lwjgl.opengl.GL.getCapabilities().GL_ARB_bindless_texture && !AmdSafe.cloudNoBindless();
         int lod = explicit ? Math.max(0, Math.min(2, Config.CLOUD_TERM_LOD)) : 2;
         return Math.max(1, (2 << lod) - 1);
      }

      private static String variant(String src, String define) {
         return src.replaceFirst("#version 140", "#version 140\n#define " + define);
      }

      /** devAoDefines: the kernel with those names defined (in-game ablation of its terms, the debug views below). */
      private static String devVariant(String src) {
         if (!Config.AO_FRONT_THIN) {
            src = variant(src, "AO_NO_FRONT_THIN");
         }
         for (String d : Config.DEV_AO_DEFINES.split(",")) {
            if (!d.isBlank()) {
               src = variant(src, d.trim());
            }
         }
         return src;
      }

      private boolean init() {
         this.aoProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, devVariant(AO_FRAG));
         this.aoOnlyProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, variant(devVariant(AO_FRAG), "AO_PASS"));
         this.blurProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, variant(BLUR_FRAG, "FILL_R " + shareFillRadius()));
         this.mulProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, MUL_FRAG);
         this.ratioProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, RATIO_FRAG);
         this.copyProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, COPY_FRAG);
         if (this.aoProgram == 0 || this.aoOnlyProgram == 0 || this.blurProgram == 0 || this.mulProgram == 0 || this.ratioProgram == 0
               || this.copyProgram == 0) {
            failed = true;
            return false;
         }
         locate(this.aoOnlyProgram, this.uAoOnly);
         this.joinProgram = AmbientOcclusion.link(AmbientOcclusion.QUAD_VERT, variant(variant(devVariant(AO_FRAG), "AO_PASS"), "JOIN_PASS")); // 0: no lift (the kernel reads the plain context)
         if (this.joinProgram != 0) {
            locate(this.joinProgram, this.uJoin);
         }
         this.uAo[0] = GL20.glGetUniformLocation(this.aoProgram, "rect");
         this.uAo[1] = GL20.glGetUniformLocation(this.aoProgram, "off");
         this.uAo[2] = GL20.glGetUniformLocation(this.aoProgram, "geo");
         this.uAo[3] = GL20.glGetUniformLocation(this.aoProgram, "params");
         this.uAo[4] = GL20.glGetUniformLocation(this.aoProgram, "nSrc");
         this.uAo[5] = GL20.glGetUniformLocation(this.aoProgram, "strength");
         this.uAo[6] = GL20.glGetUniformLocation(this.aoProgram, "veg");
         this.uAo[7] = GL20.glGetUniformLocation(this.aoProgram, "iso0");
         this.uAo[8] = GL20.glGetUniformLocation(this.aoProgram, "iso1");
         this.uAo[9] = GL20.glGetUniformLocation(this.aoProgram, "mode");
         this.uAo[10] = GL20.glGetUniformLocation(this.aoProgram, "sunDir");
         this.uAo[11] = GL20.glGetUniformLocation(this.aoProgram, "sunPerp");
         this.uAo[12] = GL20.glGetUniformLocation(this.aoProgram, "sunPar");
         this.uAo[13] = GL20.glGetUniformLocation(this.aoProgram, "ext");
         this.uAo[14] = GL20.glGetUniformLocation(this.aoProgram, "sunTree");
         this.uAo[15] = GL20.glGetUniformLocation(this.aoProgram, "treeA");
         this.uAo[16] = GL20.glGetUniformLocation(this.aoProgram, "treeB");
         this.uAo[17] = GL20.glGetUniformLocation(this.aoProgram, "sunWorld");
         this.uAo[18] = GL20.glGetUniformLocation(this.aoProgram, "wallm");
         this.uAo[19] = GL20.glGetUniformLocation(this.aoProgram, "farPar");
         this.uAo[20] = GL20.glGetUniformLocation(this.aoProgram, "treeC");
         this.uAo[21] = GL20.glGetUniformLocation(this.aoProgram, "treeD");
         this.uAo[22] = GL20.glGetUniformLocation(this.aoProgram, "plantPar");
         this.uAo[23] = GL20.glGetUniformLocation(this.aoProgram, "roofLv"); // aoRoofSkip: missing here, so with sun shadows on the roof squares went to location 0 and every roof kept its AO bands
         this.uAo[24] = GL20.glGetUniformLocation(this.aoProgram, "farTree"); // (missing too: the far-tree uniform went to location 0)
         this.uAo[25] = GL20.glGetUniformLocation(this.aoProgram, "devK"); // the kernel switches (devAoAlternate: views too)
         this.uAo[26] = GL20.glGetUniformLocation(this.aoProgram, "blockm"); // aoJoinFaces
         this.uAo[27] = GL20.glGetUniformLocation(this.aoProgram, "blockh"); // aoJoinDepth
         this.uAo[28] = GL20.glGetUniformLocation(this.aoProgram, "joinR");
         this.uAo[29] = GL20.glGetUniformLocation(this.aoProgram, "joinB");
         this.uAo[30] = GL20.glGetUniformLocation(this.aoProgram, "treeL");
         GL20.glUseProgram(this.aoProgram);
         GL20.glUniform1i(GL20.glGetUniformLocation(this.aoProgram, "farH"), FAR_UNIT);
         GL20.glUniform1i(GL20.glGetUniformLocation(this.aoProgram, "treeSil"), TREE_UNIT);
         GL20.glUseProgram(this.aoProgram);
         for (int i = 0; i < 9; i++) {
            GL20.glUniform1i(GL20.glGetUniformLocation(this.aoProgram, "Src" + i), i); // texture unit i = source i, fixed
         }
         GL20.glUniform1i(GL20.glGetUniformLocation(this.aoProgram, "JoinD"), JOIN_UNIT);
         // multiply() can return immediately after init(), without running restore().
         ShaderHelper.forgetCurrentlyBound();
         ShaderHelper.glUseProgramObjectARB(0);
         this.uBlur[0] = GL20.glGetUniformLocation(this.blurProgram, "Ao");
         this.uBlur[1] = GL20.glGetUniformLocation(this.blurProgram, "params");
         this.uBlur[2] = GL20.glGetUniformLocation(this.blurProgram, "sunOnly");
         this.uBlur[3] = GL20.glGetUniformLocation(this.blurProgram, "sunS");
         this.uMul[0] = GL20.glGetUniformLocation(this.mulProgram, "Ao");
         this.uMul[1] = GL20.glGetUniformLocation(this.mulProgram, "m");
         this.uMul[2] = GL20.glGetUniformLocation(this.mulProgram, "Depth"); // aoEdgeAware
         this.uMul[3] = GL20.glGetUniformLocation(this.mulProgram, "e");
         this.uMul[4] = GL20.glGetUniformLocation(this.mulProgram, "pn"); // aoEdgeShadeLeaves
         this.uRatio[4] = GL20.glGetUniformLocation(this.ratioProgram, "Depth");
         this.uRatio[5] = GL20.glGetUniformLocation(this.ratioProgram, "e");
         this.uRatio[6] = GL20.glGetUniformLocation(this.ratioProgram, "pn"); // aoEdgeShadeLeaves
         this.uRatio[0] = GL20.glGetUniformLocation(this.ratioProgram, "NewAo");
         this.uRatio[1] = GL20.glGetUniformLocation(this.ratioProgram, "OldAo");
         this.uRatio[2] = GL20.glGetUniformLocation(this.ratioProgram, "m");
         this.uRatio[3] = GL20.glGetUniformLocation(this.ratioProgram, "n");
         this.uCopy[0] = GL20.glGetUniformLocation(this.copyProgram, "Src");
         FloatBuffer quad = BufferUtils.createFloatBuffer(8);
         quad.put(new float[] {-1.0F, -1.0F, 1.0F, -1.0F, 1.0F, 1.0F, -1.0F, 1.0F}).flip();
         this.quadVbo = GL15.glGenBuffers();
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.quadVbo);
         GL15.glBufferData(GL15.GL_ARRAY_BUFFER, quad, GL15.GL_STATIC_DRAW);
         GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
         return true;
      }
   }

   // ------------------------------------------------------------------------------------------------ shaders

   /**
    * AmbientOcclusion's kernel in texture space, reading the depth of the texture (source 0) and of its neighbours
    * (sources 1..8, each at its texel offset and depth offset; the nearest wins, as in the composite) directly: positions
    * in full-size texels of this texture, rows top-down (geo.z = -1). The centre is the surface the composite shows (a
    * neighbour's overlapping edge may lie in front of ours); a texel a little behind both neighbours on an axis (a tile
    * edge's row written behind) is filled; occluders under 0.04 squares above the plane are ignored.
    */
   private static final String AO_FRAG = String.join("\n",
      "#version 140",
      "uniform sampler2D Src0;",
      "uniform sampler2D Src1;",
      "uniform sampler2D Src2;",
      "uniform sampler2D Src3;",
      "uniform sampler2D Src4;",
      "uniform sampler2D Src5;",
      "uniform sampler2D Src6;",
      "uniform sampler2D Src7;",
      "uniform sampler2D Src8;",
      "uniform vec4 rect[9];", // source i covers texels [x, x + w) x [y, y + h) of this texture
      "uniform float off[9];", // added to source i's depth
      "uniform int nSrc;",
      "uniform vec4 geo;", // texture texels per AO texel, texture texels per square, row sign
      "uniform vec4 params;", // radius in texture texels, thickness in squares, squares per unit depth, radius in squares
      "uniform vec4 strength;", // darkening strength on floors, walls, objects, trees (aoStrength*Pct / 100)
      "uniform vec4 plantPar;", // x the darkening strength on plants (bushes, grass, flowers), y 1 = a plant's leaves do not shade each other
      "uniform uint veg[32];", // vegetation squares: planes 0-2 = the texture's levels, 3 = tree crowns; 16 x 16 bits from 4 squares before the chunk
      "uniform vec4 iso0;", // texels to the chunk corner's screen x, units of (x - y) per texel, texels per world pixel, world px from the top edge to the corner
      "uniform vec4 iso1;", // world px per unit of (x + y), per level, depth per unit of (x + y + 2z), 1 = test vegetation
      "uniform vec4 mode;", // 1 = ambient occlusion, dev sun view (1 = the sun term alone, 2 = the exterior mask, 3 = the facing term), 1 = tree cards (sunShadowTreeCards), 1 = no AO on roofs (aoRoofSkip)
      "uniform vec4 sunDir;", // sun shadows: view-space direction to the sun, w = strength (0 = no sun term)
      "uniform vec4 sunPerp;", // across the sun and the view direction, w = tan of the sun's angular radius
      "uniform vec4 sunPar;", // march length in texture texels per unit of screen travel, thickness in squares, steps, 1 = exterior test
      "uniform uint ext[24];", // exterior squares: planes 0-1 = the texture's levels, plane 2 = roof columns; 16 x 16 bits from 4 squares before the chunk
      "uniform uint roofLv[16];", // aoRoofSkip: roof squares of the texture's lower / upper level (16 x 16 bits each)
      "uniform uint wallm[32];",
      "uniform uint blockh[128];", // aoJoinDepth: standing closed furniture's top per square (Surface px at 1x, 8 bits), levels 0, 1; 16 x 16 from 4 squares before the chunk
      "uniform sampler2D JoinD;", // aoJoinDepth: the context depth with the furniture's insides lifted (r: as tapDepth, g: as depthAt), joinR.y texels round the texture
      "uniform vec4 joinR;", // x 1 = JoinD holds this texture's lifted depth, y its margin in texels, z, w its size
      "uniform vec4 joinB;", // the box of JoinD the pre-pass wrote (x0, y0, x1, y1); outside it nothing was lifted
      "uniform uint blockm[32];", // aoJoinFaces: squares holding furniture: standing (planes 0, 1 = the texture's levels), hanging (2, 3); 16 x 16 bits from 4 squares before the chunk
      "uniform sampler2D farH;", // FAR_UNIT: column tops round the chunk above the texture's lowest level (x 255 quarter levels), 20 squares before its corner
      "uniform vec4 farTree;", // sunShadowFarTrees: x on, y..z where the cards hand over to the far crowns (squares along the ground), w a crown's optical depth per square
      "uniform vec4 farPar;", // x on, y the first t (where the near march stops, squares), z the last t, |w| the reach (the fade's end), w < 0 the near march is capped (its tail hands over) // wall edges: W walls (face east) on levels 0-1, then N walls (face south); 16 x 16 bits from 4 squares before the chunk
      "uniform vec4 treeA[32];", // crown proxies (collectTrees): centre x, y (squares from the chunk's corner), crown centre height, horizontal radius
      "uniform vec4 treeB[32];", // vertical radius, top, foot height, the card's x + y (heights in squares above the texture's lowest level)
      "uniform vec4 treeC[32];", // sunShadowTreeCards: the tree's foot x, y (squares from the chunk's corner), its height, the silhouette's layer (-1: the crown proxy)
      "uniform vec4 treeD[32];", // u per square along the card, v of the foot, v per square of height
      "uniform vec4 treeL[8];", // the leaves each crown carries (four trees a vector): its optical depth relative to a summer crown's, a bare tree ~0.1
      "uniform sampler2DArray treeSil;", // TREE_UNIT: the trees' silhouettes (pzopt.TreeSilhouette)
      "uniform vec4 sunWorld;", // the direction to the sun in world squares (x east, y south, z up)
      "uniform vec4 sunTree;",
      "uniform int devK;", // dev (devAoAlternate): 2 class view, 4 AO off, 8 facing view, 16.. kernel variants // trees: x the crowns' optical depth per square for the sun (0: none), y for the sky above (0: none), z the proxies in use, w the silhouettes' opacity (0: no cards)
      "out vec4 result;",
      "const float HALF_PI = 1.5707963;",
      "const float BAYER[16] = float[16](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);",
      "float depthAt(vec2 p) {",
      "   float d = 1.0;",
      "   vec2 q;",
      "   float s;",
      "   { q = p - rect[0].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[0].z && q.y < rect[0].w) { s = texelFetch(Src0, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[0]); } }",
      "   if (nSrc > 1) { q = p - rect[1].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[1].z && q.y < rect[1].w) { s = texelFetch(Src1, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[1]); } }",
      "   if (nSrc > 2) { q = p - rect[2].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[2].z && q.y < rect[2].w) { s = texelFetch(Src2, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[2]); } }",
      "   if (nSrc > 3) { q = p - rect[3].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[3].z && q.y < rect[3].w) { s = texelFetch(Src3, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[3]); } }",
      "   if (nSrc > 4) { q = p - rect[4].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[4].z && q.y < rect[4].w) { s = texelFetch(Src4, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[4]); } }",
      "   if (nSrc > 5) { q = p - rect[5].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[5].z && q.y < rect[5].w) { s = texelFetch(Src5, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[5]); } }",
      "   if (nSrc > 6) { q = p - rect[6].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[6].z && q.y < rect[6].w) { s = texelFetch(Src6, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[6]); } }",
      "   if (nSrc > 7) { q = p - rect[7].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[7].z && q.y < rect[7].w) { s = texelFetch(Src7, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[7]); } }",
      "   if (nSrc > 8) { q = p - rect[8].xy; if (q.x >= 0.0 && q.y >= 0.0 && q.x < rect[8].z && q.y < rect[8].w) { s = texelFetch(Src8, ivec2(q), 0).r; if (s < 0.99999) d = min(d, s + off[8]); } }",
      "   return d;",
      "}",
      "float tapDepth(vec2 p) {", // a tap: this texture's own depth where it has a pixel (an overlapping neighbour edge in front of it only matters at the centre), else the neighbours
      "   if (p.x >= 0.0 && p.y >= 0.0 && p.x < rect[0].z && p.y < rect[0].w) {",
      "      float s0 = texelFetch(Src0, ivec2(p), 0).r;",
      "      if (s0 < 0.99999) return s0;",
      "   }",
      "   return nSrc > 1 ? depthAt(p) : 1.0;",
      "}",
      // aoJoinDepth: the AO's depth reads from the lifted context where the pre-pass made one
      "float tapDepthJ(vec2 p) {",
      "   if (joinR.x > 0.5) {",
      "      ivec2 q = ivec2(floor(p)) + int(joinR.y);",
      "      if (q.x >= int(joinB.x) && q.y >= int(joinB.y) && q.x < int(joinB.z) && q.y < int(joinB.w)) return texelFetch(JoinD, q, 0).r;",
      "   }",
      "   return tapDepth(p);",
      "}",
      "float depthAtJ(vec2 p) {",
      "   if (joinR.x > 0.5) {",
      "      ivec2 q = ivec2(floor(p)) + int(joinR.y);",
      "      if (q.x >= int(joinB.x) && q.y >= int(joinB.y) && q.x < int(joinB.z) && q.y < int(joinB.w)) return texelFetch(JoinD, q, 0).g;",
      "   }",
      "   return depthAt(p);",
      "}",
      // the square (x, y relative to the masks' origin) and level under a view-space point given as texel c + depth
      // (calculateDepth: k (20 - (x + y) - 2 z) within the chunk; screen position: x - y from the column, (x + y) 16 - z 96
      // world px from the row)
      "vec3 squareAt(vec2 c, float depth, float ys) {",
      "   float u = 20.0 - depth / iso1.z;",
      "   float p = (c.x - iso0.x) * iso0.y;",
      "   float q = (ys < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "   float zl = (u * iso1.x - q) / (2.0 * iso1.x + iso1.y);",
      "   float sum = u - 2.0 * zl;",
      "   return vec3(floor(vec2(sum + p, sum - p) * 0.5) + 4.0, zl);",
      "}",
      // the vegetation mask at squareAt's result s: 1 = a plant on that level (bush, grass, flowers), 2 = a tree crown's
      // squares, 0 = none
      "int vegAt(vec3 s) {",
      "   ivec2 sq = ivec2(s.xy);",
      "   if (sq.x < 0 || sq.y < 0 || sq.x >= 16 || sq.y >= 16) return 0;",
      "   int bit = sq.y * 16 + sq.x;",
      "   uint b = 1u << uint(bit & 31);",
      "   if ((veg[clamp(int(floor(s.z + 0.05)), 0, 2) * 8 + (bit >> 5)] & b) != 0u) return 1;",
      "   return (veg[24 + (bit >> 5)] & b) != 0u ? 2 : 0;",
      "}",
      // a leaf: a tap on a plant's or a crown's square above that square's floor (the ground there is on the level's plane, a
      // whole zl); a plant's texel does not count these as occluders (aoPlantLeafOcclusion off), the ground, walls and objects it does
      "bool leafAt(vec2 c, float depth, float ys) {",
      "   vec3 s = squareAt(c, depth, ys);",
      "   return abs(s.z - floor(s.z + 0.5)) > 0.06 && vegAt(s) != 0;",
      "}",
      // the world position of a texel at this depth: x, y in squares from the chunk's corner, z in squares of height above the
      // texture's lowest level (squareAt without the rounding)
      "vec3 worldAt(vec2 c, float depth, float ys) {",
      "   float u = 20.0 - depth / iso1.z;",
      "   float p = (c.x - iso0.x) * iso0.y;",
      "   float q = (ys < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "   float zl = (u * iso1.x - q) / (2.0 * iso1.x + iso1.y);",
      "   float sum = u - 2.0 * zl;",
      "   return vec3((sum + p) * 0.5, (sum - p) * 0.5, zl * 2.4494897);",
      "}",
      // the length of the ray o + t r (t >= 0, r a unit vector) inside crown i (an ellipsoid)
      "float crownChord(int i, vec3 o, vec3 r) {",
      "   vec3 k = vec3(treeA[i].w, treeA[i].w, treeB[i].x);",
      "   vec3 oc = (o - treeA[i].xyz) / k, rd = r / k;",
      "   float a = dot(rd, rd), b = dot(oc, rd), cc = dot(oc, oc) - 1.0;",
      "   float disc = b * b - a * cc;",
      "   if (disc <= 0.0) return 0.0;",
      "   float sq = sqrt(disc);",
      "   return max(0.0, (-b + sq) / a - max(0.0, (-b - sq) / a));",
      "}",
      // the crown path of a ray through every tree in reach (the sun, the sky)
      "float crownPath(vec3 o, vec3 r) {",
      "   float len = 0.0;",
      "   int n = int(sunTree.z + 0.5);",
      "   for (int i = 0; i < 32; i++) {",
      "      if (i >= n) break;",
      "      len += crownChord(i, o, r) * treeL[i >> 2][i & 3];",
      "   }",
      "   return len;",
      "}",
      // sunShadowTreeCards: the sun's transmittance through the trees in reach. Each tree's silhouette on a card through its
      // foot turned to face the sun (the ray's crossing: how far along the card and how high), softened by the mip level of
      // the penumbra's width there; the tree the texel belongs to (own) and trees without a layer: the crown proxy's chord
      "float treeShade(vec3 P, int own) {",
      "   int n = int(sunTree.z + 0.5);",
      "   float wl = length(sunWorld.xy);",
      "   bool cards = sunTree.w > 0.0 && wl > 1e-3;",
      "   vec2 nd = cards ? sunWorld.xy / wl : vec2(1.0, 0.0);",
      "   vec2 ax = vec2(nd.y, -nd.x);", // the sprite's right (x - y grows) when the sun stands behind the camera
      "   float tanE = sunWorld.z / max(wl, 1e-3);",
      "   float path = 0.0;",
      "   float vis = 1.0;",
      "   for (int i = 0; i < 32; i++) {",
      "      if (i >= n) break;",
      "      float layer = treeC[i].w;",
      "      if (!cards || layer < 0.0 || i == own) { path += crownChord(i, P, sunWorld.xyz) * treeL[i >> 2][i & 3]; continue; }",
      "      float dist = dot(treeC[i].xy - P.xy, nd);", // along the ground towards the sun, to the card
      "      if (dist <= 0.02) continue;",
      "      float wc = farTree.x > 0.5 ? 1.0 - smoothstep(farTree.y, farTree.z, dist) : 1.0;", // past the cards' reach the far crowns cast
      "      if (wc <= 0.0) continue;",
      "      float s = dot(P.xy + nd * dist - treeC[i].xy, ax);",
      "      float h = P.z + dist * tanE - treeC[i].z;",
      "      vec4 D = treeD[i];",
      "      float u = 0.5 + s * D.x;",
      "      float v = D.y + h * D.z;",
      "      if (u <= 0.0 || u >= 1.0 || v <= 0.0 || v >= 1.0) continue;",
      "      float pen = 2.0 * (dist / wl) * sunPerp.w * D.x * " + TreeSilhouette.SIZE + ".0;", // the penumbra's width in layer texels
      "      vis *= 1.0 - wc * sunTree.w * textureLod(treeSil, vec3(u, v, layer), log2(max(pen, 1.0))).r;",
      "      if (vis < 0.01) break;",
      "   }",
      "   return vis * exp(-sunTree.x * path);",
      "}",
      // the tree whose card a texel shows (its trunk or crown, within the sprite's box), -1: none, and the texel's position on
      // that card. From the texel's screen position, not its depth: a tall tree near its chunk's near edge needs depths below
      // the texture's range, and GL clamps them (the upper crown baked flat at the nearest depth: its position read from
      // the depth slid along the view ray). The depth only has to match the card, or be clamped (0 in its own texture).
      // (slack: how far behind the card, in squares, a clamped texel may read; the march passes the fast depth, which cannot
      // tell a clamped texel, and a small slack: at worst a sample just behind a card is skipped, which casts nothing anyway)
      "int treeAtTexel(vec2 c, float depth, bool clamped, float slack, float ys, float kz, out vec3 P) {",
      "   int n = int(sunTree.z + 0.5);",
      "   float p = (c.x - iso0.x) * iso0.y;",
      "   float q = (ys < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "   for (int i = 0; i < 32; i++) {",
      "      if (i >= n) break;",
      "      float S = treeB[i].w;",
      "      float zl = (S * iso1.x - q) / iso1.y;",
      "      float z = zl * 2.4494897;",
      "      if (z < treeB[i].z - 0.3 || z > treeB[i].y + 0.6) continue;",
      "      if (abs(p - (treeA[i].x - treeA[i].y)) * 0.70710678 > treeA[i].w * 1.5 + 0.5) continue;",
      "      float de = (20.0 - (S + 2.0 * zl)) * iso1.z;",
      "      if (abs(depth - de) * kz > 0.8 && !(clamped && de < depth && (depth - de) * kz < slack)) continue;",
      "      P = vec3((S + p) * 0.5, (S - p) * 0.5, z);",
      "      return i;",
      "   }",
      "   return -1;",
      "}",
      // is the surface outdoors: its square, a quarter square off the surface along the normal (a wall belongs to the side it faces)
      // a wall face from the grid: 1 = the east face of a wall on the west edge of its square, 2 = the south face of a north-edge
      // wall, 0 none; P in squares from the chunk's corner, height in squares above the texture's lowest level (worldAt)
      "bool blockAt(int plane, ivec2 sq) {",
      "   sq += 4;",
      "   if (sq.x < 0 || sq.y < 0 || sq.x >= 16 || sq.y >= 16) return false;",
      "   int bit = sq.y * 16 + sq.x;",
      "   return ((blockm[plane * 8 + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;",
      "}",
      // aoJoinDepth: the top of the closed furniture standing on a square (squares of height above its level's floor), 0: none
      "float heightAt(int plane, ivec2 sq) {",
      "   sq += 4;",
      "   if (sq.x < 0 || sq.y < 0 || sq.x >= 16 || sq.y >= 16) return 0.0;",
      "   int k = plane * 256 + sq.y * 16 + sq.x;",
      "   return float((blockh[k >> 2] >> uint((k & 3) * 8)) & 255u) * (2.4494897 / 96.0);",
      "}",
      // aoJoinDepth: a texel whose point lies inside a closed furniture box (a run's sliver between two tiles: each sprite's
      // art reaches past its box, so the run's front in the depth is a sawtooth of box corners up to half a square deep; the
      // floor seen at the bottom of such a gap) takes the point where its line of sight leaves the run of boxes towards the
      // camera: the run's front or top. The boxes are the squares (closed furniture fills its square), up to their Surface.
      // Along a texel's line of sight x - y is fixed and x + y grows towards the camera, so the walk steps from square
      // boundary to square boundary until it reaches a square without furniture or the box's top
      "float joinLift(vec2 c, float d) {",
      "   if (d >= 0.99999) return d;",
      "   vec3 P = worldAt(c, d, geo.z);",
      "   int lj = clamp(int(floor(P.z / 2.4494897 + 0.02)), 0, 1);",
      "   float base = float(lj) * 2.4494897;",
      "   ivec2 sq = ivec2(floor(P.xy));",
      "   float h = heightAt(lj, sq);",
      "   if (h <= 0.0 || P.z - base >= h - 0.04) return d;",
      // only a run's gaps: the floor at a gap's bottom or a face on the line between two squares of the same height (a
      // fridge beside a counter is no run: its own faces, set into its square, stayed where they are)
      "   vec2 f = P.xy - vec2(sq);",
      "   float hw = heightAt(lj, sq - ivec2(1, 0)), he = heightAt(lj, sq + ivec2(1, 0)), hn = heightAt(lj, sq - ivec2(0, 1)), hs = heightAt(lj, sq + ivec2(0, 1));",
      "   bool sw = hw > 0.0 && abs(hw - h) < 0.15, se = he > 0.0 && abs(he - h) < 0.15, sn = hn > 0.0 && abs(hn - h) < 0.15, ss = hs > 0.0 && abs(hs - h) < 0.15;",
      "   bool gap = (f.x < 0.08 && sw) || (f.x > 0.92 && se) || (f.y < 0.08 && sn) || (f.y > 0.92 && ss);",
      "   if (!gap && !(P.z - base < 0.06 && (sw || se || sn || ss))) return d;",
      "   float p = (c.x - iso0.x) * iso0.y;",
      "   float q = (geo.z < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "   float s = P.x + P.y;",
      "   for (int i = 0; i < 8; i++) {",
      "      float fx = floor((s + p) * 0.5 + 1e-4), fy = floor((s - p) * 0.5 + 1e-4);",
      "      float sx = 2.0 * (fx + 1.0) - p, sy = 2.0 * (fy + 1.0) + p;",
      "      float st = ((base + h) / 2.4494897 * iso1.y + q) / iso1.x;", // where the line of sight reaches the top
      "      float s1 = min(sx, sy);",
      "      if (st <= s1) { s = st; break; }",
      "      s = s1;",
      "      float hx = heightAt(lj, sx < sy ? ivec2(int(fx) + 1, int(fy)) : ivec2(int(fx), int(fy) + 1));",
      "      if (hx <= 0.0 || (iso1.x * s - q) / iso1.y * 2.4494897 - base >= hx) break;", // out of the run, or over the next box
      "      h = hx;",
      "   }",
      "   float zl = (iso1.x * s - q) / iso1.y;",
      "   return min(d, (20.0 - s - 2.0 * zl) * iso1.z);",
      "}",
      // the pre-pass: one texel of the lifted context per fragment (joinR.y texels before the texture's corner)
      "void joinMain() {",
      "   vec2 c = floor(gl_FragCoord.xy) - joinR.y + 0.5;",
      "   result = vec4(joinLift(c, tapDepth(c)), joinLift(c, depthAt(c)), 0.0, 1.0);",
      "}",
      "bool wallBit(int plane, ivec2 sq) {",
      "   sq += 4;",
      "   if (sq.x < 0 || sq.y < 0 || sq.x >= 16 || sq.y >= 16) return false;",
      "   int bit = sq.y * 16 + sq.x;",
      "   return ((wallm[plane * 8 + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;",
      "}",
      // floorLike: the depth's normal snapped to a floor. A wall texel is any other texel on a wall's edge line of its level (down
      // to the level line: an upper storey's wall base sits on it). A floor texel just above the level line and within a
      // third of a square inside a wall of the level below is the upper floor's slab edge showing over that wall (an indoor
      // square: no sun term, a light seam between the storeys): it takes the wall's face. out: the square the face looks
      // into is outdoors
      "int wallFaceAt(vec3 P, bool floorLike, out bool outdoor) {",
      "   outdoor = true;",
      "   float lz = P.z / 2.4494897;",
      // a texture's bottom rows reach a little under its lowest level (depth rounding, a wall base or ledge sprite overlapping
      // the level line): they belong to level 0; where two textures of a tall wall meet, that line is the storey seam
      "   int lvl = lz > -0.15 && lz < 0.0 ? 0 : int(floor(lz + 0.02));",
      "   float line = floor(lz + 0.5);",
      "   bool near = abs(lz - line) < 0.1 && line >= 0.0 && line <= 2.0;", // the texture's top line (2) included
      "   if (!near && (lvl < 0 || lvl > 1)) return 0;",
      "   float fx = P.x - floor(P.x + 0.5), fy = P.y - floor(P.y + 0.5);",
      "   ivec2 qe = ivec2(int(floor(P.x + 0.5)), int(floor(P.y))), qs = ivec2(int(floor(P.x)), int(floor(P.y + 0.5)));",
      "   int le = lvl, ls = lvl;",
      "   bool ew, sw;",
      // the storey line: a slab edge (just inside the wall) or a ledge / trim (sticking out of it, its top snapped to a floor or
      // not) within 0.4 of a square of a wall edge, within 0.1 of a level line: the wall's face (else a lit seam between the
      // storeys: the texel missed the wall test and the roof test took it)
      "   if (near) {",
      "      int L0 = int(line) - 1, L1 = int(line);", // the wall below the line (none under the texture's own bottom), above it
      "      bool e0 = abs(fx) < 0.4 && L0 >= 0 && wallBit(L0, qe), e1 = abs(fx) < 0.4 && L1 <= 1 && wallBit(L1, qe);",
      "      bool s0 = abs(fy) < 0.4 && L0 >= 0 && wallBit(2 + L0, qs), s1 = abs(fy) < 0.4 && L1 <= 1 && wallBit(2 + L1, qs);",
      "      ew = e0 || e1; sw = s0 || s1;",
      "      le = e0 ? L0 : L1; ls = s0 ? L0 : L1;",
      "   } else if (floorLike) {",
      "      ew = false; sw = false;",
      "   } else {",
      "      ew = fx > -0.06 && fx < 0.3 && wallBit(lvl, qe);",
      "      sw = fy > -0.06 && fy < 0.3 && wallBit(2 + lvl, qs);",
      "   }",
      "   int face = ew && sw ? (abs(fx) <= abs(fy) ? 1 : 2) : ew ? 1 : sw ? 2 : 0;",
      "   if (face != 0) {",
      "      ivec2 e = (face == 1 ? qe : qs) + 4;",
      "      int L = face == 1 ? le : ls;",
      "      int bit = e.y * 16 + e.x;",
      "      outdoor = e.x < 0 || e.y < 0 || e.x >= 16 || e.y >= 16 || ((ext[L * 8 + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;",
      "   }",
      "   return face;",
      "}",
      // a texel whose depth is clamped (0: a tall sprite, e.g. the Rosewood church's multi-storey walls, reaching above the
      // texture's two levels in front of its depth range) has neither a normal nor a position; on a wall plane the screen
      // alone gives them: at x = X0 the column (p = x - y) gives y, the row (q = (x + y) A - z B) the height. Candidates are
      // the grid's walls (a W wall: its east face; an N wall: its south face) whose solution lies in front of the depth
      // range (the clamp itself says so) and above the wall's own level; the nearest one wins. 1 = east face, 2 = south
      // face, 0 = none; P the world position, outdoor whether the square it faces is
      "int clampedWall(vec2 c, float ys, out vec3 Pw, out bool outdoor) {",
      "   float p = (c.x - iso0.x) * iso0.y;",
      "   float q = (ys < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "   float A = iso1.x, B = iso1.y;",
      "   int best = 0; float bestU = -1e9;",
      "   Pw = vec3(0.0); outdoor = true;",
      "   for (int k = -4; k < 12; k++) {",
      "      float K = float(k);",
      "      for (int face = 1; face <= 2; face++) {",
      "         float sum = face == 1 ? 2.0 * K - p : 2.0 * K + p;",
      "         float zl = (sum * A - q) / B;",
      "         float u = sum + 2.0 * zl;",
      "         if (u < 19.5 || u <= bestU) continue;",
      "         float x = face == 1 ? K : 0.5 * (sum + p), y = face == 1 ? 0.5 * (sum - p) : K;",
      "         ivec2 sq = face == 1 ? ivec2(k, int(floor(y))) : ivec2(int(floor(x)), k);",
      "         for (int L = 1; L >= 0; L--) {",
      "            if (zl < float(L) + 0.04 || zl > float(L) + 4.0 || !wallBit((face - 1) * 2 + L, sq)) continue;",
      "            best = face; bestU = u; Pw = vec3(x, y, zl * 2.4494897);",
      "            ivec2 e = sq + 4;",
      "            int bit = e.y * 16 + e.x;",
      "            outdoor = e.x < 0 || e.y < 0 || e.x >= 16 || e.y >= 16 || ((ext[L * 8 + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;",
      "            break;",
      "         }",
      "      }",
      "   }",
      "   return best;",
      "}",
      // wall: the texel is on a wall face of the grid (wallFaceAt): never a roof (the roof test's 3 x 3 columns reach the
      // squares beside a building, and took the upper half of every wall under an eave for roof: no sun term, lit)
      "int exteriorKind(vec2 c, float d, vec3 N, float ppu, float kz, float ys, bool wall) {", // 0 indoors, 1 outdoors, 2 a roof (sunlit, no sun term)
      "   vec3 s = squareAt(c + vec2(N.x, ys * N.y) * 0.25 * ppu, d + N.z * 0.25 / kz, ys);",
      "   ivec2 sq = ivec2(s.xy);",
      "   if (sq.x < 0 || sq.y < 0 || sq.x >= 16 || sq.y >= 16) return 1;",
      "   int bit = sq.y * 16 + sq.x;",
      "   int lvl = clamp(int(floor(s.z + 0.05)), 0, 1);",
      "   vec3 s0 = squareAt(c, d, ys);", // the roof test on the pixel's own column and the 8 around it (the stepped roof depth reconstructs loosely)
      // sunFurnitureLevel: a wall cabinet's top 4 cm under the ceiling (and the face under its edge, a quarter square off it)
      // rounded up to the level above, outdoors over a single-storey room: the cabinet's front corner took a sun shadow
      // (kitchen, 2026-10-31). A texel below the level line on, or just inside, a square whose lower level holds furniture
      // belongs to that level
      "   if (lvl == 1 && s0.z < 1.0 && (devK & (16384 | 64)) == (16384 | 64)) {",
      "      vec3 si = squareAt(c - vec2(N.x, ys * N.y) * 0.25 * ppu, d - N.z * 0.25 / kz, ys);",
      "      ivec2 a0 = ivec2(s0.xy) - 4, a1 = ivec2(si.xy) - 4;",
      "      if (blockAt(0, a0) || blockAt(2, a0) || blockAt(0, a1) || blockAt(2, a1)) lvl = 0;",
      "   }",
      "   for (int ry = wall ? 2 : -1; ry <= 1; ry++) {",
      "      for (int rx = -1; rx <= 1; rx++) {",
      "         ivec2 q0 = ivec2(s0.xy) + ivec2(rx, ry);",
      "         if (q0.x < 0 || q0.y < 0 || q0.x >= 16 || q0.y >= 16) continue;",
      "         int b0 = q0.y * 16 + q0.x;",
      "         if (((ext[16 + (b0 >> 5)] >> uint(b0 & 31)) & 1u) != 0u && s0.z > 0.5) return 2;",
      "      }",
      "   }",
      "   return ((ext[lvl * 8 + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u ? 1 : 0;",
      "}",
      // aoRoofSkip: a roof tile's texel: its own column has a roof tile on the texel's own level (the 3 x 3 of exteriorKind took
      // a cut-open bathroom beside a hidden roof square for roof), not a floor (a real floor sits at a whole level; a roof's
      // stepped depth snaps its treads to floor planes between the levels)
      "bool roofTexel(vec2 c, float d, float ys, bool floorLike) {",
      "   vec3 s0 = squareAt(c, d, ys);",
      "   if (floorLike && abs(s0.z - floor(s0.z + 0.5)) < 0.05) return false;",
      "   int lvl = clamp(int(floor(s0.z + 0.05)), 0, 1);",
      "   ivec2 q0 = ivec2(s0.xy);",
      "   if (q0.x < 0 || q0.y < 0 || q0.x >= 16 || q0.y >= 16) return false;",
      "   int b0 = q0.y * 16 + q0.x;",
      "   return ((roofLv[lvl * 8 + (b0 >> 5)] >> uint(b0 & 31)) & 1u) != 0u;",
      "}",
      "bool exteriorAt(vec2 c, float d, vec3 N, float ppu, float kz, float ys) {",
      "   return exteriorKind(c, d, N, ppu, kz, ys, false) == 1;",
      "}",
      "uint popc(uint v) {",
      "   v = v - ((v >> 1u) & 0x55555555u);",
      "   v = (v & 0x33333333u) + ((v >> 2u) & 0x33333333u);",
      "   return (((v + (v >> 4u)) & 0x0F0F0F0Fu) * 0x01010101u) >> 24u;",
      "}",
      "uint sectors(float u0, float u1) {",
      "   uint b0 = uint(clamp(floor(u0 + 0.35), 0.0, 32.0));",
      "   uint b1 = uint(clamp(ceil(u1 - 0.35), 0.0, 32.0));",
      "   if (b1 <= b0) return 0u;",
      "   uint hi = b1 >= 32u ? 0xFFFFFFFFu : ((1u << b1) - 1u);",
      "   return hi & ~((1u << b0) - 1u);",
      "}",
      "float sectorOf(vec2 v, float cn, float sn) {",
      "   v = normalize(v);",
      "   float s = v.y * cn - v.x * sn;",
      "   if (v.x * cn + v.y * sn < 0.0) s = v.y >= 0.0 ? 1.0 : -1.0;",
      "   return (s + 1.0) * 16.0;",
      "}",
      // sine of the angle from the sun (in the slice) to v, mapped onto the 32 sectors of the sun's disk; behind: off the disk
      "float sunSector(vec2 v, vec2 ls, float sinA) {",
      "   v = normalize(v);",
      "   float s = ls.x * v.y - ls.y * v.x;",
      "   if (dot(ls, v) < 0.0) s = s >= 0.0 ? 1.0 : -1.0;",
      "   return (clamp(s / sinA, -1.0, 1.0) + 1.0) * 16.0;",
      "}",
      // the share of the sun's disk this surface sees: one slice through the sun and the view direction (the sun lies in it),
      // leaning across the disk by this texel's Bayer rank (the 4x4 box averages the 16), casters as depth intervals
      // [front, front + thickness] whose angles cover sectors of the disk (visibility bitmask), attached shadow from the normal
      // (facing only on the floor / wall planes: sprites' painted depth gives noisy normals; an object ignores casters closer
      // than a third of a square: a bush or a crown does not shadow itself, its neighbours do; roofs are out, see exteriorMask)
      // a tree's own texel (sunShadowTrees): the samples inside a crown (a tree's card at that point of the march, the sun ray
      // within the crown's half depth of it) add the path length through foliage to an optical depth instead of blocking
      // sectors: the lower crown and the trunk in the crown's shade, the sunward rim lit, gaps in the leaves let light through
      "float sunVisibility(vec2 c, float d, vec3 N, bool plane, vec3 P, float bayer, float jitter, float ppu, float kz, float ys, int own) {",
      "   float tanA = sunPerp.w;",
      "   float lat = ((bayer + 0.5) / 8.0 - 1.0) * tanA;",
      "   vec3 L = normalize(sunDir.xyz + sunPerp.xyz * lat);",
      "   float facing = plane ? smoothstep(0.0, 0.25, dot(N, L)) : 1.0;",
      "   float near2 = plane ? 0.0 : 0.11;",
      "   if (mode.y > 2.5 && mode.y < 7.5) return facing;",
      "   if (facing <= 0.0) return 0.0;",
      "   float lxy = length(L.xy);",
      "   if (lxy < 1e-3) return facing;",
      "   vec2 D = L.xy / lxy;",
      "   vec2 tdir = vec2(D.x, ys * D.y);",
      "   vec2 ls = vec2(lxy, -L.z);", // the sun in the slice: (along D, towards the camera)
      "   float sinA = tanA / sqrt(1.0 + tanA * tanA);",
      "   float lenPx = sunPar.x * lxy;",
      "   float steps = sunPar.z;",
      "   uint mask = 0u;",
      "   bool trees = sunTree.z > 0.5;",
      "   for (int j = 0; j < 32; j++) {",
      "      if (float(j) >= steps) break;",
      "      float f = (float(j) + jitter) / steps;",
      "      float tf = pow(f, 1.6);",
      // a capped march (farPar.w < 0): its last 40 % drops samples more and more (dithered per texel, the 4x4 box smooths
      // it) while the far field takes over the same stretch
      "      if (farPar.x > 0.5 && farPar.w < 0.0 && tf > 0.6 && fract(sin(dot(c, vec2(12.9898, 78.233)) + float(j) * 1.618) * 43758.5453) > 1.0 - smoothstep(0.6, 1.0, tf)) continue;",
      "      float rpx = max((float(j) + 1.0) * geo.x * 0.75, tf * lenPx);",
      "      vec2 sp = c + tdir * rpx;",
      "      float sd = depthAt(sp);",
      "      if (sd >= 0.99999) continue;",
      "      vec2 o = (floor(sp) + 0.5 - c) / ppu;",
      "      vec3 dF = vec3(o.x, ys * o.y, (sd - d) * kz);",
      "      if (dot(dF, N) < 0.06 || dot(dF, dF) < near2) continue;", // on or under the surface's own plane (tile edge rows, the neighbour overlap)
      // a tree's card is not a caster: its crown proxy is (below); the flat card threw a line of shadow, or none, as the sun
      // turned along it
      "      vec3 Ps;",
      "#ifndef TREE_NO_SKIP",
      "      if (trees && treeAtTexel(sp, sd, true, 6.0, ys, kz, Ps) >= 0) continue;",
      "#endif",
      "      vec2 fv = vec2(dot(dF.xy, D), -dF.z);",
      "      float uF = sunSector(fv, ls, sinA);",
      "      float uB = sunSector(fv - vec2(0.0, sunPar.y), ls, sinA);",
      "      mask |= sectors(min(uF, uB), max(uF, uB));",
      "      if (mask == 0xFFFFFFFFu) break;",
      "   }",
      // the crowns in reach (the texel's own included: from inside it, the way out towards the sun): foliage the sun crosses
      "#ifdef TREE_NO_SUNPATH",
      "   float crowns = 1.0;",
      "#else",
      "   float crowns = trees && sunTree.x > 0.0 ? treeShade(P, own) : 1.0;",
      "#endif",
      // the far field: past the near march, the ray over the columns' tops (a heightfield), a penumbra growing with the distance
      "   float farVis = 1.0;",
      "   if (farPar.x > 0.5) {",
      "      float wl = length(sunWorld.xy);",
      "      if (wl > 1e-3) {",
      "         vec2 dw = sunWorld.xy / wl;",
      "         float tanE = sunWorld.z / wl;",
      "         float occ = 0.0;",
      // a wall texel's own building is behind it: taps less than half a square in front of its wall line (the side taps
      // and the bilinear blend with the columns behind it) read the building's roof and shaded its own sunlit face, most
      // on recessed windows (a band under each storey seam, streaks down the windows: pxw-*)
      "         vec2 nw = !plane ? vec2(0.0) : dot(N, vec3(0.7071068, -0.3535534, -0.6123724)) > 0.99 ? vec2(1.0, 0.0)",
      "            : dot(N, vec3(-0.7071068, -0.3535534, -0.6123724)) > 0.99 ? vec2(0.0, 1.0) : vec2(0.0);",
      "         float line = dot(floor(P.xy + 0.5), nw);",
      // steps of 0.75 square growing with the distance (the penumbra widens with it); the last quarter of the reach fades
      // (a shadow longer than the reach ends softly instead of on a line)
      // inside the near range (t < farPar.y) only what stands above the texture's two levels (4.9 squares) counts: the near
      // march sees the rest in the depth, and the upper storeys of a tall building are in the level pair above
      "         float t = 0.0;",
      // sunShadowFarTrees: crowns (G) past the cards' reach (farTree.y..z fading in) as a soft medium: their optical depth
      // along the ray (farTree.w per square), a crown from 0.3 of the tree's top up
      "         float tau = 0.0;",
      "         for (int i = 0; i < 64; i++) {",
      "            float dt = 0.5 * (1.0 + float(i) / 12.0) * (i == 0 ? jitter + 0.5 : 1.0);",
      "            t += dt;",
      "            if (t > farPar.z && t > farPar.y) break;",
      "            vec2 q = P.xy + dw * t;",
      // three taps across the ray (the columns have hard sides: one tap drew their squares as a sawtooth along the shadow's
      // edge), half a square apart or the sun disk's width at that distance
      "            vec2 side = vec2(-dw.y, dw.x) * max(0.5, t * sunPerp.w);",
      "            float ray = P.z + t * tanE;",
      "            float pen = 0.3 + t * sunPerp.w;",
      "            float fade = 1.0 - smoothstep(0.75 * abs(farPar.w), abs(farPar.w), t);",
      "            float tail = farPar.w < 0.0 ? (t < farPar.y ? smoothstep(0.6 * farPar.y, farPar.y, t) : 1.0) : 0.0;", // the near march's faded stretch and past it
      "            float o = 0.0;",
      "            float oc = 0.0;",
      "            float ob = 0.0;",
      "            for (int k = -1; k <= 1; k++) {",
      "               vec2 qk = q + side * float(k);",
      "               if (nw.x + nw.y > 0.5 && dot(qk, nw) - line < 0.5) continue;",
      "               vec4 hv = texture(farH, (qk + " + FAR_MARGIN + ".0) / " + FAR_SIDE + ".0) * vec4(vec3(255.0 * 0.25 * 2.4494897), 1.0);",
      "               o += smoothstep(-pen, pen, hv.x - ray) * (k == 0 ? 0.5 : 0.25);",
      "               if (hv.y > 0.0) oc += smoothstep(-pen, pen, hv.y - ray) * smoothstep(-pen, pen, ray - 0.3 * hv.y) * hv.a * (k == 0 ? 0.5 : 0.25);",
      "               if (hv.z > 0.0) ob += smoothstep(-pen, pen, hv.z - ray) * (k == 0 ? 0.5 : 0.25);",
      "            }",
      "            if (farTree.x > 0.5 && t > farPar.y) tau += farTree.w * dt * oc * fade * smoothstep(farTree.y, farTree.z, t);",
      "            if (t < farPar.y) o *= max(smoothstep(4.9 - pen, 4.9 + pen, ray), tail);",
      "            tau += 2.5 * dt * ob * fade * tail;", // bushes: a dense low medium, only where the near march no longer sees them
      "            occ = max(occ, fade * o);",
      "            if (occ > 0.99 || tau > 5.0) break;",
      "         }",
      "         farVis = (1.0 - occ) * exp(-tau);",
      "      }",
      "   }",
      "   if (mode.y > 7.5 && mode.y < 8.5) return farVis;", // dev view 8: the far field alone
      "   return facing * (1.0 - float(popc(mask)) / 32.0) * crowns * farVis;",
      "}",
      "void main() {",
      "#ifdef JOIN_PASS",
      "   joinMain();",
      "   return;",
      "#endif",
      "   ivec2 t = ivec2(gl_FragCoord.xy);",
      "   vec2 c = floor((vec2(t) + 0.5) * geo.x) + 0.5;", // the texture texel under this AO texel's centre
      "   if (c.x >= rect[0].z || c.y >= rect[0].w || texelFetch(Src0, ivec2(c), 0).r >= 0.99999) {",
      "      result = vec4(1.0, 1.0, -1.0, 1.0);",
      "      return;",
      "   }",
      "   float kz = params.z;",
      "   float ppu = geo.y;",
      "   float ys = geo.z;",
      "   float d = depthAtJ(c);",
      "   float dl = depthAtJ(c - vec2(2.0, 0.0));",
      "   float dr = depthAtJ(c + vec2(2.0, 0.0));",
      "   float dd = depthAtJ(c - vec2(0.0, 2.0));",
      "   float du = depthAtJ(c + vec2(0.0, 2.0));",
      "   if (d > du && d > dd && (d - 0.5 * (du + dd)) * kz < 0.05) d = 0.5 * (du + dd);",
      "   if (d > dl && d > dr && (d - 0.5 * (dl + dr)) * kz < 0.05) d = 0.5 * (dl + dr);",
      "#ifdef AO_PASS",
      "   bool sunHere = false;", // the variant compiled without the sun code (computes with no sun: its registers)
      "#else",
      "   bool sunHere = sunDir.w > 0.0;",
      "#endif",
      "   if (mode.x < 0.5 && !sunHere) { result = vec4(1.0, d, -1.0, 1.0); return; }",
      "   float zx = 0.5 * (abs(dr - d) < abs(d - dl) ? dr - d : d - dl);",
      "   float zy = 0.5 * (abs(du - d) < abs(d - dd) ? du - d : d - dd);",
      "   vec3 N = normalize(vec3(zx * kz * ppu, ys * zy * kz * ppu, -1.0));",
      "   const vec3 NG = vec3(0.0, 0.8660254, -0.5);",
      "   const vec3 NE = vec3(0.7071068, -0.3535534, -0.6123724);",
      "   const vec3 NS = vec3(-0.7071068, -0.3535534, -0.6123724);",
      "   float g = dot(N, NG), e = dot(N, NE), so = dot(N, NS);",
      "   if ((devK & 32) != 0 && !(g > 0.94 || e > 0.94 || so > 0.94)) {", // aoWideNormals: 4-texel differences where the 2-texel normal snaps to no plane (DEPTH16 rounding stripes on walls and fronts)
      "      float dl4 = depthAtJ(c - vec2(4.0, 0.0)), dr4 = depthAtJ(c + vec2(4.0, 0.0)), dd4 = depthAtJ(c - vec2(0.0, 4.0)), du4 = depthAtJ(c + vec2(0.0, 4.0));",
      "      float zx4 = 0.25 * (abs(dr4 - d) < abs(d - dl4) ? dr4 - d : d - dl4);",
      "      float zy4 = 0.25 * (abs(du4 - d) < abs(d - dd4) ? du4 - d : d - dd4);",
      "      vec3 N4 = normalize(vec3(zx4 * kz * ppu, ys * zy4 * kz * ppu, -1.0));",
      "      float g4 = dot(N4, NG), e4 = dot(N4, NE), s4 = dot(N4, NS);",
      "      if (g4 > 0.94 || e4 > 0.94 || s4 > 0.94) { N = N4; g = g4; e = e4; so = s4; }",
      "   }",
      // aoJoinFaces: every furniture sprite's depth is a box of its square and a run's art reaches past its neighbour's box, so
      // the depth of a counter run is a row of box corners (each tile's front half one face, half the other); a face between
      // two squares that both hold furniture is inside the run: the texel is moved onto the run's front plane along its view
      // ray (an S face at y = Y between furniture north and south: the E face x = floor(x) + 1; an E face: the S face
      // y = floor(y) + 1), unless furniture stands in front of that plane too
      "   if ((devK & 64) != 0 && (so > 0.94 || e > 0.94)) {",
      "      vec3 Pj = worldAt(c, d, ys);",
      "      int lj = clamp(int(floor(Pj.z / 2.4494897 + 0.02)), 0, 1);",
      "      lj += Pj.z - float(lj) * 2.4494897 > 1.3 ? 2 : 0;", // above a counter's top: the wall cabinets' plane
      "      float pj = (c.x - iso0.x) * iso0.y;",
      "      float qj = (ys < 0.0 ? c.y : rect[0].w - c.y) / iso0.z - iso0.w;",
      "      if (so > 0.94) {",
      "         float Y = floor(Pj.y + 0.5), X = floor(Pj.x);",
      "         if (abs(Pj.y - Y) < 0.08 && blockAt(lj, ivec2(int(X), int(Y))) && blockAt(lj, ivec2(int(X), int(Y) - 1))) {",
      "            float K = X + 1.0, yy = K - pj, sum = K + yy, zl = (iso1.x * sum - qj) / iso1.y;",
      "            if (!blockAt(lj, ivec2(int(K), int(floor(yy))))) { d = (20.0 - sum - 2.0 * zl) * iso1.z; e = 1.0; so = 0.0; g = 0.0; }",
      "         }",
      "      } else {",
      "         float X = floor(Pj.x + 0.5), Y = floor(Pj.y);",
      "         if (abs(Pj.x - X) < 0.08 && blockAt(lj, ivec2(int(X), int(Y))) && blockAt(lj, ivec2(int(X) - 1, int(Y)))) {",
      "            float K = Y + 1.0, xx = K + pj, sum = xx + K, zl = (iso1.x * sum - qj) / iso1.y;",
      "            if (!blockAt(lj, ivec2(int(floor(xx)), int(K)))) { d = (20.0 - sum - 2.0 * zl) * iso1.z; e = 0.0; so = 1.0; g = 0.0; }",
      "         }",
      "      }",
      "   }",
      // a baked tree is a camera-facing card whose depth steps once per texel row (DEPTH16): its reconstructed normals are
      // noise (the sun term came out in stripes); take the card's own normal, horizontal towards the camera
      // (not the floors and walls in the crown's squares: a card's depth gets nearer upwards, a floor's farther, so a card
      // never reads as one of the three planes, quantised or not)
      "   vec3 P = worldAt(c, d, ys);",
      "   float d0 = texelFetch(Src0, ivec2(c), 0).r;",
      "   vec3 Pt;",
      "#ifdef TREE_NO_CLASS",
      "   int ownTree = -1;",
      "#else",
      "   int ownTree = sunTree.z > 0.5 && !(g > 0.94 || e > 0.94 || so > 0.94) ? treeAtTexel(c, d0, d0 < 1e-6, 100.0, ys, kz, Pt) : -1;",
      "#endif",
      "   bool tree = ownTree >= 0;",
      "   if (tree) P = Pt;",
      "   bool plane = !tree && (g > 0.94 || e > 0.94 || so > 0.94);",
      "   if (tree) N = vec3(0.0, -0.5, -0.8660254);",
      "   else if (g > 0.94) N = NG; else if (e > 0.94) N = NE; else if (so > 0.94) N = NS;",
      "   float bayer = BAYER[(t.x & 3) + 4 * (t.y & 3)];",
      "   float jitter = fract(bayer * 0.618034 + 0.5 * float((t.x ^ t.y) & 1));",
      "   int vk = !tree && !plane && iso1.w > 0.5 ? vegAt(squareAt(c, d0, ys)) : 0;", // a plant (1) or a crown square (2)
      "   float sk = tree || vk == 2 ? strength.w : g > 0.94 ? strength.x : (e > 0.94 || so > 0.94 ? strength.y : (vk == 1 ? plantPar.x : strength.z));", // trees, floors, walls, plants, the rest
      "   bool leaves = vk == 1 && plantPar.y > 0.5;", // skip the leaf taps
      "   const vec3 V = vec3(0.0, 0.0, -1.0);",
      "   float radiusPx = params.x;",
      "   float thickness = params.y;",
      "   float radius = params.w;",
      "   float vis = 0.0;",
      "   float wsum = 0.0;",
      // (a tree's texel: its sky occlusion is the crown proxy's below; the horizon over a flat card only saw its own leaves)
      // aoRoofSkip: no horizon on a roof's tiles, treads and risers (the staircase depth shaded every step's riser, and
      // aoEdgeShade spread it 2-4 texels onto the row above: dark bands across a roof)
      "   bool roofAo = mode.w > 0.5 && !tree && roofTexel(c, d, ys, g > 0.94);",
      "   for (int i = 0; i < (mode.x > 0.5 && !tree && !roofAo ? 2 : 0); i++) {",
      "      float phi = (float(i) + bayer / 16.0) * HALF_PI;",
      "      vec2 dir = vec2(cos(phi), sin(phi));", // in texels
      "      vec3 D = normalize(vec3(dir.x, ys * dir.y, 0.0));", // in view space
      "      vec3 axis = vec3(-D.y, D.x, 0.0);",
      "      vec3 pn = N - axis * dot(N, axis);",
      "      float pnl = length(pn);",
      "      if (pnl < 1e-4) continue;",
      "      float cn = dot(pn, V) / pnl;",
      "      float sn = dot(pn, D) / pnl;",
      "      uint mask = 0u;",
      "      for (int side = 0; side < 2; side++) {",
      "         float sgn = side == 0 ? 1.0 : -1.0;",
      "         for (int j = 0; j < 4; j++) {",
      "            float f = (float(j) + jitter) / 4.0;",
      "            float rpx = max((float(j) + 1.0) * geo.x, f * f * radiusPx);",
      "            vec2 sp = c + dir * sgn * rpx;",
      "            float sd = tapDepthJ(sp);",
      "            if (sd >= 0.99999) continue;",
      "            if (leaves && leafAt(sp, sd, ys)) continue;",
      "            vec2 o = (floor(sp) + 0.5 - c) / ppu;",
      "            vec3 dF = vec3(o.x, ys * o.y, (sd - d) * kz);",
      "            if (dot(dF, dF) > radius * radius) continue;",
      "            float hN = dot(dF, N);",
      "            if (hN < 0.04 + ((devK & 16) != 0 ? 0.3 * length(dF - N * hN) : 0.0)) continue;", // dev variant 16: an angle bias (~17 degrees)
      // aoFalloff: the occluder sinks towards the plane over the outer 60 % of the radius (a step's occlusion fades out instead
      // of ending on a line at the radius)
      "            if ((devK & 128) != 0) dF -= N * (hN * smoothstep(0.4 * radius, radius, sqrt(dot(dF, dF))));",
      "            vec2 fv = vec2(-dF.z, dot(dF.xy, D.xy));",
      "            float uF = sectorOf(fv, cn, sn);",
      // a sample far nearer the camera than it is beside the texel (a stool's seat half a square before the counter it stands
      // at: nearer by ~10x its offset) is a thing in front, not a surface meeting this one (a corner's: at most ~1.7x): its
      // slab thinned towards a fifth, or the assumed 0.6-square depth behind every sprite reached the surface behind it and
      // drew the thing's outline on it as a dark halo with a light rim (bar stools, 2026-10-31)
      "#ifdef AO_NO_FRONT_THIN",
      "            float tk = thickness;", // aoFrontThin=false
      "#else",
      "            float tk = thickness * clamp(2.75 - fv.x / max(abs(fv.y), 1e-3), 0.2, 1.0);",
      "#endif",
      "            float uB = sectorOf(fv - vec2(tk, 0.0), cn, sn);",
      "            mask |= sectors(min(uF, uB), max(uF, uB));",
      "         }",
      "      }",
      "      vis += (1.0 - float(popc(mask)) / 32.0) * pnl;",
      "      wsum += pnl;",
      "   }",
      "   float ao = clamp(1.0 - (1.0 - (wsum > 0.0 ? vis / wsum : 1.0)) * sk, 0.0, 1.0);",
      "   if (mode.w > 1.5) ao = roofAo ? 0.25 : 1.0;",
      "   if ((devK & 2) != 0) ao = tree ? 0.05 : g > 0.94 ? 0.95 : e > 0.94 ? 0.7 : so > 0.94 ? 0.45 : vk == 1 ? 0.1 : 0.25;", // dev class view: floor, E wall, S wall, object, plant
      "   if ((devK & 8) != 0) ao = clamp(0.5 + 0.5 * (e - so), 0.0, 1.0);", // dev facing view
      "   if ((devK & 4) != 0) ao = 1.0;", // dev: AO off // dev (devAoRoofView): the texels taken for roof dark
      // the sky the crowns hide (aoTreeCanopyPct): straight up from the texel through every crown in reach; a tree's trunk and
      // lower crown under its own, the ground under a tree (the horizon kernel skips a card's own plane and sees no volume)
      // (at most half the sky: light still comes in under and between the crowns); shade the vegetation casts, so the
      // vegetation strength wherever it lands (the floor strength made the ground's dark oval under a tree unremovable
      // without losing every floor's AO, player report 2026-09-26)
      "#ifndef TREE_NO_SKY",
      // with the sun's shadow cast by the tree's silhouette (sunShadowTreeCards) the sky term fades with the sun's strength: in
      // full sun the oval straight under every tree read as a second shadow at its foot beside the real one (2026-09-27):
      // overcast, at dusk and at night (no sun term) it is whole again
      "#ifdef AO_PASS",
      "   float canopyK = 1.0;",
      "#else",
      "   float canopyK = sunDir.w > 0.0 && mode.z > 0.5 ? clamp(1.0 - 2.0 * sunDir.w, 0.1, 1.0) : 1.0;",
      "#endif",
      "   if (sunTree.y > 0.0 && sunTree.z > 0.5 && mode.x > 0.5) ao *= 1.0 - 0.5 * canopyK * strength.w * (1.0 - exp(-sunTree.y * crownPath(P, vec3(0.0, 0.0, 1.0))));",
      "#endif",
      "   float sun = -1.0;", // -1: no sun term at this texel
      "   float lit = -1.0;", // the sun's visibility for the cloud shadows: -1 indoors / no sun term, a roof 1
      "#ifndef AO_PASS",
      "   if (sunHere) {",
      "      sun = 1.0;",
      // walls from the grid (wallFaceAt): the exact normal of the face, whatever the depth's own normal snapped to
      "      vec3 Ns = N; bool planeS = plane;",
      "      int cw = 0; vec3 Pc; bool cOut = true;",
      "      if (!tree && d0 < 1e-6) cw = clampedWall(c, ys, Pc, cOut);",
      "      if (cw != 0) { Ns = cw == 1 ? NE : NS; planeS = true; }",
      "      int wf = 0; bool wOut = true;",
      "      if (cw == 0 && !tree) { wf = wallFaceAt(P, g > 0.94, wOut); if (wf == 1) { Ns = NE; planeS = true; } else if (wf == 2) { Ns = NS; planeS = true; } }",
      "      int kind = cw != 0 ? (cOut ? 1 : 0) : wf != 0 && sunPar.w > 0.5 ? (wOut ? 1 : 0) : sunPar.w < 0.5 ? 1 : exteriorKind(c, d, Ns, ppu, kz, ys, false);",
      "      if (mode.y > 1.5 && mode.y < 2.5) sun = kind == 1 ? 1.0 : 0.3;",
      // dev view 4 (devSunView=4, with devAoView=1): which branch: indoors 0, roof 0.2, clamped wall 0.4, grid wall 0.6,
      // depth-snapped plane 0.8, unsnapped 1.0 (x 0.5 + 0.5 facing on the outdoor ones)
      // dev views 5 / 6 / 7: the reconstructed height (levels / 2), x - round(x) + 0.5, y - round(y) + 0.5
      // dev view 8: the far field (sunShadowFar) alone
      "      else if (mode.y > 4.5 && mode.y < 7.5) { sun = mode.y < 5.5 ? clamp(P.z / 2.4494897 * 0.5, 0.0, 1.0) : mode.y < 6.5 ? clamp(P.x - floor(P.x + 0.5) + 0.5, 0.0, 1.0) : clamp(P.y - floor(P.y + 0.5) + 0.5, 0.0, 1.0); }",
      // dev views 9 / 10: the texel's place in its chunk, x / 8 and y / 8 (harness/shadow-seams.py finds the chunk seams with
      // them); 11: the sun's visibility alone, whatever the strength (1 lit, 0 in full shadow; indoors and walls 1)
      "      else if (mode.y > 8.5 && mode.y < 10.5) { sun = clamp((mode.y < 9.5 ? P.x : P.y) / 8.0, 0.0, 1.0); }",
      "      else if (mode.y > 10.5 && mode.y < 11.5) { sun = kind == 1 && cw == 0 ? sunVisibility(c, d, Ns, planeS, P, bayer, jitter, ppu, kz, ys, ownTree) : 1.0; }",
      "      else if (mode.y > 3.5 && mode.y < 4.5) { float br = kind == 0 ? 0.0 : kind == 2 ? 0.2 : cw != 0 ? 0.4 : (planeS && !plane) ? 0.6 : plane ? 0.8 : 1.0;",
      "         float fc = kind == 1 && planeS ? smoothstep(0.0, 0.25, dot(Ns, sunDir.xyz)) : 1.0; sun = kind == 1 ? br * (0.5 + 0.5 * fc) : br; }",
      // a clamped wall texel: the attached term only (its depth cannot march for cast shadows)
      "      else if (kind == 1 && cw != 0) { lit = smoothstep(0.0, 0.25, dot(Ns, sunDir.xyz)); sun = 1.0 - sunDir.w * (1.0 - lit); }",
      "      else if (kind == 1) { lit = sunVisibility(c, d, Ns, planeS, P, bayer, jitter, ppu, kz, ys, ownTree); sun = 1.0 - sunDir.w * (1.0 - lit); }",
      "      else if (kind == 2) lit = 1.0;",
      "   }",
      "#endif",
      // dev views (devAoDefines; the raw sun term replaced): TREE_DEBUG_OWN the texels taken for a tree's card,
      // TREE_DEBUG_OWNID which tree's card (an id shade), TREE_DEBUG_D0 the depth: 0, within two DEPTH16 steps, then steps mod 16
      "#ifdef TREE_DEBUG_OWN",
      "   sun = ownTree >= 0 ? 1.0 : 0.0;",
      "#endif",
      "#ifdef TREE_DEBUG_OWNID",
      "   sun = ownTree >= 0 ? 0.25 + 0.75 * fract(float(ownTree) * 0.618034) : 0.0;",
      "#endif",
      "#ifdef TREE_DEBUG_D0",
      "   sun = d0 < 1e-6 ? 0.0 : d0 < 3.1e-5 ? 0.33 : 0.33 + 0.67 * fract(d0 * 65535.0 / 16.0);",
      "#endif",
      "   result = vec4(ao, d, sun, lit);",
      "}");

   /**
    * 4x4 depth-aware box over one period of the rotation pattern, into the texture's R8 term: the AO and the sun averaged
    * apart (the sun over a 5 x 5 tent), then multiplied.
    */
   private static final String BLUR_FRAG = String.join("\n",
      "#version 140",
      "uniform sampler2D Ao;",
      "uniform vec4 params;", // squares per unit depth, squares per AO texel, last texel x, y
      "uniform float sunOnly;", // dev (devSunView): the sun term alone
      "uniform float sunS;", // the sun term's strength (0: no sun term): the direct-sun share of the baked light
      "out vec4 result;",
      // a drawn texel's direct-sun share (its own, before the tent)
      "float share(vec4 a) {",
      "   float o = a.a >= 0.0 ? 1.0 : 0.0, l = max(a.a, 0.0);",
      "   return sunS > 0.0 ? sunS * l / max(1.0 - sunS * o + sunS * l, 0.05) : 0.0;",
      "}",
      "void ringTap(ivec2 p, inout float n, inout float qs) {",
      "   vec4 a = texelFetch(Ao, clamp(p, ivec2(0), ivec2(params.zw)), 0);",
      "   if (a.g < 0.99999) { qs += share(a); n += 1.0; }",
      "}",
      "void main() {",
      "   ivec2 t = ivec2(gl_FragCoord.xy);",
      "   vec4 c = texelFetch(Ao, t, 0);",
      "   if (c.g >= 0.99999) {",
      // an empty texel (nothing drawn): its drawn neighbours' terms, so the bilinear reads of the multiply and the
      // composite along a drawn edge (a chunk's diamond border) do not pull in "no AO / no sun share" (light grid lines)
      "      float n = 0.0, rs = 0.0, qs = 0.0;",
      "      for (int y = -1; y <= 1; y++) {",
      "         for (int x = -1; x <= 1; x++) {",
      "            vec4 a = texelFetch(Ao, clamp(t + ivec2(x, y), ivec2(0), ivec2(params.zw)), 0);",
      "            if (a.g >= 0.99999) continue;",
      "            float sn = a.b >= 0.0 ? a.b : 1.0;",
      "            rs += sunOnly > 0.5 ? sn : a.r * sn;",
      "            qs += share(a);",
      "            n += 1.0;",
      "         }",
      "      }",
      "      if (n > 0.0) {",
      "         result = vec4(rs / n, clamp(qs / n, 0.0, 1.0), 0.0, 1.0);",
      "         return;",
      "      }",
      // farther out: the share alone from the nearest ring of drawn texels, as far as the composite's cloud read of the
      // kept term's level 1 / 2 reaches (FILL_R: glGenerateMipmap averaged "no share" into the border texels of those
      // levels, and the cloud skipped a dashed line along every chunk border: the grid under cloud shadows)
      "      for (int r = 2; r <= FILL_R && n == 0.0; r++) {",
      "         for (int k = -r; k < r; k++) {",
      "            ringTap(t + ivec2(k, -r), n, qs);",
      "            ringTap(t + ivec2(r, k), n, qs);",
      "            ringTap(t + ivec2(-k, r), n, qs);",
      "            ringTap(t + ivec2(-r, -k), n, qs);",
      "         }",
      "      }",
      "      result = vec4(1.0, n > 0.0 ? clamp(qs / n, 0.0, 1.0) : 0.0, 0.0, 1.0);",
      "      return;",
      "   }",
      "   float sum = 0.0, wsum = 0.0, ssum = 0.0, swsum = 0.0, osum = 0.0, lsum = 0.0, twsum = 0.0;",
      // AO: the 4 x 4 box over one Bayer period; sun: a 5 x 5 tent (the 16 lateral leans, a little smoother at the edges)
      "   for (int y = -2; y <= 2; y++) {",
      "      for (int x = -2; x <= 2; x++) {",
      "         vec4 a = texelFetch(Ao, clamp(t + ivec2(x, y), ivec2(0), ivec2(params.zw)), 0);",
      "         if (a.g >= 0.99999) continue;",
      "         float tol = 0.08 + 3.0 * params.y * float(max(abs(x), abs(y)));",
      "         float dz = (a.g - c.g) * params.x / tol;",
      "         float w = exp(-dz * dz);",
      "         if (x >= -1 && y >= -1) { sum += a.r * w; wsum += w; }",
      "         float tw = w * (2.5 - abs(float(x))) * (2.5 - abs(float(y)));",
      "         if (a.b >= 0.0) { ssum += a.b * tw; swsum += tw; }",
      "         twsum += tw; if (a.a >= 0.0) { osum += tw; lsum += a.a * tw; }",
      "      }",
      "   }",
      "   float ao = wsum > 0.0 ? sum / wsum : c.r;",
      "   if (sunOnly > 1.5) { result = vec4(c.r, 0.0, 0.0, 1.0); return; }", // dev (devAoAlternate class view): the raw texel
      "   float sun = swsum > 1e-4 ? ssum / swsum : (c.b >= 0.0 ? c.b : 1.0);",
      // the direct sun's share of the light the texture is baked with (x the transmittance of a cloud: the cloud shadow)
      "   float o = twsum > 1e-4 ? osum / twsum : 0.0, l = twsum > 1e-4 ? lsum / twsum : 0.0;",
      "   float q = sunS > 0.0 ? sunS * l / max(1.0 - sunS * o + sunS * l, 0.05) : 0.0;",
      "   result = vec4(sunOnly > 0.5 ? sun : ao * sun, clamp(q, 0.0, 1.0), 0.0, 1.0);",
      "}");

   /** The texture's colour times its AO (bilinear from the R8 AO); no occlusion: no blend. */
   private static final String MUL_FRAG = String.join("\n",
      "#version 140",
      "uniform sampler2D Ao;",
      "uniform vec4 m;", // AO uv per texture texel x, y; strength; dev view
      "uniform sampler2D Depth;", // the texture's own depth (aoEdgeAware)
      "uniform vec4 e;", // x: edge-aware on, y: AO texels per texture texel, z: squares per unit depth / tolerance in squares
      "uniform vec4 pn;", // aoEdgeShadeLeaves: texture texels per square, row sign, on
      // the AO at this texel from the four around it, each weighted by how close its texel's depth is to this texel's: a
      // plain bilinear read at half resolution gave a thin object (a canopy's front edge, a cabinet door) the occlusion of
      // the wall right behind it (dark lines along the lower edges of canopies)
      "float aoRead(sampler2D A, vec2 uv, vec2 uvPerAo, vec2 scale) {",
      "   if (e.x < 0.5) return textureLod(A, uv * scale, 0.0).r;",
      "   vec2 a = gl_FragCoord.xy * e.y - 0.5;",
      "   vec2 i0 = floor(a), f = a - i0;",
      "   ivec2 ds = textureSize(Depth, 0) - 1;",
      "   float d0 = texelFetch(Depth, clamp(ivec2(gl_FragCoord.xy), ivec2(0), ds), 0).r;",
      "   float sum = 0.0, wsum = 0.0;",
      "   for (int j = 0; j < 2; j++) {",
      "      for (int i = 0; i < 2; i++) {",
      "         vec2 t = i0 + vec2(float(i), float(j));",
      "         float wb = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y);",
      "         float dt = texelFetch(Depth, clamp(ivec2((t + 0.5) / e.y), ivec2(0), ds), 0).r;",
      "         float z = (dt - d0) * e.z;",
      "         float w = wb * exp(-z * z) + 1e-5 * wb;",
      "         sum += textureLod(A, (t + 0.5) * uvPerAo * scale, 0.0).r * w;",
      "         wsum += w;",
      "      }",
      "   }",
      "   return sum / wsum;",
      "}",
      // aoEdgeShade: a texel beside a deeper surface (more than 0.05 squares behind, 2-4 texels out) takes the darker AO of
      // the two. A leaf's soft edge carries the leaf's depth and mostly the wall's colour; with the leaf's AO (a potted plant
      // a fifth of a square before a shaded wall: none) it showed a light outline round every leaf (Discord 2026-10-04)
      "float aoReadEdge(sampler2D A, vec2 uv, vec2 uvPerAo, vec2 scale) {",
      "   float ao = aoRead(A, uv, uvPerAo, scale);",
      "   if (e.w < 0.5) return ao;",
      "   ivec2 ds = textureSize(Depth, 0) - 1;",
      "   ivec2 p = ivec2(gl_FragCoord.xy);",
      "   float d0 = texelFetch(Depth, clamp(p, ivec2(0), ds), 0).r;",
      "   if (d0 >= 0.99999) return ao;",
      "   float aE = ao;",
      "   for (int k = 0; k < 12; k++) {",
      "      int r = 2 + k / 4;",
      "      int q = k & 3;",
      "      ivec2 o = ivec2(q == 0 ? r : q == 1 ? -r : 0, q == 2 ? r : q == 3 ? -r : 0);",
      "      float dn = texelFetch(Depth, clamp(p + o, ivec2(0), ds), 0).r;",
      "      float dm = texelFetch(Depth, clamp(p - o, ivec2(0), ds), 0).r;",
      // a step behind, not the slope of the texel's own surface (a wall rises in depth texel by texel: the opposite side's
      // difference is taken off, or every wall texel shaded itself from four texels along in a rounding lattice)
      "      float stp = (dn - d0) - (dm < 0.99999 ? max(d0 - dm, 0.0) : 0.0);",
      "      float sq = stp * e.z * " + Gl.EDGE_TOLERANCE_SQUARES + ";",
      "      if (dn >= 0.99999 || sq < 0.05) continue;",
      "      float an = textureLod(A, (gl_FragCoord.xy + vec2(o)) * uvPerAo * e.y * scale, 0.0).r;",
      "      aE = e.w > 1.5 ? mix(aE, min(aE, an), smoothstep(0.05, 0.15, sq)) : min(aE, an);",
      "   }",
      "   if (aE >= ao) return ao;",
      // aoEdgeShadeLeaves: a texel on a wall / floor / furniture face keeps its own AO: one of its normals from the 2- or
      // 4-texel differences, either side in x and in y, snaps to a plane (the AO kernel's test; either side, or a box's
      // convex edges and DEPTH16's rounding stripes fail it). The leaf's soft edge the shade is for is no such plane.
      "   if (pn.z > 0.5) {",
      "      float kz = e.z * " + Gl.EDGE_TOLERANCE_SQUARES + " * pn.x;",
      "      for (int w = 2; w <= 4; w += 2) {",
      "         float dl = texelFetch(Depth, clamp(p - ivec2(w, 0), ivec2(0), ds), 0).r, dr = texelFetch(Depth, clamp(p + ivec2(w, 0), ivec2(0), ds), 0).r;",
      "         float dd = texelFetch(Depth, clamp(p - ivec2(0, w), ivec2(0), ds), 0).r, du = texelFetch(Depth, clamp(p + ivec2(0, w), ivec2(0), ds), 0).r;",
      "         for (int c = 0; c < 4; c++) {",
      "            float zx = ((c & 1) == 0 ? dr - d0 : d0 - dl) / float(w), zy = ((c & 2) == 0 ? du - d0 : d0 - dd) / float(w);",
      "            vec3 N = normalize(vec3(zx * kz, pn.y * zy * kz, -1.0));",
      "            if (max(dot(N, vec3(0.0, 0.8660254, -0.5)), max(dot(N, vec3(0.7071068, -0.3535534, -0.6123724)), dot(N, vec3(-0.7071068, -0.3535534, -0.6123724)))) > 0.94) return ao;",
      "         }",
      "      }",
      "   }",
      "   return aE;",
      "}",
      "out vec4 fragColor;",
      "void main() {",
      "   float ao = aoReadEdge(Ao, gl_FragCoord.xy * m.xy, m.xy / e.y, vec2(1.0));",
      "   ao = clamp(1.0 - (1.0 - ao) * m.z, 0.0, 1.0);",
      "   if (m.w < 0.5 && ao > 0.996) discard;",
      "   fragColor = vec4(vec3(ao), 1.0);",
      "}");

   /**
    * Onto the texture: new / old AO (each with the strength applied; old = 1 when the texture had none) halved for the
    * 2 src dst blend, from the scratch AO (a corner of a larger texture: n.xy scales its uv) and the kept one.
    */
   private static final String RATIO_FRAG = String.join("\n",
      "#version 140",
      "uniform sampler2D NewAo;",
      "uniform sampler2D OldAo;",
      "uniform vec4 m;", // AO uv per texture texel x, y; strength; 1 = there is an old AO
      "uniform vec4 n;", // the scratch's used share x, y; dev view
      "uniform sampler2D Depth;", // the texture's own depth (aoEdgeAware)
      "uniform vec4 e;", // x: edge-aware on, y: AO texels per texture texel, z: squares per unit depth / tolerance in squares
      "uniform vec4 pn;", // aoEdgeShadeLeaves: texture texels per square, row sign, on
      // the AO at this texel from the four around it, each weighted by how close its texel's depth is to this texel's: a
      // plain bilinear read at half resolution gave a thin object (a canopy's front edge, a cabinet door) the occlusion of
      // the wall right behind it (dark lines along the lower edges of canopies)
      "float aoRead(sampler2D A, vec2 uv, vec2 uvPerAo, vec2 scale) {",
      "   if (e.x < 0.5) return textureLod(A, uv * scale, 0.0).r;",
      "   vec2 a = gl_FragCoord.xy * e.y - 0.5;",
      "   vec2 i0 = floor(a), f = a - i0;",
      "   ivec2 ds = textureSize(Depth, 0) - 1;",
      "   float d0 = texelFetch(Depth, clamp(ivec2(gl_FragCoord.xy), ivec2(0), ds), 0).r;",
      "   float sum = 0.0, wsum = 0.0;",
      "   for (int j = 0; j < 2; j++) {",
      "      for (int i = 0; i < 2; i++) {",
      "         vec2 t = i0 + vec2(float(i), float(j));",
      "         float wb = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y);",
      "         float dt = texelFetch(Depth, clamp(ivec2((t + 0.5) / e.y), ivec2(0), ds), 0).r;",
      "         float z = (dt - d0) * e.z;",
      "         float w = wb * exp(-z * z) + 1e-5 * wb;",
      "         sum += textureLod(A, (t + 0.5) * uvPerAo * scale, 0.0).r * w;",
      "         wsum += w;",
      "      }",
      "   }",
      "   return sum / wsum;",
      "}",
      // aoEdgeShade: a texel beside a deeper surface (more than 0.05 squares behind, 2-4 texels out) takes the darker AO of
      // the two. A leaf's soft edge carries the leaf's depth and mostly the wall's colour; with the leaf's AO (a potted plant
      // a fifth of a square before a shaded wall: none) it showed a light outline round every leaf (Discord 2026-10-04)
      "float aoReadEdge(sampler2D A, vec2 uv, vec2 uvPerAo, vec2 scale) {",
      "   float ao = aoRead(A, uv, uvPerAo, scale);",
      "   if (e.w < 0.5) return ao;",
      "   ivec2 ds = textureSize(Depth, 0) - 1;",
      "   ivec2 p = ivec2(gl_FragCoord.xy);",
      "   float d0 = texelFetch(Depth, clamp(p, ivec2(0), ds), 0).r;",
      "   if (d0 >= 0.99999) return ao;",
      "   float aE = ao;",
      "   for (int k = 0; k < 12; k++) {",
      "      int r = 2 + k / 4;",
      "      int q = k & 3;",
      "      ivec2 o = ivec2(q == 0 ? r : q == 1 ? -r : 0, q == 2 ? r : q == 3 ? -r : 0);",
      "      float dn = texelFetch(Depth, clamp(p + o, ivec2(0), ds), 0).r;",
      "      float dm = texelFetch(Depth, clamp(p - o, ivec2(0), ds), 0).r;",
      // a step behind, not the slope of the texel's own surface (a wall rises in depth texel by texel: the opposite side's
      // difference is taken off, or every wall texel shaded itself from four texels along in a rounding lattice)
      "      float stp = (dn - d0) - (dm < 0.99999 ? max(d0 - dm, 0.0) : 0.0);",
      "      float sq = stp * e.z * " + Gl.EDGE_TOLERANCE_SQUARES + ";",
      "      if (dn >= 0.99999 || sq < 0.05) continue;",
      "      float an = textureLod(A, (gl_FragCoord.xy + vec2(o)) * uvPerAo * e.y * scale, 0.0).r;",
      "      aE = e.w > 1.5 ? mix(aE, min(aE, an), smoothstep(0.05, 0.15, sq)) : min(aE, an);",
      "   }",
      "   if (aE >= ao) return ao;",
      // aoEdgeShadeLeaves: a texel on a wall / floor / furniture face keeps its own AO: one of its normals from the 2- or
      // 4-texel differences, either side in x and in y, snaps to a plane (the AO kernel's test; either side, or a box's
      // convex edges and DEPTH16's rounding stripes fail it). The leaf's soft edge the shade is for is no such plane.
      "   if (pn.z > 0.5) {",
      "      float kz = e.z * " + Gl.EDGE_TOLERANCE_SQUARES + " * pn.x;",
      "      for (int w = 2; w <= 4; w += 2) {",
      "         float dl = texelFetch(Depth, clamp(p - ivec2(w, 0), ivec2(0), ds), 0).r, dr = texelFetch(Depth, clamp(p + ivec2(w, 0), ivec2(0), ds), 0).r;",
      "         float dd = texelFetch(Depth, clamp(p - ivec2(0, w), ivec2(0), ds), 0).r, du = texelFetch(Depth, clamp(p + ivec2(0, w), ivec2(0), ds), 0).r;",
      "         for (int c = 0; c < 4; c++) {",
      "            float zx = ((c & 1) == 0 ? dr - d0 : d0 - dl) / float(w), zy = ((c & 2) == 0 ? du - d0 : d0 - dd) / float(w);",
      "            vec3 N = normalize(vec3(zx * kz, pn.y * zy * kz, -1.0));",
      "            if (max(dot(N, vec3(0.0, 0.8660254, -0.5)), max(dot(N, vec3(0.7071068, -0.3535534, -0.6123724)), dot(N, vec3(-0.7071068, -0.3535534, -0.6123724)))) > 0.94) return ao;",
      "         }",
      "      }",
      "   }",
      "   return aE;",
      "}",
      "out vec4 fragColor;",
      "void main() {",
      "   vec2 uv = gl_FragCoord.xy * m.xy;",
      "   float a = clamp(1.0 - (1.0 - aoReadEdge(NewAo, uv, m.xy / max(e.y, 1e-6), n.xy)) * m.z, 0.0, 1.0);",
      "   if (n.z > 0.5) { fragColor = vec4(vec3(a), 1.0); return; }",
      "   float b = m.w > 0.5 ? clamp(1.0 - (1.0 - aoReadEdge(OldAo, uv, m.xy / max(e.y, 1e-6), vec2(1.0))) * m.z, 0.0, 1.0) : 1.0;",
      "   float r = a / max(b, 0.02);",
      "   if (abs(r - 1.0) < 0.004) discard;",
      "   fragColor = vec4(vec3(clamp(r, 0.0, 2.0) * 0.5), 1.0);",
      "}");

   /** The scratch AO (texel for texel) into the texture's kept AO. */
   private static final String COPY_FRAG = String.join("\n",
      "#version 140",
      "uniform sampler2D Src;",
      "out vec4 fragColor;",
      "void main() {",
      "   fragColor = vec4(texelFetch(Src, ivec2(gl_FragCoord.xy), 0).rg, 0.0, 1.0);",
      "}");
}
