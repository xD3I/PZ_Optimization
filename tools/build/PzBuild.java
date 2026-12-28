import com.sun.tools.javac.api.ClientCodeWrapper.Trusted;
import com.sun.tools.javac.api.JavacTool;
import com.sun.tools.javac.file.JavacFileManager;
import com.sun.tools.javac.util.Context;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attribute;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.AnnotationDefaultAttribute;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.attribute.EnclosingMethodAttribute;
import java.lang.classfile.attribute.ExceptionsAttribute;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.classfile.attribute.PermittedSubclassesAttribute;
import java.lang.classfile.attribute.RecordAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.SignatureAttribute;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.FutureTask;
import java.util.regex.Pattern;
import java.util.spi.ToolProvider;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.tools.FileObject;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.JavaFileObject.Kind;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardLocation;

/**
 * The Java part of scripts/build.sh and scripts/test.sh in one JVM (2026-12-27): javac, the stock classes out of the game jar, the
 * signature check (javap), the load patches, the agent, the condition forms. build.sh started ~750 JVMs and ~720 unzips for the same.
 *
 *   PzBuild build --repo DIR --jar FILE --release N --overrides FILE [--full]     into build/classes, build/stock, build/agent
 *   PzBuild tests --repo DIR --jar FILE [--full]                                  into build/tests
 *
 * Only what can have changed is compiled again. The class files are those of a full compile, byte for byte:
 *   - build/incr/NAME.pack holds the last result: a hash of every source, the class files each gave, and the classes outside the set
 *     (tests: build/classes) it was compiled against. Another jar, JDK, option or version of this file = a full compile.
 *   - the changed and new sources are compiled against the kept class files of the others. Then their class files are compared with the
 *     kept ones, everything but method bodies ("the outside"). A source elsewhere is compiled again when it could see a difference:
 *     its text has the name of a member or type that was added, removed or changed (names are looked up by name, so javac cannot reach a
 *     member whose name the source does not have), or it declares a subtype of a class with a changed method. Repeated until nothing is left.
 *   - what works without a name forces a full compile: a class's modifiers, supertypes, type parameters, abstract methods, enum
 *     constants, record components, annotation types, and the names the language calls by itself (iterator, close...).
 *   - a compile error, or more than two fifths of the sources: a full compile, whose verdict and messages count.
 * A first build in a new checkout starts from the pack of the last build of any checkout on this machine (~/.cache/pzopt-build).
 * tools/build/check.sh compares both ways over the git history and made-up edits.
 */
public class PzBuild {
    static final long T0 = System.nanoTime();
    static final PrintStream OUT = System.out;   // runMain points System.out elsewhere for a while
    static final Path CACHE = Path.of(System.getProperty("pzbuild.cache", System.getProperty("user.home") + "/.cache/pzopt-build"));
    static final String TOOL = System.getProperty("pzbuild.hash", "?");
    static final boolean TIMES = "1".equals(System.getenv("PZOPT_BUILD_TIMES"));
    static final Set<String> IMPLICIT = Set.of("iterator", "hasNext", "next", "close");

    static void time(String what) {
        if (TIMES) OUT.printf("[%6.2f] %s%n", (System.nanoTime() - T0) / 1e9, what);
    }

    static final class Fail extends RuntimeException {
        Fail(String m) { super(m, null, false, false); }
    }

    // ---- small things

