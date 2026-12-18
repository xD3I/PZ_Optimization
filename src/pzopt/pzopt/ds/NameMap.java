package pzopt.ds;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import pzopt.Ds;

/**
 * A HashMap with String keys whose lookups go to a {@link NameTable} beside it (identity first, a quarter full) and whose whole
 * walks can go over two arrays in the map's own iteration order ({@link #order}). Everything else, the views included, is the
 * HashMap's; every writer updates both, so order, null handling and Map behaviour are the stock map's.
 *
 * <p>Not covered: {@code Entry.setValue} and removals through a view or an iterator (no user of the replaced maps does either). A null key
 * or value turns the table off until the map is cleared. Writers lock (the HashMap underneath is no safer for it, the table beside it is: two writers at
 * once would put one name beside another's value). Readers take no lock: {@link #get} finds an entry whole or not yet, {@link #order} may be built by any reader.
 */
public final class NameMap<V> extends HashMap<String, V> {
   private static final long serialVersionUID = 1L;

   /** The entries in the HashMap's iteration order. */
   public static final class Order {
      public final String[] names;
      public final Object[] values;
      private final int version;

      Order(String[] names, Object[] values, int version) {
         this.version = version;
         this.names = names;
         this.values = values;
      }
   }

   private final int family, site;
   private final NameTable<V> table; // null with the variant
   private volatile HashMap<String, V> sized; // variant "presized": a second HashMap never more than a quarter full; "indexed": a second one behind IndexedHashMap
   private final boolean keep; // variant "direct": the table's array is held here too, a hit reads this map and the array, nothing between
   private volatile Object[] direct;
   private final boolean inOrder; // variant "inorder": callers ask in the order they filled the map, so the place after the last hit is tried first
   private int next;
   /**
    * Variants "solo" and "soloinorder": the HashMap under this object stays empty, the table alone holds the entries. Walks of {@link #entrySet} then go
    * in insertion order. For private maps whose only users ask, put, clear and walk without caring for the order. Anything else (a null key or
    * value, a removal, keySet, compute ...) first moves the entries into the HashMap, in insertion order, and the map is an ordinary NameMap from there on.
    * {@code containsKey} is the exception: it is HashMap's own (an override would take the JIT's direct binding of that method from every HashMap of
    * the process) and answers from the empty HashMap; the classes of the three solo families never ask it, DsContainersTest reads that off their bytecode.
    * A check run ({@link Ds#CHECK}) keeps the HashMap filled and compares; an alternation ignores the variant, it cannot leave one container unwritten.
    */
   private boolean solo, alone; // solo: size and walks come from the table; alone: and the HashMap is not written
   private boolean bypass;
   private Order order;
   private volatile int version; // one a change, raised after it: an order built while the map changed is not kept

   public NameMap(int family, int site, int expected) {
      this(family, site, expected, Ds.variant(family, "direct"));
   }

   NameMap(int family, int site, int expected, boolean direct) {
      this(family, site, expected, direct, Ds.variant(family, "inorder") || Ds.variant(family, "soloinorder"), Ds.variant(family, "solo") || Ds.variant(family, "soloinorder"));
   }

   NameMap(int family, int site, int expected, boolean direct, boolean inOrder, boolean solo) {
      this.family = family;
      this.keep = direct;
      this.site = site;
      boolean presized = Ds.variant(family, "presized");
      boolean indexed = Ds.variant(family, "indexed");
      this.table = presized || indexed ? null : new NameTable<>(expected);
      this.direct = direct ? this.table.array() : null;
      this.inOrder = inOrder && this.table != null;
      this.solo = solo && this.table != null && !Ds.ALT;
      this.alone = this.solo && !Ds.CHECK;
      this.sized = presized ? new HashMap<>(Integer.highestOneBit(Math.max(4, expected) * 8 - 1), 0.25F) : indexed ? new IndexedHashMap<>() : null;
   }

