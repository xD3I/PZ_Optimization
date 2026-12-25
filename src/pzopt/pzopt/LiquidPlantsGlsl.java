package pzopt;

/**
 * Liquid on the 3D plants (pzopt.LiquidPlants, pzopt.RealTrees). A plant is a word a square: its height, how wide its crown is and where it begins, its trunk. Drops
 * that go through a crown are caught by it, the more the farther they go in it; a trunk stops them. What was caught lies on a map of the plant as the camera sees it at
 * rest (it never turns, so a place of the picture is a place of the plant), 64 x 128 texels, its front and its back half apart. The plant's own vertices look it up by
 * where they are at rest, so the blood moves as its leaf moves.
 */
final class LiquidPlantsGlsl {
   private LiquidPlantsGlsl() {
   }

   static final int SLOTS = 192, W = 64, H = 128, WORDS_AT = 98304; // plants with blood on them; texels; where the words begin in LiquidGlsl's W
   static final int RING = 1536, RING_N = 512; // the particles' places the drops off the leaves take (inside the first 2,048: Liquid.FOLD)

   /** The words (after a program's own W and uAnchor). */
   static final String WORDS = """
      // the 3D plants: bits 0-6 the height (dm), 7-12 half the crown's width (5 cm), 13-17 where it begins (of the height), 18-22 the trunk's radius (cm), 23-25 how
      // dense it is, 26-27 its form (0 round, 1 a cone, 2 straight, 3 a vine: bit 28 on the north wall, 29 on the west one), 31: there is one; 30: the crown of the one
      // so many squares away (bits 0-3, 4-7, less 8) hangs over it
      uint plantWord(ivec2 a) { return W[98304 + ((a.x & 63) | ((a.y & 63) << 6))]; }
      uint plantAt(vec2 p, out ivec2 c) {
         c = ivec2(floor(p)); uint w = plantWord(c + uAnchor.xy); if ((w & 0x40000000u) == 0u) return w;
         c += ivec2(int(w & 15u), int(w >> 4 & 15u)) - 8; w = plantWord(c + uAnchor.xy); return (w & 0xC0000000u) == 0x80000000u ? w : 0u;
      }
      float plHigh(uint w) { return float(w & 127u) * 0.1; }
      float plWide(uint w) { return float(w >> 7 & 63u) * 0.05; }
      float plFrom(uint w) { return float(w >> 13 & 31u) / 31.0 * plHigh(w); }
      float plStem(uint w) { return float(w >> 18 & 31u) * 0.01; }
      int plForm(uint w) { return int(w >> 26 & 3u); }
      float plDense(uint w) { float d[8] = float[8](0.15, 0.35, 0.7, 1.2, 2.0, 3.0, 5.0, 8.0); return d[w >> 23 & 7u]; }  // caught a metre
      // how wide the crown is at a height
      float plCrown(uint w, float z) { float b = plFrom(w), t = (z - b) / max(plHigh(w) - b, 0.05), q = 2.0 * t - 1.0; if (t < 0.0 || t > 1.0) return 0.0; int f = plForm(w); if (q < 0.0) q *= 0.75; return plWide(w) * (f == 1 ? 1.0 - 0.9 * t : f == 2 ? 1.0 : sqrt(1.0 - q * q)); }
      """;

