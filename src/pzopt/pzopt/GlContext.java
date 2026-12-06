package pzopt;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.KHRParallelShaderCompile;

/**
 * glNoError (2026-12-05, the Minecraft-mod techniques pass, Sodium's "no error context"): the window's GL context is asked
 * for with GLFW_CONTEXT_NO_ERROR (KHR_no_error). The driver may then skip the checks that raise GL errors; a call that
 * would have raised one has undefined behaviour instead, and glGetError reports nothing. Stock never reads glGetError in a
 * release launch (PZGLUtil's checks are compiled out; RenderThread reads it only inside its exception logger). Ours does in
 * a few probes that fall back when a call fails (FogPass's depth attachment, blit and mipmap probes, Dlss, Hdr, GifTextures,
 * CoreGl): with the key on those probes read "no error", so the key is for drivers where the probed calls are known to work.
 * Never set in a debug launch (Core.debug asks for a debug context, which is the opposite request). GLFW ignores the hint
 * where the window system has no create_context_no_error extension; when the window cannot be made with it the stock
 * context is made instead ({@link #retryWithoutNoError}). {@link #created} logs what the context really is.
 *
 * shaderParallelCompile: the same place sets KHR_parallel_shader_compile's thread count once the context exists.
 */
public final class GlContext {
   private static boolean hinted, fellBack;
   /** The context really is a no-error one (render thread, after {@link #created}). */
   public static boolean noError;
   /** KHR / ARB_parallel_shader_compile is there and switched on. */
   public static boolean parallelCompile;

   private GlContext() {
   }

   /** Display.create, before glfwCreateWindow (after glfwDefaultWindowHints). */
   public static void windowHints() {
      hinted = false;
      if (!Config.GL_NO_ERROR || fellBack || zombie.core.Core.debug) {
         return;
      }
      try {
         GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_NO_ERROR, GLFW.GLFW_TRUE);
         hinted = true;
      } catch (Throwable t) {
         Log.warn("glNoError: hint not set (" + t + ")");
      }
   }

   /** Display.create: no window came back. True = the hint is withdrawn, create the window again. */
   public static boolean retryWithoutNoError() {
      if (!hinted) {
         return false;
      }
      hinted = false;
      fellBack = true;
      Log.warn("glNoError: no window with a no-error context, the stock context instead");
      try {
         GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_NO_ERROR, GLFW.GLFW_FALSE);
      } catch (Throwable t) {
         Log.warn("glNoError: hint not withdrawn (" + t + ")");
      }
      return true;
   }

   /** Display.create, the context is current and its capabilities exist. */
   public static void created() {
      try {
         int flags = GL.getCapabilities().OpenGL30 ? GL11.glGetInteger(GL30.GL_CONTEXT_FLAGS) : 0;
         noError = (flags & 0x8) != 0; // GL_CONTEXT_FLAG_NO_ERROR_BIT
         if (Config.GL_NO_ERROR || Config.INSTRUMENT) {
            Log.info("gl context: glNoError=" + Config.GL_NO_ERROR + " hinted=" + hinted + " fellBack=" + fellBack + " flags=0x" + Integer.toHexString(flags)
               + " no-error context=" + noError + " KHR_no_error=" + GL.getCapabilities().GL_KHR_no_error + " (" + GL11.glGetString(GL11.GL_VERSION) + ")");
         }
         boolean khr = GL.getCapabilities().GL_KHR_parallel_shader_compile, arb = GL.getCapabilities().GL_ARB_parallel_shader_compile;
         if (Config.SHADER_PARALLEL_COMPILE && (khr || arb)) {
            if (khr) {
               KHRParallelShaderCompile.glMaxShaderCompilerThreadsKHR(0xFFFFFFFF);
            } else {
               org.lwjgl.opengl.ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(0xFFFFFFFF);
            }
            parallelCompile = true;
         }
         if (Config.SHADER_PARALLEL_COMPILE || Config.INSTRUMENT) {
            Log.info("gl context: shaderParallelCompile=" + Config.SHADER_PARALLEL_COMPILE + " KHR_parallel_shader_compile=" + khr + " ARB=" + arb + " on=" + parallelCompile);
         }
      } catch (Throwable t) {
         Log.warn("gl context: " + t);
      }
   }
}
