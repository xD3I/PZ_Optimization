package pzni.build;

import java.lang.annotation.Annotation;
import java.lang.classfile.*;
import java.lang.classfile.constantpool.*;
import java.lang.classfile.instruction.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/**
 * Meta &lt;spec&gt;: what the image has to keep reachable by name (reflection, JNI, native calls, resources), read from the classes of
 * work/app.jar themselves, so it follows the game's version, the mods and the system. A list recorded in one run of the game
 * (trace.json) only adds what the Java library and the game's libraries ask for by names no class shows.
 */
public final class Meta {
   private static final String ALL = "\"allDeclaredFields\":true,\"allDeclaredMethods\":true,\"allDeclaredConstructors\":true", LUA = "\"allPublicMethods\":true,\"allPublicConstructors\":true,\"allPublicFields\":true",
      JNI = "\"jniAccessible\":true," + ALL;
   private static final List<String> refl = new ArrayList<>(), res = new ArrayList<>();
   private static final Map<String, Integer> count = new TreeMap<>();
   private static final Map<String, ClassModel> models = new LinkedHashMap<>();
   private static ClassLoader loader;

   private static void type(String why, String name, String what) {
      count.merge(why, 1, Integer::sum);
      refl.add("{\"type\":\"" + name + "\"" + (what.isEmpty() ? "" : "," + what) + "}");
   }

   private static Class<?> cls(String n) { try { return Class.forName(n.replace('/', '.'), false, loader); } catch (Throwable t) { return null; } }

   public static void main(String[] a) throws Exception {
      Properties spec = Classes.read(Path.of(a[0]));
      Path work = Classes.path(spec, "work");
      String os = spec.getProperty("os");
      List<Classes.Mod> mods = Classes.mods(spec);
      loader = Meta.class.getClassLoader();
      Set<String> modClasses = new HashSet<>();
      for (Classes.Mod m : mods) try (ZipFile z = new ZipFile(m.jar().toFile())) { z.stream().filter(e -> e.getName().endsWith(".class") && !e.getName().startsWith("META-INF")).forEach(e -> modClasses.add(e.getName().substring(0, e.getName().length() - 6))); }
      try (ZipFile z = new ZipFile(work.resolve("app.jar").toFile())) {
         for (ZipEntry e : Collections.list(z.entries())) {
            String n = e.getName();
            if (n.endsWith(".class") && !n.startsWith("META-INF") && !n.endsWith("-info.class")) try { models.put(n.substring(0, n.length() - 6), ClassFile.of().parse(Classes.of(z, e))); } catch (Exception x) { System.out.println("not read " + n + ": " + x); }
         }
      }
      lua();
      jni(Classes.path(spec, "game"), work.resolve("app.jar"));
      xml();
      library();
      system(os);
      // Java's pictures (ImageIO, Java2D): Windows' awt.dll asks for other names than Linux' library, where recorded.json.gz comes from
      if (os.equals("windows")) for (String l : Files.readAllLines(work.resolve("src/recorded-windows.json"))) if (!l.isBlank()) { count.merge("pictures", 1, Integer::sum); refl.add(l); }
      if (!mods.isEmpty()) mods(modClasses, Files.readAllLines(work.resolve("exposed.txt")), Files.readAllLines(work.resolve("resources.txt")));
      Ffm f = new Ffm();
      f.scan(models.entrySet().stream().filter(e -> !e.getKey().startsWith("org/lwjgl/") && uses(e.getValue(), "java/lang/foreign/")).map(Map.Entry::getValue).toList());
      count.put("native calls", f.downcalls.size()); count.put("native calls not understood", f.unread); count.put("native callbacks", f.upcalls.size());
      for (String g : List.of("pzopt/**/*.properties", "pzopt/*.properties", "pzni/*")) res.add(g);
      Path out = work.resolve("meta/generated");
      Files.createDirectories(out);
      Files.writeString(out.resolve("reachability-metadata.json"), "{\"reflection\":[\n" + String.join(",\n", new LinkedHashSet<>(refl)) + "\n],\n\"resources\":["
         + String.join(",", new LinkedHashSet<>(res).stream().map(g -> "{\"glob\":\"" + g + "\"}").toList()) + "],\n\"foreign\":{\"downcalls\":[\n" + String.join(",\n", f.downcalls) + "\n],\"upcalls\":[" + String.join(",\n", f.upcalls) + "]}}\n");
      System.out.println(models.size() + " classes read; " + count);
   }

