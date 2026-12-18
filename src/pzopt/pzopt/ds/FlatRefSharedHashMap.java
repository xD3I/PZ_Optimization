package pzopt.ds;

/** FlatRefHashMap whose hashCode call is the one inside java.util.Objects.hashCode, a call site the whole game shares: measures what the call site alone costs. */
public class FlatRefSharedHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatRefSharedHashMap() {
   }

   public FlatRefSharedHashMap(int capacity) {
      super(capacity);
   }

   public FlatRefSharedHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatRefSharedHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatRefSharedHashMap<>(0, load);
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
      int h = key == NULL ? 0 : java.util.Objects.hashCode(key);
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
      int h = key == NULL ? 0 : java.util.Objects.hashCode(key);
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
