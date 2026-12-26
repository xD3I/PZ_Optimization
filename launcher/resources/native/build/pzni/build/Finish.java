package pzni.build;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

/**
 * Finish &lt;spec&gt;: work/app.jar = base.jar + the classes as the mods changed them (work/baked) + the mods' own jars + what stands in for
 * their loader (work/shim). A file the game has already wins over a mod's, as on the game's class path.
 */
public final class Finish {
   public static void main(String[] a) throws Exception {
      Properties spec = Classes.read(Path.of(a[0]));
      Path work = Classes.path(spec, "work");
      String os = spec.getProperty("os");
      List<Classes.Mod> mods = Classes.mods(spec);
      Map<String, byte[]> over = new TreeMap<>();
      Classes.folder(over, work.resolve("baked"), "");
      Classes.folder(over, work.resolve("shim"), "");
      Set<String> seen = new HashSet<>(over.keySet());
      Map<String, byte[]> services = new TreeMap<>();
      StringBuilder jars = new StringBuilder(), packages = new StringBuilder(), versions = new StringBuilder();
      Set<String> tops = new TreeSet<>();
      try (ZipOutputStream z = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(work.resolve("app.jar")), 1 << 20))) {
         List<Path> from = new ArrayList<>(List.of(work.resolve("base.jar")));
         for (Classes.Mod m : mods) from.add(m.jar());
         for (int k = 0; k < from.size(); k++) try (ZipFile jar = new ZipFile(from.get(k).toFile())) {
            Set<String> pkgs = new TreeSet<>();
            for (ZipEntry e : Collections.list(jar.entries())) {
               String n = e.getName();
               if (e.isDirectory()) continue;
               if (n.startsWith("META-INF/services/")) { services.merge(n, Classes.of(jar, e), Finish::lines); continue; }
               if (k > 0) {
                  // a mod's build instructions would run code in the image builder; its natives for other systems only take room
                  if (n.startsWith("META-INF/") || n.equals("module-info.class") || foreign(n, os)) continue;
                  if (n.endsWith(".class")) pkgs.add(n.substring(0, Math.max(0, n.lastIndexOf('/')))); else tops.add(n.indexOf('/') < 0 ? n : n.substring(0, n.indexOf('/')) + "/**");
               }
               if (!seen.add(n) || n.indexOf('$') > 0 && over.containsKey(n.substring(0, n.indexOf('$')) + ".class") && shim(work, n)) continue;
               byte[] b = Classes.of(jar, e);
               if (k > 0 && n.endsWith(".class")) b = domain(b);
               Classes.put(z, n, b);
            }
            if (k > 0) {
               jars.append(sha(from.get(k))).append(' ').append(from.get(k)).append('\n');
               ZipEntry mf = jar.getEntry("META-INF/MANIFEST.MF");
               String v = mf == null ? null : new java.util.jar.Manifest(jar.getInputStream(mf)).getMainAttributes().getValue("Implementation-Version");
               if (v != null) versions.append(k - 1).append(' ').append(v).append('\n');
               for (String p : pkgs) packages.append(k - 1).append(' ').append(p.replace('/', '.')).append('\n');
            }
         }
         for (var e : over.entrySet()) Classes.put(z, e.getKey(), e.getKey().endsWith(".class") && !e.getKey().startsWith("pzni/") ? domain(e.getValue()) : e.getValue());
         for (var e : services.entrySet()) Classes.put(z, e.getKey(), e.getValue());
         Classes.put(z, "pzni/jars.txt", jars.toString().getBytes("UTF-8"));
         Classes.put(z, "pzni/packages.txt", packages.toString().getBytes("UTF-8"));
         Classes.put(z, "pzni/versions.txt", versions.toString().getBytes("UTF-8"));
         Path ex = work.resolve("exposed.txt");
         Classes.put(z, "pzni/exposed.txt", Files.exists(ex) ? Files.readAllBytes(ex) : new byte[0]);
      }
      Files.write(work.resolve("resources.txt"), tops);
      System.out.println("app.jar: " + (Files.size(work.resolve("app.jar")) >> 20) + " MB, " + over.size() + " files changed or added, " + mods.size() + " jars built in");
   }

   /** A class inside one that has a stand-in. */
   private static boolean shim(Path work, String n) { return Files.exists(work.resolve("shim").resolve(n.substring(0, n.indexOf('$')) + ".class")); }

   private static byte[] lines(byte[] a, byte[] b) {
      Set<String> l = new LinkedHashSet<>(new String(a).lines().toList());
      l.addAll(new String(b).lines().toList());
      return (String.join("\n", l) + "\n").getBytes();
   }

   private static boolean foreign(String n, String os) {
      String e = n.substring(n.lastIndexOf('.') + 1);
      return switch (e) { case "dll", "exe" -> !os.equals("windows"); case "so" -> !os.equals("linux"); case "dylib", "jnilib" -> !os.equals("macos"); default -> false; };
   }

   static String sha(Path f) throws Exception {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(f)));
   }

   /** What a class asks and an image answers otherwise, passed to pzni.Baked: the jar it came from (there are none), a thread's state (none is given). */
   private static final Map<String, MethodTypeDesc> ASKS = Map.of(
      "getProtectionDomain", MethodTypeDesc.of(ClassDesc.of("java.security.ProtectionDomain"), ConstantDescs.CD_Class),
      "getImplementationVersion", MethodTypeDesc.of(ConstantDescs.CD_String, ClassDesc.of("java.lang.Package")),
      "getThreadInfo", MethodTypeDesc.of(ClassDesc.of("java.lang.management.ThreadInfo").arrayType(), ClassDesc.of("java.lang.management.ThreadMXBean"), ConstantDescs.CD_long.arrayType(), ConstantDescs.CD_boolean, ConstantDescs.CD_boolean));

   static byte[] domain(byte[] b) {
      ClassModel m;
      try { m = ClassFile.of().parse(b); } catch (Exception e) { return b; }
      boolean any = false;
      for (var e : m.constantPool()) if (e instanceof java.lang.classfile.constantpool.Utf8Entry u && ASKS.containsKey(u.stringValue())) any = true;
      if (!any) return b;
      return Classes.WRITER.transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
         MethodTypeDesc t = e instanceof InvokeInstruction i ? ASKS.get(i.name().stringValue()) : null;
         if (t != null && ((InvokeInstruction) e).owner().asSymbol().equals(t.parameterType(0)) && ((InvokeInstruction) e).typeSymbol().equals(t.dropParameterTypes(0, 1))) cb.invokestatic(ClassDesc.of("pzni.Baked"), ((InvokeInstruction) e).name().stringValue(), t);
         else cb.with(e);
      }));
   }
}
