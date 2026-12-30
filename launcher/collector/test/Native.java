/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ /** Native <MB> <times>: a native block taken, written and given back in a thread, as a graphics driver does; time and page faults of each round. */
public class Native {
    public static void main(String[] a) throws Exception {
        long size = Long.parseLong(a[0]) << 20; int times = Integer.parseInt(a[1]);
        Thread t = new Thread(() -> {
            java.lang.reflect.Field f; sun.misc.Unsafe u;
            try { f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true); u = (sun.misc.Unsafe) f.get(null); } catch (Exception e) { throw new RuntimeException(e); }
            for (int i = 0; i < times; i++) { long b = faults(), n = System.nanoTime(); long p = u.allocateMemory(size); u.setMemory(p, size, (byte) 1); u.freeMemory(p); System.out.printf("round %d: %.2f ms, %d faults%n", i, (System.nanoTime() - n) / 1e6, faults() - b); }
        });
        t.start(); t.join();
    }
    static long faults() { try { return Long.parseLong(java.nio.file.Files.readString(java.nio.file.Path.of("/proc/self/stat")).replaceAll("^.*\\) ", "").split(" ")[7]); } catch (Exception e) { return -1; } }
}
