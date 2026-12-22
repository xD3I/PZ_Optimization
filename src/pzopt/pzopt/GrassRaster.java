package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;

/**
 * Rendered grass, the far field drawn as geometry ({@code grassRealFar=raster}, 2026-12-21): instead of marching the blade
 * field through every floor texel of a bake ({@link GrassReal#CARPET}: ~24 lattice rows x 10 cells a texel, 4.5 ms of GPU a
 * chunk, so walking over a lawn re-baked ~126 chunks a second at 4.5 ms each), each level-0 bake draws its chunk's blades (and
 * the ones rooted up to two squares outside it whose ground footprint reaches in) back to front into a scratch
 * target; the floor variant ({@link #PATCH}) then reads the scratch at its own pixel
 * instead of marching. Same blades ({@link GrassReal#FIELD}'s grBlade / grCurve / grShade), same coverage (a 1 px box over the
 * blade's width), back to front by root x + y (a counting sort).
 *
 * <p>Per bake, on the render thread, right after the chunk's class-map upload ({@link GroundBake#bakeBegin}): one compute pass
 * over the region's lattice cells (records, sort keys, histogram), the scan, the scatter, one instanced strip per blade into
 * four targets: A = every blade (premultiplied unlit colour + coverage), B = the blades a texel that is not grass shows (no
 * partly grassy root, none rooted in the texel's own square: {@code grCarpet(p, false, ownSquare)}), and the wind attribute
 * (weight step, phase) of the frontmost blade covering at least half the pixel, for A and B. Then the floor programs get the
 * scratch's origin in the bake's pixels.
 */
public final class GrassRaster {
   private GrassRaster() {
   }

   /** Texture units of the four targets in the floor variant. Not 56-63: the ground package's 56 class map, 57 state, 58 palette
    * and GroundTilingPatch's 60-63 (sprite, art array, gauss, LUT) share a variant with these; 59, 61-63 here turned every tiled
    * floor (paths, sand, dirt) black with groundHexTiling on (2026-12-21). 64-67 are free; the raster needs GL 4.3 (192 units). */
   static final int A_UNIT = 64, B_UNIT = 65, QA_UNIT = 66, QB_UNIT = 67;
   static final int BINS = 4096;
   // squares round the chunk whose blades may reach its floors: a point (x, y, z) of a blade covers the floor texel of ground
   // point (x - z, y - z), and a tip leans at most 0.92 h: a blade rooted at rx covers ground x from rx - 1.92 h to rx + 0.92 h
   static int marginBack(float hmax) {
      return Math.max(1, (int)Math.ceil(0.92F * hmax + 0.15F));
   }

   static int marginFront(float hmax) {
      return Math.max(1, (int)Math.ceil(1.92F * hmax + 0.15F));
   }
   static final int SEGS = 4;
   static final float MIN_HALF_W = 0.45F; // px: a blade is never thinner than this on each side of its spine

   static volatile boolean failed;
   static long bakes, empty, skipped;
   static long gpuSamples;

   /** Game thread: the far field is the rasterized carpet (key, support). */
   static boolean wanted() {
      return "raster".equals(Config.GRASS_REAL_FAR) && !failed;
   }

   /** The rendered lawn draws its own edges (grassRealEdges): the floors and the ground tiling agree on it. */
   static boolean edges() {
      return Config.GRASS_REAL_EDGES && GrassReal.on() && wanted();
   }

   // ------------------------------------------------------------------------------------------------ GLSL

