package zombie.randomizedWorld.randomizedBuilding;

import java.util.Objects;
import zombie.UsedFromLua;
import zombie.core.properties.IsoPropertyType;
import zombie.core.random.Rand;
import zombie.inventory.ItemPickerJava;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;

@UsedFromLua
public final class RBDorm extends RandomizedBuildingBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedBuilding.RBDorm"); // pzopt
   }

   @Override
   public void randomizeBuilding(BuildingDef def) {
      IsoCell cell = IsoWorld.instance.currentCell;

      for (int x = def.x - 1; x < def.x2 + 1; x++) {
         for (int y = def.y - 1; y < def.y2 + 1; y++) {
            boolean pzoptLevels = pzopt.LoopAb.on(pzopt.LoopAb.I_N1); // pzopt: loops=N1
            for (int z = pzopt.ColumnLevels.from(pzoptLevels, x, y); z < pzopt.ColumnLevels.to(pzoptLevels, x, y, 31); z++) { // pzopt: loops=N1
               IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq != null && this.roomValid(sq) && sq.getObjects().size() <= 3) {
                  for (int i = 0; i < sq.getObjects().size(); i++) {
                     IsoObject obj = sq.getObjects().get(i);
                     if (obj.isTableSurface() && sq.getObjects().size() <= 3 && Rand.NextBool(3)) {
                        IsoDirections facing = this.getFacing(obj.getSprite());
                        if (facing != null) {
                           if (facing == IsoDirections.E) {
                              trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, 0.42F, Rand.Next(0.34F, 0.74F), obj.getSurfaceOffsetNoTable() / 96.0F);
                           }

                           if (facing == IsoDirections.W) {
                              trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, 0.64F, Rand.Next(0.34F, 0.74F), obj.getSurfaceOffsetNoTable() / 96.0F);
                           }

                           if (facing == IsoDirections.N) {
                              trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, Rand.Next(0.44F, 0.64F), 0.67F, obj.getSurfaceOffsetNoTable() / 96.0F);
                           }

                           if (facing == IsoDirections.S) {
                              trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, Rand.Next(0.44F, 0.64F), 0.42F, obj.getSurfaceOffsetNoTable() / 96.0F);
                           }
                        } else {
                           trySpawnStoryItem(
                              RBBasic.getDormClutterItem(), sq, Rand.Next(0.4F, 0.8F), Rand.Next(0.4F, 0.8F), obj.getSurfaceOffsetNoTable() / 96.0F
                           );
                        }

                        if (Rand.NextBool(3)) {
                           if (facing != null) {
                              if (facing == IsoDirections.E) {
                                 trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, 0.42F, Rand.Next(0.34F, 0.74F), obj.getSurfaceOffsetNoTable() / 96.0F);
                              }

                              if (facing == IsoDirections.W) {
                                 trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, 0.64F, Rand.Next(0.34F, 0.74F), obj.getSurfaceOffsetNoTable() / 96.0F);
                              }

                              if (facing == IsoDirections.N) {
                                 trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, Rand.Next(0.44F, 0.64F), 0.67F, obj.getSurfaceOffsetNoTable() / 96.0F);
                              }

                              if (facing == IsoDirections.S) {
                                 trySpawnStoryItem(RBBasic.getDormClutterItem(), sq, Rand.Next(0.44F, 0.64F), 0.42F, obj.getSurfaceOffsetNoTable() / 96.0F);
                              }
                           } else {
                              trySpawnStoryItem(
                                 RBBasic.getDormClutterItem(), sq, Rand.Next(0.4F, 0.8F), Rand.Next(0.4F, 0.8F), obj.getSurfaceOffsetNoTable() / 96.0F
                              );
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   public boolean roomValid(IsoGridSquare sq) {
      return sq.getRoom() != null && "livingroom".equals(sq.getRoom().getName());
   }

   @Override
   public boolean isValid(BuildingDef def, boolean force) {
      IsoCell cell = IsoWorld.instance.currentCell;
      IsoGridSquare sq = cell.getGridSquare(def.x, def.y, 0);
      return sq == null
         ? false
         : def.getRoom("livingroom") != null
            && ItemPickerJava.getSquareZombiesType(sq) != null
            && Objects.equals(ItemPickerJava.getSquareZombiesType(sq), "University");
   }

   public RBDorm() {
      this.name = "Dorm";
      this.setAlwaysDo(true);
   }

   private IsoDirections getFacing(IsoSprite sprite) {
      if (sprite != null && sprite.getProperties().has(IsoPropertyType.FACING)) {
         String facing = sprite.getProperties().get(IsoPropertyType.FACING);
         switch (facing) {
            case "N":
               return IsoDirections.N;
            case "S":
               return IsoDirections.S;
            case "W":
               return IsoDirections.W;
            case "E":
               return IsoDirections.E;
         }
      }

      return null;
   }
}
