package zombie.iso.areas.isoregion.data;

import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import zombie.UsedFromLua;
import zombie.characters.IsoGameCharacter.Location;
import zombie.core.math.PZMath;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.iso.areas.isoregion.IsoRegions;
import zombie.iso.areas.isoregion.regions.IsoChunkRegion;
import zombie.iso.areas.isoregion.regions.IsoWorldRegion;

@UsedFromLua
public final class DataChunk {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.areas.isoregion.data.DataChunk"); // pzopt
   }

   private final DataCell cell;
   private final int hashId;
   private final int chunkX;
   private final int chunkY;
   private int highestZ;
   boolean pzoptDirty; // pzopt: loops=C15, in the root's list of dirty chunks
   private long lastUpdateStamp;
   private final boolean[] activeZLayers = new boolean[32];
   private final boolean[] dirtyZLayers = new boolean[32];
   private byte[] squareFlags;
   private byte[] regionIds;
   private final ArrayList<ArrayList<IsoChunkRegion>> chunkRegions = new ArrayList<>(32);
   private static byte selectedFlags;
   static final HashSet<IsoWorldRegion> tempWorldRegions = new HashSet<>();
   private static final ArrayDeque<DataSquarePos> tmpSquares = new ArrayDeque<>();
   private static final HashSet<Integer> tmpLinkedChunks = new HashSet<>();
   private static final boolean[] exploredPositions = new boolean[64];
   private static IsoChunkRegion lastCurRegion;
   private static IsoChunkRegion lastOtherRegionFullConnect;
   private static ArrayList<IsoChunkRegion> oldList = new ArrayList<>();
   private static final ArrayDeque<IsoChunkRegion> chunkQueue = new ArrayDeque<>();

   DataChunk(int chunkX, int chunkY, DataCell cell, int chunkID) {
      this.cell = cell;
      this.hashId = chunkID < 0 ? IsoRegions.hash(chunkX, chunkY) : chunkID;
      this.chunkX = chunkX;
      this.chunkY = chunkY;

      for (int i = 0; i < 32; i++) {
         this.chunkRegions.add(new ArrayList<>());
      }
   }

   int getHashId() {
      return this.hashId;
   }

   public int getChunkX() {
      return this.chunkX;
   }

   public int getChunkY() {
      return this.chunkY;
   }

   public int getCellX() {
      return PZMath.fastfloor(this.getChunkX() / 32.0F);
   }

   public int getCellY() {
      return PZMath.fastfloor(this.getChunkY() / 32.0F);
   }

   ArrayList<IsoChunkRegion> getChunkRegions(int z) {
      return this.chunkRegions.get(z);
   }

   public long getLastUpdateStamp() {
      return this.lastUpdateStamp;
   }

   public void setLastUpdateStamp(long lastUpdateStamp) {
      this.lastUpdateStamp = lastUpdateStamp;
   }

   private boolean isDirty(int z) {
      return this.activeZLayers[z] ? this.dirtyZLayers[z] : false;
   }

   private void setDirty(int z) {
      if (this.activeZLayers[z]) {
         this.dirtyZLayers[z] = true;
         this.cell.dataRoot.EnqueueDirtyDataChunk(this);
      }
   }

   public void setDirtyAllActive() {
      boolean queued = false;

      for (int z = 0; z < 32; z++) {
         if (this.activeZLayers[z]) {
            this.dirtyZLayers[z] = true;
            if (!queued) {
               this.cell.dataRoot.EnqueueDirtyDataChunk(this);
               queued = true;
            }
         }
      }
   }

   void unsetDirtyAll() {
      Arrays.fill(this.dirtyZLayers, false);
   }

   private boolean validCoords(int x, int y, int z) {
      return x >= 0 && x < 8 && y >= 0 && y < 8 && z >= 0 && z < this.highestZ + 1;
   }

   private int getCoord1D(int x, int y, int z) {
      return z * 8 * 8 + y * 8 + x;
   }

   public byte getSquare(int x, int y, int z) {
      return this.getSquare(x, y, z, false);
   }

   public byte getSquare(int x, int y, int z, boolean ignoreCoordCheck) {
      if (this.squareFlags != null && (ignoreCoordCheck || this.validCoords(x, y, z))) {
         return this.activeZLayers[z] ? this.squareFlags[this.getCoord1D(x, y, z)] : -1;
      } else {
         return -1;
      }
   }

   private byte setOrAddSquare(int x, int y, int z, byte flags) {
      return this.setOrAddSquare(x, y, z, flags, false);
   }

   byte setOrAddSquare(int x, int y, int z, byte flags, boolean ignoreCoordCheck) {
      if (!ignoreCoordCheck && !this.validCoords(x, y, z)) {
         return -1;
      }

      this.ensureSquares(z);
      int id = this.getCoord1D(x, y, z);
      if (this.squareFlags[id] != flags) {
         this.setDirty(z);
      }

      this.squareFlags[id] = flags;
      return flags;
   }

   private void ensureSquares(int zlayer) {
      if (zlayer >= 0 && zlayer < 32) {
         if (!this.activeZLayers[zlayer]) {
            this.ensureSquareArray(zlayer);
            this.activeZLayers[zlayer] = true;
            if (zlayer > this.highestZ) {
               this.highestZ = zlayer;
            }

            if (pzopt.LoopAb.on(pzopt.LoopAb.I_D25)) { // pzopt: loops=D25
               Arrays.fill(this.squareFlags, zlayer * 64, zlayer * 64 + 64, (byte)(zlayer == 0 ? 16 : 0)); // pzopt: loops=D25
               return; // pzopt: loops=D25
            } // pzopt: loops=D25
            for (int y = 0; y < 8; y++) {
               for (int x = 0; x < 8; x++) {
                  int index = this.getCoord1D(x, y, zlayer);
                  this.squareFlags[index] = (byte)(zlayer == 0 ? 16 : 0);
               }
            }
         }
      }
   }

   private void ensureSquareArray(int zlayer) {
      int squareArraySize = (zlayer + 1) * 8 * 8;
      if (this.squareFlags == null || this.squareFlags.length < squareArraySize) {
         byte[] oldArray = this.squareFlags;
         byte[] oldRegions = this.regionIds;
         if (oldArray != null && pzopt.LoopAb.on(pzopt.LoopAb.I_D25)) { // pzopt: loops=D25
            this.squareFlags = Arrays.copyOf(oldArray, squareArraySize); // pzopt: loops=D25
            this.regionIds = Arrays.copyOf(oldRegions, squareArraySize); // pzopt: loops=D25
            return; // pzopt: loops=D25
         } // pzopt: loops=D25
         this.squareFlags = new byte[squareArraySize];
         this.regionIds = new byte[squareArraySize];
         if (oldArray != null) {
            for (int i = 0; i < oldArray.length; i++) {
               this.squareFlags[i] = oldArray[i];
               this.regionIds[i] = oldRegions[i];
            }
         }
      }
   }

   public void save(ByteBuffer bb) {
      try {
         int startPos = bb.position();
         bb.putInt(0);
         bb.putInt(this.highestZ);
         int maxBytes = (this.highestZ + 1) * 8 * 8;
         bb.putInt(maxBytes);

         boolean pzoptBulk = pzopt.LoopAb.on(pzopt.LoopAb.I_D25) && this.squareFlags.length >= maxBytes && bb.remaining() >= maxBytes; // pzopt: loops=D25
         if (pzoptBulk) bb.put(this.squareFlags, 0, maxBytes); // pzopt: loops=D25
         for (int i = 0; !pzoptBulk && i < maxBytes; i++) { // pzopt: loops=D25
            bb.put(this.squareFlags[i]);
         }

         int endPos = bb.position();
         bb.position(startPos);
         bb.putInt(endPos - startPos);
         bb.position(endPos);
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }
   }

   public void load(ByteBuffer bb, int worldVersion, boolean readLength) {
      try {
         if (readLength) {
            bb.getInt();
         }

         this.highestZ = bb.getInt();

         for (int z = this.highestZ; z >= 0; z--) {
            this.ensureSquares(z);
         }

         int maxBytes = bb.getInt();

         boolean pzoptBulk = pzopt.LoopAb.on(pzopt.LoopAb.I_D25) && maxBytes > 0 && this.squareFlags.length >= maxBytes && bb.remaining() >= maxBytes; // pzopt: loops=D25
         if (pzoptBulk) bb.get(this.squareFlags, 0, maxBytes); // pzopt: loops=D25
         for (int i = 0; !pzoptBulk && i < maxBytes; i++) { // pzopt: loops=D25
            this.squareFlags[i] = bb.get();
         }
      } catch (Exception e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }
   }

   public void setSelectedFlags(int x, int y, int z) {
      if (z >= 0 && z <= this.highestZ) {
         selectedFlags = this.squareFlags[this.getCoord1D(x, y, z)];
      } else {
         selectedFlags = -1;
      }
   }

   public boolean selectedHasFlags(byte flags) {
      return (selectedFlags & flags) == flags;
   }

   private boolean squareHasFlags(int x, int y, int z, byte flags) {
      return this.squareHasFlags(this.getCoord1D(x, y, z), flags);
   }

   private boolean squareHasFlags(int coord1D, byte flags) {
      int f = this.squareFlags[coord1D];
      return (f & flags) == flags;
   }

   public byte squareGetFlags(int x, int y, int z) {
      return this.squareGetFlags(this.getCoord1D(x, y, z));
   }

   private byte squareGetFlags(int coord1D) {
      return this.squareFlags[coord1D];
   }

   private void squareAddFlags(int x, int y, int z, byte flags) {
      this.squareAddFlags(this.getCoord1D(x, y, z), flags);
   }

   private void squareAddFlags(int coord1D, byte flags) {
      this.squareFlags[coord1D] |= flags; // pzopt: decompiler fix, one array read as in the jar
   }

   private void squareRemoveFlags(int x, int y, int z, byte flags) {
      this.squareRemoveFlags(this.getCoord1D(x, y, z), flags);
   }

   private void squareRemoveFlags(int coord1D, byte flags) {
      this.squareFlags[coord1D] ^= flags; // pzopt: decompiler fix, one array read as in the jar
   }

   private boolean squareCanConnect(int x, int y, int z, byte dir) {
      return this.squareCanConnect(this.getCoord1D(x, y, z), z, dir);
   }

   private boolean squareCanConnect(int coord1D, int z, byte dir) {
      if (z >= 0 && z < this.highestZ + 1) {
         if (dir == 0) {
            return !this.squareHasFlags(coord1D, (byte)1);
         }

         if (dir == 1) {
            return !this.squareHasFlags(coord1D, (byte)2);
         }

         if (dir == 2) {
            return true;
         }

         if (dir == 3) {
            return true;
         }

         if (dir == 4) {
            return !this.squareHasFlags(coord1D, (byte)64);
         }

         if (dir == 5) {
            return !this.squareHasFlags(coord1D, (byte)16);
         }
      }

      return false;
   }

   public IsoChunkRegion getIsoChunkRegion(int x, int y, int z) {
      return this.getIsoChunkRegion(this.getCoord1D(x, y, z), z);
   }

   private IsoChunkRegion getIsoChunkRegion(int coord1D, int z) {
      if (z >= 0 && z < this.highestZ + 1) {
         byte id = this.regionIds[coord1D];
         if (id >= 0 && id < this.chunkRegions.get(z).size()) {
            return this.chunkRegions.get(z).get(id);
         }
      }

      return null;
   }

   public void setRegion(int x, int y, int z, byte regionIndex) {
      this.regionIds[this.getCoord1D(x, y, z)] = regionIndex;
   }

   void clearBuildingDefs(ArrayList<Location> changedCells) {
      tempWorldRegions.clear();

      for (int z = 0; z <= this.highestZ; z++) {
         if (this.dirtyZLayers[z] && this.activeZLayers[z]) {
            ArrayList<IsoChunkRegion> zRegions = this.chunkRegions.get(z);

            for (int i = zRegions.size() - 1; i >= 0; i--) {
               IsoChunkRegion isoChunkRegion = zRegions.get(i);
               IsoWorldRegion isoWorldRegion = isoChunkRegion.getIsoWorldRegion();
               this.clearBuildingDefs(isoWorldRegion, changedCells, tempWorldRegions);
            }
         }
      }
   }

   void clearBuildingDefs(IsoWorldRegion isoWorldRegion, ArrayList<Location> changedCells, HashSet<IsoWorldRegion> done) {
      if (pzopt.LoopAb.R6 && pzopt.LoopAb.on(pzopt.LoopAb.I_R6)) { // pzopt: loops=R6
         this.pzoptClearBuildingDefs(isoWorldRegion, changedCells, done); // pzopt: loops=R6
         return; // pzopt: loops=R6
      } // pzopt: loops=R6

      if (!done.contains(isoWorldRegion)) {
         done.add(isoWorldRegion);
         isoWorldRegion.clearBuildingDef(changedCells);

         for (IsoWorldRegion isoWorldRegion1 : isoWorldRegion.getNeighbors()) {
            this.clearBuildingDefs(isoWorldRegion1, changedCells, done);
         }
      }
   }

   private static final ArrayList<IsoWorldRegion> pzoptStack = new ArrayList<>(); // pzopt: loops=R6, region thread only (as tempWorldRegions)

   /**
    * pzopt: loops=R6. clearBuildingDefs without the recursion: its depth is the length of the longest chain of
    * neighbouring world regions, which grows with the loaded world (a StackOverflowError on the region thread would end
    * its updates). Pre-order with a stack of the neighbours pushed last-first visits the regions in the recursion's
    * order (a region popped a second time is skipped as the recursion's done test skips it), so changedCells gets the
    * same cells in the same order. Not faster (rules: an explicit stack costs 1.1-1.3x over the recursion).
    */
   private void pzoptClearBuildingDefs(IsoWorldRegion start, ArrayList<Location> changedCells, HashSet<IsoWorldRegion> done) { // pzopt: loops=R6
      ArrayList<IsoWorldRegion> stack = pzoptStack; // pzopt: loops=R6
      int base = stack.size(); // pzopt: loops=R6, 0 unless a region's clearBuildingDef came back here
      stack.add(start); // pzopt: loops=R6
      while (stack.size() > base) { // pzopt: loops=R6
         IsoWorldRegion region = stack.remove(stack.size() - 1); // pzopt: loops=R6
         if (!done.add(region)) continue; // pzopt: loops=R6
         region.clearBuildingDef(changedCells); // pzopt: loops=R6
         ArrayList<IsoWorldRegion> neighbours = region.getNeighbors(); // pzopt: loops=R6
         for (int i = neighbours.size() - 1; i >= 0; i--) stack.add(neighbours.get(i)); // pzopt: loops=R6
      } // pzopt: loops=R6
   }

   void recalculate() {
      for (int z = 0; z <= this.highestZ; z++) {
         if (this.dirtyZLayers[z] && this.activeZLayers[z]) {
            this.recalculate(z);
         }
      }
   }

   private void recalculate(int z) {
      ArrayList<IsoChunkRegion> zRegions = this.chunkRegions.get(z);

      for (int i = zRegions.size() - 1; i >= 0; i--) {
         IsoChunkRegion isoChunkRegion = zRegions.get(i);
         IsoWorldRegion mr = isoChunkRegion.unlinkFromIsoWorldRegion();
         if (mr != null && mr.size() <= 0) {
            this.cell.dataRoot.regionManager.releaseIsoWorldRegion(mr);
         }

         this.cell.dataRoot.regionManager.releaseIsoChunkRegion(isoChunkRegion);
         zRegions.remove(i);
      }

      zRegions.clear();
      int zBlockSize = 64;
      Arrays.fill(this.regionIds, z * 64, z * 64 + 64, (byte)-1);

      for (int y = 0; y < 8; y++) {
         for (int x = 0; x < 8; x++) {
            if (this.regionIds[this.getCoord1D(x, y, z)] == -1) {
               IsoChunkRegion var6 = this.floodFill(x, y, z);
            }
         }
      }
   }

   private static final byte[] PZOPT_FILL = new byte[64]; // pzopt: loops=D17

   /** pzopt: loops=D17, the game's breadth-first fill over square numbers: the visited squares and the linked regions (at most 64 a level) are bits, the queue holds each square once. */
   private IsoChunkRegion pzoptFloodFill(IsoChunkRegion region, byte regionIndex, int sx, int sy, int z) { // pzopt: loops=D17
      byte[] queue = PZOPT_FILL; // pzopt: loops=D17
      byte[] ids = this.regionIds; // pzopt: loops=D17
      ArrayList<IsoChunkRegion> regions = this.chunkRegions.get(z); // pzopt: loops=D17
      int base = z * 64, head = 0, tail = 0; // pzopt: loops=D17
      long explored = 1L << (sy * 8 + sx), linked = 0L; // pzopt: loops=D17
      queue[tail++] = (byte)(sy * 8 + sx); // pzopt: loops=D17
      while (head < tail) { // pzopt: loops=D17
         int at = queue[head++]; // pzopt: loops=D17
         int coord = base + at; // pzopt: loops=D17
         if (ids[coord] != -1) continue; // pzopt: loops=D17
         ids[coord] = regionIndex; // pzopt: loops=D17
         region.addSquareCount(); // pzopt: loops=D17
         int x = at & 7, y = at >> 3; // pzopt: loops=D17
         for (byte dir = 0; dir < 4; dir++) { // pzopt: loops=D17
            boolean inside = dir == 0 ? y > 0 : dir == 1 ? x > 0 : dir == 2 ? y < 7 : x < 7; // pzopt: loops=D17
            if (!inside) { // pzopt: loops=D17
               if (this.squareCanConnect(coord, z, dir)) region.addChunkBorderSquaresCnt(); // pzopt: loops=D17
               continue; // pzopt: loops=D17
            } // pzopt: loops=D17
            int n = dir == 0 ? at - 8 : dir == 1 ? at - 1 : dir == 2 ? at + 8 : at + 1; // pzopt: loops=D17
            if ((explored >>> n & 1L) != 0L) continue; // pzopt: loops=D17
            if (this.squareCanConnect(coord, z, dir) && this.squareCanConnect(base + n, z, IsoRegions.GetOppositeDir(dir))) { // pzopt: loops=D17
               if (ids[base + n] == -1) { // pzopt: loops=D17
                  queue[tail++] = (byte)n; // pzopt: loops=D17
                  explored |= 1L << n; // pzopt: loops=D17
               } // pzopt: loops=D17
               continue; // pzopt: loops=D17
            } // pzopt: loops=D17
            int id = ids[base + n]; // pzopt: loops=D17
            if (id < 0 || id >= regions.size() || id == regionIndex) continue; // pzopt: loops=D17
            if ((linked >>> id & 1L) == 0L) { // pzopt: loops=D17
               IsoChunkRegion nc = regions.get(id); // pzopt: loops=D17
               region.addNeighbor(nc); // pzopt: loops=D17
               nc.addNeighbor(region); // pzopt: loops=D17
               linked |= 1L << id; // pzopt: loops=D17
            } // pzopt: loops=D17
            explored |= 1L << n; // pzopt: loops=D17
         } // pzopt: loops=D17
      } // pzopt: loops=D17
      return region; // pzopt: loops=D17
   } // pzopt: loops=D17

   private IsoChunkRegion floodFill(int x, int y, int z) {
      IsoChunkRegion region = this.cell.dataRoot.regionManager.allocIsoChunkRegion(this, z);
      byte regionIndex = (byte)this.chunkRegions.get(z).size();
      this.chunkRegions.get(z).add(region);
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D17)) return this.pzoptFloodFill(region, regionIndex, x, y, z); // pzopt: loops=D17
      this.clearExploredPositions();
      tmpSquares.clear();
      tmpLinkedChunks.clear();
      tmpSquares.add(DataSquarePos.alloc(x, y, z));

      DataSquarePos dsPos;
      while ((dsPos = tmpSquares.poll()) != null) {
         int coord1D = this.getCoord1D(dsPos.x, dsPos.y, dsPos.z);
         this.setExploredPosition(coord1D, dsPos.z);
         if (this.regionIds[coord1D] == -1) {
            this.regionIds[coord1D] = regionIndex;
            region.addSquareCount();

            for (byte dir = 0; dir < 4; dir++) {
               DataSquarePos neighbor = this.getNeighbor(dsPos, dir);
               if (neighbor != null) {
                  int neighborCoord1D = this.getCoord1D(neighbor.x, neighbor.y, neighbor.z);
                  if (this.isExploredPosition(neighborCoord1D, neighbor.z)) {
                     DataSquarePos.release(neighbor);
                  } else {
                     if (this.squareCanConnect(coord1D, dsPos.z, dir) && this.squareCanConnect(neighborCoord1D, neighbor.z, IsoRegions.GetOppositeDir(dir))) {
                        if (this.regionIds[neighborCoord1D] == -1) {
                           tmpSquares.add(neighbor);
                           this.setExploredPosition(neighborCoord1D, neighbor.z);
                           continue;
                        }
                     } else {
                        IsoChunkRegion nc = this.getIsoChunkRegion(neighborCoord1D, neighbor.z);
                        if (nc != null && nc != region) {
                           if (!tmpLinkedChunks.contains(nc.getID())) {
                              region.addNeighbor(nc);
                              nc.addNeighbor(region);
                              tmpLinkedChunks.add(nc.getID());
                           }

                           this.setExploredPosition(neighborCoord1D, neighbor.z);
                           DataSquarePos.release(neighbor);
                           continue;
                        }
                     }

                     DataSquarePos.release(neighbor);
                  }
               } else if (this.squareCanConnect(coord1D, dsPos.z, dir)) {
                  region.addChunkBorderSquaresCnt();
               }
            }
         }
      }

      return region;
   }

   private boolean isExploredPosition(int coord1D, int z) {
      int index = coord1D - z * 8 * 8;
      return exploredPositions[index];
   }

   private void setExploredPosition(int coord1D, int z) {
      int index = coord1D - z * 8 * 8;
      exploredPositions[index] = true;
   }

   private void clearExploredPositions() {
      Arrays.fill(exploredPositions, false);
   }

   private DataSquarePos getNeighbor(DataSquarePos pos, byte dir) {
      int tmpx = pos.x;
      int tmpy = pos.y;
      if (dir == 1) {
         tmpx = pos.x - 1;
      } else if (dir == 3) {
         tmpx = pos.x + 1;
      }

      if (dir == 0) {
         tmpy = pos.y - 1;
      } else if (dir == 2) {
         tmpy = pos.y + 1;
      }

      return tmpx >= 0 && tmpx < 8 && tmpy >= 0 && tmpy < 8 ? DataSquarePos.alloc(tmpx, tmpy, pos.z) : null;
   }

   void link(DataChunk n, DataChunk w, DataChunk s, DataChunk e) {
      for (int z = 0; z <= this.highestZ; z++) {
         if (this.dirtyZLayers[z] && this.activeZLayers[z]) {
            this.linkRegionsOnSide(z, n, (byte)0);
            this.linkRegionsOnSide(z, w, (byte)1);
            this.linkRegionsOnSide(z, s, (byte)2);
            this.linkRegionsOnSide(z, e, (byte)3);
         }
      }
   }

   private void linkRegionsOnSide(int z, DataChunk opposite, byte dir) {
      int xStart;
      int xMax;
      int yStart;
      int yMax;
      if (dir != 0 && dir != 2) {
         xStart = dir == 1 ? 0 : 7;
         xMax = xStart + 1;
         yStart = 0;
         yMax = 8;
      } else {
         xStart = 0;
         xMax = 8;
         yStart = dir == 0 ? 0 : 7;
         yMax = yStart + 1;
      }

      if (opposite != null && opposite.isDirty(z)) {
         opposite.resetEnclosedSide(z, IsoRegions.GetOppositeDir(dir));
      }

      lastCurRegion = null;
      lastOtherRegionFullConnect = null;

      for (int y = yStart; y < yMax; y++) {
         for (int x = xStart; x < xMax; x++) {
            int xOther;
            int yOther;
            if (dir != 0 && dir != 2) {
               xOther = dir == 1 ? 7 : 0;
               yOther = y;
            } else {
               xOther = x;
               yOther = dir == 0 ? 7 : 0;
            }

            int coord1d = this.getCoord1D(x, y, z);
            int otherCoord1d = this.getCoord1D(xOther, yOther, z);
            IsoChunkRegion curRegion = this.getIsoChunkRegion(coord1d, z);
            IsoChunkRegion otherRegion = opposite != null ? opposite.getIsoChunkRegion(otherCoord1d, z) : null;
            if (curRegion == null) {
               IsoRegions.warn("ds.getRegion()==null, shouldnt happen at this point.");
            } else {
               if (lastCurRegion != null && lastCurRegion != curRegion) {
                  lastOtherRegionFullConnect = null;
               }

               if (lastCurRegion == null || lastCurRegion != curRegion || otherRegion == null || lastOtherRegionFullConnect != otherRegion) {
                  if (opposite != null && otherRegion != null) {
                     if (this.squareCanConnect(coord1d, z, dir) && opposite.squareCanConnect(otherCoord1d, z, IsoRegions.GetOppositeDir(dir))) {
                        curRegion.addConnectedNeighbor(otherRegion);
                        otherRegion.addConnectedNeighbor(curRegion);
                        curRegion.addNeighbor(otherRegion);
                        otherRegion.addNeighbor(curRegion);
                        if (!otherRegion.getIsEnclosed()) {
                           otherRegion.setEnclosed(IsoRegions.GetOppositeDir(dir), true);
                        }

                        lastOtherRegionFullConnect = otherRegion;
                     } else {
                        curRegion.addNeighbor(otherRegion);
                        otherRegion.addNeighbor(curRegion);
                        if (!otherRegion.getIsEnclosed()) {
                           otherRegion.setEnclosed(IsoRegions.GetOppositeDir(dir), true);
                        }

                        lastOtherRegionFullConnect = null;
                     }
                  } else if (this.squareCanConnect(coord1d, z, dir)) {
                     curRegion.setEnclosed(dir, false);
                  }

                  lastCurRegion = curRegion;
               }
            }
         }
      }
   }

   private void resetEnclosedSide(int z, byte dir) {
      ArrayList<IsoChunkRegion> regions = this.chunkRegions.get(z);

      for (int i = 0; i < regions.size(); i++) {
         IsoChunkRegion r = regions.get(i);
         if (r.getzLayer() == z) {
            r.setEnclosed(dir, true);
         }
      }
   }

   void interConnect() {
      for (int z = 0; z <= this.highestZ; z++) {
         if (this.dirtyZLayers[z] && this.activeZLayers[z]) {
            ArrayList<IsoChunkRegion> regionList = this.chunkRegions.get(z);

            for (int i = 0; i < regionList.size(); i++) {
               IsoChunkRegion region = regionList.get(i);
               if (region.getzLayer() == z && region.getIsoWorldRegion() == null) {
                  if (region.getConnectedNeighbors().isEmpty()) {
                     IsoWorldRegion ms = this.cell.dataRoot.regionManager.allocIsoWorldRegion();
                     this.cell.dataRoot.EnqueueDirtyIsoWorldRegion(ms);
                     ms.addIsoChunkRegion(region);
                  } else {
                     IsoChunkRegion neighbor = region.getConnectedNeighborWithLargestIsoWorldRegion();
                     if (neighbor == null) {
                        IsoWorldRegion ms = this.cell.dataRoot.regionManager.allocIsoWorldRegion();
                        this.cell.dataRoot.EnqueueDirtyIsoWorldRegion(ms);
                        this.floodFillExpandWorldRegion(region, ms);
                        DataRoot.floodFills++;
                     } else {
                        IsoWorldRegion largestWorldRegion = neighbor.getIsoWorldRegion();
                        oldList.clear();
                        oldList = largestWorldRegion.swapIsoChunkRegions(oldList);

                        for (int k = 0; k < oldList.size(); k++) {
                           IsoChunkRegion r = oldList.get(k);
                           r.setIsoWorldRegion(null);
                        }

                        this.cell.dataRoot.regionManager.releaseIsoWorldRegion(largestWorldRegion);
                        IsoWorldRegion target = this.cell.dataRoot.regionManager.allocIsoWorldRegion();
                        this.cell.dataRoot.EnqueueDirtyIsoWorldRegion(target);
                        this.floodFillExpandWorldRegion(region, target);

                        for (int k = 0; k < oldList.size(); k++) {
                           IsoChunkRegion r = oldList.get(k);
                           if (r.getIsoWorldRegion() == null) {
                              IsoWorldRegion mr = this.cell.dataRoot.regionManager.allocIsoWorldRegion();
                              this.cell.dataRoot.EnqueueDirtyIsoWorldRegion(mr);
                              this.floodFillExpandWorldRegion(r, mr);
                           }
                        }

                        DataRoot.floodFills++;
                     }
                  }
               }
            }
         }
      }
   }

   /** pzopt: loops=D16, the queue search is a flag on the region, the linked list of neighbours is walked. */
   private void pzoptFloodFillExpandWorldRegion(IsoChunkRegion start, IsoWorldRegion worldRegion) { // pzopt: loops=D16
      chunkQueue.add(start); // pzopt: loops=D16
      start.pzoptQueued = true; // pzopt: loops=D16
      IsoChunkRegion current; // pzopt: loops=D16
      while ((current = chunkQueue.poll()) != null) { // pzopt: loops=D16
         current.pzoptQueued = false; // pzopt: loops=D16
         worldRegion.addIsoChunkRegion(current); // pzopt: loops=D16
         for (IsoChunkRegion neighbor : current.getConnectedNeighbors()) { // pzopt: loops=D16
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D16, neighbor.pzoptQueued == chunkQueue.contains(neighbor)); // pzopt: loops=D16
            if (neighbor.pzoptQueued) continue; // pzopt: loops=D16
            IsoWorldRegion other = neighbor.getIsoWorldRegion(); // pzopt: loops=D16
            if (other == null) { // pzopt: loops=D16
               chunkQueue.add(neighbor); // pzopt: loops=D16
               neighbor.pzoptQueued = true; // pzopt: loops=D16
            } else if (other != worldRegion) { // pzopt: loops=D16
               worldRegion.merge(other); // pzopt: loops=D16
            } // pzopt: loops=D16
         } // pzopt: loops=D16
      } // pzopt: loops=D16
   } // pzopt: loops=D16

   private void floodFillExpandWorldRegion(IsoChunkRegion start, IsoWorldRegion worldRegion) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D16)) { // pzopt: loops=D16
         this.pzoptFloodFillExpandWorldRegion(start, worldRegion); // pzopt: loops=D16
         return; // pzopt: loops=D16
      } // pzopt: loops=D16
      chunkQueue.add(start);

      IsoChunkRegion current;
      while ((current = chunkQueue.poll()) != null) {
         worldRegion.addIsoChunkRegion(current);
         if (!current.getConnectedNeighbors().isEmpty()) {
            for (int i = 0; i < current.getConnectedNeighbors().size(); i++) {
               IsoChunkRegion neighbor = current.getConnectedNeighbors().get(i);
               if (!chunkQueue.contains(neighbor)) {
                  if (neighbor.getIsoWorldRegion() == null) {
                     chunkQueue.add(neighbor);
                  } else if (neighbor.getIsoWorldRegion() != worldRegion) {
                     worldRegion.merge(neighbor.getIsoWorldRegion());
                  }
               }
            }
         }
      }
   }

   /** pzopt: loops=N17, the same columns in the same order and the same isEnclosed questions (they tidy the regions), with the arrays read directly. */
   private void pzoptRecalcRoofs(int top) { // pzopt: loops=N17
      byte[] squares = this.squareFlags, ids = this.regionIds; // pzopt: loops=N17
      boolean[] active = this.activeZLayers; // pzopt: loops=N17
      for (int column = 0; column < 64; column++) { // pzopt: loops=N17
         boolean roof = active[top] && squares[top * 64 + column] > 0 && (squares[top * 64 + column] & 16) != 0; // pzopt: loops=N17
         for (int z = top - 1; z >= 0; z--) { // pzopt: loops=N17
            int at = z * 64 + column; // pzopt: loops=N17
            int flags = squares[at]; // pzopt: loops=N17
            ArrayList<IsoChunkRegion> regions = this.chunkRegions.get(z); // pzopt: loops=N17
            int id = ids[at]; // pzopt: loops=N17
            IsoChunkRegion region = id >= 0 && id < regions.size() ? regions.get(id) : null; // pzopt: loops=N17
            IsoWorldRegion world = region == null ? null : region.getIsoWorldRegion(); // pzopt: loops=N17
            boolean enclosed = world != null && world.isEnclosed(); // pzopt: loops=N17
            if (!enclosed && !(active[z] && flags > 0)) { // pzopt: loops=N17
               roof = false; // pzopt: loops=N17
               continue; // pzopt: loops=N17
            } // pzopt: loops=N17
            if (roof || (flags & 32) != 0) { // pzopt: loops=N17
               roof = region != null; // pzopt: loops=N17
               if (region != null) { // pzopt: loops=N17
                  region.addRoof(); // pzopt: loops=N17
                  if (world != null && !world.isEnclosed()) roof = false; // pzopt: loops=N17
               } // pzopt: loops=N17
            } // pzopt: loops=N17
            if (!roof) roof = (flags & 16) != 0; // pzopt: loops=N17
         } // pzopt: loops=N17
      } // pzopt: loops=N17
   } // pzopt: loops=N17

   void recalcRoofs() {
      if (this.highestZ >= 1) {
         for (int i = 0; i < this.chunkRegions.size(); i++) {
            for (int j = 0; j < this.chunkRegions.get(i).size(); j++) {
               IsoChunkRegion c = this.chunkRegions.get(i).get(j);
               c.resetRoofCnt();
            }
         }

         int z = this.highestZ;

         if (pzopt.LoopAb.on(pzopt.LoopAb.I_N17)) { // pzopt: loops=N17
            this.pzoptRecalcRoofs(z); // pzopt: loops=N17
            return; // pzopt: loops=N17
         } // pzopt: loops=N17
         for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
               byte flags = this.getSquare(x, y, z);
               boolean hasroof = false;
               if (flags > 0) {
                  hasroof = this.squareHasFlags(x, y, z, (byte)16);
               }

               if (z >= 1) {
                  for (int zz = z - 1; zz >= 0; zz--) {
                     flags = this.getSquare(x, y, zz);
                     IsoChunkRegion region = this.getIsoChunkRegion(x, y, zz);
                     IsoWorldRegion worldRegion = region == null ? null : region.getIsoWorldRegion();
                     boolean bEnclosedRegion = worldRegion != null && worldRegion.isEnclosed();
                     if (flags <= 0 && !bEnclosedRegion) {
                        hasroof = false;
                     } else {
                        hasroof = hasroof || this.squareHasFlags(x, y, zz, (byte)32);
                        if (hasroof) {
                           if (region != null) {
                              region.addRoof();
                              if (region.getIsoWorldRegion() != null && !region.getIsoWorldRegion().isEnclosed()) {
                                 hasroof = false;
                              }
                           } else {
                              hasroof = false;
                           }
                        }

                        if (!hasroof) {
                           hasroof = this.squareHasFlags(x, y, zz, (byte)16);
                        }
                     }
                  }
               }
            }
         }
      }
   }
}
