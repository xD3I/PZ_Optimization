package lb;
import java.util.*; import java.util.concurrent.*;
import org.openjdk.jmh.annotations.*;
/** Tree walks. depth 5: full 4-ary tree (1365 nodes); depth 50 / 1000: a spine with 3 leaves per spine node. And parent chains of that depth. */
@State(Scope.Thread) @BenchmarkMode(Mode.AverageTime) @OutputTimeUnit(TimeUnit.NANOSECONDS)
public class Rec {
    @Param({"5", "50", "1000"}) public int depth;
    static final class Node { int v, idxInParent, depth; Node parent; final ArrayList<Node> kids = new ArrayList<>(); long a, b, c; }
    Node root, deepest; int count; ArrayDeque<Node> dq = new ArrayDeque<>(); Node[] st = new Node[16]; Node[] flat; int[] flatParent; int[] world;
    Node mk(Node p, Random r) { Node n = new Node(); n.v = r.nextInt(100); n.parent = p; count++; if (p != null) { n.idxInParent = p.kids.size(); n.depth = p.depth + 1; p.kids.add(n); } return n; }
    void full(Node p, int d, Random r) { if (d == 0) return; for (int i = 0; i < 4; i++) full(mk(p, r), d - 1, r); }
    @Setup public void setup() { Random r = new Random(1); root = mk(null, r); if (depth == 5) full(root, 5, r); else { Node p = root; for (int i = 0; i < depth; i++) { mk(p, r); mk(p, r); Node q = mk(p, r); mk(p, r); p = q; } }
        deepest = root; while (!deepest.kids.isEmpty()) deepest = deepest.kids.get(deepest.kids.size() > 2 ? 2 : 0); ArrayList<Node> l = new ArrayList<>(); pre(root, l); flat = l.toArray(new Node[0]); IdentityHashMap<Node, Integer> ix = new IdentityHashMap<>(); for (int i = 0; i < flat.length; i++) ix.put(flat[i], i); flatParent = new int[flat.length]; for (int i = 0; i < flat.length; i++) flatParent[i] = flat[i].parent == null ? -1 : ix.get(flat[i].parent); world = new int[flat.length]; }
    static void pre(Node n, ArrayList<Node> l) { l.add(n); for (Node k : n.kids) pre(k, l); }
    static int sum(Node n) { int s = n.v; for (int i = 0; i < n.kids.size(); i++) s += sum(n.kids.get(i)); return s; }
    static int sumFe(Node n) { int s = n.v; for (Node k : n.kids) s += sumFe(k); return s; }
    @Benchmark @Same("d") public int dfs_recursion() { return sum(root); }
    @Benchmark @Same("d") public int dfs_recursionForeach() { return sumFe(root); }
    @Benchmark @Same("d") public int dfs_newArrayDeque() { ArrayDeque<Node> d = new ArrayDeque<>(); d.push(root); int s = 0; while (!d.isEmpty()) { Node n = d.pop(); s += n.v; for (int i = n.kids.size() - 1; i >= 0; i--) d.push(n.kids.get(i)); } return s; }
    @Benchmark @Same("d") public int dfs_reusedArrayDeque() { ArrayDeque<Node> d = dq; d.push(root); int s = 0; while (!d.isEmpty()) { Node n = d.pop(); s += n.v; for (int i = n.kids.size() - 1; i >= 0; i--) d.push(n.kids.get(i)); } return s; }
    @Benchmark @Same("d") public int dfs_reusedArrayStack() { Node[] t = st; int sp = 0, s = 0; t[sp++] = root; while (sp > 0) { Node n = t[--sp]; s += n.v; ArrayList<Node> k = n.kids; int m = k.size(); if (sp + m > t.length) st = t = Arrays.copyOf(t, Math.max(sp + m, t.length * 2)); for (int i = m - 1; i >= 0; i--) t[sp++] = k.get(i); } return s; }
    @Benchmark @Same("d") public int dfs_parentPointers() { Node n = root; int s = 0; while (true) { s += n.v; if (!n.kids.isEmpty()) { n = n.kids.get(0); continue; } while (true) { Node p = n.parent; if (p == null) return s; int j = n.idxInParent + 1; if (j < p.kids.size()) { n = p.kids.get(j); break; } n = p; } } }
    @Benchmark @Same("d") public int dfs_flattenedOrder() { int s = 0; for (Node n : flat) s += n.v; return s; }
    static int acc(Node n, int p) { int w = p + n.v, s = w; for (int i = 0; i < n.kids.size(); i++) s += acc(n.kids.get(i), w); return s; }
    @Benchmark @Same("w") public int inherit_recursion() { return acc(root, 0); }
    @Benchmark @Same("w") public int inherit_flatParentIndex() { int s = 0; int[] w = world, p = flatParent; Node[] f = flat; s = w[0] = f[0].v; for (int i = 1; i < f.length; i++) s += w[i] = w[p[i]] + f[i].v; return s; }
    static int up(Node n) { return n == null ? 0 : n.v + up(n.parent); }
    static Node rootT(Node n) { return n.parent == null ? n : rootT(n.parent); }
    @Benchmark @Same("c") public int chain_recursion() { return up(deepest); }
    @Benchmark @Same("c") public int chain_loop() { int s = 0; for (Node n = deepest; n != null; n = n.parent) s += n.v; return s; }
    @Benchmark @Same("t") public int chainRoot_tailRecursion() { return rootT(deepest).v; }
    @Benchmark @Same("t") public int chainRoot_loop() { Node n = deepest; while (n.parent != null) n = n.parent; return n.v; }
}
