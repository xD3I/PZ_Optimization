package pzopt;

/**
 * What soles and tyres carry over the ground (pzopt.LiquidTracks). A mark is one contact with the floor: a foot set down, up to 0.4
 * squares of a wheel's way, of a body dragged along. LIFT goes through each carrier's marks in their order: what the film holds wet under
 * the mark comes onto the sole, and how much of what was on it already stays on the floor is written into the mark. PRESS lays that down in
 * the shape of a sole or a tread, as a stain with a little wet on it: the film's own step dries it, the rain washes it off.
 */
final class LiquidTracksGlsl {
   private LiquidTracksGlsl() {
   }

   static final int MARK = 16, CARRY = 4; // words

   private static final String MARKS = """
      #define FOOT 0u
      #define HOOF 1u
      #define TYRE 2u
      #define DRAG 3u
      #define HEAD 256u  // the first of its carrier's marks in this batch
      struct Mark { vec2 f, h; ivec3 sq; uint who; vec2 e; uint kind, gen; float lay; int next; float way, slip; };
      // f: the middle, from the square sq; h: the way it points; e: half length, half width; way: what it wears off (one footfall: 1, else squares), after LIFT the carrier's way so far
      struct Carry { float mm, other, way; uint gen; };  // on the sole (mm of blood); other: free for another substance
      layout(std430, binding = 4) buffer B4 { Mark M[]; };
      layout(std430, binding = 5) buffer B5 { Carry C[]; };
      uniform int uMarks; uniform ivec2 uMap;
      const uint LAWN = 134217728u;
      bool known(ivec2 s) { return all(greaterThanEqual(s, uMap)) && all(lessThan(s, uMap + 60)); }
      """;

