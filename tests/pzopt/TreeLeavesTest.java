package pzopt;

/**
 * pzopt.TreeLeaves: the leaves a tree carries from its sprites' names. Bare trunks shade little, spring and autumn between,
 * summer and evergreens in full, and what the game's sheets do not hold (mods, placeholders) as before: in full.
 */
public class TreeLeavesTest {
   public static void main(String[] args) {
      String[] deciduous = {"riverbirch", "cockspurhawthorn", "dogwood", "carolinasilverbell", "yellowwood", "easternredbud", "redmaple", "americanlinden"};
      String[] sizes = {"", "JUMBO", "JUMBOXL", "JUMBOXXL"};
      int[] columns = {4, 2, 1, 1};
      for (String s : deciduous) {
         for (int k = 0; k < sizes.length; k++) {
            String sheet = "e_" + s + sizes[k] + "_1_";
            for (int c = 0; c < columns[k]; c++) {
               String trunk = sheet + c;
               float bare = TreeLeaves.share(trunk, null), snow = TreeLeaves.share(sheet + (columns[k] + c), null);
               float spring = TreeLeaves.share(trunk, sheet + (2 * columns[k] + c)), summer = TreeLeaves.share(trunk, sheet + (3 * columns[k] + c));
               float late = TreeLeaves.share(trunk, sheet + (4 * columns[k] + c)), autumn = TreeLeaves.share(trunk, sheet + (5 * columns[k] + c));
               Check.check(bare > 0F && bare < 0.2F && snow == bare, trunk + " bare " + bare + " snow " + snow);
               Check.check(summer == 1F && late == 1F, trunk + " summer " + summer + " late " + late);
               Check.check(spring > bare && spring <= 1F && autumn > bare && autumn < 1F, trunk + " spring " + spring + " autumn " + autumn);
            }
         }
      }
      for (String s : new String[] {"americanholly", "canadianhemlock", "virginiapine"}) {
         for (int k = 0; k < sizes.length; k++) {
            for (int c = 0; c < columns[k]; c++) {
               Check.check(TreeLeaves.share("e_" + s + sizes[k] + "_1_" + c, null) == 1F, s + sizes[k] + " evergreen");
               boolean needles = !s.equals("virginiapine") || k >= 2; // the game draws the smaller pines leafless in snow
               Check.check(TreeLeaves.share("e_" + s + sizes[k] + "_1_" + (columns[k] + c), null) == 1F == needles, s + sizes[k] + " under snow");
            }
         }
      }
      // the see-through crowns of the XL trees (treetop 6..11, trunk pieces 12..14) and a burned trunk
      Check.check(TreeLeaves.share("e_redmapleJUMBOXL_1_6", null) == TreeLeaves.share("e_redmapleJUMBOXL_1_0", null), "bare treetop");
      Check.check(TreeLeaves.share("e_redmapleJUMBOXL_1_6", "e_redmapleJUMBOXL_1_9") == 1F, "summer treetop");
      Check.check(TreeLeaves.share("e_redmapleJUMBOXL_1_6", "e_redmapleJUMBOXL_1_11") == TreeLeaves.share("e_redmapleJUMBOXL_1_0", "e_redmapleJUMBOXL_1_5"), "autumn treetop");
      Check.check(TreeLeaves.share("e_canadianhemlockJUMBOXXL_1_15", null) < 0.2F, "burned hemlock");
      for (String s : new String[] {null, "", "jumbo_tree_01_3", "vegetation_trees_01_8", "e_mymodtree_1_0", "e_redmaple_1_x", "e_redmaple", "e_1_1"}) {
         Check.check(TreeLeaves.share(s, null) == 1F, "unknown " + s);
      }
      Check.check(TreeLeaves.share("e_redmaple_1_3", "mod_leaves_1") == 1F, "a mod's leaves on a game trunk");
      System.out.println("TreeLeavesTest OK");
   }
}
