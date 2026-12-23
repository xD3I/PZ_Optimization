package zombie.core.skinnedmodel.population;

import java.util.ArrayList;
import java.util.Locale;
import zombie.characters.IsoGameCharacter;
import zombie.characters.WornItems.BodyLocation; // pzopt: loops=B654
import zombie.characters.WornItems.BodyLocationGroup;
import zombie.characters.WornItems.BodyLocations;
import zombie.core.ImmutableColor;
import zombie.core.skinnedmodel.ModelManager;
import zombie.core.skinnedmodel.ModelManager.ModelSlot;
import zombie.core.skinnedmodel.model.CharacterMask;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.CharacterMask.Part;
import zombie.core.skinnedmodel.visual.HumanVisual;
import zombie.core.skinnedmodel.visual.IHumanVisual;
import zombie.core.skinnedmodel.visual.ItemVisual;
import zombie.core.skinnedmodel.visual.ItemVisuals;
import zombie.debug.DebugType;
import zombie.scripting.objects.Item;
import zombie.scripting.objects.ItemBodyLocation;
import zombie.util.StringUtils;

public class PopTemplateManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.skinnedmodel.population.PopTemplateManager"); // pzopt
   }

   public static final PopTemplateManager instance = new PopTemplateManager();
   public final ArrayList<String> maleSkins = new ArrayList<>();
   public final ArrayList<String> femaleSkins = new ArrayList<>();
   public final ArrayList<String> maleSkinsZombie1 = new ArrayList<>();
   public final ArrayList<String> femaleSkinsZombie1 = new ArrayList<>();
   public final ArrayList<String> maleSkinsZombie2 = new ArrayList<>();
   public final ArrayList<String> femaleSkinsZombie2 = new ArrayList<>();
   public final ArrayList<String> maleSkinsZombie3 = new ArrayList<>();
   public final ArrayList<String> femaleSkinsZombie3 = new ArrayList<>();
   public ArrayList<String> cowSkins = new ArrayList<>();
   public ArrayList<String> ratSkins = new ArrayList<>();
   public final ArrayList<String> skeletonMaleSkinsZombie = new ArrayList<>();
   public final ArrayList<String> skeletonFemaleSkinsZombie = new ArrayList<>();
   public static final int SKELETON_BURNED_SKIN_INDEX = 0;
   public static final int SKELETON_NORMAL_SKIN_INDEX = 1;
   public static final int SKELETON_MUSCLE_SKIN_INDEX = 2;

   public void init() {
      for (int i = 1; i <= 5; i++) {
         this.maleSkins.add("MaleBody0" + i);
      }

      for (int i = 1; i <= 5; i++) {
         this.femaleSkins.add("FemaleBody0" + i);
      }

      for (int i = 1; i <= 4; i++) {
         this.maleSkinsZombie1.add("M_ZedBody0" + i + "_level1");
         this.femaleSkinsZombie1.add("F_ZedBody0" + i + "_level1");
         this.maleSkinsZombie2.add("M_ZedBody0" + i + "_level2");
         this.femaleSkinsZombie2.add("F_ZedBody0" + i + "_level2");
         this.maleSkinsZombie3.add("M_ZedBody0" + i + "_level3");
         this.femaleSkinsZombie3.add("F_ZedBody0" + i + "_level3");
      }

      this.skeletonMaleSkinsZombie.add("SkeletonBurned");
      this.skeletonMaleSkinsZombie.add("Skeleton");
      this.skeletonMaleSkinsZombie.add("SkeletonMuscle");
      this.skeletonFemaleSkinsZombie.add("SkeletonBurned");
      this.skeletonFemaleSkinsZombie.add("Skeleton");
      this.skeletonFemaleSkinsZombie.add("SkeletonMuscle");
      this.cowSkins.add("Cow_Black");
      this.cowSkins.add("Cow_Purple");
      this.ratSkins.add("Rat");
   }

   public ModelInstance addClothingItem(IsoGameCharacter chr, ModelSlot modelSlot, ItemVisual itemVisual, ClothingItem clothingItem) {
      return this.addClothingItem(chr, modelSlot, itemVisual, clothingItem, false);
   }

   public ModelInstance addClothingItem(IsoGameCharacter chr, ModelSlot modelSlot, ItemVisual itemVisual, ClothingItem clothingItem, boolean alt) {
      String modelFileName = clothingItem.getModel(chr.isFemale());
      if (alt && clothingItem.getAltModel(chr.isFemale()) != null) {
         modelFileName = clothingItem.getAltModel(chr.isFemale());
      }

      if (StringUtils.isNullOrWhitespace(modelFileName)) {
         DebugType.Clothing.debugln("No model specified by item: %s", clothingItem.mame);
         return null;
      }

      modelFileName = this.processModelFileName(modelFileName);
      String textureName = itemVisual.getTextureChoice(clothingItem);
      ImmutableColor tintColor = itemVisual.getTint(clothingItem);
      String attachBone = clothingItem.attachBone;
      String shaderName = clothingItem.shader;
      ModelInstance inst;
      if (attachBone != null && !attachBone.isEmpty()) {
         inst = ModelManager.instance.newStaticInstance(modelSlot, modelFileName, textureName, attachBone, shaderName);
      } else {
         inst = ModelManager.instance.newAdditionalModelInstance(modelFileName, textureName, chr, modelSlot.model.animPlayer, shaderName);
      }

      if (inst == null) {
         return null;
      }

      this.postProcessNewItemInstance(inst, modelSlot, tintColor);
      inst.setItemVisual(itemVisual);
      return inst;
   }

   private void addHeadHairItem(IsoGameCharacter chr, ModelSlot modelSlot, String modelFileName, String textureName, ImmutableColor tintColor) {
      if (StringUtils.isNullOrWhitespace(modelFileName)) {
         DebugType.Clothing.warn("No model specified.");
      } else {
         modelFileName = this.processModelFileName(modelFileName);
         ModelInstance inst = ModelManager.instance.newAdditionalModelInstance(modelFileName, textureName, chr, modelSlot.model.animPlayer, null);
         if (inst != null) {
            if (pzopt.RealHair.BOOT) inst.pzoptHair = pzopt.RealHair.style(modelFileName); // pzopt: realHair
            this.postProcessNewItemInstance(inst, modelSlot, tintColor);
         }
      }
   }

   private void addHeadHair(IsoGameCharacter chr, ModelSlot modelSlot, HumanVisual humanVisual, ItemVisual hatVisual, boolean beardOnly) {
      ImmutableColor col = humanVisual.getHairColor();
      if (beardOnly) {
         col = humanVisual.getBeardColor();
      }

      if (chr.isFemale()) {
         if (!beardOnly) {
            HairStyle hairStyle = HairStyles.instance.FindFemaleStyle(humanVisual.getHairModel());
            if (hairStyle != null && hatVisual != null && hatVisual.getClothingItem() != null) {
               hairStyle = HairStyles.instance.getAlternateForHat(hairStyle, hatVisual.getClothingItem().hatCategory);
            }

            if (hairStyle != null && hairStyle.isValid()) {
               DebugType.Clothing.debugln("  Adding female hair: %s", hairStyle.name);
               this.addHeadHairItem(chr, modelSlot, hairStyle.model, hairStyle.texture, col);
            }
         }
      } else if (!beardOnly) {
         HairStyle hairStyle = HairStyles.instance.FindMaleStyle(humanVisual.getHairModel());
         if (hairStyle != null && hatVisual != null && hatVisual.getClothingItem() != null) {
            hairStyle = HairStyles.instance.getAlternateForHat(hairStyle, hatVisual.getClothingItem().hatCategory);
         }

         if (hairStyle != null && hairStyle.isValid()) {
            DebugType.Clothing.debugln("  Adding male hair: %s", hairStyle.name);
            this.addHeadHairItem(chr, modelSlot, hairStyle.model, hairStyle.texture, col);
         }
      } else {
         BeardStyle beardStyle = BeardStyles.instance.FindStyle(humanVisual.getBeardModel());
         if (beardStyle != null && beardStyle.isValid()) {
            if (hatVisual != null
               && hatVisual.getClothingItem() != null
               && !StringUtils.isNullOrEmpty(hatVisual.getClothingItem().hatCategory)
               && hatVisual.getClothingItem().hatCategory.contains("nobeard")) {
               return;
            }

            DebugType.Clothing.debugln("  Adding beard: %s", beardStyle.name);
            this.addHeadHairItem(chr, modelSlot, beardStyle.model, beardStyle.texture, col);
         }
      }
   }

   public void populateCharacterModelSlot(IsoGameCharacter chr, ModelSlot modelSlot) {
      if (chr instanceof IHumanVisual iHumanVisual) {
         HumanVisual humanVisual = iHumanVisual.getHumanVisual();
         ItemVisuals itemVisuals = new ItemVisuals();
         chr.getItemVisuals(itemVisuals);
         CharacterMask mask = HumanVisual.GetMask(itemVisuals);
         DebugType.Clothing.debugln("characterType:%s, name:%s", chr.getClass().getName(), chr.getName());
         if (mask.isPartVisible(Part.Head)) {
            this.addHeadHair(chr, modelSlot, humanVisual, itemVisuals.findHat(), false);
            this.addHeadHair(chr, modelSlot, humanVisual, itemVisuals.findMask(), true);
         }

         if (pzopt.LoopAb.B654 && pzopt.LoopAb.on(pzopt.LoopAb.I_B654)) this.pzoptAddWorn(chr, modelSlot, itemVisuals); // pzopt: loops=B654
         else // pzopt: loops=B654
         for (int i = itemVisuals.size() - 1; i >= 0; i--) {
            ItemVisual itemVisual = itemVisuals.get(i);
            ClothingItem clothingItem = itemVisual.getClothingItem();
            if (clothingItem == null) {
               DebugType.Clothing.warn("ClothingItem not found for ItemVisual:%s", itemVisual);
            } else if (!this.isItemModelHidden(chr.getBodyLocationGroup(), itemVisuals, itemVisual)) {
               if (this.isItemModelAlt(chr.getBodyLocationGroup(), itemVisuals, itemVisual)) {
                  this.addClothingItem(chr, modelSlot, itemVisual, clothingItem, true);
               } else {
                  this.addClothingItem(chr, modelSlot, itemVisual, clothingItem);
               }
            }
         }

         for (int i = humanVisual.getBodyVisuals().size() - 1; i >= 0; i--) {
            ItemVisual itemVisual = humanVisual.getBodyVisuals().get(i);
            ClothingItem clothingItem = itemVisual.getClothingItem();
            if (clothingItem == null) {
               DebugType.Clothing.warn("ClothingItem not found for ItemVisual:%s", itemVisual);
            } else {
               this.addClothingItem(chr, modelSlot, itemVisual, clothingItem);
            }
         }

         chr.postUpdateModelTextures();
      } else {
         DebugType.Clothing.warn("Supplied character is not an IHumanVisual. Ignored. %s", chr);
      }
   }

   /**
    * pzopt: loops=B654. The worn-item loop of populateCharacterModelSlot with each visual's script item and body
    * location looked up once: stock's isItemModelHidden / isItemModelAlt ask ScriptManager for every other item's
    * script and walk the group's ~60 locations for it twice per pair (n items: ~4 n^2 lookups per model build, every
    * zombie that gets dressed). BodyLocationGroup.isHideModel(a, b) is getLocation(a).isHideModel(b), so the location
    * found once answers it. Same items, same order, same tests.
    */
   private void pzoptAddWorn(IsoGameCharacter chr, ModelSlot modelSlot, ItemVisuals itemVisuals) { // pzopt: loops=B654
      int n = itemVisuals.size(); // pzopt: loops=B654
      ItemVisual[] vis = new ItemVisual[n]; // pzopt: loops=B654
      Item[] items = new Item[n]; // pzopt: loops=B654
      BodyLocation[] locs = new BodyLocation[n]; // pzopt: loops=B654
      BodyLocationGroup filled = null; // pzopt: loops=B654, the group the locations were found in
      boolean have = false; // pzopt: loops=B654
      for (int i = n - 1; i >= 0; i--) { // pzopt: loops=B654
         ItemVisual itemVisual = itemVisuals.get(i); // pzopt: loops=B654
         ClothingItem clothingItem = itemVisual.getClothingItem(); // pzopt: loops=B654
         if (clothingItem == null) { // pzopt: loops=B654
            DebugType.Clothing.warn("ClothingItem not found for ItemVisual:%s", itemVisual); // pzopt: loops=B654
            continue; // pzopt: loops=B654
         } // pzopt: loops=B654
         BodyLocationGroup group = chr.getBodyLocationGroup(); // pzopt: loops=B654
         if (!have || group != filled) { // pzopt: loops=B654
            pzoptLocations(group, itemVisuals, vis, items, locs); // pzopt: loops=B654, a null group throws here as in stock's test
            filled = group; // pzopt: loops=B654
            have = true; // pzopt: loops=B654
         } // pzopt: loops=B654
         boolean hidden = pzoptTest(vis, items, locs, i, false); // pzopt: loops=B654
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B654, hidden == this.isItemModelHidden(group, itemVisuals, itemVisual)); // pzopt: loops=B654
         if (hidden) continue; // pzopt: loops=B654
         boolean alt = pzoptTest(vis, items, locs, i, true); // pzopt: loops=B654
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B654, alt == this.isItemModelAlt(chr.getBodyLocationGroup(), itemVisuals, itemVisual)); // pzopt: loops=B654
         if (alt) this.addClothingItem(chr, modelSlot, itemVisual, clothingItem, true); // pzopt: loops=B654
         else this.addClothingItem(chr, modelSlot, itemVisual, clothingItem); // pzopt: loops=B654
      } // pzopt: loops=B654
   }

   /** pzopt: loops=B654, each visual's script item and its location in the group (null where stock's test fails). */
   private static void pzoptLocations(BodyLocationGroup group, ItemVisuals visuals, ItemVisual[] vis, Item[] items, BodyLocation[] locs) { // pzopt: loops=B654
      for (int j = 0; j < vis.length; j++) { // pzopt: loops=B654
         vis[j] = visuals.get(j); // pzopt: loops=B654
         items[j] = vis[j].getScriptItem(); // pzopt: loops=B654
         locs[j] = items[j] != null ? group.getLocation(items[j].getBodyLocation()) : null; // pzopt: loops=B654
      } // pzopt: loops=B654
   }

   /** pzopt: loops=B654, isItemModelHidden (alt false) or isItemModelAlt (alt true) of visual i from the found locations. */
   private static boolean pzoptTest(ItemVisual[] vis, Item[] items, BodyLocation[] locs, int i, boolean alt) { // pzopt: loops=B654
      if (items[i] == null || locs[i] == null) return false; // pzopt: loops=B654
      ItemBodyLocation mine = items[i].getBodyLocation(); // pzopt: loops=B654
      for (int j = 0; j < vis.length; j++) { // pzopt: loops=B654
         if (vis[j] == vis[i] || locs[j] == null) continue; // pzopt: loops=B654
         if (alt ? locs[j].isAltModel(mine) : locs[j].isHideModel(mine)) return true; // pzopt: loops=B654
      } // pzopt: loops=B654
      return false; // pzopt: loops=B654
   }

   public boolean isItemModelHidden(BodyLocationGroup bodyLocationGroup, ItemVisuals visuals, ItemVisual visual) {
      Item item1 = visual.getScriptItem();
      if (item1 != null && bodyLocationGroup.getLocation(item1.getBodyLocation()) != null) {
         for (int i = 0; i < visuals.size(); i++) {
            if (visuals.get(i) != visual) {
               Item item2 = visuals.get(i).getScriptItem();
               if (item2 != null
                  && bodyLocationGroup.getLocation(item2.getBodyLocation()) != null
                  && bodyLocationGroup.isHideModel(item2.getBodyLocation(), item1.getBodyLocation())) {
                  return true;
               }
            }
         }

         return false;
      } else {
         return false;
      }
   }

   public boolean isItemModelHidden(ItemVisuals visuals, ItemBodyLocation bodyLocation) {
      BodyLocationGroup bodyLocationGroup = BodyLocations.getGroup("Human");

      for (int i = 0; i < visuals.size(); i++) {
         Item item2 = visuals.get(i).getScriptItem();
         if (item2 != null
            && bodyLocationGroup.getLocation(item2.getBodyLocation()) != null
            && bodyLocationGroup.isHideModel(item2.getBodyLocation(), bodyLocation)) {
            return true;
         }
      }

      return false;
   }

   public boolean isItemModelAlt(BodyLocationGroup bodyLocationGroup, ItemVisuals visuals, ItemVisual visual) {
      Item item1 = visual.getScriptItem();
      if (item1 != null && bodyLocationGroup.getLocation(item1.getBodyLocation()) != null) {
         for (int i = 0; i < visuals.size(); i++) {
            if (visuals.get(i) != visual) {
               Item item2 = visuals.get(i).getScriptItem();
               if (item2 != null
                  && bodyLocationGroup.getLocation(item2.getBodyLocation()) != null
                  && bodyLocationGroup.isAltModel(item2.getBodyLocation(), item1.getBodyLocation())) {
                  return true;
               }
            }
         }

         return false;
      } else {
         return false;
      }
   }

   public boolean isItemModelAlt(ItemVisuals visuals, ItemBodyLocation bodyLocation) {
      BodyLocationGroup bodyLocationGroup = BodyLocations.getGroup("Human");

      for (int i = 0; i < visuals.size(); i++) {
         Item item2 = visuals.get(i).getScriptItem();
         if (item2 != null
            && bodyLocationGroup.getLocation(item2.getBodyLocation()) != null
            && bodyLocationGroup.isAltModel(item2.getBodyLocation(), bodyLocation)) {
            return true;
         }
      }

      return false;
   }

   private String processModelFileName(String modelFileName) {
      modelFileName = modelFileName.replaceAll("\\\\", "/");
      return modelFileName.toLowerCase(Locale.ENGLISH);
   }

   private void postProcessNewItemInstance(ModelInstance modelInstance, ModelSlot parentSlot, ImmutableColor tintColor) {
      modelInstance.depthBias = 0.0F;
      modelInstance.matrixModel = parentSlot.model;
      modelInstance.tintR = tintColor.r;
      modelInstance.tintG = tintColor.g;
      modelInstance.tintB = tintColor.b;
      modelInstance.parent = parentSlot.model;
      modelInstance.animPlayer = parentSlot.model.animPlayer;
      if (parentSlot.model == modelInstance) {
         DebugType.General.printStackTrace("ERROR: parentSlot.model and modelInstance are equal");
         DebugType.General.warn("Model=" + modelInstance.model.name);
      }

      parentSlot.model.sub.addFirst(modelInstance);
      parentSlot.sub.addFirst(modelInstance);
      modelInstance.setOwner(parentSlot);
   }
}
