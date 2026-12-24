package pzopt;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import zombie.core.SpriteRenderer;
import zombie.core.textures.TextureDraw;

/**
 * How strong tracks look on each kind of ground (2026-12-23, groundTracksOnGrassPct / DirtPct / SandPct / GravelPct / SnowPct):
 * a share per {@link GroundTiles} surface, applied when the tracks are drawn. The state map holds what was pressed, whatever
 * the shares: tracks already there follow a change at once, and those of a ground that is off are back when it is on again.
 *
 * <p>The look is a factor on the ground's colour ({@code gtFactor}); the share is its exponent ({@code gtStrength} in
 * gt_look.glsl): 1 leaves the factor as it is, 0 is untouched ground, 2 is the look laid on twice. A ground at 0 goes to the
 * programs as "no ground" ({@link #shown}), so its pixels are dropped before any work, and what is pressed there asks for no
 * re-bake ({@link GroundState#hidden}).
 *
 * <p>What reads the state map without knowing the ground under it (the grass objects, the ground cover, the game's puddles in
 * the ruts) asks {@code pzgKeep(world)}: a texel a square over the map's window, written at a chunk's bake where its shares
 * changed. With every share at 100 there is no texture and the call returns 1.
 */
final class GroundStrength {
   private GroundStrength() {
   }

   static final int UNIT = 54, N = GroundState.SQUARES, MAX_PCT = 200;
   private static final int CS = 8;

   /** The share per surface (GroundTiles.SURF_*; 0 unused): a new array at each change, so both threads read a whole one. */
   static volatile float[] now = {1F, 1F, 1F, 1F, 1F, 1F};
   /** Some share is not 100 %. */
   static volatile boolean on;
   private static final int[] pct = {100, 100, 100, 100, 100, 100};
   private static boolean read;
   public static long changes, uploads;

   /** Game thread, once a frame with the tracks on: the keys as they are now; true when they changed since the last frame. */
   static boolean update() {
      if ("half".equals(Ground.variant()) && !Ground.offHalf()) {
         return update(50, 50, 50, 50, 50); // (dev: devGroundCycle=full,half, the cost of a share in one run; not with devGroundAlternate, its off half stops the walkers)
      }
      return update(Config.GROUND_TRACKS_ON_GRASS_PCT, Config.GROUND_TRACKS_ON_DIRT_PCT, Config.GROUND_TRACKS_ON_SAND_PCT, Config.GROUND_TRACKS_ON_GRAVEL_PCT,
         Config.GROUND_TRACKS_ON_SNOW_PCT);
   }

   static boolean update(int grass, int dirt, int sand, int gravel, int snow) {
      int[] p = pct;
      if (p[GroundTiles.SURF_GRASS] == grass && p[GroundTiles.SURF_DIRT] == dirt && p[GroundTiles.SURF_SAND] == sand && p[GroundTiles.SURF_GRAVEL] == gravel
         && p[GroundTiles.SURF_SNOW] == snow) {
         read = true;
         return false;
      }
      p[GroundTiles.SURF_GRASS] = grass;
      p[GroundTiles.SURF_DIRT] = dirt;
      p[GroundTiles.SURF_SAND] = sand;
      p[GroundTiles.SURF_GRAVEL] = gravel;
      p[GroundTiles.SURF_SNOW] = snow;
      float[] k = new float[6];
      int hidden = 0;
      boolean any = false;
      k[0] = 1F;
      for (int i = 1; i < 6; i++) {
         k[i] = p[i] / 100F;
         any |= p[i] != 100;
         hidden |= p[i] == 0 ? 1 << i : 0;
      }
      now = k;
      on = any;
      GroundState.hidden = hidden;
      boolean first = !read; // (nothing drawn yet: nothing to draw again)
      read = true;
      changes++;
      return !first;
   }

   /** The surface as the look's programs get it: none where the ground is off. */
   static int shown(int surface) {
      return (GroundState.hidden >> surface & 1) != 0 ? GroundTiles.SURF_NONE : surface;
   }

   // ------------------------------------------------------------------------------------------------ the share per square

   /** GLSL (1.20 on; {@code texture2D} must exist): the share of the ground under a world position, 1 while every share is 100. */
   static final String GLSL = String.join("\n",
      "#ifndef PZG_KEEP",
      "#define PZG_KEEP 1",
      "uniform sampler2D pzgKeepTex;", // a texel a square over GroundState's window (toroidal), the share in %
      "uniform float pzgKeepOn;",
      "float pzgKeep(vec2 world) { return pzgKeepOn < 0.5 ? 1.0 : texture2D(pzgKeepTex, (floor(world) + 0.5) / " + N + ".0).r * 2.55; }",
      "#endif",
      "");

