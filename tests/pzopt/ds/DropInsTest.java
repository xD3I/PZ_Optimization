package pzopt.ds;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** The drop-in subclasses against their superclass: random calls through the stock type, then threads on the concurrent ones. */
public class DropInsTest {
   static long checks;
   static void eq(Object a, Object b, String w) { checks++; if (!Objects.equals(a, b)) throw new AssertionError(w + ": " + a + " != " + b); }
   static Object run(Supplier<Object> s) { try { return s.get(); } catch (IndexOutOfBoundsException e) { return "IOOBE"; } catch (RuntimeException e) { return e.getClass().getSimpleName(); } }
   static void same(Supplier<Object> a, Supplier<Object> b, String w) { eq(run(a), run(b), w); }

   static void lists(String name, Supplier<List<Object>> fa, Supplier<List<Object>> fb, Random r, int round) {
      List<Object> a = fa.get(), b = fb.get(); int n = 2 + r.nextInt(round % 4 == 0 ? 300 : 20); Object[] ks = new Object[n];
      for (int i = 0; i < n; i++) ks[i] = i == 0 ? null : i % 2 == 0 ? new Object() : new String("s" + i / 4);
      for (int s = 0; s < 6000; s++) {
         List<Object> x = a, y = b; Object k = ks[r.nextInt(n)]; int at = r.nextInt(b.size() + 2) - (r.nextInt(30) == 0 ? 1 : 0), op = r.nextInt(58); String w = name + " " + round + "/" + s + " op " + op;
         List<Object> some = new ArrayList<>(); for (int i = r.nextInt(12); i > 0; i--) some.add(ks[r.nextInt(n)]); int to = at + r.nextInt(6);
         if (b.size() > 600) op = 7;
         switch (op) {
            case 0, 1, 2, 3, 4, 5, 6 -> eq(x.add(k), y.add(k), w);
            case 7 -> { if (r.nextInt(8) == 0 || b.size() > 600) { x.clear(); y.clear(); } }
            case 8, 9 -> same(() -> { x.add(at, k); return 0; }, () -> { y.add(at, k); return 0; }, w);
            case 10, 11 -> same(() -> x.remove(at), () -> y.remove(at), w);
            case 12, 13 -> same(() -> x.remove(0), () -> y.remove(0), w);
            case 14, 15, 16 -> eq(x.remove(k), y.remove(k), w);
            case 17, 18, 19, 20 -> { eq(x.contains(k), y.contains(k), w); for (Object q : ks) eq(x.contains(q), y.contains(q), w); }
            case 21, 22 -> { eq(x.indexOf(k), y.indexOf(k), w); eq(x.lastIndexOf(k), y.lastIndexOf(k), w); }
            case 23, 24 -> same(() -> x.get(at), () -> y.get(at), w);
            case 25, 26 -> same(() -> x.set(at, k), () -> y.set(at, k), w);
            case 27 -> eq(x.addAll(some), y.addAll(some), w);
            case 28 -> same(() -> x.addAll(at, some), () -> y.addAll(at, some), w);
            case 29 -> { if (r.nextInt(3) == 0) eq(x.removeAll(some), y.removeAll(some), w); }
            case 30 -> { if (r.nextInt(9) == 0) eq(x.retainAll(Arrays.asList(Arrays.copyOf(ks, n / 2 + 1))), y.retainAll(Arrays.asList(Arrays.copyOf(ks, n / 2 + 1))), w); }
            case 31 -> { int d = 2 + r.nextInt(9); eq(x.removeIf(q -> Objects.hashCode(q) % d == 1), y.removeIf(q -> Objects.hashCode(q) % d == 1), w); }
            case 32 -> { x.replaceAll(q -> q == null ? "z" : q); y.replaceAll(q -> q == null ? "z" : q); }
            case 33 -> { x.sort(Comparator.comparingInt(Objects::hashCode)); y.sort(Comparator.comparingInt(Objects::hashCode)); }
            case 34 -> { int d = 1 + r.nextInt(4); Iterator<Object> i = x.iterator(), j = y.iterator(); for (int c = 0; j.hasNext(); c++) { eq(i.next(), j.next(), w); if (c % d == 0 && r.nextInt(3) == 0) { i.remove(); j.remove(); } } eq(i.hasNext(), false, w); }
            case 35 -> { if (at >= 0 && at <= b.size()) { ListIterator<Object> i = x.listIterator(at), j = y.listIterator(at); for (int c = 0; c < 12; c++) { int q = r.nextInt(5); if (q == 0 && j.hasNext()) eq(i.next(), j.next(), w); else if (q == 1 && j.hasPrevious()) eq(i.previous(), j.previous(), w); else if (q == 2) { i.add(k); j.add(k); } else if (q == 3) same(() -> { i.remove(); return 0; }, () -> { j.remove(); return 0; }, w); else same(() -> { i.set(k); return 0; }, () -> { j.set(k); return 0; }, w); eq(i.nextIndex(), j.nextIndex(), w); } } }
            case 36 -> { if (at >= 0 && to <= b.size()) { List<Object> i = x.subList(at, to), j = y.subList(at, to); eq(i, j, w); i.add(k); j.add(k); if (r.nextInt(2) == 0) { i.clear(); j.clear(); } else { i.set(0, "sub"); j.set(0, "sub"); } } }
            case 37 -> same(() -> { for (Object q : x) x.add(q); return 0; }, () -> { for (Object q : y) y.add(q); return 0; }, w);
            case 38 -> { eq(x.hashCode(), y.hashCode(), w); eq(x.equals(y) && y.equals(x), true, w); eq(x.toString(), y.toString(), w); ArrayList<Object> p = new ArrayList<>(), q = new ArrayList<>(); x.forEach(p::add); y.forEach(q::add); eq(p, q, w); eq(x.stream().toList().size(), y.stream().toList().size(), w); eq(new ArrayList<>(x), y, w); }
            case 39 -> { int q = r.nextInt(5); eq(Arrays.asList(x.toArray(new Object[q])), Arrays.asList(y.toArray(new Object[q])), w + " toArray"); eq(Arrays.asList(x.toArray()), Arrays.asList(y.toArray()), w + " toArray()"); }
            case 40 -> { if (y instanceof Vector<Object> v) { Vector<Object> u = (Vector<Object>)x; same(() -> u.elementAt(at), () -> v.elementAt(at), w); same(u::firstElement, v::firstElement, w); same(u::lastElement, v::lastElement, w); eq(u.removeElement(k), v.removeElement(k), w); same(() -> { u.removeElementAt(at); return 0; }, () -> { v.removeElementAt(at); return 0; }, w); same(() -> { u.insertElementAt(k, at); return 0; }, () -> { v.insertElementAt(k, at); return 0; }, w); u.addElement(k); v.addElement(k); } }
            case 41 -> { if (y instanceof Stack<Object> v) { Stack<Object> u = (Stack<Object>)x; eq(u.push(k), v.push(k), w); eq(u.search(k), v.search(k), w); same(u::pop, v::pop, w); same(u::pop, v::pop, w); same(u::peek, v::peek, w); eq(u.empty(), v.empty(), w); } }
            case 42 -> { if (y instanceof Deque<?> && x instanceof Deque<?>) { @SuppressWarnings("unchecked") Deque<Object> u = (Deque<Object>)x, v = (Deque<Object>)y; u.addFirst(k); v.addFirst(k); eq(u.offer("o"), v.offer("o"), w); eq(u.poll(), v.poll(), w); eq(u.peekLast(), v.peekLast(), w); eq(u.pollLast(), v.pollLast(), w); same(u::pop, v::pop, w); same(u::getFirst, v::getFirst, w); same(u::removeLast, v::removeLast, w); eq(u.removeLastOccurrence(k), v.removeLastOccurrence(k), w); Iterator<Object> i = u.descendingIterator(), j = v.descendingIterator(); while (j.hasNext()) eq(i.next(), j.next(), w); } }
            case 43 -> { if (y instanceof ArrayList<Object> v && x instanceof ArrayList<Object> u) { same(u::removeFirst, v::removeFirst, w); same(u::removeLast, v::removeLast, w); same(u::getFirst, v::getFirst, w); same(u::getLast, v::getLast, w); u.ensureCapacity(r.nextInt(100)); u.trimToSize(); @SuppressWarnings("unchecked") List<Object> c = (List<Object>)u.clone(); a = c; @SuppressWarnings("unchecked") List<Object> d = (List<Object>)v.clone(); b = d; } }
            default -> { eq(x.size(), y.size(), w); eq(x.isEmpty(), y.isEmpty(), w); eq(x, y, w); }
         }
      }
   }