   private static boolean uses(ClassModel m, String prefix) {
      for (PoolEntry e : m.constantPool()) if (e instanceof ClassEntry c && c.asInternalName().startsWith(prefix)) return true;
      return false;
   }

   // --- Lua: every class LuaManager hands out, and each class of the game that is one of those by its parents (the game hands
   // such a class out the first time it meets it). Their hidden fields too: getClassFieldVal reads them.
   private static void lua() {
      Set<String> given = new LinkedHashSet<>();
      ClassModel ex = models.get("zombie/Lua/LuaManager$Exposer");
      if (ex != null) for (PoolEntry e : ex.constantPool()) if (e instanceof ClassEntry c && !c.asInternalName().startsWith("[")) given.add(c.asInternalName());
      // some hand theirs to the exposer in a method of their own: setExposed(X.class)
      for (ClassModel m : models.values()) for (MethodModel x : m.methods()) if (x.methodType().stringValue().contains("Lzombie/Lua/LuaManager$Exposer;") && x.code().isPresent())
         for (CodeElement e : x.code().get()) if (e instanceof ConstantInstruction c && c.constantValue() instanceof java.lang.constant.ClassDesc d && d.isClassOrInterface()) given.add(d.descriptorString().substring(1, d.descriptorString().length() - 1));
      Map<String, Boolean> known = new HashMap<>();
      for (String s : given) known.put(s, true);
      for (String s : given) type("Lua", s.replace('/', '.'), LUA + (s.startsWith("zombie/") ? ",\"allDeclaredFields\":true" : ""));
      for (String s : models.keySet()) if (s.startsWith("zombie/") && !given.contains(s) && lua(s, known, 0)) type("Lua by their parents", s.replace('/', '.'), LUA + ",\"allDeclaredFields\":true");
      type("Lua", "zombie.Lua.LuaManager$GlobalObject", LUA + ",\"allDeclaredMethods\":true");
   }

   private static boolean lua(String s, Map<String, Boolean> known, int depth) {
      Boolean k = known.get(s);
      if (k != null) return k;
      ClassModel m = models.get(s);
      boolean r = false;
      if (m != null && depth < 40) {
         r = m.superclass().map(c -> !c.asInternalName().equals("java/lang/Object") && lua(c.asInternalName(), known, depth + 1)).orElse(false);
         for (ClassEntry i : m.interfaces()) r = r || lua(i.asInternalName(), known, depth + 1);
      }
      known.put(s, r);
      return r;
   }

