package pzopt;

/**
 * The compute shaders of pzopt.LiquidGpu: droplets in the air (free flight) and four real fluid solvers over the same
 * particles (sph, pbf, mpm, flip). Units: squares (a metre), seconds; x east, y south, z up in the same length (a level is
 * LEVEL squares). Positions are relative to the anchor square, so floats keep their precision anywhere on the map.
 */
final class LiquidGlsl {
   private LiquidGlsl() {
   }

   /** The gusts: foliage sway's own field (32 x 32 periodic noise, 8 squares a cell, drifting downwind), so liquid and grass move in the same one. */
   static final String GUST = """
      layout(binding = 5) uniform sampler2D gusts;
      uniform vec4 uWind;  // the wind at head height x, y (squares a second), how much more it takes a drop along than the drop's own drag, seconds
      uniform vec4 uGust;  // the field's drift u, v (cells), its speed (cells a second)
      vec2 gustPlace(ivec2 anchor, vec2 p) { return vec2(ivec2(anchor.x - anchor.y, anchor.x + anchor.y) & 255) + vec2(p.x - p.y, p.x + p.y); }
      // 0.35 (a lull) .. 1.65, `later` seconds from now
      float gustAt(ivec2 anchor, vec2 p, float later) { return 0.35 + 1.3 * textureLod(gusts, (gustPlace(anchor, p) * 0.125 + uGust.xy + uGust.zw * later + 0.5) / 32.0, 0.0).r; }
      """;

   /** The wind at a place (after COMMON and GUST): none in a room, little behind a wall, less at the ground than overhead. */
   static final String WIND = """
      vec3 windAt(vec3 p) {
         float U = length(uWind.xy); if (U < 0.01) return vec3(0.0);
         int l = int(floor(p.z / LEVEL + 1e-3)); float hz = p.z - float(l) * LEVEL; ivec2 c = ivec2(floor(p.xy)); uint w = cellAt(c, l); int g = l;
         for (int k = 0; k < 3 && (w & FLOOR) == 0u && g > 0; k++) w = cellAt(c, --g);
         if ((w & (SKY | VALID)) != (SKY | VALID)) return vec3(0.0);
         vec2 d = uWind.xy / U, a = p.xy; float s = 1.0;
         for (int k = 0; k < 3; k++) {  // a wall or a high piece of furniture upwind
            vec2 b = a - d; ivec2 ca = ivec2(floor(a)), cb = ivec2(floor(b));
            if (cb.x != ca.x && blockW(ivec2(max(ca.x, cb.x), ca.y), l, hz) || cb.y != ca.y && blockN(ivec2(cb.x, max(ca.y, cb.y)), l, hz) || cb != ca && solidAt(cb, l, hz)) { s = k == 0 ? 0.15 : k == 1 ? 0.4 : 0.65; break; }
            a = b;
         }
         s *= gustAt(uAnchor.xy, p.xy, 0.0) * mix(0.35, 1.1, clamp((p.z - float(g) * LEVEL) / 2.2, 0.0, 1.0));
         vec2 q = gustPlace(uAnchor.xy, p.xy) * 0.9; float n = textureLod(gusts, (q + uWind.w * vec2(1.3, -0.7)) / 32.0, 0.0).r - 0.5, m = textureLod(gusts, (q + vec2(11.3, 7.7) + p.z - uWind.w * vec2(0.9, 1.1)) / 32.0, 0.0).r - 0.5;
         return vec3(uWind.xy + vec2(-uWind.y, uWind.x) * n * 0.6, U * m * 0.35) * s;
      }
      // What the air does to a drop of radius r in dt; open: 1 on its own, 0 inside the liquid. The wind takes it along harder than still air
      // holds it back (uWind.z), towards the wind's own speed and never past it.
      vec3 blow(vec3 p, vec3 v, float r, float dt, float open) {
         vec3 w = windAt(p), d = v - w; float s = length(d), k = 0.0004 / max(r, 0.002) * s * dt * open;
         return w + d / (1.0 + k * mix(1.0, uWind.z, min(1.0, length(w) / max(s, 1e-3))));
      }
      // liquidDistancePct: blood that is to land nearer also flies as heavier drops, which the air moves less
      float airy(float kind) { return mod(kind, 2.0) < 0.5 ? uKern.w : 1.0; }
      """;

   /**
    * The alpha of a skin's texel: each of the frame's 2 x 2 px in it is empty, drawn (x), or shows the floor through the tile's painted
    * shadow or through nearly nothing (y: the game writes a depth there all the same, LiquidDrawGlsl draws the floor's blood once more).
    * Three states of four px, base 3 (0 .. 80), and 128 where any is drawn.
    */
   static final String TEXEL = """
      uvec2 texelPx(float a) { uint v = uint(a * 255.0 + 0.5) & 127u; uvec2 m = uvec2(0u); for (int k = 0; k < 4; k++) { uint d = v % 3u; v /= 3u; if (d == 1u) m.x |= 1u << uint(k); else if (d == 2u) m.y |= 1u << uint(k); } return m; }
      float texelAlpha(uvec2 m) { uint v = 0u; for (int k = 3; k >= 0; k--) v = v * 3u + ((m.x >> uint(k) & 1u) != 0u ? 1u : (m.y >> uint(k) & 1u) != 0u ? 2u : 0u); return float((m.x != 0u ? 128u : 0u) + v) / 255.0; }
      """;

