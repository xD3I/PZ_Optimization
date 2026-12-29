package pzopt;

import zombie.core.PerformanceSettings;
import zombie.iso.IsoCamera;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWindowFrame;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteGrid;
import zombie.iso.weather.fog.ImprovedFog;

/**
 * What stands before the liquid rain (2026-12-29, Discord: rain over wall cabinets and closed curtains). The game draws a see-through tile each frame,
 * back to front and without writing its depth; the rain is drawn after all of them and saw nothing there. While it rains (or a pane is wet):
 * <ul>
 * <li>a closed curtain on our side of its window, the wall cabinets and the solid ones among the see-through tiles (roofs, signs) write the depth
 * they are drawn with, as they do when they are baked: rain, splashes and window water behind them stay behind them;</li>
 * <li>with the see-through tiles drawn each frame (translucentTilesInChunkTexture off, or fog) the water on a window is drawn right after its window
 * and not after all of them (LiquidGlass.end), so that whatever is drawn later covers it: roofs, signs, cabinets.</li>
 * </ul>
 */
public final class LiquidFront {
   private LiquidFront() {
   }

   private static volatile boolean wet, fog; // game thread, before the world is drawn; read by the recording threads

   static void frame(boolean on) {
      wet = on && Config.LIQUID_FRONT;
      fog = wet && PerformanceSettings.fogQuality != 2 && ImprovedFog.getBaseAlpha() > 0F;
   }

   /** IsoSprite, a tile with a depth map in the pass of the see-through tiles: whether it leaves its depth. */
   public static boolean writes(IsoObject o, IsoSprite s) {
      if (!wet || o == null || o.sprite != s || (s.depthFlags & 6) == 0 || o.getAlpha(IsoCamera.frameState.playerIndex) < 0.99F) {
         return false; // (a roof or wall fading away hides nothing)
      }
      if (fog && (o.square == null || o.square.getRoom() == null)) {
         return false; // (the fog is tested against the depth: poles and wires would stand black in it, FogTiles)
      }
      if (o instanceof IsoCurtain c) {
         return !c.IsOpen() && (c.getType() == IsoObjectType.curtainN || c.getType() == IsoObjectType.curtainW);
      }
      return (s.depthFlags & 4) != 0 || solid(o, s);
   }

   /** What translucentTilesInChunkTexture bakes with its depth (FBORenderCell.pzoptPerFrameTranslucentTile): roofs, signs, shelves; no glass. */
   private static boolean solid(IsoObject o, IsoSprite s) {
      if (o instanceof IsoWindow || o instanceof IsoWindowFrame || o instanceof IsoDoor || o instanceof IsoTree || o instanceof IsoThumpable t && (t.isWindow() || t.isDoor())) {
         return false;
      }
      IsoSpriteGrid g = s.getSpriteGrid();
      return (g == null || g.getWidth() * g.getHeight() <= 1) && !GlassTiles.isGlass(s) && !Mirrors.perFrame(s) && !FloorDecals.underPuddles(o, s) && !s.getProperties().has(IsoFlagType.HasLightOnSprite);
   }

   /** The water on a window is drawn at its window's place. */
   static boolean inPlace() {
      return Config.LIQUID_FRONT && (!Config.TRANSLUCENT_TILES_IN_CHUNK_TEXTURE || FogTiles.perFrame());
   }
}
