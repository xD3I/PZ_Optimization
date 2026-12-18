package pzoptagent;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Dev-only (round 3 of the container pass): {@code new} of a java.util container in the game's classes becomes {@code new} of a drop-in
 * subclass from pzopt.ds at load time. Off unless -Dpzopt.dsRewrite names types; then
 * <pre>
 *   -Dpzopt.dsRewrite=stack,vector,linkedlist      the types (see TYPES; "type:variant" picks another drop-in)
 *   scan among the types: ArrayList.contains / indexOf / remove(Object) calls go to pzopt.ds.Scan, no type changes
 *   -Dpzopt.dsRewriteExclude=zombie/iso/IsoChunk,zombie/iso/IsoChunk.FreeLocks     classes, class.field (where the new object is stored), class.method() or class:line
 *   -Dpzopt.dsRewriteOnly=...     the same names: only these places change (empty = every place)
 *   -Dpzopt.dsRewriteMap=hashmap@zombie/a/B:12;zombie/a/C.f,hashmap:stockfilter@zombie/a/D:7     a drop-in per place; places not named keep the stock type
 * </pre>
 * The constructor calls of collection subclasses (super()) and constructor references stay. Any error: the bytes as they came, one
 * log line. Counts go to Zomboid/pzopt-dsrewrite.out at exit (the run folder gets it).
 */
final class Rewrite implements ClassFileTransformer {
   /** Name in the property -> "stock type, drop-in". The unlocked ones (stack, vector, ...) are only exact for containers one thread uses: the exclude list names the others. */
   private static final Map<String, String> TYPES = Map.ofEntries(
      Map.entry("stack", "java/util/Stack pzopt/ds/FastStack"),
      Map.entry("vector", "java/util/Vector pzopt/ds/FastVector"),
      Map.entry("stack:trace", "java/util/Stack pzopt/ds/TracedStack"),
      Map.entry("vector:trace", "java/util/Vector pzopt/ds/TracedVector"),
      Map.entry("linkedlist", "java/util/LinkedList pzopt/ds/RingLinkedList"),
      Map.entry("hashtable", "java/util/Hashtable pzopt/ds/SnapshotHashtable"),
      Map.entry("clq", "java/util/concurrent/ConcurrentLinkedQueue pzopt/ds/RingClq"),
      Map.entry("cld", "java/util/concurrent/ConcurrentLinkedDeque pzopt/ds/LockedDeque"),
      Map.entry("chm", "java/util/concurrent/ConcurrentHashMap pzopt/ds/SnapshotChm"),
      Map.entry("hashmap", "java/util/HashMap pzopt/ds/FlatHashMap"),
      Map.entry("hashmap:trace", "java/util/HashMap pzopt/ds/TracedHashMap"),
      Map.entry("hashmap:filter", "java/util/HashMap pzopt/ds/FlatFilterMap"),
      Map.entry("hashmap:stored", "java/util/HashMap pzopt/ds/FlatStoredHashMap"),
      Map.entry("hashmap:stockfilter", "java/util/HashMap pzopt/ds/FilterHashMap"),
      Map.entry("hashmap:indexed", "java/util/HashMap pzopt/ds/IndexedHashMap"),
      Map.entry("hashmap:ref", "java/util/HashMap pzopt/ds/FlatRefHashMap"),
      Map.entry("hashmap:refshared", "java/util/HashMap pzopt/ds/FlatRefSharedHashMap"),
      Map.entry("hashmap:reftyped", "java/util/HashMap pzopt/ds/FlatRefTypedHashMap"),
      Map.entry("hashmap:refobj", "java/util/HashMap pzopt/ds/FlatRefObjHashMap"),
      Map.entry("hashset", "java/util/HashSet pzopt/ds/FlatHashSet"),
      Map.entry("hashset:walk", "java/util/HashSet pzopt/ds/WalkHashSet"),
      Map.entry("arraylist", "java/util/ArrayList pzopt/ds/FastArrayList"),
      Map.entry("arraylist:indexed", "java/util/ArrayList pzopt/ds/IndexedArrayList"),
      Map.entry("arraylist:gap", "java/util/ArrayList pzopt/ds/GapArrayList"));
   /**
    * Places no hash type ever changes: road and world generation walk sets of Vector2D / RoadEdge / Road, and that order decides the generated
    * world; a drop-in's order for these keys has no test of its own yet.
    */
   private static final String WORLDGEN = "zombie/iso/worldgen/";
   private static final String[] GAME = {"zombie/", "astar/", "se/krka/", "fmod/", "pzopt/"};
   private final Map<String, String> types = new HashMap<>(); // java/util/Stack -> pzopt/ds/FastStack
   private final Set<String> exclude = new HashSet<>(), only = new HashSet<>();
   private final Map<String, String> places = new HashMap<>(); // dsRewriteMap: "java/util/HashMap zombie/a/B:12" -> drop-in
   private final Map<String, Integer> counts = new TreeMap<>(); // "type: rewritten | excluded | super | reference"
   private final List<String> sites = new ArrayList<>();
   private boolean failed, scan;