   private static final byte[] SHADOW = new byte[N * N]; // game thread: the texture as the queued patches leave it

   static {
      Arrays.fill(SHADOW, (byte)100);
   }

   /** Game thread, in chunk (cx, cy)'s bake: its squares' shares into the texture where they are not there yet ({@code mats}: the surfaces). */
   static void baked(int cx, int cy, byte[] mats) {
      if (!on) {
         return;
      }
      Patch p = patch(cx, cy, mats);
      if (p != null) {
         SpriteRenderer.instance.drawGeneric(p);
      }
   }

   /** The patch {@link #baked} queues, or null when the texture holds these shares already. */
   static Patch patch(int cx, int cy, byte[] mats) {
      int x0 = Math.floorMod(cx * CS, N), y0 = Math.floorMod(cy * CS, N);
      boolean changed = false;
      for (int i = 0; i < 64; i++) {
         byte v = (byte)pct[mats[i]];
         int o = (y0 + (i >> 3)) * N + x0 + (i & 7);
         if (SHADOW[o] != v) {
            SHADOW[o] = v;
            changed = true;
         }
      }
      if (!changed) {
         return null;
      }
      Patch p = Patch.alloc();
      p.x = x0;
      p.y = y0;
      for (int i = 0; i < 64; i++) {
         p.b[i] = (byte)pct[mats[i]];
      }
      return p;
   }

   static final class Patch extends TextureDraw.GenericDrawer {
      private static final ArrayList<Patch> pool = new ArrayList<>();
      final byte[] b = new byte[64];
      int x, y;

      static Patch alloc() {
         synchronized (pool) {
            return pool.isEmpty() ? new Patch() : pool.remove(pool.size() - 1);
         }
      }

      @Override
      public void render() {
         upload(this);
      }

      @Override
      public void postRender() {
         synchronized (pool) {
            if (pool.size() < 64) {
               pool.add(this);
            }
         }
      }
   }

   private static int tex, pbo;
   private static ByteBuffer buf;

   private static void upload(Patch p) {
      GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 1);
      if (tex == 0) {
         tex = GL11.glGenTextures();
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
         GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 0);
         ByteBuffer rest = BufferUtils.createByteBuffer(N * N);
         while (rest.hasRemaining()) {
            rest.put((byte)100);
         }
         GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_R8, N, N, 0, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, rest.flip());
         pbo = GL15.glGenBuffers();
         buf = BufferUtils.createByteBuffer(64);
      }
      GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
      // through a pixel buffer: on Mesa a client-memory sub-image waits for the driver thread
      GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, pbo);
      buf.clear();
      buf.put(p.b).flip();
      GL15.glBufferData(GL21.GL_PIXEL_UNPACK_BUFFER, buf, GL15.GL_STREAM_DRAW);
      GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, p.x, p.y, CS, CS, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, 0L);
      GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
      GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
      GL13.glActiveTexture(GL13.GL_TEXTURE0);
      uploads++;
   }

   private static final HashMap<Integer, int[]> LOCS = new HashMap<>(); // program -> {pzgKeepOn, its value + 1 (0 not set yet)}

   /** Render thread, {@code program} bound and holding {@link #GLSL}: the switch, and the texture on its unit while a share is not 100. */
   static void apply(int program) {
      int[] l = LOCS.get(program);
      if (l == null) {
         l = new int[] {GL20.glGetUniformLocation(program, "pzgKeepOn"), 0};
         int t = GL20.glGetUniformLocation(program, "pzgKeepTex");
         if (t >= 0) {
            GL20.glUniform1i(t, UNIT);
         }
         LOCS.put(program, l);
      }
      if (l[0] < 0) {
         return;
      }
      boolean use = on && tex != 0;
      if (l[1] != (use ? 2 : 1)) {
         l[1] = use ? 2 : 1;
         GL20.glUniform1f(l[0], use ? 1F : 0F);
      }
      if (use) {
         GL13.glActiveTexture(GL13.GL_TEXTURE0 + UNIT);
         GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
         GL13.glActiveTexture(GL13.GL_TEXTURE0);
      }
   }
}
