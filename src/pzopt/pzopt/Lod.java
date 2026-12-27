package pzopt;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import zombie.IndieGL;
import zombie.ZomboidFileSystem;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.PlayerCamera;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.iso.weather.ClimateManager;
import zombie.network.GameClient;
import zombie.network.GameServer;

/**
 * Level of detail (2026-12-05, mc-lod, Voxy's "LoDs built as you explore, kept on disk"; C2ME's no-tick view distance):
 * persistent impostors of the chunk-level textures, drawn where the real texture is missing.
 *
 * <p>Capture (game thread queues, render thread copies): when a chunk level pair finishes a bake (FBORenderCell, after
 * {@code endRenderChunkLevel} of its top level, so after the bake's mip chain was built) the mip level of the chunk texture that
 * is {@code lodImpostorPx} texels wide is copied into the pair's own small texture ({@code glCopyImageSubData}, no pass). The
 * copy keeps the bake's light; the ambient light of the moment is kept with it. Once in {@code lodCapturePerFrame} a frame.
 * When the save's disk store has no record of the pair, its content changed (the bake's dirty flags held an object, item,
 * blood, corpse or tree bit) or the light moved by more than a quarter, the impostor is read back through a pixel-pack
 * buffer and a fence (mapped a few frames later, never waited on) and written by {@link LodStore} on its own thread to
 * {@code ~/Zomboid/pzopt/lod/<mode>_<save>/} (deflated, bounded by {@code lodDiskMb} over every save).
 *
 * <p>Draw (game thread, before the chunk composite): the chunks in view are walked as in {@link LodCensus}. A chunk in view
 * that has no real texture for a level pair (not baked yet, its lighting never done, not loaded, or, with {@code lodBeyond},
 * outside the chunk grid) gets that pair's impostor when one is in memory, or a read from disk is queued. Impostors are drawn
 * in screen space at the rectangle the composite would use, back to front, with the composite's premultiplied blend, no depth
 * test and no depth write, so the real textures drawn next cover them. The colour is scaled by the light of now over the
 * light at capture ({@code lodRelight}). Upper pairs above a pair that has its real texture are not drawn (they would sit
 * under it). Memory: at most {@code lodMemMax} impostor textures, least recently drawn evicted.
 *
 * <p>Off in multiplayer and without GL 4.5 (the copies, reads and uploads are DSA calls). The impostor is a stand-in: lower
 * resolution, the light of its capture scaled to now (lamps and windows scale with it), objects and zombies as they were
 * when it was captured, nothing that moves.
 */
public final class Lod {
   private Lod() {
   }

   public static final boolean ON = Config.LOD_IMPOSTORS && Overrides.enabled();
   private static final int PX = Config.LOD_IMPOSTOR_PX;
   private static final int RAW = PX * PX * 4;
   private static final int SETS = LodPolicy.MAX_SETS;

   /** One level pair's impostor. */
   static final class Imp {
      long key;
      int wx, wy, set;
      Texture tex;
      boolean valid; // pixels queued (capture or upload) ahead of any draw in the stream
      boolean loading;
      float w, h, dy, light;
      long lastFrame;
      float writtenLight;
      long writeDueMs, writeFirstMs; // a disk write wanted: issued when no capture moved it for lodWriteDelayMs (0 = none)
      float writeLight;
      boolean captured; // captured in this session: a later bake's content flags are a change while loaded
   }

   /** The impostors of one chunk, and what its disk records are. */
   static final class Col {
      int wx, wy;
      final Imp[] sets = new Imp[SETS];
      int diskMask; // sets with a record on disk (probed once)
      boolean probed;
   }