   /** LiquidGlsl.COMMON's collision: 0, 96 leaves, 97 the trunk. */
   static final String HIT = """
      uniform int uPlants; bool plFree = false;  // (a drop off a leaf falls past the others)
      int hitPlants(vec3 p0, inout vec3 p, inout vec3 v, float r) {
         if (p.z < 0.02 || p.z > 9.0 || plFree) return 0;
         ivec2 c; uint w = plantAt(p.xy, c); if (w == 0u) return 0;
         vec2 o = vec2(c) + 0.5; vec3 f = vec3(p.xy - o, p.z); float way = length(p - p0);
         if (plForm(w) == 3) {
            if (f.z > plHigh(w) || !((w & 0x10000000u) != 0u && f.y < -0.28 || (w & 0x20000000u) != 0u && f.x < -0.28) || chance(p0) > 1.0 - exp(-5.0 * way)) return 0;
            v *= 0.3; return 96;
         }
         float T = plStem(w), d = length(f.xy);
         if (T > 0.0 && f.z < 0.8 * plHigh(w)) {  // (the step's nearest point to the stem: a thin one is flown past in one)
            vec2 q = p0.xy - o, g = p.xy - p0.xy; float u = clamp(-dot(q, g) / max(dot(g, g), 1e-8), 0.0, 1.0);
            if (length(q + g * u) < T + r && length(q) > T * 0.8) { vec2 n = normalize(q); p = vec3(o + n * (T + 0.003), mix(p0.z, p.z, u)); v *= 0.3; return 97; }
         }
         if (d < plCrown(w, f.z) && chance(p0) < 1.0 - exp(-plDense(w) * way)) { v *= 0.35; return 96; }
         return 0;
      }
      """;

   /** The table: which map a square's plant has, then four numbers a map (its square, when something last moved on it, 1 new 2 being wiped 3 in use, it holds something), then two counters. */
   static final String TABLE = """
      #define PL_SLOTS 192
      #define PL_NONE 0xffffffffu
      ivec2 plRec(int s, int k) { return ivec2((s & 15) * 4 + k, 64 + (s >> 4)); }
      int plScaleOf(uint w) { float h = plHigh(w); return plForm(w) == 3 || h <= 2.7 ? 0 : h <= 4.2 ? 1 : 2; }
      float plScale(int k) { return 1.0 + 0.5 * float(k); }
      """;

   /** Where a place of the plant (from its square's middle, on the ground) is on its map, in texels. */
   static final String PLACE = """
      vec2 plMapAt(vec3 f, float S) { return vec2((f.x - f.y) * 32.0 / S + 32.0, ((f.x + f.y) * 0.5 - 1.2247449 * f.z) * 32.0 / S + 108.8); }
      """;

   /** LiquidFilmGlsl.DEPOSIT, for a drop a plant caught. */
   static final String LAND = TABLE + PLACE + """
      layout(r32ui, binding = 4) coherent uniform uimage2D plTab;
      layout(r32ui, binding = 5) uniform uimage2DArray plDep;  // 1/256 mm: the front half, the back one << 16
      // the plant's map, a new one where it has none; -1: another drop makes it now
      int plantMap(ivec2 a, uint w) {
         ivec2 t = a & 63; uint e = imageLoad(plTab, t).x, key = uint(a.x) & 0xffffu | uint(a.y) << 16;
         if (e != 0u && e != PL_NONE) { int s = int(e & 0xffffu) - 1; if (imageLoad(plTab, plRec(s, 0)).x == key) return s; }
         if (e == PL_NONE || imageAtomicCompSwap(plTab, t, e, PL_NONE) != e) return -1;
         int n = int(imageAtomicAdd(plTab, ivec2(0, 76), 1u) % uint(PL_SLOTS));
         for (int k = 0; k < 32 && imageLoad(plTab, plRec(n, 2)).x != 0u; k++) n = int(imageAtomicAdd(plTab, ivec2(0, 76), 1u) % uint(PL_SLOTS));
         if (imageLoad(plTab, plRec(n, 2)).x != 0u) { uint o = imageLoad(plTab, plRec(n, 0)).x; ivec2 q = ivec2(int(o & 63u), int(o >> 16 & 63u)); uint had = imageLoad(plTab, q).x; if (had != PL_NONE && (had & 0xffffu) == uint(n + 1)) imageStore(plTab, q, uvec4(0u)); }
         imageStore(plTab, plRec(n, 0), uvec4(key)); imageStore(plTab, plRec(n, 1), uvec4(uint(uPages.z))); imageStore(plTab, plRec(n, 2), uvec4(1u)); imageStore(plTab, plRec(n, 3), uvec4(1u));
         memoryBarrierImage(); imageStore(plTab, t, uvec4(uint(n + 1) | uint(plScaleOf(w)) << 17)); return n;
      }
      bool onPlant(vec3 p, vec3 v, float r, bool loose, float seed) {
         ivec2 c; uint w = plantAt(p.xy, c); if (w == 0u) return true;
         int s = plantMap(c + uAnchor.xy, w); if (s < 0) return false;
         float S = plScale(plScaleOf(w)), sp = length(v), R = r * (loose ? 1.5 + min(0.32 * sp, 2.6) : 1.9) * 1.4; vec3 f = vec3(p.xy - vec2(c) - 0.5, p.z); vec2 at = plMapAt(f, S), e = R * vec2(1.4142, 1.2247) * 32.0 / S, g = max(e, vec2(0.75));
         uint h = floatBitsToUint(seed); float mm = 4188.79 * r * r * r * uDep.x / (3.14159 * R * R) * (e.x * e.y) / (g.x * g.y) * (plForm(w) == 3 ? 0.55 : length(f.xy) < plStem(w) + 0.02 ? 1.5 : 2.2), ph = rnd(h) * 6.28, ns = 3.0 + floor(rnd(h) * 4.0);
         bool vine = plForm(w) == 3, front = f.x + f.y >= 0.0; ivec2 a0 = max(ivec2(floor(at - g * 1.4)), ivec2(0)), a1 = min(ivec2(floor(at + g * 1.4)), ivec2(63, 127)); a1 = min(a1, a0 + 15);
         for (int y = a0.y; y <= a1.y; y++) for (int x = a0.x; x <= a1.x; x++) {
            vec2 d = (vec2(x, y) + 0.5 - at) / g; float q = length(d) / (1.0 + 0.25 * sin(atan(d.y, d.x) * ns + ph)), k = 1.0 - smoothstep(0.7, 1.3, q); if (k < 0.02) continue;
            uint am = uint(min(mm * k * 256.0 + 0.5, 4000.0)); imageAtomicAdd(plDep, ivec3(x, y, s), vine ? am * 65537u : front ? am : am << 16);  // (a vine has no back)
         }
         imageStore(plTab, plRec(s, 1), uvec4(uint(uPages.z))); return true;
      }
      """;

