package pzopt;

/**
 * Rain as water in the world (liquidRain, pzopt.LiquidGpu.drawRain): every drop falls in its own column with the wind, ends
 * on the first roof, furniture top or floor below it, and throws a crown of droplets there. Closed form: a drop's whole life
 * follows from its number and the time, so there is no state and no simulation pass.
 */
final class LiquidRainGlsl {
   private LiquidRainGlsl() {
   }

   private static final String DROP = LiquidDrawGlsl.VIEW + LiquidDrawGlsl.LIGHT + LiquidGlsl.GUST + """
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      uniform vec4 uRain;   // the field's middle x, y (from the anchor), its half size, the ceiling (squares above level 0)
      uniform vec4 uFall;   // wind x, y (squares a second), fall speed, time
      uniform vec4 uRainS;  // drop radius (squares), strength, floor level, droplets a crown
      uint hashu(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; return x ^ (x >> 16); }
      float rnd(inout uint s) { s = hashu(s + 0x9e3779b9u); return float(s >> 8) / 16777216.0; }
      uniform vec4 uField;  // where the drops land: least u = x - y and v = x + y (from the anchor), the size along both: the picture's own shape
      uniform vec4 uFar;    // the light of the open beyond the map round the player
      // the map knows 60 squares round the player and repeats every 64: what lies further out is open ground
      bool near(vec2 p) { return !(uField.z > 0.0) || all(lessThan(abs(p - uRain.xy), vec2(28.5))); }
      uint cell(ivec2 c, int l) { if (!near(vec2(c) + 0.5)) return 0u; ivec2 a = c + uAnchor.xy; return W[(a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)]; }
      // the height the drop over p ends at, and whether that is an open floor (1), furniture (2) or a roof (0)
      float ground(vec2 p, out int what, out int lev) {
         ivec2 c = ivec2(floor(p)); int f = int(uRainS.z); what = 1; lev = f;
         for (int l = f + 2; l >= f; l--) {
            uint w = cell(c, l); if ((w & 128u) == 0u) continue;
            if ((w & 1u) != 0u && (w & 64u) == 0u) { what = 0; lev = l + 1; return float(l + 1) * LEVEL; }  // a room: its roof
            if ((w & 32u) != 0u) { what = 2; lev = l; return (float(l) + float((w >> 8) & 255u) / 255.0) * LEVEL; }
            if ((w & 1u) != 0u) { lev = l; return float(l) * LEVEL; }
         }
         return float(f) * LEVEL;
      }
      // in front of a room that stands open (the player is in the building, its roof is not drawn): the look past the drop goes
      // down through that room, 3 squares back a level. The game's own rain is masked there too.
      uniform int uOpen;
      bool indoors(vec3 p) {
         if (uOpen == 0) return false;
         float z = p.z / LEVEL, own_ = z - uRainS.z;
         // the wind carries what lands outside through the room, close behind its wall: nearer to the wall than the steps below see
         if (own_ > -0.05 && own_ < 1.0 && (cell(ivec2(floor(p.xy)), int(uRainS.z)) & 536870912u) != 0u) return true;
         for (int k = 0; k <= 4; k++) {
            float h = uRainS.z + 1.0 - 0.25 * float(k); vec2 q = p.xy - 3.0 * (z - h);
            if (h <= z && all(lessThan(abs(q - uRain.xy), vec2(29.0))) && (cell(ivec2(floor(q)), int(uRainS.z)) & 536870912u) != 0u) return true;
         }
         return false;
      }
      // outside, behind the solid lower third or the head of a room's wall: a wall of windows is one see-through picture with no depth of its own,
      // and what falls behind it would be drawn over its panel. The look goes from p towards the camera: 3 squares a level up.
      bool behind(vec3 p) {
         float z = p.z / LEVEL - uRainS.z; if (z < -0.05) return false;
         vec2 e = 1.0 - fract(p.xy); ivec2 c = ivec2(floor(p.xy));
         for (int k = 0; k < 7; k++) {
            bool w = e.x < e.y; float d = w ? e.x : e.y; float up = z + d / 3.0; if (up > 1.0) return false;
            if (w) { c.x++; e.x += 1.0; } else { c.y++; e.y += 1.0; }
            uint s = cell(c, int(uRainS.z)); if ((s & 65u) == 1u && (s & (w ? 4u : 2u)) != 0u && (s & (w ? 16u : 8u)) == 0u) return up < 0.34 || up > 0.87;
         }
         return false;
      }
      """ + LiquidPlantsGlsl.CANOPY + """
      uniform int uPlants;
      vec4 rainLight(vec2 p, int l) { vec2 d = abs(p - uRain.xy); float e = uField.z > 0.0 ? max(d.x, d.y) : 0.0; if (e >= 28.5) return uFar; vec4 c = lightAt(p, l); return c.a < 0.1 || uFar.a < 0.1 ? c : mix(c, uFar, smoothstep(24.0, 28.5, e)); }
      // drop i now: where it will land, seconds until then (negative: since), its seed
      void drop_(uint i, out vec3 hit, out float left, out uint s, out int what, out int lev) {
         s = hashu(i * 7919u + 17u); float H = uRain.w, T0 = H / uFall.z + 0.45, ph = rnd(s), n = uFall.w / T0 + ph; float cyc = floor(n);
         s = hashu(i * 7919u + uint(int(cyc)) * 104729u); vec2 q = vec2(rnd(s), rnd(s));
         // the field is fixed in the world and repeats: it does not move with the camera
         if (uField.z > 0.0) { ivec2 A = uAnchor.xy % 4096; vec2 w0 = uField.xy; q = w0 + mod(q * uField.zw - w0 - vec2(A.x - A.y, A.x + A.y), uField.zw); q = vec2(q.x + q.y, q.y - q.x) * 0.5; }
         else { q *= uRain.z * 2.0; vec2 w0 = uRain.xy - uRain.z; q = w0 + mod(q - w0 - vec2(uAnchor.xy % 4096), vec2(uRain.z * 2.0)); }  // (no picture to fit: a square round the player)
         float g = ground(q, what, lev); if (uPlants > 0 && lev == 0 && what != 0 && near(q)) { float h = canopy(q, float(hashu(s ^ 0x5bd1e995u) >> 8) / 16777216.0); if (h > g) { g = h; what = 3; } }  // on a crown
         hit = vec3(q, g); left = (H - g) / uFall.z - (n - cyc) * T0;
      }
      """;

