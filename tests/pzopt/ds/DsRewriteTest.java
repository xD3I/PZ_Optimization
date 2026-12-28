package pzopt.ds;

import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/** The load-time rewriter (pzoptagent.Rewrite, dev) over every game class and every override, each drop-in in turn: the JDK's verifier takes each result. */
public class DsRewriteTest {
   static int seen, changed, bad, broken, round;
   static Method transform;
   static Object rewriter;
   static final ClassFile CF = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(ClassLoader.getSystemClassLoader())));

   static void one(String name, byte[] bytes) throws Exception {
      if (!name.startsWith("zombie/") && !name.startsWith("astar/") && !name.startsWith("se/krka/") && !name.startsWith("fmod/") && !name.startsWith("pzopt/")) {
         return;
      }
      seen++;
      byte[] out = (byte[])transform.invoke(rewriter, ClassLoader.getSystemClassLoader(), name, null, null, bytes);
      if (out == null) {
         return;
      }
      changed++;
      if (!pzopt.Rounds.FULL && Math.floorMod(name.hashCode() + round, 3) != 0) {
         return; // rewritten, but verified in a third of the sets; a release verifies every one
      }
      var errors = CF.verify(out);
      if (!errors.isEmpty()) {
         if (!CF.verify(bytes).isEmpty()) { // the class as it came does not pass this verifier either
            broken++;
            return;
         }
         if (bad++ < 10) {
            System.out.println("DsRewriteTest " + name + ": " + errors.get(0));
         }
      }
   }

   /** dsRewriteMap: each named place of a class gets its own drop-in, the others keep the HashMap. */
   @SuppressWarnings("unchecked")
   static void maps(Class<?> c, Constructor<?> k) throws Exception {
      String name = "zombie/Lua/LuaManager";
      byte[] bytes;
      try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
         bytes = in.readAllBytes();
      }
      Field types = c.getDeclaredField("types"), sites = c.getDeclaredField("sites"), counts = c.getDeclaredField("counts");
      Method map = c.getDeclaredMethod("map", String.class, String[].class);
      types.setAccessible(true);
      sites.setAccessible(true);
      counts.setAccessible(true);
      map.setAccessible(true);
      Object r = k.newInstance();
      ((Map<String, String>)types.get(r)).put("java/util/HashMap", "pzopt/ds/FlatHashMap");
      byte[] whole = (byte[])transform.invoke(r, ClassLoader.getSystemClassLoader(), name, null, null, bytes);
      java.util.LinkedHashSet<String> places = new java.util.LinkedHashSet<>();
      for (String s : (java.util.List<String>)sites.get(r)) {
         String[] f = s.split("\t");
         if (f[1].equals("rewritten")) {
            places.add(f[3]);
         }
      }
      java.util.Iterator<String> it = places.iterator();
      if (whole == null || places.size() < 3) {
         throw new AssertionError("LuaManager makes " + places.size() + " HashMaps, the test needs three");
      }
      String a = it.next(), b = it.next();
      r = k.newInstance();
      map.invoke(r, "java/util/HashMap pzopt/ds/FlatHashMap", new String[] {a});
      map.invoke(r, "java/util/HashMap pzopt/ds/FilterHashMap", new String[] {b, "zombie/not/There:1"});
      byte[] out = (byte[])transform.invoke(r, ClassLoader.getSystemClassLoader(), name, null, null, bytes);
      Map<String, Integer> made = new java.util.TreeMap<>();
      for (var m : ClassFile.of().parse(out).methods()) {
         m.code().ifPresent(x -> x.forEach(e -> {
            if (e instanceof java.lang.classfile.instruction.NewObjectInstruction n) {
               made.merge(n.className().asInternalName(), 1, Integer::sum);
            }
         }));
      }
      System.out.println("DsRewriteTest map: " + made.getOrDefault("pzopt/ds/FlatHashMap", 0) + " flat, " + made.getOrDefault("pzopt/ds/FilterHashMap", 0) + " filter, "
         + made.getOrDefault("java/util/HashMap", 0) + " stock, " + counts.get(r));
      if (made.getOrDefault("pzopt/ds/FlatHashMap", 0) < 1 || made.getOrDefault("pzopt/ds/FilterHashMap", 0) < 1 || made.getOrDefault("java/util/HashMap", 0) < 1 || !CF.verify(out).isEmpty()) {
         throw new AssertionError("dsRewriteMap: " + made + " " + CF.verify(out));
      }
   }

   @SuppressWarnings("unchecked")
   public static void main(String[] args) throws Exception {
      Class<?> c;
      try {
         c = Class.forName("pzoptagent.Rewrite");
      } catch (ClassNotFoundException e) {
         System.out.println("DsRewriteTest skipped: no agent in this build");
         return;
      }
      Constructor<?> k = c.getDeclaredConstructor();
      k.setAccessible(true);
      Field types = c.getDeclaredField("types"), all = c.getDeclaredField("TYPES"), scan = c.getDeclaredField("scan"), counts = c.getDeclaredField("counts");
      for (Field f : new Field[] {types, all, scan, counts}) {
         f.setAccessible(true);
      }
      transform = c.getDeclaredMethod("transform", ClassLoader.class, String.class, Class.class, java.security.ProtectionDomain.class, byte[].class);
      transform.setAccessible(true);
      Path jar = null;
      for (String p : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
         if (p.endsWith("projectzomboid.jar")) jar = Path.of(p);
      }
      Path overrides = Path.of(System.getProperty("pzopt.repo"), "build/classes/pzopt");
      String[][] sets = {{"stack", "vector", "linkedlist", "hashtable", "clq", "cld", "chm", "hashmap", "hashset", "arraylist", "scan"},
         {"stack:trace", "vector:trace", "hashmap:indexed", "arraylist:indexed"}, {"arraylist:gap", "hashmap:trace"},
         {"hashmap:filter"}, {"hashmap:stored"}, {"hashmap:stockfilter"}, {"hashmap:ref", "hashset:walk"}, {"hashmap:refshared"}, {"hashmap:reftyped"}, {"hashmap:refobj"}};
      for (var e : ((Map<String, String>)all.get(null)).entrySet()) { // a missing constructor would only show as NoSuchMethodError in the game
         String[] p = e.getValue().split(" ");
         Class<?> stock = Class.forName(p[0].replace('/', '.')), ours = Class.forName(p[1].replace('/', '.'));
         if (!stock.isAssignableFrom(ours)) {
            throw new AssertionError(ours + " is not a " + stock);
         }
         for (Constructor<?> x : stock.getConstructors()) {
            ours.getConstructor(x.getParameterTypes());
         }
      }
      maps(c, k);
      Map<String, byte[]> game = new LinkedHashMap<>(); // the jar once, not once a set
      try (JarFile j = new JarFile(jar.toFile(), false)) {
         for (Enumeration<JarEntry> e = j.entries(); e.hasMoreElements();) {
            JarEntry x = e.nextElement();
            if (x.getName().endsWith(".class")) {
               try (InputStream in = j.getInputStream(x)) {
                  game.put(x.getName().substring(0, x.getName().length() - 6), in.readAllBytes());
               }
            }
         }
      }
      for (String[] set : sets) {
         round++;
         rewriter = k.newInstance();
         seen = changed = broken = 0;
         for (String t : set) {
            if (t.equals("scan")) {
               scan.setBoolean(rewriter, true);
            } else {
               String[] p = ((Map<String, String>)all.get(null)).get(t).split(" ");
               Class.forName(p[1].replace('/', '.'));
               ((Map<String, String>)types.get(rewriter)).put(p[0], p[1]);
            }
         }
         for (Map.Entry<String, byte[]> x : game.entrySet()) {
            one(x.getKey(), x.getValue());
         }
         int jarClasses = seen;
         try (Stream<Path> w = Files.walk(overrides)) {
            for (Path p : (Iterable<Path>)w.filter(q -> q.toString().endsWith(".class"))::iterator) {
               String n = overrides.relativize(p).toString().replace('\\', '/');
               n = n.startsWith("overrides/") ? n.substring(10) : "pzopt/" + n;
               one(n.substring(0, n.length() - 6), Files.readAllBytes(p));
            }
         }
         Map<String, Integer> n = (Map<String, Integer>)counts.get(rewriter);
         int errors = n.entrySet().stream().filter(e -> e.getKey().startsWith("errors")).mapToInt(Map.Entry::getValue).sum();
         bad += errors;
         System.out.println("DsRewriteTest " + String.join(",", set) + ": " + jarClasses + " jar classes + " + (seen - jarClasses) + " of ours, " + changed + " changed, "
            + broken + " not verifiable before either, errors " + errors + ", " + n);
         if (changed == 0) {
            throw new AssertionError("nothing was rewritten");
         }
      }
      if (bad != 0) {
         throw new AssertionError(bad + " classes do not verify");
      }
      System.out.println("DsRewriteTest OK");
   }
}
