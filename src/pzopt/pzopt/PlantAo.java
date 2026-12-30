package pzopt;

import java.nio.FloatBuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import zombie.core.Core;

/**
 * plantAo (2026-12-29): ambient occlusion between the 3D plants (pzopt.RealTrees) and the world. The chunk textures carry the still world's occlusion baked in (pzopt.ChunkAo),
 * the plants are drawn over them each frame, so a bush stood on the ground without touching it and a wall never darkened the ivy at its foot.
 *
 * <p>Ground truth ambient occlusion (Jimenez et al. 2016) over the scene's depth in the shape Unity's HDRP runs it: half size, few slices turned per pixel by a pattern, a
 * depth-aware 4x4 filter over one period of the pattern, a depth-aware upsample, and the polynomial that gives back the light bounced off lit surroundings. Two things differ:
 * <ul>
 *   <li>HDRP keeps one horizon a side and has no thickness (its lerp towards a nearer horizon is marked as a stopgap): a leaf then closes everything behind it. Here every step
 *       marks the sectors it covers in a 32 bit mask, with a thickness (Therrien et al. 2023), and light passes behind a leaf or a stem.</li>
 *   <li>Two masks, one for the still world and one for plants. A plant takes both (other leaves by {@link #SELF}: the models carry their own crown's shade). The ground, the
 *       walls and whoever stands there take only what plants add to what the still world covers: the rest is in their textures already.</li>
 * </ul>
 * What is a plant is what came nearer to the camera between {@link #before} and {@link #after} (the depth before them kept at the pass' size). No history is kept: the leaves move.
 */
final class PlantAo {
   private PlantAo() {
   }

   static final float SELF = 0.2F, THICK = 0.4F, WIDE = 1.7F; // (0.346 in AO: 1 / its square) of a leaf's shade on another leaf; squares of foliage behind the leaf that is seen; how much farther than the still world's its shade reaches
   private static boolean failed;
   private static int keep, sign, ao, blur, apply; // programs
   private static final int[] uKeep = new int[3], uSign = new int[5], uAo = new int[7], uBlur = new int[3], uApply = new int[6];
   private static int quad, w, h;
   private static final int[] tex = new int[5], fbo = new int[5]; // the depth before; the depth after, below zero where a plant is; the shade and that depth; the same filtered; the low plants' shadows
   private static final int[] vp = new int[4];
   private static final float[] vpF = new float[4];
   private static int scene, depth, colour;
   private static boolean begun, closes, shaded; // before() ran; this frame has occlusion; shadows
   private static long frames;

   /** The low plants' sun shadows on the ground (plantLight with sunShadows), drawn into this pass' small pictures and filtered with the occlusion. */
   static boolean shades() {
      return PlantLight.on() && !PlantLight.failed && SunShadow.enabled() && SunShadow.dir[3] > 0F && SunShadow.world[2] > 0.05F && !failed && !CoreGl.legacyGl();
   }

   static boolean on() {
      return Config.PLANT_AO && Config.AO && Overrides.enabled() && !failed && !CoreGl.legacyGl() && (Config.DEV_PLANT_AO_ALTERNATE <= 0 || System.currentTimeMillis() / Config.DEV_PLANT_AO_ALTERNATE % 2 == 0);
   }

   static String stats() {
      return "plant_ao=" + (failed ? "FAILED" : frames + " frames, " + w + "x" + h);
   }