   static final String FALL_V = "#version 430\n" + DROP + """
      out vec2 vQ; flat out vec4 vA; flat out vec3 vL;
      void main() {
         vec3 h; float left; uint s; int what, lev; drop_(uint(gl_InstanceID), h, left, s, what, lev); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec3(0.0);
         if (left <= 0.0) return;
         vec3 v = vec3(uFall.xy * gustAt(uAnchor.xy, h.xy, left), -uFall.z), p = h - v * left, b = p - v * uOrg.w; if (p.z > uRain.w || indoors(p) || behind(p)) return;
         vec4 li = rainLight(h.xy, what == 0 ? int(uRainS.z) : lev); if (li.a < 0.1) return;
         float k = 1.4142136 / abs(uMapA.x), r = uRainS.x * (0.6 + 0.9 * rnd(s)) * k, fade = 1.0; if (r < 0.62) { fade = r / 0.62; r = 0.62; }
         vec2 a = toPx(p), e = toPx(b), d = a - e; float len = length(d); vec2 dir = d / max(len, 1e-3), nor = vec2(-dir.y, dir.x), hs = vec2(len * 0.5 + r + 1.0, r + 1.0);
         vQ = c * hs; vA = vec4(len * 0.5, r, fade, 0.0); vL = li.rgb; gl_Position = clip((a + e) * 0.5 + dir * vQ.x + nor * vQ.y, toDepth(p, 0.05));
      }
      """;

   static final String FALL_F = "#version 430\n" + LiquidDrawGlsl.BEFORE + """
      uniform vec4 uRainS; uniform vec4 uSky;
      in vec2 vQ; flat in vec4 vA; flat in vec3 vL;
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         float e = length(vec2(vQ.x - clamp(vQ.x, -vA.x, vA.x), vQ.y)), cov = clamp(vA.y - e + 0.5, 0.0, 1.0) * vA.z, t = clamp(vQ.x / max(vA.x, 1.0) * 0.5 + 0.5, 0.0, 1.0);
         cov *= 0.34 * uRainS.y * (0.25 + 0.75 * t); if (cov < 0.002 || covered()) discard;
         oC = vec4((vL * 0.75 + uSky.rgb * 0.35) * cov, 0.0); oT = vec4(vec3(1.0 - cov * 0.9), 1.0);
      }
      """;

