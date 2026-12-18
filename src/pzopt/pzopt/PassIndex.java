package pzopt;

import java.util.ArrayList;
import java.util.List;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * The on-screen chunks that can have something for a per-frame pass (loops=L1 and L23): one walk over the chunks and
 * their levels after the bakes, then the water, shore, puddle, rain splash, corpse and item passes walk only the chunks
 * listed for them, in the same order.
 *
 * A list is a filter, not an answer: each pass still reads the level's on-screen flag and its square list. So the index
 * is right as long as no level's square list goes from empty to filled between the build and the last pass, and a bake is
 * the only place that adds squares to one. {@link #build} runs after the bakes, {@link #end} after the last level; a pass
 * outside that range gets the whole list. Game thread only.
 */
public final class PassIndex {
   public static final int WATER = 0, SHORE = 1, PUDDLES = 2, ONSCREEN = 3;
   private static final int PER_LEVEL = 4, LEVELS = 64, BASE = 32;

   @SuppressWarnings("unchecked")
   private static final ArrayList<IsoChunk>[] level = new ArrayList[PER_LEVEL * LEVELS];
   private static final ArrayList<IsoChunk> corpses = new ArrayList<>();
   private static final ArrayList<IsoChunk> items = new ArrayList<>();
   private static ArrayList<IsoChunk> source; // the list the index was built from, null = no index
   private static int player;
   private static int loZ, hiZ; // the levels with a list that may be filled
   private static boolean splitOn, worldOn;

   static {
      for (int i = 0; i < level.length; i++) {
         level[i] = new ArrayList<>(0);
      }
      loZ = 0;
      hiZ = -1;
   }

   private PassIndex() {
   }

   /** After the frame's bakes, before the first pass. */
   public static void build(int playerIndex, ArrayList<IsoChunk> chunks) {
      source = null;
      splitOn = LoopAb.on(LoopAb.I_L1);
      worldOn = LoopAb.on(LoopAb.I_L23);
      if (!splitOn && !worldOn) {
         return;
      }
      for (int z = loZ; z <= hiZ; z++) {
         for (int k = 0; k < PER_LEVEL; k++) {
            level[k * LEVELS + z + BASE].clear();
         }
      }
      corpses.clear();
      items.clear();
      int lo = BASE, hi = -BASE - 1;
      for (int i = 0, n = chunks.size(); i < n; i++) {
         IsoChunk chunk = chunks.get(i);
         FBORenderLevels rl = chunk.getRenderLevels(playerIndex);
         boolean corpse = false, item = false;
         for (int z = chunk.minLevel, max = chunk.maxLevel; z <= max; z++) {
            if (!rl.isOnScreen(z)) {
               continue;
            }
            if (z < lo) lo = z;
            if (z > hi) hi = z;
            int at = z + BASE;
            if (splitOn) {
               level[ONSCREEN * LEVELS + at].add(chunk);
               if (!rl.getCachedSquares_Water(z).isEmpty() || !rl.getCachedSquares_WaterAttach(z).isEmpty()) {
                  level[WATER * LEVELS + at].add(chunk);
               }
               if (!rl.getCachedSquares_WaterShore(z).isEmpty()) {
                  level[SHORE * LEVELS + at].add(chunk);
               }
               if (!rl.getCachedSquares_Puddles(z).isEmpty()) {
                  level[PUDDLES * LEVELS + at].add(chunk);
               }
            }
            if (worldOn) {
               corpse |= !rl.getCachedSquares_Corpses(z).isEmpty();
               item |= !rl.getCachedSquares_Items(z).isEmpty();
            }
         }
         if (corpse) corpses.add(chunk);
         if (item) items.add(chunk);
      }
      loZ = lo;
      hiZ = hi;
      player = playerIndex;
      source = chunks;
   }

   /** The world was left: hold none of its chunks. */
   public static void clear() {
      source = null;
      for (ArrayList<IsoChunk> l : level) l.clear();
      corpses.clear();
      items.clear();
   }

   /** After the last pass: the lists are not used until the next build (which empties them). */
   public static void end() {
      source = null;
   }

   /** The chunks to walk for a per-level pass in place of `all`. */
   public static ArrayList<IsoChunk> at(int kind, int z, int playerIndex, ArrayList<IsoChunk> all) {
      if (source != all || !splitOn || player != playerIndex || z < -BASE || z >= BASE) {
         return all;
      }
      ArrayList<IsoChunk> l = level[kind * LEVELS + z + BASE];
      if (LoopCheck.ON) {
         check(kind, z, playerIndex, all, l);
      }
      return l;
   }

   public static ArrayList<IsoChunk> corpses(int playerIndex, ArrayList<IsoChunk> all) {
      return source != all || !worldOn || player != playerIndex ? all : world(true, playerIndex, all, corpses);
   }

   public static ArrayList<IsoChunk> items(int playerIndex, ArrayList<IsoChunk> all) {
      return source != all || !worldOn || player != playerIndex ? all : world(false, playerIndex, all, items);
   }

   private static void check(int kind, int z, int playerIndex, ArrayList<IsoChunk> all, ArrayList<IsoChunk> l) {
      int c = 0;
      for (int i = 0; i < all.size(); i++) {
         IsoChunk chunk = all.get(i);
         if (z < chunk.minLevel || z > chunk.maxLevel) {
            continue;
         }
         FBORenderLevels rl = chunk.getRenderLevels(playerIndex);
         if (!rl.isOnScreen(z)) {
            continue;
         }
         boolean has = switch (kind) {
            case WATER -> !rl.getCachedSquares_Water(z).isEmpty() || !rl.getCachedSquares_WaterAttach(z).isEmpty();
            case SHORE -> !rl.getCachedSquares_WaterShore(z).isEmpty();
            case PUDDLES -> !rl.getCachedSquares_Puddles(z).isEmpty();
            default -> true;
         };
         if (has) {
            while (c < l.size() && l.get(c) != chunk) c++; // a listed chunk that became empty is allowed: the pass reads the list itself
            if (c++ >= l.size()) {
               LoopCheck.count(LoopAb.I_L1, false, () -> "kind " + kind + " level " + z + " chunk " + chunk.wx + "," + chunk.wy + " not listed");
               return;
            }
         }
      }
      LoopCheck.count(LoopAb.I_L1, true);
   }

   private static ArrayList<IsoChunk> world(boolean corpse, int playerIndex, ArrayList<IsoChunk> all, ArrayList<IsoChunk> l) {
      if (LoopCheck.ON) {
         int c = 0;
         boolean same = true;
         for (int i = 0; i < all.size() && same; i++) {
            IsoChunk chunk = all.get(i);
            FBORenderLevels rl = chunk.getRenderLevels(playerIndex);
            boolean has = false;
            for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
               List<?> s = corpse ? rl.getCachedSquares_Corpses(z) : rl.getCachedSquares_Items(z);
               has |= rl.isOnScreen(z) && !s.isEmpty();
            }
            if (has) {
               while (c < l.size() && l.get(c) != chunk) c++;
               same = c++ < l.size();
            }
         }
         LoopCheck.count(LoopAb.I_L23, same);
      }
      return l;
   }
}
