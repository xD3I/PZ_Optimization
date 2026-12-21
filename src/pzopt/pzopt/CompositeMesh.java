package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;

/**
 * The chunk composite drawn over the texels that hold something (2026-12-21, the GPU composite pass, worktree
 * {@code gpu-composite}). Every chunk-level texture has a 32 x 32 cell coverage mask ({@link Cull}'s atlas, R = a texel within
 * the composite filter's reach of the cell is not a no-op). When a texture's mask is made, a compute pass merges its
 * non-empty cells into a few rectangles (binary greedy meshing on 32-bit cell rows, as {@link GreedyMesher} does for the
 * god-ray grid), kept per pool slot on the GPU. The composite ({@link GlModern}'s multi-draw path, variants {@code mesh*})
 * then draws each texture as instances of its rectangles instead of one full quad: the empty ~75 % of the stock fragments
 * (corners of the ground diamond, the empty sky above an upper-level texture) is never rasterised.
 *
 * <p>Two covers are made per mask: set 0 "rows" (each row's runs, merged downwards only with identical runs: wide strips,
 * few thin slivers), set 1 "greedy" (each run extended downwards while the rows below contain it: the fewest rectangles,
 * but tall thin columns on a diamond). A texture whose cover needs more than {@link #CAP} rectangles, or that has no mask,
 * draws its full quad (the stock geometry).
 *
 * <p>A rectangle's corners are the texture's cell boundaries mapped to the screen through the record's rectangle with the
 * stock quad's own corners kept bit for bit at t = 0 / 1; neighbours share bit-identical axis-aligned edges, so every pixel
 * the stock quad covers in a non-empty cell is shaded exactly once. The texture coordinate at a corner is the cell
 * boundary itself, so inside a rectangle it differs from the full quad's interpolation by float rounding only.
 */
public final class CompositeMesh {
   private CompositeMesh() {
   }

   static final int GRID = Cull.GRID; // 32 cells a side
   static final int CAP = 128; // rectangles a texture, per set
   static final int SETS = 3; // rows, greedy, bbox
   static final int MAX_IDX = Cull.MAX_IDX;
   static final int CMD_SLOTS = 8;
   static final int MAX_RECS = 4096;

   private static boolean failed, inited;
   private static int meshProg, cmdProg, uMeshCount, uCmdN, uCmdSet;
   private static int rectBuf, countBuf, idxBuf, cmdBuf, statBuf, statReadBuf;
   private static IntBuffer idxStage, statMap;
   private static int cmdSlot;
   private static long meshed, meshCalls, lastStatNs;
   private static boolean statPending;

