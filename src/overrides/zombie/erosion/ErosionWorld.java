package zombie.erosion;

import zombie.erosion.ErosionData.Chunk;
import zombie.erosion.ErosionData.Square;
import zombie.erosion.ErosionRegions.Region;
import zombie.erosion.categories.ErosionCategory;
import zombie.erosion.categories.ErosionCategory.Data;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;

public final class ErosionWorld {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.erosion.ErosionWorld"); // pzopt
   }

   public boolean init() {
      ErosionRegions.init();
      return true;
   }

   /** pzopt: loops=G9, could replaceExistingObject of any category find something here: each of them looks for a sprite whose name begins like these, or for an attached vine. */
   private static boolean pzoptReplaceable(IsoGridSquare square) { // pzopt: loops=G9
      var objects = square.getObjects(); // pzopt: loops=G9
      for (int i = 0, n = objects.size(); i < n; i++) { // pzopt: loops=G9
         IsoObject object = objects.get(i); // pzopt: loops=G9
         if (object.attachedAnimSprite != null && !object.attachedAnimSprite.isEmpty()) return true; // pzopt: loops=G9
         String name = object.getSprite() == null ? null : object.getSprite().getName(); // pzopt: loops=G9
         if (name == null || name.length() < 2) continue; // pzopt: loops=G9
         switch (name.charAt(0)) { // pzopt: loops=G9
            case 'd', 'e', 'f': // pzopt: loops=G9
               if (name.charAt(1) == '_') return true; // pzopt: loops=G9
               break; // pzopt: loops=G9
            case 'b': // pzopt: loops=G9
               if (name.startsWith("blends_grassoverlays_01")) return true; // pzopt: loops=G9
               break; // pzopt: loops=G9
            case 'j': // pzopt: loops=G9
               if (name.startsWith("jumbo_tree_01")) return true; // pzopt: loops=G9
               break; // pzopt: loops=G9
            case 'v': // pzopt: loops=G9
               if (name.startsWith("vegetation_")) return true; // pzopt: loops=G9
         } // pzopt: loops=G9
      } // pzopt: loops=G9
      return false; // pzopt: loops=G9
   } // pzopt: loops=G9

   public void validateSpawn(IsoGridSquare square, Square sqErosionData, Chunk chunkData) {
      boolean isExterior = square.has(IsoFlagType.exterior);
      boolean hasWall = square.has(IsoObjectType.wall);
      IsoObject floor = square.getFloor();
      String sqTexName = floor != null && floor.getSprite() != null ? floor.getSprite().getName() : null;
      if (sqTexName == null) {
         sqErosionData.doNothing = true;
      } else {
         boolean hasSpawned = false;
         boolean pzoptNothing = pzopt.LoopAb.on(pzopt.LoopAb.I_G9) && !pzoptReplaceable(square); // pzopt: loops=G9, the categories only take objects away

         for (int i = 0; i < ErosionRegions.regions.size(); i++) {
            Region region = ErosionRegions.regions.get(i);
            String m = region.tileNameMatch;
            if ((m == null || sqTexName.startsWith(m))
               && (!region.checkExterior || region.isExterior == isExterior)
               && (!region.hasWall || region.hasWall == hasWall)) {
               for (int j = 0; j < region.categories.size(); j++) {
                  ErosionCategory category = region.categories.get(j);
                  boolean spawned = (!pzoptNothing || pzopt.LoopCheck.ON) && category.replaceExistingObject(square, sqErosionData, chunkData, isExterior, hasWall); // pzopt: loops=G9
                  if (pzoptNothing && pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_G9, !spawned); // pzopt: devLoopCheck
                  if (!spawned) {
                     spawned = category.validateSpawn(square, sqErosionData, chunkData, isExterior, hasWall, false);
                  }

                  if (spawned) {
                     hasSpawned = true;
                     break;
                  }
               }
            }
         }

         if (!hasSpawned) {
            sqErosionData.doNothing = true;
         }
      }
   }

   public void update(IsoGridSquare square, Square sqErosionData, Chunk chunkData, int eTick) {
      if (sqErosionData.regions != null) {
         for (int i = 0; i < sqErosionData.regions.size(); i++) {
            Data sqCategoryData = sqErosionData.regions.get(i);
            ErosionCategory category = ErosionRegions.getCategory(sqCategoryData.regionId, sqCategoryData.categoryId);
            int size = sqErosionData.regions.size();
            category.update(square, sqErosionData, sqCategoryData, chunkData, eTick);
            if (size > sqErosionData.regions.size()) {
               i--;
            }
         }
      }
   }
}
