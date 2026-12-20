package zombie.iso.objects;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.joml.Matrix4f;
import se.krka.kahlua.vm.KahluaTable;
import zombie.GameTime;
import zombie.SandboxOptions;
import zombie.UsedFromLua;
import zombie.WorldSoundManager;
import zombie.Lua.LuaEventManager;
import zombie.audio.parameters.ParameterMeleeHitSurface;
import zombie.audio.parameters.ParameterMeleeHitSurface.Material;
import zombie.characters.BaseCharacterSoundEmitter;
import zombie.characters.Capability;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoSurvivor;
import zombie.characters.IsoZombie;
import zombie.characters.ThumpDamageRender;
import zombie.characters.animals.IsoAnimal;
import zombie.characters.skills.PerkFactory.Perks;
import zombie.core.Core;
import zombie.core.Translator;
import zombie.core.math.PZMath;
import zombie.core.network.ByteBufferReader;
import zombie.core.network.ByteBufferWriter;
import zombie.core.opengl.Shader;
import zombie.core.properties.IsoObjectChange;
import zombie.core.properties.IsoPropertyType;
import zombie.core.properties.PropertyContainer;
import zombie.core.raknet.UdpConnection;
import zombie.core.random.Rand;
import zombie.core.skinnedmodel.model.IsoObjectAnimations;
import zombie.core.skinnedmodel.model.IsoObjectModelDrawer;
import zombie.core.skinnedmodel.model.IsoObjectModelDrawer.RenderStatus;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.TextureDraw;
import zombie.debug.DebugOptions;
import zombie.debug.DebugType;
import zombie.inventory.InventoryItem;
import zombie.inventory.InventoryItemFactory;
import zombie.inventory.types.HandWeapon;
import zombie.inventory.types.Key;
import zombie.iso.BuildingDef;
import zombie.iso.ICurtain;
import zombie.iso.IHasHealth;
import zombie.iso.ILockableDoor;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.SpriteModel;
import zombie.iso.Vector2;
import zombie.iso.IsoObject.VisionResult;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.fboRenderChunk.FBORenderCell;
import zombie.iso.fboRenderChunk.FBORenderChunkManager;
import zombie.iso.fboRenderChunk.FBORenderObjectHighlight;
import zombie.iso.objects.interfaces.BarricadeAble;
import zombie.iso.objects.interfaces.Thumpable;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.iso.weather.fx.WeatherFxMask;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.network.ServerMap;
import zombie.network.PacketTypes.PacketType;
import zombie.network.fields.NetObject;
import zombie.pathfind.PolygonalMap2;
import zombie.scripting.entity.GameEntityScript;
import zombie.scripting.objects.CharacterTrait;
import zombie.scripting.objects.EntityKey;
import zombie.scripting.objects.SoundKey;
import zombie.util.StringUtils;
import zombie.util.Type;
import zombie.vehicles.BaseVehicle;

@UsedFromLua
public class IsoDoor extends IsoObject implements BarricadeAble, Thumpable, IHasHealth, ILockableDoor, IForceableDoor, ICurtain {
   public static final int BREAK_SOUND_RADIUS_ZOMBIE_SERVER = 70;
   public static final int BREAK_SOUND_RADIUS_PLAYER_SERVER = 20;
   public static final int BREAK_SOUND_RADIUS_ZOMBIE = 10;
   public static final int BREAK_SOUND_RADIUS_PLAYER = 20;
   public static final int BREAK_SOUND_ZOMBIE_IGNORE_RADIUS = 4;
   public static final int BREAK_SOUND_PLAYER_IGNORE_RADIUS = 0;
   public static final int FORCING_TOOL_DAMAGE_SAVE = 50;
   public static final float GARAGE_DOOR_CROWBAR_DAMAGE_CHECK_MODIFIER = 3.0F;
   public static final float NORMAL_DOOR_CROWBAR_DAMAGE_CHECK_MODIFIER = 3.0F;
   public int health = 500;
   public boolean lockedByKey;
   private boolean haveKey;
   public boolean locked;
   public int maxHealth = 500;
   public int pushedMaxStrength;
   public int pushedStrength;
   public IsoDoor.DoorType type = IsoDoor.DoorType.WeakWooden;
   private IsoSprite closedSprite;
   public boolean north;
   int gid = -1;
   private boolean open;
   private IsoSprite openSprite;
   private boolean destroyed;
   private boolean hasCurtain;
   private boolean curtainInside;
   private boolean curtainOpen;
   private static final ColorInfo curtainColor = new ColorInfo();
   private short lastPlayerOnlineId = -1;
   private boolean wasTryingToggleLockedDoor;
   private boolean wasTryingToggleBarricadedDoor;
   private static final String METAL_STRING = "Metal";
   private static final int BASE_FORCE_BONUS = 0;
   private static final int BURGLAR_FORCE_BONUS = 20;
   private static final int VERY_STRONG_DOOR_FORCE_MODIFIER = -30;
   private static final int STRONG_DOOR_FORCE_MODIFIER = -15;
   private static final int WEAK_DOOR_FORCE_MODIFIER = 15;
   private static final int VERY_WEAK_DOOR_FORCE_MODIFIER = 30;
   private static final String BREAK_SOUND = "Break";
   private static final ColorInfo stCol = new ColorInfo();
   KahluaTable table;
   public static final Vector2 tempo = new Vector2();
   private IsoSpriteInstance curtainN;
   private IsoSpriteInstance curtainS;
   private IsoSpriteInstance curtainW;
   private IsoSpriteInstance curtainE;
   private IsoSpriteInstance curtainNopen;
   private IsoSpriteInstance curtainSopen;
   private IsoSpriteInstance curtainWopen;
   private IsoSpriteInstance curtainEopen;
   private static final int[] DoubleDoorNorthSpriteOffset = new int[]{5, 3, 4, 4};
   private static final int[] DoubleDoorWestSpriteOffset = new int[]{4, 4, 5, 3};
   private static final int[] DoubleDoorNorthClosedXOffset = new int[]{0, 1, 2, 3};
   private static final int[] DoubleDoorNorthOpenXOffset = new int[]{0, 0, 3, 3};
   private static final int[] DoubleDoorNorthClosedYOffset = new int[]{0, 0, 0, 0};
   private static final int[] DoubleDoorNorthOpenYOffset = new int[]{0, 1, 1, 0};
   private static final int[] DoubleDoorWestClosedXOffset = new int[]{0, 0, 0, 0};
   private static final int[] DoubleDoorWestOpenXOffset = new int[]{0, 1, 1, 0};
   private static final int[] DoubleDoorWestClosedYOffset = new int[]{0, -1, -2, -3};
   private static final int[] DoubleDoorWestOpenYOffset = new int[]{0, 0, -3, -3};

   public IsoDoor(IsoCell cell) {
      super(cell);
   }

   @Override
   public String getObjectName() {
      return "Door";
   }

   @Override
   public boolean isOpen() {
      return this.open;
   }

   @Override
   public void setOpen(boolean open) {
      this.open = open;
   }

   public boolean isBlocked() {
      return !this.isOpen() || this.isBarricaded();
   }

   public boolean isBlocked(GridSquareEdgeFacingDirection facingDirection) {
      return this.getGridSquareEdgeFacingDirection() == facingDirection && this.isBlocked();
   }

   @Override
   public void render(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      if (!this.hasCurtain) {
         super.render(x, y, z, info, bDoAttached, bWallLightingPass, shader);
      } else {
         this.initCurtainSprites();
         IsoDirections edge = this.getSpriteEdge(false);
         this.prerender(x, y, z, info, bDoAttached, bWallLightingPass, edge);
         super.render(x, y, z, info, bDoAttached, bWallLightingPass, shader);
         this.postrender(x, y, z, info, bDoAttached, bWallLightingPass, edge);
      }
   }

   @Override
   public void renderWallTile(
      IsoDirections dir,
      float x,
      float y,
      float z,
      ColorInfo col,
      boolean bDoAttached,
      boolean bWallLightingPass,
      Shader shader,
      Consumer<TextureDraw> texdModifier
   ) {
      this.sx = 0.0F;
      int ddIndex = getDoubleDoorIndex(this);
      if (ddIndex != -1) {
         IsoObject master = null;
         if (ddIndex == 2) {
            master = getDoubleDoorObject(this, 1);
         } else if (ddIndex == 3) {
            master = getDoubleDoorObject(this, 4);
         }

         if (master != null && master.getSpriteModel() != null) {
            this.updateRenderInfoForObjectPicker(x, y, z, col);
            this.sx = 0.0F;
            return;
         }
      }

      if (!this.hasCurtain) {
         super.renderWallTile(dir, x, y, z, col, bDoAttached, bWallLightingPass, shader, texdModifier);
      } else {
         this.initCurtainSprites();
         this.initCurtainColor();
         if (this.getSpriteModel() != null) {
            this.renderCurtainModel(this.isCurtainOpen() ? this.curtainNopen : this.curtainN, this.getX() + 0.5F, this.getY() + 0.5F, this.getZ(), curtainColor);
            super.render(x, y, z, col, bDoAttached, bWallLightingPass, shader);
         } else {
            IsoDirections edge = this.getSpriteEdge(false);
            this.prerender(x, y, z, curtainColor, bDoAttached, bWallLightingPass, edge);
            super.renderWallTile(dir, x, y, z, col, bDoAttached, bWallLightingPass, shader, texdModifier);
            this.postrender(x, y, z, curtainColor, bDoAttached, bWallLightingPass, edge);
         }
      }
   }

   private ColorInfo initCurtainColor() {
      if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         return curtainColor.set(1.0F, 1.0F, 1.0F, 1.0F);
      }

      IsoGridSquare curtainSq = this.getSheetSquare();
      if (curtainSq == null) {
         return curtainColor.set(1.0F, 1.0F, 1.0F, 1.0F);
      }

      ColorInfo lightInfo = curtainSq.getLightInfo(IsoCamera.frameState.playerIndex);
      if (lightInfo == null) {
         return curtainColor.set(1.0F, 1.0F, 1.0F, 1.0F);
      }

      curtainColor.set(lightInfo);
      IsoDirections edge = this.getSpriteEdge(false);

      float interpX = switch (edge) {
         case N -> 0.5F;
         case S -> 0.5F;
         case W -> 0.0F;
         case E -> 1.0F;
         default -> 0.0F;
      };

