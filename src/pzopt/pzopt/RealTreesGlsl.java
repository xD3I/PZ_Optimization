package pzopt;

/**
 * The shader of the real trees (pzopt.RealTrees). The same text runs offline (harness/realtrees/view.py), where the leaves' size, the season's cover and the
 * colours are fitted to the game's own pictures.
 *
 * <p>Space: squares (metres), x east, y south, z up, relative to a point near the camera. A tree moves in three ways, all by the wind of pzopt.Air (the liquid
 * blood's, the rain's, the hair's and the grass's: one clock, one gust field): its stem bends by what pzopt.RealTrees.step worked out on the CPU, its boughs give
 * way to the wind where they are and swing in it, its leaves flutter.
 */
final class RealTreesGlsl {
   private RealTreesGlsl() {
   }

   /** Air.at for the GPU: the wind (squares a second) at p, h over the ground, s of it getting there. */
   static final String WIND = """
      uniform sampler2D gusts; uniform ivec2 uAnchor; uniform vec4 uGust; uniform vec4 uWind; // (x, y, -, the clock mod 512)
      vec3 treeWind(vec3 p, float h, float s) {
         float U = length(uWind.xy); if (U < 0.01 || s <= 0.0) return vec3(0.0);
         vec2 g = vec2(ivec2(uAnchor.x - uAnchor.y, uAnchor.x + uAnchor.y) & 255) + vec2(p.x - p.y, p.x + p.y);
         s *= (0.35 + 1.3 * textureLod(gusts, (g * 0.125 + uGust.xy + 0.5) / 32.0, 0.0).r) * (0.35 + 0.75 * clamp(h / 2.2, 0.0, 1.0));
         vec2 q = g * 0.9;
         float n = textureLod(gusts, (q + uWind.w * vec2(1.3, -0.7)) / 32.0, 0.0).r - 0.5, m = textureLod(gusts, (q + vec2(11.3, 7.7) + h - uWind.w * vec2(0.9, 1.1)) / 32.0, 0.0).r - 0.5;
         return vec3(uWind.xy + vec2(-uWind.y, uWind.x) * n * 0.6, U * m * 0.35) * s;
      }
      """;

