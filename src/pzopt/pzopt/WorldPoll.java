package pzopt;

/**
 * Polls of the world side made cheaper without changing their answers (mc-world, 2026-12-05; Lithium's "change tracking
 * instead of polling" and its data-structure fixes).
 * <ul>
 * <li>{@code checkLightsSet}: {@code LightingJNI.checkLights} drops every lamp the native still holds that left the cell's
 * lamp list by asking {@code lights.contains(light)} once per native lamp: a linear search of the list, so the sweep is
 * quadratic in the number of lamps. The list is turned into an identity set once a pass (IsoLightSource has no
 * {@code equals}: {@code contains} is an identity test) and the sweep asks the set. Same answers, same order of removal.
 * {@code devCheckLightsCheck} asks {@code contains} as well and counts any different answer.</li>
 * </ul>
 * The lighting pass runs on one thread at a time (the game thread, or one pool task with {@code Threading.Lighting}).
 */
public final class WorldPoll {
   private WorldPoll() {
   }

   private static final boolean CHECK = Config.DEV_CHECK_LIGHTS_CHECK;
   private static final java.util.IdentityHashMap<Object, Boolean> LIGHTS = new java.util.IdentityHashMap<>(1024);

   /** checkLightsSet is on this pass (key, master switch, within-run A/B phase). */
   public static boolean lightSetOn() {
      return Config.CHECK_LIGHTS_SET && Overrides.enabled() && WorldAb.on(WorldAb.CHECK_LIGHTS_SET);
   }

   /** The lamp list as an identity set, for this pass's sweep. */
   public static void fillLights(java.util.List<?> lights) {
      LIGHTS.clear();
      for (int i = 0, n = lights.size(); i < n; i++) {
         LIGHTS.put(lights.get(i), Boolean.TRUE);
      }
   }

   /** The answer of {@code lights.contains(light)}; with the dev check also the stock one, compared. */
   public static boolean inLights(Object light, java.util.List<?> lights) {
      boolean in = LIGHTS.containsKey(light);
      if (CHECK) {
         boolean stock = lights.contains(light);
         WorldCheck.count(WorldCheck.POLL, in != stock, "checkLightsSet: set says " + in + ", contains says " + stock);
      }
      return in;
   }
}
