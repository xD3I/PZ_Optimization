package zombie.iso.fboRenderChunk;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.joml.Vector2f;
import se.krka.kahlua.j2se.KahluaTableImpl;
import se.krka.kahlua.vm.JavaFunction;
import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import zombie.GameProfiler;
import zombie.GameTime;
import zombie.GameWindow;
import zombie.IndieGL;
import zombie.SandboxOptions;
import zombie.GameProfiler.ProfileArea;
import zombie.Lua.LuaEventManager;
import zombie.Lua.LuaManager;
import zombie.audio.FMODAmbientWalls;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.IsoGameCharacter.Location;
import zombie.core.BoxedStaticValues;
import zombie.core.Color;
import zombie.core.Core;
import zombie.core.PZForkJoinPool;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.opengl.RenderThread;
import zombie.core.opengl.Shader;
import zombie.core.profiling.AbstractPerformanceProfileProbe;
import zombie.core.profiling.PerformanceProfileProbe;
import zombie.core.properties.IsoPropertyType;
import zombie.core.skinnedmodel.model.ItemModelRenderer;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.debug.DebugOptions;
import zombie.debug.LineDrawer;
import zombie.gameStates.DebugChunkState;
import zombie.input.GameKeyboard;
import zombie.input.JoypadManager;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoDirections;
import zombie.iso.IsoDepthHelper; // pzopt: tree pass
import zombie.iso.IsoFloorBloodSplat;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMarkers;
import zombie.iso.IsoMetaCell;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoPuddles;
import zombie.iso.IsoPuddlesGeometry;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWater;
import zombie.iso.IsoWaterGeometry;
import zombie.iso.IsoWorld;
import zombie.iso.LightingJNI;
import zombie.iso.RoomDef;
import zombie.iso.WorldMarkers;
import zombie.iso.IsoCell.s_performance;
import zombie.iso.IsoCell.s_performance.renderTiles;
import zombie.iso.LightingJNI.VisibleRoom;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.areas.IsoBuilding;
import zombie.iso.areas.IsoRoom;
import zombie.iso.fboRenderChunk.FBORenderCutaways.ChunkLevelData;
import zombie.iso.objects.GridSquareEdgeFacingDirection;
import zombie.iso.objects.IsoBarbecue;
import zombie.iso.objects.IsoBarricade;
import zombie.iso.objects.IsoCarBatteryCharger;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoFire;
import zombie.iso.objects.IsoMannequin;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWindowFrame;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.iso.objects.interfaces.BarricadeAble;
import zombie.iso.sprite.CorpseFlies;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance; // pzopt: tree pass
import zombie.iso.sprite.IsoSpriteGrid;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.sprite.shapers.FloorShaper;
import zombie.iso.sprite.shapers.FloorShaperAttachedSprites;
import zombie.iso.sprite.shapers.FloorShaperDeDiamond;
import zombie.iso.sprite.shapers.FloorShaperDiamond;
import zombie.iso.sprite.shapers.WallShaperN;
import zombie.iso.sprite.shapers.WallShaperW;
import zombie.iso.weather.fog.ImprovedFog;
import zombie.iso.weather.fx.WeatherFxMask;
import zombie.network.GameClient;
import zombie.popman.ObjectPool;
import zombie.tileDepth.TileSeamModifier;
import zombie.tileDepth.TileSeamManager.Tiles;
import zombie.ui.UIManager;
import zombie.util.Type;
import zombie.util.list.PZArrayUtil;
import zombie.vehicles.BaseVehicle;
import zombie.vispoly.VisibilityPolygon2;

public final class FBORenderCell {
   public static final FBORenderCell instance = new FBORenderCell();
   private static final float BLACK_OUT_DIST = 10.0F;
   public static final boolean OUTLINE_DOUBLEDOOR_FRAMES = true;
   public static IsoObject lowestCutawayObjectW;
   public static IsoObject lowestCutawayObjectN;
   public IsoCell cell;
   public final ArrayList<IsoGridSquare> waterSquares = new ArrayList<>();
   public final ArrayList<IsoGridSquare> waterAttachSquares = new ArrayList<>();
   public final ArrayList<IsoGridSquare> fishSplashSquares = new ArrayList<>();
   public final ArrayList<IsoMannequin> mannequinList = new ArrayList<>();
   public boolean renderAnimatedAttachments;
   public boolean renderTranslucentOnly;
   public boolean renderWindowFrameOutline;
   public boolean renderDebugChunkState;
   private final FBORenderCell.PerPlayerData[] perPlayerData = new FBORenderCell.PerPlayerData[4];
   private long currentTimeMillis;
   private boolean windEffects;
   private boolean waterShader;
   private int puddlesQuality = -1;
   private float puddlesValue;
   private float wetGroundValue;
   private long puddlesRedrawTimeMs;
   private float snowFracTarget;
   private final int maxChunksPerFrame = 5;
   private final ColorInfo defColorInfo = new ColorInfo(1.0F, 1.0F, 1.0F, 1.0F);
   private final ArrayList<ArrayList<IsoFloorBloodSplat>> splatByType = new ArrayList<>();
   private final ArrayList<IsoWorldInventoryObject> tempWorldInventoryObjects = new ArrayList<>(16);
   private final pzopt.ds.KeySort pzoptItemSort = pzopt.Ds.SORTS ? new pzopt.ds.KeySort() : null; // pzopt: dsSorts
   private final ArrayList<IsoGridSquare> tempSquares = new ArrayList<>(64);
   private final ArrayList<IsoGameCharacter.Location> tempLocations = new ArrayList<>();
   private final ObjectPool<IsoGameCharacter.Location> locationPool = new ObjectPool(IsoGameCharacter.Location::new, "FBORenderCell.locationPool");
   private long delayedLoadingTimerMs;
   private boolean invalidateDelayedLoadingLevels;
   public static final PerformanceProfileProbe calculateRenderInfo = new PerformanceProfileProbe("FBORenderCell.calculateRenderInfo");
   public static final PerformanceProfileProbe cutaways = new PerformanceProfileProbe("FBORenderCell.cutaways");
   public static final PerformanceProfileProbe fog = new PerformanceProfileProbe("FBORenderCell.fog");
   public static final PerformanceProfileProbe puddles = new PerformanceProfileProbe("FBORenderCell.puddles");
   public static final PerformanceProfileProbe renderOneChunk = new PerformanceProfileProbe("FBORenderCell.renderOneChunk");
   public static final PerformanceProfileProbe renderOneChunkLevel = new PerformanceProfileProbe("FBORenderCell.renderOneChunkLevel");
   public static final PerformanceProfileProbe renderOneChunkLevel2 = new PerformanceProfileProbe("FBORenderCell.renderOneChunkLevel2");
   public static final PerformanceProfileProbe translucentFloor = new PerformanceProfileProbe("FBORenderCell.translucentFloor");
   public static final PerformanceProfileProbe translucentNonFloor = new PerformanceProfileProbe("FBORenderCell.translucentNonFloor");
   public static final PerformanceProfileProbe updateLighting = new PerformanceProfileProbe("FBORenderCell.updateLighting");
   public static final PerformanceProfileProbe water = new PerformanceProfileProbe("FBORenderCell.water");
   public static final PerformanceProfileProbe tilesProbe = new PerformanceProfileProbe("renderTiles");
   public static final PerformanceProfileProbe itemsProbe = new PerformanceProfileProbe("renderItemsInWorld");
   public static final PerformanceProfileProbe movingObjectsProbe = new PerformanceProfileProbe("renderMovingObjects");
   public static final PerformanceProfileProbe shadowsProbe = new PerformanceProfileProbe("renderShadows");
   public static final PerformanceProfileProbe visibilityProbe = new PerformanceProfileProbe("VisibilityPolygon2");
   public static final PerformanceProfileProbe translucentFloorObjectsProbe = new PerformanceProfileProbe("renderTranslucentFloorObjects");
   public static final PerformanceProfileProbe translucentObjectsProbe = new PerformanceProfileProbe("renderTranslucentObjects");
   public static final boolean FIX_CORPSE_CLIPPING = true;
   public static final boolean FIX_ITEM_CLIPPING = true;
   public static final boolean FIX_JUMBO_CLIPPING = true;
   private final ArrayList<IsoChunk> sortedChunks = new ArrayList<>(121);
   private static final float ALPHA_ADJACENT_TO_CUTAWAY_WALL = 0.25F;
   private static final float ALPHA_OCCLUDING_CEILING = 0.25F;
   private static final float ALPHA_OCCLUDING_EAVE = 0.05F;
   private static final float ALPHA_OCCLUDING_OTHER = 0.66F;
   private static final float ALPHA_OCCLUDING_STAIR = 0.5F;
   private static final float ALPHA_OCCLUDING_TABLETOP = 0.66F;
   public static float blackedOutRoomFadeBlackness;
   public static long blackedOutRoomFadeDurationMs = 800L;
   private final Object[] L_callBeforeWorldRender = new Object[4];

   static {
      pzopt.Overrides.onClassLoaded("zombie.iso.fboRenderChunk.FBORenderCell");
   }

   private FBORenderCell() {
      for (int playerIndex = 0; playerIndex < 4; playerIndex++) {
         this.perPlayerData[playerIndex] = new FBORenderCell.PerPlayerData(playerIndex);
      }
   }

   private static int pzoptDevRedrawFrames = -1;

   public void renderInternal() {
      pzopt.WorldPass.drawn(); // pzopt: our world pass runs this frame (a mod's own renderer in place of IsoCell.render leaves it out)
      boolean pzoptWind = pzopt.Sway.windHandoffBegin(); // pzopt: windSpriteSway (issue #41), the game's wind option reads off while the world renders; sway moves the baked plants
      try { // pzopt
         this.pzoptRenderInternal(); // pzopt
      } finally { // pzopt
         pzopt.Sway.windHandoffEnd(pzoptWind); // pzopt: the player's value back for the menus, options.ini and Lua
      } // pzopt
   } // pzopt

   private void pzoptRenderInternal() { // pzopt: stock renderInternal's body
      if (pzopt.Config.INSTRUMENT) pzoptTlFrame();
      if (pzopt.Config.DEV_REDRAW_FRAME > 0) {
         // dev: force a full redraw of every on-screen chunk level N frames after the first render
         if (pzoptDevRedrawFrames < 0) pzoptDevRedrawFrames = 0;
         if (++pzoptDevRedrawFrames == pzopt.Config.DEV_REDRAW_FRAME) {
            FBORenderCell.PerPlayerData pd = this.perPlayerData[IsoCamera.frameState.playerIndex];
            for (int i = 0; i < pd.onScreenChunks.size(); i++) {
               pd.onScreenChunks.get(i).invalidateRenderChunkLevels(1024L);
            }
            pzopt.Log.info("dev: redraw of " + pd.onScreenChunks.size() + " on-screen chunks forced");
         }
      }
      int playerIndex = IsoCamera.frameState.playerIndex;
      pzopt.EntityShadow.frameStart(playerIndex); // pzopt: entity shadows, the frame's light and probe bricks (its compute first in the frame: the pipeline has drained at the swap)
      pzopt.GlassShatter.beginFrame(playerIndex); // pzopt: glassShatter, windows broken since the last frame, the tiles' hand-over (before the bakes)
      pzopt.Liquid.frameStart(playerIndex); // pzopt: liquidBlood, the liquid's physics first in the frame
      pzopt.RealTrees.frameStart(playerIndex); // pzopt: realTrees, the switch and the weather on them (after the liquid's: its call moves the shared wind on)
      pzopt.Ripples.frameStart(playerIndex); // pzopt: rain rings / car wakes, last frame's compute passes first in this frame
      pzopt.Ground.frameStart(playerIndex); // pzopt: ground and grass, the frame's switches, the floor variant, the ground state's stamps and uploads
      if (pzopt.CharDraw.enabled()) {
         pzopt.CharDraw.walk(IsoWorld.instance.getCell().getObjectList(), this); // pzopt: charDrawPrep, the object walk on a worker from here
      }

      int playerZ = PZMath.fastfloor(IsoCamera.frameState.camCharacterZ);
      int x1 = 0;
      int y1 = 0;
      int x2 = 0 + IsoCamera.getOffscreenWidth(playerIndex);
      int y2 = 0 + IsoCamera.getOffscreenHeight(playerIndex);
      float topLeftX = IsoUtils.XToIso(0.0F, 0.0F, 0.0F);
      float topRightY = IsoUtils.YToIso(x2, 0.0F, 0.0F);
      float bottomRightX = IsoUtils.XToIso(x2, y2, 6.0F);
      float bottomLeftY = IsoUtils.YToIso(0.0F, y2, 6.0F);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      perPlayerData1.occludedGridX1 = (int)topLeftX;
      perPlayerData1.occludedGridY1 = (int)topRightY;
      perPlayerData1.occludedGridX2 = (int)bottomRightX;
      perPlayerData1.occludedGridY2 = (int)bottomLeftY;
      if (pzopt.Config.DEV_STENCIL_PROBE) this.pzoptStencilProbe("a0-beforeMask"); // pzopt: devStencilProbe
      pzopt.DefaultProgram.beforeStencilMask(); // pzopt: stencilMaskProgram, the mask quad draws with the game's default program whatever ran before it
      this.cell.drawStencilMask();
      if (pzopt.Config.DEV_STENCIL_PROBE) this.pzoptStencilProbe("a-afterMask"); // pzopt: devStencilProbe
      long lastPlayerWindowPeekingRoomId = this.cell.playerWindowPeekingRoomId[playerIndex];

      for (int i = 0; i < IsoPlayer.numPlayers; i++) {
         this.cell.playerWindowPeekingRoomId[i] = -1L;
         IsoPlayer player2 = IsoPlayer.players[i];
         if (player2 != null) {
            IsoBuilding currentBuilding = player2.getCurrentBuilding();
            if (currentBuilding == null) {
               IsoDirections playerDir = IsoDirections.fromAngle(player2.getForwardDirection());
               currentBuilding = this.cell.GetPeekedInBuilding(player2.getCurrentSquare(), playerDir);
               if (currentBuilding != null) {
                  this.cell.playerWindowPeekingRoomId[i] = this.cell.playerPeekedRoomId;
               }
            }
         }
      }

      if (lastPlayerWindowPeekingRoomId != this.cell.playerWindowPeekingRoomId[playerIndex]) {
         IsoPlayer.players[playerIndex].dirtyRecalcGridStack = true;
      }

      this.callBeforeWorldRender(playerIndex);

      try {
         int maxHeight = playerZ < 0 ? playerZ : IsoCell.getInstance().chunkMap[playerIndex].maxHeight;
         int min = this.cell.chunkMap[playerIndex].minHeight;
         min = Math.max(min, playerZ);
         long pzoptRtT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
         this.RenderTiles(min, maxHeight);
         pzopt.GtAb.end(pzopt.GtAb.S_TILES_INTERNAL, pzoptRtT); // pzopt
      } catch (Exception ex) {
         ExceptionLogger.logException(ex);
      }

      if (IsoGridSquare.getRecalcLightTime() < 0.0F) {
         IsoGridSquare.setRecalcLightTime(60.0F);
      }

      if (IsoGridSquare.getLightcache() <= 0) {
         IsoGridSquare.setLightcache(90);
      }

      ProfileArea var24 = GameProfiler.getInstance().profile("renderLast");
      long pzoptRlT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer

      try {
         boolean pzoptLast = pzopt.LoopAb.on(pzopt.LoopAb.I_B9) && this.pzoptRenderLast(); // pzopt: loops=B9
         if (!pzoptLast) // pzopt: loops=B9
         for (IsoMovingObject obj : this.cell.getObjectList()) {
            obj.renderlast();
         }

         for (int i = 0; !pzoptLast && i < this.cell.getStaticUpdaterObjectList().size(); i++) { // pzopt: loops=B9
            IsoObject obj = (IsoObject)this.cell.getStaticUpdaterObjectList().get(i);
            obj.renderlast();
         }
         pzopt.GtAb.end(pzopt.GtAb.S_RENDERLAST, pzoptRlT); // pzopt
      } catch (Throwable var21) {
         if (var24 != null) {
            try {
               var24.close();
            } catch (Throwable var19) {
               var21.addSuppressed(var19);
            }
         }

         throw var21;
      }

      if (var24 != null) {
         var24.close();
      }

      IsoTree.checkChopTreeIndicators(playerIndex);
      IsoTree.renderChopTreeIndicators();
      this.cell.DoBuilding(playerIndex, true);
   }

   /** // pzopt: loops=B9
    * pzopt: loops=B9, renderlast of everything in the cell without the calls that do nothing: a plain zombie without chat, outline
    * or a screen position to set, and while no chat line is shown anywhere the vehicles, radios and televisions. False = not possible now. // pzopt: loops=B9
    */ // pzopt: loops=B9
   private boolean pzoptRenderLast() { // pzopt: loops=B9
      if (Core.debug || !pzopt.RenderLast.skipUpdaters() || DebugOptions.instance.zombieRenderCanCrawlUnderVehicle.getValue() // pzopt: loops=B9
         || DebugOptions.instance.zombieRenderMemory.getValue() || DebugOptions.instance.zombieRenderViewDistance.getValue()) { // pzopt: loops=B9
         return false; // pzopt: loops=B9
      } // pzopt: loops=B9
      boolean chat = zombie.chat.ChatElement.pzoptAnyChat(); // pzopt: loops=B9
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt: loops=B9
      pzopt.Calm.sync(); // pzopt: calmZombies
      IsoMovingObject[] pzoptAct = pzopt.Calm.view ? pzopt.Calm.act : null; // pzopt: calmZombies, the objects that are not calm
      java.util.Iterator<IsoMovingObject> pzoptIt = pzoptAct == null ? this.cell.getObjectList().iterator() : null; // pzopt
      for (int pzoptI = 0; pzoptAct != null ? pzoptI < pzopt.Calm.actN : pzoptIt.hasNext(); pzoptI++) { // pzopt: loops=B9
         IsoMovingObject obj = pzoptAct != null ? pzoptAct[pzoptI] : pzoptIt.next(); // pzopt: loops=B9
         Class<?> type = obj.getClass(); // pzopt: loops=B9
         if (type == zombie.characters.IsoZombie.class) { // pzopt: loops=B9
            if ((obj.sx != 0.0F || obj.def == null) && !obj.isOutlineHighlight(playerIndex) // pzopt: loops=B9
               && !(chat && ((zombie.characters.IsoZombie)obj).getChatElement().getHasChatToDisplay())) { // pzopt: loops=B9
               if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B9, !((zombie.characters.IsoZombie)obj).getChatElement().getHasChatToDisplay()); // pzopt: loops=B9
               continue; // pzopt: loops=B9
            } // pzopt: loops=B9
         } else if (!chat && type == BaseVehicle.class) { // pzopt: loops=B9
            if (pzopt.LoopCheck.ON) pzoptCheckQuiet((BaseVehicle)obj); // pzopt: loops=B9
            continue; // pzopt: loops=B9
         } // pzopt: loops=B9
         obj.renderlast(); // pzopt: loops=B9
      } // pzopt: loops=B9
      ArrayList<IsoObject> all = this.cell.getStaticUpdaterObjectList(); // pzopt: loops=B9
      for (int i = 0; i < all.size(); i++) { // pzopt: loops=B9
         IsoObject obj = all.get(i); // pzopt: loops=B9
         if (!chat && (obj.getClass() == zombie.iso.objects.IsoRadio.class || obj.getClass() == zombie.iso.objects.IsoTelevision.class)) { // pzopt: loops=B9
            if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_B9, !((zombie.iso.objects.IsoWaveSignal)obj).getChatElement().getHasChatToDisplay()); // pzopt: loops=B9
            continue; // pzopt: loops=B9
         } // pzopt: loops=B9
         obj.renderlast(); // pzopt: loops=B9
      } // pzopt: loops=B9
      return true; // pzopt: loops=B9
   } // pzopt: loops=B9

   private static void pzoptCheckQuiet(BaseVehicle vehicle) { // pzopt: devLoopCheck, loops=B9
      boolean quiet = true; // pzopt: loops=B9
      for (int i = 0; i < vehicle.getPartCount(); i++) { // pzopt: loops=B9
         zombie.chat.ChatElement c = vehicle.getPartByIndex(i).getChatElement(); // pzopt: loops=B9
         quiet &= c == null || !c.getHasChatToDisplay(); // pzopt: loops=B9
      } // pzopt: loops=B9
      pzopt.LoopCheck.count(pzopt.LoopAb.I_B9, quiet); // pzopt: loops=B9
   } // pzopt: loops=B9

   public void RenderTiles(int minHeight, int maxHeight) {
      this.cell.minHeight = minHeight;
      AbstractPerformanceProfileProbe var3 = s_performance.isoCellRenderTiles.profile();

      try {
         this.renderTilesInternal(maxHeight);
      } catch (Throwable var7) {
         if (var3 != null) {
            try {
               var3.close();
            } catch (Throwable var6) {
               var7.addSuppressed(var6);
            }
         }

         throw var7;
      }

      if (var3 != null) {
         var3.close();
      }
   }

   private void renderTilesInternal(int maxHeight) {
      pzopt.GpuSections.frame(IsoWorld.instance.getFrameNo()); // pzopt: GPU sections per-frame tick
      pzopt.Cull.frameStart(IsoWorld.instance.getFrameNo()); // pzopt: compositeCull, this frame's entry (ahead of any bake of the frame)
      this.pzoptUpdateTreeMode(); // pzopt: treeBakeMaxChunksPerSec, once per frame
      FBORenderChunkManager.instance.recycle();
      if (DebugOptions.instance.terrain.renderTiles.enable.getValue()) {
         if (IsoCell.floorRenderShader == null) {
            RenderThread.invokeOnRenderContext(this.cell::initTileShaders);
         }

         FBORenderLevels.clearCachedSquares = !pzoptKeepPerFrameLists(); // pzopt: see pzoptKeepPerFrameLists
         int playerIndex = IsoCamera.frameState.playerIndex;
         IsoPlayer player = IsoPlayer.players[playerIndex];
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
         player.dirtyRecalcGridStackTime = player.dirtyRecalcGridStackTime - GameTime.getInstance().getMultiplier() / 4.0F;
         this.currentTimeMillis = System.currentTimeMillis();
         int currentZ = PZMath.fastfloor(IsoCamera.frameState.camCharacterZ);
         ProfileArea bForceCutawayUpdate = GameProfiler.getInstance().profile("updateWeatherMask");

         try {
            this.updateWeatherMask(playerIndex, currentZ);
         } catch (Throwable var28) {
            if (bForceCutawayUpdate != null) {
               try {
                  bForceCutawayUpdate.close();
               } catch (Throwable var21) {
                  var28.addSuppressed(var21);
               }
            }

            throw var28;
         }

         if (bForceCutawayUpdate != null) {
            bForceCutawayUpdate.close();
         }

         boolean bForceCutawayUpdatex = false;
         if (perPlayerData1.lastZ != currentZ) {
            if (currentZ < 0 != perPlayerData1.lastZ < 0) {
               player.dirtyRecalcGridStack = true;
               this.invalidateAll(playerIndex);
            } else if (player.getBuilding() != null) {
               player.getBuilding().getDef().invalidateOverlappedChunkLevelsAbove(playerIndex, PZMath.min(currentZ, perPlayerData1.lastZ), 2048L);
            } else if (player.isClimbing()) {
               bForceCutawayUpdatex = true;
            }

            perPlayerData1.lastZ = currentZ;
            this.checkSeenRooms(player, currentZ);
         }

         if (pzopt.FloorDecals.weather(playerIndex)) this.pzoptRedrawAll(playerIndex); // pzopt: floorDecalsDry, the puddles came or dried up
         if (pzopt.FogTiles.weather(playerIndex)) this.pzoptRedrawAll(playerIndex); // pzopt: fogTilesPerFrame, the fog came or went
         int puddlesValue1 = (int)Math.ceil(IsoPuddles.getInstance().getPuddlesSizeFinalValue() * 500.0F);
         int wetGround1 = (int)Math.ceil(IsoPuddles.getInstance().getWetGroundFinalValue() * 500.0F);
         if (PerformanceSettings.puddlesQuality == 2
            && (this.puddlesValue != puddlesValue1 || this.wetGroundValue != wetGround1)
            && this.puddlesRedrawTimeMs + 1000L < this.currentTimeMillis) {
            this.puddlesValue = puddlesValue1;
            this.wetGroundValue = wetGround1;
            this.puddlesRedrawTimeMs = this.currentTimeMillis;
            this.invalidateAll(playerIndex);
         }

         if (SandboxOptions.instance.enableSnowOnGround.getValue() && this.snowFracTarget != this.cell.getSnowTarget()) {
            this.snowFracTarget = this.cell.getSnowTarget();
            this.invalidateAll(playerIndex);
         }

         CompletableFuture<Boolean> checkFuture = null;
         if (DebugOptions.instance.threadGridStacks.getValue()) {
            checkFuture = CompletableFuture.supplyAsync(() -> this.recalculateGridStacks(player, playerIndex), PZForkJoinPool.commonPool());
         }

         ProfileArea size = GameProfiler.getInstance().profile("runChecks");
         boolean var31; // pzopt: decompiler fix (declarations dropped)
         boolean var32;

         try {
            var31 = bForceCutawayUpdatex | this.runChecks(playerIndex);
         } catch (Throwable var27) {
            if (size != null) {
               try {
                  size.close();
               } catch (Throwable var20) {
                  var27.addSuppressed(var20);
               }
            }

            throw var27;
         }

         if (size != null) {
            size.close();
         }

         AbstractPerformanceProfileProbe var36g = renderTiles.recalculateAnyGridStacks.profile();

         try {
            if (checkFuture != null) {
               var32 = var31 | checkFuture.join();
            } else {
               var32 = var31 | this.recalculateGridStacks(player, playerIndex);
            }
         } catch (Throwable var23) {
            if (var36g != null) {
               try {
                  var36g.close();
               } catch (Throwable var17) {
                  var23.addSuppressed(var17);
               }
            }

            throw var23;
         }

         if (var36g != null) {
            var36g.close();
         }

         for (int z = 0; z < 8; z++) {
            var32 |= this.checkDebugKeys(playerIndex, z);
         }

         boolean var33 = var32 | this.checkDebugKeys(playerIndex, currentZ);
         if (var33) {
            FBORenderCutaways.getInstance().squareChanged(null);
         }

         AbstractPerformanceProfileProbe var41 = cutaways.profile();

         try {
            boolean var34 = var33 | FBORenderCutaways.getInstance().checkPlayerRoom(playerIndex);
            boolean var35 = var34 | this.cell.SetCutawayRoomsForPlayer();
            boolean var36 = var35 | FBORenderCutaways.getInstance().checkExteriorWalls(perPlayerData1.onScreenChunks);
            boolean var37 = var36 | FBORenderCutaways.getInstance().checkSlopedSurfaces(perPlayerData1.onScreenChunks);
            if (var37) {
               FBORenderCutaways.getInstance().squareChanged(null);
            }

            boolean var38 = var37 | FBORenderCutaways.getInstance().checkOccludedRooms(playerIndex, perPlayerData1.onScreenChunks);
            // pzopt: bakeScheduler. The frame's grants are made before the bake preparation, which then prepares only the
            // granted levels: it walked every dirty level every frame (64 squares x 2 levels of cutaway tests and light-info
            // calls each), a held one included (17 % of the game thread in late frames, run td-prof3). Occlusion counts are
            // last frame's here.
            if (pzopt.FarLod.ON) pzopt.FarLod.frame(playerIndex); // pzopt: farLod, this frame's texture size; a zoom-in marks the coarse textures before the plan
            this.pzoptSchedPlanned = pzopt.BakeScheduler.ON && !this.pzoptZoomFlood && !pzopt.ResumeShot.capturing; // pzopt
            long pzoptBt = System.nanoTime(); // pzopt: bake timing (instrumented runs)
            if (this.pzoptSchedPlanned) { // pzopt
               this.pzoptSchedulePlan(playerIndex, this.currentTimeMillis); // pzopt
            } // pzopt
            if (pzopt.BakeLog.ON) { pzopt.BakeLog.preAdd(pzopt.BakeLog.PRE_SCHED, pzoptBt); pzoptBt = System.nanoTime(); } // pzopt: bake timing
            this.prepareChunksForUpdating(playerIndex);
            if (var38) {
               FBORenderCutaways.getInstance().doCutawayVisitSquares(playerIndex, this.pzoptCutawayVisitChunks(perPlayerData1));
            }
            if (pzopt.BakeLog.ON) pzopt.BakeLog.preAdd(pzopt.BakeLog.PRE_PREPARE, pzoptBt); // pzopt: bake timing
            if (playerIndex == 0) FBORenderCutaways.getInstance().pzoptHoldTick(this.currentTimeMillis); // pzopt: mirrors, a held mirror wall whose hold ran out gets its wall back (mirrorsCutawayHoldMs)
         } catch (Throwable var29) {
            if (var41 != null) {
               try {
                  var41.close();
               } catch (Throwable var18) {
                  var29.addSuppressed(var18);
               }
            }

            throw var29;
         }

         if (var41 != null) {
            var41.close();
         }

         perPlayerData1.occlusionChanged = false;
         long pzoptOccT = System.nanoTime(); // pzopt: bake timing (instrumented runs)
         if (FBORenderOcclusion.getInstance().enabled && this.pzoptHasDirtyChunkTexturesForOcclusion(playerIndex)) {
            perPlayerData1.occlusionChanged = true;
            int sizex = (perPlayerData1.occludedGridX2 - perPlayerData1.occludedGridX1 + 1)
               * (perPlayerData1.occludedGridY2 - perPlayerData1.occludedGridY1 + 1);
            if (perPlayerData1.occludedGrid == null || perPlayerData1.occludedGrid.length < sizex) {
               perPlayerData1.occludedGrid = new int[sizex];
            }

            Arrays.fill(perPlayerData1.occludedGrid, -32);
            this.calculateOccludingSquares(playerIndex);
            FBORenderOcclusion.getInstance().occludedGrid = perPlayerData1.occludedGrid;
            FBORenderOcclusion.getInstance().occludedGridX1 = perPlayerData1.occludedGridX1;
            FBORenderOcclusion.getInstance().occludedGridY1 = perPlayerData1.occludedGridY1;
            FBORenderOcclusion.getInstance().occludedGridX2 = perPlayerData1.occludedGridX2;
            FBORenderOcclusion.getInstance().occludedGridY2 = perPlayerData1.occludedGridY2;
            this.pzoptCountsPrecomputed = pzopt.Config.OCCLUSION_COUNT_PARALLEL && pzopt.Overrides.enabled() && this.pzoptPrecountRenderedSquares(playerIndex); // pzopt: occlusionCountParallel
         } else {
            this.pzoptCountsPrecomputed = false; // pzopt: occlusionCountParallel
         }
         if (pzopt.BakeLog.ON) pzopt.BakeLog.preAdd(pzopt.BakeLog.PRE_OCCLUSION, pzoptOccT); // pzopt: bake timing

         AbstractPerformanceProfileProbe var43 = updateLighting.profile();

         try {
            long pzoptLitT = System.nanoTime(); // pzopt: bake timing (instrumented runs)
            this.updateChunkLighting(playerIndex);
            if (pzopt.BakeLog.ON) pzopt.BakeLog.preAdd(pzopt.BakeLog.PRE_LIGHTING, pzoptLitT); // pzopt: bake timing
         } catch (Throwable var25) {
            if (var43 != null) {
               try {
                  var43.close();
               } catch (Throwable var17) {
                  var25.addSuppressed(var17);
               }
            }

            throw var25;
         }

         if (var43 != null) {
            var43.close();
         }

         this.checkBlackedOutBuildings(playerIndex);
         this.checkBlackedOutRooms(playerIndex);
         long pzoptPrepT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section bakePrep (gtw-record)
         this.pzoptBakePrePass(playerIndex); // pzopt: bakeRecordParallel, this frame's bakes predicted and handed to the workers (everything their draws read is final here; the characters' pre-pass and the tile render prelude overlap them)
         pzopt.GtAb.end(pzopt.GtAb.S_BAKE_PREP, pzoptPrepT); // pzopt
         if (pzopt.CharDraw.enabled()) {
            // pzopt: charDrawPrep. Everything the zombies' draw data reads is final now (cutaways, this frame's lighting,
            // the blacked-out passes): the visibility test and the texture-creator check run here and the draw data
            // builds on the slot-init executor while the chunk bakes and the rest of performRenderTiles run, joined in
            // renderMovingObjects.
            pzopt.CharDraw.start(IsoWorld.instance.getCell().getObjectList(), this);
         }

         pzopt.VisPolyAsync.start(playerIndex); // pzopt: visPolyAsync, the vision cone's polygon on its own thread during the tile render
         FBORenderLevels.clearCachedSquares = false;
         AbstractPerformanceProfileProbe var44 = renderTiles.performRenderTiles.profile();

         try {
            pzopt.GpuSections.begin("tiles"); // pzopt: GPU section
            long pzoptTiles = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
            this.performRenderTiles(playerIndex, this.currentTimeMillis);
            pzopt.GtAb.end(pzopt.GtAb.S_TILES, pzoptTiles); // pzopt
            pzopt.GpuSections.end("tiles"); // pzopt: GPU section
         } catch (Throwable var24) {
            if (var44 != null) {
               try {
                  var44.close();
               } catch (Throwable var16) {
                  var24.addSuppressed(var16);
               }
            }

            throw var24;
         }

         if (var44 != null) {
            var44.close();
         }

         FBORenderLevels.clearCachedSquares = !pzoptKeepPerFrameLists(); // pzopt: see pzoptKeepPerFrameLists
         this.cell.playerCutawaysDirty[playerIndex] = false;
         IsoCell.ShadowSquares.clear();
         IsoCell.MinusFloorCharacters.clear();
         IsoCell.ShadedFloor.clear();
         IsoCell.SolidFloor.clear();
         IsoCell.VegetationCorpses.clear();
         AbstractPerformanceProfileProbe var45 = renderTiles.renderDebugPhysics.profile();

         try {
            this.cell.renderDebugPhysics(playerIndex);
         } catch (Throwable var23) {
            if (var45 != null) {
               try {
                  var45.close();
               } catch (Throwable var15) {
                  var23.addSuppressed(var15);
               }
            }

            throw var23;
         }

         if (var45 != null) {
            var45.close();
         }

         FMODAmbientWalls.getInstance().render();
      }
   }

   private boolean recalculateGridStacks(IsoPlayer player, int playerIndex) {
      boolean bForceCutawayUpdate = false;
      // pzopt: the buildings-in-front / hidden-levels scan depends on the camera square and facing; with
      // GRID_STACK_INTERVAL it is skipped while both are unchanged, for at most that many frames
      int pzoptInterval = pzopt.Overrides.enabled() ? pzopt.Config.GRID_STACK_INTERVAL : 0;
      boolean pzoptSkip = false;
      if (pzoptInterval > 0 && !player.dirtyRecalcGridStack) {
         IsoGridSquare sq = IsoCamera.frameState.camCharacterSquare;
         zombie.iso.IsoDirections dir = player.getDir();
         int frame = IsoWorld.instance.getFrameNo();
         pzoptSkip = sq != null && sq == this.pzoptGridStackSquare && dir == this.pzoptGridStackDir && frame - this.pzoptGridStackFrame < pzoptInterval;
         if (!pzoptSkip) {
            this.pzoptGridStackSquare = sq;
            this.pzoptGridStackDir = dir;
            this.pzoptGridStackFrame = frame;
         }
      }
      if (!pzoptSkip) {
         FBORenderCutaways.getInstance().CalculatePointsOfInterest();
         bForceCutawayUpdate |= FBORenderCutaways.getInstance().CalculateBuildingsToCollapse();
         bForceCutawayUpdate |= FBORenderCutaways.getInstance().checkHiddenBuildingLevels();
      }
      bForceCutawayUpdate |= player.dirtyRecalcGridStack;
      this.recalculateAnyGridStacks(playerIndex);
      return bForceCutawayUpdate;
   }

   private void updateWeatherMask(int playerIndex, int currentZ) {
      if (WeatherFxMask.checkVisibleSquares(playerIndex, currentZ)) {
         WeatherFxMask.forceMaskUpdate(playerIndex);
         WeatherFxMask.initMask();
      }
   }

   private boolean runChecks(int playerIndex) {
      GameProfiler profiler = GameProfiler.getInstance();
      this.checkWaterQualityOption(playerIndex);
      this.checkWindEffectsOption(playerIndex);
      this.pzoptCheckRealTrees(playerIndex); // pzopt: realTrees
      ProfileArea var4 = profiler.profile("Newly");

      boolean result;
      try {
         result = this.checkNewlyOnScreenChunks(playerIndex);
      } catch (Throwable var12) {
         if (var4 != null) {
            try {
               var4.close();
            } catch (Throwable var9) {
               var12.addSuppressed(var9);
            }
         }

         throw var12;
      }

      if (var4 != null) {
         var4.close();
      }

      var4 = profiler.profile("Obscuring");

      try {
         this.checkObjectsObscuringPlayer(playerIndex);
         this.checkFadingInObjectsObscuringPlayer(playerIndex);
      } catch (Throwable var11) {
         if (var4 != null) {
            try {
               var4.close();
            } catch (Throwable var8) {
               var11.addSuppressed(var8);
            }
         }

         throw var11;
      }

      if (var4 != null) {
         var4.close();
      }

      var4 = profiler.profile("Chunks");

      try {
         this.checkChunksWithTrees(playerIndex);
         this.checkSeamChunks(playerIndex);
      } catch (Throwable var10) {
         if (var4 != null) {
            try {
               var4.close();
            } catch (Throwable var7) {
               var10.addSuppressed(var7);
            }
         }

         throw var10;
      }

      if (var4 != null) {
         var4.close();
      }

      this.checkMannequinRenderDirection(playerIndex);
      this.checkPuddlesQualityOption(playerIndex);
      return result;
   }

   /** pzopt: floorDecalsDry. Every texture re-bakes as DIRTY_REDRAW: the bake scheduler spreads it over frames (stock's invalidateAll marks cutaways, baked at once). */
   private void pzoptRedrawAll(int playerIndex) { // pzopt
      IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex]; // pzopt
      for (int xx = 0; xx < IsoChunkMap.chunkGridWidth; xx++) { // pzopt
         for (int yy = 0; yy < IsoChunkMap.chunkGridWidth; yy++) { // pzopt
            IsoChunk c = chunkMap.getChunk(xx, yy); // pzopt
            if (c != null && !c.lightingNeverDone[playerIndex]) { // pzopt
               c.getRenderLevels(playerIndex).invalidateAll(FBORenderChunk.DIRTY_REDRAW); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void invalidateAll(int playerIndex) {
      IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];

      for (int xx = 0; xx < IsoChunkMap.chunkGridWidth; xx++) {
         for (int yy = 0; yy < IsoChunkMap.chunkGridWidth; yy++) {
            IsoChunk c = chunkMap.getChunk(xx, yy);
            if (c != null && !c.lightingNeverDone[playerIndex]) {
               FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
               renderLevels.invalidateAll(2048L);
            }
         }
      }
   }

   private void checkObjectsObscuringPlayer(int playerIndex) {
      this.calculatePlayerRenderBounds(playerIndex);
      this.calculateObjectsObscuringPlayer(playerIndex, this.tempLocations);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      if (this.tempLocations.equals(perPlayerData1.squaresObscuringPlayer)) {
         this.locationPool.releaseAll(this.tempLocations);
         this.tempLocations.clear();
      } else {
         IsoChunkMap chunkMap = this.cell.getChunkMap(playerIndex);

         for (int i = 0; i < perPlayerData1.squaresObscuringPlayer.size(); i++) {
            Location location = perPlayerData1.squaresObscuringPlayer.get(i);
            if (!this.listContainsLocation(this.tempLocations, location)) {
               IsoGridSquare square = chunkMap.getGridSquare(location.x, location.y, location.z);
               if (square != null) {
                  square.invalidateRenderChunkLevel(8192L);
                  this.invalidateChunkLevelForRenderSquare(square);
               }
            }
         }

         this.locationPool.releaseAll(perPlayerData1.squaresObscuringPlayer);
         perPlayerData1.squaresObscuringPlayer.clear();
         PZArrayUtil.addAll(perPlayerData1.squaresObscuringPlayer, this.tempLocations);

         for (int i = 0; i < perPlayerData1.squaresObscuringPlayer.size(); i++) {
            Location location = perPlayerData1.squaresObscuringPlayer.get(i);
            IsoGridSquare square = chunkMap.getGridSquare(location.x, location.y, location.z);
            if (square != null) {
               square.invalidateRenderChunkLevel(8192L);
               this.invalidateChunkLevelForRenderSquare(square);
            }
         }

         this.tempLocations.clear();
      }
   }

   private void calculatePlayerRenderBounds(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      float playerX = IsoCamera.frameState.camCharacterX;
      float playerY = IsoCamera.frameState.camCharacterY;
      float playerZ = IsoCamera.frameState.camCharacterZ;
      perPlayerData1.playerBoundsX = IsoUtils.XToScreen(playerX, playerY, playerZ, 0);
      perPlayerData1.playerBoundsY = IsoUtils.YToScreen(playerX, playerY, playerZ, 0);
      perPlayerData1.playerBoundsX -= 64.0F;
      perPlayerData1.playerBoundsY -= 224.0F;
      perPlayerData1.playerBoundsW = 128.0F;
      perPlayerData1.playerBoundsH = 256.0F;
   }

   private boolean isPotentiallyObscuringObject(IsoObject object) {
      if (object == null) {
         return false;
      }

      if (object instanceof IsoWorldInventoryObject) {
         return false;
      }

      IsoSprite sprite = object.getSprite();
      if (sprite == null) {
         return false;
      }

      IsoGameCharacter chr = IsoCamera.frameState.camCharacter;
      if (chr != null && chr.isSittingOnFurniture() && chr.isSitOnFurnitureObject(object)) {
         return false;
      }

      if (chr != null && chr.isOnBed() && object == chr.getBed()) {
         return false;
      }

      if (sprite.getProperties().has(IsoFlagType.water)) {
         return false;
      }

      if (!sprite.getProperties().has(IsoFlagType.attachedSurface) || !object.square.has(IsoFlagType.solid) && !object.square.has(IsoFlagType.solidtrans)) {
         if (sprite.getProperties().has(IsoFlagType.attachedE)
            || sprite.getProperties().has(IsoFlagType.attachedS)
            || sprite.getProperties().has(IsoFlagType.attachedCeiling)) {
            return true;
         } else if (object.getContainerCount() > 0) {
            return true;
         } else if (object.isStairsNorth()) {
            return IsoCamera.frameState.camCharacterSquare != null && IsoCamera.frameState.camCharacterSquare.HasStairs()
               ? false
               : object.getX() > PZMath.fastfloor(IsoCamera.frameState.camCharacterX);
         } else if (!object.isStairsWest()) {
            return sprite.solid || sprite.solidTrans;
         } else {
            return IsoCamera.frameState.camCharacterSquare != null && IsoCamera.frameState.camCharacterSquare.HasStairs()
               ? false
               : object.getY() > PZMath.fastfloor(IsoCamera.frameState.camCharacterY);
         }
      } else {
         return true;
      }
   }

   private void calculateObjectsObscuringPlayer(int playerIndex, ArrayList<Location> locations) {
      this.locationPool.releaseAll(locations);
      locations.clear();
      IsoPlayer player = IsoPlayer.players[playerIndex];
      if (player != null && player.getCurrentSquare() != null) {
         IsoChunkMap chunkMap = this.cell.getChunkMap(playerIndex);
         int sqx = player.getCurrentSquare().getX();
         int sqy = player.getCurrentSquare().getY();
         int sqz = player.getCurrentSquare().getZ();
         int sqLeftX = sqx - 1;
         int sqLeftY = sqy;
         int sqRightX = sqx;
         int sqRightY = sqy - 1;
         this.testSquareObscuringPlayer(playerIndex, sqx, sqy, sqz, locations);

         for (int i = 1; i <= 3; i++) {
            this.testSquareObscuringPlayer(playerIndex, sqx + i, sqy + i, sqz, locations);
            this.testSquareObscuringPlayer(playerIndex, sqLeftX + i, sqLeftY + i, sqz, locations);
            this.testSquareObscuringPlayer(playerIndex, sqRightX + i, sqRightY + i, sqz, locations);
            this.testSquareObscuringPlayer(playerIndex, sqx - 1 + i, sqy + 1 + i, sqz, locations);
            this.testSquareObscuringPlayer(playerIndex, sqx + 1 + i, sqy - 1 + i, sqz, locations);
         }

         for (int i = 0; i < locations.size(); i++) {
            Location location = locations.get(i);
            IsoGridSquare square = chunkMap.getGridSquare(location.x, location.y, location.z);
            if (square != null) {
               for (int j = 0; j < square.getObjects().size(); j++) {
                  IsoObject object = square.getObjects().get(j);
                  if (this.isPotentiallyObscuringObject(object)) {
                     this.addObscuringStairObjects(locations, square, object);
                     IsoSprite sprite = object.getSprite();
                     if (sprite.getSpriteGrid() != null) {
                        IsoSpriteGrid spriteGrid = sprite.getSpriteGrid();
                        int spriteGridPosX = spriteGrid.getSpriteGridPosX(sprite);
                        int spriteGridPosY = spriteGrid.getSpriteGridPosY(sprite);
                        int spriteGridPosZ = spriteGrid.getSpriteGridPosZ(sprite);

                        for (int spriteGridZ = 0; spriteGridZ < spriteGrid.getLevels(); spriteGridZ++) {
                           for (int spriteGridY = 0; spriteGridY < spriteGrid.getHeight(); spriteGridY++) {
                              for (int spriteGridX = 0; spriteGridX < spriteGrid.getWidth(); spriteGridX++) {
                                 if (spriteGrid.getSprite(spriteGridX, spriteGridY) != null) {
                                    int squareX = square.x - spriteGridPosX + spriteGridX;
                                    int squareY = square.y - spriteGridPosY + spriteGridY;
                                    int squareZ = square.z - spriteGridPosZ + spriteGridZ;
                                    if (chunkMap.getGridSquare(squareX, squareY, squareZ) != null
                                       && !this.listContainsLocation(locations, squareX, squareY, squareZ)) {
                                       Location location1 = (Location)this.locationPool.alloc();
                                       location1.set(squareX, squareY, squareZ);
                                       locations.add(location1);
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

         for (int i = 0; i < perPlayerData1.squaresObscuringPlayer.size(); i++) {
            Location location = perPlayerData1.squaresObscuringPlayer.get(i);
            if (!this.listContainsLocation(locations, location) && !this.listContainsLocation(perPlayerData1.fadingInSquares, location)) {
               IsoGridSquare square = chunkMap.getGridSquare(location.x, location.y, location.z);
               if (this.squareHasFadingInObjects(playerIndex, square)) {
                  Location location1 = (Location)this.locationPool.alloc();
                  location1.set(square.x, square.y, square.z);
                  perPlayerData1.fadingInSquares.add(location1);
               }
            }
         }
      }
   }

   private void addObscuringStairObjects(ArrayList<Location> locations, IsoGridSquare square, IsoObject object) {
      if (object.isStairsNorth()) {
         int dy1 = 0;
         int dy2 = 0;
         if (object.getType() == IsoObjectType.stairsTN) {
            dy2 = 2;
         }

         if (object.getType() == IsoObjectType.stairsMN) {
            dy1 = -1;
            dy2 = 1;
         }

         if (object.getType() == IsoObjectType.stairsBN) {
            dy1 = -2;
            dy2 = 0;
         }

         if (dy1 < dy2) {
            for (int dy = dy1; dy <= dy2; dy++) {
               IsoGridSquare square1 = IsoWorld.instance.currentCell.getGridSquare(square.x, square.y + dy, square.z);
               if (square1 != null && !this.listContainsLocation(locations, square.x, square.y + dy, square.z)) {
                  Location location1 = (Location)this.locationPool.alloc();
                  location1.set(square.x, square.y + dy, square.z);
                  locations.add(location1);
               }
            }
         }
      }

      if (object.isStairsWest()) {
         int dx1 = 0;
         int dx2 = 0;
         if (object.getType() == IsoObjectType.stairsTW) {
            dx2 = 2;
         }

         if (object.getType() == IsoObjectType.stairsMW) {
            dx1 = -1;
            dx2 = 1;
         }

         if (object.getType() == IsoObjectType.stairsBW) {
            dx1 = -2;
            dx2 = 0;
         }

         if (dx1 < dx2) {
            for (int dx = dx1; dx <= dx2; dx++) {
               IsoGridSquare square1 = IsoWorld.instance.currentCell.getGridSquare(square.x + dx, square.y, square.z);
               if (square1 != null && !this.listContainsLocation(locations, square.x + dx, square.y, square.z)) {
                  Location location1 = (Location)this.locationPool.alloc();
                  location1.set(square.x + dx, square.y, square.z);
                  locations.add(location1);
               }
            }
         }
      }
   }

   private void checkFadingInObjectsObscuringPlayer(int playerIndex) {
      IsoChunkMap chunkMap = this.cell.getChunkMap(playerIndex);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.fadingInSquares.size(); i++) {
         Location location = perPlayerData1.fadingInSquares.get(i);
         IsoGridSquare square = chunkMap.getGridSquare(location.x, location.y, location.z);
         if (square != null && !this.squareHasFadingInObjects(playerIndex, square)) {
            square.invalidateRenderChunkLevel(8192L);
            this.invalidateChunkLevelForRenderSquare(square);
            perPlayerData1.fadingInSquares.remove(i--);
            this.locationPool.release(location);
         }
      }
   }

   private boolean squareHasFadingInObjects(int playerIndex, IsoGridSquare square) {
      if (square == null) {
         return false;
      }

      for (int i = 0; i < square.getObjects().size(); i++) {
         IsoObject object = square.getObjects().get(i);
         if (this.isPotentiallyObscuringObject(object) && object.getAlpha(playerIndex) < 1.0F) {
            return true;
         }
      }

      return false;
   }

   private void invalidateChunkLevelForRenderSquare(IsoGridSquare square) {
      if (!square.getWorldObjects().isEmpty()) {
         int chunksPerWidth = 8;
         if (PZMath.coordmodulo(square.x, 8) == 0 && PZMath.coordmodulo(square.y, 8) == 7) {
            IsoGridSquare renderSquare = square.getAdjacentSquare(IsoDirections.S);
            if (renderSquare != null) {
               renderSquare.invalidateRenderChunkLevel(8192L);
            }
         }

         if (PZMath.coordmodulo(square.x, 8) == 7 && PZMath.coordmodulo(square.y, 8) == 0) {
            IsoGridSquare renderSquare = square.getAdjacentSquare(IsoDirections.E);
            if (renderSquare != null) {
               renderSquare.invalidateRenderChunkLevel(8192L);
            }
         }
      }
   }

   private boolean listContainsLocation(ArrayList<Location> locations, Location location) {
      return this.listContainsLocation(locations, location.x, location.y, location.z);
   }

   private boolean listContainsLocation(ArrayList<Location> locations, int x, int y, int z) {
      for (int i = 0; i < locations.size(); i++) {
         if (locations.get(i).equals(x, y, z)) {
            return true;
         }
      }

      return false;
   }

   private void testSquareObscuringPlayer(int playerIndex, int x, int y, int z, ArrayList<Location> locations) {
      IsoChunkMap chunkMap = this.cell.getChunkMap(playerIndex);
      IsoGridSquare square = chunkMap.getGridSquare(x, y, z);
      if (this.isSquareObscuringPlayer(playerIndex, square)) {
         if (this.listContainsLocation(locations, square.x, square.y, square.z)) {
            return;
         }

         Location location = (Location)this.locationPool.alloc();
         location.set(square.x, square.y, square.z);
         locations.add(location);
      }
   }

   private boolean isSquareObscuringPlayer(int playerIndex, IsoGridSquare square) {
      if (square == null) {
         return false;
      }

      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < square.getObjects().size(); i++) {
         IsoObject object = square.getObjects().get(i);
         if (this.isPotentiallyObscuringObject(object)) {
            Texture texture = object.sprite.getTextureForCurrentFrame(object.getForwardIsoDirection(), object);
            if (texture != null && perPlayerData1.isObjectObscuringPlayer(square, texture, object.offsetX, object.offsetY + object.getRenderYOffset() * 2.0F)) {
               return true;
            }
         }
      }

      return false;
   }

   private void pzoptBr12_checkChunksWithTrees(int playerIndex) { // pzopt: B12, AllocAb.streams() once a call (its phase changes between frames)
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
      long pzoptNowMs = this.pzoptTreeLingerUntil.isEmpty() ? 0L : System.currentTimeMillis(); // pzopt: treeRebakeLazy

      boolean pzoptBr12Streams = pzopt.AllocAb.streams(); // pzopt: B12
      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) { // pzopt
         IsoChunk c = perPlayerData1.onScreenChunks.get(i); // pzopt
         if (0 >= c.minLevel && 0 <= c.maxLevel) { // pzopt
            FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt
            if (renderLevels.isOnScreen(0)) { // pzopt
               if (pzoptNowMs != 0L) { // pzopt: treeRebakeLazy, trees back from the cutaway re-bake in once their linger ran out
                  Long pzoptUntil = this.pzoptTreeLingerUntil.get(renderLevels); // pzopt
                  if (pzoptUntil != null && pzoptNowMs >= pzoptUntil) { // pzopt
                     this.pzoptTreeLingerUntil.remove(renderLevels); // pzopt
                     pzoptTreeLingerRebakes++; // pzopt
                     renderLevels.invalidateLevel(0, 4096L); // pzopt
                  } // pzopt
               } // pzopt
               boolean bInStencilRect = pzoptBr12Streams ? pzoptInStencilRect(renderLevels, 0, this.cell) : renderLevels.calculateInStencilRect(0, this.cell); // pzopt: allocStreams (mc-alloc) -- the same test without an ArrayList iterator per chunk per frame
               if (!bInStencilRect && renderLevels.inStencilRect) { // pzopt
                  pzoptStencilRectLeaves++; // pzopt: bake counters
                  renderLevels.inStencilRect = false; // pzopt
                  renderLevels.invalidateLevel(0, 4096L); // pzopt
               } else { // pzopt
                  renderLevels.inStencilRect = bInStencilRect; // pzopt
                  if (this.checkTreeTranslucency(playerIndex, renderLevels)) { // pzopt
                     pzoptTreeLevelInvalidations++; // pzopt: bake counters
                     renderLevels.invalidateLevel(0, 4096L); // pzopt
                  } // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void checkChunksWithTrees(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      long pzoptNowMs = this.pzoptTreeLingerUntil.isEmpty() ? 0L : System.currentTimeMillis(); // pzopt: treeRebakeLazy

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         if (0 >= c.minLevel && 0 <= c.maxLevel) {
            FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
            if (renderLevels.isOnScreen(0)) {
               if (pzoptNowMs != 0L) { // pzopt: treeRebakeLazy, trees back from the cutaway re-bake in once their linger ran out
                  Long pzoptUntil = this.pzoptTreeLingerUntil.get(renderLevels); // pzopt
                  if (pzoptUntil != null && pzoptNowMs >= pzoptUntil) { // pzopt
                     this.pzoptTreeLingerUntil.remove(renderLevels); // pzopt
                     pzoptTreeLingerRebakes++; // pzopt
                     renderLevels.invalidateLevel(0, 4096L); // pzopt
                  } // pzopt
               } // pzopt
               boolean bInStencilRect = pzopt.AllocAb.streams() ? pzoptInStencilRect(renderLevels, 0, this.cell) : renderLevels.calculateInStencilRect(0, this.cell); // pzopt: allocStreams (mc-alloc) -- the same test without an ArrayList iterator per chunk per frame
               if (!bInStencilRect && renderLevels.inStencilRect) {
                  pzoptStencilRectLeaves++; // pzopt: bake counters
                  renderLevels.inStencilRect = false;
                  renderLevels.invalidateLevel(0, 4096L);
               } else {
                  renderLevels.inStencilRect = bInStencilRect;
                  if (this.checkTreeTranslucency(playerIndex, renderLevels)) {
                     pzoptTreeLevelInvalidations++; // pzopt: bake counters
                     renderLevels.invalidateLevel(0, 4096L);
                  }
               }
            }
         }
      }
   }

   private void checkSeamChunks(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
         if (renderLevels.adjacentChunkLoadedCounter != c.adjacentChunkLoadedCounter) {
            renderLevels.adjacentChunkLoadedCounter = c.adjacentChunkLoadedCounter;
            int pzoptDirs = c.pzoptSeamDirs; // pzopt: seamDirections
            c.pzoptSeamDirs = 0; // pzopt
            if (pzopt.SeamSpread.ON && pzopt.SeamSpread.defer(c, playerIndex, renderLevels, Core.getInstance().getZoom(playerIndex), IsoWorld.instance.getFrameNo())) { // pzopt: seamSpread, queued
               continue; // pzopt
            } // pzopt
            if (pzopt.BakeScheduler.ON && pzopt.Config.SEAM_DIRECTIONS && pzoptDirs == 2) { // pzopt: seamDirections, no seam of this chunk reads the new neighbour
               renderLevels.invalidateAll(pzopt.BakeScheduler.DIRTY_SEAM_LOW); // pzopt: re-baked at the scheduler's lowest priority
               continue; // pzopt
            } // pzopt
            renderLevels.invalidateAll(1024L);
         }
      }
      if (pzopt.SeamSpread.ON) { // pzopt: seamSpread, release the oldest queued seam re-bakes within this frame's allowance
         pzopt.SeamSpread.release(playerIndex, IsoWorld.instance.getFrameNo(), this.pzoptBakesThisFrame); // pzopt: pzoptBakesThisFrame still holds last frame's count here
      } // pzopt
   }

   /**
    * pzopt: treeRebakeLazy. While driving 42.21 makes every tree in the cutaway around the player see-through; each one
    * leaving the bake re-bakes its chunk texture and every neighbour holding a copy of it (tree pass), and stock re-dirtied
    * them again when the fade started, when the cutaway let go mid-fade and when the fade ended. Only leaving the bake
    * re-bakes at once now; a tree whose fade ended stays per frame (drawn as the stock game draws every tree) until its
    * level re-bakes for another reason or treeRebakeLingerMs passes, so the trees of one chunk come back in one bake and
    * a chunk the car left behind usually never re-bakes for them. Counters: treeRebakesSkipped / treeLingers /
    * treeLingerRebakes in the bake counters.
    */
   private final java.util.IdentityHashMap<FBORenderLevels, Long> pzoptTreeLingerUntil = new java.util.IdentityHashMap<>();
   private static long pzoptTreeRebakesSkipped, pzoptTreeLingers, pzoptTreeLingerRebakes;

   private void pzoptTreeLinger(FBORenderLevels renderLevels, IsoTree tree, int playerIndex) {
      pzoptTreeLingers++;
      if (this.pzoptTreeLingerUntil.size() > 2048) { // bounded: chunks left behind keep their entry until seen again; flush them all
         for (FBORenderLevels levels : this.pzoptTreeLingerUntil.keySet()) {
            levels.invalidateLevel(0, 4096L);
         }
         this.pzoptTreeLingerUntil.clear();
      }
      Long until = System.currentTimeMillis() + pzopt.Config.TREE_REBAKE_LINGER_MS;
      this.pzoptTreeLingerUntil.putIfAbsent(renderLevels, until);
      IsoGridSquare renderSquare = tree.getRenderSquare();
      if (renderSquare != null && renderSquare != tree.getSquare() && renderSquare.chunk != null) {
         this.pzoptTreeLingerUntil.putIfAbsent(renderSquare.chunk.getRenderLevels(playerIndex), until);
      }
   }

   /** pzopt: a generous screen box of the tree's sprites (offscreen pixels) against the cutaway's marked boxes, grown by margin. */
   static boolean pzoptTreeTouchesMask(IsoTree tree, int[] boxes, int margin) {
      IsoGridSquare square = tree.square;
      float sx = square.cachedScreenX - IsoCamera.frameState.offX;
      float sy = square.cachedScreenY - IsoCamera.frameState.offY;
      int w = 128 * Core.tileScale / 2, h = 256 * Core.tileScale / 2;
      zombie.core.textures.Texture t = tree.sprite == null ? null : tree.sprite.getTextureForCurrentFrame(tree.getDir(), tree);
      if (t != null) {
         w = Math.max(w, t.getWidthOrig());
         h = Math.max(h, t.getHeightOrig());
      }
      if (tree.attachedAnimSprite != null && !tree.attachedAnimSprite.isEmpty()) {
         zombie.core.textures.Texture t2 = tree.attachedAnimSprite.get(0).parentSprite.getTextureForCurrentFrame(tree.getDir(), tree);
         if (t2 != null) {
            w = Math.max(w, t2.getWidthOrig());
            h = Math.max(h, t2.getHeightOrig());
         }
      }
      float x1 = sx - w / 2.0F - 64 * Core.tileScale - margin, x2 = sx + w / 2.0F + 64 * Core.tileScale + margin;
      float y1 = sy - h - margin, y2 = sy + 96 * Core.tileScale + margin;
      for (int i = 0; i < boxes.length; i += 4) {
         if (x2 > boxes[i] && x1 < boxes[i + 2] && y2 > boxes[i + 1] && y1 < boxes[i + 3]) {
            return true;
         }
      }
      return false;
   }

   /**
    * pzopt: treeCutawayReach. 42.21 makes a tree see-through when its base square lies in the cutaway's stencil
    * rectangle (2048 px square around the player), and while driving every such tree; but the stencil only marks the
    * mask texture's texels above alpha 0.1, an ellipse over 21 % of that square (pzopt.CutawayMask). A see-through tree
    * whose sprite stays clear of the ellipse draws only its outside pass, i.e. exactly as an opaque tree, so it stays
    * in the bake: no re-bake of its chunk and neighbours, no per-frame draw at world resolution. A tree leaves the bake
    * when its sprite box comes within treeCutawayReachPx of the ellipse (a few frames of driving ahead of the bake);
    * kept in the bake, its fade is stepped here exactly as IsoTree.render steps it, so it has the stock fade when it
    * reaches the ellipse. Per-tree memory: pzoptTreesOut (needs per frame at its last check or bake).
    */
   private final java.util.Set<IsoTree> pzoptTreesOut = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
   private int[] pzoptReachBoxesCached;
   private int pzoptReachBoxesFrame = -1;
   private static long pzoptTreeReachLeaves, pzoptTreeReachTicks;

   /** pzopt: devReachCheck, would treeCutawayReach keep the tree drawn at x, y, z in the bake (game thread, IsoTree.render's addTree)? */
   boolean pzoptReachWouldBake(float x, float y, float z) {
      IsoGridSquare square = this.cell.getGridSquare(PZMath.fastfloor(x), PZMath.fastfloor(y), PZMath.fastfloor(z));
      IsoTree tree = square == null ? null : square.getTree();
      if (tree == null) {
         return false;
      }
      int playerIndex = IsoCamera.frameState.playerIndex;
      boolean aiming = IsoPlayer.getPlayer(playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(playerIndex).getVehicle() != null;
      return !this.pzoptTreeNeedsPerFrame(tree, aiming);
   }

   /** pzopt: devStencilProbe, queue a stencil read at the cutaway's centre (game thread). */
   void pzoptStencilProbe(String point) {
      java.util.List<IsoCell.StencilArea> areas = this.cell.getStencilAreas();
      if (areas.isEmpty()) {
         return;
      }
      IsoCell.StencilArea a = areas.get(0);
      pzopt.StencilProbe.queue(point, (a.stencilX1() + a.stencilX2()) / 2, (a.stencilY1() + a.stencilY2()) / 2, IsoCamera.getOffscreenHeight(IsoCamera.frameState.playerIndex));
   }

   private boolean pzoptReachOn() {
      return !pzopt.Config.DEV_REACH_CHECK && pzopt.Config.TREE_CUTAWAY_REACH && pzopt.Config.TREE_REBAKE_LAZY && pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled()
         && !Core.getInstance().getOptionDoWindSpriteEffects();
   }

   private int[] pzoptReachBoxes() {
      int frame = IsoWorld.instance.getFrameNo();
      if (frame != this.pzoptReachBoxesFrame) {
         this.pzoptReachBoxesFrame = frame;
         this.pzoptReachBoxesCached = pzopt.CutawayMask.frameBoxes();
      }
      return this.pzoptReachBoxesCached;
   }

   private boolean pzoptTreeNeedsPerFrame(IsoTree tree, boolean aiming) {
      if (this.pzoptXxlCutaway(tree)) {
         return true;
      }
      if (!(tree.fadeAlpha < 1.0F) && !this.pzoptTreeRule(tree, aiming)) {
         return false;
      }
      int[] boxes = this.pzoptReachBoxes();
      return boxes == null || pzoptTreeTouchesMask(tree, boxes, pzopt.Config.TREE_CUTAWAY_REACH_PX * Core.tileScale / 2);
   }

   private boolean pzoptTreeNeedsPerFrameAtBake(IsoTree tree) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      boolean aiming = IsoPlayer.getPlayer(playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(playerIndex).getVehicle() != null;
      boolean need = this.pzoptTreeNeedsPerFrame(tree, aiming);
      if (need) {
         this.pzoptTreesOut.add(tree);
      } else {
         this.pzoptTreesOut.remove(tree);
      }
      return need;
   }

   /** IsoTree.render's fade step (fboRenderChunk branch) for a tree drawn from the bake, which IsoTree.render never sees. */
   private void pzoptTickBakedTree(IsoTree tree, int playerIndex) {
      ObjectRenderLayer layer = tree.getRenderInfo(playerIndex).layer;
      if (layer != ObjectRenderLayer.MinusFloor && layer != ObjectRenderLayer.MinusFloorSE) {
         return; // drawn per frame: IsoTree.render steps it
      }
      float maxAlpha = tree.getTargetAlpha(playerIndex);
      if (!tree.renderFlag && !(tree.fadeAlpha < maxAlpha)) {
         return; // IsoTree.render's bUseStencil is false: no step
      }
      pzoptTreeReachTicks++;
      float alphaStep = 0.045F * GameTime.getInstance().getThirtyFPSMultiplier();
      float minAlpha = DebugOptions.instance.terrain.renderTiles.forceFullAlpha.getValue() ? 1.0F : 0.05F;
      if (tree.renderFlag && tree.fadeAlpha > minAlpha) {
         tree.fadeAlpha -= alphaStep;
         if (tree.fadeAlpha < minAlpha) {
            tree.fadeAlpha = minAlpha;
         }
      }
      if (!tree.renderFlag && tree.fadeAlpha < maxAlpha) {
         tree.fadeAlpha += alphaStep;
         if (tree.fadeAlpha > maxAlpha) {
            tree.fadeAlpha = maxAlpha;
         }
      }
   }

   /** A dirty level's baked trees: their see-through flag as the per-frame path would set it, then the fade step. */
   private void pzoptReachDirtyTick(int playerIndex, FBORenderLevels renderLevels) {
      boolean aiming = IsoPlayer.getPlayer(playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(playerIndex).getVehicle() != null;
      ArrayList<IsoGridSquare> squares = renderLevels.treeSquares;
      for (int i = 0; i < squares.size(); i++) {
         IsoGridSquare square = squares.get(i);
         IsoTree tree = square.chunk == null ? null : square.getTree();
         if (tree == null || this.isTreeRenderedEveryFrame(tree)) {
            continue;
         }
         ObjectRenderLayer layer = tree.getRenderInfo(playerIndex).layer;
         if (layer == ObjectRenderLayer.MinusFloor || layer == ObjectRenderLayer.MinusFloorSE) {
            tree.renderFlag = this.pzoptIsTranslucentTree(tree, aiming);
            this.pzoptTickBakedTree(tree, playerIndex);
         }
      }
   }

   /**
    * pzopt: loops=L10. A level whose trees all stood baked, opaque and out of the cutaway at their last check, and which no
    * cutaway rule can reach now (the whole chunk north or west of the player, or clear of the cutaway's rectangle), has
    * nothing for the check below to do: no tree is looked at. A bake of the level starts over. One player only (the trees' fades are shared).
    */
   private boolean pzoptTreesSleep(FBORenderLevels renderLevels, boolean aiming) { // pzopt: loops=L10
      IsoChunk c = renderLevels.getChunk(); // pzopt: loops=L10
      if (aiming || IsoPlayer.numPlayers != 1 || !pzopt.Config.TREES_IN_CHUNK_TEXTURE || !pzopt.Overrides.enabled() || this.pzoptTreesPerFrameNow || pzoptTreeRuleNear(c)) { // pzopt: loops=L10
         return false; // pzopt: loops=L10
      } // pzopt: loops=L10
      if (c.pzoptTreesQuiet == 0) { // pzopt: loops=L10
         if ((IsoCamera.frameState.frameCount + c.wx * 3 + c.wy & 7) != 0) { // asked again every eighth frame until they rest // pzopt: loops=L10
            return false; // pzopt: loops=L10
         } // pzopt: loops=L10
         c.pzoptTreesQuiet = this.pzoptTreesAtRest(renderLevels.treeSquares); // pzopt: loops=L10
      } // pzopt: loops=L10
      if (c.pzoptTreesQuiet == 0 || (c.pzoptTreesQuiet & 2) != 0 && pzoptXxlNear(c)) { // pzopt: loops=L10
         return false; // pzopt: loops=L10
      } // pzopt: loops=L10
      if (pzopt.LoopCheck.ON) { // pzopt: loops=L10
         boolean same = this.pzoptTreesAtRest(renderLevels.treeSquares) != 0; // pzopt: loops=L10
         for (int i = 0; i < renderLevels.treeSquares.size(); i++) { // pzopt: loops=L10
            IsoGridSquare square = renderLevels.treeSquares.get(i); // pzopt: loops=L10
            IsoTree tree = square.chunk == null ? null : square.getTree(); // pzopt: loops=L10
            same &= tree == null || !this.pzoptIsTranslucentTree(tree, aiming); // pzopt: loops=L10
         } // pzopt: loops=L10
         pzopt.LoopCheck.count(pzopt.LoopAb.I_L10, same); // pzopt: loops=L10
      } // pzopt: loops=L10
      return true; // pzopt: loops=L10
   } // pzopt: loops=L10

   /** pzopt: loops=L10, 0: some tree fades, waits for its texture or is drawn per frame; 1: all rest; 3: and one is an XXL tree. */
   private int pzoptTreesAtRest(ArrayList<IsoGridSquare> squares) { // pzopt: loops=L10
      int quiet = 1; // pzopt: loops=L10
      for (int i = 0; i < squares.size(); i++) { // pzopt: loops=L10
         IsoGridSquare square = squares.get(i); // pzopt: loops=L10
         IsoTree tree = square.chunk == null ? null : square.getTree(); // pzopt: loops=L10
         if (tree == null) { // pzopt: loops=L10
            continue; // pzopt: loops=L10
         } // pzopt: loops=L10
         if (tree.renderFlag || tree.wasFaded || tree.fadeAlpha < 1.0F || !pzoptTreeTextureReady(tree) || this.pzoptTreesOut.contains(tree) || this.pzoptTreesAwaitingTexture.contains(tree)) { // pzopt: loops=L10
            return 0; // pzopt: loops=L10
         } // pzopt: loops=L10
         if (tree.sprite != null && tree.sprite.name != null && tree.sprite.name.contains("XL")) { // pzopt: loops=L10
            quiet = 3; // pzopt: loops=L10
         } // pzopt: loops=L10
      } // pzopt: loops=L10
      return quiet; // pzopt: loops=L10
   } // pzopt: loops=L10

   /** pzopt: loops=L10, pzoptTreeRule can hold for some square of the chunk's ground level. */
   private static boolean pzoptTreeRuleNear(IsoChunk c) { // pzopt: loops=L10
      int x = c.wx * 8, y = c.wy * 8; // pzopt: loops=L10
      if (IsoCamera.frameState.camCharacterSquare == null || x + 7 < PZMath.fastfloor(IsoCamera.frameState.camCharacterX) || y + 7 < PZMath.fastfloor(IsoCamera.frameState.camCharacterY)) { // pzopt: loops=L10
         return false; // pzopt: loops=L10
      } // pzopt: loops=L10
      float x0 = IsoUtils.XToScreen(x, y + 7, 0, 0) - IsoCamera.frameState.offX - 66.0F; // the rule's margins and two pixels // pzopt: loops=L10
      float x1 = IsoUtils.XToScreen(x + 7, y, 0, 0) - IsoCamera.frameState.offX + 66.0F; // pzopt: loops=L10
      float y0 = IsoUtils.YToScreen(x, y, 0, 0) - IsoCamera.frameState.offY - 194.0F; // pzopt: loops=L10
      float y1 = IsoUtils.YToScreen(x + 7, y + 7, 0, 0) - IsoCamera.frameState.offY + 66.0F; // pzopt: loops=L10
      List<IsoCell.StencilArea> areas = IsoWorld.instance.currentCell.getStencilAreas(); // pzopt: loops=L10
      for (int i = 0; i < areas.size(); i++) { // pzopt: loops=L10
         IsoCell.StencilArea a = areas.get(i); // pzopt: loops=L10
         if (x1 > a.stencilX1() && x0 < a.stencilX2() && y1 > a.stencilY1() && y0 < a.stencilY2()) { // pzopt: loops=L10
            return true; // pzopt: loops=L10
         } // pzopt: loops=L10
      } // pzopt: loops=L10
      return false; // pzopt: loops=L10
   } // pzopt: loops=L10

   /** pzopt: loops=L10, XxlTreeFade can hold for some square of the chunk: in a room, or within 12 squares of the player. */
   private static boolean pzoptXxlNear(IsoChunk c) { // pzopt: loops=L10
      IsoPlayer player = IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex); // pzopt: loops=L10
      if (player == null || player.isInARoom()) { // pzopt: loops=L10
         return true; // pzopt: loops=L10
      } // pzopt: loops=L10
      float dx = Math.max(Math.max(c.wx * 8 - IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterX - (c.wx * 8 + 7)), 0.0F); // pzopt: loops=L10
      float dy = Math.max(Math.max(c.wy * 8 - IsoCamera.frameState.camCharacterY, IsoCamera.frameState.camCharacterY - (c.wy * 8 + 7)), 0.0F); // pzopt: loops=L10
      return dx * dx + dy * dy <= 13.0F * 13.0F; // pzopt: loops=L10
   } // pzopt: loops=L10

   private boolean checkTreeTranslucency(int playerIndex, FBORenderLevels renderLevels) {
      if (Core.getInstance().getOptionDoWindSpriteEffects()) {
         return false;
      }

      float zoom = Core.getInstance().getZoom(playerIndex);
      boolean pzoptReach = this.pzoptReachOn(); // pzopt: treeCutawayReach
      if (pzoptReach && renderLevels.isDirty(0, zoom)) { // pzopt: the bake pending decides; the baked trees keep fading as IsoTree.render would fade them
         this.pzoptReachDirtyTick(playerIndex, renderLevels); // pzopt
      } // pzopt
      if (renderLevels.isDirty(0, zoom)) {
         return false;
      }

      ArrayList<IsoGridSquare> squares = renderLevels.treeSquares;
      boolean bChanged = false;
      boolean pzoptAiming = IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex).getVehicle() != null; // pzopt: hoisted out of the tree loop (42.21: in a vehicle counts as aiming)
      boolean pzoptLazy = pzopt.Config.TREE_REBAKE_LAZY && pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled(); // pzopt: treeRebakeLazy
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_L10) && this.pzoptTreesSleep(renderLevels, pzoptAiming)) { // pzopt: loops=L10
         return false; // pzopt: loops=L10
      } // pzopt: loops=L10
      if (pzopt.LoopAb.L10) renderLevels.getChunk().pzoptTreesQuiet = 0; // pzopt: loops=L10, the check below can wake a tree

      for (int i = 0; i < squares.size(); i++) {
         IsoGridSquare square = squares.get(i);
         if (square.chunk != null) {
            IsoTree tree = square.getTree();
            if (tree != null && pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled()) {
               if (!pzoptTreeTextureReady(tree)) {
                  if (this.pzoptTreesAwaitingTexture.add(tree)) {
                     pzoptTreesWaited++;
                  }
               } else if (!this.pzoptTreesAwaitingTexture.isEmpty() && this.pzoptTreesAwaitingTexture.remove(tree)) { // pzopt: the set is empty almost always; skip the hash per tree
                  pzoptTreesArrived++;
                  bChanged = true;
                  square.invalidateRenderChunkLevel(4096L);
                  IsoGridSquare renderSquare = tree.getRenderSquare();
                  if (renderSquare != null && renderSquare != square) {
                     renderSquare.invalidateRenderChunkLevel(4096L);
                  }
                  this.pzoptInvalidateTreeCopies(tree, playerIndex); // pzopt: issue #5
               }
            }
            if (tree != null && !this.isTreeRenderedEveryFrame(tree)) {
               boolean bChanged2 = false;
               boolean pzoptWasFlag = tree.renderFlag; // pzopt: treeRebakeLazy
               boolean pzoptWasFaded = tree.wasFaded; // pzopt
               boolean pzoptWasOut = pzoptWasFlag || pzoptWasFaded; // pzopt: drawn per frame (out of the bake) before this check
               if (tree.fadeAlpha < 1.0F != tree.wasFaded) {
                  tree.wasFaded = tree.fadeAlpha < 1.0F;
                  bChanged = bChanged || !pzoptLazy; // pzopt: treeRebakeLazy decides below
                  bChanged2 = true;
               }

               if (this.pzoptIsTranslucentTree(tree, pzoptAiming) != tree.renderFlag) { // pzopt: aim key read once per chunk, not per tree
                  tree.renderFlag = !tree.renderFlag;
                  if (tree.renderFlag) pzoptTreeFlipsOn++; else pzoptTreeFlipsOff++; // pzopt: bake counters
                  bChanged = bChanged || !pzoptLazy; // pzopt: treeRebakeLazy decides below
                  bChanged2 = true;
               }

               if (pzoptReach) { // pzopt: treeCutawayReach, only a tree whose sprite reaches the marked cutaway leaves the bake
                  this.pzoptTickBakedTree(tree, playerIndex); // pzopt: kept in the bake, it fades as IsoTree.render would fade it
                  boolean pzoptNeed = this.pzoptTreeNeedsPerFrame(tree, pzoptAiming); // pzopt
                  if (pzoptNeed == this.pzoptTreesOut.contains(tree)) { // pzopt: the bake would hold the same
                     if (bChanged2) pzoptTreeRebakesSkipped++; // pzopt
                     continue; // pzopt
                  } // pzopt
                  if (!pzoptNeed) { // pzopt: back in the bake: lazily (treeRebakeLazy)
                     this.pzoptTreesOut.remove(tree); // pzopt
                     this.pzoptTreeLinger(renderLevels, tree, playerIndex); // pzopt
                     continue; // pzopt
                  } // pzopt
                  this.pzoptTreesOut.add(tree); // pzopt
                  pzoptTreeReachLeaves++; // pzopt
                  bChanged = true; // pzopt: leaves the bake now
                  bChanged2 = true; // pzopt
               } else // pzopt: treeCutawayReach
               if (bChanged2 && pzoptLazy) { // pzopt: treeRebakeLazy
                  boolean pzoptOut = tree.renderFlag || tree.wasFaded; // pzopt
                  boolean pzoptBoth = tree.renderFlag != pzoptWasFlag && tree.wasFaded != pzoptWasFaded; // pzopt: fade end and cutaway in one check: the bake may hold it, re-bake
                  if (pzoptOut == pzoptWasOut && !pzoptBoth) { // pzopt: fade start, or the cutaway let go while still fading: the bake would hold the same
                     pzoptTreeRebakesSkipped++; // pzopt
                     continue; // pzopt
                  } // pzopt
                  if (!pzoptOut && !pzoptBoth) { // pzopt: back to bakeable: stays per frame until its level re-bakes anyway, or treeRebakeLingerMs passes
                     this.pzoptTreeLinger(renderLevels, tree, playerIndex); // pzopt
                     continue; // pzopt
                  } // pzopt
                  bChanged = true; // pzopt: leaves the bake now (the cutaway caught it)
               } // pzopt

               if (bChanged2) {
                  IsoGridSquare renderSquare = tree.getRenderSquare();
                  if (renderSquare != null && tree.getSquare() != renderSquare) {
                     renderSquare.invalidateRenderChunkLevel(4096L);
                  }
                  this.pzoptInvalidateTreeCopies(tree, playerIndex); // pzopt: issue #5, the neighbours holding a copy
               }
            }
         }
      }

      return bChanged;
   }

   private void checkWaterQualityOption(int playerIndex) {
      if (this.waterShader != IsoWater.getInstance().getShaderEnable()) {
         this.waterShader = IsoWater.getInstance().getShaderEnable();
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

         for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
            IsoChunk c = perPlayerData1.onScreenChunks.get(i);
            if (0 >= c.minLevel && 0 <= c.maxLevel) {
               FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
               if (renderLevels.calculateOnScreen(0)) {
                  renderLevels.invalidateLevel(0, 1024L);
               }
            }
         }
      }
   }

   // pzopt: realTrees, the trees switched between pictures and models: every kept chunk texture (zoomRetain: also those out of sight) holds too many or too few
   private final int[] pzoptRealEpoch = new int[4]; // pzopt

   private void pzoptCheckRealTrees(int playerIndex) { // pzopt
      if (this.pzoptRealEpoch[playerIndex] == pzopt.RealTrees.epoch()) { // pzopt
         return; // pzopt
      } // pzopt
      this.pzoptRealEpoch[playerIndex] = pzopt.RealTrees.epoch(); // pzopt
      IsoChunkMap chunkMap = IsoWorld.instance.currentCell.chunkMap[playerIndex]; // pzopt
      for (int cy = 0; cy < IsoChunkMap.chunkGridWidth; cy++) { // pzopt
         for (int cx = 0; cx < IsoChunkMap.chunkGridWidth; cx++) { // pzopt
            IsoChunk c = chunkMap.getChunk(cx, cy); // pzopt
            for (int z = c == null ? 1 : c.minLevel; c != null && z <= c.maxLevel; z++) { // pzopt: (vines climb to the upper floors)
               c.getRenderLevels(playerIndex).invalidateLevel(z, 4096L); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void checkWindEffectsOption(int playerIndex) {
      if (this.windEffects != Core.getInstance().getOptionDoWindSpriteEffects()) {
         this.windEffects = Core.getInstance().getOptionDoWindSpriteEffects();
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

         for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
            IsoChunk c = perPlayerData1.onScreenChunks.get(i);
            if (0 >= c.minLevel && 0 <= c.maxLevel) {
               FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
               if (renderLevels.calculateOnScreen(0)) {
                  renderLevels.invalidateLevel(0, 4096L);
               }
            }
         }
      }
   }

   private void checkPuddlesQualityOption(int playerIndex) {
      if (this.puddlesQuality == 2 != (PerformanceSettings.puddlesQuality == 2)) {
         this.puddlesQuality = PerformanceSettings.puddlesQuality;
         IsoChunkMap chunkMap = IsoWorld.instance.currentCell.chunkMap[playerIndex];

         for (int cy = 0; cy < IsoChunkMap.chunkGridWidth; cy++) {
            for (int cx = 0; cx < IsoChunkMap.chunkGridWidth; cx++) {
               IsoChunk chunk = chunkMap.getChunk(cx, cy);
               if (chunk != null) {
                  for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
                     IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(z)];

                     for (int i = 0; i < squares.length; i++) {
                        IsoGridSquare square = squares[i];
                        if (square != null) {
                           IsoPuddlesGeometry pg = square.getPuddles();
                           if (pg != null) {
                              pg.init(square);
                           }
                        }
                     }
                  }
               }
            }
         }

         this.invalidateAll(playerIndex);
      }
   }

   // pzopt: renderChunkPrewarm (2026-09-23, the Dell hitch pass). A chunk level's first bake creates its render chunk:
   // two textures and an FBO, whose glGenTextures / glCheckFramebufferStatus stall the NVIDIA driver on the Dell for
   // tens of ms; the pool (sizeChunkStore, keyed by texture height) only fills as the view first fills, so the first
   // minute of play pays it while walking and turning. This fills the pool for the current zoom from the loading screen.
   private static long pzoptPoolLogNs;

   public static void pzoptPrewarmRenderChunks() { // pzopt
      int n = pzopt.Config.RENDER_CHUNK_PREWARM;
      if (n < 0) {
         int peak = pzoptReadPoolPeak(); // pzopt: auto = the most render chunks in use at once last session, + 5 %
         n = peak > 0 ? Math.max(32, Math.min(400, peak + peak / 20)) : 96;
      }
      if (n <= 0 || !pzopt.Overrides.enabled()) {
         return;
      }
      long t0 = System.nanoTime();
      float zoom = Core.getInstance().getZoom(0);
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      int one = n * 2 / 3; // most chunks have one level (flat ground); the rest pair two
      int made = 0;
      for (int levels = 1; levels <= 2; levels++) {
         int count = levels == 1 ? one : n - one;
         int w = FBORenderLevels.calculateTextureWidthForLevels(0, levels - 1, zoom);
         int h = FBORenderLevels.calculateTextureHeightForLevels(0, levels - 1, zoom);
         ArrayList<FBORenderChunk> st = m.sizeChunkStore.computeIfAbsent(h, k -> new ArrayList<>());
         for (int i = 0; i < count; i++) {
            FBORenderChunk rc = new FBORenderChunk();
            rc.w = w;
            rc.h = h;
            rc.index = m.rcIndex++;
            rc.preInit();
            rc.init();
            st.add(rc);
            made++;
         }
      }
      pzopt.Log.info("renderChunkPrewarm: " + made + " render chunks for zoom " + zoom + " in " + (System.nanoTime() - t0) / 1_000_000L + " ms");
   }

   static void pzoptLogRenderChunkPool() { // pzopt: every 10 s, how many render chunks exist and how many wait in the pool
      long now = System.nanoTime();
      if (now - pzoptPoolLogNs < 10_000_000_000L || pzopt.Config.RENDER_CHUNK_PREWARM >= 0 && !pzopt.Config.INSTRUMENT) {
         return;
      }
      pzoptPoolLogNs = now;
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      StringBuilder sb = new StringBuilder("renderChunks: created=").append(m.rcIndex).append(" toppedUp=").append(pzoptTopUpMade).append(" pooled"); // pzopt: renderChunkTopUp count
      int pooled = 0;
      for (java.util.Map.Entry<Integer, ArrayList<FBORenderChunk>> e : m.sizeChunkStore.entrySet()) {
         sb.append(' ').append(e.getKey()).append(':').append(e.getValue().size());
         pooled += e.getValue().size();
      }
      int inUse = m.rcIndex - pooled - m.toRecycle.size();
      if (inUse > pzoptPoolPeak) {
         pzoptPoolPeak = inUse;
         pzoptWritePoolPeak(inUse);
      }
      if (pzopt.Config.INSTRUMENT) {
         pzopt.Log.info(sb.append(" inUse=").append(inUse).append(" peak=").append(pzoptPoolPeak).toString());
      }
   }

   private static int pzoptPoolPeak; // pzopt

   private static java.io.File pzoptPoolFile() { // pzopt
      return new java.io.File(zombie.ZomboidFileSystem.instance.getCacheDir() + java.io.File.separator + "pzopt", "renderchunk-pool.txt");
   }

   private static int pzoptReadPoolPeak() { // pzopt
      try {
         return Integer.parseInt(java.nio.file.Files.readString(pzoptPoolFile().toPath()).trim());
      } catch (Exception e) {
         return 0;
      }
   }

   private static void pzoptWritePoolPeak(int peak) { // pzopt: a session's peak, so the next load prewarms what this machine / resolution / zoom needs
      try {
         java.io.File f = pzoptPoolFile();
         f.getParentFile().mkdirs();
         java.nio.file.Files.writeString(f.toPath(), Integer.toString(peak));
      } catch (Exception e) {
         // pzopt: best effort
      }
   }

   // pzopt: renderChunkTopUp (2026-09-24, the Rosewood drive). The prewarm fills the pool once at load; a 120 km/h town drive
   // still made ~190 render chunks mid-drive (peak in use 481 vs 400 prewarmed), several in one frame, each two textures, an
   // FBO and a framebuffer check on the render thread (6 % of its samples in late frames). While the free pool for this zoom's
   // texture size holds fewer than renderChunkTopUp, up to renderChunkTopUpPerFrame new ones are made each frame, ahead of need;
   // their GL objects are made on the render thread (a TextureFBO built on the game thread blocks it until the render thread ran it).
   private static void pzoptTopUpRenderChunks(float zoom) { // pzopt
      int low = pzopt.Config.RENDER_CHUNK_TOP_UP;
      if (low <= 0 || !pzopt.Overrides.enabled()) {
         return;
      }
      if (pzopt.FarLod.SHRINK && pzopt.FarLod.shrinking()) return; // pzopt: chunkShrink, the full-size sets the shrunk pictures leave are the stock
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      boolean pzoptKeep = pzopt.LoopAb.on(pzopt.LoopAb.I_X4); // pzopt: loops=X4
      if (pzoptKeep && zoom == pzoptTopUpZoom && m.pzoptStoreRev == pzoptTopUpRev && pzoptTopUpLists[0].size() >= low && pzoptTopUpLists[1].size() >= low) { // pzopt: loops=X4, both sizes are stocked: no texture size worked out, no map asked
         if (pzopt.LoopCheck.ON) pzopt.LoopCheck.count(pzopt.LoopAb.I_X4, pzoptTopUpStocked(m, zoom, low)); // pzopt: devLoopCheck
         return; // pzopt: loops=X4
      } // pzopt: loops=X4
      pzoptTopUpZoom = Float.NaN; // pzopt: loops=X4
      for (int levels = 1; levels <= 2; levels++) {
         int h = FBORenderLevels.calculateTextureHeightForLevels(0, levels - 1, zoom);
         ArrayList<FBORenderChunk> st = m.sizeChunkStore.computeIfAbsent(h, k -> new ArrayList<>());
         if (st.size() >= low) {
            pzoptTopUpLists[levels - 1] = st; // pzopt: loops=X4
            continue;
         }
         int w = FBORenderLevels.calculateTextureWidthForLevels(0, levels - 1, zoom);
         for (int i = 0; i < pzopt.Config.RENDER_CHUNK_TOP_UP_PER_FRAME && st.size() < low; i++) {
            FBORenderChunk rc = new FBORenderChunk();
            rc.w = w;
            rc.h = h;
            rc.index = m.rcIndex++;
            rc.preInit();
            SpriteRenderer.instance.drawGeneric(new pzopt.GlTask(rc::init)); // on the render thread, in stream order before any bake that takes it (init on the game thread waited for the render thread: TextureFBO)
            st.add(0, rc); // the pool hands out from the end
            pzoptTopUpMade++;
         }
         return; // one size a frame
      }
      pzoptTopUpZoom = zoom; // pzopt: loops=X4
      pzoptTopUpRev = m.pzoptStoreRev; // pzopt: loops=X4
   }

   @SuppressWarnings("unchecked") // pzopt: loops=X4
   private static final ArrayList<FBORenderChunk>[] pzoptTopUpLists = new ArrayList[2]; // pzopt: loops=X4
   private static float pzoptTopUpZoom = Float.NaN; // pzopt: loops=X4, the zoom both lists above are for (NaN: none)
   private static int pzoptTopUpRev; // pzopt: loops=X4

   private static boolean pzoptTopUpStocked(FBORenderChunkManager m, float zoom, int low) { // pzopt: devLoopCheck
      for (int levels = 1; levels <= 2; levels++) { // pzopt: loops=X4
         ArrayList<FBORenderChunk> st = m.sizeChunkStore.get(FBORenderLevels.calculateTextureHeightForLevels(0, levels - 1, zoom)); // pzopt: loops=X4
         if (st == null || st.size() < low) return false; // pzopt: loops=X4
      } // pzopt: loops=X4
      return true; // pzopt: loops=X4
   } // pzopt: loops=X4

   static long pzoptTopUpMade; // pzopt

   /** pzopt: devLodCensus, the idle render chunks of the size store and the recycle stack that hold textures: {count, bytes}. */
   public static long[] pzoptStoreTextures(int mips) { // pzopt
      long n = 0L, b = 0L; // pzopt
      FBORenderChunkManager m = FBORenderChunkManager.instance; // pzopt
      for (ArrayList<FBORenderChunk> l : m.sizeChunkStore.values()) { // pzopt
         for (int i = 0; i < l.size(); i++) { // pzopt
            FBORenderChunk rc = l.get(i); // pzopt
            if (rc.isInit && rc.tex != null) { n++; b += pzopt.FarLodPolicy.bytes(rc.tex.getWidth(), rc.tex.getHeight(), mips); } // pzopt
         } // pzopt
      } // pzopt
      for (int i = 0; i < m.toRecycle.size(); i++) { // pzopt
         FBORenderChunk rc = m.toRecycle.get(i); // pzopt
         if (rc.isInit && rc.tex != null) { n++; b += pzopt.FarLodPolicy.bytes(rc.tex.getWidth(), rc.tex.getHeight(), mips); } // pzopt
      } // pzopt
      return new long[] {n, b}; // pzopt
   } // pzopt

   /** pzopt: loops=B48, the level after z: two levels share one texture and all its answers, so the second one is not asked. */
   private static int pzoptNextLevel(boolean pairs, int z) { // pzopt: loops=B48
      return pairs ? (z & ~1) + 2 : z + 1; // pzopt: loops=B48
   } // pzopt: loops=B48

   private float pzoptViewX, pzoptViewY, pzoptViewZoom, pzoptViewW, pzoptViewH; // pzopt: loops=B304, the camera of this frame, read once (game thread, checkNewlyOnScreenChunks only)

   /** pzopt: loops=B304, FBORenderLevels.calculateOnScreen with the camera read once a frame: the same float steps in the same order. */
   private boolean pzoptOnScreen(FBORenderLevels levels, IsoChunk c, int level) { // pzopt: loops=B48
      int min = level & ~1; // pzopt: loops=B48
      float wx = c.wx * 8, wy = c.wy * 8; // pzopt: loops=B48
      float x = 0.0F; // pzopt: loops=B48
      x += wx * 64.0F; // pzopt: loops=B48
      x -= wy * 64.0F; // pzopt: loops=B48
      float y0 = 0.0F; // pzopt: loops=B48
      y0 += wy * 32.0F; // pzopt: loops=B48
      y0 += wx * 32.0F; // pzopt: loops=B48
      y0 += (0.0F - min) * 192.0F; // pzopt: loops=B48
      float y = y0 - 384.0F; // pzopt: loops=B48
      float height = 896.0F; // pzopt: loops=B48
      if (min == 0) { // pzopt: loops=B48
         height += 96.0F; // pzopt: loops=B48
         y -= 96.0F; // pzopt: loops=B48
         float y1 = y0; // pzopt: loops=B48
         y1 += 64.0F; // pzopt: loops=B48
         float more = y - (y1 -= 1024.0F); // pzopt: loops=B48
         if (more > 0.0F) { // pzopt: loops=B48
            height += more; // pzopt: loops=B48
            y -= more; // pzopt: loops=B48
         } // pzopt: loops=B48
      } // pzopt: loops=B48
      float zoom = this.pzoptViewZoom; // pzopt: loops=B48
      x -= this.pzoptViewX; // pzopt: loops=B48
      y -= this.pzoptViewY; // pzopt: loops=B48
      float width = 1024.0F / zoom; // pzopt: loops=B48
      x /= zoom; // pzopt: loops=B48
      levels.renderX = x -= width / 2.0F; // pzopt: loops=B48
      levels.renderY = y /= zoom; // pzopt: loops=B48
      levels.renderW = width; // pzopt: loops=B48
      levels.renderH = height /= zoom; // pzopt: loops=B48
      return x + width > 0.0F && x < this.pzoptViewW && y + height > 0.0F && y < this.pzoptViewH; // pzopt: loops=B48
   } // pzopt: loops=B48

   private boolean pzoptOnScreenChecked(FBORenderLevels levels, IsoChunk c, int level) { // pzopt: devLoopCheck, loops=B304
      boolean on = this.pzoptOnScreen(levels, c, level); // pzopt: loops=B48
      float x = levels.renderX, y = levels.renderY, w = levels.renderW, h = levels.renderH; // pzopt: loops=B48
      boolean game = levels.calculateOnScreen(level); // pzopt: loops=B48
      pzopt.LoopCheck.count(pzopt.LoopAb.I_B304, on == game && x == levels.renderX && y == levels.renderY && w == levels.renderW && h == levels.renderH); // pzopt: loops=B48
      return game; // pzopt: loops=B48
   } // pzopt: loops=B48

   /** pzopt: loops=B15, the chunk's levels, as the mark that says all of them are off the screen and hold no texture. */
   private static long pzoptOffMark(IsoChunk c) { // pzopt: loops=B48
      return (c.minLevel + 32 << 6 | c.maxLevel + 32) + 1L; // pzopt: loops=B48
   } // pzopt: loops=B48

   private static void pzoptCheckOff(IsoChunk c, FBORenderLevels levels, int playerIndex) { // pzopt: devLoopCheck, loops=B15
      boolean same = !pzoptZoomRetain || c.pzoptZoomReturned[playerIndex] == 0L && c.pzoptZoomAllowed[playerIndex] == 0L; // pzopt: loops=B48
      for (int z = c.minLevel; z <= c.maxLevel; z++) { // pzopt: loops=B48
         same &= !levels.isOnScreen(z) && levels.getFBOForLevel(z, 1.0F) == null && levels.getFBOForLevel(z, 0.5F) == null; // pzopt: loops=B48
      } // pzopt: loops=B48
      pzopt.LoopCheck.count(pzopt.LoopAb.I_B15, same); // pzopt: loops=B48
   } // pzopt: loops=B48

   private boolean checkNewlyOnScreenChunks(int playerIndex) {
      pzoptLogRenderChunkPool(); // pzopt
      pzoptTopUpRenderChunks(Core.getInstance().getZoom(playerIndex)); // pzopt: renderChunkTopUp
      boolean bForceCutawaysUpdate = false;
      float cameraZoom = Core.getInstance().getZoom(playerIndex);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      perPlayerData1.onScreenChunks.clear();
      perPlayerData1.chunksWithAnimatedAttachments.clear();
      perPlayerData1.chunksWithFlies.clear();
      IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];
      boolean pzoptPairs = pzopt.LoopAb.on(pzopt.LoopAb.I_B48); // pzopt: loops=B48
      boolean pzoptOffKept = pzopt.LoopAb.on(pzopt.LoopAb.I_B15); // pzopt: loops=B15
      boolean pzoptBounds = pzopt.LoopAb.on(pzopt.LoopAb.I_B304); // pzopt: loops=B304
      if (pzoptBounds) { // pzopt: loops=B304
         this.pzoptViewX = IsoCamera.cameras[playerIndex].getOffX(); // pzopt: loops=B304
         this.pzoptViewY = IsoCamera.cameras[playerIndex].getOffY(); // pzopt: loops=B304
         this.pzoptViewZoom = cameraZoom; // pzopt: loops=B304
         this.pzoptViewW = IsoCamera.getScreenWidth(playerIndex); // pzopt: loops=B304
         this.pzoptViewH = IsoCamera.getScreenHeight(playerIndex); // pzopt: loops=B304
      } // pzopt: loops=B304

      for (int xx = 0; xx < IsoChunkMap.chunkGridWidth; xx++) {
         for (int yy = 0; yy < IsoChunkMap.chunkGridWidth; yy++) {
            IsoChunk c = chunkMap.getChunk(xx, yy);
            if (c != null && pzopt.LuaStream.hidden(c)) { // pzopt: luaLoadBudgetUs, a chunk still joining in slices has objects that are not in the world yet: not baked, not drawn
               pzopt.LuaStream.hiddenFrames++; // pzopt
               continue; // pzopt
            } // pzopt
            if (c != null && !c.lightingNeverDone[playerIndex]) {
               FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
               if (!c.IsOnScreen(true)) {
                  if (pzoptOffKept && (c.pzoptAllOff >>> (playerIndex << 4) & 0xFFFFL) == pzoptOffMark(c)) { // pzopt: loops=B15, they were all off and empty already
                     if (pzopt.LoopCheck.ON) pzoptCheckOff(c, renderLevels, playerIndex); // pzopt: loops=B15
                     continue; // pzopt: loops=B15
                  } // pzopt: loops=B15
                  boolean pzoptKeeps = false; // pzopt: loops=B15, a texture may stay (zoomRetain)
                  for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
                     renderLevels.setOnScreen(z, false);
                     if (pzoptZoomRetain) { // pzopt: zoomRetain, the textures stay while the chunk is inside the widest zoom's screen
                        pzoptKeeps |= pzopt.ZoomRetain.releaseOffScreen(renderLevels, c, z, playerIndex); // pzopt: zoomRetain, loops=B15
                     } else
                     renderLevels.freeFBOsForLevel(z);
                  }
                  if (pzopt.LoopAb.B15 && !pzoptKeeps) c.pzoptAllOff = c.pzoptAllOff & ~(0xFFFFL << (playerIndex << 4)) | pzoptOffMark(c) << (playerIndex << 4); // pzopt: loops=B15
               } else {
                  if (pzopt.LoopAb.B15) c.pzoptAllOff &= ~(0xFFFFL << (playerIndex << 4)); // pzopt: loops=B15
                  perPlayerData1.onScreenChunks.add(c);
                  if (renderLevels.prevMinZ != c.minLevel || renderLevels.prevMaxZ != c.maxLevel) {
                     for (int z = c.minLevel; z <= c.maxLevel; z++) {
                        renderLevels.invalidateLevel(z, 64L);
                     }
                  }

                  for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
                     if (z == renderLevels.getMinLevel(z)) {
                        boolean bWasOnScreen = renderLevels.isOnScreen(z);
                        boolean bOnScreen = pzoptBounds ? (pzopt.LoopCheck.ON ? this.pzoptOnScreenChecked(renderLevels, c, z) : this.pzoptOnScreen(renderLevels, c, z)) : renderLevels.calculateOnScreen(z); // pzopt: loops=B304
                        if (bOnScreen && !renderLevels.getCachedSquares_Flies(z).isEmpty()) {
                           perPlayerData1.addChunkWith_Flies(c);
                        }

                        if (bWasOnScreen != bOnScreen) {
                           if (bOnScreen) {
                              renderLevels.setOnScreen(z, true);
                              if (pzoptZoomRetain && renderLevels.prevMinZ != Integer.MAX_VALUE) {
                                 // pzopt: zoomRetain. Seen before and back during a zoom flood (a zoom-out brought it back): its
                                 // kept texture re-bakes, or its missing one is made, under the zoom plan. Back by the camera
                                 // moving (no flood): allowed at once, so the kept texture is redrawn this frame as stock's fresh
                                 // one was, never held by the re-bake budget (a stale roof for 1-3 frames read as flicker on the
                                 // Louisville walk, parity watch 2026-09-22 05:18)
                                 c.pzoptZoomReturned[playerIndex] |= 1L << (z + 32);
                                 if (!this.pzoptZoomFlood) {
                                    c.pzoptZoomAllowed[playerIndex] |= 1L << (z + 32);
                                 }
                                 pzopt.ZoomRetain.returned++;
                              }
                              renderLevels.invalidateLevel(z, 1024L);
                              if (renderLevels.isDirty(z, 16384L, cameraZoom)) {
                                 bForceCutawaysUpdate = true;
                              }
                           } else {
                              renderLevels.setOnScreen(z, false);
                              if (pzoptZoomRetain) { // pzopt: zoomRetain
                                 pzopt.ZoomRetain.releaseOffScreen(renderLevels, c, z, playerIndex);
                              } else
                              renderLevels.freeFBOsForLevel(z);
                           }
                        }
                     }
                  }
               }
            }
         }
      }

      FBORenderChunkManager.instance.recycle();
      return bForceCutawaysUpdate;
   }

   private void performRenderTiles(int playerIndex, long currentTimeMillis) {
      pzopt.ChunkAo.tilesBegin(); // pzopt: aoContextParallel, this frame's bakes defer their AO masks to ChunkAo.flush's batch
      pzopt.Mirrors.beginFrame(playerIndex); // pzopt: mirrors, last frame's reflectors under this frame's camera
      pzopt.VisCensus.frame(); // pzopt: devVisCensus (mc-visible), the frame's phase and the census rows
      Shader floorRenderShader = null;
      Shader wallRenderShader = null;
      this.renderAnimatedAttachments = false;
      this.renderTranslucentOnly = false;
      this.renderWindowFrameOutline = false;
      FBORenderChunkManager.instance.startFrame();
      if (pzopt.BakeLog.ON) pzopt.BakeLog.frame(); // pzopt: per-frame bake census (instrumented runs)
      this.pzoptBakesThisFrame = 0;
      this.pzoptRebakesThisFrame = 0; // pzopt: re-bake budget
      this.pzoptZoomRebakesThisFrame = 0; // pzopt: zoomRetain re-bake budget
      // pzopt: zoomRetain flood mode: the zoom changed this frame, or zoom work deferred last frame is still draining; while
      // it lasts, first-sight levels are made under the zoom budget too (a spin from 0.25 to 2.5 while driving brings
      // 200-300 chunk levels that were streamed in off screen; outside a flood a new chunk row bakes at once, as stock)
      float pzoptZoomNow = Core.getInstance().getZoom(playerIndex);
      boolean pzoptZoomChanged = this.pzoptLastZoom[playerIndex] > 0.0F && pzoptZoomNow != this.pzoptLastZoom[playerIndex];
      this.pzoptZoomChangedNow = pzoptZoomChanged;
      this.pzoptZoomFlood = pzoptZoomRetain && this.pzoptLastZoom[playerIndex] > 0.0F && (pzoptZoomChanged || this.pzoptZoomDeferredThisFrame > 0);
      this.pzoptLastZoom[playerIndex] = pzoptZoomNow;
      this.pzoptZoomDeferredThisFrame = 0;
      if (pzoptZoomRetain) {
         this.pzoptZoomPlan(playerIndex);
         if (pzoptZoomChanged) {
            this.pzoptZoomAllowLeft = 0; // the frame the zoom changes: nothing new starts, the next frame's plan sorts what appeared
         }
      }
      this.pzoptStrongThisFrame = 0; // pzopt: strong re-bake budget
      this.pzoptSchedNow = this.pzoptSchedPlanned && !this.pzoptZoomFlood; // pzopt: bakeScheduler, planned before the bake preparation
      this.pzoptCreatesThisFrame = 0; // pzopt: never-baked levels started this frame (the bakeBudget counts these alone)
      this.pzoptCreatesDeferredLastFrame = this.pzoptCreatesDeferredThisFrame;
      this.pzoptCreatesDeferredThisFrame = 0;
      this.pzoptDeferredTextures.clear();
      IsoPuddles.getInstance().clearThreadData();
      IsoWater.getInstance().clearThreadData();
      this.invalidateDelayedLoadingLevels = false;
      if (this.delayedLoadingTimerMs != 0L && this.delayedLoadingTimerMs <= currentTimeMillis) {
         this.delayedLoadingTimerMs = 0L;
         this.invalidateDelayedLoadingLevels = true;
      }

      FBORenderTrees.startFrame();
      SpriteRenderer.instance.beginProfile(tilesProbe);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      perPlayerData1.chunksWithTranslucentFloor.clear();
      perPlayerData1.chunksWithTranslucentNonFloor.clear();
      perPlayerData1.pzoptTnfSet.clear(); // pzopt

      pzopt.GpuSections.begin(pzopt.Sway.section("chunks")); // pzopt: GPU section (every on-screen chunk: bakes and per-chunk passes); foliage sway's alternation splits it
      if (pzopt.BakeLog.ON) pzopt.BakeLog.loopBegin(); // pzopt: bake timing
      long pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_chunks (gtw-extract render map: the chunk loop with its bakes)
      long pzoptLoopT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section bakeLoop (gtw-record)
      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         AbstractPerformanceProfileProbe var9 = renderOneChunk.profile();

         try {
            long pzoptCapT0 = pzopt.Config.BAKE_CAP_US > 0 || pzopt.Config.BAKE_SLACK_CAP ? System.nanoTime() : 0L; // pzopt: bakeCapUs / bakeSlackCap (tail6), the measured cost of a grant
            int pzoptCapG0 = this.pzoptBakesThisFrame; // pzopt
            this.renderOneChunk(c, playerIndex, currentTimeMillis, floorRenderShader, wallRenderShader); // pzopt: (a per-chunk GPU section here cost 600 queries a frame; bake + composite cover it)
            pzopt.BakeRecord.chunkDone(c); // pzopt: bakeRecordParallel, the units that wait for this chunk's levels go on
            if (pzoptCapT0 != 0L && this.pzoptSchedNow && this.pzoptBakesThisFrame > pzoptCapG0) pzopt.BakeScheduler.get(playerIndex).grantCost(System.nanoTime() - pzoptCapT0, this.pzoptBakesThisFrame - pzoptCapG0); // pzopt: bakeCapUs
         } catch (Throwable var28) {
            if (var9 != null) {
               try {
                  var9.close();
               } catch (Throwable var19) {
                  var28.addSuppressed(var19);
               }
            }

            throw var28;
         }

         if (var9 != null) {
            var9.close();
         }
      }

      if (pzopt.Config.DEV_LOST_LEVELS) this.pzoptLostScan(playerIndex); // pzopt: devLostLevels
      pzopt.GpuSections.end(pzopt.Sway.section("chunks")); // pzopt: GPU section; foliage sway's alternation splits it
      pzopt.BakeRecord.endFrame(); // pzopt: bakeRecordParallel, the batch joined, units not taken dropped
      pzopt.GtAb.end(pzopt.GtAb.S_BAKE_LOOP, pzoptLoopT); // pzopt
      pzopt.GtAb.end(pzopt.GtAb.S_X_CHUNKS, pzoptMapT); // pzopt
      if (pzopt.BakeLog.ON) pzopt.BakeLog.loopEnd(); // pzopt: bake timing
      if (pzoptZoomRetain) {
         this.pzoptZoomSettle(playerIndex); // pzopt: zoomRetain, a credit nothing consumed is not carried to the next plan
      }
      SpriteRenderer.instance.endProfile(tilesProbe);
      FBORenderCorpses.getInstance().update();
      FBORenderItems.getInstance().update();
      pzopt.SquareTrace.frame(playerIndex); // pzopt: devSquareTrace, after the chunk loop
      this.pzoptFlushTreeAppends(playerIndex, Core.getInstance().getZoom(playerIndex)); // pzopt: treeAppend, before the textures are composited
      pzopt.BloodDecals.flush(playerIndex, Core.getInstance().getZoom(playerIndex), this.pzoptBloodRules, this.pzoptBloodPlants); // pzopt: bloodAppend, new splats into their finished textures before the composite
      pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1, no square stays white past the bakes
      long pzoptAoT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
      long pzoptPostT = System.nanoTime(); // pzopt: bake timing (instrumented runs)
      pzopt.ChunkAo.flush(playerIndex); // pzopt: ambient occlusion, this frame's budget of AO computes, before the textures are composited
      pzopt.GtAb.end(pzopt.GtAb.S_AO_FLUSH, pzoptAoT); // pzopt
      if (pzopt.BakeLog.ON) { pzopt.BakeLog.postAdd(pzopt.BakeLog.POST_AO, pzoptPostT); pzoptPostT = System.nanoTime(); } // pzopt: bake timing
      pzopt.ReliefAux.flush(playerIndex); // pzopt: relief, the relief codes of this frame's textures on screen, the baked sun relief's light steps
      if (pzopt.BakeLog.ON) pzopt.BakeLog.postAdd(pzopt.BakeLog.POST_RELIEF, pzoptPostT); // pzopt: bake timing
      pzopt.BloodWet.collect(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); // pzopt: wet blood, this frame's fresh splats (their squares join the reflection map below)
      pzopt.Ssr.beforeComposite(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); // pzopt: reflections, the water square map and the scatter's frame, ahead of the chunk composite
      pzopt.TorchSource.renderFrame(); // pzopt: torchSource, this frame's lens for every per-pixel consumer (and the dev markers) whichever of them is on
      long pzoptPpl = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
      long pzoptPplT = System.nanoTime(); // pzopt: bake timing (instrumented runs)
      pzopt.PixelLight.beforeComposite(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); // pzopt: pixelLight, the lattice uploads and the camera, ahead of the chunk composite that lights each pixel
      if (pzopt.BakeLog.ON) pzopt.BakeLog.postAdd(pzopt.BakeLog.POST_PPL, pzoptPplT); // pzopt: bake timing
      pzopt.GtAb.end(pzopt.GtAb.S_PPL, pzoptPpl); // pzopt
      pzopt.SpriteFilter.beforeComposite(playerIndex); // pzopt: sprite filter, this frame's composite program for the zoom
      pzopt.CloudShadow.beforeComposite(playerIndex); // pzopt: cloudShadows, the drift and the camera of this frame, ahead of the chunk composite
      pzopt.GodRays.beforeComposite(playerIndex); // pzopt: god rays, the camera of this frame for the haze in the chunk composite
      pzopt.Sway.beforeComposite(playerIndex); // pzopt: foliage sway, this frame's wind for the chunk composite
      pzopt.RenderPrep.start(); // pzopt: renderPrepParallel, the characters' sun share and water search on the frame workers while the composite and the players go
      pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_composite
      pzopt.GlModern.frameMarker(); // pzopt: glDsa, this frame's choice for the render thread (stream order)
      boolean pzoptMdi = pzopt.GlModern.mdiNow() && !DebugOptions.instance.fboRenderChunk.combinedFbo.getValue() && DebugOptions.instance.fboRenderChunk.renderChunkTextures.getValue(); // pzopt: compositeMdi
      if (pzopt.Lod.ON && !DebugOptions.instance.fboRenderChunk.combinedFbo.getValue()) pzopt.Lod.composite(playerIndex); // pzopt: lodImpostors, the impostors of the missing chunk textures, under the composite
      boolean pzoptCull = !pzoptMdi && !pzopt.GlModern.stockNow() && pzopt.Cull.now() && !DebugOptions.instance.fboRenderChunk.combinedFbo.getValue() && DebugOptions.instance.fboRenderChunk.renderChunkTextures.getValue(); // pzopt: compositeCull (devMdiCycle "stock" skips it)
      if (pzopt.Cull.ON && !FBORenderChunkManager.instance.toRenderThisFrame.isEmpty()) { // pzopt: compositeCull, the masks of this frame's bakes (ahead of the composite's frame start, which sets the viewport again)
         pzopt.Cull.queueMasks(); // pzopt
      } // pzopt
      if (pzopt.CamCull.ON) pzopt.CamCull.composite(playerIndex); // pzopt: zombieCameraCull, this frame's textures stamped, grids read back, the next walk's occluders, new depth reductions queued
      long pzoptCullT = pzopt.Cull.gtBegin(); // pzopt: compositeCull, the composite's game-thread time per entry
      pzopt.GpuSections.begin(pzopt.Cull.section(pzopt.GlModern.section(pzopt.Relief.section(pzopt.Sway.section(pzopt.SpriteFilter.section(pzopt.KeepPicture.section(pzopt.FarLod.phase("composite"))))), false))); /* pzopt: GPU section: chunk textures into the combined FBO and onto the screen; foliage sway's and relief's alternations split it, devGlAlternate by compositeMdi, devCullAlternate by compositeCull */
      if (pzopt.KeepPicture.skipNow()) { // pzopt: devKeepModes, no ground at all (what the composite costs)
         FBORenderChunkManager.instance.submitCachesForFrame(); // pzopt
         SpriteRenderer.instance.releaseFBORenderChunkLock(); // pzopt
      } else if (pzoptMdi) { // pzopt: compositeMdi, the chunk-level textures in multi-draw batches
         this.pzoptCompositeMdi(); // pzopt
      } else if (pzoptCull) { // pzopt: compositeCull, the chunk-level textures through pzopt.Cull
         this.pzoptCompositeCull(); // pzopt
      } else if (pzopt.Config.COMPOSITE_SHADER_RUN && pzopt.Overrides.enabled() && !DebugOptions.instance.fboRenderChunk.combinedFbo.getValue()
            && DebugOptions.instance.fboRenderChunk.renderChunkTextures.getValue()) { // pzopt: compositeShaderRun
         this.pzoptCompositeChunks(); // pzopt
      } else { // pzopt
         FBORenderChunkManager.instance.endFrame();
      } // pzopt
      pzopt.GpuSections.end(pzopt.Cull.section(pzopt.GlModern.section(pzopt.Relief.section(pzopt.Sway.section(pzopt.SpriteFilter.section(pzopt.KeepPicture.section(pzopt.FarLod.phase("composite"))))), false))); // pzopt: sprite filter, devSpriteFilterAlternate splits the section; foliage sway, devSwayAlternate too; compositeCull's cycle
      pzopt.Cull.gtEnd(pzoptCullT); // pzopt: compositeCull
      pzopt.Lod.afterComposite(playerIndex); // pzopt: lodImpostors with keepPicture, the impostors where the composite left a hole
      pzopt.KeepPicture.afterComposite(playerIndex); // pzopt: keepPicture, dev probe
      if (pzopt.LodCensus.ON) pzopt.LodCensus.frame(playerIndex, FBORenderOcclusion.getInstance().enabled, pzoptBakesCumulative); // pzopt: devLodCensus, this frame's textures and holes
      if (!pzopt.ResumeShot.noTranslucent && DebugOptions.instance.fboRenderChunk.renderTranslucentNonFloor.getValue()) { // pzopt: tileRecordAsync, every level's translucent units to the workers while the frame goes on
         IsoChunkMap pzoptCm = IsoWorld.instance.currentCell.getChunkMap(playerIndex); // pzopt
         if (pzopt.LoopAb.B53) pzopt.TranslucentIndex.build(this, perPlayerData1.chunksWithTranslucentNonFloor, perPlayerData1.chunksWithTranslucentFloor, playerIndex); // pzopt: loops=B53
         pzopt.RealTrees.prepare(playerIndex); // pzopt: realBushes, the recording threads hand the bushes over
         pzopt.TileRecord.startFrame(this, perPlayerData1.chunksWithTranslucentNonFloor, perPlayerData1.chunksWithTranslucentFloor, playerIndex, pzoptCm.minHeight, pzoptCm.maxHeight, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt
      } // pzopt
      pzopt.GtAb.end(pzopt.GtAb.S_X_COMPOSITE, pzoptMapT); // pzopt
      pzopt.Ssr.afterComposite(); // pzopt: reflections, dev timing of the composite with its scatter
      pzopt.Sway.afterComposite(); // pzopt: foliage sway, the motion-vector attachment off the world framebuffer
      pzopt.CloudShadow.afterComposite(); // pzopt: cloudShadows, dev timing of the composite
      pzopt.GroundTracks.afterComposite(playerIndex); // pzopt: groundTracksLook=composite, the tracks over the picture's floors each frame
      pzopt.AmbientOcclusion.queue(playerIndex); // pzopt: ambient occlusion on the static world, before anything else is drawn over it
      pzopt.GrassTrails.frame(playerIndex); // pzopt: rendered grass (grassReal): this frame's trail and cut stamps on the lawn
      pzopt.PixelLight.afterComposite(playerIndex); // pzopt: pixelLight, the per-pixel light pass (pass mode) and the dev dumps, before anything else is drawn over the static world
      pzopt.OccludedOutline.begin(playerIndex); // pzopt: occluded outlines, the characters and vehicles below mark the stencil
      pzopt.CapsuleShadow.queue(playerIndex); // pzopt: sunShadows, the characters' sun shadows onto the static world (they add themselves below)
      pzopt.Mirrors.afterComposite(); // pzopt: mirrors, the reflected rays marched through the static world (before anything stands in front)
      if (pzopt.LoopAb.L1 || pzopt.LoopAb.L23) pzopt.PassIndex.build(playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1, L23: which chunks have water, shore, puddles, corpses or items, for the passes below
      FBORenderShadows.getInstance().clear();
      pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_players (players, corpses, items, puddles, opaque-object event)
      boolean pzoptFloorOnly = pzopt.ResumeShot.noMoving; // pzopt: resumeShot's exit capture (below "full"): no players, shadows, corpses
      if (!pzoptFloorOnly) {
      pzopt.EntityShadow.beforeMoving(playerIndex); // pzopt: entity shadows, the gather joined and the probe compute queued before the players draw (they read their brick here; a new square's brick was sampled before its compute: a dark frame per square crossed); the call before the moving objects is then a no-op
      pzopt.GpuSections.begin("players"); // pzopt: GPU section (players, corpse / mannequin shadows)
      pzopt.VisCensus.begin(pzopt.VisCensus.P_PLAYERS); /* pzopt: devVisCensus */ this.renderPlayers(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_PLAYERS); // pzopt
      long pzoptEcT = pzopt.EntCull.CENSUS ? System.nanoTime() : 0L; // pzopt: devEntCullCensus (mc-entcull), the corpse shadow pass's time
      pzopt.VisCensus.begin(pzopt.VisCensus.P_CORPSE_SHADOWS); /* pzopt: devVisCensus */ this.renderCorpseShadows(playerIndex); // pzopt
      if (pzopt.EntCull.CENSUS) pzopt.EntCull.corpsePassNs(System.nanoTime() - pzoptEcT); // pzopt
      this.renderMannequinShadows(playerIndex);
      pzopt.VisCensus.end(pzopt.VisCensus.P_CORPSE_SHADOWS); // pzopt: devVisCensus
      pzopt.GpuSections.end("players"); // pzopt: GPU section
      }
      if (!DebugOptions.instance.fboRenderChunk.corpsesInChunkTexture.getValue() && !pzoptFloorOnly) {
         pzopt.VisCensus.begin(pzopt.VisCensus.P_CORPSES); /* pzopt: devVisCensus */ this.renderCorpsesInWorld(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_CORPSES); // pzopt
      }

      if (!DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue() && !pzoptFloorOnly) {
         SpriteRenderer.instance.beginProfile(itemsProbe);
         pzopt.GpuSections.begin("items"); /* pzopt: GPU section */ pzopt.VisCensus.begin(pzopt.VisCensus.P_ITEMS); /* pzopt: devVisCensus */ this.renderItemsInWorld(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_ITEMS); pzopt.GpuSections.end("items");
         SpriteRenderer.instance.endProfile(itemsProbe);
      }

      pzopt.Glints.queue(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); // pzopt: glints on frost, snow and wet asphalt, over the floor and under the puddles
      if (PerformanceSettings.puddlesQuality < 2) {
         AbstractPerformanceProfileProbe var28 = puddles.profile();

         try {
            pzopt.Ssr.devDump(playerIndex, "puddles", false); // pzopt: reflections, dev frame dump
            String pzoptSection = pzopt.Ripples.puddleSection(); /* pzopt: puddle ripples, the dev A/B names the section */ pzopt.GpuSections.begin(pzoptSection); /* pzopt: GPU section */ pzopt.VisCensus.begin(pzopt.VisCensus.P_PUDDLES); /* pzopt: devVisCensus */ this.renderPuddles(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_PUDDLES); pzopt.GpuSections.end(pzoptSection);
            pzopt.Ssr.devDump(playerIndex, "puddles", true); // pzopt: reflections, dev frame dump
         } catch (Throwable var27) {
            if (var28 != null) {
               try {
                  var28.close();
               } catch (Throwable var18) {
                  var27.addSuppressed(var18);
               }
            }

            throw var27;
         }

         if (var28 != null) {
            var28.close();
         }
      }

      pzopt.Liquid.queueFilm(playerIndex); // pzopt: liquidBlood, pools and runs over floors and walls
      pzopt.GpuSections.begin("bloodWet"); pzopt.BloodWet.queueMain(); pzopt.GpuSections.end("bloodWet"); // pzopt: wet blood, the film's reflection and sheen over the floor, before what stands on it
      this.renderOpaqueObjectsEvent(playerIndex);
      pzopt.GtAb.end(pzopt.GtAb.S_X_PLAYERS, pzoptMapT); // pzopt
      SpriteRenderer.instance.beginProfile(movingObjectsProbe);
      if (!pzopt.ResumeShot.noMoving) { // pzopt: resumeShot's exit capture (below "full"): no vehicles or characters
      pzopt.CarGlass.beforeMoving(playerIndex); /* pzopt: car glass, this frame's sky and the cars' snapshots before they draw */ pzopt.EntityShadow.beforeMoving(playerIndex); /* pzopt: entity shadows, the worker's gather joined */ long pzoptMoving = pzopt.GtAb.begin(); pzopt.HordeDraw.beginMoving(); /* pzopt: horde model draws, dev mode of this frame */ pzopt.HordeBatch.beginPass(); /* pzopt: hordeBatch, the pass starts */ pzopt.GpuSections.begin(pzopt.HordeDraw.section(pzopt.EntityShadow.section(pzopt.CarGlass.section("moving")))); /* pzopt: GPU section */ pzopt.EntityShadow.devStats(true); pzopt.VisCensus.begin(pzopt.VisCensus.P_MOVING); /* pzopt: devVisCensus */ this.renderMovingObjects(); pzopt.VisCensus.end(pzopt.VisCensus.P_MOVING); pzopt.HordeBatch.endPass(); /* pzopt: hordeBatch, the pass's last batch inside its GPU section */ pzopt.EntityShadow.devStats(false); pzopt.GpuSections.end(pzopt.HordeDraw.section(pzopt.EntityShadow.section(pzopt.CarGlass.section("moving")))); pzopt.HordeDraw.endMoving(); pzopt.GtAb.end(pzopt.GtAb.S_MOVING, pzoptMoving); // pzopt: devGtAlternate section timer
      }
      pzopt.CapsuleShadow.afterMoving(playerIndex); // pzopt: sunShadowSilhouette, the casters' shadows from their drawn shapes (after they are drawn)
      pzopt.Mirrors.afterMoving(); // pzopt: mirrors, the characters / vehicles through the reflectors' planes into the model layer
      SpriteRenderer.instance.endProfile(movingObjectsProbe);
      pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_water (water, attachments, flies, highlights)
      AbstractPerformanceProfileProbe var29 = water.profile();

      try {
         pzopt.Ssr.devDump(playerIndex, "water", false); // pzopt: reflections, dev frame dump
         pzopt.Ssr.beforeWater(playerIndex); // pzopt: reflections, this frame's camera for the water shader
         pzopt.GpuSections.begin("water"); /* pzopt: GPU section */ pzopt.VisCensus.begin(pzopt.VisCensus.P_WATER); /* pzopt: devVisCensus */ this.renderWater(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_WATER); pzopt.GpuSections.end("water");
         pzopt.Ssr.afterWater(); // pzopt: reflections
         pzopt.Ssr.devDump(playerIndex, "water", true); // pzopt: reflections, dev frame dump
         if (pzopt.HdrGlint.queueGlintOnly()) { // pzopt: HDR output, water + puddle glints after everything that can stand on them
            this.pzoptWaterOnly = true; // pzopt: HDR output, only the water shader draws in the glint-only pass
            this.renderWater(playerIndex); // pzopt: HDR output
            this.pzoptWaterOnly = false; // pzopt: HDR output
            this.renderPuddles(playerIndex); // pzopt: HDR output
            pzopt.BloodWet.queueGlint(); // pzopt: wet blood, its sun / sky / lamp glints
            pzopt.Glints.queueHdr(); // pzopt: glints on frost, snow and wet asphalt, past the 8-bit white
            pzopt.HdrGlint.queueOff(); // pzopt: HDR output
         }
      } catch (Throwable var26) {
         if (var29 != null) {
            try {
               var29.close();
            } catch (Throwable var17) {
               var26.addSuppressed(var17);
            }
         }

         throw var26;
      }

      if (var29 != null) {
         var29.close();
      }

      pzopt.GpuSections.begin("attach"); // pzopt: GPU section
      pzopt.VisCensus.begin(pzopt.VisCensus.P_ATTACH); /* pzopt: devVisCensus */ this.renderAnimatedAttachments(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_ATTACH); // pzopt
      pzopt.VisCensus.begin(pzopt.VisCensus.P_FLIES); /* pzopt: devVisCensus */ this.renderFlies(playerIndex); pzopt.VisCensus.end(pzopt.VisCensus.P_FLIES); // pzopt
      pzopt.AimRig.highlights(); // pzopt: harness aim rig
      FBORenderObjectHighlight.getInstance().render(playerIndex);
      pzopt.GpuSections.end("attach"); // pzopt: GPU section
      pzopt.GtAb.end(pzopt.GtAb.S_X_WATER, pzoptMapT); // pzopt
      pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_zloop (the per-level loop)
      IsoChunkMap chunkMap = IsoWorld.instance.currentCell.getChunkMap(playerIndex);

      if (pzopt.Config.DEV_STENCIL_PROBE) this.pzoptStencilProbe("b-zloop"); // pzopt: devStencilProbe
      pzopt.GpuSections.begin("zloop"); // pzopt: GPU section (per-level translucent / water / splashes / shadows)
      for (int z = chunkMap.minHeight; z <= chunkMap.maxHeight; z++) {
         SpriteRenderer.instance.beginProfile(translucentFloorObjectsProbe);
         AbstractPerformanceProfileProbe var33 = translucentFloor.profile();

         try {
            if (!pzopt.ResumeShot.noTranslucent) { // pzopt: resumeShot capture (floors, buildings): no translucent objects (per-frame trees)
            pzopt.GpuSections.begin("translucentFloor"); /* pzopt: GPU section */ pzopt.VisCensus.begin(pzopt.VisCensus.P_TL_FLOOR); /* pzopt: devVisCensus */ this.renderTranslucentFloorObjects(playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); pzopt.VisCensus.end(pzopt.VisCensus.P_TL_FLOOR); pzopt.GpuSections.end("translucentFloor");
            }
         } catch (Throwable var25) {
            if (var33 != null) {
               try {
                  var33.close();
               } catch (Throwable var16) {
                  var25.addSuppressed(var16);
               }
            }

            throw var25;
         }

         if (var33 != null) {
            var33.close();
         }

         SpriteRenderer.instance.endProfile(translucentFloorObjectsProbe);
         var33 = puddles.profile();

         try {
            pzopt.GpuSections.begin("puddles"); /* pzopt: GPU section */ this.renderPuddlesTranslucentFloorsOnly(playerIndex, z); pzopt.GpuSections.end("puddles");
         } catch (Throwable var24) {
            if (var33 != null) {
               try {
                  var33.close();
               } catch (Throwable var15) {
                  var24.addSuppressed(var15);
               }
            }

            throw var24;
         }

         if (var33 != null) {
            var33.close();
         }

         if (z == 0) {
            this.renderWaterShore(playerIndex);
         }

         String pzoptVs = pzopt.VisCull.section("splashes"); /* pzopt: mc-visible, the section split by the alternation phase */ pzopt.GpuSections.begin(pzoptVs); /* pzopt: GPU section */ pzopt.VisCensus.begin(pzopt.VisCensus.P_SPLASHES); /* pzopt: devVisCensus */ this.renderRainSplashes(playerIndex, z); pzopt.VisCensus.end(pzopt.VisCensus.P_SPLASHES); pzopt.GpuSections.end(pzoptVs);
         SpriteRenderer.instance.beginProfile(shadowsProbe);
         pzopt.GpuSections.begin("shadows"); // pzopt: GPU section
         pzopt.VisCensus.begin(pzopt.VisCensus.P_SHADOWS); /* pzopt: devVisCensus */ FBORenderShadows.getInstance().renderMain(z); pzopt.VisCensus.end(pzopt.VisCensus.P_SHADOWS); // pzopt
         pzopt.GpuSections.end("shadows"); // pzopt: GPU section
         SpriteRenderer.instance.endProfile(shadowsProbe);
         if (z == PZMath.fastfloor(IsoCamera.frameState.camCharacterZ)) {
            SpriteRenderer.instance.beginProfile(visibilityProbe);
            ProfileArea var36 = GameProfiler.getInstance().profile("Visibility");

            try {
               pzopt.GpuSections.begin(pzopt.GlModern.section(pzopt.Darkness.section(pzopt.VisCone.section("vispoly")), true)); // pzopt: GPU section (the vision cone: polygon + blur + screen pass; devDarkAlternate splits it by the remembered-places state, devGlAlternate by glDsa)
               long pzoptVp = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer
               VisibilityPolygon2.getInstance().renderMain(playerIndex);
               pzopt.GtAb.end(pzopt.GtAb.S_VISPOLY, pzoptVp); // pzopt
               pzopt.GpuSections.end(pzopt.GlModern.section(pzopt.Darkness.section(pzopt.VisCone.section("vispoly")), true)); // pzopt: GPU section
            } catch (Throwable var23) {
               if (var36 != null) {
                  try {
                     var36.close();
                  } catch (Throwable var15) {
                     var23.addSuppressed(var15);
                  }
               }

               throw var23;
            }

            if (var36 != null) {
               var36.close();
            }

            SpriteRenderer.instance.endProfile(visibilityProbe);
         }

         WorldMarkers.instance.renderGridSquareMarkers(z);
         this.renderTranslucentOnly = true;
         IsoMarkers.instance.renderIsoMarkers(z, playerIndex);
         this.renderTranslucentOnly = false;
         SpriteRenderer.instance.beginProfile(translucentObjectsProbe);
         var33 = translucentNonFloor.profile();

         try {
            if (!pzopt.ResumeShot.noTranslucent) { // pzopt: resumeShot capture (floors, buildings): no translucent objects (per-frame trees)
            String pzoptTs = pzopt.Config.DEV_TREE_PASS_CYCLE.length == 0 ? "translucent" : "translucent.m" + FBORenderTrees.pzoptPassMaskNow(); pzopt.GpuSections.begin(pzoptTs); /* pzopt: GPU section (devTreePassCycle tags it with the pass mask) */ pzopt.VisCensus.begin(pzopt.VisCensus.P_TL); /* pzopt: devVisCensus */ this.renderTranslucentObjects(playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); pzopt.VisCensus.end(pzopt.VisCensus.P_TL); pzopt.GpuSections.end(pzoptTs);
            }
         } catch (Throwable var22) {
            if (var33 != null) {
               try {
                  var33.close();
               } catch (Throwable var13) {
                  var22.addSuppressed(var13);
               }
            }

            throw var22;
         }

         if (var33 != null) {
            var33.close();
         }

         SpriteRenderer.instance.endProfile(translucentObjectsProbe);
         pzopt.Mirrors.afterTranslucent(); // pzopt: mirrors, the reflections over the panes this level drew
      }

      pzopt.TileRecord.endFrame(); // pzopt: tileRecordAsync, a level the loop did not pass leaves nothing recording
      pzopt.Glints.endFrame(); // pzopt: glints, the worker's glint list finished before the frame is handed over
      if (pzopt.LoopAb.L1 || pzopt.LoopAb.L23) pzopt.PassIndex.end(); // pzopt: loops=L1, L23
      if (pzopt.LoopAb.B53) pzopt.TranslucentIndex.end(); // pzopt: loops=B53
      FBORenderShadows.getInstance().endRender();
      pzopt.Mirrors.afterLevels(); // pzopt: mirrors, mirrorsCompositeOnce: every level's panes in one composite
      pzopt.Liquid.queueGlass(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); // pzopt: liquidGlass, the rain on the windows that were drawn
      pzopt.RealTrees.end(playerIndex); // pzopt: realTrees, the see-through parts of the trees over all that stands behind them
      pzopt.Liquid.queueParticles(playerIndex); // pzopt: liquidBlood, what is in the air
      pzopt.GlassShatter.draw(playerIndex); // pzopt: glassShatter, the flying pieces of the windows that broke
      pzopt.GpuSections.end("zloop"); // pzopt: GPU section
      pzopt.KeepPicture.afterWorld(); // pzopt: keepPicture, dev probe
      pzopt.GtAb.end(pzopt.GtAb.S_X_ZLOOP, pzoptMapT); // pzopt
      pzoptMapT = pzopt.GtAb.begin(); // pzopt: devFrameSections, x_tail (fog, outlines, the rest of the tile render)
      if (DebugOptions.instance.weather.showUsablePuddles.getValue()) {
         this.renderPuddleDebug(playerIndex);
      }

      AbstractPerformanceProfileProbe var32 = fog.profile();

      try {
         pzopt.AmdSafe.shareBegin(); // pzopt: amdDepthCopy, one scene depth copy for the late group below
         pzopt.OccludedOutline.finish(playerIndex); // pzopt: occluded outlines, the atlas zombies' hidden parts and the contour, after every occluder, before the fog
         pzopt.CapsuleShadow.beforeFog(playerIndex); // pzopt: sunShadowPassLate, the casters' shadows, their depth read beside the god rays' and the fog's
         pzopt.GodRays.queue(playerIndex); // pzopt: god rays, this frame's light, volume updates and screen mapping (the scene depth is complete here)
         this.renderFog(playerIndex);
         pzopt.AmdSafe.shareEnd(); // pzopt: amdDepthCopy, the group's copy is done
      } catch (Throwable var20) {
         if (var32 != null) {
            try {
               var32.close();
            } catch (Throwable var12) {
               var20.addSuppressed(var12);
            }
         }

         throw var20;
      }

      if (var32 != null) {
         var32.close();
      }

      FBORenderObjectOutline.getInstance().render(playerIndex);
      pzopt.GtAb.end(pzopt.GtAb.S_X_TAIL, pzoptMapT); // pzopt
   }

   // pzopt: bakeRecordParallel (pzopt.BakeRecord): the frame's bakes recorded on the frame workers
   private final FBORenderCell.PzoptBakeCell pzoptBakeCell = new FBORenderCell.PzoptBakeCell(); // pzopt
   private final FBORenderCell.PzoptBakeCell pzoptBakeDeferred = this.pzoptBakeCell; // pzopt

   /** pzopt: bakeRecordParallel, the cell's side of a unit (a named class: an anonymous one would renumber the stock FBORenderCell$1). */
   private final class PzoptBakeCell implements pzopt.BakeRecord.Cell, pzopt.DrawRecorder.Deferred { // pzopt
      @Override // pzopt
      public void bakeInfo(pzopt.BakeRecord.Unit u) { // pzopt: the render-info pass on the unit's thread, into its own lists
         FBORenderCell.this.pzoptBakeInfo(u.chunk, u.level, u.playerIndex, u.chunk.getRenderLevels(u.playerIndex), u.shadow, u.solid, u.shaded, u.veg, u.minus); // pzopt
      } // pzopt

      @Override // pzopt
      public void bakeDraw(pzopt.BakeRecord.Unit u) { // pzopt
         FBORenderCell.this.pzoptBakeFloors(u.chunk, u.level, u.solid); // pzopt
         FBORenderCell.this.pzoptBakeObjects(u.chunk, u.level, u.playerIndex, u.veg, u.minus); // pzopt
      } // pzopt

      @Override // pzopt
      public void bakeDeferred(int kind, Object a, Object b) { // pzopt
         FBORenderCell.this.pzoptBakeDeferredDraw(kind, a, b); // pzopt
      } // pzopt

      @Override // pzopt
      public void run(int kind, Object a, Object b) { // pzopt
         FBORenderCell.this.pzoptBakeDeferredDraw(kind, a, b); // pzopt
      } // pzopt

      @Override // pzopt
      public void flushTrees() { // pzopt: a bake's tree batch has no flush points (drawn once at the end of its object pass)
      } // pzopt
   } // pzopt

   /** pzopt: bakeRecordParallel, a draw a recording thread left to the game thread, at its place in the stream. */
   private void pzoptBakeDeferredDraw(int kind, Object a, Object b) { // pzopt
      if ((kind == pzopt.BakeRecord.DEFER_FLOOR || kind == pzopt.BakeRecord.DEFER_OBJECT) && ((IsoObject)a).sprite != null && !((IsoObject)a).sprite.pzoptRoofKnown()) { // pzopt
         ((IsoObject)a).sprite.getRoofProperties(); // pzopt: the sprite's lazy roof init here on the game thread, so its next bake can record it
      } // pzopt
      switch (kind) { // pzopt
         case pzopt.BakeRecord.DEFER_FLOOR: // pzopt
            this.renderFloor((IsoObject)a); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_OBJECT: // pzopt
            this.renderMinusFloor((IsoObject)a); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_CORPSES: // pzopt
            this.renderCorpses((IsoGridSquare)a, (IsoGridSquare)b, true); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_ITEMS: // pzopt
            this.renderWorldInventoryObjects((IsoGridSquare)a, (IsoGridSquare)b, true); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_SNOW: // pzopt
            this.pzoptBakeSnow((IsoChunk)a, (Integer)b); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_BLOOD: // pzopt
            this.pzoptBakeBlood((IsoChunk)a, (Integer)b); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_TREES_BEGIN: // pzopt
            this.pzoptBakeTreesBegin(); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_TREES_END: // pzopt
            this.pzoptBakeTreesEnd(); // pzopt
            break; // pzopt
         case pzopt.BakeRecord.DEFER_GROUND: // pzopt: ground and grass, the floor passes at their place in the stream
            pzopt.GroundBake.floorPasses((IsoChunk)a, (Integer)b, IsoCamera.frameState.playerIndex); // pzopt
            break; // pzopt
         default: // pzopt
            break; // pzopt
      } // pzopt
   } // pzopt

   /**
    * pzopt: bakeRecordParallel, game thread right before the chunk loop: the levels that bake this frame, predicted as
    * renderOneLevel decides them on the scheduler's path (on screen, not occluded, dirty, the group's lowest level granted;
    * an upper level when its group bakes and it is dirty), their textures as beginRenderChunkLevel would take them, their
    * render-info pass into the unit's lists, then the units to the workers. A wrong guess costs nothing but the work: a
    * level baking without a unit takes the stock path, a unit not taken is dropped.
    */
   private void pzoptBakePrePass(int playerIndex) { // pzopt
      // pzopt: made before performRenderTiles: its scheduler / zoom-flood decision and the delayed-loading invalidation as
      // performRenderTiles is about to take them (same inputs, nothing written here)
      float pzoptZoomNow = Core.getInstance().getZoom(playerIndex); // pzopt
      boolean pzoptFlood = pzoptZoomRetain && this.pzoptLastZoom[playerIndex] > 0.0F // pzopt
         && (pzoptZoomNow != this.pzoptLastZoom[playerIndex] || this.pzoptZoomDeferredThisFrame > 0); // pzopt
      boolean pzoptSched = this.pzoptSchedPlanned && !pzoptFlood; // pzopt
      boolean pzoptDelayed = this.delayedLoadingTimerMs != 0L && this.delayedLoadingTimerMs <= this.currentTimeMillis; // pzopt
      if (!pzopt.BakeRecord.active() || !pzoptSched || pzoptDelayed || pzopt.ResumeShot.capturing || pzopt.ResumeShot.floorOnly // pzopt
            || DebugOptions.instance.delayObjectRender.getValue() || PerformanceSettings.puddlesQuality == 2 || !pzoptTreePassActive() // pzopt
            || pzopt.Config.BAKE_TIME_GUARD_PCT > 0) { // pzopt
         return; // pzopt
      } // pzopt
      FBORenderCell.PerPlayerData pd = this.perPlayerData[playerIndex]; // pzopt
      boolean occl = FBORenderOcclusion.getInstance().enabled; // pzopt
      if (occl && pd.occlusionChanged && !this.pzoptCountsPrecomputed) { // pzopt
         return; // pzopt: the loop recounts occlusion level by level: no guess
      } // pzopt
      long t0 = System.nanoTime(); // pzopt
      float zoom = Core.getInstance().getZoom(playerIndex); // pzopt
      pzopt.BakeScheduler sched = pzopt.BakeScheduler.get(playerIndex); // pzopt
      // pzopt: the render mode performRenderTiles sets first, set here already: the recording threads start before it, and code
      // a recording thread runs may read the cell's flags directly (the previous frame's translucent pass left them on)
      this.renderAnimatedAttachments = false; // pzopt
      this.renderTranslucentOnly = false; // pzopt
      this.renderWindowFrameOutline = false; // pzopt
      pzopt.BakeRecord.begin(this.pzoptBakeCell); // pzopt
      pzopt.BakeTrace.begin(); // pzopt: devBakeRecordTrace, a checked frame's refreshes and draws from here to the chunk loop's end
      pzopt.BakeTrace.gamePhase = 'P'; // pzopt
      pzopt.BakeRecord.prewake(); // pzopt: bakeRecordPrewake, the recording lanes wake while the levels are predicted
      for (int i = 0; i < pd.onScreenChunks.size(); i++) { // pzopt
         IsoChunk c = pd.onScreenChunks.get(i); // pzopt
         pzopt.BakeRecord.loopChunk(c, i); // pzopt: (gtw-record) the chunk loop's order, for the N / W neighbour light
         if (c == null || !c.IsOnScreen(true) || c.lightingNeverDone[playerIndex]) { // pzopt
            continue; // pzopt
         } // pzopt
         FBORenderLevels rl = c.getRenderLevels(playerIndex); // pzopt
         boolean groupBakes = false; // pzopt
         for (int z = c.minLevel; z <= c.maxLevel; z++) { // pzopt
            int min = rl.getMinLevel(z); // pzopt
            if (z == min) { // pzopt
               groupBakes = false; // pzopt
            } // pzopt
            if (!rl.isOnScreen(z)) { // pzopt
               continue; // pzopt
            } // pzopt
            if (occl && rl.getRenderedSquaresCount(z) == 0) { // pzopt
               continue; // pzopt
            } // pzopt
            if (z == min) { // pzopt
               if (!rl.isDirty(z, zoom) || !sched.peek(c, z)) { // pzopt
                  continue; // pzopt
               } // pzopt
               if (pzopt.EmptyLevels.ON && this.pzoptEmptyLevel(c, rl, z, playerIndex, zoom)) { // pzopt: emptyLevelSkip
                  continue; // pzopt
               } // pzopt
               groupBakes = true; // pzopt
            } else if (!groupBakes || !rl.isDirty(z, zoom)) { // pzopt
               continue; // pzopt
            } // pzopt
            FBORenderChunk rc = rl.getOrCreateFBOForLevel(z, zoom); // pzopt: as beginRenderChunkLevel takes it
            float xoff = rc.w / 2.0F; // pzopt: FBORenderChunkManager.beginRenderChunkLevel's offsets
            float yoff = (rc.getTopLevel() - rc.getMinLevel() + 1) * FBORenderChunk.PIXELS_PER_LEVEL; // pzopt
            yoff += rc.getMinLevel() * FBORenderChunk.PIXELS_PER_LEVEL; // pzopt
            yoff += FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel()); // pzopt
            pzopt.BakeRecord.add(c, z, rc, xoff, yoff, playerIndex); // pzopt: its render-info pass runs on the unit's thread (gtw-record: its N / W neighbour squares' light is refreshed by its own draws, at the stock place: BakeRecord.awaitNeighbourLight)
         } // pzopt
      } // pzopt
      pzopt.BakeRecord.prepNanos += System.nanoTime() - t0; // pzopt
      pzopt.BakeTrace.gamePhase = 'G'; // pzopt
      pzopt.BakeRecord.dispatch(); // pzopt
   } // pzopt

   /** pzopt: bakeRecordParallel, renderOneLevel at the bake of a recorded level: its list spliced (devBakeRecordCheck: the stock draw first, rolled back, compared). */
   private void pzoptBakeSplice(pzopt.BakeRecord.Unit u) { // pzopt
      pzopt.BakeRecord.Check check = null; // pzopt
      if (pzopt.BakeRecord.checkFrame()) { // pzopt
         pzopt.BakeRecord.checkGateClose(); // pzopt: (gtw-record) no worker records while the re-runs below change and put back what they read
         pzopt.BakeTrace.gamePhase = 'I'; // pzopt: devBakeRecordTrace
         this.pzoptBakeInfoCheck(u); // pzopt: the worker's render info against the info pass run here, at the stock time
         pzopt.BakeTrace.gamePhase = 'S'; // pzopt
         check = pzopt.BakeRecord.Check.begin(u); // pzopt
         this.pzoptBakeFloors(u.chunk, u.level, u.solid); // pzopt: the stock draw on the game thread
         this.pzoptBakeObjects(u.chunk, u.level, u.playerIndex, u.veg, u.minus); // pzopt
         check.rollBack(u); // pzopt
         pzopt.BakeRecord.checkGateOpen(); // pzopt
         pzopt.BakeTrace.gamePhase = 'G'; // pzopt
      } // pzopt
      pzopt.BakeRecord.splice(u, this.pzoptBakeDeferred); // pzopt
      if (check != null) { // pzopt
         check.compare(u); // pzopt
      } // pzopt
   } // pzopt

   /**
    * pzopt: devBakeRecordCheck, the render info a unit's info pass gave its level's objects (on a worker, ahead of the chunk
    * loop) against calculateObjectRenderInfo at the stock time (here, at the level's bake): layer and target alpha per object,
    * whether the square rendered. Everything it writes is put back.
    */
   private void pzoptBakeInfoCheck(pzopt.BakeRecord.Unit u) { // pzopt
      int playerIndex = u.playerIndex; // pzopt
      ChunkLevelData levelData = u.chunk.getCutawayDataForLevel(u.level); // pzopt
      IsoGridSquare[] squares = u.chunk.squares[u.chunk.squaresIndexOfLevel(u.level)]; // pzopt
      int bad = 0; // pzopt
      String first = null; // pzopt
      for (int i = 0; i < squares.length; i++) { // pzopt
         IsoGridSquare square = squares[i]; // pzopt
         if (square == null) { // pzopt
            continue; // pzopt
         } // pzopt
         boolean rendered = levelData.shouldRenderSquare(playerIndex, square) && !pzoptIsOccluded(square.x, square.y, square.z); // pzopt
         List<IsoObject> objects = square.getObjects(); // pzopt
         int numObjects = square.getObjects().size(); // pzopt
         for (int j = 0; j < numObjects; j++) { // pzopt
            IsoObject object = objects.get(j); // pzopt
            ObjectRenderInfo ri = object.getRenderInfo(playerIndex); // pzopt
            ObjectRenderLayer layer = ri.layer; // pzopt
            float target = ri.targetAlpha, renderAlpha = ri.renderAlpha, w = ri.renderWidth, h = ri.renderHeight; // pzopt
            boolean cutaway = ri.cutaway, outline = ri.cutawayOutline; // pzopt
            float alpha = object.getAlpha(playerIndex), objTarget = object.getTargetAlpha(playerIndex); // pzopt
            ObjectRenderLayer wantLayer = ObjectRenderLayer.None; // pzopt
            float wantTarget = 0.0F; // pzopt
            if (rendered) { // pzopt
               object.setAlpha(playerIndex, pzopt.BakeRecord.infoAlphaBefore(object, alpha)); // pzopt: (gtw-record) the alpha before the worker's info pass set it (stock's info pass reads it first)
               this.calculateObjectRenderInfo(playerIndex, square, object); // pzopt
               wantLayer = ri.layer; // pzopt
               wantTarget = ri.targetAlpha; // pzopt
            } // pzopt
            if ((wantLayer != layer || wantTarget != target) && layer == ObjectRenderLayer.MinusFloor && wantLayer == ObjectRenderLayer.Translucent // pzopt
                  && object.sprite != null && pzopt.FloorDecals.onFloor(object.sprite)) { // pzopt
               pzopt.BakeRecord.infoPuddleDecals++; // pzopt: the info pass's first shouldRender of the frame said no puddle, this later call yes (stock's own info pass makes that first call)
            } else // pzopt
            if (wantLayer != layer || wantTarget != target) { // pzopt
               bad++; // pzopt
               if (first == null) { // pzopt
                  first = object.getClass().getSimpleName() + " " + (object.sprite == null ? "-" : object.sprite.name) + " at " + square.x + "," + square.y + "," + square.z // pzopt
                     + ": worker " + layer + "/" + target + " stock " + wantLayer + "/" + wantTarget; // pzopt
               } // pzopt
            } // pzopt
            ri.layer = layer; // pzopt
            ri.targetAlpha = target; // pzopt
            ri.renderAlpha = renderAlpha; // pzopt
            ri.renderWidth = w; // pzopt
            ri.renderHeight = h; // pzopt
            ri.cutaway = cutaway; // pzopt
            ri.cutawayOutline = outline; // pzopt
            object.setAlpha(playerIndex, alpha); // pzopt
            object.setTargetAlpha(playerIndex, objTarget); // pzopt
         } // pzopt
      } // pzopt
      pzopt.BakeRecord.infoChecked(u, bad, first); // pzopt
   } // pzopt

   private void renderOneChunk(
      IsoChunk c, int playerIndex, long currentTimeMillis, Shader floorRenderShader, Shader wallRenderShader
   ) {
      if (c != null && c.IsOnScreen(true)) {
         if (!c.lightingNeverDone[playerIndex]) {
            FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
            renderLevels.prevMinZ = c.minLevel;
            renderLevels.prevMaxZ = c.maxLevel;

            for (int zza = c.minLevel; zza <= c.maxLevel; zza++) {
               AbstractPerformanceProfileProbe var9 = renderOneChunkLevel.profile();

               try {
                  long pzoptBloodT0 = pzopt.BloodProbe.ON ? System.nanoTime() : 0L; // pzopt: blood probe, bake time by dirty flags
                  if (pzopt.BakeLog.ON) pzopt.BakeLog.levelBegin(); // pzopt: bake timing
                  this.renderOneLevel(c, zza, playerIndex, currentTimeMillis, floorRenderShader, wallRenderShader);
                  if (pzopt.BakeLog.ON) pzopt.BakeLog.levelEnd(c, zza); // pzopt: bake timing
                  if (pzopt.BloodProbe.ON) pzopt.BloodProbe.levelDone(pzoptBloodT0); // pzopt: blood probe
               } catch (Throwable var14) {
                  if (var9 != null) {
                     try {
                        var9.close();
                     } catch (Throwable var12) {
                        var14.addSuppressed(var12);
                     }
                  }

                  throw var14;
               }

               if (var9 != null) {
                  var9.close();
               }

               if (DebugOptions.instance.fboRenderChunk.renderWallLines.getValue() && zza == PZMath.fastfloor(IsoCamera.frameState.camCharacterZ)) {
                  c.getCutawayData().debugRender(zza);
               }
            }

            IndieGL.glDepthMask(false);
            IndieGL.glDepthFunc(519);
         }
      }
   }

   /** pzopt: bakeRecordParallel, stock renderOneLevel's render-info pass of a baking level (moved here unchanged: the game thread
    * runs it into IsoCell's lists as stock, or ahead of the chunk loop into a recorded unit's own lists). */

   private void pzoptBr17_pzoptBakeInfo(IsoChunk c, int level, int playerIndex, FBORenderLevels renderLevels, java.util.ArrayList<IsoGridSquare> shadowSquares, // pzopt: B17, the debug option read once a level
         java.util.ArrayList<IsoGridSquare> solidFloor, java.util.ArrayList<IsoGridSquare> shadedFloor, java.util.ArrayList<IsoGridSquare> vegetationCorpses, // pzopt
         java.util.ArrayList<IsoGridSquare> minusFloorCharacters) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
      shadowSquares.clear(); // pzopt
      boolean pzoptBr17Items = !DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue(); // pzopt: B17
      solidFloor.clear(); // pzopt
      shadedFloor.clear(); // pzopt
      vegetationCorpses.clear(); // pzopt
      minusFloorCharacters.clear(); // pzopt
      AbstractPerformanceProfileProbe var17 = calculateRenderInfo.profile(); // pzopt

      try { // pzopt
         if (level == renderLevels.getMinLevel(level)) { // pzopt
            renderLevels.clearCachedSquares(level); // pzopt
            pzopt.PuddleCache.invalidate(c, level); c.pzoptTlGen++; // pzopt: the puddle square list is rebuilt below
         } else if (pzoptKeepPerFrameLists()) { // pzopt: an upper level rebuilt without its group's lower level
            pzoptDropLevelSquares(renderLevels, level); // pzopt: drops its own entries first (see pzoptDropLevelSquares)
            pzopt.PuddleCache.invalidate(c, level); c.pzoptTlGen++; // pzopt
         } // pzopt

         if (level == 0) { // pzopt
            renderLevels.treeSquares.clear(); // pzopt
            c.pzoptTreesQuiet = 0; // pzopt: loops=L10
         } // pzopt

         ChunkLevelData levelData = c.getCutawayDataForLevel(level); // pzopt
         IsoGridSquare[] squares = c.squares[c.squaresIndexOfLevel(level)]; // pzopt

         for (int i = 0; i < squares.length; i++) { // pzopt
            IsoGridSquare square = squares[i]; // pzopt
            if (levelData.shouldRenderSquare(playerIndex, square) && !pzoptIsOccluded(square.x, square.y, square.z)) { // pzopt: bakeRecordParallel, no shared testValue (render-info passes run on several threads)
               if (!square.getObjects().isEmpty()) { // pzopt
                  square.flattenGrassEtc = false; // pzopt
                  ProfileArea squarex = profiler.profile("Calculate"); // pzopt

                  try { // pzopt
                     this.calculateObjectRenderInfo(square); // pzopt
                  } catch (Throwable var47) { // pzopt
                     if (squarex != null) { // pzopt
                        try { // pzopt
                           squarex.close(); // pzopt
                        } catch (Throwable var44) { // pzopt
                           var47.addSuppressed(var44); // pzopt
                        } // pzopt
                     } // pzopt

                     throw var47; // pzopt
                  } // pzopt

                  if (squarex != null) { // pzopt
                     squarex.close(); // pzopt
                  } // pzopt

                  int flags = 0; // pzopt
                  boolean bHasTranslucentFloor = false; // pzopt
                  boolean bHasTranslucentNonFloor = false; // pzopt
                  boolean bHasAttachedSpritesOnWater = false; // pzopt
                  boolean bHasAnimatedAttachments = false; // pzopt
                  boolean bHasItems = false; // pzopt
                  List<IsoObject> objects = square.getObjects(); // pzopt
                  int numObjects = square.getObjects().size(); // pzopt

                  for (int j = 0; j < numObjects; j++) { // pzopt
                     IsoObject object = objects.get(j); // pzopt
                     ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
                     switch (renderInfo.layer) { // pzopt
                        case Floor: // pzopt
                           flags |= 1; // pzopt
                           break; // pzopt
                        case Vegetation: // pzopt
                           flags |= 2; // pzopt
                           break; // pzopt
                        case MinusFloor: // pzopt
                           flags |= 4; // pzopt
                           break; // pzopt
                        case MinusFloorSE: // pzopt
                           flags |= 4; // pzopt
                           break; // pzopt
                        case WorldInventoryObject: // pzopt
                           flags |= 4; // pzopt
                           break; // pzopt
                        case Translucent: // pzopt
                        case TranslucentSE: // pzopt
                           bHasTranslucentNonFloor = true; // pzopt
                           break; // pzopt
                        case TranslucentFloor: // pzopt
                           bHasTranslucentFloor = true; // pzopt
                     } // pzopt

                     if (renderInfo.layer == ObjectRenderLayer.None // pzopt
                        && object.sprite != null // pzopt
                        && object.sprite.getProperties().has(IsoFlagType.water) // pzopt
                        && object.getAttachedAnimSprite() != null // pzopt
                        && !object.getAttachedAnimSprite().isEmpty()) { // pzopt
                        bHasAttachedSpritesOnWater = true; // pzopt
                     } // pzopt

                     bHasAnimatedAttachments |= object.hasAnimatedAttachments(); // pzopt
                     bHasAnimatedAttachments |= pzopt.RealTrees.hasVine(object); // pzopt: realVines, a wall's vines are models, handed over in the animated-attachments pass
                     bHasAnimatedAttachments |= pzopt.Mirrors.attachedMirror(object) != null; // pzopt: mirrors, a wall's mirror overlay is captured in the animated-attachments pass
                     if (pzoptBr17Items) { // pzopt: B17
                        bHasItems |= object instanceof IsoWorldInventoryObject; // pzopt
                     } // pzopt
                  } // pzopt

                  if (bHasAnimatedAttachments) { // pzopt
                     renderLevels.getCachedSquares_AnimatedAttachments(level).add(square); // pzopt
                  } // pzopt

                  if (!square.getStaticMovingObjects().isEmpty()) { // pzopt
                     renderLevels.getCachedSquares_Corpses(level).add(square); // pzopt
                  } // pzopt

                  if (square.hasFlies()) { // pzopt
                     renderLevels.getCachedSquares_Flies(level).add(square); // pzopt
                  } // pzopt

                  if (bHasItems) { // pzopt
                     renderLevels.getCachedSquares_Items(level).add(square); // pzopt
                  } // pzopt

                  ProfileArea var85 = profiler.profile("Puddles"); // pzopt

                  try { // pzopt
                     if (square.getPuddles() != null && square.getPuddles().shouldRender()) { // pzopt
                        renderLevels.getCachedSquares_Puddles(level).add(square); // pzopt
                     } // pzopt
                  } catch (Throwable var54) { // pzopt
                     if (var85 != null) { // pzopt
                        try { // pzopt
                           var85.close(); // pzopt
                        } catch (Throwable var43) { // pzopt
                           var54.addSuppressed(var43); // pzopt
                        } // pzopt
                     } // pzopt

                     throw var54; // pzopt
                  } // pzopt

                  if (var85 != null) { // pzopt
                     var85.close(); // pzopt
                  } // pzopt

                  if (bHasTranslucentFloor) { // pzopt
                     renderLevels.getCachedSquares_TranslucentFloor(level).add(square); // pzopt
                  } // pzopt

                  if (bHasTranslucentNonFloor) { // pzopt
                     renderLevels.getCachedSquares_TranslucentNonFloor(level).add(square); // pzopt
                  } // pzopt

                  if (!square.getStaticMovingObjects().isEmpty()) { // pzopt
                     int var74 = flags | 2; // pzopt
                     flags = var74 | 16; // pzopt
                     if (square.HasStairs()) { // pzopt
                        flags |= 4; // pzopt
                     } // pzopt
                  } // pzopt

                  if (!square.getWorldObjects().isEmpty()) { // pzopt
                     flags |= 2; // pzopt
                  } // pzopt

                  for (int m = 0; m < square.getMovingObjects().size(); m++) { // pzopt
                     IsoMovingObject mov = (IsoMovingObject)square.getMovingObjects().get(m); // pzopt
                     boolean bOnFloor = mov.isOnFloor(); // pzopt
                     if (bOnFloor && mov instanceof IsoZombie zombie) { // pzopt
                        bOnFloor = zombie.isProne(); // pzopt
                        if (!BaseVehicle.renderToTexture) { // pzopt
                           bOnFloor = false; // pzopt
                        } // pzopt
                     } // pzopt

                     int var75; // pzopt
                     if (bOnFloor) { // pzopt
                        var75 = flags | 2; // pzopt
                     } else { // pzopt
                        var75 = flags | 4; // pzopt
                     } // pzopt

                     flags = var75 | 16; // pzopt
                  } // pzopt

                  if (square.hasFlies()) { // pzopt
                     flags |= 4; // pzopt
                  } // pzopt

                  if ((flags & 1) != 0) { // pzopt
                     solidFloor.add(square); // pzopt
                  } // pzopt

                  if ((flags & 8) != 0) { // pzopt
                     shadedFloor.add(square); // pzopt
                  } // pzopt

                  if ((flags & 2) != 0) { // pzopt
                     vegetationCorpses.add(square); // pzopt
                  } // pzopt

                  if ((flags & 4) != 0) { // pzopt
                     minusFloorCharacters.add(square); // pzopt
                  } // pzopt

                  if ((flags & 16) != 0) { // pzopt
                     shadowSquares.add(square); // pzopt
                  } // pzopt

                  if (level == 0 && square.has(IsoObjectType.tree)) { // pzopt
                     renderLevels.treeSquares.add(square); // pzopt
                  } // pzopt

                  if (square.getWater() != null && square.getWater().hasWater()) { // pzopt
                     renderLevels.getCachedSquares_Water(level).add(square); // pzopt
                  } // pzopt

                  if (square.getWater() != null && square.getWater().isbShore() && IsoWater.getInstance().getShaderEnable()) { // pzopt
                     renderLevels.getCachedSquares_WaterShore(level).add(square); // pzopt
                  } // pzopt

                  if (bHasAttachedSpritesOnWater) { // pzopt
                     renderLevels.getCachedSquares_WaterAttach(level).add(square); // pzopt
                  } // pzopt
               } // pzopt
            } else { // pzopt
               this.setNotRendered(square); // pzopt
            } // pzopt
         } // pzopt
      } catch (Throwable var55) { // pzopt
         if (var17 != null) { // pzopt
            try { // pzopt
               var17.close(); // pzopt
            } catch (Throwable var42) { // pzopt
               var55.addSuppressed(var42); // pzopt
            } // pzopt
         } // pzopt

         throw var55; // pzopt
      } // pzopt

      if (var17 != null) { // pzopt
         var17.close(); // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBakeInfo(IsoChunk c, int level, int playerIndex, FBORenderLevels renderLevels, java.util.ArrayList<IsoGridSquare> shadowSquares, // pzopt
         java.util.ArrayList<IsoGridSquare> solidFloor, java.util.ArrayList<IsoGridSquare> shadedFloor, java.util.ArrayList<IsoGridSquare> vegetationCorpses, // pzopt
         java.util.ArrayList<IsoGridSquare> minusFloorCharacters) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
      shadowSquares.clear();
      solidFloor.clear();
      shadedFloor.clear();
      vegetationCorpses.clear();
      minusFloorCharacters.clear();
      AbstractPerformanceProfileProbe var17 = calculateRenderInfo.profile();

      try {
         if (level == renderLevels.getMinLevel(level)) {
            renderLevels.clearCachedSquares(level);
            pzopt.PuddleCache.invalidate(c, level); c.pzoptTlGen++; // pzopt: the puddle square list is rebuilt below
         } else if (pzoptKeepPerFrameLists()) { // pzopt: an upper level rebuilt without its group's lower level
            pzoptDropLevelSquares(renderLevels, level); // pzopt: drops its own entries first (see pzoptDropLevelSquares)
            pzopt.PuddleCache.invalidate(c, level); c.pzoptTlGen++; // pzopt
         }

         if (level == 0) {
            renderLevels.treeSquares.clear();
            if (pzopt.LoopAb.L10) c.pzoptTreesQuiet = 0; // pzopt: loops=L10
         }

         ChunkLevelData levelData = c.getCutawayDataForLevel(level);
         IsoGridSquare[] squares = c.squares[c.squaresIndexOfLevel(level)];

         for (int i = 0; i < squares.length; i++) {
            IsoGridSquare square = squares[i];
            if (levelData.shouldRenderSquare(playerIndex, square) && !pzoptIsOccluded(square.x, square.y, square.z)) { // pzopt: bakeRecordParallel, no shared testValue (render-info passes run on several threads)
               if (!square.getObjects().isEmpty()) {
                  square.flattenGrassEtc = false;
                  ProfileArea squarex = profiler.profile("Calculate");

                  try {
                     this.calculateObjectRenderInfo(square);
                  } catch (Throwable var47) {
                     if (squarex != null) {
                        try {
                           squarex.close();
                        } catch (Throwable var44) {
                           var47.addSuppressed(var44);
                        }
                     }

                     throw var47;
                  }

                  if (squarex != null) {
                     squarex.close();
                  }

                  int flags = 0;
                  boolean bHasTranslucentFloor = false;
                  boolean bHasTranslucentNonFloor = false;
                  boolean bHasAttachedSpritesOnWater = false;
                  boolean bHasAnimatedAttachments = false;
                  boolean bHasItems = false;
                  List<IsoObject> objects = square.getObjects();
                  int numObjects = square.getObjects().size();

                  for (int j = 0; j < numObjects; j++) {
                     IsoObject object = objects.get(j);
                     ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
                     switch (renderInfo.layer) {
                        case Floor:
                           flags |= 1;
                           break;
                        case Vegetation:
                           flags |= 2;
                           break;
                        case MinusFloor:
                           flags |= 4;
                           break;
                        case MinusFloorSE:
                           flags |= 4;
                           break;
                        case WorldInventoryObject:
                           flags |= 4;
                           break;
                        case Translucent:
                        case TranslucentSE:
                           bHasTranslucentNonFloor = true;
                           break;
                        case TranslucentFloor:
                           bHasTranslucentFloor = true;
                     }

                     if (renderInfo.layer == ObjectRenderLayer.None
                        && object.sprite != null
                        && object.sprite.getProperties().has(IsoFlagType.water)
                        && object.getAttachedAnimSprite() != null
                        && !object.getAttachedAnimSprite().isEmpty()) {
                        bHasAttachedSpritesOnWater = true;
                     }

                     bHasAnimatedAttachments |= object.hasAnimatedAttachments();
                     bHasAnimatedAttachments |= pzopt.RealTrees.hasVine(object); // pzopt: realVines, a wall's vines are models, handed over in the animated-attachments pass
                     bHasAnimatedAttachments |= pzopt.Mirrors.attachedMirror(object) != null; // pzopt: mirrors, a wall's mirror overlay is captured in the animated-attachments pass
                     if (!DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue()) {
                        bHasItems |= object instanceof IsoWorldInventoryObject;
                     }
                  }

                  if (bHasAnimatedAttachments) {
                     renderLevels.getCachedSquares_AnimatedAttachments(level).add(square);
                  }

                  if (!square.getStaticMovingObjects().isEmpty()) {
                     renderLevels.getCachedSquares_Corpses(level).add(square);
                  }

                  if (square.hasFlies()) {
                     renderLevels.getCachedSquares_Flies(level).add(square);
                  }

                  if (bHasItems) {
                     renderLevels.getCachedSquares_Items(level).add(square);
                  }

                  ProfileArea var85 = profiler.profile("Puddles");

                  try {
                     if (square.getPuddles() != null && square.getPuddles().shouldRender()) {
                        renderLevels.getCachedSquares_Puddles(level).add(square);
                     }
                  } catch (Throwable var54) {
                     if (var85 != null) {
                        try {
                           var85.close();
                        } catch (Throwable var43) {
                           var54.addSuppressed(var43);
                        }
                     }

                     throw var54;
                  }

                  if (var85 != null) {
                     var85.close();
                  }

                  if (bHasTranslucentFloor) {
                     renderLevels.getCachedSquares_TranslucentFloor(level).add(square);
                  }

                  if (bHasTranslucentNonFloor) {
                     renderLevels.getCachedSquares_TranslucentNonFloor(level).add(square);
                  }

                  if (!square.getStaticMovingObjects().isEmpty()) {
                     int var74 = flags | 2;
                     flags = var74 | 16;
                     if (square.HasStairs()) {
                        flags |= 4;
                     }
                  }

                  if (!square.getWorldObjects().isEmpty()) {
                     flags |= 2;
                  }

                  for (int m = 0; m < square.getMovingObjects().size(); m++) {
                     IsoMovingObject mov = (IsoMovingObject)square.getMovingObjects().get(m);
                     boolean bOnFloor = mov.isOnFloor();
                     if (bOnFloor && mov instanceof IsoZombie zombie) {
                        bOnFloor = zombie.isProne();
                        if (!BaseVehicle.renderToTexture) {
                           bOnFloor = false;
                        }
                     }

                     int var75;
                     if (bOnFloor) {
                        var75 = flags | 2;
                     } else {
                        var75 = flags | 4;
                     }

                     flags = var75 | 16;
                  }

                  if (square.hasFlies()) {
                     flags |= 4;
                  }

                  if ((flags & 1) != 0) {
                     solidFloor.add(square);
                  }

                  if ((flags & 8) != 0) {
                     shadedFloor.add(square);
                  }

                  if ((flags & 2) != 0) {
                     vegetationCorpses.add(square);
                  }

                  if ((flags & 4) != 0) {
                     minusFloorCharacters.add(square);
                  }

                  if ((flags & 16) != 0) {
                     shadowSquares.add(square);
                  }

                  if (level == 0 && square.has(IsoObjectType.tree)) {
                     renderLevels.treeSquares.add(square);
                  }

                  if (square.getWater() != null && square.getWater().hasWater()) {
                     renderLevels.getCachedSquares_Water(level).add(square);
                  }

                  if (square.getWater() != null && square.getWater().isbShore() && IsoWater.getInstance().getShaderEnable()) {
                     renderLevels.getCachedSquares_WaterShore(level).add(square);
                  }

                  if (bHasAttachedSpritesOnWater) {
                     renderLevels.getCachedSquares_WaterAttach(level).add(square);
                  }
               }
            } else {
               this.setNotRendered(square);
            }
         }
      } catch (Throwable var55) {
         if (var17 != null) {
            try {
               var17.close();
            } catch (Throwable var42) {
               var55.addSuppressed(var42);
            }
         }

         throw var55;
      }

      if (var17 != null) {
         var17.close();
      }
   } // pzopt

   /** pzopt: bakeRecordParallel, stock renderOneLevel's floor pass (floors, snow, blood), moved here unchanged; on a thread
    * recording a bake unit the snow and the blood are drawn by the game thread at their place in the stream. */
   private void pzoptBakeFloors(IsoChunk c, int level, java.util.ArrayList<IsoGridSquare> solidFloor) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
               ProfileArea var59 = profiler.profile("Floor");

               try {
                  for (int i = 0; i < solidFloor.size(); i++) {
                     IsoGridSquare square = (IsoGridSquare)solidFloor.get(i);
                     this.renderFloor(square);
                  }
               } catch (Throwable var49) {
                  if (var59 != null) {
                     try {
                        var59.close();
                     } catch (Throwable var41) {
                        var49.addSuppressed(var41);
                     }
                  }

                  throw var49;
               }

               if (var59 != null) {
                  var59.close();
               }
      if (pzopt.GroundBake.PASS_ON && !pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_GROUND, c, level)) { // pzopt: ground and grass, the floor passes (scatter) after the floor tiles, on the game thread
         pzopt.GroundBake.floorPasses(c, level, IsoCamera.frameState.playerIndex); // pzopt
      } // pzopt
      if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_SNOW, c, level)) { // pzopt: snow and blood on the game thread (shared state)
         this.pzoptBakeSnow(c, level); // pzopt
      } // pzopt
      if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_BLOOD, c, level)) { // pzopt
         this.pzoptBakeBlood(c, level); // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: bakeRecordParallel, stock's snow section of a bake. */
   void pzoptBakeSnow(IsoChunk c, int level) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
      ProfileArea var59; // pzopt
               var59 = profiler.profile("Snow");

               try {
                  IndieGL.disableDepthTest();
                  FBORenderSnow.getInstance().RenderSnow(c, level);
                  IndieGL.enableDepthTest();
               } catch (Throwable var46) {
                  if (var59 != null) {
                     try {
                        var59.close();
                     } catch (Throwable var40) {
                        var46.addSuppressed(var40);
                     }
                  }

                  throw var46;
               }

               if (var59 != null) {
                  var59.close();
               }
      if (pzopt.GroundBake.PASS_AFTER_SNOW_ON) pzopt.GroundBake.afterSnowPasses(c, level, IsoCamera.frameState.playerIndex); // pzopt: ground and grass, the passes drawn over the snow (tracks in snow), before the blood
   } // pzopt

   /** pzopt: bakeRecordParallel, stock's blood section of a bake. */
   void pzoptBakeBlood(IsoChunk c, int level) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
      ProfileArea var59; // pzopt
               var59 = profiler.profile("Blood");

               try {
                  if (IsoCamera.frameState.camCharacterZ >= 0.0F || level <= PZMath.fastfloor(IsoCamera.frameState.camCharacterZ)) {
                     int chunksPerWidth = 8;
                     long pzoptBloodS0 = pzopt.BloodProbe.ON ? System.nanoTime() : 0L; // pzopt: blood probe
                     this.renderOneLevel_Blood(c, level, c.wx * 8, c.wy * 8, (c.wx + 1) * 8, (c.wy + 1) * 8);
                     this.renderOneLevel_Blood(c, -1, -1, level);
                     this.renderOneLevel_Blood(c, 0, -1, level);
                     this.renderOneLevel_Blood(c, 1, -1, level);
                     this.renderOneLevel_Blood(c, -1, 0, level);
                     this.renderOneLevel_Blood(c, 1, 0, level);
                     this.renderOneLevel_Blood(c, -1, 1, level);
                     this.renderOneLevel_Blood(c, 0, 1, level);
                     this.renderOneLevel_Blood(c, 1, 1, level);
                     if (pzopt.BloodProbe.ON) pzopt.BloodProbe.section(c, level, System.nanoTime() - pzoptBloodS0); // pzopt: blood probe
                  }
               } catch (Throwable var48) {
                  if (var59 != null) {
                     try {
                        var59.close();
                     } catch (Throwable var39) {
                        var48.addSuppressed(var39);
                     }
                  }

                  throw var48;
               }

               if (var59 != null) {
                  var59.close();
               }
   } // pzopt

   /** pzopt: bakeRecordParallel, stock renderOneLevel's object pass (plants, corpses, items, walls and objects), moved here unchanged
    * but for the hooks that hand a recording thread's corpses, items and tree batch to the game thread. */
   private void pzoptBakeObjects(IsoChunk c, int level, int playerIndex, java.util.ArrayList<IsoGridSquare> vegetationCorpses, // pzopt
         java.util.ArrayList<IsoGridSquare> minusFloorCharacters) { // pzopt
      GameProfiler profiler = GameProfiler.getInstance(); // pzopt
      if (DebugOptions.instance.terrain.renderTiles.vegetationCorpses.getValue()) {
         ProfileArea var62 = profiler.profile("Vegetation Corpses");

         try {
            if (DebugOptions.instance.fboRenderChunk.corpsesInChunkTexture.getValue()) {
               IsoGridSquare squareNW = c.getGridSquare(0, 0, level);
               IsoGridSquare squareN = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.N);
               if (squareNW != null && squareN != null) {
                  squareN.cacheLightInfo(); // pzopt: (gtw-record) a recording thread refreshes it here too, as stock: BakeRecord.awaitNeighbourLight ordered its draws after the loop drew that chunk
                  if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_CORPSES, squareN, squareNW)) this.renderCorpses(squareN, squareNW, true); // pzopt: corpses on the game thread
               }

               IsoGridSquare squareW = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.W);
               if (squareNW != null && squareW != null) {
                  squareW.cacheLightInfo(); // pzopt: (gtw-record) on a recording thread too
                  if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_CORPSES, squareW, squareNW)) this.renderCorpses(squareW, squareNW, true); // pzopt
               }
            }

            for (int i = 0; i < vegetationCorpses.size(); i++) {
               IsoGridSquare square = (IsoGridSquare)vegetationCorpses.get(i);
               this.renderVegetation(square);
               if (DebugOptions.instance.fboRenderChunk.corpsesInChunkTexture.getValue()) {
                  if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_CORPSES, square, square)) this.renderCorpses(square, square, true); // pzopt
               }
            }
         } catch (Throwable var50) {
            if (var62 != null) {
               try {
                  var62.close();
               } catch (Throwable var38) {
                  var50.addSuppressed(var38);
               }
            }

            throw var50;
         }

         if (var62 != null) {
            var62.close();
         }
      }

      if (DebugOptions.instance.terrain.renderTiles.minusFloorCharacters.getValue() && !pzopt.ResumeShot.floorOnly) { // pzopt: resumeShot's floors capture: no walls, objects, items (characters are the moving-objects pass)
         ProfileArea var63 = profiler.profile("Minus Floor Chars");

         try {
            if (DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue()) {
               IsoGridSquare squareNW = c.getGridSquare(0, 0, level);
               IsoGridSquare squareN = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.N);
               if (squareNW != null && squareN != null) {
                  squareN.cacheLightInfo(); // pzopt: (gtw-record) on a recording thread too
                  if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_ITEMS, squareN, squareNW)) this.renderWorldInventoryObjects(squareN, squareNW, true); // pzopt: items on the game thread
               }

               IsoGridSquare squareW = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.W);
               if (squareNW != null && squareW != null) {
                  squareW.cacheLightInfo(); // pzopt: (gtw-record) on a recording thread too
                  if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_ITEMS, squareW, squareNW)) this.renderWorldInventoryObjects(squareW, squareNW, true); // pzopt
               }
            }

            if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_TREES_BEGIN, null, null)) { // pzopt: the tree batch is the game thread's
            FBORenderTrees.current = FBORenderTrees.alloc();
            FBORenderTrees.current.init();
            } // pzopt
            java.util.ArrayList<IsoObject> pzoptLate = new java.util.ArrayList<>(); // pzopt: the level's Translucent tiles, drawn after all else on it as stock does
            IsoGridSquare squareNW = c.getGridSquare(0, 0, level);
            IsoGridSquare squareN = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.N);
            if (squareNW != null && squareN != null) {
               squareN.cacheLightInfo(); // pzopt: (gtw-record) on a recording thread too
               this.pzoptMinusFloor(c, squareN, squareN.getObjects(), pzoptLate); // pzopt: + the late ones
            }

            IsoGridSquare squareW = squareNW == null ? null : squareNW.getAdjacentSquare(IsoDirections.W);
            if (squareNW != null && squareW != null) {
               squareW.cacheLightInfo(); // pzopt: (gtw-record) on a recording thread too
               this.pzoptMinusFloor(c, squareW, squareW.getObjects(), pzoptLate); // pzopt: + the late ones
            }

            for (int i = 0; i < minusFloorCharacters.size(); i++) {
               squareN = (IsoGridSquare)minusFloorCharacters.get(i);
               if (squareN.getLightInfo(playerIndex) != null) {
                  this.pzoptMinusFloor(c, squareN, squareN.getObjects(), pzoptLate); // pzopt: + the late ones
                  if (DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue()) {
                     if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_ITEMS, squareN, squareN)) this.renderWorldInventoryObjects(squareN, squareN, true); // pzopt
                  }

                  this.pzoptMinusFloorSE(squareN, pzoptLate); // pzopt: + the late ones
               }
            }

            for (int i = 0; i < pzoptLate.size(); i++) { // pzopt
               this.renderMinusFloor(pzoptLate.get(i)); // pzopt
            } // pzopt

            if (!pzopt.BakeRecord.deferHere(pzopt.BakeRecord.DEFER_TREES_END, null, null)) { // pzopt
               this.pzoptBakeTreesEnd(); // pzopt: stock's end of the tree batch
            } // pzopt
         } catch (Throwable var51) {
            if (var63 != null) {
               try {
                  var63.close();
               } catch (Throwable var37) {
                  var51.addSuppressed(var37);
               }
            }

            throw var51;
         }

         if (var63 != null) {
            var63.close();
         }
      }
   } // pzopt

   /** pzopt: bakeRecordParallel, stock's end of a bake's tree batch (drawn, or back to the pool when empty). */
   void pzoptBakeTreesEnd() { // pzopt
      if (FBORenderTrees.current.trees.isEmpty()) {
         FBORenderTrees.s_pool.release(FBORenderTrees.current);
      } else {
         SpriteRenderer.instance.drawGeneric(FBORenderTrees.current);
      }
   } // pzopt

   /** pzopt: bakeRecordParallel, stock's start of a bake's tree batch. */
   void pzoptBakeTreesBegin() { // pzopt
      FBORenderTrees.current = FBORenderTrees.alloc();
      FBORenderTrees.current.init();
   } // pzopt

   /**
    * pzopt: emptyLevelSkip (pzopt.EmptyLevels). Does this level's pair hold nothing a bake would draw? Asked again only when
    * the pair is dirty or never had a texture; the answer is kept in a bit of the chunk.
    */
   private boolean pzoptEmptyLevel(IsoChunk c, FBORenderLevels renderLevels, int level, int playerIndex, float zoom) { // pzopt
      if (pzopt.EmptyLevels.CHECK || !pzopt.EmptyLevels.candidate(level)) { // pzopt
         return false; // pzopt
      } // pzopt
      long bit = pzopt.EmptyLevels.bit(level); // pzopt
      boolean was = (c.pzoptEmptyLevels[playerIndex] & bit) != 0L; // pzopt
      if (!renderLevels.isDirty(level, zoom) && (was || renderLevels.getFBOForLevel(level, zoom) != null)) { // pzopt
         return was; // pzopt
      } // pzopt
      if (pzopt.EmptyLevels.empty(c, level & ~1, level | 1)) { // pzopt
         return true; // pzopt
      } // pzopt
      c.pzoptEmptyLevels[playerIndex] &= ~bit; // pzopt: it holds something now and bakes
      return false; // pzopt
   } // pzopt

   /** pzopt: emptyLevelSkip, what renderOneLevel does with such a level: the state of a clean one, without a texture. */
   private void pzoptSkipEmptyLevel(IsoChunk c, FBORenderLevels renderLevels, int level, int playerIndex, float zoom) { // pzopt
      long bit = pzopt.EmptyLevels.bit(level); // pzopt
      if ((c.pzoptEmptyLevels[playerIndex] & bit) != 0L && !renderLevels.isDirty(level, zoom)) { // pzopt
         return; // pzopt: the usual frame
      } // pzopt
      pzopt.EmptyLevels.skipped++; // pzopt
      c.pzoptEmptyLevels[playerIndex] |= bit; // pzopt
      if (pzoptZoomRetain) { // pzopt: nothing pending for a level that is not baked
         long pending = ~(1L << (renderLevels.getMinLevel(level) + 32)); // pzopt
         c.pzoptZoomReturned[playerIndex] &= pending; // pzopt
         c.pzoptZoomAllowed[playerIndex] &= pending; // pzopt
         c.pzoptZoomUnprepared[playerIndex] &= pending; // pzopt
      } // pzopt
      renderLevels.clearCachedSquares(level); // pzopt: the bake's first step
      pzopt.PuddleCache.invalidate(c, level); c.pzoptTlGen++; // pzopt
      pzopt.LightDirt.baked(c, renderLevels.getMinLevel(level), IsoWorld.instance.getFrameNo()); // pzopt
      if (this.pzoptSchedNow) pzopt.BakeScheduler.get(playerIndex).baked(c, renderLevels.getMinLevel(level)); // pzopt
      if (renderLevels.getFBOForLevel(level, 0.25F) != null || renderLevels.getFBOForLevel(level, 2.5F) != null) { // pzopt: it held something before
         renderLevels.freeFBOsForLevel(level); // pzopt: marks the pair off screen and dirty (FBORenderLevels.freeFBO)
         renderLevels.setOnScreen(level, true); // pzopt: it is on screen, or the next frame would dirty it again as newly seen
         FBORenderChunkManager.instance.recycle(); // pzopt
         pzopt.EmptyLevels.freed++; // pzopt
      } // pzopt
      renderLevels.clearDirty(level, zoom); // pzopt
   } // pzopt

   private void renderOneLevel(
      IsoChunk c, int level, int playerIndex, long currentTimeMillis, Shader floorRenderShader, Shader wallRenderShader
   ) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
      if (!renderLevels.isOnScreen(level)) {
         if (pzoptZoomRetain) { // pzopt: zoomRetain
            pzopt.ZoomRetain.releaseOffScreen(renderLevels, c, level, playerIndex);
         } else
         renderLevels.freeFBOsForLevel(level);
      } else {
         float zoom = Core.getInstance().getZoom(playerIndex);
         if (this.invalidateDelayedLoadingLevels && renderLevels.isDelayedLoading(level) && level == renderLevels.getMinLevel(level)) {
            renderLevels.invalidateLevel(level, 1024L);
         }

         if (FBORenderOcclusion.getInstance().enabled) {
            if (level == renderLevels.getMinLevel(level) && perPlayerData1.occlusionChanged && this.pzoptCountsPrecomputed && pzopt.Config.DEV_OCCLUSION_COUNT_CHECK) { // pzopt: rig, the worker count against the stock one
               pzoptCountChecks++; // pzopt
               if (renderLevels.getRenderedSquaresCount(level) != this.calculateRenderedSquaresCount(playerIndex, c, level)) pzoptCountMismatches++; // pzopt
            } // pzopt
            if (level == renderLevels.getMinLevel(level) && perPlayerData1.occlusionChanged && !this.pzoptCountsPrecomputed) { // pzopt: occlusionCountParallel counted it already this frame
               renderLevels.setRenderedSquaresCount(level, this.calculateRenderedSquaresCount(playerIndex, c, level));
            }

            if (renderLevels.getRenderedSquaresCount(level) == 0) {
               if (pzopt.EmptyLevels.ON) c.pzoptEmptyLevels[playerIndex] &= ~pzopt.EmptyLevels.bit(level); // pzopt: emptyLevelSkip, the dirt dropped below may have been its first object: asked again when it shows
               if (pzopt.Config.DEV_LOST_LEVELS && level == renderLevels.getMinLevel(level) && renderLevels.isDirty(level, zoom)) this.pzoptLostDrop(c, renderLevels, level, playerIndex, zoom); // pzopt: devLostLevels
               if (pzoptZoomRetain) {
                  c.pzoptZoomReturned[playerIndex] &= ~(1L << (renderLevels.getMinLevel(level) + 32)); // pzopt: zoomRetain, nothing pending for a culled level
                  c.pzoptZoomAllowed[playerIndex] &= ~(1L << (renderLevels.getMinLevel(level) + 32));
                  if (!pzopt.Config.DEV_ZOOM_LOSE_LEVELS) c.pzoptZoomUnprepared[playerIndex] &= ~(1L << (renderLevels.getMinLevel(level) + 32)); // pzopt: its next wait prepares it anew
               }
               if (level == renderLevels.getMaxLevel(level) && !(pzopt.Config.OCCLUSION_RETAIN && pzopt.Overrides.enabled())) { // pzopt: occlusionRetain keeps the texture and its dirt
                  renderLevels.clearDirty(level, zoom);
                  if (renderLevels.getFBOForLevel(level, zoom) != null) {
                     renderLevels.freeFBOsForLevel(level);
                     FBORenderChunkManager.instance.recycle();
                  }
               }

               return;
            }
         }

         if (pzopt.EmptyLevels.ON && this.pzoptEmptyLevel(c, renderLevels, level, playerIndex, zoom)) { // pzopt: emptyLevelSkip, nothing in this pair of levels: as a fully occluded one
            this.pzoptSkipEmptyLevel(c, renderLevels, level, playerIndex, zoom); // pzopt
            return; // pzopt
         } // pzopt

         // pzopt: bake budget. A new chunk row at max zoom means dozens of chunk-level textures baked in one frame
         // (26 % of slow-frame samples, attr-jfr-all). Past the budget a dirty level is deferred: if it was baked
         // before, its previous texture is drawn as if it were clean; if never (DIRTY_CREATE still set) it is simply
         // not drawn this frame. Deferred levels are retried next frame in the same chunk order.
         int pzoptBudget = pzopt.Overrides.enabled() && !pzopt.ResumeShot.capturing ? pzopt.Config.BAKE_BUDGET : 0; // pzopt: the resume-shot capture frame bakes everything at once
         int pzoptRebakeMs = pzopt.Overrides.enabled() ? pzopt.Config.LIGHTING_REBAKE_MS : 0;
         // pzopt: zoomRetain. A level never made at all (its slot was never dirtied: a chunk streamed in while zoomed in and
         // not seen since) has no dirt to enter this block with and baked at once; during a zoom flood it takes the plan too.
         boolean pzoptZoomFresh = pzoptZoomRetain && this.pzoptZoomFlood && !renderLevels.isDirty(level, zoom)
               && level == renderLevels.getMinLevel(level) && renderLevels.getFBOForLevel(level, zoom) == null;
         if ((pzoptBudget > 0 || pzoptRebakeMs > 0 || pzoptZoomRetain) && (renderLevels.isDirty(level, zoom) || pzoptZoomFresh)) {
            FBORenderChunk pzoptRc = renderLevels.getFBOForLevel(level, zoom);
            boolean pzoptDefer;
            if (level == renderLevels.getMinLevel(level) && this.pzoptSchedNow) { // pzopt: bakeScheduler decides (pzoptSchedulePlan)
               pzoptDefer = !pzopt.BakeScheduler.get(playerIndex).granted(c, level); // pzopt
               if (pzoptDefer) { // pzopt
                  pzoptDeferredTotal++; // pzopt
                  if (pzoptRc != null) { // pzopt
                     this.pzoptDeferredTextures.add(pzoptRc); // pzopt: the level's upper half follows
                  } // pzopt
               } else { // pzopt
                  this.pzoptBakesThisFrame++; // pzopt
               } // pzopt
            } else if (level == renderLevels.getMinLevel(level)) { // pzopt: (was the only branch) the per-kind budgets
               // lighting-only re-bake (flag 32 alone: daylight drifted by 1/255 on some square) of a texture baked
               // less than LIGHTING_REBAKE_MS ago: hold it, the previous texture stays on screen
               boolean pzoptOnly32 = pzoptRc != null && !renderLevels.isDirty(level, ~32L, zoom);
               // pzopt: a strong change (a torch beam sweeping in, a light switch; pzopt.LightDirt) is neither sky drift
               // nor a flash: it re-bakes now, as stock does, unless the frame marked enough levels to be a global event.
               // At most LIGHTING_STRONG_BUDGET such re-bakes a frame (pzoptStrongNow): turning sweeps the out-of-sight
               // fade (darkMulti) across every exterior square, which marked ~every on-screen level strong each frame;
               // cheap at 400 fps in Rosewood, 100+ tall-chunk bakes a frame in downtown Louisville (10.8 fps, GPU 97 %,
               // never-baked levels starved black, 2026-09-22). Past the budget the level takes the holds below.
               // pzopt: creation first. A never-baked level (DIRTY_CREATE) is black on screen until it bakes, a held
               // re-bake only shows slightly stale light; so the never-baked budget counts creations alone (re-bakes used
               // to fill it, and in downtown with re-bakes flowing every frame the new chunks at the end of the order
               // stayed black), and while a creation was deferred last frame the optional re-bakes (strong, lighting
               // hold, spread) wait so the whole frame goes to the black ones (2026-09-22, Louisville horde preset).
               boolean pzoptCreate = renderLevels.isDirty(level, 512L, zoom);
               // pzopt: zoomRetain. A level back on screen after a zoom-out with no texture at this scale yet (never seen at
               // this scale, or freed outside the retention rectangle) is made ZOOM_REBAKE_BUDGET per frame, its other-scale
               // texture or nothing in its place meanwhile; the stock path made every one of them in the frame it returned
               // (300-400 for a 0.25 -> 2.5 spin). A first-sight level (a new chunk) still bakes at once.
               // pzopt: zoomRetain (pzopt.ZoomRetain). A level the zoom brought back on screen (bit in c.pzoptZoomReturned), or
               // a level first seen while a zoom flood drains, bakes when this frame's plan allows it (pzoptZoomPlan: the
               // pending levels nearest the camera first, an adaptive count per frame) and is otherwise held with its kept
               // texture, its other-scale one or nothing on screen; only object / item / obscuring changes bake at once.
               boolean pzoptZoomAllowedNow = false;
               if (pzoptZoomRetain) {
                  long pzoptBit = 1L << (level + 32);
                  boolean pzoptPending = (c.pzoptZoomReturned[playerIndex] & pzoptBit) != 0L;
                  boolean pzoptAllowed = pzoptPending && (c.pzoptZoomAllowed[playerIndex] & pzoptBit) != 0L;
                  boolean pzoptHoldable = pzoptRc == null || pzoptCreate || !renderLevels.isDirty(level, ~(32L | 1024L | 2048L | 4096L | 16384L | (pzopt.BakeScheduler.SETTLE ? pzopt.BakeScheduler.DIRTY_NEIGHBOUR_TREES : 0L)), zoom); // pzopt: rebakeSettleMs, a neighbour's trees wait like stock's own 4096
                  if (!pzoptPending && this.pzoptZoomFlood && (pzoptRc == null || pzoptCreate)) {
                     // first sight during a flood: a spare credit of the plan, else it joins the pending set for the next plan
                     pzoptPending = true;
                     if (this.pzoptZoomAllowLeft > 0) {
                        this.pzoptZoomAllowLeft--;
                        pzoptAllowed = true;
                     } else {
                        c.pzoptZoomReturned[playerIndex] |= pzoptBit;
                     }
                  } else if (!pzoptPending && this.pzoptZoomChangedNow && pzoptRc != null && pzoptHoldable) {
                     // the frame the zoom changes also dirties levels that stayed on screen (the tree-fade stencil rectangle
                     // is screen pixels, a zoom-out sweeps it over ten times the world; redraws): they take the plan too
                     pzoptPending = true;
                     c.pzoptZoomReturned[playerIndex] |= pzoptBit;
                  }
                  if (pzoptPending) {
                     if (pzoptAllowed || !pzoptHoldable) {
                        c.pzoptZoomReturned[playerIndex] &= ~pzoptBit;
                        c.pzoptZoomAllowed[playerIndex] &= ~pzoptBit;
                        if ((c.pzoptZoomUnprepared[playerIndex] & pzoptBit) != 0L) {
                           this.pzoptPrepareZoomGranted(playerIndex, c, level); // pzopt: the bake reads the square flags of its preparation
                        }
                        if (pzoptAllowed) {
                           pzoptZoomAllowedNow = true;
                           this.pzoptZoomRebakesThisFrame++;
                           if (pzoptRc == null || pzoptCreate) pzopt.ZoomRetain.creations++; else pzopt.ZoomRetain.rebakes++;
                        } else {
                           pzopt.ZoomRetain.urgent++;
                           for (int b = 0; b < 16; b++) {
                              if (renderLevels.isDirty(level, 1L << b, zoom)) pzopt.ZoomRetain.urgentFlags[b]++;
                           }
                        }
                     } else {
                        pzoptDeferredTotal++;
                        this.pzoptZoomDeferredThisFrame++;
                        if (pzoptRc != null) {
                           this.pzoptDeferredTextures.add(pzoptRc);
                        }
                        this.pzoptDeferZoomDraw(c, level, zoom, renderLevels, perPlayerData1, pzoptRc != null && !pzoptCreate ? pzoptRc : null);
                        return;
                     }
                  }
               }
               boolean pzoptStarving = pzoptBudget > 0 && this.pzoptCreatesDeferredLastFrame > 0;
               boolean pzoptStrong = pzoptOnly32 && !pzoptStarving && this.pzoptStrongNow(c, level);
               boolean pzoptLightingOnly = pzoptRebakeMs > 0 && pzoptOnly32 && !pzoptStrong;
               if (pzoptLightingOnly && !pzoptStarving) {
                  Long last = this.pzoptLastBakeMs.get(pzoptRc);
                  pzoptLightingOnly = last != null && currentTimeMillis - last < pzoptRebakeMs;
               }
               // only a never-baked level (DIRTY_CREATE) is deferred: a re-bake of a visible texture (obscuring set,
               // trees, cutaways, lighting) must land the same frame or the stale texture shows (window flicker)
               pzoptDefer = pzoptLightingOnly || (pzoptBudget > 0 && this.pzoptCreatesThisFrame >= pzoptBudget && pzoptCreate);
               if (pzoptZoomAllowedNow) {
                  pzoptDefer = false; // pzopt: zoomRetain, planned this frame
               }
               if (pzoptCreate && !pzoptZoomAllowedNow) {
                  if (pzoptDefer) {
                     this.pzoptCreatesDeferredThisFrame++;
                     pzoptCreatesStarved++;
                  } else {
                     this.pzoptCreatesThisFrame++;
                  }
               }
               if (pzoptLightingOnly) {
                  pzoptLightingRebakesHeld++;
               }
               // pzopt: re-bake budget. A texture already on screen whose only dirty reasons are lighting drift (32)
               // or a redraw (1024: neighbour loaded, came on screen, light switch) keeps its previous image for up to
               // REBAKE_MAX_FRAMES frames once REBAKE_BUDGET such re-bakes have started this frame. Object, tree,
               // obscuring and (since 2026-09-20 evening) cutaway changes are never held: their per-frame draws re-test
               // the live state (isTableTopObjectSquareCutaway, the window-frame flags), so a stale texture would show
               // the object neither baked nor per frame.
               int pzoptRebakeBudget = pzopt.Overrides.enabled() ? pzopt.Config.REBAKE_BUDGET : 0;
               if (!pzoptDefer && !pzoptZoomAllowedNow && pzoptRebakeBudget > 0 && pzoptRc != null && !renderLevels.isDirty(level, 512L, zoom)
                     && !renderLevels.isDirty(level, ~(32L | 1024L), zoom)) {
                  int pzoptNow = IsoWorld.instance.getFrameNo();
                  // pzopt: lighting-only dirt (32 alone: daylight drift, a lightning flash ramp) may stay stale for
                  // LIGHTING_REBAKE_MAX_FRAMES with LIGHTING_REBAKE_BUDGET starts per frame, so a flash that dirties every
                  // on-screen texture lands over ~25 frames instead of one; a redraw (1024) keeps the short cap.
                  boolean pzoptLightingDirt = !renderLevels.isDirty(level, ~32L, zoom);
                  int pzoptMaxFrames = pzoptLightingDirt ? pzopt.Config.LIGHTING_REBAKE_MAX_FRAMES : pzopt.Config.REBAKE_MAX_FRAMES;
                  int pzoptFrameBudget = pzoptLightingDirt ? pzopt.Config.LIGHTING_REBAKE_BUDGET : pzoptRebakeBudget;
                  if (pzoptStarving) {
                     pzoptFrameBudget = 0; // pzopt: creation first, the spread waits (its max-frames cap still applies)
                  }
                  if (pzoptStrong) {
                     pzoptFrameBudget = Integer.MAX_VALUE; // pzopt: strong lighting change within the strong budget, never held (pzopt.LightDirt)
                  }
                  if (this.pzoptRebakesThisFrame >= pzoptFrameBudget) {
                     Integer since = this.pzoptRebakeHeldSince.get(pzoptRc);
                     if (since == null) {
                        if (this.pzoptRebakeHeldSince.size() > 4096) {
                           this.pzoptRebakeHeldSince.clear();
                        }
                        this.pzoptRebakeHeldSince.put(pzoptRc, pzoptNow);
                        pzoptDefer = true;
                     } else if (pzoptNow - since < pzoptMaxFrames) {
                        pzoptDefer = true;
                     }
                  }
                  if (!pzoptDefer) {
                     this.pzoptRebakesThisFrame++;
                     this.pzoptRebakeHeldSince.remove(pzoptRc);
                     pzoptRebakesTotal++;
                  } else {
                     pzoptRebakesHeld++;
                  }
               }
               if (pzoptDefer) {
                  pzoptDeferredTotal++;
                  pzoptDeferredCumulative++;
                  if (pzoptRc != null) {
                     this.pzoptDeferredTextures.add(pzoptRc);
                  }
               } else {
                  this.pzoptBakesThisFrame++;
               }
            } else {
               pzoptDefer = pzoptRc == null || this.pzoptDeferredTextures.contains(pzoptRc);
            }
            if (pzoptDefer) {
               FBORenderChunk pzoptDraw = pzoptRc != null && !renderLevels.isDirty(level, 512L, zoom) ? pzoptRc : null;
               if (pzoptDraw == null && pzoptZoomRetain && pzopt.Config.ZOOM_PLACEHOLDER) {
                  // pzopt: zoomPlaceholder. The texture at this zoom's scale is still to be baked (the 0.75 crossing flips
                  // every on-screen level to the other scale); the level's texture at the other scale, when complete,
                  // is drawn in its place (FBORenderChunk.render scales by its own highRes flag) instead of nothing.
                  pzoptDraw = this.pzoptOtherScaleTexture(renderLevels, level, zoom);
               }
               if (pzoptDraw != null) {
                  // stale but complete texture: same as the clean path below
                  FBORenderChunkManager.instance.renderChunk = pzoptDraw;
                  FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, false); pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1
                  if (!renderLevels.getCachedSquares_AnimatedAttachments(level).isEmpty()) {
                     perPlayerData1.addChunkWith_AnimatedAttachments(c);
                  }
                  if (!renderLevels.getCachedSquares_TranslucentFloor(level).isEmpty()) {
                     perPlayerData1.addChunkWith_TranslucentFloor(c);
                  }
                  if (renderLevels.getCachedSquares_Items(level).size()
                        + renderLevels.getCachedSquares_TranslucentNonFloor(level).size()
                        + renderLevels.getCachedSquares_CutawayWindowFrames(level).size()
                     > 0) {
                     perPlayerData1.addChunkWith_TranslucentNonFloor(c);
                  }
               }
               return;
            }
         }

         int frameNo = IsoWorld.instance.getFrameNo();
         boolean canRender = true;
         if (pzopt.FarLod.ON && level == renderLevels.getMinLevel(level)) pzopt.FarLod.beforeBake(renderLevels, level, zoom); // pzopt: farLod, a texture about to be made or re-baked gets the size this zoom needs
         boolean pzoptWasDirty = renderLevels.isDirty(level, zoom); // pzopt: per-frame bake census
         if (pzopt.BakeLog.ON && pzoptWasDirty) pzopt.BakeLog.bake(c, renderLevels, level, zoom); // pzopt: per-frame bake census
         if (pzopt.BloodProbe.ON && pzoptWasDirty) pzopt.BloodProbe.bake(renderLevels, level, zoom); // pzopt: blood probe
         if (pzopt.BakeSig.ON) pzopt.BakeSig.why(renderLevels, level, zoom); // pzopt: devBakeSig
         if (pzopt.CamCull.ON && pzoptWasDirty) pzopt.CamCull.lightingOnly(!renderLevels.isDirty(level, ~32L, zoom)); // pzopt: zombieCameraCull, a lighting-only re-bake keeps its depth grid
         if (pzopt.BakeSame.ON && pzoptWasDirty && level == renderLevels.getMinLevel(level)) { // pzopt: bakeSkipSame, the texture's bake starts here
            pzopt.BakeSame.begin(renderLevels, level, zoom); // pzopt
            if (pzopt.Config.DEV_BAKE_SAME_CHECK > 0) pzopt.BakeSame.checkBefore(renderLevels.getFBOForLevel(level, zoom)); // pzopt: devBakeSameCheck
         } // pzopt
         boolean isDirty = FBORenderChunkManager.instance.beginRenderChunkLevel(c, level, zoom, canRender, true);
         if (pzopt.CamCull.ON) pzopt.CamCull.lightingOnly(false); // pzopt: zombieCameraCull
         if (pzopt.BakeLog.ON && isDirty && !pzoptWasDirty) pzopt.BakeLog.hidden(c, level); // pzopt: a texture made here without prior dirt (bypasses every budget)
         int pzoptEmptyFrom = pzopt.EmptyLevels.CHECK && isDirty && pzopt.EmptyLevels.candidate(level) // pzopt: devEmptyLevelCheck
            && pzopt.EmptyLevels.empty(c, level & ~1, level | 1) ? pzopt.EmptyLevels.entries() : -1; // pzopt
         if (isDirty && pzopt.PixelLight.ACTIVE) pzopt.PixelLight.bakeBegin(c, playerIndex); // pzopt: pixelLight, the chunk's squares hand out white light while its texture bakes
         if (isDirty) pzopt.SquareTrace.noteBake(c); // pzopt: devSquareTrace
         String pzoptBakeSection = pzopt.FarLod.section("bake"); // pzopt: farLod, a reduced texture's bake is its own GPU section
         if (isDirty && canRender && pzopt.FarLod.ON && level == renderLevels.getMinLevel(level)) pzopt.FarLod.baked(FBORenderChunkManager.instance.renderChunk); // pzopt: farLod counters
         if (isDirty && canRender) pzopt.GpuSections.begin(pzoptBakeSection); // pzopt: GPU section
         if (isDirty && canRender && pzopt.BakeLog.ON) pzopt.BakeLog.rtMark(false, c, level); // pzopt: bake timing, the render thread's submission of this level
         if (isDirty && canRender) pzopt.AmbientOcclusion.changed(); // pzopt: ambient occlusion, a chunk texture changes: recompute
         if (isDirty && canRender && pzopt.BakeMips.ON && FBORenderChunkManager.instance.renderChunk != null) { // pzopt: bakeMipLevels
            pzopt.BakeMips.onBake(FBORenderChunkManager.instance.renderChunk, FBORenderChunkManager.instance.renderChunk.getTexture()); // pzopt
         } // pzopt
         if (isDirty && canRender && FBORenderChunkManager.instance.renderChunk != null) pzopt.SpriteFilter.bakeBegin(FBORenderChunkManager.instance.renderChunk.getTexture()); // pzopt: sprite filter, the texture's sharp level 1 after the bake
         if (isDirty && canRender && pzopt.GroundBake.CLASS_ON) pzopt.GroundBake.bakeBegin(c, level); // pzopt: ground and grass, the chunk's ground classes into the class map ahead of its draws
         if (DebugOptions.instance.delayObjectRender.getValue()) {
            canRender = frameNo == c.loadedFrame || frameNo >= c.renderFrame;
         }

         if (isDirty && canRender) {
            if (level == renderLevels.getMinLevel(level)) {
               pzopt.LightDirt.baked(c, level, frameNo); // pzopt: the accumulated light changes of this level are on screen
               if (pzopt.BakeScheduler.ON) pzopt.BakeScheduler.get(playerIndex).baked(c, level); // pzopt: bakeScheduler, its wait restarts
            }
            if (!this.pzoptTreeLingerUntil.isEmpty() && level == renderLevels.getMinLevel(level) && level == renderLevels.getMinLevel(0)) { // pzopt: treeRebakeLazy, the lingering trees bake in with this bake
               this.pzoptTreeLingerUntil.remove(renderLevels); // pzopt
            } // pzopt
            if (level == renderLevels.getMinLevel(level) && pzoptRebakeMs > 0) {
               this.pzoptLastBakeMs.put(FBORenderChunkManager.instance.renderChunk, currentTimeMillis);
               if (this.pzoptLastBakeMs.size() > 4096) {
                  this.pzoptLastBakeMs.clear(); // bounded; textures are recycled, a lost stamp only means one early re-bake
               }
            }
            if (pzopt.Config.INSTRUMENT && level == renderLevels.getMinLevel(level)) {
               pzoptBakesTotal++;
               pzoptBakesCumulative++;
               if (this.pzoptZoomChangedNow) {
                  // pzopt: zoomRetain dev tally, what bakes in the frame the zoom changes (the plan starts nothing there)
                  pzopt.ZoomRetain.changeFrameBakes++;
                  if (renderLevels.isDirty(level, 512L, zoom)) pzopt.ZoomRetain.changeFrameCreates++;
                  if (renderLevels.prevMinZ == Integer.MAX_VALUE) pzopt.ZoomRetain.changeFrameFirstSight++;
                  if (!c.IsOnScreen(true)) pzopt.ZoomRetain.changeFrameOffScreen++;
                  for (int b = 0; b < 16; b++) {
                     if (renderLevels.isDirty(level, 1L << b, zoom)) pzopt.ZoomRetain.changeFrameFlags[b]++;
                  }
               }
               for (int b = 0; b < 16; b++) {
                  if (renderLevels.isDirty(level, 1L << b, zoom)) pzoptBakeFlags[b]++;
               }
            }
            if (pzopt.BakeLog.ON) pzopt.BakeLog.mark(1); // pzopt: bake timing
            if (pzopt.BakeSig.ON) pzopt.BakeSig.begin(); // pzopt: devBakeSig
            pzopt.BakeRecord.Unit pzoptUnit = pzopt.BakeRecord.take(c, level); // pzopt: bakeRecordParallel, this level was prepared and recorded ahead of the chunk loop
            GameProfiler profiler = GameProfiler.getInstance();
            AbstractPerformanceProfileProbe var17 = null; // pzopt: the render-info pass is pzoptBakeInfo (stock body)
            if (pzoptUnit == null) { // pzopt
               this.pzoptBakeInfo(c, level, playerIndex, renderLevels, IsoCell.ShadowSquares, IsoCell.SolidFloor, IsoCell.ShadedFloor, IsoCell.VegetationCorpses, IsoCell.MinusFloorCharacters); // pzopt
            } // pzopt

            if (pzopt.BakeLog.ON) pzopt.BakeLog.mark(2); // pzopt: bake timing
            var17 = renderOneChunkLevel2.profile();

            label658: {
               try {
                  if (level == renderLevels.getMinLevel(level)) {
                     renderLevels.clearDelayedLoading(level);
                  }

                  boolean renderFloor = true;
                  boolean renderObjects = true;
                  if (DebugOptions.instance.delayObjectRender.getValue()) {
                     renderFloor = frameNo == c.loadedFrame || frameNo > c.renderFrame;
                     renderObjects = frameNo >= c.renderFrame;
                  }

                  if (pzopt.ResumeShot.floorOnly && level > 0) {
                     // pzopt: resumeShot's exit capture draws ground-level floors only. The upper levels still run (and draw
                     // nothing): a chunk's levels share one texture, finished and queued for the screen at its top level.
                     renderFloor = false;
                  }
                  if (pzoptUnit != null) { // pzopt: bakeRecordParallel, the recorded floors, plants and objects at their place
                     this.pzoptBakeSplice(pzoptUnit); // pzopt
                  } else // pzopt
                  if (renderFloor) {
                     this.pzoptBakeFloors(c, level, IsoCell.SolidFloor); // pzopt: stock floor pass (pzoptBakeFloors)
                  }

                  if (pzopt.BakeLog.ON) pzopt.BakeLog.mark(3); // pzopt: bake timing
                  if (!renderObjects) {
                     FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, false); pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1
                     break label658;
                  }

                  if (pzoptUnit == null) { // pzopt
                     this.pzoptBakeObjects(c, level, playerIndex, IsoCell.VegetationCorpses, IsoCell.MinusFloorCharacters); // pzopt: stock object pass (pzoptBakeObjects)
                  } // pzopt

                  if (pzopt.BakeLog.ON) pzopt.BakeLog.mark(4); // pzopt: bake timing
                  if (PerformanceSettings.puddlesQuality == 2) {
                     ProfileArea var64 = profiler.profile("Low Puddles");

                     try {
                        this.renderPuddlesToChunkTexture(playerIndex, level, c);
                     } catch (Throwable var45) {
                        if (var64 != null) {
                           try {
                              var64.close();
                           } catch (Throwable var36) {
                              var45.addSuppressed(var36);
                           }
                        }

                        throw var45;
                     }

                     if (var64 != null) {
                        var64.close();
                     }
                  }

                  ProfileArea var65 = profiler.profile("Add Chunk");

                  try {
                     if (!renderLevels.getCachedSquares_AnimatedAttachments(level).isEmpty()) {
                        perPlayerData1.addChunkWith_AnimatedAttachments(c);
                     }

                     if (!renderLevels.getCachedSquares_TranslucentFloor(level).isEmpty()) {
                        perPlayerData1.addChunkWith_TranslucentFloor(c);
                     }

                     if (renderLevels.getCachedSquares_Items(level).size()
                           + renderLevels.getCachedSquares_TranslucentNonFloor(level).size()
                           + renderLevels.getCachedSquares_CutawayWindowFrames(level).size()
                        > 0) {
                        perPlayerData1.addChunkWith_TranslucentNonFloor(c);
                     }
                  } catch (Throwable var52) {
                     if (var65 != null) {
                        try {
                           var65.close();
                        } catch (Throwable var35) {
                           var52.addSuppressed(var35);
                        }
                     }

                     throw var52;
                  }

                  if (var65 != null) {
                     var65.close();
                  }
               } catch (Throwable var51) {
                  if (var17 != null) {
                     try {
                        var17.close();
                     } catch (Throwable var32) {
                        var51.addSuppressed(var32);
                     }
                  }

                  throw var51;
               }

               if (var17 != null) {
                  var17.close();
               }

               // pzopt: issue #5. Trees go in last, after every level of the texture, so the depth test settles them
               // against walls and roofs of all its levels; neighbours' trees that reach into this texture come too.
               if (pzoptTreePassActive() && FBORenderChunkManager.instance.renderChunk != null
                     && FBORenderChunkManager.instance.renderChunk.isTopLevel(level)) {
                  String pzoptBt = pzopt.VisCull.section("bake.trees"); pzopt.GpuSections.begin(pzoptBt); // pzopt: GPU sub-section (mc-visible: split by the alternation phase while a vis* name alternates)
                  this.pzoptBakeTrees(c, playerIndex, zoom);
                  pzopt.GpuSections.end(pzoptBt); // pzopt: GPU sub-section
               }
               if (pzopt.BakeSame.ON && FBORenderChunkManager.instance.renderChunk != null && FBORenderChunkManager.instance.renderChunk.isTopLevel(level) // pzopt: bakeSkipSame, the
                     && pzopt.BakeSame.end(FBORenderChunkManager.instance.renderChunk, c, renderLevels)) { // pzopt: texture holds these very draws (they are out of the frame's list again): nothing to draw,
                  renderLevels.clearDirty(level, zoom); // pzopt: its light terms stay on it
                  FBORenderChunkManager.instance.caching = false; // pzopt
                  FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, false); // pzopt
                  pzopt.PixelLight.bakeEnd(); // pzopt
                  pzopt.SpriteFilter.bakeSkipped(); // pzopt
                  return; // pzopt
               } // pzopt
               if ((pzopt.Config.GOD_RAYS || pzopt.EntityShadow.wantsOccupancy() || pzopt.VoxelLight.wantsOccupancy()) && renderLevels.isDirty(level, FBORenderChunk.DIRTY_OBJECT_ADD | FBORenderChunk.DIRTY_OBJECT_REMOVE | FBORenderChunk.DIRTY_OBJECT_MODIFY, zoom)) pzopt.GodRays.chunkChanged(c); // pzopt: god rays, a door / window / wall changed: the chunk's occupancy again
               if (pzopt.ChunkAo.enabled() && FBORenderChunkManager.instance.renderChunk != null && FBORenderChunkManager.instance.renderChunk.isTopLevel(level)) { // pzopt: ambient occlusion baked into the texture
                  pzopt.ChunkAo.bakeEnd(FBORenderChunkManager.instance.renderChunk, c, playerIndex, zoom, pzopt.ChunkAo.geometryDirty(renderLevels, level, zoom)); // pzopt
               } // pzopt
               if (FBORenderChunkManager.instance.renderChunk != null && FBORenderChunkManager.instance.renderChunk.isTopLevel(level)) pzopt.ReliefAux.baked(FBORenderChunkManager.instance.renderChunk); // pzopt: relief, the texture's relief code is encoded again before the composite
               if (pzoptEmptyFrom >= 0) pzopt.EmptyLevels.check(c, level, pzoptEmptyFrom); // pzopt: devEmptyLevelCheck
               if (pzopt.BakeSig.ON) pzopt.BakeSig.end(FBORenderChunkManager.instance.renderChunk, c, level); // pzopt: devBakeSig
               FBORenderChunk pzoptLodRc = pzopt.Lod.ON ? pzopt.Lod.beforeEnd(FBORenderChunkManager.instance.renderChunk, renderLevels, level, zoom) : null; // pzopt: lodImpostors, the texture whose bake ends here (its content flags kept)
               pzopt.GpuSections.begin(pzopt.FarLod.endSection(pzoptBakeSection)); // pzopt: GPU sub-section (unbind, mipmaps of the top level); farLod tags a reduced texture's
               FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, true); pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1
               if (pzopt.Config.DEV_BAKE_SAME_CHECK > 0) pzopt.BakeSame.checkAfter(); // pzopt: devBakeSameCheck
               if (pzoptLodRc != null) pzopt.Lod.baked(pzoptLodRc, c); // pzopt: lodImpostors, the finished texture's impostor copy
               pzopt.GpuSections.end(pzopt.FarLod.endSection(pzoptBakeSection)); // pzopt: GPU sub-section
               pzopt.GpuSections.end(pzoptBakeSection); // pzopt: GPU section
               if (pzopt.BakeLog.ON) pzopt.BakeLog.rtMark(true, c, level); // pzopt: bake timing
               return;
            }

            if (var17 != null) {
               var17.close();
            }
         } else {
            FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, false); pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1
            if (!renderLevels.getCachedSquares_AnimatedAttachments(level).isEmpty()) {
               perPlayerData1.addChunkWith_AnimatedAttachments(c);
            }

            if (!renderLevels.getCachedSquares_TranslucentFloor(level).isEmpty()) {
               perPlayerData1.addChunkWith_TranslucentFloor(c);
            }

            if (renderLevels.getCachedSquares_Items(level).size()
                  + renderLevels.getCachedSquares_TranslucentNonFloor(level).size()
                  + renderLevels.getCachedSquares_CutawayWindowFrames(level).size()
               > 0) {
               perPlayerData1.addChunkWith_TranslucentNonFloor(c);
            }
         }
      }
   }

   private void calculateObjectRenderInfo(IsoGridSquare square) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      this.calculateObjectRenderInfo(playerIndex, square, square.getObjects());

      for (int i = 0; i < square.getStaticMovingObjects().size(); i++) {
         IsoMovingObject object = (IsoMovingObject)square.getStaticMovingObjects().get(i);
         if (object instanceof IsoDeadBody body) {
            ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
            renderInfo.layer = ObjectRenderLayer.Corpse;
            renderInfo.renderAlpha = 1.0F;
            renderInfo.cutaway = false;
            renderInfo.cutawayOutline = false;
         }
      }

      for (int i = 0; i < square.getWorldObjects().size(); i++) {
         IsoWorldInventoryObject object = (IsoWorldInventoryObject)square.getWorldObjects().get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         renderInfo.layer = ObjectRenderLayer.WorldInventoryObject;
         renderInfo.renderAlpha = 1.0F;
         renderInfo.cutaway = false;
         renderInfo.cutawayOutline = false;
      }
   }

   private void calculateObjectRenderInfo(int playerIndex, IsoGridSquare square, List<IsoObject> objectList) {
      int numObjects = objectList.size();

      for (int i = 0; i < numObjects; i++) {
         IsoObject object = objectList.get(i);
         this.calculateObjectRenderInfo(playerIndex, square, object);
      }
   }

   private void calculateObjectRenderInfo(int playerIndex, IsoGridSquare square, IsoObject object) {
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
      renderInfo.layer = this.calculateObjectRenderLayer(object);
      renderInfo.targetAlpha = this.calculateObjectTargetAlpha(object);
      renderInfo.renderAlpha = 0.0F;
      renderInfo.cutawayOutline = false;
      renderInfo.cutaway = false;
      if (renderInfo.targetAlpha < 1.0F && !(object instanceof IsoMannequin)) {
         if (renderInfo.layer == ObjectRenderLayer.MinusFloor) {
            renderInfo.layer = ObjectRenderLayer.Translucent;
         } else if (renderInfo.layer == ObjectRenderLayer.MinusFloorSE) {
            renderInfo.layer = ObjectRenderLayer.TranslucentSE;
         }
      }

      if ((renderInfo.layer == ObjectRenderLayer.Translucent || renderInfo.layer == ObjectRenderLayer.TranslucentSE)
         && square.getLightLevel(playerIndex) == 0.0F) {
         if (pzopt.Config.DEV_BAKE_RECORD_CHECK > 0) pzopt.BakeRecord.infoAlphaWrite(object, playerIndex); // pzopt: devBakeRecordCheck (gtw-record), a recording's alpha write kept for the check's info re-run
         object.setAlpha(playerIndex, renderInfo.targetAlpha);
      }

      renderInfo.renderWidth = renderInfo.renderHeight = 0.0F;
   }

   private void pzoptBr22_setNotRendered(IsoGridSquare square) { // pzopt: B22, no store where the info already holds None / 0
      if (square != null) { // pzopt
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
         List<IsoObject> objects = square.getObjects(); // pzopt
         int size = objects.size(); // pzopt

         for (int i = 0; i < size; i++) { // pzopt
            IsoObject object = objects.get(i); // pzopt
            ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
            if (renderInfo.layer != ObjectRenderLayer.None) { // pzopt
               renderInfo.layer = ObjectRenderLayer.None; // pzopt
            } // pzopt
            if (Float.floatToRawIntBits(renderInfo.targetAlpha) != 0) { // pzopt
               renderInfo.targetAlpha = 0.0F; // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void setNotRendered(IsoGridSquare square) {
      if (square != null) {
         int playerIndex = IsoCamera.frameState.playerIndex;
         List<IsoObject> objects = square.getObjects();
         int size = objects.size();

         for (int i = 0; i < size; i++) {
            IsoObject object = objects.get(i);
            ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
            renderInfo.layer = ObjectRenderLayer.None;
            renderInfo.targetAlpha = 0.0F;
         }
      }
   }

   /**
    * pzopt: loops=X6, the layer questions below in the same order with everything they share asked once: the square's water, the
    * two floor tests, the reasons to draw an object per frame and the wall side. A floor is settled after its first few compares.
    */
   private ObjectRenderLayer pzoptRenderLayer(IsoObject object) { // pzopt: loops=X6
      if (!object.getDoRender()) { // pzopt: loops=X6
         return ObjectRenderLayer.None; // pzopt: loops=X6
      } // pzopt: loops=X6
      if (object instanceof IsoWorldInventoryObject) { // pzopt: loops=X6
         return ObjectRenderLayer.WorldInventoryObject; // pzopt: loops=X6
      } // pzopt: loops=X6
      IsoSprite sprite = object.sprite; // pzopt: loops=X6
      IsoGridSquare square = object.square; // pzopt: loops=X6
      boolean flat = sprite != null && (sprite.solidfloor || sprite.renderLayer == 1); // pzopt: loops=X6
      boolean dry = square != null && (square.z != 0 || square.getWater() == null); // pzopt: loops=X6
      if (sprite != null && (sprite.solidfloor && !dry || sprite.getProperties().has(IsoFlagType.transparentFloor)) && this.isObjectRenderLayer_TranslucentFloor(object)) { // pzopt: loops=X6
         return ObjectRenderLayer.TranslucentFloor; // pzopt: loops=X6
      } // pzopt: loops=X6
      boolean fire = object instanceof IsoFire; // pzopt: loops=X6
      if (dry) { // pzopt: loops=X6
         if ((sprite == null || flat && sprite.getProperties().getSlopedSurfaceDirection() == null) && !fire && !(object instanceof IsoCarBatteryCharger) // pzopt: loops=X6
            && !FBORenderCutaways.getInstance().shouldHideElevatedFloor(IsoCamera.frameState.playerIndex, object)) { // pzopt: loops=X6
            return ObjectRenderLayer.Floor; // pzopt: loops=X6
         } // pzopt: loops=X6
      } else if (this.isObjectRenderLayer_Floor(object)) { // pzopt: loops=X6
         return ObjectRenderLayer.Floor; // pzopt: loops=X6
      } // pzopt: loops=X6
      boolean grass = sprite != null && (sprite.isBush || sprite.canBeRemoved || sprite.attachedFloor); // pzopt: loops=X6
      if (grass && square.flattenGrassEtc) { // pzopt: loops=X6
         return ObjectRenderLayer.Vegetation; // pzopt: loops=X6
      } // pzopt: loops=X6
      if (object instanceof IsoCurtain) { // pzopt: loops=X6
         ObjectRenderLayer curtain = this.pzoptCurtainLayer(object); // pzopt: loops=X6
         if (curtain != null) { // pzopt: loops=X6
            return curtain; // pzopt: loops=X6
         } // pzopt: loops=X6
      } // pzopt: loops=X6

      boolean perFrameTile = pzoptPerFrameTranslucentTile(object); // pzopt: loops=X6
      boolean each = perFrameTile || object.isAnimating(); // pzopt: loops=X6
      if (!each) { // pzopt: loops=X6
         if (Core.getInstance().getOptionDoWindSpriteEffects()) { // pzopt: loops=X6
            each = object instanceof IsoTree || object.getWindRenderEffects() != null; // pzopt: loops=X6
         } else if (object instanceof IsoTree tree) { // pzopt: loops=X6
            each = (this.pzoptReachOn() ? this.pzoptTreeNeedsPerFrameAtBake(tree) : this.isTranslucentTree(object)) || this.isTreeRenderedEveryFrame(object) // pzopt: loops=X6
               || object.getObjectRenderEffects() != null; // pzopt: loops=X6
         } // pzopt: loops=X6
         each = each || object.getObjectRenderEffectsToApply() != null || object instanceof IsoTree tree && tree.fadeAlpha < 1.0F && !this.pzoptReachOn(); // pzopt: loops=X6
      } // pzopt: loops=X6

      boolean out = fire || square.z >= 1000 && (sprite == null || !sprite.alwaysDraw); // pzopt: loops=X6
      if (square.z == 999 && sprite != null && square.z == PZMath.fastfloor(IsoCamera.getCameraCharacterZ())) { // pzopt: loops=X6
         IsoObjectType t = sprite.getTileType(); // pzopt: loops=X6
         out |= t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT; // pzopt: loops=X6
      } // pzopt: loops=X6
      boolean climbing = sprite != null && !sprite.solidfloor && IsoPlayer.getInstance().isClimbing(); // pzopt: loops=X6
      boolean southEast = square.isSpriteOnSouthOrEastWall(object); // pzopt: loops=X6
      boolean pane = object instanceof IsoWindow || object instanceof IsoDoor door && door.getProperties() != null && door.getProperties().has("doorTrans"); // pzopt: loops=X6
      int obscures = -1; // pzopt: loops=X6
      if (!each && !southEast && !(object instanceof IsoMannequin mannequin && mannequin.shouldRenderEachFrame()) // pzopt: loops=X6
         && (climbing || !out && !(flat && sprite.getProperties().getSlopedSurfaceDirection() == null)) // pzopt: loops=X6
         && (!pane || pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled())) { // pzopt: loops=X6
         obscures = this.pzoptObscures(object, sprite, square) ? 1 : 0; // pzopt: loops=X6
         if (obscures == 0) { // pzopt: loops=X6
            return ObjectRenderLayer.MinusFloor; // pzopt: loops=X6
         } // pzopt: loops=X6
      } // pzopt: loops=X6
      if (southEast && !grass && !pane && (climbing || !out && !flat)) { // pzopt: loops=X6
         return perFrameTile ? ObjectRenderLayer.TranslucentSE : ObjectRenderLayer.MinusFloorSE; // pzopt: loops=X6
      } // pzopt: loops=X6
      return each || fire || pane || obscures == 1 || obscures < 0 && this.pzoptObscures(object, sprite, square) ? ObjectRenderLayer.Translucent : ObjectRenderLayer.None; // pzopt: loops=X6
   } // pzopt: loops=X6

   private boolean pzoptObscures(IsoObject object, IsoSprite sprite, IsoGridSquare square) { // pzopt: loops=X6
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt: loops=X6
      FBORenderCell.PerPlayerData data = this.perPlayerData[playerIndex]; // pzopt: loops=X6
      return sprite != null && (sprite.solid || sprite.solidTrans) // pzopt: loops=X6
         && (object.getAlpha(playerIndex) < 1.0F && data.isFadingInSquare(square) || data.isSquareObscuringPlayer(square)); // pzopt: loops=X6
   } // pzopt: loops=X6

   private static final ThreadLocal<boolean[]> pzoptStockLayer = pzopt.LoopCheck.ON ? ThreadLocal.withInitial(() -> new boolean[1]) : null; // pzopt: devLoopCheck, loops=X6, per thread: the bake workers ask at the same time

   private ObjectRenderLayer calculateObjectRenderLayer(IsoObject object) {
      if (pzopt.GlassShatter.holding) { // pzopt: glassShatter, a broken window's new tile waits for its flying pieces, then fades in
         int pzoptGlass = pzopt.GlassShatter.tileState(object); // pzopt
         if (pzoptGlass != 0) { // pzopt
            return pzoptGlass == 1 ? ObjectRenderLayer.None : ObjectRenderLayer.Translucent; // pzopt
         } // pzopt
      } // pzopt
      if (pzopt.RealTrees.hasBush(object) && object.getDoRender()) return ObjectRenderLayer.Translucent; // pzopt: realBushes, a model is drawn each frame
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_X6) && !(pzopt.LoopCheck.ON && pzoptStockLayer.get()[0])) { // pzopt: loops=X6
         ObjectRenderLayer layer = this.pzoptRenderLayer(object); // pzopt: loops=X6
         if (pzopt.LoopCheck.ON) { // pzopt: loops=X6
            pzoptStockLayer.get()[0] = true; // pzopt: loops=X6
            ObjectRenderLayer stock = this.calculateObjectRenderLayer(object); // pzopt: loops=X6
            pzoptStockLayer.get()[0] = false; // pzopt: loops=X6
            // IsoPuddlesGeometry.shouldRender can answer false once and true from then on (it leaves its work behind), so the second asker may see
            // another square than the first: a difference counts only when both, asked again, still differ. // pzopt: loops=X6
            boolean same = layer == stock; // pzopt: loops=X6
            if (!same) { // pzopt: loops=X6
               ObjectRenderLayer newAgain = this.pzoptRenderLayer(object); // pzopt: loops=X6
               pzoptStockLayer.get()[0] = true; // pzopt: loops=X6
               same = newAgain == this.calculateObjectRenderLayer(object); // pzopt: loops=X6
               pzoptStockLayer.get()[0] = false; // pzopt: loops=X6
            } // pzopt: loops=X6
            pzopt.LoopCheck.count(pzopt.LoopAb.I_X6, same, () -> { // pzopt: loops=X6
               ObjectRenderLayer again = this.pzoptRenderLayer(object); // pzopt: loops=X6
               pzoptStockLayer.get()[0] = true; // pzopt: loops=X6
               ObjectRenderLayer stockAgain = this.calculateObjectRenderLayer(object); // pzopt: loops=X6
               pzoptStockLayer.get()[0] = false; // pzopt: loops=X6
               int pn = IsoCamera.frameState.playerIndex; // pzopt: loops=X6
               return "new " + layer + " stock " + stock + " again new " + again + " stock " + stockAgain + " " + object.getClass().getSimpleName() + " " + (object.sprite == null ? null : object.sprite.name) // pzopt: loops=X6
                  + " at " + object.square.x + "," + object.square.y + "," + object.square.z + " thread " + Thread.currentThread().getName() + " alpha " + object.getAlpha(pn) // pzopt: loops=X6
                  + (object instanceof IsoTree t ? " fade " + t.fadeAlpha + " ready " + pzoptTreeTextureReady(object) : "") + " fx " + (object.getObjectRenderEffectsToApply() != null) + " wind " + (object.getWindRenderEffects() != null) // pzopt: loops=X6
                  + " anim " + object.isAnimating() + " tile " + pzoptPerFrameTranslucentTile(object) + " SE " + object.square.isSpriteOnSouthOrEastWall(object) // pzopt: loops=X6
                  + (object.sprite == null ? "" : " solidfloor " + object.sprite.solidfloor + " layer " + object.sprite.renderLayer + " slope " + object.sprite.getProperties().getSlopedSurfaceDirection() + " solid " + object.sprite.solid + object.sprite.solidTrans); // pzopt: loops=X6
            }); // pzopt: loops=X6
         } // pzopt: loops=X6
         return layer; // pzopt: loops=X6
      } // pzopt: loops=X6
      if (!object.getDoRender()) {
         return ObjectRenderLayer.None;
      } else if (object instanceof IsoWorldInventoryObject) {
         return ObjectRenderLayer.WorldInventoryObject;
      } else if (this.isObjectRenderLayer_TranslucentFloor(object)) {
         return ObjectRenderLayer.TranslucentFloor;
      } else if (this.isObjectRenderLayer_Floor(object)) {
         return ObjectRenderLayer.Floor;
      } else if (this.isObjectRenderLayer_Vegetation(object)) {
         return ObjectRenderLayer.Vegetation;
      }

      ObjectRenderLayer pzoptCurtainLayer = this.pzoptCurtainLayer(object); // pzopt: issue #4
      if (pzoptCurtainLayer != null) {
         return pzoptCurtainLayer;
      }

      if (this.isObjectRenderLayer_MinusFloor(object)) {
         return ObjectRenderLayer.MinusFloor;
      } else if (this.isObjectRenderLayer_MinusFloorSE(object)) {
         return pzoptPerFrameTranslucentTile(object) ? ObjectRenderLayer.TranslucentSE : ObjectRenderLayer.MinusFloorSE;
      } else {
         return this.isObjectRenderLayer_Translucent(object) ? ObjectRenderLayer.Translucent : ObjectRenderLayer.None;
      }
   }

   /**
    * pzopt: a curtain hanging in front of the window (or door) on its own square draws in the same pass as that
    * window: baked when the window bakes, per frame when the window is per frame (issue #4). The window comes
    * before the curtain in the square's object list (IsoCurtain.getObjectAttachedTo searches backwards), so its
    * layer for this pass is already decided, including the fading / obscuring-player cases that send a baked window
    * per frame for a while. Stock draws both per frame in object order with depth writes off and never compares
    * their depths; a curtain in one pass and its window in the other depth-tests a per-frame sprite against the
    * composited chunk texture, where the two sample the 8-bit wall depth texture at slightly different positions
    * and the glass z-fights through the closed curtain. Returns null when the stock rules apply (both bake keys
    * off, curtainS / curtainE behind the next square's wall, sheet-door curtains, nothing attached).
    */
   private ObjectRenderLayer pzoptCurtainLayer(IsoObject object) {
      if (!(object instanceof IsoCurtain curtain) || !pzopt.Overrides.enabled()) {
         return null;
      }
      if (!pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && !pzopt.Config.TRANSLUCENT_TILES_IN_CHUNK_TEXTURE) {
         return null;
      }
      IsoObjectType type = curtain.getType();
      if (type != IsoObjectType.curtainN && type != IsoObjectType.curtainW || curtain.getSpriteModel() != null) {
         return null;
      }
      IsoObject attached = curtain.getObjectAttachedTo();
      if (attached == null || attached.square != object.square) {
         return null;
      }
      ObjectRenderLayer layer = attached.getRenderInfo(IsoCamera.frameState.playerIndex).layer;
      return layer == ObjectRenderLayer.MinusFloor || layer == ObjectRenderLayer.Translucent ? layer : null;
   }

   private boolean isObjectRenderLayer_Floor(IsoObject object) {
      IsoGridSquare square = object.square;
      if (square == null) {
         return false;
      }

      boolean bDoIt = true;
      if (object.sprite != null && !object.sprite.solidfloor && object.sprite.renderLayer != 1) {
         bDoIt = false;
      }

      if (object instanceof IsoFire || object instanceof IsoCarBatteryCharger) {
         bDoIt = false;
      }

      IsoWaterGeometry water = square.z == 0 ? square.getWater() : null;
      if (IsoWater.getInstance().getShaderEnable()
         && water != null
         && water.isValid()
         && object.sprite != null
         && object.sprite.properties.has(IsoFlagType.water)) {
         bDoIt = water.isbShore();
      }

      if (bDoIt && IsoWater.getInstance().getShaderEnable() && water != null && water.isValid() && !water.isbShore()) {
         IsoObject waterObj = square.getWaterObject();
         bDoIt = waterObj != null && waterObj.getObjectIndex() < object.getObjectIndex();
      }

      if (bDoIt && object.sprite != null && object.sprite.getProperties().getSlopedSurfaceDirection() != null) {
         return false;
      }

      int playerIndex = IsoCamera.frameState.playerIndex;
      return FBORenderCutaways.getInstance().shouldHideElevatedFloor(playerIndex, object) ? false : bDoIt;
   }

   private boolean isObjectRenderLayer_Vegetation(IsoObject object) {
      IsoGridSquare square = object.square;
      boolean bGrassEtc = object.sprite != null && (object.sprite.isBush || object.sprite.canBeRemoved || object.sprite.attachedFloor);
      return bGrassEtc && square.flattenGrassEtc;
   }

   private boolean pzoptBr24_isObjectRenderLayer_MinusFloor(IsoObject object) { // pzopt: B24, square.z >= 1000 and square.z == 999 never hold (levels are -32..31)
      IsoSprite sprite = object.getSprite(); // pzopt
      if (pzoptPerFrameTranslucentTile(object)) { // pzopt
         return false; // pzopt
      } // pzopt

      if (object.isAnimating()) { // pzopt
         return false; // pzopt
      } // pzopt

      if (Core.getInstance().getOptionDoWindSpriteEffects()) { // pzopt
         if (object instanceof IsoTree) { // pzopt
            return false; // pzopt
         } // pzopt

         if (object.getWindRenderEffects() != null) { // pzopt
            return false; // pzopt
         } // pzopt
      } else { // pzopt
         if ((object instanceof IsoTree pzoptTree && this.pzoptReachOn() ? this.pzoptTreeNeedsPerFrameAtBake(pzoptTree) : this.isTranslucentTree(object)) || this.isTreeRenderedEveryFrame(object)) { // pzopt: treeCutawayReach
            return false; // pzopt
         } // pzopt

         if (object instanceof IsoTree && object.getObjectRenderEffects() != null) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt

      if (object.getObjectRenderEffectsToApply() != null) { // pzopt
         return false; // pzopt
      } else if (object instanceof IsoTree isoTree && isoTree.fadeAlpha < 1.0F && !this.pzoptReachOn()) { // pzopt: treeCutawayReach, its need above covers the fade
         return false; // pzopt
      } else { // pzopt
         IsoMannequin mannequin = (IsoMannequin)Type.tryCastTo(object, IsoMannequin.class); // pzopt
         if (mannequin != null && mannequin.shouldRenderEachFrame()) { // pzopt
            return false; // pzopt
         } // pzopt

         IsoGridSquare square = object.square; // pzopt
         boolean bDoIt = true; // pzopt
         IsoObjectType t = IsoObjectType.MAX; // pzopt
         if (sprite != null) { // pzopt
            t = sprite.getTileType(); // pzopt
         } // pzopt

         if (sprite != null && (sprite.solidfloor || sprite.renderLayer == 1) && sprite.getProperties().getSlopedSurfaceDirection() == null) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         if (object instanceof IsoFire) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt


         boolean bGrassEtc = sprite != null && (sprite.isBush || sprite.canBeRemoved || sprite.attachedFloor); // pzopt
         if (bGrassEtc && square.flattenGrassEtc) { // pzopt
            return false; // pzopt
         } // pzopt


         if (sprite != null && !sprite.solidfloor && IsoPlayer.getInstance().isClimbing()) { // pzopt
            bDoIt = true; // pzopt
         } // pzopt

         if (square.isSpriteOnSouthOrEastWall(object)) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         // pzopt: with windowsInChunkTexture, windows and glass doors bake like walls; they are still drawn per
         // frame while fading / obscuring the player (the clause below), and the obscuring set invalidates their // pzopt
         // chunk level (flag 8192) when it changes // pzopt
         boolean pzoptBake = pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled(); // pzopt
         boolean bTranslucent = !pzoptBake && object instanceof IsoWindow; // pzopt
         IsoDoor door = (IsoDoor)Type.tryCastTo(object, IsoDoor.class); // pzopt
         bTranslucent |= !pzoptBake && door != null && door.getProperties() != null && door.getProperties().has("doorTrans"); // pzopt
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
         bTranslucent |= sprite != null // pzopt
            && (sprite.solid || sprite.solidTrans) // pzopt
            && (object.getAlpha(playerIndex) < 1.0F && perPlayerData1.isFadingInSquare(square) || perPlayerData1.isSquareObscuringPlayer(square)); // pzopt
         if (bTranslucent) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         return bDoIt; // pzopt
      } // pzopt
   } // pzopt

   private boolean pzoptBr24c_isObjectRenderLayer_MinusFloor(IsoObject object) { // pzopt: B24, check form: square.z >= 1000 and square.z == 999 never hold (levels are -32..31)
      IsoSprite sprite = object.getSprite(); // pzopt
      if (pzoptPerFrameTranslucentTile(object)) { // pzopt
         return false; // pzopt
      } // pzopt

      if (object.isAnimating()) { // pzopt
         return false; // pzopt
      } // pzopt

      if (Core.getInstance().getOptionDoWindSpriteEffects()) { // pzopt
         if (object instanceof IsoTree) { // pzopt
            return false; // pzopt
         } // pzopt

         if (object.getWindRenderEffects() != null) { // pzopt
            return false; // pzopt
         } // pzopt
      } else { // pzopt
         if ((object instanceof IsoTree pzoptTree && this.pzoptReachOn() ? this.pzoptTreeNeedsPerFrameAtBake(pzoptTree) : this.isTranslucentTree(object)) || this.isTreeRenderedEveryFrame(object)) { // pzopt: treeCutawayReach
            return false; // pzopt
         } // pzopt

         if (object instanceof IsoTree && object.getObjectRenderEffects() != null) { // pzopt
            return false; // pzopt
         } // pzopt
      } // pzopt

      if (object.getObjectRenderEffectsToApply() != null) { // pzopt
         return false; // pzopt
      } else if (object instanceof IsoTree isoTree && isoTree.fadeAlpha < 1.0F && !this.pzoptReachOn()) { // pzopt: treeCutawayReach, its need above covers the fade
         return false; // pzopt
      } else { // pzopt
         IsoMannequin mannequin = (IsoMannequin)Type.tryCastTo(object, IsoMannequin.class); // pzopt
         if (mannequin != null && mannequin.shouldRenderEachFrame()) { // pzopt
            return false; // pzopt
         } // pzopt

         IsoGridSquare square = object.square; // pzopt
         boolean bDoIt = true; // pzopt
         IsoObjectType t = IsoObjectType.MAX; // pzopt
         if (sprite != null) { // pzopt
            t = sprite.getTileType(); // pzopt
         } // pzopt

         if (sprite != null && (sprite.solidfloor || sprite.renderLayer == 1) && sprite.getProperties().getSlopedSurfaceDirection() == null) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         if (object instanceof IsoFire) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         pzopt.Br.check(24, false, square.z >= 999); // pzopt: B24, the check run sees the level range it relies on

         boolean bGrassEtc = sprite != null && (sprite.isBush || sprite.canBeRemoved || sprite.attachedFloor); // pzopt
         if (bGrassEtc && square.flattenGrassEtc) { // pzopt
            return false; // pzopt
         } // pzopt


         if (sprite != null && !sprite.solidfloor && IsoPlayer.getInstance().isClimbing()) { // pzopt
            bDoIt = true; // pzopt
         } // pzopt

         if (square.isSpriteOnSouthOrEastWall(object)) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         // pzopt: with windowsInChunkTexture, windows and glass doors bake like walls; they are still drawn per
         // frame while fading / obscuring the player (the clause below), and the obscuring set invalidates their // pzopt
         // chunk level (flag 8192) when it changes // pzopt
         boolean pzoptBake = pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled(); // pzopt
         boolean bTranslucent = !pzoptBake && object instanceof IsoWindow; // pzopt
         IsoDoor door = (IsoDoor)Type.tryCastTo(object, IsoDoor.class); // pzopt
         bTranslucent |= !pzoptBake && door != null && door.getProperties() != null && door.getProperties().has("doorTrans"); // pzopt
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
         bTranslucent |= sprite != null // pzopt
            && (sprite.solid || sprite.solidTrans) // pzopt
            && (object.getAlpha(playerIndex) < 1.0F && perPlayerData1.isFadingInSquare(square) || perPlayerData1.isSquareObscuringPlayer(square)); // pzopt
         if (bTranslucent) { // pzopt
            bDoIt = false; // pzopt
         } // pzopt

         return bDoIt; // pzopt
      } // pzopt
   } // pzopt

   private boolean isObjectRenderLayer_MinusFloor(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      if (pzoptPerFrameTranslucentTile(object)) {
         return false;
      }

      if (object.isAnimating()) {
         return false;
      }

      if (Core.getInstance().getOptionDoWindSpriteEffects()) {
         if (object instanceof IsoTree) {
            return false;
         }

         if (object.getWindRenderEffects() != null) {
            return false;
         }
      } else {
         if ((object instanceof IsoTree pzoptTree && this.pzoptReachOn() ? this.pzoptTreeNeedsPerFrameAtBake(pzoptTree) : this.isTranslucentTree(object)) || this.isTreeRenderedEveryFrame(object)) { // pzopt: treeCutawayReach
            return false;
         }

         if (object instanceof IsoTree && object.getObjectRenderEffects() != null) {
            return false;
         }
      }

      if (object.getObjectRenderEffectsToApply() != null) {
         return false;
      } else if (object instanceof IsoTree isoTree && isoTree.fadeAlpha < 1.0F && !this.pzoptReachOn()) { // pzopt: treeCutawayReach, its need above covers the fade
         return false;
      } else {
         IsoMannequin mannequin = (IsoMannequin)Type.tryCastTo(object, IsoMannequin.class);
         if (mannequin != null && mannequin.shouldRenderEachFrame()) {
            return false;
         }

         IsoGridSquare square = object.square;
         boolean bDoIt = true;
         IsoObjectType t = IsoObjectType.MAX;
         if (sprite != null) {
            t = sprite.getTileType();
         }

         if (sprite != null && (sprite.solidfloor || sprite.renderLayer == 1) && sprite.getProperties().getSlopedSurfaceDirection() == null) {
            bDoIt = false;
         }

         if (object instanceof IsoFire) {
            bDoIt = false;
         }

         int maxZ = 1000;
         if (square.z >= 1000 && (sprite == null || !sprite.alwaysDraw)) {
            bDoIt = false;
         }

         boolean bGrassEtc = sprite != null && (sprite.isBush || sprite.canBeRemoved || sprite.attachedFloor);
         if (bGrassEtc && square.flattenGrassEtc) {
            return false;
         }

         if (sprite != null
            && (t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT)
            && square.z == 999
            && square.z == PZMath.fastfloor(IsoCamera.getCameraCharacterZ())) {
            bDoIt = false;
         }

         if (sprite != null && !sprite.solidfloor && IsoPlayer.getInstance().isClimbing()) {
            bDoIt = true;
         }

         if (square.isSpriteOnSouthOrEastWall(object)) {
            bDoIt = false;
         }

         // pzopt: with windowsInChunkTexture, windows and glass doors bake like walls; they are still drawn per
         // frame while fading / obscuring the player (the clause below), and the obscuring set invalidates their
         // chunk level (flag 8192) when it changes
         boolean pzoptBake = pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled();
         boolean bTranslucent = !pzoptBake && object instanceof IsoWindow;
         IsoDoor door = (IsoDoor)Type.tryCastTo(object, IsoDoor.class);
         bTranslucent |= !pzoptBake && door != null && door.getProperties() != null && door.getProperties().has("doorTrans");
         int playerIndex = IsoCamera.frameState.playerIndex;
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
         bTranslucent |= sprite != null
            && (sprite.solid || sprite.solidTrans)
            && (object.getAlpha(playerIndex) < 1.0F && perPlayerData1.isFadingInSquare(square) || perPlayerData1.isSquareObscuringPlayer(square));
         if (bTranslucent) {
            bDoIt = false;
         }

         return bDoIt;
      }
   }

   private boolean isObjectRenderLayer_MinusFloorSE(IsoObject object) {
      IsoGridSquare square = object.square;
      boolean bDoIt = true;
      IsoObjectType t = IsoObjectType.MAX;
      if (object.sprite != null) {
         t = object.sprite.getTileType();
      }

      if (object.sprite != null && (object.sprite.solidfloor || object.sprite.renderLayer == 1)) {
         bDoIt = false;
      }

      if (object instanceof IsoFire) {
         bDoIt = false;
      }

      int maxZ = 1000;
      if (square.z >= 1000 && (object.sprite == null || !object.sprite.alwaysDraw)) {
         bDoIt = false;
      }

      boolean bGrassEtc = object.sprite != null && (object.sprite.isBush || object.sprite.canBeRemoved || object.sprite.attachedFloor);
      if (bGrassEtc) {
         return false;
      }

      if (object.sprite != null
         && (t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT)
         && square.z == 999
         && square.z == PZMath.fastfloor(IsoCamera.getCameraCharacterZ())) {
         bDoIt = false;
      }

      if (object.sprite != null && !object.sprite.solidfloor && IsoPlayer.getInstance().isClimbing()) {
         bDoIt = true;
      }

      if (!square.isSpriteOnSouthOrEastWall(object)) {
         bDoIt = false;
      }

      boolean bTranslucent = object instanceof IsoWindow;
      IsoDoor door = (IsoDoor)Type.tryCastTo(object, IsoDoor.class);
      bTranslucent |= door != null && door.getProperties() != null && door.getProperties().has("doorTrans");
      if (bTranslucent) {
         bDoIt = false;
      }

      return bDoIt;
   }

   private boolean isObjectRenderLayer_TranslucentFloor(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      if (FBORenderCutaways.getInstance().shouldHideElevatedFloor(playerIndex, object)) {
         return false;
      }

      boolean bTranslucent = object.getSprite() != null && object.getSprite().getProperties().has(IsoFlagType.transparentFloor);
      if (object.getSprite() != null
         && object.getSprite().solidfloor
         && IsoWater.getInstance().getShaderEnable()
         && DebugOptions.instance.terrain.renderTiles.isoGridSquare.shoreFade.getValue()) {
         IsoWaterGeometry water = object.square.z == 0 ? object.square.getWater() : null;
         boolean isShore = water != null && water.isbShore();
         if (isShore) {
            return true;
         }
      }

      return bTranslucent;
   }

   /**
    * pzopt: tiles whose definition says Translucent (depthFlags bit 2) are drawn per frame unless translucentTilesInChunkTexture
    * bakes them. Light fixtures with a lit sprite (HasLightOnSprite) stay per frame with translucentLightsPerFrame: baked, their
    * "on" sprite moves to the animated-attachments pass, which pulls it 5e-5 towards the camera (IsoSprite.startTileDepthShader)
    * to win over its own baked lamp, and a ceiling fixture's top lies in the plane of the floor above, so the lit tubes of the
    * Fossoil canopy showed through its roof and flickered with the zoom (2026-09-28). Per frame, like stock, no pull. Glass
    * tiles stay per frame with glassTilesPerFrame (pzopt.GlassTiles): baked, the pane writes its depth and hides the
    * characters standing behind it, which stock draws first and blends the pane over (2026-10-01). Tiles lying on the floor
    * stay per frame with floorDecalsPerFrame (pzopt.FloorDecals): baked, a manhole cover sat under the puddle pass, which
    * z-fought with it in bands; stock draws it after the puddles (2026-10-05). Pieces of a multi-square sprite grid stay per
    * frame with translucentGridsPerFrame: baked, the ground showed through picnic tables (camping_01_8..11, 2 x 2 squares),
    * large metal shelves and rugs in wedges along the seams between their pieces; stock draws them in the translucent pass
    * with LEQUAL and no depth writes (Discord "Broken textures for picnic tables", 2026-10-25). All of them stay per frame
    * while there is fog (fogTilesPerFrame, pzopt.FogTiles): the fog is tested against the depth a baked tile wrote (2026-12-23).
    */
   private static boolean pzoptMultiSquareGrid(IsoSprite sprite) {
      zombie.iso.sprite.IsoSpriteGrid grid = sprite.getSpriteGrid();
      return grid != null && grid.getWidth() * grid.getHeight() > 1;
   }

   private static boolean pzoptPerFrameTranslucentTile(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      if (pzopt.Mirrors.perFrame(sprite)) { // pzopt: mirrors, a mirror tile draws per frame (its glass gets the reflection over it)
         return true; // pzopt
      } // pzopt
      if (sprite == null || (sprite.depthFlags & 2) == 0) {
         return false;
      }
      if (!(pzopt.Config.TRANSLUCENT_TILES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled())) {
         return true;
      }
      if (pzopt.FogTiles.perFrame()) {
         return true; // fogTilesPerFrame: baked poles and wires stood black and sharp in the fog (2026-12-23)
      }
      if (pzopt.Config.GLASS_TILES_PER_FRAME && pzopt.GlassTiles.isGlass(sprite)) {
         return true; // glassTilesPerFrame: baked glass hid the characters behind it (2026-10-01)
      }
      if (pzopt.Config.FLOOR_DECALS_PER_FRAME && pzopt.FloorDecals.underPuddles(object, sprite)) {
         return true; // floorDecalsPerFrame: a baked manhole cover z-fought with the puddle drawn over it (2026-10-05)
      }
      if (pzopt.Config.TRANSLUCENT_GRIDS_PER_FRAME && pzoptMultiSquareGrid(sprite)) {
         return true; // translucentGridsPerFrame: baked, the ground showed through a picnic table's seams (2026-10-25)
      }
      return pzopt.Config.TRANSLUCENT_LIGHTS_PER_FRAME && sprite.getProperties().has(IsoFlagType.HasLightOnSprite);
   }

   private boolean isObjectRenderLayer_Translucent(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      if (pzoptPerFrameTranslucentTile(object)) {
         return true;
      }

      if (object instanceof IsoFire) {
         return true;
      }

      if (object.isAnimating()) {
         return true;
      }

      if (Core.getInstance().getOptionDoWindSpriteEffects()) {
         if (object instanceof IsoTree) {
            return true;
         }

         if (object.getWindRenderEffects() != null) {
            return true;
         }
      } else {
         if ((object instanceof IsoTree pzoptTree && this.pzoptReachOn() ? this.pzoptTreeNeedsPerFrameAtBake(pzoptTree) : this.isTranslucentTree(object)) || this.isTreeRenderedEveryFrame(object)) { // pzopt: treeCutawayReach
            return true;
         }

         if (object instanceof IsoTree && object.getObjectRenderEffects() != null) {
            return true;
         }
      }

      if (object.getObjectRenderEffectsToApply() != null) {
         return true;
      } else if (object instanceof IsoTree isoTree && isoTree.fadeAlpha < 1.0F && !this.pzoptReachOn()) { // pzopt: treeCutawayReach, its need above covers the fade
         return true;
      } else {
         boolean bTranslucent = object instanceof IsoWindow;
         IsoDoor door = (IsoDoor)Type.tryCastTo(object, IsoDoor.class);
         bTranslucent |= door != null && door.getProperties() != null && door.getProperties().has("doorTrans");
         int playerIndex = IsoCamera.frameState.playerIndex;
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
         return bTranslucent
            | (
               sprite != null
                  && (sprite.solid || sprite.solidTrans)
                  && (
                     object.getAlpha(playerIndex) < 1.0F && perPlayerData1.isFadingInSquare(object.square)
                        || perPlayerData1.isSquareObscuringPlayer(object.square)
                  )
            );
      }
   }

   public boolean isTreeRenderedEveryFrame(IsoObject object) {
      if (object instanceof IsoTree pzoptReal && pzopt.RealTrees.has(pzoptReal)) return true; // pzopt: realTrees, a model is drawn each frame
      // pzopt: with treesInChunkTexture a tree is only drawn per frame while it is translucent (player under it),
      // fading, or wind-animated; the rest bake into the chunk texture (checkTreeTranslucency handles the transitions)
      if (pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled() && !this.pzoptTreesPerFrameNow) {
         // a tree whose texture is still loading (the JUMBO packs arrive after the first bake at game load) draws
         // per frame until it is ready; checkTreeTranslucency then re-dirties its level so it bakes in
         return object instanceof IsoTree && !pzoptTreeTextureReady(object);
      }
      return object instanceof IsoTree;
   }

   // ---- pzopt: tree pass (Config.TREE_BAKE_PASS, pzopt.TreeBake, issue #5) ----------------------------------------

   /** Baked trees are drawn by {@link #pzoptBakeTrees} instead of the MinusFloor loop. */
   private boolean pzoptTreePassActive() {
      return pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Config.TREE_BAKE_PASS && pzopt.Overrides.enabled()
         && !this.pzoptTreesPerFrameNow && !Core.getInstance().getOptionDoWindSpriteEffects();
   }

   /**
    * pzopt: treeBakeMaxChunksPerSec. While chunks stream in faster than this, new chunk textures are baked without
    * trees and the trees draw per frame (a texture that lives a second or two is not worth baking its trees into);
    * decided once per frame so a bake and the per-frame path never disagree within a frame. Textures already baked
    * keep their trees until they re-bake for their own reasons: a tree's layer is stored in its ObjectRenderInfo at
    * bake time, and the tree-copy fingerprints re-bake neighbours whose copies went stale, so a mode flip costs no
    * re-bake burst. Counter: pzoptTreesPerFrameFrames.
    */
   private boolean pzoptTreesPerFrameNow;
   private int pzoptTreeModeFrame = -1;
   static long pzoptTreesPerFrameFrames;

   private void pzoptUpdateTreeMode() {
      int frame = IsoWorld.instance.getFrameNo();
      if (frame == this.pzoptTreeModeFrame) {
         return;
      }
      this.pzoptTreeModeFrame = frame;
      int max = pzopt.Config.TREE_BAKE_MAX_CHUNKS_PER_SEC;
      this.pzoptTreesPerFrameNow = max > 0 && pzopt.Overrides.enabled() && pzopt.ChunkRate.perSecond() > max;
      if (this.pzoptTreesPerFrameNow) {
         pzoptTreesPerFrameFrames++;
      }
   }

   /** Would this tree bake right now (the tree cases of isObjectRenderLayer_MinusFloor and IsoTree.render)? */
   private boolean pzoptTreeBakes(IsoTree tree, boolean aiming) {
      if (tree.square == null || tree.square.z >= 1000 || tree.isHighlighted() || tree.isAnimating()) {
         return false;
      }
      boolean reach = this.pzoptReachOn(); // treeCutawayReach
      if (tree.getObjectRenderEffects() != null || tree.getObjectRenderEffectsToApply() != null || tree.fadeAlpha < 1.0F && !reach) {
         return false;
      }
      return !this.isTreeRenderedEveryFrame(tree) && !(reach ? this.pzoptTreeNeedsPerFrame(tree, aiming) : this.pzoptIsTranslucentTree(tree, aiming));
   }

   private final pzopt.TreeBake.Rect pzoptTreeRect = new pzopt.TreeBake.Rect();
   private final pzopt.TreeBake.Rect pzoptTreeOwnTexture = new pzopt.TreeBake.Rect();
   private final pzopt.TreeBake.Rect pzoptTreeOtherTexture = new pzopt.TreeBake.Rect();

   /** The tree's full sprite rectangle in the logical space of chunk (wx, wy)'s texture with offsets goX / yoff. */
   private boolean pzoptTreeRect(IsoTree tree, int wx, int wy, float goX, float yoff, pzopt.TreeBake.Rect out) {
      IsoSprite sprite = tree.getSprite();
      if (sprite == null) {
         return false;
      }
      Texture texture = sprite.getTextureForCurrentFrame(tree.getForwardIsoDirection(), tree);
      if (texture == null) {
         return false;
      }
      int tileScale = Core.tileScale;
      float scale = pzopt.TreeBake.spriteScale(tileScale, texture.getWidthOrig(), texture.getHeightOrig());
      IsoGridSquare square = tree.square;
      pzopt.TreeBake.spriteRect(square.x, square.y, square.z, wx, wy, pzopt.TreeBake.offsetX(sprite.name, tileScale),
         pzopt.TreeBake.offsetY(sprite.name, tileScale), texture.getWidthOrig() * scale, texture.getHeightOrig() * scale, goX, yoff, tileScale, out);
      return true;
   }

   /** Texture-space y offset of the chunk-level texture for levels minLevel..topLevel (FBORenderChunkManager's yoff). */
   private static float pzoptTextureYOffset(int minLevel, int topLevel) {
      return (topLevel - minLevel + 1) * FBORenderChunk.PIXELS_PER_LEVEL + minLevel * FBORenderChunk.PIXELS_PER_LEVEL
         + FBORenderLevels.extraHeightForJumboTrees(minLevel, topLevel);
   }

   /**
    * The logical area of chunk {@code n}'s texture for the level group starting at {@code minLevel}, in the space of
    * the texture of chunk {@code c} (offsets goX / yoff), sized as FBORenderLevels allocates it. False when n has no
    * such level group.
    */
   private static boolean pzoptChunkTextureRect(IsoChunk n, IsoChunk c, int minLevel, float zoom, float goX, float yoff, pzopt.TreeBake.Rect out) {
      if (minLevel < 0 || minLevel < n.minLevel || minLevel > n.maxLevel) {
         return false;
      }
      int topLevel = Math.min(minLevel + 1, n.maxLevel);
      int scale = FBORenderLevels.getTextureScale(zoom);
      float w = (float)FBORenderLevels.calculateTextureWidthForLevels(minLevel, topLevel, zoom) / scale;
      float h = (float)FBORenderLevels.calculateTextureHeightForLevels(minLevel, topLevel, zoom) / scale;
      pzopt.TreeBake.neighbourTextureRect(n.wx - c.wx, n.wy - c.wy, goX, yoff, pzoptTextureYOffset(minLevel, topLevel), w, h, Core.tileScale, out);
      return true;
   }

   /** Re-bakes chunk n's texture for the level group at minLevel if it exists; a texture not yet baked pulls the trees itself. */
   private static void pzoptInvalidateTreeHolder(IsoChunk n, int minLevel, int playerIndex, float zoom, long dirt) { // pzopt: dirt, rebakeSettleMs
      FBORenderLevels renderLevels = n.getRenderLevels(playerIndex);
      if (renderLevels.getFBOForLevel(minLevel, zoom) != null) {
         renderLevels.invalidateLevel(minLevel, dirt); // pzopt
         pzopt.TreeBake.neighboursInvalidated++;
      }
   }

   /** Re-bakes every neighbour texture that holds a copy of the tree (its baked / per-frame state changed). */
   private void pzoptInvalidateTreeCopies(IsoTree tree, int playerIndex) {
      if (!pzoptTreePassActive() || tree.square == null || tree.square.chunk == null) {
         return;
      }
      IsoChunk c = tree.square.chunk;
      int minLevel = FBORenderLevels.calculateMinLevel(tree.square.z);
      float zoom = Core.getInstance().getZoom(playerIndex);
      pzopt.TreeBake.Rect sprite = this.pzoptTreeRect;
      pzopt.TreeBake.Rect own = this.pzoptTreeOwnTexture;
      pzopt.TreeBake.Rect other = this.pzoptTreeOtherTexture;
      // any frame works as long as every rectangle uses the same one: c's corner, no texture offsets
      float goX = 0.0F;
      float yoff = 0.0F;
      if (!pzoptChunkTextureRect(c, c, minLevel, zoom, goX, yoff, own) || !this.pzoptTreeRect(tree, c.wx, c.wy, goX, yoff, sprite)) {
         return;
      }
      for (int dwy = -2; dwy <= 2; dwy++) {
         for (int dwx = -2; dwx <= 2; dwx++) {
            if (dwx == 0 && dwy == 0) {
               continue;
            }
            IsoChunk n = this.cell.getChunk(c.wx + dwx, c.wy + dwy);
            if (n != null && pzoptChunkTextureRect(n, c, minLevel, zoom, goX, yoff, other) && pzopt.TreeBake.needsCopy(sprite, other, own)) {
               pzoptInvalidateTreeHolder(n, minLevel, playerIndex, zoom, 4096L); // pzopt
            }
         }
      }
   }

   /**
    * The tree pass of one chunk-level texture, run after its top level is baked: every baked tree of this chunk, and
    * every baked tree of the chunks up to two away whose sprite reaches into this texture beyond its own texture, is
    * drawn as a depth-tilted quad by pzopt.TreeBake in this texture's space and relative to this chunk's depth. Also
    * refreshes this chunk's export fingerprints: when the set of its trees needing a copy in a neighbour's texture
    * changed since its last bake (a tree chopped, grown, gone per-frame or back), that neighbour is re-baked so it
    * does not keep a stale copy.
    */
   /** pzopt: resumeShot's floor capture: this frame's bake counters, for its log line. */
   public String pzoptFrameBakeCounters() {
      return "bakes=" + this.pzoptBakesThisFrame + " creations=" + this.pzoptCreatesThisFrame + " creationsDeferred=" + this.pzoptCreatesDeferredThisFrame
         + " zoomDeferred=" + this.pzoptZoomDeferredThisFrame + " rebakes=" + this.pzoptRebakesThisFrame;
   }

   /** pzopt: resumeShot's floor capture turns occlusion culling off for its frame (FBORenderOcclusion.enabled is package-private). */
   public static boolean pzoptSetOcclusion(boolean on) {
      FBORenderOcclusion occlusion = FBORenderOcclusion.getInstance();
      boolean was = occlusion.enabled;
      occlusion.enabled = on;
      return was;
   }

   private void pzoptBakeTrees(IsoChunk c, int playerIndex, float zoom) {
      if (pzopt.ResumeShot.noTrees) {
         return; // pzopt: resumeShot's exit capture (floors, buildings): no trees
      }
      FBORenderChunk rc = FBORenderChunkManager.instance.renderChunk;
      int minLevel = rc.getMinLevel();
      int topLevel = rc.getTopLevel();
      if (minLevel < 0) {
         return;
      }
      pzopt.TreeBake.passes++;
      pzopt.VisCensus.begin(pzopt.VisCensus.P_TREE_BAKE); // pzopt: devVisCensus (mc-visible), ended at the drawer below
      float scale = rc.highRes ? 2.0F : 1.0F;
      float goX = FBORenderChunkManager.instance.getXOffset();
      float yoff = FBORenderChunkManager.instance.getYOffset();
      boolean aiming = IsoPlayer.getPlayer(playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(playerIndex).getVehicle() != null; // pzopt: as isTranslucentTree (42.21)
      int camX = PZMath.fastfloor(IsoCamera.frameState.camCharacterX);
      int camY = PZMath.fastfloor(IsoCamera.frameState.camCharacterY);
      int tileScale = Core.tileScale;
      pzopt.TreeBake.Rect sprite = this.pzoptTreeRect;
      pzopt.TreeBake.Rect own = this.pzoptTreeOwnTexture;   // this texture
      pzopt.TreeBake.Rect other = this.pzoptTreeOtherTexture; // a neighbour's texture, in this texture's space
      pzopt.TreeBake.ownTextureRect(goX, rc.w / scale, rc.h / scale, own);
      pzopt.TreeBake.Drawer drawer = null;
      int[][] exportFps = c.pzoptTreeExportFp; // pzopt: per level pair: this pass runs once for each of the chunk's textures
      if (exportFps == null) {
         exportFps = c.pzoptTreeExportFp = new int[pzopt.TreeBake.EXPORT_GROUPS][];
      }
      int[] exportFp = pzopt.TreeBake.exportSlots(exportFps, minLevel);
      int[] newFp = new int[25];
      IsoChunk[] slotChunk = new IsoChunk[25];
      for (int slot = 0; slot < 25; slot++) {
         slotChunk[slot] = slot == 12 ? c : this.cell.getChunk(c.wx + slot % 5 - 2, c.wy + slot / 5 - 2);
      }
      for (int slot = 0; slot < 25; slot++) {
         boolean ownChunk = slot == 12;
         IsoChunk n = slotChunk[slot];
         if (n == null || (!ownChunk && n.lightingNeverDone[playerIndex])) {
            continue;
         }
         // a neighbour's tree is copied only where it reaches beyond its own texture (most trees never do)
         if (!ownChunk && !pzoptChunkTextureRect(n, c, minLevel, zoom, goX, yoff, other)) {
            continue;
         }
         int z0 = Math.max(minLevel, n.minLevel);
         int z1 = Math.min(topLevel, n.maxLevel);
         for (int z = z0; z <= z1; z++) {
            IsoGridSquare[] squares = n.squares[n.squaresIndexOfLevel(z)];
            ChunkLevelData levelData = n.getCutawayDataForLevel(z);
            for (int i = 0; i < squares.length; i++) {
               IsoGridSquare square = squares[i];
               if (square == null || !square.has(IsoObjectType.tree)) {
                  continue;
               }
               IsoTree tree = square.getTree();
               if (tree == null || !this.pzoptTreeBakes(tree, aiming)) {
                  continue;
               }
               if (ownChunk && tree.getRenderInfo(playerIndex).layer != ObjectRenderLayer.MinusFloor) {
                  continue; // this bake's calculateObjectRenderInfo put it in a per-frame layer
               }
               if (!levelData.shouldRenderSquare(playerIndex, square) || FBORenderOcclusion.getInstance().isOccluded(square.x, square.y, square.z)
                     || FBORenderCutaways.getInstance().isForceRenderSquare(playerIndex, square)) {
                  continue;
               }
               if (!this.pzoptTreeRect(tree, c.wx, c.wy, goX, yoff, sprite)) {
                  continue;
               }
               if (ownChunk) {
                  // export fingerprints: which of this chunk's trees need a copy in each neighbour's texture
                  for (int e = 0; e < 25; e++) {
                     if (e != 12 && slotChunk[e] != null && pzoptChunkTextureRect(slotChunk[e], c, minLevel, zoom, goX, yoff, other)
                           && pzopt.TreeBake.needsCopy(sprite, other, own)) {
                        newFp[e] += System.identityHashCode(tree) * 31 + 1;
                     }
                  }
                  tree.renderFlag = false; // baked: what renderMinusFloor_NotDoorOrWall records for checkTreeTranslucency
                  if (!pzopt.TreeBake.overlaps(sprite, own)) {
                     continue;
                  }
               } else if (!pzopt.TreeBake.needsCopy(sprite, own, other)) {
                  continue;
               }
               if (!ownChunk) {
                  square.cacheLightInfo(); // as the stock bake does for the N / W neighbour squares it draws
               }
               if (square.getLightInfo(playerIndex) == null) {
                  continue;
               }
               if (pzopt.VisCull.treeHidden(square, tree)) continue; // pzopt: visTreeCull, a tree behind a wall of trees is left out of the bake
               // depth relative to this texture's chunk: the square's south corner, as the sprite path writes it
               float base = IsoDepthHelper.getSquareDepthData(camX, camY, square.x + 0.99F, square.y + 0.99F, z).depthStart;
               base -= IsoDepthHelper.getChunkDepthData(PZMath.fastfloor(camX / 8.0F), PZMath.fastfloor(camY / 8.0F), c.wx, c.wy, z).depthStart;
               if (base < 0.0F) {
                  continue; // a nearer chunk's tree: below this texture's depth range, its own and nearer textures hold it
               }
               base += pzopt.TreeBake.rowStagger(square.x, square.y); // pzopt: trees on one iso row never tie in depth (the striped crowns)
               ColorInfo light = this.sanitizeLightInfo(playerIndex, square);
               boolean unlit = tree.getSprite().getProperties().has(IsoFlagType.unlit) || pzopt.PixelLight.ACTIVE && !pzopt.PixelLight.unseen(square, playerIndex); // pzopt: pixelLight, trees bake unlit like the rest of the texture (pplUnseenAmbient: a never seen square's with its own light)
               float cr = unlit ? 1.0F : light.r;
               float cg = unlit ? 1.0F : light.g;
               float cb = unlit ? 1.0F : light.b;
               if (drawer == null) {
                  drawer = pzopt.TreeBake.alloc();
               }
               IsoDirections dir = tree.getForwardIsoDirection();
               // sprite.x0 / y0 is the origin the sprite path would use; each texture adds its own trim offsets
               this.pzoptAddTreeTexture(drawer, tree.getSprite().getTextureForCurrentFrame(dir, tree), sprite.x0, sprite.y0, sprite.ground, base, cr, cg, cb, tileScale, square);
               if (tree.attachedAnimSprite != null) {
                  for (int k = 0; k < tree.attachedAnimSprite.size(); k++) {
                     IsoSpriteInstance inst = tree.attachedAnimSprite.get(k);
                     this.pzoptAddTreeTexture(drawer, inst.parentSprite.getTextureForCurrentFrame(dir, tree), sprite.x0, sprite.y0, sprite.ground, base, cr, cg, cb, tileScale, square);
                  }
               }
               pzopt.TreeBake.treesDrawn++;
               if (!ownChunk) {
                  pzopt.TreeBake.copiesDrawn++;
               }
            }
         }
      }
      for (int slot = 0; slot < 25; slot++) {
         if (newFp[slot] != exportFp[slot]) {
            int before = exportFp[slot];
            exportFp[slot] = newFp[slot];
            IsoChunk e = slotChunk[slot];
            if (e != null && e != c && minLevel >= e.minLevel && minLevel <= e.maxLevel) {
               // pzopt: treeAppend. A first export (no copy of this chunk's trees in that texture yet, the usual case:
               // a newly loaded chunk next to baked ones while driving) only adds quads on top of a finished texture,
               // so they are drawn into it after the bakes of this frame instead of re-baking the whole texture.
               if (before == 0 && pzopt.Overrides.enabled() && pzopt.Config.TREE_APPEND && pzopt.TreeBake.appendAllowed() // pzopt: not under AO / sun shadows / relief (their kept per-texel term)
                     && this.pzoptQueueTreeAppend(c, e, minLevel, topLevel, playerIndex, zoom, aiming, camX, camY, tileScale)) {
                  continue;
               }
               pzoptInvalidateTreeHolder(e, minLevel, playerIndex, zoom, pzopt.BakeScheduler.SETTLE ? pzopt.BakeScheduler.DIRTY_NEIGHBOUR_TREES : 4096L); // pzopt: rebakeSettleMs
            }
         }
      }
      if (drawer != null) {
         SpriteRenderer.instance.drawGeneric(drawer);
      }
      pzopt.VisCensus.end(pzopt.VisCensus.P_TREE_BAKE); // pzopt: devVisCensus
   }

   // pzopt: treeAppend. The neighbour textures that get this frame's newly exported trees drawn on top, flushed
   // before FBORenderChunkManager.endFrame composites them (each entry: the texture, its chunk, the quads).
   private final java.util.ArrayList<Object[]> pzoptTreeAppends = new java.util.ArrayList<>();

   /**
    * pzopt: treeAppend. Lists the trees of chunk {@code c} that reach into neighbour {@code e}'s finished texture
    * as quads in that texture's space, to be drawn into it later this frame. False when the texture must be
    * re-baked instead (none, dirty, off screen): the caller invalidates it as before.
    */
   private boolean pzoptQueueTreeAppend(IsoChunk c, IsoChunk e, int minLevel, int topLevel, int playerIndex, float zoom,
                                        boolean aiming, int camX, int camY, int tileScale) {
      FBORenderLevels levelsE = e.getRenderLevels(playerIndex);
      FBORenderChunk rcE = levelsE.getFBOForLevel(minLevel, zoom);
      if (rcE == null) {
         return true; // no texture: its first bake pulls the trees itself (the invalidation would do nothing either)
      }
      boolean pzoptHeldE = pzopt.BakeScheduler.SETTLE && levelsE.isDirty(minLevel, zoom); // pzopt: rebakeSettleMs, a texture that only waits for its light / seam / tree re-bake still takes the quads now
      if ((pzoptHeldE ? levelsE.isDirty(minLevel, ~pzopt.BakeScheduler.SETTLE_DIRT, zoom) : levelsE.isDirty(minLevel, zoom)) || !levelsE.isOnScreen(minLevel) || rcE.tex == null || rcE.getMinLevel() != minLevel
            || pzopt.FarLod.SHRINK && !pzopt.FarLod.takesTrees(rcE)) { // pzopt: chunkShrink
         return false;
      }
      float scaleE = rcE.highRes ? 2.0F : 1.0F;
      float goX = rcE.w / 2.0F; // FBORenderChunkManager.beginRenderChunkLevel's xoff / yoff for this texture
      float yoff = (rcE.getTopLevel() - rcE.getMinLevel() + 1) * FBORenderChunk.PIXELS_PER_LEVEL
         + rcE.getMinLevel() * FBORenderChunk.PIXELS_PER_LEVEL + FBORenderLevels.extraHeightForJumboTrees(rcE.getMinLevel(), rcE.getTopLevel());
      pzopt.TreeBake.Rect sprite = this.pzoptTreeAppendSprite;
      pzopt.TreeBake.Rect ownE = this.pzoptTreeAppendOwn;
      pzopt.TreeBake.Rect otherC = this.pzoptTreeAppendOther;
      pzopt.TreeBake.ownTextureRect(goX, rcE.w / scaleE, rcE.h / scaleE, ownE);
      if (!pzoptChunkTextureRect(c, e, minLevel, zoom, goX, yoff, otherC)) {
         return true;
      }
      pzopt.TreeBake.Drawer drawer = null;
      int z0 = Math.max(minLevel, c.minLevel);
      int z1 = Math.min(rcE.getTopLevel(), c.maxLevel); // the levels that texture holds, as its own bake walks them
      for (int z = z0; z <= z1; z++) {
         IsoGridSquare[] squares = c.squares[c.squaresIndexOfLevel(z)];
         ChunkLevelData levelData = c.getCutawayDataForLevel(z);
         for (int i = 0; i < squares.length; i++) {
            IsoGridSquare square = squares[i];
            if (square == null || !square.has(IsoObjectType.tree)) {
               continue;
            }
            IsoTree tree = square.getTree();
            if (tree == null || !this.pzoptTreeBakes(tree, aiming) || tree.getRenderInfo(playerIndex).layer != ObjectRenderLayer.MinusFloor) {
               continue;
            }
            if (!levelData.shouldRenderSquare(playerIndex, square) || FBORenderOcclusion.getInstance().isOccluded(square.x, square.y, square.z)
                  || FBORenderCutaways.getInstance().isForceRenderSquare(playerIndex, square)) {
               continue;
            }
            // the same tree in the neighbour texture's space; drawn only where it reaches beyond its own texture
            if (!this.pzoptTreeRect(tree, e.wx, e.wy, goX, yoff, sprite) || !pzopt.TreeBake.needsCopy(sprite, ownE, otherC)) {
               continue;
            }
            if (square.getLightInfo(playerIndex) == null) {
               continue;
            }
            float base = IsoDepthHelper.getSquareDepthData(camX, camY, square.x + 0.99F, square.y + 0.99F, z).depthStart;
            base -= IsoDepthHelper.getChunkDepthData(PZMath.fastfloor(camX / 8.0F), PZMath.fastfloor(camY / 8.0F), e.wx, e.wy, z).depthStart;
            if (base < 0.0F) {
               continue;
            }
            base += pzopt.TreeBake.rowStagger(square.x, square.y); // pzopt: as in pzoptBakeTrees, the same offset in every texture
            ColorInfo light = this.sanitizeLightInfo(playerIndex, square);
            boolean unlit = tree.getSprite().getProperties().has(IsoFlagType.unlit) || pzopt.PixelLight.ACTIVE && !pzopt.PixelLight.unseen(square, playerIndex); // pzopt: pixelLight, trees bake unlit like the rest of the texture (pplUnseenAmbient: a never seen square's with its own light)
            float cr = unlit ? 1.0F : light.r;
            float cg = unlit ? 1.0F : light.g;
            float cb = unlit ? 1.0F : light.b;
            if (drawer == null) {
               drawer = pzopt.TreeBake.alloc();
            }
            IsoDirections dir = tree.getForwardIsoDirection();
            this.pzoptAddTreeTexture(drawer, tree.getSprite().getTextureForCurrentFrame(dir, tree), sprite.x0, sprite.y0, sprite.ground, base, cr, cg, cb, tileScale, square);
            if (tree.attachedAnimSprite != null) {
               for (int k = 0; k < tree.attachedAnimSprite.size(); k++) {
                  IsoSpriteInstance inst = tree.attachedAnimSprite.get(k);
                  this.pzoptAddTreeTexture(drawer, inst.parentSprite.getTextureForCurrentFrame(dir, tree), sprite.x0, sprite.y0, sprite.ground, base, cr, cg, cb, tileScale, square);
               }
            }
         }
      }
      if (drawer == null) {
         return true; // nothing reaches that texture after all
      }
      drawer.expectTexture(rcE.tex);
      this.pzoptTreeAppends.add(new Object[] {rcE, e, drawer, pzoptHeldE});
      pzopt.ReliefAux.appended(rcE); // pzopt: pplEdgeNormal, the planes of that texture's texels are read again after the trees
      pzopt.TreeBake.appendsQueued++;
      return true;
   }

   /**
    * pzopt: treeAppend. Draws the queued tree quads into their neighbour textures, each inside the same
    * begin / end sequence a bake uses (FlipY frame, FBORenderChunkStart without a clear, FBORenderChunkEnd)
    * so the render thread binds the texture with its depth and regenerates its mipmaps. A texture that is not
    * among this frame's composited ones is re-baked the old way instead.
    */
   private void pzoptFlushTreeAppends(int playerIndex, float zoom) {
      if (this.pzoptTreeAppends.isEmpty()) {
         return;
      }
      pzopt.AmbientOcclusion.changed(); // pzopt: ambient occlusion, trees drawn into finished textures
      for (int i = 0; i < this.pzoptTreeAppends.size(); i++) {
         Object[] entry = this.pzoptTreeAppends.get(i);
         FBORenderChunk rcE = (FBORenderChunk)entry[0];
         IsoChunk e = (IsoChunk)entry[1];
         pzopt.TreeBake.Drawer drawer = (pzopt.TreeBake.Drawer)entry[2];
         FBORenderLevels levelsE = e.getRenderLevels(playerIndex);
         boolean pzoptHeldE = (Boolean)entry[3]; // pzopt: rebakeSettleMs
         if (pzoptHeldE && !levelsE.isDirty(rcE.getMinLevel(), zoom)) { // pzopt: re-baked since it was listed, which drew these trees too
            drawer.postRender(); // pzopt: back to the pool
            continue; // pzopt
         } // pzopt
         if (!FBORenderChunkManager.instance.toRenderThisFrame.contains(rcE) || levelsE.getFBOForLevel(rcE.getMinLevel(), zoom) != rcE
               || (pzoptHeldE ? levelsE.isDirty(rcE.getMinLevel(), ~pzopt.BakeScheduler.SETTLE_DIRT, zoom) : levelsE.isDirty(rcE.getMinLevel(), zoom))) { // pzopt
            drawer.postRender(); // back to the pool
            pzoptInvalidateTreeHolder(e, rcE.getMinLevel(), playerIndex, zoom, pzopt.BakeScheduler.SETTLE ? pzopt.BakeScheduler.DIRTY_NEIGHBOUR_TREES : 4096L); // pzopt: rebakeSettleMs
            pzopt.TreeBake.appendsFellBack++;
            continue;
         }
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrameFlipY(rcE.w, rcE.h, rcE.highRes ? 1.0F : 0.0F, playerIndex);
         rcE.beginMainThread(false);
         SpriteRenderer.instance.drawGeneric(drawer);
         rcE.endMainThread();
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(Core.getInstance().getScreenWidth(), Core.getInstance().getScreenHeight(), Core.getInstance().getCurrentPlayerZoom(), playerIndex);
         pzopt.TreeBake.appendsDrawn++;
      }
      this.pzoptTreeAppends.clear();
   }

   private final pzopt.TreeBake.Rect pzoptTreeAppendSprite = new pzopt.TreeBake.Rect();
   private final pzopt.TreeBake.Rect pzoptTreeAppendOwn = new pzopt.TreeBake.Rect();
   private final pzopt.TreeBake.Rect pzoptTreeAppendOther = new pzopt.TreeBake.Rect();

   /** One texture of a tree (main sprite or foliage overlay) placed like IsoSprite.performRenderFrame would. */
   private void pzoptAddTreeTexture(pzopt.TreeBake.Drawer drawer, Texture texture, float sx, float sy, float ground, float base,
                                    float r, float g, float b, int tileScale, IsoGridSquare swaySquare) {
      if (texture == null || !texture.isReady() || texture.getTextureId() == null) {
         return;
      }
      float scale = pzopt.TreeBake.spriteScale(tileScale, texture.getWidthOrig(), texture.getHeightOrig());
      float x0 = sx + texture.getOffsetX() * scale;
      float y0 = sy + texture.getOffsetY() * scale;
      float x1 = x0 + texture.getWidth() * scale;
      float y1 = y0 + texture.getHeight() * scale;
      drawer.add(texture, x0, y0, x1, y1, pzopt.TreeBake.depthAtRow(base, ground, y0, tileScale),
         pzopt.TreeBake.depthAtRow(base, ground, y1, tileScale), r, g, b, 1.0F);
      if (pzopt.Sway.frameOn && swaySquare != null) { // pzopt: foliage sway, the quad's rows as fractions of the tree's height
         float h = Math.max(1.0F, ground - sy);
         drawer.sway((ground - y0) / h, (ground - y1) / h, pzopt.Sway.treeAmp(h), pzopt.Sway.phaseOf(swaySquare.x, swaySquare.y, 7));
      }
   }

   /** JUMBO trees do not come out of the chunk-texture tree batch (missing at game load, 2026-09-19); they stay per frame. */
   private static boolean pzoptIsJumboTree(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      if (sprite == null) {
         return false;
      }
      zombie.core.textures.Texture texture = sprite.getTextureForCurrentFrame(object.getDir(), object);
      String name = texture == null ? sprite.name : texture.getName();
      return name != null && name.contains("JUMBO");
   }

   private static boolean pzoptTreeTextureReady(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      if (sprite == null) {
         return true;
      }
      zombie.core.textures.Texture texture = sprite.getTextureForCurrentFrame(object.getDir(), object);
      return texture != null && texture.isReady();
   }

   private final java.util.HashSet<IsoTree> pzoptTreesAwaitingTexture = new java.util.HashSet<>();
   private static long pzoptTreesWaited, pzoptTreesArrived;

   public boolean isTranslucentTree(IsoObject object) {
      if (!(object instanceof IsoTree)) {
         return false;
      } else {
         int playerIndex = IsoCamera.frameState.playerIndex;
         boolean isAiming = IsoPlayer.getPlayer(playerIndex).isAnyAimKeyDown() || pzopt.Config.DRIVE_TREE_CUTAWAY && IsoPlayer.getPlayer(playerIndex).getVehicle() != null; // pzopt: driveTreeCutaway
         return this.pzoptIsTranslucentTree(object, isAiming);
      }
   }

   /** pzopt: isTranslucentTree with the aim-key state supplied by the caller (checkTreeTranslucency reads it once per chunk). */
   private boolean pzoptIsTranslucentTree(IsoObject object, boolean isAiming) {
      return this.pzoptXxlCutaway(object) || this.pzoptTreeRule(object, isAiming);
   }

   /** pzopt: 42.21's XXL fade (driving, in or near rooms) that a baked tree would miss. */

   private boolean pzoptBr28_pzoptXxlCutaway(IsoObject object) { // pzopt: B28, contains("XL") once per sprite name
      IsoSprite s = object.sprite; // pzopt
      if (!pzopt.Config.TREES_IN_CHUNK_TEXTURE || s == null) { // pzopt
         return false; // pzopt
      } // pzopt
      String name = s.name; // pzopt
      if (name == null) { // pzopt
         return false; // pzopt
      } // pzopt
      boolean xl; // pzopt
      if (s.pzoptBr28Yes == name || s.pzoptBr28No == name) { // pzopt
         xl = s.pzoptBr28Yes == name; // pzopt
      } else { // pzopt
         xl = name.contains("XL"); // pzopt
         if (xl) s.pzoptBr28Yes = name; else s.pzoptBr28No = name; // pzopt
      } // pzopt
      return xl && pzopt.XxlTreeFade.cutaway(object.square, IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex)); // pzopt
   } // pzopt

   private boolean pzoptBr28c_pzoptXxlCutaway(IsoObject object) { // pzopt: B28, contains("XL") once per sprite name
      IsoSprite s = object.sprite; // pzopt
      if (!pzopt.Config.TREES_IN_CHUNK_TEXTURE || s == null) { // pzopt
         return false; // pzopt
      } // pzopt
      String name = s.name; // pzopt
      if (name == null) { // pzopt
         return false; // pzopt
      } // pzopt
      boolean xl; // pzopt
      if (s.pzoptBr28Yes == name || s.pzoptBr28No == name) { // pzopt
         xl = s.pzoptBr28Yes == name; // pzopt
         pzopt.Br.check(28, name.contains("XL"), xl); // pzopt: B28, check form
      } else { // pzopt
         xl = name.contains("XL"); // pzopt
         if (xl) s.pzoptBr28Yes = name; else s.pzoptBr28No = name; // pzopt
      } // pzopt
      return xl && pzopt.XxlTreeFade.cutaway(object.square, IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex)); // pzopt
   } // pzopt

   private boolean pzoptXxlCutaway(IsoObject object) {
      if (pzopt.Config.TREES_IN_CHUNK_TEXTURE // pzopt: an XXL tree that 42.21's IsoTree.render would fade (driving, in or near rooms) must draw per frame, not from the bake
         && object.sprite != null // pzopt
         && object.sprite.name != null // pzopt
         && object.sprite.name.contains("XL") // pzopt
         && pzopt.XxlTreeFade.cutaway(object.square, IsoPlayer.getPlayer(IsoCamera.frameState.playerIndex))) { // pzopt
         return true; // pzopt
      }
      return false;
   }

   /**
    * pzopt: allocStreams (mc-alloc 2026-12-05). FBORenderLevels.calculateInStencilRect written with an indexed loop over the
    * cell's stencil areas (stock's for-each made an ArrayList iterator per chunk per frame: 1.5 MB/s Louisville, 6.1 MB/s on
    * the town drive); the same float operations in the same order, the same early return.
    */
   private static boolean pzoptInStencilRect(FBORenderLevels renderLevels, int level, IsoCell cell) {
      renderLevels.calculateRenderBounds(level, level);
      float zoom = Core.getInstance().getZoom(renderLevels.getPlayerIndex());
      List<IsoCell.StencilArea> areas = cell.getStencilAreas();
      for (int i = 0, n = areas.size(); i < n; i++) {
         IsoCell.StencilArea stencilArea = areas.get(i);
         int texW = stencilArea.texWidth() * 2;
         int texH = stencilArea.texHeight() * 2;
         float px = (float)stencilArea.x() * zoom - (float)stencilArea.offX();
         float py = (float)stencilArea.y() * zoom - (float)stencilArea.offY();
         float stencilX1 = (px - (float)texW / 2.0F) / zoom;
         float stencilY1 = (py - (float)texH / 2.0F) / zoom;
         float stencilX2 = stencilX1 + (float)texW / zoom;
         float stencilY2 = stencilY1 + (float)texH / zoom;
         if (renderLevels.renderX + renderLevels.renderW > stencilX1
            && renderLevels.renderX < stencilX2
            && renderLevels.renderY + renderLevels.renderH > stencilY1
            && renderLevels.renderY < stencilY2) {
            return true;
         }
      }
      return false;
   }

   /** pzopt: allocStreams (mc-alloc). IsoCell.isInStencil with an indexed loop (no iterator per tree test). */
   private static boolean pzoptIsInStencil(IsoCell cell, float sx, float sy) {
      List<IsoCell.StencilArea> areas = cell.getStencilAreas();
      for (int i = 0, n = areas.size(); i < n; i++) {
         IsoCell.StencilArea a = areas.get(i);
         if (sx + 64.0F > (float)a.stencilX1() && sx - 64.0F < (float)a.stencilX2() && sy + 64.0F > (float)a.stencilY1() && sy - 192.0F < (float)a.stencilY2()) {
            return true;
         }
      }
      return false;
   }

   /** pzopt: the stock isTranslucentTree test (aim / south-east of the player, base square inside the stencil rectangle). */
   private boolean pzoptTreeRule(IsoObject object, boolean isAiming) {
      {
         IsoGridSquare square = object.square;
         square.IsOnScreen();
         if (isAiming
            || square.x >= PZMath.fastfloor(IsoCamera.frameState.camCharacterX)
               && square.y >= PZMath.fastfloor(IsoCamera.frameState.camCharacterY)
               && IsoCamera.frameState.camCharacterSquare != null) {
            float sx = square.cachedScreenX - IsoCamera.frameState.offX;
            float sy = square.cachedScreenY - IsoCamera.frameState.offY;
            IsoCell cell = IsoWorld.instance.currentCell;
            return pzopt.AllocAb.streams() ? pzoptIsInStencil(cell, sx, sy) : cell.isInStencil(sx, sy); // pzopt: allocStreams (mc-alloc) -- no iterator per tree
         } else {
            return false;
         }
      }
   }

   private static final int PZOPT_BR29_LAYERS = 1 << ObjectRenderLayer.MinusFloor.ordinal() | 1 << ObjectRenderLayer.MinusFloorSE.ordinal() // pzopt
      | 1 << ObjectRenderLayer.Translucent.ordinal() | 1 << ObjectRenderLayer.TranslucentSE.ordinal(); // pzopt: B29 (pzoptBr29_calculateObjectTargetAlpha)

   private float pzoptBr29_calculateObjectTargetAlpha(IsoObject object) { // pzopt: B29, one mask test for the layer
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      ObjectRenderLayer renderLayer = object.getRenderInfo(playerIndex).layer; // pzopt
      if (renderLayer == null || (PZOPT_BR29_LAYERS & 1 << renderLayer.ordinal()) == 0) { // pzopt
         return 1.0F; // pzopt
      } // pzopt

      boolean isOpenDoor = object instanceof IsoDoor door && door.isOpen() || object instanceof IsoThumpable isoThumpable && isoThumpable.open; // pzopt
      if (isOpenDoor && object.getProperties() != null && !object.getProperties().has(IsoPropertyType.GARAGE_DOOR)) { // pzopt
         return 0.6F; // pzopt
      } // pzopt

      IsoObjectType t = object.sprite != null ? object.sprite.getTileType() : IsoObjectType.MAX; // pzopt
      boolean isWestDoorOrWall = t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite != null && object.sprite.cutW; // pzopt
      boolean isNorthDoorOrWall = t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite != null && object.sprite.cutN; // pzopt
      return !isWestDoorOrWall && !isNorthDoorOrWall // pzopt
         ? this.calculateObjectTargetAlpha_NotDoorOrWall(object) // pzopt
         : this.calculateObjectTargetAlpha_DoorOrWall(object); // pzopt
   } // pzopt

   private float calculateObjectTargetAlpha(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      ObjectRenderLayer renderLayer = object.getRenderInfo(playerIndex).layer;
      IsoObjectType t = IsoObjectType.MAX;
      if (object.sprite != null) {
         t = object.sprite.getTileType();
      }

      if (renderLayer != ObjectRenderLayer.MinusFloor
         && renderLayer != ObjectRenderLayer.MinusFloorSE
         && renderLayer != ObjectRenderLayer.Translucent
         && renderLayer != ObjectRenderLayer.TranslucentSE) {
         return 1.0F;
      }

      boolean isOpenDoor = object instanceof IsoDoor door && door.isOpen() || object instanceof IsoThumpable isoThumpable && isoThumpable.open;
      if (isOpenDoor && object.getProperties() != null && !object.getProperties().has(IsoPropertyType.GARAGE_DOOR)) {
         return 0.6F;
      }

      boolean isWestDoorOrWall = t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite != null && object.sprite.cutW;
      boolean isNorthDoorOrWall = t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite != null && object.sprite.cutN;
      return !isWestDoorOrWall && !isNorthDoorOrWall
         ? this.calculateObjectTargetAlpha_NotDoorOrWall(object)
         : this.calculateObjectTargetAlpha_DoorOrWall(object);
   }

   private float calculateObjectTargetAlpha_DoorOrWall(IsoObject object) {
      if (object.sprite == null) {
         return 1.0F;
      }

      if (object.sprite.cutW && object.sprite.cutN) {
         return 1.0F;
      }

      IsoObjectType t = object.sprite.getTileType();
      int playerIndex = IsoCamera.frameState.playerIndex;
      IsoGridSquare square = object.getSquare();
      IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
      IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
      if (object.isFascia() && this.shouldHideFascia(playerIndex, object)) {
         object.setAlphaAndTarget(playerIndex, 0.0F);
         return 0.0F;
      }

      int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      if (squareS == null) {
         int cutawayS = 0;
      } else {
         squareS.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      }

      if (squareE == null) {
         int cutawayE = 0;
      } else {
         squareE.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      }

      if (t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite.cutW) {
         IsoObjectType doorFrType = IsoObjectType.doorFrW;
         IsoObjectType doorType = IsoObjectType.doorW;
         boolean isDoor = t == doorFrType || t == doorType;
         boolean isWindow = object instanceof IsoWindow;
         boolean isCutaway = (cutawaySelf & 2) != 0;
         if ((isDoor || isWindow) && isCutaway) {
            if (isDoor && !this.hasSeenDoorW(playerIndex, square)) {
               return 0.0F;
            }

            if (isWindow && !this.hasSeenWindowW(playerIndex, square)) {
               return 0.0F;
            }

            return 0.4F;
         }
      } else if (t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite.cutN) {
         IsoObjectType doorFrType = IsoObjectType.doorFrN;
         IsoObjectType doorType = IsoObjectType.doorN;
         boolean isDoor = t == doorFrType || t == doorType;
         boolean isWindow = object instanceof IsoWindow;
         boolean isCutaway = (cutawaySelf & 1) != 0;
         if ((isDoor || isWindow) && isCutaway) {
            if (isDoor && !this.hasSeenDoorN(playerIndex, square)) {
               return 0.0F;
            }

            if (isWindow && !this.hasSeenWindowN(playerIndex, square)) {
               return 0.0F;
            }

            return 0.4F;
         }
      }

      return 1.0F;
   }

   private boolean hasSeenDoorW(int playerIndex, IsoGridSquare square) {
      boolean bCouldSee = true;
      boolean bHasSeenDoorW = false;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject obj = objects.get(i);
         IsoSprite sprite = obj.sprite;
         IsoObjectType type = sprite == null ? IsoObjectType.MAX : sprite.getTileType();
         if (type == IsoObjectType.doorFrW || type == IsoObjectType.doorW) {
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_D5)) return true; // pzopt: loops=D5, the first one settles it (the square asked for below is not used)
            IsoGridSquare toWest = square.getAdjacentSquare(IsoDirections.W);
            bHasSeenDoorW |= true;
         }
      }

      return bHasSeenDoorW;
   }

   private boolean hasSeenDoorN(int playerIndex, IsoGridSquare square) {
      boolean bCouldSee = true;
      boolean bHasSeenDoorN = false;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject obj = objects.get(i);
         IsoSprite sprite = obj.sprite;
         IsoObjectType type = sprite == null ? IsoObjectType.MAX : sprite.getTileType();
         if (type == IsoObjectType.doorFrN || type == IsoObjectType.doorN) {
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_D5)) return true; // pzopt: loops=D5, the first one settles it (the square asked for below is not used)
            IsoGridSquare toNorth = square.getAdjacentSquare(IsoDirections.N);
            bHasSeenDoorN |= true;
         }
      }

      return bHasSeenDoorN;
   }

   private boolean hasSeenWindowW(int playerIndex, IsoGridSquare square) {
      boolean bCouldSee = true;
      boolean bHasSeenWindowW = false;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject obj = objects.get(i);
         if (square.isWindowOrWindowFrame(obj, false)) {
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_D5)) return true; // pzopt: loops=D5, the first one settles it (the square asked for below is not used)
            IsoGridSquare toWest = square.getAdjacentSquare(IsoDirections.W);
            bHasSeenWindowW |= true;
         }
      }

      return bHasSeenWindowW;
   }

   private boolean hasSeenWindowN(int playerIndex, IsoGridSquare square) {
      boolean bCouldSee = true;
      boolean bHasSeenWindowN = false;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject obj = objects.get(i);
         if (square.isWindowOrWindowFrame(obj, true)) {
            if (pzopt.LoopAb.on(pzopt.LoopAb.I_D5)) return true; // pzopt: loops=D5, the first one settles it (the square asked for below is not used)
            IsoGridSquare toNorth = square.getAdjacentSquare(IsoDirections.N);
            bHasSeenWindowN |= true;
         }
      }

      return bHasSeenWindowN;
   }

   private float pzoptBr31_calculateObjectTargetAlpha_NotDoorOrWall(IsoObject object) { // pzopt: B31, an empty obscuring list answers the last block at once
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      IsoGridSquare square = object.getSquare(); // pzopt
      IsoObjectType t = IsoObjectType.MAX; // pzopt
      if (object.sprite != null) { // pzopt
         t = object.sprite.getTileType(); // pzopt
      } // pzopt

      if (object instanceof IsoCurtain curtain) { // pzopt
         IsoObject attachedTo = curtain.getObjectAttachedTo(); // pzopt
         if (attachedTo != null && square.getTargetDarkMulti(playerIndex) <= attachedTo.getSquare().getTargetDarkMulti(playerIndex)) { // pzopt
            return this.calculateObjectTargetAlpha_NotDoorOrWall(attachedTo); // pzopt
         } // pzopt
      } // pzopt

      if (object instanceof IsoBarricade barricade) { // pzopt
         BarricadeAble attachedTo = barricade.getBarricadedObject(); // pzopt
         if (attachedTo instanceof IsoObject isoObject && square.getTargetDarkMulti(playerIndex) <= attachedTo.getSquare().getTargetDarkMulti(playerIndex)) { // pzopt
            return this.calculateObjectTargetAlpha_NotDoorOrWall(isoObject); // pzopt
         } // pzopt
      } // pzopt

      int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
      boolean bCutawayNorth = (cutawaySelf & 1) != 0; // pzopt
      boolean bCutawayWest = (cutawaySelf & 2) != 0; // pzopt
      if (object instanceof IsoWindowFrame windowFrame) { // pzopt
         return this.calculateWindowTargetAlpha(playerIndex, object, windowFrame.getOppositeSquare(), windowFrame.isNorth()); // pzopt
      } else if (object instanceof IsoWindow window) { // pzopt
         return this.calculateWindowTargetAlpha(playerIndex, object, window.getOppositeSquare(), window.isNorth()); // pzopt
      } else { // pzopt
         boolean bIsRoof = t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT; // pzopt
         boolean bIsValidOverhang = bIsRoof && PZMath.fastfloor(IsoCamera.frameState.camCharacterZ) == square.getZ() && square.getBuilding() == null; // pzopt
         if (bIsValidOverhang && FBORenderCutaways.getInstance().CanBuildingSquareOccludePlayer(square, playerIndex)) { // pzopt
            return 0.05F; // pzopt
         } // pzopt

         if (object.isFascia() && this.shouldHideFascia(playerIndex, object)) { // pzopt
            object.setAlphaAndTarget(playerIndex, 0.0F); // pzopt
            return 0.0F; // pzopt
         } // pzopt

         if (IsoCamera.frameState.camCharacterSquare == null || IsoCamera.frameState.camCharacterSquare.getRoom() != square.getRoom()) { // pzopt
            boolean bCutaway = false; // pzopt
            if (square.has(IsoFlagType.cutN) && square.has(IsoFlagType.cutW)) { // pzopt
               bCutaway = bCutawayNorth || bCutawayWest; // pzopt
            } else if (square.has(IsoFlagType.cutW)) { // pzopt
               bCutaway = bCutawayWest; // pzopt
            } else if (square.has(IsoFlagType.cutN)) { // pzopt
               bCutaway = bCutawayNorth; // pzopt
            } // pzopt

            if (bCutaway) { // pzopt
               return square.isCanSee(playerIndex) ? 0.25F : 0.0F; // pzopt
            } // pzopt
         } // pzopt

         if (this.perPlayerData[playerIndex].squaresObscuringPlayer.isEmpty()) { // pzopt: B31, the table-top and obscuring tests below all answer 1.0
            return 1.0F; // pzopt: B31
         } // pzopt: B31
         if (object.isTableTopObject() && this.perPlayerData[playerIndex].isSquareObscuringPlayer(square)) { // pzopt
            return 0.66F; // pzopt
         } else if (!this.isPotentiallyObscuringObject(object) || !this.perPlayerData[playerIndex].isSquareObscuringPlayer(square)) { // pzopt
            return 1.0F; // pzopt
         } else if (object.sprite != null && object.sprite.getProperties().has(IsoFlagType.attachedCeiling)) { // pzopt
            return 0.25F; // pzopt
         } else { // pzopt
            return object.isStairsObject() ? 0.5F : 0.66F; // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private float calculateObjectTargetAlpha_NotDoorOrWall(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      IsoGridSquare square = object.getSquare();
      IsoObjectType t = IsoObjectType.MAX;
      if (object.sprite != null) {
         t = object.sprite.getTileType();
      }

      if (object instanceof IsoCurtain curtain) {
         IsoObject attachedTo = curtain.getObjectAttachedTo();
         if (attachedTo != null && square.getTargetDarkMulti(playerIndex) <= attachedTo.getSquare().getTargetDarkMulti(playerIndex)) {
            return this.calculateObjectTargetAlpha_NotDoorOrWall(attachedTo);
         }
      }

      if (object instanceof IsoBarricade barricade) {
         BarricadeAble attachedTo = barricade.getBarricadedObject();
         if (attachedTo instanceof IsoObject isoObject && square.getTargetDarkMulti(playerIndex) <= attachedTo.getSquare().getTargetDarkMulti(playerIndex)) {
            return this.calculateObjectTargetAlpha_NotDoorOrWall(isoObject);
         }
      }

      int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      boolean bCutawayNorth = (cutawaySelf & 1) != 0;
      boolean bCutawayWest = (cutawaySelf & 2) != 0;
      if (object instanceof IsoWindowFrame windowFrame) {
         return this.calculateWindowTargetAlpha(playerIndex, object, windowFrame.getOppositeSquare(), windowFrame.isNorth());
      } else if (object instanceof IsoWindow window) {
         return this.calculateWindowTargetAlpha(playerIndex, object, window.getOppositeSquare(), window.isNorth());
      } else {
         boolean bIsRoof = t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT;
         boolean bIsValidOverhang = bIsRoof && PZMath.fastfloor(IsoCamera.frameState.camCharacterZ) == square.getZ() && square.getBuilding() == null;
         if (bIsValidOverhang && FBORenderCutaways.getInstance().CanBuildingSquareOccludePlayer(square, playerIndex)) {
            return 0.05F;
         }

         if (object.isFascia() && this.shouldHideFascia(playerIndex, object)) {
            object.setAlphaAndTarget(playerIndex, 0.0F);
            return 0.0F;
         }

         if (IsoCamera.frameState.camCharacterSquare == null || IsoCamera.frameState.camCharacterSquare.getRoom() != square.getRoom()) {
            boolean bCutaway = false;
            if (square.has(IsoFlagType.cutN) && square.has(IsoFlagType.cutW)) {
               bCutaway = bCutawayNorth || bCutawayWest;
            } else if (square.has(IsoFlagType.cutW)) {
               bCutaway = bCutawayWest;
            } else if (square.has(IsoFlagType.cutN)) {
               bCutaway = bCutawayNorth;
            }

            if (bCutaway) {
               return square.isCanSee(playerIndex) ? 0.25F : 0.0F;
            }
         }

         if (object.isTableTopObject() && this.perPlayerData[playerIndex].isSquareObscuringPlayer(square)) {
            return 0.66F;
         } else if (!this.isPotentiallyObscuringObject(object) || !this.perPlayerData[playerIndex].isSquareObscuringPlayer(square)) {
            return 1.0F;
         } else if (object.sprite != null && object.sprite.getProperties().has(IsoFlagType.attachedCeiling)) {
            return 0.25F;
         } else {
            return object.isStairsObject() ? 0.5F : 0.66F;
         }
      }
   }

   public float calculateWindowTargetAlpha(int playerIndex, IsoObject object, IsoGridSquare oppositeSq, boolean bNorth) {
      IsoGridSquare square = object.getSquare();
      int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      boolean bCutawayNorth = (cutawaySelf & 1) != 0;
      boolean bCutawayWest = (cutawaySelf & 2) != 0;
      float targetAlpha = 1.0F;
      if (object.getTargetAlpha(playerIndex) < 1.0E-4F && oppositeSq != null && oppositeSq != square && oppositeSq.lighting[playerIndex].bSeen()) {
         targetAlpha = oppositeSq.lighting[playerIndex].darkMulti() * 2.0F;
      }

      if (targetAlpha > 0.75F && (bCutawayNorth && bNorth || bCutawayWest && !bNorth)) {
         float maxOpacity = 0.75F;
         float minOpacity = 0.1F;
         IsoPlayer player = IsoPlayer.players[playerIndex];
         if (player != null) {
            float maxFadeDistanceSquared = 25.0F;
            float distanceSquared = PZMath.min(IsoUtils.DistanceToSquared(player.getX(), player.getY(), square.x + 0.5F, square.y + 0.5F), 25.0F);
            float fadeAmount = PZMath.lerp(0.1F, 0.75F, 1.0F - distanceSquared / 25.0F);
            targetAlpha = Math.max(fadeAmount, 0.1F);
         } else {
            targetAlpha = 0.1F;
         }
      }

      return targetAlpha;
   }

   public void renderFloor(IsoGridSquare square) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.layer == ObjectRenderLayer.Floor) {
            this.renderFloor(object);
         }
      }
   }

   public void renderFloor(IsoObject object) { // pzopt
      if (pzopt.BakeRecord.deferFloor(object)) return; // pzopt: bakeRecordParallel, a floor a recording thread may not draw goes to the game thread
      boolean pzoptFloor = pzopt.Sway.floorBegin(); // pzopt: swayFloorExact, a floor bakes its depth exactly as stock
      boolean pzoptGround = pzopt.GroundBake.FLOOR_ON && pzopt.GroundBake.floorBegin(object); // pzopt: ground and grass, a natural floor bakes with the ground variant (GroundBake)
      try { // pzopt
         this.pzoptRenderFloor(object); // pzopt
      } finally { // pzopt
         if (pzoptFloor) pzopt.Sway.floorEnd(); // pzopt
         if (pzoptGround) pzopt.GroundBake.floorEnd(); // pzopt: ground and grass
      } // pzopt
   } // pzopt

   private void pzoptRenderFloor(IsoObject object) { // pzopt: stock renderFloor's body
      int playerIndex = IsoCamera.frameState.playerIndex;
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
      IsoGridSquare square = object.square;
      IndieGL.glAlphaFunc(516, 0.0F);
      object.setTargetAlpha(playerIndex, renderInfo.targetAlpha);
      object.setAlpha(playerIndex, renderInfo.targetAlpha);
      if (DebugOptions.instance.terrain.renderTiles.renderGridSquares.getValue()) {
         if (object.sprite != null) {
            IndieGL.glDepthMask(true);
            if (object.sprite.getProperties().getSlopedSurfaceDirection() != null && square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) != 0) {
               IsoSprite sprite = IsoSpriteManager.instance.getSprite("ramps_01_23");
               this.defColorInfo.set(square.getLightInfo(playerIndex));
               if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
                  this.defColorInfo.set(1.0F, 1.0F, 1.0F, this.defColorInfo.a);
               }

               sprite.render(object, square.x, square.y, square.z, object.getDir(), object.offsetX, object.offsetY, this.defColorInfo, true);
            } else {
               FloorShaper attachedFloorShaper = pzopt.RenderScratch.fsAttached(); // pzopt: bakeRecordParallel, the thread's own shaper (pzopt.RenderScratch)
               FloorShaper floorShaper;
               if (!object.getProperties().has(IsoFlagType.diamondFloor) && !object.getProperties().has(IsoFlagType.water)) {
                  floorShaper = pzopt.RenderScratch.fsDeDiamond(); // pzopt: bakeRecordParallel, the thread's own shaper
               } else {
                  floorShaper = pzopt.RenderScratch.fsDiamond(); // pzopt: bakeRecordParallel, the thread's own shaper
               }

               IsoWaterGeometry water = square.z == 0 ? square.getWater() : null;
               boolean isShore = water != null && water.isbShore() && IsoWater.getInstance().getShaderEnable();
               float depth0 = water == null ? 0.0F : water.depth[0];
               float depth1 = water == null ? 0.0F : water.depth[3];
               float depth2 = water == null ? 0.0F : water.depth[2];
               float depth3 = water == null ? 0.0F : water.depth[1];
               int col0 = square.getVertLight(0, playerIndex);
               int col1 = square.getVertLight(1, playerIndex);
               int col2 = square.getVertLight(2, playerIndex);
               int col3 = square.getVertLight(3, playerIndex);
               if (pzopt.Config.TILE_RECORD_DECALS && pzopt.DrawRecorder.recording) { // pzopt: tileRecordDecals, the copy a recorded floor decal is drawn with
                  col0 = pzopt.TileRecord.vertLight(square, 0, col0); // pzopt
                  col1 = pzopt.TileRecord.vertLight(square, 1, col1); // pzopt
                  col2 = pzopt.TileRecord.vertLight(square, 2, col2); // pzopt
                  col3 = pzopt.TileRecord.vertLight(square, 3, col3); // pzopt
               } // pzopt
               if (this.isBlackedOutBuildingSquare(square)) {
                  float fade = instance.getBlackedOutRoomFadeRatio(square);
                  col0 = Color.lerpABGR(col0, -16777216, fade);
                  col1 = Color.lerpABGR(col1, -16777216, fade);
                  col2 = Color.lerpABGR(col2, -16777216, fade);
                  col3 = Color.lerpABGR(col3, -16777216, fade);
               }

               if (isShore && renderInfo.layer == ObjectRenderLayer.TranslucentFloor) { // pzopt: cloudShadows, a shore floor drawn per frame (never by the chunk composite) darkens under a cloud like the water over it
                  col0 = pzopt.CloudShadow.shoreLight(col0, square.x, square.y, square.z); // pzopt: vertex 0 = corner (x, y), as water.depth[0]
                  col1 = pzopt.CloudShadow.shoreLight(col1, square.x + 1, square.y, square.z); // pzopt: vertex 1 = (x + 1, y), water.depth[3]
                  col2 = pzopt.CloudShadow.shoreLight(col2, square.x + 1, square.y + 1, square.z); // pzopt: vertex 2 = (x + 1, y + 1), water.depth[2]
                  col3 = pzopt.CloudShadow.shoreLight(col3, square.x, square.y + 1, square.z); // pzopt: vertex 3 = (x, y + 1), water.depth[1]
               } // pzopt

               if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.floor.lightingDebug.getValue()) {
                  col0 = -65536;
                  col1 = -65536;
                  col2 = -16776961;
                  col3 = -16776961;
               }

               if (pzopt.BakeTrace.on) pzopt.BakeTrace.draw('F', square, col0, col1, col2, col3); // pzopt: devBakeRecordTrace, the corner colours this floor read
               if (pzopt.LightTrace.CHECK && pzopt.LightTrace.on && pzopt.LightTrace.bakeMode) pzopt.LightTrace.object(object); // pzopt: devBakeRecordCheck, the square of each stock re-run draw (native-late class)
               attachedFloorShaper.setShore(isShore);
               attachedFloorShaper.setWaterDepth(depth0, depth1, depth2, depth3);
               attachedFloorShaper.setVertColors(col0, col1, col2, col3);
               floorShaper.setShore(isShore);
               floorShaper.setWaterDepth(depth0, depth1, depth2, depth3);
               floorShaper.setVertColors(col0, col1, col2, col3);
               pzopt.RenderScratch.tsm().setShore(isShore); // pzopt: tileRecordParallel, the thread's own modifier (pzopt.RenderScratch)
               pzopt.RenderScratch.tsm().setWaterDepth(depth0, depth1, depth2, depth3); // pzopt: tileRecordParallel, the thread's own modifier (pzopt.RenderScratch)
               pzopt.RenderScratch.tsm().setVertColors(col0, col1, col2, col3); // pzopt: tileRecordParallel, the thread's own modifier (pzopt.RenderScratch)
               IsoGridSquare.setBlendFunc();
               Shader floorShader = null;
               IndieGL.StartShader(floorShader, playerIndex);
               FBORenderCell.PzoptCellScratch pzoptCs = this.pzoptCellScratch(); // pzopt: a recording thread's own colour (the game thread's ramp path writes defColorInfo meanwhile)
               ColorInfo pzoptCol = pzoptCs == null ? this.defColorInfo : pzoptCs.floorCol; // pzopt
               pzoptCol.set(1.0F, 1.0F, 1.0F, 1.0F); // pzopt
               object.renderFloorTile(square.x, square.y, square.z, pzoptCol, true, false, floorShader, floorShaper, attachedFloorShaper); // pzopt
               IndieGL.EndShader();
            }
         }
      }
   }

   private void renderFishSplashes(int playerIndex, ArrayList<IsoGridSquare> squares) {
      IndieGL.glBlendFunc(770, 771);

      for (int i = 0; i < squares.size(); i++) {
         IsoGridSquare square = squares.get(i);
         ColorInfo lightInfo = square.getLightInfo(playerIndex);
         square.renderFishSplash(playerIndex, lightInfo);
      }
   }

   private void renderVegetation(IsoGridSquare square) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.layer == ObjectRenderLayer.Vegetation) {
            this.renderVegetation(object);
         }
      }
   }

   private void renderVegetation(IsoObject object) {
      this.renderMinusFloor(object);
   }

   private void renderCorpsesInWorld(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.corpses(playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L23, the chunks with a square for this pass
      for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L23
         IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L23
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);

         for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
            if (renderLevels.isOnScreen(z) && z == renderLevels.getMinLevel(z)) {
               List<IsoGridSquare> squares = renderLevels.getCachedSquares_Corpses(z);

               for (int j = 0; j < squares.size(); j++) {
                  IsoGridSquare square = squares.get(j);
                  int pzoptVis = pzopt.VisCull.squareBegin(square, pzopt.VisCull.WALK_CORPSES); // pzopt: visSquareCull, a square wholly outside the view (this walk tests the chunk level only)
                  if (pzoptVis == 1) continue; // pzopt
                  this.renderCorpses(square, square, false);
                  if (pzoptVis == 2) pzopt.VisCull.checkEnd("corpse", square); // pzopt: devVisCheck
               }
            }
         }
      }
      for (int pzoptI = pzopt.LimbGround.count() - 1; pzoptI >= 0; pzoptI--) { // pzopt: ragdollLimbs, torn-off limbs on the ground
         if (this.shouldRenderSquare(pzopt.LimbGround.square(pzoptI))) { pzopt.LimbGround.draw(pzoptI); } // pzopt
      } // pzopt
   }

   private void renderCorpses(IsoGridSquare square, IsoGridSquare renderSquare, boolean bInChunkTexture) {
      if (this.shouldRenderSquare(renderSquare)) {
         int playerIndex = IsoCamera.frameState.playerIndex;
         ColorInfo lightInfo = square.getLightInfo(playerIndex);
         FBORenderLevels renderLevels = renderSquare.chunk.getRenderLevels(playerIndex);

         for (int i = 0; i < square.getStaticMovingObjects().size(); i++) {
            IsoMovingObject mov = (IsoMovingObject)square.getStaticMovingObjects().get(i);
            if ((mov.sprite != null || mov instanceof IsoDeadBody) && mov instanceof IsoDeadBody isoDeadBody) {
               if (bInChunkTexture) {
                  if (renderSquare == mov.getRenderSquare()) {
                     FBORenderChunk renderChunk = renderLevels.getFBOForLevel(square.z, Core.getInstance().getZoom(playerIndex));
                     FBORenderCorpses.getInstance().render(renderChunk.index, isoDeadBody);
                  }
               } else {
                  mov.render(mov.getX(), mov.getY(), mov.getZ(), lightInfo, true, false, null);
               }
            }
         }

         int size = square.getMovingObjects().size();

         for (int i = 0; i < size; i++) {
            IsoMovingObject mov = (IsoMovingObject)square.getMovingObjects().get(i);
            if (mov != null && mov.sprite != null) {
               boolean bOnFloor = mov.isOnFloor();
               if (bOnFloor && mov instanceof IsoZombie zombie) {
                  bOnFloor = zombie.isProne();
                  if (!BaseVehicle.renderToTexture) {
                     bOnFloor = false;
                  }
               }

               if (bOnFloor) {
                  mov.render(mov.getX(), mov.getY(), mov.getZ(), lightInfo, true, false, null);
               }
            }
         }
      }
   }

   private void renderItemsInWorld(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.items(playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L23, the chunks with a square for this pass
      for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L23
         IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L23
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);

         for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
            if (renderLevels.isOnScreen(z) && z == renderLevels.getMinLevel(z)) {
               List<IsoGridSquare> squares = renderLevels.getCachedSquares_Items(z);

               for (int j = 0; j < squares.size(); j++) {
                  IsoGridSquare square = squares.get(j);
                  int pzoptVis = pzopt.VisCull.squareBegin(square, pzopt.VisCull.WALK_ITEMS); // pzopt: visSquareCull, a square wholly outside the view (this walk tests the chunk level only)
                  if (pzoptVis == 1) continue; // pzopt
                  if (square.chunk == chunk) {
                     this.renderWorldInventoryObjects(square, square, false);
                  } else {
                     IsoGridSquare renderSquare = chunk.getGridSquare(0, 0, square.z);
                     this.renderWorldInventoryObjects(square, renderSquare, false);
                  }
                  if (pzoptVis == 2) pzopt.VisCull.checkEnd("item", square); // pzopt: devVisCheck
               }
            }
         }
      }
   }

   /**
    * pzopt: translucentTilesInChunkTexture. Stock draws a Translucent tile per frame, over the finished world and without writing
    * depth. Baked in its square's turn it wrote its depth (tileWithDepth.frag: every texel with any alpha) before the squares after
    * it were drawn: the faint grime in the first pixel column of an electricity meter lies on the next square's wall, whose pixels
    * then failed the depth test, a dashed black line a tile high. So the bake draws these tiles last too.
    */
   private static boolean pzoptLate(IsoObject object) { // pzopt
      return object.sprite != null && (object.sprite.depthFlags & 2) != 0; // pzopt
   } // pzopt

   private void renderMinusFloor(IsoChunk chunk, IsoGridSquare square) {
      this.renderMinusFloor(chunk, square, square.getObjects());
   }

   private void renderMinusFloor(IsoChunk chunk, IsoGridSquare square, List<IsoObject> objectList) {
      this.pzoptMinusFloor(chunk, square, objectList, null); // pzopt
   }

   private void pzoptMinusFloor(IsoChunk chunk, IsoGridSquare square, List<IsoObject> objectList, java.util.ArrayList<IsoObject> late) { // pzopt: stock's renderMinusFloor + the late ones (null: none)
      int playerIndex = IsoCamera.frameState.playerIndex;
      boolean bForceRender = FBORenderCutaways.getInstance().isForceRenderSquare(playerIndex, square);
      int numObjects = objectList.size();

      boolean pzoptTreePass = pzoptTreePassActive(); // pzopt: baked trees are drawn by pzoptBakeTrees at the end of the texture
      for (int i = 0; i < numObjects; i++) {
         IsoObject object = objectList.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.layer == ObjectRenderLayer.MinusFloor) {
            if (pzoptTreePass && object instanceof IsoTree) {
               continue; // pzopt: issue #5
            }
            IsoGridSquare renderSquare = object.getRenderSquare();
            if (renderSquare != null && chunk == renderSquare.chunk) {
               if (bForceRender) {
                  IsoSpriteGrid spriteGrid = object.getSpriteGrid();
                  if (spriteGrid == null || spriteGrid.getLevels() == 1) {
                     continue;
                  }
               }

               if (late != null && pzoptLate(object)) { // pzopt
                  late.add(object); // pzopt
                  continue; // pzopt
               } // pzopt
               this.renderMinusFloor(object);
            }
         }
      }
   }

   private void renderMinusFloor(IsoObject object) {
      if (pzopt.BakeRecord.deferObject(object)) return; // pzopt: bakeRecordParallel, an object a recording thread may not draw goes to the game thread
      if (pzopt.LightTrace.CHECK && pzopt.LightTrace.on && pzopt.LightTrace.bakeMode) pzopt.LightTrace.object(object); // pzopt: devBakeRecordCheck, the square of each stock re-run draw (native-late class)
      if (pzopt.BakeTrace.on && object.square != null) pzopt.BakeTrace.draw('O', object.square, object.square.getVertLight(0, IsoCamera.frameState.playerIndex), object.square.getVertLight(1, IsoCamera.frameState.playerIndex), object.square.getVertLight(2, IsoCamera.frameState.playerIndex), object.square.getVertLight(3, IsoCamera.frameState.playerIndex)); // pzopt: devBakeRecordTrace
      if (pzopt.ResumeShot.floorOnly) {
         return; // pzopt: resumeShot's exit capture: floors only (no walls, doors, objects, trees)
      }
      if (pzopt.ResumeShot.noTrees && object instanceof IsoTree) {
         return; // pzopt: resumeShot's exit capture (buildings): no trees
      }
      if (pzopt.GrassReal.HIDE_TUFTS && pzopt.GrassReal.hideObject(object)) return; // pzopt: rendered grass (grassRealTufts), an erosion grass tuft is grown as blades instead of baked
      if (pzopt.GroundBake.OVERLAY_ON && pzopt.GroundBake.overlayBegin(object)) { // pzopt: ground and grass, a level-0 grass / plant object bakes with the ground variant's grass-object programs (GroundBake)
         try { // pzopt
            this.pzoptRenderMinusFloorInner(object); // pzopt
         } finally { // pzopt
            pzopt.GroundBake.overlayEnd(); // pzopt
         } // pzopt
         return; // pzopt
      } // pzopt
      if (object instanceof IsoTree && pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Overrides.enabled() && pzopt.Config.TREE_BAKE_DIRECT) {
         // pzopt: bake the tree through the plain sprite path (IsoTree.render without a FBORenderTrees batch)
         FBORenderTrees batch = FBORenderTrees.current;
         FBORenderTrees.current = null;
         try {
            this.pzoptRenderMinusFloorInner(object);
         } finally {
            FBORenderTrees.current = batch;
         }
         return;
      }
      this.pzoptRenderMinusFloorInner(object);
   }

   private void pzoptRenderMinusFloorInner(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
      IsoObjectType t = IsoObjectType.MAX;
      if (object.sprite != null) {
         t = object.sprite.getTileType();
      }

      boolean isWestDoorOrWall = t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite != null && object.sprite.cutW;
      boolean isNorthDoorOrWall = t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite != null && object.sprite.cutN;
      IndieGL.glAlphaFunc(516, 0.0F);
      object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha);
      IsoGridSquare.setBlendFunc();
      if (object.sprite != null && (isWestDoorOrWall || isNorthDoorOrWall)) {
         if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.doorsAndWalls.getValue()) {
            this.renderMinusFloor_DoorOrWall(object);
         }
      } else if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.objects.getValue()) {
         this.renderMinusFloor_NotDoorOrWall(object);
      }
   }

   private void renderMinusFloor_DoorOrWall(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
      IsoGridSquare square = object.square;
      IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N);
      IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
      IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W);
      IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
      int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      int cutawayN = squareN == null ? 0 : squareN.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      int cutawayS = squareS == null ? 0 : squareS.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      int cutawayW = squareW == null ? 0 : squareW.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      int cutawayE = squareE == null ? 0 : squareE.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
      pzopt.RealTrees.wallDrawn(object, cutawaySelf, playerIndex); // pzopt: realVines, the sides that stand are drawn without their vines
      pzopt.Mirrors.wallDrawn(object, cutawaySelf); // pzopt: mirrors, the cut a wall mirror's wall is drawn (baked) with
      IsoObjectType t = IsoObjectType.MAX;
      if (object.sprite != null) {
         t = object.sprite.getTileType();
      }

      IndieGL.glAlphaFunc(516, 0.0F);
      object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha);
      if (!pzopt.DrawRecorder.recording || pzopt.DrawRecorder.currentRecorder() == null) this.defColorInfo.set(1.0F, 1.0F, 1.0F, 1.0F); // pzopt: tileRecordParallel, unused below; a recording thread leaves the shared field alone
      int stenciled = 0;
      Shader wallRenderShader = null;
      boolean bHasSeenDoorN = false;
      boolean bHasSeenDoorW = false;
      boolean bHasSeenWindowN = false;
      boolean bHasSeenWindowW = false;
      boolean bCouldSee = square.lighting[playerIndex].bCouldSee();
      IsoObject pzoptLowN = null; // pzopt: tileRecordParallel, the thread's own copy
      IsoObject pzoptLowW = null; // pzopt: tileRecordParallel, the thread's own copy
      List<IsoObject> objects = square.getObjects();
      int numObjects = objects.size();

      for (int i = 0; i < numObjects; i++) {
         IsoObject obj = objects.get(i);
         IsoObjectType t2 = obj.sprite == null ? IsoObjectType.MAX : obj.sprite.getTileType();
         if (pzoptLowN == null && square.isWindowOrWindowFrame(obj, true) && (cutawaySelf & 1) != 0) { // pzopt: tileRecordParallel, the thread's own copy
            IsoGridSquare toNorth = square.getAdjacentSquare(IsoDirections.N);
            bHasSeenWindowN = bCouldSee || toNorth != null && toNorth.isCouldSee(playerIndex);
            pzoptLowN = obj; // pzopt: tileRecordParallel, the thread's own copy
         }

         if (pzoptLowW == null && square.isWindowOrWindowFrame(obj, false) && (cutawaySelf & 2) != 0) { // pzopt: tileRecordParallel, the thread's own copy
            IsoGridSquare toWest = square.getAdjacentSquare(IsoDirections.W);
            bHasSeenWindowW = bCouldSee || toWest != null && toWest.isCouldSee(playerIndex);
            pzoptLowW = obj; // pzopt: tileRecordParallel, the thread's own copy
         }

         if (pzoptLowN == null // pzopt: tileRecordParallel, the thread's own copy
            && obj.sprite != null
            && (t2 == IsoObjectType.doorFrN || t2 == IsoObjectType.doorN || obj.sprite.getProperties().has(IsoFlagType.DoorWallN))
            && (cutawaySelf & 1) != 0) {
            IsoGridSquare toNorth = square.getAdjacentSquare(IsoDirections.N);
            bHasSeenDoorN = bCouldSee || toNorth != null && toNorth.isCouldSee(playerIndex);
            pzoptLowN = obj; // pzopt: tileRecordParallel, the thread's own copy
         }

         if (pzoptLowW == null // pzopt: tileRecordParallel, the thread's own copy
            && obj.sprite != null
            && (t2 == IsoObjectType.doorFrW || t2 == IsoObjectType.doorW || obj.sprite.getProperties().has(IsoFlagType.DoorWallW))
            && (cutawaySelf & 2) != 0) {
            IsoGridSquare toWest = square.getAdjacentSquare(IsoDirections.W);
            bHasSeenDoorW = bCouldSee || toWest != null && toWest.isCouldSee(playerIndex);
            pzoptLowW = obj; // pzopt: tileRecordParallel, the thread's own copy
         }
      }

      pzoptSetLowestCutaway(pzoptLowN, pzoptLowW); // pzopt: tileRecordParallel, IsoGridSquare.DoCutawayShader reads them (per thread)
      IsoGridSquare.pzoptSetCircleStencil(true); // pzopt: tileRecordParallel
      boolean bNeverCutaway = object.getProperties() != null && object.getProperties().has(IsoFlagType.NeverCutaway);
      if (bNeverCutaway) {
         IsoGridSquare.pzoptSetCircleStencil(false); // pzopt: tileRecordParallel
      }

      IndieGL.glDepthMask(true);
      if (object.isWallSE()) {
         square.DoWallLightingW(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, bHasSeenDoorW, bHasSeenWindowW, wallRenderShader);
      } else if (object.sprite.cutW && object.sprite.cutN) {
         square.DoWallLightingNW(
            object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, bHasSeenDoorN, bHasSeenDoorW, bHasSeenWindowN, bHasSeenWindowW, wallRenderShader
         );
      } else if (t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite.cutW) {
         square.DoWallLightingW(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, bHasSeenDoorW, bHasSeenWindowW, wallRenderShader);
      } else if (t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite.cutN) {
         square.DoWallLightingN(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, bHasSeenDoorN, bHasSeenWindowN, wallRenderShader);
      }

      if (renderInfo.cutawayOutline && !pzopt.BakeRecord.deferListAdd(square, playerIndex)) { // pzopt: bakeRecordParallel, a recording thread's add runs at its splice (the list may be another unit's)
         FBORenderLevels renderLevels = square.getChunk().getRenderLevels(playerIndex);
         if (!renderLevels.getCachedSquares_CutawayWindowFrames(square.getZ()).contains(square)) {
            renderLevels.getCachedSquares_CutawayWindowFrames(square.getZ()).add(square);
         }
      }
   }

   void pzoptBr37_renderMinusFloor_NotDoorOrWall(IsoObject object) { // pzopt: B37, a sprite without roof properties skips the four seam tests (each answers false for it)
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
      IsoGridSquare square = object.square; // pzopt
      if (pzopt.TileRecord.roofProbeOn && object.sprite != null && object.sprite.getRoofProperties() != null) pzopt.TileRecord.roofProbe("own", object, object, square, renderInfo); // pzopt: (gtw-record) devDrawListCheck's roof probe
      IndieGL.glAlphaFunc(516, 0.0F); // pzopt
      if (pzoptTranslucentOnly()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
         object.setTargetAlpha(playerIndex, renderInfo.targetAlpha); // pzopt
         if (object.getType() == IsoObjectType.WestRoofT) { // pzopt
            object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha); // pzopt
         } // pzopt
      } else { // pzopt
         object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha); // pzopt
      } // pzopt

      ColorInfo lightInfo = this.sanitizeLightInfo(playerIndex, square); // pzopt
      boolean bForceRender = FBORenderCutaways.getInstance().isForceRenderSquare(playerIndex, square); // pzopt
      if (bForceRender) { // pzopt
         IsoGridSquare below = this.cell.getGridSquare(square.x, square.y, square.z - 1); // pzopt
         if (below != null) { // pzopt
            lightInfo = this.sanitizeLightInfo(playerIndex, below); // pzopt
         } // pzopt
      } // pzopt

      if (object instanceof IsoTree isoTree) { // pzopt
         isoTree.renderFlag = this.isTranslucentTree(object); // pzopt
      } // pzopt

      IndieGL.glDepthMask(true); // pzopt
      if (object.sprite != null && object.sprite.getRoofProperties() != null) { // pzopt: B37
      if (this.isRoofTileWithPossibleSeamSameLevel(square, object.sprite, IsoDirections.E)) { // pzopt
         IsoGridSquare square2 = square.getAdjacentSquare(IsoDirections.E); // pzopt
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.E); // pzopt
      } // pzopt

      if (this.isRoofTileWithPossibleSeamSameLevel(square, object.sprite, IsoDirections.S)) { // pzopt
         IsoGridSquare square2 = square.getAdjacentSquare(IsoDirections.S); // pzopt
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.S); // pzopt
      } // pzopt

      if (this.isRoofTileWithPossibleSeamBelow(square, object.sprite, IsoDirections.E)) { // pzopt
         IsoGridSquare square2 = this.cell.getGridSquare(square.x + 1, square.y, square.z - 1); // pzopt
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.E); // pzopt
      } // pzopt

      if (this.isRoofTileWithPossibleSeamBelow(square, object.sprite, IsoDirections.S)) { // pzopt
         IsoGridSquare square2 = this.cell.getGridSquare(square.x, square.y + 1, square.z - 1); // pzopt
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.S); // pzopt
      } // pzopt
      } // pzopt: B37

      if (object instanceof IsoWindow window) { // pzopt
         IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N); // pzopt
         IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S); // pzopt
         IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W); // pzopt
         IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E); // pzopt
         int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
         int cutawayN = squareN == null ? 0 : squareN.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
         int cutawayS = squareS == null ? 0 : squareS.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
         int cutawayW = squareW == null ? 0 : squareW.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
         int cutawayE = squareE == null ? 0 : squareE.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis); // pzopt
         int stenciled = 0; // pzopt
         Shader wallRenderShader = null; // pzopt
         boolean bHasSeenDoorN = false; // pzopt
         boolean bHasSeenDoorW = false; // pzopt
         boolean bHasSeenWindowN = false; // pzopt
         boolean bHasSeenWindowW = false; // pzopt
         if (window.isNorth() && object == square.getWall(true)) { // pzopt
            IsoGridSquare.pzoptSetCircleStencil(false); // pzopt: tileRecordParallel
            square.DoWallLightingN(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, false, false, wallRenderShader); // pzopt
            return; // pzopt
         } // pzopt

         if (!window.isNorth() && object == square.getWall(false)) { // pzopt
            IsoGridSquare.pzoptSetCircleStencil(false); // pzopt: tileRecordParallel
            square.DoWallLightingW(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, false, false, wallRenderShader); // pzopt
            return; // pzopt
         } // pzopt
      } // pzopt

      if (!pzoptTranslucentOnly() && object instanceof IsoCurtain curtain && pzoptCurtainDepthNudge(curtain) > 0.0F) { // pzopt: issue #4
         pzoptRenderCurtainNudged(curtain, square, lightInfo, pzoptCurtainDepthNudge(curtain)); // pzopt
         return; // pzopt
      } // pzopt

      boolean pzoptSway = pzopt.Sway.begin(object, pzoptTranslucentOnly()); // pzopt: foliage sway, a baked plant writes its sway attributes
      object.render(square.x, square.y, square.z, lightInfo, true, false, null); // pzopt
      if (pzoptSway) pzopt.Sway.end(); // pzopt
   } // pzopt

   void renderMinusFloor_NotDoorOrWall(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
      IsoGridSquare square = object.square;
      if (pzopt.TileRecord.roofProbeOn && object.sprite != null && object.sprite.getRoofProperties() != null) pzopt.TileRecord.roofProbe("own", object, object, square, renderInfo); // pzopt: (gtw-record) devDrawListCheck's roof probe
      IndieGL.glAlphaFunc(516, 0.0F);
      if (pzoptTranslucentOnly()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
         object.setTargetAlpha(playerIndex, renderInfo.targetAlpha);
         if (object.getType() == IsoObjectType.WestRoofT) {
            object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha);
         }
      } else {
         object.setAlphaAndTarget(playerIndex, renderInfo.targetAlpha);
      }

      ColorInfo lightInfo = this.sanitizeLightInfo(playerIndex, square);
      boolean bForceRender = FBORenderCutaways.getInstance().isForceRenderSquare(playerIndex, square);
      if (bForceRender) {
         IsoGridSquare below = this.cell.getGridSquare(square.x, square.y, square.z - 1);
         if (below != null) {
            lightInfo = this.sanitizeLightInfo(playerIndex, below);
         }
      }

      if (object instanceof IsoTree isoTree) {
         isoTree.renderFlag = this.isTranslucentTree(object);
      }

      IndieGL.glDepthMask(true);
      if (this.isRoofTileWithPossibleSeamSameLevel(square, object.sprite, IsoDirections.E)) {
         IsoGridSquare square2 = square.getAdjacentSquare(IsoDirections.E);
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.E);
      }

      if (this.isRoofTileWithPossibleSeamSameLevel(square, object.sprite, IsoDirections.S)) {
         IsoGridSquare square2 = square.getAdjacentSquare(IsoDirections.S);
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.S);
      }

      if (this.isRoofTileWithPossibleSeamBelow(square, object.sprite, IsoDirections.E)) {
         IsoGridSquare square2 = this.cell.getGridSquare(square.x + 1, square.y, square.z - 1);
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.E);
      }

      if (this.isRoofTileWithPossibleSeamBelow(square, object.sprite, IsoDirections.S)) {
         IsoGridSquare square2 = this.cell.getGridSquare(square.x, square.y + 1, square.z - 1);
         this.renderJoinedRoofTile(playerIndex, object, square2, IsoDirections.S);
      }

      if (object instanceof IsoWindow window) {
         IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N);
         IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
         IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W);
         IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
         int cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
         int cutawayN = squareN == null ? 0 : squareN.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
         int cutawayS = squareS == null ? 0 : squareS.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
         int cutawayW = squareW == null ? 0 : squareW.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
         int cutawayE = squareE == null ? 0 : squareE.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis);
         int stenciled = 0;
         Shader wallRenderShader = null;
         boolean bHasSeenDoorN = false;
         boolean bHasSeenDoorW = false;
         boolean bHasSeenWindowN = false;
         boolean bHasSeenWindowW = false;
         if (window.isNorth() && object == square.getWall(true)) {
            IsoGridSquare.pzoptSetCircleStencil(false); // pzopt: tileRecordParallel
            square.DoWallLightingN(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, false, false, wallRenderShader);
            return;
         }

         if (!window.isNorth() && object == square.getWall(false)) {
            IsoGridSquare.pzoptSetCircleStencil(false); // pzopt: tileRecordParallel
            square.DoWallLightingW(object, 0, cutawaySelf, cutawayN, cutawayS, cutawayW, cutawayE, false, false, wallRenderShader);
            return;
         }
      }

      if (!pzoptTranslucentOnly() && object instanceof IsoCurtain curtain && pzoptCurtainDepthNudge(curtain) > 0.0F) { // pzopt: issue #4
         pzoptRenderCurtainNudged(curtain, square, lightInfo, pzoptCurtainDepthNudge(curtain));
         return;
      }

      boolean pzoptSway = pzopt.Sway.begin(object, pzoptTranslucentOnly()); // pzopt: foliage sway, a baked plant writes its sway attributes
      object.render(square.x, square.y, square.z, lightInfo, true, false, null);
      if (pzoptSway) pzopt.Sway.end(); // pzopt
   }

   /**
    * pzopt: how far (tiles) a baked curtain draws nearer the camera than its tile geometry says, 0 for none. Stock
    * never depth-tests a curtain against its window: both are per-frame translucent objects drawn in object order
    * with depth writes off. Baked (windowsInChunkTexture, pzoptCurtainLayer) the two write depth into the chunk
    * texture under GL_LEQUAL and the depth textures decide: the north window glass and the north curtain share the
    * wall depth (or, for the tiles with geometry boxes, the glass leads by 0.017 tile), and the glass came out on
    * top of the closed curtain (issue #4). Only curtainN / curtainW hang on the camera side of their wall (same
    * square as the window); curtainS / curtainE are behind the wall of the next square and are meant to be seen
    * through the glass. Sheet-door curtains draw as 3D models at the door's CurtainOffset and are left alone. The
    * per-frame pass keeps stock's draw order (pzoptCurtainLayer puts the curtain in the same pass as its window).
    */
   private static float pzoptCurtainDepthNudge(IsoCurtain curtain) {
      if (pzopt.Config.CURTAIN_DEPTH_NUDGE <= 0.0F || !pzopt.Overrides.enabled()) {
         return 0.0F;
      }
      if (!pzopt.Config.WINDOWS_IN_CHUNK_TEXTURE && !pzopt.Config.TRANSLUCENT_TILES_IN_CHUNK_TEXTURE) {
         return 0.0F;
      }
      IsoObjectType type = curtain.getType();
      if (type != IsoObjectType.curtainN && type != IsoObjectType.curtainW) {
         return 0.0F;
      }
      return curtain.getSpriteModel() != null ? 0.0F : pzopt.Config.CURTAIN_DEPTH_NUDGE;
   }

   /**
    * pzopt: draws the curtain with its world position moved {@code nudge} tiles into the room (south for curtainN, east
    * for curtainW: smaller depth, see IsoDepthHelper.calculateDepth) and its sprite offset moved back by the same
    * screen distance, so the pixels land where they always did and only the depth the tile-depth shader writes
    * changes. Bake only: within one chunk texture both sprites sample the same depth texture at the same texels, so
    * the nudge is an exact margin; against the composited texture a per-frame sprite is not aligned that well.
    */
   private static void pzoptRenderCurtainNudged(IsoCurtain curtain, IsoGridSquare square, ColorInfo lightInfo, float nudge) {
      float dx = curtain.getType() == IsoObjectType.curtainW ? nudge : 0.0F;
      float dy = curtain.getType() == IsoObjectType.curtainN ? nudge : 0.0F;
      float offsetX = curtain.offsetX;
      float offsetY = curtain.offsetY;
      curtain.offsetX += IsoUtils.XToScreen(dx, dy, 0.0F, 0);
      curtain.offsetY += IsoUtils.YToScreen(dx, dy, 0.0F, 0);
      try {
         curtain.render(square.x + dx, square.y + dy, square.z, lightInfo, true, false, null);
      } finally {
         curtain.offsetX = offsetX;
         curtain.offsetY = offsetY;
      }
   }

   /**
    * pzopt: bakeRecordParallel, whether a W / N neighbour chunk's roof tile may draw a tile of this square joined to it
    * (renderJoinedRoofTile: same level from the square west / north, the level below from the one above that).
    */
   public static boolean pzoptRoofJoinTarget(IsoGridSquare sq) { // pzopt
      FBORenderCell c = instance; // pzopt
      IsoCell cell = IsoWorld.instance.currentCell; // pzopt
      if (PZMath.coordmodulo(sq.x, 8) == 0 && (c.pzoptRoofJoiner(cell.getGridSquare(sq.x - 1, sq.y, sq.z), IsoDirections.E, false) // pzopt
            || c.pzoptRoofJoiner(cell.getGridSquare(sq.x - 1, sq.y, sq.z + 1), IsoDirections.E, true))) { // pzopt
         return true; // pzopt
      } // pzopt
      return PZMath.coordmodulo(sq.y, 8) == 0 && (c.pzoptRoofJoiner(cell.getGridSquare(sq.x, sq.y - 1, sq.z), IsoDirections.S, false) // pzopt
         || c.pzoptRoofJoiner(cell.getGridSquare(sq.x, sq.y - 1, sq.z + 1), IsoDirections.S, true)); // pzopt
   } // pzopt

   private boolean pzoptRoofJoiner(IsoGridSquare j, IsoDirections dir, boolean below) { // pzopt
      if (j == null) { // pzopt
         return false; // pzopt
      } // pzopt
      List<IsoObject> objects = j.getObjects(); // pzopt
      int k = j.getObjects().size(); // pzopt
      for (int i = 0; i < k; i++) { // pzopt
         IsoSprite s = objects.get(i).sprite; // pzopt
         if (s == null) { // pzopt
            continue; // pzopt
         } // pzopt
         if (!s.pzoptRoofKnown() || (below ? this.isRoofTileWithPossibleSeamBelow(j, s, dir) : this.isRoofTileWithPossibleSeamSameLevel(j, s, dir))) { // pzopt
            return true; // pzopt
         } // pzopt
      } // pzopt
      return false; // pzopt
   } // pzopt

   /** pzopt: bakeRecordParallel, whether renderMinusFloor_NotDoorOrWall may draw a joined roof tile beside this one (pure reads once the sprite's roof properties are known). */
   public static boolean pzoptRoofJoinPossible(IsoGridSquare square, IsoSprite sprite) { // pzopt
      FBORenderCell c = instance; // pzopt
      return c.isRoofTileWithPossibleSeamSameLevel(square, sprite, IsoDirections.E) || c.isRoofTileWithPossibleSeamSameLevel(square, sprite, IsoDirections.S) // pzopt
         || c.isRoofTileWithPossibleSeamBelow(square, sprite, IsoDirections.E) || c.isRoofTileWithPossibleSeamBelow(square, sprite, IsoDirections.S); // pzopt
   } // pzopt

   private boolean isRoofTileset(IsoSprite sprite) {
      return sprite == null ? false : sprite.getRoofProperties() != null;
   }

   private boolean isRoofTileWithPossibleSeamSameLevel(IsoGridSquare square, IsoSprite sprite, IsoDirections dir) {
      if (sprite == null) {
         return false;
      } else if (dir == IsoDirections.E && PZMath.coordmodulo(square.x, 8) != 7) {
         return false;
      } else if (dir == IsoDirections.S && PZMath.coordmodulo(square.y, 8) != 7) {
         return false;
      } else {
         return !this.isRoofTileset(sprite) ? false : sprite.getRoofProperties().hasPossibleSeamSameLevel(dir);
      }
   }

   private boolean isRoofTileWithPossibleSeamBelow(IsoGridSquare square, IsoSprite sprite, IsoDirections dir) {
      if (sprite == null) {
         return false;
      } else {
         return !this.isRoofTileset(sprite) ? false : sprite.getRoofProperties().hasPossibleSeamLevelBelow(dir);
      }
   }

   private boolean areRoofTilesJoinedSameLevel(IsoSprite sprite1, IsoSprite sprite2, IsoDirections dir) {
      if (!this.isRoofTileset(sprite1)) {
         return false;
      } else if (!this.isRoofTileset(sprite2)) {
         return false;
      } else if (dir == IsoDirections.E) {
         return sprite1.getRoofProperties().isJoinedSameLevelEast(sprite2.getRoofProperties());
      } else {
         return dir == IsoDirections.S ? sprite1.getRoofProperties().isJoinedSameLevelSouth(sprite2.getRoofProperties()) : false;
      }
   }

   private boolean areRoofTilesJoinedLevelBelow(IsoSprite sprite1, IsoSprite sprite2, IsoDirections dir) {
      if (!this.isRoofTileset(sprite1)) {
         return false;
      } else if (!this.isRoofTileset(sprite2)) {
         return false;
      } else if (dir == IsoDirections.E) {
         return sprite1.getRoofProperties().isJoinedLevelBelowEast(sprite2.getRoofProperties());
      } else {
         return dir == IsoDirections.S ? sprite1.getRoofProperties().isJoinedLevelBelowSouth(sprite2.getRoofProperties()) : false;
      }
   }

   private void renderJoinedRoofTile(int playerIndex, IsoObject object, IsoGridSquare square2, IsoDirections dir) {
      if (square2 != null) {
         IsoGridSquare square = object.getSquare();

         for (int i = 0; i < square2.getObjects().size(); i++) {
            IsoObject object2 = square2.getObjects().get(i);
            if (square.z == square2.z
               ? this.areRoofTilesJoinedSameLevel(object.sprite, object2.sprite, dir)
               : this.areRoofTilesJoinedLevelBelow(object.sprite, object2.sprite, dir)) {
               ObjectRenderInfo renderInfo2 = object2.getRenderInfo(playerIndex);
               if (renderInfo2.targetAlpha == 0.0F || square.chunk != square2.chunk) {
                  float renderWidth = renderInfo2.renderWidth;
                  float renderHeight = renderInfo2.renderHeight;
                  this.calculateObjectRenderInfo(playerIndex, object2.square, object2);
                  renderInfo2.renderWidth = renderWidth;
                  renderInfo2.renderHeight = renderHeight;
                  if (object2.getRenderInfo(playerIndex).targetAlpha == 0.0F) {
                     continue;
                  }
               }

               if (pzopt.TileRecord.roofProbeOn) pzopt.TileRecord.roofProbe("joined", object, object2, square2, object2.getRenderInfo(playerIndex)); // pzopt: (gtw-record) devDrawListCheck's roof probe
               if (!(object2.getRenderInfo(playerIndex).targetAlpha < 1.0F)) {
                  object2.renderSquareOverride = square;
                  object2.renderDepthAdjust = -1.0E-5F;
                  object2.sx = 0.0F;
                  if (pzoptTranslucentOnly()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
                     object2.setTargetAlpha(playerIndex, object2.getRenderInfo(playerIndex).targetAlpha);
                  } else {
                     object2.setAlphaAndTarget(playerIndex, object2.getRenderInfo(playerIndex).targetAlpha);
                  }

                  object2.render(square2.x, square2.y, square2.z, this.sanitizeLightInfo(playerIndex, square2), true, false, null);
                  object2.sx = 0.0F;
                  object2.renderSquareOverride = null;
                  object2.renderDepthAdjust = 0.0F;
                  break;
               }
            }
         }
      }
   }

   private void pzoptBr39_renderWorldInventoryObjects(IsoGridSquare square, IsoGridSquare renderSquare, boolean bChunkTexture) { // pzopt: B39, no copy or sort for zero or one object
      if (this.shouldRenderSquare(renderSquare)) { // pzopt
         this.tempWorldInventoryObjects.clear(); // pzopt
         ArrayList<IsoWorldInventoryObject> pzoptBr39W = square.getWorldObjects(); // pzopt: B39
         if (pzoptBr39W.isEmpty()) { // pzopt: B39
            return; // pzopt: B39
         } // pzopt: B39
         if (pzoptBr39W.size() == 1) { // pzopt: B39, a list of one is sorted already
            this.tempWorldInventoryObjects.add(pzoptBr39W.get(0)); // pzopt: B39
         } else { // pzopt: B39
         PZArrayUtil.addAll(this.tempWorldInventoryObjects, pzoptBr39W); // pzopt: B39
         this.tempWorldInventoryObjects.sort(Comparator.comparingDouble(o -> o.xoff * o.xoff + o.yoff * o.yoff)); // pzopt
         } // pzopt: B39
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt

         for (int i = 0; i < this.tempWorldInventoryObjects.size(); i++) { // pzopt
            IsoWorldInventoryObject object = this.tempWorldInventoryObjects.get(i); // pzopt
            ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
            if (renderInfo.layer == ObjectRenderLayer.WorldInventoryObject && (!bChunkTexture || renderSquare == object.getRenderSquare())) { // pzopt
               this.renderWorldInventoryObject(object, bChunkTexture); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void renderWorldInventoryObjects(IsoGridSquare square, IsoGridSquare renderSquare, boolean bChunkTexture) {
      if (this.shouldRenderSquare(renderSquare)) {
         this.tempWorldInventoryObjects.clear();
         PZArrayUtil.addAll(this.tempWorldInventoryObjects, square.getWorldObjects());
         if (pzopt.Ds.sortsOn()) { // pzopt: dsSorts, mostly one or two items lie on a square
            int n = this.tempWorldInventoryObjects.size(); // pzopt
            if (n > 1) { // pzopt
               double[] near = this.pzoptItemSort.near(n); // pzopt
               for (int i = 0; i < n; i++) { // pzopt
                  IsoWorldInventoryObject o = this.tempWorldInventoryObjects.get(i); // pzopt
                  near[i] = o.xoff * o.xoff + o.yoff * o.yoff; // pzopt
               } // pzopt
               ArrayList<IsoWorldInventoryObject> stock = pzopt.ds.KeySort.stock(this.tempWorldInventoryObjects, Comparator.comparingDouble(o -> o.xoff * o.xoff + o.yoff * o.yoff)); // pzopt: devDsCheck
               this.pzoptItemSort.applyNear(this.tempWorldInventoryObjects, n); // pzopt
               pzopt.ds.KeySort.same(stock, this.tempWorldInventoryObjects, n, "items"); // pzopt
            } // pzopt
         } else // pzopt
         this.tempWorldInventoryObjects.sort(Comparator.comparingDouble(o -> o.xoff * o.xoff + o.yoff * o.yoff));
         int playerIndex = IsoCamera.frameState.playerIndex;

         for (int i = 0; i < this.tempWorldInventoryObjects.size(); i++) {
            IsoWorldInventoryObject object = this.tempWorldInventoryObjects.get(i);
            ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
            if (renderInfo.layer == ObjectRenderLayer.WorldInventoryObject && (!bChunkTexture || renderSquare == object.getRenderSquare())) {
               this.renderWorldInventoryObject(object, bChunkTexture);
            }
         }
      }
   }

   private void renderWorldInventoryObject(IsoWorldInventoryObject worldObj, boolean bChunkTexture) {
      IsoGridSquare square = worldObj.getSquare();
      int playerIndex = IsoCamera.frameState.playerIndex;
      if (bChunkTexture) {
         IsoGridSquare renderSquare = worldObj.getRenderSquare();
         if (!(worldObj.zoff < 0.01F)
            && (this.isTableTopObjectFadedOut(playerIndex, square) || this.isTableTopObjectSquareCutaway(playerIndex, square, worldObj.zoff))) {
            FBORenderLevels renderLevels = renderSquare.chunk.getRenderLevels(playerIndex);
            List<IsoGridSquare> squares = renderLevels.getCachedSquares_Items(renderSquare.z);
            if (!squares.contains(square)) {
               squares.add(square);
            }

            return;
         }

         if (!worldObj.getItem().getScriptItem().isWorldRender()) {
            return;
         }

         if (Core.getInstance().isOption3DGroundItem() && ItemModelRenderer.itemHasModel(worldObj.getItem())) {
            FBORenderLevels renderLevels = renderSquare.chunk.getRenderLevels(playerIndex);
            FBORenderChunk renderChunk = renderLevels.getFBOForLevel(renderSquare.z, Core.getInstance().getZoom(playerIndex));
            FBORenderItems.getInstance().render(renderChunk.index, worldObj);
            return;
         }
      }

      if (pzoptTranslucentOnly()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
         if (worldObj.zoff < 0.01F) {
            return;
         }

         if (!this.isTableTopObjectFadedOut(playerIndex, square) && !this.isTableTopObjectSquareCutaway(playerIndex, square, worldObj.zoff)) {
            return;
         }
      }

      if (!bChunkTexture && pzopt.VisCull.itemTiny(worldObj)) return; // pzopt: visItemMinPx, an item under N screen pixels at this zoom is not drawn
      ColorInfo lightInfo = square.getLightInfo(playerIndex);
      worldObj.render(square.x, square.y, square.z, lightInfo, true, false, null);
      if (!bChunkTexture) pzopt.VisCull.itemDrawn(worldObj); // pzopt: visItemMinPx, the item's size from the quads it drew (when asked for)
   }

   private boolean isTableTopObjectSquareCutaway(int playerIndex, IsoGridSquare square, float zoff) {
      IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
      IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
      boolean cutawaySelf = square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) != 0;
      boolean cutawayS = squareS != null && squareS.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) != 0;
      boolean cutawayE = squareE != null && squareE.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) != 0;
      if (IsoCamera.frameState.camCharacterSquare != null && IsoCamera.frameState.camCharacterSquare.getRoom() == square.getRoom()) {
         return false;
      }

      boolean bCutaway = cutawaySelf;
      if (square.has(IsoFlagType.cutN) && square.has(IsoFlagType.cutW)) {
         bCutaway |= cutawayS | cutawayE;
      } else if (square.has(IsoFlagType.cutW)) {
         bCutaway |= cutawayS;
      } else if (square.has(IsoFlagType.cutN)) {
         bCutaway |= cutawayE;
      }

      return bCutaway;
   }

   private boolean isTableTopObjectFadedOut(int playerIndex, IsoGridSquare square) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      return this.listContainsLocation(perPlayerData1.squaresObscuringPlayer, square.x, square.y, square.z)
         || this.listContainsLocation(perPlayerData1.fadingInSquares, square.x, square.y, square.z);
   }

   private void renderMinusFloorSE(IsoGridSquare square) {
      this.pzoptMinusFloorSE(square, null); // pzopt
   }

   private void pzoptMinusFloorSE(IsoGridSquare square, java.util.ArrayList<IsoObject> late) { // pzopt: stock's renderMinusFloorSE + the late ones
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.layer == ObjectRenderLayer.MinusFloorSE) {
            if (late != null && pzoptLate(object)) { // pzopt
               late.add(object); // pzopt
               continue; // pzopt
            } // pzopt
            this.renderMinusFloorSE(object);
         }
      }
   }

   private void renderMinusFloorSE(IsoObject object) {
      this.renderMinusFloor(object);
   }

   private void renderTranslucentFloor(IsoGridSquare square) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.layer == ObjectRenderLayer.TranslucentFloor) {
            this.renderTranslucent(object);
         }
      }
   }

   private void renderTranslucent(IsoGridSquare square) {
      if (pzopt.Config.INSTRUMENT) pzoptTl[7]++;
      this.renderTranslucent(square, ObjectRenderLayer.Translucent);
   }

   private static int pzoptBr40Stamp(int playerIndex) { // pzopt: B40
      return IsoWorld.instance.getFrameNo() * 4 + playerIndex; // pzopt
   } // pzopt

   private static int pzoptBr40Bits(IsoObject object, ObjectRenderInfo renderInfo) { // pzopt: B40, what the SE and outline walks would look at
      int m = renderInfo.cutawayOutline ? 2 : 0; // pzopt
      if (renderInfo.layer == ObjectRenderLayer.TranslucentSE) { // pzopt
         m |= 1; // pzopt
      } else if (object.sprite != null && !(object instanceof IsoTree) && !(object.sprite.pzoptRoofKnown() && object.sprite.getRoofProperties() == null)) { // pzopt
         m |= 1; // TileRecord.deferRoofIf may act on it in the SE walk // pzopt
      } // pzopt
      return m; // pzopt
   } // pzopt

   private void pzoptBr40_renderTranslucentSE(IsoGridSquare square) { // pzopt: B40, nothing for the SE walk in this square this frame
      if (square.pzoptBr40Stamp == pzoptBr40Stamp(IsoCamera.frameState.playerIndex) && (square.pzoptBr40Mask & 1) == 0) { // pzopt
         return; // pzopt
      } // pzopt
      this.renderTranslucent(square, ObjectRenderLayer.TranslucentSE); // pzopt
   } // pzopt

   private void pzoptBr40c_renderTranslucentSE(IsoGridSquare square) { // pzopt: B40, check form: a skipped walk has nothing to look at
      if (square.pzoptBr40Stamp == pzoptBr40Stamp(IsoCamera.frameState.playerIndex) && (square.pzoptBr40Mask & 1) == 0) { // pzopt
         pzopt.Br.check(40, 0, pzoptBr40Now(square) & 1); // pzopt
         return; // pzopt
      } // pzopt
      this.renderTranslucent(square, ObjectRenderLayer.TranslucentSE); // pzopt
   } // pzopt

   private static int pzoptBr40Now(IsoGridSquare square) { // pzopt: B40, the mask walked again
      int playerIndex = IsoCamera.frameState.playerIndex, m = 0; // pzopt
      List<IsoObject> objects = square.getObjects(); // pzopt
      for (int i = 0, n = objects.size(); i < n; i++) { // pzopt
         IsoObject object = objects.get(i); // pzopt
         m |= pzoptBr40Bits(object, object.getRenderInfo(playerIndex)); // pzopt
      } // pzopt
      return m; // pzopt
   } // pzopt

   private void renderTranslucentSE(IsoGridSquare square) {
      this.renderTranslucent(square, ObjectRenderLayer.TranslucentSE);
   }

   private void pzoptBr41_renderTranslucent(IsoGridSquare square, ObjectRenderLayer renderLayer) { // pzopt: B41, DrawRecorder.recording read once a square (it changes only between passes)
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      List<IsoObject> objects = square.getObjects(); // pzopt
      int size = objects.size(); // pzopt
      int pzoptBr40M = 0; // pzopt: B40 (upkeep while the conditions pass is on: the SE and outline walks' bits)
      boolean pzoptBr41Rec = pzopt.DrawRecorder.recording; // pzopt: B41

      for (int i = 0; i < size; i++) { // pzopt
         IsoObject object = objects.get(i); // pzopt
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
         if (pzopt.Br.ON) { pzoptBr40M |= pzoptBr40Bits(object, renderInfo); if (pzopt.Br.COUNT) pzopt.Br.upkeep(4); } // pzopt: B40
         if (pzoptBr41Rec && pzopt.TileRecord.deferRoofIf(object, square, renderLayer)) continue; // pzopt: (gtw-record) tileRecordParallel, a roof tile a W / N neighbour chunk's joined draw may move to or from this layer: decided at the splice
         if (renderInfo.layer == renderLayer) { // pzopt
            if (!(object instanceof IsoTree) && pzoptBr41Rec && pzopt.TileRecord.treeFlushPoint()) { // pzopt: tileRecordParallel, the flush happens at splice time
            } else // pzopt
            if (!(object instanceof IsoTree) && !FBORenderTrees.current.trees.isEmpty()) { // pzopt
               SpriteRenderer.instance.drawGeneric(FBORenderTrees.current); // pzopt
               FBORenderTrees.current = FBORenderTrees.alloc(); // pzopt
               FBORenderTrees.current.init(); // pzopt
            } // pzopt

            this.renderTranslucent(object); // pzopt
         } // pzopt
      } // pzopt
      if (pzopt.Br.ON && renderLayer == ObjectRenderLayer.Translucent) { // pzopt: B40
         square.pzoptBr40Mask = (byte)pzoptBr40M; // pzopt: B40
         square.pzoptBr40Stamp = pzoptBr40Stamp(playerIndex); // pzopt: B40
         if (pzopt.Br.COUNT) pzopt.Br.upkeep(3); // pzopt: B40
      } // pzopt: B40
   } // pzopt

   private void renderTranslucent(IsoGridSquare square, ObjectRenderLayer renderLayer) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();
      int pzoptBr40M = 0; // pzopt: B40 (upkeep while the conditions pass is on: the SE and outline walks' bits)

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (pzopt.Br.ON) { pzoptBr40M |= pzoptBr40Bits(object, renderInfo); if (pzopt.Br.COUNT) pzopt.Br.upkeep(4); } // pzopt: B40
         if (pzopt.DrawRecorder.recording && pzopt.TileRecord.deferRoofIf(object, square, renderLayer)) continue; // pzopt: (gtw-record) tileRecordParallel, a roof tile a W / N neighbour chunk's joined draw may move to or from this layer: decided at the splice
         if (renderInfo.layer == renderLayer) {
            if (!(object instanceof IsoTree) && pzopt.DrawRecorder.recording && pzopt.TileRecord.treeFlushPoint()) { // pzopt: tileRecordParallel, the flush happens at splice time
            } else // pzopt
            if (!(object instanceof IsoTree) && !FBORenderTrees.current.trees.isEmpty()) {
               SpriteRenderer.instance.drawGeneric(FBORenderTrees.current);
               FBORenderTrees.current = FBORenderTrees.alloc();
               FBORenderTrees.current.init();
            }

            this.renderTranslucent(object);
         }
      }
      if (pzopt.Br.ON && renderLayer == ObjectRenderLayer.Translucent) { // pzopt: B40
         square.pzoptBr40Mask = (byte)pzoptBr40M; // pzopt: B40
         square.pzoptBr40Stamp = pzoptBr40Stamp(playerIndex); // pzopt: B40
         if (pzopt.Br.COUNT) pzopt.Br.upkeep(3); // pzopt: B40
      } // pzopt: B40
   }

   /**
    * pzopt: stock FBORenderLevels.NLevels.invalidate() also empties the level's per-frame square lists (items on
    * tables, obscuring furniture, cutaway window frames, corpses, animated attachments, flies, puddles, translucent
    * floor) whenever a level is invalidated outside performRenderTiles, because the bake that follows in the same
    * frame rebuilds them. With a held re-bake (Config.LIGHTING_REBAKE_MS, REBAKE_BUDGET) the previous texture stays
    * on screen but those lists were already cleared, so for the held frames nothing per-frame was drawn: objects on
    * tables, doors, windows and corpses blinked out for 1-3 frames (2026-09-20, runs flick-*). The lists only ever
    * change at a bake (clearCachedSquares(level) at its start), so keeping them across invalidations keeps them
    * matched to whatever texture is on screen. Stock's own flow is unchanged: every bake rebuilds them anyway.
    */
   private static boolean pzoptKeepPerFrameLists() {
      return pzopt.Overrides.enabled() && (pzopt.Config.LIGHTING_REBAKE_MS > 0 || pzopt.Config.REBAKE_BUDGET > 0 || pzopt.Config.BAKE_BUDGET > 0);
   }

   /**
    * pzopt: the per-frame square lists belong to a group of two levels (FBORenderLevels.NLevels) and stock clears
    * them only when the group's lower level is rebuilt. With the lists kept across invalidations, an upper level
    * rebuilt without its lower level (a held or budgeted lower level, a zoom plan step) appended its squares a
    * second time: 84 puddle squares on one 64-square level overflowed PuddleVbo and the thrown exception skipped
    * the rest of the world pass (water, splashes, translucent objects, fog) on those frames (run uiz-storm240,
    * 2026-09-24, the Workshop "weather layer / fog flashing" reports). Drop the level's own entries first, so its
    * rebuild replaces them and the other level's stay.
    */
   private static void pzoptDropLevelSquares(FBORenderLevels renderLevels, int level) {
      pzoptDupSquaresDropped += pzoptDropLevel(renderLevels.getCachedSquares_AnimatedAttachments(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_Corpses(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_CutawayWindowFrames(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_Flies(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_Items(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_Puddles(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_TranslucentFloor(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_TranslucentNonFloor(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_Water(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_WaterShore(level), level)
         + pzoptDropLevel(renderLevels.getCachedSquares_WaterAttach(level), level);
   }

   private static int pzoptDropLevel(List<IsoGridSquare> squares, int level) {
      int n = squares.size();
      int kept = 0;
      for (int i = 0; i < n; i++) {
         IsoGridSquare square = squares.get(i);
         if (square.getZ() != level) {
            squares.set(kept++, square);
         }
      }
      for (int i = n - 1; i >= kept; i--) {
         squares.remove(i);
      }
      return n - kept;
   }

   private static long pzoptDupSquaresDropped; // pzopt: entries pzoptDropLevelSquares removed (bake counters)

   // pzopt: bake budget — chunk-level textures (re)baked per frame; the rest keep their previous texture for a frame
   private int pzoptBakesThisFrame;
   private int pzoptRebakesThisFrame; // pzopt: re-bake budget (Config.REBAKE_BUDGET)
   private int pzoptStrongThisFrame; // pzopt: strong re-bakes granted this frame (Config.LIGHTING_STRONG_BUDGET)
   private int pzoptCreatesThisFrame; // pzopt: never-baked levels baked this frame (Config.BAKE_BUDGET counts only these)
   private int pzoptCreatesDeferredThisFrame; // pzopt: never-baked levels left black this frame
   private int pzoptCreatesDeferredLastFrame; // pzopt: ... and last frame: > 0 holds the optional re-bakes (creation first)
   private static long pzoptCreatesStarved; // pzopt: counter for the log line

   /**
    * pzopt: whether this level's strong lighting change (pzopt.LightDirt) re-bakes now. Granted while the frame's strong
    * budget lasts; past it the level is held like weak drift (it re-bakes within lightingRebakeMs or the spread anyway).
    */
   private int pzoptStrongBudgetNow = -1; // pzopt: lightingStrongFrameMs, the adaptive strong budget of this frame
   private int pzoptStrongBudgetFrame = -1;

   /**
    * pzopt: the frame's strong re-bake budget. With lightingStrongFrameMs > 0 it follows the last game-thread frame step
    * (pzopt.FrameCap.lastStepNs, the limiter's wait excluded): over the threshold it halves (down to 1), under 3/4 of it
    * it grows by one, up to lightingStrongBudget. The out-of-sight fade (darkMulti) moves per unit of game time, so a slow
    * frame moves every exterior square further, marks more levels strong, bakes more textures (GPU work) and slows the
    * next frame: at ~30 fps in downtown Louisville the loop held ~30 % of the runs of 2026-09-22 at twice the GPU time
    * per frame. Held strong levels still re-bake within lightingRebakeMs or the spread.
    */
   private int pzoptStrongBudget() {
      int budget = pzopt.Config.LIGHTING_STRONG_BUDGET;
      float thresholdMs = pzopt.Config.LIGHTING_STRONG_FRAME_MS;
      if (budget <= 0 || thresholdMs <= 0.0F) {
         return budget;
      }
      int frame = IsoWorld.instance.getFrameNo();
      if (frame != this.pzoptStrongBudgetFrame) {
         this.pzoptStrongBudgetFrame = frame;
         if (this.pzoptStrongBudgetNow < 0) {
            this.pzoptStrongBudgetNow = budget;
         }
         long lastStepNs = pzopt.FrameCap.lastStepNs;
         if (lastStepNs > 0L) {
            float lastMs = lastStepNs / 1e6F;
            if (lastMs > thresholdMs) {
               this.pzoptStrongBudgetNow = Math.max(1, this.pzoptStrongBudgetNow / 2);
               pzoptStrongBudgetCuts++;
            } else if (lastMs < thresholdMs * 0.75F) {
               this.pzoptStrongBudgetNow = Math.min(budget, this.pzoptStrongBudgetNow + 1);
            }
         }
      }
      return this.pzoptStrongBudgetNow;
   }

   private static long pzoptStrongBudgetCuts; // pzopt: frames that halved the strong budget (log)

   // pzopt: compositeShaderRun (2026-09-25, the Rosewood drive). FBORenderChunkManager.endFrame's non-combined path, with one
   // difference: FBORenderChunk.renderInWorldMainThread ends the chunk shader after every chunk-level texture, so the render
   // thread switched chunk shader -> default -> chunk shader ~350 times a frame (DrawStats: program 0 was the most started
   // program) with nothing drawn in between; here the shader ends once after the last chunk. Each chunk still starts the
   // chunk shader with its own depth texture and chunk depth, draws its quad and sets the same state, in the same order.
   private void pzoptCompositeChunks() {
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      if (!m.toRenderThisFrame.isEmpty()) {
         int playerIndex = IsoCamera.frameState.playerIndex;
         int offscreenWidth = Core.getInstance().getOffscreenWidth(playerIndex);
         int offscreenHeight = Core.getInstance().getOffscreenHeight(playerIndex);
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrameNoZoom(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
         boolean started = false;
         for (int i = 0; i < m.toRenderThisFrame.size(); i++) {
            FBORenderChunk rc = m.toRenderThisFrame.get(i);
            if (rc.getRenderLevels().getPlayerIndex() == playerIndex) {
               pzoptCompositeOne(rc, playerIndex);
               started |= zombie.core.SceneShaderStore.chunkRenderShader != null;
            }
         }
         if (started) {
            IndieGL.EndShader();
         }
         SpriteRenderer.instance.glDoEndFrame();
         SpriteRenderer.instance.glDoStartFrame(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex);
      }
      m.submitCachesForFrame();
      SpriteRenderer.instance.releaseFBORenderChunkLock();
   }

   // pzopt: compositeMdi (2026-11-17, pzopt.GlModern): FBORenderChunkManager.endFrame's non-combined path with the per-chunk
   // renderInWorldMainThread replaced by one record each (the same rectangle, chunk depth and filters it computes) and one
   // generic drawer that draws them all with glMultiDrawArraysIndirect. The state each chunk set (premultiplied blend,
   // depth test LEQUAL, depth writes) is set once before it; the chunk shader is never started (the drawer has its own
   // program with the stock composite's arithmetic).
   private void pzoptCompositeMdi() { // pzopt
      FBORenderChunkManager m = FBORenderChunkManager.instance; // pzopt
      if (!m.toRenderThisFrame.isEmpty() && zombie.core.SceneShaderStore.chunkRenderShader != null) { // pzopt
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
         int offscreenWidth = Core.getInstance().getOffscreenWidth(playerIndex); // pzopt
         int offscreenHeight = Core.getInstance().getOffscreenHeight(playerIndex); // pzopt
         SpriteRenderer.instance.glDoEndFrame(); // pzopt
         SpriteRenderer.instance.glDoStartFrameNoZoom(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex); // pzopt
         IndieGL.glBlendFuncSeparate(1, 771, 773, 1); // pzopt
         IndieGL.glDepthFunc(515); // pzopt
         IndieGL.glDepthMask(true); // pzopt
         IndieGL.enableDepthTest(); // pzopt
         pzopt.GlModern.begin(); // pzopt
         int pcx = PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F); // pzopt
         int pcy = PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F); // pzopt
         zombie.iso.PlayerCamera camera = IsoCamera.cameras[playerIndex]; // pzopt
         float zoom = IsoCamera.frameState.zoom; // pzopt
         boolean mipOption = DebugOptions.instance.fboRenderChunk.mipMaps.getValue(); // pzopt
         for (int i = 0; i < m.toRenderThisFrame.size(); i++) { // pzopt
            FBORenderChunk rc = m.toRenderThisFrame.get(i); // pzopt
            if (rc.getRenderLevels().getPlayerIndex() != playerIndex) { // pzopt
               continue; // pzopt
            } // pzopt
            IsoDepthHelper.Results result = IsoDepthHelper.getChunkDepthData(pcx, pcy, rc.chunk.wx, rc.chunk.wy, rc.getMinLevel()); // pzopt
            float depthStart = (result.indexX + result.indexY - camera.fixJigglyModelsSquareX - camera.fixJigglyModelsSquareY) / 8.0F / 40.0F; // pzopt
            depthStart *= 0.46187335F; // pzopt
            float chunkDepth = depthStart - FBORenderLevels.calculateMinLevel(rc.getMinLevel()) * 0.0028867084F; // pzopt
            float x = IsoUtils.XToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0); // pzopt
            float y = IsoUtils.YToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0); // pzopt
            float w = rc.w; // pzopt
            float h = rc.h; // pzopt
            if (rc.highRes) { // pzopt
               w /= 2.0F; // pzopt
               h /= 2.0F; // pzopt
            } // pzopt
            y -= FBORenderChunk.PIXELS_PER_LEVEL * (rc.getTopLevel() - rc.getMinLevel() + 1); // pzopt
            y -= FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel()); // pzopt
            x -= IsoCamera.getOffX(); // pzopt
            y -= IsoCamera.getOffY(); // pzopt
            x /= zoom; // pzopt
            y /= zoom; // pzopt
            w /= zoom; // pzopt
            h /= zoom; // pzopt
            x -= w / 2.0F; // pzopt
            x += camera.fixJigglyModelsX; // pzopt
            y += camera.fixJigglyModelsY; // pzopt
            boolean mip = mipOption && !rc.highRes; // pzopt
            boolean magLinear = zoom == 0.75F || pzopt.FarLod.SHRINK && pzopt.FarLod.small(rc); // pzopt: chunkShrink, a half-size picture is at one texel a pixel at zoom 2: read as the full one's level 1 is
            if (rc.tex.getTextureId() != null) { // pzopt: the stock path's filter records (a later stock bind sends them as before)
               rc.tex.getTextureId().setMinFilter(mip ? 9987 : 9728); // pzopt
               rc.tex.getTextureId().setMagFilter(magLinear ? 9729 : 9728); // pzopt
            } // pzopt
            Texture tex = pzopt.FarLod.SHRINK ? pzopt.FarLod.colour(rc) : rc.getTexture(); // pzopt: chunkShrink (devChunkShrinkAlternate shows the kept full-size one in turn)
            if (tex != null && tex.isReady()) { // pzopt: SpriteRenderer.render's own skip
               pzopt.GlModern.add(x, y, w, h, tex, pzopt.FarLod.SHRINK ? pzopt.FarLod.depth(rc) : rc.depth, chunkDepth, mip, magLinear, rc.index); // pzopt: devMdiMask (mc-integ) reads pzopt.Cull's mask of this pool slot
            } // pzopt
            rc.renderX = x; // pzopt
            rc.renderY = y; // pzopt
            rc.renderW = w; // pzopt
            rc.renderH = h; // pzopt
         } // pzopt
         pzopt.GlModern.end(); // pzopt
         SpriteRenderer.instance.glDoEndFrame(); // pzopt
         SpriteRenderer.instance.glDoStartFrame(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex); // pzopt
      } // pzopt
      m.submitCachesForFrame(); // pzopt
      SpriteRenderer.instance.releaseFBORenderChunkLock(); // pzopt
   } // pzopt

   // pzopt: compositeCull (2026-12-05, pzopt.Cull, the Minecraft-mod techniques pass): pzoptCompositeMdi's records (the same
   // rectangle, chunk depth and filters FBORenderChunk.renderInWorldMainThread computes) plus the texture's pool index, drawn by
   // pzopt.Cull's generic drawer (trimmed to the texture's mask cells, front to back, conservative depth, per the entry).
   private void pzoptCompositeCull() { // pzopt
      FBORenderChunkManager m = FBORenderChunkManager.instance; // pzopt
      if (!m.toRenderThisFrame.isEmpty() && zombie.core.SceneShaderStore.chunkRenderShader != null) { // pzopt
         int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
         int offscreenWidth = Core.getInstance().getOffscreenWidth(playerIndex); // pzopt
         int offscreenHeight = Core.getInstance().getOffscreenHeight(playerIndex); // pzopt
         SpriteRenderer.instance.glDoEndFrame(); // pzopt
         SpriteRenderer.instance.glDoStartFrameNoZoom(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex); // pzopt
         IndieGL.glBlendFuncSeparate(1, 771, 773, 1); // pzopt
         IndieGL.glDepthFunc(515); // pzopt
         IndieGL.glDepthMask(true); // pzopt
         IndieGL.enableDepthTest(); // pzopt
         pzopt.Cull.begin(); // pzopt
         int pcx = PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F); // pzopt
         int pcy = PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F); // pzopt
         zombie.iso.PlayerCamera camera = IsoCamera.cameras[playerIndex]; // pzopt
         float zoom = IsoCamera.frameState.zoom; // pzopt
         boolean mipOption = DebugOptions.instance.fboRenderChunk.mipMaps.getValue(); // pzopt
         for (int i = 0; i < m.toRenderThisFrame.size(); i++) { // pzopt
            FBORenderChunk rc = m.toRenderThisFrame.get(i); // pzopt
            if (rc.getRenderLevels().getPlayerIndex() != playerIndex) { // pzopt
               continue; // pzopt
            } // pzopt
            IsoDepthHelper.Results result = IsoDepthHelper.getChunkDepthData(pcx, pcy, rc.chunk.wx, rc.chunk.wy, rc.getMinLevel()); // pzopt
            float depthStart = (result.indexX + result.indexY - camera.fixJigglyModelsSquareX - camera.fixJigglyModelsSquareY) / 8.0F / 40.0F; // pzopt
            depthStart *= 0.46187335F; // pzopt
            float chunkDepth = depthStart - FBORenderLevels.calculateMinLevel(rc.getMinLevel()) * 0.0028867084F; // pzopt
            float x = IsoUtils.XToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0); // pzopt
            float y = IsoUtils.YToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0); // pzopt
            float w = rc.w; // pzopt
            float h = rc.h; // pzopt
            if (rc.highRes) { // pzopt
               w /= 2.0F; // pzopt
               h /= 2.0F; // pzopt
            } // pzopt
            y -= FBORenderChunk.PIXELS_PER_LEVEL * (rc.getTopLevel() - rc.getMinLevel() + 1); // pzopt
            y -= FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel()); // pzopt
            x -= IsoCamera.getOffX(); // pzopt
            y -= IsoCamera.getOffY(); // pzopt
            x /= zoom; // pzopt
            y /= zoom; // pzopt
            w /= zoom; // pzopt
            h /= zoom; // pzopt
            x -= w / 2.0F; // pzopt
            x += camera.fixJigglyModelsX; // pzopt
            y += camera.fixJigglyModelsY; // pzopt
            boolean mip = mipOption && !rc.highRes; // pzopt
            boolean magLinear = zoom == 0.75F; // pzopt
            if (rc.tex.getTextureId() != null) { // pzopt: the stock path's filter records (a later stock bind sends them as before)
               rc.tex.getTextureId().setMinFilter(mip ? 9987 : 9728); // pzopt
               rc.tex.getTextureId().setMagFilter(magLinear ? 9729 : 9728); // pzopt
            } // pzopt
            Texture tex = rc.getTexture(); // pzopt
            if (tex != null && tex.isReady()) { // pzopt: SpriteRenderer.render's own skip
               pzopt.Cull.add(x, y, w, h, tex, rc.depth, chunkDepth, mip, magLinear, rc.index); // pzopt
            } // pzopt
            rc.renderX = x; // pzopt
            rc.renderY = y; // pzopt
            rc.renderW = w; // pzopt
            rc.renderH = h; // pzopt
         } // pzopt
         pzopt.Cull.end(); // pzopt
         SpriteRenderer.instance.glDoEndFrame(); // pzopt
         SpriteRenderer.instance.glDoStartFrame(offscreenWidth, offscreenHeight, Core.getInstance().getCurrentPlayerZoom(), playerIndex); // pzopt
      } // pzopt
      m.submitCachesForFrame(); // pzopt
      SpriteRenderer.instance.releaseFBORenderChunkLock(); // pzopt
   } // pzopt

   /** FBORenderChunk.renderInWorldMainThread without its closing EndShader (non-combined path; see pzoptCompositeChunks). */
   private static void pzoptCompositeOne(FBORenderChunk rc, int playerIndex) {
      if (zombie.core.SceneShaderStore.chunkRenderShader != null) {
         IndieGL.StartShader(zombie.core.SceneShaderStore.chunkRenderShader.getID());
         int numSprites = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites;
         TextureDraw texd = SpriteRenderer.instance.states.getPopulatingActiveState().sprite[numSprites - 1];
         texd.tex1 = rc.depth;
         IsoDepthHelper.Results result = IsoDepthHelper.getChunkDepthData(PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F),
            PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F), rc.chunk.wx, rc.chunk.wy, rc.getMinLevel());
         texd.chunkDepth = result.depthStart;
         zombie.iso.PlayerCamera camera = IsoCamera.cameras[playerIndex];
         float dx = camera.fixJigglyModelsSquareX;
         float dy = camera.fixJigglyModelsSquareY;
         float depthStart = (result.indexX + result.indexY - dx - dy) / 8.0F / 40.0F;
         depthStart *= 0.46187335F;
         texd.chunkDepth = depthStart - FBORenderLevels.calculateMinLevel(rc.getMinLevel()) * 0.0028867084F;
      }
      IndieGL.glBlendFuncSeparate(1, 771, 773, 1);
      float x = IsoUtils.XToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0);
      float y = IsoUtils.YToScreen(rc.chunk.wx * 8, rc.chunk.wy * 8, rc.getMinLevel(), 0);
      float w = rc.w;
      float h = rc.h;
      if (rc.highRes) {
         w /= 2.0F;
         h /= 2.0F;
      }
      y -= FBORenderChunk.PIXELS_PER_LEVEL * (rc.getTopLevel() - rc.getMinLevel() + 1);
      y -= FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel());
      x -= IsoCamera.getOffX();
      y -= IsoCamera.getOffY();
      x /= IsoCamera.frameState.zoom;
      y /= IsoCamera.frameState.zoom;
      w /= IsoCamera.frameState.zoom;
      h /= IsoCamera.frameState.zoom;
      x -= w / 2.0F;
      x += IsoCamera.cameras[playerIndex].fixJigglyModelsX;
      y += IsoCamera.cameras[playerIndex].fixJigglyModelsY;
      if (rc.tex.getTextureId() != null) {
         boolean bMipMaps = DebugOptions.instance.fboRenderChunk.mipMaps.getValue() && !rc.highRes;
         rc.tex.getTextureId().setMinFilter(bMipMaps ? 9987 : 9728);
         rc.tex.getTextureId().setMagFilter(IsoCamera.frameState.zoom == 0.75F || pzopt.FarLod.SHRINK && pzopt.FarLod.small(rc) ? 9729 : 9728); // pzopt: chunkShrink
      }
      IndieGL.glDepthFunc(515);
      IndieGL.glDepthMask(true);
      IndieGL.enableDepthTest();
      SpriteRenderer.instance.render(rc.getTexture(), x, y, w, h, 1.0F, 1.0F, 1.0F, 1.0F, null);
      IndieGL.enableDepthTest();
      IndieGL.glDepthMask(true);
      rc.renderX = x;
      rc.renderY = y;
      rc.renderW = w;
      rc.renderH = h;
   }

   private boolean pzoptSchedNow; // pzopt: bakeScheduler decides this frame (off during a zoom flood and the resume-shot capture)
   private boolean pzoptSchedPlanned; // pzopt: bakeScheduler planned this frame (renderTilesInternal, before prepareChunksForUpdating)

   // pzopt: bakeScheduler (pzopt.BakeScheduler). Every dirty on-screen level is offered once a frame with its class and
   // its chunk's distance to the camera character; the grants are read back in renderOneLevel. A lighting-only level
   // (flag 32 alone, not strong) baked less than lightingRebakeMs ago is not offered: it keeps its texture, as before.
   private void pzoptSchedulePlan(int playerIndex, long currentTimeMillis) { // pzopt
      boolean pzoptPairs = pzopt.LoopAb.on(pzopt.LoopAb.I_B48); // pzopt: loops=B48
      pzopt.BakeScheduler s = pzopt.BakeScheduler.get(playerIndex);
      int frameNo = IsoWorld.instance.getFrameNo();
      s.begin(frameNo);
      s.cameraLevel(PZMath.fastfloor(IsoCamera.frameState.camCharacterZ)); // pzopt: bakeLevelChangeFrames, a floor change bakes at once
      float zoom = Core.getInstance().getZoom(playerIndex);
      int pcx = PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F);
      int pcy = PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F);
      if (pzopt.Config.BAKE_AHEAD_MS > 0) { // pzopt: bakeAheadMs (mc-c2me), nearest first from the chunk the character reaches in bakeAheadMs
         pzopt.TravelAhead pzoptAhead = pzopt.TravelAhead.get(playerIndex); // pzopt
         pzoptAhead.update(IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterY, System.nanoTime()); // pzopt
         if (pzopt.C2meAb.on(pzopt.C2meAb.BAKE_AHEAD)) { // pzopt
            pcx = pzoptAhead.chunkX(pzopt.Config.BAKE_AHEAD_MS); // pzopt
            pcy = pzoptAhead.chunkY(pzopt.Config.BAKE_AHEAD_MS); // pzopt
         } // pzopt
      } // pzopt
      FBORenderCell.PerPlayerData perPlayerData1s = this.perPlayerData[playerIndex];
      ArrayList<IsoChunk> chunks = perPlayerData1s.onScreenChunks;
      for (int i = 0; i < chunks.size(); i++) {
         IsoChunk c = chunks.get(i);
         FBORenderLevels rl = c.getRenderLevels(playerIndex);
         for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
            if (z != rl.getMinLevel(z) || !rl.isOnScreen(z) || !rl.isDirty(z, zoom)) {
               continue;
            }
            FBORenderChunk rc = rl.getFBOForLevel(z, zoom);
            boolean pzoptWasEmpty = pzopt.EmptyLevels.ON && (c.pzoptEmptyLevels[playerIndex] & pzopt.EmptyLevels.bit(z)) != 0L; // pzopt: emptyLevelSkip
            if (pzopt.EmptyLevels.ON && this.pzoptEmptyLevel(c, rl, z, playerIndex, zoom)) { // pzopt: emptyLevelSkip, renderOneLevel skips it: no grant
               continue; // pzopt
            } // pzopt
            // A level last found fully occluded (renderOneLevel returns before the bake decision) is not offered while the
            // occlusion stays as it was. The plan runs before this frame's occlusion pass, so it only reads the stored count
            // (writing one from last frame's grid left levels at 0 for good: nothing baked, run td-combo5); a level without
            // a texture is always offered (at worst an unused grant).
            if (FBORenderOcclusion.getInstance().enabled && rc != null && !perPlayerData1s.occlusionChanged && rl.getRenderedSquaresCount(z) == 0) {
               continue;
            }
            boolean noTexture = rc == null || rl.isDirty(z, 512L, zoom);
            int klass;
            if ((!noTexture || pzoptWasEmpty) && rl.isDirty(z, 1L | 2L | 4L | 8L | 16L | 64L | 128L | 256L | 4096L | 8192L, zoom)) { // pzopt: pzoptWasEmpty = emptyLevelSkip, the first object in an empty level shows at once
               klass = pzopt.BakeScheduler.MUST;
            } else if (noTexture) {
               klass = pzopt.BakeScheduler.ARRIVAL;
            } else if (rl.isDirty(z, 2048L | 16384L, zoom)) {
               klass = pzopt.BakeScheduler.CUTAWAY;
            } else if (rl.isDirty(z, pzopt.BakeScheduler.DIRTY_FIRST_SIGHT, zoom)) {
               klass = pzopt.BakeScheduler.STRONG; // pzopt: pplUnseenAmbient, a square seen for the first time baked black until now
            } else if (rl.isDirty(z, ~(32L | pzopt.BakeScheduler.DIRTY_SEAM_LOW | pzopt.BakeScheduler.DIRTY_FIRST_SIGHT), zoom)) {
               klass = pzopt.BakeScheduler.REDRAW;
            } else if (rl.isDirty(z, pzopt.BakeScheduler.DIRTY_SEAM_LOW, zoom)) {
               klass = pzopt.BakeScheduler.LIGHT; // seamDirections: a neighbour this level's seams do not read loaded
            } else if (pzopt.LightDirt.rebakeNow(c, z, frameNo)) {
               klass = pzopt.BakeScheduler.STRONG;
            } else {
               Long last = this.pzoptLastBakeMs.get(rc);
               if (last != null && currentTimeMillis - last < pzopt.Config.LIGHTING_REBAKE_MS) {
                  continue; // held like before: the drift shows at the next re-bake
               }
               klass = pzopt.BakeScheduler.LIGHT;
            }
            if (pzopt.BakeScheduler.SETTLE && s.settle(c, playerIndex, z, klass, !rl.isDirty(z, ~pzopt.BakeScheduler.SETTLE_DIRT, zoom), Math.max(Math.abs(c.wx - pcx), Math.abs(c.wy - pcy)))) { // pzopt: rebakeSettleMs
               continue; // pzopt: waits for its neighbours, or offered as settled
            } // pzopt
            s.offer(c, z, klass, Math.max(Math.abs(c.wx - pcx), Math.abs(c.wy - pcy)));
         }
      }
      s.plan(s.budget(pzopt.Pacing.capIntervalNs()));
   }

   private boolean pzoptStrongNow(IsoChunk c, int level) {
      if (!pzopt.LightDirt.rebakeNow(c, level, IsoWorld.instance.getFrameNo())) {
         return false;
      }
      int budget = this.pzoptStrongBudget();
      if (budget > 0 && this.pzoptStrongThisFrame >= budget) {
         pzoptStrongHeld++;
         return false;
      }
      this.pzoptStrongThisFrame++;
      pzoptStrongRebakes++;
      return true;
   }
   private final java.util.IdentityHashMap<FBORenderChunk, Integer> pzoptRebakeHeldSince = new java.util.IdentityHashMap<>();
   // pzopt: zoomRetain (2026-09-22, pzopt.ZoomRetain): kept textures back on screen, re-baked under their own budget
   private static final boolean pzoptZoomRetain = pzopt.Overrides.enabled() && pzopt.Config.ZOOM_RETAIN;
   private int pzoptZoomRebakesThisFrame;
   private final float[] pzoptLastZoom = new float[4];
   private boolean pzoptZoomFlood;
   private boolean pzoptZoomChangedNow; // the zoom changed this frame (dev tally of what still bakes in that frame)
   private int pzoptZoomDeferredThisFrame;
   private int pzoptZoomAllowLeft; // this frame's plan credits not given to a pending level (first-sight flood levels take them)
   private int pzoptZoomBudgetNow = pzopt.Config.ZOOM_REBAKE_BUDGET; // adaptive: halves after a long frame, grows back after short ones
   private final ArrayList<IsoChunk> pzoptZoomPending = new ArrayList<>();

   /**
    * The frame's zoom plan: the pending levels (c.pzoptZoomReturned) of the loaded chunks sorted by their chunk's distance
    * to the camera character, the first pzoptZoomBudgetNow of them allowed (c.pzoptZoomAllowed). The count follows the last
    * game-thread frame step (FrameCap.lastStepNs, the limiter's wait excluded): over ZOOM_FRAME_MS it halves (a fresh chunk texture costs the render thread ~1 ms of GL allocation
    * on top of the bake, and that wait shows up here), under 3/4 of it grows by two, within [4, zoomRebakeBudget].
    */
   private void pzoptZoomPlan(int playerIndex) {
      long lastStepNs = pzopt.FrameCap.lastStepNs; // the previous frame step's own length (no limiter wait, so a 60 fps cap is not read as a long frame)
      if (lastStepNs > 0L) {
         float lastMs = lastStepNs / 1e6F;
         if (lastMs > pzopt.Config.ZOOM_FRAME_MS) {
            this.pzoptZoomBudgetNow = Math.max(4, this.pzoptZoomBudgetNow / 2);
         } else if (lastMs < pzopt.Config.ZOOM_FRAME_MS * 0.75F) {
            this.pzoptZoomBudgetNow = Math.min(pzopt.Config.ZOOM_REBAKE_BUDGET, this.pzoptZoomBudgetNow + 2);
         }
      }
      this.pzoptZoomAllowLeft = this.pzoptZoomBudgetNow;
      IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];
      ArrayList<IsoChunk> pending = this.pzoptZoomPending;
      pending.clear();
      for (int xx = 0; xx < IsoChunkMap.chunkGridWidth; xx++) {
         for (int yy = 0; yy < IsoChunkMap.chunkGridWidth; yy++) {
            IsoChunk c = chunkMap.getChunk(xx, yy);
            if (c != null && c.pzoptZoomReturned[playerIndex] != 0L) {
               // the on-screen scan (checkNewlyOnScreenChunks, before this plan, reading last frame's flood flag) marks a
               // camera-motion return allowed at once: outside a flood the mark stands and is not charged to the budget
               // (the plan used to clear it here, so those returns competed nearest-first within the budget and a pan over
               // seen ground after a slow frame drew stale textures for a frame or two); in a flood frame it is sorted in
               c.pzoptZoomAllowed[playerIndex] = this.pzoptZoomFlood ? 0L : c.pzoptZoomAllowed[playerIndex] & c.pzoptZoomReturned[playerIndex];
               pending.add(c);
            }
         }
      }
      if (pending.isEmpty()) {
         return;
      }
      if (this.pzoptZoomFlood) {
         pzopt.ZoomRetain.floodFrames++;
      }
      IsoGameCharacter ch = IsoCamera.getCameraCharacter();
      final float px = ch != null ? ch.getX() : IsoCamera.frameState.camCharacterX;
      final float py = ch != null ? ch.getY() : IsoCamera.frameState.camCharacterY;
      pending.sort((a, b) -> Float.compare(pzoptChunkDist2(a, px, py), pzoptChunkDist2(b, px, py)));
      int left = this.pzoptZoomBudgetNow;
      for (int i = 0; i < pending.size() && left > 0; i++) {
         IsoChunk c = pending.get(i);
         long allowed = c.pzoptZoomAllowed[playerIndex]; // the scan's uncharged marks, if any
         long bits = c.pzoptZoomReturned[playerIndex] & ~allowed;
         while (bits != 0L && left > 0) {
            long low = bits & -bits;
            allowed |= low;
            bits ^= low;
            left--;
         }
         c.pzoptZoomAllowed[playerIndex] = allowed;
      }
      this.pzoptZoomAllowLeft = left;
   }

   private static float pzoptChunkDist2(IsoChunk c, float px, float py) {
      float dx = c.wx * 8 + 4 - px;
      float dy = c.wy * 8 + 4 - py;
      return dx * dx + dy * dy;
   }

   /**
    * After the chunk loop: a level the plan (or the scan) allowed this frame either took its credit in renderOneLevel (both
    * bits cleared there) or never reached the gate: its chunk was skipped (lighting not done yet, not in the on-screen
    * list), the level index is not visited (the chunk's minLevel moved), or the level is clean with a texture and has no
    * dirt to enter the gate with. Such a level is not pending: its bits go, so a bit no path clears can take at most one
    * credit. The 3441a1c build had no such guard and two paths that left bits behind: those levels, nearest the camera,
    * took every credit of every plan, the flood never ended, and every chunk level streamed in from then on waited for a
    * credit that never came (textures stopped appearing past a fixed radius; the Workshop report of 2026-09-22).
    */
   private void pzoptZoomSettle(int playerIndex) {
      ArrayList<IsoChunk> pending = this.pzoptZoomPending;
      for (int i = 0; i < pending.size(); i++) {
         IsoChunk c = pending.get(i);
         long stale = c.pzoptZoomAllowed[playerIndex] & c.pzoptZoomReturned[playerIndex];
         if (stale != 0L) {
            c.pzoptZoomReturned[playerIndex] &= ~stale;
            pzopt.ZoomRetain.dropped += Long.bitCount(stale);
         }
         c.pzoptZoomAllowed[playerIndex] = 0L;
      }
   }

   /**
    * A returned level whose texture is deferred this frame: draws the given stale texture, else the other-scale one, else
    * nothing (the per-player lists are kept as for a stale draw).
    */
   private void pzoptDeferZoomDraw(IsoChunk c, int level, float zoom, FBORenderLevels renderLevels, FBORenderCell.PerPlayerData perPlayerData1, FBORenderChunk stale) {
      FBORenderChunk draw = stale;
      if (draw == null && pzopt.Config.ZOOM_PLACEHOLDER) {
         draw = this.pzoptOtherScaleTexture(renderLevels, level, zoom);
      }
      if (draw != null) {
         FBORenderChunkManager.instance.renderChunk = draw;
         FBORenderChunkManager.instance.endRenderChunkLevel(c, level, zoom, false); pzopt.PixelLight.bakeEnd(); pzopt.SpriteFilter.bakeEnd(); // pzopt: pixelLight; sprite filter, the finished texture gets its sharp level 1
         if (!renderLevels.getCachedSquares_AnimatedAttachments(level).isEmpty()) {
            perPlayerData1.addChunkWith_AnimatedAttachments(c);
         }
         if (!renderLevels.getCachedSquares_TranslucentFloor(level).isEmpty()) {
            perPlayerData1.addChunkWith_TranslucentFloor(c);
         }
         if (renderLevels.getCachedSquares_Items(level).size() + renderLevels.getCachedSquares_TranslucentNonFloor(level).size()
               + renderLevels.getCachedSquares_CutawayWindowFrames(level).size() > 0) {
            perPlayerData1.addChunkWith_TranslucentNonFloor(c);
         }
      }
   }

   /** The level's complete texture at the other scale (null when there is none): the placeholder while this scale bakes. */
   private FBORenderChunk pzoptOtherScaleTexture(FBORenderLevels renderLevels, int level, float cameraZoom) {
      if (FBORenderLevels.getTextureScale(0.5F) == FBORenderLevels.getTextureScale(1.0F)) {
         return null; // high-res textures off: one scale only
      }
      float otherZoom = FBORenderLevels.getTextureScale(cameraZoom) > 1 ? 1.0F : 0.5F;
      FBORenderChunk other = renderLevels.getFBOForLevel(level, otherZoom);
      if (other == null || other.tex == null || other.getMinLevel() != renderLevels.getMinLevel(level) || renderLevels.isDirty(level, 512L, otherZoom)) {
         return null;
      }
      pzopt.ZoomRetain.placeholders++;
      return other;
   }
   private static long pzoptRebakesTotal;
   private static long pzoptRebakesHeld;
   private final java.util.HashSet<FBORenderChunk> pzoptDeferredTextures = new java.util.HashSet<>();
   private static long pzoptDeferredTotal;
   private static long pzoptLightingRebakesHeld;
   private static long pzoptStrongRebakes; // pzopt: lighting-only re-bakes that skipped the holds (pzopt.LightDirt)
   private static long pzoptStrongHeld; // pzopt: strong levels past the frame's strong budget, held like weak drift
   // pzopt: cutaway savings (Config.CUTAWAY_FAST / CUTAWAY_RADIUS / GRID_STACK_INTERVAL)
   private final java.util.ArrayList<IsoChunk> pzoptNearChunks = new java.util.ArrayList<>();
   private IsoGridSquare pzoptGridStackSquare;
   private zombie.iso.IsoDirections pzoptGridStackDir;
   private int pzoptGridStackFrame = -1000;
   private final java.util.IdentityHashMap<FBORenderChunk, Long> pzoptLastBakeMs = new java.util.IdentityHashMap<>();
   private static long pzoptBakesTotal;

   /** pzopt: the bake / re-bake counters since boot, one string for the harness summary at route end (the periodic log line may never print in a short run). */
   public static String pzoptBakeCounters() {
      return (pzopt.EmptyLevels.ON ? pzopt.EmptyLevels.counters() + " " : "") + "bakes=" + pzoptBakesCumulative + " deferred=" + pzoptDeferredTotal + " lightingRebakesHeld=" + pzoptLightingRebakesHeld + " strongNow=" + pzoptStrongRebakes
            + " strongPastBudget=" + pzoptStrongHeld + " strongMarks=" + pzopt.LightDirt.strongMarks + " globalLightEvents=" + pzopt.LightDirt.globalEvents
            + " flushed=" + pzoptLightingFlushed + " budgetedRebakes=" + pzoptRebakesTotal + " rebakesHeld=" + pzoptRebakesHeld + " creationsDeferred=" + pzoptCreatesStarved
            + " strongBudgetCuts=" + pzoptStrongBudgetCuts + " dupSquaresDropped=" + pzoptDupSquaresDropped
            + " treeFlipsOn=" + pzoptTreeFlipsOn + " treeFlipsOff=" + pzoptTreeFlipsOff + " treeLevelInvalidations=" + pzoptTreeLevelInvalidations
            + " stencilRectLeaves=" + pzoptStencilRectLeaves + " treeNeighboursInvalidated=" + pzopt.TreeBake.neighboursInvalidated
            + " treeRebakesSkipped=" + pzoptTreeRebakesSkipped + " treeLingers=" + pzoptTreeLingers + " treeLingerRebakes=" + pzoptTreeLingerRebakes
            + " reachProbes=" + FBORenderTrees.pzoptReachProbes + " reachViolations=" + FBORenderTrees.pzoptReachViolations + " reachViolationSamples=" + FBORenderTrees.pzoptReachViolationSamples + " reachOutsideSamples=" + FBORenderTrees.pzoptReachOutsideSamples
            + " treeReachLeaves=" + pzoptTreeReachLeaves + " treeReachTicks=" + pzoptTreeReachTicks
            + " perFrameTreeBatches=" + FBORenderTrees.pzoptPerFrameBatches + " perFrameTrees=" + FBORenderTrees.pzoptPerFrameTrees + " perFrameStencilTrees=" + FBORenderTrees.pzoptPerFrameStencilTrees
            + pzopt.BakeRecord.totals(); // pzopt: bakeRecordParallel
   }
   private static long pzoptTreeFlipsOn, pzoptTreeFlipsOff, pzoptTreeLevelInvalidations, pzoptStencilRectLeaves; // pzopt: bake counters
   public static long pzoptBakesCumulative; // pzopt: never reset; the harness zoom trace reads the per-frame delta
   public static long pzoptDeferredCumulative; // pzopt: never reset; deferred (budgeted / held) levels
   private static final long[] pzoptBakeFlags = new long[16];
   private static final String[] PZOPT_FLAG_NAMES = {"blood", "corpse", "itemAdd", "itemRemove", "itemModify", "lighting", "objectAdd", "objectRemove", "objectModify", "create", "redraw", "cutaways", "trees", "obscuring", "redoCutaways", "b15"};
   // pzopt: lighting budget — chunks whose square light info is refreshed per frame; continues next frame
   private final java.util.LinkedHashMap<IsoChunk, Long> pzoptLightingPendingLevels = new java.util.LinkedHashMap<>();

   // pzopt: dev counters — what the per-frame translucent pass draws (instrument=true), logged every 1800 frames
   private static final long[] pzoptTl = new long[8];
   private static int pzoptTlFrames;
   private static final String[] PZOPT_TL_NAMES = {"window", "door", "tree", "depthFlagTranslucent", "animating", "fading/obscuring", "other", "squares"};
   private static final java.util.HashMap<String, Integer> pzoptTlSets = new java.util.HashMap<>();

   private static void pzoptCountTranslucent(IsoObject object) {
      IsoSprite sprite = object.getSprite();
      int k;
      if (object instanceof IsoWindow) k = 0;
      else if (object instanceof IsoDoor) k = 1;
      else if (object instanceof IsoTree) k = 2;
      else if (sprite != null && (sprite.depthFlags & 2) != 0) {
         k = 3;
         String n = sprite.getName();
         if (n != null) {
            int u = n.lastIndexOf('_');
            pzoptTlSets.merge(u > 0 ? n.substring(0, u) : n, 16, Integer::sum);
         }
      }
      else if (object.isAnimating()) k = 4;
      else if (sprite != null && (sprite.solid || sprite.solidTrans)) k = 5;
      else k = 6;
      pzoptTl[k] += 16; // one frame in 16 is counted
   }

   private static void pzoptTlFrame() {
      if (++pzoptTlFrames < 1800) return;
      StringBuilder sb = new StringBuilder("translucent pass per frame:");
      for (int i = 0; i < pzoptTl.length; i++) {
         sb.append(' ').append(PZOPT_TL_NAMES[i]).append('=').append(pzoptTl[i] / pzoptTlFrames);
         pzoptTl[i] = 0;
      }
      if (!pzoptTlSets.isEmpty()) {
         final int frames = pzoptTlFrames;
         sb.append(" | trees waited for texture=").append(pzoptTreesWaited).append(" arrived=").append(pzoptTreesArrived).append(" | bakes in period=").append(pzoptBakesTotal).append(" deferred so far=").append(pzoptDeferredTotal).append(" lighting rebakes held=").append(pzoptLightingRebakesHeld).append(" strong now=").append(pzoptStrongRebakes).append(" strong past budget=").append(pzoptStrongHeld).append(" creations deferred=").append(pzoptCreatesStarved).append(" strong marks=").append(pzopt.LightDirt.strongMarks).append(" global light events=").append(pzopt.LightDirt.globalEvents).append(" flushed=").append(pzoptLightingFlushed).append(" budgeted rebakes=").append(pzoptRebakesTotal).append(" held=").append(pzoptRebakesHeld)
            .append(" | zoom kept=").append(pzopt.ZoomRetain.kept).append(" returned=").append(pzopt.ZoomRetain.returned).append(" rebakes=").append(pzopt.ZoomRetain.rebakes).append(" creations=").append(pzopt.ZoomRetain.creations).append(" urgent=").append(pzopt.ZoomRetain.urgent).append(" placeholders=").append(pzopt.ZoomRetain.placeholders).append(" dropped=").append(pzopt.ZoomRetain.dropped).append(" latePrepared=").append(pzopt.ZoomRetain.latePrepared).append(" lateFlagFixes=").append(pzopt.ZoomRetain.lateFlagFixes).append(" flags:"); // pzopt: zoomRetain counters
      for (int b = 0; b < 16; b++) {
         if (pzoptBakeFlags[b] > 0) sb.append(' ').append(PZOPT_FLAG_NAMES[b]).append('=').append(pzoptBakeFlags[b]);
         pzoptBakeFlags[b] = 0;
      }
      pzoptBakesTotal = 0;
      sb.append(" | cutaway visits=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptCutawayVisits) // pzopt: 400 fps pass counters
         .append(" chunks invalidated=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptCutawayChunksInvalidated)
         .append(" squares changed=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptCutawayChangedSquares)
         .append(" walls visited=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptWallsVisited)
         .append(" skipped=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptWallsSkipped)
         .append(" roof flips held=").append(zombie.iso.fboRenderChunk.FBORenderCutaways.pzoptRoofFlipsHeld) // pzopt: roofHideDebounceFrames
         .append(" | occlusion rebuilds skipped=").append(pzoptOcclusionRebuildsSkipped)
         .append(" light info skipped=").append(pzoptLightInfoSkipped).append(" levels gated=").append(pzoptLightInfoLevelsGated);
      sb.append(pzopt.GpuSections.summary()); // pzopt: GPU sections (Config.GPU_SECTIONS)
      if (pzopt.SeamSpread.ON) sb.append(pzopt.SeamSpread.summary()); // pzopt: seamSpread counters
      if (pzopt.BakeScheduler.ON) sb.append(pzopt.BakeScheduler.get(0).summary()); // pzopt: bakeScheduler counters
      if (pzopt.FarLod.ON) sb.append(" | ").append(pzopt.FarLod.stats()); // pzopt: farLod counters
      if (pzopt.Lod.ON) sb.append(" | ").append(pzopt.Lod.stats()); // pzopt: lodImpostors counters
      if (pzopt.GlNames.ON) sb.append(pzopt.GlNames.summary()); // pzopt: glNoSync counters
      if (zombie.iso.LightingJNI.pzoptNewDeferred > 0) { sb.append(" | new-chunk lighting passes deferred: ").append(zombie.iso.LightingJNI.pzoptNewDeferred); zombie.iso.LightingJNI.pzoptNewDeferred = 0; } // pzopt: lightingNewChunkBudget
      if (pzoptParallelCountFrames > 0) { sb.append(" | occlusion counts on workers: ").append(pzoptParallelCounts).append(" levels in ").append(pzoptParallelCountFrames).append(" frames, dev checks ").append(pzoptCountChecks).append(" mismatches ").append(pzoptCountMismatches); pzoptParallelCounts = pzoptParallelCountFrames = 0; } // pzopt: occlusionCountParallel
      if (pzopt.PuddleCache.enabled()) { sb.append(" | ").append(pzopt.PuddleCache.stats()); } // pzopt
      if (pzopt.RainSplashes.enabled()) { sb.append(" | ").append(pzopt.RainSplashes.stats()); } // pzopt
      if (pzopt.RainTiles.enabled()) { sb.append(" | ").append(pzopt.RainTiles.stats()); } // pzopt
      if (pzopt.FogPass.enabled()) { sb.append(" | ").append(pzopt.FogPass.stats()); } // pzopt: one-pass fog
      if (pzopt.AmbientOcclusion.enabled()) { sb.append(" | ").append(pzopt.AmbientOcclusion.stats()); } // pzopt: ambient occlusion
      if (pzopt.ChunkAo.enabled()) { sb.append(" | ").append(pzopt.ChunkAo.stats()); } // pzopt: ambient occlusion baked into the chunk textures
      if (pzopt.Config.TREES_IN_CHUNK_TEXTURE && pzopt.Config.TREE_BAKE_PASS) { sb.append(" | ").append(pzopt.TreeBake.stats()); } // pzopt: issue #5
      if (pzopt.Config.TREE_BAKE_MAX_CHUNKS_PER_SEC > 0) { sb.append(" | trees per-frame frames: ").append(pzoptTreesPerFrameFrames).append(" chunks/s now ").append(String.format(java.util.Locale.ROOT, "%.0f", pzopt.ChunkRate.perSecond())); } // pzopt: treeBakeMaxChunksPerSec
      sb.append(" | ").append(pzopt.AnimBatch.describe()); // pzopt: the zombies' bone-math batch
      sb.append(" | ").append(pzopt.ActionEval.describe()); // pzopt: the zombies' transition-evaluation batch
      sb.append(" | ").append(pzopt.AnimParallel.describe()); // pzopt: animatorParallel
      sb.append(" | ").append(pzopt.ZombieLate.describe()); // pzopt: zombieLateApply / zombieDrawLate (f8-zomb3)
      sb.append(" | ").append(pzopt.TileRecord.describe()); // pzopt: tileRecordParallel
      sb.append(pzopt.BakeRecord.describe()); // pzopt: bakeRecordParallel
      sb.append(" | ").append(pzopt.CharDraw.describe()); // pzopt: charDrawPrep, the characters draw pre-pass
      if (pzopt.CamCull.ON) sb.append(" | ").append(pzopt.CamCull.describe()); // pzopt: zombieCameraCull counters
      sb.append(pzopt.CharRecord.describe()); // pzopt: devCharDrawTiming / charRecordParallel
      sb.append(" | ").append(pzopt.LightingBatch.describe()); // pzopt: the lighting reads on the workers
      sb.append(" | ").append(pzopt.SeparateMask.describe()); // pzopt: separateFast, the cached grid answers
      sb.append(" | top tilesets:");
         pzoptTlSets.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8)
               .forEach(e -> sb.append(' ').append(e.getKey()).append('=').append(e.getValue() / frames));
         pzoptTlSets.clear();
      }
      pzoptTlFrames = 0;
      pzopt.Log.info(sb.toString());
   }

   public void renderTranslucent(IsoObject object) {
      if (pzopt.DrawRecorder.recording && pzopt.TileRecord.deferObject(object)) { // pzopt: tileRecordParallel, an object the recording thread may not draw: the game thread draws it at splice time
         return; // pzopt
      } // pzopt
      if (pzopt.RealTrees.isBush(object) && this.pzoptBush(object)) return; // pzopt: realBushes, its model instead of its pictures
      if (pzopt.LightTrace.CHECK && pzopt.LightTrace.on) pzopt.LightTrace.object(object); // pzopt: devDrawListCheck, the square of each stock re-run draw (devDrawListTrace: the light this draw reads)
      if (pzopt.Config.INSTRUMENT && (pzoptTlFrames & 15) == 0 && !pzopt.DrawRecorder.recording) pzoptCountTranslucent(object); // pzopt: dev counter, one frame in 16 (it was 1.7 % of a harness run's game thread); not while units record (its tileset map is not thread-safe)
      boolean pzoptMirror = !pzopt.DrawRecorder.onRecordingThread() && pzopt.Mirrors.beginCapture(object); // pzopt: mirrors, a window / mirror tile: its quad is captured as it draws (on the game thread: a recorder defers those objects)
      boolean pzoptPane = !pzopt.DrawRecorder.onRecordingThread() && pzopt.LiquidGlass.begin(object); // pzopt: liquidGlass, a window or a glass door: where its glass is on the screen
      boolean pzoptDepth = pzopt.Props.writesDepth(object.getSprite()); // pzopt: an opaque reflective prop drawn per frame writes its depth as its baked self did
      if (pzoptDepth) IndieGL.glDepthMask(true); // pzopt
      boolean pzoptX = pzopt.ExtractCheck.ON && pzopt.ExtractCheck.objBegin(object); // pzopt: devExtractCheck, this object's entries
      try { // pzopt
         this.pzoptRenderTranslucent(object); // pzopt
      } finally { // pzopt
         if (pzoptX) pzopt.ExtractCheck.objEnd(); // pzopt
         if (pzoptMirror) pzopt.Mirrors.endCapture(); // pzopt
         if (pzoptPane) pzopt.LiquidGlass.end(); // pzopt
         if (pzoptDepth) IndieGL.glDepthMask(false); // pzopt
         if (pzopt.DrawRecorder.recording) pzopt.TileRecord.endObject(); // pzopt: tileRecordMirrors / tileRecordDecals
      } // pzopt
   } // pzopt

   private boolean pzoptBush(IsoObject object) { // pzopt: realBushes, as pzoptRenderTranslucent + IsoObject.render do it for a plain object
      if (pzopt.RealTrees.holding() && pzopt.RealTrees.onlyModel(object)) return true; // pzopt: plantHold, the last walk's model is drawn again
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      if (pzoptHighlightRendering()) return true; // pzopt: (its highlight is on the model already)
      ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
      renderInfo.targetAlpha = this.calculateObjectTargetAlpha_NotDoorOrWall(object); // pzopt
      object.setTargetAlpha(playerIndex, renderInfo.targetAlpha); // pzopt
      ColorInfo lightInfo = this.sanitizeLightInfo(playerIndex, object.square); // pzopt
      if (!pzopt.RealTrees.bush(object, lightInfo, object.getAlpha(playerIndex), object.isHighlighted(playerIndex) ? object.getHighlightColor(playerIndex) : null)) return false; // pzopt
      object.pzoptPlantRendered(playerIndex, lightInfo); // pzopt
      return true; // pzopt
   } // pzopt

   private static int pzoptBr44Now(IsoSprite s) { // pzopt: B44, the sprite tests of pzoptRenderTranslucent in its order
      IsoObjectType t = s.getTileType(); // pzopt
      int k = 0; // pzopt
      if (s.getProperties().has(IsoFlagType.transparentFloor)) k |= 1; // pzopt
      if (t == IsoObjectType.doorFrW || t == IsoObjectType.doorFrN) k |= 2; // pzopt
      if (s.cutN || s.cutW) k |= 4; // pzopt
      if (t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || s.cutW || t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || s.cutN) k |= 8; // pzopt
      return k; // pzopt
   } // pzopt

   private static int pzoptBr44Kind(IsoSprite s) { // pzopt: B44, the kind kept on the sprite for the current version
      int e = IsoSprite.pzoptBr44Ver.get(); // pzopt
      int p = s.getProperties().pzoptBr44Mod; // pzopt
      int t = s.pzoptBr44TypeMod; // pzopt
      pzopt.BrKind m = s.pzoptBr44Memo; // pzopt
      if (m != null && m.epoch == e && m.props == p && m.type == t) { // pzopt
         return m.kind; // pzopt
      } // pzopt
      int k = pzoptBr44Now(s); // pzopt
      s.pzoptBr44Memo = new pzopt.BrKind(e, p, t, k); // pzopt
      return k; // pzopt
   } // pzopt

   private void pzoptBr44_pzoptRenderTranslucent(IsoObject object) { // pzopt: B44, the sprite tests from kind bits kept on the sprite
      if (pzopt.VisCensus.SCAN) { pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ, 1L); if (object.getAlpha(IsoCamera.frameState.playerIndex) <= 0.0F && object.getTargetAlpha(IsoCamera.frameState.playerIndex) <= 0.0F) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_ALPHA0, 1L); if (object instanceof IsoTree) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_TREE, 1L); } // pzopt: devVisCensus
      IndieGL.glDefaultBlendFunc(); // pzopt
      IsoSprite sprite = object.getSprite(); // pzopt
      int pzoptBr44K = sprite == null ? 0 : pzoptBr44Kind(sprite); // pzopt: B44
      if ((pzoptBr44K & 1) != 0) { // pzopt: B44
         this.renderFloor(object); // pzopt
      } else if (object instanceof IsoDoor || object instanceof IsoThumpable isoThumpable && isoThumpable.isDoor()) { // pzopt
         object.sx = 0.0F; // pzopt
         this.renderMinusFloor_DoorOrWall(object); // pzopt
      } else if ((pzoptBr44K & 2) != 0) { // pzopt: B44
         this.renderMinusFloor_DoorOrWall(object); // pzopt
      } else if (sprite != null && sprite.solidfloor && object.square.getWater() != null && object.square.getWater().isbShore()) { // pzopt
         this.renderFloor(object); // pzopt
      } else { // pzopt
         if ((pzoptBr44K & 4) == 0) { // pzopt: B44
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_NotDoorOrWall(object); // pzopt
         } else { // pzopt
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_DoorOrWall(object); // pzopt
         } // pzopt

         if ((pzoptBr44K & 8) != 0) { // pzopt: B44 (sprite != null: kind 0 without one)
            if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.doorsAndWalls.getValue()) { // pzopt
               this.renderMinusFloor_DoorOrWall(object); // pzopt
            } // pzopt
         } else if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.objects.getValue()) { // pzopt
            this.renderMinusFloor_NotDoorOrWall(object); // pzopt
         } // pzopt

         if (!(object instanceof IsoBarbecue) || !FBORenderCell.pzoptHighlightRendering()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
            if (object.hasAnimatedAttachments()) { // pzopt
               this.renderAnimatedAttachments(object); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr44c_pzoptRenderTranslucent(IsoObject object) { // pzopt: B44, the sprite tests from kind bits kept on the sprite
      if (pzopt.VisCensus.SCAN) { pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ, 1L); if (object.getAlpha(IsoCamera.frameState.playerIndex) <= 0.0F && object.getTargetAlpha(IsoCamera.frameState.playerIndex) <= 0.0F) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_ALPHA0, 1L); if (object instanceof IsoTree) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_TREE, 1L); } // pzopt: devVisCensus
      IndieGL.glDefaultBlendFunc(); // pzopt
      IsoSprite sprite = object.getSprite(); // pzopt
      int pzoptBr44K = sprite == null ? 0 : pzoptBr44Kind(sprite); // pzopt: B44
      if (sprite != null) pzopt.Br.check(44, pzoptBr44Now(sprite), pzoptBr44K); // pzopt: B44, check form
      if ((pzoptBr44K & 1) != 0) { // pzopt: B44
         this.renderFloor(object); // pzopt
      } else if (object instanceof IsoDoor || object instanceof IsoThumpable isoThumpable && isoThumpable.isDoor()) { // pzopt
         object.sx = 0.0F; // pzopt
         this.renderMinusFloor_DoorOrWall(object); // pzopt
      } else if ((pzoptBr44K & 2) != 0) { // pzopt: B44
         this.renderMinusFloor_DoorOrWall(object); // pzopt
      } else if (sprite != null && sprite.solidfloor && object.square.getWater() != null && object.square.getWater().isbShore()) { // pzopt
         this.renderFloor(object); // pzopt
      } else { // pzopt
         if ((pzoptBr44K & 4) == 0) { // pzopt: B44
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_NotDoorOrWall(object); // pzopt
         } else { // pzopt
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_DoorOrWall(object); // pzopt
         } // pzopt

         if ((pzoptBr44K & 8) != 0) { // pzopt: B44 (sprite != null: kind 0 without one)
            if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.doorsAndWalls.getValue()) { // pzopt
               this.renderMinusFloor_DoorOrWall(object); // pzopt
            } // pzopt
         } else if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.objects.getValue()) { // pzopt
            this.renderMinusFloor_NotDoorOrWall(object); // pzopt
         } // pzopt

         if (!(object instanceof IsoBarbecue) || !FBORenderCell.pzoptHighlightRendering()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
            if (object.hasAnimatedAttachments()) { // pzopt
               this.renderAnimatedAttachments(object); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void pzoptRenderTranslucent(IsoObject object) { // pzopt: stock renderTranslucent's body
      if (pzopt.VisCensus.SCAN) { pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ, 1L); if (object.getAlpha(IsoCamera.frameState.playerIndex) <= 0.0F && object.getTargetAlpha(IsoCamera.frameState.playerIndex) <= 0.0F) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_ALPHA0, 1L); if (object instanceof IsoTree) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_OBJ_TREE, 1L); } // pzopt: devVisCensus
      IndieGL.glDefaultBlendFunc();
      IsoSprite sprite = object.getSprite();
      if (sprite != null && sprite.getProperties().has(IsoFlagType.transparentFloor)) {
         this.renderFloor(object);
      } else if (object instanceof IsoDoor || object instanceof IsoThumpable isoThumpable && isoThumpable.isDoor()) {
         object.sx = 0.0F;
         this.renderMinusFloor_DoorOrWall(object);
      } else if (object.getType() == IsoObjectType.doorFrW || object.getType() == IsoObjectType.doorFrN) {
         this.renderMinusFloor_DoorOrWall(object);
      } else if (sprite != null && sprite.solidfloor && object.square.getWater() != null && object.square.getWater().isbShore()) {
         this.renderFloor(object);
      } else {
         if (sprite == null || !sprite.cutN && !sprite.cutW) {
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_NotDoorOrWall(object);
         } else {
            object.getRenderInfo(IsoCamera.frameState.playerIndex).targetAlpha = this.calculateObjectTargetAlpha_DoorOrWall(object);
         }

         IsoObjectType t = IsoObjectType.MAX;
         if (object.sprite != null) {
            t = object.sprite.getTileType();
         }

         boolean isWestDoorOrWall = t == IsoObjectType.doorFrW || t == IsoObjectType.doorW || object.sprite != null && object.sprite.cutW;
         boolean isNorthDoorOrWall = t == IsoObjectType.doorFrN || t == IsoObjectType.doorN || object.sprite != null && object.sprite.cutN;
         if (object.sprite != null && (isWestDoorOrWall || isNorthDoorOrWall)) {
            if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.doorsAndWalls.getValue()) {
               this.renderMinusFloor_DoorOrWall(object);
            }
         } else if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.objects.getValue()) {
            this.renderMinusFloor_NotDoorOrWall(object);
         }

         if (!(object instanceof IsoBarbecue) || !FBORenderCell.pzoptHighlightRendering()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
            if (object.hasAnimatedAttachments()) {
               this.renderAnimatedAttachments(object);
            }
         }
      }
   }

   private void pzoptBr40_renderCutawayOutline(IsoGridSquare square, boolean bAttachedSE) { // pzopt: B40, no outline object in this square this frame
      if (square.pzoptBr40Stamp == pzoptBr40Stamp(IsoCamera.frameState.playerIndex) && (square.pzoptBr40Mask & 2) == 0) { // pzopt: B40
         return; // pzopt: B40
      } // pzopt: B40
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      List<IsoObject> objects = square.getObjects(); // pzopt
      int size = objects.size(); // pzopt

      for (int i = 0; i < size; i++) { // pzopt
         IsoObject object = objects.get(bAttachedSE ? size - 1 - i : i); // pzopt
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
         if (renderInfo.cutawayOutline) { // pzopt
            this.renderTranslucent(object); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr40c_renderCutawayOutline(IsoGridSquare square, boolean bAttachedSE) { // pzopt: B40, no outline object in this square this frame
      if (square.pzoptBr40Stamp == pzoptBr40Stamp(IsoCamera.frameState.playerIndex) && (square.pzoptBr40Mask & 2) == 0) { // pzopt: B40
         pzopt.Br.check(40, 0, pzoptBr40Now(square) & 2); // pzopt: B40, check form
         return; // pzopt: B40
      } // pzopt: B40
      int playerIndex = IsoCamera.frameState.playerIndex; // pzopt
      List<IsoObject> objects = square.getObjects(); // pzopt
      int size = objects.size(); // pzopt

      for (int i = 0; i < size; i++) { // pzopt
         IsoObject object = objects.get(bAttachedSE ? size - 1 - i : i); // pzopt
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex); // pzopt
         if (renderInfo.cutawayOutline) { // pzopt
            this.renderTranslucent(object); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void renderCutawayOutline(IsoGridSquare square, boolean bAttachedSE) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(bAttachedSE ? size - 1 - i : i);
         ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
         if (renderInfo.cutawayOutline) {
            this.renderTranslucent(object);
         }
      }
   }

   private void renderAnimatedAttachments(int playerIndex) {
      this.renderTranslucentOnly = true;
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.chunksWithAnimatedAttachments.size(); i++) {
         IsoChunk chunk = perPlayerData1.chunksWithAnimatedAttachments.get(i);
         this.renderOneChunk_AnimatedAttachments(playerIndex, chunk);
      }
   }

   private void renderOneChunk_AnimatedAttachments(int playerIndex, IsoChunk chunk) {
      IndieGL.enableDepthTest();
      IndieGL.glDepthFunc(515);
      IndieGL.glDepthMask(false);

      for (int zza = chunk.minLevel; zza <= chunk.maxLevel; zza++) {
         this.renderOneLevel_AnimatedAttachments(playerIndex, chunk, zza);
      }

      IndieGL.glDepthMask(false);
      IndieGL.glDepthFunc(519);
   }

   private void renderOneLevel_AnimatedAttachments(int playerIndex, IsoChunk chunk, int level) {
      FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
      if (renderLevels.isOnScreen(level)) {
         ChunkLevelData levelData = chunk.getCutawayDataForLevel(level);
         List<IsoGridSquare> squares = renderLevels.getCachedSquares_AnimatedAttachments(level);

         if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_ATTACH_LISTED, squares.size()); // pzopt: devVisCensus
         for (int i = 0; i < squares.size(); i++) {
            IsoGridSquare square = squares.get(i);
            if (square.z == level && levelData.shouldRenderSquare(playerIndex, square) && square.IsOnScreen()) {
               if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_ATTACH_PASSED, 1L); // pzopt: devVisCensus
               this.renderAnimatedAttachments(square);
            } else if (pzopt.Config.DEV_MIRRORS_LOG && square.z == level) { // pzopt: mirrors, dev: why a wall mirror was not captured
               for (int k = 0; k < square.getObjects().size(); k++) pzopt.Mirrors.devAttached(square.getObjects().get(k), "square skipped (level " + (square.z == level) + ", shouldRender " + levelData.shouldRenderSquare(playerIndex, square) + ", onScreen " + square.IsOnScreen() + ")"); // pzopt
            } // pzopt
         }
      }
   }

   private void renderAnimatedAttachments(IsoGridSquare square) {
      this.renderAnimatedAttachments = true;
      int playerIndex = IsoCamera.frameState.playerIndex;
      List<IsoObject> objects = square.getObjects();
      int size = objects.size();

      for (int i = 0; i < size; i++) {
         IsoObject object = objects.get(i);
         ObjectRenderLayer renderLayer = object.getRenderInfo(playerIndex).layer;
         if (renderLayer != ObjectRenderLayer.None
            && renderLayer != ObjectRenderLayer.Translucent
            && renderLayer != ObjectRenderLayer.TranslucentSE
            && object.hasAnimatedAttachments()) {
            this.renderAnimatedAttachments(object);
         }
         if (renderLayer != ObjectRenderLayer.None) { // pzopt: mirrors
            this.pzoptCaptureAttachedMirror(object); // pzopt
            pzopt.RealTrees.vines(object, playerIndex, object.square == null ? null : object.square.getLightInfo(playerIndex), object.getAlpha(playerIndex)); // pzopt: realVines
         } else if (pzopt.Config.DEV_MIRRORS_LOG) { // pzopt: mirrors, dev
            pzopt.Mirrors.devAttached(object, "render layer None"); // pzopt
         } // pzopt
      }

      this.renderAnimatedAttachments = false;
   }

   private final ColorInfo pzoptMirrorCol = new ColorInfo(); // pzopt

   /**
    * pzopt: mirrors. A wall mirror the map placed is an overlay of its wall (WallOverlay tiles, CellLoader) and bakes with
    * it, so it never reached Mirrors' per-frame capture. Here it is drawn once more per frame, transparent (alpha 0.001:
    * Texture.render skips exactly 0, the byte colour is 0, so no pixel changes), with the bake's own call, and Mirrors
    * takes its quad; the reflection is composited over the baked mirror. Not while its wall side is cut away.
    */
   private void pzoptCaptureAttachedMirror(IsoObject wall) {
      IsoSpriteInstance s = pzopt.Mirrors.attachedMirror(wall);
      if (s == null || wall.square == null) {
         return;
      }
      int playerIndex = IsoCamera.frameState.playerIndex;
      boolean north = s.getParentSprite().getProperties().has(IsoFlagType.attachedN);
      // the cut the wall is drawn with: its baked chunk texture follows the live flag frames later (the bake scheduler), so
      // the live flag turned the reflection off while the wall still showed, and on over the gap before the wall was back:
      // at a corner the flag flips every few tenths of a second as the player walks (flip save, upstairs bathroom mirror)
      int cut = pzopt.Mirrors.drawnCut(wall, wall.square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis));
      if ((cut & (north ? 1 : 2)) != 0) {
         pzopt.Mirrors.devAttached(wall, "cut away (drawn " + cut + ", live " + wall.square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) + ", north " + north + ")");
         return;
      }
      if (!pzopt.Mirrors.beginCaptureAttached(wall, s)) {
         pzopt.Mirrors.devAttached(wall, "beginCaptureAttached false");
         return;
      }
      pzopt.Mirrors.devAttached(wall, "captured (drawn " + cut + ", live " + wall.square.getPlayerCutawayFlag(playerIndex, this.currentTimeMillis) + ", north " + north + ")");
      try {
         this.pzoptMirrorCol.set(1.0F, 1.0F, 1.0F, 0.001F);
         // no render prep: it sets the alpha to the overlay's own (1), so the "transparent" draw painted the mirror glass
         // fully lit every frame; a reflection hid it, an undiscovered (blacked-out) room showed a bright pane (2026-10-10)
         s.getParentSprite().render(s, wall, wall.getX(), wall.getY(), wall.getZ(), IsoDirections.N, wall.offsetX,
            wall.offsetY + wall.getRenderYOffset() * Core.tileScale, this.pzoptMirrorCol, false, null);
      } finally {
         pzopt.Mirrors.endCapture();
      }
   }

   public void renderAnimatedAttachments(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      ColorInfo lightInfo = object.square.getLightInfo(playerIndex);
      FBORenderCell.PzoptCellScratch pzoptCs = this.pzoptCellScratch(); // pzopt: tileRecordParallel, IsoObject.renderAnimatedAttachments changes the colour it is given for a moment: a recording thread hands it a copy, not the square's own light
      if (pzoptCs != null && lightInfo != null) { // pzopt
         lightInfo = pzoptCs.light.set(lightInfo); // pzopt
      } // pzopt
      if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         this.defColorInfo.set(1.0F, 1.0F, 1.0F, lightInfo.a);
         lightInfo = this.defColorInfo;
      }

      IndieGL.glDefaultBlendFunc();
      object.renderAnimatedAttachments(object.getX(), object.getY(), object.getZ(), lightInfo);
   }

   private void renderFlies(int playerIndex) {
      this.renderTranslucentOnly = true;
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.chunksWithFlies.size(); i++) {
         IsoChunk chunk = perPlayerData1.chunksWithFlies.get(i);
         this.renderOneChunk_Flies(playerIndex, chunk);
      }
   }

   private void renderOneChunk_Flies(int playerIndex, IsoChunk chunk) {
      IndieGL.enableDepthTest();
      IndieGL.glDepthFunc(515);
      IndieGL.glDepthMask(false);
      IndieGL.enableBlend();
      IndieGL.glBlendFunc(770, 771);

      for (int zza = chunk.minLevel; zza <= chunk.maxLevel; zza++) {
         this.renderOneLevel_Flies(playerIndex, chunk, zza);
      }

      IndieGL.glDepthMask(false);
      IndieGL.glDepthFunc(519);
   }

   private void renderOneLevel_Flies(int playerIndex, IsoChunk chunk, int level) {
      FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
      if (renderLevels.isOnScreen(level)) {
         ChunkLevelData levelData = chunk.getCutawayDataForLevel(level);
         List<IsoGridSquare> squares = renderLevels.getCachedSquares_Flies(level);

         if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_FLIES_LISTED, squares.size()); // pzopt: devVisCensus
         for (int i = 0; i < squares.size(); i++) {
            IsoGridSquare square = squares.get(i);
            if (square.z == level && levelData.shouldRenderSquare(playerIndex, square) && square.IsOnScreen() && square.hasFlies()) {
               if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_FLIES_PASSED, 1L); // pzopt: devVisCensus
               CorpseFlies.render(square.x, square.y, square.z);
            }
         }
      }
   }

   private void updateChunkLighting(int playerIndex) {
      if (!DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         if (DebugOptions.instance.fboRenderChunk.updateSquareLightInfo.getValue()) {
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
            int pzoptLightBudget = pzopt.Overrides.enabled() ? pzopt.Config.LIGHTING_BUDGET : 0;
            if (pzoptLightBudget > 0) {
               this.pzoptUpdateChunkLightingBudgeted(playerIndex, perPlayerData1, pzoptLightBudget);
               return;
            }
            if (perPlayerData1.lightingUpdateCounter != LightingJNI.getUpdateCounter(playerIndex)) {
               perPlayerData1.lightingUpdateCounter = LightingJNI.getUpdateCounter(playerIndex);
               int chunkLevelCount = 0;
               this.sortedChunks.clear();
               PZArrayUtil.addAll(this.sortedChunks, perPlayerData1.onScreenChunks);
               this.sortedChunks.sort(Comparator.comparingInt(a -> a.lightingUpdateCounter));

               for (int i = 0; i < this.sortedChunks.size(); i++) {
                  IsoChunk chunk = this.sortedChunks.get(i);
                  boolean updated = false;

                  for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
                     if (this.updateChunkLevelLighting(playerIndex, chunk, z)) {
                        updated = true;
                        chunk.lightingUpdateCounter = perPlayerData1.lightingUpdateCounter;
                     }
                  }

                  if (DebugOptions.instance.lightingSplitUpdate.getValue() && updated) {
                     if (++chunkLevelCount >= 5) {
                        return;
                     }
                  }
               }
            }
         }
      }
   }

   /**
    * pzopt: lighting budget. Stock refreshes the light info of every on-screen chunk level the JNI marks dirty in the
    * frame the lighting counter changes (12 % of slow-frame samples at max zoom). Here at most {@code budget} chunks
    * refresh per frame. The dirty bits are still read for every chunk in the frame the counter changes (the JNI
    * rewrites them on its next pass, so an unread bit is lost and the chunk stays unlit: black tiles and tree
    * silhouettes behind the car at 120 km/h); chunks past the budget are queued and refreshed on the following
    * frames, oldest first, before any newly dirty chunk.
    */
   private void pzoptUpdateChunkLightingBudgeted(int playerIndex, FBORenderCell.PerPlayerData perPlayerData1, int budget) {
      java.util.LinkedHashMap<IsoChunk, Long> pending = this.pzoptLightingPendingLevels;
      if (perPlayerData1.lightingUpdateCounter != LightingJNI.getUpdateCounter(playerIndex)) {
         perPlayerData1.lightingUpdateCounter = LightingJNI.getUpdateCounter(playerIndex);
         this.sortedChunks.clear();
         PZArrayUtil.addAll(this.sortedChunks, perPlayerData1.onScreenChunks);
         this.sortedChunks.sort(Comparator.comparingInt((IsoChunk a) -> a.lightingUpdateCounter)); // pzopt: decompiler fix

         for (int i = 0; i < this.sortedChunks.size(); i++) {
            IsoChunk chunk = (IsoChunk)this.sortedChunks.get(i);
            long mask = 0L;

            for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
               if (this.pzoptIsChunkLevelLightingDirty(playerIndex, chunk, z)) {
                  mask |= 1L << (z + 32);
               }
            }

            if (mask != 0L) {
               chunk.lightingUpdateCounter = perPlayerData1.lightingUpdateCounter;
               Long prev = pending.get(chunk);
               pending.put(chunk, prev == null ? mask : prev | mask);
            }
         }
      }

      if (pending.isEmpty()) {
         return;
      }

      int done = 0;
      java.util.Iterator<java.util.Map.Entry<IsoChunk, Long>> it = pending.entrySet().iterator();
      while (it.hasNext()) {
         java.util.Map.Entry<IsoChunk, Long> e = it.next();
         IsoChunk chunk = e.getKey();
         long mask = e.getValue();
         boolean refreshed = false;
         if (perPlayerData1.onScreenChunks.contains(chunk)) {
            for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
               if ((mask & (1L << (z + 32))) != 0L) {
                  refreshed |= this.pzoptCacheChunkLevelLightInfo(playerIndex, chunk, z);
               }
            }
         }
         it.remove(); // off-screen or unloaded: dropped, the JNI marks it dirty again when it is lit in view
         if (refreshed && ++done >= budget) {
            return;
         }
      }
   }

   private static long pzoptLightingFlushed; // pzopt: chunks refreshed by the pre-pass flush

   /**
    * pzopt: called by LightingJNI.update just before a lighting pass lands. The per-square dirty bits the pending
    * chunks of the budget still have to read are rewritten by that pass, so the queue is drained here, in the same
    * frame: the budget spreads the work over the frames between two passes and the remainder lands now instead of
    * being lost (the engine answers a non-dirty square with the previous pass, so a late read is no cure either).
    */
   public static void pzoptFlushPendingLighting(int playerIndex) {
      FBORenderCell cell = instance;
      if (cell == null || playerIndex < 0 || playerIndex >= cell.perPlayerData.length || !pzopt.Config.LIGHTING_FLUSH) {
         return;
      }
      java.util.LinkedHashMap<IsoChunk, Long> pending = cell.pzoptLightingPendingLevels;
      if (pending.isEmpty()) {
         return;
      }
      FBORenderCell.PerPlayerData perPlayerData1 = cell.perPlayerData[playerIndex];
      int savedPlayer = IsoCamera.frameState.playerIndex;
      IsoCamera.frameState.playerIndex = playerIndex; // cacheLightInfo reads the player from the frame state
      try {
         if (pzopt.LightingBatch.ENABLED && pzopt.Overrides.enabled()) {
            cell.pzoptFlushPendingLightingParallel(playerIndex, pending, perPlayerData1); // pzopt: lightingReadParallel
            return;
         }
         for (java.util.Map.Entry<IsoChunk, Long> e : pending.entrySet()) {
            IsoChunk chunk = e.getKey();
            long mask = e.getValue();
            if (perPlayerData1.onScreenChunks.contains(chunk)) {
               for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
                  if ((mask & (1L << (z + 32))) != 0L) {
                     cell.pzoptCacheChunkLevelLightInfo(playerIndex, chunk, z);
                  }
               }
               pzoptLightingFlushed++;
            }
         }
      } finally {
         IsoCamera.frameState.playerIndex = savedPlayer;
         pending.clear();
      }
   }

   private IsoChunk[] pzoptLightTaskChunks = new IsoChunk[256];
   private int[] pzoptLightTaskLevels = new int[256];

   /**
    * pzopt: lightingReadParallel (pzopt.LightingBatch). The same drain as the loop above, but the chunk levels are
    * collected first, the structures a level's read creates lazily are created here on the game thread (the per-player
    * render levels, the cutaway level data, the once-per-frame stamp row), then every level reads its squares on the
    * frame workers and this thread, and the room / meta hooks the reads deferred run afterwards in level order. With
    * devLightingReadCheck one square in sixteen is asked again here and compared with what the worker stored.
    */
   private void pzoptFlushPendingLightingParallel(int playerIndex, java.util.LinkedHashMap<IsoChunk, Long> pending, FBORenderCell.PerPlayerData perPlayerData1) {
      int n = 0;
      for (java.util.Map.Entry<IsoChunk, Long> e : pending.entrySet()) {
         IsoChunk chunk = e.getKey();
         long mask = e.getValue();
         if (!perPlayerData1.onScreenChunks.contains(chunk)) {
            continue;
         }
         boolean any = false;
         for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
            if ((mask & (1L << (z + 32))) != 0L) {
               if (n == this.pzoptLightTaskChunks.length) {
                  this.pzoptLightTaskChunks = Arrays.copyOf(this.pzoptLightTaskChunks, n * 2);
                  this.pzoptLightTaskLevels = Arrays.copyOf(this.pzoptLightTaskLevels, n * 2);
               }
               this.pzoptLightTaskChunks[n] = chunk;
               this.pzoptLightTaskLevels[n] = z;
               n++;
               any = true;
               chunk.getRenderLevels(playerIndex);
               chunk.getCutawayDataForLevel(z);
               pzoptTouchLightInfoRow(chunk, playerIndex, z);
            }
         }
         if (any) {
            pzoptLightingFlushed++;
         }
      }
      if (n == 0) {
         return;
      }
      final IsoChunk[] chunks = this.pzoptLightTaskChunks;
      final int[] levels = this.pzoptLightTaskLevels;
      final int player = playerIndex;
      final int count = n;
      if (n < 2) {
         this.pzoptCacheChunkLevelLightInfo(player, chunks[0], levels[0]);
      } else {
         final pzopt.LightingBatch.Effects[] effects = new pzopt.LightingBatch.Effects[n];
         for (int i = 0; i < n; i++) {
            effects[i] = pzopt.LightingBatch.effectsFor(i, count, player);
         }
         Throwable t = pzopt.FrameBatch.run(n, i -> {
            IsoChunk chunk = chunks[i];
            int z = levels[i];
            pzopt.LightingBatch.withEffects(effects[i], () -> this.pzoptCacheChunkLevelLightInfo(player, chunk, z));
         });
         pzopt.LightingBatch.applyAll(n);
         if (t != null) {
            pzopt.Log.warn("lightingReadParallel: a lighting read failed on a worker: " + t);
         }
         if (pzopt.Config.DEV_LIGHTING_READ_CHECK) {
            for (int i = 0; i < n; i++) {
               IsoChunk chunk = chunks[i];
               IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(levels[i])];
               for (int k = (i & 15); k < squares.length; k += 16) {
                  IsoGridSquare square = squares[k];
                  if (square != null && square.lighting[player] instanceof LightingJNI.JNILighting) {
                     pzopt.LightingBatch.checks++;
                     if (!((LightingJNI.JNILighting)square.lighting[player]).pzoptRecheck()) {
                        pzopt.LightingBatch.mismatches++;
                     }
                  }
               }
            }
         }
      }
      Arrays.fill(chunks, 0, n, null);
   }

   /** pzopt: lightingReadParallel, the once-per-frame stamp row of (player, level) created on the game thread before the batch. */
   private static void pzoptTouchLightInfoRow(IsoChunk chunk, int playerIndex, int level) {
      if (!pzopt.Config.LIGHT_INFO_ONCE_PER_FRAME || level < -32 || level >= 32) {
         return;
      }
      int[][] stamps = chunk.pzoptLightInfoFrame;
      if (stamps == null) {
         stamps = new int[256][];
         chunk.pzoptLightInfoFrame = stamps;
      }
      int row = playerIndex * 64 + level + 32;
      if (stamps[row] == null) {
         int[] r = new int[64];
         Arrays.fill(r, Integer.MIN_VALUE);
         stamps[row] = r;
      }
   }

   private boolean pzoptIsChunkLevelLightingDirty(int playerIndex, IsoChunk chunk, int level) {
      if (level < chunk.minLevel || level > chunk.maxLevel) {
         return false;
      }
      FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
      return renderLevels.isOnScreen(level) && LightingJNI.getChunkDirty(playerIndex, chunk.wx, chunk.wy, level + 32);
   }

   /**
    * pzopt: cacheLightInfo is a JNI call per square, and the same square is asked twice in one frame when its chunk
    * level is both texture-dirty (prepareChunkForUpdating) and lighting-dirty (updateChunkLighting). The lighting
    * results only change in LightingThread.update, which runs before the render, so the second call within a
    * frame is skipped (Config.LIGHT_INFO_ONCE_PER_FRAME). Stamps live on the chunk per player and level.
    */
   private static void pzoptCacheLightInfo(int playerIndex, IsoChunk chunk, int level, int index, IsoGridSquare square) {
      if (pzopt.Config.LIGHT_INFO_ONCE_PER_FRAME && pzopt.Overrides.enabled() && level >= -32 && level < 32) {
         int[][] stamps = chunk.pzoptLightInfoFrame;
         if (stamps == null) {
            stamps = new int[256][];
            chunk.pzoptLightInfoFrame = stamps;
         }
         int row = playerIndex * 64 + level + 32;
         int[] r = stamps[row];
         if (r == null) {
            r = new int[64];
            Arrays.fill(r, Integer.MIN_VALUE);
            stamps[row] = r;
         }
         int frame = IsoWorld.instance.getFrameNo();
         if (r[index] == frame) {
            pzoptLightInfoSkipped++;
            return;
         }
         r[index] = frame;
      }
      square.cacheLightInfo();
   }

   public static long pzoptLightInfoSkipped; // pzopt: counter for the log
   public static long pzoptLightInfoLevelsGated;

   private boolean pzoptCacheChunkLevelLightInfo(int playerIndex, IsoChunk chunk, int level) {
      if (level < chunk.minLevel || level > chunk.maxLevel) {
         return false;
      }
      ChunkLevelData levelData = chunk.getCutawayDataForLevel(level);
      IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(level)];

      for (int i = 0; i < squares.length; i++) {
         IsoGridSquare square = squares[i];
         if (square != null && levelData.shouldRenderSquare(playerIndex, square)) {
            pzoptCacheLightInfo(playerIndex, chunk, level, i, square); // pzopt: once per frame
         }
      }

      return true;
   }

   private boolean updateChunkLevelLighting(int playerIndex, IsoChunk chunk, int level) {
      if (level >= chunk.minLevel && level <= chunk.maxLevel) {
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
         if (!renderLevels.isOnScreen(level)) {
            return false;
         }

         if (!LightingJNI.getChunkDirty(playerIndex, chunk.wx, chunk.wy, level + 32)) {
            return false;
         }

         ChunkLevelData levelData = chunk.getCutawayDataForLevel(level);
         IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(level)];

         for (int i = 0; i < squares.length; i++) {
            IsoGridSquare square = squares[i];
            if (square != null && levelData.shouldRenderSquare(playerIndex, square)) {
               pzoptCacheLightInfo(playerIndex, chunk, level, i, square); // pzopt: once per frame
            }
         }

         return true;
      } else {
         return false;
      }
   }

   private void renderOneLevel_Blood(IsoChunk chunk, int zza, int minX, int minY, int maxX, int maxY) {
      if (DebugOptions.instance.terrain.renderTiles.bloodDecals.getValue()) {
         int optionBloodDecals = Core.getInstance().getOptionBloodDecals();
         if (optionBloodDecals != 0) {
            if (pzopt.BloodDecals.ON && pzopt.BloodDecals.bake(chunk, zza, minX, minY, maxX, maxY, optionBloodDecals, this.pzoptBloodRules)) { // pzopt: bloodBake
               return; // pzopt
            } // pzopt
            float worldAge = (float)GameTime.getInstance().getWorldAgeHours();
            int playerIndex = IsoCamera.frameState.playerIndex;
            ChunkLevelData cutawayLevel = chunk.getCutawayDataForLevel(zza);
            if (this.splatByType.isEmpty()) {
               for (int i = 0; i < IsoFloorBloodSplat.FLOOR_BLOOD_TYPES.length; i++) {
                  this.splatByType.add(new ArrayList<>());
               }
            }

            for (int n = 0; n < IsoFloorBloodSplat.FLOOR_BLOOD_TYPES.length; n++) {
               this.splatByType.get(n).clear();
            }

            int cx = chunk.wx * 8;
            int cy = chunk.wy * 8;

            for (int n = 0; n < chunk.floorBloodSplatsFade.size(); n++) {
               IsoFloorBloodSplat b = chunk.floorBloodSplatsFade.get(n);
               if ((b.index < 1 || b.index > 10 || IsoChunk.renderByIndex[optionBloodDecals - 1][b.index - 1] != 0)
                  && !pzopt.Liquid.holds(b) // pzopt: liquidBlood, the liquid shows it
                  && !(cx + b.x < minX)
                  && !(cx + b.x > maxX)
                  && !(cy + b.y < minY)
                  && !(cy + b.y > maxY)
                  && PZMath.fastfloor(b.z) == zza
                  && b.type >= 0
                  && b.type < IsoFloorBloodSplat.FLOOR_BLOOD_TYPES.length) {
                  b.chunk = chunk;
                  this.splatByType.get(b.type).add(b);
               }
            }

            for (int i = 0; i < chunk.floorBloodSplats.size(); i++) {
               IsoFloorBloodSplat b = (IsoFloorBloodSplat)chunk.floorBloodSplats.get(i);
               if ((b.index < 1 || b.index > 10 || IsoChunk.renderByIndex[optionBloodDecals - 1][b.index - 1] != 0)
                  && !pzopt.Liquid.holds(b) // pzopt: liquidBlood, the liquid shows it
                  && !(cx + b.x < minX)
                  && !(cx + b.x > maxX)
                  && !(cy + b.y < minY)
                  && !(cy + b.y > maxY)
                  && PZMath.fastfloor(b.z) == zza
                  && b.type >= 0
                  && b.type < IsoFloorBloodSplat.FLOOR_BLOOD_TYPES.length) {
                  b.chunk = chunk;
                  this.splatByType.get(b.type).add(b);
               }
            }

            for (int n = 0; n < this.splatByType.size(); n++) {
               ArrayList<IsoFloorBloodSplat> splats = this.splatByType.get(n);
               if (!splats.isEmpty()) {
                  String type = IsoFloorBloodSplat.FLOOR_BLOOD_TYPES[n];
                  IsoSprite use;
                  if (!IsoFloorBloodSplat.spriteMap.containsKey(type)) {
                     IsoSprite sp = IsoSprite.CreateSprite(IsoSpriteManager.instance);
                     sp.LoadSingleTexture(type);
                     IsoFloorBloodSplat.spriteMap.put(type, sp);
                     use = sp;
                  } else {
                     use = (IsoSprite)IsoFloorBloodSplat.spriteMap.get(type);
                  }

                  for (int i = 0; i < splats.size(); i++) {
                     IsoFloorBloodSplat b = splats.get(i);
                     ColorInfo inf = this.defColorInfo;
                     inf.r = 1.0F;
                     inf.g = 1.0F;
                     inf.b = 1.0F;
                     inf.a = 0.27F;
                     float aa = (b.x + b.y / b.x) * (b.type + 1);
                     float bb = aa * b.x / b.y * (b.type + 1) / (aa + b.y);
                     float cc = bb * aa * bb * b.x / (b.y + 2.0F);
                     aa *= 42367.543F;
                     bb *= 6367.123F;
                     cc *= 23367.133F;
                     aa %= 1000.0F;
                     bb %= 1000.0F;
                     cc %= 1000.0F;
                     aa /= 1000.0F;
                     bb /= 1000.0F;
                     cc /= 1000.0F;
                     if (aa > 0.25F) {
                        aa = 0.25F;
                     }

                     inf.r -= aa * 2.0F;
                     inf.g -= aa * 2.0F;
                     inf.b -= aa * 2.0F;
                     inf.r += bb / 3.0F;
                     inf.g -= cc / 3.0F;
                     inf.b -= cc / 3.0F;
                     float deltaAge = worldAge - b.worldAge;
                     if (deltaAge >= 0.0F && deltaAge < 72.0F) {
                        float f = 1.0F - deltaAge / 72.0F;
                        inf.r *= 0.2F + f * 0.8F;
                        inf.g *= 0.2F + f * 0.8F;
                        inf.b *= 0.2F + f * 0.8F;
                        inf.a *= 0.25F + f * 0.75F;
                     } else {
                        inf.r *= 0.2F;
                        inf.g *= 0.2F;
                        inf.b *= 0.2F;
                        inf.a *= 0.25F;
                     }

                     if (b.fade > 0) {
                        inf.a = inf.a * (b.fade / (PerformanceSettings.getLockFPS() * 5.0F));
                        if (--b.fade == 0) {
                           b.chunk.floorBloodSplatsFade.remove(b);
                        }
                     }

                     IsoGridSquare square = b.chunk.getGridSquare(PZMath.fastfloor(b.x), PZMath.fastfloor(b.y), PZMath.fastfloor(b.z));
                     if (cutawayLevel.shouldRenderSquare(playerIndex, square)) {
                        if (this.isBlackedOutBuildingSquare(square)) {
                           inf.set(0.0F, 0.0F, 0.0F, inf.a);
                        }

                        if (square != null) {
                           int l0 = square.getVertLight(0, playerIndex);
                           int l1 = square.getVertLight(1, playerIndex);
                           int l2 = square.getVertLight(2, playerIndex);
                           int l3 = square.getVertLight(3, playerIndex);
                           float r0 = Color.getRedChannelFromABGR(l0);
                           float g0 = Color.getGreenChannelFromABGR(l0);
                           float b0 = Color.getBlueChannelFromABGR(l0);
                           float r1 = Color.getRedChannelFromABGR(l1);
                           float g1 = Color.getGreenChannelFromABGR(l1);
                           float b1 = Color.getBlueChannelFromABGR(l1);
                           float r2 = Color.getRedChannelFromABGR(l2);
                           float g2 = Color.getGreenChannelFromABGR(l2);
                           float b2 = Color.getBlueChannelFromABGR(l2);
                           float r3 = Color.getRedChannelFromABGR(l3);
                           float g3 = Color.getGreenChannelFromABGR(l3);
                           float b3 = Color.getBlueChannelFromABGR(l3);
                           inf.r *= (r0 + r1 + r2 + r3) / 4.0F;
                           inf.g *= (g0 + g1 + g2 + g3) / 4.0F;
                           inf.b *= (b0 + b1 + b2 + b3) / 4.0F;
                        }

                        use.renderBloodSplat(b.chunk.wx * 8 + b.x, b.chunk.wy * 8 + b.y, b.z, inf);
                     }
                  }
               }
            }
         }
      }
   }

   /**
    * pzopt: bloodBake. The per-square half of renderOneLevel_Blood's per-splat work, for pzopt.BloodDecals: for each square
    * in {@code mask} of chunk {@code c}'s level, whether a splat on it is drawn (the level's cutaway flags) and the factor
    * its colour takes (0 in a blacked-out building, else the average of the square's four vertex lights), as the stock
    * loop computes them per splat.
    */
   private final pzopt.BloodDecals.SquareRules pzoptBloodRules = (c, level, playerIndex, mask, out) -> {
      ChunkLevelData cutawayLevel = c.getCutawayDataForLevel(level);
      for (int i = 0; i < 64; i++) {
         if ((mask >>> i & 1L) == 0L) {
            continue;
         }
         IsoGridSquare square = c.getGridSquare(i & 7, i >> 3, level);
         if (cutawayLevel == null || !cutawayLevel.shouldRenderSquare(playerIndex, square)) {
            continue;
         }
         int l0 = square.getVertLight(0, playerIndex);
         int l1 = square.getVertLight(1, playerIndex);
         int l2 = square.getVertLight(2, playerIndex);
         int l3 = square.getVertLight(3, playerIndex);
         boolean black = this.isBlackedOutBuildingSquare(square);
         out[i * 4] = black ? 0.0F : (Color.getRedChannelFromABGR(l0) + Color.getRedChannelFromABGR(l1) + Color.getRedChannelFromABGR(l2) + Color.getRedChannelFromABGR(l3)) / 4.0F;
         out[i * 4 + 1] = black ? 0.0F : (Color.getGreenChannelFromABGR(l0) + Color.getGreenChannelFromABGR(l1) + Color.getGreenChannelFromABGR(l2) + Color.getGreenChannelFromABGR(l3)) / 4.0F;
         out[i * 4 + 2] = black ? 0.0F : (Color.getBlueChannelFromABGR(l0) + Color.getBlueChannelFromABGR(l1) + Color.getBlueChannelFromABGR(l2) + Color.getBlueChannelFromABGR(l3)) / 4.0F;
         out[i * 4 + 3] = 1.0F;
      }
   };

   /**
    * pzopt: bloodAppendPlants. After a new splat was drawn into chunk {@code t}'s finished texture (BloodDecals.flush, inside
    * the texture's begin / end), the plants on {@code squares} (bit = x + 8 y of the chunk) are drawn into it again the way
    * the bake's "Minus Floor Chars" stage draws them (renderMinusFloor: lighting from the square, pixelLight's white bake
    * light, foliage sway's attributes), with the chunk manager pointed at that texture as beginRenderChunkLevel would and
    * the depth test on: they land over the splat as stock's bake order has them, and stay behind whatever the bake drew
    * in front of them. Only squares whose flat-after-blood objects are plants alone come here (BloodDecals.footprint).
    */
   private final pzopt.BloodDecals.PlantRedraw pzoptBloodPlants = this::pzoptRedrawPlants;

   private void pzoptRedrawPlants(IsoChunk t, FBORenderChunk rc, int level, long squares, int playerIndex) {
      FBORenderChunkManager m = FBORenderChunkManager.instance;
      FBORenderChunk prevRc = m.renderChunk;
      boolean prevCaching = m.caching;
      float prevX = m.xoff, prevY = m.yoff;
      m.renderChunk = rc;
      m.caching = true;
      m.xoff = rc.w / 2.0F;
      m.yoff = (rc.getTopLevel() - rc.getMinLevel() + 1) * FBORenderChunk.PIXELS_PER_LEVEL + rc.getMinLevel() * FBORenderChunk.PIXELS_PER_LEVEL
         + FBORenderLevels.extraHeightForJumboTrees(rc.getMinLevel(), rc.getTopLevel());
      boolean ppl = pzopt.PixelLight.ACTIVE;
      if (ppl) {
         pzopt.PixelLight.bakeBegin(t, playerIndex);
      }
      try {
         IndieGL.enableDepthTest();
         IndieGL.glDepthFunc(515);
         IndieGL.glDepthMask(true);
         for (int i = 0; i < 64; i++) {
            if ((squares >>> i & 1L) == 0L) {
               continue;
            }
            IsoGridSquare square = t.getGridSquare(i & 7, i >> 3, level);
            if (square == null) {
               continue;
            }
            square.cacheLightInfo();
            if (square.getLightInfo(playerIndex) == null) {
               continue;
            }
            List<IsoObject> objects = square.getObjects();
            int n = square.getObjects().size();
            for (int k = 0; k < n; k++) {
               IsoObject object = objects.get(k);
               IsoSprite sp = object.sprite;
               if (sp == null || !(sp.isBush || sp.canBeRemoved || sp.attachedFloor) || object instanceof IsoTree
                     || object.getRenderInfo(playerIndex).layer != ObjectRenderLayer.MinusFloor) {
                  continue;
               }
               IsoGridSquare renderSquare = object.getRenderSquare();
               if (renderSquare != null && renderSquare.chunk == t) {
                  this.renderMinusFloor(object);
               }
            }
         }
      } finally {
         if (ppl) {
            pzopt.PixelLight.bakeEnd();
         }
         m.renderChunk = prevRc;
         m.caching = prevCaching;
         m.xoff = prevX;
         m.yoff = prevY;
      }
   }

   private void renderOneLevel_Blood(IsoChunk chunk, int dwx, int dwy, int zza) {
      IsoChunk chunk2 = IsoWorld.instance.currentCell.getChunk(chunk.wx + dwx, chunk.wy + dwy);
      if (chunk2 != null) {
         int chunksPerWidth = 8;
         int minX = chunk.wx * 8 - 1;
         int minY = chunk.wy * 8 - 1;
         int maxX = (chunk.wx + 1) * 8 + 1;
         int maxY = (chunk.wy + 1) * 8 + 1;
         this.renderOneLevel_Blood(chunk2, zza, minX, minY, maxX, maxY);
      }
   }

   private void recalculateAnyGridStacks(int playerIndex) {
      IsoPlayer player = IsoPlayer.players[playerIndex];
      if (player.dirtyRecalcGridStack) {
         player.dirtyRecalcGridStack = false;
         WeatherFxMask.setDiamondIterDone(playerIndex);
      }
   }

   /**
    * pzopt: the occluded-squares grid (and, through occlusionChanged, every on-screen level's rendered-squares count)
    * is rebuilt whenever any on-screen chunk level is dirty. A level dirty for lighting only (flag 32: daylight or a
    * light source drifted) has the same squares, vision matrix and cutaway flags, so its occluders are unchanged;
    * with Config.OCCLUSION_SKIP_LIGHTING_ONLY such frames keep the previous grid, exactly like a frame with no dirty
    * level does in stock. Any other dirty reason still rebuilds.
    */
   private boolean pzoptHasDirtyChunkTexturesForOcclusion(int playerIndex) {
      boolean pzoptPairs = pzopt.LoopAb.on(pzopt.LoopAb.I_B48); // pzopt: loops=B48
      if (!pzopt.Config.OCCLUSION_SKIP_LIGHTING_ONLY || !pzopt.Overrides.enabled()) {
         return this.hasAnyDirtyChunkTextures(playerIndex);
      }
      float zoom = Core.getInstance().getZoom(playerIndex);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      boolean lightingOnly = false;
      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
         for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
            if (renderLevels.isOnScreen(z) && renderLevels.isDirty(z, zoom)) {
               // pzopt: bakeScheduler, a held level re-bakes in a later frame; the occluders only change with the levels
               // granted now (the rebuild ran every frame while any re-bake waited: 7 % of late game steps, run td-prof4)
               if (this.pzoptSchedPlanned && pzopt.Config.OCCLUSION_GRANTED_ONLY && !pzopt.BakeScheduler.get(playerIndex).peek(c, renderLevels.getMinLevel(z))
                     && !renderLevels.isDirty(z, 2048L | 16384L, zoom)) { // pzopt: a held cutaway / collapse change still rebuilds the grid (see prepareChunksForUpdating)
                  continue;
               }
               if (renderLevels.isDirty(z, ~32L, zoom)) {
                  return true;
               }
               lightingOnly = true;
            }
         }
      }
      if (lightingOnly) {
         pzoptOcclusionRebuildsSkipped++;
      }
      return false;
   }

   public static long pzoptOcclusionRebuildsSkipped; // pzopt: counter for the log

   private boolean hasAnyDirtyChunkTextures(int playerIndex) {
      boolean pzoptPairs = pzopt.LoopAb.on(pzopt.LoopAb.I_B48); // pzopt: loops=B48
      float zoom = Core.getInstance().getZoom(playerIndex);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);

         for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
            if (renderLevels.isOnScreen(z) && renderLevels.isDirty(z, zoom)) {
               return true;
            }
         }
      }

      return false;
   }

   /** pzopt: the on-screen chunks within CUTAWAY_RADIUS chunks of the camera character (all of them when the radius is 0). */
   private java.util.ArrayList<IsoChunk> pzoptCutawayVisitChunks(FBORenderCell.PerPlayerData perPlayerData1) {
      int r = pzopt.Overrides.enabled() ? pzopt.Config.CUTAWAY_RADIUS : 0;
      if (r <= 0) {
         return perPlayerData1.onScreenChunks;
      }
      int cx = PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F);
      int cy = PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F);
      this.pzoptNearChunks.clear();
      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         if (Math.abs(c.wx - cx) <= r && Math.abs(c.wy - cy) <= r) {
            this.pzoptNearChunks.add(c);
         }
      }
      return this.pzoptNearChunks;
   }

   private void pzoptBr49_calculateOccludingSquares(int playerIndex) { // pzopt: B49, the replay bounds as two unsigned compares
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
      // pzopt: a clean chunk level (no dirty flag) cannot have changed its occluding squares (every input — cutaway
      // flags, vision matrix, squares — dirties the level when it changes), so its stored mask is replayed into the // pzopt
      // grid instead of re-testing all 64 squares; only dirty or never-computed levels run the full test // pzopt
      boolean pzoptFast = pzopt.Config.CUTAWAY_FAST && pzopt.Overrides.enabled(); // pzopt
      float pzoptZoom = pzoptFast ? Core.getInstance().getZoom(playerIndex) : 0.0F; // pzopt
      int pzoptWidth = perPlayerData1.occludedGridX2 - perPlayerData1.occludedGridX1 + 1; // pzopt
      int pzoptBr49H = perPlayerData1.occludedGridY2 - perPlayerData1.occludedGridY1 + 1; // pzopt: B49

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) { // pzopt
         IsoChunk c = perPlayerData1.onScreenChunks.get(i); // pzopt
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt

         for (int z = c.minLevel; z <= c.maxLevel; z++) { // pzopt
            if (renderLevels.isOnScreen(z)) { // pzopt
               int pzoptSlot = z + 32; // pzopt: levels are -32..31
               if (pzoptFast && (c.pzoptOccluderMaskSet & (1L << pzoptSlot)) != 0L && !renderLevels.isDirty(z, pzoptZoom)) { // pzopt
                  // the stock mask (levelData.occludingSquares) is built with an int shift: bits 32-63 wrap and bit 31 // pzopt
                  // sign-extends, so it is only good for change detection; the exact mask is kept on the chunk (black // pzopt
                  // rows of tiles along house walls, 2026-09-19; was a map keyed by ChunkLevelData until 2026-09-20) // pzopt
                  long mask = c.pzoptOccluderMask[pzoptSlot]; // pzopt
                  while (mask != 0L) { // pzopt
                     int b = Long.numberOfTrailingZeros(mask); // pzopt
                     mask &= mask - 1L; // pzopt
                     int zeroX = c.wx * 8 + (b & 7) - z * 3 - perPlayerData1.occludedGridX1; // pzopt
                     int zeroY = c.wy * 8 + (b >> 3) - z * 3 - perPlayerData1.occludedGridY1; // pzopt
                     if (Integer.compareUnsigned(zeroX, pzoptWidth) < 0 && Integer.compareUnsigned(zeroY, pzoptBr49H) < 0) { // pzopt: B49
                        int idx = zeroX + zeroY * pzoptWidth; // pzopt
                        perPlayerData1.occludedGrid[idx] = PZMath.max(perPlayerData1.occludedGrid[idx], z); // pzopt
                     } // pzopt
                  } // pzopt
                  continue; // pzopt
               } // pzopt
               ChunkLevelData levelData = c.getCutawayData().getDataForLevel(z); // pzopt
               boolean bChanged = levelData.calculateOccludingSquares( // pzopt
                  playerIndex, // pzopt
                  perPlayerData1.occludedGridX1, // pzopt
                  perPlayerData1.occludedGridY1, // pzopt
                  perPlayerData1.occludedGridX2, // pzopt
                  perPlayerData1.occludedGridY2, // pzopt
                  perPlayerData1.occludedGrid // pzopt
               ); // pzopt
               if (pzoptFast) { // pzopt
                  c.pzoptOccluderMask[pzoptSlot] = pzoptExactOccluderMask(playerIndex, c, z, levelData); // pzopt
                  c.pzoptOccluderMaskSet |= 1L << pzoptSlot; // pzopt
               } // pzopt
               if (bChanged) { // pzopt
                  FBORenderOcclusion.getInstance().invalidateOverlappedChunkLevels(playerIndex, c, z); // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void calculateOccludingSquares(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      // pzopt: a clean chunk level (no dirty flag) cannot have changed its occluding squares (every input — cutaway
      // flags, vision matrix, squares — dirties the level when it changes), so its stored mask is replayed into the
      // grid instead of re-testing all 64 squares; only dirty or never-computed levels run the full test
      boolean pzoptFast = pzopt.Config.CUTAWAY_FAST && pzopt.Overrides.enabled();
      float pzoptZoom = pzoptFast ? Core.getInstance().getZoom(playerIndex) : 0.0F;
      int pzoptWidth = perPlayerData1.occludedGridX2 - perPlayerData1.occludedGridX1 + 1;

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);

         for (int z = c.minLevel; z <= c.maxLevel; z++) {
            if (renderLevels.isOnScreen(z)) {
               int pzoptSlot = z + 32; // pzopt: levels are -32..31
               if (pzoptFast && (c.pzoptOccluderMaskSet & (1L << pzoptSlot)) != 0L && !renderLevels.isDirty(z, pzoptZoom)) {
                  // the stock mask (levelData.occludingSquares) is built with an int shift: bits 32-63 wrap and bit 31
                  // sign-extends, so it is only good for change detection; the exact mask is kept on the chunk (black
                  // rows of tiles along house walls, 2026-09-19; was a map keyed by ChunkLevelData until 2026-09-20)
                  long mask = c.pzoptOccluderMask[pzoptSlot];
                  while (mask != 0L) {
                     int b = Long.numberOfTrailingZeros(mask);
                     mask &= mask - 1L;
                     int zeroX = c.wx * 8 + (b & 7) - z * 3 - perPlayerData1.occludedGridX1;
                     int zeroY = c.wy * 8 + (b >> 3) - z * 3 - perPlayerData1.occludedGridY1;
                     if (zeroX >= 0 && zeroY >= 0 && zeroX < pzoptWidth && zeroY <= perPlayerData1.occludedGridY2 - perPlayerData1.occludedGridY1) {
                        int idx = zeroX + zeroY * pzoptWidth;
                        perPlayerData1.occludedGrid[idx] = PZMath.max(perPlayerData1.occludedGrid[idx], z);
                     }
                  }
                  continue;
               }
               ChunkLevelData levelData = c.getCutawayData().getDataForLevel(z);
               boolean bChanged = levelData.calculateOccludingSquares(
                  playerIndex,
                  perPlayerData1.occludedGridX1,
                  perPlayerData1.occludedGridY1,
                  perPlayerData1.occludedGridX2,
                  perPlayerData1.occludedGridY2,
                  perPlayerData1.occludedGrid
               );
               if (pzoptFast) {
                  c.pzoptOccluderMask[pzoptSlot] = pzoptExactOccluderMask(playerIndex, c, z, levelData);
                  c.pzoptOccluderMaskSet |= 1L << pzoptSlot;
               }
               if (bChanged) {
                  FBORenderOcclusion.getInstance().invalidateOverlappedChunkLevels(playerIndex, c, z);
               }
            }
         }
      }
   }

   /**
    * pzopt: the squares of a chunk level that occlude (same test as ChunkLevelData.calculateOccludingSquares) as an
    * exact 64-bit mask, without the on-screen clip of the stock loop so it stays valid while the camera scrolls.
    */
   private static long pzoptExactOccluderMask(int playerIndex, IsoChunk chunk, int level, ChunkLevelData levelData) {
      IsoGridSquare[] squares = chunk.getSquaresForLevel(level);
      long mask = 0L;
      for (int i = 0; i < 64; i++) {
         IsoGridSquare square = squares[i];
         if (square == null || !levelData.shouldRenderSquare(playerIndex, square)) {
            continue;
         }
         if (!square.getVisionMatrix(0, 0, -1) && chunk.getGridSquare(i % 8, i / 8, square.z - 1) != null) {
            continue;
         }
         mask |= 1L << i;
      }
      return mask;
   }

   // pzopt: occlusionCountParallel. The rendered-squares count of every on-screen level (renderOneLevel recomputed it level
   // by level whenever the occlusion grid changed: every few frames while driving, all levels at once) is counted right
   // after the grid is built, chunks spread over the FrameBatch workers. Reads only: the cutaway square flags and the
   // grid (the stock isOccluded writes FBORenderOcclusion.testValue, so the same test runs here on locals); each task
   // writes its own chunk's counts.
   private boolean pzoptCountsPrecomputed;
   private final java.util.ArrayList<IsoChunk> pzoptCountChunks = new java.util.ArrayList<>();
   public static long pzoptParallelCounts, pzoptParallelCountFrames, pzoptCountChecks, pzoptCountMismatches;

   private boolean pzoptPrecountRenderedSquares(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      java.util.ArrayList<IsoChunk> list = this.pzoptCountChunks;
      list.clear();
      list.addAll(perPlayerData1.onScreenChunks);
      final int[] grid = perPlayerData1.occludedGrid;
      final int gx1 = perPlayerData1.occludedGridX1, gy1 = perPlayerData1.occludedGridY1;
      final int gw = perPlayerData1.occludedGridX2 - gx1 + 1, gh = perPlayerData1.occludedGridY2 - gy1 + 1;
      final boolean cheap = DebugOptions.instance.cheapOcclusionCount.getValue();
      final int per = 8;
      int tasks = (list.size() + per - 1) / per;
      final java.util.concurrent.atomic.AtomicLong counted = new java.util.concurrent.atomic.AtomicLong();
      Throwable t = pzopt.FrameBatch.run(tasks, index -> {
         int end = Math.min(list.size(), (index + 1) * per);
         for (int i = index * per; i < end; i++) {
            IsoChunk c = list.get(i);
            FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
            for (int z = c.minLevel; z <= c.maxLevel; z++) {
               if (z == renderLevels.getMinLevel(z) && renderLevels.isOnScreen(z)) {
                  renderLevels.setRenderedSquaresCount(z, pzoptCountRendered(playerIndex, c, z, renderLevels, grid, gx1, gy1, gw, gh, cheap));
                  counted.incrementAndGet();
               }
            }
         }
      });
      if (t != null) {
         pzopt.Log.warn("occlusionCountParallel: " + t + "; counting on the game thread");
         return false;
      }
      pzoptParallelCounts += counted.get();
      pzoptParallelCountFrames++;
      return true;
   }

   /** calculateRenderedSquaresCount with FBORenderOcclusion.isOccluded on locals (worker threads). */
   private static int pzoptCountRendered(int playerIndex, IsoChunk chunk, int level, FBORenderLevels renderLevels, int[] grid, int gx1, int gy1,
                                         int gw, int gh, boolean cheap) {
      int minLevel = renderLevels.getMinLevel(level);
      int maxLevel = renderLevels.getMaxLevel(level);
      int renderedSquaresCount = 0;
      for (int z = minLevel; z <= maxLevel; z++) {
         ChunkLevelData chunkLevelData = chunk.getCutawayDataForLevel(z);
         IsoGridSquare[] squares = chunk.getSquaresForLevel(z);
         for (int i = 0; i < squares.length; i++) {
            IsoGridSquare square = squares[i];
            if (chunkLevelData.shouldRenderSquare(playerIndex, square) && !pzoptOccluded(square.x, square.y, z, grid, gx1, gy1, gw, gh)) {
               if (cheap) {
                  return 1;
               }
               renderedSquaresCount++;
            }
         }
      }
      return renderedSquaresCount;
   }

   /**
    * pzopt: bakeRecordParallel, FBORenderOcclusion.isOccluded without its shared {@code testValue} field (it stores z there
    * and compares the grid against it: two threads asking at once read each other's level; the frame workers' render-info
    * passes ask in parallel).
    */
   static boolean pzoptIsOccluded(int x, int y, int z) { // pzopt
      FBORenderOcclusion o = FBORenderOcclusion.getInstance(); // pzopt
      if (!o.enabled) { // pzopt
         return false; // pzopt
      } // pzopt
      return pzoptOccluded(x, y, z, o.occludedGrid, o.occludedGridX1, o.occludedGridY1, o.occludedGridX2 - o.occludedGridX1 + 1, o.occludedGridY2 - o.occludedGridY1 + 1); // pzopt
   } // pzopt

   /** FBORenderOcclusion.isOccluded (the same ten grid cells behind the square, occluded when every one is higher). */
   private static boolean pzoptOccluded(int x, int y, int z, int[] grid, int gx1, int gy1, int gw, int gh) {
      return pzoptOccAux(x, y, z, grid, gx1, gy1, gw, gh) && pzoptOccAux(x - 1, y - 1, z, grid, gx1, gy1, gw, gh)
         && pzoptOccAux(x - 2, y - 2, z, grid, gx1, gy1, gw, gh) && pzoptOccAux(x - 3, y - 3, z, grid, gx1, gy1, gw, gh)
         && pzoptOccAux(x - 1, y, z, grid, gx1, gy1, gw, gh) && pzoptOccAux(x, y - 1, z, grid, gx1, gy1, gw, gh)
         && pzoptOccAux(x - 2, y - 1, z, grid, gx1, gy1, gw, gh) && pzoptOccAux(x - 1, y - 2, z, grid, gx1, gy1, gw, gh)
         && pzoptOccAux(x - 3, y - 2, z, grid, gx1, gy1, gw, gh) && pzoptOccAux(x - 2, y - 3, z, grid, gx1, gy1, gw, gh);
   }

   private static boolean pzoptOccAux(int x, int y, int z, int[] grid, int gx1, int gy1, int gw, int gh) {
      int zeroX = x - z * 3 - gx1;
      int zeroY = y - z * 3 - gy1;
      if (zeroX < 0 || zeroY < 0 || zeroX >= gw || zeroY >= gh) {
         return false;
      }
      return grid[zeroX + zeroY * gw] > z;
   }

   private int calculateRenderedSquaresCount(int playerIndex, IsoChunk chunk, int level) {
      int minLevel = chunk.getRenderLevels(playerIndex).getMinLevel(level);
      int maxLevel = chunk.getRenderLevels(playerIndex).getMaxLevel(level);
      int renderedSquaresCount = 0;

      for (int z = minLevel; z <= maxLevel; z++) {
         ChunkLevelData chunkLevelData = chunk.getCutawayDataForLevel(z);
         IsoGridSquare[] squares = chunk.getSquaresForLevel(z);

         for (int i = 0; i < squares.length; i++) {
            IsoGridSquare square = squares[i];
            if (chunkLevelData.shouldRenderSquare(playerIndex, square) && !FBORenderOcclusion.getInstance().isOccluded(square.x, square.y, z)) {
               if (DebugOptions.instance.cheapOcclusionCount.getValue()) {
                  return 1;
               }

               renderedSquaresCount++;
            }
         }
      }

      return renderedSquaresCount;
   }

   private void prepareChunksForUpdating(int playerIndex) {
      boolean pzoptPairs = pzopt.LoopAb.on(pzopt.LoopAb.I_B48); // pzopt: loops=B48
      float zoom = Core.getInstance().getZoom(playerIndex);
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
         IsoChunk c = perPlayerData1.onScreenChunks.get(i);
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);

         for (int z = c.minLevel; z <= c.maxLevel; z = pzoptNextLevel(pzoptPairs, z)) { // pzopt: loops=B48
            if (z == renderLevels.getMinLevel(z) && renderLevels.isOnScreen(z) && renderLevels.isDirty(z, zoom)) {
               // pzopt: zoomRetain. A level waiting for the zoom plan is prepared in the frame the plan bakes it (a zoom-out dirties
               // ~200 levels at once; renderOneLevel prepares the granted ones, pzoptZoomUnprepared). Its bake used to read the
               // square flags of its last preparation, whatever had changed since: a house whose roof was hidden (collapsed)
               // then baked roofless after the player left it, and roofs stayed up over a player who walked in while a zoom
               // was draining (Discord bug report, 2026-10-09, ismaello). A cutaway / collapse change (2048 / 16384) is
               // prepared at once, as the bakeScheduler's held levels are below: the occlusion grid reads the flags too.
               if (pzoptZoomRetain && pzopt.ZoomRetain.waiting(c, playerIndex, z) && (pzopt.Config.DEV_ZOOM_STALE_FLAGS || !renderLevels.isDirty(z, 2048L | 16384L, zoom))) {
                  // pzopt: a level without a texture at either scale may never have been prepared: its flags are all 0, renderOneLevel took it
                  // for occluded, dropped its dirt and its place in the plan, and nothing baked it until something else touched the chunk
                  // (roofs missing after a zoom-out until the player walked in and out, Discord, 2026-10-09 / 12-26). Prepared once, in
                  // its first waiting frame, so its count is real; again when the plan lets it bake (the Unprepared bit).
                  if ((c.pzoptZoomUnprepared[playerIndex] & 1L << (z + 32)) == 0L && !pzopt.Config.DEV_ZOOM_LOSE_LEVELS // pzopt
                        && renderLevels.getFBOForLevel(z, 0.5F) == null && renderLevels.getFBOForLevel(z, 1.0F) == null) { // pzopt
                     this.prepareChunkForUpdating(playerIndex, c, z); // pzopt
                     pzopt.ZoomRetain.firstPrepared++; // pzopt
                  } // pzopt
                  c.pzoptZoomUnprepared[playerIndex] |= 1L << (z + 32); // pzopt
                  continue; // pzopt
               }
               if (this.pzoptSchedPlanned && !pzopt.BakeScheduler.get(playerIndex).peek(c, z) && renderLevels.getFBOForLevel(z, zoom) != null
                     && !renderLevels.isDirty(z, 512L, zoom) && !renderLevels.isDirty(z, 2048L | 16384L, zoom)) { // pzopt
                  // pzopt: bakeScheduler, a held level keeps its texture and the square flags of its last preparation (they
                  // match what is on screen); a never-textured level is always prepared: the occlusion count reads these
                  // flags, and one never prepared counted 0 squares, was skipped as occluded and never baked (holes, td-combo6r).
                  // A held cutaway / collapse change (2048 / 16384) is prepared anyway: walking into a building marks every
                  // level of its chunks at once and the grants spread them over several frames; the levels still waiting
                  // kept the flags of the roof squares, the occlusion grid went on counting that roof as cover over the
                  // garage floor below, the already prepared garage level counted 0 rendered squares, was freed as hidden
                  // and came back a few frames later: black chunk-shaped holes in the floor for 2-3 frames at every entry
                  // (fire department, 2026-10-01, runs ghost-south-*; census ghost-south-census: "hidden" re-creations
                  // 5 frames after the burst). With the flags fresh the hidden levels above cull at once and the floor
                  // below keeps its texture; only the bake itself waits for its grant.
                  continue; // pzopt
               }
               c.pzoptZoomUnprepared[playerIndex] &= ~(1L << (z + 32)); // pzopt: zoomRetain, prepared now
               this.prepareChunkForUpdating(playerIndex, c, z);
            }
         }
      }
   }

   // pzopt: devLostLevels (Discord roof report, 2026-12-26). The drop: a dirty level whose stored square flags count 0 squares is
   // taken for occluded and its dirt cleared; how many squares would it draw with flags made now? The scan: on-screen levels
   // that have been clean for 30 scans although their texture is missing or was baked with other flags than now.
   private static long pzoptLostDrops, pzoptLostDropsReal; // pzopt: new
   private static int pzoptLostLines; // pzopt: new
   private final java.util.HashMap<Long, Integer> pzoptLostSeen = new java.util.HashMap<>(); // pzopt: new

   private int[] pzoptLostCount(IsoChunk c, FBORenderLevels rl, int level, int playerIndex) { // pzopt: new, {fresh visible squares, squares whose stored flag differs, squares without light info}
      int fresh = 0, differ = 0, noLight = 0; // pzopt: new
      for (int z = Math.max(c.minLevel, rl.getMinLevel(level)); z <= Math.min(c.maxLevel, rl.getMaxLevel(level)); z++) { // pzopt: new
         byte[] flags = c.getCutawayDataForLevel(z).squareFlags[playerIndex]; // pzopt: new
         for (int i = 0; i < 64; i++) { // pzopt: new
            IsoGridSquare sq = c.getGridSquare(i & 7, i >> 3, z); // pzopt: new
            if (sq == null || sq.getObjects().isEmpty()) continue; // pzopt: new
            if (sq.getLightInfo(playerIndex) == null) noLight++; // pzopt: new
            boolean now = this.shouldRenderSquare(sq); // pzopt: new
            if (now != ((flags[i] & 1) != 0)) differ++; // pzopt: new
            if (now && !pzoptIsOccluded(sq.x, sq.y, z)) fresh++; // pzopt: new
         } // pzopt: new
      } // pzopt: new
      return new int[]{fresh, differ, noLight}; // pzopt: new
   } // pzopt: new

   private void pzoptLostDrop(IsoChunk c, FBORenderLevels rl, int level, int playerIndex, float zoom) { // pzopt: new
      pzoptLostDrops++; // pzopt: new
      int[] n = this.pzoptLostCount(c, rl, level, playerIndex); // pzopt: new
      if (n[1] == 0 && n[2] == 0) return; // pzopt: new, the flags were right: really hidden
      pzoptLostDropsReal++; // pzopt: new
      if (pzoptLostLines++ < 600) pzopt.Log.info("lost level DROP f" + IsoWorld.instance.getFrameNo() + " chunk " + c.wx + "," + c.wy + " level " + level + " fresh=" + n[0] + " differ=" + n[1] + " noLight=" + n[2] // pzopt: new
         + " flood=" + this.pzoptZoomFlood + " returned=" + ((c.pzoptZoomReturned[playerIndex] >>> (level + 32)) & 1L) + " unprepared=" + ((c.pzoptZoomUnprepared[playerIndex] >>> (level + 32)) & 1L) + " occlusionChanged=" + this.perPlayerData[playerIndex].occlusionChanged // pzopt: new
         + " sched=" + this.pzoptSchedNow + " fbo=" + (rl.getFBOForLevel(level, zoom) != null) + " zoom=" + zoom); // pzopt: new
   } // pzopt: new

   private void pzoptLostScan(int playerIndex) { // pzopt: new
      if (IsoWorld.instance.getFrameNo() % 10 != 0) return; // pzopt: new
      float zoom = Core.getInstance().getZoom(playerIndex); // pzopt: new
      ArrayList<IsoChunk> chunks = this.perPlayerData[playerIndex].onScreenChunks; // pzopt: new
      java.util.HashSet<Long> now = new java.util.HashSet<>(); // pzopt: new
      for (int i = 0; i < chunks.size(); i++) { // pzopt: new
         IsoChunk c = chunks.get(i); // pzopt: new
         FBORenderLevels rl = c.getRenderLevels(playerIndex); // pzopt: new
         for (int z = c.minLevel; z <= c.maxLevel; z++) { // pzopt: new
            if (z != rl.getMinLevel(z) || !rl.isOnScreen(z)) continue; // pzopt: new
            boolean noTex = rl.getFBOForLevel(z, zoom) == null, dirty = rl.isDirty(z, zoom); // pzopt: new
            int[] n = this.pzoptLostCount(c, rl, z, playerIndex); // pzopt: new
            if (n[1] == 0 && !(noTex && !dirty && n[0] + n[2] > 0)) continue; // pzopt: new
            long key = ((long)c.wx << 40) ^ ((long)c.wy << 16) ^ (z + 32); // pzopt: new
            now.add(key); // pzopt: new
            int seen = this.pzoptLostSeen.merge(key, 1, Integer::sum); // pzopt: new
            if (seen == 30 && pzoptLostLines++ < 600) pzopt.Log.info("lost level STAYS f" + IsoWorld.instance.getFrameNo() + " chunk " + c.wx + "," + c.wy + " level " + z + " fresh=" + n[0] + " differ=" + n[1] + " noLight=" + n[2] // pzopt: new
               + " noTex=" + noTex + " dirty=" + dirty + " count=" + rl.getRenderedSquaresCount(z) + " returned=" + ((c.pzoptZoomReturned[playerIndex] >>> (z + 32)) & 1L) + " unprepared=" + ((c.pzoptZoomUnprepared[playerIndex] >>> (z + 32)) & 1L) + " zoom=" + zoom); // pzopt: new
         } // pzopt: new
      } // pzopt: new
      this.pzoptLostSeen.keySet().retainAll(now); // pzopt: new
      if (IsoWorld.instance.getFrameNo() % 300 == 0) pzopt.Log.info("lost levels f" + IsoWorld.instance.getFrameNo() + ": drops=" + pzoptLostDrops + " with wrong flags=" + pzoptLostDropsReal + " standing now=" + this.pzoptLostSeen.values().stream().filter(v -> v >= 30).count()); // pzopt: new
   } // pzopt: new

   // pzopt: zoomRetain, a level the zoom plan lets bake whose preparation waited with it (prepareChunksForUpdating): prepared
   // here, before its bake reads the square flags. ZoomRetain.lateFlagFixes counts the squares whose flag the preparation
   // changed, i.e. the squares the bake would have drawn or left out wrongly.
   private final byte[] pzoptFlagsBefore = new byte[128]; // pzopt: new

   private void pzoptPrepareZoomGranted(int playerIndex, IsoChunk c, int level) { // pzopt: new
      c.pzoptZoomUnprepared[playerIndex] &= ~(1L << (level + 32)); // pzopt: new
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt: new
      int minLevel = renderLevels.getMinLevel(level), maxLevel = renderLevels.getMaxLevel(level); // pzopt: new
      for (int z2 = minLevel; z2 <= maxLevel && z2 - minLevel < 2; z2++) { // pzopt: new
         System.arraycopy(c.getCutawayDataForLevel(z2).squareFlags[playerIndex], 0, this.pzoptFlagsBefore, (z2 - minLevel) * 64, 64); // pzopt: new
      } // pzopt: new
      this.prepareChunkForUpdating(playerIndex, c, level); // pzopt: new
      pzopt.ZoomRetain.latePrepared++; // pzopt: new
      long pzoptFixesBefore = pzopt.ZoomRetain.lateFlagFixes; // pzopt: new
      for (int z2 = minLevel; z2 <= maxLevel && z2 - minLevel < 2; z2++) { // pzopt: new
         byte[] now = c.getCutawayDataForLevel(z2).squareFlags[playerIndex]; // pzopt: new
         for (int i = 0; i < 64; i++) { // pzopt: new
            if (((now[i] ^ this.pzoptFlagsBefore[(z2 - minLevel) * 64 + i]) & 1) != 0) { // pzopt: new
               pzopt.ZoomRetain.lateFlagFixes++; // pzopt: new
            } // pzopt: new
         } // pzopt: new
         if (pzopt.Config.DEV_ZOOM_STALE_FLAGS) { // pzopt: new, A/B rig: put the stale flags back
            System.arraycopy(this.pzoptFlagsBefore, (z2 - minLevel) * 64, now, 0, 64); // pzopt: new
         } // pzopt: new
      } // pzopt: new
      if (pzopt.ZoomRetain.lateFlagFixes != pzoptFixesBefore) { // pzopt: new
         FBORenderCutaways.pzoptDevCutawayLog("zoom late prepare changed " + (pzopt.ZoomRetain.lateFlagFixes - pzoptFixesBefore) + " square flags, chunk " + c.wx + "," + c.wy + " levels " + minLevel + "-" + maxLevel + (pzopt.Config.DEV_ZOOM_STALE_FLAGS ? " (stale flags kept)" : "")); // pzopt: new
      } // pzopt: new
   } // pzopt: new

   private void pzoptBr51_prepareChunkForUpdating(int playerIndex, IsoChunk chunk, int z) { // pzopt: B51, one loop per refresh answer, the flag row read once a level
      if (chunk != null) { // pzopt
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex); // pzopt
         if (renderLevels.isOnScreen(z)) { // pzopt
            int minLevel = renderLevels.getMinLevel(z); // pzopt
            int maxLevel = renderLevels.getMaxLevel(z); // pzopt

            for (int z2 = minLevel; z2 <= maxLevel; z2++) { // pzopt
               ChunkLevelData levelData = chunk.getCutawayDataForLevel(z2); // pzopt
               // pzopt: Config.LIGHT_INFO_CHUNK_GATE. cacheLightInfo per square asks the lighting engine (JNI) whether the
               // square is dirty; the engine also answers per chunk level, which stock's own lighting refresh uses as its // pzopt
               // gate. One chunk-level question replaces 64 square questions when nothing in the level changed. // pzopt
               boolean pzoptRefresh = !(pzopt.Config.LIGHT_INFO_CHUNK_GATE && pzopt.Overrides.enabled()) // pzopt
                  || LightingJNI.getChunkDirty(playerIndex, chunk.wx, chunk.wy, z2 + 32); // pzopt
               if (!pzoptRefresh) { // pzopt
                  pzoptLightInfoLevelsGated++; // pzopt
               } // pzopt

               byte[] pzoptBr51F = levelData.squareFlags[playerIndex]; // pzopt: B51
               if (pzoptRefresh) { // pzopt: B51
                  for (int i = 0; i < 64; i++) { // pzopt: B51
                     IsoGridSquare sq = chunk.getGridSquare(i & 7, i >> 3, z2); // pzopt: B51
                     pzoptBr51F[i] = 0; if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] &= ~(1L << i); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                     if (sq != null) { // pzopt: B51
                        pzoptCacheLightInfo(playerIndex, chunk, z2, i, sq); // pzopt: B51
                        if (sq.getLightInfo(playerIndex) != null && this.shouldRenderSquare(sq)) { // pzopt: B51
                           pzoptBr51F[i] = (byte)(pzoptBr51F[i] | 1); if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] |= 1L << i; if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                        } // pzopt: B51
                     } // pzopt: B51
                  } // pzopt: B51
                  continue; // pzopt: B51
               } // pzopt: B51
               for (int y = 0; y < 8; y++) { // pzopt
                  for (int x = 0; x < 8; x++) { // pzopt
                     IsoGridSquare sq = chunk.getGridSquare(x, y, z2); // pzopt
                     pzoptBr51F[x + y * 8] = 0; if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] &= ~(1L << (x + y * 8)); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                     if (sq != null) { // pzopt
                        // pzopt: once per frame, dirty levels only; a square that never had its light info cached (fresh
                        // chunk whose lighting pass ran before this bake) must be filled regardless of the gate, or the // pzopt
                        // null test below leaves the whole square out of the texture (black chunk squares, 2026-09-20) // pzopt
                        if (sq.getLightInfo(playerIndex) == null) pzoptCacheLightInfo(playerIndex, chunk, z2, x + y * 8, sq); // pzopt
                        if (sq.getLightInfo(playerIndex) != null && this.shouldRenderSquare(sq)) { // pzopt
                           pzoptBr51F[x + y * 8] = (byte)(pzoptBr51F[x + y * 8] | 1); if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] |= 1L << (x + y * 8); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                        } // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr47_prepareChunkForUpdating(int playerIndex, IsoChunk chunk, int z) { // pzopt: B47, pzoptCacheLightInfo's row and frame once a level, the loop only stamps
      if (chunk != null) { // pzopt
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex); // pzopt
         if (renderLevels.isOnScreen(z)) { // pzopt
            int minLevel = renderLevels.getMinLevel(z); // pzopt
            int maxLevel = renderLevels.getMaxLevel(z); // pzopt

            for (int z2 = minLevel; z2 <= maxLevel; z2++) { // pzopt
               ChunkLevelData levelData = chunk.getCutawayDataForLevel(z2); // pzopt
               // pzopt: Config.LIGHT_INFO_CHUNK_GATE. cacheLightInfo per square asks the lighting engine (JNI) whether the
               // square is dirty; the engine also answers per chunk level, which stock's own lighting refresh uses as its // pzopt
               // gate. One chunk-level question replaces 64 square questions when nothing in the level changed. // pzopt
               boolean pzoptRefresh = !(pzopt.Config.LIGHT_INFO_CHUNK_GATE && pzopt.Overrides.enabled()) // pzopt
                  || LightingJNI.getChunkDirty(playerIndex, chunk.wx, chunk.wy, z2 + 32); // pzopt
               if (!pzoptRefresh) { // pzopt
                  pzoptLightInfoLevelsGated++; // pzopt
               } // pzopt

               int[] pzoptBr47R = null; // pzopt: B47, the level's stamp row (null: the per-frame memo is off)
               int pzoptBr47Frame = 0; // pzopt: B47
               if (pzopt.Config.LIGHT_INFO_ONCE_PER_FRAME && pzopt.Overrides.enabled() && z2 >= -32 && z2 < 32) { // pzopt: B47, pzoptCacheLightInfo's own test
                  int[][] stamps = chunk.pzoptLightInfoFrame; // pzopt: B47
                  if (stamps == null) { // pzopt: B47
                     stamps = new int[256][]; // pzopt: B47
                     chunk.pzoptLightInfoFrame = stamps; // pzopt: B47
                  } // pzopt: B47
                  int row = playerIndex * 64 + z2 + 32; // pzopt: B47
                  pzoptBr47R = stamps[row]; // pzopt: B47
                  if (pzoptBr47R == null) { // pzopt: B47
                     pzoptBr47R = new int[64]; // pzopt: B47
                     Arrays.fill(pzoptBr47R, Integer.MIN_VALUE); // pzopt: B47
                     stamps[row] = pzoptBr47R; // pzopt: B47
                  } // pzopt: B47
                  pzoptBr47Frame = IsoWorld.instance.getFrameNo(); // pzopt: B47
               } // pzopt: B47
               for (int y = 0; y < 8; y++) { // pzopt
                  for (int x = 0; x < 8; x++) { // pzopt
                     IsoGridSquare sq = chunk.getGridSquare(x, y, z2); // pzopt
                     levelData.squareFlags[playerIndex][x + y * 8] = 0; if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] &= ~(1L << (x + y * 8)); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                     if (sq != null) { // pzopt
                        // pzopt: once per frame, dirty levels only; a square that never had its light info cached (fresh
                        // chunk whose lighting pass ran before this bake) must be filled regardless of the gate, or the // pzopt
                        // null test below leaves the whole square out of the texture (black chunk squares, 2026-09-20) // pzopt
                        if (pzoptRefresh || sq.getLightInfo(playerIndex) == null) { // pzopt: B47
                           if (pzoptBr47R == null) { // pzopt: B47
                              sq.cacheLightInfo(); // pzopt: B47
                           } else if (pzoptBr47R[x + y * 8] == pzoptBr47Frame) { // pzopt: B47
                              pzoptLightInfoSkipped++; // pzopt: B47
                           } else { // pzopt: B47
                              pzoptBr47R[x + y * 8] = pzoptBr47Frame; // pzopt: B47
                              sq.cacheLightInfo(); // pzopt: B47
                           } // pzopt: B47
                        } // pzopt: B47
                        if (sq.getLightInfo(playerIndex) != null && this.shouldRenderSquare(sq)) { // pzopt
                           levelData.squareFlags[playerIndex][x + y * 8] = (byte)(levelData.squareFlags[playerIndex][x + y * 8] | 1); if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] |= 1L << (x + y * 8); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                        } // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void prepareChunkForUpdating(int playerIndex, IsoChunk chunk, int z) {
      if (chunk != null) {
         FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
         if (renderLevels.isOnScreen(z)) {
            int minLevel = renderLevels.getMinLevel(z);
            int maxLevel = renderLevels.getMaxLevel(z);

            for (int z2 = minLevel; z2 <= maxLevel; z2++) {
               ChunkLevelData levelData = chunk.getCutawayDataForLevel(z2);
               // pzopt: Config.LIGHT_INFO_CHUNK_GATE. cacheLightInfo per square asks the lighting engine (JNI) whether the
               // square is dirty; the engine also answers per chunk level, which stock's own lighting refresh uses as its
               // gate. One chunk-level question replaces 64 square questions when nothing in the level changed.
               boolean pzoptRefresh = !(pzopt.Config.LIGHT_INFO_CHUNK_GATE && pzopt.Overrides.enabled())
                  || LightingJNI.getChunkDirty(playerIndex, chunk.wx, chunk.wy, z2 + 32);
               if (!pzoptRefresh) {
                  pzoptLightInfoLevelsGated++;
               }

               for (int y = 0; y < 8; y++) {
                  for (int x = 0; x < 8; x++) {
                     IsoGridSquare sq = chunk.getGridSquare(x, y, z2);
                     levelData.squareFlags[playerIndex][x + y * 8] = 0; if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] &= ~(1L << (x + y * 8)); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                     if (sq != null) {
                        // pzopt: once per frame, dirty levels only; a square that never had its light info cached (fresh
                        // chunk whose lighting pass ran before this bake) must be filled regardless of the gate, or the
                        // null test below leaves the whole square out of the texture (black chunk squares, 2026-09-20)
                        if (pzoptRefresh || sq.getLightInfo(playerIndex) == null) pzoptCacheLightInfo(playerIndex, chunk, z2, x + y * 8, sq);
                        if (sq.getLightInfo(playerIndex) != null && this.shouldRenderSquare(sq)) {
                           levelData.squareFlags[playerIndex][x + y * 8] = (byte)(levelData.squareFlags[playerIndex][x + y * 8] | 1); if (pzopt.Br.ON) levelData.pzoptBr137Mask[playerIndex] |= 1L << (x + y * 8); if (pzopt.Br.COUNT) pzopt.Br.upkeep(0); // pzopt: B137, the render bit kept as a long too
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private boolean shouldRenderSquare(IsoGridSquare square) {
      if (square == null) {
         return false;
      }

      int playerIndex = IsoCamera.frameState.playerIndex;
      return square.getLightInfo(playerIndex) != null && square.lighting[playerIndex] != null
         ? FBORenderCutaways.getInstance().shouldRenderBuildingSquare(playerIndex, square)
         : false;
   }

   private void renderTranslucentFloorObjects(int playerIndex, int z, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) {
      if (DebugOptions.instance.fboRenderChunk.renderTranslucentFloor.getValue()) {
         this.renderTranslucentOnly = true;
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
         long pzoptTfT = pzopt.GtAb.begin(); // pzopt: devGtAlternate section timer (tl_floor)
         try { // pzopt
         if (pzopt.TileRecord.spliceFloorLevel(this, perPlayerData1.chunksWithTranslucentFloor, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis)) { // pzopt: tileRecordFloors, the level's floor units recorded on the workers, spliced in this order
            return; // pzopt
         } // pzopt

         if (pzopt.LoopAb.B53 && pzopt.TranslucentIndex.knows(pzopt.TranslucentIndex.FLOORS, perPlayerData1.chunksWithTranslucentFloor)) { // pzopt: loops=B53
            this.pzoptTranslucentFloorChunks(perPlayerData1.chunksWithTranslucentFloor, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt: loops=B53
            return; // pzopt: loops=B53
         } // pzopt: loops=B53
         for (int i = 0; i < perPlayerData1.chunksWithTranslucentFloor.size(); i++) {
            IsoChunk chunk = perPlayerData1.chunksWithTranslucentFloor.get(i);
            this.renderOneChunk_TranslucentFloor(chunk, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis);
         }
         } finally { // pzopt
            pzopt.GtAb.end(pzopt.GtAb.S_TL_FLOOR, pzoptTfT); // pzopt
         } // pzopt
      }
   }

   private void renderOneChunk_TranslucentFloor(IsoChunk c, int playerIndex, int zza, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) {
      if (c != null) {
         if (!c.lightingNeverDone[playerIndex]) {
            IndieGL.enableDepthTest();
            IndieGL.glDepthFunc(515);
            IndieGL.glDepthMask(false);
            this.renderOneLevel_TranslucentFloor(playerIndex, c, zza);
            IndieGL.glDepthMask(false);
            IndieGL.glDepthFunc(519);
         }
      }
   }

   private void renderOneLevel_TranslucentFloor(int playerIndex, IsoChunk c, int level) {
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
      if (renderLevels.isOnScreen(level)) {
         List<IsoGridSquare> squares = renderLevels.getCachedSquares_TranslucentFloor(level);

         for (int i = 0; i < squares.size(); i++) {
            IsoGridSquare square = squares.get(i);
            if (square.z == level && square.IsOnScreen()) {
               this.renderTranslucentFloor(square);
            }
         }
      }
   }

   /** pzopt: loops=B53, the pass over the chunks that have something to draw at this level. */
   private void pzoptTranslucentChunks(ArrayList<IsoChunk> chunks, int playerIndex, int z, Shader floorRenderShader, Shader wallRenderShader, long ms) { // pzopt: loops=B53
      pzopt.TranslucentIndex.check(this, pzopt.TranslucentIndex.OBJECTS, chunks, playerIndex, z); // pzopt: loops=B53
      int n = chunks.size(); // pzopt: loops=B53
      for (int i = pzopt.TranslucentIndex.next(pzopt.TranslucentIndex.OBJECTS, chunks, z, 0, n); i < n; i = pzopt.TranslucentIndex.next(pzopt.TranslucentIndex.OBJECTS, chunks, z, i + 1, n)) { // pzopt: loops=B53
         this.renderOneChunk_Translucent(chunks.get(i), playerIndex, z, floorRenderShader, wallRenderShader, ms); // pzopt: loops=B53
      } // pzopt: loops=B53
      pzopt.TranslucentIndex.depthEnd(pzopt.TranslucentIndex.OBJECTS, chunks); // pzopt: loops=B53
   } // pzopt: loops=B53

   private void pzoptTranslucentFloorChunks(ArrayList<IsoChunk> chunks, int playerIndex, int z, Shader floorRenderShader, Shader wallRenderShader, long ms) { // pzopt: loops=B53
      pzopt.TranslucentIndex.check(this, pzopt.TranslucentIndex.FLOORS, chunks, playerIndex, z); // pzopt: loops=B53
      int n = chunks.size(); // pzopt: loops=B53
      for (int i = pzopt.TranslucentIndex.next(pzopt.TranslucentIndex.FLOORS, chunks, z, 0, n); i < n; i = pzopt.TranslucentIndex.next(pzopt.TranslucentIndex.FLOORS, chunks, z, i + 1, n)) { // pzopt: loops=B53
         this.renderOneChunk_TranslucentFloor(chunks.get(i), playerIndex, z, floorRenderShader, wallRenderShader, ms); // pzopt: loops=B53
      } // pzopt: loops=B53
      pzopt.TranslucentIndex.depthEnd(pzopt.TranslucentIndex.FLOORS, chunks); // pzopt: loops=B53
   } // pzopt: loops=B53

   private void renderTranslucentObjects(int playerIndex, int z, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) {
      if (DebugOptions.instance.fboRenderChunk.renderTranslucentNonFloor.getValue()) {
         this.renderTranslucentOnly = true;
         FBORenderTrees.current = FBORenderTrees.alloc();
         FBORenderTrees.current.init();
         FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

         pzopt.RealTrees.begin(playerIndex); // pzopt: realTrees, the view's trees are drawn here (its first level's call)
         long pzoptTl = pzopt.GtAb.begin(); // pzopt: tileRecordParallel, section tl_pass
         if (pzopt.TileRecord.active()) { // pzopt: tileRecordParallel, each chunk recorded into its own list, spliced in this order
            pzopt.TileRecord.translucentPass(this, perPlayerData1.chunksWithTranslucentNonFloor, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt
         } else { // pzopt
         long pzoptT0 = System.nanoTime(); // pzopt: tileRecordParallel's stock-pass timer (tile record line)
         boolean pzoptX = pzopt.ExtractCheck.armed(); // pzopt: devExtractCheck, this frame's pass is recorded for the frame-packet rig
         if (pzoptX) pzopt.ExtractCheck.levelBegin(this, perPlayerData1.chunksWithTranslucentNonFloor, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt
         int pzoptXn = pzopt.ExtractAb.skipTranslucent() && !pzoptX ? 0 : perPlayerData1.chunksWithTranslucentNonFloor.size(); // pzopt: devGtAlternate extractSkipTranslucent, the oracle's "on" half draws no translucent tiles
         if (pzopt.LoopAb.B53 && !pzoptX && pzoptXn > 0 && pzopt.TranslucentIndex.knows(pzopt.TranslucentIndex.OBJECTS, perPlayerData1.chunksWithTranslucentNonFloor)) { // pzopt: loops=B53
            this.pzoptTranslucentChunks(perPlayerData1.chunksWithTranslucentNonFloor, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt: loops=B53
            pzoptXn = 0; // pzopt: loops=B53
         } // pzopt: loops=B53
         for (int i = 0; i < pzoptXn; i++) { // pzopt
            IsoChunk chunk = perPlayerData1.chunksWithTranslucentNonFloor.get(i);
            if (pzoptX) pzopt.ExtractCheck.unitBegin(chunk); // pzopt
            this.renderOneChunk_Translucent(chunk, playerIndex, z, floorRenderShader, wallRenderShader, currentTimeMillis);
            if (pzoptX) pzopt.ExtractCheck.unitEnd(); // pzopt
         }
         if (pzoptX) pzopt.ExtractCheck.levelEnd(this); // pzopt
         pzopt.TileRecord.stockPass(System.nanoTime() - pzoptT0); // pzopt
         } // pzopt
         pzopt.GtAb.end(pzopt.GtAb.S_TL_PASS, pzoptTl); // pzopt

         SpriteRenderer.instance.drawGeneric(FBORenderTrees.current);
      }
   }

   /** pzopt: tileRecordParallel, a recording thread's own copies of the pass's instance temporaries (null on any other thread). */
   private static final class PzoptCellScratch { // pzopt
      // (42.22: the per-thread TimSort went with PZArrayList; List.sort allocates its own) // pzopt
      final ArrayList<IsoGridSquare> tempSquares = new ArrayList<>(64); // pzopt
      final ColorInfo light = new ColorInfo(); // pzopt
      final ColorInfo floorCol = new ColorInfo(); // pzopt: tileRecordFloors / bakeRecordParallel, the floor draw's colour (defColorInfo is the game thread's)
   } // pzopt

   private FBORenderCell.PzoptCellScratch pzoptCellScratch() { // pzopt
      if (!pzopt.DrawRecorder.recording) { // pzopt
         return null; // pzopt
      } // pzopt
      pzopt.DrawRecorder r = pzopt.DrawRecorder.currentRecorder(); // pzopt
      if (r == null) { // pzopt
         return null; // pzopt
      } // pzopt
      if (r.cellScratch == null) { // pzopt
         r.cellScratch = new FBORenderCell.PzoptCellScratch(); // pzopt
      } // pzopt
      return (FBORenderCell.PzoptCellScratch)r.cellScratch; // pzopt
   } // pzopt


   /** pzopt: tileRecordParallel, renderTranslucentOnly as the calling thread sees it: true on a thread recording a translucent unit (the game thread flips the field for its own passes meanwhile). */
   public static boolean pzoptTranslucentOnly() { // pzopt
      pzopt.DrawRecorder r; // pzopt
      return pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null ? !r.bakeUnit : instance.renderTranslucentOnly; // pzopt: bakeRecordParallel, a bake unit's recorder sees the bake's mode
   } // pzopt

   /** pzopt: bakeRecordParallel, IsoSprite.seamFix2 as the calling thread sets it (a recording thread keeps its own). */
   private static void pzoptSetSeamFix2(Tiles t) { // pzopt
      pzopt.DrawRecorder r; // pzopt
      if (pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null) { // pzopt
         r.seamFix2 = t; // pzopt
      } else { // pzopt
         IsoSprite.seamFix2 = t; // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, renderAnimatedAttachments as the calling thread sees it (false while recording a translucent unit). */
   public static boolean pzoptAnimatedAttachments() { // pzopt
      return !(pzopt.DrawRecorder.recording && pzopt.DrawRecorder.currentRecorder() != null) && instance.renderAnimatedAttachments; // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, the highlight / outline / caching render modes as the calling thread sees them (off while recording a translucent unit). */
   public static boolean pzoptHighlightRendering() { // pzopt
      return !(pzopt.DrawRecorder.recording && pzopt.DrawRecorder.currentRecorder() != null) && FBORenderObjectHighlight.getInstance().isRendering(); // pzopt
   } // pzopt

   public static boolean pzoptGhostTileRendering() { // pzopt
      return !(pzopt.DrawRecorder.recording && pzopt.DrawRecorder.currentRecorder() != null) && FBORenderObjectHighlight.getInstance().isRenderingGhostTile(); // pzopt
   } // pzopt

   public static boolean pzoptOutlineRendering() { // pzopt
      return !(pzopt.DrawRecorder.recording && pzopt.DrawRecorder.currentRecorder() != null) && FBORenderObjectOutline.getInstance().isRendering(); // pzopt
   } // pzopt

   public static boolean pzoptCaching() { // pzopt
      pzopt.DrawRecorder r; // pzopt
      return pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null ? r.bakeUnit : FBORenderChunkManager.instance.isCaching(); // pzopt: bakeRecordParallel, a bake unit's recorder bakes
   } // pzopt

   /** pzopt: tileRecordParallel, lowestCutawayObjectN / W as the calling thread set them (a recording thread keeps its own). */
   private static void pzoptSetLowestCutaway(IsoObject n, IsoObject w) { // pzopt
      pzopt.DrawRecorder r; // pzopt
      if (pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null) { // pzopt
         r.lowestCutawayN = n; // pzopt
         r.lowestCutawayW = w; // pzopt
      } else { // pzopt
         lowestCutawayObjectN = n; // pzopt
         lowestCutawayObjectW = w; // pzopt
      } // pzopt
   } // pzopt

   public static IsoObject pzoptLowestCutawayN() { // pzopt
      pzopt.DrawRecorder r; // pzopt
      return pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null ? r.lowestCutawayN : lowestCutawayObjectN; // pzopt
   } // pzopt

   public static IsoObject pzoptLowestCutawayW() { // pzopt
      pzopt.DrawRecorder r; // pzopt
      return pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null ? r.lowestCutawayW : lowestCutawayObjectW; // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, renderWindowFrameOutline as the calling thread set it (a recording thread keeps its own). */
   public static boolean pzoptWindowFrameOutline() { // pzopt
      pzopt.DrawRecorder r; // pzopt
      return pzopt.DrawRecorder.recording && (r = pzopt.DrawRecorder.currentRecorder()) != null ? pzopt.TileRecord.windowFrameOutline(r) : instance.renderWindowFrameOutline; // pzopt
   } // pzopt

   private void pzoptSetWindowFrameOutline(boolean v) { // pzopt: tileRecordParallel
      if (pzopt.DrawRecorder.recording && pzopt.TileRecord.setWindowFrameOutline(v)) { // pzopt
         return; // pzopt
      } // pzopt
      this.renderWindowFrameOutline = v; // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, one unit of the translucent pass (the stock chunk loop's body). */
   public void pzoptRecordChunkTranslucent(IsoChunk c, int playerIndex, int zza, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) { // pzopt
      this.renderOneChunk_Translucent(c, playerIndex, zza, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt
   } // pzopt

   /** pzopt: tileRecordFloors, one unit of the translucent floor pass (the stock chunk loop's body). */
   public void pzoptRecordChunkTranslucentFloor(IsoChunk c, int playerIndex, int zza, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) { // pzopt
      this.renderOneChunk_TranslucentFloor(c, playerIndex, zza, floorRenderShader, wallRenderShader, currentTimeMillis); // pzopt
   } // pzopt

   /** pzopt: tileRecordFloors, whether the chunk has translucent floor squares at this level (else the stock call runs at its place in the splice). */
   public boolean pzoptTranslucentFloorWork(IsoChunk c, int playerIndex, int level) { // pzopt
      if (c == null || c.lightingNeverDone[playerIndex]) { // pzopt
         return false; // pzopt
      } // pzopt
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt
      return renderLevels.isOnScreen(level) && !renderLevels.getCachedSquares_TranslucentFloor(level).isEmpty(); // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, whether the chunk has anything to draw in this level's translucent pass (else the stock call, state entries only, runs at its place in the splice). */
   public boolean pzoptTranslucentWork(IsoChunk c, int playerIndex, int level) { // pzopt
      if (c == null || !c.IsOnScreen(true) || c.lightingNeverDone[playerIndex]) { // pzopt
         return false; // pzopt
      } // pzopt
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt
      return renderLevels.isOnScreen(level) // pzopt
         && renderLevels.getCachedSquares_TranslucentNonFloor(level).size() + renderLevels.getCachedSquares_Items(level).size() // pzopt
               + renderLevels.getCachedSquares_CutawayWindowFrames(level).size() != 0; // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, a square's items drawn by the game thread at their place in the spliced stream. */
   public void pzoptRenderItemsTranslucent(IsoGridSquare square, IsoGridSquare renderSquare) { // pzopt
      this.renderWorldInventoryObjects(square, renderSquare, false); // pzopt
   } // pzopt

   /** pzopt: tileRecordParallel, stock's tree flush before a non-tree object, at its place in the spliced stream. */
   public void pzoptFlushTrees() { // pzopt
      if (!FBORenderTrees.current.trees.isEmpty()) { // pzopt
         SpriteRenderer.instance.drawGeneric(FBORenderTrees.current); // pzopt
         FBORenderTrees.current = FBORenderTrees.alloc(); // pzopt
         FBORenderTrees.current.init(); // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: devDrawListCheck, the pending tree batch before the stock pass runs. */
   public FBORenderTrees pzoptTreesSnapshot() { // pzopt
      return FBORenderTrees.current; // pzopt
   } // pzopt

   public int pzoptTreesCount() { // pzopt: devDrawListCheck
      return FBORenderTrees.current.trees.size(); // pzopt
   } // pzopt

   /** pzopt: devDrawListCheck, the pending tree batch as it was before the rolled-back stock pass. */
   public void pzoptTreesRestore(FBORenderTrees trees, int count) { // pzopt
      FBORenderTrees.current = trees; // pzopt
      while (trees.trees.size() > count) { // pzopt
         trees.trees.remove(trees.trees.size() - 1); // pzopt
      } // pzopt
   } // pzopt

   private void renderOneChunk_Translucent(IsoChunk c, int playerIndex, int zza, Shader floorRenderShader, Shader wallRenderShader, long currentTimeMillis) {
      if (c != null && c.IsOnScreen(true)) {
         if (!c.lightingNeverDone[playerIndex]) {
            IndieGL.enableDepthTest();
            IndieGL.glDepthFunc(515);
            IndieGL.glDepthMask(false);
            this.renderOneLevel_Translucent(playerIndex, c, zza);
            IndieGL.glDepthMask(false);
            IndieGL.glDepthFunc(519);
         }
      }
   }

   private void renderOneLevel_Translucent(int playerIndex, IsoChunk c, int level) {
      FBORenderLevels renderLevels = c.getRenderLevels(playerIndex);
      if (renderLevels.isOnScreen(level)) {
         ChunkLevelData levelData = c.getCutawayDataForLevel(level);
         List<IsoGridSquare> squaresObjects = renderLevels.getCachedSquares_TranslucentNonFloor(level);
         List<IsoGridSquare> squaresCutawayOutlines = renderLevels.getCachedSquares_CutawayWindowFrames(level);
         List<IsoGridSquare> squaresItems = renderLevels.getCachedSquares_Items(level);
         if (squaresObjects.size() + squaresItems.size() + squaresCutawayOutlines.size() != 0) {
            FBORenderCell.PzoptCellScratch pzoptCs = this.pzoptCellScratch(); // pzopt: tileRecordParallel, a recording thread sorts in its own list
            ArrayList<IsoGridSquare> sorted = pzoptCs == null ? this.tempSquares : pzoptCs.tempSquares; // pzopt
            boolean pzoptOrder = pzopt.TranslucentOrder.enabled(); // pzopt: translucentOrderCache
            boolean pzoptHeld = pzopt.RealTrees.holding(); // pzopt: plantHold, squares with nothing but plants on them are left out
            if (pzoptHeld && pzopt.TranslucentOrder.rest(c, playerIndex, level, squaresItems, squaresCutawayOutlines, squaresObjects, sorted)) { // pzopt: plantHold
            } else // pzopt
            if (!pzoptOrder || !pzopt.TranslucentOrder.reuse(c, playerIndex, level, squaresItems, squaresCutawayOutlines, squaresObjects, sorted)) { // pzopt: the kept order when the three lists are unchanged
            sorted.clear();
            ProfileArea i = GameProfiler.getInstance().profile("Sort");

            try {
               PZArrayUtil.addAll(sorted, squaresItems);

               for (int ix = 0; ix < squaresCutawayOutlines.size(); ix++) {
                  IsoGridSquare square = squaresCutawayOutlines.get(ix);
                  if (!sorted.contains(square)) {
                     sorted.add(square);
                  }
               }

               for (int ix = 0; ix < squaresObjects.size(); ix++) {
                  IsoGridSquare square = squaresObjects.get(ix);
                  if (!sorted.contains(square)) {
                     sorted.add(square);
                  }
               }
            } catch (Throwable var14) {
               if (i != null) {
                  try {
                     i.close();
                  } catch (Throwable var13) {
                     var14.addSuppressed(var13);
                  }
               }

               throw var14;
            }

            if (i != null) {
               i.close();
            }

            int worldRight = IsoWorld.instance.getMetaGrid().getMaxX() * 256;
            sorted.sort(Comparator.comparingInt(o -> o.x + o.y * worldRight)); // pzopt: tileRecordParallel, List.sort keeps no shared scratch (42.22 dropped the TimSort)
            if (pzoptOrder) { // pzopt: translucentOrderCache
               pzopt.TranslucentOrder.store(c, playerIndex, level, squaresItems, squaresCutawayOutlines, squaresObjects, sorted); // pzopt
            } // pzopt
            } // pzopt: translucentOrderCache
            if (pzoptHeld) pzopt.TranslucentOrder.keepRest(c, playerIndex, level, squaresItems, squaresCutawayOutlines, squaresObjects, sorted); // pzopt: plantHold

            if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_LISTED, sorted.size()); // pzopt: devVisCensus
            for (int ix = 0; ix < sorted.size(); ix++) {
               IsoGridSquare square = (IsoGridSquare)sorted.get(ix);
               if (square.z == level && levelData.shouldRenderSquare(playerIndex, square) && square.IsOnScreen()) {
                  if (pzopt.VisCensus.SCAN) pzopt.VisCensus.count(pzopt.VisCensus.C_TL_PASSED, 1L); // pzopt: devVisCensus
                  if (pzopt.EntCull.CENSUS) pzopt.EntCull.square(square, playerIndex, 0); // pzopt: devEntCullCensus (mc-entcull), the per-frame squares by sight
                  this.renderTranslucent(square);
                  if (DebugOptions.instance.fboRenderChunk.itemsInChunkTexture.getValue() && !square.getWorldObjects().isEmpty()) {
                     if (pzopt.EntCull.CENSUS) pzopt.EntCull.square(square, playerIndex, 1); // pzopt: devEntCullCensus, its world items
                     if (square.chunk == c) {
                        if (!pzopt.DrawRecorder.recording || !pzopt.TileRecord.deferItems(square, square)) // pzopt: tileRecordParallel, items are drawn by the game thread
                        this.renderWorldInventoryObjects(square, square, false);
                     } else {
                        IsoGridSquare renderSquare = c.getGridSquare(0, 0, square.z);
                        if (!pzopt.DrawRecorder.recording || !pzopt.TileRecord.deferItems(square, renderSquare)) // pzopt
                        this.renderWorldInventoryObjects(square, renderSquare, false);
                     }
                  }

                  this.renderTranslucentSE(square);
                  this.pzoptSetWindowFrameOutline(true); // pzopt: tileRecordParallel, a recording thread keeps the flag in its recorder
                  this.renderCutawayOutline(square, false);
                  this.pzoptSetWindowFrameOutline(false); // pzopt
               }
            }
         }
      }
   }

   private void renderCorpseShadows(int playerIndex) {
      if (DebugOptions.instance.terrain.renderTiles.shadows.getValue()) {
         if (Core.getInstance().getOptionCorpseShadows()) {
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

            ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.corpses(playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L23, the chunks with a square for this pass
            for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L23
               IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L23
               FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);

               for (int z = chunk.minLevel; z <= chunk.maxLevel; z++) {
                  if (renderLevels.isOnScreen(z) && z == renderLevels.getMinLevel(z)) {
                     List<IsoGridSquare> squares = renderLevels.getCachedSquares_Corpses(z);

                     for (int j = 0; j < squares.size(); j++) {
                        IsoGridSquare square = squares.get(j);
                        int pzoptVis = pzopt.VisCull.squareBegin(square, pzopt.VisCull.WALK_SHADOWS); // pzopt: visSquareCull, a square wholly outside the view (this walk tests the chunk level only)
                        if (pzoptVis == 1) continue; // pzopt

                        for (int k = 0; k < square.getStaticMovingObjects().size(); k++) {
                           if (square.getStaticMovingObjects().get(k) instanceof IsoDeadBody deadBody && !square.HasStairs()) {
                              if (pzopt.EntCull.CENSUS) pzopt.EntCull.corpseShadow(deadBody, square); // pzopt: devEntCullCensus (mc-entcull)
                              deadBody.renderShadow();
                           }
                        }
                        if (pzoptVis == 2) pzopt.VisCull.checkEnd("corpse shadow", square); // pzopt: devVisCheck
                     }
                  }
               }
            }
            for (int pzoptI = pzopt.LimbGround.count() - 1; pzoptI >= 0; pzoptI--) { // pzopt: ragdollLimbs
               if (this.shouldRenderSquare(pzopt.LimbGround.square(pzoptI))) { pzopt.LimbGround.shadow(pzoptI); } // pzopt
            } // pzopt
         }
      }
   }

   private void checkMannequinRenderDirection(int playerIndex) {
      for (int i = 0; i < this.mannequinList.size(); i++) {
         IsoMannequin mannequin = this.mannequinList.get(i);
         if (mannequin.getObjectIndex() == -1) {
            this.mannequinList.remove(i--);
         } else {
            mannequin.checkRenderDirection(playerIndex);
         }
      }
   }

   private void renderMannequinShadows(int playerIndex) {
      for (int i = 0; i < this.mannequinList.size(); i++) {
         IsoMannequin mannequin = this.mannequinList.get(i);
         if (mannequin.getObjectIndex() == -1) {
            this.mannequinList.remove(i--);
         } else if (this.shouldRenderSquare(mannequin.getSquare())) {
            mannequin.renderShadow(mannequin.getX() + 0.5F, mannequin.getY() + 0.5F, mannequin.getZ());
            if (mannequin.shouldRenderEachFrame()) {
               ColorInfo lightInfo = mannequin.getSquare().getLightInfo(playerIndex);
               mannequin.render(mannequin.getX(), mannequin.getY(), mannequin.getZ(), lightInfo, true, false, null);
            }
         }
      }
   }

   private void renderOpaqueObjectsEvent(int playerIndex) {
      int buildX;
      int buildY;
      int buildZ;
      if (JoypadManager.instance.getFromPlayer(playerIndex) == null) {
         if (UIManager.getPickedTile() == null) {
            return;
         }

         buildX = PZMath.fastfloor(UIManager.getPickedTile().x);
         buildY = PZMath.fastfloor(UIManager.getPickedTile().y);
         buildZ = PZMath.fastfloor(IsoCamera.frameState.camCharacterZ);
      } else {
         buildX = PZMath.fastfloor(IsoCamera.frameState.camCharacterX);
         buildY = PZMath.fastfloor(IsoCamera.frameState.camCharacterY);
         buildZ = PZMath.fastfloor(IsoCamera.frameState.camCharacterZ);
      }

      if (IsoWorld.instance.isValidSquare(buildX, buildY, buildZ)) {
         IsoGridSquare square = this.cell.getGridSquare(buildX, buildY, buildZ);
         LuaEventManager.triggerEvent("RenderOpaqueObjectsInWorld", playerIndex, buildX, buildY, buildZ, square);
      }
   }

   private void renderPlayers(int playerIndex) {
      if (!GameClient.client) {
         for (int i = 0; i < IsoPlayer.numPlayers; i++) {
            IsoPlayer player = IsoPlayer.players[i];
            if (player != null) {
               this.renderPlayer(playerIndex, player);
            }
         }
      } else {
         for (IsoPlayer player : GameClient.IDToPlayerMap.values()) {
            this.renderPlayer(playerIndex, player);
         }
      }
   }

   private void renderPlayer(int playerIndex, IsoPlayer player) {
      if (this.cell.getObjectList().contains(player)) {
         if (player.getCurrentSquare() != null) {
            if (player.isOnScreen()) {
               if (player.getCurrentSquare().getLightInfo(playerIndex) != null) {
                  if (FBORenderCutaways.getInstance().shouldRenderBuildingSquare(playerIndex, player.getCurrentSquare())) {
                     if (DebugOptions.instance.terrain.renderTiles.shadows.getValue()) {
                        pzopt.CapsuleShadow.add(player); // pzopt: sunShadows, the player's body in this frame's capsule shadow pass
                        pzopt.Ssr.addMoving(player); // pzopt: reflections, the player near water in the frame's moving scatter
                        player.renderShadow(player.getX(), player.getY(), player.getZ());
                        pzopt.CapsuleShadow.stockShadowDone(); // pzopt: sunShadows, the stock blob's fade was for this caster only
                     }

                     player.render(
                        player.getX(), player.getY(), player.getZ(), player.getCurrentSquare().getLightInfo(IsoPlayer.getPlayerIndex()), true, false, null
                     );
                     this.debugChunkStateRenderPlayer(player);
                  }
               }
            }
         }
      }
   }

   private void renderMovingObjects() {
      this.renderTranslucentOnly = true;

      long pzoptT0 = pzopt.CharRecord.now(); // pzopt: devCharDrawTiming
      java.util.ArrayList<IsoMovingObject> pzoptOnScreen = pzopt.CharDraw.enabled() ? pzopt.CharDraw.join(IsoWorld.instance.getCell().getObjectList(), this) : null;
      if (pzoptOnScreen != null) {
         // pzopt: charDrawPrep. The walk of the cell's objects (CharDraw.walk / start) kept the on-screen ones in the stock
         // order and handed the zombies about to be drawn to the executor; join waited for the tail of that, and the loop
         // below is the stock per-object chain over the on-screen list, finding the data ready in TextureDraw.drawModel.
         int pzoptPlayerIndex = IsoCamera.frameState.playerIndex;
         if (pzopt.VisCensus.SCAN) { pzopt.VisCensus.count(pzopt.VisCensus.C_MOVING_LIST, IsoWorld.instance.getCell().getObjectList().size()); pzopt.VisCensus.count(pzopt.VisCensus.C_MOVING_ON, pzoptOnScreen.size()); } // pzopt: devVisCensus
         pzopt.RenderPrep.join(); // pzopt: renderPrepParallel, the tail of the workers' per-character reads
         boolean pzoptTiming = pzopt.CharRecord.TIMING > 0; // pzopt: devCharDrawTiming
         if (pzoptTiming) { // pzopt: devCharDrawTiming
            pzopt.CharRecord.devJoin(System.nanoTime() - pzoptT0); // pzopt
         } // pzopt

         boolean pzoptSkipZombies = pzopt.CharRecord.skipZombies(); // pzopt: devCharDrawSkip (dev oracle)
         for (int i = 0; i < pzoptOnScreen.size(); i++) {
            pzopt.RenderPrep.at(i); // pzopt: renderPrepParallel, the slot the passes read for this object
            if (pzoptSkipZombies && pzoptOnScreen.get(i).getClass() == IsoZombie.class) { // pzopt: devCharDrawSkip
               continue; // pzopt
            } // pzopt
            if (pzoptTiming) { // pzopt: devCharDrawTiming, the object timed and classified
               long pzoptTo = System.nanoTime(); // pzopt
               int pzoptEo = pzopt.CharRecord.entries(); // pzopt
               this.pzoptRenderOnScreenObject(pzoptOnScreen.get(i), pzoptPlayerIndex); // pzopt
               pzopt.CharRecord.devObject(pzoptOnScreen.get(i), pzoptTo, pzoptEo); // pzopt
               continue; // pzopt
            } // pzopt
            this.pzoptRenderOnScreenObject(pzoptOnScreen.get(i), pzoptPlayerIndex); // the list already passed the three leading tests
         }

         java.util.ArrayList<IsoZombie> pzoptEcLeft = pzopt.CharDraw.leftOutForCheck(); // pzopt: devUnseenNoDrawCheck (mc-entcull), the zombies unseenNoDraw kept out of the list
         if (pzoptEcLeft != null) { // pzopt: the stock per-object path for each; anything it writes is counted as a difference
            pzopt.EntCull.checkFrame(); // pzopt
            for (int i = 0; i < pzoptEcLeft.size(); i++) { // pzopt
               pzopt.EntCull.checkBefore(pzoptEcLeft.get(i)); // pzopt
               this.pzoptRenderOnScreenObject(pzoptEcLeft.get(i), pzoptPlayerIndex); // pzopt
               pzopt.EntCull.checkAfter(pzoptEcLeft.get(i)); // pzopt
            } // pzopt
         } // pzopt
         long pzoptTf = pzopt.CharRecord.now(); // pzopt: devCharDrawTiming
         pzopt.RenderPrep.finish(); // pzopt: renderPrepParallel
         pzopt.CharDraw.finish();
         if (pzoptTiming) { // pzopt: devCharDrawTiming
            pzopt.CharRecord.devFinish(System.nanoTime() - pzoptTf); // pzopt
         } // pzopt
      } else {
         pzopt.RenderPrep.join(); // pzopt: renderPrepParallel, a batch started for a list this frame does not use: nothing is served
         pzopt.RenderPrep.finish(); // pzopt: renderPrepParallel
         for (IsoMovingObject isoMovingObject : IsoWorld.instance.getCell().getObjectList()) {
            this.renderMovingObject(isoMovingObject);
         }
      }

      this.renderTranslucentOnly = false;
      SpriteRenderer.instance.renderQueued();
   }

   /**
    * pzopt: charDrawPrep. IsoGameCharacter.renderShadow returns without drawing for a scene-culled character that has
    * no active model and is not a fake-dead zombie (every earlier test in it returns too); most of a horde on screen is
    * such zombies, drawn as atlas sprites, so their call is skipped.
    */
   private static boolean pzoptShadowIsNoOp(IsoGameCharacter chr) {
      return pzopt.CharDraw.enabled()
         && chr.isSceneCulled()
         && !chr.hasActiveModel()
         && !(chr instanceof IsoZombie && chr.getCurrentState() == zombie.ai.states.FakeDeadZombieState.instance());
   }

   /** pzopt: charDrawPrep, the moving-object visibility test for pzopt.CharDraw's pre-pass. */
   public boolean pzoptShouldRenderSquare(IsoGridSquare square) {
      return this.shouldRenderSquare(square);
   }

   private void renderMovingObject(IsoMovingObject isoMovingObject) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      if (isoMovingObject.getClass() != IsoPlayer.class) {
         if (isoMovingObject.getCurrentSquare() != null) {
            if (isoMovingObject.isOnScreen()) {
               this.pzoptRenderOnScreenObject(isoMovingObject, playerIndex);
            }
         }
      }
   }

   /**
    * pzopt: charDrawPrep. The rest of renderMovingObject for an object known to be on screen with a square and not a
    * player (the pre-pass's on-screen list, built from those three tests in this frame; nothing changes them during the
    * render). Stock's body from the light-info test on.
    */

   private void pzoptBr57_pzoptRenderOnScreenObject(IsoMovingObject isoMovingObject, int playerIndex) { // pzopt: B57, the kind asked once
      IsoGridSquare square = isoMovingObject.getCurrentSquare(); // pzopt
      if (pzopt.ExtractCheck.armed()) pzopt.ExtractCheck.mover(isoMovingObject, playerIndex); // pzopt: devExtractCheck, the moving objects frame N drew
      pzopt.Ssr.addMoving(isoMovingObject); // pzopt: reflections, a moving object near water joins the frame's moving scatter
      // pzopt: charDrawPrep. A zombie whose draw data the pre-pass built passed these two square tests on the game
      // thread this frame already (CharDraw.start, nothing changed them since), so they are not asked again. // pzopt
      boolean pzoptBr57Z = isoMovingObject.getClass() == IsoZombie.class; // pzopt: B57
      boolean pzoptPrepared = pzoptBr57Z // pzopt
         && pzopt.CharDraw.isPrepared(((IsoZombie)isoMovingObject).legsSprite == null ? null : ((IsoZombie)isoMovingObject).legsSprite.modelSlot); // pzopt
      if (pzoptPrepared || square.getLightInfo(playerIndex) != null) { // pzopt
         if (pzoptPrepared || this.shouldRenderSquare(square)) { // pzopt
            if (DebugOptions.instance.terrain.renderTiles.shadows.getValue()) { // pzopt
               IsoGameCharacter chr = isoMovingObject instanceof IsoGameCharacter pzoptBr57C ? pzoptBr57C : null; // pzopt: B57, Type.tryCastTo is Class.isInstance
               if (chr != null && !pzoptShadowIsNoOp(chr)) { // pzopt: charDrawPrep, the culled atlas zombies' call returns before drawing
                  pzopt.CapsuleShadow.add(chr); // pzopt: sunShadows, this character's body in the frame's capsule shadow pass
                  long pzoptTs = pzopt.CharRecord.now(); // pzopt: devCharDrawTiming
                  int pzoptEs = pzopt.CharRecord.TIMING > 0 ? pzopt.CharRecord.entries() : 0; // pzopt: devCharDrawTiming
                  chr.renderShadow(isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ()); // pzopt
                  if (pzopt.CharRecord.TIMING > 0) { // pzopt: devCharDrawTiming
                     pzopt.CharRecord.devShadow(pzoptTs, pzoptEs); // pzopt
                  } // pzopt
                  pzopt.CapsuleShadow.stockShadowDone(); // pzopt: sunShadows, the stock blob's fade was for this caster only
               } else if (chr != null) { // pzopt: sunShadows, an atlas zombie (no model, no stock shadow): one upright capsule
                  pzopt.CapsuleShadow.addAtlas(chr); // pzopt
               } // pzopt

               if (chr == null && isoMovingObject instanceof BaseVehicle vehicle) { // pzopt: B57, a character is never a vehicle
                  pzopt.CapsuleShadow.addVehicle(vehicle); // pzopt: sunShadows, the vehicle's body in the frame's capsule shadow pass
                  vehicle.renderShadow(); // pzopt
                  pzopt.CapsuleShadow.stockShadowDone(); // pzopt: sunShadows, the stock shadow's fade was for this vehicle only
               } // pzopt
            } // pzopt

            // pzopt: zombieAtlasFast. A culled zombie drawn as an atlas sprite, or a zombie whose model draw data the
            // pre-pass built, takes the flat copy of its render chain (IsoZombie.pzoptRenderFlat); false = neither // pzopt
            // case, the stock virtual chain below runs. // pzopt
            if (pzoptBr57Z // pzopt: B57
               && ((IsoZombie)isoMovingObject).pzoptRenderFlat(isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ(), square.getLightInfo(playerIndex))) { // pzopt
               if (pzopt.CharRecord.TIMING > 0) pzopt.CharRecord.devPath = 1; // pzopt: devCharDrawTiming, the flat path drew it (a static final: folded away when off)
               return; // pzopt
            } // pzopt

            if (pzopt.CharRecord.TIMING > 0) pzopt.CharRecord.devPath = 2; // pzopt: devCharDrawTiming, the stock chain
            isoMovingObject.render( // pzopt
               isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ(), square.getLightInfo(playerIndex), true, false, null // pzopt
            ); // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void pzoptRenderOnScreenObject(IsoMovingObject isoMovingObject, int playerIndex) {
      IsoGridSquare square = isoMovingObject.getCurrentSquare();
      if (pzopt.ExtractCheck.armed()) pzopt.ExtractCheck.mover(isoMovingObject, playerIndex); // pzopt: devExtractCheck, the moving objects frame N drew
      pzopt.Ssr.addMoving(isoMovingObject); // pzopt: reflections, a moving object near water joins the frame's moving scatter
      // pzopt: charDrawPrep. A zombie whose draw data the pre-pass built passed these two square tests on the game
      // thread this frame already (CharDraw.start, nothing changed them since), so they are not asked again.
      boolean pzoptPrepared = isoMovingObject.getClass() == IsoZombie.class
         && pzopt.CharDraw.isPrepared(((IsoZombie)isoMovingObject).legsSprite == null ? null : ((IsoZombie)isoMovingObject).legsSprite.modelSlot);
      if (pzoptPrepared || square.getLightInfo(playerIndex) != null) {
         if (pzoptPrepared || this.shouldRenderSquare(square)) {
            if (DebugOptions.instance.terrain.renderTiles.shadows.getValue()) {
               IsoGameCharacter chr = (IsoGameCharacter)Type.tryCastTo(isoMovingObject, IsoGameCharacter.class);
               if (chr != null && !pzoptShadowIsNoOp(chr)) { // pzopt: charDrawPrep, the culled atlas zombies' call returns before drawing
                  pzopt.CapsuleShadow.add(chr); // pzopt: sunShadows, this character's body in the frame's capsule shadow pass
                  long pzoptTs = pzopt.CharRecord.now(); // pzopt: devCharDrawTiming
                  int pzoptEs = pzopt.CharRecord.TIMING > 0 ? pzopt.CharRecord.entries() : 0; // pzopt: devCharDrawTiming
                  chr.renderShadow(isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ());
                  if (pzopt.CharRecord.TIMING > 0) { // pzopt: devCharDrawTiming
                     pzopt.CharRecord.devShadow(pzoptTs, pzoptEs); // pzopt
                  } // pzopt
                  pzopt.CapsuleShadow.stockShadowDone(); // pzopt: sunShadows, the stock blob's fade was for this caster only
               } else if (chr != null) { // pzopt: sunShadows, an atlas zombie (no model, no stock shadow): one upright capsule
                  pzopt.CapsuleShadow.addAtlas(chr); // pzopt
               }

               if (isoMovingObject instanceof BaseVehicle vehicle) {
                  pzopt.CapsuleShadow.addVehicle(vehicle); // pzopt: sunShadows, the vehicle's body in the frame's capsule shadow pass
                  vehicle.renderShadow();
                  pzopt.CapsuleShadow.stockShadowDone(); // pzopt: sunShadows, the stock shadow's fade was for this vehicle only
               }
            }

            // pzopt: zombieAtlasFast. A culled zombie drawn as an atlas sprite, or a zombie whose model draw data the
            // pre-pass built, takes the flat copy of its render chain (IsoZombie.pzoptRenderFlat); false = neither
            // case, the stock virtual chain below runs.
            if (isoMovingObject.getClass() == IsoZombie.class
               && ((IsoZombie)isoMovingObject).pzoptRenderFlat(isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ(), square.getLightInfo(playerIndex))) {
               if (pzopt.CharRecord.TIMING > 0) pzopt.CharRecord.devPath = 1; // pzopt: devCharDrawTiming, the flat path drew it (a static final: folded away when off)
               return;
            }

            if (pzopt.CharRecord.TIMING > 0) pzopt.CharRecord.devPath = 2; // pzopt: devCharDrawTiming, the stock chain
            isoMovingObject.render(
               isoMovingObject.getX(), isoMovingObject.getY(), isoMovingObject.getZ(), square.getLightInfo(playerIndex), true, false, null
            );
         }
      }
   }

   private boolean pzoptWaterOnly; // pzopt: HDR glint-only pass: renderWater draws the water shader only

   private void pzoptBr58_renderWater(int playerIndex) { // pzopt: B58, IsoWater's shader switch read once a pass (getWater() is still asked in the same order: it builds the geometry lazily)
      if (DebugOptions.instance.weather.waterPuddles.getValue() // pzopt
         && DebugOptions.instance.terrain.renderTiles.water.getValue() // pzopt
         && DebugOptions.instance.terrain.renderTiles.waterBody.getValue()) { // pzopt
         if (!(IsoCamera.frameState.camCharacterZ < 0.0F)) { // pzopt
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
            IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex]; // pzopt
            boolean pzoptBr58Shader = IsoWater.getInstance().getShaderEnable(); // pzopt: B58
            int maxZ = chunkMap.maxHeight; // pzopt

            for (int z = 0; z <= maxZ; z++) { // pzopt
               this.waterSquares.clear(); // pzopt
               this.waterAttachSquares.clear(); // pzopt
               this.fishSplashSquares.clear(); // pzopt

               ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.WATER, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
               for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
                  IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
                  if (z >= chunk.minLevel && z <= chunk.maxLevel) { // pzopt
                     FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex); // pzopt
                     if (renderLevels.isOnScreen(z)) { // pzopt
                        List<IsoGridSquare> squares = renderLevels.getCachedSquares_Water(z); // pzopt
                        int j = 0; // pzopt

                        for (int n = squares.size(); j < n; j++) { // pzopt
                           IsoGridSquare square = squares.get(j); // pzopt
                           if (square.IsOnScreen() && square.getZ() == z) { // pzopt
                              IsoObject floor = square.getFloor(); // pzopt
                              if (floor == null || floor.getRenderInfo(playerIndex).layer != ObjectRenderLayer.TranslucentFloor) { // pzopt
                                 if (pzoptBr58Shader && square.getWater() != null && square.getWater().isValid()) { // pzopt
                                    this.waterSquares.add(square); // pzopt
                                 } // pzopt

                                 if (square.shouldRenderFishSplash(playerIndex)) { // pzopt
                                    this.fishSplashSquares.add(square); // pzopt
                                 } // pzopt
                              } // pzopt
                           } // pzopt
                        } // pzopt

                        squares = renderLevels.getCachedSquares_WaterAttach(z); // pzopt
                        j = 0; // pzopt

                        for (int n = squares.size(); j < n; j++) { // pzopt
                           IsoGridSquare square = squares.get(j); // pzopt
                           if (square.IsOnScreen() && pzoptBr58Shader && square.getWater() != null && square.getWater().isValid()) { // pzopt
                              this.waterAttachSquares.add(square); // pzopt
                           } // pzopt
                        } // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt

               if (!this.waterSquares.isEmpty()) { // pzopt
                  IsoWater.getInstance().render(this.waterSquares, z); // pzopt
                  if (DebugOptions.instance.fboRenderChunk.renderWaterFlow.getValue() && !this.pzoptWaterOnly) { // pzopt: HDR glint-only pass
                     this.renderWaterFlow(this.waterSquares); // pzopt
                  } // pzopt
               } // pzopt

               for (int i = 0; i < (this.pzoptWaterOnly ? 0 : this.waterAttachSquares.size()); i++) { // pzopt: HDR glint-only pass draws no sprites
                  IsoGridSquare square = this.waterAttachSquares.get(i); // pzopt
                  List<IsoObject> objects = square.getObjects(); // pzopt
                  int size = objects.size(); // pzopt

                  for (int j = 0; j < size; j++) { // pzopt
                     IsoObject object = objects.get(j); // pzopt
                     if (object != null // pzopt
                        && object.getRenderInfo(playerIndex).layer == ObjectRenderLayer.None // pzopt
                        && object.getAttachedAnimSprite() != null // pzopt
                        && !object.getAttachedAnimSprite().isEmpty()) { // pzopt
                        this.renderTranslucentOnly = true; // pzopt
                        object.renderAttachedAndOverlaySprites( // pzopt
                           object.getForwardIsoDirection(), square.x, square.y, square.z, square.getLightInfo(playerIndex), true, false, null, null // pzopt
                        ); // pzopt
                        this.renderTranslucentOnly = false; // pzopt
                     } // pzopt
                  } // pzopt
               } // pzopt

               if (!this.fishSplashSquares.isEmpty() && !this.pzoptWaterOnly) { // pzopt: HDR glint-only pass draws no sprites
                  this.renderFishSplashes(playerIndex, this.fishSplashSquares); // pzopt
               } // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   private void renderWater(int playerIndex) {
      if (DebugOptions.instance.weather.waterPuddles.getValue()
         && DebugOptions.instance.terrain.renderTiles.water.getValue()
         && DebugOptions.instance.terrain.renderTiles.waterBody.getValue()) {
         if (!(IsoCamera.frameState.camCharacterZ < 0.0F)) {
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
            IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];
            int maxZ = chunkMap.maxHeight;

            for (int z = 0; z <= maxZ; z++) {
               this.waterSquares.clear();
               this.waterAttachSquares.clear();
               this.fishSplashSquares.clear();

               ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.WATER, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
               for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
                  IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
                  if (z >= chunk.minLevel && z <= chunk.maxLevel) {
                     FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                     if (renderLevels.isOnScreen(z)) {
                        List<IsoGridSquare> squares = renderLevels.getCachedSquares_Water(z);
                        int j = 0;

                        for (int n = squares.size(); j < n; j++) {
                           IsoGridSquare square = squares.get(j);
                           if (square.IsOnScreen() && square.getZ() == z) {
                              IsoObject floor = square.getFloor();
                              if (floor == null || floor.getRenderInfo(playerIndex).layer != ObjectRenderLayer.TranslucentFloor) {
                                 if (IsoWater.getInstance().getShaderEnable() && square.getWater() != null && square.getWater().isValid()) {
                                    this.waterSquares.add(square);
                                 }

                                 if (square.shouldRenderFishSplash(playerIndex)) {
                                    this.fishSplashSquares.add(square);
                                 }
                              }
                           }
                        }

                        squares = renderLevels.getCachedSquares_WaterAttach(z);
                        j = 0;

                        for (int n = squares.size(); j < n; j++) {
                           IsoGridSquare square = squares.get(j);
                           if (square.IsOnScreen() && IsoWater.getInstance().getShaderEnable() && square.getWater() != null && square.getWater().isValid()) {
                              this.waterAttachSquares.add(square);
                           }
                        }
                     }
                  }
               }

               if (!this.waterSquares.isEmpty()) {
                  IsoWater.getInstance().render(this.waterSquares, z);
                  if (DebugOptions.instance.fboRenderChunk.renderWaterFlow.getValue() && !this.pzoptWaterOnly) { // pzopt: HDR glint-only pass
                     this.renderWaterFlow(this.waterSquares);
                  }
               }

               for (int i = 0; i < (this.pzoptWaterOnly ? 0 : this.waterAttachSquares.size()); i++) { // pzopt: HDR glint-only pass draws no sprites
                  IsoGridSquare square = this.waterAttachSquares.get(i);
                  List<IsoObject> objects = square.getObjects();
                  int size = objects.size();

                  for (int j = 0; j < size; j++) {
                     IsoObject object = objects.get(j);
                     if (object != null
                        && object.getRenderInfo(playerIndex).layer == ObjectRenderLayer.None
                        && object.getAttachedAnimSprite() != null
                        && !object.getAttachedAnimSprite().isEmpty()) {
                        this.renderTranslucentOnly = true;
                        object.renderAttachedAndOverlaySprites(
                           object.getForwardIsoDirection(), square.x, square.y, square.z, square.getLightInfo(playerIndex), true, false, null, null
                        );
                        this.renderTranslucentOnly = false;
                     }
                  }
               }

               if (!this.fishSplashSquares.isEmpty() && !this.pzoptWaterOnly) { // pzopt: HDR glint-only pass draws no sprites
                  this.renderFishSplashes(playerIndex, this.fishSplashSquares);
               }
            }
         }
      }
   }

   private void renderWaterFlow(List<IsoGridSquare> waterSquares) {
      for (int i = 0; i < waterSquares.size(); i++) {
         IsoGridSquare square = waterSquares.get(i);
         IsoWaterGeometry water = square.getWater();
         float flow = (float) Math.PI - (water.getFlow() - (float) (Math.PI / 4));
         float speed = water.getSpeed();
         LineDrawer.DrawIsoLine(
            square.x + 0.5F,
            square.y + 0.5F,
            square.z,
            square.x + 0.5F + (float)Math.cos(flow) * speed,
            square.y + 0.5F + (float)Math.sin(flow) * speed,
            square.z,
            1.0F,
            1.0F,
            1.0F,
            1.0F,
            1
         );
      }
   }

   private void renderWaterShore(int playerIndex) {
      if (DebugOptions.instance.weather.waterPuddles.getValue()
         && DebugOptions.instance.terrain.renderTiles.water.getValue()
         && DebugOptions.instance.terrain.renderTiles.waterShore.getValue()) {
         if (IsoWater.getInstance().getShaderEnable()) {
            if (!(IsoCamera.frameState.camCharacterZ < 0.0F)) {
               FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
               IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];
               int maxZ = chunkMap.maxHeight;

               for (int z = 0; z <= maxZ; z++) {
                  this.waterSquares.clear();
                  this.waterAttachSquares.clear();

                  ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.SHORE, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
                  for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
                     IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
                     if (z >= chunk.minLevel && z <= chunk.maxLevel) {
                        FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                        if (renderLevels.isOnScreen(z)) {
                           List<IsoGridSquare> squares = renderLevels.getCachedSquares_WaterShore(z);
                           int j = 0;

                           for (int n = squares.size(); j < n; j++) {
                              IsoGridSquare square = squares.get(j);
                              if (square.getZ() == z && square.IsOnScreen() && square.getWater() != null && square.getWater().isbShore()) {
                                 this.waterSquares.add(square);
                                 this.waterAttachSquares.add(square);
                              }
                           }
                        }
                     }
                  }

                  if (!this.waterSquares.isEmpty()) {
                     IsoWater.getInstance().renderShore(this.waterSquares, z);
                  }

                  for (int i = 0; i < this.waterAttachSquares.size(); i++) {
                     IsoGridSquare square = this.waterAttachSquares.get(i);
                     List<IsoObject> objects = square.getObjects();
                     int size = objects.size();

                     for (int j = 0; j < size; j++) {
                        IsoObject object = objects.get(j);
                        if (object != null
                           && object.getRenderInfo(playerIndex).layer == ObjectRenderLayer.None
                           && object.getAttachedAnimSprite() != null
                           && !object.getAttachedAnimSprite().isEmpty()) {
                           this.renderTranslucentOnly = true;
                           object.renderAttachedAndOverlaySprites(
                              object.getForwardIsoDirection(), square.x, square.y, square.z, square.getLightInfo(playerIndex), true, false, null, null
                           );
                           this.renderTranslucentOnly = false;
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private void renderPuddles(int playerIndex) {
      if (pzopt.Liquid.replacesPuddles()) { if (IsoPuddles.getInstance().shouldRenderPuddles()) pzopt.PuddleCache.beyond(playerIndex, this.perPlayerData[playerIndex].onScreenChunks); return; } // pzopt: liquidGround, the simulated water in their place, the game's puddles beyond it
      if (IsoPuddles.getInstance().shouldRenderPuddles()) {
         if (!FBORenderSnow.getInstance().isSnowAnywhere()) {
            pzopt.Ripples.gather(playerIndex); // pzopt: puddle ripples, the frame's rings ahead of the puddle draws
            IsoChunkMap chunkMap = this.cell.chunkMap[playerIndex];
            int maxZ = chunkMap.maxHeight;
            if (Core.getInstance().getPerfPuddles() > 0) {
               maxZ = 0;
            }

            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
            if (pzopt.PuddleCache.enabled()) { // pzopt: cached packed vertices per chunk level
               pzopt.PuddleCache.render(playerIndex, perPlayerData1.onScreenChunks, maxZ);
               return;
            }

            for (int z = 0; z <= maxZ; z++) {
               this.waterSquares.clear();

               ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.PUDDLES, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
               for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
                  IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
                  if (z >= chunk.minLevel && z <= chunk.maxLevel) {
                     FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                     if (renderLevels.isOnScreen(z)) {
                        List<IsoGridSquare> squares = renderLevels.getCachedSquares_Puddles(z);
                        if (!squares.isEmpty()) {
                           ChunkLevelData levelData = chunk.getCutawayDataForLevel(z);

                           for (int j = 0; j < squares.size(); j++) {
                              IsoGridSquare square = squares.get(j);
                              if (square.getZ() == z && levelData.shouldRenderSquare(playerIndex, square) && square.IsOnScreen()) {
                                 IsoObject floor = square.getFloor();
                                 if (floor != null
                                    && (PerformanceSettings.puddlesQuality >= 2 || floor.getRenderInfo(playerIndex).layer != ObjectRenderLayer.TranslucentFloor)
                                    )
                                  {
                                    IsoPuddlesGeometry puddlesGeometry = square.getPuddles();
                                    if (puddlesGeometry != null && puddlesGeometry.shouldRender()) {
                                       this.waterSquares.add(square);
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }
               }

               IsoPuddles.getInstance().render(this.waterSquares, z);
            }
         }
      }
   }

   private void renderPuddleDebug(int playerIndex) {
      if (IsoPuddles.getInstance().shouldRenderPuddles()) {
         Texture tex = Texture.getSharedTexture("media/textures/Item_Waterdrop_Grey.png");
         if (tex != null) {
            IndieGL.disableDepthTest();
            IndieGL.StartShader(0);
            int maxZ = 0;
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

            for (int z = 0; z <= 0; z++) {
               for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
                  IsoChunk chunk = perPlayerData1.onScreenChunks.get(i);

                  for (int x = 0; x < 8; x++) {
                     for (int y = 0; y < 8; y++) {
                        IsoGridSquare square = chunk.getGridSquare(x, y, z);
                        if (square != null) {
                           float level = square.getPuddlesInGround();
                           if (!(level <= 0.09F)) {
                              int sqx = square.getX();
                              int sqy = square.getY();
                              float sx = IsoUtils.XToScreen(sqx, sqy, z, 0) - IsoCamera.frameState.offX;
                              float sy = IsoUtils.YToScreen(sqx, sqy, z, 0) - IsoCamera.frameState.offY;
                              sx -= tex.getWidth() / 2.0F * 2.0F;
                              sy -= tex.getHeight() / 2.0F * 2.0F;
                              float opacity = PZMath.clamp(0.1F + level, 0.2F, 1.0F);
                              SpriteRenderer.instance.render(tex, sx, sy, tex.getWidth() * 2, tex.getHeight() * 2, opacity, opacity, opacity, opacity, null);
                           }
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private void renderPuddlesTranslucentFloorsOnly(int playerIndex, int z) {
      if (pzopt.Liquid.replacesPuddles()) { return; } // pzopt: liquidGround, the simulated water in their place
      if (IsoPuddles.getInstance().shouldRenderPuddles()) {
         if (Core.getInstance().getPerfPuddles() <= 0 || z == 0) {
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
            this.waterSquares.clear();

            ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.PUDDLES, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
            for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
               IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
               if (z >= chunk.minLevel && z <= chunk.maxLevel) {
                  FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                  if (renderLevels.isOnScreen(z) && !renderLevels.getCachedSquares_Puddles(z).isEmpty()) {
                     ChunkLevelData levelData = chunk.getCutawayDataForLevel(z);
                     List<IsoGridSquare> squares = renderLevels.getCachedSquares_TranslucentFloor(z);

                     for (int j = 0; j < squares.size(); j++) {
                        IsoGridSquare square = squares.get(j);
                        if (levelData.shouldRenderSquare(playerIndex, square) && square.IsOnScreen()) {
                           IsoObject floor = square.getFloor();
                           if (floor != null && floor.getRenderInfo(playerIndex).layer == ObjectRenderLayer.TranslucentFloor) {
                              IsoPuddlesGeometry puddlesGeometry = square.getPuddles();
                              if (puddlesGeometry != null && puddlesGeometry.shouldRender()) {
                                 this.waterSquares.add(square);
                              }
                           }
                        }
                     }
                  }
               }
            }

            IsoPuddles.getInstance().render(this.waterSquares, z);
         }
      }
   }

   private void renderPuddlesToChunkTexture(int playerIndex, int z, IsoChunk chunk) {
      if (IsoPuddles.getInstance().shouldRenderPuddles()) {
         if (!FBORenderSnow.getInstance().isSnowAnywhere()) {
            if (z >= chunk.minLevel && z <= chunk.maxLevel) {
               if (chunk.getRenderLevels(playerIndex).isOnScreen(z)) {
                  this.waterSquares.clear();
                  ChunkLevelData levelData = chunk.getCutawayDataForLevel(z);
                  IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(z)];

                  for (int j = 0; j < squares.length; j++) {
                     IsoGridSquare square = squares[j];
                     if (levelData.shouldRenderSquare(playerIndex, square)) {
                        IsoObject floor = square.getFloor();
                        if (floor != null && floor.getRenderInfo(playerIndex).layer != ObjectRenderLayer.TranslucentFloor) {
                           IsoPuddlesGeometry puddlesGeometry = square.getPuddles();
                           if (puddlesGeometry != null && puddlesGeometry.shouldRender()) {
                              this.waterSquares.add(square);
                           }
                        }
                     }
                  }

                  IsoPuddles.getInstance().renderToChunkTexture(this.waterSquares, z);
               }
            }
         }
      }
   }

   private void renderRainSplashes(int playerIndex, int z) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      this.waterSquares.clear();
      if (pzopt.VisCull.splashIdle()) return; // pzopt: visSplashIdle, no rain for 600 frames: no level has a splash to advance or draw

      ArrayList<IsoChunk> pzoptChunks = pzopt.PassIndex.at(pzopt.PassIndex.ONSCREEN, z, playerIndex, perPlayerData1.onScreenChunks); // pzopt: loops=L1
      for (int i = 0; i < pzoptChunks.size(); i++) { // pzopt: loops=L1
         IsoChunk chunk = pzoptChunks.get(i); // pzopt: loops=L1
         if (z >= chunk.minLevel && z <= chunk.maxLevel && chunk.getRenderLevels(playerIndex).isOnScreen(z)) {
            IsoChunkLevel levelData = chunk.getLevelData(z);
            if (pzopt.RainSplashes.enabled()) { // pzopt: same update without one Rand.NextBool per idle square per frame
               pzopt.RainSplashes.update(levelData);
               pzopt.RainSplashes.render(levelData, playerIndex);
               continue;
            }
            levelData.updateRainSplashes();
            levelData.renderRainSplashes(playerIndex);
         }
      }
   }

   private void renderFog(int playerIndex) {
      if (!(IsoCamera.frameState.camCharacterZ < 0.0F)) {
         if (PerformanceSettings.fogQuality != 2) {
            if (pzopt.FogPass.enabled()) { // pzopt: the FBO renderer draws the rectangles at endFrame anyway; skip the square walk that only fed the row iterator
               pzopt.GpuSections.begin("fog"); // pzopt: GPU section
               ImprovedFog.getDrawer().startFrame();
               boolean first = true;
               for (int z = 0; z <= 1; z++) {
                  if (ImprovedFog.startRender(playerIndex, z)) {
                     if (first) {
                        first = false;
                        ImprovedFog.startFrame(ImprovedFog.getDrawer());
                     }
                     ImprovedFog.endRender();
                  }
               }
               ImprovedFog.getDrawer().endFrame();
               pzopt.GpuSections.end("fog");
               return;
            }
            FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
            pzopt.GpuSections.begin("fog"); // pzopt: GPU section
            ImprovedFog.getDrawer().startFrame();
            boolean bFirst = true;

            for (int z = 0; z <= 1; z++) {
               if (ImprovedFog.startRender(playerIndex, z)) {
                  if (bFirst) {
                     bFirst = false;
                     ImprovedFog.startFrame(ImprovedFog.getDrawer());
                  }

                  for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) {
                     IsoChunk chunk = perPlayerData1.onScreenChunks.get(i);
                     if (z >= chunk.minLevel && z <= chunk.maxLevel) {
                        FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                        if (renderLevels.isOnScreen(z)) {
                           ChunkLevelData levelData = chunk.getCutawayDataForLevel(z);
                           IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(z)];

                           for (int j = 0; j < squares.length; j++) {
                              IsoGridSquare square = squares[j];
                              if (levelData.shouldRenderSquare(playerIndex, square)) {
                                 List<IsoObject> objects = square.getObjects();
                                 int size = objects.size();

                                 for (int k = 0; k < size; k++) {
                                    IsoObject object = objects.get(k);
                                    ObjectRenderInfo renderInfo = object.getRenderInfo(playerIndex);
                                    if (renderInfo.layer == ObjectRenderLayer.MinusFloor) {
                                       ProfileArea var17 = GameProfiler.getInstance().profile("ImprovedFog");

                                       try {
                                          ImprovedFog.renderRowsBehind(square);
                                       } catch (Throwable var21) {
                                          if (var17 != null) {
                                             try {
                                                var17.close();
                                             } catch (Throwable var20) {
                                                var21.addSuppressed(var20);
                                             }
                                          }

                                          throw var21;
                                       }

                                       if (var17 != null) {
                                          var17.close();
                                       }
                                       break;
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }

                  ImprovedFog.endRender();
               }
            }

            ImprovedFog.getDrawer().endFrame();
            pzopt.GpuSections.end("fog"); // pzopt: GPU section
         }
      }
   }

   public void handleDelayedLoading(IsoObject object) {
      int playerIndex = IsoCamera.frameState.playerIndex;
      object.getChunk().getRenderLevels(playerIndex).handleDelayedLoading(object);
      if (this.delayedLoadingTimerMs == 0L) {
         this.delayedLoadingTimerMs = System.currentTimeMillis() + 250L;
      }
   }

   private ColorInfo sanitizeLightInfo(int playerIndex, IsoGridSquare square) {
      ColorInfo lightInfo = square.getLightInfo(playerIndex);
      if (pzopt.Config.TILE_RECORD_DECALS && pzopt.DrawRecorder.recording) lightInfo = pzopt.TileRecord.light(square, lightInfo); // pzopt: tileRecordDecals, the copy a recorded decal is drawn with
      if (lightInfo == null) {
         lightInfo = this.defColorInfo;
      }

      if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         this.defColorInfo.set(1.0F, 1.0F, 1.0F, lightInfo.a);
         lightInfo = this.defColorInfo;
      }

      return lightInfo;
   }

   private void debugChunkStateRenderPlayer(IsoPlayer player) {
      if (GameWindow.states.current == DebugChunkState.instance) {
         DebugChunkState.instance.drawObjectAtCursor();
         if (DebugChunkState.instance.getBoolean("ObjectAtCursor")) {
            if ("player".equals(DebugChunkState.instance.fromLua1("getObjectAtCursor", "id"))) {
               float gridXf = DebugChunkState.instance.gridXf;
               float gridYf = DebugChunkState.instance.gridYf;
               int mZ = DebugChunkState.instance.z;
               IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(gridXf, gridYf, mZ);
               if (square != null) {
                  float x = player.getX();
                  float y = player.getY();
                  float z = player.getZ();
                  IsoGridSquare psquare = player.getCurrentSquare();
                  float apparentZ = square.getApparentZ(gridXf % 1.0F, gridYf % 1.0F);
                  player.setX(gridXf);
                  player.setY(gridYf);
                  player.setZ(apparentZ);
                  player.setCurrent(square);
                  this.renderDebugChunkState = true;
                  player.render(gridXf, gridYf, apparentZ, new ColorInfo(), true, false, null);
                  this.renderDebugChunkState = false;
                  player.setX(x);
                  player.setY(y);
                  player.setZ(z);
                  player.setCurrent(psquare);
               }
            }
         }
      }
   }

   private boolean checkDebugKeys(int playerIndex, int currentZ) {
      boolean bForceCutawayUpdate = false;
      if (Core.debug && GameKeyboard.isKeyPressed(28)) {
         IsoChunkMap chunkMap = this.cell.getChunkMap(playerIndex);

         for (int y = 0; y < IsoChunkMap.chunkGridWidth; y++) {
            for (int x = 0; x < IsoChunkMap.chunkGridWidth; x++) {
               IsoChunk chunk = chunkMap.getChunk(x, y);
               if (chunk != null && currentZ >= chunk.minLevel && currentZ <= chunk.maxLevel && chunk.IsOnScreen(true)) {
                  FBORenderLevels renderLevels = chunk.getRenderLevels(playerIndex);
                  if (renderLevels.isOnScreen(currentZ)) {
                     renderLevels.invalidateLevel(currentZ, 64L);
                     this.prepareChunkForUpdating(playerIndex, chunk, currentZ);
                     IsoGridSquare[] squares = chunk.squares[chunk.squaresIndexOfLevel(currentZ)];

                     for (int i = 0; i < squares.length; i++) {
                        if (squares[i] != null) {
                           squares[i].setPlayerCutawayFlag(playerIndex, 0, 0L);
                        }
                     }

                     chunk.getCutawayData().invalidateOccludedSquaresMaskForSeenRooms(playerIndex, currentZ);
                  }
               }
            }
         }

         bForceCutawayUpdate = true;
      }

      return bForceCutawayUpdate;
   }

   public void renderSeamFix1_Floor(IsoObject object, float x, float y, float z, ColorInfo stCol, Consumer<TextureDraw> texdModifier) {
      if (DebugOptions.instance.fboRenderChunk.seamFix1.getValue()) {
         IsoGridSquare square = object.getSquare();
         IsoSprite sprite = object.getSprite();
         if (PZMath.coordmodulo(square.y, 8) == 7) {
            IsoGridSquare s = square.getAdjacentSquare(IsoDirections.S);
            if (s != null && s.getFloor() != null) {
               sprite.render(
                  object,
                  x,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX + 5.0F,
                  object.offsetY + object.getRenderYOffset() * 2.0F - 5.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
            }
         }

         if (PZMath.coordmodulo(square.x, 8) == 7) {
            IsoGridSquare e = square.getAdjacentSquare(IsoDirections.E);
            if (e != null && e.getFloor() != null) {
               sprite.render(
                  object,
                  x,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX - 5.0F,
                  object.offsetY + object.getRenderYOffset() * 2.0F - 5.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
            }
         }
      }
   }

   public void renderSeamFix2_Floor(IsoObject object, float x, float y, float z, ColorInfo stCol, Consumer<TextureDraw> texdModifier) {
      if (!pzoptTranslucentOnly()) { // pzopt: tileRecordParallel, a recording thread sees the translucent pass's render mode
         if (DebugOptions.instance.fboRenderChunk.seamFix2.getValue()) {
            IsoGridSquare square = object.getSquare();
            IsoSprite sprite = object.getSprite();
            IsoGridSquare squareS = square.getAdjacentSquare(IsoDirections.S);
            boolean bShoreS = squareS != null && squareS.getWater() != null && squareS.getWater().isbShore() && IsoWater.getInstance().getShaderEnable();
            if (PZMath.coordmodulo(square.y, 8) == 7 || bShoreS) {
               IsoGridSquare s = square.getAdjacentSquare(IsoDirections.S);
               if (s != null && s.getFloor() != null && (bShoreS || !s.has(IsoFlagType.water) || PerformanceSettings.waterQuality == 2)) {
                  pzoptSetSeamFix2(Tiles.FloorSouth); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  if (sprite.getProperties().has(IsoFlagType.FloorHeightOneThird)) {
                     pzoptSetSeamFix2(Tiles.FloorSouthOneThird); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  }

                  if (sprite.getProperties().has(IsoFlagType.FloorHeightTwoThirds)) {
                     pzoptSetSeamFix2(Tiles.FloorSouthTwoThirds); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  }

                  object.sx = 0.0F;
                  if (bShoreS) {
                     object.renderDepthAdjust = -0.001F;
                  }

                  sprite.render(
                     object,
                     x,
                     y,
                     z,
                     object.getForwardIsoDirection(),
                     object.offsetX + 6.0F,
                     object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                     stCol,
                     !object.isBlink(),
                     texdModifier
                  );
                  object.sx = 0.0F;
                  object.renderDepthAdjust = 0.0F;
                  pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own
               }
            }

            if (PZMath.coordmodulo(square.x, 8) == 7) {
               IsoGridSquare e = square.getAdjacentSquare(IsoDirections.E);
               if (e != null && e.getFloor() != null && (!e.has(IsoFlagType.water) || PerformanceSettings.waterQuality == 2)) {
                  pzoptSetSeamFix2(Tiles.FloorEast); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  if (sprite.getProperties().has(IsoFlagType.FloorHeightOneThird)) {
                     pzoptSetSeamFix2(Tiles.FloorEastOneThird); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  }

                  if (sprite.getProperties().has(IsoFlagType.FloorHeightTwoThirds)) {
                     pzoptSetSeamFix2(Tiles.FloorEastTwoThirds); // pzopt: bakeRecordParallel, the recording thread keeps its own
                  }

                  object.sx = 0.0F;
                  sprite.render(
                     object,
                     x,
                     y,
                     z,
                     object.getForwardIsoDirection(),
                     object.offsetX - 6.0F,
                     object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                     stCol,
                     !object.isBlink(),
                     texdModifier
                  );
                  object.sx = 0.0F;
                  pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own
               }
            }

            IsoGridSquare squareN = square.getAdjacentSquare(IsoDirections.N);
            boolean bShoreN = squareN != null && squareN.getWater() != null && squareN.getWater().isbShore() && IsoWater.getInstance().getShaderEnable();
            if (bShoreN) {
               pzoptSetSeamFix2(Tiles.FloorSouth); // pzopt: bakeRecordParallel, the recording thread keeps its own
               object.sx = 0.0F;
               object.renderSquareOverride2 = squareN;
               object.renderDepthAdjust = -0.001F;
               sprite.render(
                  object,
                  x,
                  y - 1.0F,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX,
                  object.offsetY + object.getRenderYOffset() * 2.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
               object.sx = 0.0F;
               object.renderSquareOverride2 = null;
               object.renderDepthAdjust = 0.0F;
               pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own
            }

            IsoGridSquare squareW = square.getAdjacentSquare(IsoDirections.W);
            boolean bShoreW = squareW != null && squareW.getWater() != null && squareW.getWater().isbShore() && IsoWater.getInstance().getShaderEnable();
            if (bShoreW) {
               pzoptSetSeamFix2(Tiles.FloorEast); // pzopt: bakeRecordParallel, the recording thread keeps its own
               object.sx = 0.0F;
               object.renderSquareOverride2 = squareW;
               object.renderDepthAdjust = -0.001F;
               sprite.render(
                  object,
                  x - 1.0F,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX - 2.0F,
                  object.offsetY - 1.0F + object.getRenderYOffset() * 2.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
               object.sx = 0.0F;
               object.renderSquareOverride2 = null;
               object.renderDepthAdjust = 0.0F;
               pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own
            }

            IsoGridSquare squareE = square.getAdjacentSquare(IsoDirections.E);
            boolean bShoreE = squareE != null && squareE.getWater() != null && squareE.getWater().isbShore() && IsoWater.getInstance().getShaderEnable();
            if (bShoreE) {
               pzoptSetSeamFix2(Tiles.FloorEast); // pzopt: bakeRecordParallel, the recording thread keeps its own
               object.sx = 0.0F;
               sprite.render(
                  object,
                  x,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX - 6.0F,
                  object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
               object.sx = 0.0F;
               pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own
            }
         }
      }
   }

   public void renderSeamFix1_Wall(IsoObject object, float x, float y, float z, ColorInfo stCol, Consumer<TextureDraw> texdModifier) {
      if (DebugOptions.instance.fboRenderChunk.seamFix1.getValue()) {
         IsoGridSquare square = object.getSquare();
         IsoSprite sprite = object.getSprite();
         if (sprite.getProperties().has(IsoFlagType.WallW) && PZMath.coordmodulo(square.y, 8) == 7) {
            IsoGridSquare s = square.getAdjacentSquare(IsoDirections.S);
            if (s != null && ((s.getWallType() & 4) != 0 || s.getWindowFrame(GridSquareEdgeFacingDirection.EAST_WEST) != null || s.has(IsoFlagType.DoorWallW))) {
               sprite.renderWallSliceW(
                  object,
                  x,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX,
                  object.offsetY + object.getRenderYOffset() * 2.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
            }
         }

         if (sprite.getProperties().has(IsoFlagType.WallN) && PZMath.coordmodulo(square.x, 8) == 7) {
            IsoGridSquare e = square.getAdjacentSquare(IsoDirections.E);
            if (e != null
               && ((e.getWallType() & 1) != 0 || e.getWindowFrame(GridSquareEdgeFacingDirection.NORTH_SOUTH) != null || e.has(IsoFlagType.DoorWallN))) {
               sprite.renderWallSliceN(
                  object,
                  x,
                  y,
                  z,
                  object.getForwardIsoDirection(),
                  object.offsetX,
                  object.offsetY + object.getRenderYOffset() * 2.0F,
                  stCol,
                  !object.isBlink(),
                  texdModifier
               );
            }
         }
      }
   }

   public void renderSeamFix2_Wall(IsoObject object, float x, float y, float z, ColorInfo stCol, Consumer<TextureDraw> texdModifier) {
      if (DebugOptions.instance.fboRenderChunk.seamFix2.getValue()) {
         IsoGridSquare square = object.getSquare();
         IsoSprite sprite = object.getSprite();
         if (!sprite.getProperties().has(IsoFlagType.HoppableN) && !sprite.getProperties().has(IsoFlagType.HoppableW)) {
            if (sprite.tileSheetIndex < 80 || sprite.tileSheetIndex > 82 || sprite.tilesetName == null || !sprite.tilesetName.equals("carpentry_02")) {
               if (sprite.tileSheetIndex < 48 || sprite.tileSheetIndex > 55 || sprite.tilesetName == null || !sprite.tilesetName.equals("walls_logs")) {
                  if (sprite.tilesetName == null || !sprite.tilesetName.equals("walls_logs")) {
                     if (sprite.getProperties().has(IsoFlagType.WallNW) && texdModifier == pzopt.RenderScratch.wsW() && PZMath.coordmodulo(square.y, 8) == 7) { // pzopt: tileRecordParallel, the thread's own modifier (pzopt.RenderScratch)
                        IsoGridSquare s = square.getAdjacentSquare(IsoDirections.S);
                        if (s != null
                           && ((s.getWallType() & 4) != 0 || s.getWindowFrame(GridSquareEdgeFacingDirection.EAST_WEST) != null || s.has(IsoFlagType.DoorWallW))
                           )
                         {
                           pzoptSetSeamFix2(Tiles.WallSouth); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                           object.sx = 0.0F;
                           sprite.render(
                              object,
                              x,
                              y,
                              z,
                              IsoDirections.NW,
                              object.offsetX + 6.0F,
                              object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                              stCol,
                              !object.isBlink(),
                              texdModifier
                           );
                           object.sx = 0.0F;
                           pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                        }
                     }

                     if (sprite.getProperties().has(IsoFlagType.WallNW) && texdModifier == pzopt.RenderScratch.wsN() && PZMath.coordmodulo(square.x, 8) == 7) { // pzopt: tileRecordParallel, the thread's own modifier (pzopt.RenderScratch)
                        IsoGridSquare e = square.getAdjacentSquare(IsoDirections.E);
                        if (e != null
                           && (
                              (e.getWallType() & 1) != 0 || e.getWindowFrame(GridSquareEdgeFacingDirection.NORTH_SOUTH) != null || e.has(IsoFlagType.DoorWallN)
                           )) {
                           pzoptSetSeamFix2(Tiles.WallEast); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                           object.sx = 0.0F;
                           sprite.render(
                              object,
                              x,
                              y,
                              z,
                              IsoDirections.NW,
                              object.offsetX - 6.0F,
                              object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                              stCol,
                              !object.isBlink(),
                              texdModifier
                           );
                           object.sx = 0.0F;
                           pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                        }
                     }

                     if ((sprite.getProperties().has(IsoFlagType.WallW) || sprite.getProperties().has(IsoFlagType.WindowW))
                        && PZMath.coordmodulo(square.y, 8) == 7) {
                        IsoGridSquare s = square.getAdjacentSquare(IsoDirections.S);
                        if (s != null
                           && ((s.getWallType() & 4) != 0 || s.getWindowFrame(GridSquareEdgeFacingDirection.EAST_WEST) != null || s.has(IsoFlagType.DoorWallW))
                           )
                         {
                           pzoptSetSeamFix2(Tiles.WallSouth); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                           object.sx = 0.0F;
                           sprite.render(
                              object,
                              x,
                              y,
                              z,
                              IsoDirections.W,
                              object.offsetX + 6.0F,
                              object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                              stCol,
                              !object.isBlink(),
                              texdModifier
                           );
                           object.sx = 0.0F;
                           pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                        }
                     }

                     if ((sprite.getProperties().has(IsoFlagType.WallN) || sprite.getProperties().has(IsoFlagType.WindowN))
                        && PZMath.coordmodulo(square.x, 8) == 7) {
                        IsoGridSquare e = square.getAdjacentSquare(IsoDirections.E);
                        if (e != null
                           && (
                              (e.getWallType() & 1) != 0 || e.getWindowFrame(GridSquareEdgeFacingDirection.NORTH_SOUTH) != null || e.has(IsoFlagType.DoorWallN)
                           )) {
                           pzoptSetSeamFix2(Tiles.WallEast); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                           object.sx = 0.0F;
                           sprite.render(
                              object,
                              x,
                              y,
                              z,
                              IsoDirections.N,
                              object.offsetX - 6.0F,
                              object.offsetY + object.getRenderYOffset() * 2.0F - 3.0F,
                              stCol,
                              !object.isBlink(),
                              texdModifier
                           );
                           object.sx = 0.0F;
                           pzoptSetSeamFix2(null); // pzopt: bakeRecordParallel, the recording thread keeps its own (a wall seam drew with the tile program on a worker)
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private void checkSeenRooms(IsoPlayer player, int level) {
      if (!GameClient.client) {
         IsoBuilding building = player.getBuilding();
         if (building != null) {
            for (IsoRoom room : building.rooms) {
               if (!room.def.explored && PZMath.abs(room.def.level - level) <= 1) {
                  room.def.explored = true;
                  IsoWorld.instance.getCell().roomSpotted(room);
               }
            }
         }
      }
   }

   private boolean shouldHideFascia(int playerIndex, IsoObject object) {
      IsoGridSquare square = object.getFasciaAttachedSquare();
      return square == null ? false : !FBORenderCutaways.getInstance().shouldRenderBuildingSquare(playerIndex, square);
   }

   private boolean checkBlackedOutBuildings(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      float playerX = IsoCamera.frameState.camCharacterX;
      float playerY = IsoCamera.frameState.camCharacterY;
      Vector2f closestPoint = BaseVehicle.allocVector2f();
      ArrayList<BuildingDef> collapsedBuildings = FBORenderCutaways.getInstance().getCollapsedBuildings();
      boolean bChanged = false;

      for (int i = 0; i < collapsedBuildings.size(); i++) {
         BuildingDef buildingDef = collapsedBuildings.get(i);
         float distSq = buildingDef.getClosestPoint(playerX, playerY, closestPoint);
         int index = perPlayerData1.blackedOutBuildings.indexOf(buildingDef);
         if (index == -1) {
            if (distSq > 100.0F) {
               perPlayerData1.blackedOutBuildings.add(buildingDef);
               buildingDef.setInvalidateCacheForAllChunks(playerIndex, 32L);
               bChanged = true;
            }
         } else if (distSq <= 100.0F) {
            perPlayerData1.blackedOutBuildings.remove(index);
            buildingDef.setInvalidateCacheForAllChunks(playerIndex, 32L);
            bChanged = true;
         }
      }

      BaseVehicle.releaseVector2f(closestPoint);

      for (int i = 0; i < perPlayerData1.blackedOutBuildings.size(); i++) {
         BuildingDef buildingDef = perPlayerData1.blackedOutBuildings.get(i);
         int index = collapsedBuildings.indexOf(buildingDef);
         if (index == -1) {
            perPlayerData1.blackedOutBuildings.remove(i--);
            buildingDef.setInvalidateCacheForAllChunks(playerIndex, 32L);
            bChanged = true;
         }
      }

      return bChanged;
   }

   /**
    * pzopt: loops=J10, the two ArrayList.forEach walks of checkBlackedOutRooms by index (ArrayList.forEach reads the size once and walks
    * get(i); neither body changes either list, so the end-of-walk modification test never fires), without the two capturing lambdas.
    */
   private void pzoptBlackedOutRooms(int playerIndex, FBORenderCell.PerPlayerData perPlayerData1, ArrayList<VisibleRoom> visibleRooms) { // pzopt: loops=J10
      for (int i = 0, n = visibleRooms.size(); i < n; i++) { // pzopt: loops=J10
         VisibleRoom visibleRoom = visibleRooms.get(i); // pzopt: loops=J10
         if (!perPlayerData1.visibleRooms.contains(visibleRoom)) { // pzopt: loops=J10
            IsoMetaCell metaCellx = IsoWorld.instance.getMetaGrid().getCellData(visibleRoom.cellX, visibleRoom.cellY); // pzopt: loops=J10
            RoomDef roomDefx = metaCellx == null ? null : (RoomDef)metaCellx.roomByMetaId.get(visibleRoom.metaId); // pzopt: loops=J10
            if (roomDefx != null) { // pzopt: loops=J10
               roomDefx.setInvalidateCacheForAllChunks(playerIndex, 32L); // pzopt: loops=J10
            } // pzopt: loops=J10
            if (this.shouldDarkenIndividualRooms()) { // pzopt: loops=J10
               for (int ix = perPlayerData1.fadingRooms.size() - 1; ix >= 0; ix--) { // pzopt: loops=J10
                  FBORenderCell.FadingRoom fadingRoomx = perPlayerData1.fadingRooms.get(ix); // pzopt: loops=J10
                  if (fadingRoomx.equals(visibleRoom.cellX, visibleRoom.cellY, visibleRoom.metaId)) { // pzopt: loops=J10
                     fadingRoomx.release(); // pzopt: loops=J10
                     perPlayerData1.fadingRooms.remove(ix); // pzopt: loops=J10
                  } // pzopt: loops=J10
               } // pzopt: loops=J10
            } // pzopt: loops=J10
         } // pzopt: loops=J10
      } // pzopt: loops=J10
      ArrayList<VisibleRoom> own = perPlayerData1.visibleRooms; // pzopt: loops=J10
      for (int i = 0, n = own.size(); i < n; i++) { // pzopt: loops=J10
         VisibleRoom visibleRoom = own.get(i); // pzopt: loops=J10
         if (!visibleRooms.contains(visibleRoom)) { // pzopt: loops=J10
            if (this.shouldDarkenIndividualRooms()) { // pzopt: loops=J10
               FBORenderCell.FadingRoom fadingRoomx = FBORenderCell.FadingRoom.alloc().set(visibleRoom.cellX, visibleRoom.cellY, visibleRoom.metaId); // pzopt: loops=J10
               fadingRoomx.startTimeMs = System.currentTimeMillis(); // pzopt: loops=J10
               fadingRoomx.blackness = 0.0F; // pzopt: loops=J10
               perPlayerData1.fadingRooms.add(fadingRoomx); // pzopt: loops=J10
            } // pzopt: loops=J10
            IsoMetaCell metaCellx = IsoWorld.instance.getMetaGrid().getCellData(visibleRoom.cellX, visibleRoom.cellY); // pzopt: loops=J10
            RoomDef roomDefx = metaCellx == null ? null : (RoomDef)metaCellx.roomByMetaId.get(visibleRoom.metaId); // pzopt: loops=J10
            if (roomDefx != null) { // pzopt: loops=J10
               roomDefx.setInvalidateCacheForAllChunks(playerIndex, 32L); // pzopt: loops=J10
            } // pzopt: loops=J10
         } // pzopt: loops=J10
      } // pzopt: loops=J10
   } // pzopt: loops=J10

   private void checkBlackedOutRooms(int playerIndex) {
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      ArrayList<VisibleRoom> visibleRooms = LightingJNI.getVisibleRooms(playerIndex);
      if (visibleRooms != null) {
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_J10)) { // pzopt: loops=J10
            this.pzoptBlackedOutRooms(playerIndex, perPlayerData1, visibleRooms); // pzopt: loops=J10
         } else { // pzopt: loops=J10
         visibleRooms.forEach(visibleRoom -> {
            if (!perPlayerData1.visibleRooms.contains(visibleRoom)) {
               IsoMetaCell metaCellx = IsoWorld.instance.getMetaGrid().getCellData(visibleRoom.cellX, visibleRoom.cellY);
               RoomDef roomDefx = metaCellx == null ? null : (RoomDef)metaCellx.roomByMetaId.get(visibleRoom.metaId);
               if (roomDefx != null) {
                  roomDefx.setInvalidateCacheForAllChunks(playerIndex, 32L);
               }

               if (this.shouldDarkenIndividualRooms()) {
                  for (int ix = perPlayerData1.fadingRooms.size() - 1; ix >= 0; ix--) {
                     FBORenderCell.FadingRoom fadingRoomx = perPlayerData1.fadingRooms.get(ix);
                     if (fadingRoomx.equals(visibleRoom.cellX, visibleRoom.cellY, visibleRoom.metaId)) {
                        fadingRoomx.release();
                        perPlayerData1.fadingRooms.remove(ix);
                     }
                  }
               }
            }
         });
         perPlayerData1.visibleRooms.forEach(visibleRoom -> {
            if (!visibleRooms.contains(visibleRoom)) {
               if (this.shouldDarkenIndividualRooms()) {
                  FBORenderCell.FadingRoom fadingRoomx = FBORenderCell.FadingRoom.alloc().set(visibleRoom.cellX, visibleRoom.cellY, visibleRoom.metaId);
                  fadingRoomx.startTimeMs = System.currentTimeMillis();
                  fadingRoomx.blackness = 0.0F;
                  perPlayerData1.fadingRooms.add(fadingRoomx);
               }

               IsoMetaCell metaCellx = IsoWorld.instance.getMetaGrid().getCellData(visibleRoom.cellX, visibleRoom.cellY);
               RoomDef roomDefx = metaCellx == null ? null : (RoomDef)metaCellx.roomByMetaId.get(visibleRoom.metaId);
               if (roomDefx != null) {
                  roomDefx.setInvalidateCacheForAllChunks(playerIndex, 32L);
               }
            }
         });
         } // pzopt: loops=J10
         VisibleRoom.releaseAll(perPlayerData1.visibleRooms);
         perPlayerData1.visibleRooms.clear();

         for (int i = 0; i < visibleRooms.size(); i++) {
            VisibleRoom visibleRoom1 = visibleRooms.get(i);
            VisibleRoom visibleRoom2 = VisibleRoom.alloc().set(visibleRoom1);
            perPlayerData1.visibleRooms.add(visibleRoom2);
         }

         if (this.shouldDarkenIndividualRooms()) {
            for (int i = perPlayerData1.fadingRooms.size() - 1; i >= 0; i--) {
               FBORenderCell.FadingRoom fadingRoom = perPlayerData1.fadingRooms.get(i);
               if (fadingRoom.startTimeMs + blackedOutRoomFadeDurationMs <= System.currentTimeMillis()) {
                  fadingRoom.release();
                  perPlayerData1.fadingRooms.remove(i);
               } else {
                  float ratio = (float)(System.currentTimeMillis() - fadingRoom.startTimeMs) / (float)blackedOutRoomFadeDurationMs;
                  float fade = (int)PZMath.ceil(ratio * 100.0F) / 10 * 0.1F;
                  fade *= blackedOutRoomFadeBlackness;
                  if (fade != fadingRoom.blackness) {
                     fadingRoom.blackness = fade;
                     IsoMetaCell metaCell = IsoWorld.instance.getMetaGrid().getCellData(fadingRoom.cellX, fadingRoom.cellY);
                     RoomDef roomDef = metaCell == null ? null : (RoomDef)metaCell.roomByMetaId.get(fadingRoom.metaId);
                     if (roomDef != null) {
                        roomDef.setInvalidateCacheForAllChunks(playerIndex, 32L);
                     }
                  }
               }
            }
         }
      }
   }

   public boolean shouldDarkenIndividualRooms() {
      return blackedOutRoomFadeBlackness > 0.0F;
   }

   public boolean isBlackedOutBuildingSquare(IsoGridSquare square) {
      if (!FBORenderCutaways.getInstance().isAnyBuildingCollapsed()) {
         return false;
      }

      if (square == null) {
         return false;
      }

      BuildingDef buildingDef = square.getBuilding() == null ? null : square.getBuilding().getDef();
      if (buildingDef == null) {
         return false;
      }

      int playerIndex = IsoCamera.frameState.playerIndex;
      if (this.shouldDarkenIndividualRooms()) {
         IsoRoom room = square.getRoom();
         if (room == null) {
            return false;
         }

         int cellX = buildingDef.getCellX();
         int cellY = buildingDef.getCellY();
         long metaID = room.getRoomDef().metaId;
         if (!LightingJNI.isRoomVisible(playerIndex, cellX, cellY, metaID)) {
            return true;
         }
      }

      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];
      return perPlayerData1.blackedOutBuildings.contains(buildingDef);
   }

   public float getBlackedOutRoomFadeRatio(IsoGridSquare square) {
      if (!this.shouldDarkenIndividualRooms()) {
         return 1.0F;
      }

      if (square == null) {
         return blackedOutRoomFadeBlackness;
      }

      BuildingDef buildingDef = square.getBuilding() == null ? null : square.getBuilding().getDef();
      if (buildingDef == null) {
         return blackedOutRoomFadeBlackness;
      }

      IsoRoom room = square.getRoom();
      if (room == null) {
         return blackedOutRoomFadeBlackness;
      }

      int cellX = buildingDef.getCellX();
      int cellY = buildingDef.getCellY();
      long metaID = room.getRoomDef().metaId;
      int playerIndex = IsoCamera.frameState.playerIndex;
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex];

      for (int i = perPlayerData1.fadingRooms.size() - 1; i >= 0; i--) {
         FBORenderCell.FadingRoom fadingRoom = perPlayerData1.fadingRooms.get(i);
         if (fadingRoom.equals(cellX, cellY, metaID)) {
            return fadingRoom.blackness;
         }
      }

      return blackedOutRoomFadeBlackness;
   }

   private void callBeforeWorldRender(int playerIndex) {
      KahluaTable buildingObject = IsoCell.getInstance().getDrag(playerIndex);
      if (buildingObject != null) {
         Object functionObj = buildingObject.rawget("beforeWorldRender");
         if (functionObj instanceof JavaFunction || functionObj instanceof LuaClosure) {
            int buildX = PZMath.fastfloor(IsoCamera.frameState.camCharacterX);
            int buildY = PZMath.fastfloor(IsoCamera.frameState.camCharacterY);
            int buildZ = PZMath.fastfloor(IsoCamera.frameState.camCharacterZ);
            if (JoypadManager.instance.getFromPlayer(playerIndex) == null) {
               buildX = PZMath.fastfloor(UIManager.getPickedTile().x);
               buildY = PZMath.fastfloor(UIManager.getPickedTile().y);
            } else {
               Object xJoypadObj = buildingObject.rawget("xJoypad");
               if (xJoypadObj == null) {
                  buildingObject.rawset("xJoypad", BoxedStaticValues.toDouble(buildX));
                  buildingObject.rawset("yJoypad", BoxedStaticValues.toDouble(buildY));
               }

               buildingObject.rawset("zJoypad", BoxedStaticValues.toDouble(buildZ));
               buildX = ((KahluaTableImpl)buildingObject).rawgetInt("xJoypad");
               buildY = ((KahluaTableImpl)buildingObject).rawgetInt("yJoypad");
            }

            Object[] args = this.L_callBeforeWorldRender;
            args[0] = buildingObject;
            args[1] = buildX;
            args[2] = buildY;
            args[3] = buildZ;
            LuaManager.caller.pcallvoid(LuaManager.thread, functionObj, args);
         }
      }
   }

   public void Reset() {
      for (int i = 0; i < 4; i++) {
         this.perPlayerData[i].reset();
      }
   }

   static final class FadingRoom {
      public int cellX;
      public int cellY;
      public long metaId;
      public long startTimeMs;
      public float blackness;
      private static final ObjectPool<FBORenderCell.FadingRoom> pool = new ObjectPool(FBORenderCell.FadingRoom::new, "FadingRoom.pool");

      FBORenderCell.FadingRoom set(int cellX, int cellY, long metaID) {
         this.cellX = cellX;
         this.cellY = cellY;
         this.metaId = metaID;
         return this;
      }

      public FBORenderCell.FadingRoom set(VisibleRoom other) {
         return this.set(other.cellX, other.cellY, other.metaId);
      }

      @Override
      public boolean equals(Object rhs) {
         return rhs instanceof VisibleRoom other ? this.equals(other.cellX, other.cellY, other.metaId) : false;
      }

      boolean equals(int cellX, int cellY, long metaID) {
         return this.cellX == cellX && this.cellY == cellY && this.metaId == metaID;
      }

      public static FBORenderCell.FadingRoom alloc() {
         return (FBORenderCell.FadingRoom)pool.alloc();
      }

      public void release() {
         pool.release(this);
      }

      public static void releaseAll(List<FBORenderCell.FadingRoom> objs) {
         pool.releaseAll(objs);
      }
   }

   private static int pzoptListFills; // pzopt: dsChunkLists, fills numbered across players and worlds (a pooled chunk keeps old numbers)

   private static final class PerPlayerData {
      private final int playerIndex;
      private int lastZ = Integer.MAX_VALUE;
      private final ArrayList<IsoChunk> onScreenChunks = new ArrayList<>();
      private final ArrayList<IsoChunk> chunksWithAnimatedAttachments = new ArrayList<>();
      private final ArrayList<IsoChunk> chunksWithFlies = new ArrayList<>();
      private final ArrayList<IsoChunk> chunksWithTranslucentFloor = new ArrayList<>();
      private final ArrayList<IsoChunk> chunksWithTranslucentNonFloor = new ArrayList<>();
      private final java.util.IdentityHashMap<IsoChunk, Boolean> pzoptTnfSet = new java.util.IdentityHashMap<>(); // pzopt: bakeRecordParallel, the list's members (contains was a linear search per baked level)
      private float playerBoundsX;
      private float playerBoundsY;
      private float playerBoundsW;
      private float playerBoundsH;
      private final ArrayList<Location> squaresObscuringPlayer = new ArrayList<>();
      private final ArrayList<Location> fadingInSquares = new ArrayList<>();
      private int lightingUpdateCounter;
      private int occludedGridX1;
      private int occludedGridY1;
      private int occludedGridX2;
      private int occludedGridY2;
      private int[] occludedGrid;
      private boolean occlusionChanged;
      private final ArrayList<BuildingDef> blackedOutBuildings = new ArrayList<>();
      final ArrayList<VisibleRoom> visibleRooms = new ArrayList<>();
      final ArrayList<FBORenderCell.FadingRoom> fadingRooms = new ArrayList<>();

      private PerPlayerData(int playerIndex) {
         this.playerIndex = playerIndex;
      }

      /**
       * pzopt: dsChunkLists. {@code list.contains(chunk)} (IsoChunk keeps Object's equals). Each caller adds an absent chunk right after
       * the question and nothing is removed one by one, so a chunk is in the list exactly when it was asked about in this fill: it carries
       * the number of the fill per player and list. A fill starts at the first question that finds the list empty.
       */
      private boolean pzoptInList(ArrayList<IsoChunk> list, int which, IsoChunk chunk) { // pzopt
         if (!pzopt.Ds.CHUNK_LISTS) { // pzopt
            return list.contains(chunk); // pzopt
         } // pzopt
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_CHUNK_LISTS) : 0L; // pzopt: devDsCost
         boolean in; // pzopt
         if (pzopt.Ds.chunkListsOn()) { // pzopt
            int[] at = chunk.pzoptListAt; // pzopt: [player * 4 + list] = the fill that holds the chunk
            if (at == null) { // pzopt
               at = chunk.pzoptListAt = new int[16]; // pzopt
            } // pzopt
            int k = this.playerIndex * 4 + which; // pzopt
            int gen = this.pzoptListGen[which]; // pzopt
            int size = list.size(); // pzopt
            if (size == 0) { // pzopt: cleared since the last question: a new fill
               gen = this.pzoptListGen[which] = ++FBORenderCell.pzoptListFills; // pzopt
            } // pzopt
            in = size != 0 && at[k] == gen; // pzopt: asked in this fill = added in this fill
            if (!in) { // pzopt
               at[k] = gen; // pzopt
               if (pzopt.Ds.CHECK) pzopt.Ds.extra(pzopt.Ds.F_CHUNK_LISTS, 1); // pzopt: devDsCheck
            } // pzopt
         } else { // pzopt
            in = list.contains(chunk); // pzopt
            if (!in) { // pzopt: an alternation turns to the stamps mid-fill: they have to know this chunk too
               int[] at = chunk.pzoptListAt; // pzopt
               if (at == null) { // pzopt
                  at = chunk.pzoptListAt = new int[16]; // pzopt
               } // pzopt
               if (list.isEmpty()) { // pzopt
                  this.pzoptListGen[which] = ++FBORenderCell.pzoptListFills; // pzopt
               } // pzopt
               at[this.playerIndex * 4 + which] = this.pzoptListGen[which]; // pzopt
            } // pzopt
         } // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_CHUNK_LISTS, t); // pzopt
         if (pzopt.Ds.CHECK) pzopt.Ds.check(pzopt.Ds.F_CHUNK_LISTS, list.contains(chunk), in, "chunk list"); // pzopt
         return in; // pzopt
      } // pzopt

      private final int[] pzoptListGen = new int[4]; // pzopt: dsChunkLists, the number of each list's current fill

      private void addChunkWith_AnimatedAttachments(IsoChunk chunk) {
         if (!this.pzoptInList(this.chunksWithAnimatedAttachments, 0, chunk)) { // pzopt: dsChunkLists
            this.chunksWithAnimatedAttachments.add(chunk);
         }
      }

      private void addChunkWith_Flies(IsoChunk chunk) {
         if (!this.pzoptInList(this.chunksWithFlies, 1, chunk)) { // pzopt: dsChunkLists
            this.chunksWithFlies.add(chunk);
         }
      }

      private void addChunkWith_TranslucentFloor(IsoChunk chunk) {
         if (!this.pzoptInList(this.chunksWithTranslucentFloor, 2, chunk)) { // pzopt: dsChunkLists
            this.chunksWithTranslucentFloor.add(chunk);
         }
      }

      private void addChunkWith_TranslucentNonFloor(IsoChunk chunk) {
         if (pzopt.Config.BAKE_RECORD_PARALLEL) { // pzopt: the same list, membership from the identity set (IsoChunk keeps Object's equals)
            if (this.pzoptTnfSet.put(chunk, Boolean.TRUE) == null) { // pzopt
               this.chunksWithTranslucentNonFloor.add(chunk); // pzopt
            } // pzopt
            return; // pzopt
         } // pzopt
         if (!this.pzoptInList(this.chunksWithTranslucentNonFloor, 3, chunk)) { // pzopt: dsChunkLists
            this.chunksWithTranslucentNonFloor.add(chunk);
         }
      }

      private boolean isSquareObscuringPlayer(IsoGridSquare square) {
         for (int i = 0; i < this.squaresObscuringPlayer.size(); i++) {
            Location location = this.squaresObscuringPlayer.get(i);
            if (location.equals(square.x, square.y, square.z)) {
               return true;
            }
         }

         return false;
      }

      private boolean isFadingInSquare(IsoGridSquare square) {
         for (int i = 0; i < this.fadingInSquares.size(); i++) {
            Location location = this.fadingInSquares.get(i);
            if (location.equals(square.x, square.y, square.z)) {
               return true;
            }
         }

         return false;
      }

      private boolean isObjectObscuringPlayer(IsoGridSquare square, Texture texture, float offsetX, float offsetY) {
         square.cachedScreenX = IsoUtils.XToScreen(square.x, square.y, square.z, 0);
         square.cachedScreenY = IsoUtils.YToScreen(square.x, square.y, square.z, 0);
         float textureX = square.cachedScreenX - offsetX + texture.getOffsetX();
         float textureY = square.cachedScreenY - offsetY + texture.getOffsetY();
         return textureX < this.playerBoundsX + this.playerBoundsW
            && textureX + texture.getWidth() > this.playerBoundsX
            && textureY < this.playerBoundsY + this.playerBoundsH
            && textureY + texture.getHeight() > this.playerBoundsY;
      }

      private void reset() {
         this.blackedOutBuildings.clear();
         VisibleRoom.releaseAll(this.visibleRooms);
         this.visibleRooms.clear();
         this.chunksWithAnimatedAttachments.clear();
         this.chunksWithFlies.clear();
         this.chunksWithTranslucentFloor.clear();
         this.chunksWithTranslucentNonFloor.clear();
         this.pzoptTnfSet.clear(); // pzopt
         this.fadingInSquares.clear();
         this.lastZ = Integer.MAX_VALUE;
         this.lightingUpdateCounter = 0;
         this.onScreenChunks.clear();
      }
   }

   /** pzopt: B48 */
   private boolean pzoptBr48p_pzoptHasDirtyChunkTexturesForOcclusion(int playerIndex) { // pzopt
      if (!pzopt.Config.OCCLUSION_SKIP_LIGHTING_ONLY || !pzopt.Overrides.enabled()) { // pzopt
         return this.hasAnyDirtyChunkTextures(playerIndex); // pzopt
      } // pzopt
      float zoom = Core.getInstance().getZoom(playerIndex); // pzopt
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt
      boolean lightingOnly = false; // pzopt
      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) { // pzopt
         IsoChunk c = perPlayerData1.onScreenChunks.get(i); // pzopt
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt
         for (int z = c.minLevel; z <= c.maxLevel; z = z + 2 & ~1) { // pzopt: B48, two levels share one texture and its marks: the first of each pair only
            if (renderLevels.isOnScreen(z) && renderLevels.isDirty(z, zoom)) { // pzopt
               // pzopt: bakeScheduler, a held level re-bakes in a later frame; the occluders only change with the levels
               // granted now (the rebuild ran every frame while any re-bake waited: 7 % of late game steps, run td-prof4) // pzopt
               if (this.pzoptSchedPlanned && pzopt.Config.OCCLUSION_GRANTED_ONLY && !pzopt.BakeScheduler.get(playerIndex).peek(c, renderLevels.getMinLevel(z)) // pzopt
                     && !renderLevels.isDirty(z, 2048L | 16384L, zoom)) { // pzopt: a held cutaway / collapse change still rebuilds the grid (see prepareChunksForUpdating)
                  continue; // pzopt
               } // pzopt
               if (renderLevels.isDirty(z, ~32L, zoom)) { // pzopt
                  return true; // pzopt
               } // pzopt
               lightingOnly = true; // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
      if (lightingOnly) { // pzopt
         pzoptOcclusionRebuildsSkipped++; // pzopt
      } // pzopt
      return false; // pzopt
   } // pzopt

   /** pzopt: B48 */
   private void pzoptBr48_prepareChunksForUpdating(int playerIndex) { // pzopt
      float zoom = Core.getInstance().getZoom(playerIndex); // pzopt
      FBORenderCell.PerPlayerData perPlayerData1 = this.perPlayerData[playerIndex]; // pzopt

      for (int i = 0; i < perPlayerData1.onScreenChunks.size(); i++) { // pzopt
         IsoChunk c = perPlayerData1.onScreenChunks.get(i); // pzopt
         FBORenderLevels renderLevels = c.getRenderLevels(playerIndex); // pzopt

         for (int z = c.minLevel; z <= c.maxLevel; z = z + 2 & ~1) { // pzopt: B48, two levels share one texture and its marks: the first of each pair only
            if (z == renderLevels.getMinLevel(z) && renderLevels.isOnScreen(z) && renderLevels.isDirty(z, zoom)) { // pzopt
               // pzopt: zoomRetain. A level waiting for the zoom plan is prepared in the frame the plan bakes it (a zoom-out dirties
               // ~200 levels at once; renderOneLevel prepares the granted ones, pzoptZoomUnprepared). Its bake used to read the // pzopt
               // square flags of its last preparation, whatever had changed since: a house whose roof was hidden (collapsed) // pzopt
               // then baked roofless after the player left it, and roofs stayed up over a player who walked in while a zoom // pzopt
               // was draining (Discord bug report, 2026-10-09, ismaello). A cutaway / collapse change (2048 / 16384) is // pzopt
               // prepared at once, as the bakeScheduler's held levels are below: the occlusion grid reads the flags too. // pzopt
               if (pzoptZoomRetain && pzopt.ZoomRetain.waiting(c, playerIndex, z) && (pzopt.Config.DEV_ZOOM_STALE_FLAGS || !renderLevels.isDirty(z, 2048L | 16384L, zoom))) { // pzopt
                  // pzopt: a level without a texture at either scale may never have been prepared: its flags are all 0, renderOneLevel took it
                  // for occluded, dropped its dirt and its place in the plan, and nothing baked it until something else touched the chunk
                  // (roofs missing after a zoom-out until the player walked in and out, Discord, 2026-10-09 / 12-26). Prepared once, in
                  // its first waiting frame, so its count is real; again when the plan lets it bake (the Unprepared bit).
                  if ((c.pzoptZoomUnprepared[playerIndex] & 1L << (z + 32)) == 0L && !pzopt.Config.DEV_ZOOM_LOSE_LEVELS // pzopt
                        && renderLevels.getFBOForLevel(z, 0.5F) == null && renderLevels.getFBOForLevel(z, 1.0F) == null) { // pzopt
                     this.prepareChunkForUpdating(playerIndex, c, z); // pzopt
                     pzopt.ZoomRetain.firstPrepared++; // pzopt
                  } // pzopt
                  c.pzoptZoomUnprepared[playerIndex] |= 1L << (z + 32); // pzopt
                  continue; // pzopt
               } // pzopt
               if (this.pzoptSchedPlanned && !pzopt.BakeScheduler.get(playerIndex).peek(c, z) && renderLevels.getFBOForLevel(z, zoom) != null // pzopt
                     && !renderLevels.isDirty(z, 512L, zoom) && !renderLevels.isDirty(z, 2048L | 16384L, zoom)) { // pzopt
                  // pzopt: bakeScheduler, a held level keeps its texture and the square flags of its last preparation (they
                  // match what is on screen); a never-textured level is always prepared: the occlusion count reads these // pzopt
                  // flags, and one never prepared counted 0 squares, was skipped as occluded and never baked (holes, td-combo6r). // pzopt
                  // A held cutaway / collapse change (2048 / 16384) is prepared anyway: walking into a building marks every // pzopt
                  // level of its chunks at once and the grants spread them over several frames; the levels still waiting // pzopt
                  // kept the flags of the roof squares, the occlusion grid went on counting that roof as cover over the // pzopt
                  // garage floor below, the already prepared garage level counted 0 rendered squares, was freed as hidden // pzopt
                  // and came back a few frames later: black chunk-shaped holes in the floor for 2-3 frames at every entry // pzopt
                  // (fire department, 2026-10-01, runs ghost-south-*; census ghost-south-census: "hidden" re-creations // pzopt
                  // 5 frames after the burst). With the flags fresh the hidden levels above cull at once and the floor // pzopt
                  // below keeps its texture; only the bake itself waits for its grant. // pzopt
                  continue; // pzopt
               } // pzopt
               c.pzoptZoomUnprepared[playerIndex] &= ~(1L << (z + 32)); // pzopt: zoomRetain, prepared now
               this.prepareChunkForUpdating(playerIndex, c, z); // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
   } // pzopt

   /** pzopt: B48 */
   private void pzoptBr48_pzoptSchedulePlan(int playerIndex, long currentTimeMillis) { // pzopt
      pzopt.BakeScheduler s = pzopt.BakeScheduler.get(playerIndex); // pzopt
      int frameNo = IsoWorld.instance.getFrameNo(); // pzopt
      s.begin(frameNo); // pzopt
      s.cameraLevel(PZMath.fastfloor(IsoCamera.frameState.camCharacterZ)); // pzopt: bakeLevelChangeFrames, a floor change bakes at once
      float zoom = Core.getInstance().getZoom(playerIndex); // pzopt
      int pcx = PZMath.fastfloor(IsoCamera.frameState.camCharacterX / 8.0F); // pzopt
      int pcy = PZMath.fastfloor(IsoCamera.frameState.camCharacterY / 8.0F); // pzopt
      if (pzopt.Config.BAKE_AHEAD_MS > 0) { // pzopt: bakeAheadMs (mc-c2me), nearest first from the chunk the character reaches in bakeAheadMs
         pzopt.TravelAhead pzoptAhead = pzopt.TravelAhead.get(playerIndex); // pzopt
         pzoptAhead.update(IsoCamera.frameState.camCharacterX, IsoCamera.frameState.camCharacterY, System.nanoTime()); // pzopt
         if (pzopt.C2meAb.on(pzopt.C2meAb.BAKE_AHEAD)) { // pzopt
            pcx = pzoptAhead.chunkX(pzopt.Config.BAKE_AHEAD_MS); // pzopt
            pcy = pzoptAhead.chunkY(pzopt.Config.BAKE_AHEAD_MS); // pzopt
         } // pzopt
      } // pzopt
      FBORenderCell.PerPlayerData perPlayerData1s = this.perPlayerData[playerIndex]; // pzopt
      ArrayList<IsoChunk> chunks = perPlayerData1s.onScreenChunks; // pzopt
      for (int i = 0; i < chunks.size(); i++) { // pzopt
         IsoChunk c = chunks.get(i); // pzopt
         FBORenderLevels rl = c.getRenderLevels(playerIndex); // pzopt
         for (int z = c.minLevel; z <= c.maxLevel; z = z + 2 & ~1) { // pzopt: B48, two levels share one texture and its marks: the first of each pair only
            if (z != rl.getMinLevel(z) || !rl.isOnScreen(z) || !rl.isDirty(z, zoom)) { // pzopt
               continue; // pzopt
            } // pzopt
            FBORenderChunk rc = rl.getFBOForLevel(z, zoom); // pzopt
            boolean pzoptWasEmpty = pzopt.EmptyLevels.ON && (c.pzoptEmptyLevels[playerIndex] & pzopt.EmptyLevels.bit(z)) != 0L; // pzopt: emptyLevelSkip
            if (pzopt.EmptyLevels.ON && this.pzoptEmptyLevel(c, rl, z, playerIndex, zoom)) { // pzopt: emptyLevelSkip, renderOneLevel skips it: no grant
               continue; // pzopt
            } // pzopt
            // A level last found fully occluded (renderOneLevel returns before the bake decision) is not offered while the // pzopt
            // occlusion stays as it was. The plan runs before this frame's occlusion pass, so it only reads the stored count // pzopt
            // (writing one from last frame's grid left levels at 0 for good: nothing baked, run td-combo5); a level without // pzopt
            // a texture is always offered (at worst an unused grant). // pzopt
            if (FBORenderOcclusion.getInstance().enabled && rc != null && !perPlayerData1s.occlusionChanged && rl.getRenderedSquaresCount(z) == 0) { // pzopt
               continue; // pzopt
            } // pzopt
            boolean noTexture = rc == null || rl.isDirty(z, 512L, zoom); // pzopt
            int klass; // pzopt
            if ((!noTexture || pzoptWasEmpty) && rl.isDirty(z, 1L | 2L | 4L | 8L | 16L | 64L | 128L | 256L | 4096L | 8192L, zoom)) { // pzopt: pzoptWasEmpty = emptyLevelSkip, the first object in an empty level shows at once
               klass = pzopt.BakeScheduler.MUST; // pzopt
            } else if (noTexture) { // pzopt
               klass = pzopt.BakeScheduler.ARRIVAL; // pzopt
            } else if (rl.isDirty(z, 2048L | 16384L, zoom)) { // pzopt
               klass = pzopt.BakeScheduler.CUTAWAY; // pzopt
            } else if (rl.isDirty(z, pzopt.BakeScheduler.DIRTY_FIRST_SIGHT, zoom)) { // pzopt
               klass = pzopt.BakeScheduler.STRONG; // pzopt: pplUnseenAmbient, a square seen for the first time baked black until now
            } else if (rl.isDirty(z, ~(32L | pzopt.BakeScheduler.DIRTY_SEAM_LOW | pzopt.BakeScheduler.DIRTY_FIRST_SIGHT), zoom)) { // pzopt
               klass = pzopt.BakeScheduler.REDRAW; // pzopt
            } else if (rl.isDirty(z, pzopt.BakeScheduler.DIRTY_SEAM_LOW, zoom)) { // pzopt
               klass = pzopt.BakeScheduler.LIGHT; // seamDirections: a neighbour this level's seams do not read loaded // pzopt
            } else if (pzopt.LightDirt.rebakeNow(c, z, frameNo)) { // pzopt
               klass = pzopt.BakeScheduler.STRONG; // pzopt
            } else { // pzopt
               Long last = this.pzoptLastBakeMs.get(rc); // pzopt
               if (last != null && currentTimeMillis - last < pzopt.Config.LIGHTING_REBAKE_MS) { // pzopt
                  continue; // held like before: the drift shows at the next re-bake // pzopt
               } // pzopt
               klass = pzopt.BakeScheduler.LIGHT; // pzopt
            } // pzopt
            if (pzopt.BakeScheduler.SETTLE && s.settle(c, playerIndex, z, klass, !rl.isDirty(z, ~pzopt.BakeScheduler.SETTLE_DIRT, zoom), Math.max(Math.abs(c.wx - pcx), Math.abs(c.wy - pcy)))) { // pzopt: rebakeSettleMs
               continue; // pzopt: waits for its neighbours, or offered as settled
            } // pzopt
            s.offer(c, z, klass, Math.max(Math.abs(c.wx - pcx), Math.abs(c.wy - pcy))); // pzopt
         } // pzopt
      } // pzopt
      s.plan(s.budget(pzopt.Pacing.capIntervalNs())); // pzopt
   } // pzopt

}
