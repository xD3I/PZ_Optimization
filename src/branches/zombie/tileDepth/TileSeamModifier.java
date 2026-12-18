package zombie.tileDepth;

import java.util.function.Consumer;
import zombie.core.Color;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.debug.DebugOptions;
import zombie.iso.IsoDirections;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.sprite.IsoSprite;
import zombie.tileDepth.TileDepthMapManager.TileDepthPreset;
import zombie.tileDepth.TileSeamManager.Tiles;

public class TileSeamModifier implements Consumer<TextureDraw> {
   public static TileSeamModifier instance = new TileSeamModifier();
   private Texture depthTexture;
   private Texture maskTexture;
   private IsoSprite sprite;
   private TileSeamModifier.Type seamType;
   protected final int[] col = new int[4];
   protected int colTint;
   protected boolean isShore;
   protected final float[] waterDepth = new float[4];
   private float[] vertices;
   private final int[] colFloor = new int[4];

   public void accept(TextureDraw textureDraw) {
      Texture tex0 = textureDraw.tex;
      Texture tex1 = this.depthTexture;
      Texture tex2 = this.maskTexture;
      float left = textureDraw.x0 - tex0.getOffsetX();
      float top = textureDraw.y0 - tex0.getOffsetY();
      float x0;
      float y0;
      float x1;
      float y1;
      float x2;
      float y2;
      float x3;
      float y3;
      if (this.vertices == null) {
         x0 = x3 = PZMath.max(tex0.offsetX, tex1.offsetX, tex2.offsetX);
         x1 = x2 = PZMath.min(tex0.offsetX + tex0.getWidth(), tex1.offsetX + tex1.getWidth(), tex2.offsetX + tex2.getWidth());
         y0 = y1 = PZMath.max(tex0.offsetY, tex1.offsetY, tex2.offsetY);
         y2 = y3 = PZMath.min(tex0.offsetY + tex0.getHeight(), tex1.offsetY + tex1.getHeight(), tex2.offsetY + tex2.getHeight());
      } else {
         x0 = this.vertices[0];
         y0 = this.vertices[1];
         x1 = this.vertices[2];
         y1 = this.vertices[3];
         x2 = this.vertices[4];
         y2 = this.vertices[5];
         x3 = this.vertices[6];
         y3 = this.vertices[7];
      }

      textureDraw.x0 = left + x0;
      textureDraw.x1 = left + x1;
      textureDraw.x2 = left + x2;
      textureDraw.x3 = left + x3;
      textureDraw.y0 = top + y0;
      textureDraw.y1 = top + y1;
      textureDraw.y2 = top + y2;
      textureDraw.y3 = top + y3;
      textureDraw.u0 = (tex0.getXStart() * tex0.getWidthHW() + (x0 - tex0.offsetX)) / tex0.getWidthHW();
      textureDraw.u1 = (tex0.getXStart() * tex0.getWidthHW() + (x1 - tex0.offsetX)) / tex0.getWidthHW();
      textureDraw.u2 = (tex0.getXStart() * tex0.getWidthHW() + (x2 - tex0.offsetX)) / tex0.getWidthHW();
      textureDraw.u3 = (tex0.getXStart() * tex0.getWidthHW() + (x3 - tex0.offsetX)) / tex0.getWidthHW();
      textureDraw.v0 = (tex0.getYStart() * tex0.getHeightHW() + (y0 - tex0.offsetY)) / tex0.getHeightHW();
      textureDraw.v1 = (tex0.getYStart() * tex0.getHeightHW() + (y1 - tex0.offsetY)) / tex0.getHeightHW();
      textureDraw.v2 = (tex0.getYStart() * tex0.getHeightHW() + (y2 - tex0.offsetY)) / tex0.getHeightHW();
      textureDraw.v3 = (tex0.getYStart() * tex0.getHeightHW() + (y3 - tex0.offsetY)) / tex0.getHeightHW();
      textureDraw.tex1 = this.depthTexture;
      textureDraw.tex1U0 = (tex1.getXStart() * tex1.getWidthHW() + (x0 - tex1.offsetX)) / tex1.getWidthHW();
      textureDraw.tex1U1 = (tex1.getXStart() * tex1.getWidthHW() + (x1 - tex1.offsetX)) / tex1.getWidthHW();
      textureDraw.tex1U2 = (tex1.getXStart() * tex1.getWidthHW() + (x2 - tex1.offsetX)) / tex1.getWidthHW();
      textureDraw.tex1U3 = (tex1.getXStart() * tex1.getWidthHW() + (x3 - tex1.offsetX)) / tex1.getWidthHW();
      textureDraw.tex1V0 = (tex1.getYStart() * tex1.getHeightHW() + (y0 - tex1.offsetY)) / tex1.getHeightHW();
      textureDraw.tex1V1 = (tex1.getYStart() * tex1.getHeightHW() + (y1 - tex1.offsetY)) / tex1.getHeightHW();
      textureDraw.tex1V2 = (tex1.getYStart() * tex1.getHeightHW() + (y2 - tex1.offsetY)) / tex1.getHeightHW();
      textureDraw.tex1V3 = (tex1.getYStart() * tex1.getHeightHW() + (y3 - tex1.offsetY)) / tex1.getHeightHW();
      textureDraw.tex2 = this.maskTexture;
      textureDraw.tex2U0 = (tex2.getXStart() * tex2.getWidthHW() + (x0 - tex2.offsetX)) / tex2.getWidthHW();
      textureDraw.tex2U1 = (tex2.getXStart() * tex2.getWidthHW() + (x1 - tex2.offsetX)) / tex2.getWidthHW();
      textureDraw.tex2U2 = (tex2.getXStart() * tex2.getWidthHW() + (x2 - tex2.offsetX)) / tex2.getWidthHW();
      textureDraw.tex2U3 = (tex2.getXStart() * tex2.getWidthHW() + (x3 - tex2.offsetX)) / tex2.getWidthHW();
      textureDraw.tex2V0 = (tex2.getYStart() * tex2.getHeightHW() + (y0 - tex2.offsetY)) / tex2.getHeightHW();
      textureDraw.tex2V1 = (tex2.getYStart() * tex2.getHeightHW() + (y1 - tex2.offsetY)) / tex2.getHeightHW();
      textureDraw.tex2V2 = (tex2.getYStart() * tex2.getHeightHW() + (y2 - tex2.offsetY)) / tex2.getHeightHW();
      textureDraw.tex2V3 = (tex2.getYStart() * tex2.getHeightHW() + (y3 - tex2.offsetY)) / tex2.getHeightHW();
      if (this.seamType == TileSeamModifier.Type.Floor) {
         this.applyShading_Floor(textureDraw);
      }

      if (this.seamType == TileSeamModifier.Type.Wall) {
         this.applyShading_Wall(textureDraw);
      }
   }

