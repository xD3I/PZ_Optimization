package pzopt.ds;

import java.util.*;

/** WalkHashSet against HashSet: the same answers, the same order after every step, the same exceptions in broken walks, and eight threads walking a finished set. */
public class WalkSetTest {
   static long checks;
   /** crowded buckets: HashSet turns them into trees, whose order depends on how an element was removed */
   record Bad(int v, int mod) { public int hashCode() { return this.v % this.mod; } }
   static void eq(Object a, Object b, String w) { checks++; if (!Objects.equals(a, b)) throw new AssertionError(w + ": " + a + " != " + b); }
   /** walks, changing the set on the way: what came out and how it ended */
   static Object broken(Set<Object> s, Object k, int at, int how) {
      List<Object> out = new ArrayList<>(); int i = 0;
      try { for (Iterator<Object> it = s.iterator(); it.hasNext(); i++) { out.add(it.next()); if (i == at) { switch (how) { case 0 -> s.remove(k); case 1 -> s.add("new" + at); case 2 -> it.remove(); case 3 -> { it.remove(); it.remove(); } case 4 -> { s.remove(k); s.add(k); } default -> s.clear(); } } } } catch (RuntimeException e) { out.add(e.getClass()); }
      return out;
   }
   public static void main(String[] x) throws Exception {
      for (int round = 0; round < 300; round++) {
         Random r = new Random(round); int n = 2 + r.nextInt(round % 5 == 0 ? 3000 : 100); Object[] ks = new Object[n]; for (int i = 0; i < n; i++) ks[i] = i == 0 ? null : round % 4 == 3 ? new Bad(i, 2 + round % 25) : round % 2 == 0 ? new Object() : (Object)("k" + r.nextInt(1 << 18));
         Set<Object> a = round % 3 == 0 ? new WalkHashSet<>(Arrays.asList(ks)) : new WalkHashSet<>(), b = round % 3 == 0 ? new HashSet<>(Arrays.asList(ks)) : new HashSet<>();
         for (int s = 0; s < 1500; s++) {
            Object k = ks[r.nextInt(n)]; String w = round + "/" + s;
            switch (r.nextInt(16)) {
               case 0, 1, 2, 3, 4 -> eq(a.add(k), b.add(k), w);
               case 5, 6 -> eq(a.remove(k), b.remove(k), w);
               case 7 -> eq(a.contains(k), b.contains(k), w);
               case 8 -> { int d = 2 + r.nextInt(6); eq(a.removeIf(e -> Objects.hashCode(e) % d == 0), b.removeIf(e -> Objects.hashCode(e) % d == 0), w); }
               case 9 -> { int at = r.nextInt(20), how = r.nextInt(r.nextInt(6) == 0 ? 6 : 5); eq(broken(a, k, at, how), broken(b, k, at, how), w + " broken " + how); }
               case 10 -> { List<Object> l = Arrays.asList(ks).subList(0, r.nextInt(n)); if (r.nextInt(8) == 0) eq(a.retainAll(l), b.retainAll(l), w); else if (r.nextBoolean()) eq(a.addAll(l), b.addAll(l), w); else eq(a.removeAll(l), b.removeAll(l), w); }
               case 11 -> { if (r.nextInt(12) == 0) { @SuppressWarnings("unchecked") Set<Object> p = (Set<Object>)((HashSet<Object>)a).clone(), q = (Set<Object>)((HashSet<Object>)b).clone(); a = p; b = q; } }
               case 12 -> { List<Object> p = new ArrayList<>(), q = new ArrayList<>(); a.forEach(p::add); b.forEach(q::add); eq(p, q, w); eq(a.stream().toList(), b.stream().toList(), w); }
               default -> { eq(new ArrayList<>(a), new ArrayList<>(b), w); List<Object> p = new ArrayList<>(), q = new ArrayList<>(); for (Object e : a) p.add(e); for (Object e : b) q.add(e); eq(p, q, w); }
            }
         }
      }
      for (int round = 0; round < 3000; round++) {
         Set<Object> a = new WalkHashSet<>(), b = new HashSet<>(); for (int i = 0; i < 200; i++) { a.add("t" + i * round); b.add("t" + i * round); } List<Object> want = new ArrayList<>(b); Throwable[] bad = new Throwable[1]; Thread[] ts = new Thread[8]; final Set<Object> fa = a;
         for (int t = 0; t < 8; t++) { ts[t] = new Thread(() -> { try { for (int q = 0; q < 5; q++) { List<Object> p = new ArrayList<>(); for (Object e : fa) p.add(e); if (!p.equals(want)) throw new AssertionError("walk differs"); } } catch (Throwable e) { bad[0] = e; } }); ts[t].start(); }
         for (Thread t : ts) t.join(); if (bad[0] != null) throw new AssertionError(bad[0]);
      }
      System.out.println("WalkSetTest: " + checks + " checks OK, 3000 rounds with 8 threads OK");
   }
}
