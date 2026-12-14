package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** worldExitClean and devLeakCensus: every watched field exists in this build, and a world exit empties what it should. */
public class LongSessionTest {
   public static void main(String[] args) throws Exception {
      for (String name : LeakCensus.WATCH) {
         check(name);
      }
      Check.check(!bad, "the watch list above");
      HashMap<String, Object> pools = new HashMap<>();
      pools.put("a", new ArrayList<>(List.of(1, 2, 3)));
      pools.put("b", new ArrayList<>(List.of(4)));
      Check.check(LeakCensus.sizeOf(pools) == 4L, "a map of lists counts their elements");
      Check.check(LeakCensus.sizeOf(new Object[] {null, "x", null}) == 1L, "an array counts its non-null entries");
      Check.check(LeakCensus.sizeOf(null) == 0L && LeakCensus.sizeOf(7) == 7L, "null and a number");
      Map<String, Long> m = LeakCensus.parse("t=12 epoch_ms=5 heap_used_mb=900 pzopt.X=3 unresolved:pzopt.Y\n");
      Check.check(m.size() == 4 && m.get("pzopt.X") == 3L, "line: " + m);

      // WorldExit: the maps filled as a world would leave them
      HashMap<Object, Object> infos = get(ChunkAo.class, "INFOS");
      ArrayList<Object> pending = get(ChunkAo.class, "PENDING"), staged = get(ChunkAo.class, "STAGED");
      HashMap<Object, Object> columns = get(ChunkAo.class, "COLUMNS");
      IdentityHashMap<Object, Object> capped = get(BakeMips.class, "capped"), nodes = get(AnimParallel.class, "nodeSafe");
      infos.put(1, null);
      pending.add(null);
      staged.add(null);
      columns.put(1L, new byte[64]);
      capped.put(new Object(), 3);
      nodes.put(new Object(), true);
      Field gen = ChunkAo.class.getDeclaredField("generation");
      gen.setAccessible(true);
      int g = gen.getInt(null);
      ChunkAo.worldExit();
      BakeMips.worldExit();
      AnimParallel.worldExit();
      Check.check(infos.isEmpty() && pending.isEmpty() && staged.isEmpty() && columns.isEmpty(), "chunk ao emptied");
      Check.check(gen.getInt(null) == g + 1, "the render thread is told to drop its textures");
      Check.check(capped.isEmpty() && nodes.isEmpty(), "bake mips and animator emptied");
      System.out.println("LongSessionTest OK");
   }

   @SuppressWarnings("unchecked")
   private static <T> T get(Class<?> c, String f) throws Exception {
      Field field = c.getDeclaredField(f);
      field.setAccessible(true);
      return (T)field.get(null);
   }

   /** Resolves the path by the declared types, without initialising a class. */
   private static void check(String name) throws Exception {
      String[] parts = name.split("\\.");
      Class<?> c = null;
      int n = parts.length - 1;
      for (; n > 0 && c == null; n--) {
         try {
            c = Class.forName(String.join(".", java.util.Arrays.copyOf(parts, n)), false, LongSessionTest.class.getClassLoader());
            break;
         } catch (ClassNotFoundException | NoClassDefFoundError e) {
            // a shorter name
         }
      }
      if (c == null) {
         System.err.println("watch: no class for " + name);
         bad = true;
      }
      for (int i = n; c != null && i < parts.length; i++) {
         Field f = null;
         for (Class<?> k = c; k != null && f == null; k = k.getSuperclass()) {
            try {
               f = k.getDeclaredField(parts[i]);
            } catch (NoSuchFieldException e) {
               // the superclass
            }
         }
         if (f == null || i == n && !Modifier.isStatic(f.getModifiers())) {
            System.err.println("watch: " + name + ": no field " + parts[i] + " in " + c.getName());
            bad = true;
            return;
         }
         c = f.getType();
      }
   }

   static boolean bad;
}
