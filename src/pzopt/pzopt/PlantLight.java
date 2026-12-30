package pzopt;

import org.lwjgl.opengl.GL20;

/**
 * plantLight (2026-12-29): the 3D trees and plants (pzopt.RealTrees) in the light the ground and the walls are drawn with. They are drawn each frame, after the chunk
 * textures, so nothing that is baked into those or composed with them reached a model: it had one colour from head to foot, its square's.
 *
 * <ul>
 *   <li><b>pixelLight</b>: the light between the squares' centres at each vertex' own place, the torches at each leaf's own place, with the torch's shadow map, and every
 *       leaf and bough lit by which way it faces; a leaf lets some of it through.</li>
 *   <li><b>voxelLight</b>: the light volume where the plant stands (a crown keeps the game's own light, as the baked trees do), its traced torch shadows.</li>
 *   <li><b>sunShadows</b>: how much of the sun reaches the plant's foot, middle and top past houses and other trees (SunShadow.open), the clouds' shadows, the crown's shade
 *       on itself, and the light on the leaves from where the sun stands.</li>
 *   <li><b>relief</b>: the bark's and the leaves' own pictures as height (Mikkelsen 2010, from the pixel's derivatives: no further texture reads).</li>
 * </ul>
 * All of it is worked out per vertex but the facing. The occlusion is pzopt.PlantAo's.
 */
final class PlantLight {
   private PlantLight() {
   }

   private static boolean ppl() {
      return PixelLight.ACTIVE;
   }

   /** Is there any light of ours for them to take? */
   static boolean on() {
      return Config.PLANT_LIGHT && Overrides.enabled() && (ppl() || SunShadow.enabled() || Config.RELIEF);
   }

   static final String PLAIN = "#version 330\n";
   static boolean failed; // the programs with the light did not compile: without

   /** What stands before the plants' shaders now. */
   static String head() {
      return !on() || failed ? PLAIN : head(ppl(), ppl() && VoxelLight.ACTIVE, Config.RELIEF) + (Config.DEV_PLANT_LIGHT_VIEW > 0 ? "#define VIEW " + Config.DEV_PLANT_LIGHT_VIEW + "\n" : "");
   }

   static String head(boolean ppl, boolean voxel, boolean relief) {
      return (voxel ? "#version 420\n" : "#version 400\n") + "#define LIT\n" + (ppl ? "#define PPL\n" : "") + (voxel ? "#define PPL_VOXEL\n" : "") + (relief ? "#define RELIEF\n" : "");
   }

