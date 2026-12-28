package pzopt.ds;

import java.util.*;
import java.util.function.*;

/** FlatHashMap / FlatHashSet against HashMap / HashSet: every method, iteration order after each step, crowded buckets included. */
public class FlatHashTest {
   static long checks;
   static void eq(Object a, Object b, String w) { checks++; if (!Objects.equals(a, b)) throw new AssertionError(w + ": " + a + " != " + b); }
   record Bad(int v, int mod) { public int hashCode() { return this.v % this.mod; } }

   static void order(Map<Object, Object> m, Map<Object, Object> h, String w) {
      eq(m.size(), h.size(), w + " size");
      Iterator<Map.Entry<Object, Object>> a = m.entrySet().iterator(), b = h.entrySet().iterator();
      int i = 0;
      while (b.hasNext()) { Map.Entry<Object, Object> x = a.next(), y = b.next(); if (!Objects.equals(x.getKey(), y.getKey()) || !Objects.equals(x.getValue(), y.getValue())) throw new AssertionError(w + " order at " + i + " of " + h.size() + ": " + x + " != " + y); i++; }
      eq(a.hasNext(), false, w + " end"); checks++;
   }

   static Object thrown(Supplier<Object> s) { try { return s.get(); } catch (RuntimeException e) { return e.getClass(); } }

