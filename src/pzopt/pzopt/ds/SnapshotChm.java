package pzopt.ds;

import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.Collection;
import java.util.Enumeration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A ConcurrentHashMap (by type; every write and every walk is the superclass's) whose get reads an immutable flat copy once the map has been read
 * READS times its size without a write. The copy carries the version it was built at; each write raises the version before
 * the superclass changes anything and a copy of another version is not asked, so the answers are ordered as the superclass orders them.
 * Handing out a view (keySet, values, entrySet, keys, elements) ends the copies for good: their iterators can remove and setValue unseen.
 */
public class SnapshotChm<K, V> extends ConcurrentHashMap<K, V> {
   private static final long serialVersionUID = 1L;
   private static final int READS = 4;
   private static final java.util.concurrent.atomic.AtomicIntegerFieldUpdater<SnapshotChm> VERSION = java.util.concurrent.atomic.AtomicIntegerFieldUpdater.newUpdater(SnapshotChm.class, "version");
   private static final java.util.concurrent.atomic.AtomicIntegerFieldUpdater<SnapshotChm> WRITING = java.util.concurrent.atomic.AtomicIntegerFieldUpdater.newUpdater(SnapshotChm.class, "writing");

   /** A copy answers only while the version it was built at stands: no thread sees an older value after a newer one. */
   private record Copy<V>(ObjMap<Object, V> map, int version) {
   }

   private transient volatile Copy<V> copy;
   private transient volatile int version; // raised before every write
   private transient volatile int writing; // writes that have begun and not ended
   private transient volatile boolean viewed;
   private transient int reads;

   public SnapshotChm() {
   }

   public SnapshotChm(int capacity) {
      super(capacity);
   }

   public SnapshotChm(int capacity, float load) {
      super(capacity, load);
   }

   public SnapshotChm(int capacity, float load, int writers) {
      super(capacity, load, writers);
   }

   public SnapshotChm(Map<? extends K, ? extends V> m) {
      super(m.size()); // as ConcurrentHashMap(Map) of JDK 25: the same table, so the same order
      super.putAll(m);
   }

   @Override
   public V get(Object key) {
      Copy<V> c = this.copy;
      if (c != null && key != null && c.version == this.version) {
         return c.map.get(key);
      }
      if (!this.viewed && (++this.reads & 63) == 0 && this.reads > READS * this.size()) {
         this.build();
      }
      return super.get(key);
   }

   private synchronized void build() {
      int v = this.version;
      if (this.writing != 0 || this.viewed) { // asked after the version: a write that begins later raises it
         return;
      }
      this.reads = 0;
      ObjMap<Object, V> c = new ObjMap<>(this.size());
      super.forEach((k, x) -> c.put(k, x));
      this.copied();
      if (v == this.version) {
         this.copy = new Copy<>(c, v);
      }
   }

   /** For the test that forces the order of the threads: it overrides this, begin and wrote. */
   void copied() {
   }

   void begin() {
      WRITING.incrementAndGet(this);
      VERSION.incrementAndGet(this);
   }

   synchronized void wrote() {
      this.copy = null;
      this.reads = 0;
      WRITING.decrementAndGet(this);
   }

   private void view() {
      if (!this.viewed) {
         this.begin(); // the version first: whoever reads viewed as true must not be answered from a copy any more
         this.viewed = true;
         this.wrote();
      }
   }

   @Override
   public boolean containsKey(Object key) {
      return this.copy != null ? this.get(key) != null : super.containsKey(key);
   }

   @Override
   public V put(K key, V value) {
      this.begin();
      try {
         return super.put(key, value);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V putIfAbsent(K key, V value) {
      this.begin();
      try {
         return super.putIfAbsent(key, value);
      } finally {
         this.wrote();
      }
   }

   @Override
   public void putAll(Map<? extends K, ? extends V> m) {
      this.begin();
      try {
         super.putAll(m);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V remove(Object key) {
      this.begin();
      try {
         return super.remove(key);
      } finally {
         this.wrote();
      }
   }

   @Override
   public boolean remove(Object key, Object value) {
      this.begin();
      try {
         return super.remove(key, value);
      } finally {
         this.wrote();
      }
   }

   @Override
   public void clear() {
      this.begin();
      try {
         super.clear();
      } finally {
         this.wrote();
      }
   }

   @Override
   public boolean replace(K key, V a, V b) {
      this.begin();
      try {
         return super.replace(key, a, b);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V replace(K key, V value) {
      this.begin();
      try {
         return super.replace(key, value);
      } finally {
         this.wrote();
      }
   }

   @Override
   public void replaceAll(BiFunction<? super K, ? super V, ? extends V> f) {
      this.begin();
      try {
         super.replaceAll(f);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V computeIfPresent(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      this.begin();
      try {
         return super.computeIfPresent(key, f);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V compute(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      this.begin();
      try {
         return super.compute(key, f);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      this.begin();
      try {
         return super.merge(key, value, f);
      } finally {
         this.wrote();
      }
   }

   @Override
   public V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
      V v = this.copy == null ? null : this.get(key); // a hit writes nothing
      if (v != null) {
         return v;
      }
      this.begin();
      try {
         return super.computeIfAbsent(key, f);
      } finally {
         this.wrote();
      }
   }

   @Override
   public ConcurrentHashMap.KeySetView<K, V> keySet() {
      this.view();
      return super.keySet();
   }

   @Override
   public Collection<V> values() {
      this.view();
      return super.values();
   }

   @Override
   public Set<Map.Entry<K, V>> entrySet() {
      this.view();
      return super.entrySet();
   }

   @Override
   public Enumeration<K> keys() {
      this.view();
      return super.keys();
   }

   @Override
   public Enumeration<V> elements() {
      this.view();
      return super.elements();
   }

   /** This view can add keys too. */
   @Override
   public ConcurrentHashMap.KeySetView<K, V> keySet(V mapped) {
      this.view();
      return super.keySet(mapped);
   }
}
