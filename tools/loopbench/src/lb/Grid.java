package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Walks over the loaded squares (13x13 chunks of 8x8, one level) and plain 2D arrays. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Grid {
    static final int C = 13, W = C * 8, M = 512;
    static final class Sq { int v; int x, y; long a, b, c, d, e; final Sq[] nav = new Sq[8]; Sq s, e1; } static final class Chunk { Sq[][] squares = new Sq[4][]; int minLevel = 0, maxLevel = 3; Sq get(int x, int y, int z) { if (x < 0 || x >= 8 || y < 0 || y >= 8 || z > maxLevel || z < minLevel) return null; int zz = z - minLevel; if (zz >= squares.length || zz < 0) return null; return squares[zz][y * 8 + x]; } }
    static final class CMap { Chunk[] chunks = new Chunk[C * C]; boolean ignore; int wx = 100, wy = 200; int minX() { return (wx - C / 2) * 8; } int minY() { return (wy - C / 2) * 8; } Sq direct(int x, int y, int z) { Chunk c = chunks[(y / 8) * C + x / 8]; return c == null ? null : c.get(x % 8, y % 8, z); } }
    CMap[] maps = new CMap[4]; int players = 1; int[][] m2 = new int[M][M], t2 = new int[M][M]; int[] m1 = new int[M * M];
    @Setup public void setup() { CMap m = maps[0] = new CMap(); Random r = new Random(1); List<Integer> o = new ArrayList<>(); for (int i = 0; i < C * C; i++) o.add(i); Collections.shuffle(o, r);
        for (int i : o) { Chunk c = m.chunks[i] = new Chunk(); for (int z = 0; z < 4; z++) { c.squares[z] = new Sq[64]; for (int j = 0; j < 64; j++) { Sq q = c.squares[z][j] = new Sq(); q.v = r.nextInt(100); q.x = m.minX() + (i % C) * 8 + j % 8; q.y = m.minY() + (i / C) * 8 + j / 8; } } }
        int[] dx = {0, 1, 1, 1, 0, -1, -1, -1}, dy = {-1, -1, 0, 1, 1, 1, 0, -1}; for (int y = 0; y < W; y++) for (int x = 0; x < W; x++) { Sq q = m.direct(x, y, 1); for (int d = 0; d < 8; d++) { int X = x + dx[d], Y = y + dy[d]; if (X >= 0 && Y >= 0 && X < W && Y < W) q.nav[d] = m.direct(X, Y, 1); } q.s = q.nav[4]; q.e1 = q.nav[2]; }
        for (int i = 0; i < M; i++) for (int j = 0; j < M; j++) m1[i * M + j] = m2[i][j] = r.nextInt(100); }
    /** shape of IsoCell.getGridSquare(int,int,int) */
    Sq get(int x, int y, int z) { for (int n = 0; n < players; n++) { CMap m = maps[n]; if (m.ignore) continue; int X = x - m.minX(), Y = y - m.minY(); Sq q; if (z > 31 || z < -32 || X < 0 || X >= W || Y < 0 || Y >= W || (q = m.direct(X, Y, z)) == null) continue; return q; } return null; }
    @Benchmark @Same("a") public int area_getXthenY() { int s = 0, x0 = maps[0].minX(), y0 = maps[0].minY(); for (int x = x0; x < x0 + W; x++) for (int y = y0; y < y0 + W; y++) { Sq q = get(x, y, 1); if (q != null) s += q.v; } return s; }
    @Benchmark @Same("a") public int area_getYthenX() { int s = 0, x0 = maps[0].minX(), y0 = maps[0].minY(); for (int y = y0; y < y0 + W; y++) for (int x = x0; x < x0 + W; x++) { Sq q = get(x, y, 1); if (q != null) s += q.v; } return s; }
    @Benchmark @Same("a") public int area_chunkGet() { int s = 0; for (Chunk c : maps[0].chunks) { if (c == null) continue; for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) { Sq q = c.get(x, y, 1); if (q != null) s += q.v; } } return s; }
    @Benchmark @Same("a") public int area_chunkArray() { int s = 0; for (Chunk c : maps[0].chunks) { if (c == null) continue; Sq[] a = c.squares[1 - c.minLevel]; for (int i = 0; i < a.length; i++) { Sq q = a[i]; if (q != null) s += q.v; } } return s; }
    @Benchmark @Same("a") public int area_navPointers() { int s = 0; for (Sq r = get(maps[0].minX(), maps[0].minY(), 1); r != null; r = r.s) for (Sq q = r; q != null; q = q.e1) s += q.v; return s; }
    @Benchmark @Same("n") public int neighbours_get() { int s = 0; Sq c = get(maps[0].minX() + 50, maps[0].minY() + 47, 1); for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) { if (dx == 0 && dy == 0) continue; Sq q = get(c.x + dx, c.y + dy, 1); if (q != null) s += q.v; } return s; }
    @Benchmark @Same("n") public int neighbours_nav() { int s = 0; Sq c = get(maps[0].minX() + 50, maps[0].minY() + 47, 1); for (Sq q : c.nav) if (q != null) s += q.v; return s; }
    @Benchmark @Same("m") public int matrix_rowMajor() { int s = 0; for (int i = 0; i < M; i++) for (int j = 0; j < M; j++) s += m2[i][j]; return s; }
    @Benchmark @Same("m") public int matrix_colMajor() { int s = 0; for (int j = 0; j < M; j++) for (int i = 0; i < M; i++) s += m2[i][j]; return s; }
    @Benchmark @Same("m") public int matrix_rowLocal() { int s = 0; for (int[] row : m2) for (int x : row) s += x; return s; }
    @Benchmark @Same("m") public int matrix_flat2d() { int s = 0; int[] a = m1; for (int i = 0; i < M; i++) for (int j = 0; j < M; j++) s += a[i * M + j]; return s; }
    @Benchmark @Same("m") public int matrix_flat1d() { int s = 0; for (int x : m1) s += x; return s; }
    @Benchmark public int transpose_naive() { int[][] a = m2, b = t2; for (int i = 0; i < M; i++) for (int j = 0; j < M; j++) b[j][i] = a[i][j]; return b[3][4]; }
    @Benchmark public int transpose_tiled16() { int[][] a = m2, b = t2; for (int I = 0; I < M; I += 16) for (int J = 0; J < M; J += 16) for (int i = I; i < I + 16; i++) { int[] r = a[i]; for (int j = J; j < J + 16; j++) b[j][i] = r[j]; } return b[3][4]; }
}
