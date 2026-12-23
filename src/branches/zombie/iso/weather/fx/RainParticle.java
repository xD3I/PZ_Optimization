package zombie.iso.weather.fx;

import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.random.Rand;
import zombie.core.textures.Texture;
import zombie.iso.Vector2;

public class RainParticle extends WeatherParticle {
   private double angleRadians;
   private float lastAngle = -1.0F;
   private float lastIntensity = -1.0F;
   protected float angleOffset;
   private float alphaMod;
   private float incarnateAlpha = 1.0F;
   private float life;
   private final RainParticle.RenderPoints rp;
   private boolean angleUpdate;
   private float tmpAngle;

   public RainParticle(Texture texture, int height) {
      super(texture);
      if (height > 6) {
         this.bounds.setSize(Rand.Next(1, 2), height);
      } else {
         this.bounds.setSize(1, height);
      }

      this.oWidth = this.bounds.getWidth();
      this.oHeight = this.bounds.getHeight();
      this.recalcSizeOnZoom = true;
      this.zoomMultiW = 0.0F;
      this.zoomMultiH = 2.0F;
      this.setLife();
      this.rp = new RainParticle.RenderPoints();
      this.rp.setDimensions(this.oWidth, this.oHeight);
   }

   protected void setLife() {
      this.life = Rand.Next(20, 60);
   }

   @Override
   public void update(float delta) {
      this.angleUpdate = false;
      if (this.updateZoomSize()) {
         this.rp.setDimensions(this.oWidth, this.oHeight);
         this.angleUpdate = true;
      }

      if (this.angleUpdate || this.lastAngle != IsoWeatherFX.instance.windAngle || this.lastIntensity != IsoWeatherFX.instance.windPrecipIntensity.value()) {
         this.tmpAngle = IsoWeatherFX.instance.windAngle + (this.angleOffset - this.angleOffset * 0.5F * IsoWeatherFX.instance.windPrecipIntensity.value());
         if (this.tmpAngle > 360.0F) {
            this.tmpAngle -= 360.0F;
         }

         if (this.tmpAngle < 0.0F) {
            this.tmpAngle += 360.0F;
         }

         this.angleRadians = Math.toRadians(this.tmpAngle);
         this.velocity.set((float)Math.cos(this.angleRadians) * this.speed, (float)Math.sin(this.angleRadians) * this.speed);
         this.lastAngle = IsoWeatherFX.instance.windAngle;
         this.lastIntensity = IsoWeatherFX.instance.windPrecipIntensity.value();
         this.angleUpdate = true;
      }

      this.position.x = this.position.x
         + this.velocity.x * (1.0F + IsoWeatherFX.instance.windSpeed * 0.1F) * delta * Core.getInstance().getOptionPrecipitationSpeedMultiplier();
      this.position.y = this.position.y
         + this.velocity.y * (1.0F + IsoWeatherFX.instance.windSpeed * 0.1F) * delta * Core.getInstance().getOptionPrecipitationSpeedMultiplier();
      this.life--;
      if (this.life < 0.0F) {
         this.setLife();
         this.incarnateAlpha = 0.0F;
         this.position.set(Rand.Next(0, this.parent.getWidth()), Rand.Next(0, this.parent.getHeight()));
      }

      if (this.incarnateAlpha < 1.0F) {
         this.incarnateAlpha += 0.035F;
         if (this.incarnateAlpha > 1.0F) {
            this.incarnateAlpha = 1.0F;
         }
      }

      this.update(delta, false);
      this.bounds.setLocation((int)this.position.x, (int)this.position.y);
      if (this.angleUpdate) {
         this.tmpAngle += 90.0F;
         if (this.tmpAngle > 360.0F) {
            this.tmpAngle -= 360.0F;
         }

         if (this.tmpAngle < 0.0F) {
            this.tmpAngle += 360.0F;
         }

         this.angleRadians = Math.toRadians(this.tmpAngle);
         this.rp.rotate(this.angleRadians);
      }

      this.alphaMod = 1.0F - 0.2F * IsoWeatherFX.instance.windIntensity.value();
      this.renderAlpha = this.alpha * this.alphaMod * this.alphaFadeMod.value() * IsoWeatherFX.instance.indoorsAlphaMod.value() * this.incarnateAlpha;
      this.renderAlpha *= 0.55F;
      if (IsoWeatherFX.instance.playerIndoors) {
         this.renderAlpha *= 0.5F;
      }
   }

