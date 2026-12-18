package loopcensus;

import java.io.*;
import java.lang.classfile.*;
import java.lang.constant.*;
import java.lang.instrument.*;
import java.nio.file.*;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Counts every iteration of every loop of the running game. Args: the output directory. Loaded after pzopt-agent, so it sees
 * the overrides. ids.tsv: id, L|M, class, method, ordinal, head bci, end bci, line, code size. counts.tsv: one line a second,
 * epoch ms then id:delta pairs.
 */
public final class Agent {
    static final ClassDesc C_DESC = ClassDesc.of("loopcensus.C"), LONGS = ClassDesc.ofDescriptor("[J");
    static final AtomicInteger next = new AtomicInteger();

    public static void premain(String dir, Instrumentation inst) throws Exception {
        Files.createDirectories(Path.of(dir));
        PrintWriter ids = new PrintWriter(new BufferedWriter(new FileWriter(dir + "/ids.tsv")), false);
        boolean[] early = {false}; // pzopt-agent defines ~9 of our classes in its own premain, before this agent: re-transform those once
        inst.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader l, String n, Class<?> cl, ProtectionDomain pd, byte[] b) {
                if (n == null || l == null || cl != null && !early[0] || !n.matches("(zombie|se/krka|pzopt|fmod|astar|org/lwjglx)/.*")) return null;
                try { return instrument(l, n, b, ids); } catch (Throwable t) { synchronized (ids) { ids.println("-1\tFAIL\t" + n + "\t" + t); } return null; }
            }
        }, true);
        early[0] = true;
        for (Class<?> c : inst.getAllLoadedClasses()) if (c.getName().matches("(zombie|se\\.krka|pzopt|fmod|astar|org\\.lwjglx)\\..*") && inst.isModifiableClass(c))
            try { inst.retransformClasses(c); } catch (Throwable x) { synchronized (ids) { ids.println("-1\tFAIL\t" + c.getName() + "\t" + x); } }
        early[0] = false;
        Thread t = new Thread(() -> dump(dir, ids), "loop-census"); t.setDaemon(true); t.start();
    }

    static byte[] instrument(ClassLoader loader, String name, byte[] bytes, PrintWriter ids) {
        ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver()).cached()));
        ClassModel c = cf.parse(bytes); boolean[] any = {false}; StringBuilder out = new StringBuilder();
        byte[] r = cf.transformClass(c, (cb, ce) -> {
            if (!(ce instanceof MethodModel m) || m.code().isEmpty()) { cb.with(ce); return; }
            CodeModel code = m.code().get(); Loops ls = Loops.of(c, m, code);
            if (ls.loops.isEmpty() && !ls.recursive) { cb.with(ce); return; }
            Map<Label, Integer> id = new HashMap<>(); String sig = name + "\t" + m.methodName().stringValue() + m.methodType().stringValue();
            int mid = next.getAndIncrement(); out.append(mid + "\tM\t" + sig + "\t" + (ls.recursive ? "R" : "-") + "\t0\t" + ls.size + "\t0\t" + ls.size + "\n");
            int k = 0; for (Loops.Loop l : ls.loops) { int i = next.getAndIncrement(); id.put(l.head(), i); out.append(i + "\tL\t" + sig + "\t" + k++ + "\t" + l.headBci() + "\t" + l.endBci() + "\t" + l.line() + "\t" + ls.size + "\n"); }
            if (next.get() >= C.n.length) throw new IllegalStateException("counter array full");
            any[0] = true;
            cb.transformMethod(m, MethodTransform.transformingCode(new CodeTransform() {
                @Override public void atStart(CodeBuilder b) { bump(b, mid); }
                @Override public void accept(CodeBuilder b, CodeElement e) {
                    b.with(e);
                    if (e instanceof java.lang.classfile.instruction.LabelTarget t && id.containsKey(t.label())) bump(b, id.get(t.label()));
                }
            }));
        });
        if (!any[0]) return null;
        synchronized (ids) { ids.print(out); }
        return r;
    }
    static void bump(CodeBuilder b, int id) { b.getstatic(C_DESC, "n", LONGS).loadConstant(id).dup2().laload().lconst_1().ladd().lastore(); }

    static void dump(String dir, PrintWriter ids) {
        long[] last = new long[C.n.length];
        try (PrintWriter w = new PrintWriter(new BufferedWriter(new FileWriter(dir + "/counts.tsv")))) {
            while (true) {
                Thread.sleep(1000); int top = Math.min(next.get(), last.length); StringBuilder s = new StringBuilder().append(System.currentTimeMillis());
                for (int i = 0; i < top; i++) { long v = C.n[i]; if (v != last[i]) { s.append('\t').append(i).append(':').append(v - last[i]); last[i] = v; } }
                w.println(s); w.flush(); synchronized (ids) { ids.flush(); }
            }
        } catch (Exception e) { e.printStackTrace(); }
    }
}
