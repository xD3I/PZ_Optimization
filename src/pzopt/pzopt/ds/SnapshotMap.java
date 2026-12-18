package pzopt.ds;

import java.util.AbstractMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import pzopt.Ds;

/**
 * dsSnapshot: an action context's values of the side-effecting condition operands, read on the game thread and served to the worker
 * that evaluates the context (stock's place: an IdentityHashMap per context; a get per operand of every condition of every
 * transition was the largest single map read of the frame workers).
 *
 * <p>Only a handful of operands ever enter a snapshot. Each gets a process-wide number the first time it does, so a get of any
 * other operand is one field read ({@code dsSlot == 0}) and an empty snapshot answers from its count. The rest is a probe of
 * a small table at the number: the operands of one state were numbered one after the other, so they fill neighbouring slots.
 * Only {@code get}, {@code put}, {@code isEmpty}, {@code clear} and {@code size} are served (what the snapshot's users call). The IdentityHashMap
 * beside it is the one in use while the key is off in an alternation, and the reference while devDsCheck is on.
 *
 * <p>Threads: the game thread fills it, then hands the context to the evaluating thread (a batch publication orders the two).
 */
public final class SnapshotMap extends AbstractMap<Object, Object> {
   private static int numbered; // game thread
   /** Variant "scan": the pairs stand one after the other and a get compares them in turn. */
   private static final boolean SCAN = Ds.variant(Ds.F_SNAPSHOT, "scan");

   private Object[] tab = new Object[16]; // key at 2i, value at 2i + 1
   private int count;
   private boolean fast = true; // how the current content was stored (the phase at the first put after a clear)

   private final IdentityHashMap<Object, Object> stock = Ds.KEEP ? new IdentityHashMap<>(32) : null;

   @Override
   public Object get(Object key) {
      if (Ds.ALT && !(count != 0 ? fast : Ds.snapshotOn())) {
         return stock.get(key);
      }
      Object v = null;
      if (count != 0) {
         int s = ((OperandKey)key).dsSlot;
         if (s != 0) {
            v = probe(key, s);
         }
      }
      if (Ds.CHECK) {
         Ds.checkSame(Ds.F_SNAPSHOT, stock.get(key), v, "snapshot get");
      }
      return v;
   }

   private Object probe(Object key, int s) {
      Object[] t = tab;
      if (SCAN) {
         for (int i = 0, e = count * 2; i < e; i += 2) {
            if (t[i] == key) {
               return t[i + 1];
            }
         }
         return null;
      }
      int m = t.length - 2;
      for (int i = s << 1 & m;; i = i + 2 & m) {
         Object k = t[i];
         if (k == key) {
            return t[i + 1];
         }
         if (k == null) {
            return null;
         }
      }
   }

   @Override
   public Object put(Object key, Object value) {
      if (count == 0) {
         fast = Ds.snapshotOn();
      }
      Object old = null;
      if (!fast || Ds.CHECK) {
         old = stock.put(key, value);
      }
      if (fast) {
         OperandKey k = (OperandKey)key;
         if (k.dsSlot == 0) {
            k.dsSlot = ++numbered;
         }
         old = store(key, k.dsSlot, value);
      } else if (stock.size() > count) {
         count++;
      }
      return old;
   }

   private Object store(Object key, int s, Object value) {
      if (count * 4 >= tab.length) { // half full
         Object[] o = tab;
         tab = new Object[o.length * 2];
         for (int i = 0; i < o.length; i += 2) {
            if (o[i] != null) {
               place(o[i], ((OperandKey)o[i]).dsSlot, o[i + 1]);
            }
         }
      }
      Object old = place(key, s, value);
      if (old == null) {
         count++;
      }
      return old;
   }

   /** The old value, null when the key was not there (a stored value is never null). */
   private Object place(Object key, int s, Object value) {
      Object[] t = tab;
      int m = t.length - 2;
      int i = SCAN ? 0 : s << 1 & m;
      while (t[i] != null && t[i] != key) {
         i = i + 2 & m;
      }
      Object old = t[i + 1];
      t[i] = key;
      t[i + 1] = value;
      return old;
   }

   @Override
   public boolean isEmpty() {
      return count == 0;
   }

   @Override
   public int size() {
      return count;
   }

   @Override
   public void clear() {
      if (count == 0) {
         return;
      }
      count = 0;
      if (!fast || Ds.CHECK) {
         stock.clear();
      }
      if (fast) {
         java.util.Arrays.fill(tab, null);
      }
   }

   @Override
   public Set<Map.Entry<Object, Object>> entrySet() {
      throw new UnsupportedOperationException(); // nobody walks a snapshot
   }
}
