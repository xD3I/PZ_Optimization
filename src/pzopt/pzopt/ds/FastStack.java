package pzopt.ds;

import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.EmptyStackException;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Stack;
import java.util.function.Consumer;

/**
 * A Stack (by type, in the superclass's own array) whose everyday methods take no lock and whose searches compare by reference when the
 * key's class allows it (pzopt.ds.Scan). ONLY for an object one thread at a time uses: the lock is what made the stock type safe to
 * share. Bulk methods, listIterator and subList stay the superclass's, locked.
 */
public class FastStack<E> extends Stack<E> {
   private static final long serialVersionUID = 1L;

   public FastStack() {
   }

   @Override
   public E push(E e) {
      this.add(e);
      return e;
   }

   @Override
   public E pop() {
      E e = this.peek();
      this.remove(this.elementCount - 1);
      return e;
   }

   @Override
   public E peek() {
      if (this.elementCount == 0) {
         throw new EmptyStackException();
      }
      return this.get(this.elementCount - 1);
   }

   @Override
   public boolean empty() {
      return this.elementCount == 0;
   }

   @Override
   public int search(Object o) {
      int i = this.lastIndexOf(o);
      return i >= 0 ? this.elementCount - i : -1;
   }

   private void room(int min) {
      if (min > this.elementData.length) {
         int old = this.elementData.length;
         this.elementData = Arrays.copyOf(this.elementData, Math.max(min, old + (this.capacityIncrement > 0 ? this.capacityIncrement : Math.max(old, 1))));
      }
   }

   private RuntimeException bounds(int i) {
      return new ArrayIndexOutOfBoundsException(i + " >= " + this.elementCount);
   }

   @SuppressWarnings("unchecked")
   @Override
   public E get(int i) {
      if (i >= this.elementCount) {
         throw new ArrayIndexOutOfBoundsException(i);
      }
      return (E)this.elementData[i];
   }

   @SuppressWarnings("unchecked")
   @Override
   public E elementAt(int i) {
      if (i >= this.elementCount) {
         throw this.bounds(i);
      }
      return (E)this.elementData[i];
   }

   @Override
   public E firstElement() {
      if (this.elementCount == 0) {
         throw new NoSuchElementException();
      }
      return this.get(0);
   }

   @Override
   public E lastElement() {
      if (this.elementCount == 0) {
         throw new NoSuchElementException();
      }
      return this.get(this.elementCount - 1);
   }

   @Override
   public E set(int i, E e) {
      E old = this.get(i);
      this.elementData[i] = e;
      return old;
   }

   @Override
   public void setElementAt(E e, int i) {
      if (i >= this.elementCount) {
         throw this.bounds(i);
      }
      this.elementData[i] = e;
   }

   @Override
   public int size() {
      return this.elementCount;
   }

   @Override
   public int capacity() {
      return this.elementData.length;
   }

   @Override
   public boolean isEmpty() {
      return this.elementCount == 0;
   }

   @Override
   public boolean add(E e) {
      this.modCount++;
      int n = this.elementCount;
      if (n == this.elementData.length) {
         this.room(n + 1);
      }
      this.elementData[n] = e;
      this.elementCount = n + 1;
      return true;
   }

   @Override
   public void addElement(E e) {
      this.add(e);
   }

   @Override
   public void add(int i, E e) {
      this.insertElementAt(e, i);
   }

   @Override
   public void insertElementAt(E e, int i) {
      if (i > this.elementCount) {
         throw new ArrayIndexOutOfBoundsException(i + " > " + this.elementCount);
      }
      this.modCount++;
      this.room(this.elementCount + 1);
      System.arraycopy(this.elementData, i, this.elementData, i + 1, this.elementCount - i);
      this.elementData[i] = e;
      this.elementCount++;
   }

   @Override
   public E remove(int i) {
      E old = this.get(i);
      this.modCount++;
      int n = --this.elementCount;
      System.arraycopy(this.elementData, i + 1, this.elementData, i, n - i);
      this.elementData[n] = null;
      return old;
   }

   @Override
   public void removeElementAt(int i) {
      if (i >= this.elementCount) {
         throw this.bounds(i);
      }
      if (i < 0) {
         throw new ArrayIndexOutOfBoundsException(i);
      }
      this.remove(i);
   }

   @Override
   public int indexOf(Object o) {
      return this.indexOf(o, 0);
   }

   @Override
   public int indexOf(Object o, int from) {
      Object[] t = this.elementData;
      if (o == null || Scan.byReference(o)) {
         for (int i = from, n = this.elementCount; i < n; i++) {
            if (t[i] == o) {
               return i;
            }
         }
      } else {
         for (int i = from, n = this.elementCount; i < n; i++) {
            if (o.equals(t[i])) {
               return i;
            }
         }
      }
      return -1;
   }

   @Override
   public int lastIndexOf(Object o) {
      Object[] t = this.elementData;
      for (int i = this.elementCount - 1; i >= 0; i--) {
         if (o == null ? t[i] == null : o.equals(t[i])) {
            return i;
         }
      }
      return -1;
   }

   @Override
   public boolean contains(Object o) {
      return this.indexOf(o, 0) >= 0;
   }

   @Override
   public boolean remove(Object o) {
      return this.removeElement(o);
   }

   @Override
   public boolean removeElement(Object o) {
      this.modCount++;
      int i = this.indexOf(o, 0);
      if (i < 0) {
         return false;
      }
      this.removeElementAt(i);
      return true;
   }

   @Override
   public void clear() {
      this.removeAllElements();
   }

   @Override
   public void removeAllElements() {
      Arrays.fill(this.elementData, 0, this.elementCount, null);
      this.modCount++;
      this.elementCount = 0;
   }

   @SuppressWarnings("unchecked")
   @Override
   public void forEach(Consumer<? super E> f) {
      Objects.requireNonNull(f);
      int mc = this.modCount;
      Object[] t = this.elementData;
      int n = this.elementCount;
      for (int i = 0; mc == this.modCount && i < n; i++) {
         f.accept((E)t[i]);
      }
      if (mc != this.modCount) {
         throw new ConcurrentModificationException();
      }
   }

   @Override
   public Iterator<E> iterator() {
      return new It();
   }

   private final class It implements Iterator<E> {
      private int cursor;
      private int last = -1;
      private int mc = FastStack.this.modCount;

      @Override
      public boolean hasNext() {
         return this.cursor != FastStack.this.elementCount;
      }

      @SuppressWarnings("unchecked")
      @Override
      public E next() {
         if (this.mc != FastStack.this.modCount) {
            throw new ConcurrentModificationException();
         }
         int i = this.cursor;
         if (i >= FastStack.this.elementCount) {
            throw new NoSuchElementException();
         }
         this.cursor = i + 1;
         this.last = i;
         return (E)FastStack.this.elementData[i];
      }

      @Override
      public void remove() {
         if (this.last == -1) {
            throw new IllegalStateException();
         }
         if (this.mc != FastStack.this.modCount) {
            throw new ConcurrentModificationException();
         }
         FastStack.this.remove(this.last);
         this.mc = FastStack.this.modCount;
         this.cursor = this.last;
         this.last = -1;
      }
   }
}
