package pzopt;

/** Tracks' strength per kind of ground (pzopt.GroundStrength, 2026-12-23): 100 everywhere costs and changes nothing, 0 is no ground to the look, a change shows once. */
public class GroundStrengthTest {
   public static void main(String[] args) {
      Check.check(Config.GROUND_TRACKS_ON_GRASS_PCT == 100 && Config.GROUND_TRACKS_ON_DIRT_PCT == 100 && Config.GROUND_TRACKS_ON_SAND_PCT == 100
         && Config.GROUND_TRACKS_ON_GRAVEL_PCT == 100 && Config.GROUND_TRACKS_ON_SNOW_PCT == 100, "the defaults");
      Check.check(!GroundStrength.update() && !GroundStrength.on && GroundState.hidden == 0, "the defaults change nothing");
      byte[] mats = new byte[64];
      for (int i = 0; i < 64; i++) {
         mats[i] = (byte)(i % 6);
      }
      Check.check(GroundStrength.patch(1000, 1500, mats) == null, "the texture starts at 100");
      for (int m = 0; m < 6; m++) {
         Check.check(GroundStrength.now[m] == 1F && GroundStrength.shown(m) == m, "surface " + m + " as it is");
      }
      Check.check(GroundStrength.update(100, 100, 100, 25, 0), "a change is told");
      Check.check(!GroundStrength.update(100, 100, 100, 25, 0), "once");
      Check.check(GroundStrength.on && GroundState.hidden == 1 << GroundTiles.SURF_SNOW, "snow alone is off");
      Check.check(GroundStrength.shown(GroundTiles.SURF_SNOW) == GroundTiles.SURF_NONE && GroundStrength.shown(GroundTiles.SURF_GRAVEL) == GroundTiles.SURF_GRAVEL, "shown");
      Check.check(GroundStrength.now[GroundTiles.SURF_GRAVEL] == 0.25F && GroundStrength.now[GroundTiles.SURF_GRASS] == 1F, "the shares");
      GroundStrength.Patch p = GroundStrength.patch(-1, 17, mats); // (the chunk west of the origin, and one past the window's 16)
      Check.check(p != null && p.x == 120 && p.y == 8, "the chunk's place in the texture");
      Check.check(p.b[GroundTiles.SURF_GRAVEL] == 25 && p.b[GroundTiles.SURF_SNOW] == 0 && p.b[GroundTiles.SURF_DIRT] == 100 && p.b[0] == 100, "its shares");
      Check.check(GroundStrength.patch(-1, 17, mats) == null, "the same again: no upload");
      Check.check(GroundStrength.update(100, 100, 100, 100, 100) && !GroundStrength.on && GroundState.hidden == 0, "back to 100");
      Check.check(GroundStrength.update(200, 100, 100, 100, 100) && GroundStrength.patch(-1, 17, mats).b[GroundTiles.SURF_GRASS] == (byte)200, "200 fits a byte");
      GroundStrength.update(100, 100, 100, 100, 100);
      System.out.println("GroundStrengthTest ok");
   }
}
