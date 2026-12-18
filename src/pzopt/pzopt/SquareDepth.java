package pzopt;

import zombie.core.math.PZMath;
import zombie.iso.IsoDepthHelper;
import zombie.iso.fboRenderChunk.FBORenderLevels;

/**
 * IsoDepthHelper.getSquareDepthData(...).depthStart for the four corners of one square (loops=L61). The helper is a sum of an
 * x part and a y part that meet in two float additions; each part is worked out once per distinct coordinate, the additions
 * and everything after them are done per corner in the helper's order, so the floats are the helper's, bit for bit.
 */
public final class SquareDepth {
   private SquareDepth() {
   }

   /**
    * Corners in the order (0,0) (1,0) (1,1) (0,1), written to {@code out[at]}, {@code out[at + step]} ...; {@code camX / camY}:
    * the camera character's square, {@code jx / jy}: the sub-pixel offset in squares, {@code add}: added to each depth.
    */
   public static void corners(float[] out, int at, int step, int camX, int camY, int sx, int sy, int sz, float jx, float jy, float add) {
      int cwx = PZMath.fastfloor((float)camX / 8.0F);
      int cwy = PZMath.fastfloor((float)camY / 8.0F);
      int level = PZMath.fastfloor((float)sz);
      int minLevel = FBORenderLevels.calculateMinLevel(level);
      float levelDepth = (float)minLevel * 0.0028867084F;
      float zOffset = (2.0F - ((float)sz - (float)minLevel)) * 0.0028867084F;
      float x0 = (float)sx + (0.0F + jx) - 0.0F, x1 = (float)sx + (1.0F + jx) - 0.0F;
      float y0 = (float)sy + (0.0F + jy) - 0.0F, y1 = (float)sy + (1.0F + jy) - 0.0F;
      int ix0 = (10 + cwx - PZMath.fastfloor(x0 / 8.0F)) * 8, ix1 = (10 + cwx - PZMath.fastfloor(x1 / 8.0F)) * 8;
      int iy0 = (10 + cwy - PZMath.fastfloor(y0 / 8.0F)) * 8, iy1 = (10 + cwy - PZMath.fastfloor(y1 / 8.0F)) * 8;
      float mx0 = 8.0F - PZMath.coordmodulof(x0, 8), mx1 = 8.0F - PZMath.coordmodulof(x1, 8);
      float my0 = 8.0F - PZMath.coordmodulof(y0, 8), my1 = 8.0F - PZMath.coordmodulof(y1, 8);
      out[at] = corner(ix0 + iy0, mx0 + my0, levelDepth, zOffset) + add;
      out[at + step] = corner(ix1 + iy0, mx1 + my0, levelDepth, zOffset) + add;
      out[at + 2 * step] = corner(ix1 + iy1, mx1 + my1, levelDepth, zOffset) + add;
      out[at + 3 * step] = corner(ix0 + iy1, mx0 + my1, levelDepth, zOffset) + add;
   }

   private static float corner(int index, float mod, float levelDepth, float zOffset) {
      float start = (float)index / 8.0F / 40.0F;
      start *= 0.46187335F;
      start -= levelDepth;
      return start + (mod / 16.0F * 0.023093667F + zOffset);
   }

   /** devLoopCheck and the test: the same four floats from the game's helper. */
   public static boolean sameAsStock(float[] out, int at, int step, int camX, int camY, int sx, int sy, int sz, float jx, float jy, float add) {
      for (int i = 0; i < 4; i++) {
         float dx = (i == 1 || i == 2 ? 1.0F : 0.0F) + jx, dy = (i == 2 || i == 3 ? 1.0F : 0.0F) + jy;
         float stock = IsoDepthHelper.getSquareDepthData(camX, camY, (float)sx + dx - 0.0F, (float)sy + dy - 0.0F, (float)sz).depthStart + add;
         if (Float.floatToRawIntBits(stock) != Float.floatToRawIntBits(out[at + i * step])) {
            return false;
         }
      }
      return true;
   }
}
