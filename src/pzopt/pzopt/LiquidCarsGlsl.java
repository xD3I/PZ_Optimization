package pzopt;

/**
 * Liquid on vehicles (liquidCars, pzopt.LiquidCars). A car's body is five height maps seen square on (top, the two sides, front, rear),
 * baked from its own model in the chassis frame G (metres; x to one side, y up, z forward), side by side in one layer of an array: a chart
 * each. The blood lies on the same charts as a film like the floor's (depth, blood in it, stain, how far it has set). Every place of the
 * body belongs to the chart its normal faces most, so the charts never hold the same place twice and a drawing just adds them up.
 */
final class LiquidCarsGlsl {
   private LiquidCarsGlsl() {
   }

   static final int SLOTS = 8, VEC = 9, W = 448, H = 384, BW = W / 8, BH = H / 8;

   /** The cars' frames and their charts; s: the car's place in the frame's list, not its layer. */
   static final String CARS = "#define CAR_W " + W + "\n#define CAR_H " + H + "\n#define CAR_BW " + BW + "\n" + """
      // nine vectors a car: its origin (from the anchor), layer | the frame's x, y, z axes in the world, with half the width, the charts' bottom,
      // their rear end | their top, their front end, texels a metre, the ground | speed in the world, the underside | the pull in G, how fast it
      // goes through the air | the air against it in G, out in the rain | what a washing leaves in front, behind, on the x side, on the other
      uniform int uShN; uniform vec4 uSh[72];
      layout(binding = 8) uniform sampler2DArray carShape;  // height, the normal along the chart's two axes, there is something
      vec3 carIn(int s, vec3 p) { vec3 d = p - uSh[s * 9].xyz; return vec3(dot(d, uSh[s * 9 + 1].xyz), dot(d, uSh[s * 9 + 2].xyz), dot(d, uSh[s * 9 + 3].xyz)); }
      vec3 carTurn(int s, vec3 v) { return vec3(dot(v, uSh[s * 9 + 1].xyz), dot(v, uSh[s * 9 + 2].xyz), dot(v, uSh[s * 9 + 3].xyz)); }
      vec3 carBack(int s, vec3 v) { return v.x * uSh[s * 9 + 1].xyz + v.y * uSh[s * 9 + 2].xyz + v.z * uSh[s * 9 + 3].xyz; }
      int carLayer(int s) { return int(uSh[s * 9].w + 0.5); }
      vec3 chartA(int k) { return k < 3 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0); }
      vec3 chartB(int k) { return k == 0 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, -1.0, 0.0); }
      vec3 chartN(int k) { return k == 0 ? vec3(0.0, 1.0, 0.0) : k == 1 ? vec3(1.0, 0.0, 0.0) : k == 2 ? vec3(-1.0, 0.0, 0.0) : k == 3 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 0.0, -1.0); }
      // a chart's rectangle in the layer (texels): x, y, width, height
      ivec4 chartRect(int s, int k) {
         float S = uSh[s * 9 + 4].z; int l = int((uSh[s * 9 + 4].y - uSh[s * 9 + 3].w) * S), w = int(2.0 * uSh[s * 9 + 1].w * S), h = int((uSh[s * 9 + 4].x - uSh[s * 9 + 2].w) * S);
         return k == 0 ? ivec4(0, 0, l, w) : k == 1 ? ivec4(0, w, l, h) : k == 2 ? ivec4(0, w + h, l, h) : k == 3 ? ivec4(l, 0, w, h) : ivec4(l, h, w, h);
      }
      vec2 chartAt(int s, int k, vec3 g) {
         float S = uSh[s * 9 + 4].z; ivec4 r = chartRect(s, k);
         return vec2(r.xy) + S * vec2(k < 3 ? g.z - uSh[s * 9 + 3].w : g.x + uSh[s * 9 + 1].w, k == 0 ? g.x + uSh[s * 9 + 1].w : uSh[s * 9 + 4].x - g.y);
      }
      vec3 chartPos(int s, int k, vec2 t, float h) {
         float S = uSh[s * 9 + 4].z; ivec4 r = chartRect(s, k); vec2 q = (t - vec2(r.xy)) / S;
         float a = q.x + (k < 3 ? uSh[s * 9 + 3].w : -uSh[s * 9 + 1].w), b = k == 0 ? q.y - uSh[s * 9 + 1].w : uSh[s * 9 + 4].x - q.y;
         return k == 0 ? vec3(b, h, a) : k == 1 ? vec3(h, b, a) : k == 2 ? vec3(-h, b, a) : k == 3 ? vec3(a, b, h) : vec3(a, b, -h);
      }
      bool inRect(ivec4 r, ivec2 t) { return t.x >= r.x && t.y >= r.y && t.x < r.x + r.z && t.y < r.y + r.w; }
      vec4 carTexel(int s, int k, ivec2 t) { return inRect(chartRect(s, k), t) ? texelFetch(carShape, ivec3(t, carLayer(s)), 0) : vec4(0.0); }
      vec3 carNormal(int k, vec4 m) { return normalize(chartA(k) * m.y + chartB(k) * m.z + chartN(k) * sqrt(max(0.0, 1.0 - m.y * m.y - m.z * m.z))); }
      int ownerOf(vec3 n) { vec3 a = abs(n); return n.y >= max(a.x, a.z) ? 0 : a.x >= a.z ? (n.x > 0.0 ? 1 : 2) : n.z > 0.0 ? 3 : 4; }
      vec4 carAt(int s, int k, vec3 g) { return carTexel(s, k, ivec2(floor(chartAt(s, k, g)))); }
      bool owned(int k, vec4 m) { return m.w > 0.5 && ownerOf(carNormal(k, m)) == k; }
      // the owned texel of the body at a place, other than chart `not`: true and where
      bool carFind(int s, int not, vec3 g, float reach, out int k, out ivec2 t) {
         for (k = 0; k < 5; k++) { if (k == not) continue; t = ivec2(floor(chartAt(s, k, g))); vec4 m = carTexel(s, k, t); if (owned(k, m) && abs(m.x - dot(g, chartN(k))) < reach) return true; }
         k = 0; t = ivec2(0); return false;
      }
      """;