   static final String VERTEX = """
      layout(location = 0) in vec4 aPos;    // the place in the tree / its size, w: < 0 wood, else the leaf's rank 0..1 (the season shows those under its share)
      layout(location = 1) in vec4 aNor;    // normal, w: 0 where a leaf is held .. 1 its tip
      layout(location = 2) in vec2 aUv;    // x 2048
      layout(location = 3) in vec4 aAux;    // open sky, phase, 1 a flower's card (a bush in bloom shows those), the spray's length / 2 squares
      layout(location = 4) in vec4 iPlace;  // x, y, z of the foot, turn
      layout(location = 5) in vec4 iLight;  // the square's light, alpha
      layout(location = 6) in vec4 iBend;   // how far the top is out of place (x, y), how much of the wind gets here, up to this height the wood keeps its full alpha (a tree whose crown is faded out)
      layout(location = 7) in vec4 iLeaf;   // the season's colour, the share of the leaves that is on
      layout(location = 8) in vec4 iState;  // water on it 0..1, snow 0..1, the highlight's share, how hard something shakes it (as a wind of that speed)
      uniform vec4 uTree;                   // the tree's size (aPos' unit), its height, its crown's reach, the px of the screen a square of height takes
      uniform vec4 uView;                   // clip = (x - y, (x + y) / 2 - z x 1.2247) x uView.xy + uView.zw
      uniform vec4 uDepth;                  // depth of the origin, per square of x + y, per square of height, -
      uniform ivec4 uLayers;                // bark, spray, flower, whether it blooms
      uniform vec3 uFlower;                 // the flowers' colour
      #ifdef CROP
      uniform vec4 uBloom;                  // the petals' colour, whether it blooms
      uniform vec3 uHeart;
      #endif
      out vec3 vUv; out vec3 vNor; out vec4 vCol; out vec4 vAux; out vec4 vTint;
      #ifdef TORCH
      uniform vec4 uLight; out vec3 vAt; // the torch, one over how far its map reaches; the place seen from it
      layout(location = 9) in vec4 iSun; // x, y: the quarter of the map this copy of the plant is drawn in; z: the share of its leaves that casts
      uniform vec4 uCone; out float gl_ClipDistance[2]; // the beam on the ground: its direction, cos and sin of half its angle; sin 0: all round
      """ + "#define CONE_MARGIN " + TorchShadowMap.BEAM_MARGIN + "\n" + TorchShadowMap.projGlsl(0).replace("uniform vec4 uView;\n", "") + """

      #endif
      #ifdef SHADOW
      layout(location = 9) in vec4 iSun; uniform vec4 uSun; out float vShade; // (how far a shadow falls for each square of height, the sun's share of the light)
      #endif
      #ifdef BLOOD
      uniform usampler2D plTab; flat out int vSlot; out vec3 vMap;  // its map of the liquid (LiquidPlantsGlsl), where this is on it; in front of its middle or behind
      """ + LiquidPlantsGlsl.PLACE + """
      #endif
      """ + PlantLight.VERTEX + """
      vec2 turn(vec2 p, float a) { float c = cos(a), s = sin(a); return vec2(c * p.x - s * p.y, s * p.x + c * p.y); }
      void main() {
         bool wood = aPos.w < 0.0;
         vec3 p = aPos.xyz * uTree.x, n = aNor.xyz; p.xy = turn(p.xy, iPlace.w); n.xy = turn(n.xy, iPlace.w);
         float H = uTree.y, z = max(p.z, 0.0), hh = clamp(z / H, 0.0, 1.1), t = uWind.w, len = aAux.w * 2.0;
         // boughs: they give way downwind, the further out the more, and swing at their own pace; heavy with rain or snow they swing slower
         float out_ = clamp(length(p.xy) / max(uTree.z, 0.05), 0.0, 1.3), heavy = 1.0 + 0.4 * iState.x + 0.3 * iState.y;
         vec3 w = treeWind(iPlace.xyz + p, z, iBend.z), d = vec3(0.0);
         float sp = length(w), shake = min(sp + iState.w, 9.0), give = out_ * sqrt(out_) * (0.3 + 0.7 * hh) * sqrt(H);
         float ph = dot(iPlace.xy + p.xy, vec2(0.9, 1.3)) + p.z * 0.7, f = 6.2832 * 3.0 / sqrt(max(H, 0.6)) / heavy;
         d = w * sp * 0.0032 * give + vec3(sin(f * t + ph), sin(f * 1.17 * t + ph * 1.3), 0.7 * sin(f * 1.31 * t + ph * 0.8)) * shake * 0.0040 * give;
         d.z -= (0.03 * iState.x + 0.018 * iState.y) * give;  // the water's and the snow's weight on them
         if (!wood) {
            float a = aAux.y * 6.2832, q = 6.2832 * (0.7 + 0.6 * aAux.y) / heavy;  // a spray on its twig (unhurried: at 2 to 4 a second it read as violent)
            d += (n * sin(q * t + a) + 0.7 * vec3(-n.y, n.x, 0.6) * sin(q * 1.37 * t + a * 2.0)) * aNor.w * len * min(0.15, shake * 0.018) / heavy;
            d += w * aNor.w * len * 0.02;
         }
         vec3 r = p + d;
         // the stem: a beam held at the foot; what goes sideways is missing in height
         float b = hh * hh * (6.0 - 4.0 * hh + hh * hh) / 3.0; vec2 B = iBend.xy * b; r.xy += B; r.z -= dot(B, B) / max(2.0 * z, 0.2) * 1.2;
         vec3 g = iPlace.xyz + r;
         #ifdef SHADOW
         // laid on the ground along the sun: as dark as the ground is there without the sun, against what it is there with it
         g = vec3(g.xy - uSun.xy * (g.z - iPlace.z), iPlace.z); vShade = iSun.w < 0.0 || iSun.x < 0.01 ? 0.0 : clamp(1.0 - (1.0 - uSun.w) / iSun.x, 0.0, 1.0) * iLight.a;
         #endif
         #ifdef TORCH
         vAt = g - uLight.xyz;
         if (!wood && aAux.y > iSun.z) { vAt = vec3(0.0); gl_ClipDistance[0] = gl_ClipDistance[1] = -1.0; gl_Position = vec4(2.0, 2.0, 2.0, 1.0); return; }
         // what is beside the beam shades nothing that is lit (a crown overhead covers half the map)
         float in_ = dot(vAt.xy, uCone.xy) * uCone.w + CONE_MARGIN, side_ = (vAt.y * uCone.x - vAt.x * uCone.y) * uCone.z;
         gl_ClipDistance[0] = in_ - side_; gl_ClipDistance[1] = in_ + side_;
         vec3 at_; vec4 no_; smProj(vAt, 0, at_, no_);
         // above the torch the map is folded: kept in its plant's quarter, what is over the fold falls outside the map instead of tearing a triangle across all of it
         if (vAt.z > 0.0) { vec2 q_ = iSun.xy * vAt.xy; q_ /= max(q_.x + q_.y + vAt.z, 1e-3); at_.xy = (1.0 - q_.yx) * iSun.xy; }
         gl_Position = vec4(at_.xy, at_.z * uLight.w * 2.0 - 1.0, 1.0);
         #else
         gl_Position = vec4((g.x - g.y) * uView.x + uView.z, ((g.x + g.y) * 0.5 - g.z * 1.2247449) * uView.y + uView.w, 0.0, 1.0);
         float depth = uDepth.x + (g.x + g.y) * uDepth.y + g.z * uDepth.z;
         gl_Position.z = clamp(depth, 0.0, 1.0) * 2.0 - 1.0;
         #endif
         // a leaf that is not on: nowhere
         #ifdef CROP
         bool flower = false;
         if (aPos.w > 0.0 && uBloom.w == 0.0) gl_Position = vec4(2.0, 2.0, 2.0, 1.0); // (0.25 a bloom's stalk, 0.5 its heart, 1 its petals)
         #else
         bool flower = aAux.z > 0.5;
         #endif
         if (!wood && (flower ? uLayers.w == 0 : aPos.w > iLeaf.w)) gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
         vUv = vec3(aUv / 2048.0, float(wood ? uLayers.x : flower ? uLayers.z : uLayers.y)); vNor = n; vCol = iLight;
         #ifdef LIT
         vCol.rgb = plantLight(iLight.rgb, iPlace.xyz, p, g, H, uTree.z);
         #endif
         if (wood && aPos.z * uTree.x < iBend.w) vCol.a = 1.0; vTint = vec4(wood ? vec3(-1.0) : flower ? uFlower : iLeaf.rgb, iState.z);
         #ifdef CROP
         if (uLayers.x == 1) { int c = int(aUv.x); vec3 q = vec3(c >> 7, c & 127, int(aUv.y)) / 127.0; vTint.rgb = q * q * 2.0 * mix(vec3(1.0), iLeaf.rgb, aAux.z); } // a crop of a plot: the colours are the vertices', the plant's health tints them
         else
         vTint.rgb = aPos.w > 0.75 ? uBloom.rgb : aPos.w > 0.4 ? uHeart : mix(uFlower, iLeaf.rgb, aAux.z); // stalks to blades and ears; blooms
         #endif
         vAux = vec4(aAux.x, iState.y, iState.x, fract(aAux.y * 7.3));
         #ifdef BLOOD
         // looked up where this stands at rest: the blood goes with its leaf
         vSlot = -1; vMap = vec3(0.0);
         if (abs(iPlace.z) < 0.1) {
            ivec2 c = ivec2(floor(iPlace.xy)), a = c + uAnchor; uint e = texelFetch(plTab, a & 63, 0).r;
            if (e != 0xffffffffu && (e & 0x10000u) != 0u) {
               int s = int(e & 0xffffu) - 1;
               if (texelFetch(plTab, ivec2((s & 15) * 4, 64 + (s >> 4)), 0).r == (uint(a.x) & 0xffffu | uint(a.y) << 16)) {
                  vec3 q = vec3(iPlace.xy - vec2(c) - 0.5 + p.xy, p.z); vSlot = s; vMap = vec3(plMapAt(q, 1.0 + 0.5 * float(e >> 17 & 3u)) / vec2(64.0, 128.0), q.x + q.y);
               }
            }
         }
         #endif
      }
      """;

