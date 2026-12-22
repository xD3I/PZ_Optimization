package zombie.entity.components.crafting.recipe;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.UsedFromLua;
import zombie.ZomboidFileSystem;
import zombie.Lua.LuaManager;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.CharacterTimedActions.LuaTimedActionNew;
import zombie.core.Core;
import zombie.core.math.PZMath;
import zombie.core.random.Rand;
import zombie.debug.DebugType;
import zombie.entity.components.crafting.CraftRecipeMonitor;
import zombie.entity.components.crafting.InputFlag;
import zombie.entity.components.crafting.OutputFlag;
import zombie.entity.components.fluids.FluidConsume;
import zombie.entity.components.fluids.FluidContainer;
import zombie.entity.components.fluids.FluidSample;
import zombie.entity.components.resources.Resource;
import zombie.entity.components.resources.ResourceEnergy;
import zombie.entity.components.resources.ResourceFluid;
import zombie.entity.components.resources.ResourceItem;
import zombie.entity.components.resources.ResourceType;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.DrainableComboItem;
import zombie.inventory.types.InventoryContainer;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.scripting.ScriptManager;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.entity.components.crafting.OutputScript;
import zombie.scripting.objects.CraftRecipeTag;
import zombie.scripting.objects.Item;
import zombie.util.StringUtils;
import zombie.util.TaggedObjectManager;
import zombie.util.TaggedObjectManager.BackingListProvider;
import zombie.util.list.PZArrayUtil;
import zombie.util.list.PZUnmodifiableList;