   static void install(Instrumentation inst) {
      try {
         String spec = System.getProperty("pzopt.dsRewrite", "");
         String map = System.getProperty("pzopt.dsRewriteMap", "");
         if (spec.isEmpty() && map.isEmpty()) {
            return;
         }
         Rewrite r = new Rewrite();
         for (String m : map.split(",")) {
            int at = m.indexOf('@');
            String target = at < 0 ? null : TYPES.get(m.substring(0, at).trim());
            if (target == null) {
               if (!m.isBlank()) {
                  Agent.log("dsRewriteMap: not understood: " + m.substring(0, Math.min(60, m.length())));
               }
               continue;
            }
            r.map(target, m.substring(at + 1).split(";"));
         }
         for (String t : spec.split(",")) {
            if (t.trim().equals("scan")) {
               r.scan = true;
               continue;
            }
            if (t.isBlank()) {
               continue;
            }
            String target = TYPES.get(t.trim());
            if (target == null) {
               Agent.log("dsRewrite: unknown type " + t + "; known: " + TYPES.keySet());
               continue;
            }
            String[] p = target.split(" ");
            r.types.put(p[0], p[1]);
         }
         for (String e : System.getProperty("pzopt.dsRewriteExclude", "").split(",")) {
            r.exclude.add(e.trim());
         }
         for (String e : System.getProperty("pzopt.dsRewriteOnly", "").split(",")) {
            if (!e.isBlank()) {
               r.only.add(e.trim());
            }
         }
         List<String> early = new ArrayList<>();
         for (Class<?> c : inst.getAllLoadedClasses()) {
            if (game(c.getName().replace('.', '/'))) {
               early.add(c.getName());
            }
         }
         inst.addTransformer(r, false);
         Runtime.getRuntime().addShutdownHook(new Thread(r::report, "pzopt-dsrewrite"));
         Agent.log("dsRewrite: " + r.types + (r.scan ? " + scan" : "") + ", exclude " + r.exclude.size() + ", only " + r.only.size() + (early.isEmpty() ? "" : ", loaded too early: " + early));
      } catch (Throwable t) {
         Agent.log("dsRewrite off: " + t);
      }
   }

   /** target = "stock type, drop-in"; the places are named as in the exclude list. */
   private void map(String target, String... names) {
      String[] p = target.split(" ");
      for (String n : names) {
         if (!n.isBlank()) {
            places.put(p[0] + " " + n.trim(), p[1]);
         }
      }
      types.putIfAbsent(p[0], ""); // looked at, changed only where a place is named
   }

   /** The drop-in for this place, null = the stock type stays. */
   private String target(String type, String cls, String site, String field, int line) {
      if (!places.isEmpty()) {
         for (String n : new String[] {cls + ":" + line, field, site, cls}) {
            String t = n == null ? null : places.get(type + " " + n);
            if (t != null) {
               return t;
            }
         }
      }
      String t = types.get(type);
      return t.isEmpty() || !wanted(cls, site, field, line) ? null : t;
   }

   private static boolean game(String name) {
      if (name.startsWith("pzopt/ds/") || name.startsWith("pzoptagent/")) {
         return false;
      }
      for (String p : GAME) {
         if (name.startsWith(p)) {
            return true;
         }
      }
      return false;
   }

   private synchronized void count(String type, String what, String site) {
      counts.merge(type + "\t" + what, 1, Integer::sum);
      sites.add(type + "\t" + what + "\t" + site);
   }

   @Override
   public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
      if (name == null || redefined != null || !game(name) || exclude.contains(name)) {
         return null;
      }
      try {
         boolean any = scan && contains(bytes, "java/util/ArrayList".getBytes(StandardCharsets.UTF_8));
         for (String t : types.keySet()) {
            any |= contains(bytes, t.getBytes(StandardCharsets.UTF_8));
         }
         return any ? rewrite(loader, name, bytes) : null;
      } catch (Throwable t) {
         synchronized (this) {
            counts.merge("errors\t" + t.getClass().getSimpleName(), 1, Integer::sum);
            if (!failed) {
               failed = true;
               Agent.log("dsRewrite: " + name + " stays as it was: " + t);
            }
         }
         return null;
      }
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

