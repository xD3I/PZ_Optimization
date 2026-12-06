package pzopt;

import java.io.File;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import zombie.ZomboidFileSystem;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderChunk;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * devLodCensus (2026-12-05, mc-lod): what the level-of-detail techniques attack, counted in the game. Wrapped harness runs
 * cannot record the screen, so the holes are counted here instead of with harness/holes.py.
 *
 * <p>Every frame (game thread, after the chunk composite was recorded): the chunk-level textures drawn, their texels, the
 * screen pixels their rectangles cover (clipped to the screen: the sum over the screen area is the composite's overdraw),
 * and the holes by kind, each as chunks whose ground diamond's centre is in view (an area share of the view):
 * <ul>
 * <li>bake: a loaded chunk's ground texture (levels 0-1) is on screen and nothing was drawn for it (never baked, its
 * bake deferred by a budget); {@code upper}: the same for a higher level pair;
 * <li>unlit: a loaded chunk in view the renderer skips because its lighting was never done;
 * <li>unloaded: a chunk in view, inside the chunk grid, that is not loaded (streaming);
 * <li>beyond: a chunk in view outside the chunk grid.
 * </ul>
 * Every {@code devLodCensusMs} one row of the window's means and maxima goes to ~/Zomboid/pzopt-lod.out
 * (harness/lod.py). A hole's life (first frame seen to last frame seen, per chunk and kind) goes into a histogram.
 */
public final class LodCensus {
   private LodCensus() {
   }

   public static final boolean ON = Config.DEV_LOD_CENSUS && Overrides.enabled();
   private static final long[] EDGES_MS = {8, 17, 34, 67, 134, 267, 534, 1067, 4267};
   private static final int KINDS = 5; // bake, upper, unlit, unloaded, beyond
   private static final String[] KIND = {"bake", "upper", "unlit", "unloaded", "beyond"};

   private static PrintWriter out;
   private static boolean failed;
   private static long windowStartMs;
   private static int frames;
   // window sums / maxima
   private static double sTex, sTexels, sCover, sView, sViewCentres, sOccluded, sImpostors, sImpostorPx;
   private static final double[] sHole = new double[KINDS], sHoleAll = new double[KINDS], sFilled = new double[KINDS];
   private static final int[] mHole = new int[KINDS];
   private static float lastZoom, lastViewW, lastViewH;
   private static int lastGrid;
   private static final IdentityHashMap<FBORenderChunk, Boolean> drawn = new IdentityHashMap<>();
   private static final int[] range = new int[4];
   // hole lives: key (kind, wx, wy, level) -> {first ms, last ms, last frame}
   private static final HashMap<Long, long[]> open = new HashMap<>();
   private static final long[][] lifeHist = new long[KINDS][EDGES_MS.length + 1];
   private static final double[] lifeMs = new double[KINDS];
   private static int frameNo;
   // filled by pzopt.Lod for this frame: impostor quads drawn per hole kind, the screen pixels they cover
   static final int[] filledNow = new int[KINDS];
   static int impostorsNow;
   static float impostorPxNow;

   private static long key(int kind, int wx, int wy, int level) {
      return (long)kind << 60 | (long)(level + 32 & 0x3F) << 54 | (long)(wx & 0x7FFFFFF) << 27 | wy & 0x7FFFFFF;
   }

   private static void hole(int kind, int wx, int wy, int level, long nowMs) {
      long k = key(kind, wx, wy, level);
      long[] v = open.get(k);
      if (v == null) {
         open.put(k, new long[] {nowMs, nowMs, frameNo});
      } else {
         v[1] = nowMs;
         v[2] = frameNo;
      }
   }