   static int kind;
   static Map<Object, Object> make(int c, int ic, float lf, Map<Object, Object> seed) {
      return switch (kind) {
         case 1 -> c == 0 ? new FlatFilterMap<>(ic) : c == 1 ? new FlatFilterMap<>(ic, lf) : c == 2 ? new FlatFilterMap<>(seed) : new FlatFilterMap<>();
         case 2 -> c == 0 ? new FlatStoredHashMap<>(ic) : c == 1 ? new FlatStoredHashMap<>(ic, lf) : c == 2 ? new FlatStoredHashMap<>(seed) : new FlatStoredHashMap<>();
         case 3 -> c == 0 ? new FlatNoHashMap<>(ic) : c == 1 ? new FlatNoHashMap<>(ic, lf) : c == 2 ? new FlatNoHashMap<>(seed) : new FlatNoHashMap<>();
         case 5 -> c == 0 ? new FlatRefHashMap<>(ic) : c == 1 ? new FlatRefHashMap<>(ic, lf) : c == 2 ? new FlatRefHashMap<>(seed) : new FlatRefHashMap<>();
         case 6 -> c == 0 ? new FlatRefSharedHashMap<>(ic) : c == 1 ? new FlatRefSharedHashMap<>(ic, lf) : c == 2 ? new FlatRefSharedHashMap<>(seed) : new FlatRefSharedHashMap<>();
         case 7 -> c == 0 ? new FlatRefTypedHashMap<>(ic) : c == 1 ? new FlatRefTypedHashMap<>(ic, lf) : c == 2 ? new FlatRefTypedHashMap<>(seed) : new FlatRefTypedHashMap<>();
         case 8 -> c == 0 ? new FlatRefObjHashMap<>(ic) : c == 1 ? new FlatRefObjHashMap<>(ic, lf) : c == 2 ? new FlatRefObjHashMap<>(seed) : new FlatRefObjHashMap<>();
         case 4 -> c == 0 ? new FilterHashMap<>(ic) : c == 1 ? new FilterHashMap<>(ic, lf) : c == 2 ? new FilterHashMap<>(seed) : new FilterHashMap<>();
         default -> c == 0 ? new FlatHashMap<>(ic) : c == 1 ? new FlatHashMap<>(ic, lf) : c == 2 ? new FlatHashMap<>(seed) : new FlatHashMap<>();
      };
   }
   static void maps(Random r, int round) {
      int kinds = round % 5, n = 3 + r.nextInt(round % 7 == 0 ? 3000 : 120); Object[] ks = new Object[n];
      for (int i = 0; i < n; i++) ks[i] = i == 0 ? null : switch (kinds) { case 0 -> "k" + r.nextInt(1 << 20); case 1 -> (Object)(i * 16); case 2 -> new Bad(i, 3 + round % 30); case 3 -> r.nextInt(); default -> new Object(); };
      int c = r.nextInt(5); float lf = r.nextInt(4) == 0 ? 0.5F : 0.75F; int ic = r.nextInt(40);
      HashMap<Object, Object> seed = new HashMap<>(); for (int i = 0; i < r.nextInt(30); i++) seed.put(ks[r.nextInt(n)], "s" + i);
      Map<Object, Object> m = make(c, ic, lf, seed);
      Map<Object, Object> h = c == 0 ? new HashMap<>(ic) : c == 1 ? new HashMap<>(ic, lf) : c == 2 ? new HashMap<>(seed) : new HashMap<>();
      for (int step = 0; step < 6000; step++) {
         int s = step; Object k = ks[r.nextInt(n)], v = r.nextInt(12) == 0 ? null : (Object)s; int op = r.nextInt(60); String w = "map " + round + "/" + s + " op " + op;
         switch (op) {
            case 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11 -> eq(m.put(k, v), h.put(k, v), w);
            case 12, 13, 14, 15, 16, 17, 18 -> eq(m.remove(k), h.remove(k), w);
            case 19, 20, 21, 22 -> { eq(m.get(k), h.get(k), w); eq(m.containsKey(k), h.containsKey(k), w); eq(m.getOrDefault(k, 9), h.getOrDefault(k, 9), w); }
            case 23 -> eq(m.putIfAbsent(k, v), h.putIfAbsent(k, v), w);
            case 24, 25, 26 -> eq(m.computeIfAbsent(k, q -> v), h.computeIfAbsent(k, q -> v), w);
            case 27, 28 -> eq(m.compute(k, (a, b) -> b == null ? v : s % 3 == 0 ? null : "c"), h.compute(k, (a, b) -> b == null ? v : s % 3 == 0 ? null : "c"), w);
            case 29, 30 -> eq(m.merge(k, "m", (a, b) -> s % 2 == 0 ? null : "" + a.hashCode() % 9 + b), h.merge(k, "m", (a, b) -> s % 2 == 0 ? null : "" + a.hashCode() % 9 + b), w);
            case 31 -> eq(m.computeIfPresent(k, (a, b) -> s % 2 == 0 ? null : "p"), h.computeIfPresent(k, (a, b) -> s % 2 == 0 ? null : "p"), w);
            case 32 -> eq(m.replace(k, v), h.replace(k, v), w);
            case 33 -> eq(m.replace(k, h.get(k), "r"), h.replace(k, h.get(k), "r"), w);
            case 34 -> eq(m.remove(k, s % 2 == 0 ? h.get(k) : "no"), h.remove(k, s % 2 == 0 ? h.get(k) : "no"), w);
            case 35 -> eq(m.containsValue(v), h.containsValue(v), w);
            case 36 -> { int d = 1 + r.nextInt(5); Iterator<Object> a = m.keySet().iterator(), b = h.keySet().iterator(); for (int i = 0; b.hasNext(); i++) { eq(a.next(), b.next(), w); if (i % d == 0) { a.remove(); b.remove(); } } }
            case 37 -> { int d = 2 + r.nextInt(5); m.values().removeIf(x -> Objects.hashCode(x) % d == 0); h.values().removeIf(x -> Objects.hashCode(x) % d == 0); }
            case 38 -> { for (Map.Entry<Object, Object> e : m.entrySet()) if (Objects.hashCode(e.getValue()) % 3 == 0) e.setValue("e"); for (Map.Entry<Object, Object> e : h.entrySet()) if (Objects.hashCode(e.getValue()) % 3 == 0) e.setValue("e"); }
            case 39 -> { m.replaceAll((a, b) -> b == null ? "n" : b); h.replaceAll((a, b) -> b == null ? "n" : b); }
            case 40 -> { if (r.nextInt(6) == 0) { m.clear(); h.clear(); } }
            case 41 -> { HashMap<Object, Object> p = new HashMap<>(); for (int i = r.nextInt(60); i > 0; i--) p.put(ks[r.nextInt(n)], i); m.putAll(p); h.putAll(p); }
            case 42 -> { @SuppressWarnings("unchecked") Map<Object, Object> a = (Map<Object, Object>)((HashMap<Object, Object>)m).clone(), b = (Map<Object, Object>)((HashMap<Object, Object>)h).clone(); m = a; h = b; }
            case 43 -> { Map<Object, Object> fm = m, fh = h; eq(thrown(() -> { for (Object q : fm.keySet()) { fm.remove(q); fm.put("cme" + s, 1); } return 0; }), thrown(() -> { for (Object q : fh.keySet()) { fh.remove(q); fh.put("cme" + s, 1); } return 0; }), w); }
            case 44 -> { eq(m.keySet().remove(k), h.keySet().remove(k), w); eq(m.entrySet().contains(new AbstractMap.SimpleEntry<>(k, v)), h.entrySet().contains(new AbstractMap.SimpleEntry<>(k, v)), w); }
            case 45 -> { ArrayList<Object> a = new ArrayList<>(), b = new ArrayList<>(); m.forEach((x, y) -> { a.add(x); a.add(y); }); h.forEach((x, y) -> { b.add(x); b.add(y); }); eq(a, b, w); eq(m.values().stream().toList(), h.values().stream().toList(), w); }
            case 46 -> { eq(m.equals(h), h.equals(m), w); eq(m.hashCode(), h.hashCode(), w); eq(m.toString(), h.toString(), w); eq(Arrays.asList(m.keySet().toArray()), Arrays.asList(h.keySet().toArray()), w); }
            default -> order(m, h, w);
         }
      }
      order(m, h, "map " + round + " last");
   }