   /** A drop against the cars: inside the body it goes back out by the face it came through. 0, or 16 + 8 car + chart. */
   static final String HIT = """
      int hitCars(vec3 p0, inout vec3 p, inout vec3 v, float r, float rest, float fric) {
         for (int s = 0; s < uShN; s++) {
            vec3 g = carIn(s, p); if (abs(g.x) > uSh[s * 9 + 1].w || g.z < uSh[s * 9 + 3].w || g.z > uSh[s * 9 + 4].y || g.y > uSh[s * 9 + 4].x || g.y < uSh[s * 9 + 5].w) continue;
            vec3 g0 = carIn(s, p0 + uSh[s * 9 + 5].xyz * uStep.x);  // where it was, seen from the car
            float best = 1e9, far_ = 1e9; int k1 = -1, k2 = -1; vec4 m1 = vec4(0.0), m2 = vec4(0.0); bool in_ = true;
            for (int k = 0; k < 5 && in_; k++) {
               vec4 m = carAt(s, k, g); float d = m.x - dot(g, chartN(k)); if (m.w < 0.5 || d < -r) { in_ = false; break; }
               float e = d * max(dot(carNormal(k, m), chartN(k)), 0.3);
               vec4 b = carAt(s, k, g0); bool from = b.w < 0.5 || b.x - dot(g0, chartN(k)) < 0.03;
               if (from && e < best) { best = e; k1 = k; m1 = m; } if (e < far_) { far_ = e; k2 = k; m2 = m; }
            }
            if (!in_) continue;
            if (k1 < 0) { k1 = k2; m1 = m2; }
            vec3 n = carNormal(k1, m1), gn = g; float h = m1.x + 0.002; if (k1 == 0) gn.y = h; else if (k1 == 1) gn.x = h; else if (k1 == 2) gn.x = -h; else if (k1 == 3) gn.z = h; else gn.z = -h;
            p = uSh[s * 9].xyz + carBack(s, gn); vec3 w = carTurn(s, v - uSh[s * 9 + 5].xyz); float vn = dot(w, n);
            if (vn < 0.0) w = (w - n * vn) * fric - n * vn * rest; v = uSh[s * 9 + 5].xyz + carBack(s, w);
            return 16 + s * 8 + k1;
         }
         return 0;
      }
      """;

   /** Which blocks of 8 x 8 texels hold something, which moved lately, and the ones to step now. */
   static final String BLOCKS = """
      layout(std430, binding = 10) buffer B10 { uint CB[]; };  // 0-2 the step's dispatch; from 16: a block's last movement; then: it holds something; then the list
      #define CB_ACT 16
      #define CB_OCC (16 + CAR_BLOCKS)
      #define CB_LIST (16 + 2 * CAR_BLOCKS)
      """.replace("CAR_BLOCKS", String.valueOf(SLOTS * BW * BH)) + """
      int blockOf(int layer, ivec2 t) { return layer * CAR_BW * (CAR_H / 8) + (t.y >> 3) * CAR_BW + (t.x >> 3); }
      """;

   /** LiquidFilmGlsl.DEPOSIT, for a drop on a car: a stain by its speed and angle against the body, across the charts' edges. */
   static final String LAND = """
      layout(r32ui, binding = 2) uniform uimage2DArray carB;
      layout(r32ui, binding = 3) uniform uimage2DArray carW;
      void onCar(int s, int k, vec3 p, vec3 v, float r, bool loose, bool blood, float seed) {
         vec3 g = carIn(s, p); vec4 m = carAt(s, k, g); if (m.w < 0.5) return;
         vec3 n = carNormal(k, m); if (k == 0) g.y = m.x; else if (k == 1) g.x = m.x; else if (k == 2) g.x = -m.x; else if (k == 3) g.z = m.x; else g.z = -m.x;
         vec3 w = carTurn(s, v - uSh[s * 9 + 5].xyz); float S = uSh[s * 9 + 4].z, sp = length(w), sina = clamp(abs(dot(w, n)) / max(sp, 1e-3), 0.22, 1.0); uint h = floatBitsToUint(seed);
         float R = loose ? r * (1.5 + min(0.32 * sp, 2.6)) : r * 1.9, el = loose ? 1.0 / sina : 1.0, mm = 4188.79 * r * r * r * uDep.x / (3.14159 * R * R * el), ph = rnd(h) * 6.28, ns = 5.0 + floor(rnd(h) * 6.0);
         vec3 t1 = w - n * dot(w, n); t1 = length(t1) > 0.05 ? normalize(t1) : normalize(cross(n, vec3(0.31, 0.95, 0.05))); vec3 t2 = cross(n, t1); int e = min(int(R * el * 1.5 * S) + 1, 20), la = carLayer(s); bool any_ = false;
         for (int c = 0; c < 5; c++) {
            if (dot(n, chartN(c)) < 0.15) continue;
            ivec2 a = ivec2(floor(chartAt(s, c, g))); ivec4 q4 = chartRect(s, c); ivec2 a0 = max(a - e, q4.xy), a1 = min(a + e, q4.xy + q4.zw - 1);
            for (int y = a0.y; y <= a1.y; y++) for (int x = a0.x; x <= a1.x; x++) {
               vec4 b = texelFetch(carShape, ivec3(x, y, la), 0); if (!owned(c, b)) continue; vec3 d = chartPos(s, c, vec2(x, y) + 0.5, b.x) - g; if (abs(dot(d, n)) > 0.08) continue;
               vec2 q2 = vec2(dot(d, t1) / el, dot(d, t2)); float q = length(q2) / (R * (loose ? 1.0 + 0.3 * sin(atan(q2.y, q2.x) * ns + ph) : 1.0)), f = loose ? 1.0 - smoothstep(0.8, 1.2, q) : exp(-2.2 * q * q) * 2.216;
               if (f < 0.01 || q > 1.5) continue;
               uint am = uint(min(mm * f, 60.0) * 4096.0); if (blood) imageAtomicAdd(carB, ivec3(x, y, la), am); else imageAtomicAdd(carW, ivec3(x, y, la), am); CB[CB_ACT + blockOf(la, ivec2(x, y))] = uint(uPages.z); any_ = true;
            }
         }
         int c; ivec2 t; if (!any_ && carFind(s, -1, g, 0.08, c, t)) { uint am = uint(min(4188.79 * r * r * r * uDep.x * S * S, 20.0) * 4096.0); if (blood) imageAtomicAdd(carB, ivec3(t, la), am); else imageAtomicAdd(carW, ivec3(t, la), am); CB[CB_ACT + blockOf(la, t)] = uint(uPages.z); }
      }
      """;

