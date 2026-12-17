package pzopt;

import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

/**
 * The torch's shadow map casters from the occupancy mesh ({@code pplShadowCasters=mesh | both}, 2026-11-28): the merged
 * walls, window and doorway parts and ceilings of {@link OccMesh} (binary greedy meshing) within the map's range, drawn
 * into {@link TorchShadowMap}'s map beside (both) or instead of (mesh) the chunk textures' texel cells. They hold what the
 * texels cannot (walls behind the camera's cutaway, off-screen ones, the far side of a wall) and miss what the occupancy
 * has not (furniture, posts, fences, a sprite's silhouette).
 *
 * <p>Game thread (collect): the quads of the torch's own level and the one above (its ceiling: the floors one level up)
 * clipped to the range's box. The map's projection decides the rest: a cube face is a perspective view, so a clipped quad
 * is drawn whole (exact); the octahedral and paraboloid maps bend straight lines, so a quad is cut into pieces of at most
 * {@code pplShadowMeshPiece} squares (the texel cells' grain), and a piece across the octahedron's fold is dropped as the
 * cells are. Render thread: one instanced draw (a view per instance) of 6 vertices a piece pulled from a buffer texture.
 */
final class TorchMeshCasters {
   private TorchMeshCasters() {
   }

   static final float LH = GodRays.LEVEL;
   static boolean failed;
   private static int program, programM, tbo, tboTex, vao, cap;
   private static int[] u, um;
   private static FloatBuffer buf;
   static long collects, pieces, quadsIn, collectNs, draws, drawnPieces;

   /** The frame's casters (c.casters): 0 texels, 1 mesh, 2 both. */
   static boolean texels(TorchShadowMap.Casters c) {
      return c.casters != 1;
   }

   static boolean mesh(TorchShadowMap.Casters c) {
      return c.casters != 0;
   }

   private static long altT0;

   /** pplShadowCasters, or with devPplShadowCastersAlternate=N the three in turn, N ms each (game thread). */
   static int modeNow() {
      if (Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE > 0) {
         long now = System.currentTimeMillis();
         if (altT0 == 0L) {
            altT0 = now;
            Log.info("torch mesh casters: cycling texels / mesh / both every " + Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE + " ms from epoch_ms " + now
               + " (torch shadow map build gpu alt: m = costMask | mode << 28)");
         }
         return (int)((now - altT0) / Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE % 3L);
      }
      return "mesh".equals(Config.PPL_SHADOW_CASTERS) ? 1 : "both".equals(Config.PPL_SHADOW_CASTERS) ? 2 : 0;
   }

   /**
    * Game thread: the pieces for this torch into c.mesh (8 floats each: origin x, y, z (relative to the origin square,
    * squares of height), kind; extent along the first and second axis; -, -). lx, ly relative to (ox, oy); level the
    * torch's floor.
    */
   static void collect(TorchShadowMap.Casters c, int ox, int oy, float lx, float ly, int level, float range) {
      c.meshN = 0;
      c.meshSerial = OccMesh.serial();
      c.casters = OccMesh.wanted() ? modeNow() : 0;
      if (!mesh(c)) {
         return;
      }
      long t0 = System.nanoTime();
      int[] q = OccMesh.snapshot();
      int z0 = OccMesh.snapshotZ0();
      float piece = TorchShadowMap.PARAM == 2 ? 1e9F : Math.max(0.25F, Config.PPL_SHADOW_MESH_PIECE_PCT / 100.0F);
      float bx0 = lx - range, bx1 = lx + range, by0 = ly - range, by1 = ly + range;
      int n = q.length / 4;
      quadsIn += n;
      for (int i = 0; i < n; i++) {
         int zw = q[i * 4 + 2];
         int kind = zw >> 8 & 3, type = zw >> 10 & 3, lv = z0 + (zw & 255);
         if (kind == OccMesh.K_CROWN) {
            continue;
         }
         int w = q[i * 4 + 3] & 255, h = q[i * 4 + 3] >> 8 & 255;
         float x = q[i * 4] - ox, y = q[i * 4 + 1] - oy;
         if (kind == OccMesh.K_FLOOR) {
            if (lv != level + 1) {
               continue; // the torch's own floor never hides what is above it; only the ceiling over it casts
            }
            float ax = Math.max(x, bx0), ay = Math.max(y, by0), bx = Math.min(x + w, bx1), by = Math.min(y + h, by1);
            if (ax < bx && ay < by) {
               emit(c, ax, ay, lv * LH, kind, bx - ax, by - ay, piece);
            }
            continue;
         }
         // walls: the levels of the quad that are the torch's or the one above
         int la = Math.max(lv, level), lb = Math.min(lv + h, level + 2);
         if (la >= lb) {
            continue;
         }
         float a0, a1;
         if (kind == OccMesh.K_N) {
            if (y < by0 || y > by1) {
               continue;
            }
            a0 = Math.max(x, bx0);
            a1 = Math.min(x + w, bx1);
         } else {
            if (x < bx0 || x > bx1) {
               continue;
            }
            a0 = Math.max(y, by0);
            a1 = Math.min(y + w, by1);
         }
         if (a0 >= a1) {
            continue;
         }
         float px = kind == OccMesh.K_N ? a0 : x, py = kind == OccMesh.K_N ? y : a0;
         if (type == GodRays.E_WALL) {
            emit(c, px, py, la * LH, kind, a1 - a0, (lb - la) * LH, piece);
         } else if (type == GodRays.E_WINDOW) {
            emit(c, px, py, la * LH, kind, a1 - a0, 0.30F * LH, piece);
            emit(c, px, py, (la + 0.84F) * LH, kind, a1 - a0, 0.16F * LH, piece);
         } else {
            emit(c, px, py, (la + 0.80F) * LH, kind, a1 - a0, 0.20F * LH, piece);
         }
      }
      collects++;
      pieces += c.meshN;
      collectNs += System.nanoTime() - t0;
   }

