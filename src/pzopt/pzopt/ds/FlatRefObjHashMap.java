package pzopt.ds;

/** FlatRefHashMap for maps whose keys are objects without a hashCode of their own (game objects, Class, registry entries): the same code with its OWN hashCode call site, which no String reaches. Exact for every key. */
public class FlatRefObjHashMap<K, V> extends FlatHashMap<K, V> {
   private static final long serialVersionUID = 1L;

   public FlatRefObjHashMap() {
   }

   public FlatRefObjHashMap(int capacity) {
      super(capacity);
   }

   public FlatRefObjHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FlatRefObjHashMap(java.util.Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   @Override
   FlatHashMap<K, V> blank(float load) {
      return new FlatRefObjHashMap<>(0, load);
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
      int h = ownHash(key);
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
      int h = ownHash(key);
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

   /** FlatHashMap.hash again: a method of this class, so the JIT's record of key classes is this class's own */
   private static int ownHash(Object key) {
      return key == NULL ? 0 : key.hashCode();
   }
}