   /** The crown: a ring of droplets thrown up and out from where the drop ended; and the ring it leaves on wet ground. */
   static final String CROWN_V = "#version 430\n" + DROP + """
      out vec2 vQ; flat out vec4 vA; flat out vec3 vL;
      void main() {
         uint per = uint(uRainS.w), id = uint(gl_InstanceID); vec3 h; float left; uint s; int what, lev; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec3(0.0);
         drop_(id / per, h, left, s, what, lev); float t = -left; if (t < 0.0 || t > 0.34 || what == 0 && lev > int(uRainS.z) + 1 || indoors(h) || behind(h)) return;
         uint k = id % per; vec4 li = rainLight(h.xy, what == 0 ? int(uRainS.z) : lev); if (li.a < 0.1) return; vL = li.rgb; float px = 1.4142136 / abs(uMapA.x);
         s = hashu(s + k * 31u); if (what == 3 && (k == 0u || k > 3u)) return;  // (leaves throw up little)
         if (k == 0u) {  // the ring on the ground
            if (what == 0) return; float r = 0.02 + 0.28 * t; vec3 p = h + vec3(c * (r + 0.02), 0.006); vQ = c * (r + 0.02) / r; vA = vec4(r, max(0.12, 1.2 / (r * px)), 1.0 - t / 0.34, 1.0);
            gl_Position = clip(toPx(p), toDepth(p, 0.04)); return;
         }
         float a = (float(k) + rnd(s)) / float(per - 1u) * 6.2831853, up = 1.0 + 1.3 * rnd(s), out_ = 0.35 + 0.65 * rnd(s); vec2 wv = uFall.xy * gustAt(uAnchor.xy, h.xy, left); vec3 v = vec3(vec2(cos(a), sin(a)) * out_ + wv * (0.05 + 0.5 * t), up);  // (small enough for the wind to take them along)
         vec3 p = h + v * t + vec3(0.0, 0.0, -4.905 * t * t); if (p.z < h.z) return; vec3 v1 = v - vec3(0.0, 0.0, 9.81 * t), b = p - v1 * 0.012;
         float r = uRainS.x * (0.22 + 0.55 * rnd(s)) * px, fade = 1.0 - t / 0.34; if (r < 0.62) { fade *= r * r / 0.3844; r = 0.62; }
         vec2 A = toPx(p), E = toPx(b), d = A - E; float len = length(d); vec2 dir = d / max(len, 1e-3), nor = vec2(-dir.y, dir.x), hs = vec2(len * 0.5 + r + 1.0, r + 1.0);
         vQ = c * hs; vA = vec4(len * 0.5, r, fade, 0.0); gl_Position = clip((A + E) * 0.5 + dir * vQ.x + nor * vQ.y, toDepth(p, 0.05));
      }
      """;

   static final String CROWN_F = "#version 430\n" + LiquidDrawGlsl.BEFORE + """
      uniform vec4 uRainS; uniform vec4 uSky;
      in vec2 vQ; flat in vec4 vA; flat in vec3 vL;
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         float cov;
         if (vA.w > 0.5) cov = (1.0 - smoothstep(0.0, vA.y, abs(length(vQ) - 1.0))) * vA.z * 0.30;
         else cov = clamp(vA.y - length(vec2(vQ.x - clamp(vQ.x, -vA.x, vA.x), vQ.y)) + 0.5, 0.0, 1.0) * vA.z * 0.30;
         cov *= uRainS.y; if (cov < 0.002 || covered()) discard;
         oC = vec4((vL * 0.8 + uSky.rgb * 0.4) * cov, 0.0); oT = vec4(vec3(1.0 - cov * 0.85), 1.0);
      }
      """;

   /** The particles moved with their anchor square. */
   static final String SHIFT = """
      #version 430
      layout(local_size_x = 64) in;
      layout(std430, binding = 0) buffer B0 { vec4 P[]; };
      uniform vec2 uShift; uniform int uCount;
      void main() { if (gl_GlobalInvocationID.x < uint(uCount)) P[gl_GlobalInvocationID.x].xy += uShift; }
      """;
}
