package pzopt.ds;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * An ArrayList (by type) with its own array and a start offset: remove(int) and add(int, e) move the shorter side, so remove(0) and
 * add(0, e) cost no more than at the end. Searches as in FastArrayList. Every method is overridden, the superclass stays empty.
 * Difference left: a subList does not notice a structural change made to the list behind its back (ArrayList's throws).
 */
public class GapArrayList<E> extends ArrayList<E> implements RandomAccess {
   private static final long serialVersionUID = 1L;
   private static final Object[] EMPTY = {};
   private transient Object[] a = EMPTY;
   private transient int head;
   private transient int n;

   public GapArrayList() {
      super(0);
   }

   public GapArrayList(int capacity) {
      super(0);
      if (capacity < 0) {
         throw new IllegalArgumentException("Illegal Capacity: " + capacity);
      }
      this.a = capacity == 0 ? EMPTY : new Object[capacity];
   }

   public GapArrayList(Collection<? extends E> c) {
      super(0);
      Object[] x = c.toArray();
      this.a = Arrays.copyOf(x, x.length, Object[].class);
      this.n = x.length;
   }

   /** Room for one more at the end (end = true) or at the start. */
   private void room(boolean end, int more) {
      int len = this.a.length;
      if (end ? this.head + this.n + more <= len : this.head >= more) {
         return;
      }
      Object[] t = this.a;
      if (this.n + more > len - (len >> 2)) {
         t = new Object[Math.max(10, Math.max(this.n + more + (more > 1 ? 0 : 4), len + (len >> 1)))];
      }
      int h = end ? 0 : t.length - this.n - Math.max(0, (t.length - this.n - more) / 2);
      System.arraycopy(this.a, this.head, t, h, this.n);
      if (t == this.a) {
         // clear what the content left behind
         int from = this.head, to = this.head + this.n;
         if (h < from) {
            Arrays.fill(t, Math.max(from, h + this.n), to, null);
         } else {
            Arrays.fill(t, from, Math.min(to, h), null);
         }
      }
      this.a = t;
      this.head = h;
   }

   @SuppressWarnings("unchecked")
   @Override
   public E get(int i) {
      Objects.checkIndex(i, this.n);
      return (E)this.a[this.head + i];
   }

   @SuppressWarnings("unchecked")
   @Override
   public E set(int i, E e) {
      Objects.checkIndex(i, this.n);
      E old = (E)this.a[this.head + i];
      this.a[this.head + i] = e;
      return old;
   }

   @Override
   public int size() {
      return this.n;
   }

   @Override
   public boolean isEmpty() {
      return this.n == 0;
   }

   @Override
   public boolean add(E e) {
      this.modCount++;
      if (this.head + this.n == this.a.length) {
         this.room(true, 1);
      }
      this.a[this.head + this.n++] = e;
      return true;
   }

   @Override
   public void add(int i, E e) {
      if (i > this.n || i < 0) {
         throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + this.n);
      }
      this.modCount++;
      if (i < this.n >> 1) {
         this.room(false, 1);
         System.arraycopy(this.a, this.head, this.a, this.head - 1, i);
         this.head--;
      } else {
         this.room(true, 1);
         System.arraycopy(this.a, this.head + i, this.a, this.head + i + 1, this.n - i);
      }
      this.a[this.head + i] = e;
      this.n++;
   }

   @Override
   public void addFirst(E e) {
      this.add(0, e);
   }

   @Override
   public void addLast(E e) {
      this.add(e);
   }

   @Override
   public E getFirst() {
      if (this.n == 0) {
         throw new NoSuchElementException();
      }
      return this.get(0);
   }

   @Override
   public E getLast() {
      if (this.n == 0) {
         throw new NoSuchElementException();
      }
      return this.get(this.n - 1);
   }

   @Override
   public E removeFirst() {
      if (this.n == 0) {
         throw new NoSuchElementException();
      }
      return this.remove(0);
   }

   @Override
   public E removeLast() {
      if (this.n == 0) {
         throw new NoSuchElementException();
      }
      return this.remove(this.n - 1);
   }

   @Override
   public boolean addAll(Collection<? extends E> c) {
      return this.addAll(this.n, c);
   }

   @Override
   public boolean addAll(int i, Collection<? extends E> c) {
      if (i > this.n || i < 0) {
         throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + this.n);
      }
      Object[] x = c.toArray();
      this.modCount++;
      if (x.length == 0) {
         return false;
      }
      this.room(true, x.length);
      System.arraycopy(this.a, this.head + i, this.a, this.head + i + x.length, this.n - i);
      System.arraycopy(x, 0, this.a, this.head + i, x.length);
      this.n += x.length;
      return true;
   }

   @SuppressWarnings("unchecked")
   @Override
   public E remove(int i) {
      Objects.checkIndex(i, this.n);
      this.modCount++;
      Object[] t = this.a;
      int h = this.head;
      E old = (E)t[h + i];
      if (i < this.n >> 1) {
         System.arraycopy(t, h, t, h + 1, i);
         t[h] = null;
         this.head = h + 1;
      } else {
         System.arraycopy(t, h + i + 1, t, h + i, this.n - i - 1);
         t[h + this.n - 1] = null;
      }
      if (--this.n == 0) {
         this.head = 0;
      }
      return old;
   }

   @Override
   public int indexOf(Object o) {
      Object[] t = this.a;
      int h = this.head;
      int end = h + this.n;
      if (o == null || Scan.byReference(o)) {
         for (int i = h; i < end; i++) {
            if (t[i] == o) {
               return i - h;
            }
         }
      } else {
         for (int i = h; i < end; i++) {
            if (o.equals(t[i])) {
               return i - h;
            }
         }
      }
      return -1;
   }

   @Override
   public int lastIndexOf(Object o) {
      for (int i = this.head + this.n - 1; i >= this.head; i--) {
         if (o == null ? this.a[i] == null : o.equals(this.a[i])) {
            return i - this.head;
         }
      }
      return -1;
   }

   @Override
   public boolean contains(Object o) {
      return this.indexOf(o) >= 0;
   }

   @Override
   public boolean remove(Object o) {
      int i = this.indexOf(o);
      if (i < 0) {
         return false;
      }
      this.remove(i);
      return true;
   }

   @Override
   public void clear() {
      this.modCount++;
      Arrays.fill(this.a, this.head, this.head + this.n, null);
      this.head = 0;
      this.n = 0;
   }

   private boolean keep(Predicate<? super E> drop) {
      int mc = this.modCount;
      boolean[] out = new boolean[this.n];
      int k = 0;
      for (int i = 0; i < out.length; i++) {
         if (out[i] = drop.test(this.get(i))) {
            k++;
         }
      }
      if (mc != this.modCount) {
         throw new ConcurrentModificationException();
      }
      if (k == 0) {
         return false;
      }
      this.modCount++;
      int w = this.head;
      for (int i = 0; i < out.length; i++) {
         if (!out[i]) {
            this.a[w++] = this.a[this.head + i];
         }
      }
      Arrays.fill(this.a, w, this.head + this.n, null);
      this.n = w - this.head;
      return true;
   }

   @Override
   public boolean removeIf(Predicate<? super E> f) {
      Objects.requireNonNull(f);
      return this.keep(f);
   }

   @Override
   public boolean removeAll(Collection<?> c) {
      Objects.requireNonNull(c);
      return this.keep(c::contains);
   }

   @Override
   public boolean retainAll(Collection<?> c) {
      Objects.requireNonNull(c);
      return this.keep(e -> !c.contains(e));
   }

   @Override
   protected void removeRange(int from, int to) {
      if (from > to) {
         throw new IndexOutOfBoundsException("From Index: " + from + " > To Index: " + to);
      }
      this.modCount++;
      System.arraycopy(this.a, this.head + to, this.a, this.head + from, this.n - to);
      Arrays.fill(this.a, this.head + this.n - (to - from), this.head + this.n, null);
      this.n -= to - from;
   }

   @SuppressWarnings("unchecked")
   @Override
   public void forEach(Consumer<? super E> f) {
      Objects.requireNonNull(f);
      int mc = this.modCount;
      Object[] t = this.a;
      for (int i = this.head, e = i + this.n; mc == this.modCount && i < e; i++) {
         f.accept((E)t[i]);
      }
      if (mc != this.modCount) {
         throw new ConcurrentModificationException();
      }
   }

   @Override
   public void replaceAll(UnaryOperator<E> f) {
      Objects.requireNonNull(f);
      int mc = this.modCount;
      for (int i = 0; mc == this.modCount && i < this.n; i++) {
         this.set(i, f.apply(this.get(i)));
      }
      if (mc != this.modCount) {
         throw new ConcurrentModificationException();
      }
      this.modCount++;
   }

   @SuppressWarnings("unchecked")
   @Override
   public void sort(Comparator<? super E> c) {
      int mc = this.modCount;
      Arrays.sort((E[])this.a, this.head, this.head + this.n, c);
      if (mc != this.modCount) {
         throw new ConcurrentModificationException();
      }
      this.modCount++;
   }

   @Override
   public Object[] toArray() {
      return Arrays.copyOfRange(this.a, this.head, this.head + this.n, Object[].class);
   }

   @SuppressWarnings("unchecked")
   @Override
   public <T> T[] toArray(T[] x) {
      if (x.length < this.n) {
         return (T[])Arrays.copyOfRange(this.a, this.head, this.head + this.n, x.getClass());
      }
      System.arraycopy(this.a, this.head, x, 0, this.n);
      if (x.length > this.n) {
         x[this.n] = null;
      }
      return x;
   }

   @Override
   public Object clone() {
      return new GapArrayList<>(this);
   }

   @Override
   public void ensureCapacity(int c) {
      if (c > this.n) {
         this.room(true, c - this.n);
      }
   }

   @Override
   public void trimToSize() {
      this.modCount++;
   }

   @Override
   public boolean equals(Object o) {
      if (o == this) {
         return true;
      }
      if (!(o instanceof List<?> l)) {
         return false;
      }
      Iterator<?> it = l.iterator();
      for (int i = 0; i < this.n; i++) {
         if (!it.hasNext() || !Objects.equals(this.a[this.head + i], it.next())) {
            return false;
         }
      }
      return !it.hasNext();
   }

   @Override
   public int hashCode() {
      int h = 1;
      for (int i = 0; i < this.n; i++) {
         h = 31 * h + Objects.hashCode(this.a[this.head + i]);
      }
      return h;
   }

   @Override
   public java.util.Spliterator<E> spliterator() {
      return java.util.Spliterators.spliterator(this, java.util.Spliterator.ORDERED);
   }

   @Override
   public Iterator<E> iterator() {
      return new It(0);
   }

   @Override
   public ListIterator<E> listIterator() {
      return new It(0);
   }

   @Override
   public ListIterator<E> listIterator(int i) {
      if (i < 0 || i > this.n) {
         throw new IndexOutOfBoundsException("Index: " + i);
      }
      return new It(i);
   }

   @Override
   public List<E> subList(int from, int to) {
      return new View().subList(from, to);
   }

   private Object writeReplace() {
      return new ArrayList<>(this);
   }

   private final class View extends AbstractList<E> implements RandomAccess {
      @Override
      public E get(int i) {
         return GapArrayList.this.get(i);
      }

      @Override
      public E set(int i, E e) {
         return GapArrayList.this.set(i, e);
      }

      @Override
      public int size() {
         return GapArrayList.this.size();
      }

      @Override
      public void add(int i, E e) {
         GapArrayList.this.add(i, e);
         this.modCount++;
      }

      @Override
      public E remove(int i) {
         this.modCount++;
         return GapArrayList.this.remove(i);
      }
   }

   private final class It implements ListIterator<E> {
      private int cursor;
      private int last = -1;
      private int mc = GapArrayList.this.modCount;

      It(int i) {
         this.cursor = i;
      }

      private void check() {
         if (this.mc != GapArrayList.this.modCount) {
            throw new ConcurrentModificationException();
         }
      }

      @Override
      public boolean hasNext() {
         return this.cursor != GapArrayList.this.n;
      }

      @SuppressWarnings("unchecked")
      @Override
      public E next() {
         this.check();
         int i = this.cursor;
         if (i >= GapArrayList.this.n) {
            throw new NoSuchElementException();
         }
         this.cursor = i + 1;
         this.last = i;
         return (E)GapArrayList.this.a[GapArrayList.this.head + i];
      }

      @Override
      public boolean hasPrevious() {
         return this.cursor != 0;
      }

      @Override
      public E previous() {
         this.check();
         if (this.cursor == 0) {
            throw new NoSuchElementException();
         }
         return GapArrayList.this.get(this.last = --this.cursor);
      }

      @Override
      public int nextIndex() {
         return this.cursor;
      }

      @Override
      public int previousIndex() {
         return this.cursor - 1;
      }

      @Override
      public void remove() {
         if (this.last < 0) {
            throw new IllegalStateException();
         }
         this.check();
         GapArrayList.this.remove(this.last);
         this.cursor = this.last;
         this.last = -1;
         this.mc = GapArrayList.this.modCount;
      }

      @Override
      public void set(E e) {
         if (this.last < 0) {
            throw new IllegalStateException();
         }
         this.check();
         GapArrayList.this.set(this.last, e);
      }

      @Override
      public void add(E e) {
         this.check();
         GapArrayList.this.add(this.cursor++, e);
         this.last = -1;
         this.mc = GapArrayList.this.modCount;
      }
   }
}
