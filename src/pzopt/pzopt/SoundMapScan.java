package pzopt;

import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoWindow;

/**
 * Reads one chunk's walls, doors, windows, floors and roofs into {@link SoundMap}'s kinds. Game thread only. Furniture, fences and low walls one can climb, bars, trees and
 * cars let everything through.
 */
final class SoundMapScan {
   private SoundMapScan() {
   }

   static SoundMap.Cells scan(IsoChunk chunk, int from, int to) {
      from = Math.max(from, chunk.getMinLevel());
      to = Math.min(to, chunk.getMaxLevel());
      int levels = Math.max(0, to - from + 1) + 1; // one more: the roof over the highest
      SoundMap.Cells c = new SoundMap.Cells(chunk.wx, chunk.wy, from, levels);
      for (int z = from; z <= to; z++) {
         int base = (z - from) * 64;
         for (int i = 0; i < 64; i++) {
            IsoGridSquare sq = chunk.getGridSquare(i & 7, i >> 3, z);
            if (sq != null) {
               square(sq, c, base + i, z);
               if (!sq.isOutside()) {
                  IsoGridSquare over = chunk.getGridSquare(i & 7, i >> 3, z + 1);
                  if (over == null || over.isOutside()) {
                     c.floor[base + 64 + i] = SoundMap.FLOOR_WOOD; // a sloped roof has no floor: what is under it is inside all the same
                  }
               }
            }
         }
      }
      return c;
   }

   private static void square(IsoGridSquare sq, SoundMap.Cells c, int at, int z) {
      int n = 0, w = 0; // 1 wall, 2 window frame, 4 door frame
      int matN = 0, matW = 0, paneN = -1, paneW = -1, leafN = -1, leafW = -1;
      boolean room = sq.getRoom() != null;
      var objects = sq.getObjects();
      for (int k = 0, size = objects.size(); k < size; k++) {
         IsoObject o = objects.get(k);
         if (o == null) {
            continue;
         }
         PropertyContainer p = o.getProperties();
         if (o instanceof IsoDoor d) {
            int m = d.isBarricaded() ? SoundMap.WALL_LIGHT : d.IsOpen() ? SoundMap.DOORWAY : leaf(p);
            if (d.isNorth()) leafN = m; else leafW = m;
            continue;
         }
         if (o instanceof IsoWindow win) {
            boolean hole = win.IsOpen() || win.isSmashed() || win.isDestroyed() || win.isGlassRemoved();
            int m = win.isBarricaded() ? SoundMap.BOARDED : hole ? SoundMap.WINDOW_OPEN : SoundMap.GLASS;
            if (win.isNorth()) paneN = m; else paneW = m;
            continue;
         }
         if (o instanceof IsoThumpable t && t.isDoor()) {
            int m = t.isBarricaded() ? SoundMap.WALL_LIGHT : t.IsOpen() ? SoundMap.DOORWAY : leaf(p);
            if (t.isNorth()) leafN = m; else leafW = m;
            continue;
         }
         if (p == null) {
            continue;
         }
         int en = frame(p, true, room), ew = frame(p, false, room);
         if ((en | ew) != 0) {
            int m = material(p.get("Material"), z < 0 ? SoundMap.WALL_BRICK : SoundMap.WALL_LIGHT);
            if (m != 0) {
               n |= en;
               w |= ew;
               if (en != 0) matN = m;
               if (ew != 0) matW = m;
            }
         }
         if (p.has(IsoFlagType.solidfloor)) {
            c.floor[at] = (byte) (z == 0 && sq.isOutside() ? SoundMap.GROUND : hard(p) ? SoundMap.FLOOR_HARD : SoundMap.FLOOR_WOOD);
         }
      }
      c.north[at] = (byte) edge(n, matN, paneN, leafN);
      c.west[at] = (byte) edge(w, matW, paneW, leafW);
   }

   /**
    * What a tile stands for in a square's north (or west) edge: 1 wall, 2 window frame, 4 door frame. A wall one can climb over (a roof's parapet, the low
    * wall of a balcony or a porch) is none where no room is: sound goes over it, as in the game's own FMODAmbientWallLevelData.
    */
   static int frame(PropertyContainer p, boolean north, boolean room) {
      boolean wall = p.has(north ? IsoFlagType.WallN : IsoFlagType.WallW) || p.has(IsoFlagType.WallNW);
      if (wall && !room && p.has(north ? IsoFlagType.HoppableN : IsoFlagType.HoppableW)) {
         wall = false;
      }
      return (wall ? 1 : 0) | (p.has(north ? IsoFlagType.WindowN : IsoFlagType.WindowW) ? 2 : 0) | (p.has(north ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW) ? 4 : 0);
   }

   static int edge(int frame, int wall, int pane, int leaf) {
      if (leaf >= 0) {
         return leaf;
      }
      if (pane >= 0) {
         return pane;
      }
      return (frame & 4) != 0 ? SoundMap.DOORWAY : (frame & 2) != 0 ? SoundMap.WINDOW_OPEN : frame != 0 ? wall : 0;
   }

   private static int leaf(PropertyContainer p) {
      String s = p == null ? null : p.get("Material");
      if (s == null && p != null) {
         s = p.get("DoorSound");
      }
      if (s == null) {
         return SoundMap.DOOR_WOOD;
      }
      return s.contains("Bars") || s.contains("Wire") || s.contains("ChainLink") ? SoundMap.OPEN
            : s.contains("Glass") ? SoundMap.GLASS : s.contains("Metal") || s.contains("Steel") || s.contains("Garage") ? SoundMap.DOOR_METAL : SoundMap.DOOR_WOOD;
   }

   private static boolean hard(PropertyContainer p) {
      String s = p.get("FootstepMaterial");
      return s != null && (s.startsWith("Concrete") || s.startsWith("Asphalt") || s.startsWith("Stone") || s.startsWith("Ceramic") || s.startsWith("Tile") || s.startsWith("Metal"));
   }

   static int material(String s, int def) {
      if (s == null) return def;
      if (s.equals("MetalBars") || s.equals("MetalWire") || s.equals("MetalPipe")) return SoundMap.OPEN;
      if (s.startsWith("Metal") || s.contains("Steel")) return SoundMap.WALL_METAL;
      if (s.startsWith("Wood") || s.startsWith("Log")) return SoundMap.WALL_WOOD;
      if (s.startsWith("Brick") || s.startsWith("Concrete") || s.startsWith("Cinder") || s.startsWith("Stone") || s.startsWith("Rock")) return SoundMap.WALL_BRICK;
      if (s.startsWith("Glass")) return SoundMap.GLASS;
      if (s.startsWith("Plaster") || s.startsWith("Drywall")) return SoundMap.WALL_LIGHT;
      return def;
   }
}
