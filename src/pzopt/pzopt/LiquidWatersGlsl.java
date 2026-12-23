package pzopt;

/**
 * Rivers, ponds and pools in the ground water's field (pzopt.LiquidGroundGlsl): their squares are cells with a deep bed and a
 * level of their own, so whatever acts on a puddle (feet, cars, wind, blood, rain running off the bank) acts on them. Here: which
 * places are water, what carries the blood in it (the rivers' current, the wind on still water, stirring), the surface for
 * the picture, and what the game's water shader gets to show it. Drawn by the game's own water pass (LiquidWaters.patchText).
 */
final class LiquidWatersGlsl {
   private LiquidWatersGlsl() {
   }

   /** The water stands this much below the lowest ground (mm): the street runs into it, it does not run onto the street. */
   static final float LEVEL_MM = -6F;
   /** How deep the field takes it to be (mm): waves of its scale run at sqrt(g h), about a metre a second. */
   static final float DEEP_MM = 120F;
   /** Every river's current (squares a second, world x, y): south. The one place that says so; the picture follows (LiquidWaters.flow). */
   static final float CURRENT_X = 0F, CURRENT_Y = 0.5F;
   /** How much of the blood that falls in shows, against the film's measure: a puddle takes the wound's own amount too (Liquid.ink). */
   static final float TAKES = 4F;

   /** A square's code: corners that are water (a bank), what it is. */
   static final int WATER = 16, SHORE = 32, RIVER = 64, ROOM = 128;
   static final int SPLASH = 4096 * 2; // the squares' words (code, blood it came with), then two numbers a texel: blood and water that fell in

   /** Which places are water. binding: where the buffer is; write: the pass puts blood in or takes it out. */
   static String waters(int binding, boolean write) {
      return "layout(std430, binding = " + binding + ") " + (write ? "" : "readonly ") + "buffer BW { uint WA[]; };\n" + "const float WLEVEL = " + LEVEL_MM + ", WDEEP = " + DEEP_MM + "; const vec2 WCURRENT = vec2(" + CURRENT_X + ", "
         + CURRENT_Y + ");\n" + """
         uint waterCode(ivec2 a) { return WA[((a.x & 63) | (a.y & 63) << 6) * 2]; }
         // how deep the bed lies under the water's level at a place of a square (mm); 0: land. A bank falls from its dry corners to the wet ones
         float dugAt(uint c, vec2 f) {
            if ((c & 48u) == 0u) return 0.0; if ((c & 16u) != 0u) return WDEEP;
            vec4 k = vec4(c & 1u, c >> 1 & 1u, c >> 2 & 1u, c >> 3 & 1u); float w = mix(mix(k.x, k.w, f.x), mix(k.y, k.z, f.x), f.y); return max(w - 0.25, 0.0) / 0.75 * WDEEP;
         }
         """ + (write ? """
         // liquid that falls in: mm a texel of the field
         void intoWater(ivec2 a, vec2 f, float bloodMm, float waterMm) {
            ivec2 t = (a & 63) * 8 + clamp(ivec2(f * 8.0), ivec2(0), ivec2(7)); int i = 8192 + (t.x | t.y << 9) * 2;
            if (bloodMm > 0.0) atomicAdd(WA[i], uint(min(bloodMm, 60.0) * 65536.0)); if (waterMm > 0.0) atomicAdd(WA[i + 1], uint(min(waterMm, 60.0) * 65536.0));
         }
         """ : "");
   }

