package pzopt;

import java.nio.*;
import java.nio.file.*;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;

/** The lab's river or pool (LiquidLab water=pool|river|bank|room): squares of water in the field, drawn by the game's own shader files with the field in them (or, stock=1, without). */
final class LiquidLabWater {
   static String kind; static boolean stock; static float night = 1F; static int prog, vbo, count; static int[] tex = new int[2];
   static final int[] CODE = new int[4096];

   static boolean water(int x, int y) {
      return switch (kind) { case "pool", "room" -> x >= 1 && x < 7 && y >= 1 && y < 6; case "river" -> x >= 1 && x < 9; case "bank" -> y >= 1 && y < 8; case "mouth" -> y >= 9 && y < 18; default -> false; };
   }

   static void world(LiquidGpu.Params q, int[] world) throws Exception {
      int[] m = new int[LiquidWatersGlsl.SPLASH]; boolean river = kind.equals("river") || kind.equals("bank") || kind.equals("mouth");
      for (int y = -26; y < 34; y++) for (int x = -26; x < 34; x++) {
         int i = (x + q.anchorX & 63) | (y + q.anchorY & 63) << 6, c = 0;
         if (water(x, y)) { c = 16 | (kind.equals("room") ? 128 : 0); world[2 * LiquidGpu.CELLS + i] = 1; }
         else if (river) { int[][] d = {{0, 0}, {0, 1}, {1, 1}, {1, 0}}; for (int k = 0; k < 4; k++) for (int j = 0; j < 4; j++) if (water(x + d[k][0] - (j & 1), y + d[k][1] - (j >> 1))) c |= 1 << k; if (c != 0) c |= 32; }
         if (c != 0 && river) c |= 64;
         world[i] = 128 | 1 | (kind.equals("room") ? 0 : 64); m[i * 2] = c; CODE[i] = c;
      }
      q.water = new LiquidWatersGpu.Water(); q.water.map = m; if (!q.ground) q.groundLevel = -1000F;
      Path dir = Path.of(System.getProperty("media", "/games/steamapps/common/ProjectZomboid/projectzomboid/media"));
      String f = Files.readString(dir.resolve("shaders/water_hq.frag")), v = Files.readString(dir.resolve("shaders/water_hq.vert"));
      prog = GL20.glCreateProgram();
      for (int k = 0; k < 2; k++) { int s = GL20.glCreateShader(k == 0 ? GL20.GL_VERTEX_SHADER : GL20.GL_FRAGMENT_SHADER); GL20.glShaderSource(s, k == 0 ? v : stock ? f : LiquidWatersGlsl.patchText(f)); GL20.glCompileShader(s);
         if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) throw new IllegalStateException(GL20.glGetShaderInfoLog(s, 4000)); GL20.glAttachShader(prog, s); }
      GL20.glLinkProgram(prog); if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) throw new IllegalStateException(GL20.glGetProgramInfoLog(prog, 4000));
      java.awt.image.BufferedImage b = javax.imageio.ImageIO.read(dir.resolve("textures/river_bottom.png").toFile());
      tex[0] = image(b.getWidth(), b.getHeight(), (x, y) -> b.getRGB(x, y)); tex[1] = image(64, 64, (x, y) -> { int g = 110 + (int)(60 * Math.sin(x * 0.2) * Math.cos(y * 0.13)) ; return 0xFF000000 | g - 30 << 16 | g << 8 | Math.min(255, g + 30); });
      FloatBuffer d = BufferUtils.createFloatBuffer(3600 * 6 * 8); count = 0; double sx = 64 * (LiquidWatersGlsl.CURRENT_X - LiquidWatersGlsl.CURRENT_Y), sy = 32 * (LiquidWatersGlsl.CURRENT_X + LiquidWatersGlsl.CURRENT_Y);
      float angle = (float)Math.atan2(-sx / 47.6, -sy / 41.6), speed = river ? (float)Math.hypot(sx / 47.6, sy / 41.6) : 0F;
      for (int y = -26; y < 34; y++) for (int x = -26; x < 34; x++) { int c = CODE[(x + q.anchorX & 63) | (y + q.anchorY & 63) << 6]; if (c == 0) continue;
         for (int k : new int[] {0, 1, 2, 0, 2, 3}) { int vx = x + (k >> 1), vy = y + (k == 1 || k == 2 ? 1 : 0); d.put((c & 16) != 0 ? 1F : (c >> k & 1)).put(angle).put(speed).put(kind.equals("room") ? 0F : 1F).put(vx).put(vy); int g = (int)(200 * night); d.put(Float.intBitsToFloat(0xFF000000 | Math.min(255, (int)(g * 1.1)) << 16 | g << 8 | g)).put(0.3F); count++; } }
      d.flip(); vbo = GL15.glGenBuffers(); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo); GL15.glBufferData(GL15.GL_ARRAY_BUFFER, d, GL15.GL_STATIC_DRAW); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
   }

   interface Px { int at(int x, int y); }

   static int image(int w, int h, Px p) {
      ByteBuffer b = BufferUtils.createByteBuffer(w * h * 4); for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int c = p.at(x, y); b.put((byte)(c >> 16)).put((byte)(c >> 8)).put((byte)c).put((byte)255); } b.flip();
      int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t); GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, w, h, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, b); return t;
   }

   static void draw(LiquidGpu.Params q, double t, float rain, float wind) {
      GL20.glUseProgram(prog); LiquidWatersGpu.look(q);
      if (!stock) LiquidWatersGpu.uniforms(prog, true, LiquidWaters.SLOPES, q.devView == 10 ? 1 : 0);
      for (int k = 0; k < 3; k++) { GL13.glActiveTexture(GL13.GL_TEXTURE0 + k); GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex[Math.min(k, 1)]); } GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL20.glUniform1i(loc("WaterGroundTex"), 0); GL20.glUniform1i(loc("WaterTextureReflectionA"), 1); GL20.glUniform1i(loc("WaterTextureReflectionB"), 2);
      // the pattern: offscreen px (64 a square across at two tiles' scale), from the window's
      float z = LiquidLab.zoom; GL20.glUniform1f(loc("WTime"), (float)t); GL20.glUniform4f(loc("WOffset"), 5000F, 3000F, LiquidLab.W * z, LiquidLab.H * z); GL20.glUniform4f(loc("WViewport"), 0F, 0F, LiquidLab.W, LiquidLab.H);
      GL20.glUniform1f(loc("WReflectionParam"), 0.5F); GL20.glUniform2f(loc("WParamWind"), (float)(t * wind * 0.4), (float)(t * wind * 0.8)); GL20.glUniform1f(loc("WParamWindSpeed"), wind); GL20.glUniform1f(loc("WParamRainIntensity"), rain);
      // x, y -> clip: px = (x - y - map1) / map0
      float ox = q.orgX, oy = q.orgY, a = 1F / q.map[0], b = 1F / q.map[2]; FloatBuffer m = BufferUtils.createFloatBuffer(16);
      float kx = 2F / LiquidLab.W, ky = 2F / LiquidLab.H, cx = (ox - oy - q.map[1]) * a, cy = (ox + oy - q.map[3]) * b;
      m.put(new float[] {a * kx, b * ky, 0, 0, -a * kx, b * ky, 0, 0, 0, 0, 1, 0, cx * kx - 1F, cy * ky - 1F, 0, 1}).flip(); GL20.glUniformMatrix4fv(loc("ModelViewProjection"), false, m);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo); int[][] at = {{2, 1, 0}, {3, 1, 4}, {4, 1, 8}, {5, 1, 12}, {0, 2, 16}, {1, 4, 24}, {6, 1, 28}};
      for (int[] e : at) { GL20.glEnableVertexAttribArray(e[0]); GL20.glVertexAttribPointer(e[0], e[1], e[0] == 1 ? GL11.GL_UNSIGNED_BYTE : GL11.GL_FLOAT, e[0] == 1, 32, e[2]); }
      GL11.glDisable(GL11.GL_DEPTH_TEST); GL11.glEnable(GL11.GL_BLEND); GL14.glBlendFuncSeparate(770, 771, 770, 771); GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, count);
      for (int[] e : at) GL20.glDisableVertexAttribArray(e[0]); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0); GL20.glUseProgram(0); GL11.glEnable(GL11.GL_DEPTH_TEST); GL11.glDisable(GL11.GL_BLEND);
   }

   static int loc(String n) { return GL20.glGetUniformLocation(prog, n); }

   /** Litres of water over the bed and of blood in the deep cells; the surface's lowest and highest, the fastest flow. */
   static String balance() {
      FloatBuffer s = BufferUtils.createFloatBuffer(512 * 512 * 4), b = BufferUtils.createFloatBuffer(512 * 512 * 2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, LiquidGpu.gState); GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, s); GL11.glBindTexture(GL11.GL_TEXTURE_2D, LiquidGpu.gBed); GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG, GL11.GL_FLOAT, b); GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      double vol = 0, blood = 0, lo = 1e9, hi = -1e9, max = 0; int n = 0, nan = 0;
      for (int i = 0; i < 512 * 512; i++) { float bed = b.get(i * 2 + 1), h = s.get(i * 4) + LiquidWatersGlsl.LEVEL_MM - bed, bl = s.get(i * 4 + 1); if (!Float.isFinite(h) || !Float.isFinite(bl)) nan++; if (bed > -0.5F || h <= 0F) continue; vol += h / 64; blood += bl / 64; double e = h + bed - LiquidWatersGlsl.LEVEL_MM; lo = Math.min(lo, e); hi = Math.max(hi, e); max = Math.max(max, bl); n++; }
      return String.format("t=water: %d texels, %.1f l (%.3f mm over the rest), blood %.3f l, most %.2f mm, surface %.2f .. %.2f mm, nan %d", n, vol, 0.0 + mean(s, b), blood, max, lo, hi, nan);
   }

   static double mean(FloatBuffer s, FloatBuffer b) { double e = 0; int n = 0; for (int i = 0; i < 512 * 512; i++) { float bed = b.get(i * 2 + 1), h = s.get(i * 4) + LiquidWatersGlsl.LEVEL_MM - bed; if (bed > -0.5F || h <= 0F) continue; e += h + bed - LiquidWatersGlsl.LEVEL_MM; n++; } return e / Math.max(1, n); }
}
