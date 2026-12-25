package pzopt;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.*;

/**
 * pzopt.LiquidGpu without the game: a made-up room (a tiled floor, a north and a west wall, a counter) in a hidden window.
 *    java -cp build/lab:<jar> pzopt.LiquidLab <out prefix> solver=pbf film=film surface=surface scene=hit|pour|wall|rain|corpse|reach
 *       [size=900] [zoom=0.5] [t=0.1,0.3,1,3] [fps=60] [video=1] [time=1]
 */
public final class LiquidLab {
   static int W = 1000, H = 800;
   static float zoom = 0.5F;
   static float shower = -1F, stop = 1e9F, atX = 0F, atY = 4F, pourX = -1.5F, pourY = -2F, pourT = 1e9F;
   static boolean drains = true, strike = false;
   static final java.util.ArrayList<Object[]> MOVERS = new java.util.ArrayList<>();
   static float wetFrom = 1e9F;

   /** Who walks, drives, is dragged through the picture. */
   static void movers(LiquidGpu.Params q, double t) {
      if (MOVERS.isEmpty()) return;
      LiquidTracks.frame(true, q.anchorX, q.anchorY, 0);
      for (Object[] o : MOVERS) {
         float[] m = (float[])o[0]; int[] h = (int[])o[1]; double[] last = (double[])o[2]; float dx = m[2] - m[0], dy = m[3] - m[1], d = (float)Math.hypot(dx, dy), ux = dx / d, uy = dy / d;
         double way = (t - m[4]) * m[5]; if (way < 0.0) continue; way = Math.min(way, d);
         float x0 = q.anchorX + m[0], y0 = q.anchorY + m[1], was = (float)last[0];
         if (m[6] == 0F) for (; way - last[0] >= 0.42; last[0] += 0.42, last[1] = 1 - last[1]) h[0] = LiquidTracks.walk(h[0], false, x0 + ux * (float)last[0], y0 + uy * (float)last[0], x0 + ux * (float)(last[0] + 0.42), y0 + uy * (float)(last[0] + 0.42), 0F, ux, uy, last[1] > 0.5 ? 1F : -1F, 1F, 1);
         else if (way - last[0] > (m[6] == 2F ? 0.42 : 0.05)) {
            float now = (float)way; last[0] = way;
            if (m[6] == 2F) h[0] = LiquidTracks.drag(h[0], x0 + ux * was, y0 + uy * was, x0 + ux * now, y0 + uy * now, 0F, 1F);
            else for (int w = 0; w < 4; w++) { float a = w < 2 ? 1.3F : -1.3F, b = (w & 1) == 0 ? 0.75F : -0.75F, ox = ux * a - uy * b, oy = uy * a + ux * b; h[0] = LiquidTracks.roll(h[0], w, x0 + ux * was + ox, y0 + uy * was + oy, x0 + ux * now + ox, y0 + uy * now + oy, 0F, 0.1F, 0F); }
         }
      }
   }

   /** scene=street: a street to the south, eight squares wide (x -4 .. 3), a grate at its west and one at its east kerb, a street from west to east across it (y 12 .. 19), pavements two squares wide, grass. */
   static int tiles(int x, int y) {
      boolean mouth = "mouth".equals(LiquidLabWater.kind), ns = x >= -4 && x < 4 && (!mouth || y < 9), ew = !mouth && y >= 12 && y < 20, lot = x >= 14 && x < 28 && y >= -8 && y < 8;
      int t = LiquidStreets.KNOWN | (ns || ew || lot ? LiquidStreets.ROAD : 0);
      if (!(ns || ew || lot)) {
         t |= LiquidStreets.KERB;
      }
      return t | (!drains ? 0 : x == -4 && y == 4 ? 2 << LiquidStreets.SINK : x == 3 && y == 0 ? 4 << LiquidStreets.SINK : x == 9 && y == 19 ? 3 << LiquidStreets.SINK : 0);
   }

