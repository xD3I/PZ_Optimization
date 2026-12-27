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

   /** The same on a street, which is that much smoother (LiquidStreets.rough): as large a puddle, less deep. */
   static float depth(float level, float x, float y, float rough) {
      return rough * depth(level, x, y);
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

   /** The words of the squares' ground by their number (after `layout(std430, binding = 3) readonly buffer B3 { uint W[]; }`). */
   private static final String LAND = LiquidStreets.GLSL + """
      uint land(ivec2 a) { return W[65536 + ((a.x & 63) | ((a.y & 63) << 6) | ((uWin.z & 7) << 12))]; }
      """;

   /** The ground under the window, once a new row of squares comes in: without the finest noise, and with it at the texel's middle; how rough it is there. */
   static final String BEDS = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in; layout(rgba32f, binding = 0) writeonly uniform image2D bd; uniform ivec4 uWin;
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      """ + BED + LAND + """
      // a street is smoother, its gutters most of all; no step from one of its squares to the next (LiquidStreets.rough)
      float roughAt(ivec2 a, vec2 f) {
         uint g = land(a); if ((g & ROAD) == 0u) return 1.0; vec2 p = f - 0.5, q = abs(p); ivec2 d = ivec2(p.x < 0.0 ? -1 : 1, p.y < 0.0 ? -1 : 1); float sum = 0.0, all_ = 0.0;
         for (int k = 0; k < 4; k++) { ivec2 o = ivec2(k & 1, k >> 1); uint n = land(a + o * d); if ((n & ROAD) == 0u) continue; vec2 m = mix(1.0 - q, q, vec2(o)); sum += m.x * m.y * ROUGH[(n >> 19) & 3u]; all_ += m.x * m.y; }
         return sum / all_;
      }
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy), s = t / GR; ivec2 a = uWin.xy + ((s - (uWin.xy & 63)) & 63); vec2 w = vec2(a & 4095) + (vec2(t % GR) + 0.5) / float(GR);
         float b = gbed(w), k = roughAt(a, w - vec2(a & 4095)); imageStore(bd, t, vec4((b - 1.2 * gn(w * 7.1)) * k, b * k, k, 0.0));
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
      const float RUNOFF = 0.08;  // mm a second on a gutter's square in the heaviest rain
      layout(rgba16f, binding = 0) writeonly uniform image2D stOut; layout(rgba16f, binding = 1) writeonly uniform image2D flOut;
      uniform ivec4 uWin;     // the window's first square (absolute), floor level, pushes
      uniform ivec4 uAnchor;
      uniform vec4 uGround;   // seconds, water level (mm on the bed's scale), filling a second, rain
      layout(r32ui, binding = 2) uniform uimage2D ink; uniform int uInk; uniform float uTime;  // blood the film gave up (LiquidFilmGlsl), 1 / 16777216 mm of this field; whether there may be some
      """ + BED + LiquidGlsl.GUST + LAND + LiquidWatersGlsl.waters(11, true) + LiquidWatersGlsl.CARRY + """
      float dice(ivec2 p) { return gh(p + ivec2(int(uStamp & 1023u) * 53, int(uStamp & 511u) * 97)); }
      // to a value a half float holds, up or down by chance: what a second of rain brings is less than one of its steps
      float half_(float v, float r) { if (v < 1e-4) return v; float u = exp2(floor(log2(v)) - 10.0); return floor(v / u + r * 0.998) * u; }
      uint cell(ivec2 a) { uint w = W[(a.x & 63) | ((a.y & 63) << 6) | ((uWin.z & 7) << 12)]; return (waterCode(a) & 16u) != 0u ? w | 193u : w; }  // (a pool in a room is open too)
      // a fence on an edge of a square (LiquidGlsl.fenceAt): over it into a river or a pond the water runs
      bool rail(ivec2 a, uint w, uint m) { return (w & m << 2) != 0u && ((w & m) == 0u || W[32768 + ((a.x & 63) | ((a.y & 63) << 6) | ((uWin.z & 7) << 12))] >> 28 != 0u); }
      // water of the map that is not simulated (liquidWaters off): it takes what comes
      bool outlet(ivec2 a, uint g) { return (g & 4095u) != 0u && (waterCode(a) & 16u) == 0u; }
      bool open_(uint w) { return (w & 193u) == 193u; }  // known, floor, under the sky
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy), s = t / GR, w0 = uWin.xy & 63; ivec2 a = uWin.xy + ((s - w0) & 63); vec2 f = (vec2(t % GR) + 0.5) / float(GR);
         uint c = cell(a); vec4 S = texelFetch(st, t, 0); vec4 F = texelFetch(fl, t, 0); float dt = uGround.x;
         uint g = land(a); vec4 B = texelFetch(bd, t, 0); bool deep = B.y < -0.5; if (deep) g = 0u; bool road = (g & ROAD) != 0u, gut = gutter(g);
         vec2 id = vec2(a & 1023) + vec2(deep ? 0.5 : road ? 1024.0 : 0.0, 0.0);  // whose water it is, and what of: a half off is deep water, kept as the height over its rest (a half float is too coarse for the whole depth); 1024 more is a street
         if (S.zw != id) { S = vec4(0.0, 0.0, id); F = vec4(0.0); if (deep) S.y = waterBlood(a); else if (open_(c)) S.x = max(0.0, uGround.y * B.z - B.y) + (road ? 6.0 * smoothstep(0.35, 1.0, (0.4 - B.z) * 5.0) * uGround.w * (2.0 - uGround.w) : 0.0); }  // new here: as if it had always been (B.z: 0.2 in a gutter, 0.4 beside it, no step between: a gutter filled by the square lay there as a row of dark tiles)
         if (deep) S.x += WLEVEL - B.y;
         if (!open_(c) || outlet(a, g)) { imageStore(stOut, t, vec4(0.0, 0.0, S.zw)); imageStore(flOut, t, vec4(0.0)); return; }
         float bed = B.y; uint wc = deep ? waterCode(a) : 0u; vec4 eddy = deep ? eddies(a, t % GR, uTime, wc) : vec4(0.0); float carried = 0.0; ivec2 D[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1)); float d = 1.0 / float(GR);
         float dh = 0.0, db = 0.0, sum = 0.0, conc = S.x > 0.01 ? S.y / S.x : 0.0; float nh[4]; bool shut[4], over[4]; vec2 sl = fallOf(g), fall4[4];
         int sk = sinkOf(g); if (sk > 0 && sk < 5) { vec2 e = f - sinkAt(sk).xy; float r = length(e); sl = -e / max(r, 0.12) * 16.0 + vec2(-e.y, e.x) / max(r, 0.12) * 14.0 * exp(-r * r * 14.0); }  // into the grate, turning
         for (int k = 0; k < 4; k++) {
            ivec2 u = t + D[k], b = a + ivec2(floor((vec2(t % GR + D[k]) + 0.5) / float(GR))); u &= GN - 1; uint q = b == a ? c : cell(b);
            bool wall = b != a && (k == 0 ? (c & 4u) != 0u : k == 1 ? (q & 4u) != 0u : k == 2 ? (c & 2u) != 0u : (q & 2u) != 0u);
            if (wall && ((land(a) | land(b)) & 1u) != 0u && rail((k & 1) == 0 ? a : b, (k & 1) == 0 ? c : q, k < 2 ? 4u : 2u)) wall = false;
            uint gq = b == a ? g : land(b); vec4 n = texelFetch(st, u, 0); float nb = texelFetch(bd, u, 0).y; bool nd = nb < -0.5; if (nd) { n.x = (fract(n.z) > 0.25 ? n.x : 0.0) + WLEVEL - nb; gq = 0u; } shut[k] = wall || !open_(q) || (ivec2(n.zw) & 1023) != (b & 1023); nh[k] = shut[k] ? 0.0 : n.x + nb; fall4[k] = b == a ? sl : 0.5 * (sl + fallOf(gq));
            // a kerb: down it goes what stands over the puddles' level, nothing goes up. A river or pond takes what comes.
            bool kerb = b != a && !deep && !nd && ((gq & ROAD) != 0u) != road && (k == 0 ? (g & KERBW) != 0u : k == 1 ? (gq & KERBW) != 0u : k == 2 ? (g & KERBN) != 0u : (gq & KERBN) != 0u); over[k] = kerb && !shut[k];
            if (deep && outlet(b, gq)) { shut[k] = true; nh[k] = 0.0; }  // (a square of the river the window has just reached: draining into it sent a straight wave through the water at every step of the player)
            if (!deep && outlet(b, gq) && !wall) { shut[k] = false; nh[k] = bed - 40.0; dh -= F[k]; db -= F[k] * conc; continue; }
            if (deep) { bool both = !shut[k] && nd; carried += carry(k, both, wc, conc, both && n.x > 0.01 ? n.y / n.x : 0.0, S.x, n.x, eddy[k], dt); }
            if (!shut[k]) { vec4 G = texelFetch(fl, u, 0); float in_ = G[k ^ 1]; dh += in_; db += n.x > 0.01 ? in_ * n.y / n.x : 0.0;
               if (deep) { nh[k] += F[k] - G.x - G.y - G.z - G.w; for (int j = 0; j < 4; j++) if (j != (k ^ 1)) nh[k] += texelFetch(fl, (u + D[j]) & (GN - 1), 0)[j ^ 1]; } }  // where the neighbour will stand: a deep wave needs both sides of the same moment, or it grows
            dh -= shut[k] ? 0.0 : F[k]; db -= shut[k] ? 0.0 : F[k] * conc;
         }
         float h = max(S.x + dh, 0.0), blood = clamp(S.y + db + carried, 0.0, h);
         if (deep) { vec2 in_ = fellIn(t); blood = min(h, blood + in_.x); h += in_.y; }
         float want = max(0.0, (deep ? WLEVEL : uGround.y * B.z) - bed), rate = uGround.z, rain = uGround.w;
         if (road) rate *= want > h ? min(1.0, 2.0 * rain) : (gut ? 2.0 * smoothstep(12.0, 40.0, h) : 0.0) + mix(0.3, gut ? 0.05 : 0.1, min(1.0, 8.0 * rain));  // (the slope drains it: only the rain fills it, little is lost on the way; a dead end does not fill up)
         float back = (want - h) * min(1.0, rate * dt); h += back; if (back < 0.0 && !deep) blood *= h / max(h - back, 1e-3); blood *= 1.0 - 0.01 * dt;
         if (gut) h += rain * (2.0 - rain) * smoothstep(1.0, 6.0, uGround.y) * RUNOFF * dt;  // the rain of the lanes and the pavement
         if (uInk != 0) { uint i = imageLoad(ink, t).x; if (i != 0u) { imageStore(ink, t, uvec4(0u)); float v = float(i) / 16777216.0; h += v; blood += v; } }
         if (sk > 0) { float k = 1.0 - sinkIn(sk, f) * min(1.0, (sk < 5 ? 9.0 : 0.5) * dt); h *= k; blood *= k; }
         if (road) { float r = dice(t); h = half_(h, r); blood = min(half_(blood, r), h); }
         float push = 0.0; vec2 r = vec2(a - uAnchor.xy) + f;
         for (int k = 0; k < uWin.w; k++) { vec4 p = I[k]; vec2 e = r - p.xy; if (p.z < 0.0) { blood = min(h, blood + p.w * dt * exp(-dot(e, e) / (p.z * p.z))); continue; } float q = dot(e, e) / (p.z * p.z); if (q < 6.0) push += p.w * (1.0 - q) * exp(-q); }  // away from the middle, up round it: the volume stays
         float eta = h + bed + push; vec2 wv = uWind.xy * gustAt(uAnchor.xy, r, 0.0); wv *= (wc & 128u) != 0u ? 0.0 : length(wv) * 0.06 / max(h, 3.0); float up[4] = float[4](-wv.x, wv.x, -wv.y, wv.y);  // the wind leans on it (mm a texel)
         for (int k = 0; k < 4; k++) up[k] += dot(fall4[k], vec2(D[k])) * d;
         // on a street the faster the harder it is held (Darcy-Weisbach): under twice the speed of its own waves it runs smoothly, over that it breaks into surges
         float hold = road ? 1.0 / (1.0 + dt * 26.0 * length(vec2(F.y - F.x, F.w - F.z)) * 7.5 / max(h * h, 1.0)) : 1.0;
         float brake = road ? 0.1 + 1.2 / max(h, 0.5) : 0.35 + 3.0 / max(h, 0.5);
         for (int k = 0; k < 4; k++) {
            if (over[k]) { if (road || h < want + 0.5) { F[k] = 0.0; continue; } nh[k] = bed + want; }
            F[k] = shut[k] ? 0.0 : max(0.0, F[k] * exp(-dt * brake) + dt * dt * 9.81 * (eta - nh[k] + up[k]) * min(h, deep ? WDEEP : 40.0) * 0.001 / (d * d)) * hold; sum += F[k];
         }
         F *= sum > 1e-6 ? min(1.0, 0.8 * max(h * 0.99 - 0.02, 0.0) / sum) : 0.0;
         imageStore(stOut, t, vec4(deep ? h + bed - WLEVEL : h, deep ? half_(blood, dice(t)) : blood, S.zw)); imageStore(flOut, t, F);
         if (h > 0.02) {  // (the picture reads half a texel over the edge)
            ivec2 i = t % GR, e = ivec2(i.x == 0 ? -1 : i.x == GR - 1 ? 1 : 0, i.y == 0 ? -1 : i.y == GR - 1 ? 1 : 0);
            WET[s.x | s.y << 6] = uStamp;
            if (e.x != 0) WET[((s.x + e.x) & 63) | s.y << 6] = uStamp;
            if (e.y != 0) WET[s.x | ((s.y + e.y) & 63) << 6] = uStamp;
            if (e.x != 0 && e.y != 0) WET[((s.x + e.x) & 63) | ((s.y + e.y) & 63) << 6] = uStamp;
         }
      }
      """;

   /** A grain that repeats every 128 texels, as slopes about 0.5: what running water is drawn with. */
   static java.nio.ByteBuffer grain() {
      final int n = 128;
      float[] h = new float[n * n];
      for (int o = 4, a = 8; o <= 32; o *= 2, a /= 2) {
         for (int i = 0; i < n * n; i++) {
            float x = (i % n) * o / (float)n, y = (i / n) * o / (float)n, f = x % 1F, g = y % 1F;
            int p = (int)x, q = (int)y, p1 = (p + 1) % o, q1 = (q + 1) % o;
            f = f * f * (3F - 2F * f);
            g = g * g * (3F - 2F * g);
            h[i] += a * ((gh(p + o * 71, q) * (1F - f) + gh(p1 + o * 71, q) * f) * (1F - g) + (gh(p + o * 71, q1) * (1F - f) + gh(p1 + o * 71, q1) * f) * g);
         }
      }
      java.nio.ByteBuffer b = java.nio.ByteBuffer.allocateDirect(n * n * 2);
      for (int i = 0; i < n * n; i++) {
         int x = i % n, y = i / n;
         for (int k = 0; k < 2; k++) {
            float d = k == 0 ? h[y * n + (x + 1) % n] - h[y * n + (x + n - 1) % n] : h[(y + 1) % n * n + x] - h[(y + n - 1) % n * n + x];
            b.put((byte)Math.max(0, Math.min(255, Math.round(127.5F + d * 40F))));
         }
      }
      return b.flip();
   }

   static final String DRAW_V = "#version 430\n" + LiquidDrawGlsl.VIEW + """
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      layout(std430, binding = 4) readonly buffer B4v { uint LGv[]; };
      layout(std430, binding = 6) readonly buffer B6 { uint WET[]; };
      uniform ivec4 uAnchor; uniform ivec4 uWin; uniform uint uStamp; out vec2 vP; flat out float vLawn; flat out ivec2 vStreet; flat out vec2 vFall; flat out ivec3 vBend;
      """ + LAND + """
      // the sides along which a kerb or the water's edge of a street holds a square's water (west, east, north, south); 16: a street
      int sides(ivec2 q, uint g) { uint e = land(q + ivec2(1, 0)), s = land(q + ivec2(0, 1)); bool rd = (g & ROAD) != 0u;
         return int((g & KERBW) != 0u) | int((e & KERBW) != 0u && ((e & ROAD) != 0u) != rd) << 1 | int((g & KERBN) != 0u) << 2 | int((s & KERBN) != 0u && ((s & ROAD) != 0u) != rd) << 3 | int(rd) << 4; }
      bool wetAt(ivec2 q) { return WET[uint((q.x & 63) | ((q.y & 63) << 6))] == uStamp; }
      void main() {  // a quad a square, the open ones
         ivec2 q = uWin.xy + ivec2(gl_InstanceID & 63, gl_InstanceID >> 6); uint k = uint((q.x & 63) | ((q.y & 63) << 6) | ((uWin.z & 7) << 12)); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vP = vec2(0.0); vLawn = (W[k] & 134217728u) != 0u ? 1.0 : 0.0; vStreet = ivec2(0); vFall = vec2(0.0); vBend = ivec3(0); if ((W[k] & 193u) != 193u || (W[65536u + k] & 1u) != 0u || (LGv[k] >> 24) < 26u) return;
         uint g = land(q), bend = uWin.z == 0 ? bendOf(g) : 0u; ivec2 qh = q + ivec2(bend == 2u || bend == 5u && cos(float((g >> 19) & 31u) * 0.19634954) < 0.0 ? 1 : -1, 0), qv = q + ivec2(0, bend == 4u || bend == 5u && sin(float((g >> 19) & 31u) * 0.19634954) < 0.0 ? 1 : -1);
         bool byH = bend == 1u || bend == 2u || bend == 5u, byV = bend > 2u;
         if (byH && ((qh.x - uWin.x) & ~63) != 0 || byV && ((qv.y - uWin.y) & ~63) != 0) { bend = 0u; byH = byV = false; }  // the road there is out of the field
         if (!wetAt(q) && !(byH && wetAt(qh)) && !(byV && wetAt(qv))) return;
         vStreet = ivec2(sides(q, g), sinkOf(g)); vFall = fallOf(byH ? land(qh) : byV ? land(qv) : g);
         if (bend != 0u) vBend = ivec3(int(g), byH ? sides(qh, land(qh)) : 0, byV ? sides(qv, land(qv)) : 0);  // the road beside a slanting kerb
         vec3 p = vec3(vec2(q - uAnchor.xy) + c, float(uWin.z) * LEVEL); vP = p.xy; gl_Position = clip(toPx(p), toDepth(p, 0.03));
      }
      """;

   /** With reflections (pzopt.Ssr's pixel-projected keys, as the puddles read them): the head and the lookup come before the rest. */
   static String drawF(boolean ssr) {
      return ssr ? DRAW_F.replaceFirst("#version 430\n", "#version 430 compatibility\n#define PZ_SSR_PPR\n#define MIRROR\n" + java.util.regex.Matcher.quoteReplacement(Ssr.WATER_GLSL.replace("vertColour", "vec4(1.0)")) + "\n") : DRAW_F;
   }

   static final String DRAW_F = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + LiquidDrawGlsl.SHADE + BED + LiquidGlsl.GUST + LiquidStreets.GLSL + """
      layout(binding = 1) uniform sampler2D fl; layout(binding = 4) uniform sampler2D grain; flat in ivec2 vStreet; flat in vec2 vFall; flat in ivec3 vBend;
      layout(binding = 0) uniform sampler2D st; layout(binding = 2) uniform sampler2D bd; layout(binding = 3) uniform sampler2D rg; uniform ivec4 uWin; uniform vec4 uGround;  // time, rain, how far the wind has blown (squares, along x - y), dev view
      in vec2 vP; flat in float vLawn; layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      // rings of the raindrops (RINGS): twice, the second turned and smaller
      vec2 rings(ivec2 a) {
         vec2 p = vec2(a & 7) + fract(vP), dx = dFdx(vP) * 0.25, dy = dFdy(vP) * 0.25; vec2 m = textureGrad(rg, vec2(p.y, -p.x) * 0.375 + 0.31, vec2(dx.y, -dx.x) * 1.5, vec2(dy.y, -dy.x) * 1.5).rg;
         return textureGrad(rg, p * 0.25, dx, dy).rg + vec2(-m.y, m.x);
      }
      // streaks on running water: a grain carried along, two of them by turns so that neither is pulled out of shape, smeared the way it runs
      vec2 streaks(vec2 w, vec2 v) {
         float s = length(v); vec2 d = v / max(s, 1e-3) * 0.07, r = vec2(0.0), dx = dFdx(vP) * 1.3, dy = dFdy(vP) * 1.3;
         const mat2 TURN = mat2(0.86, 0.51, -0.51, 0.86);  // (off the street's own direction, or the grain is seen to repeat along it)
         for (int k = 0; k < 2; k++) { float c = uGround.x * 0.45 + float(k) * 0.5, p = fract(c), m = 1.0 - abs(2.0 * p - 1.0); m /= sqrt(m * m + (1.0 - m) * (1.0 - m)); vec2 q = w - v * (p - 0.5) * 2.2, at = vec2(0.37, 0.61) * mod(floor(c), 16.0) + float(k) * 0.29;
            for (int i = -2; i < 3; i++) r += m * TURN * (textureGrad(grain, (q + d * float(i)) * TURN * 0.9 + at, dx * TURN, dy * TURN).rg - 0.5); }
         return r * (0.3 + 1.7 * gn(w * vec2(0.83, 0.71) + 3.1)) * 0.75;  // (and here more, there less)
      }
      void main() {
         ivec2 a = ivec2(floor(vP)) + uAnchor.xy, t = a; vec2 w = vec2(a & 4095) + fract(vP), u = fract(vP); int side = vStreet.x; float lawn = vLawn; vec2 rim = vP + vec2(uAnchor.xy - uWin.xy); rim = min(rim, 64.0 - rim); float shore = smoothstep(0.0, 4.0, min(rim.x, rim.y));  // the field's end: a puddle was cut off there
         if (vBend.x != 0) {  // a slanting kerb runs through the square: up to it lies the road's water, as deep as at the square's border, behind it the square's own
            uint g = uint(vBend.x), to = bendOf(g); vec3 kerb = bendLine(g); float d = dot(kerb.xy, u - 0.5) - kerb.z;
            if (d < 0.0) {
               shore *= smoothstep(0.0, 0.05, -d); lawn = 0.0; const float LAST = 1.0 - 0.5 / float(GR); bool h = to < 3u;
               if (to == 5u) { vec2 far = (u - vec2(lessThan(kerb.xy, vec2(0.0)))) / kerb.xy; h = far.x < far.y; u = clamp(u - kerb.xy * min(far.x, far.y), 0.0, 1.0); }  // straight away from the kerb to the border it meets first
               bool less = to == 5u ? (h ? kerb.x : kerb.y) > 0.0 : (to & 1u) == 1u;  // the road is to the west or north
               if (h) { t.x += less ? -1 : 1; u.x = less ? LAST : 1.0 - LAST; side = vBend.y; } else { t.y += less ? -1 : 1; u.y = less ? LAST : 1.0 - LAST; side = vBend.z; }
            }
         }
         vec2 x = (vec2(t & 63) + u) * float(GR) - 0.5; ivec2 b = ivec2(floor(x)); vec2 f = x - vec2(b); vec4 s = vec4(0.0); vec2 e[2];
         float h[4], ew = 0.0, es = 0.0, lo = 0.0, ro = 0.0; vec2 run = vec2(0.0); bool street = (side & 16) != 0; ivec2 s0 = (t & 63) * GR, s1 = s0 + GR - 1;
         for (int k = 0; k < 4; k++) { ivec2 o = ivec2(k & 1, k >> 1), i = b + o;
            if ((side & 15) != 0) { if ((side & 1) != 0) i.x = max(i.x, s0.x); if ((side & 2) != 0) i.x = min(i.x, s1.x); if ((side & 4) != 0) i.y = max(i.y, s0.y); if ((side & 8) != 0) i.y = min(i.y, s1.y); }  // over a kerb it does not go
            i &= GN - 1; vec4 c = texelFetch(st, i, 0), bb = texelFetch(bd, i, 0); vec2 m = mix(1.0 - f, f, vec2(o)); if (bb.y < -0.5) { bb = vec4(0.0, 0.0, 1.0, 0.0); c = vec4(0.0); } /* (rivers and pools: the game's water pass) */ s += c * m.x * m.y; lo += bb.x * m.x * m.y; ro += bb.z * m.x * m.y; if (street) { vec4 q4 = texelFetch(fl, i, 0); run += vec2(q4.y - q4.x, q4.w - q4.z) / max(c.x, 1.0) * m.x * m.y; } h[k] = c.x + bb.y; float q = m.x * m.y * smoothstep(0.03, 0.3, c.x); ew += q; es += q * h[k]; }
         // the surface between the texels is flat, the ground under it is not: the shore follows the ground
         float dep = ew < 0.02 ? 0.0 : min(es / ew - lo - 1.2 * ro * gn(w * 7.1) + 0.2, s.x + 3.0); if (dep <= 0.02) discard;
         float cov = smoothstep(0.0, 1.6, dep); vec2 sl = vec2(mix(h[1] - h[0], h[3] - h[2], f.y), mix(h[2] - h[0], h[3] - h[1], f.x)) * 0.008 * 5.0 * smoothstep(0.5, 3.0, s.x);
         sl += rings(a) * 0.16 * smoothstep(0.3, 2.0, dep); // ripples run downwind, and a gust draws a darker patch over the water as it draws a wave through the grass
         float gu = gustAt(uAnchor.xy, vP, 0.0), rough = 0.2 + length(uWind.xy) * gu * gu * 0.17; vec2 wd = vec2((w.x - w.y) * 3.1 - uGround.z * 2.2, (w.x + w.y) * 1.3 + uGround.x * 0.3); sl += (vec2(gn(wd), gn(wd * 0.83 + 31.7)) - 0.5) * 0.05 * rough;
         if (street) { sl -= vFall * 0.005 * smoothstep(0.5, 3.0, s.x); run *= 7.5; float sp = length(run); if (sp > 0.03) sl += streaks(w, run * min(1.0, 1.2 / sp)) * smoothstep(0.03, 0.2, sp) * smoothstep(0.4, 2.5, dep); }
         if (vStreet.y > 0 && vStreet.y < 5) { vec2 e = fract(vP) - sinkAt(vStreet.y).xy; float r = length(e); sl += e / max(r, 0.02) * (0.10 + 0.12 * sin(atan(e.y, e.x) * 2.0 - 14.0 * sqrt(r) + uGround.x * 7.0)) * exp(-r * r * 9.0) * smoothstep(0.2, 1.5, dep); }  // it turns as it goes down
         vec3 n = normalize(vec3(-sl, 1.0)); int l = uWin.z; vec4 li = lightAt(vP, l); float conc = clamp(s.y / max(s.x, 0.05), 0.0, 1.0);
         vec3 keep = mix(vec3(0.62, 0.63, 0.64), exp(-min(dep, 30.0) * vec3(0.012, 0.010, 0.012)) * vec3(0.52, 0.54, 0.56), smoothstep(0.5, 6.0, dep)) * bloodT(s.y * 1.1);
         vec3 c = li.rgb * vec3(0.20, 0.010, 0.009) * (1.0 - bloodT(s.y * 1.1).g) + gloss(n, li.rgb, 1.0, 0.10) * 1.25; 
      #ifdef MIRROR
         // the scene mirrored in it (the lookup's frame: right on the screen, up, towards the viewer)
         vec3 mi; float mk = pzSsrLookup(vec3((n.x - n.y) * 0.7071, n.z, (n.x + n.y) * 0.7071), vec4(0.0, 1.0, 0.0, min(1.0, 0.08 * rough + 0.3 * uGround.y)), vec4(0.0), vec4(0.0), mi, true);
         mk = clamp(mk * 0.45, 0.0, 0.7) * smoothstep(0.6, 4.0, dep); c = mix(c, mi, mk); keep *= 1.0 - mk;
      #endif
         if (uGround.w > 0.5) { c = vec3(dep * 0.03, s.x * 0.03, conc); keep = vec3(0.0); }
         if (lawn > 0.5 && uGround.w < 0.5) cov *= 0.12 + 0.88 * smoothstep(-10.0, 5.0, dep - 42.0 * blades(vec2(a & 1023) + fract(vP)));  // the blades stand out of it
         oC = vec4(c * cov * shore, 0.0); oT = vec4(mix(vec3(1.0), mix(vec3(mix(1.0, 0.80, smoothstep(0.02, 0.4, dep))), keep, cov), shore), 1.0);
      }
      """;
}
