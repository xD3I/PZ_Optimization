package pzopt;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;

/**
 * allocItemWeight (mc-alloc, 2026-12-05). {@code InventoryItem.getExtraItemsWeight} (called by {@code Food.getActualWeight}
 * for a composed food: a sandwich, a salad, a stew) creates a whole item for every ingredient on every call, only to read
 * its weight, and the inventory weight is read every frame: the item constructors, their {@code Translator.getText} /
 * {@code String.formatted} and the script copies were the largest game-thread allocation site of the town drive
 * (~12 MB/s, ~5 MB/s in Louisville, with one composed food in the bench player's inventory).
 *
 * <p>A freshly created item's weight is a function of its type (script values, the session's language for the
 * "no display name" rule), so the weight is computed the stock way once per type and kept. The sum runs in the same order
 * with the same float operations, so the result is bit-identical. What differs: the stock creation also drew one
 * {@code Rand.Next} per ingredient per call (the new item's id) and threw the item away; that draw no longer happens, so the
 * game's random stream is consumed less (no state of the game holds the discarded items). {@code devItemWeightCheck}
 * computes the stock sum beside the cached one in the same call and counts differences.
 */
public final class ItemWeight {
   private ItemWeight() {
   }

   /** Item type -> its fresh item's actual weight; NaN = no such item (CreateItem returned null). */
   private static final ConcurrentHashMap<String, Float> WEIGHTS = new ConcurrentHashMap<>();
   private static long checks, diffs, lastLogMs;

   /** The stock getExtraItemsWeight's value for this item. */
   public static float extraItemsWeight(InventoryItem item) {
      if (!item.haveExtraItems()) {
         return 0.0F;
      }
      ArrayList<String> extra = item.getExtraItems();
      float extraWeight = 0.0F;
      for (int i = 0; i < extra.size(); i++) {
         float w = weightOf(extra.get(i));
         if (!(w > 0.0F)) { // NaN (no item) or a weight of 0: skipped, as stock skips a null item or a weight not above 0
            continue;
         }
         extraWeight += w;
      }
      extraWeight *= 0.6F;
      if (Config.DEV_ITEM_WEIGHT_CHECK) {
         check(item, extraWeight);
      }
      return extraWeight;
   }

   private static float weightOf(String type) {
      Float w = WEIGHTS.get(type);
      if (w == null) {
         InventoryItem fresh = InventoryItemFactory.CreateItem(type);
         w = fresh == null ? Float.NaN : fresh.getActualWeight();
         WEIGHTS.put(type, w);
      }
      return w;
   }

   /** devItemWeightCheck: the stock loop (an item created per ingredient) against the cached value. */
   private static void check(InventoryItem item, float cached) {
      float extraWeight = 0.0F;
      ArrayList<String> extra = item.getExtraItems();
      for (int i = 0; i < extra.size(); i++) {
         InventoryItem fresh = InventoryItemFactory.CreateItem(extra.get(i));
         if (fresh == null || !(fresh.getActualWeight() > 0.0F)) {
            continue;
         }
         extraWeight += fresh.getActualWeight();
      }
      extraWeight *= 0.6F;
      synchronized (ItemWeight.class) {
         checks++;
         if (Float.floatToRawIntBits(extraWeight) != Float.floatToRawIntBits(cached)) {
            diffs++;
            if (diffs <= 10) {
               Log.info("item weight check: " + item.getFullType() + " stock " + extraWeight + " cached " + cached);
            }
         }
         long now = System.currentTimeMillis();
         if (now - lastLogMs > 10000L) {
            lastLogMs = now;
            Log.info("item weight check: " + checks + " calls, " + diffs + " differences, " + WEIGHTS.size() + " types cached");
         }
      }
   }
}
