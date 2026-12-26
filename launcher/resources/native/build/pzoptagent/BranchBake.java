package pzoptagent;

import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** PZ Optimization's condition forms, which its Java agent applies while classes load, applied ahead of time. Works with the installed agent's own classes. */
public final class BranchBake {
   public static Map<String, byte[]> bake(Path game, ZipFile jar) throws Exception {
      Path base = game.resolve("pzopt");
      Map<String, byte[]> out = new TreeMap<>();
      Branches b = Branches.create(base);
      if (b == null) return out;
      for (String c : b.classes()) {
         Path o = base.resolve("overrides").resolve(c + ".class");
         byte[] in;
         if (Files.isRegularFile(o)) in = Files.readAllBytes(o);
         else try (var s = jar.getInputStream(jar.getEntry(c + ".class"))) { in = s.readAllBytes(); }
         byte[] r = b.apply(BranchBake.class.getClassLoader(), c, in);
         if (r != null) out.put(c + ".class", r);
      }
      return out;
   }
}
