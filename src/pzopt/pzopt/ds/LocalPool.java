package pzopt.ds;

import java.util.concurrent.ConcurrentLinkedDeque;
import pzopt.Ds;
import pzopt.Tl;

/**
 * dsStreamPools: a pool of reusable objects over a ConcurrentLinkedDeque that keeps the first {@value #LOCAL} free
 * objects of each thread in that thread's own array, newest first: a poll after an offer on one thread touches no shared node
 * (the deque allocates a node per offer and walks past removed ones per poll). The surplus, and what another thread freed beyond
 * its own array, goes through the deque. Objects free on one thread are not seen by another one, which then makes its own:
 * at most {@value #LOCAL} a thread more than stock keeps. poll / offer / size / contains, what the pools call.
 * Extends nothing: as the first subclass of ConcurrentLinkedDeque in the process it would take the JIT the direct binding of those methods everywhere (notes/subclass-need.md).
 */
public final class LocalPool<T> {
   private static final int LOCAL = 32;

   private static final class Free {
      final Object[] a = new Object[LOCAL];
      int n;
   }

   private final ConcurrentLinkedDeque<T> shared = new ConcurrentLinkedDeque<>();
   private final Tl<Free> free = new Tl<>(Free::new);

   @SuppressWarnings("unchecked")
   public T poll() {
      long t = Ds.COST ? Ds.costBegin(Ds.S_STREAM_POOLS) : 0L;
      T o = null;
      if (Ds.streamPoolsOn()) {
         Free f = free.get();
         if (f.n > 0) {
            o = (T)f.a[--f.n];
            f.a[f.n] = null;
         }
      }
      if (o == null) {
         o = shared.poll();
      }
      if (Ds.COST) {
         Ds.costEnd(Ds.S_STREAM_POOLS, t);
      }
      return o;
   }

   public boolean offer(T o) {
      if (Ds.CHECK) {
         Ds.check(Ds.F_STREAM_POOLS, false, o == null || contains(o), "released twice");
      }
      if (o != null && Ds.streamPoolsOn()) {
         Free f = free.get();
         if (f.n < LOCAL) {
            f.a[f.n++] = o;
            return true;
         }
      }
      return shared.offer(o);
   }

   public boolean contains(Object o) {
      Free f = free.get();
      for (int i = 0; i < f.n; i++) {
         if (f.a[i] == o) {
            return true;
         }
      }
      return shared.contains(o);
   }

   /** What every thread may take, as the stock debug line counts it; the threads' own objects are not in it. */
   public int size() {
      return shared.size();
   }
}