   /** The ground's step: what fell in since the last one, and what the water carries through a side of a texel. */
   static final String CARRY = "#define TAKES " + TAKES + "\n" + """
      float waterBlood(ivec2 a) { return uintBitsToFloat(WA[((a.x & 63) | (a.y & 63) << 6) * 2 + 1]); }
      // to a value a half float holds, up or down by chance (a plain store cuts: some per cent a second)
      float halfFloat(float v, float r) { if (v < 1e-4) return v; float u = exp2(floor(log2(v)) - 10.0); return floor(v / u + r * 0.998) * u; }
      vec2 fellIn(ivec2 t) {
         int i = 8192 + (t.x | t.y << 9) * 2; uint b = WA[i], w = WA[i + 1]; if ((b | w) == 0u) return vec2(0.0);
         WA[i] = 0u; WA[i + 1] = 0u; return vec2(b, w) / 65536.0 * vec2(TAKES, 3.0);  // (the waves of what falls in are drawn larger than they are)
      }
      // slow eddies: what leaves through each side (squares a second), as much as comes in through the others; p: the texel's corner
      float whirl(vec2 p, float t) { return gn(p * 1.1 + vec2(t * 0.05, -t * 0.03)) + 0.4 * gn(p * 2.7 + vec2(-t * 0.09, t * 0.07) + 31.0); }
      bool wet(ivec2 a) { return (waterCode(a) & 48u) != 0u; }
      // none along a bank: they turn round before it, or the blood would gather there
      float whirlAt(ivec2 a, ivec2 i, vec2 off, float t) {
         ivec2 n = ivec2(i.x == 0 ? -1 : i.x == 8 ? 1 : 0, i.y == 0 ? -1 : i.y == 8 ? 1 : 0);
         if (n.x != 0 && !wet(a + ivec2(n.x, 0)) || n.y != 0 && !wet(a + ivec2(0, n.y)) || n.x != 0 && n.y != 0 && !wet(a + n)) return 0.0;
         return whirl(vec2(a & 1023) + vec2(i) * 0.125 - off, t);
      }
      vec4 eddies(ivec2 s, ivec2 i, float t, uint me) {
         bool river = (me & 64u) != 0u; float k = (river ? 0.055 : (me & 128u) != 0u ? 0.024 : 0.028 + 0.006 * length(uWind.xy)) * 8.0; vec2 off = river ? WCURRENT * mod(t, 512.0) : vec2(0.0);
         float a = whirlAt(s, i, off, t), b = whirlAt(s, i + ivec2(1, 0), off, t), c = whirlAt(s, i + ivec2(0, 1), off, t), e = whirlAt(s, i + 1, off, t); return vec4(a - c, e - b, b - a, c - e) * k;
      }
      // blood (mm) that comes through side k less what goes: a river's current takes it along and lets it out at the bank or the map's edge;
      // still water keeps all of it, slow eddies stir it (more in the wind) and it spreads. both: the other side is water too
      float carry(int k, bool both, uint me, float c, float cn, float ha, float hn, float eddy, float dt) {
         float m = min(ha, hn), turn = both ? -(eddy > 0.0 ? eddy * c : eddy * cn) * 8.0 * dt * m : 0.0;
         if ((me & 64u) != 0u) { float in_ = (k & 1) == 1 ? -WCURRENT[k >> 1] : WCURRENT[k >> 1]; return max(in_, 0.0) * dt * 8.0 * ((both ? cn : 0.0) - c) * ha + (both ? 0.012 * dt * 64.0 * (cn - c) * m : 0.0) + turn; }
         return both ? 0.006 * 64.0 * (cn - c) * dt * m + turn : 0.0;
      }
      """;

   /** After LiquidGroundGlsl.BEDS: the bed under the water. */
   static final String BED = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in; layout(rg32f, binding = 0) writeonly uniform image2D bd;
      """ + waters(11, false) + """
      void main() { ivec2 t = ivec2(gl_GlobalInvocationID.xy); float d = dugAt(waterCode(t / 8), (vec2(t % 8) + 0.5) / 8.0); if (d > 0.0) imageStore(bd, t, vec4(WLEVEL - d)); }
      """;

   /** What the picture reads: the surface's slopes (along x, y), the blood in it (mm), its height (mm); a texel of land beside the water as the water. */
   static final String SURFACE = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(binding = 0) uniform sampler2D st; layout(binding = 2) uniform sampler2D bd; layout(rgba16f, binding = 0) writeonly uniform image2D o;
      """ + waters(11, false) + """
      vec4 at(ivec2 t) { t &= 511; float b = texelFetch(bd, t, 0).y; vec4 s = texelFetch(st, t, 0); return b < -0.5 ? vec4(s.xy, 0.0, 1.0) : vec4(0.0); }
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy); ivec2 s = t / 8; bool any_ = false;
         for (int k = 0; k < 9 && !any_; k++) any_ = (waterCode(s + ivec2(k % 3, k / 3) - 1) & 48u) != 0u;
         if (!any_) { imageStore(o, t, vec4(0.0)); return; }
         vec4 c = at(t);
         if (c.w < 0.5) { for (int k = 0; k < 9; k++) c += at(t + ivec2(k % 3, k / 3) - 1); imageStore(o, t, c.w > 0.0 ? vec4(0.0, 0.0, c.y / c.w, c.x / c.w) : vec4(0.0)); return; }
         vec4 w = at(t - ivec2(1, 0)), e = at(t + ivec2(1, 0)), n = at(t - ivec2(0, 1)), z = at(t + ivec2(0, 1));
         vec2 g = vec2(mix(c.x, e.x, e.w) - mix(c.x, w.x, w.w), mix(c.x, z.x, z.w) - mix(c.x, n.x, n.w)) * 0.5 / 125.0;
         imageStore(o, t, vec4(g, c.y, c.x));
      }
      """;

