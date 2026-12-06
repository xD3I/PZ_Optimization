package pzopt;

import zombie.core.SpriteRenderer;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoUtils;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWorldInventoryObject;

/**
 * The visibility culls of the mc-visible package (2026-12-05, "only what can be seen is animated, walked and drawn"; every
 * key off by default, findings in docs/findings-mc-visible-2026-12-05.md):
 * <ul>
 * <li>{@code visSquareCull}: the per-frame walks of world items, corpses and corpse shadows test the chunk level only, so
 * every listed square of a chunk that touches the view is drawn. A square wholly outside the view (with margins wider than
 * the stock square test, see {@link #squareOff}) is skipped.
 * <li>{@code visSplashCull}: a rain splash whose quad lies wholly outside the view is not drawn. The test runs on the quad
 * itself after the stock random offsets were taken, so the random stream and the square's state are the stock ones.
 * <li>{@code visSplashIdle}: the rain-splash walk (every on-screen chunk level, every frame) is skipped once it has not
 * rained for 600 frames.
 * <li>{@code visItemMinPx}: a world item under N screen pixels at the current zoom is not drawn (changes the picture).
 * <li>{@code visTreeCull}: a baked tree with N of the six squares in front of it holding a tree at least as large is left
 * out of the bake (changes the picture).
 * </ul>
 * {@code devVisCheck}: the first two draw what they would skip and count the quads of it that touch the screen.
 */
public final class VisCull {
   private VisCull() {
   }

   private static final boolean SQUARE = Config.VIS_SQUARE_CULL, SPLASH = Config.VIS_SPLASH_CULL, SPLASH_IDLE = Config.VIS_SPLASH_IDLE;
   private static final int ITEM_PX = Config.VIS_ITEM_MIN_PX, TREE = Config.VIS_TREE_CULL;
   private static final boolean CHECK = Config.DEV_VIS_CHECK;
   /** The walks of {@link #squareBegin}: world items, corpses, corpse shadows. */
   public static final int WALK_ITEMS = 0, WALK_CORPSES = 1, WALK_SHADOWS = 2;

   // margins of the square test, in offscreen pixels around the square's screen point (the top corner of its floor diamond,
   // which spans 64 to each side and 64 down): a corpse lies up to a tile beyond its square, an item stands up to a level
   // (192) above the floor and its sprite reaches about a tile further
   static final float MARGIN_X = 256.0F, MARGIN_BELOW = 256.0F, MARGIN_ABOVE = 384.0F;

   private static int checkFrom = -1;
   private static int checkLogged;

   /** The square's content lies wholly outside the view (game thread, during the world render). */
   static boolean squareOff(IsoGridSquare sq) {
      IsoCamera.FrameState fs = IsoCamera.frameState;
      float sx = IsoUtils.XToScreen(sq.x, sq.y, sq.z, 0) - fs.offX;
      float sy = IsoUtils.YToScreen(sq.x, sq.y, sq.z, 0) - fs.offY;
      return sx + MARGIN_X <= 0.0F || sx - MARGIN_X >= fs.offscreenWidth || sy + MARGIN_BELOW <= 0.0F || sy - MARGIN_ABOVE >= fs.offscreenHeight;
   }

   static boolean rectOff(float x0, float y0, float x1, float y1) {
      IsoCamera.FrameState fs = IsoCamera.frameState;
      return x1 <= 0.0F || y1 <= 0.0F || x0 >= fs.offscreenWidth || y0 >= fs.offscreenHeight;
   }

   /**
    * A per-frame walk is about to draw a listed square: 0 = draw it as stock, 1 = skip it (wholly outside the view),
    * 2 = devVisCheck: it would be skipped, draw it and call {@link #checkEnd}.
    */
   public static int squareBegin(IsoGridSquare sq, int walk) {
      boolean active = SQUARE && VisAb.on(VisAb.SQUARE) && Overrides.enabled();
      if (!active && !VisCensus.SCAN || sq == null) {
         return 0;
      }
      VisCensus.count(VisCensus.C_SQ_ITEMS + walk, 1L);
      if (!squareOff(sq)) {
         return 0;
      }
      VisCensus.count(VisCensus.C_OFF_ITEMS + walk, 1L);
      if (!active) {
         return 0;
      }
      VisCensus.count(VisCensus.C_CULL_ITEMS + walk, 1L);
      if (CHECK) {
         checkObjects(sq, walk);
         checkFrom = VisCensus.entries();
         return 2;
      }
      return 1;
   }

