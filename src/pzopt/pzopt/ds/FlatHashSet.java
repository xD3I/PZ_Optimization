package pzopt.ds;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.Spliterators;

/** A HashSet (by type) over a FlatHashMap: the same answers and the same iteration order, the superclass's own map stays empty. */
public class FlatHashSet<E> extends HashSet<E> {
   private static final long serialVersionUID = 1L;
   private static final Object PRESENT = new Object();
   private transient FlatHashMap<E, Object> map;

   public FlatHashSet() {
      super(1);
      this.map = new FlatHashMap<>();
   }

   public FlatHashSet(int capacity) {
      super(1);
      this.map = new FlatHashMap<>(capacity);
   }

   public FlatHashSet(int capacity, float load) {
      super(1);
      this.map = new FlatHashMap<>(capacity, load);
   }

   public FlatHashSet(Collection<? extends E> c) {
      super(1);
      this.map = new FlatHashMap<>((int)Math.ceil(Math.max(c.size(), 12) / 0.75)); // HashSet(Collection) of JDK 25: HashMap.newHashMap
      this.addAll(c);
   }

   @Override
   public Iterator<E> iterator() {
      return this.map.keySet().iterator();
   }

   @Override
   public int size() {
      return this.map.size();
   }

   @Override
   public boolean isEmpty() {
      return this.map.isEmpty();
   }

   @Override
   public boolean contains(Object o) {
      return this.map.get(o) != null;
   }

   @Override
   public boolean add(E e) {
      return this.map.put(e, PRESENT) == null;
   }

   @Override
   public boolean remove(Object o) {
      return this.map.remove(o) == PRESENT;
   }

   @Override
   public void clear() {
      this.map.clear();
   }

   @SuppressWarnings("unchecked")
   @Override
   public Object clone() {
      FlatHashSet<E> s = new FlatHashSet<>();
      s.map = (FlatHashMap<E, Object>)this.map.clone();
      return s;
   }

   @Override
   public Spliterator<E> spliterator() {
      return Spliterators.spliterator(this, Spliterator.DISTINCT);
   }

   @Override
   public Object[] toArray() {
      return this.toArray(new Object[this.size()]);
   }

   @SuppressWarnings("unchecked")
   @Override
   public <T> T[] toArray(T[] a) {
      int n = this.size();
      if (a.length < n) {
         a = Arrays.copyOf(a, n);
      }
      int i = 0;
      for (E e : this) {
         a[i++] = (T)e;
      }
      if (a.length > n) {
         a[n] = null;
      }
      return a;
   }

   private Object writeReplace() {
      HashSet<E> p = new HashSet<>();
      p.addAll(this);
      return p;
   }
}