   static final String MESH_CS = """
      #version 430
      layout(local_size_x = 32) in;
      uniform sampler2D MASK;
      uniform int count;
      layout(std430, binding = 0) readonly buffer PzoptMeshIdx { int idx[]; };
      layout(std430, binding = 1) writeonly buffer PzoptMeshRects { uint rects[]; };
      layout(std430, binding = 2) writeonly buffer PzoptMeshCounts { uint counts[]; };
      layout(std430, binding = 3) buffer PzoptMeshStats { uint stats[]; };
      const int GRID = 32;
      const int ATLAS_SIDE = 64;
      const int CAP = 128;
      const int MAX_IDX = 4096;
      shared uint rows[32];
      uint runMask(int x0, int len) {
         return len >= 32 ? 0xFFFFFFFFu : (((1u << uint(len)) - 1u) << uint(x0));
      }
      // the row holds exactly this run (the bits beside it are empty)
      bool sameRun(uint row, uint m, int x0, int len) {
         if ((row & m) != m) return false;
         if (x0 > 0 && ((row >> uint(x0 - 1)) & 1u) != 0u) return false;
         if (x0 + len < 32 && ((row >> uint(x0 + len)) & 1u) != 0u) return false;
         return true;
      }
      void main() {
         int w = int(gl_WorkGroupID.x);
         if (w >= count) return;
         int id = idx[w];
         ivec2 org = ivec2((id % ATLAS_SIDE) * GRID, (id / ATLAS_SIDE) * GRID);
         int y = int(gl_LocalInvocationID.x);
         uint b = 0u;
         for (int x = 0; x < GRID; x++) {
            if (texelFetch(MASK, org + ivec2(x, y), 0).r > 0.0) b |= 1u << uint(x);
         }
         rows[y] = b;
         barrier();
         if (y != 0) return;
         uint cells = 0u;
         for (int r = 0; r < GRID; r++) cells += uint(bitCount(rows[r]));
         // set 0: rows, merged downwards with identical runs only
         uint n = 0u;
         uint base = uint(id) * uint(CAP);
         for (int r = 0; r < GRID && n <= uint(CAP); r++) {
            uint bits = rows[r];
            while (bits != 0u) {
               int x0 = findLSB(bits);
               uint inv = ~(bits >> uint(x0));
               int len = inv == 0u ? 32 - x0 : findLSB(inv);
               uint m = runMask(x0, len);
               bits &= ~m;
               if (r > 0 && sameRun(rows[r - 1], m, x0, len)) continue;
               int h = 1;
               while (r + h < GRID && sameRun(rows[r + h], m, x0, len)) h++;
               if (n < uint(CAP)) rects[base + n] = uint(x0) | (uint(r) << 8) | (uint(len) << 16) | (uint(h) << 24);
               n++;
            }
         }
         counts[id] = n;
         uint n0 = n;
         // set 1: greedy (runs extended downwards while the rows below contain them)
         uint g[32];
         for (int r = 0; r < GRID; r++) g[r] = rows[r];
         n = 0u;
         base = uint(MAX_IDX + id) * uint(CAP);
         for (int r = 0; r < GRID && n <= uint(CAP); r++) {
            while (g[r] != 0u) {
               int x0 = findLSB(g[r]);
               uint inv = ~(g[r] >> uint(x0));
               int len = inv == 0u ? 32 - x0 : findLSB(inv);
               uint m = runMask(x0, len);
               int h = 1;
               while (r + h < GRID && (g[r + h] & m) == m) {
                  g[r + h] &= ~m;
                  h++;
               }
               g[r] &= ~m;
               if (n < uint(CAP)) rects[base + n] = uint(x0) | (uint(r) << 8) | (uint(len) << 16) | (uint(h) << 24);
               n++;
            }
         }
         counts[MAX_IDX + id] = n;
         // set 2: the bounding box of the non-empty cells (one rectangle; with the mask discard inside)
         int bx0 = 32, by0 = 32, bx1 = -1, by1 = -1;
         for (int r = 0; r < GRID; r++) {
            if (rows[r] != 0u) {
               by0 = min(by0, r);
               by1 = r;
               bx0 = min(bx0, findLSB(rows[r]));
               bx1 = max(bx1, findMSB(rows[r]));
            }
         }
         base = uint(2 * MAX_IDX + id) * uint(CAP);
         if (by1 >= 0) {
            rects[base] = uint(bx0) | (uint(by0) << 8) | (uint(bx1 - bx0 + 1) << 16) | (uint(by1 - by0 + 1) << 24);
            counts[2 * MAX_IDX + id] = 1u;
         } else {
            counts[2 * MAX_IDX + id] = 0u;
         }
         atomicAdd(stats[0], 1u);
         atomicAdd(stats[1], cells);
         atomicAdd(stats[2], n0);
         atomicAdd(stats[3], n);
         if (n0 > uint(CAP)) atomicAdd(stats[4], 1u);
         if (n > uint(CAP)) atomicAdd(stats[5], 1u);
         if (cells == 0u) atomicAdd(stats[6], 1u);
      }
      """;

   static final String CMD_CS = """
      #version 430
      layout(local_size_x = 64) in;
      struct Rec { vec4 rect; vec4 uv; vec4 misc; };
      layout(std430, binding = 7) readonly buffer PzoptChunkRecs { Rec recs[]; };
      layout(std430, binding = 2) readonly buffer PzoptMeshCounts { uint counts[]; };
      layout(std430, binding = 3) writeonly buffer PzoptMeshCmds { uvec4 cmds[]; };
      uniform int n;
      uniform int set;
      const uint CAP = 128u;
      void main() {
         int i = int(gl_GlobalInvocationID.x);
         if (i >= n) return;
         int id = int(recs[i].misc.w);
         uint c = 1u;
         if (id >= 0) {
            c = counts[set * 4096 + id];
            if (c > CAP) c = 1u;
         }
         cmds[i] = uvec4(6u, c, 0u, 0u);
      }
      """;