   // devVisCheck for model draws (items and corpses draw models, which carry no screen rectangle): each object of a skipped
   // square is placed at its own world position (not its square's) and must lie farther outside the view than a model can
   // reach: an item model about a square (64 px each side, up to 128 above), a corpse two squares (128 px, 128 above)
   static final float CHECK_ITEM_R = 64.0F, CHECK_ITEM_UP = 128.0F, CHECK_BODY_R = 128.0F, CHECK_BODY_UP = 128.0F;

   private static void checkObjects(IsoGridSquare sq, int walk) {
      if (walk == WALK_ITEMS) {
         java.util.ArrayList<IsoWorldInventoryObject> items = sq.getWorldObjects();
         for (int i = 0; i < items.size(); i++) {
            IsoWorldInventoryObject o = items.get(i);
            if (o != null) {
               checkPoint(o.getWorldPosX(), o.getWorldPosY(), o.getWorldPosZ(), CHECK_ITEM_R, CHECK_ITEM_UP, "item", sq);
            }
         }
      } else {
         java.util.ArrayList<zombie.iso.IsoMovingObject> objs = sq.getStaticMovingObjects();
         for (int i = 0; i < objs.size(); i++) {
            zombie.iso.IsoMovingObject o = objs.get(i);
            if (o instanceof zombie.iso.objects.IsoDeadBody) {
               checkPoint(o.getX(), o.getY(), o.getZ(), CHECK_BODY_R, CHECK_BODY_UP, walk == WALK_CORPSES ? "corpse" : "corpse shadow", sq);
            }
         }
      }
   }

   private static void checkPoint(float x, float y, float z, float r, float up, String what, IsoGridSquare sq) {
      IsoCamera.FrameState fs = IsoCamera.frameState;
      float sx = IsoUtils.XToScreen(x, y, z, 0) - fs.offX;
      float sy = IsoUtils.YToScreen(x, y, z, 0) - fs.offY;
      VisCensus.count(VisCensus.C_CHECK_OBJ, 1L);
      if (!rectOff(sx - r, sy - up, sx + r, sy + r)) {
         VisCensus.count(VisCensus.C_CHECK_OBJ_NEAR, 1L);
         if (checkLogged++ < 20) {
            Log.warn("vis check: a skipped " + what + " square holds an object near the view: square " + sq.x + "," + sq.y + "," + sq.z + " object at " + x + "," + y + "," + z
               + " screen " + sx + "," + sy + " view " + fs.offscreenWidth + "x" + fs.offscreenHeight);
         }
      }
   }

   /** devVisCheck: what was drawn since the matching begin would have been skipped; count its quads that touch the screen. */
   public static void checkEnd(String what, IsoGridSquare sq) {
      int from = checkFrom;
      checkFrom = -1;
      if (from < 0) {
         return;
      }
      GenericSpriteRenderState st = SpriteRenderer.instance.states.getPopulatingActiveState();
      TextureDraw[] s = st.sprite;
      for (int i = from; i < st.numSprites; i++) {
         TextureDraw d = s[i];
         if (d == null) {
            continue;
         }
         if (d.type == TextureDraw.Type.glDraw) {
            float minX = Math.min(Math.min(d.x0, d.x1), Math.min(d.x2, d.x3)), maxX = Math.max(Math.max(d.x0, d.x1), Math.max(d.x2, d.x3));
            float minY = Math.min(Math.min(d.y0, d.y1), Math.min(d.y2, d.y3)), maxY = Math.max(Math.max(d.y0, d.y1), Math.max(d.y2, d.y3));
            VisCensus.count(VisCensus.C_CHECK_QUADS, 1L);
            if (!rectOff(minX, minY, maxX, maxY)) {
               VisCensus.count(VisCensus.C_CHECK_ONSCREEN, 1L);
               if (checkLogged++ < 20) {
                  Log.warn("vis check: a skipped " + what + " square would draw on screen: square " + (sq == null ? "-" : sq.x + "," + sq.y + "," + sq.z) + " quad x " + minX + ".." + maxX
                     + " y " + minY + ".." + maxY + " view " + IsoCamera.frameState.offscreenWidth + "x" + IsoCamera.frameState.offscreenHeight);
               }
            }
         } else if (d.type == TextureDraw.Type.DrawModel) {
            VisCensus.count(VisCensus.C_CHECK_GENERIC, 1L);
         }
      }
   }

