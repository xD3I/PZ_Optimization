package pzopt;

import org.lwjgl.opengl.EXTWindowRectangles;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL41;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GL45;
import zombie.core.ShaderHelper;
import zombie.core.opengl.Shader;
import zombie.core.skinnedmodel.model.VertexBufferObject;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;

/**
 * keepEffects: {@link KeepPicture} with the visual enhancements on. The finished ground is kept with everything in it that stands still:
 * the baked sun shadows and ambient occlusion, and pixelLight's light, drawn by the enhancements' own chunk programs ({@link #world}, the
 * same draws as the game's composite, limited to the rectangles that changed). What moves every frame is laid over the kept picture once a
 * pixel instead of once a layer ({@link #resolve}): the drifting cloud shadows, the god rays' haze, the swaying plants and the easing of a
 * sun step. For that the picture keeps two more values a pixel: the share of direct sun with the step's old / new, and the plant that sways
 * there ({@link #attributes}).
 *
 * <p>pixelLight's light changes where a square's packed light changed ({@link #block}) and where a lamp or torch that lights a chunk texture
 * changed ({@link PixelLight#keepLight}); those places are drawn again. Whatever this was not written for keeps the usual composite.
 */
final class KeepFx {
   private KeepFx() {
   }

   // ------------------------------------------------------------------------------------------------ game thread

   private static volatile boolean failed;

   /** Game thread: the composite goes through the recorded batch although enhancements patch its program (GlModern.mdiNow). */
   static boolean now() {
      return Config.KEEP_EFFECTS && Config.KEEP_PICTURE && Overrides.enabled() && !failed && zombie.characters.IsoPlayer.numPlayers == 1
         && !Hdr.REQUESTED && !RenderScale.active() && !CoreGl.active && (!Lod.ON || Lod.UNDER) && !VoxelLight.ACTIVE && !(Config.GRASS_REAL && (!Sway.LAWN_FORWARD || (Config.DEV_KEEP_WITHOUT & 1) != 0)) && Config.PPL_EASE_MS <= 0
         && !(Config.RELIEF && "composite".equals(Config.RELIEF_SUN_MODE)) && PixelLight.costMask == 0 && KeepPicture.usable();
   }

   // ------------------------------------------------------------------------------------------------ render thread: the game's own chunk programs

   /** Render thread: the chunk programs leave out what the resolve adds (cloud shadows, haze, sway, a sun step's easing). */
   static boolean still;

   private static void still(boolean on) {
      if (still != on) {
         still = on;
         CloudShadow.keepSwitch();
         GodRays.keepSwitch();
      }
   }

   /** Render thread, after an error on the way (KeepPicture.draw): the game's programs and state as they were. */
   static void back() {
      still(false);
      GL30.glEnablei(GL11.GL_BLEND, 2);
      if (windows) {
         EXTWindowRectangles.nglWindowRectanglesEXT(EXTWindowRectangles.GL_EXCLUSIVE_EXT, 0, 0L);
      }
   }

   private static final int SLOTS = 8, RECS = 1024, VERT = 20; // a vertex: position, uv, colour
   private static final TextureDraw texd = new TextureDraw();
   private static int vao, vbo, slot;
   private static java.nio.ByteBuffer map;
   private static boolean windows; // GL_EXT_window_rectangles
   private static final java.nio.IntBuffer box = java.nio.ByteBuffer.allocateDirect(4 * 4 * 8).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();

   private static void init() {
      if (vao != 0) {
         return;
      }
      vao = GL45.glCreateVertexArrays();
      vbo = GL45.glCreateBuffers();
      long size = (long)SLOTS * RECS * 6 * VERT;
      int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
      GL45.glNamedBufferStorage(vbo, size, flags);
      map = GL45.glMapNamedBufferRange(vbo, 0L, size, flags).order(java.nio.ByteOrder.nativeOrder());
      GL45.glVertexArrayVertexBuffer(vao, 0, vbo, 0L, VERT);
      GL45.glVertexArrayAttribFormat(vao, 0, 2, GL11.GL_FLOAT, false, 0);
      GL45.glVertexArrayAttribFormat(vao, 1, 2, GL11.GL_FLOAT, false, 8);
      GL45.glVertexArrayAttribFormat(vao, 2, 4, GL11.GL_UNSIGNED_BYTE, true, 16);
      for (int i = 0; i < 3; i++) {
         GL45.glVertexArrayAttribBinding(vao, i, 0);
         GL45.glEnableVertexArrayAttrib(vao, i);
      }
      windows = org.lwjgl.opengl.GL.getCapabilities().GL_EXT_window_rectangles && !Config.DEV_KEEP_NO_WINDOWS;
      Log.info("keepEffects: ready, window rectangles " + windows);
   }