   static final String LIFT = LiquidGlsl.COMMON + LiquidFilmGlsl.PAGES + MARKS + """
      layout(local_size_x = 16) in;
      layout(binding = 0) uniform sampler2D film;
      layout(binding = 2) uniform sampler2D water;
      uniform vec4 uCarry;  // how long a trail gets (1), rain (0..1), new pages: 0 none, 1 where one is free, 2 in place of old ones too; the ground's water is there
      const float FULL = 0.9, GAIN = 0.62, LEAST = 0.035;
      // a page for a print: never in place of one that is still in use (LiquidFilmGlsl.ALLOC makes room for a wound)
      void page(ivec2 a, int l) {
         if (findPage(a, l, 0) != NONE || uCarry.z < 0.5) return;
         uint s = uint((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)) * 16u, e = PT[s];
         if (e == NONE || atomicCompSwap(PT[s], e, NONE) != e) return;
         uint n = NONE;
         for (int k = 0; k < 24; k++) { uint c = atomicAdd(PC[0], 1u) % uint(uPages.x); if (PG[c].used == 0u || uCarry.z > 1.5 && uint(uPages.z) - PG[c].act > 7200u) { n = c; break; } }
         if (n == NONE) { PT[s] = e; return; }
         if (PG[n].used != 0u && PT[PG[n].slot] == n + 1u) PT[PG[n].slot] = 0u;
         PG[n].k0 = uint(a.x) & 0xffffu | uint(a.y) << 16; PG[n].k1 = uint(l + 64) << 4;
         PG[n].slot = s; PG[n].act = uint(uPages.z); PG[n].edge = 0u; PG[n].fresh = 1u; PG[n].used = 1u; PG[n].born = uint(uPages.z);
         for (int k = 0; k < 4; k++) PG[n].nb[k] = NONE;
         PG[n].m[0] = PG[n].m[1] = PG[n].a[0] = PG[n].a[1] = 0u; PG[n].chg = 0u;
         memoryBarrierBuffer();
         PT[s] = n + 1u;
      }
      // the wet blood under a mark, mm: what has set stays where it is, all but a trace; on snow what is still between the grains
      float soak(Mark m) {
         ivec2 at = ivec2(0x7fffffff); uint pg = NONE; bool snow = false; float s = 0.0; int wide = (m.kind & 15u) == DRAG ? 5 : 3;
         for (int k = 0; k < 5 * wide; k++) {
            vec2 p = m.f + m.h * m.e.x * (float(k / wide) - 2.0) * 0.42 + vec2(-m.h.y, m.h.x) * m.e.y * (float(k % wide) / float(wide - 1) * 2.0 - 1.0) * 0.75; ivec2 q = m.sq.xy + ivec2(floor(p));
            if (q != at) { at = q; pg = known(q) ? findPage(q, m.sq.z, 0) : NONE; snow = (cellAt(q, m.sq.z) & SNOW) != 0u; }
            if (pg == NONE || PG[pg].fresh != 0u) continue;
            vec4 v = texelFetch(film, pageOrg(pg) + clamp(ivec2(fract(p) * float(T)), ivec2(0), ivec2(T - 1)), 0);
            s += min(v.y * (1.0 - 0.85 * v.w) + (snow ? 0.4 * v.z * v.w : 0.0), 2.0);
         }
         return s / float(5 * wide);
      }
      void main() {
         uint i = gl_GlobalInvocationID.x; if (i >= uint(uMarks) || (M[i].kind & HEAD) == 0u) return;
         uint who = M[i].who; Carry c = C[who]; if (c.gen != M[i].gen) { c.mm = c.other = c.way = 0.0; c.gen = M[i].gen; }
         for (int k = int(i), n = 0; k >= 0 && k < uMarks && n < 512; k = M[k].next, n++) {
            Mark m = M[k]; uint kind = m.kind & 15u, w = known(m.sq.xy) ? cellAt(m.sq.xy, m.sq.z) : 0u; float lay = 0.0;
            c.way += kind < TYRE ? 1.0 : m.e.x;
            if ((w & (FLOOR | VALID)) == (FLOOR | VALID)) {
               float got = soak(m), was = c.mm, wear = m.way / ((kind == TYRE ? 7.0 : kind == DRAG ? 4.0 : 6.6) * uCarry.x);
               c.mm = max(c.mm, mix(c.mm, min(got * 1.5, FULL), 0.8));
               lay = was * GAIN; lay *= 1.0 - smoothstep(0.9, 1.6, got / max(lay, 1e-4));  // (in the pool itself it leaves nothing; the end of its own last print does not count)
               if ((w & LAWN) != 0u) wear *= 1.6;  // the blades wipe it off
               if ((w & SKY) != 0u) { wear += 0.30 * uCarry.y * min(m.way, 1.0);
                  if (uCarry.w > 0.5 && m.sq.z == 0) wear += 0.9 * smoothstep(0.3, 4.0, texelFetch(water, ivec2((m.sq.xy & 63) * 8 + clamp(ivec2(m.f * 8.0), ivec2(0), ivec2(7))), 0).x) * min(m.way, 1.0); }
               c.mm *= exp(-wear); if (c.mm * GAIN < LEAST) c.mm = 0.0;
               if ((groundAt(m.sq.xy, m.sq.z) & 1u) != 0u || lay < LEAST) lay = 0.0;
            } else c.mm = 0.0;
            M[k].lay = lay; M[k].way = c.way; if (kind >= TYRE) c.way += m.e.x;
            if (lay > 0.0) {
               vec2 r = abs(m.h) * m.e.x + abs(m.h.yx) * m.e.y; ivec2 a = ivec2(floor(m.f - r)), b = min(ivec2(floor(m.f + r)), a + 1);
               for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) { ivec2 q = m.sq.xy + ivec2(x, y); if (known(q) && (cellAt(q, m.sq.z) & (FLOOR | VALID)) == (FLOOR | VALID)) page(q, m.sq.z); }
            }
         }
         C[who] = c;
      }
      """;