   private static boolean disabled, inited;
   private static String saveId;
   private static LodStore store;
   private static final LodMap<Col> cols = new LodMap<>(1024);
   private static int impCount;
   private static long frameNo;
   private static int capturedThisFrame, loadsInFlight;
   private static final int[] range = new int[4];
   private static final IdentityHashMap<FBORenderChunk, Boolean> drawn = new IdentityHashMap<>();
   private static final ArrayList<Imp> items = new ArrayList<>();
   private static final ArrayList<Imp> all = new ArrayList<>();
   private static final ArrayList<Imp> due = new ArrayList<>(); // impostors with a disk write pending
   // counters (game thread)
   private static long captures, capturesSkipped, writesQueued, drawsTotal, framesDrawn, loadsQueued, loadsDone, evicted;
   private static long statFrames, statNsComposite, statNsBaked, statCompositeCalls;
   private static double statImpostors;

   private static boolean usable() {
      if (disabled) {
         return false;
      }
      if (!inited) {
         inited = true;
         if (GameClient.client || GameServer.server) {
            disabled = true;
            Log.info("lod: impostors off (multiplayer)");
            return false;
         }
      }
      return true;
   }

   private static void openStore() {
      String id = String.valueOf(Core.getInstance().getGameMode()) + "_" + Core.gameSaveWorld();
      id = id.replaceAll("[^A-Za-z0-9._-]", "_");
      if (id.equals(saveId)) {
         return;
      }
      dropAll();
      saveId = id;
      if (!Config.LOD_DISK) {
         return;
      }
      File root = new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt" + File.separator + "lod");
      File dir = new File(root, id);
      if (Config.DEV_LOD_COLD) {
         File[] fs = dir.listFiles();
         int n = 0;
         if (fs != null) {
            for (File f : fs) {
               if (f.isFile() && f.delete()) {
                  n++;
               }
            }
         }
         Log.info("lod: devLodCold, " + n + " impostor logs of " + id + " deleted");
      }
      store = new LodStore(root, id, PX, (long)Config.LOD_DISK_MB << 20);
      Log.info("lod: impostor store " + dir + " (" + PX + " px, cap " + Config.LOD_DISK_MB + " MiB)");
   }

   private static void dropAll() {
      cols.forEach(col -> {
         for (Imp imp : col.sets) {
            if (imp != null) {
               destroy(imp);
            }
         }
      });
      cols.clearAll();
      impCount = 0;
      store = null;
   }

   private static Col col(int wx, int wy, boolean create) {
      long k = LodPolicy.key(wx, wy);
      Col c = cols.get(k);
      if (c == null && create) {
         c = new Col();
         c.wx = wx;
         c.wy = wy;
         cols.put(k, c);
      }
      return c;
   }

   private static Imp imp(Col c, int set) {
      Imp imp = c.sets[set];
      if (imp == null) {
         imp = new Imp();
         imp.wx = c.wx;
         imp.wy = c.wy;
         imp.set = set;
         imp.key = LodPolicy.key(c.wx, c.wy, set);
         imp.tex = new Texture(PX, PX, 16, true);
         imp.tex.setNameOnly("pzopt.Lod.impostor");
         c.sets[set] = imp;
         impCount++;
      }
      return imp;
   }

   private static float lightNow() {
      try {
         return ClimateManager.getInstance().getAmbient();
      } catch (Throwable t) {
         return 1.0F;
      }
   }

   // ---- capture ----

   private static long pendingContent;

   /**
    * Game thread, FBORenderCell, right before {@code endRenderChunkLevel} of a dirty bake: the render chunk when this level is
    * its texture's top level and the pair gets an impostor (its content flags kept for {@link #baked}), else null.
    */
   public static FBORenderChunk beforeEnd(FBORenderChunk rc, FBORenderLevels rl, int level, float zoom) {
      if (rc == null || !rc.isTopLevel(level) || rc.highRes || rc.getMinLevel() < 0 || rc.getMinLevel() / 2 >= SETS || rl.getPlayerIndex() != 0 || !usable()) {
         return null;
      }
      pendingContent = rl.isDirty(level, LodPolicy.CONTENT_FLAGS, zoom) ? LodPolicy.CONTENT_FLAGS : 0L;
      return rc;
   }

