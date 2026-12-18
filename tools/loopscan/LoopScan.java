import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.tools.*;

/**
 * Inventory of every loop and every recursive method in a source tree (javac's own parser + attribution).
 * Usage: java LoopScan.java <source root> <classpath jar> <out dir>
 * Writes loops.tsv, methods.tsv, recursion.tsv, files.tsv; prints a summary.
 */
public class LoopScan {
    static Trees trees;
    static javax.lang.model.util.Types types;
    static javax.lang.model.util.Elements elements;
    static PrintWriter loops, methods, files;
    static final Map<String, Integer> tally = new TreeMap<>();
    static final Map<String, Set<String>> calls = new HashMap<>();     // method -> resolved callees
    static final Map<String, String> where = new HashMap<>();          // method -> file:line
    static final Map<String, List<String>> overriders = new HashMap<>();// overridden -> overriders
    static long totalLines, totalLoops, totalMethods;

    static void count(String k) { tally.merge(k, 1, Integer::sum); }

    static final class Ctx { String key; int loops, depth, maxDepth, startLine, endLine; }
    static final class Loop {
        String kind, iter = "", bound = "", update = ""; int depth, line, endLine; String cost;
        Set<String> flags = new TreeSet<>(); Tree body; String var = "";
    }

    static String key(ExecutableElement e) {
        return elements.getBinaryName((TypeElement) e.getEnclosingElement()) + "." + e.getSimpleName()
            + e.getParameters().stream().map(p -> types.erasure(p.asType()).toString().replaceAll(".*\\.", "")).collect(Collectors.joining(",", "(", ")"));
    }
    static String clean(Object o) { String s = String.valueOf(o).replaceAll("\\s+", " "); return s.length() > 160 ? s.substring(0, 160) + "…" : s; }

