package pzopt.ds;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import pzopt.Ds;

/**
 * Sorts of a list by numbers (dsSorts): one long per element, the sort value above, the element's place below, so that the order of the longs is the
 * order of a stable comparator sort. The caller fills {@link #keys} and calls {@link #apply} or {@link #first}. One object per list owner, for one thread.
 */
public final class KeySort {
   private long[] keys = new long[64];
   private Object[] held = new Object[64];

   /** Room for {@code n} keys. */
   public long[] keys(int n) {
      if (keys.length < n) {
         keys = new long[Math.max(n, keys.length * 2)];
      }
      return keys;
   }

   /** The order of Float.compare: -0 before 0, NaN last. */
   public static long ascending(float v, int index) {
      int b = Float.floatToIntBits(v);
      return (long)(b ^ b >> 31 & Integer.MAX_VALUE) << 32 | index;
   }

   /** The list in the order of the first {@code n} = list.size() keys. */
   public <T> void apply(ArrayList<T> list, int n) {
      apply(list, n, -1);
   }

   /** The same for keys with the place in the bits of {@code mask} alone. */
   @SuppressWarnings("unchecked")
   public <T> void apply(ArrayList<T> list, int n, int mask) {
      long[] k = keys;
      int i = 1;
      while (i < n && k[i - 1] < k[i]) {
         i++;
      }
      if (i >= n) {
         return; // in order already
      }
      Arrays.sort(k, 0, n);
      if (held.length < n) {
         held = new Object[k.length];
      }
      Object[] h = held;
      for (i = 0; i < n; i++) {
         h[i] = list.get((int)k[i] & mask);
      }
      for (i = 0; i < n; i++) {
         list.set(i, (T)h[i]);
         h[i] = null;
      }
   }

   /** The {@code m} elements with the smallest keys first, in their order; the others behind them in any order. */
   public <T> void first(ArrayList<T> list, int n, int m) {
      if (n <= 3 * m) {
         apply(list, n);
         return;
      }
      long[] k = keys;
      Arrays.sort(k, 0, m);
      for (int i = m; i < n; i++) {
         long x = k[i];
         if (x < k[m - 1]) {
            int j = m - 1;
            while (j > 0 && k[j - 1] > x) {
               k[j] = k[j - 1];
               j--;
            }
            k[j] = x;
         }
      }
      for (int j = 0; j < m; j++) {
         int at = (int)k[j];
         while (at < j) {
            at = (int)k[at]; // the element of that place was moved there when the place was filled
         }
         k[j] = at;
         T t = list.get(at);
         list.set(at, list.get(j));
         list.set(j, t);
      }
   }

   /** devDsCheck: the list as the stock sort leaves it, null outside a check. */
   public static <T> ArrayList<T> stock(List<T> list, Comparator<? super T> order) {
      if (!Ds.CHECK) {
         return null;
      }
      ArrayList<T> l = new ArrayList<>(list);
      l.sort(order);
      return l;
   }

   /** devDsCheck: the first {@code n} elements are the stock sort's. */
   public static <T> void same(ArrayList<T> stock, List<T> ours, int n, String what) {
      if (stock != null) {
         int i = 0;
         while (i < n && stock.get(i) == ours.get(i)) {
            i++;
         }
         Ds.check(Ds.F_SORTS, i == n, what, "differs at", i);
      }
   }

   private double[] near = new double[16];

   /** Room for {@code n} numbers for {@link #applyNear}. */
   public double[] near(int n) {
      if (near.length < n) {
         near = new double[n * 2];
      }
      return near;
   }

   /** A short list in the order of its {@code n} numbers ({@link #near}) by insertion, equal ones as they stood; the numbers move with it. */
   public <T> void applyNear(ArrayList<T> list, int n) {
      double[] v = near;
      for (int i = 1; i < n; i++) {
         double x = v[i];
         int j = i;
         while (j > 0 && Double.compare(v[j - 1], x) > 0) {
            j--;
         }
         if (j < i) {
            T t = list.get(i);
            for (int m = i; m > j; m--) {
               v[m] = v[m - 1];
               list.set(m, list.get(m - 1));
            }
            v[j] = x;
            list.set(j, t);
         }
      }
   }
}
