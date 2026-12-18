package zombie.randomizedWorld.randomizedBuilding;

import zombie.UsedFromLua;
import zombie.core.random.Rand;
import zombie.core.stash.StashSystem;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.SpawnPoints;

@UsedFromLua
public final class RBBurnt extends RandomizedBuildingBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedBuilding.RBBurnt"); // pzopt
   }

   @Override
   public void randomizeBuilding(BuildingDef def) {
      def.alarmed = false;
      def.setHasBeenVisited(true);
      IsoCell cell = IsoWorld.instance.currentCell;

      for (int x = def.x - 1; x < def.x2 + 1; x++) {
         for (int y = def.y - 1; y < def.y2 + 1; y++) {
            boolean pzoptLevels = pzopt.LoopAb.on(pzopt.LoopAb.I_E12); // pzopt: loops=E12
            for (int z = pzopt.ColumnLevels.from(pzoptLevels, x, y); z < pzopt.ColumnLevels.to(pzoptLevels, x, y, 31); z++) { // pzopt: loops=E12
               IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq != null && Rand.Next(100) < 90) {
                  sq.Burn(false);
               }
            }
         }
      }

      def.setAllExplored(true);
      def.alarmed = false;
   }

   @Override
   public boolean isValid(BuildingDef def, boolean force) {
      if (!super.isValid(def, force)) {
         return false;
      } else if (def.getRooms().size() > 20) {
         return false;
      } else if (SpawnPoints.instance.isSpawnBuilding(def)) {
         this.debugLine = "Spawn houses are invalid";
         return false;
      } else if (StashSystem.isStashBuilding(def)) {
         this.debugLine = "Stash buildings are invalid";
         return false;
      } else {
         return true;
      }
   }

   public RBBurnt() {
      this.name = "Burnt";
      this.setChance(3);
   }
}