    static final class V extends TreePathScanner<Void, Void> {
        final CompilationUnitTree cu; final String rel; final LineMap lm; final SourcePositions sp = trees.getSourcePositions();
        final Deque<Ctx> ctx = new ArrayDeque<>(); final Deque<Loop> stack = new ArrayDeque<>();
        V(CompilationUnitTree cu, String rel) { this.cu = cu; this.rel = rel; lm = cu.getLineMap(); }
        int line(Tree t) { long p = sp.getStartPosition(cu, t); return p < 0 ? 0 : (int) lm.getLineNumber(p); }
        int end(Tree t) { long p = sp.getEndPosition(cu, t); return p < 0 ? 0 : (int) lm.getLineNumber(p); }
        String type(Tree t) {
            TreePath p = TreePath.getPath(getCurrentPath(), t);
            if (p == null) p = new TreePath(getCurrentPath(), t);
            TypeMirror m = trees.getTypeMirror(p);
            if (m == null || m.getKind() == TypeKind.ERROR) return "?";
            if (m.getKind() == TypeKind.ARRAY) return "array";
            return types.erasure(m).toString();
        }
        @Override public Void visitMethod(MethodTree t, Void v) {
            Element e = trees.getElement(getCurrentPath());
            Ctx c = new Ctx(); c.startLine = line(t); c.endLine = end(t);
            c.key = e instanceof ExecutableElement x ? key(x) : rel + "#" + t.getName();
            where.put(c.key, rel + ":" + c.startLine);
            if (e instanceof ExecutableElement x && x.getEnclosingElement() instanceof TypeElement te) {
                for (TypeMirror s = te.getSuperclass(); s instanceof DeclaredType dt && s.getKind() == TypeKind.DECLARED; s = ((TypeElement) dt.asElement()).getSuperclass())
                    for (Element m : dt.asElement().getEnclosedElements())
                        if (m instanceof ExecutableElement sm && sm.getSimpleName().equals(x.getSimpleName()) && elements.overrides(x, sm, te))
                            overriders.computeIfAbsent(key(sm), k -> new ArrayList<>()).add(c.key);
            }
            ctx.push(c); Deque<Loop> saved = new ArrayDeque<>(stack); stack.clear();
            super.visitMethod(t, v);
            stack.clear(); stack.addAll(saved); ctx.pop(); totalMethods++;
            if (c.loops > 0) methods.println(c.loops + "\t" + c.maxDepth + "\t" + (c.endLine - c.startLine + 1) + "\t" + rel + ":" + c.startLine + "\t" + c.key);
            return null;
        }
        @Override public Void visitMethodInvocation(MethodInvocationTree t, Void v) {
            Element e = trees.getElement(getCurrentPath());
            String name = t.getMethodSelect() instanceof MemberSelectTree ms ? ms.getIdentifier().toString() : t.getMethodSelect().toString();
            boolean viaSuper = t.getMethodSelect() instanceof MemberSelectTree ms && ms.getExpression().toString().endsWith("super");
            if (e instanceof ExecutableElement x && !ctx.isEmpty() && !viaSuper && x.getEnclosingElement() instanceof TypeElement)
                calls.computeIfAbsent(ctx.peek().key, k -> new HashSet<>()).add(key(x));
            if (!stack.isEmpty()) {
                Loop l = stack.peek(); String owner = e instanceof ExecutableElement x ? x.getEnclosingElement().toString() : "?";
                boolean list = t.getMethodSelect() instanceof MemberSelectTree ms && isList(type(ms.getExpression()));
                boolean linked = t.getMethodSelect() instanceof MemberSelectTree ms2 && type(ms2.getExpression()).equals("java.util.LinkedList");
                int args = t.getArguments().size();
                if (list && (name.equals("contains") || name.equals("indexOf") || name.equals("lastIndexOf"))) l.flags.add("LIST_SEARCH_IN_LOOP");
                if (list && name.equals("remove") && args == 1) l.flags.add("LIST_REMOVE_IN_LOOP");
                if (list && name.equals("add") && args == 2) l.flags.add("LIST_INSERT_IN_LOOP");
                if (linked && name.equals("get")) l.flags.add("LINKEDLIST_GET");
                if (owner.equals("java.lang.Math") && (name.equals("sqrt") || name.equals("pow"))) l.flags.add("SQRT_POW");
                if (name.equals("sort")) l.flags.add("SORT_IN_LOOP");
                if (name.startsWith("equalsIgnoreCase") || name.equals("toLowerCase") || name.equals("toUpperCase")) l.flags.add("STRING_CASE");
                if (name.equals("keySet")) l.flags.add("KEYSET");
                if (name.equals("stream")) l.flags.add("STREAM_IN_LOOP");
            }
            return super.visitMethodInvocation(t, v);
        }
        static boolean isList(String t) { return t.equals("java.util.ArrayList") || t.equals("java.util.List") || t.equals("java.util.Stack") || t.equals("java.util.Vector") || t.equals("java.util.LinkedList") || t.equals("java.util.Collection") || t.equals("zombie.util.list.PZArrayList") || t.equals("java.util.Deque") || t.equals("java.util.ArrayDeque"); }
        @Override public Void visitNewClass(NewClassTree t, Void v) { if (!stack.isEmpty()) stack.peek().flags.add("ALLOC"); return super.visitNewClass(t, v); }
        @Override public Void visitCompoundAssignment(CompoundAssignmentTree t, Void v) {
            if (!stack.isEmpty() && t.getKind() == Tree.Kind.PLUS_ASSIGNMENT && type(t.getVariable()).equals("java.lang.String")) stack.peek().flags.add("STRING_CONCAT");
            return super.visitCompoundAssignment(t, v);
        }
        void enter(Loop l, Tree t, Runnable r) {
            l.line = line(t); l.endLine = end(t); l.depth = stack.size() + 1;
            if (!ctx.isEmpty()) { Ctx c = ctx.peek(); c.loops++; c.maxDepth = Math.max(c.maxDepth, l.depth); }
            shape(l);
            stack.push(l); r.run(); stack.pop();
            for (Loop o : stack) if (l.flags.contains("SORT_IN_LOOP")) o.flags.add("SORT_IN_LOOP");
            totalLoops++; count("kind " + l.kind); count("shape " + l.cost); count("depth " + Math.min(l.depth, 5));
            for (String f : l.flags) count("flag " + f);
            if (l.kind.equals("foreach") || l.kind.equals("iterator")) count("iter " + l.iter);
            loops.println(String.join("\t", rel + ":" + l.line, "" + (l.endLine - l.line + 1), "" + l.depth, l.kind, l.cost, l.iter, l.bound, String.join(",", l.flags), ctx.isEmpty() ? "<init>" : ctx.peek().key));
        }
        static StatementTree only(Tree b) { while (b instanceof BlockTree bt) { if (bt.getStatements().size() != 1) return null; b = bt.getStatements().get(0); } return b instanceof StatementTree s ? s : null; }
        void shape(Loop l) {
            boolean[] f = new boolean[6]; // 0 return/break out, 1 nested loop, 2 calls, 3 writes
            new TreeScanner<Void, Void>() {
                int inner;
                @Override public Void visitReturn(ReturnTree t, Void v) { f[0] = true; return super.visitReturn(t, v); }
                @Override public Void visitBreak(BreakTree t, Void v) { if (inner == 0 || t.getLabel() != null) f[0] = true; return null; }
                @Override public Void visitForLoop(ForLoopTree t, Void v) { f[1] = true; inner++; super.visitForLoop(t, v); inner--; return null; }
                @Override public Void visitEnhancedForLoop(EnhancedForLoopTree t, Void v) { f[1] = true; inner++; super.visitEnhancedForLoop(t, v); inner--; return null; }
                @Override public Void visitWhileLoop(WhileLoopTree t, Void v) { f[1] = true; inner++; super.visitWhileLoop(t, v); inner--; return null; }
                @Override public Void visitDoWhileLoop(DoWhileLoopTree t, Void v) { f[1] = true; inner++; super.visitDoWhileLoop(t, v); inner--; return null; }
                @Override public Void visitSwitch(SwitchTree t, Void v) { inner++; super.visitSwitch(t, v); inner--; return null; }
                @Override public Void visitLambdaExpression(LambdaExpressionTree t, Void v) { return null; }
                @Override public Void visitClass(ClassTree t, Void v) { return null; }
                @Override public Void visitMethodInvocation(MethodInvocationTree t, Void v) { f[2] = true; return super.visitMethodInvocation(t, v); }
            }.scan(l.body, null);
            StatementTree s = only(l.body); String text = s == null ? "" : s.toString();
            boolean constBound = l.bound.matches(".*(<|<=|>|>=|!=) ?-?[0-9]+[lLfF]?\\)?") && !l.update.isEmpty() || l.bound.matches(".*(<|<=) ?[A-Z][A-Za-z0-9_.]*\\.?[A-Z_0-9]{3,}");
            if (l.kind.equals("infinite")) l.cost = "infinite";
            else if (constBound) l.cost = f[1] ? "const-outer" : "const";
            else if (s instanceof ExpressionStatementTree && text.matches("(?s)[\\w.]+\\[\\w+( [+-] \\w+)?\\] = [\\w.]+\\[\\w+( [+-] \\w+)?\\];?")) l.cost = "copy";
            else if (s instanceof ExpressionStatementTree && text.matches("(?s)[\\w.]+\\[\\w+\\] = (-?[\\w.]+);?")) l.cost = "fill";
            else if (f[0] && !f[1] && s instanceof IfTree) l.cost = "search";
            else if (f[0] && !f[1]) l.cost = "search-like";
            else if (f[1]) l.cost = "nested-outer";
            else if (s instanceof ExpressionStatementTree e && e.getExpression() instanceof CompoundAssignmentTree) l.cost = "aggregate";
            else if (!f[2]) l.cost = "compute";
            else l.cost = "traverse";
        }
        @Override public Void visitForLoop(ForLoopTree t, Void v) {
            Loop l = new Loop(); l.body = t.getStatement(); String c = t.getCondition() == null ? "" : clean(t.getCondition());
            l.bound = c; l.update = clean(t.getUpdate()); l.kind = c.isEmpty() ? "infinite" : c.contains("hasNext") ? "iterator" : "for";
            if (t.getCondition() != null) for (String m : new String[] {".size()", ".length()", ".length", ".isEmpty()"}) if (c.contains(m)) { l.flags.add("BOUND" + m.replace("()", "")); break; }
            if (l.update.contains("++") && l.update.length() < 14 && t.getInitializer().size() == 1) l.var = t.getInitializer().get(0).toString();
            enter(l, t, () -> super.visitForLoop(t, v)); return null;
        }
        @Override public Void visitEnhancedForLoop(EnhancedForLoopTree t, Void v) {
            Loop l = new Loop(); l.kind = "foreach"; l.body = t.getStatement(); l.iter = type(t.getExpression()); l.bound = clean(t.getExpression());
            if (l.bound.endsWith(".keySet()") && t.getStatement().toString().contains(".get(" + t.getVariable().getName() + ")")) l.flags.add("KEYSET_THEN_GET");
            enter(l, t, () -> super.visitEnhancedForLoop(t, v)); return null;
        }
        @Override public Void visitWhileLoop(WhileLoopTree t, Void v) {
            Loop l = new Loop(); l.body = t.getStatement(); l.bound = clean(t.getCondition());
            l.kind = l.bound.equals("(true)") ? "infinite" : l.bound.contains("hasNext") ? "iterator" : "while";
            if (l.bound.contains("isEmpty") || l.bound.contains("size()")) l.flags.add("DRAIN");
            if (l.bound.contains("!= null")) l.flags.add("CHAIN");
            enter(l, t, () -> super.visitWhileLoop(t, v)); return null;
        }
        @Override public Void visitDoWhileLoop(DoWhileLoopTree t, Void v) {
            Loop l = new Loop(); l.kind = "do"; l.body = t.getStatement(); l.bound = clean(t.getCondition());
            enter(l, t, () -> super.visitDoWhileLoop(t, v)); return null;
        }
    }

