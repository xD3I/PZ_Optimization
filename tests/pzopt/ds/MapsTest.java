package pzopt.ds;

import java.util.*;

/** The ds maps against java.util.HashMap over random operation sequences; IndexedHashMap's iteration order included. */
public class MapsTest {
   static int checks;
   static void eq(Object a, Object b, String what) { checks++; if (!Objects.equals(a, b)) throw new AssertionError(what + ": " + a + " != " + b); }

   /** hashes that collide often, equals by value */
   record Bad(int v) { public int hashCode() { return this.v & 7; } }

   interface M<K> { Object get(K k); Object put(K k, Object v); Object remove(K k); boolean has(K k); int size(); void clear(); Object def(K k, Object d); void each(Set<Object> keys); }

   static <K> void run(String name, K[] keys, M<K> m, Random r) {
      HashMap<K, Object> h = new HashMap<>();
      for (int i = 0; i < 60000; i++) {
         K k = keys[r.nextInt(keys.length)]; String w = name + " op " + i;
         switch (r.nextInt(i % 20000 < 8000 ? 8 : 12)) {
            case 0, 1, 2 -> { Object v = r.nextInt(10) == 0 ? null : (Object)i; eq(m.put(k, v), h.put(k, v), w + " put"); }
            case 3, 4 -> eq(m.get(k), h.get(k), w + " get");
            case 5 -> eq(m.has(k), h.containsKey(k), w + " has");
            case 6 -> eq(m.def(k, "d"), h.getOrDefault(k, "d"), w + " def");
            case 7 -> eq(m.size(), h.size(), w + " size");
            default -> eq(m.remove(k), h.remove(k), w + " remove");
         }
         if (r.nextInt(4000) == 0) { m.clear(); h.clear(); }
         if (r.nextInt(500) == 0) { for (K q : keys) eq(m.get(q), h.get(q), w + " sweep"); HashSet<Object> seen = new HashSet<>(); m.each(seen); eq(seen, new HashSet<Object>(h.keySet()), w + " keys"); }
      }
   }

   static void indexed(Random r) {
      for (int round = 0; round < 30; round++) {
         Object[] keys = new Object[40 + round * 20]; for (int i = 0; i < keys.length; i++) keys[i] = i == 0 ? null : round % 3 == 0 ? new Bad(i) : "k" + r.nextInt(100000);
         IndexedHashMap<Object, Object> m = new IndexedHashMap<>(); HashMap<Object, Object> h = new HashMap<>();
         for (int i = 0; i < 20000; i++) {
            Object k = keys[r.nextInt(keys.length)]; String w = "indexed " + round + "/" + i; int op = r.nextInt(400);
            if (op < 300) { eq(m.get(k), h.get(k), w + " get"); eq(m.containsKey(k), h.containsKey(k), w + " has"); }
            else if (op < 320) eq(m.put(k, i), h.put(k, i), w);
            else if (op < 325) eq(m.remove(k), h.remove(k), w);
            else if (op == 325) { m.keySet().remove(k); h.keySet().remove(k); eq(m.put("x" + i, i), h.put("x" + i, i), w); }
            else if (op == 326) { Iterator<Object> a = m.values().iterator(), b = h.values().iterator(); if (a.hasNext()) { a.next(); b.next(); a.remove(); b.remove(); } }
            else if (op == 327) { for (Map.Entry<Object, Object> e : m.entrySet()) if (e.getValue() instanceof Integer v && v % 3 == 0) e.setValue(-v); for (Map.Entry<Object, Object> e : h.entrySet()) if (e.getValue() instanceof Integer v && v % 3 == 0) e.setValue(-v); }
            else if (op == 328) { m.merge(k, 5, (a, b) -> null); h.merge(k, 5, (a, b) -> null); }
            else if (op == 329) eq(m.computeIfAbsent(k, q -> "c"), h.computeIfAbsent(k, q -> "c"), w);
            else if (op == 330) { m.values().removeIf(v -> v instanceof Integer x && x % 5 == 0); h.values().removeIf(v -> v instanceof Integer x && x % 5 == 0); }
            else if (op == 331) { m.replaceAll((a, b) -> "r"); h.replaceAll((a, b) -> "r"); }
            else if (op == 332 && r.nextInt(10) == 0) { m.clear(); h.clear(); }
            else if (op == 333) { @SuppressWarnings("unchecked") IndexedHashMap<Object, Object> c = (IndexedHashMap<Object, Object>)m.clone(); c.put("clone", 1); eq(c.get("clone"), 1, w); eq(m.get("clone"), h.get("clone"), w); m = c; @SuppressWarnings("unchecked") HashMap<Object, Object> hc = (HashMap<Object, Object>)h.clone(); h = hc; h.put("clone", 1); }
            if (op > 390) { eq(new ArrayList<>(m.keySet()), new ArrayList<>(h.keySet()), w + " order"); eq(new ArrayList<>(m.values()), new ArrayList<>(h.values()), w + " values"); }
         }
      }
   }

