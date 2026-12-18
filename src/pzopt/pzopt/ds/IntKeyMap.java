package pzopt.ds;

import java.util.HashMap;
import java.util.Map;
import pzopt.Ds;

/**
 * A HashMap with Integer keys that are small numbers (GL names, player and object ids): {@code get} of a key in
 * 0..{@value #MAX} reads an array beside the map, {@link #at} does so without a boxed key. Order, views, {@code containsKey} and every other method are the
 * HashMap's; the writers the replaced maps use (put, remove, clear, putAll) update both and lock. Racing readers see what they would
 * have seen of the HashMap.
 */
public final class IntKeyMap<V> extends HashMap<Integer, V> {
   private static final long serialVersionUID = 1L;
   private static final int MAX = 65535;
   private final int family, site;
   private volatile Object[] a = new Object[64];
   private final HashMap<Integer, V> sized; // variant "presized": a second HashMap never more than a quarter full

   public IntKeyMap(int family, int site) {
      this.family = family;
      this.site = site;
      this.sized = Ds.variant(family, "presized") ? new HashMap<>(256, 0.25F) : Ds.variant(family, "indexed") ? new IndexedHashMap<>() : null;
   }

   /** {@code get(Integer.valueOf(key))} without the box. */
   @SuppressWarnings("unchecked")
   public V at(int key) {
      long t = Ds.COST && site >= 0 ? Ds.costBegin(site) : 0L;
      V v;
      if (key < 0 || key > MAX || Ds.ALT && !Ds.on(family)) {
         v = super.get(key);
      } else if (sized != null) {
         v = sized.get(key);
      } else {
         Object[] x = a;
         v = key < x.length ? (V)x[key] : null;
         if (Ds.CHECK) {
            Ds.checkSame(family, super.get(key), v, "by number");
         }
      }
      if (Ds.COST && site >= 0) {
         Ds.costEnd(site, t);
      }
      return v;
   }

   @Override
   public V get(Object key) {
      return key instanceof Integer i ? at(i) : super.get(key);
   }

   @Override
   public V getOrDefault(Object key, V other) {
      V v = get(key);
      return v != null || super.containsKey(key) ? v : other;
   }

   private void store(Integer key, V value) {
      if (Ds.CHECK) {
         Ds.extra(family, 1);
      }
      if (key == null || key < 0 || key > MAX) {
         return;
      }
      if (sized != null) {
         if (value == null) {
            sized.remove(key);
         } else {
            sized.put(key, value);
         }
         return;
      }
      Object[] x = a;
      if (key >= x.length) {
         if (value == null) {
            return;
         }
         x = java.util.Arrays.copyOf(x, Math.max(key + 1, x.length * 2));
      }
      x[key] = value;
      a = x;
   }

   @Override
   public synchronized V put(Integer key, V value) {
      V old = super.put(key, value);
      store(key, value);
      return old;
   }

   @Override
   public synchronized void putAll(Map<? extends Integer, ? extends V> m) {
      for (Map.Entry<? extends Integer, ? extends V> e : m.entrySet()) {
         put(e.getKey(), e.getValue());
      }
   }

   @Override
   public synchronized V remove(Object key) {
      V old = super.remove(key);
      if (key instanceof Integer i) {
         store(i, null);
      }
      return old;
   }

   @Override
   public synchronized void clear() {
      super.clear();
      if (sized != null) {
         sized.clear();
      }
      a = new Object[64];
   }
}
