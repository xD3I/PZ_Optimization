package pzpatch;

import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** GAME_JAR OVERRIDES MERGED: every method of a merged class is the jar's, byte for byte, or ours, instruction for instruction, each read seeing the same writes. */
public final class Same {
   public static void main(String[] a) throws Exception {
      Path dir = Path.of(a[1]), mer = Path.of(a[2]); int jars = 0, ours = 0, bad = 0;
      try (ZipFile jar = new ZipFile(a[0]); var w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String n = dir.relativize(f).toString(); var z = jar.getEntry(n); if (z == null) continue;
            Map<String, MethodModel> sm = new HashMap<>(), om = new HashMap<>();
            for (MethodModel m : ClassFile.of().parse(jar.getInputStream(z).readAllBytes()).methods()) sm.put(Merge.key(m), m);
            for (MethodModel m : ClassFile.of().parse(Files.readAllBytes(f)).methods()) om.put(Merge.key(m), m);
            for (MethodModel m : ClassFile.of().parse(Files.readAllBytes(mer.resolve(n))).methods()) {
               String k = Merge.key(m); MethodModel s = sm.get(k), o = om.get(k.replace(Merge.OURS, Merge.LAMBDA));
               if (m.code().isEmpty()) { jars++; continue; }
               if (s != null && Arrays.equals(code(s), code(m))) { jars++; continue; }
               boolean ok = o != null && o.code().isPresent() && Slots.same(new Slots(o.code().get()), new Slots(m.code().get())) && targets(o).equals(targets(m));
               if (ok) ours++; else { bad++; System.out.println("NOT THE SAME " + n + " " + k); }
            }
         }
      }
      System.out.println("methods: the jar's bytes " + jars + ", ours " + ours + ", neither " + bad);
      System.exit(bad == 0 ? 0 : 1);
   }
   private static byte[] code(MethodModel m) { return m.findAttribute(Attributes.code()).map(c -> c.codeArray()).orElse(null); }
   /** Where every jump, switch and handler goes, counted in instructions. */
   static List<String> targets(MethodModel m) {
      Map<Label, Integer> at = new HashMap<>(); int n = 0; List<String> r = new ArrayList<>();
      for (CodeElement e : m.code().get()) { if (e instanceof java.lang.classfile.instruction.LabelTarget l) at.put(l.label(), n); if (e instanceof Instruction) n++; }
      for (CodeElement e : m.code().get()) switch (e) {
         case java.lang.classfile.instruction.BranchInstruction b -> r.add("b" + at.get(b.target()));
         case java.lang.classfile.instruction.TableSwitchInstruction s -> { r.add("d" + at.get(s.defaultTarget())); s.cases().forEach(c -> r.add(c.caseValue() + ":" + at.get(c.target()))); }
         case java.lang.classfile.instruction.LookupSwitchInstruction s -> { r.add("d" + at.get(s.defaultTarget())); s.cases().forEach(c -> r.add(c.caseValue() + ":" + at.get(c.target()))); }
         case java.lang.classfile.instruction.ExceptionCatch x -> r.add("x" + at.get(x.tryStart()) + "-" + at.get(x.tryEnd()) + ">" + at.get(x.handler()) + x.catchType().map(c -> c.asInternalName()).orElse(""));
         default -> { }
      }
      return r;
   }
}
