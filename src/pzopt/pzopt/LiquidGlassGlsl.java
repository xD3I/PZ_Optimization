package pzopt;

/**
 * Rain on glass (liquidGlass, pzopt.LiquidGlass). Every pane in view has a tile of one texture: the water that sits on it as a height (mm), the
 * wet way behind a run, where there is glass. Drops of the rain land on it as beads; one that has grown heavy enough lets go, runs, takes up
 * what it meets, leaves a wet line and small beads behind, stops when it has lost too much, gathers at the sill and drips off. The running drops are a few
 * a pane (MOVERS), stepped here; the ones that sit are only in the texture. Sizes are drawn about one and a half times what they are in nature: at
 * zoom 1 a house's window is 40 pixels wide.
 */
final class LiquidGlassGlsl {
   private LiquidGlassGlsl() {
   }

   static final int TW = 128, TH = 256, COLS = 12, ROWS = 6, TILES = COLS * ROWS, MOVERS = 32, PANE = 6, MV = 4;

   static final String PANES = "#define TW " + TW + "\n#define TH " + TH + "\n#define COLS " + COLS + "\n#define MOVERS " + MOVERS + "\n#define PANE " + PANE + "\n#define MVN " + MV + "\n" + """
      // a pane, by its tile: size (m) along the tile's two sides, texels a metre | what pulls (1 = the weight), the rain on it, its number |
      // the falling water's floor (m, 0: none is to be seen), 1: it stands in the dry, how wet it was when it came, the air along it |
      // its corner in the world, what it is (0 on a north edge, 1 on a west edge, 2 on a car) | light on our side, 1: the rain is on our side | how much it shows
      layout(std430, binding = 8) readonly buffer B8 { vec4 PN[]; };
      ivec2 tileOrg(int t) { return ivec2(t % COLS * TW, t / COLS * TH); }
      """;

   private static final String STATE = """
      layout(std430, binding = 9) buffer B9 { vec4 MV[]; };  // a mover: place (m), radius (m), what it does | speed, way left to the next bead, wandering | as it was a step ago | how bloody it is (0..1)
      layout(std430, binding = 10) readonly buffer B10 { int LS[]; };  // the tiles to step
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; return x ^ (x >> 16); }
      float rnd(inout uint s) { s = hashu(s + 0x9e3779b9u); return float(s >> 8) / 16777216.0; }
      float h21(ivec2 p) { return float(hashu(uint(p.x) * 73856093u ^ uint(p.y) * 19349663u) >> 8) / 16777216.0; }
      float vnoise(vec2 p) { ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f); return mix(mix(h21(i), h21(i + ivec2(1, 0)), f.x), mix(h21(i + ivec2(0, 1)), h21(i + ivec2(1, 1)), f.x), f.y); }
      """;

