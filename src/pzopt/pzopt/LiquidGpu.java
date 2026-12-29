package pzopt;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;

/**
 * Liquid physics on the GPU (render thread; OpenGL 4.3): the particles in the air, the film on floors and walls, and their
 * drawing. No game classes in here: pzopt.Liquid fills a {@link Params} from the game, tools/LiquidLab.java from a made-up
 * room, so both run the same code. docs/findings-liquid-physics-2026-12-22.md.
 */
final class LiquidGpu {
   private LiquidGpu() {
   }

   static final int DROPS = 0, SPH = 1, PBF = 2, MPM = 3, FLIP = 4;
   static final int STAIN = 0, FILM = 1, PIPES = 2, LBM = 3;
   static final int SPRITES = 0, SURFACE = 1, METABALLS = 2, MARCH = 3, ANISO = 4;
   static final int CELLS = 64 * 64 * 8, WORLD = CELLS * 3 + 64 * 64, EVENT = 16, MAX_EVENTS = 256;
   static final int HN = 32768;

   /** The surface of what stands on a square: the depth maps of its tiles, one over the other, make a layer of the skins. */
   static final class Skin {
      int layer, tries;
      final java.util.ArrayList<zombie.core.textures.Texture> maps = new java.util.ArrayList<>();
      final java.util.ArrayList<Float> lift = new java.util.ArrayList<>(); // px of the tile's frame
      final java.util.ArrayList<zombie.core.textures.Texture> arts = new java.util.ArrayList<>(); // the pictures that cut the maps out (null: the map alone)
      float cut = 0.4F; // the alpha a picture has to have to count (furniture: anything drawn, glass too)
      int rawTex; // the lab's own map (128 x 256)
   }

   static final int SKINS = 512;

   static final class Params implements Cloneable {
      int solver = PBF, film = FILM, surface = SURFACE;
      int particles = 32768, pages = 1024;
      float spacing = 0.013F;
      float dt;        // seconds of this frame (already bounded)
      float whole;     // what it really took: what the rain washes goes by the clock
      double time;
      int frame;
      int anchorX, anchorY;
      float[] events = new float[MAX_EVENTS * EVENT];
      int nEvents, emitted;       // events, their particles
      final float[] seeps = new float[LiquidSeep.MOST * LiquidSeep.WORDS]; // slow bleeding, straight onto the film (LiquidSeep)
      int nSeeps;
      int top;                    // the ring's used part (0: all of it)
      boolean wipe;               // the ring starts anew: what is left in it is gone
      boolean live;               // particles may be alive
      boolean filmLive;           // pages may hold liquid
      boolean filmStep = true;    // it may run, set, dry or be washed (else it only lies there: LiquidKeep)
      int[] world, light;         // null: unchanged
      float gx, gy, gz;           // where the solver's grid stands (its centre, relative to the anchor)
      float rain;                 // mm of water a second (time-lapsed)
      float dryS = 90F, setS = 40F;
      float viscosity = 0.10F, waterViscosity = 0.015F, tension = 1F, waterTension = 1F;
      float absorb = 0.35F, splash = 0.5F, scale = 0.12F, relief = 5F;
      int substepHz = 120;        // the solvers' step
      float reach = 1F;           // how far blood flies, of what the blow gives it (LiquidSource.reach)
      int shiftX, shiftY;         // squares the particles move by: the anchor changed
      // drawing
      int rainDrops, crown, rainZ;
      boolean drips;              // water drips from a car (LiquidCars)
      boolean plants, plantStep;  // 3D plants stand there (LiquidPlants); something may move on them
      boolean open;               // a building stands open round the player
      boolean ground;             // the shallow water on the ground
      LiquidWatersGpu.Water water; // rivers and pools in its field (LiquidWaters)
      boolean land;               // the squares' ground words changed (LiquidGlsl.groundAt)
      int winX, winY, winZ;
      int mapX, mapY; // the first square of world / light
      float groundLevel, rainNow, snowfall;
      final float[] pushes = new float[256];
      int nPushes;
      final java.util.ArrayList<Skin> skins = new java.util.ArrayList<>(); // furniture seen for the first time
      float rainX, rainY, rainHalf, rainTop;
      final float[] rainField = new float[4], far = new float[4]; // where the drops land (LiquidRainGlsl.DROP uField; z 0: the square of rainHalf), the light beyond the map
      double airTime = -1.0; // pzopt.Air's clock, for the eddies (none: this one's own)
      float windX, windY, windGone; // the wind at head height (squares a second); how far it has blown so far (along x - y)
      final float[] gust = new float[4]; // the gust field's drift (cells) and its speed (cells a second)
      float[] map = new float[6], vp = new float[4];
      final float[] sun = {0.4F, 0.3F, 0.86F, 1F}, sky = {0.6F, 0.68F, 0.75F, 1F};
      float orgX, orgY, orgZ;           // the anchor from the view's origin
      float shutter = 1F / 90F;
      int torches;     // torches and headlights near the blood: place from the anchor, level, reach | direction, cone, strength | colour, car
      int cars;
      final float[] car = new float[72];
      final float[] torchP = new float[16], torchD = new float[16], torchC = new float[16];
      int devView;
      int[] rect = new int[4]; // window px that may hold particles (x, y, w, h)
      float targetScale = 1F;     // target px size in window px (2: half resolution)