   private static int upload(GlModern.Batch b) {
      int at = slot * RECS * 6;
      slot = (slot + 1) % SLOTS;
      java.nio.ByteBuffer m = map;
      int p = at * VERT;
      for (int i = 0; i < b.n; i++) {
         int o = i * GlModern.REC_FLOATS;
         float[] r = b.recs;
         for (int v = 0; v < 6; v++) {
            int c = v == 3 ? 0 : v == 4 ? 2 : v == 5 ? 3 : v; // the ring buffer's two triangles
            boolean left = c == 0 || c == 3, top = c < 2;
            m.putFloat(p, left ? r[o] : r[o + 2]).putFloat(p + 4, top ? r[o + 1] : r[o + 3]).putFloat(p + 8, left ? r[o + 4] : r[o + 6]).putFloat(p + 12, top ? r[o + 5] : r[o + 7]).putInt(p + 16, -1);
            p += VERT;
         }
      }
      return at;
   }

   /** The whole composite with the game's chunk programs as the sprite renderer would have drawn it. */
   static void full(GlModern.Batch b) {
      int prog = FinishPass.save();
      ShaderHelper.forgetCurrentlyBound(); // (KeepCheck comes here straight after a program of ours was bound past the game's cache)
      still(false);
      init();
      int at = upload(b);
      GL30.glBindVertexArray(vao);
      draw(b, at, null, null, 0, 0);
      GL30.glBindVertexArray(0);
      FinishPass.restore(prog);
      GlModern.restoreState();
      zombie.core.SpriteRenderer.ringBuffer.shaderChangedTexture1();
   }

   /**
    * Into the world buffer, which is bound: every chunk texture that reaches into the rectangles (r, n of them, none overlapping another;
    * n = 0: everywhere), without what the resolve adds.
    */
   static void world(GlModern.Batch b, double[] win, int[] r, int n) {
      still(true);
      ShaderHelper.forgetCurrentlyBound();
      init();
      int at = upload(b);
      GL30.glBindVertexArray(vao);
      if (n == 0) {
         draw(b, at, null, null, 0, 0);
      } else {
         int group = windows ? 8 : 1;
         for (int from = 0; from < n; from += group) {
            int to = Math.min(n, from + group);
            if (windows) {
               box.clear();
               for (int i = from; i < to; i++) {
                  box.put(r[i * 4]).put(r[i * 4 + 1]).put(r[i * 4 + 2] - r[i * 4]).put(r[i * 4 + 3] - r[i * 4 + 1]);
               }
               box.flip();
               EXTWindowRectangles.glWindowRectanglesEXT(EXTWindowRectangles.GL_INCLUSIVE_EXT, box);
            } else {
               GL11.glEnable(GL11.GL_SCISSOR_TEST);
               GL11.glScissor(r[from * 4], r[from * 4 + 1], r[from * 4 + 2] - r[from * 4], r[from * 4 + 3] - r[from * 4 + 1]);
            }
            draw(b, at, win, r, from, to);
         }
         if (windows) {
            EXTWindowRectangles.nglWindowRectanglesEXT(EXTWindowRectangles.GL_EXCLUSIVE_EXT, 0, 0L);
         } else {
            KeepPicture.scissorBack();
         }
      }
      GL30.glBindVertexArray(0);
      still(false);
   }

   private static void draw(GlModern.Batch b, int at, double[] win, int[] r, int from, int to) {
      int stock = zombie.core.SceneShaderStore.chunkRenderShader.getID();
      for (int i = 0; i < b.n; i++) {
         if (win != null) {
            int w = i * 4;
            boolean in = false;
            for (int k = from; k < to && !in; k++) {
               int o = k * 4;
               in = win[w] < r[o + 2] && win[w + 2] > r[o] && win[w + 1] < r[o + 3] && win[w + 3] > r[o + 1];
            }
            if (!in) {
               continue;
            }
         }
         draws++;
         texd.tex1 = b.depth[i];
         texd.chunkDepth = b.recs[i * GlModern.REC_FLOATS + 8];
         texd.a = stock;
         int p = PixelLight.remap(Sway.remap(SpriteFilter.remap(stock), texd), texd);
         ShaderHelper.glUseProgramObjectARB(p);
         Shader s = Shader.ShaderMap.get(p);
         s.startRenderThread(texd); // DEPTH, chunkDepth and every pass's uniforms; it may bind another program
         int bound = Ssr.boundProgram();
         VertexBufferObject.setModelViewProjection((bound == p ? s : Shader.ShaderMap.get(bound)).getProgram());
         b.color[i].bind();
         GL11.glDrawArrays(GL11.GL_TRIANGLES, at + i * 6, 6);
      }
      texd.tex1 = null;
   }

   static long draws;

   // ------------------------------------------------------------------------------------------------ render thread: what this frame needs

   static boolean real; // the colour comes from the enhancements' programs (else the chunk texture is the colour)
   static boolean sway, clouds, haze;

