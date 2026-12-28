package pzopt;

import java.nio.file.Files;
import java.nio.file.Path;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL33;
import zombie.core.Core;
import zombie.core.ShaderHelper;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.opengl.RenderSettings;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.SearchMode;

/**
 * The end of the frame: the world buffer's screen pass (2026-12-26, the finish pass).
 *
 * <p>{@code screenLean}: the game's {@code screen.frag} spends a fifth of its time on a 3D noise whose result it adds with an
 * amplitude of 0.0015 (0.4 of an 8-bit step). In the plain case (no search mode, night vision, drunkenness, blur, and none of
 * our passes that patch the shader) the world is drawn by a program of its own: the same bicubic filter, the same desaturation
 * and contrast as one matrix, grain of the same strength from a hash. A game or mod whose {@code screen.frag} is not the one
 * this was written for keeps its own.
 * <p>Measured and dropped: the interface buffer blended only in the 32 x 32 tiles that hold something (a compute pass listed them at
 * the interface's frame rate, an indirect draw blended them): 10 instead of 15 us in most frames, and 300 us in one of twenty.
 */
public final class FinishPass {
   private FinishPass() {
   }

   // ------------------------------------------------------------------------------------------------ dev: within-run A/B

   /** Render thread: which way the frame was drawn (devCapture's stamp with devFinishAlternate). */
   static volatile boolean renderedNew = true;

   /** Game thread: this frame's side of devFinishAlternate (always true without it). */
   static boolean side() {
      if (Config.DEV_FINISH_ALTERNATE < 0) { // by the clock: -N = every N ms (harness/finish/keepmodes.py)
         int f = IsoCamera.frameState.frameCount;
         if (f != sideFrame) {
            sideFrame = f;
            long t = System.currentTimeMillis();
            if (sideT0 == 0L) {
               sideT0 = t;
               Log.info("finish pass: modes new,old every " + -Config.DEV_FINISH_ALTERNATE + " ms from epoch_ms " + t);
            }
            sideNow = ((t - sideT0) / -Config.DEV_FINISH_ALTERNATE & 1L) == 0L;
         }
         return sideNow;
      }
      return Config.DEV_FINISH_ALTERNATE <= 0 || (IsoCamera.frameState.frameCount / Config.DEV_FINISH_ALTERNATE & 1) == 0;
   }

   /** Game thread: a GPU section's name, the stock side of devFinishAlternate apart. */
   public static String section(String name) {
      return side() ? name : name + ".old";
   }

   private static int sideFrame = -1;
   private static long sideT0;
   private static boolean sideNow = true;

   private static final class SideMark extends TextureDraw.GenericDrawer {
      private final boolean side;

      private SideMark(boolean side) {
         this.side = side;
      }

      @Override
      public void render() {
         renderedNew = this.side;
      }
   }

   private static final SideMark NEW = new SideMark(true), OLD = new SideMark(false);

   /** Game thread, ahead of the screen pass: stamps the frame for devCapture. */
   public static void stamp() {
      if (Config.DEV_FINISH_ALTERNATE > 0) {
         SpriteRenderer.instance.drawGeneric(side() ? NEW : OLD);
      }
   }

   // ------------------------------------------------------------------------------------------------ shared GL state

   /** Render thread, at the start of a drawer: the program the game's next sprites expect (they do not set it again). */
   static int save() {
      return GlState.recordedProgram();
   }

   static void restore(int program) {
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GLStateRenderThread.restore();
      ShaderHelper.forgetCurrentlyBound();
      ShaderHelper.glUseProgramObjectARB(program);
      Texture.lastTextureID = -1;
      SpriteRenderer.ringBuffer.restoreVbos = true;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
   }

   // ------------------------------------------------------------------------------------------------ the screen pass

   /** screen.frag of Build 42.23 without line ends' carriage returns (String.hashCode of the file). */
   private static Boolean stockShader;
   private static boolean leanBroken;
   private static int leanProgram, linear;
   private static final int[] programs = new int[4]; // 1: one tap, 2: with the HDR expansion
   private static final int[][] uniforms = new int[4][];
   private static int[] lu;

   private static boolean stockShader() {
      if (stockShader == null) {
         boolean same = false;
         try {
            String s = Files.readString(Path.of(zombie.ZomboidFileSystem.instance.getString("media/shaders/screen.frag")), java.nio.charset.StandardCharsets.ISO_8859_1);
            int h = s.replace("\r", "").hashCode();
            same = h == Config.SCREEN_FRAG_HASH;
            Log.info("screenLean: screen.frag " + (same ? "is the known one" : "differs (" + h + "): the game's screen pass stays"));
         } catch (Throwable t) {
            Log.info("screenLean: screen.frag not readable (" + t + "): the game's screen pass stays");
         }
         stockShader = same;
      }
      return stockShader;
   }

