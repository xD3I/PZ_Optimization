package zombie.iso.sprite;

import java.util.function.Consumer;
import org.lwjgl.opengl.GL11;
import zombie.GameTime;
import zombie.IndieGL;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.opengl.RenderThread;
import zombie.core.opengl.Shader;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;

public final class IsoReticle {
   private static final IsoReticle[] instances = new IsoReticle[4];
   private boolean defaultColor = true;
   private boolean hasValidTarget;
   private float targetChance;
   private float targetAimPenalty;
   private float currentCrosshairOffset = 60.0F;
   private float targetCrosshairOffset = 60.0F;
   private final float crosshairMinOffset = 5.0F;
   private float crosshairMaxOffset = 80.0F;
   private IsoReticle.IsoReticleShader isoReticleShader;
   private IsoReticleMode isoReticleMode = IsoReticleMode.CURSOR;
   private final int playerIndex;

   public static void initInstances() {
      for (int i = 0; i < 4; i++) {
         getInstance(i);
      }
   }

   public static IsoReticle getInstance(int playerIndex) {
      if (playerIndex >= 0 && playerIndex < instances.length) {
         if (instances[playerIndex] == null) {
            instances[playerIndex] = new IsoReticle(playerIndex);
         }

         return instances[playerIndex];
      } else {
         return null;
      }
   }

   private IsoReticle(int playerIndex) {
      this.playerIndex = playerIndex;
      RenderThread.invokeOnRenderContext(this::createShader);
      if (this.isoReticleShader != null) {
         this.loadTextures();
      }
   }

   public static void trySetTargetReticleMode(int playerIndex, IsoReticleMode isoReticleMode) {
      IsoReticle instance = getInstance(playerIndex);
      if (instance != null) {
         instance.setTargetReticleMode(isoReticleMode);
      }
   }

   public IsoReticleMode getTargetReticleMode() {
      return this.isoReticleMode;
   }

   public void setTargetReticleMode(IsoReticleMode reticleMode) {
      this.isoReticleMode = reticleMode;
   }

   private void loadTextures() {
      for (int textureIndex = 0; textureIndex < this.isoReticleShader.maxAimTextures; textureIndex++) { // pzopt: decompiler fix, the jar reads the bound off the shader (its null check)
         String formatted = "media/ui/Reticle/aimCircle" + String.format("%02d", textureIndex) + ".png";
         this.isoReticleShader.aimTexture[textureIndex] = Texture.getSharedTexture(formatted);
      }

      for (int textureIndex = 0; textureIndex < this.isoReticleShader.maxTargetTextures; textureIndex++) { // pzopt: decompiler fix, the jar reads the bound off the shader (its null check)
         String formatted = "media/ui/Reticle/targetReticle" + String.format("%02d", textureIndex) + ".png";
         this.isoReticleShader.targetTexture[textureIndex] = Texture.getSharedTexture(formatted);
      }

      for (int textureIndex = 0; textureIndex < this.isoReticleShader.maxCrosshairTextures; textureIndex++) { // pzopt: decompiler fix, the jar reads the bound off the shader (its null check)
         for (int textureSubIndex = 0; textureSubIndex < 4; textureSubIndex++) {
            String formatted = "media/ui/Reticle/crosshair" + String.format("%d%d", textureIndex, textureSubIndex) + ".png";
            this.isoReticleShader.crosshairTextures[textureIndex][textureSubIndex] = Texture.getSharedTexture(formatted);
         }
      }
   }

   private void createShader() {
      this.isoReticleShader = new IsoReticle.IsoReticleShader();
   }

   public void setAimColor(ColorInfo colorInfo) {
      this.isoReticleShader.aimColorInfo.set(colorInfo);
   }

   public void setReticleColor(ColorInfo colorInfo) {
      this.isoReticleShader.reticleColorInfo.set(colorInfo);
   }

   public void setChance(int chance) {
      this.targetChance = PZMath.clamp(chance, 0.0F, 100.0F);
   }

