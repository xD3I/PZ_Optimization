import java.io.*;
import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import jdk.jfr.consumer.*;
import loopcensus.Loops;

/**
 * CPU time per loop from an async-profiler JFR file: a sample counts for every loop whose bytecode range holds one of its frames
 * (inclusive, once a sample) and, as self time, for the innermost loop around the topmost game frame.
 * Usage: java -cp <agent jar> LoopTime.java <asprof.jfr> <out.tsv> <from epoch ms> <to epoch ms> <class root or jar>...
 */
public class LoopTime {
    record Key(String cls, String method, int ord, int head, int end, int line) { }
    static final Map<String, List<Key>> cache = new HashMap<>(); static List<String> roots; static final Map<String, JarFile> jars = new HashMap<>();
    static byte[] bytes(String n) throws IOException {
        for (String r : roots) {
            if (r.endsWith(".jar")) { JarFile j = jars.computeIfAbsent(r, k -> { try { return new JarFile(k); } catch (IOException e) { throw new UncheckedIOException(e); } }); JarEntry e = j.getJarEntry(n + ".class"); if (e != null) return j.getInputStream(e).readAllBytes(); }
            else for (String p : new String[] {"/pzopt/overrides/", "/"}) { Path f = Path.of(r + p + n + ".class"); if (Files.isRegularFile(f)) return Files.readAllBytes(f); }
        }
        return null;
    }
    static final Set<String> parsed = new HashSet<>();
    static List<Key> loops(String cls, String sig) throws IOException {
        if (parsed.add(cls)) { byte[] b = bytes(cls); if (b != null) { ClassModel c = ClassFile.of().parse(b); for (MethodModel m : c.methods()) if (m.code().isPresent()) {
            List<Key> l = new ArrayList<>(); String s = m.methodName().stringValue() + m.methodType().stringValue(); int k = 0;
            for (Loops.Loop x : Loops.of(c, m, m.code().get()).loops) l.add(new Key(cls, s, k++, x.headBci(), x.endBci(), x.line())); cache.put(cls + "." + s, l); } } }
        return cache.getOrDefault(cls + "." + sig, List.of());
    }
    public static void main(String[] a) throws Exception {
        long from = Long.parseLong(a[2]), to = Long.parseLong(a[3]); roots = List.of(a).subList(4, a.length);
        Map<Key, int[]> t = new HashMap<>(); Map<String, Integer> threads = new TreeMap<>(); int total = 0, main = 0, inLoop = 0;
        try (RecordingFile f = new RecordingFile(Path.of(a[0]))) {
            while (f.hasMoreEvents()) {
                RecordedEvent e = f.readEvent(); if (!e.getEventType().getName().equals("jdk.ExecutionSample") || e.getStackTrace() == null) continue;
                long ms = e.getStartTime().toEpochMilli(); if (ms < from || ms > to) continue;
                RecordedThread th = e.getThread("sampledThread"); String tn = th == null ? "?" : th.getJavaName() == null ? th.getOSName() : th.getJavaName(); threads.merge(tn, 1, Integer::sum); total++;
                boolean g = tn.equals("MainThread"); if (g) main++;
                Set<Key> seen = new HashSet<>(); boolean first = true;
                for (RecordedFrame fr : e.getStackTrace().getFrames()) {
                    RecordedMethod m = fr.getMethod(); if (m == null || m.getType() == null) continue; String c = m.getType().getName().replace('.', '/');
                    if (!c.matches("(zombie|se/krka|pzopt|fmod|astar|org/lwjglx)/.*")) continue;
                    Key in = null; int bci = fr.getBytecodeIndex();
                    for (Key k : loops(c, m.getName() + m.getDescriptor())) if (bci >= k.head && bci <= k.end) { if (seen.add(k)) t.computeIfAbsent(k, x -> new int[4])[g ? 1 : 0]++; if (in == null || k.end - k.head < in.end - in.head) in = k; }
                    if (first) { if (in != null) { t.get(in)[g ? 3 : 2]++; inLoop++; } first = false; }
                }
            }
        }
        try (PrintWriter w = new PrintWriter(a[1])) {
            final double T = total, M = Math.max(1, main); w.println("#main_incl%\tmain_self%\tother_incl\tother_self\tclass\tmethod\tord\tline\thead\tend");
            t.entrySet().stream().sorted((x, y) -> (y.getValue()[3] + y.getValue()[2]) - (x.getValue()[3] + x.getValue()[2])).forEach(x -> { Key k = x.getKey(); int[] v = x.getValue();
                w.printf(Locale.ROOT, "%.3f\t%.3f\t%d\t%d\t%s\t%s\t%d\t%d\t%d\t%d%n", 100 * v[1] / M, 100 * v[3] / M, v[0], v[2], k.cls, k.method, k.ord, k.line, k.head, k.end); });
        }
        System.out.println("samples " + total + ", game thread " + main + ", top game frame inside a loop " + inLoop + ", loops with samples " + t.size());
        threads.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(12).forEach(x -> System.out.println("  " + x.getValue() + "\t" + x.getKey()));
    }
}
