package pzopt;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import zombie.iso.worldgen.biomes.Feature;
import zombie.iso.worldgen.biomes.TileGroup;

/**
 * loops=D12: what WorldGenTile.getBiomeTile worked out anew for every tile of generated land: the features of a biome's list that
 * fit a size, the running sum of their chances and the tile groups that fit. The lists are filled when the biomes are read and
 * stay as they are; a list whose length changed is prepared again. The sums use the game's floats in the game's order.
 */
public final class BiomeTiles {
   private static final int MAX_LISTS = 4096;
   private static volatile IdentityHashMap<List<Feature>, BiomeTiles[]> cache = new IdentityHashMap<>();
   private final int size;
   final List<Feature> features = new ArrayList<>();
   final float[] upTo;
   /** Per feature that fits: its tile groups that fit. */
   public final List<List<TileGroup>> groups = new ArrayList<>();

   private BiomeTiles(List<Feature> list, int targetSize) {
      this.size = list.size();
      float before = 0.0F;
      float after = 0.0F;
      for (Feature f : list) {
         before += f.probability().getValue();
         if (f.minSize() <= targetSize) {
            this.features.add(f);
            after += f.probability().getValue();
            List<TileGroup> fit = new ArrayList<>();
            for (TileGroup g : f.tileGroups()) {
               if (g.sx() <= targetSize && g.sy() <= targetSize) {
                  fit.add(g);
               }
            }
            this.groups.add(fit);
         }
      }
      this.upTo = new float[this.features.size()];
      float sum = 0.0F;
      for (int i = 0; i < this.upTo.length; i++) {
         sum += this.features.get(i).probability().getValue() / after * before;
         this.upTo[i] = sum;
      }
   }

   /** The prepared list; any thread. */
   public static BiomeTiles of(List<Feature> list, int targetSize) {
      int slot = 31 - Integer.numberOfLeadingZeros(targetSize);
      BiomeTiles[] sizes = cache.get(list);
      BiomeTiles t = sizes == null ? null : sizes[slot];
      if (t == null || t.size != list.size()) {
         t = new BiomeTiles(list, targetSize);
         store(list, slot, t);
      } else if (LoopCheck.ON) {
         BiomeTiles fresh = new BiomeTiles(list, targetSize);
         LoopCheck.count(LoopAb.I_D12, fresh.features.equals(t.features) && fresh.groups.equals(t.groups) && java.util.Arrays.equals(fresh.upTo, t.upTo));
      }
      return t;
   }

   private static synchronized void store(List<Feature> list, int slot, BiomeTiles t) {
      IdentityHashMap<List<Feature>, BiomeTiles[]> next = cache.size() >= MAX_LISTS ? new IdentityHashMap<>() : new IdentityHashMap<>(cache);
      BiomeTiles[] old = next.get(list);
      BiomeTiles[] sizes = old == null ? new BiomeTiles[32] : old.clone();
      sizes[slot] = t;
      next.put(list, sizes);
      cache = next;
   }

   /** WorldGenTile.findFeature: one draw, or none when no feature fits; -1 = none. */
   public int pick(Random rnd) {
      if (this.upTo.length == 0) {
         return -1;
      }
      float r = rnd.nextFloat();
      for (int i = 0; i < this.upTo.length; i++) {
         if (!(r >= this.upTo[i])) {
            return i;
         }
      }
      return -1;
   }
}