   static void deques(String name, Queue<Object> a, Queue<Object> b, Random r) {
      for (int s = 0; s < 60000; s++) {
         Object k = "q" + r.nextInt(40); String w = name + "/" + s; boolean up = (s / 3000 & 1) == 0;
         switch (r.nextInt(up ? 12 : 22)) {
            case 0, 1, 2, 3, 4, 5 -> eq(a.offer(k), b.offer(k), w);
            case 6 -> eq(a.contains(k), b.contains(k), w);
            case 7 -> eq(a.size() + "" + a.isEmpty(), b.size() + "" + b.isEmpty(), w);
            case 8 -> { if (r.nextInt(5) == 0) eq(a.remove(k), b.remove(k), w); }
            case 9 -> { if (r.nextInt(20) == 0) { eq(new ArrayList<>(a), new ArrayList<>(b), w); eq(a.removeIf(x -> x.hashCode() % 9 == 0), b.removeIf(x -> x.hashCode() % 9 == 0), w); Iterator<Object> i = a.iterator(), j = b.iterator(); while (j.hasNext()) { eq(i.next(), j.next(), w); if (r.nextInt(6) == 0) { i.remove(); j.remove(); } } } }
            case 10 -> { if (r.nextInt(400) == 0) { a.clear(); b.clear(); } }
            case 11 -> { if (b instanceof Deque<?>) { @SuppressWarnings("unchecked") Deque<Object> u = (Deque<Object>)a, v = (Deque<Object>)b; u.addFirst(k); v.addFirst(k); eq(u.peekLast(), v.peekLast(), w); eq(u.pollLast(), v.pollLast(), w); } }
            default -> { eq(a.peek(), b.peek(), w); eq(a.poll(), b.poll(), w); }
         }
      }
   }

