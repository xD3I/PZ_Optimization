package pzopt;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.TextureDraw;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;

/**
 * Trails and cut grass on the rendered lawn (Config {@code grassRealTrails}, {@code grassRealCut}): characters and cars stamp
 * where they walk and drive into a world-anchored trail map, a melee swing stamps the arc it cuts, and foliage sway's chunk
 * composite ({@code Sway.pzSwLawn}) lays those blades down, lightens them or shortens them, on the textures of the chunks that
 * hold a stamp ({@link #CHUNKS}). In single player they are saved with the game ({@link #save}, {@link GrassTrailFile}). Also the small helpers the rendered grass shares: its shader compiling ({@link Shaders}), the
 * squares that are grass ({@link #squareGrass}) and the harness's {@code find=lawn}.
 *
 * <p>Until 2026-12-22 this was part of pzopt.GrassBlades (grassBlades: blades drawn per frame round the player), removed when the
 * rendered lawn sways over the whole screen by itself.
 */
public final class GrassTrails extends TextureDraw.GenericDrawer {
   private GrassTrails() {
   }

   // --------------------------------------------------------------------------------------------- the stamps (game thread)

   static final int MAX_STAMPS = 64;
   private static final GrassTrails[] RING = {new GrassTrails(), new GrassTrails(), new GrassTrails(), new GrassTrails()};
   private static int ring;
   /** chunk (wx, wy) -> {last trample, last cut} on the trail clock; written on the game thread, read on the render thread. */
   static final java.util.concurrent.ConcurrentHashMap<Long, float[]> CHUNKS = new java.util.concurrent.ConcurrentHashMap<>();
   static volatile float now, trailK, cutK;
   private static double clock; // trail clock (s), game speed, stops while paused
   private static float sweepAt, cutTestAt;
   private static final float[] WORK = new float[MAX_STAMPS * 4];
   private static int nWork;
   static int cutSwings;
   static long trampleStamps, cutStamps; // run statistics (Sway.stats)
   private static long cutLoggedAt;

   private final float[] stamps = new float[MAX_STAMPS * 4];
   private int nStamps;
   private float at;

   static long key(int wx, int wy) {
      return (long)wx << 32 | wy & 0xFFFFFFFFL;
   }

   /** Stamps: x, y, radius (+ 10 x kind: 0 trample, 1 cut), heading. */
   private static void stamp(float x, float y, float r, float dir, int kind) {
      if (kind == 1) {
         cutStamps++;
      } else {
         trampleStamps++;
      }
      int i = nWork++ * 4;
      WORK[i] = x;
      WORK[i + 1] = y;
      WORK[i + 2] = r + 10F * kind;
      WORK[i + 3] = dir;
   }