   /** The region's blades: one invocation a lattice cell (records relative to the chunk's first square, keys, histogram). */
   static final String GEN_MAIN = """
      layout(std430, binding = 0) buffer Cmd { uint cmd[]; }; // 0..3 the draw (count, instances, first, base), 4 the blades listed
      layout(std430, binding = 1) buffer Hist { uint hist[]; };
      layout(std430, binding = 2) writeonly buffer Keys { uint keys[]; };
      layout(std430, binding = 3) writeonly buffer Recs { vec4 recs[]; };
      uniform ivec4 uReg; // x, y: the region's first lattice cell (world), z: cells a side, w: the capacity
      uniform ivec2 uOrg; // the chunk's first square (world)
      uniform vec2 uKey;  // the sort key of a root: (x + y + uKey.x) * uKey.y (relative to the chunk's first square)
      void main() {
         int N = uReg.z;
         int i = int(gl_GlobalInvocationID.x);
         if (i >= N * N) return;
         ivec2 g = ivec2(uReg.x + i % N, uReg.y + i / N);
         ivec2 sq = ivec2(floor(vec2(g) / grField.x));
         int tone = grRoot(sq);
         int cls = int(grClassRG(sq).r * 255.0 + 0.5);
         bool masked = false;
         int et = 1;
      #if GR_EDGES == 1
         // a floor of another material: the edge field (GrassReal.EDGE) says where blades root; they are grass everywhere then,
         // over the floors beside them too (an overlay's square keeps the texel test)
         if (grEdgeCls(cls)) { masked = true; tone = 5; }
      #endif
         if (tone < 0) return;
         vec2 root; float h, hw, q, face; vec2 H;
         int bt = tone;
      #if GR_EDGES == 1
         if (masked) {
            vec2 c = (vec2(g) + 0.5) / grField.x - vec2(sq);
            float D = grEdgeD(sq, c, cls, et);
            if (D < -0.12) return;
            bt = 4 | et;
         }
      #endif
         if (!grBlade(g, bt, root, h, H, hw, q, face)) return;
      #if GR_EDGES == 1
         if (masked && grEdgeD(sq, root - vec2(sq), cls, et) <= mix(-0.05, 0.08, grH01(grSeed(g.x, g.y, 1777U)))) return;
      #endif
         vec3 p1, p2;
         grCurve(h, H, p1, p2);
         vec2 r = root - vec2(uOrg);
         // the ground points under the blade (a point (x, y, z) covers the floor texel of ground point (x - z, y - z)): the
         // curve's control hull, padded; a blade whose footprint misses the chunk's 8 x 8 squares draws nothing on its floors
         vec2 a1 = r + p1.xy - vec2(p1.z), a2 = r + p2.xy - vec2(p2.z);
         vec2 lo = min(r, min(a1, a2)) - 0.1, hi = max(r, max(a1, a2)) + 0.1;
         if (hi.x < 0.0 || hi.y < 0.0 || lo.x > 8.0 || lo.y > 8.0) return;
         uint slot = atomicAdd(cmd[4], 1u);
         if (slot >= uint(uReg.w)) return;
         float w = grSwW(g, h), ph = grPh16(g);
         recs[2u * slot] = vec4(r, h, hw);
         recs[2u * slot + 1u] = vec4(H, uintBitsToFloat(packUnorm4x8(vec4(q, face, float(bt & 3) / 3.0, ph / 15.0))), w + ((tone & 4) != 0 ? 2.0 : 0.0) + (masked ? 4.0 : 0.0));
         // the sort key: root x + y (back to front)
         uint key = uint(clamp((r.x + r.y + uKey.x) * uKey.y, 0.0, float(BINS - 1)));
         keys[slot] = key;
         atomicAdd(hist[key], 1u);
      }
      """;

   /** PASS 1: the exclusive scan of the histogram and the draw's instance count; PASS 2: the scatter of the record indices. */
   static final String SORT_MAIN = """
      layout(std430, binding = 0) buffer Cmd { uint cmd[]; };
      layout(std430, binding = 1) buffer Hist { uint hist[]; };
      layout(std430, binding = 2) readonly buffer Keys { uint keys[]; };
      layout(std430, binding = 4) writeonly buffer Order { uint order[]; };
      uniform uint uCap;
      #if PASS == 1
      layout(local_size_x = 1024) in;
      shared uint sSum[1024];
      void main() {
         uint l = gl_LocalInvocationID.x, b = l * 4u;
         uint h0 = hist[b], h1 = hist[b + 1u], h2 = hist[b + 2u], h3 = hist[b + 3u];
         sSum[l] = h0 + h1 + h2 + h3;
         barrier();
         for (uint o = 1u; o < 1024u; o <<= 1u) {
            uint v = l >= o ? sSum[l - o] : 0u;
            barrier();
            sSum[l] += v;
            barrier();
         }
         uint e = l > 0u ? sSum[l - 1u] : 0u;
         hist[b] = e; hist[b + 1u] = e + h0; hist[b + 2u] = e + h0 + h1; hist[b + 3u] = e + h0 + h1 + h2;
         if (l == 0u) cmd[1] = min(cmd[4], uCap);
      }
      #else
      layout(local_size_x = 256) in;
      void main() {
         uint i = gl_GlobalInvocationID.x;
         if (i >= min(cmd[4], uCap)) return;
         order[atomicAdd(hist[keys[i]], 1u)] = i;
      }
      #endif
      """;

