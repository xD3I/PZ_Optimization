package pzni.build;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.Stream;
import java.util.zip.*;

/**
 * Phone &lt;spec&gt;: what an image for Zomdroid on an Android phone needs on top of the one for a PC. Runs after Finish and changes work/app.jar:
 * what Zomdroid would change in the game's classes at run time is changed here, and the libraries for other systems are left out.
 * Also written: work/foreign (two classes of the image builder with Android's names and rules), work/phone/lib (SQLite's library, from the
 * game's own jar), work/meta/phone (the start method by its name), work/libs (links to the game's libraries for Meta), work/phone.properties.
 */
public final class Phone {
   private static final Map<String, Integer> done = new TreeMap<>();

   public static void main(String[] a) throws Exception {
      Properties spec = Classes.read(Path.of(a[0]));
      Path work = Classes.path(spec, "work"), game = Classes.path(spec, "game"), lib = work.resolve("phone/lib");
      Files.createDirectories(lib);
      Properties out = new Properties();
      Path from = work.resolve("app.jar"), to = work.resolve("app.phone.jar");
      try (ZipFile jar = new ZipFile(from.toFile()); ZipOutputStream z = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(to), 1 << 20))) {
         String lw = lwjgl(ClassFile.of().parse(Classes.of(jar, jar.getEntry("org/lwjgl/Version.class"))));
         if (!lw.equals(spec.getProperty("lwjgl"))) throw new IllegalStateException("this game has LWJGL " + lw + ", the phone's libraries are for " + spec.getProperty("lwjgl"));
         out.setProperty("version", version(ClassFile.of().parse(Classes.of(jar, jar.getEntry("zombie/core/Core.class")))));
         for (ZipEntry e : Collections.list(jar.entries())) {
            String n = e.getName();
            if (n.equals("org/sqlite/native/Linux-Android/aarch64/libsqlitejdbc.so")) { Files.write(lib.resolve("libsqlitejdbc.so"), Classes.of(jar, e)); continue; }
            // SQLite's feature in the builder wants to see the one of the PC it runs on
            if (n.matches(".*\\.(so|dll|dylib|jnilib|a)(\\.[a-z0-9]+)?") && !n.equals("org/sqlite/native/Linux/x86_64/libsqlitejdbc.so")) { did("libraries for other systems left out"); continue; }
            byte[] b = Classes.of(jar, e);
            Classes.put(z, n, change(n, b));
         }
      }
      Files.move(to, from, StandardCopyOption.REPLACE_EXISTING);
      if (!Files.exists(lib.resolve("libsqlitejdbc.so"))) throw new IllegalStateException("no SQLite library for Android in the game's jar");
      for (String must : List.of("MainScreenState.printSpecs", "MainScreenState.renderVideo", "VideoTexture.getOrCreate", "VideoTexture: libraries", "javafmodJNI: libraries", "UITextBox2.onMouseDown", "UITextBox2.render", "GameWindow.frameStep", "IsoCell.doBuildingInternal", "ShaderUnit", "OpenGL33"))
         if (!done.containsKey(must)) System.out.println("NOT CHANGED: " + must + " looks different in this game");
      System.out.println("for the phone: " + done);

      foreign(Path.of(spec.getProperty("graalvm"), "lib/svm/builder/svm-foreign.jar"), work.resolve("foreign"));

      // Zomdroid's start asks for these by name
      Path meta = Files.createDirectories(work.resolve("meta/phone"));
      Files.writeString(meta.resolve("reachability-metadata.json"), "{\"reflection\":[{\"type\":\"pzni.Start\",\"jniAccessible\":true,\"methods\":[{\"name\":\"main\",\"parameterTypes\":[\"java.lang.String[]\"]}]},"
         + "{\"type\":\"java.lang.String\",\"jniAccessible\":true},{\"type\":\"java.lang.String[]\",\"jniAccessible\":true}]}\n");

      // the game's libraries for Android, those for Linux (Zomdroid runs some of these through its emulator), and the package's
      Path links = Files.createDirectories(work.resolve("libs"));
      try (Stream<Path> s = Files.walk(game, 4)) {
         for (Path f : (Iterable<Path>) s.filter(x -> x.getFileName().toString().endsWith(".so") && Files.isRegularFile(x))::iterator)
            if (!game.relativize(f).toString().startsWith("jre")) Files.createSymbolicLink(links.resolve(game.relativize(f).toString().replace('/', '_')), f);
      }
      try (Stream<Path> s = Stream.concat(Files.list(work.resolve("src/android/lib")), Files.list(lib))) { for (Path f : (Iterable<Path>) s::iterator) Files.createSymbolicLink(links.resolve("lib_" + f.getFileName()), f); }
      try (var w = Files.newBufferedWriter(work.resolve("phone.properties"))) { out.store(w, null); }
   }

   private static void did(String what) { done.merge(what, 1, Integer::sum); }

   private static String lwjgl(ClassModel m) {
      StringBuilder s = new StringBuilder();
      for (String n : List.of("VERSION_MAJOR", "VERSION_MINOR", "VERSION_REVISION"))
         for (FieldModel f : m.fields()) if (f.fieldName().equalsString(n)) s.append(s.isEmpty() ? "" : ".").append(f.findAttribute(Attributes.constantValue()).orElseThrow().constant().constantValue());
      return s.toString();
   }

   /** "42.23.0", from the last new GameVersion(42, 23, 0, "") before it goes into Core.gameVersion. */
   private static String version(ClassModel core) {
      for (MethodModel m : core.methods()) if (m.methodName().equalsString("<clinit>")) {
         List<Object> args = new ArrayList<>();
         for (CodeElement e : m.code().orElseThrow()) {
            if (e instanceof NewObjectInstruction) args.clear();
            else if (e instanceof ConstantInstruction c) args.add(c.constantValue());
            else if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTSTATIC && f.name().equalsString("gameVersion")) return String.join(".", args.stream().filter(Integer.class::isInstance).map(Object::toString).toList());
         }
      }
      throw new IllegalStateException("the game's version is not where it was");
   }

   // --- the game's classes ------------------------------------------------------------------------------------

   private static final ClassDesc PHONE = ClassDesc.of("pzni.Phone"), VOID = ConstantDescs.CD_void, STRING = ConstantDescs.CD_String;

   private static byte[] change(String n, byte[] b) {
      return switch (n) {
         case "zombie/gameStates/MainScreenState.class" -> screen(b);
         case "zombie/core/textures/VideoTexture.class" -> silent(body(b, "getOrCreate", c -> c.aconst_null().areturn()), "VideoTexture", l -> true);
         // Zomdroid has loaded Android's FMOD before the game starts: loaded once more it would look for its Android part in here
         case "fmod/javafmodJNI.class" -> silent(b, "javafmodJNI", l -> l.equals("fmod") || l.equals("fmodstudio"));
         case "zombie/core/opengl/ShaderUnit.class" -> oneUnit(b);
         case "zombie/core/znet/ZNetStatistics.class" -> statistics(b);
         case "org/lwjgl/opengl/GLCapabilities.class" -> oldPath(b);
         case "zombie/ui/UITextBox2.class" -> {
            ClassDesc box = ClassDesc.of("zombie.ui.UITextBox2");
            yield entry(exit(b, "onMouseDown", c -> c.aload(0).invokestatic(PHONE, "tapped", MethodTypeDesc.of(ConstantDescs.CD_Boolean, ConstantDescs.CD_Boolean, box))), "render", c -> c.aload(0).invokestatic(PHONE, "drawn", MethodTypeDesc.of(VOID, box)));
         }
         case "zombie/GameWindow.class" -> exit(b, "frameStep", c -> c.invokestatic(PHONE, "frame", MethodTypeDesc.of(VOID)));
         case "zombie/iso/IsoCell.class" -> {
            ClassDesc tables = ClassDesc.of("se.krka.kahlua.vm.KahluaTable").arrayType();
            yield entry(b, "doBuildingInternal", c -> c.aload(0).getfield(ClassDesc.of("zombie.iso.IsoCell"), "drag", tables).iload(1).invokestatic(PHONE, "building", MethodTypeDesc.of(VOID, tables, ConstantDescs.CD_int)));
         }
         default -> b;
      };
   }

   private static String simple(ClassModel m) { String n = m.thisClass().asInternalName(); return n.substring(n.lastIndexOf('/') + 1); }

   private static byte[] methods(byte[] b, String name, Function<MethodModel, MethodTransform> how) {
      ClassModel m = ClassFile.of().parse(b);
      return Classes.WRITER.transformClass(m, (cb, e) -> {
         if (e instanceof MethodModel x && x.methodName().equalsString(name) && x.code().isPresent()) { cb.transformMethod(x, how.apply(x)); did(simple(m) + "." + name); }
         else cb.with(e);
      });
   }

   /** The method's body as [code]. */
   private static byte[] body(byte[] b, String name, Consumer<CodeBuilder> code) {
      return methods(b, name, x -> (mb, e) -> { if (e instanceof CodeModel) mb.withCode(code); else mb.with(e); });
   }

   private static byte[] entry(byte[] b, String name, Consumer<CodeBuilder> code) {
      return methods(b, name, x -> MethodTransform.transformingCode(new CodeTransform() {
         public void atStart(CodeBuilder c) { code.accept(c); }
         public void accept(CodeBuilder c, CodeElement e) { c.with(e); }
      }));
   }

   private static byte[] exit(byte[] b, String name, Consumer<CodeBuilder> code) {
      return methods(b, name, x -> MethodTransform.transformingCode((c, e) -> { if (e instanceof ReturnInstruction) code.accept(c); c.with(e); }));
   }

   /** The menu: no list of the PC's parts, and the old picture in place of the video (there is no player for it on Android). */
   private static byte[] screen(byte[] b) {
      ClassModel m = ClassFile.of().parse(b);
      boolean old = m.methods().stream().anyMatch(x -> x.methodName().equalsString("renderOriginalBackground") && x.methodType().equalsString("(F)V"));
      return methods(body(b, "printSpecs", CodeBuilder::return_), "renderVideo", x -> (mb, e) -> {
         if (!(e instanceof CodeModel)) { mb.with(e); return; }
         mb.withCode(c -> {
            if (x.methodTypeSymbol().returnType().equals(ConstantDescs.CD_boolean)) c.iconst_0().ireturn();          // the game then draws the picture itself
            else { if (old) c.aload(0).fconst_1().invokevirtual(m.thisClass().asSymbol(), "renderOriginalBackground", MethodTypeDesc.of(VOID, ConstantDescs.CD_float)); c.return_(); }
         });
      });
   }

   /** System.loadLibrary of the libraries [which] does nothing. */
   private static byte[] silent(byte[] b, String name, Predicate<String> which) {
      MethodTypeDesc t = MethodTypeDesc.of(VOID, STRING);
      return Classes.WRITER.transformClass(ClassFile.of().parse(b), ClassTransform.transformingMethodBodies(CodeTransform.ofStateful(() -> new CodeTransform() {
         String last = "";
         public void accept(CodeBuilder c, CodeElement e) {
            if (e instanceof ConstantInstruction k && k.constantValue() instanceof String s) last = s;
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/System") && i.name().equalsString("loadLibrary") && i.typeSymbol().equals(t) && which.test(last)) { c.pop(); did(name + ": libraries"); }
            else c.with(e);
         }
      })));
   }

   /** One text for each shader, not several to link: phones' OpenGL takes only one. */
   private static byte[] oneUnit(byte[] b) {
      return Classes.WRITER.transformClass(ClassFile.of().parse(b), ClassTransform.transformingMethodBodies((c, e) -> {
         if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC && f.name().equalsString("combineShaderSources")) { c.iconst_1(); did("ShaderUnit"); } else c.with(e);
      }));
   }

   /** The game's drawing for OpenGL 2.1, the one every OpenGL of Zomdroid runs, also where the graphics library claims 3.3. */
   private static byte[] oldPath(byte[] b) {
      return Classes.WRITER.transformClass(ClassFile.of().parse(b), ClassTransform.transformingMethodBodies((c, e) -> {
         if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString("OpenGL33")) { c.invokestatic(PHONE, "gl33", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean)); did("OpenGL33"); }
         c.with(e);
      }));
   }

   /** The game's network library for Android still asks for two numbers by the names they had before Build 42.15. */
   private static byte[] statistics(byte[] b) {
      ClassModel m = ClassFile.of().parse(b);
      return ClassFile.of().transformClass(m, ClassTransform.endHandler(c -> {
         for (String n : List.of("BPSLimitByCongestionControl", "BPSLimitByOutgoingBandwidthLimit"))
            if (m.fields().stream().noneMatch(f -> f.fieldName().equalsString(n))) { c.withField(n, ConstantDescs.CD_long, ClassFile.ACC_PUBLIC); did("ZNetStatistics"); }
      }));
   }

   // --- the image builder's calls to native code --------------------------------------------------------------

   /**
    * For Android the builder has the names of Linux' libraries; and it asks for callback code that may only be executed, which ARM
    * processors with that protection cannot clean from their instruction cache (a crash): read and execute.
    */
   private static void foreign(Path jar, Path to) throws Exception {
      Map<String, String> names = Map.of("libc.so.6", "libc.so", "libm.so.6", "libm.so", "libdl.so.2", "libdl.so");
      try (ZipFile z = new ZipFile(jar.toFile())) {
         int[] n = new int[2];
         String look = "com/oracle/svm/core/foreign/RuntimeSystemLookup.class", code = "com/oracle/svm/core/foreign/TrampolineSet.class";
         byte[] a = ClassFile.of().transformClass(ClassFile.of().parse(Classes.of(z, z.getEntry(look))), ClassTransform.transformingMethodBodies((c, e) -> {
            if (e instanceof ConstantInstruction k && names.get(k.constantValue()) != null) { c.ldc(names.get(k.constantValue())); n[0]++; } else c.with(e);
         }));
         byte[] b = ClassFile.of().transformClass(ClassFile.of().parse(Classes.of(z, z.getEntry(code))), ClassTransform.transformingMethodBodies((c, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("protect") && i.owner().asInternalName().endsWith("VirtualMemoryProvider")) { c.iconst_1().ior(); n[1]++; }     // Access.READ
            c.with(e);
         }));
         if (n[0] != 3 || n[1] != 1) throw new IllegalStateException("this GraalVM's native calls look different (" + n[0] + ", " + n[1] + ")");
         for (var e : Map.of(look, a, code, b).entrySet()) { Path f = to.resolve(e.getKey()); Files.createDirectories(f.getParent()); Files.write(f, e.getValue()); }
      }
   }
}