   /** Game thread, once a frame per player after the chunk composite was recorded (FBORenderCell.performRenderTiles). */
   public static void frame(int playerIndex, boolean occlusionEnabled, long bakesTotal) {
      if (playerIndex != 0 || failed || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      long now = System.currentTimeMillis();
      frameNo++;
      float zoom = IsoCamera.frameState.zoom;
      float offX = IsoCamera.frameState.offX, offY = IsoCamera.frameState.offY;
      int sw = IsoCamera.getScreenWidth(playerIndex), sh = IsoCamera.getScreenHeight(playerIndex);
      float viewW = sw * zoom, viewH = sh * zoom;
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      drawn.clear();
      int nTex = 0;
      double texels = 0.0, cover = 0.0;
      ArrayList<FBORenderChunk> list = m.toRenderThisFrame;
      for (int i = 0; i < list.size(); i++) {
         FBORenderChunk rc = list.get(i);
         if (rc.getRenderLevels() == null || rc.getRenderLevels().getPlayerIndex() != playerIndex || rc.tex == null) {
            continue;
         }
         drawn.put(rc, Boolean.TRUE);
         nTex++;
         float full = rc.renderW * rc.renderH;
         float clip = LodPolicy.clipArea(rc.renderX, rc.renderY, rc.renderW, rc.renderH, 0.0F, 0.0F, sw, sh);
         cover += clip;
         if (full > 0.0F) {
            texels += (double)rc.tex.getWidth() * rc.tex.getHeight() * (clip / full);
         }
      }
      // holes among the loaded chunks, and the loaded set by coordinate
      IsoChunkMap cm = IsoWorld.instance.currentCell.getChunkMap(playerIndex);
      int grid = IsoChunkMap.chunkGridWidth;
      int xMin = cm.getWorldXMin(), yMin = cm.getWorldYMin();
      int[] holes = new int[KINDS], holesAll = new int[KINDS];
      int occluded = 0;
      LodPolicy.viewRange(offX, offY, viewW, viewH, range);
      int view = 0, viewCentres = 0;
      for (int v = range[2]; v <= range[3]; v++) {
         for (int u = range[0]; u <= range[1]; u++) {
            if ((u + v & 1) != 0) {
               continue;
            }
            int wx = (u + v) >> 1, wy = (v - u) >> 1;
            boolean centre = LodPolicy.centreInView(wx, wy, offX, offY, viewW, viewH);
            view++;
            if (centre) {
               viewCentres++;
            }
            int gx = wx - xMin, gy = wy - yMin;
            int kind = -1, level = 0;
            if (gx < 0 || gy < 0 || gx >= grid || gy >= grid) {
               kind = 4;
            } else {
               IsoChunk c = cm.getChunk(gx, gy);
               if (c == null) {
                  kind = 3;
               } else if (c.lightingNeverDone[playerIndex]) {
                  kind = 2;
               } else {
                  FBORenderLevels rl = c.getRenderLevels(playerIndex);
                  for (int z = c.minLevel; z <= c.maxLevel; z++) {
                     if (z < 0 || z != rl.getMinLevel(z) || !rl.isOnScreen(z)) {
                        continue;
                     }
                     FBORenderChunk rc = rl.getFBOForLevel(z, zoom);
                     if (rc != null && drawn.containsKey(rc)) {
                        continue;
                     }
                     if (occlusionEnabled && rl.getRenderedSquaresCount(z) == 0) {
                        occluded++;
                        continue;
                     }
                     int k = z == rl.getMinLevel(0) ? 0 : 1;
                     holesAll[k]++;
                     if (centre) {
                        holes[k]++;
                     }
                     hole(k, wx, wy, z, now);
                  }
               }
            }
            if (kind >= 0) {
               holesAll[kind]++;
               if (centre) {
                  holes[kind]++;
               }
               hole(kind, wx, wy, level, now);
            }
         }
      }
      // hole lives that ended (not seen this frame)
      if (!open.isEmpty()) {
         for (Iterator<Map.Entry<Long, long[]>> it = open.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Long, long[]> e = it.next();
            long[] v = e.getValue();
            if (v[2] != frameNo) {
               int kind = (int)(e.getKey() >>> 60);
               long ms = v[1] - v[0];
               int b = 0;
               while (b < EDGES_MS.length && ms >= EDGES_MS[b]) {
                  b++;
               }
               lifeHist[kind][b]++;
               lifeMs[kind] += ms;
               it.remove();
            }
         }
      }
      // the window
      if (windowStartMs == 0L) {
         windowStartMs = now;
      }
      frames++;
      sTex += nTex;
      sTexels += texels;
      sCover += cover;
      sView += view;
      sViewCentres += viewCentres;
      sOccluded += occluded;
      sImpostors += impostorsNow;
      sImpostorPx += impostorPxNow;
      for (int k = 0; k < KINDS; k++) {
         sHole[k] += holes[k];
         sHoleAll[k] += holesAll[k];
         sFilled[k] += filledNow[k];
         mHole[k] = Math.max(mHole[k], holes[k]);
         filledNow[k] = 0;
      }
      impostorsNow = 0;
      impostorPxNow = 0.0F;
      lastZoom = zoom;
      lastViewW = viewW;
      lastViewH = viewH;
      lastGrid = grid;
      if (now - windowStartMs >= Config.DEV_LOD_CENSUS_MS) {
         row(now, sw, sh, bakesTotal);
      }
   }

   private static void row(long now, int sw, int sh, long bakesTotal) {
      try {
         if (out == null) {
            out = new PrintWriter(new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt-lod.out"));
            StringBuilder h = new StringBuilder("# epoch_ms frames zoom grid screen_w screen_h tex texels_M cover_Mpx overdraw texels_per_px live_tex live_MiB store_tex store_MiB"
               + " view_chunks view_centres occluded bakes_total impostors impostor_Mpx");
            for (int k = 0; k < KINDS; k++) {
               h.append(' ').append(KIND[k]).append("_centres ").append(KIND[k]).append("_max ").append(KIND[k]).append("_all ").append(KIND[k]).append("_share_pct ")
                  .append(KIND[k]).append("_filled");
            }
            for (int k = 0; k < KINDS; k++) {
               h.append(' ').append(KIND[k]).append("_lives ").append(KIND[k]).append("_life_ms");
               for (int b = 0; b <= EDGES_MS.length; b++) {
                  h.append(' ').append(KIND[k]).append("_lt").append(b < EDGES_MS.length ? Long.toString(EDGES_MS[b]) : "inf");
               }
            }
            h.append(" nano_ns");
            out.println(h);
         }
         double f = Math.max(1, frames);
         int mips = Math.max(0, Config.BAKE_MIP_LEVELS);
         int live = 0;
         long liveBytes = 0L;
         for (FBORenderChunk rc : FBORenderChunkManager.instance.chunks.values()) {
            if (rc.tex != null && rc.isInit) {
               live++;
               liveBytes += FarLodPolicy.bytes(rc.tex.getWidth(), rc.tex.getHeight(), mips);
            }
         }
         long[] store = FBORenderCell.pzoptStoreTextures(mips);
         double screen = (double)sw * sh;
         StringBuilder s = new StringBuilder(512);
         s.append(now).append(' ').append(frames).append(' ').append(lastZoom).append(' ').append(lastGrid).append(' ').append(sw).append(' ').append(sh).append(' ')
            .append(f1(sTex / f)).append(' ').append(f2(sTexels / f / 1e6)).append(' ').append(f2(sCover / f / 1e6)).append(' ').append(f2(sCover / f / screen)).append(' ')
            .append(f2(sCover > 0.0 ? sTexels / sCover : 0.0)).append(' ').append(live).append(' ').append(liveBytes >> 20).append(' ').append(store[0]).append(' ')
            .append(store[1] >> 20).append(' ').append(f1(sView / f)).append(' ').append(f1(sViewCentres / f)).append(' ').append(f1(sOccluded / f)).append(' ')
            .append(bakesTotal).append(' ').append(f1(sImpostors / f)).append(' ').append(f2(sImpostorPx / f / 1e6));
         for (int k = 0; k < KINDS; k++) {
            s.append(' ').append(f2(sHole[k] / f)).append(' ').append(mHole[k]).append(' ').append(f2(sHoleAll[k] / f)).append(' ')
               .append(f2(100.0 * LodPolicy.share(1, lastViewW, lastViewH) * sHole[k] / f)).append(' ').append(f2(sFilled[k] / f));
         }
         for (int k = 0; k < KINDS; k++) {
            long n = 0L;
            for (long c : lifeHist[k]) {
               n += c;
            }
            s.append(' ').append(n).append(' ').append((long)lifeMs[k]);
            for (long c : lifeHist[k]) {
               s.append(' ').append(c);
            }
         }
         s.append(' ').append(System.nanoTime()); // the clock of pzopt-gpusections.out
         out.println(s);
         out.flush();
      } catch (Throwable t) {
         failed = true;
         Log.warn("lod census: off, " + t);
      }
      windowStartMs = now;
      frames = 0;
      sTex = sTexels = sCover = sView = sViewCentres = sOccluded = sImpostors = sImpostorPx = 0.0;
      for (int k = 0; k < KINDS; k++) {
         sHole[k] = sHoleAll[k] = sFilled[k] = 0.0;
         mHole[k] = 0;
      }
   }

   private static String f1(double v) {
      return Double.toString(Math.round(v * 10.0) / 10.0);
   }

   private static String f2(double v) {
      return Double.toString(Math.round(v * 100.0) / 100.0);
   }
}
