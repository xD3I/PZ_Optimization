package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Arithmetic per element over 1000 values. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Num {
    static final int N = 1000; float[] x = new float[N], y = new float[N], o = new float[N]; int[] a = new int[N], b = new int[N], d = new int[N]; float div = 8f; int idiv = 10; float px = 50, py = 60, rad = 30; float[] sinT = new float[4096];
    @Setup public void setup() { Random r = new Random(1); for (int i = 0; i < N; i++) { x[i] = r.nextFloat() * 200 - 50; y[i] = r.nextFloat() * 200; a[i] = r.nextInt(100000); } for (int i = 0; i < 4096; i++) sinT[i] = (float) Math.sin(i * Math.PI * 2 / 4096); }
    static int ff(float v) { int i = (int) v; return v < (float) i ? i - 1 : i; }
    @Benchmark @Same("d") public int dist_powSqrt() { int c = 0; for (int i = 0; i < N; i++) if ((float) Math.sqrt(Math.pow(x[i] - px, 2.0) + Math.pow(y[i] - py, 2.0)) < rad) c++; return c; }
    @Benchmark @Same("d") public int dist_mulSqrt() { int c = 0; for (int i = 0; i < N; i++) { float dx = x[i] - px, dy = y[i] - py; if ((float) Math.sqrt(dx * dx + dy * dy) < rad) c++; } return c; }
    @Benchmark @Same("d") public int dist_squared() { int c = 0; float r2 = rad * rad; for (int i = 0; i < N; i++) { float dx = x[i] - px, dy = y[i] - py; if (dx * dx + dy * dy < r2) c++; } return c; }
    @Benchmark public float store_distSqrt() { for (int i = 0; i < N; i++) { float dx = x[i] - px, dy = y[i] - py; o[i] = (float) Math.sqrt(dx * dx + dy * dy); } return o[3]; }
    @Benchmark public float store_distPow() { for (int i = 0; i < N; i++) o[i] = (float) Math.sqrt(Math.pow(x[i] - px, 2.0) + Math.pow(y[i] - py, 2.0)); return o[3]; }
    @Benchmark public float store_distSq() { for (int i = 0; i < N; i++) { float dx = x[i] - px, dy = y[i] - py; o[i] = dx * dx + dy * dy; } return o[3]; }
    @Benchmark public float pow_2() { float s = 0; for (int i = 0; i < N; i++) s += (float) Math.pow(y[i], 2.0); return s; }
    @Benchmark public float pow_2mul() { float s = 0; for (int i = 0; i < N; i++) s += y[i] * y[i]; return s; }
    @Benchmark public float pow_3() { float s = 0; for (int i = 0; i < N; i++) s += (float) Math.pow(y[i], 3.0); return s; }
    @Benchmark public float pow_3mul() { float s = 0; for (int i = 0; i < N; i++) { float v = y[i]; s += v * v * v; } return s; }
    @Benchmark public float pow_half() { float s = 0; for (int i = 0; i < N; i++) s += (float) Math.pow(y[i], 0.5); return s; }
    @Benchmark public float pow_1_5() { float s = 0; for (int i = 0; i < N; i++) s += (float) Math.pow(y[i], 1.5); return s; }
    @Benchmark public float div_variable() { for (int i = 0; i < N; i++) o[i] = x[i] / div; return o[3]; }
    @Benchmark public float div_reciprocal() { float r = 1f / div; for (int i = 0; i < N; i++) o[i] = x[i] * r; return o[3]; }
    @Benchmark @Same("f") public int floor_mathFloor() { int s = 0; for (int i = 0; i < N; i++) s += (int) Math.floor(x[i]); return s; }
    @Benchmark @Same("f") public int floor_fastfloor() { int s = 0; for (int i = 0; i < N; i++) s += ff(x[i]); return s; }
    @Benchmark public int floor_cast() { int s = 0; for (int i = 0; i < N; i++) s += (int) x[i]; return s; }
    @Benchmark @Same("c") public int chunk_floatDivFloor() { int s = 0; for (int i = 0; i < N; i++) s += ff((float) a[i] / 8f); return s; }
    @Benchmark @Same("c") public int chunk_intDiv() { int s = 0; for (int i = 0; i < N; i++) s += a[i] / 8; return s; }
    @Benchmark @Same("c") public int chunk_floorDiv() { int s = 0; for (int i = 0; i < N; i++) s += Math.floorDiv(a[i], 8); return s; }
    @Benchmark @Same("c") public int chunk_shift() { int s = 0; for (int i = 0; i < N; i++) s += a[i] >> 3; return s; }
    @Benchmark @Same("m8") public int mod8_percent() { int s = 0; for (int i = 0; i < N; i++) s += a[i] % 8; return s; }
    @Benchmark @Same("m8") public int mod8_mask() { int s = 0; for (int i = 0; i < N; i++) s += a[i] & 7; return s; }
    @Benchmark @Same("m10") public int mod10_constant() { int s = 0; for (int i = 0; i < N; i++) s += a[i] % 10; return s; }
    @Benchmark @Same("m10") public int mod10_variable() { int s = 0; for (int i = 0; i < N; i++) s += a[i] % idiv; return s; }
    @Benchmark public float sin_math() { float s = 0; for (int i = 0; i < N; i++) s += (float) Math.sin(x[i]); return s; }
    @Benchmark public float sin_table() { float s = 0; float[] t = sinT; for (int i = 0; i < N; i++) s += t[(int) (x[i] * 651.8986f) & 4095]; return s; }
    @Benchmark public double atan2_math() { double s = 0; for (int i = 0; i < N; i++) s += Math.atan2(y[i], x[i]); return s; }
    @Benchmark @Same("mx") public float max_mathMax() { float m = -1e9f; for (int i = 0; i < N; i++) m = Math.max(m, x[i]); return m; }
    @Benchmark @Same("mx") public float max_if() { float m = -1e9f; for (int i = 0; i < N; i++) if (x[i] > m) m = x[i]; return m; }
    @Benchmark @Same("sum") public float sumFloat() { float s = 0; for (int i = 0; i < N; i++) s += x[i]; return s; }
    @Benchmark public float sumFloat_4acc() { float s = 0, t = 0, u = 0, v = 0; for (int i = 0; i + 3 < N; i += 4) { s += x[i]; t += x[i + 1]; u += x[i + 2]; v += x[i + 3]; } return s + t + u + v; }
    @Benchmark public double sumDouble() { double s = 0; for (int i = 0; i < N; i++) s += x[i]; return s; }
}
