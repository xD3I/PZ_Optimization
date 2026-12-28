package zombie.iso;

import java.awt.Rectangle;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Stack;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;
import se.krka.kahlua.integration.annotations.LuaMethod;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import zombie.GameProfiler;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.IndieGL;
import zombie.MainThread;
import zombie.MovingObjectUpdateScheduler;
import zombie.ReanimatedPlayers;
import zombie.SandboxOptions;
import zombie.UsedFromLua;
import zombie.VirtualZombieManager;
import zombie.ZomboidFileSystem;
import zombie.GameProfiler.ProfileArea;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaHookManager;
import zombie.Lua.LuaManager;
import zombie.Lua.MapObjects;
import zombie.ai.astar.Mover;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoSurvivor;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.BoxedStaticValues;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.Translator;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.opengl.Shader;
import zombie.core.physics.RagdollControllerDebugRenderer;
import zombie.core.physics.WorldSimulation;
import zombie.core.profiling.AbstractPerformanceProfileProbe;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.random.Rand;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw.GenericDrawer;
import zombie.core.utils.IntGrid;
import zombie.core.utils.OnceEvery;
import zombie.debug.DebugLog;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.gameStates.GameLoadingState;
import zombie.input.JoypadManager;
import zombie.inventory.InventoryItem;
import zombie.iso.IsoGridOcclusionData.OcclusionFilter;
import zombie.iso.IsoGridSquare.CutawayNoDepthShader;
import zombie.iso.LosUtil.TestResults;
import zombie.iso.RoomDef.RoomRect;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.areas.BuildingScore;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.fboRenderChunk.FBORenderSnow;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.weather.ClimateManager;
import zombie.iso.weather.fx.IsoWeatherFX;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.popman.NetworkZombieSimulator;
import zombie.savefile.ClientPlayerDB;
import zombie.savefile.PlayerDB;
import zombie.scripting.objects.VehicleScript.Position;
import zombie.ui.UIManager;
import zombie.vehicles.BaseVehicle;

@UsedFromLua
public final class IsoCell {
   static { // pzopt: override marker
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.IsoCell"); // pzopt: override marker
   } // pzopt: override marker

   public static final int CELL_SIZE_IN_CHUNKS = 32;
   public static final int CELL_SIZE_IN_SQUARES = 256;
   public static int maxHeight = 32;
   public static Shader floorRenderShader;
   public static Shader wallRenderShader;
   public ArrayList<IsoGridSquare> trees = new ArrayList<>();
   public int minHeight;
   static final ArrayList<IsoGridSquare> stchoices = new ArrayList<>();
   public final IsoChunkMap[] chunkMap = new IsoChunkMap[4];
   public final ArrayList<IsoBuilding> buildingList = new ArrayList<>();
   private final ArrayList<IsoWindow> windowList = new ArrayList<>();
   private final Set<IsoMovingObject> objectList = new HashSet<>();
   private final ArrayList<IsoPushableObject> pushableObjectList = new ArrayList<>();
   private final HashMap<Integer, BuildingScore> buildingScores = new HashMap<>();
   private final ArrayList<IsoRoom> roomList = new ArrayList<>();
   private final ArrayList<IsoObject> staticUpdaterObjectList = new ArrayList<>();
   private final Set<IsoObject> staticUpdaterObjectSet = new HashSet<>();
   private final ArrayList<IsoZombie> zombieList = new ArrayList<>();
   private final ArrayList<IsoGameCharacter> remoteSurvivorList = new ArrayList<>();
   private final Set<IsoMovingObject> removeList = new HashSet<>();
   private final Set<IsoMovingObject> addList = new HashSet<>();
   private final ArrayList<IsoObject> processIsoObject = new ArrayList<>();
   private final Set<IsoObject> processIsoObjectSet = new HashSet<>();
   private final Set<IsoObject> processIsoObjectRemove = new HashSet<>();
   private final ArrayList<InventoryItem> processItems = pzopt.LoopAb.S3 ? new pzopt.ProcessList<>() : new ArrayList<>(); // pzopt: loops=S3
   private final Set<InventoryItem> processItemsRemove = new HashSet<>();
   private final ArrayList<IsoWorldInventoryObject> processWorldItems = pzopt.LoopAb.S3 ? new pzopt.ProcessList<>() : new ArrayList<>(); // pzopt: loops=S3
   public final Set<IsoWorldInventoryObject> processWorldItemsRemove = new HashSet<>();
   private final IsoGridSquare[][] gridSquares = GameServer.server ? null : new IsoGridSquare[4][];
   public static final boolean ENABLE_SQUARE_CACHE = false;
   private int height;
   private int width;
   private int worldX;
   private int worldY;
   public IntGrid dangerScore;
   private boolean safeToAdd = true;
   private final Stack<IsoLightSource> lamppostPositions = new Stack<>();
   public final ArrayList<IsoRoomLight> roomLights = new ArrayList<>();
   private final ArrayList<IsoHeatSource> heatSources = new ArrayList<>();
   public final Set<BaseVehicle> addVehicles = new HashSet<>();
   public final Set<BaseVehicle> vehicles = new HashSet<>();
   public static final int ISOANGLEFACTOR = 3;
   private static Stack<BuildingScore> buildingscores = new Stack<>();
   public static final int RTF_SolidFloor = 1;
   public static final int RTF_VegetationCorpses = 2;
   public static final int RTF_MinusFloorCharacters = 4;
   public static final int RTF_ShadedFloor = 8;
   public static final int RTF_Shadows = 16;
   public static final ArrayList<IsoGridSquare> ShadowSquares = new ArrayList<>(1000);
   public static final ArrayList<IsoGridSquare> MinusFloorCharacters = new ArrayList<>(1000);
   public static final ArrayList<IsoGridSquare> SolidFloor = new ArrayList<>(5000);
   public static final ArrayList<IsoGridSquare> ShadedFloor = new ArrayList<>(5000);
   public static final ArrayList<IsoGridSquare> VegetationCorpses = new ArrayList<>(5000);
   private final Map<String, Texture> stencilTexture = new HashMap<>();
   private final List<IsoCell.StencilArea> stencilAreas = new ArrayList<>();
   public int deferredCharacterTick;
   private int snowFracTarget;
   static int wx;
   static int wy;
   final KahluaTable[] drag = new KahluaTable[4];
   final ArrayList<IsoSurvivor> survivorList = new ArrayList<>();
   private static IsoCell instance;
   private int currentLx;
   private int currentLy;
   private int currentLz;
   private float rainScroll;
   private float rainAlphaMax = 0.6F;
   protected int rainIntensity;
   protected int rainSpeed = 6;
   public boolean occludedByOrphanStructureFlag;
   public long playerPeekedRoomId = -1L;
   public final ArrayList<ArrayList<IsoBuilding>> playerOccluderBuildings = new ArrayList<>(4);
   public final long[] playerWindowPeekingRoomId = new long[4];
   public final boolean[] playerCutawaysDirty = new boolean[4];
   final Vector2 tempCutawaySqrVector = new Vector2();
   ArrayList<ArrayList<Long>> tempPrevPlayerCutawayRoomIds = new ArrayList<>(4);
   public ArrayList<ArrayList<Long>> tempPlayerCutawayRoomIds = new ArrayList<>(4);
   public final IsoDirections[] lastPlayerDir = new IsoDirections[4];
   final Rectangle buildingRectTemp = new Rectangle();
   public final ArrayList<ArrayList<IsoBuilding>> zombieOccluderBuildings = new ArrayList<>(4);
   public final ArrayList<ArrayList<IsoBuilding>> otherOccluderBuildings = new ArrayList<>(4);
   final int mustSeeSquaresRadius = 4;
   final int mustSeeSquaresGridSize = 10;
   public final ArrayList<IsoGridSquare> gridSquaresTempLeft = new ArrayList<>(100);
   public final ArrayList<IsoGridSquare> gridSquaresTempRight = new ArrayList<>(100);
   private IsoWeatherFX weatherFx;
   private OnceEvery dangerUpdate = new OnceEvery(0.4F, false);
   private Thread lightInfoUpdate;
   long lastServerItemsUpdate = System.currentTimeMillis();
   private final Stack<IsoRoom> spottedRooms = new Stack<>();
   private IsoZombie fakeZombieForHit;

   public static int getMaxHeight() {
      return maxHeight;
   }

   public static int getCellSizeInChunks() {
      return 32;
   }

   public static int getCellSizeInSquares() {
      return 256;
   }

   public LotHeader getCurrentLotHeader() {
      IsoGameCharacter isoGameCharacter = IsoCamera.getCameraCharacter();
      IsoChunk ch = this.getChunkForGridSquare(
         PZMath.fastfloor(isoGameCharacter.getX()), PZMath.fastfloor(isoGameCharacter.getY()), PZMath.fastfloor(isoGameCharacter.getZ())
      );
      return ch.lotheader;
   }

   public IsoChunkMap getChunkMap(int pl) {
      return this.chunkMap[pl];
   }

   public IsoGridSquare getFreeTile(RoomDef def) {
      stchoices.clear();

      for (int n = 0; n < def.rects.size(); n++) {
         RoomRect rect = def.rects.get(n);

         for (int x = rect.x; x < rect.x + rect.w; x++) {
            for (int y = rect.y; y < rect.y + rect.h; y++) {
               IsoGridSquare g = this.getGridSquare(x, y, def.level);
               if (g != null) {
                  g.setCachedIsFree(false);
                  g.setCacheIsFree(false);
                  if (g.isFree(false)) {
                     stchoices.add(g);
                  }
               }
            }
         }
      }

      if (stchoices.isEmpty()) {
         return null;
      }

      IsoGridSquare sq = stchoices.get(Rand.Next(stchoices.size()));
      stchoices.clear();
      return sq;
   }

   public static Stack<BuildingScore> getBuildings() {
      return buildingscores;
   }

   public static void setBuildings(Stack<BuildingScore> scores) {
      buildingscores = scores;
   }

