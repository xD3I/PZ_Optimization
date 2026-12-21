package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import zombie.entity.components.crafting.CraftMode;
import zombie.entity.components.crafting.InputFlag;
import zombie.entity.components.crafting.ItemApplyMode;
import zombie.entity.components.crafting.recipe.CraftRecipeData;
import zombie.entity.components.resources.ResourceType;
import zombie.inventory.InventoryItem;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.objects.Item;

/** The loop pass' thirteenth round (issue #160): the crafting items that came from Zomboid Fixes' Java add-on. */
public class LoopRoundThirteenTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "Z1");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.on(LoopAb.I_Z1) && LoopCheck.ON, "item and checks on");
      Check.check(LoopAb.I_Z1 == LoopAb.I_K26 + 1 && "Z1".equals(LoopAb.name(LoopAb.I_Z1)) && LoopAb.count() == LoopAb.I_Z1 + 1, "ids");
      addInput();
      Check.check(LoopCheck.diffs(LoopAb.I_Z1) == 0L, "Z1: " + LoopCheck.checks(LoopAb.I_Z1) + " checked, " + LoopCheck.diffs(LoopAb.I_Z1) + " different");
      System.out.println("LoopRoundThirteenTest: ok, Z1 " + LoopCheck.checks(LoopAb.I_Z1) + " checked");
   }

   private static final zombie.scripting.objects.ScriptModule MODULE = LoopWorld.make(zombie.scripting.objects.ScriptModule.class);
   static {
      LoopWorld.put(MODULE, "name", "Base");
   }

   private static Item script(String name) {
      Item item = LoopWorld.make(Item.class);
      LoopWorld.put(item, "moduleDotType", name);
      LoopWorld.put(item, "scriptObjectName", name.substring(5));
      LoopWorld.put(item, "module", MODULE);
      return item;
   }

   private static InventoryItem item(Item script, int uses) throws Exception {
      InventoryItem item = LoopWorld.make(InventoryItem.class);
      LoopWorld.put(item, "scriptItem", script);
      LoopWorld.put(item, "module", "Base");
      LoopWorld.put(item, "type", script.getFullName().substring(5));
      LoopWorld.put(item, "fullType", script.getFullName());
      field(InventoryItem.class, "uses").setInt(item, uses);
      return item;
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   /**
    * Z1: the items an input takes one after the other, as setManualInputsFor hands them over. Plain amounts, variable amounts with
    * and without a target ratio, counted items and items with uses, exclusive inputs of two types. Every call past the first true
    * answer of isInputItemsSatisfied runs the game's second test beside ours (devLoopCheck), with the state it leaves.
    */
   private static void addInput() throws Exception {
      Random r = new Random(160);
      CraftRecipe recipe = LoopWorld.make(CraftRecipe.class);
      LoopWorld.put(recipe, "luaCalls", new HashMap<>());
      List<Item> scripts = List.of(script("Base.Nails"), script("Base.Screws"));
      int taken = 0, refused = 0, takenPastSatisfied = 0;
      for (int round = 0; round < 600; round++) {
         int amount = 1 + r.nextInt(5);
         int max = r.nextInt(3) == 0 ? amount + 1 + r.nextInt(6) : amount; // a variable amount
         boolean counted = r.nextBoolean();
         InputScript input = LoopWorld.make(InputScript.class);
         LoopWorld.put(input, "parentRecipe", recipe);
         LoopWorld.put(input, "type", ResourceType.Item);
         LoopWorld.put(input, "itemScriptCache", scripts);
         LoopWorld.put(input, "items", new ArrayList<>(List.of("Base.Nails", "Base.Screws")));
         LoopWorld.put(input, "amounts", new ArrayList<Float>());
         LoopWorld.put(input, "maxamounts", new ArrayList<Float>());
         LoopWorld.put(input, "itemApplyMode", ItemApplyMode.Normal);
         EnumSet<InputFlag> flags = EnumSet.noneOf(InputFlag.class);
         if (counted) flags.add(InputFlag.ItemCount);
         if (r.nextInt(4) == 0) flags.add(InputFlag.IsExclusive);
         LoopWorld.put(input, "flags", flags);
         field(InputScript.class, "amount").setFloat(input, amount);
         field(InputScript.class, "maxamount").setFloat(input, max);
         CraftRecipeData recipeData = new CraftRecipeData(CraftMode.Handcraft, false, true, false, true);
         if (max != amount && r.nextBoolean()) {
            field(CraftRecipeData.class, "targetVariableInputRatio").setFloat(recipeData, 1.0F + r.nextInt(4) * 0.5F);
         }
         CraftRecipeData.InputScriptData data = new CraftRecipeData.InputScriptData();
         LoopWorld.put(data, "recipeData", recipeData);
         LoopWorld.put(data, "inputScript", input);
         for (int i = 0; i < max + 4; i++) {
            InventoryItem item = item(scripts.get(r.nextInt(2)), counted ? 1 : r.nextInt(4));
            boolean satisfied = data.isInputItemsSatisfied();
            if (data.addInputItem(item)) {
               taken++;
               if (satisfied) takenPastSatisfied++;
            } else {
               refused++;
            }
            Check.check(!data.addInputItem(item), "an item is taken once");
         }
      }
      Check.check(taken > 1000 && refused > 1000 && takenPastSatisfied > 100, "taken " + taken + ", refused " + refused + ", taken past satisfied " + takenPastSatisfied);
      Check.check(LoopCheck.checks(LoopAb.I_Z1) > 1000L, "the second test ran beside ours: " + LoopCheck.checks(LoopAb.I_Z1));
   }
}
