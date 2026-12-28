package pzpatch;

import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.*;

/**
 * Move OLD_JAR NEW_JAR OVERRIDES SRC_OVERRIDES CLASSES OUT: our changes, made for the old game, on the new one's classes.
 * An edited method goes over as it is when the game left its original alone. Anything else is not guessed: it is named in
 * OUT/by-hand.txt, and the game's new method stays in its place. Named too: what a compiler had copied out of the old game (switch
 * tables, constants) and what the moved code calls and the new game no longer has.
 */
public final class Move {
   public static void main(String[] a) throws Exception {
      Path dir = Path.of(a[2]), src = Path.of(a[3]), more = Path.of(a[4]), out = Path.of(a[5]);
      Map<String, byte[]> ours = new TreeMap<>(), merged = new TreeMap<>(); List<String> hand = new ArrayList<>(); int moved = 0, added = 0, changedClasses = 0;
      try (ZipFile old = new ZipFile(a[0]); ZipFile jar = new ZipFile(a[1]); Stream<Path> w = Files.walk(dir)) {
         for (Path f : w.filter(p -> p.toString().endsWith(".class")).toList()) { String n = dir.relativize(f).toString().replace('\\', '/'); ours.put(n.substring(0, n.length() - 6), Files.readAllBytes(f)); }
         ClassFile cf = Make.classFile(ours, jar, more);
         Set<String> retyped = new HashSet<>();
         for (var e : ours.entrySet()) { byte[] s = read(old, e.getKey()); if (s != null) retyped.addAll(Merge.retyped(e.getKey(), s, e.getValue())); }
         for (var e : ours.entrySet()) {
            String n = e.getKey(); byte[] was = read(old, n), now = read(jar, n);
            if (was == null) { if (now != null) hand.add(n + ": the game has a class of this name now"); else merged.put(n, e.getValue()); continue; }
            Set<Integer> marks = Make.marks(src, n);
            if (now == null) { hand.add(n + ": the class is gone"); continue; }
            if (marks == null) { merged.put(n, e.getValue()); if (!Arrays.equals(was, now)) hand.add(n + ": written from scratch, the game changed its own"); continue; }
            if (!Arrays.equals(was, now)) changedClasses++;
            var t0 = Silent.tables(cf.parse(was)); var t1 = Silent.tables(cf.parse(now));
            for (String k : t0.keySet()) if (!t0.get(k).equals(t1.get(k))) hand.add(n + " " + k + ": switch table numbered another way (edited methods of " + n.replaceAll("\\$.*", "") + " that switch on it)");
            Merge.Result r = Merge.merge(cf, n, was, now, e.getValue(), marks, retyped, hand);
            merged.put(n, r.bytes()); moved += r.edited(); added += r.added();
         }
         // our own methods that hold a written-out piece of a game method the game has changed since: the copy is the old game's
         Map<String, Map<String, Set<String>>> pieces = new HashMap<>(); // source file -> piece -> changed methods it is in
         for (String n : ours.keySet()) {
            byte[] was = read(old, n), now = read(jar, n);
            if (was == null || now != null && Arrays.equals(was, now)) continue;
            ClassModel cw = cf.parse(was), cn = now == null ? null : cf.parse(now);
            Map<String, String> after = cn == null ? Map.of() : Against.texts(cn);
            for (MethodModel m : cw.methods()) {
               String k = Merge.key(m); if (m.code().isEmpty() || !k.startsWith("lambda$") && Against.text(cw, m).equals(after.get(k))) continue;
               if (k.startsWith("lambda$") && cn != null && cn.methods().stream().anyMatch(x -> Against.text(cn, x).equals(Against.text(cw, m)))) continue;
               for (String g : runs(m)) pieces.computeIfAbsent(n.replaceAll("\\$.*", ""), x -> new HashMap<>()).computeIfAbsent(g, x -> new TreeSet<>()).add(n + "." + k.replaceAll("\\(.*", ""));
            }
         }
         // a number of a changed game method that is in it no more, written again in our code
         Map<String, Map<String, String>> numbers = new HashMap<>();
         for (String n : ours.keySet()) {
            byte[] was = read(old, n), now = read(jar, n); if (was == null || now == null || Arrays.equals(was, now)) continue;
            Set<String> then = numbers(cf.parse(now), null).keySet();
            numbers(cf.parse(was), null).forEach((v, k) -> { if (!then.contains(v)) numbers.computeIfAbsent(n.replaceAll("\\$.*", ""), x -> new HashMap<>()).put(v, n + "." + k); });
         }
         for (var e : ours.entrySet()) {
            var gone = numbers.get(e.getKey().replaceAll("\\$.*", "")); byte[] was = read(old, e.getKey()); if (gone == null) continue;
            Map<String, String> before = was == null ? Map.of() : numbers(cf.parse(was), Merge::key);
            ClassModel o = cf.parse(e.getValue());
            for (MethodModel m : o.methods()) for (String v : numbers(m)) if (gone.containsKey(v) && !before.containsKey(Merge.key(m) + " " + v)) hand.add(e.getKey() + " " + Merge.key(m) + ": has the number " + v + " of " + gone.get(v) + ", which the game no longer has");
         }
         // what an edited method left for a hand calls of ours: part of the same edit
         for (int before = -1; before != hand.size();) {
            before = hand.size(); Set<String> left = new HashSet<>(); for (String s : hand) if (s.indexOf(':') > 0) left.add(s.substring(0, s.indexOf(':')));
            for (var e : ours.entrySet()) {
               ClassModel o = cf.parse(e.getValue()); byte[] was = read(old, e.getKey()); Set<String> had = new HashSet<>(); if (was != null) for (MethodModel m : cf.parse(was).methods()) had.add(Merge.key(m));
               Map<String, MethodModel> by = new HashMap<>(); for (MethodModel m : o.methods()) by.put(Merge.key(m), m);
               for (MethodModel m : o.methods()) if (left.contains(e.getKey() + " " + Merge.key(m)) && had.contains(Merge.key(m)) && m.code().isPresent())
                  for (CodeElement c : m.code().get()) if (c instanceof InvokeInstruction i && i.owner().asInternalName().equals(e.getKey())) {
                     String k = i.name().stringValue() + i.type().stringValue();
                     if (by.containsKey(k) && !had.contains(k) && left.add(e.getKey() + " " + k)) hand.add(e.getKey() + " " + k + ": called by " + m.methodName() + ", which is left for a hand");
                  }
            }
         }
         // the same for a piece of another class of the game, a longer run (FAR): short runs are everywhere
         Map<String, Set<String>> far = new HashMap<>();
         for (var z : Collections.list(old.entries())) {
            String n = z.getName(); if (!n.startsWith("zombie/") || !n.endsWith(".class")) continue; n = n.substring(0, n.length() - 6);
            byte[] was = read(old, n), now = read(jar, n); if (now != null && Arrays.equals(was, now)) continue;
            ClassModel cw = cf.parse(was); Map<String, String> after = now == null ? Map.of() : Against.texts(cf.parse(now));
            for (MethodModel m : cw.methods()) if (m.code().isPresent() && !m.methodName().stringValue().startsWith("lambda$") && !Against.text(cw, m).equals(after.get(Merge.key(m))))
               for (String g : runs(m, FAR)) far.computeIfAbsent(g, x -> new TreeSet<>()).add(n + "." + m.methodName());
         }
         for (var e : ours.entrySet()) {
            byte[] was = read(old, e.getKey()); Map<String, MethodModel> had = new HashMap<>(); if (was != null) for (MethodModel m : cf.parse(was).methods()) had.put(Merge.key(m), m);
            for (MethodModel m : cf.parse(e.getValue()).methods()) {
               if (m.code().isEmpty()) continue; Set<String> own = had.containsKey(Merge.key(m)) ? runs(had.get(Merge.key(m)), FAR) : Set.of(), from = new TreeSet<>();
               for (String g : runs(m, FAR)) if (!own.contains(g)) from.addAll(far.getOrDefault(g, Set.of()));
               from.removeIf(x -> x.startsWith(e.getKey().replaceAll("\\$.*", "")));
               if (!from.isEmpty()) hand.add(e.getKey() + " " + Merge.key(m) + ": holds a copy of " + from.stream().limit(4).collect(Collectors.joining(", ")) + " (another class), which the game changed");
            }
         }
         // a short condition of a changed method, written again in ours: a run of SHORT with a call in it that few methods of the file have
         Map<String, Map<String, Set<String>>> few = new HashMap<>(), shorts = new HashMap<>();
         for (String n : ours.keySet()) {
            byte[] was = read(old, n), now = read(jar, n); if (was == null) continue; String file = n.replaceAll("\\$.*", "");
            ClassModel cw = cf.parse(was); Map<String, String> after = now == null ? Map.of() : Against.texts(cf.parse(now));
            for (MethodModel m : cw.methods()) { if (m.code().isEmpty()) continue; String k = Merge.key(m); boolean same = k.startsWith("lambda$") || Against.text(cw, m).equals(after.get(k));
               for (String g : runs(m, SHORT)) if (g.contains("INVOKE")) { few.computeIfAbsent(file, x -> new HashMap<>()).computeIfAbsent(g, x -> new TreeSet<>()).add(n + "." + k); if (!same) shorts.computeIfAbsent(file, x -> new HashMap<>()).computeIfAbsent(g, x -> new TreeSet<>()).add(n + "." + m.methodName()); } }
         }
         for (var e : ours.entrySet()) {
            String file = e.getKey().replaceAll("\\$.*", ""); var of = shorts.get(file); if (of == null) continue; byte[] was = read(old, e.getKey());
            Map<String, MethodModel> had = new HashMap<>(); if (was != null) for (MethodModel m : cf.parse(was).methods()) had.put(Merge.key(m), m);
            for (MethodModel m : cf.parse(e.getValue()).methods()) { if (m.code().isEmpty()) continue; Set<String> own = had.containsKey(Merge.key(m)) ? runs(had.get(Merge.key(m)), SHORT) : Set.of(), from = new TreeSet<>();
               for (String g : runs(m, SHORT)) if (!own.contains(g) && of.containsKey(g) && few.get(file).get(g).size() <= FEW) from.addAll(of.get(g));
               if (!from.isEmpty()) hand.add(e.getKey() + " " + Merge.key(m) + ": repeats a few instructions of " + from.stream().limit(4).collect(Collectors.joining(", ")) + ", which the game changed"); }
         }
         for (var e : ours.entrySet()) {
            var of = pieces.get(e.getKey().replaceAll("\\$.*", "")); if (of == null) continue;
            ClassModel o = cf.parse(e.getValue()); byte[] was = read(old, e.getKey()); Set<String> had = new HashSet<>();
            if (was != null) for (MethodModel m : cf.parse(was).methods()) had.add(Merge.key(m));
            for (MethodModel m : o.methods()) {
               String k = Merge.key(m); if (m.code().isEmpty() || k.startsWith("lambda$") || had.contains(k)) continue;
               Set<String> from = new TreeSet<>(); for (String g : runs(m)) from.addAll(of.getOrDefault(g, Set.of()));
               if (!from.isEmpty()) hand.add(e.getKey() + " " + k + ": holds a copy of " + String.join(", ", from) + ", which the game changed");
            }
         }
         // constants the compiler wrote into our code: their values in the old game and in the new one
         Map<String, String> values = new HashMap<>(); constants(old, values);
         Map<String, String> then = new HashMap<>(); constants(jar, then);
         Set<String> gone = values.keySet().stream().filter(k -> !values.get(k).equals(then.get(k))).collect(Collectors.toCollection(TreeSet::new));
         for (String n : ours.keySet()) if (!n.contains("$") && Files.isRegularFile(src.resolve(n + ".java"))) {
            String text = Files.readString(src.resolve(n + ".java"));
            for (String k : gone) { String name = k.substring(k.indexOf('.') + 1), cls = k.substring(k.lastIndexOf('/') + 1, k.indexOf('.')).replace('$', '.'); if (text.matches("(?s).*\\b" + (n.equals(k.substring(0, k.indexOf('.'))) ? "" : java.util.regex.Pattern.quote(cls) + "\\.") + name + "\\b.*")) hand.add(n + ": uses the constant " + k + " (" + values.get(k) + " -> " + (then.containsKey(k) ? then.get(k) : "no constant any more") + ")"); }
         }
         ClassFile vf = Make.classFile(merged, jar, more); int v = 0;
         for (var e : merged.entrySet()) for (VerifyError x : vf.verify(e.getValue())) { v++; hand.add("verify " + e.getKey() + ": " + x.getMessage().lines().findFirst().orElse("")); }
         int l = Link.check(merged, jar, more, hand);
         for (var e : merged.entrySet()) { Path p = out.resolve("classes").resolve(e.getKey() + ".class"); Files.createDirectories(p.getParent()); Files.write(p, e.getValue()); }
         Files.write(out.resolve("by-hand.txt"), hand);
         System.out.println("moved " + moved + " edited methods and " + added + " of our own; classes the game changed under them " + changedClasses + "; for a hand " + hand.size() + ", verify errors " + v + ", link errors " + l);
         hand.stream().collect(Collectors.groupingBy(s -> s.replaceAll(".*: (changed|gone|the game has a method|ours and the game).*", "$1").replaceAll("^verify .*", "verify").replaceAll(".*(switch table|uses the constant|written from scratch|the class is gone|class of this name).*", "$1"), TreeMap::new, Collectors.counting())).forEach((k, c) -> System.out.println("   " + c + "  " + k));
         System.exit(hand.isEmpty() && l == 0 ? 0 : 1);
      }
   }
   /** Numbers that say something (no small ones, no powers of two below 4096) -> a method they are in, or with [key] "method number". */
   static Map<String, String> numbers(ClassModel c, java.util.function.Function<MethodModel, String> key) { Map<String, String> r = new HashMap<>(); for (MethodModel m : c.methods()) for (String v : numbers(m)) r.put(key == null ? v : key.apply(m) + " " + v, m.methodName().stringValue()); return r; }
   static Set<String> numbers(MethodModel m) {
      Set<String> r = new TreeSet<>(); if (m.code().isEmpty()) return r;
      for (CodeElement x : m.code().get()) if (x instanceof ConstantInstruction i && i.constantValue() instanceof Number n) { double d = Math.abs(n.doubleValue()); if (d > 100 && !(d < 4096 && Long.bitCount((long)d) == 1) || d != Math.rint(d) && d != 0.5) r.add("" + n); }
      return r;
   }
   /** Every run of RUN instructions. */
   static final int RUN = Integer.getInteger("run", 8);
   static final int SHORT = Integer.getInteger("short", 4), FEW = Integer.getInteger("few", 1);
   static final int FAR = Integer.getInteger("far", 20);
   static Set<String> runs(MethodModel m) { return runs(m, RUN); }
   static Set<String> runs(MethodModel m, int RUN) { List<String> l = Carried.list(m); Set<String> r = new HashSet<>(); for (int i = 0; i + RUN <= l.size(); i++) r.add(String.join("\n", l.subList(i, i + RUN)).replaceAll("lambda\\$[\\w$]+", "lambda")); return r; }
   static byte[] read(ZipFile z, String n) throws Exception { var e = z.getEntry(n + ".class"); return e == null ? null : z.getInputStream(e).readAllBytes(); }
   private static void constants(ZipFile z, Map<String, String> to) throws Exception {
      for (var e : Collections.list(z.entries())) if (e.getName().endsWith(".class") && e.getName().startsWith("zombie/")) { ClassModel c = ClassFile.of().parse(z.getInputStream(e).readAllBytes()); for (FieldModel f : c.fields()) f.findAttribute(Attributes.constantValue()).ifPresent(v -> { if (!f.fieldName().equalsString("REVISION")) to.put(c.thisClass().asInternalName() + "." + f.fieldName().stringValue(), "" + v.constant().constantValue()); }); }
   }
}
