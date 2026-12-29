package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.system.MemoryUtil;
import zombie.iso.worldgen.WorldGenSimplexGenerator;

/**
 * genNoiseGpu (mc-gen, C2ME OpenCL's idea on the API the mod already uses): the biome noise of first-visit generation
 * blocks evaluated by a GL 4.3 compute shader in fp64, ahead of the World Streamer.
 *
 * The game thread asks for the 16x16 generation block of every chunk it hands to the streamer ({@link #request},
 * WorldStreamer.addJob). Once a frame after the swap the render thread polls the batches in flight (a fence each; the
 * results land in a persistent, coherent, mapped buffer) and dispatches up to {@link #BATCH} new blocks: per square
 * the six BiomeNoise layers and the raw selector noise, SimplexNoise.noise(x, y, z) written out in GLSL with every
 * double declared {@code precise} (no fused multiply-add, no reassociation) and the stock constants passed as doubles
 * from Java (no literal parsing). The input division by the generator's scale (128 and 16, powers of two) is the exact
 * multiplication by its reciprocal; a non-power-of-two scale switches the GPU path off. When the streamer's memo
 * (pzopt.GenNoise) starts a block it takes the GPU result if it is ready; otherwise the CPU computes as before.
 * genNoiseAheadCpu (T6) feeds the same map from one background CPU thread instead (the generator's own calls).
 * devGenGpuCheck compares every GPU value with the CPU one (bit-exact, max abs difference); the GPU values are used
 * either way, so devGenCheck's square compare shows any tile a difference changes.
 */
public final class GenGpu {
   private GenGpu() {
   }

   public static final int BATCH = 64;
   private static final int SLOTS = 4;
   private static final int PER_BLOCK = 256 * 7;

   public static boolean on() {
      return (Config.GEN_NOISE_GPU || Config.GEN_NOISE_AHEAD_CPU) && Config.GEN_NOISE_MEMO && Overrides.enabled();
   }

   /** genNoiseAheadCpu (T6): the same requests computed by one background CPU thread instead of the GPU. */
   public static boolean aheadCpu() {
      return Config.GEN_NOISE_AHEAD_CPU && !Config.GEN_NOISE_GPU && Config.GEN_NOISE_MEMO && Overrides.enabled();
   }

   private static volatile Thread aheadThread;
   public static volatile long aheadNs;

   private static synchronized void startAhead() {
      if (aheadThread != null) {
         return;
      }
      Thread t = new Thread(GenGpu::aheadLoop, "pzopt-gen-ahead");
      t.setDaemon(true);
      t.setPriority(Thread.MIN_PRIORITY);
      aheadThread = t;
      t.start();
   }

   /** T6: block values on a background thread with the generator's own methods (exact), into the same ready map. */
   private static void aheadLoop() {
      while (true) {
         long[] r = requests.poll();
         if (r == null) {
            java.util.concurrent.locks.LockSupport.parkNanos(2_000_000L);
            continue;
         }
         WorldGenSimplexGenerator gen = paramsOwner;
         if (gen == null) {
            continue;
         }
         long t0 = System.nanoTime();
         double[] v = new double[PER_BLOCK];
         int bx = (int)r[1];
         int by = (int)r[2];
         for (int sq = 0; sq < 256; sq++) {
            int x = bx + (sq & 15);
            int y = by + (sq >> 4);
            zombie.iso.worldgen.biomes.BiomeNoise n = gen.noise(x, y);
            int o = sq * 7;
            v[o] = n.landscape();
            v[o + 1] = n.plant();
            v[o + 2] = n.bush();
            v[o + 3] = n.temperature();
            v[o + 4] = n.hygrometry();
            v[o + 5] = n.ore();
            v[o + 6] = gen.selector(x, y);
         }
         long now = System.nanoTime();
         aheadNs += now - t0;
         ready.put(r[0], v);
         nReady++;
         nDispatched++;
         long[] t = requested.get(r[0]);
         if (t != null) {
            long lat = now - t[0];
            latSumNs += lat;
            if (lat > latMaxNs) {
               latMaxNs = lat;
            }
         }
         if (ready.size() > 4096) {
            nDropped += ready.size();
            ready.clear();
         }
      }
   }

