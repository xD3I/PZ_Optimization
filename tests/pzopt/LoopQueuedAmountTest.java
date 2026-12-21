package pzopt;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.Stack;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.KahluaTable;
import zombie.Lua.LuaManager;
import zombie.characters.IsoPlayer;
import zombie.characters.CharacterTimedActions.BaseAction;
import zombie.characters.CharacterTimedActions.LuaTimedActionNew;
import zombie.entity.components.crafting.CraftMode;
import zombie.entity.components.crafting.InputFlag;
import zombie.entity.components.crafting.ItemApplyMode;
import zombie.entity.components.crafting.recipe.CraftRecipeData;
import zombie.entity.components.crafting.recipe.CraftRecipeManager;
import zombie.entity.components.resources.ResourceType;
import zombie.inventory.InventoryItem;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.objects.Item;

/**
 * Loop item Z3 (issue #160): CraftRecipeManager.itemGetQueuedAmount from pzopt.QueuedAmount's cache, against the game's walk of the
 * action queue (devLoopCheck runs it beside every call). Random queues of handcraft actions and other actions, one-item and
 * two-item manual input lists, plain / variable / kept / destroyed / counted / consume-from-item inputs, a ratio from cacheData or
 * none; between the questions the queue changes the ways the game changes it (an action appended, the first one removed, the
 * table replaced, the current action pending or started), and questions are asked inside and outside setManualInputsFor's scope.
 */
