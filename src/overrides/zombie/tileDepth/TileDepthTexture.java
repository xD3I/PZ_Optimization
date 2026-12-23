package zombie.tileDepth;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import zombie.UsedFromLua;
import zombie.core.math.PZMath;
import zombie.core.opengl.RenderThread;
import zombie.core.textures.Texture;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteManager;
import zombie.tileDepth.TileGeometryFile.Geometry;
import zombie.tileDepth.TileGeometryFile.Plane;
import zombie.tileDepth.TileGeometryFile.Polygon;
import zombie.vehicles.UI3DScene.GridPlane;

@UsedFromLua
public final class TileDepthTexture {
   private final TilesetDepthTexture tileset;
   private final int index;
   private final int width;
   private final int height;
   private float[] pixels;
   public volatile float pzoptStand; // pzopt: how far before the tile's edge the map puts a wall's face (pzopt.Liquid)
   private final String name;
   private Texture texture;
   private boolean empty = true;
   private static final float[] s_clampedPixels = new float[8192];
   private static boolean clampedPixelsInit;
   static Polygon floorPolygon;

   public TileDepthTexture(TilesetDepthTexture tileset, int tileIndex) {
      this.tileset = tileset;
      this.index = tileIndex;
      this.width = tileset.getTileWidth();
      this.height = tileset.getTileHeight();
      this.name = this.tileset.getName() + "_" + tileIndex;
   }

   public TilesetDepthTexture getTileset() {
      return this.tileset;
   }

   public int getIndex() {
      return this.index;
   }

   public int getColumn() {
      return this.getIndex() % this.tileset.getColumns();
   }

   public int getRow() {
      return this.getIndex() / this.tileset.getColumns();
   }

   public String getName() {
      return this.name;
   }

   public int getWidth() {
      return this.width;
   }

   public int getHeight() {
      return this.height;
   }

   public boolean isEmpty() {
      return this.empty;
   }

   public float[] getPixels() {
      return this.pixels;
   }

   public void setPixel(int x, int y, float pixel) {
      this.allocPixelsIfNeeded();
      this.pixels[this.index(x, y)] = pixel;
   }

   /** pzopt: tileDepthFix, a texture filled in memory (pzopt.TileDepthFix) counts as drawn before the render thread's upload clears the flag */
   public void pzoptFilled() { // pzopt: tileDepthFix
      this.empty = false; // pzopt: tileDepthFix
   } // pzopt: tileDepthFix

   public float getPixel(int x, int y) {
      return this.pixels == null ? -1.0F : this.pixels[this.index(x, y)];
   }

   public void setMinPixel(int x, int y, float pixel) {
      int index1 = this.index(x, y);
      this.allocPixelsIfNeeded();
      this.pixels[index1] = PZMath.min(this.pixels[index1], pixel);
   }

   public void setPixels(int x, int y, int w, int h, float pixel) {
      if (w > 0 && h > 0) {
         int x1 = x;
         int y1 = y;
         int x2 = x + w - 1;
         int y2 = y + h - 1;
         x1 = PZMath.clamp(x1, 0, this.getWidth() - 1);
         y1 = PZMath.clamp(y1, 0, this.getHeight() - 1);
         x2 = PZMath.clamp(x2, 0, this.getWidth() - 1);
         y2 = PZMath.clamp(y2, 0, this.getHeight() - 1);

         for (int var11 = y1; var11 <= y2; var11++) {
            for (int var10 = x1; var10 <= x2; var10++) {
               this.setPixel(var10, var11, pixel);
            }
         }
      }
   }