   static final String LIST = "#version 430\n" + CARS + BLOCKS + """
      layout(local_size_x = 64) in;
      uniform ivec4 uPages; uniform int uPass, uPane; uniform vec2 uWash;
      void main() {
         uint i = gl_GlobalInvocationID.x; if (uPass == 0) { if (i == 0u) { CB[0] = 0u; CB[1] = CB[2] = 1u; } return; }
         int s = int(gl_WorkGroupID.y); uint n = uint(CAR_BW * (CAR_H / 8)); if (i >= n) return;
         uint b = uint(carLayer(s)) * n + i, now = uint(uPages.z); bool occ = CB[CB_OCC + b] != 0u, wash = any(lessThan(uSh[s * 9 + 8], vec4(0.999)));
         // where something moves: every step; what has settled: each 16th (it dries, the rain takes it), or when it is washed or the car speeds up
         if (now - CB[CB_ACT + b] < 12u && now >= 12u || occ && (((now + i) & (uPane != 0 ? 3u : 15u)) == 0u || wash || uSh[s * 9 + 6].w > 0.5 && ((now + i) & 3u) == 0u)) CB[CB_LIST + atomicAdd(CB[0], 1u)] = uint(s) << 16 | i;
      }
      """;

   static final String STEP = LiquidGlsl.COMMON + LiquidFilmGlsl.PAGES + LiquidFilmGlsl.ALLOC + BLOCKS + LiquidGlassGlsl.CAR_WASH + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(binding = 0) uniform sampler2DArray film;
      layout(rgba16f, binding = 0) writeonly uniform image2DArray filmOut;
      layout(r32ui, binding = 1) uniform uimage2D depB;  // the floor's
      layout(r32ui, binding = 2) uniform uimage2DArray carB;
      layout(r32ui, binding = 3) uniform uimage2DArray carW;
      layout(r32ui, binding = 4) uniform uimage2D depW;
      uniform vec4 uFilm;   // blood mobility, water mobility, pinned depth (mm), seconds to dry
      uniform vec4 uFilm2;  // rain (mm/s), seconds to set, -, -
      uniform int uPane;    // a car has panes with water on them
      int car, chart, layer; ivec4 rect; float S;
      float h21(ivec2 p) { return float(hashu(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u) >> 8) / 16777216.0; }
      float vnoise(vec2 p) { ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f); return mix(mix(h21(i), h21(i + ivec2(1, 0)), f.x), mix(h21(i + ivec2(0, 1)), h21(i + ivec2(1, 1)), f.x), f.y); }
      float half_(float v, float r) { if (v < 1e-4) return v; float u = exp2(floor(log2(v)) - 10.0); return floor(v / u + r * 0.998) * u; }
      float conc(vec4 s) { return clamp(s.y / max(s.x, 1e-3), 0.0, 1.0); }
      float pinAt(ivec2 t) { return uFilm.z * (0.55 + 0.9 * vnoise(vec2(t) * 0.33)); }
      // LiquidFilmGlsl.STEP's thin film, evened out harder (a flat bonnet)
      float thin(vec4 a, vec4 b, float pa, float pb, float drive, float dx, float pin) {
         float dp = pa - pb, g = dp / dx * 0.001 + drive; vec4 u = g > 0.0 ? a : b; float hb = g > 0.0 ? b.x : a.x; if (u.x < 0.02) return 0.0;
         float c = conc(u), mob = mix(uFilm.y, uFilm.x, c) / (1.0 + 30.0 * u.w * u.w * c), hc = pin * mix(0.35, 1.0, c); if (hb < 0.08 && u.x < hc) return 0.0;
         float k = min(mob * u.x * u.x * u.x * uStep.x / dx, 200.0 * dx), m = 0.2 * max(u.x - 0.02, 0.0);  // (both parts slowed alike: else the flow could turn against the side it is taken from)
         return clamp(k * g, -m, m);
      }
      // what pulls at a film of depth h (mm) there, as a slope along the chart's two axes: the weight, the car's own braking and turning, the air
      vec2 pull(vec3 n, float h) {
         vec3 e = uSh[car * 9 + 6].xyz, a = uSh[car * 9 + 7].xyz; e -= n * dot(e, n); a -= n * dot(a, n); e = e * 0.7 + a * min(length(a), 45.0) * 0.0008 / max(h, 0.3);
         return vec2(dot(e, chartA(chart)), dot(e, chartB(chart)));
      }
      void to(ivec2 t, float mm, float c) { imageAtomicAdd(carB, ivec3(t, layer), uint(mm * c * 4096.0)); imageAtomicAdd(carW, ivec3(t, layer), uint(mm * (1.0 - c) * 4096.0)); CB[CB_ACT + blockOf(layer, t)] = uint(uPages.z); }
      // over the body's edge: round it onto the next face, down onto what lies lower, or off the car; false: it cannot go now
      bool over(vec3 g, float mm, float c) {
         int k; ivec2 t; if (carFind(car, chart, g, 0.07, k, t)) { to(t, mm, c); return true; }
         vec4 m = carAt(car, 0, g); if (owned(0, m) && m.x < g.y - 0.02) { to(ivec2(floor(chartAt(car, 0, g))), mm, c); return true; }
         if (chart != 0) { ivec2 a = ivec2(floor(chartAt(car, chart, g))); for (int j = 0; j < 14; j++) { a.y += 2; if (!inRect(rect, a)) break; if (owned(chart, texelFetch(carShape, ivec3(a, layer), 0))) { to(a, mm, c); return true; } } }  // under a mirror, a ledge
         vec3 p = uSh[car * 9].xyz + carBack(car, g); ivec2 q = ivec2(floor(p.xy)); int l = int(floor(p.z / LEVEL + 1e-3)); uint w = cellAt(q, l); if ((w & VALID) == 0u) return true;
         if ((w & FLOOR) == 0u) { if (l == 0) return true; l--; }
         uint pg = pageFor(q + uAnchor.xy, l, 0); if (pg == NONE) return false;
         float am = mm * float(T * T) / (S * S) * 4096.0; ivec2 a = pageOrg(pg) + clamp(ivec2((p.xy - vec2(q)) * float(T)), ivec2(0), ivec2(T - 1)); imageAtomicAdd(depB, a, uint(am * c)); imageAtomicAdd(depW, a, uint(am * (1.0 - c))); PG[pg].act = uint(uPages.z); return true;
      }
      shared uint sOcc;
      void main() {
         uint e_ = CB[CB_LIST + gl_WorkGroupID.x]; car = int(e_ >> 16); int b = int(e_ & 0xffffu); layer = carLayer(car); S = uSh[car * 9 + 4].z; ivec2 t = ivec2(b % CAR_BW, b / CAR_BW) * 8 + ivec2(gl_LocalInvocationID.xy); ivec3 at = ivec3(t, layer);
         if (gl_LocalInvocationIndex == 0u) sOcc = 0u; memoryBarrierShared(); barrier();
         vec4 left_ = vec4(0.0); chart = -1; for (int k = 0; k < 5; k++) if (inRect(chartRect(car, k), t)) { chart = k; rect = chartRect(car, k); break; }
         float addB = float(imageLoad(carB, at).x) / 4096.0, addW = float(imageLoad(carW, at).x) / 4096.0; if (addB + addW > 0.0) { imageStore(carB, at, uvec4(0)); imageStore(carW, at, uvec4(0)); }
         vec4 m = chart < 0 ? vec4(0.0) : texelFetch(carShape, at, 0);
         if (chart >= 0 && owned(chart, m)) {
            vec4 s = texelFetch(film, at, 0); vec3 n = carNormal(chart, m); float dt = uStep.x, dx = 1.0 / S, dh = 0.0, db = 0.0, moved = 0.0, pin0 = pinAt(t); ivec2 D[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1));
            for (int k = 0; k < 4; k++) {
               ivec2 q = t + D[k]; vec4 mq = inRect(rect, q) ? texelFetch(carShape, ivec3(q, layer), 0) : vec4(0.0); bool on = owned(chart, mq) && abs(mq.x - m.x) < 0.05; float sg = (k & 1) == 1 ? 1.0 : -1.0;
               if (on) {
                  vec4 nb = texelFetch(film, ivec3(q, layer), 0); if (max(s.x, nb.x) < 0.02) continue; float h = 0.5 * (s.x + nb.x); vec3 nq = carNormal(chart, mq); vec2 d2 = 0.5 * (pull(n, h) + pull(nq, h));
                  float head = mix(0.15, 1.0, clamp(0.5 * (n.y * n.y + nq.y * nq.y), 0.0, 1.0));  // on a flat part it evens out, on a side it hangs (the same seen from both texels)
                 
                  float f = thin(s, nb, s.x * head, nb.x * head, sg * (k < 2 ? d2.x : d2.y), dx, min(pin0, pinAt(q))); dh -= f; db -= f > 0.0 ? f * conc(s) : f * conc(nb); moved = max(moved, abs(f));
                  if (abs(f) > 2e-4 && any(notEqual(q >> 3, t >> 3))) CB[CB_ACT + blockOf(layer, q)] = uint(uPages.z);
               } else {
                  if (s.x < 0.02) continue; vec2 d2 = pull(n, s.x); float dr = sg * (k < 2 ? d2.x : d2.y), head = s.x * mix(0.15, 1.0, n.y * n.y); if (dr + head * 0.001 / dx < 0.05) continue;  // (a pool runs over a flat part's edge by its own depth)
                  float f = thin(s, vec4(0.2, 0.0, 0.0, 0.0), head, 0.0, dr, dx, 0.0); if (f <= 0.0) continue;
                  vec3 a = (k < 2 ? chartA(chart) : chartB(chart)) * sg; a -= n * dot(a, n); if (over(chartPos(car, chart, vec2(t) + 0.5, m.x) + normalize(a) * 1.6 * dx, f, conc(s))) { dh -= f; db -= f * conc(s); moved = max(moved, f); }
               }
            }
            float h0 = max(s.x + dh, 0.0), b0 = clamp(s.y + db, 0.0, h0), h = h0 + addB + addW, bl = b0 + addB, st = s.z, gel = h > 1e-3 ? s.w * h0 / max(h, 1e-3) : s.w;
            bool sky = uSh[car * 9 + 7].w > 0.5; float dd = ((uint(uPages.z) + uint(b)) & 15u) == 0u ? 16.0 * dt : 0.0, rain = sky ? uFilm2.x * mix(0.35, 1.0, clamp(n.y, 0.0, 1.0)) : 0.0;
            // a window with water of its own (LiquidGlass): that takes the blood along where it runs, not the film's rain; driven into it at speed it scours the rest too
            vec3 pw; bool pane = uPane != 0 && bl + st > 0.0 && paneAt(car, n, chartPos(car, chart, vec2(t) + 0.5, m.x), S, pw);
            if (pane) { if (((uint(uPages.z) + uint(b)) & 3u) == 0u) { float k = exp(-4.0 * uFilm2.z * (16.0 * pw.x + 1.6 * pw.y + 0.05 * pw.z + (sky ? 0.02 : 0.0) + (rain > 0.0 ? 0.008 * max(0.0, -dot(uSh[car * 9 + 7].xyz, n) - 4.0) : 0.0))); h *= k; bl *= k; st *= k; if (bl + st < 2e-3) h = bl = st = 0.0; } }
            // rain: LiquidFilmGlsl's, a wall's share on the sides
            else if (rain > 0.0 && bl + st < 2e-3) { h = 0.0; bl = 0.0; st = 0.0; gel = 0.0; }
            else if (rain > 0.0 && dd > 0.0) { h += rain * dd * (0.5 + h21(t + ivec2(uPages.z * 131, uPages.z * 71))); float up = st * min(1.0, rain * 0.06 * dd); st -= up; bl += up; gel = max(0.0, gel - dd * 0.05); float o = min(h, (0.25 + h * 0.22) * rain * dd), g = bl * o / max(h, 1e-3) * 0.6; bl -= g; h -= o; }
            vec4 wa = uSh[car * 9 + 8]; if (any(lessThan(wa, vec4(0.999)))) { float z = chartPos(car, chart, vec2(t), m.x).z, k = chart == 1 ? wa.z : chart == 2 ? wa.w : chart == 3 ? wa.x : chart == 4 ? wa.y : z > 0.5 * (uSh[car * 9 + 3].w + uSh[car * 9 + 4].y) ? wa.x : wa.y; h *= k; bl *= k; st *= k; if (k < 0.01) st = 0.0; }
            float dry = rain > 0.0 ? 0.0 : min(h, (h + 0.35) / uFilm.w * dd * (1.0 + 0.06 * length(uSh[car * 9 + 7].xyz))), cv = h > 1e-4 ? clamp(bl / h, 0.0, 1.0) : 0.0; h -= dry; bl = max(0.0, bl - dry * cv); st = min(st + dry * cv, 6.0);
            if (h > 0.01) gel = min(1.0, gel + dd / uFilm2.y * (0.4 + 0.6 * smoothstep(1.5, 0.2, h))); else { st = min(st + bl, 6.0); bl = 0.0; h = 0.0; gel = 0.0; }
            float di = h21(t + ivec2(uPages.z * 97, uPages.z * 57)); left_ = vec4(half_(h, di), half_(min(bl, h), di), half_(st, di), gel); if (gpAt.x >= 0) paneStain(left_.y + left_.z);
            if (moved > 2e-4 || addB + addW > 0.0) CB[CB_ACT + uint(blockOf(layer, t))] = uint(uPages.z);
         }
         imageStore(filmOut, at, left_); if (max(left_.x, left_.z) > 0.0) atomicOr(sOcc, 1u);
         memoryBarrierShared(); barrier(); if (gl_LocalInvocationIndex == 0u) CB[CB_OCC + blockOf(layer, t)] = sOcc;
      }
      """;

   static final String COPY = "#version 430\n" + CARS + BLOCKS + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(rgba16f, binding = 0) readonly uniform image2DArray src;
      layout(rgba16f, binding = 1) writeonly uniform image2DArray dst;
      void main() { uint e = CB[CB_LIST + gl_WorkGroupID.x]; int b = int(e & 0xffffu); ivec3 at = ivec3(ivec2(b % CAR_BW, b / CAR_BW) * 8 + ivec2(gl_LocalInvocationID.xy), carLayer(int(e >> 16))); imageStore(dst, at, imageLoad(src, at)); }
      """;

   /** A layer's blocks forgotten: another car has it now. */
   static final String CLEAR = "#version 430\n" + CARS + BLOCKS + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(rgba16f, binding = 0) writeonly uniform image2DArray dst; layout(r32ui, binding = 2) writeonly uniform uimage2DArray carB; layout(r32ui, binding = 3) writeonly uniform uimage2DArray carW;
      uniform int uLayer;
      void main() { ivec3 at = ivec3(gl_GlobalInvocationID.xy, uLayer); imageStore(dst, at, vec4(0.0)); imageStore(carB, at, uvec4(0)); imageStore(carW, at, uvec4(0));
         if (gl_LocalInvocationIndex == 0u) { int b = blockOf(uLayer, at.xy); CB[CB_ACT + b] = 0u; CB[CB_OCC + b] = 0u; } }
      """;

   // ------------------------------------------------------------------------------------------------------ the drawing

   /**
    * Drawn over the car's own body after the game's draw of it (a program of its own: code put into the game's vehicle shader makes every
    * car's pixels cost four times as much): the film, and what the rain does to the body: a sheen, beads that grow and run, streaks.
    * uMode 1: instead the body's height and normal into a chart.
    */
   static final String BODY_F = "#version 430\n" + CARS + BLOCKS + """
      in vec3 pzGP; in vec3 pzGN; in vec2 texCoords;
      layout(binding = 10) uniform sampler2DArray carFilm;
      layout(binding = 12) uniform sampler2D carWindows;  // carGlass: which texels are windows (they have rain of their own)
      uniform vec4 uSun, uSky; const vec3 VD = vec3(0.6123724, 0.6123724, 0.5);
      uniform int uMode; uniform int uChart;
      uniform vec4 uWet;     // how wet the body is, the rain now, seconds, a window map is there
      uniform vec4 uRun;     // how far the water on the body has been blown back and has run down (m), how much it is blown, relief
      uniform vec4 uLit;     // the car's light, its alpha
      uniform vec4 uLp[5], uLc[5];
      layout(location = 0, index = 0) out vec4 oC;
      layout(location = 0, index = 1) out vec4 oT;
      """ + LiquidDrawGlsl.SHADE + LiquidGlassGlsl.CAR + """
      float h1(vec2 p) { return bh(ivec2(floor(p))); }
      vec4 filmAt(ivec2 t, ivec4 r, int la) { return texelFetch(carFilm, ivec3(clamp(t, r.xy, r.xy + r.zw - 1), la), 0); }
      bool held(ivec2 t, int la) { t = clamp(t, ivec2(0), ivec2(CAR_W - 1, CAR_H - 1)); return CB[CB_OCC + blockOf(la, t)] != 0u; }
      // quadratic B-spline, as the floor's; g: the slope along the chart's axes
      vec4 film(int k, vec3 g, out vec2 sl) {
         sl = vec2(0.0); int la = carLayer(0); vec2 x = chartAt(0, k, g); ivec4 r = chartRect(0, k); ivec2 b = ivec2(floor(x)); if (!inRect(r, b)) return vec4(0.0);
         if (!(held(b - 1, la) || held(b + 1, la) || held(b + ivec2(-1, 1), la) || held(b + ivec2(1, -1), la))) return vec4(0.0);
         vec4 m = texelFetch(carShape, ivec3(b, la), 0); if (m.w < 0.5 || abs(m.x - dot(g, chartN(k))) > 0.09) return vec4(0.0);
         vec2 f = x - vec2(b) - 0.5, w0 = 0.5 * (0.5 - f) * (0.5 - f), w1 = 0.75 - f * f, w2 = 0.5 * (0.5 + f) * (0.5 + f), d0 = f - 0.5, d1 = -2.0 * f, d2 = f + 0.5; vec4 s = vec4(0.0);
         for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) { vec4 c = filmAt(b + ivec2(i - 1, j - 1), r, la); float wx = i == 0 ? w0.x : i == 1 ? w1.x : w2.x, wy = j == 0 ? w0.y : j == 1 ? w1.y : w2.y, dx = i == 0 ? d0.x : i == 1 ? d1.x : d2.x, dy = j == 0 ? d0.y : j == 1 ? d1.y : d2.y;
            s += c * wx * wy; sl += min(c.x, 4.0) * vec2(dx * wy, wx * dy); }
         return s;
      }
      // a layer of beads: one a cell, it grows from the drops that hit it and, big enough, runs off; the slope of the water (a), how much there is
      vec3 beads(vec2 p, float cell, float wet, float rain, float t) {
         vec2 q = p / cell, i = floor(q), f = fract(q) - 0.5; float a = h1(i), b = h1(i + 37.0), c = h1(i + 71.0); vec2 o = (vec2(a, b) - 0.5) * 0.5; float age = fract(t * (0.05 + 0.25 * rain) * (0.5 + c) + a), R = 0.34 * (0.35 + 0.65 * c) * mix(0.75, smoothstep(0.0, 0.3, age), step(0.01, rain));
         if (b > wet * 0.95) return vec3(0.0); vec2 d = f - o; float l = length(d); if (l >= R) return vec3(0.0); float z = l / R; return vec3(d / R * 1.1, smoothstep(1.0, 0.75, z));
      }
      // water running down a side: a head and the track it leaves; p.y grows downhill
      vec3 runs(vec2 p, float cell, float wet, float run) {
         float x = p.x / cell, i = floor(x), a = h1(vec2(i, 5.0)), b = h1(vec2(i, 9.0)); if (a > wet * 0.8) return vec3(0.0); float wob = 0.18 * sin(p.y * 9.0 + a * 40.0) + 0.1 * sin(p.y * 23.0 + b * 40.0), u = fract(x) - 0.5 - wob * 0.8;
         float L = 0.55 + 0.7 * b, y = fract((p.y - run * (0.5 + b)) / L + a), w = mix(0.07, 0.2, smoothstep(0.86, 0.97, y)) * smoothstep(0.0, 0.25, y); if (y > 0.985) w *= (1.0 - y) / 0.015; if (abs(u) >= w) return vec3(0.0);
         return vec3(u / w * 0.9, y > 0.93 ? (y - 0.955) * 14.0 : 0.0, (1.0 - abs(u) / w) * mix(0.55, 1.0, smoothstep(0.8, 0.95, y)));
      }
      void main() {
         if (uMode == 1) {
            vec3 n = normalize(pzGN), N = chartN(uChart); if (dot(n, N) < 0.0) n = -n; oC = vec4(dot(pzGP, N), dot(n, chartA(uChart)), dot(n, chartB(uChart)), 1.0); oT = vec4(0.0); return;
         }
         vec3 g = pzGP, V = carTurn(0, VD), n = normalize(pzGN); if (dot(n, V) < 0.0) n = -n;
         vec3 lit = uLit.rgb; for (int i = 0; i < 5; i++) if (uLp[i].w > 0.0) lit += uLc[i].rgb * clamp(1.0 - distance(g, uLp[i].xyz) / uLp[i].w, 0.0, 1.0) * 0.6; lit = min(lit, vec3(1.0));
         float sky = uSh[7].w; vec3 col = vec3(0.0), keep = vec3(1.0);
         if (uWet.x > 0.01) {
            float cls = uWet.w > 0.5 ? texture(carWindows, texCoords).r * 255.0 : 0.0, win = uWet.w > 1.5 && uGlI.x < 0.5 ? 0.0 : step(0.5, cls), wet = uWet.x * (1.0 - win);
            if (win > 0.5) { vec3 q = normalize(cross(dFdx(g), dFdy(g))); q *= sign(dot(q, n) + 1e-6); glassOn(cls, q, n, g, lit, sky, col, keep); }
            if (wet > 0.01) {
               float px = length(fwidth(g)); vec3 fn = normalize(cross(dFdx(g), dFdy(g))); fn *= sign(dot(fn, n) + 1e-6);  // the face itself: the smoothed normals of a roof can lean like a side's
               bool up = fn.y > 0.55, side = abs(fn.x) > abs(fn.z); vec2 p = up ? vec2(g.x, -g.z) : side ? vec2(g.z, -g.y) : vec2(g.x, -g.y); p += 3.7;
               vec2 pb = p + (up ? vec2(0.0, -uRun.x) : side ? vec2(uRun.x, 0.0) : vec2(0.0)); vec3 w = vec3(0.0);
               float on = smoothstep(0.08, 0.32, dot(fn, V)), k0 = on * (1.0 - smoothstep(0.35, 0.8, px / 0.035)), k1 = on * (1.0 - smoothstep(0.35, 0.8, px / 0.075));  // (not on a face seen from its edge: squeezed to lines)
               if (k0 > 0.0) w += beads(pb, 0.035, wet, uWet.y, uWet.z) * k0; if (k1 > 0.0 && w.z < 0.01) w += beads(pb + 9.1, 0.075, wet * 0.6, uWet.y, uWet.z) * k1;
               if (!up && k1 > 0.0) { vec3 r = runs(p, 0.085, wet * smoothstep(0.35, 0.8, uWet.x), uRun.y) * k1; if (r.z > w.z) w = r; }
               vec3 A = up ? vec3(1.0, 0.0, 0.0) : side ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0), B = up ? vec3(0.0, 0.0, -1.0) : vec3(0.0, -1.0, 0.0);
               vec3 m = normalize(n + (A * w.x + B * w.y) * 0.75 * w.z), W = carBack(0, n), M = carBack(0, m); float body = wet * 0.55;
               // a wet body is smooth: the sky lies on it; its paint a little deeper; a bead bends its own bit of sky and shades its lower edge
               float open = mix(0.15, 1.0, smoothstep(-0.35, 0.45, 2.0 * dot(W, VD) * W.z - VD.z));  // (what turns to the ground mirrors the ground)
               vec3 sheen = gloss(W, lit, sky, 0.2) * body * open, bead = gloss(M, lit, sky, 0.13) * w.z * mix(0.4, 1.0, open); keep *= mix(1.0, 0.90, body) * (1.0 - 0.20 * w.z * smoothstep(0.1, 0.9, dot(m - n, -V) + 0.35)); col = sheen * (1.0 - 0.5 * w.z) + bead * 0.9 + lit * 0.05 * w.z * max(dot(m - n, carTurn(0, vec3(0.0, 0.0, 1.0))), 0.0);
            }
         }
         if (uMode == 2) {
            vec4 s = vec4(0.0); vec3 sl = vec3(0.0); for (int k = 0; k < 5; k++) if (dot(n, chartN(k)) > 0.2) { vec2 q; s += film(k, g, q); sl += chartA(k) * q.x + chartB(k) * q.y; }
            s.xyz *= 1.0 - glClean; if (s.x + s.z >= 0.012) {
               sl *= uSh[4].z * 0.001 * uRun.w; sl -= n * dot(sl, n); vec3 W = normalize(carBack(0, normalize(n - sl)));
               float wet = smoothstep(0.02, 0.14, s.x), co = clamp(s.y / max(s.x, 1e-3), 0.0, 1.0), cut = smoothstep(0.05, 0.26, s.x); s.y = s.y * cut + 0.22 * cut * co; wet *= cut; s.z *= smoothstep(0.03, 0.12, s.z);
               vec3 Tl = bloodT(s.y * 0.9), Ts = exp(-s.z * vec3(1.3, 4.0, 4.6)), cL = vec3(0.150, 0.006, 0.006) * (0.45 + 0.6 * exp(-s.y * 0.6)), cS = vec3(0.105, 0.018, 0.012), kp = Tl * Ts * mix(1.0, 0.86, wet);
               col = col * kp + lit * (cL * (1.0 - Tl.g) + cS * (1.0 - Ts.g) * Tl) * 1.05 + gloss(W, lit, sky, mix(0.16, 0.42, s.w * co)) * wet * mix(1.0, 0.55, s.w) * mix(0.3, 1.0, smoothstep(-0.35, 0.45, 2.0 * dot(W, VD) * W.z - VD.z)); keep *= kp;
            }
         }
         if (uMode == 3) { int k = ownerOf(n); vec4 m = carAt(0, k, g); col = m.w < 0.5 ? vec3(1.0, 0.0, 1.0) : vec3(k == 0, k == 1 || k == 3, k == 2 || k == 3) * 0.4 + abs(m.x - dot(g, chartN(k))) * 8.0; keep = vec3(0.0); }  // dev: the charts, and how far they miss the body
         if (max(col.r, max(col.g, col.b)) < 0.002 && min(keep.r, min(keep.g, keep.b)) > 0.998) discard;
         oC = vec4(col * uLit.a, 0.0); oT = vec4(mix(vec3(1.0), keep, uLit.a), 1.0);
      }
      """;

   /** The rain off a car: crowns where drops hit it (the top chart's own height), and what drips from its sills. */
   static final String DRIP_V = "#version 430\n" + LiquidDrawGlsl.VIEW + CARS + """
      uniform vec4 uDrip;  // crowns a car, drips a car, seconds, drop radius
      uniform vec4 uCarL[8]; uniform vec4 uCarR[8];  // a car's light, how wet | the rain on it now, -
      out vec2 vQ; flat out vec4 vA; flat out vec3 vL;
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; return x ^ (x >> 16); }
      float rnd(inout uint s) { s = hashu(s + 0x9e3779b9u); return float(s >> 8) / 16777216.0; }
      void main() {
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec3(0.0); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         int nc = int(uDrip.x) * 5, nd = int(uDrip.y), per = nc + nd, s = gl_InstanceID / per, i = gl_InstanceID % per; vec4 L = uCarL[s]; if (L.w < 0.03) return; vL = L.rgb; float px = 1.4142136 / abs(uMapA.x), S = uSh[s * 9 + 4].z, fade, r; vec3 p, v, car = uSh[s * 9 + 5].xyz;
         if (i < nc) {  // a crown
            int d = i / 5, q = i % 5; uint h = hashu(uint(d) * 7919u + uint(s) * 104729u + 3u); float n = uDrip.z * 1.7 + rnd(h), cy = floor(n), t = (n - cy) / 1.7; h = hashu(h + uint(int(cy)) * 31337u); if (rnd(h) > uCarR[s].x || t > 0.26) return;
            ivec4 R = chartRect(s, 0); ivec2 a = R.xy + ivec2(vec2(rnd(h), rnd(h)) * vec2(R.zw)); vec4 m = carTexel(s, 0, a); if (m.w < 0.5) return; vec3 n3 = carBack(s, carNormal(0, m)); p = uSh[s * 9].xyz + carBack(s, chartPos(s, 0, vec2(a) + 0.5, m.x + 0.005));
            uint k = hashu(h + uint(q) * 97u); float an = (float(q) + rnd(k)) * 1.2566; v = vec3(cos(an), sin(an), 0.0) * (0.3 + 0.5 * rnd(k)) + n3 * (0.7 + 0.9 * rnd(k)); p += v * t - car * t * 0.6; p.z -= 4.905 * t * t; v = v - car * 0.6; v.z -= 9.81 * t; r = uDrip.w * (0.25 + 0.5 * rnd(k)); fade = 1.0 - t / 0.26;
         } else {  // a drip: it hangs from the lower edge of a side, falls, is gone
            uint h = hashu(uint(i - nc) * 6151u + uint(s) * 104729u + 11u); int k = rnd(h) < 0.8 ? (rnd(h) < 0.5 ? 1 : 2) : (rnd(h) < 0.5 ? 3 : 4); float T = 0.7 + 1.6 * rnd(h), n = uDrip.z / T + rnd(h), t = fract(n) * T; h = hashu(h + uint(int(floor(n))) * 31337u); if (rnd(h) > L.w * (0.25 + 0.75 * uCarR[s].x)) return;
            ivec4 R = chartRect(s, k); int x = R.x + int(rnd(h) * float(R.z)), y = R.y + R.w - 1; vec4 m = vec4(0.0); for (int j = 0; j < 40 && m.w < 0.5; j++) { m = carTexel(s, k, ivec2(x, y)); y -= 2; } if (m.w < 0.5) return; vec3 g = chartPos(s, k, vec2(x, y + 2) + 0.5, m.x);
            float f = t - 0.35, G = uSh[s * 9 + 4].w; if (g.y - G > 0.9) return; p = uSh[s * 9].xyz + carBack(s, g); r = uDrip.w * (0.6 + 0.6 * rnd(h)); v = vec3(0.0); fade = 1.0;
            if (f < 0.0) { r *= clamp(t / 0.35, 0.0, 1.0); p.z -= r; } else { p.z -= 4.905 * f * f; p -= car * f; v = vec3(-car.xy, -9.81 * f); if (4.905 * f * f > g.y - G) return; }
         }
         float rp = r * px; if (rp < 0.62) { fade *= rp * rp / 0.3844; rp = 0.62; } vec2 A = toPx(p), E = toPx(p - v * uOrg.w), d = A - E; float len = min(length(d), 40.0); vec2 dir = len > 1e-3 ? normalize(d) : vec2(1.0, 0.0), nor = vec2(-dir.y, dir.x), hs = vec2(len * 0.5 + rp + 1.0, rp + 1.0);
         vQ = c * hs; vA = vec4(len * 0.5, rp, fade * 1.6, 0.0); gl_Position = clip(A - dir * len * 0.5 + dir * vQ.x + nor * vQ.y, toDepth(p, 0.12));
      }
      """;
}
