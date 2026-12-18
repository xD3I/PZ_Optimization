package zombie.iso.fboRenderChunk;

import java.util.ArrayList;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import zombie.IndieGL;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.math.PZMath;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.opengl.VBORenderer;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw.GenericDrawer;
import zombie.debug.DebugOptions;
import zombie.debug.LineDrawer;
import zombie.iso.IsoCamera;
import zombie.iso.IsoDepthHelper;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.PlayerCamera;
import zombie.iso.Vector2;
import zombie.popman.ObjectPool;

public final class FBORenderShadows {
   private static FBORenderShadows instance;
   private final ObjectPool<FBORenderShadows.Drawer> drawerPool = new ObjectPool(FBORenderShadows.Drawer::new, "FBORenderShadows.drawerPool");
   private final ObjectPool<FBORenderShadows.Shadow> shadowPool = new ObjectPool(FBORenderShadows.Shadow::new, "FBORenderShadows.shadowPool");
   private final ArrayList<FBORenderShadows.Shadow> shadows = new ArrayList<>();
   private final Vector3f tempVector3f1 = new Vector3f();
   private final Vector3f tempVector3f2 = new Vector3f();
   private Texture dropShadow;

   public static FBORenderShadows getInstance() {
      if (instance == null) {
         instance = new FBORenderShadows();
      }

      return instance;
   }

   private FBORenderShadows() {
   }

   /** pzopt: devUnseenNoDrawCheck (mc-entcull), the shadows added so far this pass. */
   public int pzoptCount() { // pzopt
      return this.shadows.size(); // pzopt
   } // pzopt

   public void clear() {
      this.shadowPool.releaseAll(this.shadows);
      this.shadows.clear();
      if (pzopt.LoopAb.B418) this.pzoptEmptyLevels(true); // pzopt: loops=B418
      this.dropShadow = Texture.getSharedTexture("media/textures/NewShadow.png");
   }

   public void addShadow(float x, float y, float z, Vector3f forward, float w, float fm, float bm, float r, float g, float b, float a, boolean bAnimal) {
      if (this.dropShadow != null && this.dropShadow.isReady()) {
         if (!bAnimal) {
            w = Math.max(w, 0.65F);
            fm = Math.max(fm, 0.65F);
            bm = Math.max(bm, 0.65F);
         }

         Vector3f forwardN = this.tempVector3f1.set(forward);
         forwardN.normalize();
         Vector3f perp = forwardN.cross(0.0F, 0.0F, 1.0F, this.tempVector3f2);
         perp.x *= w;
         perp.y *= w;
         float fx = x + forward.x * fm;
         float fy = y + forward.y * fm;
         float bx = x - forward.x * bm;
         float by = y - forward.y * bm;
         float fx1 = fx - perp.x;
         float fx2 = fx + perp.x;
         float bx1 = bx - perp.x;
         float bx2 = bx + perp.x;
         float by1 = by - perp.y;
         float by2 = by + perp.y;
         float fy1 = fy - perp.y;
         float fy2 = fy + perp.y;
         float shadowAlpha = a;
         shadowAlpha *= (r + g + b) / 3.0F;
         shadowAlpha *= 0.66F;
         this.addShadow(x, y, z, fx1, fy1, fx2, fy2, bx2, by2, bx1, by1, r, g, b, shadowAlpha, this.dropShadow, false);
         if (DebugOptions.instance.isoSprite.dropShadowEdges.getValue()) {
            LineDrawer.addLine(fx1, fy1, z, fx2, fy2, z, 1, 1, 1, null);
            LineDrawer.addLine(fx2, fy2, z, bx2, by2, z, 1, 1, 1, null);
            LineDrawer.addLine(bx2, by2, z, bx1, by1, z, 1, 1, 1, null);
            LineDrawer.addLine(bx1, by1, z, fx1, fy1, z, 1, 1, 1, null);
         }
      }
   }

