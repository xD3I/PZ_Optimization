package pzopt;

import zombie.core.PerformanceSettings;
import zombie.iso.IsoCamera;
import zombie.iso.weather.fog.ImprovedFog;

/**
 * Translucent tiles while there is fog (Config key {@code fogTilesPerFrame}, 2026-12-23, Discord: with every enhancement off a
 * road in rain and fog did not look like the game's).
 *
 * <p>The game draws tiles flagged Translucent (utility poles and their wires, railings, fences) every frame with depth writes
 * off, so the scene depth at their pixels is that of the ground far behind them and the fog, whose rows are tested against that
 * depth, covers them. Baked (translucentTilesInChunkTexture) a tile writes its own depth into the chunk texture, the rows between
 * it and the ground are rejected, and poles and wires stood black and sharp in fog that hid everything round them. While the fog
 * is drawn the tiles therefore stay per frame, as in the game; the weather's change re-bakes the textures once.
 */
public final class FogTiles {
   /** The fog's strength (ImprovedFog's base alpha) from which the tiles leave the bake, and below which they return: apart, so faint fog hovering at one value cannot re-bake the world again and again. */
   static final float ON = 0.02F, OFF = 0.005F;

   private static volatile boolean foggy; // written on the game thread at a frame's start, read by the bakes (and their workers) after it
   private static int stateFrame = Integer.MIN_VALUE;
   private static final boolean[] seen = new boolean[4]; // per player: the state its textures were last told of
   static long flips;

   private FogTiles() {
   }

   /** Once a frame and player, before the world's bakes: true when the fog came or went since this player's last frame, i.e. the textures must re-bake. */
   public static boolean weather(int playerIndex) {
      if (!Config.FOG_TILES_PER_FRAME || !Config.TRANSLUCENT_TILES_IN_CHUNK_TEXTURE || !Overrides.enabled()) {
         return false;
      }
      int frame = IsoCamera.frameState.frameCount;
      if (frame != stateFrame) {
         stateFrame = frame;
         boolean now = next(foggy, PerformanceSettings.fogQuality != 2 ? ImprovedFog.getBaseAlpha() : 0.0F); // (2: the legacy fog is a screen layer without depth)
         if (now != foggy) {
            foggy = now;
            flips++;
            Log.info("fog tiles: " + (now ? "fog, Translucent tiles stay per frame" : "no fog, Translucent tiles bake into the chunk textures") + " (change " + flips + ")");
         }
      }
      if (seen[playerIndex] == foggy) {
         return false;
      }
      seen[playerIndex] = foggy;
      return true;
   }

   static boolean next(boolean foggy, float alpha) {
      return foggy ? alpha > OFF : alpha >= ON;
   }

   /** Whether Translucent tiles stay out of the bake now. */
   public static boolean perFrame() {
      return foggy;
   }
}