   static final String STEP = "#version 430\nlayout(local_size_x = " + MOVERS + ") in;\n" + PANES + STATE + """
      layout(rgba16f, binding = 0) uniform image2D map;      // water that sits (mm), wet way, glass, how bloody the water there is (0..1)
      layout(r32ui, binding = 1) uniform uimage2D heads;     // the running drops' own height (1/4096 mm) << 8, how bloody (1/255)
      layout(r16f, binding = 2) readonly uniform image2D stain;  // the blood that lies on the pane itself (mm), as the film has it
      uniform vec4 uT;   // seconds of this step, its number, 0 clears / 1 steps, warming up
      uniform vec4 uD;   // the radius (m) from which a drop runs, mm of water a second that dries, -, -
      const float CAP = 0.40;        // a drop is this high, of its radius
      const float VOL = 1.5708 * CAP; // its volume, of radius^3
      int tile; ivec2 org; vec2 size, dens; float dm, gotB = 0.0;  // gotB: how bloody what swap_ took was
      float red(float mm) { return 1.0 - exp(-mm * 5.0); }
      vec4 at(vec2 p) { ivec2 t = ivec2(p * dens); if (any(lessThan(p, vec2(0.0))) || any(greaterThanEqual(t, ivec2(TW, TH)))) return vec4(0.0); return imageLoad(map, org + t); }
      // every texel round a place: what lies there times take goes, and is given back in m3; a cap of radius r with this much height is laid down
      float swap_(vec2 p, float R, float take, float lay, float c) {
         ivec2 a = max(ivec2(floor((p - R) * dens)), ivec2(0)), b = min(ivec2(floor((p + R) * dens)), min(ivec2(TW, TH), ivec2(size * dens)) - 1); float got = 0.0, gb = 0.0;
         for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) {
            vec2 d = ((vec2(x, y) + 0.5) / dens - p) / R; float q = dot(d, d); if (q >= 1.0) continue; ivec2 t = org + ivec2(x, y); vec4 m = imageLoad(map, t); if (m.z < 0.02) continue;
            float g = m.x * take * smoothstep(1.0, 0.7, q), l = lay * (1.0 - q); got += g; gb += g * m.w; m.x -= g; m.w = m.x + l > 1e-4 ? (m.x * m.w + l * c) / (m.x + l) : m.w; m.x = min(m.x + l, 9.0); imageStore(map, t, m);
         }
         gotB = got > 1e-6 ? gb / got : 0.0; return got * 0.001 / (dens.x * dens.y);
      }
      // the wet way from one place to the next
      void wetWay(vec2 p0, vec2 p1, float w, float rd) {
         vec2 lo = min(p0, p1) - w, hi = max(p0, p1) + w; ivec2 a = max(ivec2(floor(lo * dens)), ivec2(0)), b = min(ivec2(floor(hi * dens)), min(ivec2(TW, TH), ivec2(size * dens)) - 1); b = min(b, a + 24); vec2 s = p1 - p0; float l = max(dot(s, s), 1e-9);
         for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) {
            vec2 c = (vec2(x, y) + 0.5) / dens; float k = clamp(dot(c - p0, s) / l, 0.0, 1.0), d = length(c - p0 - s * k) / w; if (d >= 1.0) continue; ivec2 t = org + ivec2(x, y); vec4 m = imageLoad(map, t); if (m.z < 0.02) continue;
            m.w = mix(m.w, rd, 1.0 - d * d); m.y = max(m.y, 1.0 - d * d); imageStore(map, t, m);
         }
      }
      // the drop itself: a cap, drawn out behind by its speed
      void stamp(vec2 p, vec2 v, float r, bool lay, float c) {
         float sp = length(v), tail = min(sp * 9.0, 1.6); vec2 u = sp > 1e-4 ? v / sp : vec2(0.0, 1.0); float R = r * (1.0 + tail) + 1.0 / dm;
         ivec2 a = max(ivec2(floor((p - R) * dens)), ivec2(0)), b = min(ivec2(floor((p + R) * dens)), min(ivec2(TW, TH), ivec2(size * dens)) - 1);
         for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) {
            ivec2 t = org + ivec2(x, y); if (!lay) { imageStore(heads, t, uvec4(0u)); continue; }
            vec2 d = ((vec2(x, y) + 0.5) / dens - p) / r; float al = dot(d, u), ac = dot(d, vec2(-u.y, u.x)), k = al < 0.0 ? 1.0 + tail : 1.0; float w = al < 0.0 ? mix(1.0, 0.45, clamp(-al / k, 0.0, 1.0)) : 1.0;
            float q = al * al / (k * k) + ac * ac / (w * w); if (q < 1.0) imageAtomicMax(heads, t, uint((1.0 - q) * r * CAP * 1000.0 * 4096.0) << 8 | uint(clamp(c, 0.0, 1.0) * 255.0));
         }
      }
      void main() {
         tile = LS[gl_WorkGroupID.x]; org = tileOrg(tile); vec4 A = PN[tile * PANE], B = PN[tile * PANE + 1], C = PN[tile * PANE + 2]; size = A.xy; dens = A.zw; dm = min(dens.x, dens.y);
         int k0 = tile * MOVERS, me = int(gl_LocalInvocationID.x), i = (k0 + me) * MVN; float dt = uT.x;
         if (uT.z < 0.5) { vec4 o = MV[i + 2]; if (o.z > 0.0) stamp(o.xy, MV[i + 1].xy, o.z, false, 0.0); MV[i + 2] = vec4(MV[i].xy, MV[i].w > 0.5 && MV[i].w < 2.5 ? MV[i].z : 0.0, MV[i].w); return; }
         uint s = hashu(uint(int(uT.y)) * 7919u + uint(k0 + me) * 104729u + uint(int(B.w)));
         vec4 a = MV[i], b = MV[i + 1]; float rc = uD.x; B.x += PN[tile * PANE + 5].y * (a.w > 0.5 ? a.x / size.x * 2.0 - 1.0 : 0.0);  // (a windscreen parts the air: outwards on either half)
         float pull = length(B.xy), rain = B.z * (1.0 - C.y); vec2 down = pull > 1e-4 ? B.xy / pull : vec2(0.0, 1.0), side = vec2(-down.y, down.x);
         // the rain on this share of the pane: beads
         float hits = rain * size.x * size.y * 130.0 * dt / float(MOVERS); int nh = int(hits) + (rnd(s) < fract(hits) ? 1 : 0);
         for (int j = 0; j < min(nh, 3); j++) { vec2 p = vec2(rnd(s), rnd(s)) * size; float r = 0.0045 + 0.0085 * pow(rnd(s), 3.0); if (at(p).z > 0.5) swap_(p, max(r, 0.8 / dm), 0.0, r * CAP * 1000.0 * min(1.0, r * dm / 0.8), 0.0); }
         float c = MV[i + 3].x;  // how bloody
         if (a.w < 0.5) {  // none: does one let go somewhere?
            for (int j = 0; j < 5; j++) {
               vec2 p = vec2(rnd(s), rnd(s)) * size; vec4 m = at(p); if (m.z < 0.5 || m.x < rc * CAP * 1000.0 * mix(0.8, 1.3, rnd(s))) continue;
               a = vec4(p, rc * 0.75, 1.0); b = vec4(0.0, 0.0, 0.02, rnd(s) - 0.5); c = m.w; break;
            }
            if (a.w < 0.5 && uT.w > 0.5 && rnd(s) < 0.02 * rain) { vec2 p = vec2(rnd(s), rnd(s)) * size; if (at(p).z > 0.5) { a = vec4(p, rc * (1.0 + 0.5 * rnd(s)), 1.0); b = vec4(0.0, 0.0, 0.03, rnd(s) - 0.5); c = 0.0; } }
         }
         if (a.w > 0.5 && a.w < 2.5) {
            float r = a.z, V = VOL * r * r * r; bool gone = false;
            // two that touch are one: the bigger (or the first) has both
            for (int j = 0; j < MOVERS; j++) { if (j == me) continue; vec4 o = MV[(k0 + j) * MVN + 2]; if (o.w < 0.5 || o.w > 2.5 || o.z <= 0.0) continue; if (distance(o.xy, MV[i + 2].xy) > (o.z + MV[i + 2].z) * 0.75) continue;
               if (MV[i + 2].z <= 0.0) break; if (o.z > MV[i + 2].z || o.z == MV[i + 2].z && j < me) { gone = true; break; } float V2 = VOL * o.z * o.z * o.z; c = (c * V + MV[(k0 + j) * MVN + 3].x * V2) / (V + V2); V += V2; }
            if (gone) { MV[i] = vec4(0.0); MV[i + 1] = vec4(0.0); return; }
            V += rain * r * r * dt * 0.003;
            ivec2 st = org + ivec2(clamp(a.xy * dens, vec2(0.0), vec2(TW, TH) - 1.0)); float lies = red(imageLoad(stain, st).r); c = mix(c, max(c, lies), 1.0 - exp(-dt * 14.0)) * (1.0 - 0.10 * dt);  // it dissolves what it runs over
            vec4 m = at(a.xy); float dirt = vnoise(a.xy * vec2(31.0, 23.0) + B.w * 7.3), film = at(a.xy + down * r * 1.4).y, hold = rc / sqrt(clamp(pull, 0.12, 4.0)) * mix(0.70, 1.32, dirt) * mix(1.0, 0.78, film);
            if (a.w < 1.5) {
               float over = max(0.0, r - hold), want = min(26.0 * over * sqrt(pull), 0.9) * (0.45 + 1.1 * vnoise(a.xy * vec2(57.0, 41.0) + B.w));
               float l = at(a.xy + down * r * 1.5 + side * r * 1.5).x + at(a.xy + down * r * 1.5 + side * r * 1.5).y * 1.5, q = at(a.xy + down * r * 1.5 - side * r * 1.5).x + at(a.xy + down * r * 1.5 - side * r * 1.5).y * 1.5;
               b.w += -b.w * 2.2 * dt + (rnd(s) + rnd(s) - 1.0) * sqrt(dt) * 3.4; vec2 dir = normalize(down + side * (0.55 * b.w * clamp(pull, 0.0, 1.0) + clamp((l - q) * 0.35, -0.8, 0.8)));
               b.xy = mix(b.xy, dir * want, 1.0 - exp(-dt * 9.0)); if (want <= 0.0 && length(b.xy) < 0.004) b.xy = vec2(0.0);
               vec2 p0 = a.xy, p1 = a.xy + b.xy * dt; vec4 n = at(p1 + normalize(down) * r * 0.5);
               if (n.z < 0.5) {  // the frame: along it, over a bar, or it is the sill
                  float nx = at(p0 + down * r * 0.5).z; if (nx > 0.5) { b.xy -= side * dot(b.xy, side); b.w *= -0.3; p1 = p0 + b.xy * dt; }
                  else { float jump = 0.0; for (float d = r * 0.5; d < 0.10; d += 0.008) if (at(p0 + down * d).z > 0.5) { jump = d; break; } if (jump > 0.0) { p1 = p0 + down * max(0.10, length(b.xy)) * dt; } else { a.w = 2.0; b = vec4(0.0, 0.0, 0.6 + 2.2 * rnd(s), 0.0); p1 = p0; } }
               }
               float ds = distance(p0, p1); a.xy = p1;
               float add = swap_(a.xy, r * 1.05, 1.0 - exp(-dt * 26.0), 0.0, 0.0); c = (c * V + gotB * add) / max(V + add, 1e-12); V += add;
               if (ds > 1e-6) {
                  wetWay(p0 - normalize(b.xy + down * 1e-4) * r * 0.4, p1 - normalize(b.xy + down * 1e-4) * r * 0.4, max(r * 0.62, 0.9 / dm), c * 0.8); V -= ds * r * r * 0.022 * mix(1.0, 0.3, film); b.z -= ds;
                  if (b.z <= 0.0 && a.w < 1.5) { float rb = r * mix(0.22, 0.50, rnd(s) * rnd(s)); swap_(p0 - normalize(b.xy + down * 1e-4) * r * 1.25 + side * (rnd(s) - 0.5) * r * 0.5, max(rb, 0.8 / dm), 0.0, rb * CAP * 1000.0 * min(1.0, rb * dm / 0.8), c); V -= VOL * rb * rb * rb; b.z = r * (0.9 + 4.5 * rnd(s) * rnd(s)); }
               } else { b.z -= dt * 0.004; if (r < hold && rnd(s) < dt * 0.5) gone = true; }
               r = pow(max(V, 0.0) / VOL, 1.0 / 3.0);
               if (r < rc * 0.42) gone = true;
               if (gone && r > 0.002) swap_(a.xy, max(r, 0.8 / dm), 0.0, r * CAP * 1000.0, c);  // it sits again
               if (r > rc * 2.3) r = rc * 2.3;
               if (gone) { a = vec4(0.0); b = vec4(0.0); } else { a.z = r; if (length(b.xy) > 0.0) stamp(a.xy, b.xy, r, true, c); else stamp(a.xy, vec2(0.0), r, true, c); }
            } else {  // it hangs at the sill till it is heavy
               float add = swap_(a.xy, r * 1.3, 1.0 - exp(-dt * 6.0), 0.0, 0.0); c = (c * V + gotB * add) / max(V + add, 1e-12); V += add; r = min(pow(V / VOL, 1.0 / 3.0), rc * 1.8); b.z -= dt; a.z = r; if (b.z < 0.0 || r > rc * 1.6) { a.w = C.x > 0.0 ? 3.0 : 0.0; a.z = min(r, rc * 1.1) * 0.75; b = vec4(0.0); } else stamp(a.xy, vec2(0.0), r, true, c);
            }
         } else if (a.w > 2.5) {  // it falls
            b.xy += down * 9.81 * dt; a.xy += b.xy * dt; if (a.y > C.x) { a = vec4(0.0); b = vec4(0.0); }
         }
         MV[i] = a; MV[i + 1] = b; MV[i + 3].x = a.w < 0.5 ? 0.0 : c;
      }
      """;

