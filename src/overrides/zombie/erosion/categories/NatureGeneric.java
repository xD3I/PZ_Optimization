package zombie.erosion.categories;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import zombie.core.properties.IsoPropertyType;
import zombie.erosion.ErosionData.Chunk;
import zombie.erosion.ErosionData.Square;
import zombie.erosion.categories.ErosionCategory.Data;
import zombie.erosion.obj.ErosionObj;
import zombie.erosion.obj.ErosionObjSprites;
import zombie.erosion.obj.ErosionObjSprites.Entry;
import zombie.erosion.season.ErosionIceQueen;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;

public final class NatureGeneric extends ErosionCategory {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.erosion.categories.NatureGeneric"); // pzopt
   }

   private final ArrayList<ErosionObj> objs = new ArrayList<>();
   private final java.util.concurrent.ConcurrentHashMap<String, Integer> pzoptAt = new java.util.concurrent.ConcurrentHashMap<>(); // pzopt: loops=L55

   /** pzopt: loops=L55, the first object that has this sprite; the place is kept per name, the objects and their sprites are made once. */
   private ErosionObj pzoptFind(String name) { // pzopt: loops=L55
      Integer at = this.pzoptAt.get(name); // pzopt: loops=L55
      if (at == null || pzopt.LoopCheck.ON) { // pzopt: loops=L55
         int i = 0; // pzopt: loops=L55
         while (i < this.objs.size() && this.objs.get(i).getEntry(name) == null) i++; // pzopt: loops=L55
         if (at != null) pzopt.LoopCheck.count(pzopt.LoopAb.I_L55, at == i); // pzopt: loops=L55
         this.pzoptAt.put(name, at = i); // pzopt: loops=L55
      } // pzopt: loops=L55
      return at < this.objs.size() ? this.objs.get(at) : null; // pzopt: loops=L55
   } // pzopt: loops=L55
   private final int[] spawnChance = new int[100];

   @Override
   public boolean replaceExistingObject(IsoGridSquare square, Square sqErosionData, Chunk chunkData, boolean isExterior, boolean hasWall) {
      int objsSize = square.getObjects().size();

      for (int i = objsSize - 1; i >= 1; i--) {
         IsoObject obj = square.getObjects().get(i);
         IsoSprite spr = obj.getSprite();
         if (spr != null && spr.getName() != null) {
            if (spr.getName().startsWith("blends_grassoverlays_01")) {
               if (spr.tileSheetIndex >= 0 && spr.tileSheetIndex <= 21) {
                  spr = IsoSpriteManager.instance.namedMap.getOrDefault("e_newgrass_1_" + (24 + spr.tileSheetIndex), spr);
               } else if (spr.tileSheetIndex >= 22 && spr.tileSheetIndex <= 45) {
                  spr = IsoSpriteManager.instance.namedMap.getOrDefault("e_newgrass_1_" + (48 + spr.tileSheetIndex - 22), spr);
               } else if (spr.tileSheetIndex >= 48 && spr.tileSheetIndex <= 69) {
                  spr = IsoSpriteManager.instance.namedMap.getOrDefault("e_newgrass_1_" + (72 + spr.tileSheetIndex - 48), spr);
               }
            }

            if (spr.getName().startsWith("e_newgrass_1_") || spr.getName().startsWith("d_generic_1_")) {
               String sprName = spr.getName();
               ErosionObj erosionObj = pzopt.LoopAb.on(pzopt.LoopAb.I_L55) ? this.pzoptFind(sprName) : this.objs.stream().filter(o -> o.getEntry(sprName) != null).findFirst().orElse(null); // pzopt: loops=L55
               if (erosionObj != null) {
                  String cname = spr.getProperties().get(IsoPropertyType.CUSTOM_NAME);
                  if (cname == null || !cname.contains("Twig") && !cname.contains("Branch")) {
                     NatureGeneric.CategoryData sqCategoryData = (NatureGeneric.CategoryData)this.setCatModData(sqErosionData);
                     sqCategoryData.gameObj = this.objs.indexOf(erosionObj);
                     Entry entry = erosionObj.getEntry(spr.getName());
                     sqCategoryData.stage = entry.stage();
                     sqCategoryData.spawnTime = 0;
                     sqCategoryData.dispSeason = -1;
                     obj.setName(erosionObj.name);
                     obj.doNotSync = true;
                     sqCategoryData.hasSpawned = true;
                     if (spr.getName().startsWith("e_newgrass_1_")) {
                        sqCategoryData.maxStage = 2;
                     } else {
                        sqCategoryData.notGrass = true;
                        sqCategoryData.maxStage = 1;
                     }

                     return true;
                  }
               }
            }
         }
      }

      return false;
   }

   @Override
   public boolean validateSpawn(IsoGridSquare square, Square sqErosionData, Chunk chunkData, boolean isExterior, boolean hasWall, boolean isRespawn) {
      return false;
   }

   @Override
   public void update(IsoGridSquare square, Square sqErosionData, Data data, Chunk chunkData, int eTick) {
      NatureGeneric.CategoryData sqCategoryData = (NatureGeneric.CategoryData)data;
      if (eTick >= sqCategoryData.spawnTime && !sqCategoryData.doNothing) {
         if (sqCategoryData.gameObj >= 0 && sqCategoryData.gameObj < this.objs.size()) {
            ErosionObj gameObj = this.objs.get(sqCategoryData.gameObj);
            int maxStage = sqCategoryData.maxStage;
            int stage = (int)Math.floor((eTick - sqCategoryData.spawnTime) / (gameObj.cycleTime / (maxStage + 1.0F)));
            if (stage > maxStage) {
               stage = maxStage;
            }

            if (stage >= gameObj.stages) {
               stage = gameObj.stages - 1;
            }

            if (sqCategoryData.stage == sqCategoryData.maxStage) {
               stage = sqCategoryData.maxStage;
            }

            int dispSeason = 0;
            if (!sqCategoryData.notGrass) {
               dispSeason = this.currentSeason(sqErosionData.magicNum, gameObj);
               int groundType = this.getGroundGrassType(square);
               if (groundType == 2) {
                  dispSeason = Math.max(dispSeason, 3);
               } else if (groundType == 3) {
                  dispSeason = Math.max(dispSeason, 4);
               }
            }

            boolean bTree = false;
            boolean bloom = false;
            this.updateObj(sqErosionData, data, square, gameObj, false, stage, dispSeason, false);
         } else {
            sqCategoryData.doNothing = true;
         }
      }
   }

   @Override
   public void init() {
      for (int i = 0; i < 100; i++) {
         this.spawnChance[i] = (int)this.clerp((i - 0) / 100.0F, 0.0F, 99.0F);
      }

      this.seasonDisp[5].season1 = 5;
      this.seasonDisp[5].season2 = 0;
      this.seasonDisp[5].split = false;
      this.seasonDisp[1].season1 = 1;
      this.seasonDisp[1].season2 = 0;
      this.seasonDisp[1].split = false;
      this.seasonDisp[2].season1 = 2;
      this.seasonDisp[2].season2 = 3;
      this.seasonDisp[2].split = true;
      this.seasonDisp[4].season1 = 4;
      this.seasonDisp[4].season2 = 5;
      this.seasonDisp[4].split = true;
      int[] snames = new int[]{1, 2, 3, 4, 5};
      int[] stages = new int[]{2, 1, 0};

      for (int grassx = 0; grassx <= 5; grassx++) {
         ErosionObjSprites objSpr = new ErosionObjSprites(3, "Grass", false, false, false);

         for (int season = 0; season < snames.length; season++) {
            for (int stage = 0; stage < stages.length; stage++) {
               int sheetid = season * 24 + stage * 8 + grassx;
               objSpr.setBase(stages[stage], "e_newgrass_1_" + sheetid, snames[season]);
            }
         }

         ErosionObj obj = new ErosionObj(objSpr, 60, 0.0F, 0.0F, false);
         this.objs.add(obj);
      }

      for (int genericx = 0; genericx <= 15; genericx++) {
         ErosionObjSprites objSpr = new ErosionObjSprites(2, "Generic", false, false, false);

         for (int stage = 0; stage <= 1; stage++) {
            int sheetid = stage * 16 + genericx;
            objSpr.setBase(stage, "d_generic_1_" + sheetid, 0);
         }

         ErosionObj obj = new ErosionObj(objSpr, 60, 0.0F, 0.0F, true);
         this.objs.add(obj);
      }

      ErosionIceQueen iceQueen = ErosionIceQueen.instance;

      for (int fernx = 0; fernx <= 7; fernx++) {
         ErosionObjSprites objSpr = new ErosionObjSprites(2, "Fern", true, false, false);

         for (int stage = 0; stage <= 1; stage++) {
            int sheetid = 48 + stage * 32 + fernx;
            objSpr.setBase(stage, "d_generic_1_" + sheetid, 0);
            iceQueen.addSprite("d_generic_1_" + sheetid, "d_generic_1_" + (sheetid + 16));
         }

         ErosionObj obj = new ErosionObj(objSpr, 60, 0.0F, 0.0F, true);
         this.objs.add(obj);
      }
   }

   @Override
   protected Data allocData() {
      return new NatureGeneric.CategoryData();
   }

   private int toInt(char ch) {
      switch (ch) {
         case '0':
            return 0;
         case '1':
            return 1;
         case '2':
            return 2;
         case '3':
            return 3;
         case '4':
            return 4;
         case '5':
            return 5;
         case '6':
            return 6;
         case '7':
            return 7;
         case '8':
            return 8;
         case '9':
            return 9;
         default:
            return 0;
      }
   }

   private int getGroundGrassType(IsoGridSquare square) {
      IsoObject floor = square.getFloor();
      if (floor == null) {
         return 0;
      }

      IsoSprite spr = floor.getSprite();
      if (spr != null && spr.getName() != null && spr.getName().startsWith("blends_natural_01_")) {
         int id = 0;

         for (int x = 18; x < spr.getName().length(); x++) {
            id += this.toInt(spr.getName().charAt(x));
            if (x < spr.getName().length() - 1) {
               id *= 10;
            }
         }

         int row = id / 8;
         int col = id % 8;
         if (row == 2 && (col == 0 || col >= 5)) {
            return 1;
         }

         if (row == 4 && (col == 0 || col >= 5)) {
            return 2;
         }

         if (row == 6 && (col == 0 || col >= 5)) {
            return 3;
         }
      }

      return 0;
   }

   @Override
   public void getObjectNames(ArrayList<String> list) {
      for (int i = 0; i < this.objs.size(); i++) {
         if (this.objs.get(i).name != null && !list.contains(this.objs.get(i).name)) {
            list.add(this.objs.get(i).name);
         }
      }
   }

   private static final class CategoryData extends Data {
      public int gameObj;
      public int maxStage;
      public int spawnTime;
      public boolean notGrass;

      @Override
      public void save(ByteBuffer output) {
         super.save(output);
         output.put((byte)this.gameObj);
         output.put((byte)this.maxStage);
         output.putShort((short)this.spawnTime);
         output.put((byte)(this.notGrass ? 1 : 0));
      }

      @Override
      public void load(ByteBuffer input, int worldVersion) {
         super.load(input, worldVersion);
         this.gameObj = input.get();
         this.maxStage = input.get();
         this.spawnTime = input.getShort();
         this.notGrass = input.get() != 0;
      }
   }
}