   /** Render thread, once a composite: what is on. False: this frame has to be drawn the usual way. */
   static boolean frame() {
      if (failed || Ssr.scatters()) {
         return false;
      }
      real = PixelLight.ACTIVE && PixelLight.Gl.wantOn || SpriteFilter.composites();
      sway = Sway.keepOn();
      clouds = CloudShadow.keepOn();
      haze = GodRays.keepOn();
      return true;
   }

   // ---- pixelLight's squares

   private static final java.util.HashMap<Long, byte[]> blocks = new java.util.HashMap<>(); // lattice block -> its bytes as drawn, its chunk
   private static final int[] cx = new int[2048], cy = new int[2048], cz = new int[2048], cr = new int[2048]; // chunk, level, the squares that changed (x0 y0 x1 y1, four bits each)
   static int changed;
   static boolean lightAll; // more than fits, or a value of the whole scene moved: draw everything
   private static float ambient = Float.NaN;
   static long statBlocks, statSquares;

   /** Render thread, PixelLight's upload of a chunk level: which of its squares look different now. */
   static void block(int bx, int by, int bl, int wx, int wy, int z, java.nio.ByteBuffer d, int at) {
      long key = (long)bl << 40 | (long)by << 20 | bx;
      byte[] was = blocks.get(key);
      int x0 = 8, y0 = 8, x1 = -1, y1 = -1;
      long own = (long)wx << 36 ^ (long)(wy & 0xFFFFFF) << 12 ^ (z + 64);
      boolean fresh = was == null || getLong(was, 768) != own;
      if (was == null) {
         blocks.put(key, was = new byte[776]);
      }
      if (fresh) {
         x0 = y0 = 0;
         x1 = y1 = 7;
         for (int i = 0; i < 768; i++) {
            was[i] = d.get(at + i);
         }
         putLong(was, 768, own);
      } else {
         for (int s = 0; s < 64; s++) {
            boolean diff = false;
            for (int t = 0; t < 768; t += 256) {
               for (int c = 0; c < 4; c++) {
                  int i = t + s * 4 + c, v = d.get(at + i);
                  if (was[i] != v) {
                     diff |= t != 256 || c != 2 || ((was[i] ^ v) & 128) != 0;
                     was[i] = (byte)v;
                  }
               }
            }
            if (diff) {
               int x = s & 7, y = s >> 3;
               x0 = Math.min(x0, x);
               x1 = Math.max(x1, x);
               y0 = Math.min(y0, y);
               y1 = Math.max(y1, y);
               statSquares++;
            }
         }
      }
      if (x1 < 0) {
         return;
      }
      statBlocks++;
      if (changed == cx.length) {
         lightAll = true;
         return;
      }
      cx[changed] = wx;
      cy[changed] = wy;
      cz[changed] = z;
      cr[changed++] = x0 | y0 << 4 | x1 << 8 | y1 << 12;
   }

   private static long getLong(byte[] b, int at) {
      long v = 0L;
      for (int i = 7; i >= 0; i--) {
         v = v << 8 | b[at + i] & 0xFFL;
      }
      return v;
   }

   private static void putLong(byte[] b, int at, long v) {
      for (int i = 0; i < 8; i++) {
         b[at + i] = (byte)(v >>> i * 8);
      }
   }

   /** The rectangles of the squares whose light changed since the last composite. True: draw everything. */
   static boolean lights(int pass) {
      boolean all = false;
      if (real && PixelLight.ACTIVE) {
         float a = PixelLight.keepAmbient();
         if (!(Math.abs(a - ambient) < 1F / 512F)) {
            ambient = a;
            all = true;
         }
         all |= lightAll;
         float[] w = PixelLight.keepView(); // zoom, camera x, y, tile scale, screen height
         for (int i = 0; i < changed && !all; i++) {
            int x0 = cx[i] * 8 + (cr[i] & 15) - 1, y0 = cy[i] * 8 + (cr[i] >> 4 & 15) - 1, x1 = cx[i] * 8 + (cr[i] >> 8 & 15) + 2, y1 = cy[i] * 8 + (cr[i] >> 12 & 15) + 2;
            int z = cz[i], over = (z & 1) == 0 ? 0 : 2; // a chunk texture's upper level also lights what stands above it (tall trees)
            double k32 = 32.0 * w[3], k16 = 16.0 * w[3];
            double px0 = ((x0 - y1) * k32 - w[1]) / w[0], px1 = ((x1 - y0) * k32 - w[1]) / w[0];
            double top = ((x0 + y0 - 6.0 * (z + 1 + over)) * k16 - w[2]) / w[0], bottom = ((x1 + y1 - 6.0 * z) * k16 - w[2]) / w[0];
            KeepPicture.add(pass, px0 - 3, w[4] - bottom - 3, px1 + 3, w[4] - top + 3);
         }
      }
      lightAll = false;
      changed = 0;
      return all;
   }

   // ------------------------------------------------------------------------------------------------ the kept values a pixel