   private static final String HEAD = "#version 430\n" + """
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      uniform ivec4 uAnchor;
      """ + WORDS + TABLE + """
      layout(std430, binding = 4) buffer B4 { uint LN, LY, LZ, LP; uint LL[]; };  // the step's dispatch, then map | steps at once << 16
      layout(r32ui, binding = 0) coherent uniform uimage2D plTab;
      uniform ivec4 uNow;   // the film's step, the map of squares' first x, y, this tick
      """;

   /** Which maps to step; the ones whose plant is gone or too far off, and the empty ones, are given up. */
   static final String LIST = HEAD + """
      layout(local_size_x = 64) in;
      uniform int uPass; uniform float uRain;
      void main() {
         int s = int(gl_GlobalInvocationID.x);
         if (uPass == 0) { if (s == 0) { LN = 64u; LY = 0u; LZ = 1u; LP = 0u; } return; }
         if (s >= PL_SLOTS) return;
         uint st = imageLoad(plTab, plRec(s, 2)).x; if (st == 0u) return;
         uint key = imageLoad(plTab, plRec(s, 0)).x, last = imageLoad(plTab, plRec(s, 1)).x, now = uint(uNow.x); ivec2 a = ivec2(int(key & 0xffffu), int(key >> 16)), t = a & 63; uint e = imageLoad(plTab, t).x; bool own = e != PL_NONE && (e & 0xffffu) == uint(s + 1);
         uint w = plantWord(a); bool gone = !own || any(lessThan(a, uNow.yz)) || any(greaterThanEqual(a, uNow.yz + 60)) || (w & 0xC0000000u) != 0x80000000u || plScaleOf(w) != int(e >> 17 & 3u);
         if (gone || st == 3u && imageLoad(plTab, plRec(s, 3)).x == 0u && now - last > 60u) { if (own) imageStore(plTab, t, uvec4(0u)); imageStore(plTab, plRec(s, 2), uvec4(0u)); return; }
         if (st < 3u) imageStore(plTab, plRec(s, 2), uvec4(st + 1u));
         if (st == 1u) imageStore(plTab, t, uvec4(e | 0x10000u));  // (from now on it may be drawn: the step that follows wipes it first)
         uint by = st < 3u || now - last < 60u ? 1u : uRain > 0.0 ? 4u : 16u; if (by > 1u && ((uint(uNow.w) + uint(s)) & (by - 1u)) != 0u) return;
         imageStore(plTab, plRec(s, 3), uvec4(0u)); LL[atomicAdd(LY, 1u)] = uint(s) | by << 16;
      }
      """;

