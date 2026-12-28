package pzni;

import java.io.*;
import java.lang.management.*;
import java.nio.file.Path;
import java.security.*;
import java.util.*;

/** What the build put beside the game's classes: the mods' jars and packages. */
public final class Baked {
   private Baked() { }

   static List<String> lines(String f) {
      try (InputStream in = Baked.class.getResourceAsStream("/pzni/" + f)) {
         return in == null ? List.of() : new String(in.readAllBytes(), "UTF-8").lines().filter(s -> !s.isBlank()).toList();
      } catch (IOException e) { return List.of(); }
   }

   /** The jars built in, their sha256 first. */
   static final List<String> JARS = lines("jars.txt");
   private static final Map<String, Integer> PACKAGES = new HashMap<>();
   static { for (String s : lines("packages.txt")) PACKAGES.putIfAbsent(s.substring(s.indexOf(' ') + 1), Integer.parseInt(s.substring(0, s.indexOf(' ')))); }

   /** In place of Class.getProtectionDomain in the mods: the jar the class came from before the image was made. */
   public static ProtectionDomain getProtectionDomain(Class<?> c) {
      try {
         Integer k = PACKAGES.get(c.getPackageName());
         Path p = k != null ? Path.of(JARS.get(k).substring(65)) : c.getClassLoader() == null ? null : Path.of("projectzomboid.jar").toAbsolutePath();
         if (p != null) return new ProtectionDomain(new CodeSource(p.toUri().toURL(), (java.security.cert.Certificate[]) null), null, c.getClassLoader(), null);
      } catch (Exception e) { System.out.println("[native image] no jar known for " + c.getName() + ": " + e); }
      return c.getProtectionDomain();
   }

   /** In place of Package.getImplementationVersion in the mods: from the manifest of that jar. */
   public static String getImplementationVersion(Package p) {
      Integer k = PACKAGES.get(p.getName());
      if (k != null) for (String s : lines("versions.txt")) if (s.startsWith(k + " ")) return s.substring(s.indexOf(' ') + 1);
      return p.getImplementationVersion();
   }

   /** In place of ThreadMXBean.getThreadInfo in the mods: an image gives no entries at all where Java gives one, or null, for each thread. */
   public static ThreadInfo[] getThreadInfo(ThreadMXBean b, long[] ids, boolean monitors, boolean locks) {
      return Arrays.copyOf(b.getThreadInfo(ids, monitors, locks), ids.length);
   }
}
