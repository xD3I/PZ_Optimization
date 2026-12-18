package pzopt;

/** The conditions pass: answers that never change once the program runs, as constants the JIT can fold. Loaded at the first question in a world. */
public final class BrConst {
   public static final boolean SERVER = zombie.network.GameServer.server;

   private BrConst() {
   }
}
