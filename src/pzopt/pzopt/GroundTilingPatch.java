package pzopt;

import java.util.HashMap;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.TextureDraw;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.weather.ClimateManager;

/**
 * Ground without the grid in the chunk bake: the floor-program patch ({@link GroundBake.FloorPatch}) that re-samples every
 * natural floor sprite (whole squares and the blends_natural edge pieces) from its material's art ({@link GroundTileArt})
 * at the texel's world position, with the tiling of {@link GroundTiling} ({@code groundHexTiling}), the macro drift
 * ({@code groundMacroPct}) and the height-blended edges ({@code groundHeightBlend}). Baked: no per-frame cost.
 *
 * <p>Which sprite a fragment belongs to: the stock program fetches the art at {@code texCoord}; the patch finds the table
 * row whose page rect holds it ({@link GroundTileArt#sprites()}) and confirms it with three probe texels of the bound
 * page (an overlay of another page at the same uv fails them and stays stock). The exemplar pixel is exact integer
 * arithmetic from the bake's mapping (GroundBake.mapping's terms), so chunk textures agree texel for texel at their
 * borders; the world position for the cell lattices and noise is local to the chunk origin, whose lattice split the CPU
 * does in double ({@link GroundTiling#origin}).
 */
public final class GroundTilingPatch implements GroundBake.FloorPatch {
   /** The compiled mode's name (the variant's GT_MODE); set by active() before GroundBake asks for id(). */
   static volatile String spec = "hpb";
   static final GroundTilingPatch INSTANCE = new GroundTilingPatch();
   /** Texture units: the sprite table, then the art, Gaussian and LUT arrays. */
   static final int UNIT = 60;

   static {
      GroundBake.register(INSTANCE);
      // the clock anchor harness/ground-tiling/bakecost.py needs to put pzopt-gpusections.out's nanoTime pairs into the
      // alternation's epoch-ms halves
      Log.info("ground tiling: clock nano=" + System.nanoTime() + " epoch_ms=" + System.currentTimeMillis());
   }

   /** Loads the class (registers the patch). */
   public static void init() {
   }

   private GroundTilingPatch() {
   }

   @Override
   public String id() {
      return "tiling" + spec + (GrassRaster.edges() ? "-ng" : "");
   }

   /**
    * The program is specialised to the tiling mode (GT_MODE): with every mode's sampler in one program NVIDIA allocates
    * the registers of the biggest (lap, voronoi) for all of them, which cost the bake ~5 us (gt-bc3). The mode is part
    * of {@link #id()}, so a mode change compiles its own variant.
    */
   @Override
   public String defines() {
      // GT_NO_GRASS: rendered grass draws the lawns' edges (GrassReal.EDGE), so the height blend mixes the other materials only:
      // painted grass spread over the dirt beyond the last blade's root as a flat green band
      return "#define GT_MODE " + Math.max(0, modeIndex(spec)) + "\n#define GT_NO_GRASS " + (GrassRaster.edges() ? 1 : 0);
   }

   // ---------------------------------------------------------------------------------------------- game thread

   static final String[] MODES = {"stock", "hex", "hpb", "bomb", "voronoi", "two", "lap", "ident", "grid", "lookup", "pass"}; // ident (dev): the exemplar at offset 0; grid (dev): the stock texel with the exemplar's square edges (red) and the geometry's (blue)
   private static volatile float[] params = new float[0]; // the frame's uniform values (game thread -> render thread)

   /** The frame's uniform values (GroundBake.bakeKey). */
   static float[] frameValues() {
      return params;
   }
   private static String lastSig = "";
   private static float seasonDry = -1F;
   private static int seasonHour = -1;
   private static boolean kicked;

   static int modeIndex(String name) {
      for (int i = 0; i < MODES.length; i++) {
         if (MODES[i].equalsIgnoreCase(name)) {
            return i;
         }
      }
      return -1;
   }

