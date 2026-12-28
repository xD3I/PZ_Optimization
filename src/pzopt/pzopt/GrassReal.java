package pzopt;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import zombie.core.Core;
import zombie.core.textures.Texture;
import zombie.iso.fboRenderChunk.FBORenderChunk;

/**
 * Rendered grass (Config {@code grassReal}, Enhancements, off by default, 2026-12-21): the painted grass floor tiles are
 * replaced by grass rendered from a blade field, at every zoom and distance.
 *
 * <p><b>The blade field.</b> {@link #FIELD} defines every blade of the world as a pure function of its lattice cell: each
 * square holds G x G cells ({@code grassRealDensity}), one blade per cell (stratified jitter), Voronoi clumps that share a
 * height, a lean and a tone (Ghost of Tsushima), a tapered, length-preserving quadratic Bezier (Jahrmann & Wimmer), its
 * colour drawn from the game's own grass art: the art's pixels sorted by luminance into a 64-entry palette per tone
 * ({@link Palette}), root dark, tip bright, so the picture keeps the game's colours (and a mod that repaints the grass gets
 * its own). Drawn into the chunk bakes (pzopt.GrassRaster, or the carpet below without OpenGL 4.3)
 * and moved by foliage sway in the chunk composite (Sway.pzSwLawn), the whole lawn on screen alike.
 *
 * <p><b>The carpet (the bake).</b> A {@link GroundBake.FloorPatch} replaces the art texel of every grass floor (and the
 * grass texels of the natural blend pieces and grass overlays) with the field seen through that texel: the ortho iso view
 * ray of a ground point crosses the blades rooted in front of it, so the patch walks the lattice cells in front, row by row
 * from the front (a 2D DDA over the anti-diagonals), solves each blade's screen-space crossing analytically (one quadratic)
 * and keeps the four highest crossings (front to back) for anti-aliased edges. The highest crossing is the nearest (depth = v + 8/3 z), so
 * the walk stops as soon as no blade further back can reach above the second crossing. The ground under the blades shows
 * where none crosses. The light, the AO, the shadows, pixelLight and HDR apply on top as they did to the painted tile.
 */
public final class GrassReal {
   private GrassReal() {
   }

   static final int PAL_UNIT = 58;
   static final int PAL_W = 64, PAL_ROWS = 4; // rows: grass light, medium, dark; ground (dirt)

   /** On this frame (the key after the master switches and the ground alternation) and the palette is ready. */
   public static boolean on() {
      return Ground.on(Ground.K_REAL) && Overrides.enabled() && !CoreGl.legacyMac();
   }

   private static boolean lastOn;
   private static long lastLog;

   /** Game thread, once a frame (Ground.onFrame): log the switch. */
   static void frameStart(int playerIndex) {
      boolean o = on();
      if (o != lastOn) {
         lastOn = o;
         Log.info("grass real: " + (o ? "on" : "off") + " (far " + Config.GRASS_REAL_FAR + ", density " + Config.GRASS_REAL_DENSITY + "x" + Config.GRASS_REAL_DENSITY
            + " a square, height " + Config.GRASS_REAL_HEIGHT_PCT + " %, palette " + (Palette.tex != 0 ? "ready" : Palette.failed ? "FAILED" : "pending") + ")");
      }
      long now = System.currentTimeMillis();
      if (o && now - lastLog > 10000L) {
         lastLog = now;
         Log.info("grass real: bakes with the carpet " + carpetBakes + ", " + GrassRaster.stats() + ", tufts left to the blades " + tuftsHidden + ", palette " + Palette.stats());
      }
   }

   static long carpetBakes, tuftsHidden;

   /** The far field marches the blade field through every floor texel (grassRealFar=carpet, or raster where it cannot run). */
   static boolean farMarch() {
      return "carpet".equals(Config.GRASS_REAL_FAR) || ("raster".equals(Config.GRASS_REAL_FAR) && GrassRaster.failed);
   }

   /** The far field is baked from the blade field (marched or rasterized), not the painted tiles. */
   static boolean farBaked() {
      return "carpet".equals(Config.GRASS_REAL_FAR) || "raster".equals(Config.GRASS_REAL_FAR);
   }

   /** The bake leaves the erosion grass tufts out (rendered grass grows them as blades); set once a frame (game thread). */
   public static volatile boolean HIDE_TUFTS;
   /** The carpet's blade texels carry foliage sway's attribute (the far field moves in the chunk composite; grassRealFarWind). */
   public static volatile boolean CARPET_SWAY;

   /** Bake (FBORenderCell.renderMinusFloor): true for a level-0 erosion grass tuft that rendered grass draws itself. */
   public static boolean hideObject(zombie.iso.IsoObject o) {
      if (o == null || o.sprite == null || o.square == null || o.square.z != 0) {
         return false;
      }
      int c = GroundTiles.of(o.sprite);
      if ((c & 15) != GroundTiles.GRASS_OVERLAY || (c & GroundTiles.F_EROSION) == 0) {
         return false;
      }
      tuftsHidden++;
      return true;
   }

   // ------------------------------------------------------------------------------------------------ the palette

   /**
    * The grass colours, from the game's own art (render thread, once): the opaque pixels of the whole-square grass sprites
    * of each tone (blends_natural_01 rows 1-3) and of dirt, sorted by luminance and averaged into 64 quantile bins. A blade
    * runs from a dark quantile at its root to a bright one at its tip, so the carpet has the art's range of greens.
    */
   static final class Palette {
      static volatile int tex;
      static volatile boolean failed;
      static float[][] mean = new float[PAL_ROWS][3];
      static long readMs;
      /** The rows as read (unscaled, 0..1), and the per-tone colour gains of the calibration (1 until it ran). */
      static float[][] raw = new float[PAL_ROWS][];
      static final float[][] gain = {{1F, 1F, 1F}, {1F, 1F, 1F}, {1F, 1F, 1F}};
      static String calKnobs = "";
      static int calProg;
      static boolean calFailed;
      static float[][] calMeasured = new float[3][3];
      static final String[][] SPRITES = {
         {"blends_natural_01_16", "blends_natural_01_21", "blends_natural_01_22", "blends_natural_01_23", "floors_exterior_natural_01_0"},
         {"blends_natural_01_32", "blends_natural_01_37", "blends_natural_01_38", "blends_natural_01_39", "floors_exterior_natural_01_1"},
         {"blends_natural_01_48", "blends_natural_01_53", "blends_natural_01_54", "blends_natural_01_55", "floors_exterior_natural_01_2"},
         {"blends_natural_01_64", "blends_natural_01_69", "blends_natural_01_70", "blends_natural_01_71"},
      };
      // used when the art cannot be read (the bins of the 2x art measured 2026-12-21, rounded): dark root .. bright tip
      static final float[][][] FALLBACK = {
         {{0.18F, 0.20F, 0.06F}, {0.55F, 0.55F, 0.20F}},
         {{0.13F, 0.20F, 0.06F}, {0.45F, 0.55F, 0.18F}},
         {{0.10F, 0.17F, 0.05F}, {0.35F, 0.48F, 0.15F}},
         {{0.20F, 0.15F, 0.09F}, {0.48F, 0.38F, 0.25F}},
      };