   public void addShadow(
      float ox,
      float oy,
      float oz,
      float x0,
      float y0,
      float x1,
      float y1,
      float x2,
      float y2,
      float x3,
      float y3,
      float r,
      float g,
      float b,
      float a,
      Texture texture,
      boolean bVehicle
   ) {
      a *= pzopt.CapsuleShadow.stockShadowScale(); // pzopt: sunShadows, the stock blob fades where the caster casts a real sun shadow (1 otherwise)
      if (!(a <= 0.0F)) {
         FBORenderShadows.Shadow shadow = (FBORenderShadows.Shadow)this.shadowPool.alloc();
         shadow.ox = ox;
         shadow.oy = oy;
         shadow.oz = oz;
         shadow.x0 = x0;
         shadow.y0 = y0;
         shadow.x1 = x1;
         shadow.y1 = y1;
         shadow.x2 = x2;
         shadow.y2 = y2;
         shadow.x3 = x3;
         shadow.y3 = y3;
         this.calculateSlopeAngles(shadow);
         float playerX = IsoCamera.frameState.camCharacterX;
         float playerY = IsoCamera.frameState.camCharacterY;
         float spriteShadowOffset = 5.0E-5F;
         float depthAdjust = ox + oy < playerX + playerY ? -1.4E-4F : -1.4999999E-4F;
         shadow.depth0 = IsoDepthHelper.getSquareDepthData(
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterX),
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterY),
                  x0,
                  y0,
                  this.calculateApparentZ(shadow, x0, y0, oz)
               )
               .depthStart
            + depthAdjust;
         shadow.depth1 = IsoDepthHelper.getSquareDepthData(
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterX),
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterY),
                  x1,
                  y1,
                  this.calculateApparentZ(shadow, x1, y1, oz)
               )
               .depthStart
            + depthAdjust;
         shadow.depth2 = IsoDepthHelper.getSquareDepthData(
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterX),
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterY),
                  x2,
                  y2,
                  this.calculateApparentZ(shadow, x2, y2, oz)
               )
               .depthStart
            + depthAdjust;
         shadow.depth3 = IsoDepthHelper.getSquareDepthData(
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterX),
                  PZMath.fastfloor(IsoCamera.frameState.camCharacterY),
                  x3,
                  y3,
                  this.calculateApparentZ(shadow, x3, y3, oz)
               )
               .depthStart
            + depthAdjust;
         shadow.r = r;
         shadow.g = g;
         shadow.b = b;
         shadow.a = a;
         shadow.texture = texture;
         shadow.vehicle = bVehicle;
         this.shadows.add(shadow);
      }
   }

   void calculateSlopeAngles(FBORenderShadows.Shadow shadow) {
      shadow.slopeAngleX = shadow.slopeAngleY = 0.0F;
      IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(shadow.ox, shadow.oy, shadow.oz);
      if (square != null) {
         IsoDirections dir = square.getSlopedSurfaceDirection();
         if (dir != null) {
            float heightMin = square.getSlopedSurfaceHeightMin();
            float heightMax = square.getSlopedSurfaceHeightMax();
            switch (dir) {
               case N:
                  shadow.slopeAngleX = Vector2.getDirection(1.0F, (heightMax - heightMin) * 2.44949F);
                  break;
               case S:
                  shadow.slopeAngleX = Vector2.getDirection(1.0F, (heightMin - heightMax) * 2.44949F);
                  break;
               case W:
                  shadow.slopeAngleY = Vector2.getDirection(1.0F, (heightMin - heightMax) * 2.44949F);
                  break;
               case E:
                  shadow.slopeAngleY = Vector2.getDirection(1.0F, (heightMax - heightMin) * 2.44949F);
            }
         }
      }
   }

   float calculateApparentZ(FBORenderShadows.Shadow shadow, float x, float y, float z) {
      if (shadow.slopeAngleX == 0.0F && shadow.slopeAngleY == 0.0F) {
         return z;
      }

      IsoGridSquare square = IsoWorld.instance.currentCell.getGridSquare(shadow.ox, shadow.oy, shadow.oz);
      float slopeHeightMin = square.getSlopedSurfaceHeightMin();
      float slopeHeightMax = square.getSlopedSurfaceHeightMax();
      float slopeDelta = slopeHeightMax - slopeHeightMin;
      float dx = (x - (square.x - 5)) % 10.0F;
      float dy = (y - (square.y - 5)) % 10.0F;

      float z2 = switch (square.getSlopedSurfaceDirection()) {
         case N -> PZMath.lerp(slopeHeightMin - 4.0F * slopeDelta, slopeHeightMax + 5.0F * slopeDelta, 1.0F - dy / 10.0F);
         case S -> PZMath.lerp(slopeHeightMin - 5.0F * slopeDelta, slopeHeightMax + 4.0F * slopeDelta, dy / 10.0F);
         case W -> PZMath.lerp(slopeHeightMin - 4.0F * slopeDelta, slopeHeightMax + 5.0F * slopeDelta, 1.0F - dx / 10.0F);
         case E -> PZMath.lerp(slopeHeightMin - 5.0F * slopeDelta, slopeHeightMax + 4.0F * slopeDelta, dx / 10.0F);
         default -> -1.0F;
      };
      return z2 == -1.0F ? z : PZMath.fastfloor(z) + z2;
   }

   // pzopt: loops=B418. The shadows added since the last level are laid out by their level in one walk, in the order they were
   // added, and a level takes its list. A level outside -32..31 is never drawn: such a shadow is dropped here instead of at the end. Game thread. // pzopt: loops=B418
   @SuppressWarnings("unchecked") // pzopt: loops=B418
   private final ArrayList<FBORenderShadows.Shadow>[] pzoptLevels = pzopt.LoopAb.B418 ? new ArrayList[64] : null; // pzopt: loops=B418
   private long pzoptFilled; // pzopt: loops=B418, the levels whose list is not empty
   private ArrayList<FBORenderShadows.Shadow> pzoptGame; // pzopt: devLoopCheck, the list the game would hold now

   private void pzoptTake(int z, ArrayList<FBORenderShadows.Shadow> to) { // pzopt: loops=B418
      ArrayList<FBORenderShadows.Shadow> all = this.shadows; // pzopt: loops=B418
      if (pzopt.LoopCheck.ON) { // pzopt: loops=B418
         if (this.pzoptGame == null) this.pzoptGame = new ArrayList<>(); // pzopt: loops=B418
         this.pzoptGame.addAll(all); // pzopt: loops=B418
      } // pzopt: loops=B418
      for (int i = 0, n = all.size(); i < n; i++) { // pzopt: loops=B418
         FBORenderShadows.Shadow shadow = all.get(i); // pzopt: loops=B418
         int level = PZMath.fastfloor(shadow.oz); // pzopt: loops=B418
         if (level >= -32 && level < 32) { // pzopt: loops=B418
            ArrayList<FBORenderShadows.Shadow> list = this.pzoptLevels[level + 32]; // pzopt: loops=B418
            if (list == null) this.pzoptLevels[level + 32] = list = new ArrayList<>(); // pzopt: loops=B418
            list.add(shadow); // pzopt: loops=B418
            this.pzoptFilled |= 1L << level + 32; // pzopt: loops=B418
         } // pzopt: loops=B418
      } // pzopt: loops=B418
      all.clear(); // pzopt: loops=B418
      if (z >= -32 && z < 32 && (this.pzoptFilled >>> z + 32 & 1L) != 0L) { // pzopt: loops=B418
         to.addAll(this.pzoptLevels[z + 32]); // pzopt: loops=B418
         this.pzoptLevels[z + 32].clear(); // pzopt: loops=B418
         this.pzoptFilled &= ~(1L << z + 32); // pzopt: loops=B418
      } // pzopt: loops=B418
      if (pzopt.LoopCheck.ON) { // pzopt: loops=B418
         ArrayList<FBORenderShadows.Shadow> game = new ArrayList<>(); // pzopt: loops=B418
         for (int i = 0; i < this.pzoptGame.size(); i++) { // pzopt: loops=B418
            if (PZMath.fastfloor(this.pzoptGame.get(i).oz) == z) { // pzopt: loops=B418
               game.add(this.pzoptGame.get(i)); // pzopt: loops=B418
               this.pzoptGame.remove(i--); // pzopt: loops=B418
            } // pzopt: loops=B418
         } // pzopt: loops=B418
         pzopt.LoopCheck.count(pzopt.LoopAb.I_B418, game.equals(to)); // pzopt: loops=B418
      } // pzopt: loops=B418
   } // pzopt: loops=B418

   private void pzoptEmptyLevels(boolean release) { // as the game's list at the same place: given back to the pool at the start of a frame, forgotten at its end // pzopt: loops=B418
      for (long m = this.pzoptFilled; m != 0L; m &= m - 1L) { // pzopt: loops=B418
         ArrayList<FBORenderShadows.Shadow> list = this.pzoptLevels[Long.numberOfTrailingZeros(m)]; // pzopt: loops=B418
         if (release) this.shadowPool.releaseAll(list); // pzopt: loops=B418
         list.clear(); // pzopt: loops=B418
      } // pzopt: loops=B418
      this.pzoptFilled = 0L; // pzopt: loops=B418
      if (this.pzoptGame != null) this.pzoptGame.clear(); // pzopt: loops=B418
   } // pzopt: loops=B418

   /** pzopt: loops=D1, what stays closes up in one pass. */
   private void pzoptOnePass(int z, FBORenderShadows.Drawer drawer) { // pzopt: loops=D1
      ArrayList<FBORenderShadows.Shadow> pzoptTaken = null, pzoptLeft = null; // pzopt: devLoopCheck, loops=D1: what the game's walk takes and leaves
      if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck
         pzoptTaken = new ArrayList<>(); // pzopt: devLoopCheck
         pzoptLeft = new ArrayList<>(this.shadows); // pzopt: devLoopCheck
         for (int i = 0; i < pzoptLeft.size(); i++) { // pzopt: devLoopCheck
            if (PZMath.fastfloor(pzoptLeft.get(i).oz) == z) { // pzopt: devLoopCheck
               pzoptTaken.add(pzoptLeft.get(i)); // pzopt: devLoopCheck
               pzoptLeft.remove(i--); // pzopt: devLoopCheck
            } // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
      } // pzopt: devLoopCheck
      { // pzopt: loops=D1
         ArrayList<FBORenderShadows.Shadow> all = this.shadows; // what stays closes up in one pass, both lists in the old order // pzopt: loops=D1
         int n = all.size(); // pzopt: loops=D1
         int w = 0; // pzopt: loops=D1
         for (int i = 0; i < n; i++) { // pzopt: loops=D1
            FBORenderShadows.Shadow shadow = all.get(i); // pzopt: loops=D1
            if (PZMath.fastfloor(shadow.oz) == z) { // pzopt: loops=D1
               drawer.shadows.add(shadow); // pzopt: loops=D1
            } else { // pzopt: loops=D1
               if (w != i) all.set(w, shadow); // pzopt: loops=D1
               w++; // pzopt: loops=D1
            } // pzopt: loops=D1
         } // pzopt: loops=D1
         if (w < n) all.subList(w, n).clear(); // pzopt: loops=D1
         if (pzoptTaken != null) pzopt.LoopCheck.count(pzopt.LoopAb.I_D1, pzoptTaken.equals(drawer.shadows) && pzoptLeft.equals(all)); // pzopt: devLoopCheck
      } // pzopt: loops=D1
   } // pzopt: loops=D1

   public void renderMain(int z) {
      FBORenderShadows.Drawer drawer = (FBORenderShadows.Drawer)this.drawerPool.alloc();
      drawer.shadows.clear();

      boolean pzoptByLevel = pzopt.LoopAb.on(pzopt.LoopAb.I_B418); // pzopt: loops=B418
      if (pzoptByLevel) this.pzoptTake(z, drawer.shadows); // pzopt: loops=B418
      boolean pzoptOnce = !pzoptByLevel && pzopt.LoopAb.on(pzopt.LoopAb.I_D1); // pzopt: loops=D1
      if (pzoptOnce) this.pzoptOnePass(z, drawer); // pzopt: loops=D1
      for (int i = 0; !pzoptByLevel && !pzoptOnce && i < this.shadows.size(); i++) { // pzopt: loops=D1
         FBORenderShadows.Shadow shadow = this.shadows.get(i);
         if (PZMath.fastfloor(shadow.oz) == z) {
            drawer.shadows.add(shadow);
            this.shadows.remove(i--);
         }
      }

      if (drawer.shadows.isEmpty()) {
         this.drawerPool.release(drawer);
      } else {
         SpriteRenderer.instance.drawGeneric(drawer);
      }
   }

   public void endRender() {
      this.shadows.clear();
      if (pzopt.LoopAb.B418) this.pzoptEmptyLevels(false); // pzopt: loops=B418
   }

   private void render(ArrayList<FBORenderShadows.Shadow> shadows) {
      SpriteRenderState renderState = SpriteRenderer.instance.getRenderingState();
      PlayerCamera camera = renderState.playerCamera[renderState.playerIndex];
      float rcx = camera.rightClickX;
      float rcy = camera.rightClickY;
      float tox = camera.getTOffX();
      float toy = camera.getTOffY();
      float defx = camera.deferedX;
      float defy = camera.deferedY;
      float playerX = (Float)Core.getInstance().floatParamMap.get(0);
      float playerY = (Float)Core.getInstance().floatParamMap.get(1);
      float playerZ = (Float)Core.getInstance().floatParamMap.get(2);
      float cx = playerX - camera.XToIso(-tox - rcx, -toy - rcy, 0.0F);
      float cy = playerY - camera.YToIso(-tox - rcx, -toy - rcy, 0.0F);
      cx += defx;
      cy += defy;
      double screenWidth = camera.offscreenWidth / 1920.0F;
      double screenHeight = camera.offscreenHeight / 1920.0F;
      Matrix4f projection = Core.getInstance().projectionMatrixStack.alloc();
      projection.setOrtho(-((float)screenWidth) / 2.0F, (float)screenWidth / 2.0F, -((float)screenHeight) / 2.0F, (float)screenHeight / 2.0F, -10.0F, 10.0F);
      Core.getInstance().projectionMatrixStack.push(projection);
      VBORenderer vbor = VBORenderer.getInstance();
      GL11.glEnable(2929);
      GL11.glDepthFunc(515);
      GL11.glDepthMask(false);
      IndieGL.glDefaultBlendFuncA();
      boolean pzoptBase = pzopt.LoopAb.on(pzopt.LoopAb.I_D1); // the part of the matrix that all shadows share, made once // pzopt: loops=D1
      boolean pzoptRun = pzopt.LoopAb.on(pzopt.LoopAb.I_X5); // corners placed here, one draw for all shadows of a texture // pzopt: loops=D1
      Matrix4f pzoptShared = this.pzoptShared; // pzopt: loops=D1
      if (pzoptBase || pzoptRun) { // pzopt: loops=D1
         pzoptShared.scaling(Core.scale); // pzopt: loops=D1
         pzoptShared.scale(1.0F); // pzopt: loops=D1
         pzoptShared.rotate((float) (Math.PI / 6), 1.0F, 0.0F, 0.0F); // pzopt: loops=D1
         pzoptShared.rotate((float) (Math.PI * 3.0 / 4.0), 0.0F, 1.0F, 0.0F); // pzopt: loops=D1
      } // pzopt: loops=D1
      if (pzoptRun) { // pzopt: loops=D1
         this.pzoptRenderRuns(shadows, pzoptShared, cx, cy, playerZ); // pzopt: loops=D1
      } // pzopt: loops=D1

      for (int i = 0; !pzoptRun && i < shadows.size(); i++) { // pzopt: loops=X5
         FBORenderShadows.Shadow shadow = shadows.get(i);
         float u0 = 0.0F;
         float v0 = 0.0F;
         float u1 = 1.0F;
         float v1 = 0.0F;
         float u2 = 1.0F;
         float v2 = 1.0F;
         float u3 = 0.0F;
         float v3 = 1.0F;
         Matrix4f modelView = Core.getInstance().modelViewMatrixStack.alloc();
         if (pzoptBase) { // pzopt: loops=D1
            modelView.set(pzoptShared); // pzopt: loops=D1
            if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck
               Matrix4f whole = new Matrix4f().scaling(Core.scale); // pzopt: devLoopCheck
               whole.scale(1.0F); // pzopt: devLoopCheck
               whole.rotate((float) (Math.PI / 6), 1.0F, 0.0F, 0.0F); // pzopt: devLoopCheck
               whole.rotate((float) (Math.PI * 3.0 / 4.0), 0.0F, 1.0F, 0.0F); // pzopt: devLoopCheck
               pzopt.LoopCheck.count(pzopt.LoopAb.I_D1, whole.equals(modelView) && whole.properties() == modelView.properties()); // pzopt: devLoopCheck
            } // pzopt: devLoopCheck
         } else { // pzopt: loops=D1
         modelView.scaling(Core.scale);
         modelView.scale(1.0F);
         modelView.rotate((float) (Math.PI / 6), 1.0F, 0.0F, 0.0F);
         modelView.rotate((float) (Math.PI * 3.0 / 4.0), 0.0F, 1.0F, 0.0F);
         } // pzopt: loops=D1
         double difX = shadow.ox - cx;
         double difY = shadow.oy - cy;
         double difZ = (shadow.oz - playerZ) * 2.44949F;
         modelView.translate(-((float)difX), (float)difZ, -((float)difY));
         modelView.scale(-1.0F, 1.0F, -1.0F);
         modelView.translate(0.0F, -0.71999997F, 0.0F);
         if (shadow.slopeAngleX != 0.0F) {
            modelView.rotate(shadow.slopeAngleX, 1.0F, 0.0F, 0.0F);
         }

         if (shadow.slopeAngleY != 0.0F) {
            modelView.rotate(shadow.slopeAngleY, 0.0F, 0.0F, 1.0F);
         }

         vbor.cmdPushAndLoadMatrix(5888, modelView);
         if (pzoptBase) { // pzopt: loops=D1, the depth asked for below is never used
            Core.getInstance().modelViewMatrixStack.release(modelView); // pzopt: loops=D1
         } else { // pzopt: loops=D1
         Core.getInstance().modelViewMatrixStack.push(modelView);
         float depthBufferValue = VertexBufferObject.getDepthValueAt(0.0F, 0.0F, 0.0F);
         Core.getInstance().modelViewMatrixStack.pop();
         } // pzopt: loops=D1
         vbor.startRun(VBORenderer.getInstance().formatPositionColorUvDepth);
         vbor.setMode(7);
         vbor.setTextureID(shadow.texture.getTextureId());
         vbor.setDepthTest(true);
         vbor.addQuadDepth(
            shadow.x0 - shadow.ox,
            0.0F,
            shadow.y0 - shadow.oy,
            0.0F,
            0.0F,
            shadow.depth0,
            shadow.x1 - shadow.ox,
            0.0F,
            shadow.y1 - shadow.oy,
            1.0F,
            0.0F,
            shadow.depth1,
            shadow.x2 - shadow.ox,
            0.0F,
            shadow.y2 - shadow.oy,
            1.0F,
            1.0F,
            shadow.depth2,
            shadow.x3 - shadow.ox,
            0.0F,
            shadow.y3 - shadow.oy,
            0.0F,
            1.0F,
            shadow.depth3,
            shadow.r,
            shadow.g,
            shadow.b,
            shadow.a
         );
         vbor.endRun();
         vbor.cmdPopMatrix(5888);
      }

      vbor.flush();
      Core.getInstance().projectionMatrixStack.pop();
      GLStateRenderThread.restore();
   }

   private final Matrix4f pzoptShared = pzopt.LoopAb.D1 ? new Matrix4f() : null; // pzopt: loops=D1, render thread
   private final Matrix4f pzoptOne = pzopt.LoopAb.X5 ? new Matrix4f() : null; // pzopt: loops=X5
   private final Matrix4f pzoptPlace = pzopt.LoopAb.X5 ? new Matrix4f() : null; // pzopt: loops=X5
   private final Vector3f[] pzoptCorners = pzopt.LoopAb.X5 ? new Vector3f[] {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()} : null; // pzopt: loops=X5

   /** pzopt: devLoopCheck, loops=X5: how many pixels the corner p is off the product worked out in double. */
   public static double pzoptOff(Matrix4f m, float x, float z, Vector3f p) { // pzopt: devLoopCheck
      double wx = (double)m.m00() * x + (double)m.m20() * z + m.m30(); // pzopt: devLoopCheck
      double wy = (double)m.m01() * x + (double)m.m21() * z + m.m31(); // pzopt: devLoopCheck
      return Math.max(Math.abs(wx - p.x), Math.abs(wy - p.y)) * 1920.0; // pzopt: devLoopCheck
   } // pzopt: devLoopCheck

   /** pzopt: loops=X5, the same quads in the same order with the corners multiplied here: one matrix and one draw for each stretch of one texture. */
   private void pzoptRenderRuns(ArrayList<FBORenderShadows.Shadow> shadows, Matrix4f shared, float cx, float cy, float playerZ) { // pzopt: loops=X5
      VBORenderer vbor = VBORenderer.getInstance(); // pzopt: loops=X5
      vbor.cmdPushAndLoadMatrix(5888, this.pzoptOne); // pzopt: loops=X5
      Matrix4f m = this.pzoptPlace; // pzopt: loops=X5
      Vector3f p0 = this.pzoptCorners[0], p1 = this.pzoptCorners[1], p2 = this.pzoptCorners[2], p3 = this.pzoptCorners[3]; // pzopt: loops=X5
      Texture texture = null; // pzopt: loops=X5
      for (int i = 0, n = shadows.size(); i < n; i++) { // pzopt: loops=X5
         FBORenderShadows.Shadow s = shadows.get(i); // pzopt: loops=X5
         double difX = s.ox - cx; // pzopt: loops=X5
         double difY = s.oy - cy; // pzopt: loops=X5
         double difZ = (s.oz - playerZ) * 2.44949F; // pzopt: loops=X5
         m.set(shared); // pzopt: loops=X5
         m.translate(-((float)difX), (float)difZ, -((float)difY)); // pzopt: loops=X5
         m.scale(-1.0F, 1.0F, -1.0F); // pzopt: loops=X5
         m.translate(0.0F, -0.71999997F, 0.0F); // pzopt: loops=X5
         if (s.slopeAngleX != 0.0F) m.rotate(s.slopeAngleX, 1.0F, 0.0F, 0.0F); // pzopt: loops=X5
         if (s.slopeAngleY != 0.0F) m.rotate(s.slopeAngleY, 0.0F, 0.0F, 1.0F); // pzopt: loops=X5
         m.transformPosition(s.x0 - s.ox, 0.0F, s.y0 - s.oy, p0); // pzopt: loops=X5
         m.transformPosition(s.x1 - s.ox, 0.0F, s.y1 - s.oy, p1); // pzopt: loops=X5
         m.transformPosition(s.x2 - s.ox, 0.0F, s.y2 - s.oy, p2); // pzopt: loops=X5
         m.transformPosition(s.x3 - s.ox, 0.0F, s.y3 - s.oy, p3); // pzopt: loops=X5
         if (pzopt.LoopCheck.ON) { // pzopt: devLoopCheck, against the shader's product of the same matrix in double (1,920 pixels to a unit at any size)
            double most = Math.max(Math.max(pzoptOff(m, s.x0 - s.ox, s.y0 - s.oy, p0), pzoptOff(m, s.x1 - s.ox, s.y1 - s.oy, p1)), // pzopt: devLoopCheck
               Math.max(pzoptOff(m, s.x2 - s.ox, s.y2 - s.oy, p2), pzoptOff(m, s.x3 - s.ox, s.y3 - s.oy, p3))); // pzopt: devLoopCheck
            pzopt.LoopCheck.close(pzopt.LoopAb.I_X5, most, 0.01); // pzopt: devLoopCheck
         } // pzopt: devLoopCheck
         if (s.texture != texture) { // pzopt: loops=X5
            if (texture != null) vbor.endRun(); // pzopt: loops=X5
            texture = s.texture; // pzopt: loops=X5
            vbor.startRun(vbor.formatPositionColorUvDepth); // pzopt: loops=X5
            vbor.setMode(7); // pzopt: loops=X5
            vbor.setTextureID(texture.getTextureId()); // pzopt: loops=X5
            vbor.setDepthTest(true); // pzopt: loops=X5
         } // pzopt: loops=X5
         vbor.addQuadDepth(p0.x, p0.y, p0.z, 0.0F, 0.0F, s.depth0, p1.x, p1.y, p1.z, 1.0F, 0.0F, s.depth1, p2.x, p2.y, p2.z, 1.0F, 1.0F, s.depth2, // pzopt: loops=X5
            p3.x, p3.y, p3.z, 0.0F, 1.0F, s.depth3, s.r, s.g, s.b, s.a); // pzopt: loops=X5
      } // pzopt: loops=X5
      if (texture != null) vbor.endRun(); // pzopt: loops=X5
      vbor.cmdPopMatrix(5888); // pzopt: loops=X5
   } // pzopt: loops=X5

   static final class Drawer extends GenericDrawer {
      private final ArrayList<FBORenderShadows.Shadow> shadows = new ArrayList<>();

      public void render() {
         FBORenderShadows.getInstance().render(this.shadows);
      }

      public void postRender() {
         FBORenderShadows.instance.shadowPool.releaseAll(this.shadows);
         this.shadows.clear();
         FBORenderShadows.instance.drawerPool.release(this);
      }
   }

   static final class Shadow {
      float ox;
      float oy;
      float oz;
      float x0;
      float y0;
      float x1;
      float y1;
      float x2;
      float y2;
      float x3;
      float y3;
      float slopeAngleX;
      float slopeAngleY;
      float depth0;
      float depth1;
      float depth2;
      float depth3;
      float r;
      float g;
      float b;
      float a;
      Texture texture;
      boolean vehicle;
   }

   /** pzopt: B417, slope and player square asked once a shadow, not once a corner. */
   public void pzoptBr417_addShadow( // pzopt
      float ox, // pzopt
      float oy, // pzopt
      float oz, // pzopt
      float x0, // pzopt
      float y0, // pzopt
      float x1, // pzopt
      float y1, // pzopt
      float x2, // pzopt
      float y2, // pzopt
      float x3, // pzopt
      float y3, // pzopt
      float r, // pzopt
      float g, // pzopt
      float b, // pzopt
      float a, // pzopt
      Texture texture, // pzopt
      boolean bVehicle // pzopt
   ) { // pzopt
      a *= pzopt.CapsuleShadow.stockShadowScale(); // pzopt: sunShadows, the stock blob fades where the caster casts a real sun shadow (1 otherwise)
      if (!(a <= 0.0F)) { // pzopt
         FBORenderShadows.Shadow shadow = (FBORenderShadows.Shadow)this.shadowPool.alloc(); // pzopt
         shadow.ox = ox; // pzopt
         shadow.oy = oy; // pzopt
         shadow.oz = oz; // pzopt
         shadow.x0 = x0; // pzopt
         shadow.y0 = y0; // pzopt
         shadow.x1 = x1; // pzopt
         shadow.y1 = y1; // pzopt
         shadow.x2 = x2; // pzopt
         shadow.y2 = y2; // pzopt
         shadow.x3 = x3; // pzopt
         shadow.y3 = y3; // pzopt
         this.calculateSlopeAngles(shadow); // pzopt
      boolean pzoptFlat = shadow.slopeAngleX == 0.0F && shadow.slopeAngleY == 0.0F; // pzopt: asked once, not per corner
      int pzoptX = PZMath.fastfloor(IsoCamera.frameState.camCharacterX), pzoptY = PZMath.fastfloor(IsoCamera.frameState.camCharacterY); // pzopt
         float playerX = IsoCamera.frameState.camCharacterX; // pzopt
         float playerY = IsoCamera.frameState.camCharacterY; // pzopt
         float spriteShadowOffset = 5.0E-5F; // pzopt
         float depthAdjust = ox + oy < playerX + playerY ? -1.4E-4F : -1.4999999E-4F; // pzopt
         shadow.depth0 = IsoDepthHelper.getSquareDepthData( // pzopt
                  pzoptX, // pzopt
                  pzoptY, // pzopt
                  x0, // pzopt
                  y0, // pzopt
                  pzoptFlat ? oz : this.calculateApparentZ(shadow, x0, y0, oz) // pzopt
               ) // pzopt
               .depthStart // pzopt
            + depthAdjust; // pzopt
         shadow.depth1 = IsoDepthHelper.getSquareDepthData( // pzopt
                  pzoptX, // pzopt
                  pzoptY, // pzopt
                  x1, // pzopt
                  y1, // pzopt
                  pzoptFlat ? oz : this.calculateApparentZ(shadow, x1, y1, oz) // pzopt
               ) // pzopt
               .depthStart // pzopt
            + depthAdjust; // pzopt
         shadow.depth2 = IsoDepthHelper.getSquareDepthData( // pzopt
                  pzoptX, // pzopt
                  pzoptY, // pzopt
                  x2, // pzopt
                  y2, // pzopt
                  pzoptFlat ? oz : this.calculateApparentZ(shadow, x2, y2, oz) // pzopt
               ) // pzopt
               .depthStart // pzopt
            + depthAdjust; // pzopt
         shadow.depth3 = IsoDepthHelper.getSquareDepthData( // pzopt
                  pzoptX, // pzopt
                  pzoptY, // pzopt
                  x3, // pzopt
                  y3, // pzopt
                  pzoptFlat ? oz : this.calculateApparentZ(shadow, x3, y3, oz) // pzopt
               ) // pzopt
               .depthStart // pzopt
            + depthAdjust; // pzopt
         shadow.r = r; // pzopt
         shadow.g = g; // pzopt
         shadow.b = b; // pzopt
         shadow.a = a; // pzopt
         shadow.texture = texture; // pzopt
         shadow.vehicle = bVehicle; // pzopt
         this.shadows.add(shadow); // pzopt
      } // pzopt
   } // pzopt

   public void pzoptBr417c_addShadow(float ox, float oy, float oz, float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, float r, float g, float b, float a, Texture texture, boolean bVehicle) { // pzopt: check, the four depths of the shadow the game adds against ours
      int before = this.shadows.size(); // pzopt
      this.pzoptBr417_addShadow(ox, oy, oz, x0, y0, x1, y1, x2, y2, x3, y3, r, g, b, a, texture, bVehicle); // pzopt
      boolean added = this.shadows.size() > before; // pzopt
      FBORenderShadows.Shadow s = added ? this.shadows.remove(before) : null; // pzopt
      float d0 = added ? s.depth0 : 0.0F, d1 = added ? s.depth1 : 0.0F, d2 = added ? s.depth2 : 0.0F, d3 = added ? s.depth3 : 0.0F; // pzopt
      if (added) { // pzopt
         this.shadowPool.release(s); // pzopt
      } // pzopt
      this.pzoptStock_addShadow(ox, oy, oz, x0, y0, x1, y1, x2, y2, x3, y3, r, g, b, a, texture, bVehicle); // pzopt
      boolean same = this.shadows.size() > before == added; // pzopt
      if (same && added) { // pzopt
         s = this.shadows.get(before); // pzopt
         same = s.depth0 == d0 && s.depth1 == d1 && s.depth2 == d2 && s.depth3 == d3; // pzopt
      } // pzopt
      pzopt.Br.check(417, same, true); // pzopt
   } // pzopt

   public void pzoptStock_addShadow(float ox, float oy, float oz, float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, float r, float g, float b, float a, Texture texture, boolean bVehicle) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
