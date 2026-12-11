package pzopt;

import static pzopt.Check.check;

import java.io.File;
import java.nio.file.Files;

/** The menu Lua's own files (42.23.0-RC4): what is written reads back, and no name outside the list reaches the disk. */
public class LuaFilesTest {
   public static void main(String[] args) throws Exception {
      File dir = Files.createTempDirectory("pzopt-luafiles").toFile();
      check(LuaFiles.read(dir, "pzopt-presets.ini") == null, "a missing file is null");
      String text = "[café]\nenabled=false\n[two]\n";
      check(LuaFiles.write(dir, "pzopt-presets.ini", text), "written");
      check(text.equals(LuaFiles.read(dir, "pzopt-presets.ini")), "reads back");
      check(LuaFiles.write(dir, "pzopt-presets.ini", "") && "".equals(LuaFiles.read(dir, "pzopt-presets.ini")), "emptied");
      Files.write(new File(dir, "bad.txt").toPath(), new byte[] {'a', (byte)0xff, 'b'});
      check(LuaFiles.read(dir, "bad.txt").length() == 3, "a byte that is not UTF-8 does not throw");
      check(!LuaFiles.write(new File(dir, "missing"), "x.txt", "x"), "a folder that is not there is refused, not thrown");
      for (String name : new String[] {null, "", "keysB42.ini", "../options.ini", "pzopt-presets.ini/..", "/etc/passwd", "PZOPT-PRESETS.INI"}) {
         check(LuaFiles.read(name) == null, "not ours to read: " + name);
         check(!LuaFiles.write(name, "x"), "not ours to write: " + name);
      }
      check(!LuaFiles.write("pzopt-harness.txt", "x") && !LuaFiles.write("pzopt-presets.ini", null), "read-only name, no text");
      for (File f : dir.listFiles()) {
         f.delete();
      }
      dir.delete();
      System.out.println("LuaFilesTest ok");
   }
}