   /** Buffers, the world cells and the collision every pass shares. */
   static final String COMMON = "#version 430\n" + TEXEL + """
      #define LEVEL 2.4494898
      layout(std430, binding = 0) buffer B0 { vec4 P[]; };  // position, seconds left (<= 0: dead)
      layout(std430, binding = 1) buffer B1 { vec4 V[]; };  // velocity, kind (0 blood, 1 water; + 2: does not take part in the solver)
      layout(std430, binding = 2) buffer B2 { vec4 X[]; };  // radius, seconds in contact, seed, density / face (after a contact)
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };  // world cells, 64 x 64 x 8, toroidal
      uniform ivec4 uAnchor;   // the anchor square x, y; particles; step index
      uniform vec4 uStep;      // dt, time, gravity, particle spacing
      uniform vec4 uFluid;     // blood viscosity, water viscosity, blood tension, water tension
      uniform vec4 uKern;      // support h, 1 / rest density, stiffness, how much of the air blood feels (airy)
      const uint FLOOR = 1u, WALLN = 2u, WALLW = 4u, OPENN = 8u, OPENW = 16u, SOLID = 32u, SKY = 64u, VALID = 128u, PLANT = 67108864u, SNOW = 268435456u, BUSH = 4194304u;
      uint cellAt(ivec2 c, int l) { ivec2 a = c + uAnchor.xy; return W[(a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)]; }
      // The door or window on a square (behind the squares' own words): its skin 10 bits, GLASS a whole pane, ALT it stands open or
      // broken, HOLE there is one
      const uint GLASS = 1024u, ALT = 2048u, HOLE = 4096u;
      uint fitAt(ivec2 c, int l) { ivec2 a = c + uAnchor.xy; return W[32768 + ((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12))]; }
      // The square's ground (behind the fits): bits 0-11 pzopt.LiquidWaters (rivers, ponds, pools), 12-31 pzopt.LiquidRivers (where rain runs)
      uint groundAt(ivec2 c, int l) { ivec2 a = c + uAnchor.xy; return W[65536 + ((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12))]; }
      // A fence: closed up to a height (OPENN with WALLN, the height in the second word's top bits), or to be flown through (OPENN alone)
      bool gapAt(ivec2 c, int l, float hz) { uint h = fitAt(c, l) >> 28; return h != 0u ? hz > float(h) / 15.0 * LEVEL : hz > 0.33 * LEVEL && hz < 0.86 * LEVEL; }
      bool fenceAt(ivec2 c, int l, uint m) { uint w = cellAt(c, l); return (w & m << 2) != 0u && ((w & m) == 0u || fitAt(c, l) >> 28 != 0u); }
      bool wires(ivec2 c, int l, uint m) { return (cellAt(c, l) & (m | m << 2)) == m << 2; }
      bool blockN(ivec2 c, int l, float hz) { uint w = cellAt(c, l); return (w & WALLN) != 0u && !((w & OPENN) != 0u && gapAt(c, l, hz)); }
      bool blockW(ivec2 c, int l, float hz) { uint w = cellAt(c, l); return (w & WALLW) != 0u && !((w & OPENW) != 0u && gapAt(c, l, hz)); }
      // Furniture: the surface the camera sees, from the game's own depth maps. A layer has 64 x 128 texels over the tile's frame
      // (128 x 256 px); r: the depth (1 = the square's far corner, 0 its near one), gb the normal's x, y, a: over a half: there is something;
      // and what its four px are (TEXEL).
      // Tile units: a = x - y, b = x + y - 6 h, w = x + y + 2 h (h in levels): the map gives w, so every texel is a place.
      layout(binding = 7) uniform sampler2DArray skins;
      int skinOf(uint w) { return int(w >> 16) & 1023; }
      // a face's skin: 3 / 4 the furniture, 5 / 6 the door or window as it is shut, 7 / 8 as it stands open; 0: not to be seen now
      int layerOf(uint w, uint f, int face) { return face < 5 ? skinOf(w) : ((f & ALT) != 0u) == (face > 6) ? int(f & 1023u) : 0; }
      bool box(uint w) { return (w & SOLID) != 0u && skinOf(w) == 0; }
      vec4 skinAt(ivec2 t, int k) { return t.x < 0 || t.y < 0 || t.x > 63 || t.y > 127 ? vec4(0.0) : texelFetch(skins, ivec3(t, k), 0); }
      // of a texel cut out by a picture: how much of it is drawn (its four pixels, in the alpha)
      float drawn(vec4 k) { return float(bitCount(texelPx(k.a).x)) * 0.25; }
      ivec2 skinTexel(vec3 f) { float h = f.z / LEVEL; return ivec2(floor(vec2(32.0 + 32.0 * (f.x - f.y), 96.0 + 16.0 * (f.x + f.y) - 96.0 * h))); }
      vec3 skinPos(ivec2 t, float r) { float a = (float(t.x) + 0.5 - 32.0) / 32.0, b = (float(t.y) + 0.5 - 96.0) / 16.0, w = 4.0 * (1.0 - r), s = (3.0 * w + b) * 0.25; return vec3((s + a) * 0.5, (s - a) * 0.5, (w - b) * 0.125 * LEVEL); }
      vec3 skinNormal(vec4 k) { vec2 n = k.gb * 2.0 - 1.0; return normalize(vec3(n, sqrt(max(0.0, 1.0 - dot(n, n))))); }
      float topOf(uint w) { return float((w >> 8) & 255u) / 255.0 * LEVEL; }
      bool solidAt(ivec2 c, int l, float hz) { uint w = cellAt(c, l); return box(w) && hz < topOf(w) - 0.03; }
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return x; }
      float chance(vec3 p) { return float(hashu(floatBitsToUint(p.x) ^ floatBitsToUint(p.y) * 31337u ^ floatBitsToUint(p.z) * 7919u) >> 8) / 16777216.0; }
      float rnd(inout uint s) { s = hashu(s + 0x9E3779B9u); return float(s >> 8) * (1.0 / 16777216.0); }
      // the cars near the blood, three vectors each: x, y (from the anchor), forward | half length, half width, ground, roof | bonnet, cabin from .. to
      uniform int uCarN; uniform vec4 uCar[18];
      // off a car's body by the nearest way, then slowly down it (a body has no film of its own: the drops stay drops)
      float aged = 1.0;  // (on a car: gone sooner, what stays is the game's own blood on it)
      void offCars(inout vec3 p, inout vec3 v) {
         for (int c = 0; c < uCarN; c++) {
            vec4 a = uCar[c * 3], b = uCar[c * 3 + 1], e = uCar[c * 3 + 2]; vec2 d = p.xy - a.xy; if (dot(d, d) > dot(b.xy, b.xy)) continue;
            vec2 sd = vec2(-a.w, a.z); float s = dot(d, a.zw), t = dot(d, sd), z = p.z - b.z; bool up = z > e.x, cab = s > e.y && s < e.z;
            float top = cab ? b.w : e.x, w = up ? b.y * 0.84 : b.y; if (z < 0.14 || z > top || abs(s) > b.x || abs(t) > w || up && !cab) continue;
            float x0 = up ? s - e.y : s + b.x, x1 = up ? e.z - s : b.x - s, xs = min(x0, x1), ys = w - abs(t), zs = top - z; vec3 n; float in_;
            if (zs < xs && zs < ys) { n = vec3(0.0, 0.0, 1.0); in_ = zs; } else if (ys < xs) { n = vec3(sd * sign(t), 0.0); in_ = ys; } else { n = vec3(a.zw * (x1 < x0 ? 1.0 : -1.0), 0.0); in_ = xs; }
            p += n * max(in_ - 0.003, 0.0); v -= n * dot(v, n); aged = 2.5;
            if (n.z > 0.5) v = vec3(v.xy * 0.9 + (ys < xs ? sd * sign(t) : a.zw * sign(s)) * 0.004, min(v.z, 0.0)); else v = vec3(v.xy * 0.7, max(v.z, -0.45));  // the roof is a little round
         }
      }
      """ + LiquidCarsGlsl.CARS + LiquidCarsGlsl.HIT + LiquidPlantsGlsl.WORDS + LiquidPlantsGlsl.HIT + """
      // moves p0 -> p against floors, walls and furniture; 0 none, 1 floor, 2 north wall, 3 west wall, 4 a face the camera never sees
      int collide(vec3 p0, inout vec3 p, inout vec3 v, float r, float rest, float fric) {
         int hit = 0;
         int l = int(floor(p0.z / LEVEL + 1e-4));
         float hz = p0.z - float(l) * LEVEL;
         ivec2 c0 = ivec2(floor(p0.xy)), c1 = ivec2(floor(p.xy));
         if (c1.x != c0.x) {
            int d = c1.x > c0.x ? 1 : -1;
            if (blockW(d > 0 ? c0 + ivec2(1, 0) : c0, l, hz) || solidAt(c0 + ivec2(d, 0), l, hz)) {
               p.x = d > 0 ? float(c0.x + 1) - r : float(c0.x) + r;
               v.x *= -rest; v.yz *= fric; c1.x = c0.x; hit = d < 0 ? 3 : 4;
            }
         }
         ivec2 cm = ivec2(c1.x, c0.y);
         if (c1.y != c0.y) {
            int d = c1.y > c0.y ? 1 : -1;
            if (blockN(d > 0 ? cm + ivec2(0, 1) : cm, l, hz) || solidAt(cm + ivec2(0, d), l, hz)) {
               p.y = d > 0 ? float(c0.y + 1) - r : float(c0.y) + r;
               v.y *= -rest; v.xz *= fric; hit = d < 0 ? 2 : 4;
            }
         }
         ivec2 c = ivec2(floor(p.xy));
         vec2 f = p.xy - vec2(c);
         if (f.x < r && blockW(c, l, hz)) { p.x = float(c.x) + r; if (v.x < 0.0) { v.x *= -rest; hit = 3; } }
         if (f.x > 1.0 - r && blockW(c + ivec2(1, 0), l, hz)) { p.x = float(c.x + 1) - r; if (v.x > 0.0) { v.x *= -rest; hit = 4; } }
         if (f.y < r && blockN(c, l, hz)) { p.y = float(c.y) + r; if (v.y < 0.0) { v.y *= -rest; hit = 2; } }
         if (f.y > 1.0 - r && blockN(c + ivec2(0, 1), l, hz)) { p.y = float(c.y + 1) - r; if (v.y > 0.0) { v.y *= -rest; hit = 4; } }
         uint w = cellAt(c, l);
         float fl = -1e9;
         if ((w & FLOOR) != 0u || (w & VALID) == 0u) fl = float(l) * LEVEL;
         if (box(w) && hz >= topOf(w) - 0.03) fl = max(fl, float(l) * LEVEL + topOf(w));
         if (p.z < fl + r) { p.z = fl + r; if (v.z < 0.0) v.z *= -rest; v.xy *= fric; hit = 1; }
         int l1 = int(floor(p.z / LEVEL + 1e-4));
         if (l1 > l && (cellAt(c, l1) & FLOOR) != 0u) { p.z = float(l1) * LEVEL - r; v.z = min(v.z, 0.0); }
         // furniture: it went from before its visible surface to behind it (what flies past on the far side stays free)
         uint ft = fitAt(c, l);
         for (int s = 0; s < 2; s++) {
            int k = s == 0 ? skinOf(cellAt(c, l)) : int(ft & 1023u); if (k == 0) continue;
            // leaves catch a part, the rest flies on between them
            if (s == 0 && (cellAt(c, l) & PLANT) != 0u && float(hashu(floatBitsToUint(p0.x) ^ floatBitsToUint(p0.z) * 7919u) >> 8) / 16777216.0 > ((ft & BUSH) != 0u ? 0.65 : 0.4)) continue;
            vec3 o = vec3(vec2(c), float(l) * LEVEL), f1 = p - o, f0 = p0 - o; vec4 s1 = skinAt(skinTexel(f1), k);
            if (s1.a > 0.5 && (s == 0 || drawn(s1) > chance(p0))) {
               float w1 = f1.x + f1.y + 2.0 * f1.z / LEVEL, w0 = f0.x + f0.y + 2.0 * f0.z / LEVEL, in_ = 4.0 * (1.0 - s1.r) - w1; vec4 s0 = skinAt(skinTexel(f0), k);
               if (in_ > 0.0 && in_ < 0.12 + 1.6 * abs(w1 - w0) + 0.6 * length(p - p0) && (s0.a < 0.5 || w0 > 4.0 * (1.0 - s0.r) - 0.05)) {
                  p += in_ * vec3(0.375, 0.375, 0.125 * LEVEL); vec3 n = skinNormal(s1); float vn = dot(v, n);
                  if (vn < 0.0) v = (v - n * vn) * fric - n * vn * rest;
                  hit = 5 + s;
               }
            }
         }
         // a fence: on its picture, never on the air over or in it; from behind onto what is to be seen of the wires
         if ((hit == 2 || hit == 3) && fenceAt(c, l, uint(hit) * 2u - 2u)) hit = skinAt(skinTexel(p - vec3(vec2(c), float(l) * LEVEL)), int(ft & 1023u)).a > 0.5 ? 6 : 0;
         if (hit == 0 && p.y > p0.y && c1.y > c0.y && wires(cm + ivec2(0, 1), l, WALLN)) {
            vec3 q = mix(p0, p, (float(c0.y + 1) - p0.y) / (p.y - p0.y)); ivec2 ci = cm + ivec2(0, 1);
            if (drawn(skinAt(skinTexel(q - vec3(vec2(ci), float(l) * LEVEL)), int(fitAt(ci, l) & 1023u))) > chance(p0)) { p = vec3(q.x, q.y - 0.002, q.z); v *= 0.1; hit = 7; }
         } else if (hit == 0 && p.x > p0.x && c1.x > c0.x && wires(c0 + ivec2(1, 0), l, WALLW)) {
            vec3 q = mix(p0, p, (float(c0.x + 1) - p0.x) / (p.x - p0.x)); ivec2 ci = c0 + ivec2(1, 0);
            if (drawn(skinAt(skinTexel(q - vec3(vec2(ci), float(l) * LEVEL)), int(fitAt(ci, l) & 1023u))) > chance(p0)) { p = vec3(q.x - 0.002, q.yz); v *= 0.1; hit = 7; }
         }
         // a pane from behind: what lands there is seen through it
         if (hit == 4) { ivec2 ci = ivec2(floor(p.xy)); if (((fitAt(ci + ivec2(0, 1), l) | fitAt(ci + ivec2(1, 0), l)) & GLASS) != 0u) hit = 7; }
         if (hit == 0 && uShN > 0) hit = hitCars(p0, p, v, r, rest, fric);
         if (hit == 0 && uCarN > 0) offCars(p, v);
         if (hit == 0 && uPlants > 0) hit = hitPlants(p0, p, v, r);
         return hit;
      }
      """;

