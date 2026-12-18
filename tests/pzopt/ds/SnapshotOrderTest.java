package pzopt.ds;

import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * One writer, two readers, the order of the threads forced (ds-structures found it by reading, 2026-12-17): the writer stops between the superclass's
 * change and {@code wrote}, the first reader inside {@code build} after it has read the entries. In the classes before that day the second
 * reader then saw the new value, the old one and the new one again. The seams are package methods the test's subclasses override.
 */
public class SnapshotOrderTest {
   static final Object OLD = "old", NEW = "new";
   static int fails;

   /** Where the threads stop; a permit lets one through. */
   static final class Gate {
      final Semaphore came = new Semaphore(0), go = new Semaphore(0);
      volatile Thread who; // only this thread stops here, once

      void pass() {
         if (Thread.currentThread() == who) {
            who = null;
            came.release();
            go.acquireUninterruptibly();
         }
      }
   }

   static final class Gates {
      final Gate entering = new Gate(), begun = new Gate(), changed = new Gate(), copied = new Gate();
   }

   static final class Chm extends SnapshotChm<Object, Object> {
      transient Gates g = new Gates();

      @Override
      void begin() {
         g.entering.pass();
         super.begin();
         g.begun.pass();
      }

      @Override
      void wrote() {
         g.changed.pass();
         super.wrote();
      }

      @Override
      void copied() {
         g.copied.pass();
      }
   }

   static final class Table extends SnapshotHashtable<Object, Object> {
      transient Gates g = new Gates();

      @Override
      void begin() {
         g.entering.pass();
         super.begin();
         g.begun.pass();
      }

      @Override
      void wrote() {
         g.changed.pass();
         super.wrote();
      }

      @Override
      void copied() {
         g.copied.pass();
      }
   }

   static Thread run(Gate g, Runnable r) {
      Thread t = new Thread(r);
      t.setDaemon(true);
      g.who = t;
      t.start();
      return t;
   }

   /** Waits for the thread at the gate, or for its end: false = it never came. */
   static boolean at(Gate g, Thread t) throws Exception {
      while (!g.came.tryAcquire(5, java.util.concurrent.TimeUnit.MILLISECONDS)) {
         if (!t.isAlive()) {
            return g.came.tryAcquire();
         }
      }
      return true;
   }

   static void join(Thread t) throws Exception {
      t.join(20000);
      if (t.isAlive()) {
         throw new AssertionError("a thread hangs");
      }
   }

   static void say(String name, boolean ok, String seen) {
      System.out.println("SnapshotOrderTest " + name + ": " + seen + (ok ? "" : "   WRONG"));
      if (!ok) {
         fails++;
      }
   }

   static Map<Object, Object> filled(Map<Object, Object> m) {
      for (int i = 0; i < 8; i++) {
         m.put("k" + i, OLD);
      }
      return m;
   }

   /** @param early the writer is stopped before the change (after begin) while the first reader reads the entries, then after it */
   static void write(String name, Map<Object, Object> m, Gates g, boolean early, boolean absent) throws Exception {
      Object key = absent ? "fresh" : "k3";
      filled(m);
      Runnable ask = () -> {
         for (int i = 0; i < 4096; i++) {
            m.get("k1"); // enough reads without a write for a copy
         }
      };
      Thread w, a;
      boolean built;
      if (early) { // begin ... entries read ... change ... B ... copy published ... B ... wrote ... B
         w = new Thread(() -> m.put(key, NEW));
         w.setDaemon(true);
         g.begun.who = w;
         g.changed.who = w;
         w.start();
         if (!at(g.begun, w)) {
            throw new AssertionError("the writer never began");
         }
         a = run(g.copied, ask);
         built = at(g.copied, a);
         g.begun.go.release();
      } else { // entries read ... begin, change ... B ... copy published ... B ... wrote ... B
         a = run(g.copied, ask);
         built = at(g.copied, a);
         w = run(g.changed, () -> m.put(key, NEW));
      }
      boolean waits = false;
      while (!g.changed.came.tryAcquire(5, java.util.concurrent.TimeUnit.MILLISECONDS)) {
         if (built && w.getState() == Thread.State.BLOCKED) { // Hashtable: the copy is made and every write done under the table's own lock, this order cannot happen
            waits = true;
            built = false;
            g.copied.go.release();
            join(a);
         } else if (!w.isAlive()) {
            throw new AssertionError("the writer never changed the map");
         }
      }
      String one = see(m, key);
      g.copied.who = null;
      if (built) {
         g.copied.go.release();
      }
      join(a);
      String two = see(m, key);
      g.changed.go.release();
      join(w);
      String three = see(m, key);
      boolean ok = one.equals("new true") && two.equals(one) && three.equals(one);
      say(name + (absent ? ", a key put in" : ", a value replaced") + (early ? ", copy built inside the write" : ", copy built before the write") + (waits ? " (the writer waited for the copy)" : ""), ok, one + " | " + two + " | " + three);
      // and the copy comes back afterwards, right
      ask.run();
      say(name + " afterwards", see(m, key).equals("new true"), see(m, key));
   }

   static String see(Map<Object, Object> m, Object key) {
      return m.get(key) + " " + m.containsKey(key);
   }

   /** The first view is being handed out to one thread; another one takes a view and removes through it. */
   static void view(String name, Map<Object, Object> m, Gates g) throws Exception {
      filled(m);
      for (int i = 0; i < 4096; i++) {
         m.get("k1");
      }
      Thread a = run(g.entering, () -> m.keySet()); // stops before the version is raised
      if (!at(g.entering, a)) {
         throw new AssertionError("the view was never asked");
      }
      Thread[] b = new Thread[1];
      String[] seen = {"hangs"};
      b[0] = new Thread(() -> {
         for (java.util.Iterator<Object> i = m.keySet().iterator(); i.hasNext();) {
            if (i.next().equals("k3")) {
               i.remove(); // the map's own write methods see nothing of it
            }
         }
         seen[0] = see(m, "k3");
      });
      b[0].setDaemon(true);
      b[0].start();
      join(b[0]);
      g.entering.go.release();
      join(a);
      say(name + ", removed through a view while the first view is handed out", seen[0].equals("null false"), seen[0]);
   }

   public static void main(String[] args) throws Exception {
      for (boolean early : new boolean[]{true, false}) {
         for (boolean absent : new boolean[]{false, true}) {
            Chm c = new Chm();
            write("SnapshotChm", c, c.g, early, absent);
            Table t = new Table();
            write("SnapshotHashtable", t, t.g, early, absent);
         }
      }
      Chm c = new Chm();
      view("SnapshotChm", c, c.g);
      Table t = new Table();
      view("SnapshotHashtable", t, t.g);
      if (fails != 0) {
         throw new AssertionError(fails + " wrong");
      }
      System.out.println("SnapshotOrderTest ok");
   }
}