   /** Game thread, right after {@code endRenderChunkLevel}: the finished texture's impostor copy (and maybe its disk write). */
   public static void baked(FBORenderChunk rc, IsoChunk c) {
      long t0 = System.nanoTime();
      bakedTimed(rc, c);
      statNsBaked += System.nanoTime() - t0;
   }

   private static void bakedTimed(FBORenderChunk rc, IsoChunk c) {
      if (saveId == null) {
         openStore();
      }
      if (rc.tex == null || capturedThisFrame >= Config.LOD_CAPTURE_PER_FRAME) {
         capturesSkipped++;
         return;
      }
      int level = LodPolicy.sourceLevel(rc.tex.getWidth(), PX);
      if (level < 0 || level > Math.max(0, Config.BAKE_MIP_LEVELS)) {
         capturesSkipped++;
         return;
      }
      int set = rc.getMinLevel() / 2;
      Col col = col(c.wx, c.wy, true);
      Imp imp = imp(col, set);
      int min = rc.getMinLevel(), top = rc.getTopLevel();
      imp.w = rc.w;
      imp.h = rc.h;
      imp.dy = -(192.0F * (top - min + 1)) - FBORenderLevels.extraHeightForJumboTrees(min, top);
      float light = lightNow();
      imp.light = light;
      imp.valid = true;
      imp.lastFrame = frameNo;
      boolean capturedBefore = imp.captured;
      imp.captured = true;
      capturedThisFrame++;
      captures++;
      Capture cmd = new Capture();
      cmd.dst = imp.tex;
      cmd.key = imp.key;
      cmd.src = rc.tex;
      cmd.level = level;
      LodStore st = store;
      if (st != null && st.ready()) {
         boolean onDisk = (col.diskMask & 1 << set) != 0 || st.has(imp.key);
         float written = imp.writtenLight;
         if (onDisk && written == 0.0F) {
            float[] meta = st.meta(imp.key);
            written = meta != null ? meta[7] : 0.0F;
         }
         // an arriving chunk's first bakes carry object-add flags from its load: on disk already, only the light decides
         long content = capturedBefore ? pendingContent : 0L;
         if (imp.writeDueMs != 0L || LodPolicy.worthWriting(onDisk, content, written, light)) {
            // coalesced: the write happens once the pair's bakes settle (an arriving chunk re-bakes several times)
            long now = System.currentTimeMillis();
            if (imp.writeDueMs == 0L) {
               imp.writeFirstMs = now;
               due.add(imp);
            }
            imp.writeDueMs = Math.min(now + Config.LOD_WRITE_DELAY_MS, imp.writeFirstMs + 4L * Config.LOD_WRITE_DELAY_MS);
            imp.writeLight = light;
         }
      }
      GpuSections.begin("lod.capture");
      SpriteRenderer.instance.drawGeneric(cmd);
      GpuSections.end("lod.capture");
   }

   // ---- draw ----

   /** Game thread, once a frame per player, right before the chunk composite. */
   public static void composite(int playerIndex) {
      long t0 = System.nanoTime();
      compositeTimed(playerIndex);
      statNsComposite += System.nanoTime() - t0;
      statCompositeCalls++;
   }

