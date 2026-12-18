package pzopt.ds;

import java.io.File;
import java.nio.file.Files;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Dev: which threads use each Stack / Vector / HashMap of the game (and how often a HashMap lookup finds its key), by the place that makes it (round 3 of the container pass: the unlocked
 * drop-ins are exact only for objects one thread uses). Zomboid/pzopt-dsthreads.out at exit: place, objects made, objects a second
 * thread used, changes from one thread to another, the threads.
 */
public final class Traced {
   private static final ConcurrentHashMap<String, Place> PLACES = new ConcurrentHashMap<>();
   static final String[] KINDS = {"String", "enum", "Integer or Long", "other with its own hashCode", "other by identity", "null"};
   private static final ClassValue<Integer> KIND = new ClassValue<>() {
      @Override
      protected Integer computeValue(Class<?> c) {
         try {
            return c == String.class ? 0 : Enum.class.isAssignableFrom(c) ? 1 : c == Integer.class || c == Long.class ? 2
               : c.getMethod("hashCode").getDeclaringClass() != Object.class ? 3 : 4;
         } catch (NoSuchMethodException e) {
            return 4;
         }
      }
   };
   /** The measured route is on (pzopt.Ds.route). */
   public static volatile boolean route;
   private static final StackWalker WALKER = StackWalker.getInstance();

   private static final class Place {
      final AtomicLong made = new AtomicLong(), shared = new AtomicLong(), changes = new AtomicLong();
      final java.util.concurrent.atomic.LongAdder hits = new java.util.concurrent.atomic.LongAdder(), misses = new java.util.concurrent.atomic.LongAdder(); // TracedHashMap
      final java.util.concurrent.atomic.LongAdder[] route = new java.util.concurrent.atomic.LongAdder[KINDS.length * 2]; // in the measured route: kind of key * 2 + (missed ? 1 : 0)
      final java.util.concurrent.atomic.LongAdder slots = new java.util.concurrent.atomic.LongAdder(); // in the route: entries in the map, summed over its lookups

      Place() {
         java.util.Arrays.setAll(route, i -> new java.util.concurrent.atomic.LongAdder());
      }
      final Set<String> threads = new ConcurrentSkipListSet<>();
   }

   static {
      Runtime.getRuntime().addShutdownHook(new Thread(Traced::write, "pzopt-dsthreads"));
   }

   private final Place place;
   private volatile Thread last;
   private volatile boolean twice;

   Traced(String type) {
      String at = WALKER.walk(s -> s.filter(f -> !f.getClassName().startsWith("pzopt.ds.Traced")).findFirst()
         .map(f -> f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber()).orElse("?"));
      this.place = PLACES.computeIfAbsent(type + "\t" + at, k -> new Place());
      this.place.made.incrementAndGet();
   }

   void asked(Object key, boolean found, int size) {
      (found ? this.place.hits : this.place.misses).increment();
      if (route) {
         this.place.route[(key == null ? 5 : KIND.get(key.getClass())) * 2 + (found ? 0 : 1)].increment();
         this.place.slots.add(size);
      }
   }

   void note() {
      Thread t = Thread.currentThread();
      if (t != this.last) {
         this.change(t);
      }
   }

   private synchronized void change(Thread t) {
      Thread before = this.last;
      this.last = t;
      this.place.threads.add(t.getName().replaceAll("[0-9]+", "#"));
      if (before != null && before != t) {
         this.place.changes.incrementAndGet();
         if (!this.twice) {
            this.twice = true;
            this.place.shared.incrementAndGet();
         }
      }
   }

   private static void write() {
      StringBuilder b = new StringBuilder("type\tmade at\tobjects\tused by a second thread\tchanges of thread\tthreads\thits\tmisses\troute entries a lookup");
      for (String k : KINDS) {
         b.append("\troute ").append(k).append(" hit\troute ").append(k).append(" miss");
      }
      b.append('\n');
      for (Map.Entry<String, Place> e : new TreeMap<>(PLACES).entrySet()) {
         Place p = e.getValue();
         b.append(e.getKey()).append('\t').append(p.made).append('\t').append(p.shared).append('\t').append(p.changes).append('\t').append(p.threads).append('\t').append(p.hits).append('\t').append(p.misses);
         long n = 0;
         for (java.util.concurrent.atomic.LongAdder a : p.route) {
            n += a.sum();
         }
         b.append('\t').append(n == 0 ? 0 : (p.slots.sum() * 10 / n) / 10.0);
         for (java.util.concurrent.atomic.LongAdder a : p.route) {
            b.append('\t').append(a.sum());
         }
         b.append('\n');
      }
      try {
         Files.writeString(new File(System.getProperty("user.home"), "Zomboid/pzopt-dsthreads.out").toPath(), b.toString());
      } catch (Exception ignored) {
      }
   }
}
