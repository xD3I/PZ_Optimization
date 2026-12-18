package pzopt.ds;

import java.util.Stack;
import pzopt.Ds;

/**
 * dsActionStack: a Stack whose size questions do not enter the monitor. java.util.Vector synchronizes isEmpty and size; a
 * character's timed-action stack is asked isEmpty several times a frame and is empty on every zombie. All writes stay Vector's
 * (synchronized), all other reads too. It is a Stack, so Lua (the class's metatable is found through the superclass) and
 * Java callers see no difference. An unsynchronized read sees what its thread last synchronized with: the game thread writes
 * the stack, the frame workers start after a batch publication.
 */
public final class PlainStack<E> extends Stack<E> {
   private static final long serialVersionUID = 1L;

   @Override
   public boolean isEmpty() {
      long t = Ds.COST ? Ds.costBegin(Ds.S_ACTION_STACK) : 0L;
      boolean e = Ds.ALT && !Ds.actionStackOn() ? super.isEmpty() : elementCount == 0;
      if (Ds.COST) {
         Ds.costEnd(Ds.S_ACTION_STACK, t);
      }
      if (Ds.CHECK) {
         Ds.check(Ds.F_ACTION_STACK, super.isEmpty(), e, "isEmpty");
      }
      return e;
   }

   @Override
   public int size() {
      return Ds.ALT && !Ds.actionStackOn() ? super.size() : elementCount;
   }
}