   /** What of the liquid lies on it: c, the surface as it is lit without; n its normal, key the light on it, share how much of what came here this leaf took. */
   static final String BLOOD = """
      #ifdef BLOOD
      uniform sampler2DArray plMap; flat in int vSlot; in vec3 vMap;
      vec3 bloody(vec3 c, vec3 n, float key, float share, bool wood) {
         if (vSlot < 0 || any(lessThan(vMap.xy, vec2(0.0))) || any(greaterThan(vMap.xy, vec2(1.0)))) return c;
         vec4 m = textureLod(plMap, vec3(vMap.xy, float(vSlot)), 0.0); vec2 b = (vMap.z >= 0.0 ? m.xy : m.zw) * share; if (b.x + b.y < 0.008) return c;
         // spots where there is little, all of it where there is much: the map's cells are 3 to 6 cm wide; on bark thin streaks
         vec2 q = vMap.xy * (wood ? vec2(420.0, 90.0) : vec2(110.0, 220.0)), i = floor(q), f = q - i; f = f * f * (3.0 - 2.0 * f);
         vec4 h = fract(sin(vec4(dot(i, vec2(12.99, 78.23)), dot(i + vec2(1.0, 0.0), vec2(12.99, 78.23)), dot(i + vec2(0.0, 1.0), vec2(12.99, 78.23)), dot(i + 1.0, vec2(12.99, 78.23)))) * 437.585);
         float g = mix(mix(h.x, h.y, f.x), mix(h.z, h.w, f.x), f.y); float hold = g * (wood ? 0.45 : 0.30); b *= smoothstep(hold, hold + 0.06, b.x + b.y) * (0.6 + 0.8 * (1.0 - g));
         vec3 Tl = exp(-b.x * vec3(2.2, 9.0, 9.5)), Ts = exp(-b.y * vec3(3.0, 7.5, 8.2)), cL = vec3(0.150, 0.006, 0.006) * (0.45 + 0.6 * exp(-b.x * 0.6)), cS = vec3(0.085, 0.018, 0.012);
         float hl = pow(max(dot(n, normalize(normalize(vec3(-0.35, 0.25, 0.9)) + vec3(0.6123724, 0.6123724, 0.5))), 0.0), 40.0);
         return c * Tl * Ts + (0.6 + 0.6 * key) * (cL * (1.0 - Tl.g) + cS * (1.0 - Ts.g) * Tl) + vec3(0.12) * hl * (1.0 - Tl.g);
      }
      #endif
      """;

