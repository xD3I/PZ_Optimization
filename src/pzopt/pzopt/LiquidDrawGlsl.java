package pzopt;

/** How pzopt.LiquidGpu's liquid is drawn: the film on surfaces, and the particles as drops, metaballs, a screen-space surface or a marched volume. */
final class LiquidDrawGlsl {
   private LiquidDrawGlsl() {
   }

   static final String VIEW = """
      #define LEVEL 2.4494898
      uniform vec4 uMapA, uMapB, uVp;  // window px -> u = x - y, v = x + y - 6 levels, depth along x + y + 2 levels (GlassShatter)
      uniform vec4 uOrg;               // the anchor square from the view's origin, time, shutter
      uniform float uOrgZ;             // the anchor's level
      uniform vec4 uSun;               // towards the sun, strength
      uniform vec4 uSky;               // sky colour, strength
      const vec3 VD = vec3(0.6123724, 0.6123724, 0.5), RD = vec3(0.7071068, -0.7071068, 0.0), UD = vec3(-0.3535534, -0.3535534, 0.8660254);
      vec2 toPx(vec3 p) { float x = p.x + uOrg.x, y = p.y + uOrg.y, l = p.z / LEVEL + uOrgZ; return vec2((x - y - uMapA.y) / uMapA.x, (x + y - 6.0 * l - uMapA.w) / uMapA.z); }
      float toDepth(vec3 p, float bias) { return (p.x + uOrg.x + p.y + uOrg.y + 2.0 * (p.z / LEVEL + uOrgZ) + bias - uMapB.y) / uMapB.x; }
      vec4 clip(vec2 px, float d) { return vec4((px - uVp.xy) / uVp.zw * 2.0 - 1.0, d * 2.0 - 1.0, 1.0); }
      """;

   /**
    * liquidDepth: whether the scene stands before this fragment, asked in the shader (LiquidGpu.ask): where the hardware's depth test does not hold
    * (AMD on Windows, 2026-12-28) the rain showed through roofs and furniture. Depth in the units of x + y + 2 levels.
    */
   static final String BEFORE = """
      layout(binding = 12) uniform sampler2D uScene; uniform float uAsk;
      bool covered() { return uAsk != 0.0 && (texelFetch(uScene, ivec2(gl_FragCoord.xy), 0).r - gl_FragCoord.z) * uAsk > 0.02; }
      """;

   static final String LIGHT = """
      layout(std430, binding = 4) readonly buffer B4 { uint LG[]; };  // a square's light, rgb + shown
      uniform ivec4 uAnchor;
      vec4 lightOf(ivec2 c, int l) { ivec2 a = c + uAnchor.xy; return unpackUnorm4x8(LG[(a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)] | 0u); }
      // the torches and headlights at a place, as pixelLight draws them on the walls round it (PixelLight's pplTorch): the squares'
      // own light knows a beam only a square at a time, a drop crossing it would stay black before the bright wall
      uniform int uTn; uniform vec4 uTp[4], uTd[4], uTc[4];  // x, y (from the anchor), level, reach | direction, cone, strength | colour, car
      vec3 torches(vec2 p, int l) {
         vec3 s = vec3(0.0);
         for (int k = 0; k < uTn; k++) {
            vec4 a = uTp[k], b = uTd[k]; vec2 v = p - a.xy; float d = length(v), x = clamp(1.0 - d / a.w, 0.0, 1.0), g = 1.0; bool car = uTc[k].w > 0.5;
            if (int(a.z) != l || x <= 0.0) continue;
            if (b.z > -1.5 && d > 1e-3) { float c0 = car ? b.z - 0.28 : b.z + 0.025, c1 = car ? 1.0 : 0.95; g = clamp((dot(v, b.xy) / d - c0) / max(c1 - c0, 0.05), 0.0, 1.0); }
            s += uTc[k].rgb * min(1.0, (car ? 1.57 * x * sqrt(x) : 1.76 * x) * b.w * g);
         }
         return min(s, vec3(1.0));
      }
      vec4 lightAt(vec2 p, int l) {
         vec2 q = p - 0.5; ivec2 i = ivec2(floor(q)); vec2 f = q - vec2(i); vec4 s = vec4(0.0); float n = 0.0;
         for (int k = 0; k < 4; k++) { ivec2 o = ivec2(k & 1, k >> 1); vec4 c = lightOf(i + o, l); vec2 w = mix(1.0 - f, f, vec2(o)); float ww = w.x * w.y * step(0.1, c.a); s += c * ww; n += ww; }
         if (n <= 0.0) return vec4(0.0);
         s /= n; s.rgb = max(s.rgb, torches(p, l)); return s;
      }
      """;

   static final String SHADE = """
      // blood's absorption a mm: thin layers red, a pool nearly black red; water takes a little red
      // how high the grass stands at a place of a lawn (0..1; w: the square, mod 1024, and its fraction): blades upright on the screen, as the tiles and the rendered grass have them
      float bh(ivec2 p) { uint x = uint(p.x) * 73856093u ^ uint(p.y) * 19349663u; x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return float(x >> 8) / 16777216.0; }
      float blades(vec2 w) { vec2 p = vec2((w.x - w.y) * 17.0, (w.x + w.y) * 4.5); ivec2 i = ivec2(floor(p)); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f); return mix(mix(bh(i), bh(i + ivec2(1, 0)), f.x), mix(bh(i + ivec2(0, 1)), bh(i + ivec2(1, 1)), f.x), f.y); }
      vec3 bloodT(float mm) { return exp(-mm * vec3(1.05, 6.4, 6.9)); }
      float ggx(float nh, float r) { float a = r * r, a2 = a * a, q = nh * nh * (a2 - 1.0) + 1.0; return a2 / (3.14159 * q * q); }
      // the light a wet surface sends back: sky or room by Fresnel, the sun's and a lamp's highlight
      vec3 gloss(vec3 n, vec3 light, float sky, float rough) {
         float nv = max(dot(n, VD), 0.0), F = 0.02 + 0.98 * pow(1.0 - nv, 5.0);
         vec3 r = 2.0 * nv * n - VD; float up = smoothstep(-0.3, 0.9, r.z);
         vec3 env = mix(light * 0.55 * up, uSky.rgb * (0.35 + 0.65 * up), sky);
         vec3 h = normalize(uSun.xyz + VD); float sun = uSun.w * sky * min(ggx(max(dot(n, h), 0.0), rough) * max(dot(n, uSun.xyz), 0.0) * 0.06, 2.2);
         vec3 hl = normalize(normalize(vec3(-0.35, 0.25, 0.9)) + VD); float lamp = min(ggx(max(dot(n, hl), 0.0), rough + 0.05) * 0.035, 1.1);
         return env * F * 2.2 + vec3(1.0, 0.96, 0.9) * sun + light * lamp;
      }
      """;