   /** The skins (see COMMON): pass 0 an empty layer, 1 a tile's depth map into it (the nearest wins), 2 the normals. */
   static final String SKIN = "#version 430\n" + TEXEL + """
      #define LEVEL 2.4494898
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(rgba8, binding = 0) uniform image2DArray skin;
      layout(binding = 0) uniform sampler2D src;
      layout(binding = 1) uniform sampler2D art;  // a plant's picture: its map may be no more than the tile's
      uniform vec4 uArt; uniform vec4 uArtOff;    // as uSrc, uOff; z: there is one, w: the least alpha
      uniform int uPass; uniform int uLayer;
      uniform vec4 uSrc;   // the map's rectangle in its texture (px)
      uniform vec4 uOff;   // the frame px of the rectangle's corner, the tile's lift (px), -
      vec4 at(ivec2 t) { return t.x < 0 || t.y < 0 || t.x > 63 || t.y > 127 ? vec4(0.0) : imageLoad(skin, ivec3(t, uLayer)); }
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy); ivec3 o = ivec3(t, uLayer);
         if (uPass == 0) { imageStore(skin, o, vec4(0.0)); return; }
         if (uPass == 1) {
            float d = 2.0, ds = 2.0; uint own = 0u, thin = 0u;
            for (int k = 0; k < 4; k++) {
               vec2 q = vec2(t * 2 + ivec2(k & 1, k >> 1)) + vec2(0.0, uOff.z) - uOff.xy;
               if (q.x < 0.0 || q.y < 0.0 || q.x >= uSrc.z || q.y >= uSrc.w) continue;
               if (uArtOff.z > 0.5) { vec2 m = q + uOff.xy - uArtOff.xy; if (m.x < 0.0 || m.y < 0.0 || m.x >= uArt.z || m.y >= uArt.w ) continue;
                  vec4 c = texelFetch(art, ivec2(uArt.xy + m), 0); if (c.a < uArtOff.w || c.a < 0.6 && max(c.r, max(c.g, c.b)) < 0.15) {  // (dark and see-through: its shadow)
                     if (c.a > 0.0) { float e = texelFetch(src, ivec2(uSrc.xy + q), 0).r; if (e > 0.002) { ds = min(ds, e); if (4.0 * (1.0 - e) > (float(t.y * 2 + (k >> 1)) - 191.5) / 32.0 + 0.035) thin |= 1u << uint(k); } } continue; } }  // (before the floor's blood)
               float v = texelFetch(src, ivec2(uSrc.xy + q), 0).r; if (v > 0.002) { d = min(d, v); own |= 1u << uint(k); }
            }
            if (uArtOff.z < 0.5 && own != 0u) own = 15u;
            vec4 had = imageLoad(skin, o); uvec2 m = texelPx(had.a); if (m.x != 0u) d = min(d, had.r); else if (m.y != 0u) ds = min(ds, had.r);
            if (m.x == 0u) m.y |= thin; m.x |= own; m.y &= ~m.x;
            if (m.x + m.y != 0u) imageStore(skin, o, vec4(m.x != 0u ? d : ds, 0.5, 0.5, texelAlpha(m)));
            return;
         }
         vec4 c = at(t); if (c.a < 0.5) return;
         // the plane through the texels round it (what jumps away belongs to another part)
         float n = 0.0, w0 = 4.0 * (1.0 - c.r); vec2 mp = vec2(0.0); float mw = 0.0; vec2 q[49]; float w[49]; int m = 0;
         for (int j = -3; j <= 3; j++) for (int i = -3; i <= 3; i++) {
            vec4 s = at(t + ivec2(i, j)); float ww = 4.0 * (1.0 - s.r); if (s.a < 0.5 || abs(ww - w0) > 0.05 + 0.055 * float(abs(i) + abs(j))) continue;
            q[m] = vec2(i, j) * 2.0; w[m] = ww; mp += q[m]; mw += ww; m++;
         }
         mp /= float(m); mw /= float(m); float xx = 1e-3, xy = 0.0, yy = 1e-3, xw = 0.0, yw = 0.0;
         for (int k = 0; k < m; k++) { vec2 d = q[k] - mp; float e = w[k] - mw; xx += d.x * d.x; xy += d.x * d.y; yy += d.y * d.y; xw += d.x * e; yw += d.y * e; }
         float det = max(xx * yy - xy * xy, 1e-3), gx = (xw * yy - yw * xy) / det, gy = (yw * xx - xw * xy) / det;
         vec3 tx = vec3((0.75 * gx + 1.0 / 64.0) * 0.5, (0.75 * gx - 1.0 / 64.0) * 0.5, gx * 0.125 * LEVEL);
         float sy = (3.0 * gy + 1.0 / 32.0) * 0.125; vec3 ty = vec3(sy, sy, (gy - 1.0 / 32.0) * 0.125 * LEVEL);
         vec3 nn = normalize(cross(tx, ty)); if (dot(nn, vec3(3.0, 3.0, LEVEL)) < 0.0) nn = -nn;
         if (nn.z > 0.93) nn = vec3(0.0, 0.0, 1.0); else if (nn.z < 0.25) nn = normalize(vec3(nn.xy, 0.0));  // (the maps have 8 bits: a level top must be level)
         imageStore(skin, o, vec4(c.r, nn.xy * 0.5 + 0.5, c.a));
      }
      """;

