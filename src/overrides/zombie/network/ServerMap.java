package zombie.network;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import zombie.GameTime;
import zombie.MapCollisionData;
import zombie.ReanimatedPlayers;
import zombie.VirtualZombieManager;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.Roles;
import zombie.characters.animals.AnimalPopulationManager;
import zombie.core.ImportantAreaManager;
import zombie.core.backup.ZipBackup;
import zombie.core.logger.LoggerManager;
import zombie.core.math.PZMath;
import zombie.core.network.ByteBufferWriter;
import zombie.core.raknet.UdpConnection;
import zombie.core.stash.StashSystem;
import zombie.core.utils.OnceEvery;
import zombie.core.utils.UpdateLimit;
import zombie.core.znet.SteamUtils;
import zombie.debug.DebugLog;
import zombie.debug.DebugType;
import zombie.debug.LogSeverity;
import zombie.entity.GameEntityManager;
import zombie.globalObjects.SGlobalObjects;
import zombie.iso.InstanceTracker;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.MetaTracker;
import zombie.iso.RoomDef;
import zombie.iso.Vector2;
import zombie.iso.Vector3;
import zombie.iso.WorldGenerate;
import zombie.iso.worldgen.WorldGenParams;
import zombie.network.PacketTypes.PacketType;
import zombie.network.id.ObjectIDManager;
import zombie.network.packets.INetworkPacket;
import zombie.pathfind.nativeCode.PathfindNative;
import zombie.popman.NetworkZombiePacker;
import zombie.popman.ZombiePopulationManager;
import zombie.radio.ZomboidRadio;
import zombie.savefile.ServerPlayerDB;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclesDB2;
import zombie.world.moddata.GlobalModData;
import zombie.worldMap.WorldMapVisitedServer;
import zombie.worldMap.network.HiddenAuthors;
import zombie.worldMap.network.WorldMapServer;

