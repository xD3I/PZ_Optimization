import java.io.*;
import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;

/**
 * Loops that call methods which loop themselves (nesting no single method shows). Usage: java HiddenNesting.java <jar> <classes dir or -> <out dir>.
 * Classes of the dir replace the jar's. Writes hidden-nesting.tsv (loop method, line, callee, callee depth, kind) and helpers.tsv
 * (callee with a loop, number of loops that call it, search = it returns from inside its loop). Calls resolve to the named owner or its
 * superclasses; overriding subclasses are not followed, so depths are a lower bound.
 */
public class HiddenNesting {
    record Call(String to, int depth, int line) {}
    static class M { String id; int own; boolean search; List<Call> calls = new ArrayList<>(); int deep = -1; }
    static Map<String, M> ms = new HashMap<>(); static Map<String, String> sup = new HashMap<>();

    static void add(byte[] b) {
        ClassModel c = ClassFile.of().parse(b); String cn = c.thisClass().asInternalName();
        ms.keySet().removeIf(k -> false); c.superclass().ifPresent(s -> sup.put(cn, s.asInternalName()));
        for (MethodModel m : c.methods()) {
            if (m.code().isEmpty()) continue; CodeModel code = m.code().get(); Map<Label, Integer> at = new HashMap<>(); List<int[]> br = new ArrayList<>(); int bci = 0;
            for (CodeElement x : code) { if (x instanceof LabelTarget t) at.put(t.label(), bci); else if (x instanceof Instruction i) { if (i instanceof BranchInstruction q && at.containsKey(q.target())) br.add(new int[]{at.get(q.target()), bci}); bci += i.sizeInBytes(); } }
            Map<Integer, Integer> loops = new TreeMap<>(); for (int[] q : br) loops.merge(q[0], q[1], Math::max);
            M r = new M(); r.id = cn + "." + m.methodName().stringValue() + m.methodType().stringValue(); bci = 0; int line = 0;
            for (CodeElement x : code) {
                if (x instanceof LineNumber l) line = l.line(); else if (x instanceof Instruction i) {
                    int d = 0; for (var e : loops.entrySet()) if (bci >= e.getKey() && bci <= e.getValue()) d++; r.own = Math.max(r.own, d);
                    if (d > 0 && i instanceof ReturnInstruction) r.search = true;
                    if (i instanceof InvokeInstruction v) r.calls.add(new Call(v.owner().asInternalName() + "." + v.name().stringValue() + v.type().stringValue(), d, line));
                    bci += i.sizeInBytes();
                }
            }
            // an early return is compiled after the last back branch: a loop whose exit leads to two or more returns counts as a search
            long rets = code.elementStream().filter(x -> x instanceof ReturnInstruction).count(); if (r.own > 0 && rets > 1) r.search = true;
            ms.put(r.id, r);
        }
    }
    static M find(String to) { int dot = to.indexOf('.'); String o = to.substring(0, dot), r = to.substring(dot); while (o != null) { M m = ms.get(o + r); if (m != null) return m; o = sup.get(o); } return null; }
    static int deep(M m, Set<M> on) {
        if (m.deep >= 0) return m.deep; if (on.size() > 60 || !on.add(m)) return m.own; int d = m.own;
        for (Call c : m.calls) { M t = find(c.to); if (t != null && !on.contains(t)) d = Math.max(d, c.depth + deep(t, on)); }
        on.remove(m); if (on.isEmpty() || d == m.own) m.deep = d; return d;
    }
    public static void main(String[] a) throws Exception {
        String rx = "(zombie|se|fmod|astar|N3D|pzopt)/.*";
        try (JarFile j = new JarFile(a[0])) { for (JarEntry e : Collections.list(j.entries())) if (e.getName().endsWith(".class") && e.getName().matches(rx)) add(j.getInputStream(e).readAllBytes()); }
        if (!a[1].equals("-")) { Path root = Path.of(a[1]); try (var s = Files.walk(root)) { for (Path p : (Iterable<Path>) s::iterator) if (p.toString().endsWith(".class") && root.relativize(p).toString().matches(rx)) add(Files.readAllBytes(p)); } }
        Map<String, Set<String>> by = new HashMap<>(); int n = 0;
        try (PrintWriter w = new PrintWriter(Path.of(a[2], "hidden-nesting.tsv").toFile())) {
            for (M m : ms.values()) for (Call c : m.calls) { if (c.depth == 0) continue; M t = find(c.to); if (t == null || t.own == 0) continue; n++;
                w.println(m.id + "\t" + c.line + "\t" + t.id + "\t" + t.own + "\t" + (t.search ? "search" : "pass")); by.computeIfAbsent(t.id, k -> new TreeSet<>()).add(m.id + ":" + c.line); }
        }
        try (PrintWriter w = new PrintWriter(Path.of(a[2], "helpers.tsv").toFile())) { by.entrySet().stream().sorted((x, y) -> y.getValue().size() - x.getValue().size()).forEach(e -> w.println(e.getValue().size() + "\t" + (ms.get(e.getKey()).search ? "search" : "pass") + "\t" + ms.get(e.getKey()).own + "\t" + e.getKey() + "\t" + String.join(" ", e.getValue().stream().limit(6).toList()))); }
        System.out.println("methods " + ms.size() + ", calls from inside a loop to a method that loops: " + n + ", such helpers: " + by.size());
    }
}
