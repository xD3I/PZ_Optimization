package pzpatch;

import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;

/** Diff MOVED TRUTH LINES < "Class method(desc)" lines: what differs in these methods, a few lines each. */
public final class Diff {
   public static void main(String[] a) throws Exception {
      Scanner in = new Scanner(System.in); int max = Integer.parseInt(a[2]);
      while (in.hasNextLine()) {
         String[] p = in.nextLine().trim().split(" "); if (p.length < 2) continue;
         List<String> x = get(Path.of(a[0], p[0]), p[1]), y = get(Path.of(a[1], p[0]), p[1]);
         Map<String, Integer> n = new LinkedHashMap<>(); for (String s : x) n.merge(s, 1, Integer::sum); for (String s : y) n.merge(s, -1, Integer::sum);
         System.out.println("## " + p[0].replaceAll(".*/", "") + " " + p[1].replaceAll("\\(.*", "") + "  " + x.size() + " / " + y.size());
         int c = 0; for (var e : n.entrySet()) if (e.getValue() != 0 && c++ < max) System.out.println("   " + (e.getValue() > 0 ? "moved " : "port  ") + e.getValue() + " " + e.getKey());
      }
   }
   static List<String> get(Path f, String k) throws Exception { ClassModel c = ClassFile.of().parse(Files.readAllBytes(f)); for (MethodModel m : c.methods()) if (Merge.key(m).equals(k)) return Carried.list(m); return List.of(); }
}