      static String stats() {
         StringBuilder b = new StringBuilder();
         for (int r = 0; r < PAL_ROWS; r++) {
            b.append(r == 0 ? "" : " ").append(String.format(java.util.Locale.ROOT, "%.2f/%.2f/%.2f", mean[r][0], mean[r][1], mean[r][2]));
         }
         return b + " (read " + readMs + " ms" + (failed ? ", FALLBACK" : "") + ")";
      }

      /** Render thread: true once the palette is on the GPU (built on the first call). */
      static boolean ensure() {
         if (tex != 0) {
            return true;
         }
         long t0 = System.nanoTime();
         float[][] rows = new float[PAL_ROWS][];
         try {
            int ts = Core.tileScale;
            int dw = 64 * ts, dh = 32 * ts;
            HashMap<Integer, ByteBuffer> pages = new HashMap<>();
            for (int r = 0; r < PAL_ROWS; r++) {
               ArrayList<float[]> px = new ArrayList<>();
               for (String name : SPRITES[r]) {
                  Texture t = Texture.getSharedTexture(name);
                  if (t == null || t.getTextureId() == null || t.getID() <= 0) {
                     continue;
                  }
                  int id = t.getID();
                  int pw = t.getWidthHW(), ph = t.getHeightHW();
                  ByteBuffer page = pages.get(id);
                  if (page == null) {
                     page = BufferUtils.createByteBuffer(pw * ph * 4);
                     GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
                     GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, page);
                     Texture.lastTextureID = -1;
                     pages.put(id, page);
                  }
                  float[] d = GroundTileArt.diamondOf(t, page, pw, ph, dw, dh);
                  if (d == null) {
                     continue;
                  }
                  for (int i = 0; i < dw * dh; i++) {
                     float a = d[i * 4 + 3];
                     if (a > 0.95F) {
                        px.add(new float[] {d[i * 4] / a, d[i * 4 + 1] / a, d[i * 4 + 2] / a});
                     }
                  }
               }
               rows[r] = px.size() >= PAL_W * 4 ? bins(px) : null;
            }
         } catch (Throwable t) {
            Log.warn("grass real: palette read-back failed: " + t);
         } finally {
            Texture.lastTextureID = -1;
         }
         boolean fb = false;
         for (int r = 0; r < PAL_ROWS; r++) {
            float[] row = rows[r];
            if (row == null) {
               fb = true;
               row = new float[PAL_W * 3];
               for (int i = 0; i < PAL_W; i++) {
                  float k = i / (PAL_W - 1F);
                  for (int c = 0; c < 3; c++) {
                     row[i * 3 + c] = FALLBACK[r][0][c] + (FALLBACK[r][1][c] - FALLBACK[r][0][c]) * k;
                  }
               }
            }
            float[] m = new float[3];
            for (int i = 0; i < PAL_W * 3; i++) {
               row[i] = Math.max(0F, Math.min(1F, row[i]));
               m[i % 3] += row[i] / PAL_W;
            }
            raw[r] = row;
            mean[r] = m;
         }
         failed = fb;
         int id = GL11.glGenTextures();
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + PAL_UNIT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
         upload();
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         Texture.lastTextureID = -1;
         readMs = (System.nanoTime() - t0) / 1000000L;
         tex = id;
         Log.info("grass real: palette " + stats());
         calibrate();
         return true;
      }

      /** 64 luminance quantile bins (mean colour of each). */
      static float[] bins(ArrayList<float[]> px) {
         px.sort((p, q) -> Float.compare(luma(p), luma(q)));
         float[] row = new float[PAL_W * 3];
         int n = px.size();
         for (int i = 0; i < PAL_W; i++) {
            int a = (int)((long)i * n / PAL_W), z = Math.max(a + 1, (int)((long)(i + 1) * n / PAL_W));
            for (int j = a; j < z; j++) {
               float[] p = px.get(j);
               for (int c = 0; c < 3; c++) {
                  row[i * 3 + c] += p[c] / (z - a);
               }
            }
         }
         return row;
      }

      static float luma(float[] p) {
         return 0.299F * p[0] + 0.587F * p[1] + 0.114F * p[2];
      }

      /** Render thread, the palette bound on the active unit: the rows times their tone's gain (RGBA16F: a gain may pass 1). */
      static void upload() {
         java.nio.FloatBuffer f = BufferUtils.createFloatBuffer(PAL_W * PAL_ROWS * 4);
         for (int r = 0; r < PAL_ROWS; r++) {
            float[] g = r < 3 ? gain[r] : new float[] {1F, 1F, 1F};
            for (int i = 0; i < PAL_W; i++) {
               f.put(raw[r][i * 3] * g[0]).put(raw[r][i * 3 + 1] * g[1]).put(raw[r][i * 3 + 2] * g[2]).put(1F);
            }
         }
         f.flip();
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL30.GL_RGBA16F, PAL_W, PAL_ROWS, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      }

