package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Nearest / top-8 / sort by distance to a player over n scattered objects. sort_* refill the list first (base_refill). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Sorts {
    @Param({"8", "100", "1000", "10000"}) public int n;
    ArrayList<Obj> src, w = new ArrayList<>(), near, hold; float px = 100, py = 90; Obj[] top = new Obj[8]; float[] topD = new float[8]; long[] keys; Obj[] tmp; PriorityQueue<Obj> pq; TreeMap<Float, Obj> tm; float seed = .5f; int frame;
    static final class ByDist implements Comparator<Obj> { float px, py; public int compare(Obj a, Obj b) { return Float.compare(d(a, px, py), d(b, px, py)); } } final ByDist reused = new ByDist();
    static float d(Obj o, float px, float py) { float x = o.fx - px, y = o.fy - py; return x * x + y * y; }
    static final Comparator<Obj> KEY = (a, b) -> Float.compare(a.key, b.key), KEYC = Comparator.comparingDouble(o -> o.key);
    @Setup public void setup() { src = new ArrayList<>(Arrays.asList(Obj.pick(n, 1, 8))); from = new Obj.Src(src.toArray(new Obj[0])); near = new ArrayList<>(src); near.sort(KEY); hold = new ArrayList<>(near); keys = new long[n]; tmp = new Obj[n]; pq = new PriorityQueue<>(KEY); pq.addAll(src); tm = new TreeMap<>(); for (Obj o : src) tm.put(o.key, o); }
    Obj.Src from;
    ArrayList<Obj> fill() { ArrayList<Obj> l = w; l.clear(); l.addAll(from); return l; }
    static int h(ArrayList<Obj> l) { return l.get(0).id * 31 + l.get(l.size() - 1).id + l.get(l.size() / 2).id * 7; }
    @Benchmark @Same("m") public int min_scanSquared() { Obj b = null; float bd = Float.MAX_VALUE; for (int i = 0, m = src.size(); i < m; i++) { Obj o = src.get(i); float e = d(o, px, py); if (e < bd) { bd = e; b = o; } } return b.id; }
    @Benchmark @Same("m") public int min_scanSqrt() { Obj b = null; float bd = Float.MAX_VALUE; for (int i = 0, m = src.size(); i < m; i++) { Obj o = src.get(i); float e = (float) Math.sqrt(d(o, px, py)); if (e < bd) { bd = e; b = o; } } return b.id; }
    @Benchmark @Same("m") public int min_collectionsMin() { float x = px, y = py; return Collections.min(src, (a, b) -> Float.compare(d(a, x, y), d(b, x, y))).id; }
    @Benchmark @Same("m") public int min_sortTake0() { ArrayList<Obj> l = fill(); float x = px, y = py; l.sort((a, b) -> Float.compare(d(a, x, y), d(b, x, y))); return l.get(0).id; }
    @Benchmark @Same("t") public int top8_sortAll() { ArrayList<Obj> l = fill(); float x = px, y = py; l.sort((a, b) -> Float.compare(d(a, x, y), d(b, x, y))); int s = 0; for (int i = 0; i < 8; i++) s = s * 31 + l.get(i).id; return s; }
    @Benchmark @Same("t") public int top8_boundedInsertion() { int c = 0; Obj[] t = top; float[] td = topD; for (int i = 0, m = src.size(); i < m; i++) { Obj o = src.get(i); float e = d(o, px, py); if (c == 8 && e >= td[7]) continue; int j = c < 8 ? c++ : 7; while (j > 0 && td[j - 1] > e) { td[j] = td[j - 1]; t[j] = t[j - 1]; j--; } td[j] = e; t[j] = o; } int s = 0; for (int i = 0; i < 8; i++) s = s * 31 + t[i].id; return s; }
    @Benchmark public int base_refill() { return fill().size(); }
    @Benchmark @Same("o") public int sort_capturingLambda() { ArrayList<Obj> l = fill(); float x = px, y = py; l.sort((a, b) -> Float.compare(d(a, x, y), d(b, x, y))); return h(l); }
    @Benchmark @Same("o") public int sort_reusedComparator() { ArrayList<Obj> l = fill(); reused.px = px; reused.py = py; l.sort(reused); return h(l); }
    @Benchmark @Same("k") public int sort_keyFieldLambda() { ArrayList<Obj> l = fill(); l.sort(KEY); return h(l); }
    @Benchmark @Same("k") public int sort_comparingDouble() { ArrayList<Obj> l = fill(); l.sort(KEYC); return h(l); }
    @Benchmark @Same("k") public int sort_stream() { List<Obj> l = fill().stream().sorted(KEY).toList(); return l.get(0).id * 31 + l.get(l.size() - 1).id + l.get(l.size() / 2).id * 7; }
    @Benchmark @Same("o") public int sort_packedLongKeys() { ArrayList<Obj> l = fill(); int m = l.size(); long[] k = keys; Obj[] t = tmp; for (int i = 0; i < m; i++) { Obj o = l.get(i); t[i] = o; k[i] = (long) Float.floatToRawIntBits(d(o, px, py)) << 32 | i; } Arrays.sort(k, 0, m); for (int i = 0; i < m; i++) l.set(i, t[(int) k[i]]); return h(l); }
    void nudge() { seed = (seed * 1.7f + .13f) % 1f; for (int i = 0; i < 4; i++) { int j = (int) (seed * (n - 1)); if (j + 1 < n) { Obj a = near.get(j); near.set(j, near.get(j + 1)); near.set(j + 1, a); } } }
    @Benchmark public int almostSorted_listSort() { nudge(); near.sort(KEY); return h(near); }
    @Benchmark public int almostSorted_insertionSort() { nudge(); ArrayList<Obj> l = near; for (int i = 1, m = l.size(); i < m; i++) { Obj o = l.get(i); float k = o.key; int j = i - 1; if (l.get(j).key <= k) continue; while (j >= 0 && l.get(j).key > k) { l.set(j + 1, l.get(j)); j--; } l.set(j + 1, o); } return h(l); }
    @Benchmark public int keyChange_resort() { Obj o = hold.get(n / 2); o.key = (o.key * 3.7f + .11f) % 1f; hold.sort(KEY); return hold.get(0).id; }
    @Benchmark public int keyChange_priorityQueue() { Obj o = pq.poll(); o.key = (o.key * 3.7f + .11f) % 1f; pq.add(o); return pq.peek().id; }
    @Benchmark public int keyChange_treeMap() { Map.Entry<Float, Obj> e = tm.pollFirstEntry(); Obj o = e.getValue(); float k = (e.getKey() * 3.7f + .11f) % 1f; while (tm.putIfAbsent(k, o) != null) k = Math.nextUp(k); return tm.firstEntry().getValue().id; }
    @Benchmark public int keyChange_rescanMin() { Obj b = null; float bk = 2; for (int i = 0, m = src.size(); i < m; i++) { Obj o = src.get(i); if (o.key < bk) { bk = o.key; b = o; } } b.key = (b.key * 3.7f + .11f) % 1f; return b.id; }
}