   public void setAimPenalty(int aimPenalty) {
      this.targetAimPenalty = PZMath.clamp(aimPenalty, 0.0F, 100.0F);
   }

   public void hasTarget(boolean hasValidTarget) {
      this.hasValidTarget = hasValidTarget;
   }

   public void pzoptResetTargets() { // pzopt: simRateHz, what the end of render() resets, at the next step (pzopt.AimPointer)
      this.targetChance = 0.0F; // pzopt
      this.targetAimPenalty = 100.0F; // pzopt
   } // pzopt

   public void render() {
      if (Core.getInstance().displayCursor) {
         if (Core.getInstance().getOffscreenBuffer(this.playerIndex) != null) {
            IsoPlayer player = IsoPlayer.players[this.playerIndex];
            if (player != null && !player.isDead() && player.isAiming()) {
               if (!GameTime.isGamePaused()) {
                  if (this.isoReticleShader != null && this.isoReticleShader.isCompiled()) {
                     float reticalZoom = Core.getInstance().getOptionReticleCameraZoom() ? 1.0F / Core.getInstance().getZoom(this.playerIndex) : 1.0F;
                     int aimTextureIndex = Core.getInstance().getOptionAimTextureIndex();
                     int width = 16;
                     int height = 16;
                     if (this.isoReticleShader.aimTexture.length > aimTextureIndex && this.isoReticleShader.aimTexture[aimTextureIndex] != null) {
                        width = (int)(this.isoReticleShader.aimTexture[aimTextureIndex].getWidth() / 16.0F * reticalZoom);
                        height = (int)(this.isoReticleShader.aimTexture[aimTextureIndex].getHeight() / 16.0F * reticalZoom);
                     }

                     int screenX = IsoCamera.getScreenLeft(this.playerIndex);
                     int screenY = IsoCamera.getScreenTop(this.playerIndex);
                     this.isoReticleShader.screenX = (int)(screenX + pzopt.AimPointer.xa(this.playerIndex) - width / 2.0F); // pzopt: simRateHz, the pointer of this frame, not of the last step's input poll
                     this.isoReticleShader.screenY = (int)(screenY + pzopt.AimPointer.ya(this.playerIndex) - height / 2.0F); // pzopt: simRateHz
                     this.isoReticleShader.setWidth(width);
                     this.isoReticleShader.setHeight(height);
                     int screenW = IsoCamera.getScreenWidth(this.playerIndex);
                     int screenH = IsoCamera.getScreenHeight(this.playerIndex);
                     this.crosshairMaxOffset = screenW * (Core.getInstance().getOptionMaxCrosshairOffset() / 100.0F);
                     switch (Core.getInstance().getOptionReticleMode()) {
                        case 0:
                        default:
                           float chanceDelta = 1.0F - this.targetChance / 100.0F;
                           this.targetCrosshairOffset = 5.0F + (this.crosshairMaxOffset - 5.0F) * chanceDelta;
                           break;
                        case 1:
                           float aimPenaltyDelta = this.targetAimPenalty / 20.0F;
                           this.targetCrosshairOffset = 5.0F + (this.crosshairMaxOffset - 5.0F) * aimPenaltyDelta;
                     }

                     this.currentCrosshairOffset = PZMath.lerp(this.currentCrosshairOffset, this.targetCrosshairOffset, 0.1F);
                     pzopt.AimRig.spread(this.currentCrosshairOffset); // pzopt: harness aim rig
                     IndieGL.glBlendFunc(770, 771);
                     int crosshairTextureIndex = Core.getInstance().getOptionCrosshairTextureIndex();
                     SpriteRenderer.instance
                        .renderClamped(
                           this.isoReticleShader.crosshairTextures[crosshairTextureIndex][0],
                           this.isoReticleShader.screenX - (int)this.currentCrosshairOffset,
                           this.isoReticleShader.screenY,
                           width,
                           height,
                           screenX,
                           screenY,
                           screenW,
                           screenH,
                           1.0F,
                           1.0F,
                           1.0F,
                           this.isoReticleShader.alpha,
                           pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                        );
                     SpriteRenderer.instance
                        .renderClamped(
                           this.isoReticleShader.crosshairTextures[crosshairTextureIndex][2],
                           this.isoReticleShader.screenX + (int)this.currentCrosshairOffset,
                           this.isoReticleShader.screenY,
                           width,
                           height,
                           screenX,
                           screenY,
                           screenW,
                           screenH,
                           1.0F,
                           1.0F,
                           1.0F,
                           this.isoReticleShader.alpha,
                           pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                        );
                     SpriteRenderer.instance
                        .renderClamped(
                           this.isoReticleShader.crosshairTextures[crosshairTextureIndex][1],
                           this.isoReticleShader.screenX,
                           this.isoReticleShader.screenY - (int)this.currentCrosshairOffset,
                           width,
                           height,
                           screenX,
                           screenY,
                           screenW,
                           screenH,
                           1.0F,
                           1.0F,
                           1.0F,
                           this.isoReticleShader.alpha,
                           pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                        );
                     SpriteRenderer.instance
                        .renderClamped(
                           this.isoReticleShader.crosshairTextures[crosshairTextureIndex][3],
                           this.isoReticleShader.screenX,
                           this.isoReticleShader.screenY + (int)this.currentCrosshairOffset,
                           width,
                           height,
                           screenX,
                           screenY,
                           screenW,
                           screenH,
                           1.0F,
                           1.0F,
                           1.0F,
                           this.isoReticleShader.alpha,
                           pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                        );
                     if (Core.getInstance().getOptionShowAimTexture()) {
                        SpriteRenderer.instance.StartShader(this.isoReticleShader.getID(), this.playerIndex);
                        SpriteRenderer.instance
                           .renderClamped(
                              this.isoReticleShader.aimTexture[Core.getInstance().getOptionAimTextureIndex()],
                              this.isoReticleShader.screenX,
                              this.isoReticleShader.screenY,
                              width,
                              height,
                              screenX,
                              screenY,
                              screenW,
                              screenH,
                              this.isoReticleShader.aimColorInfo.r,
                              this.isoReticleShader.aimColorInfo.g,
                              this.isoReticleShader.aimColorInfo.b,
                              this.isoReticleShader.alpha,
                              pzopt.AimPointer.latch(this.isoReticleShader, this.playerIndex) // pzopt: simRateHz
                           );
                        SpriteRenderer.instance.EndShader();
                     }

                     if (Core.getInstance().getOptionShowValidTargetReticleTexture() && this.hasValidTarget) {
                        SpriteRenderer.instance
                           .renderClamped(
                              this.isoReticleShader.targetTexture[Core.getInstance().getOptionValidTargetReticleTextureIndex()],
                              this.isoReticleShader.screenX,
                              this.isoReticleShader.screenY,
                              width,
                              height,
                              screenX,
                              screenY,
                              screenW,
                              screenH,
                              this.isoReticleShader.reticleColorInfo.r,
                              this.isoReticleShader.reticleColorInfo.g,
                              this.isoReticleShader.reticleColorInfo.b,
                              this.isoReticleShader.alpha,
                              pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                           );
                     }

                     if (Core.getInstance().getOptionShowReticleTexture()) {
                        SpriteRenderer.instance
                           .renderClamped(
                              this.isoReticleShader.targetTexture[Core.getInstance().getOptionReticleTextureIndex()],
                              this.isoReticleShader.screenX,
                              this.isoReticleShader.screenY,
                              width,
                              height,
                              screenX,
                              screenY,
                              screenW,
                              screenH,
                              this.isoReticleShader.reticleColorInfo.r,
                              this.isoReticleShader.reticleColorInfo.g,
                              this.isoReticleShader.reticleColorInfo.b,
                              this.isoReticleShader.alpha,
                              pzopt.AimPointer.latch(null, this.playerIndex) // pzopt: simRateHz, the render thread moves it to the newest pointer position
                           );
                     }

                     if (this.defaultColor) {
                        this.isoReticleShader.aimColorInfo.set(0.5F, 0.5F, 0.5F, this.isoReticleShader.alpha);
                        this.defaultColor = false;
                     }

                     if (!pzopt.AimPointer.holdSpread(this.playerIndex)) { // pzopt: simRateHz, the step's chance and penalty stay until the next step sets them again
                     this.targetChance = 0.0F;
                     this.targetAimPenalty = 100.0F;
                     } // pzopt: simRateHz
                  }
               }
            }
         }
      }
   }

