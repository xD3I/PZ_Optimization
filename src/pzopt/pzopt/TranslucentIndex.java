package pzopt;

import java.util.List;
import zombie.IndieGL;
import zombie.iso.IsoChunk;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * loops=B53: which chunks have anything to draw in the translucent passes of a level, as one bit per place in the pass's
 * chunk list. The passes ask every chunk of the list at every level ("is it on screen, is this level, are its lists
 * empty") and most answers are no; here each chunk is asked once a frame and the passes step from bit to bit, in the
 * list's order. Built right before the first pass, after the frame's bakes; nothing changes the lists until the last
 * pass is over. Game thread only (the recording workers get the units, not this).
 *
 * <p>A chunk that draws nothing still set the depth state and set it back. Those pairs are left out, and after a pass that left some
 * out the state they would have left behind is set once ({@link #depthEnd}).
 */
public final class TranslucentIndex {
   public static final int OBJECTS = 0, FLOORS = 1;
   private static final int LEVELS = 64, BASE = 32;

   private static final long[][] bits = {new long[LEVELS], new long[LEVELS]}; // [kind][level * words + word]
   private static final int[] words = new int[2], size = new int[2];
   private static final List<?>[] source = new List<?>[2]; // the list the bits belong to, null = no index
   private static final boolean[] anyState = new boolean[2]; // a chunk of the list would have set the depth state
   private static int player;

   private TranslucentIndex() {
   }

   public static void build(FBORenderCell cell, List<IsoChunk> objects, List<IsoChunk> floors, int playerIndex) {
      source[OBJECTS] = source[FLOORS] = null;
      if (!LoopAb.on(LoopAb.I_B53)) {
         return;
      }
      player = playerIndex;
      fill(OBJECTS, objects, playerIndex);
      fill(FLOORS, floors, playerIndex);
   }

   private static void fill(int kind, List<IsoChunk> chunks, int playerIndex) {
      int n = chunks.size();
      int w = n + 63 >>> 6;
      if (bits[kind].length < w * LEVELS) {
         bits[kind] = new long[w * LEVELS * 2];
      } else {
         java.util.Arrays.fill(bits[kind], 0, w * LEVELS, 0L);
      }
      long[] b = bits[kind];
      boolean state = false;
      for (int i = 0; i < n; i++) {
         IsoChunk c = chunks.get(i);
         if (c == null || LuaStream.hidden(c) || c.lightingNeverDone[playerIndex] || kind == OBJECTS && !c.IsOnScreen(true)) {
            continue;
         }
         state = true;
         FBORenderLevels rl = c.getRenderLevels(playerIndex);
         long bit = 1L << (i & 63);
         for (int z = c.minLevel & ~1, max = c.maxLevel; z <= max; z += 2) { // two levels share one set of lists
            if (z >= -BASE && z < BASE && rl.isOnScreen(z) && (kind == FLOORS ? !rl.getCachedSquares_TranslucentFloor(z).isEmpty()
                  : !rl.getCachedSquares_TranslucentNonFloor(z).isEmpty() || !rl.getCachedSquares_Items(z).isEmpty() || !rl.getCachedSquares_CutawayWindowFrames(z).isEmpty())) {
               int at = (z + BASE) * w + (i >>> 6);
               b[at] |= bit;
               b[at + w] |= bit;
            }
         }
      }
      words[kind] = w;
      size[kind] = n;
      anyState[kind] = state;
      source[kind] = chunks;
   }

   /** After the last pass. */
   public static void end() {
      source[OBJECTS] = source[FLOORS] = null;
   }

   /** Do the bits answer for this list now (then a chunk without its bit has no work). */
   public static boolean knows(int kind, List<IsoChunk> chunks) {
      return source[kind] == chunks && chunks != null;
   }

   /** The first place from {@code from} on that has work at level z, {@code n} = none; {@code from} itself without an index. */
   public static int next(int kind, List<IsoChunk> chunks, int z, int from, int n) {
      if (!LoopAb.B53 || source[kind] != chunks || z < -BASE || z >= BASE || n != size[kind]) {
         return from;
      }
      if (from >= n) {
         return n;
      }
      long[] b = bits[kind];
      int w = words[kind];
      int at = (z + BASE) * w;
      int k = from >>> 6;
      long m = b[at + k] & -1L << (from & 63);
      while (m == 0L && ++k < w) {
         m = b[at + k];
      }
      return m == 0L ? n : (k << 6) + Long.numberOfTrailingZeros(m);
   }

   /** After a pass over the bits: the depth state the left out chunks would have left. */
   public static void depthEnd(int kind, List<IsoChunk> chunks) {
      if (LoopAb.B53 && source[kind] == chunks && anyState[kind]) {
         IndieGL.enableDepthTest();
         IndieGL.glDepthFunc(519);
         IndieGL.glDepthMask(false);
      }
   }

   /** devLoopCheck, at the start of a pass: no chunk with work is without its bit. */
   public static void check(FBORenderCell cell, int kind, List<IsoChunk> chunks, int playerIndex, int z) {
      if (!LoopCheck.ON || source[kind] != chunks || z < -BASE || z >= BASE) {
         return;
      }
      boolean same = chunks.size() == size[kind] && playerIndex == player;
      boolean state = false;
      for (int i = 0; same && i < chunks.size(); i++) {
         IsoChunk c = chunks.get(i);
         state |= c != null && !LuaStream.hidden(c) && !c.lightingNeverDone[playerIndex] && (kind == FLOORS || c.IsOnScreen(true));
         boolean work = kind == FLOORS ? cell.pzoptTranslucentFloorWork(c, playerIndex, z) : cell.pzoptTranslucentWork(c, playerIndex, z);
         boolean bit = (bits[kind][(z + BASE) * words[kind] + (i >>> 6)] >>> (i & 63) & 1L) != 0L;
         same = !work || bit;
      }
      LoopCheck.count(LoopAb.I_B53, same && state == anyState[kind]);
   }
}
