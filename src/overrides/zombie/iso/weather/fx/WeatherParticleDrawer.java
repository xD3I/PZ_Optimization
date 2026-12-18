package zombie.iso.weather.fx;

import gnu.trove.list.array.TIntArrayList;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import zombie.core.DefaultShader;
import zombie.core.SceneShaderStore;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.VBORenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw.GenericDrawer;

public final class WeatherParticleDrawer extends GenericDrawer {
   private static final int PARTICLE_BYTES = 48;
   private ByteBuffer particleBuffer = ByteBuffer.allocate(6144);
   private final ArrayList<Texture> textures = new ArrayList<>();
   private final TIntArrayList[] particlesByTexture = new TIntArrayList[8];
   private final ArrayList<pzopt.RainTiles.Tile> pzoptTiles = new ArrayList<>(); // pzopt: tiled groups of this frame (Config rainTiles)
   private pzopt.RainTiles.Tile pzoptTile; // pzopt: the group being filled by ParticleRectangle.render
   private final pzopt.RainTiles.Gl pzoptGl = new pzopt.RainTiles.Gl(); // pzopt: render-thread buffers of this drawer

   static {
      pzopt.Overrides.onClassLoaded("zombie.iso.weather.fx.WeatherParticleDrawer");
   }

   public pzopt.RainTiles.Tile pzoptBeginTile() { // pzopt: particles added until pzoptEndTile are the template drawn once per origin
      this.pzoptTile = pzopt.RainTiles.begin(this.particlesByTexture);
      return this.pzoptTile;
   }

   public void pzoptEndTile() { // pzopt
      if (this.pzoptTile != null) {
         pzopt.RainTiles.end(this.pzoptTile, this.particlesByTexture);
         this.pzoptTiles.add(this.pzoptTile);
         this.pzoptTile = null;
      }
   }

   private boolean pzoptTiled(int textureIndex, int position) { // pzopt: is this particle part of a tiled group?
      for (int t = 0; t < this.pzoptTiles.size(); t++) {
         if (this.pzoptTiles.get(t).covers(textureIndex, position)) {
            return true;
         }
      }

      return false;
   }

   public WeatherParticleDrawer() {
      for (int i = 0; i < this.particlesByTexture.length; i++) {
         this.particlesByTexture[i] = new TIntArrayList();
      }
   }

   public void render() {
      boolean bDefaultShaderActive = DefaultShader.isActive;
      int shaderID = pzopt.GlState.currentProgram(); // pzopt: ShaderHelper's record instead of a driver round trip (weatherNoGlGet)
      int lastTextureID = Texture.lastTextureID;
      GL11.glPushAttrib(1048575);
      GL11.glPushClientAttrib(-1);
      GL11.glDisable(3008);
      VBORenderer vbor = VBORenderer.getInstance();
      this.pzoptGl.draw(this.pzoptTiles, this.particleBuffer, this.textures, this.particlesByTexture); // pzopt: tiled groups first

      for (int i = 0; i < this.particlesByTexture.length; i++) {
         TIntArrayList positions = this.particlesByTexture[i];
         if (!positions.isEmpty() && !this.pzoptAllTiled(i)) { // pzopt: a fully tiled list has nothing left for VBORenderer
            Texture texture = this.textures.get(i);
            vbor.startRun(VBORenderer.getInstance().formatPositionColorUv);
            vbor.setMode(7);
            vbor.setTextureID(texture.getTextureId());

            for (int j = 0; j < positions.size(); j++) {
               int position = positions.get(j);
               if (this.pzoptTiled(i, j)) { continue; } // pzopt: drawn by the tile path
               int p = 0;
               float x1 = this.particleBuffer.getFloat(position);
               int var10002 = ++p;
               p++;
               float y1 = this.particleBuffer.getFloat(position + var10002 * 4);
               float x2 = this.particleBuffer.getFloat(position + p++ * 4);
               float y2 = this.particleBuffer.getFloat(position + p++ * 4);
               float x3 = this.particleBuffer.getFloat(position + p++ * 4);
               float y3 = this.particleBuffer.getFloat(position + p++ * 4);
               float x4 = this.particleBuffer.getFloat(position + p++ * 4);
               float y4 = this.particleBuffer.getFloat(position + p++ * 4);
               float r = this.particleBuffer.getFloat(position + p++ * 4);
               float g = this.particleBuffer.getFloat(position + p++ * 4);
               float b = this.particleBuffer.getFloat(position + p++ * 4);
               float a = this.particleBuffer.getFloat(position + p++ * 4);
               float glZ = 0.0F;
               vbor.addQuad(
                  x1,
                  y1,
                  texture.getXStart(),
                  texture.getYStart(),
                  x2,
                  y2,
                  texture.getXEnd(),
                  texture.getYStart(),
                  x3,
                  y3,
                  texture.getXEnd(),
                  texture.getYEnd(),
                  x4,
                  y4,
                  texture.getXStart(),
                  texture.getYEnd(),
                  0.0F,
                  r,
                  g,
                  b,
                  a
               );
            }

            vbor.endRun();
         }
      }

      vbor.flush();
      GL11.glPopAttrib();
      GL11.glPopClientAttrib();
      GL20.glUseProgram(shaderID);
      if (shaderID == SceneShaderStore.defaultShaderId && lastTextureID != 0) {
         SceneShaderStore.defaultShader.setTextureActive(true);
      }

      DefaultShader.isActive = bDefaultShaderActive;
      ShaderHelper.forgetCurrentlyBound();
      Texture.lastTextureID = lastTextureID;
   }

