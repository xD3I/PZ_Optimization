package pzopt.ds;

/** NOT EXACT, for measuring only: FlatHashMap without the comparison of hash codes before equals. A key class with equals but no hashCode gets answers HashMap does not give. */
public class FlatNoHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatNoHashMap() {
   }

   public FlatNoHashMap(int capacity) {
      super(capacity);
   }

   public FlatNoHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatNoHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatNoHashMap<>(0, load);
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