    public static void main(String[] a) throws Exception {
        Path root = Path.of(a[0]).toRealPath(), out = Path.of(a[2]); Files.createDirectories(out);
        JavaCompiler jc = ToolProvider.getSystemJavaCompiler(); int[] errors = {0}; Map<String, Integer> errFiles = new HashMap<>();
        StandardJavaFileManager fm = jc.getStandardFileManager(null, null, StandardCharsets.UTF_8);
        List<File> src; try (Stream<Path> s = Files.walk(root)) { src = s.filter(p -> p.toString().endsWith(".java")).sorted().map(Path::toFile).toList(); }
        JavacTask task = (JavacTask) jc.getTask(null, fm, d -> { if (d.getKind() == Diagnostic.Kind.ERROR) { errors[0]++; if (d.getSource() != null) errFiles.merge(d.getSource().getName(), 1, Integer::sum); } },
            List.of("-proc:none", "-nowarn", "-Xmaxerrs", "1000000", "-XDshould-stop.ifError=FLOW", "-cp", a[1]), null, fm.getJavaFileObjectsFromFiles(src));
        trees = Trees.instance(task); types = task.getTypes(); elements = task.getElements();
        List<CompilationUnitTree> units = new ArrayList<>(); for (CompilationUnitTree u : task.parse()) units.add(u);
        int parseErrors = errors[0];
        try { task.analyze(); } catch (Throwable t) { System.out.println("analyze stopped: " + t); }
        loops = new PrintWriter(out.resolve("loops.tsv").toFile()); methods = new PrintWriter(out.resolve("methods.tsv").toFile()); files = new PrintWriter(out.resolve("files.tsv").toFile());
        for (CompilationUnitTree u : units) {
            String rel = root.relativize(Path.of(u.getSourceFile().toUri())).toString(); long before = totalLoops;
            new V(u, rel).scan(u, null);
            long n = u.getSourceFile().getCharContent(true).toString().lines().count(); totalLines += n;
            files.println(rel + "\t" + n + "\t" + (totalLoops - before));
        }
        loops.close(); methods.close(); files.close();
        recursion(out);
        System.out.println("files " + units.size() + ", lines " + totalLines + ", methods " + totalMethods + ", loops " + totalLoops
            + ", parse errors " + parseErrors + ", attribution errors " + (errors[0] - parseErrors) + " in " + errFiles.size() + " files");
        tally.entrySet().stream().sorted((x, y) -> { int g = x.getKey().split(" ")[0].compareTo(y.getKey().split(" ")[0]); return g != 0 ? g : y.getValue() - x.getValue(); })
            .filter(e -> e.getValue() > 4).forEach(e -> System.out.println("  " + e.getValue() + "\t" + e.getKey()));
    }

