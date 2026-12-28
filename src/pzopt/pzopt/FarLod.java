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

   /** chunkShrink: the bakes stay full size and the finished pictures shrink ({@link #shrinkFrame}); without it farLod's small bakes. */
   public static final boolean SHRINK = Config.CHUNK_SHRINK && Overrides.enabled();
   public static final boolean ON = (Config.FAR_LOD || Config.CHUNK_SHRINK) && Overrides.enabled();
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
      int dw; // chunkShrink: the depth's own size (0 = the colour's)
      int dh;
      boolean shrunk; // chunkShrink: holds the full picture's mip levels 1 and 2 as its 0 and 1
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
      if (SHRINK) {
         shrinkFrame(playerIndex);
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
         || Config.GROUND_SCATTER || Config.GROUND_TRACKS || Config.GRASS_REAL || !"stock".equals(Config.SPRITE_FILTER)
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

   /** The size shift a bake of this render chunk draws at (0 = stock size). */
   public static int shiftOf(FBORenderChunk rc) {
      return rc == null || SHRINK ? 0 : shiftOf(rc, sets.get(rc)); // chunkShrink: what draws into a picture draws at full size
   }

   /**
    * Game thread, FBORenderCell.renderOneLevel, the bottom level of a texture right before beginRenderChunkLevel: when the
    * texture is about to be made or re-baked, give it the size this zoom wants.
    */
   public static void beforeBake(FBORenderLevels rl, int level, float zoom) {
      if (SHRINK) {
         shrinkBeforeBake(rl, level, zoom);
         return;
      }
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
      BakeSame.relit(rc.index); // bakeSkipSame, as in give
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
      if (l == null || l.isEmpty()) {
         return null;
      }
      int i = l.size() - 1;
      while (SHRINK && i > 0 && !l.get(i).created) { // chunkShrink: one that has its GL objects first
         i--;
      }
      return l.remove(i);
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
      int budget = Math.max(1, SHRINK ? Config.CHUNK_SHRINK_PER_FRAME : Config.FAR_LOD_MAKE_PER_FRAME);
      for (ArrayList<Set> l : pool.values()) {
         while (l.size() > Math.max(0, SHRINK ? Config.CHUNK_SHRINK_POOL : Config.FAR_LOD_POOL_MAX) && budget > 0) {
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
            create(s);
         }
         if (this.rc.tex == s.tex) {
            this.rc.fbo = s.fbo;
         }
         this.set = null;
         this.rc = null;
      }
   }

   /** Render thread: the set's GL objects. */
   private static void create(Set s) {
      long t0 = System.nanoTime();
      s.depth.TexDeferedCreation(s.dw > 0 ? s.dw : s.w, s.dw > 0 ? s.dh : s.h, 512);
      s.tex.TexDeferedCreation(s.w, s.h, 16);
      if (s.shrunk) { // chunkShrink: levels 1 and 2 of the full picture, nothing else (glTexImage2D: the texture is bound by its creation)
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, s.tex.getID());
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA, s.w >> 1, s.h >> 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer)null);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL, 1);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
         Texture.lastTextureID = -1;
      }
      s.fbo = new TextureFBO(s.tex, s.depth, false);
      s.created = true;
      long dt = System.nanoTime() - t0;
      createdGl++;
      createNs += dt;
      createNsMax = Math.max(createNsMax, dt);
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

   private static int linear; // render thread: chunkShrink, the sampler trees are drawn into a small picture with
   private static boolean linearBound;

   private static final HashMap<Long, Set> scratch = new HashMap<>(); // render thread: chunkShrink, the full-size target every bake of a small picture draws into, by size
   private static Set scratchNow; // the one this bake draws into
   private static volatile long scratchBakes;

   /** Render thread, FBORenderChunkManager.renderThreadChunkStart: FBORenderChunk.beginRenderThread, a small picture's bake into the shared full-size target. */
   public static void beginRenderThread(FBORenderChunk rc, boolean clear) {
      TextureFBO f = rc.fbo;
      if (!SHRINK || !clear || rc.highRes || f == null || ((Texture)f.getTexture()).getWidth() >= rc.w) {
         rc.beginRenderThread(clear);
         return;
      }
      Set s = scratch.computeIfAbsent(key(rc.w, rc.h), k -> newFull(rc));
      if (!s.created) {
         create(s);
      }
      scratchNow = s;
      s.fbo.startDrawing(true, true);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_ALWAYS);
      GL11.glDepthMask(true);
      GL11.glClearDepth(1.0);
      GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
      zombie.core.opengl.GLStateRenderThread.DepthFunc.restore();
      zombie.core.opengl.GLStateRenderThread.DepthMask.restore();
      zombie.core.opengl.GLStateRenderThread.DepthTest.restore();
   }

   private static int halveProgram; // render thread; -1 = failed, the blits do it
   private static int halveVao;

   /**
    * Render thread: the full-size picture {@code f}, halved into {@code tex} / {@code depth} (framebuffer {@code to}): one draw for
    * both, the colour the mean of four texels (a bilinear read at their corner), the depth one of the four, then the one mip level under
    * it; a full-size depth gets a second draw. As a draw, not a copy: measured cheaper on NVIDIA, in the bake and in the composite.
    */
   private static void halve(Set f, Texture tex, Texture depth, TextureFBO to) {
      int w = tex.getWidth(), h = tex.getHeight();
      boolean half = depth.getWidth() == w;
      if (!Config.DEV_CHUNK_SHRINK_BLIT && halveProgram >= 0 && (halveProgram > 0 || compileHalve())) {
         int program = FinishPass.save();
         org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, to.getBufferId());
         GL11.glViewport(0, 0, w, h);
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDisable(GL11.GL_ALPHA_TEST); // else an empty texel would keep the old picture's
         GL11.glEnable(GL11.GL_DEPTH_TEST);
         GL11.glDepthFunc(GL11.GL_ALWAYS);
         GL11.glDepthMask(true);
         GL11.glColorMask(true, true, true, true);
         org.lwjgl.opengl.GL20.glUseProgram(halveProgram);
         org.lwjgl.opengl.GL20.glUniform1i(halveStep, 2);
         org.lwjgl.opengl.GL30.glBindVertexArray(halveVao);
         org.lwjgl.opengl.GL45.glBindTextureUnit(0, f.tex.getID());
         org.lwjgl.opengl.GL45.glBindTextureUnit(1, f.depth.getID());
         org.lwjgl.opengl.GL33.glBindSampler(0, linearSampler());
         if (!half) {
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
         }
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
         if (!half) {
            org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, depthTarget(depth));
            GL11.glViewport(0, 0, depth.getWidth(), depth.getHeight());
            GL11.glDepthMask(true);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            org.lwjgl.opengl.GL20.glUniform1i(halveStep, 1);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
         }
         org.lwjgl.opengl.GL33.glBindSampler(0, 0);
         org.lwjgl.opengl.GL30.glBindVertexArray(0);
         org.lwjgl.opengl.GL45.glBindTextureUnit(1, 0);
         GL11.glEnable(GL11.GL_SCISSOR_TEST);
         org.lwjgl.opengl.GL30.glBindFramebuffer(org.lwjgl.opengl.GL30.GL_FRAMEBUFFER, TextureFBO.lastID);
         org.lwjgl.opengl.GL45.glGenerateTextureMipmap(tex.getID());
         FinishPass.restore(program);
         SpriteRenderer.ringBuffer.shaderChangedTexture1();
         return;
      }
      GL11.glDisable(GL11.GL_SCISSOR_TEST); // a blit obeys it; the world's frame starts with it on
      org.lwjgl.opengl.GL45.glBlitNamedFramebuffer(f.fbo.getBufferId(), to.getBufferId(), 0, 0, f.w, f.h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
      int target = half ? to.getBufferId() : depthTarget(depth);
      org.lwjgl.opengl.GL45.glBlitNamedFramebuffer(f.fbo.getBufferId(), target, 0, 0, f.w, f.h, 0, 0, depth.getWidth(), depth.getHeight(), GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
      GL11.glEnable(GL11.GL_SCISSOR_TEST);
      org.lwjgl.opengl.GL45.glGenerateTextureMipmap(tex.getID());
   }

   private static int depthOnly, halveStep;

   /** A framebuffer is as large as its smallest attachment: a full-size depth is written through one of its own. */
   private static int depthTarget(Texture depth) {
      if (depthOnly == 0) {
         depthOnly = org.lwjgl.opengl.GL45.glCreateFramebuffers();
         org.lwjgl.opengl.GL45.glNamedFramebufferDrawBuffer(depthOnly, GL11.GL_NONE);
      }
      org.lwjgl.opengl.GL45.glNamedFramebufferTexture(depthOnly, org.lwjgl.opengl.GL30.GL_DEPTH_ATTACHMENT, depth.getID(), 0);
      return depthOnly;
   }

   private static int linearSampler() {
      if (linear == 0) {
         linear = org.lwjgl.opengl.GL33.glGenSamplers();
         org.lwjgl.opengl.GL33.glSamplerParameteri(linear, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
         org.lwjgl.opengl.GL33.glSamplerParameteri(linear, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      }
      return linear;
   }

   static final String HALVE_VERT = "#version 330\nvoid main() {\n   gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0);\n}\n";

   /** STEP 2: a texel of the half-size picture out of its four; STEP 1: the depth one to one (its colour goes nowhere). */
   static final String HALVE_FRAG = "#version 330\nuniform sampler2D DIFFUSE;\nuniform sampler2D DEPTH;\nuniform int STEP;\nlayout(location = 0) out vec4 colour;\nvoid main() {\n"
      + "   ivec2 p = ivec2(gl_FragCoord.xy) * STEP;\n   colour = textureLod(DIFFUSE, vec2(p + 1) / vec2(textureSize(DIFFUSE, 0)), 0.0);\n"
      + "   gl_FragDepth = texelFetch(DEPTH, p + ivec2(STEP - 1), 0).r;\n}\n";

   private static boolean compileHalve() {
      int vs = shader(org.lwjgl.opengl.GL20.GL_VERTEX_SHADER, HALVE_VERT);
      int fs = shader(org.lwjgl.opengl.GL20.GL_FRAGMENT_SHADER, HALVE_FRAG);
      int p = org.lwjgl.opengl.GL20.glCreateProgram();
      org.lwjgl.opengl.GL20.glAttachShader(p, vs);
      org.lwjgl.opengl.GL20.glAttachShader(p, fs);
      org.lwjgl.opengl.GL20.glLinkProgram(p);
      org.lwjgl.opengl.GL20.glDeleteShader(vs);
      org.lwjgl.opengl.GL20.glDeleteShader(fs);
      if (org.lwjgl.opengl.GL20.glGetProgrami(p, org.lwjgl.opengl.GL20.GL_LINK_STATUS) == 0) {
         Log.warn("chunkShrink: the halving program does not link, blits instead: " + org.lwjgl.opengl.GL20.glGetProgramInfoLog(p));
         org.lwjgl.opengl.GL20.glDeleteProgram(p);
         halveProgram = -1;
         return false;
      }
      org.lwjgl.opengl.GL41.glProgramUniform1i(p, org.lwjgl.opengl.GL20.glGetUniformLocation(p, "DIFFUSE"), 0);
      org.lwjgl.opengl.GL41.glProgramUniform1i(p, org.lwjgl.opengl.GL20.glGetUniformLocation(p, "DEPTH"), 1);
      halveStep = org.lwjgl.opengl.GL20.glGetUniformLocation(p, "STEP");
      halveVao = org.lwjgl.opengl.GL45.glCreateVertexArrays();
      halveProgram = p;
      return true;
   }

   private static int shader(int type, String source) {
      int s = org.lwjgl.opengl.GL20.glCreateShader(type);
      org.lwjgl.opengl.GL20.glShaderSource(s, source);
      org.lwjgl.opengl.GL20.glCompileShader(s);
      return s;
   }

   /**
    * Render thread, FBORenderChunkManager.renderThreadChunkEnd: FBORenderChunk.endRenderThread with the texture that was drawn into.
    * The game thread may have given rc.tex another one for a later frame already; stock's line would then build the mipmaps of that.
    */
   public static void endRenderThread(FBORenderChunk rc) {
      Set s = scratchNow;
      if (s != null) {
         scratchNow = null;
         s.fbo.endDrawing();
         halve(s, (Texture)rc.fbo.getTexture(), (Texture)rc.fbo.getDepthTexture(), rc.fbo);
         scratchBakes++;
         if (Config.DEV_CHUNK_SHRINK_ALTERNATE > 0) {
            keepTwin(rc, s);
         }
         return;
      }
      Texture t = (Texture)rc.fbo.getTexture();
      rc.fbo.endDrawing();
      if (zombie.debug.DebugOptions.instance.fboRenderChunk.mipMaps.getValue() && !rc.highRes) {
         t.bind();
         org.lwjgl.opengl.GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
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
      if (rc == null || rc.fbo == null || rc.highRes || scratchNow != null) {
         return;
      }
      // the bound framebuffer's size, not rc.tex: the game thread may already have swapped rc.tex for a later frame
      int tw = rc.fbo.getWidth();
      int th = rc.fbo.getHeight();
      if (tw > 0 && th > 0 && (tw != rc.w || th != rc.h)) {
         GL11.glViewport(0, 0, tw, th); // the ortho projection stays in the nominal units (Core.StartFrameFlipY)
         if (SHRINK) {
            org.lwjgl.opengl.GL33.glBindSampler(0, linearSampler());
            linearBound = true;
            return;
         }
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
      if (linearBound) {
         linearBound = false;
         org.lwjgl.opengl.GL33.glBindSampler(0, 0);
      }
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
      return (SHRINK ? shrinkStats() : "") + "farLod: live full=" + full + " reduced=" + reduced + " " + (bytes >> 20) + " MiB (stock size " + (stockBytes >> 20)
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

   // ---------------------------------------------------------------------------------------------------- chunkShrink (2026-12-27)
   //
   // The composite reads a chunk picture trilinearly (GL_LINEAR_MIPMAP_LINEAR, glGenerateMipmap's box chain): from zoom 2 on its
   // level of detail is 1 or more, so level 0 is never read. So a bake at such a zoom draws at full size as always, but into one
   // scratch target shared by all pictures of that size, and the picture keeps what the composite would read: a texture of half
   // the side (the old level 1: a linear 2:1 blit is the mean of four texels, the colours being premultiplied) with one mip level
   // under it (the old level 2). The depth has no levels and is read with one nearest texel: kept at full size
   // (chunkShrinkDepth=full, the picture is then exact) or one of each four texels (half). Full-size pictures left from before the
   // zoom-out shrink by a copy, a few a frame. Trees that reach into a finished picture are drawn into the small one
   // ({@link #takesTrees}); every other re-bake draws the whole picture again anyway. Zooming in under 2 marks the small pictures on
   // screen for a full-size bake (DIRTY_LOD).

   private static final java.util.ArrayDeque<FBORenderChunk> pending = new java.util.ArrayDeque<>(); // full-size pictures left from before the zoom-out
   private static final long ZOOM_SETTLE_MS = 400L; // a wheel spin through zoom 2 converts nothing
   private static final java.util.concurrent.ConcurrentHashMap<FBORenderChunk, Set> twins = new java.util.concurrent.ConcurrentHashMap<>(); // devChunkShrinkAlternate: every small picture's full-size one, as the bake left it
   private static final long[] wideSince = new long[4];
   private static long storeScanMs;
   private static int smallLive;
   private static long shrunkN, grown, setsChanged, stripped;
   private static volatile long copyN, copyNs, copyNsMax;
   static volatile boolean renderedSmall = true; // render thread: the side the frame's composite read
   private static boolean sideSmall = true;

   /** Whether this machine and these settings allow the small pictures. */
   private static boolean shrinkBlocked() {
      return blocked() || Config.BAKE_MIP_LEVELS == 1 || !Config.COMPOSITE_CULL.isEmpty() || Config.COMPOSITE_MASKED || Config.COMPOSITE_MESH || Config.GL_NO_SYNC
         || !GlModern.available();
   }

   private static void shrinkFrame(int p) {
      long now = System.currentTimeMillis();
      int want = shrinkBlocked() ? 0 : FarLodPolicy.shiftFor(Core.getInstance().getZoom(p), 2.0F, 1);
      active[p] = want > 0;
      frameMade = 0;
      trim();
      int last = lastWant[p];
      lastWant[p] = want;
      if (Config.DEV_CHUNK_SHRINK_ALTERNATE > 0) {
         sideSmall = (zombie.iso.IsoCamera.frameState.frameCount / Config.DEV_CHUNK_SHRINK_ALTERNATE & 1) == 0;
         SpriteRenderer.instance.drawGeneric(sideSmall ? SMALL_SIDE : FULL_SIDE);
      }
      if (want == 0) {
         if (smallLive > 0) {
            grow(p);
         }
         return;
      }
      if (last != 1) { // zoomed out: every full-size picture of this view may shrink
         wideSince[p] = now;
         pending.removeIf(rc -> !shrinkable(rc));
         for (FBORenderChunk rc : FBORenderChunkManager.instance.chunks.values()) {
            FBORenderLevels rl = rc.getRenderLevels();
            if (rl != null && rl.getPlayerIndex() == p && !small(rc) && !pending.contains(rc)) {
               pending.add(rc);
            }
         }
      }
      if (now - wideSince[p] < ZOOM_SETTLE_MS) {
         return;
      }
      if (now - storeScanMs > 500L) {
         storeScanMs = now;
         strip();
      }
      int budget = Config.CHUNK_SHRINK_PER_FRAME;
      while (budget > 0 && !pending.isEmpty()) {
         FBORenderChunk rc = pending.poll();
         if (shrinkable(rc) && shrink(rc)) {
            budget--; // a new small set: its allocation is what costs, not the copy
         }
      }
   }

   /** A live full-size picture of a view that is zoomed out. */
   private static boolean shrinkable(FBORenderChunk rc) {
      FBORenderLevels rl = rc.getRenderLevels();
      return rl != null && !rc.highRes && FBORenderChunkManager.instance.chunks.get(rc.index) == rc && lastWant[rl.getPlayerIndex()] == 1 && !small(rc)
         && rc.w >= 64 && rc.h >= 64;
   }

   /** Game thread: whether the picture is at half size now (nothing may draw into it). */
   public static boolean small(FBORenderChunk rc) {
      Set s = sets.get(rc);
      return s != null && s.shrunk;
   }

   /**
    * Game thread: whether trees may be drawn on top of the finished picture (treeAppend). A small one takes them too: a texel of it
    * covers four of the bake's units and its centre is the corner between them, so with a bilinear read ({@link #chunkStartRender}
    * binds a sampler) each texel gets the mean of the four the full-size draw would have made. Not with the depth kept at full size:
    * a framebuffer is as large as its smaller part.
    */
   public static boolean takesTrees(FBORenderChunk rc) {
      return !small(rc) || !"full".equals(Config.CHUNK_SHRINK_DEPTH) && Config.DEV_CHUNK_SHRINK_ALTERNATE == 0; // (the dev twin would miss them)
   }

   /** Game thread: a view is zoomed out and its pictures shrink (renderChunkTopUp rests: the sets they leave are its stock). */
   public static boolean shrinking() {
      return active[0] || active[1] || active[2] || active[3];
   }

   /** The textures a render chunk has now, as a set. */
   private static Set current(FBORenderChunk rc) {
      Set s = sets.get(rc);
      if (s == null) { // stock's own pair, of whatever size it really has
         s = new Set();
         s.tex = rc.tex;
         s.depth = rc.depth;
         s.fbo = rc.isInit ? rc.fbo : null;
         s.created = s.fbo != null;
         s.w = rc.tex.getWidth();
         s.h = rc.tex.getHeight();
         s.shrunk = s.w < rc.w; // one the last world left
      }
      return s;
   }

   private static void give(FBORenderChunk rc, Set s) {
      BakeSame.relit(rc.index); // bakeSkipSame: a pooled set may come back to this render chunk with another chunk's picture in it
      rc.tex = s.tex;
      rc.depth = s.depth;
      rc.isInit = true;
      Set had = sets.put(rc, s);
      smallLive += (s.shrunk ? 1 : 0) - (had != null && had.shrunk ? 1 : 0);
   }

   private static Set newSmall(FBORenderChunk rc) {
      Set to = new Set();
      to.shrunk = true;
      to.w = rc.w >> 1;
      to.h = rc.h >> 1;
      boolean full = "full".equals(Config.CHUNK_SHRINK_DEPTH);
      to.dw = full ? rc.w : to.w;
      to.dh = full ? rc.h : to.h;
      to.tex = new Texture(to.w, to.h, 16, true);
      to.tex.setNameOnly("FBORenderChunk.tex");
      to.depth = new Texture(to.dw, to.dh, 512, true);
      to.depth.setNameOnly("FBORenderChunk.depth");
      made++;
      return to;
   }

   private static Set newFull(FBORenderChunk rc) {
      Set s = new Set();
      s.w = rc.w;
      s.h = rc.h;
      s.tex = new Texture(rc.w, rc.h, 16, true);
      s.tex.setNameOnly("FBORenderChunk.tex");
      s.depth = new Texture(rc.w, rc.h, 512, true);
      s.depth.setNameOnly("FBORenderChunk.depth");
      made++;
      return s;
   }

   /** Returns whether a new small set had to be made. */
   private static boolean shrink(FBORenderChunk rc) {
      boolean fresh = false;
      Set from = current(rc);
      Set to = take(rc.w >> 1, rc.h >> 1);
      if (to == null) {
         to = newSmall(rc);
         fresh = true;
      }
      Shrink c = new Shrink();
      c.from = from;
      c.to = to;
      c.rc = rc;
      GpuSections.begin("shrink");
      SpriteRenderer.instance.drawGeneric(c);
      GpuSections.end("shrink");
      give(rc, to);
      release(from);
      shrunkN++;
      return fresh;
   }

   /** Game thread, before a bake: the picture gets a set of the size this zoom reads (its own, a pooled one, a new one). */
   private static void shrinkBeforeBake(FBORenderLevels rl, int level, float zoom) {
      FBORenderChunk rc = rl.getFBOForLevel(level, zoom);
      boolean valid = rc != null && rc.w == FBORenderLevels.calculateTextureWidthForLevels(rc.getMinLevel(), rc.getTopLevel(), zoom)
         && rc.h == FBORenderLevels.calculateTextureHeightForLevels(rc.getMinLevel(), rc.getTopLevel(), zoom);
      if (valid && !rl.isDirty(level, zoom)) {
         return;
      }
      if (!valid) {
         rc = rl.getOrCreateFBOForLevel(level, zoom);
      }
      awaiting.remove(rc);
      if (rc.highRes) {
         return;
      }
      boolean wantSmall = lastWant[rl.getPlayerIndex()] == 1 && rc.w >= 64 && rc.h >= 64;
      Set cur = sets.get(rc);
      boolean had = cur != null || rc.isInit;
      if (had && (cur != null ? cur.shrunk : rc.tex.getWidth() < rc.w) == wantSmall) {
         return;
      }
      if (!had && !wantSmall && pool.getOrDefault(key(rc.w, rc.h), NONE).isEmpty()) {
         return; // stock's own init at the bake
      }
      Set old = had ? current(rc) : null;
      Set s = wantSmall ? take(rc.w >> 1, rc.h >> 1) : take(rc.w, rc.h);
      if (s == null) {
         s = wantSmall ? newSmall(rc) : newFull(rc);
      }
      bind(rc, s);
      if (old != null) {
         release(old);
         setsChanged++;
      }
   }

   private static final ArrayList<Set> NONE = new ArrayList<>();

   private static void bind(FBORenderChunk rc, Set s) {
      give(rc, s);
      Bind c = new Bind();
      c.set = s;
      c.rc = rc;
      SpriteRenderer.instance.drawGeneric(c);
   }

   /** Zoomed in under 2: the small pictures on screen are marked for a full-size bake, a few at a time. */
   private static void grow(int p) {
      Map<Integer, FBORenderChunk> live = FBORenderChunkManager.instance.chunks;
      awaiting.keySet().removeIf(rc -> live.get(rc.index) != rc || !small(rc) || !rc.getRenderLevels().isOnScreen(rc.getMinLevel()));
      // nearest to the player first: while the zoom motion runs the outer ones leave the screen before their turn and keep their small picture
      zombie.characters.IsoPlayer player = zombie.characters.IsoPlayer.players[p];
      if (player == null) {
         return;
      }
      float px = player.getX() / 8.0F - 0.5F, py = player.getY() / 8.0F - 0.5F;
      for (int room = Config.CHUNK_SHRINK_GROW_PER_FRAME - awaiting.size(); room > 0; room--) {
         FBORenderChunk best = null;
         float bestD = Float.MAX_VALUE;
         for (FBORenderChunk rc : live.values()) {
            FBORenderLevels rl = rc.getRenderLevels();
            if (rl == null || rl.getPlayerIndex() != p || !small(rc) || awaiting.containsKey(rc) || !rl.isOnScreen(rc.getMinLevel())) {
               continue;
            }
            float dx = rc.chunk.wx - px, dy = rc.chunk.wy - py, d = dx * dx + dy * dy;
            if (d < bestD) {
               bestD = d;
               best = rc;
            }
         }
         if (best == null) {
            return;
         }
         best.getRenderLevels().invalidateLevel(best.getMinLevel(), DIRTY_LOD);
         awaiting.put(best, Boolean.TRUE);
         grown++;
      }
   }

   /** Zoomed out: stock's idle render chunks give their full-size textures back (getFullRenderChunk makes new Texture objects, the bake takes a pooled set). */
   private static void strip() {
      try {
         if (storeField == null) {
            storeField = FBORenderChunkManager.class.getDeclaredField("sizeChunkStore");
            storeField.setAccessible(true);
         }
         for (Object o : ((Map<?, ?>)storeField.get(FBORenderChunkManager.instance)).values()) {
            for (Object x : (java.util.List<?>)o) {
               FBORenderChunk rc = (FBORenderChunk)x;
               Set s = sets.get(rc);
               if (rc.tex == null || rc.highRes || rc.submitted || s == null && !rc.isInit || s != null && s.shrunk) {
                  continue;
               }
               Set f = current(rc);
               if (f.fbo == null && s == null) {
                  continue; // still on its way through the render thread
               }
               release(f);
               sets.remove(rc);
               rc.tex = null;
               rc.depth = null;
               rc.fbo = null;
               rc.isInit = false;
               stripped++;
            }
         }
      } catch (ReflectiveOperationException e) {
         storeScanMs = Long.MAX_VALUE;
         Log.warn("chunkShrink: the store's textures stay: " + e);
      }
   }

   private static java.lang.reflect.Field storeField;

   /** pzopt.WorldExit (game thread): the render chunks of this world are gone; the pooled sets serve the next one. */
   static void worldExit() {
      pending.clear();
      twins.clear();
      awaiting.clear();
      sets.clear();
      smallLive = 0;
      java.util.Arrays.fill(lastWant, -1);
      java.util.Arrays.fill(active, false);
   }

   // devChunkShrinkAlternate: the composite of this frame

   private static Set shown(FBORenderChunk rc) {
      return Config.DEV_CHUNK_SHRINK_ALTERNATE > 0 && !sideSmall && small(rc) ? twins.get(rc) : null;
   }

   /** Render thread, devChunkShrinkAlternate: the finished full-size picture with stock's mip chain, kept beside the small one. */
   private static void keepTwin(FBORenderChunk rc, Set full) {
      org.lwjgl.opengl.GL45.glGenerateTextureMipmap(full.tex.getID());
      Set t = twins.get(rc);
      boolean fresh = t == null || t.w != full.w || t.h != full.h;
      if (fresh) {
         t = newFull(rc);
         create(t);
         org.lwjgl.opengl.GL45.glGenerateTextureMipmap(t.tex.getID()); // its levels
      }
      for (int i = 0; i < 4; i++) {
         org.lwjgl.opengl.GL43.glCopyImageSubData(full.tex.getID(), GL11.GL_TEXTURE_2D, i, 0, 0, 0, t.tex.getID(), GL11.GL_TEXTURE_2D, i, 0, 0, 0, t.w >> i, t.h >> i, 1);
      }
      org.lwjgl.opengl.GL43.glCopyImageSubData(full.depth.getID(), GL11.GL_TEXTURE_2D, 0, 0, 0, 0, t.depth.getID(), GL11.GL_TEXTURE_2D, 0, 0, 0, 0, t.w, t.h, 1);
      if (fresh) {
         twins.put(rc, t);
      }
   }

   /** Game thread: the colour texture the composite reads. */
   public static Texture colour(FBORenderChunk rc) {
      Set s = shown(rc);
      return s == null ? rc.getTexture() : s.tex;
   }

   /** Game thread: the depth texture the composite reads. */
   public static Texture depth(FBORenderChunk rc) {
      Set s = shown(rc);
      return s == null ? rc.depth : s.depth;
   }

   /** Game thread: the composite's GPU section, the kept full-size side of devChunkShrinkAlternate apart. */
   public static String phase(String name) {
      return SHRINK && Config.DEV_CHUNK_SHRINK_ALTERNATE > 0 && !sideSmall ? name + ".full" : name;
   }

   private static final class Side extends TextureDraw.GenericDrawer {
      private final boolean small;

      private Side(boolean small) {
         this.small = small;
      }

      @Override
      public void render() {
         renderedSmall = this.small;
      }
   }

   private static final Side SMALL_SIDE = new Side(true), FULL_SIDE = new Side(false);

   /** Render thread: a full-size picture left from before the zoom-out into its small set. */
   private static final class Shrink extends TextureDraw.GenericDrawer {
      Set from;
      Set to;
      FBORenderChunk rc;

      @Override
      public void render() {
         Set f = this.from, t = this.to;
         long t0 = System.nanoTime();
         if (f.fbo == null) {
            f.fbo = this.rc.fbo;
            f.created = f.fbo != null;
         }
         if (!t.created) {
            create(t);
         }
         halve(f, t.tex, t.depth, t.fbo);
         KeepPicture.chunkEnd(this.rc); // keepPicture: drawn outside FBORenderChunkManager's bake
         if (Config.DEV_CHUNK_SHRINK_ALTERNATE > 0) {
            keepTwin(this.rc, f);
         }
         if (this.rc.tex == t.tex) {
            this.rc.fbo = t.fbo;
         }
         this.from = null;
         this.to = null;
         this.rc = null;
         long dt = System.nanoTime() - t0;
         copyN++;
         copyNs += dt;
         copyNsMax = Math.max(copyNsMax, dt);
      }
   }

   private static String shrinkStats() {
      return "chunkShrink: small=" + smallLive + " waiting=" + pending.size() + " shrunk=" + shrunkN + " sets changed at a bake=" + setsChanged + " scratch bakes=" + scratchBakes
         + " grown=" + grown + " store sets given back=" + stripped + " copy n=" + copyN + " mean=" + (copyN == 0 ? 0 : copyNs / copyN / 1000) + " max=" + copyNsMax / 1000 + " us | ";
   }
}
