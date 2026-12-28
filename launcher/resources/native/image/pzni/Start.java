package pzni;

/** The image's main class: the mods' loader first, as its Java agent starts before the game, then the game. */
public final class Start {
   public static void main(String[] a) throws Throwable {
      System.out.println("[native image] " + System.getProperty("pzni.about", "") + ", " + Baked.JARS.size() + " Java mod files built in");
      if (!Baked.JARS.isEmpty()) try {
         Class.forName("pzni.Mods").getMethod("start").invoke(null);
      } catch (Throwable t) { System.out.println("[native image] the Java mods did not start: " + t); t.printStackTrace(System.out); }
      zombie.gameStates.MainScreenState.main(a);
   }
}