   public static void main(String[] a) {
      for (int seed = 0; seed < 6; seed++) {
         Random r = new Random(seed);
         String[] ks = new String[300]; for (int i = 1; i < ks.length; i++) ks[i] = i % 3 == 0 ? new String("k" + i / 2) : "k" + i;
         StrMap<Object> s = new StrMap<>(seed * 10);
         run("StrMap", ks, new M<String>() { public Object get(String k) { return s.get(k); } public Object put(String k, Object v) { return s.put(k, v); } public Object remove(String k) { return s.remove(k); } public boolean has(String k) { return s.containsKey(k); }
            public int size() { return s.size(); } public void clear() { s.clear(); } public Object def(String k, Object d) { return s.getOrDefault(k, d); } public void each(Set<Object> x) { s.forEachUnordered((k, v) -> x.add(k)); } }, r);
         Bad[] bs = new Bad[200]; for (int i = 1; i < bs.length; i++) bs[i] = new Bad(i / 2 * (seed % 2 == 0 ? 1 : 1 << 20));
         ObjMap<Bad, Object> o = new ObjMap<>();
         run("ObjMap", bs, new M<Bad>() { public Object get(Bad k) { return o.get(k); } public Object put(Bad k, Object v) { return o.put(k, v); } public Object remove(Bad k) { return o.remove(k); } public boolean has(Bad k) { return o.containsKey(k); }
            public int size() { return o.size(); } public void clear() { o.clear(); } public Object def(Bad k, Object d) { return o.getOrDefault(k, d); } public void each(Set<Object> x) { o.forEachUnordered((k, v) -> x.add(k)); } }, r);
         Object[] is = new Object[300]; for (int i = 1; i < is.length; i++) is[i] = new Object();
         IdMap<Object, Object> d = new IdMap<>();
         run("IdMap", is, new M<Object>() { public Object get(Object k) { return d.get(k); } public Object put(Object k, Object v) { return d.put(k, v); } public Object remove(Object k) { return d.remove(k); } public boolean has(Object k) { return d.containsKey(k); }
            public int size() { return d.size(); } public void clear() { d.clear(); } public Object def(Object k, Object x) { return d.getOrDefault(k, x); } public void each(Set<Object> x) { d.forEachUnordered((k, v) -> x.add(k)); } }, r);
         Integer[] ns = new Integer[400]; for (int i = 0; i < ns.length; i++) ns[i] = i < 200 ? i - 20 : r.nextInt(); 
         IntMap<Object> n = new IntMap<>(seed);
         run("IntMap", ns, new M<Integer>() { public Object get(Integer k) { return n.get(k); } public Object put(Integer k, Object v) { return n.put(k, v); } public Object remove(Integer k) { return n.remove(k); } public boolean has(Integer k) { return n.containsKey(k); }
            public int size() { return n.size(); } public void clear() { n.clear(); } public Object def(Integer k, Object x) { return n.containsKey(k) ? n.get(k) : x; } public void each(Set<Object> x) { n.forEachUnordered((k, v) -> x.add(k)); } }, r);
         Long[] ls = new Long[400]; for (int i = 0; i < ls.length; i++) ls[i] = i < 200 ? (long)(i - 20) << (seed % 2 * 32) : r.nextLong();
         LongMap<Object> l = new LongMap<>(seed);
         run("LongMap", ls, new M<Long>() { public Object get(Long k) { return l.get(k); } public Object put(Long k, Object v) { return l.put(k, v); } public Object remove(Long k) { return l.remove(k); } public boolean has(Long k) { return l.containsKey(k); }
            public int size() { return l.size(); } public void clear() { l.clear(); } public Object def(Long k, Object x) { return l.containsKey(k) ? l.get(k) : x; } public void each(Set<Object> x) { l.forEachUnordered((k, v) -> x.add(k)); } }, r);
         indexed(r);
      }
      System.out.println("MapsTest: " + checks + " checks OK");
   }
}
