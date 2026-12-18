package loopcensus;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.util.*;

/** The loops of one method: each backward-branch target, with the bytecode range up to its last back branch. */
public final class Loops {
    public record Loop(Label head, int headBci, int endBci, int line) { }
    public final List<Loop> loops = new ArrayList<>();
    public boolean recursive;
    public int size;

    public static Loops of(ClassModel c, MethodModel m, CodeModel code) {
        Loops r = new Loops(); Map<Label, Integer> at = new HashMap<>(), lineAt = new HashMap<>(), end = new LinkedHashMap<>();
        List<Label> pending = new ArrayList<>(); int bci = 0, line = 0;
        for (CodeElement x : code) {
            if (x instanceof LabelTarget t) { at.put(t.label(), bci); pending.add(t.label()); }
            else if (x instanceof LineNumber l) line = l.line();
            else if (x instanceof Instruction i) {
                for (Label l : pending) lineAt.put(l, line);
                pending.clear();
                if (i instanceof BranchInstruction b && at.containsKey(b.target())) end.put(b.target(), bci);
                if (i instanceof InvokeInstruction v && v.opcode() != Opcode.INVOKESPECIAL && v.name().equalsString(m.methodName().stringValue())
                    && v.type().equalsString(m.methodType().stringValue()) && v.owner().asInternalName().equals(c.thisClass().asInternalName())) r.recursive = true;
                bci += i.sizeInBytes();
            }
        }
        r.size = bci;
        end.forEach((l, e) -> r.loops.add(new Loop(l, at.get(l), e, lineAt.getOrDefault(l, 0))));
        r.loops.sort(Comparator.comparingInt(Loop::headBci));
        return r;
    }
}
