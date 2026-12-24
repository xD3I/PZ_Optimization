package pzopt;

import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import zombie.core.textures.Texture;
import zombie.iso.objects.IsoTree;
import zombie.iso.sprite.IsoSpriteInstance;

/**
 * How much of its full summer crown a tree carries, from the sprites the game draws it with (2026-12-23, the report "trees
 * without leaves still show the full crown shade below them"). The crown proxies of {@link ChunkAo}, {@link TreeShade}, the
 * far field and the occupancy grid of {@link GodRays} are sized from the sprite's height alone; their optical depth is
 * multiplied by this share.
 *
 * <p>The game (NatureTrees) draws a deciduous tree as a bare trunk with branches and hangs the season's leaves on it as an
 * attached sprite; without one the tree is bare. The number at the end of a sprite's name gives its row in the species'
 * sheet: 0 the trunk and branches, 1 the same with snow, 2 spring, 3 summer, 4 late summer, 5 autumn. A sheet's row is 4
 * sprites wide for the plain trees, 2 for the JUMBO ones, 1 for XL and XXL; those have the crown alone at 6..11, trunk
 * pieces at 12..14 and a burned trunk at 15 and 16. Evergreens keep one look, except the small and JUMBO Virginia pine: the
 * game draws them leafless while snow lies.
 *
 * <p>The shares are the optical depths, -ln(1 - coverage), of the sprites over the summer crown's ellipse relative to the
 * summer sprite's, the median over the sizes of a species. Anything not in the game's sheets (mods, the map's old
 * placeholder trees): 1, a full crown.
 */
public final class TreeLeaves {
   private TreeLeaves() {
   }

   private static final String[] SPECIES = {"riverbirch", "cockspurhawthorn", "dogwood", "carolinasilverbell", "yellowwood", "easternredbud", "redmaple", "americanlinden"};
   private static final float[][] SHARES = { // bare, spring, autumn
      {0.12F, 0.57F, 0.56F}, {0.13F, 0.72F, 0.48F}, {0.09F, 0.42F, 0.36F}, {0.13F, 1.00F, 0.42F}, {0.09F, 0.53F, 0.31F}, {0.17F, 0.68F, 0.50F}, {0.10F, 0.52F, 0.52F}, {0.11F, 0.36F, 0.30F}};
   private static final float BARE = 0.12F; // a burned trunk, the Virginia pine under snow

   private static final ConcurrentHashMap<String, Float> BY_NAME = new ConcurrentHashMap<>(); // sprite name -> share, NaN: not one of the game's trees

   /** The tree as it is drawn now (game thread or a ChunkAo mask task). */
   public static float of(IsoTree tree) {
      if (tree == null || tree.getSprite() == null || !Config.TREE_SHADE_LEAVES) {
         return 1F;
      }
      Texture base = tree.getSprite().getTextureForCurrentFrame(tree.getDir(), tree); // (the snowy trunk is a texture swap)
      String baseName = base != null && base.getName() != null ? base.getName() : tree.getSprite().name;
      ArrayList<IsoSpriteInstance> attached = tree.attachedAnimSprite;
      int n = attached == null ? 0 : attached.size();
      if (n == 0) {
         return share(baseName, null);
      }
      float most = 0F;
      for (int i = 0; i < n; i++) {
         IsoSpriteInstance s = attached.get(i);
         most = Math.max(most, share(baseName, s == null || s.parentSprite == null ? null : s.parentSprite.name));
      }
      return most;
   }

   /** From the names of the trunk's and the leaves' sprites or textures (null: no leaves). */
   public static float share(String trunk, String leaves) {
      if (!Config.TREE_SHADE_LEAVES) {
         return 1F;
      }
      float s = look(leaves == null ? trunk : leaves);
      return Float.isNaN(s) ? 1F : s;
   }

   private static float look(String name) {
      if (name == null) {
         return Float.NaN;
      }
      Float s = BY_NAME.get(name);
      if (s == null) {
         s = parse(name);
         BY_NAME.put(name, s);
      }
      return s;
   }

   static float parse(String name) {
      int tail = name.lastIndexOf('_');
      if (!name.startsWith("e_") || tail < 4 || !name.startsWith("_1", tail - 2)) {
         return Float.NaN;
      }
      int index;
      try {
         index = Integer.parseInt(name.substring(tail + 1));
      } catch (NumberFormatException e) {
         return Float.NaN;
      }
      String sheet = name.substring(2, tail - 2);
      int jumbo = sheet.indexOf("JUMBO");
      String species = jumbo < 0 ? sheet : sheet.substring(0, jumbo), size = jumbo < 0 ? "" : sheet.substring(jumbo);
      boolean big = size.equals("JUMBOXL") || size.equals("JUMBOXXL");
      boolean pine = species.equals("virginiapine");
      int at = java.util.Arrays.asList(SPECIES).indexOf(species);
      if (at < 0 && !pine && !species.equals("americanholly") && !species.equals("canadianhemlock")) {
         return Float.NaN;
      }
      if (big && index >= 15) {
         return BARE;
      }
      int row = big ? (index >= 14 ? 3 : index >= 12 ? 0 : index % 6) : size.isEmpty() ? index / 4 : index / 2;
      if (at < 0) {
         return pine && !big && row == 1 ? BARE : 1F;
      }
      return row <= 1 ? SHARES[at][0] : row == 2 ? SHARES[at][1] : row == 5 ? SHARES[at][2] : 1F;
   }
}