   private static final ConcurrentLinkedQueue<long[]> requests = new ConcurrentLinkedQueue<>();
   private static final ConcurrentHashMap<Long, long[]> requested = new ConcurrentHashMap<>(); // key -> {request ns}
   private static final ConcurrentHashMap<Long, double[]> ready = new ConcurrentHashMap<>();
   private static volatile double[] params; // 7 generators x {offsetX, offsetY, depth, 1/scale}, then F3, G3, 2*G3 (as stock folds it), 0.6
   private static volatile WorldGenSimplexGenerator paramsOwner;
   private static int paramsUploaded = -1;
   private static volatile int paramsVersion;

   // stats
   public static volatile long nRequested, nDispatched, nReady, nServed, nNotReady, nNotRequested, nDropped;
   public static volatile long latSumNs, latMaxNs, renderNs, renderMaxNs, gpuNs, batches;
   public static volatile long chkValues, chkDiffValues, chkDiffSquares;
   public static volatile double chkMaxAbs;
   public static volatile String error;

   /** Game thread (WorldStreamer.addJob): ask for the generation block of chunk (wx, wy). */
   public static void request(int wx, int wy) {
      if (!on()) {
         return;
      }
      if (params == null || paramsOwner != currentGen()) {
         if (!readParams()) {
            return;
         }
      }
      long key = GenNoise.blockKey(Math.floorDiv(wx, 2) * 16, Math.floorDiv(wy, 2) * 16);
      if (requested.putIfAbsent(key, new long[] {System.nanoTime()}) == null) {
         nRequested++;
         requests.add(new long[] {key, Math.floorDiv(wx, 2) * 16L, Math.floorDiv(wy, 2) * 16L});
         if (aheadThread == null && aheadCpu()) {
            startAhead();
         }
         if (requested.size() > 50_000) {
            requested.clear(); // bounded: a block asked again after this is computed again
         }
      }
   }

   private static WorldGenSimplexGenerator currentGen() {
      zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
      return w == null || w.getWgChunk() == null ? null : w.getWgChunk().pzoptSimplex();
   }

   private static double rec(Object record, String name) throws Exception {
      for (RecordComponent c : record.getClass().getRecordComponents()) {
         if (c.getName().equals(name)) {
            Method m = c.getAccessor();
            m.setAccessible(true);
            return (Double)m.invoke(record);
         }
      }
      throw new NoSuchFieldException(name);
   }

   private static synchronized boolean readParams() {
      WorldGenSimplexGenerator gen = currentGen();
      if (gen == null) {
         return false;
      }
      if (gen == paramsOwner && params != null) {
         return true;
      }
      try {
         Field fn = WorldGenSimplexGenerator.class.getDeclaredField("noises");
         Field fs = WorldGenSimplexGenerator.class.getDeclaredField("selector");
         fn.setAccessible(true);
         fs.setAccessible(true);
         Object noises = fn.get(gen);
         Object[] g = new Object[7];
         String[] names = {"tree", "plant", "bush", "temperature", "hygrometry", "ore"};
         for (int i = 0; i < 6; i++) {
            for (RecordComponent c : noises.getClass().getRecordComponents()) {
               if (c.getName().equals(names[i])) {
                  Method m = c.getAccessor();
                  m.setAccessible(true);
                  g[i] = m.invoke(noises);
               }
            }
         }
         g[6] = fs.get(gen);
         double[] p = new double[32];
         for (int i = 0; i < 7; i++) {
            double scale = rec(g[i], "scale");
            if (!(scale > 0.0) || scale != Math.scalb(1.0, Math.getExponent(scale))) {
               error = "scale " + scale + " is not a power of two";
               return false;
            }
            if (rec(g[i], "offsetNoise") != 0.0) {
               // the stock noise() ignores offsetNoise; nothing to do, kept as a guard against a future change
            }
            p[i * 4] = rec(g[i], "offsetX");
            p[i * 4 + 1] = rec(g[i], "offsetY");
            p[i * 4 + 2] = rec(g[i], "depth");
            p[i * 4 + 3] = 1.0 / scale;
         }
         p[28] = 0.3333333333333333;
         p[29] = 0.16666666666666666;
         p[30] = 0.3333333333333333;
         p[31] = 0.6;
         params = p;
         paramsOwner = gen;
         paramsVersion++;
         requested.clear();
         ready.clear();
         return true;
      } catch (Exception e) {
         error = "params: " + e;
         return false;
      }
   }

