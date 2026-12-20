package pzopt;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The Java agent's agent.log goes to the launch's -cachedir= folder, not to the default Zomboid folder (issues 136, 142, 150). */
public class AgentLogDirTest {
   public static void main(String[] args) throws Exception {
      if (args.length > 0) {
         return; // the process started below: premain has written its lines
      }
      Path agent = Path.of(System.getProperty("pzopt.repo"), "build/classes/pzopt/agent/pzopt-agent.jar");
      if (!Files.isRegularFile(agent)) {
         System.out.println("AgentLogDirTest skipped: no agent in this build");
         return;
      }
      Path tmp = Files.createTempDirectory("pzopt-agentlog");
      Path home = Files.createDirectories(tmp.resolve("home"));
      Path custom = tmp.resolve("My Games").resolve("Zomboid");
      start(agent, home, "-debug", "-cachedir=" + custom);
      Check.check(Files.isRegularFile(custom.resolve("pzopt/agent.log")), "agent.log in the -cachedir= folder");
      Check.check(!Files.exists(home.resolve("Zomboid")), "nothing in the default folder");
      start(agent, home, "-debug");
      Check.check(Files.isRegularFile(home.resolve("Zomboid/pzopt/agent.log")), "without it: the default folder");
      try (var s = Files.walk(tmp)) {
         s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
      System.out.println("AgentLogDirTest OK");
   }

   private static void start(Path agent, Path home, String... game) throws Exception {
      List<String> cmd = new java.util.ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-javaagent:" + agent,
            "-Duser.home=" + home, "-cp", System.getProperty("java.class.path"), "pzopt.AgentLogDirTest"));
      cmd.addAll(List.of(game));
      Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.to(new File(home.getParent().toFile(), "out.txt"))).start();
      Check.check(p.waitFor() == 0, "the agent's process ends well");
   }
}