   /** A rectangle (kind's axes: floor x / y, N edge x / z, W edge y / z) cut into pieces of at most `piece` along each side. */
   private static void emit(TorchShadowMap.Casters c, float x, float y, float z, int kind, float eu, float ev, float piece) {
      int nu = Math.max(1, (int)Math.ceil(eu / piece)), nv = Math.max(1, (int)Math.ceil(ev / piece));
      float du = eu / nu, dv = ev / nv;
      for (int j = 0; j < nv; j++) {
         for (int i = 0; i < nu; i++) {
            if (c.coneSin != 0.0F) { // pplShadowBeamCull: a piece beside the beam shades nothing in it
               float cx = x - c.lx + (kind == OccMesh.K_W ? 0.0F : (i + 0.5F) * du);
               float cy = y - c.ly + (kind == OccMesh.K_FLOOR ? (j + 0.5F) * dv : kind == OccMesh.K_W ? (i + 0.5F) * du : 0.0F);
               float size = kind == OccMesh.K_FLOOR ? (du + dv) * 0.5F : du * 0.5F; // at least its half diagonal
               if (Math.abs(cx * c.coneY - cy * c.coneX) * c.coneCos - (cx * c.coneX + cy * c.coneY) * c.coneSin > size + 0.5F) {
                  continue;
               }
            }
            if (c.meshN * 8 + 8 > c.mesh.length) {
               c.mesh = java.util.Arrays.copyOf(c.mesh, c.mesh.length * 2);
            }
            int k = c.meshN++ * 8;
            float[] m = c.mesh;
            if (kind == OccMesh.K_FLOOR) {
               m[k] = x + i * du; m[k + 1] = y + j * dv; m[k + 2] = z;
            } else if (kind == OccMesh.K_N) {
               m[k] = x + i * du; m[k + 1] = y; m[k + 2] = z + j * dv;
            } else {
               m[k] = x; m[k + 1] = y + i * du; m[k + 2] = z + j * dv;
            }
            m[k + 3] = kind;
            m[k + 4] = du;
            m[k + 5] = dv;
         }
      }
   }

   static String vert(int param) {
      return String.join("\n",
         "#version 330",
         TorchShadowMap.clips(param) > 0 ? "out float gl_ClipDistance[" + TorchShadowMap.clips(param) + "];" : "",
         "uniform samplerBuffer uP;",
         "uniform vec4 uLight;", // the torch (x, y, z squares of height, relative to the origin square), 1 / the map's range
         TorchShadowMap.projGlsl(param),
         "vec3 corner(vec4 a, vec4 b, int i) {",
         "   float s = (i & 1) != 0 ? b.x : 0.0, t = (i & 2) != 0 ? b.y : 0.0;",
         "   if (a.w < 0.5) return a.xyz + vec3(s, t, 0.0);",
         "   if (a.w < 1.5) return a.xyz + vec3(s, 0.0, t);",
         "   return a.xyz + vec3(0.0, s, t);",
         "}",
         "void main() {",
         "   int view = gl_InstanceID;",
         "   int pi = gl_VertexID / 6, c = gl_VertexID - pi * 6;",
         "   int ci = ((c == 1 || c == 4 || c == 5) ? 1 : 0) + ((c == 2 || c == 3 || c == 5) ? 2 : 0);",
         "   vec4 a = texelFetch(uP, pi * 2), b = texelFetch(uP, pi * 2 + 1);",
         "   gl_Position = vec4(2.0, 2.0, 2.0, 1.0);",
         TorchShadowMap.clipAssign(param, null),
         "   vec3 q[4];",
         "   vec4 cl[4];",
         "   bool mine = true, outer = false;",
         "   float dmin = 1e9;",
         "   for (int i = 0; i < 4; i++) {",
         "      vec3 w = corner(a, b, i) - uLight.xyz;",
         "      mine = smProj(w, view, q[i], cl[i]) && mine;",
         "      outer = outer || abs(q[i].x) + abs(q[i].y) > 1.0;",
         "      dmin = min(dmin, q[i].z);",
         "   }",
         "   if (!mine || dmin < 0.03 || dmin * uLight.w >= 1.0) return;",
         param == 0 ? String.join("\n",
         "   if (outer) {",
         "      vec4 sx = sign(vec4(q[0].x, q[1].x, q[2].x, q[3].x)), sy = sign(vec4(q[0].y, q[1].y, q[2].y, q[3].y));",
         "      if (any(notEqual(sx, sx.xxxx)) || any(notEqual(sy, sy.xxxx))) return;",
         "   }") : "",
         "   vec4 clip = cl[ci];",
         "   vec3 me = q[ci];",
         TorchShadowMap.clipAssign(param, "clip"),
         param == 3 ? "   gl_Position = vec4(me.xy, me.z * 2.0 - 1.0, 1.0);" : "   gl_Position = vec4(me.xy, me.z * uLight.w * 2.0 - 1.0, 1.0);",
         "}");
   }

