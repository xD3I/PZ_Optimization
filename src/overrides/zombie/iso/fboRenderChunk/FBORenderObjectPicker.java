package zombie.iso.fboRenderChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.joml.Vector2f;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.logger.ExceptionLogger;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture;
import zombie.debug.DebugOptions;
import zombie.iso.IsoCamera;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.IsoObjectPicker;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.IsoObjectPicker.ClickObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.objects.IsoCurtain;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWindowFrame;
import zombie.iso.sprite.IsoSprite;
import zombie.popman.ObjectPool;

public final class FBORenderObjectPicker {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.fboRenderChunk.FBORenderObjectPicker");
   }

   private static FBORenderObjectPicker instance;
   private final ObjectPool<ClickObject> clickObjectPool = new ObjectPool(ClickObject::new, "FBORenderObjectPicker.clickObjectPool");
   private final ArrayList<IsoObject> objects = new ArrayList<>();
   private final List<ClickObject> clickObjects = new ArrayList<>(128);
   private final List<ClickObject> choices = new ArrayList<>(32);
   private final int[] leftSideXy = new int[]{0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3};
   private final int[] rightSideXy = new int[]{0, 0, 1, 0, 1, 1, 2, 1, 2, 2, 3, 2, 3, 3};

   public static FBORenderObjectPicker getInstance() {
      if (instance == null) {
         instance = new FBORenderObjectPicker();
      }

      return instance;
   }

   public ClickObject ContextPick(int screenX, int screenY) {
      int playerIndex = 0;
      float zoom = Core.getInstance().getZoom(0);
      float x = screenX * zoom;
      float y = screenY * zoom;
      this.clickObjectPool.releaseAll(this.clickObjects);
      this.clickObjects.clear();
      this.getClickObjects(screenX, screenY, this.clickObjects);
      this.choices.clear();

      for (int n = this.clickObjects.size() - 1; n >= 0; n--) {
         ClickObject clickObject = this.clickObjects.get(n);
         IsoObject object = clickObject.tile;
         if (!(object instanceof IsoPlayer) || object != IsoPlayer.players[0]) {
            IsoSprite sprite = object.sprite;
            if (sprite != null) {
               float targetAlpha = object.getRenderInfo(0).targetAlpha;
               if (targetAlpha == 0.0F || this.shouldIgnoreWallLikeObject(object, sprite, targetAlpha)) {
                  continue;
               }
            }

            if (x > clickObject.x
               && y > clickObject.y
               && x <= clickObject.x + clickObject.width
               && y <= clickObject.y + clickObject.height
               && !(object instanceof IsoPlayer)) {
               if (clickObject.scaleX == 1.0F && clickObject.scaleY == 1.0F) {
                  if (object.isMaskClicked((int)(x - clickObject.x), (int)(y - clickObject.y), clickObject.flip)) {
                     if (object.rerouteMask != null) {
                        clickObject.tile = object.rerouteMask;
                     }

                     clickObject.lx = PZMath.fastfloor(x) - clickObject.x;
                     clickObject.ly = PZMath.fastfloor(y) - clickObject.y;
                     this.choices.add(clickObject);
                  }
               } else {
                  float x1 = clickObject.x + (x - clickObject.x) / clickObject.scaleX;
                  float y1 = clickObject.y + (y - clickObject.y) / clickObject.scaleY;
                  if (object.isMaskClicked((int)(x1 - clickObject.x), (int)(y1 - clickObject.y), clickObject.flip)) {
                     if (object.rerouteMask != null) {
                        clickObject.tile = object.rerouteMask;
                     }

                     clickObject.lx = PZMath.fastfloor(x) - clickObject.x;
                     clickObject.ly = PZMath.fastfloor(y) - clickObject.y;
                     this.choices.add(clickObject);
                  }
               }
            }
         }
      }

      if (this.choices.isEmpty()) {
         return null;
      }

      for (int i = 0; i < this.choices.size(); i++) {
         ClickObject choice = this.choices.get(i);
         choice.score = choice.calculateScore();
      }

      try {
         this.choices.sort(IsoObjectPicker.comp);
      } catch (IllegalArgumentException ex) {
         if (Core.debug) {
            ExceptionLogger.logException(ex);
         }

         return null;
      }

      return this.choices.get(this.choices.size() - 1);
   }

   private boolean shouldIgnoreWallLikeObject(IsoObject object, IsoSprite sprite, float targetAlpha) {
      if (!sprite.hasProperty(IsoFlagType.cutW) && !sprite.hasProperty(IsoFlagType.cutN)) {
         return false;
      } else if (object instanceof IsoWindow) {
         return false;
      } else if (object instanceof IsoThumpable isoThumpable && isoThumpable.isDoor()) {
         return false;
      } else {
         return object instanceof IsoDoor ? false : targetAlpha < 1.0F;
      }
   }

   private boolean shouldIgnoreCutawayWall(IsoObject object) {
      if (object instanceof IsoWindowFrame windowFrame && !windowFrame.hasWindow()) {
         return false;
      } else {
         if (object instanceof IsoThumpable thumpable && thumpable.isWindow()) {
            IsoGridSquare isoGridSquare = object.getSquare();
            if (isoGridSquare.getWindow(thumpable.getGridSquareEdgeFacingDirection()) == null) {
               return false;
            }
         }

         return !(object instanceof IsoDoor);
      }
   }

   public void getClickObjects(int screenX, int screenY, List<ClickObject> clickObjects) {
      int playerIndex = 0;
      float zoom = Core.getInstance().getZoom(0);
      float x = screenX * zoom;
      float y = screenY * zoom;
      this.getObjectsAt((int)x, (int)y, this.objects);

      for (int i = 0; i < this.objects.size(); i++) {
         IsoObject object = this.objects.get(i);
         FBORenderLevels renderLevels = object.getSquare().getChunk().getRenderLevels(0);
         FBORenderChunk renderChunk = renderLevels.getFBOForLevel(object.getSquare().z, zoom);
         if (renderChunk != null && !this.handleWaterShader(object, clickObjects)) {
            ObjectRenderInfo renderInfo = object.getRenderInfo(0);
            if (!renderInfo.cutaway || !this.shouldIgnoreCutawayWall(object)) {
               ClickObject clickObject = (ClickObject)this.clickObjectPool.alloc();
               clickObject.tile = object;
               clickObject.square = object.getSquare();
               if (renderInfo.layer == ObjectRenderLayer.Translucent
                  || renderInfo.layer == ObjectRenderLayer.TranslucentFloor
                  || renderInfo.layer == ObjectRenderLayer.TranslucentSE) {
                  clickObject.x = (int)renderInfo.renderX;
                  clickObject.y = (int)renderInfo.renderY;
               } else if (DebugOptions.instance.fboRenderChunk.combinedFbo.getValue()) {
                  clickObject.x = (int)(renderChunk.renderX + renderInfo.renderX);
                  clickObject.y = (int)(renderChunk.renderY + renderInfo.renderY);
               } else {
                  clickObject.x = (int)(renderChunk.renderX * zoom + renderInfo.renderX);
                  clickObject.y = (int)(renderChunk.renderY * zoom + renderInfo.renderY);
               }

               clickObject.z = object.getSquare().getZ();
               clickObject.width = (int)renderInfo.renderWidth;
               clickObject.height = (int)renderInfo.renderHeight;
               clickObject.scaleX = (int)renderInfo.renderScaleX;
               clickObject.scaleY = (int)renderInfo.renderScaleY;
               clickObject.flip = false;
               clickObject.score = 0;
               clickObjects.add(clickObject);
            }
         }
      }

      if (pzopt.Ds.sortsOn() && this.pzoptSorted(clickObjects)) return; // pzopt: dsSorts
      clickObjects.sort(
         Comparator.<ClickObject>comparingInt(o -> o.square.z)
            .thenComparingInt(FBORenderObjectPicker::renderLayerIndex)
            .thenComparingInt(o -> o.square.x + o.square.y * 100000)
      );
   }

   private final pzopt.ds.KeySort pzoptSort = pzopt.Ds.SORTS ? new pzopt.ds.KeySort() : null; // pzopt: dsSorts

   /** pzopt: dsSorts, the order below by one long an object: level, layer, square, place in the list. False (nothing done) when one does not fit. */
   private boolean pzoptSorted(List<ClickObject> l) { // pzopt
      int n = l.size(); // pzopt
      if (n >= 32768 || !(l instanceof ArrayList<ClickObject> list)) { // pzopt
         return false; // pzopt
      } // pzopt
      long[] keys = this.pzoptSort.keys(n); // pzopt
      for (int i = 0; i < n; i++) { // pzopt
         ClickObject o = list.get(i); // pzopt
         int z = o.square.z + 32; // pzopt
         if (z < 0 || z > 63 || o.tile.getRenderInfo(0).layer == null) { // pzopt
            return false; // pzopt
         } // pzopt
         long at = (long)(o.square.x + o.square.y * 100000) - Integer.MIN_VALUE; // pzopt
         keys[i] = (long)z << 57 | (long)renderLayerIndex(o) << 47 | at << 15 | i; // pzopt
      } // pzopt
      ArrayList<ClickObject> stock = pzopt.ds.KeySort.stock( // pzopt: devDsCheck
         list, Comparator.<ClickObject>comparingInt(o -> o.square.z).thenComparingInt(FBORenderObjectPicker::renderLayerIndex).thenComparingInt(o -> o.square.x + o.square.y * 100000) // pzopt
      ); // pzopt
      this.pzoptSort.apply(list, n, 32767); // pzopt
      pzopt.ds.KeySort.same(stock, list, n, "click objects"); // pzopt
      return true; // pzopt
   } // pzopt

   boolean handleWaterShader(IsoObject object, List<ClickObject> clickObjects) {
      int playerIndex = 0;
      if (object.getRenderInfo(0).layer != ObjectRenderLayer.None) {
         return false;
      } else if (object.sprite != null && object.sprite.getProperties().has(IsoFlagType.water)) {
         IsoGridSquare square = object.square;
         ClickObject clickObject = (ClickObject)this.clickObjectPool.alloc();
         clickObject.tile = object;
         clickObject.square = square;
         clickObject.x = (int)(IsoUtils.XToScreen(square.x, square.y, square.z, 0) - IsoCamera.getOffX(0) - object.offsetX);
         clickObject.y = (int)(IsoUtils.YToScreen(square.x, square.y, square.z, 0) - IsoCamera.getOffY(0) - object.offsetY);
         clickObject.width = 128;
         clickObject.height = 256;
         clickObject.scaleX = 1.0F;
         clickObject.scaleY = 1.0F;
         clickObject.flip = false;
         clickObject.score = 0;
         clickObjects.add(clickObject);
         return true;
      } else {
         return false;
      }
   }

   static int renderLayerIndex(ClickObject o) {
      return switch (o.tile.getRenderInfo(0).layer) {
         case None -> 1000;
         case Floor, TranslucentFloor -> 0;
         case Vegetation -> 1;
         case Corpse -> 2;
         case MinusFloor, Translucent -> 3;
         case WorldInventoryObject -> 4;
         case MinusFloorSE, TranslucentSE -> 5;
         default -> throw new MatchException(null, null);
      };
   }

   void getObjectsAt(int screenX, int screenY, ArrayList<IsoObject> objects) {
      objects.clear();
      int playerIndex = 0;
      IsoPlayer player = IsoPlayer.players[0];
      if (player.getZi() < 0) {
         for (int z = -32; z < 0; z++) {
            float worldX = IsoUtils.XToIso(0, screenX, screenY, z);
            float worldY = IsoUtils.YToIso(0, screenX, screenY, z);
            boolean bRightOfSquare = worldX % 1.0F > worldY % 1.0F;
            int[] dxy = bRightOfSquare ? this.rightSideXy : this.leftSideXy;

            for (int i = 0; i < dxy.length; i += 2) {
               this.getObjectsOnSquare((int)worldX + dxy[i], (int)worldY + dxy[i + 1], z, objects);
            }

            this.getCorpsesNear(PZMath.fastfloor(worldX), PZMath.fastfloor(worldY), z, objects, bRightOfSquare, screenX, screenY);
         }
      } else {
         for (int z = 0; z <= 31; z++) {
            float worldX = IsoUtils.XToIso(0, screenX, screenY, z);
            float worldY = IsoUtils.YToIso(0, screenX, screenY, z);
            boolean bRightOfSquare = PZMath.coordmodulof(worldX, 1) > PZMath.coordmodulof(worldY, 1);
            int[] dxy = bRightOfSquare ? this.rightSideXy : this.leftSideXy;

            for (int i = 0; i < dxy.length; i += 2) {
               this.getObjectsOnSquare(PZMath.fastfloor(worldX) + dxy[i], PZMath.fastfloor(worldY) + dxy[i + 1], z, objects);
            }

            this.getCorpsesNear(PZMath.fastfloor(worldX), PZMath.fastfloor(worldY), z, objects, bRightOfSquare, screenX, screenY);
         }
      }
   }

   void getObjectsOnSquare(int worldX, int worldY, int z, ArrayList<IsoObject> objects) {
      IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(worldX, worldY, z);
      if (square != null) {
         int playerIndex = 0;
         List<IsoObject> objects1 = square.getObjects();
         int numObjects = objects1.size();

         for (int i = 0; i < numObjects; i++) {
            IsoObject object = objects1.get(i);
            ObjectRenderInfo renderInfo = object.getRenderInfo(0);
            if (renderInfo.layer != ObjectRenderLayer.None && renderInfo.targetAlpha != 0.0F) {
               if (!(renderInfo.renderWidth <= 0.0F) && !(renderInfo.renderHeight <= 0.0F)) {
                  objects.add(object);
               }
            } else if (object.sprite != null && object.sprite.getProperties().has(IsoFlagType.water)) {
               objects.add(object);
            }
         }
      }
   }

   void getCorpsesNear(int worldX, int worldY, int z, ArrayList<IsoObject> objects, boolean bRightOfSquare, int screenX, int screenY) {
      for (int dy = -1; dy <= 1; dy++) {
         for (int dx = -1; dx <= 1; dx++) {
            this.getCorpsesNear(worldX + dx, worldY + dy, z, objects, screenX, screenY);
         }
      }
   }

   void getCorpsesNear(int worldX, int worldY, int z, ArrayList<IsoObject> objects, int screenX, int screenY) {
      IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(worldX, worldY, z);
      if (square != null) {
         ArrayList<IsoMovingObject> corpses = square.getStaticMovingObjects();

         for (int i = 0; i < corpses.size(); i++) {
            if (corpses.get(i) instanceof IsoDeadBody deadBody && deadBody.isMouseOver(screenX, screenY)) {
               objects.add(deadBody);
            }
         }
      }
   }

   IsoObject getFirst(int screenX, int screenY, FBORenderObjectPicker.IObjectPickerPredicate predicate) {
      int playerIndex = 0;
      float zoom = Core.getInstance().getZoom(0);
      float x = screenX * zoom;
      float y = screenY * zoom;
      this.clickObjectPool.releaseAll(this.clickObjects);
      this.clickObjects.clear();
      this.getClickObjects(screenX, screenY, this.clickObjects);

      for (int i = this.clickObjects.size() - 1; i >= 0; i--) {
         ClickObject clickObject = this.clickObjects.get(i);
         int c = predicate.test(clickObject, x, y);
         if (c == -1) {
            return null;
         }

         if (c == 1) {
            return clickObject.tile;
         }
      }

      return null;
   }

   public IsoObject PickDoor(int screenX, int screenY, boolean bTransparent) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (!(obj.tile instanceof IsoDoor)) {
            return 0;
         }

         if (obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
            return 0;
         }

         if (bTransparent != obj.tile.getRenderInfo(0).targetAlpha < 1.0F) {
            return 0;
         }

         if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
            int lx = PZMath.fastfloor(x - obj.x);
            int ly = PZMath.fastfloor(y - obj.y);
            if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
               return 1;
            }
         }

         return 0;
      });
   }

   public IsoObject PickWindow(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (!(obj.tile instanceof IsoWindow) && !(obj.tile instanceof IsoCurtain)) {
            return 0;
         }

         if (obj.tile.sprite != null && obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
            return 0;
         }

         if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
            int lx = PZMath.fastfloor(x - obj.x);
            int ly = PZMath.fastfloor(y - obj.y);
            if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
               return 1;
            }

            if (obj.tile instanceof IsoWindow) {
               boolean above = false;
               boolean below = false;

               for (int ty = ly; ty >= 0; ty--) {
                  if (obj.tile.isMaskClicked(lx, ty)) {
                     above = true;
                     break;
                  }
               }

               for (int ty = ly; ty < obj.height; ty++) {
                  if (obj.tile.isMaskClicked(lx, ty)) {
                     below = true;
                     break;
                  }
               }

               if (above && below) {
                  return 1;
               }
            }
         }

         return 0;
      });
   }

   public IsoObject PickWindowFrame(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (!(obj.tile instanceof IsoWindowFrame)) {
            return 0;
         }

         if (obj.tile.sprite != null && obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
            return 0;
         }

         if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
            int lx = PZMath.fastfloor(x - obj.x);
            int ly = PZMath.fastfloor(y - obj.y);
            if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
               return 1;
            }

            boolean above = false;
            boolean below = false;

            for (int ty = ly; ty >= 0; ty--) {
               if (obj.tile.isMaskClicked(lx, ty)) {
                  above = true;
                  break;
               }
            }

            for (int ty = ly; ty < obj.height; ty++) {
               if (obj.tile.isMaskClicked(lx, ty)) {
                  below = true;
                  break;
               }
            }

            if (above && below) {
               return 1;
            }
         }

         return 0;
      });
   }

   public IsoObject PickThumpable(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (obj.tile instanceof IsoThumpable thump) {
            if (obj.tile.sprite != null && obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
               return 0;
            }

            if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
               int lx = (int)(x - obj.x);
               int ly = (int)(y - obj.y);
               if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
                  return 1;
               }

               if (thump.isWindow()) {
                  boolean above = false;
                  boolean below = false;

                  for (int ty = ly; ty >= 0; ty--) {
                     if (obj.tile.isMaskClicked(lx, ty)) {
                        above = true;
                        break;
                     }
                  }

                  for (int ty = ly; ty < obj.height; ty++) {
                     if (obj.tile.isMaskClicked(lx, ty)) {
                        below = true;
                        break;
                     }
                  }

                  if (above && below) {
                     return 1;
                  }
               }
            }

            return 0;
         } else {
            return 0;
         }
      });
   }

   public IsoObject PickHoppable(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (!obj.tile.isHoppable()) {
            return 0;
         }

         if (obj.tile.sprite != null && obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
            return 0;
         }

         if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
            int lx = (int)(x - obj.x);
            int ly = (int)(y - obj.y);
            if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
               return 1;
            }
         }

         return 0;
      });
   }

   public IsoObject PickCorpse(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (obj.tile instanceof IsoDeadBody isoDeadBody) {
            return isoDeadBody.isMouseOver(x, y) ? 1 : 0;
         } else {
            if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
               if (obj.tile.getRenderInfo(0).targetAlpha < 1.0F) {
                  return 0;
               }

               if (obj.tile.isMaskClicked((int)(x - obj.x), (int)(y - obj.y), obj.flip) && !(obj.tile instanceof IsoWindow)) {
                  return -1;
               }
            }

            return 0;
         }
      });
   }

   public IsoObject PickTree(int screenX, int screenY) {
      return this.getFirst(screenX, screenY, (obj, x, y) -> {
         int playerIndex = 0;
         if (!(obj.tile instanceof IsoTree)) {
            return 0;
         }

         if (obj.tile.sprite != null && obj.tile.getRenderInfo(0).targetAlpha == 0.0F) {
            return 0;
         }

         if (obj.contains(x, y, IsoPlayer.players[0].getZi())) {
            int lx = (int)(x - obj.x);
            int ly = (int)(y - obj.y);
            if (obj.tile.isMaskClicked(lx, ly, obj.flip)) {
               return 1;
            }
         }

         return 0;
      });
   }

   public Vector2f getPointRelativeToTopLeftOfTexture(IsoObject object, int screenX, int screenY, Vector2f out) {
      if (object == null) {
         return null;
      }

      if (object.getSprite() == null) {
         return null;
      }

      Texture texture = object.getSprite().getTextureForCurrentFrame(object.getDir(), object);
      if (texture == null) {
         return null;
      }

      if (object.getSquare() == null) {
         return null;
      }

      int playerIndex = 0;
      float zoom = Core.getInstance().getZoom(0);
      FBORenderLevels renderLevels = object.getSquare().getChunk().getRenderLevels(0);
      FBORenderChunk renderChunk = renderLevels.getFBOForLevel(object.getSquare().z, zoom);
      if (renderChunk == null) {
         return null;
      }

      ObjectRenderInfo renderInfo = object.getRenderInfo(0);
      int clickObjectX;
      int clickObjectY;
      if (renderInfo.layer == ObjectRenderLayer.Translucent
         || renderInfo.layer == ObjectRenderLayer.TranslucentFloor
         || renderInfo.layer == ObjectRenderLayer.TranslucentSE) {
         clickObjectX = (int)renderInfo.renderX;
         clickObjectY = (int)renderInfo.renderY;
      } else if (DebugOptions.instance.fboRenderChunk.combinedFbo.getValue()) {
         clickObjectX = (int)(renderChunk.renderX + renderInfo.renderX);
         clickObjectY = (int)(renderChunk.renderY + renderInfo.renderY);
      } else {
         clickObjectX = (int)(renderChunk.renderX * zoom + renderInfo.renderX);
         clickObjectY = (int)(renderChunk.renderY * zoom + renderInfo.renderY);
      }

      out.x = screenX * zoom - clickObjectX - texture.getOffsetX();
      out.y = screenY * zoom - clickObjectY - texture.getOffsetY();
      return out;
   }

   public interface IObjectPickerPredicate {
      int test(ClickObject var1, float var2, float var3);
   }
}
