package pzopt;

import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.*;

/** LiquidLab scene=car (liquidCars): one of the game's own vehicle bodies on open ground: hit by blood, rained on, as if it drove. */
final class LiquidLabCar {
   static String name = "Vehicles_CarNormal";
   static float heading = 90F, speed = 0F, soak = 0F, lit = 1F, dim = 1F; // dim: the light and the sky the water gets, of the paint's
   static final Vector3f EXT = new Vector3f(1.62F, 1.18F, 4.74F), COM = new Vector3f(0F, 0.55F, 0F);
   private static final LiquidCars.Car CAR = new LiquidCars.Car(null);
   private static final LiquidCars.Frame FRAME = new LiquidCars.Frame();
   private static final Matrix4f MESH = new Matrix4f();
   private static float[] corners; private static LiquidGlassCars.Info info; private static final LiquidGlass.Pane[] PANES = new LiquidGlass.Pane[4]; private static final LiquidGlassGpu.Frame GLASS = new LiquidGlassGpu.Frame(); private static int windows, glassFrames;
   private static int vao, count, wet, body, paint;
   private static float back, run;

   static String skin = ""; // skin=: the paint's file, when it is not named as the model is

   private static Path paint(Path dir) throws Exception {
      String want = skin.isEmpty() ? name.toLowerCase().replace("vehicles_", "vehicle_") + "shell.png" : skin.toLowerCase();
      try (var l = Files.list(dir)) {
         return l.filter(f -> f.getFileName().toString().equalsIgnoreCase(want)).findFirst().orElseThrow(() -> new java.io.FileNotFoundException(want + " in " + dir));
      }
   }

