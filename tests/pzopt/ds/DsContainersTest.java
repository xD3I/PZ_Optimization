package pzopt.ds;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Stack;

/** The containers of the data-structure pass against the stock ones: random operations, same answers, same order. */
public class DsContainersTest {
   static int fails;

   static void ok(boolean b, String what) {
      if (!b) {
         fails++;
         System.err.println("DsContainersTest: " + what);
      }
   }

   static final class Key extends OperandKey {
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.dsFast", "true"); // before Config loads
      ok(pzopt.Ds.SNAPSHOT && pzopt.Ds.maintained(pzopt.Ds.F_OWN), "dsFast turns the families on (Overrides.enabled " + pzopt.Overrides.enabled() + ")");
      Random r = new Random(7);
      frameList(r);
      nameMap(r);
      if (!pzopt.Ds.ALT) { // an alternation switches solo off: the map is then a HashMap in the stock order, what nameMap() checks
         nameMapSolo(r);
         soloUsers();
      }
      snapshot(r);
      stack();
      units(r);
      ints(r);
      slots(r);
      pile(r);
      pool();
      intKeys(r);
      ring(r);
      numMap(r);
      readers();
      if (fails != 0) {
         throw new AssertionError(fails + " failures");
      }
      System.out.println("DsContainersTest ok");
   }

   static void frameList(Random r) {
      List<Integer> a = new ArrayList<>(), b = new FrameList<>();
      for (int round = 0; round < 3000; round++) {
         int op = r.nextInt(20);
         if (op < 12) {
            Integer v = r.nextInt(8) == 0 ? null : Integer.valueOf(r.nextInt(400));
            a.add(v);
            b.add(v);
         } else if (op < 14 && !a.isEmpty()) {
            int i = r.nextInt(a.size());
            ok(java.util.Objects.equals(a.remove(i), b.remove(i)), "remove(i)");
         } else if (op == 14) {
            Integer v = Integer.valueOf(r.nextInt(400));
            ok(a.remove(v) == b.remove(v), "remove(o)");
         } else if (op == 15) {
            int i = r.nextInt(a.size() + 1);
            a.add(i, round);
            b.add(i, round);
         } else if (op == 16 && !a.isEmpty()) {
            int i = r.nextInt(a.size());
            ok(java.util.Objects.equals(a.set(i, -round), b.set(i, -round)), "set");
         } else if (op == 17 && r.nextInt(4) == 0) {
            a.clear();
            b.clear();
         }
         ok(a.equals(b) && b.equals(a) && a.size() == b.size() && a.isEmpty() == b.isEmpty(), "equal after op " + op);
         Integer q = r.nextInt(400);
         ok(a.indexOf(q) == b.indexOf(q) && a.contains(q) == b.contains(q), "indexOf");
      }
      boolean cme = false;
      b.clear();
      b.add(1);
      b.add(2);
      b.add(3);
      try {
         for (Integer i : b) {
            b.add(9);
         }
      } catch (ConcurrentModificationException e) {
         cme = true;
      }
      ok(cme, "a change during a walk raises");
      boolean oob = false;
      try {
         b.get(b.size());
      } catch (IndexOutOfBoundsException e) {
         oob = true;
      }
      ok(oob, "get past the end raises");
   }

   static void nameMap(Random r) {
      for (int seed = 0; seed < 40; seed++) {
         HashMap<String, Integer> a = new HashMap<>();
         NameMap<Integer> b = new NameMap<>(0, -1, 4, (seed & 3) == 0, (seed & 3) == 1, false); // a quarter each: variant direct, variant inorder
         for (int i = 0; i < 400; i++) {
            String k = new String("name" + r.nextInt(120));
            switch (r.nextInt(10)) {
               case 0 -> ok(java.util.Objects.equals(a.remove(k), b.remove(k)), "remove");
               case 1 -> ok(java.util.Objects.equals(a.putIfAbsent(k, i), b.putIfAbsent(k, i)), "putIfAbsent");
               case 2 -> {
                  if (r.nextInt(20) == 0) {
                     a.clear();
                     b.clear();
                  }
               }
               default -> ok(java.util.Objects.equals(a.put(k, i), b.put(k, i)), "put");
            }
            String q = "name" + r.nextInt(130);
            ok(java.util.Objects.equals(a.get(q), b.get(q)), "get " + q);
            ok(java.util.Objects.equals(a.getOrDefault(q, -5), b.getOrDefault(q, -5)), "getOrDefault");
            ok(a.containsKey(q) == b.containsKey(q) && a.size() == b.size(), "containsKey / size");
            ok(b.getNear(r.nextInt(10), q.intern()) == b.get(q), "getNear");
         }
         Iterator<Map.Entry<String, Integer>> ia = a.entrySet().iterator(), ib = b.entrySet().iterator();
         NameMap.Order o = b.order();
         int n = 0;
         while (ia.hasNext()) {
            Map.Entry<String, Integer> x = ia.next(), y = ib.next();
            ok(x.equals(y) && x.getKey().equals(o.names[n]) && x.getValue().equals(o.values[n]), "iteration order");
            n++;
         }
         ok(!ib.hasNext() && n == o.names.length, "iteration length");
         b.put(null, 3);
         a.put(null, 3);
         ok(b.get(null) == 3 && java.util.Objects.equals(a.get("name1"), b.get("name1")), "null key");
      }
   }

