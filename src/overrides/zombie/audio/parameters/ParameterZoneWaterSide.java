package zombie.audio.parameters;

import zombie.audio.FMODGlobalParameter;
import zombie.audio.FMODParameterUtils;
import zombie.characters.IsoGameCharacter;
import zombie.core.math.PZMath;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;

public final class ParameterZoneWaterSide extends FMODGlobalParameter {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.audio.parameters.ParameterZoneWaterSide"); // pzopt
   }

   private int playerX = -1;
   private int playerY = -1;
   private int distance = 40;

   public ParameterZoneWaterSide() {
      super("ZoneWaterSide");
   }

   @Override
   public float calculateCurrentValue() {
      IsoGameCharacter player = FMODParameterUtils.getFirstListener();
      if (player == null) {
         return 40.0F;
      }

      int playerX = PZMath.fastfloor(player.getX());
      int playerY = PZMath.fastfloor(player.getY());
      if (playerX != this.playerX || playerY != this.playerY) {
         this.playerX = playerX;
         this.playerY = playerY;
         this.distance = this.calculate(player);
         if (this.distance < 40) {
            this.distance = PZMath.clamp(this.distance - 4, 0, 40);
         }
      }

      return this.distance;
   }

   /** pzopt: loops=L37, calculate over the chunks whose centre can be nearer than the 40 squares where the answer ends. */
   private static int pzoptNear(IsoGameCharacter player, IsoChunkMap chunkMap) { // pzopt: loops=L37
      float px = player.getX(); // pzopt: loops=L37
      float py = player.getY(); // pzopt: loops=L37
      int width = IsoChunkMap.chunkGridWidth; // pzopt: loops=L37
      int x0 = Math.max(0, PZMath.fastfloor((px - 45.0F) / 8.0F) - chunkMap.getWorldXMin()); // pzopt: loops=L37
      int y0 = Math.max(0, PZMath.fastfloor((py - 45.0F) / 8.0F) - chunkMap.getWorldYMin()); // pzopt: loops=L37
      int x1 = Math.min(width, PZMath.fastfloor((px + 37.0F) / 8.0F) + 2 - chunkMap.getWorldXMin()); // pzopt: loops=L37
      int y1 = Math.min(width, PZMath.fastfloor((py + 37.0F) / 8.0F) + 2 - chunkMap.getWorldYMin()); // pzopt: loops=L37
      float closestDistSq = Float.MAX_VALUE; // pzopt: loops=L37
      for (int y = y0; y < y1; y++) { // pzopt: loops=L37
         for (int x = x0; x < x1; x++) { // pzopt: loops=L37
            IsoChunk chunk = chunkMap.getChunk(x, y); // pzopt: loops=L37
            if (chunk == null) continue; // pzopt: loops=L37
            float dx = px - (chunk.wx * 8 + 4.0F); // pzopt: loops=L37
            float dy = py - (chunk.wy * 8 + 4.0F); // pzopt: loops=L37
            float distSq = dx * dx + dy * dy; // pzopt: loops=L37
            if (distSq < closestDistSq && chunk.getNumberOfWaterTiles() == 64) closestDistSq = distSq; // pzopt: loops=L37
         } // pzopt: loops=L37
      } // pzopt: loops=L37
      return (int)PZMath.clamp(PZMath.sqrt(closestDistSq), 0.0F, 40.0F); // pzopt: loops=L37
   } // pzopt: loops=L37

   private int calculate(IsoGameCharacter player) {
      if (IsoWorld.instance != null && IsoWorld.instance.currentCell != null && IsoWorld.instance.currentCell.chunkMap[0] != null) {
         IsoChunkMap chunkMap = IsoWorld.instance.currentCell.chunkMap[0];
         boolean pzoptNear = pzopt.LoopAb.on(pzopt.LoopAb.I_L37); // pzopt: loops=L37
         if (pzoptNear && !pzopt.LoopCheck.ON) return pzoptNear(player, chunkMap); // pzopt: loops=L37
         float closestDistSq = Float.MAX_VALUE;

         for (int y = 0; y < IsoChunkMap.chunkGridWidth; y++) {
            for (int x = 0; x < IsoChunkMap.chunkGridWidth; x++) {
               IsoChunk chunk = chunkMap.getChunk(x, y);
               if (chunk != null && chunk.getNumberOfWaterTiles() == 64) {
                  float centerX = chunk.wx * 8 + 4.0F;
                  float centerY = chunk.wy * 8 + 4.0F;
                  float dx = player.getX() - centerX;
                  float dy = player.getY() - centerY;
                  if (dx * dx + dy * dy < closestDistSq) {
                     closestDistSq = dx * dx + dy * dy;
                  }
               }
            }
         }

         if (pzoptNear) pzopt.LoopCheck.count(pzopt.LoopAb.I_L37, pzoptNear(player, chunkMap) == (int)PZMath.clamp(PZMath.sqrt(closestDistSq), 0.0F, 40.0F)); // pzopt: loops=L37
         return (int)PZMath.clamp(PZMath.sqrt(closestDistSq), 0.0F, 40.0F);
      } else {
         return 40;
      }
   }
}
