package pzpatch;

import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Against NEW_JAR MOVED TRUTH: the classes Move made against a port made by hand (Make's output for it), method by method. */
public final class Against {
   public static void main(String[] a) throws Exception {
      Path m = Path.of(a[1]), t = Path.of(a[2]); int same = 0, stock = 0, only = 0; List<String> odd = new ArrayList<>();
      try (ZipFile jar = new ZipFile(a[0]); var w = Files.walk(m)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String n = m.relativize(f).toString(); Path g = t.resolve(n); byte[] s = Move.read(jar, n.substring(0, n.length() - 6));
            if (!Files.isRegularFile(g)) { odd.add("NO CLASS " + n); continue; }
            ClassModel cm = ClassFile.of().parse(Files.readAllBytes(f)), ct = ClassFile.of().parse(Files.readAllBytes(g)), cs = s == null ? null : ClassFile.of().parse(s);
            Map<String, String> tm = texts(ct), sm = cs == null ? Map.of() : texts(cs);
            for (var e : texts(cm).entrySet()) {
               String truth = tm.get(e.getKey()), jarText = sm.get(e.getKey());
               if (e.getValue().equals(jarText)) { stock++; continue; } // the game's own: either untouched or left for a hand
               if (truth == null) { only++; odd.add("NOT IN THE PORT " + n + " " + e.getKey()); }
               else if (truth.equals(e.getValue())) same++;
               else odd.add("DIFFERENT " + n + " " + e.getKey());
            }
         }
      }
      System.out.println("methods of ours after the move: the same as in the port " + same + ", different " + odd.stream().filter(x -> x.startsWith("DIFF")).count() + ", not in the port " + only + "; the game's own " + stock);
      odd.forEach(System.out::println);
   }
   static Map<String, String> texts(ClassModel c) {
      Map<String, String> r = new LinkedHashMap<>();
      for (MethodModel m : c.methods()) if (!m.methodName().stringValue().startsWith("lambda$")) r.put(Merge.key(m), text(c, m));
      return r;
   }
   static String text(ClassModel c, MethodModel m) { return String.join("\n", Merge.text(c, m, new HashSet<>())).replaceAll("lambda\\$[\\w$]+", "lambda"); }
}
