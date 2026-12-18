package pzopt.ds;

import java.util.Arrays;

/**
 * K -> V by equals / hashCode, open addressing with linear probing in one interleaved Object[] (key, value, key, value ...), at most a quarter
 * full. A hit of an identical key is: the key's hash, one array load, one reference compare, the value beside
 * it. java.util.HashMap needs the table slot, the node, the node's key and the node's value (2-3 dependent cache lines).
 *
 * A key matches when the hash codes are equal and equals says yes, in that order, as in HashMap. Not followed: a key whose hashCode
 * changes while it is in the map.
 *
 * Contract against HashMap: same answers for get / put / remove / containsKey / size, null key and null values included. NOT
 * kept: iteration order (there is no iterator; forEachUnordered is in slot order) and it is not a java.util.Map, so it must not
 * replace a field that Lua, a mod, a save or a packet writer walks. Not thread-safe; a reader racing a writer can miss a key
 * (HashMap has the same rule). Publish a filled map through a final / volatile field for read-only sharing.
 */
public final class ObjMap<K, V> {
   private static final int GOLDEN = 0x9E3779B9;
   /** A quarter full: 1.17 slots probed on an average hit, 1.39 on a miss (Knuth's linear probing figures). */
   private static final int SLOTS_PER_KEY = 4;

   private Object[] tab;
   private int shift;
   private int size;
   private boolean hasNull;
   private V nullValue;

   public ObjMap() {
      this(8);
   }

   public ObjMap(int expected) {
      this.alloc(slotsFor(expected));
   }

   static int slotsFor(int expected) {
      return Math.max(8, Integer.highestOneBit(Math.max(1, expected * SLOTS_PER_KEY - 1)) << 1);
   }

   private void alloc(int slots) {
      this.tab = new Object[slots << 1];
      this.shift = Integer.numberOfLeadingZeros(slots); // one bit more than the slot number: "& -2" makes it the key's index
   }

   @SuppressWarnings("unchecked")
   public V get(K key) {
      if (key == null) {
         return this.nullValue;
      }
      Object[] t = this.tab;
      int m = t.length - 1;
      int h = key.hashCode();
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key) {
            return (V)t[i + 1];
         }
         if (k == null) {
            return null;
         }
         if (k.hashCode() == h && key.equals(k)) {
            return (V)t[i + 1];
         }
         i = i + 2 & m;
      }
   }

   private int find(K key) {
      Object[] t = this.tab;
      int m = t.length - 1;
      int h = key.hashCode();
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == null) {
            return ~i;
         }
         if (k == key || k.hashCode() == h && key.equals(k)) {
            return i;
         }
         i = i + 2 & m;
      }
   }

   public boolean containsKey(K key) {
      return key == null ? this.hasNull : this.find(key) >= 0;
   }

   public V getOrDefault(K key, V def) {
      V v = this.get(key);
      return v != null || this.containsKey(key) ? v : def;
   }

   @SuppressWarnings("unchecked")
   public V put(K key, V value) {
      if (key == null) {
         V old = this.nullValue;
         this.nullValue = value;
         if (!this.hasNull) {
            this.hasNull = true;
            this.size++;
         }
         return old;
      }
      int i = this.find(key);
      if (i >= 0) {
         V old = (V)this.tab[i + 1];
         this.tab[i + 1] = value;
         return old;
      }
      i = ~i;
      this.tab[i] = key;
      this.tab[i + 1] = value;
      if (++this.size * (SLOTS_PER_KEY << 1) > this.tab.length) {
         this.grow();
      }
      return null;
   }

   private void grow() {
      Object[] old = this.tab;
      this.alloc(old.length);
      Object[] t = this.tab;
      int m = t.length - 1;
      for (int j = 0; j < old.length; j += 2) {
         Object k = old[j];
         if (k != null) {
            int i = k.hashCode() * GOLDEN >>> this.shift & -2;
            while (t[i] != null) {
               i = i + 2 & m;
            }
            t[i] = k;
            t[i + 1] = old[j + 1];
         }
      }
   }

   @SuppressWarnings("unchecked")
   public V remove(K key) {
      if (key == null) {
         V old = this.nullValue;
         this.nullValue = null;
         if (this.hasNull) {
            this.hasNull = false;
            this.size--;
         }
         return old;
      }
      int i = this.find(key);
      if (i < 0) {
         return null;
      }
      Object[] t = this.tab;
      int m = t.length - 1;
      V old = (V)t[i + 1];
      this.size--;
      int j = i;
      while (true) {
         j = j + 2 & m;
         Object k = t[j];
         if (k == null) {
            break;
         }
         int home = k.hashCode() * GOLDEN >>> this.shift & -2;
         if ((j - home & m) >= (j - i & m)) {
            t[i] = k;
            t[i + 1] = t[j + 1];
            i = j;
         }
      }
      t[i] = null;
      t[i + 1] = null;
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
         Arrays.fill(this.tab, null);
         this.size = 0;
         this.hasNull = false;
         this.nullValue = null;
      }
   }

   /** Slot order, which is neither insertion order nor HashMap's order: only for uses where order cannot matter. */
   @SuppressWarnings("unchecked")
   public void forEachUnordered(java.util.function.BiConsumer<? super K, ? super V> f) {
      if (this.hasNull) {
         f.accept(null, this.nullValue);
      }
      Object[] t = this.tab;
      for (int i = 0; i < t.length; i += 2) {
         if (t[i] != null) {
            f.accept((K)t[i], (V)t[i + 1]);
         }
      }
   }
}
