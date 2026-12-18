package zombie.popman;

import gnu.trove.set.hash.THashSet;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import zombie.debug.DebugOptions;
import zombie.network.statistics.counters.ObjectPoolCounter;

public class ObjectPool<T> extends ObjectPoolCounter {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.popman.ObjectPool");
   }

   public static final int DEFAULT_MAX_SIZE = 1024;
   private final ObjectPool.Allocator<T> allocator;
   private final ArrayDeque<T> pool = pzopt.Ds.OBJECT_POOLS ? null : new ArrayDeque<>(); // pzopt: dsObjectPools
   private final pzopt.ds.FreeRing<T> pzoptPool = pzopt.Ds.OBJECT_POOLS ? new pzopt.ds.FreeRing<>() : null; // pzopt: dsObjectPools
   private volatile int maxSize;
   private final THashSet<T> containsSet = new THashSet<T>() {
      protected boolean equals(Object notnull, Object two) {
         return two != null && two != REMOVED && notnull == two;
      }
   };

   public ObjectPool(String name) {
      this(null, name, 1024);
   }

   public ObjectPool(ObjectPool.Allocator<T> alloc, String name) {
      this(alloc, name, 1024);
   }

   public ObjectPool(ObjectPool.Allocator<T> alloc, String name, int maxSize) {
      super(name);
      this.allocator = alloc;
      this.maxSize = maxSize;
      this.containsSet.setAutoCompactionFactor(0.0F);
   }

   public synchronized void setMaxSize(int size) {
      this.maxSize = size;
      boolean checkContains = DebugOptions.instance.checks.objectPoolContains.getValue();

      while ((pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.size() : this.pool.size()) > size) { // pzopt: dsObjectPools
         T obj = (pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.removeFirst() : this.pool.removeFirst()); // pzopt: dsObjectPools
         if (checkContains) {
            this.containsSet.remove(obj);
         }
      }
   }

   public synchronized T alloc() {
      if ((pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.isEmpty() : this.pool.isEmpty())) { // pzopt: dsObjectPools
         return this.makeObject();
      }

      T obj = (pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.removeFirst() : this.pool.removeFirst()); // pzopt: dsObjectPools
      if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
         this.containsSet.remove(obj);
      }

      return obj;
   }

   public synchronized void release(T obj) {
      if (obj != null) {
         if ((pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.size() : this.pool.size()) >= this.maxSize) { // pzopt: dsObjectPools
            return;
         }

         if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
            if (this.containsSet.contains(obj)) {
               return;
            }

            this.containsSet.add(obj);
         }

         if (pzopt.Ds.OBJECT_POOLS) this.pzoptPool.add(obj); else // pzopt: dsObjectPools
         this.pool.add(obj);
      }
   }

   public synchronized void release(List<T> objs) {
      for (int i = 0; i < objs.size(); i++) {
         if (objs.get(i) != null) {
            this.release(objs.get(i));
         }
      }
   }

   public synchronized void release(Iterable<T> objs) {
      for (T val : objs) {
         if (val != null) {
            this.release(val);
         }
      }
   }

   public synchronized void release(T[] objs) {
      if (objs != null) {
         for (int i = 0; i < objs.length; i++) {
            if (objs[i] != null) {
               this.release(objs[i]);
            }
         }
      }
   }

   public synchronized void releaseAll(List<T> objs) {
      for (int i = 0; i < objs.size(); i++) {
         if (objs.get(i) != null) {
            this.release(objs.get(i));
         }
      }
   }

   public synchronized void releaseAll(Collection<T> objs) {
      for (T obj : objs) {
         this.release(obj);
      }
   }

   public synchronized void clear() {
      if (pzopt.Ds.OBJECT_POOLS) this.pzoptPool.clear(); else // pzopt: dsObjectPools
      this.pool.clear();
      if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
         this.containsSet.clear();
      }
   }

   protected T makeObject() {
      if (this.allocator != null) {
         return this.allocator.allocate();
      } else {
         throw new UnsupportedOperationException(
            "Allocator is null. The ObjectPool is intended to be used with an allocator, or with the function makeObject overridden in a subclass."
         );
      }
   }

   public synchronized void forEach(Consumer<T> consumer) {
      if (pzopt.Ds.OBJECT_POOLS) this.pzoptPool.forEach(consumer); else // pzopt: dsObjectPools
      this.pool.forEach(consumer);
   }

   public int size() {
      return (pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.size() : this.pool.size()); // pzopt: dsObjectPools
   }

   public interface Allocator<T> {
      T allocate();
   }
}
