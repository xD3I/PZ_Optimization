package pzni.build;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.util.*;

/**
 * The shapes of the native functions Java code calls through java.lang.foreign (an image holds a call only for the shapes named to
 * it), read from the bytecode: a walk over each method that follows ValueLayout constants into FunctionDescriptor.of, whatever
 * system the class is for. Jumps are not followed: a descriptor is built in a straight line everywhere we looked.
 */
final class Ffm {
   record L(String name) { }                                  // a layout
   record Fd(String ret, List<String> args) { }
   record Opt(String key, Object value) { }

   private static final Map<String, String> VALUE = Map.of("JAVA_INT", "jint", "JAVA_LONG", "jlong", "JAVA_FLOAT", "jfloat", "JAVA_DOUBLE", "jdouble",
      "JAVA_BYTE", "jbyte", "JAVA_SHORT", "jshort", "JAVA_CHAR", "jchar", "JAVA_BOOLEAN", "jboolean", "ADDRESS", "void*");
   private static final String F = "java.lang.foreign.";

   private final Map<String, Object> statics = new HashMap<>();
   private final Map<String, String> above = new HashMap<>();
   final Set<String> downcalls = new TreeSet<>(), upcalls = new TreeSet<>();
   int unread;

   /** What a static field holds; a class may name one that the class above it declares. */
   private Object held(String owner, String name) {
      for (String c = owner; c != null; c = above.get(c)) { Object v = statics.get(c + "." + name); if (v != null) return v; }
      return NO;
   }

   void scan(Collection<ClassModel> classes) {
      for (ClassModel m : classes) m.superclass().ifPresent(s -> above.put(m.thisClass().asInternalName(), s.asInternalName()));
      for (int pass = 0; pass < 3; pass++)
         for (ClassModel m : classes) for (MethodModel x : m.methods()) if (x.methodName().equalsString("<clinit>")) walk(x, false);
      for (ClassModel m : classes) for (MethodModel x : m.methods()) walk(x, true);
   }

   private Deque<Object> st;
   private static final Object NO = new Object();
   private Object pop() { return st.isEmpty() ? NO : st.pop(); }
   private void push(Object v) { st.push(v); }

   private void walk(MethodModel x, boolean record) {
      if (x.code().isEmpty()) return;
      st = new ArrayDeque<>();
      Map<Integer, Object> locals = new HashMap<>();
      for (CodeElement e : x.code().get()) {
         if (!(e instanceof Instruction)) continue;
         switch (e) {
            case ConstantInstruction c -> push(c.constantValue() instanceof Integer || c.constantValue() instanceof Long ? ((Number) c.constantValue()).intValue() : NO);
            case LoadInstruction i -> push(locals.getOrDefault(i.slot(), NO));
            case StoreInstruction i -> locals.put(i.slot(), pop());
            case FieldInstruction f -> {
               String at = f.owner().asInternalName() + "." + f.name().stringValue();
               switch (f.opcode()) {
                  case GETSTATIC -> push(f.owner().asInternalName().equals("java/lang/foreign/ValueLayout") ? value(f.name().stringValue()) : held(f.owner().asInternalName(), f.name().stringValue()));
                  case PUTSTATIC -> { Object v = pop(); if (v != NO) statics.put(at, v); }
                  case GETFIELD -> { pop(); push(NO); }
                  default -> { pop(); pop(); }
               }
            }
            case NewReferenceArrayInstruction n -> push(pop() instanceof Integer k && k >= 0 && k < 64 ? new Object[k] : NO);
            case NewPrimitiveArrayInstruction n -> { pop(); push(NO); }
            case NewMultiArrayInstruction n -> { for (int i = 0; i < n.dimensions(); i++) pop(); push(NO); }
            case NewObjectInstruction n -> push(NO);
            case ArrayStoreInstruction s -> { Object v = pop(), i = pop(), a = pop(); if (a instanceof Object[] o && i instanceof Integer k && k >= 0 && k < o.length) o[k] = v; }
            case ArrayLoadInstruction l -> { Object i = pop(), a = pop(); push(a instanceof Object[] o && i instanceof Integer k && k >= 0 && k < o.length && o[k] != null ? o[k] : NO); }
            case StackInstruction s -> stack(s.opcode());
            case InvokeInstruction i -> invoke(i, record);
            case InvokeDynamicInstruction i -> { for (int k = 0; k < i.typeSymbol().parameterCount(); k++) pop(); if (!i.typeSymbol().returnType().equals(ConstantDescs.CD_void)) push(NO); }
            case TypeCheckInstruction t -> { if (t.opcode() == Opcode.INSTANCEOF) { pop(); push(NO); } }
            case OperatorInstruction o -> { if (o.opcode() != Opcode.ARRAYLENGTH && !o.opcode().name().endsWith("NEG")) pop(); pop(); push(NO); }
            case ConvertInstruction c -> { pop(); push(NO); }
            case BranchInstruction b -> { if (b.opcode().name().startsWith("IF_")) pop(); if (b.opcode() != Opcode.GOTO && b.opcode() != Opcode.GOTO_W) pop(); else st.clear(); }
            case ReturnInstruction r -> st.clear();
            case ThrowInstruction t -> st.clear();
            case LookupSwitchInstruction s -> pop();
            case TableSwitchInstruction s -> pop();
            case MonitorInstruction m -> pop();
            default -> { }
         }
      }
   }

