package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.*;

/** Survey GAME_JAR OVERRIDES_DIR SRC_OVERRIDES: how our classes differ from the jar's, before any patch is made. */
public final class Survey {
   static Map<String, Integer> fp(CodeModel c) {
      Map<String, Integer> m = new TreeMap<>();
      for (CodeElement e : c) {
         String t = switch (e) {
            case InvokeInstruction i -> "call " + i.name() + i.type();
            case FieldInstruction f -> f.opcode() + " " + f.name() + f.type();
            case ConstantInstruction k -> "const " + k.constantValue();
            case InvokeDynamicInstruction d -> "indy " + d.name() + d.type();
            case NewObjectInstruction n -> "new " + n.className().asInternalName();
            case OperatorInstruction o -> "" + o.opcode();
            case ArrayLoadInstruction o -> "" + o.opcode();
            case ArrayStoreInstruction o -> "" + o.opcode();
            case ConvertInstruction o -> "" + o.opcode();
            case MonitorInstruction o -> "" + o.opcode();
            default -> null;
         };
         if (t != null) m.merge(t, 1, Integer::sum);
      }
      return m;
   }

   static boolean edited(MethodModel m, Set<Integer> marks) {
      if (m.code().isEmpty()) return false;
      int lo = Integer.MAX_VALUE, hi = -1; boolean hit = false, ref = false;
      for (CodeElement e : m.code().get()) {
         if (e instanceof LineNumber l) { lo = Math.min(lo, l.line()); hi = Math.max(hi, l.line()); hit |= marks.contains(l.line()) || marks.contains(l.line() - 1); }
         if (e instanceof InvokeInstruction i && (i.owner().asInternalName().contains("pzopt") || i.name().stringValue().contains("pzopt"))) ref = true;
         if (e instanceof FieldInstruction i && (i.owner().asInternalName().contains("pzopt") || i.name().stringValue().contains("pzopt"))) ref = true;
      }
      if (hi < 0) return false;
      if (hit || ref) return true;
      if (hi - lo < 2000) for (int k : marks) if (k >= lo && k <= hi) return true;
      return false;
   }

   public static void main(String[] a) throws Exception {
      Path dir = Path.of(a[1]), src = Path.of(a[2]);
      int same = 0, edit = 0, added = 0, odd = 0, classes = 0, newOnly = 0, fieldsAdded = 0;
      Map<String, Integer> notes = new TreeMap<>();
      List<String> lines = new ArrayList<>();
      try (ZipFile jar = new ZipFile(a[0]); Stream<Path> w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String n = dir.relativize(f).toString().replace('\\', '/'); n = n.substring(0, n.length() - 6);
            ZipEntry ze = jar.getEntry(n + ".class");
            if (ze == null) { newOnly++; lines.add("NEW " + n); continue; }
            classes++;
            ClassModel s = ClassFile.of().parse(jar.getInputStream(ze).readAllBytes()), o = ClassFile.of().parse(Files.readAllBytes(f));
            Path sf = src.resolve(n.replaceAll("\\$.*", "") + ".java");
            Set<Integer> marks = new HashSet<>();
            if (Files.isRegularFile(sf)) { List<String> l = Files.readAllLines(sf); for (int i = 0; i < l.size(); i++) if (l.get(i).contains("pzopt")) marks.add(i + 1); }
            else lines.add("SHIM " + n);
            if (s.majorVersion() != o.majorVersion()) notes.merge("version " + s.majorVersion() + "->" + o.majorVersion(), 1, Integer::sum);
            if (s.flags().flagsMask() != o.flags().flagsMask()) lines.add("CLASSFLAGS " + n);
            if (!s.superclass().map(x -> x.asInternalName()).equals(o.superclass().map(x -> x.asInternalName()))) lines.add("SUPER " + n + " " + s.superclass().map(x -> x.asInternalName()) + " -> " + o.superclass().map(x -> x.asInternalName()));
            if (!s.interfaces().stream().map(x -> x.asInternalName()).toList().equals(o.interfaces().stream().map(x -> x.asInternalName()).toList())) lines.add("IFACES " + n);
            var es = s.findAttribute(Attributes.enclosingMethod()).map(x -> x.enclosingMethod().map(y -> y.name().stringValue() + y.type().stringValue()).orElse("-")).orElse("");
            var eo = o.findAttribute(Attributes.enclosingMethod()).map(x -> x.enclosingMethod().map(y -> y.name().stringValue() + y.type().stringValue()).orElse("-")).orElse("");
            if (!es.equals(eo)) lines.add("ENCLOSING " + n + " " + es + " -> " + eo);
            Map<String, FieldModel> sfm = new HashMap<>(); for (FieldModel x : s.fields()) sfm.put(x.fieldName().stringValue(), x);
            for (FieldModel x : o.fields()) {
               FieldModel y = sfm.remove(x.fieldName().stringValue());
               if (y == null) { fieldsAdded++; if (x.fieldName().stringValue().startsWith("$SwitchMap")) lines.add("SWITCHMAP+ " + n + " " + x.fieldName()); }
               else { if (!y.fieldType().equalsString(x.fieldType().stringValue())) lines.add("FIELDTYPE " + n + "." + x.fieldName());
                  if (y.flags().flagsMask() != x.flags().flagsMask()) notes.merge("field flags", 1, Integer::sum); }
            }
            for (String x : sfm.keySet()) lines.add("FIELDGONE " + n + "." + x);
            Map<String, MethodModel> sm = new HashMap<>(); for (MethodModel x : s.methods()) sm.put(x.methodName().stringValue() + x.methodType().stringValue(), x);
            for (MethodModel x : o.methods()) {
               String k = x.methodName().stringValue() + x.methodType().stringValue();
               MethodModel y = sm.remove(k);
               boolean lam = k.startsWith("lambda$");
               boolean ed = edited(x, marks);
               if (y == null) { if (lam) notes.merge("lambda name/desc not in jar", 1, Integer::sum); else added++; continue; }
               if (y.flags().flagsMask() != x.flags().flagsMask()) notes.merge("method flags", 1, Integer::sum);
               if (ed) { edit++; continue; }
               if (x.code().isPresent() && y.code().isPresent() && !fp(x.code().get()).equals(fp(y.code().get()))) { odd++; notes.merge(lam ? "unmarked lambda differs" : "unmarked method differs (audit allows)", 1, Integer::sum); }
               else same++;
            }
            for (String x : sm.keySet()) if (!x.startsWith("lambda$")) lines.add("METHODGONE " + n + "." + x);
         }
      }
      Map<String, Long> kinds = lines.stream().collect(Collectors.groupingBy(l -> l.split(" ")[0], TreeMap::new, Collectors.counting()));
      System.out.println("classes with a stock copy " + classes + ", new only " + newOnly + "; methods: same " + same + ", edited " + edit + ", added " + added + ", unmarked but different " + odd + "; fields added " + fieldsAdded);
      System.out.println(notes); System.out.println(kinds);
      for (String k : kinds.keySet()) if (!k.equals("NEW")) lines.stream().filter(l -> l.startsWith(k + " ")).limit(12).forEach(System.out::println);
   }
}