    static String sha(byte[]... parts) {
        try {
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            for (byte[] p : parts) d.update(p);
            return HexFormat.of().formatHex(d.digest());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static <T> FutureTask<T> go(String name, Callable<T> c) {
        FutureTask<T> f = new FutureTask<>(() -> { T t = c.call(); time(name); return t; });
        Thread t = new Thread(null, f, name, 64 << 20);
        t.setDaemon(true);
        t.start();
        return f;
    }

    static <T> T get(FutureTask<T> f) throws Exception {
        try {
            return f.get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof Exception x) throw x;
            throw e;
        }
    }

    static void write(Path p, byte[] b) throws IOException {
        Files.createDirectories(p.getParent());
        Files.write(p, b);
    }

    /** class name (a/b/C) -> bytes, as files under dir. */
    static void writeClasses(Path dir, Map<String, byte[]> classes) {
        classes.keySet().stream().map(c -> c.lastIndexOf('/') < 0 ? "" : c.substring(0, c.lastIndexOf('/'))).distinct().forEach(d -> {
            try { Files.createDirectories(dir.resolve(d)); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        classes.entrySet().parallelStream().forEach(e -> {
            try { Files.write(dir.resolve(e.getKey() + ".class"), e.getValue()); } catch (IOException x) { throw new java.io.UncheckedIOException(x); }
        });
    }

    static Map<String, byte[]> readTree(Path dir, String suffix) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(dir)) {
            files = s.filter(p -> p.toString().endsWith(suffix) && Files.isRegularFile(p)).toList();
        }
        Map<String, byte[]> m = new ConcurrentHashMap<>();
        files.parallelStream().forEach(p -> {
            String n = dir.relativize(p).toString().replace(File.separatorChar, '/');
            try { m.put(n.substring(0, n.length() - (suffix.equals(".class") ? 6 : 0)), Files.readAllBytes(p)); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        });
        return new TreeMap<>(m);
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        List<Path> all;
        try (Stream<Path> s = Files.walk(dir)) { all = new ArrayList<>(s.toList()); }
        Collections.reverse(all);
        for (Path p : all) Files.delete(p);
    }

    // ---- the kept result of a compile

    static final class Pack {
        String key = "";
        final TreeMap<String, String> sources = new TreeMap<>();          // path -> sha256
        final TreeMap<String, List<String>> of = new TreeMap<>();         // path -> its classes
        final TreeMap<String, byte[]> classes = new TreeMap<>();
        Map<String, byte[]> outside = new TreeMap<>();                    // classes of the class path that are not the jar's

        byte[] bytes() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream(16 << 20);
            DataOutputStream o = new DataOutputStream(b);
            o.writeUTF(this.key);
            o.writeInt(this.sources.size());
            for (var e : this.sources.entrySet()) {
                o.writeUTF(e.getKey());
                o.writeUTF(e.getValue());
                List<String> l = this.of.getOrDefault(e.getKey(), List.of());
                o.writeInt(l.size());
                for (String c : l) o.writeUTF(c);
            }
            for (Map<String, byte[]> m : List.of(this.classes, this.outside)) {
                o.writeInt(m.size());
                for (var e : m.entrySet()) {
                    o.writeUTF(e.getKey());
                    o.writeInt(e.getValue().length);
                    o.write(e.getValue());
                }
            }
            o.flush();
            o.write(HexFormat.of().parseHex(sha(b.toByteArray())));
            return b.toByteArray();
        }

        static Pack read(Path p, String key) {
            try {
                byte[] all = Files.readAllBytes(p);
                byte[] body = Arrays.copyOf(all, all.length - 32);
                if (!sha(body).equals(HexFormat.of().formatHex(all, body.length, all.length))) return null;
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
                Pack k = new Pack();
                k.key = in.readUTF();
                if (!k.key.equals(key)) return null;
                for (int n = in.readInt(); n > 0; n--) {
                    String s = in.readUTF();
                    k.sources.put(s, in.readUTF());
                    List<String> l = new ArrayList<>();
                    for (int c = in.readInt(); c > 0; c--) l.add(in.readUTF());
                    k.of.put(s, l);
                }
                for (Map<String, byte[]> m : List.of(k.classes, k.outside)) {
                    for (int n = in.readInt(); n > 0; n--) {
                        String c = in.readUTF();
                        m.put(c, in.readNBytes(in.readInt()));
                    }
                }
                return k;
            } catch (IOException | RuntimeException e) {
                return null;   // none, cut short, or of another shape: a full compile
            }
        }

        void save(Path p) throws IOException { replace(p, bytes()); }
    }

    static void replace(Path p, byte[] b) throws IOException {
        Files.createDirectories(p.getParent());
        Path tmp = Files.createTempFile(p.getParent(), p.getFileName() + ".", ".new");
        try {
            Files.write(tmp, b);
            Files.move(tmp, p, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    // ---- javac on sources and classes in memory

    @Trusted static final class Src extends SimpleJavaFileObject {
        final String path;
        final byte[] bytes;
        Src(Path root, String path, byte[] bytes) {
            super(root.resolve(path).toUri(), Kind.SOURCE);
            this.path = path;
            this.bytes = bytes;
        }
        @Override public CharSequence getCharContent(boolean ignore) { return new String(this.bytes, StandardCharsets.UTF_8); }
        @Override public InputStream openInputStream() { return new ByteArrayInputStream(this.bytes); }
    }

    @Trusted static final class Cls extends SimpleJavaFileObject {
        final String name;
        final byte[] bytes;
        Cls(String name, byte[] bytes) {
            super(URI.create("mem:///" + name.replace("$", "%24") + ".class"), Kind.CLASS);
            this.name = name;
            this.bytes = bytes;
        }
        @Override public InputStream openInputStream() { return new ByteArrayInputStream(this.bytes); }
    }

    @Trusted static final class Out extends SimpleJavaFileObject {
        final String name, src;
        final Files2 to;
        Out(String name, String src, Files2 to) {
            super(URI.create("mem:///out/" + name.replace("$", "%24") + ".class"), Kind.CLASS);
            this.name = name;
            this.src = src;
            this.to = to;
        }
        @Override public OutputStream openOutputStream() {
            return new ByteArrayOutputStream() {
                @Override public void close() {
                    if (Out.this.to.out.put(Out.this.name, toByteArray()) == null) Out.this.to.of.computeIfAbsent(Out.this.src, k -> new ArrayList<>()).add(Out.this.name);
                }
            };
        }
    }

    @Trusted static final class Files2 extends JavacFileManager {
        final Map<String, List<JavaFileObject>> kept = new HashMap<>();   // package (dots) -> class files
        final Map<String, byte[]> out = new HashMap<>();
        final Map<String, List<String>> of = new HashMap<>();

        Files2(Collection<Map<String, byte[]>> classes) {
            super(new Context(), false, StandardCharsets.UTF_8);
            Set<String> seen = new HashSet<>();
            for (Map<String, byte[]> m : classes) {
                m.forEach((n, b) -> {
                    if (seen.add(n)) this.kept.computeIfAbsent(n.lastIndexOf('/') < 0 ? "" : n.substring(0, n.lastIndexOf('/')).replace('/', '.'), k -> new ArrayList<>()).add(new Cls(n, b));
                });
            }
        }

        @Override public Iterable<JavaFileObject> list(Location l, String pkg, Set<Kind> kinds, boolean recurse) throws IOException {
            Iterable<JavaFileObject> jar = super.list(l, pkg, kinds, recurse);
            if (l != StandardLocation.CLASS_PATH || !kinds.contains(Kind.CLASS)) return jar;
            if (recurse) throw new IOException("recursive listing of the class path");
            List<JavaFileObject> mine = this.kept.get(pkg);
            if (mine == null) return jar;
            List<JavaFileObject> all = new ArrayList<>(mine);   // first one wins in javac
            jar.forEach(all::add);
            return all;
        }

        @Override public String inferBinaryName(Location l, JavaFileObject f) {
            return f instanceof Cls c ? c.name.replace('/', '.') : super.inferBinaryName(l, f);
        }

        @Override public boolean isSameFile(FileObject a, FileObject b) {
            return a instanceof SimpleJavaFileObject || b instanceof SimpleJavaFileObject ? a == b : super.isSameFile(a, b);
        }

        @Override public JavaFileObject getJavaFileForOutput(Location l, String name, Kind kind, FileObject from) {
            String n = name.replace('.', '/'), src = ((Src) from).path;
            return new Out(n, src, this);
        }
    }

    static final class Compile {
        String name;                       // main, agent, branches, tests
        Path root;
        List<String> options;
        Path jar;                          // class path besides `outside`; null = none
        String jarSha = "";
        TreeMap<String, byte[]> src;       // path -> text
        Map<String, byte[]> outside = Map.of();
        boolean full;
        String how = "";
        String messages = "";

        Files2 javac(Collection<String> what, Collection<Map<String, byte[]>> against, boolean[] ok) throws IOException {
            Files2 fm = new Files2(against);
            List<String> opt = new ArrayList<>(this.options);
            opt.add("-proc:none");         // no processors exist in the jar; javac says nothing about it either way
            opt.add("-cp");
            opt.add(this.jar == null ? "/nonexistent" : this.jar.toString());
            StringWriter log = new StringWriter();
            List<Src> units = new ArrayList<>();
            for (String s : what) units.add(new Src(this.root, s, this.src.get(s)));
            ok[0] = JavacTool.create().getTask(new PrintWriter(log), fm, null, opt, null, units).call();
            this.messages = log.toString();
            return fm;
        }

        Pack run() throws Exception {
            String key = sha(utf(String.join("\n", this.name, Runtime.version().toString(), System.getProperty("java.vendor.version", ""), this.jarSha,
                String.join(" ", this.options), TOOL)));
            Pack next = new Pack();
            next.key = key;
            next.outside = this.outside;
            Map<String, String> sums = new ConcurrentHashMap<>();
            this.src.entrySet().parallelStream().forEach(e -> sums.put(e.getKey(), sha(e.getValue())));
            next.sources.putAll(sums);
            Path here = this.root.resolve("build/incr/" + this.name + ".pack"), shared = CACHE.resolve(this.name + "-" + key.substring(0, 16) + ".pack");
            Pack best = null;
            int most = Integer.MAX_VALUE;
            if (!this.full) {
                for (Path p : List.of(here, shared)) {
                    Pack k = most == 0 ? null : Pack.read(p, key);
                    if (k == null) continue;
                    int d = distance(k, next);
                    if (d < most) { most = d; best = k; }
                }
            }
            time(this.name + ": packs read, " + (best == null ? "none fits" : most + " differences"));
            if (best != null && most == 0) {
                next.of.putAll(best.of);
                next.classes.putAll(best.classes);
                this.how = "unchanged";
                if (!Files.exists(here)) next.save(here);
                return next;
            }
            Pack got = best == null ? null : new Incremental(this, best, next).run();
            if (got == null) {
                got = next;
                boolean[] ok = new boolean[1];
                Files2 fm = javac(this.src.keySet(), List.of(this.outside), ok);
                System.err.print(this.messages);
                if (!ok[0]) throw new Fail(this.name + ": javac failed");
                next.of.clear();
                next.classes.clear();
                next.of.putAll(fm.of);
                next.classes.putAll(fm.out);
                this.how = "all " + this.src.size() + " sources" + (this.how.isEmpty() ? "" : " (" + this.how + ")");
            }
            for (List<String> l : got.of.values()) Collections.sort(l);
            byte[] b = got.bytes();
            replace(here, b);
            try { replace(shared, b); } catch (IOException e) { time("no shared cache: " + e); }
            return got;
        }

        static int distance(Pack k, Pack n) {
            int d = 0;
            for (var e : n.sources.entrySet()) if (!e.getValue().equals(k.sources.get(e.getKey()))) d++;
            for (String s : k.sources.keySet()) if (!n.sources.containsKey(s)) d++;
            for (var e : n.outside.entrySet()) if (!Arrays.equals(e.getValue(), k.outside.get(e.getKey()))) d++;
            for (String s : k.outside.keySet()) if (!n.outside.containsKey(s)) d++;
            return d;
        }
    }

    // ---- which other sources a change can reach

    /** What other sources see of a class. */
    static final class Outside {
        String head;                                             // modifiers, supertypes, type parameters, permitted subclasses, record components, annotations
        String simple;
        boolean hidden, annotation;                              // hidden: local, anonymous or synthetic, no other source can name it
        final List<String> constants = new ArrayList<>();        // of an enum, in order
        final TreeSet<String> abstracts = new TreeSet<>();
        final Map<String, TreeSet<String>> members = new TreeMap<>();   // name -> "f|m private? ..." per member

        static Outside of(byte[] b) {
            ClassModel c = ClassFile.of().parse(b);
            Outside o = new Outside();
            String self = c.thisClass().asInternalName();
            o.simple = self.substring(self.lastIndexOf('/') + 1);
            o.annotation = (c.flags().flagsMask() & ClassFile.ACC_ANNOTATION) != 0;
            o.hidden = (c.flags().flagsMask() & ClassFile.ACC_SYNTHETIC) != 0;
            StringBuilder h = new StringBuilder();
            h.append(c.flags().flagsMask()).append(' ').append(c.superclass().map(x -> x.asInternalName()).orElse("-"));
            c.interfaces().forEach(i -> h.append(' ').append(i.asInternalName()));
            for (Attribute<?> a : c.attributes()) {
                switch (a) {
                    case EnclosingMethodAttribute e -> o.hidden = true;
                    case InnerClassesAttribute l -> {
                        for (InnerClassInfo i : l.classes()) {
                            if (!i.innerClass().asInternalName().equals(self)) continue;
                            h.append(" inner ").append(i.flagsMask());
                            i.innerName().ifPresent(n -> o.simple = n.stringValue());
                        }
                    }
                    case PermittedSubclassesAttribute p -> p.permittedSubclasses().forEach(s -> h.append(" permits ").append(s.asInternalName()));
                    case RecordAttribute r -> r.components().forEach(x -> h.append(" component ").append(x.name().stringValue()).append(x.descriptor().stringValue()).append(more(x)));
                    default -> { }
                }
            }
            h.append(more(c));
            o.head = h.toString();
            for (FieldModel f : c.fields()) {
                int fl = f.flags().flagsMask();
                if ((fl & ClassFile.ACC_ENUM) != 0) o.constants.add(f.fieldName().stringValue());
                o.add(f.fieldName().stringValue(), "f" + (((fl & ClassFile.ACC_PRIVATE) != 0) ? "p " : "  ") + fl + " " + f.fieldType().stringValue() + more(f));
            }
            for (MethodModel m : c.methods()) {
                int fl = m.flags().flagsMask();
                String n = m.methodName().stringValue();
                if ((fl & ClassFile.ACC_SYNTHETIC) != 0 && (fl & ClassFile.ACC_BRIDGE) == 0) continue;   // lambda bodies, enum helpers: javac does not see them
                fl &= ~ClassFile.ACC_SYNCHRONIZED;
                String s = "m" + (((fl & ClassFile.ACC_PRIVATE) != 0) ? "p " : "  ") + fl + " " + m.methodType().stringValue() + more(m);
                if ((fl & ClassFile.ACC_ABSTRACT) != 0) o.abstracts.add(n + s);
                o.add(n, s);
            }
            return o;
        }

        private void add(String n, String s) { this.members.computeIfAbsent(n, k -> new TreeSet<>()).add(s); }

        private static String more(AttributedElement e) {
            StringBuilder s = new StringBuilder();
            for (Attribute<?> a : e.attributes()) {
                switch (a) {
                    case SignatureAttribute g -> s.append(" sig ").append(g.signature().stringValue());
                    case ConstantValueAttribute v -> s.append(" = ").append(constant(v.constant().constantValue()));
                    case ExceptionsAttribute x -> x.exceptions().forEach(t -> s.append(" throws ").append(t.asInternalName()));
                    case AnnotationDefaultAttribute d -> s.append(" default ").append(value(d.defaultValue()));
                    case RuntimeVisibleAnnotationsAttribute r -> r.annotations().forEach(x -> s.append(' ').append(annotation(x)));
                    case RuntimeInvisibleAnnotationsAttribute r -> r.annotations().forEach(x -> s.append(' ').append(annotation(x)));
                    case RuntimeVisibleParameterAnnotationsAttribute r -> r.parameterAnnotations().forEach(l -> { s.append(" param"); l.forEach(x -> s.append(' ').append(annotation(x))); });
                    case RuntimeInvisibleParameterAnnotationsAttribute r -> r.parameterAnnotations().forEach(l -> { s.append(" param"); l.forEach(x -> s.append(' ').append(annotation(x))); });
                    default -> { if (a.attributeName().stringValue().equals("Deprecated")) s.append(" deprecated"); }
                }
            }
            return s.toString();
        }

        private static String constant(Object v) {   // -0.0, NaN and the type of the constant count
            return switch (v) {
                case Float f -> "F" + Float.floatToRawIntBits(f);
                case Double d -> "D" + Double.doubleToRawLongBits(d);
                default -> v.getClass().getSimpleName() + v;
            };
        }

        private static String annotation(Annotation a) {
            StringBuilder s = new StringBuilder("@").append(a.className().stringValue()).append('(');
            for (AnnotationElement e : a.elements()) s.append(e.name().stringValue()).append('=').append(value(e.value())).append(',');
            return s.append(')').toString();
        }

        private static String value(AnnotationValue v) {
            return switch (v) {
                case AnnotationValue.OfConstant c -> v.tag() + constant(c.resolvedValue());
                case AnnotationValue.OfArray a -> a.values().stream().map(Outside::value).toList().toString();
                case AnnotationValue.OfEnum e -> e.className().stringValue() + "." + e.constantName().stringValue();
                case AnnotationValue.OfClass c -> c.className().stringValue();
                case AnnotationValue.OfAnnotation a -> annotation(a.annotation());
            };
        }
    }

    /** Name, superclass and interfaces: the first bytes of a class file. */
    static List<String> supers(byte[] b) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(b));
            in.skipNBytes(8);
            int n = in.readUnsignedShort();
            Object[] cp = new Object[n];
            for (int i = 1; i < n; i++) {
                switch (in.readUnsignedByte()) {
                    case 1 -> cp[i] = in.readUTF();
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipNBytes(4);
                    case 5, 6 -> { in.skipNBytes(8); i++; }
                    case 7 -> cp[i] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.skipNBytes(2);
                    case 15 -> in.skipNBytes(3);
                    default -> throw new IOException("constant pool");
                }
            }
            List<String> l = new ArrayList<>();
            l.add(String.valueOf(in.readUnsignedShort()));       // access flags
            in.skipNBytes(2);
            int s = in.readUnsignedShort();
            if (s != 0) l.add((String) cp[(Integer) cp[s]]);
            for (int k = in.readUnsignedShort(); k > 0; k--) l.add((String) cp[(Integer) cp[in.readUnsignedShort()]]);
            return l;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static final class Incremental {
        final Compile c;
        final Pack old, next;
        final Set<String> names = new HashSet<>();               // a source with one of these is compiled again
        final Set<String> star = new HashSet<>();                // ... with one of these and an `import static x.*`
        final Map<String, Set<String>> inherited = new HashMap<>();   // changed class -> names a source with a subtype may see
        final Set<String> parents = new HashSet<>();             // changed classes whose subtypes are all compiled again
        final Map<String, Set<String>> words = new ConcurrentHashMap<>();
        Map<String, byte[]> now = new HashMap<>();
        String stop;                                             // why a full compile is needed
        ZipFile jar;

        Incremental(Compile c, Pack old, Pack next) { this.c = c; this.old = old; this.next = next; }

        byte[] library(String cls) throws IOException {
            byte[] b = this.next.outside.get(cls);
            if (b == null && this.c.jar != null) {
                if (this.jar == null) this.jar = new ZipFile(this.c.jar.toFile());
                ZipEntry e = this.jar.getEntry(cls + ".class");
                if (e != null) b = this.jar.getInputStream(e).readAllBytes();
            }
            return b;
        }

        byte[] any(String cls) throws IOException {
            byte[] b = this.now.get(cls);
            if (b == null) b = this.old.classes.get(cls);
            if (b == null) b = library(cls);
            if (b == null) {
                try (InputStream in = ClassLoader.getSystemResourceAsStream(cls + ".class")) { if (in != null) b = in.readAllBytes(); }
            }
            return b;
        }

        Set<String> ancestors(String cls) throws IOException {
            Set<String> all = new HashSet<>();
            List<String> todo = new ArrayList<>(List.of(cls));
            while (!todo.isEmpty()) {
                byte[] b = any(todo.removeLast());
                if (b == null) continue;
                List<String> s = supers(b);
                for (String x : s.subList(1, s.size())) if (all.add(x)) todo.add(x);
            }
            return all;
        }

        /** Some supertype has a member of this name: the class then hid or overloads it, and x.name can mean another one than before. */
        boolean above(String cls, String member) throws IOException {
            for (String a : ancestors(cls)) {
                byte[] b = any(a), o = this.old.classes.get(a);
                if (b == null || Outside.of(b).members.containsKey(member) || o != null && Outside.of(o).members.containsKey(member)) return true;
            }
            return false;
        }

        void compare(String cls, byte[] before, byte[] after) throws IOException {
            if (this.stop != null || Arrays.equals(before, after)) return;
            Outside a = before == null ? null : Outside.of(before), b = after == null ? null : Outside.of(after);
            if ((a == null || a.hidden) && (b == null || b.hidden)) return;
            if (a == null || b == null) {
                this.names.add((a == null ? b : a).simple);
                return;
            }
            boolean same = a.head.equals(b.head) && a.simple.equals(b.simple) && a.hidden == b.hidden && a.constants.equals(b.constants) && a.abstracts.equals(b.abstracts);
            if (!same || a.annotation && !a.members.equals(b.members)) {
                this.stop = cls + " changed its outline";
                return;
            }
            Set<String> all = new TreeSet<>(a.members.keySet());
            all.addAll(b.members.keySet());
            for (String n : all) {
                Set<String> x = a.members.getOrDefault(n, new TreeSet<>()), y = b.members.getOrDefault(n, new TreeSet<>());
                if (x.equals(y)) continue;
                if (IMPLICIT.contains(n)) {
                    this.stop = cls + "." + n + " changed";
                    return;
                }
                if (n.equals("<init>")) {
                    this.names.add(a.simple);
                    this.parents.add(cls);
                    continue;
                }
                Set<String> either = new HashSet<>(x), diff = new HashSet<>(x);
                either.addAll(y);
                diff.removeIf(y::contains);
                y.stream().filter(s -> !x.contains(s)).forEach(diff::add);
                boolean allPrivate = either.stream().allMatch(s -> s.charAt(1) == 'p');
                boolean newField = x.isEmpty() && y.stream().allMatch(s -> s.charAt(0) == 'f');
                this.inherited.computeIfAbsent(cls, k -> new HashSet<>()).add(n);
                if (diff.stream().anyMatch(s -> s.charAt(0) == 'm' && s.charAt(1) != 'p')) this.parents.add(cls);
                if ((allPrivate || newField) && !above(cls, n)) {
                    if (!allPrivate) this.star.add(n);
                } else {
                    this.names.add(n);
                }
            }
        }

        static final Pattern STAR = Pattern.compile("import\\s+static\\s[^;]*\\*");

        /** Every identifier-like word of the text, comments and strings included; unicode escapes first, as the language has it. */
        Set<String> words(String src) {
            return this.words.computeIfAbsent(src, k -> {
                String t = new String(this.c.src.get(k), StandardCharsets.UTF_8);
                Set<String> w = new HashSet<>();
                collect(t, w);
                if (t.contains("\\u")) {
                    collect(Pattern.compile("\\\\u+([0-9a-fA-F]{4})").matcher(t).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1), 16)))), w);
                }
                if (STAR.matcher(t).find() || t.contains("\\u")) w.add("*");
                return w;
            });
        }

