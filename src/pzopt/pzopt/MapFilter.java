package pzopt;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;

import zombie.worldMap.WorldMapCell;
import zombie.worldMap.WorldMapFeature;
import zombie.worldMap.styles.WorldMapLineStyleLayer;
import zombie.worldMap.styles.WorldMapPolygonStyleLayer;
import zombie.worldMap.styles.WorldMapStyleLayer;
import zombie.worldMap.styles.WorldMapStyleLayer.FilterArgs;
import zombie.worldMap.styles.WorldMapStyleLayer.IWorldMapStyleFilter;

/**
 * loops=B1649: the features of a map cell that a style layer draws. The game asks every layer's filter about every feature of every
 * visible cell in each frame in which a map is drawn (the whole map: 119,000 features a layer); the answer depends on the feature's
 * shape and properties, both written once by the loader, and on the filter, a new object for each {@code setFilter}.
 *
 * <p>Kept per cell object and filter object, in the cell's order. A cell whose feature list has another length or last element than
 * when it was asked is asked again (the loader fills a cell before its file is ready, {@code dispose} empties it). Filters of other
 * makers than the game's style classes are asked each time: {@link #slot} gives -1.
 *
 * <p>Render thread only (a map is filtered where it is drawn).
 */
public final class MapFilter {
   private MapFilter() {
   }

   private static final int FILTERS = 64;
   private static final int CELLS = 1 << 15;
   private static final WorldMapFeature[] NONE = new WorldMapFeature[0];
   private static final IWorldMapStyleFilter[] filters = new IWorldMapStyleFilter[FILTERS];
   private static int used;
   private static final IdentityHashMap<WorldMapCell, Hits> cells = new IdentityHashMap<>();

   private static final class Hits {
      int size;
      WorldMapFeature last;
      WorldMapFeature[][] by = new WorldMapFeature[16][];
   }

   /** The filter's number for this frame, -1 = ask the filter itself. */
   public static int slot(WorldMapStyleLayer layer) {
      Class<?> c = layer.getClass();
      IWorldMapStyleFilter f = layer.filter;
      if (f == null || c != WorldMapPolygonStyleLayer.class && c != WorldMapLineStyleLayer.class) {
         return -1;
      }
      for (int i = 0; i < used; i++) {
         if (filters[i] == f) {
            return i;
         }
      }
      if (!f.getClass().getName().startsWith("zombie.worldMap.styles.WorldMapStyleV")) {
         return -1;
      }
      if (used == FILTERS) {
         return -2; // the table is full: clear() and ask for all layers again
      }
      filters[used] = f;
      return used++;
   }

   /** The numbers of all layers of a style into {@code out}; layers that filter nothing have -1. */
   public static int[] slots(zombie.worldMap.styles.WorldMapStyle style, int[] out) {
      int n = style.getLayerCount();
      if (out == null || out.length < n) {
         out = new int[n + 8];
      }
      for (int round = 0; round < 2; round++) {
         boolean full = false;
         for (int i = 0; i < n; i++) {
            out[i] = slot(style.getLayerByIndex(i));
            full |= out[i] == -2;
         }
         if (!full) {
            return out;
         }
         clear();
      }
      Arrays.fill(out, -1); // a style of more than 64 filters
      return out;
   }

   /** The cell's features that the filter of number {@code slot} takes, in the cell's order. */
   public static WorldMapFeature[] of(WorldMapCell cell, int slot, FilterArgs args) {
      ArrayList<WorldMapFeature> all = cell.features;
      int size = all.size();
      if (size == 0) {
         return NONE;
      }
      Hits h = cells.get(cell);
      WorldMapFeature last = all.get(size - 1);
      if (h == null || h.size != size || h.last != last) {
         if (h == null && cells.size() >= CELLS) {
            cells.clear();
         }
         h = new Hits();
         h.size = size;
         h.last = last;
         cells.put(cell, h);
      }
      if (slot >= h.by.length) {
         h.by = Arrays.copyOf(h.by, FILTERS);
      }
      WorldMapFeature[] hits = h.by[slot];
      if (hits == null) {
         h.by[slot] = hits = ask(all, filters[slot], args);
      } else if (LoopCheck.ON) {
         LoopCheck.count(LoopAb.I_B1649, Arrays.equals(hits, ask(all, filters[slot], args)));
      }
      return hits;
   }

   private static WorldMapFeature[] ask(ArrayList<WorldMapFeature> all, IWorldMapStyleFilter f, FilterArgs args) {
      ArrayList<WorldMapFeature> out = new ArrayList<>();
      for (int i = 0; i < all.size(); i++) {
         WorldMapFeature feature = all.get(i);
         if (f.filter(feature, args)) {
            out.add(feature);
         }
      }
      return out.isEmpty() ? NONE : out.toArray(NONE);
   }

   static void clear() {
      cells.clear();
      Arrays.fill(filters, null);
      used = 0;
   }
}
