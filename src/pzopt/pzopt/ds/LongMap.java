package pzopt.ds;

import java.util.Arrays;

/**
 * long -> V, open addressing, keys in a long[] beside a V[] (linear probing, at most half full). Replaces HashMap&lt;Long, V&gt;
 * (no boxing, no node) and Trove's TLongObjectHashMap (double hashing over byte states plus keys plus values: three arrays a hit).
 * A null value is stored; get answers null for it as HashMap does. No iterator: forEachUnordered is in slot order. Not thread-safe.
 */
public final class LongMap<V> {
   private static final long GOLDEN = 0x9E3779B97F4A7C15L;

   private long[] keys;
   private Object[] vals;
   private int shift;
   private int size;
   private boolean hasZero;
   private V zeroValue;

   public LongMap() {
      this(8);
   }

   public LongMap(int expected) {
      this.alloc(Math.max(8, Integer.highestOneBit(Math.max(1, expected * 2 - 1)) << 1));
   }

   private void alloc(int slots) {
      this.keys = new long[slots];
      this.vals = new Object[slots];
      this.shift = Integer.numberOfLeadingZeros(slots) + 33;
   }

   @SuppressWarnings("unchecked")
   public V get(long key) {
      if (key == 0) {
         return this.zeroValue;
      }
      long[] ks = this.keys;
      int m = ks.length - 1;
      int i = (int)(key * GOLDEN >>> this.shift);
      while (true) {
         long k = ks[i];
         if (k == key) {
            return (V)this.vals[i];
         }
         if (k == 0) {
            return null;
         }
         i = i + 1 & m;
      }
   }

   private int find(long key) {
      long[] ks = this.keys;
      int m = ks.length - 1;
      int i = (int)(key * GOLDEN >>> this.shift);
      while (ks[i] != key) {
         if (ks[i] == 0) {
            return ~i;
         }
         i = i + 1 & m;
      }
      return i;
   }

   public boolean containsKey(long key) {
      return key == 0 ? this.hasZero : this.find(key) >= 0;
   }

   @SuppressWarnings("unchecked")
   public V put(long key, V value) {
      if (key == 0) {
         V old = this.zeroValue;
         this.zeroValue = value;
         if (!this.hasZero) {
            this.hasZero = true;
            this.size++;
         }
         return old;
      }
      int i = this.find(key);
      if (i >= 0) {
         V old = (V)this.vals[i];
         this.vals[i] = value;
         return old;
      }
      this.keys[~i] = key;
      this.vals[~i] = value;
      if (++this.size * 2 > this.keys.length) {
         this.grow();
      }
      return null;
   }

   private void grow() {
      long[] ok = this.keys;
      Object[] ov = this.vals;
      this.alloc(ok.length << 1);
      long[] ks = this.keys;
      int m = ks.length - 1;
      for (int j = 0; j < ok.length; j++) {
         if (ok[j] != 0) {
            int i = (int)(ok[j] * GOLDEN >>> this.shift);
            while (ks[i] != 0) {
               i = i + 1 & m;
            }
            ks[i] = ok[j];
            this.vals[i] = ov[j];
         }
      }
   }

   @SuppressWarnings("unchecked")
   public V remove(long key) {
      if (key == 0) {
         V old = this.zeroValue;
         this.zeroValue = null;
         if (this.hasZero) {
            this.hasZero = false;
            this.size--;
         }
         return old;
      }
      int i = this.find(key);
      if (i < 0) {
         return null;
      }
      long[] ks = this.keys;
      Object[] vs = this.vals;
      int m = ks.length - 1;
      V old = (V)vs[i];
      this.size--;
      int j = i;
      while (true) {
         j = j + 1 & m;
         long k = ks[j];
         if (k == 0) {
            break;
         }
         int home = (int)(k * GOLDEN >>> this.shift);
         if ((j - home & m) >= (j - i & m)) {
            ks[i] = k;
            vs[i] = vs[j];
            i = j;
         }
      }
      ks[i] = 0;
      vs[i] = null;
      return old;
   }

   public int size() {
      return this.size;
   }

   public boolean isEmpty() {
      return this.size == 0;
   }

   public void clear() {
      if (this.size != 0) {
         Arrays.fill(this.keys, 0);
         Arrays.fill(this.vals, null);
         this.size = 0;
         this.hasZero = false;
         this.zeroValue = null;
      }
   }

   public interface LongObj<V> {
      void accept(long key, V value);
   }

   @SuppressWarnings("unchecked")
   public void forEachUnordered(LongObj<? super V> f) {
      if (this.hasZero) {
         f.accept(0, this.zeroValue);
      }
      for (int i = 0; i < this.keys.length; i++) {
         if (this.keys[i] != 0) {
            f.accept(this.keys[i], (V)this.vals[i]);
         }
      }
   }
}