public class ServerMap {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.network.ServerMap"); // pzopt
   }

   public boolean updateLosThisFrame;
   public static final OnceEvery LOS_TICK = new OnceEvery(1.0F);
   public static final OnceEvery TIME_TICK = new OnceEvery(600.0F);
   public static final int CellSize = 64;
   public static final int ChunksPerCellWidth = 8;
   public static final AtomicBoolean NEED_SAVE_META = new AtomicBoolean(false);
   public long lastSaved;
   private static boolean mapLoading;
   private static final long SAVE_CLIENT_PAUSE_THRESHOLD_MS = 600L;
   private long saveStartTime;
   private boolean saveClientPaused;
   private boolean saveQuitFlag;
   private final UpdateLimit metaEntitySaveFrequency = new UpdateLimit(1000L);
   public final IsoObjectID<IsoZombie> zombieMap = new IsoObjectID<>(IsoZombie.class);
   private static final int SAVE_CELL_COUNT_MULTITHREAD_THRESHOLD = 10;
   private static final int SAVE_CELL_WORK_THREADS = 4;
   private static final ServerMap.WorkerThread[] workerThreads = new ServerMap.WorkerThread[4];
   public boolean queuedSaveAll;
   public boolean queuedQuit;
   public static ServerMap instance = new ServerMap();
   public ServerMap.ServerCell[] cellMap;
   public ArrayList<ServerMap.ServerCell> loadedCells = new ArrayList<>();
   public ArrayList<ServerMap.ServerCell> releventNow = new ArrayList<>();
   int width;
   int height;
   IsoMetaGrid grid;
   ArrayList<ServerMap.ServerCell> toLoad = new ArrayList<>();
   static final ServerMap.DistToCellComparator distToCellComparator = new ServerMap.DistToCellComparator();
   private final ArrayList<ServerMap.ServerCell> tempCells = new ArrayList<>();
   long lastTick;

   public short getUniqueZombieId() {
      return this.zombieMap.allocateID();
   }

   public void SaveAll() {
      long start = System.nanoTime();
      if (!GameServer.softReset && this.loadedCells.size() >= 10) {
         for (int i = 0; i < 4; i++) {
            workerThreads[i] = new ServerMap.WorkerThread();
            workerThreads[i].setDaemon(true);
            workerThreads[i].start();
         }

         for (int n = 0; n < this.loadedCells.size(); n++) {
            ServerMap.ServerCell cell = this.loadedCells.get(n);
            workerThreads[n % 4].putCommand(ServerMap.EThreadCommand.SaveCell, cell);
            cell.UpdateVehicle();
         }

         for (int i = 0; i < 4; i++) {
            workerThreads[i].putCommand(ServerMap.EThreadCommand.Quit, null);
         }

         while (true) {
            boolean running = false;

            for (int i = 0; i < 4; i++) {
               if (!workerThreads[i].quit) {
                  running = true;
                  break;
               }
            }

            if (!running) {
               Arrays.fill(workerThreads, null);
               ServerMap.ServerCell.chunkLoader.updateSaved();
               break;
            }

            ServerMap.ServerCell.chunkLoader.updateSaved();
            this.checkClientPause();

            try {
               Thread.sleep(10L);
            } catch (InterruptedException var5) {
            }
         }
      } else {
         for (ServerMap.ServerCell cell : this.loadedCells) {
            cell.Save(false);
            cell.UpdateVehicle();
            this.checkClientPause();
         }
      }

      this.grid.save();
      DebugLog.log("SaveAll took " + (System.nanoTime() - start) / 1000000.0 + " ms");
   }

   public void QueueSaveAll() {
      this.queuedSaveAll = true;
   }

   public void QueueQuit() {
      this.queuedQuit = true;
   }

   public int toServerCellX(int x) {
      return PZMath.coorddivision(x * 256, 64);
   }

   public int toServerCellY(int y) {
      return PZMath.coorddivision(y * 256, 64);
   }

   public int toWorldCellX(int x) {
      return PZMath.coorddivision(x * 64, 256);
   }

   public int toWorldCellY(int y) {
      return PZMath.coorddivision(y * 64, 256);
   }

   public int getMaxX() {
      int x = this.toServerCellX(this.grid.maxX + 1);
      if ((this.grid.maxX + 1) * 256 % 64 == 0) {
         x--;
      }

      return x;
   }

   public int getMaxY() {
      int y = this.toServerCellY(this.grid.maxY + 1);
      if ((this.grid.maxY + 1) * 256 % 64 == 0) {
         y--;
      }

      return y;
   }

   public int getMinX() {
      return this.toServerCellX(this.grid.minX);
   }

   public int getMinY() {
      return this.toServerCellY(this.grid.minY);
   }

   public void init(IsoMetaGrid metaGrid) {
      this.grid = metaGrid;
      this.width = this.getMaxX() - this.getMinX() + 1;
      this.height = this.getMaxY() - this.getMinY() + 1;
      assert this.width * 64 >= metaGrid.getWidth() * 256;
      assert this.height * 64 >= metaGrid.getHeight() * 256;
      assert this.getMaxX() * 64 < (metaGrid.getMaxX() + 1) * 256;
      assert this.getMaxY() * 64 < (metaGrid.getMaxY() + 1) * 256;
      int tot = this.width * this.height;
      this.cellMap = new ServerMap.ServerCell[tot];
      StashSystem.init();
   }

   public ServerMap.ServerCell getCell(int x, int y) {
      return this.isInvalidCell(x, y) ? null : this.cellMap[y * this.width + x];
   }

   public boolean isInvalidCell(int x, int y) {
      return x < 0 || y < 0 || x >= this.width || y >= this.height;
   }

   public void loadOrKeepRelevent(int x, int y) {
      if (!this.isInvalidCell(x, y)) {
         ServerMap.ServerCell cell = this.getCell(x, y);
         if (cell == null) {
            cell = new ServerMap.ServerCell();
            cell.wx = x + this.getMinX();
            cell.wy = y + this.getMinY();
            if (cell.wx == -1 && cell.wy == -1) {
               return;
            }

            if (mapLoading) {
               DebugType.MapLoading
                  .debugln("Loading cell: " + cell.wx + ", " + cell.wy + " (" + this.toWorldCellX(cell.wx) + ", " + this.toWorldCellY(cell.wy) + ")");
            }

            this.cellMap[y * this.width + x] = cell;
            this.toLoad.add(cell);
            this.loadedCells.add(cell);
            this.releventNow.add(cell);
         } else if (!this.releventNow.contains(cell)) {
            this.releventNow.add(cell);
         }
      }
   }

   public void characterIn(IsoPlayer p) {
      while (this.grid == null) {
         try {
            Thread.sleep(1000L);
         } catch (InterruptedException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }

      int dist = p.onlineChunkGridWidth / 2 * 8;
      int minX = PZMath.fastfloor((p.getX() - dist) / 64.0F) - this.getMinX();
      int maxX = PZMath.fastfloor((p.getX() + dist) / 64.0F) - this.getMinX();
      int minY = PZMath.fastfloor((p.getY() - dist) / 64.0F) - this.getMinY();
      int maxY = PZMath.fastfloor((p.getY() + dist) / 64.0F) - this.getMinY();

      for (int yy = minY; yy <= maxY; yy++) {
         for (int xx = minX; xx <= maxX; xx++) {
            this.loadOrKeepRelevent(xx, yy);
         }
      }
   }

   public void characterIn(int wx, int wy, int chunkGridWidth) {
      while (this.grid == null) {
         try {
            Thread.sleep(1000L);
         } catch (InterruptedException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }

      int x = wx * 8;
      int y = wy * 8;
      x = PZMath.coorddivision(x, 64);
      y = PZMath.coorddivision(y, 64);
      x -= this.getMinX();
      y -= this.getMinY();
      int cx = PZMath.fastfloor(x);
      int cy = PZMath.fastfloor(y);
      int lx = wx * 8 % 64;
      int ly = wy * 8 % 64;
      int dist = chunkGridWidth / 2 * 8;
      int minX = cx;
      int minY = cy;
      int maxX = cx;
      int maxY = cy;
      if (lx < dist) {
         minX--;
      }

      if (lx > 64 - dist) {
         maxX++;
      }

      if (ly < dist) {
         minY--;
      }

      if (ly > 64 - dist) {
         maxY++;
      }

      for (int yy = minY; yy <= maxY; yy++) {
         for (int xx = minX; xx <= maxX; xx++) {
            this.loadOrKeepRelevent(xx, yy);
         }
      }
   }

   public void importantAreaIn(int sx, int sy) {
      while (this.grid == null) {
         try {
            Thread.sleep(1000L);
         } catch (InterruptedException e) {
            DebugType.General.printException(e, LogSeverity.Error);
         }
      }

      this.loadOrKeepRelevent(sx - this.getMinX(), sy - this.getMinY());
   }

   public void QueuedQuit() {
      ZipBackup.waitFinish();
      this.QueuedSaveAll(true);
      ByteBufferWriter b = GameServer.udpEngine.startPacket();
      PacketType.ServerQuit.doPacket(b);
      GameServer.udpEngine.endPacketBroadcast(PacketType.ServerQuit);
      WorldGenerate.instance.stop();

      try {
         Thread.sleep(5000L);
      } catch (InterruptedException e) {
         DebugType.General.printException(e, LogSeverity.Error);
      }

      Roles.save();
      PathfindNative.instance.stop();
      PathfindNative.freeMemoryAtExit();
      MapCollisionData.instance.stop();
      AnimalPopulationManager.getInstance().stop();
      ZombiePopulationManager.instance.stop();
      RCONServer.shutdown();
      ServerMap.ServerCell.chunkLoader.quit();
      ServerWorldDatabase.instance.close();
      ServerPlayersVehicles.instance.stop();
      ServerPlayerDB.getInstance().close();
      ObjectIDManager.getInstance().checkForSaveDataFile(true);
      ImportantAreaManager.getInstance().saveDataFile();
      VehiclesDB2.instance.Reset();
      GameServer.udpEngine.Shutdown();
      ServerGUI.shutdown();
      SteamUtils.shutdown();
   }

   private void checkClientPause() {
      if (!this.saveQuitFlag && !this.saveClientPaused && System.nanoTime() - this.saveStartTime >= 600000000L) {
         INetworkPacket.sendToAll(PacketType.StartPause);
         this.saveClientPaused = true;
         System.out.println("Pausing clients because saving is taking longer than 600ms");
      }
   }

   public void QueuedSaveAll(boolean quit) {
      this.saveQuitFlag = quit;
      this.saveClientPaused = false;
      this.saveStartTime = System.nanoTime();

      try {
         this.SaveAll();
         this.checkClientPause();
         ServerPlayerDB.getInstance().save();
         this.checkClientPause();
         WorldMapVisitedServer.getInstance().save();
         this.checkClientPause();
         ServerMap.ServerCell.chunkLoader.saveLater(GameTime.instance);
         this.checkClientPause();
         ReanimatedPlayers.instance.saveReanimatedPlayers();
         this.checkClientPause();
         AnimalPopulationManager.getInstance().save();
         this.checkClientPause();
         MapCollisionData.instance.save();
         this.checkClientPause();
         SGlobalObjects.save();
         this.checkClientPause();
         WorldGenParams.INSTANCE.save();
         this.checkClientPause();
         InstanceTracker.save();
         this.checkClientPause();
         MetaTracker.save();
         this.checkClientPause();

         try {
            ZomboidRadio.getInstance().Save();
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
         }

         this.checkClientPause();

         try {
            GlobalModData.instance.save();
         } catch (Exception ex) {
            DebugType.General.printException(ex, LogSeverity.Error);
         }

         this.checkClientPause();
         GameEntityManager.Save();
         this.checkClientPause();
         WorldMapServer.instance.writeSavefile();
         this.checkClientPause();
         HiddenAuthors.write();
         if (quit) {
            ServerPlayerDB.getInstance().saveFinishWait();
         }
      } finally {
         if (this.saveClientPaused) {
            INetworkPacket.sendToAll(PacketType.StopPause);
         }
      }

      System.out.println("Saving finish");
      DebugLog.log("Saving took " + (System.nanoTime() - this.saveStartTime) / 1000000.0 + " ms");
   }

   public void preupdate() {
      this.lastTick = System.nanoTime();
      mapLoading = DebugType.MapLoading.isEnabled();

      for (int i = 0; i < this.toLoad.size(); i++) {
         ServerMap.ServerCell cell = this.toLoad.get(i);
         if (cell.loadingWasCancelled) {
            if (mapLoading) {
               DebugType.MapLoading.debugln("MainThread: forgetting cancelled " + cell.wx + "," + cell.wy);
            }

            int cx = cell.wx - this.getMinX();
            int cy = cell.wy - this.getMinY();
            assert this.cellMap[cx + cy * this.width] == cell;
            this.cellMap[cx + cy * this.width] = null;
            this.loadedCells.remove(cell);
            this.releventNow.remove(cell);
            ServerMap.ServerCell.loaded2.remove(cell);
            this.toLoad.remove(i--);
         }
      }

      if (!this.toLoad.isEmpty()) {
         this.tempCells.clear();

         for (int i = 0; i < this.toLoad.size(); i++) {
            ServerMap.ServerCell cell = this.toLoad.get(i);
            if (!cell.cancelLoading && !cell.startedLoading) {
               this.tempCells.add(cell);
            }
         }

         if (!this.tempCells.isEmpty()) {
            distToCellComparator.init();
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_B1441) && this.tempCells.size() > 1) { // pzopt: loops=B1441
               for (int i = 0; i < this.tempCells.size(); i++) { // pzopt: loops=B1441, the nearest player asked once a cell, not for both cells of every compare
                  this.tempCells.get(i).pzoptScore = distToCellComparator.pzoptScore(this.tempCells.get(i)); // pzopt: loops=B1441
               } // pzopt: loops=B1441
               java.util.ArrayList<ServerMap.ServerCell> pzoptStock = pzopt.LoopCheck.ON ? new java.util.ArrayList<>(this.tempCells) : null; // pzopt: devLoopCheck
               this.tempCells.sort((a, b) -> Float.compare(a.pzoptScore, b.pzoptScore)); // pzopt: loops=B1441
               if (pzoptStock != null) { // pzopt: devLoopCheck
                  pzoptStock.sort(distToCellComparator); // pzopt: devLoopCheck
                  pzopt.LoopCheck.count(pzopt.LoopAb.I_B1441, pzoptStock.equals(this.tempCells)); // pzopt: devLoopCheck
               } // pzopt: devLoopCheck
            } else // pzopt: loops=B1441
            this.tempCells.sort(distToCellComparator);

            for (int i = 0; i < this.tempCells.size(); i++) {
               ServerMap.ServerCell cell = this.tempCells.get(i);
               ServerMap.ServerCell.chunkLoader.addJob(cell);
               cell.startedLoading = true;
            }
         }

         ServerMap.ServerCell.chunkLoader.getLoaded(ServerMap.ServerCell.loaded);

         for (int i = 0; i < ServerMap.ServerCell.loaded.size(); i++) {
            ServerMap.ServerCell cell = ServerMap.ServerCell.loaded.get(i);
            if (!cell.doingRecalc) {
               ServerMap.ServerCell.chunkLoader.addRecalcJob(cell);
               cell.doingRecalc = true;
            }
         }

         ServerMap.ServerCell.loaded.clear();
         ServerMap.ServerCell.chunkLoader.getRecalc(ServerMap.ServerCell.loaded2);
         if (!ServerMap.ServerCell.loaded2.isEmpty()) {
            try {
               ServerLOS.instance.suspend();

               for (int x = 0; x < ServerMap.ServerCell.loaded2.size(); x++) {
                  ServerMap.ServerCell cell = ServerMap.ServerCell.loaded2.get(x);

                  try {
                     cell.Load2();
                  } catch (Exception e) {
                     DebugType.General.printException(e, LogSeverity.Error, "Dropping cell %d,%d", cell.wx, cell.wy);
                     int cx = cell.wx - this.getMinX();
                     int cy = cell.wy - this.getMinY();

                     try {
                        cell.Unload();
                     } catch (Exception ex) {
                        DebugType.General.printException(ex, LogSeverity.Error);
                     }

                     this.cellMap[cy * this.width + cx] = null;
                     this.loadedCells.remove(cell);
                     this.releventNow.remove(cell);
                  }

                  this.toLoad.remove(cell);
                  ServerMap.ServerCell.loaded2.remove(x--);
                  ServerMap.ServerCell.chunkLoader.getRecalc(ServerMap.ServerCell.loaded2);
               }
            } finally {
               ServerLOS.instance.resume();
            }
         }
      }

      int saveWorldEveryMinutes = ServerOptions.instance.saveWorldEveryMinutes.getValue();
      if (saveWorldEveryMinutes > 0) {
         long currentTime = System.currentTimeMillis();
         if (currentTime > this.lastSaved + saveWorldEveryMinutes * 60L * 1000L) {
            this.queuedSaveAll = true;
            this.lastSaved = currentTime;
         }
      }

      if (this.queuedSaveAll && !ZipBackup.isRunning()) {
         this.queuedSaveAll = false;
         this.QueuedSaveAll(false);
      }

      if (this.queuedQuit) {
         System.exit(0);
      }

      this.releventNow.clear();
      this.updateLosThisFrame = LOS_TICK.Check();
      if (TIME_TICK.Check()) {
         ServerMap.ServerCell.chunkLoader.saveLater(GameTime.instance);
      }

      if (this.metaEntitySaveFrequency.Check() && NEED_SAVE_META.compareAndSet(true, false)) {
         GameEntityManager.Save();
      }
   }

   public void postupdate() {
      boolean pathfindPaused = false;

      try {
         for (int n = 0; n < this.loadedCells.size(); n++) {
            ServerMap.ServerCell cell = this.loadedCells.get(n);
            boolean shouldBeLoaded = this.releventNow.contains(cell) || !this.outsidePlayerInfluence(cell);
            if (!cell.isLoaded) {
               if (!shouldBeLoaded && !cell.cancelLoading) {
                  if (mapLoading) {
                     DebugLog.log(DebugType.MapLoading, "MainThread: cancelling " + cell.wx + "," + cell.wy + " cell.startedLoading=" + cell.startedLoading);
                  }

                  if (!cell.startedLoading) {
                     cell.loadingWasCancelled = true;
                  }

                  cell.cancelLoading = true;
               }
            } else if (!shouldBeLoaded) {
               int x = cell.wx - this.getMinX();
               int y = cell.wy - this.getMinY();
               if (!pathfindPaused) {
                  ServerLOS.instance.suspend();
                  pathfindPaused = true;
               }

               this.cellMap[y * this.width + x].Unload();
               this.cellMap[y * this.width + x] = null;
               this.loadedCells.remove(cell);
               n--;
            } else {
               cell.update();
            }
         }
      } catch (Exception ex) {
         DebugType.General.printException(ex, LogSeverity.Error);
      } finally {
         if (pathfindPaused) {
            ServerLOS.instance.resume();
         }
      }

      NetworkZombiePacker.getInstance().postupdate();
      ServerMap.ServerCell.chunkLoader.updateSaved();
   }

   public void physicsCheck(int x, int y) {
      int cx = PZMath.coorddivision(x, 64) - this.getMinX();
      int cy = PZMath.coorddivision(y, 64) - this.getMinY();
      ServerMap.ServerCell cell = this.getCell(cx, cy);
      if (cell != null && cell.isLoaded) {
         cell.physicsCheck = true;
      }
   }

   private boolean outsidePlayerInfluence(ServerMap.ServerCell cell) {
      int x1 = cell.wx * 64;
      int y1 = cell.wy * 64;
      int x2 = (cell.wx + 1) * 64;
      int y2 = (cell.wy + 1) * 64;

      for (int n = 0; n < GameServer.udpEngine.connections.size(); n++) {
         UdpConnection c = GameServer.udpEngine.connections.get(n);
         if (c.isRelevantTo(x1, y1)) {
            return false;
         }

         if (c.isRelevantTo(x2, y1)) {
            return false;
         }

         if (c.isRelevantTo(x2, y2)) {
            return false;
         }

         if (c.isRelevantTo(x1, y2)) {
            return false;
         }
      }

      return true;
   }

   public int worldSquareToServerCellXY(int worldSquareXY) {
      return PZMath.coorddivision(worldSquareXY, 64);
   }

   public int worldChunkToServerCellXY(int worldChunkXY) {
      return PZMath.coorddivision(worldChunkXY, 8);
   }

   public static IsoGridSquare getGridSquare(Vector3 v) {
      return instance.getGridSquare(PZMath.fastfloor(v.x), PZMath.fastfloor(v.y), PZMath.fastfloor(v.z));
   }

   public IsoGridSquare getGridSquare(int x, int y, int z) {
      if (!IsoWorld.instance.isValidSquare(x, y, z)) {
         return null;
      } else {
         int cx = this.worldSquareToServerCellXY(x);
         int cy = this.worldSquareToServerCellXY(y);
         int chx = (x - cx * 64) / 8;
         int chy = (y - cy * 64) / 8;
         int sqx = (x - cx * 64) % 8;
         int sqy = (y - cy * 64) % 8;
         cx -= this.getMinX();
         cy -= this.getMinY();
         ServerMap.ServerCell cell = this.getCell(cx, cy);
         if (cell != null && cell.isLoaded) {
            IsoChunk c = cell.chunks[chx][chy];
            return c == null ? null : c.getGridSquare(sqx, sqy, z);
         } else {
            return null;
         }
      }
   }

   public void setGridSquare(int x, int y, int z, IsoGridSquare sq) {
      int cx = this.worldSquareToServerCellXY(x);
      int cy = this.worldSquareToServerCellXY(y);
      int chx = (x - cx * 64) / 8;
      int chy = (y - cy * 64) / 8;
      int sqx = (x - cx * 64) % 8;
      int sqy = (y - cy * 64) % 8;
      cx -= this.getMinX();
      cy -= this.getMinY();
      ServerMap.ServerCell cell = this.getCell(cx, cy);
      if (cell != null) {
         IsoChunk c = cell.chunks[chx][chy];
         if (c != null) {
            c.setSquare(sqx, sqy, z, sq);
         }
      }
   }

   public IsoChunk getChunk(int wx, int wy) {
      int cx = this.worldChunkToServerCellXY(wx);
      int cy = this.worldChunkToServerCellXY(wy);
      int chx = (wx - cx * 8) % 8;
      int chy = (wy - cy * 8) % 8;
      cx -= this.getMinX();
      cy -= this.getMinY();
      ServerMap.ServerCell cell = this.getCell(cx, cy);
      return cell != null && cell.isLoaded ? cell.chunks[chx][chy] : null;
   }

   public boolean getChunkIsCorrupt(int wx, int wy) {
      int cx = this.worldChunkToServerCellXY(wx) - this.getMinX();
      int cy = this.worldChunkToServerCellXY(wy) - this.getMinY();
      ServerMap.ServerCell cell = this.getCell(cx, cy);
      return cell != null && cell.isLoaded ? !cell.corruptChunks.isEmpty() && cell.corruptChunks.contains((wx << 16) + wy) : false;
   }

   public void setSoftResetChunk(IsoChunk chunk) {
      int cx = this.worldChunkToServerCellXY(chunk.wx) - this.getMinX();
      int cy = this.worldChunkToServerCellXY(chunk.wy) - this.getMinY();
      if (!this.isInvalidCell(cx, cy)) {
         ServerMap.ServerCell cell = this.getCell(cx, cy);
         if (cell == null) {
            cell = new ServerMap.ServerCell();
            cell.isLoaded = true;
            this.cellMap[cy * this.width + cx] = cell;
         }

         int chx = (chunk.wx - cx * 8) % 8;
         int chy = (chunk.wy - cy * 8) % 8;
         cell.chunks[chx][chy] = chunk;
      }
   }

   public void clearSoftResetChunk(IsoChunk chunk) {
      int cx = this.worldChunkToServerCellXY(chunk.wx) - this.getMinX();
      int cy = this.worldChunkToServerCellXY(chunk.wy) - this.getMinY();
      ServerMap.ServerCell cell = this.getCell(cx, cy);
      if (cell != null) {
         int chx = (chunk.wx - cx * 8) % 8;
         int chy = (chunk.wy - cy * 8) % 8;
         cell.chunks[chx][chy] = null;
      }
   }

   private static final class DistToCellComparator implements Comparator<ServerMap.ServerCell> {
      private final Vector2[] pos = new Vector2[1024];
      private int posCount;

      public DistToCellComparator() {
         for (int i = 0; i < this.pos.length; i++) {
            this.pos[i] = new Vector2();
         }
      }

      public void init() {
         this.posCount = 0;

         for (int n = 0; n < GameServer.udpEngine.connections.size(); n++) {
            UdpConnection c = GameServer.udpEngine.connections.get(n);
            if (c.isFullyConnected()) {
               for (int playerIndex = 0; playerIndex < 4; playerIndex++) {
                  if (c.players[playerIndex] != null) {
                     this.pos[this.posCount].set(c.players[playerIndex].getX(), c.players[playerIndex].getY());
                     this.posCount++;
                  }
               }
            }
         }
      }

      /** pzopt: loops=B1441, what compare works out for one of its cells. */
      float pzoptScore(ServerMap.ServerCell cell) { // pzopt: loops=B1441
         float score = Float.MAX_VALUE; // pzopt: loops=B1441
         for (int i = 0; i < this.posCount; i++) { // pzopt: loops=B1441
            score = Math.min(score, this.distToCell(this.pos[i].x, this.pos[i].y, cell)); // pzopt: loops=B1441
         } // pzopt: loops=B1441
         return score; // pzopt: loops=B1441
      } // pzopt: loops=B1441

      public int compare(ServerMap.ServerCell a, ServerMap.ServerCell b) {
         float aScore = Float.MAX_VALUE;
         float bScore = Float.MAX_VALUE;

         for (int i = 0; i < this.posCount; i++) {
            float x = this.pos[i].x;
            float y = this.pos[i].y;
            aScore = Math.min(aScore, this.distToCell(x, y, a));
            bScore = Math.min(bScore, this.distToCell(x, y, b));
         }

         return Float.compare(aScore, bScore);
      }

      private float distToCell(float x, float y, ServerMap.ServerCell cell) {
         int minX = cell.wx * 64;
         int minY = cell.wy * 64;
         int maxX = minX + 64;
         int maxY = minY + 64;
         float closestX = x;
         float closestY = y;
         if (x < minX) {
            closestX = minX;
         } else if (x > maxX) {
            closestX = maxX;
         }

         if (y < minY) {
            closestY = minY;
         } else if (y > maxY) {
            closestY = maxY;
         }

         return IsoUtils.DistanceToSquared(x, y, closestX, closestY);
      }
   }

   private enum EThreadCommand {
      SaveCell,
      Quit;
   }

   public static final class ServerCell {
      private float pzoptScore; // pzopt: loops=B1441, main thread, written right before the sort that reads it
      public int wx;
      public int wy;
      public boolean isLoaded;
      public boolean physicsCheck;
      public final IsoChunk[][] chunks = new IsoChunk[8][8];
      private final HashSet<RoomDef> unexploredRooms = new HashSet<>();
      private static final ServerChunkLoader chunkLoader = new ServerChunkLoader();
      private static final ArrayList<ServerMap.ServerCell> loaded = new ArrayList<>();
      private boolean startedLoading;
      public boolean cancelLoading;
      public boolean loadingWasCancelled;
      private static final ArrayList<ServerMap.ServerCell> loaded2 = new ArrayList<>();
      private boolean doingRecalc;
      private final UpdateLimit hotSaveFrequency = new UpdateLimit(1000L);
      public final List<Integer> corruptChunks = new ArrayList<>();

      public void Load2() {
         long start = System.nanoTime();
         this.RecalcAll2();
         if (ServerMap.mapLoading) {
            DebugType.MapLoading.debugln("loaded2=" + loaded2);
         }

         float time = (float)(System.nanoTime() - start) / 1000000.0F;
         if (ServerMap.mapLoading) {
            DebugType.MapLoading.debugln("finish loading cell " + this.wx + "," + this.wy + " ms=" + time);
         }

         this.loadVehicles();
      }

      private void loadVehicles() {
         for (int cx = 0; cx < 8; cx++) {
            for (int cy = 0; cy < 8; cy++) {
               IsoChunk chunk = this.chunks[cx][cy];
               if (chunk != null && !chunk.isNewChunk()) {
                  VehiclesDB2.instance.loadChunkMain(chunk);
               }
            }
         }
      }

      public void RecalcAll2() {
         int sx = this.wx * 8 * 8;
         int sy = this.wy * 8 * 8;
         int ex = sx + 64;
         int ey = sy + 64;

         for (RoomDef def : this.unexploredRooms) {
            def.indoorZombies--;
         }

         this.unexploredRooms.clear();
         this.isLoaded = true;
         int minLevel = Integer.MAX_VALUE;
         int maxLevel = Integer.MIN_VALUE;

         for (int chunkY = 0; chunkY < 8; chunkY++) {
            for (int chunkX = 0; chunkX < 8; chunkX++) {
               IsoChunk chunk = this.getChunk(chunkX, chunkY);
               if (chunk != null) {
                  minLevel = PZMath.min(minLevel, chunk.getMinLevel());
                  maxLevel = PZMath.max(maxLevel, chunk.getMaxLevel());
               }
            }
         }

         for (int z = 1; z <= maxLevel; z++) {
            for (int x = -1; x < 65; x++) {
               IsoGridSquare sq = ServerMap.instance.getGridSquare(sx + x, sy - 1, z);
               if (sq != null && !sq.getObjects().isEmpty()) {
                  IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
               } else if (x >= 0 && x < 64) {
                  sq = ServerMap.instance.getGridSquare(sx + x, sy, z);
                  if (sq != null && !sq.getObjects().isEmpty()) {
                     IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
                  }
               }

               sq = ServerMap.instance.getGridSquare(sx + x, sy + 64, z);
               if (sq != null && !sq.getObjects().isEmpty()) {
                  IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
               } else if (x >= 0 && x < 64) {
                  ServerMap.instance.getGridSquare(sx + x, sy + 64 - 1, z);
                  if (sq != null && !sq.getObjects().isEmpty()) {
                     IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
                  }
               }
            }

            for (int y = 0; y < 64; y++) {
               IsoGridSquare sq = ServerMap.instance.getGridSquare(sx - 1, sy + y, z);
               if (sq != null && !sq.getObjects().isEmpty()) {
                  IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
               } else {
                  sq = ServerMap.instance.getGridSquare(sx, sy + y, z);
                  if (sq != null && !sq.getObjects().isEmpty()) {
                     IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
                  }
               }

               sq = ServerMap.instance.getGridSquare(sx + 64, sy + y, z);
               if (sq != null && !sq.getObjects().isEmpty()) {
                  IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
               } else {
                  sq = ServerMap.instance.getGridSquare(sx + 64 - 1, sy + y, z);
                  if (sq != null && !sq.getObjects().isEmpty()) {
                     IsoWorld.instance.currentCell.EnsureSurroundNotNull(sq.x, sq.y, z);
                  }
               }
            }
         }

         for (int z = minLevel; z <= maxLevel; z++) {
            for (int x = 0; x < 64; x++) {
               IsoGridSquare sq = ServerMap.instance.getGridSquare(sx + x, sy, z);
               if (sq != null) {
                  sq.RecalcAllWithNeighbours(true);
               }

               sq = ServerMap.instance.getGridSquare(sx + x, ey - 1, z);
               if (sq != null) {
                  sq.RecalcAllWithNeighbours(true);
               }
            }

            for (int y = 0; y < 64; y++) {
               IsoGridSquare sq = ServerMap.instance.getGridSquare(sx, sy + y, z);
               if (sq != null) {
                  sq.RecalcAllWithNeighbours(true);
               }

               sq = ServerMap.instance.getGridSquare(ex - 1, sy + y, z);
               if (sq != null) {
                  sq.RecalcAllWithNeighbours(true);
               }
            }
         }

         int nSquares = 64;

         for (int cx = 0; cx < 8; cx++) {
            for (int cy = 0; cy < 8; cy++) {
               IsoChunk chunk = this.chunks[cx][cy];
               if (chunk != null) {
                  chunk.loaded = true;

                  for (int i = 0; i < 64; i++) {
                     for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
                        int squaresIndexOfLevel = chunk.squaresIndexOfLevel(z);
                        IsoGridSquare g = chunk.squares[squaresIndexOfLevel][i];
                        if (g != null) {
                           if (g.getRoom() != null && !g.getRoom().def.explored) {
                              this.unexploredRooms.add(g.getRoom().def);
                           }

                           g.propertiesDirty = true;
                        }
                     }
                  }
               }
            }
         }

         for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
               if (this.chunks[x][y] != null) {
                  this.chunks[x][y].doLoadGridsquare();
               }
            }
         }

         for (RoomDef def : this.unexploredRooms) {
            def.indoorZombies++;
            if (def.indoorZombies == 1) {
               try {
                  VirtualZombieManager.instance.tryAddIndoorZombies(def, false);
               } catch (Exception e) {
                  DebugType.General.printException(e, LogSeverity.Error);
               }
            }
         }

         this.isLoaded = true;
      }

      public void Unload() {
         if (ServerMap.mapLoading) {
            DebugType.MapLoading
               .debugln(
                  "Unloading cell: "
                     + this.wx
                     + ", "
                     + this.wy
                     + " ("
                     + ServerMap.instance.toWorldCellX(this.wx)
                     + ", "
                     + ServerMap.instance.toWorldCellY(this.wy)
                     + ")"
               );
         }

         for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
               IsoChunk chunk = this.chunks[x][y];
               if (chunk != null) {
                  chunk.removeFromWorld();
                  chunk.loadVehiclesObject = null;

                  for (int i = 0; i < chunk.vehicles.size(); i++) {
                     BaseVehicle vehicle = chunk.vehicles.get(i);
                     VehiclesDB2.instance.updateVehicle(vehicle);
                  }

                  chunkLoader.addSaveUnloadedJob(chunk);
                  this.chunks[x][y] = null;
               }
            }
         }

         for (RoomDef def : this.unexploredRooms) {
            def.indoorZombies--;
         }
      }

      public void Save(boolean worker) {
         if (this.isLoaded) {
            for (int x = 0; x < 8; x++) {
               for (int y = 0; y < 8; y++) {
                  IsoChunk chunk = this.chunks[x][y];
                  if (chunk != null) {
                     try {
                        chunkLoader.addSaveLoadedJob(chunk);
                     } catch (Exception e) {
                        DebugType.General.printException(e, LogSeverity.Error);
                        LoggerManager.getLogger("map").write(e);
                     }
                  }
               }
            }

            if (!worker) {
               chunkLoader.updateSaved();
            }
         }
      }

      public void UpdateVehicle() {
         if (this.isLoaded) {
            for (int x = 0; x < 8; x++) {
               for (int y = 0; y < 8; y++) {
                  IsoChunk chunk = this.chunks[x][y];
                  if (chunk != null) {
                     try {
                        for (int i = 0; i < chunk.vehicles.size(); i++) {
                           BaseVehicle vehicle = chunk.vehicles.get(i);
                           VehiclesDB2.instance.updateVehicle(vehicle);
                        }
                     } catch (Exception e) {
                        DebugType.General.printException(e, LogSeverity.Error);
                        LoggerManager.getLogger("map").write(e);
                     }
                  }
               }
            }
         }
      }

      public void saveChunk(IsoChunk chunk) {
         if (this.isLoaded) {
            if (chunk != null) {
               chunkLoader.addSaveLoadedJob(chunk);
            }
         }
      }

      public void update() {
         boolean shouldProcessHotSaves = this.hotSaveFrequency.Check();

         for (int x = 0; x < 8; x++) {
            for (int y = 0; y < 8; y++) {
               IsoChunk chunk = this.chunks[x][y];
               if (chunk != null) {
                  chunk.update();
                  if (shouldProcessHotSaves && chunk.requiresHotSave) {
                     this.saveChunk(chunk);
                     chunk.requiresHotSave = false;
                  }
               }
            }
         }

         this.physicsCheck = false;
      }

      public IsoChunk getChunk(int x, int y) {
         if (x >= 0 && x < 8 && y >= 0 && y < 8) {
            IsoChunk chunk = this.chunks[x][y];
            if (chunk != null) {
               return chunk;
            }
         }

         return null;
      }

      public int getWX() {
         return this.wx;
      }

      public int getWY() {
         return this.wy;
      }
   }

   public final class WorkerThread extends Thread {
      boolean quit;
      final LinkedBlockingQueue<ServerMap.WorkerThreadCommand> commandQ = new LinkedBlockingQueue<>();

      @Override
      public void run() {
         while (!this.quit) {
            try {
               this.runInner();
            } catch (Exception ex) {
               DebugType.General.printException(ex, LogSeverity.Error);
            }
         }
      }

      private void runInner() throws InterruptedException, IOException {
         ServerMap.WorkerThreadCommand command = this.commandQ.take();
         switch (command.e) {
            case SaveCell:
               command.cell.Save(true);
               break;
            case Quit:
               this.quit = true;
         }
      }

      void putCommand(ServerMap.EThreadCommand e, ServerMap.ServerCell cell) {
         ServerMap.WorkerThreadCommand command = new ServerMap.WorkerThreadCommand();
         command.e = e;
         command.cell = cell;

         while (true) {
            try {
               this.commandQ.put(command);
               return;
            } catch (InterruptedException var5) {
            }
         }
      }
   }

   private static final class WorkerThreadCommand {
      ServerMap.EThreadCommand e;
      ServerMap.ServerCell cell;
   }
}
