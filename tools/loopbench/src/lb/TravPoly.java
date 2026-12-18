package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** The same helper called with many list classes (the profile of a shared utility method): List.get / size / iterator are megamorphic calls. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class TravPoly {
    @Param({"8", "100", "1000", "10000"}) public int n;
    ArrayList<Obj> al; List<List<Obj>> mix = new ArrayList<>(); List<Obj> cur; Obj[] scratch = new Obj[0]; int k;
    @Setup(Level.Trial) public void setup() {
        al = new ArrayList<>(Arrays.asList(Obj.pick(n, 1, 42))); cur = al;
        List<Obj> few = new ArrayList<>(al.subList(0, Math.min(8, n)));
        mix.add(new LinkedList<>(few)); Stack<Obj> s = new Stack<>(); s.addAll(few); mix.add(s); mix.add(Collections.unmodifiableList(few)); mix.add(List.copyOf(few)); mix.add(new ArrayList<>(few)); mix.add(Arrays.asList(few.toArray(new Obj[0])));
    }
    /** keeps the profile megamorphic: pollutes before each iteration. */
    @Setup(Level.Iteration) public void pollute() { for (int i = 0; i < 20000; i++) for (List<Obj> l : mix) { k += idx(l) + it(l) + lam(l) + fix(l) + arr(l); } }
    static int idx(List<Obj> l) { int s = 0; for (int i = 0; i < l.size(); i++) s += l.get(i).v; return s; }
    static int idxCached(List<Obj> l) { int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    static int it(List<Obj> l) { int s = 0; for (Obj o : l) s += o.v; return s; }
    static int lam(List<Obj> l) { int[] s = new int[1]; l.forEach(o -> s[0] += o.v); return s[0]; }
    static int fix(List<Obj> l) { if (l instanceof ArrayList<Obj> a) { int s = 0; for (int i = 0, m = a.size(); i < m; i++) s += a.get(i).v; return s; } return it(l); }
    int arr(List<Obj> l) { Obj[] a = scratch = l.toArray(scratch); int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += a[i].v; return s; }
    @Benchmark @Same("s") public int mono_index() { ArrayList<Obj> l = al; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int mega_index() { return idx(cur); }
    @Benchmark @Same("s") public int mega_foreach() { return it(cur); }
    @Benchmark @Same("s") public int mega_lambda() { return lam(cur); }
    @Benchmark @Same("s") public int mega_instanceofArrayList() { return fix(cur); }
    @Benchmark @Same("s") public int mega_toArrayReused() { return arr(cur); }
}