   @Override
   public V get(Object key) {
      long t = Ds.COST && site >= 0 ? Ds.costBegin(site) : 0L;
      V v;
      Object[] d = direct;
      if (d != null && key instanceof String s && (!Ds.ALT || Ds.on(family))) {
         v = NameTable.at(d, s);
         if (Ds.CHECK) {
            Ds.checkSame(family, super.get(key), v, s);
         }
      } else if (bypass || !(key instanceof String s) || Ds.ALT && !Ds.on(family)) {
         v = super.get(key);
      } else {
         v = inOrder ? nextInOrder(s) : table != null ? table.get(s) : sized.get(s);
         if (Ds.CHECK) {
            Ds.checkSame(family, super.get(key), v, s);
         }
      }
      if (Ds.COST && site >= 0) {
         Ds.costEnd(site, t);
      }
      return v;
   }

   private V nextInOrder(String s) {
      int i = table.placeFrom(s, next);
      if (i < 0) {
         return table.get(s);
      }
      next = i + 1;
      return table.valueAt(i);
   }

   /** The entries go into the HashMap; from here on it is written with the table. */
   private void together() {
      if (solo) {
         solo = false;
         if (alone) {
            alone = false;
            for (int i = 0, n = table.size(); i < n; i++) {
               super.put(table.nameAt(i), table.valueAt(i));
            }
         }
         version++;
      }
   }

   @Override
   public int size() {
      return solo ? table.size() : super.size();
   }

   @Override
   public boolean isEmpty() {
      return size() == 0;
   }

   @Override
   public java.util.Set<Map.Entry<String, V>> entrySet() {
      if (!solo) {
         return super.entrySet();
      }
      if (Ds.CHECK) {
         boolean same = super.size() == table.size();
         for (int i = 0; same && i < table.size(); i++) {
            same = super.get(table.nameAt(i)) == table.valueAt(i);
         }
         Ds.check(family, same, "solo walk", super.size(), table.size());
      }
      return new java.util.AbstractSet<>() {
         @Override
         public int size() {
            return NameMap.this.size();
         }

         @Override
         public java.util.Iterator<Map.Entry<String, V>> iterator() {
            return solo ? new Walk() : NameMap.super.entrySet().iterator();
         }
      };
   }

   private final class Walk implements java.util.Iterator<Map.Entry<String, V>> {
      private final int n = table.size();
      private int i;

      @Override
      public boolean hasNext() {
         return i < n;
      }

      @Override
      public Map.Entry<String, V> next() {
         if (!solo || table.size() != n) {
            throw new java.util.ConcurrentModificationException();
         }
         if (i >= n) {
            throw new java.util.NoSuchElementException();
         }
         String k = table.nameAt(i);
         return new java.util.AbstractMap.SimpleEntry<>(k, table.valueAt(i++)) {
            @Override
            public V setValue(V v) {
               NameMap.this.put(getKey(), v);
               return super.setValue(v);
            }
         };
      }
   }

   @Override
   public java.util.Set<String> keySet() {
      together();
      return super.keySet();
   }

   @Override
   public java.util.Collection<V> values() {
      together();
      return super.values();
   }

   @Override
   public boolean containsValue(Object value) {
      together();
      return super.containsValue(value);
   }

   @Override
   public void forEach(java.util.function.BiConsumer<? super String, ? super V> f) {
      together();
      super.forEach(f);
   }

   @Override
   public V getOrDefault(Object key, V other) {
      V v = get(key);
      return v != null || bypass && containsKey(key) ? v : other;
   }

   /** The value under {@code name}, asked first at insertion place {@code i} (two maps filled in the same order line up). */
   public V getNear(int i, String name) {
      if (!bypass && table != null && i < table.size() && table.nameAt(i) == name) {
         return table.valueAt(i);
      }
      return get(name);
   }

   /** The entries in iteration order; stays valid until the next change of the map. */
   public Order order() {
      Order o = order;
      if (o == null || o.version != version) {
         int at = version;
         String[] k = new String[size()];
         Object[] v = new Object[k.length];
         int n = 0;
         if (solo) {
            for (; n < k.length; n++) {
               k[n] = table.nameAt(n);
               v[n] = table.valueAt(n);
            }
            return order = new Order(k, v, at);
         }
         for (Map.Entry<String, V> e : super.entrySet()) {
            k[n] = e.getKey() == null ? null : e.getKey().intern();
            v[n++] = e.getValue();
         }
         order = o = new Order(k, v, at);
      }
      return o;
   }