   private static void compositeTimed(int playerIndex) {
      if (playerIndex != 0 || !usable() || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      if (saveId == null || (frameNo & 255) == 0) {
         openStore();
      }
      frameNo++;
      capturedThisFrame = 0;
      pump();
      if (store != null) {
         Pump pp = new Pump();
         pp.store = store;
         SpriteRenderer.instance.drawGeneric(pp);
         writeDue(System.currentTimeMillis(), Config.LOD_WRITES_PER_FRAME);
      }
      if (!LodAb.on(LodAb.IMPOSTORS)) {
         return;
      }
      float zoom = IsoCamera.frameState.zoom;
      float offX = IsoCamera.getOffX(), offY = IsoCamera.getOffY();
      int sw = IsoCamera.getScreenWidth(playerIndex), sh = IsoCamera.getScreenHeight(playerIndex);
      float viewW = sw * zoom, viewH = sh * zoom;
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      drawn.clear();
      for (int i = 0; i < m.toRenderThisFrame.size(); i++) {
         drawn.put(m.toRenderThisFrame.get(i), Boolean.TRUE);
      }
      IsoChunkMap cm = IsoWorld.instance.currentCell.getChunkMap(playerIndex);
      int grid = IsoChunkMap.chunkGridWidth;
      int xMin = cm.getWorldXMin(), yMin = cm.getWorldYMin();
      boolean beyond = Config.LOD_BEYOND && LodAb.on(LodAb.BEYOND);
      LodStore st = store != null && store.ready() ? store : null;
      items.clear();
      LodPolicy.viewRange(offX, offY, viewW, viewH, range);
      for (int v = range[2]; v <= range[3]; v++) {
         for (int u = range[0]; u <= range[1]; u++) {
            if ((u + v & 1) != 0) {
               continue;
            }
            int wx = (u + v) >> 1, wy = (v - u) >> 1;
            int gx = wx - xMin, gy = wy - yMin;
            int kind;
            IsoChunk c = null;
            if (gx < 0 || gy < 0 || gx >= grid || gy >= grid) {
               if (!beyond) {
                  continue;
               }
               kind = 4;
            } else {
               c = cm.getChunk(gx, gy);
               kind = c == null ? 3 : c.lightingNeverDone[playerIndex] ? 2 : 0;
            }
            Col col = col(wx, wy, false);
            if (kind != 0) {
               // nothing of this chunk is drawn: every pair it has an impostor for (or a record on disk)
               if (col == null && st == null) {
                  continue;
               }
               if (col == null) {
                  col = col(wx, wy, true);
               }
               probe(col, st);
               boolean any = false;
               for (int s = 0; s < SETS; s++) {
                  any |= want(col, s, st);
               }
               if (any && LodCensus.ON && LodPolicy.centreInView(wx, wy, offX, offY, viewW, viewH)) {
                  LodCensus.filledNow[kind]++; // a hole chunk with an impostor drawn (counted as the census counts holes)
               }
               continue;
            }
            // a loaded, lit chunk: its pairs from the ground up until one has its real texture
            FBORenderLevels rl = c.getRenderLevels(playerIndex);
            for (int z = Math.max(0, c.minLevel); z <= c.maxLevel; z++) {
               if (z != rl.getMinLevel(z) || z / 2 >= SETS) {
                  continue;
               }
               FBORenderChunk rc = rl.getFBOForLevel(z, zoom);
               if (rc != null && drawn.containsKey(rc)) {
                  break;
               }
               if (!rl.isOnScreen(z) || rl.getRenderedSquaresCount(z) == 0
                     || EmptyLevels.ON && (c.pzoptEmptyLevels[playerIndex] & EmptyLevels.bit(z)) != 0L) { // emptyLevelSkip: nothing there to stand in for
                  continue;
               }
               if (col == null) {
                  if (st == null) {
                     break;
                  }
                  col = col(wx, wy, true);
               }
               probe(col, st);
               if (want(col, z / 2, st) && LodCensus.ON && LodPolicy.centreInView(wx, wy, offX, offY, viewW, viewH)) {
                  LodCensus.filledNow[z == 0 ? 0 : 1]++;
               }
            }
         }
      }
      evict();
      if (items.isEmpty()) {
         return;
      }
      items.sort((a, b) -> a.wx + a.wy != b.wx + b.wy ? Integer.compare(a.wx + a.wy, b.wx + b.wy) : Integer.compare(a.set, b.set));
      if (!UNDER) {
         draw(playerIndex, zoom, offX, offY, sw, sh);
      }
   }

   /** With keepPicture the impostors come after the composite, only where it left nothing: the kept picture never holds one. */
   static final boolean UNDER = ON && Config.KEEP_PICTURE && (Config.DEV_KEEP_WITHOUT & 4) == 0;

   /** Game thread, once a frame per player, right after the chunk composite. */
   public static void afterComposite(int playerIndex) {
      if (UNDER && playerIndex == 0 && !items.isEmpty()) {
         draw(playerIndex, IsoCamera.frameState.zoom, IsoCamera.getOffX(), IsoCamera.getOffY(), IsoCamera.getScreenWidth(playerIndex), IsoCamera.getScreenHeight(playerIndex));
         items.clear();
      }
   }

   /** Render thread: what is drawn stands farther than anything (and passes only where nothing is), or as usual again. */
   private static final class Farthest extends zombie.core.textures.TextureDraw.GenericDrawer {
      private final boolean on;

      Farthest(boolean on) {
         this.on = on;
      }

      @Override
      public void render() {
         GL11.glDepthRange(this.on ? 1.0 : 0.0, 1.0);
      }
   }

   private static final Farthest FARTHEST = new Farthest(true), USUAL = new Farthest(false);

   private static void draw(int playerIndex, float zoom, float offX, float offY, int sw, int sh) {
      int offscreenW = Core.getInstance().getOffscreenWidth(playerIndex);
      int offscreenH = Core.getInstance().getOffscreenHeight(playerIndex);
      float lightNow = lightNow();
      PlayerCamera camera = IsoCamera.cameras[playerIndex];
      GpuSections.begin("lod");
      SpriteRenderer.instance.glDoEndFrame();
      SpriteRenderer.instance.glDoStartFrameNoZoom(offscreenW, offscreenH, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      IndieGL.EndShader();
      if (UNDER) {
         IndieGL.enableDepthTest();
         IndieGL.glDepthFunc(GL11.GL_LEQUAL);
         SpriteRenderer.instance.drawGeneric(FARTHEST);
      } else {
         IndieGL.disableDepthTest();
      }
      IndieGL.glDepthMask(false);
      IndieGL.glBlendFuncSeparate(1, 771, 773, 1);
      int n = 0;
      float px = 0.0F;
      for (int i = 0; i < items.size(); i++) {
         Imp imp = items.get(i);
         int min = imp.set * 2;
         float x = IsoUtils.XToScreen(imp.wx * 8, imp.wy * 8, min, 0);
         float y = IsoUtils.YToScreen(imp.wx * 8, imp.wy * 8, min, 0) + imp.dy;
         float w = imp.w / zoom, h = imp.h / zoom;
         x = (x - offX) / zoom - w / 2.0F + camera.fixJigglyModelsX;
         y = (y - offY) / zoom + camera.fixJigglyModelsY;
         float f = Config.LOD_RELIGHT ? LodPolicy.relight(imp.light, lightNow) : 1.0F;
         if (imp.tex.getTextureId() != null) {
            imp.tex.getTextureId().setMinFilter(GL11.GL_LINEAR);
            imp.tex.getTextureId().setMagFilter(GL11.GL_LINEAR);
         }
         SpriteRenderer.instance.render(imp.tex, x, y, w, h, f, f, f, 1.0F, null);
         n++;
         if (LodCensus.ON) {
            px += LodPolicy.clipArea(x, y, w, h, 0.0F, 0.0F, sw, sh);
         }
      }
      if (UNDER) {
         SpriteRenderer.instance.drawGeneric(USUAL);
         IndieGL.glDepthFunc(GL11.GL_ALWAYS);
      }
      IndieGL.glDepthMask(true);
      IndieGL.enableDepthTest();
      SpriteRenderer.instance.glDoEndFrame();
      SpriteRenderer.instance.glDoStartFrame(offscreenW, offscreenH, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      GpuSections.end("lod");
      drawsTotal += n;
      framesDrawn++;
      statFrames++;
      statImpostors += n;
      if (LodCensus.ON) {
         LodCensus.impostorsNow = n;
         LodCensus.impostorPxNow = px;
      }
   }

   /** Up to {@code max} impostors whose write is due: a read-back of their texture queued for the disk writer. */
   private static void writeDue(long now, int max) {
      for (int i = 0; i < due.size() && max > 0; i++) {
         Imp imp = due.get(i);
         if (imp.tex == null || imp.writeDueMs == 0L) {
            due.remove(i--);
            continue;
         }
         if (now >= imp.writeDueMs) {
            readBack(imp);
            due.remove(i--);
            max--;
         }
      }
   }

   private static void readBack(Imp imp) {
      if (imp.writeDueMs == 0L || imp.tex == null) {
         return;
      }
      ReadBack rb = new ReadBack();
      rb.tex = imp.tex;
      rb.key = imp.key;
      rb.meta = new float[] {imp.w, imp.h, imp.dy, 0.0F, 0.0F, 1.0F, 1.0F, imp.writeLight};
      imp.writtenLight = imp.writeLight;
      imp.writeDueMs = 0L;
      Col col = col(imp.wx, imp.wy, false);
      if (col != null) {
         col.diskMask |= 1 << imp.set;
      }
      writesQueued++;
      SpriteRenderer.instance.drawGeneric(rb);
   }

   /** A hole of pair {@code set}: its impostor drawn when it has pixels, a read queued when only the disk has it. */
   private static boolean want(Col col, int set, LodStore st) {
      Imp imp = col.sets[set];
      if (imp != null && imp.valid) {
         imp.lastFrame = frameNo;
         items.add(imp);
         return true;
      }
      if (st == null || (col.diskMask & 1 << set) == 0 || imp != null && imp.loading || loadsInFlight >= Config.LOD_LOADS_IN_FLIGHT) {
         return false;
      }
      imp = imp(col, set);
      imp.loading = true;
      imp.lastFrame = frameNo;
      loadsInFlight++;
      loadsQueued++;
      st.request(imp.key);
      return false;
   }

   /** The pairs of a chunk that have a record on disk, once per chunk. */
   private static void probe(Col col, LodStore st) {
      if (col.probed || st == null) {
         return;
      }
      col.probed = true;
      for (int s = 0; s < SETS; s++) {
         if (st.has(LodPolicy.key(col.wx, col.wy, s))) {
            col.diskMask |= 1 << s;
         }
      }
   }

   /** Finished disk reads into their impostors (an upload in the stream ahead of this frame's draws). */
   private static void pump() {
      LodStore st = store;
      if (st == null) {
         return;
      }
      LodStore.Loaded r;
      while ((r = st.poll()) != null) {
         loadsInFlight = Math.max(0, loadsInFlight - 1);
         Col col = col(LodPolicy.keyX(r.key), LodPolicy.keyY(r.key), false);
         int set = LodPolicy.keySet(r.key);
         Imp imp = col == null ? null : col.sets[set];
         if (imp == null || r.pixels == null || r.meta == null) {
            if (imp != null) {
               imp.loading = false;
            }
            if (col != null && r.pixels == null) {
               col.diskMask &= ~(1 << set); // gone from disk (the cap deleted its log)
            }
            st.recycle(r.pixels);
            continue;
         }
         imp.loading = false;
         if (imp.valid) {
            st.recycle(r.pixels); // a capture came first: it is newer
            continue;
         }
         imp.w = r.meta[0];
         imp.h = r.meta[1];
         imp.dy = r.meta[2];
         imp.light = r.meta[7];
         imp.writtenLight = r.meta[7];
         imp.valid = true;
         loadsDone++;
         Upload u = new Upload();
         u.dst = imp.tex;
         u.pixels = r.pixels;
         u.store = st;
         SpriteRenderer.instance.drawGeneric(u);
      }
   }

   /** Past lodMemMax impostors: the least recently drawn ones (not this frame's) go. */
   private static void evict() {
      if (cols.size() > 16384) {
         // chunks that hold no impostor any more (probed beyond the grid, evicted): forgotten, probed again when seen
         ArrayList<Col> empty = new ArrayList<>();
         cols.forEach(col -> {
            for (Imp imp : col.sets) {
               if (imp != null) {
                  return;
               }
            }
            empty.add(col);
         });
         for (Col col : empty) {
            cols.remove(LodPolicy.key(col.wx, col.wy));
         }
      }
      int max = Math.max(16, Config.LOD_MEM_MAX);
      if (impCount <= max) {
         return;
      }
      all.clear();
      cols.forEach(col -> {
         for (Imp imp : col.sets) {
            if (imp != null && imp.lastFrame < frameNo && !imp.loading) {
               all.add(imp);
            }
         }
      });
      all.sort((a, b) -> Long.compare(a.lastFrame, b.lastFrame));
      int drop = Math.min(all.size(), impCount - max + max / 8);
      for (int i = 0; i < drop; i++) {
         Imp imp = all.get(i);
         Col col = col(imp.wx, imp.wy, false);
         if (col != null) {
            col.sets[imp.set] = null;
         }
         readBack(imp); // a pending write goes out first (the read-back is ahead of the destroy in the stream)
         destroy(imp);
         impCount--;
         evicted++;
      }
      all.clear();
   }

   private static void destroy(Imp imp) {
      imp.valid = false;
      Destroy d = new Destroy();
      d.tex = imp.tex;
      imp.tex = null;
      SpriteRenderer.instance.drawGeneric(d);
   }

   public static String stats() {
      LodStore st = store;
      String s = "lod: impostors " + impCount + " (" + ((long)impCount * RAW >> 20) + " MiB), captures " + captures + " skipped " + capturesSkipped + ", writes queued "
         + writesQueued + " (read back " + readBack + ", pbo waits " + pboNotReady + "), drawn " + (statFrames > 0 ? Math.round(statImpostors / statFrames * 10.0) / 10.0 : 0.0)
         + " a frame in " + statFrames + " frames, game thread " + (statCompositeCalls > 0 ? statNsComposite / statCompositeCalls / 1000.0 : 0.0) + " us/frame walk+draw, " + (statCompositeCalls > 0 ? statNsBaked / statCompositeCalls / 1000.0 : 0.0) + " us/frame captures, loads " + loadsQueued + "/" + loadsDone + ", evicted " + evicted + (st != null ? " | " + st.stats() : "");
      statFrames = 0;
      statImpostors = 0.0;
      statNsComposite = statNsBaked = statCompositeCalls = 0L;
      return s;
   }

   // ---- render thread ----

   private static final class Pbo {
      int buf;
      long fence;
      long key;
      float[] meta;
      long frame;
   }

   private static final ArrayDeque<Pbo> pboFree = new ArrayDeque<>(); // render thread
   private static final ArrayDeque<Pbo> pboBusy = new ArrayDeque<>(); // render thread
   private static long rtFrame;
   private static volatile long readBack, pboNotReady;
   private static Boolean glOk;

   private static boolean glOk() {
      if (glOk == null) {
         glOk = GL.getCapabilities().OpenGL45;
         if (!glOk) {
            Log.warn("lod: impostors need GL 4.5 (copy / DSA reads): none captured or drawn");
         }
      }
      return glOk;
   }

   /** Render thread: the impostor's GL texture on first use (as FBORenderChunk.init makes the chunk textures). */
   private static void create(Texture t) {
      if (t.getTextureId() == null) {
         t.TexDeferedCreation(PX, PX, 16);
      }
   }

   /** Render thread: the bake's mip level into the impostor; a read-back into a pixel-pack buffer when it is to be written. */
   static final class Capture extends TextureDraw.GenericDrawer {
      Texture dst;
      long key;
      Texture src;
      int level;

      @Override
      public void render() {
         Texture dst = this.dst;
         Texture src = this.src;
         this.dst = null;
         this.src = null;
         if (dst == null || src == null || !glOk()) {
            return;
         }
         create(dst);
         int s = src.getID(), d = dst.getID();
         if (s <= 0 || d <= 0) {
            return;
         }
         GL43.glCopyImageSubData(s, GL11.GL_TEXTURE_2D, this.level, 0, 0, 0, d, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, PX, PX, 1);
      }
   }

   /** Render thread: an impostor's pixels into a pixel-pack buffer (mapped a few frames later by {@link #rtPump}). */
   static final class ReadBack extends TextureDraw.GenericDrawer {
      Texture tex;
      long key;
      float[] meta;

      @Override
      public void render() {
         Texture t = this.tex;
         float[] meta = this.meta;
         this.tex = null;
         this.meta = null;
         if (t == null || !glOk() || t.getID() <= 0) {
            return;
         }
         Pbo p = pboFree.poll();
         if (p == null) {
            if (pboBusy.size() >= 64) {
               return; // too many reads in flight: not written (the pair's next capture asks again)
            }
            p = new Pbo();
            p.buf = GL15.glGenBuffers();
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, p.buf);
            GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, (long)RAW, GL15.GL_STREAM_READ);
         } else {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, p.buf);
         }
         GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
         GL45.glGetTextureImage(t.getID(), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, RAW, 0L);
         GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
         p.fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
         p.key = this.key;
         p.meta = meta;
         p.frame = rtFrame;
         pboBusy.add(p);
      }
   }