   /** One strip a blade (SEGS segments, the tip a point), in the scratch's pixels. */
   static final String DRAW_VERT = """
      layout(std430, binding = 3) readonly buffer Recs { vec4 recs[]; };
      layout(std430, binding = 4) readonly buffer Order { uint order[]; };
      uniform vec4 uMap;   // scratch px of a point relative to the chunk's first square: (u * x + y, v * z + w), u = x - y, v = x + y - 2z
      uniform vec4 uScr;   // z, w: the scratch's size (px)
      uniform vec4 uShape; // x: segments, y: the least half width (px), z: the edge filter (px)
      out vec4 vF;         // t, palette q, tone, facing
      out vec2 vAA;
      flat out vec4 vB;    // the root's square (relative), 1 = a partly grassy root, the sway weight
      flat out float vPh;
      flat out vec4 vR;    // the root (relative), the half width (u), the blade's own brightness
      flat out vec2 vKM;   // the blade's lattice row k = gx + gy and column m = gx - gy (relative to the chunk's first square)
      flat out vec3 vP1, vP2; // the curve's control points (grassRealRasterExact: the fragment solves the march's crossing)
      vec2 grPx(vec3 q) { return vec2((q.x - q.y) * uMap.x + uMap.y, (q.x + q.y - 2.0 * q.z) * uMap.z + uMap.w); }
      void main() {
         uint id = order[gl_InstanceID];
         vec4 a = recs[2u * id], b = recs[2u * id + 1u];
         vec4 pk = unpackUnorm4x8(floatBitsToUint(b.z));
         int segs = int(uShape.x);
         int vid = gl_VertexID;
         // (2 segs + 2 vertices: the tip is a pair too, so the exact coverage's half-pixel fringe round the tip is drawn)
         float t = min(float(vid >> 1) / float(segs), 1.0);
         float side = (vid & 1) == 0 ? -1.0 : 1.0;
         vec3 p1, p2;
         grCurve(a.z, b.xy, p1, p2);
         float it = 1.0 - t;
         vec3 pos = vec3(a.xy, 0.0) + 2.0 * it * t * p1 + t * t * p2;
         vec3 tan3 = 2.0 * it * p1 + 2.0 * t * (p2 - p1);
         vec2 a0 = grPx(pos), a1 = grPx(pos + tan3 * 0.05);
         vec2 dir = a1 - a0; float dl = length(dir); dir = dl > 1e-5 ? dir / dl : vec2(0.0, 1.0);
         vec2 nrm = vec2(-dir.y, dir.x);
         float halfT = a.w * abs(uMap.x) * pow(it, 0.8);
         float halfW = side != 0.0 ? max(halfT, uShape.y) : halfT;
         float halfG = side != 0.0 ? halfW + uShape.z + (uShape.w > 0.5 ? 0.75 : 0.0) : 0.0; // (exact: room for the chords' error)
         vAA = vec2(side * halfG, uShape.z > 0.0 ? halfT : -1.0);
         vec2 p = a0 + nrm * side * halfG;
         gl_Position = vec4(p / uScr.zw * 2.0 - 1.0, 0.0, 1.0);
         vF = vec4(t, pk.x, pk.z * 3.0, pk.y);
         float bw = b.w >= 4.0 ? b.w - 4.0 : b.w; // (+4: a grass-edge blade, rooted where its square's grass pieces lie)
         bool partial = bw >= 2.0;
         vB = vec4(floor(a.xy), partial ? (b.w >= 4.0 ? 2.0 : 1.0) : 0.0, partial ? bw - 2.0 : bw);
         vPh = floor(pk.w * 15.0 + 0.5);
         // each blade a brightness of its own, from its root inside its square (the same in every chunk that draws the blade)
         vec2 rq = floor(fract(a.xy) * 512.0 + 0.5);
         vR = vec4(a.xy, a.w, 1.0 + GR_BLADE_VAR * (fract(sin(dot(rq, vec2(12.9898, 78.233))) * 43758.547) + fract(sin(dot(rq, vec2(39.3461, 11.135))) * 24634.633) - 1.0));
         vec2 gl = floor(a.xy * grField.x); // (a root lies inside its lattice cell: 0.1 .. 0.9 of it)
         vKM = vec2(gl.x + gl.y, gl.x - gl.y);
         vP1 = p1; vP2 = p2;
      }
      """;

   static final String DRAW_FRAG = """
      in vec4 vF;
      in vec2 vAA;
      flat in vec4 vB;
      flat in float vPh;
      flat in vec4 vR;
      flat in vec2 vKM;
      flat in vec3 vP1, vP2;
      uniform vec4 uShape;
      uniform vec4 uMap;
      uniform vec4 uInv; // the ground point (relative) of a scratch pixel: u = x * fx + y, v = z * fy + w
      layout(location = 0) out vec4 oA;
      layout(location = 1) out vec4 oB;
      layout(location = 2) out vec4 oQA;
      layout(location = 3) out vec4 oQB;
      void main() {
         float u = gl_FragCoord.x * uInv.x + uInv.y, v = gl_FragCoord.y * uInv.z + uInv.w;
         float a = 1.0, t = vF.x;
         // the march's reach (grCarpet walks rows kLo..kHi, columns mLo..mHi round the point): a blade leaning past it is not
         // drawn by the carpet either, so both bakes show the same lawn
         float G = grField.x;
         if (vKM.x > floor((v + grReach.x) * G) || vKM.x < floor((v - grReach.w) * G) - 2.0
            || vKM.y < floor((u - grReach.y) * G) - 1.0 || vKM.y > ceil((u + grReach.y) * G) + 1.0) discard;
         if (uShape.w > 0.5) {
            // the march's own crossing and coverage of this blade at the pixel's ground point (grHit): the bake equals the carpet's
            // composite blade by blade
            float z;
            if (!grHit(vR.xy, vP1, vP2, vR.z, u, v, abs(uMap.x), abs(uMap.z), t, z, a)) discard;
         } else if (vAA.y >= 0.0) {
            float x = abs(vAA.x);
            float fw = max(uShape.z, 0.25);
            a = clamp((min(x + 0.5 * fw, vAA.y) - max(x - 0.5 * fw, -vAA.y)) / fw, 0.0, 1.0);
            if (a < 0.02) discard;
         }
         vec3 c = grShade(int(vF.z + 0.5), vF.y, t, vF.w) * vR.w;
         oA = vec4(c * a, a);
         vec2 gq = floor(vec2((v + u) * 0.5, (v - u) * 0.5));
         // (B: no partly grassy root, none rooted in the texel's own square; a grass-edge blade is real grass: always, so the
         // blades of a lawn's edge pieces grow over the path or the sand next to them instead of ending on the piece's alpha)
         bool inB = vB.z < 0.5 && gq != vB.xy || vB.z > 1.5;
         oB = inB ? oA : vec4(0.0);
         float keep = a >= GR_ATTR_MIN ? 1.0 : 0.0; // (a blade tapers to under half a pixel: at 0.5 the tips, the part that moves most, left no weight and the far lawn stood still, 2026-12-22)
         vec2 qp = vec2(grSwQ(vB.w, t) / 63.0, vPh / 15.0);
         oQA = vec4(qp, 0.0, keep);
         oQB = vec4(qp, 0.0, inB ? keep : 0.0);
      }
      """;

