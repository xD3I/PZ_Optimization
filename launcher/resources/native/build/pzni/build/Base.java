package pzni.build;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import java.util.zip.*;

/**
 * Base &lt;spec&gt;: the game's jar, with PZ Optimization's classes in the place of the game's as its Java agent puts them while the game
 * runs, as one jar: work/base.jar. work/branch.properties says what the agent would have set for its condition forms.
 */
public final class Base {
   public static void main(String[] a) throws Exception {
      Properties spec = Classes.read(Path.of(a[0]));
      Path game = Classes.path(spec, "game"), work = Classes.path(spec, "work");
      Map<String, byte[]> ours = new TreeMap<>();
      Properties branch = new Properties();
      try (ZipFile jar = new ZipFile(game.resolve("projectzomboid.jar").toFile())) {
         if (spec.getProperty("pzopt", "true").equals("true")) {
            Classes.folder(ours, game.resolve("pzopt"), "pzopt/");
            ours.keySet().removeIf(n -> n.startsWith("pzopt/overrides/") || n.startsWith("pzopt/agent/") || n.startsWith("pzopt/uninstall/"));
            Classes.folder(ours, game.resolve("pzopt/overrides"), "");
            Path agent = game.resolve("pzopt/agent/pzopt-agent.jar");
            if (Files.isRegularFile(agent)) branches(game, jar, ours, branch);
         }
         for (String n : List.of("zombie/vehicles/ClipperOffset.class", "zombie/gameStates/MainScreenState.class", "org/lwjglx/opengl/Display$Callbacks.class")) {
            byte[] b = ours.containsKey(n) ? ours.get(n) : jar.getEntry(n) == null ? null : Classes.of(jar, jar.getEntry(n));
            byte[] r = b == null ? null : n.contains("Clipper") ? clipper(b) : n.contains("Display") ? callbacks(b) : specs(b);
            if (r != null) ours.put(n, r);
         }
         Path out = work.resolve("base.jar");
         int kept = 0;
         try (ZipOutputStream z = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(out), 1 << 20))) {
            Classes.put(z, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nMulti-Release: true\r\n\r\n".getBytes());
            for (ZipEntry e : Collections.list(jar.entries())) {
               String n = e.getName(), up = n.toUpperCase(Locale.ROOT);
               if (e.isDirectory() || ours.containsKey(n) || n.equals("META-INF/MANIFEST.MF")) continue;
               if (n.startsWith("META-INF/") && (up.endsWith(".SF") || up.endsWith(".RSA") || up.endsWith(".DSA") || up.endsWith(".EC"))) continue;
               if (n.startsWith("META-INF/versions/25/org/lwjgl/")) continue;   // LWJGL's form for Java 25 makes classes while it runs
               Classes.put(z, n, Classes.of(jar, e)); kept++;
            }
            for (var e : ours.entrySet()) Classes.put(z, e.getKey(), e.getValue());
         }
         System.out.println(kept + " files of the game, " + ours.size() + " of PZ Optimization or changed");
      }
      try (var w = Files.newBufferedWriter(work.resolve("branch.properties"))) { branch.store(w, null); }
   }

   /** The agent's condition forms, by the agent itself (it reads the player's setting). Its classes are not public. */
   private static void branches(Path game, ZipFile jar, Map<String, byte[]> ours, Properties out) {
      try {
         Class<?> bake = Class.forName("pzoptagent.BranchBake");
         @SuppressWarnings("unchecked") Map<String, byte[]> made = (Map<String, byte[]>) bake.getMethod("bake", Path.class, ZipFile.class).invoke(null, game, jar);
         ours.putAll(made);
         for (String k : List.of("pzopt.branch.mode", "pzopt.branch.ids")) if (System.getProperty(k) != null) out.setProperty(k, System.getProperty(k));
         System.out.println("condition forms: " + made.size() + " classes");
      } catch (Throwable t) {   // an older PZ Optimization without them
         System.out.println("condition forms: none (" + t + ")");
      }
   }

   /**
    * libPZClipper reads ClipperOffset.address with the field id it asked Clipper for. That holds in the game's Java by chance; an
    * image lays the two classes out differently until they have the same fields.
    */
   static byte[] clipper(byte[] b) {
      ClassDesc buffer = ClassDesc.of("java.nio.ByteBuffer");
      ClassModel m = ClassFile.of().parse(b);
      if (m.fields().stream().anyMatch(f -> f.fieldTypeSymbol().equals(buffer)) || m.fields().stream().noneMatch(f -> f.fieldName().equalsString("address"))) return null;
      return ClassFile.of().transformClass(m, ClassTransform.endHandler(c -> c.withField("bb", buffer, ClassFile.ACC_PRIVATE)));
   }

   /**
    * The game frees its GLFW error callback and closes the window after that. Where the closing reports an error (EGL on Wayland on a laptop
    * with two graphics chips), GLFW calls what was freed: the game's Java gets away with it, an image ended in a crash. Unhooked first here.
    */
   static byte[] callbacks(byte[] b) {
      ClassModel m = ClassFile.of().parse(b);
      ClassDesc glfw = ClassDesc.of("org.lwjgl.glfw.GLFW"), callback = ClassDesc.of("org.lwjgl.glfw.GLFWErrorCallback"), given = ClassDesc.of("org.lwjgl.glfw.GLFWErrorCallbackI");
      if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("releaseCallbacks"))) return null;
      return Classes.WRITER.transformClass(m, ClassTransform.transformingMethods(x -> x.methodName().equalsString("releaseCallbacks"),
         MethodTransform.transformingCode(new CodeTransform() {
            public void atStart(CodeBuilder c) { c.aconst_null().invokestatic(glfw, "glfwSetErrorCallback", MethodTypeDesc.of(callback, given)).pop(); }
            public void accept(CodeBuilder c, CodeElement e) { c.with(e); }
         })));
   }

   /** The boot prints the PC's parts and survives an Exception there; what an image lacks is an Error. */
   static byte[] specs(byte[] b) {
      ClassModel m = ClassFile.of().parse(b);
      ClassDesc link = ClassDesc.of("java.lang.UnsatisfiedLinkError"), any = ClassDesc.of("java.lang.Throwable");
      int[] n = new int[1];
      byte[] r = Classes.WRITER.transformClass(m, ClassTransform.transformingMethods(
         x -> x.code().isPresent() && x.code().get().elementStream().anyMatch(e -> e instanceof NewObjectInstruction o && o.className().asInternalName().startsWith("oshi/SystemInfo")),
         MethodTransform.transformingCode((cb, e) -> {
            if (e instanceof ExceptionCatch c && c.catchType().isPresent() && c.catchType().get().asSymbol().equals(link)) {
               cb.exceptionCatch(c.tryStart(), c.tryEnd(), c.handler(), any); n[0]++;
            } else cb.with(e);
         })));
      return n[0] == 0 ? null : r;
   }
}
