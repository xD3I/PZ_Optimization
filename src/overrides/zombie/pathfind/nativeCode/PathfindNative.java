package zombie.pathfind.nativeCode;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.Lua.LuaManager;
import zombie.ai.astar.Mover;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.Core;
import zombie.core.math.PZMath;
import zombie.debug.DebugLog;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.debug.LineDrawer;
import zombie.debug.LogSeverity;
import zombie.gameStates.DebugChunkState;
import zombie.gameStates.IngameState;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.network.GameServer;
import zombie.pathfind.IPathfinder;
import zombie.pathfind.PolygonalMap2;
import zombie.pathfind.TestRequest;
import zombie.vehicles.BaseVehicle;

public class PathfindNative {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.pathfind.nativeCode.PathfindNative"); // pzopt
   }

   private static final int LOG_SEVERITY_ERROR = 2;
   private static final IsoDirections[] DIRECTIONS = IsoDirections.values();
   public static final PathfindNative instance = new PathfindNative();
   public static boolean useNativeCode = true;
   private final HashMap<BaseVehicle, VehicleState> vehicleState = new HashMap<>();
   private final java.util.function.Consumer<BaseVehicle> pzoptVehicleTick = this::pzoptVehicleTick; // pzopt: loops=J19, one object for every call
   private final pzopt.SetArray<BaseVehicle> pzoptVehicles = new pzopt.SetArray<>(); // pzopt: loops=K21, game thread only (updateMain)
   private int testZ;
   final ByteBuffer requestBb = ByteBuffer.allocateDirect(47); // pzopt: devPathReach=record reads it on the path thread
   private final PathFindRequest request = new PathFindRequest();
   private final TestRequest finder = new TestRequest();
   private boolean testRequestAdded;

   public static void init() {
      String libSuffix = "";
      if ("1".equals(System.getProperty("zomboid.debuglibs.pathfind"))) {
         DebugLog.log("***** Loading debug version of PZPathFind");
         libSuffix = "d";
      }

      if (System.getProperty("os.name").contains("OS X")) {
         System.loadLibrary("PZPathFind");
      } else {
         System.loadLibrary("PZPathFind64" + libSuffix);
      }
   }

   public static native void initWorld(int var0, int var1, int var2, int var3, boolean var4);

   public static native void destroyWorld();

   public static native void freeMemoryAtExit();

   public static native void update();

   public static native void updateChunk(int var0, int var1, int var2, ByteBuffer var3);

   public static native void removeChunk(int var0, int var1);

   public static native void updateSquare(int var0, int var1, int var2, int var3, long var4, short var6, int var7, float var8, float var9);

   public static native void addVehicle(ByteBuffer var0);

   public static native void removeVehicle(int var0);

   public static native void teleportVehicle(ByteBuffer var0);

   public static native int findPath(ByteBuffer var0, ByteBuffer var1);

   public void init(IsoMetaGrid metaGrid) {
      initWorld(metaGrid.getMinX(), metaGrid.getMinY(), metaGrid.getWidth(), metaGrid.getHeight(), GameServer.server);
      if (pzopt.PathReach.FED || pzopt.PathReach.TIMED) pzopt.PathReach.newWorld(metaGrid.getMinX(), metaGrid.getMinY(), metaGrid.getWidth(), metaGrid.getHeight()); // pzopt: pathReach
      PathfindNativeThread.instance = new PathfindNativeThread();
      ByteBuffer bb = PathfindNativeThread.instance.pathBb;
      PathfindNativeThread.instance.pathBb.order(ByteOrder.BIG_ENDIAN);
      bb.clear();
      PathfindNativeThread.instance.setName("PathfindNativeThread");
      PathfindNativeThread.instance.setDaemon(true);
      PathfindNativeThread.instance.start();
   }

   public void stop() {
      if (pzopt.LoopAb.E7) this.pzoptSend(); // pzopt: loops=E7, the squares that waited go first
      PathfindNativeThread.instance.stopThread();
      PathfindNativeThread.instance.cleanup();
      PathfindNativeThread.instance = null;

      for (VehicleState state : this.vehicleState.values()) {
         state.release();
      }

      this.vehicleState.clear();
      this.testRequestAdded = false;
      destroyWorld();
   }

   public void checkUseNativeCode() {
      if (useNativeCode != DebugOptions.instance.pathfindUseNativeCode.getValue()) {
         if (useNativeCode) {
            this.stop();
         } else {
            PolygonalMap2.instance.stop();
         }

         useNativeCode = DebugOptions.instance.pathfindUseNativeCode.getValue();
         if (useNativeCode) {
            this.init(IsoWorld.instance.metaGrid);
         } else {
            PolygonalMap2.instance.init(IsoWorld.instance.metaGrid);
         }

         for (int playerIndex = 0; playerIndex < IsoPlayer.numPlayers; playerIndex++) {
            IsoChunkMap chunkMap = IsoWorld.instance.currentCell.getChunkMap(playerIndex);
            if (!chunkMap.ignore) {
               for (int y = 0; y < IsoChunkMap.chunkGridWidth; y++) {
                  for (int x = 0; x < IsoChunkMap.chunkGridWidth; x++) {
                     IsoChunk chunk = chunkMap.getChunk(x, y);
                     if (chunk != null) {
                        if (useNativeCode) {
                           this.addChunkToWorld(chunk);
                        } else {
                           PolygonalMap2.instance.addChunkToWorld(chunk);
                        }
                     }
                  }
               }
            }
         }

         for (BaseVehicle vehicle : IsoWorld.instance.currentCell.getVehicles()) {
            if (useNativeCode) {
               this.addVehicle(vehicle);
            } else {
               PolygonalMap2.instance.addVehicleToWorld(vehicle);
            }
         }
      }
   }

   public void addChunkToWorld(IsoChunk chunk) {
      if (pzopt.LoopAb.E7) this.pzoptSend(); // pzopt: loops=E7, the squares that waited go first
      ChunkUpdateTask task = ChunkUpdateTask.alloc().init(chunk);
      PathfindNativeThread.instance.chunkTaskQueue.add(task);
      PathfindNativeThread.instance.wake();
      chunk.loadedBits = (short)(chunk.loadedBits | 2);
   }

   public void removeChunkFromWorld(IsoChunk chunk) {
      if (pzopt.LoopAb.E7) this.pzoptSend(); // pzopt: loops=E7, the squares that waited go first
      if (PathfindNativeThread.instance != null) {
         ChunkRemoveTask task = ChunkRemoveTask.alloc().init(chunk);
         PathfindNativeThread.instance.chunkTaskQueue.add(task);
         PathfindNativeThread.instance.wake();
      }
   }

   public void squareChanged(IsoGridSquare square) {
      if ((square.chunk.loadedBits & 2) != 0) {
         if (pzopt.LoopAb.E7 && this.pzoptLater(square)) return; // pzopt: loops=E7
         for (int i = 0; i < DIRECTIONS.length; i++) {
            IsoDirections dir = DIRECTIONS[i];
            IsoGridSquare square2 = square.getAdjacentSquare(dir);
            if (square2 != null) {
               SquareUpdateTask task = SquareUpdateTask.alloc().init(square2);
               PathfindNativeThread.instance.squareTaskQueue.add(task);
            }
         }

         SquareUpdateTask task = SquareUpdateTask.alloc().init(square);
         PathfindNativeThread.instance.squareTaskQueue.add(task);
         PathfindNativeThread.instance.wake();
      }
   }

   /** // pzopt: loops=E7
    * pzopt: loops=E7, the squares whose state has to go to the path finder, each once, with the state it had at its last squareChanged, read
    * at that call as the game does: some of it (a wall's climbable bit asks the squares beside and above) changes later without a call, // pzopt: loops=E7
    * and the path finder of the game keeps the older state then. // pzopt: loops=E7
    */ // pzopt: loops=E7
   private final java.util.LinkedHashMap<IsoGridSquare, SquareUpdateTask> pzoptWaiting = pzopt.LoopAb.E7 ? new java.util.LinkedHashMap<>() : null; // pzopt: loops=E7
   private volatile boolean pzoptAnyWaiting; // pzopt: loops=E7, written under the lock of pzoptWaiting; path requests come from the frame workers too
   private final java.util.IdentityHashMap<IsoGridSquare, Object[]> pzoptAtCall = pzopt.LoopAb.E7 && pzopt.LoopCheck.ON ? new java.util.IdentityHashMap<>() : null; // pzopt: devLoopCheck, loops=E7, under the same lock
   private static long pzoptLateChanges; // pzopt: devLoopCheck, loops=E7, under the same lock

   private boolean pzoptLater(IsoGridSquare square) { // pzopt: loops=E7
      if (GameServer.server || Thread.currentThread() != zombie.GameWindow.gameThread || !pzopt.LoopAb.on(pzopt.LoopAb.I_E7)) { // pzopt: loops=E7
         this.pzoptSend(); // pzopt: loops=E7
         return false; // pzopt: loops=E7
      } // pzopt: loops=E7
      synchronized (this.pzoptWaiting) { // pzopt: loops=E7
         for (int i = 0; i < DIRECTIONS.length; i++) { // pzopt: loops=E7
            IsoGridSquare square2 = square.getAdjacentSquare(DIRECTIONS[i]); // pzopt: loops=E7
            if (square2 != null) this.pzoptWait(square2); // pzopt: loops=E7
         } // pzopt: loops=E7
         this.pzoptWait(square); // pzopt: loops=E7
         this.pzoptAnyWaiting = true; // pzopt: loops=E7
      } // pzopt: loops=E7
      return true; // pzopt: loops=E7
   } // pzopt: loops=E7

   private void pzoptWait(IsoGridSquare square) { // pzopt: loops=E7
      SquareUpdateTask task = this.pzoptWaiting.get(square); // pzopt: loops=E7
      if (task == null) this.pzoptWaiting.put(square, task = SquareUpdateTask.alloc()); // pzopt: loops=E7
      task.init(square); // pzopt: loops=E7
      if (pzopt.LoopCheck.ON) this.pzoptAtCall.put(square, pzoptSeen(square)); // pzopt: loops=E7
   } // pzopt: loops=E7

   private void pzoptSend() { // pzopt: loops=E7
      if (!this.pzoptAnyWaiting || PathfindNativeThread.instance == null) return; // pzopt: loops=E7
      synchronized (this.pzoptWaiting) { // pzopt: loops=E7
         if (pzopt.LoopCheck.ON) this.pzoptCheckWaiting(); // pzopt: loops=E7
         PathfindNativeThread.instance.squareTaskQueue.addAll(this.pzoptWaiting.values()); // pzopt: loops=E7
         this.pzoptWaiting.clear(); // pzopt: loops=E7
         this.pzoptAnyWaiting = false; // last: whoever reads false finds the squares in the queue // pzopt: loops=E7
      } // pzopt: loops=E7
      PathfindNativeThread.instance.wake(); // pzopt: loops=E7
   } // pzopt: loops=E7

   private static final String[] PZOPT_SEEN = {"bits", "cost", "load id", "chunk", "objects", "special objects", "solid or solidtrans", "floor", "roof", "building", "stairs", // pzopt: loops=E7
      "square N", "N roof", "N building", "N floor", "N solid", "N above", "square W", "W roof", "W building", "W floor", "W solid", "W above", "square above", "above sloped roof", "above collideN"}; // pzopt: loops=E7

   /** pzopt: devLoopCheck, loops=E7: the three values the path finder gets and what they were made from, in the order of PZOPT_SEEN. */
   private static Object[] pzoptSeen(IsoGridSquare sq) { // pzopt: loops=E7
      Object[] seen = new Object[PZOPT_SEEN.length]; // pzopt: loops=E7
      if (sq.chunk == null) return seen; // pzopt: loops=E7
      int k = 0; // pzopt: loops=E7
      seen[k++] = SquareUpdateTask.getBits(sq); // pzopt: loops=E7
      seen[k++] = SquareUpdateTask.getCost(sq); // pzopt: loops=E7
      seen[k++] = sq.chunk.getLoadID(); // pzopt: loops=E7
      seen[k++] = System.identityHashCode(sq.chunk); // pzopt: loops=E7
      seen[k++] = sq.getObjects().size(); // pzopt: loops=E7
      seen[k++] = sq.getSpecialObjects().size(); // pzopt: loops=E7
      seen[k++] = sq.isSolid() || sq.isSolidTrans(); // pzopt: loops=E7
      seen[k++] = sq.TreatAsSolidFloor(); // pzopt: loops=E7
      seen[k++] = sq.haveRoof; // pzopt: loops=E7
      seen[k++] = System.identityHashCode(sq.getBuilding()); // pzopt: loops=E7
      seen[k++] = sq.HasStairs(); // pzopt: loops=E7
      for (IsoDirections dir : new IsoDirections[] {IsoDirections.N, IsoDirections.W}) { // pzopt: loops=E7
         IsoGridSquare b = sq.getAdjacentSquare(dir); // pzopt: loops=E7
         seen[k++] = System.identityHashCode(b); // pzopt: loops=E7
         seen[k++] = b != null && b.haveRoof; // pzopt: loops=E7
         seen[k++] = b == null ? 0 : System.identityHashCode(b.getBuilding()); // pzopt: loops=E7
         seen[k++] = b != null && b.TreatAsSolidFloor(); // pzopt: loops=E7
         seen[k++] = b != null && (b.isSolid() || b.isSolidTrans()); // pzopt: loops=E7
         seen[k++] = b == null ? 0 : System.identityHashCode(IsoWorld.instance.currentCell.getGridSquare(b.x, b.y, b.z + 1)); // pzopt: loops=E7
      } // pzopt: loops=E7
      IsoGridSquare above = IsoWorld.instance.currentCell.getGridSquare(sq.x, sq.y, sq.z + 1); // pzopt: loops=E7
      seen[k++] = System.identityHashCode(above); // pzopt: loops=E7
      seen[k++] = above != null && above.HasSlopedRoof() && !above.HasEave(); // pzopt: loops=E7
      seen[k++] = above != null && above.has(zombie.iso.SpriteDetails.IsoFlagType.collideN); // pzopt: loops=E7
      return seen; // pzopt: loops=E7
   } // pzopt: loops=E7

   /** pzopt: devLoopCheck, loops=E7: every waiting task holds the state of the last call; and, for the log only, which squares have another state by now and what moved. */
   private void pzoptCheckWaiting() { // pzopt: loops=E7
      for (java.util.Map.Entry<IsoGridSquare, SquareUpdateTask> e : this.pzoptWaiting.entrySet()) { // pzopt: loops=E7
         IsoGridSquare sq = e.getKey(); // pzopt: loops=E7
         Object[] was = this.pzoptAtCall.get(sq); // pzopt: loops=E7
         pzopt.LoopCheck.count(pzopt.LoopAb.I_E7, was != null && (was[0] == null || pzoptHolds(e.getValue(), was))); // pzopt: loops=E7
         if (was == null || was[0] == null || sq.chunk == null) continue; // pzopt: loops=E7
         Object[] now = pzoptSeen(sq); // pzopt: loops=E7
         if (was[0].equals(now[0]) && was[1].equals(now[1]) && was[2].equals(now[2])) continue; // pzopt: loops=E7
         if (++pzoptLateChanges <= 60L || pzoptLateChanges % 500L == 0L) { // pzopt: loops=E7
            StringBuilder b = new StringBuilder("loop check: E7 late change ").append(pzoptLateChanges).append(" (the state at the call is sent) at ").append(sq.x).append(',').append(sq.y).append(',').append(sq.z) // pzopt: loops=E7
               .append(" in its chunk ").append(sq.x & 7).append(',').append(sq.y & 7).append(sq.chunk.loaded ? " loaded" : " loading").append(", bits ^ 0x").append(Long.toHexString((Long)was[0] ^ (Long)now[0])).append(", moved:"); // pzopt: loops=E7
            for (int i = 0; i < was.length; i++) { // pzopt: loops=E7
               if (!was[i].equals(now[i])) b.append(' ').append(PZOPT_SEEN[i]).append(' ').append(was[i]).append("->").append(now[i]).append(';'); // pzopt: loops=E7
            } // pzopt: loops=E7
            pzopt.Log.warn(b.toString()); // pzopt: loops=E7
         } // pzopt: loops=E7
      } // pzopt: loops=E7
      this.pzoptAtCall.clear(); // pzopt: loops=E7
   } // pzopt: loops=E7

   private static boolean pzoptHolds(SquareUpdateTask task, Object[] was) { // pzopt: loops=E7
      try { // pzopt: loops=E7
         String[] names = {"bits", "cost", "loadId"}; // pzopt: loops=E7
         for (int i = 0; i < 3; i++) { // pzopt: loops=E7
            java.lang.reflect.Field field = SquareUpdateTask.class.getDeclaredField(names[i]); // pzopt: loops=E7
            field.setAccessible(true); // pzopt: loops=E7
            if (!field.get(task).equals(was[i])) return false; // pzopt: loops=E7
         } // pzopt: loops=E7
         return true; // pzopt: loops=E7
      } catch (ReflectiveOperationException ex) { // pzopt: loops=E7
         return false; // pzopt: loops=E7
      } // pzopt: loops=E7
   } // pzopt: loops=E7

   public void addVehicle(BaseVehicle vehicle) {
      VehicleState state = this.vehicleState.get(vehicle);
      if (state == null) {
         state = VehicleState.alloc();
         this.vehicleState.put(vehicle, state);
      }

      state.init(vehicle);
      if (pzopt.PathReach.FED) pzopt.PathReach.world.vehicleOn(vehicle.getZ()); // pzopt: pathReach
      VehicleAddTask task = VehicleAddTask.alloc().init(vehicle);
      PathfindNativeThread.instance.vehicleTaskQueue.add(task);
      PathfindNativeThread.instance.wake();
   }

   public void removeVehicle(BaseVehicle vehicle) {
      VehicleState vehicleState1 = this.vehicleState.remove(vehicle);
      if (vehicleState1 != null) {
         vehicleState1.release();
      }

      if (PathfindNativeThread.instance != null) {
         VehicleRemoveTask task = VehicleRemoveTask.alloc().init(vehicle);
         PathfindNativeThread.instance.vehicleTaskQueue.add(task);
         PathfindNativeThread.instance.wake();
      }
   }

   public void updateVehicle(BaseVehicle vehicle) {
      if (pzopt.PathReach.FED) pzopt.PathReach.world.vehicleOn(vehicle.getZ()); // pzopt: pathReach
      VehicleUpdateTask task = VehicleUpdateTask.alloc().init(vehicle);
      PathfindNativeThread.instance.vehicleTaskQueue.add(task);
      PathfindNativeThread.instance.wake();
   }

   public PathFindRequest addRequest(
      IPathfinder pathfinder, Mover mover, float startX, float startY, float startZ, float targetX, float targetY, float targetZ, boolean avoidFarmingPlants
   ) {
      if (pzopt.LoopAb.E7) this.pzoptSend(); // pzopt: loops=E7, the path sees every change made before it was asked for
      this.cancelRequest(mover);
      PathFindRequest request = PathFindRequest.alloc().init(pathfinder, mover, startX, startY, startZ, targetX, targetY, targetZ, avoidFarmingPlants);
      PathfindNativeThread.instance.requestMap.put(mover, request);
      if (pzopt.PathReach.TIMED) pzopt.PathReach.asked(request); // pzopt: devPathReach
      PathRequestTask task = PathRequestTask.alloc().init(request);
      PathfindNativeThread.instance.requestTaskQueue.add(task);
      PathfindNativeThread.instance.wake();
      return request;
   }

   public void cancelRequest(Mover mover) {
      if (PathfindNativeThread.instance != null) {
         PathFindRequest request = PathfindNativeThread.instance.requestMap.remove(mover);
         if (request != null) {
            request.cancel = true;
         }
      }
   }

   /** pzopt: loops=J19, the body of updateMain's vehicle walk. */
   private void pzoptVehicleTick(BaseVehicle vehicle) { // pzopt: loops=J19
      VehicleState state = this.vehicleState.get(vehicle); // pzopt: loops=J19
      if (state != null && state.check()) { // pzopt: loops=J19
         this.updateVehicle(vehicle); // pzopt: loops=J19
      } // pzopt: loops=J19
   } // pzopt: loops=J19

   public void updateMain() {
      if (pzopt.LoopAb.E7) this.pzoptSend(); // pzopt: loops=E7, the squares that waited go first
      ConcurrentLinkedQueue<IPathfindTask> queue = PathfindNativeThread.instance.taskReturnQueue;

      for (IPathfindTask task = queue.poll(); task != null; task = queue.poll()) {
         task.release();
      }

      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K21)) { // pzopt: loops=K21, J19 without the iterator (HashSet.forEach is Iterable's); toArray walks the table in the iterator's order
         java.util.Set<BaseVehicle> pzoptSet = IsoWorld.instance.currentCell.getVehicles(); // pzopt: loops=K21
         Object[] pzoptArr = this.pzoptVehicles.of(pzoptSet); // pzopt: loops=K21
         if (pzopt.LoopCheck.due(pzopt.LoopAb.I_K21)) pzopt.LoopCheck.count(pzopt.LoopAb.I_K21, this.pzoptVehicles.same(pzoptSet)); // pzopt: devLoopCheck
         for (int pzoptI = 0, pzoptN = this.pzoptVehicles.n; pzoptI < pzoptN; pzoptI++) this.pzoptVehicleTick((BaseVehicle)pzoptArr[pzoptI]); // pzopt: loops=K21
         this.pzoptVehicles.done(); // pzopt: loops=K21
      } else // pzopt: loops=K21
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_J19)) { // pzopt: loops=J19, the vehicle HashSet's own forEach (the iterator's order, no iterator; updateVehicle changes no set)
         IsoWorld.instance.currentCell.getVehicles().forEach(this.pzoptVehicleTick); // pzopt: loops=J19
      } else // pzopt: loops=J19
      for (BaseVehicle vehicle : IsoWorld.instance.currentCell.getVehicles()) {
         VehicleState state = this.vehicleState.get(vehicle);
         if (state != null && state.check()) {
            this.updateVehicle(vehicle);
         }
      }

      ConcurrentLinkedQueue<PathFindRequest> requestToMain = PathfindNativeThread.instance.requestToMain;

      for (PathFindRequest request1 = requestToMain.poll(); request1 != null; request1 = requestToMain.poll()) {
         if (PathfindNativeThread.instance.requestMap.get(request1.mover) == request1) {
            PathfindNativeThread.instance.requestMap.remove(request1.mover);
         }

         if (pzopt.PathReach.TIMED) pzopt.PathReach.answered(request1, request1.cancel); // pzopt: devPathReach
         if (!request1.cancel) {
            if (request1.path.isEmpty()) {
               request1.finder.Failed(request1.mover);
            } else {
               request1.finder.Succeeded(request1.path, request1.mover);
            }
         }

         if (!request1.doNotRelease) {
            request1.release();
         }
      }
   }

   public int findPath(PathFindRequest request, ByteBuffer pathBB, boolean bRender) {
      this.requestBb.clear();
      this.requestBb.putFloat(request.startX);
      this.requestBb.putFloat(request.startY);
      this.requestBb.putFloat(request.startZ + 32.0F);
      this.requestBb.putFloat(request.targetX);
      this.requestBb.putFloat(request.targetY);
      this.requestBb.putFloat(request.targetZ + 32.0F);
      boolean bNPC = false;
      int moverType = 0;
      if (request.mover instanceof IsoPlayer isoPlayer && !(request.mover instanceof IsoAnimal)) {
         moverType = 1;
         bNPC = isoPlayer.isNpc();
      }

      if (request.mover instanceof IsoZombie) {
         moverType = 2;
      }

      this.requestBb.putInt(moverType);
      this.requestBb.put((byte)(bNPC ? 1 : 0));
      this.requestBb.put((byte)(request.canCrawl ? 1 : 0));
      this.requestBb.put((byte)(request.crawling ? 1 : 0));
      this.requestBb.put((byte)(request.ignoreCrawlCost ? 1 : 0));
      this.requestBb.put((byte)(request.canThump ? 1 : 0));
      this.requestBb.put((byte)(request.canClimbFences ? 1 : 0));
      this.requestBb.put((byte)(request.hasTarget ? 1 : 0));
      this.requestBb.put((byte)(request.canBend ? 1 : 0));
      this.requestBb.putInt(request.minLevel);
      this.requestBb.putInt(request.maxLevel);
      this.requestBb.put((byte)(bRender ? 1 : 0));
      this.requestBb.put((byte)(request.canClimbTallFences ? 1 : 0));
      this.requestBb.put((byte)(request.avoidFarmingPlants ? 1 : 0));
      pathBB.clear();
      return findPath(this.requestBb, pathBB);
   }

   public void render() {
      if (Core.debug) {
         if (IsoCamera.frameState.playerIndex == 0) {
            if (DebugOptions.instance.pathfindPathToMouseEnable.getValue()) {
               IsoPlayer player = IsoPlayer.players[0];
               if (player == null || player.isDead()) {
                  return;
               }

               if (GameKeyboard.isKeyPressed(209)) {
                  this.testZ = Math.max(this.testZ - 1, -32);
               }

               if (GameKeyboard.isKeyPressed(201)) {
                  this.testZ = Math.min(this.testZ + 1, 31);
               }

               float x = Mouse.getX();
               float y = Mouse.getY();
               int z = this.testZ;
               float targetX = IsoUtils.XToIso(x, y, z);
               float targetY = IsoUtils.YToIso(x, y, z);
               float targetZ = z;
               this.renderGridAtMouse(targetX, targetY, targetZ);
               this.pathToMouse(player.getX(), player.getY(), player.getZ(), targetX, targetY, targetZ, true);
            }
         }
      }
   }

   private void renderGridAtMouse(float targetX, float targetY, float targetZ) {
      int targetXi = PZMath.fastfloor(targetX);
      int targetYi = PZMath.fastfloor(targetY);
      int targetZi = PZMath.fastfloor(targetZ);

      for (int dy = -1; dy <= 2; dy++) {
         LineDrawer.addLine(targetXi - 1, targetYi + dy, targetZi, targetXi + 2, targetYi + dy, targetZi, 0.3F, 0.3F, 0.3F, null, false);
      }

      for (int dx = -1; dx <= 2; dx++) {
         LineDrawer.addLine(targetXi + dx, targetYi - 1, targetZi, targetXi + dx, targetYi + 2, targetZi, 0.3F, 0.3F, 0.3F, null, false);
      }

      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            float r = 0.3F;
            float g = 0.0F;
            float b = 0.0F;
            IsoGridSquare sq = IsoWorld.instance.currentCell.getGridSquare(targetXi + dx, targetYi + dy, targetZi);
            if (sq == null || sq.isSolid() || sq.isSolidTrans() || sq.HasStairs()) {
               LineDrawer.addLine(targetXi + dx, targetYi + dy, targetZi, targetXi + dx + 1, targetYi + dy + 1, targetZi, 0.3F, 0.0F, 0.0F, null, false);
            }
         }
      }

      float rgb = 0.5F;
      if (this.testZ < PZMath.fastfloor(IsoPlayer.getInstance().getZ())) {
         LineDrawer.addLine(
            targetXi + 0.5F,
            targetYi + 0.5F,
            targetZi,
            targetXi + 0.5F,
            targetYi + 0.5F,
            PZMath.fastfloor(IsoPlayer.getInstance().getZ()),
            0.5F,
            0.5F,
            0.5F,
            null,
            true
         );
      } else if (this.testZ > PZMath.fastfloor(IsoPlayer.getInstance().getZ())) {
         LineDrawer.addLine(
            targetXi + 0.5F,
            targetYi + 0.5F,
            targetZi,
            targetXi + 0.5F,
            targetYi + 0.5F,
            PZMath.fastfloor(IsoPlayer.getInstance().getZ()),
            0.5F,
            0.5F,
            0.5F,
            null,
            true
         );
      }
   }

   private void pathToMouse(float startX, float startY, float startZ, float targetX, float targetY, float targetZ, boolean avoidFarmingPlants) {
      if (this.testRequestAdded) {
         if (this.finder.done) {
            this.testRequestAdded = false;
            if (GameWindow.states.current == IngameState.instance && !GameTime.isGamePaused() && Mouse.isButtonDown(0) && GameKeyboard.isKeyDown(42)) {
               IsoPlayer.players[0].StopAllActionQueue();
               Object obj = LuaManager.env.rawget("ISPathFindAction_pathToLocationF");
               if (obj != null) {
                  LuaManager.caller.pcall(LuaManager.thread, obj, this.request.targetX, this.request.targetY, this.request.targetZ);
               }
            }
         }
      } else {
         this.finder.path.clear();
         this.finder.done = false;
         this.request.init(this.finder, IsoPlayer.getInstance(), startX, startY, startZ, targetX, targetY, targetZ, avoidFarmingPlants);
         this.request.doNotRelease = true;
         if (DebugOptions.instance.pathfindPathToMouseAllowCrawl.getValue()) {
            this.request.canCrawl = true;
            if (DebugOptions.instance.pathfindPathToMouseIgnoreCrawlCost.getValue()) {
               this.request.ignoreCrawlCost = true;
            }
         }

         if (DebugOptions.instance.pathfindPathToMouseAllowThump.getValue()) {
            this.request.canThump = true;
         }

         PathRequestTask task = PathRequestTask.alloc();
         task.init(this.request);
         PathfindNativeThread.instance.requestTaskQueue.add(task);
         this.testRequestAdded = true;
         PathfindNativeThread.instance.wake();
      }

      if (GameWindow.states.current == DebugChunkState.instance) {
         this.updateMain();
      }
   }

   private static void writeToStdErr(String message) {
      System.err.println(message);
   }

   private static void writeToLog(int severity, String message) {
      DebugType.General.write(severity >= 2 ? LogSeverity.Error : LogSeverity.Warning, message);
   }
}