   // --------------------------------------------------------------------------------------------------------- the film

   static final String FILM_V = "#version 430\n" + VIEW + LiquidFilmGlsl.PAGES + """
      layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      layout(std430, binding = 4) readonly buffer B4v { uint LGv[]; };
      uniform ivec4 uAnchor;
      out vec2 vUv; out vec2 vW; flat out uint vPg; flat out ivec4 vF;  // face, level, sky, furniture's skin
      flat out float vC; flat out float vA; uniform vec4 uLook; uniform ivec2 uMap;
      flat out vec4 vPl; flat out vec2 vPw; flat out uvec2 vM;  // a plant: amplitude, phase, bush, height (px); its square's place in the wind
      void main() {
         uint i = uint(gl_InstanceID); vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
         vUv = c; vPg = i; vW = vec2(0.0); vF = ivec4(0); vC = 0.0; vA = 1.0; vPl = vec4(0.0); vPw = vec2(0.0); vM = uvec2(0u);
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
         if (PG[i].used == 0u || PG[i].fresh != 0u) return;
         ivec2 a = pageSq(i), q = a - uAnchor.xy; int l = pageLevel(i), face = pageFace(i);
         if (any(lessThan(a, uMap)) || any(greaterThanEqual(a, uMap + 60))) return;  // (not by the anchor: a drip far off may have moved it)
         uint k0_ = uint((a.x & 63) | ((a.y & 63) << 6) | ((l & 7) << 12)), w = W[k0_];
         if ((LGv[k0_] >> 24) < 26u) return;
         float z = float(l) * LEVEL; vec3 p; vM = uvec2(PG[i].m[0], PG[i].m[1]);
         {  // the quad only round what the page holds (and what its neighbours' edges reach over)
            uint cols = 0u, rows = 0u;
            for (int y = 0; y < 8; y++) { uint r = PG[i].m[y >> 2] >> uint((y & 3) * 8) & 255u; cols |= r; if (r != 0u) rows |= 1u << uint(y); }
            for (int k = 0; k < 4; k++) { uint n = PG[i].nb[k]; if (n >= SHUT || k > 1 && !FLAT(face) && !SKIN(face)) continue;
               if (k < 2) { for (int y = 0; y < 8; y++) if ((PG[n].m[y >> 2] >> uint((y & 3) * 8 + (k == 0 ? 7 : 0)) & 1u) != 0u) { cols |= k == 0 ? 1u : 128u; rows |= 1u << uint(y); } }
               else { uint r = PG[n].m[k == 2 ? 1 : 0] >> uint(k == 2 ? 24 : 0) & 255u; if (r != 0u) { cols |= r; rows |= k == 2 ? 1u : 128u; } } }
            if (cols == 0u) return;
            if ((w & 67108864u) == 0u || face < 3 || face > 4) { vec2 a0 = vec2(findLSB(cols), findLSB(rows)) * 8.0 - 2.0, a1 = vec2(findMSB(cols), findMSB(rows)) * 8.0 + 10.0; c = clamp(mix(a0, a1, c) / 64.0, 0.0, 1.0); vUv = c; }
            // the tiles paint a wall's foot 3 (west) or 4.5 (north) of a level's 192 px below its edge, over the floor and its blood: what the last row holds goes down there with it
            if (!FLAT(face) && !SKIN(face) && c.y == 1.0 && (w & 1u) != 0u) { c.y += face == 1 ? 0.0234 : 0.0156; vUv.y = c.y; }
         }
         if (SKIN(face)) {
            int k = int(w >> 16) & 1023; if (face > 4) { uint ft = W[32768u + k0_]; k = ((ft & 2048u) != 0u) == (face > 6) ? int(ft & 1023u) : 0; vA = float(LGv[k0_] >> 24 & 31u) / 31.0; }
            if (k == 0 || (face > 4) != (uLook.w > 0.5 && abs(uLook.w - 2.0) > 0.5) || face < 5 && (uLook.z < 0.5 || uLook.z > 1.5)) return;  // (2: the scene is there, the furniture has its own pass)
            if (face < 5 && (w & 67108864u) != 0u) {  // it moves in the wind: a little wider than its tile
               uint ft = W[32768u + k0_]; vPl = vec4(float(ft >> 13 & 31u) / 31.0, float(ft >> 18 & 15u) / 16.0, float(ft >> 22 & 1u), float(ft >> 23 & 31u) * 8.0);
               vPw = vec2(float((a.x - a.y) & 255), float((a.x + a.y - 6 * l) & 255)); c.x = c.x * 1.25 - 0.125; vUv = c;
            }
            float a_ = c.x * 2.0 - 1.0, b_ = (c.y * 64.0 + (LOWER(face) ? 64.0 : 0.0) - 96.0) / 16.0; vF = ivec4(face, l, (w & 64u) != 0u ? 1 : 0, k); vW = vec2(q) + 0.5; vC = float(q.x + q.y) + uOrg.x + uOrg.y + 2.0 * (float(l) + uOrgZ);
            p = vec3(float(q.x) + (b_ + a_) * 0.5, float(q.y) + (b_ - a_) * 0.5, z); gl_Position = clip(toPx(p), toDepth(vec3(vec2(q), z), 4.3)); return;  // (before all of the tile: the fragment finds the surface itself)
         }
         // the floor under a tile's painted shadow: the shadow is in the scene's depth, before the floor's blood (the fragment finds it in the skin)
         int sh = FLAT(face) && uLook.w > 1.5 && (w & 67108864u) == 0u ? int(w >> 16) & 1023 : 0; if (uLook.w > 0.5 && sh == 0) return;
         vC = float(q.x + q.y) + uOrg.x + uOrg.y + 2.0 * (float(l) + uOrgZ);
         if (FLAT(face)) p = vec3(vec2(q) + c, z);
         else { z += (1.0 - c.y) * LEVEL; p = face == 1 ? vec3(float(q.x) + c.x, float(q.y), z) : vec3(float(q.x), float(q.y) + c.x, z); if ((w & (face == 1 ? 2u : 4u)) == 0u || (LGv[k0_] >> 24 & (face == 1 ? 32u : 64u)) != 0u) return; }
         vF = ivec4(face, l, ((w & 64u) != 0u ? 1 : 0) | (FLAT(face) && (w & 134217728u) != 0u ? 2 : 0) | (FLAT(face) && (w & 268435456u) != 0u ? 4 : 0), FLAT(face) ? sh : (W[32768u + k0_] & 4096u) != 0u ? 1 : 0); vW = p.xy + (FLAT(face) ? vec2(0.0) : face == 1 ? vec2(0.0, 0.3) : vec2(0.3, 0.0));
         gl_Position = clip(toPx(p), toDepth(p, FLAT(face) ? 0.035 : (w & 1073741824u) != 0u ? (w & 2147483648u) != 0u ? 0.52 : 0.37 : (w & 2147483648u) != 0u ? 0.33 : 0.25));  // (the depth maps put a wall's face 0.16 before its edge, and what hangs on it up to 0.17 before that)
      }
      """;