   /** How much blood is in each square's water (mm), for the squares to have it again when they come back. */
   static final String SUM = "#version 430\n" + """
      layout(local_size_x = 8, local_size_y = 8) in;
      layout(binding = 0) uniform sampler2D st; layout(binding = 2) uniform sampler2D bd; layout(std430, binding = 5) writeonly buffer B5 { uint OUT[]; }; uniform ivec4 uWin;
      shared uint sB, sN;
      void main() {
         ivec2 t = ivec2(gl_GlobalInvocationID.xy); if (gl_LocalInvocationIndex == 0u) { sB = 0u; sN = 0u; }
         memoryBarrierShared(); barrier();
         vec4 s = texelFetch(st, t, 0); if (texelFetch(bd, t, 0).y < -0.5) { atomicAdd(sN, 1u); atomicAdd(sB, uint(clamp(s.y, 0.0, 200.0) * 16384.0)); }
         memoryBarrierShared(); barrier();
         if (gl_LocalInvocationIndex == 0u) { ivec2 s_ = ivec2(gl_WorkGroupID.xy), a = uWin.xy + ((s_ - uWin.xy) & 63); int i = (s_.x | s_.y << 6) * 2; OUT[i] = uint(a.x & 0xffff) | uint(a.y) << 16; OUT[i + 1] = floatBitsToUint(sN == 0u ? 0.0 : float(sB) / 16384.0 / float(sN)); }
      }
      """;

   /** Into the game's water shaders (GLSL 1.20 as they are), before their functions. */
   static final String LOOK = String.join("\n",
      "uniform sampler2D pzLqSurf, pzLqRnd;",
      "uniform vec4 pzLqMap; // gl_FragCoord -> x - y, x + y (from the view's origin, on the water's level)",
      "uniform vec4 pzLqOff; // from the view's origin to the field's texture, and to the map's first square",
      "uniform vec4 pzLqP;   // the field is there, how much its slopes count, how far its height moves the shore, dev view",
      "vec4 pzLq = vec4(0.0); // slopes along x and y, blood (mm), height (mm)",
      "vec3 pzLqKeep = vec3(1.0);",
      "// the field, smooth between its texels (cubic B-spline in four linear reads)",
      "vec4 pzLqCubic(vec2 p) {",
      "   vec2 x = p * 8.0 - 0.5, i = floor(x), f = x - i, g = 1.0 - f, w0 = g * g * g / 6.0, w1 = 2.0 / 3.0 - 0.5 * f * f * (2.0 - f), w3 = f * f * f / 6.0, w2 = 1.0 - w0 - w1 - w3;",
      "   vec2 a = w0 + w1, b = w2 + w3, u = (i - 0.5 + w1 / a) / 512.0, v = (i + 1.5 + w3 / b) / 512.0;",
      "   return (texture2D(pzLqSurf, u) * a.x + texture2D(pzLqSurf, vec2(v.x, u.y)) * b.x) * a.y + (texture2D(pzLqSurf, vec2(u.x, v.y)) * a.x + texture2D(pzLqSurf, v) * b.x) * b.y;",
      "}",
      "void pzLqRead() {",
      "   if (pzLqP.x < 0.5) return;",
      "   vec2 q = gl_FragCoord.xy * pzLqMap.xz + pzLqMap.yw, p = vec2(q.x + q.y, q.y - q.x) * 0.5, r = p + pzLqOff.zw, e = min(r, 60.0 - r);",
      "   float k = clamp(min(e.x, e.y) / 3.0, 0.0, 1.0);",
      "   if (k > 0.0) pzLq = pzLqCubic(p + pzLqOff.xy) * k;",
      "   pzLq.z = max(pzLq.z, 0.0) * waterDepth * waterDepth; // (the bank's shallows hold little of it)",
      "   // as in a puddle (LiquidDrawGlsl.bloodT): thin red, deep nearly black",
      "   pzLqKeep = exp(-pzLq.z * 1.5 * vec3(1.05, 6.4, 6.9));",
      "}",
      "float pzLqDepth() { return waterDepth > 0.995 || waterDepth < 0.005 ? waterDepth : clamp(waterDepth + pzLq.w * pzLqP.z, 0.0, 1.0); }",
      "// the shader's own noise from a table (a lattice point and its three neighbours a texel): it worked out four sines for each of its 54 reads a pixel",
      "float pzLqNoise(vec2 p) {",
      "   vec2 i = floor(p), f = p - i; f = f * f * (3.0 - 2.0 * f); vec4 h = texture2D(pzLqRnd, (i + 0.5) / 256.0);",
      "   return -1.0 + 2.0 * mix(mix(h.x, h.y, f.x), mix(h.z, h.w, f.x), f.y);",
      "}",
      "") + "\n";

