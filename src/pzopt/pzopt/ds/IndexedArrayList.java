package pzopt.ds;

import java.util.ArrayList;
import java.util.Collection;

/**
 * A FastArrayList that answers contains from a hashed copy of its members once the list is long enough and searched often enough.
 * The copy is tied to modCount (every structural change of ArrayList bumps it) and to set(), so a write drops it and the next
 * searches scan until WAIT searches have passed again. Keys that override equals always scan.
 */
public class IndexedArrayList<E> extends FastArrayList<E> {
   private static final long serialVersionUID = 1L;
   private static final int MIN_SIZE = 24;

   /** Built by a reader, so it is one immutable object: several threads may search a list nobody writes. */
   private record Members(IdMap<Object, Object> set, int stamp) {
   }

   private transient Members members;
   /** Elements scanned since the last structural change: the copy is built when that work has passed the cost of building it. */
   private transient int scanned;
   private transient int scanStamp;
   /** A subList writes through set / replaceAll straight into ArrayList's array without a trace: from then on searches scan. */
   private transient boolean subbed;

   public IndexedArrayList() {
   }

   public IndexedArrayList(int capacity) {
      super(capacity);
   }

   public IndexedArrayList(Collection<? extends E> c) {
      super(c);
   }

   @Override
   public boolean contains(Object o) {
      int n = this.size();
      if (n < MIN_SIZE || this.subbed || o == null || !Scan.byReference(o)) {
         return super.contains(o);
      }
      Members have = this.members;
      if (have != null && have.stamp == this.modCount) {
         return have.set.containsKey(o);
      }
      if (this.scanStamp != this.modCount) {
         this.scanStamp = this.modCount;
         this.scanned = 0;
      }
      if ((this.scanned += n) > n * 16) {
         IdMap<Object, Object> m = new IdMap<>(n);
         for (int i = 0; i < n; i++) {
            E e = this.get(i);
            if (e != null) {
               m.put(e, e);
            }
         }
         this.members = new Members(m, this.modCount);
         return m.containsKey(o);
      }
      return super.contains(o);
   }

   @Override
   public E set(int i, E e) {
      this.members = null;
      return super.set(i, e);
   }

   @Override
   public java.util.List<E> subList(int from, int to) {
      this.subbed = true;
      this.members = null;
      return super.subList(from, to);
   }

   @Override
   public Object clone() {
      IndexedArrayList<?> c = (IndexedArrayList<?>)super.clone();
      c.members = null;
      return c;
   }
}
