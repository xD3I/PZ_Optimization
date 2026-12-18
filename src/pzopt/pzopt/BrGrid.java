package pzopt;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;
import zombie.core.utils.BooleanGrid;

/** B247 of the conditions pass: 32 places of a BooleanGrid (a game class of ours without an override) written as one word. Its fields do not change after the constructor. */
public final class BrGrid {
   private static final VarHandle VALUE, BITS;

   static {
      try {
         MethodHandles.Lookup l = MethodHandles.privateLookupIn(BooleanGrid.class, MethodHandles.lookup());
         VALUE = l.findVarHandle(BooleanGrid.class, "value", int[].class);
         BITS = l.findVarHandle(BooleanGrid.class, "bitWidth", int.class);
      } catch (ReflectiveOperationException e) {
         throw new ExceptionInInitializerError(e);
      }
   }

   private BrGrid() {
   }

   /** A place outside the grid is left out, as setValue does. */
   public static void or(BooleanGrid grid, int word, int y, int bits) {
      int left = (int)BITS.get(grid) - (word << 5);
      if (y >= 0 && y < grid.getHeight() && left > 0) {
         ((int[])VALUE.get(grid))[word + y * grid.getWidth()] |= left < 32 ? bits & (1 << left) - 1 : bits;
      }
   }

   public static int[] line(BooleanGrid grid, int y) {
      return y >= 0 && y < grid.getHeight() ? Arrays.copyOfRange((int[])VALUE.get(grid), y * grid.getWidth(), (y + 1) * grid.getWidth()) : new int[0];
   }

   public static void put(BooleanGrid grid, int y, int[] line) {
      if (line.length != 0) {
         System.arraycopy(line, 0, (int[])VALUE.get(grid), y * grid.getWidth(), line.length);
      }
   }
}