   /** Game thread: the shared mover gather (GroundMovers) read into this frame's stamps. */
   private static void gather() {
      clock += GroundMovers.dt();
      now = (float)clock;
      nWork = 0;
      GroundMovers.wantNear(Config.DEV_GRASS_TRAIL_REACH + 3F);
      int nn = GroundMovers.nNear;
      for (int i = 0; i < nn; i++) {
         GroundMovers.Mover m = GroundMovers.NEAR[i];
         zombie.iso.IsoMovingObject obj = m.obj;
         if (obj == null) {
            continue;
         }
         float x = m.x, y = m.y;
         if (obj.pzoptGmMarkX == 0F && obj.pzoptGmMarkY == 0F) {
            obj.pzoptGmMarkX = x;
            obj.pzoptGmMarkY = y;
         }
         float sx = x - obj.pzoptGmMarkX, sy = y - obj.pzoptGmMarkY;
         if (Config.GRASS_REAL_TRAILS && sx * sx + sy * sy > 0.15F * 0.15F && nWork < MAX_STAMPS) {
            float dir = (float)Math.atan2(sy, sx);
            if (m.who == GroundMovers.VEHICLE) {
               // a car: its four wheels (the body's own axes; the axles ~3/4 of the half length out)
               float ca = m.fx, sa = m.fy;
               float hl = m.halfLength > 0F ? m.halfLength * 0.72F : 1.2F, hw = m.halfWidth > 0F ? m.halfWidth * 0.82F : 0.8F;
               for (int a = -1; a <= 1; a += 2) {
                  for (int b = -1; b <= 1; b += 2) {
                     if (nWork < MAX_STAMPS) {
                        stamp(x + ca * hl * a - sa * hw * b, y + sa * hl * a + ca * hw * b, 0.38F, dir, 0);
                     }
                  }
               }
            } else {
               stamp(x, y, m.radius, dir, 0);
            }
            obj.pzoptGmMarkX = x;
            obj.pzoptGmMarkY = y;
         }
         if (Config.GRASS_REAL_CUT && m.melee && nWork < MAX_STAMPS - 3) {
            float ang = (float)Math.atan2(m.fy, m.fx);
            float range = Math.max(0.8F, Math.min(2.0F, m.meleeRange));
            long cn = System.nanoTime();
            if (cn - cutLoggedAt > 700000000L) { // one line a swing (it stamps every frame of the attack animation)
               cutSwings++;
               if (cutSwings <= 40) {
                  Log.info("grass cut: swing " + cutSwings + " at " + Math.round(x * 100F) / 100F + "," + Math.round(y * 100F) / 100F + " centre " + Math.round((x + (float)Math.cos(ang) * range * 0.7F) * 100F) / 100F
                     + "," + Math.round((y + (float)Math.sin(ang) * range * 0.7F) * 100F) / 100F + " epoch_ms=" + System.currentTimeMillis());
               }
            }
            cutLoggedAt = cn;
            for (int a = -1; a <= 1; a++) {
               float aa = ang + a * 0.6F;
               stamp(x + (float)Math.cos(aa) * range * 0.7F, y + (float)Math.sin(aa) * range * 0.7F, 0.45F, ang, 1);
            }
         }
      }
      if (Config.DEV_GRASS_CUT_TEST && now > cutTestAt) {
         cutTestAt = now + 2F;
         for (int a = -1; a <= 1 && nWork < MAX_STAMPS; a++) {
            stamp(IsoCamera.frameState.camCharacterX + 3F, IsoCamera.frameState.camCharacterY + a * 0.8F, 0.6F, 0F, 1);
         }
      }
   }

   /** Game thread, FBORenderCell right after the chunk composite, once a frame a view. */
   public static void frame(int playerIndex) {
      if (!GrassReal.on() || !Sway.LAWN_TRAILS || failed || IsoWorld.instance == null || IsoWorld.instance.currentCell == null) {
         return;
      }
      float trailS = Math.max(1, Config.GRASS_REAL_TRAIL_SECONDS), regrowS = Math.max(1, Config.GRASS_REAL_REGROW_SECONDS);
      if (IsoWorld.instance.currentCell != world) {
         world = IsoWorld.instance.currentCell;
         arrive(trailS, regrowS);
      }
      gather();
      trailK = Config.GRASS_REAL_TRAILS ? 1F / trailS : 0F;
      cutK = Config.GRASS_REAL_CUT ? 1F / regrowS : 0F;
      if (now < sweepAt - 60F || now > sweepAt) {
         sweepAt = now + 30F;
         CHUNKS.values().removeIf(c -> now - c[0] > trailS && now - c[1] > regrowS);
      }
      if (nWork == 0) {
         return;
      }
      for (int i = 0; i < nWork; i++) {
         float x = WORK[i * 4], y = WORK[i * 4 + 1], r = WORK[i * 4 + 2];
         int kind = r >= 10F ? 1 : 0;
         r = r - 10F * kind + 0.5F; // (the lookup blends two texels: half a square more)
         for (int wy = (int)Math.floor((y - r) / 8F); wy <= (int)Math.floor((y + r) / 8F); wy++) {
            for (int wx = (int)Math.floor((x - r) / 8F); wx <= (int)Math.floor((x + r) / 8F); wx++) {
               CHUNKS.computeIfAbsent(key(wx, wy), k -> new float[] {-1e9F, -1e9F})[kind] = now;
            }
         }
      }
      GrassTrails d = RING[ring++ & 3];
      System.arraycopy(WORK, 0, d.stamps, 0, nWork * 4);
      d.nStamps = nWork;
      d.at = now;
      SpriteRenderer.instance.drawGeneric(d);
   }

