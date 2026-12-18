package pzopt.ds;

/** FlatRefHashMap that asks for String first: a String's hash is then read without a virtual call whatever other key classes the JIT has seen, every other class goes through the call site inside java.util.Objects.hashCode. */
public class FlatRefTypedHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatRefTypedHashMap() {
   }

   public FlatRefTypedHashMap(int capacity) {
      super(capacity);
   }

   public FlatRefTypedHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatRefTypedHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatRefTypedHashMap<>(0, load);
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
      int h = key instanceof String str ? str.hashCode() : key == NULL ? 0 : java.util.Objects.hashCode(key);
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
      int h = key instanceof String str ? str.hashCode() : key == NULL ? 0 : java.util.Objects.hashCode(key);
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
