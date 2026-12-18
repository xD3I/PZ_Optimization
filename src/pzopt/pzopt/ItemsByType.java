package pzopt;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import zombie.inventory.InventoryItem;
import zombie.scripting.objects.Item;

/**
 * loops=B1097: where the items of each type are in a list of items. Crafting asks one list (all items in reach) for each possible type of each input
 * of each recipe; the last list's index is kept and compared with the list, item by item and type by type, on every use, so no writer of the list or
 * of an item's type has to be known. Objects never change after they are made; `last` is one write.
 */
public final class ItemsByType {
   private static final int SMALL = 12; // below this the plain walk is as fast
   private static volatile ItemsByType last;
   private final InventoryItem[] items;
   private final Item[] scripts;
   private final HashMap<String, int[]> at = new HashMap<>();
   private static final int[] NONE = new int[0];

   private ItemsByType(List<InventoryItem> list, int n) {
      this.items = new InventoryItem[n];
      this.scripts = new Item[n];
      for (int i = 0; i < n; i++) {
         this.items[i] = list.get(i);
         this.scripts[i] = this.items[i] == null ? null : this.items[i].getScriptItem();
      }
      HashMap<String, Integer> counts = new HashMap<>();
      for (Item script : this.scripts) {
         if (script != null) counts.merge(script.getFullName(), 1, Integer::sum);
      }
      for (int i = 0; i < n; i++) {
         if (this.scripts[i] == null) continue;
         String name = this.scripts[i].getFullName();
         int[] places = this.at.computeIfAbsent(name, k -> new int[counts.get(k)]);
         places[places.length - counts.merge(name, -1, Integer::sum) - 1] = i;
      }
   }

   private boolean matches(List<InventoryItem> list, int n) {
      if (this.items.length != n) return false;
      for (int i = 0; i < n; i++) {
         InventoryItem item = list.get(i);
         if (item != this.items[i] || item == null || item.getScriptItem() != this.scripts[i] || this.scripts[i] == null) return false;
      }
      return true;
   }

   /** The index of this list as it is now; null when the list is short, or holds an item without a type (the game's walk then fails as it does today). */
   public static ItemsByType of(List<InventoryItem> list) {
      int n = list.size();
      if (n < SMALL) return null;
      ItemsByType index = last;
      if (index == null || !index.matches(list, n)) {
         index = new ItemsByType(list, n);
         for (Item script : index.scripts) {
            if (script == null) return null;
         }
         last = index;
      }
      return index;
   }

   /** A world ended: no item of it is held. */
   static void clear() {
      last = null;
   }

   /** The places of the items of this type, ascending. */
   public int[] of(String fullName) {
      int[] places = this.at.getOrDefault(fullName, NONE);
      if (LoopCheck.ON) LoopCheck.count(LoopAb.I_B1097, Arrays.equals(places, this.walk(fullName)));
      return places;
   }

   private int[] walk(String fullName) {
      int[] found = new int[this.items.length];
      int n = 0;
      for (int i = 0; i < this.items.length; i++) {
         if (this.items[i].getScriptItem().getFullName().equals(fullName)) found[n++] = i;
      }
      return Arrays.copyOf(found, n);
   }
}
