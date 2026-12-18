package pzopt;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The menu's conditions setting (branches, 2026-12-18) as the Java agent reads it at premain (src/agent/pzoptagent/Settings.java):
 * each case is a process of its own with the agent, its own options file and working directory (pzopt.properties), and reads the
 * mode and ideas the agent applied. The order is Config's: -D and pzopt.properties pin, then enabled and catZombiesEnabled stop the
 * forms, then the options file; enabled=false stops a pin too; -Dpzopt.branch (the dev modes) wins over the setting.
 */
public final class BranchSettingTest {
   /** pzoptagent.Settings.CHECKED, read from its source (the agent's classes are not on the tests' class path). */
   private static String checkedIds() throws Exception {
      String src = Files.readString(Path.of(System.getProperty("pzopt.repo"), "src/agent/pzoptagent/Settings.java"));
      int at = src.indexOf("static final String CHECKED =");
      StringBuilder b = new StringBuilder();
      java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([0-9,]*)\"").matcher(src.substring(at, src.indexOf(';', at)));
      while (m.find()) {
         b.append(m.group(1));
      }
      return b.toString();
   }

   public static void main(String[] args) throws Exception {
      if (args.length > 0) {
         System.out.println("@@" + System.getProperty("pzopt.branch.mode", "") + "\t" + System.getProperty("pzopt.branch.ids", ""));
         return;
      }
      Set<Integer> checked = ids(checkedIds());
      Check.check(checked.size() == 120, "120 checked ideas, not " + checked.size());
      String[] solo = run("branches=checked", null);
      Check.check(solo[0].equals("solo"), "options file branches=checked: solo forms, not '" + solo[0] + "'");
      Check.check(ids(solo[1]).equals(checked), "the forms are the checked ideas: missing " + minus(checked, ids(solo[1])) + ", extra " + minus(ids(solo[1]), checked));
      Check.check(run("", null)[0].equals("solo"), "no setting: the default, the checked forms");
      Check.check(run("branches=off", null)[0].isEmpty(), "branches=off: no forms");
      Check.check(run("branches=checked\nenabled=false", null)[0].isEmpty(), "enabled=false: no forms");
      Check.check(run("branches=checked\ncatZombiesEnabled=false", null)[0].isEmpty(), "catZombiesEnabled=false: no forms");
      Check.check(run("catZombiesEnabled=false", "branches=checked")[0].equals("solo"), "pzopt.properties pins it past the category switch");
      Check.check(run("enabled=false", "branches=checked")[0].isEmpty(), "enabled=false stops a pin too");
      Check.check(run("branches=checked\ncatZombiesEnabled=false", null, "-Dpzopt.branches=checked")[0].equals("solo"), "-D pins it");
      Check.check(run("branches=checked", "branches=off")[0].isEmpty(), "pzopt.properties wins over the options file");
      String[] dev = run("branches=checked", null, "-Dpzopt.branch=count:5,24");
      Check.check(dev[0].equals("count") && ids(dev[1]).equals(Set.of(5, 24)), "-Dpzopt.branch wins: " + dev[0] + " " + dev[1]);
      System.out.println("BranchSettingTest OK: options file, pins, both switches and -Dpzopt.branch; " + checked.size() + " checked ideas applied as solo forms");
   }

   private static Set<Integer> ids(String s) {
      Set<Integer> out = new TreeSet<>();
      for (String x : s.split(",")) {
         if (!x.isBlank()) {
            out.add(Integer.parseInt(x.trim()));
         }
      }
      return out;
   }

   private static Set<Integer> minus(Set<Integer> a, Set<Integer> b) {
      Set<Integer> out = new TreeSet<>(a);
      out.removeAll(b);
      return out;
   }

   /** One process with the agent: its options file, its working directory's pzopt.properties (null: none) and extra JVM flags. */
   private static String[] run(String options, String installProps, String... flags) throws Exception {
      Path dir = Files.createTempDirectory("pzopt-branch-setting");
      Path opts = dir.resolve("options.ini");
      Files.writeString(opts, options + "\n");
      if (installProps != null) {
         Files.writeString(dir.resolve("pzopt.properties"), installProps + "\n");
      }
      List<String> cmd = new ArrayList<>(List.of(System.getProperty("java.home") + "/bin/java",
         "-javaagent:" + System.getProperty("pzopt.repo") + "/build/classes/pzopt/agent/pzopt-agent.jar", "-Dpzopt.userOptionsFile=" + opts));
      cmd.addAll(List.of(flags));
      cmd.addAll(List.of("-cp", System.getProperty("java.class.path"), "pzopt.BranchSettingTest", "child"));
      Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
      String[] out = null;
      StringBuilder all = new StringBuilder();
      try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
         for (String l; (l = r.readLine()) != null;) {
            all.append(l).append('\n');
            if (l.startsWith("@@")) {
               out = l.substring(2).split("\t", -1);
            }
         }
      }
      int code = p.waitFor();
      Check.check(code == 0 && out != null, "the process (" + options.replace('\n', ' ') + ") ends with " + code + ":\n" + all);
      return out;
   }
}