   /** Events (a hit, a stream, a splash) become particles: a ball at rest density, or a cone of loose drops. */
   static final String EMIT = COMMON + """
      layout(local_size_x = 64) in;
      struct Ev { vec4 a, b, c, d; };  // place, size | velocity, spread | first particle (ring), first in dispatch, count, kind | radius, radius spread, life, seed
      layout(std430, binding = 4) readonly buffer B4 { Ev E[]; };
      uniform ivec2 uEmit;  // particles, events
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uEmit.x)) return;
         int e = 0;
         while (e + 1 < uEmit.y && float(i) >= E[e + 1].c.y) e++;
         Ev q = E[e];
         uint k = i - uint(q.c.y), slot = (uint(q.c.x) + k) % uint(uAnchor.z);
         uint s = hashu(k * 7919u + floatBitsToUint(q.d.w));
         float n = max(q.c.z, 1.0), fi = (float(k) + 0.5) / n;
         float y = 1.0 - 2.0 * fract(float(k) * 0.618034), ph = 6.2831853 * fract(float(k) * 0.7548777 + rnd(s) * 0.05), rr = sqrt(max(0.0, 1.0 - y * y));
         vec3 dir = vec3(cos(ph) * rr, sin(ph) * rr, y);
         vec3 p = q.a.xyz + dir * q.a.w * pow(fi, 1.0 / 3.0);
         vec3 jit = vec3(rnd(s), rnd(s), rnd(s)) * 2.0 - 1.0;
         float sp = 0.35 + 0.9 * rnd(s);
         vec3 v = q.b.xyz * mix(1.0, sp, clamp(q.b.w, 0.0, 1.0)) + (jit * 0.6 + dir * 0.6) * q.b.w;
         float r = q.d.x * mix(1.0, 0.35 + 1.5 * pow(rnd(s), 3.0), max(q.d.y, 0.0));
         if (q.d.y < 0.0) {
            // a stream: what left the opening during the last -d.y seconds
            float vl = max(length(q.b.xyz), 1e-3), t = fract(fi + rnd(s) / n), a = 6.2831853 * fract(float(k) * 0.618034 + q.d.w); vec3 d = q.b.xyz / vl;
            vec3 t1 = normalize(abs(d.z) > 0.8 ? cross(d, vec3(1.0, 0.0, 0.0)) : cross(d, vec3(0.0, 0.0, 1.0))), t2 = cross(d, t1);
            p = q.a.xyz + q.b.xyz * -q.d.y * t + (t1 * cos(a) + t2 * sin(a)) * q.a.w * sqrt(fract(float(k) * 0.7548777 + q.d.w));
            v = q.b.xyz * (1.0 + 0.3 * (rnd(s) - 0.5) * q.b.w) + jit * q.b.w;
            r = q.d.x * (q.c.w > 1.5 ? 0.4 + 1.9 * pow(rnd(s), 2.5) : 0.7 + 0.6 * rnd(s));
         }
         P[slot] = vec4(p, q.d.z * (0.8 + 0.4 * rnd(s)));
         V[slot] = vec4(v, q.c.w);
         X[slot] = vec4(r, 0.0, rnd(s), 0.0);
      }
      """;

   /** Free flight: gravity, air drag by size, collision; every solver's particles outside it too. */
   static final String BALLISTIC = COMMON + GUST + WIND + """
      layout(local_size_x = 64) in;
      uniform float uSolver;  // 1: a solver moves the particles that take part, only what it left out flies here
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uAnchor.z)) return;
         vec4 p = P[i];
         if (p.w <= 0.0) return;
         vec4 v = V[i];
         if (uSolver > 0.5 && v.w < 1.5) return;
         vec4 x = X[i];
         float dt = uStep.x;
         p.w -= dt;
         vec3 p0 = p.xyz;
         if (x.y > 0.0) {  // it touches something: the film takes it
            x.y += dt;
            P[i] = vec4(p.xyz, p.w); X[i] = x;
            return;
         }
         v.xyz = blow(p.xyz, v.xyz, x.x, dt, airy(v.w));  // 0.5 rho_air Cd A / m of a liquid ball: 3/8 * 0.0012 * 0.5 / r
         v.z -= uStep.z * dt;
         p.xyz += v.xyz * dt;
         vec3 v0 = v.xyz;
         plFree = x.w < -0.5;
         int hit = collide(p0, p.xyz, v.xyz, 0.004, 0.0, 0.6);
         if (hit != 0) { x.y = dt; x.w = float(hit); v.xyz = v0; }
         P[i] = p; V[i] = v; X[i] = x;
      }
      """;

   // ------------------------------------------------------------------------------------------------- neighbour search

   /** A counting sort of the particles by hashed cell (cell size = the support h): counts, prefix sums, scatter. */
   static final String HASH = """
      layout(std430, binding = 5) buffer B5 { uint C[]; };     // cell start (after the prefix sum), HN + 1
      layout(std430, binding = 6) buffer B6 { uint S[]; };     // particle index, sorted by cell
      layout(std430, binding = 7) buffer B7 { vec4 SP[]; };    // sorted position, kind
      layout(std430, binding = 8) buffer B8 { vec4 SV[]; };    // sorted velocity, lambda / density
      layout(std430, binding = 9) buffer B9 { vec4 SD[]; };    // sorted correction / force, density
      uniform uint uHn;  // cells of the table (a power of two, by how many particles there may be)
      #define HN uHn
      uint hcell(ivec3 c) { return (uint(c.x) * 73856093u ^ uint(c.y) * 19349663u ^ uint(c.z) * 83492791u) & (HN - 1u); }
      ivec3 gcell(vec3 p) { return ivec3(floor(p / uKern.x)); }
      #define FOR_NEIGHBOURS(p, j) { ivec3 gc_ = gcell(p); uint seen_[27]; int ns_ = 0; \\
         for (int n_ = 0; n_ < 27; n_++) { uint hc_ = hcell(gc_ + ivec3(n_ % 3, (n_ / 3) % 3, n_ / 9) - 1); bool dup_ = false; \\
         for (int q_ = 0; q_ < ns_; q_++) if (seen_[q_] == hc_) dup_ = true; if (dup_) continue; seen_[ns_++] = hc_; \\
         for (uint j = C[hc_], e_ = min(C[hc_ + 1u], j + 48u); j < e_; j++) {
      #define END_NEIGHBOURS } } }
      """;

   static final String HASH_COUNT = COMMON + HASH + """
      layout(local_size_x = 64) in;
      uniform float uPred;  // seconds ahead the cells are made for (pbf: its predicted place)
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uAnchor.z) || P[i].w <= 0.0 || V[i].w > 1.5 || X[i].y > 0.0) return;
         atomicAdd(C[hcell(gcell(P[i].xyz + V[i].xyz * uPred)) + 1u], 1u);
      }
      """;

   static final String HASH_SUM = """
      #version 430
      layout(local_size_x = 256) in;
      layout(std430, binding = 5) buffer B5 { uint C[]; };
      layout(std430, binding = 10) buffer B10 { uint T[]; };
      uniform int uPass;
      shared uint a[256];
      void main() {
         uint g = gl_WorkGroupID.x, l = gl_LocalInvocationID.x;
         if (uPass == 2) { if (g > 0u) C[1u + g * 256u + l] += T[g - 1u]; return; }
         a[l] = uPass == 0 ? C[1u + g * 256u + l] : (l < 128u ? T[l] : 0u);
         barrier();
         for (uint d = 1u; d < 256u; d <<= 1) {
            uint o = (l & d) != 0u ? a[(l & ~(d - 1u)) - 1u] : 0u;
            barrier();
            a[l] += o;
            barrier();
         }
         if (uPass == 0) { C[1u + g * 256u + l] = a[l]; if (l == 255u) T[g] = a[255]; }
         else if (l < 128u) T[l] = a[l];
      }
      """;

   /** After the sums cell c holds the sorted range C[c] .. C[c + 1]. */
   static final String HASH_SCATTER = COMMON + HASH + """
      layout(local_size_x = 64) in;
      uniform float uPred;
      layout(std430, binding = 10) buffer B10 { uint T[]; };  // running fill per cell (after the sums' blocks)
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uAnchor.z) || P[i].w <= 0.0 || V[i].w > 1.5 || X[i].y > 0.0) return;
         vec3 p = P[i].xyz + V[i].xyz * uPred;
         uint c = hcell(gcell(p));
         uint k = C[c] + atomicAdd(T[256u + c], 1u);
         S[k] = i; SP[k] = vec4(p, V[i].w); SV[k] = vec4(V[i].xyz, 0.0); SD[k] = vec4(0.0);
      }
      """;