   /** Now and then over a whole tile: it dries, the wet ways draw together. */
   static final String AGE = "#version 430\nlayout(local_size_x = 8, local_size_y = 8) in;\n" + PANES + STATE + """
      layout(rgba16f, binding = 0) uniform image2D map; layout(r16f, binding = 2) readonly uniform image2D stain; uniform vec4 uT, uD;
      void main() { ivec2 t = ivec2(gl_GlobalInvocationID.xy); int k = LS[gl_WorkGroupID.z]; ivec2 at = tileOrg(k) + t; vec4 m = imageLoad(map, at); if (m.x + m.y <= 0.0) return;
         bool rains = PN[k * PANE + 1].z > 0.01; float air = PN[k * PANE + 2].w; m.x = max(0.0, m.x - (rains ? 0.0 : uD.y * (1.0 + 0.15 * air) * (0.6 + 0.8 * h21(t))) * uT.x); m.y *= exp(-uT.x / (rains ? 11.0 : 4.0)); if (m.y < 0.02) m.y = 0.0;
         float lies = 1.0 - exp(-imageLoad(stain, at).r * 5.0); m.w = m.x + m.y <= 0.0 ? 0.0 : lies > m.w ? mix(m.w, lies, 1.0 - exp(-uT.x * 1.2)) : m.w; imageStore(map, at, m); }
      """;