   /**
    * One column of a map: what is wet runs down it (thick runs, thin stays: the stain behind a run), falls off as drops, dries, is thinned by rain and washed off.
    * Texel: wet and dried, of the front half and of the back one (mm).
    */
   static final String STEP = HEAD + """
      layout(local_size_x = 1, local_size_y = 128) in;
      layout(rgba16f, binding = 1) uniform image2DArray plMap;
      layout(r32ui, binding = 2) uniform uimage2DArray plDep;
      layout(std430, binding = 0) buffer B0 { vec4 P[]; }; layout(std430, binding = 1) buffer B1 { vec4 V[]; }; layout(std430, binding = 2) buffer B2 { vec4 X[]; };
      uniform vec4 uPl;  // seconds, rain (mm a second), seconds to dry, whether drops may fall (the particles are stepped)
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return x; }
      float h3(ivec3 p) { return float(hashu(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u ^ uint(p.z) * 83492791u) >> 8) / 16777216.0; }
      shared vec4 C[128]; shared uint sAny, sHas, sMove; bool gStem = false;
      vec2 runs(int y, vec2 pin, float k) { if (y < 0) return vec2(0.0); vec2 o = max(vec2(C[y].x, C[y].z) - pin, vec2(0.0)); return o * min(o * k, vec2(0.45)); }
      // what stays where it is: some columns lead it down, others hold it
      vec2 pinAt(ivec2 t, int s) { float a = h3(ivec3(t.x, 7, s)), b = h3(ivec3(t.x, 7, s + 977)); return (gStem ? vec2(0.06) + 0.40 * vec2(a * a, b * b) : vec2(0.07) + 0.55 * vec2(a * a, b * b) + 0.10 * h3(ivec3(t.x, t.y / 5, s))) / (1.0 + 24.0 * uPl.y); }
      void main() {
         uint l = LL[gl_WorkGroupID.y]; int s = int(l & 0xffffu), y = int(gl_LocalInvocationID.y); float dt = uPl.x * float(l >> 16); ivec3 at = ivec3(int(gl_WorkGroupID.x), y, s);
         uint st = imageLoad(plTab, plRec(s, 2)).x, key = imageLoad(plTab, plRec(s, 0)).x; ivec2 a = ivec2(int(key & 0xffffu), int(key >> 16));
         vec4 c = st == 2u ? vec4(0.0) : imageLoad(plMap, at); uint d = imageLoad(plDep, at).x; if (d != 0u) { imageStore(plDep, at, uvec4(0u)); c.x += float(d & 0xffffu) / 256.0; c.z += float(d >> 16) / 256.0; }
         C[y] = c; if (y == 0) { sAny = 0u; sHas = 0u; sMove = 0u; } memoryBarrierShared(); barrier();
         if (c.x + c.y + c.z + c.w > 0.0) atomicOr(sAny, 1u); memoryBarrierShared(); barrier();
         if (sAny == 0u) { if (st == 2u) imageStore(plMap, at, vec4(0.0)); return; }
         uint w = plantWord(a); float S = plScale(plScaleOf(w)), A = (float(at.x) - 31.5) * S / 32.0, B = (float(y) - 108.3) * S / 32.0, T = plStem(w), R = plWide(w); bool vine = plForm(w) == 3;
         // the depth of what is seen there: the trunk's face, or somewhere in the crown's half; and with it the height
         bool stem = gStem = T > 0.0 && abs(A) < 1.42 * T && -B / 1.2247449 < plFrom(w) + 0.3; float D = vine ? -0.5 : stem ? 1.4142 * T : 0.55 * R; float z = (0.5 * D - B) / 1.2247449, k = (stem ? 16.0 : 11.0) * dt;
         vec2 q = runs(y, pinAt(at.xy, s), k), from = runs(y - 1, pinAt(at.xy - ivec2(0, 1), s), k); vec2 wet = vec2(c.x, c.z), dry = vec2(c.y, c.w);
         bool foot = z < 0.03; if (z < -0.03) from = vec2(0.0);
         wet += from - q; if (max(q.x, q.y) > 2e-3) atomicOr(sMove, 1u);
         // off it: at the foot, and where a leaf holds more than it can
         float r1 = h3(ivec3(at.xy * 7 + s, uNow.x)); bool fall = !stem && !foot && !vine && wet.x > 0.24 && r1 < dt * 1.6 * min(wet.x, 1.5);
         if (foot && q.x > 0.0) fall = r1 < q.x * 6.0;
         if (fall) {
            if (!foot) wet.x *= 0.45;
            if (uPl.w > 0.5) { uint n = 1536u + imageAtomicAdd(plTab, ivec2(1, 76), 1u) % 512u; if (P[n].w <= 0.0) { float r2 = h3(ivec3(at.yx * 13 + s, uNow.x + 5)); vec2 o = vec2(a - uAnchor.xy) + 0.5;
               P[n] = vec4(o.x + (D + A) * 0.5, o.y + (D - A) * 0.5, max(z, 0.02), 3.0); V[n] = vec4(0.0, 0.0, -0.05, 2.0); X[n] = vec4(foot ? 0.0045 : 0.0030 + 0.0018 * r2, 0.0, r2, -1.0); } }
         }
         bool sky = false; { uint g = W[(a.x & 63) | ((a.y & 63) << 6)]; sky = (g & 64u) != 0u; }
         float rain = sky ? uPl.y : 0.0;
         if (rain > 0.0) { vec2 up = dry * min(1.0, rain * 0.25 * dt); dry -= up; wet += up; wet *= exp(-rain * 0.25 * dt); wet = max(wet - 0.002 * rain * dt, vec2(0.0)); }
         else { vec2 m = min(wet, (wet + 0.04) * dt / (0.35 * uPl.z)); wet -= m; dry = min(dry + m, vec2(3.0)); }
         if (dot(wet + dry, vec2(1.0)) < 0.004) { wet = dry = vec2(0.0); } else atomicOr(sHas, 1u);
         imageStore(plMap, at, vec4(wet.x, dry.x, wet.y, dry.y));
         memoryBarrierShared(); barrier();
         if (y == 0) { if (sHas != 0u) imageStore(plTab, plRec(s, 3), uvec4(1u)); if (sMove != 0u) imageStore(plTab, plRec(s, 1), uvec4(uint(uNow.x))); }
      }
      """;