   static String genSource() {
      return "#version 430\nlayout(local_size_x = 64) in;\n#define BINS " + BINS + "\n#define GR_EDGES " + (Config.GRASS_REAL_EDGES ? 1 : 0) + "\n" + GrassReal.CLASS_RG + GrassReal.FIELD + GrassReal.EDGE + GEN_MAIN;
   }

   static String sortSource(int pass) {
      return "#version 430\n#define PASS " + pass + "\n" + SORT_MAIN;
   }

   static String vertSource() {
      return "#version 430\n#define GR_BLADE_VAR " + (0.5F * Config.DEV_GRASS_BLADE_VAR_PCT / 100F) + "\n" + GrassReal.CLASS_RG + GrassReal.FIELD + DRAW_VERT;
   }

   static String fragSource() {
      return "#version 430\n#define GR_ATTR_MIN " + (Config.DEV_GRASS_ATTR_PCT / 100F) + "\n" + GrassReal.CLASS_RG + GrassReal.FIELD + DRAW_FRAG;
   }

   // ------------------------------------------------------------------------------------------------ the floor variant

   static final GroundBake.FloorPatch PATCH = new GroundBake.FloorPatch() {
      @Override
      public String id() {
         return "grassRaster";
      }

      @Override
      public int order() {
         return 100;
      }

      @Override
      public boolean active() {
         return GrassReal.on() && wanted() && GrassReal.Palette.tex != 0;
      }

      @Override
      public boolean wantsAttachedFlag() {
         return true;
      }

      @Override
      public String declarations() {
         return "vec2 grClassRG(ivec2 sq) { return texelFetch(pzgClassTex, ivec2(sq.x & 511, sq.y & 511), 0).rg; }\n#define GR_ATTR_MIN " + (Config.DEV_GRASS_ATTR_PCT / 100F) + "\n#define GR_FWD " + (Sway.LAWN_FORWARD ? 1 : 0) + "\n#define GR_EDGES " + (Config.GRASS_REAL_EDGES ? 1 : 0) + "\n" + GrassReal.FIELD + GrassReal.EDGE + """
            uniform vec4 grBakeDev; // x: dev view (1 = the coverage alone)
            uniform sampler2D grRastA, grRastB, grRastQA, grRastQB;
            uniform vec4 grRast; // x, y: the scratch's origin in this bake's pixels, z, w: its size (0: no blades drawn for this bake)
            vec4 grRastTexel(vec4 t) {
               int mat = pzgMaterial();
            #if GR_EDGES == 1
               // a floor of another material (path, sand, road) with the lawn's edge on it: the floor itself draws the whole edge
               // (its art, the lawn's ground where the edge field says, the blades rooted there and the ones leaning over from a
               // lawn beside it), so nothing ends on a sprite's box; the map's grass pieces draw nothing and what else lies on
               // the floor (markings, another material's piece) gives way to the grass
               if (grRast.z > 0.0 && grEdgeCls(pzgClass)) {
                  int et;
                  float D = grEdgeD(pzgSq, pzgF, pzgClass, et);
                  float g = smoothstep(-0.02, 0.05, D);
                  ivec2 ep = ivec2(gl_FragCoord.xy - grRast.xy);
                  vec4 eb = vec4(0.0); vec2 eq = vec2(0.0);
                  if (ep.x >= 0 && ep.y >= 0 && float(ep.x) < grRast.z && float(ep.y) < grRast.w) { eb = texelFetch(grRastB, ep, 0); eq = texelFetch(grRastQB, ep, 0).rg; }
                  if (grBakeDev.x == 1.0) eb = vec4(vec3(eb.a), eb.a);
            #if PZG_PIECE == 0
            #ifdef PZ_SW_TEX
                  if (grTuft.z > 0.5 && eb.a >= GR_ATTR_MIN) {
                     float eqq = floor(eq.x * 63.0 + 0.5);
                     if (eqq > 0.5) { pzSwTexQ = eqq; pzSwTexPh = eqq < 1.5 ? 0.0 : floor(eq.y * 15.0 + 0.5); }
                  }
                  if (GR_FWD == 1 && grTuft.z > 0.5 && pzSwTexQ < 0.5) { pzSwTexQ = 1.0; pzSwTexPh = g < 0.5 ? 15.0 : 0.0; } // (weight 1, phase 15: ground that is not a lawn's; a trail does not lighten it, Sway.pzSwLawn)
            #endif
                  if (t.a <= 0.0) return t;
                  vec3 ground = grBakeDev.x == 1.0 ? mix(vec3(0.3, 0.0, 0.0), vec3(0.0, 0.0, 0.3), g) : g > 0.0 ? mix(t.rgb / t.a, grGround(et, pzgW.xy), g) : t.rgb / t.a;
                  return vec4((eb.rgb + (1.0 - eb.a) * ground) * t.a, t.a);
            #elif defined(PZG_OBJECT)
                  return t; // (rails, a trailer's bed: an object on the ground, whatever the ground under it is)
            #else
                  if (t.a <= 0.0) return t;
                  vec3 pc = t.rgb / t.a;
                  if (PZG_PIECE == 1 && pc.g > pc.b * 1.08 && pc.g > pc.r * 0.85) return vec4(0.0);
                  return t * (1.0 - g) * (1.0 - eb.a);
            #endif
               }
            #endif
               if (t.a <= 0.0) return t;
               vec3 art = t.a > 0.0 ? t.rgb / t.a : vec3(0.0);
            #if PZG_PIECE == 0
               bool grass = mat == 1;
            #elif defined(PZG_OBJECT)
               bool grass = false;
            #else
               bool grass = art.g > art.b * 1.08 && art.g > art.r * 0.85 && art.g - art.b > 0.05; // (grass has colour: dark wood and rust are neutral)
            #endif
               int tone = mat == 1 ? (pzgToneAt(pzgSq) & 3) : 1;
               if (tone > 2) tone = 1;
               ivec2 sp = ivec2(gl_FragCoord.xy - grRast.xy);
               vec4 b = vec4(0.0); vec2 qq = vec2(0.0);
               if (sp.x >= 0 && sp.y >= 0 && float(sp.x) < grRast.z && float(sp.y) < grRast.w) {
                  if (grass) { b = texelFetch(grRastA, sp, 0); qq = texelFetch(grRastQA, sp, 0).rg; }
                  else { b = texelFetch(grRastB, sp, 0); qq = texelFetch(grRastQB, sp, 0).rg; }
               }
               vec3 under = grass ? grGround(tone, pzgW.xy) : art;
               if (grBakeDev.x == 1.0) { b = vec4(vec3(b.a), b.a); under = grass ? vec3(0.0, 0.0, 0.3) : vec3(0.3, 0.0, 0.0); }
               if (grBakeDev.x == 2.0 && grass) { b = vec4(0.0); under = textureLod(grPal, vec2(grH01(grSeed(int(pzgW.x * 40.0), int(pzgW.y * 40.0), 5U)), (float(tone) + 0.5) * 0.25), 0.0).rgb; }
            #ifdef PZ_SW_TEX
               // the far field's wind: the frontmost blade covering half the texel gives foliage sway's attribute
               if (grTuft.z > 0.5 && b.a >= GR_ATTR_MIN) {
                  float q = floor(qq.x * 63.0 + 0.5);
                  if (q > 0.5) { pzSwTexQ = q; pzSwTexPh = q < 1.5 ? 0.0 : floor(qq.y * 15.0 + 0.5); }
               }
               if (GR_FWD == 1 && PZG_PIECE == 0 && grTuft.z > 0.5 && grRast.z > 0.0 && pzSwTexQ < 0.5) { pzSwTexQ = 1.0; pzSwTexPh = grass ? 0.0 : 15.0; } // (the ground between the blades: the wind may blow one over it)
            #endif
               return vec4((b.rgb + (1.0 - b.a) * under) * t.a, t.a);
            }
            """;
      }

      @Override
      public String texel() {
         return "grRastTexel";
      }

      @Override
      public String[][] samplers() {
         return new String[][] {{"grPal", "" + GrassReal.PAL_UNIT}, {"grRastA", "" + A_UNIT}, {"grRastB", "" + B_UNIT}, {"grRastQA", "" + QA_UNIT},
            {"grRastQB", "" + QB_UNIT}};
      }

      @Override
      public void bakeStart(int program, FBORenderChunk rc) {
         int[] l = locs(program);
         float[] u = GrassReal.fieldUniforms;
         GL20.glUniform4f(l[0], u[0], u[1], u[2], u[3]);
         GL20.glUniform4f(l[1], u[4], u[5], u[6], u[10]);
         GL20.glUniform4f(l[2], u[7], u[8], u[9], u[12]);
         if (l[3] >= 0) {
            GL20.glUniform4f(l[3], Config.DEV_GRASS_REAL_VIEW, 0F, 0F, 0F);
         }
         GL20.glUniform4f(l[4], u[11] > 0F ? 1F : 0F, u[11], GrassReal.CARPET_SWAY ? 1F : 0F, 0F);
         if (l[5] >= 0) {
            GL20.glUniform4f(l[5], 0F, 0F, 0F, 0F); // (no blades until this bake's raster pass says where its scratch lies)
         }
         GrassReal.Palette.bind();
      }
   };