   @Override
   public boolean active() {
      boolean hex = Ground.on(Ground.K_HEX), height = Ground.on(Ground.K_HEIGHT);
      int macro = Ground.macroPct();
      if (!hex && !height && macro <= 0) {
         return false;
      }
      if (GroundTileArt.artTex == 0) {
         if (!GroundTileArt.failed && !kicked) {
            kicked = true;
            SpriteRenderer.instance.drawGeneric(ART);
         }
         return false;
      }
      int mode = 0;
      String v = Ground.variant();
      if (v != null && hex) {
         // devGroundCycle names: <mode>[+b][+m] (the height blend / the macro at 100 % for that step, else off)
         String[] t = v.split("\\+");
         mode = Math.max(0, modeIndex(t[0]));
         height = false;
         macro = 0;
         for (int i = 1; i < t.length; i++) {
            height |= t[i].equals("b");
            macro = t[i].equals("m") ? 100 : macro;
         }
         spec = MODES[mode];
         if (mode == 0 && !height && macro == 0) {
            return false;
         }
      } else if (hex) {
         mode = modeIndex(Config.DEV_GROUND_TILING_MODE);
         if (mode <= 0) {
            mode = 2;
         }
         spec = MODES[mode];
      } else {
         spec = MODES[0];
      }
      float dry = seasonDryness();
      boolean soft = Config.GROUND_HEIGHT_BLEND_SOFT;
      float[] p = {
         mode, Config.DEV_GROUND_TILING_CELL_PCT / 100F, 0.6F, 7F, 0.5F, // tiling
         // groundHeightBlendSoft: a wider ramp and the height weight negative = the art's height read smoothed (the shader's flag)
         height ? (soft ? 0.18F : 0.12F) : 0F, 0.18F, 1.1F, soft ? -0.35F : 0.35F, // blend: softness (score units), noise amplitude, noise cell (squares), height weight
         0.18F * macro / 100F, 0.3F * dry * macro / 100F, 8F, 24F, // macro: brightness drift, dry patches (season), scales (squares)
         GroundTileArt.DRY_TINT[0], GroundTileArt.DRY_TINT[1], GroundTileArt.DRY_TINT[2],
         seed()};
      String sig = java.util.Arrays.toString(p);
      if (!sig.equals(lastSig)) {
         // (the first time the patch set changes GroundBake re-bakes by itself; a parameter change within it re-bakes here)
         if (!lastSig.isEmpty()) {
            GroundBake.rebakeAll("ground tiling " + MODES[mode] + (height ? " +height" : "") + (macro > 0 ? " +macro" + macro : ""), false);
         }
         lastSig = sig;
      }
      params = p;
      return true;
   }

   /** How much of the macro dryness the season and the day's heat allow (0..1), re-read once a game hour. */
   static float seasonDryness() {
      try {
         int hour = (int)zombie.GameTime.getInstance().getWorldAgeHours();
         if (hour == seasonHour && seasonDry >= 0F) {
            return seasonDry;
         }
         seasonHour = hour;
         ClimateManager cm = ClimateManager.getInstance();
         int season = cm.getSeason() != null ? cm.getSeason().getSeason() : 0;
         float base = switch (season) {
            case 1 -> 0.25F; // spring
            case 2 -> 0.6F; // summer
            case 3 -> 0.9F; // late summer
            case 4 -> 1.0F; // autumn
            case 5 -> 0.7F; // winter
            default -> 0.5F;
         };
         float t = cm.getDayMeanTemperature();
         float d = Math.max(0F, Math.min(1F, base * (1F + 0.025F * (t - 18F))));
         // quantised: a change of a step re-bakes the ground at the lowest priority
         d = Math.round(d * 10F) / 10F;
         if (seasonDry >= 0F && d != seasonDry) {
            GroundBake.rebakeAll("ground macro season", true);
         }
         seasonDry = d;
      } catch (Throwable t) {
         if (seasonDry < 0F) {
            seasonDry = 0.5F;
         }
      }
      return seasonDry;
   }

   /** One seed for the map (every save of it, and every machine, sees the same ground). */
   static float seed() {
      return GroundHash.SEED_TILING & 0xFFFF;
   }

