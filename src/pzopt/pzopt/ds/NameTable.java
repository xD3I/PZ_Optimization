package pzopt.ds;

/**
 * String -> value for a few dozen names that the callers ask with literals (shader parameters, uniforms, tile properties,
 * a vehicle part's Lua functions). Open addressing in one interleaved array (name, value), at most a quarter full; a name is
 * compared by reference first and by equals only when the references differ, and stored names are interned, so a literal hits on
 * one compare. The names and values also stand in insertion order in two arrays ({@link #nameAt}, {@link #valueAt}), so two tables
 * filled by the same code line up by position.
 *
 * <p>Same answers as a HashMap for get / put / size with non-null names; there is no removal and no Map view. One writer at a time (NameMap
 * locks); {@link #get} may run beside it: it finds an entry whole or not yet, never another name's value.
 */
public final class NameTable<V> {
   private volatile Object[] tab; // a new one is filled before it is stored
   private String[] names;
   private Object[] vals;
   private int n;
   private int near; // put: the place after the last replaced name (a second fill comes in the order of the first)
   private final boolean intern;

   public NameTable(int expected) {
      this(expected, true);
   }

   /** Without {@code intern} the names are kept as they come: for tables that callers ask with the same few objects, or with fresh ones every time. */
   public NameTable(int expected, boolean intern) {
      this.intern = intern;
      tab = new Object[2 * Integer.highestOneBit(Math.max(4, expected) * 8 - 1)];
      names = new String[Math.max(4, expected)];
      vals = new Object[names.length];
   }

   private static int start(String k, int m) {
      int h = k.hashCode();
      return (h ^ h >>> 15) << 1 & m;
   }

   public V get(String name) {
      return at(tab, name);
   }

   /** The array lookups read; another one after a put that grows it. */
   Object[] array() {
      return tab;
   }

   @SuppressWarnings("unchecked")
   static <V> V at(Object[] t, String name) {
      if (name == null) {
         return null;
      }
      int m = t.length - 2;
      for (int i = start(name, m);; i = i + 2 & m) {
         Object k = t[i];
         if (k == name) {
            Object v = t[i + 1];
            return (V)(v != null ? v : late(t, i));
         }
         if (k == null) {
            return null;
         }
         if (name.equals(k)) {
            Object v = t[i + 1];
            return (V)(v != null ? v : late(t, i));
         }
      }
   }

   /** The key of a running put was seen before its value (stored first): the fence makes the value visible. */
   private static Object late(Object[] t, int i) {
      java.lang.invoke.VarHandle.acquireFence();
      return t[i + 1];
   }

   /** The old value or null. {@code value} must not be null (get's null means absent). */
   @SuppressWarnings("unchecked")
   public V put(String name, V value) {
      if (name == null || value == null) {
         throw new NullPointerException();
      }
      Object[] t = tab;
      int m = t.length - 2;
      int i = start(name, m);
      while (t[i] != null && !name.equals(t[i])) {
         i = i + 2 & m;
      }
      if (t[i] != null) {
         V old = (V)t[i + 1];
         t[i + 1] = value;
         for (int j = 0, at = near < n ? near : 0; j < n; j++, at = at + 1 < n ? at + 1 : 0) {
            if (names[at].equals(name)) {
               vals[at] = value;
               near = at + 1;
               break;
            }
         }
         return old;
      }
      String key = intern ? name.intern() : name;
      t[i + 1] = value; // before the key: a racing reader (Texture's table, as racy as stock's HashMap) sees both or neither
      java.lang.invoke.VarHandle.releaseFence();
      t[i] = key;
      if (n == names.length) {
         names = java.util.Arrays.copyOf(names, n * 2);
         vals = java.util.Arrays.copyOf(vals, n * 2);
      }
      names[n] = key;
      vals[n++] = value;
      if (n * 8 > tab.length) { // over a quarter of the slots
         Object[] o = tab;
         Object[] g = new Object[o.length * 2];
         int gm = g.length - 2;
         for (int j = 0; j < n; j++) {
            int s = start(names[j], gm);
            while (g[s] != null) {
               s = s + 2 & gm;
            }
            g[s] = names[j];
            g[s + 1] = vals[j];
         }
         tab = g;
      }
      return null;
   }

   /** The insertion place of {@code name} by reference, looked for from place {@code from} on and then from the start; -1 when none is the same object. */
   int placeFrom(String name, int from) {
      String[] a = names;
      int c = Math.min(n, a.length);
      for (int i = from; i < c; i++) {
         if (a[i] == name) {
            return i;
         }
      }
      for (int i = Math.min(from, c) - 1; i >= 0; i--) {
         if (a[i] == name) {
            return i;
         }
      }
      return -1;
   }

   public int size() {
      return n;
   }

   public String nameAt(int i) {
      return names[i];
   }

   @SuppressWarnings("unchecked")
   public V valueAt(int i) {
      return (V)vals[i];
   }

   /** New arrays, never the old ones again: a racing reader in a reused slot could take the new name's value for the old name. */
   public void clear() {
      take(fresh());
   }

   /** An empty table of this one's size. */
   NameTable<V> fresh() {
      NameTable<V> t = new NameTable<>(4, intern);
      t.tab = new Object[tab.length];
      t.names = new String[names.length];
      t.vals = new Object[names.length];
      return t;
   }

   /** Becomes the other table, which nobody uses afterwards: readers see the old content or the new one, whole. */
   void take(NameTable<V> t) {
      names = t.names;
      vals = t.vals;
      n = t.n;
      tab = t.tab;
   }
}
