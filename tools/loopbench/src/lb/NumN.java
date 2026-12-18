package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Bulk copies, fills, compares; int and object arrays (ZGC barriers on references). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class NumN {
    @Param({"8", "100", "10000"}) public int n; int[] a, b, c; Obj[] o, p; boolean[] z; ArrayList<Obj> src, dst = new ArrayList<>();
    @Setup public void setup() { Random r = new Random(1); a = r.ints(n).toArray(); b = new int[n]; c = a.clone(); o = Obj.pick(n, 1, 2); p = new Obj[n]; z = new boolean[n]; src = new ArrayList<>(Arrays.asList(o)); }
    @Benchmark public int copyInt_loop() { for (int i = 0; i < a.length; i++) b[i] = a[i]; return b[0]; }
    @Benchmark public int copyInt_arraycopy() { System.arraycopy(a, 0, b, 0, n); return b[0]; }
    @Benchmark public int copyInt_cloneNew() { return a.clone()[0]; }
    @Benchmark public Obj copyRef_loop() { for (int i = 0; i < o.length; i++) p[i] = o[i]; return p[0]; }
    @Benchmark public Obj copyRef_arraycopy() { System.arraycopy(o, 0, p, 0, n); return p[0]; }
    @Benchmark public int fillInt_loop() { for (int i = 0; i < b.length; i++) b[i] = 7; return b[0]; }
    @Benchmark public int fillInt_arraysFill() { Arrays.fill(b, 7); return b[0]; }
    @Benchmark public boolean fillBool_loop() { for (int i = 0; i < z.length; i++) z[i] = false; return z[0]; }
    @Benchmark public boolean fillBool_arraysFill() { Arrays.fill(z, false); return z[0]; }
    @Benchmark public Obj nullRef_loop() { for (int i = 0; i < p.length; i++) p[i] = null; return p[0]; }
    @Benchmark public Obj nullRef_arraysFill() { Arrays.fill(p, null); return p[0]; }
    @Benchmark @Same("e") public boolean equalsInt_loop() { if (a.length != c.length) return false; for (int i = 0; i < a.length; i++) if (a[i] != c[i]) return false; return true; }
    @Benchmark @Same("e") public boolean equalsInt_arraysEquals() { return Arrays.equals(a, c); }
    @Benchmark public int addAll_loopAdd() { dst.clear(); for (int i = 0; i < src.size(); i++) dst.add(src.get(i)); return dst.size(); }
    @Benchmark public int addAll_addAll() { dst.clear(); dst.addAll(src); return dst.size(); }
    @Benchmark public int addNew_growing() { ArrayList<Obj> l = new ArrayList<>(); for (int i = 0; i < src.size(); i++) l.add(src.get(i)); return l.size(); }
    @Benchmark public int addNew_presized() { ArrayList<Obj> l = new ArrayList<>(src.size()); for (int i = 0; i < src.size(); i++) l.add(src.get(i)); return l.size(); }
}
