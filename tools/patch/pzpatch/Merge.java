package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.attribute.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;

/**
 * One of our classes put into the jar's class of the same name (2026-12-27, docs/plan-load-patches.md): the jar's class stays as it is,
 * constant pool first, and gets only what we changed: the edited methods, our new members, changed flags. A method we did not edit keeps
 * the jar's own bytes, not the recompiled ones.
 *
 * Edited = scripts/bytecode-audit.py's rule (a `pzopt` line in the method, or a reference to one of our names); the audit has proven the
 * rest equal. What the audit's allow file excuses (108 methods) runs as the jar has it.
 */
final class Merge {
   record Result(byte[] bytes, int kept, int edited, int added, List<String> notes) { }

   static final String LAMBDA = "lambda$", OURS = "lambda$pzopt$";

   static String key(MethodModel m) { return m.methodName().stringValue() + m.methodType().stringValue(); }

   private static boolean ours(String owner, String name) { return owner.contains("pzopt") || name.contains("pzopt"); }

   static boolean marked(MethodModel m, Set<Integer> marks) {
      if (m.code().isEmpty()) return false;
      int lo = Integer.MAX_VALUE, hi = -1;
      boolean hit = false;
      for (CodeElement e : m.code().get()) {
         switch (e) {
            case LineNumber l -> { lo = Math.min(lo, l.line()); hi = Math.max(hi, l.line()); hit |= marks.contains(l.line()) || marks.contains(l.line() - 1); }
            case InvokeInstruction i -> hit |= ours(i.owner().asInternalName(), i.name().stringValue());
            case FieldInstruction i -> hit |= ours(i.owner().asInternalName(), i.name().stringValue());
            case NewObjectInstruction i -> hit |= i.className().asInternalName().contains("pzopt");
            case TypeCheckInstruction i -> hit |= i.type().asInternalName().contains("pzopt");
            default -> { }
         }
      }
      if (hit) return true;
      for (int k : marks) if (k >= lo && k <= hi) return true;
      return false;
   }

   /** The lambda bodies of [self] a method names. */
   static Set<String> lambdas(MethodModel m, String self) {
      Set<String> out = new TreeSet<>();
      if (m.code().isPresent()) for (CodeElement e : m.code().get())
         if (e instanceof InvokeDynamicInstruction d) for (ConstantDesc c : d.bootstrapArgs())
            if (c instanceof DirectMethodHandleDesc h && h.methodName().startsWith(LAMBDA) && internal(h.owner()).equals(self)) out.add(h.methodName() + h.lookupDescriptor());
      return out;
   }

   static String internal(ClassDesc c) { String d = c.descriptorString(); return d.startsWith("L") ? d.substring(1, d.length() - 1) : d; }

   /** "owner.field" of every field of [ours] whose type is not the jar's: a method of the jar that names one cannot stay. */
   static Set<String> retyped(String name, byte[] stock, byte[] ours) {
      Map<String, String> was = new HashMap<>();
      for (FieldModel f : ClassFile.of().parse(stock).fields()) was.put(f.fieldName().stringValue(), f.fieldType().stringValue());
      Set<String> out = new HashSet<>();
      for (FieldModel f : ClassFile.of().parse(ours).fields()) { String d = was.get(f.fieldName().stringValue()); if (d != null && !d.equals(f.fieldType().stringValue())) out.add(name + "." + f.fieldName().stringValue()); }
      return out;
   }

   private static boolean names(MethodModel m, Set<String> retyped) {
      return m.code().isPresent() && m.code().get().elementStream().anyMatch(e -> e instanceof FieldInstruction f && retyped.contains(f.owner().asInternalName() + "." + f.name().stringValue()));
   }

