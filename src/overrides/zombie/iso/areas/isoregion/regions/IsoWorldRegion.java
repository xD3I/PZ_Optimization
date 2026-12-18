package zombie.iso.areas.isoregion.regions;

import java.util.ArrayList;
import java.util.List;
import zombie.UsedFromLua;
import zombie.characters.IsoGameCharacter.Location;
import zombie.core.Color;
import zombie.core.Core;
import zombie.iso.BuildingDef;
import zombie.iso.areas.isoregion.IsoRegions;
import zombie.iso.areas.isoregion.data.DataChunk;

@UsedFromLua
public final class IsoWorldRegion implements IWorldRegion {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.areas.isoregion.regions.IsoWorldRegion"); // pzopt
   }

   private final IsoRegionManager manager;
   private boolean isInPool;
   private int id;
   private Color color;
   private boolean enclosed = true;
   private ArrayList<IsoChunkRegion> isoChunkRegions = new ArrayList<>();
   private int squareSize;
   private int roofCnt;
   private boolean isDirtyEnclosed;
   private boolean isDirtyRoofed;
   private final ArrayList<IsoWorldRegion> neighbors = new ArrayList<>();
   private BuildingDef buildingDef;
   public boolean pzoptDirty; // pzopt: loops=C15, in the root's list of dirty regions
   private int pzoptSeen; // pzopt: loops=D17, the last linkNeighbors / merge whose list holds this region
   private int pzoptBack; // pzopt: loops=D17, the last linkNeighbors that entered itself here
   private static final java.util.concurrent.atomic.AtomicInteger PZOPT_TOKEN = new java.util.concurrent.atomic.AtomicInteger(); // pzopt: loops=D17
   static final Location tempLocation = new Location();

   public int getID() {
      return this.id;
   }

   public Color getColor() {
      return this.color;
   }

   public int size() {
      return this.isoChunkRegions.size();
   }

   @Override
   public int getSquareSize() {
      return this.squareSize;
   }

   protected boolean isInPool() {
      return this.isInPool;
   }

   protected IsoWorldRegion(IsoRegionManager manager) {
      this.manager = manager;
   }

   protected void init(int id) {
      this.isInPool = false;
      this.id = id;
      if (this.color == null) {
         this.color = this.manager.getColor();
      }

      this.squareSize = 0;
      this.roofCnt = 0;
      this.enclosed = true;
      this.isDirtyEnclosed = false;
      this.isDirtyRoofed = false;
   }

   protected IsoWorldRegion reset() {
      this.isInPool = true;
      this.id = -1;
      this.squareSize = 0;
      this.roofCnt = 0;
      this.enclosed = true;
      this.isDirtyRoofed = false;
      this.isDirtyEnclosed = false;
      this.unlinkNeighbors();
      if (!this.isoChunkRegions.isEmpty()) {
         if (Core.debug) {
            throw new RuntimeException("MasterRegion.reset Resetting master region which still has chunk regions");
         }

         IsoRegions.warn("MasterRegion.reset Resetting master region which still has chunk regions");

         for (int i = 0; i < this.isoChunkRegions.size(); i++) {
            IsoChunkRegion r = this.isoChunkRegions.get(i);
            r.setIsoWorldRegion(null);
         }

         this.isoChunkRegions.clear();
      }

      this.buildingDef = null;
      return this;
   }

   public void unlinkNeighbors() {
      for (int i = 0; i < this.neighbors.size(); i++) {
         IsoWorldRegion n = this.neighbors.get(i);
         n.removeNeighbor(this);
      }

      this.neighbors.clear();
   }

   /** pzopt: loops=D17, marks the regions of the neighbour list with a new number. */
   private int pzoptStamp() { // pzopt: loops=D17
      int token = PZOPT_TOKEN.incrementAndGet(); // pzopt: loops=D17
      for (int i = 0, n = this.neighbors.size(); i < n; i++) this.neighbors.get(i).pzoptSeen = token; // pzopt: loops=D17
      return token; // pzopt: loops=D17
   } // pzopt: loops=D17

   /** pzopt: loops=D17, addNeighbor with the list search answered by the mark. */
   private void pzoptAddNeighbor(IsoWorldRegion mr, int token) { // pzopt: loops=D17
      boolean listed = mr.pzoptSeen == token; // pzopt: loops=D17
      if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D17, listed == this.neighbors.contains(mr)); // pzopt: loops=D17
      if (!listed) { // pzopt: loops=D17
         mr.pzoptSeen = token; // pzopt: loops=D17
         this.neighbors.add(mr); // pzopt: loops=D17
      } // pzopt: loops=D17
   } // pzopt: loops=D17

   private void pzoptLinkNeighbors() { // pzopt: loops=D17
      int token = this.pzoptStamp(); // pzopt: loops=D17
      for (int i = 0; i < this.isoChunkRegions.size(); i++) { // pzopt: loops=D17
         for (IsoChunkRegion n : this.isoChunkRegions.get(i).getAllNeighbors()) { // pzopt: loops=D17
            IsoWorldRegion w = n.getIsoWorldRegion(); // pzopt: loops=D17
            if (w == null || w == this) continue; // pzopt: loops=D17
            this.pzoptAddNeighbor(w, token); // pzopt: loops=D17
            if (w.pzoptBack != token) { // pzopt: loops=D17
               w.pzoptBack = token; // pzopt: loops=D17
               w.addNeighbor(this); // pzopt: loops=D17
            } // pzopt: loops=D17
         } // pzopt: loops=D17
      } // pzopt: loops=D17
   } // pzopt: loops=D17

   public void linkNeighbors() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D17)) { // pzopt: loops=D17
         this.pzoptLinkNeighbors(); // pzopt: loops=D17
         return; // pzopt: loops=D17
      } // pzopt: loops=D17
      for (int i = 0; i < this.isoChunkRegions.size(); i++) {
         IsoChunkRegion c = this.isoChunkRegions.get(i);

         for (int j = 0; j < c.getAllNeighbors().size(); j++) {
            IsoChunkRegion n = c.getAllNeighbors().get(j);
            if (n.getIsoWorldRegion() != null && n.getIsoWorldRegion() != this) {
               this.addNeighbor(n.getIsoWorldRegion());
               n.getIsoWorldRegion().addNeighbor(this);
            }
         }
      }
   }

   private void addNeighbor(IsoWorldRegion mr) {
      if (!this.neighbors.contains(mr)) {
         this.neighbors.add(mr);
      }
   }

   private void removeNeighbor(IsoWorldRegion mr) {
      this.neighbors.remove(mr);
   }

   @Override
   public ArrayList<IsoWorldRegion> getNeighbors() {
      return this.neighbors;
   }

   @Override
   public ArrayList<IsoWorldRegion> getDebugConnectedNeighborCopy() {
      ArrayList<IsoWorldRegion> copy = new ArrayList<>();
      if (this.neighbors.isEmpty()) {
         return copy;
      }

      copy.addAll(this.neighbors);
      return copy;
   }

   @Override
   public boolean isFogMask() {
      return this.isEnclosed() && this.isFullyRoofed();
   }

   @Override
   public boolean isPlayerRoom() {
      return this.isFogMask();
   }

   @Override
   public boolean isFullyRoofed() {
      return this.roofCnt == this.squareSize;
   }

   public float getRoofedPercentage() {
      return this.squareSize == 0 ? 0.0F : (float)this.roofCnt / this.squareSize;
   }

   @Override
   public int getRoofCnt() {
      return this.roofCnt;
   }

   protected void addRoof() {
      this.roofCnt++;
      if (this.roofCnt > this.squareSize) {
         IsoRegions.warn("WorldRegion.addRoof roofCount exceed squareSize.");
         this.roofCnt = this.squareSize;
      }
   }

   protected void removeRoofs(int roofs) {
      if (roofs > 0) {
         this.roofCnt -= roofs;
         if (this.roofCnt < 0) {
            IsoRegions.warn("MasterRegion.removeRoofs Roofcount managed to get below zero.");
            this.roofCnt = 0;
         }
      }
   }

   public void addIsoChunkRegion(IsoChunkRegion region) {
      boolean pzoptListed; // pzopt: loops=D17, a region is in the list of exactly the world region it names
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D17)) { // pzopt: loops=D17
         pzoptListed = region.getIsoWorldRegion() == this; // pzopt: loops=D17
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D17, pzoptListed == this.isoChunkRegions.contains(region)); // pzopt: devLoopCheck
      } else pzoptListed = this.isoChunkRegions.contains(region); // pzopt: loops=D17
      if (!pzoptListed) { // pzopt: loops=D17
         if (pzopt.LoopAb.D17) region.pzoptWorldAt = this.isoChunkRegions.size(); // pzopt: loops=D17
         this.squareSize = this.squareSize + region.getSquareSize();
         this.roofCnt = this.roofCnt + region.getRoofCnt();
         this.isDirtyEnclosed = true;
         this.isoChunkRegions.add(region);
         region.setIsoWorldRegion(this);
      }
   }

   /** pzopt: loops=D17, the search starts where the region was added: earlier removals only moved it down. */
   private boolean pzoptRemove(IsoChunkRegion region) { // pzopt: loops=D17
      for (int i = Math.min(region.pzoptWorldAt, this.isoChunkRegions.size() - 1); i >= 0; i--) { // pzopt: loops=D17
         if (this.isoChunkRegions.get(i) == region) { // pzopt: loops=D17
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D17, this.isoChunkRegions.indexOf(region) == i); // pzopt: loops=D17
            this.isoChunkRegions.remove(i); // pzopt: loops=D17
            return true; // pzopt: loops=D17
         } // pzopt: loops=D17
      } // pzopt: loops=D17
      return this.isoChunkRegions.remove(region); // pzopt: loops=D17
   } // pzopt: loops=D17

   protected void removeIsoChunkRegion(IsoChunkRegion region) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_D17) ? this.pzoptRemove(region) : this.isoChunkRegions.remove(region)) { // pzopt: loops=D17
         this.squareSize = this.squareSize - region.getSquareSize();
         this.roofCnt = this.roofCnt - region.getRoofCnt();
         this.isDirtyEnclosed = true;
         region.setIsoWorldRegion(null);
      }
   }

   public boolean containsIsoChunkRegion(IsoChunkRegion region) {
      return this.isoChunkRegions.contains(region);
   }

   public ArrayList<IsoChunkRegion> swapIsoChunkRegions(ArrayList<IsoChunkRegion> newlist) {
      ArrayList<IsoChunkRegion> oldlist = this.isoChunkRegions;
      this.isoChunkRegions = newlist;
      return oldlist;
   }

   protected void resetSquareSize() {
      this.squareSize = 0;
   }

   protected void setDirtyEnclosed() {
      this.isDirtyEnclosed = true;
   }

   public boolean isEnclosed() {
      if (this.isDirtyEnclosed) {
         this.recalcEnclosed();
      }

      return this.enclosed;
   }

   private void recalcEnclosed() {
      this.isDirtyEnclosed = false;
      this.enclosed = true;

      for (int i = 0; i < this.isoChunkRegions.size(); i++) {
         IsoChunkRegion region = this.isoChunkRegions.get(i);
         if (!region.getIsEnclosed()) {
            this.enclosed = false;
         }
      }
   }

   public void merge(IsoWorldRegion other) {
      if (!other.isoChunkRegions.isEmpty()) {
         for (int i = other.isoChunkRegions.size() - 1; i >= 0; i--) {
            IsoChunkRegion c = other.isoChunkRegions.get(i);
            other.removeIsoChunkRegion(c);
            this.addIsoChunkRegion(c);
         }

         this.isDirtyEnclosed = true;
         other.isoChunkRegions.clear();
      }

      if (!other.neighbors.isEmpty()) {
         boolean pzoptMarks = pzopt.LoopAb.on(pzopt.LoopAb.I_D17); // pzopt: loops=D17
         int token = pzoptMarks ? this.pzoptStamp() : 0; // pzopt: loops=D17
         for (int i = 0; i < other.neighbors.size(); i++) {
            IsoWorldRegion otherNeighbor = other.neighbors.get(i);
            otherNeighbor.removeNeighbor(other);
            if (pzoptMarks) { // pzopt: loops=D17
               if (otherNeighbor == this) other.pzoptSeen = 0; // pzopt: loops=D17, it just left this list
               this.pzoptAddNeighbor(otherNeighbor, token); // pzopt: loops=D17
            } else // pzopt: loops=D17
            this.addNeighbor(otherNeighbor);
         }

         other.neighbors.clear();
      }

      this.manager.releaseIsoWorldRegion(other);
   }

   @Override
   public ArrayList<IsoChunkRegion> getDebugIsoChunkRegionCopy() {
      return new ArrayList<>(this.isoChunkRegions);
   }

   public int getCellX() {
      if (this.isoChunkRegions.isEmpty()) {
         throw new RuntimeException("isoChunkRegions is empty");
      }

      IsoChunkRegion chunkRegion = this.isoChunkRegions.getFirst();
      return chunkRegion.getDataChunk().getCellX();
   }

   public int getCellY() {
      if (this.isoChunkRegions.isEmpty()) {
         throw new RuntimeException("isoChunkRegions is empty");
      }

      IsoChunkRegion chunkRegion = this.isoChunkRegions.getFirst();
      return chunkRegion.getDataChunk().getCellY();
   }

   public void setBuildingDef(BuildingDef buildingDef) {
      this.buildingDef = buildingDef;
   }

   public BuildingDef getBuildingDef() {
      return this.buildingDef;
   }

   public void clearBuildingDef(ArrayList<Location> changedCells) {
      if (this.getBuildingDef() != null) {
         this.setBuildingDef(null);

         for (int i = 0; i < this.isoChunkRegions.size(); i++) {
            IsoChunkRegion chunkRegion = this.isoChunkRegions.get(i);
            DataChunk dataChunk = chunkRegion.getDataChunk();
            tempLocation.set(dataChunk.getCellX(), dataChunk.getCellY(), 0);
            if (!changedCells.contains(tempLocation)) {
               Location location = new Location(dataChunk.getCellX(), dataChunk.getCellY(), 0);
               changedCells.add(location);
            }
         }
      }
   }

   public List<IsoChunkRegion> getChunkRegions() {
      return this.isoChunkRegions;
   }
}