   private static final int UNITS = 6, PAIRS = 6144, FLOATS = 16;
   private static final int FIRST = 64; // our textures' first unit: past the fragment stage's 32, where pixelLight, the sway and the haze keep theirs bound for the frame
   private static int share, swayTex, fbo, W, H, program, uBase, uMvp, quads, pairBuf, pairSlot, resolveProgram;
   private static java.nio.FloatBuffer pairMap;
   private static final java.nio.IntBuffer ids = java.nio.ByteBuffer.allocateDirect(4 * 32).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
   private static final java.nio.IntBuffer samps = java.nio.ByteBuffer.allocateDirect(4 * 32).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
   private static int nearest, linear;
   private static int worldColor, worldOf = -1;
   private static final float[] M16 = new float[16];

   static final String ATTR_VERT = String.join("\n",
      "#version 460",
      "#extension GL_ARB_shader_viewport_layer_array : require",
      "struct Pair { vec4 rect; vec4 uv; vec4 misc; vec4 more; };", // misc: depth, texture slot, viewport, sun share (-1: the kept term); more: sways, a sun step eases
      "layout(std430, binding = 7) readonly buffer Pairs { Pair pairs[]; };",
      "uniform mat4 ModelViewProjection;",
      "uniform int base;",
      "out vec2 texCoord;",
      "flat out int slot;",
      "flat out float recDepth;",
      "flat out vec3 kind;",
      "void main() {",
      "  Pair r = pairs[base + gl_InstanceID];",
      "  int c = gl_VertexID == 3 ? 0 : (gl_VertexID == 4 ? 2 : (gl_VertexID == 5 ? 3 : gl_VertexID));",
      "  bool left = c == 0 || c == 3;",
      "  bool top = c < 2;",
      "  texCoord = vec2(left ? r.uv.x : r.uv.z, top ? r.uv.y : r.uv.w);",
      "  slot = int(r.misc.y);",
      "  recDepth = r.misc.x;",
      "  kind = vec3(r.misc.w, r.more.xy);",
      "  gl_ViewportIndex = int(r.misc.z);",
      "  gl_Position = ModelViewProjection * vec4(left ? r.rect.x : r.rect.z, top ? r.rect.y : r.rect.w, 0.0, 1.0);",
      "}",
      "");

   static String attributeFragment() {
      StringBuilder s = new StringBuilder("#version 460\n");
      for (String u : new String[] {"DIFFUSE", "DEPTH", "TERM", "OLD", "PLANT"}) {
         s.append("uniform sampler2D ").append(u).append('[').append(UNITS).append("];\n");
      }
      s.append("in vec2 texCoord;\nflat in int slot;\nflat in float recDepth;\nflat in vec3 kind;\n"
         + "layout(location = 0) out vec4 colour;\nlayout(location = 1) out vec4 share;\nlayout(location = 2) out vec4 plant;\n"
         + "void main() {\n  vec4 c = vec4(0.0);\n  float d = 0.0, q = max(kind.x, 0.0), k = 1.0;\n  vec2 a = vec2(0.0), gx = dFdx(texCoord), gy = dFdy(texCoord);\n"
         + "  bool sw = kind.y > 0.5, old = kind.z > 0.5;\n  switch (slot) {\n");
      for (int i = 0; i < UNITS; i++) {
         s.append("  case ").append(i).append(": c = textureGrad(DIFFUSE[").append(i).append("], texCoord, gx, gy); d = textureGrad(DEPTH[").append(i).append("], texCoord, gx, gy).r;\n")
            .append("    if (kind.x < 0.0 && c.a > 0.0) { vec2 t = textureLod(TERM[").append(i).append("], texCoord, 0.0).rg; q = t.g; if (old) k = clamp(textureLod(OLD[").append(i).append("], texCoord, 0.0).r / max(t.r, 0.02), 0.0, 4.0); }\n")
            .append("    if (sw) a = textureLod(PLANT[").append(i).append("], texCoord, 0.0).rg;\n    break;\n");
      }
      return s.append("  }\n"
         // the plant's texel: the depth's flag bit, a weight, and the depth still the one the plant wrote (Sway.patchComposite)
         + "  float d16 = floor(d * 65535.0 + 0.5), g = floor(a.g * 255.0 + 0.5);\n"
         + "  bool ok = sw && d16 < 65534.5 && d16 - 2.0 * floor(d16 * 0.5) > 0.5 && floor(floor(a.r * 255.0 + 0.5) / 4.0) > 0.0 && abs((d16 - 16.0 * floor(d16 / 16.0)) - (g - 16.0 * floor(g / 16.0))) < 0.5;\n"
         + "  gl_FragDepth = (recDepth + d) * 0.5 + 0.25;\n  colour = c;\n  share = vec4(q * c.a, k * c.a, 0.0, c.a);\n  plant = ok ? vec4(a, 0.0, 1.0) : vec4(0.0);\n}\n").toString();
   }