      /**
       * Render thread: the colour calibration (grassRealCalibrate). The carpet's mean albedo over a lawn of each tone (8,192
       * random ground points through grCarpet, at the bake's pixel scale, a GPU pass and one read-back) against the art's own
       * mean (the painted tile's average colour): the tone's row is scaled so the rendered lawn has the painted one's colour on
       * average, whatever the density, height, width, lean or AO knobs make of the coverage. Runs at the palette's first build
       * and when the knobs change; false when nothing changed.
       */
      static boolean calibrate() {
         float[] u = fieldUniforms;
         if (tex == 0 || u[0] < 1F) {
            return false;
         }
         String key = Config.GRASS_REAL_CALIBRATE + Arrays.toString(Arrays.copyOf(u, 10)) + u[11] + "," + u[12];
         if (key.equals(calKnobs)) {
            return false;
         }
         calKnobs = key;
         float[][] g = {{1F, 1F, 1F}, {1F, 1F, 1F}, {1F, 1F, 1F}};
         if (Config.GRASS_REAL_CALIBRATE && !calFailed) {
            long t0 = System.nanoTime();
            long tc = 0L;
            if (calProg == 0) {
               calProg = GrassTrails.Shaders.compute(calSource(), "grass real: colour calibration");
               tc = (System.nanoTime() - t0) / 1000L;
               if (calProg == 0) {
                  calFailed = true;
                  Log.warn("grass real: the colour calibration failed to link: the art's palette as read");
               }
            }
            if (calProg != 0) {
               int acc = GL20.glGenBuffers();
               GL20.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, acc);
               GL20.glBufferData(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, new int[16], GL20.GL_DYNAMIC_READ);
               for (float[] r : gain) {
                  Arrays.fill(r, 1F);
               }
               upload1(); // the raw palette while measuring
               GL20.glUseProgram(calProg);
               GL20.glUniform4f(GL20.glGetUniformLocation(calProg, "grField"), u[0], u[1], u[2], u[3]);
               GL20.glUniform4f(GL20.glGetUniformLocation(calProg, "grField2"), u[4], u[5], u[6], 1F);
               GL20.glUniform4f(GL20.glGetUniformLocation(calProg, "grReach"), u[7], u[8], u[9], u[12]);
               GL20.glUniform4f(GL20.glGetUniformLocation(calProg, "grTuft"), u[11] > 0F ? 1F : 0F, u[11], 0F, 0F);
               GL20.glUniform1i(GL20.glGetUniformLocation(calProg, "grPal"), PAL_UNIT);
               int ts = Math.max(1, Core.tileScale);
               GL20.glUniform2f(GL20.glGetUniformLocation(calProg, "uCalPx"), 32F * ts, 16F * ts);
               org.lwjgl.opengl.GL30.glBindBufferBase(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, 0, acc);
               org.lwjgl.opengl.GL43.glDispatchCompute(CAL_GROUPS, 3, 1);
               org.lwjgl.opengl.GL42.glMemoryBarrier(org.lwjgl.opengl.GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
               int[] s = new int[16];
               GL20.glGetBufferSubData(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, 0L, s);
               org.lwjgl.opengl.GL30.glBindBufferBase(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, 0, 0);
               GL20.glBindBuffer(org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER, 0);
               GL20.glDeleteBuffers(acc);
               GL20.glUseProgram(0);
               float n = CAL_GROUPS * 64F * 1024F;
               for (int t = 0; t < 3; t++) {
                  for (int c = 0; c < 3; c++) {
                     float m = (s[t * 4 + c] & 0xFFFFFFFFL) / n;
                     calMeasured[t][c] = m;
                     g[t][c] = m > 1e-3F ? Math.max(0.5F, Math.min(3F, mean[t][c] / m)) : 1F;
                  }
               }
               Log.info("grass real: colour calibration in " + (System.nanoTime() - t0) / 1000L + " us (" + tc + " us compiling): carpet " + fmt(calMeasured) + " vs art "
                  + fmt(mean) + " -> gain " + fmt(g));
            }
         }
         for (int t = 0; t < 3; t++) {
            System.arraycopy(g[t], 0, gain[t], 0, 3);
         }
         upload1();
         return true;
      }

      /** upload() with the palette bound on its unit (active unit back to 0). */
      private static void upload1() {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + PAL_UNIT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         upload();
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         Texture.lastTextureID = -1;
      }

      static String fmt(float[][] m) {
         StringBuilder b = new StringBuilder();
         for (int r = 0; r < 3; r++) {
            b.append(r == 0 ? "" : " ").append(String.format(java.util.Locale.ROOT, "%.2f/%.2f/%.2f", m[r][0], m[r][1], m[r][2]));
         }
         return b.toString();
      }

      /** Render thread: the palette on PAL_UNIT (active unit back to 0); false until built. */
      static boolean bind() {
         if (!ensure()) {
            return false;
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + PAL_UNIT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         Texture.lastTextureID = -1;
         return true;
      }
   }

   // ------------------------------------------------------------------------------------------------ the field (GLSL)

   /** Field knobs of the frame (game thread writes, render thread reads): G, height, width, lean, keep, ao, max h, reach v / u. */
   static volatile float[] fieldUniforms = new float[13];

   static float[] fieldKnobs() {
      float G = Math.max(4, Math.min(24, Config.GRASS_REAL_DENSITY));
      float hs = Config.GRASS_REAL_HEIGHT_PCT / 100F, ws = Config.GRASS_REAL_WIDTH_PCT / 100F, ls = Config.GRASS_REAL_LEAN_PCT / 100F;
      float tuft = Config.GRASS_REAL_TUFTS ? Math.max(0.1F, Config.GRASS_REAL_TUFT_HEIGHT_PCT / 100F) : 0F;
      float hmax = Math.max(0.34F * 1.5F * 1.2F, 0.72F * 1.2F * tuft) * hs; // tallest tone x clump x blade jitter, or a tuft
      float leanV = 0.92F * hmax * 1.4143F; // the most a lean moves a point along x + y
      float reachV = 2F * hmax + 0.1F; // a blade's top above its root on screen (v), plus the jitter margin
      float reachU = Math.min(0.92F, Math.max((0.5F + 0.15F) * ls, tuft > 0F ? 0.6F + 0.3F * ls : 0F)) * hmax * 1.4143F + 0.05F * ws; // lean across the view (u) + half width
      float back = Math.max(0.3F * hmax, Math.min(leanV, Config.GRASS_REAL_BACK_PCT / 100F * hmax)); // how far behind a ground point a crossing blade can root (along x + y)
      return new float[] {G, hs, ws, ls, 1F, Config.GRASS_REAL_AO_PCT / 100F, hmax, reachV, reachU, leanV, Config.GRASS_REAL_GAIN_PCT / 100F, tuft, back};
   }