   static void sets(Random r, int round) {
      int n = 2 + r.nextInt(200); Object[] ks = new Object[n]; for (int i = 0; i < n; i++) ks[i] = i == 0 ? null : round % 3 == 0 ? (Object)new Bad(i, 5 + round % 20) : "x" + r.nextInt(1 << 16);
      HashSet<Object> a = round % 2 == 0 ? new FlatHashSet<>() : new FlatHashSet<>(Arrays.asList(ks)), b = round % 2 == 0 ? new HashSet<>() : new HashSet<>(Arrays.asList(ks));
      for (int s = 0; s < 5000; s++) {
         Object k = ks[r.nextInt(n)]; String w = "set " + round + "/" + s;
         switch (r.nextInt(14)) {
            case 0, 1, 2, 3 -> eq(a.add(k), b.add(k), w);
            case 4, 5 -> eq(a.remove(k), b.remove(k), w);
            case 6, 7 -> eq(a.contains(k), b.contains(k), w);
            case 8 -> { List<Object> l = new ArrayList<>(); for (int i = r.nextInt(20); i > 0; i--) l.add(ks[r.nextInt(n)]); int q = r.nextInt(16);
               if (q < 6) eq(a.addAll(l), b.addAll(l), w); else if (q < 12) eq(a.removeAll(l), b.removeAll(l), w); else if (q < 15) eq(a.containsAll(l), b.containsAll(l), w); else eq(a.retainAll(l), b.retainAll(l), w); }
            case 9 -> { eq(a.removeIf(x -> Objects.hashCode(x) % 7 == 0), b.removeIf(x -> Objects.hashCode(x) % 7 == 0), w); }
            case 10 -> { if (r.nextInt(9) == 0) { a.clear(); b.clear(); } }
            case 11 -> { @SuppressWarnings("unchecked") HashSet<Object> x = (HashSet<Object>)a.clone(), y = (HashSet<Object>)b.clone(); a = x; b = y; }
            default -> { eq(new ArrayList<>(a), new ArrayList<>(b), w); eq(Arrays.asList(a.toArray(new Object[0])), Arrays.asList(b.toArray(new Object[0])), w); eq(a.equals(b), true, w); eq(a.stream().toList(), b.stream().toList(), w); }
         }
      }
   }

   public static void main(String[] x) {
      for (int i = 0, n = pzopt.Rounds.of(250, 100); i < n; i++) { maps(new Random(i), i); sets(new Random(i), i); }
      for (kind = 0; kind < 9; kind++) {
         for (int i = 0, n = pzopt.Rounds.of(1000, 120); i < n; i++) maps(new Random(1000 + i), i);
         System.out.println(new String[]{"FlatHashMap", "FlatFilterMap", "FlatStoredHashMap", "FlatNoHashMap", "FilterHashMap", "FlatRefHashMap", "FlatRefSharedHashMap", "FlatRefTypedHashMap", "FlatRefObjHashMap"}[kind] + " OK");
      }
      System.out.println("FlatHashTest: " + checks + " checks OK");
   }
}
