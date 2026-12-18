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
   // pzopt: loops=K5, this pool's class keeps the game's release(T): a list can be released without one call (and one re-entered lock) per element
   private static final ClassValue<Boolean> PZOPT_PLAIN = new PzoptPlain(); // pzopt: loops=K5, a named class: an anonymous one would take the name ObjectPool$1 of the game's containsSet strategy

   /** pzopt: loops=K5, true when the pool class does not override release(Object). */
   private static final class PzoptPlain extends ClassValue<Boolean> { // pzopt: loops=K5
      @Override // pzopt: loops=K5
      protected Boolean computeValue(Class<?> c) { // pzopt: loops=K5
         try { // pzopt: loops=K5
            return c.getMethod("release", Object.class).getDeclaringClass() == ObjectPool.class; // pzopt: loops=K5, an override (CCObstacle, CCEdgeRing, Mesh pools) has its own bridge release(Object)
         } catch (NoSuchMethodException e) { // pzopt: loops=K5
            return false; // pzopt: loops=K5
         } // pzopt: loops=K5
      } // pzopt: loops=K5
   } // pzopt: loops=K5
   private final boolean pzoptPlain = PZOPT_PLAIN.get(this.getClass()); // pzopt: loops=K5

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.popman.ObjectPool"); // pzopt
   }

   private final THashSet<T> containsSet = new THashSet<T>() {
      @Override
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
      if (this.pzoptPlain && pzopt.LoopAb.on(pzopt.LoopAb.I_K5)) { // pzopt: loops=K5
         this.pzoptRelease(objs); // pzopt: loops=K5
         return; // pzopt: loops=K5
      } // pzopt: loops=K5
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
      if (this.pzoptPlain && pzopt.LoopAb.on(pzopt.LoopAb.I_K5)) { // pzopt: loops=K5
         this.pzoptRelease(objs); // pzopt: loops=K5
         return; // pzopt: loops=K5
      } // pzopt: loops=K5
      for (int i = 0; i < objs.size(); i++) {
         if (objs.get(i) != null) {
            this.release(objs.get(i));
         }
      }
   }

   /**
    * pzopt: loops=K5, release(T) for every non-null element written into the walk, under the lock the caller holds: the debug option and the
    * limit are read once (maxSize is written only by setMaxSize, which takes the same lock), and once the pool is full no later element can enter
    * (the game's release returns at once for each of them), so the walk stops there.
    */
   private void pzoptRelease(List<T> objs) {
      boolean pzoptCheck = DebugOptions.instance.checks.objectPoolContains.getValue(); // pzopt: loops=K5
      int pzoptMax = this.maxSize; // pzopt: loops=K5
      for (int i = 0; i < objs.size(); i++) { // pzopt: loops=K5, the size read every step as the game's walk does
         T obj = objs.get(i); // pzopt: loops=K5
         if (obj != null) { // pzopt: loops=K5
            if (this.pzoptSize() >= pzoptMax) { // pzopt: loops=K5 (merge: the store dsObjectPools picked)
               return; // pzopt: loops=K5
            } // pzopt: loops=K5
            if (pzoptCheck) { // pzopt: loops=K5
               if (this.containsSet.contains(obj)) { // pzopt: loops=K5
                  continue; // pzopt: loops=K5
               } // pzopt: loops=K5
               this.containsSet.add(obj); // pzopt: loops=K5
            } // pzopt: loops=K5
            this.pzoptAdd(obj); // pzopt: loops=K5 (merge: the store dsObjectPools picked)
         } // pzopt: loops=K5
      } // pzopt: loops=K5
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

   @Override
   public int size() {
      return (pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.size() : this.pool.size()); // pzopt: dsObjectPools
   }

   /** pzopt: merge-all, the pool's size in whichever store dsObjectPools picked (loops K5 and conditions B249 add straight into it). */
   private int pzoptSize() { // pzopt: merge
      return pzopt.Ds.OBJECT_POOLS ? this.pzoptPool.size() : this.pool.size(); // pzopt: merge
   } // pzopt: merge

   private void pzoptAdd(T obj) { // pzopt: merge
      if (pzopt.Ds.OBJECT_POOLS) this.pzoptPool.add(obj); else this.pool.add(obj); // pzopt: merge
   } // pzopt: merge

   public interface Allocator<T> {
      T allocate();
   }

   /** pzopt: B249, a list under one lock, the debug option and the room asked once. */
   public synchronized void pzoptBr249_release(List<T> objs) {
      if (!this.pzoptPlain || DebugOptions.instance.checks.objectPoolContains.getValue()) { // pzopt: B249 (merge fix: a pool class with its own release(T), CCObstacle / CCEdgeRing / Mesh / InventoryItemListPool, cleans each object there)
         this.pzoptStock_release(objs);
         return;
      }
      int room = this.maxSize - this.pzoptSize(); // pzopt: B249 (merge: the store dsObjectPools picked)
      for (int i = 0; i < objs.size() && room > 0; i++) {
         T obj = objs.get(i);
         if (obj != null) {
            this.pzoptAdd(obj); // pzopt: B249 (merge: the store dsObjectPools picked)
            room--;
         }
      }
   }

   public synchronized void pzoptStock_release(List<T> objs) { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B249 */
   public synchronized void pzoptBr249_releaseAll(List<T> objs) {
      if (!this.pzoptPlain || DebugOptions.instance.checks.objectPoolContains.getValue()) { // pzopt: B249 (merge fix: a pool class with its own release(T), CCObstacle / CCEdgeRing / Mesh / InventoryItemListPool, cleans each object there)
         this.pzoptStock_releaseAll(objs);
         return;
      }
      int room = this.maxSize - this.pzoptSize(); // pzopt: B249 (merge: the store dsObjectPools picked)
      for (int i = 0; i < objs.size() && room > 0; i++) {
         T obj = objs.get(i);
         if (obj != null) {
            this.pzoptAdd(obj); // pzopt: B249 (merge: the store dsObjectPools picked)
            room--;
         }
      }
   }

   public synchronized void pzoptStock_releaseAll(List<T> objs) { // pzopt
      throw new IllegalStateException();
   }

}