   /** A solo map does not answer containsKey (NameMap): no class that holds one may call it, seen by the name in its constant pool. */
   static void soloUsers() throws Exception {
      for (String c : new String[]{"zombie/core/opengl/ShaderProgram", "zombie/core/rendering/ShaderPropertyBlock", "zombie/core/Core"}) {
         try (java.io.InputStream in = DsContainersTest.class.getClassLoader().getResourceAsStream("pzopt/overrides/" + c + ".class")) {
            String text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1);
            ok(text.contains("NameMap") && !text.contains("containsKey"), "solo user " + c);
         }
      }
   }

   /** Variant solo: the answers of a HashMap, walks in insertion order until something it does not cover turns it into an ordinary NameMap. */
   static void nameMapSolo(Random r) {
      for (int seed = 0; seed < 400; seed++) {
         java.util.LinkedHashMap<String, Integer> a = new java.util.LinkedHashMap<>();
         NameMap<Integer> b = new NameMap<>(0, -1, 4, (seed & 3) == 0, (seed & 3) == 1, true);
         for (int i = 0; i < 300; i++) {
            String k = new String("name" + r.nextInt(120));
            if (r.nextInt(150) == 0) {
               a.clear();
               b.clear();
            } else {
               ok(java.util.Objects.equals(a.put(k, i), b.put(k, i)), "solo put");
            }
            String q = "name" + r.nextInt(130);
            ok(java.util.Objects.equals(a.get(q), b.get(q)), "solo get " + q);
            ok(java.util.Objects.equals(a.getOrDefault(q, -5), b.getOrDefault(q, -5)), "solo getOrDefault");
            ok(a.size() == b.size() && a.isEmpty() == b.isEmpty(), "solo size"); // containsKey: see soloUsers
            ok(b.getNear(r.nextInt(10), q.intern()) == b.get(q), "solo getNear");
            ok(b.get(null) == null, "solo null");
         }
         soloWalk(a, b, true);
         for (Map.Entry<String, Integer> e : b.entrySet()) {
            e.setValue(e.getValue() + 1);
         }
         a.replaceAll((k, v) -> v + 1);
         soloWalk(a, b, true);
         ok(a.equals(b) && b.equals(a) && a.hashCode() == b.hashCode() && new HashMap<>(b).equals(a) && b.clone().equals(a), "solo equals / copy");
         String k = "name" + r.nextInt(130);
         switch (seed % 10) {
            case 0 -> ok(java.util.Objects.equals(a.remove(k), b.remove(k)), "solo remove");
            case 1 -> ok(java.util.Objects.equals(a.put(null, 7), b.put(null, 7)), "solo null key");
            case 2 -> ok(java.util.Objects.equals(a.put(k, null), b.put(k, null)), "solo null value");
            case 3 -> ok(a.keySet().equals(b.keySet()), "solo keySet");
            case 4 -> ok(new java.util.HashSet<>(a.values()).equals(new java.util.HashSet<>(b.values())), "solo values");
            case 5 -> ok(java.util.Objects.equals(a.putIfAbsent(k, 9), b.putIfAbsent(k, 9)), "solo putIfAbsent");
            case 6 -> ok(java.util.Objects.equals(a.merge(k, 1, Integer::sum), b.merge(k, 1, Integer::sum)), "solo merge");
            case 7 -> {
               a.putAll(Map.of("x", 1, "name3", 2));
               b.putAll(Map.of("x", 1, "name3", 2));
            }
            case 8 -> ok(a.containsValue(5) == b.containsValue(5), "solo containsValue");
            default -> {
               int[] n = new int[1];
               b.forEach((x, y) -> n[0] += java.util.Objects.equals(a.get(x), y) ? 1 : 1000);
               ok(n[0] == a.size(), "solo forEach");
            }
         }
         for (int i = 0; i < 60; i++) {
            String q = "name" + r.nextInt(130);
            ok(java.util.Objects.equals(a.put(q, i), b.put(q, i)) && java.util.Objects.equals(a.get("name5"), b.get("name5")) && a.size() == b.size(), "after solo");
         }
         soloWalk(a, b, false);
      }
   }

   private static void soloWalk(Map<String, Integer> a, NameMap<Integer> b, boolean inOrder) {
      ok(a.equals(b) && b.entrySet().size() == a.size(), "solo entries");
      NameMap.Order o = b.order();
      ok(o.names.length == a.size(), "solo order length");
      int n = 0;
      if (inOrder) {
         Iterator<Map.Entry<String, Integer>> ib = b.entrySet().iterator();
         for (Map.Entry<String, Integer> x : a.entrySet()) {
            ok(x.equals(ib.next()) && x.getKey().equals(o.names[n]) && x.getValue().equals(o.values[n]), "solo walk order");
            n++;
         }
         ok(!ib.hasNext(), "solo walk length");
      }
   }

   static void snapshot(Random r) {
      Key[] keys = new Key[200];
      for (int i = 0; i < keys.length; i++) {
         keys[i] = new Key();
      }
      SnapshotMap m = new SnapshotMap();
      SnapshotMap[] other = {new SnapshotMap(), new SnapshotMap()};
      IdentityHashMap<Object, Object> s = new IdentityHashMap<>();
      for (int round = 0; round < 2000; round++) {
         int n = r.nextInt(12) == 0 ? r.nextInt(60) : r.nextInt(6);
         for (int i = 0; i < n; i++) {
            Key k = keys[r.nextInt(150)];
            Object v = new Object();
            ok(m.put(k, v) == s.put(k, v), "snapshot put");
            other[i & 1].put(keys[r.nextInt(150)], v);
         }
         for (int i = 0; i < 20; i++) {
            Key k = keys[r.nextInt(200)];
            ok(m.get(k) == s.get(k), "snapshot get");
         }
         ok(m.size() == s.size() && m.isEmpty() == s.isEmpty(), "snapshot size");
         if (r.nextInt(3) != 0) {
            m.clear();
            s.clear();
         }
      }
   }

   static void stack() {
      Stack<String> a = new Stack<>(), b = new PlainStack<>();
      for (int i = 0; i < 50; i++) {
         if (i % 3 == 2) {
            ok(a.pop().equals(b.pop()), "pop");
         } else {
            a.push("x" + i);
            b.push("x" + i);
         }
         ok(a.size() == b.size() && a.isEmpty() == b.isEmpty() && a.equals(b), "stack");
      }
      a.clear();
      b.clear();
      ok(b.isEmpty() && b.size() == 0, "stack clear");
   }

   static final class P extends OperandKey {
      P(int i) {
         dsNumber(i);
      }
   }

   static void slots(Random r) {
      for (int seed = 0; seed < 60; seed++) {
         IdentityHashMap<P, Object> a = new IdentityHashMap<>();
         SlotMap<P, Object> b = new SlotMap<>();
         P[] ps = new P[30];
         for (int i = 0; i < ps.length; i++) {
            ps[i] = new P(seed % 3 == 0 && i == 29 ? 5 : i + 1); // every third seed: two keys with one number
         }
         for (int i = 0; i < 400; i++) {
            P p = ps[r.nextInt(ps.length)];
            Object v = r.nextInt(9) == 0 ? null : new Object();
            switch (r.nextInt(8)) {
               case 0 -> ok(a.remove(p) == b.remove(p), "slot remove");
               case 1 -> {
                  if (r.nextInt(10) == 0) {
                     a.clear();
                     b.clear();
                  }
               }
               case 2 -> ok(a.computeIfAbsent(p, k -> v) == b.computeIfAbsent(p, k -> v), "slot computeIfAbsent");
               default -> ok(a.put(p, v) == b.put(p, v), "slot put");
            }
            P q = ps[r.nextInt(ps.length)];
            ok(a.get(q) == b.get(q) && a.containsKey(q) == b.containsKey(q), "slot get");
            ok(a.size() == b.size() && a.isEmpty() == b.isEmpty(), "slot size");
            if (i % 40 == 0) {
               ok(a.entrySet().equals(b.entrySet()) && a.keySet().equals(b.keySet()) && a.values().size() == b.values().size(), "slot views");
            }
         }
      }
   }

   static void pile(Random r) {
      java.util.ArrayDeque<Object> a = new java.util.ArrayDeque<>();
      ArrayPile<Object> b = new ArrayPile<>();
      for (int i = 0; i < 3000; i++) {
         if (r.nextInt(5) < 3) {
            Object o = new Object();
            a.push(o);
            b.push(o);
         } else {
            boolean ea = false, eb = false;
            Object x = null, y = null;
            try {
               x = a.pop();
            } catch (java.util.NoSuchElementException e) {
               ea = true;
            }
            try {
               y = b.pop();
            } catch (java.util.NoSuchElementException e) {
               eb = true;
            }
            ok(x == y && ea == eb, "pile pop");
         }
         ok(a.peek() == b.peek() && a.isEmpty() == b.isEmpty() && a.size() == b.size(), "pile peek");
      }
   }

   static void pool() {
      LocalPool<Object> p = new LocalPool<>();
      java.util.Set<Object> all = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
      ok(p.poll() == null, "pool empty");
      for (int i = 0; i < 100; i++) {
         Object o = new Object();
         all.add(o);
         p.offer(o);
         ok(p.contains(o), "pool contains");
      }
      java.util.Set<Object> back = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
      for (Object o; (o = p.poll()) != null;) {
         ok(back.add(o), "pool hands an object out once");
      }
      ok(back.equals(all), "pool returns everything");
   }

   static void intKeys(Random r) {
      HashMap<Integer, Integer> a = new HashMap<>();
      IntKeyMap<Integer> b = new IntKeyMap<>(0, -1);
      for (int i = 0; i < 5000; i++) {
         Integer k = r.nextInt(50) == 0 ? (Integer)r.nextInt() : (Integer)r.nextInt(500);
         if (r.nextInt(2) == 0) {
            ok(java.util.Objects.equals(a.put(k, i), b.put(k, i)), "int key put");
         } else if (r.nextInt(5) == 0) {
            ok(java.util.Objects.equals(a.remove(k), b.remove(k)), "int key remove");
         }
         ok(java.util.Objects.equals(a.get(k), b.get(k)) && java.util.Objects.equals(a.get(k), b.at(k)) && a.containsKey(k) == b.containsKey(k), "int key get");
      }
      ok(new ArrayList<>(a.entrySet()).equals(new ArrayList<>(b.entrySet())), "int key order");
   }

   static void units(Random r) {
      UnitSet u = new UnitSet();
      IdentityHashMap<Object, Integer> m = new IdentityHashMap<>();
      Object[] o = new Object[24];
      for (int i = 0; i < o.length; i++) {
         o[i] = new Object();
      }
      for (int i = 0; i < 5000; i++) {
         Object x = o[r.nextInt(o.length)];
         Integer v = m.get(x);
         ok((v == null ? -1 : v) == u.of(x), "unit");
         if (v == null) {
            if (m.size() == 16) {
               m.clear();
               u.clear();
            }
            m.put(x, m.size());
            u.add(x);
         }
      }
   }

   static void ints(Random r) {
      IntSlots<Integer> a = new IntSlots<>(0, 0);
      HashMap<Integer, Integer> m = new HashMap<>();
      for (int i = 0; i < 5000; i++) {
         int k = r.nextInt(40) == 0 ? r.nextInt() : r.nextInt(300);
         if (r.nextInt(3) == 0) {
            a.put(k, i);
            m.put(k, i);
         } else if (r.nextInt(9) == 0) {
            a.put(k, null);
            m.remove(k);
         }
         ok(java.util.Objects.equals(a.get(k), m.get(k)), "int slot");
      }
   }

   static void ring(Random r) {
      java.util.ArrayDeque<Object> a = new java.util.ArrayDeque<>();
      FreeRing<Object> b = new FreeRing<>();
      for (int round = 0; round < 20000; round++) {
         int op = r.nextInt(40);
         if (op < 20) {
            Object o = new Object();
            a.add(o);
            b.add(o);
         } else if (op < 39) {
            ok(a.isEmpty() == b.isEmpty(), "ring isEmpty");
            if (!a.isEmpty()) {
               ok(a.removeFirst() == b.removeFirst(), "ring order");
            }
         } else if (r.nextInt(20) == 0) {
            a.clear();
            b.clear();
         }
         ok(a.size() == b.size(), "ring size");
         if (round % 500 == 0) {
            List<Object> x = new ArrayList<>(), y = new ArrayList<>();
            a.forEach(x::add);
            b.forEach(y::add);
            ok(x.equals(y), "ring forEach");
         }
      }
   }

   static void numMap(Random r) {
      HashMap<Long, String> a = new HashMap<>(), b = new NumMap<>(Long.class, pzopt.Ds.F_META_ROOMS, pzopt.Ds.S_META_ROOMS, 4);
      for (int round = 0; round < 60000; round++) {
         Long k = r.nextInt(50) == 0 ? null : Long.valueOf((long)r.nextInt(60) << (r.nextBoolean() ? 32 : 0));
         String v = r.nextInt(30) == 0 ? null : "v" + r.nextInt(9);
         switch (r.nextInt(14)) {
            case 0, 1, 2, 3 -> ok(java.util.Objects.equals(a.put(k, v), b.put(k, v)), "num put");
            case 4, 5 -> ok(java.util.Objects.equals(a.remove(k), b.remove(k)), "num remove");
            case 6 -> ok(java.util.Objects.equals(a.putIfAbsent(k, v), b.putIfAbsent(k, v)), "num putIfAbsent");
            case 7 -> ok(java.util.Objects.equals(a.computeIfAbsent(k, x -> v), b.computeIfAbsent(k, x -> v)), "num computeIfAbsent");
            case 8 -> ok(java.util.Objects.equals(a.computeIfPresent(k, (x, y) -> v), b.computeIfPresent(k, (x, y) -> v)), "num computeIfPresent");
            case 9 -> ok(a.remove(k, v) == b.remove(k, v), "num remove(k,v)");
            case 10 -> ok(a.values().remove(v) == b.values().remove(v), "num view remove");
            case 11 -> {
               if (r.nextInt(200) == 0) {
                  a.clear();
                  b.clear();
               }
            }
            case 12 -> ok(java.util.Objects.equals(a.replace(k, v), b.replace(k, v)), "num replace");
            default -> ok(java.util.Objects.equals(a.getOrDefault(k, "z"), b.getOrDefault(k, "z")), "num getOrDefault");
         }
         Long q = Long.valueOf(r.nextInt(60));
         ok(java.util.Objects.equals(a.get(q), b.get(q)) && a.containsKey(q) == b.containsKey(q) && a.size() == b.size(), "num get");
         ok(b.get("x") == null, "num other class");
         if (round % 1000 == 0) {
            ok(new ArrayList<>(a.keySet()).equals(new ArrayList<>(b.keySet())), "num order");
         }
      }
   }

   /** One writer, several readers of the two maps that other threads may read: a key that is in from before the start on is always found, with its own value. */
   static void readers() {
      NumMap<Long, long[]> m = new NumMap<>(Long.class, pzopt.Ds.F_META_ROOMS, pzopt.Ds.S_META_ROOMS, 4);
      NameMap<String> names = new NameMap<>(pzopt.Ds.F_SHARED_TEXTURES, -1, 4);
      for (long k = 0; k < 64; k++) {
         m.put(k, new long[] {k});
         names.put("n" + k, "n" + k);
      }
      java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
      java.util.concurrent.atomic.AtomicInteger bad = new java.util.concurrent.atomic.AtomicInteger();
      Thread[] ts = new Thread[4];
      for (int i = 0; i < ts.length; i++) {
         int seed = i;
         ts[i] = new Thread(() -> {
            Random r = new Random(seed);
            while (!stop.get()) {
               long k = r.nextInt(4096);
               long[] v = m.get(k);
               String s = names.get("n" + k);
               if (v == null ? k < 64 : v[0] != k) {
                  bad.incrementAndGet();
               }
               if (s == null ? k < 64 : !s.equals("n" + k)) {
                  bad.incrementAndGet();
               }
            }
         });
         ts[i].start();
      }
      Random r = new Random(5);
      long end = System.nanoTime() + 400_000_000L;
      for (int n = 0; System.nanoTime() < end; n++) {
         long k = 64 + r.nextInt(4032);
         if (r.nextInt(3) == 0) {
            m.remove(k);
         } else {
            m.put(k, new long[] {k});
         }
         if (n < 4032) {
            names.put("n" + (64 + n), "n" + (64 + n));
         }
      }
      stop.set(true);
      for (Thread t : ts) {
         try {
            t.join();
         } catch (InterruptedException e) {
            throw new RuntimeException(e);
         }
      }
      ok(bad.get() == 0, "readers beside a writer: " + bad.get() + " wrong answers");
   }
}
