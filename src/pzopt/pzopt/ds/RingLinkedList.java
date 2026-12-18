package pzopt.ds;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.ListIterator;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * A LinkedList (by type) whose elements live in a GapArrayList: get(i) is an array load instead of a walk, the ends stay O(1), no node
 * per element. An insertion or removal in the middle moves the shorter side of the array. The superclass stays empty.
 */
public class RingLinkedList<E> extends LinkedList<E> {
   private static final long serialVersionUID = 1L;
   private transient GapArrayList<E> l = new GapArrayList<>();

   public RingLinkedList() {
   }

   public RingLinkedList(Collection<? extends E> c) {
      this.l.addAll(c);
   }

   private E first() {
      return this.l.isEmpty() ? null : this.l.get(0);
   }

   private E last() {
      return this.l.isEmpty() ? null : this.l.get(this.l.size() - 1);
   }

   @Override public E getFirst() { return this.l.getFirst(); }
   @Override public E getLast() { return this.l.getLast(); }
   @Override public E removeFirst() { return this.l.removeFirst(); }
   @Override public E removeLast() { return this.l.removeLast(); }
   @Override public void addFirst(E e) { this.l.add(0, e); }
   @Override public void addLast(E e) { this.l.add(e); }
   @Override public boolean contains(Object o) { return this.l.contains(o); }
   @Override public int size() { return this.l.size(); }
   @Override public boolean isEmpty() { return this.l.isEmpty(); }
   @Override public boolean add(E e) { return this.l.add(e); }
   @Override public boolean remove(Object o) { return this.l.remove(o); }
   @Override public boolean addAll(Collection<? extends E> c) { return this.l.addAll(c); }
   @Override public boolean addAll(int i, Collection<? extends E> c) { return this.l.addAll(i, c); }
   @Override public void clear() { this.l.clear(); }
   @Override public E get(int i) { return this.l.get(i); }
   @Override public E set(int i, E e) { return this.l.set(i, e); }
   @Override public void add(int i, E e) { this.l.add(i, e); }
   @Override public E remove(int i) { return this.l.remove(i); }
   @Override public int indexOf(Object o) { return this.l.indexOf(o); }
   @Override public int lastIndexOf(Object o) { return this.l.lastIndexOf(o); }
   @Override public E peek() { return this.first(); }
   @Override public E element() { return this.l.getFirst(); }
   @Override public E poll() { return this.l.isEmpty() ? null : this.l.remove(0); }
   @Override public E remove() { return this.l.removeFirst(); }
   @Override public boolean offer(E e) { return this.l.add(e); }
   @Override public boolean offerFirst(E e) { this.l.add(0, e); return true; }
   @Override public boolean offerLast(E e) { return this.l.add(e); }
   @Override public E peekFirst() { return this.first(); }
   @Override public E peekLast() { return this.last(); }
   @Override public E pollFirst() { return this.poll(); }
   @Override public E pollLast() { return this.l.isEmpty() ? null : this.l.remove(this.l.size() - 1); }
   @Override public void push(E e) { this.l.add(0, e); }
   @Override public E pop() { return this.l.removeFirst(); }
   @Override public boolean removeFirstOccurrence(Object o) { return this.l.remove(o); }

   @Override
   public boolean removeLastOccurrence(Object o) {
      int i = this.l.lastIndexOf(o);
      if (i < 0) {
         return false;
      }
      this.l.remove(i);
      return true;
   }

   @Override public Iterator<E> iterator() { return this.l.iterator(); }
   @Override public ListIterator<E> listIterator() { return this.l.listIterator(0); }
   @Override public ListIterator<E> listIterator(int i) { return this.l.listIterator(i); }

   @Override
   public Iterator<E> descendingIterator() {
      ListIterator<E> it = this.l.listIterator(this.l.size());
      return new Iterator<>() {
         @Override public boolean hasNext() { return it.hasPrevious(); }
         @Override public E next() { return it.previous(); }
         @Override public void remove() { it.remove(); }
      };
   }

   @Override public Object[] toArray() { return this.l.toArray(); }
   @Override public <T> T[] toArray(T[] a) { return this.l.toArray(a); }
   @Override public Spliterator<E> spliterator() { return this.l.spliterator(); }
   @Override public void forEach(Consumer<? super E> f) { this.l.forEach(f); }
   @Override public boolean removeIf(Predicate<? super E> f) { return this.l.removeIf(f); }
   @Override public boolean removeAll(Collection<?> c) { return this.l.removeAll(c); }
   @Override public boolean retainAll(Collection<?> c) { return this.l.retainAll(c); }
   @Override public void replaceAll(UnaryOperator<E> f) { this.l.replaceAll(f); }
   @Override public void sort(Comparator<? super E> c) { this.l.sort(c); }
   @Override public java.util.List<E> subList(int from, int to) { return this.l.subList(from, to); }
   @Override public boolean equals(Object o) { return o == this || this.l.equals(o); }
   @Override public int hashCode() { return this.l.hashCode(); }
   @Override public Object clone() { return new RingLinkedList<>(this); }
   @Override public LinkedList<E> reversed() { return new RingLinkedList<>(this.l.reversed()); }
   private Object writeReplace() { return new LinkedList<>(Arrays.asList(this.l.toArray())); }
}