   // --------------------------------------------------------------------------------------------- in the save (2026-12-23)

   private static IsoCell world; // the world the trails are of
   private java.nio.FloatBuffer fresh; // the whole map, as another world begins

   /** Single player: a server's world has no save of the player's own. */
   private static java.nio.file.Path file() {
      if (zombie.network.GameClient.client || zombie.network.GameServer.server) {
         return null;
      }
      return java.nio.file.Path.of(zombie.ZomboidFileSystem.instance.getFileNameInCurrentSave("pzopt")).resolve("trails").resolve("grass.bin");
   }

   /** Another world: the last one's trails go, this one's come from its save, as old as they were then. */
   private static void arrive(float trailS, float regrowS) {
      CHUNKS.clear();
      java.nio.FloatBuffer map = blank();
      int n = 0;
      try {
         java.nio.file.Path f = file();
         if (f != null) {
            for (GrassTrailFile.Chunk c : GrassTrailFile.read(f)) {
               boolean t = c.trodden >= 0F && c.trodden < trailS, k = c.cut >= 0F && c.cut < regrowS;
               if (t || k) {
                  GrassTrailFile.put(map, c, now);
                  CHUNKS.put(key(c.wx, c.wy), new float[] {t ? now - c.trodden : -1e9F, k ? now - c.cut : -1e9F});
                  n++;
               }
            }
            if (n > 0) {
               Log.info("rendered grass: trails and cut grass of " + n + " chunks back from the save");
            }
         }
      } catch (java.io.IOException | RuntimeException e) {
         Log.warn("rendered grass: the trails of this save are not readable: " + e);
      }
      GrassTrails d = new GrassTrails();
      d.fresh = map;
      SpriteRenderer.instance.drawGeneric(d);
   }

   /** GameWindow.save, game thread: the trails and the cut grass go into the save. */
   public static void save() {
      IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (cell == null || Thread.currentThread() != zombie.GameWindow.gameThread) {
         return;
      }
      try {
         java.nio.file.Path f = file();
         if (f == null || !java.nio.file.Files.isDirectory(f.getParent().getParent().getParent())) {
            return;
         }
         java.util.ArrayList<GrassTrailFile.Chunk> list = new java.util.ArrayList<>();
         if (cell == world) { // (else no lawn was drawn in this world: what an older session left has stood up)
            if (!ready()) {
               return;
            }
            float trailS = trailK > 0F ? 1F / trailK : 0F, regrowS = cutK > 0F ? 1F / cutK : 0F;
            CHUNKS.values().removeIf(c -> now - c[0] >= trailS && now - c[1] >= regrowS);
            if (!CHUNKS.isEmpty()) {
               java.nio.FloatBuffer map = BufferUtils.createFloatBuffer(256 * 256 * 4);
               zombie.core.opengl.RenderThread.invokeOnRenderContext(() -> readMap(map));
               for (java.util.Map.Entry<Long, float[]> e : CHUNKS.entrySet()) {
                  long k = e.getKey();
                  if (!GrassTrailFile.holds(map, (int)(k >> 32), (int)k, now, trailS, regrowS)) {
                     continue; // (128 squares on its texels are another chunk's: a long grassRealTrailSeconds lists thousands of such chunks)
                  }
                  GrassTrailFile.Chunk c = GrassTrailFile.take(map, (int)(k >> 32), (int)k, now, trailS, regrowS);
                  float t = now - e.getValue()[0], u = now - e.getValue()[1];
                  c.trodden = t < trailS ? t : GrassTrailFile.NONE;
                  c.cut = u < regrowS ? u : GrassTrailFile.NONE;
                  list.add(c);
               }
            }
         }
         GrassTrailFile.write(f, list);
         if (!list.isEmpty()) {
            Log.info("rendered grass: trails and cut grass of " + list.size() + " chunks saved");
         }
      } catch (Throwable t) {
         Log.warn("rendered grass: the trails are not saved: " + t);
      }
   }

