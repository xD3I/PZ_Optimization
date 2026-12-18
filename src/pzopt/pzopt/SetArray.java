package pzopt;

import java.util.Arrays;
import java.util.Set;

/**
 * Loop pass round 12 (K20, K21): a HashSet's elements in its iterator's order, copied into an array that is kept from call to call.
 * HashSet has no forEach of its own (Iterable.forEach walks the iterator), but its toArray walks the HashMap table directly
 * (HashMap.keysToArray) in the same order as the iterator. One instance per call site, each used by one thread (the game thread at
 * every site of round 12), so a site never sees another site's copy. {@link #done()} drops the references after the walk, so a
 * vehicle that leaves the world is not held until the next call.
 */
public final class SetArray<T> {
   private Object[] a = new Object[16];
   /** The number of elements of the last {@link #of} call. */
   public int n;

   /** The set's elements in iterator order in [0, n). The caller must not change the set before {@link #done()}. */
   public Object[] of(Set<? extends T> set) {
      Object[] r = set.toArray(this.a); // too small: a new array of the set's size (kept for the next call)
      this.a = r;
      this.n = set.size();
      return r;
   }

   /** Forget the elements of the last walk. */
   public void done() {
      Arrays.fill(this.a, 0, this.n, null);
      this.n = 0;
   }

   /** devLoopCheck: the array of the last {@link #of} against the set's own iterator (identity and order). */
   public boolean same(Set<? extends T> set) {
      long h = 0L;
      for (int i = 0; i < this.n; i++) {
         h = LoopCheck.mix(h, this.a[i]);
      }
      return this.n == set.size() && h == LoopCheck.iterated(set);
   }
}