   @Override
   public void render(float offsetx, float offsety) {
      double x = offsetx + this.bounds.getX();
      double y = offsety + this.bounds.getY();
      if (PerformanceSettings.fboRenderChunk) {
         IsoWeatherFX.instance
            .getDrawer(this.parent.id)
            .addParticle(
               this.texture,
               (float)(x + this.rp.getX(0)),
               (float)(y + this.rp.getY(0)),
               (float)(x + this.rp.getX(1)),
               (float)(y + this.rp.getY(1)),
               (float)(x + this.rp.getX(2)),
               (float)(y + this.rp.getY(2)),
               (float)(x + this.rp.getX(3)),
               (float)(y + this.rp.getY(3)),
               this.color.r,
               this.color.g,
               this.color.b,
               this.renderAlpha
            );
      } else {
         SpriteRenderer.instance
            .render(
               this.texture,
               x + this.rp.getX(0),
               y + this.rp.getY(0),
               x + this.rp.getX(1),
               y + this.rp.getY(1),
               x + this.rp.getX(2),
               y + this.rp.getY(2),
               x + this.rp.getX(3),
               y + this.rp.getY(3),
               this.color.r,
               this.color.g,
               this.color.b,
               this.renderAlpha,
               null
            );
      }
   }

   /** pzopt: B432, the weather asked once a particle: the same products in the same order. */
   private void pzoptBr432_update(float delta) { // pzopt
      IsoWeatherFX fx = IsoWeatherFX.instance;
      float wind = fx.windAngle, rain = fx.windPrecipIntensity.value();
      boolean turned = this.updateZoomSize();
      if (turned) {
         this.rp.setDimensions(this.oWidth, this.oHeight);
      }
      if (turned || this.lastAngle != wind || this.lastIntensity != rain) {
         this.pzoptBr432Wind(wind, rain);
         turned = true;
      }
      this.angleUpdate = turned;
      Vector2 p = this.position, v = this.velocity;
      float push = 1.0F + fx.windSpeed * 0.1F, option = Core.getInstance().getOptionPrecipitationSpeedMultiplier();
      p.x = p.x + v.x * push * delta * option;
      p.y = p.y + v.y * push * delta * option;
      if (--this.life < 0.0F) {
         this.setLife();
         this.incarnateAlpha = 0.0F;
         p.set(Rand.Next(0, this.parent.getWidth()), Rand.Next(0, this.parent.getHeight()));
      }
      float born = this.incarnateAlpha;
      if (born < 1.0F) {
         born += 0.035F;
         this.incarnateAlpha = born = born > 1.0F ? 1.0F : born;
      }
      this.update(delta, false);
      this.bounds.setLocation((int)p.x, (int)p.y);
      if (turned) {
         this.tmpAngle = pzoptBr432Turn(this.tmpAngle + 90.0F);
         this.angleRadians = Math.toRadians(this.tmpAngle);
         this.rp.rotate(this.angleRadians);
      }
      this.alphaMod = 1.0F - 0.2F * fx.windIntensity.value();
      float alpha = this.alpha * this.alphaMod * this.alphaFadeMod.value() * fx.indoorsAlphaMod.value() * born;
      alpha *= 0.55F;
      this.renderAlpha = fx.playerIndoors ? alpha * 0.5F : alpha;
   }

   private static float pzoptBr432Turn(float a) { // pzopt
      if (a > 360.0F) {
         a -= 360.0F;
      }
      return a < 0.0F ? a + 360.0F : a;
   }

   private void pzoptBr432Wind(float wind, float rain) { // pzopt
      this.tmpAngle = pzoptBr432Turn(wind + (this.angleOffset - this.angleOffset * 0.5F * rain));
      this.angleRadians = Math.toRadians(this.tmpAngle);
      this.velocity.set((float)Math.cos(this.angleRadians) * this.speed, (float)Math.sin(this.angleRadians) * this.speed);
      this.lastAngle = wind;
      this.lastIntensity = rain;
   }

