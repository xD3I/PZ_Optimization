package pzopt;

import java.util.HashMap;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import zombie.core.skinnedmodel.model.ModelInstance;
import zombie.core.skinnedmodel.model.ModelInstanceRenderData;
import zombie.core.skinnedmodel.model.ModelSlotRenderData;
import zombie.core.skinnedmodel.model.VehicleModelInstance;
import zombie.core.skinnedmodel.shader.Shader;
import zombie.core.textures.TextureDraw;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehicleModelCamera;

/** Render thread's side of pzopt.LiquidCars: the bodies' shapes, the film on them, and how a wet or bloody car is drawn. */
public final class LiquidCarsGpu {
   private LiquidCarsGpu() {
   }

   private static final int SLOTS = LiquidCarsGlsl.SLOTS, VEC = LiquidCarsGlsl.VEC, W = LiquidCarsGlsl.W, H = LiquidCarsGlsl.H;
   static volatile boolean failed;
   static volatile long frameNo; // counted as the cars' data arrives
   private static int shape, filmA, filmB, carB, carW, blocks, fbo, depth;
   private static final int[] CLEARED = new int[SLOTS];
   private static final float[][] LIT = new float[SLOTS][3], WASH = new float[SLOTS][4];
   private static LiquidCars.Frame cur;
   private static final LiquidCars.Shot[] LIST = new LiquidCars.Shot[SLOTS]; // the cars the liquid of this frame can reach
   private static final float[] DATA = new float[SLOTS * VEC * 4], ONE = new float[SLOTS * VEC * 4];
   private static int n;
   private static boolean step;
   private static final Matrix4f M = new Matrix4f(), C = new Matrix4f();
   private static final java.nio.FloatBuffer M16 = BufferUtils.createFloatBuffer(16);
   private static long bakes, draws, steps, drawNs;

   // -------------------------------------------------------------------------------------------------------- the frame

   static final class Begin extends TextureDraw.GenericDrawer {
      private final LiquidCars.Frame f;

      Begin(LiquidCars.Frame f) {
         this.f = f;
      }

      @Override
      public void render() {
         cur = this.f;
         frameNo++;
         for (int i = 0; i < this.f.n && filmA != 0; i++) {
            LiquidCars.Shot s = this.f.shots[i];
            if (s.slot >= 0) {
               for (int k = 0; k < 4; k++) {
                  WASH[s.slot][k] *= s.m[32 + k];
               }
            }
         }
      }
   }

   private static final java.util.IdentityHashMap<LiquidCars.Frame, Begin> BEGIN = new java.util.IdentityHashMap<>();

   static TextureDraw.GenericDrawer begin(LiquidCars.Frame f) {
      return BEGIN.computeIfAbsent(f, Begin::new);
   }