   /** A pane comes into view: where its glass is, and the beads a rain has left there by now. */
   static final String BEADS = """
      float beads(vec2 p, float seed, float wet) {
         float h = 0.0; for (int l = 0; l < 2; l++) { float cell = l == 0 ? 0.045 : 0.026; vec2 q = p / cell; ivec2 c = ivec2(floor(q));
            for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) { ivec2 i = c + ivec2(x, y); uint s = hashu(uint(i.x + 512) * 73856093u ^ uint(i.y + 512) * 19349663u ^ uint(int(seed) * 31 + l)); if (rnd(s) > wet * 0.8) continue;
               vec2 o = vec2(i) + vec2(rnd(s), rnd(s)); float r = (l == 0 ? 0.006 + 0.008 * rnd(s) : 0.004 + 0.004 * rnd(s)), d = distance(q, o) * cell / r; if (d < 1.0) h = max(h, (1.0 - d * d) * r * 400.0); } }
         return h;
      }
      """;

   static final String MASK = "#version 430\nlayout(local_size_x = 8, local_size_y = 8) in;\n" + PANES + STATE + BEADS + """
      layout(rgba16f, binding = 0) uniform image2D map; layout(r32ui, binding = 1) uniform uimage2D heads; layout(r16f, binding = 2) writeonly uniform image2D stain;
      layout(binding = 0) uniform sampler2D sprite; uniform int uTile, uCar; uniform vec4 uFace, uFace2, uDown; uniform vec4 uIso, uTex;  // the picture's rectangle: u = x - y, v = x + y - 6 levels, from the pane's corner | in its texture
      // uCar 3: glass in a roof. Its plane (levels a square along x, y, at the corner; length a square) | the other one's, -1 the lower counts, 1 the higher | downhill, the tile's corner
      float alphaRoof(vec2 q) {
         vec2 p = uDown.zw + vec2(-uDown.y, uDown.x) * q.x + uDown.xy * (q.y / uFace.w); float z = dot(uFace.xy, p) + uFace.z, o = dot(uFace2.xy, p) + uFace2.z; if (uFace2.w * (z - o) < 0.0) return 0.0;
         vec2 i = vec2(p.x - p.y, p.x + p.y - 6.0 * z), f = (i - uIso.xy) / (uIso.zw - uIso.xy); return any(lessThan(f, vec2(0.0))) || any(greaterThan(f, vec2(1.0))) ? 0.0 : textureLod(sprite, mix(uTex.xy, uTex.zw, f), 0.0).a; }
      float alpha(vec2 q) { if (uCar == 3) return alphaRoof(q); if (uCar == 1) return any(lessThan(q, vec2(0.0))) || any(greaterThan(q, PN[uTile * PANE].xy)) ? 0.0 : textureLod(sprite, q / PN[uTile * PANE].xy, 0.0).r; float k = PN[uTile * PANE + 3].w, up = (2.4494898 - q.y) / 2.4494898; vec2 w = k < 0.5 ? vec2(q.x, q.x) : vec2(-q.x, q.x); vec2 i = vec2(w.x, w.y - 6.0 * up), f = (i - uIso.xy) / (uIso.zw - uIso.xy);
         return any(lessThan(f, vec2(0.0))) || any(greaterThan(f, vec2(1.0))) ? 0.0 : textureLod(sprite, mix(uTex.xy, uTex.zw, f), 0.0).a; }
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy); vec4 A = PN[uTile * PANE], B = PN[uTile * PANE + 1], C = PN[uTile * PANE + 2]; vec2 q = (vec2(t) + 0.5) / A.zw; float g = alpha(q), e = 0.018;
         if (uCar == 2) {  // a drawn-back curtain on our side of the pane: no water where it hangs before the glass
            e = 0.012; g = max(max(max(alpha(q + vec2(e, 0.0)), alpha(q - vec2(e, 0.0))), max(alpha(q + vec2(0.0, e)), alpha(q - vec2(0.0, e)))), g);
            if (g > 0.4) imageStore(map, tileOrg(uTile) + t, vec4(0.0)); return; }
         float lo = min(min(alpha(q + vec2(e, 0.0)), alpha(q - vec2(e, 0.0))), min(alpha(q + vec2(0.0, e)), alpha(q - vec2(0.0, e)))); g = uCar == 1 ? step(0.5, g) : smoothstep(0.08, 0.16, g) * (1.0 - smoothstep(0.86, 0.95, g)) * step(0.08, lo);
         imageStore(map, tileOrg(uTile) + t, vec4(g > 0.5 && C.z > 0.0 ? beads(q, B.w, C.z) : 0.0, 0.0, g, 0.0)); imageStore(heads, tileOrg(uTile) + t, uvec4(0u)); imageStore(stain, tileOrg(uTile) + t, vec4(0.0));
         if (t.y == 0 && t.x < MOVERS) for (int j = 0; j < MVN; j++) MV[(uTile * MOVERS + t.x) * MVN + j] = vec4(0.0);
      }
      """;

