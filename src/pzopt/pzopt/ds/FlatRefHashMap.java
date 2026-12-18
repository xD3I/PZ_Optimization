package pzopt.ds;

/** FlatHashMap that first walks the probe comparing references only, and only if that finds nothing walks it again with the stored hashes and equals: a hit by the same object and most misses make no call besides the key's hashCode. */
public class FlatRefHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatRefHashMap() {
   }

   public FlatRefHashMap(int capacity) {
      super(capacity);
   }

   public FlatRefHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatRefHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatRefHashMap<>(0, load);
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
      int start = h * GOLDEN >>> this.shift & -2;
      int i = start;
      Object k;
      while ((k = t[i]) != null) {
         if (k == key) {
            return i;
         }
         i = i + 2 & t.length - 1;
      }
      if (i == start) {
         return -1;
      }
      int[] hs = this.hs;
      for (i = start; (k = t[i]) != null; i = i + 2 & t.length - 1) {
         if (hs[i >> 1] == h && key.equals(k)) {
            return i;
         }
      }
      return -1;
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
      int start = h * GOLDEN >>> this.shift & -2;
      int i = start;
      Object k;
      while ((k = t[i]) != null) {
         if (k == key) {
            return (V)t[i + 1];
         }
         i = i + 2 & t.length - 1;
      }
      if (i == start) {
         return null;
      }
      int[] hs = this.hs;
      for (i = start; (k = t[i]) != null; i = i + 2 & t.length - 1) {
         if (hs[i >> 1] == h && key.equals(k)) {
            return (V)t[i + 1];
         }
      }
      return null;
   }
}
