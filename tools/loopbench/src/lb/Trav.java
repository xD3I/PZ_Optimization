package lb;
import gnu.trove.iterator.*; import gnu.trove.list.array.*; import gnu.trove.map.hash.*;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** One pass over n scattered objects, summing one field. Containers are non-final fields, like the game's. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Trav {
    @Param({"8", "100", "1000", "10000"}) public int n;
    Obj[] arr; ArrayList<Obj> al; Stack<Obj> st; LinkedList<Obj> ll; ArrayDeque<Obj> dq;
    HashMap<Integer, Obj> hm, hmBig; LinkedHashMap<Integer, Obj> lhm; IdentityHashMap<Obj, Obj> ihm; HashSet<Obj> hs; LinkedHashSet<Obj> lhs; TreeMap<Integer, Obj> tm; ConcurrentHashMap<Integer, Obj> chm; CopyOnWriteArrayList<Obj> cow;
    TIntObjectHashMap<Obj> tr; TIntArrayList tial; ArrayList<Integer> boxed; int[] ints; Obj head;
    Obj[] scratch; ArrayList<Obj> snap = new ArrayList<>();
    @Setup public void setup() {
        arr = Obj.pick(n, 1, 42); al = new ArrayList<>(Arrays.asList(arr)); st = new Stack<>(); st.addAll(al); ll = new LinkedList<>(al); dq = new ArrayDeque<>(al);
        hm = new HashMap<>(); hmBig = new HashMap<>(n * 64); lhm = new LinkedHashMap<>(); ihm = new IdentityHashMap<>(); tm = new TreeMap<>(); chm = new ConcurrentHashMap<>(); tr = new TIntObjectHashMap<>(); tial = new TIntArrayList(); boxed = new ArrayList<>(); ints = new int[n];
        Random r = new Random(1); int i = 0;
        for (Obj o : arr) { int k = r.nextInt(); while (hm.containsKey(k)) k++; hm.put(k, o); hmBig.put(k, o); lhm.put(k, o); ihm.put(o, o); tm.put(k, o); chm.put(k, o); tr.put(k, o); tial.add(o.v); boxed.add(o.v + 1000); ints[i++] = o.v; }
        hs = new HashSet<>(al); lhs = new LinkedHashSet<>(al); cow = new CopyOnWriteArrayList<>(al);
        for (i = 0; i < n; i++) arr[i].next = i + 1 < n ? arr[i + 1] : null; head = arr[0]; scratch = new Obj[n];
    }
    @Benchmark @Same("s") public int arr_condField() { int s = 0; for (int i = 0; i < arr.length; i++) s += arr[i].v; return s; }
    @Benchmark @Same("s") public int arr_cachedLen() { Obj[] a = arr; int s = 0; for (int i = 0, m = a.length; i < m; i++) s += a[i].v; return s; }
    @Benchmark @Same("s") public int arr_reversed() { Obj[] a = arr; int s = 0; for (int i = a.length - 1; i >= 0; i--) s += a[i].v; return s; }
    @Benchmark @Same("s") public int arr_foreach() { int s = 0; for (Obj o : arr) s += o.v; return s; }
    @Benchmark @Same("s") public int arr_whileDown() { Obj[] a = arr; int s = 0, i = a.length; while (i-- > 0) s += a[i].v; return s; }
    @Benchmark @Same("s") public int arr_longIndex() { Obj[] a = arr; int s = 0; for (long i = 0; i < a.length; i++) s += a[(int) i].v; return s; }
    @Benchmark @Same("s") public int arr_unroll4() { Obj[] a = arr; int s0 = 0, s1 = 0, s2 = 0, s3 = 0, i = 0, m = a.length & ~3; for (; i < m; i += 4) { s0 += a[i].v; s1 += a[i + 1].v; s2 += a[i + 2].v; s3 += a[i + 3].v; } for (; i < a.length; i++) s0 += a[i].v; return s0 + s1 + s2 + s3; }
    @Benchmark @Same("s") public int arr_stream() { return Arrays.stream(arr).mapToInt(o -> o.v).sum(); }
    @Benchmark @Same("s") public int al_sizeCond() { int s = 0; for (int i = 0; i < al.size(); i++) s += al.get(i).v; return s; }
    @Benchmark @Same("s") public int al_sizeCached() { ArrayList<Obj> l = al; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int al_reversed() { ArrayList<Obj> l = al; int s = 0; for (int i = l.size() - 1; i >= 0; i--) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int al_foreach() { int s = 0; for (Obj o : al) s += o.v; return s; }
    @Benchmark @Same("s") public int al_iterator() { int s = 0; Iterator<Obj> it = al.iterator(); while (it.hasNext()) s += it.next().v; return s; }
    @Benchmark @Same("s") public int al_lambda() { int[] s = new int[1]; al.forEach(o -> s[0] += o.v); return s[0]; }
    @Benchmark @Same("s") public int al_stream() { return al.stream().mapToInt(o -> o.v).sum(); }
    @Benchmark @Same("s") public int al_parallelStream() { return al.parallelStream().mapToInt(o -> o.v).sum(); }
    @Benchmark @Same("s") public int al_toArrayReused() { Obj[] a = al.toArray(scratch); int s = 0; for (int i = 0, m = al.size(); i < m; i++) s += a[i].v; return s; }
    @Benchmark @Same("s") public int al_snapshotNew() { int s = 0; for (Obj o : new ArrayList<>(al)) s += o.v; return s; }
    @Benchmark @Same("s") public int al_snapshotReused() { snap.clear(); snap.addAll(al); int s = 0; for (int i = 0, m = snap.size(); i < m; i++) s += snap.get(i).v; return s; }
    @Benchmark @Same("s") public int stack_getSize() { int s = 0; for (int i = 0; i < st.size(); i++) s += st.get(i).v; return s; }
    @Benchmark @Same("s") public int stack_getCached() { Stack<Obj> l = st; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += l.get(i).v; return s; }
    @Benchmark @Same("s") public int stack_foreach() { int s = 0; for (Obj o : st) s += o.v; return s; }
    @Benchmark @Same("s") public int stack_lambda() { int[] s = new int[1]; st.forEach(o -> s[0] += o.v); return s[0]; }
    @Benchmark @Same("s") public int stack_toArrayReused() { Obj[] a = st.toArray(scratch); int s = 0; for (int i = 0, m = st.size(); i < m; i++) s += a[i].v; return s; }
    @Benchmark @Same("s") public int cow_foreach() { int s = 0; for (Obj o : cow) s += o.v; return s; }
    @Benchmark @Same("s") public int linked_get() { int s = 0; for (int i = 0; i < ll.size(); i++) s += ll.get(i).v; return s; }
    @Benchmark @Same("s") public int linked_foreach() { int s = 0; for (Obj o : ll) s += o.v; return s; }
    @Benchmark @Same("s") public int intrusive_next() { int s = 0; for (Obj o = head; o != null; o = o.next) s += o.v; return s; }
    @Benchmark @Same("s") public int deque_foreach() { int s = 0; for (Obj o : dq) s += o.v; return s; }
    @Benchmark @Same("s") public int deque_lambda() { int[] s = new int[1]; dq.forEach(o -> s[0] += o.v); return s[0]; }
    @Benchmark @Same("s") public int hm_entrySet() { int s = 0; for (Map.Entry<Integer, Obj> e : hm.entrySet()) s += e.getValue().v; return s; }
    @Benchmark @Same("s") public int hm_keySetGet() { int s = 0; for (Integer k : hm.keySet()) s += hm.get(k).v; return s; }
    @Benchmark @Same("s") public int hm_values() { int s = 0; for (Obj o : hm.values()) s += o.v; return s; }
    @Benchmark @Same("s") public int hm_lambda() { int[] s = new int[1]; hm.forEach((k, o) -> s[0] += o.v); return s[0]; }
    @Benchmark @Same("s") public int hm_values_oversized64x() { int s = 0; for (Obj o : hmBig.values()) s += o.v; return s; }
    @Benchmark @Same("s") public int lhm_values() { int s = 0; for (Obj o : lhm.values()) s += o.v; return s; }
    @Benchmark @Same("s") public int ihm_keys() { int s = 0; for (Obj o : ihm.keySet()) s += o.v; return s; }
    @Benchmark @Same("s") public int hs_foreach() { int s = 0; for (Obj o : hs) s += o.v; return s; }
    @Benchmark @Same("s") public int lhs_foreach() { int s = 0; for (Obj o : lhs) s += o.v; return s; }
    @Benchmark @Same("s") public int tm_values() { int s = 0; for (Obj o : tm.values()) s += o.v; return s; }
    @Benchmark @Same("s") public int chm_values() { int s = 0; for (Obj o : chm.values()) s += o.v; return s; }
    @Benchmark @Same("s") public int trove_iterator() { int s = 0; for (TIntObjectIterator<Obj> it = tr.iterator(); it.hasNext();) { it.advance(); s += it.value().v; } return s; }
    @Benchmark @Same("s") public int trove_forEachValue() { int[] s = new int[1]; tr.forEachValue(o -> { s[0] += o.v; return true; }); return s[0]; }
    @Benchmark @Same("s") public int trove_valueCollection() { int s = 0; for (Obj o : tr.valueCollection()) s += o.v; return s; }
    @Benchmark @Same("s") public int prim_intArray() { int s = 0; for (int x : ints) s += x; return s; }
    @Benchmark @Same("s") public int prim_troveGet() { int s = 0; for (int i = 0; i < tial.size(); i++) s += tial.get(i); return s; }
    @Benchmark public int prim_boxedList() { int s = 0; for (int i = 0; i < boxed.size(); i++) s += boxed.get(i); return s; }
}