   // ------------------------------------------------------------------------------------------------------------- the falling rain

   /** Before LiquidRainGlsl's programs: a crown stops the drops over it, all but some (after the drop's own words). */
   static final String CANOPY = WORDS + """
      // where a drop over p ends in a crown: its height, or -1
      float canopy(vec2 p, float u) {
         ivec2 c; uint w = plantAt(p, c); if (w == 0u || plForm(w) == 3) return -1.0;
         float h = plHigh(w), R = plWide(w), b = plFrom(w), d = length(p - vec2(c) - 0.5) / max(R, 0.05); if (h < 0.8 || d >= 1.0) return -1.0;
         int f = plForm(w); float top = f == 1 ? b + (h - b) * (1.0 - d) / 0.9 : f == 2 ? h : b + (h - b) * 0.5 * (1.0 + sqrt(1.0 - d * d)), low = f == 0 ? b + (h - b) * 0.5 * (1.0 - sqrt(1.0 - d * d)) : b, in_ = -log(1.0 - 0.92 * u) / plDense(w);
         top = min(top, h); return in_ < top - low ? top - in_ : -1.0;
      }
      """;

   // ----------------------------------------------------------------------------------------------------- drops off the leaves (OpenGL 3.3)

   /**
    * What the rain left on a crown falls off it, drop by drop, during the rain and for a while after it: closed form as the rain itself. A row for some part of a
    * crown, eight drops a row. RealTreesGlsl's space.
    */
   static final String DRIP_V = "#version 330\n" + """
      layout(location = 4) in vec4 iFoot;   // x, y, z of the foot, the plant's height
      layout(location = 5) in vec4 iCrown;  // half its width, where it begins (m), how much falls 0..1, seed
      layout(location = 6) in vec4 iLight;
      uniform vec4 uView; uniform vec4 uDepth; uniform vec4 uWind; uniform vec4 uPx;  // px of the screen: a unit of x - y, a unit of (x + y) / 2 - 1.2247 z; its size
      out vec2 vQ; flat out vec4 vA; flat out vec4 vL;
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; return x ^ (x >> 16); }
      float rnd(inout uint s) { s = hashu(s + 0x9e3779b9u); return float(s >> 8) / 16777216.0; }
      vec2 px(vec3 g) { return vec2(g.x - g.y, (g.x + g.y) * 0.5 - g.z * 1.2247449) * uPx.xy; }
      void main() {
         int k = gl_InstanceID & 7; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0; gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec4(0.0);
         uint s = hashu(floatBitsToUint(iCrown.w) + uint(k) * 7919u); float T = 1.1 + 1.3 * rnd(s), n = uWind.w / T + rnd(s), cyc = floor(n); s = hashu(s + uint(int(cyc)) * 104729u); if (rnd(s) > iCrown.z) return;
         float a = rnd(s) * 6.2831853, r = iCrown.x * 0.92 * sqrt(rnd(s)), z0 = mix(iCrown.y, iFoot.w, 0.12 + 0.35 * rnd(s)), t = (n - cyc) * T, tf = sqrt(z0 / 4.905);
         vec3 p = vec3(iFoot.xy + vec2(cos(a), sin(a)) * r, iFoot.z), w = vec3(uWind.xy * 0.10, 0.0); vL = iLight; vec2 at, h2;
         float d;
         if (t < tf) {
            p += w * t * t; p.z += z0 - 4.905 * t * t; vec3 b = p - vec3(w.xy * 2.0 * t, -9.81 * t) / 50.0; vec2 A = px(p), E = px(b), q = A - E; float len = max(length(q), 1e-3), R = max(0.0085 * uPx.x * 1.4142, 0.75); vec2 dir = q / len, nor = vec2(-dir.y, dir.x); h2 = vec2(len * 0.5 + R + 1.0, R + 1.0);
            vQ = c * h2; vA = vec4(len * 0.5, R, min(1.0, 0.0085 * uPx.x * 1.4142 / 0.75), 0.0); at = (A + E) * 0.5 + dir * vQ.x + nor * vQ.y;
         } else {
            t -= tf; if (t > 0.22) return; p += w * tf * tf; float R = 0.02 + 0.30 * t; vQ = c * (R + 0.03) / R; vA = vec4(R, max(0.14, 1.4 / (R * uPx.x)), 1.0 - t / 0.22, 1.0); at = px(p + vec3(c * (R + 0.03), 0.006));
         }
         gl_Position = vec4(at / uPx.xy * uView.xy + uView.zw, clamp(uDepth.x + (p.x + p.y) * uDepth.y + p.z * uDepth.z - uPx.z, 0.0, 1.0) * 2.0 - 1.0, 1.0);
      }
      """;

   static final String DRIP_F = "#version 330\n" + """
      in vec2 vQ; flat in vec4 vA; flat in vec4 vL; out vec4 oCol;
      void main() {
         float cov = vA.w > 0.5 ? (1.0 - smoothstep(0.0, vA.y, abs(length(vQ) - 1.0))) * vA.z * 0.45 : clamp(vA.y - length(vec2(vQ.x - clamp(vQ.x, -vA.x, vA.x), vQ.y)) + 0.5, 0.0, 1.0) * vA.z * 0.62;
         cov *= vL.a; if (cov < 0.004) discard;
         oCol = vec4(vL.rgb * vec3(0.92, 0.97, 1.0), cov);
      }
      """;
}