   private static final java.util.concurrent.ConcurrentHashMap<Integer, int[]> PLOCS = new java.util.concurrent.ConcurrentHashMap<>();

   // ------------------------------------------------------------------------------------------------ per bake (game thread)

   private static final java.util.ArrayDeque<Pass> FREE = new java.util.ArrayDeque<>();

   /** GroundBake.bakeBegin (game thread, a level-0 bake, after its class-map upload is queued): the raster pass in the stream. */
   static void bakeBegin(IsoChunk c) {
      if (!PATCH_ON) {
         return;
      }
      Pass p;
      synchronized (FREE) {
         p = FREE.poll();
      }
      if (p == null) {
         p = new Pass();
      }
      p.wx = c.wx;
      p.wy = c.wy;
      float hmax = GrassReal.fieldUniforms[6];
      int mb = marginBack(hmax);
      int side = 8 + mb + marginFront(hmax);
      p.roots = GroundBake.anyRoots(c.wx * 8 - mb, c.wy * 8 - mb, side);
      SpriteRenderer.instance.drawGeneric(p);
   }

   /** The patch is in the floor variant this frame (game thread). */
   static volatile boolean PATCH_ON;

   static final class Pass extends TextureDraw.GenericDrawer {
      int wx, wy;
      boolean roots;