   private byte[] rewrite(ClassLoader loader, String name, byte[] bytes) {
      ClassFile cf = ClassFile.of(ClassFile.StackMapsOption.STACK_MAPS_WHEN_REQUIRED,
         ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(loader == null ? ClassLoader.getSystemClassLoader() : loader)));
      ClassModel model = cf.parse(bytes);
      boolean[] changed = {false};
      ClassTransform t = (b, e) -> {
         if (!(e instanceof java.lang.classfile.MethodModel m) || m.code().isEmpty()) {
            b.with(e);
            return;
         }
         String[] take = plan(name, m.methodName().stringValue(), m.code().get());
         if (take == null) {
            b.with(e);
            return;
         }
         changed[0] = true;
         int[] at = {0};
         b.transformMethod(m, java.lang.classfile.MethodTransform.transformingCode((CodeTransform)(cb, ce) -> {
            String to = ce instanceof Instruction ? take[at[0]++] : null;
            if (to != null) {
               if (ce instanceof NewObjectInstruction) {
                  cb.new_(ClassDesc.ofInternalName(to));
                  return;
               }
               InvokeInstruction i = (InvokeInstruction)ce;
               if (i.opcode() == Opcode.INVOKEVIRTUAL) {
                  cb.invokestatic(ClassDesc.of("pzopt.ds.Scan"), i.name().stringValue(),
                     java.lang.constant.MethodTypeDesc.of(i.typeSymbol().returnType(), ClassDesc.of("java.util.ArrayList"), java.lang.constant.ConstantDescs.CD_Object));
                  return;
               }
               cb.invokespecial(ClassDesc.ofInternalName(to), "<init>", i.typeSymbol());
               return;
            }
            cb.with(ce);
         }));
      };
      byte[] out = cf.transformClass(model, t);
      return changed[0] ? out : null;
   }

   /** Per instruction of the method the drop-in its NEW or constructor call gets ("scan" for a search call), null = it stays; null for the whole method = nothing to change. */
   private String[] plan(String cls, String method, CodeModel code) {
      List<Instruction> ins = new ArrayList<>();
      List<Integer> lines = new ArrayList<>();
      int line = 0;
      for (CodeElement e : code) {
         if (e instanceof Instruction i) {
            ins.add(i);
            lines.add(line);
         } else if (e instanceof LineNumber l) {
            line = l.line();
         }
      }
      String[] take = null;
      Map<String, ArrayList<Integer>> open = new HashMap<>();
      for (int i = 0; i < ins.size(); i++) {
         if (scan && ins.get(i) instanceof InvokeInstruction v && search(v)) {
            String site = cls + "." + method + "()";
            if (exclude.contains(site) || !wanted(cls, site, null, 0)) {
               count("scan", "excluded", site);
               continue;
            }
            if (take == null) {
               take = new String[ins.size()];
            }
            take[i] = "scan";
            count("scan", "rewritten", site + " " + v.name().stringValue());
         } else if (ins.get(i) instanceof NewObjectInstruction n && types.containsKey(n.className().asInternalName())) {
            open.computeIfAbsent(n.className().asInternalName(), k -> new ArrayList<>()).add(i);
         } else if (ins.get(i) instanceof InvokeInstruction c && c.opcode() == Opcode.INVOKESPECIAL && c.name().equalsString("<init>")
            && types.containsKey(c.owner().asInternalName())) {
            String type = c.owner().asInternalName();
            ArrayList<Integer> o = open.get(type);
            if (o == null || o.isEmpty()) {
               count(type, "super", cls + "." + method + "()");
               continue;
            }
            int from = o.remove(o.size() - 1);
            String site = cls + "." + method + "()";
            String field = i + 1 < ins.size() && ins.get(i + 1) instanceof FieldInstruction f
               && (f.opcode() == Opcode.PUTFIELD || f.opcode() == Opcode.PUTSTATIC) ? f.owner().asInternalName() + "." + f.name().stringValue() : null;
            if (cls.startsWith(WORLDGEN) && type.startsWith("java/util/Hash") || exclude.contains(site) || exclude.contains(cls + ":" + lines.get(from)) || field != null && exclude.contains(field)
               || target(type, cls, site, field, lines.get(from)) == null) {
               count(type, "excluded", (field != null ? field : site) + "\t" + cls + ":" + lines.get(from));
               continue;
            }
            if (take == null) {
               take = new String[ins.size()];
            }
            take[from] = take[i] = target(type, cls, site, field, lines.get(from));
            count(type, "rewritten", (field != null ? field : site) + "\t" + cls + ":" + lines.get(from));
         }
      }
      return take;
   }

   private boolean wanted(String cls, String site, String field, int line) {
      return only.isEmpty() || only.contains(cls) || only.contains(site) || only.contains(cls + ":" + line) || field != null && only.contains(field);
   }

   private static boolean search(InvokeInstruction v) {
      return v.opcode() == Opcode.INVOKEVIRTUAL && v.owner().asInternalName().equals("java/util/ArrayList")
         && (v.name().equalsString("contains") || v.name().equalsString("indexOf")
            || v.name().equalsString("remove") && v.type().equalsString("(Ljava/lang/Object;)Z"));
   }

   private synchronized void report() {
      try {
         StringBuilder b = new StringBuilder();
         counts.forEach((k, v) -> b.append("count\t").append(k).append('\t').append(v).append('\n'));
         for (String s : sites) {
            b.append("site\t").append(s).append('\n');
         }
         Files.writeString(Path.of(System.getProperty("user.home"), "Zomboid", "pzopt-dsrewrite.out"), b.toString());
      } catch (Throwable ignored) {
      }
   }
}
