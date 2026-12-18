package lb;
import gnu.trove.map.hash.*; import gnu.trove.set.hash.*;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Constant-time membership / lookup forms, queries as in FindLin. ids are dense 0..2n-1. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class FindConst {
    @Param({"8", "64", "1000", "10000"}) public int n;
    Obj[] q = new Obj[1024]; int k, frame = 5; HashSet<Obj> hs; Set<Obj> ihs; IdentityHashMap<Obj, Obj> ihm; BitSet bs = new BitSet(); long[] words; boolean[] bools; TIntHashSet ts = new TIntHashSet(); HashSet<Integer> boxed = new HashSet<>(); Obj[] direct; HashMap<Integer, Obj> hm = new HashMap<>(); TIntObjectHashMap<Obj> tm = new TIntObjectHashMap<>(); ConcurrentHashMap<Integer, Obj> chm = new ConcurrentHashMap<>(); TreeMap<Integer, Obj> tree = new TreeMap<>(); HashMap<String, Obj> smap = new HashMap<>(); long mask;
    @Setup public void setup() {
        Obj[] t = Obj.pick(2 * n, 1, 11); Random r = new Random(2); hs = new HashSet<>(); ihs = Collections.newSetFromMap(new IdentityHashMap<>()); ihm = new IdentityHashMap<>(); words = new long[(2 * n + 63) >> 6]; bools = new boolean[2 * n]; direct = new Obj[2 * n];
        for (int i = 0; i < n; i++) { Obj o = t[i]; hs.add(o); ihs.add(o); ihm.put(o, o); bs.set(o.id); words[o.id >> 6] |= 1L << o.id; bools[o.id] = true; ts.add(o.id); boxed.add(o.id); direct[o.id] = o; hm.put(o.id, o); tm.put(o.id, o); chm.put(o.id, o); tree.put(o.id, o); smap.put("k" + o.id, o); o.mark = frame; if (i < 32) mask |= 1L << i; }
        for (int i = 0; i < 1024; i++) q[i] = t[r.nextInt(2 * n)];
    }
    int nx() { return k = (k + 1) & 1023; }
    public void reset() { k = 0; }
    @Benchmark @Same("s") public boolean set_hashSet() { return hs.contains(q[nx()]); }
    @Benchmark @Same("s") public boolean set_identitySetFromMap() { return ihs.contains(q[nx()]); }
    @Benchmark @Same("s") public boolean set_identityHashMap() { return ihm.containsKey(q[nx()]); }
    @Benchmark @Same("s") public boolean set_bitSet() { return bs.get(q[nx()].id); }
    @Benchmark @Same("s") public boolean set_longWords() { int id = q[nx()].id; return (words[id >> 6] & 1L << id) != 0; }
    @Benchmark public boolean set_longMask64() { return (mask >>> q[nx()].id & 1) != 0; }
    @Benchmark @Same("s") public boolean set_booleanArray() { return bools[q[nx()].id]; }
    @Benchmark @Same("s") public boolean set_stampField() { return q[nx()].mark == frame; }
    @Benchmark @Same("s") public boolean set_troveInt() { return ts.contains(q[nx()].id); }
    @Benchmark @Same("s") public boolean set_hashSetInteger() { return boxed.contains(q[nx()].id); }
    @Benchmark @Same("g") public int get_directArray() { Obj o = direct[q[nx()].id]; return o == null ? 0 : o.v; }
    @Benchmark @Same("g") public int get_hashMapInteger() { Obj o = hm.get(q[nx()].id); return o == null ? 0 : o.v; }
    @Benchmark @Same("g") public int get_trove() { Obj o = tm.get(q[nx()].id); return o == null ? 0 : o.v; }
    @Benchmark @Same("g") public int get_concurrent() { Obj o = chm.get(q[nx()].id); return o == null ? 0 : o.v; }
    @Benchmark @Same("g") public int get_treeMap() { Obj o = tree.get(q[nx()].id); return o == null ? 0 : o.v; }
    @Benchmark @Same("g") public int get_concatKey() { Obj o = smap.get("k" + q[nx()].id); return o == null ? 0 : o.v; }
}
