package zombie.randomizedWorld.randomizedBuilding;

import zombie.UsedFromLua;
import zombie.core.random.Rand;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;

@UsedFromLua
public final class RBPileOCrepe extends RandomizedBuildingBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedBuilding.RBPileOCrepe"); // pzopt
   }

   @Override
   public void randomizeBuilding(BuildingDef def) {
      IsoCell cell = IsoWorld.instance.currentCell;

      for (int x = def.x - 1; x < def.x2 + 1; x++) {
         for (int y = def.y - 1; y < def.y2 + 1; y++) {
            boolean pzoptLevels = pzopt.LoopAb.on(pzopt.LoopAb.I_N1); // pzopt: loops=N1
            for (int z = pzopt.ColumnLevels.from(pzoptLevels, x, y); z < pzopt.ColumnLevels.to(pzoptLevels, x, y, 31); z++) { // pzopt: loops=N1
               IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq != null && this.roomValid(sq)) {
                  for (int i = 0; i < sq.getObjects().size(); i++) {
                     IsoObject obj = sq.getObjects().get(i);
                     if (Rand.NextBool(3) && this.isTableFor3DItems(obj, sq)) {
                        if (Rand.Next(0.0F, 100.0F) <= 58.54F) {
                           this.addWorldItem("PancakesRecipe", sq, obj);
                        } else {
                           this.addWorldItem("WafflesRecipe", sq, obj);
                        }

                        if (Rand.NextBool(3)) {
                           this.addWorldItem("Fork", sq, obj);
                        }

                        if (Rand.NextBool(3)) {
                           this.addWorldItem("ButterKnife", sq, obj);
                        }
                     }
                  }
               }
            }
         }
      }
   }

   public boolean roomValid(IsoGridSquare sq) {
      return sq.getRoom() != null && ("pileocrepe".equals(sq.getRoom().getName()) || "kitchen_crepe".equals(sq.getRoom().getName()));
   }

   @Override
   public boolean isValid(BuildingDef def, boolean force) {
      return def.getRoom("pileocrepe") != null || def.getRoom("kitchen_crepe") != null || force;
   }

   public RBPileOCrepe() {
      this.name = "PileOCrepe Restaurant";
      this.setAlwaysDo(true);
   }
}