   /**
    * The blade field (GLSL 1.30 and up; no other declarations needed but {@code pzgClassAt}-style class map access through
    * {@code grClassRG}, which the including program defines). World units: x, y in squares, z height in squares (3 a level);
    * screen u = x - y, v = x + y - 2z; depth w = x + y + 2z/3 (larger is nearer).
    */
   static final String FIELD = "#define GR_L " + Math.max(2, Math.min(8, Config.GRASS_REAL_LAYERS)) + "\n" + """
      uniform vec4 grField;  // G (cells a square side), height scale, width scale, lean scale
      uniform vec4 grField2; // keep (density), ao, max height, colour gain
      uniform vec4 grReach;  // reach in v (a blade's top above its root), reach in u, lean bound along x + y, reach behind (x + y)
      uniform sampler2D grPal; // 64 x 4: grass light, medium, dark; ground
      uniform vec4 grTuft;   // x: 1 = erosion tufts grown as blades (their sprites hidden), y: tuft height scale, z: 1 = the carpet sways (far wind)
      uint grHash(uint x) { x ^= x >> 16; x *= 0x7feb352dU; x ^= x >> 15; x *= 0x846ca68bU; x ^= x >> 16; return x; }
      float grH01(uint x) { return float(grHash(x) >> 8) * (1.0 / 16777216.0); }
      uint grSeed(int x, int y, uint k) { return grHash(uint(x) * 73856093U ^ uint(y) * 19349663U ^ k * 83492791U); }
      #define grTufts (grTuft.x > 0.5)
      // Voronoi clumps of ~1.3 squares: the blades of a clump share a height, a lean and a tone
      void grClump(vec2 pw, out float hmul, out vec2 lean, out float tone) {
         vec2 c = pw / 1.3; vec2 ic = floor(c); float best = 9.0; vec2 bid = ic;
         for (int oy = -1; oy <= 1; oy++) for (int ox = -1; ox <= 1; ox++) {
            vec2 id = ic + vec2(float(ox), float(oy));
            uint cs = grSeed(int(id.x), int(id.y), 977U);
            vec2 q = id + vec2(grH01(cs), grH01(cs ^ 0x9e3779b9U)) - c; float d = dot(q, q);
            if (d < best) { best = d; bid = id; }
         }
         uint cs = grSeed(int(bid.x), int(bid.y), 1931U);
         float a = grH01(cs) * 6.2831853;
         lean = vec2(cos(a), sin(a)) * (0.06 + 0.26 * grH01(cs ^ 0x51U));
         hmul = (0.75 + 0.5 * grH01(cs ^ 0x77U)) * (1.12 - 0.35 * sqrt(best));
         tone = grH01(cs ^ 0x1234U);
      }
      // where blades root: bits 0-1 the tone (0 light, 1 medium, 2 dark), 4 another natural floor (dirt, sand, gravel, clay: a
      // grass blend piece or a grass overlay may lie on it, the texel decides), 8 an erosion grass tuft stands on it; -1 none
      int grRoot(ivec2 sq) {
         vec2 rg = grClassRG(sq);
         int cls = int(rg.r * 255.0 + 0.5);
         int m = cls & 15;
         if ((cls & 128) != 0) return -1;
         int tb = int(rg.g * 255.0 + 0.5);
         int tuft = (tb & 16) != 0 && grTufts ? 8 : 0;
         if (m == 1) return (tb & 3) | tuft;
         return (m == 2 || m == 3 || m == 4 || m == 8 || m == 9) ? 5 | tuft : -1;
      }
      // the blade of lattice cell g (G x G cells a square): root (world), height h, the tip's offset at rest H, half width
      // (u units), palette base q, facing; false: no blade there (density)
      float grDomQ = -1.0, grDomPh = 0.0; // grCarpet: the wind attribute of the layer that shows most (-1: the ground)
      float grLastClump; // the clump hash of the last grBlade (the sway's phase: a clump sways together)
      bool grBlade(ivec2 g, inout int tone, out vec2 root, out float h, out vec2 H, out float hw, out float q, out float face) {
         bool tuft = (tone & 8) != 0;
         tone &= 3;
         uint seed = grSeed(g.x, g.y, 7U);
         root = vec2(0.0); h = 0.0; H = vec2(0.0); hw = 0.0; q = 0.0; face = 0.0;
         if (grH01(seed ^ 0xd3U) > grField2.x) return false;
         vec2 j = vec2(grH01(seed), grH01(seed ^ 0x9e3779b9U));
         root = (vec2(g) + 0.1 + 0.8 * j) / grField.x;
         // soft borders between the tones: the blade takes the tone of one of the four nearest square centres, by bilinear
         // weight (the grass of two squares mixes blade by blade over a square's width instead of changing at the edge)
         vec2 sc = root - 0.5; vec2 i0 = floor(sc); vec2 fr = sc - i0;
         float r = grH01(seed ^ 0xabcdU);
         float w00 = (1.0 - fr.x) * (1.0 - fr.y), w10 = fr.x * (1.0 - fr.y), w01 = (1.0 - fr.x) * fr.y;
         ivec2 pick = ivec2(i0) + (r < w00 ? ivec2(0) : r < w00 + w10 ? ivec2(1, 0) : r < w00 + w10 + w01 ? ivec2(0, 1) : ivec2(1));
         int tn = grRoot(pick);
         if (tn >= 0 && (tn & 4) == 0) tone = tn & 3;
         float hm, ct; vec2 cl;
         grClump(root, hm, cl, ct);
         grLastClump = ct;
         float baseH = tone == 0 ? 0.16 : (tone == 1 ? 0.24 : 0.34);
         h = baseH * hm * (0.6 + 0.6 * grH01(seed ^ 0x2468U)) * grField.y;
         vec2 l = (cl + (vec2(grH01(seed ^ 0x7777U), grH01(seed ^ 0x7778U)) - 0.5) * 0.24) * grField.w;
         H = l * h;
         hw = 0.5 * (0.034 + 0.018 * grH01(seed ^ 0x8888U)) * grField.z;
         face = abs(cos(grH01(seed ^ 0x6666U) * 3.14159265));
         hw *= mix(0.35, 1.0, face);
         // the blade's colour: a quantile of the art's own pixels (uniform: the carpet has the art's colour spread), nudged by
         // its clump
         q = clamp(grH01(seed ^ 0x4321U) + 0.3 * (ct - 0.5), 0.0, 1.0);
         if (tuft) {
            // an erosion tuft: a sheaf of tall blades round a point near the square's centre, splaying outward, lighter at the top
            vec2 sq = floor(root);
            uint ts = grSeed(int(sq.x), int(sq.y), 4242U);
            vec2 c = sq + 0.5 + (vec2(grH01(ts), grH01(ts ^ 0x55U)) - 0.5) * 0.25;
            vec2 d = root - c; float dl = length(d);
            float R = 0.3 + 0.12 * grH01(ts ^ 0x66U);
            if (dl < R) {
               float k = 1.0 - dl / R;
               h = mix(h, (0.42 + 0.3 * grH01(ts ^ 0x77U)) * (0.75 + 0.25 * k) * (0.8 + 0.4 * grH01(seed ^ 0x2469U)) * grField.y * grTuft.y, smoothstep(0.0, 0.35, k));
               H = (dl > 1e-4 ? d / dl : vec2(0.0)) * (0.25 + 0.35 * (1.0 - k)) * h + l * h * 0.5;
               hw *= 0.85;
               q = clamp(q * 0.7 + 0.3, 0.0, 1.0);
            }
         }
         return h > 0.02;
      }
      // length-preserving quadratic Bezier (Jahrmann & Wimmer): the tip at H across and the rest up, the blade keeps its length
      // the wind: a blade's sway weight at its tip (foliage sway's weight, 0..1 of its amplitude) and its phase step 0..15
      // (a clump sways together); written with the texel (foliage sway's attribute)
      float grSwW(ivec2 g, float h0) { return clamp(h0 / 0.6, 0.0, 1.0) * (0.75 + 0.25 * grH01(grSeed(g.x, g.y, 31U) ^ 0x4444U)); }
      float grPh16(ivec2 g) { return floor(fract(grLastClump * 7.31 + 0.08 * grH01(grSeed(g.x, g.y, 53U) ^ 0x3335U)) * 16.0); }
      // the carpet texel's attribute weight at blade parameter t: grCurve's middle point takes 0.2 of the tip's lean, so a point at t
      // moves 2 t (1 - t) 0.2 + t^2 = 0.4 t + 0.6 t^2 of the tip (t^2 alone gave a blade's lower half half its motion, 2026-12-22)
      float grSwQ(float w, float t) { return floor(clamp(w * t * (0.4 + 0.6 * t), 0.0, 1.0) * 63.0 + 0.5); }
      void grCurve(float h, vec2 H, out vec3 p1, out vec3 p2) {
         float hl = length(H);
         if (hl > 0.92 * h) { H *= 0.92 * h / hl; hl = 0.92 * h; }
         p2 = vec3(H, sqrt(max(h * h - hl * hl, 0.0)));
         p1 = vec3(H * 0.2, p2.z * 0.95);
         float L0 = length(p2), L1 = length(p1) + length(p2 - p1);
         float k = h / max((2.0 * L0 + L1) / 3.0, 1e-4);
         p1 *= k; p2 *= k;
      }
      // the colour of a blade at t (0 root .. 1 tip): its palette from q (dark) to bright, darker toward the root
      vec3 grShade(int tone, float q, float t, float face) {
         vec3 c = textureLod(grPal, vec2(q, (float(tone & 3) + 0.5) * 0.25), 0.0).rgb;
         float s = mix(0.7, 1.15, pow(t, 0.9)) * mix(1.0 - 0.3 * grField2.y, 1.0, smoothstep(0.0, 0.5, t));
         return c * s * mix(0.92, 1.05, face) * grField2.w;
      }
      // the ground between the blades (world point p): the lower layer of a lawn, the art's own middle shades in a value noise of
      // a third of a square, a little darker (dev view 2: the flat palette, for the colour check)
      float grValue(vec2 x) {
         vec2 i = floor(x), f = x - i; f = f * f * (3.0 - 2.0 * f);
         float a = grH01(grSeed(int(i.x), int(i.y), 91U)), b = grH01(grSeed(int(i.x) + 1, int(i.y), 91U));
         float c = grH01(grSeed(int(i.x), int(i.y) + 1, 91U)), d = grH01(grSeed(int(i.x) + 1, int(i.y) + 1, 91U));
         return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
      }
      vec3 grGround(int tone, vec2 p) {
         float n = grValue(p * 3.0);
         vec3 g = textureLod(grPal, vec2(0.2 + 0.5 * n, (float(tone & 3) + 0.5) * 0.25), 0.0).rgb;
         return g * (1.0 - 0.22 * grField2.y) * grField2.w;
      }
      // a blade (root, curve p1 p2, half width hw in u) crossing the view ray of ground point (us, vs): its t, height z and
      // coverage of the pixel (pxU, pxV: px per u / v unit); false: it misses
      bool grHit(vec2 root, vec3 p1, vec3 p2, float hw, float us, float vs, float pxU, float pxV, out float t, out float z, out float cov) {
         t = 0.0; z = 0.0; cov = 0.0;
         float d1 = p1.x + p1.y - 2.0 * p1.z, d2 = p2.x + p2.y - 2.0 * p2.z;
         float A = d2 - 2.0 * d1, B = 2.0 * d1, C = root.x + root.y - vs;
         if (abs(A) < 1e-6) {
            if (abs(B) < 1e-6) return false;
            t = -C / B;
         } else {
            float disc = B * B - 4.0 * A * C;
            if (disc < 0.0) return false;
            float s = sqrt(disc);
            float ta = (-B - s) / (2.0 * A), tb = (-B + s) / (2.0 * A);
            float lo = min(ta, tb), hi = max(ta, tb);
            t = lo >= 0.0 ? lo : hi;
         }
         if (t < 0.0 || t > 1.0) return false;
         float e1 = p1.x - p1.y, e2 = p2.x - p2.y;
         float it = 1.0 - t;
         float ut = root.x - root.y + 2.0 * it * t * e1 + t * t * e2;
         vec2 tg = vec2((2.0 * (it - t) * e1 + 2.0 * t * e2) * pxU, (2.0 * (it - t) * d1 + 2.0 * t * d2) * pxV);
         float tl = length(tg);
         float sy = tl > 1e-6 ? abs(tg.y) / tl : 1.0;
         float dpx = abs(us - ut) * pxU * sy;
         float hpx = hw * pxU * pow(it, 0.8);
         cov = clamp(min(dpx + 0.5, hpx) - max(dpx - 0.5, -hpx), 0.0, 1.0); // a 1 px box over the blade's width
         if (cov <= 0.0) return false;
         z = 2.0 * it * t * p1.z + t * t * p2.z;
         return true;
      }
      // the blades at ground point p: premultiplied unlit colour + coverage of the four highest crossings; partialOk: blades
      // rooted on a partly grassy square (another natural floor) count (a grass texel), else only grass floors root (the
      // tips over a dirt texel behind a lawn); skipSq: no blade roots there (a dirt texel's own square: a dirt patch on a
      // lawn shows the blades of the squares in front of it leaning over, not grass growing through it)
      vec4 grCarpet(vec2 p, bool partialOk, ivec2 skipSq, float pxU, float pxV) {
         float G = grField.x;
         float us = p.x - p.y, vs = p.x + p.y;
         float kHi = floor((vs + grReach.x) * G);
         float kLo = floor((vs - grReach.w) * G) - 2.0; // (grassRealBackPct: blades leaning forward from behind the point)
         float mLo = floor((us - grReach.y) * G) - 1.0, mHi = ceil((us + grReach.y) * G) + 1.0;
         // the GR_L (grassRealLayers) highest crossings, front to back (a pixel where three or four blades overlap shows them all;
         // two layers left a little more ground)
         float zs[GR_L]; float al[GR_L]; vec3 cl[GR_L]; float sq4[GR_L]; float sp4[GR_L];
         for (int i = 0; i < GR_L; i++) { zs[i] = -1.0; al[i] = 0.0; cl[i] = vec3(0.0); sq4[i] = -1.0; sp4[i] = 0.0; }
         ivec2 lastSq = ivec2(-99999); int lastTone = -1;
         for (float k = kHi; k >= kLo; k -= 1.0) {
            // nothing in this row or behind it reaches above the fourth crossing, or the ones above it already cover the pixel
            float zMax = ((k + 1.8) / G - vs + grReach.z) * 0.5;
            if (zMax < zs[GR_L - 1]) break;
            float T = 1.0;
            for (int i = 0; i < GR_L; i++) if (zs[i] > zMax) T *= 1.0 - al[i];
            if (T < 0.002) break;
            float m0 = mLo + abs(mod(mLo + k, 2.0));
            for (float m = m0; m <= mHi; m += 2.0) {
               ivec2 g = ivec2(int((k + m) * 0.5), int((k - m) * 0.5));
               ivec2 sq = ivec2(floor(vec2(g) / G));
               if (sq != lastSq) { lastSq = sq; lastTone = sq == skipSq ? -1 : grRoot(sq); if (lastTone >= 0 && (lastTone & 4) != 0 && !partialOk) lastTone = -1; }
               if (lastTone < 0) continue;
               vec2 root; float h, hw, q, face; vec2 H;
               int bt = lastTone;
               if (!grBlade(g, bt, root, h, H, hw, q, face)) continue;
               vec3 p1, p2;
               grCurve(h, H, p1, p2);
               float t, z, cov;
               if (!grHit(root, p1, p2, hw, us, vs, pxU, pxV, t, z, cov)) continue;
               if (z <= zs[GR_L - 1]) continue;
               vec3 c = grShade(bt, q, t, face);
               float swq = grSwQ(grSwW(g, h), t), swp = grPh16(g);
               int at = GR_L - 1;
               while (at > 0 && z > zs[at - 1]) { zs[at] = zs[at - 1]; al[at] = al[at - 1]; cl[at] = cl[at - 1]; sq4[at] = sq4[at - 1]; sp4[at] = sp4[at - 1]; at--; }
               zs[at] = z; al[at] = cov; cl[at] = c; sq4[at] = swq; sp4[at] = swp;
            }
         }
         // the texel's wind attribute: the layer that shows most (the ground showing most: it stays)
         vec3 col = vec3(0.0); float T = 1.0, best = 0.0;
         grDomQ = -1.0; grDomPh = 0.0;
         for (int i = 0; i < GR_L; i++) {
            float k = T * al[i];
            if (k > best) { best = k; grDomQ = sq4[i]; grDomPh = sp4[i]; }
            col += k * cl[i]; T *= 1.0 - al[i];
         }
         if (T >= best) grDomQ = -1.0;
         return vec4(col, 1.0 - T);
      }
      """;