@UsedFromLua
public class CraftRecipeManager {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.components.crafting.recipe.CraftRecipeManager"); // pzopt
   }

   private static final float FLOAT_EPSILON = 1.0E-5F;
   private static boolean initialized;
   private static TaggedObjectManager<CraftRecipe> craftRecipeTagManager;
   private static List<CraftRecipe> unmodifiableAllRecipes;
   private static final Map<IsoPlayer, CraftRecipeData> playerCraftDataMap = new HashMap<>();
   private static final ArrayList<CraftRecipe> RecipeList = new ArrayList<>();

   public static void Reset() {
      playerCraftDataMap.clear();
      craftRecipeTagManager.clear();
      craftRecipeTagManager = null;
      unmodifiableAllRecipes = null;
      initialized = false;
   }

   public static void Init() {
      craftRecipeTagManager = new TaggedObjectManager<>(new CraftRecipeManager.CraftRecipeListProvider());
      craftRecipeTagManager.registerObjectsFromBackingList();
      initialized = true;
      LogAllRecipesToFile();
   }

   public static String FormatAndRegisterRecipeTagsQuery(String tagQueryString) throws Exception {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      } else {
         return craftRecipeTagManager.formatAndRegisterQueryString(tagQueryString);
      }
   }

   public static String sanitizeTagQuery(String tagQueryString) {
      return craftRecipeTagManager.formatQueryString(tagQueryString);
   }

   public static List<CraftRecipe> getRecipesForTag(String category) {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      } else {
         return craftRecipeTagManager.getListForTag(category);
      }
   }

   public static List<String> getAllRecipeTags() {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      } else {
         return craftRecipeTagManager.getRegisteredTags();
      }
   }

   public static List<String> getTagGroups() {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      }

      ArrayList<String> list = new ArrayList<>();
      craftRecipeTagManager.getRegisteredTagGroups(list);
      return list;
   }

   public static void debugPrintTagManager() {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      }

      craftRecipeTagManager.debugPrint();
   }

   public static ArrayList<String> debugPrintTagManagerLines() {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      }

      ArrayList<String> list = new ArrayList<>();
      craftRecipeTagManager.debugPrint(list);
      return list;
   }

   public static void LogAllRecipesToFile() {
      List<CraftRecipe> recipes = queryRecipes("*");
      List<String> tags = getAllRecipeTags();

      try {
         String outputPath = ZomboidFileSystem.instance.getCacheDirSub("Crafting");
         ZomboidFileSystem.ensureFolderExists(outputPath);
         FileWriter writer = new FileWriter(outputPath + File.separator + "AllRecipes.txt");
         writer.write("Recipe and Tag reference\n\n");
         writer.write("Available Tags:\n");

         for (int i = 0; i < tags.size(); i++) {
            writer.write(i + ": \t" + tags.get(i) + "\n");
         }

         writer.write("\nAll Recipes:\n");

         for (int i = 0; i < recipes.size(); i++) {
            writer.write(i + ": \t" + recipes.get(i).getName() + "\n");
         }

         writer.flush();
         writer.close();
      } catch (Exception var5) {
      }
   }

   public static List<CraftRecipe> queryRecipes(String tagQueryString) {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      }

      if (!StringUtils.isNullOrWhitespace(tagQueryString) && tagQueryString.equals("*")) {
         if (unmodifiableAllRecipes == null) {
            unmodifiableAllRecipes = PZUnmodifiableList.wrap(ScriptManager.instance.getAllCraftRecipes());
         }

         return unmodifiableAllRecipes;
      } else {
         return craftRecipeTagManager.queryTaggedObjects(tagQueryString);
      }
   }

   public static List<CraftRecipe> queryRecipes(CraftRecipeTag... craftRecipeTag) {
      StringBuilder query = new StringBuilder();

      for (int i = 0; i < craftRecipeTag.length; i++) {
         query.append(craftRecipeTag[i].toString()).append(";");
      }

      return queryRecipes(query.toString());
   }

   public static List<CraftRecipe> populateRecipeList(String tagQueryString, List<CraftRecipe> listToPopulate, boolean clearList) {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      } else {
         return craftRecipeTagManager.populateList(tagQueryString, listToPopulate, null, clearList);
      }
   }

   public static List<CraftRecipe> populateRecipeList(String tagQueryString, List<CraftRecipe> listToPopulate, List<CraftRecipe> sourceList, boolean clearList) {
      if (!initialized && Core.debug) {
         throw new RuntimeException("Not initialized.");
      } else {
         return craftRecipeTagManager.populateList(tagQueryString, listToPopulate, sourceList, clearList);
      }
   }

   public static List<CraftRecipe> filterRecipeList(String filterString, List<CraftRecipe> listToPopulate) {
      return filterRecipeList(filterString, listToPopulate, ScriptManager.instance.getAllCraftRecipes());
   }

   public static List<CraftRecipe> filterRecipeList(String filterString, List<CraftRecipe> listToPopulate, List<CraftRecipe> sourceList) {
      if (listToPopulate != null) {
         listToPopulate.clear();
      }

      if (sourceList == null || listToPopulate == null) {
         DebugType.General.error("one of list parameters is null.");
         return listToPopulate;
      }

      if (StringUtils.isNullOrWhitespace(filterString)) {
         listToPopulate.addAll(sourceList);
         return listToPopulate;
      }

      CraftRecipeManager.FilterMode filterMode = CraftRecipeManager.FilterMode.Name;
      if (filterString.startsWith("@")) {
         filterMode = CraftRecipeManager.FilterMode.ModName;
         filterString = filterString.substring(1);
      } else if (filterString.startsWith("$")) {
         filterMode = CraftRecipeManager.FilterMode.Tags;
         filterString = filterString.substring(1);
      }

      filterString = filterString.toLowerCase();
      switch (filterMode) {
         case Name:
            for (int i = 0; i < sourceList.size(); i++) {
               CraftRecipe recipe = sourceList.get(i);
               if (recipe.getTranslationName() != null && recipe.getTranslationName().toLowerCase().contains(filterString)) {
                  listToPopulate.add(recipe);
               }
            }
            break;
         case ModName:
            for (int i = 0; i < sourceList.size(); i++) {
               CraftRecipe recipe = sourceList.get(i);
               if (recipe.getModName() != null && recipe.getModName().toLowerCase().contains(filterString)) {
                  listToPopulate.add(recipe);
               }
            }
            break;
         case Tags:
            StringBuilder query = new StringBuilder();

            for (int i = 0; i < craftRecipeTagManager.getRegisteredTags().size(); i++) {
               String tag = craftRecipeTagManager.getRegisteredTags().get(i);
               if (tag.contains(filterString)) {
                  if (!query.isEmpty()) {
                     query.append(";");
                  }

                  query.append(tag);
               }
            }

            String queryString = query.toString();
            craftRecipeTagManager.filterList(queryString, listToPopulate, sourceList, true);
      }

      return listToPopulate;
   }

   public static CraftRecipeData getCraftDataForPlayer(IsoPlayer player) {
      CraftRecipeData data = playerCraftDataMap.get(player);
      if (data == null) {
         playerCraftDataMap.put(player, data);
      }

      throw new RuntimeException("not implemented");
   }

   public static ArrayList<InventoryItem> getAllItemsFromContainers(ArrayList<ItemContainer> containers, ArrayList<InventoryItem> items) {
      items.clear();

      for (int i = 0; i < containers.size(); i++) {
         PZArrayUtil.addAll(items, containers.get(i).getItems());
      }

      return items;
   }

   public static ArrayList<InventoryItem> getAllValidItemsForRecipe(
      CraftRecipe recipe, ArrayList<InventoryItem> sourceItems, ArrayList<InventoryItem> filteredItems, IsoGameCharacter character
   ) {
      for (int i = 0; i < sourceItems.size(); i++) {
         InventoryItem inventoryItem = sourceItems.get(i);
         if (isItemValidForRecipe(recipe, inventoryItem, character)) {
            filteredItems.add(inventoryItem);
         }
      }

      return filteredItems;
   }

   public static InputScript getValidInputScriptForItem(CraftRecipe recipe, InventoryItem inventoryItem, IsoGameCharacter character) {
      for (int i = 0; i < recipe.getInputs().size(); i++) {
         InputScript input = recipe.getInputs().get(i);
         if (input.getResourceType() == ResourceType.Item && isItemValidForInputScript(input, inventoryItem, character)) {
            return input;
         }
      }

      return null;
   }

   public static ArrayList<InputScript> getAllValidInputScriptsForItem(CraftRecipe recipe, InventoryItem inventoryItem, IsoGameCharacter character) {
      ArrayList<InputScript> output = new ArrayList<>();

      for (int i = 0; i < recipe.getInputs().size(); i++) {
         InputScript input = recipe.getInputs().get(i);
         if (input.getResourceType() == ResourceType.Item && isItemValidForInputScript(input, inventoryItem, character)) {
            output.add(input);
         }
      }

      return output;
   }

   public static boolean isItemToolForRecipe(CraftRecipe recipe, InventoryItem inventoryItem, IsoGameCharacter character) {
      InputScript input = getValidInputScriptForItem(recipe, inventoryItem, character);
      return input != null && (input.hasFlag(InputFlag.ToolLeft) || input.hasFlag(InputFlag.ToolRight));
   }

   public static boolean isItemValidForRecipe(CraftRecipe recipe, InventoryItem inventoryItem, IsoGameCharacter character) {
      InputScript input = getValidInputScriptForItem(recipe, inventoryItem, character);
      return input != null;
   }

   public static boolean isItemValidForInputScript(InputScript input, InventoryItem inventoryItem, IsoGameCharacter character) {
      return input.getResourceType() == ResourceType.Item ? consumeInputItem(input, inventoryItem, true, null, character) : false;
   }

   public static boolean isValidRecipeForCharacter(
      CraftRecipe recipe, IsoGameCharacter character, CraftRecipeMonitor monitor, ArrayList<ItemContainer> containers
   ) {
      if (recipe == null) {
         DebugType.CraftLogic.debugln("Recipe is null");
         return false;
      }

      if (character != null && !validateHasRequiredSkill(recipe, character, containers)) {
         if (monitor != null) {
            monitor.log("Player doesn't have required skill for " + recipe.getScriptObjectFullType());
         }

         DebugType.CraftLogic.debugln("Player doesn't have required skill for " + recipe.getScriptObjectFullType());
         return false;
      } else if (character != null && recipe.needToBeLearn() && !character.isRecipeKnown(recipe, true)) {
         if (monitor != null) {
            monitor.log("Player doesn't know recipe " + recipe.getScriptObjectFullType());
         }

         DebugType.CraftLogic.debugln("Player doesn't know recipe " + recipe.getScriptObjectFullType());
         return false;
      } else {
         return true;
      }
   }

   private static boolean validateHasRequiredSkill(CraftRecipe recipe, IsoGameCharacter chr, ArrayList<ItemContainer> containers) {
      if (recipe.getRequiredSkillCount() > 0) {
         for (int i = 0; i < recipe.getRequiredSkillCount(); i++) {
            CraftRecipe.RequiredSkill skill = recipe.getRequiredSkill(i);
            if (chr.getPerkLevel(skill.getPerk()) < skill.getLevel()) {
               if (containers == null) {
                  return false;
               }

               if (!recipe.validateBenefitFromRecipeAtHand(chr, containers)) {
                  return false;
               }
            }
         }
      }

      return true;
   }

   public static boolean hasPlayerLearnedRecipe(CraftRecipe recipe, IsoGameCharacter character) {
      return recipe.hasPlayerLearned(character);
   }

   public static boolean hasPlayerRequiredSkill(CraftRecipe.RequiredSkill requiredSkill, IsoGameCharacter character) {
      return requiredSkill != null && character != null ? character.getPerkLevel(requiredSkill.getPerk()) >= requiredSkill.getLevel() : false;
   }

   public static int getAutoCraftCountItems(CraftRecipe recipe, ArrayList<InventoryItem> allItems) {
      int worstInputCount = 0;

      for (int i = 0; i < recipe.getInputs().size(); i++) {
         InputScript input = recipe.getInputs().get(i);
         if (input.getResourceType() == ResourceType.Item) {
            int currentInputCount = 0;
            int fullConsumeCount = 0;

            for (int j = 0; j < allItems.size(); j++) {
               InventoryItem inventoryItem = allItems.get(j);
               if (consumeInputItem(input, inventoryItem, true, null, null)) {
                  if (!input.isKeep()) {
                     fullConsumeCount++;
                  } else if (input.hasConsumeFromItem()) {
                     switch (input.getResourceType()) {
                        case Item:
                           currentInputCount += inventoryItem.getCurrentUses() / (int)input.getAmount();
                           break;
                        case Fluid:
                           currentInputCount += PZMath.fastfloor(inventoryItem.getFluidContainer().getAmount() / input.getAmount());
                           break;
                        case Energy:
                           currentInputCount += inventoryItem.getCurrentUses() / (int)input.getAmount();
                     }
                  } else {
                     currentInputCount++;
                  }
               }
            }

            if (fullConsumeCount > 0) {
               int consumes = PZMath.fastfloor((float)fullConsumeCount / input.getIntAmount());
               worstInputCount = PZMath.min(worstInputCount, consumes);
            } else if (currentInputCount > 0) {
               worstInputCount = PZMath.min(worstInputCount, currentInputCount);
            }

            if (worstInputCount == 0) {
               break;
            }
         }
      }

      return PZMath.max(0, worstInputCount);
   }

   private static boolean validateInputScript(InputScript inputScript, ResourceType resourceType, boolean testOnly) {
      if (inputScript != null && inputScript.getResourceType() == resourceType) {
         if (Core.debug && !testOnly && GameClient.client) {
            throw new RuntimeException("Recipes can only be tested on client, input=" + inputScript);
         } else {
            return true;
         }
      } else if (Core.debug) {
         throw new RuntimeException("Wrong InputScript.ResourceType for call or null, input=" + inputScript);
      } else {
         return false;
      }
   }

   private static boolean validateOutputScript(OutputScript outputScript, ResourceType resourceType, boolean testOnly) {
      if (outputScript != null && outputScript.getResourceType() == resourceType) {
         if (Core.debug && !testOnly && GameClient.client) {
            throw new RuntimeException("Recipes can only be tested on client, output=" + outputScript);
         } else {
            return true;
         }
      } else if (Core.debug) {
         throw new RuntimeException("Wrong OutputScript.ResourceType for call or null, output=" + outputScript);
      } else {
         return false;
      }
   }

   private static boolean isCurrentCraftActionPending(IsoGameCharacter player, KahluaTable action) {
      LuaTimedActionNew currentAction = player.getCharacterActions().isEmpty() ? null : (LuaTimedActionNew)player.getCharacterActions().getFirst();
      Boolean craftStarted = (Boolean)action.rawget("craftStarted");
      return currentAction != null && currentAction.getTable() == action && (craftStarted == null || !craftStarted);
   }

   private static boolean consumesEntireItem(InputScript inputScript, InventoryItem item) {
      return inputScript.isDestroy()
         || inputScript.hasFlag(InputFlag.DontReplace) && (item.getReplaceOnUse() != null || item.getScriptItem().getReplaceOnDeplete() != null)
         || inputScript.isItemCount();
   }

   public static float itemGetQueuedAmount(IsoGameCharacter player, InventoryItem item, CraftRecipeData.CacheData cacheData) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_Z3) && !pzopt.QueuedAmount.inStock()) { // pzopt: loops=Z3, the queue read once per state (pzopt.QueuedAmount)
         float pzoptRatio = cacheData != null && cacheData.getRecipeData() != null ? cacheData.getRecipeData().getVariableInputRatio() : 1.0F; // pzopt: loops=Z3, as below
         return pzopt.QueuedAmount.get(player, item, pzoptRatio, cacheData); // pzopt: loops=Z3
      } // pzopt: loops=Z3

      if (!GameServer.server && player != null && item != null) {
         KahluaTable table = (KahluaTable)LuaManager.env.rawget("ISTimedActionQueue");
         KahluaTable queues = (KahluaTable)table.rawget("queues");
         KahluaTable queue = (KahluaTable)queues.rawget(player);
         if (queue == null) {
            return 0.0F;
         }

         KahluaTable actions = (KahluaTable)queue.rawget("queue");
         if (actions == null) {
            return 0.0F;
         }

         float amount = 0.0F;
         KahluaTableIterator actionsIt = actions.iterator();

         while (actionsIt.advance()) {
            KahluaTable action = (KahluaTable)actionsIt.getValue();
            if ("ISHandcraftAction".equals(action.getMetatable().getString("Type")) && !isCurrentCraftActionPending(player, action)) {
               KahluaTable manualInputs = (KahluaTable)action.rawget("manualInputs");
               if (manualInputs != null) {
                  CraftRecipe recipe = (CraftRecipe)action.rawget("craftRecipe");
                  KahluaTableIterator inputsIt = manualInputs.iterator();

                  while (inputsIt.advance()) {
                     List<?> manualInputItems = (List<?>)inputsIt.getValue();
                     if (manualInputItems != null && manualInputItems.size() == 1 && manualInputItems.contains(item)) {
                        Double index = (Double)inputsIt.getKey();
                        if (index != null) {
                           InputScript inputScript = (InputScript)recipe.getIOForIndex((int)index.doubleValue());
                           if (inputScript != null) {
                              if (inputScript.hasConsumeFromItem()) {
                                 InputScript inputScript1 = inputScript.getConsumeFromItemScript();
                                 switch (inputScript1.getResourceType()) {
                                    case Item:
                                    case Energy:
                                       amount += (int)inputScript1.getAmount();
                                       break;
                                    case Fluid:
                                       amount += inputScript1.getAmount();
                                 }
                              } else {
                                 if (consumesEntireItem(inputScript, item)) {
                                    return Float.MAX_VALUE;
                                 }

                                 if (!inputScript.isKeep()) {
                                    float variableInputRatio = cacheData != null && cacheData.getRecipeData() != null
                                       ? cacheData.getRecipeData().getVariableInputRatio()
                                       : 1.0F;
                                    float variableAmount = inputScript.isVariableAmount()
                                       ? inputScript.getIntAmount() * variableInputRatio
                                       : inputScript.getIntAmount();
                                    float amountTruncated = variableAmount > 1.0E-5F ? (float)Math.ceil(variableAmount) : 0.0F;
                                    float itemScale = inputScript.getRelativeScale(item.getScriptItem().getFullName());
                                    amount += (int)(amountTruncated * itemScale);
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         return amount;
      } else {
         return 0.0F;
      }
   }

   protected static boolean consumeInputFromResources(
      InputScript input,
      List<Resource> resources,
      boolean testOnly,
      CraftRecipeData.CacheData cacheData,
      IsoGameCharacter character,
      Set<Resource> usedResources
   ) {
      if (input != null && resources != null) {
         switch (input.getResourceType()) {
            case Item:
               return consumeInputItem(input, resources, testOnly, cacheData, character, usedResources);
            case Fluid:
               return consumeInputFluid(input, resources, testOnly, cacheData, 0.0F);
            case Energy:
               return consumeInputEnergy(input, resources, testOnly, cacheData);
            default:
               return false;
         }
      } else {
         return false;
      }
   }

   protected static boolean consumeInputItem(
      InputScript input,
      List<Resource> resources,
      boolean testOnly,
      CraftRecipeData.CacheData cacheData,
      IsoGameCharacter character,
      Set<Resource> usedResources
   ) {
      if (!validateInputScript(input, ResourceType.Item, testOnly)) {
         return false;
      }

      if (resources != null && !resources.isEmpty()) {
         float targetRequiredAmount = input.getIntAmount();
         float maxAllowedAmount = input.getIntMaxAmount();
         if (input.hasConsumeFromItem()) {
            InputScript consumeScript = input.getConsumeFromItemScript();
            targetRequiredAmount = consumeScript.getAmount();
            maxAllowedAmount = consumeScript.getMaxAmount();
         }

         if (targetRequiredAmount <= 0.0F) {
            return false;
         }

         HashSet<InventoryItem> tempUsedItems = new HashSet<>();
         HashSet<Resource> tempUsedResources = new HashSet<>();
         HashMap<InventoryItem, Resource> tempConsumedUsedItems = new HashMap<>();
         HashMap<Resource, ArrayList<InventoryItem>> tempVariableOverfillUsedItems = new HashMap<>();
         float requiredAmount = targetRequiredAmount;
         float allowedAmount = maxAllowedAmount;
         boolean canMoveItemsToOutput = true;
         List<Item> inputItems = input.getPossibleInputItems();
         Set<String> pzoptTypes = inputItems.size() > 4 && pzopt.LoopAb.on(pzopt.LoopAb.I_B1104) ? pzoptTypesIn(resources, input) : null; // pzopt: loops=B1104

         for (int j = 0; j < inputItems.size(); j++) {
            if (pzoptTypes != null && !pzoptTypes.contains(inputItems.get(j).getFullName())) { // pzopt: loops=B1104, no item of this type in any resource: the round would change nothing
               if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1104, !pzoptHolds(resources, input, inputItems.get(j))); // pzopt: devLoopCheck
               continue; // pzopt: loops=B1104
            } // pzopt: loops=B1104
            for (int idx = 0; idx < resources.size(); idx++) {
               Resource resource = resources.get(idx);
               if (resource != null
                  && !resource.isEmpty()
                  && input.getResourceType() == resource.getType()
                  && !usedResources.contains(resource)
                  && !tempUsedResources.contains(resource)) {
                  for (int i = 0; i < resource.getItemAmount(); i++) {
                     InventoryItem inventoryItem = resource.peekItem(i);
                     if (inventoryItem.getScriptItem().getFullName().equals(inputItems.get(j).getFullName()) && !tempUsedItems.contains(inventoryItem)) {
                        float preUsedFluidAvail = 0.0F;
                        if (!testOnly && input.hasConsumeFromItem()) {
                           InputScript consumeScript = input.getConsumeFromItemScript();
                           switch (consumeScript.getResourceType()) {
                              case Fluid:
                                 preUsedFluidAvail = inventoryItem.getFluidContainer().getAmount();
                           }
                        }

                        if (consumeInputItem(input, inventoryItem, testOnly, cacheData, character)) {
                           tempUsedItems.add(inventoryItem);
                           tempUsedResources.add(resource);
                           if (!testOnly) {
                              if (!(requiredAmount > 1.0E-5F)) {
                                 tempVariableOverfillUsedItems.computeIfAbsent(resource, k -> new ArrayList<>()).add(inventoryItem);
                              } else {
                                 tempConsumedUsedItems.put(inventoryItem, resource);
                                 canMoveItemsToOutput = canMoveItemsToOutput && resource.canMoveItemsToOutput();
                              }
                           }

                           float uses = input.isItemCount() ? 1.0F : inventoryItem.getCurrentUses();
                           float scale = input.getRelativeScale(inventoryItem.getFullType());
                           float requses = uses / scale;
                           if (input.hasConsumeFromItem()) {
                              InputScript script = input.getConsumeFromItemScript();
                              switch (script.getResourceType()) {
                                 case Fluid:
                                    if (!testOnly) {
                                       float postUsedFluidAvail = inventoryItem.getFluidContainer().getAmount();
                                       uses = preUsedFluidAvail - postUsedFluidAvail;
                                       requses = uses;
                                    } else {
                                       uses = inventoryItem.getFluidContainer().getAmount();
                                       requses = uses;
                                    }
                              }
                           }

                           uses = Math.min(requses, uses);
                           requiredAmount -= uses;
                           allowedAmount -= uses;
                           if (allowedAmount <= 1.0E-5F) {
                              break;
                           }
                        }
                     }
                  }
               }
            }

            if (requiredAmount <= 1.0E-5F) {
               if (cacheData != null && !canMoveItemsToOutput) {
                  cacheData.setMoveToOutputs(false);
               }

               if (!testOnly && (!input.isKeep() || canMoveItemsToOutput)) {
                  for (Entry<InventoryItem, Resource> entry : tempConsumedUsedItems.entrySet()) {
                     InventoryItem item = entry.getKey();
                     ResourceItem resourceItem = (ResourceItem)entry.getValue();
                     InventoryItem removedItem = resourceItem.removeItem(item);
                     if ((removedItem == null || removedItem != item) && Core.debug) {
                        throw new RuntimeException("Item didn't get removed.");
                     }
                  }

                  cacheData.getRecipeData().addOverfilledResource(input, tempVariableOverfillUsedItems);
               }

               if (input.isVariableAmount()) {
                  float filledAmount = Math.min(targetRequiredAmount - requiredAmount, maxAllowedAmount);
                  float filledRatio = filledAmount / targetRequiredAmount;
                  cacheData.getRecipeData().setCalculatedVariableInputRatio(Math.min(cacheData.getRecipeData().getCalculatedVariableInputRatio(), filledRatio));
               }

               usedResources.addAll(tempUsedResources);
               return true;
            }

            if (input.isExclusive()) {
               requiredAmount = targetRequiredAmount;
               allowedAmount = maxAllowedAmount;
               tempUsedItems.clear();
               tempUsedResources.clear();
               tempVariableOverfillUsedItems.clear();
            }
         }

         return false;
      } else {
         return false;
      }
   }

   protected static boolean consumeInputItem(
      InputScript input, InventoryItem inventoryItem, boolean testOnly, CraftRecipeData.CacheData cacheData, IsoGameCharacter character
   ) {
      if (!validateInputScript(input, ResourceType.Item, testOnly)) {
         return false;
      }

      boolean success = consumeInputItemInternal(input, inventoryItem, testOnly, cacheData, character);
      float useQueued = success && testOnly ? itemGetQueuedAmount(character, inventoryItem, cacheData) : 0.0F;
      if (testOnly && success && (useQueued == Float.MAX_VALUE || !input.hasConsumeFromItem() && inventoryItem.getCurrentUses() < (int)useQueued)) {
         success = false;
      }

      boolean moveToOutput = input.isKeep();
      if (success && input.hasConsumeFromItem()) {
         InputScript script = input.getConsumeFromItemScript();
         switch (script.getResourceType()) {
            case Item:
               success = consumeInputItemUsesInternal(script, inventoryItem, testOnly, cacheData, (int)useQueued);
               if (success && !input.isDestroy()) {
                  moveToOutput = inventoryItem.getCurrentUses() < input.getAmount() + useQueued;
               }
               break;
            case Fluid:
               success = consumeInputFluidInternal(script, inventoryItem.getFluidContainer(), testOnly, cacheData, useQueued);
               if (success) {
                  moveToOutput = inventoryItem.getFluidContainer().getAmount() < input.getAmount() + useQueued;
               }
               break;
            case Energy:
               success = consumeInputEnergyFromItemInternal(script, inventoryItem, testOnly, cacheData, (int)useQueued);
               if (success) {
                  moveToOutput = inventoryItem.getCurrentUses() < input.getAmount() + useQueued;
               }
         }
      }

      if (success && input.hasCreateToItem()) {
         OutputScript script = input.getCreateToItemScript();
         switch (script.getResourceType()) {
            case Item:
               success = createOutputItemUsesInternal(script, inventoryItem, testOnly, cacheData, (int)useQueued);
               break;
            case Fluid:
               success = createOutputFluidInternal(script, inventoryItem.getFluidContainer(), testOnly, cacheData, useQueued);
               break;
            case Energy:
               success = createOutputEnergyToItemInternal(script, inventoryItem, testOnly, cacheData, (int)useQueued);
         }
      }

      if (success) {
         if (cacheData != null) {
            cacheData.setMoveToOutputs(moveToOutput);
         }

         return true;
      } else {
         if (cacheData != null) {
            cacheData.softReset();
         }

         return false;
      }
   }

   /** pzopt: loops=B1104, the types of the items in the resources that an input of this kind looks at; items only leave them after the search. */
   private static Set<String> pzoptTypesIn(List<Resource> resources, InputScript input) { // pzopt: loops=B1104
      HashSet<String> types = new HashSet<>(); // pzopt: loops=B1104
      for (int i = 0; i < resources.size(); i++) { // pzopt: loops=B1104
         Resource resource = resources.get(i); // pzopt: loops=B1104
         if (resource == null || resource.isEmpty() || input.getResourceType() != resource.getType()) continue; // pzopt: loops=B1104
         for (int k = 0; k < resource.getItemAmount(); k++) { // pzopt: loops=B1104
            types.add(resource.peekItem(k).getScriptItem().getFullName()); // pzopt: loops=B1104
         } // pzopt: loops=B1104
      } // pzopt: loops=B1104
      return types; // pzopt: loops=B1104
   } // pzopt: loops=B1104

   private static boolean pzoptHolds(List<Resource> resources, InputScript input, Item type) { // pzopt: devLoopCheck
      for (Resource resource : resources) { // pzopt: devLoopCheck
         if (resource == null || resource.isEmpty() || input.getResourceType() != resource.getType()) continue; // pzopt: devLoopCheck
         for (int i = 0; i < resource.getItemAmount(); i++) { // pzopt: devLoopCheck
            if (resource.peekItem(i).getScriptItem().getFullName().equals(type.getFullName())) return true; // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
      } // pzopt: devLoopCheck
      return false; // pzopt: devLoopCheck
   } // pzopt: devLoopCheck

   /** pzopt: loops=B1105, an input of the recipe lists the item's type; without that consumeInputItemInternal is false for every input. */
   private static boolean pzoptUses(CraftRecipe recipe, InventoryItem item) { // pzopt: loops=B1105
      zombie.scripting.objects.Item script = item.getScriptItem(); // pzopt: loops=B1104
      for (int i = 0; i < recipe.getInputs().size(); i++) { // pzopt: loops=B1104
         InputScript input = recipe.getInputs().get(i); // pzopt: loops=B1104
         if (input.getResourceType() == ResourceType.Item && input.containsItem(script)) return true; // pzopt: loops=B1104
      } // pzopt: loops=B1104
      return false; // pzopt: loops=B1104
   } // pzopt: loops=B1104

   private static boolean consumeInputItemInternal(
      InputScript input, InventoryItem inventoryItem, boolean testOnly, CraftRecipeData.CacheData cacheData, IsoGameCharacter character
   ) {
      Item item = inventoryItem.getScriptItem();
      if (item == null) {
         return false;
      }

      if (input.containsItem(item)) {
         String inputItemType = inventoryItem.getType();
         if (!input.getParentRecipe().OnTestItem(inventoryItem, character)) {
            return false;
         }

         if (!input.doesItemPassRoutineStatusTests(inventoryItem, character)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails routine status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (!input.doesItemPassClothingTypeStatusTests(inventoryItem)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails clothing status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (!input.doesItemPassSharpnessStatusTests(inventoryItem)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails sharpness status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (!input.doesItemPassDamageStatusTests(inventoryItem)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails damage status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (!input.doesItemPassIsOrNotEmptyAndFullTests(inventoryItem)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails empty/full status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (!input.doesItemPassFoodAndCookingTests(inventoryItem)) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails food/cooking status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
            return false;
         }

         if (input.hasFlag(InputFlag.IsEmptyContainer) && inventoryItem instanceof InventoryContainer bag && !bag.isEmpty()) {
            DebugType.CraftLogic
               .debugln(inputItemType + " fails empty bag status test for " + input.getParentRecipe().getName() + " - " + input.getOriginalLine());
         }

         if (cacheData != null) {
            cacheData.addAppliedItem(inventoryItem);
         }

         return true;
      } else {
         return false;
      }
   }

   private static boolean consumeInputItemUsesInternal(
      InputScript input, InventoryItem inventoryItem, boolean testOnly, CraftRecipeData.CacheData cacheData, int useQueued
   ) {
      if (inventoryItem instanceof DrainableComboItem comboItem) {
         Item item = inventoryItem.getScriptItem();
         if (item == null || !input.containsItem(item)) {
            return false;
         }

         if (input.hasFlag(InputFlag.IsFull) && !comboItem.isFullUses()) {
            return false;
         }

         int useAmount = 0;
         if (input.getAmount() > 0.0F) {
            useAmount = (int)input.getAmount();
         }

         if (comboItem.getCurrentUses() >= useAmount + useQueued) {
            if (!testOnly && !input.isKeep()) {
               comboItem.setCurrentUses(comboItem.getCurrentUses() - useAmount);
            }

            if (cacheData != null) {
               cacheData.usesConsumed = useAmount;
            }

            return true;
         }
      }

      return false;
   }

   private static boolean consumeInputFluid(InputScript input, List<Resource> resources, boolean testOnly, CraftRecipeData.CacheData cacheData, float useQueued) {
      if (!validateInputScript(input, ResourceType.Fluid, testOnly)) {
         return false;
      }

      for (Resource resource : resources) {
         if (resource != null
            && resource.getType() == ResourceType.Fluid
            && !resource.isEmpty()
            && consumeInputFluidInternal(input, ((ResourceFluid)resource).getFluidContainer(), testOnly, cacheData, useQueued)) {
            return true;
         }
      }

      return false;
   }

   private static boolean consumeInputFluidInternal(
      InputScript input, FluidContainer fc, boolean testOnly, CraftRecipeData.CacheData cacheData, float useQueued
   ) {
      if (fc != null && !fc.isEmpty()) {
         if (input.hasFlag(InputFlag.IsFull) && !fc.isFull()) {
            return false;
         }

         float requiredFluid = input.getAmount();
         InputScript parentScript = input.hasParentScript() ? input.getParentScript() : input;
         if (parentScript.isItemCount() && fc.getAmount() < requiredFluid + useQueued) {
            return false;
         }

         if (cacheData != null) {
            requiredFluid = input.getAmount() - cacheData.fluidConsumed;
         }

         if (input.isFluidMatch(fc)) {
            float fluidToTake = Math.min(requiredFluid, Math.max(fc.getAmount() - useQueued, 0.0F));
            if (fluidToTake < 1.0E-5F) {
               return false;
            }

            if (!testOnly) {
               if (cacheData != null) {
                  FluidSample newSample = fc.createFluidSample(fluidToTake);
                  cacheData.fluidSample.combineWith(newSample);
                  newSample.release();
               }

               if (!input.isKeep()) {
                  if (cacheData != null) {
                     FluidConsume newConsume = fc.removeFluid(fluidToTake, true);
                     cacheData.fluidConsume.combineWith(newConsume);
                     newConsume.release();
                  } else {
                     fc.removeFluid(fluidToTake, false);
                  }

                  if (fc.getGameEntity() != null) {
                     fc.getGameEntity().sendSyncEntity(null);
                  }
               }
            }

            if (cacheData != null) {
               cacheData.fluidConsumed += fluidToTake;
            }

            return true;
         }
      }

      return false;
   }

   private static boolean consumeInputEnergy(InputScript input, List<Resource> resources, boolean testOnly, CraftRecipeData.CacheData cacheData) {
      if (!validateInputScript(input, ResourceType.Energy, testOnly)) {
         return false;
      }

      for (Resource resource : resources) {
         if (resource != null && resource.getType() == ResourceType.Energy && !resource.isEmpty()) {
            ResourceEnergy resourceEnergy = (ResourceEnergy)resource;
            if ((!input.hasFlag(InputFlag.IsFull) || resource.isFull())
               && resourceEnergy.getEnergyAmount() >= input.getAmount()
               && input.isEnergyMatch(resourceEnergy.getEnergy())) {
               if (!input.isKeep() && !testOnly) {
                  resourceEnergy.setEnergyAmount(resource.getEnergyAmount() - input.getAmount());
               }

               if (cacheData != null) {
                  cacheData.energyConsumed = input.getAmount();
               }

               return true;
            }
         }
      }

      return false;
   }

   private static boolean consumeInputEnergyFromItemInternal(
      InputScript input, InventoryItem inventoryItem, boolean testOnly, CraftRecipeData.CacheData cacheData, int useQueued
   ) {
      if (inventoryItem instanceof DrainableComboItem comboItem) {
         if (input.hasFlag(InputFlag.IsFull) && !comboItem.isFullUses()) {
            return false;
         }

         int useAmount = input.getAmount() > 0.0F ? (int)input.getAmount() : 1;
         if (comboItem.getCurrentUses() >= useAmount + useQueued && input.isEnergyMatch(comboItem)) {
            if (!testOnly && !input.isKeep()) {
               comboItem.setCurrentUses(comboItem.getCurrentUses() - useAmount);
            }

            if (cacheData != null) {
               cacheData.energyConsumed = useAmount;
            }

            return true;
         }
      }

      return false;
   }

   protected static boolean createOutputToResource(OutputScript output, Resource resource, boolean testOnly, CraftRecipeData.CacheData cacheData) {
      if (output != null && resource != null && output.getResourceType() == resource.getType()) {
         switch (output.getResourceType()) {
            case Fluid:
               return createOutputFluid(output, resource, testOnly, cacheData);
            case Energy:
               return createOutputEnergy(output, resource, testOnly, cacheData);
            default:
               return false;
         }
      } else {
         return false;
      }
   }

   protected static boolean createOutputItem(OutputScript output, Item item, boolean testOnly, CraftRecipeData.CacheData cacheData, IsoGameCharacter character) {
      if (!validateOutputScript(output, ResourceType.Item, testOnly)) {
         return false;
      }

      boolean success = createOutputItemInternal(output, item, testOnly, cacheData, character);
      if (success && !testOnly && output.hasCreateToItem() && cacheData.getMostRecentItem() != null) {
         OutputScript script = output.getCreateToItemScript();
         boolean b = false;
         InventoryItem inventoryItem = cacheData.getMostRecentItem();
         assert inventoryItem != null;
         switch (script.getResourceType()) {
            case Item:
               b = createOutputItemUsesInternal(script, inventoryItem, testOnly, cacheData, 0);
               break;
            case Fluid:
               b = createOutputFluidInternal(script, inventoryItem.getFluidContainer(), testOnly, cacheData, 0.0F);
               break;
            case Energy:
               b = createOutputEnergyToItemInternal(script, inventoryItem, testOnly, cacheData, 0);
         }

         if (!b) {
            DebugType.General.warn("unable to create uses/fluid/energy to item: " + (item != null ? item.getFullName() : "unknown"));
         }
      }

      if (success) {
         return true;
      }

      cacheData.softReset();
      return false;
   }

   private static boolean createOutputItemInternal(OutputScript output, Item item, boolean testOnly, CraftRecipeData.CacheData data, IsoGameCharacter character) {
      if (!testOnly && output.getChance() < 1.0F && Rand.Next(0.0F, 1.0F) > output.getChance()) {
         return true;
      }

      if (item != null && item.getFullName() != null) {
         if (!testOnly) {
            InventoryItem inventoryItem = InventoryItemFactory.CreateItem(item.getFullName());
            if (inventoryItem != null) {
               if (data != null) {
                  data.addAppliedItem(inventoryItem);
               }

               if (output.hasFlag(OutputFlag.IsBlunt) && inventoryItem.hasSharpness()) {
                  inventoryItem.setSharpness(0.0F);
               }

               if (output.hasFlag(OutputFlag.HasOneUse)) {
                  inventoryItem.setCurrentUses(1);
               }

               if (output.hasFlag(OutputFlag.HasNoUses)) {
                  inventoryItem.setCurrentUses(0);
               }

               if (output.hasFlag(OutputFlag.SetActivated)) {
                  inventoryItem.setCurrentUses(0);
               }

               if (output.hasFlag(OutputFlag.EquipSecondary) && character != null) {
                  if (character.getPrimaryHandItem() == character.getSecondaryHandItem()) {
                     character.setPrimaryHandItem(null);
                  }

                  character.setSecondaryHandItem(inventoryItem);
               }
            } else {
               DebugType.General.warn("Failed to create item: " + item.getFullName());
            }
         }

         return true;
      } else {
         return false;
      }
   }

   private static boolean createOutputItemUsesInternal(
      OutputScript output, InventoryItem targetItem, boolean testOnly, CraftRecipeData.CacheData cacheData, int useQueued
   ) {
      if (targetItem instanceof DrainableComboItem comboItem) {
         int stored = Math.max(targetItem.getCurrentUses() - useQueued, 0);
         if (stored > 0 && output.hasFlag(OutputFlag.ForceEmpty)) {
            stored = 0;
            if (!testOnly) {
               comboItem.setCurrentUses(0);
            }
         }

         if (stored > 0 && output.hasFlag(OutputFlag.IsEmpty)) {
            return false;
         }

         int createAmount = output.getAmount() > 0.0F ? (int)output.getAmount() : 1;
         int amount = PZMath.min(createAmount, comboItem.getMaxUses() - stored);
         if (output.hasFlag(OutputFlag.AlwaysFill)) {
            amount = comboItem.getMaxUses() - stored;
         }

         if (amount <= 0) {
            return false;
         }

         if (amount < createAmount && output.hasFlag(OutputFlag.RespectCapacity)) {
            return false;
         }

         if (!testOnly && output.getChance() < 1.0F && Rand.Next(0.0F, 1.0F) > output.getChance()) {
            return true;
         }

         if (!testOnly) {
            comboItem.setCurrentUses(PZMath.min(comboItem.getCurrentUses() + amount, comboItem.getMaxUses()));
         }

         if (cacheData != null) {
            cacheData.usesCreated = amount;
         }

         return true;
      } else {
         return false;
      }
   }

   private static boolean createOutputFluid(OutputScript output, Resource resource, boolean testOnly, CraftRecipeData.CacheData cacheData) {
      if (!validateOutputScript(output, ResourceType.Fluid, testOnly)) {
         return false;
      } else {
         return resource != null && resource.getType() == ResourceType.Fluid && !resource.isFull()
            ? createOutputFluidInternal(output, ((ResourceFluid)resource).getFluidContainer(), testOnly, cacheData, 0.0F)
            : false;
      }
   }

   private static boolean createOutputFluidInternal(
      OutputScript output, FluidContainer fc, boolean testOnly, CraftRecipeData.CacheData cacheData, float useQueued
   ) {
      if (output.getFluid() == null) {
         return false;
      }

      if (fc != null && !fc.isFull()) {
         float stored = Math.max(fc.getAmount() - useQueued, 0.0F);
         if (stored > 0.0F && output.hasFlag(OutputFlag.ForceEmpty)) {
            stored = 0.0F;
            if (!testOnly) {
               fc.Empty();
            }
         }

         if (stored > 0.0F && output.hasFlag(OutputFlag.IsEmpty)) {
            return false;
         }

         float amount = PZMath.min(output.getAmount(), fc.getCapacity() - stored);
         if (output.hasFlag(OutputFlag.AlwaysFill)) {
            amount = fc.getCapacity() - stored;
         }

         if (amount <= 0.0F) {
            return false;
         }

         if (amount < output.getAmount() && output.hasFlag(OutputFlag.RespectCapacity)) {
            return false;
         }

         if (!fc.canAddFluid(output.getFluid())) {
            return false;
         }

         if (!testOnly && output.getChance() < 1.0F && Rand.Next(0.0F, 1.0F) > output.getChance()) {
            return true;
         }

         if (!testOnly) {
            fc.addFluid(output.getFluid(), amount);
         }

         if (cacheData != null) {
            cacheData.fluidCreated = amount;
         }

         return true;
      } else {
         return false;
      }
   }

   private static boolean createOutputEnergy(OutputScript output, Resource resource, boolean testOnly, CraftRecipeData.CacheData cacheData) {
      if (!validateOutputScript(output, ResourceType.Energy, testOnly)) {
         return false;
      }

      if (resource != null && !resource.isFull()) {
         ResourceEnergy resourceEnergy = (ResourceEnergy)resource;
         if (resourceEnergy.getEnergy() != null && resourceEnergy.getEnergy().equals(output.getEnergy())) {
            float stored = resource.getEnergyAmount();
            if (stored > 0.0F && output.hasFlag(OutputFlag.ForceEmpty)) {
               stored = 0.0F;
               if (!testOnly) {
                  resourceEnergy.setEnergyAmount(0.0F);
               }
            }

            if (stored > 0.0F && output.hasFlag(OutputFlag.IsEmpty)) {
               return false;
            }

            float amount = PZMath.min(output.getAmount(), resourceEnergy.getEnergyCapacity() - stored);
            if (output.hasFlag(OutputFlag.AlwaysFill)) {
               amount = resourceEnergy.getEnergyCapacity() - stored;
            }

            if (amount < 0.0F) {
               return false;
            }

            if (amount < output.getAmount() && output.hasFlag(OutputFlag.RespectCapacity)) {
               return false;
            }

            if (!testOnly && output.getChance() < 1.0F && Rand.Next(0.0F, 1.0F) > output.getChance()) {
               return true;
            }

            if (!testOnly) {
               resourceEnergy.setEnergyAmount(resource.getEnergyAmount() + amount);
            }

            if (cacheData != null) {
               cacheData.energyCreated = amount;
            }

            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean createOutputEnergyToItemInternal(
      OutputScript output, InventoryItem targetItem, boolean testOnly, CraftRecipeData.CacheData cacheData, int useQueued
   ) {
      if (targetItem instanceof DrainableComboItem comboItem) {
         if (comboItem.isEnergy() && comboItem.getEnergy() != null && comboItem.getEnergy().equals(output.getEnergy())) {
            int stored = Math.max(comboItem.getCurrentUses() - useQueued, 0);
            if (stored > 0 && output.hasFlag(OutputFlag.ForceEmpty)) {
               stored = 0;
               if (!testOnly) {
                  comboItem.setCurrentUses(0);
               }
            }

            if (stored > 0 && output.hasFlag(OutputFlag.IsEmpty)) {
               return false;
            }

            int createAmount = output.getAmount() > 0.0F ? (int)output.getAmount() : 1;
            int amount = PZMath.min(createAmount, comboItem.getMaxUses() - stored);
            if (output.hasFlag(OutputFlag.AlwaysFill)) {
               amount = comboItem.getMaxUses() - stored;
            }

            if (amount <= 0) {
               return false;
            }

            if (amount < createAmount && output.hasFlag(OutputFlag.RespectCapacity)) {
               return false;
            }

            if (!testOnly && output.getChance() < 1.0F && Rand.Next(0.0F, 1.0F) > output.getChance()) {
               return true;
            }

            if (!testOnly) {
               comboItem.setCurrentUses(PZMath.min(comboItem.getCurrentUses() + amount, comboItem.getMaxUses()));
            }

            if (cacheData != null) {
               cacheData.energyCreated = amount;
            }

            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public static ArrayList<CraftRecipe> getUniqueRecipeItems(InventoryItem item, IsoGameCharacter chr, ArrayList<ItemContainer> containers) {
      RecipeList.clear();
      List<CraftRecipe> allRecipes = queryRecipes(CraftRecipeTag.IN_HAND_CRAFT, CraftRecipeTag.ANY_SURFACE_CRAFT);
      HandcraftLogic logic = new HandcraftLogic(chr, null, null);
      logic.setIsoObject(logic.findCraftSurface(chr, 2));
      logic.setContainers(containers);

      for (int i = 0; i < allRecipes.size(); i++) {
         CraftRecipe recipe = allRecipes.get(i);
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1105) && recipe != null && !pzoptUses(recipe, item)) { // pzopt: loops=B1105, the cheap half of the question first
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1105, getValidInputScriptForItem(recipe, item, chr) == null); // pzopt: devLoopCheck
            continue; // pzopt: loops=B1105
         } // pzopt: loops=B1105
         if (isValidRecipeForCharacter(recipe, chr, null, containers) && getValidInputScriptForItem(recipe, item, chr) != null && recipe.OnTestItem(item, chr)) {
            logic.setRecipeFromContextClick(recipe, item);
            if (logic.canPerformCurrentRecipe()) {
               RecipeList.add(recipe);
            }
         }
      }

      return RecipeList;
   }

   private static class CraftRecipeListProvider implements BackingListProvider<CraftRecipe> {
      public ArrayList<CraftRecipe> getTaggedObjectList() {
         return ScriptManager.instance.getAllCraftRecipes();
      }
   }

   public enum FilterMode {
      Name,
      ModName,
      Tags,
      InputName,
      OutputName;
   }
}
