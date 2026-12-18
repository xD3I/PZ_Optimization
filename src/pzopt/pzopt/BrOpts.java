package pzopt;

import zombie.debug.DebugOptions;

/** Conditions pass (2026-12-17), B509 / B522 / B538: the debug options of the tile shapers, copied once a frame on the game thread. */
public final class BrOpts {
   public static boolean floorLighting = true, wallsLighting = true, noLighting, shoreFade = true, meshCutDown;
   /** Batch 3: B545 one of the three speed options is on, B556 one of the two forced alpha options, B125 full alpha. */
   public static boolean slowMotion, forceAlpha, fullAlpha;

   static {
      refresh(); // the first reader can come before the first frame
   }

   private BrOpts() {
   }

   public static void refresh() {
      DebugOptions o = DebugOptions.instance;
      if (o == null) {
         return;
      }
      var square = o.terrain.renderTiles.isoGridSquare;
      floorLighting = square.floor.lighting.getValue();
      wallsLighting = square.walls.lighting.getValue();
      shoreFade = square.shoreFade.getValue();
      meshCutDown = square.meshCutDown.getValue();
      slowMotion = o.gameTimeSpeedHalf.getValue() || o.gameTimeSpeedQuarter.getValue() || o.gameTimeSpeedEighth.getValue();
      forceAlpha = o.fboRenderChunk.forceAlphaAndTargetOne.getValue() || o.fboRenderChunk.forceAlphaToTarget.getValue();
      fullAlpha = o.terrain.renderTiles.forceFullAlpha.getValue();
      noLighting = o.fboRenderChunk.nolighting.getValue();
   }

   /** check mode: is each copy what the option says now? */
   public static void check(int id) {
      DebugOptions o = DebugOptions.instance;
      var square = o.terrain.renderTiles.isoGridSquare;
      int now = (square.floor.lighting.getValue() ? 1 : 0) | (square.walls.lighting.getValue() ? 2 : 0) | (square.shoreFade.getValue() ? 4 : 0) | (square.meshCutDown.getValue() ? 8 : 0)
         | (o.fboRenderChunk.nolighting.getValue() ? 16 : 0);
      Br.check(id, now, (floorLighting ? 1 : 0) | (wallsLighting ? 2 : 0) | (shoreFade ? 4 : 0) | (meshCutDown ? 8 : 0) | (noLighting ? 16 : 0));
   }
}