   /** The colour calibration's sample count: CAL_GROUPS x 64 ground points a tone. */
   static final int CAL_GROUPS = 128;

   /** The calibration pass: a uniform lawn of one tone (the class map replaced), the carpet's albedo summed at random points. */
   static final String CAL_MAIN = """
      layout(std430, binding = 0) buffer Acc { uint acc[]; };
      uniform vec2 uCalPx; // the bake's px per u / v unit
      void main() {
         int tone = int(gl_WorkGroupID.y);
         grCalTone = tone;
         uint s = grHash(gl_GlobalInvocationID.x * 2654435761U ^ uint(tone) * 0x9e3779b9U ^ 0x5bd1e995U);
         vec2 p = vec2(1000.0) + vec2(grH01(s), grH01(s ^ 0x68e31da4U)) * 32.0;
         vec4 cc = grCarpet(p, true, ivec2(-99999), uCalPx.x, uCalPx.y);
         vec3 alb = cc.rgb + (1.0 - cc.a) * grGround(tone, p);
         uvec3 q = uvec3(clamp(alb, 0.0, 4.0) * 1024.0 + 0.5);
         atomicAdd(acc[tone * 4 + 0], q.x);
         atomicAdd(acc[tone * 4 + 1], q.y);
         atomicAdd(acc[tone * 4 + 2], q.z);
      }
      """;

