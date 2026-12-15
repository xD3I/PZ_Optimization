package pzopt;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import zombie.core.SpriteRenderer;
import zombie.core.textures.TextureDraw;

/**
 * The crash at {@code atio6axx.dll+0xc0ead5} was none of the causes guessed below (d4eh, 2026-12-15): the driver dies on a draw with
 * GL_ALPHA_TEST on (the sprite renderer leaves it on) and a fragment shader without a colour output 0. The depth-only shaders
 * write alpha 1 now; {@code FragmentOutputTest} keeps every fragment shader that way. amdDepth32f / amdDepthCopy were aimed at that
 * same crash; amdCloudNoBindless works around another one, in the driver's shader compiler.
 *
 * <p>Work-arounds for AMD's OpenGL driver on Windows (2026-12-14, issues #101 / #143, Discord reports of RX 9060 XT / 7900 XTX /
 * 9070 XT): the game dies inside atio6axx.dll (0xc0000005, offset 0xc0ead5 on driver 32.0.32029.2010) at the first frame
 * of sun shadows, of the fog pass or of the god rays, and during the world load with cloud shadows. No AMD card on Windows
 * here: each switch below is a guess at one cause, on by default only on AMD + Windows (auto), so a player can bisect them
 * in {@code Zomboid/pzopt/options.ini} ({@code key=on|off|auto}).
 * <ul>
 * <li>{@code amdDepth32f}: the scene depth texture (FogPass.sceneDepthAsTexture) as DEPTH32F_STENCIL8. AMD hardware has no
 * 24-bit depth (their Vulkan drivers do not offer D24S8): the GL driver emulates it and converts on every sampled read; the
 * three first-frame crashes all sample that texture.</li>
 * <li>{@code amdDepthCopy}: passes that sample the scene depth read a copy (a depth / stencil blit into a texture of our own)
 * instead of the world framebuffer's own attachment; the capsule shadows, the fog composite and the outline read it while
 * drawing into that framebuffer (a rendering feedback loop, undefined in GL; NVIDIA and Mesa tolerate it).</li>
 * <li>{@code amdCloudNoBindless}: the cloud shadows' chunk composite without bindless handles (the texture-bind path). The
 * crash dump of a cloud-shadow load (d4eh, 2026-12-07) is a null read in the driver's own shader compiler thread
 * ("lpc_fragment_"), compiling our patched composite; the bindless constructs are what only that patch adds.</li>
 * </ul>
 * Render thread only (the GL vendor is read once, with the context current).
 */
public final class AmdSafe {
   private AmdSafe() {
   }

   private static volatile int amdWindows = -1; // -1 unknown, 0 no, 1 yes
   private static boolean logged;

   /** The context's vendor is AMD's driver and the OS is Windows (render thread, context current). */
   static boolean amdWindows() {
      int v = amdWindows;
      if (v < 0) {
         String vendor = "";
         String renderer = "";
         try {
            vendor = String.valueOf(GL11.glGetString(GL11.GL_VENDOR));
            renderer = String.valueOf(GL11.glGetString(GL11.GL_RENDERER));
         } catch (Throwable t) {
            // (no context: not AMD as far as we know)
         }
         v = isAmdWindows(vendor, renderer, System.getProperty("os.name", "")) ? 1 : 0;
         if (vendor.isEmpty() || vendor.equals("null")) {
            return false; // no GL context on this thread: ask again from the render thread
         }
         amdWindows = v;
         boolean t = Overrides.enabled() && traceMode() > 0;
         traceLive = t ? 1 : 0;
         tracing = t;
         if (!logged) {
            logged = true;
            Log.info("amd safe: vendor \"" + vendor + "\", renderer \"" + renderer + "\", AMD on Windows " + (v == 1)
               + "; amdDepth32f " + mode(Config.AMD_DEPTH_32F) + " (" + on(Config.AMD_DEPTH_32F) + "), amdDepthCopy " + mode(Config.AMD_DEPTH_COPY)
               + " (" + on(Config.AMD_DEPTH_COPY) + "), amdCloudNoBindless " + mode(Config.AMD_CLOUD_NO_BINDLESS) + " (" + on(Config.AMD_CLOUD_NO_BINDLESS) + "), amdTrace " + mode(Config.AMD_TRACE) + " (" + (traceMode() > 0) + ")");
         }
      }
      return v == 1;
   }