   static void threads(String name, Supplier<Queue<int[]>> f) throws Exception {
      for (int round = 0; round < 12; round++) {
         Queue<int[]> q = f.get(); int P = 4, C = 1 + round % 4, N = 40000; Thread[] t = new Thread[P]; LongAdderArray got = new LongAdderArray(P * N); Thread[] c = new Thread[C]; java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(P * N); java.util.concurrent.atomic.AtomicReference<String> bad = new java.util.concurrent.atomic.AtomicReference<>();
         for (int p = 0; p < P; p++) { int id = p; (t[p] = new Thread(() -> { for (int i = 0; i < N; i++) q.offer(new int[]{id, i}); })).start(); }
         long end = System.nanoTime() + 60_000_000_000L;
         for (int i = 0; i < C; i++) (c[i] = new Thread(() -> { int[] last = new int[P]; Arrays.fill(last, -1); while (left.get() > 0) { int[] v = q.poll(); if (v == null) { if (System.nanoTime() > end) { bad.set("lost " + left.get()); return; } Thread.onSpinWait(); continue; } left.decrementAndGet(); got.add(v[0] * N + v[1]); if (v[1] <= last[v[0]]) bad.set("order"); last[v[0]] = v[1]; } })).start();
         for (Thread x : t) x.join(); for (Thread x : c) x.join();
         if (bad.get() != null) throw new AssertionError(name + " " + bad.get()); got.once(name); eq(q.poll(), null, name); eq(q.isEmpty(), true, name);
      }
   }
   static final class LongAdderArray { final java.util.concurrent.atomic.AtomicIntegerArray a; LongAdderArray(int n) { a = new java.util.concurrent.atomic.AtomicIntegerArray(n); } void add(int i) { a.incrementAndGet(i); } void once(String w) { for (int i = 0; i < a.length(); i++) if (a.get(i) != 1) throw new AssertionError(w + " element " + i + " seen " + a.get(i)); } }