   static String calSource() {
      return "#version 430\nlayout(local_size_x = 64) in;\nint grCalTone = 0;\nvec2 grClassRG(ivec2 sq) { return vec2(1.0 / 255.0, float(grCalTone) / 255.0); }\n"
         + FIELD + CAL_MAIN;
   }

   /**
    * Grass by its colour, for the pieces lying on a floor (their program does not know the sprite): green well over blue and not
    * far under red. The game's grass art has green / blue 2.4 to 3.2, sand 1.31, the cream paving of blends_street_01_16..31 and
    * 48..63 1.18: at the first limit, 1.08, both counted as grass, so cream paving had grass triangles along its edges and sand
    * edges were left out (Discord, 2026-12-24).
    */
   static final float ART_GB = 1.5F, ART_GR = 0.85F;
   static final String ART = "bool grArt(vec3 c) { return c.g > c.b * " + ART_GB + " && c.g > c.r * " + ART_GR + "; }\n";

   /** {@link #ART} for the tests. */
   static boolean grassArt(float r, float g, float b) {
      return g > b * ART_GB && g > r * ART_GR;
   }

   // ------------------------------------------------------------------------------------------------ the carpet (bake)

   static final GroundBake.FloorPatch CARPET = new GroundBake.FloorPatch() {
      @Override
      public String id() {
         return "grassReal";
      }

      @Override
      public int order() {
         return 100;
      }

      @Override
      public boolean active() {
         return on() && farMarch() && Palette.tex != 0;
      }

      @Override
      public boolean wantsAttachedFlag() {
         return true;
      }

      @Override
      public String declarations() {
         return "vec2 grClassRG(ivec2 sq) { return texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).rg; }\n" + ART + FIELD + """
            uniform vec4 grBakeDev; // x: dev view (1 = the carpet's coverage alone)
            vec4 grCarpetTexel(vec4 t) {
               if (t.a <= 0.0) return t;
               int mat = pzgMaterial();
               vec3 art = t.rgb / t.a;
            #if PZG_PIECE == 0
               bool grass = mat == 1;
            #else
               bool grass = grArt(art) && art.g - art.b > 0.05; // (as GrassRaster)
            #endif
               int tone = mat == 1 ? (pzgToneAt(pzgSq) & 3) : 1;
               if (tone > 2) tone = 1;
               float pxU = 1.0 / max(abs(pzgMap.x), 1e-6), pxV = 1.0 / max(abs(pzgMap.z), 1e-6);
               vec4 b = grCarpet(pzgW.xy, grass, grass ? ivec2(-99999) : pzgSq, pxU, pxV);
               vec3 under = grass ? grGround(tone, pzgW.xy) : art;
               if (grBakeDev.x == 1.0) { b = vec4(vec3(b.a), b.a); under = grass ? vec3(0.0, 0.0, 0.3) : vec3(0.3, 0.0, 0.0); }
               if (grBakeDev.x == 2.0 && grass) { b = vec4(0.0); under = textureLod(grPal, vec2(grH01(grSeed(int(pzgW.x * 40.0), int(pzgW.y * 40.0), 5U)), (float(tone) + 0.5) * 0.25), 0.0).rgb; }
            #ifdef PZ_SW_TEX
               // the far field's wind: the blade texels carry foliage sway's attribute (the chunk composite moves them)
               if (grTuft.z > 0.5 && grDomQ > 0.5) { pzSwTexQ = grDomQ; pzSwTexPh = grDomPh; }
            #endif
               return vec4((b.rgb + (1.0 - b.a) * under) * t.a, t.a);
            }
            """;
      }

      @Override
      public String texel() {
         return "grCarpetTexel";
      }

      @Override
      public String[][] samplers() {
         return new String[][] {{"grPal", "" + PAL_UNIT}};
      }

      @Override
      public void bakeStart(int program, FBORenderChunk rc) {
         if (!Palette.bind()) {
            return;
         }
         int[] l = LOCS.computeIfAbsent(program, p -> new int[] {GL20.glGetUniformLocation(p, "grField"), GL20.glGetUniformLocation(p, "grField2"),
            GL20.glGetUniformLocation(p, "grReach"), GL20.glGetUniformLocation(p, "grBakeDev"), GL20.glGetUniformLocation(p, "grTuft")});
         float[] u = fieldUniforms;
         GL20.glUniform4f(l[0], u[0], u[1], u[2], u[3]);
         GL20.glUniform4f(l[1], u[4], u[5], u[6], u[10]);
         GL20.glUniform4f(l[2], u[7], u[8], u[9], u[12]);
         if (l[3] >= 0) {
            GL20.glUniform4f(l[3], Config.DEV_GRASS_REAL_VIEW, 0F, 0F, 0F);
         }
         GL20.glUniform4f(l[4], u[11] > 0F ? 1F : 0F, u[11], CARPET_SWAY ? 1F : 0F, 0F);
         carpetBakes++;
      }
   };