   /** Game thread: whether this frame's screen pass is the plain one for this player. */
   static boolean lean(int player) {
      return !Grade.enabled() && !GodRays.wanted() && !HueKeep.on && plain(player);
   }

   /** Game thread, after the screen pass was queued: did it leave alpha 1? The game's program does (and what we append to it), and ours; a mod's may not. */
   static boolean opaque() {
      return zombie.core.SceneShaderStore.weatherShader != null && zombie.debug.DebugOptions.instance.fboRenderChunk.useWeatherShader.getValue() && stockShader();
   }

   private static boolean plain(int player) {
      if (!Config.SCREEN_LEAN || !Overrides.enabled() || leanBroken || CoreGl.legacyMac() || !side() || !Hdr.lean() || RenderScale.active() || zombie.core.SceneShaderStore.weatherShader == null
         || !zombie.debug.DebugOptions.instance.fboRenderChunk.useWeatherShader.getValue() || !stockShader()) {
         return false;
      }
      RenderSettings.PlayerRenderSettings s = RenderSettings.getInstance().getPlayerSettings(player);
      return !s.isApplyNightVisionGoggles() && s.getDrunkFactor() <= 0F && s.getBlurFactor() <= 0F && !SearchMode.getInstance().getSearchModeForPlayer(player).isShaderEnabled();
   }

   /** Queued ahead of the game's StartShader of the screen pass: that one then binds our program (see {@link #swap}). */
   private static final class Screen extends TextureDraw.GenericDrawer {
      private int frame, sizeW, sizeH;
      private float desaturation;
      private boolean oneTap, graded, hdr;
      private CloudLayer.Frame clouds;

      @Override
      public void render() {
         armed = this;
      }
   }

   private static final Screen[] SCREENS = new Screen[16]; // four players in up to three states in flight, one spare
   private static int nextScreen;
   private static Screen armed; // render thread
   private static boolean bound;

   /** Game thread, before the screen pass's StartShader of one player. */
   public static void queueScreen(int player, boolean single) {
      boolean graded = false;
      if (!lean(player)) {
         graded = Config.SCREEN_LEAN_GRADED && Grade.enabled() && Grade.fusedNow && gradedText && single && plain(player);
         if (!graded) {
            return;
         }
      }
      Screen s = SCREENS[nextScreen];
      if (s == null) {
         s = SCREENS[nextScreen] = new Screen();
      }
      nextScreen = (nextScreen + 1) % SCREENS.length;
      s.sizeW = Core.getInstance().getOffscreenTrueWidth();
      s.sizeH = Core.getInstance().getOffscreenTrueHeight();
      s.desaturation = RenderSettings.getInstance().getPlayerSettings(player).getDesaturation();
      Texture world = (Texture)Core.getInstance().getOffscreenBuffer().getTexture();
      s.oneTap = Core.getInstance().getScreenFilter() == GL11.GL_NEAREST && s.sizeW == world.getWidthHW() && s.sizeH == world.getHeightHW();
      s.frame = IsoCamera.frameState.frameCount;
      s.graded = graded;
      s.hdr = Hdr.expands();
      if (graded && !s.oneTap) {
         return;
      }
      s.clouds = single ? CloudLayer.takeFold() : null;
      SpriteRenderer.instance.drawGeneric(s);
   }

   /** Render thread, a StartShader command: our screen program for the armed one, else the game's. */
   public static int swap(int program) {
      if (bound) {
         bound = false;
         GLStateRenderThread.Blend.restore();
         GL33.glBindSampler(0, 0);
      }
      if (armed == null || program == 0) {
         return program;
      }
      if (armed.graded) {
         return program;
      }
      return screenProgram((armed.oneTap ? 1 : 0) + (armed.hdr ? 2 : 0)) ? leanProgram : program;
   }

   /** Render thread, right after the command's program was bound. */
   public static void onProgram(int program) {
      Screen s = armed;
      if (s != null && program != 0) {
         armed = null;
         if (s.graded) {
            gradedNow = s; // (its clouds are taken by gradedUniforms, when the program's own uniforms are set)
            return;
         }
         if (program == leanProgram) {
            screenUniforms(s);
         }
         s.clouds = null;
      }
   }

