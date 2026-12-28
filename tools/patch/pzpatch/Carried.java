package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** GAME_JAR MERGED: how much of the game's code the patches carry: runs of instructions in edited / new methods which the jar has too but the difference could not copy. */
public final class Carried {
   /** An instruction without what the compiler chose: slots, jump targets. */
   static String norm(Instruction i) {
      return switch (i) {
         case LoadInstruction l -> "load" + l.typeKind(); case StoreInstruction l -> "store" + l.typeKind();
         case BranchInstruction b -> b.opcode().toString(); case IncrementInstruction n -> "iinc" + n.constant();
         case InvokeInstruction v -> v.opcode() + v.owner().asInternalName() + v.name() + v.type();
         case FieldInstruction f -> f.opcode() + f.owner().asInternalName() + f.name() + f.type();
         case ConstantInstruction k -> "const" + k.constantValue() + k.typeKind();
         case NewObjectInstruction n -> "new" + n.className().asInternalName(); case TypeCheckInstruction t -> t.opcode() + t.type().asInternalName();
         case InvokeDynamicInstruction d -> "indy" + d.name() + d.type();
         default -> i.opcode().toString();
      };
   }
   public static void main(String[] a) throws Exception {
      Path mer = Path.of(a[1]);
      long insert = 0, result = 0, packed = 0, insn = 0, copied = 0, game = 0; int classes = 0; Map<Integer, Integer> runs = new TreeMap<>(); int longest = 0; String where = "";
      List<String> top = new ArrayList<>();
      try (ZipFile jar = new ZipFile(a[0]); var w = Files.walk(mer)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String n = mer.relativize(f).toString(); var z = jar.getEntry(n); if (z == null) continue;
            byte[] s = jar.getInputStream(z).readAllBytes(), r = Files.readAllBytes(f);
            var ops = Delta.ops(s, r); byte[] d = Delta.write(ops, r); classes++; result += r.length;
            BitSet ins = new BitSet(r.length); for (var o : ops) { ins.set(o.at(), o.at() + o.insert()); insert += o.insert(); }
            Deflater df = new Deflater(9); df.setInput(d); df.finish(); byte[] buf = new byte[d.length + 64]; packed += df.deflate(buf);
            ClassModel sm = ClassFile.of().parse(s), rm = ClassFile.of().parse(r);
            Set<String> grams = new HashSet<>();
            for (MethodModel m : sm.methods()) if (m.code().isPresent()) { var l = list(m); for (int i = 0; i + 4 <= l.size(); i++) grams.add(String.join("|", l.subList(i, i + 4))); }
            for (MethodModel m : rm.methods()) {
               var ca = m.findAttribute(Attributes.code()); if (ca.isEmpty()) continue;
               int start = codeStart(r, ca.get()), pc = 0, run = 0; if (start < 0) throw new IllegalStateException(n);
               var l = list(m); List<Boolean> mine = new ArrayList<>(); List<Integer> at = new ArrayList<>();
               for (CodeElement e : m.code().get()) if (e instanceof Instruction i) { boolean x = ins.get(start + pc, start + pc + i.sizeInBytes()).cardinality() > 0; mine.add(x); pc += i.sizeInBytes(); }
               boolean[] g = new boolean[l.size()];
               for (int i = 0; i + 4 <= l.size(); i++) if (grams.contains(String.join("|", l.subList(i, i + 4)))) for (int j = 0; j < 4; j++) g[i + j] = true;
               int gm = 0;
               for (int i = 0; i <= l.size(); i++) {
                  boolean x = i < l.size() && mine.get(i) && g[i];
                  if (i < l.size()) { insn++; if (!mine.get(i)) copied++; }
                  if (x) { run++; game++; gm++; } else { if (run > 0) runs.merge(run < 4 ? 1 : run < 8 ? 4 : run < 16 ? 8 : run < 32 ? 16 : run < 64 ? 32 : 64, 1, Integer::sum); if (run > longest) { longest = run; where = n + " " + m.methodName(); } run = 0; }
               }
               if (gm > 0) top.add(String.format("%6d of %6d  %s.%s", gm, l.size(), n, m.methodName()));
            }
         }
      }
      System.out.printf("%d classes, %,d bytes; inserted %,d bytes (%.1f %%), packed %,d%n", classes, result, insert, 100. * insert / result, packed);
      System.out.printf("instructions %,d, copied from the player's jar %,d; in the patch %,d, of them the game's too %,d (%.1f %%)%n", insn, copied, insn - copied, game, 100. * game / (insn - copied));
      System.out.println("runs by length (from) " + runs + ", longest " + longest + " in " + where);
      top.sort(Comparator.reverseOrder()); top.stream().limit(15).forEach(System.out::println);
   }
   static List<String> list(MethodModel m) { List<String> l = new ArrayList<>(); for (CodeElement e : m.code().get()) if (e instanceof Instruction i) l.add(norm(i)); return l; }
   private static int codeStart(byte[] r, java.lang.classfile.attribute.CodeAttribute c) {
      byte[] b = c.codeArray(); outer: for (int i = 0; i + b.length <= r.length; i++) { if (r[i] != b[0] || b.length > 1 && r[i + b.length - 1] != b[b.length - 1]) continue; for (int j = 0; j < b.length; j++) if (r[i + j] != b[j]) continue outer; if (i >= 4 && ((r[i-4]&255)<<24|(r[i-3]&255)<<16|(r[i-2]&255)<<8|r[i-1]&255) == b.length) return i; } return -1;
   }
}