   /** liquidSurface=aniso: each particle's neighbours as an ellipsoid (volume 1, so a lone one is a ball), its place smoothed. */
   static final String ANISO = COMMON + HASH + """
      layout(local_size_x = 64) in;
      layout(std430, binding = 11) writeonly buffer B11 { vec4 AN[]; };
      void main() {
         // in the table's order: the threads of a group lie side by side (they read the same cells), and the slots without a
         // particle are all behind the last one
         uint o = gl_GlobalInvocationID.x;
         if (o >= C[HN]) return;
         uint i = S[o];
         vec3 p = SP[o].xyz, m = vec3(0.0), q0 = vec3(0.0), q1 = vec3(0.0); float w = 0.0, h2 = uKern.x * uKern.x, n = 0.0;
         // the 27 cells around; a particle counts in the cell it lies in (two cells sharing a table entry: no list of those seen),
         // and a full cell is sampled evenly, 8 of its particles: a shape needs no more
         ivec3 gc = gcell(p);
         for (int c = 0; c < 27; c++) {
            ivec3 cc = gc + ivec3(c % 3, (c / 3) % 3, c / 9) - 1; vec3 lo = vec3(cc) * uKern.x - p, far = max(max(lo, -lo - uKern.x), 0.0);
            if (dot(far, far) >= h2) continue;
            uint hc = hcell(cc), j = C[hc], e = C[hc + 1u], by = max(1u, (e - j + 7u) / 8u); float each_ = float(by);
            for (; j < e; j += by) {
               vec3 r = SP[j].xyz - p; float d = dot(r, r);
               if (d >= h2 || gcell(SP[j].xyz) != cc) continue;
               float k = 1.0 - d / h2; k *= k * each_; w += k; n += each_; m += r * k; q0 += r * r * k; q1 += r.xxy * r.yzz * k;
            }
         }
         w = max(w, 1e-6); m /= w; q0 = q0 / w - m * m; q1 = q1 / w - m.xxy * m.yzz;
         float t = (q0.x + q0.y + q0.z) / 3.0, some = smoothstep(4.0, 12.0, n), e = 0.10 * t + 1e-9;  // at most about 3 : 1
         q0 = mix(vec3(t + 1e-9), q0 + e, some); q1 *= some;
         float det = q0.x * (q0.y * q0.z - q1.z * q1.z) - q1.x * (q1.x * q0.z - q1.z * q1.y) + q1.y * (q1.x * q1.z - q0.y * q1.y), s = pow(max(det, 1e-30), -1.0 / 3.0);
         q0 *= s; q1 *= s;
         AN[i * 2u] = vec4(p + m * 0.85 * some, q0.x); AN[i * 2u + 1u] = vec4(q0.y, q0.z, q1.x, uintBitsToFloat(packHalf2x16(q1.yz)));
      }
      """;

   static final String KERNELS = """
      const float PI = 3.14159265;
      float wPoly(float r2) { float h2 = uKern.x * uKern.x; float d = max(0.0, h2 - r2); return 315.0 / (64.0 * PI * pow(uKern.x, 9.0)) * d * d * d; }
      vec3 gSpiky(vec3 r, float l) { float d = max(0.0, uKern.x - l); return l > 1e-6 ? r * (-45.0 / (PI * pow(uKern.x, 6.0)) * d * d / l) : vec3(0.0); }
      // Akinci 2013: attraction in the outer half of the support, repulsion close by
      float cohesion(float l) {
         float h = uKern.x, k = 32.0 / (PI * pow(h, 9.0)), a = (h - l) * (h - l) * (h - l) * l * l * l;
         return l > h ? 0.0 : l > 0.5 * h ? k * a : k * (2.0 * a - h * h * h * h * h * h / 64.0);
      }
      """;

   // ------------------------------------------------------------------------------------------------------------- PBF

   /** Position based fluids (Macklin, Mueller 2013): pass 0 lambda, 1 correction, 2 apply; 3 velocity, viscosity, tension. */
   static final String PBF = COMMON + HASH + KERNELS + """
      layout(local_size_x = 64) in;
      uniform int uPass;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= C[HN]) return;
         vec3 p = SP[i].xyz;
         if (uPass == 0) {
            float rho = 0.0; vec3 gi = vec3(0.0); float g2 = 0.0;
            FOR_NEIGHBOURS(p, j)
               vec3 r = p - SP[j].xyz; float l2 = dot(r, r);
               if (l2 >= uKern.x * uKern.x) continue;
               rho += wPoly(l2);
               if (j != i) { vec3 g = gSpiky(r, sqrt(l2)) * uKern.y; gi += g; g2 += dot(g, g); }
            END_NEIGHBOURS
            float c = max(rho * uKern.y - 1.0, 0.0);
            SV[i].w = -c / (g2 + dot(gi, gi) + 80.0);
            SD[i].w = rho;
         } else if (uPass == 1) {
            vec3 d = vec3(0.0); float li = SV[i].w, wq = wPoly(0.04 * uKern.x * uKern.x);
            FOR_NEIGHBOURS(p, j)
               if (j == i) continue;
               vec3 r = p - SP[j].xyz; float l2 = dot(r, r);
               if (l2 >= uKern.x * uKern.x) continue;
               float q = wPoly(l2) / wq; q *= q;
               d += (li + SV[j].w - 0.00002 * q * q) * gSpiky(r, sqrt(l2));
            END_NEIGHBOURS
            SD[i].xyz = d * uKern.y;
         } else if (uPass == 2) {
            vec3 d = SD[i].xyz; float m = length(d), lim = 0.4 * uStep.w;
            if (m > lim) d *= lim / m;
            vec3 q = p + d, v = vec3(0.0);
            uint k = S[i];
            collide(P[k].xyz, q, v, 0.35 * uStep.w, 0.0, 1.0);
            SP[i].xyz = q;
         } else {
            // the velocity the constraint left; XSPH viscosity and cohesion from the neighbours
            uint k = S[i];
            float kind = SP[i].w, mu = kind < 0.5 ? uFluid.x : uFluid.y, st = kind < 0.5 ? uFluid.z : uFluid.w;
            vec3 v = (p - P[k].xyz) / uStep.x, dv = vec3(0.0), f = vec3(0.0);
            FOR_NEIGHBOURS(p, j)
               if (j == i) continue;
               vec3 r = p - SP[j].xyz; float l2 = dot(r, r);
               if (l2 >= uKern.x * uKern.x) continue;
               float l = sqrt(l2);
               vec3 vj = (SP[j].xyz - P[S[j]].xyz) / uStep.x;
               dv += (vj - v) * wPoly(l2) * uKern.y;
               f -= r / max(l, 1e-4) * cohesion(l);
            END_NEIGHBOURS
            v += dv * min(mu, 0.9) + f * st * uKern.y * uStep.x;
            float sp = length(v); if (sp > 14.0) v *= 14.0 / sp;
            SD[i] = vec4(v, SD[i].w);
         }
      }
      """;

   /** The prediction and the write-back shared by pbf and sph (sorted -> particle slots), with the contact bookkeeping. */
   static final String PREDICT = COMMON + GUST + WIND + """
      layout(local_size_x = 64) in;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= uint(uAnchor.z) || P[i].w <= 0.0 || V[i].w > 1.5 || X[i].y > 0.0) return;
         V[i].xyz = blow(P[i].xyz, V[i].xyz, X[i].x, uStep.x, 0.5 * airy(V[i].w)); V[i].z -= uStep.z * uStep.x;
         P[i].w -= uStep.x;
      }
      """;

   static final String WRITEBACK = COMMON + HASH + """
      layout(local_size_x = 64) in;
      uniform float uAbsorb;  // seconds of slow contact before the film takes a particle
      uniform float uIntegrate;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= C[HN]) return;
         uint k = S[i];
         vec3 p0 = P[k].xyz, v = SD[i].xyz, p = uIntegrate > 0.0 ? p0 + v * uIntegrate : SP[i].xyz;
         vec4 x = X[k]; vec3 v0 = v;
         float r = 0.35 * uStep.w;
         float rel = SD[i].w * uKern.y; x.w = rel;  // free: the relative density; taken: the face
         int hit = collide(p0, p, v, r * 1.12, 0.02, V[k].w < 0.5 ? 0.965 : 0.985);
         // resting on a surface: it counts toward the film (faster when it is slow or alone)
         if (hit != 0) {
            float slow = 1.0 - smoothstep(0.3, 2.0, length(v));
            float alone = 1.0 - smoothstep(0.25, 0.8, rel);
            float c = fract(x.z * 7.31) * 0.6 + 0.7;
            float acc = -x.y + uStep.x * (0.25 + 2.0 * slow) / (uAbsorb * c);  // negative until taken
            if (alone > 0.5) { acc = 1.0; V[k].w += 2.0; v = v0; }  // on its own it lands as a drop: its speed makes the stain
            x.y = acc >= 1.0 ? uStep.x : -acc; if (x.y > 0.0) x.w = float(hit);
         }
         P[k].xyz = p; V[k].xyz = v; X[k] = x;
      }
      """;

   // ------------------------------------------------------------------------------------------------------------- SPH