   static final String FRAGMENT = BLOOD + PlantLight.FRAGMENT + """
      uniform sampler2DArray uArt; uniform vec3 uBark; uniform vec4 uKey; uniform vec4 uTone; // the light's direction and strength; ambient, open sky's share, a leaf's spread of brightness, cut
      uniform vec3 uFlat;                   // the highlight's colour
      uniform vec4 uTree;                   // w: 1 a bush (its thin twigs hold snow on their sides too)
      in vec3 vUv; in vec3 vNor; in vec4 vCol; in vec4 vAux; in vec4 vTint; out vec4 oCol;
      void main() {
         bool wood = vTint.r < 0.0; vec4 t = texture(uArt, vUv);
         if (!wood && t.a < uTone.w) discard;
         vec3 n = normalize(vNor); if (!wood && !gl_FrontFacing) n = mix(n, -n, 0.25);
         #if defined(LIT) && defined(RELIEF)
         n = plantRelief(n, t.g * (wood ? 0.05 : 0.02));
         #endif
         float key = max(0.0, dot(n, uKey.xyz) * 0.7 + 0.3), sky = mix(1.0 - uTone.y, 1.0, vAux.x);
         #ifdef LIT
         key = plantKey(n, key);
         #endif
         float lit = (uTone.x + uKey.w * key) * sky * (wood ? 1.0 : 1.0 + (vAux.w - 0.5) * uTone.z);
         #ifdef LIT
         if (!wood) lit *= 1.0 + 0.1 * uTree.w;           // (in the world's light a bush has its light and its dark side like everything else)
         #else
         if (!wood) lit = mix(lit, 0.8, 0.4 * uTree.w);   // (a bush's leaves are painted flatter than a crown's)
         #endif
         vec3 c = (wood ? uBark : vTint.rgb) * t.rgb * 2.0 * lit;
         c *= 1.0 - 0.28 * vAux.z;           // wet bark and leaves are darker
         #ifdef BLOOD
         c = bloody(c, n, key, wood ? 0.3 + 1.6 * t.g : (0.35 + 1.3 * vAux.w) * (0.5 + t.g), wood);
         #endif
         // snow lies on what faces up: along the top of the wood, on the outer half of a spray, in patches
         float snow = vAux.y * (wood ? smoothstep(0.3 - 0.2 * uTree.w, 0.65 - 0.12 * uTree.w, n.z + (t.g - 0.5) * 0.4) : smoothstep(0.62, 0.8, vUv.y * 0.8 + (vAux.w - 0.5) * 0.9 + (t.g - 0.5) * 0.5) * smoothstep(-0.1, 0.3, n.z) * smoothstep(0.1, 0.3, vAux.x));
         c = mix(c, vec3(0.86, 0.89, 0.93) * (0.75 + 0.3 * key), snow);
         vec3 light = vCol.rgb;
         #ifdef LIT
         light = plantSum(light, n, uTone.x + uKey.w * key, wood);
         #endif
         oCol = vec4(mix(c * light, uFlat, vTint.a), vCol.a);
         #if defined(LIT) && defined(VIEW)
         oCol.rgb = VIEW == 1 ? n * 0.5 + 0.5 : VIEW == 2 ? vec3(key) : VIEW == 3 ? vec3(sky) : VIEW == 4 ? vec3(vDyn.w * 0.5) : VIEW == 8 ? vec3(uSunKey.w) : VIEW == 9 ? vec3(vIn) : VIEW == 10 ? vCol.rgb / max(vDyn.w, 0.01) * 0.5 : VIEW == 11 ? vDyn.rgb * 0.5 : VIEW == 5 ? light / max(vDyn.w, 0.01) : VIEW == 6 ? vec3(lit * vDyn.w) : (wood ? uBark : vTint.rgb) * t.rgb * 2.0;
         #endif
      }
      """;

