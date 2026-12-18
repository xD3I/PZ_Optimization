package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Remove the flagged 25 % of a list. Every variant first refills the work list from the source (see base_refillOnly). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Rem {
    @Param({"8", "100", "1000", "10000"}) public int n;
    ArrayList<Obj> src, w = new ArrayList<>(), kill = new ArrayList<>(); HashSet<Obj> killSet; LinkedList<Obj> ll = new LinkedList<>(); Obj[] arr, wa; int sz;
    @Setup public void setup() { arr = Obj.pick(n, 1, 4); arr[1].flag = true; src = new ArrayList<>(Arrays.asList(arr)); from = new Obj.Src(arr); for (Obj o : src) if (o.flag) kill.add(o); killSet = new HashSet<>(kill); wa = new Obj[n]; }
    Obj.Src from;
    ArrayList<Obj> fill() { ArrayList<Obj> l = w; l.clear(); l.addAll(from); return l; }
    @Benchmark public int base_refillOnly() { return fill().size(); }
    @Benchmark @Same("s") public int indexForward() { ArrayList<Obj> l = fill(); for (int i = 0; i < l.size(); i++) if (l.get(i).flag) l.remove(i--); return l.size(); }
    @Benchmark @Same("s") public int indexReverse() { ArrayList<Obj> l = fill(); for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).flag) l.remove(i); return l.size(); }
    @Benchmark @Same("s") public int iteratorRemove() { ArrayList<Obj> l = fill(); for (Iterator<Obj> it = l.iterator(); it.hasNext();) if (it.next().flag) it.remove(); return l.size(); }
    @Benchmark @Same("s") public int removeIf() { ArrayList<Obj> l = fill(); l.removeIf(o -> o.flag); return l.size(); }
    @Benchmark @Same("s") public int swapRemove() { ArrayList<Obj> l = fill(); for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).flag) { int e = l.size() - 1; Obj t = l.remove(e); if (i < e) l.set(i, t); } return l.size(); }
    @Benchmark @Same("s") public int compactSubListClear() { ArrayList<Obj> l = fill(); int k = 0, m = l.size(); for (int i = 0; i < m; i++) { Obj o = l.get(i); if (!o.flag) { if (k != i) l.set(k, o); k++; } } if (k < m) l.subList(k, m).clear(); return l.size(); }
    @Benchmark @Same("s") public int compactPopTail() { ArrayList<Obj> l = fill(); int k = 0, m = l.size(); for (int i = 0; i < m; i++) { Obj o = l.get(i); if (!o.flag) { if (k != i) l.set(k, o); k++; } } for (int i = m - 1; i >= k; i--) l.remove(i); return l.size(); }
    @Benchmark @Same("s") public int rawArrayCompact() { System.arraycopy(arr, 0, wa, 0, n); Obj[] a = wa; int k = 0; for (int i = 0; i < a.length; i++) { Obj o = a[i]; if (!o.flag) a[k++] = o; } Arrays.fill(a, k, a.length, null); return k; }
    @Benchmark @Same("s") public int toKillList_removeEach() { ArrayList<Obj> l = fill(); for (int i = 0; i < kill.size(); i++) l.remove(kill.get(i)); return l.size(); }
    @Benchmark @Same("s") public int removeAll_list() { ArrayList<Obj> l = fill(); l.removeAll(kill); return l.size(); }
    @Benchmark @Same("s") public int removeAll_hashSet() { ArrayList<Obj> l = fill(); l.removeAll(killSet); return l.size(); }
    @Benchmark @Same("s") public int newList() { ArrayList<Obj> l = fill(), r = new ArrayList<>(); for (int i = 0, m = l.size(); i < m; i++) { Obj o = l.get(i); if (!o.flag) r.add(o); } return r.size(); }
    @Benchmark @Same("s") public int linkedIteratorRemove() { ll.clear(); ll.addAll(src); for (Iterator<Obj> it = ll.iterator(); it.hasNext();) if (it.next().flag) it.remove(); return ll.size(); }
}
