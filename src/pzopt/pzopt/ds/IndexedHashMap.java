package pzopt.ds;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A HashMap whose get / containsKey go through a flat side index of its own nodes. Everything else, the iteration order
 * included, is java.util.HashMap's: every write still happens in the superclass, so the type can stand in for a HashMap that
 * Lua, mods or a save walk.
 *
 * The index maps key -> Map.Entry (the node itself), so Entry.setValue and put on a present key need no index update. It is
 * dropped whenever the size moved (a view or iterator removed something, a put added something) and rebuilt after REBUILD
 * lookups without a structural change, so it only exists for maps that are filled and then read.
 */
public class IndexedHashMap<K, V> extends HashMap<K, V> {
   private static final long serialVersionUID = 1L;
   private static final int GOLDEN = 0x9E3779B9;

   /** Built by a reader, so it is one immutable object: several threads may read a map nobody writes. */
   private static final class Index {
      final Object[] t;
      final int shift;
      final int size;
      final int writes;

      Index(Object[] t, int shift, int size, int writes) {
         this.writes = writes;
         this.t = t;
         this.shift = shift;
         this.size = size;
      }
   }

   private transient Index idx;
   private transient int reads;
   private transient volatile int writes; // raised after every change of the size: an index built while the map changed is not used
   private transient int known; // the size at the last write

   public IndexedHashMap() {
   }

   public IndexedHashMap(int capacity) {
      super(capacity);
   }

   public IndexedHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public IndexedHashMap(Map<? extends K, ? extends V> m) {
      super(m);
   }


   @SuppressWarnings("unchecked")
   @Override
   public V get(Object key) {
      Index x = this.idx;
      if (x != null && x.writes == this.writes && x.size == this.size() && key != null) {
         Object[] t = x.t;
         int m = t.length - 1;
         int h = key.hashCode();
         int i = h * GOLDEN >>> x.shift << 1;
         while (true) {
            Object k = t[i & m];
            if (k == key || k != null && k.hashCode() == h && key.equals(k)) {
               return ((Map.Entry<K, V>)t[i + 1 & m]).getValue();
            }
            if (k == null) {
               return null;
            }
            i += 2;
         }
      }
      return this.slowGet(key);
   }

   private V slowGet(Object key) {
      if (key != null && ++this.reads > this.size() * 2 + 16) {
         this.build();
      }
      return super.get(key);
   }

   @Override
   public boolean containsKey(Object key) {
      return this.get(key) != null || super.containsKey(key);
   }

   private void build() {
      int w = this.writes;
      int n = this.size();
      int slots = StrMap.slotsFor(n);
      Object[] t = new Object[slots << 1];
      int m = t.length - 1;
      int s = Integer.numberOfLeadingZeros(slots) + 1;
      int left = n;
      java.util.Iterator<Map.Entry<K, V>> it = super.entrySet().iterator();
      while (true) {
         Map.Entry<K, V> e;
         try {
            if (!it.hasNext()) {
               break;
            }
            e = it.next();
         } catch (java.util.ConcurrentModificationException | java.util.NoSuchElementException x) {
            return; // another thread writes: a get must not throw here, HashMap's does not
         }
         if (--left < 0) {
            return; // grown meanwhile: t has no room for more
         }
         Object k = e.getKey();
         if (k != null) {
            int i = k.hashCode() * GOLDEN >>> s << 1;
            while (t[i] != null) {
               i = i + 2 & m;
            }
            t[i] = k;
            t[i + 1] = e;
         }
      }
      this.idx = new Index(t, s, n, w);
      this.reads = 0;
   }

   /** Called before and after every write that can add a key: a size that moved since the index was built drops it. */
   private void check() {
      int n = this.size();
      if (this.known != n) {
         this.known = n;
         this.writes++;
         this.idx = null;
         this.reads = 0;
      }
   }

   @Override
   public V put(K key, V value) {
      this.check();
      V v = super.put(key, value);
      this.check();
      return v;
   }

   @Override
   public void putAll(Map<? extends K, ? extends V> m) {
      this.check();
      super.putAll(m);
      this.check();
   }

   @Override
   public V putIfAbsent(K key, V value) {
      this.check();
      V v = super.putIfAbsent(key, value);
      this.check();
      return v;
   }

   @Override
   public V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
      this.check();
      V v = super.computeIfAbsent(key, f);
      this.check();
      return v;
   }

   @Override
   public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      this.check();
      V v = super.computeIfPresent(key, f);
      this.check();
      return v;
   }

   @Override
   public V compute(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      this.check();
      V v = super.compute(key, f);
      this.check();
      return v;
   }

   @Override
   public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      this.check();
      V v = super.merge(key, value, f);
      this.check();
      return v;
   }

   @Override
   public V remove(Object key) {
      this.check();
      V v = super.remove(key);
      this.check();
      return v;
   }

   @Override
   public boolean remove(Object key, Object value) {
      this.check();
      boolean b = super.remove(key, value);
      this.check();
      return b;
   }

   @Override
   public void clear() {
      super.clear();
      this.known = 0;
      this.writes++;
      this.idx = null;
      this.reads = 0;
   }

   @Override
   @SuppressWarnings("unchecked")
   public Object clone() {
      IndexedHashMap<K, V> c = (IndexedHashMap<K, V>)super.clone();
      c.idx = null;
      c.reads = 0;
      return c;
   }
}
