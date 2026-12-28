package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.GLCapabilities;
import zombie.core.Core;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;

/**
 * The GL 4.3-4.6 API pass (2026-11-17, {@code docs/findings-gl-modern-2026-11-17.md}): what direct state access and
 * multi-draw indirect buy on the render thread, as measured keys (off by default; macOS stops at GL 4.1, so both need
 * {@link #available()} and fall back to the stock path).
 *
 * <p>{@code compositeMdi}: the chunk-level composite. Stock starts the chunk shader once per chunk-level texture (its
 * DEPTH sampler and chunkDepth uniforms, the pzopt hooks), sets blend / depth state, binds the colour and depth textures and
 * draws one quad from the sprite ring buffer, ~200 times a frame. Here the game thread collects one record per texture
 * (screen rectangle, texture coordinates, chunk depth, the two textures and the colour's filters) and queues one generic
 * drawer; the render thread uploads the records into a shader storage buffer and draws them with
 * {@code glMultiDrawArraysIndirect}, 16 textures per call (units 0-15 colour, 16-31 depth, bound with one
 * {@code glBindTextures} each; a static indirect buffer whose baseInstance is the record index, gl_DrawID picks the unit
 * pair). The colour's min / mag filters come from sampler objects (bound with {@code glBindSamplers}) so the textures' own
 * state stays what the stock path left; the depth samples with its own state like stock. Only when the composite is the
 * stock program (no per-pixel lighting, relief, reflections, sun / cloud shadows, sway, god rays, sprite filter).
 *
 * <p>{@code glDsa}: the vision-cone polygon (VisibilityPolygon2.Drawer.PolygonData.draw), the render thread's biggest
 * bind-to-edit site on the flip (~15 us a frame): bind, glBufferSubData, three enables, three attribute pointers, draw,
 * three disables, unbind. With DSA a VAO made once with {@code glCreateVertexArrays} / {@code glVertexArrayAttribFormat}
 * holds the layout; a frame is {@code glNamedBufferSubData}, bind VAO, draw, bind VAO 0.
 *
 * <p>{@code devGlAlternate=<ms>}: the keys listed in {@code devGlAlternateKeys} switch off and on (ABBA) within one run, and
 * the GPU sections {@code composite} / {@code vispoly} carry {@code .on} / {@code .off} ({@code gpuSections=true}: GPU
 * time and the render thread's time between the markers, {@code harness/glab.py}).
 *
 * <p>{@code devMdiCycle=off,k16,k1,...} (2026-11-28, the vertex-pull pass): with devGlAlternate, one composite variant per
 * period in the listed order ({@link #VARIANT_NAMES}: grouping 16 or 1, switch with textureGrad or implicit derivatives, sampler
 * objects or the textures' own state, the stock GLSL 1.20 fragment shader, no reads, colour only, no fragment depth, direct
 * multi-draw); the composite section gets {@code .<variant>}. On the desktop (RTX 4090) the 16-texture form was 0.2-0.3 ms
 * of GPU a frame cheaper than stock and one draw per texture was not: stock-like composite tails (p99 ~3 ms vs ~1 ms).
 */
public final class GlModern {
   private GlModern() {
   }

   private static final int K = Math.max(1, Math.min(16, Config.DEV_MDI_K)); // textures a multi-draw call (units 0..K-1 colour, K..2K-1 depth)
   /** devMdiCycle's variant names (index = VARIANTS index); "off" is the stock composite. */
   static final String[] VARIANT_NAMES = {"k16", "k16i", "k1", "k1ns", "fs120", "flat", "color", "nofd", "k16d", "k2", "k4", "k8", "kall", "k16m", "mesh", "meshg", "meshflat", "k16mnd", "k16mnc", "k16mnfd", "bboxm", "k16f", "k16fdq", "k16mdq", "k16mcz", "k16cz", "k16mzp"};
   static final int REC_FLOATS = 12; // vec4 rect (x0, y0, x2, y2), vec4 uv (u start, v start, u end, v end), vec4 (chunkDepth, 0, 0, 0)
   private static final int MAX_RECS = 4096;
   // record buffer slots, one a frame round robin, written through a persistent coherent mapping: 8 slots against the
   // at most 4 frames in flight that persistentVboFrameSync (persistentVboSlots 4) allows, so no fence of our own.
   // A glNamedBufferSubData into it cost +227 us of GPU a frame on radeonsi (runs glm-ab1/2/k1): the upload into a buffer
   // still in use is staged and synchronised before the shader reads it.
   private static final int SLOTS = 8;

   // ---- availability ----
   private static volatile Boolean avail;
   private static volatile boolean probeQueued;

   /**
    * GL 4.5 + multi-bind + shader draw parameters. Decided on the render thread (the game thread has no GL context): a
    * game-thread call before that queues a probe drawer once and answers false.
    */
   public static boolean available() {
      Boolean a = avail;
      if (a != null) {
         return a;
      }
      GLCapabilities c;
      try {
         c = GL.getCapabilities();
      } catch (Throwable t) {
         c = null;
      }
      if (c == null) {
         if (!probeQueued && (Config.COMPOSITE_MDI || Config.GL_DSA || ALT)) {
            probeQueued = true;
            SpriteRenderer.instance.drawGeneric(new TextureDraw.GenericDrawer() {
               @Override
               public void render() {
                  available();
               }
            });
         }
         return false;
      }
      a = c.OpenGL45 && c.OpenGL44 && (c.OpenGL46 || c.GL_ARB_shader_draw_parameters) && !CoreGl.active;
      avail = a;
      Log.info("gl modern: GL 4.5 / multi-bind / draw parameters " + (a ? "available" : "not available") + "; compositeMdi=" + Config.COMPOSITE_MDI + " glDsa=" + Config.GL_DSA
         + (ALT ? ", alternating " + Config.DEV_GL_ALTERNATE_KEYS + " every " + Config.DEV_GL_ALTERNATE + " ms" : ""));
      return a;
   }

   // ---- the within-run alternation (game thread decides per frame) ----
   private static final boolean ALT = Config.DEV_GL_ALTERNATE > 0;
   private static final boolean ALT_MDI = ALT && ("," + Config.DEV_GL_ALTERNATE_KEYS.replace(" ", "") + ",").contains(",compositeMdi,");
   private static final boolean ALT_DSA = ALT && ("," + Config.DEV_GL_ALTERNATE_KEYS.replace(" ", "") + ",").contains(",glDsa,");
   private static long t0;
   private static int phaseFrame = Integer.MIN_VALUE;
   private static boolean phaseOff;
   // devMdiCycle (2026-11-28, the vertex-pull pass): compositeMdi variants one per devGlAlternate period, in the listed
   // order (-1 = off, the stock composite); the GPU section "composite" gets .<variant name>
   private static final int[] CYCLE = parseCycle(Config.DEV_MDI_CYCLE);
   private static final boolean CYCLE_ON = ALT && CYCLE.length > 0;
   private static int cycleIdx;

   /** Game thread: false in the off half of this frame (ABBA every devGlAlternate ms from the first call). */
   private static boolean phaseOn() {
      if (!ALT) {
         return true;
      }
      int f = zombie.iso.IsoWorld.instance == null ? 0 : zombie.iso.IsoWorld.instance.getFrameNo();
      if (f != phaseFrame) {
         phaseFrame = f;
         long now = System.currentTimeMillis();
         if (t0 == 0L) {
            t0 = now;
            Log.info("gl modern: alternating " + Config.DEV_GL_ALTERNATE_KEYS + " every " + Config.DEV_GL_ALTERNATE + " ms from epoch_ms " + t0 + " (on first)");
         }
         long period = (now - t0) / Config.DEV_GL_ALTERNATE;
         phaseOff = ((period + 1L) >> 1 & 1L) == 1L;
         if (CYCLE_ON) {
            cycleIdx = CYCLE[(int)(period % CYCLE.length)];
         }
      }
      return !phaseOff;
   }

