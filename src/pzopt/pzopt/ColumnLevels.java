package pzopt;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;

/**
 * Loops N1 and E12: the walks over a whole building ask the cell for the 63 levels of every column, and all but the few
 * levels of the column's chunk are empty. A loop {@code for (z = -32; z < 31; z++)} becomes
 * {@code for (z = from(on, x, y); z < to(on, x, y, 31); z++)}: from the chunk's lowest level to its highest. The end is asked
 * at every step, so a level that the loop's own body adds on top is still reached; one added below the current level is
 * behind the game's loop too. With more than one chunk map, on a server or with the item off: the game's range.
 */
public final class ColumnLevels {
   private ColumnLevels() {
   }

   private static IsoChunk chunk(int x, int y) {
      return IsoWorld.instance.currentCell.getChunkForGridSquare(x, y, 0);
   }

   private static boolean one() {
      return IsoPlayer.numPlayers == 1 && !GameServer.server;
   }

   /** The first level to look at; past every level when no chunk is loaded there. */
   public static int from(boolean on, int x, int y) {
      if (!on || !one()) {
         return -32;
      }
      IsoChunk c = chunk(x, y);
      int from = c == null ? 32 : c.getMinLevel();
      if (LoopCheck.ON) {
         check(c, x, y);
      }
      return from;
   }

   /** The level to stop before; {@code end} is the game's. */
   public static int to(boolean on, int x, int y, int end) {
      if (!on || !one()) {
         return end;
      }
      IsoChunk c = chunk(x, y);
      return c == null ? -32 : Math.min(end, c.getMaxLevel() + 1);
   }

   /** devLoopCheck: no square outside the range. */
   private static void check(IsoChunk c, int x, int y) {
      IsoCell cell = IsoWorld.instance.currentCell;
      boolean empty = true;
      for (int z = -32; z <= 31 && empty; z++) {
         empty = c != null && z >= c.getMinLevel() && z <= c.getMaxLevel() || cell.getGridSquare(x, y, z) == null;
      }
      LoopCheck.count(LoopAb.I_N1, empty);
   }
}
