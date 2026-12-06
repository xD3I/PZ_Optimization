package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * farLod (2026-11-28, voxel.wiki "level of detail": when voxels get smaller than pixels, reduce the detail): chunk-level
 * textures baked at the resolution their on-screen size needs. Stock bakes every chunk level into a texture of one texel
 * per screen pixel at zoom 1 (1024 x 1024 colour + depth on a 4K+ screen, FBORenderLevels.calculateTextureWidthForLevels;
 * only the debug option HighResChunkTextures changes it, 2x below zoom 0.75) and the composite minifies it 2.5x at the
 * widest zoom. Here a level that bakes while the zoom is at or above {@code farLodZoomPct} / 100 (2.0) bakes into a texture
 * of half the side ({@link FarLodPolicy#shiftFor}): a quarter of the fill, the mip build and the memory, still >= 1 texel a
 * pixel.
 *
 * <p>Logical sizes stay stock: the render chunk keeps its nominal {@code w} / {@code h} (the composite's quad, the bake's
 * ortho projection and offsets, the tree / blood / item / corpse code all work in those units), only its colour and depth
 * textures are smaller and the bake's viewport with them ({@link #chunkStartRender}, the render thread's FBORenderChunkStart).
 * A render chunk's texture set is chosen when the level bakes ({@link #beforeBake}, FBORenderCell.renderOneLevel before
 * beginRenderChunkLevel) and swapped inside the render chunk, new or live: the frames in flight recorded the old Texture
 * objects and the render thread binds the new framebuffer in stream order ({@code Bind}), so the old set goes back to the
 * pool at once and no render chunk is freed or made for it (stock's own wrong-size path, freeFBO + getOrCreateFBOForLevel,
 * left every replaced render chunk in its untrimmed sizeChunkStore with its textures). So a zoom-out converts nothing
 * by itself: a full-size texture stays on screen until it re-bakes for its own reasons. A zoom-in below the threshold (or an
 * Enhancement that reads chunk textures being switched on) marks every reduced texture {@link #DIRTY_LOD}, which the bake
 * scheduler re-bakes in its redraw class while the reduced texture stays on screen (zoomRetain's rule: something on screen).
 *
 * <p>Idle sets are pooled per size (at most {@code farLodPoolMax} each; the rest are destroyed on the render thread, which is
 * what gives the memory back: stock never destroys a chunk texture). Off with any pass that reads chunk textures or their
 * depth at texel resolution: ambient occlusion, sun shadows, per-pixel / voxel lighting, relief, reflections, foliage sway,
 * the ground passes, grass blades, the sharp sprite filter, wet blood, god rays, mirrors ({@link #blocked}).
 */
public final class FarLod {
   private FarLod() {
   }

   public static final boolean ON = Config.FAR_LOD && Overrides.enabled();
   /** pzopt dirty bit: the texture's size is coarser than this zoom needs; the scheduler bakes it with the redraws. */
   public static final long DIRTY_LOD = 1L << 22;
   private static final float START_ZOOM = Math.max(0.5F, Config.FAR_LOD_ZOOM_PCT / 100.0F);

   private static final class Set {
      Texture tex;
      Texture depth;
      TextureFBO fbo;
      boolean created;
      boolean dead; // trimmed from the pool before its GL objects were made
      int w;
      int h;
   }

   private static final IdentityHashMap<FBORenderChunk, Set> sets = new IdentityHashMap<>(); // game thread
   private static final HashMap<Long, ArrayList<Set>> pool = new HashMap<>(); // game thread: idle sets by size
   private static final boolean[] active = new boolean[4];
   private static final int[] lastWant = {-1, -1, -1, -1};
   private static long alternateStartMs = -1L;
   private static final boolean[] pendingMark = new boolean[4]; // a zoom-in left coarse textures to re-bake
   private static final IdentityHashMap<FBORenderChunk, Boolean> awaiting = new IdentityHashMap<>(); // marked, not baked yet
   private static int frameMade; // sets made this frame (each costs an allocation and a first touch on the GPU)
   // counters (the periodic FBORenderCell line)
   private static long inPlace, swapped, made, destroyed, marked, bakesFull, bakesReduced;

   /** Game thread, once a frame per player before the bake plan: this frame's state, the coarse textures marked on a zoom-in. */
   public static void frame(int playerIndex) {
      if (playerIndex < 0 || playerIndex >= 4) {
         return;
      }
      long now = System.currentTimeMillis();
      if (alternateStartMs < 0L) {
         alternateStartMs = now;
      }
      boolean on = !blocked() && FarLodPolicy.alternateOn(now, alternateStartMs, Config.DEV_FAR_LOD_ALTERNATE);
      active[playerIndex] = on;
      float zoom = Core.getInstance().getZoom(playerIndex);
      int want = wanted(playerIndex, zoom);
      frameMade = 0;
      trim();
      if (Config.DEV_FAR_LOD_ALTERNATE <= 0) {
         if (lastWant[playerIndex] >= 0 && want != lastWant[playerIndex]) {
            pendingMark[playerIndex] = want < lastWant[playerIndex] || Config.FAR_LOD_CONVERT;
         }
         if (pendingMark[playerIndex]) {
            // zoomed in: the coarse textures re-bake (with farLodConvert, zoomed out: the full-size ones re-bake reduced), a
            // few at a time, the ones on screen first: each may need a new texture set
            pendingMark[playerIndex] = mark(playerIndex, want, Config.FAR_LOD_CONVERT);
         }
      }
      lastWant[playerIndex] = want;
   }

   private static int wanted(int playerIndex, float zoom) {
      return playerIndex >= 0 && playerIndex < 4 && active[playerIndex] ? FarLodPolicy.shiftFor(zoom, START_ZOOM, Config.FAR_LOD_MAX_SHIFT) : 0;
   }

   /** Passes that read a chunk texture or its depth at texel resolution: the reduced size stays off while any is on. */
   static boolean blocked() {
      return CoreGl.active || ChunkAo.enabled() || Config.SUN_SHADOWS || Config.PIXEL_LIGHT || Config.VOXEL_LIGHT || Config.RELIEF || Ssr.active()
         || Config.FOLIAGE_SWAY || Config.GROUND_HEX_TILING || Config.GROUND_MACRO_PCT > 0 || Config.GROUND_HEIGHT_BLEND
         || Config.GROUND_SCATTER || Config.GROUND_TRACKS || Config.GRASS_BLADES || !"stock".equals(Config.SPRITE_FILTER)
         || Config.BLOOD_WET || Config.GOD_RAYS || Config.MIRRORS;
   }

   /**
    * Live textures coarser than {@code want} (and with {@code alsoFiner} finer ones): marked for a re-bake by the scheduler
    * in its redraw class, shown as they are meanwhile. At most {@code 2 * farLodMakePerFrame} wait marked at once, those on
    * screen first. Returns whether any is left unmarked.
    */
   private static boolean mark(int playerIndex, int want, boolean alsoFiner) {
      Map<Integer, FBORenderChunk> live = FBORenderChunkManager.instance.chunks;
      awaiting.keySet().removeIf(rc -> live.get(rc.index) != rc || !FarLodPolicy.mismatch(shiftOf(rc), want, alsoFiner));
      int room = Math.max(1, 2 * Config.FAR_LOD_MAKE_PER_FRAME) - awaiting.size();
      boolean left = false;
      for (int pass = 0; pass < 2; pass++) {
         for (FBORenderChunk rc : live.values()) {
            FBORenderLevels rl = rc.getRenderLevels();
            if (rc.highRes || rl == null || rl.getPlayerIndex() != playerIndex || awaiting.containsKey(rc)
               || rl.isOnScreen(rc.getMinLevel()) != (pass == 0) || !FarLodPolicy.mismatch(shiftOf(rc), want, alsoFiner)) {
               continue;
            }
            if (room <= 0) {
               left = true;
               continue;
            }
            rl.invalidateLevel(rc.getMinLevel(), DIRTY_LOD);
            awaiting.put(rc, Boolean.TRUE);
            room--;
            marked++;
         }
      }
      return left || !awaiting.isEmpty();
   }

   private static int shiftOf(FBORenderChunk rc, Set s) {
      if (s == null || s.w <= 0) {
         return 0;
      }
      int k = 0;
      while ((s.w << k) < rc.w && k < 8) {
         k++;
      }
      return k;
   }

   /** The size shift of a render chunk's textures (0 = stock size). */
   public static int shiftOf(FBORenderChunk rc) {
      return rc == null ? 0 : shiftOf(rc, sets.get(rc));
   }

   /**
    * Game thread, FBORenderCell.renderOneLevel, the bottom level of a texture right before beginRenderChunkLevel: when the
    * texture is about to be made or re-baked, give it the size this zoom wants.
    */
   public static void beforeBake(FBORenderLevels rl, int level, float zoom) {
      FBORenderChunk rc = rl.getFBOForLevel(level, zoom);
      boolean valid = rc != null && rc.w == FBORenderLevels.calculateTextureWidthForLevels(rc.getMinLevel(), rc.getTopLevel(), zoom)
         && rc.h == FBORenderLevels.calculateTextureHeightForLevels(rc.getMinLevel(), rc.getTopLevel(), zoom);
      if (valid && !rl.isDirty(level, zoom)) {
         return; // clean: beginRenderChunkLevel draws it as it is
      }
      int want = wanted(rl.getPlayerIndex(), zoom);
      if (rc != null) {
         awaiting.remove(rc);
      }
      if (!valid) {
         // what beginRenderChunkLevel would do now: a texture made from the pool (or a new one), never shown yet
         fit(rl.getOrCreateFBOForLevel(level, zoom), want);
         return;
      }
      if (shiftOf(rc) == want) {
         return;
      }
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      if (rl.isDirty(level, FBORenderChunk.DIRTY_CREATE, zoom) && !rc.submitted && !m.toRenderThisFrame.contains(rc)) {
         fit(rc, want); // made but never composited: no frame in flight holds its textures
         inPlace++;
         return;
      }
      if (Config.DEV_FAR_LOD_ALTERNATE > 0) {
         return; // the in-run A/B: only new textures take the period's size (no replacement churn in the bake sections)
      }
      if (!available(FarLodPolicy.physical(rc.w, want), FarLodPolicy.physical(rc.h, want))) {
         return; // this frame's new sets are spent: it bakes at its size, a coarse one is marked again later
      }
      // pzopt farLod 2026-11-28 (zoom jumps): the set is swapped inside the live render chunk. The frames in flight recorded
      // the old Texture objects (the composite and compositeMdi take them when they are recorded) and the render thread binds
      // the new framebuffer in stream order (Bind), so no frame draws a half-made texture. Before, the render chunk was freed
      // (stock's wrong-size path) and a new one taken: a full re-create bake, and every freed one stayed in stock's
      // sizeChunkStore with its textures (227 render chunks / 1.4 GB after a 40 s zoom cycle), never trimmed.
      if (fit(rc, want)) {
         swapped++;
      }
   }

   /**
    * Game thread: the render chunk takes a texture set of the size for {@code want}; its bake (queued after this) draws the
    * whole texture. Returns whether the set changed.
    */
   private static boolean fit(FBORenderChunk rc, int want) {
      // a render chunk whose own textures were never made swaps them for nothing; one with made textures only within the
      // frame's budget of new sets (or from the pool)
      if (rc == null || rc.highRes) {
         return false;
      }
      int pw = FarLodPolicy.physical(rc.w, want);
      int ph = FarLodPolicy.physical(rc.h, want);
      Set cur = sets.get(rc);
      if (cur == null) {
         if (pw == rc.w && ph == rc.h) {
            return false; // stock's own textures, already the size
         }
         cur = new Set(); // stock's textures become a pooled set of the full size
         cur.tex = rc.tex;
         cur.depth = rc.depth;
         cur.fbo = rc.isInit ? rc.fbo : null;
         cur.created = cur.fbo != null;
         cur.w = rc.w;
         cur.h = rc.h;
      } else if (cur.w == pw && cur.h == ph) {
         return false;
      }
      if (cur.created && !available(pw, ph)) {
         return false;
      }
      release(cur);
      Set next = take(pw, ph);
      if (next == null) {
         next = new Set();
         next.w = pw;
         next.h = ph;
         next.tex = new Texture(pw, ph, 16, true);
         next.tex.setNameOnly("FBORenderChunk.tex");
         next.depth = new Texture(pw, ph, 512, true);
         next.depth.setNameOnly("FBORenderChunk.depth");
         made++;
         if (cur.created) {
            frameMade++;
         }
      }
      rc.tex = next.tex;
      rc.depth = next.depth;
      rc.isInit = true; // stock's init() would make them at the nominal size; the set is made below or already is
      // the framebuffer is bound to the render chunk on the render thread, ahead of the bake's FBORenderChunkStart in the
      // stream: a frame still in flight on the render thread keeps the old one (pzopt farLod 2026-11-28, zoom jumps)
      Bind c = new Bind();
      c.set = next;
      c.rc = rc;
      SpriteRenderer.instance.drawGeneric(c);
      sets.put(rc, next);
      return true;
   }

   private static long key(int w, int h) {
      return (long)w << 32 | h & 0xFFFFFFFFL;
   }

   private static Set take(int w, int h) {
      ArrayList<Set> l = pool.get(key(w, h));
      return l == null || l.isEmpty() ? null : l.remove(l.size() - 1);
   }

   /** Whether a set of this size can be had this frame: from the pool, or new within farLodMakePerFrame. */
   private static boolean available(int w, int h) {
      ArrayList<Set> l = pool.get(key(w, h));
      return l != null && !l.isEmpty() || frameMade < Config.FAR_LOD_MAKE_PER_FRAME;
   }

   private static void release(Set s) {
      pool.computeIfAbsent(key(s.w, s.h), k -> new ArrayList<>()).add(s);
   }

   /** Once a frame: pooled sets past farLodPoolMax per size destroyed, at most farLodMakePerFrame made ones a frame. */
   private static void trim() {
      int budget = Math.max(1, Config.FAR_LOD_MAKE_PER_FRAME);
      for (ArrayList<Set> l : pool.values()) {
         while (l.size() > Math.max(0, Config.FAR_LOD_POOL_MAX) && budget > 0) {
            Set d = l.remove(0);
            d.dead = true;
            if (d.created) {
               Destroy c = new Destroy();
               c.set = d;
               SpriteRenderer.instance.drawGeneric(c);
               budget--;
            }
            destroyed++;
         }
      }
   }

   /**
    * Render thread: the set's GL objects when it has none yet (as FBORenderChunk.init makes them, at the set's size), then the
    * render chunk gets its FBO unless a later swap of this frame took another set.
    */
   private static final class Bind extends TextureDraw.GenericDrawer {
      Set set;
      FBORenderChunk rc;

      @Override
      public void render() {
         Set s = this.set;
         if (s.dead && !s.created) {
            this.set = null;
            this.rc = null;
            return;
         }
         if (!s.created) {
            long t0 = System.nanoTime();
            s.depth.TexDeferedCreation(s.w, s.h, 512);
            s.tex.TexDeferedCreation(s.w, s.h, 16);
            s.fbo = new TextureFBO(s.tex, s.depth, false);
            s.created = true;
            long dt = System.nanoTime() - t0;
            createdGl++;
            createNs += dt;
            createNsMax = Math.max(createNsMax, dt);
         }
         if (this.rc.tex == s.tex) {
            this.rc.fbo = s.fbo;
         }
         this.set = null;
         this.rc = null;
      }
   }

   /** Render thread: a pooled set past farLodPoolMax (no frame holds it: it was idle in a pool before it came here). */
   private static final class Destroy extends TextureDraw.GenericDrawer {
      Set set;

      @Override
      public void render() {
         Set s = this.set;
         this.set = null;
         if (s != null && s.fbo != null) {
            long t0 = System.nanoTime();
            destroyedGl++;
            s.fbo.destroy(); // the FBO and both textures
            s.fbo = null;
            long dt = System.nanoTime() - t0;
            destroyNs += dt;
            destroyNsMax = Math.max(destroyNsMax, dt);
         }
      }
   }

   private static boolean biasSet; // render thread: the texture units carry a LOD bias for this bake

   /**
    * Render thread, TextureDraw FBORenderChunkStart (the chunk's FBO bound): a reduced texture's viewport, and a LOD bias of
    * minus the shift on the first texture units. The tiles' colour and depth maps are mipmapped (TextureID: trilinear);
    * drawn at half the size they would sample their level 1, and a floor overlay's depth (road markings, the grass-to-road
    * blends: tileWithDepth.frag, gl_FragDepth from the sprite's depth map) averaged with its empty neighbours lost the depth
    * test against the floor under it. With the bias every sprite samples the level it samples at full size.
    */
   public static void chunkStartRender() {
      FBORenderChunk rc = FBORenderChunkManager.instance.renderThreadCurrent;
      if (rc == null || rc.fbo == null || rc.highRes) {
         return;
      }
      // the bound framebuffer's size, not rc.tex: the game thread may already have swapped rc.tex for a later frame
      int tw = rc.fbo.getWidth();
      int th = rc.fbo.getHeight();
      if (tw > 0 && th > 0 && (tw != rc.w || th != rc.h)) {
         GL11.glViewport(0, 0, tw, th); // the ortho projection stays in the nominal units (Core.StartFrameFlipY)
         if (Config.FAR_LOD_TEXEL_CENTRE && !Core.getInstance().projectionMatrixStack.isEmpty()) {
            // a texel of the reduced texture covers 2 x 2 nominal units: its centre sits on a corner between four texels of
            // every tile, where the bilinear depth maps mix a floor overlay's thin marks with their empty (0) neighbours and
            // the marks lose the depth test against the floor (road lines, grass-to-road blends). Moved by half a nominal
            // unit the centre lands on a tile texel's centre and reads the depth the full-size bake reads there.
            Core.getInstance().projectionMatrixStack.peek().translate(0.5F, 0.5F, 0.0F);
         }
         if (Config.FAR_LOD_LOD_BIAS) {
            int shift = 0;
            while ((tw << shift) < rc.w && shift < 8) {
               shift++;
            }
            lodBias(-shift);
            biasSet = true;
         }
      }
   }

   /** Render thread, TextureDraw FBORenderChunkEnd: the units' LOD bias back to 0. */
   public static void chunkEndRender() {
      if (biasSet) {
         biasSet = false;
         lodBias(0.0F);
      }
   }

   private static void lodBias(float bias) {
      // (2026-11-28: leaving the colour unit 0 unbiased changed nothing measurable in the comparison captures, flv9-*)
      for (int unit = 0; unit < 4; unit++) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
         GL11.glTexEnvf(GL14.GL_TEXTURE_FILTER_CONTROL, GL14.GL_TEXTURE_LOD_BIAS, bias);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   /** GPU section name of a bake of the current render chunk ("bake"): "bake.lod" when its textures are reduced. */
   public static String section(String name) {
      if (!ON) {
         return name;
      }
      FBORenderChunk rc = FBORenderChunkManager.instance.renderChunk;
      return rc != null && shiftOf(rc) > 0 ? "bake.lod" : name;
   }

   /** The sub-section that unbinds and builds the mipmaps, under the bake section {@link #section} named. */
   public static String endSection(String bakeSection) {
      return "bake.lod".equals(bakeSection) ? "bake.lod.end" : "bake.end";
   }

   /** Game thread: a bake starts (counters). */
   public static void baked(FBORenderChunk rc) {
      if (shiftOf(rc) > 0) {
         bakesReduced++;
      } else {
         bakesFull++;
      }
   }

   /** The periodic log line: live textures by size and their memory, the conversions so far. */
   public static String stats() {
      int full = 0, reduced = 0;
      long bytes = 0L, stockBytes = 0L;
      int mips = Math.max(0, Config.BAKE_MIP_LEVELS);
      for (FBORenderChunk rc : FBORenderChunkManager.instance.chunks.values()) {
         Set s = sets.get(rc);
         int w = s == null ? rc.w : s.w, h = s == null ? rc.h : s.h;
         if (w < rc.w) {
            reduced++;
         } else {
            full++;
         }
         bytes += FarLodPolicy.bytes(w, h, mips);
         stockBytes += FarLodPolicy.bytes(rc.w, rc.h, mips);
      }
      int pooled = 0;
      long pooledBytes = 0L;
      for (ArrayList<Set> l : pool.values()) {
         for (Set s : l) {
            pooled++;
            pooledBytes += s.created ? FarLodPolicy.bytes(s.w, s.h, mips) : 0L;
         }
      }
      return "farLod: live full=" + full + " reduced=" + reduced + " " + (bytes >> 20) + " MiB (stock size " + (stockBytes >> 20)
         + " MiB) pooled sets=" + pooled + " " + (pooledBytes >> 20) + " MiB | bakes full=" + bakesFull + " reduced=" + bakesReduced
         + " | in place=" + inPlace + " swapped=" + swapped + " made=" + made + " destroyed=" + destroyed + " marked=" + marked
         + " destroyed on GL=" + destroyedGl + " | GL create n=" + createdGl + " mean=" + (createdGl == 0 ? 0 : createNs / createdGl / 1000)
         + " max=" + createNsMax / 1000 + " us, destroy mean=" + (destroyedGl == 0 ? 0 : destroyNs / destroyedGl / 1000) + " max=" + destroyNsMax / 1000
         + " us | " + storeStats(mips) + " active=" + active[0] + " want=" + lastWant[0];
   }

   private static volatile long destroyedGl, createdGl, createNs, createNsMax, destroyNs, destroyNsMax; // render thread

   /** Stock's idle render chunks (FBORenderChunkManager.sizeChunkStore + toRecycle, package-private): count and texture memory. */
   private static String storeStats(int mips) {
      try {
         FBORenderChunkManager m = FBORenderChunkManager.instance;
         java.lang.reflect.Field fs = FBORenderChunkManager.class.getDeclaredField("sizeChunkStore");
         java.lang.reflect.Field fr = FBORenderChunkManager.class.getDeclaredField("toRecycle");
         fs.setAccessible(true);
         fr.setAccessible(true);
         int n = 0;
         long b = 0L;
         for (Object o : ((Map<?, ?>)fs.get(m)).values()) {
            for (Object x : (java.util.List<?>)o) {
               FBORenderChunk rc = (FBORenderChunk)x;
               Set st = sets.get(rc);
               n++;
               b += rc.isInit ? FarLodPolicy.bytes(st == null ? rc.w : st.w, st == null ? rc.h : st.h, mips) : 0L;
            }
         }
         int r = ((java.util.List<?>)fr.get(m)).size();
         return "stock store " + n + " (" + (b >> 20) + " MiB) recycling " + r + " sets known " + sets.size();
      } catch (ReflectiveOperationException | RuntimeException e) {
         return "stock store ? (" + e + ")";
      }
   }
}
