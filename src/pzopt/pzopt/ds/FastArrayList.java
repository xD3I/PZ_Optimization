package pzopt.ds;

import java.util.ArrayList;
import java.util.Collection;

/**
 * An ArrayList (by type, storage and every structural method) whose searches avoid the shared o.equals(element) call: contains,
 * indexOf, lastIndexOf and remove(Object) compare by reference when the key's class does not override equals (pzopt.ds.Scan).
 */
public class FastArrayList<E> extends ArrayList<E> {
   private static final long serialVersionUID = 1L;

   public FastArrayList() {
   }

   public FastArrayList(int capacity) {
      super(capacity);
   }

   public FastArrayList(Collection<? extends E> c) {
      super(c);
   }

   @Override
   public int indexOf(Object o) {
      if (o == null || !Scan.byReference(o)) {
         return super.indexOf(o);
      }
      for (int i = 0, n = this.size(); i < n; i++) {
         if (this.get(i) == o) {
            return i;
         }
      }
      return -1;
   }

   @Override
   public int lastIndexOf(Object o) {
      if (o == null || !Scan.byReference(o)) {
         return super.lastIndexOf(o);
      }
      for (int i = this.size() - 1; i >= 0; i--) {
         if (this.get(i) == o) {
            return i;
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
      if (o == null || !Scan.byReference(o)) {
         return super.remove(o);
      }
      int i = this.indexOf(o);
      if (i < 0) {
         return false;
      }
      this.remove(i);
      return true;
   }
}
