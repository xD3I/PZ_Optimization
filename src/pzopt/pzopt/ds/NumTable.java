package pzopt.ds;

/**
 * long -> V for one writer and any number of racing readers: the arrays never move inside a table object, a slot's value is stored after
 * its key, and a grown or shrunk table is filled before the volatile store. A reader sees an entry whole or not at all. No null values.
 */
final class NumTable<V> {
   private static final Object GONE = new Object();
   private static final java.lang.invoke.VarHandle VALUE = java.lang.invoke.MethodHandles.arrayElementVarHandle(Object[].class);

   private static final class Tab {
      final long[] k;
      final Object[] v;

      Tab(int slots) {
         k = new long[slots];
         v = new Object[slots];
      }
   }

   private volatile Tab tab;
   private int live, used;

   NumTable(int expected) {
      tab = new Tab(Integer.highestOneBit(Math.max(4, expected) * 4 - 1));
   }

   private static int start(long k, int m) {
      long h = k * 0x9E3779B97F4A7C15L;
      return (int)(h >>> 40) & m;
   }

   @SuppressWarnings("unchecked")
   V get(long key) {
      Tab t = tab;
      int m = t.v.length - 1;
      for (int i = start(key, m);; i = i + 1 & m) {
         Object v = (Object)VALUE.getAcquire(t.v, i); // before the key: a key read early is 0, and 0 is a key
         if (v == null) {
            return null;
         }
         if (t.k[i] != key) {
            continue;
         }
         return v == GONE ? null : (V)v;
      }
   }

   void put(long key, V value) {
      Tab t = tab;
      int m = t.v.length - 1;
      int i = start(key, m);
      while (t.v[i] != null && t.k[i] != key) {
         i = i + 1 & m;
      }
      if (t.v[i] == null) {
         used++;
         live++;
         t.k[i] = key;
      } else if (t.v[i] == GONE) {
         live++;
      }
      java.lang.invoke.VarHandle.releaseFence();
      t.v[i] = value;
      if (used * 2 > t.v.length) {
         Tab g = new Tab(Math.max(8, Integer.highestOneBit(Math.max(4, live) * 8 - 1)));
         int gm = g.v.length - 1;
         for (int j = 0; j <= m; j++) {
            if (t.v[j] != null && t.v[j] != GONE) {
               int s = start(t.k[j], gm);
               while (g.v[s] != null) {
                  s = s + 1 & gm;
               }
               g.k[s] = t.k[j];
               g.v[s] = t.v[j];
            }
         }
         used = live;
         tab = g;
      }
   }

   void remove(long key) {
      Tab t = tab;
      int m = t.v.length - 1;
      for (int i = start(key, m); t.v[i] != null; i = i + 1 & m) {
         if (t.k[i] == key) {
            if (t.v[i] != GONE) {
               t.v[i] = GONE;
               live--;
            }
            return;
         }
      }
   }

   void clear() {
      tab = new Tab(tab.v.length);
      live = used = 0;
   }

   /** Becomes the other table, which nobody uses afterwards: readers see the old content or the new one, whole. */
   void take(NumTable<V> o) {
      live = o.live;
      used = o.used;
      tab = o.tab;
   }
}
