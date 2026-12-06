package pzopt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import zombie.core.SpriteRenderer;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

/**
 * Census of the per-frame passes for the mc-visible package (2026-12-05, dev key {@code devVisCensus}): how long each pass
 * of the game thread's frame takes outside the chunk bakes, how many draw entries it adds, how many of those lie wholly
 * outside the view or are under a few pixels at the current zoom, and what the visibility culls of {@link VisCull} skipped.
 * Every number is booked by the phase of GtAb's first alternation group, so one run gives each pass with a key on and off.
 *
 * <p>Level 1: pass timers (two nanoTime calls a pass) and the cull counters. Level 2 adds a scan of the entries each pass
 * appended to the frame's sprite list, the walk counters of the translucent pass and a sample of the cell's per-frame
 * update lists every 64 frames: a census run, not a timing run.
 *
 * <p>Output: {@code Zomboid/pzopt-vis.out}, one row of cumulative values every 500 ms (the header names the columns;
 * {@code harness/viscensus.py} takes the route window's difference and the paired on / off blocks).
 */
public final class VisCensus {
   private VisCensus() {
   }

   public static final int LEVEL = Config.DEV_VIS_CENSUS;
   public static final boolean ON = LEVEL > 0;
   public static final boolean SCAN = LEVEL > 1;

   // the passes (game thread)
   public static final int P_ITEMS = 0, P_CORPSES = 1, P_CORPSE_SHADOWS = 2, P_SPLASHES = 3, P_ATTACH = 4, P_FLIES = 5, P_TL = 6, P_TL_FLOOR = 7, P_MOVING = 8,
      P_WEATHER = 9, P_TREE_BAKE = 10, P_FISH = 11, P_PUDDLES = 12, P_SHADOWS = 13, P_WATER = 14, P_PLAYERS = 15;
   private static final String[] PASS = {"items", "corpses", "corpseShadows", "splashes", "attach", "flies", "tl", "tlFloor", "moving", "weather", "treeBake",
      "fish", "puddles", "shadows", "water", "players"};
   private static final int NP = PASS.length;
   // per phase and pass: ns, calls, entries added, quads among them, quads wholly outside the view, quads partly outside, model /
   // generic draws, quads whose longer side is at most 1 / 2 / 4 / 8 screen pixels (each bucket excludes the smaller ones)
   private static final int M_NS = 0, M_CALLS = 1, M_ENT = 2, M_QUADS = 3, M_OFF = 4, M_PART = 5, M_GENERIC = 6, M_PX1 = 7, M_PX2 = 8, M_PX4 = 9, M_PX8 = 10;
   private static final String[] METRIC = {"ns", "calls", "ent", "quads", "off", "part", "generic", "px1", "px2", "px4", "px8"};
   private static final int NM = METRIC.length;
   private static final long[][][] m = new long[2][NP][NM];
   private static final long[] t0 = new long[NP];
   private static final int[] n0 = new int[NP];

