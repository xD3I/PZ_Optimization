package lb;
import java.util.*; import java.util.concurrent.*; import java.util.regex.*;
import org.openjdk.jmh.annotations.*;
/** The remaining ideas: search layouts, guards in front of a scan, pools against allocation, parallel fan-out with real work, exceptions, regex, copies while iterating. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Extra {
    @Param({"100", "1000", "10000"}) public int n;
    int[] sorted, eyt; int[] iq = new int[1024]; int k, fr; ArrayList<Obj> al, miss, empty = new ArrayList<>(); long bloom; Obj[] a; ArrayList<Obj> work = new ArrayList<>(); ArrayDeque<float[]> pool = new ArrayDeque<>(); ArrayList<float[]> lpool = new ArrayList<>(); ConcurrentLinkedQueue<float[]> cpool = new ConcurrentLinkedQueue<>(); float[][] held; int memoFrame = -1, memo; HashMap<Integer, Obj> hm = new HashMap<>(), hm2 = new HashMap<>(); String path = "media/textures/Item_Axe.png"; static final Pattern SL = Pattern.compile("[/\\\\]"); double[] out; Object lock = new Object(); CopyOnWriteArrayList<Obj> cow; boolean[] z; long[] bits; static final RuntimeException PRE = new RuntimeException(null, null, false, false) {};
    @Setup public void setup() {
        Obj[] t = Obj.pick(2 * n, 1, 4); a = Arrays.copyOf(t, n); al = new ArrayList<>(Arrays.asList(a)); miss = new ArrayList<>(Arrays.asList(t).subList(n, 2 * n)); Random r = new Random(6); sorted = new int[n]; for (int i = 0; i < n; i++) { sorted[i] = i * 3; bloom |= 1L << (a[i].id * 0x9E3779B9 >>> 26); } eyt = new int[n + 1]; ey(0, 1); for (int i = 0; i < 1024; i++) iq[i] = r.nextInt(3 * n); held = new float[n][]; for (int i = 0; i < n; i++) { pool.push(new float[3]); lpool.add(new float[3]); cpool.add(new float[3]); hm.put(i, a[i]); } out = new double[n]; z = new boolean[n]; bits = new long[(n + 63) >> 6]; for (int i = 0; i < n; i++) if (z[i] = r.nextInt(50) == 0) bits[i >> 6] |= 1L << i;
    }
    Object[] untyped;
    /** why ArrayList is slower than a typed array: is it the checkcast of every get()? */
    @Benchmark @Same("cc") public int cast_typedArray() { int s = 0; for (Obj o : a) s += o.v; return s; }
    @Benchmark @Same("cc") public int cast_objectArrayChecked() { if (untyped == null) untyped = al.toArray(); int s = 0; for (Object o : untyped) s += ((Obj) o).v; return s; }
    @Benchmark @Same("cc") public int cast_arrayList() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) s += al.get(i).v; return s; }
    int ey(int i, int j) { if (j <= n) { i = ey(i, 2 * j); eyt[j] = sorted[i++]; i = ey(i, 2 * j + 1); } return i; }
    int nx() { return k = (k + 1) & 1023; } public void reset() { k = 0; }
    @Benchmark @Same("b") public boolean search_binarySearch() { return Arrays.binarySearch(sorted, iq[nx()]) >= 0; }
    @Benchmark @Same("b") public boolean search_branchless() { int v = iq[nx()], b = 0, l = n; int[] s = sorted; while (l > 1) { int h = l >>> 1; b = s[b + h] <= v ? b + h : b; l -= h; } return s[b] == v; }
    @Benchmark @Same("b") public boolean search_eytzinger() { int v = iq[nx()], j = 1; int[] s = eyt; while (j < s.length) { int x = s[j]; if (x == v) return true; j = 2 * j + (x < v ? 1 : 0); } return false; }
    @Benchmark @Same("e") public int emptyList_foreach() { int s = 0; for (Obj o : empty) s += o.v; return s; }
    @Benchmark @Same("e") public int emptyList_index() { int s = 0; for (int i = 0, m = empty.size(); i < m; i++) s += empty.get(i).v; return s; }
    @Benchmark public int pool_newArrays() { float[][] h = held; for (int i = 0; i < n; i++) (h[i] = new float[3])[0] = i; return h.length; }
    @Benchmark public int pool_arrayDeque() { float[][] h = held; for (int i = 0; i < n; i++) (h[i] = pool.pop())[0] = i; for (int i = 0; i < n; i++) pool.push(h[i]); return h.length; }
    @Benchmark public int pool_arrayList() { float[][] h = held; ArrayList<float[]> p = lpool; for (int i = 0; i < n; i++) (h[i] = p.remove(p.size() - 1))[0] = i; for (int i = 0; i < n; i++) p.add(h[i]); return h.length; }
    @Benchmark public int pool_concurrentQueue() { float[][] h = held; for (int i = 0; i < n; i++) (h[i] = cpool.poll())[0] = i; for (int i = 0; i < n; i++) cpool.add(h[i]); return h.length; }
    static double heavy(Obj o) { double d = o.fx; for (int i = 0; i < 20; i++) d = Math.sin(d) + o.fy; return d; }
    @Benchmark public double par_sequential() { double[] t = out; for (int i = 0; i < t.length; i++) t[i] = heavy(a[i]); return t[1]; }
    @Benchmark public double par_parallelStream() { double[] t = out; java.util.stream.IntStream.range(0, n).parallel().forEach(i -> t[i] = heavy(a[i])); return t[1]; }
    @Benchmark public int memo_recompute() { int s = 0; for (int j = 0; j < 16; j++) { int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).flag) c++; s += c; } return s; }
    @Benchmark public int memo_perFrameStamp() { fr++; int s = 0; for (int j = 0; j < 16; j++) { if (memoFrame != fr) { int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).flag) c++; memo = c; memoFrame = fr; } s += memo; } return s; }
    @Benchmark @Same("y") public int sync_perElement() { int s = 0; for (int i = 0; i < a.length; i++) synchronized (lock) { s += a[i].v; } return s; }
    @Benchmark @Same("y") public int sync_wholeLoop() { int s = 0; synchronized (lock) { for (int i = 0; i < a.length; i++) s += a[i].v; } return s; }
    @Benchmark @Same("z") public int sparse_booleanScan() { int s = 0; boolean[] f = z; for (int i = 0; i < f.length; i++) if (f[i]) s += i; return s; }
    @Benchmark @Same("z") public int sparse_bitScan() { int s = 0; long[] w = bits; for (int i = 0; i < w.length; i++) for (long b = w[i]; b != 0; b &= b - 1) s += (i << 6) + Long.numberOfTrailingZeros(b); return s; }
    @Benchmark @Same("z") public int sparse_bitSetStyleNext() { int s = 0; BitSet b = BitSet.valueOf(bits); for (int i = b.nextSetBit(0); i >= 0; i = b.nextSetBit(i + 1)) s += i; return s; }
    @Benchmark @Same("r") public int path_splitRegex() { return path.split("[/\\\\]")[2].length(); }
    @Benchmark @Same("r") public int path_precompiled() { return SL.split(path)[2].length(); }
    @Benchmark @Same("r") public int path_lastIndexOf() { return path.substring(path.lastIndexOf('/') + 1).length(); }
    @Benchmark public int hm_countByMergeBoxed() { HashMap<Integer, Integer> c = new HashMap<>(); for (int i = 0; i < n; i++) c.merge(a[i].v & 63, 1, Integer::sum); return c.size(); }
    @Benchmark public int hm_countByArray() { int[] c = new int[64]; for (int i = 0; i < n; i++) c[a[i].v & 63]++; return c.length; }
    @Benchmark public int exc_throwNewInLoop() { int s = 0; for (int i = 0; i < a.length; i++) try { s += pick(a[i], false); } catch (RuntimeException e) { s++; } return s; }
    @Benchmark public int exc_returnCode() { int s = 0; for (int i = 0; i < a.length; i++) { Obj o = a[i]; s += o.flag ? 1 : o.v; } return s; }
    static int pick(Obj o, boolean pre) { if (o.flag) throw new RuntimeException("flag"); return o.v; }
}