   // ------------------------------------------------------------------------------------------------------ the drawing

   /** The water's height at a place of a tile (texels), smooth, and its slope (mm a texel); w: how much of the wet way is there. */
   static final String LOOK = """
      layout(binding = 9) uniform sampler2D glMap; layout(binding = 11) uniform usampler2D glHeads;
      float glassWater(vec2 x, ivec2 org, float wide, out vec2 sl, out float way, out float red) {
         ivec2 b = ivec2(floor(x)); vec2 f = x - vec2(b) - 0.5; float s = 0.0; sl = vec2(0.0); way = 0.0; red = 0.0; float rw = 1e-4;
         vec2 w0 = 0.5 * (0.5 - f) * (0.5 - f), w1 = 0.75 - f * f, w2 = 0.5 * (0.5 + f) * (0.5 + f), d0 = f - 0.5, d1 = -2.0 * f, d2 = f + 0.5; int st = wide > 1.5 ? 2 : 1;
         for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) {
            ivec2 t = org + clamp(b + ivec2(i - 1, j - 1) * st, ivec2(0), ivec2(TW - 1, TH - 1)); vec4 m = texelFetch(glMap, t, 0); uint hd = texelFetch(glHeads, t, 0).r; float hh = float(hd >> 8) / 4096.0, h = m.x + hh;
            float wx = i == 0 ? w0.x : i == 1 ? w1.x : w2.x, wy = j == 0 ? w0.y : j == 1 ? w1.y : w2.y, dx = i == 0 ? d0.x : i == 1 ? d1.x : d2.x, dy = j == 0 ? d0.y : j == 1 ? d1.y : d2.y;
            float wr = (hh + m.x + m.y * 0.6) * wx * wy; red += wr * (hh > m.x ? float(hd & 255u) / 255.0 : m.w); rw += wr; h += m.y * 0.9; s += h * wx * wy; way += m.y * wx * wy; sl += h * vec2(dx * wy, wx * dy);
         }
         red /= rw; return s;
      }
      // what a drop on glass does to what is behind it: it is a lens that shows the scene upside down, so it is bright below, dark above, and shines where it turns to the light
      // sx, sy: the slopes to the right and downwards on the pane (tangents); n: the drop's normal in the world
      void glassLook(float h, float way, float red, float sx, float sy, vec3 n, vec3 lit, vec3 inner, float sky, inout vec3 col, inout vec3 keep) {
         float on = smoothstep(0.5, 3.2, h), run = smoothstep(0.12, 0.7, way) * (1.0 - on), lens = clamp(sy * 0.9, -1.0, 1.0), rim = clamp(length(vec2(sx, sy)), 0.0, 1.0);
         vec3 day = mix(lit * 0.8, max(uSky.rgb * 0.8 + lit * 0.45, lit * 1.05), sky); day = min(day * 2.0, day * 0.4 + 0.6);  // (glass shows the sky, which even in a storm is brighter than what it lights)
         col = (day * (0.10 + 0.72 * max(-lens, 0.0) + 0.12 * rim) + inner * 0.10 + gloss(n, lit, sky, 0.16) * 0.8) * on; keep = vec3(1.0) - on * (0.14 + 0.52 * max(lens, 0.0) + 0.14 * rim);
         // the wet way: a thin sheet, bright along one side, a little dark along the other
         float edge = clamp(sx * 2.2, -1.0, 1.0); col += day * run * (0.13 + 0.34 * max(edge, 0.0)); keep -= run * (0.14 + 0.34 * max(-edge, 0.0));
         if (red > 0.01) { vec3 T = bloodT(red * (0.28 * on + 0.22 * run)); col = col * T + lit * vec3(0.150, 0.006, 0.006) * (1.0 - T.g); keep *= T; }  // blood in it
      }
      """;

