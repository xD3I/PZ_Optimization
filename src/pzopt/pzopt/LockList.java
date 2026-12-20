package pzopt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * devFiberLocks (2026-12-19): reads the calling thread's own lock list in the JVM (JavaThread's LockStack, eight entries) at the start
 * of every game loop turn, where the thread holds nothing and the list must be empty. A released lock that stays on it is what froze the
 * game on 2026-12-19: {@link StepFiber} paused the step under the loop's lock. Where the list lies is found by looking for two locks just
 * taken, so no offset of a certain Java is built in. Development only; without the list found it does nothing.
 */
final class LockList {
   private LockList() {
   }

   private static MethodHandle getLong, getInt;
   private static long thread, base = -1L, top;
   private static Thread owner;
   private static boolean tried;
   static long checks, bad;
   static int worst;
   /** Turns that found the loop's lock a monitor (off the list: a pause is harmless) or light / free (on the list while held); changes between the two. */
   private static long monitor, light, changes;
   private static int last = -1;

   private static long addr(Object o) throws Throwable {
      Object[] h = {o};
      return wide ? (long)getLong.invokeExact((Object)h, arrayBase) : (int)getInt.invokeExact((Object)h, arrayBase) & 0xFFFFFFFFL;
   }

   private static long arrayBase;
   private static boolean wide; // 64-bit references (ZGC: the address shifted up, colour bits below), else 32 bits, shifted down by 3 or not

   /** {@code p} and {@code q}, two entries of the list (plain addresses), are the objects whose references read {@code x} and {@code y}. */
   private static boolean same(long p, long q, long x, long y) {
      if (p == 0L || p == q) {
         return false;
      }
      if (!wide) {
         return p == x && q == y || p == x << 3 && q == y << 3;
      }
      for (int k = 0; k <= 20; k++) {
         if (p == x >>> k && q == y >>> k) {
            return true;
         }
      }
      return false;
   }

   private static void find() throws Throwable {
      Class<?> uc = Class.forName("jdk.internal.misc.Unsafe");
      Object u = uc.getMethod("getUnsafe").invoke(null);
      MethodHandles.Lookup l = MethodHandles.lookup();
      getLong = l.findVirtual(uc, "getLong", MethodType.methodType(long.class, Object.class, long.class)).bindTo(u);
      getInt = l.findVirtual(uc, "getInt", MethodType.methodType(int.class, Object.class, long.class)).bindTo(u);
      arrayBase = ((Number)uc.getMethod("arrayBaseOffset", Class.class).invoke(u, Object[].class)).longValue();
      wide = ((Number)uc.getMethod("arrayIndexScale", Class.class).invoke(u, Object[].class)).intValue() == 8;
      long eetop = (long)uc.getMethod("objectFieldOffset", Class.class, String.class).invoke(u, Thread.class, "eetop");
      owner = Thread.currentThread();
      thread = (long)getLong.invokeExact((Object)owner, eetop);
      Object a = new Object(), b = new Object();
      for (int i = 0; i < 20 && base < 0L; i++) {
         synchronized (a) {
            synchronized (b) {
               long x = addr(a), y = addr(b);
               for (long o = 0L; o < 6000L && base < 0L; o += 8L) {
                  long p = (long)getLong.invokeExact((Object)null, thread + o), q = (long)getLong.invokeExact((Object)null, thread + o + 8L);
                  if (same(p, q, x, y)) {
                     for (long t = o - 4L; t > o - 64L; t -= 4L) {
                        int v = (int)getInt.invokeExact((Object)null, thread + t);
                        if (v >= o + 16L && v <= o + 64L && (v - o) % 8L == 0L) { // the byte offset past the last entry
                           top = t;
                           base = v - 16L; // two locks of ours, the list's start when nothing else is held
                           break;
                        }
                     }
                  }
               }
            }
         }
      }
   }

   /** MainThread's loop, before a turn: nothing is locked. */
   static void check() {
      if (!tried) {
         tried = true;
         try {
            find();
         } catch (Throwable t) {
            base = -1L;
            Log.warn("lock list: " + t);
         }
         Log.info("lock list: " + (base < 0L ? "not found, no check" : "found at JavaThread+" + base + ", Java " + Runtime.version()));
      }
      if (base < 0L || Thread.currentThread() != owner) {
         return;
      }
      try {
         int n = (int)((int)getInt.invokeExact((Object)null, thread + top) - base) / 8;
         checks++;
         int state = (int)((long)getLong.invokeExact(zombie.MainThread.m_contextLock, 0L) & 3L) == 2 ? 2 : 1;
         if (state == 2) {
            monitor++;
         } else {
            light++;
         }
         if (last >= 0 && last != state && changes++ < 20L) {
            Log.info("lock list: the loop's lock went " + (state == 2 ? "light -> monitor" : "monitor -> light") + " at turn " + checks + ", steps=" + StepFiber.steps);
         }
         last = state;
         if (n != 0) {
            bad++;
            if (n > worst) {
               worst = n;
               Log.warn("lock list: " + n + " of 8 entries are left with nothing locked, frame " + checks);
            }
         }
         if (checks % 2000L == 0L) {
            Log.info("lock list: turns=" + checks + " with leftovers=" + bad + " now=" + n + " worst=" + worst + " | loop lock: monitor=" + monitor + " light=" + light + " changes=" + changes + " | steps=" + StepFiber.steps + " parts=" + StepFiber.parts);
         }
      } catch (Throwable t) {
         base = -1L;
      }
   }
}