   /**
    * [wasBytes]: the jar's class our source was made from; the same as [stockBytes] in a build, the older game's in a move (Move). What we
    * changed is always what differs from [was]. A method of ours whose original the game has changed since is not put in; it goes to [clash].
    */
   static Result merge(ClassFile cf, String name, byte[] wasBytes, byte[] stockBytes, byte[] oursBytes, Set<Integer> marks, Set<String> retyped, List<String> clash) {
      ClassModel w = cf.parse(wasBytes), s = cf.parse(stockBytes), o = cf.parse(oursBytes);
      List<String> notes = new ArrayList<>();
      Map<String, MethodModel> om = new LinkedHashMap<>(), sm = new LinkedHashMap<>(), wm = new LinkedHashMap<>();
      for (MethodModel m : w.methods()) wm.put(key(m), m);
      for (MethodModel m : o.methods()) om.put(key(m), m);
      for (MethodModel m : s.methods()) sm.put(key(m), m);
      String su = w.superclass().map(c -> c.asInternalName()).orElse(""), ou = o.superclass().map(c -> c.asInternalName()).orElse("");
      Set<String> take = new LinkedHashSet<>();   // our methods that go in, by our name
      for (var e : om.entrySet()) {
         MethodModel m = e.getValue(), t = wm.get(e.getKey());
         boolean lam = e.getKey().startsWith(LAMBDA);
         if (!lam && t == null || marked(m, marks) || names(m, retyped) || !su.equals(ou) && m.methodName().equalsString("<init>")) take.add(e.getKey());
      }
      for (boolean more = true; more; ) {   // an edited lambda takes the methods that make it along, a method of ours the lambdas it makes
         more = false;
         for (var e : om.entrySet()) {
            Set<String> l = lambdas(e.getValue(), name);
            if (!take.contains(e.getKey()) && l.stream().anyMatch(take::contains)) more |= take.add(e.getKey());
            if (take.contains(e.getKey())) more |= take.addAll(l);
         }
      }
      for (String k : List.copyOf(take)) {
         if (k.startsWith(LAMBDA)) continue;
         MethodModel was = wm.get(k), now = sm.get(k);
         if (was == null) { if (now != null) { clash.add(name + " " + k + ": the game has a method of this name now"); take.remove(k); } }
         else if (now == null) { clash.add(name + " " + k + ": gone"); take.remove(k); }
         else if (was.flags().flagsMask() != now.flags().flagsMask() || !text(w, was, new HashSet<>()).equals(text(s, now, new HashSet<>()))) { clash.add(name + " " + k + ": changed"); take.remove(k); }
      }
      Set<String> lam = take.stream().filter(k -> k.startsWith(LAMBDA)).collect(Collectors.toSet());
      int[] n = new int[3];
      Map<String, Set<String>> grams = new HashMap<>();
      sm.forEach((k, m) -> { if (m.code().isPresent()) for (String g : grams(m)) grams.computeIfAbsent(g, x -> new LinkedHashSet<>()).add(k); });
      Map<String, FieldModel> of = new LinkedHashMap<>();
      for (FieldModel f : o.fields()) of.put(f.fieldName().stringValue(), f);
      Map<String, FieldModel> wf = new HashMap<>();
      for (FieldModel f : w.fields()) wf.put(f.fieldName().stringValue(), f);
      ClassTransform t = new ClassTransform() {
         @Override public void accept(ClassBuilder b, ClassElement e) {
            switch (e) {
               case AccessFlags f -> b.withFlags(w.flags().flagsMask() == o.flags().flagsMask() ? f.flagsMask() : o.flags().flagsMask());
               case Superclass x -> { if (su.equals(ou)) b.with(x); else b.withSuperclass(o.superclass().get().asSymbol()); }
               case Interfaces x -> { if (names(w).equals(names(o))) b.with(x); else b.with(Interfaces.ofSymbols(o.interfaces().stream().map(c -> c.asSymbol()).toList())); }
               case FieldModel f -> {
                  FieldModel g = of.remove(f.fieldName().stringValue()), h = wf.get(f.fieldName().stringValue());
                  if (g != null && h != null && h.fieldType().equalsString(g.fieldType().stringValue()) && h.flags().flagsMask() == g.flags().flagsMask() && constant(g).equals(constant(h))) { b.with(f); return; }
                  if (g != null && (h == null || !h.fieldType().equalsString(f.fieldType().stringValue()) || h.flags().flagsMask() != f.flags().flagsMask())) clash.add(name + " field " + f.fieldName() + ": ours and the game's change meet");
                  boolean type = g != null && !g.fieldType().equalsString(f.fieldType().stringValue());
                  if (type) notes.add("field type " + f.fieldName() + " " + f.fieldType() + " -> " + g.fieldType());
                  if (g == null || !type && g.flags().flagsMask() == f.flags().flagsMask() && constant(g).equals(constant(f))) b.with(f);
                  else field(b, g);
               }
               case MethodModel m -> {
                  String k = key(m);
                  MethodModel x = om.get(k);
                  if (x == null || k.startsWith(LAMBDA) || !take.contains(k)) {
                     n[0]++;
                     MethodModel before = wm.get(k);
                     if (x == null || before == null || x.flags().flagsMask() == before.flags().flagsMask() || k.startsWith(LAMBDA)) b.with(m);
                     else {
                        notes.add("flags " + k + " " + Integer.toHexString(m.flags().flagsMask()) + " -> " + Integer.toHexString(x.flags().flagsMask()));
                        b.withMethod(m.methodName(), m.methodType(), x.flags().flagsMask(), mb -> { for (MethodElement me : m) if (!(me instanceof AccessFlags)) mb.with(me); });
                     }
                  } else { n[1]++; method(b, x, m, m.code().orElse(null), name, lam); }
               }
               case InnerClassesAttribute x -> { }
               case NestMembersAttribute x -> { }
               default -> b.with(e);
            }
         }
         @Override public void atEnd(ClassBuilder b) {
            for (FieldModel f : of.values()) if (!wf.containsKey(f.fieldName().stringValue())) field(b, f);
            for (String k : take) if (k.startsWith(LAMBDA) || !wm.containsKey(k)) { n[2]++; method(b, om.get(k), null, near(om.get(k), grams, sm), name, lam); }
            Map<String, InnerClassInfo> in = new LinkedHashMap<>();
            for (ClassModel c : List.of(s, o)) c.findAttribute(Attributes.innerClasses()).ifPresent(a -> { for (InnerClassInfo i : a.classes()) in.merge(i.innerClass().asInternalName(), i, (p, q) -> i.innerClass().asInternalName().startsWith(name + "$") ? q : p); });
            if (!in.isEmpty()) b.with(InnerClassesAttribute.of(in.values().stream().map(i -> InnerClassInfo.of(i.innerClass().asSymbol(), i.outerClass().map(c -> c.asSymbol()), i.innerName().map(u -> u.stringValue()), i.flagsMask())).toList()));
            Set<ClassDesc> nest = new LinkedHashSet<>();
            for (ClassModel c : List.of(s, o)) c.findAttribute(Attributes.nestMembers()).ifPresent(a -> a.nestMembers().forEach(m -> nest.add(m.asSymbol())));
            if (!nest.isEmpty()) b.with(NestMembersAttribute.ofSymbols(List.copyOf(nest)));
         }
      };
      byte[] r = cf.transformClass(s, t);
      return new Result(r, n[0], n[1], n[2], notes);
   }

