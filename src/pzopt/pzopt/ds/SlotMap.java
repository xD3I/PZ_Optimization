package pzopt.ds;

import java.util.AbstractMap;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import pzopt.Ds;

/**
 * dsStateParams: the parameters one AI state keeps on a character (StateMachineComponent's IdentityHashMap per state class) in an
 * array by the parameter's number among its state's parameters. A key without a number, or two keys with one number, turn the map back
 * into an IdentityHashMap, for good. The views (the network packet of a state writes {@code entrySet()}) are built from
 * the array into a new IdentityHashMap when they are asked for and are for reading; their order is by identity hash, as in stock, so it
 * differs from run to run in both. One thread at a time, as stock.
 */
public final class SlotMap<K, V> extends AbstractMap<K, V> {
   private static final Object NULL = new Object();
   private Object[] tab = new Object[16]; // key at 2 * (number - 1), its value behind it
   private int n;
   private boolean bypass;

   private IdentityHashMap<K, V> stock = Ds.KEEP ? new IdentityHashMap<>(32) : null; // without an alternation or a check made when a view or a foreign key needs it

   private static int slot(Object key) {
      return key instanceof OperandKey k ? k.dsSlot : 0;
   }

   private boolean useStock() {
      return bypass || Ds.ALT && !Ds.stateParamsOn();
   }

   @Override
   @SuppressWarnings("unchecked")
   public V get(Object key) {
      long t = Ds.COST ? Ds.costBegin(Ds.S_STATE_PARAMS) : 0L;
      V v;
      if (useStock()) {
         v = stock.get(key);
      } else {
         int i = (slot(key) - 1) * 2;
         Object[] a = tab;
         Object o = i >= 0 && i < a.length && a[i] == key ? a[i + 1] : null;
         v = o == NULL ? null : (V)o;
      }
      if (Ds.COST) {
         Ds.costEnd(Ds.S_STATE_PARAMS, t);
      }
      if (Ds.CHECK) {
         Ds.checkSame(Ds.F_STATE_PARAMS, stock.get(key), v, "state parameter");
      }
      return v;
   }

   @Override
   public boolean containsKey(Object key) {
      if (bypass) {
         return stock.containsKey(key);
      }
      int i = (slot(key) - 1) * 2;
      return i >= 0 && i < tab.length && tab[i] == key;
   }

   private void toStock() {
      if (!Ds.KEEP) {
         stock = copy();
      }
      bypass = true;
      tab = new Object[0];
   }

   @Override
   @SuppressWarnings("unchecked")
   public V put(K key, V value) {
      if (bypass) {
         return stock.put(key, value);
      }
      int i = (slot(key) - 1) * 2;
      if (i < 0 || i > 254 || i < tab.length && tab[i] != null && tab[i] != key) {
         toStock();
         return stock.put(key, value);
      }
      if (i >= tab.length) {
         tab = java.util.Arrays.copyOf(tab, Math.max(i + 2, tab.length * 2));
      }
      Object old = tab[i + 1];
      if (tab[i] == null) {
         tab[i] = key;
         n++;
      }
      tab[i + 1] = value == null ? NULL : value;
      if (Ds.KEEP) {
         stock.put(key, value);
      }
      return old == NULL ? null : (V)old;
   }

   @Override
   @SuppressWarnings("unchecked")
   public V remove(Object key) {
      if (bypass) {
         return stock.remove(key);
      }
      if (Ds.KEEP) {
         stock.remove(key);
      }
      int i = (slot(key) - 1) * 2;
      if (i < 0 || i >= tab.length || tab[i] != key) {
         return null;
      }
      Object old = tab[i + 1];
      tab[i] = tab[i + 1] = null;
      n--;
      return old == NULL ? null : (V)old;
   }

   @Override
   public void clear() {
      if (stock != null) {
         stock.clear();
      }
      if (n != 0) {
         java.util.Arrays.fill(tab, null);
         n = 0;
      }
   }

   @Override
   public int size() {
      return bypass ? stock.size() : n;
   }

   @Override
   public boolean isEmpty() {
      return size() == 0;
   }

   /** The array's entries in a new IdentityHashMap. */
   @SuppressWarnings("unchecked")
   private IdentityHashMap<K, V> copy() {
      IdentityHashMap<K, V> m = new IdentityHashMap<>(Math.max(4, n));
      for (int i = 0; i < tab.length; i += 2) {
         if (tab[i] != null) {
            m.put((K)tab[i], tab[i + 1] == NULL ? null : (V)tab[i + 1]);
         }
      }
      return m;
   }

   /** A map of its own per question: a read changes nothing here, so two threads may look at the views at once, as at an IdentityHashMap's. */
   private IdentityHashMap<K, V> view() {
      return bypass || Ds.KEEP ? stock : copy();
   }

   @Override
   public Set<Map.Entry<K, V>> entrySet() {
      return view().entrySet();
   }

   @Override
   public Set<K> keySet() {
      return view().keySet();
   }

   @Override
   public Collection<V> values() {
      return view().values();
   }

   @Override
   public void forEach(BiConsumer<? super K, ? super V> f) {
      view().forEach(f);
   }
}