   // counters (any thread), per phase
   public static final int C_SQ_ITEMS = 0, C_SQ_CORPSES = 1, C_SQ_SHADOWS = 2; // squares the three walks visit (C_SQ_ITEMS + VisCull's walk index)
   public static final int C_OFF_ITEMS = 3, C_OFF_CORPSES = 4, C_OFF_SHADOWS = 5; // of them wholly outside the view (VisCull.squareOff)
   public static final int C_CULL_ITEMS = 6, C_CULL_CORPSES = 7, C_CULL_SHADOWS = 8; // of them skipped by visSquareCull
   public static final int C_SPLASH = 9, C_SPLASH_OFF = 10, C_SPLASH_CULLED = 11, C_SPLASH_IDLE = 12, C_SPLASH_PASSES = 13;
   public static final int C_ITEM = 14, C_ITEM_TINY = 15, C_ITEM_CULLED = 16, C_ITEM_CULLED_PX2 = 17;
   public static final int C_TREE = 18, C_TREE_HIDDEN = 19, C_TREE_CULLED = 20;
   public static final int C_CHECK_QUADS = 21, C_CHECK_ONSCREEN = 22, C_CHECK_GENERIC = 23;
   public static final int C_TL_LISTED = 24, C_TL_PASSED = 25, C_TL_OBJ = 26, C_TL_OBJ_ALPHA0 = 27, C_TL_OBJ_TREE = 28;
   public static final int C_MOVING_LIST = 29, C_MOVING_ON = 30;
   public static final int C_ATTACH_LISTED = 31, C_ATTACH_PASSED = 32, C_FLIES_LISTED = 33, C_FLIES_PASSED = 34;
   public static final int C_CHECK_OBJ = 35, C_CHECK_OBJ_NEAR = 36; // devVisCheck: objects of skipped squares placed at their own position, and those near the view (must be 0)
   public static final int C_BATCH_KEPT = 37, C_BATCH_SET = 38, C_CHECK_BATCH = 39, C_CHECK_BATCH_DIFF = 40; // visSplashBatch: splashes that kept / set the state; devVisCheck
   private static final String[] COUNTER = {"sqItems", "sqCorpses", "sqShadows", "offItems", "offCorpses", "offShadows", "cullItems", "cullCorpses", "cullShadows",
      "splash", "splashOff", "splashCulled", "splashIdleSkips", "splashPasses", "item", "itemTiny", "itemCulled", "itemCulledPx2", "tree", "treeHidden",
      "treeCulled", "checkQuads", "checkOnScreen", "checkGeneric", "tlListed", "tlPassed", "tlObj", "tlObjAlpha0", "tlObjTree", "movingList", "movingOn",
      "attachListed", "attachPassed", "fliesListed", "fliesPassed", "checkObjects", "checkObjNear", "batchKept", "batchSet", "checkBatch", "checkBatchDiff"};
   private static final int NC = COUNTER.length;
   private static final AtomicLongArray c = new AtomicLongArray(2 * NC);

   // gauges: sums over the samples of the cell's per-frame update lists (level 2, every 64 frames)
   // (level 1 and up, every frame) the weather mask's squares and the view's area in floor squares: the share of the view
   // the precipitation mask hides, i.e. the ceiling of a rain cull under roofs / indoors (MoreCulling rain culling)
   private static final int G_SAMPLES = 0, G_PIO = 1, G_PIO_ON = 2, G_STATIC = 3, G_STATIC_ON = 4, G_WORLD_ITEMS = 5, G_WORLD_ITEMS_ON = 6, G_ITEMS = 7, G_OBJECTS = 8,
      G_FRAMES = 9, G_MASK_SQ = 10, G_VIEW_SQ = 11, G_PRECIP_FRAMES = 12;
   private static final String[] GAUGE = {"samples", "processIsoObject", "processIsoObjectOnScreen", "staticUpdaters", "staticUpdatersOnScreen",
      "processWorldItems", "processWorldItemsOnScreen", "processItems", "cellObjects", "frames", "fxMaskSquares", "viewSquares", "precipFrames"};
   private static final long[] g = new long[GAUGE.length];
   private static final HashMap<String, long[]> classes = new HashMap<>(); // processIsoObject + static updaters by class: {count, on screen}

   private static final long[] frames = new long[2];
   private static volatile Thread gameThread;
   private static long lastWrite;
   private static java.io.Writer out;
   private static boolean failed;
   private static int rows;