   private static class IsoReticleShader extends Shader implements Consumer<TextureDraw> {
      private final int maxAimTextures = 18;
      private final int maxTargetTextures = 7;
      private final int maxCrosshairTextures = 3;
      private float alpha = 1.0F;
      private final Texture[] aimTexture = new Texture[18];
      private final Texture[] targetTexture = new Texture[7];
      private final Texture[][] crosshairTextures = new Texture[3][4];
      private Texture textureWorld;
      private int screenX;
      private int screenY;
      private final ColorInfo aimColorInfo = new ColorInfo();
      private final ColorInfo reticleColorInfo = new ColorInfo();

      IsoReticleShader() {
         super("isoreticle");
      }

      public void startMainThread(TextureDraw texd, int playerIndex) {
         this.alpha = Core.getInstance().getIsoCursorAlpha();
         this.textureWorld = Core.getInstance().offscreenBuffer.getTexture(playerIndex);
      }

      public void startRenderThread(TextureDraw texd) {
         int aimTextureIndex = Core.getInstance().getOptionAimTextureIndex();
         if (this.aimTexture.length > aimTextureIndex && this.aimTexture[aimTextureIndex] != null) {
            this.getProgram().setValue("aimTexture", this.aimTexture[aimTextureIndex], 0);
         }

         this.getProgram().setValue("red", this.aimColorInfo.r);
         this.getProgram().setValue("green", this.aimColorInfo.g);
         this.getProgram().setValue("blue", this.aimColorInfo.b);
         this.getProgram().setValue("alpha", this.alpha);
         SpriteRenderer.ringBuffer.shaderChangedTexture1();
         GL11.glEnable(3042);
      }

