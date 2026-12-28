package pzoptagent;

import java.io.IOException;
import java.lang.classfile.Attribute;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.TypeKind;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The conditions pass (2026-12-17): a rewritten method lies beside the game's own one, which stays unedited, and the class gets one of
 * four forms when it loads. Off (no class is touched) unless the JVM has
 * <pre>
 *   -Dpzopt.branch=MODE[:ID,ID,...]     no list = every idea
 *     switch   both forms, pzopt.Br's bit of the idea chooses at every call
 *     solo     the new code alone: the game's method body is replaced, no switch, nothing else in the method
 *     check    the game's code runs, the new one beside it, pzopt.Br counts the answers that differ
 *     count    the game's code, every call counted
 *     keep     only the methods that keep extra data up to date (kind k) are replaced: the price of the extra data alone
 * </pre>
 * Names: {@code pzoptBr<idea><kind>_<method>} is the new form of {@code <method>} with the same descriptor ("init" = the constructor).
 * Kinds: none = chosen by the switch, in check mode only through a kind c method; p = the same, and free of side effects, so check mode calls
 * both and compares the results; k = keeps data the idea reads: replaced in every mode but count; c = the body of check mode, written by
 * hand, runs the game's code through {@code pzoptStock_<method>} (a stub the agent fills with the game's body).
 *
 * The sources: methods in src/overrides (classes we replace already), or a class under src/branches, of which only the members named
 * pzoptBr / pzoptStock are taken and put into the jar's own class. Any error: the class stays as it was, one line in agent.log.
 */
final class Branches {
   private static final Pattern NAME = Pattern.compile("pzoptBr(\\d+)([pkc]?)_(.+)");
   static final int SMALL = 35; // bytes: above it the JIT inlines a method only at hot calls
   static final String STOCK = "pzoptStock_";
   static final ClassDesc BR = ClassDesc.of("pzopt.Br");

   final String mode;
   private final Set<Integer> wanted;
   private final Path donors;
   final TreeSet<Integer> ids = new TreeSet<>();
   private final Set<String> classes = new HashSet<>();
   private final Map<Integer, Integer> bit = new HashMap<>();
   private boolean failed;

   record Form(int id, String kind, MethodModel code) {
   }

   private Patches patches; // create(): the launcher's native image gets our patches through the same three calls
   private java.util.zip.ZipFile jar;

   Branches(String spec, Path donors, Path overrides) throws Exception {
      this(spec, donors, overrides, Map.of());
   }

   /** [patched]: the classes of pzopt.patch that have forms, and which. */
   private Branches(String spec, Path donors, Path overrides, Map<String, String> patched) throws Exception {
      int i = spec.indexOf(':');
      this.mode = i < 0 ? spec.trim() : spec.substring(0, i).trim();
      if (!Set.of("switch", "solo", "check", "count", "keep").contains(this.mode)) {
         throw new IllegalArgumentException("pzopt.branch: " + spec);
      }
      this.donors = donors;
      this.wanted = new HashSet<>();
      if (i >= 0) {
         for (String s : spec.substring(i + 1).split(",")) {
            this.wanted.add(Integer.parseInt(s.trim()));
         }
      }
      scan(donors);
      if (overrides != null) {
         scan(overrides);
      }
      patched.forEach((name, ids) -> {
         for (String s : ids.split(",")) {
            if (want(Integer.parseInt(s))) {
               this.ids.add(Integer.parseInt(s));
               this.classes.add(name);
            }
         }
      });
      int n = 0;
      for (int id : this.ids) {
         this.bit.put(id, n++);
      }
   }

   /**
    * From -Dpzopt.branch (the dev modes, as before), else from the menu's {@code branches} setting (Settings: "checked" = solo forms of
    * the checked ideas, off under enabled=false or catZombiesEnabled=false); null = off.
    */
   static Branches forms(Path base, Patches patches) {
      String spec = System.getProperty("pzopt.branch", "");
      if (spec.isBlank()) {
         try {
            Settings settings = Settings.load();
            spec = settings.branchSpec();
            if (spec == null) {
               return null;
            }
            Agent.log("branches=" + settings.pinnedOrUser("branches") + " (" + settings.source("branches") + ")");
         } catch (Throwable t) {
            Agent.log("branch forms: off, the branches setting could not be read: " + t);
            return null;
         }
      }
      try {
         Branches b = new Branches(spec, base.resolve("branches"), null, patches.branches());
         StringBuilder s = new StringBuilder();
         for (int id : b.ids) {
            s.append(s.length() == 0 ? "" : ",").append(id);
         }
         System.setProperty("pzopt.branch.ids", s.toString());
         System.setProperty("pzopt.branch.mode", b.mode);
         Agent.log("branch forms: " + b.mode + ", " + b.ids.size() + " ideas in " + b.classes.size() + " classes: " + s);
         return b;
      } catch (Throwable t) {
         Agent.log("branch forms: off, " + t);
         return null;
      }
   }

