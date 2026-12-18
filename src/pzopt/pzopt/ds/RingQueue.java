package pzopt.ds;

/**
 * FIFO on a power-of-two ring with two running counters, for a queue that one thread at a time uses. offer / poll are one array
 * access each and nothing is allocated. It replaces LinkedList (a node per element) and ArrayList used with remove(0) (shifts the
 * whole list). Element order = insertion order, like both. null is refused as in ArrayDeque.
 */
public final class RingQueue<E> {
   private Object[] a;
   private int head;
   private int tail;

   public RingQueue() {
      this(16);
   }

   public RingQueue(int capacity) {
      this.a = new Object[Math.max(8, Integer.highestOneBit(Math.max(1, capacity - 1)) << 1)];
   }

   public void offer(E e) {
      if (e == null) {
         throw new NullPointerException();
      }
      Object[] t = this.a;
      if (this.tail - this.head == t.length) {
         t = this.grow();
      }
      t[this.tail++ & t.length - 1] = e;
   }

   @SuppressWarnings("unchecked")
   public E poll() {
      int h = this.head;
      if (h == this.tail) {
         return null;
      }
      Object[] t = this.a;
      E e = (E)t[h & t.length - 1];
      t[h & t.length - 1] = null;
      this.head = h + 1;
      return e;
   }

   @SuppressWarnings("unchecked")
   public E peek() {
      return this.head == this.tail ? null : (E)this.a[this.head & this.a.length - 1];
   }

   /** i-th from the front. */
   @SuppressWarnings("unchecked")
   public E get(int i) {
      if (i < 0 || i >= this.tail - this.head) {
         throw new IndexOutOfBoundsException(i);
      }
      return (E)this.a[this.head + i & this.a.length - 1];
   }

   public int size() {
      return this.tail - this.head;
   }

   public boolean isEmpty() {
      return this.head == this.tail;
   }

   public void clear() {
      while (this.poll() != null) {
      }
   }

   private Object[] grow() {
      Object[] old = this.a;
      Object[] t = new Object[old.length << 1];
      int n = this.tail - this.head;
      for (int i = 0; i < n; i++) {
         t[i] = old[this.head + i & old.length - 1];
      }
      this.a = t;
      this.head = 0;
      this.tail = n;
      return t;
   }
}
