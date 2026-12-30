/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ import java.lang.ref.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.graalvm.nativeimage.PinnedObject;

/** Torture [seconds] [threads] [live MB]: graphs with known contents, changed and checked while garbage is made. */
public class Torture {
    static final AtomicLong checks = new AtomicLong(), allocs = new AtomicLong(), cleared = new AtomicLong(), queued = new AtomicLong();
    static volatile boolean stop;
    static volatile Throwable failure;
    static Object[] global = new Object[200_000]; // a large array in the old generation with young entries

    static final class Node {
        Node left, right; int key; long sum; byte[] pay; Object extra;
        Node(int key) { this.key = key; pay = new byte[key & 63]; Arrays.fill(pay, (byte) key); }
        void check() {
            if (pay.length != (key & 63)) throw new Error("payload length of " + key);
            for (byte b : pay) if (b != (byte) key) throw new Error("payload of " + key);
        }
    }
    static Node tree(int key, int depth) {
        Node n = new Node(key);
        if (depth > 0) { n.left = tree(key * 2, depth - 1); n.right = tree(key * 2 + 1, depth - 1); }
        return n;
    }
    static int count(Node n, int key) {
        if (n.key != key) throw new Error("key " + n.key + " not " + key);
        n.check();
        return n.left == null ? 1 : 1 + count(n.left, key * 2) + count(n.right, key * 2 + 1);
    }

    static void run(int id, int live, long until) throws Exception {
        Random r = new Random(id);
        Object[] mine = new Object[live];
        int[] hash = new int[live];
        HashMap<Integer, long[]> map = new HashMap<>();
        IdentityHashMap<Object, Integer> ident = new IdentityHashMap<>();
        ReferenceQueue<Object> q = new ReferenceQueue<>();
        ArrayList<Reference<Object>> weak = new ArrayList<>();
        ArrayList<Object> strong = new ArrayList<>();
        ArrayList<Object[]> mids = new ArrayList<>(); // 1 to 13 KB, with references: they go to the rest of a hole (FrameHoleFit)
        long n = 0;
        while (!stop && System.nanoTime() < until) {
            n++;
            int i = r.nextInt(live);
            switch (r.nextInt(12)) {
                case 0, 1, 2 -> { if (mine[i] != null) { if (count((Node) mine[i], i + 1) != 63) throw new Error("count"); if (hash[i] != 0 && hash[i] != System.identityHashCode(mine[i])) throw new Error("hash"); checks.incrementAndGet(); }
                    mine[i] = tree(i + 1, 5); hash[i] = r.nextInt(3) == 0 ? System.identityHashCode(mine[i]) : 0; }
                case 3 -> { int k = r.nextInt(20000); long[] v = map.get(k); if (v != null) for (long x : v) if (x != k) throw new Error("map " + k);
                    v = new long[r.nextInt(300)]; Arrays.fill(v, k); map.put(k, v); }
                case 4 -> { int g = r.nextInt(global.length / 64) * 64 + id; Object o = global[g]; if (o != null) { int[] a = (int[]) o; for (int j = 0; j < a.length; j++) if (a[j] != g + j) throw new Error("global " + g); checks.incrementAndGet(); }
                    int[] a = new int[r.nextInt(8) == 0 ? 500 + r.nextInt(4000) : r.nextInt(100)]; for (int j = 0; j < a.length; j++) a[j] = g + j; global[g] = a; }
                case 5 -> { if (r.nextInt(50) == 0) { Object[] big = new Object[20_000 + r.nextInt(60_000)]; for (int j = 0; j < big.length; j += 7) big[j] = Integer.valueOf(j + 100_000); mine[i] = null; Object[] b2 = big.clone(); garbage(r); for (int j = 0; j < big.length; j += 7) if ((Integer) b2[j] != j + 100_000) throw new Error("big " + j); checks.incrementAndGet(); } }
                case 6 -> { Object o = new Node(n > 0 ? (int) n : 1); if (r.nextInt(3) == 0) weak.add(new SoftReference<>(o)); else weak.add(new WeakReference<>(o, q)); if (r.nextBoolean()) strong.add(o); else strong.add(null);
                    if (weak.size() > 2000) { for (int j = 0; j < weak.size(); j++) { Object w = weak.get(j).get(), s = strong.get(j); if (s != null && w != s) throw new Error("weak lost a strong object"); if (w != null) ((Node) w).check(); else cleared.incrementAndGet(); } weak.clear(); strong.clear(); while (q.poll() != null) queued.incrementAndGet(); } }
                case 7 -> { byte[] b = new byte[64 + r.nextInt(3000)]; try (PinnedObject p = PinnedObject.create(b)) { long at = p.addressOfObject().rawValue(); for (int j = 0; j < b.length; j++) b[j] = (byte) (j * id); garbage(r); if (p.addressOfObject().rawValue() != at) throw new Error("pinned object moved"); for (int j = 0; j < b.length; j++) if (b[j] != (byte) (j * id)) throw new Error("pinned contents"); } }
                case 8 -> { Object o = r.nextInt(6) == 0 ? new Object[260 + r.nextInt(3000)] : new Object(); if (o instanceof Object[] m) { for (int j = 0; j < m.length; j += 5) m[j] = Integer.valueOf(j + 200_000); mids.add(m); if (mids.size() > 600) mids.set(r.nextInt(600), mids.remove(600)); Object[] c = mids.get(r.nextInt(mids.size())); for (int j = 0; j < c.length; j += 5) if ((Integer) c[j] != j + 200_000) throw new Error("mid " + j); int y = r.nextInt(c.length) / 5 * 5; c[y] = Integer.valueOf(y + 200_000); } ident.put(o, System.identityHashCode(o)); if (ident.size() > 5000) { for (Map.Entry<Object, Integer> e : ident.entrySet()) if (System.identityHashCode(e.getKey()) != e.getValue()) throw new Error("identity"); for (Object k : new ArrayList<>(ident.keySet())) if (ident.get(k) == null) throw new Error("identity map"); ident.clear(); checks.incrementAndGet(); } }
                default -> garbage(r);
            }
        }
        for (int i = 0; i < live; i++) if (mine[i] != null && count((Node) mine[i], i + 1) != 63) throw new Error("last");
        allocs.addAndGet(n);
    }
    static Object sink;
    static void garbage(Random r) { Object o = null; for (int j = 0; j < 200; j++) { Object[] a = new Object[r.nextInt(40)]; if (a.length > 0) a[0] = o; o = a; } sink = o; }

