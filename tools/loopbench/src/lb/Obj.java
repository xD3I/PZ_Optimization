package lb;
import java.util.*;
/** Game-like heap object (an IsoObject is far bigger; ~112 bytes here = two cache lines, the hot fields in one). */
public abstract class Obj {
    public int id, x, y, z, v, idx, mark; public float fx, fy, key; public boolean flag; public Obj next;
    long p0, p1, p2, p3, p4;
    public abstract int step(int k);
    public int getV() { return v; }
    public final int type() { return tag; }
    public int tag;
    public static final class O0 extends Obj { public int step(int k) { return v + k; } }
    public static final class O1 extends Obj { public int step(int k) { return v - k; } }
    public static final class O2 extends Obj { public int step(int k) { return v ^ k; } }
    public static final class O3 extends Obj { public int step(int k) { return v * 3 + k; } }
    public static final class O4 extends Obj { public int step(int k) { return (v >> 1) + k; } }
    public static final class O5 extends Obj { public int step(int k) { return v | k; } }
    public static final class O6 extends Obj { public int step(int k) { return (v & k) + 1; } }
    public static final class O7 extends Obj { public int step(int k) { return (v << 1) - k; } }
    public static Obj of(int t) {
        Obj o = switch (t) { case 0 -> new O0(); case 1 -> new O1(); case 2 -> new O2(); case 3 -> new O3(); case 4 -> new O4(); case 5 -> new O5(); case 6 -> new O6(); default -> new O7(); };
        o.tag = t; return o;
    }
    /** source whose toArray() hands out the array itself: ArrayList.addAll(it) refills without allocating. */
    public static final class Src extends AbstractCollection<Obj> { final Obj[] a; public Src(Obj[] a) { this.a = a; } public Object[] toArray() { return a; } public int size() { return a.length; } public Iterator<Obj> iterator() { return Arrays.asList(a).iterator(); } }
    static Obj[] keep;   // the pool stays reachable so the picked objects stay scattered over the heap
    /** n objects picked at random out of a pool of max(4n, 200k), in random order: list order is not heap order. */
    public static Obj[] pick(int n, int types, long seed) {
        Random r = new Random(seed); int pool = Math.max(4 * n, 200_000); keep = new Obj[pool];
        for (int i = 0; i < pool; i++) { Obj o = keep[i] = of(r.nextInt(types)); o.v = r.nextInt(1000); o.flag = r.nextInt(4) == 0; o.x = r.nextInt(256); o.y = r.nextInt(256); o.fx = r.nextFloat() * 256; o.fy = r.nextFloat() * 256; o.key = r.nextFloat(); }
        List<Obj> l = new ArrayList<>(Arrays.asList(keep)); Collections.shuffle(l, r);
        Obj[] a = new Obj[n];
        for (int i = 0; i < n; i++) { a[i] = l.get(i); a[i].id = i; a[i].idx = i; }
        return a;
    }
}