   private String pzoptBr432State() { // pzopt: check, everything a step writes
      StringBuilder b = new StringBuilder();
      for (float f : new float[] {this.position.x, this.position.y, this.velocity.x, this.velocity.y, this.lastAngle, this.lastIntensity, this.life, this.incarnateAlpha, this.tmpAngle,
         this.alphaMod, this.renderAlpha, this.oWidth, this.oHeight, this.lastZoomMod, this.alphaFadeMod.value(), this.bounds.getX(), this.bounds.getY(), this.angleUpdate ? 1.0F : 0.0F}) {
         b.append(Float.floatToRawIntBits(f)).append(' ');
      }
      b.append(Double.doubleToRawLongBits(this.angleRadians));
      for (int i = 0; i < 4; i++) {
         b.append(' ').append(Double.doubleToRawLongBits(this.rp.getX(i))).append(' ').append(Double.doubleToRawLongBits(this.rp.getY(i)));
      }
      return b.toString();
   }

   /** pzopt: check, one particle in 64 takes its step twice from the same start; one that is born anew (random numbers) only once. */
   private void pzoptBr432c_update(float delta) { // pzopt
      if (this.life - 1.0F < 0.0F || (pzoptBr432Asked++ & 63) != 0) {
         this.pzoptStock_update(delta);
         return;
      }
      float px = this.position.x, py = this.position.y, vx = this.velocity.x, vy = this.velocity.y, la = this.lastAngle, li = this.lastIntensity, life = this.life, inc = this.incarnateAlpha,
         tmp = this.tmpAngle, ow = this.oWidth, oh = this.oHeight, lz = this.lastZoomMod, fade = this.alphaFadeMod.value();
      double rad = this.angleRadians;
      this.pzoptStock_update(delta);
      String stock = this.pzoptBr432State();
      this.position.set(px, py);
      this.velocity.set(vx, vy);
      this.lastAngle = la;
      this.lastIntensity = li;
      this.life = life;
      this.incarnateAlpha = inc;
      this.tmpAngle = tmp;
      this.oWidth = ow;
      this.oHeight = oh;
      this.lastZoomMod = lz;
      this.alphaFadeMod.overrideCurrentValue(fade);
      this.angleRadians = rad;
      this.pzoptBr432_update(delta);
      pzopt.Br.check(432, (Object)stock, (Object)this.pzoptBr432State());
   }

   private static int pzoptBr432Asked; // pzopt

   private void pzoptStock_update(float delta) { // pzopt
      throw new IllegalStateException();
   }

   private class Point {
      private double origx;
      private double origy;
      private double x;
      private double y;

      public void setOrig(double x, double y) {
         this.origx = x;
         this.origy = y;
         this.x = x;
         this.y = y;
      }

      public void set(double x, double y) {
         this.x = x;
         this.y = y;
      }
   }

   private class RenderPoints {
      RainParticle.Point[] points = new RainParticle.Point[4];
      RainParticle.Point center = RainParticle.this.new Point();
      RainParticle.Point dim = RainParticle.this.new Point();

      public RenderPoints() {
         for (int i = 0; i < this.points.length; i++) {
            this.points[i] = RainParticle.this.new Point();
         }
      }

      public double getX(int i) {
         return this.points[i].x;
      }

      public double getY(int i) {
         return this.points[i].y;
      }

      public void setCenter(float x, float y) {
         this.center.set(x, y);
      }

      void pzoptBr432_rotate(double angle) { // pzopt: B432 (conditions pass), the four points by locals
         double cos = Math.cos(angle);
         double sin = Math.sin(angle);
         for (RainParticle.Point p : this.points) {
            double x = p.origx, y = p.origy;
            p.x = x * cos - y * sin;
            p.y = x * sin + y * cos;
         }
      }

      public void setDimensions(float w, float h) {
         this.dim.set(w, h);
         this.points[0].setOrig(-w / 2.0F, -h / 2.0F);
         this.points[1].setOrig(w / 2.0F, -h / 2.0F);
         this.points[2].setOrig(w / 2.0F, h / 2.0F);
         this.points[3].setOrig(-w / 2.0F, h / 2.0F);
      }

      public void rotate(double angle) {
         double cos = Math.cos(angle);
         double sin = Math.sin(angle);

         for (int i = 0; i < this.points.length; i++) {
            this.points[i].x = this.points[i].origx * cos - this.points[i].origy * sin;
            this.points[i].y = this.points[i].origx * sin + this.points[i].origy * cos;
         }
      }
   }
}
