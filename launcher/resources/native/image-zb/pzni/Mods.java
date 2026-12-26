package pzni;

import java.lang.instrument.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarFile;

/** ZombieBuddy without a Java agent: its Instrumentation is a stand-in that changes nothing, since the changes are in the image already. */
public final class Mods {
   private Mods() { }

   public static void start() {
      me.zed_0xff.zombie_buddy.Agent.premain(System.getProperty("pzni.zombiebuddy", "policy=allow-all"), NONE);
   }

   static void say(String s) { System.out.println("[native image] " + s); }

   /** The player agreed to the mods when the image was made; a jar that was not there then has nothing in here to start. */
   static void known(JarFile j) {
      try {
         String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(j.getName()))));
         for (String s : Baked.JARS) if (s.startsWith(sha)) return;
      } catch (Exception e) { say(j.getName() + ": " + e); }
      throw new IllegalStateException("not built into this native image, convert again or start with Java");
   }

   private static final Instrumentation NONE = new Instrumentation() {
      public void addTransformer(ClassFileTransformer t, boolean r) { addTransformer(t); }
      public void addTransformer(ClassFileTransformer t) { say("no class can change while an image runs: " + t.getClass().getName() + " does nothing"); }
      public boolean removeTransformer(ClassFileTransformer t) { return false; }
      public boolean isRetransformClassesSupported() { return false; }
      public void retransformClasses(Class<?>... c) { say("no class can change while an image runs: " + Arrays.toString(c)); }
      public boolean isRedefineClassesSupported() { return false; }
      public void redefineClasses(ClassDefinition... d) { say("no class can change while an image runs: " + d.length + " asked for"); }
      public boolean isModifiableClass(Class<?> c) { return false; }
      @SuppressWarnings("rawtypes") public Class[] getAllLoadedClasses() { return new Class[0]; }
      @SuppressWarnings("rawtypes") public Class[] getInitiatedClasses(ClassLoader l) { return new Class[0]; }
      public long getObjectSize(Object o) { return 0; }
      public void appendToBootstrapClassLoaderSearch(JarFile j) { known(j); }
      public void appendToSystemClassLoaderSearch(JarFile j) { known(j); }
      public boolean isNativeMethodPrefixSupported() { return false; }
      public void setNativeMethodPrefix(ClassFileTransformer t, String p) { }
      public void redefineModule(Module m, Set<Module> r, Map<String, Set<Module>> e, Map<String, Set<Module>> o, Set<Class<?>> u, Map<Class<?>, List<Class<?>>> p) { }
      public boolean isModifiableModule(Module m) { return false; }
   };
}