   static final String VERTEX = """
      #ifdef LIT
      layout(location = 9) in vec4 iSun;    // the light the sun's shadows leave at its foot, its middle and its top; how dense its crown is (optical depth a square)
      uniform vec4 uSun;                    // towards the sun, its share of the light
      #ifdef VIEW
      out float vIn;
      #endif
      out vec4 vDyn; out vec3 vDir;         // the carried lights' light, how much of the sun is here; where it comes from
      #ifdef PPL
      const float PPL_LEVEL = 2.4494897;
      uniform vec3 uPpl;                    // from the plants' origin to the light's, squares a side of its map (0: off)
      uniform ivec4 pplOrg; uniform int pplLn; uniform vec4 pplLa[24]; uniform vec4 pplLb[24]; uniform vec4 pplLc[24]; uniform float uNight; uniform int uShadowed; // (how much of the light is not the day's; which light the shadow map is of)
      uniform sampler2DArray pplInfo; uniform sampler2DArray pplConn;
      uniform sampler2D pplShadowMask; uniform vec4 pplSmP; uniform vec4 pplSmV; uniform vec4 pplSmO; uniform vec4 pplSmC;
      """ + (TorchShadowMap.ENABLED ? TorchShadowMap.SAMPLE_GLSL : "float pplMaskN(vec3 P, vec3 n) { return 1.0; }\n") + "\n" + VoxelLight.FRAG_GLSL + """

      // the light at g of a plant that stands at foot; L: its square's, as the game has it
      void plantLit(vec3 foot, vec3 g, inout vec3 L) {
         if (uPpl.z < 0.5 || max(L.r, max(L.g, L.b)) < 0.02) return;      // (out of the player's sight: black)
         float lz = floor(foot.z / PPL_LEVEL + 0.01); int lvl = int(lz) & pplOrg.w;
         vec3 P = vec3(g.xy + uPpl.xy, g.z / PPL_LEVEL);
         vec2 q = P.xy;                                               // (where the torch is taken out of the game's light is where it is put back in)
         vec4 cn = texelFetch(pplConn, ivec3((ivec2(floor(q)) + pplOrg.xy) & pplOrg.z, lvl), 0);
         if (cn.a <= 0.5 || mod(floor(cn.a * 255.0 + 0.5), 128.0) < 32.0) {  // a bough over a room or over a square never seen: the light of where it stands
            q = foot.xy + uPpl.xy; cn = texelFetch(pplConn, ivec3((ivec2(floor(q)) + pplOrg.xy) & pplOrg.z, lvl), 0);
         }
         vec4 B = textureLod(pplInfo, vec3((q + vec2(pplOrg.xy)) / uPpl.z, float(lvl)), 0.0);
         float V = B.a < 0.5 ? 0.0 : 1.0;
         if (B.a > 0.001 && B.a < 0.999) { B = texelFetch(pplInfo, ivec3((ivec2(floor(q)) + pplOrg.xy) & pplOrg.z, lvl), 0); V = clamp((B.a * 255.0 - 64.0) / 128.0, 0.0, 1.0); }
         L = B.rgb;
         #ifdef PPL_VOXEL
         vxlFog = float(int(cn.b * 255.0 + 0.5) & 127) / 127.0;
         if (vxlMap.w > 0.5) L = vxlPixel(vec3(q, clamp(P.z, lz, lz + 0.99)), vec3(0.0, 0.0, 1.0), lz, L);
         #endif
         vec3 from = vec3(0.0);
         for (int i = 0; i < pplLn; i++) {
            vec4 a = pplLa[i], b = pplLb[i], c = pplLc[i];
            if (floor(a.z + 0.05) != lz || c.w > 2.5) continue;
            vec3 at = vec3(a.xy, (a.z + fract(c.w) * 4.0) * PPL_LEVEL), to = at - P * vec3(1.0, 1.0, PPL_LEVEL);
            // the game's lights are flat: as on the ground up to a storey over the lamp, then the height counts too
            float up = max(abs(to.z) - 2.0, 0.0), d = length(vec3(to.xy, up)), x = clamp(1.0 - d / a.w, 0.0, 1.0);
            if (x <= 0.0) continue;
            bool car = c.w > 1.5; vec3 ld = normalize(to);
            if (c.w < 0.5) {                                             // a lamp: the game's light has it already, half of it by which way a leaf faces
               vec3 e = min(c.rgb * x, L) * 0.5 * uNight;              // (by day it adds next to nothing: what it took would be daylight)
               float w = max(e.r, max(e.g, e.b));
               L -= e; vDyn.rgb += e; from += ld * w; continue;
            }
            #ifdef PPL_VOXEL
            if (car && vxlW < 0.001) continue;
            #else
            if (car) continue;                                           // (a car's lights are in the game's light)
            #endif
            float ang = 1.0;
            if (b.z > -1.5 && d > 1e-3) {
               float c0 = car ? b.z - 0.28 : b.z + 0.025, c1 = car ? 1.0 : 0.95;
               ang = clamp((dot(-to.xy, b.xy) / d - c0) / max(c1 - c0, 0.05), 0.0, 1.0);
            }
            float T = min(1.0, (car ? 1.57 * x * sqrt(x) * (0.93 + 0.07 * x) : 1.76 * x * (0.85 + 0.15 * x)) * b.w * ang) * (car ? 1.0 : V);
            if (T < 0.004) continue;
            #ifdef PPL_VOXEL
            if (car) T *= vxlW;
            if (i == vxlTsI.x) T *= vxlTorchVis(P, ld, 0); else if (i == vxlTsI.y) T *= vxlTorchVis(P, ld, 1);
            #endif
            if (i == uShadowed) T *= pplMaskN(P + ld * vec3(0.2, 0.2, 0.2 / PPL_LEVEL), ld);  // (not by the leaves right beside it)
            vDyn.rgb = max(vDyn.rgb, c.rgb * T); from += ld * T;
         }
         if (dot(from, from) > 1e-8) vDir = normalize(from);
      }
      #endif
      // how far the light goes through the crown (an ellipsoid round 0.6 of the height) on its way to p
      float plantCrown(vec3 p, float H, float R) {
         vec3 s = 1.0 / vec3(max(R * 0.8, 0.1), max(R * 0.8, 0.1), 0.42 * H), o = (p - vec3(0.0, 0.0, 0.6 * H)) * s, r = uSun.xyz * s;
         float a = dot(r, r), b = dot(o, r), k = b * b - a * (dot(o, o) - 1.0);
         if (k <= 0.0) return 0.0;
         k = sqrt(k); return max(0.0, (k - b) / a - max(0.0, (-k - b) / a));
      }
      vec3 plantLight(vec3 L, vec3 foot, vec3 p, vec3 g, float H, float R) {
         vDyn = vec4(0.0, 0.0, 0.0, 1.0); vDir = vec3(0.0, 0.0, 1.0);
         #ifdef PPL
         plantLit(foot, g, L);
         #endif
         float h = clamp(p.z / H, 0.0, 1.0) * 2.0, v = h < 1.0 ? mix(iSun.x, iSun.y, h) : mix(iSun.y, iSun.z, h - 1.0);
         if (uSun.w > 0.0 && iSun.w > 0.0) v *= 1.0 - uSun.w * (1.0 - exp(-iSun.w * plantCrown(p, H, R)));
         vDyn.w = v;
         #ifdef VIEW
         vIn = iSun.w * 0.2;
         #endif
         return L * v;
      }
      #endif
      """;