   /** GLSL for the composite's vertex shader: the rectangle of instance gl_InstanceID of record r (see {@link GlModern}). */
   static final String VERT_FN = ""
      + "layout(std430, binding = 5) readonly buffer PzoptMeshRects { uint mrects[]; };\n"
      + "layout(std430, binding = 4) readonly buffer PzoptMeshCounts { uint mcounts[]; };\n"
      + "uniform int meshSet;\n"
      + "float meshAxis(float tc, float u0, float u1, float p0, float p1, out float tcOut) {\n"
      + "   float t = clamp((tc - u0) / (u1 - u0), 0.0, 1.0);\n"
      + "   if (tc == u0 || t <= 0.0) { tcOut = u0; return p0; }\n" // the stock quad's own corner, bit for bit
      + "   if (tc == u1 || t >= 1.0) { tcOut = u1; return p1; }\n"
      + "   tcOut = tc;\n"
      + "   return p0 + t * (p1 - p0);\n"
      + "}\n"
      + "uint meshRect(int id) {\n"
      + "   if (id < 0) return 0x20200000u;\n" // no mask: the full quad
      + "   uint c = mcounts[meshSet * 4096 + id];\n"
      + "   if (c > 128u) return 0x20200000u;\n"
      + "   return mrects[uint(meshSet * 4096 + id) * 128u + uint(gl_InstanceID)];\n"
      + "}\n";

   /** Render thread: GL objects once (the caller checked GL 4.5). */
   private static boolean init() {
      if (failed) {
         return false;
      }
      if (inited) {
         return true;
      }
      try {
         meshProg = compute("pzopt_meshComposite", MESH_CS);
         cmdProg = compute("pzopt_meshCmds", CMD_CS);
         uMeshCount = GL20.glGetUniformLocation(meshProg, "count");
         GL20.glUseProgram(meshProg);
         GL20.glUniform1i(GL20.glGetUniformLocation(meshProg, "MASK"), 0);
         uCmdN = GL20.glGetUniformLocation(cmdProg, "n");
         uCmdSet = GL20.glGetUniformLocation(cmdProg, "set");
         GL20.glUseProgram(0);
         rectBuf = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(rectBuf, (long)SETS * MAX_IDX * CAP * 4L, 0);
         countBuf = GL45.glCreateBuffers();
         IntBuffer full = ByteBuffer.allocateDirect(SETS * MAX_IDX * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         for (int i = 0; i < SETS * MAX_IDX; i++) {
            full.put(CAP + 1); // no cover yet: the full quad
         }
         full.flip();
         GL45.glNamedBufferStorage(countBuf, full, 0);
         idxBuf = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(idxBuf, MAX_IDX * 4L, GL44.GL_DYNAMIC_STORAGE_BIT);
         idxStage = ByteBuffer.allocateDirect(MAX_IDX * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
         cmdBuf = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(cmdBuf, (long)CMD_SLOTS * MAX_RECS * 16L, 0);
         statBuf = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(statBuf, 64L, GL44.GL_DYNAMIC_STORAGE_BIT);
         GL45.glClearNamedBufferData(statBuf, GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL15.GL_UNSIGNED_INT, (IntBuffer)null);
         statReadBuf = GL45.glCreateBuffers();
         int mflags = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL45.glNamedBufferStorage(statReadBuf, 64L, mflags);
         statMap = GL45.glMapNamedBufferRange(statReadBuf, 0L, 64L, mflags).order(ByteOrder.nativeOrder()).asIntBuffer();
         inited = true;
         Log.info("composite mesh: ready (" + GRID + " x " + GRID + " cells, " + CAP + " rectangles a texture per set, sets rows / greedy)");
         return true;
      } catch (Throwable t) {
         failed = true;
         Log.warn("composite mesh: off for the session: " + t);
         return false;
      }
   }

   static int compute(String name, String src) { // also pzopt.Cull's compute masks
      int sh = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
      GL20.glShaderSource(sh, src);
      GL20.glCompileShader(sh);
      if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) {
         String log = GL20.glGetShaderInfoLog(sh);
         GL20.glDeleteShader(sh);
         throw new IllegalStateException(name + ": " + log);
      }
      int p = GL20.glCreateProgram();
      GL20.glAttachShader(p, sh);
      GL20.glLinkProgram(p);
      GL20.glDeleteShader(sh);
      if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
         String log = GL20.glGetProgramInfoLog(p);
         GL20.glDeleteProgram(p);
         throw new IllegalStateException(name + ": " + log);
      }
      return p;
   }

   /** The covers are wanted (some composite variant draws them). */
   public static boolean wanted() {
      return GlModern.meshWanted();
   }

