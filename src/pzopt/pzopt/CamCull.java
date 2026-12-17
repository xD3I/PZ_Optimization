package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.concurrent.atomic.LongAdder;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLCapabilities;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.debug.DebugOptions;
import zombie.iso.IsoChunk;
import zombie.iso.IsoUtils;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;
import zombie.network.GameServer;

/**
 * Zombies the player sees that a building hides from the camera ({@code zombieCameraCull}, off by default; 2026-12-11, the
 * EntityCulling idea of the Minecraft-mods video adapted to the fixed iso camera).
 *
 * <p>In Minecraft the camera is the player's eyes, so "the player can see it" and "the camera can see it" are one test.
 * Here they are two: the lighting engine already decides which zombies the player sees (the others fade to alpha 0 and
 * are skipped by stock and by {@code unseenNoDraw}); this class decides which of the seen ones the camera cannot see
 * because a chunk texture (a roof, the upper floor of a building, a tall wall) stands between the camera and every pixel
 * the body could cover. Such a zombie's model is not prepared ({@code CharDraw}) and not drawn: the GPU would have
 * rejected every one of its fragments by the depth test against the composited chunk textures anyway.
 *
 * <p>The source of truth is the chunk textures' own baked depth, the same values the composite writes into the scene
 * depth (cutaways, windows, hidden roofs and held re-bakes included, because it is what is on screen):
 * <ol>
 * <li>Grids. After a texture is baked and the frame has zombies that could use it, a compute pass reduces its depth to
 * one value per 32 x 32 world-pixel cell, the farthest texel of the cell (an empty texel, depth 1, and a texel of alpha 0,
 * which an alpha test or a {@code compositeCull} discard could drop, are "no cover"). The
 * result goes through a device buffer into a persistently mapped, coherent read-back buffer (no fence, no glGet, no
 * map call on the render thread: pzopt.Mirrors measured 137 us of render thread for a PBO + fence read-back on NVIDIA's
 * threaded driver); the game thread reads it at least {@link #READ_DELAY} frames later, checked by a ticket at both
 * ends and a sum of the cells. At most {@code zombieCameraCullBudget} textures a frame.</li>
 * <li>Generations. Every clearing bake start ({@code SpriteRenderer.FBORenderChunkStart}) bumps its texture's
 * generation, except a lighting-only re-bake (dirty flag 32 alone: the same geometry, the same depth); an append
 * (trees, blood: {@code bClear} false) only adds nearer depth, so the old grid stays a valid bound. A grid belongs to
 * one generation; a texture re-baked since, or without a grid yet, covers nothing: the zombie is drawn.</li>
 * <li>The test, on {@code CharDraw}'s walk worker, in world space (no camera needed: chunk textures are anchored to the
 * world's screen lattice, every texture's corner is a multiple of 32 world pixels): the zombie's conservative body box
 * (a horizontal radius and a height, larger when it is on the floor) gives its screen rows and columns, plus a margin
 * for the jiggle fix, the upscaler and sampling; per row the nearest point of the body that can appear in it, as a
 * depth key (x + y + 2z, the depth is linear in it with the same slope for models and chunk textures); hidden only if
 * every cell is covered by some texture whose farthest texel there is nearer than that key by a margin. The textures
 * are the previous frame's composite; the decision is checked again at the draw.</li>
 * <li>The draw. {@code IsoZombie.pzoptRenderFlat} keeps every stock side effect of the zombie's draw (its shadow was
 * drawn before, the last-rendered statics, the texture-creator check, the scale, the item updaters) and skips only the
 * camera record and the model enqueue, when every texture the test used is in this frame's composite with the same
 * generation; else the zombie takes the stock path that frame.</li>
 * </ol>
 *
 * <p>Off (the zombie drawn as stock) while anything draws characters outside the scene's depth test or moves the
 * composite's depth: reflections, sun / entity shadows, mirrors, occluded outlines, foliage sway, the sprite filter,
 * farLod, the debug composite modes, split screen, a server, and a zombie that is highlighted, on fire, grappled,
 * ragdolling, climbing or in a crossfade. Not on GL below 4.4 (the Mac's 4.1 core profile included).
 *
 * <p>Dev: {@code devZombieCameraCullCheck} draws every hidden zombie anyway inside a GL_SAMPLES_PASSED query (the picture
 * stays stock) and counts the hidden ones that passed a sample: wrong culls, must be 0 (needs {@code hordeBatch=off},
 * which otherwise moves the model draws out of the query). Counters on the FBORenderCell log line and as
 * {@code cam_cull=} in pzopt-bench.out; in-run A/B through the {@code devGtAlternateKeys} name {@code zombieCameraCull}.
 */
public final class CamCull {
   private CamCull() {
   }

   public static final boolean ON = Config.ZOMBIE_CAMERA_CULL;
   public static final boolean CHECK = ON && Config.DEV_ZOMBIE_CAMERA_CULL_CHECK;

