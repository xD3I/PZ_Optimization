package zombie.randomizedWorld.randomizedBuilding;

import java.util.ArrayList;
import zombie.UsedFromLua;
import zombie.characters.IsoZombie;
import zombie.characters.SurvivorDesc;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;

@UsedFromLua
public final class RBJoanHartford extends RandomizedBuildingBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedBuilding.RBJoanHartford"); // pzopt
   }

   @Override
   public void randomizeBuilding(BuildingDef def) {
      IsoCell cell = IsoWorld.instance.currentCell;

      for (int x = def.x - 1; x < def.x2 + 1; x++) {
         for (int y = def.y - 1; y < def.y2 + 1; y++) {
            boolean pzoptLevels = pzopt.LoopAb.on(pzopt.LoopAb.I_E12); // pzopt: loops=E12
            for (int z = pzopt.ColumnLevels.from(pzoptLevels, x, y); z < pzopt.ColumnLevels.to(pzoptLevels, x, y, 31); z++) { // pzopt: loops=E12
               IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq != null && this.roomValid(sq)) {
                  RBBasic.doOfficeStuff(sq);
               }
            }
         }
      }

      RoomDef room = def.getRoom("joanstudio");
      ArrayList<IsoZombie> zeds = this.addZombies(def, 1, "Joan", 100, room);
      if (zeds != null && !zeds.isEmpty()) {
         IsoZombie joan = zeds.getFirst();
         if (joan != null) {
            joan.getHumanVisual().setSkinTextureIndex(1);
            SurvivorDesc desc = joan.getDescriptor();
            if (desc != null) {
               desc.setForename("Joan");
               desc.setSurname("Hartford");
               InventoryItem pressID = InventoryItemFactory.CreateItem("Base.PressID");
               if (pressID != null) {
                  pressID.nameAfterDescriptor(desc);
                  joan.addItemToSpawnAtDeath(pressID);
               }
            }
         }
      }
   }

   public boolean roomValid(IsoGridSquare sq) {
      return sq.getRoom() != null && "joanstudio".equals(sq.getRoom().getName());
   }

   @Override
   public boolean isValid(BuildingDef def, boolean force) {
      return def.getRoom("joanstudio") != null;
   }

   public RBJoanHartford() {
      this.name = "JoanHartford";
      this.reallyAlwaysForce = true;
      this.setAlwaysDo(true);
   }
}
