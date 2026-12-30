/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ import java.util.*;

/**
 * Pause [seconds] [old MB] [dirty cards per pause] [survivors percent] [threads]: the work of a pause in Louisville. An old
 * heap of map chunks (squares with small lists and objects); new chunks replace old ones (survivors), many old objects get
 * a reference to a new object that dies (dirty cards), and garbage fills the rest.
 */
public class Pause {
    static class Vec { float x, y; Vec(float x, float y) { this.x = x; this.y = y; } }
    static class Obj { Square square; Object sprite; Vec offset; ArrayList<Object> children; HashMap<Object, Object> table; Object temp; int a, b, c, d; float e, f, g; boolean h; Obj(Square s) { square = s; } }
    static class Light { float r, g, b; int[] vert = new int[8]; Square s; boolean seen; }
    static class Square {
        Chunk chunk; Square n, w, s, e, u, d; int x, y, z; ArrayList<Obj> objects = new ArrayList<>(4), special; ArrayList<Object> moving = new ArrayList<>(0);
        Light[] light = new Light[4]; long flags; Object temp; Vec color; String name; int[] props;
        Square(Chunk c, int x, int y, int z) { chunk = c; this.x = x; this.y = y; this.z = z; }
    }
    static class Chunk { Square[][] levels = new Square[8][]; HashMap<Integer, Object> data = new HashMap<>(); byte[] bits = new byte[512]; }
    static final Object[] SPRITES = new Object[256];
    static { for (int i = 0; i < SPRITES.length; i++) SPRITES[i] = "sprite" + i; }

    static Chunk make(Random r) {
        Chunk c = new Chunk();
        int levels = 1 + r.nextInt(4);
        for (int z = 0; z < levels; z++) {
            Square[] q = c.levels[z] = new Square[64];
            for (int i = 0; i < 64; i++) {
                Square s = q[i] = new Square(c, i & 7, i >> 3, z);
                int n = 1 + r.nextInt(3);
                for (int k = 0; k < n; k++) { Obj o = new Obj(s); o.sprite = SPRITES[r.nextInt(256)]; if (r.nextInt(3) == 0) o.offset = new Vec(k, i); if (r.nextInt(8) == 0) { o.children = new ArrayList<>(); o.children.add(new Vec(1, 2)); } s.objects.add(o); }
                if (r.nextInt(3) == 0) { s.light[0] = new Light(); s.light[0].s = s; }
                if (i > 0) { s.w = q[i - 1]; q[i - 1].e = s; }
                if (i > 7) { s.n = q[i - 8]; q[i - 8].s = s; }
                if (z > 0) { s.d = c.levels[z - 1][i]; c.levels[z - 1][i].u = s; }
            }
        }
        for (int i = 0; i < 20; i++) c.data.put(i * 7, new Vec(i, i));
        return c;
    }
    static Object sink;
    static volatile boolean stop;

    public static void main(String[] a) throws Exception {
        int seconds = Integer.parseInt(a[0]), mb = Integer.parseInt(a[1]), cards = Integer.parseInt(a[2]), percent = Integer.parseInt(a[3]), threads = a.length > 4 ? Integer.parseInt(a[4]) : 1;
        Random r = new Random(1);
        long u0 = used(); Chunk[] probe = new Chunk[200]; for (int i = 0; i < 200; i++) probe[i] = make(r);
        System.gc(); long u1 = used(); double each = Math.max(20_000, (u1 - u0) / 200.0);
        int n = (int) (mb * 1048576.0 / each); Chunk[][] grid = new Chunk[threads][n / threads];
        for (int t = 0; t < threads; t++) for (int i = 0; i < grid[t].length; i++) grid[t][i] = make(r);
        System.out.printf("chunk %.0f bytes, %d chunks%n", each, n);
        long until = System.nanoTime() + seconds * 1_000_000_000L; Thread[] ts = new Thread[threads];
        long[] made = new long[threads];
        for (int t = 0; t < threads; t++) { int id = t; ts[t] = new Thread(() -> made[id] = run(grid[id], new Random(id), until, cards, percent, each)); ts[t].start(); }
        for (Thread t : ts) t.join();
        long sum = 0; for (long m : made) sum += m;
        System.out.println("ok: " + sum + " chunks made");
    }
    static long used() { return Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(); }

    static long run(Chunk[] grid, Random r, long until, int cards, int percent, double each) {
        long made = 0; int size = 24 << 20; /* bytes for each round, about an eden */
        int fresh = Math.max(1, (int) (size * percent / 100.0 / each)); int garbage = (int) (size * (100 - percent) / 100.0 / 48 / fresh), writes = cards / fresh;
        while (System.nanoTime() < until) {
            grid[r.nextInt(grid.length)] = make(r); made++;
            for (int i = 0; i < writes; i++) {
                Chunk c = grid[r.nextInt(grid.length)]; Square[] q = c.levels[0]; Square s = q[r.nextInt(64)];
                if ((i & 1) == 0) s.temp = new Vec(i, i); else s.objects.get(0).temp = new Vec(i, i);
            }
            Object o = null; for (int i = 0; i < garbage; i++) { Object[] x = new Object[7]; x[0] = o; o = (i & 7) == 0 ? null : x; } sink = o;
        }
        return made;
    }
}