   public void setVertColors(int col0, int col1, int col2, int col3) {
      this.col[0] = col0;
      this.col[1] = col1;
      this.col[2] = col2;
      this.col[3] = col3;
   }

   public void setAlpha4(float alpha) {
      int byteA = (int)(alpha * 255.0F) & 0xFF;
      this.col[0] = this.col[0] & 16777215 | byteA << 24;
      this.col[1] = this.col[1] & 16777215 | byteA << 24;
      this.col[2] = this.col[2] & 16777215 | byteA << 24;
      this.col[3] = this.col[3] & 16777215 | byteA << 24;
   }

   public void setShore(boolean isShore) {
      this.isShore = isShore;
   }

   public void setWaterDepth(float val0, float val1, float val2, float val3) {
      this.waterDepth[0] = val0;
      this.waterDepth[1] = val1;
      this.waterDepth[2] = val2;
      this.waterDepth[3] = val3;
   }

   public void setTintColor(int tintABGR) {
      this.colTint = tintABGR;
   }

   public void setupFloorDepth(IsoSprite sprite, Tiles tiles) {
      this.depthTexture = TileDepthMapManager.instance.getTextureForPreset(TileDepthPreset.Floor);
      this.maskTexture = TileSeamManager.instance.getTexture(tiles);
      this.sprite = sprite;
      this.seamType = TileSeamModifier.Type.Floor;
      this.vertices = TileSeamManager.instance.getVertices(tiles);

      for (int i = 0; i < 4; i++) {
         this.colFloor[i] = this.col[i];
      }

      if (tiles == Tiles.FloorSouth) {
         this.colFloor[0] = this.col[3];
         this.colFloor[1] = this.col[2];
      }

      if (tiles == Tiles.FloorEast) {
         this.colFloor[0] = this.colFloor[3] = this.col[2];
         this.colFloor[2] = this.col[1];
      }
   }