   static final String FILM_F = "#version 430\n" + VIEW + LiquidGlsl.TEXEL + LiquidFilmGlsl.PAGES + LIGHT + SHADE + """
      layout(binding = 0) uniform sampler2D film;
      layout(binding = 1) uniform sampler2D scene;
      layout(binding = 7) uniform sampler2DArray skins;
      flat in float vC; flat in float vA;
      uniform vec4 uLook;  // relief of the surface, view (dev), the scene depth is there, -
      in vec2 vUv; in vec2 vW; flat in uint vPg; flat in ivec4 vF; flat in vec4 vPl; flat in vec2 vPw; flat in uvec2 vM;
      bool held(ivec2 t) { ivec2 b = t >> 3; return (vM[b.y >> 2] >> uint((b.y & 3) * 8 + b.x) & 1u) != 0u; }
      // the plants' bending (pzopt.Sway's composite): the blood goes where its leaf goes
      layout(binding = 6) uniform sampler2D swGust; uniform vec4 uSwWind; uniform vec4 uSwPh; uniform vec4 uSwGust; uniform vec4 uSwPush[8]; uniform int uSwPushN;
      vec2 unsway(vec2 x) {
         float y0 = x.y + (LOWER(vF.x) ? 64.0 : 0.0); vec2 wp = vPw + vec2((x.x - 32.0) / 32.0, (y0 - 96.0) / 16.0);
         float g = uSwGust.z < 0.0 ? 0.5 + 0.25 * (sin(dot(wp, vec2(0.625, 0.21875)) * 0.78539816 + uSwGust.x * 0.78539816) + sin(dot(wp, vec2(-0.28125, 0.71875)) * 0.78539816 + uSwGust.y * 0.78539816)) : texture(swGust, (wp * uSwGust.z + uSwGust.xy + 0.5) / 32.0).r, ph = (vPl.z > 0.5 ? uSwPh.y : uSwPh.x) + vPl.y * 6.2831853;
         float k = uSwWind.x * uSwWind.z * (uSwWind.y * (0.3 + 0.7 * g) + uSwWind.w * (0.45 + 0.55 * g) * sin(ph + g * 2.5));
         if (vPl.z > 0.5) k += uSwWind.x * uSwGust.w * (0.3 + g) * sin(ph * 2.7 + vPl.y * 11.0 + dot(wp, vec2(1.7, 0.9)));
         float px = 0.0;
         for (int i = 0; i < uSwPushN && i < 8; i++) {
            vec4 P = uSwPush[i]; vec2 d = wp - P.xy; d -= 256.0 * floor(d / 256.0 + 0.5);
            float fv = d.y > 0.0 ? max(0.0, 1.0 - d.y / P.z) : clamp(1.0 + (d.y + 3.0) / P.z, 0.0, 1.0), t = d.x / (1.5 * P.z), fu = max(0.0, 1.0 - t * t); px += 2.5 * t * fu * fu * fv * P.w;
         }
         vec2 o = vec2(0.0);
         for (int i = 0; i < 3; i++) { float h = clamp((128.0 - y0 + o.y) * 2.0 / max(vPl.w, 1.0), 0.0, 1.0), w = vPl.x * h * sqrt(h) * 32.0, a = w * k, b = w * 0.9 * px; o = vec2(a + b, 0.08 * abs(a) + 0.1 * abs(b)) * 0.5; }
         return x - o;
      }
      layout(location = 0, index = 0) out vec4 oC;
      layout(location = 0, index = 1) out vec4 oT;  // what the floor under it keeps, per colour
      vec4 rd(ivec2 t) {
         uint q = vPg;
         if (t.x < 0) { q = PG[vPg].nb[0]; t.x += T; } else if (t.x >= T) { q = PG[vPg].nb[1]; t.x -= T; }
         if (q >= SHUT) { q = vPg; t.x = clamp(t.x == T - 1 ? 0 : T - 1, 0, T - 1); }
         if (FLAT(vF.x)) { uint q0 = q; if (t.y < 0) { q = PG[q0].nb[2]; t.y += T; if (q >= SHUT) { q = q0; t.y = 0; } } else if (t.y >= T) { q = PG[q0].nb[3]; t.y -= T; if (q >= SHUT) { q = q0; t.y = T - 1; } } }
         else t.y = clamp(t.y, 0, T - 1);
         return texelFetch(film, pageOrg(q) + t, 0);
      }
      ivec2 orgF;
      void main() {
         orgF = pageOrg(vPg);
         // quadratic B-spline over 3 x 3 texels: a smooth surface and its slope
         vec2 x = vUv * float(T);
         if (vPl.w > 0.0) { if (vPl.x > 0.0 && uSwWind.x > 0.0) x = unsway(x); if (x.x < 0.0 || x.x >= float(T)) discard; }
         #ifdef FIT
         if (SKIN(vF.x)) { ivec2 u = ivec2(fract(x) * 2.0); if ((texelPx(texelFetch(skins, ivec3(clamp(ivec2(x) + ivec2(0, LOWER(vF.x) ? 64 : 0), ivec2(0), ivec2(63, 127)), vF.w), 0).a).x >> uint(u.x + 2 * u.y) & 1u) == 0u) discard; }  // not on its picture (a wire is thinner than a texel)
         #endif
         ivec2 b = ivec2(floor(x)); vec2 f = x - vec2(b) - 0.5;
         #ifdef FIT
         if (FLAT(vF.x)) {  // through a tile's painted shadow, where its map lies before the floor's blood; as deep as the map, so what stands before it hides it still
            ivec2 p = ivec2(floor(vec2(64.0 + 64.0 * (vUv.x - vUv.y), 192.0 + 32.0 * (vUv.x + vUv.y)))); vec4 k = texelFetch(skins, ivec3(p >> 1, vF.w), 0); 
            if ((texelPx(k.a).y >> uint((p.x & 1) | (p.y & 1) << 1) & 1u) == 0u) discard;
            gl_FragDepth = (vC + 4.0 * (1.0 - k.r) + 0.05 - uMapB.y) / uMapB.x;
         }
         #endif
         vec2 w0 = 0.5 * (0.5 - f) * (0.5 - f), w1 = 0.75 - f * f, w2 = 0.5 * (0.5 + f) * (0.5 + f), d0 = f - 0.5, d1 = -2.0 * f, d2 = f + 0.5;
         vec4 s = vec4(0.0); vec2 g = vec2(0.0); bool in_ = all(greaterThan(b, ivec2(0))) && all(lessThan(b, ivec2(T - 1)));
         if (in_ && !(held(b - 1) || held(b + 1) || held(b + ivec2(-1, 1)) || held(b + ivec2(1, -1)))) discard;  // none of the blocks it reads holds anything
         for (int j = 0; j < 3; j++) for (int i = 0; i < 3; i++) {
            vec4 c = in_ ? texelFetch(film, orgF + b + ivec2(i - 1, j - 1), 0) : rd(b + ivec2(i - 1, j - 1)); float wx = i == 0 ? w0.x : i == 1 ? w1.x : w2.x, wy = j == 0 ? w0.y : j == 1 ? w1.y : w2.y;
            float dx = i == 0 ? d0.x : i == 1 ? d1.x : d2.x, dy = j == 0 ? d0.y : j == 1 ? d1.y : d2.y;
            s += c * wx * wy; float hh = (vF.z & 4) != 0 ? min(c.x + c.z, 5.0) : min(c.x, 4.0); g += hh * vec2(dx * wy, wx * dy);
         }
         if (s.x + s.z < 0.012) discard;
         vec4 sk = vec4(0.0);
         if (SKIN(vF.x)) {  // on the furniture itself, and only where it is what the scene shows
            sk = texelFetch(skins, ivec3(clamp(ivec2(x) + ivec2(0, LOWER(vF.x) ? 64 : 0), ivec2(0), ivec2(63, 127)), vF.w), 0); if (sk.a < 0.5) discard;
            #ifdef FIT
            gl_FragDepth = (vC + 4.0 * (1.0 - sk.r) + 0.14 - uMapB.y) / uMapB.x;  // on the door or the pane, before nothing else
            #else
            if (abs(texelFetch(scene, ivec2(gl_FragCoord.xy), 0).r * uMapB.x + uMapB.y - vC - 4.0 * (1.0 - sk.r)) > 0.17) discard;
            #endif
         }
         #ifndef FIT
         // beside a door or a window a wall has a hole: nothing hangs in it
         else if (vF.w == 1 && uLook.z > 0.5 && (gl_FragCoord.z - texelFetch(scene, ivec2(gl_FragCoord.xy), 0).r) * uMapB.x > 0.35) discard;
         #endif
         vec4 li = lightAt(vW, vF.y); float sky = float(vF.z & 1);
         vec2 sl = g * float(T) * 0.001 * uLook.x;  // mm a texel -> slope
         vec3 n = FLAT(vF.x) ? vec3(-sl, 1.0) : vF.x == 1 ? vec3(-sl.x, 1.0, sl.y / LEVEL) : vec3(1.0, -sl.x, sl.y / LEVEL);
         if (SKIN(vF.x)) { vec2 m = sk.gb * 2.0 - 1.0; vec3 k = vec3(m, sqrt(max(0.0, 1.0 - dot(m, m)))), t1 = normalize(vec3(1.0, -1.0, 0.0) - k * (k.x - k.y)), t2 = cross(k, t1); if (t2.z > 0.0 || t2.x + t2.y < 0.0 && k.z > 0.9) t2 = -t2; n = k - t1 * sl.x - t2 * sl.y; }
         n = normalize(n);
         float wet = smoothstep(0.02, 0.14, s.x), conc = clamp(s.y / max(s.x, 1e-3), 0.0, 1.0);
         float cut = smoothstep(0.05, 0.26, s.x);  // a pool ends in an edge, not in a haze
         s.y = s.y * cut + 0.22 * cut * conc; wet *= cut; s.z *= smoothstep(0.03, 0.12, s.z);
         bool leaf = vPl.w > 0.0; if (leaf) { s.y *= 0.55; n = normalize(mix(n, vec3(0.35, 0.35, 0.87), 0.6)); }  // the leaves show through; their slopes are too small for the maps
         vec3 Tl = bloodT(s.y * 0.9), Ts = exp(-s.z * vec3(1.3, 4.0, 4.6));
         vec3 lit = li.rgb;
         vec3 cL = vec3(0.150, 0.006, 0.006) * (0.45 + 0.6 * exp(-s.y * 0.6)), cS = vec3(0.105, 0.018, 0.012);
         vec3 col = lit * (cL * (1.0 - Tl.g) + cS * (1.0 - Ts.g) * Tl) * 1.05;
         vec3 keep = Tl * Ts * mix(1.0, 0.86, wet);
         float rough = mix(0.16, 0.42, s.w * conc);
         vec3 gl = gloss(n, lit, sky, leaf ? max(rough, 0.4) : rough) * wet * mix(1.0, 0.55, s.w); col += leaf ? min(gl * 0.5, lit * 0.12) : gl;
         if ((vF.z & 4) != 0) {  // snow: it glows through the blood, pink where there is little; the warm blood has melted itself a hollow
            vec2 w = (vec2(pageSq(vPg) & 1023) + vUv) * 46.0; ivec2 i = ivec2(floor(w)); vec2 u = fract(w); u = u * u * (3.0 - 2.0 * u);
            float gr = mix(mix(bh(i), bh(i + ivec2(1, 0)), u.x), mix(bh(i + ivec2(0, 1)), bh(i + ivec2(1, 1)), u.x), u.y), m = (s.y + s.z) * (1.6 + 2.8 * gr), side = dot(g * float(T) * 0.012, vec2(0.7, 0.7));
            vec3 Tn = exp(-m * vec3(0.27, 1.80, 1.78)); keep = Tn * (1.0 - 0.30 * clamp(side, 0.0, 1.0)); col = lit * vec3(0.05, 0.002, 0.003) * (1.0 - Tn.g) * (1.0 + clamp(-side, 0.0, 1.0)) + min(gl, lit * 0.25) * smoothstep(0.2, 1.0, s.x);
         } else if ((vF.z & 2) != 0) {  // a lawn: it runs in between the blades and coats them; only a deep pool closes over them
            float tall = blades(vec2(pageSq(vPg) & 1023) + vUv), on = smoothstep(1.2 * tall - 0.35, 1.2 * tall + 0.4, s.y + 0.8 * s.z), deep = smoothstep(7.0, 22.0, s.y - 12.0 * tall);
            vec3 kg = mix(vec3(1.0), vec3(1.0, 0.17, 0.15) * (0.62 + 0.38 * exp(-s.y * 0.15 * (1.3 - tall))), on), cg = lit * vec3(0.105, 0.004, 0.004) * tall * tall * on + min(gl * 0.35, lit * 0.10) * on * tall;
            col = mix(cg, col, deep); keep = mix(kg, keep, deep);
         }
         if (uLook.y > 0.5) { col = uLook.y < 1.5 ? vec3(s.x * 0.2, s.y * 0.2, s.z) : n * 0.5 + 0.5; keep = vec3(0.0); }
         col *= vA; keep = mix(vec3(1.0), keep, vA);
         oC = vec4(col, 0.0); oT = vec4(keep, 1.0);
      }
      """;

