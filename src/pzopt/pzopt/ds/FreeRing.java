package pzopt.ds;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.function.Consumer;
import pzopt.Ds;

/**
 * dsObjectPools: the free objects of a zombie.popman.ObjectPool, first in first out as the stock ArrayDeque, in a bare power-of-two
 * ring. Extends nothing: as the first subclass of ArrayDeque in the process it would take the JIT the direct binding of those methods everywhere (notes/subclass-need.md).
 * The pool's monitor is held for every call but size. Variant "lifo": the deque itself, but the object freed last is given out
 * first (its memory is still in the caches; another object than stock's comes out, and the ones at the bottom stay cold).
 */
public final class FreeRing<T> {
   private static final boolean LIFO = Ds.OBJECT_POOLS && Ds.variant(Ds.F_OBJECT_POOLS, "lifo");
   private Object[] a = LIFO ? null : new Object[16];
   private int head, n;

   private final ArrayDeque<T> stock = LIFO || Ds.KEEP ? new ArrayDeque<>() : null;

   public boolean add(T o) {
      long t = Ds.COST ? Ds.costBegin(Ds.S_OBJECT_POOLS) : 0L;
      boolean on = !LIFO && Ds.objectPoolsOn();
      if (on) {
         put(o);
      } else {
         stock.addLast(o);
      }
      if (Ds.COST) {
         Ds.costEnd(Ds.S_OBJECT_POOLS, t);
      }
      if (Ds.KEEP && !LIFO) {
         if (on) {
            stock.addLast(o);
         } else {
            put(o);
         }
      }
      return true;
   }

   private void put(Object o) {
      if (n == a.length) {
         Object[] b = new Object[n * 2];
         System.arraycopy(a, head, b, 0, n - head);
         System.arraycopy(a, 0, b, n - head, head);
         a = b;
         head = 0;
      }
      a[head + n++ & a.length - 1] = o;
   }

   @SuppressWarnings("unchecked")
   private T take() {
      T o = (T)a[head];
      a[head] = null;
      head = head + 1 & a.length - 1;
      n--;
      return o;
   }

   /** Never called on an empty pool. */
   public T removeFirst() {
      long t = Ds.COST ? Ds.costBegin(Ds.S_OBJECT_POOLS) : 0L;
      boolean on = Ds.objectPoolsOn();
      T o = !on ? stock.removeFirst() : LIFO ? stock.removeLast() : take();
      if (Ds.COST) {
         Ds.costEnd(Ds.S_OBJECT_POOLS, t);
      }
      if (Ds.KEEP && !LIFO) {
         T other = on ? stock.removeFirst() : take();
         if (Ds.CHECK) {
            Ds.checkSame(Ds.F_OBJECT_POOLS, other, o, "pool object");
         }
      }
      return o;
   }

   public boolean isEmpty() {
      return size() == 0;
   }

   public int size() {
      return LIFO ? stock.size() : n;
   }

   public void clear() {
      if (stock != null) {
         stock.clear();
      }
      if (!LIFO) {
         Arrays.fill(a, null);
         head = n = 0;
      }
   }

   @SuppressWarnings("unchecked")
   public void forEach(Consumer<? super T> c) {
      if (LIFO) {
         stock.forEach(c);
         return;
      }
      for (int i = 0; i < n; i++) {
         c.accept((T)a[head + i & a.length - 1]);
      }
   }
}
