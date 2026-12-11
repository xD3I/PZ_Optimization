package pzopt;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Set;

/**
 * The menu Lua's own files in Zomboid/Lua (the saved presets, the Restart & Continue marker, the rigs' marks). Up to
 * 42.23.0-RC3 the Lua opened them with getFileReader / getFileWriter; RC4 keeps those two for mods (LuaManager.legacyModStorage
 * throws for the game's own Lua, which ours counts as) and gives the game's Lua GameFile, a fixed list of its own files.
 *
 * Any mod's Lua reaches getPerformance() too, so a name is only ever one of the list below: no path can be passed.
 */
public final class LuaFiles {
   static final Set<String> READ = Set.of("pzopt-presets.ini", "pzopt-continue.txt", "pzopt-menu-restart.txt", "pzopt-harness.txt", "pzopt-bench-pad-done.txt");
   static final Set<String> WRITE = Set.of("pzopt-presets.ini", "pzopt-continue.txt", "pzopt-menu-restart.txt");

   private LuaFiles() {
   }

   /** The file's text ("" when it is empty), or null: no such file, not one of ours, unreadable. */
   public static String read(String name) {
      return name == null || !READ.contains(name) ? null : read(dir(), name);
   }

   /** Replaces the file's text; false when it could not (or the name is not one of ours). */
   public static boolean write(String name, String text) {
      return name != null && text != null && WRITE.contains(name) && write(dir(), name, text);
   }

   private static File dir() {
      return new File(zombie.Lua.LuaManager.getLuaCacheDir());
   }

   static String read(File dir, String name) {
      File f = new File(dir, name);
      if (!f.isFile()) {
         return null;
      }

      try {
         // not Files.readString: it throws on a byte that is not UTF-8 (a file edited by hand)
         return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
      } catch (IOException e) {
         Log.warn(f + ": " + e);
         return null;
      }
   }

   static boolean write(File dir, String name, String text) {
      File f = new File(dir, name);

      try {
         Files.writeString(f.toPath(), text, StandardCharsets.UTF_8);
         return true;
      } catch (IOException e) {
         Log.warn(f + ": " + e);
         return false;
      }
   }
}