   static boolean isAmdWindows(String vendor, String renderer, String os) {
      String v = vendor == null ? "" : vendor.toLowerCase(java.util.Locale.ROOT);
      String r = renderer == null ? "" : renderer.toLowerCase(java.util.Locale.ROOT);
      boolean amd = v.contains("ati technologies") || v.contains("advanced micro devices") || v.equals("amd") || v.startsWith("amd ")
         || r.contains("radeon");
      boolean mesa = r.contains("mesa") || r.contains("llvmpipe") || r.contains("zink"); // Mesa on Windows (rare): not AMD's driver
      return amd && !mesa && os != null && os.toLowerCase(java.util.Locale.ROOT).startsWith("windows");
   }

   private static String mode(String m) {
      return m == null ? "auto" : m.trim().toLowerCase(java.util.Locale.ROOT);
   }

   /** A switch: on / off, else auto = on for AMD on Windows. */
   static boolean on(String m) {
      boolean amd = amdWindows(); // (also prints the one summary line, forced switches included)
      String s = mode(m);
      if (s.equals("on") || s.equals("true") || s.equals("1")) {
         return true;
      }
      if (s.equals("off") || s.equals("false") || s.equals("0")) {
         return false;
      }
      return amd;
   }

   static boolean depth32f() {
      return Overrides.enabled() && on(Config.AMD_DEPTH_32F);
   }

   static boolean depthCopy() {
      return Overrides.enabled() && on(Config.AMD_DEPTH_COPY);
   }

   static boolean cloudNoBindless() {
      return on(Config.AMD_CLOUD_NO_BINDLESS);
   }

   // ------------------------------------------------------------------------------------------------ the depth copy

   /** {scene fbo, copy fbo, copy texture, w, h, internal format} per scene framebuffer */
   private static final ArrayList<int[]> COPIES = new ArrayList<>();
   private static long copies;
   private static final java.nio.IntBuffer VP = org.lwjgl.BufferUtils.createIntBuffer(16);
   private static boolean copyFailed;