   private static boolean init() {
      String v = vert(TorchShadowMap.PARAM);
      program = AmbientOcclusion.link(v, TorchShadowMap.CELL_FRAG);
      programM = TorchShadowMap.MOMENTS ? FogPass.link(v, TorchShadowMap.MOMENT_FRAG, new String[0], new String[] {"oMoments"}) : 0;
      if (program == 0 || TorchShadowMap.MOMENTS && programM == 0) {
         Log.warn("torch mesh casters: the program did not link; texel casters only");
         return false;
      }
      u = new int[] {GL20.glGetUniformLocation(program, "uP"), GL20.glGetUniformLocation(program, "uLight"), GL20.glGetUniformLocation(program, "uView")};
      if (programM != 0) {
         um = new int[] {GL20.glGetUniformLocation(programM, "uP"), GL20.glGetUniformLocation(programM, "uLight"), GL20.glGetUniformLocation(programM, "uView"),
            GL20.glGetUniformLocation(programM, "uKind")};
      }
      tbo = GL15.glGenBuffers();
      tboTex = GL11.glGenTextures();
      vao = GL30.glGenVertexArrays();
      Log.info("torch mesh casters: ready (" + Config.PPL_SHADOW_CASTERS + ", map param " + TorchShadowMap.PARAM + ", pieces of " + (TorchShadowMap.PARAM == 2 ? "any size" : Config.PPL_SHADOW_MESH_PIECE_PCT / 100.0F + " squares") + ")");
      return true;
   }

   /** Render thread, inside TorchShadowMap.build (its framebuffer, viewport and depth state): the pieces into the map. */
   static void draw(TorchShadowMap.Casters c, float cubeWiden) {
      if (failed || c.meshN == 0) {
         return;
      }
      if (program == 0 && !init()) {
         failed = true;
         return;
      }
      int n = c.meshN * 8;
      if (buf == null || buf.capacity() < n) {
         buf = BufferUtils.createFloatBuffer(Math.max(8192, n + n / 2));
      }
      buf.clear();
      buf.put(c.mesh, 0, n).flip();
      GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, tbo);
      if (n > cap) {
         cap = Math.max(8192, n + n / 2);
         GL15.glBufferData(GL31.GL_TEXTURE_BUFFER, (long)cap * 4L, GL15.GL_STREAM_DRAW);
         GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tboTex);
         GL31.glTexBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_RGBA32F, tbo);
      }
      GL15.glBufferSubData(GL31.GL_TEXTURE_BUFFER, 0L, buf);
      GL15.glBindBuffer(GL31.GL_TEXTURE_BUFFER, 0);
      boolean mom = TorchShadowMap.MOMENTS;
      int[] uu = mom ? um : u;
      GL20.glUseProgram(mom ? programM : program);
      GL20.glUniform1i(uu[0], 0);
      GL20.glUniform4f(uu[1], c.lx, c.ly, c.lz, 1.0F / c.range);
      GL20.glUniform4f(uu[2], cubeWiden, c.lz - c.z0, 0F, 0F);
      if (mom) {
         GL20.glUniform1f(uu[3], "evsm".equals(Config.PPL_SHADOW_FILTER) ? 3.0F : 4.0F);
      }
      for (int i = 0; i < TorchShadowMap.CLIPS; i++) {
         GL11.glEnable(GL30.GL_CLIP_DISTANCE0 + i);
      }
      GL30.glBindVertexArray(vao);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, tboTex);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, c.meshN * 6, TorchShadowMap.VIEWS);
      GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, 0);
      GL30.glBindVertexArray(0);
      for (int i = 0; i < TorchShadowMap.CLIPS; i++) {
         GL11.glDisable(GL30.GL_CLIP_DISTANCE0 + i);
      }
      draws++;
      drawnPieces += c.meshN;
   }

   static String stats() {
      String s = String.format(java.util.Locale.ROOT, "torch mesh casters (%s): %d collects (%.1f us each over %.0f quads), %.0f pieces a collect, %d draws (%.0f pieces each)%s",
         Config.PPL_SHADOW_CASTERS, collects, collects > 0 ? collectNs / 1000.0 / collects : 0.0, collects > 0 ? quadsIn / (double)collects : 0.0, collects > 0 ? pieces / (double)collects : 0.0,
         draws, draws > 0 ? drawnPieces / (double)draws : 0.0, failed ? " FAILED" : "");
      collects = pieces = quadsIn = collectNs = draws = drawnPieces = 0L;
      return s;
   }
}
