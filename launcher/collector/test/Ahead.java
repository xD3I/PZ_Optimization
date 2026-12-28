/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ import java.util.*;

/** Fetching ahead in loops over lists: the sums must be the same, and the time for objects that lie all over the heap. */
public class Ahead {
    static class A { int a; long p1, p2, p3, p4, p5, p6, p7, p8, p9, q1, q2; int b; int get() { return a + b; } }
    static class B extends A { int get() { return a - b; } }
    static class C { long q1, q2, q3, q4; A to; int own; }
    static class D extends C { long r1, r2, r3, r4, r5, r6, r7, r8; A more; }
    static int behind(ArrayList<C> l) { int s = 0; for (int i = 0; i < l.size(); i++) { C c = l.get(i); if (c.to != null) { s += c.to.a * 7 + c.own; } } return s; }
    static int mixed(ArrayList<Object> l) { int s = 0; for (int i = 0; i < l.size(); i++) { Object o = l.get(i); if (o instanceof D d) { s += d.more.b; } else if (o instanceof String t) { s += t.length(); } } return s; }
    static int list(ArrayList<A> l) { int s = 0; for (int i = 0; i < l.size(); i++) { A x = l.get(i); s += x.a * 31 + x.b; } return s; }
    static int each(ArrayList<A> l) { int s = 0; for (A x : l) { if (x != null) { s += x.get(); } } return s; }
    static int down(A[] l) { int s = 0; for (int i = l.length - 1; i >= 0; i--) { s = s * 3 + l[i].b; } return s; }
    static int heavy(ArrayList<A> l) { int s = 0; for (int i = 0; i < l.size(); i++) { A x = l.get(i); double d = x.a; for (int k = 0; k < 12; k++) { d = Math.sqrt(d + k); } s += (int) (d * 100) + x.b; } return s; }

    public static void main(String[] args) {
        int n = 400_000; Random r = new Random(7); ArrayList<A> l = new ArrayList<>(); 
        for (int i = 0; i < n; i++) { A x = r.nextInt(4) == 0 ? new B() : new A(); x.a = r.nextInt(1000); x.b = i; l.add(x); }
        System.gc(); System.gc(); /* old now: they stay where they are */ Collections.shuffle(l, r); A[] a = l.toArray(new A[0]); int want = 0, w2 = 0, w3 = 0;
        for (Object o : l.toArray()) { A x = (A) o; want += x.a * 31 + x.b; w2 += x instanceof B ? x.a - x.b : x.a + x.b; }
        for (int i = n - 1; i >= 0; i--) { w3 = w3 * 3 + a[i].b; }
        long[] t = new long[4]; Arrays.fill(t, Long.MAX_VALUE); boolean ok = true; int h = heavy(l);
        for (int k = 0; k < 40; k++) {
            long s = System.nanoTime(); ok &= list(l) == want; t[0] = Math.min(t[0], System.nanoTime() - s);
            s = System.nanoTime(); ok &= each(l) == w2; t[1] = Math.min(t[1], System.nanoTime() - s);
            s = System.nanoTime(); ok &= down(a) == w3; t[2] = Math.min(t[2], System.nanoTime() - s);
            s = System.nanoTime(); ok &= heavy(l) == h; t[3] = Math.min(t[3], System.nanoTime() - s);
        }
        ArrayList<C> cs = new ArrayList<>(); ArrayList<Object> ms = new ArrayList<>(); int w4 = 0, w5 = 0;
        for (int i = 0; i < n; i++) { C c = i % 5 == 0 ? new D() : new C(); c.own = i; if (i % 11 != 0) { c.to = a[i]; } if (c instanceof D d) { d.more = a[n - 1 - i]; } cs.add(c); }
        System.gc(); System.gc(); Collections.shuffle(cs, r);
        for (Object o : cs.toArray()) { C c = (C) o; if (c.to != null) { w4 += c.to.a * 7 + c.own; } }
        for (int i = 0; i < n; i++) { Object o = i % 7 == 0 ? "x" + i : i % 13 == 0 ? null : i % 3 == 0 ? new Object() : cs.get(i); ms.add(o); if (o instanceof D d) { w5 += d.more.b; } else if (o instanceof String q) { w5 += q.length(); } }
        long t4 = Long.MAX_VALUE, t5 = Long.MAX_VALUE;
        for (int k = 0; k < 40; k++) {
            long z = System.nanoTime(); ok &= behind(cs) == w4; t4 = Math.min(t4, System.nanoTime() - z);
            z = System.nanoTime(); ok &= mixed(ms) == w5; t5 = Math.min(t5, System.nanoTime() - z);
        }
        System.out.printf("behind a field %.2f, mixed classes %.2f%n", t4 / (double) n, t5 / (double) n);
        ArrayList<A> few = new ArrayList<>(); ok &= list(few) == 0 && each(few) == 0; few.add(null); ok &= each(few) == 0;
        for (int k = 1; k < 20; k++) { few.add(a[k]); int s = 0; for (int i = 1; i <= k; i++) { A x = a[i]; s += x instanceof B ? x.a - x.b : x.a + x.b; } ok &= each(few) == s; }
        System.out.printf("ns for an object: list %.2f, for-each + call %.2f, downwards %.2f, with work %.2f%nok: %b%n", t[0] / (double) n, t[1] / (double) n, t[2] / (double) n, t[3] / (double) n, ok);
        if (!ok) { System.exit(1); }
    }
}