   // --- JNI: the game's libraries read fields and call back by name
   private static void jni(Path game, Path app) throws Exception {
      for (var e : models.entrySet()) {
         String n = e.getKey();
         if (n.startsWith("com/sun/jna/") || n.startsWith("org/sqlite/") || n.startsWith("org/lwjgl/") || n.startsWith("oshi/")) continue;
         if (e.getValue().methods().stream().anyMatch(x -> x.flags().has(java.lang.reflect.AccessFlag.NATIVE))) type("JNI", n.replace('/', '.'), JNI);
      }
      for (String n : List.of("fmod.fmod.FMOD_STUDIO_EVENT_CALLBACK", "zombie.core.skinnedmodel.model.SkeletonBone", "zombie.debug.DebugLog", "zombie.core.znet.ZNetStatistics",
         "zombie.core.znet.GameServerDetails", "zombie.core.znet.SteamUGCDetails", "zombie.core.znet.IJoinRequestCallback", "zombie.core.znet.IServerBrowserCallback", "zombie.core.znet.ISteamWorkshopCallback")) type("JNI", n, JNI);
      for (String n : models.keySet()) if (n.startsWith("zombie/core/znet/") || n.startsWith("jassimp/")) type("JNI", n.replace('/', '.'), JNI);
      // what a library asks for stands in it as text: FindClass("zombie/iso/IsoCell")
      try (var files = Files.walk(game, 2)) {
         for (Path f : (Iterable<Path>) files::iterator) if (Files.isRegularFile(f) && library(f.getFileName().toString())) named(Files.readAllBytes(f));
      }
      try (ZipFile z = new ZipFile(app.toFile())) {
         for (ZipEntry e : Collections.list(z.entries())) if (library(e.getName()) && !e.getName().startsWith("com/sun/jna/") && !e.getName().startsWith("org/sqlite/")) named(Classes.of(z, e));
      }
   }

   private static boolean library(String n) { return n.endsWith(".so") || n.endsWith(".dll") || n.endsWith(".dylib") || n.endsWith(".jnilib") || n.contains(".so."); }

   private static final Set<String> asked = new HashSet<>();
   private static void named(byte[] b) {
      for (int i = 0; i < b.length; i++) {
         int at = i;
         boolean path = false;
         while (i < b.length && (b[i] >= 'a' && b[i] <= 'z' || b[i] >= 'A' && b[i] <= 'Z' || b[i] >= '0' && b[i] <= '9' || b[i] == '/' || b[i] == '$' || b[i] == '_' || b[i] == ';')) { path |= b[i] == '/'; i++; }
         if (!path || i - at < 5 || i - at > 200) continue;
         String t = new String(b, at, i - at, java.nio.charset.StandardCharsets.ISO_8859_1);
         for (String n : t.split(";")) {              // "Lzombie/iso/IsoCell;" in a signature too
            if (!models.containsKey(n) && n.startsWith("L")) n = n.substring(1);
            if (n.indexOf('/') > 0 && (models.containsKey(n) || n.startsWith("java/") && cls(n) != null) && asked.add(n)) type("JNI by the libraries' own text", n.replace('/', '.'), JNI);
         }
      }
   }

   // --- XML: every bound class with all types its fields use, and every class the game makes through its constructor object
   private static final Set<Class<?>> bound = new LinkedHashSet<>();
   private static final Set<String> notes = new TreeSet<>();
   private static boolean xml(AnnotatedElement e) { return Arrays.stream(e.getAnnotations()).anyMatch(n -> n.annotationType().getName().contains(".xml.bind.annotation")); }
   private static void notes(AnnotatedElement e) { for (Annotation n : e.getAnnotations()) notes.add(n.annotationType().getName()); }
   private static void bind(Class<?> c) {
      while (c != null && c.isArray()) c = c.getComponentType();
      if (c == null || c.isPrimitive() || !c.getName().startsWith("zombie.") || !bound.add(c)) return;
      notes(c); bind(c.getSuperclass());
      for (Class<?> n : c.getDeclaredClasses()) bind(n);
      for (Field f : c.getDeclaredFields()) { notes(f); if (!Modifier.isStatic(f.getModifiers()) || c.isEnum()) bind(f.getGenericType()); }
      for (Method m : c.getDeclaredMethods()) { notes(m); if (xml(m)) { bind(m.getGenericReturnType()); for (Type t : m.getGenericParameterTypes()) bind(t); } }
   }
   private static void bind(Type t) {
      if (t instanceof Class<?> c) bind(c);
      else if (t instanceof ParameterizedType p) { bind(p.getRawType()); for (Type x : p.getActualTypeArguments()) bind(x); }
      else if (t instanceof GenericArrayType g) bind(g.getGenericComponentType());
   }

