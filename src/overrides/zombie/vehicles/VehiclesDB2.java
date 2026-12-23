package zombie.vehicles;

import gnu.trove.map.hash.TIntObjectHashMap;
import gnu.trove.set.hash.TIntHashSet;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import zombie.GameWindow;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.debug.DebugLog;
import zombie.debug.DebugType;
import zombie.gameStates.GameLoadingState;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.WorldStreamer;
import zombie.iso.IsoChunk.JobType;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.popman.ZombiePopulationRenderer;
import zombie.util.ByteBufferBackedInputStream;
import zombie.util.ByteBufferOutputStream;
import zombie.util.PZSQLUtils;
import zombie.util.Pool;
import zombie.util.PooledObject;
import zombie.util.Type;

public final class VehiclesDB2 {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.vehicles.VehiclesDB2"); // pzopt
   }

   public static final int INVALID_ID = -1;
   private static final int MIN_ID = 1;
   public static final VehiclesDB2 instance = new VehiclesDB2();
   private static final ThreadLocal<ByteBuffer> TL_SliceBuffer = ThreadLocal.withInitial(() -> ByteBuffer.allocate(32768));
   private static final ThreadLocal<byte[]> TL_Bytes = ThreadLocal.withInitial(() -> new byte[1024]);
   private final VehiclesDB2.MainThread main = new VehiclesDB2.MainThread();
   private final VehiclesDB2.WorldStreamerThread worldStreamer = new VehiclesDB2.WorldStreamerThread();

   public void init() {
      this.worldStreamer.store.init(this.main.usedIds, this.main.seenChunks);
      if (pzopt.LoopAb.F12) this.main.pzoptNextId = 1; // pzopt: loops=F12
   }

   public void Reset() {
      assert WorldStreamer.instance.worldStreamer == null;
      this.updateWorldStreamer();

      for (VehiclesDB2.QueueItem item = this.main.queue.poll(); item != null; item = this.main.queue.poll()) {
         item.release();
      }

      this.main.Reset();
      this.worldStreamer.Reset();
   }

   public void updateMain() throws IOException {
      this.main.update();
   }

   public void updateWorldStreamer() {
      this.worldStreamer.update();
   }

   public void setForceSave() {
      this.main.forceSave = true;
   }

   public void renderDebug(ZombiePopulationRenderer renderer) {
   }

   public void setChunkSeen(int wx, int wy) {
      this.main.setChunkSeen(wx, wy);
   }

   public boolean isChunkSeen(int wx, int wy) {
      return this.main.isChunkSeen(wx, wy);
   }

   public void setVehicleLoaded(BaseVehicle vehicle) {
      this.main.setVehicleLoaded(vehicle);
   }

   public void setVehicleUnloaded(BaseVehicle vehicle) {
      this.main.setVehicleUnloaded(vehicle);
   }

   public boolean isVehicleLoaded(BaseVehicle vehicle) {
      return this.main.loadedIds.contains(vehicle.sqlId);
   }

   public void loadChunkMain(IsoChunk chunk) {
      this.main.loadChunk(chunk);
   }

   public void loadChunk(IsoChunk chunk) {
      try {
         this.worldStreamer.loadChunk(chunk);
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }
   }

   public void unloadChunk(IsoChunk chunk) {
      if (Thread.currentThread() != WorldStreamer.instance.worldStreamer) {
         boolean var2 = true;
      }

      this.worldStreamer.unloadChunk(chunk);
   }

   public void loadVehiclesInMeta() {
      this.main.loadVehiclesInMeta();
   }

   public void addVehicle(BaseVehicle vehicle) {
      try {
         this.main.addVehicle(vehicle);
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }
   }

   public void removeVehicle(BaseVehicle vehicle) {
      this.main.removeVehicle(vehicle);
   }

   public void updateVehicle(BaseVehicle vehicle) {
      try {
         this.main.updateVehicle(vehicle);
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }
   }

   public void updateVehicleAndTrailer(BaseVehicle vehicle) {
      if (vehicle != null) {
         this.updateVehicle(vehicle);
         BaseVehicle trailer = vehicle.getVehicleTowing();
         if (trailer != null) {
            this.updateVehicle(trailer);
         }
      }
   }

   public void importPlayersFromOldDB(VehiclesDB2.IImportPlayerFromOldDB consumer) {
      VehiclesDB2.SQLStore sqlStore = Type.tryCastTo(this.worldStreamer.store, VehiclesDB2.SQLStore.class);
      if (sqlStore != null && sqlStore.conn != null) {
         try {
            label100: {
               DatabaseMetaData metaData = sqlStore.conn.getMetaData();

               try (ResultSet rs = metaData.getTables(null, null, "localPlayers", null)) {
                  if (rs.next()) {
                     break label100;
                  }
               }

               return;
            }
         } catch (Exception e1) {
            ExceptionLogger.logException(e1);
            return;
         }

         String sql = "SELECT id, name, wx, wy, x, y, z, worldversion, data, isDead FROM localPlayers";

         try (PreparedStatement pstmt = sqlStore.conn.prepareStatement("SELECT id, name, wx, wy, x, y, z, worldversion, data, isDead FROM localPlayers")) {
            ResultSet rs = pstmt.executeQuery();

            while (rs.next()) {
               int sqlId = rs.getInt(1);
               String name = rs.getString(2);
               int wx = rs.getInt(3);
               int wy = rs.getInt(4);
               float x = rs.getFloat(5);
               float y = rs.getFloat(6);
               float z = rs.getFloat(7);
               int worldVersion = rs.getInt(8);
               byte[] buf = rs.getBytes(9);
               boolean isDead = rs.getBoolean(10);
               consumer.accept(sqlId, name, wx, wy, x, y, z, worldVersion, buf, isDead);
            }
         } catch (Exception e1) {
            ExceptionLogger.logException(e1);
         }

         try {
            Statement stmt = sqlStore.conn.createStatement();
            stmt.executeUpdate("DROP TABLE localPlayers");
            stmt.executeUpdate("DROP TABLE networkPlayers");
            sqlStore.conn.commit();
         } catch (Exception e1) {
            ExceptionLogger.logException(e1);
         }
      }
   }

   public interface IImportPlayerFromOldDB {
      void accept(int var1, String var2, int var3, int var4, float var5, float var6, float var7, int var8, byte[] var9, boolean var10);
   }

   private abstract static class IVehicleStore {
      abstract void init(TIntHashSet var1, TIntHashSet var2);

      abstract void Reset();

      abstract void loadChunk(IsoChunk var1, VehiclesDB2.ThrowingBiConsumer<IsoChunk, VehiclesDB2.VehicleBuffer, IOException> var2) throws IOException;

      abstract void loadChunk(int var1, int var2, VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> var3) throws IOException;

      abstract void loadVehiclesInMeta(VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> var1) throws IOException;

      abstract void updateVehicle(VehiclesDB2.VehicleBuffer var1);

      abstract void removeVehicle(int var1);
   }

   private static final class MainThread {
      final TIntHashSet seenChunks = new TIntHashSet();
      final TIntHashSet usedIds = new TIntHashSet();
      int pzoptNextId = 1; // pzopt: loops=F12, every id below it is used: ids are only ever added until the set is cleared
      final TIntHashSet loadedIds = new TIntHashSet();
      boolean forceSave;
      final ConcurrentLinkedQueue<VehiclesDB2.QueueItem> queue = new ConcurrentLinkedQueue<>();

      MainThread() {
         this.seenChunks.setAutoCompactionFactor(0.0F);
         this.usedIds.setAutoCompactionFactor(0.0F);
         this.loadedIds.setAutoCompactionFactor(0.0F);
      }

      void Reset() {
         this.seenChunks.clear();
         this.usedIds.clear();
         if (pzopt.LoopAb.F12) this.pzoptNextId = 1; // pzopt: loops=F12
         this.loadedIds.clear();
         assert this.queue.isEmpty();
         this.queue.clear();
         this.forceSave = false;
      }

      void update() throws IOException {
         if (!GameClient.client && !GameServer.server && this.forceSave) {
            this.forceSave = false;

            for (int i = 0; i < 4; i++) {
               IsoPlayer player = IsoPlayer.players[i];
               if (player != null && player.getVehicle() != null && player.getVehicle().isEngineRunning()) {
                  this.updateVehicle(player.getVehicle());
                  BaseVehicle trailer = player.getVehicle().getVehicleTowing();
                  if (trailer != null) {
                     this.updateVehicle(trailer);
                  }
               }
            }
         }

         for (VehiclesDB2.QueueItem item = this.queue.poll(); item != null; item = this.queue.poll()) {
            try {
               item.processMain();
            } finally {
               item.release();
            }
         }
      }

      void setChunkSeen(int wx, int wy) {
         int key = wy << 16 | wx;
         this.seenChunks.add(key);
      }

      boolean isChunkSeen(int wx, int wy) {
         int key = wy << 16 | wx;
         return this.seenChunks.contains(key);
      }

      int allocateID() {
         synchronized (this.usedIds) {
            for (int i = pzopt.LoopAb.on(pzopt.LoopAb.I_F12) ? this.pzoptNextId : 1; i < Integer.MAX_VALUE; i++) { // pzopt: loops=F12
               if (!this.usedIds.contains(i)) {
                  if (pzopt.LoopCheck.ON && pzopt.LoopAb.on(pzopt.LoopAb.I_F12)) { // pzopt: devLoopCheck
                     int first = 1; // pzopt: devLoopCheck
                     while (this.usedIds.contains(first)) first++; // pzopt: devLoopCheck
                     pzopt.LoopCheck.count(pzopt.LoopAb.I_F12, first == i); // pzopt: devLoopCheck
                  } // pzopt: devLoopCheck
                  if (pzopt.LoopAb.F12) this.pzoptNextId = i + 1; // pzopt: loops=F12
                  this.usedIds.add(i);
                  return i;
               }
            }
         }

         throw new RuntimeException("ran out of unused vehicle ids");
      }

      void setVehicleLoaded(BaseVehicle vehicle) {
         if (vehicle.sqlId == -1) {
            vehicle.sqlId = this.allocateID();
         }

         assert !this.loadedIds.contains(vehicle.sqlId);
         this.loadedIds.add(vehicle.sqlId);
      }

      void setVehicleUnloaded(BaseVehicle vehicle) {
         if (vehicle.sqlId != -1) {
            this.loadedIds.remove(vehicle.sqlId);
         }
      }

      void addVehicle(BaseVehicle vehicle) throws IOException {
         if (vehicle.sqlId == -1) {
            vehicle.sqlId = this.allocateID();
         }

         VehiclesDB2.QueueAddVehicle item = VehiclesDB2.QueueAddVehicle.s_pool.alloc();
         item.init(vehicle);
         VehiclesDB2.instance.worldStreamer.queue.add(item);
      }

      void removeVehicle(BaseVehicle vehicle) {
         VehiclesDB2.QueueRemoveVehicle item = VehiclesDB2.QueueRemoveVehicle.s_pool.alloc();
         item.init(vehicle);
         VehiclesDB2.instance.worldStreamer.queue.add(item);
      }

      void updateVehicle(BaseVehicle vehicle) throws IOException {
         if (vehicle.sqlId == -1) {
            vehicle.sqlId = this.allocateID();
         }

         VehiclesDB2.QueueUpdateVehicle item = VehiclesDB2.QueueUpdateVehicle.s_pool.alloc();
         item.init(vehicle);
         VehiclesDB2.instance.worldStreamer.queue.add(item);
      }

      void loadChunk(IsoChunk chunk) {
         VehiclesDB2.QueueLoadChunk item = VehiclesDB2.QueueLoadChunk.s_pool.alloc();
         item.init(chunk.wx, chunk.wy);
         chunk.loadVehiclesObject = item;
         VehiclesDB2.instance.worldStreamer.queue.add(item);
      }

      void loadVehiclesInMeta() {
         VehiclesDB2.QueueLoadVehiclesInMeta item = VehiclesDB2.QueueLoadVehiclesInMeta.s_pool.alloc();
         item.init();
         VehiclesDB2.instance.worldStreamer.queue.add(item);
      }
   }

   private static class MemoryStore extends VehiclesDB2.IVehicleStore {
      final TIntObjectHashMap<VehiclesDB2.VehicleBuffer> idToVehicle = new TIntObjectHashMap<>();
      final TIntObjectHashMap<ArrayList<VehiclesDB2.VehicleBuffer>> chunkToVehicles = new TIntObjectHashMap<>();

      @Override
      void init(TIntHashSet usedIDs, TIntHashSet seenChunks) {
         usedIDs.clear();
         seenChunks.clear();
      }

      @Override
      void Reset() {
         this.idToVehicle.clear();
         this.chunkToVehicles.clear();
      }

      @Override
      void loadChunk(IsoChunk chunk, VehiclesDB2.ThrowingBiConsumer<IsoChunk, VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
         int key = chunk.wy << 16 | chunk.wx;
         ArrayList<VehiclesDB2.VehicleBuffer> vehicles = this.chunkToVehicles.get(key);
         if (vehicles != null) {
            for (int i = 0; i < vehicles.size(); i++) {
               VehiclesDB2.VehicleBuffer vehicleBuffer = vehicles.get(i);
               vehicleBuffer.bb.rewind();
               boolean serialize = vehicleBuffer.bb.get() != 0;
               int hashCode = vehicleBuffer.bb.getInt();
               consumer.accept(chunk, vehicleBuffer);
            }
         }
      }

      @Override
      void loadChunk(int wx, int wy, VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
         int key = wy << 16 | wx;
         ArrayList<VehiclesDB2.VehicleBuffer> vehicles = this.chunkToVehicles.get(key);
         if (vehicles != null) {
            for (int i = 0; i < vehicles.size(); i++) {
               VehiclesDB2.VehicleBuffer vehicleBuffer = vehicles.get(i);
               vehicleBuffer.bb.rewind();
               boolean serialize = vehicleBuffer.bb.get() != 0;
               int hashCode = vehicleBuffer.bb.getInt();
               consumer.accept(vehicleBuffer);
            }
         }
      }

      @Override
      void loadVehiclesInMeta(VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
      }

      @Override
      void updateVehicle(VehiclesDB2.VehicleBuffer vehicle) {
         assert vehicle.id >= 1;
         synchronized (VehiclesDB2.instance.main.usedIds) {
            assert VehiclesDB2.instance.main.usedIds.contains(vehicle.id);
         }

         vehicle.bb.rewind();
         VehiclesDB2.VehicleBuffer vehicle2 = this.idToVehicle.get(vehicle.id);
         if (vehicle2 == null) {
            vehicle2 = new VehiclesDB2.VehicleBuffer();
            vehicle2.id = vehicle.id;
            this.idToVehicle.put(vehicle.id, vehicle2);
         } else {
            int key = vehicle2.wy << 16 | vehicle2.wx;
            this.chunkToVehicles.get(key).remove(vehicle2);
         }

         vehicle2.wx = vehicle.wx;
         vehicle2.wy = vehicle.wy;
         vehicle2.x = vehicle.x;
         vehicle2.y = vehicle.y;
         vehicle2.worldVersion = vehicle.worldVersion;
         vehicle2.inMeta = vehicle.inMeta;
         vehicle2.setBytes(vehicle.bb);
         int key = vehicle2.wy << 16 | vehicle2.wx;
         if (this.chunkToVehicles.get(key) == null) {
            this.chunkToVehicles.put(key, new ArrayList<>());
         }

         this.chunkToVehicles.get(key).add(vehicle2);
      }

      @Override
      void removeVehicle(int id) {
         VehiclesDB2.VehicleBuffer vehicle = this.idToVehicle.remove(id);
         if (vehicle != null) {
            int key = vehicle.wy << 16 | vehicle.wx;
            this.chunkToVehicles.get(key).remove(vehicle);
         }
      }
   }

   private static final class QueueAddVehicle extends VehiclesDB2.QueueItem {
      static final Pool<VehiclesDB2.QueueAddVehicle> s_pool = new Pool<>(VehiclesDB2.QueueAddVehicle::new);
      final VehiclesDB2.VehicleBuffer vehicleBuffer = new VehiclesDB2.VehicleBuffer();

      void init(BaseVehicle vehicle) throws IOException {
         this.vehicleBuffer.set(vehicle);
      }

      @Override
      void processMain() {
      }

      @Override
      void processWorldStreamer() {
         VehiclesDB2.instance.worldStreamer.store.updateVehicle(this.vehicleBuffer);
      }
   }

   private abstract static class QueueItem extends PooledObject {
      abstract void processMain();

      abstract void processWorldStreamer();
   }

   private static class QueueLoadChunk extends VehiclesDB2.QueueItem {
      static final Pool<VehiclesDB2.QueueLoadChunk> s_pool = new Pool<>(VehiclesDB2.QueueLoadChunk::new);
      int wx;
      int wy;
      final ArrayList<BaseVehicle> vehicles = new ArrayList<>();
      IsoGridSquare dummySquare;

      void init(int wx, int wy) {
         this.wx = wx;
         this.wy = wy;
         this.vehicles.clear();
         if (this.dummySquare == null) {
            this.dummySquare = IsoGridSquare.getNew(IsoWorld.instance.currentCell, null, 0, 0, 0);
         }
      }

      @Override
      void processMain() {
         IsoChunk chunk = ServerMap.instance.getChunk(this.wx, this.wy);
         if (chunk == null) {
            this.vehicles.clear();
         } else if (chunk.loadVehiclesObject != this) {
            this.vehicles.clear();
         } else {
            chunk.loadVehiclesObject = null;
            int chunksPerWidth = 8;

            for (int i = 0; i < this.vehicles.size(); i++) {
               BaseVehicle vehicle = this.vehicles.get(i);
               IsoGridSquare sq = chunk.getGridSquare(PZMath.fastfloor(vehicle.getX() - chunk.wx * 8), PZMath.fastfloor(vehicle.getY() - chunk.wy * 8), 0);
               vehicle.setSquare(sq);
               vehicle.setCurrent(sq);
               vehicle.chunk = chunk;
               if (chunk.jobType == JobType.SoftReset) {
                  vehicle.softReset();
               }

               if (!vehicle.addedToWorld && VehiclesDB2.instance.isVehicleLoaded(vehicle)) {
                  vehicle.removeFromSquare();
                  this.vehicles.remove(i);
                  i--;
               } else {
                  chunk.vehicles.add(vehicle);
                  if (!vehicle.addedToWorld) {
                     vehicle.addToWorld();
                  }
               }
            }

            this.vehicles.clear();
         }
      }

      @Override
      void processWorldStreamer() {
         try {
            VehiclesDB2.instance.worldStreamer.store.loadChunk(this.wx, this.wy, this::vehicleLoaded);
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
         }
      }

      void vehicleLoaded(VehiclesDB2.VehicleBuffer vehicleBuffer) throws IOException {
         assert vehicleBuffer.id >= 1;
         int chunksPerWidth = 8;
         int squareX = PZMath.fastfloor(vehicleBuffer.x - this.wx * 8);
         int squareY = PZMath.fastfloor(vehicleBuffer.y - this.wy * 8);
         this.dummySquare.x = squareX;
         this.dummySquare.y = squareY;
         IsoGridSquare sq = this.dummySquare;
         BaseVehicle vehicle = new BaseVehicle(IsoWorld.instance.currentCell);
         vehicle.setSquare(sq);
         vehicle.setCurrent(sq);

         try {
            vehicle.load(vehicleBuffer.bb, vehicleBuffer.worldVersion);
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
            DebugType.General.error("vehicle %d is being deleted because an error occurred loading it", vehicleBuffer.id);
            VehiclesDB2.instance.worldStreamer.store.removeVehicle(vehicleBuffer.id);
            return;
         }

         vehicle.sqlId = vehicleBuffer.id;
         this.vehicles.add(vehicle);
      }
   }

   private static final class QueueLoadVehiclesInMeta extends VehiclesDB2.QueueItem {
      static final Pool<VehiclesDB2.QueueLoadVehiclesInMeta> s_pool = new Pool<>(VehiclesDB2.QueueLoadVehiclesInMeta::new);
      final ArrayList<BaseVehicle> vehicles = new ArrayList<>();
      IsoGridSquare dummySquare;

      void init() {
         this.vehicles.clear();
         if (this.dummySquare == null) {
            this.dummySquare = IsoGridSquare.getNew(IsoWorld.instance.currentCell, null, 0, 0, 0);
         }
      }

      @Override
      void processMain() {
         for (int i = 0; i < this.vehicles.size(); i++) {
            BaseVehicle vehicle = this.vehicles.get(i);
            if (!VehiclesDB2.instance.isVehicleLoaded(vehicle)) {
               vehicle.square = null;
               vehicle.addToWorld();
               vehicle.removeFromWorld();
               VirtualVehicleManager.getInstance().addToMeta(vehicle);
            }
         }
      }

      @Override
      void processWorldStreamer() {
         try {
            VehiclesDB2.instance.worldStreamer.store.loadVehiclesInMeta(this::vehicleLoaded);
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
         }
      }

      void vehicleLoaded(VehiclesDB2.VehicleBuffer vehicleBuffer) throws IOException {
         assert vehicleBuffer.id >= 1;
         int chunksPerWidth = 8;
         int squareX = PZMath.fastfloor(vehicleBuffer.x - vehicleBuffer.wx * 8);
         int squareY = PZMath.fastfloor(vehicleBuffer.y - vehicleBuffer.wy * 8);
         this.dummySquare.x = squareX;
         this.dummySquare.y = squareY;
         IsoGridSquare sq = this.dummySquare;
         BaseVehicle vehicle = new BaseVehicle(IsoWorld.instance.currentCell);
         vehicle.setSquare(sq);
         vehicle.setCurrent(sq);

         label38: {
            try {
               vehicle.load(vehicleBuffer.bb, vehicleBuffer.worldVersion);
               break label38;
            } catch (Exception ex) {
               ExceptionLogger.logException(ex);
               DebugType.General.error("vehicle %d is being deleted because an error occurred loading it", vehicleBuffer.id);
               VehiclesDB2.instance.worldStreamer.store.removeVehicle(vehicleBuffer.id);
            } finally {
               vehicle.setSquare(null);
               vehicle.setCurrent(null);
            }

            return;
         }

         vehicle.sqlId = vehicleBuffer.id;
         this.vehicles.add(vehicle);
      }
   }

   private static class QueueRemoveVehicle extends VehiclesDB2.QueueItem {
      static final Pool<VehiclesDB2.QueueRemoveVehicle> s_pool = new Pool<>(VehiclesDB2.QueueRemoveVehicle::new);
      int id;

      void init(BaseVehicle vehicle) {
         this.id = vehicle.sqlId;
      }

      @Override
      void processMain() {
      }

      @Override
      void processWorldStreamer() {
         VehiclesDB2.instance.worldStreamer.store.removeVehicle(this.id);
      }
   }

   private static final class QueueUpdateVehicle extends VehiclesDB2.QueueItem {
      static final Pool<VehiclesDB2.QueueUpdateVehicle> s_pool = new Pool<>(VehiclesDB2.QueueUpdateVehicle::new);
      final VehiclesDB2.VehicleBuffer vehicleBuffer = new VehiclesDB2.VehicleBuffer();

      void init(BaseVehicle vehicle) throws IOException {
         this.vehicleBuffer.set(vehicle);
      }

      @Override
      void processMain() {
      }

      @Override
      void processWorldStreamer() {
         VehiclesDB2.instance.worldStreamer.store.updateVehicle(this.vehicleBuffer);
      }
   }

   private static final class SQLStore extends VehiclesDB2.IVehicleStore {
      Connection conn;
      final VehiclesDB2.VehicleBuffer vehicleBuffer = new VehiclesDB2.VehicleBuffer();

      @Override
      void init(TIntHashSet usedIDs, TIntHashSet seenChunks) {
         usedIDs.clear();
         seenChunks.clear();
         if (!Core.getInstance().isNoSave()) {
            this.create();

            try {
               this.repairStoredVehicleChunks();
               this.initUsedIDs(usedIDs, seenChunks);
            } catch (SQLException ex) {
               ExceptionLogger.logException(ex);
            }
         }
      }

      @Override
      void Reset() {
         if (this.conn != null) {
            try {
               this.conn.close();
            } catch (SQLException ex) {
               ExceptionLogger.logException(ex);
            }

            this.conn = null;
         }
      }

      @Override
      void loadChunk(IsoChunk chunk, VehiclesDB2.ThrowingBiConsumer<IsoChunk, VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
         if (this.conn != null && chunk != null) {
            String sql = "SELECT id, x, y, data, worldversion, inMeta FROM vehicles WHERE wx=? AND wy=?";

            try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT id, x, y, data, worldversion, inMeta FROM vehicles WHERE wx=? AND wy=?")) {
               pstmt.setInt(1, chunk.wx);
               pstmt.setInt(2, chunk.wy);
               ResultSet rs = pstmt.executeQuery();

               while (rs.next()) {
                  this.vehicleBuffer.id = rs.getInt(1);
                  this.vehicleBuffer.wx = chunk.wx;
                  this.vehicleBuffer.wy = chunk.wy;
                  this.vehicleBuffer.x = rs.getFloat(2);
                  this.vehicleBuffer.y = rs.getFloat(3);
                  if (Float.isFinite(this.vehicleBuffer.x) && Float.isFinite(this.vehicleBuffer.y)) {
                     InputStream input = rs.getBinaryStream(4);
                     this.vehicleBuffer.setBytes(input);
                     this.vehicleBuffer.worldVersion = rs.getInt(5);
                     this.vehicleBuffer.inMeta = rs.getBoolean(6);
                     boolean serialise = this.vehicleBuffer.bb.get() != 0;
                     byte classID = this.vehicleBuffer.bb.get();
                     if (classID == IsoObject.getFactoryVehicle().getClassID() && serialise) {
                        consumer.accept(chunk, this.vehicleBuffer);
                     }
                  }
               }
            } catch (Exception e1) {
               ExceptionLogger.logException(e1);
            }
         }
      }

      @Override
      void loadChunk(int wx, int wy, VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
         if (this.conn != null) {
            String sql = "SELECT id, x, y, data, worldversion, inMeta FROM vehicles WHERE wx=? AND wy=?";

            try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT id, x, y, data, worldversion, inMeta FROM vehicles WHERE wx=? AND wy=?")) {
               pstmt.setInt(1, wx);
               pstmt.setInt(2, wy);
               ResultSet rs = pstmt.executeQuery();

               while (rs.next()) {
                  this.vehicleBuffer.id = rs.getInt(1);
                  this.vehicleBuffer.wx = wx;
                  this.vehicleBuffer.wy = wy;
                  this.vehicleBuffer.x = rs.getFloat(2);
                  this.vehicleBuffer.y = rs.getFloat(3);
                  if (Float.isFinite(this.vehicleBuffer.x) && Float.isFinite(this.vehicleBuffer.y)) {
                     InputStream input = rs.getBinaryStream(4);
                     this.vehicleBuffer.setBytes(input);
                     this.vehicleBuffer.worldVersion = rs.getInt(5);
                     this.vehicleBuffer.inMeta = rs.getBoolean(6);
                     boolean serialise = this.vehicleBuffer.bb.get() != 0;
                     byte classID = this.vehicleBuffer.bb.get();
                     if (classID == IsoObject.getFactoryVehicle().getClassID() && serialise) {
                        consumer.accept(this.vehicleBuffer);
                     }
                  }
               }
            } catch (Exception e1) {
               ExceptionLogger.logException(e1);
            }
         }
      }

      @Override
      void loadVehiclesInMeta(VehiclesDB2.ThrowingConsumer<VehiclesDB2.VehicleBuffer, IOException> consumer) throws IOException {
         if (this.conn != null) {
            String sql = "SELECT id, wx, wy, x, y, data, worldversion FROM vehicles WHERE inMeta=TRUE";

            try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT id, wx, wy, x, y, data, worldversion FROM vehicles WHERE inMeta=TRUE")) {
               ResultSet rs = pstmt.executeQuery();

               while (rs.next()) {
                  this.vehicleBuffer.id = rs.getInt(1);
                  this.vehicleBuffer.wx = rs.getInt(2);
                  this.vehicleBuffer.wy = rs.getInt(3);
                  this.vehicleBuffer.x = rs.getFloat(4);
                  this.vehicleBuffer.y = rs.getFloat(5);
                  if (Float.isFinite(this.vehicleBuffer.x) && Float.isFinite(this.vehicleBuffer.y)) {
                     InputStream input = rs.getBinaryStream(6);
                     this.vehicleBuffer.setBytes(input);
                     this.vehicleBuffer.worldVersion = rs.getInt(7);
                     this.vehicleBuffer.inMeta = true;
                     boolean serialise = this.vehicleBuffer.bb.get() != 0;
                     byte classID = this.vehicleBuffer.bb.get();
                     if (classID == IsoObject.getFactoryVehicle().getClassID() && serialise) {
                        consumer.accept(this.vehicleBuffer);
                     }
                  }
               }
            } catch (Exception e1) {
               ExceptionLogger.logException(e1);
            }
         }
      }

      @Override
      void updateVehicle(VehiclesDB2.VehicleBuffer vehicleBuffer) {
         if (this.conn != null) {
            assert vehicleBuffer.id >= 1;
            synchronized (VehiclesDB2.instance.main.usedIds) {
               assert VehiclesDB2.instance.main.usedIds.contains(vehicleBuffer.id);
            }

            try {
               if (pzopt.LoopAb.on(pzopt.LoopAb.I_B521)) { // pzopt: loops=B521, the update itself says whether there is such a row
                  boolean pzoptIn = pzopt.LoopCheck.ON && this.isInDB(vehicleBuffer.id); // pzopt: devLoopCheck
                  boolean pzoptDone = this.pzoptUpdateDB(vehicleBuffer) > 0; // pzopt: loops=B521
                  if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B521, pzoptIn == pzoptDone); // pzopt: devLoopCheck
                  if (!pzoptDone) this.addToDB(vehicleBuffer); // pzopt: loops=B521
               } else if (this.isInDB(vehicleBuffer.id)) { // pzopt: loops=B521
                  this.updateDB(vehicleBuffer);
               } else {
                  this.addToDB(vehicleBuffer);
               }
            } catch (Exception e1) {
               ExceptionLogger.logException(e1);
               this.rollback();
            }
         }
      }

      boolean isInDB(int id) throws SQLException {
         String sql = "SELECT 1 FROM vehicles WHERE id=?";

         try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT 1 FROM vehicles WHERE id=?")) {
            pstmt.setInt(1, id);
            ResultSet rs = pstmt.executeQuery();
            return rs.next();
         }
      }

      void addToDB(VehiclesDB2.VehicleBuffer vehicleBuffer) throws SQLException {
         String sql = "INSERT INTO vehicles(wx,wy,x,y,worldversion,inMeta,data,id) VALUES(?,?,?,?,?,?,?,?)";

         try (PreparedStatement pstmt = this.conn.prepareStatement("INSERT INTO vehicles(wx,wy,x,y,worldversion,inMeta,data,id) VALUES(?,?,?,?,?,?,?,?)")) {
            pstmt.setInt(1, vehicleBuffer.wx);
            pstmt.setInt(2, vehicleBuffer.wy);
            pstmt.setFloat(3, vehicleBuffer.x);
            pstmt.setFloat(4, vehicleBuffer.y);
            pstmt.setInt(5, vehicleBuffer.worldVersion);
            pstmt.setBoolean(6, vehicleBuffer.inMeta);
            ByteBuffer bb = vehicleBuffer.bb;
            bb.rewind();
            pstmt.setBinaryStream(7, new ByteBufferBackedInputStream(bb), bb.remaining());
            pstmt.setInt(8, vehicleBuffer.id);
            int rowAffected = pstmt.executeUpdate();
            this.conn.commit();
         } catch (Exception ex) {
            this.rollback();
            throw ex;
         }
      }

      void updateDB(VehiclesDB2.VehicleBuffer vehicleBuffer) throws SQLException {
         this.pzoptUpdateDB(vehicleBuffer); // pzopt: loops=B521, the game's body, which now returns the number of rows
      } // pzopt: loops=B521

      private int pzoptUpdateDB(VehiclesDB2.VehicleBuffer vehicleBuffer) throws SQLException { // pzopt: loops=B521
         String sqlUpdate = "UPDATE vehicles SET wx = ?, wy = ?, x = ?, y = ?, worldversion = ?, inMeta = ?, data = ? WHERE id=?";

         try (PreparedStatement pstmt = this.conn
               .prepareStatement("UPDATE vehicles SET wx = ?, wy = ?, x = ?, y = ?, worldversion = ?, inMeta = ?, data = ? WHERE id=?")) {
            pstmt.setInt(1, vehicleBuffer.wx);
            pstmt.setInt(2, vehicleBuffer.wy);
            pstmt.setFloat(3, vehicleBuffer.x);
            pstmt.setFloat(4, vehicleBuffer.y);
            pstmt.setInt(5, vehicleBuffer.worldVersion);
            pstmt.setBoolean(6, vehicleBuffer.inMeta);
            ByteBuffer bb = vehicleBuffer.bb;
            bb.rewind();
            pstmt.setBinaryStream(7, new ByteBufferBackedInputStream(bb), bb.remaining());
            pstmt.setInt(8, vehicleBuffer.id);
            int pzoptRows = pstmt.executeUpdate(); // pzopt: loops=B521
            this.conn.commit();
            return pzoptRows; // pzopt: loops=B521
         } catch (Exception ex) {
            this.rollback();
            throw ex;
         }
      }

      @Override
      void removeVehicle(int sqlID) {
         if (this.conn != null && sqlID >= 1) {
            String sql = "DELETE FROM vehicles WHERE id=?";

            try (PreparedStatement pstmt = this.conn.prepareStatement("DELETE FROM vehicles WHERE id=?")) {
               pstmt.setInt(1, sqlID);
               int rowAffected = pstmt.executeUpdate();
               this.conn.commit();
            } catch (Exception e1) {
               ExceptionLogger.logException(e1);
               this.rollback();
            }
         }
      }

      void create() {
         String filename = ZomboidFileSystem.instance.getCurrentSaveDir();
         File dbDir = new File(filename);
         if (!dbDir.exists()) {
            dbDir.mkdirs();
         }

         File dbFile = new File(filename + File.separator + "vehicles.db");
         dbFile.setReadable(true, false);
         dbFile.setExecutable(true, false);
         dbFile.setWritable(true, false);
         if (!dbFile.exists()) {
            try {
               dbFile.createNewFile();
               this.conn = PZSQLUtils.getConnection(dbFile.getAbsolutePath());
               Statement stat = this.conn.createStatement();
               stat.executeUpdate(
                  "CREATE TABLE vehicles (id   INTEGER PRIMARY KEY NOT NULL,wx    INTEGER,wy    INTEGER,x    FLOAT,y    FLOAT,inMeta BOOLEAN NULL DEFAULT FALSE,worldversion    INTEGER,data BLOB);"
               );
               stat.executeUpdate("CREATE INDEX ivwx ON vehicles (wx);");
               stat.executeUpdate("CREATE INDEX ivwy ON vehicles (wy);");
               stat.close();
            } catch (Exception e) {
               ExceptionLogger.logException(e);
               DebugLog.log("failed to create vehicles database");
               System.exit(1);
            }
         }

         if (this.conn == null) {
            try {
               this.conn = PZSQLUtils.getConnection(dbFile.getAbsolutePath());
            } catch (Exception ex) {
               DebugLog.log("failed to create vehicles database");
               ExceptionLogger.logException(ex);
               System.exit(1);
            }
         }

         try {
            Statement stat = this.conn.createStatement();
            stat.executeQuery("PRAGMA JOURNAL_MODE=TRUNCATE;");
            stat.close();
         } catch (Exception e) {
            ExceptionLogger.logException(e);
            System.exit(1);
         }

         try {
            this.conn.setAutoCommit(false);
         } catch (SQLException e) {
            ExceptionLogger.logException(e);
         }

         try {
            DatabaseMetaData md = this.conn.getMetaData();

            try (Statement stat = this.conn.createStatement()) {
               ResultSet rs = md.getColumns(null, null, "vehicles", "inMeta");
               if (!rs.next()) {
                  stat.executeUpdate("ALTER TABLE 'vehicles' ADD 'inMeta' BOOLEAN NULL DEFAULT FALSE");
               }

               rs.close();
            }
         } catch (SQLException e) {
            ExceptionLogger.logException(e);
         }
      }

      private String searchPathForSqliteLib(String library) {
         for (String path : System.getProperty("java.library.path", "").split(File.pathSeparator)) {
            File file = new File(path, library);
            if (file.exists()) {
               return path;
            }
         }

         return "";
      }

      void initUsedIDs(TIntHashSet usedIDs, TIntHashSet seenChunks) throws SQLException {
         String sql = "SELECT wx,wy,id FROM vehicles";

         try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT wx,wy,id FROM vehicles")) {
            ResultSet rs = pstmt.executeQuery();

            while (rs.next()) {
               int wx = rs.getInt(1);
               int wy = rs.getInt(2);
               seenChunks.add(wy << 16 | wx);
               usedIDs.add(rs.getInt(3));
            }
         }
      }

      private void rollback() {
         if (this.conn != null) {
            try {
               this.conn.rollback();
            } catch (SQLException e) {
               ExceptionLogger.logException(e);
            }
         }
      }

      private void repairStoredVehicleChunks() throws SQLException {
         String sql = "SELECT wx, wy, x, y, id FROM vehicles";
         String sqlUpdate = "UPDATE vehicles SET wx=?, wy=? WHERE id=?";
         List<VehiclesDB2.VehicleChunkRepair> repairList = new ArrayList<>();

         try (PreparedStatement pstmt = this.conn.prepareStatement("SELECT wx, wy, x, y, id FROM vehicles")) {
            ResultSet rs = pstmt.executeQuery();

            while (rs.next()) {
               int wx = rs.getInt(1);
               int wy = rs.getInt(2);
               float x = rs.getFloat(3);
               float y = rs.getFloat(4);
               int id = rs.getInt(5);
               if (Float.isFinite(x) && Float.isFinite(y)) {
                  int actualWx = PZMath.fastfloor(x / 8.0F);
                  int actualWy = PZMath.fastfloor(y / 8.0F);
                  if (wx != actualWx || wy != actualWy) {
                     DebugType.General.error("vehicle %d has invalid chunk coordinates x=%f, y=%f, wx=%d, wy=%d", id, x, y, wx, wy);
                     repairList.add(new VehiclesDB2.VehicleChunkRepair(id, actualWx, actualWy));
                  }
               } else {
                  DebugType.General.error("vehicle %d has non-finite coordinates x=%f, y=%f", id, x, y);
               }
            }
         }

         if (!repairList.isEmpty()) {
            try (PreparedStatement pstmtUpdate = this.conn.prepareStatement("UPDATE vehicles SET wx=?, wy=? WHERE id=?")) {
               for (VehiclesDB2.VehicleChunkRepair entry : repairList) {
                  pstmtUpdate.setInt(1, entry.wx());
                  pstmtUpdate.setInt(2, entry.wy());
                  pstmtUpdate.setInt(3, entry.id());
                  pstmtUpdate.executeUpdate();
               }
            }

            this.conn.commit();
         }
      }
   }

   @FunctionalInterface
   public interface ThrowingBiConsumer<T1, T2, E extends Exception> {
      void accept(T1 var1, T2 var2) throws E;
   }

   @FunctionalInterface
   public interface ThrowingConsumer<T1, E extends Exception> {
      void accept(T1 var1) throws E;
   }

   private static final class VehicleBuffer {
      int id = -1;
      int wx;
      int wy;
      float x;
      float y;
      int worldVersion;
      boolean inMeta;
      ByteBuffer bb = ByteBuffer.allocate(32768);

      void set(BaseVehicle vehicle) throws IOException {
         assert vehicle.sqlId >= 1;
         synchronized (VehiclesDB2.instance.main.usedIds) {
            assert VehiclesDB2.instance.main.usedIds.contains(vehicle.sqlId);
         }

         this.id = vehicle.sqlId;
         this.x = vehicle.getX();
         this.y = vehicle.getY();
         if (!Float.isFinite(this.x) || !Float.isFinite(this.y) || !IsoWorld.instance.isValidSquare(PZMath.fastfloor(this.x), PZMath.fastfloor(this.y), 0)) {
            DebugType.General.error("vehicle %d has invalid coordinates x=%f, y=%f", vehicle.sqlId, this.x, this.y);
         }

         this.wx = PZMath.fastfloor(this.x / 8.0F);
         this.wy = PZMath.fastfloor(this.y / 8.0F);
         this.worldVersion = IsoWorld.getWorldVersion();
         this.inMeta = vehicle.shouldUpdateInMeta();
         ByteBuffer bb = VehiclesDB2.TL_SliceBuffer.get();
         bb.clear();

         while (true) {
            try {
               vehicle.save(bb);
               break;
            } catch (BufferOverflowException ex) {
               if (bb.capacity() >= 2097152) {
                  DebugType.General.error("the vehicle %d cannot be saved", vehicle.sqlId);
                  throw ex;
               }

               bb = ByteBuffer.allocate(bb.capacity() + 32768);
               VehiclesDB2.TL_SliceBuffer.set(bb);
            }
         }

         bb.flip();
         this.setBytes(bb);
      }

      void setBytes(ByteBuffer bytes) {
         bytes.rewind();
         ByteBufferOutputStream bbos = new ByteBufferOutputStream(this.bb, true);
         bbos.clear();
         byte[] temp = VehiclesDB2.TL_Bytes.get();
         int total = bytes.limit();

         while (total > 0) {
            int count = Math.min(temp.length, total);
            bytes.get(temp, 0, count);
            bbos.write(temp, 0, count);
            total -= count;
         }

         bbos.flip();
         this.bb = bbos.getWrappedBuffer();
      }

      void setBytes(byte[] bytes) {
         ByteBufferOutputStream bbos = new ByteBufferOutputStream(this.bb, true);
         bbos.clear();
         bbos.write(bytes);
         bbos.flip();
         this.bb = bbos.getWrappedBuffer();
      }

      void setBytes(InputStream input) throws IOException {
         ByteBufferOutputStream bbos = new ByteBufferOutputStream(this.bb, true);
         bbos.clear();
         byte[] temp = VehiclesDB2.TL_Bytes.get();

         while (true) {
            int count = input.read(temp);
            if (count < 1) {
               bbos.flip();
               this.bb = bbos.getWrappedBuffer();
               return;
            }

            bbos.write(temp, 0, count);
         }
      }
   }

   private record VehicleChunkRepair(int id, int wx, int wy) {
   }

   private static final class WorldStreamerThread {
      final VehiclesDB2.IVehicleStore store = new VehiclesDB2.SQLStore();
      final ConcurrentLinkedQueue<VehiclesDB2.QueueItem> queue = new ConcurrentLinkedQueue<>();
      final VehiclesDB2.VehicleBuffer vehicleBuffer = new VehiclesDB2.VehicleBuffer();

      void Reset() {
         this.store.Reset();
         assert this.queue.isEmpty();
         this.queue.clear();
      }

      void update() {
         for (VehiclesDB2.QueueItem item = this.queue.poll(); item != null; item = this.queue.poll()) {
            try {
               item.processWorldStreamer();
            } finally {
               VehiclesDB2.instance.main.queue.add(item);
            }
         }
      }

      void loadChunk(IsoChunk chunk) throws IOException {
         this.store.loadChunk(chunk, this::vehicleLoaded);
      }

      void vehicleLoaded(IsoChunk chunk, VehiclesDB2.VehicleBuffer vehicleBuffer) throws IOException {
         assert vehicleBuffer.id >= 1;
         int chunksPerWidth = 8;
         IsoGridSquare sq = chunk.getGridSquare((int)(vehicleBuffer.x - chunk.wx * 8), (int)(vehicleBuffer.y - chunk.wy * 8), 0);
         BaseVehicle vehicle = new BaseVehicle(IsoWorld.instance.currentCell);
         vehicle.setSquare(sq);
         vehicle.setCurrent(sq);

         try {
            vehicle.load(vehicleBuffer.bb, vehicleBuffer.worldVersion);
         } catch (Exception ex) {
            ExceptionLogger.logException(ex);
            DebugType.General.error("vehicle %d is being deleted because an error occurred loading it", vehicleBuffer.id);
            this.store.removeVehicle(vehicleBuffer.id);
            return;
         }

         vehicle.sqlId = vehicleBuffer.id;
         vehicle.chunk = chunk;
         if (chunk.jobType == JobType.SoftReset) {
            vehicle.softReset();
         }

         chunk.vehicles.add(vehicle);
      }

      boolean isSafeToSetScript() {
         Thread thread = Thread.currentThread();
         return thread == GameWindow.gameThread || thread == GameLoadingState.loader || thread == GameServer.mainThread;
      }

      void unloadChunk(IsoChunk chunk) {
         boolean isSafeToSetScript = this.isSafeToSetScript();

         for (int i = 0; i < chunk.vehicles.size(); i++) {
            try {
               BaseVehicle vehicle = chunk.vehicles.get(i);
               if (vehicle.getScript() == null) {
                  if (!isSafeToSetScript) {
                     continue;
                  }

                  vehicle.setScript(vehicle.getScriptName());
               }

               this.vehicleBuffer.set(vehicle);
               this.store.updateVehicle(this.vehicleBuffer);
            } catch (Exception ex) {
               ExceptionLogger.logException(ex);
            }
         }
      }
   }
}
