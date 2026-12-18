package zombie.popman;

import gnu.trove.set.hash.THashSet;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import zombie.debug.DebugOptions;
import zombie.network.statistics.counters.ObjectPoolCounter;

public class ObjectPool<T> extends ObjectPoolCounter {
   public static final int DEFAULT_MAX_SIZE = 1024;
   private final ObjectPool.Allocator<T> allocator;
   private final ArrayDeque<T> pool = new ArrayDeque<>();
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

      while (this.pool.size() > size) {
         T obj = this.pool.removeFirst();
         if (checkContains) {
            this.containsSet.remove(obj);
         }
      }
   }

   public synchronized T alloc() {
      if (this.pool.isEmpty()) {
         return this.makeObject();
      }

      T obj = this.pool.removeFirst();
      if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
         this.containsSet.remove(obj);
      }

      return obj;
   }

   public synchronized void release(T obj) {
      if (obj != null) {
         if (this.pool.size() >= this.maxSize) {
            return;
         }

         if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
            if (this.containsSet.contains(obj)) {
               return;
            }

            this.containsSet.add(obj);
         }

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
      this.pool.forEach(consumer);
   }

   public int size() {
      return this.pool.size();
   }

   public interface Allocator<T> {
      T allocate();
   }

   /** pzopt: B249, a list under one lock, the debug option and the room asked once. */
   public synchronized void pzoptBr249_release(List<T> objs) {
      if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
         this.pzoptStock_release(objs);
         return;
      }
      int room = this.maxSize - this.pool.size();
      for (int i = 0; i < objs.size() && room > 0; i++) {
         T obj = objs.get(i);
         if (obj != null) {
            this.pool.add(obj);
            room--;
         }
      }
   }

   public synchronized void pzoptStock_release(List<T> objs) { // pzopt
      throw new IllegalStateException();
   }

   /** pzopt: B249 */
   public synchronized void pzoptBr249_releaseAll(List<T> objs) {
      if (DebugOptions.instance.checks.objectPoolContains.getValue()) {
         this.pzoptStock_releaseAll(objs);
         return;
      }
      int room = this.maxSize - this.pool.size();
      for (int i = 0; i < objs.size() && room > 0; i++) {
         T obj = objs.get(i);
         if (obj != null) {
            this.pool.add(obj);
            room--;
         }
      }
   }

   public synchronized void pzoptStock_releaseAll(List<T> objs) { // pzopt
      throw new IllegalStateException();
   }

}
