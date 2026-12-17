import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.locks.ReentrantLock;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWCursorPosCallback;

/**
 * Offline micro-benchmark of the vid-client pass (2026-12-11), no window and no display (GLFW's null platform):
 * <ul>
 * <li>motion: one mouse-motion event as GLFW delivers it, native code -> LWJGL callback -> the game's
 * org.lwjglx.input.Mouse.addMoveEvent. The callback's own native function pointer is called through a FFM downcall, so every
 * event pays the real native-to-Java upcall; the downcall's own cost is measured on an empty native function and printed.</li>
 * <li>rng: zombie.core.random.Rand draws against the same generator without its lock and against java.util's.</li>
 * </ul>
 * Run on the game's JRE with the game jar on the class path: java -cp build/vid-probe:projectzomboid.jar ClientPassProbe [motion|rng]
 */
public final class ClientPassProbe {
   static volatile double sinkD;
   static volatile int sinkI;

   interface Body {
      void run(int n) throws Throwable;
   }

   /** Best and median ns per operation over many rounds of n operations, after warm-up. */
   static void bench(String name, int n, int rounds, Body b) throws Throwable {
      for (int i = 0; i < rounds; i++) {
         b.run(n);
      }
      double[] t = new double[rounds];
      for (int i = 0; i < rounds; i++) {
         long t0 = System.nanoTime();
         b.run(n);
         t[i] = (System.nanoTime() - t0) / (double) n;
      }
      Arrays.sort(t);
      System.out.printf("%-58s best %8.1f  median %8.1f  p95 %8.1f ns/op  (%d x %d)%n", name, t[0], t[rounds / 2], t[(int) (rounds * 0.95)], rounds, n);
   }

   static void motion() throws Throwable {
      GLFW.glfwInitHint(GLFW.GLFW_PLATFORM, GLFW.GLFW_PLATFORM_NULL);
      System.out.println("glfwInit(null platform)=" + GLFW.glfwInit() + " " + GLFW.glfwGetVersionString());
      Linker l = Linker.nativeLinker();
      MethodHandle base = l.downcallHandle(l.defaultLookup().find("abs").orElseThrow(), FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
      FunctionDescriptor fd = FunctionDescriptor.ofVoid(ValueLayout.JAVA_LONG, ValueLayout.JAVA_DOUBLE, ValueLayout.JAVA_DOUBLE);
      GLFWCursorPosCallback full = GLFWCursorPosCallback.create((w, x, y) -> org.lwjglx.input.Mouse.addMoveEvent(x, y));
      GLFWCursorPosCallback empty = GLFWCursorPosCallback.create((w, x, y) -> sinkD = x);
      MethodHandle hFull = l.downcallHandle(MemorySegment.ofAddress(full.address()), fd);
      MethodHandle hEmpty = l.downcallHandle(MemorySegment.ofAddress(empty.address()), fd);
      final int n = 20_000;
      bench("downcall alone (libc abs)", n, 200, k -> { int s = 0; for (int i = 0; i < k; i++) s += (int) base.invokeExact(i); sinkI = s; });
      bench("glfwGetTime (one JNI query)", n, 200, k -> { double s = 0; for (int i = 0; i < k; i++) s += GLFW.glfwGetTime(); sinkD = s; });
      bench("handler alone (Mouse.addMoveEvent from Java)", n, 200, k -> { for (int i = 0; i < k; i++) org.lwjglx.input.Mouse.addMoveEvent(i & 4095, i & 2047); });
      bench("event: native -> upcall -> empty lambda", n, 200, k -> { for (int i = 0; i < k; i++) hEmpty.invokeExact(0L, (double) (i & 4095), (double) (i & 2047)); });
      bench("event: native -> upcall -> Mouse.addMoveEvent", n, 200, k -> { for (int i = 0; i < k; i++) hFull.invokeExact(0L, (double) (i & 4095), (double) (i & 2047)); });
      // as the game meets them: a handful of events a frame, caches cold from the frame between (4 ms of other work)
      byte[] junk = new byte[16 << 20];
      for (int per : new int[] {1, 8, 33, 50, 133}) {
         int rounds = 400;
         double[] t = new double[rounds];
         for (int r = -100; r < rounds; r++) {
            int s = 0;
            for (int j = 0; j < junk.length; j += 64) {
               s += junk[j]++;
            }
            sinkI = s;
            long t0 = System.nanoTime();
            for (int i = 0; i < per; i++) {
               hFull.invokeExact(0L, (double) i, (double) i);
            }
            long d = System.nanoTime() - t0;
            if (r >= 0) {
               t[r] = d / 1000.0;
            }
         }
         Arrays.sort(t);
         System.out.printf("burst of %3d events after a 16 MB cache sweep: median %7.2f us, p99 %7.2f us  (%d bursts)%n", per, t[rounds / 2], t[(int) (rounds * 0.99)], rounds);
      }
   }

   static void rng() throws Throwable {
      final int n = 200_000;
      Random ca = new org.uncommons.maths.random.CellularAutomatonRNG();
      ReentrantLock fair = new ReentrantLock(true);
      java.util.SplittableRandom sr = new java.util.SplittableRandom(1);
      bench("Rand.Next(int) (game)", n, 100, k -> { int s = 0; for (int i = 0; i < k; i++) s += zombie.core.random.Rand.Next(100); sinkI = s; });
      bench("Rand.Next(float, float) (game)", n, 100, k -> { float s = 0; for (int i = 0; i < k; i++) s += zombie.core.random.Rand.Next(0.0F, 1.0F); sinkD = s; });
      bench("CellularAutomatonRNG.nextInt(100)", n, 100, k -> { int s = 0; for (int i = 0; i < k; i++) s += ca.nextInt(100); sinkI = s; });
      bench("fair ReentrantLock lock + unlock, uncontended", n, 100, k -> { for (int i = 0; i < k; i++) { fair.lock(); fair.unlock(); } });
      bench("SplittableRandom.nextInt(100)", n, 100, k -> { int s = 0; for (int i = 0; i < k; i++) s += sr.nextInt(100); sinkI = s; });
   }

   public static void main(String[] a) throws Throwable {
      System.out.println(System.getProperty("java.vendor") + " " + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors() + " CPUs");
      if (a.length == 0 || a[0].equals("motion")) {
         motion();
      }
      if (a.length == 0 || a[0].equals("rng")) {
         rng();
      }
   }
}
