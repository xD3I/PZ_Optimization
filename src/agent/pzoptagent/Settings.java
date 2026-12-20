package pzoptagent;

import java.io.File;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * The PZ OPTIMIZATION screen's conditions setting ({@code branches}, 2026-12-18) as the agent sees it at premain. The forms go into
 * the classes as they load, long before pzopt.Config and pzopt.UserOptions exist, and those classes must not load this early (Config
 * reads game classes). So this reads the same three places in the same order, with copies of their rules and nothing of the game:
 * <ol>
 * <li>{@code -Dpzopt.<key>}, then the install dir's {@code pzopt.properties} (the working directory, as Config.load): a pin, which
 * wins over every switch (harness runs set their keys there);</li>
 * <li>the switches: {@code enabled} (Optimizations, the Stock game preset) and the category's {@code catZombiesEnabled}, each on unless
 * it reads false (Boolean.parseBoolean, as Config.bool); off, no form is applied;</li>
 * <li>the player's options file: {@code -Dpzopt.userOptionsFile}, else {@code <Zomboid>/pzopt/options.ini}, the folder found as
 * UserOptions.zomboidDir does (the launch's last {@code -cachedir=}, else deployment.user.cachedir (not on Windows) or user.home, plus
 * /Zomboid).</li>
 * </ol>
 * {@code enabled=false} also stops a pinned value, as Overrides.enabled() does for every key. Not seen here: the built-in benchmark's
 * pins (BenchPlan.configPins: its stock pass sets enabled=false) and the mod compatibility scan (it switches only boolean keys).
 */
final class Settings {
   /** The category whose switch also stops the forms (pzopt_optimizations_layout.lua: Zombies and hordes). */
   static final String CATEGORY = "catZombiesEnabled";
   /**
    * branches=checked: the 120 condition ideas that ran in check mode without a difference (merge-all, conditions build b8b:
    * /tmp/claude-1000/merge/ids.sh BR = every idea of the build but B142 (not exact), 14 unchecked batch-9 ideas, B40 / B44 and the 45
    * switch-only ideas never run in check mode).
    */
   static final String CHECKED = "5,24,28,48,69,70,72,81,84,87,89,91,94,98,99,102,103,108,113,115,120,122,125,128,129,130,131,132,137,143,"
      + "146,152,156,165,185,195,201,208,210,212,214,218,220,221,223,227,232,236,247,248,270,273,278,279,281,284,285,302,305,311,335,"
      + "343,352,356,359,367,392,394,395,396,398,399,403,404,409,417,419,422,427,432,433,442,444,446,448,451,454,455,456,458,465,467,"
      + "473,477,479,481,482,483,485,487,497,499,509,510,522,527,535,538,545,548,556,562,569,570,584,590,599,619,623,651";

   private final Properties install;
   private final Properties user;

   Settings(Properties install, Properties user) {
      this.install = install;
      this.user = user;
   }

   static Settings load() {
      return new Settings(read(new File("pzopt.properties")), read(userOptionsFile()));
   }

   /** The -Dpzopt.branch spec the setting stands for ("solo:<ids>"), or null: no form. */
   String branchSpec() {
      if (!on("enabled")) {
         return null;
      }
      String v = pinned("branches");
      if (v == null) {
         if (!on(CATEGORY)) {
            return null;
         }
         v = user.getProperty("branches", "checked");
      }
      return spec(v);
   }

   /** The value before the switches, for the agent.log line. */
   String pinnedOrUser(String key) {
      String v = pinned(key);
      return v != null ? v.trim() : user.getProperty(key, "").trim();
   }

   /** Where the value came from, for the agent.log line. */
   String source(String key) {
      return System.getProperty("pzopt." + key) != null ? "-Dpzopt." + key : install.getProperty(key) != null ? "pzopt.properties"
         : user.getProperty(key) != null ? "options file" : "default";
   }

   static String spec(String v) {
      String s = v == null ? "" : v.trim();
      if (s.isEmpty() || s.equalsIgnoreCase("off") || s.equalsIgnoreCase("none") || s.equalsIgnoreCase("false")) {
         return null;
      }
      if (s.equalsIgnoreCase("checked")) {
         return "solo:" + CHECKED;
      }
      Agent.log("branches=" + s + " is not a value of the setting (off, checked); no condition forms");
      return null;
   }

   /** -Dpzopt.<key>, then pzopt.properties (Config.raw's pin), or null. */
   String pinned(String key) {
      String v = System.getProperty("pzopt." + key);
      return v != null ? v : install.getProperty(key);
   }

   /** A switch whose default is on, through the pin and the options file (Config.bool for enabled and the category masters). */
   boolean on(String key) {
      String v = pinned(key);
      if (v == null) {
         v = user.getProperty(key);
      }
      return v == null || Boolean.parseBoolean(v.trim());
   }