   public IsoChunk getChunkForGridSquare(int x, int y, int z) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L13) && IsoPlayer.numPlayers == 1 && !GameServer.server) { // pzopt: loops=L13, one chunk map, one unsigned range test per axis
         IsoChunkMap map = this.chunkMap[0]; // pzopt: loops=L13
         IsoChunk found = map.ignore ? null : map.pzoptChunkAt(x - map.getWorldXMinTiles(), y - map.getWorldYMinTiles()); // pzopt: loops=L13
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L13, found == this.pzoptChunkForSquareStock(x, y)); // pzopt: devLoopCheck
         return found; // pzopt: loops=L13
      } // pzopt: loops=L13
      if (GameServer.server) {
         return ServerMap.instance.getChunk(x / 8, y / 8);
      }

      int ox = x;
      int oy = y;

      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         if (!this.chunkMap[n].ignore) {
            x = ox;
            y = oy;
            x -= this.chunkMap[n].getWorldXMinTiles();
            y -= this.chunkMap[n].getWorldYMinTiles();
            if (x >= 0 && y >= 0) {
               x /= 8;
               y /= 8;
               IsoChunk c = this.chunkMap[n].getChunk(x, y);
               if (c != null) {
                  return c;
               }
            }
         }
      }

      return null;
   }

   public IsoChunk getChunk(int wx, int wy) {
      if (IsoPlayer.numPlayers == 1 && pzopt.LoopAb.on(pzopt.LoopAb.I_L33)) { // pzopt: loops=L33
         IsoChunkMap only = this.chunkMap[0]; // pzopt: loops=L33
         IsoChunk found = only.ignore ? null : only.pzoptWorldChunk(wx, wy); // pzopt: loops=L33
         if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck (a loader thread may ask while the map scrolls: two reads of a moving map)
            pzopt.LoopCheck.count(pzopt.LoopAb.I_L33, found == (only.ignore ? null : only.getChunk(wx - only.getWorldXMin(), wy - only.getWorldYMin()))); // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
         return found; // pzopt: loops=L33
      } // pzopt: loops=L33
      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         IsoChunkMap chunkMap = this.chunkMap[n];
         if (!chunkMap.ignore) {
            IsoChunk chunk = chunkMap.getChunk(wx - chunkMap.getWorldXMin(), wy - chunkMap.getWorldYMin());
            if (chunk != null) {
               return chunk;
            }
         }
      }

      return null;
   }

   public boolean getChunkIsCorrupt(int wx, int wy) {
      if (IsoChunkMap.SharedChunks.containsKey((wx << 16) + wy)) {
         return false;
      }

      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         IsoChunkMap playerChunkMap = this.chunkMap[n];
         if (!playerChunkMap.ignore
            && wx >= playerChunkMap.getWorldXMin()
            && wx < playerChunkMap.getWorldXMin() + IsoChunkMap.chunkGridWidth
            && wy >= playerChunkMap.getWorldYMin()
            && wy < playerChunkMap.getWorldYMin() + IsoChunkMap.chunkGridWidth) {
            return true;
         }
      }

      return false;
   }

   public IsoCell(int width, int height) {
      IsoWorld.instance.currentCell = this;
      instance = this;
      this.width = width;
      this.height = height;

      for (int n = 0; n < 4; n++) {
         this.chunkMap[n] = new IsoChunkMap(this);
         this.chunkMap[n].playerId = n;
         this.chunkMap[n].ignore = n > 0;
         this.tempPlayerCutawayRoomIds.add(new ArrayList<>());
         this.tempPrevPlayerCutawayRoomIds.add(new ArrayList<>());
         this.playerOccluderBuildings.add(new ArrayList<>(5));
         this.zombieOccluderBuildings.add(new ArrayList<>(5));
         this.otherOccluderBuildings.add(new ArrayList<>(5));
      }

      WorldReuserThread.instance.run();
   }

   private Texture getStencilTexture(String filename) {
      if (this.stencilTexture.get(filename) == null) {
         this.stencilTexture.put(filename, Texture.getSharedTexture(filename));
      }

      return this.stencilTexture.get(filename);
   }

   public void drawStencilMask() {
      IndieGL.glClear(1280);
      this.stencilAreas.clear();
      this.drawStencilMask(
         "media/mask_transparency_player.png",
         IsoCamera.getOffscreenWidth(IsoPlayer.getPlayerIndex()) / 2,
         IsoCamera.getOffscreenHeight(IsoPlayer.getPlayerIndex()) / 2,
         PZMath.fastfloor(IsoCamera.getRightClickOffX()),
         PZMath.fastfloor(IsoCamera.getRightClickOffY())
      );
      if (IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex).isAnyAimKeyDown()) {
         this.drawStencilMask(
            "media/mask_transparency_cursor.png", pzopt.AimPointer.x(IsoPlayer.getPlayerIndex()), pzopt.AimPointer.y(IsoPlayer.getPlayerIndex()), 0, 0 // pzopt: simRateHz, the see-through spot moves with the drawn cursor
         );
      }
   }

   private void drawStencilMask(String filename, int x, int y, int offX, int offY) {
      Texture tex2 = this.getStencilTexture(filename);
      if (tex2 != null) {
         IndieGL.glStencilMask(255);
         IndieGL.glDepthMask(false);
         int px = x - tex2.getWidth() / 1;
         int py = y - tex2.getHeight() / 1;
         IndieGL.enableStencilTest();
         IndieGL.enableAlphaTest();
         IndieGL.glAlphaFunc(516, 0.1F);
         IndieGL.glStencilFunc(519, 128, 255);
         IndieGL.glStencilOp(7680, 7680, 7681);
         IndieGL.glColorMask(false, false, false, false);
         tex2.renderstrip(px - offX, py - offY, tex2.getWidth() * 2, tex2.getHeight() * 2, 1.0F, 1.0F, 1.0F, 1.0F, null);
         IndieGL.glColorMask(true, true, true, true);
         IndieGL.glStencilFunc(519, 0, 255);
         IndieGL.glStencilOp(7680, 7680, 7680);
         IndieGL.glStencilMask(127);
         IndieGL.glAlphaFunc(519, 0.0F);
         int stencilX1 = px - offX;
         int stencilY1 = py - offY;
         int stencilX2 = stencilX1 + tex2.getWidth() * 2;
         int stencilY2 = stencilY1 + tex2.getHeight() * 2;
         this.stencilAreas.add(new IsoCell.StencilArea(stencilX1, stencilY1, stencilX2, stencilY2, x, y, tex2.getWidth(), tex2.getHeight(), offX, offY));
      }
   }

   public boolean isInStencil(float sx, float sy) {
      for (IsoCell.StencilArea stencilArea : this.stencilAreas) {
         if (sx + 64.0F > stencilArea.stencilX1
            && sx - 64.0F < stencilArea.stencilX2
            && sy + 64.0F > stencilArea.stencilY1
            && sy - 192.0F < stencilArea.stencilY2) {
            return true;
         }
      }

      return false;
   }

   public List<IsoCell.StencilArea> getStencilAreas() {
      return this.stencilAreas;
   }

   public void initTileShaders() {
      if (DebugLog.isEnabled(DebugType.Shader)) {
         DebugType.Shader.debugln("Loading shader: \"floorTile\"");
      }

      floorRenderShader = new Shader("floorTile");
      if (DebugLog.isEnabled(DebugType.Shader)) {
         DebugType.Shader.debugln("Loading shader: \"wallTile\"");
      }

      wallRenderShader = new Shader("wallTile");
      CutawayNoDepthShader.getInstance();
   }

   public void renderDebugPhysics(int playerIndex) {
      if (Core.debug
         && (
            DebugOptions.instance.physicsRender.getValue()
               || RagdollControllerDebugRenderer.renderDebugPhysics()
               || DebugOptions.instance.physicsRenderBallisticsTargets.getValue()
               || DebugOptions.instance.physicsRenderBallisticsControllers.getValue()
         )) {
         GenericDrawer drawer = WorldSimulation.getDrawer(playerIndex);
         SpriteRenderer.instance.drawGeneric(drawer);
      }
   }

   public boolean IsPlayerWindowPeeking(int playerIndex) {
      return this.playerWindowPeekingRoomId[playerIndex] != -1L;
   }

   public boolean CanBuildingSquareOccludePlayer(IsoGridSquare square, int playerIndex) {
      ArrayList<IsoBuilding> oc = this.playerOccluderBuildings.get(playerIndex);

      for (int i = 0; i < oc.size(); i++) {
         IsoBuilding building = oc.get(i);
         int boundsX = building.getDef().getX();
         int boundsY = building.getDef().getY();
         int boundsWidth = building.getDef().getX2() - boundsX;
         int boundsHeight = building.getDef().getY2() - boundsY;
         this.buildingRectTemp.setBounds(boundsX - 1, boundsY - 1, boundsWidth + 2, boundsHeight + 2);
         if (this.buildingRectTemp.contains(square.getX(), square.getY())) {
            return true;
         }
      }

      return false;
   }

   public long GetEffectivePlayerRoomId() {
      int playerIndex = IsoCamera.frameState.playerIndex;
      long playerRoomID = this.playerWindowPeekingRoomId[playerIndex];
      if (IsoPlayer.players[playerIndex] != null && IsoPlayer.players[playerIndex].isClimbing()) {
         playerRoomID = -1L;
      }

      if (playerRoomID != -1L) {
         return playerRoomID;
      }

      IsoGridSquare playerSquare = IsoPlayer.players[playerIndex].current;
      return playerSquare != null ? playerSquare.getRoomID() : -1L;
   }

   public boolean SetCutawayRoomsForPlayer() {
      int playerIndex = IsoCamera.frameState.playerIndex;
      IsoPlayer player = IsoPlayer.players[playerIndex];
      ArrayList<Long> tempList = this.tempPrevPlayerCutawayRoomIds.get(playerIndex);
      this.tempPrevPlayerCutawayRoomIds.set(playerIndex, this.tempPlayerCutawayRoomIds.get(playerIndex));
      this.tempPlayerCutawayRoomIds.set(playerIndex, tempList);
      this.tempPlayerCutawayRoomIds.get(playerIndex).clear();
      IsoGridSquare playerSquare = player.getSquare();
      if (playerSquare == null) {
         return false;
      }

      long playerRoomId = playerSquare.getRoomID();
      if (playerRoomId == -1L && FBORenderCutaways.getInstance().isRoofRoomSquare(playerSquare)) {
         playerRoomId = playerSquare.associatedBuilding.getRoofRoomID(playerSquare.z);
      }

      boolean bForceCutawayUpdate = false;
      if (playerRoomId == -1L) {
         if (this.playerWindowPeekingRoomId[playerIndex] != -1L) {
            this.tempPlayerCutawayRoomIds.get(playerIndex).add(this.playerWindowPeekingRoomId[playerIndex]);
         } else {
            bForceCutawayUpdate = this.playerCutawaysDirty[playerIndex];
         }
      } else {
         float cutawaySeeRange = 1.5F;
         int minX = (int)(player.getX() - 1.5F);
         int minY = (int)(player.getY() - 1.5F);
         int maxX = (int)(player.getX() + 1.5F);
         int maxY = (int)(player.getY() + 1.5F);

         for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
               IsoGridSquare sqr = this.getGridSquare(x, y, playerSquare.getZ());
               if (sqr != null) {
                  long roomID = sqr.getRoomID();
                  if (roomID == -1L && FBORenderCutaways.getInstance().isRoofRoomSquare(sqr)) {
                     roomID = sqr.associatedBuilding.getRoofRoomID(sqr.z);
                  }

                  if ((sqr.getCanSee(playerIndex) || playerSquare == sqr) && roomID != -1L && !this.tempPlayerCutawayRoomIds.get(playerIndex).contains(roomID)) {
                     this.tempCutawaySqrVector.set(sqr.getX() + 0.5F - player.getX(), sqr.getY() + 0.5F - player.getY());
                     if (playerSquare == sqr || player.getForwardDirection().dot(this.tempCutawaySqrVector) > 0.0F) {
                        this.tempPlayerCutawayRoomIds.get(playerIndex).add(roomID);
                     }
                  }
               }
            }
         }

         Collections.sort(this.tempPlayerCutawayRoomIds.get(playerIndex));
      }

      return bForceCutawayUpdate || !this.tempPlayerCutawayRoomIds.get(playerIndex).equals(this.tempPrevPlayerCutawayRoomIds.get(playerIndex));
   }

   public void setSnowTarget(int target) {
      if (!SandboxOptions.instance.enableSnowOnGround.getValue()) {
         target = 0;
      }

      this.snowFracTarget = target;
   }

   public int getSnowTarget() {
      return this.snowFracTarget;
   }

   public boolean gridSquareIsSnow(int x, int y, int z) {
      return FBORenderSnow.getInstance().gridSquareIsSnow(x, y, z);
   }

   public IsoBuilding getClosestBuildingExcept(IsoGameCharacter chr, IsoRoom except) {
      IsoBuilding building = null;
      float lowest = 1000000.0F;

      for (int n = 0; n < this.buildingList.size(); n++) {
         IsoBuilding b = this.buildingList.get(n);

         for (int m = 0; m < b.exits.size(); m++) {
            float dist = chr.DistTo(b.exits.get(m).x, b.exits.get(m).y);
            if (dist < lowest && (except == null || except.building != b)) {
               building = b;
               lowest = dist;
            }
         }
      }

      return building;
   }

   public int getDangerScore(int x, int y) {
      return x >= 0 && y >= 0 && x < this.width && y < this.height ? this.dangerScore.getValue(x, y) : 1000000;
   }

   private void ObjectDeletionAddition() {
      for (IsoMovingObject r : this.removeList) {
         if (r instanceof IsoZombie isoZombie) {
            VirtualZombieManager.instance.RemoveZombie(isoZombie);
         }

         if (!(r instanceof IsoPlayer isoPlayer && !isoPlayer.isDead())) {
            MovingObjectUpdateScheduler.instance.removeObject(r);
            this.objectList.remove(r);
            if (r.getCurrentSquare() != null) {
               r.getCurrentSquare().getMovingObjects().remove(r);
            }

            if (r.getLastSquare() != null) {
               r.getLastSquare().getMovingObjects().remove(r);
            }
         }
      }

      this.removeList.clear();
      this.objectList.addAll(this.addList);
      this.addList.clear();

      for (BaseVehicle vehicle : this.addVehicles) {
         this.objectList.add(vehicle);
         this.vehicles.add(vehicle);
      }

      this.addVehicles.clear();
   }

   private void ProcessItems(Iterator<InventoryItem> it2) {
      int size = this.processItems.size();

      for (int n = 0; n < size; n++) {
         InventoryItem i = this.processItems.get(n);
         i.update();
         if (i.finishupdate()) {
            this.processItemsRemove.add(i);
         }
      }

      size = this.processWorldItems.size();

      for (int n = 0; n < size; n++) {
         IsoWorldInventoryObject i = this.processWorldItems.get(n);
         i.update();
         if (i.finishupdate()) {
            this.processWorldItemsRemove.add(i);
         }
      }
   }

   private void ProcessIsoObject() {
      if (!this.processIsoObjectRemove.isEmpty()) {
         this.processIsoObject.removeAll(this.processIsoObjectRemove);
         this.processIsoObjectSet.removeAll(this.processIsoObjectRemove);
         this.processIsoObjectRemove.clear();
      }

      int size = this.processIsoObject.size();

      for (int n = 0; n < size; n++) {
         IsoObject i = this.processIsoObject.get(n);
         if (i != null) {
            i.update();
            if (size > this.processIsoObject.size()) {
               n--;
               size--;
            }
         }
      }
   }

   private void ProcessObjects(Iterator<IsoMovingObject> it) {
      MovingObjectUpdateScheduler.instance.update();
      ArrayList<IsoAnimal> pzoptCalmAnimals = pzopt.Calm.animals(); // pzopt: calmZombies, the set is not copied for its few animals
      if (pzoptCalmAnimals != null) { // pzopt
         for (int i = 0; i < pzoptCalmAnimals.size(); i++) { // pzopt
            IsoAnimal animal = pzoptCalmAnimals.get(i); // pzopt
            if (!animal.isOnHook()) { // pzopt
               animal.updateVocalProperties(); // pzopt
               animal.updateLoopingSounds(); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
      boolean pzoptKinds = pzoptCalmAnimals == null && pzopt.ObjectKinds.of(this.objectList); // pzopt: loops=L3, the animals in the set's order
      if (pzoptKinds) { // pzopt: loops=L3
         for (int i = 0, n = pzopt.ObjectKinds.animalCount; i < n; i++) { // pzopt: loops=L3
            IsoAnimal animal = pzopt.ObjectKinds.animals[i]; // pzopt: loops=L3
            if (!animal.isOnHook()) { // pzopt: loops=L3
               animal.updateVocalProperties(); // pzopt: loops=L3
               animal.updateLoopingSounds(); // pzopt: loops=L3
            } // pzopt: loops=L3
         } // pzopt: loops=L3
      } // pzopt: loops=L3
      if (!pzoptKinds && pzoptCalmAnimals == null) // pzopt: loops=L3
      for (IsoMovingObject obj : this.objectList) {
         if (obj instanceof IsoAnimal animal && !animal.isOnHook()) {
            animal.updateVocalProperties();
            animal.updateLoopingSounds();
         }
      }

      try (ProfileArea var7 = GameProfiler.getInstance().profile("Zombie Vocals")) {
         this.updateZombieVocals();
      }
   }

   private void updateZombieVocals() {
      long pzoptT = pzopt.ZombTiming.begin(); // pzopt: devGtAlternate section timer
      try { // pzopt
         ArrayList<IsoZombie> pzoptFull = pzopt.Calm.zombies(); // pzopt: calmZombies, the full zombies; the calm ones near enough once a round
         if (pzoptFull != null) { // pzopt
            for (int n = 0; n < pzoptFull.size(); n++) { // pzopt
               IsoZombie zombie = pzoptFull.get(n); // pzopt
               if (pzopt.Calm.here(zombie)) zombie.updateVocalProperties(); // pzopt
            } // pzopt
            zombie.characters.ZombieVocalsManager.instance.pzoptCalmRound(); // pzopt
            return; // pzopt
         } // pzopt
         this.pzoptUpdateZombieVocals(); // pzopt
      } finally { // pzopt
         pzopt.ZombTiming.end(pzopt.ZombTiming.VOCALS, pzoptT); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptUpdateZombieVocals() { // pzopt: the stock body of updateZombieVocals
      for (int n = 0; n < this.zombieList.size(); n++) {
         IsoZombie zombie = this.zombieList.get(n);
         zombie.updateVocalProperties();
      }
   }

   /** pzopt: loops=S3, removeAll that keeps the list's set of elements. */
   private static void pzoptTakeOut(ArrayList<?> list, Set<?> gone) { // pzopt: loops=S3
      if (pzopt.LoopAb.S3 && list instanceof pzopt.ProcessList<?> own) own.takeOut(gone); // pzopt: loops=S3
      else list.removeAll(gone); // pzopt: loops=S3
   } // pzopt: loops=S3

   private void ProcessRemoveItems(Iterator<InventoryItem> it2) {
      boolean pzoptAsk = !pzopt.LoopAb.on(pzopt.LoopAb.I_S1); // pzopt: loops=S1, an empty set takes nothing out: the walk over the list is left out
      if (pzoptAsk || !this.processItemsRemove.isEmpty()) pzoptTakeOut(this.processItems, this.processItemsRemove); // pzopt: loops=S1
      else if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_S1, !this.processItems.removeAll(this.processItemsRemove)); // pzopt: devLoopCheck
      if (pzoptAsk || !this.processWorldItemsRemove.isEmpty()) pzoptTakeOut(this.processWorldItems, this.processWorldItemsRemove); // pzopt: loops=S1
      else if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_S1, !this.processWorldItems.removeAll(this.processWorldItemsRemove)); // pzopt: devLoopCheck
      this.processItemsRemove.clear();
      this.processWorldItemsRemove.clear();
      if (pzopt.ProcessCount.ON) pzopt.ProcessCount.frame(this.processItems.size(), this.processWorldItems.size()); // pzopt: devProcessItems
   }

   /** pzopt: loops=L33, the same walk with the list read once and the size asked once per object. */
   private void pzoptStaticUpdaters() { // pzopt: loops=L33
      var list = this.staticUpdaterObjectList; // pzopt: loops=L33
      int size = list.size(); // pzopt: loops=L33
      for (int n = 0; n < size; n++) { // pzopt: loops=L33
         try { // pzopt: loops=L33
            list.get(n).update(); // pzopt: loops=L33
         } catch (Exception ex) { // pzopt: loops=L33
            Logger.getLogger(GameWindow.class.getName()).log(Level.SEVERE, null, ex); // pzopt: loops=L33
         } // pzopt: loops=L33
         if (list.size() < size) { // pzopt: loops=L33
            n--; // pzopt: loops=L33
            size--; // pzopt: loops=L33
         } // pzopt: loops=L33
      } // pzopt: loops=L33
   } // pzopt: loops=L33

   private void ProcessStaticUpdaters() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L33)) { // pzopt: loops=L33
         this.pzoptStaticUpdaters(); // pzopt: loops=L33
         return; // pzopt: loops=L33
      } // pzopt: loops=L33
      int size = this.staticUpdaterObjectList.size();

      for (int n = 0; n < size; n++) {
         try {
            this.staticUpdaterObjectList.get(n).update();
         } catch (Exception ex) {
            Logger.getLogger(GameWindow.class.getName()).log(Level.SEVERE, null, ex);
         }

         if (size > this.staticUpdaterObjectList.size()) {
            n--;
            size--;
         }
      }
   }

   public void addToProcessIsoObject(IsoObject object) {
      if (object != null) {
         this.processIsoObjectRemove.remove(object);
         if (this.processIsoObjectSet.add(object)) {
            this.processIsoObject.add(object);
         }
      }
   }

   public void addToProcessIsoObjectRemove(IsoObject object) {
      if (object != null) {
         if (this.processIsoObjectSet.contains(object)) {
            this.processIsoObjectRemove.add(object);
         }
      }
   }

   public void addToStaticUpdaterObjectList(IsoObject object) {
      if (object != null) {
         if (this.staticUpdaterObjectSet.add(object)) {
            this.staticUpdaterObjectList.add(object);
         }
      }
   }

   public void removeFromStaticUpdaterObjectList(IsoObject object) {
      if (object != null) {
         if (this.staticUpdaterObjectSet.remove(object)) {
            this.staticUpdaterObjectList.remove(object);
         }
      }
   }

   public void addToProcessItems(InventoryItem item) {
      if (item != null && !GameClient.client) {
         this.processItemsRemove.remove(item);
         if (pzopt.ProcessCount.ON) pzopt.ProcessCount.asked(this.processItems.indexOf(item), this.processItems.size()); // pzopt: devProcessItems
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_S3) && this.processItems instanceof pzopt.ProcessList<InventoryItem> list) list.addNew(item); // pzopt: loops=S3
         else // pzopt: loops=S3
         if (!this.processItems.contains(item)) {
            this.processItems.add(item);
         }
      }
   }

   public void addToProcessItems(ArrayList<InventoryItem> items) {
      if (items != null && !GameClient.client) {
         for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            this.addToProcessItems(item);
         }
      }
   }

   public void addToProcessItemsRemove(InventoryItem item) {
      if (item != null) {
         if (!this.processItemsRemove.contains(item)) {
            this.processItemsRemove.add(item);
         }
      }
   }

   public void addToProcessItemsRemove(ArrayList<InventoryItem> items) {
      if (items != null) {
         for (int i = 0; i < items.size(); i++) {
            InventoryItem item = items.get(i);
            this.addToProcessItemsRemove(item);
         }
      }
   }

   public void addToProcessWorldItems(IsoWorldInventoryObject worldItem) {
      if (worldItem != null) {
         this.processWorldItemsRemove.remove(worldItem);
         if (pzopt.ProcessCount.ON) pzopt.ProcessCount.asked(this.processWorldItems.indexOf(worldItem), this.processWorldItems.size()); // pzopt: devProcessItems
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_S3) && this.processWorldItems instanceof pzopt.ProcessList<IsoWorldInventoryObject> list) list.addNew(worldItem); // pzopt: loops=S3
         else // pzopt: loops=S3
         if (!this.processWorldItems.contains(worldItem)) {
            this.processWorldItems.add(worldItem);
         }
      }
   }

   public void addToProcessWorldItemsRemove(IsoWorldInventoryObject worldItem) {
      if (worldItem != null) {
         if (!this.processWorldItemsRemove.contains(worldItem)) {
            this.processWorldItemsRemove.add(worldItem);
         }
      }
   }

   public IsoSurvivor getNetworkPlayer(int remoteId) {
      int size = this.remoteSurvivorList.size();

      for (int n = 0; n < size; n++) {
         if (this.remoteSurvivorList.get(n).getRemoteID() == remoteId) {
            return (IsoSurvivor)this.remoteSurvivorList.get(n);
         }
      }

      return null;
   }

   IsoGridSquare ConnectNewSquare(IsoGridSquare newSquare, boolean bDoSurrounds, boolean specialSquare) {
      int x = newSquare.getX();
      int y = newSquare.getY();
      int z = newSquare.getZ();
      this.setCacheGridSquare(x, y, z, newSquare);
      return newSquare.doGridNav(IsoGridSquare.cellGetSquare);
   }

   public IsoGridSquare ConnectNewSquare(IsoGridSquare newSquare, boolean bDoSurrounds) {
      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         if (!this.chunkMap[n].ignore) {
            this.chunkMap[n].setGridSquare(newSquare, newSquare.getX(), newSquare.getY(), newSquare.getZ());
         }
      }

      return this.ConnectNewSquare(newSquare, bDoSurrounds, false);
   }

   public void PlaceLot(String filename, int sx, int sy, int sz, boolean bClearExisting) {
   }

   public void PlaceLot(IsoLot lot, int sx, int sy, int sz, boolean bClearExisting) {
      int maxLevel = Math.min(sz + lot.info.maxLevel - lot.info.minLevel + 1, 32);

      for (int x = sx; x < sx + lot.info.width; x++) {
         for (int y = sy; y < sy + lot.info.height; y++) {
            for (int z = sz; z < maxLevel; z++) {
               int lx = x - sx;
               int ly = y - sy;
               int lz = z - sz;
               if (x < this.width && y < this.height && x >= 0 && y >= 0 && z >= 0) {
                  int squareXYZ = lx + ly * 8 + lz * 8 * 8;
                  int offsetInData = lot.offsetInData[squareXYZ];
                  if (offsetInData != -1) {
                     int numInts = lot.data.getQuick(offsetInData);
                     if (numInts > 0) {
                        boolean bClearObjects = false;

                        for (int n = 0; n < numInts; n++) {
                           String tile = lot.info.tilesUsed.get(lot.data.getQuick(offsetInData + 1 + n));
                           IsoSprite spr = IsoSpriteManager.instance.namedMap.get(tile);
                           if (spr == null) {
                              Logger.getLogger(GameWindow.class.getName()).log(Level.SEVERE, "Missing tile definition: " + tile);
                           } else {
                              IsoGridSquare square = this.getGridSquare(x, y, z);
                              if (square == null) {
                                 if (IsoGridSquare.loadGridSquareCache != null) {
                                    square = IsoGridSquare.getNew(IsoGridSquare.loadGridSquareCache, this, null, x, y, z);
                                 } else {
                                    square = IsoGridSquare.getNew(this, null, x, y, z);
                                 }

                                 this.chunkMap[IsoPlayer.getPlayerIndex()].setGridSquare(square, x, y, z);
                              } else {
                                 if (bClearExisting
                                    && n == 0
                                    && spr.getProperties().has(IsoFlagType.solidfloor)
                                    && (!spr.properties.has(IsoFlagType.hidewalls) || numInts > 1)) {
                                    bClearObjects = true;
                                 }

                                 if (bClearObjects && n == 0) {
                                    square.getObjects().clear();
                                 }
                              }

                              CellLoader.DoTileObjectCreation(spr, spr.getTileType(), square, this, x, y, z, tile);
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   /** // pzopt: loops=B242
    * pzopt: loops=B242, what one chunk's placing of a lot asks again and again: the sprites of the tiles it used last (the name is fixed up and
    * looked up once while it stays in its slot; a missing one is asked again), and which squares of a level are there, so the 3 x 3 around a // pzopt: loops=B242
    * filled square is only walked for the missing ones. One object per call, squares are only added while it lives. // pzopt: loops=B242
    */ // pzopt: loops=B242
   static final class PzoptLot { // pzopt: loops=B242
      private final int[] tiles = new int[64]; // pzopt: loops=B242
      final String[] names = new String[64]; // pzopt: loops=B242
      final IsoSprite[] sprites = new IsoSprite[64]; // pzopt: loops=B242
      private final IsoCell cell; // pzopt: loops=B242
      private final IsoChunk chunk; // pzopt: loops=B242
      private final long[] present; // bit x * 8 + y: the game's order // pzopt: loops=B242
      private final int minLevel, wx, wy; // pzopt: loops=B242

      PzoptLot(IsoCell cell, IsoChunk chunk, int minLevel, int maxLevel, int wx, int wy) { // pzopt: loops=B242
         this.cell = cell; // pzopt: loops=B242
         this.chunk = chunk; // pzopt: loops=B242
         this.minLevel = minLevel; // pzopt: loops=B242
         this.present = new long[Math.max(0, maxLevel - minLevel + 1)]; // pzopt: loops=B242
         this.wx = wx; // pzopt: loops=B242
         this.wy = wy; // pzopt: loops=B242
      } // pzopt: loops=B242

      int sprite(LotHeader info, int tile) { // pzopt: loops=B242
         int slot = tile & 63; // pzopt: loops=B242
         if (this.sprites[slot] == null || this.tiles[slot] != tile) { // pzopt: loops=B242
            String name = info.tilesUsed.get(tile); // pzopt: loops=B242
            if (!info.fixed2x) name = IsoChunk.Fix2x(name); // pzopt: loops=B242
            this.tiles[slot] = tile; // pzopt: loops=B242
            this.names[slot] = name; // pzopt: loops=B242
            this.sprites[slot] = IsoSpriteManager.instance.namedMap.get(name); // pzopt: loops=B242
         } // pzopt: loops=B242
         if (pzopt.LoopCheck.ON) { // pzopt: loops=B242
            String name = info.fixed2x ? info.tilesUsed.get(tile) : IsoChunk.Fix2x(info.tilesUsed.get(tile)); // pzopt: loops=B242
            pzopt.LoopCheck.count(pzopt.LoopAb.I_B242, name.equals(this.names[slot]) && IsoSpriteManager.instance.namedMap.get(name) == this.sprites[slot]); // pzopt: loops=B242
         } // pzopt: loops=B242
         return slot; // pzopt: loops=B242
      } // pzopt: loops=B242

      /** The eight around x, y; the square itself is there. */ // pzopt: loops=B242
      void around(int x, int y, int z) { // pzopt: loops=B242
         long wanted = AROUND[x << 3 | y]; // pzopt: loops=B242
         long missing = wanted & ~this.present[z - this.minLevel]; // pzopt: loops=B242
         for (long left = missing; left != 0L; left &= left - 1L) { // pzopt: loops=B242
            int at = Long.numberOfTrailingZeros(left); // pzopt: loops=B242
            int x2 = at >> 3, y2 = at & 7; // pzopt: loops=B242
            if ((x2 != x || y2 != y) && this.chunk.getGridSquare(x2, y2, z) == null) { // pzopt: loops=B242
               this.chunk.setSquare(x2, y2, z, IsoGridSquare.getNew(this.cell, null, x2 + this.wx, y2 + this.wy, z)); // pzopt: loops=B242
            } // pzopt: loops=B242
         } // pzopt: loops=B242
         this.present[z - this.minLevel] |= missing; // pzopt: loops=B242
         if (pzopt.LoopCheck.ON) { // pzopt: loops=B242
            boolean all = true; // pzopt: loops=B242
            for (long left = wanted; left != 0L; left &= left - 1L) { // pzopt: loops=B242
               int at = Long.numberOfTrailingZeros(left); // pzopt: loops=B242
               all &= this.chunk.getGridSquare(at >> 3, at & 7, z) != null; // pzopt: loops=B242
            } // pzopt: loops=B242
            pzopt.LoopCheck.count(pzopt.LoopAb.I_B242, all); // pzopt: loops=B242
         } // pzopt: loops=B242
      } // pzopt: loops=B242

      static final long[] AROUND = new long[64]; // pzopt: loops=B242
      static { // pzopt: loops=B242
         for (int m = 0; m < 64; m++) { // pzopt: loops=B242
            for (int n = 0; n < 64; n++) { // pzopt: loops=B242
               if (Math.abs((m & 7) - (n & 7)) <= 1 && Math.abs((m >> 3) - (n >> 3)) <= 1) AROUND[m] |= 1L << n; // pzopt: loops=B242
            } // pzopt: loops=B242
         } // pzopt: loops=B242
      } // pzopt: loops=B242
   } // pzopt: loops=B242

   public int PlaceLot(IsoLot lot, int sx, int sy, int sz, IsoChunk ch, int wx, int wy, boolean[] bDoneSquares) {
      wx *= 8;
      wy *= 8;
      IsoMetaGrid metaGrid = IsoWorld.instance.getMetaGrid();
      int minLevel = Math.max(sz, -32);
      int maxLevel = Math.min(sz + lot.maxLevel - lot.minLevel - 1, 31);
      int nonEmptySquareCount = 0;
      PzoptLot pzoptLot = pzopt.LoopAb.on(pzopt.LoopAb.I_B242) ? new PzoptLot(this, ch, minLevel, maxLevel, wx, wy) : null; // pzopt: loops=B242

      try {
         for (int x = wx + sx; x < wx + sx + 8; x++) {
            for (int y = wy + sy; y < wy + sy + 8; y++) {
               if (x >= wx && y >= wy && x < wx + 8 && y < wy + 8) {
                  if (bDoneSquares[x - wx + (y - wy) * 8]) {
                     nonEmptySquareCount++;
                  } else {
                     for (int z = minLevel; z <= maxLevel; z++) {
                        int lx = x - wx - sx;
                        int ly = y - wy - sy;
                        int lz = z - lot.info.minLevel;
                        int squareXYZ = lx + ly * 8 + lz * 8 * 8;
                        int offsetInData = lot.offsetInData[squareXYZ];
                        if (offsetInData != -1) {
                           int numInts = lot.data.getQuick(offsetInData);
                           if (numInts > 0) {
                              if (!bDoneSquares[x - wx + (y - wy) * 8]) {
                                 bDoneSquares[x - wx + (y - wy) * 8] = true;
                                 nonEmptySquareCount++;
                              }

                              IsoGridSquare square = ch.getGridSquare(x - wx, y - wy, z);
                              if (square == null) {
                                 if (IsoGridSquare.loadGridSquareCache != null) {
                                    square = IsoGridSquare.getNew(IsoGridSquare.loadGridSquareCache, this, null, x, y, z);
                                 } else {
                                    square = IsoGridSquare.getNew(this, null, x, y, z);
                                 }

                                 square.setX(x);
                                 square.setY(y);
                                 square.setZ(z);
                                 ch.setSquare(x - wx, y - wy, z, square);
                              }

                              if (pzoptLot != null) pzoptLot.around(x - wx, y - wy, z); // pzopt: loops=B242
                              for (int xx = pzoptLot != null ? 2 : -1; xx <= 1; xx++) { // pzopt: loops=B242
                                 for (int yy = -1; yy <= 1; yy++) {
                                    if ((xx != 0 || yy != 0) && xx + x - wx >= 0 && xx + x - wx < 8 && yy + y - wy >= 0 && yy + y - wy < 8) {
                                       IsoGridSquare square2 = ch.getGridSquare(x + xx - wx, y + yy - wy, z);
                                       if (square2 == null) {
                                          square2 = IsoGridSquare.getNew(this, null, x + xx, y + yy, z);
                                          ch.setSquare(x + xx - wx, y + yy - wy, z, square2);
                                       }
                                    }
                                 }
                              }

                              RoomDef roomDef = metaGrid.getRoomAt(x, y, z);
                              long roomID = roomDef != null ? roomDef.id : -1L;
                              square.setRoomID(roomID);
                              square.ResetIsoWorldRegion();
                              roomDef = metaGrid.getEmptyOutsideAt(x, y, z);
                              if (roomDef != null) {
                                 IsoRoom room = ch.getRoom(roomDef.id);
                                 square.roofHideBuilding = room == null ? null : room.building;
                              }

                              boolean bClearObjects = true;

                              for (int n = 0; n < numInts; n++) {
                                 int pzoptTile = lot.data.get(offsetInData + 1 + n); // pzopt: loops=B242
                                 String tile; // pzopt: loops=B242
                                 IsoSprite spr; // pzopt: loops=B242
                                 if (pzoptLot != null) { // pzopt: loops=B242
                                    int pzoptSlot = pzoptLot.sprite(lot.info, pzoptTile); // pzopt: loops=B242
                                    tile = pzoptLot.names[pzoptSlot]; // pzopt: loops=B242
                                    spr = pzoptLot.sprites[pzoptSlot]; // pzopt: loops=B242
                                 } else { // pzopt: loops=B242
                                 tile = lot.info.tilesUsed.get(pzoptTile); // pzopt: loops=B242
                                 if (!lot.info.fixed2x) {
                                    tile = IsoChunk.Fix2x(tile);
                                 }

                                 spr = IsoSpriteManager.instance.namedMap.get(tile); // pzopt: loops=B242
                                 } // pzopt: loops=B242
                                 if (spr == null) {
                                    Logger.getLogger(GameWindow.class.getName()).log(Level.SEVERE, "Missing tile definition: " + tile);
                                 } else {
                                    if (n == 0
                                       && spr.getProperties().has(IsoFlagType.solidfloor)
                                       && (!spr.properties.has(IsoFlagType.hidewalls) || numInts > 1)) {
                                       bClearObjects = true;
                                    }

                                    if (bClearObjects && n == 0) {
                                       square.getObjects().clear();
                                    }

                                    CellLoader.DoTileObjectCreation(spr, spr.getTileType(), square, this, x, y, z, tile);
                                 }
                              }

                              square.FixStackableObjects();
                           }
                        }
                     }
                  }
               }
            }
         }
      } catch (Exception ex) {
         DebugLog.log("Failed to load chunk, blocking out area");
         ExceptionLogger.logException(ex);

         for (int x = wx + sx; x < wx + sx + 8; x++) {
            for (int y = wy + sy; y < wy + sy + 8; y++) {
               for (int z = minLevel; z <= maxLevel; z++) {
                  ch.setSquare(x - wx - sx, y - wy - sy, z - sz, null);
                  this.setCacheGridSquare(x, y, z, null);
               }
            }
         }
      }

      return nonEmptySquareCount;
   }

   public void setDrag(KahluaTable draggingItem, int player) {
      LuaEventManager.triggerEvent("SetDragItem", draggingItem, player);
      if (player >= 0 && player < 4) {
         if (this.drag[player] != draggingItem) {
            KahluaTable previouslyDraggedItem = this.drag[player];
            if (previouslyDraggedItem != null) {
               Object functionObj = previouslyDraggedItem.rawget("deactivate");
               if (functionObj instanceof JavaFunction || functionObj instanceof LuaClosure) {
                  LuaManager.caller.pcallvoid(LuaManager.thread, functionObj, previouslyDraggedItem);
               }
            }

            this.drag[player] = draggingItem;
            if (draggingItem != null) {
               draggingItem.rawset("player", BoxedStaticValues.toDouble(player));
            }
         }
      }
   }

   public KahluaTable getDrag(int player) {
      return player >= 0 && player < 4 ? this.drag[player] : null;
   }

   public boolean isPlayerBuildDragModeActive(IsoPlayer player) {
      return player != null && this.isPlayerBuildDragModeActive(player.getIndex());
   }

   public boolean isPlayerBuildDragModeActive(int player) {
      return this.getDrag(player) != null;
   }

   public boolean DoBuilding(int player, boolean bRender) {
      try (AbstractPerformanceProfileProbe var3 = IsoCell.s_performance.isoCellDoBuilding.profile()) {
         return this.doBuildingInternal(player, bRender);
      }
   }

   private boolean doBuildingInternal(int player, boolean bRender) {
      if (UIManager.getPickedTile() != null && this.drag[player] != null && JoypadManager.instance.getFromPlayer(player) == null) {
         int buildX = PZMath.fastfloor(UIManager.getPickedTile().x);
         int buildY = PZMath.fastfloor(UIManager.getPickedTile().y);
         int buildZ = PZMath.fastfloor(IsoCamera.getCameraCharacterZ());
         if (!IsoWorld.instance.isValidSquare(buildX, buildY, buildZ)) {
            return false;
         }

         IsoGridSquare square = this.getGridSquare(buildX, buildY, buildZ);
         if (!bRender) {
            if (square == null) {
               square = this.createNewGridSquare(buildX, buildY, buildZ, true);
               if (square == null) {
                  return false;
               }
            }

            square.EnsureSurroundNotNull();
         }

         LuaEventManager.triggerEvent("OnDoTileBuilding_Keyboard", this.drag[player], bRender, buildX, buildY, buildZ, square);
      }

      if (this.drag[player] != null && JoypadManager.instance.getFromPlayer(player) != null) {
         LuaEventManager.triggerEvent(
            "OnDoTileBuilding_Joypad",
            this.drag[player],
            bRender,
            PZMath.fastfloor(IsoPlayer.players[player].getX()),
            PZMath.fastfloor(IsoPlayer.players[player].getY()),
            PZMath.fastfloor(IsoCamera.getCameraCharacterZ())
         );
      }

      if (bRender) {
         IndieGL.glBlendFuncSeparate(770, 771, 770, 1);
      }

      return false;
   }

   public float DistanceFromSupport(int x, int y, int z) {
      return 0.0F;
   }

   public ArrayList<IsoBuilding> getBuildingList() {
      return this.buildingList;
   }

   public ArrayList<IsoWindow> getWindowList() {
      return this.windowList;
   }

   public void addToWindowList(IsoWindow window) {
      if (!GameServer.server) {
         if (window != null) {
            if (!this.windowList.contains(window)) {
               this.windowList.add(window);
            }
         }
      }
   }

   public void removeFromWindowList(IsoWindow window) {
      this.windowList.remove(window);
   }

   public Set<IsoMovingObject> getObjectList() {
      return this.objectList;
   }

   @UsedFromLua
   public List<IsoMovingObject> getObjectListForLua() {
      return this.objectList.stream().toList();
   }

   public IsoRoom getRoom(int id) {
      return this.chunkMap[IsoPlayer.getPlayerIndex()].getRoom(id);
   }

   public ArrayList<IsoPushableObject> getPushableObjectList() {
      return this.pushableObjectList;
   }

   public HashMap<Integer, BuildingScore> getBuildingScores() {
      return this.buildingScores;
   }

   public ArrayList<IsoRoom> getRoomList() {
      return this.roomList;
   }

   public ArrayList<IsoObject> getStaticUpdaterObjectList() {
      return this.staticUpdaterObjectList;
   }

   public ArrayList<IsoZombie> getZombieList() {
      return this.zombieList;
   }

   public ArrayList<IsoGameCharacter> getRemoteSurvivorList() {
      return this.remoteSurvivorList;
   }

   public Set<IsoMovingObject> getRemoveList() {
      return this.removeList;
   }

   public Set<IsoMovingObject> getAddList() {
      return this.addList;
   }

   public void addMovingObject(IsoMovingObject o) {
      if (this.isSafeToAdd()) {
         this.objectList.add(o);
      } else {
         this.addList.add(o);
      }
   }

   public ArrayList<InventoryItem> getProcessItems() {
      if (pzopt.ProcessCount.ON) pzopt.ProcessCount.handed(); // pzopt: devProcessItems
      return this.processItems;
   }

   public ArrayList<IsoWorldInventoryObject> getProcessWorldItems() {
      if (pzopt.ProcessCount.ON) pzopt.ProcessCount.handed(); // pzopt: devProcessItems
      return this.processWorldItems;
   }

   public ArrayList<IsoObject> getProcessIsoObjects() {
      return this.processIsoObject;
   }

   public Set<InventoryItem> getProcessItemsRemove() {
      return this.processItemsRemove;
   }

   public Set<BaseVehicle> getVehicles() {
      return this.vehicles;
   }

   public int getHeight() {
      return this.height;
   }

   public void setHeight(int height) {
      this.height = height;
   }

   public int getWidth() {
      return this.width;
   }

   public void setWidth(int width) {
      this.width = width;
   }

   public int getWorldX() {
      return this.worldX;
   }

   public void setWorldX(int worldX) {
      this.worldX = worldX;
   }

   public int getWorldY() {
      return this.worldY;
   }

   public void setWorldY(int worldY) {
      this.worldY = worldY;
   }

   public boolean isSafeToAdd() {
      return this.safeToAdd;
   }

   public void setSafeToAdd(boolean safeToAdd) {
      this.safeToAdd = safeToAdd;
   }

   public Stack<IsoLightSource> getLamppostPositions() {
      return this.lamppostPositions;
   }

   public IsoLightSource getLightSourceAt(int x, int y, int z) {
      for (int i = 0; i < this.lamppostPositions.size(); i++) {
         IsoLightSource light = this.lamppostPositions.get(i);
         if (light.getX() == x && light.getY() == y && light.getZ() == z) {
            return light;
         }
      }

      return null;
   }

   public void addLamppost(IsoLightSource light) {
      if (light != null && !this.lamppostPositions.contains(light)) {
         this.lamppostPositions.add(light);
         IsoGridSquare.recalcLightTime = -1.0F;
         Core.dirtyGlobalLightsCount++;
         GameTime.instance.lightSourceUpdate = 100.0F;
      }
   }

   public IsoLightSource addLamppost(int x, int y, int z, float r, float g, float b, int rad) {
      IsoLightSource light = new IsoLightSource(x, y, z, r, g, b, rad);
      this.lamppostPositions.add(light);
      IsoGridSquare.recalcLightTime = -1.0F;
      Core.dirtyGlobalLightsCount++;
      GameTime.instance.lightSourceUpdate = 100.0F;
      return light;
   }

   public void removeLamppost(int x, int y, int z) {
      for (int i = 0; i < this.lamppostPositions.size(); i++) {
         IsoLightSource light = this.lamppostPositions.get(i);
         if (light.getX() == x && light.getY() == y && light.getZ() == z) {
            light.clearInfluence();
            this.lamppostPositions.remove(light);
            IsoGridSquare.recalcLightTime = -1.0F;
            Core.dirtyGlobalLightsCount++;
            GameTime.instance.lightSourceUpdate = 100.0F;
            return;
         }
      }
   }

   public void removeLamppost(IsoLightSource light) {
      light.life = 0;
      IsoGridSquare.recalcLightTime = -1.0F;
      Core.dirtyGlobalLightsCount++;
      GameTime.instance.lightSourceUpdate = 100.0F;
   }

   public int getCurrentLightX() {
      return this.currentLx;
   }

   public void setCurrentLightX(int currentLX) {
      this.currentLx = currentLX;
   }

   public int getCurrentLightY() {
      return this.currentLy;
   }

   public void setCurrentLightY(int currentLY) {
      this.currentLy = currentLY;
   }

   public int getCurrentLightZ() {
      return this.currentLz;
   }

   public void setCurrentLightZ(int currentLZ) {
      this.currentLz = currentLZ;
   }

   public int getMinX() {
      return 0;
   }

   public void setMinX(int minX) {
   }

   public int getMaxX() {
      return 0;
   }

   public void setMaxX(int maxX) {
   }

   public int getMinY() {
      return 0;
   }

   public void setMinY(int minY) {
   }

   public int getMaxY() {
      return 0;
   }

   public void setMaxY(int maxY) {
   }

   public int getMinZ() {
      return 0;
   }

   public void setMinZ(int minZ) {
   }

   public int getMaxZ() {
      return 0;
   }

   public void setMaxZ(int maxZ) {
   }

   public OnceEvery getDangerUpdate() {
      return this.dangerUpdate;
   }

   public void setDangerUpdate(OnceEvery dangerUpdate) {
      this.dangerUpdate = dangerUpdate;
   }

   public Thread getLightInfoUpdate() {
      return this.lightInfoUpdate;
   }

   public void setLightInfoUpdate(Thread lightInfoUpdate) {
      this.lightInfoUpdate = lightInfoUpdate;
   }

   public ArrayList<IsoSurvivor> getSurvivorList() {
      return this.survivorList;
   }

   public static int getRComponent(int col) {
      return col & 0xFF;
   }

   public static int getGComponent(int col) {
      return (col & 0xFF00) >> 8;
   }

   public static int getBComponent(int col) {
      return (col & 0xFF0000) >> 16;
   }

   public static int toIntColor(float r, float g, float b, float a) {
      return (int)(r * 255.0F) << 0 | (int)(g * 255.0F) << 8 | (int)(b * 255.0F) << 16 | (int)(a * 255.0F) << 24;
   }

   public IsoGridSquare getRandomOutdoorTile() {
      IsoGridSquare sq;
      do {
         sq = this.getGridSquare(
            this.chunkMap[IsoPlayer.getPlayerIndex()].getWorldXMin() * 8 + Rand.Next(this.width),
            this.chunkMap[IsoPlayer.getPlayerIndex()].getWorldYMin() * 8 + Rand.Next(this.height),
            0
         );
         if (sq != null) {
            sq.setCachedIsFree(false);
         }
      } while (sq == null || !sq.isFree(false) || sq.getRoom() != null);

      return sq;
   }

   private static void InsertAt(int a, BuildingScore score, BuildingScore[] array) {
      for (int n = array.length - 1; n > a; n--) {
         array[n] = array[n - 1];
      }

      array[a] = score;
   }

   static void Place(BuildingScore score, BuildingScore[] array, IsoCell.BuildingSearchCriteria criteria) {
      for (int a = 0; a < array.length; a++) {
         if (array[a] != null) {
            boolean bHigher = false;
            if (array[a] == null) {
               bHigher = true;
            } else {
               switch (criteria) {
                  case Food:
                     if (array[a].food < score.food) {
                        bHigher = true;
                     }
                     break;
                  case Defense:
                     if (array[a].defense < score.defense) {
                        bHigher = true;
                     }
                     break;
                  case Wood:
                     if (array[a].wood < score.wood) {
                        bHigher = true;
                     }
                     break;
                  case Weapons:
                     if (array[a].weapons < score.weapons) {
                        bHigher = true;
                     }
                     break;
                  case General:
                     if (array[a].food + array[a].defense + array[a].size + array[a].weapons < score.food + score.defense + score.size + score.weapons) {
                        bHigher = true;
                     }
               }
            }

            if (bHigher) {
               InsertAt(a, score, array);
               return;
            }
         }
      }
   }

   public Stack<BuildingScore> getBestBuildings(IsoCell.BuildingSearchCriteria criteria, int count) {
      BuildingScore[] b = new BuildingScore[count];
      if (this.buildingScores.isEmpty()) {
         int size = this.buildingList.size();

         for (int n = 0; n < size; n++) {
            this.buildingList.get(n).update();
         }
      }

      int size = this.buildingScores.size();

      for (int n = 0; n < size; n++) {
         BuildingScore score = this.buildingScores.get(n);
         Place(score, b, criteria);
      }

      buildingscores.clear();
      buildingscores.addAll(Arrays.asList(b));
      return buildingscores;
   }

   public boolean blocked(Mover mover, int x, int y, int z, int lx, int ly, int lz) {
      IsoGridSquare spfrom = this.getGridSquare(lx, ly, lz);
      if (spfrom == null) {
         return true;
      }

      if (mover instanceof IsoMovingObject isoMovingObject) {
         if (spfrom.testPathFindAdjacent(isoMovingObject, x - lx, y - ly, z - lz)) {
            return true;
         }
      } else if (spfrom.testPathFindAdjacent(null, x - lx, y - ly, z - lz)) {
         return true;
      }

      return false;
   }

   public void Dispose() {
      for (IsoMovingObject o : this.objectList) {
         if (o instanceof IsoZombie isoZombie) {
            o.setCurrent(null);
            o.setLast(null);
            VirtualZombieManager.instance.addToReusable(isoZombie);
         }
      }

      for (int n = 0; n < this.roomList.size(); n++) {
         this.roomList.get(n).tileList.clear();
         this.roomList.get(n).exits.clear();
         this.roomList.get(n).waterSources.clear();
         this.roomList.get(n).lightSwitches.clear();
         this.roomList.get(n).beds.clear();
      }

      for (int n = 0; n < this.buildingList.size(); n++) {
         this.buildingList.get(n).exits.clear();
         this.buildingList.get(n).rooms.clear();
         this.buildingList.get(n).container.clear();
         this.buildingList.get(n).windows.clear();
      }

      LuaEventManager.clear();
      LuaHookManager.clear();
      this.lamppostPositions.clear();
      this.processItems.clear();
      this.processItemsRemove.clear();
      this.processWorldItems.clear();
      this.processWorldItemsRemove.clear();
      this.buildingScores.clear();
      this.buildingList.clear();
      this.windowList.clear();
      this.pushableObjectList.clear();
      this.roomList.clear();
      this.survivorList.clear();
      this.objectList.clear();
      this.zombieList.clear();
      WorldReuserThread.instance.stop();

      for (int i = 0; i < this.chunkMap.length; i++) {
         this.chunkMap[i].Dispose();
         this.chunkMap[i] = null;
      }

      if (!GameServer.server) {
         for (int i = 0; i < this.gridSquares.length; i++) {
            if (this.gridSquares[i] != null) {
               Arrays.fill(this.gridSquares[i], null);
               this.gridSquares[i] = null;
            }
         }
      }

      if (this.weatherFx != null) {
         this.weatherFx.Reset();
         this.weatherFx = null;
      }
   }

   @LuaMethod(name = "getGridSquare")
   public IsoGridSquare getGridSquare(double x, double y, double z) {
      int x1 = PZMath.fastfloor(x);
      int y1 = PZMath.fastfloor(y);
      int z1 = PZMath.fastfloor(z);
      return GameServer.server ? ServerMap.instance.getGridSquare(x1, y1, z1) : this.getGridSquare(x1, y1, z1);
   }

   @LuaMethod(name = "getOrCreateGridSquare")
   public IsoGridSquare getOrCreateGridSquare(double x, double y, double z) {
      int x1 = PZMath.fastfloor(x);
      int y1 = PZMath.fastfloor(y);
      int z1 = PZMath.fastfloor(z);
      if (GameServer.server) {
         IsoGridSquare sq = ServerMap.instance.getGridSquare(x1, y1, z1);
         if (sq == null) {
            sq = IsoGridSquare.getNew(this, null, x1, y1, z1);
            ServerMap.instance.setGridSquare(x1, y1, z1, sq);
            this.ConnectNewSquare(sq, true);
         }

         return sq;
      } else {
         IsoGridSquare sq = this.getGridSquare(x1, y1, z1);
         if (sq == null) {
            sq = IsoGridSquare.getNew(this, null, x1, y1, z1);
            this.ConnectNewSquare(sq, true);
         }

         return sq;
      }
   }

   public void setCacheGridSquare(int x, int y, int z, IsoGridSquare square) {
      assert square == null || x == square.getX() && y == square.getY() && z == square.getZ();
   }

   private IsoGridSquare[] getOrCreateGridSquares(int playerIndex) {
      IsoGridSquare[] squares = this.gridSquares[playerIndex];
      if (squares == null) {
         squares = new IsoGridSquare[IsoChunkMap.chunkWidthInTiles * IsoChunkMap.chunkWidthInTiles * 64];
         this.gridSquares[playerIndex] = squares;
      }

      return squares;
   }

   public void setCacheChunk(IsoChunk chunk) {
      if (!GameServer.server) {
         ;
      }
   }

   public void setCacheChunk(IsoChunk chunk, int playerIndex) {
      if (!GameServer.server) {
         ;
      }
   }

   public void clearCacheGridSquare(int playerIndex) {
   }

   public void setCacheGridSquareLocal(int x, int y, int z, IsoGridSquare square, int playerIndex) {
   }

   public IsoGridSquare getGridSquare(Double x, Double y, Double z) {
      return this.getGridSquare(PZMath.fastfloor(x), PZMath.fastfloor(y), PZMath.fastfloor(z));
   }

   private IsoChunk pzoptChunkForSquareStock(int x, int y) { // pzopt: devLoopCheck, the walk over the players below for one player
      IsoChunkMap map = this.chunkMap[0]; // pzopt: devLoopCheck
      x -= map.getWorldXMinTiles(); // pzopt: devLoopCheck
      y -= map.getWorldYMinTiles(); // pzopt: devLoopCheck
      return map.ignore || x < 0 || y < 0 ? null : map.getChunk(x / 8, y / 8); // pzopt: devLoopCheck
   } // pzopt: devLoopCheck

   public IsoGridSquare getGridSquare(int x, int y, int z) {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L13) && IsoPlayer.numPlayers == 1 && !GameServer.server) { // pzopt: loops=L13
         IsoChunkMap map = this.chunkMap[0]; // pzopt: loops=L13
         if (map.ignore) return null; // pzopt: loops=L13
         int sx = x - map.getWorldXMinTiles(); // pzopt: loops=L13
         int sy = y - map.getWorldYMinTiles(); // pzopt: loops=L13
         IsoGridSquare found = map.pzoptSquareAt(sx, sy, z); // pzopt: loops=L13
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_L13, found == (z <= 31 && z >= -32 ? map.getGridSquareDirect(sx, sy, z) : null)); // pzopt: devLoopCheck
         return found; // pzopt: loops=L13
      } // pzopt: loops=L13
      if (GameServer.server) {
         return ServerMap.instance.getGridSquare(x, y, z);
      }

      int stride = IsoChunkMap.chunkWidthInTiles;

      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         IsoChunkMap chunkMap = this.chunkMap[n];
         if (!chunkMap.ignore) {
            int chunkMapSquareX = x - chunkMap.getWorldXMinTiles();
            int chunkMapSquareY = y - chunkMap.getWorldYMinTiles();
            int zz = z + 32;
            if (z <= 31 && z >= -32 && chunkMapSquareX >= 0 && chunkMapSquareX < stride && chunkMapSquareY >= 0 && chunkMapSquareY < stride) {
               IsoGridSquare sq = chunkMap.getGridSquareDirect(chunkMapSquareX, chunkMapSquareY, z);
               if (sq != null) {
                  return sq;
               }
            }
         }
      }

      return null;
   }

   public void EnsureSurroundNotNull(int xx, int yy, int zz) {
      for (int x = -1; x <= 1; x++) {
         for (int y = -1; y <= 1; y++) {
            this.createNewGridSquare(xx + x, yy + y, zz, false);
         }
      }
   }

   public void DeleteAllMovingObjects() {
      this.objectList.clear();
   }

   @LuaMethod(name = "getMaxFloors")
   public int getMaxFloors() {
      return 32;
   }

   public KahluaTable getLuaObjectList() {
      KahluaTable table = LuaManager.platform.newTable();
      LuaManager.env.rawset("Objects", table);
      int n = 1;

      for (IsoMovingObject obj : this.objectList) {
         table.rawset(n++, obj);
      }

      return table;
   }

   public int getHeightInTiles() {
      return this.chunkMap[IsoPlayer.getPlayerIndex()].getWidthInTiles();
   }

   public int getWidthInTiles() {
      return this.chunkMap[IsoPlayer.getPlayerIndex()].getWidthInTiles();
   }

   public boolean isNull(int x, int y, int z) {
      IsoGridSquare sq = this.getGridSquare(x, y, z);
      return sq == null || !sq.isFree(false);
   }

   public void Remove(IsoMovingObject obj) {
      if (!(obj instanceof IsoPlayer isoPlayer && !isoPlayer.isDead())) {
         this.removeList.add(obj);
      }
   }

   boolean isBlocked(IsoGridSquare from, IsoGridSquare to) {
      return from.room != to.room;
   }

   public static IsoCell getInstance() {
      return instance;
   }

   public void render() {
      try (AbstractPerformanceProfileProbe var1 = IsoCell.s_performance.isoCellRender.profile()) {
         FBORenderCell.instance.cell = this;
         FBORenderCutaways.getInstance().cell = this;
         FBORenderCell.instance.renderInternal();
      }
   }

   public void invalidatePeekedRoom(int playerIndex) {
      this.lastPlayerDir[playerIndex] = null;
   }

   protected boolean initWeatherFx() {
      if (GameServer.server) {
         return false;
      }

      if (this.weatherFx == null) {
         this.weatherFx = new IsoWeatherFX();
         this.weatherFx.init();
      }

      return true;
   }

   private void updateWeatherFx() {
      if (this.initWeatherFx()) {
         this.weatherFx.update();
      }
   }

   public IsoWeatherFX getWeatherFX() {
      return this.weatherFx;
   }

   public void setRainAlpha(int alpha) {
      this.rainAlphaMax = alpha / 100.0F;
   }

   public void setRainIntensity(int intensity) {
      this.rainIntensity = intensity;
   }

   public int getRainIntensity() {
      return this.rainIntensity;
   }

   public void setRainSpeed(int speed) {
      this.rainSpeed = speed;
   }

   public void reloadRainTextures() {
   }

   public void GetBuildingsInFrontOfCharacter(ArrayList<IsoBuilding> buildings, IsoGridSquare square, boolean bRightOfSquare) {
      buildings.clear();
      this.occludedByOrphanStructureFlag = false;
      if (square != null) {
         int x = square.getX();
         int y = square.getY();
         int z = square.getZ();
         this.GetBuildingsInFrontOfCharacterSquare(x, y, z, bRightOfSquare, buildings);
         if (z < maxHeight) {
            this.GetBuildingsInFrontOfCharacterSquare(x - 1 + 3, y - 1 + 3, z + 1, bRightOfSquare, buildings);
            this.GetBuildingsInFrontOfCharacterSquare(x - 2 + 3, y - 2 + 3, z + 1, bRightOfSquare, buildings);
            if (bRightOfSquare) {
               this.GetBuildingsInFrontOfCharacterSquare(x + 3, y - 1 + 3, z + 1, !bRightOfSquare, buildings);
               this.GetBuildingsInFrontOfCharacterSquare(x - 1 + 3, y - 2 + 3, z + 1, !bRightOfSquare, buildings);
            } else {
               this.GetBuildingsInFrontOfCharacterSquare(x - 1 + 3, y + 3, z + 1, !bRightOfSquare, buildings);
               this.GetBuildingsInFrontOfCharacterSquare(x - 2 + 3, y - 1 + 3, z + 1, !bRightOfSquare, buildings);
            }
         }
      }
   }

   private void GetBuildingsInFrontOfCharacterSquare(int inX, int inY, int inZ, boolean bRightOfSquare, ArrayList<IsoBuilding> outBuildings) {
      IsoGridSquare square = this.getGridSquare(inX, inY, inZ);
      if (square == null) {
         if (inZ < maxHeight) {
            this.GetBuildingsInFrontOfCharacterSquare(inX + 3, inY + 3, inZ + 1, bRightOfSquare, outBuildings);
         }
      } else {
         IsoGridOcclusionData occlusion = square.getOrCreateOcclusionData();
         OcclusionFilter occlusionFilter = bRightOfSquare ? OcclusionFilter.Right : OcclusionFilter.Left;
         this.occludedByOrphanStructureFlag = this.occludedByOrphanStructureFlag | occlusion.getCouldBeOccludedByOrphanStructures(occlusionFilter);
         ArrayList<IsoBuilding> occluders = occlusion.getBuildingsCouldBeOccluders(occlusionFilter);

         for (int i = 0; i < occluders.size(); i++) {
            this.AddUniqueToBuildingList(outBuildings, occluders.get(i));
         }
      }
   }

   public IsoBuilding GetPeekedInBuilding(IsoGridSquare square, IsoDirections lookDir) {
      this.playerPeekedRoomId = -1L;
      if (square == null) {
         return null;
      }

      if ((lookDir == IsoDirections.NW || lookDir == IsoDirections.N || lookDir == IsoDirections.NE)
         && LosUtil.lineClear(this, square.x, square.y, square.z, square.x, square.y - 1, square.z, false) != TestResults.Blocked) {
         IsoGridSquare targetSquare = square.getAdjacentSquare(IsoDirections.N);
         if (targetSquare != null) {
            IsoBuilding peekedBuilding = targetSquare.getBuilding();
            if (peekedBuilding != null) {
               this.playerPeekedRoomId = targetSquare.getRoomID();
               return peekedBuilding;
            }
         }
      }

      if ((lookDir == IsoDirections.SW || lookDir == IsoDirections.W || lookDir == IsoDirections.NW)
         && LosUtil.lineClear(this, square.x, square.y, square.z, square.x - 1, square.y, square.z, false) != TestResults.Blocked) {
         IsoGridSquare targetSquare = square.getAdjacentSquare(IsoDirections.W);
         if (targetSquare != null) {
            IsoBuilding peekedBuilding = targetSquare.getBuilding();
            if (peekedBuilding != null) {
               this.playerPeekedRoomId = targetSquare.getRoomID();
               return peekedBuilding;
            }
         }
      }

      if ((lookDir == IsoDirections.SE || lookDir == IsoDirections.S || lookDir == IsoDirections.SW)
         && LosUtil.lineClear(this, square.x, square.y, square.z, square.x, square.y + 1, square.z, false) != TestResults.Blocked) {
         IsoGridSquare targetSquare = square.getAdjacentSquare(IsoDirections.S);
         if (targetSquare != null) {
            IsoBuilding peekedBuilding = targetSquare.getBuilding();
            if (peekedBuilding != null) {
               this.playerPeekedRoomId = targetSquare.getRoomID();
               return peekedBuilding;
            }
         }
      }

      if ((lookDir == IsoDirections.NE || lookDir == IsoDirections.E || lookDir == IsoDirections.SE)
         && LosUtil.lineClear(this, square.x, square.y, square.z, square.x + 1, square.y, square.z, false) != TestResults.Blocked) {
         IsoGridSquare targetSquare = square.getAdjacentSquare(IsoDirections.E);
         if (targetSquare != null) {
            IsoBuilding peekedBuilding = targetSquare.getBuilding();
            if (peekedBuilding != null) {
               this.playerPeekedRoomId = targetSquare.getRoomID();
               return peekedBuilding;
            }
         }
      }

      return null;
   }

   public void GetSquaresAroundPlayerSquare(
      IsoPlayer player, IsoGridSquare square, ArrayList<IsoGridSquare> outGridSquaresToLeft, ArrayList<IsoGridSquare> outGridSquaresToRight
   ) {
      float fMinX = player.getX() - 4.0F;
      float fMinY = player.getY() - 4.0F;
      int startX = PZMath.fastfloor(fMinX);
      int startY = PZMath.fastfloor(fMinY);
      int z = square.getZ();

      for (int y = startY; y < startY + 10; y++) {
         for (int x = startX; x < startX + 10; x++) {
            if ((x >= PZMath.fastfloor(player.getX()) || y >= PZMath.fastfloor(player.getY()))
               && (x != PZMath.fastfloor(player.getX()) || y != PZMath.fastfloor(player.getY()))) {
               float deltaX = x - player.getX();
               float deltaY = y - player.getY();
               if (deltaY < deltaX + 4.5 && deltaY > deltaX - 4.5) {
                  IsoGridSquare iterSquare = this.getGridSquare(x, y, z);
                  if (iterSquare != null) {
                     if (deltaY >= deltaX) {
                        outGridSquaresToLeft.add(iterSquare);
                     }

                     if (deltaY <= deltaX) {
                        outGridSquaresToRight.add(iterSquare);
                     }
                  }
               }
            }
         }
      }
   }

   public boolean IsBehindStuff(IsoGridSquare sq) {
      if (!sq.getProperties().has(IsoFlagType.exterior)) {
         return true;
      }

      for (int z = 1; z < 64 && sq.getZ() + z < maxHeight; z++) {
         for (int y = -5; y <= 6; y++) {
            for (int x = -5; x <= 6; x++) {
               if (x >= y - 5 && x <= y + 5) {
                  IsoGridSquare sq2 = this.getGridSquare(sq.getX() + x + z * 3, sq.getY() + y + z * 3, sq.getZ() + z);
                  if (sq2 != null && !sq2.getObjects().isEmpty()) {
                     if (z == 1 && sq2.getObjects().size() == 1) { // decompiler fix: one exit, as in the jar
                        IsoObject obj = sq2.getObjects().getFirst();
                        if (obj.sprite != null && obj.sprite.name != null && obj.sprite.name.startsWith("lighting_outdoor")) {
                           continue;
                        }
                     }

                     return true;
                  }
               }
            }
         }
      }

      return false;
   }

   public static IsoDirections FromMouseTile() {
      IsoDirections dir = IsoDirections.N;
      float x = UIManager.getPickedTileLocal().x;
      float y = UIManager.getPickedTileLocal().y;
      float centrenessY = 0.5F - Math.abs(0.5F - y);
      float centrenessX = 0.5F - Math.abs(0.5F - x);
      if (x > 0.5F && centrenessX < centrenessY) {
         dir = IsoDirections.E;
      } else if (y > 0.5F && centrenessX > centrenessY) {
         dir = IsoDirections.S;
      } else if (x < 0.5F && centrenessX < centrenessY) {
         dir = IsoDirections.W;
      } else if (y < 0.5F && centrenessX > centrenessY) {
         dir = IsoDirections.N;
      }

      return dir;
   }

   public void update() {
      try (AbstractPerformanceProfileProbe var1 = IsoCell.s_performance.isoCellUpdate.profile()) {
         this.updateInternal();
      }
   }

   private void updateInternal() {
      MovingObjectUpdateScheduler.instance.startFrame();
      IsoSprite.alphaStep = 0.075F * GameTime.getInstance().getThirtyFPSMultiplier();
      IsoGridSquare.gridSquareCacheEmptyTimer++;
      GameProfiler profiler = GameProfiler.getInstance();

      try (ProfileArea itemsFuture = profiler.profile("SpottedRooms")) {
         this.ProcessSpottedRooms();
      }

      if (!GameServer.server) {
         for (int n = 0; n < IsoPlayer.numPlayers; n++) {
            if (IsoPlayer.players[n] != null && (!IsoPlayer.players[n].isDead() || IsoPlayer.players[n].reanimatedCorpse != null)) {
               IsoPlayer.setInstance(IsoPlayer.players[n]);
               IsoCamera.setCameraCharacter(IsoPlayer.players[n]);
               this.chunkMap[n].update();
            }
         }
      }

      CompletableFuture<Void> itemsFuture = null;
      this.ProcessRemoveItems(null);
      if (!GameClient.client && !GameServer.server || GameServer.server && System.currentTimeMillis() - this.lastServerItemsUpdate > 5000L) {
         this.lastServerItemsUpdate = System.currentTimeMillis();

         try (ProfileArea var3 = profiler.profile("Items")) {
            this.ProcessItems(null);
         }
      }

      this.ProcessRemoveItems(null);

      try (ProfileArea var26 = profiler.profile("IsoObject")) {
         this.ProcessIsoObject();
      }

      this.safeToAdd = false;

      try (ProfileArea var27 = profiler.profile("Objects")) {
         this.ProcessObjects(null);
      }

      if (GameClient.client
         && (
            NetworkZombieSimulator.getInstance().anyUnknownZombies() && GameClient.instance.sendZombieRequestsTimer.Check()
               || GameClient.instance.sendZombieTimer.Check()
         )) {
         NetworkZombieSimulator.getInstance().send();
         GameClient.instance.sendZombieTimer.Reset();
         GameClient.instance.sendZombieRequestsTimer.Reset();
      }

      if (itemsFuture != null) {
         try (ProfileArea var28 = profiler.profile("Items")) {
            itemsFuture.join();
         }
      }

      this.safeToAdd = true;

      try (ProfileArea var29 = profiler.profile("Static Updaters")) {
         this.ProcessStaticUpdaters();
      }

      this.ObjectDeletionAddition();

      try (ProfileArea var30 = profiler.profile("Update Dead Bodies")) {
         IsoDeadBody.updateBodies();
      }

      try (ProfileArea var31 = profiler.profile("Update Fish")) {
         FishSchoolManager.getInstance().update();
      }

      IsoGridSquare.setLightcache(IsoGridSquare.getLightcache() - 1);
      IsoGridSquare.setRecalcLightTime(IsoGridSquare.getRecalcLightTime() - GameTime.getInstance().getThirtyFPSMultiplier());
      if (GameServer.server) {
         this.lamppostPositions.clear();
         this.roomLights.clear();
      }

      if (!GameTime.isGamePaused()) {
         this.rainScroll = this.rainScroll + this.rainSpeed / 10.0F * 0.075F * (30.0F / PerformanceSettings.getLockFPS());
         if (this.rainScroll > 1.0F) {
            this.rainScroll = 0.0F;
         }
      }

      if (!GameServer.server) {
         try (ProfileArea var32 = profiler.profile("Update Weather")) {
            this.updateWeatherFx();
         }
      }
   }

   IsoGridSquare getRandomFreeTile() {
      IsoGridSquare tile;
      boolean bDone;
      do {
         bDone = true;
         tile = this.getGridSquare(Rand.Next(this.width), Rand.Next(this.height), 0);
         if (tile == null) {
            bDone = false;
         } else if (!tile.isFree(false)) {
            bDone = false;
         } else if (tile.getProperties().has(IsoFlagType.solid) || tile.getProperties().has(IsoFlagType.solidtrans)) {
            bDone = false;
         } else if (!tile.getMovingObjects().isEmpty()) {
            bDone = false;
         } else if (tile.has(IsoObjectType.stairsBN) || tile.has(IsoObjectType.stairsMN) || tile.has(IsoObjectType.stairsTN)) {
            bDone = false;
         } else if (tile.has(IsoObjectType.stairsBW) || tile.has(IsoObjectType.stairsMW) || tile.has(IsoObjectType.stairsTW)) {
            bDone = false;
         }
      } while (!bDone);

      return tile;
   }

   IsoGridSquare getRandomOutdoorFreeTile() {
      IsoGridSquare tile;
      boolean bDone;
      do {
         bDone = true;
         tile = this.getGridSquare(Rand.Next(this.width), Rand.Next(this.height), 0);
         if (tile == null) {
            bDone = false;
         } else if (!tile.isFree(false)) {
            bDone = false;
         } else if (tile.getRoom() != null) {
            bDone = false;
         } else if (tile.getProperties().has(IsoFlagType.solid) || tile.getProperties().has(IsoFlagType.solidtrans)) {
            bDone = false;
         } else if (!tile.getMovingObjects().isEmpty()) {
            bDone = false;
         } else if (tile.has(IsoObjectType.stairsBN) || tile.has(IsoObjectType.stairsMN) || tile.has(IsoObjectType.stairsTN)) {
            bDone = false;
         } else if (tile.has(IsoObjectType.stairsBW) || tile.has(IsoObjectType.stairsMW) || tile.has(IsoObjectType.stairsTW)) {
            bDone = false;
         }
      } while (!bDone);

      return tile;
   }

   public IsoGridSquare getRandomFreeTileInRoom() {
      Stack<IsoRoom> rooms = new Stack<>();

      for (int n = 0; n < this.roomList.size(); n++) {
         if (this.roomList.get(n).tileList.size() > 9
            && !this.roomList.get(n).exits.isEmpty()
            && this.roomList.get(n).tileList.getFirst().getProperties().has(IsoFlagType.solidfloor)) {
            rooms.add(this.roomList.get(n));
         }
      }

      if (rooms.isEmpty()) {
         return null;
      }

      IsoRoom room = rooms.get(Rand.Next(rooms.size()));
      return room.getFreeTile();
   }

   public void roomSpotted(IsoRoom room) {
      synchronized (this.spottedRooms) {
         if (pzopt.LoopAb.D23 && room != null) { // pzopt: loops=D23, the place it was put at last: there it still is until the list is worked off
            boolean there = room.pzoptSpottedAt < this.spottedRooms.size() && this.spottedRooms.get(room.pzoptSpottedAt) == room; // pzopt: loops=D23
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_D23, there == this.spottedRooms.contains(room)); // pzopt: devLoopCheck, loops=D23: not at its place = not in the list (every call counts since round 10)
            if (there && pzopt.LoopAb.on(pzopt.LoopAb.I_D23)) return; // pzopt: loops=D23
         } // pzopt: loops=D23
         if (!this.spottedRooms.contains(room)) {
            if (pzopt.LoopAb.D23 && room != null) room.pzoptSpottedAt = this.spottedRooms.size(); // pzopt: loops=D23
            this.spottedRooms.push(room);
         }
      }
   }

   public void ProcessSpottedRooms() {
      synchronized (this.spottedRooms) {
         for (int i = 0; i < this.spottedRooms.size(); i++) {
            IsoRoom room = this.spottedRooms.get(i);
            if (!room.def.doneSpawn) {
               room.def.doneSpawn = true;
               LuaEventManager.triggerEvent("OnSeeNewRoom", room);
               VirtualZombieManager.instance.roomSpotted(room);
               if (!GameClient.client
                  && (
                     "shed".equals(room.def.name)
                        || "garage".equals(room.def.name)
                        || "garagestorage".equals(room.def.name)
                        || "storageunit".equals(room.def.name)
                        || "farmstorage".equals(room.def.name)
                  )) {
                  int chance = 7;
                  if ("shed".equals(room.def.name) || "garagestorage".equals(room.def.name) || "farmstorage".equals(room.def.name)) {
                     chance = 4;
                  }

                  switch (SandboxOptions.instance.generatorSpawning.getValue()) {
                     case 1:
                        chance = 0;
                        break;
                     case 2:
                        chance += 20;
                        break;
                     case 3:
                        chance += 3;
                        break;
                     case 4:
                        chance += 2;
                     case 5:
                     default:
                        break;
                     case 6:
                        chance -= 2;
                        break;
                     case 7:
                        chance -= 3;
                  }

                  if (room.isRural() && chance != 0 && Rand.Next(chance) == 0) {
                     room.spawnRandomWorkstation();
                  }

                  if (chance != 0 && Rand.Next(chance) == 0) {
                     IsoGridSquare square = room.getRandomDoorFreeSquare();
                     if (square != null) {
                        square.spawnRandomGenerator();
                     }
                  }
               }
            }
         }

         this.spottedRooms.clear();
      }
   }

   public IsoObject addTileObject(IsoGridSquare sq, String spriteName) {
      if (sq == null) {
         return null;
      }

      IsoObject obj = IsoObject.getNew(sq, spriteName, null, false);
      sq.AddTileObject(obj);
      MapObjects.newGridSquare(sq);
      MapObjects.loadGridSquare(sq);
      return obj;
   }

   public void save(DataOutputStream output, boolean bDoChars) throws IOException {
      while (ChunkSaveWorker.instance.saving) {
         try {
            MainThread.busyWait();
            Thread.sleep(30L);
         } catch (InterruptedException e) {
            ExceptionLogger.logException(e);
         }
      }

      for (int n = 0; n < IsoPlayer.numPlayers; n++) {
         this.chunkMap[n].Save();
      }

      output.writeInt(this.width);
      output.writeInt(this.height);
      output.writeInt(maxHeight);
      File outFile = ZomboidFileSystem.instance.getFileInCurrentSave("map_t.bin");
      FileOutputStream outStream = new FileOutputStream(outFile);
      output = new DataOutputStream(new BufferedOutputStream(outStream));
      GameTime.instance.save(output);
      output.flush();
      output.close();
      if (!GameClient.client) {
         IsoWorld.instance.metaGrid.save();
      }

      if (PlayerDB.isAllow()) {
         PlayerDB.getInstance().savePlayers();
      }

      ReanimatedPlayers.instance.saveReanimatedPlayers();
   }

   public boolean LoadPlayer(int worldVersion) throws FileNotFoundException, IOException {
      if (GameClient.client) {
         return ClientPlayerDB.getInstance().loadNetworkPlayer();
      }

      File inFile = ZomboidFileSystem.instance.getFileInCurrentSave("map_p.bin");
      if (!inFile.exists()) {
         PlayerDB.getInstance().importPlayersFromVehiclesDB();
         return PlayerDB.getInstance().loadLocalPlayer(1);
      }

      FileInputStream inStream = new FileInputStream(inFile);
      BufferedInputStream input = new BufferedInputStream(inStream);
      synchronized (SliceY.SliceBufferLock) {
         SliceY.SliceBuffer.clear();
         int numBytes = input.read(SliceY.SliceBuffer.array());
         SliceY.SliceBuffer.limit(numBytes);
         byte b1 = SliceY.SliceBuffer.get();
         byte b2 = SliceY.SliceBuffer.get();
         byte b3 = SliceY.SliceBuffer.get();
         byte b4 = SliceY.SliceBuffer.get();
         if (b1 == 80 && b2 == 76 && b3 == 89 && b4 == 82) {
            worldVersion = SliceY.SliceBuffer.getInt();
         } else {
            SliceY.SliceBuffer.rewind();
         }

         String serverPlayerID = GameWindow.ReadString(SliceY.SliceBuffer);
         if (GameClient.client && !IsoPlayer.isServerPlayerIDValid(serverPlayerID)) {
            GameLoadingState.gameLoadingString = Translator.getText("IGUI_MP_ServerPlayerIDMismatch");
            GameLoadingState.playerWrongIP = true;
            return false;
         }

         instance.chunkMap[IsoPlayer.getPlayerIndex()].worldX = SliceY.SliceBuffer.getInt() + IsoWorld.saveoffsetx * 32;
         instance.chunkMap[IsoPlayer.getPlayerIndex()].worldY = SliceY.SliceBuffer.getInt() + IsoWorld.saveoffsety * 32;
         SliceY.SliceBuffer.getInt();
         SliceY.SliceBuffer.getInt();
         SliceY.SliceBuffer.getInt();
         if (IsoPlayer.getInstance() == null) {
            IsoPlayer.setInstance(new IsoPlayer(instance));
            IsoPlayer.players[0] = IsoPlayer.getInstance();
         }

         IsoPlayer.getInstance().load(SliceY.SliceBuffer, worldVersion);
         inStream.close();
      }

      PlayerDB.getInstance().saveLocalPlayersForce();
      inFile.delete();
      PlayerDB.getInstance().uploadLocalPlayers2DB();
      return true;
   }

   public IsoGridSquare getRelativeGridSquare(int x, int y, int z) {
      int wx = this.chunkMap[0].getWorldXMin() * 8;
      int wy = this.chunkMap[0].getWorldYMin() * 8;
      x += wx;
      y += wy;
      return this.getGridSquare(x, y, z);
   }

   public IsoGridSquare createNewGridSquare(int x, int y, int z, boolean recalcAll) {
      if (!IsoWorld.instance.isValidSquare(x, y, z)) {
         return null;
      }

      IsoGridSquare sq = this.getGridSquare(x, y, z);
      if (sq != null) {
         return sq;
      }

      if (GameServer.server) {
         int wx = PZMath.coorddivision(x, 8);
         int wy = PZMath.coorddivision(y, 8);
         if (ServerMap.instance.getChunk(wx, wy) != null) {
            sq = IsoGridSquare.getNew(this, null, x, y, z);
            ServerMap.instance.setGridSquare(x, y, z, sq);
         }
      } else if (this.getChunkForGridSquare(x, y, z) != null) {
         sq = IsoGridSquare.getNew(this, null, x, y, z);
         this.ConnectNewSquare(sq, true);
      }

      if (sq != null && recalcAll) {
         sq.RecalcAllWithNeighbours(true);
      }

      return sq;
   }

   public IsoGridSquare getGridSquareDirect(int x, int y, int z, int playerIndex) {
      if (GameServer.server) {
         return null;
      }

      int length = IsoChunkMap.chunkWidthInTiles;
      return this.chunkMap[playerIndex].getGridSquareDirect(x, y, z);
   }

   public boolean isInChunkMap(int x, int y) {
      for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
         int minX = this.chunkMap[pn].getWorldXMinTiles();
         int maxX = this.chunkMap[pn].getWorldXMaxTiles();
         int minY = this.chunkMap[pn].getWorldYMinTiles();
         int maxY = this.chunkMap[pn].getWorldYMaxTiles();
         if (x >= minX && x < maxX && y >= minY && y < maxY) {
            return true;
         }
      }

      return false;
   }

   public Set<IsoObject> getProcessIsoObjectRemove() {
      return this.processIsoObjectRemove;
   }

   public void checkHaveRoof(int x, int y) {
      boolean haveRoof = false;

      for (int z = 31; z >= 0; z--) {
         IsoGridSquare sq = this.getGridSquare(x, y, z);
         if (sq != null) {
            if (haveRoof != sq.haveRoof) {
               sq.haveRoof = haveRoof;
               sq.RecalcAllWithNeighbours(true);
            }

            if (sq.hasRainBlockingTile()) {
               haveRoof = true;
            }
         }
      }
   }

   public IsoZombie getFakeZombieForHit() {
      if (this.fakeZombieForHit == null) {
         this.fakeZombieForHit = new IsoZombie(this);
      }

      return this.fakeZombieForHit;
   }

   public void addHeatSource(IsoHeatSource heatSource) {
      if (this.heatSources.contains(heatSource)) {
         DebugLog.log("ERROR addHeatSource called again with the same HeatSource");
      } else {
         this.heatSources.add(heatSource);
      }
   }

   public void removeHeatSource(IsoHeatSource heatSource) {
      this.heatSources.remove(heatSource);
   }

   public void updateHeatSources() {
      if (!GameServer.server) {
         for (int i = this.heatSources.size() - 1; i >= 0; i--) {
            IsoHeatSource heatSource = this.heatSources.get(i);
            if (!heatSource.isInBounds()) {
               this.heatSources.remove(i);
            }
         }
      }
   }

   public int getHeatSourceTemperature(int x, int y, int z) {
      int temperature = 0;

      for (int i = 0; i < this.heatSources.size(); i++) {
         IsoHeatSource heatSource = this.heatSources.get(i);
         if (heatSource.getZ() == z) {
            float distSq = IsoUtils.DistanceToSquared(x, y, heatSource.getX(), heatSource.getY());
            if (distSq < heatSource.getRadius() * heatSource.getRadius()) {
               TestResults los = LosUtil.lineClear(this, heatSource.getX(), heatSource.getY(), heatSource.getZ(), x, y, z, false);
               if (los == TestResults.Clear || los == TestResults.ClearThroughOpenDoor) {
                  temperature = (int)(temperature + heatSource.getTemperature() * (1.0 - Math.sqrt(distSq) / heatSource.getRadius()));
               }
            }
         }
      }

      return temperature;
   }

   public float getHeatSourceHighestTemperature(float surroundingAirTemperature, int x, int y, int z) {
      float temperature = surroundingAirTemperature;

      for (int i = 0; i < this.heatSources.size(); i++) {
         IsoHeatSource heatSource = this.heatSources.get(i);
         if (heatSource.getZ() == z) {
            float distSq = IsoUtils.DistanceToSquared(x, y, heatSource.getX(), heatSource.getY());
            IsoGridSquare gs = this.getGridSquare(heatSource.getX(), heatSource.getY(), heatSource.getZ());
            float mod = 0.0F;
            if (gs != null) {
               if (!gs.isInARoom()) {
                  mod = surroundingAirTemperature - 30.0F;
                  if (mod < -15.0F) {
                     mod = -15.0F;
                  } else if (mod > 5.0F) {
                     mod = 5.0F;
                  }
               } else {
                  mod = surroundingAirTemperature - 30.0F;
                  if (mod < -7.0F) {
                     mod = -7.0F;
                  } else if (mod > 7.0F) {
                     mod = 7.0F;
                  }
               }
            }

            float testTemp = ClimateManager.lerp(
               (float)(1.0 - Math.sqrt(distSq) / heatSource.getRadius()), surroundingAirTemperature, heatSource.getTemperature() + mod
            );
            if (!(testTemp <= temperature) && distSq < heatSource.getRadius() * heatSource.getRadius()) {
               TestResults los = LosUtil.lineClear(this, heatSource.getX(), heatSource.getY(), heatSource.getZ(), x, y, z, false);
               if (los == TestResults.Clear || los == TestResults.ClearThroughOpenDoor) {
                  temperature = testTemp;
               }
            }
         }
      }

      return temperature;
   }

   public void putInVehicle(IsoGameCharacter chr) {
      if (chr != null && chr.savedVehicleSeat != -1) {
         int chunkMinX = (PZMath.fastfloor(chr.getX()) - 4) / 8;
         int chunkMinY = (PZMath.fastfloor(chr.getY()) - 4) / 8;
         int chunkMaxX = (PZMath.fastfloor(chr.getX()) + 4) / 8;
         int chunkMaxY = (PZMath.fastfloor(chr.getY()) + 4) / 8;

         for (int wy = chunkMinY; wy <= chunkMaxY; wy++) {
            for (int wx = chunkMinX; wx <= chunkMaxX; wx++) {
               IsoChunk chunk = this.getChunkForGridSquare(wx * 8, wy * 8, PZMath.fastfloor(chr.getZ()));
               if (chunk != null) {
                  for (int i = 0; i < chunk.vehicles.size(); i++) {
                     BaseVehicle vehicle = chunk.vehicles.get(i);
                     if (PZMath.fastfloor(vehicle.getZ()) == PZMath.fastfloor(chr.getZ())
                        && IsoUtils.DistanceToSquared(vehicle.getX(), vehicle.getY(), chr.savedVehicleX, chr.savedVehicleY) < 0.010000001F) {
                        if (vehicle.vehicleId == -1) {
                           return;
                        }

                        Position position = vehicle.getPassengerPosition(chr.savedVehicleSeat, "inside");
                        if (position != null && !vehicle.isSeatOccupied(chr.savedVehicleSeat)) {
                           vehicle.enter(chr.savedVehicleSeat, chr, position.offset);
                           LuaEventManager.triggerEvent("OnEnterVehicle", chr);
                           if (vehicle.getCharacter(chr.savedVehicleSeat) == chr && chr.savedVehicleRunning) {
                              vehicle.resumeRunningAfterLoad();
                           }
                        }

                        return;
                     }
                  }
               }
            }
         }
      }
   }

   @Deprecated
   public void resumeVehicleSounds(IsoGameCharacter chr) {
      if (chr != null && chr.savedVehicleSeat != -1) {
         int chunkMinX = (PZMath.fastfloor(chr.getX()) - 4) / 8;
         int chunkMinY = (PZMath.fastfloor(chr.getY()) - 4) / 8;
         int chunkMaxX = (PZMath.fastfloor(chr.getX()) + 4) / 8;
         int chunkMaxY = (PZMath.fastfloor(chr.getY()) + 4) / 8;

         for (int wy = chunkMinY; wy <= chunkMaxY; wy++) {
            for (int wx = chunkMinX; wx <= chunkMaxX; wx++) {
               IsoChunk chunk = this.getChunkForGridSquare(wx * 8, wy * 8, PZMath.fastfloor(chr.getZ()));
               if (chunk != null) {
                  for (int i = 0; i < chunk.vehicles.size(); i++) {
                     BaseVehicle vehicle = chunk.vehicles.get(i);
                     if (vehicle.lightbarSirenMode.isEnable()) {
                        vehicle.setLightbarSirenMode(vehicle.lightbarSirenMode.get());
                     }
                  }
               }
            }
         }
      }
   }

   public void AddUniqueToBuildingList(ArrayList<IsoBuilding> buildings, IsoBuilding inBuilding) {
      for (int i = 0; i < buildings.size(); i++) {
         if (buildings.get(i) == inBuilding) {
            return;
         }
      }

      buildings.add(inBuilding);
   }

   public IsoSpriteManager getSpriteManager() {
      return IsoSpriteManager.instance;
   }

   public List<IsoAnimal> getAnimals() {
      List<IsoAnimal> animalList = new LinkedList<>();

      for (IsoMovingObject obj : this.objectList) {
         if (obj instanceof IsoAnimal animal) {
            animalList.add(animal);
         }
      }

      return animalList;
   }

   @UsedFromLua
   public static boolean isBasementWallAdjacentToTheVoid_North(IsoObject object) {
      return isBasementWallAdjacentToTheVoid(object, IsoFlagType.WallN, IsoDirections.N);
   }

   @UsedFromLua
   public static boolean isBasementWallAdjacentToTheVoid_West(IsoObject object) {
      return isBasementWallAdjacentToTheVoid(object, IsoFlagType.WallW, IsoDirections.W);
   }

   private static boolean isBasementWallAdjacentToTheVoid(IsoObject object, IsoFlagType wallType, IsoDirections adjacentDir) {
      if (object == null) {
         return false;
      }

      if (!object.hasProperty(wallType) && !object.hasProperty(IsoFlagType.WallNW)) {
         return false;
      }

      IsoGridSquare square = object.getSquare();
      if (square == null) {
         return false;
      }

      if (square.getZ() >= 0) {
         return false;
      }

      if (square.getFloor() == null) {
         return true;
      }

      IsoGridSquare adjacent = square.getAdjacentSquare(adjacentDir);
      return adjacent == null || adjacent.getFloor() == null;
   }

   public enum BuildingSearchCriteria {
      Food,
      Defense,
      Wood,
      Weapons,
      General;
   }

   public record StencilArea(int stencilX1, int stencilY1, int stencilX2, int stencilY2, int x, int y, int texWidth, int texHeight, int offX, int offY) {
   }

   public static class s_performance {
      static final PerformanceProfileProbe isoCellUpdate = new PerformanceProfileProbe("IsoCell.update");
      static final PerformanceProfileProbe isoCellRender = new PerformanceProfileProbe("IsoCell.render");
      public static final PerformanceProfileProbe isoCellRenderTiles = new PerformanceProfileProbe("IsoCell.renderTiles");
      static final PerformanceProfileProbe isoCellDoBuilding = new PerformanceProfileProbe("IsoCell.doBuilding");

      public static class renderTiles {
         public static final PerformanceProfileProbe performRenderTiles = new PerformanceProfileProbe("performRenderTiles");
         public static final PerformanceProfileProbe recalculateAnyGridStacks = new PerformanceProfileProbe("recalculateAnyGridStacks");
         public static final PerformanceProfileProbe flattenAnyFoliage = new PerformanceProfileProbe("flattenAnyFoliage");
         public static final PerformanceProfileProbe renderDebugPhysics = new PerformanceProfileProbe("renderDebugPhysics");
         public static final PerformanceProfileProbe renderDebugLighting = new PerformanceProfileProbe("renderDebugLighting");
      }
   }
}
