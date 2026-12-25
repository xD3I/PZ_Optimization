package pzopt;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;

/** LiquidLab scene=glass (liquidGlass): the game's own wall and window pictures round a yard, in the rain. sprites=<dir of PNGs by tile name>. */
final class LiquidLabGlass {
   static String dir = "build/clips/sprites", from = ""; // from=in: the walls are seen from the room, the rain is on their far side
   static float rain = 0.7F, stop = 1e9F, wet = 0.7F, lit = 0.8F, inner = 0.25F;
   private static final java.util.HashMap<String, Integer> TEX = new java.util.HashMap<>();

   private static int tex(String name) throws Exception {
      Integer had = TEX.get(name); if (had != null) return had;
      BufferedImage im = javax.imageio.ImageIO.read(Path.of(dir, name + ".png").toFile()); int w = im.getWidth(), h = im.getHeight();
      ByteBuffer b = BufferUtils.createByteBuffer(w * h * 4); for (int i = 0; i < w * h; i++) { int c = im.getRGB(i % w, i / w); b.put((byte)(c >> 16)).put((byte)(c >> 8)).put((byte)c).put((byte)(c >>> 24)); } b.flip();
      int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR); GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST); TEX.put(name, t); return t;
   }

   static final String[] NORTH = {"fixtures_windows_01_25", "fixtures_windows_01_1", "fixtures_windows_white_13", "walls_commercial_01_65", "fixtures_doors_01_113", "location_restaurant_diner_01_12", "fixtures_windows_01_9"};
   static final String[] WEST = {"fixtures_windows_01_24", "fixtures_windows_01_56", "fixtures_windows_white_16", "walls_commercial_01_64"};

   static void run(LiquidGpu.Params q, int fbo, int W, int H, int fps, float[] shots, String out, boolean video, int dev) throws Exception {
      int prog = Shaders.program("sprite", V, F), n = NORTH.length + WEST.length, frames = (int)Math.ceil(shots[shots.length - 1] * fps) + 1, next = 0;
      LiquidGlassGpu.Frame f = new LiquidGlassGpu.Frame(); int[] tiles = new int[n]; float[] iso = new float[n * 4];
      for (int i = 0; i < n; i++) {
         boolean north = i < NORTH.length; int t = i * 5 % LiquidGlassGpu.TILES; tiles[i] = t; int o = t * LiquidGlassGpu.PANE * 4; float[] p = f.pane; float cx = north ? i : 0F, cy = north ? 0F : i - NORTH.length;
         p[o] = 1F; p[o + 1] = 2.4494898F; p[o + 2] = LiquidGlassGpu.TW; p[o + 3] = LiquidGlassGpu.TH / 2.4494898F; p[o + 4] = 0F; p[o + 5] = 1F; p[o + 6] = rain; p[o + 7] = 100 + i * 37; p[o + 8] = 2.44F; p[o + 10] = wet;
         p[o + 12] = cx; p[o + 13] = cy; p[o + 14] = 0F; p[o + 15] = north ? 0F : 1F; p[o + 16] = p[o + 17] = p[o + 18] = 0F; p[o + 19] = 1F;
         // the whole picture: 128 x 256 px, the corner at (64, 192)
         float[] r = {-1F, -6F, 1F, 2F}; System.arraycopy(r, 0, iso, i * 4, 4);
         LiquidGlassGpu.Fresh h = new LiquidGlassGpu.Fresh(); h.tile = t; h.tex = tex(north ? NORTH[i] : WEST[i - NORTH.length]); System.arraycopy(r, 0, h.iso, 0, 4); h.uv[0] = h.uv[1] = 0F; h.uv[2] = h.uv[3] = 1F; f.fresh.add(h); f.step[f.nStep++] = t;
      }
      for (int i = 0; i < q.light.length; i++) q.light[i] = 0x9F000000 | (int)(255 * lit) * 0x10101;
      for (int l = 0; l < 2; l++) for (int k = -1; k < 20; k++) { q.light[(k + q.anchorX & 63) | (q.anchorY - 1 & 63) << 6 | l << 12] = 0x9F000000 | (int)(255 * inner) * 0x10101; q.light[(q.anchorX - 1 & 63) | (k + q.anchorY & 63) << 6 | l << 12] = 0x9F000000 | (int)(255 * inner) * 0x10101; }
      q.nEvents = 0; q.live = false; q.filmLive = true;
      f.dirty = true; BufferedImage strip = new BufferedImage(W * shots.length, H, 1); double t = 0; int[] qr = new int[2]; GL15.glGenQueries(qr); long[] sum = new long[2]; int nq = 0;
      Process ff = !video ? null : new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr0", "-s", W + "x" + H, "-r", "" + fps, "-i", "-", "-c:v", "libx264", "-crf", "14", "-pix_fmt", "yuv420p", out + ".mp4").redirectError(ProcessBuilder.Redirect.INHERIT).start();
      for (int k = 0; k < frames; k++) {
         q.frame = k; q.time = t; q.dt = 1F / fps; LiquidGpu.sim(q); q.world = null; q.light = null; q.land = false;
         f.dt = 1F / fps; f.nWarm = 0; if (k < 12) { f.nWarm = f.nStep; System.arraycopy(f.step, 0, f.warm, 0, f.nStep); }
         if (t >= stop && f.pane[tiles[0] * LiquidGlassGpu.PANE * 4 + 6] > 0F) { for (int i : tiles) f.pane[i * LiquidGlassGpu.PANE * 4 + 6] = 0F; f.dirty = true; }
         boolean tm = k > 20 && k < 200; if (tm) GL33.glBeginQuery(GL33.GL_TIME_ELAPSED, qr[0]);
         LiquidGlassGpu.sim(f); if (tm) GL33.glEndQuery(GL33.GL_TIME_ELAPSED); f.fresh.clear(); f.dirty = false;
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); GL11.glViewport(0, 0, W, H); GL11.glDepthMask(true); GL11.glColorMask(true, true, true, true); GL11.glClearColor(0.21F * lit, 0.22F * lit, 0.20F * lit, 1F); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
         GL11.glDisable(GL11.GL_DEPTH_TEST); GL11.glDisable(GL11.GL_ALPHA_TEST); GL11.glEnable(GL11.GL_BLEND); GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA); GL20.glUseProgram(prog); GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL20.glUniform4f(GL20.glGetUniformLocation(prog, "uMapA"), q.map[0], q.map[1], q.map[2], q.map[3]); GL20.glUniform2f(GL20.glGetUniformLocation(prog, "uVp"), W, H);
         for (int pass = 0; pass < 3; pass++) for (int i = 0; i < n; i++) {
            boolean north = i < NORTH.length; String s = north ? NORTH[i] : WEST[i - NORTH.length]; if (pass == 1 && !s.startsWith("fixtures_windows")) continue;
            GL20.glUniform3f(GL20.glGetUniformLocation(prog, "uAt"), north ? i : 0F, north ? 0F : i - NORTH.length, pass == 0 ? north ? 1F : 2F : 0F); GL20.glUniform1f(GL20.glGetUniformLocation(prog, "uLit"), pass == 0 ? inner : lit);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex(pass == 0 ? "walls_exterior_house_01_0" : pass == 1 ? north ? "walls_exterior_house_01_9" : "walls_exterior_house_01_8" : s)); GL30.glBindVertexArray(VAO == 0 ? VAO = GL30.glGenVertexArrays() : VAO); GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
         }
         if (tm) GL33.glBeginQuery(GL33.GL_TIME_ELAPSED, qr[1]);
         LiquidGlassGpu.draw(q, tiles, iso, n, true, dev); if (tm) { GL33.glEndQuery(GL33.GL_TIME_ELAPSED); sum[0] += GL33.glGetQueryObjecti64(qr[0], GL15.GL_QUERY_RESULT); sum[1] += GL33.glGetQueryObjecti64(qr[1], GL15.GL_QUERY_RESULT); nq++; }
         t += 1.0 / fps; int e; while ((e = GL11.glGetError()) != 0) { System.out.println("GL error 0x" + Integer.toHexString(e) + " frame " + k); if (k > 4) System.exit(1); }
         boolean shot = next < shots.length && t >= shots[next]; if (!shot && !video) continue;
         ByteBuffer b = BufferUtils.createByteBuffer(W * H * 4); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); GL11.glReadPixels(0, 0, W, H, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, b); byte[] row = new byte[W * H * 4]; for (int y = 0; y < H; y++) { b.position((H - 1 - y) * W * 4); b.get(row, y * W * 4, W * 4); }
         if (video) ff.getOutputStream().write(row);
         if (shot) { for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { int o = (y * W + x) * 4; strip.setRGB(next * W + x, y, (row[o + 2] & 255) << 16 | (row[o + 1] & 255) << 8 | row[o] & 255); } next++; }
      }
      if (video) { ff.getOutputStream().close(); ff.waitFor(); }
      javax.imageio.ImageIO.write(strip, "png", new java.io.File(out + ".png"));
      if (nq > 0) System.out.printf("GPU us a frame (%d frames, %d panes): steps %.1f, drawing %.1f; %s%n", nq, n, sum[0] / 1e3 / nq, sum[1] / 1e3 / nq, LiquidGlassGpu.describe());
   }

   private static int VAO;
   private static final String V = """
      #version 430
      uniform vec4 uMapA; uniform vec2 uVp; uniform vec3 uAt; out vec2 q; flat out int k;
      void main() { vec2 c = vec2(gl_VertexID & 1, gl_VertexID >> 1); q = c; k = int(uAt.z); vec2 i = vec2(uAt.x - uAt.y - 1.0 + 2.0 * c.x, uAt.x + uAt.y - 6.0 + 8.0 * c.y); gl_Position = vec4((i - uMapA.yw) / uMapA.xz / uVp * 2.0 - 1.0, 0.0, 1.0); }
      """;
   private static final String F = """
      #version 430
      in vec2 q; flat in int k; uniform sampler2D tex; uniform float uLit; out vec4 o;
      void main() { vec2 p = q * vec2(128.0, 256.0);
         if (k > 0) { float u = k == 1 ? (p.x - 64.0) / 64.0 : (64.0 - p.x) / 64.0, h = (192.0 + 32.0 * u - p.y) / 192.0; if (u < 0.0 || u > 1.0 || h < 0.0 || h > 1.0) discard; float b = 0.55 + 0.45 * step(0.45, h); o = vec4(vec3(0.62, 0.56, 0.47) * b * uLit * (0.9 + 0.2 * step(0.5, fract(u * 4.0 + h))), 1.0); return; }
         o = texture(tex, q); o.rgb *= uLit; }
      """;
}
