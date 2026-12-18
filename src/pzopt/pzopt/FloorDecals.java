package pzopt;

import java.util.concurrent.ConcurrentHashMap;
import zombie.core.textures.Texture;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoPuddles;
import zombie.iso.IsoPuddlesGeometry;
import zombie.iso.sprite.IsoSprite;

/**
 * floorDecalsPerFrame (2026-10-05, the maintainer: "manholes flicker zoomed out all the way, walking in the rain"). Stock draws
 * Translucent tiles per frame, after the puddles, so a manhole cover or a drain lying in a puddle always covers the water. Baked
 * (translucentTilesInChunkTexture), the cover sits in the chunk texture under the puddle pass, which is depth-tested against it:
 * the cover's object depth lies within the puddle's 1e-4 lift over the floor, and the puddle and the cover traded places in
 * horizontal bands that moved with the camera's sub-pixel offset (runs manhole-*, street_decoration_01_15). A tile lies on the
 * floor when its sprite's opaque rectangle fits in the floor diamond at the bottom of the tile (the diamond is half the tile's
 * width high), with a sixteenth of the width above it for a rim; those stay per frame as in stock on squares that draw
 * puddles (the rest stay baked: +200 tile draws a frame on the spin route when every floor-lying tile went per frame). The
 * sprite answer is cached once its texture's size is known.
 *
 * <p>The square's puddle geometry says where puddles may stand, not whether it is wet, so the decals stay per frame in dry weather
 * too, when no puddle is drawn. floorDecalsDry bakes them while the puddle pass draws nothing.
 */
public final class FloorDecals {
   private FloorDecals() {
   }

   private static final ConcurrentHashMap<IsoSprite, Boolean> cache = new ConcurrentHashMap<>(); // IsoSprite keeps Object's identity equals / hashCode
   private static final int LOG_MAX = 24;
   private static int logged;

   /** floorDecalsDry: no puddle is drawn anywhere now, so floor decals bake. Written on the game thread at a frame's start, read by the bakes (and their workers) after it. */
   private static volatile boolean dryNow;
   private static int stateFrame = Integer.MIN_VALUE;
   private static final boolean[] seen = new boolean[4]; // per player: the state its textures were last told of
   /** devGtAlternate with floorDecalsDry in its keys: the off half keeps them per frame (use a period of seconds: a switch re-bakes the textures). */
   private static final boolean ALTERNATED = Config.DEV_GT_ALTERNATE > 0 && ("," + Config.DEV_GT_ALTERNATE_KEYS + ",").contains(",floorDecalsDry,");
   static long flips; // times the weather changed it

   /**
    * floorDecalsDry (2026-12-11), once a frame and player before the world's bakes: true when the puddles came or dried up
    * since this player's last frame, i.e. the textures must re-bake. {@code IsoPuddles.shouldRenderPuddles} is stock's own
    * gate of the puddle pass (wet ground or standing water not zero, shaders on, the puddle option not "none"), and the
    * low puddle quality, which bakes the puddles into the textures, counts as wet too.
    */
   public static boolean weather(int playerIndex) {
      if (!Config.FLOOR_DECALS_DRY) {
         return false;
      }
      int frame = IsoCamera.frameState.frameCount;
      if (frame != stateFrame) {
         stateFrame = frame;
         boolean dry = !IsoPuddles.getInstance().shouldRenderPuddles() && !(ALTERNATED && GtAb.offPhase1());
         if (dry != dryNow) {
            dryNow = dry;
            flips++;
            if (!ALTERNATED) Log.info("floor decals: " + (dry ? "no puddles drawn, they bake into the chunk textures" : "puddles drawn, they stay per frame") + " (change " + flips + ")");
         }
      }
      return changed(playerIndex, dryNow);
   }

   static boolean changed(int playerIndex, boolean dry) {
      if (seen[playerIndex] == dry) {
         return false;
      }
      seen[playerIndex] = dry;
      return true;
   }

   /**
    * A Translucent tile lying on the floor of a square that draws puddles: the stock bake walk's puddle test (floor, puddle
    * geometry that renders; FBORenderCell caches the square's puddles with it). Indoor litter and pieces on floorless roof
    * squares stay baked: no puddle is drawn over them.
    */
   public static boolean underPuddles(IsoObject object, IsoSprite sprite) {
      if (dryNow || !onFloor(sprite)) {
         return false;
      }
      IsoGridSquare square = object.square;
      if (square == null || square.getFloor() == null) {
         return false;
      }
      IsoPuddlesGeometry puddles = square.getPuddles();
      return puddles != null && puddles.shouldRender();
   }

   public static boolean onFloor(IsoSprite sprite) {
      long t = Ds.COST ? Ds.costBegin(Ds.S_SPRITE_FLAGS) : 0L;
      boolean f;
      if (Ds.spriteFlagsOn()) { // dsSpriteFlags: the answer stands on the sprite
         byte k = sprite.pzoptOnFloor;
         f = k != 0 ? k == 2 : onFloorMapped(sprite);
         if (Ds.CHECK && k != 0) {
            Ds.checkSame(Ds.F_SPRITE_FLAGS, cache.get(sprite), f ? Boolean.TRUE : Boolean.FALSE, "floor decal");
         }
      } else {
         f = onFloorMapped(sprite);
      }
      if (Ds.COST) Ds.costEnd(Ds.S_SPRITE_FLAGS, t);
      return f;
   }

   private static boolean onFloorMapped(IsoSprite sprite) {
      Boolean floor = cache.get(sprite);
      if (floor == null) {
         floor = compute(sprite);
         if (floor == null) {
            BakeRecord.unsure(); // bakeRecordParallel: a worker's render-info pass ahead of the bake may not know what the bake's time knows
            return false; // texture size not known yet: baked this time, asked again at the next layer calculation
         }
         cache.put(sprite, floor);
         sprite.pzoptOnFloor = (byte)(floor ? 2 : 1); // dsSpriteFlags
         if (floor && logged < LOG_MAX) {
            logged++;
            Log.info("floor decals: " + sprite.name + " stays per frame (lies on the floor, puddles draw under it as in stock)");
         }
      }
      return floor;
   }

   private static Boolean compute(IsoSprite sprite) {
      Texture t = sprite.getTextureForFrame(0, IsoDirections.N);
      if (t == null) {
         return Boolean.FALSE;
      }
      int w = t.getWidthOrig();
      int h = t.getHeightOrig();
      int th = t.getHeight();
      if (w <= 0 || h <= 0 || th <= 0) {
         return null;
      }
      float top = t.getOffsetY();
      return top >= h - w / 2.0F - w / 16.0F && top + th <= h;
   }
}
