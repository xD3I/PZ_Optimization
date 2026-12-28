package pzpatch;

import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Changed OLD_JAR NEW_JAR OVERRIDES SRC: of the methods we edit, which did the game change between two versions? */
public final class Changed {
   static List<String> body(MethodModel m) { return m == null || m.code().isEmpty() ? List.of() : Carried.list(m).stream().map(s -> s.replaceAll("lambda\\$(\\w+)\\$\\d+", "lambda\\$$1")).toList(); }
   public static void main(String[] a) throws Exception {
      int edited = 0, same = 0, changed = 0, gone = 0, classes = 0, touched = 0, byHand = 0; List<String> l = new ArrayList<>(); Set<String> hand = new TreeSet<>(), outer = new TreeSet<>();
      Path dir = Path.of(a[2]), src = Path.of(a[3]);
      try (ZipFile o = new ZipFile(a[0]); ZipFile n = new ZipFile(a[1]); var w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).sorted().toList()) {
            String c = dir.relativize(f).toString(); var zo = o.getEntry(c); if (zo == null) continue;
            var zn = n.getEntry(c); classes++;
            Set<Integer> marks = Make.marks(src, c.substring(0, c.length() - 6)); if (marks == null) continue;
            Map<String, MethodModel> om = new HashMap<>(), nm = new HashMap<>();
            byte[] ob = o.getInputStream(zo).readAllBytes(), nb = zn == null ? null : n.getInputStream(zn).readAllBytes();
            if (nb != null && !Arrays.equals(ob, nb)) { touched++; outer.add(c.replaceAll("(\\$.*)?\\.class", "")); }
            for (MethodModel m : ClassFile.of().parse(ob).methods()) om.put(Merge.key(m), m);
            if (nb != null) for (MethodModel m : ClassFile.of().parse(nb).methods()) nm.put(Merge.key(m), m);
            for (MethodModel m : ClassFile.of().parse(Files.readAllBytes(f)).methods()) {
               String k = Merge.key(m); if (k.startsWith("lambda$") || !om.containsKey(k) || !Merge.marked(m, marks)) continue;
               edited++;
               if (!nm.containsKey(k)) { gone++; l.add("GONE " + c + " " + k); hand.add(c); } else if (body(om.get(k)).equals(body(nm.get(k)))) same++; else { changed++; l.add("CHANGED " + c + " " + k); hand.add(c); }
            }
         }
      }
      System.out.println("edited methods " + edited + ": the game left " + same + " as they were, changed " + changed + ", removed " + gone + "; classes with a change " + touched + " of " + classes + " (" + outer.size() + " source files), with one of our methods changed " + hand.size());
      if (a.length > 4) l.forEach(System.out::println);
   }
}