   /** Game thread, once a frame before the passes (FBORenderCell.performRenderTiles). */
   public static void frame() {
      if (!ON) {
         return;
      }
      gameThread = Thread.currentThread();
      frames[VisAb.phase1()]++;
      try {
         g[G_FRAMES]++;
         g[G_MASK_SQ] += zombie.iso.weather.fx.WeatherFxMask.pzoptMaskCount(IsoCamera.frameState.playerIndex);
         // a floor square's diamond covers 128 x 64 / 2 offscreen pixels
         g[G_VIEW_SQ] += (long)IsoCamera.frameState.offscreenWidth * IsoCamera.frameState.offscreenHeight / 4096L;
         zombie.iso.weather.fx.IsoWeatherFX fx = zombie.iso.IsoWorld.instance.getCell() == null ? null : zombie.iso.IsoWorld.instance.getCell().getWeatherFX();
         if (fx != null && fx.hasPrecipitationToRender()) {
            g[G_PRECIP_FRAMES]++;
         }
      } catch (Throwable t) {
         // census only
      }
      if (SCAN && (frames[0] + frames[1]) % 64L == 0L) {
         sampleLists();
      }
      long now = System.currentTimeMillis();
      if (now - lastWrite >= 500L) {
         lastWrite = now;
         write(now);
      }
   }

   /** Game thread: a pass starts. */
   public static void begin(int pass) {
      if (!ON || Thread.currentThread() != gameThread) {
         return;
      }
      if (SCAN) {
         n0[pass] = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
      }
      t0[pass] = System.nanoTime();
   }

   /** Game thread: the pass that began ends (its entries are scanned after the timer stops). */
   public static void end(int pass) {
      if (!ON || Thread.currentThread() != gameThread || t0[pass] == 0L) {
         return;
      }
      long[] mm = m[VisAb.phase1()][pass];
      mm[M_NS] += System.nanoTime() - t0[pass];
      mm[M_CALLS]++;
      t0[pass] = 0L;
      if (SCAN) {
         scan(mm, n0[pass]);
      }
   }

   /** The entries the frame's sprite list holds now (game thread). */
   static int entries() {
      return SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
   }

   private static void scan(long[] mm, int from) {
      GenericSpriteRenderState st = SpriteRenderer.instance.states.getPopulatingActiveState();
      int n = st.numSprites;
      TextureDraw[] s = st.sprite;
      float w = IsoCamera.frameState.offscreenWidth, h = IsoCamera.frameState.offscreenHeight;
      float zoom = IsoCamera.frameState.zoom <= 0.0F ? 1.0F : IsoCamera.frameState.zoom;
      for (int i = Math.max(0, from); i < n; i++) {
         TextureDraw d = s[i];
         if (d == null) {
            continue;
         }
         mm[M_ENT]++;
         if (d.type == TextureDraw.Type.glDraw) {
            float minX = Math.min(Math.min(d.x0, d.x1), Math.min(d.x2, d.x3)), maxX = Math.max(Math.max(d.x0, d.x1), Math.max(d.x2, d.x3));
            float minY = Math.min(Math.min(d.y0, d.y1), Math.min(d.y2, d.y3)), maxY = Math.max(Math.max(d.y0, d.y1), Math.max(d.y2, d.y3));
            mm[M_QUADS]++;
            if (maxX <= 0.0F || maxY <= 0.0F || minX >= w || minY >= h) {
               mm[M_OFF]++;
            } else if (minX < 0.0F || minY < 0.0F || maxX > w || maxY > h) {
               mm[M_PART]++;
            }
            float px = Math.max(maxX - minX, maxY - minY) / zoom;
            if (px <= 1.0F) {
               mm[M_PX1]++;
            } else if (px <= 2.0F) {
               mm[M_PX2]++;
            } else if (px <= 4.0F) {
               mm[M_PX4]++;
            } else if (px <= 8.0F) {
               mm[M_PX8]++;
            }
         } else if (d.type == TextureDraw.Type.DrawModel) {
            mm[M_GENERIC]++;
         }
      }
   }

   /** Any thread: add to a counter of the current phase. */
   public static void count(int counter, long n) {
      if (ON) {
         c.addAndGet(VisAb.phase1() * NC + counter, n);
      }
   }