   /** World pixels a grid cell side (the textures' corners are multiples of it). */
   static final int CELL = 32;
   static final int MAX_COLS = 32, MAX_ROWS = 64;
   /** Words a read-back slot: ticket, cell sum, cells, ticket. */
   static final int STRIDE = 2 + MAX_COLS * MAX_ROWS + 1 + 5;
   static final int SLOTS = 64;
   /** Frames between a request and its first read (the driver queues at most ~3 frames). */
   static final int READ_DELAY = 3;
   /** Frames after which an unanswered request is given up (the texture is marked as without a grid for its generation). */
   static final int GIVE_UP = 120;
   /** Chunk-texture depth per unit of the key x + y + 2z (IsoDepthHelper.calculateDepth's 0.023093667 / 16; models: the same slope). */
   static final float DEPTH_PER_KEY = 0.023093667F / 16.0F;
   /** The model draw's own bias towards the camera (ModelSlotRenderData: targetDepth - 1e-4), in key units. */
   static final float MODEL_BIAS_KEY = 1.0E-4F / DEPTH_PER_KEY;
   /** Extra key margin on top of the bias. */
   static final float KEY_MARGIN = 0.35F;
   /** An empty cell (its farthest texel is the clear depth): no cover. */
   static final float NO_COVER = Float.NEGATIVE_INFINITY;
   /** Upright body: horizontal radius (squares) and height (levels) round the zombie's position, margins included. */
   static final float UPRIGHT_R = 1.1F, UPRIGHT_H = 1.0F;
   /** On the floor, crawling, falling or getting up. */
   static final float FLOOR_R = 2.0F, FLOOR_H = 0.8F;
   /** Below the feet (stairs, slopes). */
   static final float BELOW_H = 0.1F;
   /** At most this many distinct textures may make up one zombie's cover (the draw re-checks each). */
   static final int MAX_OCC = 8;

   // ---------------------------------------------------------------- counters
   public static final LongAdder tested = new LongAdder(), hidden = new LongAdder(), tooMany = new LongAdder();
   private static long skipped, restored, gridsMade, gridsFailed, gridsStale, requests, kept, bumps, passes, dispatchNs, checkHidden, checkWrong, checkSamples, controlDrawn, controlLit, controlPick, wrongLogged, checkCreator;
   private static long frames, frameOn;

   // ---------------------------------------------------------------- the grids (game thread)

   /** One texture's grid for one generation; immutable after publication but for {@link #okFrame} (game thread). */
   public static final class Grid {
      final int index, gen;
      final IsoChunk chunk;
      final int wx, wy, minLevel, w, h;
      final boolean highRes;
      /** World-pixel lattice cell of the texture's top-left corner, columns and rows. */
      final int cx0, cy0, cols, rows;
      /** The farthest texel's key per cell (row-major, rows top-down), NO_COVER where the cell holds an empty texel; null = no grid for this generation. */
      final float[] key;
      int okFrame; // game thread: the composite frame that found it on screen with its generation

      Grid(int index, int gen, FBORenderChunk rc, int cx0, int cy0, int cols, int rows, float[] key) {
         this.index = index;
         this.gen = gen;
         this.chunk = rc.chunk;
         this.wx = rc.chunk.wx;
         this.wy = rc.chunk.wy;
         this.minLevel = rc.getMinLevel();
         this.w = rc.w;
         this.h = rc.h;
         this.highRes = rc.highRes;
         this.cx0 = cx0;
         this.cy0 = cy0;
         this.cols = cols;
         this.rows = rows;
         this.key = key;
      }

      /** Tests: a grid without a texture behind it. */
      Grid(int cx0, int cy0, int cols, int rows, float[] key) {
         this.index = -1;
         this.gen = 0;
         this.chunk = null;
         this.wx = this.wy = this.minLevel = this.w = this.h = 0;
         this.highRes = false;
         this.cx0 = cx0;
         this.cy0 = cy0;
         this.cols = cols;
         this.rows = rows;
         this.key = key;
      }

      boolean matches(FBORenderChunk rc) {
         return rc.chunk == this.chunk && rc.chunk.wx == this.wx && rc.chunk.wy == this.wy && rc.getMinLevel() == this.minLevel && rc.w == this.w && rc.h == this.h
            && rc.highRes == this.highRes;
      }
   }

   /** What a walk tests against: the textures with a grid that the last composite drew. */
   public static final class Snapshot {
      final Grid[] grids;
      final int n;
      final int frame;

      Snapshot(Grid[] grids, int n, int frame) {
         this.grids = grids;
         this.n = n;
         this.frame = frame;
      }
   }

   private static int[] gen = new int[1024];
   private static int[] stamp = new int[1024];
   private static int[] reqGen = new int[1024];
   private static Grid[] grids = new Grid[1024];
   private static boolean lightOnly; // the clearing bake starting now is lighting-only
   private static int compositeFrame;
   private static int walkId;
   private static int walkIdAtComposite = -1;
   private static int walkComposite = -1000; // the composite frame count when the current walk started (its frame's composite is the next one)
   private static volatile Snapshot published;
   private static volatile int wantFrame = -1000; // the composite frame of the last walk that had model zombies to test

   // requests in flight: by slot
   private static final Req[] slots = new Req[SLOTS];
   private static int nextSlot;
   private static int ticket = 1;

   private static final class Req {
      int index, gen, ticket, issued, cols, rows, cx0, cy0, slotIndex;
      float keyBase;
      FBORenderChunk rc;
   }

