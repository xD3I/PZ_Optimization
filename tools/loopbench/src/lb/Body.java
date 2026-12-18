package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*; import org.openjdk.jmh.infra.Blackhole;
/** What the loop body does to the loop: opaque calls, field accumulators, invariant chains, try, allocation, boxing. n = 1000. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Body {
    static final int N = 1000;
    public static World inst; public static class World { public Cell cell; public Cell getCell() { return cell; } } public static class Cell { public Map1[] maps = new Map1[4]; public int count; public Map1 getMap(int i) { return maps[i]; } } public static class Map1 { public int stride, minX; public int getMinX() { return (minX - stride / 2) * 8; } }
    ArrayList<Obj> al; int[] a, b, c; float[] f; int sum; boolean mode; volatile int vol = 3; Obj[] objs; static int sink; Vec2 tmp = new Vec2();
    HashMap<Integer, Obj> hm = new HashMap<>(); ArrayList<int[]> keep = new ArrayList<>();
    static final class Vec2 { float x, y; Vec2 set(float a, float b) { x = a; y = b; return this; } }
    @Setup public void setup() { objs = Obj.pick(N, 1, 3); al = new ArrayList<>(Arrays.asList(objs)); a = new int[N]; b = new int[N]; c = new int[N]; f = new float[N]; Random r = new Random(5); for (int i = 0; i < N; i++) { a[i] = r.nextInt(100); b[i] = r.nextInt(100); f[i] = r.nextFloat(); hm.put(i, objs[i]); } inst = new World(); inst.cell = new Cell(); inst.cell.count = N; inst.cell.maps[0] = new Map1(); inst.cell.maps[0].stride = 13; inst.cell.maps[0].minX = 900; }
    @CompilerControl(CompilerControl.Mode.DONT_INLINE) static int opaque(int x) { return x + 1; }
    @CompilerControl(CompilerControl.Mode.DONT_INLINE) static float opaqueV(Vec2 v) { return v.x + v.y; }
    @CompilerControl(CompilerControl.Mode.DONT_INLINE) static int varargs(Object... o) { return o.length; }
    @CompilerControl(CompilerControl.Mode.DONT_INLINE) static int noVarargs(Object o, Object p) { return 2; }
    @Benchmark @Same("op") public int opaqueCall_sizeCond() { int s = 0; for (int i = 0; i < al.size(); i++) s += opaque(al.get(i).v); return s; }
    @Benchmark @Same("op") public int opaqueCall_hoisted() { ArrayList<Obj> l = al; int s = 0; for (int i = 0, m = l.size(); i < m; i++) s += opaque(l.get(i).v); return s; }
    @Benchmark @Same("op") public int opaqueCall_foreach() { int s = 0; for (Obj o : al) s += opaque(o.v); return s; }
    @Benchmark @Same("op") public int opaqueCall_rawArray() { Obj[] t = objs; int s = 0; for (int i = 0; i < t.length; i++) s += opaque(t[i].v); return s; }
    @Benchmark public int accum_field() { sum = 0; for (int i = 0; i < a.length; i++) sum += a[i]; return sum; }
    @Benchmark public int accum_local() { int s = 0; for (int i = 0; i < a.length; i++) s += a[i]; return sum = s; }
    @Benchmark @Same("ch") public int chain_inLoop() { int s = 0; for (int i = 0; i < inst.getCell().count; i++) s += a[i] + inst.getCell().getMap(0).getMinX(); return s; }
    @Benchmark @Same("ch") public int chain_hoisted() { int s = 0, mx = inst.getCell().getMap(0).getMinX(); for (int i = 0, m = inst.getCell().count; i < m; i++) s += a[i] + mx; return s; }
    @Benchmark @Same("cho") public int chainOpaque_inLoop() { int s = 0; for (int i = 0; i < inst.getCell().count; i++) s += opaque(a[i]) + inst.getCell().getMap(0).getMinX(); return s; }
    @Benchmark @Same("cho") public int chainOpaque_hoisted() { int[] t = a; int s = 0, mx = inst.getCell().getMap(0).getMinX(); for (int i = 0, m = inst.getCell().count; i < m; i++) s += opaque(t[i]) + mx; return s; }
    @Benchmark @Same("vo") public int volatile_inLoop() { int s = 0; for (int i = 0; i < a.length; i++) s += a[i] * vol; return s; }
    @Benchmark @Same("vo") public int volatile_hoisted() { int s = 0, v = vol; for (int i = 0; i < a.length; i++) s += a[i] * v; return s; }
    @Benchmark @Same("tr") public int try_inside() { int s = 0; for (int i = 0; i < al.size(); i++) { try { s += al.get(i).v; } catch (RuntimeException e) { sink++; } } return s; }
    @Benchmark @Same("tr") public int try_outside() { int s = 0; try { for (int i = 0; i < al.size(); i++) s += al.get(i).v; } catch (RuntimeException e) { sink++; } return s; }
    @Benchmark public int unswitch_inside() { for (int i = 0; i < a.length; i++) { if (mode) c[i] = a[i] + b[i]; else c[i] = a[i] - b[i]; } return c[7]; }
    @Benchmark public int unswitch_split() { int[] x = a, y = b, z = c; int m = Math.min(x.length, Math.min(y.length, z.length)); if (mode) for (int i = 0; i < m; i++) z[i] = x[i] + y[i]; else for (int i = 0; i < m; i++) z[i] = x[i] - y[i]; return z[7]; }
    @Benchmark @Same("fu") public int fusion_twoLoops() { int s = 0, t = 0; for (int i = 0; i < al.size(); i++) s += al.get(i).v; for (int i = 0; i < al.size(); i++) t += al.get(i).x; return s + t; }
    @Benchmark @Same("fu") public int fusion_oneLoop() { int s = 0, t = 0; for (int i = 0, m = al.size(); i < m; i++) { Obj o = al.get(i); s += o.v; t += o.x; } return s + t; }
    @Benchmark @Same("mp") public int map_containsThenGet() { int s = 0; for (int i = 0; i < N; i++) if (hm.containsKey(a[i])) s += hm.get(a[i]).v; return s; }
    @Benchmark @Same("mp") public int map_getOnce() { int s = 0; for (int i = 0; i < N; i++) { Obj o = hm.get(a[i]); if (o != null) s += o.v; } return s; }
    @Benchmark @Same("te") public float temp_newInlined() { float s = 0; for (int i = 0; i < N; i++) { Vec2 v = new Vec2(); v.set(f[i], 1); s += v.x + v.y; } return s; }
    @Benchmark @Same("te") public float temp_newEscapes() { float s = 0; for (int i = 0; i < N; i++) { Vec2 v = new Vec2(); v.set(f[i], 1); s += opaqueV(v); } return s; }
    @Benchmark @Same("te") public float temp_reusedEscapes() { float s = 0; Vec2 v = tmp; for (int i = 0; i < N; i++) { v.set(f[i], 1); s += opaqueV(v); } return s; }
    @Benchmark @Same("va") public int varargs_call() { int s = 0; for (int i = 0; i < N; i++) s += varargs(objs[i], this); return s; }
    @Benchmark @Same("va") public int varargs_fixedArity() { int s = 0; for (int i = 0; i < N; i++) s += noVarargs(objs[i], this); return s; }
    @Benchmark @Same("fi") public int filter_cheapLast() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) { Obj o = al.get(i); if (Math.sin(o.fx) > -2 && o.flag) s += o.v; } return s; }
    @Benchmark @Same("fi") public int filter_cheapFirst() { int s = 0; for (int i = 0, m = al.size(); i < m; i++) { Obj o = al.get(i); if (o.flag && Math.sin(o.fx) > -2) s += o.v; } return s; }
    @Benchmark @Same("br") public int branch_if() { int s = 0; int[] t = a; for (int i = 0; i < t.length; i++) if (t[i] > 50) s += t[i]; return s; }
    @Benchmark @Same("br") public int branch_ternaryMask() { int s = 0; int[] t = a; for (int i = 0; i < t.length; i++) s += t[i] > 50 ? t[i] : 0; return s; }
}
