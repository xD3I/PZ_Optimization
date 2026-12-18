package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** One element leaves and comes back (zombie / object lists), and queue heads. Cost of one remove + one add. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class RemOne {
    @Param({"8", "100", "1000", "10000"}) public int n;
    ArrayList<Obj> al, al2, fifo; HashSet<Obj> hs; LinkedHashSet<Obj> lhs; LinkedList<Obj> ll, llq; ArrayDeque<Obj> dq; Obj[] a; int[] order = new int[1024]; int k;
    @Setup public void setup() { a = Obj.pick(n, 1, 4); al = new ArrayList<>(Arrays.asList(a)); al2 = new ArrayList<>(al); fifo = new ArrayList<>(al); hs = new HashSet<>(al); lhs = new LinkedHashSet<>(al); ll = new LinkedList<>(al); llq = new LinkedList<>(al); dq = new ArrayDeque<>(al); Random r = new Random(1); for (int i = 0; i < 1024; i++) order[i] = r.nextInt(n); }
    Obj nx() { return a[order[k = (k + 1) & 1023]]; }
    @Benchmark public boolean list_removeObject_add() { Obj o = nx(); al.remove(o); return al.add(o); }
    @Benchmark public boolean list_indexField_swapRemove_add() { Obj o = nx(); ArrayList<Obj> l = al2; int i = o.idx, e = l.size() - 1; Obj t = l.remove(e); if (t != o) { l.set(i, t); t.idx = i; } o.idx = e; return l.add(o); }
    @Benchmark public boolean hashSet_remove_add() { Obj o = nx(); hs.remove(o); return hs.add(o); }
    @Benchmark public boolean linkedHashSet_remove_add() { Obj o = nx(); lhs.remove(o); return lhs.add(o); }
    @Benchmark public boolean linkedList_removeObject_add() { Obj o = nx(); ll.remove(o); return ll.add(o); }
    @Benchmark public boolean queue_arrayListRemove0() { return fifo.add(fifo.remove(0)); }
    @Benchmark public boolean queue_arrayDeque() { return dq.add(dq.poll()); }
    @Benchmark public boolean queue_linkedList() { return llq.add(llq.poll()); }
}
