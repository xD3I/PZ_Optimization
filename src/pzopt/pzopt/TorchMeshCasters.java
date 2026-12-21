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

   /** The frame's casters (c.casters): 0 texels, 1 mesh, 2 both, 3 hybrid (the mesh, and the texel cells the mesh does not cover). */
   static boolean texels(TorchShadowMap.Casters c) {
      return c.casters != 1;
   }

   static boolean mesh(TorchShadowMap.Casters c) {
      return c.casters != 0;
   }

   static boolean hybrid(TorchShadowMap.Casters c) {
      return c.casters == 3;
   }

   static final String[] MODES = {"texels", "mesh", "both", "hybrid"};

   private static long altT0;

   /** pplShadowCasters, or with devPplShadowCastersAlternate=N the three in turn, N ms each (game thread). */
   static int modeNow() {
      if (Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE > 0) {
         long now = System.currentTimeMillis();
         if (altT0 == 0L) {
            altT0 = now;
            Log.info("torch mesh casters: cycling texels / mesh / both / hybrid every " + Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE + " ms from epoch_ms " + now
               + " (torch shadow map build gpu alt: m = costMask | mode << 28)");
         }
         return (int)((now - altT0) / Config.DEV_PPL_SHADOW_CASTERS_ALTERNATE % 4L);
      }
      return Math.max(0, java.util.Arrays.asList(MODES).indexOf(Config.PPL_SHADOW_CASTERS)); // (unknown: texels)
   }

   /**
    * Game thread: the pieces for this torch into c.mesh (8 floats each: origin x, y, z (relative to the origin square,
    * squares of height), kind; extent along the first and second axis; -, -). lx, ly relative to (ox, oy); level the
    * torch's floor. Hybrid: also the cover table the compute cells read (coverTable).
    */
   static void collect(TorchShadowMap.Casters c, int playerIndex, int ox, int oy, float lx, float ly, int level, float range) {
      c.meshN = 0;
      cutN = 0;
      cutHash = 0L;
      c.meshSerial = OccMesh.serial();
      c.casters = OccMesh.wanted() ? modeNow() : 0;
      if (c.casters == 3 && TorchShadowMap.csProgram == 0) {
         c.casters = 0; // hybrid needs the compute cells (GL 4.3); without them (macOS, a link failure) the texels, as before 2026-12-21
      }
      if (!mesh(c)) {
         return;
      }
      long t0 = System.nanoTime();
      int z0 = OccMesh.meshedZ0();
      cutCell = zombie.iso.IsoWorld.instance != null ? zombie.iso.IsoWorld.instance.currentCell : null;
      cutPlayer = playerIndex;
      cutLevel = level;
      cutCx = (int)Math.floor(lx);
      cutCy = (int)Math.floor(ly);
      float piece = TorchShadowMap.PARAM == 2 ? 1e9F : Math.max(0.25F, Config.PPL_SHADOW_MESH_PIECE_PCT / 100.0F);
      float bx0 = lx - range, bx1 = lx + range, by0 = ly - range, by1 = ly + range;
      // only the regions (64 x 64 squares) the range's box reaches: 1-4 of the window's ~30 (2026-12-21: the whole window's
      // ~3,300 quads cost 25-36 us a frame of the game thread)
      int rx0 = Math.floorDiv((int)Math.floor(bx0) + ox, OccMesh.R), rx1 = Math.floorDiv((int)Math.floor(bx1) + ox, OccMesh.R);
      int ry0 = Math.floorDiv((int)Math.floor(by0) + oy, OccMesh.R), ry1 = Math.floorDiv((int)Math.floor(by1) + oy, OccMesh.R);
      for (int ry = ry0; ry <= ry1; ry++) {
         for (int rx = rx0; rx <= rx1; rx++) {
            int[] q = OccMesh.regionQuads(rx, ry);
            if (q != null) {
               collectRegion(c, q, z0, ox, oy, level, bx0, bx1, by0, by1, piece);
            }
         }
      }
      if (hybrid(c)) {
         coverTable(c, ox, oy, lx, ly, level, range);
      }
      collects++;
      pieces += c.meshN;
      collectNs += System.nanoTime() - t0;
   }

   private static void collectRegion(TorchShadowMap.Casters c, int[] q, int z0, int ox, int oy, int level, float bx0, float bx1, float by0, float by1, float piece) {
      int n = q.length / 4;
      quadsIn += n;
      for (int i = 0; i < n; i++) {
         int zw = q[i * 4 + 2];
         int kind = zw >> 8 & 3, type = zw >> 10 & 3, lv = z0 + (zw & 255); // (a roof-closed aperture, OccMesh.SUN_WALL, keeps its own type: open for the torch)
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
         if (cutCell != null && level >= la && level < lb && cutRun(kind == OccMesh.K_N, px, py, a0, a1, ox, oy)) {
            // the game cuts part of this wall away round the player (drawn as a stub a quarter of a square high): the
            // torch's own level is emitted per run of uncut squares, the cut squares left to the texel cells (they cast the
            // stub the screen shows; 2026-12-21, the maintainer's video: the full wall darkened the room behind it)
            int nr = cutRuns;
            for (int r = 0; r < nr; r++) {
               float r0 = RUN[r * 2], r1 = RUN[r * 2 + 1];
               float qx = kind == OccMesh.K_N ? r0 : x, qy = kind == OccMesh.K_N ? y : r0;
               emitWall(c, qx, qy, kind, type, level, level + 1, r1 - r0, piece);
            }
            if (la < level) {
               emitWall(c, px, py, kind, type, la, level, a1 - a0, piece);
            }
            if (level + 1 < lb) {
               emitWall(c, px, py, kind, type, level + 1, lb, a1 - a0, piece);
            }
            continue;
         }
         emitWall(c, px, py, kind, type, la, lb, a1 - a0, piece);
      }
   }

   /** A wall quad's levels [la, lb) of length len from (px, py): a wall whole, a window its sill and lintel bands, a doorway the band over it. */
   private static void emitWall(TorchShadowMap.Casters c, float px, float py, int kind, int type, int la, int lb, float len, float piece) {
      if (type == GodRays.E_WALL) {
         emit(c, px, py, la * LH, kind, len, (lb - la) * LH, piece);
      } else if (type == GodRays.E_WINDOW) {
         for (int l = la; l < lb; l++) { // (a window quad is one level; clipped to the torch's two it still is)
            emit(c, px, py, l * LH, kind, len, 0.30F * LH, piece);
            emit(c, px, py, (l + 0.84F) * LH, kind, len, 0.16F * LH, piece);
         }
      } else {
         for (int l = la; l < lb; l++) {
            emit(c, px, py, (l + 0.80F) * LH, kind, len, 0.20F * LH, piece);
         }
      }
   }

   /** squares from the torch within which collect() asks the game which walls it cut away (FBORenderCutaways cuts round the player) */
   static final int CUT_REACH = 12;
   private static zombie.iso.IsoCell cutCell;
   private static int cutPlayer, cutLevel, cutCx, cutCy, cutRuns;
   private static final float[] RUN = new float[2 * 2 * (2 * CUT_REACH + 2)];
   static int cutN; // this collect's cut-away edges (CUT: world x, y, north)
   static int[] CUT = new int[3 * 64];
   static long cutHash;
   static long cutEdges; // (stats)

   /**
    * The wall [a0, a1) along its line (an N wall at y = py, a W wall at x = px; relative to the origin ox, oy): true when
    * the game cut a square of it away on the torch's level, then RUN holds the uncut runs (cutRuns of them) and CUT the
    * cut edges. Only the squares within CUT_REACH of the torch are asked.
    */
   private static boolean cutRun(boolean north, float px, float py, float a0, float a1, int ox, int oy) {
      int line = north ? (int)py : (int)px, across = north ? cutCy : cutCx, along = north ? cutCx : cutCy;
      if (Math.abs(line - across) > CUT_REACH) {
         return false;
      }
      int s0 = Math.max((int)Math.floor(a0), along - CUT_REACH), s1 = Math.min((int)Math.ceil(a1), along + CUT_REACH + 1);
      int mask = north ? 1 : 2;
      boolean any = false;
      cutRuns = 0;
      float runStart = a0;
      for (int s = s0; s < s1; s++) {
         int wx = (north ? s : line) + ox, wy = (north ? line : s) + oy;
         zombie.iso.IsoGridSquare sq = cutCell.getGridSquare(wx, wy, cutLevel);
         if (sq == null || (sq.getPlayerCutawayFlag(cutPlayer, 0L) & mask) == 0) {
            continue;
         }
         any = true;
         float c0 = Math.max(a0, s), c1 = Math.min(a1, s + 1);
         if (c0 > runStart) {
            RUN[cutRuns * 2] = runStart;
            RUN[cutRuns * 2 + 1] = c0;
            cutRuns++;
         }
         runStart = Math.max(runStart, c1);
         if (cutN * 3 + 3 > CUT.length) {
            CUT = java.util.Arrays.copyOf(CUT, CUT.length * 2);
         }
         CUT[cutN * 3] = wx;
         CUT[cutN * 3 + 1] = wy;
         CUT[cutN * 3 + 2] = north ? 1 : 0;
         cutN++;
         cutHash = cutHash * 0x9E3779B97F4A7C15L + ((long)wx * 73856093L ^ (long)wy * 19349663L ^ (north ? 1L : 2L));
         cutEdges++;
      }
      if (any && a1 > runStart) {
         RUN[cutRuns * 2] = runStart;
         RUN[cutRuns * 2 + 1] = a1;
         cutRuns++;
      }
      return any;
   }

   /** squares a quad's outer ends reach past its blocker (the corners of two walls, a ceiling over a wall's top: no light line between) */
   static final float END_OVERLAP = 0.03F;
   /** what one piece of a cut quad overlaps the next (their shared edge is computed twice: no pinholes) */
   static final float PIECE_OVERLAP = 0.005F;
   private static final float[] BU = new float[512], BV = new float[512];
   private static final boolean[] SU = new boolean[512], SV = new boolean[512];

   /**
    * A rectangle (kind's axes: floor x / y, N edge x / z, W edge y / z) into pieces: cut at the planes through the torch
    * (an octahedral map folds there: a piece across a fold is dropped by the draw, one across the equator bends; each part
    * of an octant projects as a straight-edged quad, exactly), then into pieces of at most `piece` along each side (the
    * depth along a piece is the interpolated distance). The outer ends overlap their neighbours by END_OVERLAP, the pieces
    * each other by PIECE_OVERLAP; never across a torch plane (the fold test would drop the piece).
    */
   static void emit(TorchShadowMap.Casters c, float x, float y, float z, int kind, float eu, float ev, float piece) {
      float u0 = kind == OccMesh.K_W ? y : x, v0 = kind == OccMesh.K_FLOOR ? y : z;
      float lu = kind == OccMesh.K_W ? c.ly : c.lx, lv = kind == OccMesh.K_FLOOR ? c.ly : c.lz;
      int nu = cuts(u0, u0 + eu, lu, piece, BU, SU), nv = cuts(v0, v0 + ev, lv, piece, BV, SV);
      float fixed = kind == OccMesh.K_N ? y : kind == OccMesh.K_W ? x : z;
      for (int j = 0; j < nv; j++) {
         float va = BV[j] - (SV[j] || j == 0 ? 0.0F : PIECE_OVERLAP), vb = BV[j + 1] + (SV[j + 1] || j + 1 == nv ? 0.0F : PIECE_OVERLAP);
         for (int i = 0; i < nu; i++) {
            float ua = BU[i] - (SU[i] || i == 0 ? 0.0F : PIECE_OVERLAP), ub = BU[i + 1] + (SU[i + 1] || i + 1 == nu ? 0.0F : PIECE_OVERLAP);
            if (c.coneSin != 0.0F) { // pplShadowBeamCull: a piece beside the beam shades nothing in it
               float mu = (ua + ub) * 0.5F, mv = (va + vb) * 0.5F;
               float cx = (kind == OccMesh.K_W ? fixed : mu) - c.lx;
               float cy = (kind == OccMesh.K_FLOOR ? mv : kind == OccMesh.K_W ? mu : fixed) - c.ly;
               float size = kind == OccMesh.K_FLOOR ? (ub - ua + vb - va) * 0.5F : (ub - ua) * 0.5F; // at least its half diagonal
               // (as far beside as a texel cell may be and still cast, TorchShadowMap.BEAM_MARGIN, + its half diagonal: hybrid
               // leaves a cell there to this piece)
               if (Math.abs(cx * c.coneY - cy * c.coneX) * c.coneCos - (cx * c.coneX + cy * c.coneY) * c.coneSin > size + TorchShadowMap.BEAM_MARGIN + 0.25F) {
                  continue;
               }
            }
            if (c.meshN * 8 + 8 > c.mesh.length) {
               c.mesh = java.util.Arrays.copyOf(c.mesh, c.mesh.length * 2);
            }
            int k = c.meshN++ * 8;
            float[] m = c.mesh;
            if (kind == OccMesh.K_FLOOR) {
               m[k] = ua; m[k + 1] = va; m[k + 2] = fixed;
            } else if (kind == OccMesh.K_N) {
               m[k] = ua; m[k + 1] = fixed; m[k + 2] = va;
            } else {
               m[k] = fixed; m[k + 1] = ua; m[k + 2] = va;
            }
            m[k + 3] = kind;
            m[k + 4] = ub - ua;
            m[k + 5] = vb - va;
         }
      }
   }

   /**
    * The piece boundaries of [a, b] into bnd (count + 1 of them; split[i]: bnd[i] is the torch's plane l): the ends moved
    * out by END_OVERLAP (stopping at l), l itself a boundary when inside, each part cut into pieces of at most `piece`.
    * Returns the piece count.
    */
   static int cuts(float a, float b, float l, float piece, float[] bnd, boolean[] split) {
      float ae = a - END_OVERLAP, be = b + END_OVERLAP;
      if (a > l && ae < l) {
         ae = l;
      }
      if (b < l && be > l) {
         be = l;
      }
      int n = 0;
      bnd[0] = ae;
      split[0] = ae == l;
      boolean inside = l > ae && l < be;
      for (int part = 0; part < (inside ? 2 : 1); part++) {
         float s = part == 0 ? ae : l, e = inside && part == 0 ? l : be;
         int k = Math.max(1, (int)Math.ceil((e - s) / piece));
         if (n + k >= bnd.length - 1) {
            k = Math.max(1, bnd.length - 2 - n);
         }
         for (int i = 1; i <= k; i++) {
            bnd[n + i] = i == k ? e : s + (e - s) * i / k;
            split[n + i] = i == k && e == l;
         }
         n += k;
      }
      return n;
   }

   // ------------------------------------------------------------------------------------------------ hybrid: the cover table
   /**
    * pplShadowCasters=hybrid: per square round the torch (COVER x COVER, the torch's level and the one above), which of the
    * mesh's surfaces stand there: bit 0 a wall on the N edge, 1 on the W edge (walls only: windows, doorways and roof-closed
    * apertures keep their texels), 2 a floor or roof (the level above only: the ceiling). The compute cells drop a cell
    * whose four corners lie on such a surface (TorchShadowMap.COVER_GLSL): the mesh draws it, the texels draw the rest
    * (furniture, fences, posts, window frames, slopes).
    */
   private static final int[] COVER_MASKS = {0xFF, 1 | 2, 8 | 16 | 32 | 64, 4, 0};
   private static long coverCycleT0;

   /** devPplCoverCycle: which cover bits the compute cells see this frame (0xFF: all). */
   private static int coverMask() {
      if (Config.DEV_PPL_COVER_CYCLE <= 0) {
         return 0xFF;
      }
      long now = System.currentTimeMillis();
      if (coverCycleT0 == 0L) {
         coverCycleT0 = now;
         Log.info("torch mesh casters: cover cycle all / walls / bands / ceilings / none every " + Config.DEV_PPL_COVER_CYCLE + " ms from epoch_ms " + now);
      }
      return COVER_MASKS[(int)((now - coverCycleT0) / Config.DEV_PPL_COVER_CYCLE % COVER_MASKS.length)];
   }

   static final int COVER = 64;
   private static final byte[] coverNow = new byte[COVER * COVER * 2];
   private static int coverX0 = Integer.MIN_VALUE, coverY0, coverLevel, coverZ0;
   private static long coverMeshSerial = -1L, coverSerial;
   static long coverBuilds, coverNs;

   private static void coverTable(TorchShadowMap.Casters c, int ox, int oy, float lx, float ly, int level, float range) {
      int half = Math.min(COVER / 2 - 1, (int)Math.ceil(range) + 2);
      int x0 = (int)Math.floor(lx) + ox - COVER / 2, y0 = (int)Math.floor(ly) + oy - COVER / 2;
      int z0 = GodRays.occZ0();
      if (x0 != coverX0 || y0 != coverY0 || level != coverLevel || z0 != coverZ0 || OccMesh.serial() != coverMeshSerial) {
         long t0 = System.nanoTime();
         coverX0 = x0;
         coverY0 = y0;
         coverLevel = level;
         coverZ0 = z0;
         coverMeshSerial = OccMesh.serial();
         java.util.Arrays.fill(coverNow, (byte)0);
         int lo = COVER / 2 - half, hi = COVER / 2 + half;
         for (int li = 0; li < 2; li++) {
            int lz = level + li - z0;
            if (lz < 0 || lz >= GodRays.OCC_L) {
               continue;
            }
            for (int sy = lo; sy < hi; sy++) {
               int ay = y0 + sy;
               int[] d = null;
               byte[] cl = null;
               int dwx = Integer.MIN_VALUE;
               for (int sx = lo; sx < hi; sx++) {
                  int ax = x0 + sx;
                  if (ax >> 3 != dwx) {
                     dwx = ax >> 3;
                     d = GodRays.slotDataFor(dwx, ay >> 3);
                     cl = d != null ? GodRays.slotRoofClosedFor(dwx, ay >> 3) : null;
                  }
                  if (d == null) {
                     continue;
                  }
                  int t = (lz * 8 + (ay & 7)) * 8 + (ax & 7);
                  int b = d[t], cb = cl != null ? cl[t] : 0;
                  // each edge's type as collect() draws it (a roof-closed aperture as its real type): a wall covers the
                  // whole level, a window the bands under its sill and over its lintel, an open doorway the band over it
                  int tn = b >> 1 & 3, tw = b >> 3 & 3;
                  if (tn == GodRays.E_WALL && (cb & 3) != 0) {
                     tn = cb & 3;
                  }
                  if (tw == GodRays.E_WALL && (cb >> 2 & 3) != 0) {
                     tw = cb >> 2 & 3;
                  }
                  int v = (tn == GodRays.E_WALL ? 1 : tn == GodRays.E_WINDOW ? 8 : tn == GodRays.E_DOOR ? 32 : 0)
                     | (tw == GodRays.E_WALL ? 2 : tw == GodRays.E_WINDOW ? 16 : tw == GodRays.E_DOOR ? 64 : 0);
                  if (li == 1 && (b & (GodRays.B_FLOOR | GodRays.B_ROOF)) != 0) {
                     v |= 4;
                  }
                  coverNow[(li * COVER + sy) * COVER + sx] = (byte)v;
               }
            }
         }
         if (Config.DEV_PPL_EDGE_LOG > 0 && edgeLogs < 3) {
            edgeLogs++;
            edgeLog(x0 + COVER / 2, y0 + COVER / 2, level, z0, Config.DEV_PPL_EDGE_LOG);
         }
         coverSerial++;
         coverBuilds++;
         coverNs += System.nanoTime() - t0;
      }
      int mask = coverMask();
      if (c.coverSerial != coverSerial || mask != c.coverMask || c.coverCut != cutHash) {
         System.arraycopy(coverNow, 0, c.cover, 0, coverNow.length);
         if (mask != 0xFF) {
            for (int i = 0; i < c.cover.length; i++) {
               c.cover[i] &= (byte)mask;
            }
         }
         for (int i = 0; i < cutN; i++) { // the edges the game cut away: their cells are the texels' again (collect left them out)
            int sx = CUT[i * 3] - coverX0, sy = CUT[i * 3 + 1] - coverY0;
            if (sx >= 0 && sx < COVER && sy >= 0 && sy < COVER) {
               c.cover[sy * COVER + sx] &= (byte)~(CUT[i * 3 + 2] == 1 ? 1 | 8 | 32 : 2 | 16 | 64);
            }
         }
         c.coverCut = cutHash;
         c.coverSerial = coverSerial;
         c.coverMask = mask;
         c.coverUpload++; // (the texture's own serial: a new mask uploads too)
      }
      c.coverX = coverX0 - ox;
      c.coverY = coverY0 - oy;
      c.coverLevel = level;
   }

   private static int edgeLogs;

   /** dev (devPplEdgeLog): the N and W edge of every square within r of (cx, cy) on the level: the occupancy's type and the game's flags. */
   private static void edgeLog(int cx, int cy, int level, int z0, int r) {
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      StringBuilder sb = new StringBuilder("torch mesh casters: edges round " + cx + "," + cy + "," + level + " (occ type 0 open 1 wall 2 window 3 door / roof-closed type)");
      for (int y = cy - r; y <= cy + r; y++) {
         for (int x = cx - r; x <= cx + r; x++) {
            int[] d = GodRays.slotDataFor(x >> 3, y >> 3);
            byte[] cl = d != null ? GodRays.slotRoofClosedFor(x >> 3, y >> 3) : null;
            int lz = level - z0;
            if (d == null || lz < 0 || lz >= GodRays.OCC_L) {
               continue;
            }
            int t = (lz * 8 + (y & 7)) * 8 + (x & 7);
            int b = d[t], cb = cl != null ? cl[t] : 0;
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, level);
            for (int nw = 0; nw < 2; nw++) {
               boolean north = nw == 0;
               int tt = north ? b >> 1 & 3 : b >> 3 & 3, rc = north ? cb & 3 : cb >> 2 & 3;
               if (tt == 0 && rc == 0) {
                  continue;
               }
               sb.append("\n  ").append(x - cx).append(',').append(y - cy).append(north ? " N" : " W").append(" occ ").append(tt).append('/').append(rc);
               if (sq == null) {
                  sb.append(" (no square)");
                  continue;
               }
               sb.append(" flags");
               if (sq.has(north ? zombie.iso.SpriteDetails.IsoFlagType.DoorWallN : zombie.iso.SpriteDetails.IsoFlagType.DoorWallW)) sb.append(" DoorWall");
               if (sq.has(north ? zombie.iso.SpriteDetails.IsoFlagType.doorN : zombie.iso.SpriteDetails.IsoFlagType.doorW)) sb.append(" door");
               if (sq.has(north ? zombie.iso.SpriteDetails.IsoFlagType.WindowN : zombie.iso.SpriteDetails.IsoFlagType.WindowW)) sb.append(" Window");
               if (sq.has(north ? zombie.iso.SpriteDetails.IsoFlagType.WallN : zombie.iso.SpriteDetails.IsoFlagType.WallW)) sb.append(" Wall");
               if (sq.has(zombie.iso.SpriteDetails.IsoFlagType.WallNW)) sb.append(" WallNW");
               if (sq.has(zombie.iso.SpriteDetails.IsoFlagType.WallSE)) sb.append(" WallSE");
               if (sq.getWall(north) != null) sb.append(" getWall");
               if (sq.has(north ? zombie.iso.SpriteDetails.IsoFlagType.cutN : zombie.iso.SpriteDetails.IsoFlagType.cutW)) sb.append(" cut");
               zombie.iso.IsoObject door = sq.getDoor(north ? zombie.iso.objects.GridSquareEdgeFacingDirection.NORTH_SOUTH : zombie.iso.objects.GridSquareEdgeFacingDirection.EAST_WEST);
               if (door != null) {
                  boolean open = door instanceof zombie.iso.objects.IsoDoor dd ? dd.IsOpen() : door instanceof zombie.iso.objects.IsoThumpable th && th.IsOpen();
                  sb.append(" door=").append(door.getClass().getSimpleName()).append(open ? " open" : " shut").append(' ').append(door.getSprite() != null ? door.getSprite().getName() : "?");
               }
               sb.append(" cutaway=").append(sq.getPlayerCutawayFlag(0, 0L));
               for (int k = 0; k < sq.getObjects().size(); k++) {
                  zombie.iso.IsoObject o = sq.getObjects().get(k);
                  String n = o != null && o.getSprite() != null ? o.getSprite().getName() : null;
                  if (n != null && (n.startsWith("walls_") || n.startsWith("fixtures_doors") || n.contains("door"))) {
                     sb.append(' ').append(n);
                  }
               }
            }
         }
      }
      Log.info(sb.toString());
   }

   private static int coverTex;
   private static long coverUploaded = -1L;
   private static java.nio.ByteBuffer coverBuf;

   /** Render thread: the cover table as an R8UI 2D array texture (two layers) on its own unit (left bound there). */
   static int bindCover(TorchShadowMap.Casters c, int unit) {
      if (coverTex == 0) {
         coverTex = GL11.glGenTextures();
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, coverTex);
         org.lwjgl.opengl.GL42.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, GL30.GL_R8UI, COVER, COVER, 2);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         coverBuf = BufferUtils.createByteBuffer(COVER * COVER * 2);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, coverTex);
      if (coverUploaded != c.coverUpload) {
         coverUploaded = c.coverUpload;
         coverBuf.clear();
         coverBuf.put(c.cover).flip();
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
         org.lwjgl.opengl.GL12.glTexSubImage3D(GL30.GL_TEXTURE_2D_ARRAY, 0, 0, 0, 0, COVER, COVER, 2, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE, coverBuf);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      return coverTex;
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
      String s = String.format(java.util.Locale.ROOT, "torch mesh casters (%s): %d collects (%.1f us each over %.0f quads), %.0f pieces a collect, %d draws (%.0f pieces each), %d cover tables (%.1f us each)%s",
         Config.PPL_SHADOW_CASTERS, collects, collects > 0 ? collectNs / 1000.0 / collects : 0.0, collects > 0 ? quadsIn / (double)collects : 0.0, collects > 0 ? pieces / (double)collects : 0.0,
         draws, draws > 0 ? drawnPieces / (double)draws : 0.0, coverBuilds, coverBuilds > 0 ? coverNs / 1000.0 / coverBuilds : 0.0, failed ? " FAILED" : "")
         + String.format(java.util.Locale.ROOT, ", %.1f cut-away wall squares a collect", collects > 0 ? cutEdges / (double)collects : 0.0);
      collects = pieces = quadsIn = collectNs = draws = drawnPieces = coverBuilds = coverNs = cutEdges = 0L;
      return s;
   }
}