   /** The crops (CROP in front of the vertex text): solid blades and stalks, no pictures, nothing cut out of them, so what is hidden costs nothing. */
   static final String CROP_FRAGMENT = BLOOD + PlantLight.FRAGMENT + """
      uniform vec4 uKey; uniform vec4 uTone; uniform vec3 uFlat;
      in vec3 vUv; in vec3 vNor; in vec4 vCol; in vec4 vAux; in vec4 vTint; out vec4 oCol;
      void main() {
         vec3 n = normalize(vNor); if (!gl_FrontFacing) n = mix(n, -n, 0.25);
         float key = max(0.0, dot(n, uKey.xyz) * 0.7 + 0.3);
         #ifdef LIT
         key = plantKey(n, key);
         #endif
         vec3 c = vTint.rgb * (uTone.x + uKey.w * key) * vAux.x * (1.0 + (vAux.w - 0.5) * 0.35) * (1.0 - 0.28 * vAux.z);
         #ifdef BLOOD
         c = bloody(c, n, key, 0.45 + 1.1 * vAux.w, false);
         #endif
         float much = max(vAux.y - 1.0, 0.0);   // 2: a fern or a hedge, it lies full of it
         float snow = 0.8 * min(vAux.y, 1.0) * smoothstep(0.62, 0.86, n.z + (vAux.w - 0.7) * 0.5 + much * 0.24) * smoothstep(0.4, 0.8, vAux.x + much * 0.25);
         c = mix(c, vec3(0.86, 0.89, 0.93) * (0.75 + 0.3 * key), snow);
         vec3 light = vCol.rgb;
         #ifdef LIT
         light = plantSum(light, n, uTone.x + uKey.w * key, false);
         #endif
         oCol = vec4(mix(c * light, uFlat, vTint.a), vCol.a);
         #if defined(LIT) && defined(VIEW)
         oCol.rgb = VIEW == 1 ? n * 0.5 + 0.5 : VIEW == 2 ? vec3(key) : VIEW == 3 ? vec3(vAux.x) : VIEW == 4 ? vec3(vDyn.w * 0.5) : VIEW == 8 ? vec3(uSunKey.w) : VIEW == 9 ? vec3(vIn) : VIEW == 10 ? vCol.rgb / max(vDyn.w, 0.01) * 0.5 : VIEW == 11 ? vDyn.rgb * 0.5 : VIEW == 5 ? light / max(vDyn.w, 0.01) : VIEW == 6 ? vec3((uTone.x + uKey.w * key) * vAux.x * vDyn.w) : vTint.rgb;
         #endif
      }
      """;

