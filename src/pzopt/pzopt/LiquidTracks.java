package pzopt;

import java.nio.ByteBuffer;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

/**
 * liquidTracks (2026-12-23): whoever steps or drives into the liquid's blood carries it on and prints it on the floor. The game's side
 * only says who touches the ground where ({@link #walk}, {@link #roll}, {@link #drag}, from pzopt.GroundMovers, which knows every stride
 * and wheel already); how much blood lies there, how much of it each sole has and what stays behind are worked out on the GPU, where the
 * film is ({@link LiquidTracksGlsl}). So nothing is read back, and the prints are the film's: they dry, are lit, washed off, cleaned and
 * saved as all of its blood.
 *
 * <p>A carrier is known by a handle (kept by its owner, 0: none yet): one of {@link #WHO} places with {@link #CONTACTS} contacts each (two
 * feet, up to eight wheels) and a number that tells it from who had the place before. What is on a contact is a vector with room for a
 * second substance ({@code Carry.other}).
 *
 * <p>No game classes: the lab and the tests run it too.
 */
final class LiquidTracks {
   private LiquidTracks() {
   }

   static final int WHO = 1024, CONTACTS = 8, MOST = 1024;
   static final int FOOT = 0, HOOF = 1, TYRE = 2, DRAG = 3, LEFT = 32, HEAD = 256; // LiquidTracksGlsl
   static final float REACH = 23F; // squares from the middle: as far as LiquidKeep has the pages there
   private static final float SEGMENT = 0.4F;
   private static final long EVERY_NS = 15_000_000L;

   /** Wet blood may lie about: who moves tells it here. */
   static volatile boolean wanted;
   /** Pages in use, as LiquidKeep last counted them (-1: it does not). */
   static volatile int used = -1;
   private static volatile float cx, cy;
   private static volatile int level;

   static final class Batch {
      final int[] a = new int[MOST * LiquidTracksGlsl.MARK];
      int n;
   }

   static Batch open = new Batch(); // (the tests look into it)
   private static final ConcurrentLinkedQueue<Batch> ready = new ConcurrentLinkedQueue<>(), free = new ConcurrentLinkedQueue<>();
   private static final int[] LAST = new int[WHO * CONTACTS], LAST_IN = new int[WHO * CONTACTS]; // a contact's last mark in the open batch (and which batch that was)
   private static final int[] GEN = new int[WHO];
   private static final long[] SEEN = new long[WHO];
   private static int serial = 1, cursor;
   private static long sentNs;
   static long marks, lost, batches, gameNs;

   // ------------------------------------------------------------------------------------------------ who touches the ground (any one thread)

   private static final Object LOCK = new Object();

   private static int carrier(int handle) {
      int s = handle & WHO - 1, g = handle >>> 10;
      long now = System.nanoTime();
      if (handle != 0 && GEN[s] == g) {
         SEEN[s] = now;
         return handle;
      }
      for (int k = 0; k < WHO; k++) { // the next that nobody has used for a while; else simply the next
         cursor = cursor + 1 & WHO - 1;
         if (GEN[cursor] == 0 || now - SEEN[cursor] > 30_000_000_000L || k == WHO - 1) {
            break;
         }
      }
      GEN[cursor] = GEN[cursor] % 0x3FFFFF + 1;
      SEEN[cursor] = now;
      return GEN[cursor] << 10 | cursor;
   }

   private static boolean near(float x, float y, float z) {
      return Math.abs(x - cx) < REACH && Math.abs(y - cy) < REACH && z > level - 1.05F && z < level + 2.1F && z - Math.floor(z) < 0.1F; // (not on a flight of stairs)
   }