   /** The frame's pass over the kept picture: at rest the picture itself. */
   static String resolveFragment() {
      return String.join("\n",
         "#version 450",
         "uniform sampler2D C;",
         "uniform sampler2D D;",
         "uniform sampler2D S;", // the share of direct sun, a sun step's old / new
         "uniform sampler2D A;", // the plant: weight and class, phase
         "uniform sampler2D pzCloudField;",
         "uniform sampler3D pzGrHV;",
         "uniform ivec4 at;    // scroll, size",
         "uniform float back;  // the picture's fixed chunk to the camera's",
         "uniform vec4 on;     // clouds, haze, sway: 1 / zoom (0 off), the share of a sun step still to come",
         "uniform vec4 world;  // window pixel -> u = x - y, v = x + y - 6z (modulo the gust period)",
         "uniform vec4 pzCloudU, pzCloudV, pzCloudP, pzCloudD;",
         "uniform vec4 pzGrHX, pzGrHY, pzGrHZ, pzGrHC;",
         Sway.keepGlsl(),
         "layout(location = 0) out vec4 colour;",
         "ivec2 ring(ivec2 p) { p = clamp(p, ivec2(0), at.zw - 1) + at.xy; return p - ivec2(greaterThanEqual(p, at.zw)) * at.zw; }",
         "vec2 plantAt(vec2 px) { return texelFetch(A, ring(ivec2(floor(gl_FragCoord.xy + vec2(-px.x, px.y)))), 0).rg; }",
         "void main() {",
         "  ivec2 p = ivec2(gl_FragCoord.xy), r = ring(p);",
         "  vec4 c;",
         "  float d;",
         "  vec2 f = gl_FragCoord.xy;",
         "  bool moved = false;",
         "  if (on.z > 0.0) {",
         "    vec2 a = texelFetch(A, r, 0).rg;",
         "    if (a.r > 0.0) {",
         "      vec2 m, wp = vec2(world.x * f.x + world.y, world.z * f.y + world.w);",
         "      m = pzSwKeepD(a, wp) * on.z;",
         // rendered grass: beside it the blade that lands here (Sway.keepLawnGlsl)
         Sway.LAWN_FORWARD ? "      if (pzSwLawnOn > 0.5 && fract(floor(a.r * 255.0 + 0.5) * 0.25) < 0.125) pzSwKeepLawn(a, wp, on.z);" : "",
         "      vec2 g = clamp(f + vec2(-m.x, m.y), vec2(0.5), vec2(at.zw) - 0.5);",
         "      ivec2 q = ring(ivec2(g));",
         "      float d0 = texelFetch(D, r, 0).r, d1 = texelFetch(D, q, 0).r;",
         // something stiff stands in front of the plant there: this pixel keeps its own (Sway's occluder check)
         "      if (!(d1 < d0 - 1.15e-5 && texelFetch(A, q, 0).r == 0.0)) {",
         "        moved = true;",
         "        d = d1;",
         // zoomed out the picture was filtered once already: a cubic across (plants move sideways), or the leaves turn soft as they
         // move; at 1:1 and closer the sampler as the composite has it
         "        vec2 z = 1.0 / vec2(at.zw), o = g + vec2(at.xy);",
         "        if (on.z < 0.999) {",
         "          float i = floor(o.x - 0.5) + 0.5, t = o.x - i, t2 = t * t, t3 = t2 * t;",
         "          float w0 = t2 - 0.5 * (t + t3), w3 = 0.5 * (t3 - t2), w2 = 0.5 * t + 2.0 * t2 - 1.5 * t3, w = 1.0 - w0 - w3;",
         "          c = textureLod(C, vec2(i + w2 / w, o.y) * z, 0.0) * w + textureLod(C, vec2(i - 1.0, o.y) * z, 0.0) * w0 + textureLod(C, vec2(i + 2.0, o.y) * z, 0.0) * w3;",
         "          c = clamp(c, 0.0, 1.0);",
         "        } else {",
         "          c = textureLod(C, o * z, 0.0);",
         "        }",
         Sway.LAWN_FORWARD ? "        if (pzSwKfr > 0.0) c = mix(c, textureLod(C, (clamp(f + vec2(-pzSwKt2.x, pzSwKt2.y), vec2(0.5), vec2(at.zw) - 0.5) + vec2(at.xy)) * z, 0.0), pzSwKfr);" : "",
         "        r = q;",
         "        f = g;",
         "      }",
         "    }",
         "  }",
         "  if (!moved) {",
         "    c = texelFetch(C, r, 0);",
         "    d = texelFetch(D, r, 0).r;",
         "  }",
         Sway.LAWN_FORWARD ? "  c.rgb *= 1.0 + " + Config.DEV_GRASS_TRAIL_TINT_PCT / 100F + " * pzSwFlat;" : "",
         "  gl_FragDepth = d >= 1.0 ? 1.0 : (d - 0.25) * 2.0 - back;",
         "  if (c.a >= 0.004 && (on.x > 0.0 || on.y > 0.0 || on.w > 0.0)) {",
         // colour without a depth (tile edges along the chunk seams): the nearest drawn neighbour's (CloudShadow)
         "    for (int i = 1; i <= 3 && d >= 1.0; i++) {",
         "      ivec2 o = ivec2(i, 0);",
         "      d = min(min(texelFetch(D, ring(p + o), 0).r, texelFetch(D, ring(p - o), 0).r), min(texelFetch(D, ring(p + o.yx), 0).r, texelFetch(D, ring(p - o.yx), 0).r));",
         "    }",
         "    if (d < 1.0) {",
         "      vec4 w = vec4(f, (d - 0.25) * 2.0 - back, 1.0);",
         "      vec2 s = on.x > 0.0 || on.w > 0.0 ? texelFetch(S, r, 0).rg : vec2(0.0);",
         "      if (on.w > 0.0) c.rgb *= mix(1.0, s.g, on.w);",
         "      if (on.x > 0.0 && s.r > 0.0) {",
         "        vec2 uv = vec2(dot(pzCloudU, w), dot(pzCloudV, w));",
         "        float k = clamp((textureLod(pzCloudField, uv, 0.0).r - pzCloudP.y) * pzCloudP.z, 0.0, 1.0);",
         "        if (k > 0.0) {",
         "          float e = textureLod(pzCloudField, uv * pzCloudD.x + pzCloudD.yz, 0.0).g * pzCloudP.w;",
         "          k = clamp((k - e) / (1.0 - e), 0.0, 1.0);",
         "          c.rgb *= 1.0 - s.r * pzCloudD.w * (1.0 - exp(-3.0 * k));",
         "        }",
         "      }",
         "      if (on.y > 0.0) {",
         "        vec2 h = textureLod(pzGrHV, vec3(dot(pzGrHX, w), dot(pzGrHY, w), dot(pzGrHZ, w)), 0.0).rg;",
         "        float miss = max((1.0 - h.g) - h.r, 0.0);",
         "        vec3 u = c.rgb / c.a;",
         "        c.rgb = sqrt(abs(u * u * max(1.0 - pzGrHC.w * miss, 0.0) + pzGrHC.rgb * h.r)) * c.a;",
         "      }",
         "    }",
         "  }",
         "  colour = c;",
         "}",
         "");
   }

