package pzopt.ds;

import java.util.HashMap;
import java.util.Map;

/** Dev (pzopt.dsRewrite, hashmap:trace): a HashMap that counts found and not found per place it was made, and its threads ({@link Traced}). */
public class TracedHashMap<K, V> extends HashMap<K, V> {
   private static final long serialVersionUID = 1L;
   private final transient Traced traced = new Traced("HashMap");

   public TracedHashMap() {
   }

   public TracedHashMap(int n) {
      super(n);
   }

   public TracedHashMap(int n, float f) {
      super(n, f);
   }

   public TracedHashMap(Map<? extends K, ? extends V> m) {
      super(m);
   }

   private void ask(Object k) {
      if (this.traced != null) {
         this.traced.note();
         this.traced.asked(k, super.containsKey(k), super.size());
      }
   }

   @Override
   public V get(Object k) {
      this.ask(k);
      return super.get(k);
   }

   @Override
   public V getOrDefault(Object k, V d) {
      this.ask(k);
      return super.getOrDefault(k, d);
   }

   @Override
   public boolean containsKey(Object k) {
      this.ask(k);
      return super.containsKey(k);
   }

   @Override
   public V put(K k, V v) {
      if (this.traced != null) {
         this.traced.note();
      }
      return super.put(k, v);
   }

   @Override
   public V remove(Object k) {
      if (this.traced != null) {
         this.traced.note();
      }
      return super.remove(k);
   }
}
