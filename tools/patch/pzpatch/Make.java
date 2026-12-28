package pzpatch;

import java.lang.classfile.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.*;

/** Make GAME_JAR OVERRIDES_DIR SRC_OVERRIDES CLASSPATH_DIR MERGED_DIR: the merged classes, verified and linked. */
public final class Make {
   static Set<Integer> marks(Path src, String name) throws Exception {
      Path f = src.resolve(name.replaceAll("\\$.*", "") + ".java");
      if (!Files.isRegularFile(f)) return null;
      Set<Integer> m = new HashSet<>();
      List<String> l = Files.readAllLines(f);
      for (int i = 0; i < l.size(); i++) if (l.get(i).contains("pzopt")) m.add(i + 1);
      return m;
   }

   static ClassFile classFile(Map<String, byte[]> ours, ZipFile jar, Path more) {
      Map<String, Optional<byte[]>> memo = new HashMap<>();
      var res = ClassHierarchyResolver.ofResourceParsing(c -> {
         String n = Merge.internal(c);
         byte[] b = memo.computeIfAbsent(n, k -> { try { return Optional.ofNullable(find(k, ours, jar, more)); } catch (Exception e) { throw new IllegalStateException(e); } }).orElse(null);
         return b == null ? null : new java.io.ByteArrayInputStream(b);
      }).orElse(ClassHierarchyResolver.defaultResolver());
      return ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(res));
   }

   static byte[] find(String n, Map<String, byte[]> ours, ZipFile jar, Path more) throws Exception {
      if (ours.containsKey(n)) return ours.get(n);
      Path f = more.resolve(n + ".class");
      if (Files.isRegularFile(f)) return Files.readAllBytes(f);
      ZipEntry e = jar.getEntry(n + ".class");
      return e == null ? null : jar.getInputStream(e).readAllBytes();
   }

   public static void main(String[] a) throws Exception {
      Path dir = Path.of(a[1]), src = Path.of(a[2]), more = Path.of(a[3]), out = Path.of(a[4]);
      Map<String, byte[]> ours = new TreeMap<>(), stock = new TreeMap<>(), merged = new TreeMap<>();
      try (ZipFile jar = new ZipFile(a[0]); Stream<Path> w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).toList()) { String n = dir.relativize(f).toString().replace('\\', '/'); ours.put(n.substring(0, n.length() - 6), Files.readAllBytes(f)); }
         ClassFile cf = classFile(ours, jar, more);
         int kept = 0, edited = 0, added = 0, bad = 0, whole = 0;
         Set<String> retyped = new HashSet<>();
         for (var e : ours.entrySet()) { ZipEntry z = jar.getEntry(e.getKey() + ".class"); if (z != null) retyped.addAll(Merge.retyped(e.getKey(), jar.getInputStream(z).readAllBytes(), e.getValue())); }
         for (var e : ours.entrySet()) {
            ZipEntry z = jar.getEntry(e.getKey() + ".class");
            if (z == null) { merged.put(e.getKey(), e.getValue()); continue; }
            byte[] s = jar.getInputStream(z).readAllBytes();
            stock.put(e.getKey(), s);
            Set<Integer> marks = marks(src, e.getKey());
            if (marks == null) { merged.put(e.getKey(), e.getValue()); whole++; continue; }   // src/shims: written from scratch
            try {
               Merge.Result r = Merge.merge(cf, e.getKey(), s, s, e.getValue(), marks, retyped, new ArrayList<>());
               merged.put(e.getKey(), r.bytes()); kept += r.kept(); edited += r.edited(); added += r.added();
               for (String n : r.notes()) System.out.println("note " + e.getKey() + " " + n);
            } catch (Throwable t) { bad++; System.out.println("ERROR " + e.getKey() + ": " + t); if (bad < 4) t.printStackTrace(System.out); }
         }
         System.out.println("methods: the jar's own " + kept + ", edited " + edited + ", new " + added + "; written from scratch " + whole + " classes; errors " + bad);
         ClassFile vf = classFile(merged, jar, more);
         int v = 0;
         for (var e : merged.entrySet()) for (VerifyError x : vf.verify(e.getValue())) if (v++ < 40) System.out.println("VERIFY " + e.getKey() + ": " + x.getMessage().lines().findFirst().orElse(""));
         int l = Link.check(merged, jar, more);
         for (var e : merged.entrySet()) { Path p = out.resolve(e.getKey() + ".class"); Files.createDirectories(p.getParent()); Files.write(p, e.getValue()); }
         System.out.println("verify errors " + v + ", link errors " + l);
         if (bad + v + l > 0) System.exit(1);
      }
   }
}