   /** A method's instructions and jumps with those of its lambdas, whatever these are called: equal = the game did not touch it. */
   static List<String> text(ClassModel c, MethodModel m, Set<String> on) {
      List<String> r = new ArrayList<>();
      if (m.code().isEmpty()) return r;
      for (String s : Carried.list(m)) r.add(s);
      r.addAll(Same.targets(m));
      for (String l : lambdas(m, c.thisClass().asInternalName())) if (on.add(l)) for (MethodModel x : c.methods()) if (key(x).equals(l)) r.addAll(text(c, x, on));
      return r;
   }

   private static List<String> grams(MethodModel m) {
      List<String> l = Carried.list(m), r = new ArrayList<>();
      for (int i = 0; i + 4 <= l.size(); i++) r.add(String.join("|", l.subList(i, i + 4)));
      return r;
   }

   /** The jar's method a new one of ours has most in common with, or null. */
   private static CodeModel near(MethodModel m, Map<String, Set<String>> grams, Map<String, MethodModel> sm) {
      if (m.code().isEmpty()) return null;
      Map<String, Integer> hits = new TreeMap<>();
      for (String g : grams(m)) for (String k : grams.getOrDefault(g, Set.of())) hits.merge(k, 1, Integer::sum);
      return hits.entrySet().stream().max(Map.Entry.comparingByValue()).filter(e -> e.getValue() >= 3).map(e -> sm.get(e.getKey()).code().get()).orElse(null);
   }

   private static List<String> names(ClassModel c) { return c.interfaces().stream().map(x -> x.asInternalName()).toList(); }

   private static String constant(FieldModel f) { return f.findAttribute(Attributes.constantValue()).map(c -> "" + c.constant().constantValue()).orElse(""); }

   private static void field(ClassBuilder b, FieldModel f) {
      b.withField(f.fieldName().stringValue(), f.fieldTypeSymbol(), fb -> { for (FieldElement e : f) fb.with(e); });
   }

   private static String renamed(String n, String desc, Set<String> lam) { return lam.contains(n + desc) ? OURS + n.substring(LAMBDA.length()) : n; }

   /** Our method; its annotations, exceptions and generic signature as the jar's where the jar has it. */
   private static void method(ClassBuilder b, MethodModel m, MethodModel stock, CodeModel twin, String self, Set<String> lam) {
      b.withMethod(renamed(m.methodName().stringValue(), m.methodType().stringValue(), lam), m.methodTypeSymbol(), m.flags().flagsMask(), mb -> {
         for (MethodElement e : stock != null ? stock : m) if (!(e instanceof CodeModel) && !(e instanceof AccessFlags)) mb.with(e);
         if (m.code().isPresent()) { List<CodeElement> c = twin == null ? null : Slots.like(m, twin); mb.withCode(cb -> code(cb, c != null ? c : m.code().get(), self, lam)); }
      });
   }

   static void code(CodeBuilder cb, Iterable<CodeElement> from, String self, Set<String> lam) {
      for (CodeElement e : from) {
         if (e instanceof Attribute<?> || e instanceof LocalVariable || e instanceof LocalVariableType) continue;
         if (e instanceof InvokeDynamicInstruction d && d.bootstrapArgs().stream().anyMatch(c -> c instanceof DirectMethodHandleDesc h && lam.contains(h.methodName() + h.lookupDescriptor()) && internal(h.owner()).equals(self))) {
            ConstantDesc[] args = d.bootstrapArgs().stream().map(c -> c instanceof DirectMethodHandleDesc h && lam.contains(h.methodName() + h.lookupDescriptor()) && internal(h.owner()).equals(self)
               ? MethodHandleDesc.of(h.kind(), h.owner(), renamed(h.methodName(), h.lookupDescriptor(), lam), h.lookupDescriptor()) : c).toArray(ConstantDesc[]::new);
            cb.invokedynamic(DynamicCallSiteDesc.of(d.bootstrapMethod(), d.name().stringValue(), d.typeSymbol(), args));
         } else cb.with(e);
      }
   }
}