      float interpY = switch (edge) {
         case N -> 0.0F;
         case S -> 1.0F;
         case W -> 0.5F;
         case E -> 1.5F;
         default -> 0.0F;
      };
      curtainSq.interpolateLight(curtainColor, interpX, interpY);
      curtainColor.a = FBORenderCell.instance.calculateWindowTargetAlpha(IsoCamera.frameState.playerIndex, this, this.getOppositeSquare(), this.isNorth());
      return curtainColor;
   }

   @Override
   public void addToWorld() {
      super.addToWorld();
      IsoObjectAnimations.getInstance().addDancingDoor(this);
   }

   @Override
   public void removeFromWorld() {
      super.removeFromWorld();
      IsoObjectAnimations.getInstance().removeDancingDoor(this);
   }

   public void checkKeyHighlight(int playerIndex) {
      Key key = Key.highlightDoor[playerIndex].key;
      if (key != null) {
         boolean seen = this.square.isSeen(playerIndex);
         if (!seen) {
            IsoGridSquare oppositeSq = this.getOppositeSquare();
            seen = oppositeSq != null && oppositeSq.isSeen(playerIndex);
         }

         if (seen) {
            this.checkKeyId();
            if (this.getKeyId() == key.getKeyId()) {
               this.setHighlighted(playerIndex, true, false);
            }
         }
      }
   }

   private void prerender(float x, float y, float z, ColorInfo col, boolean bDoAttached, boolean bWallLightingPass, IsoDirections edge) {
      switch (edge) {
         case N:
            this.prerender2xN(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case S:
            this.prerender2xS(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case W:
            this.prerender2xW(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case E:
            this.prerender2xE(x, y, z, col, bDoAttached, bWallLightingPass, null);
      }
   }

   private void postrender(float x, float y, float z, ColorInfo col, boolean bDoAttached, boolean bWallLightingPass, IsoDirections edge) {
      switch (edge) {
         case N:
            this.postrender2xN(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case S:
            this.postrender2xS(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case W:
            this.postrender2xW(x, y, z, col, bDoAttached, bWallLightingPass, null);
            break;
         case E:
            this.postrender2xE(x, y, z, col, bDoAttached, bWallLightingPass, null);
      }
   }

   private void prerender2xN(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      if (this.curtainInside) {
         if (!this.north && this.isOpen()) {
            (this.curtainOpen ? this.curtainSopen : this.curtainS)
               .render(null, x, y - 1.0F, z, this.getForwardIsoDirection(), this.offsetX + 7.0F, this.offsetY + (this.curtainOpen ? -28 : -28), info, false);
         }
      } else if (this.north && !this.isOpen()) {
         (this.curtainOpen ? this.curtainSopen : this.curtainS)
            .render(null, x, y - 1.0F, z, this.getForwardIsoDirection(), this.offsetX - 3.0F, this.offsetY + (this.curtainOpen ? -30 : -30), info, false);
      }
   }

   private void postrender2xN(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      if (this.curtainInside) {
         if (this.north && !this.isOpen()) {
            (this.curtainOpen ? this.curtainNopen : this.curtainN)
               .render(null, x, y, z, this.getForwardIsoDirection(), this.offsetX - 20.0F, this.offsetY + (this.curtainOpen ? -20 : -20), info, false);
         }
      } else if (!this.north && this.isOpen()) {
         (this.curtainOpen ? this.curtainNopen : this.curtainN)
            .render(null, x, y, z, this.getForwardIsoDirection(), this.offsetX - 8.0F, this.offsetY + (this.curtainOpen ? -20 : -20), info, false);
      }
   }

   private void prerender2xS(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      assert !this.north && this.isOpen();
      if (!this.curtainInside) {
         (this.curtainOpen ? this.curtainSopen : this.curtainS)
            .render(
               null,
               x,
               y,
               z,
               this.getForwardIsoDirection(),
               this.offsetX + (this.curtainOpen ? -14 : -14),
               this.offsetY + (this.curtainOpen ? -16 : -16),
               info,
               false
            );
      }
   }

   private void postrender2xS(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      assert !this.north && this.isOpen();
      if (this.curtainInside) {
         (this.curtainOpen ? this.curtainNopen : this.curtainN)
            .render(
               null,
               x,
               y + 1.0F,
               z,
               this.getForwardIsoDirection(),
               this.offsetX + (this.curtainOpen ? -28 : -28),
               this.offsetY + (this.curtainOpen ? -8 : -8),
               info,
               false
            );
      }
   }

   private void prerender2xW(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      if (this.curtainInside) {
         if (this.north && this.isOpen()) {
            (this.curtainOpen ? this.curtainEopen : this.curtainE)
               .render(
                  null,
                  x - 1.0F,
                  y,
                  z,
                  this.getForwardIsoDirection(),
                  this.offsetX + (this.curtainOpen ? -32 : -37),
                  this.offsetY + (this.curtainOpen ? -28 : -31),
                  info,
                  false
               );
         }
      } else if (!this.north && !this.isOpen()) {
         (this.curtainOpen ? this.curtainEopen : this.curtainE)
            .render(
               null,
               x - 1.0F,
               y,
               z,
               this.getForwardIsoDirection(),
               this.offsetX + (this.curtainOpen ? -22 : -26),
               this.offsetY + (this.curtainOpen ? -28 : -31),
               info,
               false
            );
      }
   }

   private void postrender2xW(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      if (this.curtainInside) {
         if (!this.north && !this.isOpen()) {
            (this.curtainOpen ? this.curtainWopen : this.curtainW)
               .render(null, x, y, z, this.getForwardIsoDirection(), this.offsetX - 5.0F, this.offsetY + (this.curtainOpen ? -20 : -20), info, false);
         }
      } else if (this.north && this.isOpen()) {
         (this.curtainOpen ? this.curtainWopen : this.curtainW)
            .render(null, x, y, z, this.getForwardIsoDirection(), this.offsetX - 19.0F, this.offsetY + (this.curtainOpen ? -20 : -20), info, false);
      }
   }

   private void prerender2xE(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      assert this.north && this.isOpen();
      if (!this.curtainInside) {
         (this.curtainOpen ? this.curtainEopen : this.curtainE)
            .render(
               null,
               x,
               y,
               z,
               this.getForwardIsoDirection(),
               this.offsetX + (this.curtainOpen ? -13 : -18),
               this.offsetY + (this.curtainOpen ? -15 : -18),
               info,
               false
            );
      }
   }

   private void postrender2xE(float x, float y, float z, ColorInfo info, boolean bDoAttached, boolean bWallLightingPass, Shader shader) {
      assert this.north && this.isOpen();
      if (this.curtainInside) {
         (this.curtainOpen ? this.curtainWopen : this.curtainW)
            .render(
               null,
               x + 1.0F,
               y,
               z,
               this.getForwardIsoDirection(),
               this.offsetX + (this.curtainOpen ? 0 : 0),
               this.offsetY + (this.curtainOpen ? 0 : 0),
               info,
               false
            );
      }
   }

   private void renderCurtainSpriteOrModel(
      IsoSpriteInstance spriteInstance, float x, float y, float z, IsoDirections dir, float offsetX, float offsetY, ColorInfo col, boolean bDoRenderPrep
   ) {
      if (!this.renderCurtainModel(spriteInstance, this.getX() + 0.5F, this.getY() + 0.5F, z, col)) {
         spriteInstance.render(null, x, y, z, dir, offsetX, offsetY, col, bDoRenderPrep);
      }
   }

   private boolean renderCurtainModel(IsoSpriteInstance spriteInstance, float x, float y, float z, ColorInfo col) {
      SpriteModel spriteModel = spriteInstance.getParentSprite().spriteModel;
      if (spriteModel == null) {
         return false;
      }

      float offset = this.sprite.getProperties().isSurfaceOffset() ? this.sprite.getProperties().getSurface() : 0.0F;
      int playerIndex = IsoCamera.frameState.playerIndex;
      ColorInfo colOrig = col;
      float a = col.a;
      float targetAlpha = this.getTargetAlpha(IsoCamera.frameState.playerIndex);
      float alpha = this.getAlpha(IsoCamera.frameState.playerIndex);
      if (alpha < targetAlpha) {
         alpha += IsoSprite.alphaStep;
         if (alpha > targetAlpha) {
            alpha = targetAlpha;
         }
      } else if (alpha > targetAlpha) {
         alpha -= IsoSprite.alphaStep;
         if (alpha < targetAlpha) {
            alpha = targetAlpha;
         }
      }

      if (alpha < 0.0F) {
         alpha = 0.0F;
      }

      if (alpha > 1.0F) {
         alpha = 1.0F;
      }

      this.setAlpha(IsoCamera.frameState.playerIndex, alpha);
      col.a = col.a * this.getAlpha(IsoCamera.frameState.playerIndex);
      if (DebugOptions.instance.fboRenderChunk.forceAlphaAndTargetOne.getValue()) {
         col.a = 1.0F;
      }

      boolean bHighlighted = FBORenderObjectHighlight.getInstance().shouldRenderObjectHighlight(this);
      if (bHighlighted) {
         stCol.set(this.getHighlightColor(playerIndex));
         if (this.isBlink()) {
            stCol.a *= Core.blinkAlpha; // pzopt: decompiler fix, one read of stCol as in the jar
         }

         stCol.r = col.r * (1.0F - stCol.a) + this.getHighlightColor(playerIndex).r * stCol.a;
         stCol.g = col.g * (1.0F - stCol.a) + this.getHighlightColor(playerIndex).g * stCol.a;
         stCol.b = col.b * (1.0F - stCol.a) + this.getHighlightColor(playerIndex).b * stCol.a;
         stCol.a = col.a;
         col = stCol;
      }

      if (FBORenderCell.instance.isBlackedOutBuildingSquare(this.getSquare())) {
         alpha = 1.0F - FBORenderCell.instance.getBlackedOutRoomFadeRatio(this.getSquare());
         col = stCol.set(col.r * alpha, col.g * alpha, col.b * alpha, col.a);
      }

      IsoDirections edge = this.getSpriteEdge(true);
      if (IsoBarricade.GetBarricadeOnSquare(this.getSquare(), edge) != null) {
         x += edge.dx() * -0.07F;
         y += edge.dy() * -0.07F;
      }

      float oldScale = spriteModel.scale;
      spriteModel.scale = 1.5F;
      String attachmentName = this.curtainInside ? "curtain1" : "curtain2";
      Matrix4f xfrm = IsoObjectAnimations.getInstance().getAttachmentTransform(this, attachmentName, BaseVehicle.allocMatrix4f());
      ObjectRenderEffects renderEffects = this.getObjectRenderEffectsToApply();
      RenderStatus renderStatus;
      if (renderEffects == null) {
         renderStatus = IsoObjectModelDrawer.renderMain(spriteModel, x, y, z, col, this.getRenderYOffset() + offset, this.getSpriteModel(), xfrm, false, true);
      } else {
         renderStatus = IsoObjectModelDrawer.renderMain(
            spriteModel,
            x + (float)renderEffects.x1 * 1.5F,
            y + (float)renderEffects.y1 * 1.5F,
            z,
            col,
            this.getRenderYOffset() + offset,
            this.getSpriteModel(),
            xfrm,
            false,
            true
         );
      }

      BaseVehicle.releaseMatrix4f(xfrm);
      spriteModel.scale = oldScale;
      colOrig.a = a;
      if (renderStatus == RenderStatus.Loading && FBORenderChunkManager.instance.isCaching()) {
         FBORenderCell.instance.handleDelayedLoading(this);
         return true;
      } else {
         return renderStatus == RenderStatus.Ready;
      }
   }

   public IsoDirections getSpriteEdge(boolean ignoreOpen) {
      if (this.isOpen() && !ignoreOpen) {
         PropertyContainer properties = this.getProperties();
         if (properties != null && properties.has(IsoPropertyType.GARAGE_DOOR)) {
            return this.north ? IsoDirections.N : IsoDirections.W;
         } else if (properties != null && properties.has(IsoFlagType.attachedE)) {
            return IsoDirections.E;
         } else if (properties != null && properties.has(IsoFlagType.attachedS)) {
            return IsoDirections.S;
         } else {
            return this.north ? IsoDirections.W : IsoDirections.N;
         }
      } else {
         return this.north ? IsoDirections.N : IsoDirections.W;
      }
   }

   public IsoDoor(IsoCell cell, IsoGridSquare gridSquare, IsoSprite gid, boolean north) {
      this.setOpen(gid.getProperties().has(IsoFlagType.open));
      this.outlineOnMouseover = true;
      this.pushedMaxStrength = this.pushedStrength = 2500;
      int openSpriteOffset = 2;
      if (gid.getProperties().has(IsoPropertyType.DOUBLE_DOOR)) {
         openSpriteOffset = 4;
      }

      if (gid.getProperties().has(IsoPropertyType.GARAGE_DOOR)) {
         openSpriteOffset = 8;
      }

      this.closedSprite = this.isOpen() ? IsoSprite.getSprite(IsoSpriteManager.instance, gid, -openSpriteOffset) : gid;
      this.openSprite = this.isOpen() ? gid : IsoSprite.getSprite(IsoSpriteManager.instance, gid, openSpriteOffset);
      this.sprite = this.isOpen() ? this.openSprite : this.closedSprite;
      this.square = gridSquare;
      this.north = north;
      switch (this.type) {
         case WeakWooden:
            this.maxHealth = this.health = 500;
            break;
         case StrongWooden:
            this.maxHealth = this.health = 800;
      }

      if (this.getProperties().has("forceLocked")) {
         this.maxHealth = this.health = 2000;
      }

      if (this.getSprite().getName() != null && this.getSprite().getName().contains("fences")) {
         this.maxHealth = this.health = 100;
      }

      int randLock = 69;
      if (SandboxOptions.instance.lockedHouses.getValue() == 1) {
         randLock = -1;
      } else if (SandboxOptions.instance.lockedHouses.getValue() == 2) {
         randLock = 5;
      } else if (SandboxOptions.instance.lockedHouses.getValue() == 3) {
         randLock = 10;
      } else if (SandboxOptions.instance.lockedHouses.getValue() == 4) {
         randLock = 50;
      } else if (SandboxOptions.instance.lockedHouses.getValue() == 5) {
         randLock = 60;
      } else if (SandboxOptions.instance.lockedHouses.getValue() == 6) {
         randLock = 70;
      }

      if (randLock > -1) {
         this.locked = Rand.Next(100) < randLock;
         if (this.locked && Rand.Next(3) == 0) {
            this.lockedByKey = true;
         }
      }

      if (this.getProperties().has("forceLocked")) {
         this.locked = true;
         this.lockedByKey = true;
      }

      if (this.isOpen()) {
         this.locked = false;
         this.lockedByKey = false;
      }
   }

   public IsoDoor(IsoCell cell, IsoGridSquare gridSquare, String gid, boolean north) {
      this.outlineOnMouseover = true;
      this.pushedMaxStrength = this.pushedStrength = 2500;
      IsoSprite existing = IsoSpriteManager.instance.namedMap.get(gid);
      if (existing != null && existing.getProperties().has(IsoFlagType.open)) {
         this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 0);
         this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, -2);
         this.setOpen(true);
      } else {
         this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 0);
         this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 2);
         this.setOpen(false);
      }

      IsoSprite validSprite = this.isOpen() ? this.openSprite : this.closedSprite;
      String garageDoor = validSprite.getProperties().get(IsoPropertyType.GARAGE_DOOR);
      if (garageDoor != null) {
         int index = Integer.parseInt(garageDoor);
         if (index <= 3) {
            this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 8);
         } else {
            this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, -8);
         }
      }

      this.sprite = this.isOpen() ? this.openSprite : this.closedSprite;
      this.square = gridSquare;
      this.north = north;
      switch (this.type) {
         case WeakWooden:
            this.maxHealth = this.health = 500;
            break;
         case StrongWooden:
            this.maxHealth = this.health = 800;
      }

      if (this.getSprite().getName() != null && this.getSprite().getName().contains("fences")) {
         this.maxHealth = this.health = 100;
      }
   }

   public IsoDoor(IsoCell cell, IsoGridSquare gridSquare, String gid, boolean north, KahluaTable table) {
      this.outlineOnMouseover = true;
      this.pushedMaxStrength = this.pushedStrength = 2500;
      this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 0);
      this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 2);
      this.table = table;
      this.sprite = this.closedSprite;
      String garageDoor = this.sprite.getProperties().get(IsoPropertyType.GARAGE_DOOR);
      if (garageDoor != null) {
         int index = Integer.parseInt(garageDoor);
         if (index <= 3) {
            this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, 8);
         } else {
            this.openSprite = this.sprite;
            this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, gid, -8);
         }
      }

      this.square = gridSquare;
      this.north = north;
      switch (this.type) {
         case WeakWooden:
            this.maxHealth = this.health = 500;
            break;
         case StrongWooden:
            this.maxHealth = this.health = 800;
      }

      if (this.getSprite().getName() != null && this.getSprite().getName().contains("fences")) {
         this.maxHealth = this.health = 100;
      }
   }

   @Override
   public void load(ByteBuffer input, int worldVersion, boolean isDebugSave) throws IOException {
      super.load(input, worldVersion, isDebugSave);
      this.setOpen(input.get() != 0);
      this.locked = input.get() != 0;
      this.north = input.get() != 0;
      this.health = input.getInt();
      this.maxHealth = input.getInt();
      this.closedSprite = IsoSprite.getSprite(IsoSpriteManager.instance, input.getInt());
      this.openSprite = IsoSprite.getSprite(IsoSpriteManager.instance, input.getInt());
      this.outlineOnMouseover = true;
      this.pushedMaxStrength = this.pushedStrength = 2500;
      this.keyId = input.getInt();
      this.lockedByKey = input.get() != 0;
      byte b = input.get();
      if ((b & 1) != 0) {
         this.hasCurtain = true;
         this.curtainOpen = (b & 2) != 0;
         this.curtainInside = (b & 4) != 0;
      }
   }

   @Override
   public void save(ByteBuffer output, boolean isDebugSave) throws IOException {
      super.save(output, isDebugSave);
      output.put((byte)(this.isOpen() ? 1 : 0));
      output.put((byte)(this.locked ? 1 : 0));
      output.put((byte)(this.north ? 1 : 0));
      output.putInt(this.health);
      output.putInt(this.maxHealth);
      output.putInt(this.closedSprite.id);
      output.putInt(this.openSprite.id);
      output.putInt(this.getKeyId());
      output.put((byte)(this.isLockedByKey() ? 1 : 0));
      byte b = 0;
      if (this.hasCurtain) {
         b = (byte)(b | 1);
         if (this.curtainOpen) {
            b = (byte)(b | 2);
         }

         if (this.curtainInside) {
            b = (byte)(b | 4);
         }
      }

      output.put(b);
   }

   @Override
   public void saveState(ByteBuffer bb) throws IOException {
      bb.put((byte)(this.isOpen() ? 1 : 0));
      bb.put((byte)(this.locked ? 1 : 0));
      bb.put((byte)(this.lockedByKey ? 1 : 0));
      bb.putInt(this.checkKeyId());
   }

   @Override
   public void loadState(ByteBuffer bb) throws IOException {
      boolean open = bb.get() != 0;
      boolean locked = bb.get() != 0;
      boolean lockedByKey = bb.get() != 0;
      if (open != this.isOpen()) {
         this.setOpen(open);
         this.sprite = open ? this.openSprite : this.closedSprite;
      }

      if (locked != this.locked) {
         this.locked = locked;
      }

      if (lockedByKey != this.lockedByKey) {
         this.lockedByKey = lockedByKey;
      }

      this.setKeyId(bb.getInt());
   }

   @Override
   public boolean isDestroyed() {
      return this.destroyed;
   }

   @Override
   public boolean IsOpen() {
      return this.isOpen();
   }

   public boolean IsStrengthenedByPushedItems() {
      return false;
   }

   @Override
   public boolean onMouseLeftClick(int x, int y) {
      return false;
   }

   @Override
   public boolean TestPathfindCollide(IsoMovingObject obj, IsoGridSquare from, IsoGridSquare to) {
      boolean north = this.north;
      if (!this.isBarricaded()) {
         return false;
      } else if (obj instanceof IsoSurvivor isoSurvivor && isoSurvivor.getInventory().contains("Hammer")) {
         return false;
      } else {
         if (this.isOpen()) {
            north = !north;
         }

         if (from == this.square) {
            if (north && to.getY() < from.getY()) {
               return true;
            }

            if (!north && to.getX() < from.getX()) {
               return true;
            }
         } else {
            if (north && to.getY() > from.getY()) {
               return true;
            }

            if (!north && to.getX() > from.getX()) {
               return true;
            }
         }

         return false;
      }
   }

   @Override
   public boolean TestCollide(IsoMovingObject obj, IsoGridSquare from, IsoGridSquare to) {
      boolean north = this.north;
      if (this.isOpen()) {
         return false;
      }

      if (from == this.square) {
         if (north && to.getY() < from.getY()) {
            if (obj != null) {
               obj.collideWith(this);
            }

            return true;
         }

         if (!north && to.getX() < from.getX()) {
            if (obj != null) {
               obj.collideWith(this);
            }

            return true;
         }
      } else {
         if (north && to.getY() > from.getY()) {
            if (obj != null) {
               obj.collideWith(this);
            }

            return true;
         }

         if (!north && to.getX() > from.getX()) {
            if (obj != null) {
               obj.collideWith(this);
            }

            return true;
         }
      }

      return false;
   }

   @Override
   public VisionResult TestVision(IsoGridSquare from, IsoGridSquare to) {
      boolean doorTrans = this.sprite != null && this.sprite.getProperties().has(IsoPropertyType.DOOR_TRANS);
      if (this.sprite != null && this.sprite.getProperties().has(IsoPropertyType.GARAGE_DOOR) && this.isOpen()) {
         doorTrans = true;
      }

      if (this.isOpen()) {
         doorTrans = true;
      } else if (this.hasCurtain && !this.curtainOpen) {
         doorTrans = false;
      }

      boolean north = this.north;
      if (this.isOpen()) {
         north = !north;
      }

      if (to.getZ() != from.getZ()) {
         return VisionResult.NoEffect;
      }

      if (from == this.square) {
         if (north && to.getY() < from.getY()) {
            if (doorTrans) {
               return VisionResult.Unblocked;
            }

            return VisionResult.Blocked;
         }

         if (!north && to.getX() < from.getX()) {
            if (doorTrans) {
               return VisionResult.Unblocked;
            }

            return VisionResult.Blocked;
         }
      } else {
         if (north && to.getY() > from.getY()) {
            if (doorTrans) {
               return VisionResult.Unblocked;
            }

            return VisionResult.Blocked;
         }

         if (!north && to.getX() > from.getX()) {
            if (doorTrans) {
               return VisionResult.Unblocked;
            }

            return VisionResult.Blocked;
         }
      }

      return VisionResult.NoEffect;
   }

   @Override
   public void Thump(IsoMovingObject thumper, int thumpEventCount) {
      if (!this.isDestroyed()) {
         if (thumper instanceof IsoGameCharacter isoGameCharacter) {
            Thumpable thumpable = this.getThumpableFor(isoGameCharacter);
            if (thumpable == null) {
               return;
            }

            if (thumpable != this) {
               thumpable.Thump(thumper);
               return;
            }
         }

         if (thumper instanceof IsoZombie isoZombie) {
            if (isoZombie.cognition == 1
               && !this.isOpen()
               && (!this.locked || thumper.getCurrentSquare() != null && !thumper.getCurrentSquare().has(IsoFlagType.exterior))) {
               this.ToggleDoor((IsoGameCharacter)thumper);
               if (this.isOpen()) {
                  return;
               }
            }

            if (GameClient.client) {
               if (isoZombie.isLocal()) {
                  GameClient.connection.thumpHits.put(isoZombie.getOnlineID(), this);
               }

               return;
            }

            int tot = thumper.getSurroundingThumpers();
            int mult = thumpEventCount;
            int oldHealth = this.getHealth();
            if (tot >= 2) {
               this.DirtySlice();
               this.Damage(isoZombie.strength * mult);
               if (SandboxOptions.instance.lore.strength.getValue() == 1) {
                  this.Damage(tot * 2 * mult);
               }
            }

            WorldSoundManager.instance.addSound(thumper, this.square.getX(), this.square.getY(), this.square.getZ(), 20, 20, true, 4.0F, 15.0F);
            this.setRenderEffect(RenderEffectType.Hit_Door, true);
            if (DebugOptions.instance.zombieRenderThump.getValue()) {
               ThumpDamageRender.instance.thump(thumper, oldHealth - this.getHealth(), this.getHealth());
            }
         }

         if (this.health <= 0) {
            this.destroy(thumper instanceof IsoGameCharacter owner ? owner : null);
         }
      }
   }

   @Override
   public Thumpable getThumpableFor(IsoGameCharacter chr) {
      IsoBarricade barricade = this.getBarricadeForCharacter(chr);
      if (barricade != null) {
         return barricade;
      } else {
         barricade = this.getBarricadeOppositeCharacter(chr);
         if (barricade != null) {
            return barricade;
         } else {
            return !this.isDestroyed() && !this.IsOpen() ? this : null;
         }
      }
   }

   @Override
   public float getThumpCondition() {
      return this.getMaxHealth() <= 0 ? 0.0F : (float)PZMath.clamp(this.getHealth(), 0, this.getMaxHealth()) / this.getMaxHealth();
   }

   @Override
   public void WeaponHit(IsoGameCharacter owner, HandWeapon weapon) {
      IsoPlayer player = Type.tryCastTo(owner, IsoPlayer.class);
      if (GameClient.client) {
         this.setRenderEffect(RenderEffectType.Hit_Door, true);
      } else {
         Thumpable thumpable = this.getThumpableFor(owner);
         if (thumpable != null) {
            if (thumpable instanceof IsoBarricade) {
               thumpable.WeaponHit(owner, weapon);
            } else {
               LuaEventManager.triggerEvent("OnWeaponHitThumpable", owner, weapon, this);
               if (!this.isOpen()) {
                  if (!this.isDestroyed()) {
                     int perk = owner.getPerkLevel(Perks.Strength);
                     float mod = 1.0F;
                     if (perk == 0) {
                        mod = 0.5F;
                     } else if (perk == 1) {
                        mod = 0.63F;
                     } else if (perk == 2) {
                        mod = 0.76F;
                     } else if (perk == 3) {
                        mod = 0.89F;
                     } else if (perk == 4) {
                        mod = 1.02F;
                     }

                     if (perk == 6) {
                        mod = 1.15F;
                     } else if (perk == 7) {
                        mod = 1.27F;
                     } else if (perk == 8) {
                        mod = 1.3F;
                     } else if (perk == 9) {
                        mod = 1.45F;
                     } else if (perk == 10) {
                        mod = 1.7F;
                     }

                     this.Damage((int)(weapon.getDoorDamage() * 2.0F * mod));
                     this.setRenderEffect(RenderEffectType.Hit_Door, true);
                     if (Rand.Next(10) == 0) {
                        this.Damage((int)(weapon.getDoorDamage() * 6.0F * mod));
                     }

                     float delta = GameTime.getInstance().getThirtyFPSMultiplier();
                     switch (owner.getPerkLevel(Perks.Fitness)) {
                        case 0:
                           owner.exert(0.01F * delta);
                           break;
                        case 1:
                           owner.exert(0.007F * delta);
                           break;
                        case 2:
                           owner.exert(0.0065F * delta);
                           break;
                        case 3:
                           owner.exert(0.006F * delta);
                           break;
                        case 4:
                           owner.exert(0.005F * delta);
                           break;
                        case 5:
                           owner.exert(0.004F * delta);
                           break;
                        case 6:
                           owner.exert(0.0035F * delta);
                           break;
                        case 7:
                           owner.exert(0.003F * delta);
                           break;
                        case 8:
                           owner.exert(0.0025F * delta);
                           break;
                        case 9:
                           owner.exert(0.002F * delta);
                     }

                     this.DirtySlice();
                     if (weapon.getDoorHitSound() != null) {
                        Material material = ParameterMeleeHitSurface.getMaterialFromString(this.getSoundPrefix());
                        if (GameServer.server) {
                           GameServer.sendCharacterSound(owner, weapon.getDoorHitSound(), (byte)0, material);
                        } else {
                           if (player != null) {
                              player.setMeleeHitSurface(material);
                           }

                           owner.getEmitter().playSound(weapon.getDoorHitSound(), this);
                        }
                     }

                     WorldSoundManager.instance.addSound(owner, this.square.getX(), this.square.getY(), this.square.getZ(), 20, 20, false, 0.0F, 15.0F);
                     if (!this.IsStrengthenedByPushedItems() && this.health <= 0
                        || this.IsStrengthenedByPushedItems() && this.health <= -this.pushedMaxStrength) {
                        this.destroy(owner);
                     }
                  }
               }
            }
         }
      }
   }

   public void damageCheck(IsoGameCharacter owner) {
      if (this.health <= 0) {
         this.destroy(owner);
      }
   }

   public void destroy(IsoGameCharacter owner) {
      if (owner != null) {
         boolean bZombie = owner instanceof IsoZombie;
         if (bZombie && this.getSquare().getBuilding() != null) {
            this.getSquare().getBuilding().forceAwake();
         }

         this.playDoorSound(owner.getEmitter(), "Break");
         if (GameServer.server) {
            GameServer.PlayWorldSoundServer(owner, this.getBreakSound(), false, this.getSquare(), 0.2F, bZombie ? 70.0F : 20.0F, 1.1F, true);
         }

         WorldSoundManager.instance
            .addSound(
               bZombie ? null : owner, this.square.getX(), this.square.getY(), this.square.getZ(), bZombie ? 10 : 20, 20, bZombie, bZombie ? 4.0F : 0.0F, 15.0F
            );
      }

      if (!destroyDoubleDoor(this) && !destroyGarageDoor(this)) {
         if (owner instanceof IsoPlayer) {
            LuaEventManager.triggerEvent("OnContainerUpdate");
         }

         this.destroy();
      }
   }

   public void destroy() {
      if (this.sprite != null && this.sprite.getProperties().has(IsoPropertyType.GARAGE_DOOR)) {
         this.destroyed = true;
         this.square.transmitRemoveItemFromSquare(this);
      } else {
         PropertyContainer props = this.getProperties();
         if (props != null) {
            String material = props.get("Material");
            String material2 = props.get("Material2");
            String material3 = props.get("Material3");
            if (StringUtils.isNullOrEmpty(material) && StringUtils.isNullOrEmpty(material2) && StringUtils.isNullOrEmpty(material3)) {
               int numPlanks = Rand.Next(2) + 1;

               for (int i = 0; i < numPlanks; i++) {
                  this.square.AddWorldInventoryItem("Base.Plank", 0.0F, 0.0F, 0.0F);
               }
            } else {
               this.addItemsFromProperties();
            }

            InventoryItem item = InventoryItemFactory.CreateItem("Base.Doorknob");
            item.setKeyId(this.checkKeyId());
            this.square.AddWorldInventoryItem(item, 0.0F, 0.0F, 0.0F);
            int numHinges = Rand.Next(3);

            for (int i = 0; i < numHinges; i++) {
               this.square.AddWorldInventoryItem("Base.Hinge", 0.0F, 0.0F, 0.0F);
            }

            if (this.hasCurtain) {
               this.square.AddWorldInventoryItem("Base.Sheet", 0.0F, 0.0F, 0.0F);
            }

            this.destroyed = true;
            this.square.transmitRemoveItemFromSquare(this);
         }
      }
   }

   public IsoGridSquare getOtherSideOfDoor(IsoGameCharacter chr) {
      if (this.north) {
         return chr.getCurrentSquare().getRoom() == this.square.getRoom()
            ? IsoWorld.instance.currentCell.getGridSquare(this.square.getX(), this.square.getY() - 1, this.square.getZ())
            : IsoWorld.instance.currentCell.getGridSquare(this.square.getX(), this.square.getY(), this.square.getZ());
      } else {
         return chr.getCurrentSquare().getRoom() == this.square.getRoom()
            ? IsoWorld.instance.currentCell.getGridSquare(this.square.getX() - 1, this.square.getY(), this.square.getZ())
            : IsoWorld.instance.currentCell.getGridSquare(this.square.getX(), this.square.getY(), this.square.getZ());
      }
   }

   @Deprecated
   public boolean isExteriorDoor(IsoGameCharacter chr) {
      return this.isExterior();
   }

   public boolean isExterior() {
      IsoGridSquare sq = this.getSquare();
      IsoGridSquare sqOtherSide = this.getOppositeSquare();
      if (sqOtherSide == null) {
         return false;
      } else {
         return sq.has(IsoFlagType.exterior) && sqOtherSide.getBuilding() != null && sqOtherSide.getBuilding().getDef() != null
            ? true
            : sq.getBuilding() != null && sq.getBuilding().getDef() != null && sqOtherSide.has(IsoFlagType.exterior);
      }
   }

   @Override
   public boolean isHoppable() {
      if (this.IsOpen()) {
         return false;
      }

      if (this.closedSprite == null) {
         return false;
      }

      PropertyContainer props = this.closedSprite.getProperties();
      return props.has(IsoFlagType.HoppableN) || props.has(IsoFlagType.HoppableW);
   }

   @Override
   public boolean canClimbOver(IsoGameCharacter chr) {
      if (this.square == null) {
         return false;
      } else {
         return !this.isHoppable() ? false : chr == null || IsoWindow.canClimbThroughHelper(chr, this.getSquare(), this.getOppositeSquare(), this.north);
      }
   }

   private boolean canBeOpenFromInside(IsoGameCharacter chr) {
      return chr instanceof IsoPlayer
         && !chr.isOutside()
         && (chr.getCurrentSquare().getRoom() == this.getSquare().getRoom() || chr.getCurrentSquare().getRoom() == this.getOppositeSquare().getRoom())
         && !this.getProperties().has("forceLocked");
   }

   @Override
   public boolean couldBeOpen(IsoGameCharacter chr) {
      if (chr instanceof IsoAnimal) {
         return false;
      } else if (this.isBarricaded()) {
         return false;
      } else if (this.canBeOpenFromInside(chr)) {
         return true;
      } else if (chr instanceof IsoPlayer
         && !DebugOptions.instance.cheat.door.unlock.getValue()
         && (this.isLockedByKey() || this.getModData().rawget("CustomLock") instanceof Boolean customLock && customLock)
         && chr.getInventory().haveThisKeyId(this.getKeyId()) == null) {
         return false;
      } else {
         return this.isObstructed() ? false : !Core.getInstance().isTutorial() || !this.isLockedByKey();
      }
   }

   public void ToggleDoorActual(IsoGameCharacter chr) {
      IsoPlayer player = Type.tryCastTo(chr, IsoPlayer.class);
      if (chr != null && !(chr instanceof IsoAnimal)) {
         if (GameClient.client || GameServer.server) {
            short onlineID = chr.getOnlineID();
            this.forEachDoorObject(object -> object.lastPlayerOnlineId = onlineID);
         }

         if (GameServer.server && chr instanceof IsoPlayer && player.getRole().hasCapability(Capability.CanOpenLockedDoors)) {
            this.locked = false;
            this.setLockedByKey(false);
         }

         if (Core.debug && DebugOptions.instance.cheat.door.unlock.getValue()) {
            this.locked = false;
            this.setLockedByKey(false);
         }

         if (this.isHoppable()) {
            this.locked = false;
            this.setLockedByKey(false);
         }

         this.setWasTryingToggleLockedDoor(false);
         this.setWasTryingToggleBarricadedDoor(false);
         if (this.isBarricaded()) {
            this.TriggerBarricadedDoor(chr);
            this.setWasTryingToggleBarricadedDoor(true);
            this.sync(this.isOpen() ? 1 : 0);
         } else {
            this.checkKeyId();
            if (this.locked && !this.lockedByKey && this.getKeyId() != -1) {
               this.lockedByKey = true;
            }

            if (chr instanceof IsoPlayer isoPlayer) {
               if (!this.isOpen()) {
                  isoPlayer.timeSinceOpenDoor = 0.0F;
               } else {
                  isoPlayer.timeSinceCloseDoor = 0.0F;
               }
            }

            this.DirtySlice();
            IsoGridSquare.recalcLightTime = -1.0F;
            Core.dirtyGlobalLightsCount++;
            GameTime.instance.lightSourceUpdate = 100.0F;
            this.square.InvalidateSpecialObjectPaths();
            if (this.canBeOpenFromInside(chr)) {
               this.locked = false;
               this.setLockedByKey(false);
            }

            if (chr instanceof IsoPlayer
               && (this.isLockedByKey() || this.getModData().rawget("CustomLock") instanceof Boolean customLock && customLock)
               && !this.isOpen()) {
               if (chr.getInventory().haveThisKeyId(this.getKeyId()) == null) {
                  this.TriggerLockedDoor(chr);
                  this.setWasTryingToggleLockedDoor(true);
                  this.sync(this.isOpen() ? 1 : 0);
                  return;
               }

               this.playDoorSound(chr.getEmitter(), "Unlock");
               if (!pzopt.BugFixes.DOOR_OPEN_TWICE) this.playDoorSound(chr.getEmitter(), "Open"); // pzopt: bugfix 403, it opens below, with its sound, or is blocked
               this.locked = false;
               this.setLockedByKey(false);
            }

            boolean bUnlock = chr.getInventory().haveThisKeyId(this.getKeyId()) != null;
            if (chr instanceof IsoPlayer && this.getSprite().getProperties().has(IsoPropertyType.GARAGE_DOOR)) {
               boolean bInteriorSide = this.getSprite().getProperties().has("InteriorSide");
               if (bInteriorSide) {
                  bUnlock = this.north ? chr.getY() >= this.getY() : chr.getX() >= this.getX();
               } else {
                  bUnlock = this.north ? chr.getY() < this.getY() : chr.getX() < this.getX();
               }
            }

            if (this.locked && !bUnlock && !this.isOpen()) {
               this.playDoorSound(chr.getEmitter(), "Locked");
               this.setRenderEffect(RenderEffectType.Hit_Door, true);
            } else if (!this.getSprite().getProperties().has(IsoPropertyType.DOUBLE_DOOR)) {
               if (this.getSprite().getProperties().has(IsoPropertyType.GARAGE_DOOR)) {
                  if (isGarageDoorObstructed(this)) {
                     this.playDoorSound(chr.getEmitter(), "Blocked");
                     chr.setHaloNote(Translator.getText("IGUI_PlayerText_DoorBlocked"), 255, 255, 255, 256.0F);
                  } else {
                     boolean wasOpen = this.isOpen();
                     toggleGarageDoor(this, true);
                     if (wasOpen != this.isOpen()) {
                        this.playDoorSound(chr.getEmitter(), this.isOpen() ? "Open" : "Close");
                     }

                     if (player.isLocalPlayer()) {
                        player.triggerMusicIntensityEvent(this.isOpen() ? "DoorOpen" : "DoorClose");
                     }
                  }
               } else if (this.isObstructed()) {
                  this.playDoorSound(chr.getEmitter(), "Blocked");
                  chr.setHaloNote(Translator.getText("IGUI_PlayerText_DoorBlocked"), 255, 255, 255, 256.0F);
               } else {
                  this.locked = false;
                  this.setLockedByKey(false);
                  if (chr instanceof IsoPlayer) {
                     for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
                        LosUtil.cachecleared[pn] = true;
                     }

                     IsoGridSquare.setRecalcLightTime(-1.0F);
                  }

                  this.setOpen(!this.isOpen());
                  WeatherFxMask.forceMaskUpdateAll();
                  this.sprite = this.closedSprite;
                  if (this.isOpen()) {
                     this.playDoorSound(chr.getEmitter(), "Open");
                     this.sprite = this.openSprite;
                  } else {
                     this.playDoorSound(chr.getEmitter(), "Close");
                  }

                  this.square.RecalcAllWithNeighbours(true);
                  this.sync(this.isOpen() ? 1 : 0);
                  PolygonalMap2.instance.squareChanged(this.square);
                  LuaEventManager.triggerEvent("OnContainerUpdate");
                  this.invalidateRenderChunkLevel(256L);
                  if (player.isLocalPlayer()) {
                     player.triggerMusicIntensityEvent(this.isOpen() ? "DoorOpen" : "DoorClose");
                  }

                  this.PlayAnimation();
               }
            } else if (isDoubleDoorObstructed(this)) {
               this.playDoorSound(chr.getEmitter(), "Blocked");
               chr.setHaloNote(Translator.getText("IGUI_PlayerText_DoorBlocked"), 255, 255, 255, 256.0F);
            } else {
               boolean wasOpen = this.isOpen();
               toggleDoubleDoor(this, true);
               if (wasOpen != this.isOpen()) {
                  this.playDoorSound(chr.getEmitter(), this.isOpen() ? "Open" : "Close");
                  if (player.isLocalPlayer()) {
                     player.triggerMusicIntensityEvent(this.isOpen() ? "DoorOpen" : "DoorClose");
                  }
               }
            }
         }
      }
   }

   private void setWasTryingToggleLockedDoor(boolean b) {
      this.forEachDoorObject(object -> object.wasTryingToggleLockedDoor = b);
   }

   private void setWasTryingToggleBarricadedDoor(boolean b) {
      this.forEachDoorObject(object -> object.wasTryingToggleBarricadedDoor = b);
   }

   private void PlayAnimation() {
      SpriteModel spriteModel1 = this.getSpriteModel();
      if (spriteModel1 != null && spriteModel1.animationName != null) {
         IsoObjectAnimations.getInstance().addObject(this, spriteModel1, this.isOpen() ? "Open" : "Close");
      }

      this.setAnimating(true);
   }

   private void TriggerLockedDoor(IsoGameCharacter chr) {
      this.playDoorSound(chr.getEmitter(), "Locked");
      this.setRenderEffect(RenderEffectType.Hit_Door, true);
   }

   private void TriggerBarricadedDoor(IsoGameCharacter chr) {
      this.playDoorSound(chr.getEmitter(), "Blocked");
      if (chr instanceof IsoPlayer player && player.isLocalPlayer()) {
         chr.setHaloNote(Translator.getText("IGUI_PlayerText_DoorBarricaded"), 255, 255, 255, 256.0F);
      }

      this.setRenderEffect(RenderEffectType.Hit_Door, true);
   }

   @Override
   public void syncIsoObjectSend(ByteBufferWriter b) {
      b.putInt(this.square.getX());
      b.putInt(this.square.getY());
      b.putInt(this.square.getZ());
      b.putByte(this.square.getObjects().indexOf(this));
      b.putBoolean(true);
      b.putBoolean(false);
      b.putByte(IsoObject.factoryGetClassID(this.getObjectName()));
      b.putBoolean(this.isOpen());
      b.putBoolean(this.locked);
      b.putBoolean(this.lockedByKey);
      b.putBoolean(this.wasTryingToggleLockedDoor);
      b.putBoolean(this.wasTryingToggleBarricadedDoor);
      b.putInt(this.health);
      b.putShort(this.lastPlayerOnlineId);
      if (b.putBoolean(this.getSprite().getProperties().has(IsoPropertyType.GARAGE_DOOR))) {
         ArrayList<NetObject> doorParts = new ArrayList<>();
         doorParts.add(new NetObject().setObject(this));

         for (IsoObject prev = getGarageDoorPrev(this); prev != null; prev = getGarageDoorPrev(prev)) {
            doorParts.add(new NetObject().setObject(prev));
         }

         for (IsoObject next = getGarageDoorNext(this); next != null; next = getGarageDoorNext(next)) {
            doorParts.add(new NetObject().setObject(next));
         }

         b.putByte(doorParts.size());

         for (NetObject doorPart : doorParts) {
            doorPart.write(b);
         }
      }
   }

   @Override
   public void syncIsoObject(boolean bRemote, byte val, UdpConnection source, ByteBufferReader bb) {
      if (GameClient.client || GameServer.server) {
         if (this.square == null) {
            DebugType.Multiplayer.error("ERROR: " + this.getClass().getSimpleName() + " square is null");
         } else if (this.getObjectIndex() == -1) {
            DebugType.Multiplayer
               .error(
                  "ERROR: "
                     + this.getClass().getSimpleName()
                     + " not found on square "
                     + this.square.getX()
                     + ","
                     + this.square.getY()
                     + ","
                     + this.square.getZ()
               );
         } else if (!bRemote) {
            if (GameClient.client) {
               this.lastPlayerOnlineId = IsoPlayer.getInstance().getOnlineID();
               ByteBufferWriter b = GameClient.connection.startPacket();
               PacketType.SyncIsoObject.doPacket(b);
               this.syncIsoObjectSend(b);
               PacketType.SyncIsoObject.send(GameClient.connection);
            } else {
               for (UdpConnection connection : GameServer.udpEngine.connections) {
                  if (connection.isFullyConnected() && connection.isRelevantTo(this.getX(), this.getY())) {
                     ByteBufferWriter b = connection.startPacket();
                     PacketType.SyncIsoObject.doPacket(b);
                     this.syncIsoObjectSend(b);
                     PacketType.SyncIsoObject.send(connection);
                  }
               }
            }
         } else if (bb == null) {
            DebugType.Multiplayer.error("ERROR: " + this.getClass().getSimpleName() + " ByteBuffer is null");
         } else {
            boolean bOpen = bb.getBoolean();
            boolean bLocked = bb.getBoolean();
            boolean bLockedByKey = bb.getBoolean();
            boolean bWasTryingToggleLockedDoor = bb.getBoolean();
            boolean bWasTryingToggleBarricadedDoor = bb.getBoolean();
            int health = bb.getInt();
            this.lastPlayerOnlineId = bb.getShort();
            boolean bParts = bb.getBoolean();
            ArrayList<NetObject> doorParts = new ArrayList<>();
            if (bParts) {
               byte size = bb.getByte();

               for (byte i = 0; i < size; i++) {
                  NetObject doorPart = new NetObject();
                  doorPart.parse(bb, null);
                  doorParts.add(doorPart);
               }
            }

            if (bRemote) {
               boolean wasLocked = this.locked && !bLocked;
               this.locked = bLocked;
               this.lockedByKey = bLockedByKey;
               this.health = health;
               IsoPlayer player = null;
               if (GameClient.client && this.lastPlayerOnlineId != -1) {
                  player = GameClient.IDToPlayerMap.get(this.lastPlayerOnlineId);
                  if (player != null) {
                     player.getNetworkCharacterAI().setNoCollision(1000L);
                  }
               }

               if (wasLocked && player != null) {
                  this.playDoorSound(player.getEmitter(), "Unlock");
               }

               if (getDoubleDoorIndex(this) != -1) {
                  if (bOpen != this.isOpen()) {
                     toggleDoubleDoor(this, false);
                     if (player != null) {
                        this.playDoorSound(player.getEmitter(), this.isOpen() ? "Open" : "Close");
                        if (player.isLocalPlayer()) {
                           player.triggerMusicIntensityEvent(this.isOpen() ? "DoorOpen" : "DoorClose");
                        }
                     }
                  }
               } else if (bOpen != this.isOpen()) {
                  this.setOpen(bOpen);
                  this.sprite = this.isOpen() ? this.openSprite : this.closedSprite;
                  if (player != null) {
                     this.playDoorSound(player.getEmitter(), this.isOpen() ? "Open" : "Close");
                     if (player.isLocalPlayer()) {
                        player.triggerMusicIntensityEvent(this.isOpen() ? "DoorOpen" : "DoorClose");
                     }
                  }

                  this.PlayAnimation();
               }

               for (NetObject doorPart : doorParts) {
                  IsoObject obj = doorPart.getObject();
                  if (obj == null || obj.getSquare() == null) {
                     DebugType.General.error("expected IsoDoor index is invalid " + doorPart.getDescription());
                     return;
                  }

                  IsoDoor door = obj instanceof IsoDoor isoDoor ? isoDoor : null;
                  IsoThumpable thumpable = obj instanceof IsoThumpable isoThumpable ? isoThumpable : null;
                  if (door != null) {
                     door.setOpen(this.isOpen());
                     door.setLockedByKey(bLockedByKey);
                     door.changeSprite(door);
                  }

                  if (thumpable != null) {
                     thumpable.open = this.isOpen();
                     thumpable.setLockedByKey(bLockedByKey);
                     thumpable.changeSprite(thumpable);
                  }

                  obj.getSquare().RecalcAllWithNeighbours(true);
                  obj.invalidateRenderChunkLevel(256L);
                  PolygonalMap2.instance.squareChanged(obj.getSquare());
               }

               if (bWasTryingToggleLockedDoor) {
                  if (player != null) {
                     this.TriggerLockedDoor(player);
                  }
               } else if (bWasTryingToggleBarricadedDoor && player != null) {
                  this.TriggerBarricadedDoor(player);
               }

               if (GameServer.server) {
                  for (UdpConnection connection : GameServer.udpEngine.connections) {
                     if (connection.isFullyConnected()
                        && connection.isRelevantTo(this.getX(), this.getY())
                        && (source == null || connection.getConnectedGUID() != source.getConnectedGUID())) {
                        ByteBufferWriter b = connection.startPacket();
                        PacketType.SyncIsoObject.doPacket(b);
                        this.syncIsoObjectSend(b);
                        PacketType.SyncIsoObject.send(connection);
                     }
                  }
               }
            }

            this.square.InvalidateSpecialObjectPaths();
            this.square.RecalcProperties();
            this.square.RecalcAllWithNeighbours(true);

            for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
               LosUtil.cachecleared[pn] = true;
            }

            IsoGridSquare.setRecalcLightTime(-1.0F);
            GameTime.instance.lightSourceUpdate = 100.0F;
            LuaEventManager.triggerEvent("OnContainerUpdate");
            WeatherFxMask.forceMaskUpdateAll();
            this.flagForHotSave();
         }
      }
   }

   public void ToggleDoor(IsoGameCharacter chr) {
      this.ToggleDoorActual(chr);
   }

   public void ToggleDoorSilent() {
      if (!this.isBarricaded()) {
         this.square.InvalidateSpecialObjectPaths();

         for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
            LosUtil.cachecleared[pn] = true;
         }

         IsoGridSquare.setRecalcLightTime(-1.0F);
         this.setOpen(!this.isOpen());
         this.sprite = this.closedSprite;
         if (this.isOpen()) {
            this.sprite = this.openSprite;
         }
      }
   }

   void Damage(int amount) {
      if (!Core.tutorial) {
         this.Damage(amount, null);
      }
   }

   void Damage(int amount, IsoGameCharacter owner) {
      this.DirtySlice();
      this.health -= amount;
      if (GameServer.server) {
         this.sync();
      }

      if (owner != null) {
         this.damageCheck(owner);
      }
   }

   @Override
   public IsoBarricade getBarricadeOnSameSquare() {
      return IsoBarricade.GetBarricadeOnSquare(this.square, this.north ? IsoDirections.N : IsoDirections.W);
   }

   @Override
   public IsoBarricade getBarricadeOnOppositeSquare() {
      return IsoBarricade.GetBarricadeOnSquare(this.getOppositeSquare(), this.north ? IsoDirections.S : IsoDirections.E);
   }

   @Override
   public boolean isBarricaded() {
      IsoBarricade barricade = this.getBarricadeOnSameSquare();
      if (barricade == null) {
         barricade = this.getBarricadeOnOppositeSquare();
      }

      return barricade != null;
   }

   @Override
   public boolean isBarricadeAllowed() {
      return this.getSprite() != null
         && !this.getSprite().getProperties().has(IsoPropertyType.DOUBLE_DOOR)
         && !this.getSprite().getProperties().has(IsoPropertyType.GARAGE_DOOR);
   }

   @Override
   public IsoBarricade getBarricadeForCharacter(IsoGameCharacter chr) {
      return IsoBarricade.GetBarricadeForCharacter(this, chr);
   }

   @Override
   public IsoBarricade getBarricadeOppositeCharacter(IsoGameCharacter chr) {
      return IsoBarricade.GetBarricadeOppositeCharacter(this, chr);
   }

   @Override
   public boolean isLocked() {
      return this.locked;
   }

   public void setLocked(boolean bLocked) {
      this.locked = bLocked;
   }

   @Override
   public boolean isNorth() {
      return this.north;
   }

   @Override
   public Vector2 getFacingPosition(Vector2 pos) {
      if (this.square == null) {
         return pos.set(0.0F, 0.0F);
      } else {
         return this.north ? pos.set(this.getX() + 0.5F, this.getY()) : pos.set(this.getX(), this.getY() + 0.5F);
      }
   }

   @Override
   public Vector2 getFacingPositionAlt(Vector2 pos) {
      if (this.square == null) {
         return pos.set(0.0F, 0.0F);
      }

      switch (this.getSpriteEdge(false)) {
         case N:
            return pos.set(this.getX() + 0.5F, this.getY());
         case S:
            return pos.set(this.getX() + 0.5F, this.getY() + 1.0F);
         case W:
            return pos.set(this.getX(), this.getY() + 0.5F);
         case E:
            return pos.set(this.getX() + 1.0F, this.getY() + 0.5F);
         default:
            throw new IllegalStateException();
      }
   }

   public void setIsLocked(boolean lock) {
      this.locked = lock;
   }

   public IsoSprite getOpenSprite() {
      return this.openSprite;
   }

   public void setOpenSprite(IsoSprite sprite) {
      this.openSprite = sprite;
   }

   @Override
   public int getKeyId() {
      return this.keyId;
   }

   @Override
   public boolean isLockedByKey() {
      return this.lockedByKey;
   }

   @Override
   public void setLockedByKey(boolean lockedByKey) {
      this.setLockedByKey(lockedByKey, true);
   }

   public void setLockedByKey(boolean lockedByKey, boolean doSync) {
      boolean changed = lockedByKey != this.lockedByKey;
      this.lockedByKey = lockedByKey;
      this.setIsLocked(lockedByKey);
      if (!GameServer.server && changed && doSync) {
         if (lockedByKey) {
            this.sync(3);
         } else {
            this.sync(4);
         }
      }
   }

   public boolean haveKey() {
      return this.haveKey;
   }

   public void setHaveKey(boolean haveKey) {
      this.haveKey = haveKey;
      if (!GameServer.server) {
         if (haveKey) {
            this.sync(-1);
         } else {
            this.sync(-2);
         }
      }
   }

   public boolean isAdjacentToSquare(IsoGridSquare square2) {
      IsoGridSquare square1 = this.getSquare();
      if (square1 != null && square2 != null) {
         boolean bClosed = !this.IsOpen();
         IsoGridSquare nw = square1.getAdjacentSquare(IsoDirections.NW);
         IsoGridSquare n = square1.getAdjacentSquare(IsoDirections.N);
         IsoGridSquare ne = square1.getAdjacentSquare(IsoDirections.NE);
         IsoGridSquare w = square1.getAdjacentSquare(IsoDirections.W);
         IsoGridSquare e = square1.getAdjacentSquare(IsoDirections.E);
         IsoGridSquare sw = square1.getAdjacentSquare(IsoDirections.SW);
         IsoGridSquare s = square1.getAdjacentSquare(IsoDirections.S);
         IsoGridSquare se = square1.getAdjacentSquare(IsoDirections.SE);
         switch (this.getSpriteEdge(false)) {
            case N:
               if (square2 == nw) {
                  if (!nw.isWallTo(n) && !nw.isWindowTo(n) && !nw.hasDoorOnEdge(IsoDirections.E, false) && !n.hasDoorOnEdge(IsoDirections.W, false)) {
                     if (n.hasDoorOnEdge(IsoDirections.S, false)) {
                        return false;
                     }

                     if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.N)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == n) {
                  if (n.hasDoorOnEdge(IsoDirections.S, false)) {
                     return false;
                  }

                  if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.N)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == ne) {
                  if (!ne.isWallTo(n) && !ne.isWindowTo(n) && !ne.hasDoorOnEdge(IsoDirections.W, false) && !n.hasDoorOnEdge(IsoDirections.E, false)) {
                     if (n.hasDoorOnEdge(IsoDirections.S, false)) {
                        return false;
                     }

                     if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.N)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == w) {
                  if (!w.isWallTo(square1)
                     && !w.isWindowTo(square1)
                     && !w.hasDoorOnEdge(IsoDirections.E, false)
                     && !square1.hasDoorOnEdge(IsoDirections.W, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.N)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == square1) {
                  if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.N)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == e) {
                  if (!e.isWallTo(square1)
                     && !e.isWindowTo(square1)
                     && !e.hasDoorOnEdge(IsoDirections.W, false)
                     && !square1.hasDoorOnEdge(IsoDirections.E, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.N)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }
               break;
            case S:
               if (square2 == w) {
                  if (!w.isWallTo(square1)
                     && !w.isWindowTo(square1)
                     && !w.hasDoorOnEdge(IsoDirections.E, false)
                     && !square1.hasDoorOnEdge(IsoDirections.W, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.S)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == square1) {
                  if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.S)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == e) {
                  if (!e.isWallTo(square1)
                     && !e.isWindowTo(square1)
                     && !e.hasDoorOnEdge(IsoDirections.W, false)
                     && !square1.hasDoorOnEdge(IsoDirections.E, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.S)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == sw) {
                  if (!sw.isWallTo(s) && !sw.isWindowTo(s) && !sw.hasDoorOnEdge(IsoDirections.E, false) && !s.hasDoorOnEdge(IsoDirections.W, false)) {
                     if (s.hasDoorOnEdge(IsoDirections.N, false)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == s) {
                  if (s.hasDoorOnEdge(IsoDirections.N, false)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == se) {
                  if (!se.isWallTo(s) && !se.isWindowTo(s) && !se.hasDoorOnEdge(IsoDirections.W, false) && !s.hasDoorOnEdge(IsoDirections.E, false)) {
                     if (s.hasDoorOnEdge(IsoDirections.N, false)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }
               break;
            case W:
               if (square2 == nw) {
                  if (!nw.isWallTo(w) && !nw.isWindowTo(w) && !nw.hasDoorOnEdge(IsoDirections.S, false) && !w.hasDoorOnEdge(IsoDirections.N, false)) {
                     if (bClosed && w.hasDoorOnEdge(IsoDirections.E, false)) {
                        return false;
                     }

                     if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.W)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == w) {
                  if (bClosed && w.hasDoorOnEdge(IsoDirections.E, false)) {
                     return false;
                  }

                  if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.W)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == sw) {
                  if (!sw.isWallTo(w) && !sw.isWindowTo(w) && !sw.hasDoorOnEdge(IsoDirections.N, false) && !w.hasDoorOnEdge(IsoDirections.S, false)) {
                     if (bClosed && w.hasDoorOnEdge(IsoDirections.E, false)) {
                        return false;
                     }

                     if (this.IsOpen() && square1.hasClosedDoorOnEdge(IsoDirections.W)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == n) {
                  if (!n.isWallTo(square1)
                     && !n.isWindowTo(square1)
                     && !n.hasDoorOnEdge(IsoDirections.S, false)
                     && !square1.hasDoorOnEdge(IsoDirections.N, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.W)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == square1) {
                  if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.W)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == s) {
                  if (!s.isWallTo(square1)
                     && !s.isWindowTo(square1)
                     && !s.hasDoorOnEdge(IsoDirections.N, false)
                     && !square1.hasDoorOnEdge(IsoDirections.S, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.W)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }
               break;
            case E:
               if (square2 == n) {
                  if (!n.isWallTo(square1)
                     && !n.isWindowTo(square1)
                     && !n.hasDoorOnEdge(IsoDirections.S, false)
                     && !square1.hasDoorOnEdge(IsoDirections.N, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.E)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == square1) {
                  if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.E)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == s) {
                  if (!s.isWallTo(square1)
                     && !s.isWindowTo(square1)
                     && !s.hasDoorOnEdge(IsoDirections.N, false)
                     && !square1.hasDoorOnEdge(IsoDirections.S, false)) {
                     if (bClosed && square1.hasOpenDoorOnEdge(IsoDirections.E)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == ne) {
                  if (!ne.isWallTo(e) && !ne.isWindowTo(e) && !ne.hasDoorOnEdge(IsoDirections.S, false) && !w.hasDoorOnEdge(IsoDirections.N, false)) {
                     if (e.hasDoorOnEdge(IsoDirections.W, false)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }

               if (square2 == e) {
                  if (e.hasDoorOnEdge(IsoDirections.W, false)) {
                     return false;
                  }

                  return true;
               }

               if (square2 == se) {
                  if (!se.isWallTo(e) && !se.isWindowTo(e) && !se.hasDoorOnEdge(IsoDirections.N, false) && !e.hasDoorOnEdge(IsoDirections.S, false)) {
                     if (e.hasDoorOnEdge(IsoDirections.E, false)) {
                        return false;
                     }

                     return true;
                  }

                  return false;
               }
               break;
            default:
               return false;
         }

         return false;
      } else {
         return false;
      }
   }

   public int checkKeyId() {
      if (this.getKeyId() != -1) {
         return this.getKeyId();
      }

      IsoGridSquare sq = this.getSquare();
      IsoGridSquare sqOtherSide = this.getOppositeSquare();
      if (sq != null && sqOtherSide != null) {
         BuildingDef sqBuilding = sq.getBuilding() == null ? null : sq.getBuilding().getDef();
         BuildingDef sqOtherSideBuilding = sqOtherSide.getBuilding() == null ? null : sqOtherSide.getBuilding().getDef();
         if (sqBuilding == null && sqOtherSideBuilding != null) {
            this.setKeyId(sqOtherSideBuilding.getKeyId());
         } else if (sqBuilding != null && sqOtherSideBuilding == null) {
            this.setKeyId(sqBuilding.getKeyId());
         } else if (this.getProperties().has("forceLocked") && sqBuilding != null) {
            this.setKeyId(sqBuilding.getKeyId());
         }

         if (this.locked && !this.lockedByKey && this.getKeyId() != -1) {
            this.lockedByKey = true;
         }

         return this.getKeyId();
      } else {
         return -1;
      }
   }

   @Override
   public void setHealth(int health) {
      this.health = health;
   }

   private void initCurtainSprites() {
      if (this.curtainN == null) {
         this.curtainW = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_16").newInstance();
         this.curtainW.setScale(0.8F, 0.8F);
         this.curtainWopen = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_20").newInstance();
         this.curtainWopen.setScale(0.8F, 0.8F);
         this.curtainE = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_17").newInstance();
         this.curtainE.setScale(0.8F, 0.8F);
         this.curtainEopen = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_21").newInstance();
         this.curtainEopen.setScale(0.8F, 0.8F);
         this.curtainN = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_18").newInstance();
         this.curtainN.setScale(0.8F, 0.8F);
         this.curtainNopen = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_22").newInstance();
         this.curtainNopen.setScale(0.8F, 0.8F);
         this.curtainS = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_19").newInstance();
         this.curtainS.setScale(0.8F, 0.8F);
         this.curtainSopen = IsoSpriteManager.instance.getSprite("fixtures_windows_curtains_01_23").newInstance();
         this.curtainSopen.setScale(0.8F, 0.8F);
      }
   }

   @Override
   public boolean canAddCurtain() {
      PropertyContainer props = this.getProperties();
      if (props == null) {
         return false;
      } else if (props.has(IsoPropertyType.GARAGE_DOOR)) {
         return false;
      } else {
         return "SlidingGlassDoor".equalsIgnoreCase(this.getSoundPrefix()) ? false : props.has("doorTrans");
      }
   }

   public IsoDoor HasCurtains() {
      return this.hasCurtain ? this : null;
   }

   @Override
   public IsoSprite getCurtainSprite() {
      if (!this.hasCurtain) {
         return null;
      } else {
         this.initCurtainSprites();
         if (this.isNorth()) {
            return this.isCurtainOpen() ? this.curtainNopen.getParentSprite() : this.curtainN.getParentSprite();
         } else {
            return this.isCurtainOpen() ? this.curtainWopen.getParentSprite() : this.curtainW.getParentSprite();
         }
      }
   }

   @Override
   public boolean isCurtainOpen() {
      return this.hasCurtain && this.curtainOpen;
   }

   public void setCurtainOpen(boolean open) {
      if (this.hasCurtain) {
         this.curtainOpen = open;
         if (!GameServer.server) {
            for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
               LosUtil.cachecleared[pn] = true;
            }

            GameTime.instance.lightSourceUpdate = 100.0F;
            IsoGridSquare.setRecalcLightTime(-1.0F);
            if (this.square != null) {
               this.square.RecalcProperties();
               this.square.RecalcAllWithNeighbours(true);
               this.invalidateVispolyChunkLevel();
            }
         }
      }
   }

   public void transmitSetCurtainOpen(boolean open) {
      if (this.hasCurtain) {
         if (GameServer.server) {
            this.sendObjectChange(IsoObjectChange.SET_CURTAIN_OPEN, "open", open);
         }

         if (GameClient.client) {
            GameClient.instance
               .sendClientCommandV(
                  null,
                  "object",
                  "openCloseCurtain",
                  "x",
                  this.getX(),
                  "y",
                  this.getY(),
                  "z",
                  this.getZ(),
                  "index",
                  this.getObjectIndex(),
                  "open",
                  !this.curtainOpen
               );
         }
      }
   }

   public void toggleCurtain() {
      if (this.hasCurtain) {
         if (GameClient.client) {
            this.transmitSetCurtainOpen(!this.isCurtainOpen());
         } else {
            this.setCurtainOpen(!this.isCurtainOpen());
            if (GameServer.server) {
               this.transmitSetCurtainOpen(this.isCurtainOpen());
            }
         }
      }
   }

   public void addSheet(IsoGameCharacter chr) {
      if (!this.hasCurtain && chr != null && chr.getCurrentSquare() != null) {
         IsoGridSquare sqChr = chr.getCurrentSquare();
         IsoGridSquare sqInside = this.getSquare();

         this.addSheet(switch (this.getSpriteEdge(false)) {
            case N -> this.north == sqChr.getY() >= sqInside.getY();
            case S -> sqChr.getY() > sqInside.getY();
            case W -> this.north == sqChr.getX() < sqInside.getX();
            case E -> sqChr.getX() > sqInside.getX();
            default -> throw new IllegalStateException();
         }, chr);
      }
   }

   public void addSheet(boolean inside, IsoGameCharacter chr) {
      if (!this.hasCurtain) {
         this.hasCurtain = true;
         this.curtainInside = inside;
         this.curtainOpen = true;
         if (!GameClient.client) {
            InventoryItem item = chr.getInventory().FindAndReturn("Sheet");
            chr.getInventory().Remove(item);
            if (GameServer.server) {
               GameServer.sendRemoveItemFromContainer(chr.getInventory(), item);
            }
         }

         if (GameServer.server) {
            this.sendObjectChange(IsoObjectChange.ADD_SHEET, "inside", inside);
         } else if (chr != null) {
            for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
               LosUtil.cachecleared[pn] = true;
            }

            GameTime.instance.lightSourceUpdate = 100.0F;
            IsoGridSquare.setRecalcLightTime(-1.0F);
            if (this.square != null) {
               this.square.RecalcProperties();
            }
         }
      }
   }

   public void removeSheet(IsoGameCharacter chr) {
      if (this.hasCurtain) {
         this.hasCurtain = false;
         InventoryItem item = chr.getInventory().AddItem("Base.Sheet");
         if (GameServer.server) {
            GameServer.sendAddItemToContainer(chr.getInventory(), item);
         }

         if (GameServer.server) {
            this.sendObjectChange(IsoObjectChange.REMOVE_SHEET);
         } else if (chr != null) {
            for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
               LosUtil.cachecleared[pn] = true;
            }

            GameTime.instance.lightSourceUpdate = 100.0F;
            IsoGridSquare.setRecalcLightTime(-1.0F);
            if (this.square != null) {
               this.square.RecalcProperties();
            }
         }
      }
   }

   public IsoGridSquare getAddSheetSquare(IsoGameCharacter chr) {
      if (chr != null && chr.getCurrentSquare() != null) {
         IsoGridSquare sqChr = chr.getCurrentSquare();
         IsoGridSquare sqInside = this.getSquare();
         switch (this.getSpriteEdge(false)) {
            case N:
               return sqChr.getY() >= sqInside.getY() ? sqInside : this.getCell().getGridSquare(sqInside.x, sqInside.y - 1, sqInside.z);
            case S:
               return sqChr.getY() <= sqInside.getY() ? sqInside : this.getCell().getGridSquare(sqInside.x, sqInside.y + 1, sqInside.z);
            case W:
               return sqChr.getX() >= sqInside.getX() ? sqInside : this.getCell().getGridSquare(sqInside.x - 1, sqInside.y, sqInside.z);
            case E:
               return sqChr.getX() <= sqInside.getX() ? sqInside : this.getCell().getGridSquare(sqInside.x + 1, sqInside.y, sqInside.z);
            default:
               throw new IllegalStateException();
         }
      } else {
         return null;
      }
   }

   public IsoGridSquare getSheetSquare() {
      if (!this.hasCurtain) {
         return null;
      }

      switch (this.getSpriteEdge(false)) {
         case N:
            if (this.isOpen()) {
               return this.curtainInside ? this.getCell().getGridSquare(this.getX(), this.getY() - 1.0F, this.getZ()) : this.getSquare();
            }

            return this.curtainInside ? this.getSquare() : this.getCell().getGridSquare(this.getX(), this.getY() - 1.0F, this.getZ());
         case S:
            return this.curtainInside ? this.getCell().getGridSquare(this.getX(), this.getY() + 1.0F, this.getZ()) : this.getSquare();
         case W:
            if (this.isOpen()) {
               return this.curtainInside ? this.getCell().getGridSquare(this.getX() - 1.0F, this.getY(), this.getZ()) : this.getSquare();
            }

            return this.curtainInside ? this.getSquare() : this.getCell().getGridSquare(this.getX() - 1.0F, this.getY(), this.getZ());
         case E:
            return this.curtainInside ? this.getCell().getGridSquare(this.getX() + 1.0F, this.getY(), this.getZ()) : this.getSquare();
         default:
            throw new IllegalStateException();
      }
   }

   @Override
   public int getHealth() {
      return this.health;
   }

   @Override
   public int getMaxHealth() {
      return this.maxHealth;
   }

   public boolean isFacingSheet(IsoGameCharacter chr) {
      if (this.hasCurtain && chr != null && chr.getCurrentSquare() == this.getSheetSquare()) {
         IsoDirections dir;
         if (this.curtainInside) {
            if (this.isOpen()) {
               if (this.north) {
                  dir = IsoDirections.E;
               } else {
                  dir = IsoDirections.S;
               }
            } else if (this.north) {
               dir = IsoDirections.N;
            } else {
               dir = IsoDirections.W;
            }
         } else if (this.isOpen()) {
            if (this.north) {
               dir = IsoDirections.W;
            } else {
               dir = IsoDirections.N;
            }
         } else if (this.north) {
            dir = IsoDirections.S;
         } else {
            dir = IsoDirections.E;
         }

         IsoDirections edge = this.getSpriteEdge(false);
         if (edge == IsoDirections.E) {
            dir = this.curtainInside ? IsoDirections.W : IsoDirections.E;
         }

         if (edge == IsoDirections.S) {
            dir = this.curtainInside ? IsoDirections.N : IsoDirections.S;
         }

         return chr.getDir() == dir || chr.getDir() == dir.RotLeft() || chr.getDir() == dir.RotRight();
      } else {
         return false;
      }
   }

   @Override
   public void saveChange(IsoObjectChange change, KahluaTable tbl, ByteBufferWriter bb) {
      if (change == IsoObjectChange.ADD_SHEET) {
         if (tbl != null && tbl.rawget("inside") instanceof Boolean isInside) {
            bb.putBoolean(isInside);
         }
      } else if (change != IsoObjectChange.REMOVE_SHEET) {
         if (change == IsoObjectChange.SET_CURTAIN_OPEN) {
            if (tbl != null && tbl.rawget("open") instanceof Boolean isOpen) {
               bb.putBoolean(isOpen);
            }
         } else {
            super.saveChange(change, tbl, bb);
         }
      }
   }

   @Override
   public void loadChange(IsoObjectChange change, ByteBufferReader bb) {
      if (change == IsoObjectChange.ADD_SHEET) {
         this.addSheet(bb.getBoolean(), null);
      } else if (change == IsoObjectChange.REMOVE_SHEET) {
         this.removeSheet(null);
      } else if (change == IsoObjectChange.SET_CURTAIN_OPEN) {
         this.setCurtainOpen(bb.getBoolean());
      } else {
         super.loadChange(change, bb);
      }
   }

   public void addRandomBarricades() {
      IsoGridSquare outside = this.square.getRoom() == null ? this.square : this.getOppositeSquare();
      if (outside != null && outside.getRoom() == null) {
         boolean addOpposite = outside != this.square;
         IsoBarricade barricade = IsoBarricade.AddBarricadeToObject(this, addOpposite);
         if (barricade != null) {
            int numPlanks = Rand.Next(1, 4);

            for (int b = 0; b < numPlanks; b++) {
               barricade.addPlank(null, null);
            }
         }
      }
   }

   public boolean isObstructed() {
      return isDoorObstructed(this);
   }

   public static boolean isDoorObstructed(IsoObject object) {
      IsoDoor door = object instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = object instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      if (door == null && thump == null) {
         return false;
      }

      IsoGridSquare sq = object.getSquare();
      if (sq == null) {
         return false;
      }

      if (!sq.isSolid() && !sq.isSolidTrans() && !sq.has(IsoObjectType.tree)) {
         int chunkMinX = (sq.x - 1) / 8;
         int chunkMinY = (sq.y - 1) / 8;
         int chunkMaxX = (int)Math.ceil((sq.x + 1.0F) / 8.0F);
         int chunkMaxY = (int)Math.ceil((sq.y + 1.0F) / 8.0F);

         for (int cy = chunkMinY; cy <= chunkMaxY; cy++) {
            for (int cx = chunkMinX; cx <= chunkMaxX; cx++) {
               IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(cx, cy) : IsoWorld.instance.currentCell.getChunk(cx, cy);
               if (chunk != null) {
                  for (int i = 0; i < chunk.vehicles.size(); i++) {
                     BaseVehicle vehicle = chunk.vehicles.get(i);
                     if (vehicle.isIntersectingSquareWithShadow(sq.x, sq.y, sq.z)) {
                        return true;
                     }
                  }
               }
            }
         }

         return false;
      } else {
         return true;
      }
   }

   public static void toggleDoubleDoor(IsoObject oneOfFour, boolean doSync) {
      int oneOfFourIndex = getDoubleDoorIndex(oneOfFour);
      if (oneOfFourIndex != -1) {
         IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
         IsoThumpable thumpable = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null;
         boolean open = door == null ? thumpable.open : door.isOpen();
         IsoObject object1 = getDoubleDoorObject(oneOfFour, 1);
         IsoObject object2 = getDoubleDoorObject(oneOfFour, 2);
         IsoObject object3 = getDoubleDoorObject(oneOfFour, 3);
         IsoObject object4 = getDoubleDoorObject(oneOfFour, 4);
         if (object1 != null) {
            toggleDoubleDoorObject(object1);
         }

         if (object2 != null) {
            toggleDoubleDoorObject(object2);
         }

         if (object3 != null) {
            toggleDoubleDoorObject(object3);
         }

         if (object4 != null) {
            toggleDoubleDoorObject(object4);
         }

         LuaEventManager.triggerEvent("OnContainerUpdate");
         if (doSync) {
            if (object1 != null) {
               object1.sync(open ? 1 : 0);
            } else if (object4 != null) {
               object4.sync(open ? 1 : 0);
            }
         }

         if (object1 != null) {
            SpriteModel spriteModel1 = object1.getSpriteModel();
            if (spriteModel1 != null && spriteModel1.animationName != null) {
               IsoObjectAnimations.getInstance().addObject(object1, spriteModel1, !open ? "Open" : "Close");
               object1.setAnimating(true);
            }
         }

         if (object4 != null) {
            SpriteModel spriteModel1 = object4.getSpriteModel();
            if (spriteModel1 != null && spriteModel1.animationName != null) {
               IsoObjectAnimations.getInstance().addObject(object4, spriteModel1, !open ? "Open" : "Close");
               object4.setAnimating(true);
            }
         }
      }
   }

   private static void toggleDoubleDoorObject(IsoObject oneOfFour) {
      int oneOfFourIndex = getDoubleDoorIndex(oneOfFour);
      if (oneOfFourIndex != -1) {
         IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
         IsoThumpable thumpable = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null;
         boolean north = door == null ? thumpable.north : door.north;
         boolean open = door == null ? thumpable.open : door.isOpen();
         int keyId = -1;
         if (door != null) {
            door.setOpen(!open);
            door.setLockedByKey(false);
            keyId = door.checkKeyId();
         }

         if (thumpable != null) {
            thumpable.open = !open;
            thumpable.setLockedByKey(false);
            keyId = thumpable.getKeyId();
         }

         IsoSprite sprite = oneOfFour.getSprite();
         int offset = north ? DoubleDoorNorthSpriteOffset[oneOfFourIndex - 1] : DoubleDoorWestSpriteOffset[oneOfFourIndex - 1];
         if (open) {
            offset *= -1;
         }

         oneOfFour.sprite = IsoSprite.getSprite(IsoSpriteManager.instance, sprite.getName(), offset);
         oneOfFour.getSquare().RecalcAllWithNeighbours(true);
         if (oneOfFourIndex != 2 && oneOfFourIndex != 3) {
            PolygonalMap2.instance.squareChanged(oneOfFour.getSquare());
            oneOfFour.invalidateRenderChunkLevel(256L);
         } else {
            IsoGridSquare sq = oneOfFour.getSquare();
            int[] xOffsetCur;
            int[] yOffsetCur;
            int[] xOffsetNew;
            int[] yOffsetNew;
            if (north) {
               if (open) {
                  xOffsetCur = DoubleDoorNorthOpenXOffset;
                  yOffsetCur = DoubleDoorNorthOpenYOffset;
                  xOffsetNew = DoubleDoorNorthClosedXOffset;
                  yOffsetNew = DoubleDoorNorthClosedYOffset;
               } else {
                  xOffsetCur = DoubleDoorNorthClosedXOffset;
                  yOffsetCur = DoubleDoorNorthClosedYOffset;
                  xOffsetNew = DoubleDoorNorthOpenXOffset;
                  yOffsetNew = DoubleDoorNorthOpenYOffset;
               }
            } else if (open) {
               xOffsetCur = DoubleDoorWestOpenXOffset;
               yOffsetCur = DoubleDoorWestOpenYOffset;
               xOffsetNew = DoubleDoorWestClosedXOffset;
               yOffsetNew = DoubleDoorWestClosedYOffset;
            } else {
               xOffsetCur = DoubleDoorWestClosedXOffset;
               yOffsetCur = DoubleDoorWestClosedYOffset;
               xOffsetNew = DoubleDoorWestOpenXOffset;
               yOffsetNew = DoubleDoorWestOpenYOffset;
            }

            int firstX = sq.getX() - xOffsetCur[oneOfFourIndex - 1];
            int firstY = sq.getY() - yOffsetCur[oneOfFourIndex - 1];
            int indexX = firstX + xOffsetNew[oneOfFourIndex - 1];
            int indexY = firstY + yOffsetNew[oneOfFourIndex - 1];
            sq.RemoveTileObject(oneOfFour, false);
            PolygonalMap2.instance.squareChanged(sq);
            sq = IsoWorld.instance.currentCell.getGridSquare(indexX, indexY, sq.getZ());
            if (sq == null) {
               return;
            }

            if (thumpable != null) {
               IsoThumpable newDoorB = new IsoThumpable(sq.getCell(), sq, oneOfFour.getSprite().getName(), north, thumpable.getTable());
               newDoorB.setModData(thumpable.getModData());
               newDoorB.setCanBeLockByPadlock(thumpable.canBeLockByPadlock());
               newDoorB.setCanBePlastered(thumpable.canBePlastered());
               newDoorB.setIsHoppable(thumpable.isHoppable());
               newDoorB.setIsDismantable(thumpable.isDismantable());
               newDoorB.setName(thumpable.getName());
               newDoorB.setIsDoor(true);
               newDoorB.setIsThumpable(thumpable.isThumpable());
               newDoorB.setThumpDmg(thumpable.getThumpDmg());
               newDoorB.setThumpSound(thumpable.getThumpSound());
               newDoorB.open = !open;
               newDoorB.keyId = keyId;
               sq.AddSpecialObject(newDoorB);
            } else {
               IsoDoor newDoorB = new IsoDoor(sq.getCell(), sq, oneOfFour.getSprite().getName(), north);
               newDoorB.setOpen(!open);
               newDoorB.keyId = keyId;
               sq.getObjects().add(newDoorB);
               sq.getSpecialObjects().add(newDoorB);
               sq.RecalcProperties();
               sq.invalidateRenderChunkLevel(64L);
            }

            if (!GameClient.client) {
               sq.restackSheetRope();
            }

            PolygonalMap2.instance.squareChanged(sq);
         }
      }
   }

   public static int getDoubleDoorIndex(IsoObject oneOfFour) {
      if (oneOfFour != null && oneOfFour.getSquare() != null) {
         PropertyContainer props = oneOfFour.getProperties();
         if (props != null && props.has(IsoPropertyType.DOUBLE_DOOR)) {
            int ddIndex = Integer.parseInt(props.get(IsoPropertyType.DOUBLE_DOOR));
            if (ddIndex >= 1 && ddIndex <= 8) {
               IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
               IsoThumpable thump = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null;
               if (door == null && thump == null) {
                  return -1;
               } else {
                  boolean open = door == null ? thump.open : door.isOpen();
                  if (!open) {
                     return ddIndex;
                  } else {
                     return ddIndex >= 5 ? ddIndex - 4 : -1;
                  }
               }
            } else {
               return -1;
            }
         } else {
            return -1;
         }
      } else {
         return -1;
      }
   }

   public static IsoObject getDoubleDoorObject(IsoObject oneOfFour, int index) {
      int oneOfFourIndex = getDoubleDoorIndex(oneOfFour);
      if (oneOfFourIndex != -1 && index > 0) {
         IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
         IsoThumpable thump = oneOfFour instanceof IsoThumpable thumpable ? thumpable : null;
         boolean north = door == null ? thump.north : door.north;
         boolean open = door == null ? thump.open : door.isOpen();
         IsoGridSquare sq = oneOfFour.getSquare();
         int[] xOffset;
         int[] yOffset;
         if (north) {
            if (open) {
               xOffset = DoubleDoorNorthOpenXOffset;
               yOffset = DoubleDoorNorthOpenYOffset;
            } else {
               xOffset = DoubleDoorNorthClosedXOffset;
               yOffset = DoubleDoorNorthClosedYOffset;
            }
         } else if (open) {
            xOffset = DoubleDoorWestOpenXOffset;
            yOffset = DoubleDoorWestOpenYOffset;
         } else {
            xOffset = DoubleDoorWestClosedXOffset;
            yOffset = DoubleDoorWestClosedYOffset;
         }

         int firstX = sq.getX() - xOffset[oneOfFourIndex - 1];
         int firstY = sq.getY() - yOffset[oneOfFourIndex - 1];
         int indexX = firstX + xOffset[index - 1];
         int indexY = firstY + yOffset[index - 1];
         sq = IsoWorld.instance.currentCell.getGridSquare(indexX, indexY, sq.getZ());
         if (sq == null) {
            return null;
         }

         List<IsoObject> specialObjects = sq.getSpecialObjects();
         if (door != null) {
            for (int i = 0; i < specialObjects.size(); i++) {
               IsoObject obj = specialObjects.get(i);
               if (obj instanceof IsoDoor isoDoor && isoDoor.north == north && getDoubleDoorIndex(obj) == index) {
                  return obj;
               }
            }
         }

         if (thump != null) {
            for (int i = 0; i < specialObjects.size(); i++) {
               IsoObject obj = specialObjects.get(i);
               if (obj instanceof IsoThumpable isoThumpable && isoThumpable.north == north && getDoubleDoorIndex(obj) == index) {
                  return obj;
               }
            }
         }

         return null;
      } else {
         return null;
      }
   }

   public static int getDoubleDoorPartnerIndex(int ddIndex) {
      if (ddIndex >= 5) {
         ddIndex -= 4;
      }
      return switch (ddIndex) {
         case 1 -> 2;
         case 2 -> 1;
         case 3 -> 4;
         case 4 -> 3;
         default -> -1;
      };
   }

   public static boolean isDoubleDoorObstructed(IsoObject oneOfFour) {
      int oneOfFourIndex = getDoubleDoorIndex(oneOfFour);
      if (oneOfFourIndex == -1) {
         return false;
      }

      IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      boolean north = door == null ? thump.north : door.north;
      boolean open = door == null ? thump.open : door.isOpen();
      IsoGridSquare sq = oneOfFour.getSquare();
      int[] xOffset;
      int[] yOffset;
      if (north) {
         if (open) {
            xOffset = DoubleDoorNorthOpenXOffset;
            yOffset = DoubleDoorNorthOpenYOffset;
         } else {
            xOffset = DoubleDoorNorthClosedXOffset;
            yOffset = DoubleDoorNorthClosedYOffset;
         }
      } else if (open) {
         xOffset = DoubleDoorWestOpenXOffset;
         yOffset = DoubleDoorWestOpenYOffset;
      } else {
         xOffset = DoubleDoorWestClosedXOffset;
         yOffset = DoubleDoorWestClosedYOffset;
      }

      boolean bHasLeft = getDoubleDoorObject(oneOfFour, 1) != null;
      boolean bHasRight = getDoubleDoorObject(oneOfFour, 4) != null;
      int firstX = sq.getX() - xOffset[oneOfFourIndex - 1];
      int firstY = sq.getY() - yOffset[oneOfFourIndex - 1];
      int minX = firstX;
      int minY = firstY;
      int maxX = minX;
      int maxY = minY;
      int z = sq.getZ();
      if (north) {
         maxX += 4;
         maxY += 2;
         if (bHasLeft && hasSomething4x4(firstX, firstY, firstX + 1, firstY + 1, z)) {
            return true;
         }

         if (bHasRight && hasSomething4x4(firstX + 2, firstY, firstX + 3, firstY + 1, z)) {
            return true;
         }

         if (!bHasLeft) {
            minX += 2;
         }

         if (!bHasRight) {
            maxX -= 2;
         }
      } else {
         minY -= 3;
         maxX += 2;
         maxY = minY + 4;
         if (bHasLeft && hasSomething4x4(firstX, firstY - 1, firstX + 1, firstY, z)) {
            return true;
         }

         if (bHasRight && hasSomething4x4(firstX, firstY - 3, firstX + 1, firstY - 2, z)) {
            return true;
         }

         if (!bHasLeft) {
            maxY -= 2;
         }

         if (!bHasRight) {
            minY += 2;
         }
      }

      int chunkMinX = PZMath.fastfloor((minX - 4.0F) / 8.0F);
      int chunkMinY = PZMath.fastfloor((minY - 4.0F) / 8.0F);
      int chunkMaxX = (int)Math.ceil((maxX + 4.0F) / 8.0F);
      int chunkMaxY = (int)Math.ceil((maxY + 4.0F) / 8.0F);

      for (int cy = chunkMinY; cy <= chunkMaxY; cy++) {
         for (int cx = chunkMinX; cx <= chunkMaxX; cx++) {
            IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(cx, cy) : IsoWorld.instance.currentCell.getChunk(cx, cy);
            if (chunk != null) {
               for (int i = 0; i < chunk.vehicles.size(); i++) {
                  BaseVehicle vehicle = chunk.vehicles.get(i);

                  for (int y = minY; y < maxY; y++) {
                     for (int x = minX; x < maxX; x++) {
                        if (vehicle.isIntersectingSquare(x, y, z)) {
                           return true;
                        }
                     }
                  }
               }
            }
         }
      }

      return false;
   }

   private static boolean hasSolidObjects(IsoGridSquare square1) {
      return square1 == null ? false : square1.isSolid() || square1.isSolidTrans() || square1.has(IsoObjectType.tree);
   }

   private static boolean isSomethingTo(IsoGridSquare square1, IsoGridSquare square2) {
      if (square1 != null && square2 != null) {
         if (square2 != square1.getAdjacentSquare(IsoDirections.E)
            || !square1.hasDoorOnEdge(IsoDirections.E, false)
               && !square2.hasDoorOnEdge(IsoDirections.W, false)
               && !square2.getProperties().has(IsoFlagType.DoorWallW)) {
            if (square2 != square1.getAdjacentSquare(IsoDirections.SE)
               || !square1.hasDoorOnEdge(IsoDirections.E, false)
                  && !square1.hasDoorOnEdge(IsoDirections.S, false)
                  && !square2.hasDoorOnEdge(IsoDirections.W, false)
                  && !square2.hasDoorOnEdge(IsoDirections.N, false)
                  && !square2.getProperties().has(IsoFlagType.DoorWallN)
                  && !square2.getProperties().has(IsoFlagType.DoorWallW)) {
               return square2 != square1.getAdjacentSquare(IsoDirections.S)
                     || !square1.hasDoorOnEdge(IsoDirections.S, false)
                        && !square2.hasDoorOnEdge(IsoDirections.N, false)
                        && !square2.getProperties().has(IsoFlagType.DoorWallN)
                  ? square1.isWallTo(square2) || square1.isWindowTo(square2)
                  : true;
            } else {
               return true;
            }
         } else {
            return true;
         }
      } else {
         return false;
      }
   }

   private static boolean hasSomething4x4(int x1, int y1, int x2, int y2, int z) {
      IsoGridSquare square1 = IsoWorld.instance.currentCell.getGridSquare(x1, y1, z);
      IsoGridSquare square2 = IsoWorld.instance.currentCell.getGridSquare(x2, y1, z);
      IsoGridSquare square3 = IsoWorld.instance.currentCell.getGridSquare(x2, y2, z);
      IsoGridSquare square4 = IsoWorld.instance.currentCell.getGridSquare(x1, y2, z);
      if (hasSolidObjects(square1) || hasSolidObjects(square2) || hasSolidObjects(square3) || hasSolidObjects(square4)) {
         return true;
      } else if (isSomethingTo(square1, square2)) {
         return true;
      } else {
         return isSomethingTo(square1, square3) ? true : isSomethingTo(square1, square4);
      }
   }

   public static boolean destroyDoubleDoor(IsoObject oneOfFour) {
      int ddIndex = getDoubleDoorIndex(oneOfFour);
      if (ddIndex == -1) {
         return false;
      }

      if (ddIndex == 1 || ddIndex == 4) {
         IsoObject attached = getDoubleDoorObject(oneOfFour, ddIndex == 1 ? 2 : 3);
         if (attached instanceof IsoDoor isoDoor) {
            isoDoor.destroy();
         } else if (attached instanceof IsoThumpable isoThumpable) {
            isoThumpable.destroy();
         }
      }

      if (oneOfFour instanceof IsoDoor isoDoor) {
         isoDoor.destroy();
      } else if (oneOfFour instanceof IsoThumpable isoThumpable) {
         isoThumpable.destroy();
      }

      LuaEventManager.triggerEvent("OnContainerUpdate");
      return true;
   }

   public static int getGarageDoorIndex(IsoObject oneOfThree) {
      if (oneOfThree != null && oneOfThree.getSquare() != null) {
         PropertyContainer props = oneOfThree.getProperties();
         if (props != null && props.has(IsoPropertyType.GARAGE_DOOR)) {
            int ddIndex = Integer.parseInt(props.get(IsoPropertyType.GARAGE_DOOR));
            if (ddIndex >= 1 && ddIndex <= 6) {
               IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
               IsoThumpable thump = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
               if (door == null && thump == null) {
                  return -1;
               } else {
                  boolean open = door == null ? thump.open : door.isOpen();
                  if (!open) {
                     return ddIndex;
                  } else {
                     return ddIndex >= 4 ? ddIndex - 3 : -1;
                  }
               }
            } else {
               return -1;
            }
         } else {
            return -1;
         }
      } else {
         return -1;
      }
   }

   public static IsoObject getGarageDoorPrev(IsoObject oneOfThree) {
      int oneOfThreeIndex = getGarageDoorIndex(oneOfThree);
      if (oneOfThreeIndex == -1) {
         return null;
      }

      if (oneOfThreeIndex == 1) {
         return null;
      }

      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      boolean north = door == null ? thump.north : door.north;
      IsoGridSquare sq = oneOfThree.getSquare();
      int prevX = sq.x - (north ? 1 : 0);
      int prevY = sq.y + (north ? 0 : 1);
      sq = IsoWorld.instance.currentCell.getGridSquare(prevX, prevY, sq.getZ());
      if (sq == null) {
         return null;
      }

      List<IsoObject> specialObjects = sq.getSpecialObjects();
      if (door != null) {
         for (int i = 0; i < specialObjects.size(); i++) {
            IsoObject obj = specialObjects.get(i);
            if (obj instanceof IsoDoor isoDoor && isoDoor.north == north && getGarageDoorIndex(obj) <= oneOfThreeIndex) {
               return obj;
            }
         }
      }

      if (thump != null) {
         for (int i = 0; i < specialObjects.size(); i++) {
            IsoObject obj = specialObjects.get(i);
            if (obj instanceof IsoThumpable isoThumpable && isoThumpable.north == north && getGarageDoorIndex(obj) <= oneOfThreeIndex) {
               return obj;
            }
         }
      }

      return null;
   }

   public static IsoObject getGarageDoorNext(IsoObject oneOfThree) {
      int oneOfThreeIndex = getGarageDoorIndex(oneOfThree);
      if (oneOfThreeIndex == -1) {
         return null;
      }

      if (oneOfThreeIndex == 3) {
         return null;
      }

      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thump = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      boolean north = door == null ? thump.north : door.north;
      IsoGridSquare sq = oneOfThree.getSquare();
      int nextX = sq.x + (north ? 1 : 0);
      int nextY = sq.y - (north ? 0 : 1);
      sq = IsoWorld.instance.currentCell.getGridSquare(nextX, nextY, sq.getZ());
      if (sq == null) {
         return null;
      }

      List<IsoObject> specialObjects = sq.getSpecialObjects();
      if (door != null) {
         for (int i = 0; i < specialObjects.size(); i++) {
            IsoObject obj = specialObjects.get(i);
            if (obj instanceof IsoDoor isoDoor && isoDoor.north == north && getGarageDoorIndex(obj) >= oneOfThreeIndex) {
               return obj;
            }
         }
      }

      if (thump != null) {
         for (int i = 0; i < specialObjects.size(); i++) {
            IsoObject obj = specialObjects.get(i);
            if (obj instanceof IsoThumpable isoThumpable && isoThumpable.north == north && getGarageDoorIndex(obj) >= oneOfThreeIndex) {
               return obj;
            }
         }
      }

      return null;
   }

   public static IsoObject getGarageDoorFirst(IsoObject oneOfThree) {
      int oneOfThreeIndex = getGarageDoorIndex(oneOfThree);
      if (oneOfThreeIndex == -1) {
         return null;
      }

      if (oneOfThreeIndex == 1) {
         return oneOfThree;
      }

      for (IsoObject prev = getGarageDoorPrev(oneOfThree); prev != null; prev = getGarageDoorPrev(prev)) {
         if (getGarageDoorIndex(prev) == 1) {
            return prev;
         }
      }

      return oneOfThree;
   }

   public void changeSprite(IsoDoor door) {
      door.sprite = door.isOpen() ? door.openSprite : door.closedSprite;
   }

   private static void toggleGarageDoorObject(IsoObject oneOfThree) {
      int oneOfThreeIndex = getGarageDoorIndex(oneOfThree);
      if (oneOfThreeIndex != -1) {
         IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
         IsoThumpable thumpable = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
         boolean open = door == null ? thumpable.open : door.isOpen();
         if (door != null) {
            door.setOpen(!open);
            door.setLockedByKey(false, false);
            door.sprite = door.isOpen() ? door.openSprite : door.closedSprite;
         }

         if (thumpable != null) {
            thumpable.open = !open;
            thumpable.setLockedByKey(false, false);
            thumpable.sprite = thumpable.open ? thumpable.openSprite : thumpable.closedSprite;
         }

         oneOfThree.getSquare().RecalcAllWithNeighbours(true);
         PolygonalMap2.instance.squareChanged(oneOfThree.getSquare());
         oneOfThree.invalidateRenderChunkLevel(256L);
      }
   }

   public static void toggleGarageDoor(IsoObject oneOfThree, boolean doSync) {
      ArrayList<IsoObject> doorPartsIndexes = new ArrayList<>();
      doorPartsIndexes.add(oneOfThree);
      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
      toggleGarageDoorObject(oneOfThree);

      for (IsoObject prev = getGarageDoorPrev(oneOfThree); prev != null; prev = getGarageDoorPrev(prev)) {
         toggleGarageDoorObject(prev);
         doorPartsIndexes.add(prev);
      }

      for (IsoObject next = getGarageDoorNext(oneOfThree); next != null; next = getGarageDoorNext(next)) {
         toggleGarageDoorObject(next);
         doorPartsIndexes.add(next);
      }

      if (GameClient.client || GameServer.server) {
         oneOfThree.sync(door.isOpen() ? 1 : 0);
      }

      for (int pn = 0; pn < IsoPlayer.numPlayers; pn++) {
         LosUtil.cachecleared[pn] = true;
      }

      IsoGridSquare.setRecalcLightTime(-1.0F);
      LuaEventManager.triggerEvent("OnContainerUpdate");
   }

   private static boolean isGarageDoorObstructed(IsoObject oneOfThree) {
      int oneOfThreeIndex = getGarageDoorIndex(oneOfThree);
      if (oneOfThreeIndex == -1) {
         return false;
      }

      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null;
      IsoThumpable thumpable = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null;
      boolean north = door == null ? thumpable.north : door.north;
      boolean open = door == null ? thumpable.open : door.isOpen();
      if (!open) {
         return false;
      }

      int minX = oneOfThree.square.x;
      int minY = oneOfThree.square.y;
      int maxX = minX;
      int maxY = minY;
      if (north) {
         for (IsoObject prev = getGarageDoorPrev(oneOfThree); prev != null; prev = getGarageDoorPrev(prev)) {
            minX--;
         }

         for (IsoObject next = getGarageDoorNext(oneOfThree); next != null; next = getGarageDoorNext(next)) {
            maxX++;
         }
      } else {
         for (IsoObject prev = getGarageDoorPrev(oneOfThree); prev != null; prev = getGarageDoorPrev(prev)) {
            maxY++;
         }

         for (IsoObject next = getGarageDoorNext(oneOfThree); next != null; next = getGarageDoorNext(next)) {
            minY--;
         }
      }

      int chunkMinX = PZMath.fastfloor((minX - 4.0F) / 8.0F);
      int chunkMinY = PZMath.fastfloor((minY - 4.0F) / 8.0F);
      int chunkMaxX = (int)Math.ceil((maxX + 4.0F) / 8.0F);
      int chunkMaxY = (int)Math.ceil((maxY + 4.0F) / 8.0F);
      int z = oneOfThree.square.z;

      for (int cy = chunkMinY; cy <= chunkMaxY; cy++) {
         for (int cx = chunkMinX; cx <= chunkMaxX; cx++) {
            IsoChunk chunk = GameServer.server ? ServerMap.instance.getChunk(cx, cy) : IsoWorld.instance.currentCell.getChunk(cx, cy);
            if (chunk != null) {
               for (int i = 0; i < chunk.vehicles.size(); i++) {
                  BaseVehicle vehicle = chunk.vehicles.get(i);

                  for (int y = minY; y <= maxY; y++) {
                     for (int x = minX; x <= maxX; x++) {
                        if (vehicle.isIntersectingSquare(x, y, z) && vehicle.isIntersectingSquare(x - (north ? 0 : 1), y - (north ? 1 : 0), z)) {
                           return true;
                        }
                     }
                  }
               }
            }
         }
      }

      return false;
   }

   public static boolean destroyGarageDoor(IsoObject oneOfThree) {
      int gdIndex = getGarageDoorIndex(oneOfThree);
      if (gdIndex == -1) {
         return false;
      }

      IsoObject prev = getGarageDoorPrev(oneOfThree);

      while (prev != null) {
         IsoObject prev2 = getGarageDoorPrev(prev);
         if (prev instanceof IsoDoor isoDoor) {
            isoDoor.destroy();
         } else if (prev instanceof IsoThumpable isoThumpable) {
            isoThumpable.destroy();
         }

         prev = prev2;
      }

      IsoObject next = getGarageDoorNext(oneOfThree);

      while (next != null) {
         IsoObject next2 = getGarageDoorNext(next);
         if (next instanceof IsoDoor isoDoor) {
            isoDoor.destroy();
         } else if (next instanceof IsoThumpable isoThumpable) {
            isoThumpable.destroy();
         }

         next = next2;
      }

      if (oneOfThree instanceof IsoDoor isoDoor) {
         isoDoor.destroy();
      } else if (oneOfThree instanceof IsoThumpable isoThumpable) {
         isoThumpable.destroy();
      }

      LuaEventManager.triggerEvent("OnContainerUpdate");
      return true;
   }

   @Override
   public IsoObject getRenderEffectMaster() {
      int ddIndex = getDoubleDoorIndex(this);
      if (ddIndex != -1) {
         IsoObject first = null;
         if (ddIndex == 2) {
            first = getDoubleDoorObject(this, 1);
         } else if (ddIndex == 3) {
            first = getDoubleDoorObject(this, 4);
         }

         if (first != null) {
            return first;
         }
      } else {
         IsoObject first = getGarageDoorFirst(this);
         if (first != null) {
            return first;
         }
      }

      return this;
   }

   @Override
   public int getRenderEffectObjectCount() {
      int ddIndex = getDoubleDoorIndex(this);
      if (ddIndex != -1) {
         return 2;
      }

      int gdIndex = getGarageDoorIndex(this);
      if (gdIndex == -1) {
         return 1;
      }

      IsoObject object = this;
      int count = 1;

      while ((object = getGarageDoorPrev(object)) != null) {
         count++;
      }

      object = this;

      while ((object = getGarageDoorNext(object)) != null) {
         count++;
      }

      return count;
   }

   @Override
   public IsoObject getRenderEffectObjectByIndex(int index) {
      int ddIndex = getDoubleDoorIndex(this);
      if (ddIndex != -1) {
         return getDoubleDoorObject(this, index);
      }

      int gdIndex = getGarageDoorIndex(this);
      if (gdIndex == -1) {
         return this;
      }

      IsoObject object = getGarageDoorFirst(this);

      for (int count = 0; object != null && count != index; count++) {
         object = getGarageDoorNext(object);
      }

      return object;
   }

   public String getThumpSound() {
      String soundName = this.getProperty(IsoPropertyType.THUMP_SOUND);
      if (!StringUtils.isNullOrWhitespace(soundName)) {
         return soundName;
      }

      return switch (this.getSoundPrefix()) {
         case "MetalGate" -> SoundKey.ZOMBIE_THUMP_CHAINLINK_FENCE.toString();
         case "MetalPoleGate", "MetalPoleGateDouble" -> SoundKey.ZOMBIE_THUMP_METAL_POLE_FENCE.toString();
         case "GarageDoor" -> SoundKey.ZOMBIE_THUMP_GARAGE_DOOR.toString();
         case "MetalDoor", "PrisonMetalDoor" -> SoundKey.ZOMBIE_THUMP_METAL.toString();
         case "SlidingGlassDoor" -> SoundKey.ZOMBIE_THUMP_WINDOW.toString();
         default -> SoundKey.ZOMBIE_THUMP_GENERIC.toString();
      };
   }

   public String getSoundPrefix() {
      if (this.closedSprite == null) {
         return "WoodDoor";
      }

      PropertyContainer props = this.closedSprite.getProperties();
      return props.has(IsoPropertyType.DOOR_SOUND) ? props.get(IsoPropertyType.DOOR_SOUND) : "WoodDoor";
   }

   public String getBreakSound() {
      return this.getSoundPrefix() + "Break";
   }

   private void playDoorSound(BaseCharacterSoundEmitter emitter, String suffix) {
      emitter.playSoundImpl(this.getSoundPrefix() + suffix, this);
   }

   @Override
   public SpriteModel getSpriteModel() {
      int ddIndex = getDoubleDoorIndex(this);
      return (ddIndex == 1 || ddIndex == 4) && getDoubleDoorObject(this, ddIndex == 1 ? 2 : 3) == null ? null : super.getSpriteModel();
   }

   public void forEachDoorObject(Consumer<IsoDoor> consumer) {
      forEachDoorObject(this, object -> {
         if (object instanceof IsoDoor door) {
            consumer.accept(door);
         }
      });
   }

   public static void forEachDoorObject(IsoObject object, Consumer<IsoObject> consumer) {
      if (getDoubleDoorIndex(object) != -1) {
         for (int ddIndex = 1; ddIndex <= 4; ddIndex++) {
            if (getDoubleDoorObject(object, ddIndex) instanceof IsoObject door) {
               consumer.accept(door);
            }
         }
      } else {
         consumer.accept(object);
         if (getGarageDoorIndex(object) != -1) {
            for (IsoObject prev = getGarageDoorPrev(object); prev != null; prev = getGarageDoorPrev(prev)) {
               consumer.accept(prev);
            }

            for (IsoObject next = getGarageDoorNext(object); next != null; next = getGarageDoorNext(next)) {
               consumer.accept(next);
            }
         }
      }
   }

   @Override
   public int getBaseForceOpenChance(IsoGameCharacter owner) {
      int burglarModifier = owner != null && owner.hasTrait(CharacterTrait.BURGLAR) ? 20 : 0;
      if (this.isGarageDoor()) {
         return -30 + burglarModifier;
      }

      switch (this.getEntityScript()) {
         case GameEntityScript entityScript:
            if (EntityKey.WOODEN_DOOR_LVL_1.toString().equals(entityScript.getName())) {
               return 30 + burglarModifier;
            } else if (EntityKey.WOODEN_DOOR_LVL_2.toString().equals(entityScript.getName())) {
               return 15 + burglarModifier;
            } else if (EntityKey.METAL_DOOR_LVL_1.toString().equals(entityScript.getName())) {
               return 15 + burglarModifier;
            } else if (EntityKey.METAL_DOOR_LVL_2.toString().equals(entityScript.getName())) {
               return -15 + burglarModifier;
            } else if (EntityKey.METAL_POLE_FENCE_GATE.toString().equals(entityScript.getName())) {
               return -15 + burglarModifier;
            } else if (EntityKey.DOUBLE_FENCE_GATE.toString().equals(entityScript.getName())) {
               return -15 + burglarModifier;
            }
         case null:
            if (this.getProperties() != null
               && this.getProperties().get(IsoPropertyType.DOOR_SOUND) != null
               && this.getProperties().get(IsoPropertyType.DOOR_SOUND).contains("Metal")) {
               return -30 + burglarModifier;
            }

            return 0;
      }
   }

   @Override
   public void forceOpen(IsoGameCharacter owner) {
      this.setIsLocked(false);
      this.setLockedByKey(false);
      if (!this.IsOpen() && ((IsoPlayer)owner).isLocalPlayer()) {
         this.ToggleDoor(owner);
      }
   }

   @Override
   public void failForceOpen(IsoGameCharacter owner) {
      if (GameServer.server) {
         GameServer.sendCharacterSound(owner, this.getBreakSound(), (byte)0);
      } else {
         owner.getEmitter().playSound(this.getBreakSound(), this);
      }

      if (owner.getPrimaryHandItem() instanceof HandWeapon crowbar) {
         this.Damage(crowbar.getDoorDamage(), owner);
         if (Rand.Next(100) < 50.0F - owner.getPerkLevel(Perks.Maintenance) * (this.isGarageDoor() ? 3.0F : 3.0F)) {
            crowbar.reduceCondition();
         }
      }
   }

   @Override
   public void forceStruggleEffects(IsoGameCharacter owner) {
      this.setRenderEffect(RenderEffectType.Hit_Door, true);
      pzopt.SoundPlace.next(this); // pzopt: bugfix 407, this call does not name the door
      owner.playSound((this.isGarageDoor() ? SoundKey.GARAGE_DOOR_LOCKED : SoundKey.DOOR_IS_LOCKED).toString());
      pzopt.SoundPlace.done(); // pzopt: bugfix 407
   }

   @Override
   public void forceStruggleDamage(IsoGameCharacter owner) {
      if (!owner.hasTrait(CharacterTrait.BURGLAR) || Rand.Next(100) < 50) {
         this.Damage(1, owner);
      }
   }

   @Override
   public boolean isNotValidForForcing() {
      return this.getObjectIndex() == -1 || this.isOpen() || this.isBarricaded() || this.isForceLocked();
   }

   /** pzopt: B540, the DoubleDoor number kept on the property container (PropertyContainer.pzoptBr540Int) instead of parsed each call. */
   public static int pzoptBr540_getDoubleDoorIndex(IsoObject oneOfFour) { // pzopt: B540
      if (oneOfFour == null || oneOfFour.getSquare() == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      PropertyContainer props = oneOfFour.getProperties(); // pzopt: B540
      if (props == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      int ddIndex = props.pzoptBr540Int(IsoPropertyType.DOUBLE_DOOR, 0); // pzopt: B540
      if (ddIndex < 1 || ddIndex > 8) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      IsoDoor door = oneOfFour instanceof IsoDoor isoDoor ? isoDoor : null; // pzopt: B540
      IsoThumpable thump = oneOfFour instanceof IsoThumpable isoThumpable ? isoThumpable : null; // pzopt: B540
      if (door == null && thump == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      boolean open = door == null ? thump.open : door.isOpen(); // pzopt: B540
      if (open) { // pzopt: B540
         return ddIndex >= 5 ? ddIndex - 4 : -1; // pzopt: B540
      } // pzopt: B540
      return ddIndex; // pzopt: B540
   } // pzopt: B540

   /** pzopt: B540, check form: the kept number against the game's parse. */
   public static int pzoptBr540c_getDoubleDoorIndex(IsoObject oneOfFour) { // pzopt: B540
      if (oneOfFour != null && oneOfFour.getSquare() != null && oneOfFour.getProperties() != null) { // pzopt: B540
         PropertyContainer props = oneOfFour.getProperties(); // pzopt: B540
         int kept = props.pzoptBr540Int(IsoPropertyType.DOUBLE_DOOR, 0); // pzopt: B540
         pzopt.Br.check(540, props.has(IsoPropertyType.DOUBLE_DOOR) ? Integer.parseInt(props.get(IsoPropertyType.DOUBLE_DOOR)) : Integer.MIN_VALUE, kept); // pzopt: B540
      } // pzopt: B540
      return pzoptStock_getDoubleDoorIndex(oneOfFour); // pzopt: B540
   } // pzopt: B540

   public static int pzoptStock_getDoubleDoorIndex(IsoObject oneOfFour) { // pzopt: B540
      throw new UnsupportedOperationException("filled by the agent"); // pzopt: B540
   } // pzopt: B540

   /** pzopt: B540, the GarageDoor number kept on the property container. */
   public static int pzoptBr540_getGarageDoorIndex(IsoObject oneOfThree) { // pzopt: B540
      if (oneOfThree == null || oneOfThree.getSquare() == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      PropertyContainer props = oneOfThree.getProperties(); // pzopt: B540
      if (props == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      int ddIndex = props.pzoptBr540Int(IsoPropertyType.GARAGE_DOOR, 1); // pzopt: B540
      if (ddIndex < 1 || ddIndex > 6) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      IsoDoor door = oneOfThree instanceof IsoDoor isoDoor ? isoDoor : null; // pzopt: B540
      IsoThumpable thump = oneOfThree instanceof IsoThumpable isoThumpable ? isoThumpable : null; // pzopt: B540
      if (door == null && thump == null) { // pzopt: B540
         return -1; // pzopt: B540
      } // pzopt: B540
      boolean open = door == null ? thump.open : door.isOpen(); // pzopt: B540
      if (open) { // pzopt: B540
         return ddIndex >= 4 ? ddIndex - 3 : -1; // pzopt: B540
      } // pzopt: B540
      return ddIndex; // pzopt: B540
   } // pzopt: B540

   public static int pzoptBr540c_getGarageDoorIndex(IsoObject oneOfThree) { // pzopt: B540
      if (oneOfThree != null && oneOfThree.getSquare() != null && oneOfThree.getProperties() != null) { // pzopt: B540
         PropertyContainer props = oneOfThree.getProperties(); // pzopt: B540
         int kept = props.pzoptBr540Int(IsoPropertyType.GARAGE_DOOR, 1); // pzopt: B540
         pzopt.Br.check(540, props.has(IsoPropertyType.GARAGE_DOOR) ? Integer.parseInt(props.get(IsoPropertyType.GARAGE_DOOR)) : Integer.MIN_VALUE, kept); // pzopt: B540
      } // pzopt: B540
      return pzoptStock_getGarageDoorIndex(oneOfThree); // pzopt: B540
   } // pzopt: B540

   public static int pzoptStock_getGarageDoorIndex(IsoObject oneOfThree) { // pzopt: B540
      throw new UnsupportedOperationException("filled by the agent"); // pzopt: B540
   } // pzopt: B540

   public enum DoorType {
      WeakWooden,
      StrongWooden;
   }
}
