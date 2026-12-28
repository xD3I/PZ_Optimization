package pzoptagent;

import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.invoke.MethodHandles;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Loads the overrides on a game whose projectzomboid.jar is signed (Build 42.22.1 on, 2026-11-04,
 * docs/findings-signed-jar-2026-11-04.md). A class loader refuses unsigned classes in a package that holds signed ones,
 * so a signed jar can no longer be shadowed by loose classes ahead of it on the class path: the game stops before main.
 * The jar is never written and stays verified. This agent hands the JVM our bytes when a class of the jar loads.
 *
 * It does not touch zombie.core.IntegrityReport: the game's report shows this agent (agents=1) and our files (classpath=N).
 *
 * The files (Patches): pzopt/pzopt.patch holds what we changed in the game's classes, pzopt/overrides/ our own classes of the game's
 * packages (not a class path root, so a launcher JSON without the -javaagent argument starts the plain stock game).
 * pzopt/agent/pzopt-agent.jar is this class. A jar of another revision, or with one class that is not the one we built for, gets no patch
 * at all: stock game, no crash.
 *
 * premain must never throw: the JVM would not start, and the player would have no game.
 */
public final class Agent {
   static volatile int failed; // classes left as the jar has them because of an error (PatchesTest)

   private Agent() {
   }

   public static void premain(String args, Instrumentation inst) {
      try {
         install(inst);
      } catch (Throwable t) {
         log("not active, the game runs stock: " + t);
      }
   }

   /**
    * stdout of premain reaches neither console.txt nor the launcher's output, so the line also goes to pzopt/agent.log in the
    * game's user folder: the launch's -cachedir=, else Zomboid (issues 136, 142, 150: it always went to the default folder).
    */
   static void log(String s) {
      System.out.println("[pzopt-agent] " + s);
      try {
         Path dir = Settings.zomboidDir().toPath().resolve("pzopt");
         Files.createDirectories(dir);
         Path file = dir.resolve("agent.log");
         if (Files.isRegularFile(file) && Files.size(file) > 65536) {
            Files.delete(file); // a line or two a boot: start over rather than grow without end
         }
         Files.writeString(file, java.time.LocalDateTime.now().withNano(0) + " " + s + System.lineSeparator(),
            StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
      } catch (Throwable ignored) {
      }
   }

   private static void install(Instrumentation inst) throws Exception {
      // <game>/pzopt/agent/pzopt-agent.jar
      Path base = Path.of(Agent.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().getParent().getParent();
      Path jarPath = gameJar();
      if (jarPath == null) {
         log("no projectzomboid.jar on the class path; not active");
         return;
      }
      String revision = builtRevision(base.resolve("build-info.properties"));
      Patches patches = Patches.load(base);
      try (JarFile jar = new JarFile(jarPath.toFile(), false)) {
         JarEntry version = jar.getJarEntry("zombie/GitVersion.class");
         if (version == null || revision.isEmpty() || !revision.equals(patches.revision) || !contains(jar, version, revision)) {
            log("PZ Optimization was built for revision " + revision + ", which is not this game's; the game runs stock");
            return;
         }
         List<String> bad = patches.check(jar);
         if (!bad.isEmpty()) {
            log(bad.size() + " files are not the ones PZ Optimization was built for (" + String.join(", ", bad.subList(0, Math.min(4, bad.size())))
               + "): the game runs stock. Fix: install PZ Optimization again; if that does not help, verify the game's files in Steam.");
            return;
         }
      }
      Set<String> ours = patches.names();
      ClassLoader system = ClassLoader.getSystemClassLoader();
      // Another Java agent whose premain ran first may have loaded game classes we replace (ZombieBuddy 2.3.4 loads
      // KahluaThread, LuaCaller and KahluaConverterManager in its premain). Ours add fields and methods, so they cannot be
      // redefined afterwards, and a mix of its stock copies with the rest of ours fails with NoSuchMethodError /
      // NoSuchFieldError mid-game. Then nothing is replaced: the stock game, and a line saying how to fix the order.
      List<String> early = loadedOfOurs(inst, ours, system);
      if (!early.isEmpty()) {
         log("another Java agent started before PZ Optimization's and already loaded " + early.size()
            + " of the game classes it replaces (" + String.join(", ", early.subList(0, Math.min(4, early.size())))
            + "): the game runs stock. Fix: put -javaagent:pzopt/agent/pzopt-agent.jar before the other agent"
            + " (ZombieBuddy's -javaagent / -agentlib:zbNative) in ProjectZomboid64.json or the launch options; the installer does that.");
         return;
      }
      Branches branches = Branches.forms(base, patches); // the conditions pass, null when it is off
      inst.addTransformer(new ClassFileTransformer() {
         @Override
         public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] stock) {
            if (loader != system || name == null) {
               return null;
            }
            boolean mine = patches.patches(name), form = branches != null && branches.has(name);
            if (!mine && !form) {
               return null;
            }
            try {
               byte[] plain = mine ? patched(patches, name, stock, jarPath) : stock;
               byte[] out = form ? branches.apply(loader, name, plain) : null;
               return out != null ? out : mine ? plain : null;
            } catch (Throwable e) {
               failed++;
               log("could not patch " + name + ", using the jar's class: " + e);
               return null;
            }
         }
      });
      Rewrite.install(inst); // dev: -Dpzopt.dsRewrite, after the overrides' transformer so that it sees their bytes too
      int defined = defineModOnly(patches, system);
      log("active for revision " + revision + ": " + ours.size() + " classes (" + defined + " new in game packages)");
   }

