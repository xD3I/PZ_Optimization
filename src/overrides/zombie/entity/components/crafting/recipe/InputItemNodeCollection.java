package zombie.entity.components.crafting.recipe;

import java.util.ArrayList;
import java.util.HashMap;
import zombie.characters.IsoGameCharacter;
import zombie.entity.components.crafting.InputFlag;
import zombie.inventory.InventoryItem;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.objects.Item;
import zombie.util.list.PZArrayUtil;

public class InputItemNodeCollection {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.components.crafting.recipe.InputItemNodeCollection"); // pzopt
   }

   private final ArrayList<InputItemNode> inputItemNodes = new ArrayList<>();
   private final ArrayList<InputItemNode> oldInputItemNodes = new ArrayList<>();
   private final HashMap<Item, HashMap<InputScript, InputItemNode>> oldInputItemNodeMap = new HashMap<>();
   private boolean inputItemNodesDirty;
   private final boolean filterItemsByRecipe;
   private final boolean startExpanded;
   private IsoGameCharacter character;
   private CraftRecipe recipe;
   private final ArrayList<InventoryItem> allItems = new ArrayList<>();

   public InputItemNodeCollection(boolean filterItemsByRecipe, boolean startExpanded) {
      this.filterItemsByRecipe = filterItemsByRecipe;
      this.startExpanded = startExpanded;
   }

   public void setCharacter(IsoGameCharacter character) {
      this.character = character;
   }

   public IsoGameCharacter getCharacter() {
      return this.character;
   }

   public void setRecipe(CraftRecipe craftRecipe) {
      this.recipe = craftRecipe;
      this.setDirty();
   }

   public void setItems(ArrayList<InventoryItem> items) {
      this.allItems.clear();
      PZArrayUtil.addAll(this.allItems, items);
      this.setDirty();
   }

   public ArrayList<InputItemNode> getInputItemNodes() {
      if (this.inputItemNodesDirty) {
         this.rebuildInputItemNodes(this.allItems, this.recipe);
      }

      return this.inputItemNodes;
   }

   public ArrayList<InputItemNode> getInputItemNodesForInput(InputScript input) {
      ArrayList<InputItemNode> outputs = new ArrayList<>();
      ArrayList<InputItemNode> inputs = this.getInputItemNodes();

      for (int i = 0; i < inputs.size(); i++) {
         if (inputs.get(i).getFirstMatchedInputScript() == input) {
            outputs.add(this.getInputItemNodes().get(i));
         }
      }

      return outputs;
   }

   public boolean isDirty() {
      return this.inputItemNodesDirty;
   }

   public void setDirty() {
      this.inputItemNodesDirty = true;
   }

   private void rebuildInputItemNodes(ArrayList<InventoryItem> allItems, CraftRecipe recipe) {
      if (this.inputItemNodesDirty) {
         this.oldInputItemNodes.clear();
         this.oldInputItemNodeMap.clear();
         if (!this.inputItemNodes.isEmpty()) {
            for (int i = 0; i < this.inputItemNodes.size(); i++) {
               InputItemNode node = this.inputItemNodes.get(i);
               this.oldInputItemNodes.add(node);
               if (this.oldInputItemNodeMap.get(node.scriptItem) == null) {
                  this.oldInputItemNodeMap.put(node.scriptItem, new HashMap<>());
               }

               this.oldInputItemNodeMap.get(node.scriptItem).put(node.firstMatchedInputScript, node);
            }
         }

         this.inputItemNodes.clear();
         if (!allItems.isEmpty() && recipe != null) {
            this.pzoptIndexNodes(); // pzopt: loops=B1107
            for (int i = 0; i < allItems.size(); i++) {
               InventoryItem inventoryItem = allItems.get(i);
               ArrayList<InputScript> inputScripts = CraftRecipeManager.getAllValidInputScriptsForItem(recipe, inventoryItem, this.getCharacter());
               if (inputScripts.isEmpty()) {
                  if (!this.filterItemsByRecipe) {
                     this.rebuildInputItemNode(null, inventoryItem);
                  }
               } else {
                  for (int l = 0; l < inputScripts.size(); l++) {
                     this.rebuildInputItemNode(inputScripts.get(l), inventoryItem);
                  }
               }
            }

            this.pzoptByItem = null; // pzopt: loops=B1107
            this.inputItemNodes.sort(InputItemNode.inputItemNodeComparator);
         }

         for (int i = 0; i < this.oldInputItemNodes.size(); i++) {
            InputItemNode.Release(this.oldInputItemNodes.get(i));
         }

         this.inputItemNodesDirty = false;
      }
   }

   private java.util.IdentityHashMap<zombie.scripting.objects.Item, ArrayList<InputItemNode>> pzoptByItem; // pzopt: loops=B1107, the nodes of the rebuild that is running, by item type; null outside of it, game thread

   private void pzoptIndexNodes() { // pzopt: loops=B1107
      this.pzoptByItem = pzopt.LoopAb.on(pzopt.LoopAb.I_B1107) ? new java.util.IdentityHashMap<>() : null; // pzopt: loops=B1107
   } // pzopt: loops=B1107

   private int pzoptStockHits(InputScript inputScript, InventoryItem inventoryItem) { // pzopt: loops=B1107
      int hits = 0; // pzopt: loops=B1107
      for (int k = 0; k < this.inputItemNodes.size(); k++) { // pzopt: loops=B1107
         InputItemNode node = this.inputItemNodes.get(k); // pzopt: loops=B1107
         if (node.firstMatchedInputScript == inputScript && node.scriptItem == inventoryItem.getScriptItem()) hits++; // pzopt: loops=B1107
      } // pzopt: loops=B1107
      return hits; // pzopt: loops=B1107
   } // pzopt: loops=B1107

   private void rebuildInputItemNode(InputScript inputScript, InventoryItem inventoryItem) {
      boolean nodeFound = false;

      ArrayList<InputItemNode> pzoptNodes = null; // pzopt: loops=B1107
      if (this.pzoptByItem != null) { // pzopt: loops=B1107, the nodes of this item type; there is one per input line
         pzoptNodes = this.pzoptByItem.computeIfAbsent(inventoryItem.getScriptItem(), pzoptKey -> new ArrayList<>(2)); // pzopt: loops=B1107
         for (int k = 0; k < pzoptNodes.size() && !nodeFound; k++) { // pzopt: loops=B1107
            InputItemNode node = pzoptNodes.get(k); // pzopt: loops=B1107
            if (node.firstMatchedInputScript == inputScript) { // pzopt: loops=B1107
               node.items.add(inventoryItem); // pzopt: loops=B1107
               nodeFound = true; // pzopt: loops=B1107
            } // pzopt: loops=B1107
         } // pzopt: loops=B1107
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B1107, this.pzoptStockHits(inputScript, inventoryItem) == (nodeFound ? 1 : 0)); // pzopt: devLoopCheck
      } // pzopt: loops=B1107
      for (int k = pzoptNodes != null ? this.inputItemNodes.size() : 0; k < this.inputItemNodes.size(); k++) { // pzopt: loops=B1107
         InputItemNode inputItemNode = this.inputItemNodes.get(k);
         if (inputItemNode.firstMatchedInputScript == inputScript && inputItemNode.scriptItem == inventoryItem.getScriptItem()) {
            inputItemNode.items.add(inventoryItem);
            nodeFound = true;
         }
      }

      if (!nodeFound) {
         InputItemNode inputItemNode = InputItemNode.Alloc(this.recipe, inventoryItem.getScriptItem());
         inputItemNode.firstMatchedInputScript = inputScript;
         inputItemNode.isToolRight = inputScript != null ? inputScript.hasFlag(InputFlag.ToolRight) : false;
         inputItemNode.isToolLeft = inputScript != null ? inputScript.hasFlag(InputFlag.ToolLeft) : false;
         inputItemNode.isTool = inputScript != null ? inputScript.isTool() : false;
         inputItemNode.isKeep = inputScript != null ? inputScript.isKeep() : false;
         inputItemNode.isItemCount = inputScript != null ? inputScript.isItemCount() : false;
         inputItemNode.items.add(inventoryItem);
         if (this.startExpanded) {
            inputItemNode.expandedAvailable = true;
            inputItemNode.expandedUsed = true;
         }

         if (this.oldInputItemNodeMap.containsKey(inputItemNode.scriptItem)
            && this.oldInputItemNodeMap.get(inputItemNode.scriptItem).containsKey(inputItemNode.firstMatchedInputScript)) {
            inputItemNode.expandedAvailable = this.oldInputItemNodeMap.get(inputItemNode.scriptItem).get(inputItemNode.firstMatchedInputScript).expandedAvailable;
            inputItemNode.expandedUsed = this.oldInputItemNodeMap.get(inputItemNode.scriptItem).get(inputItemNode.firstMatchedInputScript).expandedUsed;
         }

         this.inputItemNodes.add(inputItemNode);
         if (pzoptNodes != null) pzoptNodes.add(inputItemNode); // pzopt: loops=B1107
      }
   }
}