   // ------------------------------------------------------------------------------------------------------- particles

   static final String PARTS = """
      layout(std430, binding = 0) readonly buffer B0 { vec4 P[]; };
      layout(std430, binding = 1) readonly buffer B1 { vec4 V[]; };
      layout(std430, binding = 2) readonly buffer B2 { vec4 X[]; };
      """;

   /** Every drop a capsule along its way across the screen during the shutter. */
   static final String DROP_V = "#version 430\n" + VIEW + PARTS + LIGHT + """
      uniform vec4 uDraw;  // splat radius factor, drops mode (1: all, 0: only loose ones), least radius px, -
      out vec2 vQ; flat out vec4 vA; flat out vec4 vL; flat out vec3 vS;
      void main() {
         int i = gl_InstanceID; vec4 p = P[i], v = V[i], x = X[i]; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = vec2(0.0); vA = vec4(0.0); vL = vec4(0.0); vS = vec3(0.0);
         if (p.w <= 0.0 || (uDraw.y < 0.5 && v.w < 1.5)) return;
         ivec2 sq = ivec2(floor(p.xy)); int l = int(floor(p.z / LEVEL + 1e-3)); vec4 li = lightAt(p.xy, l); if (li.a < 0.1) li = lightAt(p.xy, l - 1); if (li.a < 0.1) return;
         float r = x.x * uDraw.x, k = 1.4142136 / abs(uMapA.x), rp = r * k;
         vec3 q = p.xyz - v.xyz * uOrg.w; vec2 a = toPx(p.xyz), b = toPx(q), d = a - b; float len = length(d), lim = rp * 9.0; if (len > lim) { d *= lim / len; len = lim; b = a - d; }
         float fade = 1.0; if (rp < uDraw.z) { fade = rp / uDraw.z; rp = uDraw.z; fade *= fade; }
         // the same water drawn longer is thinner
         float thin_ = rp / sqrt(1.0 + len / (rp * 2.6)); thin_ = max(thin_, min(rp, uDraw.z));
         vec2 dir = len > 0.01 ? d / len : vec2(1.0, 0.0), nor = vec2(-dir.y, dir.x);
         vec2 m = (a + b) * 0.5, h = vec2(len * 0.5 + thin_ + 1.0, thin_ + 1.0);
         vQ = c * h; vA = vec4(len * 0.5, thin_, mod(v.w, 2.0), fade); vL = li;
         vS = vec3(dir, r * 1000.0 * thin_ / rp * min(1.0, 1.3333 * rp * rp * rp / (thin_ * thin_ * (len + 1.3333 * thin_))));  // as deep as its water fills the streak
         gl_Position = clip(m + dir * vQ.x + nor * vQ.y, toDepth(p.xyz, 0.03 + r * 2.0));
      }
      """;

