package zombie.core.utils;

import java.util.ArrayList;

public final class DirectBufferAllocator {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.utils.DirectBufferAllocator"); // pzopt
   }

   private static final Object LOCK = "DirectBufferAllocator.LOCK";
   private static final ArrayList<WrappedBuffer> ALL = new ArrayList<>();

   public static WrappedBuffer allocate(int size) {
      synchronized (LOCK) {
         destroyDisposed();
         WrappedBuffer wrapped = new WrappedBuffer(size);
         if (pzopt.LoopAb.B16) { // pzopt: loops=B16
            wrapped.pzoptAt = ALL.size(); // pzopt: loops=B16
            PZOPT_LIVE.addAndGet(wrapped.capacity()); // pzopt: loops=B16
         } // pzopt: loops=B16
         ALL.add(wrapped);
         return wrapped;
      }
   }

   private static final java.util.concurrent.atomic.AtomicLong PZOPT_LIVE = new java.util.concurrent.atomic.AtomicLong(); // pzopt: loops=B16
   private static final java.util.concurrent.ConcurrentLinkedQueue<WrappedBuffer> PZOPT_GONE = new java.util.concurrent.ConcurrentLinkedQueue<>(); // pzopt: loops=B16

   /** pzopt: loops=B16, any thread: a buffer of the list was freed; the next allocation takes it out. */
   static void pzoptDisposed(WrappedBuffer wrapped) { // pzopt: loops=B16
      PZOPT_LIVE.addAndGet(-(long)wrapped.capacity()); // pzopt: loops=B16
      PZOPT_GONE.add(wrapped); // pzopt: loops=B16
   } // pzopt: loops=B16

   /** pzopt: loops=B16, under LOCK: the freed buffers leave the list, the last one takes the place (the list's order is never seen). */
   private static void pzoptDestroyDisposed() { // pzopt: loops=B16
      WrappedBuffer gone; // pzopt: loops=B16
      while ((gone = PZOPT_GONE.poll()) != null) { // pzopt: loops=B16
         WrappedBuffer last = ALL.removeLast(); // pzopt: loops=B16
         if (last != gone) { // pzopt: loops=B16
            ALL.set(gone.pzoptAt, last); // pzopt: loops=B16
            last.pzoptAt = gone.pzoptAt; // pzopt: loops=B16
         } // pzopt: loops=B16
      } // pzopt: loops=B16
   } // pzopt: loops=B16

   public static void destroyDisposed() {
      synchronized (LOCK) {
         if (pzopt.LoopAb.B16) { // pzopt: loops=B16, in both halves of an alternating run: only the walk for the total differs
            pzoptDestroyDisposed(); // pzopt: loops=B16
            return; // pzopt: loops=B16
         } // pzopt: loops=B16
         for (int i = ALL.size() - 1; i >= 0; i--) {
            WrappedBuffer wrapped = ALL.get(i);
            if (wrapped.isDisposed()) {
               ALL.remove(i);
            }
         }
      }
   }

   public static long getBytesAllocated() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_B16)) return PZOPT_LIVE.get(); // pzopt: loops=B16
      synchronized (LOCK) {
         destroyDisposed();
         long total = 0L;

         for (int i = 0; i < ALL.size(); i++) {
            WrappedBuffer wrappedBuffer = ALL.get(i);
            if (!wrappedBuffer.isDisposed()) {
               total += wrappedBuffer.capacity();
            }
         }

         return total;
      }
   }
}
