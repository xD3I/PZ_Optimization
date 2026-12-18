package pzopt;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.vehicles.BaseVehicle;

/**
 * dsSeparateWalk: what the separation batch asks of the objects standing on one square, side by side: the solid ones in the order of the square's list, with
 * their next position, height, width and kind. Built by the first worker that comes by in a batch (the grid and the characters are read-only for the batch's
 * length, {@link SeparateBatch#memoActive}), read by the others; a worker that comes by while it is being built walks the square's list as before.
 */
public final class SeparateCell {
   static final byte CHARACTER = 0, VEHICLE = 1, OTHER = 2;
   private static final VarHandle STATE;

   static {
      try {
         STATE = MethodHandles.lookup().findVarHandle(SeparateCell.class, "state", int.class);
      } catch (ReflectiveOperationException e) {
         throw new ExceptionInInitializerError(e);
      }
   }

   private int state; // 2 * batch while it is being built, + 1 when it can be read
   public int size;
   public IsoMovingObject[] objects = new IsoMovingObject[4];
   public float[] numbers = new float[16]; // next x, next y, z, width
   public byte[] kinds = new byte[4];

   /** The square's record of this batch, or null: walk the list. */
   public static SeparateCell of(IsoGridSquare square, ArrayList<IsoMovingObject> list) {
      int batch = SeparateBatch.walkBatch();
      if (batch == 0) {
         return null;
      }
      SeparateCell c = square.pzoptSeparateCell;
      if (c == null) {
         c = new SeparateCell(); // two workers may each make one; the one left there is used from the next batch on
         VarHandle.releaseFence(); // its arrays before the reference: another worker reads it without a lock
         square.pzoptSeparateCell = c;
      }
      int s = (int)STATE.getAcquire(c);
      if (s == batch * 2 + 1) {
         return c;
      }
      if (s == batch * 2 || !STATE.compareAndSet(c, s, batch * 2)) {
         return null;
      }
      c.fill(list);
      STATE.setRelease(c, batch * 2 + 1);
      return c;
   }

   private void fill(ArrayList<IsoMovingObject> list) {
      int n = 0;
      for (int i = 0, all = list.size(); i < all; i++) {
         IsoMovingObject o = list.get(i);
         if (!SeparateBatch.solid(o)) {
            continue;
         }
         if (n == objects.length) {
            objects = java.util.Arrays.copyOf(objects, n * 2);
            numbers = java.util.Arrays.copyOf(numbers, n * 8);
            kinds = java.util.Arrays.copyOf(kinds, n * 2);
         }
         objects[n] = o;
         numbers[n * 4] = o.getNextX();
         numbers[n * 4 + 1] = o.getNextY();
         numbers[n * 4 + 2] = o.getZ();
         numbers[n * 4 + 3] = o.getWidth();
         kinds[n++] = o instanceof IsoGameCharacter ? CHARACTER : o instanceof BaseVehicle ? VEHICLE : OTHER;
      }
      for (int i = n; i < size; i++) {
         objects[i] = null;
      }
      size = n;
   }
}
