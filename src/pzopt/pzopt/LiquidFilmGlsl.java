package pzopt;

/**
 * The liquid on surfaces (pzopt.LiquidGpu): pages of 64 x 64 texels, one a floor square or wall face, made where a drop
 * lands and where a pool runs over an edge. A texel holds the liquid's depth (mm), the blood in it (mm), the dried stain
 * and how far it has set. Models: stain (nothing moves), film (viscous thin film: lubrication flow h^3 / 3 mu with a
 * pinned contact line), pipes (virtual pipes, inertia), lbm (shallow-water lattice Boltzmann, D2Q9).
 */
final class LiquidFilmGlsl {
   private LiquidFilmGlsl() {
   }

   static final int T = 64, PAGE = 24; // texels a page side; ints of a Page

   static final String PAGES = """
      #define T 64
      #define NONE 0xffffffffu
      #define POOL 0xfffffffeu  // a river, a pond, a pool (LiquidWaters)
      #define SHUT 0xfffffffdu
      #define FLAT(f) ((f) == 0)  // 0 the floor, 1 / 2 a wall's north / west face
      #define SKIN(f) ((f) >= 3)  // furniture as the camera sees it: 3 the lower half of its tile, 4 the upper; 5, 6 a door or window shut, 7, 8 open
      #define LOWER(f) (((f) & 1) == 1)
      struct Page { uint k0, k1, slot, act; uint edge, fresh, used, born; uint nb[4]; uint m[2], n[2], s[2], a[2], b[2]; uint chg, pad_; };
      // m: which of its 8 x 8 blocks hold liquid or a stain (a bit each); n: after this step; s: the blocks this step looked at;
      // a: the blocks in which something moved in the last step they took; b: in this one; chg: when a texel last changed (LiquidKeep)
      layout(std430, binding = 12) buffer B12 { uint PT[]; };  // square x face -> page + 1
      layout(std430, binding = 13) buffer B13 { Page PG[]; };
      layout(std430, binding = 14) buffer B14 { uint PC[]; };  // 0 next page; 1-3 step dispatch; 4-7 draw; 8 frame
      layout(std430, binding = 15) buffer B15 { uint PL[]; };  // the pages to step
      uniform ivec4 uPages;  // pages, pages a row, frame, model
      ivec2 pageOrg(uint p) { return ivec2(int(p) % uPages.y, int(p) / uPages.y) * T; }
      ivec2 pageSq(uint p) { return ivec2(int(PG[p].k0 & 0xffffu), int(PG[p].k0 >> 16)); }
      int pageLevel(uint p) { return int(PG[p].k1 >> 4) - 64; }
      int pageFace(uint p) { return int(PG[p].k1 & 15u); }
      uint findPage(ivec2 a, int l, int face) {
         uint s = uint((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)) * 16u + uint(face), e = PT[s];
         if (e == 0u || e == NONE) return NONE;
         return PG[e - 1u].k0 == (uint(a.x) & 0xffffu | uint(a.y) << 16) && PG[e - 1u].k1 == (uint(l + 64) << 4 | uint(face)) ? e - 1u : NONE;
      }
      """;

   /** Page making (needs the write access of the deposit and list passes). NONE: another invocation makes it now, try again next step. */
   static final String ALLOC = """
      uint pageFor(ivec2 a, int l, int face) {
         uint p = findPage(a, l, face);
         if (p != NONE) return p;
         uint s = uint((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)) * 16u + uint(face), e = PT[s];
         if (e == NONE || atomicCompSwap(PT[s], e, NONE) != e) return NONE;
         uint n = atomicAdd(PC[0], 1u) % uint(uPages.x);
         for (int k = 0; k < 24 && PG[n].used != 0u; k++) n = atomicAdd(PC[0], 1u) % uint(uPages.x);  // (LiquidKeep gives pages back: a free one before)
         if (PG[n].used != 0u && PT[PG[n].slot] == n + 1u) PT[PG[n].slot] = 0u;  // the oldest page gives way
         PG[n].k0 = uint(a.x) & 0xffffu | uint(a.y) << 16; PG[n].k1 = uint(l + 64) << 4 | uint(face);
         PG[n].slot = s; PG[n].act = uint(uPages.z); PG[n].edge = 0u; PG[n].fresh = 1u; PG[n].used = 1u; PG[n].born = uint(uPages.z);
         for (int k = 0; k < 4; k++) PG[n].nb[k] = NONE;
         PG[n].m[0] = PG[n].m[1] = PG[n].a[0] = PG[n].a[1] = 0u; PG[n].chg = 0u;
         memoryBarrierBuffer();
         PT[s] = n + 1u;
         return n;
      }
      """;