   public void setupFloorDepth(IsoSprite sprite, Tiles tiles, TileDepthTexture depthTexture) {
      this.depthTexture = depthTexture.getTexture();
      this.maskTexture = TileSeamManager.instance.getTexture(tiles);
      this.sprite = sprite;
      this.seamType = TileSeamModifier.Type.Floor;
      this.vertices = TileSeamManager.instance.getVertices(tiles);

      for (int i = 0; i < 4; i++) {
         this.colFloor[i] = this.col[i];
      }

      if (tiles == Tiles.FloorSouthOneThird || tiles == Tiles.FloorSouthTwoThirds) {
         this.colFloor[0] = this.col[3];
         this.colFloor[1] = this.col[2];
      }

      if (tiles == Tiles.FloorEastOneThird || tiles == Tiles.FloorEastTwoThirds) {
         this.colFloor[0] = this.colFloor[3] = this.col[2];
         this.colFloor[2] = this.col[1];
      }
   }

   public void setupWallDepth(IsoSprite sprite, IsoDirections dir) {
      this.depthTexture = TileDepthMapManager.instance.getTextureForPreset(switch (dir) {
         case N -> {
            if (sprite.getProperties().has(IsoFlagType.DoorWallN) && !sprite.getProperties().has(IsoFlagType.doorN)) {
               yield TileDepthPreset.NDoorFrame;
            }
            yield TileDepthPreset.NWall;
         }
         case NW -> TileDepthPreset.NWWall;
         case W -> {
            if (sprite.getProperties().has(IsoFlagType.DoorWallW) && !sprite.getProperties().has(IsoFlagType.doorW)) {
               yield TileDepthPreset.WDoorFrame;
            }
            yield TileDepthPreset.WWall;
         }
         case SE -> TileDepthPreset.SEWall;
         default -> TileDepthPreset.Floor;
      });
      if (sprite.depthTexture != null) {
         this.depthTexture = sprite.depthTexture.getTexture();
      }

      this.maskTexture = TileSeamManager.instance.getTexture(IsoSprite.seamFix2);
      this.sprite = sprite;
      this.seamType = TileSeamModifier.Type.Wall;
      this.vertices = null;
   }

   private void applyShading_Floor(TextureDraw ddraw) {
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.floor.lighting.getValue()) {
         ddraw.col0 = Color.blendBGR(ddraw.col0, this.colFloor[0]);
         ddraw.col1 = Color.blendBGR(ddraw.col1, this.colFloor[1]);
         ddraw.col2 = Color.blendBGR(ddraw.col2, this.colFloor[2]);
         ddraw.col3 = Color.blendBGR(ddraw.col3, this.colFloor[3]);
      }