   /** The programs and buffers for this size; false: not here. */
   static boolean ready(int target, int w, int h, int color, int depth, int picture) {
      init();
      if (program == 0) {
         if (!org.lwjgl.opengl.GL.getCapabilities().GL_ARB_shader_viewport_layer_array) { // NVIDIA before Maxwell 2
            failed = true;
            Log.info("keepEffects: no ARB_shader_viewport_layer_array, off");
            return false;
         }
         int p = Shaders.program("keepEffects", ATTR_VERT, attributeFragment()), q = Shaders.program("keepEffects", KeepPicture.COPY_VERT, resolveFragment());
         if (p == 0 || q == 0) {
            failed = true;
            return false;
         }
         uMvp = GL20.glGetUniformLocation(p, "ModelViewProjection");
         uBase = GL20.glGetUniformLocation(p, "base");
         String[] u = {"DIFFUSE", "DEPTH", "TERM", "OLD", "PLANT"};
         for (int k = 0; k < u.length; k++) {
            for (int i = 0; i < UNITS; i++) {
               GL41.glProgramUniform1i(p, GL20.glGetUniformLocation(p, u[k] + "[" + i + "]"), FIRST + k * UNITS + i);
            }
         }
         String[] v = {"C", "D", "S", "A", "pzCloudField", "pzGrHV", "pzSwGustTex", "pzSwTrail"};
         for (int i = 0; i < v.length; i++) {
            int l = GL20.glGetUniformLocation(q, v[i]);
            if (l >= 0) {
               GL41.glProgramUniform1i(q, l, FIRST + i);
            }
         }
         String[] n = {"at", "back", "on", "world", "pzCloudU", "pzCloudV", "pzCloudP", "pzCloudD", "pzGrHX", "pzGrHY", "pzGrHZ", "pzGrHC"};
         ur = new int[n.length];
         for (int i = 0; i < n.length; i++) {
            ur[i] = GL20.glGetUniformLocation(q, n[i]);
         }
         quads = GL45.glCreateVertexArrays();
         pairBuf = GL45.glCreateBuffers();
         long size = (long)SLOTS * PAIRS * FLOATS * 4L;
         int flags = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
         GL45.glNamedBufferStorage(pairBuf, size, flags);
         pairMap = GL45.glMapNamedBufferRange(pairBuf, 0L, size, flags).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
         nearest = sampler(GL11.GL_NEAREST);
         linear = sampler(GL11.GL_LINEAR);
         program = p;
         resolveProgram = q;
      }
      if (worldOf != target) {
         worldOf = target;
         worldColor = GL45.glGetNamedFramebufferAttachmentParameteri(target, GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
         int format = GL45.glGetTextureLevelParameteri(worldColor, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
         Log.info("keepEffects: world colour texture " + worldColor + ", format 0x" + Integer.toHexString(format));
         if (format != GL11.GL_RGBA8 && format != GL11.GL_RGBA) {
            failed = true;
            return false;
         }
      }
      if (W != w || H != h || share == 0 || lastPicture != picture) {
         if (share != 0) {
            GL30.glDeleteFramebuffers(fbo);
            GL11.glDeleteTextures(share);
            GL11.glDeleteTextures(swayTex);
         }
         W = w;
         H = h;
         lastPicture = picture;
         tryCopy(color);
         share = texture(GL30.GL_RG16F);
         swayTex = texture(GL30.GL_RG8);
         fbo = GL45.glCreateFramebuffers();
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT0, color, 0);
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT1, share, 0);
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_COLOR_ATTACHMENT2, swayTex, 0);
         GL45.glNamedFramebufferTexture(fbo, GL30.GL_DEPTH_ATTACHMENT, depth, 0);
         GL45.glTextureParameteri(color, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL45.glTextureParameteri(color, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
      }
      return true;
   }

   private static int lastPicture;
   private static int[] ur;

   private static int sampler(int filter) {
      int s = GL45.glCreateSamplers();
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MIN_FILTER, filter);
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_MAG_FILTER, filter);
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
      GL33.glSamplerParameteri(s, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
      return s;
   }

