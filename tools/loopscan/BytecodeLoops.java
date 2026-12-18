import java.io.*;
import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.stream.*;

/**
 * Ground truth for LoopScan: every backward branch target (= loop header) of every method of the game's classes, straight
 * from the jar. Usage: java BytecodeLoops.java <jar> <out dir> [class prefix regex]. Writes bytecode-loops.tsv
 * (class, method+descriptor, code bytes, loop headers, header lines, self calls) and big-methods.tsv (> 8000 bytes: HotSpot never compiles them).
 */
public class BytecodeLoops {
    public static void main(String[] a) throws Exception {
        String rx = a.length > 2 ? a[2] : "(zombie|se|fmod|astar|org/lwjglx|N3D|generation)/.*";
        long classes = 0, methods = 0, loops = 0, self = 0, big = 0, bigLoop = 0, noInline = 0;
        try (JarFile j = new JarFile(a[0]); PrintWriter w = new PrintWriter(Path.of(a[1], "bytecode-loops.tsv").toFile()); PrintWriter b = new PrintWriter(Path.of(a[1], "big-methods.tsv").toFile())) {
            for (JarEntry e : Collections.list(j.entries())) {
                String n = e.getName(); if (!n.endsWith(".class") || !n.matches(rx)) continue;
                ClassModel c = ClassFile.of().parse(j.getInputStream(e).readAllBytes()); classes++;
                for (MethodModel m : c.methods()) {
                    Optional<CodeModel> oc = m.code(); if (oc.isEmpty()) continue; methods++;
                    Map<Label, Integer> at = new HashMap<>(), lineAt = new HashMap<>(); int bci = 0, line = 0; List<Label> pend = new ArrayList<>();
                    Set<Label> heads = new LinkedHashSet<>(); boolean rec = false;
                    for (CodeElement x : oc.get()) {
                        if (x instanceof LabelTarget t) { at.put(t.label(), bci); pend.add(t.label()); }
                        else if (x instanceof LineNumber l) line = l.line();
                        else if (x instanceof Instruction i) {
                            for (Label l : pend) lineAt.put(l, line); pend.clear();
                            if (i instanceof BranchInstruction br && at.containsKey(br.target())) heads.add(br.target());
                            if (i instanceof InvokeInstruction inv && inv.opcode() != Opcode.INVOKESPECIAL && inv.name().equalsString(m.methodName().stringValue())
                                && inv.type().equalsString(m.methodType().stringValue()) && inv.owner().asInternalName().equals(c.thisClass().asInternalName())) rec = true;
                            bci += i.sizeInBytes();
                        }
                    }
                    if (rec) self++;
                    String id = c.thisClass().asInternalName() + "\t" + m.methodName().stringValue() + m.methodType().stringValue();
                    if (bci > 8000) { big++; if (!heads.isEmpty()) bigLoop++; b.println(bci + "\t" + heads.size() + "\t" + id); }
                    if (!heads.isEmpty() || rec) { loops += heads.size(); if (bci > 325) noInline++; w.println(id + "\t" + bci + "\t" + heads.size() + "\t" + heads.stream().map(l -> "" + lineAt.get(l)).collect(Collectors.joining(",")) + "\t" + (rec ? 1 : 0)); }
                }
            }
        }
        System.out.println("classes " + classes + ", methods with code " + methods + ", loop headers " + loops + ", self-recursive methods " + self
            + ", loop methods > 325 bytes " + noInline + ", methods > 8000 bytes " + big + " (with loops " + bigLoop + ")");
    }
}
