package pzni.build;

import java.lang.instrument.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.security.ProtectionDomain;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.*;

/**
 * Bake &lt;spec&gt;: ZombieBuddy's Java mods put into the classes ahead of time. Its own engine applies each mod's patches here, as it does
 * in the game, but to classes that are only loaded, never started: no window, no game. What the classes look like after it is
 * written to work/baked, and what the mods hand to Lua to work/exposed.txt. The mods' own Main runs in the image, not here.
 */
public final class Bake {
   private static final String ZB = "me.zed_0xff.zombie_buddy.";
   private static Instrumentation inst;
   private static final Map<String, byte[]> first = new ConcurrentHashMap<>(), last = new ConcurrentHashMap<>(), redefined = new ConcurrentHashMap<>();

   private record Note(Map<String, byte[]> to) implements ClassFileTransformer {
      public byte[] transform(ClassLoader l, String n, Class<?> c, ProtectionDomain d, byte[] b) { if (l != null && n != null) to.put(n, b.clone()); return null; }
   }

   public static void premain(String a, Instrumentation i) { inst = i; i.addTransformer(new Note(first), true); }

   public static void main(String[] a) throws Throwable {
      Properties spec = Classes.read(Path.of(a[0]));
      Path work = Classes.path(spec, "work"), out = work.resolve("baked");
      List<Classes.Mod> mods = Classes.mods(spec);
      ClassLoader l = Bake.class.getClassLoader();
      Class<?> loader = Class.forName(ZB + "Loader"), engine = Class.forName(ZB + "PatchEngine");
      Instrumentation spy = (Instrumentation) Proxy.newProxyInstance(l, new Class<?>[] {Instrumentation.class}, (p, m, v) -> {
         if (m.getName().equals("redefineClasses")) for (ClassDefinition d : (ClassDefinition[]) v[0]) redefined.put(d.getDefinitionClass().getName().replace('.', '/'), d.getDefinitionClassFile());
         try { return m.invoke(inst, v); } catch (InvocationTargetException e) { throw e.getCause(); }
      });
      set(loader, "g_instrumentation", spy);
      @SuppressWarnings("unchecked") Set<Path> known = (Set<Path>) get(loader, "g_known_jars");
      Method apply = engine.getMethod("applyPatches", String.class, ClassLoader.class);
      List<String> pkgs = new ArrayList<>(List.of(ZB + "patches"));
      for (Classes.Mod m : mods) if (!(m.pkg() + ".").equals(ZB)) { known.add(m.jar().toRealPath()); pkgs.add(m.pkg()); }
      for (String p : pkgs) { System.out.println("patches of " + p); apply.invoke(null, p, null); }

      inst.addTransformer(new Note(last), true);
      List<Path> jars = new ArrayList<>(List.of(work.resolve("base.jar")));
      for (Classes.Mod m : mods) jars.add(m.jar());
      Set<String> ours = new HashSet<>();
      int missing = 0;
      for (Path j : jars) try (ZipFile z = new ZipFile(j.toFile())) {
         for (ZipEntry e : Collections.list(z.entries())) {
            String n = e.getName();
            if (!n.endsWith(".class") || n.startsWith("META-INF") || n.endsWith("module-info.class") || n.endsWith("package-info.class")) continue;
            ours.add(n.substring(0, n.length() - 6));
            try { Class.forName(n.substring(0, n.length() - 6).replace('/', '.'), false, l); } catch (Throwable t) { missing++; }
         }
      }
      int fixed = 0;
      for (Class<?> c : inst.getAllLoadedClasses()) {   // loaded before the last note was in place
         String n = c.getName().replace('.', '/');
         if (!ours.contains(n) || last.containsKey(n) || !inst.isModifiableClass(c)) continue;
         try { inst.retransformClasses(c); } catch (Throwable t) { System.out.println("cannot read " + n + " again: " + t); fixed++; }
      }
      Map<String, byte[]> made = new TreeMap<>(redefined);
      for (var e : last.entrySet()) {
         byte[] f = first.get(e.getKey());
         if (ours.contains(e.getKey()) && f != null && !Arrays.equals(f, e.getValue()) && !redefined.containsKey(e.getKey())) made.put(e.getKey(), e.getValue());
      }
      for (var e : made.entrySet()) { Path f = out.resolve(e.getKey() + ".class"); Files.createDirectories(f.getParent()); Files.write(f, e.getValue()); }

      // what ByteBuddy would put into a changed class's fields when that class starts: an image has nobody who does it
      try {
         for (var e : ((Map<?, ?>) get(Class.forName("net.bytebuddy.dynamic.Nexus"), "TYPE_INITIALIZERS")).entrySet()) System.out.println("not built in: " + e.getKey() + " starts with " + e.getValue());
      } catch (ClassNotFoundException e) { }

      StringBuilder x = new StringBuilder();
      Class<?> ex = Class.forName(ZB + "Exposer");
      for (Object c : (Collection<?>) ex.getMethod("getExposedClasses").invoke(null)) x.append("class ").append(((Class<?>) c).getName()).append('\n');
      for (Object c : (Collection<?>) ex.getMethod("getClassesWithGlobalLuaMethod").invoke(null)) x.append("global ").append(((Class<?>) c).getName()).append('\n');
      Files.writeString(work.resolve("exposed.txt"), x);
      System.out.println(made.size() + " classes changed by the mods, " + missing + " classes cannot load, " + fixed + " unread; " + x.toString().lines().count() + " classes for Lua");
      System.exit(0);
   }

   private static Object get(Class<?> c, String f) throws Exception { Field x = c.getDeclaredField(f); x.setAccessible(true); return x.get(null); }
   private static void set(Class<?> c, String f, Object v) throws Exception { Field x = c.getDeclaredField(f); x.setAccessible(true); x.set(null, v); }
}
