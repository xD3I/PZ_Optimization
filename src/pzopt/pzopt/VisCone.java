package pzopt;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GLCapabilities;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.rendering.RenderTarget;
import zombie.core.textures.Texture;
import zombie.iso.IsoCamera;

/**
 * The vision cone pass's GPU work ({@code visConeFast}, 2026-12-21, the gpu-vispoly pass).
 *
 * <p>The stock pass ({@code VisibilityPolygon2.Drawer.renderNew}) has three steps: (1) every wall, window and sight-blocking
 * square in the cone casts a shadow quad fan out to the chunk map's radius, all drawn into a half-resolution vision texture
 * (RGBA8 + DEPTH16) by a shader that writes {@code gl_FragDepth} = the floor's depth at the player's level; on the 120 km/h
 * drive that is 900-8,300 overlapping triangles a frame, each covering a large part of the texture, and the late depth
 * test shades every layer (228 us a frame of 392 on the RTX 4090 at 5K); (2) the 25-tap edge blur (pzopt.VisBlur's reduce);
 * (3) a full-screen pass at the world buffer's resolution that writes {@code gl_FragDepth} from the vision depth texture
 * and blends the darkening.
 *
 * <p>The vision depth is the same plane wherever a shadow covers a texel: {@code IsoDepthHelper.getSquareDepthData} is
 * linear in x + y (chunk step 8 x 0.00144335 = square step 0.023094 / 16), the screen projection is affine, so every
 * shadow triangle interpolates one plane. Here:
 * <ul>
 * <li>(1) the shadows are drawn at one constant depth with GL_LESS and no {@code gl_FragDepth}: the first triangle that
 * covers a pixel writes it, every later layer fails the early depth test, whole tiles at once once covered. Only the
 * coverage (alpha) is kept; the colour's red channel, which only fed an unused variable of the stock blur shader, is 1.
 * <li>(3) the screen pass computes the vision depth itself: covered texel (alpha) -> the plane at that texel's centre,
 * clamped and rounded to 16 bits as the DEPTH16 attachment stored it; uncovered -> 1.0 (the clear). It declares
 * {@code depth_greater} and the full-screen quad carries a lower bound of that depth (the plane minus half a texel's step),
 * so the depth test rejects the pixels in front of the floor plane (walls, trees, roofs, people) before shading.
 * </ul>
 * The blur arithmetic and the blend are the stock shader's. One player only (split screen keeps the stock pass), and only
 * while the remembered-places pass is off (it reads the vision depth texture).
 */
public final class VisCone {
   public static final boolean ON = Config.VIS_CONE_FAST && Overrides.enabled();
   private static long frames, tris, maxTris;
   private static long lastLogNs;
   private static boolean broken;
   private static int polyProgram, polyMvp;
   private static int screenProgram;
   private static int[] su;
   private static boolean conservative;
   public static long fastPolys, fastScreens;
   /** Render thread: whether the last vision pass drew the fast way (devCapture stamps it with devVisConeAlternate). */
   public static volatile boolean renderedFast;
   private static final Matrix4f mvp = new Matrix4f();
   private static final Vector4f v4 = new Vector4f();
   /** depth = plane[0] * u + plane[1] * v + plane[2] at the vision framebuffer's window coordinates (u, v). */
   private static final float[] plane = new float[3];
   private static boolean planeValid;

   private VisCone() {
   }

   // ------------------------------------------------------------------------------------------------ mode / sections

   /** Game thread: whether this frame takes the fast path (devVisConeAlternate flips it every N frames). */
   public static boolean frameFast() {
      if (Config.DEV_VIS_CONE_ALTERNATE > 0) {
         return Overrides.enabled() && !broken && (IsoCamera.frameState.frameCount / Config.DEV_VIS_CONE_ALTERNATE & 1) == 0;
      }
      return ON && !broken;
   }

   /** GPU section names: with devVisConeAlternate the fast and the stock frames are timed apart. */
   public static String section(String name) {
      if (Config.DEV_VIS_CONE_ALTERNATE <= 0) {
         return name;
      }
      return frameFast() ? name + ".fast" : name + ".stock";
   }

   private static boolean usable() {
      return !broken && !CoreGl.legacyMac() && zombie.characters.IsoPlayer.numPlayers == 1 && (!memory() || MEMORY && !tilesBroken);
   }

   // visConeMemory: the remembered places (Darkness.memoryPass) from the coverage target, the compute pass's sums and its tiles
   private static final boolean MEMORY = Config.VIS_CONE_MEMORY && Config.VIS_CONE_TILES;

   private static boolean memory() {
      return Darkness.memoryOn && Darkness.memoryEnabled();
   }

   /** Render thread, Darkness.memoryPass: 0 the vision texture holds the shadows, 1 the tiles do, 2 nothing can be read this frame (a resize): no darkening. */
   static int memoryTiles() {
      return !ownTarget ? 0 : tilesThisFrame && planeValid ? 1 : 2;
   }

