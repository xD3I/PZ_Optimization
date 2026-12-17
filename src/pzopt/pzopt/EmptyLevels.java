package pzopt;

import java.util.ArrayList;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoChunk;
import zombie.iso.IsoFloorBloodSplat;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

/**
 * Chunk levels with nothing in them hold no texture ({@code emptyLevelSkip}, off by default).
 *
 * <p>The game fills in "air" squares above a chunk whose neighbour is taller (IsoChunk / IsoGridSquare.EnsureSurroundNotNull),
 * which raises the chunk's top level, and a chunk level that exists gets a texture: 1024 x 1024 RGBA8 with mipmaps and a
 * DEPTH16 of the same size, 7.3 MB, baked and composited although no square of it holds an object. With the key such a pair
 * of levels takes the path the game itself has for a fully occluded one: no bake, no texture, nothing composited.
 *
 * <p>Only upper and basement level pairs (the ground pair always has a floor), and only on what the squares hold: cutaways,
 * light and occlusion play no part, so nothing that changes from frame to frame changes the answer. It is asked again
 * whenever the game marks the pair dirty, exactly when the game would have baked it again. Blood splats of the chunk and its
 * neighbours are drawn by level, not by square, so a splat on the pair keeps its texture.
 */
public final class EmptyLevels {
   public static final boolean CHECK = Config.DEV_EMPTY_LEVEL_CHECK; // bake the empty ones all the same and count the draws
   public static final boolean ON = (Config.EMPTY_LEVEL_SKIP || CHECK) && Overrides.enabled();

   public static long asked, skipped, freed, checked, mismatches;
   private static int logged;

   private EmptyLevels() {}

   /** The bit of a level's pair in IsoChunk.pzoptEmptyLevels: levels -32..31, two a pair. */
   public static long bit(int level) {
      return 1L << ((level & ~1) + 32);
   }

   /** The ground pair is never asked about: its floor, its trees and its neighbours' trees are always there. */
   public static boolean candidate(int level) {
      return (level & ~1) != 0;
   }

   /** No square of a chunk's level holds an object. */
   public static boolean empty(IsoGridSquare[] squares) {
      for (int i = 0; i < squares.length; i++) {
         IsoGridSquare s = squares[i];
         if (s != null && !s.getObjects().isEmpty()) {
            return false;
         }
      }
      return true;
   }

   /** Nothing a bake of this chunk's levels from..to would draw. */
   public static boolean empty(IsoChunk c, int from, int to) {
      asked++;
      for (int z = Math.max(from, c.minLevel); z <= Math.min(to, c.maxLevel); z++) {
         if (!empty(c.getSquaresForLevel(z))) {
            return false;
         }
      }
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            IsoChunk n = dx == 0 && dy == 0 ? c : IsoWorld.instance.currentCell.getChunk(c.wx + dx, c.wy + dy);
            if (n != null && blood(n, from, to)) {
               return false;
            }
         }
      }
      return true;
   }

   private static boolean blood(IsoChunk c, int from, int to) {
      ArrayList<IsoFloorBloodSplat> fading = c.floorBloodSplatsFade;
      for (int i = 0; i < fading.size(); i++) {
         if (within(fading.get(i).z, from, to)) {
            return true;
         }
      }
      for (int i = 0; i < c.floorBloodSplats.size(); i++) {
         if (within(((IsoFloorBloodSplat)c.floorBloodSplats.get(i)).z, from, to)) {
            return true;
         }
      }
      return false;
   }

   static boolean within(float z, int from, int to) {
      int level = (int)Math.floor(z);
      return level >= from && level <= to;
   }

   // ------------------------------------------------------------------------------------------- devEmptyLevelCheck

   /** Generic drawers every bake queues around its draws whatever the level holds (not content). */
   private static final java.util.Set<String> BOOKKEEPING = java.util.Set.of("pzopt.GpuSections$Marker", "pzopt.BakeLog$RtMarker", "pzopt.BakeMips$Cap");

   /** The frame's draw list so far. */
   public static int entries() {
      return DrawRecorder.real().numSprites;
   }

   /** The bake of a level the key would have skipped is done: whatever it drew since {@code from} is a mismatch. */
   public static void check(IsoChunk c, int level, int from) {
      GenericSpriteRenderState s = DrawRecorder.real();
      checked++;
      int n = 0;
      StringBuilder what = null;
      for (int i = from; i < s.numSprites; i++) {
         TextureDraw d = s.sprite[i];
         if (d.type != TextureDraw.Type.glDraw && d.type != TextureDraw.Type.DrawModel) {
            continue; // state changes
         }
         if (d.type == TextureDraw.Type.DrawModel && d.drawer != null && BOOKKEEPING.contains(d.drawer.getClass().getName())) {
            continue; // our own per-bake markers (GPU section, bake census, mip cap): queued for every bake, draw nothing
         }
         n++;
         if (n <= 4) {
            // a generic drawer's tex is a stale field of the pooled TextureDraw: name the drawer
            (what == null ? what = new StringBuilder() : what.append(", "))
               .append(d.type).append(' ').append(d.type == TextureDraw.Type.DrawModel && d.drawer != null ? d.drawer.getClass().getName() : d.tex != null ? d.tex.getName() : "-");
         }
      }
      if (n > 0) {
         mismatches++;
         if (logged++ < 40) {
            Log.warn("emptyLevelSkip check: chunk " + c.wx + "," + c.wy + " level " + level + " has no objects and drew " + n + ": " + what);
         }
      }
   }

   public static String counters() {
      return "emptyLevels: asked=" + asked + " skipped=" + skipped + " texturesFreed=" + freed + " checked=" + checked + " mismatches=" + mismatches;
   }
}