      if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         ddraw.col0 = -1;
         ddraw.col1 = -1;
         ddraw.col2 = -1;
         ddraw.col3 = -1;
      }

      if (this.isShore && DebugOptions.instance.terrain.renderTiles.isoGridSquare.shoreFade.getValue()) {
         ddraw.col0 = Color.setAlphaChannelToABGR(ddraw.col0, 1.0F - this.waterDepth[0]);
         ddraw.col1 = Color.setAlphaChannelToABGR(ddraw.col1, 1.0F - this.waterDepth[1]);
         ddraw.col2 = Color.setAlphaChannelToABGR(ddraw.col2, 1.0F - this.waterDepth[2]);
         ddraw.col3 = Color.setAlphaChannelToABGR(ddraw.col3, 1.0F - this.waterDepth[3]);
      }

      if (this.colTint != 0) {
         ddraw.col0 = Color.tintABGR(ddraw.col0, this.colTint);
         ddraw.col1 = Color.tintABGR(ddraw.col1, this.colTint);
         ddraw.col2 = Color.tintABGR(ddraw.col2, this.colTint);
         ddraw.col3 = Color.tintABGR(ddraw.col3, this.colTint);
      }
   }

   private void applyShading_Wall(TextureDraw texd) {
      if (DebugOptions.instance.terrain.renderTiles.isoGridSquare.walls.lighting.getValue()) {
         texd.col0 = Color.blendBGR(texd.col0, this.col[0]);
         texd.col1 = Color.blendBGR(texd.col1, this.col[1]);
         texd.col2 = Color.blendBGR(texd.col2, this.col[2]);
         texd.col3 = Color.blendBGR(texd.col3, this.col[3]);
      }

      if (DebugOptions.instance.fboRenderChunk.nolighting.getValue()) {
         texd.col0 = -1;
         texd.col1 = -1;
         texd.col2 = -1;
         texd.col3 = -1;
      }

      if (this.colTint != 0) {
         texd.col0 = Color.tintABGR(texd.col0, this.colTint);
         texd.col1 = Color.tintABGR(texd.col1, this.colTint);
         texd.col2 = Color.tintABGR(texd.col2, this.colTint);
         texd.col3 = Color.tintABGR(texd.col3, this.colTint);
      }
   }

   enum Type {
      Floor,
      Wall;
   }

   /** pzopt: B538, the debug options from the copy taken once a frame. */
   private void pzoptBr538_applyShading_Floor(TextureDraw ddraw) {
      if (pzopt.BrOpts.floorLighting) {
         ddraw.col0 = Color.blendBGR(ddraw.col0, this.colFloor[0]);
         ddraw.col1 = Color.blendBGR(ddraw.col1, this.colFloor[1]);
         ddraw.col2 = Color.blendBGR(ddraw.col2, this.colFloor[2]);
         ddraw.col3 = Color.blendBGR(ddraw.col3, this.colFloor[3]);
      }

      if (pzopt.BrOpts.noLighting) {
         ddraw.col0 = -1;
         ddraw.col1 = -1;
         ddraw.col2 = -1;
         ddraw.col3 = -1;
      }

      if (this.isShore && pzopt.BrOpts.shoreFade) {
         ddraw.col0 = Color.setAlphaChannelToABGR(ddraw.col0, 1.0F - this.waterDepth[0]);
         ddraw.col1 = Color.setAlphaChannelToABGR(ddraw.col1, 1.0F - this.waterDepth[1]);
         ddraw.col2 = Color.setAlphaChannelToABGR(ddraw.col2, 1.0F - this.waterDepth[2]);
         ddraw.col3 = Color.setAlphaChannelToABGR(ddraw.col3, 1.0F - this.waterDepth[3]);
      }

      if (this.colTint != 0) {
         ddraw.col0 = Color.tintABGR(ddraw.col0, this.colTint);
         ddraw.col1 = Color.tintABGR(ddraw.col1, this.colTint);
         ddraw.col2 = Color.tintABGR(ddraw.col2, this.colTint);
         ddraw.col3 = Color.tintABGR(ddraw.col3, this.colTint);
      }
   }

   /** pzopt: B538 */
   private void pzoptBr538_applyShading_Wall(TextureDraw texd) {
      if (pzopt.BrOpts.wallsLighting) {
         texd.col0 = Color.blendBGR(texd.col0, this.col[0]);
         texd.col1 = Color.blendBGR(texd.col1, this.col[1]);
         texd.col2 = Color.blendBGR(texd.col2, this.col[2]);
         texd.col3 = Color.blendBGR(texd.col3, this.col[3]);
      }

      if (pzopt.BrOpts.noLighting) {
         texd.col0 = -1;
         texd.col1 = -1;
         texd.col2 = -1;
         texd.col3 = -1;
      }

      if (this.colTint != 0) {
         texd.col0 = Color.tintABGR(texd.col0, this.colTint);
         texd.col1 = Color.tintABGR(texd.col1, this.colTint);
         texd.col2 = Color.tintABGR(texd.col2, this.colTint);
         texd.col3 = Color.tintABGR(texd.col3, this.colTint);
      }
   }

   /** pzopt: B538, a seam without its own corners is a rectangle: half of the sixteen offsets and of the 24 coordinates. */
   public void pzoptBr538_accept(TextureDraw textureDraw) {
      if (this.vertices != null) {
         this.pzoptStock_accept(textureDraw);
         return;
      }
      Texture tex0 = textureDraw.tex;
      Texture tex1 = this.depthTexture;
      Texture tex2 = this.maskTexture;
      float left = textureDraw.x0 - tex0.getOffsetX();
      float top = textureDraw.y0 - tex0.getOffsetY();
      float x0 = PZMath.max(tex0.offsetX, tex1.offsetX, tex2.offsetX);
      float x1 = PZMath.min(tex0.offsetX + tex0.getWidth(), tex1.offsetX + tex1.getWidth(), tex2.offsetX + tex2.getWidth());
      float y0 = PZMath.max(tex0.offsetY, tex1.offsetY, tex2.offsetY);
      float y2 = PZMath.min(tex0.offsetY + tex0.getHeight(), tex1.offsetY + tex1.getHeight(), tex2.offsetY + tex2.getHeight());
      textureDraw.x0 = textureDraw.x3 = left + x0;
      textureDraw.x1 = textureDraw.x2 = left + x1;
      textureDraw.y0 = textureDraw.y1 = top + y0;
      textureDraw.y2 = textureDraw.y3 = top + y2;
      textureDraw.u0 = textureDraw.u3 = pzoptBr538Uv(tex0.getXStart(), tex0.getWidthHW(), x0, tex0.offsetX);
      textureDraw.u1 = textureDraw.u2 = pzoptBr538Uv(tex0.getXStart(), tex0.getWidthHW(), x1, tex0.offsetX);
      textureDraw.v0 = textureDraw.v1 = pzoptBr538Uv(tex0.getYStart(), tex0.getHeightHW(), y0, tex0.offsetY);
      textureDraw.v2 = textureDraw.v3 = pzoptBr538Uv(tex0.getYStart(), tex0.getHeightHW(), y2, tex0.offsetY);
      textureDraw.tex1 = tex1;
      textureDraw.tex1U0 = textureDraw.tex1U3 = pzoptBr538Uv(tex1.getXStart(), tex1.getWidthHW(), x0, tex1.offsetX);
      textureDraw.tex1U1 = textureDraw.tex1U2 = pzoptBr538Uv(tex1.getXStart(), tex1.getWidthHW(), x1, tex1.offsetX);
      textureDraw.tex1V0 = textureDraw.tex1V1 = pzoptBr538Uv(tex1.getYStart(), tex1.getHeightHW(), y0, tex1.offsetY);
      textureDraw.tex1V2 = textureDraw.tex1V3 = pzoptBr538Uv(tex1.getYStart(), tex1.getHeightHW(), y2, tex1.offsetY);
      textureDraw.tex2 = tex2;
      textureDraw.tex2U0 = textureDraw.tex2U3 = pzoptBr538Uv(tex2.getXStart(), tex2.getWidthHW(), x0, tex2.offsetX);
      textureDraw.tex2U1 = textureDraw.tex2U2 = pzoptBr538Uv(tex2.getXStart(), tex2.getWidthHW(), x1, tex2.offsetX);
      textureDraw.tex2V0 = textureDraw.tex2V1 = pzoptBr538Uv(tex2.getYStart(), tex2.getHeightHW(), y0, tex2.offsetY);
      textureDraw.tex2V2 = textureDraw.tex2V3 = pzoptBr538Uv(tex2.getYStart(), tex2.getHeightHW(), y2, tex2.offsetY);
      TileSeamModifier.Type type = this.seamType;
      if (type == TileSeamModifier.Type.Floor) {
         this.applyShading_Floor(textureDraw);
      } else if (type == TileSeamModifier.Type.Wall) {
         this.applyShading_Wall(textureDraw);
      }
   }

   private static float pzoptBr538Uv(float start, int size, float at, float offset) { // pzopt: the game's own order of operations
      return (start * size + (at - offset)) / size;
   }

   private void pzoptStock_accept(TextureDraw textureDraw) {
      throw new IllegalStateException();
   }

   /** pzopt: B538, check mode. */
   public void pzoptBr538c_accept(TextureDraw textureDraw) {
      pzopt.BrOpts.check(538);
      TextureDraw ours = pzopt.BrHooks.scratch(textureDraw);
      this.pzoptStock_accept(textureDraw);
      this.pzoptBr538_accept(ours);
      pzopt.BrHooks.same(538, textureDraw, ours);
   }

}
