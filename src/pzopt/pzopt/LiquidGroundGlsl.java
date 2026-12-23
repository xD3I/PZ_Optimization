package pzopt;

/**
 * Rain water on the ground (liquidGround, pzopt.LiquidGpu): a shallow-water field of 8 texels a square over the 64 squares
 * round the camera, addressed by the square's number (the map does not move). Hollows of the ground fill to the level the
 * game says it has rained, walls hold it, feet and cars push it aside and it runs back. Virtual pipes (Mei 2007).
 */
final class LiquidGroundGlsl {
   private LiquidGroundGlsl() {
   }

   static final int R = 8, N = 512;

   private static float gh(int x, int y) {
      int h = x * 73856093 ^ y * 19349663;
      h ^= h >>> 16;
      h *= 0x7feb352d;
      h ^= h >>> 15;
      h *= 0x846ca68b;
      h ^= h >>> 16;
      return (h >>> 8) / 16777216F;
   }

   private static float gn(float x, float y) {
      int i = (int)Math.floor(x), j = (int)Math.floor(y);
      float f = x - i, g = y - j;
      f = f * f * (3F - 2F * f);
      g = g * g * (3F - 2F * g);
      return (gh(i, j) * (1F - f) + gh(i + 1, j) * f) * (1F - g) + (gh(i, j + 1) * (1F - f) + gh(i + 1, j + 1) * f) * g;
   }

   /** The water over a place at rest (mm), as BED's gbed has it; negative: dry. */
   static float depth(float level, float x, float y) {
      x = x % 4096F;
      y = y % 4096F;
      return level - (34F * gn(x * 0.23F, y * 0.23F) + 16F * gn(x * 0.71F + 7.3F, y * 0.71F + 7.3F) + 5F * gn(x * 2.3F, y * 2.3F) + 1.2F * gn(x * 7.1F, y * 7.1F));
   }

   static final String BED = """
      #define GN 512
      #define GR 8
      float gh(ivec2 p) { uint x = uint(p.x) * 73856093u ^ uint(p.y) * 19349663u; x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return float(x >> 8) / 16777216.0; }
      float gn(vec2 p) { ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f); return mix(mix(gh(i), gh(i + ivec2(1, 0)), f.x), mix(gh(i + ivec2(0, 1)), gh(i + ivec2(1, 1)), f.x), f.y); }
      // the ground (mm): long hollows, small unevenness; w: the square and its fraction, absolute (mod 4096)
      float gbed(vec2 w) { return 34.0 * gn(w * 0.23) + 16.0 * gn(w * 0.71 + 7.3) + 5.0 * gn(w * 2.3) + 1.2 * gn(w * 7.1); }
      """;