   /** Render thread, the scene bound, right before the plants that hide what is behind them. */
   static void before() {
      begun = shaded = false;
      closes = on();
      if (!closes && !shades()) {
         return;
      }
      try {
         GL11.glGetFloatv(GL11.GL_VIEWPORT, vpF);
         for (int i = 0; i < 4; i++) {
            vp[i] = (int)Math.floor(vpF[i] + 0.01F);
         }
         scene = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
         depth = AmbientOcclusion.sceneDepthTexture(scene);
         colour = scene == 0 || GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL11.GL_TEXTURE ? 0
            : GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
         if (vp[2] <= 0 || vp[3] <= 0 || depth == 0 || colour == 0) {
            return;
         }
         if (keep == 0) {
            init();
         }
         int pct = Math.max(25, Math.min(100, Config.AO_SCALE_PCT));
         size(Math.max(1, (vp[2] * pct + 99) / 100), Math.max(1, (vp[3] * pct + 99) / 100));
         GpuSections.markNow("plantAo", false);
         state();
         pass(keep, 0, depth, 0);
         GL20.glUniform1i(uKeep[0], 0);
         GL20.glUniform4f(uKeep[1], vp[0], vp[1], (float)vp[2] / w, (float)vp[3] / h);
         GL20.glUniform2f(uKeep[2], vp[0] + vp[2] - 1, vp[1] + vp[3] - 1);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         GpuSections.markNow("plantAo", true);
         back();
         begun = true;
      } catch (Throwable t) {
         fail(t);
      }
   }

