package pzopt;

import java.util.List;

/** The hosted server gets this launch's agent as an absolute path, unless the environment passes it on (macOS). */
public final class CoopAgentTest {
   /** Stands in for deadworks.vehicles.Launcher: the two methods CoopAgent asks. */
   public static final class ModLauncher {
      public static boolean configured(String server) {
         return server.equals("withmod");
      }

      public static String agentOption() {
         return "-javaagent:/m/ZombieBuddy.jar=frontend=swing";
      }
   }

   public static void main(String[] args) throws Exception {
      String dir = System.getProperty("os.name", "").startsWith("Win") ? "C:\\Games\\ProjectZomboid" : "/games/ProjectZomboid";
      String rel = CoopAgent.agentArgument(List.of("-Xmx4g", "-javaagent:pzopt/agent/pzopt-agent.jar", "-Dzomboid.steam=1"), null, dir);
      Check.check(rel != null && rel.startsWith("-javaagent:") && rel.endsWith("pzopt-agent.jar")
            && java.nio.file.Path.of(rel.substring(11)).isAbsolute(), "relative agent made absolute: " + rel);
      String abs = CoopAgent.agentArgument(List.of("-javaagent:/opt/pz/pzopt/agent/pzopt-agent.jar=x"), null, dir);
      Check.check(abs != null && abs.endsWith("pzopt-agent.jar=x"), "agent options kept: " + abs);
      Check.check(CoopAgent.agentArgument(List.of("-javaagent:ZombieBuddy.jar"), null, dir) == null, "another agent is not passed on");
      Check.check(CoopAgent.agentArgument(List.of("-Xmx4g"), null, dir) == null, "no agent, stock server");
      Check.check(CoopAgent.agentArgument(List.of("-javaagent:/a/pzopt/agent/pzopt-agent.jar"),
            "-javaagent:'/a/pzopt/agent/pzopt-agent.jar'", dir) == null, "JAVA_TOOL_OPTIONS already reaches the server");
      // a mod that replaces the server start (DeadWorks Vehicle Framework)
      ClassLoader cl = CoopAgentTest.class.getClassLoader();
      String mod = CoopAgent.modAgent(ModLauncher.class.getName(), cl, "withmod");
      Check.check(ModLauncher.agentOption().equals(mod), "the mod's own argument: " + mod);
      Check.check(CoopAgent.modAgent(ModLauncher.class.getName(), cl, "other") == null, "a server without the mod is the game's to start");
      Check.check(CoopAgent.modAgent("no.such.Launcher", cl, "withmod") == null, "mod not loaded");
      List<String> command = new java.util.ArrayList<>(List.of("java", "-Xms1024m"));
      CoopAgent.addAgents(command, "-javaagent:ours", mod);
      Check.check(command.equals(List.of("java", "-javaagent:ours", mod, "-Xms1024m")), "ours before the mod's: " + command);
      System.out.println("CoopAgentTest ok");
   }
}