   static final String PRESS = LiquidGlsl.COMMON + LiquidFilmGlsl.PAGES + MARKS + """
      layout(local_size_x = 64) in;
      layout(rgba16f, binding = 0) uniform image2D film;
      layout(r32ui, binding = 1) uniform uimage2D depB;
      float h21(ivec2 p) { return float(hashu(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u) >> 8) / 16777216.0; }
      float vnoise(vec2 p) { ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
         return mix(mix(h21(i), h21(i + ivec2(1, 0)), f.x), mix(h21(i + ivec2(0, 1)), h21(i + ivec2(1, 1)), f.x), f.y); }
      float oval(vec2 p, vec2 c, vec2 r) { return 1.0 - smoothstep(0.80, 1.16, length((p - c) / r)); }
      // the sole's print at p (along the foot, towards its outer side), of a foot 0.28 long
      float sole(vec2 p) {
         float ball = oval(p, vec2(0.048, 0.001), vec2(0.094, 0.055)), heel = oval(p, vec2(-0.094, 0.0), vec2(0.049, 0.043)), arch = oval(p, vec2(-0.03, 0.017), vec2(0.075, 0.021));
         float bars = 0.5 + 0.5 * cos(p.x * 6.2832 / 0.056 + p.y * p.y * 900.0);  // the profile: bars bent round the toe
         return max(max(ball * mix(0.45, 1.0, smoothstep(0.25, 0.75, bars)), heel * mix(0.62, 1.0, smoothstep(0.3, 0.7, 0.5 + 0.5 * cos(p.x * 6.2832 / 0.047)))), arch * 0.5);
      }
      float hoof(vec2 p) { p.y = abs(p.y); return oval(p, vec2(0.0, 0.021), vec2(0.045, 0.018)); }
      // the tread: two rows of slanting blocks and a rib between them, x along the way the wheel has gone; a slipping one smears it
      float tread(vec2 p, float half_, float slip) {
         float b = p.y / half_, a = abs(b); if (a > 1.0) return 0.0;
         float edge = 1.0 - smoothstep(0.86, 1.0, a), rib = 1.0 - smoothstep(0.12, 0.24, a), row = smoothstep(0.30, 0.40, a);
         float blocks = smoothstep(0.24, 0.52, 0.5 + 0.5 * sin(6.2832 * (p.x * 7.0 + a * 0.55 + (b > 0.0 ? 0.5 : 0.0))));
         edge *= smoothstep(0.10, 0.62, vnoise(vec2(mod(p.x, 2.2) * 2.6 + 7.0, b * 1.6)) * 0.55 + vnoise(vec2(mod(p.x, 2.2) * 11.0, b * 4.0 + 31.0)) * 0.45 + 0.12);  // where it took less, at each turn again
         return edge * mix(max(rib * 0.85, row * mix(0.12, 1.0, blocks)), 0.55 + 0.45 * vnoise(vec2(p.x * 3.0, b * 11.0)), smoothstep(0.15, 0.7, slip));
      }
      float smear(vec2 p, vec2 e, float way) {
         float b = p.y / e.y, n = vnoise(vec2(way * 1.7, b * 6.0)) * 0.6 + vnoise(vec2(way * 5.0, b * 17.0)) * 0.4;
         return smoothstep(0.30, 0.75, n + 0.28 * (1.0 - b * b)) * (1.0 - smoothstep(0.55, 1.0, abs(b)));
      }
      void main() {
         Mark m = M[gl_WorkGroupID.x]; if (m.lay <= 0.0) return;
         uint kind = m.kind & 15u; int l = m.sq.z; vec2 r = abs(m.h) * m.e.x + abs(m.h.yx) * m.e.y + (kind < TYRE ? 0.02 : 0.0), side = vec2(-m.h.y, m.h.x);
         ivec2 t0 = ivec2(floor((m.f - r) * float(T))), t1 = min(ivec2(floor((m.f + r) * float(T))), t0 + 95), n = t1 - t0 + 1, s0 = t0 >> 6;
         uint pg[4]; bool new_[4]; uvec2 occ[4];
         for (int k = 0; k < 4; k++) {  // the four squares it may reach; nothing goes through a wall
            ivec2 o = s0 + ivec2(k & 1, k >> 1), q = m.sq.xy + o; pg[k] = NONE; new_[k] = false; occ[k] = uvec2(0u);
            if (!known(q) || any(greaterThan(o * T, t1))) continue;
            if (o.x != 0 && blockW(m.sq.xy + ivec2(max(o.x, 0), 0), l, 0.05) || o.y != 0 && blockN(m.sq.xy + ivec2(0, max(o.y, 0)), l, 0.05)) continue;
            if (o.x != 0 && o.y != 0 && (blockW(m.sq.xy + ivec2(max(o.x, 0), o.y), l, 0.05) || blockN(m.sq.xy + ivec2(o.x, max(o.y, 0)), l, 0.05))) continue;
            pg[k] = findPage(q, l, 0); if (pg[k] != NONE) new_[k] = PG[pg[k]].fresh != 0u;
         }
         vec2 seed = vec2(m.sq.xy & 1023);
         for (int i = int(gl_LocalInvocationIndex); i < n.x * n.y; i += 64) {
            ivec2 t = t0 + ivec2(i % n.x, i / n.x), o = (t >> 6) - s0; if (any(greaterThan(o, ivec2(1)))) continue;
            int k = o.x + 2 * o.y; if (pg[k] == NONE) continue;
            vec2 d = (vec2(t) + 0.5) / float(T) - m.f, p = vec2(dot(d, m.h), dot(d, side)); float w;
            if (kind == FOOT) w = sole(vec2(p.x, (m.kind & 32u) != 0u ? p.y : -p.y) * 0.14 / m.e.x);
            else if (kind == HOOF) w = hoof(p);
            else { if (p.x < -m.e.x || p.x >= m.e.x) continue; w = kind == TYRE ? tread(vec2(m.way + p.x, p.y), m.e.y, m.slip) : smear(p, m.e, m.way + p.x); }
            if (w < 0.02) continue;
            vec2 g = seed + (vec2(t) + 0.5) / float(T); float grain = 0.6 * vnoise(g * 19.0) + 0.4 * vnoise(g * 47.0);
            w *= smoothstep(0.0, 1.0, (m.lay * 2.2 + 0.42 - grain) * 2.4);  // the less there is on it, the more places stay bare
            ivec2 at = pageOrg(pg[k]) + (t & (T - 1)); vec4 v = new_[k] ? vec4(0.0) : imageLoad(film, at);
            float add = m.lay * w * (0.75 + 0.5 * grain) - 0.7 * v.x; if (add < 0.004) continue;
            float in_ = new_[k] ? 0.0 : min(add, 0.16);
            if (in_ > 0.0) { v.z += in_ * clamp(1.6 - v.z, 0.0, 1.0); if ((cellAt(m.sq.xy + s0 + o, l) & SNOW) != 0u) v.w = max(v.w, 0.15); imageStore(film, at, v); ivec2 b = (t & (T - 1)) >> 3; occ[k][b.y >> 2] |= 1u << uint((b.y & 3) * 8 + b.x); }
            if (add - in_ > 0.01) imageAtomicAdd(depB, at, uint((add - in_) * 4096.0));
         }
         for (int k = 0; k < 4; k++) if (pg[k] != NONE) {
            if (occ[k].x != 0u) atomicOr(PG[pg[k]].m[0], occ[k].x); if (occ[k].y != 0u) atomicOr(PG[pg[k]].m[1], occ[k].y);
            PG[pg[k]].act = uint(uPages.z); if ((occ[k].x | occ[k].y) != 0u) PG[pg[k]].chg = uint(uPages.z);
         }
      }
      """;
}