      @Override
      public void render() {
         try {
            run(this);
         } catch (Throwable t) {
            failed = true;
            Log.warn("grass raster: the pass failed, the far field marches again (carpet): " + t);
         }
      }

      @Override
      public void postRender() {
         synchronized (FREE) {
            if (FREE.size() < 64) {
               FREE.add(this);
            }
         }
      }
   }

   // ------------------------------------------------------------------------------------------------ the pass (render thread)

   private static int genProg, scanProg, scatterProg, drawProg, vao, fbo;
   private static int[] gu, su, cu, du;
   private static final int RING = 4;
   private static final int[] cmdBuf = new int[RING], histBuf = new int[RING], keyBuf = new int[RING], recBuf = new int[RING], orderBuf = new int[RING];
   private static int ring, cap;
   private static final int[] tex = new int[4];
   private static int texW, texH;
   private static final float[] MAP = new float[4];
   private static final int[] PROGS = new int[11]; // (GroundBake.floorPrograms: 5 kinds x tile, opaque + the seam)
   private static final ByteBuffer CMD = BufferUtils.createByteBuffer(32);
   private static final int[] ZERO = {0};
   private static final FloatBuffer CLEAR = BufferUtils.createFloatBuffer(4);
   private static int logged;

   private static boolean programs() {
      if (drawProg != 0) {
         return true;
      }
      if (failed) {
         return false;
      }
      if (!GL.getCapabilities().OpenGL43) {
         failed = true;
         Log.info("grass raster: no OpenGL 4.3 (compute): the far field marches (carpet)");
         return false;
      }
      genProg = GrassTrails.Shaders.compute(genSource(), "grass raster: blades");
      scanProg = GrassTrails.Shaders.compute(sortSource(1), "grass raster: scan");
      scatterProg = GrassTrails.Shaders.compute(sortSource(2), "grass raster: scatter");
      int d = GrassTrails.Shaders.link(vertSource(), fragSource(), "grass raster: draw");
      if (genProg == 0 || scanProg == 0 || scatterProg == 0 || d == 0) {
         failed = true;
         Log.warn("grass raster: the programs failed: the far field marches (carpet)");
         return false;
      }
      gu = GrassTrails.Shaders.locations(genProg, "uReg", "uOrg", "uKey");
      su = GrassTrails.Shaders.locations(scanProg, "uCap");
      cu = GrassTrails.Shaders.locations(scatterProg, "uCap");
      du = GrassTrails.Shaders.locations(d, "uMap", "uScr", "uShape", "uInv");
      vao = GL30.glGenVertexArrays();
      fbo = GL30.glGenFramebuffers();
      drawProg = d;
      Log.info("grass raster: programs ready");
      return true;
   }