   /** The ground under the window, once a new row of squares comes in: without the finest noise, and with it at the texel's middle. */
   static final String BEDS = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in; layout(rg32f, binding = 0) writeonly uniform image2D bd; uniform ivec4 uWin;
      """ + BED + """
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy), s = t / GR; ivec2 a = uWin.xy + ((s - (uWin.xy & 63)) & 63); vec2 w = vec2(a & 4095) + (vec2(t % GR) + 0.5) / float(GR);
         float b = gbed(w); imageStore(bd, t, vec4(b - 1.2 * gn(w * 7.1), b, 0.0, 0.0));
      }
      """;

   /** The raindrops' rings on 4 x 4 squares that repeat: level 0 the slopes of one drop a cell and period, then its smaller copies. */
   static final int RINGS_N = 512, RINGS_LEVELS = 5;
   static final String RINGS = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in; layout(rg16f, binding = 0) writeonly uniform image2D o; layout(binding = 0) uniform sampler2D from; uniform vec4 uGround; uniform int uLevel;
      """ + BED + """
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy); vec2 n = vec2(0.0);
         if (uLevel > 0) { for (int k = 0; k < 4; k++) n += texelFetch(from, t * 2 + ivec2(k & 1, k >> 1), uLevel - 1).rg * 0.25; imageStore(o, t, vec4(n, 0.0, 0.0)); return; }
         vec2 q = (vec2(t) + 0.5) * (12.0 / 512.0); ivec2 c = ivec2(floor(q));
         for (int k = 0; k < 4; k++) {
            ivec2 b = c + ivec2(k & 1, k >> 1) - ivec2(lessThan(fract(q), vec2(0.5))), m12 = (b + 12) % 12; float tt = uGround.x * 1.3 + gh(m12), cy = floor(tt), a = tt - cy; ivec2 e = m12 * 7 + ivec2(int(cy) * 131, int(cy) * 57);
            if (gh(e) > uGround.y) continue; vec2 m = vec2(b) + 0.25 + 0.5 * vec2(gh(e + 3), gh(e + 9)), d = q - m; float l = length(d), w = (l - a * 0.62) * 24.0;
            n += d / max(l, 1e-3) * sin(w) * exp(-w * w * 0.09) * (1.0 - a) * (1.0 - a);
         }
         imageStore(o, t, vec4(n, 0.0, 0.0));
      }
      """;

   static final String STEP = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      layout(std430, binding = 5) readonly buffer B5 { vec4 I[]; };  // pushes: x, y (from the anchor), radius, depth pushed away (mm)
      layout(binding = 0) uniform sampler2D st; layout(binding = 1) uniform sampler2D fl; layout(binding = 2) uniform sampler2D bd;
      layout(std430, binding = 6) writeonly buffer B6 { uint WET[]; };  // the last step a square had water to draw
      uniform uint uStamp;
      layout(rgba16f, binding = 0) writeonly uniform image2D stOut; layout(rgba16f, binding = 1) writeonly uniform image2D flOut;
      uniform ivec4 uWin;     // the window's first square (absolute), floor level, pushes
      uniform ivec4 uAnchor;
      uniform vec4 uGround;   // seconds, water level (mm on the bed's scale), filling a second, the time
      """ + BED + LiquidGlsl.GUST + LiquidWatersGlsl.waters(11, true) + LiquidWatersGlsl.CARRY + """
      uint cell(ivec2 a) { uint w = W[(a.x & 63) | ((a.y & 63) << 6) | ((uWin.z & 7) << 12)]; return (waterCode(a) & 16u) != 0u ? w | 193u : w; }  // (a pool in a room is open too)
      bool open_(uint w) { return (w & 193u) == 193u; }  // known, floor, under the sky
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy), s = t / GR, w0 = uWin.xy & 63; ivec2 a = uWin.xy + ((s - w0) & 63); vec2 f = (vec2(t % GR) + 0.5) / float(GR);
         uint c = cell(a); vec4 S = texelFetch(st, t, 0); vec4 F = texelFetch(fl, t, 0); float dt = uGround.x, bed = texelFetch(bd, t, 0).y, lv = uGround.y; bool deep = bed < -0.5; vec2 own = vec2(a & 1023); if (deep) { lv = WLEVEL; own.x += 0.5; }  // (deep water is kept as the height over its rest: a half float is too coarse for the whole depth)
         if (S.zw != own) { S = vec4(0.0, 0.0, own); F = vec4(0.0); if (deep) S.y = waterBlood(a); else if (open_(c)) S.x = max(0.0, lv - bed); }  // new here: as if it had always been
         if (deep) S.x += WLEVEL - bed;
         if (!open_(c)) { imageStore(stOut, t, vec4(0.0, 0.0, S.zw)); imageStore(flOut, t, vec4(0.0)); return; }
         uint wc = deep ? waterCode(a) : 0u; ivec2 D[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1)); float d = 1.0 / float(GR);
         float dh = 0.0, db = 0.0, sum = 0.0, conc = S.x > 0.01 ? S.y / S.x : 0.0; float carried = 0.0, nh[4]; bool shut[4]; vec4 eddy = deep ? eddies(a, t % GR, uGround.w, wc) : vec4(0.0);
         for (int k = 0; k < 4; k++) {
            ivec2 u = t + D[k], b = a + ivec2(floor((vec2(t % GR + D[k]) + 0.5) / float(GR))); u &= GN - 1; uint q = b == a ? c : cell(b);
            bool wall = b != a && (k == 0 ? (c & 4u) != 0u : k == 1 ? (q & 4u) != 0u : k == 2 ? (c & 2u) != 0u : (q & 2u) != 0u);
            vec4 n = texelFetch(st, u, 0); shut[k] = wall || !open_(q) || ivec2(n.zw) != (b & 1023); float nb = texelFetch(bd, u, 0).y; if (nb < -0.5) n.x = (fract(n.z) > 0.25 ? n.x : 0.0) + WLEVEL - nb; nh[k] = shut[k] ? 0.0 : n.x + nb;
            if (deep) { bool both = !shut[k] && nb < -0.5; carried += carry(k, both, wc, conc, both && n.x > 0.01 ? n.y / n.x : 0.0, S.x, n.x, eddy[k], dt); }
            if (!shut[k]) { vec4 G = texelFetch(fl, u, 0); float in_ = G[k ^ 1]; dh += in_;
               if (deep) { nh[k] += F[k] - G.x - G.y - G.z - G.w; for (int j = 0; j < 4; j++) if (j != (k ^ 1)) nh[k] += texelFetch(fl, (u + D[j]) & (GN - 1), 0)[j ^ 1]; }  // where the neighbour will stand: a deep wave needs both sides of the same moment, or it grows
               db += n.x > 0.01 ? in_ * n.y / n.x : 0.0; }
            dh -= shut[k] ? 0.0 : F[k]; db -= shut[k] ? 0.0 : F[k] * conc;
         }
         float h = max(S.x + dh, 0.0), blood = clamp(S.y + db + carried, 0.0, h);
         if (deep) { vec2 in_ = fellIn(t); blood = min(h, blood + in_.x); h += in_.y; }
         float want = max(0.0, lv - bed); float back = (want - h) * min(1.0, uGround.z * dt); h += back; if (back < 0.0 && !deep) blood *= h / max(h - back, 1e-3); blood *= 1.0 - 0.01 * dt;
         float push = 0.0; vec2 r = vec2(a - uAnchor.xy) + f;
         for (int k = 0; k < uWin.w; k++) { vec4 p = I[k]; vec2 e = r - p.xy; if (p.z < 0.0) { blood = min(h, blood + p.w * dt * exp(-dot(e, e) / (p.z * p.z))); continue; } float q = dot(e, e) / (p.z * p.z); if (q < 6.0) push += p.w * (1.0 - q) * exp(-q); }  // away from the middle, up round it: the volume stays
         float eta = h + bed + push; vec2 wv = uWind.xy * gustAt(uAnchor.xy, r, 0.0); wv *= (wc & 128u) != 0u ? 0.0 : length(wv) * 0.06 / max(h, 3.0); float up[4] = float[4](-wv.x, wv.x, -wv.y, wv.y);  // the wind leans on it (mm a texel)
         for (int k = 0; k < 4; k++) {
            F[k] = shut[k] ? 0.0 : max(0.0, F[k] * exp(-dt * (0.35 + 3.0 / max(h, 0.5))) + dt * dt * 9.81 * (eta - nh[k] + up[k]) * min(h, deep ? WDEEP : 40.0) * 0.001 / (d * d)); sum += F[k];
         }
         F *= sum > 1e-6 ? min(1.0, 0.8 * max(h * 0.99 - 0.02, 0.0) / sum) : 0.0;
         imageStore(stOut, t, vec4(deep ? h + bed - WLEVEL : h, deep ? halfFloat(blood, gh(t + int(uStamp & 1023u) * 7)) : blood, S.zw)); imageStore(flOut, t, F);
         if (h > 0.02) {  // (the picture reads half a texel over the edge)
            ivec2 i = t % GR, e = ivec2(i.x == 0 ? -1 : i.x == GR - 1 ? 1 : 0, i.y == 0 ? -1 : i.y == GR - 1 ? 1 : 0);
            WET[s.x | s.y << 6] = uStamp;
            if (e.x != 0) WET[((s.x + e.x) & 63) | s.y << 6] = uStamp;
            if (e.y != 0) WET[s.x | ((s.y + e.y) & 63) << 6] = uStamp;
            if (e.x != 0 && e.y != 0) WET[((s.x + e.x) & 63) | ((s.y + e.y) & 63) << 6] = uStamp;
         }
      }
      """;

   static final String DRAW_V = "#version 430\n" + LiquidDrawGlsl.VIEW + """
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      layout(std430, binding = 4) readonly buffer B4v { uint LGv[]; };
      layout(std430, binding = 6) readonly buffer B6 { uint WET[]; };
      uniform ivec4 uAnchor; uniform ivec4 uWin; uniform uint uStamp; out vec2 vP; flat out float vLawn;
      void main() {  // a quad a square, the open ones
         ivec2 q = uWin.xy + ivec2(gl_InstanceID & 63, gl_InstanceID >> 6); uint k = uint((q.x & 63) | ((q.y & 63) << 6) | ((uWin.z & 7) << 12)); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vP = vec2(0.0); vLawn = (W[k] & 134217728u) != 0u ? 1.0 : 0.0; if ((W[k] & 193u) != 193u || (W[65536u + k] & 1u) != 0u || (LGv[k] >> 24) < 26u || WET[k & 4095u] != uStamp) return;
         vec3 p = vec3(vec2(q - uAnchor.xy) + c, float(uWin.z) * LEVEL); vP = p.xy; gl_Position = clip(toPx(p), toDepth(p, 0.03));
      }
      """;

   /** With reflections (pzopt.Ssr's pixel-projected keys, as the puddles read them): the head and the lookup come before the rest. */
   static String drawF(boolean ssr) {
      return ssr ? DRAW_F.replaceFirst("#version 430\n", "#version 430 compatibility\n#define PZ_SSR_PPR\n#define MIRROR\n" + java.util.regex.Matcher.quoteReplacement(Ssr.WATER_GLSL.replace("vertColour", "vec4(1.0)")) + "\n") : DRAW_F;
   }

   static final String DRAW_F = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + LiquidDrawGlsl.SHADE + BED + LiquidGlsl.GUST + """
      layout(binding = 0) uniform sampler2D st; layout(binding = 2) uniform sampler2D bd; layout(binding = 3) uniform sampler2D rg; uniform ivec4 uWin; uniform vec4 uGround;  // time, rain, how far the wind has blown (squares, along x - y), dev view
      in vec2 vP; flat in float vLawn; layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      // rings of the raindrops (RINGS): twice, the second turned and smaller
      vec2 rings(ivec2 a) {
         vec2 p = vec2(a & 7) + fract(vP), dx = dFdx(vP) * 0.25, dy = dFdy(vP) * 0.25; vec2 m = textureGrad(rg, vec2(p.y, -p.x) * 0.375 + 0.31, vec2(dx.y, -dx.x) * 1.5, vec2(dy.y, -dy.x) * 1.5).rg;
         return textureGrad(rg, p * 0.25, dx, dy).rg + vec2(-m.y, m.x);
      }
      void main() {
         ivec2 a = ivec2(floor(vP)) + uAnchor.xy; vec2 w = vec2(a & 4095) + fract(vP), x = (vec2(a & 63) + fract(vP)) * float(GR) - 0.5; ivec2 b = ivec2(floor(x)); vec2 f = x - vec2(b); vec4 s = vec4(0.0); vec2 e[2];
         float h[4], ew = 0.0, es = 0.0, lo = 0.0; for (int k = 0; k < 4; k++) { ivec2 o = ivec2(k & 1, k >> 1); vec4 c = texelFetch(st, (b + o) & (GN - 1), 0); vec2 m = mix(1.0 - f, f, vec2(o)), bb = texelFetch(bd, (b + o) & (GN - 1), 0).rg; if (bb.y < -0.5) { bb = vec2(0.0); c = vec4(0.0); } /* (rivers and pools: the game's water pass) */ s += c * m.x * m.y; lo += bb.x * m.x * m.y; h[k] = c.x + bb.y; float q = m.x * m.y * smoothstep(0.03, 0.3, c.x); ew += q; es += q * h[k]; }
         // the surface between the texels is flat, the ground under it is not: the shore follows the ground
         float dep = ew < 0.02 ? 0.0 : min(es / ew - lo - 1.2 * gn(w * 7.1) + 0.2, s.x + 3.0); if (dep <= 0.02) discard;
         float cov = smoothstep(0.0, 1.6, dep); vec2 sl = vec2(mix(h[1] - h[0], h[3] - h[2], f.y), mix(h[2] - h[0], h[3] - h[1], f.x)) * 0.008 * 5.0 * smoothstep(0.5, 3.0, s.x);
         sl += rings(a) * 0.16 * smoothstep(0.3, 2.0, dep); // ripples run downwind, and a gust draws a darker patch over the water as it draws a wave through the grass
         float gu = gustAt(uAnchor.xy, vP, 0.0), rough = 0.2 + length(uWind.xy) * gu * gu * 0.17; vec2 wd = vec2((w.x - w.y) * 3.1 - uGround.z * 2.2, (w.x + w.y) * 1.3 + uGround.x * 0.3); sl += (vec2(gn(wd), gn(wd * 0.83 + 31.7)) - 0.5) * 0.05 * rough;
         vec3 n = normalize(vec3(-sl, 1.0)); int l = uWin.z; vec4 li = lightAt(vP, l); float conc = clamp(s.y / max(s.x, 0.05), 0.0, 1.0);
         vec3 keep = mix(vec3(0.62, 0.63, 0.64), exp(-min(dep, 30.0) * vec3(0.012, 0.010, 0.012)) * vec3(0.52, 0.54, 0.56), smoothstep(0.5, 6.0, dep)) * bloodT(s.y * 1.1);
         vec3 c = li.rgb * vec3(0.20, 0.010, 0.009) * (1.0 - bloodT(s.y * 1.1).g) + gloss(n, li.rgb, 1.0, 0.10) * 1.25; 
      #ifdef MIRROR
         // the scene mirrored in it (the lookup's frame: right on the screen, up, towards the viewer)
         vec3 mi; float mk = pzSsrLookup(vec3((n.x - n.y) * 0.7071, n.z, (n.x + n.y) * 0.7071), vec4(0.0, 1.0, 0.0, min(1.0, 0.08 * rough + 0.3 * uGround.y)), vec4(0.0), vec4(0.0), mi, true);
         mk = clamp(mk * 0.45, 0.0, 0.7) * smoothstep(0.6, 4.0, dep); c = mix(c, mi, mk); keep *= 1.0 - mk;
      #endif
         if (uGround.w > 0.5) { c = vec3(dep * 0.03, s.x * 0.03, conc); keep = vec3(0.0); }
         if (vLawn > 0.5 && uGround.w < 0.5) cov *= 0.12 + 0.88 * smoothstep(-10.0, 5.0, dep - 42.0 * blades(vec2(a & 1023) + fract(vP)));  // the blades stand out of it
         oC = vec4(c * cov, 0.0); oT = vec4(mix(vec3(mix(1.0, 0.80, smoothstep(0.02, 0.4, dep))), keep, cov), 1.0);
      }
      """;
}
