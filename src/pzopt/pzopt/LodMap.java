package pzopt;

import java.util.function.Consumer;

/**
 * Level of detail (2026-12-05, mc-lod): an open-addressing map from a long key to an object, no boxing and no allocation
 * on a lookup (the impostor pass asks it once per chunk in view per frame). Linear probing, power-of-two capacity, deletion
 * by backward shift. Not thread safe: its owner's thread only.
 */
public final class LodMap<V> {
   private static final long EMPTY = Long.MIN_VALUE; // never a chunk key (LodPolicy.key keeps the sign bit clear)
   private long[] keys;
   private Object[] vals;
   private int size;
   private int mask;

   public LodMap(int capacity) {
      int cap = 16;
      while (cap < capacity * 2) {
         cap <<= 1;
      }
      this.keys = new long[cap];
      this.vals = new Object[cap];
      this.mask = cap - 1;
      java.util.Arrays.fill(this.keys, EMPTY);
   }

   private static int mix(long k) {
      k *= 0x9E3779B97F4A7C15L;
      return (int)(k ^ k >>> 32);
   }

   public int size() {
      return this.size;
   }

   @SuppressWarnings("unchecked")
   public V get(long key) {
      int i = mix(key) & this.mask;
      for (;;) {
         long k = this.keys[i];
         if (k == key) {
            return (V)this.vals[i];
         }
         if (k == EMPTY) {
            return null;
         }
         i = i + 1 & this.mask;
      }
   }

   public void put(long key, V value) {
      if (key == EMPTY) {
         throw new IllegalArgumentException("reserved key");
      }
      if ((this.size + 1) * 2 > this.keys.length) {
         this.grow();
      }
      int i = mix(key) & this.mask;
      for (;;) {
         long k = this.keys[i];
         if (k == key) {
            this.vals[i] = value;
            return;
         }
         if (k == EMPTY) {
            this.keys[i] = key;
            this.vals[i] = value;
            this.size++;
            return;
         }
         i = i + 1 & this.mask;
      }
   }

   @SuppressWarnings("unchecked")
   public V remove(long key) {
      int i = mix(key) & this.mask;
      for (;;) {
         long k = this.keys[i];
         if (k == EMPTY) {
            return null;
         }
         if (k == key) {
            break;
         }
         i = i + 1 & this.mask;
      }
      V old = (V)this.vals[i];
      // backward shift: every later entry of the run moves up unless its home slot lies after the gap
      int gap = i;
      int j = i;
      for (;;) {
         j = j + 1 & this.mask;
         long k = this.keys[j];
         if (k == EMPTY) {
            break;
         }
         int home = mix(k) & this.mask;
         boolean stays = gap <= j ? gap < home && home <= j : gap < home || home <= j;
         if (!stays) {
            this.keys[gap] = k;
            this.vals[gap] = this.vals[j];
            gap = j;
         }
      }
      this.keys[gap] = EMPTY;
      this.vals[gap] = null;
      this.size--;
      return old;
   }

   @SuppressWarnings("unchecked")
   public void forEach(Consumer<V> each) {
      for (int i = 0; i < this.keys.length; i++) {
         if (this.keys[i] != EMPTY) {
            each.accept((V)this.vals[i]);
         }
      }
   }

   public void clearAll() {
      java.util.Arrays.fill(this.keys, EMPTY);
      java.util.Arrays.fill(this.vals, null);
      this.size = 0;
   }

   @SuppressWarnings("unchecked")
   private void grow() {
      long[] ok = this.keys;
      Object[] ov = this.vals;
      this.keys = new long[ok.length * 2];
      this.vals = new Object[ok.length * 2];
      this.mask = this.keys.length - 1;
      java.util.Arrays.fill(this.keys, EMPTY);
      this.size = 0;
      for (int i = 0; i < ok.length; i++) {
         if (ok[i] != EMPTY) {
            this.put(ok[i], (V)ov[i]);
         }
      }
   }
}