   /** Particles that touched a surface leave their liquid there: an impact stain by speed and angle, or a soft blob. */
   static final String DEPOSIT = LiquidGlsl.COMMON + PAGES + ALLOC + LiquidWatersGlsl.waters(11, true) + """
      layout(local_size_x = 64) in;
      layout(r32ui, binding = 0) uniform uimage2D depB;
      layout(r32ui, binding = 1) uniform uimage2D depW;
      uniform vec4 uDep;  // liquid scale, splash, the level that has rivers and pools (-99: none), 1: x.y is a drop's share of its ball (LiquidSeep)
      """ + LiquidCarsGlsl.BLOCKS + LiquidCarsGlsl.LAND + LiquidPlantsGlsl.LAND + """
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uAnchor.z)) return;
         vec4 p = P[i], x = X[i];
         if (x.y <= 0.0 || p.w <= 0.0) return;
         vec4 v = V[i];
         int hit = int(x.w + 0.5);
         if (hit == 4) { P[i].w = 0.0; return; }
         float kind = mod(v.w, 2.0);
         if (hit >= 96) { if (kind > 0.5 || uPlants == 0 || onPlant(p.xyz, v.xyz, x.x, v.w > 1.5, x.z)) P[i].w = 0.0; return; }  // leaves, a stem
         if (hit >= 16) { if ((hit - 16) / 8 < uShN) onCar((hit - 16) / 8, (hit - 16) & 7, p.xyz, v.xyz, x.x, v.w > 1.5, kind < 0.5, x.z); P[i].w = 0.0; return; }  // a car
         int l = int(floor(p.z / LEVEL + 1e-3));
         ivec2 c = ivec2(floor(p.xy)); vec2 f = p.xy - vec2(c);
         vec2 uv, tv, asp; vec3 n; int face;
         if (hit >= 5) {
            uint ft = fitAt(c, l); int sk = hit == 5 ? skinOf(cellAt(c, l)) : int(ft & 1023u);
            if (hit == 7) {  // the far side of a pane: it belongs to the square before it
               ivec2 c1 = c + ivec2(0, 1); ft = fitAt(c1, l); sk = int(ft & 1023u); bool ok = ((ft & GLASS) != 0u || wires(c1, l, WALLN)) && skinAt(skinTexel(vec3(p.xy - vec2(c1), p.z - float(l) * LEVEL)), sk).a > 0.5;
               if (!ok) { c1 = c + ivec2(1, 0); ft = fitAt(c1, l); sk = int(ft & 1023u); ok = ((ft & GLASS) != 0u || wires(c1, l, WALLW)) && skinAt(skinTexel(vec3(p.xy - vec2(c1), p.z - float(l) * LEVEL)), sk).a > 0.5; }
               if (!ok) { P[i].w = 0.0; return; }
               c = c1;
            }
            int low = hit == 5 ? 3 : (ft & ALT) != 0u ? 7 : 5;
            vec3 o = vec3(vec2(c), float(l) * LEVEL), f3 = p.xyz - o; ivec2 st = clamp(skinTexel(f3), ivec2(0), ivec2(63, 127)); vec4 k0 = skinAt(st, sk);
            if (sk == 0 || k0.a < 0.5) { P[i].w = 0.0; return; }
            n = skinNormal(k0); f3 = skinPos(st, k0.r);
            float sp = length(v.xyz), sina = clamp(abs(dot(v.xyz, n)) / max(sp, 1e-3), 0.22, 1.0), r = x.x; bool loose = v.w > 1.5;
            uint s = floatBitsToUint(x.z); float R = loose ? r * (1.5 + min(0.32 * sp, 2.6)) : r * 1.9, el = loose ? 1.0 / sina : 1.0, mm = 4188.79 * r * r * r * uDep.x / (3.14159 * R * R * el), ph = rnd(s) * 6.28, ns = 5.0 + floor(rnd(s) * 6.0);
            vec3 t1 = v.xyz - n * dot(v.xyz, n); t1 = length(t1) > 0.05 ? normalize(t1) : normalize(cross(n, vec3(0.31, 0.95, 0.05))); vec3 t2 = cross(n, t1);
            int e = min(int(R * el * (loose ? 1.4 : 1.5) * 48.0) + 1, 18); ivec2 a0 = max(st - e, ivec2(0)), a1 = min(st + e, ivec2(63, 127));
            uint hi = NONE, lo = NONE; ivec2 A = c + uAnchor.xy; bool wait_ = false;
            if (a0.y < 64) { hi = pageFor(A, l, low + 1); wait_ = hi == NONE; }
            if (a1.y > 63) { lo = pageFor(A, l, low); wait_ = wait_ || lo == NONE; }
            if (wait_) return;  // its page is being made
            bool any_ = false;
            for (int ty = a0.y; ty <= a1.y; ty++) for (int tx = a0.x; tx <= a1.x; tx++) {
               vec4 k = skinAt(ivec2(tx, ty), sk); if (k.a < 0.5) continue;
               vec3 d = skinPos(ivec2(tx, ty), k.r) - f3; if (abs(dot(d, n)) > 0.06) continue;
               vec2 q2 = vec2(dot(d, t1) / el, dot(d, t2)); float q = length(q2) / (R * (loose ? 1.0 + 0.3 * sin(atan(q2.y, q2.x) * ns + ph) : 1.0)), w = loose ? 1.0 - smoothstep(0.8, 1.2, q) : exp(-2.2 * q * q) * 2.216;
               if (w < 0.01 || q > 1.5) continue;
               uint pg = ty > 63 ? lo : hi, am = uint(min(mm * w, 60.0) * 4096.0); ivec2 at = pageOrg(pg) + ivec2(tx, ty & 63); PG[pg].act = uint(uPages.z); any_ = true;
               if (kind < 0.5) imageAtomicAdd(depB, at, am); else imageAtomicAdd(depW, at, am);
            }
            if (!any_) {
               uint pg = st.y > 63 ? lo : hi, am = uint(min(4188.79 * r * r * r * uDep.x / 8e-4, 20.0) * 4096.0); ivec2 at = pageOrg(pg) + ivec2(st.x, st.y & 63); PG[pg].act = uint(uPages.z);
               if (kind < 0.5) imageAtomicAdd(depB, at, am); else imageAtomicAdd(depW, at, am);
            }
            P[i].w = 0.0; return;
         }
         if (hit == 1 && float(l) == uDep.z && ((groundAt(c, l) & 1u) != 0u || (waterCode(c + uAnchor.xy) & 32u) != 0u && dugAt(waterCode(c + uAnchor.xy), f) > 1.0)) {  // into the water
            float mm = 4.18879 * x.x * x.x * x.x * uDep.x * 64000.0 * (uDep.w > 0.5 ? x.y : 1.0); for (int k = 0; k < 9; k++) { vec2 o = vec2(k % 3, k / 3) - 1.0, g = clamp(f + o * 0.125, vec2(0.0), vec2(0.999)); float w = mm * (o.x == 0.0 ? 0.5 : 0.25) * (o.y == 0.0 ? 0.5 : 0.25); intoWater(c + uAnchor.xy, g, kind < 0.5 ? w : 0.0, w); }
            P[i].w = 0.0; return;
         }
         if (hit == 1) { face = 0; uv = f; tv = v.xy; n = vec3(0.0, 0.0, 1.0); asp = vec2(1.0); }
         else { face = hit - 1; float h = clamp((p.z - float(l) * LEVEL) / LEVEL, 0.001, 0.999);
            uv = vec2(face == 1 ? f.x : f.y, 1.0 - h); tv = vec2(face == 1 ? v.x : v.y, -v.z); n = face == 1 ? vec3(0.0, 1.0, 0.0) : vec3(1.0, 0.0, 0.0); asp = vec2(1.0, LEVEL); }
         float sp = length(v.xyz), sina = clamp(abs(dot(v.xyz, n)) / max(sp, 1e-3), 0.22, 1.0);
         bool loose = v.w > 1.5;
         float r = x.x, vol = 4.18879 * r * r * r * uDep.x * (uDep.w > 0.5 ? x.y : 1.0);
         float R = loose ? r * (1.5 + min(0.32 * sp, 2.6)) : r * 1.9;
         float tl = length(tv); vec2 dir = tl > 1e-3 ? tv / tl : vec2(1.0, 0.0);
         float el = loose ? 1.0 / sina : 1.0;
         vec2 half_ = vec2(R * el * 1.5) ;
         vec2 lo = uv * asp - half_, hi = uv * asp + half_;
         uint s = floatBitsToUint(x.z);
         // the rim of a splash leaves again as a smaller drop: that part stays out of the stain
         bool rim = loose && r > 0.007 && sp > 3.0 && rnd(s) < uDep.y; float rk = 0.35 + 0.25 * rnd(s);
         if (rim) vol *= 1.0 - rk * rk * rk;
         float mm = vol * 1000.0 / (3.14159 * R * R * el);
         float a1 = rnd(s) * 6.28, a2 = rnd(s) * 6.28; float spine = loose ? clamp(sp * 0.05, 0.0, 0.42) : 0.0; float ns = 5.0 + floor(rnd(s) * 6.0);
         ivec2 q0 = ivec2(floor(lo / asp)), q1 = ivec2(floor(hi / asp));
         if (!FLAT(face)) { q0.y = q1.y = 0; }
         q0 = max(q0, ivec2(-1)); q1 = min(q1, ivec2(1));
         float hz = 0.05; bool later = false;
         for (int by = q0.y; by <= q1.y; by++) for (int bx = q0.x; bx <= q1.x; bx++) {
            ivec2 sq = c;
            if (FLAT(face)) {
               if (bx != 0 && blockW(bx > 0 ? c + ivec2(1, 0) : c, l, hz)) continue;
               if (by != 0 && blockN(by > 0 ? c + ivec2(0, 1) : c, l, hz)) continue;
               sq += ivec2(bx, by);
               if ((bx != 0 || by != 0) && ((cellAt(sq, l) & (FLOOR | VALID)) == VALID || (groundAt(sq, l) & 1u) != 0u)) continue;
            } else {
               sq += face == 1 ? ivec2(bx, 0) : ivec2(0, bx);
               if (bx != 0 && ((cellAt(sq, l) & (face == 1 ? WALLN : WALLW)) == 0u || fenceAt(sq, l, face == 1 ? WALLN : WALLW))) continue;
            }
            uint pg = pageFor(sq + uAnchor.xy, l, face);
            if (pg == NONE) { if (bx == 0 && by == 0) later = true; continue; }
            if (later) continue;
            PG[pg].act = uint(uPages.z);
            vec2 b = vec2(bx, by);
            ivec2 t0 = max(ivec2(floor((lo / asp - b) * float(T))), ivec2(0)), t1 = min(ivec2(floor((hi / asp - b) * float(T))), ivec2(T - 1));
            t1 = min(t1, t0 + 63);
            ivec2 org = pageOrg(pg); bool any_ = false;
            for (int ty = t0.y; ty <= t1.y; ty++) for (int tx = t0.x; tx <= t1.x; tx++) {
               vec2 d = ((vec2(tx, ty) + 0.5) / float(T) + b - uv) * asp;
               vec2 e = vec2(dot(d, dir) / el, dot(d, vec2(-dir.y, dir.x)));
               float an = atan(e.y, e.x), rr = R * (1.0 + spine * (sin(an * ns + a1) * 0.6 + sin(an * (ns * 2.0 + 1.0) + a2) * 0.4) * (loose ? 0.6 + 0.8 * step(0.0, e.x) : 1.0));
               float q = length(e) / max(rr, 1e-4), tex_ = 0.6 / float(T) / R;
               float w = loose ? 1.0 - smoothstep(1.0 - tex_, 1.0 + tex_, q) : exp(-2.2 * q * q) * 2.216;  // (integrates to the volume inside 1.5 R)
               if (w < 0.01) continue;
               uint amount = uint(min(mm * w, 60.0) * 4096.0);
               if (kind < 0.5) imageAtomicAdd(depB, org + ivec2(tx, ty), amount); else imageAtomicAdd(depW, org + ivec2(tx, ty), amount);
               any_ = true;
            }
            if (!any_ && bx == 0 && by == 0) {
               ivec2 t = clamp(ivec2(uv * float(T)), ivec2(0), ivec2(T - 1));
               float m2 = vol * 1000.0 * float(T) * float(T) / asp.y; uint amount = uint(min(m2, 20.0) * 4096.0);
               if (kind < 0.5) imageAtomicAdd(depB, org + t, amount); else imageAtomicAdd(depW, org + t, amount);
            }
         }
         if (later) return;  // its page is being made
         if (rim) {
            // the rim of the splash: a part leaves again as a smaller drop
            float a = rnd(s) * 6.2831853, k = 0.12 + 0.22 * rnd(s);
            vec3 t1 = abs(n.z) > 0.5 ? vec3(1.0, 0.0, 0.0) : vec3(0.0, 0.0, 1.0), t2 = cross(n, t1), vt = v.xyz - n * dot(v.xyz, n);
            vec3 nv = vt * 0.45 + (t1 * cos(a) + t2 * sin(a)) * sp * k + n * sp * (0.1 + 0.2 * rnd(s));
            P[i].xyz = p.xyz + n * 0.02; V[i].xyz = nv; X[i] = vec4(r * rk, 0.0, rnd(s), 0.0);
            return;
         }
         P[i].w = 0.0;
      }
      """;

