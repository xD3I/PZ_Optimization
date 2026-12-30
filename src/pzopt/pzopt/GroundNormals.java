package pzopt;

import java.nio.ByteBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * Normal maps for streets and sidewalks (2026-12-29, Config {@code groundNormals}, with {@code relief}). Relief takes its slopes
 * from the art, and the paved art is flat: asphalt gave pixel grain and nothing else. Here the paved squares of level 0 get
 * the relief of a made map, laid on the world: stones in worn tar, pits, dips, cracks and crazed patches on asphalt; chips and
 * patches worn down to the stones on concrete; pebbles on the tan pavement (the game's gravel tile).
 *
 * <p><b>Where it runs.</b> Only in {@link ReliefAux}'s encode pass, once a bake, and only for chunk textures that hold a paved
 * square: the slopes go into the same code byte, so the sun, the moon, the torch, headlights and lamps read them as they read
 * the art's. Nothing per frame, no memory per chunk. A second small pass multiplies the art by the light each spot keeps: the
 * occlusion worked out from the map's own heights ({@link #openness}) and the stones' own tones, so the surface has depth in the
 * shade too, zoomed out past the relief and without Sun shadows (then as a pass of its own inside the bake).
 *
 * <p><b>The map.</b> Six layers (asphalt and concrete without cracks, crazed asphalt, the cracks of asphalt, those of concrete, pebbles) of 1024 x 1024 texels over 8 x 8 squares, made on a worker from periodic
 * noise the first time it is wanted (no shipped picture). RG: the height's slope along world x and y, B: how much light the
 * art keeps there, A: a slow noise that, read again at a scale of its own, says how worn the place is, so the 8 squares do not
 * repeat to the eye. {@code groundCracksPct} is how much of the ground has its cracks: the same noise, finer, against a threshold
 * (200: everywhere; 100: half of it, the rest whole).
 *
 * <p><b>Which square.</b> {@link GroundTiles}' surface (asphalt 1, concrete 2, pebbles 3 and gravel) in the class map. Pavers and flagstones keep the
 * art's own joints. Grass, dirt and leaves lying over a paved square are left out by their colour (paving is grey, the pebbles a pale tan).
 */
public final class GroundNormals {
   private GroundNormals() {
   }

   static final int N = 1024, SQUARES = 8, LAYERS = 6;
   private static final int[] ORDER = {0, 5, 1, 2, 3, 4}; // the long ones first
   static final float SLOPE = 2F; // the slope (squares up a square along) a byte's end stands for
   static final float KEEP = 1.5F; // the light kept a byte's end stands for (a bright stone's top: over 1)
   private static final float AO_GAIN = 1.6F; // the heights the occlusion is worked out with, times the real ones
   private static final float WEAR_SQUARES = 42.4F; // the wear noise's repeat: no multiple of the map's

   /** Game thread: the paved squares bake with the map this frame. */
   private static boolean on;
   private static float strength = 1F;
   private static int cracksPct = -1, depthPct = -1; // the amount the ground on screen was baked with
   private static final float[] QUANTILE = new float[101]; // the slow noise's value under which each percent of it lies
   private static volatile byte[][] built; // the worker's layers, waiting for the upload
   private static volatile boolean ready, failed; // ready: the worker is done (uploaded by the first bake that wants it)
   private static boolean started;
   private static int tex;

   static boolean wanted() {
      return Config.GROUND_NORMALS && !failed && ReliefAux.reliefWanted() && GroundBake.supported();
   }

   /** Ground.frameStart, game thread, after the frame's switches. */
   static void frame() {
      boolean want = wanted();
      if (want) {
         GroundBake.needClassMap();
         start();
         float snow = IsoWorld.instance == null || IsoWorld.instance.currentCell == null ? 0F : IsoWorld.instance.currentCell.getSnowTarget() / 100F;
         strength = Config.GROUND_NORMALS_PCT / 100F * Math.max(0F, 1F - snow / 0.4F); // under snow the snow's own art
      }
      boolean now = want && ready && Ground.on(Ground.K_NORMALS);
      boolean amount = now && on && (cracksPct != Config.GROUND_CRACKS_PCT || depthPct != Config.GROUND_NORMALS_PCT);
      cracksPct = Config.GROUND_CRACKS_PCT;
      depthPct = Config.GROUND_NORMALS_PCT;
      if (amount) {
         GroundBake.rebakeAll("ground cracks " + cracksPct + " %, depth " + depthPct + " %", false);
      }
      if (now != on) {
         on = now;
         GroundBake.rebakeAll(now ? "ground normals on" : "ground normals off", false);
      }
   }

   /** Every frame, the menu's too (Pacing): the map is made before a world needs it (8 s on a 15 W laptop: the streets changed on screen). */
   static void early() {
      if (!started && Config.GROUND_NORMALS && Config.RELIEF && Overrides.enabled()) {
         start();
      }
   }

   private static void start() {
      if (!started) {
         started = true;
         thread(GroundNormals::build).start();
      }
   }

   private static Thread thread(Runnable r) {
      Thread t = new Thread(r, "pzopt-ground-normals");
      t.setDaemon(true);
      t.setPriority(Thread.MIN_PRIORITY);
      return t;
   }

   private static void build() {
      try {
         long t0 = System.nanoTime();
         byte[][] b = new byte[LAYERS][];
         java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger();
         Runnable work = () -> {
            for (int l; (l = next.getAndIncrement()) < LAYERS;) {
               b[ORDER[l]] = layer(ORDER[l]);
            }
         };
         Thread[] helpers = new Thread[Math.max(0, Math.min(2, Runtime.getRuntime().availableProcessors() / 2 - 1))];
         for (int i = 0; i < helpers.length; i++) {
            helpers[i] = thread(work);
            helpers[i].start();
         }
         work.run();
         for (Thread h : helpers) {
            h.join();
         }
         for (byte[] l : b) {
            if (l == null) {
               throw new IllegalStateException("a layer is missing");
            }
         }
         quantiles(b[0]);
         built = b;
         ready = true;
         Log.info("ground normals: map made in " + (System.nanoTime() - t0) / 1000000L + " ms");
      } catch (Throwable t) {
         failed = true;
         Log.warn("ground normals: the map could not be made, off: " + t);
      }
   }

   static void quantiles(byte[] base) {
      int[] n = new int[256];
      for (int i = 3; i < base.length; i += 4) {
         n[base[i] & 255]++;
      }
      long sum = 0;
      int v = 0;
      for (int q = 0; q <= 100; q++) {
         long want = (long)N * N * q / 100L;
         while (v < 255 && sum + n[v] <= want) {
            sum += n[v++];
         }
         QUANTILE[q] = v / 255F;
      }
   }

   static final float CRACK_EDGE = 0.03F; // cracks taper out over this much of the noise on both sides of the threshold

   /** The noise above which the ground keeps its cracks at this amount (200: everywhere, 0: nowhere). */
   static float threshold(int pct) {
      return pct >= 200 ? -1F : pct <= 0 ? 2F : QUANTILE[100 - pct / 2];
   }

   /** What a bake skipped as unchanged must know (GroundBake.bakeKey). */
   static long key() {
      return on ? 1L + Math.round(strength * 16F) + 64L * cracksPct : 0L;
   }

   /**
    * Game thread: the values of a chunk texture's encode, null when it holds no paved square of level 0 (or the feature is off).
    * 0-3 the texel's mapping from the chunk's first square (GroundBake.mapping), 4-5 that square, 6-7 the wear noise's
    * offset there, 8 the strength, 9 the noise above which there are cracks.
    */
   static float[] of(FBORenderChunk rc) {
      if (!on || strength <= 0F || rc.chunk == null || rc.getMinLevel() != 0) {
         return null;
      }
      int x0 = rc.chunk.wx * 8, y0 = rc.chunk.wy * 8;
      if (!GroundBake.anySurface(x0, y0)) {
         return null;
      }
      float[] m = new float[10];
      GroundBake.mapping(rc, m);
      m[1] -= x0 - y0;
      m[3] -= x0 + y0;
      m[4] = x0;
      m[5] = y0;
      m[6] = (float)(x0 / (double)WEAR_SQUARES - Math.floor(x0 / (double)WEAR_SQUARES));
      m[7] = (float)(y0 / (double)WEAR_SQUARES - Math.floor(y0 / (double)WEAR_SQUARES));
      m[8] = strength;
      m[9] = threshold(cracksPct);
      return m;
   }

   // ------------------------------------------------------------------------------------------------ render thread

   /** The map on {@code unit} (uploaded the first time), the class map on its own; false: not there. */
   static boolean bind(int unit) {
      if (!GroundBake.bindClassMap()) {
         return false;
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
      if (tex == 0) {
         byte[][] b = built;
         if (b == null) {
            return false;
         }
         tex = GL11.glGenTextures();
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, tex);
         ByteBuffer d = BufferUtils.createByteBuffer(N * N * 4 * LAYERS);
         for (byte[] l : b) {
            d.put(l);
         }
         d.flip();
         GL12.glTexImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA8, N, N, LAYERS, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, d);
         GL30.glGenerateMipmap(GL30.GL_TEXTURE_2D_ARRAY);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         built = null;
      } else {
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, tex);
      }
      return true;
   }

   static void unbind(int unit) {
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
   }

   static void uniforms(java.util.function.ToIntFunction<String> u, float[] v, int unit) {
      GL20.glUniform1i(u.applyAsInt("pzgClassTex"), GroundBake.CLASS_UNIT);
      GL20.glUniform1i(u.applyAsInt("GN"), unit);
      GL20.glUniform4f(u.applyAsInt("GM"), v[0], v[1], v[2], v[3]);
      GL20.glUniform2i(u.applyAsInt("GO"), (int)v[4], (int)v[5]);
      GL20.glUniform4f(u.applyAsInt("GW"), v[6], v[7], v[8], v[9]);
   }

   // IsoDepthHelper.calculateDepth(0, 0, 0): the depth of a chunk's first square on level 0 in its texture; squares of x + y a unit of depth
   private static final String DEPTH0 = "0.02886708", PER_DEPTH = "692.8306";

   /**
    * The lookup both passes share: {@code groundAt} gives a floor texel's map sample (slopes along world x and y, the light kept),
    * faded by the wear and the strength; false off the paved squares of level 0.
    */
   static final String GLSL = String.join("\n",
      GroundBake.GLSL_CLASS,
      "uniform sampler2DArray GN;",
      "uniform vec4 GM;", // u = x - y = frag.x * x + y, v = x + y - 6z = frag.y * z + w, from the chunk's first square
      "uniform ivec2 GO;", // that square
      "uniform vec4 GW;", // the wear noise's offset there, the strength, the noise above which there are cracks
      "bool groundAt(vec2 frag, float d, vec3 art, out vec3 s) {",
      "   s = vec3(0.0, 0.0, 1.0);",
      "   vec2 uv = frag * GM.xz + GM.yw;",
      "   vec2 p = 0.5 * vec2(uv.y + uv.x, uv.y - uv.x);", // the place if it lies on level 0 ...
      "   if (abs((" + DEPTH0 + " - d) * " + PER_DEPTH + " - (p.x + p.y)) > 0.75) return false;", // ... and its depth says so (a level up: 8 off)
      "   ivec2 q = ivec2(floor(p));",
      "   if (any(lessThan(q, ivec2(-1))) || any(greaterThan(q, ivec2(8)))) return false;", // (the class map holds the chunk and a border of one)
      "   int b = pzgToneByteAt(GO + q);",
      "   int surf = (b & 192) != 0 ? b & 15 : (pzgClassAt(GO + q) & 15) == 4 ? 3 : 0;", // (4: GroundTiles.GRAVEL)
      "   if (surf < 1 || surf > 3) return false;",
      "   float hi = max(art.r, max(art.g, art.b)), sat = 1.0 - min(art.r, min(art.g, art.b)) / max(hi, 1e-3);",
      "   float k = GW.z * (1.0 - smoothstep(surf == 3 ? 0.34 : 0.22, surf == 3 ? 0.5 : 0.34, sat));", // paving is grey: what is not lies on top of it
      "   if (k <= 0.0) return false;",
      "   const float R = 1.0 / " + SQUARES + ".0;",
      "   vec2 gx = 0.5 * GM.x * vec2(R, -R), gy = 0.5 * GM.z * vec2(R, R);",
      "   vec4 t = textureGrad(GN, vec3(p * R, surf == 3 ? 5.0 : float(surf - 1)), gx * 0.7, gy * 0.7);",
      "   float wear = textureLod(GN, vec3(GW.xy + p * " + (1F / WEAR_SQUARES) + ", 0.0), 0.0).a;",
      "   wear = smoothstep(0.35, 0.6, wear);",
      "   float a = k * mix(0.55, 1.0, wear);",
      "   s = vec3((t.rg * 255.0 - 127.0) * (" + SLOPE + " / 127.0) * a, max(0.15, 1.0 + (t.b * " + KEEP + " - 1.0) * a));",
      "   if (surf == 3) return true;",
      "   float m = smoothstep(GW.w - " + CRACK_EDGE + ", GW.w + " + CRACK_EDGE + ", textureLod(GN, vec3(2.0 * (GW.xy + p * " + (1F / WEAR_SQUARES) + "), 0.0), 0.0).a);",
      "   if (m <= 0.0) return true;",
      "   k *= m;",
      "   a = k * mix(0.2, 1.0, wear);",
      "   t = textureGrad(GN, vec3(p * R, float(surf + 2)), gx * 0.7, gy * 0.7);",
      "   s += vec3((t.rg * 255.0 - 127.0) * (" + SLOPE + " / 127.0) * a, 0.0);",
      "   s.z *= max(0.15, 1.0 + (t.b * " + KEEP + " - 1.0) * a);",
      "   if (surf == 1) {", // crazed: here and there only, by the same noise read with its axes changed over
      "      float c = k * smoothstep(0.6, 0.7, textureLod(GN, vec3(GW.yx + p.yx * " + (1F / WEAR_SQUARES) + " + vec2(0.37, 0.61), 0.0), 0.0).a);",
      "      if (c > 0.0) {",
      "         t = textureGrad(GN, vec3(p * R, 2.0), gx * 0.7, gy * 0.7);",
      "         s += vec3((t.rg * 255.0 - 127.0) * (" + SLOPE + " / 127.0) * c, 0.0);",
      "         s.z *= max(0.15, 1.0 + (t.b * " + KEEP + " - 1.0) * c);",
      "      }",
      "   }",
      "   return true;",
      "}",
      "");

   /** The art times the light the map keeps there (2 src dst); reads each texel's own colour after a texture barrier. */
   static final String CAVITY_FRAG = String.join("\n",
      "#version 420",
      GLSL,
      "uniform sampler2D C;",
      "uniform sampler2D D;",
      "layout(location = 0) out vec4 o;",
      "void main() {",
      "   ivec2 t = ivec2(gl_FragCoord.xy);",
      "   float d = texelFetch(D, t, 0).r;",
      "   if (d >= 1.0) discard;",
      "   vec3 s;",
      "   if (!groundAt(gl_FragCoord.xy, d, texelFetch(C, t, 0).rgb, s) || abs(s.z - 1.0) < 0.004) discard;",
      "   o = vec4(vec3(0.5 * s.z), 1.0);",
      "}");

   // ------------------------------------------------------------------------------------------------ the map (worker)

   private static float hash(int x, int y, int seed) {
      int h = x * 374761393 + y * 668265263 + seed * 1274126177;
      h = (h ^ h >>> 13) * 1274126177;
      return ((h ^ h >>> 16) & 0xFFFFFF) / (float)0xFFFFFF;
   }

   private static float lerp(float a, float b, float t) {
      return a + (b - a) * t;
   }

   /** Value noise, {@code cells} of them over the map (periodic); x, y in 0..1 of the map. */
   static float noise(float x, float y, int cells, int seed) {
      float fx = x * cells, fy = y * cells;
      int ix = (int)Math.floor(fx), iy = (int)Math.floor(fy);
      float tx = fx - ix, ty = fy - iy;
      tx = tx * tx * (3F - 2F * tx);
      ty = ty * ty * (3F - 2F * ty);
      int x0 = Math.floorMod(ix, cells), x1 = Math.floorMod(ix + 1, cells), y0 = Math.floorMod(iy, cells), y1 = Math.floorMod(iy + 1, cells);
      return lerp(lerp(hash(x0, y0, seed), hash(x1, y0, seed), tx), lerp(hash(x0, y1, seed), hash(x1, y1, seed), tx), ty);
   }

   /** The distance to the nearest edge between random cells (second nearest point - nearest), in squares. */
   static float cracks(float x, float y, int cells, int seed) {
      float fx = x * cells, fy = y * cells;
      int ix = (int)Math.floor(fx), iy = (int)Math.floor(fy);
      float d1 = 9F, d2 = 9F;
      for (int j = -1; j <= 1; j++) {
         for (int i = -1; i <= 1; i++) {
            int cx = Math.floorMod(ix + i, cells), cy = Math.floorMod(iy + j, cells);
            float dx = ix + i + hash(cx, cy, seed) - fx, dy = iy + j + hash(cx, cy, seed + 7) - fy;
            float d = (float)Math.sqrt(dx * dx + dy * dy);
            if (d < d1) {
               d2 = d1;
               d1 = d;
            } else if (d < d2) {
               d2 = d;
            }
         }
      }
      return (d2 - d1) * SQUARES / cells;
   }

   /**
    * Stones in a bed: random points of a grid of {@code cells}, {@code share} of them holding a stone, its size {@code rMin..rMax} of
    * a cell, its outline {@code ragged}. out[0] the highest dome here (0 bed .. 1), out[1] that stone's own random number.
    */
   private static void stones(float x, float y, int cells, int seed, float share, float rMin, float rMax, float ragged, float[] out) {
      float rag = Math.max(0.5F, 1F + ragged * (noise(x, y, 170, seed + 9) + 0.6F * noise(x, y, 331, seed + 10) - 0.8F));
      float fx = x * cells, fy = y * cells;
      int ix = (int)Math.floor(fx), iy = (int)Math.floor(fy);
      out[0] = 0F;
      out[1] = 0.5F;
      for (int j = -1; j <= 1; j++) {
         for (int i = -1; i <= 1; i++) {
            int cx = Math.floorMod(ix + i, cells), cy = Math.floorMod(iy + j, cells);
            if (hash(cx, cy, seed + 1) >= share) {
               continue;
            }
            float dx = ix + i + 0.15F + 0.7F * hash(cx, cy, seed + 2) - fx, dy = iy + j + 0.15F + 0.7F * hash(cx, cy, seed + 3) - fy;
            float rad = rMin + (rMax - rMin) * hash(cx, cy, seed + 4);
            if (dx * dx + dy * dy >= 2F * rad * rad) {
               continue; // outside, however ragged (rag >= 0.5)
            }
            float an = 3.14159F * hash(cx, cy, seed + 5), c = (float)Math.cos(an), s = (float)Math.sin(an); // longer one way than the other
            float u = (dx * c + dy * s) / rad, v = (dy * c - dx * s) / (rad * (0.6F + 0.4F * hash(cx, cy, seed + 6)));
            float d = (u * u + v * v) * rag;
            if (d < 1F) {
               float dome = (float)Math.sqrt(1F - d) * (0.55F + 0.45F * hash(cx, cy, seed + 7));
               if (dome > out[0]) {
                  out[0] = dome;
                  out[1] = hash(cx, cy, seed + 8);
               }
            }
         }
      }
   }

   private static final int[] AO_STEPS = {1, 2, 3, 5, 8, 12, 18}; // texels (128 a square)

   /** The share of the sky each texel of a height field sees (horizons in eight directions), the heights taken {@code gain} times. */
   private static float[] openness(float[] h, float gain) {
      float[] o = new float[N * N];
      float texel = SQUARES / (float)N;
      for (int j = 0; j < N; j++) {
         for (int i = 0; i < N; i++) {
            float at = h[j * N + i], sum = 0F;
            for (int d = 0; d < 8; d++) {
               int dx = d == 0 || d == 1 || d == 7 ? 1 : d == 2 || d == 6 ? 0 : -1, dy = d == 0 || d == 4 ? 0 : d < 4 ? 1 : -1;
               float unit = (dx != 0 && dy != 0 ? 1.41421F : 1F) * texel, best = 0F;
               for (int st : AO_STEPS) {
                  float t = (h[(j + dy * st & N - 1) * N + (i + dx * st & N - 1)] - at) / (unit * st);
                  best = t > best ? t : best;
               }
               best *= gain;
               sum += best / (float)Math.sqrt(1F + best * best);
            }
            o[j * N + i] = 1F - sum / 8F;
         }
      }
      return o;
   }

   private static float step(float a, float b, float x) {
      float t = Math.max(0F, Math.min(1F, (x - a) / (b - a)));
      return t * t * (3F - 2F * t);
   }

   private static float groove(float d, float width) {
      float t = d / width;
      return (float)Math.exp(-t * t);
   }

   /** One layer, RGBA8 (see the class comment). */
   static byte[] layer(int which) {
      float[] h = new float[N * N], keep = new float[N * N], st = new float[2];
      for (int j = 0; j < N; j++) {
         float y = (j + 0.5F) / N;
         for (int i = 0; i < N; i++) {
            float x = (i + 0.5F) / N;
            int at = j * N + i;
            float grain = noise(x, y, 300, 12) - 0.5F;
            if (which == 0) {
               // stones in tar: big ones here and there, small ones all over, more of both bared where the tar has worn off; pits where
               // stones have come out; the whole gently uneven
               float bare = step(0.3F, 0.7F, 0.65F * noise(x, y, 11, 61) + 0.35F * noise(x, y, 37, 62));
               stones(x, y, 80, 100, 0.6F, 0.28F, 0.62F, 0.8F, st);
               float big = st[0], tone = big > 0F ? st[1] - 0.5F : 0F;
               stones(x, y, 150, 120, 0.8F, 0.35F, 0.62F, 0.8F, st);
               float small = st[0];
               stones(x, y, 40, 140, 0.35F * step(0.55F, 0.75F, noise(x, y, 9, 65)), 0.15F, 0.5F, 2.2F, st);
               float pit = st[0];
               h[at] = Math.max(0.015F * big * (0.3F + 0.7F * bare), 0.008F * small * (0.5F + 0.5F * bare)) - 0.012F * pit - 0.006F * bare
                  + 0.002F * grain + 0.05F * noise(x, y, 7, 13) + 0.022F * noise(x, y, 23, 14);
               keep[at] = 1F + (0.30F * tone + 0.12F * big) * (0.3F + 0.7F * bare) + 0.16F * (noise(x, y, 11, 66) - 0.5F) + 0.10F * (noise(x, y, 29, 67) - 0.5F);
            } else if (which == 3) {
               // cracks wander: the place is bent by two noises before the cells are read
               float wx = x + (0.35F * (noise(x, y, 14, 1) - 0.5F) + 0.1F * (noise(x, y, 56, 2) - 0.5F)) / SQUARES;
               float wy = y + (0.35F * (noise(x, y, 14, 3) - 0.5F) + 0.1F * (noise(x, y, 56, 4) - 0.5F)) / SQUARES;
               float a = step(0.42F, 0.62F, noise(x, y, 5, 6)) * groove(cracks(wx, wy, 4, 5), 0.035F);
               h[at] = -0.026F * a;
               keep[at] = 1F - 0.25F * a;
            } else if (which == 2) {
               float wx = x + (0.3F * (noise(x, y, 14, 51) - 0.5F) + 0.1F * (noise(x, y, 56, 52) - 0.5F)) / SQUARES;
               float wy = y + (0.3F * (noise(x, y, 14, 53) - 0.5F) + 0.1F * (noise(x, y, 56, 54) - 0.5F)) / SQUARES;
               float b = (0.35F + 0.65F * noise(x, y, 9, 55)) * groove(cracks(wx, wy, 26, 9), 0.025F);
               h[at] = -0.014F * b;
               keep[at] = 1F - 0.15F * b;
            } else if (which == 5) {
               // pebbles set close in a bed, some gone
               stones(x, y, 84, 200, 0.75F, 0.32F, 0.62F, 0.8F, st);
               float big = st[0], tone = big > 0F ? st[1] - 0.5F : 0F;
               stones(x, y, 140, 220, 0.85F, 0.35F, 0.62F, 0.8F, st);
               float small = st[0];
               stones(x, y, 40, 240, 0.3F * step(0.55F, 0.75F, noise(x, y, 9, 68)), 0.15F, 0.45F, 2.2F, st);
               float pit = st[0];
               h[at] = (0.35F + 0.65F * step(0.25F, 0.7F, noise(x, y, 17, 69))) * Math.max(0.0095F * big, 0.005F * small) - 0.008F * pit + 0.03F * noise(x, y, 9, 63) + 0.018F * noise(x, y, 26, 64);
               keep[at] = 1F + 0.16F * tone + 0.03F * big + 0.10F * (noise(x, y, 13, 70) - 0.5F);
            } else {
               // concrete, poured in one sheet (1): no joints, a regular grid shows at once on a parking lot; its cracks (4)
               if (which == 4) {
                  float wx = x + (0.5F * (noise(x, y, 9, 21) - 0.5F) + 0.12F * (noise(x, y, 44, 22) - 0.5F)) / SQUARES;
                  float wy = y + (0.5F * (noise(x, y, 9, 23) - 0.5F) + 0.12F * (noise(x, y, 44, 24) - 0.5F)) / SQUARES;
                  float c = step(0.48F, 0.66F, noise(x, y, 6, 26)) * groove(cracks(wx, wy, 3, 33), 0.022F);
                  h[at] = -0.016F * c;
                  keep[at] = 1F - 0.2F * c;
                  continue;
               }
               // the skin worn off in places: the stones under it show, a shallow step down; air holes and chips
               float worn = step(0.60F, 0.70F, 0.62F * noise(x, y, 11, 71) + 0.25F * noise(x, y, 41, 72) + 0.15F * noise(x, y, 97, 73));
               stones(x, y, 96, 160, 0.7F, 0.3F, 0.6F, 0.8F, st);
               float stone = st[0], tone = stone > 0F ? st[1] - 0.5F : 0F;
               stones(x, y, 120, 180, 0.07F * step(0.45F, 0.75F, noise(x, y, 10, 76)), 0.15F, 0.32F, 0.8F, st);
               float hole = st[0];
               stones(x, y, 30, 190, 0.06F, 0.12F, 0.42F, 2.4F, st);
               float chip = st[0] * (0.6F + 0.8F * noise(x, y, 150, 74));
               float skin = noise(x, y, 60, 75) - 0.5F;
               h[at] = 0.002F * grain + 0.007F * skin + 0.004F * (noise(x, y, 130, 77) - 0.5F) + 0.03F * noise(x, y, 14, 25)
                  - 0.008F * worn + 0.009F * worn * stone - 0.006F * hole * (1F - worn) - 0.010F * chip;
               keep[at] = (1F + worn * (0.2F * tone + 0.05F * stone - 0.05F) + 0.08F * skin + 0.14F * (noise(x, y, 9, 78) - 0.5F));
            }
         }
      }
      float[] sky = openness(h, AO_GAIN);
      double mean = 0;
      for (int i = 0; i < N * N; i++) {
         keep[i] *= sky[i];
         mean += keep[i];
      }
      float norm = which == 2 || which == 3 || which == 4 ? 1F : (float)(N * N / mean); // the street as bright as before on the whole
      byte[] o = new byte[N * N * 4];
      float per = N / (float)SQUARES * 0.5F; // the difference across two texels -> a slope per square
      for (int j = 0; j < N; j++) {
         for (int i = 0; i < N; i++) {
            int at = j * N + i;
            float gx = (h[j * N + (i + 1 & N - 1)] - h[j * N + (i - 1 & N - 1)]) * per;
            float gy = (h[(j + 1 & N - 1) * N + i] - h[(j - 1 & N - 1) * N + i]) * per;
            o[at * 4] = slope(gx);
            o[at * 4 + 1] = slope(gy);
            o[at * 4 + 2] = (byte)Math.round(Math.min(1F, keep[at] * norm / KEEP) * 255F);
            float x = (i + 0.5F) / N, y = (j + 0.5F) / N;
            o[at * 4 + 3] = (byte)Math.round((0.7F * noise(x, y, 5, 41) + 0.3F * noise(x, y, 13, 42)) * 255F);
         }
      }
      return o;
   }

   private static byte slope(float g) {
      return (byte)(127 + Math.round(Math.max(-1F, Math.min(1F, g / SLOPE)) * 127F));
   }
}