   private static void buffers(int n) {
      if (n <= cap) {
         return;
      }
      cap = n;
      for (int r = 0; r < RING; r++) {
         if (cmdBuf[r] == 0) {
            cmdBuf[r] = GL15.glGenBuffers();
            histBuf[r] = GL15.glGenBuffers();
            keyBuf[r] = GL15.glGenBuffers();
            recBuf[r] = GL15.glGenBuffers();
            orderBuf[r] = GL15.glGenBuffers();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, cmdBuf[r]);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 32L, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, histBuf[r]);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, BINS * 4L, GL15.GL_DYNAMIC_COPY);
         }
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, keyBuf[r]);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, n * 4L, GL15.GL_DYNAMIC_COPY);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, recBuf[r]);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, n * 32L, GL15.GL_DYNAMIC_COPY);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, orderBuf[r]);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, n * 4L, GL15.GL_DYNAMIC_COPY);
      }
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      Log.info("grass raster: buffers for " + n + " blades a bake");
   }

   /** The four targets at least w x h (grown, never shrunk), attached to the pass's framebuffer. */
   private static void targets(int w, int h) {
      if (w <= texW && h <= texH && tex[0] != 0) {
         return;
      }
      texW = Math.max(w, texW);
      texH = Math.max(h, texH);
      int[] fmt = {GL30.GL_RGBA16F, GL30.GL_RGBA16F, GL30.GL_RG8, GL30.GL_RG8};
      int[] units = {A_UNIT, B_UNIT, QA_UNIT, QB_UNIT};
      for (int i = 0; i < 4; i++) {
         if (tex[i] != 0) {
            GL11.glDeleteTextures(tex[i]);
         }
         tex[i] = GL11.glGenTextures();
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + units[i]);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex[i]);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL, 0);
         org.lwjgl.opengl.GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, fmt[i], texW, texH);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      for (int i = 0; i < 4; i++) {
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0 + i, GL11.GL_TEXTURE_2D, tex[i], 0);
      }
      GL20.glDrawBuffers(new int[] {GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2, GL30.GL_COLOR_ATTACHMENT3});
      int st = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
      if (st != GL30.GL_FRAMEBUFFER_COMPLETE) {
         throw new IllegalStateException("scratch framebuffer incomplete: 0x" + Integer.toHexString(st));
      }
      Log.info("grass raster: scratch " + texW + " x " + texH + " (" + (texW * texH * 20L / 1048576L) + " MB)");
   }

   /** A floor program's uniform locations, looked up once (a glGet on the render thread waits for NVIDIA's driver thread). */
   static int[] locs(int program) {
      return PLOCS.computeIfAbsent(program, p -> new int[] {GL20.glGetUniformLocation(p, "grField"), GL20.glGetUniformLocation(p, "grField2"),
         GL20.glGetUniformLocation(p, "grReach"), GL20.glGetUniformLocation(p, "grBakeDev"), GL20.glGetUniformLocation(p, "grTuft"),
         GL20.glGetUniformLocation(p, "grRast")});
   }

   private static void run(Pass p) {
      FBORenderChunk rc = FBORenderChunkManager.instance.renderThreadCurrent;
      int nProg = GroundBake.floorPrograms(PROGS);
      if (rc == null || rc.fbo == null || nProg == 0 || !GroundBake.bakeMapping(MAP)) {
         skipped++;
         return;
      }
      if (!p.roots) {
         empty++;
         return; // (bakeStart left grRast at 0: no blades, the floors show their ground)
      }
      if (!programs() || !GrassReal.Palette.bind() || !GroundBake.bindClassMap()) {
         skipped++;
         return;
      }
      int fw = rc.fbo.getWidth(), fh = rc.fbo.getHeight();
      float f = rc.w > 0 ? fw / (float)rc.w : 1F; // (farLod: a reduced texture; its pixels cover f of a nominal one)
      // the chunk's floors in the bake's pixels: u = x - y in [X0 - Y0 - 8, X0 - Y0 + 8], v = x + y in [X0 + Y0, X0 + Y0 + 16]
      int x0 = p.wx * 8, y0 = p.wy * 8;
      // the mapping relative to the chunk's first square: u_rel = u - (X0 - Y0), v_rel = v - (X0 + Y0); frag = (u - m1) / m0
      float m0 = MAP[0], m1 = MAP[1] - (x0 - y0), m2 = MAP[2], m3 = MAP[3] - (x0 + y0);
      float fxA = (-8F - m1) / m0 * f, fxB = (8F - m1) / m0 * f, fyA = (0F - m3) / m2 * f, fyB = (16F - m3) / m2 * f;
      int ox = Math.max(0, (int)Math.floor(Math.min(fxA, fxB)) - 2), oy = Math.max(0, (int)Math.floor(Math.min(fyA, fyB)) - 2);
      int ex = Math.min(fw, (int)Math.ceil(Math.max(fxA, fxB)) + 2), ey = Math.min(fh, (int)Math.ceil(Math.max(fyA, fyB)) + 2);
      int w = ex - ox, h = ey - oy;
      if (w <= 0 || h <= 0) {
         skipped++;
         return;
      }
      int G = Math.max(1, (int)GrassReal.fieldUniforms[0]);
      float hmax = GrassReal.fieldUniforms[6];
      int mb = marginBack(hmax), side = 8 + mb + marginFront(hmax);
      int N = side * G;
      int[] vp0 = null;
      if (logged < 3) {
         vp0 = new int[4];
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp0); // (dev check, the first three bakes: the viewport put back must be the bake's)
      }
      GpuSections.markNow("grass.raster", false);
      int prevProg = Ssr.boundProgramKnown(); // (0 when unknown: no glGet; the sprite renderer re-binds after forgetCurrentlyBound)
      buffers(N * N);
      targets(w, h);
      int r = ring++ & (RING - 1);
      // the counts: the draw's vertex count, no instances, the blades listed 0
      CMD.clear();
      CMD.putInt(2 * SEGS + 2).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).putInt(0).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, cmdBuf[r]);
      GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, CMD);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, histBuf[r]);
      GL43.glClearBufferData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, ZERO);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, cmdBuf[r]);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, histBuf[r]);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 2, keyBuf[r]);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, recBuf[r]);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, orderBuf[r]);
      // the blades of the region (the chunk, one square behind, two in front)
      GL20.glUseProgram(genProg);
      GrassReal.applyField(genProg);
      GL20.glUniform4i(gu[0], (x0 - mb) * G, (y0 - mb) * G, N, cap);
      GL20.glUniform2i(gu[1], x0, y0);
      GL20.glUniform2f(gu[2], 2F * mb, BINS / (2F * side)); // (root x + y from -2 mb to 2 (8 + front))
      GL43.glDispatchCompute((N * N + 63) / 64, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      GL20.glUseProgram(scanProg);
      GL30.glUniform1ui(su[0], cap);
      GL43.glDispatchCompute(1, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      GL20.glUseProgram(scatterProg);
      GL30.glUniform1ui(cu[0], cap);
      GL43.glDispatchCompute((N * N + 255) / 256, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
      // the blades back to front into the scratch (A, B premultiplied; the attributes replaced where a blade covers half the pixel)
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GL11.glViewport(0, 0, w, h);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDepthMask(false);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glColorMask(true, true, true, true);
      GL11.glEnable(GL11.GL_SCISSOR_TEST);
      GL11.glScissor(0, 0, w, h);
      CLEAR.clear();
      CLEAR.put(0F).put(0F).put(0F).put(0F).flip();
      for (int i = 0; i < 4; i++) {
         GL30.glClearBufferfv(GL11.GL_COLOR, i, CLEAR);
      }
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glEnable(GL11.GL_BLEND);
      GL40.glBlendFunci(0, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL40.glBlendFunci(1, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL40.glBlendFunci(2, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL40.glBlendFunci(3, GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL20.glUseProgram(drawProg);
      GrassReal.applyField(drawProg);
      // scratch px = bake px * f - origin; bake px = (u - m1) / m0
      GL20.glUniform4f(du[0], f / m0, -m1 / m0 * f - ox, f / m2, -m3 / m2 * f - oy);
      GL20.glUniform4f(du[1], 0F, 0F, w, h);
      GL20.glUniform4f(du[2], SEGS, MIN_HALF_W * f, 1F, Config.GRASS_REAL_RASTER_EXACT ? 1F : 0F);
      // the inverse: u = (px + ox) / f * m0 + m1
      GL20.glUniform4f(du[3], m0 / f, ox / f * m0 + m1, m2 / f, oy / f * m2 + m3);
      GL30.glBindVertexArray(vao);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBuf[r]);
      GL40.glDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 0L);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
      GL30.glBindVertexArray(0);
      for (int b = 0; b <= 4; b++) {
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, b, 0);
      }
      // back to the bake: its framebuffer, viewport and the sprite renderer's state; the targets on the floor variant's units
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, zombie.core.textures.TextureFBO.lastID);
      GL11.glViewport(0, 0, fw, fh);
      int[] units = {A_UNIT, B_UNIT, QA_UNIT, QB_UNIT};
      for (int i = 0; i < 4; i++) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + units[i]);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex[i]);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      for (int k = 0; k < nProg; k++) {
         int id = PROGS[k];
         int loc = locs(id)[5];
         if (loc < 0) {
            continue;
         }
         GL20.glUseProgram(id);
         GL20.glUniform4f(loc, ox, oy, w, h);
      }
      GL20.glUseProgram(prevProg > 0 ? prevProg : 0);
      zombie.core.ShaderHelper.forgetCurrentlyBound();
      zombie.core.textures.Texture.lastTextureID = -1;
      GLStateRenderThread.restore();
      Sway.afterColorMask();
      SpriteRenderer.ringBuffer.restoreVbos = true;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
      GpuSections.markNow("grass.raster", true);
      bakes++;
      if (vp0 != null) {
         logged++;
         int[] vp = vp0;
         Log.info("grass raster: chunk " + p.wx + "," + p.wy + " scratch " + w + "x" + h + " at " + ox + "," + oy + " of " + fw + "x" + fh + " (nominal " + rc.w + "x" + rc.h
            + (rc.highRes ? " high-res" : "") + "), " + N + "^2 cells, programs " + nProg + ", bake viewport was " + vp[0] + "," + vp[1] + " " + vp[2] + "x" + vp[3]);
      }
      if (Config.DEV_GRASS_REAL_STATS && (bakes & 255) == 0) {
         // dev: blades listed in this bake (a GPU sync)
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, cmdBuf[r]);
         ByteBuffer rb = BufferUtils.createByteBuffer(32);
         GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, rb);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
         Log.info("grass raster: bake " + bakes + " listed " + rb.getInt(16) + " drawn " + rb.getInt(4) + " of " + N * N + " cells");
      }
   }

   static String stats() {
      return "raster bakes " + bakes + " (no roots " + empty + ", skipped " + skipped + ")" + (failed ? " FAILED" : "");
   }
}