      public void accept(TextureDraw textureDraw) {
         int playerIndex = 0;
         int dx1 = (int)textureDraw.x0 - this.screenX;
         int dy1 = (int)textureDraw.y0 - this.screenY;
         int dx2 = this.screenX + this.getWidth() - (int)textureDraw.x2;
         int dy2 = this.screenY + this.getHeight() - (int)textureDraw.y2;
         this.screenX += dx1;
         this.screenY += dy1;
         this.setWidth(this.getWidth() - (dx1 + dx2));
         this.setHeight(this.getHeight() - (dy1 + dy2));
         float worldWidth = this.textureWorld.getWidthHW();
         float worldHeight = this.textureWorld.getHeightHW();
         float screenY = IsoCamera.getScreenTop(0) + IsoCamera.getScreenHeight(0) - (this.screenY + this.getHeight());
         textureDraw.tex1 = this.textureWorld;
         textureDraw.tex1U0 = this.screenX / worldWidth;
         textureDraw.tex1V3 = screenY / worldHeight;
         textureDraw.tex1U1 = (this.screenX + this.getWidth()) / worldWidth;
         textureDraw.tex1V2 = screenY / worldHeight;
         textureDraw.tex1U2 = (this.screenX + this.getWidth()) / worldWidth;
         textureDraw.tex1V1 = (screenY + this.getHeight()) / worldHeight;
         textureDraw.tex1U3 = this.screenX / worldWidth;
         textureDraw.tex1V0 = (screenY + this.getHeight()) / worldHeight;
      }
   }
}