   private static void grow(int idx) {
      if (idx < gen.length) {
         return;
      }
      int n = Math.max(idx + 1, gen.length * 2);
      gen = java.util.Arrays.copyOf(gen, n);
      stamp = java.util.Arrays.copyOf(stamp, n);
      int old = reqGen.length;
      reqGen = java.util.Arrays.copyOf(reqGen, n);
      for (int i = old; i < n; i++) {
         reqGen[i] = -1;
      }
      grids = java.util.Arrays.copyOf(grids, n);
   }

   static {
      java.util.Arrays.fill(reqGen, -1);
   }

   /**
    * FBORenderCell, game thread, around beginRenderChunkLevel: true while the bake about to start is lighting-only (dirty
    * flag 32 and nothing else: the same geometry, the same depth), false after.
    */
   public static void lightingOnly(boolean on) {
      lightOnly = on;
   }

   /** SpriteRenderer.FBORenderChunkStart (game thread), a clearing bake of the texture {@code index} begins: its grid is stale. */
   public static void bakeStart(int index) {
      if (index < 0) {
         return;
      }
      if (lightOnly) {
         kept++;
         return; // lighting-only: the same depth
      }
      grow(index);
      gen[index]++;
      bumps++;
   }

   /** Is the pass on this frame? (game thread, the walk) */
   static boolean frameOn(boolean stockOnly, boolean alphaForced) {
      return ON && !failed && avail != Boolean.FALSE && Overrides.enabled() && !stockOnly && !alphaForced && Config.ZOMBIE_ATLAS_FAST
         && EntCullAb.on(EntCullAb.CAM_CULL) && !Config.SSR && !Config.SUN_SHADOWS && !Config.MIRRORS
         && !Config.OCCLUDED_OUTLINES && !Config.FOLIAGE_SWAY && "stock".equals(Config.SPRITE_FILTER) && !FarLod.ON && !ExtractCheck.armed() && !GameServer.server
         && IsoPlayer.numPlayers <= 1 && !DebugOptions.instance.fboRenderChunk.combinedFbo.getValue()
         && DebugOptions.instance.fboRenderChunk.renderChunkTextures.getValue();
   }

   /**
    * Game thread, CharDraw.walk: the snapshot this walk tests against, or null (pass off, nothing published). Counts the
    * walk; the zombies the worker hides carry its id.
    */
   public static Snapshot walk(boolean stockOnly, boolean alphaForced) {
      walkId++;
      walkComposite = compositeFrame;
      frames++;
      if (!frameOn(stockOnly, alphaForced)) {
         return null;
      }
      frameOn++;
      return published;
   }

   public static int walkId() {
      return walkId;
   }

   /** Walk worker: this walk had model zombies to test (requests for grids are made while this is recent). */
   static void wanted() {
      wantFrame = compositeFrame;
   }

   /**
    * Game thread, after the bakes and before the composite (FBORenderCell, next to compositeCull's masks): the textures of
    * this frame's composite stamped, the grids that came back read, the snapshot of the next walk published, and this
    * frame's requests queued for the render thread (they run before the composite, after the bakes they read).
    */
   public static void composite(int playerIndex) {
      if (!ON || failed || avail == Boolean.FALSE) {
         return;
      }
      int frame = ++compositeFrame;
      walkIdAtComposite = walkId;
      poll(frame);
      ArrayList<FBORenderChunk> list = FBORenderChunkManager.instance.toRenderThisFrame;
      Grid[] snap = new Grid[list.size()];
      int n = 0;
      boolean want = frame - wantFrame < 240;
      int budget = Math.max(0, Config.ZOMBIE_CAMERA_CULL_BUDGET);
      Batch batch = null;
      for (int i = 0; i < list.size(); i++) {
         FBORenderChunk rc = list.get(i);
         if (rc == null || rc.chunk == null || rc.getRenderLevels() == null || rc.getRenderLevels().getPlayerIndex() != playerIndex) {
            continue;
         }
         int idx = rc.index;
         if (idx < 0) {
            continue;
         }
         grow(idx);
         stamp[idx] = frame;
         Grid g = grids[idx];
         if (g != null && g.gen == gen[idx] && g.matches(rc)) {
            if (g.key != null) {
               g.okFrame = frame;
               snap[n++] = g;
            }
            continue;
         }
         if (!want || budget <= 0 || reqGen[idx] == gen[idx]) {
            continue;
         }
         Req r = issue(rc, idx, frame);
         if (r == null) {
            continue;
         }
         budget--;
         if (batch == null) {
            batch = new Batch();
         }
         batch.add(r);
      }
      published = new Snapshot(snap, n, frame);
      if (batch != null || CHECK) {
         SpriteRenderer.instance.drawGeneric(batch != null ? batch : new Batch());
      }
   }

