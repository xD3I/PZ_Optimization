package pzopt.ds;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/**
 * Key classes that break the equals / hashCode rule, against every map, set, list and queue here, each beside the JDK type it replaces:
 * Coord has equals and no hashCode (about 25 game classes, e.g. the pathfinder's staircases), Moving changes its hashCode while it is in the map.
 * The two classes marked "not exact" must FAIL the first one: that shows the test sees the difference.
 */
public class OddKeysTest {
   static long checks;
   static final class Coord { final int x; Coord(int x) { this.x = x; } @Override public boolean equals(Object o) { return o instanceof Coord c && c.x == this.x; } @Override public String toString() { return "c" + this.x; } }
   static final class Moving { final int id; int h; Moving(int id) { this.id = id; this.h = id * 31; } @Override public int hashCode() { return this.h; } @Override public boolean equals(Object o) { return o instanceof Moving m && m.id == this.id; } @Override public String toString() { return "m" + this.id; } }

   interface M { Object get(Object k); Object put(Object k, Object v); Object remove(Object k); boolean has(Object k); int size(); void clear(); Object order(); }
   static M m(Map<Object, Object> m) { return m(m, true); }
   /** walk = false: a walk ends the snapshot classes' copies for good, so they are compared by their answers alone */
   static M m(Map<Object, Object> m, boolean walk) { return new M() { public Object get(Object k) { return m.get(k); } public Object put(Object k, Object v) { return m.put(k, v); } public Object remove(Object k) { return m.remove(k); } public boolean has(Object k) { return m.containsKey(k); } public int size() { return m.size(); } public void clear() { m.clear(); } public Object order() { if (!walk) return null; List<Object> l = new ArrayList<>(); for (Map.Entry<Object, Object> e : m.entrySet()) { l.add(System.identityHashCode(e.getKey())); l.add(e.getValue()); } return l; } }; }
   static M m(ObjMap<Object, Object> m) { return new M() { public Object get(Object k) { return m.get(k); } public Object put(Object k, Object v) { return m.put(k, v); } public Object remove(Object k) { return m.remove(k); } public boolean has(Object k) { return m.containsKey(k); } public int size() { return m.size(); } public void clear() { m.clear(); } public Object order() { return null; } }; }
   static M m(IdMap<Object, Object> m) { return new M() { public Object get(Object k) { return m.get(k); } public Object put(Object k, Object v) { return m.put(k, v); } public Object remove(Object k) { return m.remove(k); } public boolean has(Object k) { return m.containsKey(k); } public int size() { return m.size(); } public void clear() { m.clear(); } public Object order() { return null; } }; }

   /** Answers that differ from the JDK type over all rounds; a difference ends its round, the contents have parted then. */
   static int maps(Supplier<M> mine, Supplier<M> jdk, boolean moving) {
      int diff = 0;
      for (int round = 0; round < 300; round++) {
         Random r = new Random(round); int n = 4 + r.nextInt(round % 3 == 0 ? 400 : 40), span = 1 + r.nextInt(8); Object[] ks = new Object[n]; for (int i = 0; i < n; i++) ks[i] = moving ? new Moving(i) : new Coord(r.nextInt(span * 4));
         M a = mine.get(), b = jdk.get(); boolean same = true;
         for (int s = 0; same && s < 1500; s++) {
            Object k = ks[r.nextInt(n)]; checks++; boolean quiet = s / 250 % 2 == 1; // stretches of reads only: the classes that build a copy must build it
            same = switch (quiet ? 4 + r.nextInt(6) : r.nextInt(12)) {
               case 0, 1, 2 -> Objects.equals(a.put(k, s), b.put(k, s));
               case 3 -> Objects.equals(a.remove(k), b.remove(k));
               case 4, 5, 6, 7 -> Objects.equals(a.get(k), b.get(k));
               case 8, 9 -> { if (moving && r.nextInt(40) == 0) ((Moving)k).h = r.nextInt(1 << 12); yield a.has(k) == b.has(k); }
               case 10 -> { if (moving && r.nextInt(4) == 0) ((Moving)k).h = r.nextInt(1 << 12); if (r.nextInt(200) == 0) { a.clear(); b.clear(); } yield a.size() == b.size(); }
               default -> { Object o = a.order(); yield a.size() == b.size() && (o == null || o.equals(b.order())); }
            };
         }
         if (!same) diff++;
      }
      return diff;
   }

