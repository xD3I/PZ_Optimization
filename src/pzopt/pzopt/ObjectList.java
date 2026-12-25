package pzopt;

import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import zombie.GameWindow;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWindowFrame;

/**
 * loops=L59: a square's object list that knows which kinds of objects it holds. An object never changes its class, so the
 * answer stays true until the list itself changes, and ArrayList counts every change of its own in modCount (add, remove,
 * clear, sort, through an iterator or a sub-list); only set() does not, so it is counted here. The kinds are worked out at the first
 * question after a change. Only the game thread keeps the answer: another thread that asks in between works it out for itself.
 * The changes the chunk loader and the reuse thread make are counted once more when they are finished, behind a fence: on ARM (Apple
 * silicon) the game thread can otherwise see the new count and the new length before the new object, and keep the old answer for
 * ever (LoopLifetimeTest on the Mac, 2026-12-24: a window put in with set() was not seen).
 */
public final class ObjectList extends ArrayList<IsoObject> {
   public static final int TREE = 1, WINDOW = 2, DOOR = 4, THUMPABLE = 8, WINDOW_FRAME = 16;
   private static final int KNOWN = 1 << 30, AT = 8; // the first tree's index from bit 8 on (14 bits)
   private static final int AT_MASK = (1 << 14) - 1;
   private static final int SIZE = 22, SIZE_MASK = 0xFF; // the length it was made at, from bit 22 on (its low 8 bits)

   private transient int sets;
   private transient long kept; // the count of changes it was made at << 32 | KNOWN | length | tree index | kinds: one word, never torn

   public ObjectList(int capacity) {
      super(capacity);
   }

   @Override
   public IsoObject set(int index, IsoObject o) {
      IsoObject old = super.set(index, o);
      this.changed();
      return old;
   }

   @Override
   public boolean add(IsoObject o) {
      super.add(o);
      this.changed();
      return true;
   }

   @Override
   public void add(int index, IsoObject o) {
      super.add(index, o);
      this.changed();
   }

   @Override
   public IsoObject remove(int index) {
      IsoObject old = super.remove(index);
      this.changed();
      return old;
   }

   @Override
   public boolean remove(Object o) {
      boolean removed = super.remove(o);
      this.changed();
      return removed;
   }

   @Override
   public void clear() {
      super.clear();
      this.changed();
   }

   /** After a change: an answer made in between does not last. */
   private void changed() {
      VarHandle.releaseFence(); // whoever sees the count sees the change
      this.sets++;
   }

   /** The kinds in the list, the bits above. */
   public int kinds() {
      long k = this.kept;
      int v = this.modCount + this.sets;
      // The length is compared too: ArrayList counts a change before it makes it, so an answer worked out while another thread (the chunk
      // loader, the reuse thread) was inside add() or remove() has the new count and the old length, and is not believed afterwards.
      return (k & KNOWN) != 0L && (int)(k >>> 32) == v && ((int)k >>> SIZE & SIZE_MASK) == (this.size() & SIZE_MASK) ? (int)k : this.look(v);
   }

   /** The first tree, or null. */
   public IsoTree tree() {
      int k = this.kinds();
      if ((k & TREE) == 0) {
         return null;
      }
      int at = k >>> AT & AT_MASK;
      if (at < this.size() && this.get(at) instanceof IsoTree tree) {
         return tree;
      }
      for (int i = 0; i < this.size(); i++) { // another thread changed the list in between
         if (this.get(i) instanceof IsoTree tree) {
            return tree;
         }
      }
      return null;
   }

   private int look(int v) {
      VarHandle.acquireFence(); // v was read before the objects are
      int kinds = 0, at = 0, n = this.size();
      for (int i = 0; i < n && i < this.size(); i++) {
         IsoObject o = this.get(i);
         int bit = kind(o);
         if (bit == TREE && (kinds & TREE) == 0) {
            at = i;
         }
         kinds |= bit;
      }
      kinds |= (at & AT_MASK) << AT | (n & SIZE_MASK) << SIZE | KNOWN;
      if (Thread.currentThread() == GameWindow.gameThread) {
         this.kept = (long)v << 32 | kinds & 0xFFFFFFFFL;
      }
      return kinds;
   }

   private static int kind(IsoObject o) {
      return o instanceof IsoTree ? TREE
         : o instanceof IsoWindow ? WINDOW
         : o instanceof IsoDoor ? DOOR
         : o instanceof IsoThumpable ? THUMPABLE
         : o instanceof IsoWindowFrame ? WINDOW_FRAME : 0;
   }

   /** The bit of a class, 0 for one that is not kept (the list then has to be searched). */
   public static int bit(Class<?> c) {
      return c == IsoWindow.class ? WINDOW
         : c == IsoWindowFrame.class ? WINDOW_FRAME
         : c == IsoThumpable.class ? THUMPABLE
         : c == IsoDoor.class ? DOOR
         : c == IsoTree.class ? TREE : 0;
   }

   /** No object of class {@code c} in the list, for sure. */
   public boolean without(Class<?> c) {
      int bit = bit(c);
      return bit != 0 && (this.kinds() & bit) == 0;
   }
}