    /** Direct recursion = a method whose resolved callee is itself; cycles = Tarjan SCCs (static targets, then with overriders). */
    static void recursion(Path out) throws Exception {
        try (PrintWriter w = new PrintWriter(out.resolve("recursion.tsv").toFile())) {
            int direct = 0; Set<String> done = new HashSet<>();
            for (var e : new TreeMap<>(calls).entrySet()) if (e.getValue().contains(e.getKey())) { direct++; done.add(e.getKey()); w.println("direct\t1\t" + where.get(e.getKey()) + "\t" + e.getKey()); }
            List<List<String>> st = scc(false), cha = scc(true);
            for (List<String> c : st) if (c.size() > 1) w.println("cycle\t" + c.size() + "\t" + where.get(c.get(0)) + "\t" + String.join(" -> ", c));
            for (List<String> c : cha) if (c.size() > 1) w.println("cycle-virtual\t" + c.size() + "\t" + where.get(c.get(0)) + "\t" + c.stream().limit(40).collect(Collectors.joining(" -> ")));
            System.out.println("recursion: direct " + direct + ", static cycles " + st.stream().filter(c -> c.size() > 1).count()
                + ", cycles with virtual dispatch " + cha.stream().filter(c -> c.size() > 1).count() + " (largest " + cha.stream().mapToInt(List::size).max().orElse(0) + ")");
        }
    }
    static List<List<String>> scc(boolean virt) {
        Map<String, Integer> idx = new HashMap<>(), low = new HashMap<>(); Set<String> on = new HashSet<>(); Deque<String> st = new ArrayDeque<>(); List<List<String>> res = new ArrayList<>(); int n = 0;
        for (String r : new TreeSet<>(calls.keySet())) {
            if (idx.containsKey(r)) continue;
            Deque<Iterator<String>> its = new ArrayDeque<>(); Deque<String> path = new ArrayDeque<>();
            path.push(r); its.push(succ(r, virt)); idx.put(r, n); low.put(r, n++); st.push(r); on.add(r);
            while (!path.isEmpty()) {
                String u = path.peek(); Iterator<String> it = its.peek();
                if (it.hasNext()) {
                    String w = it.next();
                    if (!idx.containsKey(w)) { path.push(w); its.push(succ(w, virt)); idx.put(w, n); low.put(w, n++); st.push(w); on.add(w); }
                    else if (on.contains(w)) low.merge(u, idx.get(w), Math::min);
                } else {
                    path.pop(); its.pop(); if (!path.isEmpty()) low.merge(path.peek(), low.get(u), Math::min);
                    if (low.get(u).equals(idx.get(u))) { List<String> c = new ArrayList<>(); String w; do { w = st.pop(); on.remove(w); c.add(w); } while (!w.equals(u)); res.add(c); }
                }
            }
        }
        return res;
    }
    static Iterator<String> succ(String m, boolean virt) {
        Set<String> s = new LinkedHashSet<>();
        for (String c : calls.getOrDefault(m, Set.of())) { if (where.containsKey(c)) s.add(c); if (virt) s.addAll(overriders.getOrDefault(c, List.of())); }
        return s.iterator();
    }
}
