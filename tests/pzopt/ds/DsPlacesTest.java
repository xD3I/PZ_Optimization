package pzopt.ds;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.core.skinnedmodel.animation.IAnimListener;

/** The families of build b13 that a JVM alone can ask: the sorts by keys, the name table's second fill, the memo in front of FileGuidTable's trees, a track's listeners. */
public class DsPlacesTest {
   static void is(boolean ok, String what) {
      if (!ok) {
         throw new AssertionError(what);
      }
   }

   record Item(float v, int n) {
   }

   static void sorts() {
      Random r = new Random(3);
      float[] odd = {0.0F, -0.0F, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, -Float.MIN_VALUE, Float.MAX_VALUE, 1.0F, 1.0F};
      KeySort s = new KeySort();
      Comparator<Item> c = (a, b) -> Float.compare(a.v, b.v);
      int lists = 0;
      for (int round = 0; round < 20000; round++) {
         int n = r.nextInt(round % 50 == 0 ? 700 : 40);
         ArrayList<Item> l = new ArrayList<>();
         for (int i = 0; i < n; i++) {
            l.add(new Item(r.nextInt(6) == 0 ? odd[r.nextInt(odd.length)] : r.nextInt(3) == 0 ? r.nextInt(8) : r.nextFloat() * 1000.0F - 200.0F, i));
         }
         if (round % 3 == 0) {
            l.sort(c); // in order already, as a list kept from the frame before
         }
         ArrayList<Item> stock = new ArrayList<>(l), all = new ArrayList<>(l), front = new ArrayList<>(l), near = new ArrayList<>(l);
         stock.sort(c);
         long[] k = s.keys(n);
         for (int i = 0; i < n; i++) {
            k[i] = KeySort.ascending(all.get(i).v, i);
         }
         s.apply(all, n);
         is(same(stock, all, n), "apply " + round);
         k = s.keys(n);
         for (int i = 0; i < n; i++) {
            k[i] = KeySort.ascending(front.get(i).v, i);
         }
         int m = 1 + r.nextInt(25);
         s.first(front, n, m);
         is(same(stock, front, Math.min(m, n)), "first " + m + " of " + n);
         is(front.size() == n && new java.util.HashSet<>(front).containsAll(l), "first loses an element");
         double[] d = s.near(n);
         for (int i = 0; i < n; i++) {
            d[i] = near.get(i).v;
         }
         s.applyNear(near, n);
         is(same(stock, near, n), "applyNear " + round);
         lists++;
      }
      System.out.println("DsPlacesTest sorts ok: " + lists + " lists");
   }

   static boolean same(List<?> a, List<?> b, int n) {
      for (int i = 0; i < n; i++) {
         if (a.get(i) != b.get(i)) {
            return false;
         }
      }
      return true;
   }

   static void tables() {
      for (boolean intern : new boolean[] {true, false}) {
         NameTable<Integer> t = new NameTable<>(4, intern);
         int n = 20000;
         for (int i = 0; i < n; i++) {
            is(t.put(new String("Text_" + i), i) == null, "new name");
         }
         long at = System.nanoTime();
         for (int i = 0; i < n; i++) {
            is(t.put(new String("Text_" + i), -i) == i, "old value");
         }
         long ms = (System.nanoTime() - at) / 1000000L;
         for (int i = 0; i < n; i++) {
            is(t.get("Text_" + i) == -i && t.nameAt(i).equals("Text_" + i) && t.valueAt(i) == -i, "second fill");
         }
         Random r = new Random(1);
         for (int i = 0; i < 300; i++) {
            int x = r.nextInt(n);
            t.put("Text_" + x, i);
            is(t.get("Text_" + x) == i && t.valueAt(x) == i, "any order");
         }
         is(t.size() == n, "size");
         System.out.println("DsPlacesTest name table ok (intern " + intern + "): a second fill of " + n + " names took " + ms + " ms");
      }
   }

   static void memo() throws Exception {
      Map<String, String> tree = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
      for (int i = 0; i < 3000; i++) {
         tree.put("Guid-" + i, "file" + i);
      }
      Map<String, String> memo = pzopt.LookupMemo.newStringMemo();
      is(memo.getClass() != java.util.concurrent.ConcurrentHashMap.class, "dsLookupMemo is off in its own test");
      AtomicLong wrong = new AtomicLong();
      Thread[] ts = new Thread[4];
      for (int k = 0; k < ts.length; k++) {
         int seed = k;
         ts[k] = new Thread(() -> {
            Random r = new Random(seed);
            for (int i = 0; i < 400000; i++) {
               int x = r.nextInt(3300);
               String key = (r.nextBoolean() ? "Guid-" : "guid-") + x, v = pzopt.LookupMemo.get(memo, tree, key);
               if (x < 3000 ? !("file" + x).equals(v) : v != null) {
                  wrong.incrementAndGet();
               }
            }
         });
         ts[k].start();
      }
      for (Thread t : ts) {
         t.join();
      }
      is(wrong.get() == 0, wrong + " wrong answers of the guid memo");
      is(pzopt.LookupMemo.get(memo, new java.util.HashMap<>(), null) == null, "null key");
      Object h = new Object();
      pzopt.LookupMemo.putHandle("X", h);
      is(pzopt.LookupMemo.handle(new String("X")) == h && pzopt.LookupMemo.handle("x") == null, "handle");
      System.out.println("DsPlacesTest lookup memo ok");
   }