   /**
    * Render thread, {@link Cull}'s mask pass, after the masks of {@code n} pool slots were written into {@code atlasTex}: their
    * covers. Leaves the program / buffer bindings to the caller's epilogue (which resets the program and VAO).
    */
   static void mesh(int[] idx, int n, int atlasTex) {
      if (n <= 0 || !init()) {
         return;
      }
      try {
         idxStage.clear();
         idxStage.put(idx, 0, n).flip();
         GL45.glNamedBufferSubData(idxBuf, 0L, idxStage);
         GL42.glMemoryBarrier(GL42.GL_FRAMEBUFFER_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
         GL20.glUseProgram(meshProg);
         GL20.glUniform1i(uMeshCount, n);
         GL45.glBindTextureUnit(0, atlasTex);
         org.lwjgl.opengl.GL33.glBindSampler(0, 0);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, idxBuf);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, rectBuf);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, countBuf);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, statBuf);
         GL43.glDispatchCompute(n, 1, 1);
         GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         for (int b = 0; b < 4; b++) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, b, 0);
         }
         GL45.glBindTextureUnit(0, 0);
         meshed += n;
         meshCalls++;
         stats();
      } catch (Throwable t) {
         failed = true;
         Log.warn("composite mesh: off for the session: " + t);
      }
   }

   /** Render thread: the covers can be drawn (made once at least, nothing failed). */
   static boolean ready() {
      return inited && !failed;
   }

   /**
    * Render thread, {@link GlModern}'s mesh variants: one indirect command per record (count 6, instances = the rectangles of
    * the record's texture in {@code set}), written on the GPU from the records bound at SSBO binding 7. Binds the indirect
    * buffer and the cover buffers (bindings 4, 5) for the draws; returns the byte offset of command 0.
    */
   static long commands(int n, int set) {
      long off = (long)cmdSlot * MAX_RECS * 16L;
      cmdSlot = (cmdSlot + 1) % CMD_SLOTS;
      GL20.glUseProgram(cmdProg);
      GL20.glUniform1i(uCmdN, n);
      GL20.glUniform1i(uCmdSet, set);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, countBuf);
      GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 3, cmdBuf, off, (long)n * 16L);
      GL43.glDispatchCompute((n + 63) / 64, 1, 1);
      GL42.glMemoryBarrier(GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, 0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
      GL15.glBindBuffer(org.lwjgl.opengl.GL40.GL_DRAW_INDIRECT_BUFFER, cmdBuf);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, countBuf);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 5, rectBuf);
      return off;
   }

   /** Render thread: unbinds what {@link #commands} bound for the draws. */
   static void afterDraws() {
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, 0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 5, 0);
   }

   /** Instrumented runs: the covers' totals every 10 s (copied into a mapped buffer one period before they are read). */
   private static void stats() {
      if (!Config.INSTRUMENT) {
         return;
      }
      long now = System.nanoTime();
      if (now - lastStatNs < 10_000_000_000L) {
         return;
      }
      lastStatNs = now;
      if (statPending) {
         int tex = statMap.get(0);
         long cells = statMap.get(1) & 0xFFFFFFFFL;
         long rows = statMap.get(2) & 0xFFFFFFFFL;
         long greedy = statMap.get(3) & 0xFFFFFFFFL;
         Log.info("composite mesh: textures=" + tex + " cells/texture=" + (tex == 0 ? 0 : cells / tex) + " of " + GRID * GRID + " rects/texture rows="
            + (tex == 0 ? "0" : String.format("%.1f", rows / (double)tex)) + " greedy=" + (tex == 0 ? "0" : String.format("%.1f", greedy / (double)tex))
            + " overflow rows=" + statMap.get(4) + " greedy=" + statMap.get(5) + " empty=" + statMap.get(6) + " (since start; dispatches " + meshCalls + ", slots " + meshed + ")");
      }
      GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
      GL45.glCopyNamedBufferSubData(statBuf, statReadBuf, 0L, 0L, 64L);
      statPending = true;
   }

   // ---- devMeshDiff: the presented crop of every cycle variant against the last "stock" frame (still scenes) ----
   private static volatile String rtVariant;
   private static final java.util.ArrayList<VFlag> vflagPool = new java.util.ArrayList<>();

   private static final class VFlag extends zombie.core.textures.TextureDraw.GenericDrawer {
      String name;

      @Override
      public void render() {
         rtVariant = this.name;
      }

      @Override
      public void postRender() {
         synchronized (vflagPool) {
            vflagPool.add(this);
         }
      }
   }

   /** Game thread (GlModern.frameMarker): this frame's composite variant, for the render thread's picture check. */
   static void queueVariant(String name) {
      VFlag f;
      synchronized (vflagPool) {
         f = vflagPool.isEmpty() ? new VFlag() : vflagPool.remove(vflagPool.size() - 1);
      }
      f.name = name;
      zombie.core.SpriteRenderer.instance.drawGeneric(f);
   }

   private static int dx = -1, dy, dw, dh;
   private static ByteBuffer ref, shot;
   private static boolean haveRef;
   private static String refVariant;
   private static final java.util.LinkedHashMap<String, long[]> dstat = new java.util.LinkedHashMap<>(); // frames, px, over2, over8, maxPx, maxDelta
   private static long lastDiffNs;

   /** Render thread, before the swap (via Cull.beforeSwap): the picture check of devMeshDiff. */
   static void beforeSwap() {
      String v = rtVariant;
      if (Config.DEV_MESH_DIFF.isEmpty() || v == null || zombie.iso.IsoWorld.instance == null || zombie.iso.IsoWorld.instance.currentCell == null) {
         return;
      }
      try {
         int sw = org.lwjglx.opengl.Display.getWidth(), sh = org.lwjglx.opengl.Display.getHeight();
         if (dx < 0) {
            String[] c = Config.DEV_MESH_DIFF.split(":");
            dx = Math.max(0, Math.min(Integer.parseInt(c[0].trim()), sw - 16));
            dy = Math.max(0, Math.min(Integer.parseInt(c[1].trim()), sh - 16));
            dw = Math.min(Integer.parseInt(c[2].trim()), sw - dx);
            dh = Math.min(Integer.parseInt(c[3].trim()), sh - dy);
            ref = ByteBuffer.allocateDirect(dw * dh * 4);
            shot = ByteBuffer.allocateDirect(dw * dh * 4);
         }
         int prevRead = org.lwjgl.opengl.GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
         GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
         org.lwjgl.opengl.GL11.glReadBuffer(org.lwjgl.opengl.GL11.GL_BACK);
         org.lwjgl.opengl.GL11.glPixelStorei(org.lwjgl.opengl.GL11.GL_PACK_ALIGNMENT, 4);
         shot.clear();
         org.lwjgl.opengl.GL11.glReadPixels(dx, sh - dy - dh, dw, dh, org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, shot);
         GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
         if (haveRef) {
            long px = 0, over2 = 0, over8 = 0;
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
                  if (d > 8) {
                     over8++;
                  }
                  if (d > max) {
                     max = d;
                  }
               }
            }
            long[] st = dstat.computeIfAbsent(refVariant + ">" + v, k -> new long[6]); // the pair (previous frame's variant > this one's): a still scene's drift is one frame
            st[0]++;
            st[1] += px;
            st[2] += over2;
            st[3] += over8;
            st[4] = Math.max(st[4], px);
            st[5] = Math.max(st[5], max);
         }
         { // the reference: the previous presented frame (stock > X pairs are X against stock one frame apart)
            ByteBuffer t = ref;
            ref = shot;
            shot = t;
            haveRef = true;
            refVariant = v;
         }
         long now = System.nanoTime();
         if (now - lastDiffNs > 5_000_000_000L) {
            if (lastDiffNs != 0L) {
               StringBuilder sb = new StringBuilder("composite mesh picture check (" + dw + "x" + dh + " px at " + dx + "," + dy + ", each frame against the previous one, by variant pair):");
               for (java.util.Map.Entry<String, long[]> e : dstat.entrySet()) {
                  long[] st = e.getValue();
                  long f = Math.max(1L, st[0]);
                  sb.append(' ').append(e.getKey()).append(" frames=").append(st[0]).append(" px/frame=").append(String.format(java.util.Locale.ROOT, "%.1f", (double)st[1] / f))
                     .append(" over2/frame=").append(String.format(java.util.Locale.ROOT, "%.1f", (double)st[2] / f)).append(" over8/frame=")
                     .append(String.format(java.util.Locale.ROOT, "%.1f", (double)st[3] / f)).append(" maxPx=").append(st[4]).append(" maxDelta=").append(st[5]).append(';');
               }
               Log.info(sb.toString());
               dstat.clear();
            }
            lastDiffNs = now;
         }
      } catch (Throwable t) {
         Log.warn("composite mesh: picture check failed: " + t);
         rtVariant = null;
      }
   }
}