   private static final TextureDraw.GenericDrawer ART = new TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         GroundTileArt.ensure();
         if (GroundTileArt.artTex == 0 && !GroundTileArt.failed) {
            kicked = false; // (not yet: asked again next frame)
         }
      }
   };

   // ---------------------------------------------------------------------------------------------- GLSL

   @Override
   public String declarations() {
      StringBuilder ml = new StringBuilder("const int GT_MAT_LAYER[16] = int[16](");
      for (int i = 0; i < 16; i++) {
         ml.append(i == 0 ? "" : ", ").append(GroundTileArt.MATERIAL_LAYER[i]);
      }
      ml.append(");\nconst int GT_LAYER_MAT[").append(GroundTileArt.LAYERS.length).append("] = int[").append(GroundTileArt.LAYERS.length).append("](");
      for (int i = 0; i < GroundTileArt.LAYERS.length; i++) {
         ml.append(i == 0 ? "" : ", ").append(GroundTileArt.LAYERS[i].material);
      }
      ml.append(");\nconst int GT_CODE_LAYER[64] = int[64](");
      for (int i = 0; i < 64; i++) {
         ml.append(i == 0 ? "" : ", ").append(GroundTileArt.layerOf((i & 15) | (i >> 4) << 4));
      }
      ml.append(");\nconst int GT_LAYER_CLS[").append(GroundTileArt.LAYERS.length).append("] = int[").append(GroundTileArt.LAYERS.length).append("](");
      for (int l = 0; l < GroundTileArt.LAYERS.length; l++) {
         int code = -1;
         for (int i = 0; i < 64 && code < 0; i++) {
            if (GroundTileArt.layerOf((i & 15) | (i >> 4) << 4) == l) {
               code = i;
            }
         }
         ml.append(l == 0 ? "" : ", ").append(code);
      }
      ml.append(");\n");
      return "#define GT_EDGE_SOFT 0.12\n" + GroundTiling.GLSL + ml + GLSL;
   }

   static final String GLSL = """
      #define GT_SPR_N %d
      #define GT_SPR_GRID %d
      uniform sampler2D pzGtSprTex;         // per row: probe colours (texels 0..2), probe page texels (3: x1 y1 x2 y2, 4: x3 y3)
      uniform ivec4 pzGtBakeI;              // x, y: the exemplar pixel of the bake's logical pixel 0 (mod the period); z texels a
                                            //   logical pixel (1, 2); w the grass layers (bits)
      uniform vec4 pzGtBakeF;               // the art-aligned local world position: u = x - y = fragX * x + y, v = x + y = fragY * z + w

      // the drawn sprite's table row, or -1: the page's lookup grid lists the rows whose rect touches the fragment's cell;
      // the rect test and three probe texels of the bound page confirm one (the same uv on another page fails the probes)
      // a table row's code if the fragment is in its rect and the bound page has its three probe texels, else -1; every
      // fetch of the row goes out at once (the rect test no longer gates the probes: two dependent fetch levels fewer)
      int gtSprMatch(int i) {
         vec4 r = texelFetch(pzGtSprTex, ivec2(5, i), 0); // the page rect (uv x0, y0, x1, y1)
         vec4 q = texelFetch(pzGtSprTex, ivec2(3, i), 0), q2 = texelFetch(pzGtSprTex, ivec2(4, i), 0);
         vec4 p0 = texelFetch(pzGtSprTex, ivec2(0, i), 0), p1 = texelFetch(pzGtSprTex, ivec2(1, i), 0), p2 = texelFetch(pzGtSprTex, ivec2(2, i), 0);
         int code = int(texelFetch(pzGtSprTex, ivec2(6, i), 0).x);
         vec4 m = max(abs(texelFetch(DIFFUSE, ivec2(q.xy), 0) - p0), max(abs(texelFetch(DIFFUSE, ivec2(q.zw), 0) - p1), abs(texelFetch(DIFFUSE, ivec2(q2.xy), 0) - p2)));
         bool in_ = texCoord.x >= r.x && texCoord.x < r.z && texCoord.y >= r.y && texCoord.y < r.w;
         return in_ && max(max(m.x, m.y), max(m.z, m.w)) < 0.035 ? code : -1;
      }
      int gtSpriteCode() {
         ivec2 cell = clamp(ivec2(texCoord * float(GT_SPR_GRID)), ivec2(0), ivec2(GT_SPR_GRID - 1));
         vec4 cand = texelFetch(pzGtSprTex, ivec2(cell.x, GT_SPR_N + cell.y), 0);
         if (cand.x < -1.5) {
            for (int i = 0; i < GT_SPR_N; i++) { int c = gtSprMatch(i); if (c >= 0) return c; }
            return -1;
         }
         for (int k = 0; k < 4; k++) {
            int i = int(cand[k]);
            if (i < 0) return -1;
            int c = gtSprMatch(i);
            if (c >= 0) return c;
         }
         return -1;
      }

      // Transitions between natural materials from the class map instead of the map's edge pieces (groundHeightBlend): the
      // material indicator of the four squares round the pixel interpolated bilinearly between their centres (a staircase
      // of squares becomes a smooth line through its corners), a rank bias (grass grows over dirt, dirt over sand), world
      // noise per material and the art's height (the grass blades win over the dirt at the line); the top two scores blend
      // over pzGtBlend.x. The floor and the map's edge pieces evaluate the same field, so the transition is one line
      // whichever piece draws it; an edge piece paints only its own material's share (with its tone), between two tones of
      // one material the stock fade stays.
      int gtRank(int cls) {
         if ((cls & 128) != 0) return -1; // excluded (farmland, player-built)
         int m = cls & 15;
         if (GT_NO_GRASS == 1 && m == 1) return -1;
         return m == 1 ? 5 : (m == 2 || m == 9) ? 3 : m == 8 ? 2 : m == 4 ? 1 : m == 3 ? 0 : -1;
      }
      // classes are material | tone << 4 (the class map's R and G, one fetch a square); -1 for a square that does not blend
      int gtCls(ivec2 sq) {
         vec2 rg = texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).rg;
         int r = int(rg.r * 255.0 + 0.5);
         return gtRank(r) < 0 ? -1 : (r & 15) | (min(int(rg.g * 255.0 + 0.5) & 15, 3) << 4);
      }
      float gtScore(int c, float wc, ivec2 px, vec2 q, ivec2 bi, vec2 bf) {
         int la = GT_CODE_LAYER[c];
         // the art's height, per texel (pzGtBlend.w > 0) or smoothed over 4 x 4 texels (w < 0, groundHeightBlendSoft): per texel it
         // outweighs the field's slope (0.03 a texel against the 0.12 ramp), so each texel flipped whole between the two
         // materials, a dither that zoomed in (4 px a texel at zoom 0.25) drew a saw-toothed border; smoothed, the line keeps
         // its organic bends and grades over a few texels
         float h = la < 0 ? 0.5 : pzGtBlend.w < 0.0 ? gtLapFetch(px, ivec2(0), float(la), 2.0).a : gtFetch(px, ivec2(0), float(la)).a;
         float nz = gtFbm2(q, bi, bf, 31u + uint(c)) - 0.5;
         return wc + 0.06 * float(gtRank(c)) + 2.0 * pzGtBlend.y * nz + abs(pzGtBlend.w) * (h - 0.5);
      }
      void gtTop(int c, float sc, inout int c1, inout float s1, inout int c2, inout float s2) {
         if (sc > s1) { s2 = s1; c2 = c1; s1 = sc; c1 = c; } else if (sc > s2) { s2 = sc; c2 = c; }
      }
      // out: the winner c1 and its weight w1, the runner-up c2 (weight 1 - w1), whether class want is one of the four
      // squares; false if the pixel has one class. Scalars only (a dynamically indexed local array goes to local memory).
      bool gtFieldK(vec2 wLocal, ivec2 px, int init, out int c1, out float w1, out int c2, out int k0, out int k1, out int k2, out int k3) {
         vec2 g = wLocal - 0.5;
         vec2 gf = floor(g);
         vec2 t = g - gf;
         ivec2 i0 = ivec2(gf) + pzGtWorld;
         k0 = gtCls(i0); k1 = gtCls(i0 + ivec2(1, 0)); k2 = gtCls(i0 + ivec2(0, 1)); k3 = gtCls(i0 + ivec2(1, 1));
         c1 = init; c2 = init; w1 = 1.0;
         int r = k0 >= 0 ? k0 : k1 >= 0 ? k1 : k2 >= 0 ? k2 : k3;
         if ((k1 < 0 || k1 == r) && (k2 < 0 || k2 == r) && (k3 < 0 || k3 == r) && (k0 < 0 || k0 == r)) return false;
         float a0 = k0 < 0 ? 0.0 : (1.0 - t.x) * (1.0 - t.y), a1 = k1 < 0 ? 0.0 : t.x * (1.0 - t.y);
         float a2 = k2 < 0 ? 0.0 : (1.0 - t.x) * t.y, a3 = k3 < 0 ? 0.0 : t.x * t.y;
         float inv = 1.0 / (a0 + a1 + a2 + a3);
         ivec2 bi; vec2 bf; gtSplit(pzGtBlend.z, bi, bf);
         vec2 q = wLocal / pzGtBlend.z;
         float s1 = -1e9, s2 = -1e9;
         if (k0 >= 0) gtTop(k0, gtScore(k0, (a0 + (k1 == k0 ? a1 : 0.0) + (k2 == k0 ? a2 : 0.0) + (k3 == k0 ? a3 : 0.0)) * inv, px, q, bi, bf), c1, s1, c2, s2);
         if (k1 >= 0 && k1 != k0) gtTop(k1, gtScore(k1, (a1 + (k2 == k1 ? a2 : 0.0) + (k3 == k1 ? a3 : 0.0)) * inv, px, q, bi, bf), c1, s1, c2, s2);
         if (k2 >= 0 && k2 != k0 && k2 != k1) gtTop(k2, gtScore(k2, (a2 + (k3 == k2 ? a3 : 0.0)) * inv, px, q, bi, bf), c1, s1, c2, s2);
         if (k3 >= 0 && k3 != k0 && k3 != k1 && k3 != k2) gtTop(k3, gtScore(k3, a3 * inv, px, q, bi, bf), c1, s1, c2, s2);
         w1 = clamp(0.5 + (s1 - s2) / pzGtBlend.x, 0.5, 1.0);
         return true;
      }

      vec4 pzGtTexel(vec4 t) {
      #if defined(PZG_PIECE) && PZG_PIECE == 2
         return t; // a grass / erosion overlay or dug soil on the natural floor: stock (with the attached flag only)
      #endif
      #if GT_MODE >= 0
         if (pzGtPeriod.z != GT_MODE) return t; // (a program of another spec: the stock texel until its own is in)
         const int mode = GT_MODE;
      #else
         int mode = pzGtPeriod.z;
      #endif
         if (mode == 10) return t; // dev cost split: the variant's own overhead (no lookup)
         // the world side first, it needs no sprite: the class map, the field and the other class's art go out beside the
         // sprite lookup's fetches instead of after them (the bake's small draws leave too few warps to hide a long chain)
         ivec2 px = gtWrap((ivec2(gl_FragCoord.xy) >> (pzGtBakeI.z - 1)) + pzGtBakeI.xy); // (s = 1 or 2)
         vec2 uv = vec2(gl_FragCoord.x * pzGtBakeF.x + pzGtBakeF.y, gl_FragCoord.y * pzGtBakeF.z + pzGtBakeF.w);
         vec2 wLocal = vec2(uv.y + uv.x, uv.y - uv.x) * 0.5;
         int own = pzgClass & 15;
         int ownCls = own | (min(pzgToneAt(pzgSq), 3) << 4);
         bool blend = pzGtBlend.x > 0.0 && gtRank(pzgClass) >= 0;
         int c1 = ownCls, c2 = ownCls, k0 = -1, k1 = -1, k2 = -1, k3 = -1; float w1 = 1.0;
         bool f = blend && gtFieldK(wLocal, px, ownCls, c1, w1, c2, k0, k1, k2, k3);
         // the other class's art in its own tone, as a floor of the square's material mixes it (an edge piece of it, where
         // the map has one, paints the same share)
         vec4 co = vec4(0.0); float wo = 0.0, go = 0.0;
         if (f && !(c1 == ownCls && w1 >= 1.0)) {
            int co_ = c1 == ownCls ? c2 : c1;
            int lo = GT_CODE_LAYER[co_];
            if (lo >= 0 && co_ != ownCls) {
               co = mode > 0 && mode < 8 ? gtSample(px, wLocal, float(lo), mode) : gtFetch(px, ivec2(0), float(lo));
               wo = c1 == ownCls ? 1.0 - w1 : w1;
               go = ((pzGtBakeI.w >> lo) & 1) != 0 ? 1.0 : 0.0;
            }
         }
         int code = gtSpriteCode();
         if (code < 0) return t;
         if (mode == 9) return vec4(t.rgb * 0.999, t.a); // (9: dev cost split, the lookup alone; kept from folding away)
         int layer = code & 15, kind = code >> 4;
         // an edge piece of class B over the square: B's share of the same field where B is one of the four squares round
         // the pixel; an edge with no such neighbour (hand-placed on the map) keeps the sprite's alpha
         float a = t.a;
         int bCls = GT_LAYER_CLS[layer];
         if (kind != 0 && blend) {
            if (k0 == bCls || k1 == bCls || k2 == bCls || k3 == bCls) {
               a = !f ? 1.0 : c1 == bCls ? w1 : c2 == bCls ? 1.0 - w1 : 0.0;
            } else {
               // (no neighbour of B here: the strip / half reaches past the 2x2 squares; B's share is nil where the field
               // has other classes, else the stock alpha)
               a = f ? 0.0 : t.a;
            }
         }
         if (mode == 8) {
            vec2 q = vec2(px) + 0.5 - vec2(float(pzGtPeriod.x / 4) - 1.0, 0.0);
            float k = float(pzGtPeriod.x / 4), kh = float(pzGtPeriod.y / 4);
            vec2 e = vec2(q.y / kh + q.x / k, q.y / kh - q.x / k) * 0.5;
            vec2 fe = abs(fract(e) - 0.5), fw = abs(fract(wLocal) - 0.5);
            float red = max(fe.x, fe.y) > 0.49 ? 1.0 : 0.0, blue = max(fw.x, fw.y) > 0.49 ? 1.0 : 0.0;
            return vec4(mix(t.rgb, vec3(red, 0.0, blue), max(red, blue) * 0.8), t.a);
         }
         vec4 c = mode > 0 ? gtSample(px, wLocal, float(layer), mode) : (kind == 0 || pzGtBlend.x <= 0.0 ? vec4(t.rgb / max(t.a, 1e-4), t.a) : gtFetch(px, ivec2(0), float(layer)));
         float grassy = ((pzGtBakeI.w >> layer) & 1) != 0 ? 1.0 : 0.0;
         if (kind == 0) {
            if (GT_LAYER_MAT[layer] == own) {
               c.rgb = mix(c.rgb, co.rgb, wo);
               grassy = mix(grassy, go, wo);
            }
            vec3 rgb = gtMacro(c.rgb, wLocal, grassy);
            return vec4(rgb * t.a, t.a);
         }
         vec3 rgb = gtMacro(c.rgb, wLocal, grassy);
         return vec4(rgb * a, a);
      }
      """.formatted(GroundTileArt.SPR_MAX, GroundTileArt.SPR_GRID);

   /**
    * No: the sprite table already tells the floor from its edge pieces, and an overlay is not in it (stock). The per-piece
    * programs cost more than they save (gt-cost15: the floor variant returning the texel at once was 135 vs 63 us a bake;
    * a program switch per attached sprite breaks the SpriteRenderer's batches). -Dpzopt.devGroundTilingAttached=true for the A/B.
    */
   @Override
   public boolean wantsAttachedFlag() {
      return Boolean.getBoolean("pzopt.devGroundTilingAttached");
   }

   @Override
   public String texel() {
      return "pzGtTexel";
   }

   @Override
   public String[][] samplers() {
      return new String[][] {{"pzGtSprTex", "" + UNIT}, {"pzGtArt", "" + (UNIT + 1)}, {"pzGtGauss", "" + (UNIT + 2)}, {"pzGtLut", "" + (UNIT + 3)}};
   }

   // ---------------------------------------------------------------------------------------------- render thread

   private static final class Locs {
      int period, hex, blend, macro, dry, world, oi, of, bakeI, bakeF;
   }

   private static final HashMap<Integer, Locs> LOCS = new HashMap<>();
   private static final int[] OI = new int[4];
   private static final float[] OF = new float[4];

   private static Locs locs(int program) {
      Locs l = LOCS.get(program);
      if (l == null) {
         l = new Locs();
         l.period = GL20.glGetUniformLocation(program, "pzGtPeriod");
         l.hex = GL20.glGetUniformLocation(program, "pzGtHex");
         l.blend = GL20.glGetUniformLocation(program, "pzGtBlend");
         l.macro = GL20.glGetUniformLocation(program, "pzGtMacro");
         l.dry = GL20.glGetUniformLocation(program, "pzGtDryTint");
         l.world = GL20.glGetUniformLocation(program, "pzGtWorld");
         l.oi = GL20.glGetUniformLocation(program, "pzGtOI");
         l.of = GL20.glGetUniformLocation(program, "pzGtOF");
         l.bakeI = GL20.glGetUniformLocation(program, "pzGtBakeI");
         l.bakeF = GL20.glGetUniformLocation(program, "pzGtBakeF");
         LOCS.put(program, l);
      }
      return l;
   }

   @Override
   public void bakeStart(int program, FBORenderChunk rc) {
      float[] p = params;
      if (p.length == 0 || GroundTileArt.artTex == 0 || rc.chunk == null) {
         return;
      }
      Locs l = locs(program);
      int mode = (int)p[0];
      float cell = p[1];
      GL20.glUniform4i(l.period, GroundTileArt.periodW, GroundTileArt.periodH, mode, (int)p[16]);
      GL20.glUniform4f(l.hex, cell, p[2], p[3], p[4]);
      GL20.glUniform4f(l.blend, p[5], p[6], p[7], p[8]);
      GL20.glUniform4f(l.macro, p[9], p[10], p[11], p[12]);
      GL20.glUniform3f(l.dry, p[13], p[14], p[15]);
      int ox = rc.chunk.wx * 8, oy = rc.chunk.wy * 8;
      GL30.glUniform2i(l.world, ox, oy);
      GroundTiling.origin(ox, oy, cell, OI, OF);
      GL20.glUniform4i(l.oi, OI[0], OI[1], OI[2], OI[3]);
      GL20.glUniform4f(l.of, OF[0], OF[1], OF[2], OF[3]);
      // GroundBake.mapping's terms in integers: logical x = fragX / s + (ox - goX), y = fragY / s - yoff
      int ts = Core.tileScale;
      int s = rc.highRes ? 2 : 1;
      int dx = (rc.highRes ? rc.w / 4 : 0) - rc.w / 2;
      int yoff = (rc.getTopLevel() - rc.getMinLevel() + 1) * FBORenderChunk.PIXELS_PER_LEVEL + rc.getMinLevel() * FBORenderChunk.PIXELS_PER_LEVEL
         + zombie.iso.fboRenderChunk.FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel());
      int pw = GroundTileArt.periodW, ph = GroundTileArt.periodH;
      // the art of square (i, j) starts at logical x = 32ts (i - j) - 32ts - 1 relative to its top vertex: the sprite's diamond
      // centre sits one pixel left of the vertex the projection gives (the frame is 128 wide, the diamond 126)
      int offX = Math.floorMod(dx + 256 * ts * (rc.chunk.wx - rc.chunk.wy) + 32 * ts, pw);
      int offY = Math.floorMod(-yoff + 128 * ts * (rc.chunk.wx + rc.chunk.wy), ph);
      GL20.glUniform4i(l.bakeI, offX, offY, s, GroundTileArt.GRASSY);
      float k = 32F * ts;
      GL20.glUniform4f(l.bakeF, 1F / (s * k), (dx + 1F) / k, 1F / (s * 16F * ts), -yoff / (16F * ts));
      GroundTileArt.bind(UNIT);
   }

   /** dev: the uniforms as the next bake will set them. */
   static String describe() {
      float[] p = params;
      return p.length == 0 ? "ground tiling: off" : "ground tiling: mode " + MODES[(int)p[0]] + " cell " + p[1] + " blend " + p[5] + " macro " + p[9] + "/" + p[10]
         + " season dry " + seasonDry + "; " + GroundTileArt.stats();
   }
}