   /** Pass 0 (one invocation): counters; pass 1: the neighbours of every page, pools running over an edge, the pages to step. */
   static final String LIST = LiquidGlsl.COMMON + LiquidStreets.GLSL + PAGES + ALLOC + """
      layout(local_size_x = 64) in;
      uniform int uPass;
      uniform float uAwake;  // frames a page stays awake after the last change
      uniform vec2 uWash;    // rain, snowfall
      uniform ivec2 uMap;    // the map's first square: what lies outside its 60 x 60 would read another square's word
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (uPass == 0) {
            if (i > 0u) return;
            PC[1] = uint(T / 8); PC[2] = uint(T / 8); PC[3] = 0u;
            PC[4] = 4u; PC[5] = min(PC[0], uint(uPages.x)); PC[6] = 0u; PC[7] = 0u;
            return;
         }
         if (i >= uint(uPages.x) || PG[i].used == 0u) return;
         ivec2 a = pageSq(i), c = a - uAnchor.xy; int l = pageLevel(i), face = pageFace(i);
         if (any(lessThan(a, uMap)) || any(greaterThanEqual(a, uMap + 60)) || (cellAt(c, l) & VALID) == 0u) return;  // it stays as it is
         uint e = PG[i].edge; PG[i].edge = 0u;
         const float hz = 0.05;
         if (FLAT(face)) {
            ivec2 d[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1));
            for (int k = 0; k < 4; k++) {
               bool b = k == 0 ? blockW(c, l, hz) : k == 1 ? blockW(c + ivec2(1, 0), l, hz) : k == 2 ? blockN(c, l, hz) : blockN(c + ivec2(0, 1), l, hz);
               uint w = cellAt(c + d[k], l);
               if (b && (groundAt(c + d[k], l) & 1u) != 0u && fenceAt(k == 1 || k == 3 ? c + d[k] : c, l, k < 2 ? WALLW : WALLN)) b = false;  // under a bridge's rail into the water
               if (b || (w & (FLOOR | VALID)) != (FLOOR | VALID)) { PG[i].nb[k] = SHUT; continue; }
               if ((groundAt(c + d[k], l) & 1u) != 0u) { PG[i].nb[k] = POOL; continue; }
               uint q = findPage(a + d[k], l, face);
               if (q == NONE && l == 0) {  // over a kerb nothing runs up
                  uint g = groundAt(c, 0), m = groundAt(c + d[k], 0); if (((g ^ m) & ROAD) != 0u && (g & ROAD) != 0u && ((k == 1 || k == 3 ? m : g) & (k < 2 ? KERBW : KERBN)) != 0u) q = SHUT;
               }
               if (q == NONE && (e & (1u << k)) != 0u) q = pageFor(a + d[k], l, face);
               PG[i].nb[k] = q;
            }
         } else if (SKIN(face)) {
            PG[i].nb[0] = PG[i].nb[1] = SHUT;
            PG[i].nb[2] = !LOWER(face) ? SHUT : (e & 4u) != 0u ? pageFor(a, l, face + 1) : findPage(a, l, face + 1);
            PG[i].nb[3] = LOWER(face) ? SHUT : (e & 8u) != 0u ? pageFor(a, l, face - 1) : findPage(a, l, face - 1);
            if ((e & 16u) != 0u) pageFor(a, l, 0);  // it drips: the floor under it
         } else {
            ivec2 d = face == 1 ? ivec2(1, 0) : ivec2(0, 1); uint m = face == 1 ? WALLN : WALLW;
            PG[i].nb[0] = (cellAt(c - d, l) & m) != 0u ? findPage(a - d, l, face) : SHUT;
            PG[i].nb[1] = (cellAt(c + d, l) & m) != 0u ? findPage(a + d, l, face) : SHUT;
            PG[i].nb[2] = SHUT;
            PG[i].nb[3] = (e & 8u) != 0u ? pageFor(a, l, 0) : findPage(a, l, 0);  // under the wall: the floor
         }
         // where something moves: every step; a pool that has settled: each 16th, in which it dries and the rain washes it
         // (and what dried long ago, when it rains or snows on it)
         bool tick = ((uint(uPages.z) + i) & 15u) == 0u, wash = false;
         if (tick && uWash.x + uWash.y > 0.0 && (PG[i].m[0] | PG[i].m[1]) != 0u && (FLAT(face) || SKIN(face))) { uint w = cellAt(c, l); wash = (w & (SKY | VALID)) == (SKY | VALID) && (uWash.x > 0.0 || (w & SNOW) != 0u); }
         if (uint(uPages.z) - PG[i].act < uint(uAwake) || tick && uint(uPages.z) - PG[i].born < 40u || wash) { PL[atomicAdd(PC[3], 1u)] = i; }
      }
      """;