   private static void xml() {
      List<Class<?>> made = new ArrayList<>(), base = new ArrayList<>();
      for (String s : List.of("zombie.entity.Component", "zombie.scripting.entity.ComponentScript", "zombie.network.packets.INetworkPacket", "zombie.network.anticheats.AbstractAntiCheat", "zombie.commands.CommandBase"))
         if (cls(s) != null) base.add(cls(s));
      for (String n : models.keySet()) if (n.startsWith("zombie/")) try {
         Class<?> c = cls(n);
         if (c == null) continue;
         boolean x = xml(c);
         for (Field f : c.getDeclaredFields()) x |= xml(f);
         for (Method m : c.getDeclaredMethods()) x |= xml(m);
         if (x) bind(c);
         if (!Modifier.isAbstract(c.getModifiers())) for (Class<?> b : base) if (b.isAssignableFrom(c)) made.add(c);
      } catch (Throwable t) { count.merge("classes that do not load", 1, Integer::sum); }
      for (Class<?> c : bound) { type("XML", c.getName(), ALL + ",\"allPublicFields\":true,\"allPublicMethods\":true"); type("XML", c.getName() + "[]", ""); }
      for (Class<?> c : made) type("made by name", c.getName(), "\"allDeclaredFields\":true,\"allDeclaredConstructors\":true");
      for (String n : notes) {
         type("XML", n, "\"allDeclaredMethods\":true");
         for (String l : List.of("com.sun.xml.bind.v2.model.annotation.Locatable", "org.glassfish.jaxb.core.v2.model.annotation.Locatable")) if (cls(l) != null) refl.add("{\"type\":{\"proxy\":[\"" + n + "\",\"" + l + "\"]}}");
      }
   }

   // --- the Java library's and libraries' own
   private static void library() {
      for (String n : models.keySet()) if (n.startsWith("org/joml/") && n.indexOf('$') < 0) type("library", n.replace('/', '.'), "\"allDeclaredFields\":true");   // MemUtilUnsafe asks for the offsets, else the slow path
      for (String k : List.of("Bytes", "Shorts", "Chars", "Ints", "Longs", "Floats", "Doubles")) type("library", "java.lang.invoke.VarHandleSegmentAs" + k + (k.equals("Bytes") ? "" : "Aligned"), "\"allDeclaredMethods\":true");
      for (String k : List.of("Ints", "Longs", "Floats", "Doubles", "Booleans", "References"))
         for (String f : List.of("FieldStaticReadWrite", "FieldInstanceReadWrite", "FieldStaticReadOnly", "FieldInstanceReadOnly", "Array")) type("library", "java.lang.invoke.VarHandle" + k + "$" + f, "\"allDeclaredMethods\":true");
      String g = "com.oracle.svm.core.genscavenge.", c = "com.oracle.svm.core.code.", j = "com.oracle.svm.core.jdk.management.";
      for (String n : List.of(c + "CodeCacheManagerMXBean", c + "CodeCachePoolMXBean$CodeAndDataPool", c + "CodeCachePoolMXBean$NativeMetadataPool", g + "CompleteGarbageCollectorMXBean",
         g + "GenScavengeMemoryPoolMXBeans$EdenMemoryPoolMXBean", g + "GenScavengeMemoryPoolMXBeans$OldGenerationMemoryPoolMXBean", g + "GenScavengeMemoryPoolMXBeans$SurvivorMemoryPoolMXBean",
         g + "HeapImplMemoryMXBean", g + "IncrementalGarbageCollectorMXBean", j + "SubstrateClassLoadingMXBean", j + "SubstrateCompilationMXBean", j + "SubstrateRuntimeMXBean", j + "SubstrateThreadMXBean")) type("library", n, "");
   }

