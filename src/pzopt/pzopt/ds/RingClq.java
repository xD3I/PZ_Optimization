package pzopt.ds;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A ConcurrentLinkedQueue (by type) for any number of producers and consumers on a ring of numbered cells (Vyukov's bounded queue),
 * with a locked deque behind it for what does not fit. No node per element. FIFO as the offers claimed their cells. The ring is made
 * on the first offer, so an unused queue costs a small object.
 *
 * Differences left: a poll waits while the oldest offer is claimed but not stored (its thread was preempted inside offer), where the
 * stock type is lock-free; size() and the iterator are snapshots.
 */
public class RingClq<E> extends ConcurrentLinkedQueue<E> {
   private static final long serialVersionUID = 1L;
   private static final int SLOTS = 256;
   private static final Object TAKEN = new Object();
   private static final int TAIL = 20;
   private static final int HEAD = 44;
   private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(Object[].class);
   private static final VarHandle SEQ = MethodHandles.arrayElementVarHandle(long[].class);

   private static final class Ring {
      final Object[] cells = new Object[SLOTS];
      /** i = free for ticket i; i + 1 = filled by ticket i */
      final long[] seq = new long[SLOTS];
      /** the two tickets, each alone on its cache lines: producers and the consumer would otherwise steal one line from each other */
      final long[] at = new long[64];

      long tail() {
         return (long)SEQ.getVolatile(this.at, TAIL);
      }

      long head() {
         return (long)SEQ.getVolatile(this.at, HEAD);
      }

      Ring() {
         for (int i = 0; i < SLOTS; i++) {
            this.seq[i] = i;
         }
      }
   }

   private transient volatile Ring ring;
   private final transient ArrayDeque<E> over = new ArrayDeque<>(0);
   private transient volatile boolean overflowing;

   public RingClq() {
   }

   public RingClq(Collection<? extends E> c) {
      this.addAll(c);
   }

   private synchronized Ring make() {
      Ring r = this.ring;
      return r != null ? r : (this.ring = new Ring());
   }

   @Override
   public boolean add(E e) {
      return this.offer(e);
   }

   @Override
   public boolean offer(E e) {
      Objects.requireNonNull(e);
      Ring r = this.ring;
      if (r == null) {
         r = this.make();
      }
      while (!this.overflowing) {
         long t = r.tail();
         int i = (int)t & SLOTS - 1;
         long s = (long)SEQ.getAcquire(r.seq, i);
         if (s == t) {
            if (SEQ.compareAndSet(r.at, TAIL, t, t + 1L)) {
               CELL.set(r.cells, i, e);
               SEQ.setRelease(r.seq, i, t + 1L);
               return true;
            }
         } else if (s < t) {
            break; // full
         }
      }
      synchronized (this.over) {
         this.over.add(e);
         this.overflowing = true;
      }
      return true;
   }

   @SuppressWarnings("unchecked")
   @Override
   public E poll() {
      Ring r = this.ring;
      if (r == null) {
         return null;
      }
      int waits = 0;
      while (true) {
         long h = r.head();
         int i = (int)h & SLOTS - 1;
         long s = (long)SEQ.getAcquire(r.seq, i);
         if (s == h + 1L) {
            if (SEQ.compareAndSet(r.at, HEAD, h, h + 1L)) {
               Object e = CELL.getAndSet(r.cells, i, (Object)null);
               SEQ.setRelease(r.seq, i, h + SLOTS);
               if (e != TAKEN) {
                  return (E)e;
               }
            }
         } else if (s <= h) {
            if (r.tail() != h) { // claimed, not stored yet (or polled meanwhile): younger offers may be complete, so null would be wrong
               if (++waits < 64) {
                  Thread.onSpinWait();
               } else {
                  Thread.yield();
               }
               continue;
            }
            if (!this.overflowing) {
               return null;
            }
            synchronized (this.over) {
               // again, with the lock held: since the test above the ring may have been filled and spilled into the list, whose first is then
               // younger than the whole ring (a burst of more than SLOTS offers while this thread was off its core, 2026-12-19)
               if (r.tail() != h) {
                  continue;
               }
               E e = this.over.poll();
               if (this.over.isEmpty()) {
                  this.overflowing = false;
               }
               return e;
            }
         }
      }
   }

   /** Live elements in order. */
   @SuppressWarnings("unchecked")
   private List<E> snapshot(int limit) {
      ArrayList<E> l = new ArrayList<>();
      Ring r = this.ring;
      if (r != null) {
         for (long h = r.head(), t = r.tail(); h < t && l.size() < limit; h++) {
            int i = (int)h & SLOTS - 1;
            if ((long)SEQ.getAcquire(r.seq, i) == h + 1L) {
               Object e = CELL.getAcquire(r.cells, i);
               if (e != null && e != TAKEN) {
                  l.add((E)e);
               }
            }
         }
         if (this.overflowing && l.size() < limit) {
            synchronized (this.over) {
               l.addAll(this.over);
            }
         }
      }
      return l;
   }

   @Override
   public E peek() {
      if (this.isEmpty()) {
         return null;
      }
      List<E> l = this.snapshot(1);
      return l.isEmpty() ? null : l.get(0);
   }

   @Override
   public boolean isEmpty() {
      Ring r = this.ring;
      if (r == null) {
         return true;
      }
      long h = r.head();
      if ((long)SEQ.getAcquire(r.seq, (int)h & SLOTS - 1) <= h && !this.overflowing && r.tail() == h) {
         return true;
      }
      return this.snapshot(1).isEmpty();
   }

   @Override
   public int size() {
      return this.snapshot(Integer.MAX_VALUE).size();
   }

   @Override
   public boolean contains(Object o) {
      return o != null && this.snapshot(Integer.MAX_VALUE).contains(o);
   }

   /** Takes one element equal to o out (a marker stays in its cell; poll skips it). same = by reference. */
   private boolean take(Object o, boolean same) {
      Ring r = this.ring;
      if (o == null || r == null) {
         return false;
      }
      for (long h = r.head(), t = r.tail(); h < t; h++) {
         int i = (int)h & SLOTS - 1;
         if ((long)SEQ.getAcquire(r.seq, i) == h + 1L) {
            Object e = CELL.getAcquire(r.cells, i);
            if (e != null && e != TAKEN && (same ? o == e : o.equals(e)) && CELL.compareAndSet(r.cells, i, e, TAKEN)) {
               return true;
            }
         }
      }
      synchronized (this.over) {
         boolean b = false;
         for (Iterator<E> it = this.over.iterator(); it.hasNext() && !b;) {
            E e = it.next();
            if (same ? o == e : o.equals(e)) {
               it.remove();
               b = true;
            }
         }
         return b;
      }
   }

   @Override
   public boolean remove(Object o) {
      return this.take(o, false);
   }

   @Override
   public boolean addAll(Collection<? extends E> c) {
      if (c == this) {
         throw new IllegalArgumentException();
      }
      boolean b = false;
      for (E e : c) {
         b |= this.offer(e);
      }
      return b;
   }

   @Override
   public void clear() {
      for (int n = this.size(); n > 0 && this.poll() != null; n--) {
      }
   }

   @Override
   public boolean removeIf(Predicate<? super E> f) {
      Objects.requireNonNull(f);
      boolean b = false;
      for (E e : this.snapshot(Integer.MAX_VALUE)) {
         b |= f.test(e) && this.take(e, true);
      }
      return b;
   }

   @Override
   public boolean removeAll(Collection<?> c) {
      Objects.requireNonNull(c);
      return this.removeIf(c::contains);
   }

   @Override
   public boolean retainAll(Collection<?> c) {
      Objects.requireNonNull(c);
      return this.removeIf(e -> !c.contains(e));
   }

   @Override
   public void forEach(Consumer<? super E> f) {
      this.snapshot(Integer.MAX_VALUE).forEach(f);
   }

   @Override
   public Object[] toArray() {
      return this.snapshot(Integer.MAX_VALUE).toArray();
   }

   @Override
   public <T> T[] toArray(T[] a) {
      return this.snapshot(Integer.MAX_VALUE).toArray(a);
   }

   @Override
   public String toString() {
      return Arrays.toString(this.toArray());
   }

   @Override
   public Spliterator<E> spliterator() {
      return Spliterators.spliterator(this.snapshot(Integer.MAX_VALUE), Spliterator.ORDERED);
   }

   @Override
   public Iterator<E> iterator() {
      Iterator<E> it = this.snapshot(Integer.MAX_VALUE).iterator();
      return new Iterator<>() {
         private E last;

         @Override
         public boolean hasNext() {
            return it.hasNext();
         }

         @Override
         public E next() {
            if (!it.hasNext()) {
               throw new NoSuchElementException();
            }
            return this.last = it.next();
         }

         @Override
         public void remove() {
            if (this.last == null) {
               throw new IllegalStateException();
            }
            RingClq.this.take(this.last, true);
            this.last = null;
         }
      };
   }
}