   /** Whether devGlAlternateKeys lists {@code key}. */
   public static boolean altKey(String key) {
      return ALT && ("," + Config.DEV_GL_ALTERNATE_KEYS.replace(" ", "") + ",").contains("," + key + ",");
   }

   private static volatile long clockT0;

   /**
    * Any thread: the ABBA half by the wall clock (true = on), for keys the render thread switches itself per frame
    * (ringSharedIndex, devRingPad, uniformCache; 2026-12-05). Its own epoch, logged once in the form harness scripts read.
    */
   public static boolean clockPhaseOn() {
      return !ALT || (clockPeriod() + 1L >> 1 & 1L) == 0L;
   }

   /** The wall-clock period index of {@link #clockPhaseOn} (-1 without devGlAlternate). */
   public static long clockPeriod() {
      if (!ALT) {
         return -1L;
      }
      long now = System.currentTimeMillis();
      long t = clockT0;
      if (t == 0L) {
         synchronized (GlModern.class) {
            if (clockT0 == 0L) {
               clockT0 = now;
               Log.info("gl modern: render-thread keys of " + Config.DEV_GL_ALTERNATE_KEYS + " alternate every " + Config.DEV_GL_ALTERNATE + " ms from epoch_ms " + now + " (on first)");
            }
            t = clockT0;
         }
      }
      return (now - t) / Config.DEV_GL_ALTERNATE;
   }

   /** Game thread, devMdiCycle: this frame's variant (-1 = the stock composite). */
   private static int cycleVariant() {
      phaseOn();
      return cycleIdx;
   }

   private static int[] parseCycle(String spec) {
      if (spec == null || spec.isBlank()) {
         return new int[0];
      }
      String[] parts = spec.replace(" ", "").split(",");
      int[] out = new int[parts.length];
      int n = 0;
      for (String p : parts) {
         if (p.equals("off")) {
            out[n++] = -1;
            continue;
         }
         if (p.equals("stock")) { // the game's own composite even when compositeCull is set (2026-12-21)
            out[n++] = STOCK_VARIANT;
            continue;
         }
         int v = -2;
         for (int i = 0; i < VARIANT_NAMES.length; i++) {
            if (VARIANT_NAMES[i].equals(p)) {
               v = i;
            }
         }
         if (v == -2) {
            Log.warn("gl modern: devMdiCycle: unknown variant " + p + " (known: off, " + String.join(", ", VARIANT_NAMES) + ")");
            continue;
         }
         out[n++] = v;
      }
      return java.util.Arrays.copyOf(out, n);
   }

   /** devMdiCycle's pseudo-variant "stock": the game's own composite (compositeCull's path skipped in that period). */
   static final int STOCK_VARIANT = -3;

   /** Game thread: this frame's devMdiCycle variant is "stock" (FBORenderCell skips compositeCull's path too). */
   public static boolean stockNow() {
      return CYCLE_ON && cycleVariant() == STOCK_VARIANT;
   }

   /** Some composite variant draws {@link CompositeMesh}'s covers (they are made with the masks then). */
   static boolean meshWanted() {
      if (Config.COMPOSITE_MESH && Overrides.enabled()) {
         return true;
      }
      for (int v : CYCLE) {
         if (v >= 0 && VARIANTS[v].mesh != 0) {
            return true;
         }
      }
      return false;
   }

   /** Some composite variant reads pzopt.Cull's fine mask (Cull makes the atlas then). */
   static boolean fineWanted() {
      if (Config.COMPOSITE_MESH && Overrides.enabled()) {
         return true;
      }
      for (int v : CYCLE) {
         if (v >= 0 && VARIANTS[v].fine) {
            return true;
         }
      }
      return false;
   }

   /** Game thread: the composite goes through the multi-draw path this frame. */
   public static boolean mdiNow() {
      return (Config.COMPOSITE_MDI || Config.COMPOSITE_MESH || Config.COMPOSITE_MASKED || ALT_MDI || CYCLE_ON) && !broken && Overrides.enabled() && available() && (stockComposite() || KeepFx.now())
         && (CYCLE_ON ? cycleVariant() >= 0 : !ALT_MDI || phaseOn())
         || KeepPicture.recordsNow() && Overrides.enabled() && stockComposite();
   }

   /** Game thread: DSA for the vision cone this frame (the render thread follows the marker {@link #frameMarker} queues). */
   public static boolean dsaNow() {
      return (Config.GL_DSA || ALT_DSA) && Overrides.enabled() && available() && (!ALT_DSA || phaseOn());
   }

   /** A GPU section's name with this frame's half when its key alternates (unchanged otherwise). */
   public static String section(String base, boolean dsaSection) {
      if (!dsaSection && CYCLE_ON) {
         int v = cycleVariant();
         return base + "." + (v == STOCK_VARIANT ? "stock" : v < 0 ? "off" : VARIANT_NAMES[v]);
      }
      if (dsaSection ? !ALT_DSA : !ALT_MDI) {
         return base;
      }
      return phaseOn() ? base + ".on" : base + ".off";
   }

   /** The chunk composite is the game's own program (none of the pzopt patches that rewrite it is active). */
   private static boolean stockComposite() {
      return !Config.PIXEL_LIGHT && !Config.RELIEF && !Config.SSR && !Config.SUN_SHADOWS && !Config.FOLIAGE_SWAY && !Config.GOD_RAYS
         && "stock".equals(Config.SPRITE_FILTER) && !Config.AO;
   }

   // ---- render-thread flag for glDsa, set in stream order ----
   private static volatile boolean rtDsa;
   private static final ArrayList<Flag> flagPool = new ArrayList<>();

   private static final class Flag extends TextureDraw.GenericDrawer {
      boolean dsa;

      @Override
      public void render() {
         rtDsa = this.dsa;
      }

      @Override
      public void postRender() {
         synchronized (flagPool) {
            flagPool.add(this);
         }
      }
   }

   /** Game thread, once a frame before the world draws: the render thread's DSA choice for this frame. */
   public static void frameMarker() {
      if (CYCLE_ON && !Config.DEV_MESH_DIFF.isEmpty()) { // devMeshDiff: the presented frame's variant for the picture check
         int v = cycleVariant();
         CompositeMesh.queueVariant(v == STOCK_VARIANT ? "stock" : v < 0 ? "off" : VARIANT_NAMES[v]);
      }
      if (!(Config.GL_DSA || ALT_DSA)) {
         return;
      }
      Flag f;
      synchronized (flagPool) {
         f = flagPool.isEmpty() ? new Flag() : flagPool.remove(flagPool.size() - 1);
      }
      f.dsa = dsaNow();
      SpriteRenderer.instance.drawGeneric(f);
   }

   /** Render thread: the vision cone's upload / draw takes the DSA path. */
   public static boolean rtDsa() {
      return rtDsa;
   }

   // ---- glDsa: the vision-cone polygon ----
   private static int visVao;