   /** Render thread, once a frame (queued by the first capture or draw of a frame): finished read-backs to the disk writer. */
   static void rtPump(LodStore st) {
      rtFrame++;
      Pbo p = pboBusy.peek();
      if (p == null || rtFrame - p.frame < 3) {
         return;
      }
      int r = GL32.glClientWaitSync(p.fence, 0, 0L);
      if (r != GL32.GL_ALREADY_SIGNALED && r != GL32.GL_CONDITION_SATISFIED) {
         pboNotReady++;
         return;
      }
      pboBusy.poll();
      GL32.glDeleteSync(p.fence);
      p.fence = 0L;
      GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, p.buf);
      ByteBuffer mapped = GL30.glMapBufferRange(GL21.GL_PIXEL_PACK_BUFFER, 0L, RAW, GL30.GL_MAP_READ_BIT);
      if (mapped != null && st != null) {
         ByteBuffer copy = ByteBuffer.allocateDirect(RAW);
         copy.put(mapped).flip();
         st.write(new long[] {p.key}, new float[][] {p.meta}, copy, null);
         readBack++;
      }
      GL15.glUnmapBuffer(GL21.GL_PIXEL_PACK_BUFFER);
      GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
      p.meta = null;
      pboFree.add(p);
   }

   /** Render thread: pixels read from disk into the impostor. */
   static final class Upload extends TextureDraw.GenericDrawer {
      Texture dst;
      ByteBuffer pixels;
      LodStore store;

      @Override
      public void render() {
         Texture dst = this.dst;
         ByteBuffer px = this.pixels;
         LodStore st = this.store;
         this.dst = null;
         this.pixels = null;
         this.store = null;
         if (dst != null && px != null && glOk()) {
            create(dst);
            int d = dst.getID();
            if (d > 0) {
               GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
               GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
               GL45.glTextureSubImage2D(d, 0, 0, 0, PX, PX, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
            }
         }
         if (st != null) {
            st.recycle(px);
         }
      }
   }

   /** Render thread: an evicted impostor's texture. */
   static final class Destroy extends TextureDraw.GenericDrawer {
      Texture tex;

      @Override
      public void render() {
         Texture t = this.tex;
         this.tex = null;
         if (t != null) {
            t.destroy();
         }
      }
   }

   /** Render thread, once a frame ahead of the impostor draws: the disk reads' hand-off (queued by {@link #composite}). */
   static final class Pump extends TextureDraw.GenericDrawer {
      LodStore store;

      @Override
      public void render() {
         LodStore st = this.store;
         this.store = null;
         if (glOk()) {
            rtPump(st);
         }
      }
   }
}