   /** The fragments' half. plantKey: the painted light on it, from where the sun stands; plantSum: what comes off a surface that is painted for {@code key}. */
   static final String FRAGMENT = """
      #ifdef LIT
      #ifdef VIEW
      in float vIn;
      #endif
      in vec4 vDyn; in vec3 vDir; uniform float uNight; uniform vec4 uSunKey;  // towards the sun, how much of the painted light follows it
      float plantKey(vec3 n, float key) { return mix(key, max(0.0, dot(n, uSunKey.xyz) * 0.7 + 0.3), uSunKey.w * vDyn.w); }
      vec3 plantSum(vec3 L, vec3 n, float lit, bool wood) {
         if (vDyn.r + vDyn.g + vDyn.b < 0.004) return L;
         float d = dot(n, normalize(vDir)), f = wood ? 0.2 + 1.0 * max(d, 0.0) : 0.4 + 0.75 * max(d, 0.0) + 0.35 * max(-d, 0.0);  // (what a leaf lets through)
         return min(L + vDyn.rgb * f * 0.86 / max(lit, 0.35), vec3(1.0 + 0.2 * uNight));
      }
      #ifdef RELIEF
      // the surface under a pixel is known from its normal and the camera (it looks along V, R is to its right, U up): no place to hand over
      uniform float uPixel;                                    // squares a pixel
      vec3 plantRelief(vec3 n, float h) {
         const vec3 R = vec3(0.7071068, -0.7071068, 0.0), U = vec3(-0.3535534, -0.3535534, 0.8660254), V = vec3(0.6123724, 0.6123724, 0.5);
         float v = dot(n, V); if (abs(v) < 0.15) return n;
         vec3 x = R - V * (dot(n, R) / v), y = U - V * (dot(n, U) / v), r = cross(y, n), s = cross(n, x); float t = dot(x, r);
         vec3 g = (dFdx(h) * r + dFdy(h) * s) / (t * uPixel); g /= max(1.0, length(g) * 1.1);
         return normalize(n - g);
      }
      #endif
      #endif
      """;

   /** Nothing of ours on what is drawn next (the outlines' pictures). */
   static void none(int program) {
      int[] l = places(program);
      GL20.glUniform4f(l[0], 0F, 0F, 1F, 0F);
      GL20.glUniform4f(l[1], 0F, 0F, 1F, 0F);
      if (l[2] >= 0) {
         GL20.glUniform3f(l[2], 0F, 0F, 0F);
      }
   }

   /** How much room the light outdoors leaves for lamps and torches: 0 by day (it is full: they add nothing), 1 from dusk on. */
   static float night() {
      int a = PixelLight.ambientSeen();
      if (a < 0) {
         zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
         return cm == null ? 1F : Math.max(0F, Math.min(1F, (0.45F - cm.getDayLightStrength()) / 0.35F));
      }
      return Math.max(0F, Math.min(1F, (1F - Math.max(a & 0xFF, Math.max(a >> 8 & 0xFF, a >> 16 & 0xFF)) / 255F) / 0.35F));
   }

   private static int[] places(int program) {
      int[] l = PLACES.get(program);
      if (l == null) {
         l = new int[NAMES.length];
         for (int i = 0; i < l.length; i++) {
            l[i] = GL20.glGetUniformLocation(program, NAMES[i]);
         }
         PLACES.put(program, l);
      }
      return l;
   }

   private static final String[] NAMES = {"uSun", "uSunKey", "uPpl", "uShadowed", "pplOrg", "pplLn", "pplLa", "pplLb", "pplLc", "pplInfo", "pplConn", "pplShadowMask", "pplSmP", "pplSmV", "pplSmO", "pplSmC", "uPixel", "uNight"};
   private static final java.util.HashMap<Integer, int[]> PLACES = new java.util.HashMap<>();

   /** Render thread, the program in use: this frame's light. {@code ox}, {@code oy}: the square the plants' places are relative to; {@code pixel}: squares a pixel. */
   static void uniforms(int program, int ox, int oy, float pixel) {
      int[] l = places(program);
      float[] w = SunShadow.world;
      float s = SunShadow.enabled() ? SunShadow.dir[3] : 0F;
      GL20.glUniform4f(l[0], w[0], w[1], w[2], s);
      GL20.glUniform4f(l[1], w[0], w[1], w[2], Math.min(1F, s) * 0.6F);
      if (l[16] >= 0) {
         GL20.glUniform1f(l[16], pixel);
      }
      if (l[17] >= 0) {
         GL20.glUniform1f(l[17], night());
      }
      if (l[2] >= 0) {
         PixelLight.plants(program, l, ox, oy);
      }
   }
}