   /** Weakly compressible SPH (Mueller 2003 kernels, Tait-like pressure, Akinci tension): pass 0 density, 1 forces. */
   static final String SPH = COMMON + HASH + KERNELS + """
      layout(local_size_x = 64) in;
      uniform int uPass;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= C[HN]) return;
         vec3 p = SP[i].xyz;
         if (uPass == 0) {
            float rho = 0.0;
            FOR_NEIGHBOURS(p, j)
               vec3 r = p - SP[j].xyz; float l2 = dot(r, r);
               if (l2 < uKern.x * uKern.x) rho += wPoly(l2);
            END_NEIGHBOURS
            SV[i].w = rho * uKern.y;  // relative density
         } else {
            float kind = SP[i].w, mu = kind < 0.5 ? uFluid.x : uFluid.y, st = kind < 0.5 ? uFluid.z : uFluid.w;
            float di = clamp(SV[i].w, 0.3, 1.22), pi = uKern.z * max(pow(di, 3.0) - 1.0, 0.0);
            vec3 v = SV[i].xyz, f = vec3(0.0), dv = vec3(0.0);
            FOR_NEIGHBOURS(p, j)
               if (j == i) continue;
               vec3 r = p - SP[j].xyz; float l2 = dot(r, r);
               if (l2 >= uKern.x * uKern.x) continue;
               float l = sqrt(l2), dj = clamp(SV[j].w, 0.3, 1.22), pj = uKern.z * max(pow(dj, 3.0) - 1.0, 0.0);
               f -= gSpiky(r, l) * uKern.y * (pi / (di * di) + pj / (dj * dj));
               dv += (SV[j].xyz - v) * wPoly(l2) * uKern.y / dj;
               f -= r / max(l, 1e-4) * cohesion(l) * st * uKern.y;
            END_NEIGHBOURS
            float m = length(f); if (m > 150.0) f *= 150.0 / m;
            v += f * uStep.x + dv * min(mu * 2.5, 0.9);
            float sp = length(v); if (sp > 14.0) v *= 14.0 / sp;
            SD[i] = vec4(v, SV[i].w / uKern.y);
            SV[i].xyz = v;
         }
      }
      """;

   // ------------------------------------------------------------------------------------------------- grid: MPM and FLIP

   static final String GRID = """
      layout(std430, binding = 5) buffer B5 { int G[]; };      // 4 fixed-point ints a node: momentum x, y, z, mass
      layout(std430, binding = 6) buffer B6 { vec4 A[]; };     // the affine matrix, 3 a particle
      uniform ivec4 uGrid;  // nodes x, y, z
      uniform vec4 uGrid0;  // the grid's corner, dx
      #define FX 65536.0
      int node(ivec3 c) { return (c.x + uGrid.x * (c.y + uGrid.y * c.z)) * 4; }
      bool inGrid(vec3 g) { return all(greaterThan(g, vec3(2.0))) && all(lessThan(g, vec3(uGrid.xyz) - 3.0)); }
      bool takes(uint i) { return i < uint(uAnchor.z) && P[i].w > 0.0 && V[i].w < 1.5 && X[i].y <= 0.0; }
      """;

   /** The grid solvers touch only the bricks of 4 x 4 x 4 cells their particles are in: marked every step, cleared after use. */
   static final String BRICKS = """
      layout(std430, binding = 10) buffer B10 { uint BN; uint BY, BZ, BP; uint BL[]; };  // dispatch (count, 1, 1), the list, then a flag a brick
      ivec3 brickAt(int k, uint l, ivec3 b) { return ivec3(k % b.x, (k / b.x) % b.y, k / (b.x * b.y)) * 4 + ivec3(int(l & 3u), int((l >> 2) & 3u), int(l >> 4)); }
      #define brickCell(g, l) brickAt(int(BL[g]), l, uGrid.xyz / 4)
      """;

   static final String BRICK = COMMON + BRICKS + """
      layout(local_size_x = 64) in;
      layout(std430, binding = 5) buffer B5 { int G[]; };
      layout(std430, binding = 7) buffer B7 { vec4 U[]; };
      layout(std430, binding = 8) buffer B8 { vec2 R[]; };
      layout(std430, binding = 9) buffer B9 { vec4 O[]; };
      uniform ivec4 uGrid; uniform vec4 uGrid0; uniform int uPass;  // 0 clear (flip), 1 clear (mpm), 2 nothing listed, 3 mark
      void main() {
         uint nb = uint(uGrid.x * uGrid.y * uGrid.z) / 64u;
         if (uPass == 2) { if (gl_GlobalInvocationID.x == 0u) { BN = 0u; BY = 1u; BZ = 1u; } return; }
         if (uPass < 2) {
            uint l = gl_LocalInvocationIndex; ivec3 c = brickCell(gl_WorkGroupID.x, l); int i = c.x + uGrid.x * (c.y + uGrid.y * c.z);
            if (uPass == 0) { for (int k = 0; k < 8; k++) G[i * 8 + k] = 0; U[i] = O[i] = vec4(0.0); R[i] = vec2(0.0); }
            else for (int k = 0; k < 4; k++) G[i * 4 + k] = 0;
            if (l == 0u) BL[nb + BL[gl_WorkGroupID.x]] = 0u;
            return;
         }
         uint i = gl_GlobalInvocationID.x; if (i >= uint(uAnchor.z) || P[i].w <= 0.0 || V[i].w > 1.5 || X[i].y > 0.0) return;
         vec3 g = (P[i].xyz - uGrid0.xyz) / uGrid0.w; if (any(lessThan(g, vec3(2.0))) || any(greaterThan(g, vec3(uGrid.xyz) - 3.0))) return;
         ivec3 a = ivec3(g - 1.0) >> 2, b = ivec3(g + 1.5) >> 2, d = uGrid.xyz / 4; b = min(b, d - 1);
         for (int z = a.z; z <= b.z; z++) for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) {
            uint k = uint(x + d.x * (y + d.y * z));
            if (BL[nb + k] == 0u && atomicExchange(BL[nb + k], 1u) == 0u) BL[atomicAdd(BN, 1u)] = k;
         }
      }
      """;