   /**
    * IsoGridSquare.renderRainSplash, with the splash quad known (after the stock random offsets): 0 = draw it, 1 = skip it
    * (wholly outside the view), 2 = devVisCheck: draw it and call {@link #checkEnd}.
    */
   public static int splash(float x, float y, float w, float h) {
      boolean active = SPLASH && VisAb.on(VisAb.SPLASH) && Overrides.enabled();
      if (!active && !VisCensus.SCAN) {
         return 0;
      }
      VisCensus.count(VisCensus.C_SPLASH, 1L);
      // 64 beyond the quad: the texture's own offsets inside its frame
      if (!rectOff(x - 64.0F, y - 64.0F, x + w + 64.0F, y + h + 64.0F)) {
         return 0;
      }
      VisCensus.count(VisCensus.C_SPLASH_OFF, 1L);
      if (!active) {
         return 0;
      }
      VisCensus.count(VisCensus.C_SPLASH_CULLED, 1L);
      if (CHECK) {
         checkFrom = VisCensus.entries();
         return 2;
      }
      return 1;
   }

   private static int dryStamp = -1;
   private static int dryFrames;

   /** FBORenderCell.renderRainSplashes (once per level of the frame): true = nothing to update or draw, the walk is skipped. */
   public static boolean splashIdle() {
      if (!SPLASH_IDLE && !VisCensus.ON) {
         return false;
      }
      VisCensus.count(VisCensus.C_SPLASH_PASSES, 1L);
      int fc = IsoCamera.frameState.frameCount;
      if (fc != dryStamp) {
         dryStamp = fc;
         boolean raining = zombie.iso.IsoWorld.instance.currentCell.getRainIntensity() > 0
            || zombie.iso.objects.RainManager.isRaining() && zombie.iso.objects.RainManager.rainIntensity > 0.0F;
         dryFrames = raining ? 0 : Math.min(dryFrames + 1, 1 << 20);
      }
      if (!SPLASH_IDLE || dryFrames < 600 || !VisAb.on(VisAb.SPLASH_IDLE) || !Overrides.enabled()) {
         return false;
      }
      VisCensus.count(VisCensus.C_SPLASH_IDLE, 1L);
      return true;
   }

   // visSplashBatch: the draw-list length right after the last splash's quad, and the frame it was drawn in
   private static final boolean SPLASH_BATCH = Config.VIS_SPLASH_BATCH;
   private static int batchEntries = -1, batchFrame = -1, batchPlayer = -1;
   private static int batchFrom = -1;
   private static final zombie.core.textures.Texture[] splashTex = new zombie.core.textures.Texture[64];

   /** visSplashBatch on for this splash (game thread only: a recording thread never draws splashes). */
   public static boolean splashBatch() {
      return SPLASH_BATCH && VisAb.on(VisAb.SPLASH_BATCH) && Overrides.enabled() && !DrawRecorder.onRecordingThread();
   }

   /** visSplashBatch: the splash texture of frame index {@code frame} (the stock by-name lookup once, then from the array). */
   public static zombie.core.textures.Texture splashTexture(int frame, String name) {
      if (frame < 0 || frame >= splashTex.length) {
         return zombie.core.textures.Texture.getSharedTexture(name);
      }
      zombie.core.textures.Texture t = splashTex[frame];
      if (t == null) {
         t = zombie.core.textures.Texture.getSharedTexture(name);
         splashTex[frame] = t;
      }
      return t;
   }

   /**
    * visSplashBatch, before a splash's shader start and state calls: true = the previous splash's quad is the last entry of
    * this frame's draw list (nothing drew in between), so its shader and GL state still hold and the calls are skipped.
    * With devVisCheck the calls are made anyway and {@link #splashStateEnd} counts any entry they add (must be 0 apart from
    * the shader start).
    */
   public static boolean splashStateKept(int playerIndex) {
      batchFrom = -1;
      if (!splashBatch()) {
         return false;
      }
      int n = VisCensus.entries();
      boolean kept = n == batchEntries && batchFrame == IsoCamera.frameState.frameCount && batchPlayer == playerIndex;
      VisCensus.count(kept ? VisCensus.C_BATCH_KEPT : VisCensus.C_BATCH_SET, 1L);
      if (kept && CHECK) {
         batchFrom = n;
         return false;
      }
      return kept;
   }

   /** devVisCheck: after the state calls a kept splash made anyway (the shader start adds its one entry). */
   public static void splashStateEnd() {
      if (batchFrom < 0) {
         return;
      }
      int added = VisCensus.entries() - batchFrom;
      batchFrom = -1;
      VisCensus.count(VisCensus.C_CHECK_BATCH, 1L);
      if (added != 1) {
         VisCensus.count(VisCensus.C_CHECK_BATCH_DIFF, 1L);
         if (checkLogged++ < 20) {
            Log.warn("vis check: a batched splash's state calls added " + added + " entries (1 expected: the shader start)");
         }
      }
   }

   /** visSplashBatch: after a splash's quad. */
   public static void splashDrawn(int playerIndex) {
      if (!splashBatch()) {
         return;
      }
      batchEntries = VisCensus.entries();
      batchFrame = IsoCamera.frameState.frameCount;
      batchPlayer = playerIndex;
   }