   private static final String[][] EDITS = {
      {"\nfragColor = vec4(0.0);", "\nfragColor = vec4(0.0); pzLqRead();"},
      {"vec3 rainWaves = getRain(uv);", "vec3 rainWaves = WParamRainIntensity > 0.0 ? getRain(uv) : vec3(0.0, 0.0, 1.0);"}, // (what it gives without rain)
      {"float level = pow(waterDepth, 2.0);\nfloat levelf =min", "float level = pow(pzLqDepth(), 2.0);\n    float levelf =min"},
      {"gm = normalize(gm);", "gm = normalize(gm - length(gm) * pzLqP.y / (1.0 + 2.0 * pzLqP.y * length(pzLq.xy)) * vec3(pzLq.x - pzLq.y, 0.0, pzLq.x + pzLq.y) * 0.7071);"},
      {"fragColor.rgb += rainWaves.z*0.01;", "fragColor.rgb += rainWaves.z*0.01; fragColor.rgb *= pow(pzLqKeep, vec3(2.2));"},
      {"vec3 texRef = mix(texRefB, texRefA, min(WReflectionParam, 1.0));", "vec3 texRef = mix(texRefB, texRefA, min(WReflectionParam, 1.0)) * mix(vec3(0.34, 0.10, 0.10), vec3(1.0), pzLqKeep.g);"},
      {"texture2D(WaterGroundTex, uv*10.0+refTexCoord*0.1)*1.3", "texture2D(WaterGroundTex, uv*10.0+refTexCoord*0.1)*vec4(1.3 * pzLqKeep, 1.3)"},
      {"fragColor *= vertColour;", "fragColor *= vertColour; fragColor.rgb += vertColour.rgb * vec3(0.23, 0.008, 0.007) * (1.0 - pzLqKeep.g);\n    if (pzLqP.w > 0.5) fragColor.rgb = vec3(pzLq.z, abs(pzLq.xy) * 5.0);"},
   };

   /** The game's water fragment shader (water.frag, water_hq.frag) with the field in it; null: it is not what it was. */
   static String patchText(String code) {
      code = code.lines().map(String::strip).collect(java.util.stream.Collectors.joining("\n", "", "\n")); // (as ShaderUnit reads it)
      int fn = code.indexOf("vec2 SphereMap("), first = code.indexOf("float hash(");
      if (!code.startsWith("#version 120") || fn < 0 || first < 0 || fn < first) {
         return null;
      }
      String head = code.substring(0, first) + LOOK, tail = code.substring(first, fn) + "#define noise(p) pzLqNoise(p)\n" + code.substring(fn);
      for (String[] e : EDITS) {
         if (!tail.contains(e[0])) {
            return null;
         }
         tail = tail.replace(e[0], e[1]);
      }
      return head + tail;
   }
}