   /** Between {@link #before} and the plants: the picture for their shadows is the target, empty; the depth before them is on unit 2. False: no shadows now. */
   static boolean beginShades() {
      if (!begun || !shades()) {
         return false;
      }
      GpuSections.markNow("plantShade", false);
      shaded = true;
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDepthMask(false);
      GL11.glColorMask(true, true, true, true);
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo[4]);
      GL11.glViewport(0, 0, w, h);
      GL30.glClearBufferfv(GL11.GL_COLOR, 0, NONE);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
      GL14.glBlendEquation(GL14.GL_MAX); // (a leaf's shadow in a leaf's shadow is no darker)
      GL33.glBindSampler(2, 0);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex[0]);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      return true;
   }

   private static final float[] NONE = {0F, 0F, 0F, 0F};

   static void endShades() {
      GL14.glBlendEquation(GL14.GL_FUNC_ADD);
      GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
      GL13.glActiveTexture(GL13.GL_TEXTURE2);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      back();
      GpuSections.markNow("plantShade", true);
   }

   /** Right after them. {@code px}: pixels a square; {@code atX}, {@code atY}: the camera's place on the world's picture in pixels (the pattern stays with the world); all in those of a screen {@code screenW} wide. */
   static void after(float px, float atX, float atY, float screenW) {
      if (!begun || failed) {
         return;
      }
      begun = false;
      try {
         GpuSections.markNow("plantAo", false);
         state();
         float upscaled = vp[2] / screenW;
         px *= upscaled;
         atX *= upscaled;
         atY *= upscaled;
         float scale = (float)w / vp[2], texel = 1F / (scale * px), radius = Math.max(0.1F, Config.AO_RADIUS_PCT / 100F) * WIDE, units = AmbientOcclusion.UNITS_PER_DEPTH;
         // what is a plant
         pass(sign, 1, depth, tex[0]);
         GL20.glUniform1i(uSign[0], 0);
         GL20.glUniform1i(uSign[1], 1);
         GL20.glUniform4f(uSign[2], vp[0], vp[1], (float)vp[2] / w, (float)vp[3] / h);
         GL20.glUniform2f(uSign[3], vp[0] + vp[2] - 1, vp[1] + vp[3] - 1);
         GL20.glUniform1i(uSign[4], 2);
         GL33.glBindSampler(2, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE2);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, colour);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
         // how much is closed off
         pass(ao, 2, tex[1], shaded ? tex[4] : 0);
         GL20.glUniform1i(uAo[0], 0);
         GL20.glUniform4f(uAo[1], w - 1, h - 1, texel, units);
         GL20.glUniform4f(uAo[2], radius * px * scale, radius, Math.max(0.01F, Config.AO_THICKNESS_PCT / 100F), THICK);
         GL20.glUniform4f(uAo[3], pct(Config.AO_STRENGTH_FLOOR_PCT), pct(Config.AO_STRENGTH_WALL_PCT), pct(Config.AO_STRENGTH_OBJECT_PCT), pct(Config.AO_STRENGTH_PLANT_PCT));
         GL20.glUniform2i(uAo[4], Math.floorMod(Math.round(atX * scale), 4), Math.floorMod(-Math.round((atY + vp[3]) * scale), 4));
         GL20.glUniform3f(uAo[5], SELF, closes ? 1F : 0F, shaded ? 1F : 0F);
         GL20.glUniform1i(uAo[6], 1);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         pass(blur, 3, tex[2], 0);
         GL20.glUniform1i(uBlur[0], 0);
         GL20.glUniform4f(uBlur[1], w - 1, h - 1, texel, units);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         // onto the scene
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scene);
         GL11.glViewport(vp[0], vp[1], vp[2], vp[3]);
         GL20.glUseProgram(apply);
         bind(depth, tex[3]);
         GL20.glUniform1i(uApply[0], 0);
         GL20.glUniform1i(uApply[1], 1);
         GL20.glUniform4f(uApply[2], vp[0], vp[1], (float)w / vp[2], (float)h / vp[3]);
         GL20.glUniform4f(uApply[3], w - 1, h - 1, texel, units);
         GL20.glUniform1i(uApply[4], Config.DEV_PLANT_AO_VIEW);
         if (Config.DEV_PLANT_AO_VIEW == 0) {
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_ZERO, GL11.GL_SRC_COLOR);
         }
         GL11.glColorMask(true, true, true, false);
         GL11.glDrawArrays(GL11.GL_TRIANGLE_FAN, 0, 4);
         GL11.glColorMask(true, true, true, true);
         GL11.glEnable(GL11.GL_BLEND);
         GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
         GpuSections.markNow("plantAo", true);
         back();
         frames++;
      } catch (Throwable t) {
         fail(t);
      }
   }

   private static float pct(int v) {
      return Math.max(0F, v / 100F);
   }

   private static void fail(Throwable t) {
      failed = true;
      Log.warn("plant ambient occlusion: " + t + "; off for the rest of the session");
      if (scene != 0) {
         back();
      }
   }

   private static void state() {
      GL11.glDisable(GL11.GL_SCISSOR_TEST);
      GL11.glDisable(GL11.GL_STENCIL_TEST);
      GL11.glDisable(GL11.GL_ALPHA_TEST);
      GL11.glDisable(GL11.GL_CULL_FACE);
      GL11.glDisable(GL11.GL_BLEND);
      GL11.glDisable(GL11.GL_DEPTH_TEST);
      GL11.glDepthMask(false);
      GL11.glColorMask(true, true, true, true);
      GL33.glBindSampler(0, 0);
      GL33.glBindSampler(1, 0);
      GL30.glBindVertexArray(quad);
   }

   private static void pass(int program, int target, int t0, int t1) {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo[target]);
      GL11.glViewport(0, 0, w, h);
      GL20.glUseProgram(program);
      bind(t0, t1);
   }

   private static void bind(int t0, int t1) {
      GL13.glActiveTexture(GL13.GL_TEXTURE1);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t1);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, t0);
   }

   /** As the plants' own drawing leaves it and expects it (RealTrees.Batch.draw sets all it needs and gives the state back at its end). */
   private static void back() {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scene);
      if (vpF[0] != vp[0] || vpF[1] != vp[1]) {
         GL41.glViewportIndexedf(0, vpF[0], vpF[1], vpF[2], vpF[3]); // (the upscaler's jitter)
      } else {
         GL11.glViewport(vp[0], vp[1], vp[2], vp[3]);
      }
      bind(0, 0);
      GL30.glBindVertexArray(0);
      GL20.glUseProgram(0);
      GL11.glEnable(GL11.GL_BLEND);
      GL11.glEnable(GL11.GL_DEPTH_TEST);
      GL11.glDepthMask(true);
      zombie.core.opengl.GLStateRenderThread.restore();
      zombie.core.ShaderHelper.forgetCurrentlyBound();
      zombie.core.SpriteRenderer.ringBuffer.restoreVbos = true;
      zombie.core.SpriteRenderer.ringBuffer.restoreBoundTextures = true;
   }

   private static void init() {
      keep = made(KEEP, uKeep, "Depth", "view", "last");
      sign = made(SIGN, uSign, "Depth", "Before", "view", "last", "Colour");
      ao = made(AO, uAo, "D", "size", "reach", "strength", "anchor", "self", "Shade");
      blur = made(BLUR, uBlur, "Ao", "size", "-");
      apply = made(APPLY, uApply, "Depth", "Ao", "view", "size", "dev", "-");
      quad = GL30.glGenVertexArrays();
      GL30.glBindVertexArray(quad);
      FloatBuffer q = BufferUtils.createFloatBuffer(8);
      q.put(new float[] {-1F, -1F, 1F, -1F, 1F, 1F, -1F, 1F}).flip();
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, GL15.glGenBuffers());
      GL15.glBufferData(GL15.GL_ARRAY_BUFFER, q, GL15.GL_STATIC_DRAW);
      GL20.glEnableVertexAttribArray(0);
      GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0L);
      GL30.glBindVertexArray(0);
      GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
   }

   private static int made(String frag, int[] places, String... names) {
      int p = AmbientOcclusion.link(VERT, frag);
      if (p == 0) {
         throw new IllegalStateException("a shader did not compile");
      }
      for (int i = 0; i < names.length; i++) {
         places[i] = GL20.glGetUniformLocation(p, names[i]);
      }
      return p;
   }

   private static void size(int aw, int ah) {
      if (w == aw && h == ah) {
         return;
      }
      for (int i = 0; i < 5; i++) {
         if (tex[i] != 0) {
            GL11.glDeleteTextures(tex[i]);
            GL30.glDeleteFramebuffers(fbo[i]);
         }
         tex[i] = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex[i]);
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, i == 4 ? GL30.GL_R8 : i < 2 ? GL30.GL_R32F : GL30.GL_RG32F, aw, ah, 0, i < 2 || i == 4 ? GL11.GL_RED : GL30.GL_RG, GL11.GL_FLOAT, (java.nio.ByteBuffer)null);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, 33071);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, 33071);
         fbo[i] = GL30.glGenFramebuffers();
         GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo[i]);
         GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, tex[i], 0);
         if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
            throw new IllegalStateException("no buffer of " + aw + "x" + ah);
         }
      }
      w = aw;
      h = ah;
      Log.info("plant ambient occlusion: " + w + "x" + h);
   }

   // ------------------------------------------------------------------------------------------------ shaders

   static final String VERT = """
      #version 330
      layout(location = 0) in vec2 aPosition;
      void main() { gl_Position = vec4(aPosition, 0.0, 1.0); }
      """;

   private static final String PICK = """
      ivec2 pick() { return min(ivec2(view.xy + floor((floor(gl_FragCoord.xy) + 0.5) * view.zw)), ivec2(last)); }  // the picture's pixel under this one's middle
      """;

   static final String KEEP = """
      #version 330
      uniform sampler2D Depth; uniform vec4 view; uniform vec2 last; out float d;
      """ + PICK + """
      void main() { d = texelFetch(Depth, pick(), 0).r; }
      """;

   static final String SIGN = """
      #version 330
      uniform sampler2D Depth; uniform sampler2D Before; uniform sampler2D Colour; uniform vec4 view; uniform vec2 last; out float d;
      """ + PICK + """
      void main() {
         ivec2 p = pick(); vec3 c = texelFetch(Colour, p, 0).rgb; d = texelFetch(Depth, p, 0).r;
         bool plant = d < texelFetch(Before, ivec2(gl_FragCoord.xy), 0).r;
         if (max(c.r, max(c.g, c.b)) < 0.008) d += 2.0;        // black (the player does not see it): it closes others off, nothing is to be worked out for it
         if (plant) d = -d;
      }
      """;

   /**
    * View space in squares: x right, y up, z away from the viewer. Two slices 90 degrees apart, turned by the 4x4 pattern; three steps a side, their distance the square of the
    * share (XeGTAO: most of what closes a point off is near it). Sector k of a mask covers sin(angle from the normal) in [k / 16 - 1, (k + 1) / 16 - 1]: equal cosine-weighted light.
    */
   static final String AO = """
      #version 330
      uniform sampler2D D; uniform vec4 size, reach, strength; uniform ivec2 anchor; uniform vec3 self; uniform sampler2D Shade; // of a leaf's shade on a leaf; occlusion, shadows: on
      out vec2 result;                                         // the light left, the depth (below zero: a plant)
      const float BAYER[16] = float[16](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);
      float raw(ivec2 p) { return texelFetch(D, clamp(p, ivec2(0), ivec2(size.xy)), 0).r; }
      float at(ivec2 p) { float v = raw(p); return v > 1.5 ? v - 2.0 : v < -1.5 ? v + 2.0 : v; }
      uint popc(uint v) { v = v - ((v >> 1u) & 0x55555555u); v = (v & 0x33333333u) + ((v >> 2u) & 0x33333333u); return (((v + (v >> 4u)) & 0x0F0F0F0Fu) * 0x01010101u) >> 24u; }
      uint sectors(float a, float b) {
         uint i = uint(clamp(floor(a + 0.35), 0.0, 32.0)), k = uint(clamp(ceil(b - 0.35), 0.0, 32.0));
         if (k <= i) return 0u;
         return (k >= 32u ? 0xFFFFFFFFu : (1u << k) - 1u) & ~((1u << i) - 1u);
      }
      float sector(vec2 v, float cn, float sn) {
         v = normalize(v); float s = v.y * cn - v.x * sn;
         if (v.x * cn + v.y * sn < 0.0) s = v.y >= 0.0 ? 1.0 : -1.0;
         return (s + 1.0) * 16.0;
      }
      float bounced(float x) {                                 // Jimenez' fit for what lit surroundings of this grey (0.2) give back
         return max(x, ((x * 0.0757 - 0.3173) * x + 1.2413) * x);
      }
      void main() {
         ivec2 t = ivec2(gl_FragCoord.xy); float sd = raw(t), d = abs(sd); bool plant = sd < 0.0;
         if (d > 1.5) { result = vec2(1.0, plant ? sd + 2.0 : sd - 2.0); return; }
         if (d >= 0.99999) { result = vec2(1.0, sd); return; }
         float sun = plant || self.z < 0.5 ? 1.0 : 1.0 - texelFetch(Shade, t, 0).r;
         if (self.y < 0.5) { result = vec2(sun, sd); return; }
         float sq = size.z, kz = size.w; vec3 P = vec3((vec2(t) + 0.5) * sq, d * kz), N; float str;
         if (plant) {                                          // leaves have no one normal: towards the viewer and up
            N = vec3(0.0, 0.3420201, -0.9396926); str = strength.w;
         } else {
            float l = abs(at(t - ivec2(1, 0))), r = abs(at(t + ivec2(1, 0))), b = abs(at(t - ivec2(0, 1))), a = abs(at(t + ivec2(0, 1)));
            float zx = abs(r - d) < abs(d - l) ? r - d : d - l, zy = abs(a - d) < abs(d - b) ? a - d : d - b;
            N = normalize(vec3(vec2(zx, zy) * kz / sq, -1.0));
            const vec3 NG = vec3(0.0, 0.8660254, -0.5), NE = vec3(0.7071068, -0.3535534, -0.6123724), NS = vec3(-0.7071068, -0.3535534, -0.6123724);
            float g = dot(N, NG), e = dot(N, NE), s = dot(N, NS);
            if (g > 0.94) N = NG; else if (e > 0.94) N = NE; else if (s > 0.94) N = NS;
            str = g > 0.94 ? strength.x : e > 0.94 || s > 0.94 ? strength.y : strength.z;
         }
         ivec2 q = (t + anchor) & 3; float turn = BAYER[q.x + 4 * q.y], jitter = fract(turn * 0.618034 + 0.5 * float((q.x ^ q.y) & 1));
         float shut = 0.0, all = 0.0; bool any = plant;
         for (int i = 0; i < 2; i++) {
            float phi = (float(i) + turn / 16.0) * 1.5707963; vec2 dir = vec2(cos(phi), sin(phi));
            vec3 axis = vec3(-dir.y, dir.x, 0.0), pn = N - axis * dot(N, axis); float len = length(pn);
            if (len < 1e-4) continue;
            float cn = -pn.z / len, sn = dot(pn.xy, dir) / len; uint still = 0u, leaf = 0u;
            for (int k = 0; k < 6; k++) {
               float f = (float(k >> 1) + jitter) / 3.0, far = max(float(k >> 1) + 1.0, f * f * reach.x);
               ivec2 sp = t + ivec2(round(dir * ((k & 1) == 0 ? far : -far)));
               float s = at(sp); if (abs(s) >= 0.99999) continue;
               vec3 v = vec3((vec2(sp) + 0.5) * sq, abs(s) * kz) - P;
               float far2 = dot(v, v) / (reach.y * reach.y); if (far2 > (s < 0.0 ? 1.0 : 0.346) || dot(v, N) < 0.04) continue;
               vec2 a = vec2(-v.z, dot(v.xy, dir)); float x = sector(a, cn, sn), y = sector(a - vec2(s < 0.0 ? reach.w : reach.z, 0.0), cn, sn);
               uint m = sectors(min(x, y), max(x, y));
               if (s < 0.0) { leaf |= m; any = true; } else still |= m;
            }
            float more = float(popc(leaf & ~still));
            shut += (plant ? float(popc(still)) + more * self.x : more) / 32.0 * len; all += len;
         }
         float v = any && all > 0.0 ? 1.0 - shut / all : 1.0;
         result = vec2(clamp(1.0 - (1.0 - bounced(v)) * str, 0.0, 1.0) * sun, sd);
      }
      """;

   static final String BLUR = """
      #version 330
      uniform sampler2D Ao; uniform vec4 size; out vec2 result;
      void main() {
         ivec2 t = ivec2(gl_FragCoord.xy); vec2 c = texelFetch(Ao, t, 0).rg;
         if (abs(c.g) >= 0.99999) { result = c; return; }
         float sum = 0.0, all = 0.0, tol = c.g < 0.0 ? 0.25 : 0.08;  // (leaves lie at every depth: their shade is one crown's)
         for (int y = -1; y <= 2; y++) for (int x = -1; x <= 2; x++) {
            vec2 a = texelFetch(Ao, clamp(t + ivec2(x, y), ivec2(0), ivec2(size.xy)), 0).rg;
            if (a.g < 0.0 != c.g < 0.0) continue;
            float z = (abs(a.g) - abs(c.g)) * size.w / (tol + 3.0 * size.z * float(max(abs(x), abs(y)))), w = exp(-z * z);
            sum += a.r * w; all += w;
         }
         result = vec2(sum / all, c.g);
      }
      """;

   static final String APPLY = """
      #version 400
      uniform sampler2D Depth; uniform sampler2D Ao; uniform vec4 view, size; uniform int dev; out vec4 colour;
      void main() {
         vec2 f = (gl_FragCoord.xy - view.xy) * view.zw - 0.5, i = floor(f), r = f - i;
         vec2 at = (i + 1.0) / (size.xy + 1.0); vec4 v = textureGather(Ao, at, 0).wzxy;
         if (dev == 0 && min(min(v.x, v.y), min(v.z, v.w)) > 0.996) discard;
         float d = texelFetch(Depth, ivec2(gl_FragCoord.xy), 0).r;
         if (d >= 0.99999) { if (dev > 0) { colour = vec4(1.0); return; } discard; }
         vec4 g = textureGather(Ao, at, 1).wzxy, z = (abs(g) - vec4(d)) * size.w / (0.08 + 2.0 * size.z);
         vec4 w = vec4((1.0 - r.x) * (1.0 - r.y), r.x * (1.0 - r.y), (1.0 - r.x) * r.y, r.x * r.y) * exp(-z * z);
         float s = w.x + w.y + w.z + w.w, o = s > 1e-3 ? dot(w, v) / s : 1.0;
         if (dev == 2) { colour = vec4(vec3(g.x < 0.0 ? 0.3 : 1.0, 1.0, 1.0) * o, 1.0); return; }
         if (dev == 0 && o > 0.996) discard;
         colour = vec4(vec3(o), 1.0);
      }
      """;
}
