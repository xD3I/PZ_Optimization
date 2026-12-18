package zombie.entity.components.crafting.recipe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import zombie.UsedFromLua;
import zombie.entity.components.crafting.BaseCraftingLogic;
import zombie.entity.components.crafting.recipe.CraftRecipeListNode.CraftRecipeListNodeExpandedState;
import zombie.entity.components.crafting.recipe.CraftRecipeListNode.CraftRecipeListNodeType;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.objects.CraftRecipeGroup;

@UsedFromLua
public class CraftRecipeListNodeCollection {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.entity.components.crafting.recipe.CraftRecipeListNodeCollection"); // pzopt
   }

   private final List<CraftRecipeListNode> nodes = new ArrayList<>();
   private final Map<CraftRecipeGroup, CraftRecipeListNode> groupNodes = new HashMap<>();

   public List<CraftRecipeListNode> getNodes() {
      return this.nodes;
   }

   public void add(CraftRecipe recipe) {
      if (recipe != null) {
         CraftRecipeListNode groupParent = null;
         List<CraftRecipeListNode> parentNodeArray = this.nodes;
         if (recipe.getRecipeGroup() != null) {
            groupParent = this.groupNodes.get(recipe.getRecipeGroup());
            if (groupParent == null) {
               CraftRecipeGroup recipeGroup = recipe.getRecipeGroup();
               groupParent = CraftRecipeListNode.createGroupNode(
                  recipeGroup, recipeGroup.getTranslationName(), recipeGroup.getIconTexture(), CraftRecipeListNodeExpandedState.PARTIAL
               );
               this.groupNodes.put(recipe.getRecipeGroup(), groupParent);
               this.nodes.add(groupParent);
            }

            parentNodeArray = groupParent.children;
         }

         CraftRecipeListNode recipeNode = CraftRecipeListNode.createRecipeNode(recipe, groupParent);
         parentNodeArray.add(recipeNode);
      }
   }

   public void addAll(List<CraftRecipe> recipeList) {
      if (recipeList != null) {
         for (CraftRecipe recipe : recipeList) {
            this.add(recipe);
         }
      }
   }

   public void setInitialExpandedStates(BaseCraftingLogic logic, boolean isBuildCheat) {
      this.setInitialExpandedStates(logic, isBuildCheat, null, this.nodes);
   }

   private void setInitialExpandedStates(BaseCraftingLogic logic, boolean isBuildCheat, CraftRecipeListNode groupNode, List<CraftRecipeListNode> childNodes) {
      if (logic != null) {
         for (CraftRecipeListNode node : childNodes) {
            if (node.getType() == CraftRecipeListNodeType.RECIPE) {
               BaseCraftingLogic.CachedRecipeInfo cachedRecipeInfo = logic.getCachedRecipeInfo(node.getRecipe());
               if (cachedRecipeInfo != null) {
                  boolean canBeCrafted = isBuildCheat || cachedRecipeInfo.isValid() && cachedRecipeInfo.isCanPerform();
                  node.expandedState = canBeCrafted ? CraftRecipeListNodeExpandedState.OPEN : CraftRecipeListNodeExpandedState.CLOSED;
               }
            }

            if (node.getType() == CraftRecipeListNodeType.GROUP) {
               this.setInitialExpandedStates(logic, isBuildCheat, node, node.getChildren());
            }
         }

         if (groupNode != null) {
            if (childNodes.stream().allMatch(nodex -> nodex.expandedState == CraftRecipeListNodeExpandedState.OPEN)) {
               groupNode.expandedState = CraftRecipeListNodeExpandedState.OPEN;
            } else if (childNodes.stream().allMatch(nodex -> nodex.expandedState == CraftRecipeListNodeExpandedState.CLOSED)) {
               groupNode.expandedState = CraftRecipeListNodeExpandedState.CLOSED;
            }
         }
      }
   }

   public void clear() {
      this.nodes.clear();
      this.groupNodes.clear();
   }

   public boolean contains(CraftRecipe recipe) {
      return this.collectionContains(recipe, this.nodes);
   }

   private boolean collectionContains(CraftRecipe recipe, List<CraftRecipeListNode> collection) {
      for (CraftRecipeListNode node : collection) {
         if (node.getType() == CraftRecipeListNodeType.RECIPE && node.getRecipe().equals(recipe)) {
            return true;
         }

         if (node.getType() == CraftRecipeListNodeType.GROUP && this.collectionContains(recipe, node.children)) {
            return true;
         }
      }

      return false;
   }

   public boolean isEmpty() {
      return this.nodes.isEmpty();
   }

   public void removeIf(Predicate<? super CraftRecipe> filter) {
      this.removeIf(filter, this.nodes);
   }

   private void removeIf(Predicate<? super CraftRecipe> filter, List<CraftRecipeListNode> collection) {
      for (int i = collection.size() - 1; i >= 0; i--) {
         CraftRecipeListNode node = collection.get(i);
         if (node.getType() == CraftRecipeListNodeType.RECIPE && filter.test(node.getRecipe())) {
            collection.remove(i);
         }

         if (node.getType() == CraftRecipeListNodeType.GROUP) {
            this.removeIf(filter, node.children);
         }
      }
   }

   public void sort(Comparator<? super CraftRecipe> comparator) {
      CraftRecipeListNodeCollection.RecipeNodeComparator nodeComparator = new CraftRecipeListNodeCollection.RecipeNodeComparator(comparator);
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1102) && this.nodes.size() > 1) { // pzopt: loops=B1102, the sort compares every node at least once and sorts a group's children each time: once before it
         for (CraftRecipeListNode node : this.nodes) { // pzopt: loops=B1102
            if (node != null && node.getType() != CraftRecipeListNodeType.RECIPE && node.children.size() > 1) node.children.sort(nodeComparator); // pzopt: loops=B1102
         } // pzopt: loops=B1102
         nodeComparator.pzoptSorted = true; // pzopt: loops=B1102
      } // pzopt: loops=B1102
      this.nodes.sort(nodeComparator);
   }

   public CraftRecipe getFirstRecipe() {
      return this.getFirstRecipe(this.nodes);
   }

   private CraftRecipe getFirstRecipe(List<CraftRecipeListNode> collection) {
      for (CraftRecipeListNode node : collection) {
         CraftRecipe recipe = switch (node.getType()) {
            case RECIPE -> node.getRecipe();
            case GROUP -> this.getFirstRecipe(node.children);
         };
         if (recipe != null) {
            return recipe;
         }
      }

      return null;
   }

   public List<CraftRecipe> getAllRecipes() {
      return this.getRecipesFromCollection(this.nodes);
   }

   private List<CraftRecipe> getRecipesFromCollection(List<CraftRecipeListNode> nodes) {
      List<CraftRecipe> recipes = new ArrayList<>();

      for (CraftRecipeListNode node : nodes) {
         switch (node.getType()) {
            case RECIPE:
               recipes.add(node.getRecipe());
               break;
            case GROUP:
               recipes.addAll(this.getRecipesFromCollection(node.getChildren()));
         }
      }

      return recipes;
   }

   private static class RecipeNodeComparator implements Comparator<CraftRecipeListNode> {
      private final Comparator<? super CraftRecipe> recipeComparator;
      private boolean pzoptSorted; // pzopt: loops=B1102, the groups' children are in order

      public RecipeNodeComparator(Comparator<? super CraftRecipe> recipeComparator) {
         this.recipeComparator = recipeComparator;
      }

      public int compare(CraftRecipeListNode v1, CraftRecipeListNode v2) {
         if (v1 == null && v2 == null) {
            return 0;
         }

         if (v1 == null) {
            return 1;
         }

         if (v2 == null) {
            return -1;
         }

         CraftRecipe bestV1 = null;
         CraftRecipe bestV2 = null;
         if (v1.getType() == CraftRecipeListNodeType.RECIPE) {
            bestV1 = v1.recipe;
         } else if (!v1.children.isEmpty()) {
            if (!this.pzoptSorted) v1.children.sort(this); // pzopt: loops=B1102
            bestV1 = v1.children.getFirst().recipe;
         }

         if (v2.getType() == CraftRecipeListNodeType.RECIPE) {
            bestV2 = v2.recipe;
         } else if (!v2.children.isEmpty()) {
            if (!this.pzoptSorted) v2.children.sort(this); // pzopt: loops=B1102
            bestV2 = v2.children.getFirst().recipe;
         }

         return this.recipeComparator.compare(bestV1, bestV2);
      }
   }
}
