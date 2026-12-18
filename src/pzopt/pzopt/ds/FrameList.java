package pzopt.ds;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collection;
import java.util.RandomAccess;

/**
 * A list that is cleared and filled again every frame (dsBuckets and others): ArrayList's answers with a bare array behind
 * add / get / size, and a clear that only resets the count. The references past the count are dropped at the NEXT clear (those
 * the last fill did not overwrite), so an object that left the world is held at most one fill longer than by an ArrayList.
 * Iterators and everything else come from AbstractList; a structural change under an iterator raises
 * ConcurrentModificationException as ArrayList's does ({@code modCount} moves on every add, remove and clear).
 * Null elements are allowed. Not thread-safe, like ArrayList.
 */
public final class FrameList<E> extends AbstractList<E> implements RandomAccess {
   private Object[] a;
   private int n;
   private int high; // slots at and past this hold null

   public FrameList() {
      this(16);
   }

   public FrameList(int capacity) {
      a = new Object[Math.max(4, capacity)];
   }

   @Override
   public boolean add(E e) {
      int i = n;
      if (i == a.length) {
         a = Arrays.copyOf(a, i + (i >> 1));
      }
      a[i] = e;
      n = i + 1;
      modCount++;
      return true;
   }

   @Override
   public void add(int index, E e) {
      if (index < 0 || index > n) {
         throw new IndexOutOfBoundsException(index);
      }
      add(e);
      System.arraycopy(a, index, a, index + 1, n - 1 - index);
      a[index] = e;
   }

   @Override
   @SuppressWarnings("unchecked")
   public E get(int index) {
      if (index >= n) {
         throw new IndexOutOfBoundsException(index);
      }
      return (E)a[index];
   }

   @Override
   @SuppressWarnings("unchecked")
   public E set(int index, E e) {
      if (index >= n) {
         throw new IndexOutOfBoundsException(index);
      }
      E old = (E)a[index];
      a[index] = e;
      return old;
   }

   @Override
   @SuppressWarnings("unchecked")
   public E remove(int index) {
      if (index >= n) {
         throw new IndexOutOfBoundsException(index);
      }
      E old = (E)a[index];
      high = Math.max(high, n);
      n--;
      System.arraycopy(a, index + 1, a, index, n - index);
      a[n] = null;
      modCount++;
      return old;
   }

   @Override
   public boolean remove(Object o) {
      int i = indexOf(o);
      if (i < 0) {
         return false;
      }
      remove(i);
      return true;
   }

   @Override
   public int indexOf(Object o) {
      Object[] t = a;
      for (int i = 0, e = n; i < e; i++) {
         if (t[i] == o || o != null && o.equals(t[i])) { // the first equal element, as ArrayList finds it
            return i;
         }
      }
      return -1;
   }

   @Override
   public boolean contains(Object o) {
      return indexOf(o) >= 0;
   }

   @Override
   public boolean addAll(Collection<? extends E> c) {
      boolean changed = false;
      for (E e : c) {
         changed |= add(e);
      }
      return changed;
   }

   @Override
   public int size() {
      return n;
   }

   @Override
   public boolean isEmpty() {
      return n == 0;
   }

   @Override
   public void clear() {
      if (high > n) {
         Arrays.fill(a, n, high, null); // what the fill before the last left past this one
      }
      high = n;
      n = 0;
      modCount++;
   }

   @Override
   public Object[] toArray() {
      return Arrays.copyOf(a, n);
   }
}
