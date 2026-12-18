package pzopt.ds;

/** FlatHashMap that compares the hash stored when the key was put in (one more array to read), so it also answers as HashMap does for a key whose hashCode changed since. */
public class FlatStoredHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatStoredHashMap() {
   }

   public FlatStoredHashMap(int capacity) {
      super(capacity);
   }

   public FlatStoredHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatStoredHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatStoredHashMap<>(0, load);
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
      int[] hs = this.hs;
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key && hs[i >> 1] == h) {
            return i;
         }
         if (k == null) {
            return -1;
         }
         if (hs[i >> 1] == h && key.equals(k)) {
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
      int[] hs = this.hs;
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key && hs[i >> 1] == h) {
            return (V)t[i + 1];
         }
         if (k == null) {
            return null;
         }
         if (hs[i >> 1] == h && key.equals(k)) {
            return (V)t[i + 1];
         }
         i = i + 2 & t.length - 1;
      }
   }
}