   // visItemMinPx: the size of each item's quads in offscreen pixels (zoom 1), learned from its own draw
   private static final java.util.WeakHashMap<IsoWorldInventoryObject, float[]> itemSize = new java.util.WeakHashMap<>();
   private static int itemFrom = -1;

   /** FBORenderCell.renderWorldInventoryObject, per frame (not a bake): true = under visItemMinPx at this zoom, not drawn. */
   public static boolean itemTiny(IsoWorldInventoryObject o) {
      itemFrom = -1;
      if (ITEM_PX <= 0 || DrawRecorder.onRecordingThread() || !VisAb.on(VisAb.ITEM_PX) || !Overrides.enabled()) {
         return false;
      }
      VisCensus.count(VisCensus.C_ITEM, 1L);
      float[] size = itemSize.get(o);
      if (size == null) {
         itemFrom = VisCensus.entries(); // drawn this time, measured in itemDrawn
         return false;
      }
      float zoom = IsoCamera.frameState.zoom <= 0.0F ? 1.0F : IsoCamera.frameState.zoom;
      if (Math.max(size[0], size[1]) / zoom >= ITEM_PX) {
         return false;
      }
      VisCensus.count(VisCensus.C_ITEM_CULLED, 1L);
      VisCensus.count(VisCensus.C_ITEM_CULLED_PX2, (long)Math.ceil(size[0] * size[1] / (zoom * zoom)));
      return true;
   }

   /** After the item's draw: its quads' bounding box becomes its size (an item drawn as a model, or drawing nothing, is asked again). */
   public static void itemDrawn(IsoWorldInventoryObject o) {
      int from = itemFrom;
      itemFrom = -1;
      if (from < 0) {
         return;
      }
      GenericSpriteRenderState st = SpriteRenderer.instance.states.getPopulatingActiveState();
      TextureDraw[] s = st.sprite;
      float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
      boolean quad = false;
      for (int i = from; i < st.numSprites; i++) {
         TextureDraw d = s[i];
         if (d == null) {
            continue;
         }
         if (d.type == TextureDraw.Type.DrawModel) {
            return;
         }
         if (d.type == TextureDraw.Type.glDraw) {
            quad = true;
            minX = Math.min(minX, Math.min(Math.min(d.x0, d.x1), Math.min(d.x2, d.x3)));
            maxX = Math.max(maxX, Math.max(Math.max(d.x0, d.x1), Math.max(d.x2, d.x3)));
            minY = Math.min(minY, Math.min(Math.min(d.y0, d.y1), Math.min(d.y2, d.y3)));
            maxY = Math.max(maxY, Math.max(Math.max(d.y0, d.y1), Math.max(d.y2, d.y3)));
         }
      }
      if (quad) {
         itemSize.put(o, new float[]{maxX - minX, maxY - minY});
      }
   }

   // the six squares in front of a tree (towards the camera, which looks along -x -y): one and two rows nearer
   private static final int[] FRONT_X = {1, 1, 0, 2, 2, 1}, FRONT_Y = {1, 0, 1, 2, 1, 2};

   /** FBORenderCell.pzoptBakeTrees: true = this tree is left out of the bake (visTreeCull). */
   public static boolean treeHidden(IsoGridSquare sq, IsoTree tree) {
      boolean active = TREE > 0 && VisAb.on(VisAb.TREE) && Overrides.enabled();
      if (!active && !VisCensus.SCAN) {
         return false;
      }
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int size = tree.getSize();
      int n = 0;
      for (int k = 0; k < 6; k++) {
         IsoGridSquare f = cell.getGridSquare(sq.x + FRONT_X[k], sq.y + FRONT_Y[k], sq.z);
         if (f != null && f.has(zombie.iso.SpriteDetails.IsoObjectType.tree)) {
            IsoTree t = f.getTree();
            if (t != null && t.getSize() >= size) {
               n++;
            }
         }
      }
      VisCensus.count(VisCensus.C_TREE, 1L);
      if (n >= (active ? TREE : 4)) {
         VisCensus.count(VisCensus.C_TREE_HIDDEN, 1L);
      }
      if (!active || n < TREE) {
         return false;
      }
      VisCensus.count(VisCensus.C_TREE_CULLED, 1L);
      return true;
   }

   /** A GPU section's name split by the phase of the first alternation group while one of this package's keys alternates. */
   public static String section(String name) {
      if (!Config.GPU_SECTIONS || !VisAb.LISTED1) {
         return name;
      }
      return VisAb.phase1() == 1 ? name + ".von" : name + ".voff";
   }
}
