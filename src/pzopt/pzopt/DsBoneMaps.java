package pzopt;

import zombie.core.skinnedmodel.model.SkinningData;

/**
 * dsBoneMaps: the bone numbers of one skeleton in another (AnimationPlayer.SkinTransformData.checkBoneMap), one array per pair of skeletons, shared by every
 * character and never written again. Stock fills an array per SkinTransformData with a name lookup a bone each time a pooled one changes hands. A table of
 * records with final fields at the pair's hash: any thread may read and store, a lost store costs one more fill.
 */
public final class DsBoneMaps {
   private record Entry(SkinningData from, SkinningData to, int[] map) {
   }

   private static final int SIZE = 1024;
   private static final Entry[] TABLE = new Entry[SIZE];

   private DsBoneMaps() {
   }

   /** The map of the pair, or null: fill one and {@link #keep} it. */
   public static int[] find(SkinningData from, SkinningData to) {
      Entry e = TABLE[place(from, to)];
      return e != null && e.from == from && e.to == to ? e.map : null;
   }

   /** {@code map} belongs to everybody from here on. */
   public static void keep(SkinningData from, SkinningData to, int[] map) {
      TABLE[place(from, to)] = new Entry(from, to, map);
   }

   private static int place(SkinningData from, SkinningData to) {
      int h = System.identityHashCode(from) * 31 + System.identityHashCode(to);
      return (h ^ h >>> 15) & SIZE - 1;
   }
}
