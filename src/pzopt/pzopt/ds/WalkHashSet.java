package pzopt.ds;

import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.function.Consumer;

/**
 * A java.util.HashSet (the superclass does all the storing, so lookups and the order are its own) that remembers its iteration order in an
 * array: the first walk after a change is HashSet's walk and fills the array, later walks read the array. For sets that several callers walk
 * every frame and that rarely change (the cell's moving objects: 2,557 entries, six walks a frame, about one insertion a second).
 *
 * Unchanged means: the same number of successful add calls and the same size. Every removal lowers the size, every insertion counts, so the
 * pair differs after each structural change. ConcurrentModificationException and Iterator.remove as in HashSet. Several threads may walk a
 * set nobody writes: the array is published complete.
 */
public class WalkHashSet<E> extends HashSet<E> {
   private static final long serialVersionUID = 1L;

   private static final class Order {
      final Object[] a;
      final int adds;

      Order(Object[] a, int adds) {
         this.a = a;
         this.adds = adds;
      }
   }

   private transient int adds;
   private transient Order order;

   public WalkHashSet() {
   }

   public WalkHashSet(int capacity) {
      super(capacity);
   }

   public WalkHashSet(int capacity, float load) {
      super(capacity, load);
   }

   public WalkHashSet(Collection<? extends E> c) {
      super((int)Math.ceil(Math.max(c.size(), 12) / 0.75)); // HashSet(Collection) of JDK 25
      this.addAll(c);
   }

   @Override
   public boolean add(E e) {
      boolean added = super.add(e);
      if (added) {
         this.adds++;
      }
      return added;
   }

   /** The elements in HashSet's order; do not write to it. */
   private Object[] order() {
      Order o = this.order;
      int n = this.size();
      if (o != null && o.adds == this.adds && o.a.length == n) {
         return o.a;
      }
      Object[] a = new Object[n];
      int i = 0;
      for (Iterator<E> it = super.iterator(); it.hasNext(); i++) {
         a[i] = it.next();
      }
      this.order = new Order(a, this.adds);
      return a;
   }

   @Override
   public Iterator<E> iterator() {
      return new It();
   }

   @SuppressWarnings("unchecked")
   @Override
   public void forEach(Consumer<? super E> f) {
      Object[] a = this.order();
      int was = this.adds;
      for (Object e : a) {
         f.accept((E)e);
      }
      if (was != this.adds || a.length != this.size()) {
         throw new ConcurrentModificationException();
      }
   }

   @SuppressWarnings("unchecked")
   @Override
   public Object clone() {
      WalkHashSet<E> c = (WalkHashSet<E>)super.clone();
      c.order = null;
      return c;
   }

   private final class It implements Iterator<E> {
      private final Object[] a = WalkHashSet.this.order();
      private int size = this.a.length;
      private final int was = WalkHashSet.this.adds;
      private int next;
      private boolean canRemove;
      /** HashSet's own iterator, made at the first remove: in a crowded bucket its remove keeps the order of the rest, a plain remove(Object) may not. */
      private Iterator<E> real;
      private int realAt;

      @Override
      public boolean hasNext() {
         return this.next < this.a.length;
      }

      @SuppressWarnings("unchecked")
      @Override
      public E next() {
         if (this.was != WalkHashSet.this.adds || this.size != WalkHashSet.this.size()) {
            throw new ConcurrentModificationException();
         }
         if (this.next >= this.a.length) {
            throw new NoSuchElementException();
         }
         this.canRemove = true;
         return (E)this.a[this.next++];
      }

      @Override
      public void remove() {
         if (!this.canRemove) {
            throw new IllegalStateException();
         }
         if (this.was != WalkHashSet.this.adds || this.size != WalkHashSet.this.size()) {
            throw new ConcurrentModificationException();
         }
         this.canRemove = false;
         if (this.real == null) {
            this.real = WalkHashSet.super.iterator();
         }
         for (; this.realAt < this.next; this.realAt++) {
            this.real.next();
         }
         this.real.remove();
         this.size = WalkHashSet.this.size();
      }
   }
}