        private static void collect(String t, Set<String> w) {
            int n = t.length();
            for (int i = 0; i < n; ) {
                if (!Character.isJavaIdentifierPart(t.charAt(i))) { i++; continue; }
                int j = i + 1;
                while (j < n && Character.isJavaIdentifierPart(t.charAt(j))) j++;
                w.add(t.substring(i, j));
                i = j;
            }
        }

        boolean reached(String src) throws IOException {
            Set<String> w = words(src);
            if (!Collections.disjoint(w, this.names) || w.contains("*") && !Collections.disjoint(w, this.star)) return true;
            if (this.parents.isEmpty() && this.inherited.isEmpty()) return false;
            for (String cls : this.old.of.getOrDefault(src, List.of())) {
                for (String a : ancestors(cls)) {
                    if (this.parents.contains(a)) return true;
                    Set<String> n = this.inherited.get(a);
                    if (n != null && !Collections.disjoint(w, n)) return true;
                }
            }
            return false;
        }

        Pack run() throws Exception {
            try {
                Set<String> todo = new TreeSet<>(), gone = new HashSet<>();
                for (var e : this.next.sources.entrySet()) if (!e.getValue().equals(this.old.sources.get(e.getKey()))) todo.add(e.getKey());
                for (String s : this.old.sources.keySet()) if (!this.next.sources.containsKey(s)) gone.addAll(this.old.of.getOrDefault(s, List.of()));
                Set<String> out = new TreeSet<>(this.old.outside.keySet());
                out.addAll(this.next.outside.keySet());
                for (String o : out) {
                    byte[] a = this.old.outside.get(o), b = this.next.outside.get(o);
                    compare(o, a != null ? a : jarOnly(o), b != null ? b : jarOnly(o));
                }
                for (String g : gone) compare(g, this.old.classes.get(g), library(g));
                int rounds = 0;
                while (true) {
                    if (this.stop == null) {
                        Set<String> rest = new HashSet<>(this.next.sources.keySet());
                        rest.removeAll(todo);
                        if (!this.names.isEmpty() || !this.star.isEmpty() || !this.parents.isEmpty() || !this.inherited.isEmpty()) {
                            rest.parallelStream().forEach(this::words);
                            for (String s : rest) if (reached(s)) todo.add(s);
                        }
                        if (rounds > 0 && this.done.containsAll(todo)) break;
                        if (todo.size() * 5 > this.next.sources.size() * 2 && todo.size() > 3) this.stop = todo.size() + " sources are reached";
                    }
                    if (this.stop != null) {
                        this.c.how = this.stop;
                        return null;
                    }
                    rounds++;
                    this.done = new HashSet<>(todo);
                    Map<String, byte[]> keep = new HashMap<>(this.old.classes);
                    keep.keySet().removeAll(gone);
                    for (String s : todo) keep.keySet().removeAll(this.old.of.getOrDefault(s, List.of()));
                    Files2 fm = new Files2(List.of());
                    if (!todo.isEmpty()) {
                        boolean[] ok = new boolean[1];
                        fm = this.c.javac(todo, List.of(keep, this.next.outside), ok);
                        if (!ok[0]) {
                            this.c.how = "the changed sources alone do not compile";
                            return null;
                        }
                    }
                    time(this.c.name + ": round " + rounds + ", " + todo.size() + " sources");
                    this.now = fm.out;
                    Set<String> touched = new TreeSet<>(fm.out.keySet());
                    for (String s : todo) touched.addAll(this.old.of.getOrDefault(s, List.of()));
                    for (String t : touched) {
                        if (!fm.out.containsKey(t) && keep.containsKey(t) || fm.out.containsKey(t) && keep.containsKey(t)) {
                            this.stop = t + " comes from two sources";
                            break;
                        }
                        byte[] a = this.old.classes.get(t), b = fm.out.get(t);
                        compare(t, a != null ? a : library(t), b != null ? b : library(t));
                    }
                    this.next.of.clear();
                    this.next.classes.clear();
                    this.next.classes.putAll(keep);
                    this.next.classes.putAll(fm.out);
                    for (String s : this.next.sources.keySet()) this.next.of.put(s, new ArrayList<>(todo.contains(s) ? fm.of.getOrDefault(s, List.of()) : this.old.of.getOrDefault(s, List.of())));
                    if (todo.isEmpty() && this.stop == null) break;
                }
                System.err.print(this.c.messages);
                this.c.how = this.done.size() + " of " + this.next.sources.size() + " sources";
                if (TIMES || this.done.size() <= 5) this.c.how += this.done.isEmpty() ? "" : ": " + String.join(", ", this.done.stream().map(s -> s.substring(s.lastIndexOf('/') + 1)).sorted().limit(12).toList());
                return this.next;
            } finally {
                if (this.jar != null) this.jar.close();
            }
        }

