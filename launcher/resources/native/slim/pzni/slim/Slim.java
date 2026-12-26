package pzni.slim;

import java.lang.reflect.*;
import java.util.*;
import org.graalvm.nativeimage.ImageSingletons;
import org.graalvm.nativeimage.hosted.Feature;

/**
 * Runs inside the image builder, which on a PC with 8 GB has little more memory than it needs. With a profile (--pgo) the builder notes for every machine instruction
 * which source line it came from and keeps that until the image is written: 40 million small objects, 1.3 GB of the 4.4 it needs.
 * Only debug information reads them, and there is none here. So a finished method's list is let go. Nothing of the image depends on
 * it; when the builder looks different inside, this says so and does nothing.
 *
 * And it ends a build that has no memory left: with a full heap the builder would clean up for hours and never finish.
 */
public final class Slim implements Feature {
   private static final ArrayList<Object> NONE = new ArrayList<>(0);
   private Object queue;
   private Method tasks;
   private Field result, lines;
   private volatile boolean over;
   private long methods;

   @Override public String getDescription() { return "Lets go of finished methods' source lines (PZ Optimization launcher)"; }

   @Override public void afterRegistration(AfterRegistrationAccess access) {
      Thread w = new Thread(this::watch, "pzni.watch"); w.setDaemon(true); w.setPriority(Thread.MAX_PRIORITY); w.start();
      try {
         Class<?> made = Class.forName("com.oracle.svm.hosted.RuntimeCompilationCallbacks"), task = Class.forName("com.oracle.svm.hosted.code.CompileQueue$CompileTask");
         tasks = Class.forName("com.oracle.svm.hosted.code.CompileQueue").getMethod("getCompilationTasks");
         result = task.getField("result");
         lines = result.getType().getDeclaredField("sourceMapping");
         lines.setAccessible(true);
         if (lines.getType() != List.class || ImageSingletons.contains(made)) throw new IllegalStateException("not the builder this was written for");
         add(made, Proxy.newProxyInstance(made.getClassLoader(), new Class<?>[] {made}, (p, m, a) -> switch (m.getName()) {
            case "onCompileQueueCreation" -> { queue = a[2]; Thread t = new Thread(this::run, "pzni.slim"); t.setDaemon(true); t.start(); yield null; }
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "toString" -> "pzni.slim";
            default -> null;
         }));
      } catch (Throwable t) { System.out.println("pzni.slim: off, " + t); }
   }

   @SuppressWarnings("unchecked") private static <T> void add(Class<T> k, Object v) { ImageSingletons.add(k, (T) v); }

   private void run() {
      try {
         while (!over) { Thread.sleep(1000); pass(); }
      } catch (Throwable t) { System.out.println("pzni.slim: stopped, " + t); }
   }

   /** Two minutes with more than 85 % of the time spent on cleaning up: it does not get better from there. */
   private void watch() {
      long[] at = new long[25], gc = new long[25];
      for (int i = 0; ; i++) {
         long g = 0;
         for (var b : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) g += Math.max(0, b.getCollectionTime());
         int n = i % at.length;
         long now = System.nanoTime() / 1_000_000;
         if (i >= at.length && g - gc[n] > (now - at[n]) * 85 / 100) { System.out.println("Error: OutOfMemoryError: " + (g - gc[n]) / 1000 + " of the last " + (now - at[n]) / 1000 + " s went into cleaning up a full heap"); System.out.flush(); Runtime.getRuntime().halt(137); }
         at[n] = now; gc[n] = g;
         try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
      }
   }

   private synchronized void pass() throws ReflectiveOperationException {
      for (Object t : (Collection<?>) tasks.invoke(queue)) {
         Object r = result.get(t);                      // there once the method is finished
         if (r != null && lines.get(r) != NONE) { lines.set(r, NONE); methods++; }
      }
   }

   @Override public void afterCompilation(AfterCompilationAccess access) {
      over = true;
      if (queue == null) return;
      try { pass(); System.out.println("pzni.slim: " + methods + " methods"); } catch (Throwable t) { System.out.println("pzni.slim: " + t); }
   }
}
