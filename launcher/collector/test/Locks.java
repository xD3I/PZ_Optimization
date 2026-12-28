/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ import java.util.concurrent.atomic.*;
/** Threads that take one monitor for a short time: the time that each round takes. Locks <threads> <rounds> <work inside> <work outside> */
public class Locks {
    static final Object lock = new Object(); static long sum; static volatile double sink;
    static double work(int n, double x) { for (int i = 0; i < n; i++) x = x * 1.0000001 + 1; return x; }
    public static void main(String[] a) throws Exception {
        int t = Integer.parseInt(a[0]), n = Integer.parseInt(a[1]), in = Integer.parseInt(a[2]), out = Integer.parseInt(a[3]);
        for (int k = 0; k < 3; k++) {
            Thread[] ts = new Thread[t]; long s = System.nanoTime(); AtomicLong worst = new AtomicLong(); sum = 0;
            for (int i = 0; i < t; i++) { ts[i] = new Thread(() -> { double x = 1; long w = 0; for (int j = 0; j < n; j++) { long b = System.nanoTime(); synchronized (lock) { w = Math.max(w, System.nanoTime() - b); x = work(in, x); sum++; } x = work(out, x); } sink = x; long v = w; worst.accumulateAndGet(v, Math::max); }); ts[i].start(); }
            for (Thread x : ts) x.join();
            long e = System.nanoTime() - s; System.out.printf("%d threads: %d ns a round, longest wait %d us, %s%n", t, e / n, worst.get() / 1000, sum == (long) t * n ? "count right" : "COUNT WRONG");
        }
    }
}
