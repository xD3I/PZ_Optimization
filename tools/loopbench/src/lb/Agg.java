package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Aggregates: one update followed by one read (or 16 reads). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Agg {
    @Param({"8", "64", "1000", "10000"}) public int n;
    Obj[] o; ArrayList<Obj> al; int count, cached; boolean dirty; int[] a, pre, fen, seg; int segN, k; int[] pos = new int[1024], hi = new int[1024]; long[] bits;
    @Setup public void setup() { o = Obj.pick(n, 1, 6); al = new ArrayList<>(Arrays.asList(o)); bits = new long[(n + 63) >> 6]; a = new int[n]; pre = new int[n + 1]; fen = new int[n + 1]; segN = Integer.highestOneBit(Math.max(1, n - 1)) * 2; seg = new int[2 * segN]; Random r = new Random(3);
        for (int i = 0; i < n; i++) { if (o[i].flag) { count++; bits[i >> 6] |= 1L << i; } a[i] = r.nextInt(1000); pre[i + 1] = pre[i] + a[i]; for (int j = i + 1; j <= n; j += j & -j) fen[j] += a[i]; seg[segN + i] = a[i]; }
        for (int i = segN - 1; i > 0; i--) seg[i] = Math.max(seg[2 * i], seg[2 * i + 1]); for (int i = 0; i < 1024; i++) { pos[i] = r.nextInt(n); hi[i] = r.nextInt(n + 1); } cached = count; }
    int nx() { return k = (k + 1) & 1023; }
    @Benchmark public int count_rescanObjects() { Obj t = o[pos[nx()]]; t.flag = !t.flag; int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).flag) c++; return c; }
    @Benchmark public int count_counter() { Obj t = o[pos[nx()]]; t.flag = !t.flag; count += t.flag ? 1 : -1; return count; }
    @Benchmark public int count_bitsPopcount() { int p = pos[nx()]; bits[p >> 6] ^= 1L << p; int c = 0; for (long w : bits) c += Long.bitCount(w); return c; }
    @Benchmark public int count_dirtyFlag16Reads() { Obj t = o[pos[nx()]]; t.flag = !t.flag; dirty = true; int s = 0; for (int r = 0; r < 16; r++) { if (dirty) { int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).flag) c++; cached = c; dirty = false; } s += cached; } return s; }
    @Benchmark public int count_rescan16Reads() { Obj t = o[pos[nx()]]; t.flag = !t.flag; int s = 0; for (int r = 0; r < 16; r++) { int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).flag) c++; s += c; } return s; }
    @Benchmark public int prefixSum_rescan() { int j = nx(), h = hi[j]; a[pos[j]]++; int s = 0; for (int i = 0; i < h; i++) s += a[i]; return s; }
    @Benchmark public int prefixSum_fenwick() { int j = nx(), p = pos[j], h = hi[j]; a[p]++; for (int i = p + 1; i <= n; i += i & -i) fen[i]++; int s = 0; for (int i = h; i > 0; i &= i - 1) s += fen[i]; return s; }
    @Benchmark public int prefixSum_rebuildTable() { int j = nx(), h = hi[j]; a[pos[j]]++; int[] p = pre, b = a; int s = 0; for (int i = 0; i < b.length; i++) { s += b[i]; p[i + 1] = s; } return p[h]; }
    @Benchmark public int prefixSum_tableReadOnly() { return pre[hi[nx()]]; }
    @Benchmark public int max_rescan() { int j = nx(); a[pos[j]] = hi[j]; int b = Integer.MIN_VALUE; for (int x : a) b = Math.max(b, x); return b; }
    @Benchmark public int max_segmentTree() { int j = nx(), i = segN + pos[j]; int[] s = seg; s[i] = hi[j]; for (i >>= 1; i > 0; i >>= 1) s[i] = Math.max(s[2 * i], s[2 * i + 1]); return s[1]; }
}