   /** Where the drops are and just were, for the temporal upscaler (pzopt.Taau): nothing remembered counts there. */
   static final String MARK_V = "#version 430\n" + VIEW + PARTS + """
      uniform vec4 uDraw;  // splat radius (squares), seconds back
      void main() {
         int i = gl_InstanceID; vec4 p = P[i], v = V[i]; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); if (p.w <= 0.0) return;
         float r = max(uDraw.x, X[i].x) * 1.4142136 / abs(uMapA.x) + 2.0; vec2 a = toPx(p.xyz), b = toPx(p.xyz - v.xyz * uDraw.y), d = a - b; float len = length(d); vec2 dir = len > 0.01 ? d / len : vec2(1.0, 0.0);
         gl_Position = clip((a + b) * 0.5 + dir * c.x * (len * 0.5 + r) + vec2(-dir.y, dir.x) * c.y * r, 0.5);
      }
      """;
   static final String MARK_F = "#version 430\nout vec4 o; void main() { o = vec4(0.0, 0.0, 2.0, 0.0); }\n";

   static final String DROP_F = "#version 430\n" + VIEW + SHADE + """
      in vec2 vQ; flat in vec4 vA; flat in vec4 vL; flat in vec3 vS;
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      void main() {
         vec2 e = vec2(vQ.x - clamp(vQ.x, -vA.x, vA.x), vQ.y); float d = length(e), cov = clamp(vA.y - d + 0.5, 0.0, 1.0) * vA.w;
         if (cov <= 0.003) discard;
         vec2 q = e / vA.y; float z = sqrt(max(0.0, 1.0 - dot(q, q))); vec2 s = vS.xy * q.x + vec2(-vS.y, vS.x) * q.y;
         vec3 n = normalize(RD * s.x + UD * s.y + VD * (z + 0.05)); float mm = 2.0 * z * vS.z;
         vec3 g = gloss(n, vL.rgb, 1.0, 0.22);
         vec3 T_, c;
         if (vA.z < 0.5) { T_ = bloodT(mm * 0.13); c = vL.rgb * vec3(0.34, 0.014, 0.011) * (0.7 + 0.5 * n.z) * (1.0 + 0.3 * T_.r) * (1.0 - T_.g) + g * 0.8; }
         else { T_ = vec3(0.90, 0.92, 0.93); float rim = 1.0 - z; c = vL.rgb * vec3(0.55, 0.62, 0.66) * (0.10 + 0.32 * rim * rim) + g * 1.3; }
         oC = vec4(c * cov, 0.0); oT = vec4(mix(vec3(1.0), T_, cov), 1.0);
      }
      """;