   static Properties read(File f) {
      Properties p = new Properties();
      if (f != null && f.isFile()) {
         try (InputStream in = Files.newInputStream(f.toPath())) {
            p.load(in);
         } catch (Exception e) {
            Agent.log("could not read " + f.getAbsolutePath() + ": " + e);
         }
      }
      return p;
   }

   /** UserOptions.file(). */
   static File userOptionsFile() {
      String override = System.getProperty("pzopt.userOptionsFile");
      if (override != null && !override.isEmpty()) {
         return new File(override);
      }
      return new File(zomboidDir(), "pzopt" + File.separator + "options.ini");
   }

   private static File zomboidDir;

   /**
    * UserOptions.zomboidDir(): ZomboidFileSystem.getCacheDir()'s rule without the game. Read once; Agent.log asks for it on
    * every line, also for the line launchArguments logs when it fails, so the default folder stands while it is being found.
    */
   static synchronized File zomboidDir() {
      if (zomboidDir == null) {
         zomboidDir = defaultZomboidDir();
         String arg = cacheDirArg(launchArguments());
         if (arg != null) {
            zomboidDir = new File(arg.replace("/", File.separator)).getAbsoluteFile();
         }
      }
      return zomboidDir;
   }

   private static File defaultZomboidDir() {
      String root = System.getProperty("deployment.user.cachedir");
      if (root == null || System.getProperty("os.name", "").startsWith("Win")) {
         root = System.getProperty("user.home");
      }
      return new File(root + File.separator + "Zomboid");
   }

   /** UserOptions.cacheDirArg: the last -cachedir= wins. */
   static String cacheDirArg(List<String> args) {
      String dir = null;
      for (String a : args) {
         if (a != null && a.startsWith("-cachedir=")) {
            dir = a.replace("-cachedir=", "").trim();
         }
      }
      return dir;
   }

   /** UserOptions.launchArguments. */
   static List<String> launchArguments() {
      try {
         if (System.getProperty("os.name", "").startsWith("Win")) {
            return splitWindowsCommandLine(windowsCommandLine());
         }
         String[] a = ProcessHandle.current().info().arguments().orElse(null);
         if (a != null) {
            return List.of(a);
         }
      } catch (Throwable t) {
         Agent.log("could not read the launch arguments for -cachedir=: " + t);
      }
      String cmd = System.getProperty("sun.java.command");
      return cmd != null ? List.of(cmd.split(" ")) : List.of();
   }

   private static String windowsCommandLine() throws Throwable {
      Linker linker = Linker.nativeLinker();
      SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32.dll", Arena.global());
      MethodHandle get = linker.downcallHandle(kernel32.find("GetCommandLineW").orElseThrow(), FunctionDescriptor.of(ValueLayout.ADDRESS));
      MemorySegment p = (MemorySegment)get.invokeExact();
      return p.reinterpret(Integer.MAX_VALUE).getString(0, StandardCharsets.UTF_16LE);
   }

   /** UserOptions.splitWindowsCommandLine: the C runtime's rules. */
   static List<String> splitWindowsCommandLine(String line) {
      List<String> out = new ArrayList<>();
      int i = 0;
      int n = line.length();
      StringBuilder prog = new StringBuilder();
      if (i < n && line.charAt(i) == '"') {
         for (i++; i < n && line.charAt(i) != '"'; i++) {
            prog.append(line.charAt(i));
         }
         i++;
      } else {
         for (; i < n && line.charAt(i) != ' ' && line.charAt(i) != '\t'; i++) {
            prog.append(line.charAt(i));
         }
      }
      out.add(prog.toString());
      while (true) {
         while (i < n && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
         }
         if (i >= n) {
            return out;
         }
         StringBuilder arg = new StringBuilder();
         boolean quoted = false;
         for (; i < n; i++) {
            char c = line.charAt(i);
            if (c == '\\') {
               int b = 0;
               while (i < n && line.charAt(i) == '\\') {
                  b++;
                  i++;
               }
               if (i < n && line.charAt(i) == '"') {
                  arg.append("\\".repeat(b / 2));
                  if (b % 2 == 1) {
                     arg.append('"');
                     continue;
                  }
               } else {
                  arg.append("\\".repeat(b));
               }
               i--;
               continue;
            }
            if (c == '"') {
               if (quoted && i + 1 < n && line.charAt(i + 1) == '"') {
                  arg.append('"');
                  i++;
               } else {
                  quoted = !quoted;
               }
               continue;
            }
            if (!quoted && (c == ' ' || c == '\t')) {
               break;
            }
            arg.append(c);
         }
         out.add(arg.toString());
      }
   }
}
