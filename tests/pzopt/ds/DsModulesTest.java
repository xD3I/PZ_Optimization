package pzopt.ds;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;
import zombie.scripting.ScriptManager;
import zombie.scripting.objects.ScriptModule;

/** dsModules: ScriptManager.getModule's one-lookup body against the stock one, two managers asked the same questions in the same order. */
public class DsModulesTest {
   static sun.misc.Unsafe u;

   static void set(Object o, String field, Object value) throws Exception {
      u.putObject(o, u.objectFieldOffset(o.getClass().getDeclaredField(field)), value);
   }

   @SuppressWarnings("unchecked")
   static HashMap<String, Object> map(Object o, String field) throws Exception {
      Field f = o.getClass().getDeclaredField(field);
      f.setAccessible(true);
      return (HashMap<String, Object>)f.get(o);
   }

   static ScriptManager manager() throws Exception {
      ScriptManager m = (ScriptManager)u.allocateInstance(ScriptManager.class);
      for (String f : new String[] {"moduleMap", "moduleAliases", "cachedModules"}) {
         set(m, f, new HashMap<>());
      }
      set(m, "moduleList", new ArrayList<>());
      return m;
   }

   public static void main(String[] args) throws Exception {
      Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      uf.setAccessible(true);
      u = (sun.misc.Unsafe)uf.get(null);
      Method ours = ScriptManager.class.getDeclaredMethod("pzoptGetModule", String.class, boolean.class);
      Method stock = ScriptManager.class.getDeclaredMethod("pzoptGetModuleStock", String.class, boolean.class);
      ours.setAccessible(true);
      stock.setAccessible(true);
      String[] parts = {"Base", "Axe", "Mod", "Off", "Alias", "Gone", "Other", "", " Base ", "base", "Mod.Axe", "a.b.c"};
      Random r = new Random(5);
      int asked = 0, nulls = 0, thrown = 0;
      for (int round = 0; round < 2000; round++) {
         ScriptManager a = manager(), b = manager();
         for (String name : new String[] {"Base", "Mod", "Off", "Other"}) {
            if (r.nextInt(5) != 0) {
               ScriptModule m = (ScriptModule)u.allocateInstance(ScriptModule.class);
               m.disabled = name.equals("Off") || r.nextInt(8) == 0;
               map(a, "moduleMap").put(name, m);
               map(b, "moduleMap").put(name, m);
            }
         }
         if (round % 2 == 1) { // the game never fills the aliases; a mod could
            map(a, "moduleAliases").put("Alias", "Mod");
            map(b, "moduleAliases").put("Alias", "Mod");
         }
         for (int i = 0; i < 60; i++) {
            String name = parts[r.nextInt(parts.length)] + (r.nextBoolean() ? "." + parts[r.nextInt(parts.length)] : "");
            boolean d = r.nextInt(4) != 0;
            Object x = ask(stock, a, name, d), y = ask(ours, b, name, d);
            asked++;
            if (x == null) nulls++;
            if (x instanceof Class) thrown++;
            if (x != y || !map(a, "cachedModules").equals(map(b, "cachedModules"))) {
               throw new AssertionError("'" + name + "' " + d + ": " + x + " / " + y);
            }
         }
      }
      System.out.println("DsModulesTest OK: " + asked + " questions, " + nulls + " answered null, " + thrown + " threw in both");
   }

   static Object ask(Method m, ScriptManager s, String name, boolean d) throws Exception {
      try {
         return m.invoke(s, name, d);
      } catch (InvocationTargetException e) {
         return e.getCause().getClass();
      }
   }
}