   private static void mark(int handle, int contact, int kind, double x, double y, float z, float hx, float hy, float len, float wid, float way, float slip) {
      Batch b = open;
      if (b.n >= MOST) {
         lost++;
         return;
      }
      int who = (handle & WHO - 1) * CONTACTS + contact, i = b.n++, o = i * LiquidTracksGlsl.MARK, sx = (int)Math.floor(x), sy = (int)Math.floor(y);
      boolean head = LAST_IN[who] != serial;
      if (!head) {
         b.a[LAST[who] * LiquidTracksGlsl.MARK + 13] = i;
      }
      LAST_IN[who] = serial;
      LAST[who] = i;
      int[] a = b.a;
      a[o] = Float.floatToRawIntBits((float)(x - sx)); // (a float of a world's place is good to a millimetre only: a seam in every line)
      a[o + 1] = Float.floatToRawIntBits((float)(y - sy));
      a[o + 2] = Float.floatToRawIntBits(hx);
      a[o + 3] = Float.floatToRawIntBits(hy);
      a[o + 4] = sx;
      a[o + 5] = sy;
      a[o + 6] = (int)Math.floor(z + 0.01F);
      a[o + 7] = who;
      a[o + 8] = Float.floatToRawIntBits(len);
      a[o + 9] = Float.floatToRawIntBits(wid);
      a[o + 10] = kind | (head ? HEAD : 0);
      a[o + 11] = handle >>> 10;
      a[o + 12] = 0;
      a[o + 13] = -1;
      a[o + 14] = Float.floatToRawIntBits(way);
      a[o + 15] = Float.floatToRawIntBits(slip);
      marks++;
   }

   /**
    * From the last footprint (x0, y0) to the next (x1, y1) along (ux, uy), which falls on {@code side} (+1 the left foot as GroundMovers has it,
    * -1 the right). {@code steps}: footfalls on the way, the last one there: groundTracksFeetPct leaves prints out, blood does not.
    */
   static int walk(int handle, boolean animal, float x0, float y0, float x1, float y1, float z, float ux, float uy, float side, float size, int steps) {
      if (!near(x1, y1, z)) {
         return handle;
      }
      synchronized (LOCK) {
         int h = carrier(handle);
         float way = Math.min(1.5F, (float)Math.hypot(x1 - x0, y1 - y0) / Math.max(1, steps) / (0.42F * size));
         for (int k = steps - 1; k >= 0; k--) {
            float t = 1F - (float)k / steps, s = (k & 1) == 0 ? side : -side, off = s * 0.09F * size;
            mark(h, s > 0F ? 0 : 1, (animal ? HOOF : FOOT) | (s > 0F ? LEFT : 0), x0 + (x1 - x0) * t - uy * off, y0 + (y1 - y0) * t + ux * off, z, ux, uy, animal ? 0.05F : 0.14F * size, animal ? 0.042F : 0.058F * size, way, 0F);
         }
         return h;
      }
   }

   /** A wheel's way over the ground since it was last asked. */
   static int roll(int handle, int wheel, float x0, float y0, float x1, float y1, float z, float half, float slip) {
      return near(x1, y1, z) ? line(handle, wheel & 7, TYRE, x0, y0, x1, y1, z, half, slip) : handle;
   }

   /** A body's: a crawler's, a corpse's that is pulled along. */
   static int drag(int handle, float x0, float y0, float x1, float y1, float z, float size) {
      return near(x1, y1, z) ? line(handle, 2, DRAG, x0, y0, x1, y1, z, 0.22F * size, 0F) : handle;
   }

   private static int line(int handle, int contact, int kind, float x0, float y0, float x1, float y1, float z, float half, float slip) {
      double dx = (double)x1 - x0, dy = (double)y1 - y0, d = Math.hypot(dx, dy);
      if (d < 1e-4) {
         return handle;
      }
      int n = Math.max(1, (int)Math.ceil(d / (kind == DRAG ? SEGMENT * 0.5F : SEGMENT)));
      float hx = (float)(dx / d), hy = (float)(dy / d);
      synchronized (LOCK) {
         int h = carrier(handle);
         for (int k = 0; k < n; k++) {
            double t = (k + 0.5) / n;
            mark(h, contact, kind, x0 + dx * t, y0 + dy * t, z, hx, hy, (float)(d / n * 0.5), half, (float)(d / n), slip);
         }
         return h;
      }
   }

   // ------------------------------------------------------------------------------------------------ the frame (game thread)