   private void changed(String key, V value) {
      if (Ds.CHECK && !solo) {
         Ds.extra(family, 1);
      }
      if (key == null || value == null) {
         bypass = true;
         direct = null;
      } else if (!bypass) {
         if (table != null) {
            table.put(key, value);
            if (keep) {
               direct = table.array();
            }
         } else {
            sized.put(key, value);
         }
      }
      version++;
   }

   private void reload() {
      NameTable<V> t = table != null ? table.fresh() : null; // built aside: a racing reader never meets a half filled one
      HashMap<String, V> h = table != null ? null : sized instanceof IndexedHashMap ? new IndexedHashMap<>() : new HashMap<>(256, 0.25F);
      boolean odd = false;
      for (Map.Entry<String, V> e : super.entrySet()) {
         if (e.getKey() == null || e.getValue() == null) {
            odd = true;
         } else if (t != null) {
            t.put(e.getKey(), e.getValue());
         } else {
            h.put(e.getKey(), e.getValue());
         }
         if (Ds.CHECK) {
            Ds.extra(family, 1);
         }
      }
      if (odd) {
         bypass = true;
         direct = null;
      }
      if (t != null) {
         table.take(t);
      } else {
         sized = h;
      }
      if (super.isEmpty()) {
         bypass = false; // only then: a reader that sees it early may still hold the old table, which was not kept up while bypassed
      }
      if (keep && !bypass) {
         direct = table.array();
      }
      version++;
   }

   @Override
   public synchronized V put(String key, V value) {
      if (solo && (key == null || value == null)) {
         together();
      }
      if (alone) {
         V old = table.get(key);
         changed(key, value);
         return old;
      }
      V old = super.put(key, value);
      changed(key, value);
      return old;
   }

   @Override
   public synchronized void putAll(Map<? extends String, ? extends V> m) {
      together();
      super.putAll(m);
      reload();
   }

   @Override
   public synchronized V putIfAbsent(String key, V value) {
      together();
      V old = super.putIfAbsent(key, value);
      reload();
      return old;
   }

   @Override
   public synchronized V remove(Object key) {
      together();
      V old = super.remove(key);
      reload();
      return old;
   }

   @Override
   public synchronized boolean remove(Object key, Object value) {
      together();
      boolean r = super.remove(key, value);
      reload();
      return r;
   }

   @Override
   public synchronized V replace(String key, V value) {
      together();
      V old = super.replace(key, value);
      reload();
      return old;
   }

   @Override
   public synchronized boolean replace(String key, V a, V b) {
      together();
      boolean r = super.replace(key, a, b);
      reload();
      return r;
   }

   @Override
   public synchronized void replaceAll(BiFunction<? super String, ? super V, ? extends V> f) {
      together();
      super.replaceAll(f);
      reload();
   }

   @Override
   public synchronized V computeIfAbsent(String key, Function<? super String, ? extends V> f) {
      together();
      V v = super.computeIfAbsent(key, f);
      reload();
      return v;
   }

   @Override
   public synchronized V computeIfPresent(String key, BiFunction<? super String, ? super V, ? extends V> f) {
      together();
      V v = super.computeIfPresent(key, f);
      reload();
      return v;
   }

   @Override
   public synchronized V compute(String key, BiFunction<? super String, ? super V, ? extends V> f) {
      together();
      V v = super.compute(key, f);
      reload();
      return v;
   }

   @Override
   public synchronized V merge(String key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      together();
      V v = super.merge(key, value, f);
      reload();
      return v;
   }

   @Override
   public synchronized void clear() {
      if (!alone) {
         super.clear();
      }
      reload();
   }

   @Override
   public Object clone() {
      NameMap<V> m = new NameMap<>(family, site, Math.max(4, size()));
      m.putAll(this);
      return m;
   }
}
