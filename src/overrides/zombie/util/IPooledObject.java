package zombie.util;

import java.util.List;
import zombie.util.Pool.PoolReference;
import zombie.util.list.PZArrayUtil;

public interface IPooledObject {
   PoolReference getPoolReference();

   void setPool(PoolReference var1);

   void release();

   boolean isFree();

   void setFree(boolean var1);

   default void onReleased() {
   }

   static <E extends IPooledObject> E[] tryReleaseAndBlank(E[] list) {
      return (E[])(list != null ? releaseAndBlank(list) : null);
   }

   static <E extends IPooledObject> E[] releaseAndBlank(E[] list) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K15)) { // pzopt: loops=K15, PZArrayUtil.forEach(E[]) written out: Pool.tryRelease called directly, not through the shared helper's consumer
         if (list != null) { // pzopt: loops=K15, isNullOrEmpty: an empty array has no step
            for (int pzoptI = 0, pzoptN = list.length; pzoptI < pzoptN; pzoptI++) { // pzopt: loops=K15
               Pool.tryRelease((IPooledObject)list[pzoptI]); // pzopt: loops=K15, the overload the method reference names
            } // pzopt: loops=K15
         } // pzopt: loops=K15
         return null; // pzopt: loops=K15
      } // pzopt: loops=K15
      PZArrayUtil.forEach(list, Pool::tryRelease);
      return null;
   }

   static void release(List<? extends IPooledObject> list) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K15)) { // pzopt: loops=K15, PZArrayUtil.forEach(List) written out: the count read once, a null list throws at clear() as before
         if (list != null) { // pzopt: loops=K15
            for (int pzoptI = 0, pzoptN = list.size(); pzoptI < pzoptN; pzoptI++) { // pzopt: loops=K15
               Pool.tryRelease((IPooledObject)list.get(pzoptI)); // pzopt: loops=K15
            } // pzopt: loops=K15
         } // pzopt: loops=K15
         list.clear(); // pzopt: loops=K15
         return; // pzopt: loops=K15
      } // pzopt: loops=K15
      PZArrayUtil.forEach(list, Pool::tryRelease);
      list.clear();
   }
}