   /** Streamer (GenNoise, a new block): the GPU values of a block, or null (not asked, not ready, other generator). */
   public static double[] take(long key, WorldGenSimplexGenerator gen) {
      if (gen != paramsOwner) {
         nNotRequested++;
         return null;
      }
      double[] v = ready.remove(key);
      if (v != null) {
         nServed++;
         return v;
      }
      if (requested.containsKey(key)) {
         nNotReady++;
      } else {
         nNotRequested++;
      }
      return null;
   }

   /** devGenGpuCheck, streamer: one GPU value against the CPU one. */
   public static void check(double gpu, double cpu) {
      chkValues++;
      if (Double.doubleToRawLongBits(gpu) != Double.doubleToRawLongBits(cpu)) {
         chkDiffValues++;
         double d = Math.abs(gpu - cpu);
         if (d > chkMaxAbs) {
            chkMaxAbs = d;
         }
      }
   }

   public static String summary() {
      long r = Math.max(1L, nReady);
      return "gpu requested=" + nRequested + " dispatched=" + nDispatched + " ready=" + nReady + " served=" + nServed + " notReady="
            + nNotReady + " notRequested=" + nNotRequested + " dropped=" + nDropped + " batches=" + batches + " latMeanUs="
            + latSumNs / r / 1000L + " latMaxUs=" + latMaxNs / 1000L + " renderNs=" + renderNs + " renderMaxNs=" + renderMaxNs
            + " gpuNs=" + gpuNs + " chkValues=" + chkValues + " chkDiffValues=" + chkDiffValues + " chkDiffSquares=" + chkDiffSquares
            + " chkMaxAbs=" + chkMaxAbs + " aheadNs=" + aheadNs + " mode=" + (Config.GEN_NOISE_GPU ? "gpu" : "cpu") + (error != null ? " error=" + error.replace(' ', '_') : "");
   }

   // ---- render thread ----

   private static boolean tried, ok;
   private static int program, uCount, uBlkBase, uOutBase, prmBuf, tabBuf, blkBuf, outBuf;
   private static long outAddr;
   private static DoubleBuffer outView;
   private static final long[][] slotKeys = new long[SLOTS][];
   private static final long[] slotFence = new long[SLOTS];
   private static final int[] slotQuery = new int[SLOTS];
   private static final int[] slotCount = new int[SLOTS];
   private static final long[][] slotReqNs = new long[SLOTS][];
   private static final ArrayDeque<Integer> inFlight = new ArrayDeque<>();
   private static int nextSlot;

