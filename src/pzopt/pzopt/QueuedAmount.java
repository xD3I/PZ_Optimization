package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.KahluaTableIterator;
import zombie.Lua.LuaManager;
import zombie.characters.IsoGameCharacter;
import zombie.characters.CharacterTimedActions.LuaTimedActionNew;
import zombie.entity.components.crafting.InputFlag;
import zombie.entity.components.crafting.recipe.CraftRecipeData;
import zombie.entity.components.crafting.recipe.CraftRecipeManager;
import zombie.inventory.InventoryItem;
import zombie.network.GameServer;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;

/**
 * loops=Z3 (issue #160, from Zomboid Fixes' Java add-on): CraftRecipeManager.itemGetQueuedAmount without its walk of the action queue.
 *
 * The game's version walks the player's Lua action queue on every call: every queued ISHandcraftAction that is not the current one
 * still waiting to start, and in each every manualInputs entry, to add up what later crafts have reserved of this item (a one-item
 * list naming it). Every crafting test asks it for every item it looks at, and CraftRecipeData.setManualInputsFor tests each manual
 * ingredient against all the ones added before it, so the start of a queued craft with M manual ingredients and Q queued crafts costs
 * about M x M x Q x inputs Kahlua reads (100 to 600 ms frames with a batch of crafts queued, profile of 2026-11-28, 42.22.2).
 *
 * Here the queue is read once per queue state into item -> the input lines reserving it, in the order the game's walk meets them,
 * and each call adds those up with the game's arithmetic, so the sums are the same floats. The state is the queue table, its size,
 * its first and last action, the current action and its craftStarted: everything the walk reads that changes while crafting
 * (actions are only appended, removed from the front, inserted or cleared; a queued action's manualInputs are set when it is made,
 * and the current one rewrites its own in start(), while it is still pending and so not counted).
 *
 * Inside setManualInputsFor ({@link #enter} / {@link #exit}) only Java runs, bar a recipe's Lua OnTest, so the queue cannot change
 * and each item's answer is kept for the rest of that call. With devLoopCheck every call runs the game's walk as well and compares.
 */
public final class QueuedAmount {
   private QueuedAmount() {
   }

   private static final class Cache {
      boolean valid;
      KahluaTable actions;
      int size;
      Object first;
      Object last;
      KahluaTable current;
      Object started;
      final IdentityHashMap<Object, ArrayList<InputScript>> byItem = new IdentityHashMap<>();
   }

   private static final class Scope {
      int depth;
      IsoGameCharacter player;
      final IdentityHashMap<InventoryItem, float[]> answers = new IdentityHashMap<>();
   }

   private static final ThreadLocal<Cache> CACHE = ThreadLocal.withInitial(Cache::new);
   private static final ThreadLocal<Scope> SCOPE = ThreadLocal.withInitial(Scope::new);
   private static final ThreadLocal<boolean[]> STOCK = ThreadLocal.withInitial(() -> new boolean[1]);

   /** True while devLoopCheck runs the game's own walk: the override's hook lets it through. */
   public static boolean inStock() {
      return LoopCheck.ON && STOCK.get()[0];
   }

   /** setManualInputsFor starts (nested calls share the outer scope). */
   public static void enter() {
      Scope s = SCOPE.get();
      if (s.depth++ == 0) {
         s.answers.clear();
         s.player = null;
      }
   }

   /** setManualInputsFor ends, also on an exception. */
   public static void exit() {
      Scope s = SCOPE.get();
      if (s.depth > 0 && --s.depth == 0) {
         s.answers.clear();
         s.player = null;
      }
   }

   /** The queued amount; {@code variableInputRatio} as the game works it out from cacheData (1 without one). */
   public static float get(IsoGameCharacter player, InventoryItem item, float variableInputRatio, CraftRecipeData.CacheData cacheData) {
      Scope scope = SCOPE.get();
      float fast;
      if (scope.depth > 0 && player != null && item != null && (scope.player == null || scope.player == player)) {
         scope.player = player;
         float[] known = scope.answers.get(item);
         if (known != null && Float.compare(known[0], variableInputRatio) == 0) {
            fast = known[1];
         } else {
            fast = cached(player, item, variableInputRatio);
            scope.answers.put(item, new float[] {variableInputRatio, fast});
         }
      } else {
         fast = cached(player, item, variableInputRatio);
      }
      if (LoopCheck.ON) {
         boolean[] stock = STOCK.get();
         stock[0] = true;
         float game;
         try {
            game = CraftRecipeManager.itemGetQueuedAmount(player, item, cacheData);
         } finally {
            stock[0] = false;
         }
         float f = fast;
         LoopCheck.count(LoopAb.I_Z3, Float.compare(fast, game) == 0, () -> item.getFullType() + ": " + f + " against the game's " + game);
      }
      return fast;
   }