   // --- the libraries' files and classes of the system the image is for
   private static void system(String os) {
      String lw = os.equals("macos") ? "macos/" + (System.getProperty("os.arch").contains("aarch64") ? "arm64" : "x64") : os + "/x64";
      String sq = switch (os) { case "windows" -> "Windows/x86_64"; case "macos" -> "Mac/" + (lw.endsWith("arm64") ? "aarch64" : "x86_64"); default -> "Linux/x86_64"; };
      String jna = switch (os) { case "windows" -> "win32-x86-64"; case "macos" -> lw.endsWith("arm64") ? "darwin-aarch64" : "darwin-x86-64"; default -> "linux-x86-64"; };
      res.add(lw + "/org/lwjgl/**"); res.add("META-INF/" + lw + "/org/lwjgl/**"); res.add("org/sqlite/native/" + sq + "/*"); res.add("com/sun/jna/" + jna + "/*"); res.add("oshi*.properties");
      if (os.equals("linux")) return;                    // recorded there
      // OSHI (the boot's list of the PC's parts) asks Windows and macOS through JNA: interfaces that become proxies, structures read by their fields
      Class<?> library = cls("com.sun.jna.Library"), structure = cls("com.sun.jna.Structure"), callback = cls("com.sun.jna.Callback"), mapped = cls("com.sun.jna.NativeMapped");      // DWORD, HANDLE, size_t: JNA makes them by their empty constructor
      if (library == null) return;
      String mine = os.equals("windows") ? "windows" : "mac", jp = os.equals("windows") ? "win32" : "mac";
      for (String n : models.keySet()) {
         boolean ours = n.startsWith("com/sun/jna/platform/" + jp + "/") || mine.equals("mac") && n.startsWith("com/sun/jna/platform/unix/")
            || n.startsWith("oshi/jna/platform/" + mine + "/") || mine.equals("mac") && n.startsWith("oshi/jna/platform/unix/") || n.startsWith("oshi/ffm/" + mine + "/") || n.startsWith("com/sun/jna/ptr/")
            || n.startsWith("com/sun/jna/platform/") && n.indexOf('/', 21) < 0 || n.startsWith("oshi/jna/") && n.indexOf('/', 9) < 0 || n.startsWith("com/sun/jna/") && n.indexOf('/', 12) < 0;
         if (!ours) continue;
         Class<?> c = cls(n);
         if (c == null) continue;
         try {
            if (c.isInterface() && library.isAssignableFrom(c)) { type("JNA", c.getName(), "\"allDeclaredFields\":true,\"allPublicMethods\":true,\"allDeclaredMethods\":true"); refl.add("{\"type\":{\"proxy\":[\"" + c.getName() + "\"]}}"); }
            else if (structure.isAssignableFrom(c) || callback.isAssignableFrom(c) || mapped != null && mapped.isAssignableFrom(c)) type("JNA", c.getName(), JNI + ",\"allPublicMethods\":true,\"allPublicFields\":true");
            else if (n.startsWith("com/sun/jna/") && n.indexOf('/', 12) < 0) type("JNA", c.getName(), JNI);
         } catch (Throwable t) { count.merge("classes that do not load", 1, Integer::sum); }
      }
   }

