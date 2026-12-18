package pzopt.ds;

/**
 * A key that carries a small number: a condition operand in a {@link SnapshotMap} (given when it is first stored in one, 0 = never stored
 * anywhere) or a state parameter in a {@link SlotMap} (its place among its state's parameters, from 1).
 */
public abstract class OperandKey {
   int dsSlot; // written by the game thread before the snapshot holding the operand is handed to a worker

   /** The key's number, set once while it is constructed. */
   protected final void dsNumber(int slot) {
      dsSlot = slot;
   }
}