   static final String STEP = LiquidGlsl.COMMON + LiquidGlsl.GUST + LiquidGlsl.WIND + LiquidStreets.GLSL + PAGES + LiquidWatersGlsl.waters(11, true) + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(binding = 2) uniform sampler2D water; layout(r32ui, binding = 4) uniform uimage2D ink; uniform int uWater;  // the water on the ground: what the film gives up goes into it
      layout(binding = 0) uniform sampler2D film;
      layout(binding = 1) uniform sampler2DArray flow;
      layout(rgba16f, binding = 0) writeonly uniform image2D filmOut;
      layout(r32ui, binding = 1) uniform uimage2D depB;
      layout(r32ui, binding = 2) uniform uimage2D depW;
      layout(rgba16f, binding = 3) writeonly uniform image2DArray flowOut;
      uniform vec4 uFilm;   // blood mobility, water mobility, pinned depth (mm), seconds to dry
      uniform vec4 uFilm2;  // rain (mm/s), seconds to set, how fast falling snow covers a stain on snow (a second), tension
      uint pg; ivec2 org; int face; float bedAmp;
      float h21(ivec2 p) { return float(hashu(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u) >> 8) / 16777216.0; }
      void toWater(ivec2 q, float mm) { if (uWater != 0) imageAtomicAdd(ink, q, uint(mm * 262144.0 + h21(ivec2(gl_GlobalInvocationID.xy) + int(uPages.z) * ivec2(37, 91)))); }  // (64 texels on one of the water's)
      float vnoise(vec2 p) { ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
         return mix(mix(h21(i), h21(i + ivec2(1, 0)), f.x), mix(h21(i + ivec2(0, 1)), h21(i + ivec2(1, 1)), f.x), f.y); }
      // the ground's own unevenness (mm): what a pool follows
      float bedRaw(ivec2 t) { if (!FLAT(face)) return 0.0; vec2 w = (vec2(pageSq(pg) & 1023) * float(T) + vec2(t) + 0.5) / float(T); return bedAmp * (vnoise(w * 1.7) * 1.4 + vnoise(w * 5.3) * 0.6 + vnoise(w * 15.1) * 0.22); }
      bool find(inout ivec2 t, out uint q) {
         q = pg;
         if (t.x < 0) { q = PG[pg].nb[0]; t.x += T; } else if (t.x >= T) { q = PG[pg].nb[1]; t.x -= T; }
         if (q >= SHUT) return false;
         if (t.y < 0) { q = PG[q].nb[2]; t.y += T; } else if (t.y >= T) { q = FLAT(face) || SKIN(face) ? PG[q].nb[3] : SHUT; t.y -= T; }
         return q < SHUT;
      }
      vec4 rdRaw(ivec2 t) { uint q; if (!find(t, q)) return vec4(-1.0); return PG[q].fresh != 0u ? vec4(0.0) : texelFetch(film, pageOrg(q) + t, 0); }
      vec4 fl(ivec2 t, int k) { uint q; if (!find(t, q)) return vec4(0.0); return PG[q].fresh != 0u ? vec4(0.0) : texelFetch(flow, ivec3(pageOrg(q) + t, k), 0); }
      // to a value a half float holds, up or down by chance: a plain store cuts, and a flowing pool would lose 2 % a second
      float half_(float v, float r) { if (v < 1e-4) return v; float u = exp2(floor(log2(v)) - 10.0); return floor(v / u + r * 0.998) * u; }
      float lap4(float c, float a, float b, float d, float e) { return (a < 0.0 ? 0.0 : a - c) + (b < 0.0 ? 0.0 : b - c) + (d < 0.0 ? 0.0 : d - c) + (e < 0.0 ? 0.0 : e - c); }
      float pinRaw(ivec2 t) { return uFilm.z * (0.55 + 0.9 * vnoise((vec2(pageSq(pg) & 1023) + (vec2(t) + 0.5) / float(T)) * 21.0)); }
      // what an 8 x 8 block needs, once for its 64 texels: the film with two texels round it, the ground's height and the pinning
      shared vec4 gS[144]; shared float gB[144], gP[144]; ivec2 gO;
      int gi(ivec2 t) { ivec2 k = t - gO; return k.y * 12 + k.x; }
      vec4 rd(ivec2 t) { return gS[gi(t)]; }
      float bed(ivec2 t) { return gB[gi(t)]; }
      float pinAt(ivec2 t) { return gP[gi(t)]; }
      float conc(vec4 s) { return clamp(s.y / max(s.x, 1e-3), 0.0, 1.0); }
      // thin film: what runs from a (depth ha, surface pa) to b through one face in this step, mm
      bool steep = false;  // this side lies on a street's fall
      float lim = 0.2;  // (with surface tension less: a pool deep enough to reach it kept a pattern of stripes)
      float thin(vec4 a, vec4 b, float pa, float pb, float drive, float dx, float pin) {
         float dp = pa - pb, g = dp / dx * 0.001 + drive; vec4 u = g > 0.0 ? a : b; float hb = g > 0.0 ? b.x : a.x;
         if (u.x < 0.02) return 0.0;
         float c = conc(u), mob = mix(uFilm.y, uFilm.x, c) / (1.0 + 30.0 * u.w * u.w * c);
         float hc = pin * mix(0.35, 1.0, c);
         if (hb < 0.08 && u.x < hc) return 0.0;  // the edge of the pool holds until it is deep enough
         // explicit step: the levelling part stays under the stable limit however deep the liquid is
         float k = mob * u.x * u.x * u.x * uStep.x / dx;
         float run = k * drive; if (steep) run /= 1.0 + abs(run) / (0.14 * u.x);  // (faster and it would go in combs)
         float q = min(k * 0.001 / dx, lim) * dp + run, m = 0.2 * max((steep && q * g < 0.0 ? hb : u.x) - 0.02, 0.0);  // (the levelling held back, the drive may turn it round: then the other one gives)
         return clamp(q, -m, m);
      }
      // what runs off a wall's foot goes onto the floor under it
      void foot(ivec2 t, float mm, float c) {
         uint q = PG[pg].nb[3]; atomicOr(PG[pg].edge, 8u); if (q >= SHUT) return;
         ivec2 ft = pageOrg(q) + (face == 1 ? ivec2(t.x, 1) : ivec2(1, t.x)); float am = mm * LEVEL * 4096.0;
         imageAtomicAdd(depB, ft, uint(am * c)); imageAtomicAdd(depW, ft, uint(am * (1.0 - c))); PG[q].act = uint(uPages.z);
      }
      vec4 left_ = vec4(0.0);  // what the texel holds after the step
      shared uint sAny, sOcc, sWet, sMov, sChg;
      shared vec2 sW[5];  // the wind over the page: at the middle of its four edges (the same place, so the same wind, from both sides of one), and inside
      const float FALL = 0.012;
      shared vec2 sG[5]; shared float sK[4];  // the street's fall, as a slope (a pool on it must be seen to run: steeper than the water has it); the step at a kerb (mm)
      void winds() {
         ivec2 c = pageSq(pg) - uAnchor.xy; int lv = pageLevel(pg); uint g = FLAT(face) && lv == 0 ? groundAt(c, 0) : 0u; vec2 f0 = fallOf(g) * FALL; ivec2 D[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1));
         for (int k = 0; k < 5; k++) sG[k] = f0; for (int k = 0; k < 4; k++) sK[k] = 0.0;
         if (FLAT(face) && lv == 0) for (int k = 0; k < 4; k++) { uint q = groundAt(c + D[k], 0); if (((q | g) & ROAD) == 0u) continue; sG[k] = 0.5 * (f0 + fallOf(q) * FALL); if (((q ^ g) & ROAD) != 0u && ((k == 1 || k == 3 ? q : g) & (k < 2 ? KERBW : KERBN)) != 0u) sK[k] = (g & ROAD) != 0u ? 90.0 : -90.0; }
         vec3 o = vec3(vec2(pageSq(pg) - uAnchor.xy), float(pageLevel(pg)) * LEVEL + (FLAT(face) ? 0.08 : 1.2));
         for (int k = 0; k < 5; k++) { vec2 e = k == 4 ? vec2(0.5) : k < 2 ? vec2(float(k), 0.5) : vec2(0.5, float(k - 2));
            if (face == 1) e = vec2(k < 2 ? float(k) : 0.5, 0.15); else if (face == 2) e = vec2(0.15, k < 2 ? float(k) : 0.5);
            sW[k] = windAt(o + vec3(e, 0.0)).xy; }
      }
      // the wind's pull on a film between two texels, as a slope (its shear over the weight of the film)
      // the street's fall through a texel's face; a gutter is level right at its kerb, so that blood runs along it and does not pile up in a line
      float fallAt(int k, int e, ivec2 t) {
         if (!FLAT(face)) return 0.0; int a = k >> 1; float g = a == 0 ? sG[e].x : sG[e].y, x = float((a == 0 ? t.x : t.y) + (k & 1)) / float(T);
         return g < 0.0 && sK[a * 2] > 0.0 ? g * smoothstep(0.0, 0.5, x) : g > 0.0 && sK[a * 2 + 1] > 0.0 ? g * smoothstep(0.0, 0.5, 1.0 - x) : g;
      }
      float shear(int k, ivec2 t, float h) {
         int e = k == 0 && t.x == 0 || k == 1 && t.x == T - 1 || k == 2 && t.y == 0 || k == 3 && t.y == T - 1 ? k : 4; vec2 w = sW[e]; float a = FLAT(face) ? (k < 2 ? w.x : w.y) : k > 1 ? 0.0 : face == 1 ? w.x : w.y;
         a = a * length(w) * 0.0008 / max(h, 0.3) + fallAt(k, e, t); return (k & 1) == 1 ? a : -a;
      }
      // down a street the pool's edge gives way sooner: it runs out in a tongue
      float slip(int k, ivec2 t) {
         if (!FLAT(face)) return 1.0; int e = k == 0 && t.x == 0 || k == 1 && t.x == T - 1 || k == 2 && t.y == 0 || k == 3 && t.y == T - 1 ? k : 4;
         return 1.0 - 0.75 * min(1.0, abs(k < 2 ? sG[e].x : sG[e].y) * 10.0);
      }
      void texel(); 
      bool moves(uint q, ivec2 b) { return q < SHUT && (PG[q].fresh != 0u || (PG[q].a[b.y >> 2] >> uint((b.y & 3) * 8 + b.x) & 1u) != 0u); }
      bool full(uint q, ivec2 b) { return q < SHUT && (PG[q].fresh != 0u || (PG[q].m[b.y >> 2] >> uint((b.y & 3) * 8 + b.x) & 1u) != 0u); }
      // a block in which nothing moves, beside it neither, and nothing lands, stays as it is; each 16th step all that hold something (they dry, the rain washes them)
      void main() {
         pg = PL[gl_WorkGroupID.z]; org = pageOrg(pg); face = pageFace(pg);
         ivec2 b = ivec2(gl_WorkGroupID.xy), at = org + b * 8 + ivec2(gl_LocalInvocationID.xy); uint bit = 1u << uint((b.y & 3) * 8 + b.x); int w = b.y >> 2;
         if (gl_LocalInvocationIndex == 0u) { sAny = 0u; sOcc = 0u; sWet = 0u; sMov = 0u; sChg = 0u; }
         memoryBarrierShared(); barrier();
         if ((imageLoad(depB, at).x | imageLoad(depW, at).x) != 0u) atomicOr(sAny, 1u);
         if (gl_LocalInvocationIndex == 0u) {
            bool near = PG[pg].fresh != 0u || uPages.w >= 2, tick = ((uint(uPages.z) + pg) & 15u) == 0u;
            for (int k = 0; k < 9 && !near; k++) { ivec2 c = b + ivec2(k % 3, k / 3) - 1; uint q = pg;
               if (c.x < 0) { q = PG[q].nb[0]; c.x = 7; } else if (c.x > 7) { q = PG[q].nb[1]; c.x = 0; }
               if (q < SHUT) { if (c.y < 0) { q = PG[q].nb[2]; c.y = 7; } else if (c.y > 7) { q = FLAT(face) || SKIN(face) ? PG[q].nb[3] : SHUT; c.y = 0; } }
               near = tick ? full(q, c) : moves(q, c); }
            if (near) atomicOr(sAny, 1u);
         }
         memoryBarrierShared(); barrier();
         if (sAny == 0u) { if (gl_LocalInvocationIndex == 0u) atomicAnd(PG[pg].s[w], ~bit); return; }
         gO = b * 8 - 2;
         for (int k = int(gl_LocalInvocationIndex); k < 144; k += 64) { vec4 v = rdRaw(gO + ivec2(k % 12, k / 12)); gS[k] = v; if (v.x > 0.02) atomicOr(sWet, 1u); }
         if (gl_LocalInvocationIndex == 0u) winds();
         memoryBarrierShared(); barrier();
         if (sWet != 0u) for (int k = int(gl_LocalInvocationIndex); k < 144; k += 64) { ivec2 q = gO + ivec2(k % 12, k / 12); gB[k] = bedRaw(q); gP[k] = pinRaw(q); }
         memoryBarrierShared(); barrier();
         texel();
         if (max(left_.x, max(left_.y, left_.z)) > 0.0) atomicOr(sOcc, 1u);
         if (any(notEqual(left_, rd(b * 8 + ivec2(gl_LocalInvocationID.xy))))) atomicOr(sChg, 1u);
         memoryBarrierShared(); barrier();
         if (gl_LocalInvocationIndex == 0u) { if (sChg != 0u) PG[pg].chg = uint(uPages.z); atomicOr(PG[pg].s[w], bit); if (sOcc != 0u) atomicOr(PG[pg].n[w], bit); else atomicAnd(PG[pg].n[w], ~bit); if (sMov != 0u) atomicOr(PG[pg].b[w], bit); else atomicAnd(PG[pg].b[w], ~bit); }
      }
      void texel() {
         ivec2 t = ivec2(gl_WorkGroupID.xy * 8u + gl_LocalInvocationID.xy), at = org + t;
         ivec2 sq = pageSq(pg); int l = pageLevel(pg);
         uint w = cellAt(sq - uAnchor.xy, l); bool sky = (FLAT(face) || SKIN(face)) && (w & SKY) != 0u, snow = FLAT(face) && (w & SNOW) != 0u;
         bedAmp = sky ? 1.5 : 0.35;
         vec4 s = rd(t); float dt = uStep.x; int model = uPages.w;
         vec2 dx = vec2(1.0 / float(T), FLAT(face) ? 1.0 / float(T) : LEVEL / float(T));
         float addB = float(imageLoad(depB, at).x) / 4096.0, addW = float(imageLoad(depW, at).x) / 4096.0;
         imageStore(depB, at, uvec4(0)); imageStore(depW, at, uvec4(0));
         float moved = 0.0, dh = 0.0, db = 0.0; vec4 f0 = vec4(0.0), f1 = vec4(0.0), f2 = vec4(0.0);
         ivec2 D[4] = ivec2[4](ivec2(-1, 0), ivec2(1, 0), ivec2(0, -1), ivec2(0, 1));
         vec4 nb[4]; for (int k = 0; k < 4; k++) nb[k] = rd(t + D[k]);
         vec2 pull[5]; int skin_ = 0; vec4 k0 = vec4(0.0); ivec2 kt = ivec2(t.x, t.y + (LOWER(face) ? 64 : 0));
         if (SKIN(face)) {
            // on furniture: what a texel's neighbour is comes from its shape; the weight pulls along the surface (page texels a metre)
            if ((w & VALID) == 0u) { left_ = s; imageStore(filmOut, at, s); return; }  // (the map does not know the square now)
            skin_ = layerOf(w, face < 5 ? 0u : fitAt(sq - uAnchor.xy, l), face); if (skin_ == 0 && face > 4) { left_ = s; imageStore(filmOut, at, s); return; }  // (a door that stands the other way keeps what is on it)
            k0 = skin_ == 0 ? vec4(0.0) : skinAt(kt, skin_); dx = vec2(1.0 / 39.2);
            if (k0.a < 0.5) { imageStore(filmOut, at, vec4(0.0)); return; }
            for (int k = 0; k < 5; k++) {
               vec4 kk = k == 4 ? k0 : skinAt(kt + D[k], skin_); pull[k] = vec2(0.0);
               if (kk.a < 0.5 || abs(kk.r - k0.r) > 0.04) { nb[k & 3] = k < 4 ? vec4(-2.0) : nb[k & 3]; continue; }
               vec3 n = skinNormal(kk), g = vec3(0.0, 0.0, -1.0) + n * n.z; pull[k] = vec2(32.0 * (g.x - g.y), 16.0 * (g.x + g.y - 6.0 * g.z / LEVEL)) / 39.2 * 0.7;
            }
         }
         float dz = 0.0, fresh = s.w;
         if (FLAT(face)) for (int k = 0; k < 4; k++) {  // snow and bare ground: nothing runs across the edge
            ivec2 n = t + D[k]; if (n.x >= 0 && n.x < T && n.y >= 0 && n.y < T) continue;
            if (((cellAt(sq + D[k] - uAnchor.xy, l) & SNOW) != 0u) != snow) nb[k] = vec4(-2.0);
         }
         if (snow) {  // it soaks in and creeps on between the grains while it is fresh, past what they hold
            for (int k = 0; k < 4; k++) {
               if (nb[k].x < 0.0) { if (nb[k].x > -1.5 && s.z > 1.2 && s.w > 0.2 && PG[pg].nb[k] == NONE) atomicOr(PG[pg].edge, 1u << k); continue; }
               float q = 0.16 * max(s.w, nb[k].w) * (max(s.z - 0.35, 0.0) - max(nb[k].z - 0.35, 0.0)) * (0.35 + 1.3 * vnoise((vec2(pageSq(pg) & 1023) * float(T) + vec2(t) + 0.5 * vec2(D[k]) + 0.5) * 0.45));
               dz -= q; if (q < -1e-3) fresh = max(fresh, nb[k].w * 0.985); moved = max(moved, abs(q)); }
         }
         float wet = snow ? 0.0 : max(s.x, max(max(nb[0].x, nb[1].x), max(nb[2].x, nb[3].x)));
         float z0 = wet > 0.02 ? bed(t) : 0.0;
         if ((model == 1 || SKIN(face)) && wet > 0.02) {
            // both sides of a face must see the same pressures and the same threshold, or liquid is made and lost
            float ten = uFilm2.w * 0.25, pre[4], ps = s.x; float pin0 = pinAt(t);
            if (FLAT(face)) {
               lim = 0.2 / (1.0 + 8.0 * ten);  // neighbours that alternate by A push with 2 A (1 + 8 ten)
               vec4 dg[4]; dg[0] = rd(t + ivec2(-1, -1)); dg[1] = rd(t + ivec2(1, -1)); dg[2] = rd(t + ivec2(-1, 1)); dg[3] = rd(t + ivec2(1, 1));
               ps = s.x + z0 - ten * lap4(s.x, nb[0].x, nb[1].x, nb[2].x, nb[3].x);
               for (int k = 0; k < 4; k++) {
                  float far_ = rd(t + D[k] * 2).x, a = k < 2 ? dg[k].x : dg[(k - 2) * 2].x, c = k < 2 ? dg[k + 2].x : dg[(k - 2) * 2 + 1].x;
                  pre[k] = nb[k].x + bed(t + D[k]) - ten * lap4(nb[k].x, s.x, far_, a, c);
                  ivec2 n = t + D[k]; if (n.x < 0 || n.x >= T || n.y < 0 || n.y >= T) pre[k] += sK[k];
               }
            } else { ps = s.x * 0.15; for (int k = 0; k < 4; k++) pre[k] = nb[k].x * 0.15; }
            for (int k = 0; k < 4; k++) {
               float drive = !FLAT(face) && k >= 2 ? (k == 3 ? 0.7 : -0.7) : 0.0, d = k < 2 ? dx.x : dx.y;
               if (!SKIN(face)) drive += shear(k, t, 0.5 * (s.x + max(nb[k].x, 0.0)));
               if (SKIN(face)) {
                  float p2 = 0.5 * (k < 2 ? pull[4].x + pull[k].x : pull[4].y + pull[k].y); drive = (k & 1) == 1 ? p2 : -p2;
                  if (nb[k].x < 0.0) {
                     if (nb[k].x > -1.5) { if (s.x > 0.1 && PG[pg].nb[k] == NONE) atomicOr(PG[pg].edge, 1u << k); }  // the tile's other half
                     else if (k == 3 && pull[4].y > 0.15) {  // its lower edge: it drips onto the floor
                        float q3 = thin(s, vec4(0.2, 0.0, 0.0, 0.0), s.x, 0.0, pull[4].y, d, 0.0);
                        if (q3 > 0.0) {
                           uint q = findPage(sq, l, 0);
                           if (q >= SHUT) atomicOr(PG[pg].edge, 16u);
                           else { vec3 at3 = skinPos(kt, k0.r); ivec2 ft = pageOrg(q) + clamp(ivec2(at3.xy * float(T)), ivec2(0), ivec2(T - 1)); float am = q3 * 3.2 * 4096.0;
                              dh -= q3; db -= q3 * conc(s); moved = max(moved, q3); imageAtomicAdd(depB, ft, uint(am * conc(s))); imageAtomicAdd(depW, ft, uint(am * (1.0 - conc(s)))); PG[q].act = uint(uPages.z); }
                        }
                     }
                     continue;
                  }
               }
               if (nb[k].x < 0.0) {
                  uint q = PG[pg].nb[k];
                  if (FLAT(face) && q == NONE && s.x > uFilm.z * 0.5) atomicOr(PG[pg].edge, 1u << k);
                  if (FLAT(face) && q == POOL) {  // over the edge into the water
                     float q3 = thin(s, vec4(0.0), s.x + 1.0, 0.0, 0.1, d, pin0);
                     if (q3 > 0.0) { dh -= q3; db -= q3 * conc(s); moved = max(moved, q3); vec2 e = (vec2(t & (T - 1)) + 0.5) / float(T); if (k < 2) e.x = 1.0 - e.x; else e.y = 1.0 - e.y; intoWater(sq + D[k], e, q3 * conc(s) / 64.0, q3 / 64.0); }
                  }
                  if (!FLAT(face) && k == 3 && t.y == T - 1) {  // off the wall's foot onto the floor
                     float q3 = thin(s, vec4(0.2, 0.0, 0.0, 0.0), s.x, 0.0, drive, d, 0.0);
                     if (q3 > 0.0) { dh -= q3; db -= q3 * conc(s); moved = max(moved, q3); atomicOr(PG[pg].edge, 8u);
                        if (q < SHUT) { ivec2 ft = pageOrg(q) + (face == 1 ? ivec2(t.x, 1) : ivec2(1, t.x)); uint am = uint(q3 * LEVEL * 4096.0);
                           imageAtomicAdd(depB, ft, uint(float(am) * conc(s))); imageAtomicAdd(depW, ft, uint(float(am) * (1.0 - conc(s)))); PG[q].act = uint(uPages.z); } }
                  }
                  continue;
               }
               float yield_ = slip(k, t); steep = yield_ < 1.0; lim = 0.2 / (1.0 + 8.0 * ten) * mix(0.35, 1.0, yield_);  // (what runs down a street alternates sooner)
               float q = thin(s, nb[k], ps, pre[k], drive, d, min(pin0, pinAt(t + D[k])) * yield_);
               dh -= q; db -= q > 0.0 ? q * conc(s) : q * conc(nb[k]); moved = max(moved, abs(q));
            }
         } else if (model == 2 && wet > 0.02) {
            // virtual pipes (Mei 2007): the flow through each face keeps its momentum; blood is braked by its viscosity
            // F holds what leaves through each face this step (mm): last step's, so both sides move the same; then the next
            vec4 F = fl(t, 0); float c = conc(s), damp = exp(-dt * mix(1.2, 9.0, c) / max(s.x * 0.4, 0.15)), sum = 0.0;
            for (int k = 0; k < 4; k++) {
               float in_ = nb[k].x < 0.0 ? 0.0 : fl(t + D[k], 0)[k ^ 1], cn = nb[k].x < 0.0 ? 0.0 : conc(nb[k]);
               dh += in_ - F[k]; db += in_ * cn - F[k] * c; moved = max(moved, F[k]);
            }
            for (int k = 0; k < 4; k++) {
               float drive = !FLAT(face) ? (k == 3 ? 900.0 : k == 2 ? -900.0 : 0.0) : 0.0;
               if (nb[k].x < 0.0) { if (FLAT(face) && PG[pg].nb[k] == NONE && s.x > 0.4) atomicOr(PG[pg].edge, 1u << k); F[k] = 0.0; continue; }
               bool pinned = nb[k].x < 0.08 && s.x < uFilm.z * mix(0.3, 0.8, c);
               F[k] = pinned ? 0.0 : max(0.0, F[k] * damp + dt * dt * 9.81 * (s.x + z0 - nb[k].x - bed(t + D[k]) + drive * 0.001) * 22.0);
               sum += F[k];
            }
            // what will be there then, less what dries meanwhile
            if (!FLAT(face) && t.y == T - 1) { float q3 = min(max(s.x + dh - 0.12, 0.0), max(s.x - 0.12, 0.0)) * 0.35; if (q3 > 0.0) { moved = max(moved, q3); if (PG[pg].nb[3] < SHUT) { dh -= q3; db -= q3 * c; } foot(t, q3, c); } }
            float left = max((s.x + dh) * 0.99 - (FLAT(face) ? 0.03 : 0.20 * c + 0.03), 0.0);  // (a wall keeps a skin of what ran down it)
            F *= sum > 1e-6 ? min(1.0, 0.8 * left / sum) : 0.0; f0 = F;
         } else if (model == 3 && wet > 0.02) {
            // D2Q9 shallow water (Zhou 2004), lattice units: depth in mm / 10, gravity 0.12
            ivec2 E[9] = ivec2[9](ivec2(0), ivec2(1, 0), ivec2(0, 1), ivec2(-1, 0), ivec2(0, -1), ivec2(1, 1), ivec2(-1, 1), ivec2(-1, -1), ivec2(1, -1));
            int opp[9] = int[9](0, 3, 4, 1, 2, 7, 8, 5, 6); float f[9]; const float g = 0.12;
            for (int k = 0; k < 9; k++) {
               ivec2 q = t - E[k]; bool dry = false; vec4 sn = k == 0 ? s : ((q.x < 0 || q.x >= T) && (q.y < 0 || q.y >= T)) ? vec4(-1.0) : rd(q);
               ivec2 r = sn.x < 0.0 ? t : q; int kk = sn.x < 0.0 ? opp[k] : k;  // a wall or no page: bounce back
               if (sn.x < 0.0 && k > 0 && k < 5 && FLAT(face) && s.x > 0.4) { int e = k == 1 ? 0 : k == 3 ? 1 : k == 2 ? 2 : 3; if (PG[pg].nb[e] == NONE) atomicOr(PG[pg].edge, 1u << e); }
               f[k] = kk < 4 ? fl(r, 0)[kk] : kk < 8 ? fl(r, 1)[kk - 4] : fl(r, 2).x;
            }
            float h = 0.0; vec2 mu = vec2(0.0); for (int k = 0; k < 9; k++) { h += f[k]; mu += f[k] * vec2(E[k]); }
            float hs = s.x * 0.1; h = max(h, 0.0) + (addB + addW) * 0.1; dh = h * 10.0 - s.x - addB - addW;
            vec2 u = h > 0.004 ? mu / h : vec2(0.0); float c = conc(s);
            vec2 slope = -vec2(bed(t + ivec2(1, 0)) - bed(t - ivec2(1, 0)), bed(t + ivec2(0, 1)) - bed(t - ivec2(0, 1))) * 0.05; if (!FLAT(face)) slope = vec2(0.0, 0.4);
            u += slope * g; u *= exp(-mix(0.01, 0.12, c) / max(h * 3.0, 0.05)); if (h < 0.06 * uFilm.z) u *= 0.2;
            float m = length(u); if (m > 0.25) u *= 0.25 / m;
            float u2 = dot(u, u), tau = mix(0.7, 1.4, c), feq[9]; feq[0] = h - 5.0 * g * h * h / 6.0 - 2.0 * h * u2 / 3.0;
            for (int k = 1; k < 9; k++) { float eu = dot(vec2(E[k]), u), wk = k < 5 ? 1.0 : 0.25; feq[k] = wk * (g * h * h / 6.0 + h * eu / 3.0 + h * eu * eu / 2.0 - h * u2 / 6.0); }
            for (int k = 0; k < 9; k++) f[k] = max(0.0, mix(f[k], feq[k], 1.0 / tau));
            if (!FLAT(face) && t.y == T - 1) { float all_ = 0.0; for (int k = 0; k < 9; k++) all_ += f[k]; float q3 = max(all_ * 10.0 - 0.15, 0.0) * 0.35; if (q3 > 0.0 && PG[pg].nb[3] >= SHUT) foot(t, 0.0, 0.0); else if (q3 > 0.0) { for (int k = 0; k < 9; k++) f[k] *= 1.0 - q3 * 0.1 / all_; dh -= q3; moved = max(moved, q3); foot(t, q3, conc(s)); } }
            f0 = vec4(f[0], f[1], f[2], f[3]); f1 = vec4(f[4], f[5], f[6], f[7]); f2 = vec4(f[8], u, 0.0);
            // the blood goes with the water: semi-Lagrangian
            vec2 bp = vec2(t) - u; ivec2 bi = ivec2(floor(bp)); vec2 bf = bp - vec2(bi); float cc = 0.0, cw = 0.0;
            for (int k = 0; k < 4; k++) { ivec2 o = ivec2(k & 1, k >> 1); ivec2 q = bi + o; if ((q.x < 0 || q.x >= T) && (q.y < 0 || q.y >= T)) continue; vec4 sn = rd(q); if (sn.x < 0.01) continue; vec2 ww = mix(1.0 - bf, bf, vec2(o)); float wk = ww.x * ww.y; cc += conc(sn) * wk; cw += wk; }
            db = (cw > 0.0 ? cc / cw : c) * (s.x + dh) - s.y; moved = length(u) * h * 2.0;
         }
         float h0 = max(s.x + dh, 0.0), b0 = clamp(s.y + db, 0.0, h0);
         float h = h0 + addB + addW, b = b0 + addB, st = s.z, gel = h > 1e-3 ? s.w * h0 / max(h, 1e-3) : s.w;
         if (snow) {
            if (addB > 0.0) fresh = 1.0;
            float in_ = min(h, (0.4 + 2.5 * h) * dt * 2.0), c = h > 1e-4 ? clamp(b / h, 0.0, 1.0) : 0.0;
            h -= in_; b = max(0.0, b - in_ * c); st = max(0.0, st + dz + in_ * c); fresh = max(0.0, fresh - dt * 0.16);
            float dd_ = ((uint(uPages.z) + pg) & 15u) == 0u ? 16.0 * dt : 0.0; st -= st * min(1.0, uFilm2.z * dd_); if (st < 0.012) st = 0.0;
            if (h < 0.01) { st += b; h = b = 0.0; } st = min(st, 9.0);
            float di = h21(at + ivec2(uPages.z * 97, uPages.z * 57)); left_ = vec4(half_(h, di), half_(min(b, h), di), half_(st, di), st > 0.0 || h > 0.0 ? fresh : 0.0); imageStore(filmOut, at, left_);
            if (model >= 2) for (int k = 0; k < 3; k++) imageStore(flowOut, ivec3(at, k), vec4(0.0));
            if (h > 0.01 || st > 0.02 && fresh > 0.0) PG[pg].born = uint(uPages.z);
            if (moved > 2e-4 || addB + addW > 0.0 || h > 0.0 || fresh > 0.0 && st > 0.35) atomicOr(sMov, 1u);
            if (moved > 2e-4 || addB + addW > 0.0 || h > 0.0) { PG[pg].act = uint(uPages.z);
               for (int k = 0; k < 4; k++) { ivec2 n = t + D[k]; uint q = PG[pg].nb[k]; if ((n.x < 0 || n.x >= T || n.y < 0 || n.y >= T) && q < SHUT) PG[q].act = uint(uPages.z); } }
            return;
         }
         uint land = FLAT(face) && l == 0 ? groundAt(sq - uAnchor.xy, 0) : 0u; ivec2 wt = ivec2((sq & 63) * 8 + t / 8); int sk = sinkOf(land);
         if (sk > 0 && sk < 5 && h > 0.0) { float k = sinkIn(sk, (vec2(t) + 0.5) / float(T)) * min(1.0, 4.0 * dt); h -= h * k; b -= b * k; }  // it drips through the grate
         if (uWater != 0 && (land & ROAD) != 0u && b + st > 2e-3) {  // running water takes it along
            float d = texelFetch(water, wt, 0).x, k = min(1.0, smoothstep(0.3, 3.0, d) * 0.35 * dt), g = b * k; b -= g; h = max(b, h - g); toWater(wt, g);
            if (((uint(uPages.z) + pg) & 15u) == 0u) { k = min(1.0, smoothstep(0.3, 3.0, d) * 0.05 * 16.0 * dt); st -= st * k; toWater(wt, st * k); if (st < 2e-3) st = 0.0; }
            if (d > 0.3) { atomicOr(sMov, 1u); PG[pg].act = uint(uPages.z); }
         }
         // rain: thins it, takes dried blood up again and carries it away
         float dd = ((uint(uPages.z) + pg) & 15u) == 0u ? 16.0 * dt : 0.0;  // (in steps a half float can hold)
         if (sky && uFilm2.x > 0.0 && b + st < 2e-3) { h = 0.0; b = 0.0; st = 0.0; gel = 0.0; }  // (clean water is the ground's own: LiquidGroundGlsl)
         else if (sky && uFilm2.x > 0.0 && dd > 0.0) {
            float dt = dd;
            float drops = 0.5 + 1.0 * h21(at + ivec2(uPages.z * 131, uPages.z * 71)); h += uFilm2.x * dt * drops;
            float up = st * min(1.0, uFilm2.x * 0.035 * dt); st -= up; b += up; gel = max(0.0, gel - dt * 0.05);
            float out_ = min(h, (0.25 + h * 0.22) * uFilm2.x * dt); float g = b * out_ / max(h, 1e-3) * 0.6; b -= g; h -= out_; if ((land & ROAD) != 0u) toWater(wt, g);
         }
         // it sets and dries: thin parts first (the rim), the blood in it stays as a stain
         float dry = (h + 0.35) / uFilm.w * dd * (1.0 + 0.06 * length(sW[4])); if (uFilm2.x > 0.0 && sky) dry = 0.0;
         float cv = h > 1e-4 ? clamp(b / h, 0.0, 1.0) : 0.0; dry = min(dry, h); h -= dry; b = max(0.0, b - dry * cv); st = min(st + dry * cv, 6.0);
         if (h > 0.01) gel = min(1.0, gel + dd / uFilm2.y * (0.4 + 0.6 * smoothstep(1.5, 0.2, h))); else { st = min(st + b, 6.0); b = 0.0; h = 0.0; gel = 0.0; }
         if (model == 3 && h <= 0.0) { f0 = vec4(0.0); f1 = vec4(0.0); f2 = vec4(0.0); }  // (dried: what still moved here would come back every step)
         if (model == 3 && h > 0.0) { float k = h * 0.1 / max(f0.x + f0.y + f0.z + f0.w + f1.x + f1.y + f1.z + f1.w + f2.x, 1e-5); if (f0.x + f1.x + f2.x <= 0.0) { f0 = vec4(h * 0.1, 0.0, 0.0, 0.0); f1 = vec4(0.0); f2 = vec4(0.0); } else { f0 *= k; f1 *= k; f2.x *= k; } }
         float di = h21(at + ivec2(uPages.z * 97, uPages.z * 57)); left_ = vec4(half_(h, di), half_(min(b, h), di), half_(st, di), gel); imageStore(filmOut, at, left_);
         if (model >= 2) { for (int k = 0; k < 4; k++) f0[k] = half_(f0[k], h21(at + ivec2(uPages.z * 43 + k * 5, uPages.z * 23))); imageStore(flowOut, ivec3(at, 0), f0); }
         if (model == 3) { for (int k = 0; k < 4; k++) f1[k] = half_(f1[k], h21(at + ivec2(uPages.z * 31 + k * 7, uPages.z * 17))); f2.x = half_(f2.x, di); imageStore(flowOut, ivec3(at, 1), f1); imageStore(flowOut, ivec3(at, 2), f2); }
         if (h > 0.01 || (sky && uFilm2.x > 0.0 && st > 0.01)) PG[pg].born = uint(uPages.z);
         if (moved > 2e-4 || addB + addW > 0.0 || model >= 2 && h > 0.01 || sky && uFilm2.x > 0.0 && dd > 0.0 && h > 0.02) atomicOr(sMov, 1u);
         if (moved > 2e-4 || addB + addW > 0.0 || model >= 2 && h > 0.01) {
            PG[pg].act = uint(uPages.z);
            for (int k = 0; k < 4; k++) { ivec2 n = t + D[k]; uint q = PG[pg].nb[k]; if ((n.x < 0 || n.x >= T || n.y < 0 || n.y >= T) && q < SHUT) PG[q].act = uint(uPages.z); }  // what crosses the edge needs both sides awake
         }
      }
      """;

   /** The stepped pages back into the read texture, their "new" marks off. */
   static final String COPY = """
      #version 430
      layout(local_size_x = 8, local_size_y = 8) in;
      """ + PAGES + """
      layout(rgba16f, binding = 0) readonly uniform image2D src;
      layout(rgba16f, binding = 1) writeonly uniform image2D dst;
      layout(rgba16f, binding = 2) readonly uniform image2DArray fsrc;
      layout(rgba16f, binding = 3) writeonly uniform image2DArray fdst;
      void main() {
         uint pg = PL[gl_WorkGroupID.z]; ivec2 at = pageOrg(pg) + ivec2(gl_WorkGroupID.xy * 8u + gl_LocalInvocationID.xy);
         ivec2 b = ivec2(gl_WorkGroupID.xy); uint bit = 1u << uint((b.y & 3) * 8 + b.x); int w = b.y >> 2;
         if (gl_LocalInvocationIndex == 0u && b == ivec2(0)) PG[pg].fresh = 0u;
         if ((PG[pg].s[w] & bit) == 0u) return;
         if (gl_LocalInvocationIndex == 0u) { if ((PG[pg].n[w] & bit) != 0u) atomicOr(PG[pg].m[w], bit); else atomicAnd(PG[pg].m[w], ~bit); if ((PG[pg].b[w] & bit) != 0u) atomicOr(PG[pg].a[w], bit); else atomicAnd(PG[pg].a[w], ~bit); }
         imageStore(dst, at, imageLoad(src, at));
         if (uPages.w >= 2) imageStore(fdst, ivec3(at, 0), imageLoad(fsrc, ivec3(at, 0)));
         if (uPages.w == 3) { imageStore(fdst, ivec3(at, 1), imageLoad(fsrc, ivec3(at, 1))); imageStore(fdst, ivec3(at, 2), imageLoad(fsrc, ivec3(at, 2))); }
      }
      """;

   // ---- LiquidKeep: pages to the store and back

   /** What pages hold, two words a texel: for the store. */
   static final String TAKE = """
      #version 430
      layout(local_size_x = 8, local_size_y = 8) in;
      """ + PAGES + """
      layout(std430, binding = 0) writeonly buffer B0 { uint O[]; };
      layout(binding = 0) uniform sampler2D film;
      uniform int uTake[32];
      void main() {
         uint pg = uint(uTake[gl_WorkGroupID.z]); ivec2 t = ivec2(gl_WorkGroupID.xy * 8u + gl_LocalInvocationID.xy);
         vec4 s = PG[pg].fresh != 0u ? vec4(0.0) : texelFetch(film, pageOrg(pg) + t, 0);
         uint o = (gl_WorkGroupID.z * uint(T * T) + uint(t.y * T + t.x)) * 2u; O[o] = packHalf2x16(s.xy); O[o + 1u] = packHalf2x16(s.zw);
      }
      """;

   static final int GIVEN = 32; // pages a dispatch

   /** Pages from the store: a place for each (pass 0), then their texels (pass 1), added to what has landed there meanwhile. */
   static final String GIVE = """
      #version 430
      layout(local_size_x = 8, local_size_y = 8) in;
      """ + PAGES + ALLOC + """
      struct Give { uint k0, k1, m0, m1; uint wet, page, merged, pad_; };
      layout(std430, binding = 0) buffer B0 { Give G[32]; uint X[]; };
      layout(rgba16f, binding = 0) uniform image2D film;
      uniform ivec2 uPass;  // pass, pages
      void main() {
         if (uPass.x == 0) {
            uint i = gl_LocalInvocationIndex; if (i >= uint(uPass.y)) return;
            ivec2 a = ivec2(int(G[i].k0 & 0xffffu), int(G[i].k0 >> 16)); int l = int(G[i].k1 >> 4) - 64, face = int(G[i].k1 & 15u); uint now = uint(uPages.z);
            uint had = findPage(a, l, face), p = had != NONE ? had : pageFor(a, l, face); G[i].page = p; if (p == NONE) return;
            bool more = had != NONE && PG[p].fresh == 0u; G[i].merged = more ? 1u : 0u;
            uint wet = G[i].wet, m0 = G[i].m0, m1 = G[i].m1;
            PG[p].m[0] = more ? PG[p].m[0] | m0 : m0; PG[p].m[1] = more ? PG[p].m[1] | m1 : m1;
            if (wet != 0u) { PG[p].a[0] |= m0; PG[p].a[1] |= m1; }
            if (had == NONE || wet != 0u) PG[p].act = PG[p].born = wet != 0u ? now : now - 900u;
            PG[p].chg = more ? now : 0u; PG[p].fresh = 0u;
            return;
         }
         uint i = gl_WorkGroupID.z, p = G[i].page; if (p == NONE) return;
         ivec2 t = ivec2(gl_WorkGroupID.xy * 8u + gl_LocalInvocationID.xy), at = pageOrg(p) + t; uint o = (i * uint(T * T) + uint(t.y * T + t.x)) * 2u;
         vec4 v = vec4(unpackHalf2x16(X[o]), unpackHalf2x16(X[o + 1u]));
         if (G[i].merged != 0u) { vec4 s = imageLoad(film, at); v = vec4(s.x + v.x, s.y + v.y, min(s.z + v.z, 9.0), max(s.w, v.w)); }
         imageStore(film, at, v);
      }
      """;

   /** Pages given back: cleaned squares, and what the store has and is out of sight. */
   static final String DROP = """
      #version 430
      layout(local_size_x = 64) in;
      """ + PAGES + """
      layout(std430, binding = 0) readonly buffer B0 { uvec4 D[]; };  // k0, k1, unchanged since (all ones: whatever is on it)
      uniform int uDrop;
      void main() {
         uint i = gl_GlobalInvocationID.x; if (i >= uint(uDrop)) return;
         uvec4 d = D[i]; uint p = findPage(ivec2(int(d.x & 0xffffu), int(d.x >> 16)), int(d.y >> 4) - 64, int(d.y & 15u)); if (p == NONE) return;
         if (d.z != NONE && (PG[p].chg != d.z || PG[p].fresh != 0u || uint(uPages.z) - PG[p].act < 2u)) return;
         PT[PG[p].slot] = 0u; PG[p].used = 0u; PG[p].m[0] = PG[p].m[1] = PG[p].a[0] = PG[p].a[1] = 0u;
      }
      """;
}