      /** The same liquid for another player's view (split screen): only where it is drawn differs. */
      Params viewed() {
         try {
            Params c = (Params)clone();
            c.map = new float[6];
            c.vp = new float[4];
            c.rect = new int[4];
            return c;
         } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
         }
      }
   }

   static volatile boolean failed;
   private static boolean ready;
   private static final HashMap<String, Integer> PROG = new HashMap<>();
   private static final HashMap<Long, Integer> LOC = new HashMap<>();
   private static int bP, bV, bX, bW, bL, bE, bC, bS, bSP, bSV, bSD, bT, bA, bG, bU, bR, bO, bPT, bPG, bPC, bPL, bAN, bBR;
   private static int filmA, filmB, flowA, flowB, depB, depW, vao;
   private static int tw, th, tDepth, tDepth2, tThick, fbo;
   private static int top;
   static int rounds = 6, sweeps = 2; // of a brick's own sweeps (12 in all, as jacobi / 2)
   static boolean LOCAL = true; // (the lab: false = 24 half sweeps over the grid)
   static boolean SMALL = true, SLOW = true; // (the lab: the hash table by the particles, the film no faster than the solver)
   private static float filmAcc;
   private static int filmN = 1000; // film steps so far: the clock of the pages
   static boolean TILES = true, STILL = true, TOP = true; // (the lab compares)
   static java.util.function.Consumer<String> prof; // the lab: a pass ends here
   static void p(String pass) {
      if (prof != null) {
         prof.accept(pass);
      }
      if (Config.DEV_LIQUID_PASSES) { // (a section is named by the pass before it: GpuSections wants the name first)
         if (section != null) {
            GpuSections.markNow(section, true);
         }
         section = "liquid>" + pass.replace(' ', '_') + tag;
         GpuSections.markNow(section, false);
      }
   }

   private static String section;
   static String tag = "";

   /** Render thread, at the end of the physics and of a drawing: no section runs on into the game's own work. */
   static void endPasses() {
      if (section != null) {
         GpuSections.markNow(section, true);
         section = null;
      }
   }

   private static int gridNodes, parts, pages, pagesRow, prog;
   private static float acc;
   private static int stepIndex;
   private static float rest;
   static long steps, simFrames, drawFrames;
   static final int[] GRID = {112, 112, 96};

   // ------------------------------------------------------------------------------------------------------- plumbing

   static int compute(String name, String src) {
      Integer had = PROG.get("c " + name);
      if (had != null) {
         return had;
      }
      int sh = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
      GL20.glShaderSource(sh, src);
      GL20.glCompileShader(sh);
      if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) {
         throw new IllegalStateException(name + ": " + GL20.glGetShaderInfoLog(sh, 4096));
      }
      int p = GL20.glCreateProgram();
      GL20.glAttachShader(p, sh);
      GL20.glLinkProgram(p);
      GL20.glDeleteShader(sh);
      if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
         throw new IllegalStateException(name + " link: " + GL20.glGetProgramInfoLog(p, 4096));
      }
      PROG.put("c " + name, p);
      return p;
   }

   static int draw(String name, String vs, String fs) {
      Integer had = PROG.get("d " + name);
      if (had != null) {
         return had;
      }
      int p = Shaders.program("liquid " + name, vs, fs);
      if (p == 0) {
         throw new IllegalStateException(name + " did not link");
      }
      PROG.put("d " + name, p);
      return p;
   }

   static void use(int p) {
      prog = p;
      GL20.glUseProgram(p);
   }

   static int loc(String n) {
      return LOC.computeIfAbsent((long)prog << 32 | n.hashCode() & 0xFFFFFFFFL, k -> GL20.glGetUniformLocation(prog, n));
   }

   static void u1(String n, float a) {
      GL20.glUniform1f(loc(n), a);
   }

   static void i1(String n, int a) {
      GL20.glUniform1i(loc(n), a);
   }

   static void u4(String n, float a, float b, float c, float d) {
      GL20.glUniform4f(loc(n), a, b, c, d);
   }

   static void i4(String n, int a, int b, int c, int d) {
      GL20.glUniform4i(loc(n), a, b, c, d);
   }

   static int buffer(long bytes) {
      int b = GL15.glGenBuffers();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, b);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, bytes, GL15.GL_DYNAMIC_COPY);
      zero(b);
      return b;
   }

   static void zero(int b) {
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, b);
      GL43.glClearBufferData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R32UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (ByteBuffer)null);
   }

   static void bind(int at, int b) {
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, at, b);
   }

   private static void barrier() {
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
   }

   static int tex2(int internal, int w, int h) {
      int t = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
      GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, internal, w, h);
      boolean ints = internal == GL30.GL_R32UI;
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, ints ? GL11.GL_NEAREST : GL11.GL_LINEAR);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, ints ? GL11.GL_NEAREST : GL11.GL_LINEAR);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
      clear(t, GL11.GL_TEXTURE_2D, internal, ints);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      return t;
   }

   private static void clear(int t, int target, int internal, boolean ints) {
      if (GL.getCapabilities().glClearTexImage != 0L) {
         org.lwjgl.opengl.GL44.glClearTexImage(t, 0, ints ? GL30.GL_RED_INTEGER : GL11.GL_RGBA, ints ? GL11.GL_UNSIGNED_INT : GL11.GL_FLOAT, (ByteBuffer)null);
      }
   }

   static boolean init(Params q) {
      if (ready || failed) {
         return ready;
      }
      try {
         if (!GL.getCapabilities().OpenGL43) {
            throw new IllegalStateException("needs OpenGL 4.3");
         }
         parts = q.particles;
         pages = q.pages;
         pagesRow = 32;
         bP = buffer(parts * 16L);
         bV = buffer(parts * 16L);
         bX = buffer(parts * 16L);
         bW = buffer(WORLD * 4L); // the squares' words, their fits, their ground (LiquidGlsl.groundAt), the plants of the ground floor (LiquidPlantsGlsl.WORDS)
         bL = buffer(CELLS * 4L);
         bE = buffer(MAX_EVENTS * EVENT * 4L);
         bPT = buffer(CELLS * 16L * 4L);
         bPG = buffer(pages * LiquidFilmGlsl.PAGE * 4L);
         bPC = buffer(64L);
         bPL = buffer(pages * 4L);
         int h = pages / pagesRow * LiquidFilmGlsl.T, w = pagesRow * LiquidFilmGlsl.T;
         filmA = tex2(GL30.GL_RGBA16F, w, h);
         filmB = tex2(GL30.GL_RGBA16F, w, h);
         depB = tex2(GL30.GL_R32UI, w, h);
         depW = tex2(GL30.GL_R32UI, w, h);
         vao = GL30.glGenVertexArrays();
         ready = true;
         Log.info("liquid: " + parts + " particles, " + pages + " film pages (" + w + "x" + h + ")");
      } catch (Throwable t) {
         failed = true;
         Log.warn("liquid: off: " + t);
      }
      return ready;
   }

   private static void flowTextures() {
      if (flowA != 0) {
         return;
      }
      int h = pages / pagesRow * LiquidFilmGlsl.T, w = pagesRow * LiquidFilmGlsl.T;
      for (int k = 0; k < 2; k++) {
         int t = GL11.glGenTextures();
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, t);
         GL42.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, GL30.GL_RGBA16F, w, h, 3);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         clear(t, GL30.GL_TEXTURE_2D_ARRAY, GL30.GL_RGBA16F, false);
         if (k == 0) {
            flowA = t;
         } else {
            flowB = t;
         }
      }
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
   }

   private static void hashBuffers() {
      if (bC == 0) {
         bC = buffer((HN + 1) * 4L);
         bS = buffer(parts * 4L);
         bSP = buffer(parts * 16L);
         bSV = buffer(parts * 16L);
         bSD = buffer(parts * 16L);
         bT = buffer((256 + HN) * 4L);
      }
   }

   private static void solverBuffers(int solver) {
      if (solver == SPH || solver == PBF) {
         hashBuffers();
      }
      gridNodes = GRID[0] * GRID[1] * GRID[2];
      if ((solver == MPM || solver == FLIP) && bA == 0) {
         bA = buffer(parts * 48L);
      }
      if (solver == MPM && bG == 0 || solver == FLIP && bU == 0) {
         if (bG != 0) {
            GL15.glDeleteBuffers(bG);
         }
         bG = buffer(gridNodes * (solver == FLIP ? 32L : 16L));
      }
      if ((solver == MPM || solver == FLIP) && bBR == 0) {
         bBR = buffer(16L + gridNodes / 64 * 8L);
      }
      if (solver == FLIP && bU == 0) {
         bU = buffer(gridNodes * 16L);
         bR = buffer(gridNodes * 8L);
         bO = buffer(gridNodes * 16L);
      }
   }

   private static final FloatBuffer EV = BufferUtils.createFloatBuffer(MAX_EVENTS * EVENT);
   private static final IntBuffer CELL = BufferUtils.createIntBuffer(WORLD);

   private static void put(int b, int[] a) {
      CELL.clear();
      CELL.put(a).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, b);
      GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, CELL);
   }

   // ------------------------------------------------------------------------------------------------------ simulation

   private static float h(Params q) {
      return 2.1F * q.spacing;
   }

   /** The kernel's density of a cubic lattice at the rest spacing. */
   private static float restDensity(Params q) {
      double h = h(q), s = 0;
      for (int i = -3; i <= 3; i++) {
         for (int j = -3; j <= 3; j++) {
            for (int k = -3; k <= 3; k++) {
               double r2 = (i * i + j * j + k * k) * (double)q.spacing * q.spacing, d = h * h - r2;
               if (d > 0) {
                  s += 315.0 / (64.0 * Math.PI * Math.pow(h, 9)) * d * d * d;
               }
            }
         }
      }
      return (float)s;
   }

   private static int gustTex;

   /** The wind for the bound program: its uniforms, the gust field on unit 5. */
   private static void wind(Params q) {
      if (loc("uWind") < 0) {
         return;
      }
      u4("uWind", q.windX, q.windY, Air.TAKE, (float)((q.airTime < 0.0 ? q.time : q.airTime) % 512.0));
      u4("uGust", q.gust[0], q.gust[1], q.gust[2], q.gust[3]);
      GL13.glActiveTexture(GL13.GL_TEXTURE5);
      if (gustTex == 0) {
         gustTex = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
         java.nio.ByteBuffer b = BufferUtils.createByteBuffer(1024);
         for (int i = 0; i < 1024; i++) {
            double v = Math.sin((i & 31) * 127.1F + (i >> 5) * 311.7F) * 43758.5453; // Sway.hash: the same field as the grass
            b.put((byte)Math.round((float)(v - Math.floor(v)) * 255F));
         }
         b.flip();
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
         GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R8, 32, 32);
         GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 32, 32, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, b);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
      }
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gustTex);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   static void common(Params q, float dt) {
      wind(q);
      i4("uAnchor", q.anchorX, q.anchorY, parts, stepIndex);
      u4("uStep", dt, (float)(q.time % 1000.0), Air.GRAVITY, q.spacing);
      u4("uFluid", q.viscosity, q.waterViscosity, q.tension, q.waterTension);
      u4("uKern", h(q), 1F / rest, q.solver == MPM ? 14F : 9F, (float)Math.sqrt(q.reach));
      int c = loc("uCarN");
      if (c >= 0) {
         GL20.glUniform1i(c, q.cars);
         if (q.cars > 0) {
            GL20.glUniform4fv(loc("uCar"), q.car);
         }
      }
      LiquidCarsGpu.uniforms();
      int pl = loc("uPlants");
      if (pl >= 0) {
         GL20.glUniform1i(pl, q.plants ? 1 : 0);
      }
      int h = loc("uHn");
      if (h >= 0) {
         GL30.glUniform1ui(h, hn);
      }
   }

   private static int skins;
   private static final java.util.ArrayDeque<Skin> SKIN_WAIT = new java.util.ArrayDeque<>();
   static final java.util.concurrent.atomic.AtomicIntegerArray READY = new java.util.concurrent.atomic.AtomicIntegerArray(SKINS); // layers that are drawn (else a film on it would find no shape there and be gone)

   /** The new layers, a few a frame; a map that is not on the GPU yet is asked again later. */
   private static void skins(Params q) {
      if (skins == 0) {
         skins = GL11.glGenTextures();
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, skins);
         GL42.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, GL11.GL_RGBA8, 64, 128, SKINS);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         clear(skins, GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_RGBA8, false);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      }
      SKIN_WAIT.addAll(q.skins);
      q.skins.clear();
      if (SKIN_WAIT.isEmpty()) {
         return;
      }
      use(compute("skin", LiquidGlsl.SKIN));
      GL42.glBindImageTexture(0, skins, 0, true, 0, GL15.GL_READ_WRITE, GL11.GL_RGBA8);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      for (int left = Math.min(8, SKIN_WAIT.size()); left > 0; left--) {
         Skin s = SKIN_WAIT.poll();
         boolean there = true;
         for (zombie.core.textures.Texture t : s.maps) {
            there &= t != null && t.isReady() && t.getID() > 0;
         }
         for (zombie.core.textures.Texture t : s.arts) {
            there &= t == null || t.isReady() && t.getID() > 0;
         }
         if (!there) {
            if (s.tries++ < 600) {
               SKIN_WAIT.add(s);
            }
            continue;
         }
         READY.set(s.layer, 1);
         i1("uLayer", s.layer);
         skinPass(0);
         for (int i = 0; i < Math.max(s.maps.size(), s.rawTex != 0 ? 1 : 0); i++) {
            zombie.core.textures.Texture art = i < s.arts.size() ? s.arts.get(i) : null;
            if (art != null) {
               GL13.glActiveTexture(GL13.GL_TEXTURE1);
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, art.getID());
               GL13.glActiveTexture(GL13.GL_TEXTURE0);
               u4("uArt", Math.round(art.getXStart() * art.getWidthHW()), Math.round(art.getYStart() * art.getHeightHW()), art.getWidth(), art.getHeight());
               u4("uArtOff", art.offsetX, art.offsetY, 1F, s.cut);
            } else {
               u4("uArtOff", 0F, 0F, 0F, 0F);
            }
            if (s.rawTex != 0) {
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, s.rawTex);
               u4("uSrc", 0F, 0F, 128F, 256F);
               u4("uOff", 0F, 0F, 0F, 0F);
            } else {
               zombie.core.textures.Texture t = s.maps.get(i);
               GL11.glBindTexture(GL11.GL_TEXTURE_2D, t.getID());
               u4("uSrc", Math.round(t.getXStart() * t.getWidthHW()), Math.round(t.getYStart() * t.getHeightHW()), t.getWidth(), t.getHeight());
               u4("uOff", t.offsetX, t.offsetY, s.lift.get(i), 0F);
            }
            skinPass(1);
         }
         skinPass(2);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
   }

   private static void skinPass(int pass) {
      i1("uPass", pass);
      GL43.glDispatchCompute(8, 16, 1);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
   }

   static boolean lab; // no game behind it
   private static final float[] WIND = new float[13 + Sway.MAX_PUSH * 4];
   private static final FloatBuffer SWAY_PUSH = BufferUtils.createFloatBuffer(Sway.MAX_PUSH * 4);

   /** The wind of this frame, for the blood on swaying plants (foliageSway); without it they stand still. */
   private static void sway(boolean on) {
      int gust = on && !lab ? Sway.wind(WIND) : 0;
      if (on) {
         u4("uSwWind", WIND[0], WIND[1], WIND[2], WIND[3]);
         if (gust != 0) {
            u4("uSwPh", WIND[4], WIND[5], WIND[6], WIND[7]);
            u4("uSwGust", WIND[8], WIND[9], WIND[10], WIND[11]);
            i1("uSwPushN", (int)WIND[12]);
            SWAY_PUSH.clear();
            SWAY_PUSH.put(WIND, 13, Sway.MAX_PUSH * 4).flip();
            GL20.glUniform4fv(loc("uSwPush"), SWAY_PUSH);
         }
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE6);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gust);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   private static void bindSkins(boolean on) {
      LiquidCarsGpu.bindShape(on);
      GL13.glActiveTexture(GL13.GL_TEXTURE7);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, on ? skins : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   private static void bindParticles() {
      bind(0, bP);
      bind(1, bV);
      bind(2, bX);
      bind(3, bW);
   }

   /** The frame's physics: the new liquid, the particles' steps, the film's. */
   static void sim(Params q) {
      if (!init(q)) {
         return;
      }
      if (rest == 0F) {
         rest = restDensity(q);
      }
      if (q.world != null) {
         put(bW, q.world);
         if (q.land) {
            bedOf = Long.MIN_VALUE; // a street lies smoother than open ground
         }
      }
      if (q.light != null) {
         put(bL, q.light);
      }
      if (q.shiftX != 0 || q.shiftY != 0) {
         use(compute("shift", LiquidRainGlsl.SHIFT));
         GL20.glUniform2f(loc("uShift"), q.shiftX, q.shiftY);
         i1("uCount", parts);
         bind(0, bP);
         GL43.glDispatchCompute((top + 63) / 64, 1, 1);
         barrier();
         q.shiftX = q.shiftY = 0;
         LiquidSeep.clear();
      }
      LiquidSeep.take(q);
      if (q.ground || q.water != null) {
         simGround(q);
      }
      keep();
      LiquidCarsGpu.list(q);
      if (!q.live && !q.filmLive && q.nEvents == 0 && !LiquidCarsGpu.busy()) {
         return;
      }
      simFrames++;
      top = q.top <= 0 || !TOP ? parts : Math.min(parts, q.top);
      if (q.wipe) {
         zero(bP);
         q.wipe = false;
      }
      skins(q);
      solverBuffers(q.solver);
      bindParticles();
      bindSkins(true);
      if (q.nEvents > 0) {
         EV.clear();
         EV.put(q.events, 0, q.nEvents * EVENT).flip();
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bE);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)MAX_EVENTS * EVENT * 4L, GL15.GL_STREAM_DRAW);
         GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, EV);
         use(compute("emit", LiquidGlsl.EMIT));
         common(q, 0F);
         GL20.glUniform2i(loc("uEmit"), q.emitted, q.nEvents);
         bind(4, bE);
         GL43.glDispatchCompute((q.emitted + 63) / 64, 1, 1);
         barrier();
         p("emit");
      }
      float step = 1F / q.substepHz;
      acc = Math.min(acc + q.dt, 0.05F);
      int n = (int)(acc / step);
      acc -= n * step;
      if (q.live) {
         for (int i = 0; i < n; i++) {
            step(q, step);
            steps++;
            stepIndex++;
         }
         p("solver");
      }
      if (q.live && q.surface == ANISO && q.solver != DROPS && (n > 0 || q.nEvents > 0 || !STILL)) { // (nothing moved: last frame's shapes stand)
         hashBuffers();
         if (bAN == 0) {
            bAN = buffer(parts * 32L);
         }
         hash(q, 0F, 0F);
         p("hash");
         bind(11, bAN);
         run(compute("aniso", LiquidGlsl.ANISO), q, 0F, -1, top, 64);
         p("aniso");
      }
      if (q.filmLive && (q.filmStep || relist > 0) || q.live || LiquidCarsGpu.busy()) {
         filmAcc = Math.min(filmAcc + q.dt, 1F / 30F);
         washed = Math.min(washed + Math.max(q.dt, q.whole), 0.4F);
         if (q.live && n > 0 || filmAcc >= step * 0.999F || !SLOW) { // (between two steps nothing lands: the film can wait too)
            film(q, filmAcc);
            filmAcc = washed = 0F;
            p("film step");
         }
      }
      bindSkins(false);
      for (int i = 0; i < 16; i++) {
         bind(i, 0);
      }
      GL20.glUseProgram(0);
   }

   private static void run(int p, Params q, float dt, int pass, int count, int group) {
      use(p);
      common(q, dt);
      if (pass >= 0) {
         i1("uPass", pass);
      }
      GL43.glDispatchCompute((count + group - 1) / group, 1, 1);
      barrier();
   }

   private static int hn = HN;

   private static void zero(int b, long bytes) {
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, b);
      GL43.glClearBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, GL30.GL_R32UI, 0L, bytes, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, (IntBuffer)null);
   }

   private static void hash(Params q, float pred, float dt) {
      hn = SMALL ? Math.max(4096, Math.min(HN, Integer.highestOneBit(Math.max(1, top) * 4 - 1))) : HN;
      zero(bC, (hn + 1) * 4L);
      zero(bT, (256 + hn) * 4L);
      bind(5, bC);
      bind(6, bS);
      bind(7, bSP);
      bind(8, bSV);
      bind(9, bSD);
      bind(10, bT);
      use(compute("count", LiquidGlsl.HASH_COUNT));
      common(q, dt);
      u1("uPred", pred);
      GL43.glDispatchCompute((top + 63) / 64, 1, 1);
      barrier();
      use(compute("sum", LiquidGlsl.HASH_SUM));
      i1("uPass", 0);
      GL43.glDispatchCompute(hn / 256, 1, 1);
      barrier();
      i1("uPass", 1);
      GL43.glDispatchCompute(1, 1, 1);
      barrier();
      i1("uPass", 2);
      GL43.glDispatchCompute(hn / 256, 1, 1);
      barrier();
      use(compute("scatter", LiquidGlsl.HASH_SCATTER));
      common(q, dt);
      u1("uPred", pred);
      GL43.glDispatchCompute((top + 63) / 64, 1, 1);
      barrier();
   }

   static int pbfIterations = 3, sphSub = 4, mpmSub = 4, jacobi = 24;

   private static void step(Params q, float dt) {
      switch (q.solver) {
         case PBF: {
            run(compute("predict", LiquidGlsl.PREDICT), q, dt, -1, top, 64);
            hash(q, dt, dt);
            int p = compute("pbf", LiquidGlsl.PBF);
            for (int k = 0; k < pbfIterations; k++) {
               run(p, q, dt, 0, top, 64);
               run(p, q, dt, 1, top, 64);
               run(p, q, dt, 2, top, 64);
            }
            run(p, q, dt, 3, top, 64);
            use(compute("writeback", LiquidGlsl.WRITEBACK));
            u1("uAbsorb", q.absorb);
            u1("uIntegrate", 0F);
            run(prog, q, dt, -1, top, 64);
            break;
         }
         case SPH: {
            float d = dt / sphSub;
            for (int s = 0; s < sphSub; s++) {
               run(compute("predict", LiquidGlsl.PREDICT), q, d, -1, top, 64);
               hash(q, 0F, d);
               int p = compute("sph", LiquidGlsl.SPH);
               run(p, q, d, 0, top, 64);
               run(p, q, d, 1, top, 64);
               use(compute("writeback", LiquidGlsl.WRITEBACK));
               u1("uAbsorb", q.absorb);
               u1("uIntegrate", d);
               run(prog, q, d, -1, top, 64);
            }
            break;
         }
         case MPM: {
            float d = dt / mpmSub;
            bind(5, bG);
            bind(6, bA);
            for (int s = 0; s < mpmSub; s++) {
               bricks(q, 1);
               use(compute("mpm", LiquidGlsl.MPM));
               grid(q);
               u1("uAbsorb", q.absorb);
               run(prog, q, d, 0, top, 64);
               run(prog, q, d, 1, top, 64);
               overBricks(prog, 2);
               run(prog, q, d, 3, top, 64);
            }
            break;
         }
         case FLIP: {
            bind(5, bG);
            bind(6, bA);
            bind(7, bU);
            bind(8, bR);
            bind(9, bO);
            bricks(q, 0);
            use(compute("flip", LiquidGlsl.FLIP));
            grid(q);
            u1("uAbsorb", q.absorb);
            p("bricks");
            run(prog, q, dt, 0, top, 64);
            p("to grid");
            overBricks(prog, 1);
            overBricks(prog, 6);
            overBricks(prog, 7);
            p("faces");
            if (LOCAL) {
               i1("uSweeps", sweeps);
               for (int k = 0; k < rounds; k++) {
                  overBricks(prog, 8);
               }
            } else {
               for (int k = 0; k < jacobi; k++) {
                  overBricks(prog, 2 + (k & 1));
               }
            }
            p("pressure");
            overBricks(prog, 4);
            run(prog, q, dt, 5, top, 64);
            break;
         }
         default:
      }
      use(compute("fly", LiquidGlsl.BALLISTIC));
      u1("uSolver", q.solver == DROPS ? 0F : 1F);
      run(prog, q, dt, -1, top, 64);
   }

   private static float gridDx(Params q) {
      return 2F * q.spacing;
   }

   private static void grid(Params q) {
      float dx = gridDx(q);
      GL20.glUniform4i(loc("uGrid"), GRID[0], GRID[1], GRID[2], 0);
      u4("uGrid0", snap(q.gx, dx) - GRID[0] / 2 * dx, snap(q.gy, dx) - GRID[1] / 2 * dx, snap(q.gz, dx) - 4 * dx, dx);
   }

   /** Last step's bricks emptied, this step's listed. */
   private static void bricks(Params q, int clear) {
      bind(10, bBR);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, bBR);
      use(compute("brick", LiquidGlsl.BRICK));
      common(q, 0F);
      grid(q);
      if (clear == 0 && bricksOf != FLIP || clear == 1 && bricksOf != MPM) { // the other solver's leavings
         zero(bG);
         zero(bBR);
         if (clear == 0) {
            zero(bU);
            zero(bR);
         }
         bricksOf = clear == 0 ? FLIP : MPM;
      } else {
         overBricks(prog, clear);
      }
      i1("uPass", 2);
      GL43.glDispatchCompute(1, 1, 1);
      barrier();
      i1("uPass", 3);
      GL43.glDispatchCompute((top + 63) / 64, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
   }

   private static int bricksOf = -1;

   private static void overBricks(int p, int pass) {
      i1("uPass", pass);
      GL43.glDispatchComputeIndirect(0L);
      barrier();
   }

   private static float snap(float v, float dx) {
      return Math.round(v / dx) * dx;
   }

   static void filmUniforms(Params q) {
      i4("uPages", pages, pagesRow, filmN, q.film);
   }

   static void bindFilm() {
      bind(12, bPT);
      bind(13, bPG);
      bind(14, bPC);
      bind(15, bPL);
   }

   private static float washed; // since the last film step, by the clock

   private static void film(Params q, float dt) {
      filmN++;
      relist--;
      stepped = true;
      bindFilm();
      LiquidWatersGpu.bindTo(11);
      if (q.live) {
         use(compute("deposit", LiquidFilmGlsl.DEPOSIT));
         filmUniforms(q);
         u4("uDep", q.scale, q.splash, q.water == null ? -99F : q.winZ, 0F);
         GL42.glBindImageTexture(0, depB, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         GL42.glBindImageTexture(1, depW, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         LiquidCarsGpu.bindLand();
         LiquidPlantsGpu.bindLand(q);
         run(prog, q, dt, -1, top, 64);
      }
      if (LiquidSeep.any()) {
         use(compute("deposit", LiquidFilmGlsl.DEPOSIT));
         filmUniforms(q);
         u4("uDep", q.scale, 0F, q.water == null ? -99F : q.winZ, 1F);
         GL42.glBindImageTexture(0, depB, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         GL42.glBindImageTexture(1, depW, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         LiquidCarsGpu.bindLand();
         LiquidPlantsGpu.bindLand(q);
         LiquidSeep.bind();
         run(prog, q, dt, -1, LiquidSeep.RING, 64);
         bindParticles();
         p("seep");
      }
      LiquidCarsGpu.step(q, dt, washed, depB, depW);
      LiquidPlantsGpu.step(q, dt, filmN);
      LiquidGlassGpu.washHouses(q, washed, filmA);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      use(compute("list", LiquidFilmGlsl.LIST));
      filmUniforms(q);
      u1("uAwake", 12F);
      GL20.glUniform2f(loc("uWash"), q.rain, q.snowfall);
      GL20.glUniform2i(loc("uMap"), q.mapX, q.mapY);
      run(prog, q, dt, 0, 1, 64);
      run(prog, q, dt, 1, pages, 64);
      GL42.glMemoryBarrier(GL42.GL_COMMAND_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      if (q.film >= PIPES) {
         flowTextures();
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, flowA);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
      GL42.glBindImageTexture(0, filmB, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, depB, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL42.glBindImageTexture(2, depW, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      if (flowB != 0) {
         GL42.glBindImageTexture(3, flowB, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      }
      boolean water = q.ground && gInk != 0 && Config.LIQUID_STREAMS;
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, water ? gState : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL42.glBindImageTexture(4, water ? gInk : 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      use(compute("film", LiquidFilmGlsl.STEP));
      common(q, dt);
      i1("uWater", water ? 1 : 0);
      filmUniforms(q);
      u4("uFilm", 0.045F / Math.max(0.2F, q.viscosity * 10F), 0.30F, 1.1F, q.dryS);
      u4("uFilm2", q.rain, q.setS, q.snowfall, 0.5F);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, bPC);
      GL43.glDispatchComputeIndirect(4L);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      use(compute("filmcopy", LiquidFilmGlsl.COPY));
      filmUniforms(q);
      GL42.glBindImageTexture(0, filmB, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, filmA, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      if (flowB != 0) {
         GL42.glBindImageTexture(2, flowB, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
         GL42.glBindImageTexture(3, flowA, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      }
      GL43.glDispatchComputeIndirect(4L);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
      for (int i = 0; i < 6; i++) {
         GL42.glBindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
   }

   // ------------------------------------------------------------------------------------------ a pass of pzopt.LiquidTracks

   static boolean waterOn(Params q) {
      return q.ground && gState != 0;
   }

   /** For the program in use: the squares, the film to read and to write, what is to be laid on it wet, the ground's water. */
   static void openFilm(Params q) {
      bind(3, bW);
      bindFilm();
      filmUniforms(q);
      i4("uAnchor", 0, 0, 0, 0); // (squares of the world)
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, waterOn(q) ? gState : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
      GL42.glBindImageTexture(0, filmA, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, depB, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
   }

   static void closeFilm() {
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      for (int i = 0; i < 16; i++) {
         bind(i, 0);
      }
      GL20.glUseProgram(0);
   }

   // ------------------------------------------------------------------------------- pages to the store and back (LiquidKeep)

   /** Who gets what an errand brings (render thread). */
   interface Keeper {
      /** film: the film's step; order: this errand's place among all. */
      void table(int[] pages, int film, int order, long seq);

      void taken(int[] pages, short[][] texels, int order, long seq);

      void given(Errand e, int order);
   }

   /** An errand of the game thread's: the table of the pages, pages to read, to put back, to give up. */
   static final class Errand {
      static final int TABLE = 0, TAKE = 1, GIVE = 2, DROP = 3;
      final Keeper keep;
      final int what;
      int[] slots;                  // TAKE: at most TAKEN pages
      int[] drops;                  // DROP: k0, k1, chg (-1: whatever is on it), 0 each
      LiquidPage[] pages;           // GIVE: at most GIVEN, and
      short[][] texels;             // what is on them
      long seq;                     // the wipes the game thread had asked for when this one was

      Errand(Keeper keep, int what) {
         this.keep = keep;
         this.what = what;
      }
   }

   static final java.util.concurrent.ConcurrentLinkedQueue<Errand> errands = new java.util.concurrent.ConcurrentLinkedQueue<>();
   static final int TAKEN = 32;
   static volatile boolean stepped; // since the last table: something may have changed
   private static int relist;       // steps the pages' neighbours are looked up in though nothing runs
   private static int bTake, bBack, bGive, bDrop;
   private static ByteBuffer back;  // bBack's memory (null: read by a call)
   private static ByteBuffer giveMem;
   private static Errand reading;
   private static long fence;
   private static int fenceAge, readN, readOrder, order;
   private static final int HEAD = LiquidFilmGlsl.PAGE * 4, PAGE_BYTES = LiquidPage.SHORTS * 2;

   static int pages() {
      return pages;
   }

   static int filmN() {
      return filmN;
   }

   /** What the game thread asked for; a reading comes back some frames later, without waiting. */
   private static void keep() {
      if (reading != null && ++fenceAge >= 3) {
         int w = GL32.glClientWaitSync(fence, 0, 0L);
         if (w == GL32.GL_ALREADY_SIGNALED || w == GL32.GL_CONDITION_SATISFIED) {
            GL32.glDeleteSync(fence);
            fetched();
         } else {
            fenceAge = 1;
         }
      }
      boolean any = false;
      for (Errand e; (e = errands.peek()) != null;) {
         if (e.what <= Errand.TAKE && reading != null) {
            break; // one at a time
         }
         errands.poll();
         if (!any) {
            any = true;
            bindFilm();
         }
         run(e);
         if (e.what <= Errand.TAKE) {
            fence = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
            GL11.glFlush();
         }
      }
      if (any) {
         for (int i = 12; i < 16; i++) {
            bind(i, 0);
         }
         bind(0, 0);
         p("keep");
      }
   }

   private static void run(Errand e) {
      order++;
      switch (e.what) {
         case Errand.TABLE -> {
            backBuffer();
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bPG);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, bBack);
            GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, 0L, (long)pages * HEAD);
            begin(e);
            stepped = false;
         }
         case Errand.TAKE -> {
            backBuffer();
            if (bTake == 0) {
               bTake = buffer((long)TAKEN * PAGE_BYTES);
            }
            use(compute("take", LiquidFilmGlsl.TAKE));
            keepUniforms();
            GL20.glUniform1iv(loc("uTake"), e.slots);
            bind(0, bTake);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
            GL43.glDispatchCompute(8, 8, e.slots.length);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bPG);
            GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, bBack);
            for (int i = 0; i < e.slots.length; i++) {
               GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, (long)e.slots[i] * HEAD, (long)i * HEAD, HEAD);
            }
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, bTake);
            GL31.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER, 0L, (long)pages * HEAD, (long)e.slots.length * PAGE_BYTES);
            begin(e);
         }
         case Errand.GIVE -> {
            int n = e.pages.length;
            if (giveMem == null) {
               giveMem = BufferUtils.createByteBuffer(LiquidFilmGlsl.GIVEN * (32 + PAGE_BYTES));
               bGive = buffer(giveMem.capacity());
            }
            giveMem.clear();
            for (int i = 0; i < n; i++) {
               LiquidPage p = e.pages[i];
               int o = i * 32;
               giveMem.putInt(o, p.x & 0xFFFF | p.y << 16).putInt(o + 4, p.level + 64 << 4 | p.face).putInt(o + 8, (int)p.m).putInt(o + 12, (int)(p.m >>> 32)).putInt(o + 16, p.wet() ? 1 : 0).putInt(o + 20, 0).putInt(o + 24, 0).putInt(o + 28, 0);
               giveMem.position(LiquidFilmGlsl.GIVEN * 32 + i * PAGE_BYTES);
               giveMem.asShortBuffer().put(e.texels[i]);
            }
            giveMem.position(0).limit(LiquidFilmGlsl.GIVEN * 32 + n * PAGE_BYTES);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bGive);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)giveMem.capacity(), GL15.GL_STREAM_DRAW);
            GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, giveMem);
            use(compute("give", LiquidFilmGlsl.GIVE));
            keepUniforms();
            bind(0, bGive);
            GL42.glBindImageTexture(0, filmA, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA16F);
            GL20.glUniform2i(loc("uPass"), 0, n);
            GL43.glDispatchCompute(1, 1, 1);
            barrier();
            GL20.glUniform2i(loc("uPass"), 1, n);
            GL43.glDispatchCompute(8, 8, n);
            GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
            relist = 2;
            stepped = true;
            e.keep.given(e, order);
         }
         default -> {
            IntBuffer b = BufferUtils.createIntBuffer(e.drops.length);
            b.put(e.drops).flip();
            if (bDrop == 0) {
               bDrop = GL15.glGenBuffers();
            }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bDrop);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, b, GL15.GL_STREAM_DRAW);
            use(compute("drop", LiquidFilmGlsl.DROP));
            keepUniforms();
            i1("uDrop", e.drops.length / 4);
            bind(0, bDrop);
            GL43.glDispatchCompute((e.drops.length / 4 + 63) / 64, 1, 1);
            barrier();
            relist = 2;
            stepped = true;
         }
      }
   }

   private static void keepUniforms() {
      i4("uPages", pages, pagesRow, filmN, FILM);
   }

   private static void begin(Errand e) {
      GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, 0);
      GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
      reading = e;
      readN = filmN;
      readOrder = order;
      fenceAge = 0;
   }

   private static void backBuffer() {
      if (bBack != 0) {
         return;
      }
      long size = (long)pages * HEAD + (long)TAKEN * PAGE_BYTES;
      bBack = GL15.glGenBuffers();
      GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, bBack);
      if (GL.getCapabilities().glBufferStorage != 0L) {
         int f = GL30.GL_MAP_READ_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL44.glBufferStorage(GL31.GL_COPY_WRITE_BUFFER, size, f | GL44.GL_CLIENT_STORAGE_BIT);
         back = GL30.glMapBufferRange(GL31.GL_COPY_WRITE_BUFFER, 0L, size, f);
      } else {
         GL15.glBufferData(GL31.GL_COPY_WRITE_BUFFER, size, GL15.GL_STREAM_READ);
      }
   }

   private static ByteBuffer read(long at, int bytes) {
      ByteBuffer b = BufferUtils.createByteBuffer(bytes);
      if (back != null) {
         b.put(0, back, (int)at, bytes);
      } else {
         GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, bBack);
         GL15.glGetBufferSubData(GL31.GL_COPY_WRITE_BUFFER, at, b);
         GL15.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, 0);
      }
      return b;
   }

   private static void fetched() {
      Errand e = reading;
      reading = null;
      int n = e.what == Errand.TABLE ? pages : e.slots.length;
      int[] head = new int[n * LiquidFilmGlsl.PAGE];
      read(0L, n * HEAD).asIntBuffer().get(head);
      if (e.what == Errand.TABLE) {
         e.keep.table(head, readN, readOrder, e.seq);
         return;
      }
      ByteBuffer all = read((long)pages * HEAD, n * PAGE_BYTES);
      short[][] t = new short[n][LiquidPage.SHORTS];
      for (int i = 0; i < n; i++) {
         all.position(i * PAGE_BYTES);
         all.asShortBuffer().get(t[i]);
      }
      e.keep.taken(head, t, readOrder, e.seq);
   }

   /** Render thread, for a save: everything asked for so far is done and what it reads is there. It waits for the GPU. */
   static void flush() {
      if (!ready || failed) {
         return;
      }
      for (int i = 0; i < 64 && (reading != null || !errands.isEmpty()); i++) {
         if (reading != null) {
            GL11.glFinish();
            GL32.glDeleteSync(fence);
            fetched();
         }
         keep();
      }
      GL20.glUseProgram(0);
   }

   // --------------------------------------------------------------------------------------------------------- drawing

   static void view(Params q) {
      u4("uMapA", q.map[0], q.map[1], q.map[2], q.map[3]);
      u4("uMapB", q.map[4], q.map[5], 0F, 0F);
      u4("uVp", q.vp[0], q.vp[1], q.vp[2], q.vp[3]);
      u4("uOrg", q.orgX, q.orgY, (float)(q.time % 1000.0), q.shutter);
      u1("uOrgZ", q.orgZ);
      u4("uSun", q.sun[0], q.sun[1], q.sun[2], q.sun[3]);
      u4("uSky", q.sky[0], q.sky[1], q.sky[2], q.sky[3]);
      i4("uAnchor", q.anchorX, q.anchorY, parts, 0);
      int l = loc("uTn");
      if (l >= 0) {
         GL20.glUniform1i(l, q.torches);
         if (q.torches > 0) {
            GL20.glUniform4fv(loc("uTp"), q.torchP);
            GL20.glUniform4fv(loc("uTd"), q.torchD);
            GL20.glUniform4fv(loc("uTc"), q.torchC);
         }
      }
   }

   private static final float[] SUN = {0.4F, 0.3F, 0.86F, 0F}, SKY = {0.3F, 0.34F, 0.4F, 1F};

   /** The sky for what is drawn outside the liquid's own passes (LiquidCarsGpu). */
   static void sky(float[] sun, float[] sky) {
      System.arraycopy(sun, 0, SUN, 0, 4);
      System.arraycopy(sky, 0, SKY, 0, 4);
   }

   static void skyUniforms() {
      u4("uSun", SUN[0], SUN[1], SUN[2], SUN[3]);
      u4("uSky", SKY[0], SKY[1], SKY[2], SKY[3]);
   }

   static void state() {
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL11.glDepthMask(false);
      GL11.glColorMask(true, true, true, false);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_ONE, GL33.GL_SRC1_COLOR); // what the liquid sends back + what it lets through, per colour
      GL30.glBindVertexArray(vao);
   }

   /** The program just used may ask the scene's depth itself (LiquidDrawGlsl.BEFORE): liquidDepth, auto = AMD on Windows. */
   static void ask(Params q) {
      int t = 0;
      if (AmdSafe.on(Config.LIQUID_DEPTH)) {
         int fbo = zombie.core.textures.TextureFBO.lastID;
         t = asked != 0 ? asked : (asked = AmdSafe.fresh(fbo, FogPass.sceneDepthTexture(fbo))); // (one copy a pass)
         if (t != 0) {
            GL13.glActiveTexture(GL13.GL_TEXTURE12);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, t);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
         }
      }
      u1("uAsk", t == 0 ? 0F : q.map[4]);
      int says = !AmdSafe.on(Config.LIQUID_DEPTH) ? 0 : t == 0 ? 1 : 2;
      if (says != askSays) {
         askSays = says; // (a player's log has to tell whether the check ran: it switched itself off without a word)
         Log.info("liquid: what stands before the rain is " + (says == 0 ? "left to the depth test (liquidDepth " + Config.LIQUID_DEPTH + ")"
            : says == 1 ? "left to the depth test: framebuffer " + zombie.core.textures.TextureFBO.lastID + " has no depth texture"
            : "looked up in the shaders (framebuffer " + zombie.core.textures.TextureFBO.lastID + ", depth " + t + ", scale " + q.map[4] + ")"));
      }
      if (Config.DEV_LIQUID_NO_DEPTH_TEST) {
         GL11.glDisable(GL11.GL_DEPTH_TEST);
      }
   }

   private static int asked, askSays = -1;

   static void done() {
      if (asked != 0) {
         asked = 0;
         GL13.glActiveTexture(GL13.GL_TEXTURE12);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }
      GL30.glBindVertexArray(0);
      GL20.glUseProgram(0);
      for (int i = 0; i < 16; i++) {
         bind(i, 0);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL11.glColorMask(true, true, true, true);
      GL11.glDepthMask(true);
      GL11.glEnable(GL11.GL_ALPHA_TEST);
      GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
   }

   /** Over the floors and walls, under what stands on them. */
   /** fit: what is on doors and windows (they are drawn later than the walls). */
   private static int own = -1;

   /**
    * The furniture's blood brings its own depth and leaves the test to the hardware; else its shader reads the scene's depth.
    * Not on NVIDIA, where the reading costs nothing; an AMD driver unpacks the whole depth buffer for it (0.6 ms on a laptop).
    */
   static boolean ownDepth() {
      if (own < 0) {
         String v = String.valueOf(GL11.glGetString(GL11.GL_VENDOR));
         own = v.contains("NVIDIA") ? 0 : 1;
      }
      return own == 1;
   }

   static void drawFilm(Params q, int sceneDepth, boolean fit) {
      drawFilm(q, sceneDepth, fit, false);
   }

   /** The floor's blood under the shadows painted on the tiles comes with the furniture's where that brings its own depth, else with the doors' (no pass more). */
   static void drawFilm(Params q, int sceneDepth, boolean fit, boolean furniture) {
      if (!ready || failed || !q.filmLive) {
         return;
      }
      state();
      use(fit ? draw("filmFit", LiquidDrawGlsl.FILM_V, LiquidDrawGlsl.FILM_F.replaceFirst("#version 430\n", "#version 430\n#define FIT\n")) : draw("film", LiquidDrawGlsl.FILM_V, LiquidDrawGlsl.FILM_F));
      view(q);
      filmUniforms(q);
      GL20.glUniform2i(loc("uMap"), q.mapX, q.mapY);
      u4("uLook", q.relief, q.devView, furniture ? 1F : sceneDepth == 0 ? 0F : ownDepth() ? 2F : 1F, furniture ? 2F : fit ? ownDepth() ? 1F : 3F : 0F);
      if (sceneDepth != 0) {
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, sceneDepth);
      }
      bindSkins(true);
      sway(true);
      bindFilm();
      bind(3, bW);
      bind(4, bL);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, bPC);
      GL40.glDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 16L);
      bindSkins(false);
      sway(false);
      if (sceneDepth != 0) {
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }
      GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
      done();
   }

   static int gState, gState2, gFlux, gFlux2, bI;
   private static float gAcc;
   static float groundFill = 0.12F; // (the lab: 0, nothing comes or goes)

   static int lights() {
      return bL;
   }

   static int words() {
      return bW;
   }

   private static final FloatBuffer PUSH = BufferUtils.createFloatBuffer(256);

   private static void simGround(Params q) {
      int n = LiquidGroundGlsl.N;
      if (gState == 0) {
         gState = tex2(GL30.GL_RGBA16F, n, n);
         gState2 = tex2(GL30.GL_RGBA16F, n, n);
         gFlux = tex2(GL30.GL_RGBA16F, n, n);
         gFlux2 = tex2(GL30.GL_RGBA16F, n, n);
         gBed = tex2(GL30.GL_RGBA32F, n, n);
         gInk = tex2(GL30.GL_R32UI, n, n);
         bWet = buffer(4096 * 4L);
         zero(bWet);
         gRings = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gRings);
         GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, LiquidGroundGlsl.RINGS_LEVELS, GL30.GL_RG16F, LiquidGroundGlsl.RINGS_N, LiquidGroundGlsl.RINGS_N);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         gGrain = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gGrain);
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
         GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 6, GL30.GL_RG8, 128, 128);
         java.nio.ByteBuffer g = LiquidGroundGlsl.grain();
         GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 128, 128, GL30.GL_RG, GL11.GL_UNSIGNED_BYTE, (ByteBuffer)BufferUtils.createByteBuffer(g.remaining()).put(g).flip());
         GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
         GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         bedOf = Long.MIN_VALUE;
         bI = buffer(1024L);
      }
      LiquidWatersGpu.take(q);
      gAcc = Math.min(gAcc + q.dt, 0.05F);
      int k = Math.min(3, (int)(gAcc * 60F));
      gAcc -= k / 60F;
      if (k == 0) {
         return;
      }
      PUSH.clear();
      PUSH.put(q.pushes, 0, 256).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bI);
      GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, PUSH);
      if (q.winZ != gLevel) { // another floor's water
         gLevel = q.winZ;
         clear(gState, GL11.GL_TEXTURE_2D, GL30.GL_RGBA16F, false);
         clear(gFlux, GL11.GL_TEXTURE_2D, GL30.GL_RGBA16F, false);
      }
      long at = (long)q.winX << 32 ^ (q.winY & 0xFFFFFFFFL);
      if (LiquidWatersGpu.map() | at != bedOf) {
         bedOf = at;
         use(compute("groundBed", LiquidGroundGlsl.BEDS));
         i4("uWin", q.winX, q.winY, q.winZ, 0);
         bind(3, bW);
         GL42.glBindImageTexture(0, gBed, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA32F);
         GL43.glDispatchCompute(n / 8, n / 8, 1);
         LiquidWatersGpu.dig(q);
      }
      if (q.ground) {
         rings(q);
      }
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      p("ground bed, rings");
      use(compute("ground", LiquidGroundGlsl.STEP));
      bind(6, bWet);
      gStamp++;
      int st = loc("uStamp");
      GL30.glUniform1ui(st, gStamp);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gBed);
      i4("uWin", q.winX, q.winY, q.winZ, q.nPushes);
      i4("uAnchor", q.anchorX, q.anchorY, 0, 0);
      u4("uGround", 1F / 60F, q.groundLevel, groundFill, q.ground ? q.rainNow : 0F);
      u1("uTime", (float)(q.time % 4096.0));
      i1("uInk", q.ground && q.filmLive ? 1 : 0);
      GL42.glBindImageTexture(2, gInk, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      wind(q);
      bind(3, bW);
      bind(5, bI);
      for (int i = 0; i < k; i++) {
         GL13.glActiveTexture(GL13.GL_TEXTURE1);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gFlux);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, gState);
         GL42.glBindImageTexture(0, gState2, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
         GL42.glBindImageTexture(1, gFlux2, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
         GL43.glDispatchCompute(n / 8, n / 8, 1);
         GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         int t = gState;
         gState = gState2;
         gState2 = t;
         t = gFlux;
         gFlux = gFlux2;
         gFlux2 = t;
      }
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      p("ground step");
      LiquidWatersGpu.surface(q, gState, gBed);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(2, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL20.glUseProgram(0);
   }

   private static int gInk, gGrain;
   static int gLevel, gBed, gRings, bWet, gStamp;
   private static long bedOf;

   /** This moment's raindrop rings, with their smaller copies. */
   private static void rings(Params q) {
      if (q.rainNow <= 0F && ringsStill) {
         return;
      }
      ringsStill = q.rainNow <= 0F;
      use(compute("groundRings", LiquidGroundGlsl.RINGS));
      u4("uGround", (float)(q.time % 1024.0), q.rainNow, 0F, 0F);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gRings);
      for (int l = 0; l < LiquidGroundGlsl.RINGS_LEVELS; l++) {
         i1("uLevel", l);
         GL42.glBindImageTexture(0, gRings, l, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RG16F);
         int g = Math.max(1, (LiquidGroundGlsl.RINGS_N >> l) / 8);
         GL43.glDispatchCompute(g, g, 1);
         GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
      }
   }

   private static boolean ringsStill;

   static void drawGround(Params q) {
      if (!ready || failed || !q.ground || gState == 0) {
         return;
      }
      state();
      bind(3, bW);
      bind(4, bL);
      bind(6, bWet);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gBed);
      GL13.glActiveTexture(GL13.GL_TEXTURE3);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gRings);
      GL13.glActiveTexture(GL13.GL_TEXTURE4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gGrain);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gFlux);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gState);
      boolean ssr = q.winZ == 0 && Config.SSR_PUDDLES && Ssr.active() && Ssr.ppr();
      if (ssr && !noMirror) {
         try {
            use(draw("groundMirror", LiquidGroundGlsl.DRAW_V, LiquidGroundGlsl.drawF(true)));
            zombie.core.ShaderHelper.glUseProgramObjectARB(prog); // tracked: Ssr sets its uniforms on the bound program
            Ssr.puddleUniforms(0);
         } catch (IllegalStateException e) {
            noMirror = true;
            Log.warn("liquid: the ground water's reflections do not link, it is drawn without");
         }
      }
      if (!ssr || noMirror) {
         use(draw("ground", LiquidGroundGlsl.DRAW_V, LiquidGroundGlsl.DRAW_F));
      }
      view(q);
      i4("uWin", q.winX, q.winY, q.winZ, 0);
      u4("uGround", (float)(q.time % 1024.0), q.rainNow, q.windGone, q.devView == 9 ? 1F : 0F);
      wind(q);
      GL30.glUniform1ui(loc("uStamp"), gStamp);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, 4096);
      p("ground draw");
      GL13.glActiveTexture(GL13.GL_TEXTURE4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE3);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      if (ssr && !noMirror) {
         zombie.core.ShaderHelper.glUseProgramObjectARB(0);
      }
      done();
   }

   private static boolean noMirror;

   /** The falling rain and its crowns. */
   static void drawRain(Params q) {
      if (!ready || failed || q.rainDrops <= 0 && !q.drips) {
         return;
      }
      state();
      bind(3, bW);
      bind(4, bL);
      if (q.rainDrops > 0) {
         use(draw("rain", LiquidRainGlsl.FALL_V, LiquidRainGlsl.FALL_F));
         rainUniforms(q);
         GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, q.rainDrops);
      }
      if (q.crown > 0 && q.rainDrops > 0) {
         use(draw("crown", LiquidRainGlsl.CROWN_V, LiquidRainGlsl.CROWN_F));
         rainUniforms(q);
         GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, q.rainDrops * q.crown);
      }
      LiquidCarsGpu.drips(q);
      done();
   }

   private static void rainUniforms(Params q) {
      view(q);
      u4("uRain", q.rainX, q.rainY, q.rainHalf, q.rainTop);
      u4("uField", q.rainField[0], q.rainField[1], q.rainField[2], q.rainField[3]);
      u4("uFar", q.far[0], q.far[1], q.far[2], q.far[3]);
      float f = 0.8F * Math.min(1F, 9F / Math.max(1F, (float)Math.hypot(q.windX, q.windY))); // (a storm's rain: 40 degrees)
      u4("uFall", q.windX * f, q.windY * f, 8.5F, (float)(q.time % 4096.0));
      wind(q);
      u4("uRainS", 0.0075F, 1F, q.rainZ, Math.max(2, q.crown));
      i1("uOpen", q.open ? 1 : 0);
      i1("uPlants", q.plants ? 1 : 0);
      u4("uOrg", q.orgX, q.orgY, 0F, 1F / 45F);
      ask(q);
   }

   private static int bTM, bTL, tileStamp; // the 16 x 16 tiles of the target a drop touches (their stamp), the list of them behind its two indirect commands
   private static final int[] TILE_ARGS = {0, 1, 1, 0, 4, 0, 0, 0};

   private static void targets(int w, int h) {
      if (tw >= w && th >= h) {
         return;
      }
      if (tDepth != 0) {
         GL11.glDeleteTextures(tDepth);
         GL11.glDeleteTextures(tDepth2);
         GL11.glDeleteTextures(tThick);
      }
      tw = Math.max(tw, w);
      th = Math.max(th, h);
      if (bTM != 0) {
         GL15.glDeleteBuffers(bTM);
         GL15.glDeleteBuffers(bTL);
      }
      int nt = ((tw + 15) / 16) * ((th + 15) / 16);
      bTM = buffer(nt * 4L);
      bTL = buffer(nt * 4L + 32L);
      tDepth = tex2(GL30.GL_R32F, tw, th);
      tDepth2 = tex2(GL30.GL_R32F, tw, th);
      tThick = tex2(GL30.GL_RG16F, tw, th);
      if (fbo == 0) {
         fbo = GL30.glGenFramebuffers();
      }
   }

   private static final int[] DRAW2 = {GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1}, DRAW3 = {GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1, GL30.GL_COLOR_ATTACHMENT2};
   private static final float[] ZERO4 = new float[4];

   /**
    * The particles. {@code worldFbo}: the framebuffer to come back to (its viewport is q.vp).
    */
   static void drawParticles(Params q, int worldFbo) {
      if (!ready || failed || !q.live) {
         return;
      }
      drawFrames++;
      marks = q;
      top = q.top <= 0 || !TOP ? parts : Math.min(parts, q.top);
      boolean fluid = q.solver != DROPS && q.surface != SPRITES;
      boolean march = fluid && q.surface == MARCH && q.solver == MPM;
      if (fluid && !march && q.rect[2] > 0) {
         surface(q, worldFbo);
      }
      state();
      bind(4, bL);
      if (march) {
         use(draw("march", LiquidDrawGlsl.MARCH_V, LiquidDrawGlsl.MARCH_F));
         view(q);
         grid(q);
         float dx = gridDx(q) / q.spacing;
         u4("uDraw", dx * dx * dx, 0F, 0F, q.devView);
         bind(5, bG);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      }
      bindParticles();
      use(draw("drops", LiquidDrawGlsl.DROP_V, LiquidDrawGlsl.DROP_F));
      view(q);
      u4("uDraw", 1F, fluid ? 0F : 1F, 0.9F, 0F);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, top);
      p("drops");
      done();
   }

   private static Params marks; // this frame's drops, until the upscaler took them

   /** Drops were drawn since the last call: the temporal upscaler marks them. */
   static boolean marks() {
      return marks != null && ready && !failed;
   }

   /** pzopt.Taau, its object-motion image bound with the world's viewport in it: z = 2 where drops are or were a frame ago. */
   static void mark() {
      Params q = marks;
      marks = null;
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL30.glBindVertexArray(vao);
      bindParticles();
      use(draw("mark", LiquidDrawGlsl.MARK_V, LiquidDrawGlsl.MARK_F));
      view(q);
      u4("uDraw", q.solver == DROPS ? 0F : q.spacing * 1.35F, q.shutter + Math.min(0.05F, q.dt * 2F), 0F, 0F);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, top);
      GL30.glBindVertexArray(0);
      GL20.glUseProgram(0);
      for (int i = 0; i < 3; i++) {
         bind(i, 0);
      }
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
   }

   /** Render thread, at world entry (shaderWarmup): what the settings will run, built before the first blood (20-260 ms in play). */
   static void warm() {
      if (failed || !Overrides.enabled() || HdrMac.MAC || !Config.LIQUID_BLOOD && Config.LIQUID_RAIN == 0 && !Config.LIQUID_GROUND && !Config.LIQUID_WATERS) {
         return;
      }
      try {
         if (!GL.getCapabilities().OpenGL43) {
            return;
         }
         long t0 = System.nanoTime();
         int had = PROG.size(), s = Config.LIQUID_SOLVER;
         boolean fluid = s != DROPS, rain = Config.LIQUID_RAIN > 0;
         if (Config.LIQUID_BLOOD || rain) {
            compute("emit", LiquidGlsl.EMIT);
            compute("shift", LiquidRainGlsl.SHIFT);
            compute("fly", LiquidGlsl.BALLISTIC);
            draw("drops", LiquidDrawGlsl.DROP_V, LiquidDrawGlsl.DROP_F);
         }
         if (rain) {
            draw("rain", LiquidRainGlsl.FALL_V, LiquidRainGlsl.FALL_F);
            draw("crown", LiquidRainGlsl.CROWN_V, LiquidRainGlsl.CROWN_F);
         }
         if (Config.LIQUID_GROUND || Config.LIQUID_WATERS) {
            compute("ground", LiquidGroundGlsl.STEP);
            compute("groundBed", LiquidGroundGlsl.BEDS);
         }
         if (Config.LIQUID_WATERS) {
            compute("watersBed", LiquidWatersGlsl.BED);
            compute("watersSurface", LiquidWatersGlsl.SURFACE);
         }
         if (Config.LIQUID_GROUND) {
            draw("ground", LiquidGroundGlsl.DRAW_V, LiquidGroundGlsl.DRAW_F);
         }
         if (Config.LIQUID_BLOOD) {
            compute("skin", LiquidGlsl.SKIN);
            compute("deposit", LiquidFilmGlsl.DEPOSIT);
            compute("list", LiquidFilmGlsl.LIST);
            LiquidCarsGpu.warm();
            if (Config.LIQUID_GLASS && Config.LIQUID_RAIN >= 3) {
               LiquidGlassGpu.warm();
            }
            LiquidPlantsGpu.warm();
            compute("film", LiquidFilmGlsl.STEP);
            compute("filmcopy", LiquidFilmGlsl.COPY);
            if (Config.LIQUID_TRACKS) {
               LiquidTracks.warm();
            }
            if (Config.LIQUID_PERSIST) {
               compute("take", LiquidFilmGlsl.TAKE);
               compute("give", LiquidFilmGlsl.GIVE);
               compute("drop", LiquidFilmGlsl.DROP);
            }
            draw("film", LiquidDrawGlsl.FILM_V, LiquidDrawGlsl.FILM_F);
            draw("filmFit", LiquidDrawGlsl.FILM_V, LiquidDrawGlsl.FILM_F.replaceFirst("#version 430\n", "#version 430\n#define FIT\n"));
            if (fluid) {
               compute("count", LiquidGlsl.HASH_COUNT);
               compute("sum", LiquidGlsl.HASH_SUM);
               compute("scatter", LiquidGlsl.HASH_SCATTER);
               if (s == SPH || s == PBF) {
                  compute("predict", LiquidGlsl.PREDICT);
                  compute("writeback", LiquidGlsl.WRITEBACK);
                  compute(s == SPH ? "sph" : "pbf", s == SPH ? LiquidGlsl.SPH : LiquidGlsl.PBF);
               } else {
                  compute("brick", LiquidGlsl.BRICK);
                  compute(s == MPM ? "mpm" : "flip", s == MPM ? LiquidGlsl.MPM : LiquidGlsl.FLIP);
               }
               if (Config.LIQUID_SURFACE != SPRITES) {
                  if (Config.LIQUID_SURFACE == ANISO) {
                     compute("aniso", LiquidGlsl.ANISO);
                  }
                  compute("blur", LiquidDrawGlsl.BLUR);
                  draw("splat", LiquidDrawGlsl.SPLAT_V, LiquidDrawGlsl.SPLAT_F);
                  draw("surface", LiquidDrawGlsl.SURF_V, LiquidDrawGlsl.SURF_F);
                  if (TILES) {
                     compute("tiles", LiquidDrawGlsl.TILE_LIST);
                     compute("blurTiles", LiquidDrawGlsl.BLUR.replaceFirst("#version 430\n", "#version 430\n#define TILES\n"));
                     draw("surfaceTiles", LiquidDrawGlsl.SURF_V.replaceFirst("#version 430\n", "#version 430\n#define TILES\n"), LiquidDrawGlsl.SURF_F);
                  }
               }
            }
         }
         if (Config.LIQUID_BLOOD) { // the buffers and the pictures too: the first blow made them in its frame
            Params q = new Params();
            if (init(q)) {
               skins(q);
               if (fluid && Config.LIQUID_SURFACE != SPRITES) {
                  float k = Math.max(0.25F, Config.LIQUID_SURFACE_SCALE);
                  targets((int)Math.ceil(zombie.core.Core.width / k), (int)Math.ceil(zombie.core.Core.height / k));
               }
               if (Liquid.idle()) { // (it wipes what is there)
                  rehearse(q);
               }
            }
         }
         Log.info(String.format(java.util.Locale.ROOT, "liquid: %d programs and the buffers made at world entry in %.0f ms", PROG.size() - had, (System.nanoTime() - t0) / 1e6));
      } catch (Throwable t) {
         failed = true;
         Log.warn("liquid: off: " + t);
      }
   }

   /** One small splash into an image of its own: a driver finishes a program when it first runs (30 ms at the first blow). */
   private static void rehearse(Params q) {
      GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
      int fboWas = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING), colour = tex2(GL11.GL_RGBA8, 64, 64), depth = GL11.glGenTextures(), f = GL30.glGenFramebuffers();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, depth);
      GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL14.GL_DEPTH_COMPONENT24, 64, 64);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, f);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, colour, 0);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, depth, 0);
      q.solver = Config.LIQUID_SOLVER;
      q.film = Config.LIQUID_FILM;
      q.surface = q.solver == DROPS ? SPRITES : Config.LIQUID_SURFACE;
      q.spacing = Math.max(0.004F, Config.LIQUID_SPACING_MM / 1000F);
      q.live = q.filmLive = true;
      q.dt = 1F / 60F;
      q.world = new int[WORLD];
      q.light = new int[CELLS];
      for (int i = 0; i < CELLS; i++) {
         q.world[i] = 128 | (i >> 12 == 0 ? 1 : 0);
         q.light[i] = 0x9FFFFFFF;
      }
      q.vp[2] = q.vp[3] = 64F;
      q.rect[2] = q.rect[3] = 64;
      q.map[0] = 1F / 32F;
      q.map[1] = -1F;
      q.map[2] = -1F / 16F;
      q.map[3] = 2F;
      q.map[4] = -200F;
      q.map[5] = 100F;
      new LiquidSource().event(q, 0.5F, 0.5F, 0.02F, 0.03F, 0F, 0F, -1F, 0.1F, 256, 0, q.spacing * 0.62F, 0F);
      for (int i = 0; i < 3; i++) {
         sim(q);
         q.nEvents = q.emitted = 0;
         q.world = q.light = null;
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, f);
         GL11.glViewport(0, 0, 64, 64);
         drawFilm(q, depth, false);
         drawFilm(q, 0, true);
         if (ownDepth()) {
            drawFilm(q, 0, true, true);
         }
         drawParticles(q, f);
      }
      marks = null;
      clear();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboWas);
      GL11.glPopAttrib();
      GL30.glDeleteFramebuffers(f);
      GL11.glDeleteTextures(colour);
      GL11.glDeleteTextures(depth);
   }

   private static void surface(Params q, int worldFbo) {
      boolean meta = q.surface == METABALLS;
      int rw = (int)Math.ceil(q.rect[2] / q.targetScale), rh = (int)Math.ceil(q.rect[3] / q.targetScale);
      // (the size of the window at once: growing with a splash made its image new in the middle of it, 7-13 ms)
      targets(Math.max(rw, (int)Math.ceil(q.vp[2] / q.targetScale)), Math.max(rh, (int)Math.ceil(q.vp[3] / q.targetScale)));
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tDepth, 0);
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, tThick, 0);
      boolean tiles = TILES && !meta;
      GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT2, GL11.GL_TEXTURE_2D, tiles ? tDepth2 : 0, 0);
      GL20.glDrawBuffers(tiles ? DRAW3 : DRAW2);
      GL11.glViewport(0, 0, tw, th);
      GL11.glEnable(GL11.GL_SCISSOR_TEST);
      GL11.glScissor(0, 0, rw, rh);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glColorMask(true, true, true, true);
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, ZERO4);
      GL30.glClearBufferfv(GL11.GL_COLOR, 1, ZERO4);
      if (tiles) { // (the smoothing reads over the edge of a tile)
         GL30.glClearBufferfv(GL11.GL_COLOR, 2, ZERO4);
         GL20.glDrawBuffers(DRAW2);
      }
      p("clear");
      GL11.glEnable(GL11.GL_BLEND);
      GL40.glBlendEquationi(0, meta ? GL14.GL_FUNC_ADD : GL14.GL_MAX);
      GL40.glBlendEquationi(1, GL14.GL_FUNC_ADD);
      GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
      GL30.glBindVertexArray(vao);
      bindParticles();
      use(draw("splat", LiquidDrawGlsl.SPLAT_V, LiquidDrawGlsl.SPLAT_F));
      view(q);
      float r = q.spacing * (meta ? 2.1F : 1.35F);
      u4("uDraw", r, meta ? 1F : 0F, q.targetScale, q.surface == ANISO ? 1F : 0F);
      bind(11, bAN);
      int cols = (rw + 15) / 16, rows = (rh + 15) / 16;
      i4("uTile", cols, rows, tiles ? ++tileStamp : 0, 0);
      bind(12, bTM);
      u4("uRect", q.rect[0], q.rect[1], tw * q.targetScale, th * q.targetScale);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, top);
      GL14.glBlendEquation(GL14.GL_FUNC_ADD);
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      p("splat");
      if (tiles) {
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bTL);
         GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, TILE_ARGS);
         use(compute("tiles", LiquidDrawGlsl.TILE_LIST));
         i4("uTile", cols, rows, tileStamp, 0);
         bind(12, bTM);
         bind(13, bTL);
         GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         GL43.glDispatchCompute((cols * rows + 63) / 64, 1, 1);
         GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
         GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, bTL);
         p("tiles");
      }
      if (!meta) {
         use(tiles ? compute("blurTiles", LiquidDrawGlsl.BLUR.replaceFirst("#version 430\n", "#version 430\n#define TILES\n")) : compute("blur", LiquidDrawGlsl.BLUR));
         if (tiles) {
            i4("uTile", cols, rows, 0, 0);
         }
         float px = r * 1.4142136F / Math.abs(q.map[0]) / q.targetScale;
         GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_FRAMEBUFFER_BARRIER_BIT);
         for (int k = 0; k < 4; k++) {
            float rad = Math.max(1F, Math.min(24F, px * (k < 2 ? 1.6F : 0.9F)));
            GL42.glBindImageTexture(0, (k & 1) == 0 ? tDepth : tDepth2, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
            GL42.glBindImageTexture(1, (k & 1) == 0 ? tDepth2 : tDepth, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32F);
            i4("uSize", rw, rh, (k & 1) == 0 ? 1 : 0, (k & 1) == 0 ? 0 : 1);
            GL20.glUniform2f(loc("uBlur"), rad, r * 1.6F);
            if (tiles) {
               GL43.glDispatchComputeIndirect(0L);
            } else {
               GL43.glDispatchCompute((rw + 7) / 8, (rh + 7) / 8, 1);
            }
            GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
         }
         GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
         GL42.glBindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
      }
      if (tiles) {
         GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
      }
      p("blur");
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, worldFbo);
      GL11.glViewport((int)q.vp[0], (int)q.vp[1], (int)q.vp[2], (int)q.vp[3]);
      state();
      bind(4, bL);
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tThick);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tDepth);
      use(tiles ? draw("surfaceTiles", LiquidDrawGlsl.SURF_V.replaceFirst("#version 430\n", "#version 430\n#define TILES\n"), LiquidDrawGlsl.SURF_F) : draw("surface", LiquidDrawGlsl.SURF_V, LiquidDrawGlsl.SURF_F));
      view(q);
      u4("uDraw", r, meta ? 1F : 0F, q.targetScale, q.devView);
      u4("uRect", q.rect[0], q.rect[1], tw * q.targetScale, th * q.targetScale);
      if (tiles) {
         i4("uTile", cols, rw, rh, 0);
         bind(13, bTL);
         GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, bTL);
         GL40.glDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 16L);
         GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
         bind(13, 0);
      } else {
         GL11.glDrawArrays(GL11.GL_TRIANGLE_STRIP, 0, 4);
      }
      bind(12, 0);
      p("surface");
   }

   /** A new world: nothing of the last one is left. */
   static void clear() {
      if (ready) {
         zero(bP);
         zero(bPT);
         zero(bPG);
         zero(bPC);
         LiquidSeep.clear();
         LiquidPlantsGpu.clear();
         clear(filmA, GL11.GL_TEXTURE_2D, GL30.GL_RGBA16F, false);
         stepped = true;
      }
   }

   /** What the pressure left over (the lab): the mean and the largest |divergence| of the full cells, 1/s; the full cells. */
   static double[] residual(Params q) {
      if (bU == 0) {
         return new double[3];
      }
      int n = GRID[0] * GRID[1] * GRID[2], nx = GRID[0], nxy = GRID[0] * GRID[1];
      FloatBuffer u = BufferUtils.createFloatBuffer(n * 4);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bU);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, u);
      double sum = 0, max = 0, inv = 1.0 / gridDx(q);
      int cells = 0;
      for (int i = nxy; i < n - nxy; i++) {
         float t = u.get(i * 4 + 3);
         if (t > 0.5F && t < 1.5F) {
            double d = Math.abs(u.get((i + 1) * 4) - u.get(i * 4) + u.get((i + nx) * 4 + 1) - u.get(i * 4 + 1) + u.get((i + nxy) * 4 + 2) - u.get(i * 4 + 2)) * inv;
            sum += d;
            max = Math.max(max, d);
            cells++;
         }
      }
      return new double[] {sum / Math.max(1, cells), max, cells};
   }

   /** Particles alive, pages used (the lab and the tests: it waits for the GPU). */
   static int[] census() {
      FloatBuffer f = BufferUtils.createFloatBuffer(parts * 4);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bP);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, f);
      int alive = 0, bad = 0;
      for (int i = 0; i < parts; i++) {
         if (f.get(i * 4 + 3) > 0F) {
            alive++;
         }
         if (!Float.isFinite(f.get(i * 4))) {
            bad++;
         }
      }
      IntBuffer c = BufferUtils.createIntBuffer(16);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bPC);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, c);
      if (Boolean.getBoolean("liquid.debug")) {
         IntBuffer g = BufferUtils.createIntBuffer(24);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bPG);
         GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, g);
         StringBuilder b = new StringBuilder("PC");
         for (int i = 0; i < 9; i++) {
            b.append(' ').append(c.get(i));
         }
         b.append(" PG");
         for (int i = 0; i < 24; i++) {
            b.append(' ').append(Integer.toHexString(g.get(i)));
         }
         System.out.println(b);
      }
      return new int[] {alive, bad, c.get(0), c.get(3)};
   }

   /** Every particle's place + life left, velocity + kind, radius + contact (the lab's measurements): a stall. Returns how many of the ring were ever used. */
   static int particles(FloatBuffer p, FloatBuffer v, FloatBuffer x) {
      int[] b = {bP, bV, bX};
      FloatBuffer[] f = {p, v, x};
      for (int i = 0; i < 3; i++) {
         f[i].clear().limit(top * 4);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, b[i]);
         GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, f[i]);
      }
      return top;
   }

   /** Blood and stain on all pages, in millilitres (mm x square metres): what the tests check for losses. */
   /** What lies on each kind of face (ml): a stall, for the rig's log only. */
   static String faces() {
      if (filmA == 0) {
         return "no film";
      }
      int w = pagesRow * LiquidFilmGlsl.T, h = pages / pagesRow * LiquidFilmGlsl.T;
      FloatBuffer f = BufferUtils.createFloatBuffer(w * h * 4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      IntBuffer pg = BufferUtils.createIntBuffer(pages * LiquidFilmGlsl.PAGE);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bPG);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, pg);
      double[] ml = new double[16];
      for (int i = 0; i < w * h; i++) {
         int face = pg.get((i % w / LiquidFilmGlsl.T + i / w / LiquidFilmGlsl.T * pagesRow) * LiquidFilmGlsl.PAGE + 1) & 15;
         ml[face] += (f.get(i * 4) + f.get(i * 4 + 2)) * (face == 1 || face == 2 ? 2.4494898 : face >= 3 ? 3.3 : 1.0);
      }
      double k = 1000.0 / (LiquidFilmGlsl.T * LiquidFilmGlsl.T);
      return String.format(java.util.Locale.ROOT, "floor %.0f, north walls %.0f, west walls %.0f, furniture %.0f, doors and windows %.0f shut, %.0f open ml", ml[0] * k, ml[1] * k, ml[2] * k, (ml[3] + ml[4]) * k, (ml[5] + ml[6]) * k, (ml[7] + ml[8]) * k);
   }

   /** The ground water (the lab): litres in it, blood in it (ml), the deepest place (mm), the fastest (squares a second), litres and blood (ml) on streets. */
   static double[] groundVolumes() {
      if (gState == 0) {
         return new double[6];
      }
      int n = LiquidGroundGlsl.N;
      FloatBuffer s = BufferUtils.createFloatBuffer(n * n * 4), f = BufferUtils.createFloatBuffer(n * n * 4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gState);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, s);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gFlux);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      double a = 0, b = 0, m = 0, v = 0, ra = 0, rb = 0;
      for (int i = 0; i < n * n; i++) {
         double h = s.get(i * 4);
         a += h;
         b += s.get(i * 4 + 1);
         m = Math.max(m, h);
         if (s.get(i * 4 + 2) >= 1024F) {
            ra += h;
            rb += s.get(i * 4 + 1);
         }
         if (h > 2) {
            v = Math.max(v, Math.hypot(f.get(i * 4 + 1) - f.get(i * 4), f.get(i * 4 + 3) - f.get(i * 4 + 2)) / h * 7.5);
         }
      }
      double k = 1.0 / (LiquidGroundGlsl.R * LiquidGroundGlsl.R);
      return new double[] {a * k, b * k * 1000, m, v, ra * k, rb * k * 1000};
   }

   /** A row of the ground water (the lab): depth, blood (mm), speed along x and y (squares a second) of n texels from a square's west edge on. */
   static String groundRow(int x, float y, int n) {
      int w = LiquidGroundGlsl.N;
      FloatBuffer s = BufferUtils.createFloatBuffer(w * w * 4), f = BufferUtils.createFloatBuffer(w * w * 4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gState);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, s);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, gFlux);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      StringBuilder b = new StringBuilder();
      for (int k = 0; k < n; k++) {
         int i = (((int)Math.floor(y * 8F) & 511) * w + (x * 8 + k & 511)) * 4;
         float h = s.get(i), m = 7.5F / Math.max(h, 0.05F);
         b.append(String.format(java.util.Locale.ROOT, " %.1f/%.2f(%.2f,%.2f)", h, s.get(i + 1), (f.get(i + 1) - f.get(i)) * m, (f.get(i + 3) - f.get(i + 2)) * m));
      }
      return b.toString();
   }

   static double[] volumes() {
      int w = pagesRow * LiquidFilmGlsl.T, h = pages / pagesRow * LiquidFilmGlsl.T;
      FloatBuffer f = BufferUtils.createFloatBuffer(w * h * 4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, filmA);
      GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, f);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      IntBuffer pg = BufferUtils.createIntBuffer(pages * LiquidFilmGlsl.PAGE);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bPG);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, pg);
      double a = 0, b = 0, s = 0, m = 0;
      for (int i = 0; i < w * h; i++) {
         int face = pg.get((i % w / LiquidFilmGlsl.T + i / w / LiquidFilmGlsl.T * pagesRow) * LiquidFilmGlsl.PAGE + 1) & 15;
         double q = face == 1 || face == 2 ? 2.4494898 : face >= 3 ? 3.3 : 1.0; // a wall's texel is a level high, not a square
         a += q * f.get(i * 4);
         b += q * f.get(i * 4 + 1);
         s += q * f.get(i * 4 + 2);
         m = Math.max(m, f.get(i * 4));
      }
      double k = 1000.0 / (LiquidFilmGlsl.T * LiquidFilmGlsl.T);
      return new double[] {a * k, b * k, s * k, m};
   }
}
