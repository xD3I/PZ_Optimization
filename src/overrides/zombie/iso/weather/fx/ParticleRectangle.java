package zombie.iso.weather.fx;

import java.util.Arrays;
import zombie.core.SpriteRenderer;
import zombie.debug.LineDrawer;
import zombie.iso.IsoCamera;

public class ParticleRectangle {
   static {
      pzopt.Overrides.onClassLoaded("zombie.iso.weather.fx.ParticleRectangle");
   }

   protected static final boolean DEBUG_BOUNDS = false;
   protected int id;
   private final int width;
   private final int height;
   private WeatherParticle[] particles;
   private int particlesToRender;
   private int particlesReqUpdCnt;

   public ParticleRectangle(int id, int w, int h) {
      this.id = id;
      this.width = w;
      this.height = h;
   }

   public int getWidth() {
      return this.width;
   }

   public int getHeight() {
      return this.height;
   }

   public void SetParticles(WeatherParticle[] parts) {
      for (int i = 0; i < parts.length; i++) {
         parts[i].setParent(this);
      }

      this.particles = parts;
      this.particlesToRender = parts.length;
   }

   public void SetParticlesStrength(float str) {
      this.particlesToRender = (int)(this.particles.length * str);
   }

   public boolean requiresUpdate() {
      return this.particlesToRender > 0 || this.particlesReqUpdCnt > 0;
   }

   public void update(float delta) {
      this.particlesReqUpdCnt = 0;

      for (int i = 0; i < this.particles.length; i++) {
         WeatherParticle p = this.particles[i];
         if (i < this.particlesToRender) {
            p.alphaFadeMod.setTarget(1.0F);
         } else if (i >= this.particlesToRender) {
            p.alphaFadeMod.setTarget(0.0F);
         }

         p.update(delta);
         if (p.renderAlpha > 0.0F) {
            this.particlesReqUpdCnt++;
         }
      }
   }

   public void render() {
      if (this.particles.length > 0 && this.particles[0] instanceof RainParticle && pzopt.Liquid.replacesRain()) { return; } // pzopt: liquidRain, rain that falls in the world
      int player = IsoCamera.frameState.playerIndex;
      int screenW = IsoCamera.frameState.offscreenWidth;
      int screenH = IsoCamera.frameState.offscreenHeight;
      int cellsW = (int)Math.ceil(screenW / this.width) + 2;
      int cellsH = (int)Math.ceil(screenH / this.height) + 2;
      int gridOffsetX;
      if (IsoCamera.frameState.offX >= 0.0F) {
         gridOffsetX = (int)IsoCamera.frameState.offX % this.width;
      } else {
         gridOffsetX = this.width - (int)Math.abs(IsoCamera.frameState.offX) % this.width;
      }

      int gridOffsetY;
      if (IsoCamera.frameState.offY >= 0.0F) {
         gridOffsetY = (int)IsoCamera.frameState.offY % this.height;
      } else {
         gridOffsetY = this.height - (int)Math.abs(IsoCamera.frameState.offY) % this.height;
      }

      int baseX = -gridOffsetX;
      int baseY = -gridOffsetY;
      if (this.id == IsoWeatherFX.cloudId && this.particles.length <= 64 && !IsoWeatherFX.debugBounds && pzopt.CloudLayer.on()) { // pzopt: cloudFlatten, the clouds as one layer
         pzopt.CloudLayer.Frame f = pzopt.CloudLayer.begin(baseX, baseY, this.width, this.height); // pzopt
         for (int i = 0; i < this.particles.length; i++) { // pzopt
            WeatherParticle p = this.particles[i]; // pzopt
            if (p.renderAlpha > 0.0F) f.add(p.texture, p.bounds.getX(), p.bounds.getY(), p.oWidth, p.oHeight, p.color.r, p.color.g, p.color.b, p.renderAlpha); // pzopt
         } // pzopt
         pzopt.CloudLayer.queue(f); // pzopt
         return; // pzopt
      } // pzopt
      SpriteRenderer.instance.StartShader(0, player);
      if (pzopt.RainTiles.enabled() && !IsoWeatherFX.debugBounds) { // pzopt: template once, one origin per cell
         WeatherParticleDrawer drawer = IsoWeatherFX.instance.getDrawer(this.id);
         pzopt.RainTiles.Tile tile = drawer.pzoptBeginTile();

         for (int i = 0; i < this.particles.length; i++) {
            WeatherParticle p = this.particles[i];
            if (!(p.renderAlpha <= 0.0F)) {
               p.render(0.0F, 0.0F);
            }
         }

         for (int cy = -1; cy < cellsH; cy++) {
            for (int cx = -1; cx < cellsW; cx++) {
               tile.addOrigin((float)(baseX + cx * this.width), (float)(baseY + cy * this.height));
            }
         }

         drawer.pzoptEndTile();
         return;
      }

      for (int cy = -1; cy < cellsH; cy++) {
         for (int cx = -1; cx < cellsW; cx++) {
            int x = baseX + cx * this.width;
            int y = baseY + cy * this.height;
            if (IsoWeatherFX.debugBounds) {
               LineDrawer.drawRect(x, y, this.width, this.height, 0.0F, 1.0F, 0.0F, 1.0F, 1);
            }

            for (int i = 0; i < this.particles.length; i++) {
               WeatherParticle p = this.particles[i];
               if (!(p.renderAlpha <= 0.0F) && p.isOnScreen(x, y)) {
                  p.render(x, y);
                  if (IsoWeatherFX.debugBounds) {
                     LineDrawer.drawRect(x + p.bounds.getX(), y + p.bounds.getY(), p.bounds.getWidth(), p.bounds.getHeight(), 0.0F, 0.0F, 1.0F, 0.5F, 1);
                  }
               }
            }
         }
      }
   }

   public void Reset() {
      Arrays.fill(this.particles, null);
      this.particles = null;
   }

   public void pzoptBr536_update(float delta) { // pzopt: B536, the drawn ones and the others in two loops, the target chosen once for each
      WeatherParticle[] all = this.particles; // pzopt
      int cut = Math.max(0, Math.min(this.particlesToRender, all.length)), count = 0; // pzopt
      for (int i = 0; i < cut; i++) { // pzopt
         WeatherParticle p = all[i]; // pzopt
         p.alphaFadeMod.setTarget(1.0F); // pzopt
         p.update(delta); // pzopt
         count += p.renderAlpha > 0.0F ? 1 : 0; // pzopt
      } // pzopt
      for (int i = cut; i < all.length; i++) { // pzopt
         WeatherParticle p = all[i]; // pzopt
         p.alphaFadeMod.setTarget(0.0F); // pzopt
         p.update(delta); // pzopt
         count += p.renderAlpha > 0.0F ? 1 : 0; // pzopt
      } // pzopt
      this.particlesReqUpdCnt = count; // pzopt
   } // pzopt

}