   /** MLS-MPM (Hu 2018), a liquid by its density: pass 0 mass + momentum (APIC), 1 the stress from the grid's density, 2 grid, 3 back. */
   static final String MPM = COMMON + GUST + WIND + GRID + BRICKS + """
      layout(local_size_x = 64) in;
      uniform int uPass;
      uniform float uAbsorb;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         float dt = uStep.x, dx = uGrid0.w, inv = 1.0 / dx;
         if (uPass == 2) {
            ivec3 c = brickCell(gl_WorkGroupID.x, gl_LocalInvocationIndex); i = uint(c.x + uGrid.x * (c.y + uGrid.y * c.z));
            int m = G[i * 4u + 3u];
            if (m <= 0) return;
            vec3 v = vec3(G[i * 4u], G[i * 4u + 1u], G[i * 4u + 2u]) / float(m);
            v.z -= uStep.z * dt;
            vec3 p = uGrid0.xyz + vec3(c) * dx, q = p + v * dt;
            // the node's velocity against the map: into a floor or a wall it slides
            int l = int(floor(p.z / LEVEL + 1e-3)); float hz = p.z - float(l) * LEVEL; ivec2 sq = ivec2(floor(p.xy)); vec2 f = p.xy - vec2(sq);
            float e = dx * 0.51; uint w = cellAt(sq, l);  // (lower than collide holds the particles: they must get to touch)
            if ((((w & FLOOR) != 0u || (w & VALID) == 0u) && hz < e) || (box(w) && hz < topOf(w) + e)) { if (v.z < 0.0) v.z = 0.0; v.xy *= 1.0 - min(1.0, 5.0 * dt); }
            if (f.x < e && v.x < 0.0 && blockW(sq, l, hz)) v = vec3(0.0, v.yz * 0.97);
            if (f.x > 1.0 - e && v.x > 0.0 && blockW(sq + ivec2(1, 0), l, hz)) v = vec3(0.0, v.yz * 0.97);
            if (f.y < e && v.y < 0.0 && blockN(sq, l, hz)) v = vec3(v.x * 0.97, 0.0, v.z * 0.97);
            if (f.y > 1.0 - e && v.y > 0.0 && blockN(sq + ivec2(0, 1), l, hz)) v = vec3(v.x * 0.97, 0.0, v.z * 0.97);
            float sp = length(v), lim = 0.7 * dx / dt; if (sp > lim) v *= lim / sp;
            G[i * 4u] = int(v.x * FX); G[i * 4u + 1u] = int(v.y * FX); G[i * 4u + 2u] = int(v.z * FX);
            return;
         }
         if (!takes(i)) return;
         vec3 g = (P[i].xyz - uGrid0.xyz) * inv;
         if (!inGrid(g)) {
            if (uPass == 3) {  // outside the grid: free flight
               vec3 p0 = P[i].xyz, p = p0, v = blow(p0, V[i].xyz, X[i].x, dt, airy(V[i].w)); v.z -= uStep.z * dt; p += v * dt;
               int hit = collide(p0, p, v, 0.01, 0.0, 0.8);
               P[i] = vec4(p, P[i].w - dt); V[i].xyz = v; if (hit != 0) { X[i].y = dt; X[i].w = float(hit); }
               A[i * 3u] = A[i * 3u + 1u] = A[i * 3u + 2u] = vec4(0.0);
            }
            return;
         }
         ivec3 b = ivec3(g - 0.5); vec3 fx = g - vec3(b);
         vec3 w[3] = vec3[3](0.5 * (1.5 - fx) * (1.5 - fx), 0.75 - (fx - 1.0) * (fx - 1.0), 0.5 * (fx - 0.5) * (fx - 0.5));
         mat3 C = mat3(A[i * 3u].xyz, A[i * 3u + 1u].xyz, A[i * 3u + 2u].xyz);
         if (uPass == 0) {
            for (int n = 0; n < 27; n++) {
               ivec3 o = ivec3(n % 3, (n / 3) % 3, n / 9); float ww = w[o.x].x * w[o.y].y * w[o.z].z;
               vec3 mv = (V[i].xyz + C * ((vec3(o) - fx) * dx)) * ww; int k = node(b + o);
               atomicAdd(G[k], int(mv.x * FX)); atomicAdd(G[k + 1], int(mv.y * FX)); atomicAdd(G[k + 2], int(mv.z * FX)); atomicAdd(G[k + 3], int(ww * FX));
            }
         } else if (uPass == 1) {
            float rho = 0.0;
            for (int n = 0; n < 27; n++) { ivec3 o = ivec3(n % 3, (n / 3) % 3, n / 9); rho += float(G[node(b + o) + 3]) / FX * w[o.x].x * w[o.y].y * w[o.z].z; }
            float rest = pow(dx / uStep.w, 3.0), rel = rho / rest;  // particles a cell at rest
            X[i].w = rel;
            float kind = V[i].w, mu = kind < 0.5 ? uFluid.x : uFluid.y, st = kind < 0.5 ? uFluid.z : uFluid.w;
            // pressure of the compressed liquid; below rest density a weak pull that keeps sheets together (tension)
            float pr = rel > 1.0 ? uKern.z * (pow(rel, 4.0) - 1.0) : -uKern.z * 0.06 * st * (1.0 - rel) * smoothstep(0.15, 0.5, rel);
            float vol = 1.0 / max(rho, 0.2);
            mat3 T = mat3(-pr) + (C + transpose(C)) * mu * 0.6;
            mat3 Q = T * (-dt * vol * 4.0 * inv * inv) * -1.0;
            for (int n = 0; n < 27; n++) {
               ivec3 o = ivec3(n % 3, (n / 3) % 3, n / 9); float ww = w[o.x].x * w[o.y].y * w[o.z].z;
               vec3 mv = -(Q * ((vec3(o) - fx) * dx)) * ww * dx * dx * dx * rest; int k = node(b + o);
               mv = clamp(mv, vec3(-4.0), vec3(4.0));
               atomicAdd(G[k], int(mv.x * FX)); atomicAdd(G[k + 1], int(mv.y * FX)); atomicAdd(G[k + 2], int(mv.z * FX));
            }
         } else {
            vec3 v = vec3(0.0); mat3 B = mat3(0.0);
            for (int n = 0; n < 27; n++) {
               ivec3 o = ivec3(n % 3, (n / 3) % 3, n / 9); float ww = w[o.x].x * w[o.y].y * w[o.z].z; int k = node(b + o);
               vec3 gv = vec3(G[k], G[k + 1], G[k + 2]) / FX * ww;
               v += gv; B += outerProduct(gv, (vec3(o) - fx) * dx);
            }
            B *= 4.0 * inv * inv; v = blow(P[i].xyz, v, X[i].x, dt, airy(V[i].w) * (1.0 - smoothstep(0.3, 1.2, X[i].w)));
            vec3 p0 = P[i].xyz, p = p0 + v * dt; vec4 x = X[i];
            vec3 v0 = V[i].xyz; int hit = collide(p0, p, v, 0.75 * uGrid0.w, 0.0, 0.99);
            float rel = x.w;
            if (hit != 0) {
               float slow = 1.0 - smoothstep(0.3, 2.0, length(v)), alone = 1.0 - smoothstep(0.25, 0.8, rel), c = fract(x.z * 7.31) * 0.6 + 0.7;
               float acc = -x.y + dt * (0.25 + 2.0 * slow) / (uAbsorb * c); if (alone > 0.5) { acc = 1.0; V[i].w += 2.0; v = v0; }
               x.y = acc >= 1.0 ? dt : -acc; if (x.y > 0.0) x.w = float(hit);
            }
            P[i] = vec4(p, P[i].w - dt); V[i].xyz = v; X[i] = x;
            A[i * 3u].xyz = B[0]; A[i * 3u + 1u].xyz = B[1]; A[i * 3u + 2u].xyz = B[2];
         }
      }
      """;