   /** The particles into our own target: front surface (max), thickness of blood and water (sum); or the metaballs' field. */
   static final String SPLAT_V = "#version 430\n" + VIEW + PARTS + """
      uniform vec4 uDraw;   // splat radius (squares), metaballs, target scale, -
      uniform vec4 uRect;   // the target's place in the window px, its size
      layout(std430, binding = 11) readonly buffer B11 { vec4 AN[]; };  // aniso: middle, xx | yy, zz, xy, xz ... two a particle
      layout(std430, binding = 12) buffer B12 { uint TM[]; }; uniform ivec4 uTile;  // tiles a row, rows, this frame's stamp (0: none)
      out vec2 vQ; flat out vec4 vA; flat out vec2 vE; flat out float vT_;  // how much of its thickness counts as blood: a drop on its own is drawn wider than its liquid (0.62 of the spacing), and as long as its way
      void touch(vec2 px, vec2 h) {  // the target's tiles this drop covers
         if (gl_VertexID != 0 || uTile.z == 0) return; vec2 c = (px - uRect.xy) / uDraw.z; h = h / uDraw.z + 1.0;
         ivec2 a = max(ivec2(floor((c - h) / 16.0)), ivec2(0)), b = min(min(ivec2(floor((c + h) / 16.0)), uTile.xy - 1), a + 11);
         for (int y = a.y; y <= b.y; y++) for (int x = a.x; x <= b.x; x++) TM[y * uTile.x + x] = uint(uTile.z);
      }
      void main() {
         int i = gl_InstanceID; vec4 p = P[i], v = V[i]; vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
         gl_Position = vec4(2.0, 2.0, 2.0, 1.0); vQ = c; vA = vec4(0.0); vE = vec2(0.0); vT_ = 1.0;
         if (p.w <= 0.0 || v.w > 1.5) return;
         vec4 x = X[i]; float crowd = x.y > 0.0 ? 1.0 : smoothstep(0.12, 0.65, x.w);  // a drop on its own is small, in the liquid they join
         float r = uDraw.x * mix(uDraw.y > 0.5 ? 0.8 : 0.5, 1.0, crowd) * (0.8 + 0.4 * x.z), k = 1.4142136 / abs(uMapA.x);
         if (uDraw.w > 0.5 && x.y <= 0.0) {
            // the neighbours' spread as an ellipsoid (Yu and Turk 2013), its outline and front seen along the view
            vec4 m = AN[i * 2], s = AN[i * 2 + 1]; float yz = s.w, xx = m.w; mat3 C = mat3(xx, s.z, 0.0, s.z, s.x, 0.0, 0.0, 0.0, s.y); { vec2 o = unpackHalf2x16(floatBitsToUint(yz)); C[0][2] = C[2][0] = o.x; C[1][2] = C[2][1] = o.y; }
            vec2 o0 = toPx(m.xyz); vec3 rx, ry; { vec2 e = toPx(m.xyz + vec3(1.0, 0.0, 0.0)) - o0, f = toPx(m.xyz + vec3(0.0, 1.0, 0.0)) - o0, g = toPx(m.xyz + vec3(0.0, 0.0, 1.0)) - o0; rx = vec3(e.x, f.x, g.x); ry = vec3(e.y, f.y, g.y); }
            { vec3 tr_ = v.xyz * uOrg.w / uDraw.x; C += outerProduct(tr_, tr_) * mix(1.2, 0.35, crowd); vT_ = mix(max(0.19 / sqrt(1.0 + 1.2 * dot(tr_, tr_)), 0.06), 0.07, crowd); }
            vec3 cx = C * rx, cy = C * ry, cd = C * VD; float A = dot(rx, cx), B = dot(rx, cy), D = dot(ry, cy), dd = dot(VD, cd); vec2 bd = vec2(dot(rx, cd), dot(ry, cd));
            float tr = 0.5 * (A + D), di = sqrt(max(0.25 * (A - D) * (A - D) + B * B, 1e-12)), l1 = max(tr + di, 1e-6), l2 = max(tr - di, 1e-6);
            vec2 e1 = abs(B) > 1e-6 ? normalize(vec2(l1 - D, B)) : A >= D ? vec2(1.0, 0.0) : vec2(0.0, 1.0), e2 = vec2(-e1.y, e1.x); float R = uDraw.x * mix(0.8, 1.45, crowd), s1 = sqrt(l1), s2 = sqrt(l2);
            vec2 L = vec2(dot(e1, bd) / s1, dot(e2, bd) / s2); float px1 = max(s1 * R, 0.7), px2 = max(s2 * R, 0.7);
            vA = vec4(dot(m.xyz + vec3(uOrg.xy, uOrgZ * LEVEL), VD), sqrt(max(dd - dot(L, L), 1e-6)) * R, v.w, 0.0); vE = L * R;
            touch(o0, sqrt(e1 * e1 * px1 * px1 + e2 * e2 * px2 * px2));
            gl_Position = vec4((o0 + e1 * c.x * px1 + e2 * c.y * px2 - uRect.xy) / uRect.zw * 2.0 - 1.0, 0.0, 1.0); return;
         }
         vec2 a = toPx(p.xyz), b = toPx(p.xyz - v.xyz * uOrg.w), d = a - b; float len = length(d) / (r * k), st = 1.0 + min(len * 0.6, mix(3.2, 1.4, crowd)); vec2 dir = len > 1e-3 ? normalize(d) : vec2(1.0, 0.0);
         vec2 px = a + (dir * c.x * st + vec2(-dir.y, dir.x) * c.y / sqrt(st)) * r * k;
         touch(a, (abs(dir) * st + abs(dir.yx) / sqrt(st)) * r * k);
         vA = vec4(dot(p.xyz + vec3(uOrg.xy, uOrgZ * LEVEL), VD), r, v.w, 0.0);
         gl_Position = vec4((px - uRect.xy) / uRect.zw * 2.0 - 1.0, 0.0, 1.0);
      }
      """;

   static final String SPLAT_F = """
      #version 430
      uniform vec4 uDraw;
      in vec2 vQ; flat in vec4 vA; flat in vec2 vE; flat in float vT_;
      layout(location = 0) out vec4 oD; layout(location = 1) out vec4 oT;
      void main() {
         float q = dot(vQ, vQ); if (q >= 1.0) discard;
         if (uDraw.y > 0.5) { float w = (1.0 - q) * (1.0 - q); oD = vec4(w * vA.x, 0.0, 0.0, 0.0); oT = vec4(w, vA.z < 0.5 ? w : 0.0, 0.0, 0.0); return; }
         float z = sqrt(1.0 - q);
         oD = vec4(vA.x + dot(vE, vQ) + z * vA.y + 1000.0, 0.0, 0.0, 0.0); float t = 2.0 * z * vA.y * 1000.0 * 0.42; oT = vA.z < 0.5 ? vec4(t, t * vT_, 0.0, 0.0) : vec4(t, 0.0, 0.0, 0.0);
      }
      """;