   // --- the mods: their classes by name, what they give Lua, and what they reach into the game for. A mod names a field or a method in
   // a string: such a string in a class counts for the classes that class names or uses.
   private static void mods(Set<String> own, List<String> exposed, List<String> files) {
      res.addAll(files);
      for (String l : exposed) if (!l.isBlank()) type("mods", l.substring(l.indexOf(' ') + 1), LUA + "," + ALL);
      if (models.containsKey("net/bytebuddy/dynamic/Nexus")) type("mods", "net.bytebuddy.dynamic.Nexus", "\"methods\":[{\"name\":\"initialize\",\"parameterTypes\":[\"java.lang.Class\",\"int\"]}]");   // called by classes the mods changed
      Map<String, Set<String>> members = new HashMap<>();
      Map<String, List<String>> fields4 = new HashMap<>(), methods4 = new HashMap<>();   // a field's or method's name -> the game's classes with one
      for (var e : models.entrySet()) if (!own.contains(e.getKey()) && GAME.stream().anyMatch(e.getKey()::startsWith)) {
         for (FieldModel f : e.getValue().fields()) fields4.computeIfAbsent(f.fieldName().stringValue(), k -> new ArrayList<>()).add(e.getKey());
         for (String m : new HashSet<>(e.getValue().methods().stream().map(x -> x.methodName().stringValue()).toList())) methods4.computeIfAbsent(m, k -> new ArrayList<>()).add(e.getKey());
      }
      boolean gson = own.stream().anyMatch(n -> models.containsKey(n) && !n.contains("/gson/") && !n.startsWith("me/zed_0xff/") && (uses(models.get(n), "com/google/gson/") || uses(models.get(n), "zb/com/google/gson/")));
      // a mod that makes objects by reflection can make any of its classes; one that does not only looks them up. All of them with
      // their constructors would take a whole library along that a mod carries and uses a corner of (Vulkan: 3,800 classes)
      Set<String> makes = new HashSet<>(), mains = new HashSet<>();
      for (String n : own) if (models.get(n) != null) {
         if (uses(models.get(n), "java/lang/reflect/Constructor") || uses(models.get(n), "java/util/ServiceLoader") || uses(models.get(n), "java/lang/reflect/Array")) makes.add(top(n));
         if (n.endsWith("/Main") || n.endsWith("/PreMain")) mains.add(top(n));
      }
      for (String n : own) {
         ClassModel m = models.get(n);
         if (m == null || n.startsWith("net/bytebuddy/") || n.startsWith("zb/")) continue;
         if (n.equals("me/zed_0xff/zombie_buddy/ZombieBuddy") || noted(m, "Lme/zed_0xff/zombie_buddy/Exposer$LuaClass;")) type("mods", n.replace('/', '.'), LUA + "," + ALL);
         boolean natives = m.methods().stream().anyMatch(x -> x.flags().has(java.lang.reflect.AccessFlag.NATIVE));
         if (!natives && (mains.contains(top(n)) || gson || makes.contains(top(n)))) type("mods", n.replace('/', '.'), n.startsWith("me/zed_0xff/") ? uses(m, "net/bytebuddy/") || uses(m, "io/github/classgraph/") ? "" : ALL : (gson || makes.contains(top(n)) || n.endsWith("Main") ? "\"allDeclaredConstructors\":true" : "") + (gson ? ",\"allDeclaredFields\":true" : "") + (n.endsWith("/Main") || n.endsWith("/PreMain") ? ",\"allPublicMethods\":true" : ""));
         // a mod may look whether what it patches is there
         m.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(l -> l.annotations().stream().filter(x -> x.className().equalsString("Lme/zed_0xff/zombie_buddy/Patch;")).forEach(x -> {
            String c = null, w = null;
            for (var v : x.elements()) if (v.value() instanceof AnnotationValue.OfString t) { if (v.name().equalsString("className")) c = t.stringValue(); else if (v.name().equalsString("methodName")) w = t.stringValue(); }
            if (c != null && w != null && models.containsKey(c.replace('.', '/'))) members.computeIfAbsent(c.replace('.', '/'), k -> new TreeSet<>()).add("M" + w);
         }));
         Set<String> strings = new HashSet<>(), classes = new LinkedHashSet<>(List.of(n));
         for (PoolEntry e : m.constantPool()) {
            if (e instanceof StringEntry s) { String v = s.stringValue(); strings.add(v); String k = v.replace('.', '/'); if (models.containsKey(k)) classes.add(k); }
            else if (e instanceof ClassEntry c && models.containsKey(c.asInternalName())) classes.add(c.asInternalName());
         }
         boolean reflects = strings.size() > 0 && (uses(m, "java/lang/reflect/") || uses(m, "java/lang/invoke/MethodHandles") || uses(m, "me/zed_0xff/zombie_buddy/"));
         if (!reflects) { for (String c : classes) if (strings.contains(c.replace('/', '.'))) type("mods", c.replace('/', '.'), ""); continue; }
         // the class is only known when the object is there: a name few classes of the game have means those, else the ones of
         // the packages this class works with
         Set<String> near = new HashSet<>();
         for (String c : classes) if (GAME.stream().anyMatch(c::startsWith)) near.add(c.substring(0, c.lastIndexOf('/')));
         for (String t : strings) {
            for (boolean f : new boolean[] {true, false}) {
               List<String> at = (f ? fields4 : methods4).getOrDefault(t, List.of());
               for (String c : at) if (at.size() < 5 || near.contains(c.substring(0, c.lastIndexOf('/')))) members.computeIfAbsent(c, k -> new TreeSet<>()).add((f ? "F" : "M") + t);
            }
         }
         for (String c : classes) for (String at = c; at != null && models.containsKey(at); at = models.get(at).superclass().map(ClassEntry::asInternalName).orElse(null)) {
            ClassModel t = models.get(at);
            for (FieldModel f : t.fields()) if (strings.contains(f.fieldName().stringValue())) members.computeIfAbsent(at, k -> new TreeSet<>()).add("F" + f.fieldName().stringValue());
            for (MethodModel f : t.methods()) if (strings.contains(f.methodName().stringValue())) members.computeIfAbsent(at, k -> new TreeSet<>()).add("M" + f.methodName().stringValue());
            if (strings.contains(at.replace('/', '.'))) members.computeIfAbsent(at, k -> new TreeSet<>());
         }
      }
      for (var e : members.entrySet()) {
         StringBuilder fields = new StringBuilder(), methods = new StringBuilder();
         ClassModel m = models.get(e.getKey());
         for (String s : e.getValue()) {
            if (s.charAt(0) == 'F') fields.append(fields.isEmpty() ? "" : ",").append("{\"name\":\"").append(s.substring(1)).append("\"}");
            else for (MethodModel x : m.methods()) if (x.methodName().equalsString(s.substring(1))) {
               methods.append(methods.isEmpty() ? "" : ",").append("{\"name\":\"").append(s.substring(1)).append("\",\"parameterTypes\":[");
               var p = x.methodTypeSymbol().parameterList();
               for (int i = 0; i < p.size(); i++) methods.append(i == 0 ? "\"" : ",\"").append(name(p.get(i))).append('"');
               methods.append("]}");
            }
         }
         type("reached by mods", e.getKey().replace('/', '.'), (fields.isEmpty() ? "" : "\"fields\":[" + fields + "]") + (fields.isEmpty() || methods.isEmpty() ? "" : ",") + (methods.isEmpty() ? "" : "\"methods\":[" + methods + "]"));
      }
   }

   /** The first two parts of a class's package. */
   private static String top(String n) {
      int i = n.indexOf('/'), j = n.indexOf('/', i + 1);
      return i < 0 ? n : !COMMON.contains(n.substring(0, i)) ? n.substring(0, i) : j < 0 ? n : n.substring(0, j);
   }
   private static final Set<String> COMMON = Set.of("com", "org", "net", "io", "de", "me", "dev", "nonapi", "it", "fr", "ru", "pl", "cn", "uk");

   private static final List<String> GAME = List.of("zombie/", "se/krka/", "org/lwjglx/", "fmod/", "pzopt/");

   private static boolean noted(ClassModel m, String note) {
      return m.findAttribute(Attributes.runtimeVisibleAnnotations()).map(l -> l.annotations().stream().anyMatch(n -> n.className().equalsString(note))).orElse(false);
   }

   private static String name(java.lang.constant.ClassDesc d) {
      if (d.isArray()) return name(d.componentType()) + "[]";
      if (d.isPrimitive()) return d.displayName();
      String s = d.descriptorString();
      return s.substring(1, s.length() - 1).replace('/', '.');
   }
}