   private Object value(String name) {
      String v = VALUE.get(name.replace("_UNALIGNED", ""));
      return v == null ? NO : new L(v);
   }

   /** One entry a value, long and double too: what matters here is an address or an array. */
   private void stack(Opcode op) {
      switch (op) {
         case POP -> pop();
         case POP2 -> { pop(); if (!st.isEmpty()) pop(); }
         case DUP -> { Object a = pop(); push(a); push(a); }
         case DUP_X1 -> { Object a = pop(), b = pop(); push(a); push(b); push(a); }
         case DUP_X2 -> { Object a = pop(), b = pop(), c = pop(); push(a); push(c); push(b); push(a); }
         case DUP2 -> { Object a = pop(); push(a); push(a); }
         case SWAP -> { Object a = pop(), b = pop(); push(a); push(b); }
         default -> { }
      }
   }

   private static List<String> layouts(Object v) {
      if (!(v instanceof Object[] o)) return null;
      List<String> l = new ArrayList<>();
      for (Object x : o) { if (!(x instanceof L y)) return null; l.add(y.name); }
      return l;
   }

   private void invoke(InvokeInstruction i, boolean record) {
      MethodTypeDesc t = i.typeSymbol();
      Object[] a = new Object[t.parameterCount()];
      for (int k = a.length - 1; k >= 0; k--) a[k] = pop();
      Object self = i.opcode() == Opcode.INVOKESTATIC ? NO : pop(), r = NO;
      String owner = i.owner().asInternalName().replace('/', '.'), n = i.name().stringValue();
      if (owner.startsWith(F)) switch (n) {
         case "of", "ofVoid" -> {
            if (owner.equals(F + "FunctionDescriptor")) {
               List<String> args = layouts(a[a.length - 1]);
               if (args != null && (n.equals("ofVoid") || a[0] instanceof L)) { Fd f = new Fd(n.equals("of") ? ((L) a[0]).name : "void", args); r = f; if (record) down(f, List.of()); }
               else if (record) unread++;
            }
         }
         case "structLayout", "unionLayout" -> { List<String> m = layouts(a[0]); if (m != null) r = new L((n.startsWith("s") ? "struct" : "union") + "(" + String.join(",", m) + ")"); }
         case "sequenceLayout" -> { if (a.length == 2 && a[0] instanceof Integer c && a[1] instanceof L l) r = new L("sequence(" + c + "," + l.name + ")"); }
         case "paddingLayout" -> { if (a[0] instanceof Integer c) r = new L("padding(" + c + ")"); }
         case "withName", "withoutName", "withByteAlignment", "withTargetLayout", "withOrder", "withoutTargetLayout" -> r = self;
         case "firstVariadicArg" -> { if (a[0] instanceof Integer c) r = new Opt("firstVariadicArg", c); }
         case "captureCallState" -> r = new Opt("captureCallState", true);
         case "critical" -> r = new Opt("critical", a[0] instanceof Integer c && c == 1 ? "{\"allowHeapAccess\":true}" : true);
         case "downcallHandle" -> {
            Object fd = a[a.length - 2];
            if (record && fd instanceof Fd f && a[a.length - 1] instanceof Object[] o) { List<Opt> l = new ArrayList<>(); for (Object x : o) if (x instanceof Opt p) l.add(p); down(f, l); }
         }
         case "upcallStub" -> { for (Object x : a) if (record && x instanceof Fd f) upcalls.add(json(f, List.of())); }
         default -> { }
      } else for (int k = 0; k < a.length; k++) if (t.parameterType(k).descriptorString().equals("[Ljava/lang/foreign/MemoryLayout;") && record) {
         // a helper that makes the descriptor: its return layout is the parameter before, when there is one
         List<String> args = layouts(a[k]);
         if (args == null) continue;
         boolean ret = k > 0 && t.parameterType(k - 1).descriptorString().startsWith("Ljava/lang/foreign/");
         if (ret && a[k - 1] instanceof L l) down(new Fd(l.name, args), List.of());
         else { down(new Fd("jint", args), List.of()); down(new Fd("void", args), List.of()); }
      }
      if (!t.returnType().equals(ConstantDescs.CD_void)) push(r);
   }

   private void down(Fd f, List<Opt> o) { downcalls.add(json(f, o)); }

   private static String json(Fd f, List<Opt> o) {
      StringBuilder s = new StringBuilder("{\"returnType\":\"").append(f.ret).append("\",\"parameterTypes\":[");
      for (int i = 0; i < f.args.size(); i++) s.append(i == 0 ? "\"" : ",\"").append(f.args.get(i)).append('"');
      s.append(']');
      if (!o.isEmpty()) { s.append(",\"options\":{"); for (int i = 0; i < o.size(); i++) s.append(i == 0 ? "\"" : ",\"").append(o.get(i).key).append("\":").append(o.get(i).value); s.append('}'); }
      return s.append('}').toString();
   }
}