   /**
    * Our classes the jar does not have (inner classes such as FBORenderCell$PzoptBakeCell): the class path cannot find them,
    * so they are defined now, beside a class of their package. They get that class's protection domain, the only one the
    * package accepts. A superclass among them comes first: what fails is tried again after the others.
    */
   private static int defineModOnly(Patches patches, ClassLoader system) throws IOException {
      List<String> modOnly = patches.added();
      Set<String> ours = patches.names();
      int defined = 0;
      List<String> pending = modOnly;
      Throwable last = null;
      while (!pending.isEmpty()) {
         List<String> next = new ArrayList<>();
         for (String name : pending) {
            try {
               int dollar = name.indexOf('$');
               String outer = dollar < 0 ? anchor(name, ours, modOnly) : name.substring(0, dollar);
               Class<?> anchor = Class.forName(outer.replace('/', '.'), false, system);
               MethodHandles.privateLookupIn(anchor, MethodHandles.lookup()).defineClass(patches.bytes(name, null));
               defined++;
            } catch (ReflectiveOperationException | LinkageError e) {
               next.add(name);
               last = e;
            }
         }
         if (next.size() == pending.size()) {
            log(next.size() + " new classes could not be defined, first " + next.get(0) + ": " + last);
            break;
         }
         pending = next;
      }
      return defined;
   }

   /** Another agent that ran before ours may have changed the class: then its change is left out, as it always was, and ours goes on the jar's bytes. */
   private static byte[] patched(Patches patches, String name, byte[] stock, Path jarPath) throws IOException {
      if (!patches.fits(name, stock)) {
         try (JarFile jar = new JarFile(jarPath.toFile(), false); InputStream in = jar.getInputStream(jar.getJarEntry(name + ".class"))) {
            stock = in.readAllBytes();
         }
         log(name + " was changed by another Java agent before PZ Optimization's; that change is left out");
      }
      return patches.bytes(name, stock);
   }

   /** Classes we replace that the system loader already holds (loaded before our transformer existed). */
   private static List<String> loadedOfOurs(Instrumentation inst, Set<String> ours, ClassLoader system) {
      List<String> early = new ArrayList<>();
      for (Class<?> c : inst.getAllLoadedClasses()) {
         if (c.getClassLoader() == system && ours.contains(c.getName().replace('.', '/'))) {
            early.add(c.getName());
         }
      }
      early.sort(null);
      return early;
   }

   /** A class of the jar in the package of a new top-level class. */
   private static String anchor(String name, Set<String> ours, List<String> modOnly) throws ClassNotFoundException {
      String pkg = name.substring(0, name.lastIndexOf('/') + 1);
      for (String c : ours) {
         if (!modOnly.contains(c) && c.startsWith(pkg) && c.indexOf('/', pkg.length()) < 0) {
            return c;
         }
      }
      throw new ClassNotFoundException("no class of the jar next to " + name);
   }

   private static Path gameJar() {
      for (String e : System.getProperty("java.class.path", "").split(java.io.File.pathSeparator)) {
         if (e.endsWith("projectzomboid.jar")) {
            return Path.of(e).toAbsolutePath();
         }
      }
      return null;
   }

   private static String builtRevision(Path buildInfo) throws IOException {
      Properties p = new Properties();
      try (InputStream in = Files.newInputStream(buildInfo)) {
         p.load(in);
      }
      return p.getProperty("revision", "").trim();
   }

   /** GitVersion.REVISION is a constant: its text is in the class file. Nothing of the game is loaded for this. */
   private static boolean contains(JarFile jar, JarEntry e, String text) throws IOException {
      try (InputStream in = jar.getInputStream(e)) {
         return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1).contains(text);
      }
   }
}
