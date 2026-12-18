package zombie.util;

import gnu.trove.set.hash.THashSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import zombie.network.statistics.counters.PoolCounter;
import zombie.network.statistics.data.PerformanceStatistic;
import zombie.util.list.PZArrayUtil;

public final class Pool<PO extends IPooledObject> {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.util.Pool");
   }

   public static final int DEFAULT_MAX_FREE = 16384;
   private final Supplier<PO> allocator;
   private final int id;
   private volatile int maxFree = 16384;
   private volatile PoolCounter monitoringPoolCounter;
   private final ThreadLocal<Pool.PoolStacks> stacks = ThreadLocal.withInitial(Pool.PoolStacks::new);

   public PoolCounter getMonitoringPoolCounter() {
      return this.monitoringPoolCounter;
   }

   public void setMonitoringPoolCounter(PoolCounter foundCounter) {
      this.monitoringPoolCounter = foundCounter;
   }

   public ThreadLocal<Pool.PoolStacks> getPoolStacks() {
      return this.stacks;
   }

   public Pool(Supplier<PO> allocator) {
      this.allocator = allocator;
      this.id = PoolIDGenerator.getNewID();
   }

   public int getID() {
      return this.id;
   }

   @Override
   public int hashCode() {
      return Objects.hashCode(this.id);
   }

   public PO alloc() {
      Supplier<PO> allocator = this.allocator;
      Pool.PoolStacks poolStacks = this.stacks.get();
      PO newInstance;
      boolean isReused;
      synchronized (poolStacks.lock) {
         THashSet<IPooledObject> usedStack = poolStacks.inUse;
         List<IPooledObject> releasedStack = poolStacks.released;
         IPooledObject newObj;
         if (!releasedStack.isEmpty()) {
            newObj = releasedStack.removeLast();
            isReused = true;
         } else {
            newObj = allocator.get();
            if (newObj == null) {
               throw new NullPointerException("Allocator returned a nullPtr. This is not allowed.");
            }

            newObj.setPool(new Pool.PoolReference((Pool<IPooledObject>)(Pool<?>)this, poolStacks));
            isReused = false;
         }

         newObj.setFree(false);
         if (pzopt.Ds.POOL) { // pzopt: dsPool
            long pzoptT = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_POOL_ALLOC) : 0L; // pzopt: devDsCost
            boolean pzoptOn = pzopt.Ds.poolOn(); // pzopt
            if (pzoptOn) poolStacks.pzoptAdd(newObj); else usedStack.add(newObj); // pzopt
            if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_POOL_ALLOC, pzoptT); // pzopt
            if (pzopt.Ds.KEEP) { // pzopt: both forms hold every object in use
               if (pzoptOn) usedStack.add(newObj); else poolStacks.pzoptAdd(newObj); // pzopt
            } // pzopt
         } else // pzopt
         usedStack.add(newObj);
         newInstance = (PO)newObj;
      }

      PerformanceStatistic.getInstance().onPooledObjectAlloc(this, newInstance, isReused, poolStacks);
      return newInstance;
   }

   public void release(IPooledObject item) {
      Pool.PoolReference itemPoolRef = item.getPoolReference();
      Pool<IPooledObject> itemPool = itemPoolRef.getPool();
      Pool.PoolStacks itemStacks = itemPoolRef.getPoolStacks();
      synchronized (itemStacks.lock) {
         this.releaseItemInternal(item, itemStacks, itemPool);
      }

      PerformanceStatistic.getInstance().onPooledObjectReleased((Pool<IPooledObject>)(Pool<?>)this, item, itemStacks);
   }

   private void releaseItemInternal(IPooledObject item, Pool.PoolStacks poolStacks, Pool<IPooledObject> itemPool) {
      THashSet<IPooledObject> usedStack = poolStacks.inUse;
      List<IPooledObject> releasedStack = poolStacks.released;
      if (itemPool != this) {
         throw new UnsupportedOperationException("Cannot release item. Not owned by this pool.");
      }

      if (item.isFree()) {
         throw new UnsupportedOperationException("Cannot release item. Already released.");
      }

      if (!(pzopt.Ds.POOL ? poolStacks.pzoptTake(item) : usedStack.remove(item))) { // pzopt: dsPool
         throw new UnsupportedOperationException("Attempting to release PooledObject not in Pool, possibly releasing on different thread than alloc. " + item);
      }

      item.setFree(true);
      if (releasedStack.size() < this.maxFree) {
         releasedStack.add(item);
      }

      item.onReleased();
   }

   public static <E> E tryRelease(E obj) {
      IPooledObject pooledObject = (IPooledObject)Type.tryCastTo(obj, IPooledObject.class);
      if (pooledObject != null && !pooledObject.isFree()) {
         pooledObject.release();
         return null;
      } else if (obj instanceof List<?> list) {
         PZArrayUtil.forEach(list, Pool::tryRelease);
         list.clear();
         return obj;
      } else if (obj instanceof Collection<?> collection) {
         PZArrayUtil.forEach(collection, Pool::tryRelease);
         collection.clear();
         return obj;
      } else if (obj instanceof Iterable<?> iterable) {
         PZArrayUtil.forEach(iterable, Pool::tryRelease);
         return obj;
      } else {
         return null;
      }
   }

   public static <E extends IPooledObject> E tryRelease(E pooledObject) {
      if (pooledObject != null && !pooledObject.isFree()) {
         pooledObject.release();
      }

      return null;
   }

   public static <E extends IPooledObject> E[] tryRelease(E[] objArray) {
      PZArrayUtil.forEach(objArray, Pool::tryRelease);
      return null;
   }

   public static final class PoolReference {
      final Pool<IPooledObject> pool;
      final Pool.PoolStacks poolStacks;
      int pzoptPlace = -1; // pzopt: dsPool, where this reference stands in poolStacks.pzoptUsed, -1 = not in use
      IPooledObject pzoptItem; // pzopt: dsPool, the object that carries this reference

      private PoolReference(Pool<IPooledObject> pool, Pool.PoolStacks poolStacks) {
         this.pool = pool;
         this.poolStacks = poolStacks;
      }

      public Pool<IPooledObject> getPool() {
         return this.pool;
      }

      private Pool.PoolStacks getPoolStacks() {
         return this.poolStacks;
      }

      public void release(IPooledObject item) {
         this.pool.release(item);
      }
   }

   public static final class PoolStacks {
      final THashSet<IPooledObject> inUse = new THashSet();
      final List<IPooledObject> released = new ArrayList<>();
      final Object lock = new Object();
      private Pool.PoolReference[] pzoptUsed = pzopt.Ds.POOL ? new Pool.PoolReference[16] : null; // pzopt: dsPool, the references of the objects in use, in no order (guarded by lock)
      private int pzoptUsedN; // pzopt: dsPool
      private int pzoptChanges; // pzopt: dsPool
      private THashSet<IPooledObject> pzoptView; // pzopt: dsPool, getInUse's set and the change it was built at
      private int pzoptViewAt = -1; // pzopt: dsPool
      private final java.util.IdentityHashMap<IPooledObject, IPooledObject> pzoptIds = pzopt.Ds.V_POOL_IDSET ? new java.util.IdentityHashMap<>() : null; // pzopt: dsPool variant

      /** pzopt: dsPool. Lock held: the object is in use. An object already in stays in once, as in the set. */
      void pzoptAdd(IPooledObject item) { // pzopt
         this.pzoptChanges++; // pzopt
         if (pzopt.Ds.V_POOL_IDSET) { // pzopt
            this.pzoptIds.put(item, item); // pzopt
            return; // pzopt
         } // pzopt
         Pool.PoolReference ref = item.getPoolReference(); // pzopt
         if (ref.pzoptPlace >= 0) { // pzopt
            return; // pzopt
         } // pzopt
         int n = this.pzoptUsedN; // pzopt
         if (n == this.pzoptUsed.length) { // pzopt
            this.pzoptUsed = java.util.Arrays.copyOf(this.pzoptUsed, n * 2); // pzopt
         } // pzopt
         this.pzoptUsed[n] = ref; // pzopt
         ref.pzoptItem = item; // pzopt
         ref.pzoptPlace = n; // pzopt
         this.pzoptUsedN = n + 1; // pzopt
      } // pzopt

      private boolean pzoptRemove(IPooledObject item) { // pzopt
         this.pzoptChanges++; // pzopt
         if (pzopt.Ds.V_POOL_IDSET) { // pzopt
            return this.pzoptIds.remove(item) != null; // pzopt
         } // pzopt
         Pool.PoolReference ref = item.getPoolReference(); // pzopt
         int i = ref.pzoptPlace; // pzopt
         if (i < 0 || i >= this.pzoptUsedN || this.pzoptUsed[i] != ref) { // pzopt
            return false; // pzopt
         } // pzopt
         int n = --this.pzoptUsedN; // pzopt
         Pool.PoolReference last = this.pzoptUsed[n]; // pzopt
         this.pzoptUsed[i] = last; // pzopt
         last.pzoptPlace = i; // pzopt
         this.pzoptUsed[n] = null; // pzopt
         ref.pzoptPlace = -1; // pzopt: after the line above: the removed one may be the last
         return true; // pzopt
      } // pzopt

      /** pzopt: dsPool. Lock held: {@code inUse.remove(item)} in the form(s) kept. */
      boolean pzoptTake(IPooledObject item) { // pzopt
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_POOL_RELEASE) : 0L; // pzopt: devDsCost
         boolean on = pzopt.Ds.poolOn(); // pzopt
         boolean was = on ? this.pzoptRemove(item) : this.inUse.remove(item); // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_POOL_RELEASE, t); // pzopt
         if (pzopt.Ds.KEEP) { // pzopt
            boolean other = on ? this.inUse.remove(item) : this.pzoptRemove(item); // pzopt
            if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_POOL, other == was && this.inUse.size() == this.pzoptCount(), "in use", other, was); // pzopt
         } // pzopt
         return was; // pzopt
      } // pzopt

      private int pzoptCount() { // pzopt
         return pzopt.Ds.V_POOL_IDSET ? this.pzoptIds.size() : this.pzoptUsedN; // pzopt
      } // pzopt

      /** pzopt: dsPool. The objects in use as a set, built when a caller asks and kept until the next change (ragdolls, a debug panel). */
      private THashSet<IPooledObject> pzoptInUseSet() { // pzopt
         synchronized (this.lock) { // pzopt
            if (this.pzoptViewAt != this.pzoptChanges) { // pzopt
               THashSet<IPooledObject> set = new THashSet(); // pzopt
               set.setAutoCompactionFactor(0.0F); // pzopt
               if (pzopt.Ds.V_POOL_IDSET) { // pzopt
                  set.addAll(this.pzoptIds.keySet()); // pzopt
               } else { // pzopt
                  for (int i = 0; i < this.pzoptUsedN; i++) { // pzopt
                     set.add(this.pzoptUsed[i].pzoptItem); // pzopt
                  } // pzopt
               } // pzopt
               this.pzoptView = set; // pzopt
               this.pzoptViewAt = this.pzoptChanges; // pzopt
            } // pzopt
            return this.pzoptView; // pzopt
         } // pzopt
      } // pzopt

      private volatile PoolCounter poolMonitoringCounter;

      PoolStacks() {
         this.inUse.setAutoCompactionFactor(0.0F);
      }

      public THashSet<IPooledObject> getInUse() {
         return pzopt.Ds.POOL && !pzopt.Ds.KEEP ? this.pzoptInUseSet() : this.inUse; // pzopt: dsPool
      }

      public List<IPooledObject> getReleased() {
         return this.released;
      }

      public int getTotalObjectsCount() {
         synchronized (this.lock) {
            return (pzopt.Ds.POOL ? this.pzoptCount() : this.inUse.size()) + this.released.size(); // pzopt: dsPool
         }
      }

      public int getUsedCount() {
         synchronized (this.lock) {
            return pzopt.Ds.POOL ? this.pzoptCount() : this.inUse.size(); // pzopt: dsPool
         }
      }

      public int getReleasedCount() {
         synchronized (this.lock) {
            return this.released.size();
         }
      }

      public boolean isBeingMonitoredBy(PoolCounter counter) {
         return this.poolMonitoringCounter == counter;
      }

      public PoolCounter getPoolMonitoringCounter() {
         return this.poolMonitoringCounter;
      }

      public void setPoolMonitoringCounter(PoolCounter foundCounter) {
         this.poolMonitoringCounter = foundCounter;
      }
   }
}
