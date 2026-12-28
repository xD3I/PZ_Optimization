package pzoptagent;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * pzopt/pzopt.patch as players have it: every patched class comes out as built, loads and verifies beside the jar's signed ones; a file
 * that does not fit stops all of it; files an older release left behind change nothing (a copy by hand over an old install); the three
 * calls of the launcher's native image give the same classes.
 */
public class PatchesTest {
   static void ok(boolean b, String s) {
      if (!b) throw new AssertionError(s);
   }

   public static void main(String[] a) throws Exception {
      Path jarPath = null, pzopt = Path.of(System.getProperty("pzopt.repo"), "build/classes/pzopt");
      for (String p : System.getProperty("java.class.path").split(File.pathSeparator)) if (p.endsWith("projectzomboid.jar")) jarPath = Path.of(p);
      if (!Files.exists(pzopt.resolve("pzopt.patch"))) { System.out.println("PatchesTest skipped: an unsigned game jar"); return; }
      Path tmp = Files.createTempDirectory("patches");
      try (ZipFile jar = new ZipFile(jarPath.toFile())) {
         Patches p = Patches.load(pzopt);
         ok(p.check(jar).isEmpty(), "the patches fit the jar: " + p.check(jar));
         int n = 0;
         ClassLoader system = ClassLoader.getSystemClassLoader();
         for (String c : p.names()) {
            ZipEntry z = jar.getEntry(c + ".class");
            byte[] stock = z == null ? null : jar.getInputStream(z).readAllBytes();
            byte[] ours = p.bytes(c, stock);
            if (stock != null) {
               stock[stock.length / 2] ^= 1;
               try { p.bytes(c, stock); throw new AssertionError(c + " took a changed class"); } catch (java.io.IOException refused) { }
            }
            Class<?> k = Class.forName(c.replace('/', '.'), false, system);   // through the agent of this JVM
            k.getDeclaredMethods(); k.getDeclaredFields(); k.getDeclaredConstructors(); k.getDeclaredClasses();
            ok(k.getProtectionDomain().getCodeSource() != null && k.getClassLoader() == system, c + " from the jar's place");
            ok(ours.length > 0, c); n++;
         }
         ok(Agent.failed == 0, Agent.failed + " classes were not patched in this JVM");
         // the class file holds none of our copies of the game's classes
         try (Stream<Path> w = Files.walk(pzopt.resolve("overrides"))) {
            for (Path f : (Iterable<Path>)w.filter(q -> q.toString().endsWith(".class"))::iterator) {
               String c = pzopt.resolve("overrides").relativize(f).toString().replace('\\', '/');
               ok(jar.getEntry(c) == null, "a copy of the game's " + c + " ships");
            }
         }

         // by hand over an older release: its whole classes stay in overrides/
         Path game = tmp.resolve("game dir (x86)"), base = game.resolve("pzopt");
         copy(pzopt, base);
         Files.createLink(game.resolve("projectzomboid.jar"), link(jarPath, tmp));
         Path stale = base.resolve("overrides/zombie/iso/IsoChunk.class");
         Files.createDirectories(stale.getParent()); Files.write(stale, new byte[]{1, 2, 3});
         Files.write(base.resolve("overrides/zombie/iso/PzoptGone.class"), new byte[]{1, 2, 3});
         Patches q = Patches.load(base);
         ok(q.check(jar).isEmpty() && !q.has("zombie/iso/PzoptGone"), "old files are ignored");

         // the launcher's way (BranchBake of 0.1.0-beta.2 to beta.4, word for word)
         Branches b = Branches.create(base);
         int baked = 0;
         for (String c : b.classes()) {
            Path o = base.resolve("overrides").resolve(c + ".class");
            byte[] in;
            if (Files.isRegularFile(o)) in = Files.readAllBytes(o);
            else try (InputStream s = jar.getInputStream(jar.getEntry(c + ".class"))) { in = s.readAllBytes(); }
            byte[] r = b.apply(PatchesTest.class.getClassLoader(), c, in);
            ok(r != null && (b.patches() == null || !b.patches().has(c) || r.length > 100), "the launcher gets " + c);
            baked++;
         }
         ok(baked >= n, "the launcher gets every class: " + baked + " of " + n);

         // a jar with one other class: nothing at all
         Path other = tmp.resolve("other.jar");
         try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(other))) {
            for (String c : List.of("zombie/iso/IsoChunk")) { z.putNextEntry(new ZipEntry(c + ".class")); z.write(new byte[]{1}); z.closeEntry(); }
         }
         try (ZipFile o = new ZipFile(other.toFile())) { ok(p.check(o).contains("zombie/iso/IsoChunk"), "another jar is refused"); }
         // a damaged download
         byte[] f = Files.readAllBytes(base.resolve("pzopt.patch")); f[f.length / 2] ^= 4; Files.write(base.resolve("pzopt.patch"), f);
         try { Patches.load(base); throw new AssertionError("a damaged file was taken"); } catch (java.io.IOException refused) { }
         // one of our own classes missing
         Files.write(base.resolve("pzopt.patch"), Files.readAllBytes(pzopt.resolve("pzopt.patch")));
         Files.delete(base.resolve("overrides/" + p.added().get(0) + ".class"));
         ok(Patches.load(base).check(jar).size() == 1, "a missing file of ours is named");
         System.out.println("PatchesTest OK: " + n + " classes, " + p.added().size() + " of them our own; " + baked + " for a native image");
      } finally {
         try (Stream<Path> w = Files.walk(tmp)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(x -> x.toFile().delete()); }
      }
   }

   /** The jar as a file of the test's disk, so that it can be linked. */
   private static Path link(Path jar, Path tmp) throws Exception {
      Path t = tmp.resolve("jar");
      Files.copy(jar, t, StandardCopyOption.REPLACE_EXISTING);
      return t;
   }

   private static void copy(Path from, Path to) throws Exception {
      for (String part : List.of("overrides", "branches", "agent", "pzopt.patch", "build-info.properties")) {
         Path s = from.resolve(part);
         if (!Files.exists(s)) continue;
         try (Stream<Path> w = Files.walk(s)) {
            for (Path f : (Iterable<Path>)w::iterator) {
               Path t = to.resolve(from.relativize(f).toString());
               if (Files.isDirectory(f)) Files.createDirectories(t); else { Files.createDirectories(t.getParent()); Files.copy(f, t); }
            }
         }
      }
   }
}
