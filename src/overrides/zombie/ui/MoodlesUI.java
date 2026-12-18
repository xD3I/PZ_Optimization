package zombie.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.Map.Entry;
import zombie.GameTime;
import zombie.UsedFromLua;
import zombie.characters.CharacterStat;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.Moodles.Moodle.MoodleLevel;
import zombie.core.Color;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.textures.Texture;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;
import zombie.network.GameServer;
import zombie.scripting.objects.MoodleType;
import zombie.scripting.objects.Registries;

@UsedFromLua
public final class MoodlesUI extends UIElement {
   private final Map<MoodleType, MoodlesUI.MoodleUIData> moodleUiState = new HashMap<>();
   // pzopt: loops=K3 / K4, the map's keys and values in its own order; the map is private and filled in the constructor only
   private MoodleType[] pzoptTypes; // pzopt: loops=K3
   private MoodlesUI.MoodleUIData[] pzoptData; // pzopt: loops=K3

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.ui.MoodlesUI"); // pzopt
   }
   private static final int MaxMouseOverSlot = 1000;
   private static final float DefaultMoodleDistY = 10.0F;
   private static final int DistFromRightEdge = 10;
   private static final float OFFSCREEN_Y = 10000.0F;
   private static final float OscillatorDecelerator = 0.96F;
   private static final float OscillatorRate = 0.8F;
   private static final float OscillatorScalar = 15.6F;
   private static final float OscillatorStartLevel = 1.0F;
   public float clientH;
   public float clientW;
   private static MoodlesUI instance;
   private float alpha = 1.0F;
   private final int[] textureSizes = new int[]{32, 48, 64, 80, 96, 128};
   private final MoodleTextureSet[] textureSets = new MoodleTextureSet[this.textureSizes.length];
   private MoodleTextureSet currentTextureSet;
   private float moodleDistY = 74.0F;
   private boolean mouseOver;
   private int mouseOverSlot;
   private int numUsedSlots;
   private int debugKeyDelay;
   private float oscillatorStep;
   private IsoGameCharacter isoGameCharacter;
   private boolean alphaIncrease = true;
   private final Color backgroundColour = new Color(Color.gray);

   public MoodlesUI() {
      this.x = Core.getInstance().getScreenWidth() - 10;
      this.y = 120.0;
      this.width = this.getTextureSizeForOption();
      this.height = Core.getInstance().getScreenHeight();

      for (int i = 0; i < this.textureSizes.length; i++) {
         this.textureSets[i] = new MoodleTextureSet(this.textureSizes[i]);
      }

      int textureSetIndex = this.getTextureSetIndexForSize((int)this.width);
      this.currentTextureSet = this.textureSets[textureSetIndex];

      for (MoodleType type : Registries.MOODLE_TYPE.values()) {
         this.moodleUiState.put(type, new MoodlesUI.MoodleUIData());
      }

      this.clientW = this.width;
      this.clientH = this.height;
      this.pzoptTypes = this.moodleUiState.keySet().toArray(new MoodleType[0]); // pzopt: loops=K3, HashMap: keys and values come in the same table order
      this.pzoptData = this.moodleUiState.values().toArray(new MoodlesUI.MoodleUIData[0]); // pzopt: loops=K3
      instance = this;
   }

   private int getTextureSizeForOption() {
      int moodleSizeIndex = Core.getInstance().getOptionMoodleSize() - 1;
      if (moodleSizeIndex >= 0 && moodleSizeIndex < this.textureSizes.length) {
         return this.textureSizes[moodleSizeIndex];
      }

      if (moodleSizeIndex == 6) {
         int fontSizeIndex = Core.getInstance().getOptionFontSizeReal() - 1;
         if (fontSizeIndex >= 0 && fontSizeIndex < this.textureSizes.length) {
            return this.textureSizes[fontSizeIndex];
         }
      }

      return 32;
   }

   private int getTextureSetIndexForSize(int size) {
      return switch (size) {
         case 32 -> 0;
         case 48 -> 1;
         case 64 -> 2;
         case 80 -> 3;
         case 96 -> 4;
         case 128 -> 5;
         default -> 0;
      };
   }

   private boolean isCurrentlyAnimating() {
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K3)) { // pzopt: loops=K3
         for (MoodlesUI.MoodleUIData pzoptD : this.pzoptData) { // pzopt: loops=K3, an array: indexed
            if (pzoptD.slotsPos != pzoptD.slotsDesiredPos) { // pzopt: loops=K3
               return true; // pzopt: loops=K3
            } // pzopt: loops=K3
         } // pzopt: loops=K3
         return false; // pzopt: loops=K3
      } // pzopt: loops=K3
      for (MoodlesUI.MoodleUIData moodleUIData : this.moodleUiState.values()) {
         if (moodleUIData.slotsPos != moodleUIData.slotsDesiredPos) {
            return true;
         }
      }

      return false;
   }

   private boolean isPercentageBackground(MoodleType moodleType) {
      return false;
   }

   private float getBackgroundPercentage(MoodleType moodleType) {
      return moodleType == MoodleType.ENDURANCE ? this.isoGameCharacter.getStats().get(CharacterStat.ENDURANCE) : 1.0F;
   }

   private void drawPercentageBackground(MoodleType moodleType, float wiggleOffset) {
      if (this.isVisible()) {
         MoodleTextureSet moodleTextureSet = this.currentTextureSet;
         Texture tex = moodleTextureSet.getBackground();
         if (tex != null) {
            this.DrawTextureCol(moodleTextureSet.getBackground(), (int)wiggleOffset, this.moodleUiState.get(moodleType).slotsPos, Color.gray);
            float percent = this.getBackgroundPercentage(moodleType);
            double padY = 8 * this.getTextureSizeForOption() / 128.0;
            double dx = wiggleOffset + this.getAbsoluteX();
            double dy = this.moodleUiState.get(moodleType).slotsPos + this.getAbsoluteY();
            dx += tex.offsetX;
            dy += tex.offsetY;
            double wid = tex.getWidth();
            double hei = tex.getHeight();
            double y = dy + this.yScroll;
            double clampY = Math.ceil(y + padY + (hei - padY * 2.0) * (1.0F - percent));
            double clampH = hei - (clampY - y);
            SpriteRenderer.instance
               .renderClamped(
                  tex,
                  (int)(dx + this.xScroll),
                  (int)(dy + this.yScroll),
                  (int)wid,
                  (int)hei,
                  (int)(dx + this.xScroll),
                  (int)clampY,
                  (int)wid,
                  (int)clampH,
                  this.backgroundColour.r,
                  this.backgroundColour.g,
                  this.backgroundColour.b,
                  this.backgroundColour.a,
                  null
               );
            SpriteRenderer.instance
               .renderClamped(
                  tex,
                  (int)(dx + this.xScroll),
                  (int)(dy + this.yScroll),
                  (int)wid,
                  (int)hei,
                  (int)(dx + this.xScroll),
                  (int)clampY,
                  (int)wid,
                  2,
                  this.backgroundColour.r * 0.5F,
                  this.backgroundColour.g * 0.5F,
                  this.backgroundColour.b * 0.5F,
                  this.backgroundColour.a,
                  null
               );
         }
      }
   }

   private void drawBackgroundPulse(MoodleType moodleType, float wiggleOffset) {
      if (this.isVisible()) {
         MoodleTextureSet moodleTextureSet = this.currentTextureSet;
         Texture tex = moodleTextureSet.getBackground();
         if (tex != null) {
            MoodlesUI.MoodleUIData moodleUIData = this.moodleUiState.get(moodleType);
            float prevValue = moodleUIData.slotsPulse1;
            float percent = this.getBackgroundPercentage(moodleType);
            boolean bIncreasing = percent >= prevValue;
            if (!GameTime.isGamePaused()) {
               float dt = (float)(UIManager.getMillisSinceLastRender() / 2500.0) * 100.0F;
               moodleUIData.slotsPulse2 += bIncreasing ? dt : -dt;
            }

            if (bIncreasing && moodleUIData.slotsPulse2 > 100.0F) {
               moodleUIData.slotsPulse2 = 0.0F;
            } else if (!bIncreasing && moodleUIData.slotsPulse2 < 0.0F) {
               moodleUIData.slotsPulse2 = 100.0F;
            }

            percent = moodleUIData.slotsPulse2 / 100.0F;
            float r = PZMath.lerp(Color.gray.r, this.backgroundColour.r, percent);
            float g = PZMath.lerp(Color.gray.r, this.backgroundColour.g, percent);
            float b = PZMath.lerp(Color.gray.r, this.backgroundColour.b, percent);
            this.DrawTextureColor(moodleTextureSet.getBackground(), (int)wiggleOffset, (int)moodleUIData.slotsPos, r, g, b, 1.0);
            double padY = 8 * this.getTextureSizeForOption() / 128.0;
            double dx = wiggleOffset + this.getAbsoluteX();
            double dy = moodleUIData.slotsPos + this.getAbsoluteY();
            dx += tex.offsetX;
            dy += tex.offsetY;
            double wid = tex.getWidth();
            double hei = tex.getHeight();
            double y = dy + this.yScroll;
            double clampY = Math.ceil(y + padY + (hei - padY * 2.0) * (1.0F - percent));
            double clampH = hei - (clampY - y);
            r = PZMath.lerp(this.backgroundColour.r, 1.0F, percent);
            g = PZMath.lerp(this.backgroundColour.g, 1.0F, percent);
            b = PZMath.lerp(this.backgroundColour.b, 1.0F, percent);
            float a = 0.33F;
            SpriteRenderer.instance
               .renderClamped(
                  tex,
                  (int)(dx + this.xScroll),
                  (int)(dy + this.yScroll),
                  (int)wid,
                  (int)hei,
                  (int)(dx + this.xScroll),
                  (int)clampY,
                  (int)wid,
                  (int)clampH,
                  r,
                  g,
                  b,
                  0.33F,
                  null
               );
            SpriteRenderer.instance
               .renderClamped(
                  tex,
                  (int)(dx + this.xScroll),
                  (int)(dy + this.yScroll),
                  (int)wid,
                  (int)hei,
                  (int)(dx + this.xScroll),
                  (int)clampY,
                  (int)wid,
                  2,
                  r * 0.5F,
                  g * 0.5F,
                  b * 0.5F,
                  0.33F,
                  null
               );
         }
      }
   }

   @Override
   public Boolean onMouseMove(double dx, double dy) {
      if (!this.isVisible()) {
         return false;
      }

      this.mouseOver = true;
      super.onMouseMove(dx, dy);
      this.mouseOverSlot = (int)(((double)(float)Mouse.getYA() - this.getY()) / this.moodleDistY); // pzopt: decompiler fix, the jar widens the mouse y through float (i2f f2d)
      if (this.mouseOverSlot >= this.numUsedSlots) {
         this.mouseOverSlot = 1000;
      }

      return true;
   }

   @Override
   public void onMouseMoveOutside(double dx, double dy) {
      super.onMouseMoveOutside(dx, dy);
      this.mouseOverSlot = 1000;
      this.mouseOver = false;
   }

   @Override
   public void render() {
      int widthRequired = this.getTextureSizeForOption();
      if (widthRequired != this.currentTextureSet.getSize()) {
         int textureSetIndex = this.getTextureSetIndexForSize(widthRequired);
         this.currentTextureSet = this.textureSets[textureSetIndex];
         this.width = widthRequired;
      }

      if (this.isoGameCharacter != null) {
         if (this.moodleDistY != 10.0F + this.width) {
            this.isoGameCharacter.getMoodles().setMoodlesStateChanged(true);
            this.update();
         }

         float fpsFraction = (float)(UIManager.getMillisSinceLastRender() / 33.3F);
         this.oscillatorStep += 0.8F * fpsFraction * 0.5F;
         float oscillator = (float)Math.sin(this.oscillatorStep);
         int renderedSlot = 0;
         MoodleTextureSet moodleTextureSet = this.currentTextureSet;

         boolean pzoptK4 = pzopt.LoopAb.on(pzopt.LoopAb.I_K4); // pzopt: loops=K4, the arrays instead of the entry iterator; the body is the game's
         java.util.Iterator<Entry<MoodleType, MoodlesUI.MoodleUIData>> pzoptIt = pzoptK4 ? null : this.moodleUiState.entrySet().iterator(); // pzopt: loops=K4, the for-each's own iterator
         for (int pzoptI = 0; pzoptK4 ? pzoptI < this.pzoptTypes.length : pzoptIt.hasNext(); pzoptI++) { // pzopt: loops=K4
            Entry<MoodleType, MoodlesUI.MoodleUIData> entry = pzoptK4 ? null : pzoptIt.next(); // pzopt: loops=K4
            MoodleType moodleType = pzoptK4 ? this.pzoptTypes[pzoptI] : entry.getKey(); // pzopt: loops=K4
            MoodlesUI.MoodleUIData moodleUIData = pzoptK4 ? this.pzoptData[pzoptI] : entry.getValue(); // pzopt: loops=K4
            if (moodleUIData.slotsPos != 10000.0F) {
               float wiggleOffset = oscillator * 15.6F * moodleUIData.oscillationLevel;
               this.backgroundColour.set(Color.gray);
               switch (moodleUIData.goodBadNeutral) {
                  case 0:
                  default:
                     break;
                  case 1:
                     Color.abgrToColor(
                        Color.lerpABGR(
                           Color.colorToABGR(new Color(Color.gray)),
                           Color.colorToABGR(Core.getInstance().getGoodHighlitedColor().toColor()),
                           moodleUIData.level / 4.0F
                        ),
                        this.backgroundColour
                     );
                     break;
                  case 2:
                     Color.abgrToColor(
                        Color.lerpABGR(
                           Color.colorToABGR(new Color(Color.gray)),
                           Color.colorToABGR(Core.getInstance().getBadHighlitedColor().toColor()),
                           moodleUIData.level / 4.0F
                        ),
                        this.backgroundColour
                     );
               }

               Texture moodleTex = moodleTextureSet.getTexture(moodleType);
               if (moodleType.toString().equals(Core.getInstance().getBlinkingMoodle())) {
                  if (this.alphaIncrease) {
                     this.alpha = this.alpha + 0.1F * (30.0F / PerformanceSettings.instance.getUIRenderFPS());
                     if (this.alpha > 1.0F) {
                        this.alpha = 1.0F;
                        this.alphaIncrease = false;
                     }
                  } else {
                     this.alpha = this.alpha - 0.1F * (30.0F / PerformanceSettings.instance.getUIRenderFPS());
                     if (this.alpha < 0.0F) {
                        this.alpha = 0.0F;
                        this.alphaIncrease = true;
                     }
                  }
               }

               if (Core.getInstance().getBlinkingMoodle() == null) {
                  this.alpha = 1.0F;
               }

               int minFilter = 9985;
               int magFilter = 9729;
               Texture background = moodleTextureSet.getBackground();
               Texture border = moodleTextureSet.getBorder();
               background.getTextureId().setMinFilter(9985);
               background.getTextureId().setMagFilter(9729);
               border.getTextureId().setMinFilter(9985);
               border.getTextureId().setMagFilter(9729);
               if (this.isPercentageBackground(moodleType)) {
                  this.drawBackgroundPulse(moodleType, wiggleOffset);
               } else {
                  moodleUIData.slotsPulse2 = 0.0F;
                  this.DrawTextureCol(background, (int)wiggleOffset, (int)moodleUIData.slotsPos, this.backgroundColour);
               }

               this.DrawTexture(border, (int)wiggleOffset, (int)moodleUIData.slotsPos, this.alpha);
               float scale = this.width;
               double offset = Math.ceil((this.width - scale) / 2.0F);
               moodleTex.getTextureId().setMinFilter(9985);
               moodleTex.getTextureId().setMagFilter(9729);
               this.DrawTexture(moodleTex, (int)(wiggleOffset + offset), (int)(moodleUIData.slotsPos + offset), this.alpha);
               if (this.mouseOver && renderedSlot == this.mouseOverSlot) {
                  String s1 = this.isoGameCharacter.getMoodles().getMoodleDisplayString(moodleType);
                  String s2 = this.isoGameCharacter.getMoodles().getMoodleDescriptionString(moodleType);
                  int width1 = TextManager.instance.font.getWidth(s1);
                  int width2 = TextManager.instance.font.getWidth(s2);
                  int width = Math.max(width1, width2);
                  int fontHgt = TextManager.instance.font.getLineHeight();
                  int y = (int)moodleUIData.slotsPos + 1;
                  int h = (2 + fontHgt) * 2;
                  if (this.width > h) {
                     y += (int)((this.width - h) / 2.0F);
                  }

                  this.DrawTextureScaledColor(null, -10.0 - width - 6.0, y - 2.0, width + 12.0, (double)h, 0.0, 0.0, 0.0, 0.6);
                  this.DrawTextRight(s1, -10.0, y, 1.0, 1.0, 1.0, 1.0);
                  this.DrawTextRight(s2, -10.0, y + fontHgt, 0.8F, 0.8F, 0.8F, 1.0);
               }

               renderedSlot++;
            }
         }

         super.render();
      }
   }

   public void wiggle(MoodleType moodleType) {
      this.moodleUiState.get(moodleType).oscillationLevel = 1.0F;
   }

   public static void wiggle(IsoGameCharacter owner, MoodleType moodleType) {
      if (!GameServer.server && owner instanceof IsoPlayer isoPlayer && isoPlayer.isLocalPlayer() && UIManager.getMoodleUI(isoPlayer.getIndex()) != null) {
         UIManager.getMoodleUI(isoPlayer.getIndex()).wiggle(moodleType);
      }
   }

   @Override
   public void update() {
      this.moodleDistY = 10.0F + this.width;
      super.update();
      if (this.isoGameCharacter != null) {
         if (!this.isCurrentlyAnimating()) {
            if (this.debugKeyDelay > 0) {
               this.debugKeyDelay--;
            } else if (GameKeyboard.isKeyDown(57)) {
               this.debugKeyDelay = 10;
            }
         }

         float fpsFraction = PerformanceSettings.getLockFPS() / 30.0F;

         boolean pzoptK3 = pzopt.LoopAb.on(pzopt.LoopAb.I_K3); // pzopt: loops=K3, the three walks of this update over the arrays
         if (pzoptK3 && pzopt.LoopCheck.due(pzopt.LoopAb.I_K3)) pzopt.LoopCheck.count(pzopt.LoopAb.I_K3, this.pzoptSame()); // pzopt: devLoopCheck
         if (pzoptK3) { // pzopt: loops=K3
            for (MoodlesUI.MoodleUIData moodleUIData : this.pzoptData) { // pzopt: loops=K3
               moodleUIData.oscillationLevel = moodleUIData.oscillationLevel - moodleUIData.oscillationLevel * 0.04000002F / fpsFraction; // pzopt: loops=K3
               if (moodleUIData.oscillationLevel < 0.01F) { // pzopt: loops=K3
                  moodleUIData.oscillationLevel = 0.0F; // pzopt: loops=K3
               } // pzopt: loops=K3
            } // pzopt: loops=K3
         } else // pzopt: loops=K3
         for (MoodlesUI.MoodleUIData moodleUIData : this.moodleUiState.values()) {
            moodleUIData.oscillationLevel = moodleUIData.oscillationLevel - moodleUIData.oscillationLevel * 0.04000002F / fpsFraction;
            if (moodleUIData.oscillationLevel < 0.01F) {
               moodleUIData.oscillationLevel = 0.0F;
            }
         }

         if (this.isoGameCharacter.getMoodles().UI_RefreshNeeded()) {
            int currentSlotPlace = 0;

            java.util.Iterator<Entry<MoodleType, MoodlesUI.MoodleUIData>> pzoptIt = pzoptK3 ? null : this.moodleUiState.entrySet().iterator(); // pzopt: loops=K3, the for-each's own iterator
            for (int pzoptI = 0; pzoptK3 ? pzoptI < this.pzoptTypes.length : pzoptIt.hasNext(); pzoptI++) { // pzopt: loops=K3
               Entry<MoodleType, MoodlesUI.MoodleUIData> entry = pzoptK3 ? null : pzoptIt.next(); // pzopt: loops=K3
               MoodleType moodleType = pzoptK3 ? this.pzoptTypes[pzoptI] : entry.getKey(); // pzopt: loops=K3
               MoodlesUI.MoodleUIData moodleUIData = pzoptK3 ? this.pzoptData[pzoptI] : entry.getValue(); // pzopt: loops=K3
               if (moodleType == MoodleType.FOOD_EATEN && this.isoGameCharacter.getMoodles().getMoodleLevel(moodleType) < MoodleLevel.HighMoodleLevel.ordinal()
                  )
                {
                  moodleUIData.slotsPos = 10000.0F;
                  moodleUIData.slotsDesiredPos = 10000.0F;
                  moodleUIData.oscillationLevel = 0.0F;
               } else if (this.isoGameCharacter.getMoodles().getMoodleLevel(moodleType) > 0) {
                  boolean hasChanged = false;
                  if (moodleUIData.level != this.isoGameCharacter.getMoodles().getMoodleLevel(moodleType)) {
                     hasChanged = true;
                     moodleUIData.level = this.isoGameCharacter.getMoodles().getMoodleLevel(moodleType);
                     moodleUIData.oscillationLevel = 1.0F;
                  }

                  moodleUIData.slotsDesiredPos = this.moodleDistY * currentSlotPlace;
                  if (hasChanged) {
                     if (moodleUIData.slotsPos == 10000.0F) {
                        moodleUIData.slotsPos = moodleUIData.slotsDesiredPos + 500.0F;
                        moodleUIData.oscillationLevel = 0.0F;
                     }

                     moodleUIData.goodBadNeutral = this.isoGameCharacter.getMoodles().getGoodBadNeutral(moodleType);
                  } else {
                     moodleUIData.oscillationLevel = 0.0F;
                  }

                  currentSlotPlace++;
               } else {
                  moodleUIData.slotsPos = 10000.0F;
                  moodleUIData.slotsDesiredPos = 10000.0F;
                  moodleUIData.oscillationLevel = 0.0F;
                  moodleUIData.level = 0;
               }
            }

            this.numUsedSlots = currentSlotPlace;
         }

         if (pzoptK3) { // pzopt: loops=K3
            for (MoodlesUI.MoodleUIData moodleUIData : this.pzoptData) { // pzopt: loops=K3
               if (Math.abs(moodleUIData.slotsPos - moodleUIData.slotsDesiredPos) > 0.8F) { // pzopt: loops=K3
                  moodleUIData.slotsPos = moodleUIData.slotsPos + (moodleUIData.slotsDesiredPos - moodleUIData.slotsPos) * 0.15F; // pzopt: loops=K3
               } else { // pzopt: loops=K3
                  moodleUIData.slotsPos = moodleUIData.slotsDesiredPos; // pzopt: loops=K3
               } // pzopt: loops=K3
            } // pzopt: loops=K3
         } else // pzopt: loops=K3
         for (MoodlesUI.MoodleUIData moodleUIData : this.moodleUiState.values()) {
            if (Math.abs(moodleUIData.slotsPos - moodleUIData.slotsDesiredPos) > 0.8F) {
               moodleUIData.slotsPos = moodleUIData.slotsPos + (moodleUIData.slotsDesiredPos - moodleUIData.slotsPos) * 0.15F;
            } else {
               moodleUIData.slotsPos = moodleUIData.slotsDesiredPos;
            }
         }
      }
   }

   public void setCharacter(IsoGameCharacter chr) {
      if (chr != this.isoGameCharacter) {
         this.isoGameCharacter = chr;
         if (this.isoGameCharacter != null && this.isoGameCharacter.getMoodles() != null) {
            this.isoGameCharacter.getMoodles().setMoodlesStateChanged(true);
         }
      }
   }

   public static MoodlesUI getInstance() {
      return instance;
   }

   /** pzopt: loops=K3 / K4 check, the arrays against the map's own iterators (identity and order). */
   private boolean pzoptSame() {
      return this.pzoptTypes.length == this.moodleUiState.size() // pzopt: devLoopCheck
         && pzopt.LoopCheck.iterated(java.util.Arrays.asList(this.pzoptTypes)) == pzopt.LoopCheck.iterated(this.moodleUiState.keySet()) // pzopt: devLoopCheck
         && pzopt.LoopCheck.iterated(java.util.Arrays.asList(this.pzoptData)) == pzopt.LoopCheck.iterated(this.moodleUiState.values()); // pzopt: devLoopCheck
   }

   public static class MoodleUIData {
      public int goodBadNeutral;
      public int level;
      public float oscillationLevel;
      public float slotsDesiredPos = 10000.0F;
      public float slotsPos = 10000.0F;
      public float slotsPulse1;
      public float slotsPulse2;
   }
}
