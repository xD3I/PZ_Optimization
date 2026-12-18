package pzopt.ds;

/** NOT EXACT, for measuring only: FlatNoHashMap with the filter word. */
public class FlatNoHashFilterMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatNoHashFilterMap() {
   }

   public FlatNoHashFilterMap(int capacity) {
      super(capacity);
   }

   public FlatNoHashFilterMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatNoHashFilterMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatNoHashFilterMap<>(0, load);
   }

   @Override
   int find(Object key) {
      Object[] t = this.tab;
      if (t == null) {
         return -1;
      }
      if (key == null) {
         key = NULL;
      }
      int h = hash(key);
      if ((this.bits >>> (h * GOLDEN >>> 26) & 1L) == 0L) {
         return -1;
      }
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key) {
            return i;
         }
         if (k == null) {
            return -1;
         }
         if (key.equals(k)) {
            return i;
         }
         i = i + 2 & t.length - 1;
      }
   }

   @SuppressWarnings("unchecked")
   @Override
   public V get(Object key) {
      Object[] t = this.tab;
      if (t == null) {
         return this.plain == null ? null : this.plain.get(key);
      }
      if (key == null) {
         key = NULL;
      }
      int h = hash(key);
      if ((this.bits >>> (h * GOLDEN >>> 26) & 1L) == 0L) {
         return null;
      }
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key) {
            return (V)t[i + 1];
         }
         if (k == null) {
            return null;
         }
         if (key.equals(k)) {
            return (V)t[i + 1];
         }
         i = i + 2 & t.length - 1;
      }
   }
}
