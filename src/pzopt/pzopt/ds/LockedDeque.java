package pzopt.ds;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * A ConcurrentLinkedDeque (by type) over an ArrayDeque behind one short lock, with the size readable without it: polling an empty
 * deque is one volatile load, and no node is allocated. Iterators walk a snapshot. Blocks for the length of another thread's
 * offer / poll, where the stock type is lock-free.
 */
public class LockedDeque<E> extends ConcurrentLinkedDeque<E> {
   private static final long serialVersionUID = 1L;
   private final transient ArrayDeque<E> d = new ArrayDeque<>(0);
   private transient volatile int count;

   public LockedDeque() {
   }

   public LockedDeque(Collection<? extends E> c) {
      this.addAll(c);
   }

   private static <T> T some(T e) {
      if (e == null) {
         throw new NoSuchElementException();
      }
      return e;
   }

   @Override public void addFirst(E e) { synchronized (this.d) { this.d.addFirst(e); this.count++; } }
   @Override public void addLast(E e) { synchronized (this.d) { this.d.addLast(e); this.count++; } }
   @Override public boolean offerFirst(E e) { this.addFirst(e); return true; }
   @Override public boolean offerLast(E e) { this.addLast(e); return true; }
   @Override public boolean offer(E e) { this.addLast(e); return true; }
   @Override public boolean add(E e) { this.addLast(e); return true; }
   @Override public void push(E e) { this.addFirst(e); }

   @Override
   public E pollFirst() {
      if (this.count == 0) {
         return null;
      }
      synchronized (this.d) {
         E e = this.d.pollFirst();
         this.count = this.d.size();
         return e;
      }
   }

   @Override
   public E pollLast() {
      if (this.count == 0) {
         return null;
      }
      synchronized (this.d) {
         E e = this.d.pollLast();
         this.count = this.d.size();
         return e;
      }
   }

   @Override public E poll() { return this.pollFirst(); }
   @Override public E pop() { return this.removeFirst(); }
   @Override public E remove() { return this.removeFirst(); }
   @Override public E removeFirst() { return some(this.pollFirst()); }
   @Override public E removeLast() { return some(this.pollLast()); }

   @Override
   public E peekFirst() {
      if (this.count == 0) {
         return null;
      }
      synchronized (this.d) {
         return this.d.peekFirst();
      }
   }

   @Override
   public E peekLast() {
      if (this.count == 0) {
         return null;
      }
      synchronized (this.d) {
         return this.d.peekLast();
      }
   }

   @Override public E peek() { return this.peekFirst(); }
   @Override public E element() { return this.getFirst(); }
   @Override public E getFirst() { return some(this.peekFirst()); }
   @Override public E getLast() { return some(this.peekLast()); }
   @Override public int size() { return this.count; }
   @Override public boolean isEmpty() { return this.count == 0; }

   private boolean drop(Object o, boolean last) {
      Objects.requireNonNull(o);
      synchronized (this.d) {
         boolean b = last ? this.d.removeLastOccurrence(o) : this.d.removeFirstOccurrence(o);
         this.count = this.d.size();
         return b;
      }
   }

   @Override public boolean remove(Object o) { return this.drop(o, false); }
   @Override public boolean removeFirstOccurrence(Object o) { return this.drop(o, false); }
   @Override public boolean removeLastOccurrence(Object o) { return this.drop(o, true); }

   private boolean take(E e) {
      synchronized (this.d) {
         for (Iterator<E> it = this.d.iterator(); it.hasNext();) {
            if (it.next() == e) {
               it.remove();
               this.count = this.d.size();
               return true;
            }
         }
         return false;
      }
   }

   private ArrayList<E> snapshot() {
      synchronized (this.d) {
         return new ArrayList<>(this.d);
      }
   }

   @Override public boolean contains(Object o) { if (o == null || this.count == 0) { return false; } synchronized (this.d) { return this.d.contains(o); } }

   @Override
   public boolean addAll(Collection<? extends E> c) {
      if (c == this) {
         throw new IllegalArgumentException();
      }
      boolean b = false;
      for (E e : c) {
         b |= this.add(e);
      }
      return b;
   }

   @Override public void clear() { synchronized (this.d) { this.d.clear(); this.count = 0; } }
   @Override public boolean removeIf(Predicate<? super E> f) { Objects.requireNonNull(f); boolean b = false; for (E e : this.snapshot()) { b |= f.test(e) && this.take(e); } return b; }
   @Override public boolean removeAll(Collection<?> c) { Objects.requireNonNull(c); return this.removeIf(c::contains); }
   @Override public boolean retainAll(Collection<?> c) { Objects.requireNonNull(c); return this.removeIf(e -> !c.contains(e)); }
   @Override public void forEach(Consumer<? super E> f) { this.snapshot().forEach(f); }
   @Override public Object[] toArray() { return this.snapshot().toArray(); }
   @Override public <T> T[] toArray(T[] a) { return this.snapshot().toArray(a); }
   @Override public String toString() { return this.snapshot().toString(); }
   @Override public Spliterator<E> spliterator() { return Spliterators.spliterator(this.snapshot(), Spliterator.ORDERED); }
   @Override public Iterator<E> iterator() { return this.walk(this.snapshot().iterator()); }
   @Override public Iterator<E> descendingIterator() { ArrayList<E> l = this.snapshot(); java.util.Collections.reverse(l); return this.walk(l.iterator()); }

   private Iterator<E> walk(Iterator<E> it) {
      return new Iterator<>() {
         private E last;

         @Override
         public boolean hasNext() {
            return it.hasNext();
         }

         @Override
         public E next() {
            return this.last = it.next();
         }

         @Override
         public void remove() {
            if (this.last == null) {
               throw new IllegalStateException();
            }
            LockedDeque.this.take(this.last);
            this.last = null;
         }
      };
   }
}
