package pzopt.ds;

import java.util.HashMap;
import pzopt.Ds;

/**
 * int -> object for keys that are small numbers handed out from 1 up (GL program and buffer names): an array indexed by the key, a
 * HashMap for anything outside 0..{@value #MAX}. The HashMap also holds every entry while an alternation or devDsCheck runs.
 * One thread (the render thread).
 */
public final class IntSlots<V> {
   private static final int MAX = 65535;
   private final int family, site;
   private Object[] a = new Object[64];
   private final HashMap<Integer, V> map = new HashMap<>();

   public IntSlots(int family, int site) {
      this.family = family;
      this.site = site;
   }

   @SuppressWarnings("unchecked")
   public V get(int key) {
      long t = Ds.COST ? Ds.costBegin(site) : 0L;
      V v;
      if (key < 0 || key > MAX || !Ds.maintained(family) || Ds.ALT && !Ds.on(family)) {
         v = map.get(key);
      } else {
         v = key < a.length ? (V)a[key] : null;
         if (Ds.CHECK) {
            Ds.checkSame(family, map.get(key), v, "by number");
         }
      }
      if (Ds.COST) {
         Ds.costEnd(site, t);
      }
      return v;
   }

   /** {@code value} null removes. */
   public void put(int key, V value) {
      boolean small = key >= 0 && key <= MAX && Ds.maintained(family);
      if (small) {
         if (key >= a.length) {
            if (value == null) {
               return;
            }
            a = java.util.Arrays.copyOf(a, Math.max(key + 1, a.length * 2));
         }
         a[key] = value;
      }
      if (!small || Ds.KEEP) {
         if (value == null) {
            map.remove(key);
         } else {
            map.put(key, value);
         }
      }
   }
}
