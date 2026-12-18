package pzopt.ds;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Many producers, ONE consumer thread, unbounded, FIFO per producer: a ring that overflows into a
 * locked deque. An empty poll is one opaque load; ConcurrentLinkedQueue's walks head -> item -> next with
 * acquire loads and its offer allocates a node per element.
 *
 * Contract against ConcurrentLinkedQueue: only the consumer thread may call poll / isEmpty-then-poll / clear / drain; order
 * across producers is the order their offer claimed a slot, as there. There is no iterator and no size(). A poll answers null
 * while the oldest slot is claimed but not stored yet (a producer preempted inside offer), even if younger elements are there:
 * a consumer that polls until null picks them up on its next visit.
 */
public final class MpscQueue<E> {
   private static final VarHandle TAIL;
   private static final VarHandle CELL = MethodHandles.arrayElementVarHandle(Object[].class);

   static {
      try {
         TAIL = MethodHandles.lookup().findVarHandle(MpscQueue.class, "tail", long.class);
      } catch (ReflectiveOperationException e) {
         throw new ExceptionInInitializerError(e);
      }
   }

   private final Object[] ring;
   private final int mask;
   private volatile long tail;
   private volatile long head;
   /** Elements that found the ring full, in order; while it is not empty every offer goes here, so FIFO holds. */
   private final java.util.ArrayDeque<E> overflow = new java.util.ArrayDeque<>();
   private volatile boolean overflowing;

   public MpscQueue(int capacity) {
      int n = Math.max(8, Integer.highestOneBit(Math.max(1, capacity - 1)) << 1);
      this.ring = new Object[n];
      this.mask = n - 1;
   }

   public void offer(E e) {
      if (e == null) {
         throw new NullPointerException();
      }
      while (!this.overflowing) {
         long t = this.tail;
         if (t - this.head > this.mask) {
            break;
         }
         if (TAIL.weakCompareAndSet(this, t, t + 1L)) {
            CELL.setRelease(this.ring, (int)t & this.mask, e);
            return;
         }
      }
      synchronized (this.overflow) {
         this.overflow.add(e);
         this.overflowing = true;
      }
   }

   @SuppressWarnings("unchecked")
   public E poll() {
      long h = (long)HEAD_PLAIN.get(this);
      int i = (int)h & this.mask;
      E e = (E)CELL.getAcquire(this.ring, i);
      if (e != null) {
         CELL.set(this.ring, i, null);
         HEAD_PLAIN.setRelease(this, h + 1L);
         return e;
      }
      if (!this.overflowing) {
         return null;
      }
      return this.pollOverflow(h);
   }

   private static final VarHandle HEAD_PLAIN;

   static {
      try {
         HEAD_PLAIN = MethodHandles.lookup().findVarHandle(MpscQueue.class, "head", long.class);
      } catch (ReflectiveOperationException e) {
         throw new ExceptionInInitializerError(e);
      }
   }

   private E pollOverflow(long h) {
      if (h != this.tail) {
         return null; // a producer claimed a ring slot before the overflow began and has not stored yet: it comes first
      }
      synchronized (this.overflow) {
         E e = this.overflow.poll();
         if (this.overflow.isEmpty()) {
            this.overflowing = false;
         }
         return e;
      }
   }
}
