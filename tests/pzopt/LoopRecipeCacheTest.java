package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import zombie.entity.components.crafting.BaseCraftingLogic;
import zombie.inventory.ItemContainer;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.entity.components.crafting.recipe.HandcraftLogic;

/**
 * Loop item Z2 (issue #160): HandcraftLogic.rebuildCachedRecipeInfo clears the base class's recipe list, which
 * super.createCachedRecipeInfo fills on every rebuild and only BaseCraftingLogic's own rebuild (never called for a
 * HandcraftLogic) reads. A HandcraftLogic is made without its constructor (that needs a character and the Lua side); its
 * createCachedRecipeInfo is replaced by what the base one stores (an entry in the base list and map), without the recipe
 * checks that need a game. Checked: the base list stays one rebuild long with the item on and grows with it off, and the
 * base map, which getCachedRecipeInfo reads, holds the same entries either way.
 */
public class LoopRecipeCacheTest {
   private static final int RECIPES = 50, REBUILDS = 20;
   private static Field baseList, baseMap, dirty;

   /** HandcraftLogic with the base createCachedRecipeInfo's bookkeeping only. */
   public static class Logic extends HandcraftLogic {
      public Logic() {
         super(null, null, null); // never run: made with Unsafe.allocateInstance
      }

      void rebuild() {
         this.rebuildCachedRecipeInfo();
      }

      @Override
      @SuppressWarnings("unchecked")
      protected BaseCraftingLogic.CachedRecipeInfo createCachedRecipeInfo(CraftRecipe recipe, ArrayList<ItemContainer> containers) {
         try {
            BaseCraftingLogic.CachedRecipeInfo info = new BaseCraftingLogic.CachedRecipeInfo();
            ((ArrayList<BaseCraftingLogic.CachedRecipeInfo>)baseList.get(this)).add(info);
            ((HashMap<CraftRecipe, BaseCraftingLogic.CachedRecipeInfo>)baseMap.get(this)).put(recipe, info);
            return info;
         } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
         }
      }
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "Z2");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      sun.misc.Unsafe unsafe = (sun.misc.Unsafe)f.get(null);
      baseList = field(BaseCraftingLogic.class, "cachedRecipeInfos");
      baseMap = field(BaseCraftingLogic.class, "cachedRecipeInfoMap");
      dirty = field(BaseCraftingLogic.class, "cachedRecipeInfosDirty");
      Check.check(LoopAb.I_Z2 > LoopAb.I_K26 && "Z2".equals(LoopAb.name(LoopAb.I_Z2)) && LoopAb.count() == LoopAb.I_Z2 + 1, "ids");

      ArrayList<CraftRecipe> recipes = new ArrayList<>();
      for (int i = 0; i < RECIPES; i++) recipes.add((CraftRecipe)unsafe.allocateInstance(CraftRecipe.class));

      int[] ours = run(true, unsafe, recipes);
      int[] game = run(false, unsafe, recipes);
      Check.check(ours[0] == RECIPES, "item on: the base list holds one rebuild, not " + ours[0]);
      Check.check(game[0] == RECIPES * REBUILDS, "item off: the base list grows as in the game (" + game[0] + ")");
      Check.check(ours[1] == RECIPES && game[1] == RECIPES, "the base map holds one entry per recipe either way");
      System.out.println("LoopRecipeCacheTest: ok (base list " + ours[0] + " with Z2, " + game[0] + " without)");
   }

   /** REBUILDS rebuilds with the item on or off: {base list size, base map size}. */
   @SuppressWarnings("unchecked")
   private static int[] run(boolean on, sun.misc.Unsafe unsafe, ArrayList<CraftRecipe> recipes) throws Exception {
      GtAb.benchPhase(!on, !on);
      Check.check(LoopAb.on(LoopAb.I_Z2) == on, "phase");
      Logic logic = (Logic)unsafe.allocateInstance(Logic.class);
      field(HandcraftLogic.class, "cachedRecipeInfos").set(logic, new ArrayList<>());
      field(HandcraftLogic.class, "cachedRecipeInfoMap").set(logic, new HashMap<>());
      baseList.set(logic, new ArrayList<>());
      baseMap.set(logic, new HashMap<>());
      field(BaseCraftingLogic.class, "containers").set(logic, new ArrayList<ItemContainer>());
      field(BaseCraftingLogic.class, "completeRecipeList").set(logic, new ArrayList<>(recipes));
      for (int i = 0; i < REBUILDS; i++) {
         dirty.setBoolean(logic, true);
         logic.rebuild();
      }
      ArrayList<BaseCraftingLogic.CachedRecipeInfo> list = (ArrayList<BaseCraftingLogic.CachedRecipeInfo>)baseList.get(logic);
      HashMap<CraftRecipe, BaseCraftingLogic.CachedRecipeInfo> map = (HashMap<CraftRecipe, BaseCraftingLogic.CachedRecipeInfo>)baseMap.get(logic);
      int last = 0;
      for (int i = list.size() - RECIPES; i < list.size(); i++) if (map.containsValue(list.get(i))) last++;
      Check.check(last == RECIPES, "the base map answers with the last rebuild's entries");
      return new int[] {list.size(), map.size()};
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }
}