   private static final String SRC = String.join("\n",
         "#version 430",
         "layout(local_size_x = 64) in;",
         "layout(std430, binding = 0) readonly buffer P { double prm[]; };",
         "layout(std430, binding = 1) readonly buffer T { int perm[512]; int pm12[512]; int grad[36]; };",
         "layout(std430, binding = 2) readonly buffer B { ivec2 blk[]; };",
         "layout(std430, binding = 3) writeonly buffer O { double outv[]; };",
         "uniform int uCount;",
         "uniform int uBlkBase;",
         "uniform int uOutBase;",
         "int ffloor(double x) { int xi = int(x); return x < double(xi) ? xi - 1 : xi; }",
         "double dot3(int g, double x, double y, double z) {",
         "  precise double r = double(grad[g * 3]) * x + double(grad[g * 3 + 1]) * y + double(grad[g * 3 + 2]) * z;",
         "  return r;",
         "}",
         "double simplex3(double xin, double yin, double zin) {",
         "  double F3 = prm[28]; double G3 = prm[29]; double G3x2 = prm[30]; double c06 = prm[31];",
         "  precise double s = (xin + yin + zin) * F3;",
         "  int i = ffloor(xin + s); int j = ffloor(yin + s); int k = ffloor(zin + s);",
         "  precise double t = double(i + j + k) * G3;",
         "  precise double X0 = double(i) - t; precise double Y0 = double(j) - t; precise double Z0 = double(k) - t;",
         "  precise double x0 = xin - X0; precise double y0 = yin - Y0; precise double z0 = zin - Z0;",
         "  int i1, j1, k1, i2, j2, k2;",
         "  if (x0 >= y0) {",
         "    if (y0 >= z0) { i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0; }",
         "    else if (x0 >= z0) { i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1; }",
         "    else { i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1; }",
         "  } else if (y0 < z0) { i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1; }",
         "  else if (x0 < z0) { i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1; }",
         "  else { i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0; }",
         "  precise double x1 = x0 - double(i1) + G3; precise double y1 = y0 - double(j1) + G3; precise double z1 = z0 - double(k1) + G3;",
         "  precise double x2 = x0 - double(i2) + G3x2; precise double y2 = y0 - double(j2) + G3x2; precise double z2 = z0 - double(k2) + G3x2;",
         "  precise double x3 = x0 - 1.0LF + 0.5LF; precise double y3 = y0 - 1.0LF + 0.5LF; precise double z3 = z0 - 1.0LF + 0.5LF;",
         "  int ii = i & 255; int jj = j & 255; int kk = k & 255;",
         "  int gi0 = pm12[ii + perm[jj + perm[kk]]];",
         "  int gi1 = pm12[ii + i1 + perm[jj + j1 + perm[kk + k1]]];",
         "  int gi2 = pm12[ii + i2 + perm[jj + j2 + perm[kk + k2]]];",
         "  int gi3 = pm12[ii + 1 + perm[jj + 1 + perm[kk + 1]]];",
         "  precise double n0; precise double n1; precise double n2; precise double n3;",
         "  precise double t0 = c06 - x0 * x0 - y0 * y0 - z0 * z0;",
         "  if (t0 < 0.0LF) { n0 = 0.0LF; } else { t0 *= t0; n0 = t0 * t0 * dot3(gi0, x0, y0, z0); }",
         "  precise double t1 = c06 - x1 * x1 - y1 * y1 - z1 * z1;",
         "  if (t1 < 0.0LF) { n1 = 0.0LF; } else { t1 *= t1; n1 = t1 * t1 * dot3(gi1, x1, y1, z1); }",
         "  precise double t2 = c06 - x2 * x2 - y2 * y2 - z2 * z2;",
         "  if (t2 < 0.0LF) { n2 = 0.0LF; } else { t2 *= t2; n2 = t2 * t2 * dot3(gi2, x2, y2, z2); }",
         "  precise double t3 = c06 - x3 * x3 - y3 * y3 - z3 * z3;",
         "  if (t3 < 0.0LF) { n3 = 0.0LF; } else { t3 *= t3; n3 = t3 * t3 * dot3(gi3, x3, y3, z3); }",
         "  precise double r = 32.0LF * (n0 + n1 + n2 + n3);",
         "  return r;",
         "}",
         "void main() {",
         "  uint gid = gl_GlobalInvocationID.x;",
         "  if (gid >= uint(uCount) * 1792u) return;",
         "  uint b = gid / 1792u; uint rr = gid % 1792u; uint sq = rr / 7u; uint g = rr % 7u;",
         "  ivec2 o = blk[uBlkBase + int(b)];",
         "  int x = o.x + int(sq & 15u); int y = o.y + int(sq >> 4u);",
         "  precise double px = (double(x) + prm[g * 4u]) * prm[g * 4u + 3u];",
         "  precise double py = (double(y) + prm[g * 4u + 1u]) * prm[g * 4u + 3u];",
         "  outv[uOutBase + int(gid)] = simplex3(px, py, prm[g * 4u + 2u]);",
         "}");