   /**
    * Render thread: VisibilityPolygon2.Drawer.PolygonData.draw with direct state access. {@code buffer} is the polygon's
    * own GL buffer (made by the stock path, GL_DYNAMIC_DRAW, at least {@code data.limit()} floats); the layout (3 floats
    * position, 1, 1; stride 20) is the stock one, held by a VAO made once.
    */
   public static void visPolyDraw(int buffer, FloatBuffer data) {
      if (visVao == 0) {
         visVao = GL45.glCreateVertexArrays();
         GL45.glVertexArrayAttribFormat(visVao, 0, 3, GL11.GL_FLOAT, false, 0);
         GL45.glVertexArrayAttribFormat(visVao, 1, 1, GL11.GL_FLOAT, false, 12);
         GL45.glVertexArrayAttribFormat(visVao, 2, 1, GL11.GL_FLOAT, false, 16);
         for (int i = 0; i < 3; i++) {
            GL45.glVertexArrayAttribBinding(visVao, i, 0);
            GL45.glEnableVertexArrayAttrib(visVao, i);
         }
      }
      GL45.glNamedBufferSubData(buffer, 0L, data);
      GL45.glVertexArrayVertexBuffer(visVao, 0, buffer, 0L, 20); // the polygon's buffer can change (one per player / polygon)
      GL30.glBindVertexArray(visVao);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, data.limit() / 5);
      GL30.glBindVertexArray(0);
      // the stock draw leaves VAO 0 with attributes 0-2 disabled and no array buffer bound: the same here, so the next
      // draws see the state they saw before
      GL20.glDisableVertexAttribArray(0);
      GL20.glDisableVertexAttribArray(1);
      GL20.glDisableVertexAttribArray(2);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
      visDraws++;
   }

   private static long visDraws;

   // ---- compositeMdi: game thread ----
   private static final ArrayList<Batch> batchPool = new ArrayList<>();

   static final class Batch extends TextureDraw.GenericDrawer {
      // keepPicture: may the kept picture draw this frame, and the camera it was recorded with
      boolean keep;
      boolean fx; // keepEffects: enhancements patch the chunk programs
      float zoom;
      double camX, camY;
      int chunkSum, screenW, screenH, mode;
      float[] recs = new float[64 * REC_FLOATS];
      Texture[] color = new Texture[64];
      Texture[] depth = new Texture[64];
      byte[] filter = new byte[64]; // bit 0 mipmapped min filter, bit 1 linear mag filter
      int[] index = new int[64]; // devMdiMask: the FBORenderChunk's pool index (pzopt.Cull's mask slot), -1 unknown
      int n;
      int variant; // index into VARIANTS (devMdiCycle) or DEFAULT_VARIANT

      void add(float x0, float y0, float x2, float y2, Texture tex, Texture depthTex, float chunkDepth, boolean mip, boolean magLinear, int poolIndex) {
         if (this.n == this.color.length) {
            int cap = this.n * 2;
            this.recs = java.util.Arrays.copyOf(this.recs, cap * REC_FLOATS);
            this.color = java.util.Arrays.copyOf(this.color, cap);
            this.depth = java.util.Arrays.copyOf(this.depth, cap);
            this.filter = java.util.Arrays.copyOf(this.filter, cap);
            this.index = java.util.Arrays.copyOf(this.index, cap);
         }
         this.index[this.n] = poolIndex;
         float us = tex.getXStart();
         float ue = tex.getXEnd();
         if (tex.flip) { // the ring buffer swaps u0 / u1 and u2 / u3 of a flipped texture
            float t = us;
            us = ue;
            ue = t;
         }
         int o = this.n * REC_FLOATS;
         float[] r = this.recs;
         r[o] = x0;
         r[o + 1] = y0;
         r[o + 2] = x2;
         r[o + 3] = y2;
         r[o + 4] = us;
         r[o + 5] = tex.getYStart();
         r[o + 6] = ue;
         r[o + 7] = tex.getYEnd();
         r[o + 8] = chunkDepth;
         r[o + 9] = 0.0F;
         r[o + 10] = 0.0F;
         r[o + 11] = 0.0F;
         this.color[this.n] = tex;
         this.depth[this.n] = depthTex;
         this.filter[this.n] = (byte)((mip ? 1 : 0) | (magLinear ? 2 : 0));
         this.n++;
      }

      @Override
      public void render() {
         KeepPicture.kept = this.keep && KeepPicture.draw(this);
         if (!KeepPicture.kept) {
            if (this.fx) {
               KeepFx.full(this);
            } else {
               KeepPicture.full(this);
            }
         }
      }

      @Override
      public void postRender() {
         java.util.Arrays.fill(this.color, 0, this.n, null);
         java.util.Arrays.fill(this.depth, 0, this.n, null);
         this.n = 0;
         synchronized (batchPool) {
            batchPool.add(this);
         }
      }
   }

   private static Batch building;

   /** Game thread: a new composite batch (FBORenderCell.pzoptCompositeMdi). */
   public static void begin() {
      synchronized (batchPool) {
         building = batchPool.isEmpty() ? new Batch() : batchPool.remove(batchPool.size() - 1);
      }
      building.n = 0;
   }

   /** Game thread: one chunk-level texture (the quad SpriteRenderer.render would have drawn). */
   public static void add(float x, float y, float w, float h, Texture tex, Texture depthTex, float chunkDepth, boolean mip, boolean magLinear) {
      building.add(x, y, x + w, y + h, tex, depthTex, chunkDepth, mip, magLinear, -1);
   }

   /** Game thread: as above, with the FBORenderChunk's pool index (devMdiMask reads pzopt.Cull's mask of that slot). */
   public static void add(float x, float y, float w, float h, Texture tex, Texture depthTex, float chunkDepth, boolean mip, boolean magLinear, int poolIndex) {
      building.add(x, y, x + w, y + h, tex, depthTex, chunkDepth, mip, magLinear, poolIndex);
   }

   /** Game thread: queue the batch (nothing when empty). */
   public static void end() {
      Batch b = building;
      building = null;
      if (b.n == 0) {
         synchronized (batchPool) {
            batchPool.add(b);
         }
         return;
      }
      b.variant = CYCLE_ON ? Math.max(0, cycleVariant()) : DEFAULT_VARIANT;
      b.fx = !stockComposite();
      KeepPicture.attach(b);
      SpriteRenderer.instance.drawGeneric(b);
      mdiFrames++;
      mdiRecs += b.n;
   }

   private static long mdiFrames, mdiRecs, mdiCalls, lastLogNs;

   // ---- compositeMdi: render thread ----
   private static IntBuffer directFirst, directCount;
   private static final boolean DIRECT = Config.DEV_MDI_DIRECT;
   private static final boolean NO_SAMPLER = Config.DEV_MDI_NO_SAMPLER;
   private static int paramLogs;
   private static int vao = -1, recBuf, cmdBuf, frameSlot;
   private static final int[] samplers = new int[4];
   private static FloatBuffer recMap;
   private static IntBuffer texIds, samplerIds;
   static final Matrix4f MVP = new Matrix4f();
   private static final Matrix4f MV = new Matrix4f();
   private static final FloatBuffer MAT = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
   private static boolean failed;
   private static volatile boolean broken; // render thread: no composite program works; mdiNow then stays stock

   // fragment programs of the variants
   private static final int FS_GRAD = 0; // switch on the slot, textureGrad with the derivatives taken once (the shipped form)
   private static final int FS_IMPL = 1; // switch on the slot, implicit-derivative texture() (K = 1: no switch, the stock fetches)
   private static final int FS_FLAT = 2; // no texture read (wrong picture)
   private static final int FS_COLOR = 3; // colour only, depth = chunkDepth (wrong depth)
   private static final int FS_NOFD = 4; // both reads, no gl_FragDepth (early depth; wrong depth)
   private static final int FS_BINDLESS = 6; // texture handles from a second record buffer (ARB_bindless_texture): one multi-draw for every texture
   private static final int FS_120 = 5; // the stock chunkShader.frag text itself (GLSL 1.20, uniform chunkDepth set per draw)

   private static final class Variant {
      final String name;
      int k; // textures a multi-draw call (initVariant lowers it to the fragment stage's texture units: Mesa radeonsi has 32, masked needs 2k + 1)
      final int fs;
      final boolean samplers; // the colour's filters from sampler objects (false: the textures' own state)
      final boolean direct; // glMultiDrawArrays instead of the indirect form
      final boolean mask; // devMdiMask (mc-integ): fragments of an empty pzopt.Cull mask cell discarded first (FS_GRAD only)
      Variant pre; // 2026-12-21: the opaque depth pre-pass drawn before this variant (zp)
      boolean opaquePass; // 2026-12-21: this program is a pre-pass: depth of the fragments whose sampled colour is opaque, the rest discarded
      boolean cz; // 2026-12-21: conservative depth: the quad rasterised at its record's chunkDepth (less 2^-16), gl_FragDepth declared
      // depth_greater (the written depth chunkDepth + texel >= it): the early depth test may reject what the late one would
      boolean fine; // 2026-12-21: fragments of a block whose pzopt.Cull fine-mask bit is 0 discarded first (8-texel blocks)
      int split; // 2026-12-21 dev cost split of the k16 form: 1 no depth read, 2 no colour read, 3 no gl_FragDepth (wrong pictures)
      int mesh; // 2026-12-21: 1 = each texture drawn as CompositeMesh's "rows" cover, 2 = its "greedy" cover (0 = the full quad)
      int program = -1, uMvp = -1, uRecBase = -1, uChunkDepth = -1;
      boolean failed;

      Variant(String name, int k, int fs, boolean samplers, boolean direct) {
         this(name, k, fs, samplers, direct, false);
      }

      Variant(String name, int k, int fs, boolean samplers, boolean direct, boolean mask) {
         this.name = name;
         this.k = k;
         this.fs = fs;
         this.samplers = samplers;
         this.direct = direct;
         this.mask = mask && fs == FS_GRAD && k > 1;
      }

      Variant meshSet(int set) {
         this.mesh = set;
         return this;
      }

      Variant split(int what) {
         this.split = what;
         return this;
      }

      Variant fine() {
         this.fine = true;
         return this;
      }

      Variant cz() {
         this.cz = true;
         return this;
      }

      /** An opaque depth pre-pass first (its own program, conservative depth, groups last to first). */
      Variant zp() {
         this.cz = true;
         this.pre = new Variant(this.name + "_pre", this.k, this.fs, this.samplers, false, this.mask).cz();
         this.pre.opaquePass = true;
         return this;
      }
   }

   private static final Variant[] VARIANTS = {
      new Variant("k16", 16, FS_GRAD, true, false),
      new Variant("k16i", 16, FS_IMPL, true, false),
      new Variant("k1", 1, FS_IMPL, true, false),
      new Variant("k1ns", 1, FS_IMPL, false, false),
      new Variant("fs120", 1, FS_120, true, false),
      new Variant("flat", 16, FS_FLAT, true, false),
      new Variant("color", 1, FS_COLOR, true, false),
      new Variant("nofd", 1, FS_NOFD, true, false),
      new Variant("k16d", 16, FS_GRAD, true, true),
      // 2026-12-05 (package draws): the draw-count slope (2, 4, 8 textures a multi-draw) and the whole composite as ONE
      // multi-draw through bindless texture handles (Sodium's region arena: no 16-texture limit, no binds)
      new Variant("k2", 2, FS_GRAD, true, false),
      new Variant("k4", 4, FS_GRAD, true, false),
      new Variant("k8", 8, FS_GRAD, true, false),
      new Variant("kall", MAX_RECS, FS_BINDLESS, true, false),
      // 2026-12-21 (the GPU composite pass): k16 + mdisc's discard by name, and the texel covers of pzopt.CompositeMesh
      new Variant("k16m", 16, FS_GRAD, true, false, true),
      new Variant("mesh", 16, FS_GRAD, true, false).meshSet(1),
      new Variant("meshg", 16, FS_GRAD, true, false).meshSet(2),
      new Variant("meshflat", 16, FS_FLAT, true, false).meshSet(1),
      new Variant("k16mnd", 16, FS_GRAD, true, false, true).split(1),
      new Variant("k16mnc", 16, FS_GRAD, true, false, true).split(2),
      new Variant("k16mnfd", 16, FS_GRAD, true, false, true).split(3),
      new Variant("bboxm", 16, FS_GRAD, true, false, true).meshSet(3),
      new Variant("k16f", 16, FS_GRAD, true, false).fine(),
      new Variant("k16fdq", 16, FS_GRAD, true, false).fine().split(4),
      new Variant("k16mdq", 16, FS_GRAD, true, false, true).split(4),
      new Variant("k16mcz", 16, FS_GRAD, true, false, true).cz(),
      new Variant("k16cz", 16, FS_GRAD, true, false).cz(),
      new Variant("k16mzp", 16, FS_GRAD, true, false, true).zp(),
      // DEFAULT_VARIANT: compositeMdi / devGlAlternate without a cycle, as the dev keys say
      new Variant(Config.COMPOSITE_MESH ? "mesh" : Config.COMPOSITE_MASKED ? "masked" : Config.DEV_MDI_MASK ? "mdimask" : "mdi", K, Config.DEV_MDI_FS_FLAT ? FS_FLAT : K == 1 ? FS_IMPL : FS_GRAD, !NO_SAMPLER, DIRECT,
         Config.DEV_MDI_MASK || Config.COMPOSITE_MASKED).meshSet(Config.COMPOSITE_MESH && K > 1 && !DIRECT ? 1 : 0)};
   private static final int DEFAULT_VARIANT = VARIANTS.length - 1;

   private static String vertexSource(boolean bindless) {
      return vertexSource(bindless, false);
   }

   private static String vertexSource(boolean bindless, boolean mask) {
      return vertexSource(bindless, mask, false);
   }

   private static String vertexSource(boolean bindless, boolean mask, boolean mesh) {
      if (mesh) { // CompositeMesh: instance gl_InstanceID of the draw is one rectangle of the record's texture cover
         return "#version 460\n"
            + (mask ? "flat out ivec2 maskOrg;\n" : "")
            + "flat out int fineIdx;\n"
            + "struct Rec { vec4 rect; vec4 uv; vec4 misc; };\n"
            + "layout(std430, binding = 7) readonly buffer PzoptChunkRecs { Rec recs[]; };\n"
            + CompositeMesh.VERT_FN
            + "uniform mat4 ModelViewProjection;\n"
            + "uniform int recBase;\n"
            + "out vec2 texCoord;\n"
            + "out vec4 col;\n"
            + "flat out int slot;\n"
            + "flat out float recDepth;\n"
            + "void main() {\n"
            + "   Rec r = recs[recBase + gl_DrawID];\n"
            + "   int c = gl_VertexID == 3 ? 0 : (gl_VertexID == 4 ? 2 : (gl_VertexID == 5 ? 3 : gl_VertexID));\n"
            + "   bool left = c == 0 || c == 3;\n"
            + "   bool top = c < 2;\n"
            + "   uint pr = meshRect(int(r.misc.w));\n"
            + "   uint x0 = pr & 255u, y0 = (pr >> 8) & 255u, w = (pr >> 16) & 255u, h = pr >> 24;\n"
            + "   float tcx = float(left ? x0 : x0 + w) / 32.0;\n"
            + "   float tcy = float(top ? y0 : y0 + h) / 32.0;\n"
            + "   vec2 tc;\n"
            + "   float px = meshAxis(tcx, r.uv.x, r.uv.z, r.rect.x, r.rect.z, tc.x);\n"
            + "   float py = meshAxis(tcy, r.uv.y, r.uv.w, r.rect.y, r.rect.w, tc.y);\n"
            + "   texCoord = tc;\n"
            + "   col = vec4(1.0);\n"
            + "   slot = gl_DrawID;\n"
            + "   recDepth = r.misc.x;\n"
            + (mask ? "   maskOrg = ivec2(r.misc.yz);\n" : "")
            + "   fineIdx = int(r.misc.w);\n"
            + "   gl_Position = ModelViewProjection * vec4(px, py, 0.0, 1.0);\n"
            + "}\n";
      }
      return "#version 460\n"
         + (mask ? "flat out ivec2 maskOrg;\n" : "") // devMdiMask: the record's mask origin in pzopt.Cull's atlas (misc.y, misc.z; x < 0: no mask)
         + "flat out int fineIdx;\n" // the fine mask / CompositeMesh: the record's pool slot (misc.w; < 0: none)
         + "struct Rec { vec4 rect; vec4 uv; vec4 misc; };\n"
         + "layout(std430, binding = 7) readonly buffer PzoptChunkRecs { Rec recs[]; };\n"
         + (bindless ? "layout(std430, binding = 6) readonly buffer PzoptChunkHandles { uvec4 handles[]; };\nflat out uvec4 hnd;\n" : "")
         + "uniform mat4 ModelViewProjection;\n"
         + "uniform int recBase;\n"
         + "out vec2 texCoord;\n"
         + "out vec4 col;\n" // the stock program's vertex colour (white), read by the fs120 variant only
         + "flat out int slot;\n"
         + "flat out float recDepth;\n"
         + "void main() {\n"
         + "   Rec r = recs[recBase + gl_DrawID];\n"
         + "   int c = gl_VertexID == 3 ? 0 : (gl_VertexID == 4 ? 2 : (gl_VertexID == 5 ? 3 : gl_VertexID));\n" // 0,1,2, 0,2,3: the ring buffer's two triangles
         + "   bool left = c == 0 || c == 3;\n"
         + "   bool top = c < 2;\n"
         + "   texCoord = vec2(left ? r.uv.x : r.uv.z, top ? r.uv.y : r.uv.w);\n"
         + "   col = vec4(1.0);\n"
         + "   slot = gl_DrawID;\n"
         + "   recDepth = r.misc.x;\n"
         + (mask ? "   maskOrg = ivec2(r.misc.yz);\n" : "")
         + "   fineIdx = int(r.misc.w);\n"
         + (bindless ? "   hnd = handles[recBase + gl_DrawID];\n" : "")
         + "   gl_Position = ModelViewProjection * vec4(left ? r.rect.x : r.rect.z, top ? r.rect.y : r.rect.w, 0.0, 1.0);\n"
         + "}\n";
   }

   /** The variant's vertex shader: vertexSource, plus the conservative-depth z of cz variants. */
   static String vertexFor(Variant v) {
      String vs = vertexSource(v.fs == FS_BINDLESS, v.mask, v.mesh != 0);
      if (v.cz) { // the window depth of the whole quad = chunkDepth - 2^-16 in [0, 1] (ortho: w = 1, depth range 0..1); never above what the fragment writes
         int end = vs.lastIndexOf('}');
         vs = vs.substring(0, end) + "   gl_Position.z = (2.0 * clamp(r.misc.x - 1.0 / 65536.0, 0.0, 1.0) - 1.0) * gl_Position.w;\n}\n";
      }
      return vs;
   }

   private static String fragmentSource(Variant v) {
      if (v.fs == FS_120) { // chunkShader.frag as the game ships it
         return "#version 120\n\nuniform sampler2D DIFFUSE;\nuniform sampler2D DEPTH;\n\nuniform int useTexture = 1;\nuniform float chunkDepth = 0.0;\nvarying vec4 col;\n\n"
            + "varying vec2 texCoord;\n\nvoid main()\n{\n    vec4 c = vec4(1,1,1,1);\n\n    if(useTexture==1)\n        c = texture2D(DIFFUSE, texCoord.st, 0.0);\n\n"
            + "    float depthTexel = texture2D(DEPTH, texCoord.st, 0.0).r;\n    gl_FragDepth = chunkDepth + depthTexel;\n    gl_FragColor = c * col;\n}\n";
      }
      if (v.fs == FS_BINDLESS) { // the stock composite's two fetches through per-record texture handles
         return "#version 460\n#extension GL_ARB_bindless_texture : require\nin vec2 texCoord;\nflat in int slot;\nflat in float recDepth;\nflat in uvec4 hnd;\n"
            + "layout(location = 0) out vec4 fragColor;\nvoid main() {\n   vec4 c = texture(sampler2D(hnd.xy), texCoord, 0.0);\n"
            + "   float d = texture(sampler2D(hnd.zw), texCoord, 0.0).r;\n   gl_FragDepth = recDepth + d;\n   fragColor = c;\n}\n";
      }
      int k = v.k;
      StringBuilder s = new StringBuilder("#version 460\n");
      if (v.cz) {
         s.append("layout(depth_greater) out float gl_FragDepth;\n");
      }
      s.append("uniform sampler2D DIFFUSE[").append(k).append("];\n");
      s.append("uniform sampler2D DEPTH[").append(k).append("];\n");
      s.append("in vec2 texCoord;\nflat in int slot;\nflat in float recDepth;\nlayout(location = 0) out vec4 fragColor;\n");
      if (v.fs == FS_FLAT) { // no texture reads (wrong picture; splits per-pixel from per-draw cost)
         s.append("void main() {\n   vec4 c = vec4(0.5, 0.5, 0.5, 1.0) * float(slot + 1) / 16.0;\n   float d = 0.001;\n   {\n");
      } else if (v.fs == FS_COLOR) {
         s.append("void main() {\n   vec4 c = texture(DIFFUSE[0], texCoord, 0.0);\n   float d = 0.0;\n   {\n");
      } else if (v.fs == FS_NOFD) {
         s.append("void main() {\n   vec4 c = texture(DIFFUSE[0], texCoord, 0.0);\n   float d = texture(DEPTH[0], texCoord, 0.0).r;\n   {\n");
      } else if (k == 1) { // the stock composite's fetches, no switch
         s.append("void main() {\n   vec4 c = texture(DIFFUSE[0], texCoord, 0.0);\n   float d = texture(DEPTH[0], texCoord, 0.0).r;\n   {\n");
      } else if (v.fs == FS_IMPL) {
         s.append("void main() {\n   vec4 c = vec4(0.0);\n   float d = 0.0;\n   switch (slot) {\n");
         for (int i = 0; i < k; i++) {
            s.append("   case ").append(i).append(": c = texture(DIFFUSE[").append(i).append("], texCoord, 0.0); d = texture(DEPTH[").append(i).append("], texCoord, 0.0).r; break;\n");
         }
      } else {
         // derivatives once, outside the switch (textureGrad inside): run glm-ab1 had implicit-derivative fetches inside it,
         // glm-ab2 this form, same GPU cost
         if (v.mask) { // devMdiMask (mc-integ): pzopt.Cull's mask atlas on unit 2k, its cells a side
            s.append("uniform sampler2D MASK;\nuniform int grid;\nflat in ivec2 maskOrg;\n");
         }
         if (v.fine) { // the fine mask atlas on unit 2k + 1, the record's pool slot from the vertex shader
            s.append("uniform usampler2D FINE;\nflat in int fineIdx;\n");
         }
         s.append("void main() {\n   vec4 c = vec4(0.0);\n   float d = 0.0;\n   vec2 gx = dFdx(texCoord);\n   vec2 gy = dFdy(texCoord);\n");
         if (v.mask) { // the derivatives first (a discarded neighbour leaves them undefined), then compositeCull=mdisc's test
            s.append("   if (maskOrg.x >= 0) {\n      ivec2 cell = clamp(ivec2(floor(texCoord * float(grid))), ivec2(0), ivec2(grid - 1));\n")
               .append("      if (texelFetch(MASK, maskOrg + cell, 0).r == 0.0) {\n         discard;\n      }\n")
               .append(v.opaquePass ? "      if (texelFetch(MASK, maskOrg + cell, 0).b == 0.0) {\n         discard;\n      }\n" : "") // pre-pass: opaque cells only (a filter: the sampled alpha decides)
               .append("   }\n");
         }
         if (v.fine) {
            s.append("   if (fineIdx >= 0) {\n      ivec2 blk = clamp(ivec2(floor(texCoord * 128.0)), ivec2(0), ivec2(127));\n")
               .append("      uint fw = texelFetch(FINE, ivec2((fineIdx % 64) * 4 + (blk.x >> 5), (fineIdx / 64) * 128 + blk.y), 0).r;\n")
               .append("      if (((fw >> uint(blk.x & 31)) & 1u) == 0u) {\n         discard;\n      }\n   }\n");
         }
         // a constant index per case: correct whatever invocations of different draws share a wave
         s.append("   switch (slot) {\n");
         for (int i = 0; i < k; i++) {
            s.append("   case ").append(i).append(": ")
               .append(v.split == 2 ? "c = vec4(0.25, 0.25, 0.25, 0.5);" : "c = textureGrad(DIFFUSE[" + i + "], texCoord, gx, gy);") // split 2: no colour read
               .append(v.split == 1 ? " d = 0.0;" : v.split == 4 ? " d = texelFetch(DEPTH[" + i + "], ivec2(texCoord * vec2(textureSize(DEPTH[" + i + "], 0))) & ivec2(~7), 0).r;"
                  : " d = textureGrad(DEPTH[" + i + "], texCoord, gx, gy).r;") // split 1: no depth read; 4: dev proxy of a 4x smaller depth (one 8 x 8 block's texel, wrong depth)
               .append(" break;\n");
         }
      }
      if (v.opaquePass) { // the pre-pass: only a sampled colour of alpha exactly 1 (its blend replaces whatever is under it) writes its depth
         s.append("   }\n   if (c.a < 1.0) {\n      discard;\n   }\n   gl_FragDepth = recDepth + d;\n   fragColor = c;\n}\n");
      } else if (v.fs == FS_NOFD || v.split == 3) { // split 3: both reads, no gl_FragDepth (early depth; wrong depth) // keep the depth fetch alive without writing the fragment depth
         s.append("   }\n   fragColor = d < -1.0 ? vec4(0.0) : c;\n}\n");
      } else {
         s.append("   }\n   gl_FragDepth = recDepth + d;\n   fragColor = c;\n}\n");
      }
      return s.toString();
   }

   /** The shared buffers and samplers (once). */
   private static boolean initShared(Texture firstColor) {
      if (failed) {
         return false;
      }
      if (vao >= 0) {
         return true;
      }
      try {
         IntBuffer fb = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         IntBuffer c6 = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         for (int i = 0; i < 16; i++) {
            fb.put(0);
            c6.put(6);
         }
         directFirst = fb.flip();
         directCount = c6.flip();
         vao = GL45.glCreateVertexArrays();
         recBuf = GL45.glCreateBuffers();
         long recSize = (long)SLOTS * MAX_RECS * REC_FLOATS * 4L;
         int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL45.glNamedBufferStorage(recBuf, recSize, flags);
         ByteBuffer mapped = GL45.glMapNamedBufferRange(recBuf, 0L, recSize, flags);
         if (mapped == null) {
            throw new IllegalStateException("record buffer not mapped");
         }
         recMap = mapped.order(ByteOrder.nativeOrder()).asFloatBuffer();
         cmdBuf = GL45.glCreateBuffers();
         IntBuffer cmds = ByteBuffer.allocateDirect(MAX_RECS * 16).order(ByteOrder.nativeOrder()).asIntBuffer();
         for (int i = 0; i < MAX_RECS; i++) {
            cmds.put(6).put(1).put(0).put(0); // count, instanceCount, first, baseInstance (the record is recBase + gl_DrawID)
         }
         cmds.flip();
         GL45.glNamedBufferStorage(cmdBuf, cmds, 0);
         texIds = ByteBuffer.allocateDirect(2 * 16 * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         samplerIds = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         // the colour's wrap / anisotropy as the chunk textures have them (asked once; all are made alike)
         int id = firstColor.getID();
         int wrapS = GL45.glGetTextureParameteri(id, GL11.GL_TEXTURE_WRAP_S);
         int wrapT = GL45.glGetTextureParameteri(id, GL11.GL_TEXTURE_WRAP_T);
         float aniso = GL.getCapabilities().GL_ARB_texture_filter_anisotropic ? GL45.glGetTextureParameterf(id, 0x84FE) : 1.0F;
         for (int f = 0; f < 4; f++) {
            int s = GL45.glCreateSamplers();
            GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MIN_FILTER, (f & 1) != 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST);
            GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MAG_FILTER, (f & 2) != 0 ? GL11.GL_LINEAR : GL11.GL_NEAREST);
            GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_S, wrapS);
            GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_T, wrapT);
            if (aniso > 1.0F) {
               GL33.glSamplerParameterf(s, 0x84FE, aniso);
            }
            samplers[f] = s;
         }
         Log.info("gl modern: compositeMdi buffers, colour wrap 0x" + Integer.toHexString(wrapS) + "/0x" + Integer.toHexString(wrapT) + " anisotropy " + aniso
            + (CYCLE_ON ? "; cycling " + Config.DEV_MDI_CYCLE + " every " + Config.DEV_GL_ALTERNATE + " ms" : ""));
         return true;
      } catch (Throwable t) {
         failed = true;
         Log.warn("gl modern: compositeMdi off for the session: " + t);
         return false;
      }
   }

   private static boolean initVariant(Variant v) {
      if (v.failed) {
         return false;
      }
      if (v.program > 0) {
         return true;
      }
      try {
         if (v.fs == FS_BINDLESS && !GL.getCapabilities().GL_ARB_bindless_texture) {
            throw new IllegalStateException("no ARB_bindless_texture");
         }
         v.program = Shaders.program("pzopt_chunkMdi_" + v.name, vertexFor(v), fragmentSource(v));
         if (v.program <= 0 && v.fs != FS_BINDLESS && v.k > 1) {
            // 2026-12-21: 16 colour + 16 depth + the mask = 33 samplers; Mesa radeonsi links 32 at most (the flip: link failed, and
            // the composite drew nothing: a black world). NVIDIA links 33 although it reports 32, so k is lowered only after a failed link.
            int units = GL11.glGetInteger(GL20.GL_MAX_TEXTURE_IMAGE_UNITS);
            int extra = (v.mask ? 1 : 0) + (v.fine ? 1 : 0);
            if (units > 0 && 2 * v.k + extra > units) {
               int was = v.k;
               v.k = Math.max(1, (units - extra) / 2);
               Log.info("gl modern: compositeMdi variant " + v.name + ": " + units + " fragment texture units, " + v.k + " textures a multi-draw instead of " + was);
               v.program = Shaders.program("pzopt_chunkMdi_" + v.name, vertexFor(v), fragmentSource(v));
            }
         }
         if (v.program <= 0) {
            throw new IllegalStateException("program did not link");
         }
         v.uMvp = GL20.glGetUniformLocation(v.program, "ModelViewProjection");
         v.uRecBase = GL20.glGetUniformLocation(v.program, "recBase");
         v.uChunkDepth = GL20.glGetUniformLocation(v.program, "chunkDepth");
         for (int i = 0; i < v.k && v.fs != FS_BINDLESS; i++) {
            int lc = GL20.glGetUniformLocation(v.program, "DIFFUSE[" + i + "]");
            int ld = GL20.glGetUniformLocation(v.program, "DEPTH[" + i + "]");
            if (i == 0 && lc < 0) {
               lc = GL20.glGetUniformLocation(v.program, "DIFFUSE");
            }
            if (i == 0 && ld < 0) {
               ld = GL20.glGetUniformLocation(v.program, "DEPTH");
            }
            GL41Compat.programUniform1i(v.program, lc, i);
            GL41Compat.programUniform1i(v.program, ld, v.k + i);
         }
         if (v.mask) { // devMdiMask: the mask atlas on unit 2k
            GL41Compat.programUniform1i(v.program, GL20.glGetUniformLocation(v.program, "MASK"), 2 * v.k);
            GL41Compat.programUniform1i(v.program, GL20.glGetUniformLocation(v.program, "grid"), Cull.MDI_GRID);
         }
         if (v.fine) { // the fine mask atlas on unit 2k + 1
            GL41Compat.programUniform1i(v.program, GL20.glGetUniformLocation(v.program, "FINE"), 2 * v.k + 1);
         }
         if (v.mesh != 0) { // CompositeMesh: which cover set
            GL41Compat.programUniform1i(v.program, GL20.glGetUniformLocation(v.program, "meshSet"), v.mesh - 1);
         }
         Log.info("gl modern: compositeMdi variant " + v.name + " program " + v.program + ", " + v.k + " textures a multi-draw");
         return true;
      } catch (Throwable t) {
         v.failed = true;
         Log.warn("gl modern: compositeMdi variant " + v.name + " off for the session: " + t);
         return false;
      }
   }

   /** glProgramUniform1i (GL 4.1 DSA for uniforms) kept apart so the class verifies on a 2.1 context. */
   private static final class GL41Compat {
      static void programUniform1i(int prog, int loc, int v) {
         if (loc >= 0) {
            org.lwjgl.opengl.GL41.glProgramUniform1i(prog, loc, v);
         }
      }
   }

   /** Render thread: textures not created yet (deferred creation) are made by a bind, as the stock draw would. */
   static void create(Batch b, int n) {
      for (int i = 0; i < n; i++) {
         if (b.color[i].getID() <= 0) {
            b.color[i].bind();
         }
         if (b.depth[i] != null && b.depth[i].getID() <= 0) {
            b.depth[i].bind();
         }
      }
   }

   /** keepEffects, render thread: the batch's textures and the samplers exist. */
   static boolean prepare(Batch b) {
      create(b, b.n);
      return initShared(b.color[0]);
   }

   static int sampler(int filter) {
      return samplers[filter];
   }

   /**
    * Render thread: the recorded GL state again, and the alpha test as it really was: the frame's start sets GREATER 0 behind the recorder's back
    * (Core.DoStartFrameStuff), which may still hold the ALWAYS a UI or cell drawing asked for; with that, invisible sprite pixels write depth.
    */
   static void restoreState() {
      GLStateRenderThread.restore();
      GL11.glAlphaFunc(GL11.GL_GREATER, 0F);
   }

   /** Render thread: MVP = the stock draw's ModelViewProjection (VertexBufferObject.setModelViewProjection). */
   static void matrix() {
      Core core = Core.getInstance();
      if (core.modelViewMatrixStack.isEmpty()) {
         MVP.identity();
      } else {
         MV.set(core.modelViewMatrixStack.peek());
         MVP.set(core.projectionMatrixStack.peek()).mul(MV);
      }
   }

   static void drawBatch(Batch b) {
      int n = Math.min(b.n, MAX_RECS);
      create(b, n);
      Variant v = VARIANTS[b.variant];
      if (v.mesh != 0 && !CompositeMesh.ready()) { // no covers yet (or they failed): the full quads
         v = VARIANTS[0];
      }
      if (!initShared(b.color[0])) {
         broken = true; // the game thread's mdiNow goes stock from the next frame (this frame's chunk textures are lost)
         return;
      }
      if (!initVariant(v)) { // 2026-12-21: a variant that does not link falls back to the plain k16 form (before: nothing drawn, a black world)
         v = VARIANTS[0];
         if (!initVariant(v)) {
            broken = true;
            return;
         }
      }
      int k = v.k;
      if (Config.INSTRUMENT && paramLogs < 3) { // what the textures carry (the stock draw samples them with it)
         paramLogs++;
         int c = b.color[0].getID(), d = b.depth[0] == null ? 0 : b.depth[0].getID();
         Log.info("gl modern: texture state colour min 0x" + Integer.toHexString(GL45.glGetTextureParameteri(c, GL11.GL_TEXTURE_MIN_FILTER)) + " mag 0x"
            + Integer.toHexString(GL45.glGetTextureParameteri(c, GL11.GL_TEXTURE_MAG_FILTER)) + " base " + GL45.glGetTextureParameteri(c, GL12.GL_TEXTURE_BASE_LEVEL)
            + " max level " + GL45.glGetTextureParameteri(c, GL12.GL_TEXTURE_MAX_LEVEL) + " max lod " + GL45.glGetTextureParameterf(c, GL12.GL_TEXTURE_MAX_LOD)
            + " size " + GL45.glGetTextureLevelParameteri(c, 0, GL11.GL_TEXTURE_WIDTH) + "x" + GL45.glGetTextureLevelParameteri(c, 0, GL11.GL_TEXTURE_HEIGHT)
            + " format 0x" + Integer.toHexString(GL45.glGetTextureLevelParameteri(c, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT))
            + "; record filter bits " + b.filter[0] + "; depth min 0x" + (d == 0 ? "-" : Integer.toHexString(GL45.glGetTextureParameteri(d, GL11.GL_TEXTURE_MIN_FILTER)))
            + " mag 0x" + (d == 0 ? "-" : Integer.toHexString(GL45.glGetTextureParameteri(d, GL11.GL_TEXTURE_MAG_FILTER)))
            + " max level " + (d == 0 ? "-" : GL45.glGetTextureParameteri(d, GL12.GL_TEXTURE_MAX_LEVEL))
            + " compare 0x" + (d == 0 ? "-" : Integer.toHexString(GL45.glGetTextureParameteri(d, 0x884C)))
            + " format 0x" + (d == 0 ? "-" : Integer.toHexString(GL45.glGetTextureLevelParameteri(d, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)))
            + " size " + (d == 0 ? "-" : GL45.glGetTextureLevelParameteri(d, 0, GL11.GL_TEXTURE_WIDTH) + "x" + GL45.glGetTextureLevelParameteri(d, 0, GL11.GL_TEXTURE_HEIGHT))
            + "; records " + n);
      }
      long t = System.nanoTime();
      matrix();
      MVP.get(MAT);
      int maskAtlas = v.mask ? Cull.mdiMaskAtlas() : 0;
      if (v.mask) { // devMdiMask: this frame's mask origins (read here: pzopt.Cull marks a texture's mask on the render thread)
         for (int i = 0; i < n; i++) {
            int mx = maskAtlas > 0 ? Cull.mdiMaskX(b.index[i]) : -1;
            b.recs[i * REC_FLOATS + 9] = mx;
            b.recs[i * REC_FLOATS + 10] = mx >= 0 ? Cull.mdiMaskY(b.index[i]) : -1;
         }
      }
      if (v.mesh != 0 || v.fine) { // CompositeMesh / fine mask: the record's pool slot when its mask (and so its cover) is current, else -1 (full quad, no discard)
         for (int i = 0; i < n; i++) {
            b.recs[i * REC_FLOATS + 11] = Cull.mdiMaskX(b.index[i]) >= 0 && (!v.fine || Cull.fineAtlas() > 0) ? b.index[i] : -1;
         }
      }
      // records into this frame's slot
      long slotOff = (long)frameSlot * MAX_RECS * REC_FLOATS * 4L;
      recMap.clear().position(frameSlot * MAX_RECS * REC_FLOATS);
      recMap.put(b.recs, 0, n * REC_FLOATS);
      frameSlot = (frameSlot + 1) % SLOTS;
      GL20.glUseProgram(v.program);
      GL20.glUniformMatrix4fv(v.uMvp, false, MAT);
      GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 7, recBuf, slotOff, (long)n * REC_FLOATS * 4L);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBuf);
      long cmdBase = 0L;
      if (v.mesh != 0) { // CompositeMesh: per-record commands written on the GPU (instances = rectangles)
         cmdBase = CompositeMesh.commands(n, v.mesh - 1);
         GL20.glUseProgram(v.program);
      }
      GL30.glBindVertexArray(vao);
      if (v.fs == FS_BINDLESS) {
         drawBindless(b, n, v);
         k = 0;
      }
      if (v.mask) { // devMdiMask: the atlas on unit 2k for the whole batch (no sampler there: texelFetch only)
         GL33.glBindSampler(2 * k, 0);
         GL45.glBindTextureUnit(2 * k, maskAtlas);
      }
      if (v.fine) { // the fine mask atlas on unit 2k + 1
         GL33.glBindSampler(2 * k + 1, 0);
         GL45.glBindTextureUnit(2 * k + 1, Cull.fineAtlas());
      }
      if (v.pre != null && k > 0 && initVariant(v.pre)) { // zp: the opaque fragments' depth first, colour writes off, nearest groups first (the stock order is far to near)
         GL20.glUseProgram(v.pre.program);
         GL20.glUniformMatrix4fv(v.pre.uMvp, false, MAT);
         GL11.glColorMask(false, false, false, false);
         drawGroups(b, n, v.pre, k, cmdBase, true);
         GL11.glColorMask(true, true, true, true);
         GL20.glUseProgram(v.program);
      }
      drawGroups(b, n, v, k, cmdBase, false);
      if (v.mesh != 0) {
         CompositeMesh.afterDraws();
      }
      // leave the state the sprite ring buffer and VBORenderer expect (as FogPass does)
      GL30.glBindVertexArray(0);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
      // the textures stay bound (the next draws bind what they read; a deleted texture unbinds itself); the samplers go,
      // they would override the textures' own filters for every later draw on units 0..k-1
      if (v.samplers && k > 0) {
         GL44.nglBindSamplers(0, k, 0L);
      }
      if (v.fs == FS_BINDLESS) {
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 6, 0);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      ShaderHelper.forgetCurrentlyBound();
      ShaderHelper.glUseProgramObjectARB(0);
      restoreState();
      Texture.lastTextureID = 0;
      SpriteRenderer.ringBuffer.restoreVbos = true;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      SpriteRenderer.ringBuffer.shaderChangedTexture1();
      rtNs += System.nanoTime() - t;
      long now = System.nanoTime();
      if (Config.INSTRUMENT && now - lastLogNs > 10_000_000_000L) {
         if (lastLogNs != 0L) {
            Log.info("gl modern: compositeMdi frames=" + mdiFrames + " textures=" + mdiRecs + " multi-draws=" + mdiCalls + " render-thread us/frame="
               + (mdiFrames == 0 ? 0 : rtNs / 1000L / mdiFrames) + "; glDsa vision-cone draws=" + visDraws);
         }
         lastLogNs = now;
         mdiFrames = mdiRecs = mdiCalls = rtNs = visDraws = 0L;
      }
   }

   private static long rtNs;

   /** The batch's multi-draws, k textures each (render thread; program, records and units set). */
   private static void drawGroups(Batch b, int n, Variant v, int k, long cmdBase, boolean reverse) {
      int groups = k > 0 ? (n + k - 1) / k : 0;
      for (int gi = 0; gi < groups; gi++) {
         int g = (reverse ? groups - 1 - gi : gi) * k;
         int m = Math.min(k, n - g);
         texIds.clear();
         samplerIds.clear();
         for (int i = 0; i < k; i++) { // units of a short last group: 0 (unused by its draws)
            texIds.put(i < m ? b.color[g + i].getID() : 0);
            samplerIds.put(i < m ? samplers[b.filter[g + i]] : 0);
         }
         for (int i = 0; i < k; i++) {
            texIds.put(i < m && b.depth[g + i] != null ? b.depth[g + i].getID() : 0);
         }
         texIds.flip();
         samplerIds.flip();
         GL44.glBindTextures(0, texIds); // colour 0..k-1, depth k..2k-1: one call
         if (v.samplers) {
            GL44.glBindSamplers(0, samplerIds);
         }
         GL20.glUniform1i(v.uRecBase, g);
         if (v.uChunkDepth >= 0) { // fs120: the stock program's chunkDepth uniform (k = 1)
            GL20.glUniform1f(v.uChunkDepth, b.recs[g * REC_FLOATS + 8]);
         }
         if (v.direct) { // the same batch as a direct multi-draw (no indirect argument fetch)
            directFirst.limit(m);
            directCount.limit(m);
            GL14.glMultiDrawArrays(GL11.GL_TRIANGLES, directFirst, directCount);
         } else {
            GL43.glMultiDrawArraysIndirect(GL11.GL_TRIANGLES, v.mesh != 0 ? cmdBase + g * 16L : 0L, m, 16);
         }
         mdiCalls++;
      }
   }


   // ---- kall: texture handles (ARB_bindless_texture), render thread ----
   // A handle makes its texture's parameters immutable (the stock composite's glTexParameteri on it then fails with
   // GL_INVALID_OPERATION and changes nothing), so this is a measuring variant: at a fixed zoom the filters never change.
   private static final java.util.HashMap<Integer, long[]> handles = new java.util.HashMap<>(); // texture id -> {plain, sampler 0..3}
   private static int hndBuf;
   private static IntBuffer hndMap;
   private static long handlesMade;

   private static long handle(int tex, int filter) {
      long[] h = handles.get(tex);
      if (h == null) {
         handles.put(tex, h = new long[5]);
      }
      int slot = filter < 0 ? 0 : 1 + filter;
      if (h[slot] == 0L) {
         long v = filter < 0 ? org.lwjgl.opengl.ARBBindlessTexture.glGetTextureHandleARB(tex)
            : org.lwjgl.opengl.ARBBindlessTexture.glGetTextureSamplerHandleARB(tex, samplers[filter]);
         org.lwjgl.opengl.ARBBindlessTexture.glMakeTextureHandleResidentARB(v);
         h[slot] = v;
         handlesMade++;
      }
      return h[slot];
   }

   /** Render thread (TextureID.destroy): this texture's handles die with it. */
   public static void textureDestroyed(int id) {
      if (!handles.isEmpty()) {
         handles.remove(id);
      }
   }

   private static void drawBindless(Batch b, int n, Variant v) {
      if (hndBuf == 0) {
         hndBuf = GL45.glCreateBuffers();
         long size = (long)SLOTS * MAX_RECS * 16L;
         int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL45.glNamedBufferStorage(hndBuf, size, flags);
         hndMap = GL45.glMapNamedBufferRange(hndBuf, 0L, size, flags).order(ByteOrder.nativeOrder()).asIntBuffer();
         Log.info("gl modern: compositeMdi kall, texture handles on");
      }
      int slot = (frameSlot + SLOTS - 1) % SLOTS; // the slot drawBatch just filled
      int o = slot * MAX_RECS * 4;
      for (int i = 0; i < n; i++) {
         long c = handle(b.color[i].getID(), b.filter[i]);
         long d = b.depth[i] == null ? c : handle(b.depth[i].getID(), -1);
         hndMap.put(o++, (int)c);
         hndMap.put(o++, (int)(c >>> 32));
         hndMap.put(o++, (int)d);
         hndMap.put(o++, (int)(d >>> 32));
      }
      GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 6, hndBuf, (long)slot * MAX_RECS * 16L, (long)n * 16L);
      GL20.glUniform1i(v.uRecBase, 0);
      GL43.glMultiDrawArraysIndirect(GL11.GL_TRIANGLES, 0L, n, 16);
      mdiCalls++;
   }
}