   /** The front surface smoothed without joining what lies apart (narrow-range filter, Truong and Yuksel 2018), separable. */
   static final String BLUR = """
      #version 430
      #ifdef TILES
      layout(local_size_x = 16, local_size_y = 16) in; layout(std430, binding = 13) readonly buffer B13 { uint L[]; }; uniform ivec4 uTile;
      #else
      layout(local_size_x = 8, local_size_y = 8) in;
      #endif
      layout(r32f, binding = 0) readonly uniform image2D src;
      layout(r32f, binding = 1) writeonly uniform image2D dst;
      uniform ivec4 uSize;  // w, h, dir x, dir y
      uniform vec2 uBlur;   // radius px, range (squares)
      void main() {
         ivec2 c = ivec2(gl_GlobalInvocationID.xy);
         #ifdef TILES
         int ti = int(L[8u + gl_WorkGroupID.x]); c = ivec2(ti % uTile.x, ti / uTile.x) * 16 + ivec2(gl_LocalInvocationID.xy);
         #endif
         if (any(greaterThanEqual(c, uSize.xy))) return;
         float d = imageLoad(src, c).x; if (d <= 0.0) { imageStore(dst, c, vec4(0.0)); return; }
         float s = d, n = 1.0, up = uBlur.y, lo = uBlur.y; int R = int(uBlur.x);
         for (int k = 1; k <= R; k++) {
            float w = exp(-4.5 * float(k * k) / (uBlur.x * uBlur.x)), a = imageLoad(src, c + uSize.zw * k).x, b = imageLoad(src, c - uSize.zw * k).x;
            // symmetric: a sample counts only when its mirror image does, so edges do not curl
            bool oa = a > d - lo && a > 0.0, ob = b > d - lo && b > 0.0;
            if (oa && ob) { s += w * (min(a, d + up) + min(b, d + up)); n += 2.0 * w; }
         }
         imageStore(dst, c, vec4(s / n));
      }
      """;

   /** The touched tiles as a list, with a dispatch and a draw of as many. */
   static final String TILE_LIST = """
      #version 430
      layout(local_size_x = 64) in;
      layout(std430, binding = 12) readonly buffer B12 { uint TM[]; }; layout(std430, binding = 13) buffer B13 { uint L[]; };
      uniform ivec4 uTile;
      void main() {
         uint i = gl_GlobalInvocationID.x; if (i >= uint(uTile.x * uTile.y) || TM[i] != uint(uTile.z)) return;
         atomicAdd(L[5], 1u); L[8u + atomicAdd(L[0], 1u)] = i;
      }
      """;

   static final String SURF_V = "#version 430\n" + VIEW + """
      uniform vec4 uRect; out vec2 vT;
      #ifdef TILES
      layout(std430, binding = 13) readonly buffer B13 { uint L[]; }; uniform ivec4 uTile; uniform vec4 uDraw;  // tiles a row, the used part's size
      #endif
      void main() { vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1);
         #ifdef TILES
         int ti = int(L[8 + gl_InstanceID]); c = min((vec2(ti % uTile.x, ti / uTile.x) + c) * 16.0, vec2(uTile.yz)) * uDraw.z / uRect.zw;
         #endif
         vT = c; gl_Position = clip(uRect.xy + c * uRect.zw, 0.5); }
      """;

   static final String SURF_F = "#version 430\n" + VIEW + LIGHT + SHADE + """
      layout(binding = 0) uniform sampler2D dep; layout(binding = 1) uniform sampler2D thick;
      uniform vec4 uDraw;  // splat radius, metaballs, target scale, dev view
      in vec2 vT; layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      vec3 place(vec2 px, float s) {  // window px + distance along the view -> relative to the view's origin
         float u = uMapA.x * px.x + uMapA.y, v = uMapA.z * px.y + uMapA.w, a = (s + 0.2041241 * v) / 0.8164966, l = (a - v) / 6.0;
         return vec3((a + u) * 0.5, (a - u) * 0.5, l * LEVEL);
      }
      void main() {
         ivec2 t = ivec2(vT * vec2(textureSize(dep, 0))); vec2 th = texture(thick, vT).xy; vec2 e = 1.0 / vec2(textureSize(dep, 0)); float s, cov; vec3 n; float mm, frac;
         float pxW = abs(uMapA.x) * 0.7071068 * uDraw.z;  // squares a target px
         if (uDraw.y > 0.5) {
            if (th.x < 0.02) discard;
            s = texture(dep, vT).x / th.x; float iso = 0.55; cov = smoothstep(iso - 0.12, iso + 0.12, th.x); if (cov < 0.01) discard;
            vec2 g = vec2(texture(thick, vT + vec2(e.x, 0.0)).x - texture(thick, vT - vec2(e.x, 0.0)).x, texture(thick, vT + vec2(0.0, e.y)).x - texture(thick, vT - vec2(0.0, e.y)).x) * 0.5;
            float hgt = sqrt(max(th.x - iso * 0.75, 0.02)); vec2 sl = -g / (2.0 * hgt) * uDraw.x / pxW * 0.55; n = normalize(RD * sl.x + UD * sl.y + VD);
            frac = th.y / th.x; mm = hgt * uDraw.x * 1400.0 * frac; s += uDraw.x * hgt * 0.6;
         } else {
            float d = texelFetch(dep, t, 0).x; if (d <= 0.0) discard;
            float l = texelFetch(dep, t - ivec2(1, 0), 0).x, r = texelFetch(dep, t + ivec2(1, 0), 0).x, b = texelFetch(dep, t - ivec2(0, 1), 0).x, a = texelFetch(dep, t + ivec2(0, 1), 0).x;
            float dx0 = l > 0.0 ? d - l : 1e3, dx1 = r > 0.0 ? r - d : 1e3, dy0 = b > 0.0 ? d - b : 1e3, dy1 = a > 0.0 ? a - d : 1e3;
            float dx = abs(dx0) < abs(dx1) ? dx0 : dx1, dy = abs(dy0) < abs(dy1) ? dy0 : dy1; if (abs(dx) > 100.0) dx = 0.0; if (abs(dy) > 100.0) dy = 0.0;
            n = normalize(RD * (-dx / pxW) + UD * (-dy / pxW) + VD); s = d - 1000.0; frac = th.x > 0.01 ? min(th.y / th.x * 16.0, 1.0) : 1.0;  // (water adds nothing to y)
            vec2 o = e * uDraw.x / pxW * 1.2; float near_ = max(max(texture(thick, vT + o).x, texture(thick, vT - o).x), max(texture(thick, vT + vec2(o.x, -o.y)).x, texture(thick, vT + vec2(-o.x, o.y)).x));
            mm = mix(th.y, th.x * frac, smoothstep(30.0, 90.0, near_));  // the outline of a stream is the stream's, only what flies on its own is thin
            cov = clamp(th.x / 5.0, 0.0, 1.0);
         }
         vec3 p = place(gl_FragCoord.xy, s); vec3 q = vec3(p.xy - uOrg.xy, p.z - uOrgZ * LEVEL); int l = int(floor(q.z / LEVEL + 0.02)); vec4 li = lightAt(q.xy, l); if (li.a < 0.1) li = lightAt(q.xy, l - 1); if (li.a < 0.1) discard;
         gl_FragDepth = clamp((p.x + p.y + 2.0 * p.z / LEVEL + 0.03 - uMapB.y) / uMapB.x, 0.0, 1.0);
         vec3 g = gloss(n, li.rgb, 1.0, 0.16), Tb = bloodT(mm * 0.45), c = li.rgb * vec3(0.34, 0.013, 0.010) * (0.65 + 0.5 * max(n.z, 0.0)) * (1.0 + 0.3 * Tb.r) * (1.0 - Tb.g) * smoothstep(0.0, 0.3, frac);
         vec3 keep = Tb * mix(vec3(0.86, 0.90, 0.92), vec3(1.0), frac); float nv = max(dot(n, VD), 0.0);
         c += li.rgb * vec3(0.45, 0.52, 0.56) * (1.0 - frac) * (0.05 + 0.35 * pow(1.0 - nv, 2.0)); c += g * mix(1.3, 0.95, frac);
         if (uDraw.w > 0.5) { c = n * 0.5 + 0.5; keep = vec3(0.0); }
         oC = vec4(c * cov, 0.0); oT = vec4(mix(vec3(1.0), keep, cov), 1.0);
      }
      """;