   /**
    * For the launcher's native images (its BranchBake: create, classes, apply; launchers from 0.1.0-beta.2 on, so these three must stay as they
    * are): every class our agent would change while the game loads, the patches and then the forms. An image is made once and kept, so
    * anything that does not fit ends the build here with the reason instead of leaving a mixture.
    */
   static Branches create(Path base) {
      try {
         Patches patches = Patches.load(base);
         java.util.zip.ZipFile jar = new java.util.zip.ZipFile(base.resolveSibling("projectzomboid.jar").toFile());
         List<String> bad = patches.check(jar);
         if (!bad.isEmpty()) {
            throw new IllegalStateException(bad.size() + " files are not the ones it was built for, first " + bad.get(0) + ": install PZ Optimization again");
         }
         Branches b = forms(base, patches);
         if (b == null) {
            b = new Branches("solo:-1", base.resolve("branches"), null); // no form
         }
         b.patches = patches;
         b.jar = jar;
         return b;
      } catch (Throwable t) {
         System.out.println("PZ Optimization cannot be put into this image: " + t);
         System.exit(3);
         return null;
      }
   }

   private void scan(Path dir) throws Exception {
      if (!Files.isDirectory(dir)) {
         return;
      }
      byte[] mark = "pzoptBr".getBytes(StandardCharsets.US_ASCII);
      try (Stream<Path> files = Files.walk(dir)) {
         for (Path f : (Iterable<Path>)files::iterator) {
            if (!f.toString().endsWith(".class")) {
               continue;
            }
            byte[] bytes = Files.readAllBytes(f);
            if (!contains(bytes, mark)) {
               continue;
            }
            boolean any = false;
            for (MethodModel m : ClassFile.of().parse(bytes).methods()) {
               Matcher x = NAME.matcher(m.methodName().stringValue());
               if (!m.methodName().stringValue().startsWith("lambda$") && x.matches() && want(Integer.parseInt(x.group(1)))) {
                  this.ids.add(Integer.parseInt(x.group(1)));
                  any = true;
               }
            }
            if (any) {
               String rel = dir.relativize(f).toString().replace('\\', '/');
               this.classes.add(rel.substring(0, rel.length() - 6));
            }
         }
      }
   }

   private boolean want(int id) {
      return this.wanted.isEmpty() || this.wanted.contains(id);
   }

   private static boolean contains(byte[] b, byte[] w) {
      outer:
      for (int i = 0, n = b.length - w.length; i <= n; i++) {
         for (int j = 0; j < w.length; j++) {
            if (b[i + j] != w[j]) {
               continue outer;
            }
         }
         return true;
      }
      return false;
   }

   boolean has(String name) {
      return this.classes.contains(name);
   }

   Patches patches() {
      return this.patches;
   }

   Set<String> classes() {
      if (this.patches == null) {
         return this.classes;
      }
      Set<String> all = new TreeSet<>(this.patches.names());
      all.addAll(this.classes);
      return all;
   }

   /** {@code bytes}: what the class would be without this pass (our override or the jar's class). */
   byte[] apply(ClassLoader loader, String name, byte[] bytes) {
      if (this.patches != null && this.patches.has(name)) {
         try {
            java.util.zip.ZipEntry z = this.jar.getEntry(name + ".class"); // not [bytes]: a file an older release left in overrides/ may be in it
            byte[] ours = this.patches.bytes(name, z == null ? null : this.jar.getInputStream(z).readAllBytes());
            byte[] form = this.classes.contains(name) ? formed(loader, name, ours) : null;
            return form != null ? form : ours;
         } catch (IOException e) {
            System.out.println("PZ Optimization cannot be put into this image: " + name + ": " + e);
            System.exit(3);
         }
      }
      return formed(loader, name, bytes);
   }

   private byte[] formed(ClassLoader loader, String name, byte[] bytes) {
      try {
         return form(loader, name, bytes);
      } catch (Throwable t) {
         synchronized (this) {
            Agent.log("branch forms: " + name + " stays as it was: " + t);
            if (!this.failed) {
               this.failed = true;
               t.printStackTrace();
            }
         }
         return null;
      }
   }

