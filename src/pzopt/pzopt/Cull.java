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
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL42;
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
import zombie.core.textures.TextureFBO;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * Hidden-surface culling in the chunk-level composite (2026-12-05, the Minecraft-mod techniques pass, package cull;
 * {@code docs/findings-mc-cull-2026-12-05.md}). Stock draws one quad per chunk-level texture (1024 x 1024 for a chunk whose
 * ground diamond covers a quarter of it), each fragment reads the colour and the depth texture and writes gl_FragDepth, so
 * the GPU can reject nothing early and shades every empty texel of every overlapping quad.
 *
 * <p>{@code compositeCull=<tokens joined by +>} (default empty: the stock path) draws the composite through this class:
 * {@code plain} full quads with the stock arithmetic; {@code cells} one instanced quad per cell of the texture's mask, empty
 * cells collapsed in the vertex shader (MoreCulling's cached transparency data applied to our "models", the baked textures);
 * {@code rows} one span per mask row; {@code rev} front to back; {@code consz} conservative depth
 * ({@code layout(depth_greater)} with the vertex at chunkDepth + the cell's nearest depth texel, so early Z survives
 * gl_FragDepth); {@code pre} an opaque depth pre-pass, then the colour pass with consz; {@code disc} discards alpha 0 before
 * the depth read; {@code flat} (dev bound, wrong depth inside a cell) reads no depth texture at all; {@code mdisc} the stock
 * full quad (so the stock interpolation: the only exact geometry, the cells' small quads move texel picks by a rounding
 * step) with every fragment of an empty mask cell discarded before the colour and depth fetches; {@code edisc} discards a
 * fragment whose filtered colour is 0 and whose depth texel is the cleared 1.0 (it would change nothing); {@code blk}
 * (with cells or mdisc) writes black without the colour fetch where every texel the filter can reach is opaque black.
 * Measured (findings): {@code mdisc} is exact and the cheapest; {@code rev}, {@code pre}, {@code disc} change the picture.
 *
 * <p>The mask: 32 x 32 cells per texture in a 2048 x 2048 RGBA16 atlas, slot = {@code FBORenderChunk.index}. R = a texel
 * with any colour channel above 0 (a premultiplied texel with alpha 0 still adds) or a depth below the cleared 1.0 lies in
 * the cell or within one 8-texel step of it (the reach of the composite's filtering), G = the smallest depth texel of the cell, B = every texel opaque, A = every texel opaque black within the same reach as R. Two
 * passes on the render thread for each texture a bake or an append finished (TextureDraw FBORenderChunkEnd), run right
 * before the composite, in stream order: no read-back, nothing for the game thread to wait on.
 *
 * <p>Dev rigs: {@code devCullAlternate=<frames>} + {@code devCullCycle=<entries>} rotate the entries inside one run (GPU
 * section {@code composite.<entry>}, {@code stock} = the game's path); the entry {@code census} counts, at most once a
 * second and with synchronous reads, the fragments of every texture (all, non-empty, lit, visible against the final
 * depth), the layers per pixel, and for the bakes of that frame the fragments written against the texels that are left;
 * {@code devCullDiff=x:y:w:h} compares the presented crop of every entry with the last frame of the cycle's first entry.
 */
public final class Cull {
   private Cull() {
   }

   // ---- entries ----
   static final int F_CELLS = 1, F_ROWS = 2, F_REV = 4, F_CONSZ = 8, F_DISC = 16, F_PRE = 32, F_FLAT = 64, F_CENSUS = 128, F_STOCK = 256, F_AA = 512,
      F_PREPASS = 1024, // F_PREPASS: the program variant of the depth pre-pass (never parsed)
      F_BLACK = 2048, // blk: mask cells whose filter reach is all opaque black write black without the colour fetch (darkness occlusion)
      F_MDISC = 4096, // mdisc: the full quad (the stock geometry, so the stock interpolation), fragments of empty mask cells discarded first
      F_NONE = 16384, // none (dev census): no composite at all; with devCullDiff, the pixels that stay the same are those the fog (or anything drawn later) hides completely
      F_EDISC = 8192; // edisc: a fragment whose filtered colour is alpha 0 and whose depth texel is the cleared 1.0 is discarded (it changes nothing)
   private static final int PROGRAM_MASK = F_CELLS | F_ROWS | F_CONSZ | F_DISC | F_FLAT | F_PREPASS | F_BLACK | F_MDISC | F_EDISC;
   private static final int MASKED = F_CELLS | F_ROWS | F_MDISC; // entries that need the texture's mask

   static final class Entry {
      final String name;
      final int flags;
      int slot;

      Entry(String name, int flags) {
         this.name = name;
         this.flags = flags;
      }
   }

   /** One entry: tokens joined by + (stock, plain, aa, cells, rows, rev, consz, disc, pre, flat, census). */
   static Entry parse(String s) {
      String name = s.trim();
      int f = 0;
      for (String t : name.split("\\+")) {
         switch (t.trim()) {
            case "stock": f |= F_STOCK; break;
            case "plain": case "": break;
            case "aa": f |= F_AA; break;
            case "cells": f |= F_CELLS; break;
            case "rows": f |= F_ROWS; break;
            case "rev": f |= F_REV; break;
            case "consz": f |= F_CONSZ; break;
            case "disc": f |= F_DISC; break;
            case "pre": f |= F_PRE; break;
            case "flat": f |= F_FLAT; break;
            case "census": f |= F_CENSUS; break;
            case "blk": f |= F_BLACK; break;
            case "mdisc": f |= F_MDISC; break;
            case "edisc": f |= F_EDISC; break;
            case "none": f |= F_NONE; break;
            default: return null;
         }
      }
      if (Integer.bitCount(f & MASKED) > 1) {
         return null; // one geometry
      }
      if ((f & F_BLACK) != 0 && (f & (F_CELLS | F_MDISC)) == 0) {
         return null; // the black flag is per mask cell
      }
      if ((f & F_STOCK) != 0 && f != F_STOCK) {
         return null;
      }
      return new Entry(name, f);
   }

   static Entry[] parseList(String s) {
      ArrayList<Entry> l = new ArrayList<>();
      for (String e : s.split(",")) {
         if (e.trim().isEmpty()) {
            continue;
         }
         Entry x = parse(e);
         if (x == null) {
            return null;
         }
         x.slot = l.size();
         l.add(x);
      }
      return l.isEmpty() ? null : l.toArray(new Entry[0]);
   }

   /** The cycle entry of the n-th frame. */
   static int entryIndex(long frame, int period, int entries) {
      return (int)((frame / Math.max(1, period)) % entries);
   }

   static final int GRID = 32; // mask cells a side
   static final int ATLAS_SIDE = 64; // masks a side of the atlas
   static final int MAX_IDX = ATLAS_SIDE * ATLAS_SIDE;

   static int atlasX(int idx) {
      return (idx % ATLAS_SIDE) * GRID;
   }

   static int atlasY(int idx) {
      return (idx / ATLAS_SIDE) * GRID;
   }

   /** devMdiMask (mc-integ): mask cells a side, for compositeMdi's discard. */
   public static final int MDI_GRID = GRID;

   /** devMdiMask (mc-integ), render thread: the atlas x of pool texture idx's mask, or -1 when it has none this frame. */
   public static int mdiMaskX(int idx) {
      return idx >= 0 && idx < MAX_IDX && maskOk[idx] && atlasTex > 0 ? atlasX(idx) : -1;
   }

   /** devMdiMask (mc-integ): the atlas y of pool texture idx's mask. */
   public static int mdiMaskY(int idx) {
      return idx >= 0 && idx < MAX_IDX ? atlasY(idx) : -1;
   }

   /** devMdiMask (mc-integ), render thread: the mask atlas texture (0 before the masks' first pass). */
   public static int mdiMaskAtlas() {
      return atlasTex;
   }

   private static final Entry STOCK = new Entry("stock", F_STOCK);
   private static final Entry FIXED;
   private static final Entry[] CYCLE;
   private static final int PERIOD = Math.max(1, Config.DEV_CULL_ALTERNATE);
   static {
      Entry fixed = null;
      Entry[] cycle = null;
      if (!Config.COMPOSITE_CULL.isEmpty()) {
         fixed = parse(Config.COMPOSITE_CULL);
         if (fixed == null) {
            Log.warn("cull: compositeCull=" + Config.COMPOSITE_CULL + " not understood, off");
         }
      }
      if (Config.DEV_CULL_ALTERNATE > 0 && !Config.DEV_CULL_CYCLE.isEmpty()) {
         cycle = parseList(Config.DEV_CULL_CYCLE);
         if (cycle == null) {
            Log.warn("cull: devCullCycle=" + Config.DEV_CULL_CYCLE + " not understood, off");
         }
      }
      FIXED = fixed;
      CYCLE = cycle;
   }
   /** The class does anything at all (masks, hooks). */
   public static final boolean ON = (FIXED != null || CYCLE != null || Config.COMPOSITE_MESH || Config.COMPOSITE_MASKED || CompositeMesh.wanted()) && Overrides.enabled(); // compositeMesh / compositeMasked need the masks too

   // ---- availability (render thread decides) ----
   private static volatile Boolean avail;

   private static boolean stockComposite() {
      return !Config.PIXEL_LIGHT && !Config.RELIEF && !Config.SSR && !Config.SUN_SHADOWS && !Config.FOLIAGE_SWAY && !Config.GOD_RAYS
         && "stock".equals(Config.SPRITE_FILTER) && !Config.AO;
   }

   // ---- game thread: the frame's entry ----
   private static int curFrame = Integer.MIN_VALUE;
   private static Entry cur;
   private static boolean curCensus;
   private static long frames;
   private static long lastCensusMs;
   private static final ArrayList<Flag> flagPool = new ArrayList<>();

   private static final class Flag extends TextureDraw.GenericDrawer {
      Entry entry;
      boolean census;

      @Override
      public void render() {
         if (avail == null) {
            probe();
         }
         rtEntry = this.entry;
         rtCensus = this.census;
         bakeCensusLeft = this.census ? 6 : 0;
      }

      @Override
      public void postRender() {
         synchronized (flagPool) {
            flagPool.add(this);
         }
      }
   }

   /** Game thread, top of the world's tile pass (before any bake of the frame is queued): this frame's entry. */
   public static void frameStart(int frameNo) {
      if (!ON || frameNo == curFrame) {
         return;
      }
      curFrame = frameNo;
      Entry e = CYCLE != null ? CYCLE[entryIndex(frames, PERIOD, CYCLE.length)] : FIXED != null ? FIXED : STOCK; // compositeMesh alone: masks only
      frames++;
      Boolean a = avail;
      if (a == null || !a || !stockComposite()) {
         e = STOCK;
      }
      boolean census = false;
      if ((e.flags & F_CENSUS) != 0) {
         long now = System.currentTimeMillis();
         if (now - lastCensusMs >= 1000L) {
            lastCensusMs = now;
            census = true;
         }
      }
      cur = e;
      curCensus = census;
      Flag f;
      synchronized (flagPool) {
         f = flagPool.isEmpty() ? new Flag() : flagPool.remove(flagPool.size() - 1);
      }
      f.entry = e;
      f.census = census;
      SpriteRenderer.instance.drawGeneric(f);
   }

   /** Game thread: the composite of this frame goes through this class. */
   public static boolean now() {
      return ON && cur != null && (cur.flags & F_STOCK) == 0;
   }

   /** A GPU section's name with this frame's cycle entry (unchanged without a cycle). */
   public static String section(String base) {
      if (!ON || CYCLE == null || cur == null) {
         return base;
      }
      return base + "." + cur.name;
   }

   private static final long[] gtNs = new long[64];
   private static final long[] gtFrames = new long[64];

   public static long gtBegin() {
      return ON ? System.nanoTime() : 0L;
   }

   /** Game thread: the composite's submission time of this frame, booked to its entry. */
   public static void gtEnd(long t0) {
      if (!ON || cur == null) {
         return;
      }
      int s = cur.slot & 63;
      gtNs[s] += System.nanoTime() - t0;
      gtFrames[s]++;
   }

   // ---- game thread: the composite's records ----
   private static final int REC = 9; // x0, y0, x2, y2, u start, v start, u end, v end, chunkDepth
   private static final ArrayList<Batch> batchPool = new ArrayList<>();

   private static final class Batch extends TextureDraw.GenericDrawer {
      float[] recs = new float[512 * REC];
      Texture[] color = new Texture[512];
      Texture[] depth = new Texture[512];
      byte[] filter = new byte[512];
      int[] index = new int[512];
      int n;
      Entry entry;
      boolean census;
      int frameNo;

      @Override
      public void render() {
         drawBatch(this);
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

   /** Game thread: a new composite batch (FBORenderCell.pzoptCompositeCull). */
   public static void begin() {
      synchronized (batchPool) {
         building = batchPool.isEmpty() ? new Batch() : batchPool.remove(batchPool.size() - 1);
      }
      building.n = 0;
      building.entry = cur;
      building.census = curCensus;
      building.frameNo = curFrame;
   }

   /** Game thread: one chunk-level texture (the quad SpriteRenderer.render would have drawn). */
   public static void add(float x, float y, float w, float h, Texture tex, Texture depthTex, float chunkDepth, boolean mip, boolean magLinear, int index) {
      Batch b = building;
      if (b.n == b.color.length) {
         int cap = b.n * 2;
         b.recs = java.util.Arrays.copyOf(b.recs, cap * REC);
         b.color = java.util.Arrays.copyOf(b.color, cap);
         b.depth = java.util.Arrays.copyOf(b.depth, cap);
         b.filter = java.util.Arrays.copyOf(b.filter, cap);
         b.index = java.util.Arrays.copyOf(b.index, cap);
      }
      float us = tex.getXStart();
      float ue = tex.getXEnd();
      if (tex.flip) { // the ring buffer swaps u0 / u1 and u2 / u3 of a flipped texture
         float t = us;
         us = ue;
         ue = t;
      }
      int o = b.n * REC;
      float[] r = b.recs;
      r[o] = x;
      r[o + 1] = y;
      r[o + 2] = x + w;
      r[o + 3] = y + h;
      r[o + 4] = us;
      r[o + 5] = tex.getYStart();
      r[o + 6] = ue;
      r[o + 7] = tex.getYEnd();
      r[o + 8] = chunkDepth;
      b.color[b.n] = tex;
      b.depth[b.n] = depthTex;
      b.filter[b.n] = (byte)((mip ? 1 : 0) | (magLinear ? 2 : 0));
      b.index[b.n] = index;
      b.n++;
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
      SpriteRenderer.instance.drawGeneric(b);
   }

   /** The mask pass's modes (compositeMaskCompute / compositeMaskLate; devMaskCycle cycles them): frag, comp, fraglate, complate. */
   static final String[] MASK_MODES = {"frag", "comp", "fraglate", "complate"};
   private static final int[] MASK_CYCLE = maskCycle(Config.DEV_MASK_CYCLE);
   private static final int MASK_FIXED = (Config.COMPOSITE_MASK_COMPUTE ? 1 : 0) | (Config.COMPOSITE_MASK_LATE ? 2 : 0);
   private static long maskQueueFrames;
   private static volatile int lateMode = -1; // render thread: the late mode this frame's drawer asked for (-1: none)

   static int[] maskCycle(String spec) {
      if (spec == null || spec.isBlank()) {
         return null;
      }
      java.util.ArrayList<Integer> l = new java.util.ArrayList<>();
      for (String t : spec.split(",")) {
         int m = java.util.Arrays.asList(MASK_MODES).indexOf(t.trim());
         if (m >= 0) {
            l.add(m);
         }
      }
      return l.isEmpty() ? null : l.stream().mapToInt(Integer::intValue).toArray();
   }

   private static final class MaskDrawer extends TextureDraw.GenericDrawer {
      final int mode;

      MaskDrawer(int mode) {
         this.mode = mode;
      }

      @Override
      public void render() {
         if ((mode & 2) != 0) {
            lateMode = mode; // made before the swap (beforeSwap)
         } else {
            runMasks((mode & 1) != 0);
         }
      }
   }

   private static final MaskDrawer[] MASKS = {new MaskDrawer(0), new MaskDrawer(1), new MaskDrawer(2), new MaskDrawer(3)};

   /** Game thread, every frame ahead of the composite's frame start: the masks of the textures baked since (or, late modes, the note to make them before the swap). */
   public static void queueMasks() {
      if (!ON) {
         return;
      }
      int mode = MASK_CYCLE != null ? MASK_CYCLE[entryIndex(maskQueueFrames++, Config.DEV_MASK_PERIOD, MASK_CYCLE.length)] : MASK_FIXED;
      if ((mode & 2) != 0) {
         SpriteRenderer.instance.drawGeneric(MASKS[mode]);
         return;
      }
      String sec = MASK_CYCLE != null ? "cullmask." + MASK_MODES[mode] : "cullmask";
      GpuSections.begin(sec);
      SpriteRenderer.instance.drawGeneric(MASKS[mode]);
      GpuSections.end(sec);
   }

   // ---- render thread ----
   private static Entry rtEntry;
   private static boolean rtCensus;
   private static int bakeCensusLeft;
   private static final ArrayList<FBORenderChunk> pending = new ArrayList<>();
   private static final boolean[] maskOk = new boolean[MAX_IDX];
   private static boolean failed;

   private static void probe() {
      boolean a;
      try {
         GLCapabilities c = GL.getCapabilities();
         a = c.OpenGL45 && c.GL_ARB_conservative_depth && !CoreGl.active;
      } catch (Throwable t) {
         a = false;
      }
      avail = a;
      Log.info("cull: " + (a ? "available" : "not available (needs GL 4.5 and ARB_conservative_depth)") + "; compositeCull=" + Config.COMPOSITE_CULL
         + (CYCLE != null ? ", cycling " + Config.DEV_CULL_CYCLE + " every " + PERIOD + " frames" : "") + (DIFF ? ", devCullDiff=" + Config.DEV_CULL_DIFF : ""));
   }

   private static final class BakeRec {
      FBORenderChunk rc;
      boolean clear;
      int qSamples, qInvocations, qPrimitives;
   }

   private static BakeRec bakeOpen;
   private static final ArrayList<BakeRec> censusBakes = new ArrayList<>();
   private static final int GL_PRIMITIVES_SUBMITTED = 0x82EF, GL_FRAGMENT_SHADER_INVOCATIONS = 0x82F4;
   private static Boolean pipelineStats;

   /** Render thread, TextureDraw FBORenderChunkStart (the chunk's FBO is bound): a census frame counts this bake. */
   public static void chunkStart(boolean clear) {
      if (!ON || !rtCensus || bakeCensusLeft <= 0 || failed || bakeOpen != null) {
         return;
      }
      try {
         if (pipelineStats == null) {
            GLCapabilities c = GL.getCapabilities();
            pipelineStats = c.OpenGL46 || c.GL_ARB_pipeline_statistics_query;
         }
         bakeCensusLeft--;
         BakeRec r = new BakeRec();
         r.clear = clear;
         r.qSamples = GL15.glGenQueries();
         GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, r.qSamples);
         if (pipelineStats) {
            r.qInvocations = GL15.glGenQueries();
            r.qPrimitives = GL15.glGenQueries();
            GL15.glBeginQuery(GL_FRAGMENT_SHADER_INVOCATIONS, r.qInvocations);
            GL15.glBeginQuery(GL_PRIMITIVES_SUBMITTED, r.qPrimitives);
         }
         bakeOpen = r;
      } catch (Throwable t) {
         fail("bake census", t);
      }
   }

   /** Render thread, TextureDraw FBORenderChunkEnd (after the chunk's FBO is unbound): this texture's mask is stale. */
   public static void chunkEnd(FBORenderChunk rc) {
      KeepPicture.chunkEnd(rc);
      if (!ON) {
         return;
      }
      BakeRec r = bakeOpen;
      if (r != null) {
         bakeOpen = null;
         try {
            GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
            if (r.qInvocations != 0) {
               GL15.glEndQuery(GL_FRAGMENT_SHADER_INVOCATIONS);
               GL15.glEndQuery(GL_PRIMITIVES_SUBMITTED);
            }
         } catch (Throwable t) {
            fail("bake census", t);
         }
         r.rc = rc;
         if (rc != null) {
            censusBakes.add(r);
         }
      }
      if (rc == null || !Boolean.TRUE.equals(avail)) {
         return;
      }
      int idx = rc.index;
      if (idx >= 0 && idx < MAX_IDX) {
         maskOk[idx] = false;
      }
      if (!pending.contains(rc)) {
         pending.add(rc);
      }
   }

   private static void fail(String what, Throwable t) {
      failed = true;
      Log.warn("cull: " + what + " failed, the stock composite from now on: " + t);
   }

   // ---- shaders ----
   static final String VERT = """
      #version 330
      uniform mat4 ModelViewProjection;
      uniform vec4 rect;
      uniform vec4 uvr;
      uniform float chunkDepth;
      #if defined(TRIM_CELLS) || defined(TRIM_ROWS)
      uniform sampler2D MASK;
      uniform ivec2 maskOrigin;
      uniform int grid;
      #endif
      out vec2 texCoord;
      #if defined(BLACK_CELLS) && defined(TRIM_CELLS)
      flat out int blackCell;
      #endif
      void main() {
         int c = gl_VertexID == 3 ? 0 : (gl_VertexID == 4 ? 2 : (gl_VertexID == 5 ? 3 : gl_VertexID));
         bool left = c == 0 || c == 3;
         bool top = c < 2;
         vec2 f0 = vec2(0.0);
         vec2 f1 = vec2(1.0);
         float zmin = 0.0;
         bool keep = true;
      #ifdef TRIM_CELLS
         int cx = gl_InstanceID % grid;
         int cy = gl_InstanceID / grid;
         vec4 m = texelFetch(MASK, maskOrigin + ivec2(cx, cy), 0);
         keep = m.r > 0.0;
         zmin = m.g;
         f0 = vec2(float(cx), float(cy)) / float(grid);
         f1 = vec2(float(cx + 1), float(cy + 1)) / float(grid);
      #ifdef BLACK_CELLS
         blackCell = m.a >= 1.0 ? 1 : 0;
      #endif
      #endif
      #ifdef TRIM_ROWS
         int cy = gl_InstanceID;
         int lo = grid;
         int hi = -1;
         zmin = 1.0;
         for (int x = 0; x < grid; x++) {
            vec4 m = texelFetch(MASK, maskOrigin + ivec2(x, cy), 0);
            if (m.r > 0.0) {
               lo = min(lo, x);
               hi = x;
               zmin = min(zmin, m.g);
            }
         }
         keep = hi >= 0;
         f0 = vec2(float(lo), float(cy)) / float(grid);
         f1 = vec2(float(hi + 1), float(cy + 1)) / float(grid);
      #endif
         vec2 tc = vec2(left ? f0.x : f1.x, top ? f0.y : f1.y);
         vec2 t = clamp((tc - uvr.xy) / (uvr.zw - uvr.xy), 0.0, 1.0);
         texCoord = uvr.xy + t * (uvr.zw - uvr.xy);
         gl_Position = ModelViewProjection * vec4(rect.xy + t * (rect.zw - rect.xy), 0.0, 1.0);
      #ifdef VERTEX_Z
         gl_Position.z = (2.0 * clamp(chunkDepth + zmin - 0.000004, 0.0, 1.0) - 1.0) * gl_Position.w;
      #endif
         if (!keep) {
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
         }
      }
      """;
   static final String FRAG = """
      #version 330
      #ifdef CONS_DEPTH
      #extension GL_ARB_conservative_depth : require
      layout(depth_greater) out float gl_FragDepth;
      #endif
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform float chunkDepth;
      in vec2 texCoord;
      #if defined(BLACK_CELLS) && !defined(MASK_DISCARD)
      flat in int blackCell;
      #endif
      #ifdef MASK_DISCARD
      uniform sampler2D MASK;
      uniform ivec2 maskOrigin;
      uniform int grid;
      #endif
      layout(location = 0) out vec4 fragColor;
      void main() {
      #ifdef MASK_DISCARD
         ivec2 cell = clamp(ivec2(floor(texCoord * float(grid))), ivec2(0), ivec2(grid - 1));
         vec4 mk = texelFetch(MASK, maskOrigin + cell, 0);
         if (mk.r == 0.0) {
            discard;
         }
      #endif
      #if defined(BLACK_CELLS) && defined(MASK_DISCARD)
         vec4 c = mk.a >= 1.0 ? vec4(0.0, 0.0, 0.0, 1.0) : texture(DIFFUSE, texCoord, 0.0);
      #elif defined(BLACK_CELLS)
         vec4 c = blackCell != 0 ? vec4(0.0, 0.0, 0.0, 1.0) : texture(DIFFUSE, texCoord, 0.0);
      #else
         vec4 c = texture(DIFFUSE, texCoord, 0.0);
      #endif
      #ifdef DISCARD_EMPTY
         if (c.a == 0.0) {
            discard;
         }
      #endif
      #ifdef PREPASS
         if (c.a < 1.0) {
            discard;
         }
      #endif
      #ifndef FLAT_DEPTH
         float d = texture(DEPTH, texCoord, 0.0).r;
      #ifdef EXACT_DISCARD
         if (c == vec4(0.0) && d >= 1.0) {
            discard;
         }
      #endif
         gl_FragDepth = chunkDepth + d;
      #endif
         fragColor = c;
      }
      """;
   static final String CENSUS_FRAG = """
      #version 330
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform float chunkDepth;
      uniform int mode;
      uniform sampler2D MASK;
      uniform ivec2 maskOrigin;
      uniform int grid;
      in vec2 texCoord;
      layout(location = 0) out vec4 fragColor;
      void main() {
         if (mode == 6) {
            // the dual check of blk: the mask says opaque black, the filtered colour is something else
            vec4 cf = texture(DIFFUSE, texCoord, 0.0);
            ivec2 cell = clamp(ivec2(floor(texCoord * float(grid))), ivec2(0), ivec2(grid - 1));
            if (texelFetch(MASK, maskOrigin + cell, 0).a < 1.0 || cf == vec4(0.0, 0.0, 0.0, 1.0)) {
               discard;
            }
            gl_FragDepth = 0.0;
            fragColor = vec4(1.0);
            return;
         }
         if (mode == 5) {
            // the dual check of mdisc: what the composite's fragment samples (filtered colour, depth texel) is not a no-op,
            // yet its mask cell says empty (mdisc would discard it)
            vec4 cf = texture(DIFFUSE, texCoord, 0.0);
            float df = texture(DEPTH, texCoord, 0.0).r;
            ivec2 cell = clamp(ivec2(floor(texCoord * float(grid))), ivec2(0), ivec2(grid - 1));
            if (texelFetch(MASK, maskOrigin + cell, 0).r > 0.0 || (cf == vec4(0.0) && df >= 1.0)) {
               discard;
            }
            gl_FragDepth = 0.0;
            fragColor = vec4(1.0);
            return;
         }
         ivec2 sz = textureSize(DIFFUSE, 0);
         ivec2 p = clamp(ivec2(texCoord * vec2(sz)), ivec2(0), sz - ivec2(1));
         vec4 c = texelFetch(DIFFUSE, p, 0);
         float d = texelFetch(DEPTH, p, 0).r;
         bool nonEmpty = c != vec4(0.0) || d < 1.0; // a texel with colour but alpha 0 still adds (premultiplied blend)
         bool lit = nonEmpty && (c.r > 0.0 || c.g > 0.0 || c.b > 0.0);
         if (mode == 1 && !nonEmpty) {
            discard;
         }
         if (mode == 2 && !lit) {
            discard;
         }
         if (mode == 3 && !nonEmpty) {
            discard;
         }
         if (mode == 4 && !(c.a == 0.0 && d < 1.0)) {
            discard;
         }
         gl_FragDepth = mode == 3 ? chunkDepth + texture(DEPTH, texCoord, 0.0).r : 0.0;
         fragColor = vec4(1.0, nonEmpty ? 1.0 : 0.0, c.a >= 1.0 ? 1.0 : 0.0, nonEmpty && !lit ? 1.0 : 0.0);
      }
      """;
   static final String TRI_VERT = """
      #version 330
      void main() {
         gl_Position = vec4(float((gl_VertexID << 1) & 2) * 2.0 - 1.0, float(gl_VertexID & 2) * 2.0 - 1.0, 0.0, 1.0);
      }
      """;
   static final String MASK_A_FRAG = """
      #version 330
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform ivec2 cell;
      layout(location = 0) out vec4 o;
      void main() {
         ivec2 base = ivec2(gl_FragCoord.xy) * cell;
         bool some = false;
         bool opaque = true;
         bool black = true;
         float zmin = 1.0;
         for (int y = 0; y < cell.y; y++) {
            for (int x = 0; x < cell.x; x++) {
               ivec2 p = base + ivec2(x, y);
               vec4 c = texelFetch(DIFFUSE, p, 0);
               float d = texelFetch(DEPTH, p, 0).r;
               if (c != vec4(0.0) || d < 1.0) {
                  some = true;
               }
               if (c.a < 1.0) {
                  opaque = false;
               }
               if (c.r > 0.0 || c.g > 0.0 || c.b > 0.0) {
                  black = false;
               }
               zmin = min(zmin, d);
            }
         }
         o = vec4(some ? 1.0 : 0.0, floor(zmin * 65535.0) / 65535.0, opaque ? 1.0 : 0.0, black ? 1.0 : 0.0);
      }
      """;
   static final String MASK_B_FRAG = """
      #version 330
      uniform sampler2D SRC;
      uniform ivec2 origin;
      layout(location = 0) out vec4 o;
      void main() {
         ivec2 base = (ivec2(gl_FragCoord.xy) - origin) * 4;
         ivec2 last = textureSize(SRC, 0) - ivec2(1);
         float some = 0.0;
         float zmin = 1.0;
         float opaque = 1.0;
         float black = 1.0;
         for (int y = -1; y < 5; y++) {
            for (int x = -1; x < 5; x++) {
               vec4 m = texelFetch(SRC, clamp(base + ivec2(x, y), ivec2(0), last), 0);
               some = max(some, m.r);
               black = min(black, min(m.b, m.a)); // opaque black over the filter's reach (dilated like R)
               if (x >= 0 && x < 4 && y >= 0 && y < 4) {
                  zmin = min(zmin, m.g);
                  opaque = min(opaque, m.b);
               }
            }
         }
         o = vec4(some, zmin, opaque, black);
      }
      """;
   // compositeMaskCompute (2026-12-21): MASK_A_FRAG as a compute reduction (one 8 x 8 workgroup a stage cell, every texel read once
   // by its own invocation) into an SSBO stage; MASK_BS_FRAG is MASK_B_FRAG reading that stage. Same bits as the fragment pair:
   // flags bit 0 some, bit 1 a texel below alpha 1 (not opaque), bit 2 a texel with colour (not black); the cell's min depth as
   // floor(z * 65535) (the RGBA16 stage's value of MASK_A_FRAG's floor(zmin * 65535) / 65535)
   static final int MASK_SSBO_BINDING = 14, MASK_SLOTS = 8, STAGE_CELLS = GRID * 4 * GRID * 4;
   static final String MASK_A_COMP = """
      #version 430
      layout(local_size_x = 8, local_size_y = 8) in;
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform ivec2 cell;
      uniform int slot;
      layout(std430, binding = 14) writeonly buffer PzoptMaskStage { uvec2 stage[]; };
      shared uint sFlags;
      shared uint sZ;
      void main() {
         if (gl_LocalInvocationIndex == 0u) {
            sFlags = 0u;
            sZ = 0x3F800000u;
         }
         barrier();
         ivec2 base = ivec2(gl_WorkGroupID.xy) * cell;
         uint f = 0u;
         float zmin = 1.0;
         for (int y = int(gl_LocalInvocationID.y); y < cell.y; y += 8) {
            for (int x = int(gl_LocalInvocationID.x); x < cell.x; x += 8) {
               ivec2 p = base + ivec2(x, y);
               vec4 c = texelFetch(DIFFUSE, p, 0);
               float d = texelFetch(DEPTH, p, 0).r;
               if (c != vec4(0.0) || d < 1.0) {
                  f |= 1u;
               }
               if (c.a < 1.0) {
                  f |= 2u;
               }
               if (c.r > 0.0 || c.g > 0.0 || c.b > 0.0) {
                  f |= 4u;
               }
               zmin = min(zmin, d);
            }
         }
         if (f != 0u) {
            atomicOr(sFlags, f);
         }
         if (zmin < 1.0) {
            atomicMin(sZ, floatBitsToUint(max(zmin, 0.0))); // non-negative floats order as their bits
         }
         barrier();
         if (gl_LocalInvocationIndex == 0u) {
            stage[slot * 16384 + int(gl_WorkGroupID.y) * 128 + int(gl_WorkGroupID.x)] = uvec2(sFlags, uint(floor(uintBitsToFloat(sZ) * 65535.0)));
         }
      }
      """;
   static final String MASK_BS_FRAG = """
      #version 430
      layout(std430, binding = 14) readonly buffer PzoptMaskStage { uvec2 stage[]; };
      uniform ivec2 origin;
      uniform int slot;
      layout(location = 0) out vec4 o;
      vec4 st(ivec2 p) {
         uvec2 s = stage[slot * 16384 + p.y * 128 + p.x];
         return vec4((s.x & 1u) != 0u ? 1.0 : 0.0, float(s.y) / 65535.0, (s.x & 2u) != 0u ? 0.0 : 1.0, (s.x & 4u) != 0u ? 0.0 : 1.0);
      }
      void main() {
         ivec2 base = (ivec2(gl_FragCoord.xy) - origin) * 4;
         ivec2 last = ivec2(127);
         float some = 0.0;
         float zmin = 1.0;
         float opaque = 1.0;
         float black = 1.0;
         for (int y = -1; y < 5; y++) {
            for (int x = -1; x < 5; x++) {
               vec4 m = st(clamp(base + ivec2(x, y), ivec2(0), last));
               some = max(some, m.r);
               black = min(black, min(m.b, m.a));
               if (x >= 0 && x < 4 && y >= 0 && y < 4) {
                  zmin = min(zmin, m.g);
                  opaque = min(opaque, m.b);
               }
            }
         }
         o = vec4(some, zmin, opaque, black);
      }
      """;
   static final String FINE_FRAG = """
      #version 330
      uniform sampler2D SRC;
      uniform ivec2 origin;
      uniform int dil;
      layout(location = 0) out uint o;
      void main() {
         ivec2 p = ivec2(gl_FragCoord.xy) - origin;
         ivec2 last = textureSize(SRC, 0) - ivec2(1);
         // the rows y - dil .. y + dil folded into one bit row first, then dilated along x
         uint row = 0u;
         for (int x = -dil; x < 32 + dil; x++) {
            int sx = p.x * 32 + x;
            if (sx < 0 || sx > last.x) continue;
            bool any = false;
            for (int dy = -dil; dy <= dil; dy++) {
               int sy = p.y + dy;
               if (sy >= 0 && sy <= last.y && texelFetch(SRC, ivec2(sx, sy), 0).r > 0.0) any = true;
            }
            if (any) {
               for (int b = max(0, x - dil); b <= min(31, x + dil); b++) row |= 1u << uint(b);
            }
         }
         o = row;
      }
      """;
   static final String COUNT_FRAG = """
      #version 330
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform int mode;
      layout(location = 0) out vec4 o;
      void main() {
         ivec2 p = ivec2(gl_FragCoord.xy);
         vec4 c = texelFetch(DIFFUSE, p, 0);
         float d = texelFetch(DEPTH, p, 0).r;
         if (mode == 0 && !(c != vec4(0.0) || d < 1.0)) {
            discard;
         }
         if (mode == 1 && !(c.a == 0.0 && d < 1.0)) {
            discard;
         }
         if (mode == 2 && !(c.r > 0.0 || c.g > 0.0 || c.b > 0.0)) {
            discard;
         }
         o = vec4(1.0);
      }
      """;

   /** The source with these defines after its #version line. */
   static String defined(String src, String... defines) {
      int nl = src.indexOf('\n');
      StringBuilder s = new StringBuilder(src.substring(0, nl + 1));
      for (String d : defines) {
         s.append("#define ").append(d).append('\n');
      }
      return s.append(src.substring(nl + 1)).toString();
   }

   static String[] defines(int flags) {
      ArrayList<String> d = new ArrayList<>();
      if ((flags & F_CELLS) != 0) {
         d.add("TRIM_CELLS");
      }
      if ((flags & F_ROWS) != 0) {
         d.add("TRIM_ROWS");
      }
      if ((flags & F_CONSZ) != 0) {
         d.add("CONS_DEPTH");
      }
      if ((flags & (F_CONSZ | F_FLAT)) != 0) {
         d.add("VERTEX_Z");
      }
      if ((flags & F_FLAT) != 0) {
         d.add("FLAT_DEPTH");
      }
      if ((flags & F_DISC) != 0) {
         d.add("DISCARD_EMPTY");
      }
      if ((flags & F_PREPASS) != 0) {
         d.add("PREPASS");
      }
      if ((flags & F_BLACK) != 0) {
         d.add("BLACK_CELLS");
      }
      if ((flags & F_MDISC) != 0) {
         d.add("MASK_DISCARD");
      }
      if ((flags & F_EDISC) != 0) {
         d.add("EXACT_DISCARD");
      }
      return d.toArray(new String[0]);
   }

   private static final class Prog {
      int id;
      int uMvp, uRect, uUv, uChunkDepth, uMaskOrigin, uGrid, uMode;
      int mvpStamp = -1;
   }

   private static final java.util.HashMap<Integer, Prog> progs = new java.util.HashMap<>();
   private static Prog censusProg;
   private static int maskAProg, maskBProg, countProg, uCellA, uOriginB, uCountMode;
   // the fine mask (2026-12-21, the GPU composite pass): per texture 128 x 128 stage blocks (8 x 8 texels of a 1024 texture)
   // as bits, 4 R32UI texels a row, slot (idx % 64, idx / 64) at (x * 4, y * 128) of a 256 x 8192 atlas; a bit = a texel within
   // 8 texels of the block (the composite filter's reach at max zoom) is not a no-op
   static final int FINE_W = GRID * 4 / 32; // STAGE / 32
   private static int fineProg, fineTex, fineFbo, uOriginF, uDilF;

   static int fineX(int idx) {
      return (idx % ATLAS_SIDE) * FINE_W;
   }

   static int fineY(int idx) {
      return (idx / ATLAS_SIDE) * STAGE;
   }

   /** Render thread: the fine mask atlas (0 when not made). */
   public static int fineAtlas() {
      return fineFbo > 0 ? fineTex : 0;
   }
   private static int vao, atlasTex, atlasFbo, stageTex, stageFbo, censusTex, censusFbo, scratchTex, scratchFbo;
   private static final int[] samplers = new int[4];
   private static IntBuffer texIds;
   private static final Matrix4f MVP = new Matrix4f();
   private static final Matrix4f MV = new Matrix4f();
   private static final FloatBuffer MAT = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
   private static boolean inited;
   private static final int CW = 640, CH = 270; // the census' additive layer count
   private static final int STAGE = GRID * 4;
   private static final int SCRATCH = 2048;

   private static Prog link(String name, String vert, String frag) {
      Prog p = new Prog();
      p.id = Shaders.program(name, vert, frag);
      if (p.id <= 0) {
         throw new IllegalStateException(name + " did not link");
      }
      p.uMvp = GL20.glGetUniformLocation(p.id, "ModelViewProjection");
      p.uRect = GL20.glGetUniformLocation(p.id, "rect");
      p.uUv = GL20.glGetUniformLocation(p.id, "uvr");
      p.uChunkDepth = GL20.glGetUniformLocation(p.id, "chunkDepth");
      p.uMaskOrigin = GL20.glGetUniformLocation(p.id, "maskOrigin");
      p.uGrid = GL20.glGetUniformLocation(p.id, "grid");
      p.uMode = GL20.glGetUniformLocation(p.id, "mode");
      GL20.glUseProgram(p.id);
      set1i(p.id, "DIFFUSE", 0);
      set1i(p.id, "DEPTH", 1);
      set1i(p.id, "MASK", 2);
      if (p.uGrid >= 0) {
         GL20.glUniform1i(p.uGrid, GRID);
      }
      return p;
   }

   private static void set1i(int program, String name, int v) {
      int loc = GL20.glGetUniformLocation(program, name);
      if (loc >= 0) {
         GL20.glUniform1i(loc, v);
      }
   }

   private static Prog prog(int flags) {
      int key = flags & PROGRAM_MASK;
      Prog p = progs.get(key);
      if (p == null) {
         String[] d = defines(key);
         p = link("pzopt_cull_" + key, defined(VERT, d), defined(FRAG, d));
         progs.put(key, p);
      }
      return p;
   }

   private static int target(int internal, int w, int h, int format, int type) {
      int t = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, format, type, (ByteBuffer)null);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL13.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL13.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS, 0);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL, 0);
      return t;
   }

   private static int fbo(int tex) {
      int f = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, f);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex, 0);
      if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
         throw new IllegalStateException("framebuffer incomplete");
      }
      return f;
   }

   /** Render thread: programs and targets, once. Leaves FBO / texture bindings for the caller's epilogue to put back. */
   private static boolean init(Texture firstColor) {
      if (failed) {
         return false;
      }
      if (inited) {
         return true;
      }
      try {
         vao = GL30.glGenVertexArrays();
         atlasTex = target(GL11.GL_RGBA16, ATLAS_SIDE * GRID, ATLAS_SIDE * GRID, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT);
         atlasFbo = fbo(atlasTex);
         GL11.glViewport(0, 0, ATLAS_SIDE * GRID, ATLAS_SIDE * GRID);
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glColorMask(true, true, true, true);
         GL11.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
         GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
         stageTex = target(GL11.GL_RGBA16, STAGE, STAGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT);
         stageFbo = fbo(stageTex);
         censusTex = target(GL30.GL_RGBA16F, CW, CH, GL11.GL_RGBA, GL11.GL_FLOAT);
         censusFbo = fbo(censusTex);
         scratchTex = target(GL30.GL_R8, SCRATCH, SCRATCH, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE);
         scratchFbo = fbo(scratchTex);
         maskAProg = Shaders.program("pzopt_cull_maskA", TRI_VERT, MASK_A_FRAG);
         maskBProg = Shaders.program("pzopt_cull_maskB", TRI_VERT, MASK_B_FRAG);
         countProg = Shaders.program("pzopt_cull_count", TRI_VERT, COUNT_FRAG);
         if (GlModern.fineWanted()) {
            fineTex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, fineTex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R32UI, ATLAS_SIDE * FINE_W, ATLAS_SIDE * STAGE, 0, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (ByteBuffer)null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL, 0);
            fineFbo = fbo(fineTex);
            fineProg = Shaders.program("pzopt_cull_fine", TRI_VERT, FINE_FRAG);
            if (fineProg <= 0) {
               throw new IllegalStateException("fine mask program did not link");
            }
            GL20.glUseProgram(fineProg);
            set1i(fineProg, "SRC", 0);
            uOriginF = GL20.glGetUniformLocation(fineProg, "origin");
            uDilF = GL20.glGetUniformLocation(fineProg, "dil");
         }
         if (maskAProg <= 0 || maskBProg <= 0 || countProg <= 0) {
            throw new IllegalStateException("mask programs did not link");
         }
         GL20.glUseProgram(maskAProg);
         set1i(maskAProg, "DIFFUSE", 0);
         set1i(maskAProg, "DEPTH", 1);
         uCellA = GL20.glGetUniformLocation(maskAProg, "cell");
         GL20.glUseProgram(maskBProg);
         set1i(maskBProg, "SRC", 0);
         uOriginB = GL20.glGetUniformLocation(maskBProg, "origin");
         GL20.glUseProgram(countProg);
         set1i(countProg, "DIFFUSE", 0);
         set1i(countProg, "DEPTH", 1);
         uCountMode = GL20.glGetUniformLocation(countProg, "mode");
         censusProg = link("pzopt_cull_census", defined(VERT), CENSUS_FRAG);
         prog(0);
         texIds = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).asIntBuffer();
         if (firstColor != null) {
            // the colour's wrap / anisotropy as the chunk textures have them (asked once; all are made alike)
            int id = firstColor.getID();
            int wrapS = GL45.glGetTextureParameteri(id, GL11.GL_TEXTURE_WRAP_S);
            int wrapT = GL45.glGetTextureParameteri(id, GL11.GL_TEXTURE_WRAP_T);
            float aniso = GL.getCapabilities().GL_ARB_texture_filter_anisotropic ? GL45.glGetTextureParameterf(id, 0x84FE) : 1.0F;
            for (int f = 0; f < 4; f++) {
               int s = GL33.glGenSamplers();
               GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MIN_FILTER, (f & 1) != 0 ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_NEAREST);
               GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MAG_FILTER, (f & 2) != 0 ? GL11.GL_LINEAR : GL11.GL_NEAREST);
               GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_S, wrapS);
               GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_T, wrapT);
               if (aniso > 1.0F) {
                  GL33.glSamplerParameterf(s, 0x84FE, aniso);
               }
               samplers[f] = s;
            }
            Log.info("cull: programs and the " + (ATLAS_SIDE * GRID) + " px mask atlas ready (" + GRID + " x " + GRID + " cells a texture, " + MAX_IDX
               + " slots); colour wrap 0x" + Integer.toHexString(wrapS) + "/0x" + Integer.toHexString(wrapT) + " anisotropy " + aniso);
            inited = true;
         }
         return inited;
      } catch (Throwable t) {
         fail("init", t);
         return false;
      }
   }

   /** The state every pass of this class leaves behind: what the sprite ring buffer and the game's state cache expect. */
   private static void epilogue() {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, TextureFBO.lastID);
      GL30.glBindVertexArray(0);
      GL33.glBindSampler(0, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL11.glColorMask(true, true, true, true);
      ShaderHelper.forgetCurrentlyBound();
      ShaderHelper.glUseProgramObjectARB(0);
      GLStateRenderThread.restore();
      Texture.lastTextureID = 0;
      SpriteRenderer.ringBuffer.restoreVbos = true;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      SpriteRenderer.ringBuffer.shaderChangedTexture1();
   }

   // ---- masks ----
   private static long maskCount, maskNs, maskLogNs, maskPasses;
   private static int maskACompProg, maskBSProg, uCellAC, uSlotAC, uOriginBS, uSlotBS, maskStageBuf;
   private static Boolean computeOk;
   private static final int[] compIdx = new int[MASK_SLOTS];
   private static final FBORenderChunk[] compRc = new FBORenderChunk[MASK_SLOTS];
   private static long checkMasks, checkDiff, checkCells, checkLogNs;
   private static java.nio.ShortBuffer checkA, checkB;

   /** devMaskCheck, render thread, after the compute masks' B draws: each one made again by the fragment pair, the two atlas cells compared. */
   private static void checkCompute(int n) {
      if (checkA == null) {
         checkA = ByteBuffer.allocateDirect(GRID * GRID * 8).order(ByteOrder.nativeOrder()).asShortBuffer();
         checkB = ByteBuffer.allocateDirect(GRID * GRID * 8).order(ByteOrder.nativeOrder()).asShortBuffer();
      }
      GL11.glFinish();
      for (int i = 0; i < n; i++) {
         FBORenderChunk rc = compRc[i];
         compRc[i] = null;
         int idx = compIdx[i];
         if (rc == null || rc.tex == null || rc.depth == null || rc.tex.getID() <= 0 || rc.depth.getID() <= 0) {
            continue;
         }
         int w = rc.tex.getWidthHW(), h = rc.tex.getHeightHW();
         checkA.clear();
         GL45.glGetTextureSubImage(atlasTex, 0, atlasX(idx), atlasY(idx), 0, GRID, GRID, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, checkA);
         texIds.put(0, rc.tex.getID()).put(1, rc.depth.getID());
         GL44.glBindTextures(0, texIds);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, stageFbo);
         GL11.glViewport(0, 0, STAGE, STAGE);
         GL20.glUseProgram(maskAProg);
         GL20.glUniform2i(uCellA, w / STAGE, h / STAGE);
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, atlasFbo);
         GL11.glViewport(atlasX(idx), atlasY(idx), GRID, GRID);
         GL20.glUseProgram(maskBProg);
         GL20.glUniform2i(uOriginB, atlasX(idx), atlasY(idx));
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, stageTex);
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
         checkB.clear();
         GL45.glGetTextureSubImage(atlasTex, 0, atlasX(idx), atlasY(idx), 0, GRID, GRID, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, checkB);
         int diff = 0, cellsOn = 0;
         for (int k = 0; k < GRID * GRID; k++) {
            boolean d = false;
            for (int c = 0; c < 4; c++) {
               if (checkA.get(k * 4 + c) != checkB.get(k * 4 + c)) {
                  d = true;
               }
            }
            if (d) {
               diff++;
            }
            if (checkB.get(k * 4) != 0) {
               cellsOn++;
            }
         }
         checkMasks++;
         checkDiff += diff;
         checkCells += cellsOn;
      }
      long now = System.nanoTime();
      if (now - checkLogNs > 5_000_000_000L) {
         checkLogNs = now;
         Log.info("cull: mask check: " + checkMasks + " compute masks against the fragment pair, " + checkDiff + " differing cells of "
            + (checkMasks * GRID * GRID) + " (" + checkCells + " non-empty)");
      }
   }

   /** Render thread: compositeMaskCompute's programs and stage buffer, once (false: the fragment pair stays). */
   private static boolean initCompute() {
      if (computeOk != null) {
         return computeOk;
      }
      try {
         maskACompProg = CompositeMesh.compute("pzopt_cull_maskA_comp", MASK_A_COMP);
         maskBSProg = Shaders.program("pzopt_cull_maskBS", TRI_VERT.replace("#version 330", "#version 430"), MASK_BS_FRAG);
         if (maskBSProg <= 0) {
            throw new IllegalStateException("maskBS did not link");
         }
         GL20.glUseProgram(maskACompProg);
         set1i(maskACompProg, "DIFFUSE", 0);
         set1i(maskACompProg, "DEPTH", 1);
         uCellAC = GL20.glGetUniformLocation(maskACompProg, "cell");
         uSlotAC = GL20.glGetUniformLocation(maskACompProg, "slot");
         uOriginBS = GL20.glGetUniformLocation(maskBSProg, "origin");
         uSlotBS = GL20.glGetUniformLocation(maskBSProg, "slot");
         maskStageBuf = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(maskStageBuf, 2L * MASK_SLOTS * STAGE_CELLS * 8L, 0);
         computeOk = true;
         Log.info("cull: compute masks ready (" + (2 * MASK_SLOTS) + " stage slots, SSBO binding " + MASK_SSBO_BINDING + ")");
      } catch (Throwable t) {
         Log.warn("cull: compute masks unavailable, the fragment pair stays: " + t);
         computeOk = false;
      }
      return computeOk;
   }
   private static int[] meshIdx = new int[64];

   /** Render thread (queued ahead of the composite's frame start, which sets the viewport again). */
   private static void runMasks(boolean compute) {
      if (!Boolean.TRUE.equals(avail)) {
         // not available (macOS GL 4.1, no ARB_conservative_depth): frameStart draws stock, and init()'s GL 4.5 calls would
         // abort the JVM (a missing entry point is a JNI FatalError, not an exception): 2026-12-14 Mac crash, compositeCull=mdisc
         pending.clear();
         censusBakes.clear();
         return;
      }
      if (pending.isEmpty() && censusBakes.isEmpty()) {
         return;
      }
      Texture first = null;
      for (int i = 0; i < pending.size() && first == null; i++) {
         FBORenderChunk rc = pending.get(i);
         if (rc.tex != null && rc.tex.getID() > 0) {
            first = rc.tex;
         }
      }
      if (first == null || !init(first)) {
         if (inited || failed) {
            pending.clear();
            censusBakes.clear();
         }
         if (failed || inited) {
            return;
         }
         epilogue(); // init stopped half way (no texture yet): bindings back
         return;
      }
      long t = System.nanoTime();
      int meshN = 0;
      try {
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glDisable(GL11.GL_DEPTH_TEST);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDepthMask(false);
         GL11.glColorMask(true, true, true, true);
         GL30.glBindVertexArray(vao);
         GL13.glActiveTexture(GL13.GL_TEXTURE0); // the stage texture below binds to the active unit
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         for (int i = 0; i < censusBakes.size(); i++) {
            bakeCensus(censusBakes.get(i));
         }
         censusBakes.clear();
         int budget = Config.COMPOSITE_MASK_BUDGET > 0 ? Config.COMPOSITE_MASK_BUDGET : Integer.MAX_VALUE; // compositeMaskBudget: the rest wait (drawn whole meanwhile)
         boolean comp = compute && fineFbo <= 0 && initCompute(); // compositeMaskCompute (the fine mask reads the stage texture: fragment pair then)
         int nComp = 0;
         int compBase = comp ? (int)(maskPasses++ & 1L) * MASK_SLOTS : 0; // alternate halves of the stage buffer frame by frame: a pass never writes a slot the previous one's B draws read
         if (comp) {
            budget = Math.min(budget, MASK_SLOTS);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, MASK_SSBO_BINDING, maskStageBuf);
            GL20.glUseProgram(maskACompProg);
         }
         int made = 0;
         int looked = 0;
         for (int i = 0; i < pending.size() && made < budget; i++) {
            looked = i + 1;
            FBORenderChunk rc = pending.get(i);
            int idx = rc.index;
            if (idx < 0 || idx >= MAX_IDX || rc.tex == null || rc.depth == null || rc.tex.getID() <= 0 || rc.depth.getID() <= 0) {
               continue;
            }
            int w = rc.tex.getWidthHW(), h = rc.tex.getHeightHW();
            if (w < STAGE || h < STAGE || w % STAGE != 0 || h % STAGE != 0) {
               continue; // not a size the two passes divide evenly: this texture draws whole
            }
            texIds.put(0, rc.tex.getID()).put(1, rc.depth.getID());
            GL44.glBindTextures(0, texIds);
            if (comp) { // compositeMaskCompute: the reduction now, the atlas cells after the barrier below
               GL20.glUniform2i(uCellAC, w / STAGE, h / STAGE);
               GL20.glUniform1i(uSlotAC, compBase + nComp);
               GL43.glDispatchCompute(STAGE, STAGE, 1);
               compRc[nComp] = rc;
               compIdx[nComp++] = idx;
               maskOk[idx] = true;
               maskCount++;
               made++;
               if (meshIdx.length <= meshN) {
                  meshIdx = java.util.Arrays.copyOf(meshIdx, meshN * 2 + 16);
               }
               meshIdx[meshN++] = idx;
               continue;
            }
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, stageFbo);
            GL11.glViewport(0, 0, STAGE, STAGE);
            GL20.glUseProgram(maskAProg);
            GL20.glUniform2i(uCellA, w / STAGE, h / STAGE);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, atlasFbo);
            GL11.glViewport(atlasX(idx), atlasY(idx), GRID, GRID);
            GL20.glUseProgram(maskBProg);
            GL20.glUniform2i(uOriginB, atlasX(idx), atlasY(idx));
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, stageTex); // unit 0 (glBindTextures leaves the active unit alone)
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            if (fineFbo > 0) { // the fine mask (2026-12-21): one bit per stage block, dilated to >= 8 texels, from the same stage
               GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fineFbo);
               GL11.glViewport(fineX(idx), fineY(idx), FINE_W, STAGE);
               GL20.glUseProgram(fineProg);
               GL20.glUniform2i(uOriginF, fineX(idx), fineY(idx));
               GL20.glUniform1i(uDilF, Math.max(1, (8 * STAGE + w - 1) / w));
               GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
            maskOk[idx] = true;
            maskCount++;
            made++;
            if (meshIdx.length <= meshN) {
               meshIdx = java.util.Arrays.copyOf(meshIdx, meshN * 2 + 16);
            }
            meshIdx[meshN++] = idx;
         }
         if (nComp > 0) { // compositeMaskCompute: the stage written, the 32 x 32 atlas cells as before
            GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, atlasFbo);
            GL20.glUseProgram(maskBSProg);
            for (int i = 0; i < nComp; i++) {
               int idx = compIdx[i];
               GL11.glViewport(atlasX(idx), atlasY(idx), GRID, GRID);
               GL20.glUniform2i(uOriginBS, atlasX(idx), atlasY(idx));
               GL20.glUniform1i(uSlotBS, compBase + i);
               GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            }
         }
         if (comp) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, MASK_SSBO_BINDING, 0);
            if (Config.DEV_MASK_CHECK && nComp > 0) {
               checkCompute(nComp);
            }
         }
         if (looked >= pending.size()) {
            pending.clear();
         } else {
            pending.subList(0, looked).clear();
         }
         if (meshN > 0 && CompositeMesh.wanted()) { // compositeMesh: the covers of the masks just made
            CompositeMesh.mesh(meshIdx, meshN, atlasTex);
         }
      } catch (Throwable e) {
         fail("masks", e);
      }
      epilogue();
      maskNs += System.nanoTime() - t;
   }

   /** Census: what this bake wrote against what is left of it (synchronous reads: census frames only). */
   private static void bakeCensus(BakeRec r) {
      FBORenderChunk rc = r.rc;
      long samples = GL33.glGetQueryObjecti64(r.qSamples, GL15.GL_QUERY_RESULT);
      long inv = r.qInvocations != 0 ? GL33.glGetQueryObjecti64(r.qInvocations, GL15.GL_QUERY_RESULT) : -1L;
      long prims = r.qPrimitives != 0 ? GL33.glGetQueryObjecti64(r.qPrimitives, GL15.GL_QUERY_RESULT) : -1L;
      GL15.glDeleteQueries(r.qSamples);
      if (r.qInvocations != 0) {
         GL15.glDeleteQueries(r.qInvocations);
         GL15.glDeleteQueries(r.qPrimitives);
      }
      if (rc.tex == null || rc.depth == null || rc.tex.getID() <= 0 || rc.depth.getID() <= 0) {
         return;
      }
      int w = rc.tex.getWidthHW(), h = rc.tex.getHeightHW();
      if (w > SCRATCH || h > SCRATCH) {
         return;
      }
      texIds.put(0, rc.tex.getID()).put(1, rc.depth.getID());
      GL44.glBindTextures(0, texIds);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratchFbo);
      GL11.glViewport(0, 0, w, h);
      GL20.glUseProgram(countProg);
      int q = GL15.glGenQueries();
      GL20.glUniform1i(uCountMode, 0);
      GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, q);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
      long left = GL33.glGetQueryObjecti64(q, GL15.GL_QUERY_RESULT);
      GL20.glUniform1i(uCountMode, 1);
      GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, q);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
      long depthOnly = GL33.glGetQueryObjecti64(q, GL15.GL_QUERY_RESULT);
      GL20.glUniform1i(uCountMode, 2);
      GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, q);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
      long lit = GL33.glGetQueryObjecti64(q, GL15.GL_QUERY_RESULT);
      GL15.glDeleteQueries(q);
      out("B " + System.currentTimeMillis() + " idx=" + rc.index + " w=" + w + " h=" + h + " clear=" + (r.clear ? 1 : 0) + " minLevel=" + rc.getMinLevel()
         + " written=" + samples + " shaded=" + inv + " primitives=" + prims + " left=" + left + " depthOnly=" + depthOnly + " lit=" + lit);
   }

   // ---- the composite ----
   private static int frameStamp;
   private static final long[] rtNs = new long[64], rtFrames = new long[64], rtRecs = new long[64], rtMasked = new long[64];
   private static long lastLogNs;

   private static void drawBatch(Batch b) {
      int n = b.n;
      if (n == 0 || failed) {
         return;
      }
      // textures not created yet (deferred creation) are made by a bind, as the stock draw would
      for (int i = 0; i < n; i++) {
         if (b.color[i].getID() <= 0) {
            b.color[i].bind();
         }
         if (b.depth[i] != null && b.depth[i].getID() <= 0) {
            b.depth[i].bind();
         }
      }
      if (!init(b.color[0])) {
         if (!failed) {
            epilogue();
         }
         return;
      }
      long t = System.nanoTime();
      Entry e = b.entry;
      int flags = e.flags;
      try {
         // the stock draw's ModelViewProjection (VertexBufferObject.setModelViewProjection)
         Core core = Core.getInstance();
         if (core.modelViewMatrixStack.isEmpty()) {
            MVP.identity();
         } else {
            MV.set(core.modelViewMatrixStack.peek());
            MVP.set(core.projectionMatrixStack.peek()).mul(MV);
         }
         MVP.get(MAT);
         frameStamp++;
         GL30.glBindVertexArray(vao);
         GL33.glBindSampler(1, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE2);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, atlasTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         boolean rev = (flags & F_REV) != 0;
         int main = flags & PROGRAM_MASK;
         if ((flags & F_NONE) != 0) {
            main = -1; // nothing drawn
         } else if ((flags & F_PRE) != 0) {
            GL11.glColorMask(false, false, false, false);
            pass(b, (main & MASKED) | F_PREPASS, rev, e.slot);
            GL11.glColorMask(true, true, true, true);
            main |= F_CONSZ;
         }
         if (main >= 0) {
            pass(b, main, rev, e.slot);
         }
         if (b.census) {
            census(b);
         }
      } catch (Throwable x) {
         fail("composite", x);
      }
      epilogue();
      int s = e.slot & 63;
      rtNs[s] += System.nanoTime() - t;
      rtFrames[s]++;
      rtRecs[s] += n;
      long now = System.nanoTime();
      if (Config.INSTRUMENT && now - lastLogNs > 10_000_000_000L) {
         if (lastLogNs != 0L) {
            log();
         }
         lastLogNs = now;
      }
   }

   private static void pass(Batch b, int key, boolean rev, int slot) {
      int trim = key & MASKED;
      Prog trimProg = trim != 0 ? prog(key) : null;
      Prog fullProg = prog(key & ~(MASKED | F_BLACK)); // a texture without its mask draws whole
      boolean instanced = (trim & (F_CELLS | F_ROWS)) != 0;
      int instances = (trim & F_CELLS) != 0 ? GRID * GRID : GRID;
      Prog cur = null;
      float[] r = b.recs;
      int n = b.n;
      long masked = 0L;
      for (int k = 0; k < n; k++) {
         int i = rev ? n - 1 - k : k;
         int idx = b.index[i];
         boolean m = trimProg != null && idx >= 0 && idx < MAX_IDX && maskOk[idx];
         Prog p = m ? trimProg : fullProg;
         if (p != cur) {
            GL20.glUseProgram(p.id);
            if (p.mvpStamp != frameStamp) {
               p.mvpStamp = frameStamp;
               GL20.glUniformMatrix4fv(p.uMvp, false, MAT);
            }
            cur = p;
         }
         texIds.put(0, b.color[i].getID()).put(1, b.depth[i] == null ? 0 : b.depth[i].getID());
         GL44.glBindTextures(0, texIds);
         GL33.glBindSampler(0, samplers[b.filter[i]]);
         int o = i * REC;
         GL20.glUniform4f(p.uRect, r[o], r[o + 1], r[o + 2], r[o + 3]);
         GL20.glUniform4f(p.uUv, r[o + 4], r[o + 5], r[o + 6], r[o + 7]);
         GL20.glUniform1f(p.uChunkDepth, r[o + 8]);
         if (m) {
            GL20.glUniform2i(p.uMaskOrigin, atlasX(idx), atlasY(idx));
            if (instanced) {
               GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 6, instances);
            } else {
               GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            }
            masked++;
         } else {
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
         }
      }
      rtMasked[slot & 63] += masked;
   }

   // ---- census ----
   private static int[] queries = new int[0];
   private static int lostQuery, blkQuery;
   private static final int[] viewport = new int[4];
   private static FloatBuffer censusPixels;

   private static void censusDraw(Batch b, Prog p, int i) {
      float[] r = b.recs;
      texIds.put(0, b.color[i].getID()).put(1, b.depth[i] == null ? 0 : b.depth[i].getID());
      GL44.glBindTextures(0, texIds);
      int o = i * REC;
      GL20.glUniform4f(p.uRect, r[o], r[o + 1], r[o + 2], r[o + 3]);
      GL20.glUniform4f(p.uUv, r[o + 4], r[o + 5], r[o + 6], r[o + 7]);
      GL20.glUniform1f(p.uChunkDepth, r[o + 8]);
   }

   /** Render thread, right after a census frame's plain composite: fragment counts per texture, layers per pixel. */
   private static void census(Batch b) {
      int n = b.n;
      GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
      if (queries.length < 5 * n + 2) {
         int[] q = new int[5 * n + 2 + 256];
         System.arraycopy(queries, 0, q, 0, queries.length);
         for (int i = queries.length; i < q.length; i++) {
            q[i] = GL15.glGenQueries();
         }
         queries = q;
      }
      GL33.glBindSampler(0, 0);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glColorMask(false, false, false, false);
      GL11.glDepthMask(false);
      Prog p = censusProg;
      GL20.glUseProgram(p.id);
      GL20.glUniformMatrix4fv(p.uMvp, false, MAT);
      for (int mode = 0; mode < 5; mode++) {
         int qb = mode == 4 ? 4 * n + 2 : mode * n; // mode 4 (depth-only texels) after the two trim counts
         if (mode == 3) {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
         } else {
            GL11.glDisable(GL11.GL_DEPTH_TEST);
         }
         GL20.glUniform1i(p.uMode, mode);
         for (int i = 0; i < n; i++) {
            censusDraw(b, p, i);
            GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[qb + i]);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
         }
      }
      // the fragments the trimmed geometries rasterize (cells, rows), depth test off
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      for (int v = 0; v < 2; v++) {
         int key = v == 0 ? F_CELLS : F_ROWS;
         Prog tp = prog(key), fp = prog(0);
         GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, queries[4 * n + v]);
         for (int i = 0; i < n; i++) {
            int idx = b.index[i];
            boolean m = idx >= 0 && idx < MAX_IDX && maskOk[idx];
            Prog q = m ? tp : fp;
            GL20.glUseProgram(q.id);
            GL20.glUniformMatrix4fv(q.uMvp, false, MAT);
            q.mvpStamp = frameStamp;
            censusDraw(b, q, i);
            if (m) {
               GL20.glUniform2i(q.uMaskOrigin, atlasX(idx), atlasY(idx));
               GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 6, v == 0 ? GRID * GRID : GRID);
            } else {
               GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            }
         }
         GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
      }
      // the dual check of mdisc over every masked texture of this frame
      GL20.glUseProgram(p.id);
      GL20.glUniform1i(p.uMode, 5);
      if (lostQuery == 0) {
         lostQuery = GL15.glGenQueries();
      }
      if (blkQuery == 0) {
         blkQuery = GL15.glGenQueries();
      }
      int checked = 0;
      for (int mode = 5; mode <= 6; mode++) {
         GL20.glUniform1i(p.uMode, mode);
         GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, mode == 5 ? lostQuery : blkQuery);
         for (int i = 0; i < n; i++) {
            int idx = b.index[i];
            if (idx < 0 || idx >= MAX_IDX || !maskOk[idx]) {
               continue;
            }
            censusDraw(b, p, i);
            GL33.glBindSampler(0, samplers[b.filter[i]]);
            GL20.glUniform2i(p.uMaskOrigin, atlasX(idx), atlasY(idx));
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
            if (mode == 5) {
               checked++;
            }
         }
         GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
      }
      GL33.glBindSampler(0, 0);
      // layers per pixel, additive, at low resolution
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, censusFbo);
      GL11.glViewport(0, 0, CW, CH);
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glColorMask(true, true, true, true);
      GL11.glClearColor(0.0F, 0.0F, 0.0F, 0.0F);
      GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
      GL20.glUseProgram(p.id);
      GL20.glUniform1i(p.uMode, 0);
      for (int i = 0; i < n; i++) {
         censusDraw(b, p, i);
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
      }
      if (censusPixels == null) {
         censusPixels = ByteBuffer.allocateDirect(CW * CH * 16).order(ByteOrder.nativeOrder()).asFloatBuffer();
      }
      censusPixels.clear();
      GL11.glReadPixels(0, 0, CW, CH, GL11.GL_RGBA, GL11.GL_FLOAT, censusPixels);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, TextureFBO.lastID);
      GL11.glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
      // results
      long sumA = 0, sumN = 0, sumL = 0, sumV = 0, sumD = 0, fragHidden = 0, fragEmptyTex = 0, fragBlack = 0;
      int hidden = 0, emptyTex = 0, black = 0, onScreen = 0;
      for (int i = 0; i < n; i++) {
         long a = GL33.glGetQueryObjecti64(queries[i], GL15.GL_QUERY_RESULT);
         long ne = GL33.glGetQueryObjecti64(queries[n + i], GL15.GL_QUERY_RESULT);
         long li = GL33.glGetQueryObjecti64(queries[2 * n + i], GL15.GL_QUERY_RESULT);
         long vi = GL33.glGetQueryObjecti64(queries[3 * n + i], GL15.GL_QUERY_RESULT);
         sumD += GL33.glGetQueryObjecti64(queries[4 * n + 2 + i], GL15.GL_QUERY_RESULT);
         sumA += a;
         sumN += ne;
         sumL += li;
         sumV += vi;
         if (a > 0) {
            onScreen++;
         }
         if (a > 0 && ne == 0) {
            emptyTex++;
            fragEmptyTex += a;
         }
         if (ne > 0 && vi == 0) {
            hidden++;
            fragHidden += a;
         }
         if (ne > 0 && li == 0) {
            black++;
            fragBlack += a;
         }
      }
      long cells = GL33.glGetQueryObjecti64(queries[4 * n], GL15.GL_QUERY_RESULT);
      long rows = GL33.glGetQueryObjecti64(queries[4 * n + 1], GL15.GL_QUERY_RESULT);
      long lost = GL33.glGetQueryObjecti64(lostQuery, GL15.GL_QUERY_RESULT);
      long blkLost = GL33.glGetQueryObjecti64(blkQuery, GL15.GL_QUERY_RESULT);
      float maxT = 0, maxN = 0;
      double sT = 0, sN = 0, sO = 0, sB = 0, over = 0;
      long n2 = 0, n3 = 0, covered = 0;
      int px = CW * CH;
      for (int i = 0; i < px; i++) {
         float tt = censusPixels.get(i * 4), nn = censusPixels.get(i * 4 + 1), oo = censusPixels.get(i * 4 + 2), bb = censusPixels.get(i * 4 + 3);
         maxT = Math.max(maxT, tt);
         maxN = Math.max(maxN, nn);
         sT += tt;
         sN += nn;
         sO += oo;
         sB += bb;
         if (nn >= 2) {
            n2++;
         }
         if (nn >= 3) {
            n3++;
         }
         if (nn >= 1) {
            covered++;
            over += nn - 1;
         }
      }
      // the fog census after this frame's fog pass reads a copy (the batch goes back to the pool at render's end)
      if (fogNe.length < n) {
         fogNe = new long[n + 256];
         fogA = new long[n + 256];
         fogColor = new Texture[n + 256];
         fogDepth = new Texture[n + 256];
         fogRecs = new float[(n + 256) * REC];
      }
      for (int i = 0; i < n; i++) {
         fogA[i] = GL33.glGetQueryObjecti64(queries[i], GL15.GL_QUERY_RESULT);
         fogNe[i] = GL33.glGetQueryObjecti64(queries[n + i], GL15.GL_QUERY_RESULT);
         fogColor[i] = b.color[i];
         fogDepth[i] = b.depth[i];
      }
      System.arraycopy(b.recs, 0, fogRecs, 0, n * REC);
      for (int i = 0; i < 16; i++) {
         fogMat.put(i, MAT.get(i));
      }
      fogN = n;
      fogFrameNo = b.frameNo;
      fogPending = true;
      long screen = (long)viewport[2] * viewport[3];
      out("C " + System.currentTimeMillis() + " frame=" + b.frameNo + " textures=" + n + " onScreen=" + onScreen + " screenPx=" + screen + " fragAll=" + sumA + " fragNonEmpty=" + sumN
         + " fragLit=" + sumL + " fragVisible=" + sumV + " fragDepthOnly=" + sumD + " hiddenTex=" + hidden + " hiddenTexFrag=" + fragHidden + " emptyTex=" + emptyTex + " emptyTexFrag=" + fragEmptyTex
         + " blackTex=" + black + " blackTexFrag=" + fragBlack + " fragCells=" + cells + " fragRows=" + rows + " mdiscChecked=" + checked + " mdiscLost=" + lost + " blkLost=" + blkLost
         + String.format(java.util.Locale.ROOT, " | layers max=%.0f maxNonEmpty=%.0f mean=%.3f meanNonEmpty=%.3f meanOpaque=%.3f meanBlack=%.3f px2=%.4f px3=%.4f coveredPx=%.4f extraNonEmpty=%.3f",
            maxT, maxN, sT / px, sN / px, sO / px, sB / px, (double)n2 / px, (double)n3 / px, (double)covered / px, over / px));
   }

   // ---- fog census (technique 6c: does the game's fog hide a chunk texture completely?) ----
   private static long[] fogNe = new long[0], fogA = new long[0];
   private static Texture[] fogColor = new Texture[0], fogDepth = new Texture[0];
   private static float[] fogRecs = new float[0];
   private static final FloatBuffer fogMat = ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
   private static int fogN, fogFrameNo, uFogMap, uFogThr, uFogFar;
   private static boolean fogPending;
   private static Prog fogProg;
   private static int[] fogQ = new int[0];
   static final String FOG_CENSUS_FRAG = """
      #version 330
      uniform sampler2D DIFFUSE;
      uniform sampler2D DEPTH;
      uniform sampler2D FOG;
      uniform sampler2D FOGFAR;
      uniform vec4 fogMap; // fog texels per viewport px (x, y), viewport origin (x, y)
      uniform float thr;
      uniform int far; // 0: the least fog the pixel can get (near buffer, min of 4); 1: the most (far buffer, max of 4)
      in vec2 texCoord;
      layout(location = 0) out vec4 fragColor;
      void main() {
         ivec2 sz = textureSize(DIFFUSE, 0);
         ivec2 p = clamp(ivec2(texCoord * vec2(sz)), ivec2(0), sz - ivec2(1));
         if (texelFetch(DIFFUSE, p, 0) == vec4(0.0) && texelFetch(DEPTH, p, 0).r >= 1.0) {
            discard;
         }
         // the fog over this pixel: the least alpha of the four fog texels the composite can blend (near-depth buffer:
         // the far one only adds rows, so this is the least fog the pixel gets)
         vec2 f = (gl_FragCoord.xy - fogMap.zw) * fogMap.xy - 0.5;
         ivec2 fs = textureSize(FOG, 0);
         ivec2 i0 = clamp(ivec2(floor(f)), ivec2(0), fs - ivec2(1));
         ivec2 i1 = clamp(i0 + ivec2(1), ivec2(0), fs - ivec2(1));
         float a;
         if (far == 1) {
            a = max(max(texelFetch(FOGFAR, i0, 0).a, texelFetch(FOGFAR, ivec2(i1.x, i0.y), 0).a), max(texelFetch(FOGFAR, ivec2(i0.x, i1.y), 0).a, texelFetch(FOGFAR, i1, 0).a));
            a = max(a, max(max(texelFetch(FOG, i0, 0).a, texelFetch(FOG, ivec2(i1.x, i0.y), 0).a), max(texelFetch(FOG, ivec2(i0.x, i1.y), 0).a, texelFetch(FOG, i1, 0).a)));
         } else {
            a = min(min(texelFetch(FOG, i0, 0).a, texelFetch(FOG, ivec2(i1.x, i0.y), 0).a), min(texelFetch(FOG, ivec2(i0.x, i1.y), 0).a, texelFetch(FOG, i1, 0).a));
         }
         if (a >= thr) {
            discard; // under fog this opaque: the texel cannot show
         }
         fragColor = vec4(1.0);
      }
      """;

   /**
    * Render thread, FogPass.render after its composite (dev, census entry only): for the last census frame's textures, the
    * non-empty fragments under fog opaque to 1/255 and to 3/255, and the textures all of whose non-empty fragments are.
    * {@code fogTex} is the fog buffer (RGBA8, premultiplied, alpha = the fog's coverage), {@code fw x fh} its size.
    */
   public static void afterFog(int fogTex, int fogFarTex, int fw, int fh, int vx, int vy, int vw, int vh) {
      if (!fogPending) {
         return;
      }
      fogPending = false;
      if (failed || !inited || fogTex == 0) {
         return;
      }
      int n = fogN;
      int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
      int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
      int prevActive = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
      int[] prevTex = new int[5];
      for (int u = 0; u < 5; u++) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
         prevTex[u] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      int prevSampler = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
      boolean depthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST), blend = GL11.glIsEnabled(GL11.GL_BLEND);
      boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
      ByteBuffer cm = ByteBuffer.allocateDirect(16);
      GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, cm);
      try {
         if (fogProg == null) {
            fogProg = link("pzopt_cull_fogcensus", defined(VERT), FOG_CENSUS_FRAG);
            uFogMap = GL20.glGetUniformLocation(fogProg.id, "fogMap");
            uFogThr = GL20.glGetUniformLocation(fogProg.id, "thr");
            uFogFar = GL20.glGetUniformLocation(fogProg.id, "far");
            set1i(fogProg.id, "FOG", 3);
            set1i(fogProg.id, "FOGFAR", 4);
         }
         if (fogQ.length < 4 * n) {
            int[] q = new int[4 * n + 256];
            System.arraycopy(fogQ, 0, q, 0, fogQ.length);
            for (int i = fogQ.length; i < q.length; i++) {
               q[i] = GL15.glGenQueries();
            }
            fogQ = q;
         }
         Prog p = fogProg;
         GL20.glUseProgram(p.id);
         GL20.glUniformMatrix4fv(p.uMvp, false, fogMat);
         GL20.glUniform4f(uFogMap, (float)fw / vw, (float)fh / vh, vx, vy);
         GL30.glBindVertexArray(vao);
         GL33.glBindSampler(0, 0);
         GL33.glBindSampler(1, 0);
         GL33.glBindSampler(3, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE3);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, fogTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE4);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, fogFarTex != 0 ? fogFarTex : fogTex);
         GL33.glBindSampler(4, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glDisable(GL11.GL_DEPTH_TEST);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glColorMask(false, false, false, false);
         GL11.glDepthMask(false);
         for (int t = 0; t < 4; t++) {
            GL20.glUniform1f(uFogThr, (t & 1) == 0 ? 1.0F : 252.5F / 255.0F);
            GL20.glUniform1i(uFogFar, t >> 1);
            for (int i = 0; i < n; i++) {
               texIds.put(0, fogColor[i].getID()).put(1, fogDepth[i] == null ? 0 : fogDepth[i].getID());
               GL44.glBindTextures(0, texIds);
               int o = i * REC;
               GL20.glUniform4f(p.uRect, fogRecs[o], fogRecs[o + 1], fogRecs[o + 2], fogRecs[o + 3]);
               GL20.glUniform4f(p.uUv, fogRecs[o + 4], fogRecs[o + 5], fogRecs[o + 6], fogRecs[o + 7]);
               GL20.glUniform1f(p.uChunkDepth, fogRecs[o + 8]);
               GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, fogQ[t * n + i]);
               GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 6);
               GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
            }
         }
         long ne = 0, all = 0;
         long[] fogFrag = new long[4], tex = new long[4], texFrag = new long[4], texNe = new long[4];
         for (int i = 0; i < n; i++) {
            ne += fogNe[i];
            all += fogA[i];
            for (int t = 0; t < 4; t++) {
               long open = GL33.glGetQueryObjecti64(fogQ[t * n + i], GL15.GL_QUERY_RESULT);
               fogFrag[t] += fogNe[i] - open;
               if (fogNe[i] > 0 && open == 0) {
                  tex[t]++;
                  texFrag[t] += fogA[i];
                  texNe[t] += fogNe[i];
               }
            }
         }
         out("F " + System.currentTimeMillis() + " frame=" + fogFrameNo + " textures=" + n + " fogBuffer=" + fw + "x" + fh + " fragAll=" + all + " fragNonEmpty=" + ne
            + " fogged255Frag=" + fogFrag[0] + " fogged253Frag=" + fogFrag[1] + " fogTex255=" + tex[0] + " fogTex255Frag=" + texFrag[0] + " fogTex255NonEmpty=" + texNe[0]
            + " fogTex253=" + tex[1] + " fogTex253Frag=" + texFrag[1] + " fogTex253NonEmpty=" + texNe[1]
            + " | most fog (far buffer): fogged255Frag=" + fogFrag[2] + " fogged253Frag=" + fogFrag[3] + " fogTex255=" + tex[2] + " fogTex255Frag=" + texFrag[2]
            + " fogTex253=" + tex[3] + " fogTex253Frag=" + texFrag[3] + " fogTex253NonEmpty=" + texNe[3]);
      } catch (Throwable x) {
         Log.warn("cull: fog census failed: " + x);
      } finally {
         for (int u = 4; u >= 0; u--) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + u);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex[u]);
         }
         GL13.glActiveTexture(prevActive);
         GL33.glBindSampler(0, prevSampler);
         GL30.glBindVertexArray(prevVao);
         GL20.glUseProgram(prevProg);
         if (depthTest) {
            GL11.glEnable(GL11.GL_DEPTH_TEST);
         }
         if (blend) {
            GL11.glEnable(GL11.GL_BLEND);
         }
         GL11.glDepthMask(depthMask);
         GL11.glColorMask(cm.get(0) != 0, cm.get(1) != 0, cm.get(2) != 0, cm.get(3) != 0);
      }
   }

   // ---- bake census (techniques 2 + 3: sprites a bake draws that later sprites of the same bake cover completely) ----
   /** devCullBakeCensus: SpriteRenderer.buildDrawBuffer hands every TextureDraw here (render thread, submission order). */
   public static final boolean BAKE_CENSUS = Config.DEV_CULL_BAKE_CENSUS && Overrides.enabled();
   private static final int BK_MAX = 65536, BK_SIDE = 2048, BK_PER_SEC = 4;
   private static final float[] bkV = new float[BK_MAX * 16]; // x0..x3, y0..y3, u0..u3, v0..v3
   private static final int[] bkPage = new int[BK_MAX];
   private static final int[] bkAlpha = new int[BK_MAX]; // the least vertex colour alpha (0..255)
   private static int bkN, bkOther, bkNoTex, bkInWindow;
   private static boolean bkRec;
   private static long bkWindowMs;
   private static final long[] covN = new long[BK_SIDE * BK_SIDE / 64], covF = new long[BK_SIDE * BK_SIDE / 64];
   private static final java.util.LinkedHashMap<Integer, byte[]> bkPages = new java.util.LinkedHashMap<>(64, 0.75F, true);
   private static final java.util.HashMap<Integer, int[]> bkPageSize = new java.util.HashMap<>();
   private static long bkPageBytes;
   private static ByteBuffer bkRead;

   public static void bakeSprite(TextureDraw d) {
      try {
         switch (d.type) {
            case FBORenderChunkStart: {
               long now = System.currentTimeMillis();
               if (now - bkWindowMs >= 1000L) {
                  bkWindowMs = now;
                  bkInWindow = 0;
               }
               bkRec = bkInWindow < BK_PER_SEC;
               bkN = 0;
               bkOther = 0;
               bkNoTex = 0;
               break;
            }
            case FBORenderChunkEnd:
               if (bkRec) {
                  bkRec = false;
                  bkInWindow++;
                  bakeAnalyse();
               }
               break;
            case glDraw:
               if (!bkRec) {
                  break;
               }
               if (d.tex == null || d.tex.getTextureId() == null || d.tex.getTextureId().getID() <= 0 || bkN >= BK_MAX) {
                  bkNoTex++;
                  break;
               }
               int o = bkN * 16;
               bkV[o] = d.x0; bkV[o + 1] = d.x1; bkV[o + 2] = d.x2; bkV[o + 3] = d.x3;
               bkV[o + 4] = d.y0; bkV[o + 5] = d.y1; bkV[o + 6] = d.y2; bkV[o + 7] = d.y3;
               bkV[o + 8] = d.u0; bkV[o + 9] = d.u1; bkV[o + 10] = d.u2; bkV[o + 11] = d.u3;
               bkV[o + 12] = d.v0; bkV[o + 13] = d.v1; bkV[o + 14] = d.v2; bkV[o + 15] = d.v3;
               bkPage[bkN] = d.tex.getTextureId().getID();
               bkAlpha[bkN] = Math.min(Math.min(d.col0 >>> 24, d.col1 >>> 24), Math.min(d.col2 >>> 24, d.col3 >>> 24));
               bkN++;
               break;
            default:
               if (bkRec) {
                  bkOther++;
               }
         }
      } catch (Throwable t) {
         Log.warn("cull: bake census failed: " + t);
         bkRec = false;
      }
   }

   /** The page's alpha (level 0), read back once and kept (LRU, 512 MB). */
   private static byte[] pageAlpha(int id) {
      byte[] a = bkPages.get(id);
      if (a != null) {
         return a;
      }
      int w = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_WIDTH);
      int h = GL45.glGetTextureLevelParameteri(id, 0, GL11.GL_TEXTURE_HEIGHT);
      if (w <= 0 || h <= 0) {
         return null;
      }
      int bytes = w * h;
      if (bkRead == null || bkRead.capacity() < bytes) {
         bkRead = ByteBuffer.allocateDirect(bytes);
      }
      bkRead.clear().limit(bytes);
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
      int prevPack = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
      GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
      GL45.glGetTextureImage(id, 0, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE, bkRead);
      GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, prevPack);
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
      a = new byte[bytes];
      bkRead.get(0, a);
      while (bkPageBytes + bytes > 512L << 20 && !bkPages.isEmpty()) {
         Integer k = bkPages.keySet().iterator().next();
         bkPageBytes -= bkPages.remove(k).length;
      }
      bkPages.put(id, a);
      bkPageSize.put(id, new int[]{w, h});
      bkPageBytes += bytes;
      return a;
   }

   private static boolean cov(long[] c, int i) {
      return (c[i >>> 6] & 1L << (i & 63)) != 0L;
   }

   /**
    * One bake, painter's order (depth ignored, so an upper bound on what a skip may drop): walking the sprites from the last
    * to the first, a sprite is hidden when every destination pixel it would touch is already covered by an opaque pixel of
    * a later sprite. Two pixel tests: N = the nearest texel; F = the footprint the filter can read (the texels the pixel
    * spans, one more on every side), non-empty when any is, opaque when all are.
    */
   private static void bakeAnalyse() {
      long t0 = System.nanoTime();
      java.util.Arrays.fill(covN, 0L);
      java.util.Arrays.fill(covF, 0L);
      int n = bkN, nonAxis = 0, noPage = 0, hidN = 0, hidF = 0, empty = 0, covering = 0;
      long areaN = 0, areaF = 0, hidAreaN = 0, hidAreaF = 0, opaqueN = 0;
      String firstOdd = null;
      float bx0 = Float.MAX_VALUE, by0 = Float.MAX_VALUE, bx1 = -Float.MAX_VALUE, by1 = -Float.MAX_VALUE;
      for (int k = n - 1; k >= 0; k--) {
         int o = k * 16;
         float x0 = bkV[o], x1 = bkV[o + 1], x2 = bkV[o + 2], x3 = bkV[o + 3], y0 = bkV[o + 4], y1 = bkV[o + 5], y2 = bkV[o + 6], y3 = bkV[o + 7];
         bx0 = Math.min(bx0, Math.min(x0, x1));
         bx1 = Math.max(bx1, Math.max(x0, x1));
         by0 = Math.min(by0, Math.min(y0, y2));
         by1 = Math.max(by1, Math.max(y0, y2));
         // parallelograms (rectangles and the floor diamonds; x0 + x2 = x1 + x3, same in y), any orientation: position and
         // u, v affine in the quad's (s, t) = edge 0->1, edge 0->3. Others neither hide nor are hidden
         float ex1 = x1 - x0, ey1 = y1 - y0, ex2 = x3 - x0, ey2 = y3 - y0;
         float det = ex1 * ey2 - ey1 * ex2;
         if (Math.abs(x0 + x2 - x1 - x3) > 0.01F || Math.abs(y0 + y2 - y1 - y3) > 0.01F || Math.abs(det) < 1.0E-3F) {
            nonAxis++;
            if (firstOdd == null) {
               firstOdd = String.format(java.util.Locale.ROOT, "%.1f,%.1f/%.1f,%.1f/%.1f,%.1f/%.1f,%.1f", x0, y0, x1, y1, x2, y2, x3, y3);
            }
            continue;
         }
         byte[] a = pageAlpha(bkPage[k]);
         if (a == null) {
            noPage++;
            continue;
         }
         int[] wh = bkPageSize.get(bkPage[k]);
         int pw = wh[0], ph = wh[1];
         float xa = Math.min(Math.min(x0, x1), Math.min(x2, x3)), xb = Math.max(Math.max(x0, x1), Math.max(x2, x3));
         float ya = Math.min(Math.min(y0, y1), Math.min(y2, y3)), yb = Math.max(Math.max(y0, y1), Math.max(y2, y3));
         float uo = bkV[o + 8], vo = bkV[o + 12];
         float du1 = bkV[o + 9] - uo, dv1 = bkV[o + 13] - vo, du2 = bkV[o + 11] - uo, dv2 = bkV[o + 15] - vo;
         float sx = ey2 / det, sy = -ex2 / det, tx_ = -ey1 / det, ty_ = ex1 / det; // ds/dx, ds/dy, dt/dx, dt/dy
         float uxs = du1 * sx + du2 * tx_, uys = du1 * sy + du2 * ty_, vxs = dv1 * sx + dv2 * tx_, vys = dv1 * sy + dv2 * ty_;
         int ix0 = Math.max(0, (int)Math.floor(xa)), ix1 = Math.min(BK_SIDE, (int)Math.ceil(xb));
         int iy0 = Math.max(0, (int)Math.floor(ya)), iy1 = Math.min(BK_SIDE, (int)Math.ceil(yb));
         // the texels one destination pixel spans
         int fx = (int)Math.ceil((Math.abs(uxs) + Math.abs(uys)) * pw * 0.5F) + 1, fy = (int)Math.ceil((Math.abs(vxs) + Math.abs(vys)) * ph * 0.5F) + 1;
         boolean opaqueSprite = bkAlpha[k] >= 255;
         long sN = 0, sF = 0;
         boolean visN = false, visF = false, anyOpaque = false;
         for (int py = iy0; py < iy1; py++) {
            float cy = py + 0.5F;
            for (int px = ix0; px < ix1; px++) {
               float cx = px + 0.5F;
               float dx = cx - x0, dy = cy - y0;
               float qs = dx * sx + dy * sy, qt = dx * tx_ + dy * ty_;
               if (qs < 0.0F || qs >= 1.0F || qt < 0.0F || qt >= 1.0F) {
                  continue;
               }
               float tx = (uo + qs * du1 + qt * du2) * pw;
               float ty = (vo + qs * dv1 + qt * dv2) * ph;
               int nx = Math.min(pw - 1, Math.max(0, (int)Math.floor(tx)));
               int ny = Math.min(ph - 1, Math.max(0, (int)Math.floor(ty)));
               int fy0 = Math.max(0, ny - fy), fy1 = Math.min(ph - 1, ny + fy);
               int an = a[ny * pw + nx] & 255;
               int fx0 = Math.max(0, nx - fx), fx1 = Math.min(pw - 1, nx + fx);
               int mn = 255, mx = 0;
               for (int yy = fy0; yy <= fy1 && (mn == 255 || mx == 0); yy++) {
                  int row = yy * pw;
                  for (int xx = fx0; xx <= fx1; xx++) {
                     int v = a[row + xx] & 255;
                     mn = Math.min(mn, v);
                     mx = Math.max(mx, v);
                  }
               }
               int bit = py * BK_SIDE + px;
               if (an > 0) {
                  sN++;
                  if (!cov(covN, bit)) {
                     visN = true;
                  }
               }
               if (mx > 0) {
                  sF++;
                  if (!cov(covF, bit)) {
                     visF = true;
                  }
               }
               if (opaqueSprite && an == 255) {
                  covN[bit >>> 6] |= 1L << (bit & 63);
                  opaqueN++;
                  anyOpaque = true;
               }
               if (opaqueSprite && mn == 255) {
                  covF[bit >>> 6] |= 1L << (bit & 63);
               }
            }
         }
         areaN += sN;
         areaF += sF;
         if (anyOpaque) {
            covering++;
         }
         if (sF == 0) {
            empty++; // draws nothing at all
         } else {
            if (!visN) {
               hidN++;
               hidAreaN += sN;
            }
            if (!visF) {
               hidF++;
               hidAreaF += sF;
            }
         }
      }
      out(String.format(java.util.Locale.ROOT, "O %d sprites=%d other=%d noTex=%d nonAxis=%d noPage=%d empty=%d covering=%d hiddenN=%d hiddenF=%d areaN=%d areaF=%d"
            + " hiddenAreaN=%d hiddenAreaF=%d opaquePxN=%d bbox=%.0f,%.0f..%.0f,%.0f pages=%d pageMB=%d ms=%.1f odd=%s",
         System.currentTimeMillis(), n, bkOther, bkNoTex, nonAxis, noPage, empty, covering, hidN, hidF, areaN, areaF, hidAreaN, hidAreaF, opaqueN, bx0, by0, bx1, by1,
         bkPages.size(), bkPageBytes >> 20, (System.nanoTime() - t0) / 1e6, firstOdd));
   }

   // ---- logs ----
   private static java.io.BufferedWriter outFile;
   private static boolean outFailed;

   private static synchronized void out(String line) {
      if (outFailed) {
         return;
      }
      try {
         if (outFile == null) {
            String dir = zombie.ZomboidFileSystem.instance.getCacheDir();
            if (dir == null) {
               return;
            }
            outFile = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(dir, "pzopt-cull.out"), false), 1 << 16);
            outFile.write("# P epoch_ms entry (one line per presented frame) | C census | B bake census | O bake occlusion census (devCullBakeCensus) | F fog census | D picture difference | S per-entry totals\n");
         }
         outFile.write(line);
         outFile.write('\n');
      } catch (java.io.IOException | RuntimeException e) {
         outFailed = true;
      }
   }

   private static synchronized void flush() {
      if (outFile != null) {
         try {
            outFile.flush();
         } catch (java.io.IOException ignored) {
         }
      }
   }

   private static void log() {
      StringBuilder sb = new StringBuilder("cull:");
      Entry[] es = CYCLE != null ? CYCLE : new Entry[] {FIXED};
      for (Entry e : es) {
         int s = e.slot & 63;
         long f = Math.max(1L, rtFrames[s]);
         long gf = Math.max(1L, gtFrames[s]);
         sb.append(' ').append(e.name).append(" frames=").append(gtFrames[s]).append(" gt_us=").append(String.format(java.util.Locale.ROOT, "%.1f", gtNs[s] / 1000.0 / gf));
         if (rtFrames[s] > 0) {
            sb.append(" rt_us=").append(String.format(java.util.Locale.ROOT, "%.1f", rtNs[s] / 1000.0 / f)).append(" tex/f=").append(rtRecs[s] / f).append(" masked/f=").append(rtMasked[s] / f);
         }
         sb.append(';');
      }
      sb.append(" masks=").append(maskCount).append(" mask_us_each=").append(maskCount == 0 ? 0 : maskNs / 1000L / maskCount);
      Log.info(sb.toString());
      out("S " + System.currentTimeMillis() + " " + sb);
      flush();
   }

   // ---- the picture check and the per-frame entry log (render thread, before the swap) ----
   private static final boolean DIFF = !Config.DEV_CULL_DIFF.isEmpty();
   private static int dx = -1, dy, dw, dh;
   private static ByteBuffer ref, shot;
   private static boolean haveRef;
   private static final long[] dFrames = new long[64], dPixels = new long[64], dMaxPixels = new long[64], dMaxDelta = new long[64], dOver2 = new long[64];
   private static long swaps, lastDiffLogNs;

   /** Render thread, Display.swapBuffers before the swap: which entry this presented frame was drawn with. */
   public static void beforeSwap() {
      CompositeMesh.beforeSwap(); // devMeshDiff
      int lm = lateMode;
      if (lm >= 0) { // compositeMaskLate: this frame's bakes get their masks now, for the next frame's composite
         lateMode = -1;
         String sec = MASK_CYCLE != null ? "cullmask." + MASK_MODES[lm] : "cullmask";
         GpuSections.markNow(sec, false);
         runMasks((lm & 1) != 0);
         GpuSections.markNow(sec, true);
      }
      if (!ON || rtEntry == null || zombie.iso.IsoWorld.instance == null || zombie.iso.IsoWorld.instance.currentCell == null) {
         return;
      }
      Entry e = rtEntry;
      if (CYCLE != null && Config.INSTRUMENT) {
         out("P " + System.currentTimeMillis() + " " + e.name);
         if ((++swaps & 1023L) == 0L) {
            flush();
         }
      }
      if (!DIFF || CYCLE == null) {
         return;
      }
      try {
         diff(e);
      } catch (Throwable t) {
         Log.warn("cull: picture check failed: " + t);
         rtEntry = null;
      }
   }

   private static void diff(Entry e) {
      int sw = org.lwjglx.opengl.Display.getWidth(), sh = org.lwjglx.opengl.Display.getHeight();
      if (dx < 0) {
         String[] c = Config.DEV_CULL_DIFF.split(":");
         dx = Math.max(0, Math.min(Integer.parseInt(c[0].trim()), sw - 16));
         dy = Math.max(0, Math.min(Integer.parseInt(c[1].trim()), sh - 16));
         dw = Math.min(Integer.parseInt(c[2].trim()), sw - dx);
         dh = Math.min(Integer.parseInt(c[3].trim()), sh - dy);
         ref = ByteBuffer.allocateDirect(dw * dh * 4);
         shot = ByteBuffer.allocateDirect(dw * dh * 4);
      }
      int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
      GL11.glReadBuffer(GL11.GL_BACK);
      GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
      shot.clear();
      GL11.glReadPixels(dx, sh - dy - dh, dw, dh, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, shot);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
      int s = e.slot & 63;
      if (haveRef) {
         // against the last frame of the cycle's first entry (for that entry itself: against its own previous frame, the
         // scene's own change between two frames)
         long px = 0, over2 = 0;
         int max = 0;
         int n = dw * dh * 4;
         for (int i = 0; i < n; i += 4) {
            int d = Math.max(Math.abs((ref.get(i) & 255) - (shot.get(i) & 255)),
               Math.max(Math.abs((ref.get(i + 1) & 255) - (shot.get(i + 1) & 255)), Math.abs((ref.get(i + 2) & 255) - (shot.get(i + 2) & 255))));
            if (d != 0) {
               px++;
               if (d > 2) {
                  over2++;
               }
               if (d > max) {
                  max = d;
               }
            }
         }
         dFrames[s]++;
         dPixels[s] += px;
         dOver2[s] += over2;
         dMaxPixels[s] = Math.max(dMaxPixels[s], px);
         dMaxDelta[s] = Math.max(dMaxDelta[s], max);
      }
      if (e.slot == 0) {
         ByteBuffer t = ref;
         ref = shot;
         shot = t;
         haveRef = true;
      }
      long now = System.nanoTime();
      if (now - lastDiffLogNs > 5_000_000_000L) {
         if (lastDiffLogNs != 0L) {
            StringBuilder sb = new StringBuilder("cull picture check (" + dw + "x" + dh + " px at " + dx + "," + dy + ", against the last " + CYCLE[0].name + " frame):");
            for (Entry x : CYCLE) {
               int k = x.slot & 63;
               long f = Math.max(1L, dFrames[k]);
               sb.append(' ').append(x.name).append(" frames=").append(dFrames[k]).append(" px/frame=").append(String.format(java.util.Locale.ROOT, "%.1f", (double)dPixels[k] / f))
                  .append(" over2/frame=").append(String.format(java.util.Locale.ROOT, "%.1f", (double)dOver2[k] / f)).append(" maxPx=").append(dMaxPixels[k]).append(" maxDelta=")
                  .append(dMaxDelta[k]).append(';');
            }
            Log.info(sb.toString());
            out("D " + System.currentTimeMillis() + " " + sb);
            flush();
            // per window (the route's walk-in does not stay in the totals of the hold)
            java.util.Arrays.fill(dFrames, 0L);
            java.util.Arrays.fill(dPixels, 0L);
            java.util.Arrays.fill(dOver2, 0L);
            java.util.Arrays.fill(dMaxPixels, 0L);
            java.util.Arrays.fill(dMaxDelta, 0L);
         }
         lastDiffLogNs = now;
      }
   }
}
