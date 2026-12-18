package pzopt;

import zombie.iso.IsoMovingObject;

/**
 * {@code dsObjectList}: the cell's moving-object set with its elements in its own iteration order beside it, kept while (version, size)
 * stands. A class of its own, so that a game with the key off never loads a HashSet subclass that overrides {@code iterator} or
 * {@code toArray} (the first one takes the JIT's direct binding of that method from every HashSet of the process).
 */
public final class CellObjectSetOrdered extends CellObjectSet {
   private static final long serialVersionUID = 1L;

   private static final class Order {
      final IsoMovingObject[] a;
      final int version;

      Order(IsoMovingObject[] a, int version) {
         this.a = a;
         this.version = version;
      }
   }

   private transient volatile Order order; // replaced as a whole; any thread that walks may build it

   /**
    * The same elements in the same order as HashSet's iterator, from an array that is built by one walk of the set after it
    * changed. A change during the walk raises ConcurrentModificationException at the next {@code next()}, as HashSet's does;
    * {@code remove()} removes from the set and the walk goes on.
    */
   @Override
   public java.util.Iterator<IsoMovingObject> iterator() {
      boolean on = Ds.objectListOn();
      if (Ds.COST && Ds.OBJECT_LIST) {
         long t = Ds.costBegin(Ds.S_OBJECT_LIST);
         if (t != 0L) { // a whole walk timed with nothing in it
            java.util.Iterator<IsoMovingObject> it = on ? new Walk(current()) : super.iterator();
            int h = 0;
            while (it.hasNext()) {
               h += it.next() != null ? 1 : 0;
            }
            Ds.costEnd(Ds.S_OBJECT_LIST, t);
            sink = h;
         }
      }
      return on ? new Walk(current()) : super.iterator();
   }

   // toArray does not ask iterator(): the same array, in the same order. stream() stays HashSet's walk (two callers: the debug window and the statistics' animal count)

   @Override
   public Object[] toArray() {
      if (!Ds.objectListOn()) {
         return super.toArray();
      }
      IsoMovingObject[] a = current().a; // its own length, not a second look at size()
      return java.util.Arrays.copyOf(a, a.length, Object[].class);
   }

   @Override
   @SuppressWarnings("unchecked")
   public <T> T[] toArray(T[] to) {
      if (!Ds.objectListOn()) {
         return super.toArray(to);
      }
      IsoMovingObject[] a = current().a;
      if (to.length < a.length) {
         return (T[])java.util.Arrays.copyOf(a, a.length, to.getClass());
      }
      System.arraycopy(a, 0, to, 0, a.length);
      if (to.length > a.length) {
         to[a.length] = null;
      }
      return to;
   }

   static int sink;

   private Order current() {
      Order o = order;
      if (o == null || o.version != version || o.a.length != size()) {
         int v = version;
         java.util.ArrayList<IsoMovingObject> l = new java.util.ArrayList<>(size() + 1);
         for (java.util.Iterator<IsoMovingObject> it = super.iterator(); it.hasNext();) {
            l.add(it.next());
         }
         if (Ds.CHECK) {
            Ds.extra(Ds.F_OBJECT_LIST, l.size());
         }
         order = o = new Order(l.toArray(new IsoMovingObject[0]), v);
      }
      if (Ds.CHECK) {
         int i = 0;
         boolean same = o.a.length == size();
         for (java.util.Iterator<IsoMovingObject> it = super.iterator(); same && it.hasNext();) {
            same = it.next() == o.a[i++];
         }
         Ds.check(Ds.F_OBJECT_LIST, same, "walk order", size(), o.a.length);
      }
      return o;
   }

   private final class Walk implements java.util.Iterator<IsoMovingObject> {
      private final IsoMovingObject[] a;
      private final int v;
      private int i;
      private java.util.Iterator<IsoMovingObject> stock; // from the first remove() on: HashSet's own iterator, at the same place

      Walk(Order o) {
         a = o.a;
         v = o.version;
      }

      @Override
      public boolean hasNext() {
         return stock != null ? stock.hasNext() : i < a.length;
      }

      @Override
      public IsoMovingObject next() {
         if (stock != null) {
            return stock.next();
         }
         if (version != v || size() != a.length) {
            throw new java.util.ConcurrentModificationException();
         }
         if (i >= a.length) {
            throw new java.util.NoSuchElementException();
         }
         return a[i++];
      }

      /**
       * HashSet's iterator takes an entry out without moving the root of a bucket that has become a tree to its front; HashSet.remove
       * moves it, and what remains is then walked in another order. So the removal, and the walk after it, are HashSet's own.
       */
      @Override
      public void remove() {
         if (stock == null) {
            if (i == 0) {
               throw new IllegalStateException();
            }
            if (version != v || size() != a.length) {
               throw new java.util.ConcurrentModificationException();
            }
            java.util.Iterator<IsoMovingObject> it = CellObjectSetOrdered.super.iterator();
            for (int k = 0; k < i; k++) {
               it.next();
            }
            stock = it;
         }
         stock.remove();
      }
   }
}