        private Set<String> done = Set.of();

        private byte[] jarOnly(String cls) throws IOException {
            if (this.c.jar == null) return null;
            if (this.jar == null) this.jar = new ZipFile(this.c.jar.toFile());
            ZipEntry e = this.jar.getEntry(cls + ".class");
            return e == null ? null : this.jar.getInputStream(e).readAllBytes();
        }
    }

    // ---- build

    final Path repo, jar;
    final boolean full;
    PzBuild(Path repo, Path jar, boolean full) { this.repo = repo; this.jar = jar; this.full = full; }

    TreeMap<String, byte[]> sources(String... dirs) throws IOException {
        TreeMap<String, byte[]> m = new TreeMap<>();
        for (String d : dirs) if (Files.isDirectory(this.repo.resolve(d))) readTree(this.repo.resolve(d), ".java").forEach((k, v) -> m.put(d + "/" + k, v));
        return m;
    }

    Compile compile(String name, String jarSha, List<String> options, TreeMap<String, byte[]> src, Map<String, byte[]> outside) {
        Compile c = new Compile();
        c.name = name;
        c.root = this.repo;
        c.jar = jarSha == null ? null : this.jar;
        c.jarSha = jarSha == null ? "" : jarSha;
        c.options = options;
        c.src = src;
        c.outside = outside;
        c.full = this.full;
        return c;
    }

    void build(String release, List<String> overrides) throws Exception {
        Path build = this.repo.resolve("build"), out = build.resolve("classes");
        FutureTask<String> jarSha = go("jar hashed", () -> sha(Files.readAllBytes(this.jar)));
        TreeMap<String, byte[]> stock = new TreeMap<>();
        boolean[] signed = new boolean[1], report = new boolean[1];
        String[] revision = new String[1];
        FutureTask<Void> unpack = go("stock classes", () -> {
            Set<String> wanted = new HashSet<>(overrides);
            try (ZipFile z = new ZipFile(this.jar.toFile())) {
                for (var it = z.entries(); it.hasMoreElements(); ) {
                    ZipEntry e = it.nextElement();
                    String n = e.getName();
                    if (n.startsWith("META-INF/") && n.endsWith(".SF") && n.indexOf('/', 9) < 0) signed[0] = true;
                    if (!n.endsWith(".class")) continue;
                    String c = n.substring(0, n.length() - 6);
                    boolean ours = wanted.contains(c);
                    for (int i = c.indexOf('$'); !ours && i >= 0; i = c.indexOf('$', i + 1)) ours = wanted.contains(c.substring(0, i));
                    if (ours) stock.put(c, z.getInputStream(e).readAllBytes());
                }
                report[0] = z.getEntry("zombie/core/IntegrityReport.class") != null;
                ZipEntry g = z.getEntry("zombie/GitVersion.class");
                if (g != null) {
                    for (FieldModel f : ClassFile.of().parse(z.getInputStream(g).readAllBytes()).fields()) {
                        if (f.fieldName().equalsString("REVISION")) f.findAttribute(java.lang.classfile.Attributes.constantValue()).ifPresent(v -> revision[0] = v.constant().constantValue().toString());
                    }
                }
            }
            Path dir = build.resolve("stock");
            Map<String, byte[]> there = Files.isDirectory(dir) ? readTree(dir, ".class") : Map.of();
            boolean same = there.size() == stock.size();
            for (var e : stock.entrySet()) same &= Arrays.equals(e.getValue(), there.get(e.getKey()));
            if (!same) {
                deleteTree(dir);
                writeClasses(dir, stock);
            }
            return null;
        });

        List<String> debug = List.of("--release", release, "-nowarn", "-Xlint:-options", "-g"), params = List.of("--release", release, "-nowarn", "-Xlint:-options", "-parameters", "-g");
        FutureTask<Pack> agent = null;
        Compile ac = null;
        TreeMap<String, byte[]> asrc = sources("src/agent");
        Compile mc = compile("main", get(jarSha), params, sources("src/overrides", "src/shims", "src/pzopt", "src/vendor"), Map.of());
        time("main sources read");
        get(unpack);
        if (signed[0] && !asrc.isEmpty()) {
            Compile x = ac = compile("agent", null, debug, asrc, Map.of());
            agent = go("agent compiled", x::run);
        }
        Pack main = mc.run();
        time("main compiled");
        OUT.println("compiled " + mc.how);

        // A signed jar: the classes of the game's packages leave the class path root; what ships is what we changed in them (build.sh says why)
        deleteTree(build.resolve("dev"));
        Path game = signed[0] ? build.resolve("dev/pzopt/overrides") : out;
        Map<String, byte[]> ours = new TreeMap<>(), theirs = new TreeMap<>();
        main.classes.forEach((n, b) -> (n.startsWith("pzopt/") ? ours : theirs).put(n, b));
        writeClasses(out, ours);
        writeClasses(game, theirs);
        time("classes written");
        if (signed[0]) OUT.println("projectzomboid.jar is signed: our changes load through the agent");
        StringBuilder info = new StringBuilder();
        if (revision[0] == null) throw new Fail("could not read zombie.GitVersion.REVISION from jar");
        info.append("signed=").append(signed[0]).append("\nrevision=").append(revision[0]).append("\njar.sha256=").append(get(jarSha)).append("\nclasses=").append(main.classes.size()).append('\n');
        stock.forEach((n, b) -> info.append(n).append(".class\tstock.").append(n.replace('/', '.').replace('$', '_')).append('=').append(sha(b)).append('\n'));
        replace(build.resolve("incr/info.txt"), utf(info.toString()));
        OUT.println("@classes " + game);          // build.sh starts the bytecode audit
        OUT.flush();

        // Every class file the jar has for an override must exist in our output too, otherwise the loose top-level class would load
        // against the jar's inner class.
        List<String> missing = stock.keySet().stream().filter(s -> !main.classes.containsKey(s)).toList();
        missing.forEach(m -> System.err.println("MISSING from build: " + m + ".class"));
        if (!missing.isEmpty()) throw new Fail(missing.size() + " classes missing");
        FutureTask<Void> sig = go("signatures checked", () -> { signatures(get(jarSha), overrides, stock, main.classes, game); return null; });
        if (report[0]) integrity(overrides, main.classes);
        if (signed[0]) {
            patches(build, out, theirs, get(jarSha), revision[0], debug);
            Pack ap = get(agent);
            Path aout = build.resolve("agent/classes");
            deleteTree(build.resolve("agent"));
            writeClasses(aout, ap.classes);
            Path ajar = out.resolve("pzopt/agent/pzopt-agent.jar");
            String akey = digest(ap.classes);
            byte[] kept = kept("agent-jar", akey);
            write(build.resolve("agent/manifest.txt"), utf("Premain-Class: pzoptagent.Agent\n"));
            Files.createDirectories(ajar.getParent());
            if (kept != null) {
                Files.write(ajar, kept);
            } else {   // the same bytes on every machine and in every build of the same classes: one date, not compressed
                if (ToolProvider.findFirst("jar").orElseThrow().run(OUT, System.err, "--create", "--file", ajar.toString(), "--manifest", build.resolve("agent/manifest.txt").toString(),
                    "--no-compress", "--date=2026-01-01T00:00:00Z", "-C", aout.toString(), ".") != 0) throw new Fail("jar failed");
                keep("agent-jar", akey, Files.readAllBytes(ajar));
            }
            time("agent jar");
            TreeMap<String, byte[]> bsrc = sources("src/branches");
            if (!bsrc.isEmpty()) {
                Compile bc = compile("branches", get(jarSha), params, bsrc, main.classes);
                branches(build, out, ap, main, bc.run(), get(jarSha));
                OUT.println("condition forms: compiled " + bc.how);
            }
        }
        get(sig);
    }

    /**
     * What ships of our edited game classes (docs/plan-load-patches.md): pzopt/pzopt.patch and, under pzopt/overrides, the classes that are ours alone.
     * tools/patch puts our edited methods and new members into the jar's own classes (Make: verified and linked), proves that every method of
     * the outcome is the jar's or ours (Same) and that nothing differs without a mark (Silent), and writes the difference (Pack). build/merged
     * holds the classes as they run, build/dev/pzopt/overrides those of the compiler.
     */
    void patches(Path build, Path out, Map<String, byte[]> theirs, String jarSha, String revision, List<String> options) throws Exception {
        Path dev = build.resolve("dev/pzopt/overrides"), merged = build.resolve("merged"), kept = build.resolve("incr/patch"), allow = this.repo.resolve("scripts/bytecode-audit.allow");
        Path over = this.repo.resolve("src/overrides");
        Compile tc = compile("patch", null, options, sources("tools/patch"), Map.of());
        Pack tool = tc.run();
        StringBuilder k = new StringBuilder(jarSha + revision + Runtime.version() + digest(tool.classes) + digest(theirs) + sha(Files.readAllBytes(allow)));
        sources("src/overrides").forEach((n, b) -> k.append(n).append(sha(b)));      // the marks
        String key = sha(utf(k.toString()));
        byte[] text = kept("patches", key);
        if (text == null || !Files.isRegularFile(kept.resolve("pzopt.patch")) || !Files.isDirectory(merged)) {
            deleteTree(merged);
            deleteTree(kept);
            Files.createDirectories(kept);
            String jar = this.jar.toString(), m = merged.toString(), d = dev.toString();
            StringBuilder said = new StringBuilder();
            said.append(patch(tool, "Make", "see the lines above (tools/patch/CLAUDE.md)", jar, d, over.toString(), out.toString(), m));
            said.append(patch(tool, "Same", "the methods above are neither the jar's nor ours", jar, d, m));
            String silent = patch(tool, "Silent", "an edit without its pzopt mark, or a switch table numbered another way", jar, d, m, allow.toString());
            Files.writeString(build.resolve("patch-silent.txt"), silent);
            said.append(patch(tool, "Pack", "not written", jar, m, revision, kept.toString()));
            String carried = patch(tool, "Carried", "not counted", jar, m);
            Files.writeString(build.resolve("patch-carried.txt"), carried);
            said.append(carried.lines().skip(1).limit(1).findFirst().orElse("")).append('\n');
            text = utf(said.toString());
            keep("patches", key, text);
        }
        try (Stream<Path> w = Files.walk(kept)) {
            for (Path p : (Iterable<Path>) w.filter(Files::isRegularFile)::iterator) write(out.resolve("pzopt").resolve(kept.relativize(p).toString()), Files.readAllBytes(p));
        }
        new String(text, StandardCharsets.UTF_8).lines().filter(l -> !l.startsWith("note ")).forEach(l -> OUT.println("load patches: " + l));
        time("load patches");
    }

    String patch(Pack tool, String step, String wrong, String... args) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int rc = runMain("pzpatch." + step, tool.classes, List.of(), new PrintStream(o, true, StandardCharsets.UTF_8), args);
        String text = o.toString(StandardCharsets.UTF_8);
        if (rc != 0) {
            List<String> l = text.lines().filter(x -> !x.startsWith("note ")).toList();
            l.subList(Math.max(0, l.size() - 60), l.size()).forEach(System.err::println);
            throw new Fail("LOAD PATCHES FAILED: " + step + ": " + wrong);
        }
        time("patches: " + step);
        return text;
    }

    static String digest(Map<String, byte[]> classes) {
        StringBuilder s = new StringBuilder();
        classes.forEach((n, b) -> s.append(n).append(' ').append(sha(b)).append('\n'));
        return sha(utf(s.toString()));
    }

    // a finished step's output beside the key of its inputs
    byte[] kept(String name, String key) {
        if (this.full) return null;
        try {
            byte[] b = Files.readAllBytes(this.repo.resolve("build/incr/" + name));
            byte[] body = Arrays.copyOfRange(b, 128, b.length);
            return new String(b, 0, 128, StandardCharsets.US_ASCII).equals(sha(utf(key + TOOL)) + sha(body)) ? body : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    void keep(String name, String key, byte[] body) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.write(utf(sha(utf(key + TOOL)) + sha(body)));
        b.write(body);
        replace(this.repo.resolve("build/incr/" + name), b.toByteArray());
    }

    static boolean contains(byte[] b, String w) {
        byte[] x = utf(w);
        outer:
        for (int i = 0, n = b.length - x.length; i <= n; i++) {
            for (int j = 0; j < x.length; j++) if (b[i + j] != x[j]) continue outer;
            return true;
        }
        return false;
    }

    /**
     * pzoptagent.Branches builds and verifies every form of the methods in src/branches and src/overrides (names pzoptBr...). It reads the classes that
     * hold such methods, the jar, and of all other classes who extends what: the key of the kept list.
     */
    void branches(Path build, Path out, Pack agent, Pack main, Pack forms, String jarSha) throws Exception {
        Path dir = out.resolve("pzopt/branches"), list = build.resolve("branch-forms.tsv");
        StringBuilder k = new StringBuilder(jarSha + Runtime.version() + digest(agent.classes) + digest(forms.classes));
        main.classes.forEach((n, b) -> k.append(n).append(supers(b)).append(contains(b, "pzoptBr") ? sha(b) : ""));
        Path merged = build.resolve("merged");
        readTree(merged, ".class").forEach((n, b) -> { if (contains(b, "pzoptBr")) k.append(n).append(sha(b)); });
        String key = sha(utf(k.toString()));
        byte[] text = kept("branch-forms", key);
        TreeMap<String, byte[]> used = new TreeMap<>(forms.classes);
        used.values().removeIf(b -> !contains(b, "pzoptBr"));
        if (text == null) {
            writeClasses(dir, forms.classes);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            int rc = runMain("pzoptagent.Branches", agent.classes, List.of(build.resolve("agent/classes"), out, merged, this.jar), new PrintStream(o, true, StandardCharsets.UTF_8),
                out.resolve("pzopt").toString(), this.jar.toString(), merged.toString());
            text = o.toByteArray();
            Files.write(list, text);
            if (rc != 0) {
                new String(text, StandardCharsets.UTF_8).lines().filter(l -> l.startsWith("ERROR")).limit(40).forEach(System.err::println);
                throw new Fail("BRANCH FORMS FAILED");
            }
            keep("branch-forms", key, text);
            for (String c : forms.classes.keySet()) if (!used.containsKey(c)) Files.delete(dir.resolve(c + ".class"));
        } else {
            writeClasses(dir, used);
            Files.write(list, text);
        }
        OUT.println(new String(text, StandardCharsets.UTF_8).lines().reduce((a, b) -> b).orElse(""));
        time("condition forms");
    }

    static final class Exit extends Error {
        final int code;
        Exit(int code) { super(null, null, false, false); this.code = code; }
    }

    public static void exit(int code) { throw new Exit(code); }

    /** The class's main in this JVM: its classes are loaded with System.exit turned into an exception. */
    static int runMain(String cls, Map<String, byte[]> own, List<Path> path, PrintStream out, String... args) throws Exception {
        List<URL> urls = new ArrayList<>();
        for (Path p : path) urls.add(p.toUri().toURL());
        ClassDesc system = ClassDesc.of("java.lang.System"), here = ClassDesc.of("PzBuild");
                try (URLClassLoader l = new URLClassLoader(urls.toArray(new URL[0]), PzBuild.class.getClassLoader()) {
            @Override protected Class<?> findClass(String n) throws ClassNotFoundException {
                byte[] b = own.get(n.replace('.', '/'));
                if (b == null) return super.findClass(n);
                ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(java.lang.classfile.ClassHierarchyResolver.ofResourceParsing((java.util.function.Function<ClassDesc, InputStream>) d -> {
                    byte[] o = d.isClassOrInterface() ? own.get(d.descriptorString().substring(1, d.descriptorString().length() - 1)) : null;
                    return o == null ? null : new ByteArrayInputStream(o);
                }).orElse(java.lang.classfile.ClassHierarchyResolver.defaultResolver())));
                byte[] c = cf.transformClass(cf.parse(b), ClassTransform.transformingMethodBodies((cb, e) -> {
                    if (e instanceof InvokeInstruction i && i.owner().asSymbol().equals(system) && i.name().equalsString("exit")) cb.invokestatic(here, "exit", MethodTypeDesc.ofDescriptor("(I)V"));
                    else cb.with(e);
                }));
                return defineClass(n, c, 0, c.length);
            }

            // The verifier asks for the same few hundred class files again for every form: the loader's own answer, kept
            private final Map<String, byte[]> asked = new ConcurrentHashMap<>();
            @Override public InputStream getResourceAsStream(String n) {
                byte[] b = this.asked.computeIfAbsent(n, k -> {
                    try (InputStream in = super.getResourceAsStream(k)) { return in == null ? new byte[0] : in.readAllBytes(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
                });
                return b.length == 0 ? null : new ByteArrayInputStream(b);
            }
        }) {
            var m = l.loadClass(cls).getDeclaredMethod("main", String[].class);
            m.setAccessible(true);
            System.setOut(out);
            m.invoke(null, (Object) args);
            return 0;
        } catch (java.lang.reflect.InvocationTargetException e) {
            if (e.getCause() instanceof Exit x) return x.code;
            throw e;
        } finally {
            System.setOut(OUT);
        }
    }

    // The game's integrity report must keep running (42.22.1 on, docs/findings-signed-jar-2026-11-04.md). MainScreenState's main
    // carries pzopt edits, so the bytecode audit skips it: this is the check that the merge kept the report's start.
    static void integrity(List<String> overrides, Map<String, byte[]> classes) {
        for (String c : overrides) if (c.startsWith("zombie/core/IntegrityReport")) throw new Fail(c + " must not be overridden: it is the game's integrity report");
        if (classes.containsKey("zombie/core/IntegrityReport")) throw new Fail("build/classes holds a zombie/core/IntegrityReport.class");
        byte[] b = classes.get("zombie/gameStates/MainScreenState");
        boolean starts = false;
        if (b != null) {
            for (MethodModel m : ClassFile.of().parse(b).methods()) {
                CodeModel code = m.code().orElse(null);
                if (code != null) for (var e : code) starts |= e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/core/IntegrityReport") && i.name().equalsString("collectInBackground");
            }
        }
        if (!starts) throw new Fail("the MainScreenState override does not start the game's IntegrityReport as the jar does");
    }

    /**
     * Structural check: every member other game classes can link against (everything but private) must still exist with the same
     * descriptor in our build. Added members are fine; removed or changed ones would break linking.
     * `synchronized` is an implementation attribute (ACC_SYNCHRONIZED), not part of a member's linkage, so javap printing it must not read
     * as a changed signature: the locked FMODSoundEmitter and StatisticsManager methods otherwise fail this check as "stock members missing
     * or changed" on a clean tree (reported on PR #35). The locked sets themselves are pinned at the bytecode level by EmitterDeferTest and
     * StatisticsLockTest. ACC_NATIVE is not part of the linkage either: LightingJNI's native methods are plain methods in our build that
     * dispatch to the library's or to pzopt.LightEngine (lightEngine, 2026-12-26). Only for that class.
     * A class whose file passed before, against the same jar, is not looked at again.
     */
    void signatures(String jarSha, List<String> overrides, Map<String, byte[]> stock, Map<String, byte[]> ours, Path game) throws Exception {
        String key = sha(utf("signatures " + jarSha + Runtime.version() + TOOL));
        byte[] k = kept("signatures", key);
        Set<String> good = k == null ? Set.of() : new HashSet<>(new String(k, StandardCharsets.UTF_8).lines().toList());
        List<String> pass = new ArrayList<>(), look = new ArrayList<>();
        for (String c : overrides) {
            if (!stock.containsKey(c)) continue;
            String id = c + " " + sha(ours.get(c));
            pass.add(id);
            if (!good.contains(id)) look.add(c);
        }
        if (!look.isEmpty()) {
            FutureTask<Map<String, List<String>>> other = go("javap stock", () -> javap(this.repo.resolve("build/stock"), look));
            Map<String, List<String>> mine = javap(game, look), jars = get(other);
            int bad = 0;
            for (String c : look) {
                List<String> lost = new ArrayList<>(jars.get(c));
                for (String m : mine.get(c)) lost.remove(m);
                if (lost.isEmpty()) continue;
                bad++;
                System.err.println("SIGNATURE MISMATCH in " + c.replace('/', '.') + " — stock members missing or changed in build:");
                lost.stream().sorted().limit(20).forEach(System.err::println);
            }
            if (bad > 0) throw new Fail("signature check: " + bad + " classes differ");
        }
        OUT.println("signatures: " + pass.size() + " classes match the jar's (" + look.size() + " looked at, the others passed before with the same bytes)");
        keep("signatures", key, utf(String.join("\n", pass)));
    }

    static Map<String, List<String>> javap(Path dir, List<String> classes) {
        List<String> args = new ArrayList<>(List.of("-p", "-cp", dir.toString()));
        for (String c : classes) args.add(c.replace('/', '.'));
        StringWriter o = new StringWriter(), e = new StringWriter();
        int rc = ToolProvider.findFirst("javap").orElseThrow().run(new PrintWriter(o), new PrintWriter(e), args.toArray(new String[0]));
        if (rc != 0) throw new Fail("javap failed in " + dir + ": " + e);
        List<List<String>> parts = new ArrayList<>();
        List<String> cur = null;
        for (String l : o.toString().lines().toList()) {
            if (l.startsWith("Compiled from ")) continue;
            if (cur == null) parts.add(cur = new ArrayList<>());
            if (l.equals("}")) { cur = null; continue; }
            if (l.stripLeading().startsWith("private") || l.contains("lambda$")) continue;
            cur.add(l.replaceFirst(" synchronized ", " "));
        }
        if (parts.size() != classes.size()) throw new Fail("javap printed " + parts.size() + " classes of " + classes.size());
        Map<String, List<String>> m = new HashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            String c = classes.get(i), head = parts.get(i).isEmpty() ? "" : parts.get(i).getFirst();
            if (!Pattern.compile("(^|\\s)" + Pattern.quote(c.replace('/', '.')) + "($|[\\s<{])").matcher(head).find()) throw new Fail("javap printed '" + head + "' for " + c);
            if (c.equals("zombie/iso/LightingJNI")) parts.get(i).replaceAll(l -> l.replaceFirst(" native ", " "));
            m.put(c, parts.get(i));
        }
        return m;
    }

    void tests() throws Exception {
        Path classes = this.repo.resolve("build/classes"), out = this.repo.resolve("build/tests");
        FutureTask<String> jarSha = go("jar hashed", () -> sha(Files.readAllBytes(this.jar)));
        TreeMap<String, byte[]> outside = new TreeMap<>();     // as the class path build/classes:build/dev/pzopt/overrides:jar:agent
        Path agent = this.repo.resolve("build/agent/classes"), over = this.repo.resolve("build/dev/pzopt/overrides");
        if (Files.isDirectory(agent)) outside.putAll(readTree(agent, ".class"));
        if (Files.isDirectory(over)) outside.putAll(readTree(over, ".class"));
        readTree(classes, ".class").forEach((n, b) -> { if (!n.startsWith("pzopt/overrides/") && !n.startsWith("pzopt/branches/")) outside.put(n, b); });
        Compile c = compile("tests", get(jarSha), List.of("--release", "25", "-nowarn"), sources("tests"), outside);
        writeClasses(out, c.run().classes);
        OUT.println("tests: compiled " + c.how);
    }

    public static void main(String[] a) {
        Map<String, String> o = new LinkedHashMap<>();
        for (int i = 1; i < a.length; i++) {
            if (a[i].equals("--full")) o.put("--full", "");
            else o.put(a[i], a[++i]);
        }
        int rc = 0;
        try {
            PzBuild b = new PzBuild(Path.of(o.get("--repo")), Path.of(o.get("--jar")), o.containsKey("--full"));
            if (a[0].equals("tests")) b.tests();
            else b.build(o.get("--release"), Files.readAllLines(Path.of(o.get("--overrides"))).stream().filter(l -> !l.isBlank()).toList());
        } catch (Fail e) {
            System.err.println(e.getMessage());
            rc = 1;
        } catch (Throwable t) {
            t.printStackTrace();
            rc = 3;
        }
        OUT.flush();
        time("done");
        Runtime.getRuntime().exit(rc);
    }
}