   private static boolean init() {
      if (tried) {
         return ok;
      }
      tried = true;
      try {
         if (!org.lwjgl.opengl.GL.getCapabilities().OpenGL44 || CoreGl.legacyGl()) { // a driver can have the 4.4 calls without the 3.3 timers (Zomdroid): glGetQueryObjecti64 ends the game there
            error = "no GL 4.4";
            return false;
         }
         int sh = GL20C.glCreateShader(GL43C.GL_COMPUTE_SHADER);
         GL20C.glShaderSource(sh, SRC);
         GL20C.glCompileShader(sh);
         if (GL20C.glGetShaderi(sh, GL20C.GL_COMPILE_STATUS) == 0) {
            error = "compile: " + GL20C.glGetShaderInfoLog(sh);
            GL20C.glDeleteShader(sh);
            Log.info("genNoiseGpu: " + error);
            return false;
         }
         program = GL20C.glCreateProgram();
         GL20C.glAttachShader(program, sh);
         GL20C.glLinkProgram(program);
         GL20C.glDeleteShader(sh);
         if (GL20C.glGetProgrami(program, GL20C.GL_LINK_STATUS) == 0) {
            error = "link: " + GL20C.glGetProgramInfoLog(program);
            Log.info("genNoiseGpu: " + error);
            return false;
         }
         uCount = GL20C.glGetUniformLocation(program, "uCount");
         uBlkBase = GL20C.glGetUniformLocation(program, "uBlkBase");
         uOutBase = GL20C.glGetUniformLocation(program, "uOutBase");
         int[] tabs = SimplexTables.ints();
         ByteBuffer tb = MemoryUtil.memAlloc(tabs.length * 4);
         tb.asIntBuffer().put(tabs);
         tabBuf = GL15C.glGenBuffers();
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, tabBuf);
         GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, tb, GL15C.GL_STATIC_DRAW);
         MemoryUtil.memFree(tb);
         prmBuf = GL15C.glGenBuffers();
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, prmBuf);
         GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, 32L * 8L, GL15C.GL_DYNAMIC_DRAW);
         blkBuf = GL15C.glGenBuffers();
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, blkBuf);
         GL15C.glBufferData(GL43C.GL_SHADER_STORAGE_BUFFER, (long)SLOTS * BATCH * 8L, GL15C.GL_DYNAMIC_DRAW);
         outBuf = GL15C.glGenBuffers();
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, outBuf);
         long bytes = (long)SLOTS * BATCH * PER_BLOCK * 8L;
         int flags = GL30C.GL_MAP_READ_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;
         GL44C.glBufferStorage(GL43C.GL_SHADER_STORAGE_BUFFER, bytes, flags);
         outAddr = GL30C.nglMapBufferRange(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, bytes, flags);
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
         if (outAddr == 0L) {
            error = "map failed";
            return false;
         }
         outView = MemoryUtil.memByteBuffer(outAddr, (int)bytes).order(ByteOrder.nativeOrder()).asDoubleBuffer();
         GL15C.glGenQueries(slotQuery);
         ok = true;
         Log.info("genNoiseGpu: compute program ready (" + BATCH + " blocks a batch, " + SLOTS + " batches in flight)");
         return true;
      } catch (Throwable t) {
         error = "init: " + t;
         Log.info("genNoiseGpu: " + error);
         return false;
      }
   }

   /** Render thread, once a frame after the swap: collect finished batches, dispatch the next one. */
   public static void afterSwap() {
      if (!on() || !Config.GEN_NOISE_GPU || (requests.isEmpty() && inFlight.isEmpty())) {
         return;
      }
      long t0 = System.nanoTime();
      if (!init()) {
         requests.clear();
         return;
      }
      while (!inFlight.isEmpty()) {
         int s = inFlight.peekFirst();
         int st = GL32C.glClientWaitSync(slotFence[s], 0, 0L);
         if (st != GL32C.GL_ALREADY_SIGNALED && st != GL32C.GL_CONDITION_SATISFIED) {
            break;
         }
         inFlight.pollFirst();
         GL32C.glDeleteSync(slotFence[s]);
         gpuNs += GL33C.glGetQueryObjecti64(slotQuery[s], GL15C.GL_QUERY_RESULT);
         long now = System.nanoTime();
         int base = s * BATCH * PER_BLOCK;
         for (int b = 0; b < slotCount[s]; b++) {
            double[] v = new double[PER_BLOCK];
            outView.get(base + b * PER_BLOCK, v);
            for (int o = 6; o < PER_BLOCK; o += 7) {
               v[o] = (v[o] + 1.0) / 2.0; // the stock selector() on the raw noise, in Java
            }
            ready.put(slotKeys[s][b], v);
            nReady++;
            long lat = now - slotReqNs[s][b];
            latSumNs += lat;
            if (lat > latMaxNs) {
               latMaxNs = lat;
            }
         }
         if (ready.size() > 4096) {
            nDropped += ready.size();
            ready.clear(); // bounded: blocks never taken (disk chunks) go
         }
      }
      if (!requests.isEmpty() && inFlight.size() < SLOTS && params != null) {
         if (paramsUploaded != paramsVersion) {
            ByteBuffer pb = MemoryUtil.memAlloc(32 * 8);
            pb.order(ByteOrder.nativeOrder()).asDoubleBuffer().put(params);
            GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, prmBuf);
            GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, 0L, pb);
            MemoryUtil.memFree(pb);
            paramsUploaded = paramsVersion;
         }
         int s = nextSlot;
         nextSlot = (nextSlot + 1) % SLOTS;
         long[] keys = slotKeys[s] == null ? (slotKeys[s] = new long[BATCH]) : slotKeys[s];
         long[] reqNs = slotReqNs[s] == null ? (slotReqNs[s] = new long[BATCH]) : slotReqNs[s];
         ByteBuffer bb = MemoryUtil.memAlloc(BATCH * 8);
         int n = 0;
         long[] r;
         while (n < BATCH && (r = requests.poll()) != null) {
            keys[n] = r[0];
            long[] t = requested.get(r[0]);
            reqNs[n] = t != null ? t[0] : System.nanoTime();
            bb.putInt((int)r[1]).putInt((int)r[2]);
            n++;
         }
         bb.flip();
         slotCount[s] = n;
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, blkBuf);
         GL15C.glBufferSubData(GL43C.GL_SHADER_STORAGE_BUFFER, (long)s * BATCH * 8L, bb);
         GL15C.glBindBuffer(GL43C.GL_SHADER_STORAGE_BUFFER, 0);
         MemoryUtil.memFree(bb);
         int prev = GlState.currentProgram();
         GL20C.glUseProgram(program);
         GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 0, prmBuf);
         GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 1, tabBuf);
         GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 2, blkBuf);
         GL30C.glBindBufferBase(GL43C.GL_SHADER_STORAGE_BUFFER, 3, outBuf);
         GL20C.glUniform1i(uCount, n);
         GL20C.glUniform1i(uBlkBase, s * BATCH);
         GL20C.glUniform1i(uOutBase, s * BATCH * PER_BLOCK);
         GL15C.glBeginQuery(GL33C.GL_TIME_ELAPSED, slotQuery[s]);
         GL43C.glDispatchCompute((n * PER_BLOCK + 63) / 64, 1, 1);
         GL15C.glEndQuery(GL33C.GL_TIME_ELAPSED);
         GL42C.glMemoryBarrier(GL44C.GL_CLIENT_MAPPED_BUFFER_BARRIER_BIT);
         slotFence[s] = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
         GL20C.glUseProgram(prev);
         inFlight.addLast(s);
         nDispatched += n;
         batches++;
      }
      long dt = System.nanoTime() - t0;
      renderNs += dt;
      if (dt > renderMaxNs) {
         renderMaxNs = dt;
      }
   }
}