   /** @param on wet blood may be there; x, y, z: the map's middle. */
   static void frame(boolean on, float x, float y, int z) {
      if (!on) {
         if (wanted) {
            wanted = false;
            synchronized (LOCK) {
               open.n = 0;
               serial++;
            }
         }
         return;
      }
      cx = x;
      cy = y;
      level = z;
      wanted = true;
      long now = System.nanoTime();
      if (open.n == 0 || now - sentNs < EVERY_NS || ready.size() > 2) {
         return;
      }
      sentNs = now;
      Batch next = free.poll();
      next = next == null ? new Batch() : next;
      next.n = 0;
      synchronized (LOCK) {
         ready.add(open);
         open = next;
         serial++;
      }
      batches++;
   }

   static String stats() {
      return marks + " steps and wheel turns looked at in " + batches + " batches" + (lost > 0 ? ", " + lost + " left out" : "");
   }

   // ------------------------------------------------------------------------------------------------ the render thread

   private static final int ROOM = 640; // pages in use from which on a print makes no new one (LiquidKeep gives up reach at 880)
   private static int bMark, bCarry, pressN, liftedAt, waited;
   private static final ByteBuffer UP = BufferUtils.createByteBuffer(MOST * LiquidTracksGlsl.MARK * 4);

   static void warm() {
      LiquidGpu.compute("tracks lift", LiquidTracksGlsl.LIFT);
      LiquidGpu.compute("tracks press", LiquidTracksGlsl.PRESS);
   }

   static void clear() {
      pressN = 0;
      used = -1;
      ready.clear();
   }

   /**
    * After the film's step. A batch takes two turns: LIFT asks for the pages the prints need, the film's step empties the new ones, then
    * PRESS prints (a page still waiting for that step gets all of it as wet blood instead).
    */
   static void run(LiquidGpu.Params q) {
      if (pressN == 0 && ready.isEmpty()) {
         return;
      }
      boolean lifts = pressN == 0 || LiquidGpu.filmN() != liftedAt || ++waited > 3;
      if (!lifts) {
         return;
      }
      if (bMark == 0) {
         bMark = LiquidGpu.buffer((long)UP.capacity());
         bCarry = LiquidGpu.buffer((long)WHO * CONTACTS * LiquidTracksGlsl.CARRY * 4L);
      }
      if (pressN > 0) {
         LiquidGpu.use(LiquidGpu.compute("tracks press", LiquidTracksGlsl.PRESS));
         bindings(q, pressN);
         GL43.glDispatchCompute(pressN, 1, 1);
         GL42.glMemoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         LiquidGpu.stepped = true;
         pressN = 0;
      }
      Batch b = ready.poll();
      if (b != null) {
         UP.clear();
         UP.asIntBuffer().put(b.a, 0, b.n * LiquidTracksGlsl.MARK);
         UP.limit(b.n * LiquidTracksGlsl.MARK * 4);
         GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, bMark);
         GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long)UP.capacity(), GL15.GL_STREAM_DRAW);
         GL15.glBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0L, UP);
         LiquidGpu.use(LiquidGpu.compute("tracks lift", LiquidTracksGlsl.LIFT));
         bindings(q, b.n);
         int u = used;
         GL20.glUniform4f(at("uCarry"), length(), Math.min(1F, q.rain * 4F), u < 0 ? 2F : u < ROOM ? 1F : 0F, LiquidGpu.waterOn(q) ? 1F : 0F);
         GL43.glDispatchCompute((b.n + 15) / 16, 1, 1);
         GL42.glMemoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
         pressN = b.n;
         liftedAt = LiquidGpu.filmN();
         waited = 0;
         free.add(b);
      }
      LiquidGpu.closeFilm();
      LiquidGpu.p("tracks");
   }

   static float lengthPct = -1F; // (the lab's own; else liquidTracksPct)

   private static float length() {
      return Math.max(0.05F, (lengthPct > 0F ? lengthPct : Config.LIQUID_TRACKS_PCT) / 100F);
   }

   private static int at(String n) {
      return LiquidGpu.loc(n);
   }

   private static void bindings(LiquidGpu.Params q, int n) {
      LiquidGpu.openFilm(q);
      LiquidGpu.bind(4, bMark);
      LiquidGpu.bind(5, bCarry);
      GL20.glUniform1i(at("uMarks"), n);
      GL20.glUniform2i(at("uMap"), q.mapX, q.mapY);
   }
}
