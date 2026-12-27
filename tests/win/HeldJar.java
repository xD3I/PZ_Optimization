package pzopt;

import java.lang.instrument.Instrumentation;
import java.nio.file.*;
import java.util.*;

/** Issue #162 on Windows Java (Wine is enough): a JVM started with the agent replaces its own agent's jar. HeldJar GAME NEW_JAR; the jar on disk is this one's agent. */
public class HeldJar {
   public static class Agent { public static void premain(String a, Instrumentation i) { System.out.println("agent " + Agent.class.getProtectionDomain().getCodeSource().getLocation()); } }
   public static class Late { static String say() { return "a class of the old jar, loaded after the update"; } }
   public static void main(String[] a) throws Exception {
      Path game = Path.of(a[0]), jar = game.resolve("pzopt/agent/pzopt-agent.jar"); byte[] next = Files.readAllBytes(Path.of(a[1]));
      try { Files.move(Files.write(game.resolve("x.tmp"), next), jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); System.out.println("RENAME ALLOWED: this proves nothing"); return; }
      catch (java.nio.file.FileSystemException e) { System.out.println("rename refused as reported: " + e.getClass().getSimpleName()); }
      UpdateDelta.apply(List.of("pzopt/agent/pzopt-agent.jar"), Map.of("pzopt/agent/pzopt-agent.jar", next), game, List.of(), Map.of(), Updater.pool());
      System.out.println("new jar in place: " + Arrays.equals(next, Files.readAllBytes(jar)) + ", temporary file left: " + Files.exists(game.resolve("pzopt/agent/pzopt-agent.jar.pzopt-new")));
      System.out.println(Late.say());
      System.exit(0);
   }
}