   private static int texture(int format) {
      int t = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
      GL45.glTextureStorage2D(t, 1, format, W, H);
      GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL45.glTextureParameteri(t, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      return t;
   }

   private static final float[] NO_SHARE = {0F, 1F, 0F, 0F}, ZERO = {0F, 0F, 0F, 0F}, ONE = {1F};
   private static final java.nio.IntBuffer TARGETS = java.nio.ByteBuffer.allocateDirect(12).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();

   /** The kept picture's framebuffer with this frame's targets; {@link #clearPiece} then clears a scissored piece of it. */
   static void begin() {
      GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
      TARGETS.clear();
      TARGETS.put(real ? GL11.GL_NONE : GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT1).put(sway ? GL30.GL_COLOR_ATTACHMENT2 : GL11.GL_NONE).flip();
      GL20.glDrawBuffers(TARGETS);
   }

   static void clearPiece() {
      if (!real) {
         GL30.glClearBufferfv(GL11.GL_COLOR, 0, KeepPicture.clear);
      }
      GL30.glClearBufferfv(GL11.GL_COLOR, 1, NO_SHARE);
      if (sway) {
         GL30.glClearBufferfv(GL11.GL_COLOR, 2, ZERO);
      }
      GL30.glClearBufferfv(GL11.GL_DEPTH, 0, ONE);
   }

   /**
    * Every chunk texture that reaches into the pieces (six ints each: window rectangle, what its texels are away; viewports and scissors are
    * set): depth, the two kept values, and the colour where no enhancement's program makes it.
    */
   static int attributes(GlModern.Batch b, double[] win, int[] piece, int n, float back) {
      GL30.glDisablei(GL11.GL_BLEND, 2);
      GL20.glUseProgram(program);
      GL20.glUniformMatrix4fv(uMvp, false, GlModern.MVP.get(M16));
      GL30.glBindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 7, pairBuf, (long)pairSlot * PAIRS * FLOATS * 4L, (long)PAIRS * FLOATS * 4L);
      GL30.glBindVertexArray(quads);
      java.nio.FloatBuffer m = pairMap;
      int at = pairSlot * PAIRS * FLOATS, pairs = 0, first = 0, units = 0;
      pairSlot = (pairSlot + 1) % SLOTS;
      for (int i = 0; i < b.n; i++) {
         int w = i * 4, o = i * GlModern.REC_FLOATS;
         boolean used = false;
         int dep = b.depth[i] == null ? 0 : b.depth[i].getID(), term = 0, old = 0, plant = 0;
         float q = 0F;
         for (int k = 0; k < n && pairs < PAIRS; k++) {
            int p = k * 6;
            if (win[w] >= piece[p + 2] || win[w + 2] <= piece[p] || win[w + 1] >= piece[p + 3] || win[w + 3] <= piece[p + 1]) {
               continue;
            }
            if (!used) {
               used = true;
               term = ChunkAo.cloudTerm(dep);
               q = term > 0 ? -1F : term == -1 ? SunShadow.dir[3] : 0F;
               old = term > 0 ? ChunkAo.fadeTerm(dep) : 0;
               plant = sway ? Sway.keepPlants(dep) : 0;
            }
            int f = at + pairs++ * FLOATS;
            for (int c = 0; c < 8; c++) {
               m.put(f + c, b.recs[o + c]);
            }
            m.put(f + 8, b.recs[o + 8] + back).put(f + 9, units).put(f + 10, k).put(f + 11, q).put(f + 12, plant > 0 ? 1F : 0F).put(f + 13, old > 0 ? 1F : 0F);
         }
         if (used) {
            ids.put(units, b.color[i].getID());
            ids.put(UNITS + units, dep);
            ids.put(2 * UNITS + units, Math.max(term, 0));
            ids.put(3 * UNITS + units, old);
            ids.put(4 * UNITS + units, plant);
            samps.put(units, GlModern.sampler(b.filter[i]));
            samps.put(UNITS + units, 0).put(2 * UNITS + units, 0).put(3 * UNITS + units, 0).put(4 * UNITS + units, nearest);
            units++;
         }
         if (units == UNITS || i == b.n - 1 && units > 0) {
            for (int u = units; u < UNITS; u++) {
               for (int k = 0; k < 5; k++) {
                  ids.put(k * UNITS + u, 0);
                  samps.put(k * UNITS + u, 0);
               }
            }
            ids.limit(5 * UNITS);
            samps.limit(5 * UNITS);
            GL44.glBindTextures(FIRST, ids);
            GL44.glBindSamplers(FIRST, samps);
            GL20.glUniform1i(uBase, first);
            GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 6, pairs - first);
            first = pairs;
            units = 0;
         }
      }
      GL44.nglBindSamplers(FIRST, 5 * UNITS, 0L);
      GL44.nglBindTextures(FIRST, 5 * UNITS, 0L);
      GL30.glBindVertexArray(0);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 7, 0);
      GL30.glEnablei(GL11.GL_BLEND, 2);
      return pairs;
   }

   private static boolean blit; // the driver refuses to copy the world's colour texture (Mesa: its format is the unsized GL_RGBA)

   private static void tryCopy(int color) {
      for (int i = 0; i < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; i++) { // what came before is not ours
      }
      GL43.glCopyImageSubData(worldColor, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, color, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 1, 1, 1);
      int e = GL11.glGetError();
      blit = e != GL11.GL_NO_ERROR || Config.DEV_KEEP_BLIT;
      Log.info("keepEffects: the light goes into the picture by " + (blit ? "a framebuffer blit" + (e != 0 ? ", copying the texture gives error 0x" + Integer.toHexString(e) : "") : "a texture copy"));
   }

   /** The world buffer's colour in a window rectangle into the picture (texel = window pixel + ox, oy). */
   static void store(int color, int x0, int y0, int x1, int y1, int ox, int oy) {
      if (blit) {
         GL45.glBlitNamedFramebuffer(worldOf, KeepPicture.colourTarget(), x0, y0, x1, y1, x0 + ox, y0 + oy, x1 + ox, y1 + oy, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
         return;
      }
      GL43.glCopyImageSubData(worldColor, GL11.GL_TEXTURE_2D, 0, x0, y0, 0, color, GL11.GL_TEXTURE_2D, 0, x0 + ox, y0 + oy, 0, x1 - x0, y1 - y0, 1);
   }

   /** The kept picture into the world buffer with what moves (blending and depth test are set for a copy). */
   static void resolve(int color, int depth, int scrollX, int scrollY, float back, float zoom, int[] rects, int n) {
      GL20.glUseProgram(resolveProgram);
      GL20.glUniform4i(ur[0], scrollX, scrollY, W, H);
      GL20.glUniform1f(ur[1], back);
      boolean c = clouds && CloudShadow.keepUniforms(new int[] {ur[4], ur[5], ur[6], ur[7]}, FIRST + 4, W, H);
      boolean h = haze && GodRays.keepUniforms(new int[] {ur[8], ur[9], ur[10], ur[11]}, FIRST + 5);
      boolean s = sway && Sway.keepUniforms(resolveProgram, ur[3], FIRST + 6, W, H);
      GL20.glUniform4f(ur[2], c ? 1F : 0F, h ? 1F : 0F, s ? 1F / zoom : 0F, ChunkAo.fadeRest());
      GL33.glBindSampler(FIRST, zoom > 1F || SpriteFilter.linear() ? linear : nearest);
      GL45.glBindTextureUnit(FIRST, color);
      GL45.glBindTextureUnit(FIRST + 1, depth);
      GL45.glBindTextureUnit(FIRST + 2, share);
      GL45.glBindTextureUnit(FIRST + 3, swayTex);
      GL30.glBindVertexArray(quads);
      if (rects == null) {
         GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
      } else { // (keepHold: these rectangles only)
         GL11.glEnable(GL11.GL_SCISSOR_TEST);
         for (int i = 0; i < n; i++) {
            int o = i * 4;
            GL11.glScissor(rects[o], rects[o + 1], rects[o + 2] - rects[o], rects[o + 3] - rects[o + 1]);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
         }
         KeepPicture.scissorBack();
      }
      GL30.glBindVertexArray(0);
      GL33.glBindSampler(FIRST, 0);
      GL44.nglBindTextures(FIRST, 8, 0L);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
   }
}
