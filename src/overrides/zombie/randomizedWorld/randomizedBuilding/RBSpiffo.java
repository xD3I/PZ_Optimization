package zombie.randomizedWorld.randomizedBuilding;

import zombie.UsedFromLua;
import zombie.core.random.Rand;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;

@UsedFromLua
public final class RBSpiffo extends RandomizedBuildingBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedBuilding.RBSpiffo"); // pzopt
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
                     if (Rand.NextBool(2) && this.isTableFor3DItems(obj, sq)) {
                        if (Rand.NextBool(2)) {
                           this.addWorldItem("Burger", sq, obj);
                        }

                        if (Rand.NextBool(2)) {
                           this.addWorldItem("Fries", sq, obj);
                        }

                        if (Rand.NextBool(2)) {
                           this.addWorldItem("Ketchup", sq, obj);
                        }

                        if (Rand.NextBool(3)) {
                           this.addWorldItem("PlasticFork", sq, obj);
                        }

                        if (Rand.NextBool(3)) {
                           this.addWorldItem("PlasticKnife", sq, obj);
                        }
                        break;
                     }
                  }
               }
            }
         }
      }
   }

   public boolean roomValid(IsoGridSquare sq) {
      return sq.getRoom() != null && ("spiffo_dining".equals(sq.getRoom().getName()) || "burgerkitchen".equals(sq.getRoom().getName()));
   }

   @Override
   public boolean isValid(BuildingDef def, boolean force) {
      return def.getRoom("spiffo_dining") != null || def.getRoom("burgerkitchen") != null || force;
   }

   public RBSpiffo() {
      this.name = "Spiffo Restaurant";
      this.setAlwaysDo(true);
   }
}