   /** screen.vert with the cloud tile's coordinates: the same quad through the same matrix, so that uv is rounded as in stock. */
   static final String SCREEN_VERT = String.join("\n",
      "#version 330",
      "layout (location = 0) in vec2 aPos;",
      "layout (location = 1) in vec2 aUV;",
      "uniform mat4 ModelViewProjection;",
      "uniform vec4 cloudUv; // clip space to the cloud tile: scale, offset",
      "out vec2 uv;",
      "out vec2 cuv;",
      "void main() {",
      "  gl_Position = ModelViewProjection * vec4(aPos.x, aPos.y, 0, 1);",
      "  uv = aUV;",
      "  cuv = gl_Position.xy * cloudUv.xy + cloudUv.zw;",
      "}",
      "");

   /**
    * {@code oneTap}: the game's screen filter option is "nearest" (its default) and TextureSize is the texture's own size. Each axis of
    * the four taps then reads two neighbouring texels at 5/6 and 1/6, which one bilinear fetch between them does too (its weight has
    * 8 bits: at most a third of a colour step off).
    */
   static String screenFrag(boolean oneTap) {
      return SCREEN_FRAG.replace("#version 330", oneTap ? "#version 330\n#define ONE_TAP" : "#version 330");
   }

   /** The same with the HDR expansion of the game's patched program ({@link Hdr#patchShader}) behind it. */
   static String screenFragHdr(boolean oneTap) {
      String s = screenFrag(oneTap), from = "void main() {", to = "  colour = vec4(tail * vec4(c, 1.0) + g * 0.0015 * i * i, 1.0);";
      if (!s.contains(from) || !s.contains(to)) {
         throw new IllegalStateException("screenLean: no place for the HDR expansion");
      }
      return s.replace(from, Hdr.expansion() + from).replace(to, "  colour = vec4(pzHdrWorld(tail * vec4(c, 1.0) + g * 0.0015 * i * i), 1.0);");
   }

   private static final String SCREEN_FRAG = String.join("\n",
      "#version 330",
      "uniform sampler2D world;",
      "uniform sampler2D clouds;",
      "uniform vec2 size;   // TextureSize of screen.frag",
      "uniform mat4x3 tail; // desaturate(DesaturationVal), desaturate 0.1, contrast 1.2 around 0.4",
      "uniform vec3 opt;    // cloud layer on, grain seed",
      "in vec2 uv;",
      "in vec2 cuv;",
      "layout (location = 0) out vec4 colour;",
      "vec4 cubic(float v) { // cubic and textureBicubic as in screen.frag: with the default nearest filter the taps sit on texel",
      "  vec4 n = vec4(1.0, 2.0, 3.0, 4.0) - v; // edges, where the order of the operations decides the texel",
      "  vec4 s = n * n * n;",
      "  float x = s.x;",
      "  float y = s.y - 4.0 * s.x;",
      "  float z = s.z - 4.0 * s.y + 6.0 * s.x;",
      "  float w = 6.0 - x - y - z;",
      "  return vec4(x, y, z, w) * (1.0/6.0);",
      "}",
      "vec4 textureBicubic(sampler2D tex, vec2 texCoords) {",
      "  vec2 invTexSize = 1.0 / size;",
      "  texCoords = texCoords * size - 0.5;",
      "  vec2 fxy = fract(texCoords);",
      "  texCoords -= fxy;",
      "  vec4 xcubic = cubic(fxy.x);",
      "  vec4 ycubic = cubic(fxy.y);",
      "  vec4 c = texCoords.xxyy + vec2(-0.5, +1.5).xyxy;",
      "  vec4 s = vec4(xcubic.xz + xcubic.yw, ycubic.xz + ycubic.yw);",
      "  vec4 offset = c + vec4(xcubic.yw, ycubic.yw) / s;",
      "  offset *= invTexSize.xxyy;",
      "  vec4 sample0 = texture(tex, offset.xz);",
      "  vec4 sample1 = texture(tex, offset.yz);",
      "  vec4 sample2 = texture(tex, offset.xw);",
      "  vec4 sample3 = texture(tex, offset.yw);",
      "  float sx = s.x / (s.x + s.y);",
      "  float sy = s.z / (s.z + s.w);",
      "  return mix(mix(sample3, sample2, sx), mix(sample1, sample0, sx), sy);",
      "}",
      "void main() {",
      "#ifdef ONE_TAP",
      "  vec2 t = uv * size - 0.5;",
      "  vec2 f = fract(t);",
      "  t -= f;",
      "  vec3 c = textureLod(world, (t + 0.5 + mix(vec2(1.0 / 6.0), vec2(5.0 / 6.0), greaterThanEqual(f, vec2(0.5)))) / size, 0.0).xyz;",
      "#else",
      "  vec3 c = textureBicubic(world, uv).xyz;",
      "#endif",
      "  if (opt.x > 0.0) {",
      "    vec4 k = textureLod(clouds, cuv, 0.0);",
      "    c = c * (1.0 - k.a) + k.rgb;",
      "  }",
      "  float g = fract(52.9829189 * fract(dot(gl_FragCoord.xy + opt.yz, vec2(0.06711056, 0.00583715)))) - 0.5;",
      "  float i = 1.0 - dot(c, vec3(0.299, 0.587, 0.114));",
      "  colour = vec4(tail * vec4(c, 1.0) + g * 0.0015 * i * i, 1.0);",
      "}",
      "");