   private static int layers(int format) {
      int t = GL11.glGenTextures();
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, t);
      GL42.glTexStorage3D(GL30.GL_TEXTURE_2D_ARRAY, 1, format, W, H, SLOTS);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL30.GL_TEXTURE_2D_ARRAY, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      return t;
   }

   private static void make() {
      if (filmA != 0) {
         return;
      }
      shape = layers(GL30.GL_RGBA16F);
      filmA = layers(GL30.GL_RGBA16F);
      filmB = layers(GL30.GL_RGBA16F);
      carB = layers(GL30.GL_R32UI);
      carW = layers(GL30.GL_R32UI);
      blocks = LiquidGpu.buffer((16L + 3L * SLOTS * LiquidCarsGlsl.BW * LiquidCarsGlsl.BH) * 4L);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      fbo = GL30.glGenFramebuffers();
      depth = GL30.glGenRenderbuffers();
      GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, depth);
      GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL14_DEPTH24, W, H);
      GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, 0);
      for (float[] w : WASH) {
         java.util.Arrays.fill(w, 1F);
      }
      java.util.Arrays.fill(CLEARED, -1);
      Log.info("liquid: films for " + SLOTS + " cars (" + W + "x" + H + " each)");
   }

   private static final int GL14_DEPTH24 = org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24;

   private static void put(LiquidCars.Shot s, LiquidGpu.Params q, float[] to, int at) {
      System.arraycopy(s.m, 0, to, at * VEC * 4, VEC * 4);
      to[at * VEC * 4] = (float)(s.wx - q.anchorX);
      to[at * VEC * 4 + 1] = (float)(s.wy - q.anchorY);
      if (s.slot >= 0) {
         System.arraycopy(WASH[s.slot], 0, to, at * VEC * 4 + 32, 4);
      }
   }

   private static boolean shaped(LiquidCars.Shot s) {
      return s.slot >= 0 && filmA != 0 && s.car.shaped == s.gen && s.car.gen == s.gen;
   }

   /** The liquid's frame begins: which cars it can reach. */
   static void list(LiquidGpu.Params q) {
      n = 0;
      step = false;
      LiquidCars.Frame f = cur;
      if (f == null || failed || !Config.LIQUID_CARS || filmA == 0) {
         return;
      }
      for (int i = 0; i < f.n && n < SLOTS; i++) {
         LiquidCars.Shot s = f.shots[i];
         if (s.steps && shaped(s)) {
            LIST[n] = s;
            put(s, q, DATA, n++);
         }
      }
      step = n > 0;
   }

   static boolean busy() {
      return step;
   }

   /** Into the program in use, if it knows the cars. */
   static void uniforms() {
      int l = LiquidGpu.loc("uShN");
      if (l >= 0) {
         GL20.glUniform1i(l, n);
      }
      if (n > 0 && (l = LiquidGpu.loc("uSh")) >= 0) { // (a program may use the cars without their number)
         GL20.glUniform4fv(l, DATA);
      }
   }

   static void bindShape(boolean on) {
      if (shape == 0) {
         return;
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE8);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, on ? shape : 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   /** LiquidFilmGlsl.DEPOSIT's images and blocks. */
   static void bindLand() {
      if (n > 0) {
         GL42.glBindImageTexture(2, carB, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         GL42.glBindImageTexture(3, carW, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
         LiquidGpu.bind(10, blocks);
      }
   }

   /** The film on the cars: within LiquidGpu.film, before the floor's own (what drips off a car lands there). */
   static void step(LiquidGpu.Params q, float dt, float washed, int depB, int depW) {
      if (n == 0) {
         return;
      }
      steps++;
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.bind(10, blocks);
      LiquidGpu.use(LiquidGpu.compute("carList", LiquidCarsGlsl.LIST));
      LiquidGpu.filmUniforms(q);
      uniforms();
      boolean panes = LiquidGlassCars.collect(LIST, n);
      LiquidGpu.i1("uPane", panes ? 1 : 0);
      LiquidGpu.i1("uPass", 0);
      GL43.glDispatchCompute(1, 1, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.i1("uPass", 1);
      GL43.glDispatchCompute((LiquidCarsGlsl.BW * LiquidCarsGlsl.BH + 63) / 64, n, 1);
      GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT | GL42.GL_COMMAND_BARRIER_BIT);
      LiquidGpu.use(LiquidGpu.compute("carFilm", LiquidCarsGlsl.STEP));
      LiquidGpu.common(q, dt);
      LiquidGpu.filmUniforms(q);
      LiquidGpu.u4("uFilm", 0.045F / Math.max(0.2F, q.viscosity * 10F), 0.30F, 1.1F, q.dryS);
      LiquidGpu.u4("uFilm2", q.rain, q.setS, washed, 0F);
      LiquidGpu.i1("uPane", panes ? 1 : 0);
      if (panes) {
         LiquidGlassCars.wash();
         LiquidGlassGpu.textures(true);
         GL42.glBindImageTexture(5, LiquidGlassGpu.stain, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_R16F);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, filmA);
      GL42.glBindImageTexture(0, filmB, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, depB, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL42.glBindImageTexture(2, carB, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL42.glBindImageTexture(3, carW, 0, true, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL42.glBindImageTexture(4, depW, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_R32UI);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, blocks);
      GL43.glDispatchComputeIndirect(0L);
      GL42.glMemoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      LiquidGpu.use(LiquidGpu.compute("carCopy", LiquidCarsGlsl.COPY));
      uniforms();
      GL42.glBindImageTexture(0, filmB, 0, true, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(1, filmA, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      GL43.glDispatchComputeIndirect(0L);
      GL15.glBindBuffer(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      if (panes) {
         LiquidGlassGpu.textures(false);
         GL42.glBindImageTexture(5, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      }
      for (int i = 0; i < 5; i++) {
         GL42.glBindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      }
      for (int i = 0; i < n; i++) {
         java.util.Arrays.fill(WASH[LIST[i].slot], 1F);
      }
      LiquidGpu.p("car films");
   }

   private static void clear(int slot) {
      LiquidGpu.use(LiquidGpu.compute("carClear", LiquidCarsGlsl.CLEAR));
      LiquidGpu.i1("uLayer", slot);
      LiquidGpu.bind(10, blocks);
      GL42.glBindImageTexture(0, filmA, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA16F);
      GL42.glBindImageTexture(2, carB, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32UI);
      GL42.glBindImageTexture(3, carW, 0, true, 0, GL15.GL_WRITE_ONLY, GL30.GL_R32UI);
      GL43.glDispatchCompute(W / 8, H / 8, 1);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
      for (int i = 0; i < 4; i++) {
         GL42.glBindImageTexture(i, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_RGBA16F);
      }
      LiquidGpu.bind(10, 0);
      java.util.Arrays.fill(WASH[slot], 1F);
      CLEARED[slot] = 1;
   }

   static void warm() {
      if (!Config.LIQUID_CARS) {
         return;
      }
      LiquidGpu.compute("carList", LiquidCarsGlsl.LIST);
      LiquidGpu.compute("carFilm", LiquidCarsGlsl.STEP);
      LiquidGpu.compute("carCopy", LiquidCarsGlsl.COPY);
      LiquidGpu.compute("carClear", LiquidCarsGlsl.CLEAR);
      LiquidGpu.draw("carDrips", LiquidCarsGlsl.DRIP_V, LiquidRainGlsl.CROWN_F);
   }

   // ----------------------------------------------------------------------------------------------- the body's drawing

   /** ShaderUnit hook, the outermost: build.sh's pzopt_carwet_ copies of the vehicle shaders become the program over the body. */
   public static String patchShader(String fileName, String code) {
      if (fileName == null || code == null || !fileName.contains("pzopt_carwet_") || !Overrides.enabled() || HdrMac.MAC) {
         return code;
      }
      if (fileName.endsWith(".frag")) {
         return LiquidCarsGlsl.BODY_F;
      }
      if (!fileName.endsWith(".vert")) {
         return code;
      }
      return patchVert(fileName, CarGlass.patchVert(fileName, code));
   }

   /** The chassis-frame position and normal are there (CarGlass.patchVert): and drawn square on where pzShapeOn. */
   static String patchVert(String fileName, String c) {
      int main = c.indexOf("void main()"), end = c.lastIndexOf('}');
      return main < 0 || end < main ? c : c.substring(0, main) + "uniform mat4 pzShapeM;\nuniform int pzShapeOn;\n" + c.substring(main, end) + "\tif (pzShapeOn != 0) gl_Position = pzShapeM * vec4(pzGP, 1.0);\n" + c.substring(end);
   }

   private static final HashMap<String, Shader> WET = new HashMap<>();
   private static LiquidCars.Shot shot;

   /** Model.DrawVehicle, after the game's draw of a car's body: the program to draw over it, or null: it is dry and clean. */
   public static Shader programFor(Shader effect, ModelSlotRenderData slot, ModelInstanceRenderData inst, VehicleModelInstance vmi) {
      LiquidCars.Frame f = cur;
      if (f == null || failed || !Config.LIQUID_CARS || effect == null || vmi == null || inst.modelInstance != vmi || !(slot.object instanceof BaseVehicle v)
            || zombie.core.skinnedmodel.ModelCamera.instance != VehicleModelCamera.instance) {
         return null;
      }
      LiquidCars.Shot s = shot = f.by.get(v);
      if (s == null || !(s.soak > 0.02F || Config.DEV_LIQUID_VIEW == 9 || s.bloody && shaped(s) || s.slot >= 0 && s.car.gen == s.gen && s.car.shaped != s.gen)) {
         return null;
      }
      String key = effect.getName() + (effect.isStatic() ? "#s" : "#k");
      Shader g = WET.get(key);
      if (g == null && !WET.containsKey(key)) {
         try {
            g = zombie.core.skinnedmodel.shader.ShaderManager.instance.getOrCreateShader("pzopt_carwet_" + effect.getName(), effect.isStatic(), false);
            if (g == null || g.getID() == 0 || GL20.glGetUniformLocation(g.getID(), "uMode") < 0) {
               Log.warn("liquid: no program for a wet car: " + key + (g == null || g.getID() == 0 ? "" : ": " + GL20.glGetProgramInfoLog(g.getID(), 2048)));
               g = null;
            } else { // (ShaderProgram.onCompileSuccess numbers a program's plain 2D samplers anew, all but the first)
               for (int i = 0; i < 2; i++) {
                  int l = GL20.glGetUniformLocation(g.getID(), i == 0 ? "carWindows" : "glMap");
                  if (l >= 0) {
                     org.lwjgl.opengl.GL41.glProgramUniform1i(g.getID(), l, i == 0 ? 12 : 9);
                  }
               }
            }
         } catch (Throwable t) {
            Log.warn("liquid: the program for a wet car, " + key + ": " + t);
            g = null;
         }
         WET.put(key, g);
      }
      return g;
   }

   private static final int[] VPI = new int[4];
   private static int fboWas;

   /** Is this body to be seen from its five sides first (LiquidCarsGlsl: the charts)? Then draw it once a side, chart(k) before each, and call baked(). */
   public static boolean bakes(Shader wet, VehicleModelInstance vmi) {
      return bakes(wet.getID(), vmi);
   }

   static boolean bakes(int wet, VehicleModelInstance vmi) {
      LiquidCars.Shot s = shot;
      Object mesh = labMesh != null ? labMesh : vmi.model == null || vmi.model.mesh == null || !vmi.model.mesh.isReady() ? null : vmi.model.mesh;
      if (mesh == null || s.slot < 0 || s.car.gen != s.gen || s.car.shaped == s.gen && s.car.mesh == mesh) {
         return false; // (a mesh still loading draws nothing, without a word: its shape would stay empty)
      }
      s.car.mesh = mesh;
      try {
         make();
         clear(s.slot);
         LiquidGpu.use(wet);
         matrix(s, vmi);
         fboWas = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING); // (once a car)
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, VPI);
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
         GL30.glFramebufferTextureLayer(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, shape, 0, s.slot);
         GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, depth);
         GL11.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_ENABLE_BIT | GL11.GL_POLYGON_BIT | GL11.GL_SCISSOR_BIT);
         GL11.glDisable(GL11.GL_BLEND);
         GL11.glDisable(GL11.GL_CULL_FACE);
         GL11.glDisable(GL11.GL_ALPHA_TEST);
         GL11.glDisable(GL11.GL_SCISSOR_TEST);
         GL11.glDisable(GL11.GL_STENCIL_TEST);
         GL11.glColorMask(true, true, true, true);
         GL11.glEnable(GL11.GL_DEPTH_TEST);
         GL11.glDepthMask(true);
         GL11.glDepthFunc(GL11.GL_LEQUAL);
         GL11.glViewport(0, 0, W, H);
         GL11.glClearColor(0F, 0F, 0F, 0F);
         GL11.glClearDepth(1.0);
         GL11.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
         LiquidGpu.i1("uMode", 1);
         LiquidGpu.i1("pzShapeOn", 1);
         meshMatrix();
         one(s);
         return true;
      } catch (Throwable t) {
         failed = true;
         Log.warn("liquid: cars off: " + t);
         return false;
      }
   }

   static Matrix4f labMesh; // tools/LiquidLabCar

   private static void matrix(LiquidCars.Shot s, VehicleModelInstance vmi) {
      if (labMesh != null) {
         M.set(labMesh);
      } else {
         CarGlass.meshToG(s.car.v.getScript(), vmi, M);
      }
   }

   /** This car's glass has liquidGlass' water on it. */
   static boolean glassed(BaseVehicle v) {
      LiquidCars.Frame f = cur;
      return f != null && LiquidGlass.cars() && LiquidGlassCars.has(f.by.get(v));
   }

   static void lab(LiquidCars.Shot s) {
      shot = s;
   }

   private static void meshMatrix() {
      M16.clear();
      M.get(M16);
      GL20.glUniformMatrix4fv(LiquidGpu.loc("pzGlassM"), false, M16);
   }

   private static void one(LiquidCars.Shot s) {
      System.arraycopy(s.m, 0, ONE, 0, VEC * 4);
      ONE[0] = ONE[1] = 0F;
      GL20.glUniform1i(LiquidGpu.loc("uShN"), 1);
      GL20.glUniform4fv(LiquidGpu.loc("uSh"), ONE);
   }

   /** Chart k's rectangle in the layer, texels: LiquidCarsGlsl.chartRect. */
   static int[] rect(float[] m, int k) {
      float S = m[18];
      int l = (int)((m[17] - m[15]) * S), w = (int)(2F * m[7] * S), h = (int)((m[16] - m[11]) * S);
      return k == 0 ? new int[] {0, 0, l, w} : k == 1 ? new int[] {0, w, l, h} : k == 2 ? new int[] {0, w + h, l, h} : k == 3 ? new int[] {l, 0, w, h} : new int[] {l, h, w, h};
   }

   /** The chassis frame to the clip space of chart k's rectangle: what LiquidCarsGlsl.chartAt computes; what stands out furthest is nearest. */
   static Matrix4f chartMatrix(float[] m, int k, int[] r, Matrix4f to) {
      float S = m[18], hx = m[7], z0 = m[15], top = m[16], a = 2F * S / r[2], b = 2F * S / r[3], d = 1F / 12F;
      to.zero(); // (joml: a column first)
      if (k < 3) {
         to.m20(a).m30(-z0 * a - 1F);
      } else {
         to.m00(a).m30(hx * a - 1F);
      }
      if (k == 0) {
         to.m01(b).m31(hx * b - 1F).m12(-d);
      } else {
         to.m11(-b).m31(top * b - 1F);
         if (k < 3) {
            to.m02(k == 1 ? -d : d);
         } else {
            to.m22(k == 3 ? -d : d);
         }
      }
      return to.m33(1F);
   }

   private static int[] dq;

   /** Dev (devLiquidView=9): what one draw of the bake really does, when the picture is empty. */
   private static void ask(int k) {
      if (Config.DEV_LIQUID_VIEW != 9) {
         return;
      }
      if (dq == null) {
         dq = new int[4];
         GL15.glGenQueries(dq);
      }
      if (k > 0 && k <= 2) {
         GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
         GL15.glEndQuery(GL30.GL_PRIMITIVES_GENERATED);
         Log.info("liquid: bake chart " + (k - 1) + ": samples " + GL15.glGetQueryObjecti(dq[k * 2 - 2], GL15.GL_QUERY_RESULT) + " triangles " + GL15.glGetQueryObjecti(dq[k * 2 - 1], GL15.GL_QUERY_RESULT) + " error " + GL11.glGetError());
      }
      if (k == 0) {
         int p = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
         StringBuilder o = new StringBuilder("liquid: bake state: program " + p);
         for (String n : new String[] {"uMode", "uChart", "pzShapeOn", "pzShapeM", "pzGlassM", "transform", "uSh"}) {
            int l = GL20.glGetUniformLocation(p, n);
            float[] f = new float[16];
            if (l >= 0) {
               GL20.glGetUniformfv(p, l, f);
            }
            o.append(' ').append(n).append('@').append(l).append('/').append(LiquidGpu.loc(n)).append('=').append(java.util.Arrays.toString(f));
         }
         int[] e = {GL11.GL_DEPTH_TEST, GL11.GL_BLEND, GL11.GL_SCISSOR_TEST, GL11.GL_CULL_FACE, GL11.GL_STENCIL_TEST, GL11.GL_ALPHA_TEST, GL30.GL_RASTERIZER_DISCARD, GL13.GL_SAMPLE_COVERAGE, GL13.GL_SAMPLE_ALPHA_TO_COVERAGE, 0x8E51, GL11.GL_COLOR_LOGIC_OP, GL31.GL_PRIMITIVE_RESTART, 0x8F9D, 0x3000, 0x3001, 0x864F, 0x8C36, 0x8890};
         for (int c : e) {
            o.append(' ').append(Integer.toHexString(c)).append(GL11.glIsEnabled(c) ? "+" : "-");
         }
         float[] r = new float[2], cl = new float[4];
         int[] vp = new int[4], pm = new int[2];
         GL11.glGetFloatv(GL11.GL_DEPTH_RANGE, r);
         GL11.glGetIntegerv(GL11.GL_VIEWPORT, vp);
         GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, pm);
         o.append(" range ").append(java.util.Arrays.toString(r)).append(" viewport ").append(java.util.Arrays.toString(vp)).append(" polygon ").append(Integer.toHexString(pm[0])).append(" clip ").append(Integer.toHexString(GL11.glGetInteger(0x935C))).append(',').append(Integer.toHexString(GL11.glGetInteger(0x935D)))
            .append(" draw ").append(Integer.toHexString(GL11.glGetInteger(GL20.GL_DRAW_BUFFER0))).append(" read ").append(Integer.toHexString(GL11.glGetInteger(GL11.GL_READ_BUFFER))).append(" fbo ").append(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING)).append('/').append(fbo)
            .append(" pack ").append(GL11.glGetInteger(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER_BINDING)).append(" pipeline ").append(GL11.glGetInteger(org.lwjgl.opengl.GL41.GL_PROGRAM_PIPELINE_BINDING)).append(" depthfunc ").append(Integer.toHexString(GL11.glGetInteger(GL11.GL_DEPTH_FUNC))).append(" error ").append(GL11.glGetError());
         Log.info(o.toString());
      }
      if (k < 2) {
         GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, dq[k * 2]);
         GL15.glBeginQuery(GL30.GL_PRIMITIVES_GENERATED, dq[k * 2 + 1]);
      }
   }

   public static void chart(int k) {
      if (k > 0) {
         ask(k);
      }
      int[] r = rect(shot.m, k);
      GL11.glViewport(r[0], r[1], r[2], r[3]);
      chartMatrix(shot.m, k, r, C);
      M16.clear();
      C.get(M16);
      GL20.glUniformMatrix4fv(LiquidGpu.loc("pzShapeM"), false, M16);
      LiquidGpu.i1("uChart", k);
      if (k == 0) {
         ask(0);
      }
   }

   public static void baked() {
      if (Config.DEV_LIQUID_VIEW == 9) {
         int st = GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER), er = GL11.glGetError();
         java.nio.FloatBuffer b = BufferUtils.createFloatBuffer(W * H * 4);
         GL11.glReadPixels(0, 0, W, H, GL11.GL_RGBA, GL11.GL_FLOAT, b);
         StringBuilder o = new StringBuilder();
         for (int k = 0; k < 5; k++) {
            int[] r = rect(shot.m, k);
            int full = 0;
            float lo = 1e9F, hi = -1e9F;
            for (int y = r[1]; y < r[1] + r[3]; y++) {
               for (int x = r[0]; x < r[0] + r[2]; x++) {
                  int i = (y * W + x) * 4;
                  if (b.get(i + 3) > 0.5F) {
                     full++;
                     lo = Math.min(lo, b.get(i));
                     hi = Math.max(hi, b.get(i));
                  }
               }
            }
            o.append(String.format(java.util.Locale.ROOT, " | %d: %s %.0f %% %.2f..%.2f", k, java.util.Arrays.toString(r), 100.0 * full / Math.max(1, r[2] * r[3]), lo, hi));
         }
         Log.info("liquid: baked " + (shot.car.v == null ? "lab" : shot.car.v.getScriptName()) + " layer " + shot.slot + " status " + Integer.toHexString(st) + " error " + er + o + " m " + java.util.Arrays.toString(shot.m) + " mesh " + M);
      }
      GL11.glPopAttrib();
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fboWas);
      GL11.glViewport(VPI[0], VPI[1], VPI[2], VPI[3]);
      LiquidGpu.i1("pzShapeOn", 0);
      shot.car.shaped = shot.gen;
      bakes++;
   }

   /** The program's data for this car, and the blending; false: nothing to be seen on it. */
   public static boolean look(Shader wet, ModelSlotRenderData slot, VehicleModelInstance vmi, float r, float g, float b) {
      boolean glass = LiquidGlass.cars(), own = Config.CAR_GLASS && CarGlass.active();
      CarGlass.GlassMap gm = own || glass ? CarGlass.glassMap(vmi) : null;
      windowsOnly = gm != null && !own;
      if (glass && gm != null && shot.car.glass == null && vmi.model != null) {
         matrix(shot, vmi);
         shot.car.glass = LiquidGlassCars.of(vmi, vmi.model.mesh, shot.car.v.getScriptName(), M);
      }
      return look(wet.getID(), vmi, slot.effectLights, gm == null ? 0 : gm.tex, slot.alpha, r, g, b);
   }

   private static boolean windowsOnly; // the window map is there for liquidGlass alone: without its water the body's drops go over the windows as before

   static boolean look(int wet, VehicleModelInstance vmi, ModelInstance.EffectLight[] lights, int windows, float alpha, float r, float g, float b) {
      LiquidCars.Shot s = shot;
      LiquidCars.Frame f = cur;
      boolean film = s.bloody && shaped(s);
      if (failed || !film && s.soak <= 0.02F && Config.DEV_LIQUID_VIEW != 9) {
         return false;
      }
      long t0 = System.nanoTime();
      LiquidGpu.use(wet);
      matrix(s, vmi);
      LiquidGpu.i1("pzShapeOn", 0);
      meshMatrix();
      one(s);
      LiquidGpu.i1("uMode", Config.DEV_LIQUID_VIEW == 9 && shaped(s) ? 3 : film ? 2 : 0);
      LiquidGpu.u4("uWet", s.soak, s.rain, (float)(f.time % 1000.0), windows == 0 ? 0F : windowsOnly ? 2F : 1F);
      LiquidGlassCars.uniforms(s, vmi, windows != 0);
      s.car.drawn = frameNo;
      LiquidGpu.u4("uRun", s.back, s.run, 0F, 5F);
      LiquidGpu.u4("uLit", r, g, b, alpha);
      LiquidGpu.sky(f.sun, f.sky);
      LiquidGpu.skyUniforms();
      float lr = r, lg = g, lb = b;
      for (int i = 0; i < 5; i++) {
         ModelInstance.EffectLight e = lights == null ? null : lights[i];
         boolean on = e != null && e.radius > 0 && e.r + e.g + e.b > 0F;
         LiquidGpu.u4("uLp[" + i + "]", on ? -e.x : 0F, on ? e.y : 0F, on ? e.z : 0F, on ? e.radius : 0F);
         if (on) {
            LiquidGpu.u4("uLc[" + i + "]", e.r, e.g, e.b, 0F);
            float k = Math.max(0F, 1F - (float)Math.sqrt(e.x * e.x + e.y * e.y + e.z * e.z) / e.radius) * 0.6F;
            lr += e.r * k;
            lg += e.g * k;
            lb += e.b * k;
         }
      }
      if (s.slot >= 0) {
         LIT[s.slot][0] = Math.min(1F, lr);
         LIT[s.slot][1] = Math.min(1F, lg);
         LIT[s.slot][2] = Math.min(1F, lb);
      }
      if (film || Config.DEV_LIQUID_VIEW == 9 && shaped(s)) {
         bindShape(true);
         GL13.glActiveTexture(GL13.GL_TEXTURE10);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, filmA);
         LiquidGpu.bind(10, blocks);
      }
      if (windows != 0) {
         GL13.glActiveTexture(GL13.GL_TEXTURE12);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, windows);
      }
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glDepthFunc(GL11.GL_LEQUAL);
      GL11.glDepthMask(false);
      GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
      GL11.glPolygonOffset(-1F, -4F); // (Mesa: CarGlass)
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glColorMask(true, true, true, false);
      GL11.glBlendFunc(GL11.GL_ONE, org.lwjgl.opengl.GL33.GL_SRC1_COLOR);
      draws++;
      drawNs += System.nanoTime() - t0;
      return true;
   }

   public static void looked() {
      GL11.glColorMask(true, true, true, true);
      GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL11.glEnable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
      GL11.glPolygonOffset(0F, 0F);
      GL11.glDepthMask(true);
      GL11.glDepthFunc(GL11.GL_LESS);
      LiquidGpu.bind(10, 0);
      if (shape != 0) {
         bindShape(false);
         GL13.glActiveTexture(GL13.GL_TEXTURE10);
         GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      }
      LiquidGlassGpu.textures(false);
      GL13.glActiveTexture(GL13.GL_TEXTURE12);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }

   private static final float[] DL = new float[SLOTS * 4], DR = new float[SLOTS * 4];

   /** With the rain: crowns on the roofs, drips from the sills (LiquidGpu.drawRain's state). */
   static void drips(LiquidGpu.Params q) {
      LiquidCars.Frame f = cur;
      if (f == null || failed || !Config.LIQUID_CARS || filmA == 0 || Config.LIQUID_RAIN < 2) {
         return;
      }
      int k = 0;
      final int crowns = 48, drips = 40;
      float area = Math.max(1F, 4F * q.rainHalf * q.rainHalf), p = Math.min(1F, q.rainDrops / area * 10F / 1.4F / (1.7F * crowns));
      for (int i = 0; i < f.n && k < SLOTS; i++) {
         LiquidCars.Shot s = f.shots[i];
         if (!shaped(s) || s.soak < 0.05F) {
            continue;
         }
         put(s, q, ONE_LIST, k);
         System.arraycopy(LIT[s.slot], 0, DL, k * 4, 3);
         DL[k * 4 + 3] = s.soak;
         DR[k * 4] = s.rain > 0F ? p : 0F;
         k++;
      }
      if (k == 0) {
         return;
      }
      LiquidGpu.use(LiquidGpu.draw("carDrips", LiquidCarsGlsl.DRIP_V, LiquidRainGlsl.CROWN_F));
      LiquidGpu.view(q);
      bindShape(true);
      GL20.glUniform4fv(LiquidGpu.loc("uSh"), ONE_LIST);
      GL20.glUniform4fv(LiquidGpu.loc("uCarL"), DL);
      GL20.glUniform4fv(LiquidGpu.loc("uCarR"), DR);
      LiquidGpu.u4("uDrip", crowns, drips, (float)(f.time % 1000.0), 0.0075F);
      LiquidGpu.u4("uRainS", 0.0075F, 1F, 0F, 0F);
      GL31.glDrawArraysInstanced(GL11.GL_TRIANGLE_STRIP, 0, 4, k * (crowns * 5 + drips));
      bindShape(false);
   }

   private static final float[] ONE_LIST = new float[SLOTS * VEC * 4];

   /** Lab: what lies on the first car (ml), and how many blocks hold something. */
   static String film() {
      if (filmA == 0 || cur == null || cur.n == 0) {
         return "; no film";
      }
      float[] a = new float[W * H * SLOTS * 4];
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, filmA);
      GL11.glGetTexImage(GL30.GL_TEXTURE_2D_ARRAY, 0, GL11.GL_RGBA, GL11.GL_FLOAT, a);
      GL11.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
      LiquidCars.Shot s = cur.shots[0];
      double[] v = new double[5];
      float deep = 0F;
      String where = "";
      for (int k = 0; k < 5; k++) {
         int[] r = rect(s.m, k);
         for (int y = r[1]; y < r[1] + r[3]; y++) {
            for (int x = r[0]; x < r[0] + r[2]; x++) {
               int i = ((s.slot * H + y) * W + x) * 4;
               v[k] += 1000.0 * a[i] / (s.m[18] * s.m[18]); // (a millimetre on a square metre is a litre)
               if (a[i] > deep) {
                  deep = a[i];
                  where = k + ":" + (x - r[0]) + "," + (y - r[1]);
               }
            }
         }
      }
      int nb = SLOTS * LiquidCarsGlsl.BW * LiquidCarsGlsl.BH, act = 0, occ = 0;
      int[] cb = new int[16 + 3 * nb];
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, blocks);
      GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, cb);
      for (int i = 0; i < nb; i++) {
         act += cb[16 + i] != 0 ? 1 : 0;
         occ += cb[16 + nb + i] != 0 ? 1 : 0;
      }
      System.out.println("blocks: listed " + cb[0] + " ever active " + act + " occupied " + occ);
      return String.format(java.util.Locale.ROOT, "; on it: top %.1f, sides %.1f %.1f, ends %.1f %.1f ml, deepest %.2f mm at %s; %d cars in the pass", v[0], v[1], v[2], v[3], v[4], deep, where, n);
   }

   static String describe() {
      return String.format(java.util.Locale.ROOT, "%d bodies baked, %d film steps, %d drawn, %.1f us each on the render thread%s", bakes, steps, draws, draws == 0 ? 0.0 : drawNs / 1e3 / draws, failed ? " (failed)" : "");
   }
}