   /** Render thread: the remembered look over the tiles that hold a covered texel; {@code program} from {@link #memoryProgram}, in use. */
   static void memoryDraw(int[] u, float screenW, float screenH, float originX, float originY, float displayW, float displayH, int dw, int dh) {
      GL20.glUniform2f(u[0], screenW, screenH);
      GL20.glUniform2f(u[1], originX, originY);
      GL20.glUniform2f(u[2], displayW, displayH);
      GL20.glUniform2f(u[3], dw, dh);
      GL20.glUniform4f(u[4], plane[0], plane[1], plane[2], 0.5F * (Math.abs(plane[0]) + Math.abs(plane[1])) + 1.0F / 65535.0F + 4.0e-6F);
      GL20.glUniform4f(u[5], originX, originY, screenW, screenH);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, tileBuf);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, tileBuf);
      GL30.glBindVertexArray(emptyVao);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glEnable(GL32.GL_DEPTH_CLAMP);
      GL40.glDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 0L);
      GL11.glDisable(GL32.GL_DEPTH_CLAMP);
      GL30.glBindVertexArray(0);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
   }

   static void memoryDone() {
      planeValid = tilesThisFrame = ownTarget = skipScreen = false;
   }

   /** The packed sums on texture unit {@code unit}. */
   static void bindSums(int unit) {
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, packedTex);
   }

   static int memoryProgram(String frag) {
      initConservative();
      return link(TILE_VERT, memoryFrag(frag, conservative));
   }

   /** {@code body}: from the soft share {@code pixel} to the colour (Darkness). */
   static String memoryFrag(String body, boolean conservativeDepth) {
      return String.join("\n",
         "#version 430",
         conservativeDepth ? "layout (depth_greater) out float gl_FragDepth;" : "",
         "uniform vec2 screenSize;",
         "uniform vec2 displayOrigin;",
         "uniform vec2 displaySize;",
         "uniform vec2 depthSize;",
         "uniform usampler2D packedSums; // 4 x the 25-tap sum, bit 7 = covered",
         "uniform vec4 plane;",
         "out vec4 colour;",
         body,
         "void main() {",
         "  ivec2 t = ivec2(floor((gl_FragCoord.xy - displayOrigin.xy) / displaySize * depthSize));",
         "  if (texelFetch(packedSums, t, 0).r < 128u) discard; // (the vision depth is the clear there: behind everything)",
         "  float a = share(gl_FragCoord.xy / screenSize);",
         "  if (a <= 0.002) discard;",
         "  gl_FragDepth = floor(clamp(dot(plane.xy, vec2(t) + 0.5) + plane.z, 0.0, 1.0) * 65535.0 + 0.5) / 65535.0;",
         "  colour = vec4(look(), a);",
         "}",
         "");
   }

   // ------------------------------------------------------------------------------------------------ (1) shadow polygons

   static final String POLY_VERT = String.join("\n",
      "#version 330",
      "layout (location = 0) in vec3 aPosition;",
      "uniform mat4 ModelViewProjection;",
      "void main() {",
      "  vec4 p = ModelViewProjection * vec4(aPosition, 1.0);",
      "  gl_Position = vec4(p.xy, 0.0, p.w); // one depth for every shadow: GL_LESS keeps the first layer, the rest fail early",
      "}",
      "");

   static final String POLY_FRAG = String.join("\n",
      "#version 330",
      "out vec4 colour;",
      "void main() {",
      "  colour = vec4(1.0);",
      "}",
      "");

   /**
    * Render thread, in renderPolygons after the vision framebuffer is bound and cleared: starts the fast shadow program
    * and solves the vision depth plane from three floor points of the polygon's own transform ({@code cx, cy} its screen
    * coordinates, {@code d} the depth the stock shader would write there). False = draw the stock way.
    */
   public static boolean polygonsBegin(boolean frameFast, float[] cx, float[] cy, float[] d, int fboW, int fboH) {
      if (!frameFast || !usable() || !VisBlur.ON || memory() && !tilesOk) { // the screen pass needs the reduce pass's sums, the remembered places the tiles
         return false;
      }
      try {
         if (polyProgram == 0) {
            polyProgram = link(POLY_VERT, POLY_FRAG);
            if (polyProgram == 0) {
               broken = true;
               return false;
            }
            polyMvp = GL20.glGetUniformLocation(polyProgram, "ModelViewProjection");
            Log.info("visConeFast: vision-cone shadows at one depth (early depth test), screen pass with the vision depth plane");
         }
         Core core = Core.getInstance();
         if (core.modelViewMatrixStack.isEmpty()) {
            mvp.identity();
         } else {
            mvp.set(core.projectionMatrixStack.peek()).mul(core.modelViewMatrixStack.peek());
         }
         // the plane through the three points in the framebuffer's window coordinates
         double[] u = new double[3], v = new double[3];
         for (int i = 0; i < 3; i++) {
            v4.set(cx[i], cy[i], 0.0F, 1.0F);
            mvp.transform(v4);
            u[i] = (v4.x / v4.w * 0.5 + 0.5) * fboW;
            v[i] = (v4.y / v4.w * 0.5 + 0.5) * fboH;
         }
         double u1 = u[1] - u[0], v1 = v[1] - v[0], d1 = d[1] - d[0];
         double u2 = u[2] - u[0], v2 = v[2] - v[0], d2 = d[2] - d[0];
         double det = u1 * v2 - u2 * v1;
         if (Math.abs(det) < 1e-9) {
            return false;
         }
         double a = (d1 * v2 - d2 * v1) / det;
         double b = (u1 * d2 - u2 * d1) / det;
         plane[0] = (float)a;
         plane[1] = (float)b;
         plane[2] = (float)(d[0] - a * u[0] - b * v[0]);
         planeValid = true;
         GL20.glUseProgram(polyProgram);
         try (org.lwjgl.system.MemoryStack stack = org.lwjgl.system.MemoryStack.stackPush()) {
            GL20.glUniformMatrix4fv(polyMvp, false, mvp.get(stack.mallocFloat(16)));
         }
         GL11.glDepthFunc(GL11.GL_LESS);
         ownTarget = Config.VIS_CONE_TILES && tilesOk && !tilesBroken && bindOwnTarget(fboW, fboH); // (tilesBroken: nothing reads the own target; the screen kept the first frame's cone, every Mac until 2026-12-28)
         if (!ownTarget && memory()) {
            polygonsEnd();
            planeValid = false;
            return false;
         }
         fastPolys++;
         return true;
      } catch (Throwable t) {
         broken = true;
         Log.warn("visConeFast: shadow pass failed, stock from now on: " + t);
         GL20.glUseProgram(0);
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         return false;
      }
   }

   private static int covFbo, covTex, covColor, covW, covH, covPrevFbo;
   private static boolean ownTarget, tilesOk, skipScreen;

   /** Render thread: whether this frame's shadows went into visConeTiles' own coverage framebuffer (not the vision texture). */
   public static boolean ownTarget() {
      return ownTarget;
   }

   /**
    * The shadows' own target on a tile frame: a depth-only framebuffer, one DEPTH16 texture the vision texture's logical size
    * (the stock vision texture is RGBA8 + a DEPTH16 texture of the power-of-two size, 4096 x 2048 at 5K: every clear and the read
    * after the draw touched three times the texels, four bytes each). The shadows are drawn at one depth (window depth 0.5) over
    * the 1.0 clear, so the depth itself is the coverage: no colour target to clear or write (an R8 colour target beside a
    * DEPTH16 renderbuffer cost more to clear than stock's bigger clear, 15.8 vs 9.7 us). Bound like a TextureFBO (lastID).
    */
   private static boolean bindOwnTarget(int w, int h) {
      try {
         if (covFbo == 0 || covW != w || covH != h) {
            if (covFbo != 0) {
               GL30.glDeleteFramebuffers(covFbo);
               GL11.glDeleteTextures(covTex);
               if (covColor != 0) GL11.glDeleteTextures(covColor);
               covColor = 0;
            }
            covTex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, covTex);
            GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL14.GL_DEPTH_COMPONENT16, w, h);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE); // texelFetch reads the depth value
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            Texture.lastTextureID = 0;
            covFbo = GL30.glGenFramebuffers();
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, covFbo);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, covTex, 0);
            if (Config.DEV_VIS_CONE_COLOR_COV) { // dev: the coverage in an R8 colour attachment, the depth only tested
               covColor = GL11.glGenTextures();
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, covColor);
               GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R8, w, h);
               GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
               GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
               Texture.lastTextureID = 0;
               GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, covColor, 0);
            } else {
               GL11.glDrawBuffer(GL11.GL_NONE);
               GL11.glReadBuffer(GL11.GL_NONE);
            }
            int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, zombie.core.textures.TextureFBO.lastID);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
               tilesBroken = true;
               Log.warn("visConeTiles: coverage framebuffer incomplete (" + status + "); the vision texture");
               return false;
            }
            covW = w;
            covH = h;
         }
         covPrevFbo = zombie.core.textures.TextureFBO.lastID;
         GpuSections.markNow("vp.clear", false);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, covFbo);
         zombie.core.textures.TextureFBO.lastID = covFbo;
         GL11.glClearDepth(1.0);
         if (covColor != 0) {
            GL11.glClearColor(0F, 0F, 0F, 0F);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GL11.glClearColor(0F, 0F, 0F, 1F);
         } else {
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
         }
         GpuSections.markNow("vp.clear", true);
         return true;
      } catch (Throwable t) {
         tilesBroken = true;
         Log.warn("visConeTiles: coverage framebuffer failed: " + t);
         return false;
      }
   }

   /** Render thread, after the shadow draws into the own target: the framebuffer before it back. */
   public static void ownTargetEnd() {
      zombie.core.textures.TextureFBO.lastID = covPrevFbo;
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, covPrevFbo);
   }

   /** Render thread, after the shadow draws of a {@link #polygonsBegin} that returned true. */
   public static void polygonsEnd() {
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL20.glUseProgram(0);
      zombie.core.ShaderHelper.forgetCurrentlyBound();
   }

   // ------------------------------------------------------------------------------------------------ (2) blur sums + tiles

   private static final int TILE = 16;
   private static int reduceProgram, tileProgram, packedTex, packedW, packedH, tileBuf, tileCap, emptyVao;
   private static int[] ru, tu;
   private static boolean tilesBroken, filterLogged;
   private static int wrapS = GL11.GL_REPEAT, wrapT = GL11.GL_REPEAT;
   private static boolean tilesThisFrame;
   public static long tilePasses;
   private static final java.nio.IntBuffer CMD = org.lwjgl.BufferUtils.createIntBuffer(4);

   static final String REDUCE_COMP = String.join("\n",
      "#version 430",
      "layout (local_size_x = 16, local_size_y = 16) in;",
      "uniform sampler2D cov; // the vision texture: alpha 1 where a shadow covered the texel",
      "layout (r8ui, binding = 0) writeonly uniform uimage2D packedImg;",
      "layout (std430, binding = 7) buffer Tiles { uint cmd[4]; uint tiles[]; };",
      "uniform ivec2 hw;  // the vision texture's allocated size (the stock sampler wraps over it)",
      "uniform ivec2 wrapClamp; // per axis: 1 = the vision texture's sampler clamps to the edge (CLAMP_TO_EDGE, the game's), 0 = repeat",
      "uniform ivec2 lim; // texSize: the stock blur clamps its tap corners to it",
      "uniform ivec2 have; // the texels the coverage texture holds (the own target: lim; the vision texture: hw)",
      "uniform int depthCov; // 1: cov is the own target's depth (a shadow wrote 0.5 over the 1.0 clear); 0: the vision texture's colour",
      "// one group: 32 x 32 texels (four of the screen pass's 16 x 16 tiles), each thread 2 x 2 of them (the 16 x 16-texel group",
      "// with 1.7 loads a texel was latency-bound: 25 us at 2560 x 1080)",
      "shared float T[37][37];",
      "shared float H[37][32];",
      "shared uint anyCovered[4];",
      "void main() {",
      "  ivec2 g0 = ivec2(gl_WorkGroupID.xy) * 32;",
      "  ivec2 l = ivec2(gl_LocalInvocationID.xy);",
      "  uint li = gl_LocalInvocationIndex;",
      "  if (li < 4u) anyCovered[li] = 0u;",
      "  for (uint i = li; i < 1369u; i += 256u) {",
      "    ivec2 t = g0 + ivec2(int(i % 37u), int(i / 37u)) - 3;",
      "    ivec2 tr = t + ivec2(lessThan(t, ivec2(0))) * hw; // the stock sampler's repeat (never more than one period off)",
      "    tr -= ivec2(greaterThanEqual(tr, hw)) * hw;",
      "    ivec2 tc = clamp(t, ivec2(0), hw - 1); // or its clamp to the edge",
      "    t = ivec2(wrapClamp.x != 0 ? tc.x : tr.x, wrapClamp.y != 0 ? tc.y : tr.y); // (integer mix() needs GLSL 4.50)",
      "    float c = all(lessThan(t, have)) ? texelFetch(cov, t, 0).r : (depthCov != 0 ? 1.0 : 0.0); // the fast shadow pass writes 1 in every channel (the stock taps read alpha)",
      "    T[i / 37u][i % 37u] = depthCov != 0 ? (c < 0.75 ? 1.0 : 0.0) : c;",
      "  }",
      "  barrier();",
      "  // the stock 25 taps are bilinear reads at texel corners min(p + k, lim) (k = -2..2): each the mean of the texels",
      "  // corner - 1 and corner on both axes; summed here as pair sums per row, then per column, then / 4",
      "  for (uint i = li; i < 1184u; i += 256u) {",
      "    int c = int(i % 32u), y = int(i / 32u);",
      "    int px = g0.x + c;",
      "    float sum = 0.0;",
      "    for (int k = -2; k <= 2; k++) {",
      "      int wi = min(px + k, lim.x) - (g0.x - 3);",
      "      sum += T[y][wi - 1] + T[y][wi];",
      "    }",
      "    H[y][c] = sum;",
      "  }",
      "  barrier();",
      "  for (int q = 0; q < 4; q++) { // quadrant q = one 16 x 16 tile",
      "    ivec2 lo = l + ivec2(q & 1, q >> 1) * 16;",
      "    ivec2 p = g0 + lo;",
      "    float S = 0.0;",
      "    for (int k = -2; k <= 2; k++) {",
      "      int wi = min(p.y + k, lim.y) - (g0.y - 3);",
      "      S += H[wi - 1][lo.x] + H[wi][lo.x];",
      "    }",
      "    bool covered = T[lo.y + 3][lo.x + 3] > 0.5;",
      "    if (all(lessThan(p, hw))) {",
      "      imageStore(packedImg, p, uvec4(uint(S) | (covered ? 128u : 0u))); // S = 4 x the stock sum (quarters: exact)",
      "    }",
      "    if (covered && all(lessThan(p, lim))) anyCovered[q] = 1u;",
      "  }",
      "  barrier();",
      "  if (li < 4u && anyCovered[li] != 0u) {",
      "    uint k = atomicAdd(cmd[1], 1u);",
      "    tiles[k] = (gl_WorkGroupID.x * 2u + (li & 1u)) | ((gl_WorkGroupID.y * 2u + (li >> 1u)) << 16);",
      "  }",
      "}",
      "");

   /**
    * Render thread, in renderToScreen instead of VisBlur.reduce on a fast frame: one compute pass makes, per vision texel,
    * the stock blur's 25-tap sum (as 4 x the sum, an exact integer) and whether a shadow covers the texel, in one R8UI
    * texture, and lists the 16 x 16-texel tiles holding a covered texel (an indirect draw: the screen pass draws only those;
    * elsewhere the stock pass's vision depth is the clear, its depth test fails on everything drawn). Only when a screen
    * pixel maps to the same texel for the depth (screenUV) and for the sum (pixel), at exactly 2 x 2 pixels a texel (the
    * tile edges then never pass through a pixel centre). False = VisBlur.reduce and the full-screen quad.
    */
   public static boolean reduceTiles(boolean frameFast, Texture blurTex, Texture blurDepthTex, float screenW, float screenH, float originX, float originY,
         float displayW, float displayH) {
      tilesThisFrame = false;
      boolean wait = frameFast && !planeValid && memory() && usable(); // (visConeMemory: the first frame asks whether the tiles fit, the shadows were drawn the stock way)
      if (!frameFast || !planeValid && !wait || tilesBroken || !Config.VIS_CONE_TILES || !usable()) {
         return false;
      }
      int w = blurTex.getWidth(), h = blurTex.getHeight();
      int hw = blurTex.getWidthHW(), hh = blurTex.getHeightHW();
      // the depth texel (screenUV x the allocated size) and the sum texel (pixel / screen x texSize) of a pixel agree, at 2 x 2
      // pixels a texel: e.g. 5120 x 2160 with a power-of-two world buffer 8192 x 4096 and vision texture 4096 x 2048
      boolean aligned = originX == 0 && originY == 0 && displayW == 2.0F * hw && displayH == 2.0F * hh && screenW == 2.0F * w && screenH == 2.0F * h
         && blurDepthTex.getWidthHW() == hw && blurDepthTex.getHeightHW() == hh;
      tilesOk = aligned; // the next frame's shadows may go to the own target
      if (wait) {
         return false;
      }
      if (!aligned) {
         skipScreen = ownTarget; // the shadows went to the own target: no pass can read them this frame (a resize); no darkening for it
         if (!filterLogged) {
            filterLogged = true;
            Log.info("visConeTiles: not aligned (screen " + screenW + "x" + screenH + " display " + displayW + "x" + displayH + " origin " + originX + "," + originY
               + " vision " + w + "x" + h + " hw " + hw + "x" + hh + "); the full-screen pass");
         }
         return false;
      }
      try {
         if (reduceProgram == 0) {
            GLCapabilities caps = GL.getCapabilities();
            if (!caps.OpenGL43) {
               tilesBroken = true;
               Log.info("visConeTiles: needs OpenGL 4.3; the full-screen pass");
               return false;
            }
            initConservative();
            reduceProgram = linkCompute(REDUCE_COMP);
            tileProgram = link(TILE_VERT, screenFrag(conservative, true));
            if (reduceProgram == 0 || tileProgram == 0) {
               tilesBroken = true;
               return false;
            }
            ru = new int[] {GL20.glGetUniformLocation(reduceProgram, "cov"), GL20.glGetUniformLocation(reduceProgram, "hw"), GL20.glGetUniformLocation(reduceProgram, "lim"),
               GL20.glGetUniformLocation(reduceProgram, "have"), GL20.glGetUniformLocation(reduceProgram, "depthCov"),
               GL20.glGetUniformLocation(reduceProgram, "wrapClamp")};
            String[] names = {"screenSize", "displayOrigin", "displaySize", "texSize", "depthSize", "packedSums", "plane", "opacityScale", "viewport"};
            tu = new int[names.length];
            for (int i = 0; i < names.length; i++) {
               tu[i] = GL20.glGetUniformLocation(tileProgram, names[i]);
            }
            emptyVao = GL30.glGenVertexArrays();
            // the stock taps rely on the vision texture's sampler: bilinear, and its wrap decides what a tap left of / below the
            // texture reads (CLAMP_TO_EDGE on the game's: the edge texel; repeat would read the far margin); logged once
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, blurTex.getID());
            wrapS = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S);
            wrapT = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T);
            Log.info("visConeTiles: ready; vision texture " + w + "x" + h + " min " + GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER) + " mag "
               + GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER) + " wrap " + GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S) + ","
               + GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T));
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            Texture.lastTextureID = 0;
         }
         if (packedTex == 0 || packedW != hw || packedH != hh) {
            if (packedTex != 0) {
               GL11.glDeleteTextures(packedTex);
               GL15.glDeleteBuffers(tileBuf);
            }
            packedTex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, packedTex);
            GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R8UI, hw, hh);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            Texture.lastTextureID = 0;
            packedW = hw;
            packedH = hh;
            tileCap = ((hw + TILE - 1) / TILE) * ((hh + TILE - 1) / TILE); // the allocated size: the logical one can grow without a new texture (a window resize)
            tileBuf = GL15.glGenBuffers();
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, tileBuf);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, 16L + 4L * tileCap, GL15.GL_DYNAMIC_COPY);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
         }
         CMD.clear();
         CMD.put(4).put(0).put(0).put(0).flip(); // a 4-vertex strip, no instances yet
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, tileBuf);
         GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, CMD);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, tileBuf);
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + 1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, !ownTarget ? blurTex.getID() : covColor != 0 ? covColor : covTex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL42.glBindImageTexture(0, packedTex, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R8UI);
         GL20.glUseProgram(reduceProgram);
         GL20.glUniform1i(ru[0], 1);
         GL20.glUniform2i(ru[1], hw, hh);
         GL20.glUniform2i(ru[2], w, h);
         GL20.glUniform2i(ru[3], ownTarget ? covW : hw, ownTarget ? covH : hh); // texels at or past this (after the wrap) read 0: beyond the own target, the vision texture's cleared margin
         GL20.glUniform1i(ru[4], ownTarget && covColor == 0 ? 1 : 0);
         GL20.glUniform2i(ru[5], wrapS == GL11.GL_REPEAT ? 0 : 1, wrapT == GL11.GL_REPEAT ? 0 : 1); // CLAMP_TO_EDGE and CLAMP both read the edge texel (no border colour set)
         GL43.glDispatchCompute((w + 2 * TILE - 1) / (2 * TILE), (h + 2 * TILE - 1) / (2 * TILE), 1); // 32 x 32 texels a group
         GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R8UI);
         GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
         GL20.glUseProgram(0);
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
         tilesThisFrame = true;
         tilePasses++;
         return true;
      } catch (Throwable t) {
         tilesBroken = true;
         Log.warn("visConeTiles: failed, the full-screen pass from now on: " + t);
         GL20.glUseProgram(0);
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         return false;
      }
   }

   static final String TILE_VERT = String.join("\n",
      "#version 430",
      "layout (std430, binding = 7) readonly buffer Tiles { uint cmd[4]; uint tiles[]; };",
      "uniform vec4 viewport; // the window rectangle: x, y, w, h",
      "uniform vec2 displayOrigin;",
      "uniform vec2 displaySize;",
      "uniform vec2 depthSize;",
      "uniform vec4 plane; // a, b, c, margin",
      "void main() {",
      "  uint tile = tiles[gl_InstanceID];",
      "  vec2 t = vec2(float(tile & 0xFFFFu), float(tile >> 16)) * 16.0 + vec2(gl_VertexID & 1, gl_VertexID >> 1) * 16.0;",
      "  vec2 p = displayOrigin + t / depthSize * displaySize; // the tile's corner in window pixels",
      "  vec2 s = (p - displayOrigin) / displaySize * depthSize;",
      "  float lo = dot(plane.xy, s) + plane.z - plane.w;",
      "  gl_Position = vec4((p - viewport.xy) / viewport.zw * 2.0 - 1.0, 2.0 * lo - 1.0, 1.0);",
      "}",
      "");

   // ------------------------------------------------------------------------------------------------ (3) screen pass

   static String screenVert() {
      return String.join("\n",
         "#version 330",
         "layout (location = 0) in vec3 position;",
         "uniform vec4 viewport; // the quad's window rectangle: x, y, w, h",
         "uniform vec2 displayOrigin;",
         "uniform vec2 displaySize;",
         "uniform vec2 depthSize;",
         "uniform vec4 plane; // a, b, c, margin",
         "void main() {",
         "  vec2 p = viewport.xy + position.xy * viewport.zw;",
         "  vec2 s = (p - displayOrigin) / displaySize * depthSize;",
         "  float lo = dot(plane.xy, s) + plane.z - plane.w; // never above the depth the fragment writes",
         "  gl_Position = vec4(2.0 * (position.xy - vec2(0.5)), 2.0 * lo - 1.0, 1.0);",
         "}",
         "");
   }

   static String screenFrag(boolean conservativeDepth) {
      return screenFrag(conservativeDepth, false);
   }

   static String screenFrag(boolean conservativeDepth, boolean packed) {
      if (packed) {
         return String.join("\n",
            "#version 430",
            conservativeDepth ? "layout (depth_greater) out float gl_FragDepth;" : "",
            "#define BLUR_RANGE 2",
            "#define BASE_OPACITY 0.022",
            "uniform vec2 screenSize;",
            "uniform vec2 displayOrigin;",
            "uniform vec2 displaySize;",
            "uniform vec2 texSize;",
            "uniform vec2 depthSize;",
            "uniform usampler2D packedSums; // 4 x the 25-tap sum, bit 7 = covered",
            "uniform vec4 plane;",
            "uniform int opacityScale;",
            "const float BLUR_SAMPLES = (BLUR_RANGE * 2 + 1) * (BLUR_RANGE * 2 + 1);",
            "const float BLUR_SCALE = 1.0 / BLUR_SAMPLES;",
            "out vec4 colour;",
            "void main() {",
            "  vec2 screenUV = (gl_FragCoord.xy - displayOrigin.xy) / displaySize;",
            "  ivec2 dsz = ivec2(depthSize);",
            "  ivec2 t = ivec2(floor(screenUV * depthSize));",
            "  t += ivec2(lessThan(t, ivec2(0))) * dsz;",
            "  t -= ivec2(greaterThanEqual(t, dsz)) * dsz;",
            "  uint v = texelFetch(packedSums, t, 0).r;",
            "  float depth = 1.0;",
            "  if (v >= 128u) {",
            "    depth = clamp(dot(plane.xy, vec2(t) + 0.5) + plane.z, 0.0, 1.0);",
            "    depth = floor(depth * 65535.0 + 0.5) / 65535.0;",
            "  }",
            "  ivec2 pixel = clamp(ivec2(gl_FragCoord.xy / screenSize * texSize), ivec2(0), ivec2(texSize) - 1);",
            "  uint vs = pixel == t ? v : texelFetch(packedSums, pixel, 0).r;",
            "  float alpha = float(vs & 127u) * 0.25;",
            "  alpha -= BLUR_SAMPLES * 0.5;",
            "  alpha *= 2.0;",
            "  alpha *= BLUR_SCALE;",
            "  gl_FragDepth = depth;",
            "  colour = vec4(0.0, 0.0, 0.0, alpha * (BASE_OPACITY * opacityScale));",
            "}",
            "");
      }
      return String.join("\n",
         conservativeDepth ? "#version 420" : "#version 330",
         conservativeDepth ? "layout (depth_greater) out float gl_FragDepth;" : "",
         "#define BLUR_RANGE 2",
         "#define BASE_OPACITY 0.022",
         "uniform vec2 screenSize;",
         "uniform vec2 displayOrigin;",
         "uniform vec2 displaySize;",
         "uniform vec2 texSize;",
         "uniform vec2 depthSize;",
         "uniform sampler2D tex;",
         "uniform sampler2D reduced;",
         "uniform vec4 plane;",
         "uniform int opacityScale;",
         "const float BLUR_SAMPLES = (BLUR_RANGE * 2 + 1) * (BLUR_RANGE * 2 + 1);",
         "const float BLUR_SCALE = 1.0 / BLUR_SAMPLES;",
         "out vec4 colour;",
         "void main() {",
         "  vec2 screenUV = (gl_FragCoord.xy - displayOrigin.xy) / displaySize;",
         "  // the stock shader samples the DEPTH16 vision depth (nearest, repeat) at screenUV: the plane at that texel's centre",
         "  // where a shadow covered it, else the clear",
         "  ivec2 dsz = ivec2(depthSize);",
         "  ivec2 t = ivec2(floor(screenUV * depthSize));",
         "  t = ((t % dsz) + dsz) % dsz;",
         "  float depth = 1.0;",
         "  if (texelFetch(tex, t, 0).a > 0.5) {",
         "    depth = clamp(dot(plane.xy, vec2(t) + 0.5) + plane.z, 0.0, 1.0);",
         "    depth = floor(depth * 65535.0 + 0.5) / 65535.0;",
         "  }",
         "  ivec2 pixel = ivec2(gl_FragCoord.xy / screenSize * texSize);",
         "  float alpha = texelFetch(reduced, clamp(pixel, ivec2(0), ivec2(texSize) - 1), 0).r;",
         "  alpha -= BLUR_SAMPLES * 0.5;",
         "  alpha *= 2.0;",
         "  alpha *= BLUR_SCALE;",
         "  gl_FragDepth = depth;",
         "  colour = vec4(0.0, 0.0, 0.0, alpha * (BASE_OPACITY * opacityScale));",
         "}",
         "");
   }

   /**
    * Render thread, in renderToScreen instead of the stock blur shader's quad (after VisBlur.reduce ran): true when the
    * fast screen pass drew. Viewport, blending (SRC_ALPHA, ONE_MINUS_SRC_ALPHA) and the LEQUAL depth test are the caller's.
    */
   public static boolean screenPass(boolean frameFast, Texture blurTex, Texture blurDepthTex, Texture sums, float screenW, float screenH, float originX,
         float originY, float displayW, float displayH, int vpX, int vpY, int vpW, int vpH, int opacityScale) {
      if (!frameFast || !planeValid || (sums == null && !tilesThisFrame) || !usable()) {
         planeValid = false;
         tilesThisFrame = false;
         renderedFast = false;
         skipScreen = false;
         return false;
      }
      planeValid = false;
      if (skipScreen) {
         skipScreen = false;
         ownTarget = false;
         return true;
      }
      ownTarget = false;
      try {
         if (screenProgram == 0) {
            initConservative();
            screenProgram = link(screenVert(), screenFrag(conservative));
            if (screenProgram == 0 && conservative) {
               conservative = false;
               screenProgram = link(screenVert(), screenFrag(false));
            }
            if (screenProgram == 0) {
               broken = true;
               return false;
            }
            String[] names = {"screenSize", "displayOrigin", "displaySize", "texSize", "depthSize", "tex", "reduced", "plane", "opacityScale", "viewport"};
            su = new int[names.length];
            for (int i = 0; i < names.length; i++) {
               su[i] = GL20.glGetUniformLocation(screenProgram, names[i]);
            }
            Log.info("visConeFast: screen pass ready (conservative depth " + conservative + ")");
         }
         float dw = blurDepthTex.getWidthHW(), dh = blurDepthTex.getHeightHW();
         // the depth at the pixel's texel centre is never below the plane at the pixel minus half a texel's step (and the
         // 16-bit rounding); the quad carries that bound so the depth test can reject in front of it before shading
         float margin = 0.5F * (Math.abs(plane[0]) + Math.abs(plane[1])) + 1.0F / 65535.0F + 4.0e-6F;
         GpuSections.markNow("vp.screen", false);
         if (tilesThisFrame) {
            // the tiles holding a covered texel, one instanced quad each, drawn indirectly from the compute pass's list
            int[] t = tu;
            GL20.glUseProgram(tileProgram);
            GL20.glUniform2f(t[0], screenW, screenH);
            GL20.glUniform2f(t[1], originX, originY);
            GL20.glUniform2f(t[2], displayW, displayH);
            GL20.glUniform2f(t[3], blurTex.getWidth(), blurTex.getHeight());
            GL20.glUniform2f(t[4], dw, dh);
            GL20.glUniform1i(t[5], 1);
            GL20.glUniform4f(t[6], plane[0], plane[1], plane[2], margin);
            GL20.glUniform1i(t[7], opacityScale);
            GL20.glUniform4f(t[8], vpX, vpY, vpW, vpH);
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, packedTex);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, tileBuf);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, tileBuf);
            GL30.glBindVertexArray(emptyVao);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            GL40.glDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 0L);
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
            GL30.glBindVertexArray(0);
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
            tilesThisFrame = false;
         } else {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 1);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, blurTex.getID());
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + 2);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, sums.getID());
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL20.glUseProgram(screenProgram);
            int[] u = su;
            GL20.glUniform2f(u[0], screenW, screenH);
            GL20.glUniform2f(u[1], originX, originY);
            GL20.glUniform2f(u[2], displayW, displayH);
            GL20.glUniform2f(u[3], blurTex.getWidth(), blurTex.getHeight());
            GL20.glUniform2f(u[4], dw, dh);
            GL20.glUniform1i(u[5], 1);
            GL20.glUniform1i(u[6], 2);
            GL20.glUniform4f(u[7], plane[0], plane[1], plane[2], margin);
            GL20.glUniform1i(u[8], opacityScale);
            GL20.glUniform4f(u[9], vpX, vpY, vpW, vpH);
            GL11.glEnable(GL32.GL_DEPTH_CLAMP);
            RenderTarget.DrawFullScreenQuad();
            GL11.glDisable(GL32.GL_DEPTH_CLAMP);
         }
         GpuSections.markNow("vp.screen", true);
         GL20.glUseProgram(0);
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         SpriteRenderer.ringBuffer.restoreBoundTextures = true;
         fastScreens++;
         renderedFast = true;
         return true;
      } catch (Throwable t) {
         broken = true;
         Log.warn("visConeFast: screen pass failed, stock from now on: " + t);
         GL11.glDisable(GL32.GL_DEPTH_CLAMP);
         GL20.glUseProgram(0);
         zombie.core.ShaderHelper.forgetCurrentlyBound();
         return false;
      }
   }

   // ------------------------------------------------------------------------------------------------ (1b) shadow cull

   /** Game thread or the vispoly worker: whether this frame's polygon drops the wall shadows wholly behind nearer ones. */
   public static boolean cullShadows() {
      return Config.VIS_CONE_CULL && frameFast();
   }

   private static final int BINS = 4096;
   private static final float BIN_PER_PA = BINS / 4.0F; // bins per unit of the diamond pseudo-angle (4 a turn)
   private static final ThreadLocal<CullScratch> SCRATCH = ThreadLocal.withInitial(CullScratch::new);
   public static volatile long cullQuads, cullKept;

   private static final class CullScratch {
      boolean[] keep = new boolean[256];
      float[] lo = new float[256], hi = new float[256], dmin = new float[256], dmax = new float[256];
      long[] byMin = new long[256], byMax = new long[256];
      final long[] covered = new long[BINS / 64];

      void ensure(int n) {
         if (keep.length < n) {
            int c = Math.max(n, keep.length * 2);
            keep = new boolean[c];
            lo = new float[c];
            hi = new float[c];
            dmin = new float[c];
            dmax = new float[c];
            byMin = new long[c];
            byMax = new long[c];
         }
      }
   }

   /** The diamond pseudo-angle of (x, y) in [0, 4): monotonic in the angle, a quarter turn per unit, opposite points 2 apart. */
   static float pseudoAngle(float x, float y) {
      float s = Math.abs(x) + Math.abs(y);
      if (s == 0F) {
         return 0F;
      }
      float r = y / s; // -1..1
      return x >= 0F ? (y >= 0F ? r : 4F + r) : 2F - r;
   }

   /**
    * The walls ({@code q}: 4 floats each, the line the stock addLineShadow casts a shadow from) whose shadow adds something:
    * a wall is dropped when every angle of its wedge (seen from the player) is already covered, in 4096 angular bins, by
    * walls wholly nearer than it (their largest squared distance below its smallest), so its shadow lies inside theirs (the
    * far chords at the chunk map's circumscribed radius are off screen). Conservative: a bin counts as covered only when a
    * nearer wedge spans all of it; a wall whose wedge is near half a turn (the stock picks its side from the player's
    * position in the square) or that reaches the far radius is always kept and never covers.
    */
   public static boolean[] cull(gnu.trove.list.array.TFloatArrayList q, int n, float px, float py, int radius) {
      CullScratch s = SCRATCH.get();
      s.ensure(n);
      boolean[] keep = s.keep;
      float far2 = radius * 0.9F * (radius * 0.9F);
      for (int i = 0; i < n; i++) {
         int o = i * 4;
         float ax = q.getQuick(o) - px, ay = q.getQuick(o + 1) - py, bx = q.getQuick(o + 2) - px, by = q.getQuick(o + 3) - py;
         float da = ax * ax + ay * ay, db = bx * bx + by * by;
         float ex = bx - ax, ey = by - ay, ee = ex * ex + ey * ey;
         float t = ee > 0F ? Math.max(0F, Math.min(1F, -(ax * ex + ay * ey) / ee)) : 0F;
         float cx = ax + ex * t, cy = ay + ey * t;
         s.dmin[i] = cx * cx + cy * cy;
         s.dmax[i] = Math.max(da, db);
         keep[i] = true;
         float cross = ax * by - ay * bx;
         float pa = pseudoAngle(ax, ay), pb = pseudoAngle(bx, by);
         float lo = cross >= 0F ? pa : pb, hi = cross >= 0F ? pb : pa; // the wedge runs counter-clockwise from lo to hi
         if (hi < lo) {
            hi += 4F;
         }
         if (hi - lo > 1.9F || s.dmin[i] == 0F) { // near half a turn, or through the player: kept, never an occluder
            s.dmax[i] = Float.MAX_VALUE;
            s.dmin[i] = 0F;
         }
         s.lo[i] = lo * BIN_PER_PA;
         s.hi[i] = hi * BIN_PER_PA;
         s.byMin[i] = (long)Float.floatToIntBits(s.dmin[i]) << 32 | i; // squared distances are >= 0: their bits sort as they do
         s.byMax[i] = (long)Float.floatToIntBits(s.dmax[i]) << 32 | i;
      }
      java.util.Arrays.sort(s.byMin, 0, n);
      java.util.Arrays.sort(s.byMax, 0, n);
      long[] cov = s.covered;
      java.util.Arrays.fill(cov, 0L);
      int act = 0, kept = 0;
      for (int k = 0; k < n; k++) {
         int i = (int)s.byMin[k];
         float dmin = s.dmin[i];
         // every wall wholly nearer than this one (largest distance below its smallest) covers its fully spanned bins
         while (act < n) {
            int j = (int)s.byMax[act];
            if (!(s.dmax[j] < dmin)) {
               break;
            }
            act++;
            if (keep[j] && s.dmax[j] < far2) {
               int b0 = (int)Math.ceil(s.lo[j]), b1 = (int)Math.floor(s.hi[j]) - 1;
               for (int b = b0; b <= b1; b++) {
                  int w = b & BINS - 1;
                  cov[w >> 6] |= 1L << (w & 63);
               }
            }
         }
         if (s.dmax[i] < far2) {
            int b0 = (int)Math.floor(s.lo[i]), b1 = (int)Math.floor(s.hi[i]);
            boolean hidden = b1 - b0 < BINS;
            for (int b = b0; hidden && b <= b1; b++) {
               int w = b & BINS - 1;
               hidden = (cov[w >> 6] & 1L << (w & 63)) != 0;
            }
            if (hidden) {
               keep[i] = false;
               continue;
            }
         }
         kept++;
      }
      cullQuads += n;
      cullKept += kept;
      return keep;
   }

   // ------------------------------------------------------------------------------------------------ helpers

   private static int link(String vert, String frag) {
      int vs = compile(GL20.GL_VERTEX_SHADER, vert);
      int fs = compile(GL20.GL_FRAGMENT_SHADER, frag);
      if (vs == 0 || fs == 0) {
         return 0;
      }
      int program = GL20.glCreateProgram();
      GL20.glAttachShader(program, vs);
      GL20.glAttachShader(program, fs);
      GL20.glLinkProgram(program);
      GL20.glDeleteShader(vs);
      GL20.glDeleteShader(fs);
      if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
         Log.warn("visConeFast: link failed: " + GL20.glGetProgramInfoLog(program, 4096));
         GL20.glDeleteProgram(program);
         return 0;
      }
      return program;
   }

   private static boolean conservativeKnown;

   private static void initConservative() {
      if (!conservativeKnown) {
         conservativeKnown = true;
         GLCapabilities caps = GL.getCapabilities();
         conservative = caps.OpenGL42 || caps.GL_ARB_conservative_depth;
      }
   }

   static int linkCompute(String comp) {
      int cs = compile(GL43.GL_COMPUTE_SHADER, comp);
      if (cs == 0) {
         return 0;
      }
      int program = GL20.glCreateProgram();
      GL20.glAttachShader(program, cs);
      GL20.glLinkProgram(program);
      GL20.glDeleteShader(cs);
      if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
         Log.warn("visConeTiles: compute link failed: " + GL20.glGetProgramInfoLog(program, 4096));
         GL20.glDeleteProgram(program);
         return 0;
      }
      return program;
   }

   private static int compile(int type, String source) {
      int shader = GL20.glCreateShader(type);
      GL20.glShaderSource(shader, source);
      GL20.glCompileShader(shader);
      if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
         Log.warn("visConeFast: shader compile failed: " + GL20.glGetShaderInfoLog(shader, 4096));
         GL20.glDeleteShader(shader);
         return 0;
      }
      return shader;
   }

   private static final java.util.concurrent.atomic.AtomicLongArray CALC = new java.util.concurrent.atomic.AtomicLongArray(4); // ns, n per mode (stock, culled)

   /** The vispoly worker: one polygon's calculation time ({@code culled}: made with visConeCull). */
   public static void calcTime(boolean culled, long ns) {
      int m = culled ? 2 : 0;
      CALC.addAndGet(m, ns);
      CALC.incrementAndGet(m + 1);
   }

   private static String calcStats() {
      long sn = CALC.getAndSet(1, 0), sns = CALC.getAndSet(0, 0), cn = CALC.getAndSet(3, 0), cns = CALC.getAndSet(2, 0);
      return " worker us/polygon stock=" + (sn == 0 ? 0 : sns / sn / 1000) + " (" + sn + ") culled=" + (cn == 0 ? 0 : cns / cn / 1000) + " (" + cn + ")";
   }

   /** Render thread, once per vision pass: the shadow triangles drawn into the vision texture this frame. */
   public static void countTriangles(int n) {
      if (!Config.INSTRUMENT && !Config.GPU_SECTIONS) {
         return;
      }
      frames++;
      tris += n;
      if (n > maxTris) {
         maxTris = n;
      }
      long now = System.nanoTime();
      if (now - lastLogNs > 10_000_000_000L) {
         lastLogNs = now;
         Log.info("viscone: shadow triangles per frame mean=" + (frames == 0 ? 0 : tris / frames) + " max=" + maxTris + " frames=" + frames
            + " culled walls kept=" + cullKept + "/" + cullQuads + " tile passes=" + tilePasses + " fast polygons=" + fastPolys + " fast screens=" + fastScreens + " plane=" + plane[0] + "," + plane[1] + "," + plane[2] + calcStats());
         frames = tris = maxTris = 0;
         cullKept = cullQuads = 0;
      }
   }
}
