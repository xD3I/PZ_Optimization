package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.constantpool.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

/** Every field and method an instruction names must exist, with that type: the check the JVM would do only when the line runs. */
final class Link {
   record Shape(String superName, List<String> interfaces, Set<String> members) { }

   static int check(Map<String, byte[]> classes, ZipFile jar, Path more) throws Exception {
      return check(classes, jar, more, null);
   }

   /** [found]: takes the lines instead of the console. */
   static int check(Map<String, byte[]> classes, ZipFile jar, Path more, java.util.List<String> found) throws Exception {
      Map<String, Optional<Shape>> shapes = new HashMap<>();
      int bad = 0;
      for (var e : classes.entrySet()) {
         for (MethodModel m : ClassFile.of().parse(e.getValue()).methods()) {
            if (m.code().isEmpty()) continue;
            Set<String> seen = new HashSet<>(); // each method of ours that uses it is named
            for (CodeElement c : m.code().get()) {
               if (c instanceof InvokeDynamicInstruction d) for (var x : d.bootstrapArgs()) if (x instanceof java.lang.constant.DirectMethodHandleDesc h && h.owner().isClassOrInterface()) { // A::b
                  String own = h.owner().descriptorString(), at = own.substring(1, own.length() - 1), k = h.methodName() + h.lookupDescriptor();
                  if (!at.startsWith("java/") && seen.add(at + "." + k) && !has(at, (h.refKind() <= 4 ? "f " : "m ") + k, shapes, classes, jar, more) && (bad++ < 40 || found != null)) {
                     String line = e.getKey() + " " + m.methodName() + m.methodType() + ": the new game has no " + at + "." + k; if (found == null) System.out.println("LINK " + line); else found.add(line); }
               }
               MemberRefEntry r = c instanceof InvokeInstruction i ? i.method() : c instanceof FieldInstruction f ? f.field() : null;
               if (r == null || r.owner().asInternalName().startsWith("[")) continue;
               String k = r.name().stringValue() + r.type().stringValue(), at = r.owner().asInternalName();
               if (!seen.add(at + "." + k) || r.owner().asInternalName().startsWith("java/lang/invoke/")) continue;
               if (!has(at, (c instanceof FieldInstruction ? "f " : "m ") + k, shapes, classes, jar, more) && (bad++ < 40 || found != null))
                  { String line = e.getKey() + " " + m.methodName() + m.methodType() + ": the new game has no " + at + "." + k; if (found == null) System.out.println("LINK " + line); else found.add(line); }
            }
         }
      }
      return bad;
   }

   private static boolean has(String cls, String member, Map<String, Optional<Shape>> shapes, Map<String, byte[]> classes, ZipFile jar, Path more) throws Exception {
      if (cls == null) return false;
      Optional<Shape> s = shapes.get(cls);
      if (s == null) {
         byte[] b = Make.find(cls, classes, jar, more);
         if (b == null) try (var in = ClassLoader.getSystemResourceAsStream(cls + ".class")) { b = in == null ? null : in.readAllBytes(); }
         if (b == null) s = Optional.empty();
         else {
            ClassModel m = ClassFile.of().parse(b);
            Set<String> mem = new HashSet<>();
            m.fields().forEach(f -> mem.add("f " + f.fieldName().stringValue() + f.fieldType().stringValue()));
            m.methods().forEach(f -> mem.add("m " + f.methodName().stringValue() + f.methodType().stringValue()));
            s = Optional.of(new Shape(m.superclass().map(x -> x.asInternalName()).orElse(null), m.interfaces().stream().map(x -> x.asInternalName()).toList(), mem));
         }
         shapes.put(cls, s);
      }
      if (s.isEmpty()) return true;   // a class neither the jar, our files nor Java has: optional parts of libraries
      if (s.get().members().contains(member) || has(s.get().superName(), member, shapes, classes, jar, more)) return true;
      for (String i : s.get().interfaces()) if (has(i, member, shapes, classes, jar, more)) return true;
      return false;
   }
}