   private static void sampleLists() {
      try {
         zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
         if (cell == null) {
            return;
         }
         g[G_SAMPLES]++;
         ArrayList<IsoObject> pio = cell.getProcessIsoObjects();
         g[G_PIO] += pio.size();
         g[G_PIO_ON] += tally(pio, "pio:");
         ArrayList<IsoObject> su = cell.getStaticUpdaterObjectList();
         g[G_STATIC] += su.size();
         g[G_STATIC_ON] += tally(su, "static:");
         ArrayList<zombie.iso.objects.IsoWorldInventoryObject> wi = cell.getProcessWorldItems();
         g[G_WORLD_ITEMS] += wi.size();
         int on = 0;
         for (int i = 0; i < wi.size(); i++) {
            IsoGridSquare sq = wi.get(i) == null ? null : wi.get(i).getSquare();
            if (sq != null && sq.IsOnScreen()) {
               on++;
            }
         }
         g[G_WORLD_ITEMS_ON] += on;
         g[G_ITEMS] += cell.getProcessItems().size();
         g[G_OBJECTS] += cell.getObjectList().size();
      } catch (Throwable t) {
         Log.warn("vis census: list sample failed: " + t);
      }
   }

   private static int tally(ArrayList<IsoObject> list, String prefix) {
      int on = 0;
      for (int i = 0; i < list.size(); i++) {
         IsoObject o = list.get(i);
         if (o == null) {
            continue;
         }
         IsoGridSquare sq = o.getSquare();
         boolean vis = sq != null && sq.IsOnScreen();
         if (vis) {
            on++;
         }
         long[] k = classes.computeIfAbsent(prefix + o.getClass().getSimpleName(), x -> new long[2]);
         k[0]++;
         if (vis) {
            k[1]++;
         }
      }
      return on;
   }

   private static void write(long now) {
      if (failed) {
         return;
      }
      try {
         StringBuilder sb = new StringBuilder(4096);
         if (out == null) {
            java.io.File f = new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-vis.out");
            out = new java.io.BufferedWriter(new java.io.FileWriter(f, false));
            sb.append("# pzopt vis census level ").append(LEVEL).append(": cumulative values, one row every 500 ms; .0 = off half, .1 = on half (or no alternation)\n");
            sb.append("# cols: epoch_ms f.0 f.1");
            for (int p = 0; p < NP; p++) {
               for (int k = 0; k < NM; k++) {
                  sb.append(' ').append(PASS[p]).append('.').append(METRIC[k]).append(".0 ").append(PASS[p]).append('.').append(METRIC[k]).append(".1");
               }
            }
            for (int k = 0; k < NC; k++) {
               sb.append(" c.").append(COUNTER[k]).append(".0 c.").append(COUNTER[k]).append(".1");
            }
            for (int k = 0; k < GAUGE.length; k++) {
               sb.append(" g.").append(GAUGE[k]);
            }
            sb.append('\n');
         }
         sb.append(now).append(' ').append(frames[0]).append(' ').append(frames[1]);
         for (int p = 0; p < NP; p++) {
            for (int k = 0; k < NM; k++) {
               sb.append(' ').append(m[0][p][k]).append(' ').append(m[1][p][k]);
            }
         }
         for (int k = 0; k < NC; k++) {
            sb.append(' ').append(c.get(k)).append(' ').append(c.get(NC + k));
         }
         for (int k = 0; k < GAUGE.length; k++) {
            sb.append(' ').append(g[k]);
         }
         sb.append('\n');
         if (SCAN && ++rows % 20 == 0 && !classes.isEmpty()) {
            sb.append("# classes (count / on screen, summed over ").append(g[G_SAMPLES]).append(" samples):");
            classes.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).limit(16)
               .forEach(e -> sb.append(' ').append(e.getKey()).append('=').append(e.getValue()[0]).append('/').append(e.getValue()[1]));
            sb.append('\n');
         }
         out.write(sb.toString());
         out.flush();
      } catch (Throwable t) {
         failed = true;
         Log.warn("vis census: " + t);
      }
   }
}