   byte[] form(ClassLoader loader, String name, byte[] bytes) throws Exception {
      ClassFile cf = ClassFile.of(ClassFile.StackMapsOption.STACK_MAPS_WHEN_REQUIRED,
         ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(loader == null ? ClassLoader.getSystemClassLoader() : loader)
            .orElse(ClassHierarchyResolver.defaultResolver())));
      ClassModel base = cf.parse(bytes);
      Path file = this.donors.resolve(name + ".class");
      boolean merged = Files.isRegularFile(file);
      ClassModel donor = merged ? cf.parse(Files.readAllBytes(file)) : base;
      Map<String, Form> form = new HashMap<>(), check = new HashMap<>();
      Map<String, List<Form>> more = new HashMap<>(); // several ideas on one method: switch chains them, count counts each, check compares each pure one
      Set<String> stubs = new HashSet<>();
      for (MethodModel m : donor.methods()) {
         String n = m.methodName().stringValue(), d = m.methodType().stringValue();
         if (n.startsWith(STOCK)) { // a new form or a check calls the game's body
            stubs.add(n.substring(STOCK.length()) + d);
         }
         Matcher x = NAME.matcher(n);
         if (n.startsWith("lambda$") || !x.matches() || !want(Integer.parseInt(x.group(1)))) {
            continue;
         }
         String target = (x.group(3).equals("init") ? "<init>" : x.group(3)) + d;
         Form f = new Form(Integer.parseInt(x.group(1)), x.group(2), m);
         Form old = (f.kind.equals("c") ? check : form).put(target, f);
         if (old != null) {
            if (f.kind.equals("c") || old.kind.equals("k") || f.kind.equals("k") || !this.wanted.isEmpty() && (this.mode.equals("solo") || this.mode.equals("keep"))) {
               throw new IllegalStateException(target + " has two new forms: " + old.id + ", " + f.id);
            }
            if (this.mode.equals("solo") || this.mode.equals("keep")) { // every idea at once (the build's form test): the first one written stands for the method
               form.put(target, old);
               continue;
            }
            more.computeIfAbsent(target, t -> new ArrayList<>(List.of(old))).add(f);
         }
      }
      Set<String> there = new HashSet<>();
      for (MethodModel m : base.methods()) {
         there.add(m.methodName().stringValue() + m.methodType().stringValue());
      }
      for (String t : form.keySet()) {
         if (!there.contains(t)) {
            throw new IllegalStateException("no method " + t);
         }
      }
      ClassDesc self = base.thisClass().asSymbol();
      return cf.transformClass(base, new ClassTransform() {
         @Override
         public void accept(ClassBuilder b, ClassElement e) {
            if (!(e instanceof MethodModel m)) {
               b.with(e);
               return;
            }
            String n = m.methodName().stringValue(), key = n + m.methodType().stringValue();
            Form f = form.get(key);
            if (n.startsWith(STOCK)) {
               if (!form.containsKey(key.substring(STOCK.length()))) {
                  b.with(e);
               }
               return; // else written below, from the game's body
            }
            if (f == null || m.code().isEmpty()) {
               b.with(e);
               return;
            }
            Form c = check.get(key);
            String mode = Branches.this.mode;
            List<Form> all = more.getOrDefault(key, List.of(f));
            if (all.size() > 1 && c != null && mode.equals("check")) {
               throw new IllegalStateException(key + ": a written check beside several forms");
            }
            boolean keep = f.kind.equals("k"), pure = f.kind.equals("p"), stub = stubs.contains(key);
            CodeModel stock = m.code().get(), ours = f.code.code().get();
            // a lock the new form does not take: the method itself loses the flag, the game's body keeps it under its own name
            boolean unlock = m.flags().has(AccessFlag.SYNCHRONIZED) && !f.code.flags().has(AccessFlag.SYNCHRONIZED);
            int flags = m.flags().flagsMask(), free = unlock ? flags & ~ClassFile.ACC_SYNCHRONIZED : flags;
            if (keep && mode.equals("count") || !keep && mode.equals("keep")) {
               b.with(e);
            } else if (keep || mode.equals("solo")) {
               method(b, m, free, cb -> copy(cb, ours));
            } else if (mode.equals("count")) {
               method(b, m, flags, cb -> {
                  for (Form g : all) {
                     cb.loadConstant(g.id).invokestatic(BR, "hit", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
                  }
                  copy(cb, stock);
               });
            } else if (mode.equals("switch")) {
               boolean out = unlock || m.findAttribute(java.lang.classfile.Attributes.code()).get().codeLength() <= SMALL; // the game's small body stays one the JIT inlines anywhere
               stub |= out;
               method(b, m, free, cb -> {
                  TypeKind k = TypeKind.from(m.methodTypeSymbol().returnType());
                  for (Form g : all) { // in the order the donor has them; the first idea on wins
                     int at = Branches.this.bit.get(g.id);
                     Label no = cb.newLabel();
                     cb.getstatic(BR, "b" + (at >> 5), ConstantDescs.CD_int).loadConstant(1 << (at & 31)).iand().ifeq(no);
                     call(cb, self, m, g.code.methodName().stringValue());
                     cb.return_(k);
                     cb.labelBinding(no);
                  }
                  if (out) {
                     call(cb, self, m, STOCK + n);
                     cb.return_(k);
                  } else {
                     copy(cb, stock);
                  }
               });
            } else if (c != null) {
               stub = true;
               method(b, m, flags, cb -> copy(cb, c.code.code().get()));
            } else if (all.stream().anyMatch(g -> g.kind.equals("p"))) {
               stub = true;
               ClassDesc r = m.methodTypeSymbol().returnType();
               TypeKind k = TypeKind.from(r);
               ClassDesc asked = r.isPrimitive() ? r : ConstantDescs.CD_Object;
               method(b, m, flags, cb -> {
                  call(cb, self, m, STOCK + n);
                  int s = cb.allocateLocal(k), o = cb.allocateLocal(k);
                  cb.storeLocal(k, s);
                  for (Form g : all) {
                     if (!g.kind.equals("p")) {
                        continue;
                     }
                     call(cb, self, m, g.code.methodName().stringValue());
                     cb.storeLocal(k, o);
                     cb.loadConstant(g.id).loadLocal(k, s).loadLocal(k, o);
                     cb.invokestatic(BR, "check", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int, asked, asked));
                  }
                  cb.loadLocal(k, s).return_(k);
               });
            } else {
               b.with(e); // nothing compares it: the sizes tool names it
            }
            if (stub) {
               int s = ClassFile.ACC_PRIVATE | flags & (ClassFile.ACC_STATIC | ClassFile.ACC_SYNCHRONIZED);
               b.withMethod(STOCK + n, m.methodTypeSymbol(), s, mb -> mb.withCode(cb -> copy(cb, stock)));
            }
         }

         @Override
         public void atEnd(ClassBuilder b) {
            if (!merged) {
               return;
            }
            for (FieldModel f : donor.fields()) {
               if (f.fieldName().stringValue().startsWith("pzoptBr")) {
                  b.with(f);
               }
            }
            for (MethodModel m : donor.methods()) {
               if (m.methodName().stringValue().contains("pzoptBr")) {
                  b.withMethod(m.methodName().stringValue(), m.methodTypeSymbol(), m.flags().flagsMask(), mb -> mb.withCode(cb -> copy(cb, m.code().get())));
               }
            }
         }
      });
   }

   private static void method(ClassBuilder b, MethodModel m, int flags, java.util.function.Consumer<CodeBuilder> code) {
      b.withMethod(m.methodName().stringValue(), m.methodTypeSymbol(), flags, mb -> {
         for (var e : m) {
            if (!(e instanceof CodeModel) && !(e instanceof java.lang.classfile.AccessFlags)) {
               mb.with(e);
            }
         }
         mb.withCode(code);
      });
   }

   /** The instructions, labels, lines and handlers; the stack maps are made again, other attributes of the code (annotations on types) are left out. */
   private static void copy(CodeBuilder cb, CodeModel from) {
      for (CodeElement e : from) {
         if (!(e instanceof Attribute<?>) && !(e instanceof java.lang.classfile.instruction.LocalVariable) && !(e instanceof java.lang.classfile.instruction.LocalVariableType)) {
            cb.with(e);
         }
      }
   }

   private static void call(CodeBuilder cb, ClassDesc self, MethodModel m, String name) {
      boolean st = m.flags().has(AccessFlag.STATIC);
      if (!st) {
         cb.aload(0);
      }
      MethodTypeDesc t = m.methodTypeSymbol();
      for (int i = 0; i < t.parameterCount(); i++) {
         cb.loadLocal(TypeKind.from(t.parameterType(i)), cb.parameterSlot(i));
      }
      if (st) {
         cb.invokestatic(self, name, t);
      } else {
         cb.invokevirtual(self, name, t);
      }
   }

   /**
    * Offline: java -cp agent-classes:game.jar:build/classes pzoptagent.Branches BUILD_CLASSES/pzopt GAME_JAR MERGED_CLASSES [OUT_DIR]
    * Builds every form of every class, verifies it, and prints one line a method: idea, class, method, kind, checked how, bytes of the game's body, the new one, the switched one.
    * 325 = the largest callee C2 inlines at a hot call, 8000 = the largest method it compiles.
    */
   public static void main(String[] a) throws Exception {
      Path base = Path.of(a[0]), overrides = Path.of(a[2]);
      int bad = 0;
      TreeMap<String, String> rows = new TreeMap<>();
      try (java.util.jar.JarFile jar = new java.util.jar.JarFile(a[1])) {
         Map<String, Map<String, Integer>> size = new HashMap<>();
         for (String mode : List.of("switch", "solo", "check", "count", "keep")) {
            Branches b = new Branches(mode, base.resolve("branches"), overrides);
            for (String c : new TreeSet<>(b.classes)) {
               Path o = overrides.resolve(c + ".class");
               byte[] in;
               if (Files.isRegularFile(o)) {
                  in = Files.readAllBytes(o);
                  if (Files.isRegularFile(base.resolve("branches").resolve(c + ".class"))) {
                     System.out.println("ERROR " + c + " is in src/overrides and in src/branches");
                     bad++;
                  }
               } else {
                  in = jar.getInputStream(jar.getJarEntry(c + ".class")).readAllBytes();
               }
               byte[] out;
               try {
                  out = b.form(Branches.class.getClassLoader(), c, in);
               } catch (Throwable t) {
                  System.out.println("ERROR " + mode + " " + c + ": " + t);
                  t.printStackTrace(System.out);
                  bad++;
                  continue;
               }
               if (a.length > 3) {
                  Path w = Path.of(a[3]).resolve(mode).resolve(c + ".class");
                  Files.createDirectories(w.getParent());
                  Files.write(w, out);
               }
               for (VerifyError v : ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(Branches.class.getClassLoader()))).verify(out)) {
                  System.out.println("ERROR " + mode + " " + c + ": " + v.getMessage().lines().findFirst().orElse(""));
                  bad++;
               }
               if (mode.equals("switch")) {
                  sizes(size, c, in, "stock");
                  Path d = base.resolve("branches").resolve(c + ".class");
                  if (Files.isRegularFile(d)) {
                     sizes(size, c, Files.readAllBytes(d), "new");
                  } else {
                     sizes(size, c, in, "new");
                  }
                  sizes(size, c, out, "switch");
               }
            }
         }
         for (String c : size.keySet().stream().filter(s -> s.endsWith(" new")).toList()) {
            Map<String, Integer> n = size.get(c);
            String cls = c.substring(0, c.length() - 4);
            for (String m : n.keySet()) {
               Matcher x = NAME.matcher(m.substring(0, m.indexOf('(')));
               if (m.startsWith("lambda$") || !x.matches() || x.group(2).equals("c")) {
                  continue;
               }
               String t = (x.group(3).equals("init") ? "<init>" : x.group(3)) + m.substring(m.indexOf('('));
               String how = x.group(2).equals("p") ? "pure" : x.group(2).equals("k") ? "keeps data" : n.containsKey("pzoptBr" + x.group(1) + "c_" + x.group(3) + m.substring(m.indexOf('('))) ? "by hand" : "NOT CHECKED";
               rows.put(String.format("%05d", Integer.parseInt(x.group(1))) + cls + t,
                  "B" + x.group(1) + "\t" + cls + "\t" + t + "\t" + how + "\t" + size.get(cls + " stock").get(t) + "\t" + n.get(m) + "\t" + size.get(cls + " switch").get(t));
            }
         }
      }
      System.out.println("idea\tclass\tmethod\tcheck\tbytes_stock\tbytes_new\tbytes_switched");
      rows.values().forEach(System.out::println);
      System.out.println("branch forms: " + rows.size() + " methods, " + bad + " errors");
      System.exit(bad == 0 ? 0 : 1);
   }

   private static void sizes(Map<String, Map<String, Integer>> into, String cls, byte[] bytes, String what) {
      Map<String, Integer> m = into.computeIfAbsent(cls + " " + what, k -> new TreeMap<>());
      for (MethodModel x : ClassFile.of().parse(bytes).methods()) {
         x.findAttribute(java.lang.classfile.Attributes.code()).ifPresent(c -> m.put(x.methodName().stringValue() + x.methodType().stringValue(), c.codeLength()));
      }
   }
}
