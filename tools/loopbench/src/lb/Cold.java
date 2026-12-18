package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Cache-cold pointer chasing: 1.5M objects (~170 MB, over the 96 MB L3), each call walks another list of 1000. Time per element. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS) @OperationsPerInvocation(1000)
public class Cold {
    static final int L = 1500, M = 1000;
    Obj[] pool; ArrayList<Obj>[] al, seq; LinkedList<Obj>[] ll; HashSet<Obj>[] hs; Obj[] heads; int[][] soa; boolean[][] flags; int q;
    @Setup public void setup() {
        int T = L * M; pool = new Obj[T]; Random r = new Random(9);
        for (int i = 0; i < T; i++) { Obj o = pool[i] = Obj.of(0); o.v = i & 1023; o.flag = r.nextInt(20) == 0; }
        Obj[] sh = pool.clone(); Collections.shuffle(Arrays.asList(sh), r);
        al = new ArrayList[L]; seq = new ArrayList[L]; ll = new LinkedList[L]; hs = new HashSet[L]; heads = new Obj[L]; soa = new int[L][]; flags = new boolean[L][];
        for (int i = 0; i < L; i++) { al[i] = new ArrayList<>(M); seq[i] = new ArrayList<>(M); ll[i] = new LinkedList<>(); hs[i] = new HashSet<>(); soa[i] = new int[M]; flags[i] = new boolean[M]; }
        for (int j = 0; j < M; j++) for (int i = 0; i < L; i++) { Obj o = sh[i * M + j]; al[i].add(o); seq[i].add(pool[i * M + j]); ll[i].add(o); hs[i].add(o); soa[i][j] = o.v; flags[i][j] = o.flag; o.next = j + 1 < M ? sh[i * M + j + 1] : null; }
        for (int i = 0; i < L; i++) heads[i] = sh[i * M];
    }
    int nx() { return q = (q + 397) % L; }
    public void reset() { q = 0; }
    @Benchmark @Same("s") public int list_index() { ArrayList<Obj> l = al[nx()]; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int list_foreach() { int s = 0; for (Obj o : al[nx()]) s += o.v; return s; }
    @Benchmark public int list_heapOrder() { ArrayList<Obj> l = seq[nx()]; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int linked_foreach() { int s = 0; for (Obj o : ll[nx()]) s += o.v; return s; }
    @Benchmark @Same("s") public int intrusive_next() { int s = 0; for (Obj o = heads[nx()]; o != null; o = o.next) s += o.v; return s; }
    @Benchmark @Same("s") public int hashset_foreach() { int s = 0; for (Obj o : hs[nx()]) s += o.v; return s; }
    @Benchmark @Same("s") public int soa_int() { int s = 0; for (int x : soa[nx()]) s += x; return s; }
    @Benchmark @Same("f") public int filter5pct_flagOnObject() { ArrayList<Obj> l = al[nx()]; int s = 0; for (int i = 0, m = l.size(); i < m; i++) { Obj o = l.get(i); if (o.flag) s += o.v; } return s; }
    @Benchmark @Same("f") public int filter5pct_flagArray() { int k = nx(); ArrayList<Obj> l = al[k]; boolean[] f = flags[k]; int s = 0; for (int i = 0; i < f.length; i++) if (f[i]) s += l.get(i).v; return s; }
}