   /** The stock tail as a column-major 4 x 3 matrix. */
   static void tail(float des, float[] m) {
      float[] l = {0.2126F, 0.7152F, 0.0722F};
      // desaturate twice = desaturate once with a = 1 - (1 - des)(1 - 0.1) (the luma of a desaturated colour is its luma)
      float a = 1F - (1F - des) * 0.9F;
      for (int in = 0; in < 3; in++) {
         for (int out = 0; out < 3; out++) {
            m[in * 3 + out] = 1.2F * ((in == out ? 1F - a : 0F) + a * l[in]);
         }
      }
      m[9] = m[10] = m[11] = 0.4F - 1.2F * 0.4F;
   }

   private static final float[] TAIL = new float[12];

   private static boolean screenProgram(int kind) {
      if (programs[kind] == 0 && !leanBroken) {
         int p = Shaders.program("screenLean", SCREEN_VERT, (kind & 2) != 0 ? screenFragHdr((kind & 1) != 0) : screenFrag((kind & 1) != 0));
         if (p == 0) {
            leanBroken = true;
            return false;
         }
         String[] n = {"ModelViewProjection", "cloudUv", "world", "clouds", "size", "tail", "opt"};
         uniforms[kind] = new int[n.length];
         for (int i = 0; i < n.length; i++) {
            uniforms[kind][i] = GL20.glGetUniformLocation(p, n[i]);
         }
         if (linear == 0) {
            linear = linearSampler();
         }
         programs[kind] = p;
         Log.info("screenLean: ready (" + ((kind & 1) != 0 ? "one tap" : "four taps") + ((kind & 2) != 0 ? ", HDR)" : ")"));
      }
      leanProgram = programs[kind];
      lu = uniforms[kind];
      return leanProgram != 0;
   }

   private static final org.joml.Matrix4f MVP = new org.joml.Matrix4f();
   private static final float[] M16 = new float[16];