   static void make() throws Exception {
      String pz = System.getProperty("pz");
      System.loadLibrary("jassimp64");
      jassimp.Jassimp.setLibraryLoader(new jassimp.JassimpLibraryLoader() { @Override public void loadLibrary() { } });
      jassimp.AiScene sc = jassimp.Jassimp.importFile(pz + "/media/models_X/vehicles/" + name + ".fbx", EnumSet.of(jassimp.AiPostProcessSteps.TRIANGULATE, jassimp.AiPostProcessSteps.PRE_TRANSFORM_VERTICES));
      int n = 0;
      for (jassimp.AiMesh m : sc.getMeshes()) n += m.getNumFaces() * 3;
      FloatBuffer b = BufferUtils.createFloatBuffer(n * 8);
      float[] lo = {1e9F, 1e9F, 1e9F}, hi = {-1e9F, -1e9F, -1e9F};
      for (jassimp.AiMesh m : sc.getMeshes()) for (int f = 0; f < m.getNumFaces(); f++) for (int k = 0; k < 3; k++) {
         int v = m.getFaceVertex(f, k); float[] p = {m.getPositionX(v), m.getPositionY(v), m.getPositionZ(v)};
         for (int i = 0; i < 3; i++) { lo[i] = Math.min(lo[i], p[i]); hi[i] = Math.max(hi[i], p[i]); }
         b.put(p).put(m.getNormalX(v)).put(m.getNormalY(v)).put(m.getNormalZ(v)).put(m.getTexCoordU(v, 0)).put(1F - m.getTexCoordV(v, 0));
      }
      b.flip(); count = n; corners = new float[n * 5]; for (int i = 0; i < n; i++) { for (int k = 0; k < 3; k++) corners[i * 5 + k] = b.get(i * 8 + k); corners[i * 5 + 3] = b.get(i * 8 + 6); corners[i * 5 + 4] = b.get(i * 8 + 7); }
      float[] d = {hi[0] - lo[0], hi[1] - lo[1], hi[2] - lo[2]}; int z = d[0] > d[1] && d[0] > d[2] ? 0 : d[1] > d[2] ? 1 : 2, y = -1; for (int i = 0; i < 3; i++) if (i != z && (y < 0 || d[i] < d[y])) y = i; int x = 3 - y - z;
      float s = EXT.z / d[z]; MESH.zero(); // the longest side is z (the files look backwards), the lowest y
      MESH.set(x, 0, s).set(y, 1, s).set(z, 2, -s).m33(1F).m30(-s * (lo[x] + hi[x]) / 2F).m31(COM.y - EXT.y / 2F - s * lo[y]).m32(s * (lo[z] + hi[z]) / 2F);
      System.out.printf("%s: %d triangles, sides %s, axes x %d y %d z %d%n", name, n / 3, java.util.Arrays.toString(d), x, y, z);
      vao = GL30.glGenVertexArrays(); GL30.glBindVertexArray(vao); GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers()); GL15.glBufferData(GL15.GL_ARRAY_BUFFER, b, GL15.GL_STATIC_DRAW);
      int[] size = {3, 3, 2, 2}, off = {0, 12, 24, 24}; for (int i = 0; i < 4; i++) { GL20.glVertexAttribPointer(i, size[i], GL11.GL_FLOAT, false, 32, off[i]); GL20.glEnableVertexAttribArray(i); }
      GL30.glBindVertexArray(0);
      CarGlass.noCompileCheck = true;
      String v = LiquidCarsGpu.patchVert("lab", CarGlass.patchVert("lab", Files.readString(Path.of(pz, "media/shaders/vehicle_multiuv_static.vert"))));
      wet = Shaders.program("wet car", v, LiquidCarsGlsl.BODY_F); body = Shaders.program("car", v, BODY);
      java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(paint(Path.of(pz, "media/textures/Vehicles")).toFile());
      java.nio.ByteBuffer t = BufferUtils.createByteBuffer(im.getWidth() * im.getHeight() * 4); for (int i = 0; i < im.getWidth() * im.getHeight(); i++) { int c = im.getRGB(i % im.getWidth(), i / im.getWidth()); t.put((byte)(c >> 16)).put((byte)(c >> 8)).put((byte)c).put((byte)(c >>> 24)); } t.flip();
      paint = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, paint); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, im.getWidth(), im.getHeight(), 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, t); GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D); GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      glass(pz, im);
      LiquidCarsGpu.labMesh = MESH; CAR.slot = 3; CAR.gen = 1; CAR.bloody = true;
   }

   /** The windows (liquidGlass), from the mask that belongs to the paint. */
   private static void glass(String pz, java.awt.image.BufferedImage im) throws Exception {
      String want = (skin.isEmpty() ? name.toLowerCase().replace("vehicles_", "vehicle_") : skin.toLowerCase().replaceAll("_?shell\\.png|\\.png", "")) + "_mask.png"; Path mask; try (var l = Files.list(Path.of(pz, "media/textures/Vehicles"))) { mask = l.filter(f -> f.getFileName().toString().equalsIgnoreCase(want)).findFirst().orElse(null); }
      if (mask == null) { System.out.println("no " + want + ": no windows"); return; }
      java.awt.image.BufferedImage mk = javax.imageio.ImageIO.read(mask.toFile()); int w = mk.getWidth(), h = mk.getHeight(); byte[] cls = CarGlass.classify(bytes(mk), w, h, bytes(im), im.getWidth(), im.getHeight(), new CarGlass.GlassMap());
      info = LiquidGlassCars.build(corners, cls, w, h, MESH); java.nio.ByteBuffer c = BufferUtils.createByteBuffer(cls.length); c.put(cls).flip(); windows = LiquidGpu.tex2(GL30.GL_R8, w, h); GL11.glBindTexture(GL11.GL_TEXTURE_2D, windows); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1); GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, w, h, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, c); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4); GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      for (int k = 0; k < 4; k++) if (info.side[k] != null) { LiquidGlassCars.Side d = info.side[k]; System.out.printf("window side %d: %.2f x %.2f m%n", k, d.lenU, d.lenV); PANES[k] = new LiquidGlass.Pane(); PANES[k].tile = 20 + k; LiquidGlassGpu.Fresh f = new LiquidGlassGpu.Fresh(); f.tile = 20 + k; f.mask = d.mask; GLASS.fresh.add(f); }
   }

   private static java.nio.ByteBuffer bytes(java.awt.image.BufferedImage im) {
      java.nio.ByteBuffer t = BufferUtils.createByteBuffer(im.getWidth() * im.getHeight() * 4); for (int i = 0; i < im.getWidth() * im.getHeight(); i++) { int c = im.getRGB(i % im.getWidth(), i / im.getWidth()); t.put((byte)(c >> 16)).put((byte)(c >> 8)).put((byte)c).put((byte)(c >>> 24)); } return t.flip();
   }

   static void wounds(LiquidSource src, boolean fl, LiquidGpu.Params q, float much) {
      src.wound(fl, q.spacing, 5.6F, 4.4F, 1.3F, -0.9F, -0.3F, 1F, 1.6F, much); // against the side that faces the camera
      src.wound(fl, q.spacing, 3.2F, 6.9F, 1.5F, 0.1F, -0.95F, 1.4F, 2F, much); // over one end
      src.jet(0, fl, q.spacing, 3.7F, 3.4F, 2.2F, 0.1F, 0.1F, -0.5F, 0.03F, 1.2F, 0F, 1F, 0.05F, 0.012F, 400F); // onto the roof
   }

   static void frame(LiquidGpu.Params q, double t, float dt, int f, float rain, int drops) {
      LiquidCars.Shot s = FRAME.shots[0]; double a = Math.toRadians(heading); float c = (float)Math.cos(a), n = (float)Math.sin(a);
      Vector3f vel = new Vector3f(c, n, 0F).mul(speed);
      s.car = CAR; s.slot = CAR.slot; s.gen = CAR.gen; s.bloody = s.steps = true; s.soak = soak; s.rain = drops > 0 ? 0.6F : 0F; back = (back + dt * Math.max(0F, speed - 4F) * 0.03F) % 512F; run = (run + dt * 0.19F) % 512F; s.back = back; s.run = run;
      s.wx = q.anchorX + 3.6; s.wy = q.anchorY + 3.6;
      LiquidCars.fill(s.m, s.slot, new float[] {-n, c, 0F, 0F, 0F, 1F, c, n, 0F}, EXT, COM, 0.289F, 0F, vel, new Vector3f(), speed > 1.5F, true);
      s.m[20] = s.m[21] = 0F; for (int i = 32; i < 36; i++) s.m[i] = 1F;
      FRAME.n = 1; FRAME.time = t; FRAME.dt = dt; FRAME.rainNow = s.rain; System.arraycopy(q.sun, 0, FRAME.sun, 0, 4); System.arraycopy(q.sky, 0, FRAME.sky, 0, 4); for (int i = 0; i < 3; i++) FRAME.sky[i] *= dim;
      java.util.Arrays.fill(s.glass, -1); s.info = info; if (info != null && soak > 0F) {
         GLASS.nStep = GLASS.nWarm = 0; GLASS.dt = dt; for (int k = 0; k < 4; k++) if (PANES[k] != null) { LiquidGlass.Pane p = PANES[k]; LiquidGlass.lay(s, info.side[k], k, s.rain > 0F ? LiquidLabGlass.rain : 0F, p); p.at[6] = p.rain; p.at[10] = soak; p.at[7] = 77 + k * 91; System.arraycopy(p.at, 0, GLASS.pane, p.tile * LiquidGlassGpu.PANE * 4, LiquidGlassGpu.PANE * 4); GLASS.step[GLASS.nStep++] = p.tile; if (glassFrames < 12) GLASS.warm[GLASS.nWarm++] = p.tile; s.glass[k] = p.tile; }
         glassFrames++; LiquidGlassGpu.sim(GLASS); GLASS.fresh.clear();
      }
      if (f % 60 == 5 && PANES[0] != null) System.out.printf("car t %.1f drops %d s.rain %.2f pane rain %.2f pull %.2f %.2f%n", t, drops, s.rain, PANES[0].at[6], PANES[0].at[4], PANES[0].at[5]);
      LiquidCarsGpu.begin(FRAME).render(); LiquidCarsGpu.lab(s);
   }

   static void draw(LiquidGpu.Params q, int w, int h) {
      LiquidCars.Shot s = FRAME.shots[0]; float[] m = s.m, p = q.map; float L = 2.4494898F, ox = 3.6F, oy = 3.6F;
      Matrix4f g = new Matrix4f(m[4], m[5], m[6], 0F, m[8], m[9], m[10], 0F, m[12], m[13], m[14], 0F, ox, oy, m[2], 1F);
      float a = 2F / (p[0] * w), b = 2F / (p[2] * h), d = 2F / p[4];
      Matrix4f v = new Matrix4f(a, b, d, 0F, -a, b, d, 0F, 0F, -6F / L * b, 2F / L * d, 0F, -p[1] * a - 1F, -p[3] * b - 1F, -p[5] * d - 1F, 1F).mul(g).mul(MESH);
      GL30.glBindVertexArray(vao); GL11.glEnable(GL11.GL_DEPTH_TEST); GL11.glDepthMask(true); GL11.glDepthFunc(GL11.GL_LEQUAL); GL11.glDisable(GL11.GL_BLEND);
      GL20.glUseProgram(body); matrices(body, v); GL20.glUniform1f(GL20.glGetUniformLocation(body, "uLit"), lit); GL13.glActiveTexture(GL13.GL_TEXTURE0); GL11.glBindTexture(GL11.GL_TEXTURE_2D, paint);
      GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, count);
      GL20.glUseProgram(wet); matrices(wet, v);
      if (LiquidCarsGpu.bakes(wet, null)) { for (int k = 0; k < 5; k++) { LiquidCarsGpu.chart(k); GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, count); } LiquidCarsGpu.baked(); }
      if (LiquidCarsGpu.look(wet, null, null, windows, 1F, lit * dim, lit * dim, lit * dim)) { GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, count); LiquidCarsGpu.looked(); }
      GL11.glDisable(GL11.GL_ALPHA_TEST); GL20.glUseProgram(0); GL30.glBindVertexArray(0);
   }

   private static void matrices(int p, Matrix4f v) {
      FloatBuffer f = BufferUtils.createFloatBuffer(16); v.get(f); GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(p, "ModelViewProjection"), false, f);
      new Matrix4f().get(f); GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(p, "transform"), false, f); MESH.get(f); GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(p, "pzGlassM"), false, f); GL20.glUniform1i(GL20.glGetUniformLocation(p, "pzShapeOn"), 0);
   }

   private static final String BODY = """
      #version 430
      in vec3 pzGN; in vec2 texCoords; out vec4 o; uniform sampler2D tex; uniform float uLit;
      void main() { vec4 t = texture(tex, texCoords); vec3 n = normalize(pzGN); o = vec4(mix(vec3(0.62, 0.66, 0.70), vec3(1.0), 0.0) * t.rgb * (0.55 + 0.35 * max(n.y, 0.0) + 0.1 * n.x) * uLit, 1.0); }
      """;
}
