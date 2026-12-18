package pzopt;

import java.util.concurrent.ConcurrentHashMap;
import zombie.core.skinnedmodel.model.SkinningBone;
import zombie.core.skinnedmodel.model.SkinningData;

/**
 * loops=L16 / L31: what only depends on the skeletons, made once. The map from one skeleton's bones to another's (the game
 * looks every bone name up again for each new character model) and the bone order with each bone's parent as plain numbers.
 * The arrays are shared by all characters and by the bone workers: never written after they are made.
 */
public final class BoneMaps {
   private BoneMaps() {
   }

   private record Pair(SkinningData from, SkinningData to) {
      @Override
      public int hashCode() {
         return System.identityHashCode(this.from) * 31 + System.identityHashCode(this.to);
      }

      @Override
      public boolean equals(Object o) {
         return o instanceof Pair p && p.from == this.from && p.to == this.to;
      }
   }

   private record Map(int[] bones, int named) {
   }

   private static final ConcurrentHashMap<Pair, Map> MAPS = new ConcurrentHashMap<>();
   private static final ConcurrentHashMap<Pair, int[][]> ORDERS = new ConcurrentHashMap<>();
   private static final int[][] ODD = new int[0][];

   /** For every bone of {@code from} the index of the bone of the same name in {@code to}, -1 without one. */
   public static int[] map(SkinningData from, SkinningData to) {
      Pair key = new Pair(from, to);
      int named = to.boneIndices.size(); // a mesh loaded again empties the old names: asked anew then
      Map m = MAPS.get(key);
      if (m == null || m.named != named) {
         m = new Map(build(from, to), named);
         MAPS.put(key, m);
      } else if (LoopCheck.ON) {
         LoopCheck.count(LoopAb.I_L16, java.util.Arrays.equals(m.bones, build(from, to)));
      }
      return m.bones;
   }

   private static int[] build(SkinningData from, SkinningData to) {
      int n = from.numBones();
      int[] bones = new int[n];
      for (int i = 0; i < n; i++) {
         Integer at = to.boneIndices.get(from.getBoneAt(i).name);
         bones[i] = at == null ? -1 : at;
      }
      return bones;
   }

   /** {own index, parent's index} for bones 1 and up, or null when a bone has no parent (the game's loop then fails as it does). */
   public static int[][] order(SkinningData data) {
      Pair key = new Pair(data, data);
      int[][] o = ORDERS.get(key);
      if (o == null) {
         int n = data.numBones();
         o = new int[][] {new int[n], new int[n]};
         for (int i = 1; i < n; i++) {
            SkinningBone b = data.getBoneAt(i);
            if (b.parent == null) {
               o = ODD;
               break;
            }
            o[0][i] = b.index;
            o[1][i] = b.parent.index;
         }
         ORDERS.put(key, o);
      }
      return o == ODD ? null : o;
   }

   /** The world is left (WorldExit): the skeletons may go. */
   static void clear() {
      MAPS.clear();
      ORDERS.clear();
   }
}