   /** The solver's own density grid marched along the view (mpm). */
   static final String MARCH_V = "#version 430\n" + VIEW + """
      uniform vec4 uGrid0; uniform ivec4 uGrid;
      void main() {
         vec2 lo = vec2(1e9), hi = vec2(-1e9); vec3 e = vec3(uGrid.xyz) * uGrid0.w;
         for (int k = 0; k < 8; k++) { vec2 p = toPx(uGrid0.xyz + e * vec3(k & 1, (k >> 1) & 1, k >> 2)); lo = min(lo, p); hi = max(hi, p); }
         gl_Position = clip(mix(lo, hi, vec2(gl_VertexID & 1, gl_VertexID >> 1)), 0.5);
      }
      """;

   static final String MARCH_F = "#version 430\n" + VIEW + LIGHT + SHADE + """
      layout(std430, binding = 5) readonly buffer B5 { int G[]; };
      uniform vec4 uGrid0; uniform ivec4 uGrid; uniform vec4 uDraw;  // particles a cell at rest, -, -, dev view
      layout(location = 0, index = 0) out vec4 oC; layout(location = 0, index = 1) out vec4 oT;
      float at(ivec3 c) { return any(lessThan(c, ivec3(0))) || any(greaterThanEqual(c, uGrid.xyz)) ? 0.0 : float(G[(c.x + uGrid.x * (c.y + uGrid.y * c.z)) * 4 + 3]) / 65536.0 / uDraw.x; }
      float den(vec3 g) { ivec3 b = ivec3(floor(g)); vec3 f = g - vec3(b); vec4 a = vec4(at(b), at(b + ivec3(0, 1, 0)), at(b + ivec3(0, 0, 1)), at(b + ivec3(0, 1, 1))), c = vec4(at(b + ivec3(1, 0, 0)), at(b + ivec3(1, 1, 0)), at(b + ivec3(1, 0, 1)), at(b + ivec3(1, 1, 1)));
         vec4 m = mix(a, c, f.x); vec2 k = mix(m.xz, m.yw, f.y); return mix(k.x, k.y, f.z); }
      void main() {
         float u = uMapA.x * gl_FragCoord.x + uMapA.y, v = uMapA.z * gl_FragCoord.y + uMapA.w + 6.0 * uOrgZ, inv = 1.0 / uGrid0.w; vec3 e = vec3(uGrid.xyz) * uGrid0.w;
         vec3 o = vec3((v + u) * 0.5 - uOrg.x, (v - u) * 0.5 - uOrg.y, 0.0), D = VD / VD.z;  // on the floor, and up toward the camera
         vec3 t0 = (uGrid0.xyz - o) / D, t1 = (uGrid0.xyz + e - o) / D, a = min(t0, t1), b = max(t0, t1); float near_ = min(b.x, min(b.y, b.z)), far_ = max(a.x, max(a.y, a.z));
         if (near_ <= far_) discard;
         float st = uGrid0.w * 0.5, t = near_, mm = 0.0, hit = -1.0, prev = 0.0;
         for (int k = 0; k < 420 && t > far_; k++, t -= st) {
            float q = den((o + D * t - uGrid0.xyz) * inv); if (q > 0.12) { if (hit < -0.5) hit = t + st * (q - 0.12) / max(q - prev, 1e-3); mm += min(q, 1.0) * st * 2000.0; } prev = q; if (mm > 60.0) break;
         }
         if (hit < -0.5) discard;
         vec3 p = o + D * hit, g = (p - uGrid0.xyz) * inv - VD * 0.3; vec3 n = -vec3(den(g + vec3(1, 0, 0)) - den(g - vec3(1, 0, 0)), den(g + vec3(0, 1, 0)) - den(g - vec3(0, 1, 0)), den(g + vec3(0, 0, 1)) - den(g - vec3(0, 0, 1)));
         n = normalize(n + VD * 1e-3); int l = int(floor(p.z / LEVEL + 0.02)); vec4 li = lightAt(p.xy, l); if (li.a < 0.1) discard;
         gl_FragDepth = clamp(toDepth(p, 0.03), 0.0, 1.0);
         vec3 T_ = bloodT(mm * 0.25), c = li.rgb * vec3(0.34, 0.013, 0.010) * (0.65 + 0.5 * max(n.z, 0.0)) * (1.0 - T_.g) + gloss(n, li.rgb, 1.0, 0.18) * 0.95;
         float cov = smoothstep(0.0, 12.0, mm); if (uDraw.w > 0.5) { c = n * 0.5 + 0.5; T_ = vec3(0.0); }
         oC = vec4(c * cov, 0.0); oT = vec4(mix(vec3(1.0), T_, cov), 1.0);
      }
      """;
}