   static final String DRAW_V = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + PANES + """
      layout(std430, binding = 10) readonly buffer B10 { int LS[]; };
      uniform vec4 uIso[""" + TILES + """
      ];  // the picture's rectangle on the pane, from its corner
      flat out ivec2 vOrg; flat out vec4 vDens; flat out vec3 vLit; flat out vec3 vIn; flat out float vSky; flat out float vK; flat out int vKind; out vec2 vQ;
      void main() {
         int t = LS[gl_InstanceID]; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); vec4 w = PN[t * PANE + 3], L = PN[t * PANE + 4], I = uIso[gl_InstanceID]; vOrg = tileOrg(t); vDens = PN[t * PANE]; vKind = int(w.w);
         vec2 i = mix(I.xy, I.zw, c); vec3 p = vKind == 0 ? vec3(i.x, 0.0, (i.x - i.y) / 6.0 * LEVEL) : vec3(0.0, -i.x, (-i.x - i.y) / 6.0 * LEVEL); vQ = vec2(vKind == 0 ? p.x : p.y, LEVEL - p.z); p += w.xyz;
         int l = int(floor(w.z / LEVEL + 0.01)); vec2 o = vKind == 0 ? vec2(0.5, L.w > 0.5 ? 0.3 : -0.3) : vec2(L.w > 0.5 ? 0.3 : -0.3, 0.5); vec2 far_ = vKind == 0 ? vec2(0.5, -0.6 * sign(o.y)) : vec2(-0.6 * sign(o.x), 0.5);
         vec4 a = lightAt(w.xy + o, l), b = lightAt(w.xy + far_, l); vLit = max(a.rgb, L.rgb); vIn = b.a > 0.0 ? b.rgb : vec3(0.0); vSky = 1.0; vK = PN[t * PANE + 5].x; gl_Position = clip(toPx(p), toDepth(p, 0.06));
      }
      """;

   static final String DRAW_F = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.SHADE + PANES + LOOK + LiquidDrawGlsl.BEFORE + """
      flat in ivec2 vOrg; flat in vec4 vDens; flat in vec3 vLit; flat in vec3 vIn; flat in float vSky; flat in float vK; flat in int vKind; in vec2 vQ; uniform vec4 uGl;  // relief, how strong, dev, -
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         vec2 x = vQ * vDens.zw; ivec2 b = ivec2(floor(x)); if (any(lessThan(b, ivec2(0))) || any(greaterThanEqual(b, ivec2(TW, TH)))) discard; float g = texture(glMap, (vec2(vOrg) + clamp(x, vec2(0.5), vec2(TW, TH) - 0.5)) / vec2(textureSize(glMap, 0))).z; if (g < 0.05) discard;
         vec2 sl; float way, red, h = glassWater(x, vOrg, length(dFdx(x)), sl, way, red); if (h < 0.02 || covered()) discard;
         vec2 s = sl * vDens.zw * 0.001 * uGl.x; vec3 n = normalize(vKind == 0 ? vec3(-s.x, 1.0, s.y) : vec3(1.0, -s.x, s.y)), col, keep; glassLook(h * 1.35, way * 1.35, red, s.x * 1.3, s.y * 1.3, n, vLit * 1.4, vIn, vSky, col, keep);
         float k = g * uGl.y * vK; if (uGl.z > 0.5) { col = vec3(h * 0.12, way, g * 0.3); keep = vec3(0.0); k = 1.0; }
         oC = vec4(col * k, 0.0); oT = vec4(mix(vec3(1.0), keep, k), 1.0);
      }
      """;

   /** The same on the glass of a roof: along its slope, one tile of water for many squares. */
   static final String ROOF_V = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + PANES + """
      layout(std430, binding = 10) readonly buffer B10 { vec4 RF[]; };  // three a square: the pane's corner, tile | downhill, how far down a length of it goes, level | light, strength
      flat out ivec2 vOrg; flat out vec4 vDens; flat out vec3 vLit; flat out vec3 vIn; flat out float vK; flat out vec3 vR; flat out vec3 vD; out vec2 vQ;
      void main() {
         vec4 a = RF[gl_InstanceID * 3], b = RF[gl_InstanceID * 3 + 1], c = RF[gl_InstanceID * 3 + 2]; int t = int(a.w); vOrg = tileOrg(t); vDens = PN[t * PANE]; vQ = vec2(gl_VertexID & 1, gl_VertexID >> 1) * vDens.xy;
         vR = vec3(-b.y, b.x, 0.0); vD = vec3(b.xy * sqrt(max(0.0, 1.0 - b.z * b.z)), -b.z); vec3 p = a.xyz + vR * vQ.x + vD * vQ.y, m = a.xyz + vR * vDens.x * 0.5 + vD * vDens.y * 0.5;
         vec4 l = lightAt(m.xy, int(b.w) - 1); vLit = c.rgb; vIn = l.a > 0.0 ? l.rgb : vec3(0.0); vK = c.w; gl_Position = clip(toPx(p), toDepth(p, 0.3));  // (the pane's own depth is in the picture, in steps)
      }
      """;

   static final String ROOF_F = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.SHADE + PANES + LOOK + LiquidDrawGlsl.BEFORE + """
      flat in ivec2 vOrg; flat in vec4 vDens; flat in vec3 vLit; flat in vec3 vIn; flat in float vK; flat in vec3 vR; flat in vec3 vD; in vec2 vQ; uniform vec4 uGl;
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         vec2 x = vQ * vDens.zw; float g = texture(glMap, (vec2(vOrg) + clamp(x, vec2(0.5), vec2(TW, TH) - 0.5)) / vec2(textureSize(glMap, 0))).z; if (g < 0.05) discard;
         vec2 sl; float way, red, h = glassWater(x, vOrg, length(dFdx(x)), sl, way, red); if (h < 0.02 || covered()) discard;
         vec2 s = sl * vDens.zw * 0.001 * uGl.x; vec3 n = normalize(cross(vD, vR) * sign(cross(vD, vR).z) - vR * s.x - vD * s.y), col, keep; glassLook(h * 1.35, way * 1.35, 0.0, s.x * 1.3, s.y * 1.3, n, vLit * 1.4, vIn, 1.0, col, keep);
         float k = g * uGl.y * vK; if (uGl.z > 0.5) { col = vec3(h * 0.12, way, g * 0.3); keep = vec3(0.0); k = 1.0; }
         oC = vec4(col * k, 0.0); oT = vec4(mix(vec3(1.0), keep, k), 1.0);
      }
      """;