   private static void screenUniforms(Screen s) {
      Core core = Core.getInstance();
      if (core.modelViewMatrixStack.isEmpty()) {
         MVP.identity();
      } else {
         MVP.set(core.projectionMatrixStack.peek()).mul(core.modelViewMatrixStack.peek()); // VertexBufferObject.setModelViewProjection
      }
      GL20.glUniformMatrix4fv(lu[0], false, MVP.get(M16));
      GL20.glUniform1i(lu[2], 0);
      int cloudUnit = s.hdr ? CLOUD_UNIT_HDR : CLOUD_UNIT;
      GL20.glUniform1i(lu[3], cloudUnit);
      GL20.glUniform2f(lu[4], s.sizeW, s.sizeH);
      tail(s.desaturation, TAIL);
      org.lwjgl.opengl.GL21.glUniformMatrix4x3fv(lu[5], false, TAIL);
      boolean clouds = s.clouds != null && s.clouds.ready();
      if (clouds) {
         float[] u = s.clouds.uv;
         GL20.glUniform4f(lu[1], u[0], u[1], u[2], u[3]);
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + cloudUnit);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, CloudLayer.tileTexture());
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }
      GL20.glUniform3f(lu[6], clouds ? 1F : 0F, s.frame * 5.588238F % 1000F, s.frame * 3.1231F % 1000F);
      if (s.hdr) {
         Hdr.compositeUniforms(leanProgram, s.clouds);
      }
      if (s.oneTap) {
         GL33.glBindSampler(0, linear);
      }
      GL11.glDisable(GL11.GL_BLEND); // opaque: the target need not be read
      bound = true;
   }

   private static final int CLOUD_UNIT = 6;
   static final int CLOUD_UNIT_HDR = 7; // (6 is the bloom's; 7 was the frame statistics', which no shader reads any more)

   // ------------------------------------------------------------------------------------------------ screenLeanGraded: the same two savings in the graded screen pass

   private static volatile boolean gradedText; // a screen program has the lines
   private static Screen gradedNow; // render thread: the pass whose program was just bound
   private static int gradedProgram;
   private static final int[] gu = new int[3];

   /** Grade's appended text (with {@link Config#SCREEN_LEAN_GRADED}): the world by one filtered read, the clouds over it, then the god rays, as their own blend would come before them. */
   static String graded(String glsl, boolean godRays) {
      String read = "desaturate(textureBicubic(DIFFUSE, vUV.st).xyz, DesaturationVal);";
      int main = glsl.lastIndexOf("void main()");
      if (!glsl.contains(read) || main < 0) {
         return glsl;
      }
      gradedText = true;
      String world = String.join("\n",
         "uniform vec4 pzLeanC; // x on, y clouds, zw the world texture's size",
         "uniform vec4 pzLeanU; // window pixel to the cloud tile: scale, offset",
         "uniform sampler2D pzLeanClouds;",
         "vec3 pzLeanWorld() { // the filter of FinishPass's ONE_TAP",
         "  vec2 t = vUV.st * pzLeanC.zw - 0.5;",
         "  vec2 f = fract(t);",
         "  t -= f;",
         "  vec3 c = textureLod(DIFFUSE, (t + 0.5 + mix(vec2(1.0 / 6.0), vec2(5.0 / 6.0), greaterThanEqual(f, vec2(0.5)))) / pzLeanC.zw, 0.0).xyz;",
         "  if (pzLeanC.y > 0.0) {",
         "    vec4 k = textureLod(pzLeanClouds, gl_FragCoord.xy * pzLeanU.xy + pzLeanU.zw, 0.0);",
         "    c = c * (1.0 - k.a) + k.rgb;",
         "  }",
         godRays ? "  c = pzGodRays(c, vUV.st, DIFFUSE);" : "",
         "  return c;",
         "}",
         "");
      return glsl.substring(0, main) + world + glsl.substring(main).replace(read, "desaturate(pzLeanC.x > 0.0 ? pzLeanWorld() : textureBicubic(DIFFUSE, vUV.st).xyz, DesaturationVal);");
   }

   /** Render thread, the graded screen pass whose program was just bound: the clouds it takes, or null. */
   static CloudLayer.Frame gradedClouds() {
      Screen s = gradedNow;
      return s != null && s.oneTap ? s.clouds : null;
   }

   /** Render thread, Grade.worldUniforms (the program is bound). */
   static void gradedUniforms(int program) {
      if (!gradedText) {
         return;
      }
      if (program != gradedProgram) {
         gradedProgram = program;
         gu[0] = GL20.glGetUniformLocation(program, "pzLeanC");
         gu[1] = GL20.glGetUniformLocation(program, "pzLeanU");
         gu[2] = GL20.glGetUniformLocation(program, "pzLeanClouds");
      }
      Screen s = gradedNow;
      gradedNow = null;
      if (gu[0] < 0) {
         return;
      }
      int cloudUnit = Hdr.REQUESTED ? CLOUD_UNIT_HDR : CLOUD_UNIT;
      GL20.glUniform1i(gu[2], cloudUnit);
      if (s == null || !s.oneTap) {
         GL20.glUniform4f(gu[0], 0F, 0F, 0F, 0F);
         return;
      }
      boolean clouds = s.clouds != null && s.clouds.ready();
      if (clouds) {
         float[] u = s.clouds.uv;
         float w = Core.width, h = Core.height;
         GL20.glUniform4f(gu[1], u[0] * 2F / w, u[1] * 2F / h, u[2] - u[0], u[3] - u[1]);
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + cloudUnit);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, CloudLayer.tileTexture());
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }
      s.clouds = null;
      GL20.glUniform4f(gu[0], 1F, clouds ? 1F : 0F, s.sizeW, s.sizeH);
      if (linear == 0) {
         linear = linearSampler();
      }
      GL33.glBindSampler(0, linear);
      GL11.glDisable(GL11.GL_BLEND);
      bound = true;
   }

   private static int linearSampler() {
      int s = GL33.glGenSamplers();
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE); // the game's wrap for its framebuffers
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
      return s;
   }
}
