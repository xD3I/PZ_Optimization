package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Pair loops: all pairs, dedupe, intersect; parallel fan-out break-even with a body of "w" units of work per element. n = 1000. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Look {
    @Param({"100", "1000"}) public int n; ArrayList<Obj> al, other, out = new ArrayList<>(); HashSet<Obj> set = new HashSet<>(); Obj[] a; int frame; HashMap<Integer, ArrayList<Obj>> group = new HashMap<>(); int[] head = new int[1024], nxt;
    @Setup public void setup() { Obj[] t = Obj.pick(n * 2, 1, 3); a = Arrays.copyOf(t, n); al = new ArrayList<>(Arrays.asList(a)); other = new ArrayList<>(Arrays.asList(t).subList(n / 2, n / 2 + n)); nxt = new int[n]; }
    @Benchmark @Same("i") public int intersect_containsInLoop() { int c = 0; for (int i = 0; i < al.size(); i++) if (other.contains(al.get(i))) c++; return c; }
    @Benchmark @Same("i") public int intersect_reusedHashSet() { set.clear(); set.addAll(other); int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (set.contains(al.get(i))) c++; return c; }
    @Benchmark @Same("i") public int intersect_stampField() { int f = ++frame; for (int i = 0, m = other.size(); i < m; i++) other.get(i).mark = f; int c = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i).mark == f) c++; return c; }
    @Benchmark @Same("u") public int addUnique_listContains() { out.clear(); for (int i = 0; i < al.size(); i++) { Obj o = al.get(i); if (!out.contains(o)) out.add(o); } return out.size(); }
    @Benchmark @Same("u") public int addUnique_linkedHashSet() { LinkedHashSet<Obj> s = new LinkedHashSet<>(); for (int i = 0; i < al.size(); i++) s.add(al.get(i)); return s.size(); }
    @Benchmark @Same("u") public int addUnique_stampField() { int f = ++frame; out.clear(); for (int i = 0, m = al.size(); i < m; i++) { Obj o = al.get(i); if (o.mark != f) { o.mark = f; out.add(o); } } return out.size(); }
    @Benchmark @Same("p") public int pairsClose_allPairs() { int c = 0; for (int i = 0; i < n; i++) for (int j = i + 1; j < n; j++) { float dx = a[i].fx - a[j].fx, dy = a[i].fy - a[j].fy; if (dx * dx + dy * dy < 4) c++; } return c; }
    @Benchmark @Same("p") public int pairsClose_cellLinkedGrid() { int[] h = head, nx = nxt; Arrays.fill(h, -1); int c = 0; Obj[] b = a; for (int i = 0; i < b.length; i++) { Obj o = b[i]; int gx = (int) o.fx >> 3, gy = (int) o.fy >> 3; for (int y = Math.max(0, gy - 1); y <= Math.min(31, gy + 1); y++) for (int x = Math.max(0, gx - 1); x <= Math.min(31, gx + 1); x++) for (int j = h[y << 5 | x]; j >= 0; j = nx[j]) { float dx = o.fx - b[j].fx, dy = o.fy - b[j].fy; if (dx * dx + dy * dy < 4) c++; } int g = gy << 5 | gx; nx[i] = h[g]; h[g] = i; } return c; }
}