public class LoopQueuedAmountTest {
   private static final Random R = new Random(160);
   private static final zombie.scripting.objects.ScriptModule MODULE = LoopWorld.make(zombie.scripting.objects.ScriptModule.class);
   static {
      LoopWorld.put(MODULE, "name", "Base");
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "Z3");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.on(LoopAb.I_Z3) && LoopCheck.ON, "item and checks on");
      Check.check(LoopAb.I_Z3 > LoopAb.I_K26 && "Z3".equals(LoopAb.name(LoopAb.I_Z3)) && LoopAb.count() == LoopAb.I_Z3 + 1, "ids");

      KahluaTable env = table();
      LuaManager.env = env;
      KahluaTable queues = table();
      KahluaTable atq = table();
      atq.rawset("queues", queues);
      env.rawset("ISTimedActionQueue", atq);
      KahluaTable handcraft = table(), walk = table();
      handcraft.rawset("Type", "ISHandcraftAction");
      walk.rawset("Type", "ISWalkToTimedAction");

      List<Item> scripts = List.of(script("Base.Nails"), script("Base.Screws"), script("Base.Plank"));
      int nonZero = 0, max = 0, asked = 0;
      for (int round = 0; round < 300; round++) {
         IsoPlayer player = LoopWorld.make(IsoPlayer.class);
         LoopWorld.put(player, "characterActions", new Stack<BaseAction>());
         ArrayList<InventoryItem> pool = new ArrayList<>();
         for (int i = 0; i < 6; i++) pool.add(item(scripts.get(R.nextInt(scripts.size()))));
         KahluaTable queue = table();
         queues.rawset(player, queue);
         ArrayList<KahluaTable> actions = new ArrayList<>();
         for (int i = 0, n = R.nextInt(7); i < n; i++) actions.add(action(handcraft, walk, pool));
         KahluaTable list = publish(queue, actions, null);
         for (int step = 0; step < 12; step++) {
            switch (R.nextInt(5)) {
               case 0 -> actions.add(action(handcraft, walk, pool)); // queued
               case 1 -> { if (!actions.isEmpty()) actions.removeFirst(); } // the current one finished
               case 2 -> list = null; // ISTimedActionQueue made a new table (clear)
               case 3 -> { if (!actions.isEmpty()) actions.getFirst().rawset("craftStarted", R.nextBoolean()); }
               default -> { }
            }
            list = publish(queue, actions, list);
            current(player, actions.isEmpty() || R.nextInt(4) == 0 ? null : actions.getFirst());
            CraftRecipeData.CacheData cacheData = R.nextBoolean() ? null : cacheData(1.0F + R.nextInt(4) * 0.5F);
            boolean scoped = R.nextBoolean();
            if (scoped) QueuedAmount.enter();
            try {
               for (int ask = 0; ask < 2; ask++) {
                  for (InventoryItem item : pool) {
                     float amount = CraftRecipeManager.itemGetQueuedAmount(player, item, cacheData);
                     asked++;
                     if (amount == Float.MAX_VALUE) max++;
                     else if (amount != 0.0F) nonZero++;
                  }
               }
            } finally {
               if (scoped) QueuedAmount.exit();
            }
         }
      }
      long checks = LoopCheck.checks(LoopAb.I_Z3), diffs = LoopCheck.diffs(LoopAb.I_Z3);
      Check.check(checks == asked, "every call was compared: " + checks + " of " + asked);
      Check.check(diffs == 0L, "Z3: " + checks + " checked, " + diffs + " different");
      Check.check(nonZero > 1000 && max > 100, "answers seen: " + nonZero + " amounts, " + max + " whole items");
      System.out.println("LoopQueuedAmountTest: ok, Z3 " + checks + " checked (" + nonZero + " amounts, " + max + " whole items)");
   }

   /** The queue's action list as the game keeps it: a Lua array, the same table until replaced. */
   private static KahluaTable publish(KahluaTable queue, ArrayList<KahluaTable> actions, KahluaTable list) {
      if (list == null) {
         list = table();
         queue.rawset("queue", list);
      }
      for (int i = 1; i <= Math.max(actions.size(), list.size()); i++) list.rawset((double)i, i <= actions.size() ? actions.get(i - 1) : null);
      return list;
   }

   private static void current(IsoPlayer player, KahluaTable action) {
      Stack<BaseAction> actions = player.getCharacterActions();
      actions.clear();
      if (action != null) {
         LuaTimedActionNew java = LoopWorld.make(LuaTimedActionNew.class);
         LoopWorld.put(java, "table", action);
         actions.add(java);
      }
   }

   private static KahluaTable action(KahluaTable handcraft, KahluaTable walk, List<InventoryItem> pool) throws Exception {
      KahluaTable action = table();
      boolean craft = R.nextInt(5) != 0;
      action.setMetatable(craft ? handcraft : walk);
      CraftRecipe recipe = LoopWorld.make(CraftRecipe.class);
      LoopWorld.put(recipe, "luaCalls", new HashMap<>());
      ArrayList<CraftRecipe.IOScript> lines = new ArrayList<>();
      for (int i = 0, n = 1 + R.nextInt(4); i < n; i++) lines.add(input(recipe));
      LoopWorld.put(recipe, "ioLines", lines);
      action.rawset("craftRecipe", recipe);
      if (R.nextInt(6) != 0) {
         KahluaTable manual = table();
         for (int i = 0; i < lines.size(); i++) {
            if (R.nextInt(3) == 0) continue;
            ArrayList<InventoryItem> items = new ArrayList<>();
            items.add(pool.get(R.nextInt(pool.size())));
            if (R.nextInt(5) == 0) items.add(pool.get(R.nextInt(pool.size()))); // two items: not a reservation
            manual.rawset((double)i, items);
         }
         action.rawset("manualInputs", manual);
      }
      return action;
   }

   private static InputScript input(CraftRecipe recipe) throws Exception {
      InputScript input = bare(recipe);
      int amount = 1 + R.nextInt(5);
      int max = R.nextInt(3) == 0 ? amount + 1 + R.nextInt(6) : amount;
      field(InputScript.class, "amount").setFloat(input, amount);
      field(InputScript.class, "maxamount").setFloat(input, max);
      int mode = R.nextInt(8);
      LoopWorld.put(input, "itemApplyMode", mode == 0 ? ItemApplyMode.Keep : mode == 1 ? ItemApplyMode.Destroy : ItemApplyMode.Normal);
      EnumSet<InputFlag> flags = EnumSet.noneOf(InputFlag.class);
      if (R.nextInt(10) == 0) flags.add(InputFlag.ItemCount);
      if (R.nextInt(10) == 0) flags.add(InputFlag.DontReplace);
      LoopWorld.put(input, "flags", flags);
      if (R.nextInt(5) == 0) {
         InputScript from = bare(recipe);
         LoopWorld.put(from, "type", R.nextBoolean() ? ResourceType.Fluid : ResourceType.Item);
         field(InputScript.class, "amount").setFloat(from, 0.25F + R.nextInt(8) * 0.5F);
         LoopWorld.put(input, "consumeFromItemScript", from);
      }
      return input;
   }

   private static InputScript bare(CraftRecipe recipe) {
      InputScript input = LoopWorld.make(InputScript.class);
      LoopWorld.put(input, "parentRecipe", recipe);
      LoopWorld.put(input, "type", ResourceType.Item);
      LoopWorld.put(input, "items", new ArrayList<>(List.of("Base.Nails", "Base.Screws", "Base.Plank")));
      LoopWorld.put(input, "amounts", new ArrayList<Float>());
      LoopWorld.put(input, "maxamounts", new ArrayList<Float>());
      LoopWorld.put(input, "itemApplyMode", ItemApplyMode.Normal);
      LoopWorld.put(input, "flags", EnumSet.noneOf(InputFlag.class));
      return input;
   }

   private static CraftRecipeData.CacheData cacheData(float ratio) throws Exception {
      CraftRecipeData data = new CraftRecipeData(CraftMode.Handcraft, false, true, false, true);
      field(CraftRecipeData.class, "calculatedVariableInputRatio").setFloat(data, ratio);
      return new CraftRecipeData.CacheData() {
         @Override
         protected CraftRecipeData getRecipeData() {
            return data;
         }
      };
   }

   private static Item script(String name) {
      Item item = LoopWorld.make(Item.class);
      LoopWorld.put(item, "moduleDotType", name);
      LoopWorld.put(item, "scriptObjectName", name.substring(5));
      LoopWorld.put(item, "module", MODULE);
      return item;
   }

   private static InventoryItem item(Item script) {
      InventoryItem item = LoopWorld.make(InventoryItem.class);
      LoopWorld.put(item, "scriptItem", script);
      LoopWorld.put(item, "module", "Base");
      LoopWorld.put(item, "type", script.getFullName().substring(5));
      LoopWorld.put(item, "fullType", script.getFullName());
      return item;
   }

   private static KahluaTable table() {
      return new KahluaTableImpl(new HashMap<>());
   }

   private static Field field(Class<?> c, String name) throws Exception {
      Field f = c.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }
}