   /**
    * An outline (pzopt.RealTrees' array of them): the model as the camera always sees it, drawn once, on a strip that bends as its stem does. One layer of
    * pixels in place of all the leaves: for the trees out of sight (black) and what is left of a tree in the see-through round (a twentieth of its colour).
    */
   static final String OUTLINE_VERTEX = """
      layout(location = 4) in vec4 iPlace;  // x, y, z of the foot, layer
      layout(location = 5) in vec4 iLight;  // the colour, alpha
      layout(location = 6) in vec4 iBend;   // as above
      layout(location = 7) in vec4 iBox;    // half its width (x - y), the top and the bottom of the picture ((x + y) / 2 - z x 1.2247), -
      layout(location = 8) in vec4 iState;  // height, -, -, the wind that shakes it
      uniform vec4 uView; uniform vec4 uDepth; uniform vec4 uWind;
      out vec3 vUv; out vec4 vCol; out vec4 vWave;
      void main() {
         float u = float(gl_VertexID & 1), v = float(gl_VertexID >> 1) / 8.0, H = iState.x;
         float y = mix(iBox.z, iBox.y, v), z = max(-y / 1.2247449, 0.0), hh = clamp(z / H, 0.0, 1.1), b = hh * hh * (6.0 - 4.0 * hh + hh * hh) / 3.0;
         vec2 B = iBend.xy * b, c = iPlace.xy + B; float down = dot(B, B) / max(2.0 * z, 0.2) * 1.2, g = iPlace.z + z - down;
         gl_Position = vec4((c.x - c.y + (u * 2.0 - 1.0) * iBox.x) * uView.x + uView.z, ((c.x + c.y) * 0.5 - iPlace.z * 1.2247449 + y + down * 1.2247449) * uView.y + uView.w, 0.0, 1.0);
         gl_Position.z = clamp(uDepth.x + (c.x + c.y) * uDepth.y + g * uDepth.z, 0.0, 1.0) * 2.0 - 1.0;
         float sp = min(length(uWind.xy) * iBend.z + iState.w, 9.0), f = 6.2832 * 3.0 / sqrt(max(H, 0.6)), ph = dot(iPlace.xy, vec2(0.9, 1.3));
         vUv = vec3(u, v, iPlace.w); vCol = iLight; vWave = vec4(sp * 0.0011 * hh, f * uWind.w + ph, 1.17 * f * uWind.w + ph * 1.3, 0.0);
      }
      """;

   static final String OUTLINE_FRAGMENT = """
      uniform sampler2DArray uArt; in vec3 vUv; in vec4 vCol; in vec4 vWave; out vec4 oCol;
      void main() {
         float side = abs(vUv.x - 0.5) * 2.0;   // (its boughs swing: the picture shifts, the more the farther from the stem)
         vec2 uv = vUv.xy + vec2(sin(vWave.y + vUv.y * 17.0 + vUv.x * 5.0), sin(vWave.z + vUv.x * 13.0)) * vWave.x * side;
         if (texture(uArt, vec3(uv, vUv.z)).r < 0.5) discard;
         oCol = vCol;
      }
      """;

   /** SHADOW: the low plants' shadows on the ground, into a small picture (pzopt.PlantAo.shades); not on what stands higher or lower than their foot. */
   static final String SHADOW_FRAGMENT = """
      uniform sampler2DArray uArt; uniform sampler2D Before; uniform vec4 uTone; uniform ivec4 uLayers; uniform float units;
      in vec3 vUv; in vec4 vTint; in float vShade; out float shade;
      void main() {
         if (vShade < 0.004) discard;
         #ifndef CROP
         if (vTint.r >= 0.0 && texture(uArt, vUv).a < uTone.w) discard;
         #endif
         shade = vShade * 0.9 * (1.0 - smoothstep(0.2, 0.5, abs(texelFetch(Before, ivec2(gl_FragCoord.xy), 0).r - gl_FragCoord.z) * units));
      }
      """;

   /** TORCH: into the torch's shadow map. A triangle over the octahedron's fold is torn across the whole map: only what lies where it belongs is kept. */
   static final String TORCH_FRAGMENT = """
      uniform sampler2DArray uArt; uniform vec4 uTone; uniform ivec4 uLayers; uniform float size;
      in vec3 vUv; in vec4 vTint; in vec3 vAt; out vec4 alphaOut; // (AMD's Windows driver crashes without a colour output 0)
      void main() {
         if (dot(vAt, vAt) < 0.2) discard;                     // (whoever stands in a bush holds the torch out of it)
         vec3 w = vec3(vAt.xy, -vAt.z) / max(abs(vAt.x) + abs(vAt.y) + abs(vAt.z), 1e-6); vec2 p = w.xy;
         if (w.z < 0.0) p = (1.0 - abs(p.yx)) * vec2(p.x >= 0.0 ? 1.0 : -1.0, p.y >= 0.0 ? 1.0 : -1.0);
         if (any(greaterThan(abs(p - (gl_FragCoord.xy / size * 2.0 - 1.0)), vec2(0.03)))) discard;
         #ifndef CROP
         if (vTint.r >= 0.0 && texture(uArt, vUv).a < uTone.w) discard;
         #endif
         alphaOut = vec4(1.0);
      }
      """;
}
