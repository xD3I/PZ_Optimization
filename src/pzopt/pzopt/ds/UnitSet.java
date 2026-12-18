package pzopt.ds;

/** Up to 16 objects by identity with their insertion number (texture units of a run): a scan of a small array, cleared by its count. */
public final class UnitSet {
   private final Object[] a = new Object[16];
   private int n;

   public int size() {
      return n;
   }

   /** The object's number, -1 when it is not in. */
   public int of(Object o) {
      Object[] t = a;
      for (int i = n - 1; i >= 0; i--) { // the last ones first: neighbours in a run repeat
         if (t[i] == o) {
            return i;
         }
      }
      return -1;
   }

   public int add(Object o) {
      a[n] = o;
      return n++;
   }

   public void clear() {
      n = 0;
   }

   /** Drops the references as well. */
   public void release() {
      java.util.Arrays.fill(a, null);
      n = 0;
   }
}
