import java.io.*;
import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Lists code size, loops (distinct backward-branch targets) and self-recursion of every method of jars / class dirs.
 *  usage: MethodSizes out.csv (jar|dir)...   CSV: source,class,method,desc,size,loops,maxNesting,selfCalls,switches */
public class MethodSizes {
    static PrintWriter out;
    public static void main(String[] a) throws Exception {
        out = new PrintWriter(new BufferedWriter(new FileWriter(a[0])));
        out.println("source,class,method,desc,size,loops,nest,selfcalls,invokes");
        for (int i = 1; i < a.length; i++) {
            Path p = Path.of(a[i]);
            if (Files.isDirectory(p)) {
                try (var s = Files.walk(p)) { for (Path f : (Iterable<Path>) s.filter(x -> x.toString().endsWith(".class"))::iterator) scan(p.toString(), Files.readAllBytes(f)); }
            } else try (ZipFile z = new ZipFile(p.toFile())) {
                for (var e : Collections.list(z.entries())) if (e.getName().endsWith(".class") && !e.getName().startsWith("META-INF/")) scan(p.getFileName().toString(), z.getInputStream(e).readAllBytes());
            }
        }
        out.close();
    }
    static void scan(String src, byte[] b) {
        ClassModel m;
        try { m = ClassFile.of().parse(b); } catch (Throwable t) { System.err.println("skip " + t); return; }
        String cn = m.thisClass().asInternalName();
        for (MethodModel mm : m.methods()) {
            var ca = mm.findAttribute(Attributes.code()).orElse(null);
            if (ca == null) continue;
            int pc = 0, self = 0, inv = 0;
            String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
            List<int[]> back = new ArrayList<>();
            CodeModel cm = mm.code().orElseThrow();
            Map<Label, Integer> pos = new HashMap<>();
            for (CodeElement e : cm) { if (e instanceof LabelTarget lt) pos.put(lt.label(), pc); else if (e instanceof Instruction in) pc += in.sizeInBytes(); }
            // sizes of switches depend on padding, use labelToBci instead
            for (CodeElement e : cm) {
                if (e instanceof InvokeInstruction ii) { inv++; if (ii.owner().asInternalName().equals(cn) && ii.name().stringValue().equals(n) && ii.type().stringValue().equals(d)) self++; }
            }
            int at = 0;
            for (CodeElement e : cm) {
                if (e instanceof LabelTarget lt) { at = ca.labelToBci(lt.label()); continue; }
                if (e instanceof BranchInstruction bi) { int t = ca.labelToBci(bi.target()); if (t <= at) back.add(new int[]{t, at}); }
                if (e instanceof Instruction in) at += in.sizeInBytes();
            }
            Map<Integer, Integer> heads = new TreeMap<>();
            for (int[] r : back) heads.merge(r[0], r[1], Math::max);
            int nest = 0;
            for (var x : heads.entrySet()) { int c = 0; for (var y : heads.entrySet()) if (y.getKey() <= x.getKey() && y.getValue() >= x.getValue()) c++; nest = Math.max(nest, c); }
            out.println(src + "," + cn + "," + n + "," + d.replace(',', ';') + "," + ca.codeLength() + "," + heads.size() + "," + nest + "," + self + "," + inv);
        }
    }
}