   public static void main(String[] a) throws Exception {
      String out = a[0], solver = "pbf", film = "film", surface = "surface", scene = "hit";
      float[] shots = {0.08F, 0.25F, 0.6F, 2F}; float reload = 0F, much = 1F; // reload=T: at T seconds what lies there goes into a store on disk (pzopt.LiquidKeep), the GPU is wiped, and it comes back
      int fps = 60; boolean video = false, timing = false; int dev = 0; boolean snow = false; float rain = 0F; int drops = 0; float fall = -1F; LiquidGpu.Params q = new LiquidGpu.Params();
      for (int i = 1; i < a.length; i++) {
         String[] k = a[i].split("=", 2);
         switch (k[0]) {
            case "solver" -> solver = k[1];
            case "film" -> film = k[1];
            case "surface" -> surface = k[1];
            case "scene" -> scene = k[1];
            case "zoom" -> zoom = Float.parseFloat(k[1]);
            case "w" -> W = Integer.parseInt(k[1]);
            case "h" -> H = Integer.parseInt(k[1]);
            case "fps" -> fps = Integer.parseInt(k[1]);
            case "video" -> video = true;
            case "time" -> timing = true;
            case "blow" -> LiquidLabReach.blow = k[1]; // scene=reach: which blows (LiquidLabReach)
            case "distance" -> LiquidLabReach.reach = q.reach = Float.parseFloat(k[1]); // liquidDistancePct / 100
            case "blows" -> LiquidLabReach.blows = Integer.parseInt(k[1]);
            case "much" -> much = Float.parseFloat(k[1]); // liquidBloodPct / 200
            case "reload" -> reload = Float.parseFloat(k[1]);
            case "dev" -> dev = Integer.parseInt(k[1]);
            case "car" -> LiquidLabCar.name = k[1]; // scene=car: a vehicle's mesh, by its file's name
            case "skin" -> LiquidLabCar.skin = k[1]; // its paint, a file of media/textures/Vehicles
            case "heading" -> LiquidLabCar.heading = Float.parseFloat(k[1]); // degrees, 0 = east, 90 = south
            case "speed" -> LiquidLabCar.speed = Float.parseFloat(k[1]); // m/s, as if it drove (it stays in the picture)
            case "soak" -> LiquidLabCar.soak = Float.parseFloat(k[1]);
            case "sun" -> { String[] z = k[1].split(","); for (int j = 0; j < 4; j++) q.sun[j] = Float.parseFloat(z[j]); }
            case "lit" -> LiquidLabCar.lit = Float.parseFloat(k[1]);
            case "ground" -> { q.ground = true; q.groundLevel = Float.parseFloat(k[1]); }
            case "shower" -> shower = Float.parseFloat(k[1]); // the rain on the ground water (0 .. 1), until `stop` seconds
            case "stop" -> stop = Float.parseFloat(k[1]);
            case "at" -> { String[] s = k[1].split(","); atX = Float.parseFloat(s[0]); atY = Float.parseFloat(s[1]); } // street: the middle of the picture
            case "pour" -> { String[] s = k[1].split(","); pourX = Float.parseFloat(s[0]); pourY = Float.parseFloat(s[1]); pourT = Float.parseFloat(s[2]); } // street: a jet of blood there, at that second
            case "walk", "drive", "drag" -> { String[] s = k[1].split(","); float[] m = new float[8]; for (int j = 0; j < 6; j++) m[j] = Float.parseFloat(s[j]); m[6] = k[0].equals("walk") ? 0 : k[0].equals("drive") ? 1 : 2; MOVERS.add(new Object[] {m, new int[1], new double[9]}); } // x0,y0,x1,y1,from second,squares a second (pzopt.LiquidTracks)
            case "long" -> LiquidTracks.lengthPct = Float.parseFloat(k[1]);
            case "wetfrom" -> wetFrom = Float.parseFloat(k[1]); // it rains from this second on
            case "lost" -> LiquidLabBleed.lost = Float.parseFloat(k[1]); // scene=bleed, bleedwalk: the share of his health the walker has lost
            case "all" -> LiquidLabBleed.all = Float.parseFloat(k[1]); // how long a body bleeds (liquidBleedingSeconds)
            case "bodies" -> LiquidLabBleed.bodies = Integer.parseInt(k[1]);
            case "ml" -> LiquidLabBleed.ml = Float.parseFloat(k[1]);
            case "strike" -> strike = true; // street: a blow with a bat or a katana at pour's place, to the right in the picture
            case "dim" -> LiquidLabCar.dim = Float.parseFloat(k[1]);
            case "sprites" -> LiquidLabGlass.dir = k[1]; // scene=glass: the wall and window pictures (LiquidLabGlass)
            case "hard" -> LiquidLabGlass.rain = Float.parseFloat(k[1]); // how hard it rains on the panes (0 .. 1), until `stop`
            case "wet" -> LiquidLabGlass.wet = Float.parseFloat(k[1]); // how wet they are at first
            case "inner" -> LiquidLabGlass.inner = Float.parseFloat(k[1]); // the light in the rooms
            case "closed" -> LiquidGpu.groundFill = 0F; // nothing comes or goes: the volumes have to stay
            case "drains" -> drains = !k[1].equals("0");
            case "wind" -> { float u = Float.parseFloat(k[1]); q.windX = 0.9F * u; q.windY = -0.43F * u; q.gust[2] = -(1.5F + 0.5F * Math.abs(u)) / 8F; q.gust[3] = q.gust[2] * 0.35F; }
            case "water" -> LiquidLabWater.kind = k[1]; // pool, room, river (runs along the picture), bank (its banks lie across the current), mouth (scene=street: the street ends in it)
            case "stock" -> LiquidLabWater.stock = true;
            case "night" -> LiquidLabWater.night = Float.parseFloat(k[1]);
            case "fall" -> fall = Float.parseFloat(k[1]); // a body falls in at this second
            case "drops" -> drops = Integer.parseInt(k[1]);
            case "snow" -> snow = !k[1].equals("0");
            case "rain" -> rain = Float.parseFloat(k[1]);
            case "spacing" -> q.spacing = Float.parseFloat(k[1]);
            case "visc" -> q.viscosity = Float.parseFloat(k[1]);
            case "tension" -> q.tension = Float.parseFloat(k[1]);
            case "scale" -> q.scale = Float.parseFloat(k[1]);
            case "ts" -> q.targetScale = Float.parseFloat(k[1]);
            case "t" -> { String[] s = k[1].split(","); shots = new float[s.length]; for (int j = 0; j < s.length; j++) shots[j] = Float.parseFloat(s[j]); }
            default -> throw new IllegalArgumentException(a[i]);
         }
      }
      GLFW.glfwInit();
      GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, 0);
      GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
      GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 6);
      GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_COMPAT_PROFILE);
      long win = GLFW.glfwCreateWindow(64, 64, "liquidlab", 0, 0);
      GLFW.glfwMakeContextCurrent(win);
      GL.createCapabilities();
      LiquidGpu.lab = true; LiquidGpu.SMALL = !Boolean.getBoolean("noSmall"); LiquidGpu.SLOW = !Boolean.getBoolean("noSlow"); LiquidGpu.LOCAL = !Boolean.getBoolean("noLocal"); LiquidGpu.rounds = Integer.getInteger("rounds", LiquidGpu.rounds); LiquidGpu.sweeps = Integer.getInteger("sweeps", LiquidGpu.sweeps); LiquidGpu.jacobi = Integer.getInteger("jacobi", LiquidGpu.jacobi); LiquidGpu.TILES = !Boolean.getBoolean("noTiles"); LiquidGpu.STILL = !Boolean.getBoolean("noStill"); LiquidGpu.TOP = !Boolean.getBoolean("noTop");
      boolean passes = Boolean.getBoolean("passes"); java.util.LinkedHashMap<String, long[]> pass = new java.util.LinkedHashMap<>(); java.util.ArrayList<Object[]> stamps = new java.util.ArrayList<>(); int[] free = new int[256]; GL15.glGenQueries(free); int[] used = {0};
      java.util.function.Consumer<String> stamp = n -> { int id = free[used[0]++]; GL33.glQueryCounter(id, GL33.GL_TIMESTAMP); stamps.add(new Object[] {n, id}); };
      int col = tex(GL11.GL_RGBA8), dep = tex(GL14.GL_DEPTH_COMPONENT24), fbo = GL30.glGenFramebuffers();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, col, 0);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, dep, 0);
      q.solver = java.util.List.of("drops", "sph", "pbf", "mpm", "flip").indexOf(solver);
      q.film = java.util.List.of("stain", "film", "pipes", "lbm").indexOf(film);
      q.surface = java.util.List.of("sprites", "surface", "metaballs", "march", "aniso").indexOf(surface);
      q.anchorX = 10000; q.anchorY = 9000; q.mapX = q.anchorX - 26; q.mapY = q.anchorY - 26; q.devView = dev; q.rain = rain; q.filmLive = q.live = true;
      if (q.solver == LiquidGpu.DROPS) q.surface = 0;
      // the room: squares 0..7, walls at x = 0 (west) and y = 0 (north), a counter at (5, 1)
      int[] world = new int[LiquidGpu.WORLD], light = new int[LiquidGpu.CELLS];
      for (int l = 0; l < 2; l++) for (int y = -20; y < 28; y++) for (int x = -20; x < 28; x++) {
         int i = ((x + q.anchorX) & 63) | ((y + q.anchorY) & 63) << 6 | l << 12, w = 128 | (l == 0 ? 1 : 0);
         if (y == 0 && x >= 0) w |= 2; if (x == 0 && y >= 0) w |= 4; if (x == 2 && y == 2 && l == 0) w |= 32 | 85 << 8 | 1 << 16; if (x >= 3 || rain > 0 || wetFrom < 1e8F) w |= 64;
         if (snow) w |= 1 << 28; world[i] = w; light[i] = 0x9F000000 | 0xC8D2DC;
      }
      boolean street = scene.equals("street"), car = scene.equals("car");
      if (car) for (int y = -20; y < 28; y++) for (int x = -20; x < 28; x++) for (int l = 0; l < 2; l++) world[((x + q.anchorX) & 63) | ((y + q.anchorY) & 63) << 6 | l << 12] = 128 | 64 | (l == 0 ? 1 : 0);
      if (car) { atX = atY = 3.6F; }
      if (scene.startsWith("bleed") && atX == 0F) { atX = 5F; atY = 5F; }
      if (street) for (int y = -31; y < 32; y++) for (int x = -31; x < 32; x++) for (int l = 0; l < 2; l++) {
         int i = ((x + q.anchorX) & 63) | ((y + q.anchorY) & 63) << 6 | l << 12; world[i] = 128 | 64 | (l == 0 ? 1 : 0); light[i] = 0x9F000000 | 0xC8D2DC; world[i + 65536] = l == 0 ? LiquidStreets.word(LiquidLab::tiles, x, y) : 0;
      }
      if (LiquidLabWater.kind != null) { if (LiquidLabWater.night < 1F) for (int i = 0; i < light.length; i++) if (light[i] != 0) light[i] = 0x9F000000 | (int)(0xC8 * LiquidLabWater.night) * 0x10101; LiquidLabWater.world(q, world); }
      q.world = world; q.light = light; q.land = true;
      float ts = 2F, a32 = 32F * ts, a16 = 16F * ts, cu = street || car || scene.startsWith("bleed") ? atX - atY : 0F, cv = street || car || scene.startsWith("bleed") ? atX + atY - (car ? 1.6F : 0F) : 3.4F; if (scene.equals("glass")) { cu = atX; cv = atY; }  // the middle of the picture: u = x - y, v = x + y
      q.vp[0] = 0; q.vp[1] = 0; q.vp[2] = W; q.vp[3] = H;
      q.map[0] = zoom / a32; q.map[1] = cu - W * 0.5F * zoom / a32; q.map[2] = -zoom / a16; q.map[3] = cv + H * 0.5F * zoom / a16;
      // no flip: pictures are read bottom up below
      q.map[4] = -200F; q.map[5] = 100F;
      q.rect[2] = W; q.rect[3] = H;
      int back = Shaders.program("room", ROOM_V, ROOM_F);
      LiquidGpu.init(q);
      if (car) { Config.DEV_LIQUID_VIEW = dev; LiquidLabCar.make(); }
      if (scene.equals("fit")) for (int[] m : new int[][] {{2, 1, 0, 1024 | 4096}, {3, 3, 0, 4096}, {4, 2, 4, 2048 | 4096}}) {
         LiquidGpu.Skin k = new LiquidGpu.Skin(); k.layer = m[0]; k.rawTex = raw("/tmp/dm/fit" + m[0] + ".bin"); q.skins.add(k);
         world[32768 + (m[1] + q.anchorX & 63 | (m[2] + q.anchorY & 63) << 6)] = m[0] | m[3];
      }
      LiquidGpu.Skin box = new LiquidGpu.Skin(); box.layer = 1; box.rawTex = counter(); q.skins.add(box);
      if (scene.equals("reach")) { LiquidLabReach.run(q, fps, much); GLFW.glfwTerminate(); System.exit(0); }
      if (scene.equals("glass")) { LiquidLabGlass.stop = stop; LiquidLabGlass.lit = LiquidLabCar.lit * 0.8F; LiquidLabGlass.run(q, fbo, W, H, fps, shots, out, video, dev); GLFW.glfwTerminate(); System.exit(0); }
      LiquidSource src = new LiquidSource(); src.reach = q.reach; int frames = (int)Math.ceil(shots[shots.length - 1] * fps) + 1, next = 0; double t = 0;
      int[] qr = new int[4]; GL15.glGenQueries(qr); long[] sum = new long[3]; int nq = 0; BufferedImage strip = new BufferedImage(W * shots.length, H, 1); int cx = 0;
      Process ff = null; LiquidKeep keep = null; java.nio.file.Path dir = null; boolean again = false; int after = 0;
      if (video) ff = new ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "bgr0", "-s", W + "x" + H, "-r", "" + fps, "-i", "-", "-c:v", "libx264", "-crf", "16", "-pix_fmt", "yuv420p", out + ".mp4").redirectError(ProcessBuilder.Redirect.INHERIT).start();
      for (int f = 0; f < frames; f++) {
         q.nEvents = 0; q.emitted = 0; q.frame = f; q.time = t; q.dt = 1F / fps; q.gust[0] = (float)(t * q.gust[2]); q.gust[1] = (float)(t * q.gust[3]); q.windGone = (float)(t * q.windX * 1.1);
         float gx = 2.5F, gy = 2.5F, gz = 1F;
         boolean fl = q.solver != 0;
         if (scene.equals("hit") && f == 1) src.wound(fl, q.spacing, 3.4F, 3.2F, 1.3F, -0.35F, -0.94F, 1F, 1.2F, much);
         if (scene.equals("head") && f == 1) { src.wound(fl, q.spacing, 3.4F, 3.2F, 1.7F, -0.8F, -0.6F, 1.5F, 2.4F, much); }
         if (scene.equals("wall") && f == 1) { gx = 1.2F; src.wound(fl, q.spacing, 2.2F, 1.0F, 1.4F, -0.5F, -0.86F, 1.3F, 2F, much); src.wound(fl, q.spacing, 1.0F, 2.2F, 1.4F, -0.86F, -0.5F, 1.3F, 2F, much); }
         if (scene.equals("table") && f == 1) { gx = 2.5F; gy = 2.8F; src.jet(0, fl, q.spacing, 2.6F, 2.55F, 1.9F, 0.1F, 0.1F, -0.5F, 0.035F, 1.2F, 0F, 1F, 0.03F, 0.012F, 500F); src.wound(fl, q.spacing, 3.2F, 4.1F, 1.0F, -0.5F, -0.86F, 1.0F, 1F, much); }
         if (scene.equals("face") && f == 1) { gx = 2.5F; gy = 3.3F; src.jet(0, fl, q.spacing, 2.5F, 3.7F, 0.6F, 0.05F, -3F, 0.3F, 0.03F, 0.6F, 0F, 1F, 0.03F, 0.012F, 400F); src.jet(0, fl, q.spacing, 3.7F, 2.5F, 0.6F, -3F, 0.05F, 0.3F, 0.03F, 0.6F, 0F, 1F, 0.03F, 0.012F, 400F); }
         if (scene.equals("spill") && f == 1) { gx = 2.5F; gy = 2.8F; src.jet(0, fl, q.spacing, 2.5F, 2.82F, 1.3F, 0F, 0F, -0.5F, 0.035F, 2.5F, 0F, 1F, 0.03F, 0.012F, 500F); }
         if (scene.equals("fit") && f == 1) { gx = 2.5F; gy = 1.5F; float[][] J = {{1.35F, 1.2F, 1.3F, 0.1F, -3F}, {1.7F, -0.9F, 1.5F, 0F, 3F}, {3.5F, 1.2F, 1.3F, 0.1F, -3F}, {3.2F, 4.5F, 1.2F, -3F, 0.1F}};
            for (float[] j : J) src.jet(0, fl, q.spacing, j[0], j[1], j[2], j[3], j[4], 0.5F, 0.03F, 0.5F, 0F, 1F, 0.05F, 0.012F, 400F); }
         if (scene.equals("pour") && f == 1) src.jet(0, fl, q.spacing, 2.5F, 2.5F, 1.6F, 0.5F, 0.2F, -0.8F, 0.04F, 1.6F, 0F, 1F, 0.03F, 0.012F, 900F);
         if (scene.equals("water") && f == 1) src.jet(1, fl, q.spacing, 2.5F, 2.5F, 1.6F, 0.5F, 0.2F, -0.8F, 0.04F, 1.6F, 0F, 1F, 0.03F, 0.012F, 900F);
         if (scene.equals("corpse") && f == 1) src.jet(0, fl, q.spacing, 2.5F, 2.5F, 0.05F, 0.15F, 0F, 0F, 0.035F, 6F, 0F, 0.2F, 0.03F, 0.012F, 200F);
         if (scene.equals("in") && f == 1) { src.jet(0, fl, q.spacing, 3.2F, 3.2F, 1.4F, 0.4F, 0.2F, -0.4F, 0.035F, 1.2F, 0F, 1F, 0.03F, 0.012F, 500F); src.wound(fl, q.spacing, 5.0F, 4.6F, 1.3F, -0.6F, -0.7F, 1F, 1.2F, much); }
         if (scene.equals("edge") && f == 1) src.jet(0, fl, q.spacing, 0.8F, 3.2F, 0.6F, 0F, 0F, -0.4F, 0.035F, 5F, 0F, 1F, 0.03F, 0.012F, 400F);
         if (street && t < pourT + 0.5F / fps && t >= pourT - 0.5F / fps) src.jet(0, fl, q.spacing, pourX, pourY, 0.9F, 0F, 0F, -0.5F, 0.04F, 3F, 0F, 1F, 0.03F, 0.012F, 700F * much);
         if (street && strike && f == 1) for (int i = 0; i < 3; i++) src.wound(fl, q.spacing, pourX, pourY, 0.5F * 2.4494898F, 0.707F, -0.707F, 1.07F, i == 0 ? 1F : 0.35F, much);
         if (street) { gx = pourX; gy = pourY; }
         if (car && f == 3) LiquidLabCar.wounds(src, fl, q, much);
         if (car) { gx = 3.6F; gy = 3.6F; LiquidLabCar.frame(q, t, q.dt, f, rain, drops); }
         src.emit(q);
         if (scene.startsWith("bleed") || LiquidLabBleed.bodies > 0) LiquidLabBleed.frame(q, scene, t, 1F / fps, much * 2F, street ? pourX : LiquidLabBleed.bodies > 1 ? 2.2F : 5F, street ? pourY : LiquidLabBleed.bodies > 1 ? 3.2F : 5F);
         q.gx = gx; q.gy = gy; q.gz = 0F;
         boolean tm = timing && f > 10 && f < 10 + fps;
         if (tm) GL33.glBeginQuery(GL33.GL_TIME_ELAPSED, qr[0]);
         if (q.water != null) { q.winX = q.anchorX - 26; q.winY = q.anchorY - 26; q.nPushes = 0; if (fall >= 0F && t >= fall && t < fall + 0.4F) { q.nPushes = 1; q.pushes[0] = 4F; q.pushes[1] = 3.5F; q.pushes[2] = 0.55F; q.pushes[3] = 60F; } q.water.sums = f % 30 == 0; if (street) q.rainNow = t < stop ? Math.max(0F, shower) : 0F; }
         else if (q.ground) { q.winX = q.anchorX - 25; q.winY = q.anchorY - 25; q.winZ = 0; q.rainNow = drops > 0 ? 0.6F : 0F; q.nPushes = 1; q.pushes[0] = 1F + (float)t * 1.4F; q.pushes[1] = 4F; q.pushes[2] = 0.22F; q.pushes[3] = 16F; if (street) { q.nPushes = 0; q.winX = q.anchorX - 30; q.winY = q.anchorY - 30; q.rainNow = shower < 0F ? q.rainNow : t < stop ? shower : 0F; } }
         boolean pr = passes && f > 20; if (pr) { LiquidGpu.prof = stamp; stamp.accept("-"); }
         if (t >= wetFrom) q.rain = 0.25F;
         movers(q, t);
         LiquidGpu.sim(q);
         LiquidTracks.run(q);
         q.land = false;
         LiquidGpu.prof = null;
         if (tm) GL33.glEndQuery(GL33.GL_TIME_ELAPSED);
         q.world = null; q.light = null; if (q.water != null) q.water.map = null;
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); GL11.glViewport(0, 0, W, H);
         GL11.glDepthMask(true); GL11.glColorMask(true, true, true, true); GL11.glClearColor(0.05F, 0.06F, 0.07F, 1F); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
         GL11.glEnable(GL11.GL_DEPTH_TEST); GL11.glDepthFunc(GL11.GL_LEQUAL); GL11.glDisable(GL11.GL_BLEND); GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL20.glUseProgram(back); int vao = 1; GL20.glUniform4f(GL20.glGetUniformLocation(back, "uMapA"), q.map[0], q.map[1], q.map[2], q.map[3]); GL20.glUniform4f(GL20.glGetUniformLocation(back, "uMapB"), q.map[4], q.map[5], 0, 0); GL20.glUniform4f(GL20.glGetUniformLocation(back, "uVp"), 0, 0, W, H);
         GL20.glUniform1i(GL20.glGetUniformLocation(back, "uStreet"), street ? 1 : 0); GL20.glUniform2i(GL20.glGetUniformLocation(back, "uAnchor"), q.anchorX, q.anchorY); if (street) GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, LiquidGpu.words());
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, street || car ? 6 : 6 * 6);
         if (tm) GL33.glBeginQuery(GL33.GL_TIME_ELAPSED, qr[1]);
         if (pr) { LiquidGpu.prof = stamp; stamp.accept("-"); }
         LiquidGpu.drawGround(q); LiquidGpu.prof = null; if (pr) stamp.accept("-");
         boolean own = LiquidGpu.ownDepth(); LiquidGpu.drawFilm(q, own ? 0 : dep, false); if (own) LiquidGpu.drawFilm(q, 0, true, true); LiquidGpu.drawFilm(q, 0, true); if (pr) stamp.accept("film draw");
         if (q.water != null) { GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); if (pr) stamp.accept("-"); LiquidLabWater.draw(q, t, drops > 0 ? 0.6F : 0F, Math.abs(q.windX) * 0.4F); if (pr) stamp.accept("water draw"); }
         if (tm) { GL33.glEndQuery(GL33.GL_TIME_ELAPSED); GL33.glBeginQuery(GL33.GL_TIME_ELAPSED, qr[2]); }
         if (pr) { LiquidGpu.prof = stamp; stamp.accept("-"); }
         if (car) { GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); LiquidLabCar.draw(q, W, H); }
         LiquidGpu.drawParticles(q, fbo);
         LiquidGpu.prof = null;
         if (pr) { long prev = 0; for (Object[] s : stamps) { long v = GL33.glGetQueryObjecti64((int)s[1], GL15.GL_QUERY_RESULT); if (!s[0].equals("-")) { long[] r = pass.computeIfAbsent((String)s[0], x -> new long[2]); r[0] += v - prev; r[1]++; } prev = v; } stamps.clear(); used[0] = 0; }
         if (System.getProperty("mark") != null && f % 30 == 20 && LiquidGpu.marks()) { // the temporal upscaler's marks: how many pixels they cover
            int mt = GL11.glGenTextures(), mf = GL30.glGenFramebuffers(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, mt); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, W, H, 0, GL11.GL_RGBA, GL11.GL_FLOAT, (ByteBuffer)null); GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, mf); GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, mt, 0); GL11.glColorMask(true, true, true, true); GL11.glClearColor(0, 0, 0, 0); GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            LiquidGpu.mark(); java.nio.FloatBuffer mb = BufferUtils.createFloatBuffer(W * H * 4); GL11.glReadPixels(0, 0, W, H, GL11.GL_RGBA, GL11.GL_FLOAT, mb); int m2 = 0; for (int k = 0; k < W * H; k++) if (mb.get(k * 4 + 2) > 1.5F) m2++;
            System.out.println("mark frame " + f + ": " + m2 + " of " + W * H + " px, GL error " + GL11.glGetError()); GL30.glDeleteFramebuffers(mf); GL11.glDeleteTextures(mt); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         }
         if (drops > 0 || car && LiquidLabCar.soak > 0F) { q.drips = car; q.rainDrops = drops; q.crown = 6; q.rainX = 2.5F; q.rainY = 2.5F; q.rainHalf = 10; q.rainTop = 8F; LiquidGpu.drawRain(q); }
         if (tm) { GL33.glEndQuery(GL33.GL_TIME_ELAPSED); for (int k = 0; k < 3; k++) sum[k] += GL33.glGetQueryObjecti64(qr[k], GL15.GL_QUERY_RESULT); nq++; }
         t += 1.0 / fps;
         int e; while ((e = GL11.glGetError()) != 0) { System.out.println("GL error 0x" + Integer.toHexString(e) + " frame " + f); if (f > 4) System.exit(1); }
         if (reload > 0F) {
            if (keep == null) { dir = java.nio.file.Files.createTempDirectory("pzliq").resolve("pzopt/liquid"); keep = keepOf(dir, world); }
            keep.frame(q.anchorX, q.anchorY, 0, t, 100.0, 150.0, q.dryS, q.setS, 0F);
            if (t >= reload && !again) {
               again = true; long n0 = System.nanoTime(); keep.flush(LiquidGpu::flush); double[] v0 = LiquidGpu.volumes(); String f0 = LiquidGpu.faces(); keep.store.save(); keep.store.settle(); long n1 = System.nanoTime();
               System.out.printf("saved in %.1f ms: %s%n", (n1 - n0) / 1e6, keep.describe()); keep.store.close(); LiquidGpu.errands.clear(); LiquidGpu.clear();
               keep = keepOf(dir, world); q.live = false; q.filmStep = false;
               System.out.printf("before: film %.1f ml, blood %.1f, stain %.1f, deepest %.2f; %s%n", v0[0], v0[1], v0[2], v0[3], f0);
            } else if (again && ++after == 30) {
               double[] v1 = LiquidGpu.volumes(); System.out.printf("after:  film %.1f ml, blood %.1f, stain %.1f, deepest %.2f; %s%n   %s%n", v1[0], v1[1], v1[2], v1[3], LiquidGpu.faces(), keep.describe()); keep.missing();
            } else if (again && after == 40) {
               int sx = q.anchorX + 1, sy = q.anchorY + 1; boolean had = keep.blood(sx, sy, 0, 1, 0F); keep.wipe(sx, sy, 0, 1); System.out.println("clean the floor of 1,1: blood " + had + " -> " + keep.blood(sx, sy, 0, 1, 0F) + "; " + LiquidGpu.faces());
            } else if (again && after == 80) { System.out.println("cleaned: " + LiquidGpu.faces() + "; blood " + keep.blood(q.anchorX + 1, q.anchorY + 1, 0, 1, 0F) + "; " + keep.describe()); }
         }
         if (car && f % 60 == 0) System.out.println("car " + f / 60 + LiquidCarsGpu.film());
         boolean shot = next < shots.length && t >= shots[next];
         if (shot || video) {
            ByteBuffer b = BufferUtils.createByteBuffer(W * H * 4); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo); GL11.glReadPixels(0, 0, W, H, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, b);
            byte[] row = new byte[W * H * 4]; for (int y = 0; y < H; y++) { b.position((H - 1 - y) * W * 4); b.get(row, y * W * 4, W * 4); }
            if (video) ff.getOutputStream().write(row);
            if (shot) {
               for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) { int o = (y * W + x) * 4; strip.setRGB(next * W + x, y, (row[o + 2] & 255) << 16 | (row[o + 1] & 255) << 8 | row[o] & 255); }
               int[] c = LiquidGpu.census(); double[] rs = LiquidGpu.residual(q); System.out.printf("residual t=%.2f mean %.3f max %.1f over %.0f cells%n", t, rs[0], rs[1], rs[2]);
               if (q.water != null) System.out.println(LiquidLabWater.balance());
               if (q.ground) { double[] g = LiquidGpu.groundVolumes(); System.out.printf("ground t=%.1f: %.1f l, blood %.1f ml, deepest %.1f mm, fastest %.2f squares/s; on streets %.1f l, blood %.1f ml%n", t, g[0], g[1], g[2], g[3], g[4], g[5]); if (street) for (float ry : new float[] {-6.5F, 0.5F, 2.5F, 5.5F, 10.5F}) System.out.printf("   row y=%.1f from the west kerb:%s%n", ry, LiquidGpu.groundRow(q.anchorX - 4, q.anchorY + ry, 14)); }
               System.out.println("   " + LiquidGpu.faces()); double[] v = LiquidGpu.volumes();
               System.out.printf("t=%.2f alive=%d nan=%d pages=%d awake=%d | film %.0f ml, blood %.0f, stain %.0f, deepest %.1f mm%n", t, c[0], c[1], c[2], c[3], v[0], v[1], v[2], v[3]); next++;
            }
         }
      }
      if (car) System.out.println(LiquidCarsGpu.describe() + LiquidCarsGpu.film());
      if (video) { ff.getOutputStream().close(); ff.waitFor(); }
      javax.imageio.ImageIO.write(strip, "png", new File(out + ".png"));
      if (nq > 0) System.out.printf("GPU us a frame (%d frames at %d fps): sim %.0f, film draw %.0f, particles draw %.0f%n", nq, fps, sum[0] / 1e3 / nq, sum[1] / 1e3 / nq, sum[2] / 1e3 / nq);
      if (passes) { StringBuilder b = new StringBuilder("us a frame by pass:"); double all = 0; int fr = frames - 21; for (var e : pass.entrySet()) { double u = e.getValue()[0] / 1e3 / fr; all += u; b.append(String.format(" %s %.0f |", e.getKey(), u)); } System.out.println(b + String.format(" total %.0f", all)); }
      GLFW.glfwTerminate();
      System.exit(0);
   }


   static LiquidKeep keepOf(java.nio.file.Path dir, int[] world) {
      return new LiquidKeep(new LiquidStore(dir), new LiquidKeep.World() {
         public int word(int x, int y, int l) { return world[x & 63 | (y & 63) << 6 | (l & 7) << 12]; }
         public int fit(int x, int y, int l) { return world[32768 + (x & 63 | (y & 63) << 6 | (l & 7) << 12)]; }
         public void bake(int cx, int cy) { System.out.println("bake " + cx + "," + cy); }
         public void came(LiquidPage p) { }
      });
   }

   static int raw(String f) throws Exception {
      byte[] a = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(f)); ByteBuffer b = BufferUtils.createByteBuffer(a.length); b.put(a).flip();
      int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, 128, 256, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, b); return t;
   }

   /** The depth map of a counter that fills its square, a third of a level high, as the game's maps have it. */
   static int counter() {
      ByteBuffer b = BufferUtils.createByteBuffer(128 * 256);
      for (int y = 0; y < 256; y++) for (int x = 0; x < 128; x++) {
         double a = (x + 0.5 - 64) / 64, v = (y + 0.5 - 192) / 32, w = -1, H = 1 / 3.0;
         double s = v + 6 * H, fx = (s + a) / 2, fy = (s - a) / 2; if (fx >= 0 && fx <= 1 && fy >= 0 && fy <= 1) w = Math.max(w, s + 2 * H);
         fx = a + 1; double h = (fx + 1 - v) / 6; if (fx >= 0 && fx <= 1 && h >= 0 && h <= H) w = Math.max(w, fx + 1 + 2 * h);
         fy = 1 - a; h = (fy + 1 - v) / 6; if (fy >= 0 && fy <= 1 && h >= 0 && h <= H) w = Math.max(w, fy + 1 + 2 * h);
         b.put((byte)(w < 0 ? 0 : Math.max(1, Math.round((1 - w / 4) * 255))));
      }
      b.flip(); int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t); GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST); GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, 128, 256, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, b); return t;
   }

   static int tex(int f) { int t = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, t); GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, f, W, H); return t; }

   static final String ROOM_V = "#version 430\n#define LEVEL 2.4494898\n" + """
      uniform vec4 uMapA, uMapB, uVp; uniform int uStreet; out vec3 w; flat out int face;
      void main() {
         int q = gl_VertexID / 6, k = gl_VertexID % 6; vec2 c = vec2(k == 1 || k == 2 || k == 4, k == 2 || k == 4 || k == 5); vec3 p; face = q;
         if (q == 0) p = uStreet != 0 ? vec3(c * 62.0 - 31.0, 0.0) : vec3(c * 8.0, 0.0); else if (q == 1) p = vec3(c.x * 8.0, 0.0, c.y * LEVEL); else if (q == 2) p = vec3(0.0, c.x * 8.0, c.y * LEVEL);
         else if (q == 3) p = vec3(2.0 + c.x, 2.0 + c.y, LEVEL / 3.0); else if (q == 4) p = vec3(2.0 + c.x, 3.0, c.y * LEVEL / 3.0); else p = vec3(3.0, 2.0 + c.x, c.y * LEVEL / 3.0);
         w = p; float l = p.z / LEVEL; vec2 px = vec2((p.x - p.y - uMapA.y) / uMapA.x, (p.x + p.y - 6.0 * l - uMapA.w) / uMapA.z);
         gl_Position = vec4(px / uVp.zw * 2.0 - 1.0, (p.x + p.y + 2.0 * l - uMapB.y) / uMapB.x * 2.0 - 1.0, 1.0);
      }
      """;
   static final String ROOM_F = """
      #version 430
      in vec3 w; flat in int face; out vec4 o; uniform int uStreet; uniform ivec2 uAnchor; layout(std430, binding = 3) readonly buffer B3 { uint W[]; };
      """ + LiquidStreets.GLSL + """
      uint land(ivec2 c) { ivec2 a = c + uAnchor; return W[65536 + ((a.x & 63) | ((a.y & 63) << 6))]; }
      void main() {
         if (uStreet != 0) { ivec2 c = ivec2(floor(w.xy)); vec2 f = fract(w.xy); uint g = land(c); bool rd = (g & ROAD) != 0u; float grain = fract(sin(dot(floor(w.xy * 32.0), vec2(12.9, 78.2))) * 43758.5);
            vec3 k = rd ? vec3(0.27, 0.27, 0.28) : vec3(0.52, 0.50, 0.45); k *= 0.9 + 0.2 * grain; if (min(f.x, f.y) < 0.02) k *= 0.93;
            bool kb = (g & KERBW) != 0u && f.x < 0.1 && !rd || (g & KERBN) != 0u && f.y < 0.1 && !rd || (land(c + ivec2(1, 0)) & KERBW) != 0u && f.x > 0.9 && !rd || (land(c + ivec2(0, 1)) & KERBN) != 0u && f.y > 0.9 && !rd; if (kb) k = vec3(0.72, 0.71, 0.66);
            int s = sinkOf(g); if (s > 0) { vec4 r = sinkAt(s); vec2 e = abs(f - r.xy); if (all(lessThan(e, r.zw))) k = fract((r.z > r.w ? f.x : f.y) * 14.0) < 0.5 ? vec3(0.05) : vec3(0.3); }
            o = vec4(k * 0.85, 1.0); return; } vec2 f = fract(w.xy * 2.0); float g = step(0.03, min(f.x, f.y)); vec3 c = face == 0 ? mix(vec3(0.33, 0.33, 0.32), vec3(0.62, 0.61, 0.57), g) * (mod(floor(w.x * 2.0) + floor(w.y * 2.0), 2.0) < 0.5 ? 1.0 : 0.93)
         : face == 1 ? vec3(0.62, 0.64, 0.60) : face == 2 ? vec3(0.52, 0.54, 0.50) : face == 3 ? vec3(0.55, 0.42, 0.30) : vec3(0.42, 0.31, 0.22); o = vec4(c * 0.85, 1.0); }
      """;
}