   /**
    * APIC with a pressure projection (the "FLIP" family): staggered faces, pass 0 particles to faces, 1 forces + walls + cell
    * types + divergence, 2 / 3 Jacobi (red-black), 4 the gradient, 5 back to the particles (APIC / FLIP blend).
    */
   static final String FLIP = COMMON + GUST + WIND + BRICKS + """
      layout(local_size_x = 64) in;
      layout(std430, binding = 5) buffer B5 { int G[]; };    // a cell: face momentum x, y, z, face mass x, y, z, particles, -
      layout(std430, binding = 6) buffer B6 { vec4 A[]; };   // affine, 3 a particle
      layout(std430, binding = 7) buffer B7 { vec4 U[]; };   // face velocity x, y, z; type (0 air, 1 liquid, 2 solid)
      layout(std430, binding = 8) buffer B8 { vec2 R[]; };   // divergence, pressure
      layout(std430, binding = 9) buffer B9 { vec4 O[]; };   // face velocity before the forces
      uniform ivec4 uGrid; uniform vec4 uGrid0; uniform int uPass; uniform float uAbsorb;
      #define FX 65536.0
      int idx(ivec3 c) { return c.x + uGrid.x * (c.y + uGrid.y * c.z); }
      bool inGrid(vec3 g) { return all(greaterThan(g, vec3(2.0))) && all(lessThan(g, vec3(uGrid.xyz) - 3.0)); }
      bool takes(uint i) { return i < uint(uAnchor.z) && P[i].w > 0.0 && V[i].w < 1.5 && X[i].y <= 0.0; }
      vec3 off(int a) { return a == 0 ? vec3(0.0, 0.5, 0.5) : a == 1 ? vec3(0.5, 0.0, 0.5) : vec3(0.5, 0.5, 0.0); }
      bool solidCell(ivec3 c) {
         vec3 p = uGrid0.xyz + (vec3(c) + 0.5) * uGrid0.w; int l = int(floor(p.z / LEVEL + 1e-4)); uint w = cellAt(ivec2(floor(p.xy)), l);
         return p.z < 0.0 && l == -1 && (cellAt(ivec2(floor(p.xy)), 0) & (FLOOR | VALID)) != VALID || (box(w) && p.z - float(l) * LEVEL < topOf(w))
            || (l != int(floor((p.z + uGrid0.w) / LEVEL + 1e-4)) && (cellAt(ivec2(floor(p.xy)), l + 1) & FLOOR) != 0u);
      }
      // pass 8: a brick and the cells round it in shared memory (pressure, type), several red and black sweeps at once
      shared vec2 H[216]; uniform int uSweeps;
      int hx(ivec3 c) { return c.x + 6 * (c.y + 6 * c.z); }
      vec2 cellOf(ivec3 c) { if (any(lessThan(c, ivec3(0))) || any(greaterThanEqual(c, uGrid.xyz))) return vec2(0.0); int j = idx(c); return vec2(R[j].y, U[j].w); }
      void sweeps(float dx) {
         ivec3 c = brickCell(gl_WorkGroupID.x, gl_LocalInvocationIndex), b = c & 3; int me = hx(b + 1); H[me] = cellOf(c);
         for (int a = 0; a < 3; a++) { ivec3 d = ivec3(a == 0, a == 1, a == 2); if (b[a] == 0) H[me - hx(d)] = cellOf(c - d); if (b[a] == 3) H[me + hx(d)] = cellOf(c + d); }
         memoryBarrierShared(); barrier();
         ivec3 dd = ivec3(1, 6, 36); float ty = H[me].y, k = 0.0; int col = (c.x + c.y + c.z) & 1, i = idx(c); bool liq = ty > 0.5 && ty < 1.5; float rhs = R[i].x * dx * dx;
         for (int a = 0; a < 3; a++) k += (H[me + dd[a]].y < 1.5 ? 1.0 : 0.0) + (H[me - dd[a]].y < 1.5 ? 1.0 : 0.0);
         liq = liq && k > 0.0;
         for (int s = 0; s < uSweeps * 2; s++) {
            if (liq && (s & 1) == col) {
               float q = 0.0;
               for (int a = 0; a < 3; a++) { vec2 u = H[me + dd[a]], v = H[me - dd[a]]; q += (u.y > 0.5 && u.y < 1.5 ? u.x : 0.0) + (v.y > 0.5 && v.y < 1.5 ? v.x : 0.0); }
               H[me].x = mix(H[me].x, (q - rhs) / k, 1.5);
            }
            memoryBarrierShared(); barrier();
         }
         if (liq) R[i].y = H[me].x;
      }
      void main() {
         uint i = gl_GlobalInvocationID.x; float dt = uStep.x, dx = uGrid0.w, inv = 1.0 / dx;
         if (uPass == 8) { sweeps(dx); return; }
         int n = uGrid.x * uGrid.y * uGrid.z;
         if (uPass == 0) {
            if (!takes(i)) return;
            vec3 g = (P[i].xyz - uGrid0.xyz) * inv; if (!inGrid(g)) return;
            atomicAdd(G[idx(ivec3(g)) * 8 + 6], 1);
            for (int a = 0; a < 3; a++) {
               vec3 q = g - off(a); ivec3 b = ivec3(floor(q)); vec3 f = q - vec3(b);
               for (int k = 0; k < 8; k++) {
                  ivec3 o = ivec3(k & 1, (k >> 1) & 1, k >> 2); vec3 ww = mix(1.0 - f, f, vec3(o)); float w = ww.x * ww.y * ww.z;
                  float v = V[i][a] + dot(A[i * 3u + uint(a)].xyz, (vec3(o) - f) * dx); int c = idx(b + o) * 8 + a;
                  atomicAdd(G[c], int(v * w * FX)); atomicAdd(G[c + 3], int(w * FX));
               }
            }
            return;
         }
         if (uPass == 5) {
            if (!takes(i)) return;
            vec3 p0 = P[i].xyz, p = p0, v = V[i].xyz; vec4 x = X[i]; float rel = 0.0;
            vec3 g = (p0 - uGrid0.xyz) * inv;
            if (inGrid(g)) {
               float kind = V[i].w, blend = kind < 0.5 ? 0.0 : 0.6;  // blood: APIC (no noise), water: some FLIP for the spray
               vec3 pic = vec3(0.0), dl = vec3(0.0);
               for (int a = 0; a < 3; a++) {
                  vec3 q = g - off(a); ivec3 b = ivec3(floor(q)); vec3 f = q - vec3(b), aff = vec3(0.0);
                  for (int k = 0; k < 8; k++) {
                     ivec3 o = ivec3(k & 1, (k >> 1) & 1, k >> 2); vec3 ww = mix(1.0 - f, f, vec3(o)); float w = ww.x * ww.y * ww.z; int c = idx(b + o);
                     float u = U[c][a]; pic[a] += u * w; dl[a] += (u - O[c][a]) * w;
                     vec3 s = vec3(o) * 2.0 - 1.0; aff += u * s * vec3(ww.y * ww.z, ww.x * ww.z, ww.x * ww.y) * inv;
                  }
                  A[i * 3u + uint(a)].xyz = aff * (kind < 0.5 ? 0.9 : 1.0);
               }
               v = mix(pic, v + dl, blend); rel = float(G[idx(ivec3(g)) * 8 + 6]) / 6.0;
               if (blend > 0.0 && rel < 0.2) v = V[i].xyz + dl;
            } else { v.z -= uStep.z * dt; for (int a = 0; a < 3; a++) A[i * 3u + uint(a)] = vec4(0.0); }
            v = blow(p0, v, x.x, dt, airy(V[i].w) * (1.0 - smoothstep(0.3, 1.2, rel))); p += v * dt;
            vec3 v0 = V[i].xyz; int hit = collide(p0, p, v, 0.75 * uGrid0.w, 0.0, 0.985);
            if (hit != 0) {
               float slow = 1.0 - smoothstep(0.3, 2.0, length(v)), alone = 1.0 - smoothstep(0.25, 0.8, rel), c = fract(x.z * 7.31) * 0.6 + 0.7;
               float acc = -x.y + dt * (0.25 + 2.0 * slow) / (uAbsorb * c); if (alone > 0.5) { acc = 1.0; V[i].w += 2.0; v = v0; }
               x.y = acc >= 1.0 ? dt : -acc; if (x.y > 0.0) x.w = float(hit);
            }
            P[i] = vec4(p, P[i].w - dt * aged); V[i].xyz = v; X[i] = x;
            return;
         }
         ivec3 c = brickCell(gl_WorkGroupID.x, gl_LocalInvocationIndex); i = uint(idx(c));
         if (uPass == 1) {
            vec3 u = vec3(0.0); bool any_ = false;
            for (int a = 0; a < 3; a++) { int m = G[i * 8u + 3u + uint(a)]; if (m > 0) { u[a] = float(G[i * 8u + uint(a)]) / float(m); any_ = true; } }
            O[i] = vec4(u, 0.0);
            if (any_) u.z -= uStep.z * dt;
            int type = G[i * 8u + 6u] > 0 ? 1 : 0;
            if (type == 1 || any_) if (solidCell(c)) type = 2;
            U[i] = vec4(u, float(type));
            if (type == 0) R[i] = vec2(0.0);
         } else if (uPass == 6) {
            // walls and floors between two cells: the face does not move; then the divergence
            if (any(lessThan(c, ivec3(1))) || any(greaterThan(c, uGrid.xyz - 2))) { U[i].w = 0.0; return; }
            vec3 p = uGrid0.xyz + (vec3(c) + 0.5) * dx; int l = int(floor(p.z / LEVEL + 1e-4)); float hz = p.z - float(l) * LEVEL; ivec2 sq = ivec2(floor(p.xy)); vec2 f = p.xy - vec2(sq);
            if (U[i].x < 0.0 && f.x < dx && blockW(sq, l, hz) || U[i].x > 0.0 && f.x < dx && blockW(sq, l, hz)) U[i].x = 0.0;
            if (f.y < dx && blockN(sq, l, hz)) U[i].y = 0.0;
            uint w = cellAt(sq, l);
            if (((w & FLOOR) != 0u || (w & VALID) == 0u) && hz < dx) { U[i].z = max(U[i].z, 0.0); U[i].xy *= 1.0 - min(1.0, 3.0 * dt); }
            if (box(w) && abs(hz - topOf(w)) < dx) U[i].z = max(U[i].z, 0.0);
         } else if (uPass == 7) {
            if (U[i].w < 0.5 || U[i].w > 1.5) return;
            float d = (U[idx(c + ivec3(1, 0, 0))].x - U[i].x + U[idx(c + ivec3(0, 1, 0))].y - U[i].y + U[idx(c + ivec3(0, 0, 1))].z - U[i].z) * inv;
            float over = float(G[i * 8u + 6u]) - 8.0 * 1.0;  // too many particles in the cell: a little divergence pushes them apart
            R[i] = vec2(d - max(over, 0.0) * 1.2, R[i].y * 0.8);
         } else if (uPass == 2 || uPass == 3) {
            if (((c.x + c.y + c.z) & 1) != uPass - 2 || U[i].w < 0.5 || U[i].w > 1.5) return;
            float s = 0.0, k = 0.0;
            ivec3 d[6] = ivec3[6](ivec3(1, 0, 0), ivec3(-1, 0, 0), ivec3(0, 1, 0), ivec3(0, -1, 0), ivec3(0, 0, 1), ivec3(0, 0, -1));
            for (int a = 0; a < 6; a++) { int j = idx(c + d[a]); if (U[j].w < 1.5) { k += 1.0; if (U[j].w > 0.5) s += R[j].y; } }
            if (k > 0.0) R[i].y = mix(R[i].y, (s - R[i].x * dx * dx) / k, 1.5);
         } else if (uPass == 4) {
            if (any(lessThan(c, ivec3(1)))) return;
            float p = U[i].w > 0.5 ? R[i].y : 0.0; bool liq = U[i].w > 0.5 && U[i].w < 1.5;
            for (int a = 0; a < 3; a++) {
               ivec3 d = ivec3(a == 0, a == 1, a == 2); int j = idx(c - d); bool lj = U[j].w > 0.5 && U[j].w < 1.5;
               if (U[i].w > 1.5 || U[j].w > 1.5) { U[i][a] = 0.0; continue; }
               if (liq || lj) U[i][a] -= ((liq ? p : 0.0) - (lj ? R[j].y : 0.0)) * inv;
            }
         }
      }
      """;
}