   /** The texture's lattice geometry and a free slot; null when the texture has no lattice-aligned grid (marked so for its generation). */
   private static Req issue(FBORenderChunk rc, int idx, int frame) {
      int scale = rc.highRes ? 2 : 1;
      int w = rc.w / scale, h = rc.h / scale;
      int minLevel = rc.getMinLevel();
      int top = rc.getTopLevel();
      float x = IsoUtils.XToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, minLevel, 0) - w / 2.0F;
      float y = IsoUtils.YToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, minLevel, 0) - FBORenderChunk.PIXELS_PER_LEVEL * (top - minLevel + 1)
         - FBORenderLevels.extraHeightForJumboTrees(minLevel, top);
      int cols = w / CELL, rows = h / CELL;
      if (w % CELL != 0 || cols < 1 || cols > MAX_COLS || rows < 1 || rows > MAX_ROWS || x != Math.rint(x) || y != Math.rint(y) || ((int)x) % CELL != 0
         || ((int)y) % CELL != 0 || rc.w != w * scale || rc.depth == null) {
         grids[idx] = new Grid(idx, gen[idx], rc, 0, 0, 0, 0, null); // no grid for this generation
         gridsFailed++;
         return null;
      }
      int slot = -1;
      for (int k = 0; k < SLOTS; k++) {
         int s = (nextSlot + k) % SLOTS;
         if (slots[s] == null) {
            slot = s;
            break;
         }
      }
      if (slot < 0) {
         return null; // every slot in flight: later
      }
      nextSlot = (slot + 1) % SLOTS;
      Req r = new Req();
      r.index = idx;
      r.gen = gen[idx];
      r.ticket = ticket++;
      if (ticket == 0) {
         ticket = 1;
      }
      r.issued = frame;
      r.cols = cols;
      r.rows = rows;
      r.cx0 = Math.floorDiv((int)x, CELL);
      r.cy0 = Math.floorDiv((int)y, CELL);
      r.keyBase = keyBase(rc.chunk.wx, rc.chunk.wy, FBORenderLevels.calculateMinLevel(minLevel)); // as FBORenderChunk.renderInWorldMainThread's chunkDepth
      r.rc = rc;
      r.slotIndex = slot;
      slots[slot] = r;
      reqGen[idx] = r.gen;
      requests++;
      return r;
   }

   /**
    * The key x + y + 2z of a texel at chunk-texture depth d is keyBase - d / DEPTH_PER_KEY, where keyBase = 8 (wx + wy) +
    * 20 + 2 minLevel (IsoDepthHelper.calculateDepth: d = k (20 - xmod - ymod - 2 (z - minLevel)) with xmod, ymod in the chunk).
    */
   static float keyBase(int wx, int wy, int minLevel) {
      return 8.0F * (wx + wy) + 20.0F + 2.0F * minLevel;
   }

   /** The cell's key from its farthest texel depth (an empty texel's depth is the clear value 1). */
   static float cellKey(float keyBase, float farDepth) {
      return farDepth > 0.5F || Float.isNaN(farDepth) ? NO_COVER : keyBase - farDepth / DEPTH_PER_KEY;
   }

   /** Game thread: requests whose result is due read back; given up after GIVE_UP frames. */
   private static void poll(int frame) {
      ByteBuffer b = host;
      for (int s = 0; s < SLOTS; s++) {
         Req r = slots[s];
         if (r == null || frame - r.issued < READ_DELAY) {
            continue;
         }
         boolean done = false;
         if (b != null) {
            int base = s * STRIDE * 4;
            int n = r.cols * r.rows;
            int head = b.getInt(base);
            int tail = b.getInt(base + (2 + n) * 4);
            if (head == r.ticket && tail == r.ticket) {
               int sum = 0;
               float[] key = new float[n];
               for (int i = 0; i < n; i++) {
                  int bits = b.getInt(base + (2 + i) * 4);
                  sum += bits;
                  key[i] = cellKey(r.keyBase, Float.intBitsToFloat(bits));
               }
               if (sum == b.getInt(base + 4) && b.getInt(base) == r.ticket) {
                  done = true;
                  if (gen[r.index] == r.gen && r.rc.index == r.index) {
                     grids[r.index] = new Grid(r.index, r.gen, r.rc, r.cx0, r.cy0, r.cols, r.rows, key);
                     gridsMade++;
                  } else {
                     gridsStale++;
                  }
               }
            }
         }
         if (!done && frame - r.issued > GIVE_UP) {
            if (gen[r.index] == r.gen && r.rc.index == r.index) {
               grids[r.index] = new Grid(r.index, r.gen, r.rc, 0, 0, 0, 0, null);
            }
            gridsFailed++;
            done = true;
         }
         if (done) {
            if (reqGen[r.index] == r.gen) {
               reqGen[r.index] = -1;
            }
            slots[s] = null;
         }
      }
   }

   // ---------------------------------------------------------------- the test (walk worker)

   /**
    * Walk worker: true when this model zombie is hidden from the camera by the snapshot's textures; then its cover is noted
    * on it for the draw's check. The caller has applied CharDraw's model tests.
    */
   static boolean test(IsoZombie z, Snapshot s, int walk, int playerIndex) {
      if (s == null || s.n == 0) {
         return false;
      }
      if (z.attachedAnimSprite != null || z.pzoptLodSpriteAlpha > 0.0F || z.isOutlineHighlight(playerIndex) || z.getVehicle() != null || z.isClimbing()
         || z.isBeingGrappled() || z.getRagdollController() != null || z.isRagdoll()) {
         return false;
      }
      tested.increment();
      boolean floor = z.isOnFloor() || z.isCrawling() || z.isKnockedDown() || z.isFallOnFront() || z.isSitOnGround();
      float r = floor ? FLOOR_R : UPRIGHT_R;
      float hTop = floor ? FLOOR_H : UPRIGHT_H;
      Grid[] used = z.pzoptCamOcc;
      if (used == null) {
         used = z.pzoptCamOcc = new Grid[MAX_OCC];
      }
      int nUsed = covered(z.getX(), z.getY(), z.getZ(), r, hTop, BELOW_H, Config.ZOMBIE_CAMERA_CULL_MARGIN_PX, s, used);
      if (nUsed <= 0) {
         if (nUsed < 0) {
            tooMany.increment();
         }
         return false;
      }
      z.pzoptCamOccN = (byte)nUsed;
      z.pzoptCamWalk = walk;
      hidden.increment();
      return true;
   }

   /**
    * The cover test of a body at (x, y, z) with horizontal radius r (squares), top hTop and bottom hBelow (levels) and a
    * screen margin (world px): the number of distinct grids that cover every cell it may touch (written to {@code used}),
    * 0 when a cell is not covered, -1 when more than used.length grids would be needed. Pure: unit-tested.
    */
   static int covered(float x, float y, float z, float r, float hTop, float hBelow, int marginPx, Snapshot s, Grid[] used) {
      final float sx0 = IsoUtils.XToScreen(x, y, z, 0);
      final float sy0 = IsoUtils.YToScreen(x, y, z, 0);
      final float pxPerSum = IsoUtils.YToScreen(1.0F, 0.0F, 0.0F, 0) - IsoUtils.YToScreen(0.0F, 0.0F, 0.0F, 0); // 32: world px per unit of x + y
      final float pxPerDiff = IsoUtils.XToScreen(1.0F, 0.0F, 0.0F, 0) - IsoUtils.XToScreen(0.0F, 0.0F, 0.0F, 0); // 64: per unit of x - y
      final float pxPerLevel = FBORenderChunk.PIXELS_PER_LEVEL;
      final float S = r * 1.4142135F; // the body's extent along x + y and along x - y
      final float zKey = x + y + 2.0F * z;
      final float left = sx0 - pxPerDiff * S - marginPx, right = sx0 + pxPerDiff * S + marginPx;
      final float topPx = sy0 - pxPerSum * S - pxPerLevel * hTop - marginPx, bottomPx = sy0 + pxPerSum * S + pxPerLevel * hBelow + marginPx;
      final int c0 = (int)Math.floor(left / CELL), c1 = (int)Math.floor(right / CELL);
      final int r0 = (int)Math.floor(topPx / CELL), r1 = (int)Math.floor(bottomPx / CELL);
      // the grids that overlap the body's cells at all
      Grid[] g = s.grids;
      int nUsed = 0;
      for (int row = r0; row <= r1; row++) {
         // the nearest body point that can appear in this row: s = S, the height as large as the row allows
         // (screen y relative to the feet = pxPerSum s - pxPerLevel h >= the row's top - margin)
         float rowTop = row * CELL - marginPx - sy0;
         float h = Math.min(hTop, (pxPerSum * S - rowTop) / pxPerLevel);
         float need = zKey + S + 2.0F * h + MODEL_BIAS_KEY + KEY_MARGIN;
         for (int col = c0; col <= c1; col++) {
            Grid cover = null;
            // a grid this body already uses first (keeps the set small)
            for (int u = 0; u < nUsed && cover == null; u++) {
               if (covers(used[u], col, row, need)) {
                  cover = used[u];
               }
            }
            for (int i = 0; i < s.n && cover == null; i++) {
               if (covers(g[i], col, row, need)) {
                  cover = g[i];
               }
            }
            if (cover == null) {
               return 0;
            }
            boolean known = false;
            for (int u = 0; u < nUsed; u++) {
               known |= used[u] == cover;
            }
            if (!known) {
               if (nUsed == used.length) {
                  return -1;
               }
               used[nUsed++] = cover;
            }
         }
      }
      return nUsed;
   }

   private static boolean covers(Grid g, int col, int row, float need) {
      int c = col - g.cx0, r = row - g.cy0;
      if (c < 0 || r < 0 || c >= g.cols || r >= g.rows) {
         return false;
      }
      return g.key[r * g.cols + c] > need;
   }

   // ---------------------------------------------------------------- the draw (game thread)

   /**
    * IsoZombie.pzoptRenderFlat, a model zombie: true when this walk hid it and every texture of its cover is in this
    * frame's composite with the generation the test read (then its model is neither prepared nor drawn).
    */
   public static boolean hiddenNow(IsoZombie z, int playerIndex) {
      if (!ON || z.pzoptCamWalk != walkId || walkIdAtComposite != walkId || compositeFrame != walkComposite + 1) { // this frame's walk, then this frame's composite
         return false;
      }
      Grid[] used = z.pzoptCamOcc;
      int n = z.pzoptCamOccN;
      boolean ok = used != null && n > 0 && !z.isOutlineHighlight(playerIndex) && z.attachedAnimSprite == null;
      for (int i = 0; i < n && ok; i++) {
         Grid g = used[i];
         ok = g != null && g.okFrame == compositeFrame && g.index < gen.length && gen[g.index] == g.gen && stamp[g.index] == compositeFrame;
      }
      if (!ok) {
         restored++;
         z.pzoptCamWalk = 0;
         return false;
      }
      skipped++;
      return true;
   }

   // ---------------------------------------------------------------- dev check (game thread enqueue, render thread queries)

   private static final ArrayList<int[]> rtQueries = new ArrayList<>(); // render thread: {query id, frames waited}
   private static int rtOpen;
   /** Render thread: texture composites run so far (ModelSlotRenderData), so a check query knows one ran inside it. */
   public static int rtComposes;
   private static int rtOpenComposes;
   private static boolean rtOpenControl;
   private static String rtOpenWhere;
   private static final java.util.HashMap<Integer, String> rtWhere = new java.util.HashMap<>(); // render thread: query -> hidden zombie's x,y,z

   /** Game thread, around a hidden zombie's stock draw in the check mode. */
   public static void checkBegin(IsoZombie z) {
      checkHidden++;
      // a pending texture composite (blood / damage layers) renders offscreen inside the model draw and passes samples there
      zombie.core.skinnedmodel.model.ModelInstanceTextureCreator tc = z.getTextureCreator();
      boolean creator = tc != null && !tc.isRendered();
      SpriteRenderer.instance.drawGeneric(new QueryMark(true, false, (creator ? "C " : "") + z.getX() + "," + z.getY() + "," + z.getZ()));
   }

   /** Game thread, the check's positive control: every 16th drawn model zombie the pass did not hide gets the same query. */
   public static boolean controlBegin() {
      if ((++controlPick & 15) != 0) {
         return false;
      }
      controlDrawn++;
      SpriteRenderer.instance.drawGeneric(new QueryMark(true, true, null));
      return true;
   }

   public static void checkEnd() {
      SpriteRenderer.instance.drawGeneric(new QueryMark(false, false, null));
   }

   private static final class QueryMark extends TextureDraw.GenericDrawer {
      private final boolean begin, control;
      private final String where;

      QueryMark(boolean begin, boolean control, String where) {
         this.begin = begin;
         this.control = control;
         this.where = where;
      }

      @Override
      public void render() {
         try {
            if (this.begin) {
               if (rtOpen != 0) {
                  return;
               }
               rtOpen = GL15.glGenQueries();
               rtOpenControl = this.control;
               rtOpenWhere = this.where;
               rtOpenComposes = rtComposes;
               GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, rtOpen);
            } else if (rtOpen != 0) {
               GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
               rtQueries.add(new int[] {rtOpen, 0, rtOpenControl ? 1 : 0, rtComposes != rtOpenComposes ? 1 : 0});
               rtWhere.put(rtOpen, rtOpenWhere);
               rtOpen = 0;
            }
         } catch (Throwable t) {
            fail("check query", t);
         }
      }
   }

   /** Render thread: finished check queries read (dev only: GL_QUERY_RESULT_AVAILABLE polls). */
   private static void pollQueries() {
      for (int i = rtQueries.size() - 1; i >= 0; i--) {
         int[] q = rtQueries.get(i);
         if (GL15.glGetQueryObjecti(q[0], GL15.GL_QUERY_RESULT_AVAILABLE) == 0 && ++q[1] < 30) {
            continue;
         }
         int samples = GL15.glGetQueryObjecti(q[0], GL15.GL_QUERY_RESULT);
         GL15.glDeleteQueries(q[0]);
         rtQueries.remove(i);
         String where = rtWhere.remove(q[0]);
         if (q[2] == 1) {
            if (samples > 0) {
               controlLit++;
            }
         } else if (samples > 0 && (q[3] == 1 || where != null && where.startsWith("C "))) {
            checkCreator++; // the samples may be the offscreen texture composite: not a wrong cull by themselves
            if (wrongLogged++ < 20) {
               Log.warn("zombieCameraCull check: a hidden zombie with a texture composite (" + (q[3] == 1 ? "ran in the query" : "pending") + ") at " + (where != null && where.startsWith("C ") ? where.substring(2) : where) + " drew " + samples + " samples");
            }
         } else if (samples > 0) {
            checkWrong++;
            checkSamples += samples;
            if (wrongLogged++ < 20) {
               Log.warn("zombieCameraCull check: a hidden zombie at " + where + " drew " + samples + " samples (composite frame " + compositeFrame + ")");
            }
         }
      }
   }

   // ---------------------------------------------------------------- the reduction (render thread)

   private static volatile Boolean avail; // null until the render thread probed
   private static volatile boolean failed;
   private static volatile ByteBuffer host; // the mapped read-back buffer, set once by the render thread
   private static int prog, uP, uRows, devBuf, hostBuf, sampler;
   private static final int BINDING = 5;

   private static final String CS = String.join("\n",
      "#version 430",
      "layout(local_size_x = 8, local_size_y = 8) in;",
      "uniform sampler2D DEPTH;",
      "uniform sampler2D COLOR;",
      "layout(std430, binding = " + BINDING + ") buffer PzCamCull { uint o[]; };",
      "uniform ivec4 P; // base word, texels a cell side (32 or 64), columns, ticket",
      "uniform int rows;",
      "shared uint m;",
      "void main() {",
      "   if (gl_LocalInvocationIndex == 0u) m = 0u;",
      "   memoryBarrierShared();",
      "   barrier();",
      "   int step = P.y / 8;",
      "   ivec2 c = ivec2(gl_WorkGroupID.xy);",
      "   ivec2 t0 = c * P.y + ivec2(gl_LocalInvocationID.xy) * step;",
      "   float mx = 0.0;",
      "   for (int j = 0; j < step; j++) {",
      "      for (int i = 0; i < step; i++) {",
      "         ivec2 p = t0 + ivec2(i, j);",
      "         float d = texelFetch(DEPTH, p, 0).r;",
      "         mx = max(mx, texelFetch(COLOR, p, 0).a > 0.0 ? d : 1.0); // alpha 0 counts as no cover (an alpha test or a discard may drop it)",
      "      }",
      "   }",
      "   atomicMax(m, floatBitsToUint(mx));",
      "   memoryBarrierShared();",
      "   barrier();",
      "   if (gl_LocalInvocationIndex == 0u) {",
      "      uint v = m;",
      "      o[P.x + 2 + c.y * P.z + c.x] = v;",
      "      atomicAdd(o[P.x + 1], v);",
      "      if (c.x == 0 && c.y == 0) o[P.x] = uint(P.w);",
      "      if (c.x == P.z - 1 && c.y == rows - 1) o[P.x + 2 + P.z * rows] = uint(P.w);",
      "   }",
      "}");

   /** This frame's requests, in the sprite stream after the bakes and before the composite. */
   private static final class Batch extends TextureDraw.GenericDrawer {
      int n;
      int[] slot = new int[8], ticket = new int[8], tpc = new int[8], cols = new int[8], rows = new int[8], texW = new int[8], texH = new int[8];
      Texture[] depth = new Texture[8], color = new Texture[8];

      void add(Req r) {
         if (this.n == this.slot.length) {
            int m = this.n * 2;
            this.slot = java.util.Arrays.copyOf(this.slot, m);
            this.ticket = java.util.Arrays.copyOf(this.ticket, m);
            this.tpc = java.util.Arrays.copyOf(this.tpc, m);
            this.cols = java.util.Arrays.copyOf(this.cols, m);
            this.rows = java.util.Arrays.copyOf(this.rows, m);
            this.texW = java.util.Arrays.copyOf(this.texW, m);
            this.texH = java.util.Arrays.copyOf(this.texH, m);
            this.depth = java.util.Arrays.copyOf(this.depth, m);
            this.color = java.util.Arrays.copyOf(this.color, m);
         }
         int i = this.n++;
         this.slot[i] = r.slotIndex;
         this.ticket[i] = r.ticket;
         this.tpc[i] = r.rc.highRes ? 2 * CELL : CELL;
         this.cols[i] = r.cols;
         this.rows[i] = r.rows;
         this.texW[i] = r.rc.w;
         this.texH[i] = r.rc.h;
         this.depth[i] = r.rc.depth;
         this.color[i] = r.rc.getTexture();
      }

      @Override
      public void render() {
         if (CHECK) {
            pollQueries();
         }
         if (this.n == 0 || failed) {
            return;
         }
         long t0 = System.nanoTime();
         if (!init()) {
            return;
         }
         try {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL20.glUseProgram(prog);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, devBuf);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, devBuf);
            GL33.glBindSampler(0, sampler);
            GL33.glBindSampler(1, sampler);
            int done = 0;
            for (int i = 0; i < this.n; i++) {
               Texture d = this.depth[i], c = this.color[i];
               int id = d == null ? 0 : d.getID();
               int cid = c == null ? 0 : c.getID();
               if (id <= 0 || cid <= 0 || d.getWidthHW() != this.texW[i] || d.getHeightHW() < this.texH[i] || c.getWidthHW() != this.texW[i]) {
                  continue; // not created yet / another size: no answer, the request is given up later
               }
               GL13.glActiveTexture(GL13.GL_TEXTURE1);
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, cid);
               GL13.glActiveTexture(GL13.GL_TEXTURE0);
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
               int base = this.slot[i] * STRIDE;
               GL43.glClearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R32UI, (base + 1) * 4L, 4L, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (ByteBuffer)null);
               GL20.glUniform4i(uP, base, this.tpc[i], this.cols[i], this.ticket[i]);
               GL20.glUniform1i(uRows, this.rows[i]);
               GL43.glDispatchCompute(this.cols[i], this.rows[i], 1);
               this.texW[i] = -1; // marks "dispatched" for the copy below
               done++;
            }
            if (done > 0) {
               GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
               GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, devBuf);
               GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, hostBuf);
               for (int i = 0; i < this.n; i++) {
                  if (this.texW[i] == -1) {
                     long off = (long)this.slot[i] * STRIDE * 4L;
                     GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, off, off, (3L + (long)this.cols[i] * this.rows[i]) * 4L);
                  }
               }
               GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
               GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
               passes += done;
            }
         } catch (Throwable t) {
            fail("reduction", t);
         }
         epilogue();
         dispatchNs += System.nanoTime() - t0;
      }
   }

   private static void epilogue() {
      try {
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BINDING, 0);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         Texture.lastTextureID = 0;
         DefaultProgram.restore(); // the game's default sprite program, as Cull's epilogue (a pass ending on program 0 lost the cutaway mask, 2026-10-25)
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
         SpriteRenderer.ringBuffer.shaderChangedTexture1();
      } catch (Throwable t) {
         fail("epilogue", t);
      }
   }

   /** Render thread: the program, the buffers and the sampler, once. False when unavailable (logged once). */
   private static boolean init() {
      if (avail == Boolean.TRUE) {
         return true;
      }
      if (avail == Boolean.FALSE) {
         return false;
      }
      try {
         GLCapabilities c = GL.getCapabilities();
         if (!(c.OpenGL44 || (c.OpenGL43 && c.GL_ARB_buffer_storage)) || CoreGl.active) {
            avail = Boolean.FALSE;
            Log.info("zombieCameraCull: not available (needs OpenGL 4.3 compute and persistent buffers)");
            return false;
         }
         int sh = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
         GL20.glShaderSource(sh, CS);
         GL20.glCompileShader(sh);
         if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) {
            String log = GL20.glGetShaderInfoLog(sh);
            GL20.glDeleteShader(sh);
            throw new IllegalStateException("compute shader: " + log);
         }
         int p = GL20.glCreateProgram();
         GL20.glAttachShader(p, sh);
         GL20.glLinkProgram(p);
         GL20.glDeleteShader(sh);
         if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
            String log = GL20.glGetProgramInfoLog(p);
            GL20.glDeleteProgram(p);
            throw new IllegalStateException("compute program: " + log);
         }
         prog = p;
         uP = GL20.glGetUniformLocation(p, "P");
         uRows = GL20.glGetUniformLocation(p, "rows");
         GL20.glUseProgram(p);
         GL20.glUniform1i(GL20.glGetUniformLocation(p, "DEPTH"), 0);
         GL20.glUniform1i(GL20.glGetUniformLocation(p, "COLOR"), 1);
         long bytes = (long)SLOTS * STRIDE * 4L;
         devBuf = GL15.glGenBuffers();
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, devBuf);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, bytes, GL15.GL_DYNAMIC_COPY);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
         hostBuf = GL15.glGenBuffers();
         GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, hostBuf);
         int flags = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL44.glBufferStorage(GL31.GL_COPY_WRITE_BUFFER, bytes, flags | GL44.GL_CLIENT_STORAGE_BIT);
         ByteBuffer mapped = GL30.glMapBufferRange(GL31.GL_COPY_WRITE_BUFFER, 0L, bytes, flags);
         GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
         if (mapped == null) {
            throw new IllegalStateException("read-back buffer not mapped");
         }
         sampler = GL33.glGenSamplers(); // nearest, no compare: complete without mips whatever the texture's own filter says
         GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL33.glSamplerParameteri(sampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         GL33.glSamplerParameteri(sampler, GL30.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
         host = mapped.order(ByteOrder.nativeOrder());
         avail = Boolean.TRUE;
         Log.info("zombieCameraCull: depth grids ready (" + SLOTS + " read-back slots of " + MAX_COLS + " x " + MAX_ROWS + " cells, budget "
            + Config.ZOMBIE_CAMERA_CULL_BUDGET + " textures a frame" + (CHECK ? ", devZombieCameraCullCheck on" + ("off".equalsIgnoreCase(Config.HORDE_BATCH) ? "" : " (needs hordeBatch=off to be exact)") : "") + ")");
         return true;
      } catch (Throwable t) {
         fail("init", t);
         return false;
      }
   }

   private static void fail(String what, Throwable t) {
      failed = true;
      Log.warn("zombieCameraCull: " + what + " failed, off for the session: " + t);
   }

   /** One line for the periodic FBORenderCell log and {@code cam_cull=} in pzopt-bench.out. */
   public static String describe() {
      StringBuilder sb = new StringBuilder("zombieCameraCull=").append(ON);
      if (!ON) {
         return sb.toString();
      }
      sb.append(avail == null ? " (not probed)" : avail ? "" : " (unavailable)").append(failed ? " FAILED" : "");
      sb.append(" walks=").append(frames).append(" on=").append(frameOn).append(" tested=").append(tested.sum()).append(" hidden=").append(hidden.sum())
         .append(" too many textures=").append(tooMany.sum()).append(" skipped draws=").append(skipped).append(" restored=").append(restored)
         .append(" | grids made=").append(gridsMade).append(" failed=").append(gridsFailed).append(" stale=").append(gridsStale).append(" requests=").append(requests)
         .append(" reductions=").append(passes).append(" render ms=").append(dispatchNs / 1_000_000L).append(" bumps=").append(bumps).append(" lighting-only kept=").append(kept);
      if (CHECK) {
         sb.append(" | check hidden drawn=").append(checkHidden).append(" with samples=").append(checkWrong).append(" (+").append(checkCreator).append(" with a texture composite)").append(" samples=").append(checkSamples).append(" control drawn=").append(controlDrawn).append(" lit=").append(controlLit);
      }
      return sb.toString();
   }
}
