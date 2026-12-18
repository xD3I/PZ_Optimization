package pzopt.ds;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import pzopt.Ds;

/**
 * A HashMap with Integer, Long or Short keys (one kind a map) whose {@code get} goes through a {@link NumTable}
 * of the same entries: no node, no compare of boxed keys. Iteration order, views and the type are the HashMap's. A removal through a
 * view is noticed by the size at the next write, and until then reads ask the HashMap; {@code Map.Entry.setValue} is not noticed (none of the
 * replaced maps' users do it). A read never writes: other threads may read while one thread writes, and see an entry whole or not at all.
 * {@code containsKey} is HashMap's own: an override would take the JIT's direct binding from every HashMap of the process.
 * Variants: "presized" and "indexed", a second HashMap / {@link IndexedHashMap} in the table's place. Writers lock: two at once would
 * put one key beside another's value in the table.
 */
public final class NumMap<K extends Number, V> extends HashMap<K, V> {
   private static final long serialVersionUID = 1L;
   private final int family, site;
   private final Class<K> kind;
   private final NumTable<V> table;
   private volatile HashMap<K, V> second;
   private volatile int entries; // the size the table stands for; differs from super.size() after a removal through a view, and inside a write
   private volatile boolean viewed; // a view was handed out: reads compare the sizes first

   public NumMap(Class<K> kind, int family, int site, int expected) {
      this.kind = kind;
      this.family = family;
      this.site = site;
      boolean presized = Ds.variant(family, "presized"), indexed = Ds.variant(family, "indexed");
      table = presized || indexed ? null : new NumTable<>(expected);
      second = presized ? new HashMap<>(Integer.highestOneBit(Math.max(4, expected) * 8 - 1), 0.25F) : indexed ? new IndexedHashMap<>() : null;
   }

   private void sync() {
      if (entries == super.size()) {
         return;
      }
      NumTable<V> t = table != null ? new NumTable<>(Math.max(8, super.size())) : null; // built aside, then taken over whole: readers ask the HashMap until entries says so
      HashMap<K, V> h = table != null ? null : second instanceof IndexedHashMap ? new IndexedHashMap<>() : new HashMap<>(16, 0.25F);
      for (Map.Entry<K, V> e : super.entrySet()) {
         if (e.getKey() != null && t == null) {
            h.put(e.getKey(), e.getValue());
         } else if (e.getKey() != null && e.getValue() != null) {
            t.put(e.getKey().longValue(), e.getValue());
         }
         if (Ds.CHECK) {
            Ds.extra(family, 1);
         }
      }
      if (t != null) {
         table.take(t);
      } else {
         second = h;
      }
      entries = super.size();
   }

   private void store(K key, V value) {
      if (Ds.CHECK) {
         Ds.extra(family, 1);
      }
      if (key == null) {
         entries = super.size();
         return; // asked of the HashMap
      }
      if (table != null) {
         if (value == null) {
            table.remove(key.longValue()); // a null answer asks the HashMap
         } else {
            table.put(key.longValue(), value);
         }
      } else {
         second.put(key, value);
      }
      entries = super.size(); // last: until then a reader asks the HashMap
   }

   private void drop(Object key) {
      if (kind.isInstance(key)) {
         if (table != null) {
            table.remove(((Number)key).longValue());
         } else {
            second.remove(key);
         }
      }
      entries = super.size();
   }

   private V after(K key, V result) {
      if (super.containsKey(key)) {
         store(key, super.get(key));
      } else {
         drop(key);
      }
      return result;
   }

   @Override
   public V get(Object key) {
      long t = Ds.COST ? Ds.costBegin(site) : 0L;
      V v;
      if (!kind.isInstance(key) || Ds.ALT && !Ds.on(family) || viewed && entries != super.size()) {
         v = super.get(key);
      } else {
         v = table != null ? table.get(((Number)key).longValue()) : second.get(key);
      }
      if (Ds.COST) {
         Ds.costEnd(site, t);
      }
      if (Ds.CHECK) {
         Ds.checkSame(family, super.get(key), v, "by id");
      }
      return v;
   }

   @Override
   public V getOrDefault(Object key, V other) {
      V v = get(key);
      return v != null || super.containsKey(key) ? v : other;
   }

   @Override
   public synchronized V put(K key, V value) {
      sync();
      V old = super.put(key, value);
      store(key, value);
      return old;
   }

   @Override
   public synchronized void putAll(Map<? extends K, ? extends V> m) {
      for (Map.Entry<? extends K, ? extends V> e : m.entrySet()) {
         put(e.getKey(), e.getValue());
      }
   }

   @Override
   public synchronized V putIfAbsent(K key, V value) {
      sync();
      return after(key, super.putIfAbsent(key, value));
   }

   @Override
   public synchronized V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
      sync();
      return after(key, super.computeIfAbsent(key, f));
   }

   @Override
   public synchronized V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      sync();
      return after(key, super.computeIfPresent(key, f));
   }

   @Override
   public synchronized V compute(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      sync();
      return after(key, super.compute(key, f));
   }

   @Override
   public synchronized V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      sync();
      return after(key, super.merge(key, value, f));
   }

   @Override
   public synchronized V replace(K key, V value) {
      sync();
      return after(key, super.replace(key, value));
   }

   @Override
   public synchronized boolean replace(K key, V a, V b) {
      sync();
      boolean r = super.replace(key, a, b);
      after(key, null);
      return r;
   }

   @Override
   public synchronized void replaceAll(BiFunction<? super K, ? super V, ? extends V> f) {
      sync(); // or an entry removed through a view would stay in the table once the sizes agree again
      super.replaceAll(f);
      for (Map.Entry<K, V> e : super.entrySet()) {
         store(e.getKey(), e.getValue());
      }
   }

   @Override
   public synchronized V remove(Object key) {
      sync();
      V old = super.remove(key);
      drop(key);
      return old;
   }

   @Override
   public synchronized boolean remove(Object key, Object value) {
      sync();
      boolean r = super.remove(key, value);
      if (r) {
         drop(key);
      }
      return r;
   }

   @Override
   public synchronized void clear() {
      super.clear();
      if (table != null) {
         table.clear();
      } else {
         second.clear();
      }
      entries = 0;
   }

   @Override
   public Object clone() {
      return new HashMap<>(this);
   }

   @Override
   public java.util.Set<K> keySet() {
      viewed = true;
      return super.keySet();
   }

   @Override
   public java.util.Collection<V> values() {
      viewed = true;
      return super.values();
   }

   @Override
   public java.util.Set<Map.Entry<K, V>> entrySet() {
      viewed = true;
      return super.entrySet();
   }
}