   static void maps(String name, Supplier<Map<Object, Object>> fa, Supplier<Map<Object, Object>> fb, Random r) {
      for (int round = 0; round < 40; round++) {
         Map<Object, Object> a = fa.get(), b = fb.get(); int n = 5 + r.nextInt(80); boolean views = round % 4 == 0;
         for (int s = 0; s < 12000; s++) {
            Object k = "k" + r.nextInt(n); String w = name + round + "/" + s; int op = r.nextInt(900);
            if (op < 870) { eq(a.get(k), b.get(k), w); eq(a.containsKey(k), b.containsKey(k), w); eq(a.getOrDefault(k, 1), b.getOrDefault(k, 1), w); }
            else if (op < 880) eq(a.put(k, s), b.put(k, s), w); else if (op < 884) eq(a.remove(k), b.remove(k), w); else if (op == 884) eq(a.putIfAbsent(k, s), b.putIfAbsent(k, s), w); else if (op == 885) eq(a.computeIfAbsent(k, q -> 5), b.computeIfAbsent(k, q -> 5), w);
            else if (op == 886) eq(a.compute(k, (p, q) -> null), b.compute(k, (p, q) -> null), w); else if (op == 887) eq(a.merge(k, 1, (p, q) -> "m"), b.merge(k, 1, (p, q) -> "m"), w); else if (op == 888) eq(a.replace(k, 3), b.replace(k, 3), w); else if (op == 889) { a.replaceAll((p, q) -> 7); b.replaceAll((p, q) -> 7); }
            else if (op == 890) { a.putAll(Map.of("k1", 9, "k2", 8)); b.putAll(Map.of("k1", 9, "k2", 8)); } else if (op == 891 && r.nextInt(5) == 0) { a.clear(); b.clear(); } else if (op == 892) eq(a.remove(k, 7), b.remove(k, 7), w); else if (op == 893) eq(a.replace(k, 7, 6), b.replace(k, 7, 6), w);
            else if (op == 894 && views) { for (Map.Entry<Object, Object> e : a.entrySet()) e.setValue(11); for (Map.Entry<Object, Object> e : b.entrySet()) e.setValue(11); } else if (op == 895 && views) { a.values().removeIf(v -> v.hashCode() % 2 == 0); b.values().removeIf(v -> v.hashCode() % 2 == 0); } else if (op == 896 && views) { eq(a.keySet().remove(k), b.keySet().remove(k), w); eq(new ArrayList<>(a.keySet()), new ArrayList<>(b.keySet()), w); }
         }
      }
   }

   public static void main(String[] x) throws Exception {
      for (int i = 0; i < 60; i++) {
         Random r = new Random(i); int cap = i % 12;
         lists("FastArrayList", () -> new FastArrayList<>(), () -> new ArrayList<>(), r, i); lists("IndexedArrayList", () -> new IndexedArrayList<>(), () -> new ArrayList<>(), r, i); lists("GapArrayList", () -> new GapArrayList<>(cap), () -> new ArrayList<>(cap), r, i);
         lists("FastVector", () -> new FastVector<>(), () -> new Vector<>(), r, i); lists("FastStack", () -> new FastStack<>(), () -> new Stack<>(), r, i); lists("RingLinkedList", () -> new RingLinkedList<>(), () -> new LinkedList<>(), r, i);
      }
      for (int i = 0; i < 8; i++) { deques("RingClq", new RingClq<>(), new ConcurrentLinkedQueue<>(), new Random(i)); deques("LockedDeque", new LockedDeque<>(), new ConcurrentLinkedDeque<>(), new Random(i)); }
      maps("SnapshotChm", SnapshotChm::new, ConcurrentHashMap::new, new Random(1)); maps("SnapshotHashtable", SnapshotHashtable::new, Hashtable::new, new Random(2));
      threads("RingClq", RingClq::new); threads("LockedDeque", LockedDeque::new);
      System.out.println("DropInsTest: " + checks + " checks OK");
   }
}
