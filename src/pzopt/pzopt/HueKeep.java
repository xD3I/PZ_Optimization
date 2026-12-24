package pzopt;

import zombie.core.SceneShaderStore;
import zombie.core.opengl.RenderThread;
import zombie.core.opengl.Shader;
import zombie.iso.weather.WeatherShader;

/**
 * Bright places keep their colour ({@code brightHue}, off by default, live, 2026-12-24).
 *
 * <p>The game's screen pass ({@code screen.frag}, {@code screenWorld}) raises the contrast by 1.2 round 0.4 as its last step:
 * everything brighter than 0.93 leaves it above 1, and the screen cuts red, green and blue at 1 each on its own. A nearly
 * white surface under a coloured light then changes its hue with its brightness. Snow in the lilac light of a winter
 * afternoon (0.86, 0.79, 0.94) turned pink where it was a little brighter and white a little further on, with the edge of the
 * view cone as the border. Here a colour over the limit is divided by its largest channel instead: the hue stays, the largest
 * channel is where the cut put it. White, and everything under the limit, comes out as before.
 *
 * <p>Off, nothing of this exists: the game's program is compiled from the same text as without this class. On, a second
 * {@link WeatherShader} is compiled from the text with {@link #LINE} in it (before the colour grade and the HDR expansion are
 * appended, so both follow: the look starts from the kept colour, its own cut at 1 stays as its author set it) and stands in {@link SceneShaderStore#weatherShader} in place of the first. Colour grading's
 * tables hold the same step ({@link GradeMath#keepHue}); HDR's bloom and gain passes, which work the stock tail out again,
 * have a second program each ({@link #hdr}).
 */
public final class HueKeep {
   private HueKeep() {
   }

   private static final String ANCHOR = "return col;";
   private static final String FUNCTION = "vec3 screenWorld(in vec3 pixel, in vec3 noise) {";
   /** screen.frag's {@code util/math.h} declares scalar max only, so no vector overloads here. */
   static final String LINE = "float pzHueM = max(max(col.r, col.g), col.b); if (pzHueM > 1.0) col /= pzHueM; // pzopt: brightHue\n\t";
   private static final String HDR_ANCHOR = "  c = (mix(c, vec3(i), 0.1) - 0.4) * 1.2 + 0.4;";
   private static final String HDR_LINE = "\n  c /= max(1.0, max(max(c.r, c.g), c.b)); // brightHue";

   private static Shader stock; // game thread: the game's own program
   private static volatile Shader kept; // compiled by the render thread
   private static volatile boolean compiling, asked, failed, patched;
   private static long frames;
   private static boolean alternate = true;
   /** Is the frame being built drawn with the second program? (Game thread writes; HDR's passes read it a frame later at most.) */
   static volatile boolean on;

   static boolean wanted() {
      return Config.BRIGHT_HUE && Overrides.enabled() && !failed;
   }

   /** Game thread, once a frame ahead of the world (Darkness.frame): the program this frame's screen pass uses. */
   static void frame() {
      Shader now = SceneShaderStore.weatherShader;
      if (now == null) {
         return;
      }
      Shader k = kept;
      if (now != k) {
         stock = now;
      }
      if (Config.DEV_BRIGHT_HUE_ALTERNATE > 0 && ++frames % Config.DEV_BRIGHT_HUE_ALTERNATE == 0) {
         alternate = !alternate;
      }
      boolean want = wanted() && alternate;
      if (want && k == null) {
         if (!asked) {
            asked = true;
            RenderThread.queueInvokeOnRenderContext(HueKeep::compile);
         }
         want = false;
      }
      on = want;
      Shader use = want ? k : stock;
      if (use != now && use != null) {
         zombie.core.textures.TextureFBO world = zombie.core.Core.getInstance().getOffscreenBuffer();
         if (world != null && world.getTexture() instanceof zombie.core.textures.Texture t) {
            use.setTexture(t); // Core.StartFrame gave this frame's to the other one
         }
         SceneShaderStore.weatherShader = use;
      }
   }

   private static void compile() {
      try {
         compiling = true;
         patched = false;
         Shader s = new WeatherShader("screen");
         if (s.isCompiled() && patched) {
            kept = s;
            Log.info("bright hue: screen program " + s.getID() + " ready");
         } else {
            failed = true;
            Log.warn("bright hue: the screen program could not be made, the game's stays");
         }
      } catch (Throwable e) {
         failed = true;
         Log.warn("bright hue: " + e + "; the game's screen program stays");
      } finally {
         compiling = false;
      }
   }

   /** ShaderUnit hook, ahead of Grade's and Hdr's: the line goes in only while {@link #compile} makes the second program. */
   public static String patchShader(String fileName, String code) {
      if (!compiling || code == null || fileName == null || !fileName.replace('\\', '/').endsWith("/screen.frag")) {
         return code;
      }
      String p = patch(code);
      patched = p != null;
      return patched ? p : code;
   }

   /** The text with the line before screenWorld's return; null when the function has changed shape. */
   static String patch(String code) {
      int f = code.indexOf(FUNCTION);
      int r = f < 0 ? -1 : code.indexOf(ANCHOR, f);
      int end = f < 0 ? -1 : code.indexOf("vec3 screenNightvision(", f); // the game trims every line, so no "\n}" to look for
      return r < 0 || end < r ? null : code.substring(0, r) + LINE + code.substring(r);
   }

   /**
    * Grade's appended text: in the second program the colour read from the fused table is divided as well. The table keeps the
    * stock tail's values over 1 while the look is neutral; dividing before the bake would put a kink between its points.
    */
   static String fused(String glsl) {
      return compiling ? fusedPatch(glsl) : glsl;
   }

   static String fusedPatch(String glsl) {
      int t = glsl.indexOf("gl_FragColor = vec4(texture(pzGradeFused");
      int eol = t < 0 ? -1 : glsl.indexOf('\n', t);
      return eol < 0 ? glsl : glsl.substring(0, eol) + "\n    float pzHueM = max(max(gl_FragColor.r, gl_FragColor.g), gl_FragColor.b); if (pzHueM > 1.0) gl_FragColor.rgb /= pzHueM; // brightHue"
         + glsl.substring(eol);
   }

   /** The same step in a shader of pzopt.Hdr that works the stock tail out itself. */
   static String hdr(String frag) {
      if (!frag.contains(HDR_ANCHOR)) {
         throw new IllegalStateException("no stock tail in the shader");
      }
      return frag.replace(HDR_ANCHOR, HDR_ANCHOR + HDR_LINE);
   }

   /** GPU section names: with devBrightHueAlternate the frames with and without are timed apart. */
   public static String section(String name) {
      return Config.DEV_BRIGHT_HUE_ALTERNATE <= 0 ? name : on ? name + ".hue" : name + ".stock";
   }

   /** Live apply (Enhancements): the next frame picks the program, the grade's tables are baked again. */
   static void reconfigure() {
      Grade.reconfigure();
      Log.info("bright hue: " + (Config.BRIGHT_HUE ? "on" : "off"));
   }
}