    public static void main(String[] a) throws Exception {
        int seconds = a.length > 0 ? Integer.parseInt(a[0]) : 10, threads = a.length > 1 ? Integer.parseInt(a[1]) : 6, mb = a.length > 2 ? Integer.parseInt(a[2]) : 200;
        int live = mb * 1024 / 6 / threads;
        long until = System.nanoTime() + seconds * 1_000_000_000L;
        Thread[] t = new Thread[threads];
        for (int i = 0; i < threads; i++) { int id = i + 1; t[i] = new Thread(() -> { try { run(id, live, until); } catch (Throwable e) { failure = e; stop = true; } }); t[i].start(); }
        long worst = 0, last = System.nanoTime();
        zombie.core.SpriteRenderer frames = new zombie.core.SpriteRenderer();
        /* the drawing thread shows up after the game thread's first pictures: FrameCores must move it later */
        Thread draw = new Thread(() -> { try { Thread.sleep(1500); while (System.nanoTime() < until && !stop) { frames.acquireStateForRendering(); Thread.sleep(2); } } catch (InterruptedException e) { } }); draw.start();
        zombie.iso.IsoWorld world = new zombie.iso.IsoWorld(); /* 3 s of loading, 3 s of pictures and so on */
        boolean draws = false; long phase = System.nanoTime() + 3_000_000_000L;
        while (System.nanoTime() < until && !stop) { Thread.sleep(1); if (System.nanoTime() > phase) { phase = System.nanoTime() + 3_000_000_000L; draws = !draws; if (!draws) world.init(); } if (draws) world.render(); frames.pushFrameDown(); long now = System.nanoTime(); worst = Math.max(worst, now - last); last = now; }
        for (Thread x : t) x.join();
        if (failure != null) { failure.printStackTrace(); System.exit(1); }
        System.out.printf("ok: %d checks, %d steps, %d weak cleared, %d queued, worst gap %.2f ms, %d frames%n", checks.get(), allocs.get(), cleared.get(), queued.get(), worst / 1e6, frames.frames);
    }
}
