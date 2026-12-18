package pzopt.ds;

import java.util.AbstractCollection;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A HashMap (by type) that stores everything itself: key and value side by side in one open-addressed array at most half full. The
 * superclass stays empty. Iteration runs in java.util.HashMap's order: that order is (bucket in a table of the capacity HashMap
 * would have by now, position in the bucket's chain), so the map tracks HashMap's capacity rules and an insertion number per key
 * (put appends to a chain, computeIfAbsent / compute / merge prepend) and sorts lazily, once after the last insertion.
 * The one thing it cannot follow cheaply is a bin HashMap would turn into a tree (a ninth key in one bucket): just before that the
 * content moves into a plain HashMap of the same capacity, which is used from then on.
 *
 * A key matches when the hash codes are equal and equals says yes, in that order, as in HashMap: some game classes override equals
 * without hashCode. A key whose hashCode CHANGES while it is in the map is not followed: HashMap compares the hash of the day it was
 * put in and no longer finds it, this class can. FlatStoredHashMap does as HashMap does there too.
 *
 * Differences left: an Entry kept after the iteration holds the value of that moment (HashMap's is live), and Java serialization
 * writes a plain HashMap. ConcurrentModificationException, null keys and values, remove through views: as in HashMap.
 */
public class FlatHashMap<K, V> extends HashMap<K, V> {
   private static final long serialVersionUID = 1L;
   static final int GOLDEN = 0x9E3779B9;
   static final Object NULL = new Object();
   private static final Object GONE = new Object();

   transient Object[] tab;
   private transient int[] seq;
   /** The hash a key had when it was put in, as HashMap's nodes keep it: growing and ordering never ask the key again. */
   transient int[] hs;
   transient int shift;
   /** One bit per key from its hash, in the map object itself: a clear bit means the key is not here. Removing leaves the bit. Only the subclasses read it. */
   transient long bits;
   /** keys + removed markers in tab */
   private transient int used;
   private transient int size;
   private transient int mods;
   /** HashMap's table length (0 = no table yet), threshold and load factor. */
   private transient int cap;
   private transient int threshold;
   private final float load;
   private transient byte[] bins;
   private transient int tailSeq;
   private transient int headSeq;
   /** tab indexes in HashMap's order; markers inside are skipped. null = an insertion came since. Built by a reader, so it is published complete: several threads may walk a map nobody writes. */
   private transient int[] order;
   transient HashMap<K, V> plain;

   public FlatHashMap() {
      super(1);
      this.load = 0.75F;
   }

   public FlatHashMap(int capacity) {
      this(capacity, 0.75F);
   }

   public FlatHashMap(int capacity, float load) {
      super(check(capacity), load);
      this.load = load;
      this.threshold = tableSizeFor(capacity);
   }

   public FlatHashMap(Map<? extends K, ? extends V> m) {
      super(1);
      this.load = 0.75F;
      this.putAll(m);
   }

   private static int check(int capacity) {
      if (capacity < 0) {
         throw new IllegalArgumentException("Illegal initial capacity: " + capacity);
      }
      return 1;
   }

   private static int tableSizeFor(int c) {
      int n = -1 >>> Integer.numberOfLeadingZeros(c - 1);
      return n < 0 ? 1 : n >= 1 << 30 ? 1 << 30 : n + 1;
   }

   /** The key's hash, 0 for the null key, as in HashMap. */
   static int hash(Object key) {
      return key == NULL ? 0 : key.hashCode();
   }

   private static int spread(int h) {
      return h ^ h >>> 16;
   }

   /** HashMap.resize(): the capacity and threshold only. */
   private void resizeRule() {
      int oldCap = this.cap;
      int oldThr = this.threshold;
      int newCap;
      int newThr = 0;
      if (oldCap > 0) {
         if (oldCap >= 1 << 30) {
            this.threshold = Integer.MAX_VALUE;
            return;
         }
         newCap = oldCap << 1;
         if (newCap < 1 << 30 && oldCap >= 16) {
            newThr = oldThr << 1;
         }
      } else if (oldThr > 0) {
         newCap = oldThr;
      } else {
         newCap = 16;
         newThr = 12;
      }
      if (newThr == 0) {
         float ft = newCap * this.load;
         newThr = newCap < 1 << 30 && ft < (float)(1 << 30) ? (int)ft : Integer.MAX_VALUE;
      }
      this.cap = newCap;
      this.threshold = newThr;
      byte[] b = new byte[newCap];
      if (this.size > 0) {
         Object[] t = this.tab;
         for (int i = 0; i < t.length; i += 2) {
            Object k = t[i];
            if (k != null && k != GONE) {
               b[spread(this.hs[i >> 1]) & newCap - 1]++;
            }
         }
      }
      this.bins = b;
      this.order = null;
   }

   int find(Object key) {
      Object[] t = this.tab;
      if (t == null) {
         return -1;
      }
      if (key == null) {
         key = NULL;
      }
      int h = hash(key);
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key) {
            return i;
         }
         if (k == null) {
            return -1;
         }
         if (hash(k) == h && key.equals(k)) {
            return i;
         }
         i = i + 2 & t.length - 1;
      }
   }

   private void rebuild(int keys) {
      int slots = Math.max(8, Integer.highestOneBit(Math.max(1, keys * 2 - 1)) << 1);
      Object[] o = this.tab;
      int[] os = this.seq;
      int[] oh = this.hs;
      Object[] t = new Object[slots << 1];
      int[] s = new int[slots];
      int[] hs = new int[slots];
      this.shift = Integer.numberOfLeadingZeros(slots);
      long f = 0L;
      if (o != null) {
         for (int j = 0; j < o.length; j += 2) {
            Object k = o[j];
            if (k != null && k != GONE) {
               int h = oh[j >> 1];
               int i = h * GOLDEN >>> this.shift & -2;
               while (t[i] != null) {
                  i = i + 2 & t.length - 1;
               }
               t[i] = k;
               t[i + 1] = o[j + 1];
               s[i >> 1] = os[j >> 1];
               hs[i >> 1] = h;
               f |= 1L << (h * GOLDEN >>> 26);
            }
         }
      }
      this.tab = t;
      this.seq = s;
      this.hs = hs;
      this.bits = f;
      this.used = this.size;
      this.order = null;
   }

   /** Adds a key known to be absent. Returns false when HashMap would have turned the bin into a tree: the map is plain now. */
   private boolean insert(K key, V value, boolean head) {
      Object k = key == null ? NULL : key;
      int h = hash(k);
      int b = spread(h) & this.cap - 1;
      // put's walk calls treeifyBin with 8 keys there already, the compute family with 7
      boolean deep = this.bins[b] >= (head ? 7 : 8);
      if (deep) {
         this.toPlain();
         return false;
      }
      if (this.tab == null || this.used * 4 + 4 > this.tab.length) {
         this.rebuild(this.size + 1 + (this.size >> 1));
      }
      Object[] t = this.tab;
      int i = h * GOLDEN >>> this.shift & -2;
      while (t[i] != null) {
         i = i + 2 & t.length - 1;
      }
      t[i] = k;
      t[i + 1] = value;
      this.hs[i >> 1] = h;
      this.bits |= 1L << (h * GOLDEN >>> 26);
      this.seq[i >> 1] = head ? --this.headSeq : this.tailSeq++;
      this.used++;
      this.bins[b]++;
      this.order = null;
      this.mods++;
      this.size++;
      return true;
   }

   /**
    * The same table as a java.util.HashMap. The compute family may leave a HashMap one key over its threshold (it resizes at the next write); refilling
    * with put would resize at that last key, so it goes in last, through computeIfAbsent, which adds at the head of the bucket: the head of the
    * emptiest bucket is taken for it.
    */
   private void toPlain() {
      // the threshold as it is, not cap * load: a map cloned while empty has 12 at 16 slots whatever its load; from 16 slots on HashMap only doubles it
      HashMap<K, V> p = new HashMap<>(this.cap, this.cap < 16 || this.cap >= 1 << 24 ? this.load : this.threshold / (float)this.cap);
      int late = -1;
      if (this.size > this.threshold) {
         int least = Integer.MAX_VALUE;
         int was = -1;
         for (int i : this.order()) {
            if (this.tab[i] != GONE) {
               int b = spread(this.hs[i >> 1]) & this.cap - 1;
               if (b != was && this.bins[b] < least) {
                  least = this.bins[b];
                  late = i;
               }
               was = b;
            }
         }
      }
      for (int i : this.order()) {
         Object k = this.tab[i];
         if (k != GONE && i != late) {
            p.put(this.key(k), this.value(i));
         }
      }
      if (late >= 0) {
         V v = this.value(late);
         @SuppressWarnings("unchecked")
         V some = v == null ? (V)GONE : v;
         p.computeIfAbsent(this.key(this.tab[late]), q -> some);
         if (v == null) {
            p.put(this.key(this.tab[late]), null);
         }
      }
      this.plain = p;
      this.tab = null;
      this.seq = null;
      this.hs = null;
      this.order = null;
      this.bins = null;
      this.mods++;
   }

   @SuppressWarnings("unchecked")
   private K key(Object k) {
      return k == NULL ? null : (K)k;
   }

   @SuppressWarnings("unchecked")
   private V value(int i) {
      return (V)this.tab[i + 1];
   }

   /** The tab indexes by bucket, then insertion number. */
   private int[] order() {
      int[] have = this.order;
      if (have != null) {
         return have;
      }
      int n = this.size;
      long[] a = new long[n];
      int m = 0;
      Object[] t = this.tab;
      if (n > 0) {
         for (int i = 0; i < t.length; i += 2) {
            Object k = t[i];
            if (k != null && k != GONE) {
               a[m++] = (long)(spread(this.hs[i >> 1]) & this.cap - 1) << 32 | this.seq[i >> 1] + 0x80000000L & 0xFFFFFFFFL;
            }
         }
      }
      // sort (bucket, seq) keeping the index: positions are found again through a second pass over the sorted keys
      int[] o = new int[n];
      if (n > 1) {
         long[] s = a.clone();
         Arrays.sort(s);
         m = 0;
         for (int i = 0; i < t.length; i += 2) {
            Object k = t[i];
            if (k != null && k != GONE) {
               o[Arrays.binarySearch(s, a[m++])] = i;
            }
         }
      } else if (n == 1) {
         for (int i = 0; i < t.length; i += 2) {
            if (t[i] != null && t[i] != GONE) {
               o[0] = i;
            }
         }
      }
      java.lang.invoke.VarHandle.releaseFence();
      this.order = o;
      return o;
   }

   private V removeAt(int i) {
      Object[] t = this.tab;
      V old = this.value(i);
      this.bins[spread(this.hs[i >> 1]) & this.cap - 1]--;
      t[i] = GONE;
      t[i + 1] = null;
      this.size--;
      this.mods++;
      if (this.size == 0) {
         // no key left: drop the markers (an iterator still walking has nothing more to return)
         Arrays.fill(t, null);
         this.bits = 0L;
         this.used = 0;
         this.order = null;
      }
      return old;
   }

   @Override
   public int size() {
      return this.plain != null ? this.plain.size() : this.size;
   }

   @Override
   public boolean isEmpty() {
      return this.size() == 0;
   }

   @SuppressWarnings("unchecked")
   @Override
   public V get(Object key) {
      Object[] t = this.tab;
      if (t == null) {
         return this.plain == null ? null : this.plain.get(key);
      }
      if (key == null) {
         key = NULL;
      }
      int h = hash(key);
      int i = h * GOLDEN >>> this.shift & -2;
      while (true) {
         Object k = t[i];
         if (k == key) {
            return (V)t[i + 1];
         }
         if (k == null) {
            return null;
         }
         if (hash(k) == h && key.equals(k)) {
            return (V)t[i + 1];
         }
         i = i + 2 & t.length - 1;
      }
   }

   @Override
   public boolean containsKey(Object key) {
      return this.plain != null ? this.plain.containsKey(key) : this.find(key) >= 0;
   }

   @Override
   public V getOrDefault(Object key, V def) {
      if (this.plain != null) {
         return this.plain.getOrDefault(key, def);
      }
      int i = this.find(key);
      return i < 0 ? def : this.value(i);
   }

   @Override
   public boolean containsValue(Object value) {
      if (this.plain != null) {
         return this.plain.containsValue(value);
      }
      if (this.size > 0) {
         for (int i = 0; i < this.tab.length; i += 2) {
            Object k = this.tab[i];
            if (k != null && k != GONE && Objects.equals(value, this.tab[i + 1])) {
               return true;
            }
         }
      }
      return false;
   }

   @Override
   public V put(K key, V value) {
      if (this.plain != null) {
         return this.plain.put(key, value);
      }
      if (this.cap == 0) {
         this.resizeRule();
      }
      int i = this.find(key);
      if (i >= 0) {
         V old = this.value(i);
         this.tab[i + 1] = value;
         return old;
      }
      if (!this.insert(key, value, false)) {
         return this.plain.put(key, value);
      }
      if (this.size > this.threshold) {
         this.resizeRule();
      }
      return null;
   }

   @Override
   public V putIfAbsent(K key, V value) {
      if (this.plain != null) {
         return this.plain.putIfAbsent(key, value);
      }
      int i = this.find(key);
      if (i >= 0 && this.tab[i + 1] != null) {
         return this.value(i);
      }
      return this.put(key, value);
   }

   @Override
   public void putAll(Map<? extends K, ? extends V> m) {
      if (this.plain != null) {
         this.plain.putAll(m);
         return;
      }
      int s = m.size();
      if (s <= 0) {
         return;
      }
      if (this.cap == 0) {
         double dt = Math.ceil(s / (double)this.load);
         int t = dt < (double)(1 << 30) ? (int)dt : 1 << 30;
         if (t > this.threshold) {
            this.threshold = tableSizeFor(t);
         }
      } else {
         while (s > this.threshold && this.cap < 1 << 30) {
            this.resizeRule();
         }
      }
      for (Map.Entry<? extends K, ? extends V> e : m.entrySet()) {
         this.put(e.getKey(), e.getValue());
      }
   }

   @Override
   public V remove(Object key) {
      if (this.plain != null) {
         return this.plain.remove(key);
      }
      int i = this.find(key);
      return i < 0 ? null : this.removeAt(i);
   }

   @Override
   public boolean remove(Object key, Object value) {
      if (this.plain != null) {
         return this.plain.remove(key, value);
      }
      int i = this.find(key);
      if (i < 0 || !(this.tab[i + 1] == value || value != null && value.equals(this.tab[i + 1]))) {
         return false;
      }
      this.removeAt(i);
      return true;
   }

   @Override
   public void clear() {
      if (this.plain != null) {
         this.plain.clear();
         return;
      }
      this.mods++;
      if (this.size > 0 || this.used > 0) {
         Arrays.fill(this.tab, null);
         Arrays.fill(this.bins, (byte)0);
         this.size = 0;
         this.used = 0;
         this.bits = 0L;
         this.order = null;
         this.tailSeq = 0;
         this.headSeq = 0;
      }
   }

   @Override
   public boolean replace(K key, V oldValue, V newValue) {
      if (this.plain != null) {
         return this.plain.replace(key, oldValue, newValue);
      }
      int i = this.find(key);
      if (i < 0 || !(this.tab[i + 1] == oldValue || oldValue != null && oldValue.equals(this.tab[i + 1]))) {
         return false;
      }
      this.tab[i + 1] = newValue;
      return true;
   }

   @Override
   public V replace(K key, V value) {
      if (this.plain != null) {
         return this.plain.replace(key, value);
      }
      int i = this.find(key);
      if (i < 0) {
         return null;
      }
      V old = this.value(i);
      this.tab[i + 1] = value;
      return old;
   }

   /** What computeIfAbsent, compute and merge do before they look: HashMap grows when the LAST insertion went past the threshold. */
   private void computeResize() {
      if (this.size > this.threshold || this.cap == 0) {
         this.resizeRule();
      }
   }

   private void computeInsert(K key, V v) {
      if (!this.insert(key, v, true)) {
         // the same insertion by the plain map (its own head insertion and tree rule)
         this.plain.computeIfAbsent(key, k -> v);
      }
   }

   @Override
   public V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
      if (f == null) {
         throw new NullPointerException();
      }
      if (this.plain != null) {
         return this.plain.computeIfAbsent(key, f);
      }
      this.computeResize();
      int i = this.find(key);
      if (i >= 0 && this.tab[i + 1] != null) {
         return this.value(i);
      }
      int mc = this.mods;
      V v = f.apply(key);
      if (mc != this.mods) {
         throw new ConcurrentModificationException();
      }
      if (v == null) {
         return null;
      }
      if (i >= 0) {
         this.tab[i + 1] = v;
         return v;
      }
      this.computeInsert(key, v);
      return v;
   }

   @Override
   public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      if (f == null) {
         throw new NullPointerException();
      }
      if (this.plain != null) {
         return this.plain.computeIfPresent(key, f);
      }
      int i = this.find(key);
      if (i >= 0 && this.tab[i + 1] != null) {
         int mc = this.mods;
         V v = f.apply(key, this.value(i));
         if (mc != this.mods) {
            throw new ConcurrentModificationException();
         }
         if (v != null) {
            this.tab[i + 1] = v;
            return v;
         }
         this.removeAt(i);
      }
      return null;
   }

   @Override
   public V compute(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      if (f == null) {
         throw new NullPointerException();
      }
      if (this.plain != null) {
         return this.plain.compute(key, f);
      }
      this.computeResize();
      int i = this.find(key);
      int mc = this.mods;
      V v = f.apply(key, i < 0 ? null : this.value(i));
      if (mc != this.mods) {
         throw new ConcurrentModificationException();
      }
      if (i >= 0) {
         if (v != null) {
            this.tab[i + 1] = v;
         } else {
            this.removeAt(i);
         }
      } else if (v != null) {
         this.computeInsert(key, v);
      }
      return v;
   }

   @Override
   public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      if (value == null || f == null) {
         throw new NullPointerException();
      }
      if (this.plain != null) {
         return this.plain.merge(key, value, f);
      }
      this.computeResize();
      int i = this.find(key);
      if (i >= 0) {
         V v = value;
         if (this.tab[i + 1] != null) {
            int mc = this.mods;
            v = f.apply(this.value(i), value);
            if (mc != this.mods) {
               throw new ConcurrentModificationException();
            }
         }
         if (v != null) {
            this.tab[i + 1] = v;
         } else {
            this.removeAt(i);
         }
         return v;
      }
      this.computeInsert(key, value);
      return value;
   }

   @Override
   public void forEach(BiConsumer<? super K, ? super V> f) {
      if (this.plain != null) {
         this.plain.forEach(f);
         return;
      }
      if (f == null) {
         throw new NullPointerException();
      }
      if (this.size > 0) {
         int mc = this.mods;
         int[] o = this.order();
         Object[] t = this.tab;
         for (int j = 0, n = o.length; j < n; j++) {
            Object k = t[o[j]];
            if (k != GONE) {
               f.accept(this.key(k), this.value(o[j]));
               if (mc != this.mods) {
                  throw new ConcurrentModificationException(); // HashMap finishes the walk first; the exception is the same
               }
            }
         }
      }
   }

   @Override
   public void replaceAll(BiFunction<? super K, ? super V, ? extends V> f) {
      if (this.plain != null) {
         this.plain.replaceAll(f);
         return;
      }
      if (f == null) {
         throw new NullPointerException();
      }
      if (this.size > 0) {
         int mc = this.mods;
         int[] o = this.order();
         for (int j = 0, n = o.length; j < n; j++) {
            Object k = this.tab[o[j]];
            if (k != GONE) {
               V v = f.apply(this.key(k), this.value(o[j]));
               if (mc != this.mods) {
                  throw new ConcurrentModificationException();
               }
               this.tab[o[j] + 1] = v;
            }
         }
      }
   }

   /** An empty map of the same class, for clone(). */
   FlatHashMap<K, V> blank(float load) {
      return new FlatHashMap<>(0, load);
   }

   @Override
   public Object clone() {
      FlatHashMap<K, V> c = this.blank(this.load);
      c.threshold = 0;
      c.putAll(this);
      return c;
   }

   private Object writeReplace() {
      HashMap<K, V> p = new HashMap<>();
      p.putAll(this);
      return p;
   }

   /** mode 0 keys, 1 values, 2 entries */
   private final class It<T> implements Iterator<T> {
      private final int mode;
      private final int[] o;
      private final int n;
      private int j;
      private int next = -1;
      private int last = -1;
      private int mc;

      It(int mode) {
         this.mode = mode;
         this.mc = FlatHashMap.this.mods;
         if (FlatHashMap.this.size > 0) {
            this.o = FlatHashMap.this.order();
            this.n = this.o.length;
            this.step();
         } else {
            this.o = null;
            this.n = 0;
         }
      }

      private void step() {
         Object[] t = FlatHashMap.this.tab;
         while (this.j < this.n) {
            int i = this.o[this.j++];
            if (t[i] != GONE) {
               this.next = i;
               return;
            }
         }
         this.next = -1;
      }

      @Override
      public boolean hasNext() {
         return this.next >= 0;
      }

      @SuppressWarnings("unchecked")
      @Override
      public T next() {
         if (this.mc != FlatHashMap.this.mods) {
            throw new ConcurrentModificationException();
         }
         int i = this.next;
         if (i < 0) {
            throw new NoSuchElementException();
         }
         this.last = i;
         Object[] t = FlatHashMap.this.tab;
         Object k = t[i];
         Object r = this.mode == 1 ? t[i + 1] : this.mode == 0 ? FlatHashMap.this.key(k) : new E(FlatHashMap.this.key(k), FlatHashMap.this.value(i));
         this.step();
         return (T)r;
      }

      @Override
      public void remove() {
         if (this.last < 0) {
            throw new IllegalStateException();
         }
         if (this.mc != FlatHashMap.this.mods) {
            throw new ConcurrentModificationException();
         }
         FlatHashMap.this.removeAt(this.last);
         this.last = -1;
         this.mc = FlatHashMap.this.mods;
      }
   }

   private final class E implements Map.Entry<K, V> {
      private final K key;
      private V value;

      E(K key, V value) {
         this.key = key;
         this.value = value;
      }

      @Override
      public K getKey() {
         return this.key;
      }

      @Override
      public V getValue() {
         return this.value;
      }

      @Override
      public V setValue(V v) {
         V old = this.value;
         this.value = v;
         FlatHashMap.this.replace(this.key, v);
         return old;
      }

      @Override
      public int hashCode() {
         return Objects.hashCode(this.key) ^ Objects.hashCode(this.value);
      }

      @Override
      public boolean equals(Object o) {
         return o == this || o instanceof Map.Entry<?, ?> e && Objects.equals(this.key, e.getKey()) && Objects.equals(this.value, e.getValue());
      }

      @Override
      public String toString() {
         return this.key + "=" + this.value;
      }
   }

   private final class Keys extends AbstractSet<K> {
      @Override
      public int size() {
         return FlatHashMap.this.size();
      }

      @Override
      public void clear() {
         FlatHashMap.this.clear();
      }

      @Override
      public Iterator<K> iterator() {
         return FlatHashMap.this.plain != null ? FlatHashMap.this.plain.keySet().iterator() : new It<>(0);
      }

      @Override
      public boolean contains(Object o) {
         return FlatHashMap.this.containsKey(o);
      }

      @Override
      public boolean remove(Object o) {
         if (!FlatHashMap.this.containsKey(o)) {
            return false;
         }
         FlatHashMap.this.remove(o);
         return true;
      }
   }

   private final class Values extends AbstractCollection<V> {
      @Override
      public int size() {
         return FlatHashMap.this.size();
      }

      @Override
      public void clear() {
         FlatHashMap.this.clear();
      }

      @Override
      public Iterator<V> iterator() {
         return FlatHashMap.this.plain != null ? FlatHashMap.this.plain.values().iterator() : new It<>(1);
      }

      @Override
      public boolean contains(Object o) {
         return FlatHashMap.this.containsValue(o);
      }
   }

   private final class Entries extends AbstractSet<Map.Entry<K, V>> {
      @Override
      public int size() {
         return FlatHashMap.this.size();
      }

      @Override
      public void clear() {
         FlatHashMap.this.clear();
      }

      @Override
      public Iterator<Map.Entry<K, V>> iterator() {
         return FlatHashMap.this.plain != null ? FlatHashMap.this.plain.entrySet().iterator() : new It<>(2);
      }

      @Override
      public boolean contains(Object o) {
         return o instanceof Map.Entry<?, ?> e && FlatHashMap.this.containsKey(e.getKey()) && Objects.equals(FlatHashMap.this.get(e.getKey()), e.getValue());
      }

      @Override
      public boolean remove(Object o) {
         return o instanceof Map.Entry<?, ?> e && FlatHashMap.this.remove(e.getKey(), e.getValue());
      }
   }

   private transient Set<K> keyView;
   private transient Collection<V> valueView;
   private transient Set<Map.Entry<K, V>> entryView;

   @Override
   public Set<K> keySet() {
      Set<K> s = this.keyView;
      return s != null ? s : (this.keyView = new Keys());
   }

   @Override
   public Collection<V> values() {
      Collection<V> s = this.valueView;
      return s != null ? s : (this.valueView = new Values());
   }

   @Override
   public Set<Map.Entry<K, V>> entrySet() {
      Set<Map.Entry<K, V>> s = this.entryView;
      return s != null ? s : (this.entryView = new Entries());
   }
}