   /** What drips off the sills. */
   static final String DRIP_V = "#version 430\n" + LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + PANES + """
      layout(std430, binding = 9) readonly buffer B9 { vec4 MV[]; }; layout(std430, binding = 10) readonly buffer B10 { int LS[]; };
      out vec2 vQ; flat out vec4 vA; flat out vec3 vL;
      void main() {
         int t = LS[gl_InstanceID / MOVERS], i = (t * MOVERS + gl_InstanceID % MOVERS) * MVN; vec4 a = MV[i], b = MV[i + 1]; gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec3(0.0); vec4 w = PN[t * PANE + 3]; if (a.w < 2.5 || w.w > 1.5) return;
         vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0; vec3 p = w.xyz + (w.w < 0.5 ? vec3(a.x, 0.09, LEVEL - a.y) : vec3(0.09, a.x, LEVEL - a.y)); vec4 li = lightAt(p.xy + 0.2, int(floor(w.z / LEVEL + 0.01))); vL = li.rgb;
         float px = 1.4142136 / abs(uMapA.x), r = a.z * 0.5 * px, fade = 1.0; if (r < 0.7) { fade = r / 0.7; r = 0.7; } vec2 A = toPx(p), E = toPx(p + vec3(0.0, 0.0, b.y * uOrg.w)), d = A - E; float len = length(d); vec2 dir = len > 1e-3 ? d / len : vec2(0.0, 1.0), nor = vec2(-dir.y, dir.x), hs = vec2(len * 0.5 + r + 1.0, r + 1.0);
         vQ = c * hs; vA = vec4(len * 0.5, r, fade * 1.5, 0.0); gl_Position = clip((A + E) * 0.5 + dir * vQ.x + nor * vQ.y, toDepth(p, 0.12));
      }
      """;

   /**
    * In a car's film step (LiquidCarsGlsl.STEP): the pane under a place of the body, how much of a run or its wet way is there, and back into the pane
    * how much blood lies on it, for the drops to dissolve.
    */
   static final String CAR_WASH = "#define TW " + TW + "\n#define TH " + TH + "\n" + """
      layout(binding = 9) uniform sampler2D glMap; layout(binding = 11) uniform usampler2D glHeads; layout(r16f, binding = 5) writeonly uniform image2D glStain;
      uniform vec4 uGp[96];  // twelve a car, as uGl
      ivec2 gpAt = ivec2(-1), gpOrg, gpR;  // the pane's texel, its tile, the reach of one of the film's texels
      // x: a run is there, y: a wet way, z: drops that sit; false: no glass with water on it
      bool paneAt(int s, vec3 n, vec3 g, float S, out vec3 w) {
         w = vec3(0.0); int p = s * 12 + (abs(n.x) > 0.62 ? (n.x > 0.0 ? 2 : 3) : n.z >= 0.0 ? 0 : 1) * 3; vec4 U = uGp[p], V = uGp[p + 1], Q = uGp[p + 2]; if (Q.x < 0.0 || n.y > 0.95) return false;
         vec2 x = vec2(dot(g, V.xyz) - V.w, dot(g, U.xyz) - U.w) * Q.zw, r = Q.zw / S; ivec2 a = ivec2(floor(x)); if (any(lessThan(a, ivec2(0))) || any(greaterThanEqual(a, ivec2(TW, TH))) || texelFetch(glMap, ivec2(Q.xy) + a, 0).z < 0.5) return false;
         gpAt = a; gpOrg = ivec2(Q.xy); gpR = ivec2(ceil(r * 0.7));
         for (int k = 0; k < 4; k++) { ivec2 q = gpOrg + clamp(ivec2(x + (vec2(k & 1, k >> 1) - 0.5) * r * 0.6), ivec2(0), ivec2(TW, TH) - 1); vec4 m = texelFetch(glMap, q, 0); w += vec3(texelFetch(glHeads, q, 0).r > 0u ? 0.25 : 0.0, m.y * 0.25, min(m.x, 2.0) * 0.125); }
         return true;
      }
      void paneStain(float mm) { ivec2 a = max(gpAt - gpR, ivec2(0)), b = min(gpAt + gpR, ivec2(TW, TH) - 1); for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) imageStore(glStain, gpOrg + ivec2(x, y), vec4(mm)); }
      """;

