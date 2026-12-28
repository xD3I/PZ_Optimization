package me.zed_0xff.zombie_buddy;

import java.util.*;

/** In place of ZombieBuddy's: the patches are in the classes, so a package only hands its classes to Lua (the list pzni.build.Bake wrote). */
public final class PatchEngine {
   private PatchEngine() { }

   public static void applyPatches(String pkg, ClassLoader l) {
      int n = 0;
      for (String s : pzni.Lists.exposed()) {
         String[] p = s.split(" ");
         if (!p[1].startsWith(pkg + ".") || p[1].indexOf('.', pkg.length() + 1) >= 0) continue;
         try {
            Class<?> c = Class.forName(p[1]);
            if (p[0].equals("class")) Exposer.exposeClass(c); else Exposer.addClassWithGlobalLuaMethod(c);
            n++;
         } catch (Throwable e) { Logger.error("native image: " + p[1] + ": " + e); }
      }
      Logger.info("native image: the patches of " + pkg + " are built in, " + n + " classes for Lua");
   }

   public static List<Class<?>> collectPatches(String pkg, ClassLoader l) { return new ArrayList<>(); }
}