   private static float cached(IsoGameCharacter player, InventoryItem item, float variableInputRatio) {
      if (GameServer.server || player == null || item == null) {
         return 0.0F;
      }
      KahluaTable queue = (KahluaTable)((KahluaTable)((KahluaTable)LuaManager.env.rawget("ISTimedActionQueue")).rawget("queues")).rawget(player);
      KahluaTable actions = queue == null ? null : (KahluaTable)queue.rawget("queue");
      if (actions == null) {
         return 0.0F;
      }
      KahluaTable current = player.getCharacterActions().isEmpty() ? null : ((LuaTimedActionNew)player.getCharacterActions().getFirst()).getTable();
      Object started = current == null ? null : current.rawget("craftStarted");
      int size = actions.size();
      Object first = actions.rawget(1);
      Object last = actions.rawget(size);
      Cache c = CACHE.get();
      if (!c.valid || c.actions != actions || c.size != size || c.first != first || c.last != last || c.current != current
         || !Objects.equals(c.started, started)) {
         rebuild(c, actions, current, started);
         c.actions = actions;
         c.size = size;
         c.first = first;
         c.last = last;
         c.current = current;
         c.started = started;
         c.valid = true;
      }
      ArrayList<InputScript> reserving = c.byItem.get(item);
      if (reserving == null) {
         return 0.0F;
      }
      float amount = 0.0F;
      for (int i = 0; i < reserving.size(); i++) {
         InputScript inputScript = reserving.get(i);
         if (inputScript.hasConsumeFromItem()) {
            InputScript consumed = inputScript.getConsumeFromItemScript();
            switch (consumed.getResourceType()) {
               case Item:
               case Energy:
                  amount += (int)consumed.getAmount();
                  break;
               case Fluid:
                  amount += consumed.getAmount();
                  break;
               default:
                  break;
            }
         } else {
            if (consumesEntireItem(inputScript, item)) {
               return Float.MAX_VALUE;
            }
            if (!inputScript.isKeep()) {
               float variableAmount = inputScript.isVariableAmount() ? inputScript.getIntAmount() * variableInputRatio : inputScript.getIntAmount();
               float amountTruncated = variableAmount > 1.0E-5F ? (float)Math.ceil(variableAmount) : 0.0F;
               float itemScale = inputScript.getRelativeScale(item.getScriptItem().getFullName());
               amount += (int)(amountTruncated * itemScale);
            }
         }
      }
      return amount;
   }

   /** The game's walk, recorded instead of summed: for each one-item manual input list, which input line reserves it. */
   private static void rebuild(Cache c, KahluaTable actions, KahluaTable current, Object started) {
      c.byItem.clear();
      boolean currentPending = current != null && (started == null || !((Boolean)started));
      KahluaTableIterator actionsIt = actions.iterator();
      while (actionsIt.advance()) {
         KahluaTable action = (KahluaTable)actionsIt.getValue();
         if (!"ISHandcraftAction".equals(action.getMetatable().getString("Type")) || currentPending && action == current) {
            continue;
         }
         KahluaTable manualInputs = (KahluaTable)action.rawget("manualInputs");
         if (manualInputs == null) {
            continue;
         }
         CraftRecipe recipe = (CraftRecipe)action.rawget("craftRecipe");
         KahluaTableIterator inputsIt = manualInputs.iterator();
         while (inputsIt.advance()) {
            List<?> manualInputItems = (List<?>)inputsIt.getValue();
            Double index = (Double)inputsIt.getKey();
            if (manualInputItems == null || manualInputItems.size() != 1 || index == null) {
               continue;
            }
            if (recipe.getIOForIndex((int)index.doubleValue()) instanceof InputScript inputScript) {
               c.byItem.computeIfAbsent(manualInputItems.get(0), k -> new ArrayList<>()).add(inputScript);
            }
         }
      }
   }

   /** CraftRecipeManager.consumesEntireItem (private there). */
   private static boolean consumesEntireItem(InputScript inputScript, InventoryItem item) {
      return inputScript.isDestroy()
         || inputScript.hasFlag(InputFlag.DontReplace) && (item.getReplaceOnUse() != null || item.getScriptItem().getReplaceOnDeplete() != null)
         || inputScript.isItemCount();
   }
}
