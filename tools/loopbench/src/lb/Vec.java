package lb;
import java.util.*; import java.util.concurrent.*; import jdk.incubator.vector.*;
import org.openjdk.jmh.annotations.*;
/** jdk.incubator.vector on the game's JRE (needs --add-modules=jdk.incubator.vector on the command line). */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS) @Fork(jvmArgsAppend = "--add-modules=jdk.incubator.vector")
public class Vec {
    static final VectorSpecies<Float> F = FloatVector.SPECIES_PREFERRED; static final VectorSpecies<Integer> I = IntVector.SPECIES_PREFERRED;
    @Param({"16", "100", "1000", "10000"}) public int n; float[] x, y; int[] a;
    @Setup public void setup() { Random r = new Random(1); x = new float[n]; y = new float[n]; a = new int[n]; for (int i = 0; i < n; i++) { x[i] = r.nextFloat() * 200; y[i] = r.nextFloat() * 200; a[i] = r.nextInt(1000); } }
    @Benchmark @Same("i") public int sumInt_loop() { int s = 0; for (int v : a) s += v; return s; }
    @Benchmark @Same("i") public int sumInt_vector() { int i = 0, b = I.loopBound(n); IntVector s = IntVector.zero(I); for (; i < b; i += I.length()) s = s.add(IntVector.fromArray(I, a, i)); int t = s.reduceLanes(VectorOperators.ADD); for (; i < n; i++) t += a[i]; return t; }
    @Benchmark public float sumFloat_loop() { float s = 0; for (float v : x) s += v; return s; }
    @Benchmark public float sumFloat_vector() { int i = 0, b = F.loopBound(n); FloatVector s = FloatVector.zero(F); for (; i < b; i += F.length()) s = s.add(FloatVector.fromArray(F, x, i)); float t = s.reduceLanes(VectorOperators.ADD); for (; i < n; i++) t += x[i]; return t; }
    @Benchmark @Same("c") public int countNear_loop() { int c = 0; for (int i = 0; i < n; i++) { float dx = x[i] - 90, dy = y[i] - 80; if (dx * dx + dy * dy < 2500) c++; } return c; }
    @Benchmark @Same("c") public int countNear_vector() { int i = 0, b = F.loopBound(n), c = 0; for (; i < b; i += F.length()) { FloatVector dx = FloatVector.fromArray(F, x, i).sub(90), dy = FloatVector.fromArray(F, y, i).sub(80); c += dx.mul(dx).add(dy.mul(dy)).compare(VectorOperators.LT, 2500f).trueCount(); } for (; i < n; i++) { float dx = x[i] - 90, dy = y[i] - 80; if (dx * dx + dy * dy < 2500) c++; } return c; }
    @Benchmark @Same("m") public float min_loop() { float m = Float.MAX_VALUE; for (float v : x) m = Math.min(m, v); return m; }
    @Benchmark @Same("m") public float min_vector() { int i = 0, b = F.loopBound(n); FloatVector s = FloatVector.broadcast(F, Float.MAX_VALUE); for (; i < b; i += F.length()) s = s.min(FloatVector.fromArray(F, x, i)); float t = s.reduceLanes(VectorOperators.MIN); for (; i < n; i++) t = Math.min(t, x[i]); return t; }
}