   public void replacePixels(int x, int y, int w, int h, float oldPixel, float newPixel) {
      if (w > 0 && h > 0) {
         int x1 = x;
         int y1 = y;
         int x2 = x + w - 1;
         int y2 = y + h - 1;
         x1 = PZMath.clamp(x1, 0, this.getWidth() - 1);
         y1 = PZMath.clamp(y1, 0, this.getHeight() - 1);
         x2 = PZMath.clamp(x2, 0, this.getWidth() - 1);
         y2 = PZMath.clamp(y2, 0, this.getHeight() - 1);

         for (int var12 = y1; var12 <= y2; var12++) {
            for (int var11 = x1; var11 <= x2; var11++) {
               if (this.getPixel(var11, var12) == oldPixel) {
                  this.setPixel(var11, var12, newPixel);
               }
            }
         }
      }
   }

   public int index(int x, int y) {
      return x + y * this.width;
   }

   void allocPixelsIfNeeded() {
      if (this.pixels == null) {
         this.pixels = new float[this.width * this.height];
         Arrays.fill(this.pixels, -1.0F);
      }
   }

   void load(float[] pixels, ByteBuffer bb, int stride, int left, int top) {
      int bytesPerPixel = 4;
      this.empty = true;

      if (pzopt.Config.DEPTH_MAP_FAST && pzopt.Overrides.enabled()) { // pzopt: depthMapFast, a bulk read per row, same values
         this.empty = pzopt.PngFilters.depthTile(pixels, bb, stride, left, top, this.width, this.height);
      } else
      for (int y = 0; y < this.height; y++) {
         int bbRowStart = (top + y) * stride;

         for (int x = 0; x < this.width; x++) {
            int bbPixelStart = bbRowStart + (left + x) * 4;
            int a = bb.get(bbPixelStart + 3) & 255;
            int b = bb.get(bbPixelStart + 2) & 255;
            pixels[x + y * this.width] = a == 0 ? -1.0F : b / 255.0F;
            if (this.empty && a != 0) {
               this.empty = false;
            }
         }
      }

      if (this.empty) {
         this.pixels = null;
      } else {
         this.allocPixelsIfNeeded();
         System.arraycopy(pixels, 0, this.pixels, 0, this.pixels.length);
         this.pzoptStand = pzopt.TileDepthFix.stand(this.pixels, this.getWidth(), this.getHeight()); // pzopt: read here, the pixels go with the upload
         if (TileDepthTextureManager.getInstance().isLoadingFinished()) {
            IsoSprite sprite = (IsoSprite)IsoSpriteManager.instance.namedMap.get(this.getName());
            if (sprite != null) {
               sprite.depthTexture = this;
            }
         }

         this.updateGPUTexture();
      }
   }

   ByteBuffer setPixelBuffer(ByteBuffer bb, int left, int top, int stride) {
      for (int y = 0; y < this.height; y++) {
         for (int x = 0; x < this.width; x++) {
            float pixel = this.getPixel(x, y);
            int value;
            if (pixel >= 0.0F) {
               pixel = PZMath.min(pixel, 1.0F);
               int rgb = (int)(pixel * 255.0F) & 0xFF;
               int a = 255;
               value = 0xFF000000 | rgb << 16 | rgb << 8 | rgb;
            } else {
               value = 0;
            }

            bb.putInt((left + x) * 4 + (top + y) * stride, value);
         }
      }

      return bb;
   }

   private float clampPixelToUpperFloor(int x, int y, float pixel) {
      initClampedPixels();
      return PZMath.max(pixel, s_clampedPixels[x + y * 128]);
   }