   /** The game's AnimationTrack.invokeListeners over plain lists. */
   static final class Stock {
      final ArrayList<IAnimListener> listeners = new ArrayList<>(), invoking = new ArrayList<>();

      void invoke(Consumer<IAnimListener> f) {
         if (!listeners.isEmpty()) {
            invoking.clear();
            invoking.addAll(listeners);
            for (int i = 0; i < invoking.size(); i++) {
               f.accept(invoking.get(i));
            }
         }
      }
   }

   static int calls, depth;

   static void listeners() throws Exception {
      Method invoke = AnimationTrack.class.getDeclaredMethod("invokeListeners", Consumer.class);
      invoke.setAccessible(true);
      java.lang.reflect.Field a = AnimationTrack.class.getDeclaredField("listeners"), b = AnimationTrack.class.getDeclaredField("listenersInvoking");
      a.setAccessible(true);
      b.setAccessible(true);
      IAnimListener[] ls = new IAnimListener[4];
      for (int i = 0; i < ls.length; i++) {
         ls[i] = (IAnimListener)java.lang.reflect.Proxy.newProxyInstance(DsPlacesTest.class.getClassLoader(), new Class<?>[] {IAnimListener.class}, (p, m, x) -> m.getReturnType() == boolean.class ? p == x[0] : m.getReturnType() == int.class ? System.identityHashCode(p) : null);
      }
      int nested = 0, all = 0;
      for (int round = 0; round < 30000; round++) {
         StringBuilder[] log = {new StringBuilder(), new StringBuilder()};
         for (int side = 0; side < 2; side++) {
            Random r = new Random(round);
            Stock s = new Stock();
            AnimationTrack t = side == 1 ? AnimationTrack.alloc() : null;
            @SuppressWarnings("unchecked") ArrayList<IAnimListener> list = side == 1 ? (ArrayList<IAnimListener>)a.get(t) : s.listeners, inv = side == 1 ? (ArrayList<IAnimListener>)b.get(t) : s.invoking;
            StringBuilder o = log[side];
            calls = 0;
            depth = 0;
            Consumer<IAnimListener>[] f = new Consumer[1];
            Runnable go = () -> {
               try {
                  if (t != null) invoke.invoke(t, f[0]); else s.invoke(f[0]);
               } catch (ReflectiveOperationException e) {
                  throw new RuntimeException(e);
               }
            };
            f[0] = l -> {
               for (int i = 0; i < ls.length; i++) if (ls[i] == l) o.append(i);
               if (++calls > 60) return;
               int acts = r.nextInt(3);
               for (int k = 0; k < acts; k++) {
                  switch (r.nextInt(5)) {
                     case 0 -> list.add(ls[r.nextInt(ls.length)]);
                     case 1 -> list.remove(ls[r.nextInt(ls.length)]);
                     case 2 -> {
                        if (depth < 3) {
                           depth++;
                           o.append('(');
                           go.run();
                           o.append(')');
                           depth--;
                        }
                     }
                     case 3 -> {
                        if (r.nextInt(4) == 0) { // the track is released and reset
                           list.clear();
                           inv.clear();
                        }
                     }
                     default -> {
                     }
                  }
               }
            };
            for (int i = r.nextInt(3); i >= 0; i--) list.add(ls[r.nextInt(ls.length)]);
            for (int i = 0; i < 3; i++) {
               go.run();
               o.append('|');
            }
            o.append(list.size());
            if (side == 1) t.release();
         }
         is(log[0].toString().contentEquals(log[1]), "listeners, round " + round + ": " + log[0] + " / " + log[1]);
         all++;
         if (log[0].indexOf("(") >= 0) nested++;
      }
      System.out.println("DsPlacesTest listeners ok: " + all + " tracks, " + nested + " with nested calls");
   }

   public static void main(String[] args) throws Exception {
      for (String k : new String[] {"dsSorts", "dsLookupMemo", "dsListeners"}) {
         System.setProperty("pzopt." + k, "true");
      }
      sorts();
      tables();
      memo();
      is(pzopt.Ds.listenersOn(), "dsListeners is off in its own test");
      listeners();
      System.out.println("DsPlacesTest OK");
   }
}