   /** The same for the windows of houses: their blood lies on the two pages of the window's picture (LiquidFilmGlsl's faces 5 and 6, 64 texels a tile's width). */
   static final String HOUSE_WASH = "#version 430\nlayout(local_size_x = 8, local_size_y = 8) in;\n#define TW " + TW + "\n#define TH " + TH + "\n" + LiquidFilmGlsl.PAGES + """
      layout(rgba16f, binding = 0) uniform image2D filmA; layout(r16f, binding = 5) writeonly uniform image2D glStain;
      layout(binding = 9) uniform sampler2D glMap; layout(binding = 11) uniform usampler2D glHeads;
      uniform ivec4 uHp[72]; uniform ivec4 uHt[72]; uniform float uDt;  // square, level, 1: on a west edge | its tile's corner, 1: rain falls on it
      void main() {
         ivec4 H = uHp[gl_WorkGroupID.z], O = uHt[gl_WorkGroupID.z]; ivec2 k = ivec2(gl_GlobalInvocationID.xy); int face = k.y >= T ? 5 : 6;
         vec2 i = (vec2(k) + 0.5) / vec2(32.0, 16.0) - vec2(1.0, 6.0); float a = H.w == 0 ? i.x : -i.x, up = (a - i.y) / 6.0; if (a < 0.0 || a >= 1.0 || up <= 0.0 || up >= 1.0) return;
         ivec2 x = ivec2(vec2(a, 1.0 - up) * vec2(TW, TH)); if (texelFetch(glMap, O.xy + x, 0).z < 0.5) return;
         uint p = findPage(H.xy, H.z, face); vec4 s = vec4(0.0);
         if (p < SHUT && PG[p].fresh == 0u) {
            ivec2 at = pageOrg(p) + ivec2(k.x, k.y & (T - 1)); s = imageLoad(filmA, at);
            if (s.y + s.z > 0.0) {
               vec3 w = vec3(0.0); for (int j = 0; j < 4; j++) { ivec2 q = O.xy + clamp(x + ivec2(j & 1, j >> 1) * 2 - 1, ivec2(0), ivec2(TW, TH) - 1); vec4 m = texelFetch(glMap, q, 0); w += vec3(texelFetch(glHeads, q, 0).r > 0u ? 0.25 : 0.0, m.y * 0.25, min(m.x, 2.0) * 0.125); }
               float f = exp(-uDt * (16.0 * w.x + 1.6 * w.y + 0.05 * w.z)); if (f < 0.9995) { s.xyz *= f; if (s.y + s.z < 2e-3) s = vec4(0.0); imageStore(filmA, at, s); PG[p].chg = uint(uPages.z); }
            }
         }
         for (int j = -2; j <= 2; j++) for (int n = -1; n <= 2; n++) { ivec2 q = x + ivec2(n, j); if (all(greaterThanEqual(q, ivec2(0))) && all(lessThan(q, ivec2(TW, TH)))) imageStore(glStain, O.xy + q, vec4(s.y + s.z)); }
      }
      """;

   /** In the wet car's program (LiquidCarsGlsl.BODY_F): the water on the window at this place of the body; k: 0 none. */
   static final String CAR = "#define TW " + TW + "\n#define TH " + TH + "\n" + LOOK + """
      uniform vec4 uGlI, uGl[12];  // there are panes, the windows taken out (bits), dev | a pane: along it, its start | down it, its start | its tile's corner, texels a metre down and along
      float glClean = 0.0;  // how much of the blood on the pane is not to be seen here: a run has taken it, a drop lies over it
      bool glassOn(float cls, vec3 fn, vec3 n, vec3 g, vec3 lit, float sky, inout vec3 col, inout vec3 keep) {
         if (uGlI.x < 0.5 || cls > 7.5 || cls < 6.5 && (int(uGlI.y) >> int(cls - 0.5) & 1) != 0) return false; int p = abs(fn.x) > 0.62 ? (fn.x > 0.0 ? 2 : 3) : fn.z >= 0.0 ? 0 : 1; vec4 U = uGl[p * 3], V = uGl[p * 3 + 1], T = uGl[p * 3 + 2]; if (T.x < 0.0 || fn.y > 0.95) return false;
         vec2 x = vec2(dot(g, V.xyz) - V.w, dot(g, U.xyz) - U.w) * T.zw, sl; if (any(lessThan(x, vec2(0.0))) || any(greaterThan(x, vec2(TW, TH)))) return false; float way, red, h = 0.0;
         // a raked window squeezes several texels into a pixel, one way more than the other: as many looks along that way, or single drops sparkle
         vec2 X = dFdx(x), Y = dFdy(x); bool lx = dot(X, X) > dot(Y, Y); vec2 L = lx ? X : Y; float ll = length(L); int m = clamp(int(ceil(ll / 1.5)), 1, 4); float wide = max(length(lx ? Y : X), ll / float(m)), any_ = 0.0;
         float pale = uWet.w > 1.5 ? 1.0 : 0.0; vec3 cs = vec3(0.0), ks = vec3(0.0), c, k;
         for (int i = 0; i < m; i++) {
         h = glassWater(x + L * ((float(i) + 0.5) / float(m) - 0.5), ivec2(T.xy), wide, sl, way, red); glClean += clamp(smoothstep(0.10, 0.60, way) * 0.75 + smoothstep(0.5, 3.0, h) * 0.45, 0.0, 0.85) / float(m); if (h < 0.02 && uGlI.z < 0.5) { ks += 1.0; continue; }
         any_ = 1.0; vec2 s = sl * T.zw * 0.001; vec3 N = normalize(carBack(0, normalize(n - V.xyz * s.x - U.xyz * s.y))); glassLook(h * 1.3, way * mix(0.85, 1.25, pale), red, s.y * 1.3, s.x * 1.3, N, lit * mix(1.05, 1.5, pale), lit * 0.3, sky, c, k);  // (without carGlass the car's windows are a pale grey, brighter than their light)
         cs += c; ks += k; }
         if (any_ < 0.5) return true; c = cs / float(m); k = ks / float(m);
         if (uGlI.z > 0.5) { c = vec3(h * 0.12, way, 0.2 + 0.6 * texelFetch(glMap, ivec2(T.xy) + ivec2(x), 0).z); k = vec3(0.0); } col = col * k + c; keep *= k; return true;
      }
      """;
}
