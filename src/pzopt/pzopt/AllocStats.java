package pzopt;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryUsage;
import java.util.HashMap;
import java.util.Map;

/**
 * The allocation census of the mc-alloc pass (2026-12-05, {@code devAllocCensus}): exact bytes, not samples.
 * <ul>
 * <li>Two columns at the end of every pzopt-gtab.out row ({@code al_gt al_all}): the bytes the game thread allocated in the
 * frame that just ended, and the bytes every thread of the process allocated in it (the JVM's own per-thread counters), so
 * a within-run alternation of an allocation key reads its saving as a paired difference of bytes a frame.</li>
 * <li>pzopt-alloc.out, one row a second from its own daemon thread: the bytes allocated since the last row per thread
 * (names folded into groups by {@code harness/allocsum.py}), the collectors' counts and times, and the heap pools.</li>
 * </ul>
 * Needs pzopt-gtab.out's rows ({@code devGtAlternate} with a key, or {@code devFrameSections}).
 */
public final class AllocStats {
   private AllocStats() {
   }

   public static final boolean ON = Config.DEV_ALLOC_CENSUS;
   public static final String HEADER = ON ? " al_gt al_all" : "";
   private static final com.sun.management.ThreadMXBean TM = ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean t ? t : null;
   private static long lastGt = -1L, lastAll;
   private static boolean started;

   /** Game thread, once a frame (GtAb.frame): the two columns of the frame that just ended. */
   static void append(StringBuilder log) {
      if (!ON) {
         return;
      }
      if (TM == null) {
         log.append(" 0 0");
         return;
      }
      long gt = TM.getCurrentThreadAllocatedBytes();
      long all = TM.getTotalThreadAllocatedBytes();
      if (lastGt < 0L) {
         lastGt = gt;
         lastAll = all;
      }
      log.append(' ').append(gt - lastGt).append(' ').append(all - lastAll);
      lastGt = gt;
      lastAll = all;
      if (!started) {
         started = true;
         Thread t = new Thread(AllocStats::run, "pzopt-alloc-census");
         t.setDaemon(true);
         t.setPriority(Thread.MIN_PRIORITY);
         t.start();
      }
   }

   private static void run() {
      Map<Long, String> names = new HashMap<>();
      Map<Long, Long> last = new HashMap<>();
      StringBuilder sb = new StringBuilder(4096);
      try (java.io.Writer out = new java.io.BufferedWriter(new java.io.FileWriter(new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir(), "pzopt-alloc.out")))) {
         out.write("# epoch_ms total_bytes | gc name=count/ms ... | pool name=usedKB/committedKB ... | thread name=bytes since the last row (threads over 16 KB) ...\n");
         long lastTotal = TM.getTotalThreadAllocatedBytes();
         while (true) {
            Thread.sleep(1000L);
            long now = System.currentTimeMillis();
            long total = TM.getTotalThreadAllocatedBytes();
            sb.setLength(0);
            sb.append(now).append(' ').append(total - lastTotal).append(" |");
            lastTotal = total;
            for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
               sb.append(' ').append(b.getName().replace(' ', '_')).append('=').append(b.getCollectionCount()).append('/').append(b.getCollectionTime());
            }
            sb.append(" |");
            for (MemoryPoolMXBean p : ManagementFactory.getMemoryPoolMXBeans()) {
               if (p.getType() != java.lang.management.MemoryType.HEAP) {
                  continue;
               }
               MemoryUsage u = p.getUsage();
               sb.append(' ').append(p.getName().replace(' ', '_')).append('=').append(u.getUsed() >> 10).append('/').append(u.getCommitted() >> 10);
            }
            sb.append(" |");
            long[] ids = TM.getAllThreadIds();
            long[] bytes = TM.getThreadAllocatedBytes(ids);
            for (int i = 0; i < ids.length; i++) {
               if (bytes[i] < 0L) {
                  continue;
               }
               Long id = ids[i];
               Long prev = last.put(id, bytes[i]);
               long d = bytes[i] - (prev == null ? 0L : prev);
               if (prev == null || d < 16384L) {
                  continue;
               }
               String n = names.get(id);
               if (n == null) {
                  java.lang.management.ThreadInfo ti = TM.getThreadInfo(ids[i]);
                  n = ti == null ? "?" : ti.getThreadName().replace(' ', '_').replace('=', '_');
                  names.put(id, n);
               }
               sb.append(' ').append(n).append('=').append(d);
            }
            sb.append('\n');
            out.write(sb.toString());
            out.flush();
         }
      } catch (InterruptedException e) {
         // the game is leaving
      } catch (Throwable t) {
         Log.warn("alloc census: " + t);
      }
   }
}
