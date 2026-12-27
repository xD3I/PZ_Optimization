package pzopt;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.iso.IsoCamera;
import zombie.iso.PlayerCamera;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;

/**
 * The composed static world kept on the GPU from frame to frame ({@code keepPicture}, 2026-12-26, docs/brief-keep-picture.md).
 *
 * <p>Stock lays ~80 chunk-level textures (colour and depth, several deep) over the whole screen every frame. Here they are laid once into
 * a picture of the screen's size (colour RGBA8, depth 32F), and while the camera moves by whole screen pixels ({@link DriveCamera#WHOLE})
 * the picture is only scrolled: it wraps around, so scrolling is an offset and nothing is moved in memory. Each frame draws again, through
 * a scissor and with the very same quads, the strips the camera uncovered and the rectangle of every texture that was baked or appended
 * to, came, went or moved; then one pass copies the picture's colour and depth into the world buffer, where the frame goes on as before.
 *
 * <p>The kept depth is each texture's own depth plus its chunk's place against a fixed chunk, halved; the copy takes the camera's chunk out
 * again. The picture is drawn whole when the two are more than {@link #DEPTH_REACH} apart, after a zoom, and when most of the screen changed.
 *
 * <p>Everything is decided on the render thread from the composite's own records, in stream order, so a texture baked in this frame is
 * already seen as changed ({@link #chunkEnd}). While the camera does not stand on whole pixels, the zoom moves, more than one player is
 * there or the world buffer is not the known one, the composite is drawn as before ({@link GlModern}).
 *
 * <p>The drawing is GL 3.3 on every machine ({@link KeepDraw}): with the guard round the picture a frame has so little to draw again that a
 * multi-draw saved nothing (RTX 4090), and macOS (GL 4.1) and NVIDIA before Maxwell 2 (no viewport index in the vertex shader) could not run it.
 * keepEffects ({@link KeepFx}) draws its own way, needs GL 4.6 and has no guard: its light is drawn in the world buffer, which ends at the window.
 */
public final class KeepPicture {
   private KeepPicture() {
   }

   // ------------------------------------------------------------------------------------------------ game thread

   private static final float CHUNK_STEP = 8F / 320F * 0.46187335F; // depth between two chunks one apart (IsoDepthHelper)
   private static final float DEPTH_REACH = 0.3F;

   /** Game thread: this frame's side of devKeepAlternate (always true without it). */
   private static boolean side() {
      return MODES.length > 0 ? mode() == 0 || mode() > 3 : Config.DEV_KEEP_ALTERNATE <= 0 || (IsoCamera.frameState.frameCount / Config.DEV_KEEP_ALTERNATE & 1) == 0;
   }

   /** Game thread: the kept picture is there this frame. */
   static boolean usable() {
      return !failed && !KeepDraw.broken && side();
   }

   // devKeepModes: kept / full / skip (no ground at all: what the composite costs) / stock, each for devKeepModeMs in turn; harness/finish/keepmodes.py
   private static final String[] MODES = Config.DEV_KEEP_MODES.isBlank() ? new String[0] : Config.DEV_KEEP_MODES.replace(" ", "").split(",");
   private static int modeFrame = -1, modeNow;
   private static long modeT0;

   /** Game thread: 0 kept, 1 full, 2 skip, 3 stock (without a multi-draw: the game's own composite), 4 frozen (the copy alone, a wrong picture). */
   private static int mode() {
      int f = IsoCamera.frameState.frameCount;
      if (f != modeFrame) {
         modeFrame = f;
         long t = System.currentTimeMillis();
         if (modeT0 == 0L) {
            modeT0 = t;
            Log.info("keepPicture: modes " + String.join(",", MODES) + " every " + Config.DEV_KEEP_MODE_MS + " ms from epoch_ms " + t);
         }
         String m = MODES[(int)((t - modeT0) / Config.DEV_KEEP_MODE_MS % MODES.length)];
         modeNow = Math.max(0, java.util.List.of("kept", "full", "skip", "stock", "frozen").indexOf(m));
      }
      return modeNow;
   }

   /** Game thread, dev: this frame's ground is left out (a wrong picture). */
   public static boolean skipNow() {
      return MODES.length > 0 && mode() == 2;
   }

   /** The frames that are not kept go through {@link KeepDraw} too: no multi-draw here (macOS), or asked for. */
   private static boolean plainOnly() {
      return CoreGl.active || Config.DEV_KEEP_PLAIN;
   }

   /** Game thread: the composite is recorded for this class although compositeMdi has no multi-draw to draw it with. */
   static boolean recordsNow() {
      if (MODES.length > 0 && mode() == 3) {
         SpriteRenderer.instance.drawGeneric(NOT_KEPT);
         return false;
      }
      return Config.KEEP_PICTURE && plainOnly() && !failed && !KeepDraw.broken;
   }

