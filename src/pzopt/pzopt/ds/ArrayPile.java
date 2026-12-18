package pzopt.ds;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.NoSuchElementException;
import pzopt.Ds;

/**
 * dsMatrixStacks: the four stack calls of an ArrayDeque (push, pop, peek, isEmpty) over a bare array. The ArrayDeque itself is only kept beside it under an alternation or the check.
 * Extends nothing: as the first subclass of ArrayDeque in the process it would take the JIT the direct binding of those methods everywhere (notes/subclass-need.md).
 * Same exceptions: push(null) and pop on empty. One thread.
 */
public final class ArrayPile<E> {
   private Object[] a = new Object[16];
   private int n;
   private final ArrayDeque<E> stock = Ds.KEEP ? new ArrayDeque<>() : null;

   /** The array always holds the stack; the deque only under an alternation or the check. */
   public void push(E e) {
      if (e == null) {
         throw new NullPointerException();
      }
      long t = Ds.COST ? Ds.costBegin(Ds.S_MATRIX_STACKS) : 0L;
      boolean on = Ds.matrixStacksOn();
      if (on) {
         put(e);
      } else {
         stock.addFirst(e);
      }
      if (Ds.COST) {
         Ds.costEnd(Ds.S_MATRIX_STACKS, t);
      }
      if (Ds.KEEP) {
         if (on) {
            stock.addFirst(e);
         } else {
            put(e);
         }
      }
   }

   private void put(Object e) {
      if (n == a.length) {
         a = Arrays.copyOf(a, n * 2);
      }
      a[n++] = e;
   }

   @SuppressWarnings("unchecked")
   public E pop() {
      if (n == 0) {
         throw new NoSuchElementException();
      }
      E e = (E)a[--n];
      a[n] = null;
      if (Ds.KEEP) {
         E s = stock.removeFirst();
         if (Ds.CHECK) {
            Ds.checkSame(Ds.F_MATRIX_STACKS, s, e, "pop");
         }
      }
      return e;
   }

   @SuppressWarnings("unchecked")
   public E peek() {
      if (Ds.ALT && !Ds.matrixStacksOn()) {
         return stock.peekFirst();
      }
      E e = n == 0 ? null : (E)a[n - 1];
      if (Ds.CHECK) {
         Ds.checkSame(Ds.F_MATRIX_STACKS, stock.peekFirst(), e, "peek");
      }
      return e;
   }

   public boolean isEmpty() {
      return n == 0;
   }

   public int size() {
      return n;
   }
}