   static int lists(Supplier<? extends Collection<Object>> mine, Supplier<? extends Collection<Object>> jdk, boolean moving) {
      int diff = 0;
      for (int round = 0; round < 300; round++) {
         Random r = new Random(round); int n = 4 + r.nextInt(80), span = 1 + r.nextInt(8); Object[] ks = new Object[n]; for (int i = 0; i < n; i++) ks[i] = moving ? new Moving(r.nextInt(40)) : new Coord(r.nextInt(span * 4));
         Collection<Object> a = mine.get(), b = jdk.get(); boolean same = true;
         for (int s = 0; same && s < 1200; s++) {
            Object k = ks[r.nextInt(n)]; checks++; boolean quiet = s / 200 % 2 == 1;
            same = switch (quiet ? 4 + r.nextInt(8) : r.nextInt(12)) {
               case 0, 1, 2 -> a.size() > 300 || a.add(k) == b.add(k);
               case 3 -> a.remove(k) == b.remove(k);
               case 4 -> { if (moving && r.nextInt(4) == 0) ((Moving)k).h = r.nextInt(1 << 12); if (a instanceof List<?> x && b instanceof List<?> y) yield x.indexOf(k) == y.indexOf(k) && x.lastIndexOf(k) == y.lastIndexOf(k); yield true; }
               case 5 -> { if (r.nextInt(100) == 0) { a.clear(); b.clear(); } yield a.size() == b.size(); }
               case 6 -> { Object[] x = a.toArray(), y = b.toArray(); boolean e = x.length == y.length; for (int i = 0; e && i < x.length; i++) e = x[i] == y[i]; yield e; }
               default -> { boolean e = true; for (int q = 0; e && q < 4; q++) { Object p = ks[r.nextInt(n)]; e = a.contains(p) == b.contains(p); } yield e; }
            };
         }
         if (!same) diff++;
      }
      return diff;
   }

   static int bad;
   static void show(String n, int noHash, int moving, boolean exact, boolean movingExact) {
      boolean ok = (noHash == 0) == exact && (!movingExact || moving == 0); if (!ok) bad++;
      System.out.printf("%-20s equals without hashCode: %3d of 300 rounds differ; hashCode changes inside: %3d%s%s%n", n, noHash, moving, exact ? "" : "  (not exact, must differ)", ok ? "" : "  <-- WRONG");
   }
   static void map(String n, Supplier<M> a, Supplier<M> b, boolean exact, boolean movingExact) { show(n, maps(a, b, false), maps(a, b, true), exact, movingExact); }
   static void col(String n, Supplier<? extends Collection<Object>> a, Supplier<? extends Collection<Object>> b, boolean movingExact) { show(n, lists(a, b, false), lists(a, b, true), true, movingExact); }

   public static void main(String[] x) {
      Supplier<M> hm = () -> m(new HashMap<>());
      map("HashMap itself", () -> m(new HashMap<>()), hm, true, true);
      map("FlatHashMap", () -> m(new FlatHashMap<>()), hm, true, false); map("FlatFilterMap", () -> m(new FlatFilterMap<>()), hm, true, false); map("FlatStoredHashMap", () -> m(new FlatStoredHashMap<>()), hm, true, true);
      map("FilterHashMap", () -> m(new FilterHashMap<>()), hm, true, true); map("IndexedHashMap", () -> m(new IndexedHashMap<>()), hm, true, false); map("ObjMap", () -> m(new ObjMap<>()), hm, true, false);
      map("SnapshotChm", () -> m(new SnapshotChm<>(), false), () -> m(new ConcurrentHashMap<>()), true, false); map("SnapshotHashtable", () -> m(new SnapshotHashtable<>(), false), () -> m(new Hashtable<>()), true, false);
      map("IdMap", () -> m(new IdMap<>()), () -> m(new IdentityHashMap<>()) , true, true);
      map("FlatNoHashMap", () -> m(new FlatNoHashMap<>()), hm, false, false); map("FlatNoHashFilterMap", () -> m(new FlatNoHashFilterMap<>()), hm, false, false);
      col("FlatHashSet", FlatHashSet::new, HashSet::new, false);
      col("FastArrayList", FastArrayList::new, ArrayList::new, true); col("IndexedArrayList", IndexedArrayList::new, ArrayList::new, true); col("GapArrayList", GapArrayList::new, ArrayList::new, true);
      col("FastVector", FastVector::new, Vector::new, true); col("FastStack", FastStack::new, Stack::new, true); col("RingLinkedList", RingLinkedList::new, LinkedList::new, true);
      col("RingClq", RingClq::new, ConcurrentLinkedQueue::new, true); col("LockedDeque", LockedDeque::new, ConcurrentLinkedDeque::new, true);
      System.out.println("OddKeysTest: " + checks + " checks, " + (bad == 0 ? "OK" : bad + " WRONG")); if (bad > 0) System.exit(1);
   }
}
