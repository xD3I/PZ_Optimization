package pzopt;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;
import zombie.iso.IsoMovingObject;

/**
 * dsObjectList: CellObjectSet against a HashSet with the same objects whose hash codes collide, so that buckets become trees.
 * There HashSet's iterator removes without moving the tree's root to the front while HashSet.remove moves it: a walk that removed
 * through remove(Object) left the rest in another order (found 2026-12-17).
 */
public class CellObjectSetOrderTest {
   static int fails;

   static final class Obj extends IsoMovingObject {
      int h;

      Obj() {
         super(null, false);
      }

      @Override
      public int hashCode() {
         return this.h;
      }

      @Override
      public boolean equals(Object o) {
         return this == o;
      }
   }

   static void same(HashSet<IsoMovingObject> a, CellObjectSet b, String what) {
      List<Object> x = new ArrayList<>(), y = new ArrayList<>();
      for (IsoMovingObject o : a) {
         x.add(o);
      }
      for (IsoMovingObject o : b) {
         y.add(o);
      }
      boolean ok = x.size() == y.size() && a.size() == b.size();
      for (int i = 0; ok && i < x.size(); i++) {
         ok = x.get(i) == y.get(i);
      }
      Object[] t = b.toArray(), u = b.toArray(new IsoMovingObject[0]);
      for (int i = 0; ok && i < x.size(); i++) {
         ok = x.get(i) == t[i] && x.get(i) == u[i];
      }
      if (!ok && fails++ < 5) {
         System.err.println("CellObjectSetOrderTest: other order or content after " + what);
      }
   }

   static int walk(HashSet<IsoMovingObject> s, Predicate<IsoMovingObject> p, int failAt) { // removes through the iterator; at failAt changes the set behind it
      int seen = 0;
      try {
         for (Iterator<IsoMovingObject> it = s.iterator(); it.hasNext(); ) {
            IsoMovingObject o = it.next();
            if (p.test(o)) {
               it.remove();
            }
            if (seen++ == failAt) {
               s.remove(o);
               s.add(o);
            }
         }
         return seen;
      } catch (ConcurrentModificationException e) {
         return -seen;
      }
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.dsFast", "true"); // before Config loads
      java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      uf.setAccessible(true);
      sun.misc.Unsafe unsafe = (sun.misc.Unsafe)uf.get(null);
      if (!Ds.OBJECT_LIST) {
         throw new AssertionError("dsFast does not turn dsObjectList on");
      }
      int trees = 0;
      for (int seed = 0; seed < 600; seed++) {
         Random r = new Random(seed);
         int kinds = 1 + r.nextInt(seed % 3 == 0 ? 4 : 40);
         Obj[] all = new Obj[20 + r.nextInt(500)];
         int[] load = new int[kinds];
         for (int i = 0; i < all.length; i++) {
            all[i] = (Obj)unsafe.allocateInstance(Obj.class);
            int k = r.nextInt(kinds);
            load[k]++;
            all[i].h = k * (seed % 2 == 0 ? 1 : 64) + (r.nextInt(4) == 0 ? 1 << 20 : 0);
         }
         for (int n : load) {
            trees += n > 8 ? 1 : 0;
         }
         HashSet<IsoMovingObject> a = new HashSet<>();
         CellObjectSet b = new CellObjectSetOrdered();
         for (int op = 0; op < 60; op++) {
            String what;
            int salt = r.nextInt();
            Predicate<IsoMovingObject> some = o -> (System.identityHashCode(o) * 31 + salt & 7) < 2;
            switch (r.nextInt(8)) {
               case 0, 1, 2 -> {
                  for (int i = r.nextInt(120); i > 0; i--) { // with resizes, also after removals
                     Obj o = all[r.nextInt(all.length)];
                     if (a.add(o) != b.add(o)) {
                        fails++;
                     }
                  }
                  what = "adds";
               }
               case 3 -> {
                  for (int i = r.nextInt(20); i > 0; i--) {
                     Obj o = all[r.nextInt(all.length)];
                     if (a.remove(o) != b.remove(o)) {
                        fails++;
                     }
                  }
                  what = "removes";
               }
               case 4 -> {
                  int f = r.nextInt(6) == 0 ? r.nextInt(20) : -1;
                  if (walk(a, some, f) != walk(b, some, f)) {
                     fails++;
                     System.err.println("CellObjectSetOrderTest: the walks ended differently");
                  }
                  what = "iterator removes";
               }
               case 5 -> {
                  a.removeIf(some);
                  b.removeIf(some);
                  what = "removeIf";
               }
               case 6 -> {
                  List<Obj> keep = new ArrayList<>();
                  for (Obj o : all) {
                     if (!some.test(o)) {
                        keep.add(o);
                     }
                  }
                  a.retainAll(keep);
                  b.retainAll(keep);
                  what = "retainAll";
               }
               default -> {
                  List<Obj> out = new ArrayList<>();
                  for (Obj o : all) {
                     if (some.test(o)) {
                        out.add(o);
                     }
                  }
                  a.removeAll(out);
                  b.removeAll(out);
                  what = "removeAll";
               }
            }
            same(a, b, what);
         }
      }
      if (fails != 0) {
         throw new AssertionError(fails + " failures");
      }
      System.out.println("CellObjectSetOrderTest ok (" + trees + " buckets past 8 entries)");
   }
}
