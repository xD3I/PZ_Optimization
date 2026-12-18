package zombie.randomizedWorld.randomizedZoneStory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import zombie.SandboxOptions;
import zombie.UsedFromLua;
import zombie.core.random.Rand;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections; // pzopt: loops=E11
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.zones.Zone;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.randomizedWorld.RandomizedWorldBase;

@UsedFromLua
public class RandomizedZoneStoryBase extends RandomizedWorldBase {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.randomizedWorld.randomizedZoneStory.RandomizedZoneStoryBase"); // pzopt
   }

   public boolean alwaysDo;
   public static final int baseChance = 15;
   public static int totalChance;
   public static final String zoneStory = "ZoneStory";
   public int chance;
   protected int minZoneWidth;
   protected int minZoneHeight;
   public final ArrayList<String> zoneType = new ArrayList<>();
   private static final HashMap<RandomizedZoneStoryBase, Integer> rzsMap = new HashMap<>();

   public static boolean isValidForStory(Zone zone, boolean force) {
      if (zone.pickedXForZoneStory > 0 && zone.pickedYForZoneStory > 0 && zone.pickedRzStory != null && checkCanSpawnStory(zone, force)) {
         zone.pickedRzStory.randomizeZoneStory(zone);
         zone.pickedRzStory = null;
         zone.pickedXForZoneStory = 0;
         zone.pickedYForZoneStory = 0;
      }

      if (!force && zone.hourLastSeen != 0) {
         return false;
      } else if (!force && zone.haveConstruction) {
         return false;
      } else if ("ZoneStory".equals(zone.type)) {
         doRandomStory(zone);
         return true;
      } else {
         return false;
      }
   }

   public static void initAllRZSMapChance(Zone zone) {
      totalChance = 0;
      rzsMap.clear();
      pzoptKeep = pzopt.LoopAb.on(pzopt.LoopAb.I_E9); // pzopt: loops=E9, no square changes while the stories are asked
      try { // pzopt: loops=E9

      for (int i = 0; i < IsoWorld.instance.getRandomizedZoneList().size(); i++) {
         RandomizedZoneStoryBase rvs = IsoWorld.instance.getRandomizedZoneList().get(i);
         if (rvs.isValid(zone, false) && rvs.isTimeValid(false)) {
            totalChance = totalChance + rvs.chance;
            rzsMap.put(rvs, rvs.chance);
         }
      }
      } finally { // pzopt: loops=E9
         pzoptKeep = false; // pzopt: loops=E9
         pzoptDryZone = pzoptWetZone = null; // pzopt: loops=E9
      } // pzopt: loops=E9
   }

   private static boolean pzoptKeep; // pzopt: loops=E9
   private static Zone pzoptDryZone, pzoptWetZone; // pzopt: loops=E9, set only while initAllRZSMapChance runs

   private static boolean pzoptWater(Zone zone) { // pzopt: loops=E9
      for (int x = zone.x, x2 = zone.x + zone.w; x < x2; x++) { // pzopt: loops=E9
         for (int y = zone.y, y2 = zone.y + zone.h; y < y2; y++) { // pzopt: loops=E9
            IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(x, y, zone.z); // pzopt: loops=E9
            if (sq != null && sq.isWaterSquare()) return true; // pzopt: loops=E9
         } // pzopt: loops=E9
      } // pzopt: loops=E9
      return false; // pzopt: loops=E9
   } // pzopt: loops=E9

   public boolean isValid(Zone zone, boolean force) {
      int x = zone.x;
      int y = zone.y;
      int x2 = zone.x + zone.w;
      int y2 = zone.y + zone.h;
      boolean pzoptCheap = pzopt.LoopAb.on(pzopt.LoopAb.I_E9); // pzopt: loops=E9
      if (pzoptCheap) { // pzopt: loops=E9, the zone's name and size first, the walk over its squares once for all stories of the list
         if (!(zone.w >= this.minZoneWidth && zone.h >= this.minZoneHeight && this.zoneType.contains(zone.name))) return false; // pzopt: loops=E9
         if (pzoptDryZone == zone) { // pzopt: loops=E9
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_E9, !pzoptWater(zone)); // pzopt: devLoopCheck
            return true; // pzopt: loops=E9
         } // pzopt: loops=E9
         if (pzoptWetZone == zone) return false; // pzopt: loops=E9
         if (pzoptKeep) { // pzopt: loops=E9
            boolean water = pzoptWater(zone); // pzopt: loops=E9
            if (water) pzoptWetZone = zone; else pzoptDryZone = zone; // pzopt: loops=E9
            return !water; // pzopt: loops=E9
         } // pzopt: loops=E9
      } // pzopt: loops=E9

      for (int xDel = x; xDel < x2; xDel++) {
         for (int yDel = y; yDel < y2; yDel++) {
            IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(xDel, yDel, zone.z);
            if (sq != null && sq.isWaterSquare()) {
               return false;
            }
         }
      }

      boolean zoneValid = false;

      for (int i = 0; i < this.zoneType.size(); i++) {
         if (this.zoneType.get(i).equals(zone.name)) {
            zoneValid = true;
            break;
         }
      }

      return zoneValid && zone.w >= this.minZoneWidth && zone.h >= this.minZoneHeight;
   }

   private static boolean doRandomStory(Zone zone) {
      zone.hourLastSeen++;
      int chance = 6;
      switch (SandboxOptions.instance.zoneStoryChance.getValue()) {
         case 1:
            return false;
         case 2:
            chance = 2;
         case 3:
         default:
            break;
         case 4:
            chance = 12;
            break;
         case 5:
            chance = 20;
            break;
         case 6:
            chance = 40;
            break;
         case 7:
            chance = 100;
      }

      RandomizedZoneStoryBase rzs = null;

      for (int i = 0; i < IsoWorld.instance.getRandomizedZoneList().size(); i++) {
         RandomizedZoneStoryBase rvs = IsoWorld.instance.getRandomizedZoneList().get(i);
         if (rvs.alwaysDo && rvs.isValid(zone, false) && rvs.isTimeValid(false)) {
            rzs = rvs;
         }
      }

      if (rzs != null) {
         int minX = zone.x;
         int minY = zone.y;
         int maxX = zone.x + zone.w - rzs.minZoneWidth / 2;
         int maxY = zone.y + zone.h - rzs.minZoneHeight / 2;
         zone.pickedXForZoneStory = Rand.Next(minX, maxX + 1);
         zone.pickedYForZoneStory = Rand.Next(minY, maxY + 1);
         zone.pickedRzStory = rzs;
         return true;
      }

      if (Rand.Next(100) < chance) {
         initAllRZSMapChance(zone);
         rzs = getRandomStory();
         if (rzs == null) {
            return false;
         }

         int minX = zone.x;
         int minY = zone.y;
         int maxX = zone.x + zone.w - rzs.minZoneWidth / 2;
         int maxY = zone.y + zone.h - rzs.minZoneHeight / 2;
         zone.pickedXForZoneStory = Rand.Next(minX, maxX + 1);
         zone.pickedYForZoneStory = Rand.Next(minY, maxY + 1);
         zone.pickedRzStory = rzs;
         return true;
      } else {
         return false;
      }
   }

   public IsoGridSquare getRandomFreeSquare(RandomizedZoneStoryBase rzs, Zone zone) {
      return this.getRandomFreeSquare(rzs, zone, null);
   }

   public IsoGridSquare getRandomFreeSquare(RandomizedZoneStoryBase rzs, Zone zone, IsoGridSquare notSquare) {
      for (int index = 0; index < 1000; index++) {
         int randX = Rand.Next(zone.pickedXForZoneStory - rzs.minZoneWidth / 2, zone.pickedXForZoneStory + rzs.minZoneWidth / 2);
         int randY = Rand.Next(zone.pickedYForZoneStory - rzs.minZoneHeight / 2, zone.pickedYForZoneStory + rzs.minZoneHeight / 2);
         IsoGridSquare sq = getSq(randX, randY, zone.z);
         if (sq != null && sq.isFree(false) && (notSquare == null || sq != notSquare) && !sq.isVehicleIntersecting()) {
            return sq;
         }
      }

      return null;
   }

   public IsoGridSquare getRandomExtraFreeSquare(RandomizedZoneStoryBase rzs, Zone zone) {
      for (int index = 0; index < 1000; index++) {
         int randX = Rand.Next(zone.pickedXForZoneStory - rzs.minZoneWidth / 2, zone.pickedXForZoneStory + rzs.minZoneWidth / 2);
         int randY = Rand.Next(zone.pickedYForZoneStory - rzs.minZoneHeight / 2, zone.pickedYForZoneStory + rzs.minZoneHeight / 2);
         IsoGridSquare sq = getSq(randX, randY, zone.z);
         if (sq != null && sq.isFree(false) && sq.getObjects().size() < 2 && !sq.isVehicleIntersecting()) {
            return sq;
         }
      }

      return null;
   }

   public static IsoGridSquare getRandomFreeUnoccupiedSquare(RandomizedZoneStoryBase rzs, Zone zone) {
      for (int index = 0; index < 1000; index++) {
         int randX = Rand.Next(zone.pickedXForZoneStory - rzs.minZoneWidth / 2, zone.pickedXForZoneStory + rzs.minZoneWidth / 2);
         int randY = Rand.Next(zone.pickedYForZoneStory - rzs.minZoneHeight / 2, zone.pickedYForZoneStory + rzs.minZoneHeight / 2);
         IsoGridSquare sq = getSq(randX, randY, zone.z);
         if (sq != null && sq.isFree(true) && !sq.isVehicleIntersecting()) {
            return sq;
         }
      }

      return null;
   }

   public static IsoGridSquare getRandomExtraFreeUnoccupiedSquare(RandomizedZoneStoryBase rzs, Zone zone) {
      for (int index = 0; index < 1000; index++) {
         int randX = Rand.Next(zone.pickedXForZoneStory - rzs.minZoneWidth / 2, zone.pickedXForZoneStory + rzs.minZoneWidth / 2);
         int randY = Rand.Next(zone.pickedYForZoneStory - rzs.minZoneHeight / 2, zone.pickedYForZoneStory + rzs.minZoneHeight / 2);
         IsoGridSquare sq = getSq(randX, randY, zone.z);
         if (sq != null && sq.isFree(true) && sq.getObjects().size() < 2 && !sq.isVehicleIntersecting()) {
            return sq;
         }
      }

      return null;
   }

   public IsoGridSquare getRandomFreeSquareFullZone(RandomizedZoneStoryBase rzs, Zone zone) {
      for (int index = 0; index < 1000; index++) {
         int randX = Rand.Next(zone.x, zone.x + zone.w);
         int randY = Rand.Next(zone.y, zone.y + zone.h);
         IsoGridSquare sq = getSq(randX, randY, zone.z);
         if (sq != null && sq.isFree(false)) {
            return sq;
         }
      }

      return null;
   }

   private static RandomizedZoneStoryBase getRandomStory() {
      int choice = Rand.Next(totalChance);
      Iterator<RandomizedZoneStoryBase> it = rzsMap.keySet().iterator();
      int subTotal = 0;

      while (it.hasNext()) {
         RandomizedZoneStoryBase testTable = it.next();
         subTotal += rzsMap.get(testTable);
         if (choice < subTotal) {
            return testTable;
         }
      }

      return null;
   }

   private static boolean checkCanSpawnStory(Zone zone, boolean force) {
      int minX = zone.pickedXForZoneStory - zone.pickedRzStory.minZoneWidth / 2 - 2;
      int minY = zone.pickedYForZoneStory - zone.pickedRzStory.minZoneHeight / 2 - 2;
      int maxX = zone.pickedXForZoneStory + zone.pickedRzStory.minZoneWidth / 2 + 2;
      int maxY = zone.pickedYForZoneStory + zone.pickedRzStory.minZoneHeight / 2 + 2;
      int chunkMinX = minX / 8;
      int chunkMinY = minY / 8;
      int chunkMaxX = maxX / 8;
      int chunkMaxY = maxY / 8;

      for (int cy = chunkMinY; cy <= chunkMaxY; cy++) {
         for (int cx = chunkMinX; cx <= chunkMaxX; cx++) {
            IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(cx, cy) : IsoWorld.instance.currentCell.getChunk(cx, cy);
            if (chunk == null || !chunk.loaded) {
               return false;
            }
         }
      }

      return true;
   }

   public void randomizeZoneStory(Zone zone) {
   }

   public boolean isValid() {
      return true;
   }

   /** pzopt: devLoopCheck, loops=E11: recalculating a square that gave nothing up, with no neighbour that gave something up before it in this pass, changes none of the 27 around. */
   private static void pzoptCheckClean(IsoGridSquare sq) { // pzopt: loops=E11
      String[] before = pzoptAround(sq); // pzopt: loops=E11
      sq.RecalcProperties(); // pzopt: loops=E11
      sq.RecalcAllWithNeighbours(true); // pzopt: loops=E11
      String[] after = pzoptAround(sq); // pzopt: loops=E11
      int at = 0; // pzopt: loops=E11
      while (at < 27 && java.util.Objects.equals(before[at], after[at])) at++; // pzopt: loops=E11
      int i = at; // pzopt: loops=E11
      pzopt.LoopCheck.count(pzopt.LoopAb.I_E11, at == 27, () -> "square " + sq.x + "," + sq.y + "," + sq.z + ": the one at " + (i % 3 - 1) + "," + (i / 3 % 3 - 1) + "," + (i / 9 - 1) // pzopt: loops=E11
         + " changed on a recalculation, before " + before[i] + ", after " + after[i]); // pzopt: loops=E11
   } // pzopt: loops=E11

   /** pzopt: loops=E11, devLoopCheck: what a recalculation can change of the 27 squares round sq, by field. */
   private static String[] pzoptAround(IsoGridSquare sq) { // pzopt: loops=E11
      String[] out = new String[27]; // pzopt: loops=E11
      for (int i = 0; i < 27; i++) { // pzopt: loops=E11
         IsoGridSquare s = sq.getCell().getGridSquare(sq.x + i % 3 - 1, sq.y + i / 3 % 3 - 1, sq.z + i / 9 - 1); // pzopt: loops=E11
         if (s == null) continue; // pzopt: loops=E11
         StringBuilder b = new StringBuilder("collide=").append(Integer.toHexString(s.collideMatrix)).append(" path=").append(Integer.toHexString(s.pathMatrix)) // pzopt: loops=E11
            .append(" vision=").append(Integer.toHexString(s.visionMatrix)).append(" neighbours="); // pzopt: loops=E11
         for (IsoDirections d : IsoDirections.values()) b.append(s.getAdjacentSquare(d) == null ? '-' : '+'); // pzopt: loops=E11
         b.append(" flags="); // pzopt: loops=E11
         for (zombie.iso.SpriteDetails.IsoFlagType flag : zombie.iso.SpriteDetails.IsoFlagType.values()) if (s.has(flag)) b.append(flag.name()).append(','); // pzopt: loops=E11
         out[i] = b.toString(); // pzopt: loops=E11
      } // pzopt: loops=E11
      return out; // pzopt: loops=E11
   } // pzopt: loops=E11

   /**
    * pzopt: loops=E11. The part of the game's recalculation that changes flags, done as the game does it: its RecalcProperties of the square (a square's
    * properties can be stale before the story: vegitation, canBeRemoved, canBeCut found missing in the build 46 check), and RecalcPropertiesIfNeeded of the
    * 26 around (ReCalculateAll(true, a) asks it of each; in a loaded chunk a square stays dirty after a recompute, so that recomputes). True when every
    * flag came out as it was: then the pair recalculation has nothing new to read. Otherwise the caller goes the game's way (a second recompute gives the same).
    */
   private static boolean pzoptQuiet(IsoGridSquare sq) { // pzopt: loops=E11
      long[] before = pzoptFlags(sq); // pzopt: loops=E11
      sq.RecalcProperties(); // pzopt: loops=E11
      long[] after = pzoptFlags(sq); // pzopt: loops=E11
      if (before[0] != after[0] || before[1] != after[1]) return false; // pzopt: loops=E11
      for (int i = 0; i < 27; i++) { // pzopt: loops=E11
         if (i == 13) continue; // pzopt: loops=E11, the square itself
         IsoGridSquare s = sq.getCell().getGridSquare(sq.x + i % 3 - 1, sq.y + i / 3 % 3 - 1, sq.z + i / 9 - 1); // pzopt: loops=E11
         if (s == null) continue; // pzopt: loops=E11
         long[] was = pzoptFlags(s); // pzopt: loops=E11
         s.RecalcPropertiesIfNeeded(); // pzopt: loops=E11, as the game's ReCalculateAll(true, s) does first
         long[] now = pzoptFlags(s); // pzopt: loops=E11
         if (was[0] != now[0] || was[1] != now[1]) return false; // pzopt: loops=E11
      } // pzopt: loops=E11
      return true; // pzopt: loops=E11
   }

   private static long[] pzoptFlags(IsoGridSquare sq) { // pzopt: loops=E11, the square's IsoFlagType set (114 values) as two words
      long[] out = new long[2]; // pzopt: loops=E11
      for (zombie.iso.SpriteDetails.IsoFlagType flag : zombie.iso.SpriteDetails.IsoFlagType.values()) { // pzopt: loops=E11
         if (sq.has(flag)) out[flag.ordinal() >> 6] |= 1L << (flag.ordinal() & 63); // pzopt: loops=E11
      } // pzopt: loops=E11
      return out; // pzopt: loops=E11
   }

   /** pzopt: loops=E11: did a square next to (dx, dy) of the area give something up earlier in this pass? Its recalculation set only some of the pairs through it. */
   private static boolean pzoptNeighbourGave(boolean[] gave, int w, int h, int dx, int dy) { // pzopt: loops=E11
      for (int ax = Math.max(0, dx - 1); ax <= Math.min(w - 1, dx + 1); ax++) { // pzopt: loops=E11
         for (int ay = Math.max(0, dy - 1); ay <= Math.min(h - 1, dy + 1); ay++) { // pzopt: loops=E11
            if (gave[ax * h + ay]) return true; // pzopt: loops=E11
         } // pzopt: loops=E11
      } // pzopt: loops=E11
      return false; // pzopt: loops=E11
   } // pzopt: loops=E11

   public void cleanAreaForStory(RandomizedZoneStoryBase rzs, Zone zone) {
      int x = zone.pickedXForZoneStory - rzs.minZoneWidth / 2 - 1;
      int y = zone.pickedYForZoneStory - rzs.minZoneHeight / 2 - 1;
      int x2 = zone.pickedXForZoneStory + rzs.minZoneWidth / 2 + 1;
      int y2 = zone.pickedYForZoneStory + rzs.minZoneHeight / 2 + 1;
      boolean[] pzoptGave = new boolean[Math.max(0, (x2 - x) * (y2 - y))]; // pzopt: loops=E11, squares of the area that gave something up so far

      for (int xDel = x; xDel < x2; xDel++) {
         for (int yDel = y; yDel < y2; yDel++) {
            IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(xDel, yDel, zone.z);
            if (sq != null) {
               sq.removeBlood(false, false);
               int pzoptCount = sq.getObjects().size() + sq.getSpecialObjects().size() + sq.getStaticMovingObjects().size(); // pzopt: loops=E11

               for (int i = sq.getObjects().size() - 1; i >= 0; i--) {
                  IsoObject obj = sq.getObjects().get(i);
                  if (sq.getFloor() != obj) {
                     if (obj.getSprite() != null && obj.getSprite().getName() != null && obj.getSprite().getName().contains("vegetation")) {
                        sq.RemoveTileObject(obj);
                     }

                     if (obj.getSprite() != null && obj.getSprite().getProperties() != null && obj.getSprite().getProperties().get("tree") != null) {
                        sq.RemoveTileObject(obj);
                     }
                  }
               }

               for (int i = sq.getSpecialObjects().size() - 1; i >= 0; i--) {
                  IsoObject obj = sq.getSpecialObjects().get(i);
                  sq.RemoveTileObject(obj);
               }

               for (int i = sq.getStaticMovingObjects().size() - 1; i >= 0; i--) {
                  if (sq.getStaticMovingObjects().get(i) instanceof IsoDeadBody deadBody) {
                     sq.removeCorpse(deadBody, false);
                  }
               }

               boolean pzoptKept = pzoptCount == sq.getObjects().size() + sq.getSpecialObjects().size() + sq.getStaticMovingObjects().size(); // pzopt: loops=E11
               if (!pzoptKept) pzoptGave[(xDel - x) * (y2 - y) + yDel - y] = true; // pzopt: loops=E11
               if (pzopt.LoopAb.on(pzopt.LoopAb.I_E11) && pzoptKept && !pzoptNeighbourGave(pzoptGave, x2 - x, y2 - y, xDel - x, yDel - y) && pzoptQuiet(sq)) { // pzopt: loops=E11, nothing was taken away here nor next to it, and its properties are as they were: what is known of the square still holds
                  if (pzopt.LoopCheck.ON) pzoptCheckClean(sq); // pzopt: devLoopCheck
                  continue; // pzopt: loops=E11
               } // pzopt: loops=E11
               sq.RecalcProperties();
               sq.RecalcAllWithNeighbours(true);
            }
         }
      }
   }

   public static void cleanSquareForStory(IsoGridSquare sq) {
      if (sq != null) {
         sq.removeBlood(false, false);

         for (int i = sq.getObjects().size() - 1; i >= 0; i--) {
            IsoObject obj = sq.getObjects().get(i);
            if (sq.getFloor() != obj && obj.getSprite() != null && obj.getSprite().getProperties() != null && obj.getSprite().getName() != null) {
               sq.RemoveTileObject(obj);
            }
         }

         for (int i = sq.getSpecialObjects().size() - 1; i >= 0; i--) {
            IsoObject obj = sq.getSpecialObjects().get(i);
            sq.RemoveTileObject(obj);
         }

         for (int i = sq.getStaticMovingObjects().size() - 1; i >= 0; i--) {
            if (sq.getStaticMovingObjects().get(i) instanceof IsoDeadBody deadBody) {
               sq.removeCorpse(deadBody, false);
            }
         }

         sq.RecalcProperties();
         sq.RecalcAllWithNeighbours(true);
      }
   }

   public int getMinimumWidth() {
      return this.minZoneWidth;
   }

   public int getMinimumHeight() {
      return this.minZoneHeight;
   }

   public enum ZoneType {
      Forest,
      Beach,
      Lake,
      Baseball,
      MusicFestStage,
      MusicFest,
      NewsStory,
      Duke,
      FrankHemingway,
      KirstyKormick,
      SirTwiggy,
      JackieJaye;
   }
}