   private static void initClampedPixels() {
      if (!clampedPixelsInit) {
         clampedPixelsInit = true;
         float top = 2.44949F;
         float pushTopDown = 0.011764706F;
         Vector3f planePoint = new Vector3f(0.0F, 2.44949F, 0.0F);

         for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 128; x++) {
               float pixel = TileGeometryUtils.getNormalizedDepthOnPlaneAt(x + 0.5F, y + 0.5F, GridPlane.XZ, planePoint);
               if (pixel >= 0.0F) {
                  pixel += 0.011764706F;
               }

               s_clampedPixels[x + y * 128] = pixel;
            }
         }
      }
   }

   public void save() throws Exception {
      this.getTileset().save();
   }

   public boolean fileExists() {
      return this.getTileset().fileExists();
   }

   public Texture getTexture() {
      if (this.empty && this.texture == null) {
         return TileDepthTextureManager.getInstance().getEmptyDepthTexture(this.width, this.height);
      }

      if (this.texture == null) {
         this.texture = new Texture(this.width, this.height, "DEPTH_" + this.getName(), 0);
         this.updateGPUTexture();
      }

      return this.texture;
   }

   public void updateGPUTexture() {
      if (this.texture == null) {
         this.texture = new Texture(this.width, this.height, "DEPTH_" + this.getName(), 0);
      }

      RenderThread.queueInvokeOnRenderContext(() -> {
         GL11.glBindTexture(3553, Texture.lastTextureID = this.texture.getID());
         GL11.glTexParameteri(3553, 10241, 9728);
         GL11.glTexParameteri(3553, 10240, 9728);
         int bpp = 1;
         ByteBuffer pixels = MemoryUtil.memAlloc(this.getWidth() * this.getHeight() * 1);
         pixels.position(this.getWidth() * this.getHeight() * 1);
         boolean bClamp = true;
         if (this.tileset.getName().startsWith("roofs_")) {
            bClamp = false;
         }
         boolean pzoptCeiling = bClamp && pzopt.TileDepthFix.ceilingClamp(); // pzopt: tileDepthCeiling, the top rows under the ceiling (pixel light read the level above there)

         this.empty = true;

         for (int y = 0; y < this.getHeight(); y++) {
            for (int x = 0; x < this.getWidth(); x++) {
               float pixel = this.getPixel(x, y);
               if (pixel >= 0.0F && y < 64 && bClamp) {
                  pixel = this.clampPixelToUpperFloor(x, y, pixel);
               }

               if (pixel >= 0.0F && pzoptCeiling) { // pzopt: tileDepthCeiling
                  pixel = PZMath.max(pixel, pzopt.TileDepthFix.underCeiling(x, y, this.getWidth(), this.getHeight())); // pzopt: tileDepthCeiling
               } // pzopt: tileDepthCeiling

               if (pixel < 0.0F) {
                  pixels.put(x * 1 + y * this.getWidth() * 1, (byte)0);
               } else {
                  pixel = PZMath.min(pixel, 1.0F);
                  int rgb = (int)Math.floor(pixel * 255.0F) & 0xFF;
                  if (rgb == 0) {
                     rgb = 1;
                  }

                  byte b = (byte)rgb;
                  pixels.put(x * 1 + y * this.getWidth() * 1, b);
               }

               if (pixel >= 0.0F && this.empty) {
                  this.empty = false;
               }
            }
         }

         if (this.empty) {
            boolean var9 = true;
         }

         pixels.flip();
         GL11.glTexImage2D(3553, 0, 6403, this.getWidth(), this.getHeight(), 0, 6403, 5121, pixels);
         MemoryUtil.memFree(pixels);
         if (this.tileset != null && !this.tileset.isKeepPixels()) {
            this.pixels = null;
         }
      });
   }

   void recalculateDepth() {
      ArrayList<Geometry> geometries = TileGeometryManager.getInstance().getGeometry("game", this.getTileset().getName(), this.getColumn(), this.getRow());
      if (geometries != null && !geometries.isEmpty()) {
         float[] pixels = new float[32768];
         Arrays.fill(pixels, 1000.0F);

         for (int i = 0; i < geometries.size(); i++) {
            Geometry geometry = geometries.get(i);
            if (geometry.isPolygon()) {
               ((Polygon)geometry).rasterize((tileX, tileY) -> {
                  if (tileX >= 0 && tileX < 128 && tileY >= 0 && tileY < 256) {
                     float newPixelx = geometry.getNormalizedDepthAt(tileX, tileY);
                     if (newPixelx >= 0.0F) {
                        pixels[this.index(tileX, tileY)] = PZMath.min(pixels[this.index(tileX, tileY)], newPixelx);
                     }
                  }
               });
            } else {
               for (int y = 0; y < this.getHeight(); y++) {
                  for (int x = 0; x < this.getWidth(); x++) {
                     float pixel = this.getPixel(x, y);
                     if (!(pixel < 0.0F)) {
                        float newPixel = geometry.getNormalizedDepthAt(x + 0.5F, y + 0.5F);
                        if (newPixel >= 0.0F) {
                           pixels[this.index(x, y)] = PZMath.min(pixels[this.index(x, y)], newPixel);
                        }
                     }
                  }
               }
            }
         }

         for (int y = 0; y < this.getHeight(); y++) {
            for (int x = 0; x < this.getWidth(); x++) {
               float pixel = pixels[this.index(x, y)];
               if (pixel != 1000.0F) {
                  this.setPixel(x, y, pixel);
               }
            }
         }

         this.updateGPUTexture();
      }
   }

   Geometry getOrCreateFloorPolygon() {
      if (floorPolygon == null) {
         floorPolygon = new Polygon();
         floorPolygon.plane = Plane.XZ;
         floorPolygon.rotate.set(270.0F, 0.0F, 0.0F);
         floorPolygon.points.add(-1.0F);
         floorPolygon.points.add(-1.0F);
         floorPolygon.points.add(1.0F);
         floorPolygon.points.add(-1.0F);
         floorPolygon.points.add(1.0F);
         floorPolygon.points.add(1.0F);
         floorPolygon.points.add(-1.0F);
         floorPolygon.points.add(1.0F);
         floorPolygon.translate.set(0.0F, 0.0125F, 0.0F);
         floorPolygon.triangulate2();
      }

      return floorPolygon;
   }

   void recalculateShadowDepth() {
      ArrayList<Geometry> geometries = TileGeometryManager.getInstance().getGeometry("game", this.getTileset().getName(), this.getColumn(), this.getRow());
      if (geometries != null && !geometries.isEmpty()) {
         float[] pixels = new float[32768];
         Arrays.fill(pixels, 1000.0F);

         for (int y = 0; y < this.getHeight(); y++) {
            for (int x = 0; x < this.getWidth(); x++) {
               float pixel = this.getPixel(x, y);
               if (pixel < 0.0F) {
                  pixels[this.index(x, y)] = 1111.0F;
               }
            }
         }

         Geometry floorPolygon = this.getOrCreateFloorPolygon();

         for (int i = 0; i < geometries.size(); i++) {
            Geometry geometry = geometries.get(i);
            if (geometry.isPolygon()) {
               ((Polygon)geometry).rasterize((tileX, tileY) -> {
                  if (tileX >= 0 && tileX < 128 && tileY >= 0 && tileY < 256) {
                     if (pixels[this.index(tileX, tileY)] != 1111.0F) {
                        float newPixelx = geometry.getNormalizedDepthAt(tileX + 0.5F, tileY + 0.5F);
                        if (newPixelx >= 0.0F) {
                           pixels[this.index(tileX, tileY)] = 1111.0F;
                        } else {
                           pixels[this.index(tileX, tileY)] = 2222.0F;
                        }
                     }
                  }
               });
            } else {
               for (int y = 0; y < this.getHeight(); y++) {
                  for (int x = 0; x < this.getWidth(); x++) {
                     if (pixels[this.index(x, y)] != 1111.0F) {
                        float newPixel = geometry.getNormalizedDepthAt(x + 0.5F, y + 0.5F);
                        if (newPixel >= 0.0F) {
                           pixels[this.index(x, y)] = 1111.0F;
                        } else {
                           pixels[this.index(x, y)] = 2222.0F;
                        }
                     }
                  }
               }
            }
         }

         TileDepthTexture.floorPolygon.rasterize((tileX, tileY) -> {
            if (tileX >= 0 && tileX < 128 && tileY >= 0 && tileY < 256) {
               float pixelx = pixels[this.index(tileX, tileY)];
               if (pixelx == 2222.0F) {
                  float newPixelx = TileDepthTexture.floorPolygon.getNormalizedDepthAt(tileX + 0.5F, tileY + 0.5F); // pzopt: decompiler fix, the jar reads the static field (Vineflower shadowed it with the local)
                  if (newPixelx >= 0.0F) {
                     pixels[this.index(tileX, tileY)] = newPixelx;
                  } else {
                     pixels[this.index(tileX, tileY)] = 1000.0F;
                  }
               }
            }
         });

         for (int y = 0; y < this.getHeight(); y++) {
            for (int x = 0; x < this.getWidth(); x++) {
               float pixel = pixels[this.index(x, y)];
               if (pixel < 1000.0F) {
                  this.setPixel(x, y, pixel);
               }
            }
         }

         this.updateGPUTexture();
      }
   }

   public void reload() throws Exception {
      this.getTileset().reload();
   }

   public void Reset() {
   }

   /** pzopt: B132 (conditions pass), the texture's bytes by rows: the clamps hold for whole rows, so they are asked a row at a time. Returns whether no texel has a depth. */
   private boolean pzoptBr132Fill(ByteBuffer out) { // pzopt: b5 writes through the ByteBuffer (b4: MemoryUtil.memPutByte at an address)
      float[] px = this.pixels; // pzopt
      int w = this.getWidth(), h = this.getHeight(); // pzopt
      if (px == null) { // pzopt
         for (int i = 0, n = w * h; i < n; i++) { // pzopt
            out.put(i, (byte)0); // pzopt
         } // pzopt
         return true; // pzopt
      } // pzopt
      boolean clamp = !this.tileset.getName().startsWith("roofs_"); // pzopt
      float[] ceiling = clamp && pzopt.TileDepthFix.ceilingClamp() ? pzopt.TileDepthFix.brCeilingPlane(w, h) : null; // pzopt
      float[] floor = null; // pzopt
      if (clamp) { // pzopt
         initClampedPixels(); // pzopt
         floor = s_clampedPixels; // pzopt
      } // pzopt
      boolean empty = true; // pzopt
      for (int y = 0; y < h; y++) { // pzopt
         float[] f = y < 64 ? floor : null, c = ceiling != null && pzopt.TileDepthFix.brCeilingRow(y, h) ? ceiling : null; // pzopt
         empty &= f == null && c == null ? pzoptBr132Plain(px, y * w, w, out) : pzoptBr132Clamped(px, y * w, w, f, y * 128, c, out); // pzopt
      } // pzopt
      return empty; // pzopt
   } // pzopt

   private static boolean pzoptBr132Plain(float[] px, int from, int w, ByteBuffer out) { // pzopt
      boolean empty = true; // pzopt
      for (int i = from, n = from + w; i < n; i++) { // pzopt
         float p = px[i]; // pzopt
         byte b = 0; // pzopt
         if (!(p < 0.0F)) { // pzopt
            b = pzoptBr132Byte(p); // pzopt
            empty &= !(p >= 0.0F); // pzopt
         } // pzopt
         out.put(i, b); // pzopt
      } // pzopt
      return empty; // pzopt
   } // pzopt

   private static boolean pzoptBr132Clamped(float[] px, int from, int w, float[] floor, int floorFrom, float[] ceiling, ByteBuffer out) { // pzopt
      boolean empty = true; // pzopt
      for (int x = 0; x < w; x++) { // pzopt
         float p = px[from + x]; // pzopt
         byte b = 0; // pzopt
         if (!(p < 0.0F)) { // pzopt
            if (p >= 0.0F) { // pzopt
               if (floor != null) { // pzopt
                  p = PZMath.max(p, floor[floorFrom + x]); // pzopt
               } // pzopt
               if (ceiling != null) { // pzopt
                  p = PZMath.max(p, ceiling[from + x]); // pzopt
               } // pzopt
               empty = false; // pzopt
            } // pzopt
            b = pzoptBr132Byte(p); // pzopt
         } // pzopt
         out.put(from + x, b); // pzopt
      } // pzopt
      return empty; // pzopt
   } // pzopt

   private static byte pzoptBr132Byte(float p) { // pzopt: the game's rounding; a depth never becomes the 0 of no depth
      return (byte)Math.max((int)Math.floor(PZMath.min(p, 1.0F) * 255.0F) & 0xFF, 1); // pzopt
   } // pzopt

   private void pzoptBr132_updateGPUTexture() { // pzopt
      if (this.texture == null) { // pzopt
         this.texture = new Texture(this.width, this.height, "DEPTH_" + this.getName(), 0); // pzopt
      } // pzopt

      RenderThread.queueInvokeOnRenderContext(this::pzoptBr132Upload); // pzopt
   } // pzopt

   private void pzoptBr132Upload() { // pzopt
      GL11.glBindTexture(3553, Texture.lastTextureID = this.texture.getID()); // pzopt
      GL11.glTexParameteri(3553, 10241, 9728); // pzopt
      GL11.glTexParameteri(3553, 10240, 9728); // pzopt
      ByteBuffer bytes = MemoryUtil.memAlloc(this.getWidth() * this.getHeight()); // pzopt
      this.empty = this.pzoptBr132Fill(bytes); // pzopt
      GL11.glTexImage2D(3553, 0, 6403, this.getWidth(), this.getHeight(), 0, 6403, 5121, bytes); // pzopt
      MemoryUtil.memFree(bytes); // pzopt
      if (this.tileset != null && !this.tileset.isKeepPixels()) { // pzopt
         this.pixels = null; // pzopt
      } // pzopt
   } // pzopt

   private void pzoptBr132c_updateGPUTexture() { // pzopt: check, a byte at a time as the game does it, against the rows
      RenderThread.queueInvokeOnRenderContext(this::pzoptBr132Compare); // pzopt
      this.pzoptStock_updateGPUTexture(); // pzopt
   } // pzopt

   private void pzoptBr132Compare() { // pzopt
      int w = this.getWidth(), h = this.getHeight(), bad = 0; // pzopt
      ByteBuffer ours = MemoryUtil.memAlloc(w * h); // pzopt
      boolean empty = this.pzoptBr132Fill(ours), stockEmpty = true; // pzopt
      boolean clamp = !this.tileset.getName().startsWith("roofs_"), ceiling = clamp && pzopt.TileDepthFix.ceilingClamp(); // pzopt
      for (int y = 0; y < h; y++) { // pzopt
         for (int x = 0; x < w; x++) { // pzopt
            float p = this.getPixel(x, y); // pzopt
            if (p >= 0.0F && y < 64 && clamp) { // pzopt
               p = this.clampPixelToUpperFloor(x, y, p); // pzopt
            } // pzopt
            if (p >= 0.0F && ceiling) { // pzopt
               p = PZMath.max(p, pzopt.TileDepthFix.underCeiling(x, y, w, h)); // pzopt
            } // pzopt
            byte b = 0; // pzopt
            if (!(p < 0.0F)) { // pzopt
               int v = (int)Math.floor(PZMath.min(p, 1.0F) * 255.0F) & 0xFF; // pzopt
               b = (byte)(v == 0 ? 1 : v); // pzopt
            } // pzopt
            stockEmpty &= !(p >= 0.0F); // pzopt
            if (b != ours.get(x + y * w)) { // pzopt
               bad++; // pzopt
            } // pzopt
         } // pzopt
      } // pzopt
      MemoryUtil.memFree(ours); // pzopt
      pzopt.Br.check(132, stockEmpty ? -1 : 0, bad != 0 ? bad : empty ? -1 : 0); // pzopt
   } // pzopt

   private void pzoptStock_updateGPUTexture() { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