   // ------------------------------------------------------------------------------------------------ the lawns' edges

   /**
    * The edge of the lawns (grassRealEdges): one field for the blades' roots (the raster pass) and the ground under them (the floor
    * program), D in squares, > 0 on grass: the shapes of the map's grass pieces on a floor of another material (GroundTiles.grassPieces,
    * the class map's B and A) and, on bare natural ground, a fringe beside a lawn's square, both bent by world noise so no edge
    * follows the grid. Needs the class map and FIELD (grSeed / grH01).
    */
   static final String EDGE = """
      bool grLawnAt(ivec2 sq) { return (int(texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).r * 255.0 + 0.5) & 143) == 1; }
      bool grBareCls(int c) { int m = c & 15; return (c & 128) == 0 && (m == 2 || m == 3 || m == 4 || m == 8 || m == 9); }
      // a square whose floor is not grass but may show some at its edges: not a lawn, not excluded, no grass lying on it (an
      // overlay sprite: its own texels say where)
      bool grEdgeCls(int c) { return (c & 15) != 1 && (c & 192) == 0; }
      float grVn(vec2 p, uint k) {
         vec2 i = floor(p), f = p - i; f = f * f * (3.0 - 2.0 * f);
         ivec2 q = ivec2(i);
         return mix(mix(grH01(grSeed(q.x, q.y, k)), grH01(grSeed(q.x + 1, q.y, k)), f.x),
                    mix(grH01(grSeed(q.x, q.y + 1, k)), grH01(grSeed(q.x + 1, q.y + 1, k)), f.x), f.y);
      }
      float grEdgeD(ivec2 sq, vec2 f, int cls, out int tone) {
         vec2 ba = texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).ba;
         int e = int(ba.x * 255.0 + 0.5), x = int(ba.y * 255.0 + 0.5);
         tone = min((x >> 1) & 3, 2);
         if ((x & 1) != 0) return 1.0;
         float d = -1.0;
         if (e != 0) {
            if ((e & 1) != 0) d = max(d, 1.0 - f.x - f.y);
            if ((e & 2) != 0) d = max(d, f.x + f.y - 1.0);
            if ((e & 4) != 0) d = max(d, f.y - f.x);
            if ((e & 8) != 0) d = max(d, f.x - f.y);
            if ((e & 16) != 0) d = max(d, 0.14 - f.y);
            if ((e & 32) != 0) d = max(d, 0.14 - f.x);
            if ((e & 64) != 0) d = max(d, f.x - 0.86);
            if ((e & 128) != 0) d = max(d, f.y - 0.86);
         }
         if (grBareCls(cls)) {
            if (f.x < 0.16 && grLawnAt(sq - ivec2(1, 0))) d = max(d, 0.03 - f.x);
            if (f.x > 0.84 && grLawnAt(sq + ivec2(1, 0))) d = max(d, f.x - 0.97);
            if (f.y < 0.16 && grLawnAt(sq - ivec2(0, 1))) d = max(d, 0.03 - f.y);
            if (f.y > 0.84 && grLawnAt(sq + ivec2(0, 1))) d = max(d, f.y - 0.97);
         }
         if (d < -0.2 || d > 0.3) return d;
         vec2 w = vec2(sq) + f;
         return d + (grVn(w * 2.7, 4021U) - 0.5) * 0.16 + (grVn(w * 7.3, 4027U) - 0.5) * 0.08;
      }
      """;

