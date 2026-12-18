package pzopt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * loops=S3: {@code IsoCell.processItems} and {@code processWorldItems}. Every item of every container of an arriving chunk is
 * added once, and the game walks the whole list first to see whether it is in there already.
 *
 * <p>The list is a plain ArrayList with a set of its elements beside it, which {@link #addNew} asks. The set counts only while
 * {@code modCount} is what this class left behind: any other add, removal, clear or sort (mods reach the list through
 * {@code getProcessItems()}) makes it stale, and the next adds walk the list as the game does until the walked elements have paid
 * for a new set. Writes that leave {@code modCount} alone are {@code set} and {@code replaceAll} (overridden) and those of a
 * sub-list, after which the list is always walked. Below {@link #SMALL} elements there is no set.
 *
 * <p>Threads: a set is asked and changed only by the thread that built it; another thread (the world loader at the start) walks the
 * list or builds its own. No method that the game's other lists share is overridden except the three named.
 */
public final class ProcessList<E> extends ArrayList<E> {
   private static final long serialVersionUID = 1L;
   static final int SMALL = 24;
   private static final int PAID = 16;

   private static final class Index {
      final Thread owner = Thread.currentThread();
      final Set<Object> all;
      int seen;

      Index(int size) {
         this.all = Collections.newSetFromMap(new IdentityHashMap<>(size));
      }
   }

   private transient volatile Index index;
   private transient volatile boolean always; // a sub-list was handed out
   private transient int debt; // elements walked since the last set; a lost update only moves the next build

   /** {@code if (!contains(e)) add(e)}; {@code e} is not null and its class has no equals of its own. */
   public boolean addNew(E e) {
      int size = this.size();
      Index x = size < SMALL || this.always ? null : this.valid(size);
      boolean here;
      if (x != null) {
         here = x.all.contains(e);
         if (LoopCheck.ON) {
            LoopCheck.count(LoopAb.I_S3, here == this.contains(e));
         }
      } else {
         here = this.contains(e);
      }
      if (here) {
         return false;
      }
      int before = this.modCount;
      this.add(e);
      if (x != null && x.seen == before && this.modCount == before + 1) {
         x.all.add(e);
         x.seen = before + 1;
      }
      return true;
   }

   /** {@code removeAll(gone)} with the set kept. */
   public boolean takeOut(Set<?> gone) {
      Index x = this.index;
      boolean kept = x != null && x.owner == Thread.currentThread() && x.seen == this.modCount;
      boolean changed = this.removeAll(gone);
      if (kept && changed) {
         for (Object o : gone) {
            x.all.remove(o);
         }
         if (x.all.size() == this.size()) {
            x.seen = this.modCount;
         }
      }
      if (this.size() < SMALL) {
         this.index = null;
      }
      return changed;
   }

   private Index valid(int size) {
      Index x = this.index;
      if (x != null && x.owner == Thread.currentThread() && x.seen == this.modCount) {
         return x;
      }
      if ((this.debt += size) < PAID * size) {
         return null;
      }
      this.debt = 0;
      int seen = this.modCount;
      Object[] now = this.toArray();
      x = new Index(now.length + (now.length >> 1));
      for (Object o : now) {
         x.all.add(o);
      }
      if (x.all.size() != now.length || this.modCount != seen) {
         return null; // an element twice (only a mod adds without looking), or another thread wrote
      }
      x.seen = seen;
      this.index = x;
      return x;
   }

   @Override
   public E set(int i, E e) {
      this.index = null;
      return super.set(i, e);
   }

   @Override
   public void replaceAll(UnaryOperator<E> op) {
      this.index = null;
      super.replaceAll(op);
   }

   @Override
   public List<E> subList(int from, int to) {
      this.always = true;
      this.index = null;
      return super.subList(from, to);
   }

   /** For the test: the set answers now. */
   boolean indexed() {
      Index x = this.index;
      return x != null && x.seen == this.modCount;
   }
}
