/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ /** Two references stored in a row into an old object, the second one to a new object: each needs its card. */
public class Barrier {
    static final class N { N a, b; int k; N(int k) { this.k = k; } }
    static void two(N o, N x, N y) { o.a = x; o.b = y; }
    static void swap(N[] p, int i, N x, N y) { p[i] = x; p[i + 1] = y; }
    static void copy(N[] from, N[] to) { System.arraycopy(from, 0, to, 0, to.length); }
    static Object sink;
    public static void main(String[] args) {
        int n = 20000; N[] old = new N[n]; N[] pairs = new N[2 * n]; N[][] small = new N[n][];
        for (int i = 0; i < n; i++) { old[i] = new N(i); small[i] = new N[6]; }
        for (int i = 0; i < 6; i++) System.gc();
        long bad = 0;
        for (int round = 0; round < 60; round++) {
            for (int i = 0; i < n; i++) {
                N o = old[i]; two(o, old[(i + 7) % n], new N(i + round)); swap(pairs, 2 * i, o, new N(i - round));
                N[] src = new N[6]; src[0] = o; for (int j = 1; j < 6; j++) src[j] = new N(j * i); copy(src, small[i]);
            }
            for (int i = 0; i < 4000; i++) sink = new byte[30000];
            for (int i = 0; i < n; i++) { if (old[i].b.k != i + round || old[i].a.k != (i + 7) % n || pairs[2 * i + 1].k != i - round) bad++; for (int j = 1; j < 6; j++) if (small[i][j].k != j * i) bad++; }
        }
        System.out.println(bad == 0 ? "barrier ok" : "barrier LOST " + bad);
    }
}
