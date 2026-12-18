package pzopt.ds;

/** FlatHashMap that first asks the 64-bit filter word in the map object: most absent keys are answered without reading the table. */
public class FlatFilterMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatFilterMap() {
   }

   public FlatFilterMap(int capacity) {
      super(capacity);
   }

   public FlatFilterMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatFilterMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatFilterMap<>(0, load);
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
         if (hash(k) == h && key.equals(k)) {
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
         if (hash(k) == h && key.equals(k)) {
            return (V)t[i + 1];
         }
         i = i + 2 & t.length - 1;
      }
   }
}
