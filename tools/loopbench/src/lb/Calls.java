package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Virtual call on the loop element by number of receiver classes; ways around a megamorphic call. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Calls {
    @Param({"100", "10000"}) public int n;
    @Param({"1", "2", "3", "8"}) public int types;
    ArrayList<Obj> al, sorted; ArrayList<Obj>[] per; byte[] tags; Obj[] a;
    @Setup public void setup() {
        a = Obj.pick(n, types, 7); al = new ArrayList<>(Arrays.asList(a)); sorted = new ArrayList<>(al); sorted.sort(Comparator.comparingInt(o -> o.tag));
        per = new ArrayList[8]; for (int i = 0; i < 8; i++) per[i] = new ArrayList<>(); for (Obj o : a) per[o.tag].add(o);
        tags = new byte[n]; for (int i = 0; i < n; i++) tags[i] = (byte) a[i].tag;
    }
    static int tagStep(Obj o, int k) { return switch (o.tag) { case 0 -> o.v + k; case 1 -> o.v - k; case 2 -> o.v ^ k; case 3 -> o.v * 3 + k; case 4 -> (o.v >> 1) + k; case 5 -> o.v | k; case 6 -> (o.v & k) + 1; default -> (o.v << 1) - k; }; }
    @Benchmark @Same("s") public int virtualCall() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) s += al.get(i).step(3); return s; }
    @Benchmark @Same("s") public int virtualSortedByClass() { int s = 0; for (int i = 0, m = sorted.size(); i < m; i++) s += sorted.get(i).step(3); return s; }
    @Benchmark @Same("s") public int tagSwitch() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) s += tagStep(al.get(i), 3); return s; }
    @Benchmark @Same("s") public int perClassLists() { int s = 0;
        ArrayList<Obj> l = per[0]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O0) l.get(i)).step(3);
        l = per[1]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O1) l.get(i)).step(3);
        l = per[2]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O2) l.get(i)).step(3);
        l = per[3]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O3) l.get(i)).step(3);
        l = per[4]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O4) l.get(i)).step(3);
        l = per[5]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O5) l.get(i)).step(3);
        l = per[6]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O6) l.get(i)).step(3);
        l = per[7]; for (int i = 0, m = l.size(); i < m; i++) s += ((Obj.O7) l.get(i)).step(3); return s; }
    @Benchmark public int filterInstanceof() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) if (al.get(i) instanceof Obj.O0 o) s += o.v; return s; }
    @Benchmark public int filterTagField() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) { Obj o = al.get(i); if (o.tag == 0) s += o.v; } return s; }
    @Benchmark public int filterTagArray() { int s = 0; byte[] t = tags; Obj[] b = a; for (int i = 0; i < t.length; i++) if (t[i] == 0) s += b[i].v; return s; }
    @Benchmark public int filterOwnList() { int s = 0; ArrayList<Obj> l = per[0]; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
}
