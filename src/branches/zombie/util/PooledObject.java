package zombie.util;

import zombie.util.Pool.PoolReference;

public abstract class PooledObject implements IPooledObject {
   private boolean isFree = true;
   private PoolReference pool;

   public final PoolReference getPoolReference() {
      return this.pool;
   }

   public final synchronized void setPool(PoolReference pool) {
      this.pool = pool;
   }

   public final synchronized void release() {
      if (this.pool != null) {
         synchronized (this.pool.pool) {
            this.pool.release(this);
         }
      } else {
         this.onReleased();
      }
   }

   public final synchronized boolean isFree() {
      return this.isFree;
   }

   public final synchronized void setFree(boolean isFree) {
      this.isFree = isFree;
   }

   /** pzopt: B454 (conditions pass), only the pool's own lock (PoolStacks.lock, taken in Pool.release); the object's and the pool's outer one fall away. */
   private void pzoptBr454_release() { // pzopt
      PoolReference p = this.pool;
      if (p != null) {
         p.release(this);
      } else {
         this.onReleased();
      }
   }

   private void pzoptBr454c_release() { // pzopt: check, nothing is released twice (what the dropped locks could have hidden)
      if (this.pool != null) {
         pzopt.Br.check(454, false, this.isFree);
      }
      this.pzoptStock_release();
   }

   private void pzoptStock_release() { // pzopt
      throw new IllegalStateException();
   }

}