   static final String CLASS_RG = GroundBake.GLSL_CLASS + "vec2 grClassRG(ivec2 sq) { return texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).rg; }\n";

   private static final java.util.HashMap<Integer, int[]> FIELD_LOCS = new java.util.HashMap<>();

   /** Render thread: the field's uniforms and textures (palette, class map) for a program in use. */
   static boolean applyField(int program) {
      if (!Palette.bind() || !GroundBake.bindClassMap()) {
         return false;
      }
      int[] l = FIELD_LOCS.computeIfAbsent(program, p -> new int[] {GL20.glGetUniformLocation(p, "grField"), GL20.glGetUniformLocation(p, "grField2"),
         GL20.glGetUniformLocation(p, "grReach"), GL20.glGetUniformLocation(p, "grPal"), GL20.glGetUniformLocation(p, "pzgClassTex"),
         GL20.glGetUniformLocation(p, "grTuft")});
      float[] u = fieldUniforms;
      GL20.glUniform4f(l[0], u[0], u[1], u[2], u[3]);
      GL20.glUniform4f(l[1], u[4], u[5], u[6], u[10]);
      GL20.glUniform4f(l[2], u[7], u[8], u[9], u[12]);
      GL20.glUniform1i(l[3], PAL_UNIT);
      GL20.glUniform1i(l[4], GroundBake.CLASS_UNIT);
      if (l[5] >= 0) {
         GL20.glUniform4f(l[5], u[11] > 0F ? 1F : 0F, u[11], 0F, 0F);
      }
      return true;
   }

   private static final java.util.concurrent.ConcurrentHashMap<Integer, int[]> LOCS = new java.util.concurrent.ConcurrentHashMap<>();
   private static String lastKnobs = "";

   /** Game thread, Ground.onFrame: the knobs of the frame; a change re-bakes the ground on screen. */
   static void knobs(int playerIndex) {
      float[] k = fieldKnobs();
      String key = Arrays.toString(k);
      if (!key.equals(lastKnobs)) {
         boolean first = lastKnobs.isEmpty();
         lastKnobs = key;
         fieldUniforms = k;
         if (!first && on()) {
            if (Palette.tex != 0) {
               // the colour calibration first (render thread), then the re-bake (paletteJustReady)
               zombie.core.SpriteRenderer.instance.drawGeneric(CAL_DRAWER);
            } else {
               GroundBake.rebakeAll("grassReal knobs", false);
            }
         }
      }
   }

   /** The palette is built on the render thread at the first frame with the key on (drawGeneric). */
   private static final zombie.core.textures.TextureDraw.GenericDrawer PALETTE_DRAWER = new zombie.core.textures.TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         boolean was = Palette.tex != 0;
         Palette.ensure();
         if (!was && Palette.tex != 0) {
            paletteJustReady = true;
         }
      }
   };
   private static final zombie.core.textures.TextureDraw.GenericDrawer CAL_DRAWER = new zombie.core.textures.TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         Palette.calibrate();
         paletteJustReady = true;
      }
   };
   private static volatile boolean paletteJustReady;
   private static boolean paletteQueued;

   static void frame(int playerIndex) {
      frameStart(playerIndex);
      knobs(playerIndex);
      boolean hide = on() && Config.GRASS_REAL_TUFTS && farBaked() && Palette.tex != 0;
      if (hide != HIDE_TUFTS) {
         HIDE_TUFTS = hide;
         GroundBake.rebakeAll("grassReal tufts", false);
      }
      boolean sway = on() && Config.GRASS_REAL_FAR_WIND && farBaked() && Palette.tex != 0 && Sway.frameOn;
      GrassRaster.PATCH_ON = on() && GrassRaster.wanted() && Palette.tex != 0;
      if (sway != CARPET_SWAY) {
         CARPET_SWAY = sway;
         GroundBake.rebakeAll("grassReal far wind", false);
      }
      if (!on()) {
         return;
      }
      if (Palette.tex == 0 && !paletteQueued) {
         paletteQueued = true;
         zombie.core.SpriteRenderer.instance.drawGeneric(PALETTE_DRAWER);
      }
      if (paletteJustReady) {
         paletteJustReady = false;
         GroundBake.rebakeAll("grassReal palette", false);
      }
   }

   static {
      GroundBake.register(CARPET);
      GroundBake.register(GrassRaster.PATCH);
      Ground.onFrame(GrassReal::frame);
   }
}
