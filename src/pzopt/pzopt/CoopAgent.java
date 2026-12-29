package pzopt;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.List;

/**
 * The hosted server (main menu > Host) runs PZ Optimization like the client again (2026-11-11, Discord report
 * "Error when I want click to start in host game": "File doesn't exist on the client: media/lua/shared/pzopt/
 * pzopt_keybinding.lua").
 *
 * <p>{@code CoopMaster.launchServer} starts the server as a second JVM ({@code jre64/bin/java}, the client's class path,
 * its own short list of options). Before Build 42.22 that class path loaded our classes from the game folder, so the
 * server ran them too. Since the jar is signed they load only through the Java agent, which the server command never
 * names: the server ran stock. Our {@code NetChecksum} leaves the pzopt Lua files out of the multiplayer Lua checksum
 * ({@link LuaChecksum}); a stock server counts them, so the server's file list and the host's own client no longer
 * agreed and the join was refused. Friends joining that server failed the same way, with or without PZ Optimization.
 *
 * <p>The fix hands the server the agent this launch was started with ({@code -javaagent:...pzopt-agent.jar} among the
 * JVM's input arguments), as an absolute path, right after the java executable. Not when the agent came from
 * {@code JAVA_TOOL_OPTIONS} (the macOS launch option): the server inherits the environment and gets it that way. The
 * server's {@code java} sits in {@code jre64/bin}, so Windows finds the agent's libraries without pzopt-launch.cmd.
 * {@code -Dpzopt.coopServerAgent=false} keeps the server stock.
 *
 * <p>2026-12-29 (Discord, dre_pos, the same kick again): the mod DeadWorks Vehicle Framework replaces
 * {@code launchServer} through ZombieBuddy (its advice skips the method) and starts the server itself, with
 * ZombieBuddy's agent and without ours. Its start differs from the game's in that one argument, so for the servers it
 * wants we go past its replacement and start the server with both: ours first (ZombieBuddy's agent loads classes we
 * replace, see {@code pzoptagent.Agent}), then the argument the mod itself would have used. Another mod that takes the
 * start over leaves a warning in the console: nothing else tells why the join is refused.
 */
public final class CoopAgent {
   private CoopAgent() {
   }

   private static final String DEADWORKS = "deadworks.vehicles.Launcher";

   private static String modAgent; // the agent argument of a mod whose own server start we stand in for
   private static boolean asked; // addAgent ran for the start in progress

   /** Before the hosted server starts: does a mod want to start it itself? */
   public static void beforeStart(String serverName) {
      asked = false;
      modAgent = null;
      try {
         if (enabled() && ownAgent() != null) {
            modAgent = modAgent(DEADWORKS, CoopAgent.class.getClassLoader(), serverName);
         }
      } catch (Throwable t) {
         Log.warn("hosted server: could not ask DeadWorks Vehicle Framework for its agent, it starts the server itself: " + t);
      }
   }

   public static String modAgent() {
      return modAgent;
   }

   public static void afterStart() {
      if (!asked && enabled() && ownAgent() != null) {
         Log.warn("hosted server: a mod started it in its own way, without PZ Optimization. Joining it will probably fail with"
               + " \"File doesn't exist on the client\"; switch that mod off for this server");
      }
      modAgent = null;
   }

   /**
    * What {@code launcher} (a mod's class, only there when the mod is loaded) would start the server {@code serverName}
    * with: null when the mod is not loaded or leaves this server to the game.
    */
   static String modAgent(String launcher, ClassLoader loader, String serverName) throws ReflectiveOperationException {
      Class<?> c;
      try {
         c = Class.forName(launcher, true, loader);
      } catch (ClassNotFoundException e) {
         return null;
      }
      if (!(Boolean)c.getMethod("configured", String.class).invoke(null, serverName)) {
         return null;
      }
      return (String)c.getMethod("agentOption").invoke(null);
   }

   private static boolean enabled() {
      return Boolean.parseBoolean(System.getProperty("pzopt.coopServerAgent", "true"));
   }

   private static String ownAgent() {
      return agentArgument(ManagementFactory.getRuntimeMXBean().getInputArguments(), System.getenv("JAVA_TOOL_OPTIONS"),
            System.getProperty("user.dir"));
   }

   /** The agents right after the java executable, ours before the mod's: the JVM starts them in this order. */
   static void addAgents(List<String> command, String own, String mod) {
      if (mod != null) {
         command.add(1, mod);
      }
      if (own != null) {
         command.add(1, own);
      }
   }

   public static void addAgent(List<String> command) {
      asked = true;
      try {
         String arg = enabled() ? ownAgent() : null;
         if (arg != null && !command.isEmpty()) {
            addAgents(command, arg, modAgent);
            Log.info("hosted server: started with the PZ Optimization agent (" + arg + ")"
                  + (modAgent != null ? " and, for DeadWorks Vehicle Framework, " + modAgent : ""));
         }
      } catch (Throwable t) {
         Log.warn("hosted server: could not add the PZ Optimization agent, the server runs stock: " + t);
      }
   }

   /** The agent argument for the server, or null (no agent of ours in this launch, or the environment passes it on). */
   static String agentArgument(List<String> inputArguments, String javaToolOptions, String userDir) {
      if (javaToolOptions != null && javaToolOptions.contains("pzopt-agent.jar")) {
         return null;
      }
      for (String a : inputArguments) {
         if (a != null && a.startsWith("-javaagent:") && a.contains("pzopt-agent.jar")) {
            String spec = a.substring("-javaagent:".length());
            int eq = spec.indexOf('=');
            String jar = eq < 0 ? spec : spec.substring(0, eq);
            String opts = eq < 0 ? "" : spec.substring(eq);
            Path p = Path.of(jar);
            if (!p.isAbsolute() && userDir != null) {
               p = Path.of(userDir).resolve(p);
            }
            return "-javaagent:" + p.normalize() + opts;
         }
      }
      return null;
   }
}
