package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** What no verifier sees: switch tables numbered another way, and a method left as the jar's although ours computes something else. */
final class Silent {
   /** $SwitchMap field -> {enum constant = case number}, in a javac switch-table class; empty for any other class. */
   static Map<String, Map<String, Integer>> tables(ClassModel c) {
      Map<String, Map<String, Integer>> out = new TreeMap<>();
      if (c.fields().stream().noneMatch(f -> f.fieldName().stringValue().startsWith("$SwitchMap$"))) return out;
      for (FieldModel f : c.fields()) if (f.fieldName().stringValue().startsWith("$SwitchMap$")) out.put(f.fieldName().stringValue(), new TreeMap<>());
      for (MethodModel m : c.methods()) if (m.methodName().equalsString("<clinit>")) {
         String table = null, constant = null;
         for (CodeElement e : m.code().get()) {
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC) { if (f.name().stringValue().startsWith("$SwitchMap$")) table = f.name().stringValue(); else constant = f.name().stringValue(); }
            else if (e instanceof ConstantInstruction k && k.constantValue() instanceof Integer i && table != null && constant != null) { out.get(table).put(constant, i); constant = null; }
         }
      }
      return out;
   }

   /** Tokens of a method with those of the lambdas it makes, whatever they are called. */
   static Map<String, Integer> tokens(ClassModel c, MethodModel m, Set<String> on) {
      Map<String, Integer> t = new TreeMap<>();
      if (m.code().isEmpty()) return t;
      Survey.fp(m.code().get()).forEach((k, v) -> t.merge(k, v, Integer::sum));
      for (String l : Merge.lambdas(m, c.thisClass().asInternalName())) if (on.add(l))
         for (MethodModel x : c.methods()) if (Merge.key(x).equals(l)) tokens(c, x, on).forEach((k, v) -> t.merge(k, v, Integer::sum));
      return t;
   }

   static Map<String, Integer> minus(Map<String, Integer> a, Map<String, Integer> b) {
      Map<String, Integer> r = new TreeMap<>();
      a.forEach((k, v) -> { int d = v - b.getOrDefault(k, 0); if (d > 0) r.put(k, d); });
      return r;
   }

   /** scripts/bytecode-audit.py's benign(): `return x;` for if / else, `i += k`, a cast to the type a value has. */
   static boolean benign(Map<String, Integer> jar, Map<String, Integer> ours) {
      int pairs = Math.min(jar.getOrDefault("const 0", 0), jar.getOrDefault("const 1", 0));
      for (String k : List.of("const 0", "const 1")) if (jar.merge(k, -pairs, Integer::sum) == 0) jar.remove(k);
      ours.keySet().removeAll(Set.of("I2B", "I2C", "I2S"));
      int steps = jar.getOrDefault("IADD", 0) + jar.getOrDefault("ISUB", 0), consts = jar.entrySet().stream().filter(e -> e.getKey().matches("const \\d+")).mapToInt(Map.Entry::getValue).sum();
      return ours.isEmpty() && steps == consts && jar.keySet().stream().allMatch(k -> k.equals("IADD") || k.equals("ISUB") || k.matches("const \\d+"));
   }

   public static void main(String[] a) throws Exception {   // GAME_JAR OVERRIDES MERGED ALLOW
      Path dir = Path.of(a[1]), mer = Path.of(a[2]);
      Set<String> allow = new HashSet<>();
      for (String l : Files.readAllLines(Path.of(a[3]))) { l = l.split("  #")[0].strip(); if (!l.isEmpty() && !l.startsWith("#")) allow.add(l.replaceAll("\\(.*", "")); }
      int maps = 0, mapDiff = 0, odd = 0, allowed = 0;
      try (ZipFile jar = new ZipFile(a[0]); var w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String n = dir.relativize(f).toString(); n = n.substring(0, n.length() - 6);
            var z = jar.getEntry(n + ".class");
            if (z == null) continue;
            ClassModel s = ClassFile.of().parse(jar.getInputStream(z).readAllBytes()), o = ClassFile.of().parse(Files.readAllBytes(f)), g = ClassFile.of().parse(Files.readAllBytes(mer.resolve(n + ".class")));
            var st = tables(s); var ot = tables(o); var gt = tables(g);
            if (!st.isEmpty() || !ot.isEmpty()) { maps++; if (!st.equals(ot)) { mapDiff++; System.out.println("SWITCHMAP " + n + "\n   jar    " + st + "\n   ours   " + ot + "\n   merged " + (gt.equals(st) ? "= jar" : gt.equals(ot) ? "= ours" : "" + gt)); } }
            Map<String, MethodModel> om = new HashMap<>(), sm = new HashMap<>();
            for (MethodModel m : o.methods()) om.put(Merge.key(m), m);
            for (MethodModel m : s.methods()) sm.put(Merge.key(m), m);
            for (MethodModel m : g.methods()) {
               String k = Merge.key(m);
               if (k.startsWith("lambda$") || !sm.containsKey(k) || !om.containsKey(k)) continue;
               var tg = tokens(g, m, new HashSet<>()); var to = tokens(o, om.get(k), new HashSet<>());
               if (tg.equals(to)) continue;
               if (allow.contains(n.replace('/', '.') + "#" + m.methodName())) { allowed++; continue; }
               if (benign(minus(tg, to), minus(to, tg))) { allowed++; continue; }
               odd++;
               System.out.println("DIFFERS " + n + "#" + k + "\n   merged only " + minus(tg, to) + "\n   ours only   " + minus(to, tg));
            }
         }
      }
      System.out.println("switch-table classes " + maps + ", numbered differently " + mapDiff + "; methods that differ from ours: excused (allow file, compiler forms) " + allowed + ", not excused " + odd);
      System.exit(odd + mapDiff == 0 ? 0 : 1);
   }
}
