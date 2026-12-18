package lb;
import gnu.trove.set.hash.*;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Membership: one query per call, half the queries hit at a random position, half miss. Linear forms against the constant-time ones. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class FindLin {
    @Param({"1", "2", "4", "8", "16", "32", "64", "100", "1000", "10000"}) public int n;
    ArrayList<Obj> al; Obj[] a; Obj[] q = new Obj[1024]; int k; HashSet<Obj> hs; ArrayList<String> sl; String[] sq = new String[1024]; HashSet<String> shs; int[] ids, sorted; int[] iq = new int[1024];
    @Setup public void setup() {
        Obj[] t = Obj.pick(2 * n, 1, 11); a = Arrays.copyOf(t, n); al = new ArrayList<>(Arrays.asList(a)); hs = new HashSet<>(al); sl = new ArrayList<>(); ids = new int[n]; Random r = new Random(2);
        String[] names = new String[2 * n]; for (int i = 0; i < 2 * n; i++) { names[i] = "Base.Item_" + Integer.toHexString(i * 7919); t[i].v = i * 7919 ^ 0x155; }
        for (int i = 0; i < n; i++) { sl.add(names[i]); ids[i] = t[i].v; } sorted = ids.clone(); Arrays.sort(sorted); shs = new HashSet<>(sl);
        for (int i = 0; i < 1024; i++) { int j = r.nextInt(2 * n); q[i] = t[j]; sq[i] = new String(names[j]); sq[i].hashCode(); iq[i] = t[j].v; }
    }
    int nx() { return k = (k + 1) & 1023; }
    public void reset() { k = 0; }
    @Benchmark @Same("s") public boolean list_contains() { return al.contains(q[nx()]); }
    @Benchmark @Same("s") public boolean list_identityLoop() { Obj o = q[nx()]; ArrayList<Obj> l = al; for (int i = 0, m = l.size(); i < m; i++) if (l.get(i) == o) return true; return false; }
    @Benchmark @Same("s") public boolean array_identityLoop() { Obj o = q[nx()]; Obj[] b = a; for (int i = 0; i < b.length; i++) if (b[i] == o) return true; return false; }
    @Benchmark @Same("s") public boolean list_anyMatchStream() { Obj o = q[nx()]; return al.stream().anyMatch(e -> e == o); }
    @Benchmark @Same("s") public boolean list_fieldCompare() { int id = iq[nx()]; ArrayList<Obj> l = al; for (int i = 0, m = l.size(); i < m; i++) if (l.get(i).v == id) return true; return false; }
    @Benchmark @Same("s") public boolean intArray_scan() { int id = iq[nx()]; int[] b = ids; for (int i = 0; i < b.length; i++) if (b[i] == id) return true; return false; }
    @Benchmark @Same("s") public boolean intArray_binarySearch() { return Arrays.binarySearch(sorted, iq[nx()]) >= 0; }
    @Benchmark @Same("s") public boolean strings_listContains() { return sl.contains(sq[nx()]); }
    @Benchmark @Same("s") public boolean strings_hashSet() { return shs.contains(sq[nx()]); }
    @Benchmark @Same("s") public boolean hashSet() { return hs.contains(q[nx()]); }
}