   /** Render thread. */
   private static void readMap(java.nio.FloatBuffer map) {
      try {
         GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
         GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_PACK_BUFFER, 0);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 4);
         GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, map);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      } finally {
         GroundState.afterGl();
      }
   }

   // ------------------------------------------------------------------------------------------ the trail map (render thread)

   @Override
   public void render() {
      if (!ready()) {
         if (failed || !org.lwjgl.opengl.GL.getCapabilities().OpenGL43) {
            failed = true;
            return;
         }
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         init();
      }
      if (ready() && this.fresh != null) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
         fill(this.fresh);
         this.fresh = null;
      } else if (ready()) {
         stampMap(this.stamps, this.nStamps, this.at);
      }
      GL20.glUseProgram(0);
      zombie.core.ShaderHelper.forgetCurrentlyBound();
      zombie.core.textures.Texture.lastTextureID = -1;
      SpriteRenderer.ringBuffer.restoreBoundTextures = true;
   }

   /** The trail map (256 x 256 RGBA32F, two texels a square, toroidal, keyed by the high bits of the texel). */
   static int tex;
   private static int program, stampBuf;
   private static int[] su;
   private static volatile boolean failed;
   private static java.nio.FloatBuffer upload;

   static boolean ready() {
      return tex != 0 && program != 0;
   }

   private static void init() {
      if (tex != 0 || failed) {
         return;
      }
      program = Shaders.compute(STAMP, "rendered grass: trail stamp");
      if (program == 0) {
         failed = true;
         return;
      }
      su = Shaders.locations(program, "uNow");
      tex = GL11.glGenTextures();
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
      GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGBA32F, 256, 256);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
      GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
      fill(blank());
      stampBuf = GL15.glGenBuffers();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, stampBuf);
      GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)MAX_STAMPS * 16L, GL15.GL_DYNAMIC_DRAW);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      upload = BufferUtils.createFloatBuffer(MAX_STAMPS * 4);
   }

   /** Every texel keyed to nowhere (-1): nothing trampled. */
   private static java.nio.FloatBuffer blank() {
      java.nio.FloatBuffer z = BufferUtils.createFloatBuffer(256 * 256 * 4);
      for (int i = 0; i < 256 * 256; i++) {
         z.put(-1e9F).put(-1e9F).put(-1F).put(0F);
      }
      return z.flip();
   }

   private static void fill(java.nio.FloatBuffer map) {
      GL15.glBindBuffer(org.lwjgl.opengl.GL21.GL_PIXEL_UNPACK_BUFFER, 0);
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
      GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 256, 256, GL11.GL_RGBA, GL11.GL_FLOAT, map);
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
   }

   private static void stampMap(float[] st, int count, float now) {
      int n = Math.min(count, MAX_STAMPS);
      upload.clear();
      upload.put(st, 0, n * 4).flip();
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, stampBuf);
      GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, upload);
      GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
      GL20.glUseProgram(program);
      GL20.glUniform1f(su[0], now);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, stampBuf);
      GL42.glBindImageTexture(0, tex, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA32F);
      GL43.glDispatchCompute(n, 1, 1);
      GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT);
      GL42.glBindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_WRITE, GL30.GL_RGBA32F);
      GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 3, 0);
   }

   /** One workgroup per stamp: the trail texels within its radius (a 16 x 16 box of half squares round it). */
   static final String STAMP = String.join("\n",
      "#version 430",
      "layout(local_size_x = 16, local_size_y = 16) in;",
      "layout(std430, binding = 3) readonly buffer Stamps { vec4 st[]; };",
      "layout(rgba32f, binding = 0) uniform image2D uMap;",
      "uniform float uNow;",
      "void main() {",
      "   vec4 s = st[gl_WorkGroupID.x];",
      "   float kind = s.z >= 10.0 ? 1.0 : 0.0;",
      "   float r = s.z - 10.0 * kind;",
      "   ivec2 c = ivec2(floor(s.xy * 2.0)) - 8 + ivec2(gl_LocalInvocationID.xy);",
      "   vec2 d = (vec2(c) + 0.5) * 0.5 - s.xy;",
      "   if (dot(d, d) > r * r) return;",
      "   float key = float((c.x >> 8) & 255) + 256.0 * float((c.y >> 8) & 255);",
      "   ivec2 q = c & 255;",
      "   vec4 m = imageLoad(uMap, q);",
      "   if (m.z != key) m = vec4(-1e9, -1e9, key, 0.0);",
      "   if (kind < 0.5) { m.x = uNow; m.w = s.w; } else { m.y = uNow; }",
      "   imageStore(uMap, q, m);",
      "}");

   // --------------------------------------------------------------------------------------------- helpers (game thread)

   /**
    * A square's grass (the shared ground classification, GroundTiles): bits 0-1 kind 1..3 (the light / medium / dark grass
    * of blends_natural_01), bit 2 partial (a blend piece or grass lying on another ground), bit 3 tuft (an erosion grass sprite stands on it), 0 none (no grass, farmland, dug soil, water).
    */
   static int squareGrass(IsoGridSquare sq) {
      int code = GroundTiles.square(sq);
      if (code == 0 || (code & GroundTiles.F_EXCLUDED) != 0) {
         return 0;
      }
      int k = 0;
      if (GroundTiles.material(code) == GroundTiles.GRASS) {
         k = (GroundTiles.tone(code) + 1) | ((code & GroundTiles.F_BLEND) != 0 ? 4 : 0);
      }
      if ((code & GroundTiles.F_OVERLAY) != 0) {
         int ov = overlays(sq);
         if (k == 0 && (ov & 1) != 0) {
            k = 1 | 4; // grass lying on dirt / sand: partial
         }
         if (k != 0 && (ov & 2) != 0) {
            k |= 8;
         }
      }
      return k;
   }

   /** The plants on a square: bit 0 a grass overlay (floor attachment or object), bit 1 an erosion grass tuft (e_newgrass). */
   private static int overlays(IsoGridSquare sq) {
      int r = 0;
      IsoObject floor = sq.getFloor();
      java.util.ArrayList<IsoSpriteInstance> att = floor == null ? null : floor.getAttachedAnimSprite();
      if (att != null) {
         for (int i = 0, n = att.size(); i < n; i++) {
            IsoSpriteInstance si = att.get(i);
            r |= overlayBits(si == null ? null : si.parentSprite);
         }
      }
      java.util.List<IsoObject> objs = sq.getObjects(); // 42.22: a List (PZArrayList is gone)
      for (int i = 0, n = sq.getObjects().size(); i < n; i++) {
         IsoObject o = objs.get(i);
         if (o != null && o != floor) {
            r |= overlayBits(o.sprite);
         }
      }
      return r;
   }

   private static int overlayBits(IsoSprite s) {
      int c = GroundTiles.of(s);
      if (GroundTiles.material(c) != GroundTiles.GRASS_OVERLAY) {
         return 0;
      }
      return (c & GroundTiles.F_EROSION) != 0 ? 3 : 1;
   }

   /**
    * Harness {@code find=lawn}: the centre of the loaded 3 x 3 chunks with the most open grass (a grass floor and nothing
    * else on the square) round the player, nearer first on a tie; null when there is none.
    */
   public static int[] findLawn(zombie.characters.IsoPlayer p) {
      IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
      if (cell == null || p == null) {
         return null;
      }
      int pwx = p.getXi() >> 3, pwy = p.getYi() >> 3;
      int R = 12;
      int[][] count = new int[2 * R + 1][2 * R + 1];
      for (int dy = -R; dy <= R; dy++) {
         for (int dx = -R; dx <= R; dx++) {
            zombie.iso.IsoChunk c = cell.getChunk(pwx + dx, pwy + dy);
            if (c == null) {
               continue;
            }
            int n = 0;
            for (int y = 0; y < 8; y++) {
               for (int x = 0; x < 8; x++) {
                  IsoGridSquare sq = c.getGridSquare(x, y, 0);
                  if (sq != null && (squareGrass(sq) & 7) != 0 && (squareGrass(sq) & 4) == 0 && sq.getObjects().size() <= 1) {
                     n++;
                  }
               }
            }
            count[dy + R][dx + R] = n;
         }
      }
      int best = -1, bx = 0, by = 0;
      for (int dy = -R + 1; dy <= R - 1; dy++) {
         for (int dx = -R + 1; dx <= R - 1; dx++) {
            int n = 0;
            for (int j = -1; j <= 1; j++) {
               for (int i = -1; i <= 1; i++) {
                  n += count[dy + j + R][dx + i + R];
               }
            }
            int score = n * 4 - (Math.abs(dx) + Math.abs(dy));
            if (score > best) {
               best = score;
               bx = dx;
               by = dy;
            }
         }
      }
      if (best <= 0) {
         Log.warn("find=lawn: no grass in the loaded chunks round " + p.getXi() + "," + p.getYi());
         return null;
      }
      int x = (pwx + bx) * 8 + 4, y = (pwy + by) * 8 + 4;
      Log.info("find=lawn: " + x + "," + y + " (open grass in its 3 x 3 chunks " + (best + Math.abs(bx) + Math.abs(by)) / 4 + " of 576)");
      return new int[] {x, y, 0};
   }

   /**
    * Whether the chunk textures are drawn point sampled at this zoom (FBORenderChunk.renderInWorldMainThread: mag filter nearest but
    * at zoom 0.75, min filter trilinear with mip maps unless high-res textures; FBORenderLevels.getTextureScale): then the ground
    * moves by whole pixels.
    */
   static boolean groundPointSampled(float zoom) {
      zombie.iso.fboRenderChunk.FBORenderDebugOptions d = zombie.debug.DebugOptions.instance.fboRenderChunk;
      int scale = d.highResChunkTextures.getValue() && zoom < 0.75F ? 2 : 1;
      if (scale * zoom <= 1.0001F) {
         return zoom != 0.75F;
      }
      return !(d.mipMaps.getValue() && scale == 1);
   }

   // ----------------------------------------------------------------------------------------------- GL helpers

   static final class Shaders {
      static String lastLog = "";

      static int compile(int type, String src, String name) {
         int sh = GL20.glCreateShader(type);
         GL20.glShaderSource(sh, src);
         GL20.glCompileShader(sh);
         if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) {
            lastLog = GL20.glGetShaderInfoLog(sh, 8192);
            Log.warn(name + ": compile failed: " + lastLog);
            GL20.glDeleteShader(sh);
            return 0;
         }
         return sh;
      }

      static int compute(String src, String name) {
         int sh = compile(GL43.GL_COMPUTE_SHADER, src, name);
         if (sh == 0) {
            return 0;
         }
         int p = GL20.glCreateProgram();
         GL20.glAttachShader(p, sh);
         GL20.glLinkProgram(p);
         GL20.glDeleteShader(sh);
         if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
            lastLog = GL20.glGetProgramInfoLog(p, 8192);
            Log.warn(name + ": link failed: " + lastLog);
            GL20.glDeleteProgram(p);
            return 0;
         }
         return p;
      }

      static int link(String vert, String frag, String name) {
         int vs = compile(GL20.GL_VERTEX_SHADER, vert, name + " (vertex)");
         int fs = compile(GL20.GL_FRAGMENT_SHADER, frag, name + " (fragment)");
         if (vs == 0 || fs == 0) {
            return 0;
         }
         int p = GL20.glCreateProgram();
         GL20.glAttachShader(p, vs);
         GL20.glAttachShader(p, fs);
         GL20.glLinkProgram(p);
         GL20.glDeleteShader(vs);
         GL20.glDeleteShader(fs);
         if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == 0) {
            lastLog = GL20.glGetProgramInfoLog(p, 8192);
            Log.warn(name + ": link failed: " + lastLog);
            GL20.glDeleteProgram(p);
            return 0;
         }
         return p;
      }

      static int[] locations(int program, String... names) {
         int[] l = new int[names.length];
         for (int i = 0; i < names.length; i++) {
            l[i] = GL20.glGetUniformLocation(program, names[i]);
         }
         return l;
      }
   }
}