   private boolean pzoptAllTiled(int textureIndex) { // pzopt
      int n = this.particlesByTexture[textureIndex].size();
      int covered = 0;
      for (int t = 0; t < this.pzoptTiles.size(); t++) {
         pzopt.RainTiles.Tile tile = this.pzoptTiles.get(t);
         covered += tile.rangeSize(textureIndex);
      }

      return covered >= n;
   }

   public void startFrame() {
      this.particleBuffer.clear();
      this.pzoptTiles.clear(); // pzopt
      this.pzoptTile = null; // pzopt

      for (int i = 0; i < this.particlesByTexture.length; i++) {
         this.particlesByTexture[i].resetQuick();
      }

      this.textures.clear();
   }

   public void endFrame() {
      if (this.particleBuffer.position() != 0) {
         this.particleBuffer.flip();
         SpriteRenderer.instance.drawGeneric(this);
      }
   }

   public void addParticle(Texture texture, float x, float y, float width, float height, float r, float g, float b, float a) {
      this.addParticle(texture, x, y, x + width, y, x + width, y + height, x, y + height, r, g, b, a);
   }

   public void addParticle(Texture texture, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) {
      if (this.particleBuffer.capacity() < this.particleBuffer.position() + 48) {
         ByteBuffer bb = ByteBuffer.allocate(this.particleBuffer.capacity() + 6144);
         this.particleBuffer.flip();
         bb.put(this.particleBuffer);
         this.particleBuffer = bb;
      }

      int index = this.textures.indexOf(texture);
      if (index == -1) {
         index = this.textures.size();
         this.textures.add(texture);
      }

      this.particlesByTexture[index].add(this.particleBuffer.position());
      this.particleBuffer.putFloat(x1);
      this.particleBuffer.putFloat(y1);
      this.particleBuffer.putFloat(x2);
      this.particleBuffer.putFloat(y2);
      this.particleBuffer.putFloat(x3);
      this.particleBuffer.putFloat(y3);
      this.particleBuffer.putFloat(x4);
      this.particleBuffer.putFloat(y4);
      this.particleBuffer.putFloat(r);
      this.particleBuffer.putFloat(g);
      this.particleBuffer.putFloat(b);
      this.particleBuffer.putFloat(a);
   }

   public void Reset() {
      this.particleBuffer = null;
      this.textures.clear();
      Arrays.fill(this.particlesByTexture, null);
   }

   private Texture pzoptBr308Last; // pzopt: B308
   private int pzoptBr308Index; // pzopt: B308

   /** pzopt: B308, the texture of the last particle first, the place in the buffer asked once, the buffer doubled when full. */
   public void pzoptBr308_addParticle(Texture texture, float x1, float y1, float x2, float y2, float x3, float y3, float x4, float y4, float r, float g, float b, float a) { // pzopt
      ByteBuffer bb = this.particleBuffer; // pzopt
      int at = bb.position(); // pzopt
      if (bb.capacity() < at + 48) { // pzopt
         bb = this.pzoptBr308Grow(bb); // pzopt
      } // pzopt
      int index = this.pzoptBr308Index; // pzopt
      if (texture != this.pzoptBr308Last || index >= this.textures.size() || this.textures.get(index) != texture) { // pzopt
         index = this.pzoptBr308Find(texture); // pzopt
      } // pzopt
      this.particlesByTexture[index].add(at); // pzopt
      bb.putFloat(at, x1).putFloat(at + 4, y1).putFloat(at + 8, x2).putFloat(at + 12, y2).putFloat(at + 16, x3).putFloat(at + 20, y3); // pzopt
      bb.putFloat(at + 24, x4).putFloat(at + 28, y4).putFloat(at + 32, r).putFloat(at + 36, g).putFloat(at + 40, b).putFloat(at + 44, a); // pzopt
      bb.position(at + 48); // pzopt
   } // pzopt

   private ByteBuffer pzoptBr308Grow(ByteBuffer old) { // pzopt: B308
      ByteBuffer bb = ByteBuffer.allocate(Math.max(old.capacity() * 2, old.position() + 6144)); // pzopt
      old.flip(); // pzopt
      bb.put(old); // pzopt
      this.particleBuffer = bb; // pzopt
      return bb; // pzopt
   } // pzopt

   private int pzoptBr308Find(Texture texture) { // pzopt: B308
      int index = this.textures.indexOf(texture); // pzopt
      if (index == -1) { // pzopt
         index = this.textures.size(); // pzopt
         this.textures.add(texture); // pzopt
      } // pzopt
      this.pzoptBr308Last = texture; // pzopt
      return this.pzoptBr308Index = index; // pzopt
   } // pzopt

}
