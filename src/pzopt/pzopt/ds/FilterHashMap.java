package pzopt.ds;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/** java.util.HashMap itself plus a 64-bit filter word in the map object: a clear bit means the key is not here, answered without reading the table. Removing leaves the bit, clear() resets the word. */
public class FilterHashMap<K, V> extends HashMap<K, V> {
   private static final long serialVersionUID = 1L;
   private transient long bits;

   public FilterHashMap() {
   }

   public FilterHashMap(int capacity) {
      super(capacity);
   }

   public FilterHashMap(int capacity, float load) {
      super(capacity, load);
   }

   public FilterHashMap(Map<? extends K, ? extends V> m) {
      this.putAll(m);
   }

   private static long bit(Object key) {
      return key == null ? 1L : 1L << (key.hashCode() * 0x9E3779B9 >>> 26);
   }

   @Override
   public V get(Object key) {
      return (this.bits & bit(key)) == 0L ? null : super.get(key);
   }

   @Override
   public boolean containsKey(Object key) {
      return (this.bits & bit(key)) != 0L && super.containsKey(key);
   }

   @Override
   public V getOrDefault(Object key, V def) {
      return (this.bits & bit(key)) == 0L ? def : super.getOrDefault(key, def);
   }

   @Override
   public V put(K key, V value) {
      this.bits |= bit(key);
      return super.put(key, value);
   }

   @Override
   public V putIfAbsent(K key, V value) {
      this.bits |= bit(key);
      return super.putIfAbsent(key, value);
   }

   @Override
   public void putAll(Map<? extends K, ? extends V> m) {
      for (K k : m.keySet()) {
         this.bits |= bit(k);
      }
      super.putAll(m);
   }

   @Override
   public V computeIfAbsent(K key, Function<? super K, ? extends V> f) {
      this.bits |= bit(key);
      return super.computeIfAbsent(key, f);
   }

   @Override
   public V compute(K key, BiFunction<? super K, ? super V, ? extends V> f) {
      this.bits |= bit(key);
      return super.compute(key, f);
   }

   @Override
   public V merge(K key, V value, BiFunction<? super V, ? super V, ? extends V> f) {
      this.bits |= bit(key);
      return super.merge(key, value, f);
   }

   @Override
   public void clear() {
      super.clear();
      this.bits = 0L;
   }

   private void readObject(ObjectInputStream s) throws IOException, ClassNotFoundException {
      s.defaultReadObject();
      for (K k : this.keySet()) {
         this.bits |= bit(k);
      }
   }
}
