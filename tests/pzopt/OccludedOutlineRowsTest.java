package pzopt;

import static pzopt.Check.check;

import zombie.iso.IsoUtils;

/**
 * Occluded outlines' pre-filter (OccludedOutline.scan, fixed 2026-12-11): its band of squares in front of the zombie is
 * counted in diagonal rows (units of a + b); a level must be as many rows as the game's projection says (it was taken as 3,
 * the projection gives 6), and the band must reach what a wall or a tree in front can cover.
 */
public class OccludedOutlineRowsTest {
   public static void main(String[] args) {
      float row = IsoUtils.YToScreen(1.0F, 0.0F, 0.0F, 0) - IsoUtils.YToScreen(0.0F, 0.0F, 0.0F, 0); // one unit of a + b
      float level = IsoUtils.YToScreen(0.0F, 0.0F, 0.0F, 0) - IsoUtils.YToScreen(0.0F, 0.0F, 1.0F, 0); // one level up
      check(row == 32.0F && level == 192.0F, "the projection: 32 px a row, 192 px a level");
      check(OccludedOutline.ROWS_PER_LEVEL * row == level, "a level is ROWS_PER_LEVEL rows (" + OccludedOutline.ROWS_PER_LEVEL + ")");
      // a thing h levels tall standing r rows in front reaches the zombie's rows (its feet's diamond to one level above)
      // while its top, r rows down minus h levels, is above the bottom of the zombie's diamond (one row under its feet)
      for (int h = 1; h <= 3; h++) {
         int reach = 0;
         while ((reach + 1) * row - h * level < row) {
            reach++;
         }
         int band = h == 1 ? OccludedOutline.NEAR_ROWS : h == 3 ? OccludedOutline.TREE_ROWS : -1;
         if (band >= 0) {
            check(band >= reach, "a thing " + h + " level(s) tall up to " + reach + " rows in front is scanned (band " + band + ")");
         }
      }
      System.out.println("OccludedOutlineRowsTest ok");
   }
}