   /**
    * Render thread: the scene depth / stencil of {@code sceneFbo} (whose depth texture is {@code sceneTex}) as it is now, in a
    * texture that is not attached to the scene framebuffer; {@code sceneTex} itself when amdDepthCopy is off or the copy is
    * refused. Leaves the framebuffer bindings, scissor and masks as they were.
    */
   static int fresh(int sceneFbo, int sceneTex) {
      if (sceneTex == 0 || sceneFbo <= 0 || copyFailed || !depthCopy()) {
         return sceneTex;
      }
      if (tracing) {
         trace("depth copy (fbo " + sceneFbo + (sharing && sharedTex != 0 ? ", shared" : "") + ")");
      }
      if (sharing && sharedFbo == sceneFbo && sharedTex != 0) {
         return sharedTex; // the late group: nothing wrote depth or stencil since this frame's copy
      }
      int w = FogPass.sceneDepthWidth(sceneFbo), h = FogPass.sceneDepthHeight(sceneFbo);
      if (w <= 0 || h <= 0) {
         return sceneTex;
      }
      int[] c = null;
      for (int i = COPIES.size() - 1; i >= 0; i--) {
         int[] e = COPIES.get(i);
         if (e[0] == sceneFbo) {
            if (e[3] == w && e[4] == h) {
               c = e;
            } else {
               GL30.glDeleteFramebuffers(e[1]);
               GL11.glDeleteTextures(e[2]);
               COPIES.remove(i);
            }
         }
      }
      int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
      int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
      if (c == null) {
         c = create(sceneFbo, sceneTex, w, h);
         GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
         GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
         if (c == null) {
            copyFailed = true;
            return sceneTex;
         }
         COPIES.add(c);
      }
      if (copies < 2) {
         while (GL11.glGetError() != 0) {
            // an earlier draw's error is not the blit's (d4eh 12-14: a stale 0x506 turned the copy off)
         }
      }
      boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
      boolean depthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
      int stencilMask = GL11.glGetInteger(GL11.GL_STENCIL_WRITEMASK);
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glDepthMask(true);
      GL11.glStencilMask(0xFF);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sceneFbo);
      GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, c[1]);
      // only the viewport the passes read (the world fills the viewport, not the whole power-of-two buffer)
      GL11.glGetIntegerv(GL11.GL_VIEWPORT, VP);
      int x0 = Math.max(0, VP.get(0)), y0 = Math.max(0, VP.get(1));
      int x1 = Math.min(w, VP.get(0) + VP.get(2)), y1 = Math.min(h, VP.get(1) + VP.get(3));
      if (x1 <= x0 || y1 <= y0) {
         x0 = 0;
         y0 = 0;
         x1 = w;
         y1 = h;
      }
      GL30.glBlitFramebuffer(x0, y0, x1, y1, x0, y0, x1, y1, GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_STENCIL_BUFFER_BIT, GL11.GL_NEAREST);
      GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
      GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
      GL11.glStencilMask(stencilMask);
      GL11.glDepthMask(depthMask);
      if (scissor) {
         GL11.glEnable(GL11.GL_SCISSOR_TEST);
      }
      if (sharing) {
         sharedFbo = sceneFbo;
         sharedTex = c[2];
      }
      if (copies++ < 2) {
         int err = GL11.glGetError();
         if (err != 0) {
            Log.warn("amd safe: the depth copy blit failed (GL error 0x" + Integer.toHexString(err) + "); passes read the scene depth in place");
            copyFailed = true;
            return sceneTex;
         }
      }
      return c[2];
   }

   private static boolean sharing;
   private static int sharedFbo, sharedTex;

   /**
    * Render thread, FBORenderCell's late group (outline finish, capsule shadows, god rays, fog): none of them writes depth,
    * the outline writes its stencil codes before it takes the copy, so the first copy of the group serves the rest
    * (one blit a frame instead of four).
    */
   public static void shareBegin() {
      if (copyLive != 0) {
         SpriteRenderer.instance.drawGeneric(SHARE_BEGIN); // game thread: the window opens where the render thread reaches it
      }
   }

   public static void shareEnd() {
      if (copyLive != 0) {
         SpriteRenderer.instance.drawGeneric(SHARE_END);
      }
   }

   /** -1 not known yet (the render thread decides), 0 amdDepthCopy off: the game thread queues no window. */
   private static volatile int copyLive = -1;

   private static final TextureDraw.GenericDrawer SHARE_BEGIN = new TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         boolean on = depthCopy();
         copyLive = on ? 1 : 0;
         sharing = on;
         sharedFbo = 0;
         sharedTex = 0;
      }
   };

   private static final TextureDraw.GenericDrawer SHARE_END = new TextureDraw.GenericDrawer() {
      @Override
      public void render() {
         sharing = false;
         sharedFbo = 0;
         sharedTex = 0;
      }
   };

   private static int[] create(int sceneFbo, int sceneTex, int w, int h) {
      while (GL11.glGetError() != 0) {
      }
      int prevTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, sceneTex);
      int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
      boolean f32 = format == GL30.GL_DEPTH32F_STENCIL8;
      if (!f32 && format != GL30.GL_DEPTH24_STENCIL8) {
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
         Log.warn("amd safe: the scene depth is format 0x" + Integer.toHexString(format) + ", no copy");
         return null;
      }
      int tex = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
      GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, format, w, h, 0, GL30.GL_DEPTH_STENCIL,
         f32 ? GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV : GL30.GL_UNSIGNED_INT_24_8, (ByteBuffer)null);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_DEPTH_COMPONENT);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, prevTex);
      int fbo = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_STENCIL_ATTACHMENT, GL11.GL_TEXTURE_2D, tex, 0);
      GL11.glDrawBuffer(GL11.GL_NONE);
      GL11.glReadBuffer(GL11.GL_NONE);
      int status = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER);
      int err = GL11.glGetError();
      if (status != GL30.GL_FRAMEBUFFER_COMPLETE || err != 0) {
         GL30.glDeleteFramebuffers(fbo);
         GL11.glDeleteTextures(tex);
         Log.warn("amd safe: depth copy framebuffer incomplete (status 0x" + Integer.toHexString(status) + ", GL error 0x" + Integer.toHexString(err)
            + "); passes read the scene depth in place");
         return null;
      }
      Log.info("amd safe: depth copy " + w + "x" + h + " format 0x" + Integer.toHexString(format) + " for scene framebuffer " + sceneFbo);
      return new int[] {sceneFbo, fbo, tex, w, h, format};
   }

   // ------------------------------------------------------------------------------------------------ the GL trace

   /**
    * amdTrace (off by default; auto = AMD on Windows): for the first amdTraceSeconds of the world, every pzopt GPU pass (each pzopt drawer the
    * render thread runs, each GPU section of the frame, each god rays stage, each depth copy) first waits for the GPU to finish
    * what came before (glFinish) and then writes its name to {@code Zomboid/pzopt/gl-trace.txt}, unbuffered. The driver kills
    * the game without a Java trace; the file's last line is the pass that was running (its CPU calls or, with the next
    * glFinish, its GPU work). The file rolls over to gl-trace.old.txt at 8 MB.
    */
   public static volatile boolean tracing;
   /** -1 not known yet, 0 off (the game thread queues no marks), 1 on */
   private static volatile int traceLive = -1;
   private static long traceT0, worldT0;
   private static int traceFrame = -1;
   private static java.io.FileOutputStream traceOut;
   private static long traceBytes;
   private static File traceFile;
   private static boolean traceDone;

   /** 0 off, 1 log only, 2 glFinish + log */
   private static int traceMode() {
      String m = mode(Config.AMD_TRACE);
      if (m.equals("off") || m.equals("false") || m.equals("0")) {
         return 0;
      }
      boolean on = m.equals("on") || m.equals("true") || m.equals("1") || m.equals("finish") || m.equals("log") || amdWindows == 1;
      return !on ? 0 : m.equals("log") ? 1 : 2;
   }

   private static final class Mark extends TextureDraw.GenericDrawer {
      final String name;
      final int frame;

      Mark(String name, int frame) {
         this.name = name;
         this.frame = frame;
      }

      @Override
      public void render() {
         if (traceLive < 0) {
            amdWindows(); // decides the trace (render thread, context current): the game thread stops queueing marks when off
         }
         if (frame >= 0) {
            traceFrame = frame;
            if (worldT0 == 0L) {
               worldT0 = System.nanoTime();
            }
         }
         trace(name);
      }
   }

   /** Game thread, GpuSections.begin / end: the section's mark in the render stream (GPU sections themselves may be off). */
   public static void section(String name, boolean end) {
      if (traceLive != 0 && name != null) {
         SpriteRenderer.instance.drawGeneric(new Mark(end ? name + " end" : name, -1));
      }
   }

   /** Game thread, once a world frame (GpuSections.frame). */
   public static void frame(int frameNo) {
      if (traceLive != 0) {
         SpriteRenderer.instance.drawGeneric(new Mark("frame " + frameNo, frameNo));
      }
   }

   /** Render thread, TextureDraw: a drawer about to run (only pzopt's own are named). */
   public static void traceDrawer(Object d) {
      if (d instanceof Mark) {
         return; // writes its own line
      }
      String n = d.getClass().getName();
      if (n.startsWith("pzopt.")) {
         trace(n.substring(6));
      }
   }

   /** Render thread. */
   public static void trace(String what) {
      if (!tracing || traceDone) {
         return;
      }
      int m = traceMode();
      if (m == 0) {
         tracing = false;
         traceLive = 0;
         return;
      }
      long now = System.nanoTime();
      if (traceOut == null) {
         try {
            File dir = new File(UserOptions.zomboidDir(), "pzopt");
            dir.mkdirs();
            traceFile = new File(dir, "gl-trace.txt");
            traceOut = new java.io.FileOutputStream(traceFile, false);
            traceT0 = now;
            Log.info("amd safe: GL trace to " + traceFile.getAbsolutePath() + " for the first " + Config.AMD_TRACE_SECONDS
               + " s of the world (" + (m == 2 ? "glFinish before each pass" : "log only") + ")");
         } catch (Throwable t) {
            Log.warn("amd safe: no GL trace file: " + t);
            traceDone = true;
            tracing = false;
            traceLive = 0;
            return;
         }
      }
      if (worldT0 != 0L && now - worldT0 > Config.AMD_TRACE_SECONDS * 1_000_000_000L) {
         write("trace ended after " + Config.AMD_TRACE_SECONDS + " s of the world: no crash in that time\n");
         try {
            traceOut.close();
         } catch (Throwable t) {
            // (nothing to keep)
         }
         Log.info("amd safe: GL trace ended (" + Config.AMD_TRACE_SECONDS + " s of the world without a crash)");
         traceDone = true;
         tracing = false;
         traceLive = 0;
         return;
      }
      if (m == 2) {
         GL11.glFinish();
      }
      write((now - traceT0) / 1_000_000L + " f" + traceFrame + " " + what + "\n");
   }

   private static void write(String line) {
      try {
         byte[] b = line.getBytes(java.nio.charset.StandardCharsets.UTF_8);
         if (traceBytes + b.length > 8L << 20) {
            traceOut.close();
            File old = new File(traceFile.getParentFile(), "gl-trace.old.txt");
            old.delete();
            traceFile.renameTo(old);
            traceOut = new java.io.FileOutputStream(traceFile, false);
            traceBytes = 0L;
         }
         traceOut.write(b); // unbuffered: the bytes are the OS's once this returns, whatever kills the process next
         traceBytes += b.length;
      } catch (Throwable t) {
         traceDone = true;
         tracing = false;
         traceLive = 0;
      }
   }
}