   private static final TextureDraw.GenericDrawer NOT_KEPT = new TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         kept = false;
      }
   };

   /** Render thread, a frame that is not kept: the whole composite. */
   static void full(GlModern.Batch b) {
      if (plainOnly()) {
         KeepDraw.drawBatch(b);
      } else {
         GlModern.drawBatch(b);
      }
   }

   /** Game thread: a GPU section's name, the old side of devKeepAlternate apart. */
   public static String section(String name) {
      return Config.DEV_KEEP_ALTERNATE <= 0 || side() ? name : name + ".old";
   }

   /** Game thread, the composite's batch is complete: may this frame use the kept picture? The camera for the render thread. */
   static void attach(GlModern.Batch b) {
      b.keep = Config.KEEP_PICTURE && Overrides.enabled() && !failed && side() && zombie.characters.IsoPlayer.numPlayers == 1 && IsoCamera.frameState.playerIndex == 0
         && (!Lod.ON || Lod.UNDER) && !Hdr.REQUESTED && !RenderScale.active();
      if (!b.keep) {
         return;
      }
      b.mode = MODES.length > 0 ? mode() : 0;
      float zoom = IsoCamera.frameState.zoom;
      b.zoom = zoom;
      b.camX = IsoCamera.getOffX() / (double)zoom;
      b.camY = IsoCamera.getOffY() / (double)zoom;
      b.chunkSum = zombie.core.math.PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8F) + zombie.core.math.PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8F);
      b.screenW = Core.getInstance().getScreenWidth();
      b.screenH = Core.getInstance().getScreenHeight();
   }

   // ------------------------------------------------------------------------------------------------ render thread: what changed

   private static volatile boolean failed;
   static int[] version = new int[4096]; // by FBORenderChunk.index: moves whenever the texture is drawn into

   /** Render thread: a chunk texture was drawn into (bake, tree append, blood append). */
   static void chunkEnd(FBORenderChunk rc) {
      if (Config.DEV_KEEP_PROBE) {
         rtThis++;
      }
      if (rc != null) {
         touch(rc.index);
      }
   }

   /** Render thread: the chunk texture of this pool slot looks different now (a bake, or a pass of ours that writes into it later). */
   static void touch(int index) {
      if (Config.KEEP_PICTURE && index >= 0) {
         if (index >= version.length) {
            version = java.util.Arrays.copyOf(version, Math.max(index + 1, version.length * 2));
         }
         version[index]++;
         if (Config.DEV_KEEP_CHECK > 0) {
            if (index >= changedAt.length) {
               changedAt = java.util.Arrays.copyOf(changedAt, version.length);
            }
            changedAt[index] = frame;
         }
      }
   }

   private static int[] changedAt = new int[4096]; // devKeepCheck: the picture's frame of a texture's last change

   static String history(int index) {
      return "drawn into " + version[index] + " times, last " + (index < changedAt.length ? frame - changedAt[index] : -1) + " frames ago";
   }

   /** Dev: the next frame draws the picture whole. */
   static void again() {
      valid = false;
   }

   private static final int SEEN = 14; // a texture: window x0, y0, x1, y1, uv, depth against the fixed chunk, version, texture, depth texture, filter, its lights (keepEffects)
   private static double[] seen = new double[4096 * SEEN];
   private static int[] seenFrame = new int[4096]; // the picture's frame number that last held this texture
   private static int[] lastList = new int[512];
   private static int lastN;
   static int frame;

   // the picture
   static int W, H;
   private static int color, depth, fbo, world = -1, baseSum;
   static int scrollX, scrollY; // texel = (window pixel + scroll) mod the picture's size
   // The picture reaches G pixels past the window on each side, and what of it is right is a box in window pixels that always holds the window:
   // a strip is then drawn once every G pixels of way and not every frame.
   static int G, PW, PH;
   static final int[] box = new int[4]; // x0, y0, x1, y1
   private static float zoom;
   private static double camX, camY;
   static boolean valid;

   // dirty rectangles in window pixels, two passes: the strips, then the textures (a pass's rectangles never overlap)
   private static final int MAX_RECTS = 12, FX_RECTS = 6; // (keepEffects: with the two strips eight, the most window rectangles a draw can have)
   static final int[][] rects = {new int[4 * 64], new int[4 * 64], new int[4 * 16]}; // the strips, the textures, the band of plan()
   static final int[] rectN = new int[3];

   static void add(int pass, double x0, double y0, double x1, double y1) {
      int a = Math.max(box[0], (int)Math.floor(x0) - 1), b = Math.max(box[1], (int)Math.floor(y0) - 1), c = Math.min(box[2], (int)Math.ceil(x1) + 1), d = Math.min(box[3], (int)Math.ceil(y1) + 1);
      if (c > a && d > b) {
         put(pass, a, b, c, d);
      }
   }

   /** Adds a rectangle, joined with every one it overlaps. */
   static void put(int pass, int a, int b, int c, int d) {
      int[] r = rects[pass];
      int n = rectN[pass];
      for (int i = 0; i < n; i++) {
         int o = i * 4;
         if (a < r[o + 2] && c > r[o] && b < r[o + 3] && d > r[o + 1]) {
            a = Math.min(a, r[o]);
            b = Math.min(b, r[o + 1]);
            c = Math.max(c, r[o + 2]);
            d = Math.max(d, r[o + 3]);
            n--;
            System.arraycopy(r, n * 4, r, o, 4);
            i = -1; // the larger one may reach others
         }
      }
      if (n * 4 == r.length) { // more than ever useful: the whole screen
         n = 0;
         a = box[0];
         b = box[1];
         c = box[2];
         d = box[3];
      }
      int o = n * 4;
      r[o] = a;
      r[o + 1] = b;
      r[o + 2] = c;
      r[o + 3] = d;
      rectN[pass] = n + 1;
   }

   private static int pieces(int pass) {
      int n = 0;
      int[] r = rects[pass];
      for (int i = 0; i < rectN[pass]; i++) {
         int o = i * 4;
         n += (lap(r[o + 2] - 1 + scrollX, PW) - lap(r[o] + scrollX, PW) + 1) * (lap(r[o + 3] - 1 + scrollY, PH) - lap(r[o + 1] + scrollY, PH) + 1);
      }
      return n;
   }

   private static int lap(int v, int size) {
      return Math.floorDiv(v, size);
   }

   /** The right box after the picture moved by (sx, sy): the strips it lacks for the window, guard included, are queued; {@code box} grows by them. */
   static void strips(int[] v, int sx, int sy, int w, int h, int g) {
      v[0] = Math.max(v[0] + sx, -g); // no further than the redraw's viewport reaches
      v[1] = Math.max(v[1] + sy, -g);
      v[2] = Math.min(v[2] + sx, w + g);
      v[3] = Math.min(v[3] + sy, h + g);
      for (int axis = 0; axis < 2; axis++) {
         int size = axis == 0 ? w : h, lo = axis, hi = axis + 2;
         int from = 0, to = 0;
         if (v[lo] > 0) {
            from = -g;
            to = v[lo];
            v[lo] = from;
         } else if (v[hi] < size) {
            from = v[hi];
            to = size + g;
            v[hi] = to;
         }
         if (to > from) {
            if (axis == 0) {
               put(0, from, v[1], to, v[3]);
            } else {
               put(0, v[0], from, v[2], to);
            }
         }
      }
   }

   /** A texture that left the list: outside the window the box gives way instead of being drawn again. */
   static boolean trim(int[] v, double x0, double y0, double x1, double y1, int w, int h) {
      int a = (int)Math.floor(x0) - 1, b = (int)Math.floor(y0) - 1, c = (int)Math.ceil(x1) + 1, d = (int)Math.ceil(y1) + 1;
      if (c <= v[0] || a >= v[2] || d <= v[1] || b >= v[3]) {
         return true;
      }
      if (c <= 0) {
         v[0] = c;
      } else if (a >= w) {
         v[2] = a;
      } else if (d <= 0) {
         v[1] = d;
      } else if (b >= h) {
         v[3] = b;
      } else {
         return false;
      }
      return true;
   }

   /** Joins the pair that wastes least until at most max are left. */
   static void limit(int pass, int max) {
      int[] r = rects[pass];
      while (rectN[pass] > max) {
         int n = rectN[pass], bi = 0, bj = 1;
         long best = Long.MAX_VALUE;
         for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
               int p = i * 4, q = j * 4;
               long u = (long)(Math.max(r[p + 2], r[q + 2]) - Math.min(r[p], r[q])) * (Math.max(r[p + 3], r[q + 3]) - Math.min(r[p + 1], r[q + 1]));
               u -= (long)(r[p + 2] - r[p]) * (r[p + 3] - r[p + 1]) + (long)(r[q + 2] - r[q]) * (r[q + 3] - r[q + 1]);
               if (u < best) {
                  best = u;
                  bi = i;
                  bj = j;
               }
            }
         }
         int q = bj * 4, a = r[q], b = r[q + 1], c = r[q + 2], d = r[q + 3], p = bi * 4;
         a = Math.min(a, r[p]);
         b = Math.min(b, r[p + 1]);
         c = Math.max(c, r[p + 2]);
         d = Math.max(d, r[p + 3]);
         n--;
         System.arraycopy(r, n * 4, r, q, 4);
         n--;
         System.arraycopy(r, n * 4, r, p, 4);
         rectN[pass] = n;
         put(pass, a, b, c, d);
      }
   }

   static boolean kept; // render thread: the last composite came from the picture (devCapture's stamp)
   private static int other = -1, otherFrames;
   static double[] win = new double[4 * 512]; // this frame's window rectangles

   /** Render thread, in the composite's place in the stream. False: draw the composite as before. */
   static boolean draw(GlModern.Batch b) {
      int target = TextureFBO.lastID;
      if (failed || b.n == 0 || b.n > 1024) {
         return false;
      }
      if (world >= 0 && target != world) { // another framebuffer: a thumbnail's (the picture stays what it is), or the world's new one
         otherFrames = target == other ? otherFrames + 1 : 0;
         other = target;
         if (otherFrames < 30) {
            return false;
         }
         world = target;
         valid = false;
      }
      try {
         return drawKept(b, target);
      } catch (Throwable t) {
         failed = true;
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
         GL11.glViewport(0, 0, b.screenW, b.screenH); // wherever it stopped: the frame's own box again
         GL11.glScissor(0, 0, b.screenW, b.screenH);
         if (scissor) {
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
         } else {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
         }
         GL30.glBindVertexArray(0);
         GL33.glBindSampler(0, 0);
         if (fx) {
            KeepFx.back();
         }
         FinishPass.restore(FinishPass.save());
         GlModern.restoreState();
         Log.warn("keepPicture: off for the session: " + t);
         java.io.StringWriter w = new java.io.StringWriter();
         t.printStackTrace(new java.io.PrintWriter(w));
         Log.warn(w.toString());
         return false;
      }
   }

   static boolean fx; // render thread: this composite is drawn with the enhancements (KeepFx)
   private static int fxBits;

   private static boolean drawKept(GlModern.Batch b, int target) {
      frame++;
      fx = b.fx;
      if (fx && !KeepFx.frame()) {
         valid = false;
         return false;
      }
      int bits = fx ? 1 | (KeepFx.real ? 2 : 0) | (KeepFx.sway ? 4 : 0) : 0;
      if (bits != fxBits) { // an enhancement went on or off: other things are kept
         fxBits = bits;
         valid = false;
      }
      boolean same = valid && b.zoom == zoom && b.screenW == W && b.screenH == H;
      double mx = (camX - b.camX), my = (b.camY - camY); // the picture's move on the window (y up)
      int sx = (int)Math.rint(mx), sy = (int)Math.rint(my);
      boolean whole = Math.abs(mx - sx) < 0.02 && Math.abs(my - sy) < 0.02;
      if (!same || !whole) {
         boolean moving = b.zoom != zoom || same && !whole;
         zoom = b.zoom;
         camX = b.camX;
         camY = b.camY;
         valid = false;
         if (moving) {
            st[ST_OLD]++;
            W = b.screenW; // remembered, so that a second equal frame starts the picture
            H = b.screenH;
            return false;
         }
      }
      if (aside && (!fx || b.screenW != W || b.screenH != H)) {
         aside(false, System.nanoTime());
      }
      if (!aside && (!ready(b, target) || fx && (!GlModern.prepare(b) || !KeepFx.ready(target, W, H, color, depth, made)))) {
         return false;
      }
      int n = b.n;
      while (win.length < n * 4) {
         win = new double[win.length * 2];
      }
      GlModern.matrix();
      double ax = GlModern.MVP.m00() * 0.5 * W, bx = (GlModern.MVP.m30() + 1.0) * 0.5 * W, ay = GlModern.MVP.m11() * 0.5 * H, by = (GlModern.MVP.m31() + 1.0) * 0.5 * H;
      for (int i = 0; i < n; i++) {
         int o = i * GlModern.REC_FLOATS;
         double x0 = b.recs[o] * ax + bx, x1 = b.recs[o + 2] * ax + bx, y0 = b.recs[o + 1] * ay + by, y1 = b.recs[o + 3] * ay + by;
         win[i * 4] = Math.min(x0, x1);
         win[i * 4 + 1] = Math.min(y0, y1);
         win[i * 4 + 2] = Math.max(x0, x1);
         win[i * 4 + 3] = Math.max(y0, y1);
      }
      if (texId.length < n) {
         texId = new int[n * 2];
         depId = new int[n * 2];
         lightId = new int[n * 2];
      }
      for (int i = 0; i < n; i++) {
         texId[i] = b.color[i].getID();
         depId[i] = b.depth[i] == null ? 0 : b.depth[i].getID();
         lightId[i] = fx && KeepFx.real ? PixelLight.keepLight(b.depth[i]) : 0;
      }
      boolean full = plan(n, b.index, b.recs, b.filter, b.chunkSum, sx, sy);
      camX = b.camX;
      camY = b.camY;
      if (fx && !Config.DEV_KEEP_ALWAYS) {
         boolean was = aside;
         long now = System.nanoTime();
         if (was != (Config.DEV_KEEP_ALTERNATE < 0 ? frame / -Config.DEV_KEEP_ALTERNATE % 2 == 1 : worth(share(full), now))) {
            aside(!was, now);
         }
         if (aside) {
            st[ST_ASIDE]++;
         }
         if (was || aside) { // (back from it the next frame starts the picture whole)
            log();
            return false;
         }
      }
      float back = (baseSum - b.chunkSum) * CHUNK_STEP;
      int prog = FinishPass.save();
      if (rectN[0] + rectN[1] + rectN[2] > 0 && b.mode != 4) {
         GpuSections.markNow("keep.draw", false);
         if (Config.DEV_KEEP_CHECK > 0) {
            stateProbe();
         }
         GlModern.restoreState(); // the alpha test drops the empty texels: with it at ALWAYS they would write their depth, and that would stay
         if (fx) {
            KeepFx.begin();
         } else {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         }
         GL11.glEnable(GL11.GL_SCISSOR_TEST);
         GL11.glDepthMask(true);
         for (int pass = 0; pass < rectN.length; pass++) {
            if (rectN[pass] > 0) {
               redraw(b, pass, back);
            }
         }
         if (Config.DEV_KEEP_FAIL > 0 && frame >= Config.DEV_KEEP_FAIL) {
            throw new IllegalStateException("devKeepFail");
         }
         if (!scissor) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
         }
         GL11.glScissor(0, 0, W, H); // the frame's own box: one player, the whole screen
         GL11.glViewport(0, 0, W, H);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
         GpuSections.markNow("keep.draw", true);
         if (fx && KeepFx.real) {
            GpuSections.markNow("keep.light", false);
            worldRects(full);
            KeepFx.world(b, win, worldRect, full ? 0 : worldN);
            for (int i = 0; i < worldN; i++) {
               store(worldRect, i * 4);
            }
            GpuSections.markNow("keep.light", true);
         }
      }
      GpuSections.markNow("keep.copy", false);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_ALWAYS);
      GL11.glDepthMask(true);
      if (fx) {
         KeepHold.resolve(color, depth, scrollX, scrollY, back, zoom, full, rects[1], rectN[1], target, W, H); // (KeepFx.resolve, or its last picture moved: keepHold)
      } else {
         KeepDraw.copy(color, depth, scrollX, scrollY, PW, PH, back);
      }
      GpuSections.markNow("keep.copy", true);
      if (Config.DEV_KEEP_CHECK > 0 && frame % Config.DEV_KEEP_CHECK == 0) {
         if (plainOnly()) {
            KeepDraw.check(b, target, W, H);
         } else {
            KeepCheck.run(b, target, W, H);
         }
      }
      FinishPass.restore(prog);
      GlModern.restoreState();
      SpriteRenderer.ringBuffer.shaderChangedTexture1();
      log();
      return true;
   }

   // keepEffects steps aside: where nearly the whole window changes in every frame (a small screen in a windy forest, the vision cone's light over it)
   // the kept picture is the usual composite plus its own passes. plan() goes on without drawing, so what it would cost stays known.
   static boolean aside;
   private static float redrawn; // the share of the window a frame redraws, an average over some 32 frames
   private static long sideNs, highNs;
   static final float LEAVE = 0.8F, RETURN = 0.6F;
   static final long STAY_NS = 1_000_000_000L; // a change of sides at most once in this time, and back only after so long under RETURN

   /** Should the next frame be drawn the usual way? share: how much of the window this frame changed, 0..1. */
   static boolean worth(float share, long now) {
      redrawn += (share - redrawn) / 32F;
      if (redrawn > RETURN) {
         highNs = now;
      }
      if (now - sideNs < STAY_NS) {
         return aside;
      }
      return aside ? now - highNs < STAY_NS : redrawn > LEAVE;
   }

   static void aside(boolean on, long now) {
      if (aside != on) {
         aside = on;
         sideNs = now;
         redrawn = on ? 1F : 0F;
         highNs = now;
         valid = false;
         asides++;
      }
   }

   static int asides;

   /** What plan() asked for, as a share of the window. */
   private static float share(boolean full) {
      if (full) {
         return 1F;
      }
      long area = 0L;
      for (int p = 0; p < 2; p++) {
         for (int i = 0; i < rectN[p]; i++) {
            area += (long)(rects[p][i * 4 + 2] - rects[p][i * 4]) * (rects[p][i * 4 + 3] - rects[p][i * 4 + 1]);
         }
      }
      return Math.min(1F, (float)area / ((float)W * H));
   }

   static final int[] worldRect = new int[4 * 16];
   static int worldN;

   /**
    * keepEffects: the two passes' rectangles as one list without overlaps, for its light is blended into the world buffer. A strip runs along an edge
    * of the window (strips(): the upper or lower one over its whole width, the left or right one beside it), so what is left of a rectangle is one again.
    */
   static void worldRects(boolean full) {
      worldN = 0;
      int[] s = rects[0], r = rects[1];
      for (int i = 0; i < rectN[0]; i++) {
         System.arraycopy(s, i * 4, worldRect, worldN++ * 4, 4);
      }
      for (int i = 0; i < rectN[1]; i++) {
         int a = r[i * 4], b = r[i * 4 + 1], c = r[i * 4 + 2], d = r[i * 4 + 3];
         for (int k = 0; k < rectN[0] && !full; k++) {
            int sa = s[k * 4], sb = s[k * 4 + 1], sc = s[k * 4 + 2], sd = s[k * 4 + 3];
            if (sa == 0 && sc == W) { // lower or upper edge
               if (sb == 0) {
                  b = Math.max(b, sd);
               } else {
                  d = Math.min(d, sb);
               }
            } else if (sa == 0) {
               a = Math.max(a, sc);
            } else {
               c = Math.min(c, sa);
            }
         }
         if (c > a && d > b) {
            int o = worldN++ * 4;
            worldRect[o] = a;
            worldRect[o + 1] = b;
            worldRect[o + 2] = c;
            worldRect[o + 3] = d;
         }
      }
   }

   /** The world buffer's colour in a window rectangle into the picture. */
   private static void store(int[] r, int o) {
      System.arraycopy(r, o, rects[2], 0, 4);
      rectN[2] = 1;
      int n = cut(2);
      for (int p = 0; p < n * 6; p += 6) {
         KeepFx.store(color, piece[p], piece[p + 1], piece[p + 2], piece[p + 3], piece[p + 4], piece[p + 5]);
      }
      rectN[2] = 0;
   }

   /** The picture's framebuffer: colour and depth, no more. */
   static int colourTarget() {
      return fbo;
   }

   static void scissorBack() {
      if (!scissor) {
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
      }
      GL11.glScissor(0, 0, W, H);
   }

   private static final int REFRESH_EVERY = 16;
   private static int refreshStep = -1; // the last band that was drawn (keepEffects)
   static int refresh = Config.DEV_KEEP_REFRESH;
   static int[] texId = new int[256], depId = new int[256], lightId = new int[256];
   private static int stateWrong, stateSeen;

   /** devKeepCheck: did the frame's stream leave the state a redraw needs? (asks the driver; not on macOS) */
   private static void stateProbe() {
      if (plainOnly()) {
         return;
      }
      stateSeen++;
      int func = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC), df = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
      boolean on = GL11.glIsEnabled(GL11.GL_ALPHA_TEST), dt = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
      if ((func != GL11.GL_GREATER || df != GL11.GL_LEQUAL || !on || !dt) && (stateWrong++ < 20 || stateWrong % 500 == 0)) {
         Log.info("keepCheck: state before a redraw, frame " + frame + ": alpha test " + on + " 0x" + Integer.toHexString(func) + " depth test " + dt + " 0x"
            + Integer.toHexString(df) + "; " + stateWrong + " of " + stateSeen);
      }
   }

   /**
    * What is to be drawn again, into {@code rects} (pass 0 the strips, pass 1 the textures); no GL. {@code win}, {@code texId}, {@code depId} hold this
    * frame's n textures; the picture moved by (sx, sy) window pixels since the last frame. True: the picture is drawn whole.
    */
   static boolean plan(int n, int[] index, float[] recs, byte[] filter, int chunkSum, int sx, int sy) {
      rectN[0] = rectN[1] = rectN[2] = 0;
      boolean full = !valid || Math.abs(sx) >= W / 2 || Math.abs(sy) >= H / 2 || Math.abs((chunkSum - baseSum) * CHUNK_STEP) > DEPTH_REACH;
      if (full) {
         scrollX = scrollY = 0;
         baseSum = chunkSum;
         sx = sy = 0;
         box[0] = box[1] = 0;
         box[2] = W;
         box[3] = H;
      } else {
         scrollX = Math.floorMod(scrollX - sx, PW);
         scrollY = Math.floorMod(scrollY - sy, PH);
         strips(box, sx, sy, W, H, G);
      }
      if (fx) {
         full |= KeepFx.lights(1);
      }
      // every texture against the picture
      if (lastList.length < n) {
         lastList = java.util.Arrays.copyOf(lastList, n * 2);
         nowList = new int[n * 2];
      }
      int changed = 0;
      for (int i = 0; i < n; i++) {
         int idx = index[i];
         if (idx >= seenFrame.length) {
            seenFrame = java.util.Arrays.copyOf(seenFrame, Math.max(idx + 1, seenFrame.length * 2));
            seen = java.util.Arrays.copyOf(seen, seenFrame.length * SEEN);
         }
         int o = i * GlModern.REC_FLOATS, q = idx * SEEN, w = i * 4;
         float d = recs[o + 8] - back0(chunkSum);
         int ver = idx < version.length ? version[idx] : 0, tex = texId[i], dep = depId[i];
         boolean known = !full && seenFrame[idx] == frame - 1;
         boolean clean = known && seen[q + 13] == lightId[i] && seen[q + 9] == ver && seen[q + 10] == tex && seen[q + 11] == dep && seen[q + 12] == filter[i] && Math.abs(seen[q + 8] - d) < 3e-6
            && seen[q + 4] == recs[o + 4] && seen[q + 5] == recs[o + 5] && seen[q + 6] == recs[o + 6] && seen[q + 7] == recs[o + 7];
         for (int k = 0; k < 4 && clean; k++) {
            clean = Math.abs(seen[q + k] + ((k & 1) == 0 ? sx : sy) - win[w + k]) < 0.01;
         }
         if (!clean && !full) {
            changed++;
            if (known) {
               add(1, seen[q] + sx, seen[q + 1] + sy, seen[q + 2] + sx, seen[q + 3] + sy);
            }
            add(1, win[w], win[w + 1], win[w + 2], win[w + 3]);
         }
         seen[q] = win[w];
         seen[q + 1] = win[w + 1];
         seen[q + 2] = win[w + 2];
         seen[q + 3] = win[w + 3];
         seen[q + 4] = recs[o + 4];
         seen[q + 5] = recs[o + 5];
         seen[q + 6] = recs[o + 6];
         seen[q + 7] = recs[o + 7];
         seen[q + 8] = d;
         seen[q + 9] = ver;
         seen[q + 10] = tex;
         seen[q + 11] = dep;
         seen[q + 12] = filter[i];
         seen[q + 13] = lightId[i];
         seenFrame[idx] = frame;
         nowList[i] = idx;
      }
      if (!full) { // gone since the last frame
         for (int i = 0; i < lastN; i++) {
            int idx = lastList[i], q = idx * SEEN;
            if (seenFrame[idx] != frame) {
               changed++;
               if (!trim(box, seen[q] + sx, seen[q + 1] + sy, seen[q + 2] + sx, seen[q + 3] + sy, W, H)) {
                  add(1, seen[q] + sx, seen[q + 1] + sy, seen[q + 2] + sx, seen[q + 3] + sy);
               }
            }
         }
         limit(1, fx ? FX_RECTS : MAX_RECTS);
         for (int max = fx ? FX_RECTS : MAX_RECTS; pieces(1) > 16; ) { // a rectangle over the wrap-around is up to four
            limit(1, --max);
         }
         long area = 0;
         for (int i = 0; i < rectN[1]; i++) {
            area += (long)(rects[1][i * 4 + 2] - rects[1][i * 4]) * (rects[1][i * 4 + 3] - rects[1][i * 4 + 1]);
         }
         st[ST_AREA] += area;
         if (area > (long)W * H * 7 / 10) {
            full = true;
         }
      }
      int[] t = lastList;
      lastList = nowList;
      nowList = t;
      lastN = n;
      valid = true;
      st[ST_FRAMES]++;
      st[ST_CHANGED] += changed;
      if (full) {
         st[ST_FULL]++;
         rectN[0] = 0;
         rectN[1] = 1;
         int[] r = rects[1];
         r[0] = box[0] = 0;
         r[1] = box[1] = 0;
         r[2] = box[2] = W;
         r[3] = box[3] = H;
      } else if (refresh > 0) {
         // a band of the picture's own rows drawn again whatever is known of it: a spot that went wrong for a reason not foreseen lasts `refresh` frames
         // at most. Not a thin one every frame: the pass itself cost the M1 Pro 6 % of its frame rate. The window's part only: beside it this frame's
         // list is not complete.
         // keepEffects blends its light once over every place, so there the band is one of the textures' rectangles, in the next frame that has none
         int step = frame / REFRESH_EVERY;
         if (fx ? step != refreshStep && rectN[1] == 0 : frame % REFRESH_EVERY == 0) {
            if (fx) {
               refreshStep = refreshStep < 0 || step - refreshStep > 8 ? step : refreshStep + 1; // one that had to wait comes after it
               step = refreshStep;
            }
            int all = Math.max(1, refresh / REFRESH_EVERY), k = step % all, from = (int)((long)PH * k / all), e = (int)((long)PH * (k + 1) / all),
               y = Math.floorMod(from - scrollY, PH);
            for (int m = 0; m < 2; m++, y -= PH) {
               int a = Math.max(y, 0), z = Math.min(y + e - from, H);
               if (a < z) {
                  put(fx ? 1 : 2, 0, a, W, z);
               }
            }
         }
      }
      return full;
   }

   /** The camera chunk's share of a record's depth, so that what is kept is the texture's own place. */
   private static float back0(int chunkSum) {
      return (chunkSum - baseSum) * CHUNK_STEP;
   }

   private static int[] nowList = new int[512];

   // ------------------------------------------------------------------------------------------------ render thread: drawing

   static final float[] clear = new float[4];
   private static final float[] M16 = new float[16];
   static final int[] piece = new int[32 * 6]; // window rectangle, then what its texels are away
   static final String COPY_VERT = "#version 330\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }\n";
   static final String COPY_FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D C;",
      "uniform sampler2D D;",
      "uniform ivec4 at;    // scroll, size",
      "uniform float back;  // the picture's fixed chunk to the camera's",
      "layout(location = 0) out vec4 colour;",
      "void main() {",
      "  ivec2 p = ivec2(gl_FragCoord.xy) + at.xy;",
      "  p -= ivec2(greaterThanEqual(p, at.zw)) * at.zw;",
      "  float d = texelFetch(D, p, 0).r;",
      "  colour = texelFetch(C, p, 0);",
      "  gl_FragDepth = d >= 1.0 ? 1.0 : (d - 0.25) * 2.0 - back;",
      "}",
      "");

   private static boolean ready(GlModern.Batch b, int target) {
      if (!KeepDraw.ready(b)) {
         return false;
      }
      if (!started) {
         GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
         int[] vp = new int[4];
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
         int[] box = new int[4];
         GL11.glGetIntegerv(GL11.GL_SCISSOR_BOX, box);
         scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
         if (vp[0] != 0 || vp[1] != 0 || vp[2] != b.screenW || vp[3] != b.screenH || scissor && !java.util.Arrays.equals(vp, box)) {
            failed = true; // a viewport this was not written for
         }
         Log.info("keepPicture: " + (failed ? "off" : "ready") + ", world framebuffer " + target + ", viewport " + java.util.Arrays.toString(vp) + ", scissor " + scissor + " " + java.util.Arrays.toString(box) + ", clear depth " + GL11.glGetFloat(GL11.GL_DEPTH_CLEAR_VALUE) + ", clear colour " + java.util.Arrays.toString(clear));
         world = target;
         if (failed) {
            return false;
         }
         started = true;
      }
      int g = fx ? 0 : Config.DEV_KEEP_GUARD_PX;
      if (color == 0 || !valid && (texW != b.screenW || texH != b.screenH || G != g)) {
         if (color != 0) {
            GL30.glDeleteFramebuffers(fbo);
            GL11.glDeleteTextures(color);
            GL11.glDeleteTextures(depth);
         }
         W = texW = b.screenW;
         H = texH = b.screenH;
         G = g;
         made++;
         PW = W + 2 * G;
         PH = H + 2 * G;
         color = KeepDraw.texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, PW, PH);
         depth = KeepDraw.texture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, PW, PH);
         fbo = KeepDraw.framebuffer(color, depth, GL30.GL_DEPTH_ATTACHMENT);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target);
      }
      W = b.screenW;
      H = b.screenH;
      return true;
   }

   private static boolean started;

   private static int texW, texH, made; // made: which picture it is (GL gives a deleted texture's number to the next one)
   private static boolean scissor;

   /** A pass's rectangles cut where the picture wraps around, into {@code piece}; how many. */
   static int cut(int pass) {
      int n = 0;
      int[] r = rects[pass];
      for (int i = 0; i < rectN[pass]; i++) {
         int o = i * 4;
         for (int wx = lap(r[o] + scrollX, PW); wx * PW < r[o + 2] + scrollX; wx++) { // the wrap-around cuts where window pixel + scroll is a multiple of the size
            int ox = scrollX - wx * PW, x0 = Math.max(r[o], -ox), x1 = Math.min(r[o + 2], PW - ox);
            for (int wy = lap(r[o + 1] + scrollY, PH); wy * PH < r[o + 3] + scrollY; wy++) {
               int oy = scrollY - wy * PH, y0 = Math.max(r[o + 1], -oy), y1 = Math.min(r[o + 3], PH - oy);
               if (x1 > x0 && y1 > y0) {
                  int p = n * 6;
                  piece[p] = x0;
                  piece[p + 1] = y0;
                  piece[p + 2] = x1;
                  piece[p + 3] = y1;
                  piece[p + 4] = ox;
                  piece[p + 5] = oy;
                  n++;
               }
            }
         }
      }
      return n;
   }

   /** Clears a pass's rectangles in the picture and lays every texture that reaches into them again, in the composite's order. */
   private static void redraw(GlModern.Batch b, int pass, float back) {
      int n = cut(pass);
      st[ST_PIECES] += n;
      if (fx) {
         for (int i = 0; i < n; i++) {
            int p = i * 6;
            GL41.glScissorIndexed(0, piece[p] + piece[p + 4], piece[p + 1] + piece[p + 5], piece[p + 2] - piece[p], piece[p + 3] - piece[p + 1]);
            KeepFx.clearPiece();
         }
         for (int i = 0; i < n; i++) {
            int p = i * 6;
            GL41.glViewportIndexedf(i, piece[p + 4], piece[p + 5], W, H);
            GL41.glScissorIndexed(i, piece[p] + piece[p + 4], piece[p + 1] + piece[p + 5], piece[p + 2] - piece[p], piece[p + 3] - piece[p + 1]);
         }
         st[ST_PAIRS] += KeepFx.attributes(b, win, piece, n, back);
         return;
      }
      st[ST_PAIRS] += KeepDraw.redraw(b, piece, n, win, back, G, PW, PH, drawMatrix());
   }

   private static final org.joml.Matrix4f WIDE = new org.joml.Matrix4f();

   /** The composite's matrix for a viewport that is the guard wider on each side. */
   private static float[] drawMatrix() {
      return (G == 0 ? GlModern.MVP : WIDE.scaling((float)((double)W / PW), (float)((double)H / PH), 1F).mul(GlModern.MVP)).get(M16);
   }

   // ------------------------------------------------------------------------------------------------ counters

   private static final int ST_FRAMES = 0, ST_FULL = 1, ST_OLD = 2, ST_CHANGED = 3, ST_AREA = 4, ST_PIECES = 5, ST_PAIRS = 6, ST_ASIDE = 7;
   private static final long[] st = new long[8];
   private static long lastLog;

   private static void log() {
      long t = System.nanoTime();
      if (!Config.INSTRUMENT || t - lastLog < 10_000_000_000L) {
         return;
      }
      if (lastLog != 0L && st[ST_FRAMES] > 0) {
         double f = st[ST_FRAMES];
         Log.info(String.format(java.util.Locale.ROOT, "keepPicture: frames %d, drawn whole %d, the old way %d; a frame: %.2f textures changed, %.1f %% of the screen, %.1f pieces, %.1f quads; stepped aside in %d frames, %d changes of side",
            st[ST_FRAMES], st[ST_FULL], st[ST_OLD], st[ST_CHANGED] / f, st[ST_AREA] / f / W / H * 100.0, st[ST_PIECES] / f, st[ST_PAIRS] / f, st[ST_ASIDE], asides));
      }
      java.util.Arrays.fill(st, 0L);
      lastLog = t;
   }

   // ------------------------------------------------------------------------------------------------ dev: what a kept picture could save (devKeepProbe)

   private static final int VARIANTS = 6;
   private static int variant = -1;
   private static int keepColor, keepDepth, keepFbo, progBoth, progColor, progDepth, vao;
   private static final java.util.IdentityHashMap<FBORenderChunk, Boolean> lastSet = new java.util.IdentityHashMap<>();
   private static final StringBuilder camLog = new StringBuilder();
   private static int camLines, frames, entered, left, shown;
   private static double lastPx, lastPy, minFix = 9, maxFix = -9;
   private static long lastLogNs;
   private static volatile int rtChanged, rtFramesWith, rtFrames, rtMax;
   private static int rtThis;

   private static final class Probe extends TextureDraw.GenericDrawer {
      int variant, w, h;
      boolean end;

      @Override
      public void render() {
         try {
            if (this.end) {
               GpuSections.markNow("after.v" + this.variant, true);
            } else {
               this.run();
            }
         } catch (Throwable t) {
            Log.warn("keepPicture probe: " + t);
         }
      }

      private void run() {
         rtFrames++;
         rtChanged += rtThis;
         rtMax = Math.max(rtMax, rtThis);
         if (rtThis > 0) {
            rtFramesWith++;
         }
         rtThis = 0;
         int fbo = TextureFBO.lastID, depth = FogPass.sceneDepthTexture(fbo), color = ((Texture)Core.getInstance().getOffscreenBuffer().getTexture()).getID();
         if (depth == 0 || color <= 0) {
            return;
         }
         if (keepColor == 0) {
            this.init();
         }
         int prog = FinishPass.save();
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glEnable(GL11.GL_DEPTH_TEST);
         GL11.glDepthFunc(GL11.GL_ALWAYS);
         GL11.glDepthMask(true);
         GL30.glBindVertexArray(vao);
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         GpuSections.markNow("keep.save", false);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, keepFbo);
         draw(progBoth, color, depth);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GpuSections.markNow("keep.save", true);
         String s = "keep.v" + this.variant;
         GpuSections.markNow(s, false);
         switch (this.variant) {
            case 1: draw(progBoth, keepColor, keepDepth); break;
            case 2: GL11.glDepthMask(false); draw(progColor, keepColor, keepDepth); break;
            case 3:
               GL43.glCopyImageSubData(keepColor, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, color, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, this.w, this.h, 1);
               GL43.glCopyImageSubData(keepDepth, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, depth, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, this.w, this.h, 1);
               break;
            case 4:
               GL45.glBlitNamedFramebuffer(keepFbo, fbo, 0, 0, this.w, this.h, 0, 0, this.w, this.h, GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
               break;
            case 5: GL11.glColorMask(false, false, false, false); draw(progDepth, keepColor, keepDepth); GL11.glColorMask(true, true, true, true); break;
            default: break;
         }
         GpuSections.markNow(s, true);
         GL30.glBindVertexArray(0);
         GL11.glDepthMask(true);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         FinishPass.restore(prog);
         GpuSections.markNow("after.v" + this.variant, false);
      }

      private static void draw(int p, int c, int d) {
         GL20.glUseProgram(p);
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, d);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, c);
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      }

      private void init() {
         keepColor = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(keepColor, 1, GL11.GL_RGBA8, this.w, this.h);
         keepDepth = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
         GL45.glTextureStorage2D(keepDepth, 1, GL30.GL_DEPTH24_STENCIL8, this.w, this.h);
         for (int t : new int[] {keepColor, keepDepth}) {
            GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         }
         keepFbo = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferTexture(keepFbo, GL30.GL_COLOR_ATTACHMENT0, keepColor, 0);
         GL45.glNamedFramebufferTexture(keepFbo, GL30.GL_DEPTH_STENCIL_ATTACHMENT, keepDepth, 0);
         String vs = "#version 330\nvoid main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }\n";
         String c = "  colour = texelFetch(C, ivec2(gl_FragCoord.xy), 0);\n", d = "  gl_FragDepth = texelFetch(D, ivec2(gl_FragCoord.xy), 0).r;\n";
         String h = "#version 330\nuniform sampler2D C;\nuniform sampler2D D;\nlayout(location = 0) out vec4 colour;\nvoid main() {\n";
         progBoth = Shaders.program("keepProbe", vs, h + c + d + "}\n");
         progColor = Shaders.program("keepProbe", vs, h + c + "}\n");
         progDepth = Shaders.program("keepProbe", vs, h + d + "}\n");
         for (int p : new int[] {progBoth, progColor, progDepth}) {
            GL20.glUseProgram(p);
            GL20.glUniform1i(GL20.glGetUniformLocation(p, "C"), 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(p, "D"), 1);
         }
         vao = GL45.glCreateVertexArrays();
         int[] vp = new int[4];
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
         Log.info("keepPicture probe: " + this.w + "x" + this.h + " viewport " + java.util.Arrays.toString(vp) + " scissor " + GL11.glIsEnabled(GL11.GL_SCISSOR_TEST) + " depth clear " + GL11.glGetFloat(GL11.GL_DEPTH_CLEAR_VALUE));
      }
   }

   /** Game thread, after the chunk composite was queued. */
   public static void afterComposite(int player) {
      if (!Config.DEV_KEEP_PROBE) {
         return;
      }
      stats(player);
      variant = (variant + 1) % VARIANTS;
      Probe p = new Probe();
      p.variant = variant;
      p.w = Core.getInstance().getScreenWidth();
      p.h = Core.getInstance().getScreenHeight();
      SpriteRenderer.instance.drawGeneric(p);
   }

   /** Game thread, after the last thing drawn over the composite. */
   public static void afterWorld() {
      if (Config.DEV_KEEP_PROBE && variant >= 0) {
         Probe p = new Probe();
         p.variant = variant;
         p.end = true;
         SpriteRenderer.instance.drawGeneric(p);
      }
   }

   private static void stats(int player) {
      frames++;
      java.util.ArrayList<FBORenderChunk> now = FBORenderChunkManager.instance.toRenderThisFrame;
      shown += now.size();
      int in = 0;
      for (FBORenderChunk rc : now) {
         if (lastSet.remove(rc) == null) {
            in++;
         }
      }
      entered += in;
      left += lastSet.size();
      lastSet.clear();
      for (FBORenderChunk rc : now) {
         lastSet.put(rc, Boolean.TRUE);
      }
      PlayerCamera cam = IsoCamera.cameras[player];
      float zoom = IsoCamera.frameState.zoom;
      double px = -(double)IsoCamera.getOffX() / zoom + cam.fixJigglyModelsX, py = -(double)IsoCamera.getOffY() / zoom + cam.fixJigglyModelsY;
      minFix = Math.min(minFix, Math.min(cam.fixJigglyModelsX, cam.fixJigglyModelsY));
      maxFix = Math.max(maxFix, Math.max(cam.fixJigglyModelsX, cam.fixJigglyModelsY));
      long t = System.nanoTime();
      if (t - lastLogNs > 5_000_000_000L) {
         Log.info("keepPicture probe: frames " + frames + " textures a frame " + shown / frames + " entered " + (float)entered / frames + " left " + (float)left / frames
            + "; drawn into: " + rtChanged + " in " + rtFramesWith + " of " + rtFrames + " frames, most " + rtMax + "; jiggle fix " + minFix + ".." + maxFix + " px" + camLog);
         frames = entered = left = shown = 0;
         rtChanged = rtFramesWith = rtFrames = rtMax = 0;
         minFix = 9;
         maxFix = -9;
         camLines = 0;
         camLog.setLength(0);
         lastLogNs = t;
      }
      if (camLines++ < 12) {
         camLog.append(String.format(java.util.Locale.ROOT, " [%.3f,%.3f off %.2f,%.2f fix %.3f,%.3f d %.3f,%.3f]", px, py, IsoCamera.getOffX(), IsoCamera.getOffY(), cam.fixJigglyModelsX, cam.fixJigglyModelsY, px - lastPx, py - lastPy));
      }
      lastPx = px;
      lastPy = py;
   }
}
