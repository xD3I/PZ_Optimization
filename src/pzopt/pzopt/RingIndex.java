package pzopt;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import org.lwjgl.opengl.GL15;

/**
 * The sprite ring buffer's two measured forms of the Minecraft-mod techniques pass (2026-12-05, package draws; Sodium's
 * shared index buffer and its compact vertex format):
 *
 * <p>{@code ringSharedIndex}: stock maps an index buffer beside every 64 KB vertex buffer and writes six 16-bit indices a
 * quad, in one of two patterns (0,1,2, 0,2,3, or 1,2,3, 1,3,0 when the quad's first and third colours differ, so the
 * shared edge of the two triangles is the other diagonal). Here one static index buffer holds the first pattern for every
 * quad a vertex buffer can carry, and a quad of the second pattern writes its four vertices rotated by one (1, 2, 3, 0):
 * the same two triangles with the same vertex order, so the picture is the same. No index writes, no index buffer map /
 * unmap per vertex buffer.
 *
 * <p>{@code devRingPad=n}: n unused floats after every vertex (stride 36 + 4n bytes). It prices vertex bytes on this
 * path (upload, buffer switches, GPU fetch): what doubling the bytes costs bounds what a packed format could return.
 *
 * <p>Both are per-frame forms of SpriteRenderer.RingBuffer (decided at RingBuffer.begin), so {@code devGlAlternate} with
 * {@code devGlAlternateKeys=ringSharedIndex} (or devRingPad, uniformCache) alternates them within a run by the wall clock;
 * pzopt.RingStats writes the render thread's build time per period to pzopt-ringab.out. Render thread only.
 */
public final class RingIndex {
   /**
    * devRingCycle=off,shared,off,pad,... (with devGlAlternate=ms): one form a period in the listed order, by the wall clock
    * (GlModern.clockPeriod). Forms: off, shared (ringSharedIndex), pad (devRingPad's floats), split (devRingSplit), repeat
    * (devGlRepeat), uniform (uniformCache), aa (nothing: the A/A placebo inside the same run). pzopt-ringab.out's phase
    * column is the form's code ({@link #FORMS} index).
    */
   static final String[] FORMS = {"off", "shared", "pad", "split", "repeat", "uniform", "aa"};
   private static final int[] CYCLE = parseCycle(Config.DEV_RING_CYCLE);
   public static final boolean CYCLE_ON = CYCLE.length > 0 && Config.DEV_GL_ALTERNATE > 0;
   private static final boolean ALT_SHARED = GlModern.altKey("ringSharedIndex") || cycleHas(1), ALT_PAD = GlModern.altKey("devRingPad") || cycleHas(2),
      ALT_UNIFORM = GlModern.altKey("uniformCache") || cycleHas(5), ALT_SPLIT = GlModern.altKey("devRingSplit") || cycleHas(3),
      ALT_REPEAT = GlModern.altKey("devGlRepeat") || cycleHas(4);
   public static final boolean SHARED = (Config.RING_SHARED_INDEX || ALT_SHARED) && Overrides.enabled();
   public static final int PAD = Math.max(0, Math.min(27, Config.DEV_RING_PAD));
   /** devRingSplit: every sprite quad its own draw (a measuring key: the price of one more draw, the bound of batching). */
   public static final boolean SPLIT = Config.DEV_RING_SPLIT || ALT_SPLIT;
   /** Some frame may take the pzopt form of RingBuffer.add (or split its draws). */
   public static final boolean ON = SHARED || PAD > 0 || SPLIT || GlCensus.REPEAT_ON || CYCLE_ON;
   /** A render-thread key alternates: RingStats keeps per-period rows. */
   public static final boolean ALT = ALT_SHARED || ALT_PAD || ALT_UNIFORM || ALT_SPLIT || ALT_REPEAT || CYCLE_ON;
   private static final int QUADS = 8192;
   private static int ibo;
   /** This frame (set by {@link #frameStart}). */
   public static boolean shared;
   public static int pad;
   public static boolean split;
   public static int phase = 1;
   public static long period = -1L;
   private static boolean cycleLogged;

   private RingIndex() {
   }

   private static int[] parseCycle(String spec) {
      if (spec == null || spec.isBlank()) {
         return new int[0];
      }
      String[] parts = spec.replace(" ", "").split(",");
      int[] out = new int[parts.length];
      int n = 0;
      for (String p : parts) {
         int v = java.util.Arrays.asList(FORMS).indexOf(p);
         if (v < 0) {
            Log.warn("ring index: devRingCycle: unknown form " + p + " (known: " + String.join(", ", FORMS) + ")");
            continue;
         }
         out[n++] = v;
      }
      return java.util.Arrays.copyOf(out, n);
   }

   /** Whether devRingCycle lists form {@code code}. */
   static boolean cycleHas(int code) {
      if (Config.DEV_GL_ALTERNATE <= 0) {
         return false;
      }
      for (int c : CYCLE) {
         if (c == code) {
            return true;
         }
      }
      return false;
   }

   /** RingBuffer.begin: decide this frame's form. */
   public static void frameStart() {
      if (CYCLE_ON) {
         period = GlModern.clockPeriod();
         int f = CYCLE[(int)(period % CYCLE.length)];
         if (!cycleLogged) {
            cycleLogged = true;
            Log.info("ring index: cycling " + Config.DEV_RING_CYCLE + " every " + Config.DEV_GL_ALTERNATE + " ms (phase codes: " + String.join(",", FORMS) + " = 0..6; pad " + PAD + ")");
         }
         phase = f;
         shared = SHARED && f == 1;
         pad = f == 2 ? PAD : 0;
         split = SPLIT && f == 3;
         if (GlCensus.REPEAT_ON) {
            GlCensus.repeat(f == 4);
         }
         if (ALT_UNIFORM) {
            UniformCache.off = f != 5;
         }
         return;
      }
      boolean on = true;
      if (ALT) {
         period = GlModern.clockPeriod();
         on = (period + 1L >> 1 & 1L) == 0L;
         phase = on ? 1 : 0;
         if (ALT_UNIFORM) {
            UniformCache.off = !on;
         }
      }
      shared = SHARED && (!ALT_SHARED || on);
      pad = PAD > 0 && (!ALT_PAD || on) ? PAD : 0;
      split = SPLIT && (!ALT_SPLIT || on);
      if (GlCensus.REPEAT_ON) {
         GlCensus.repeat(!ALT_REPEAT || on);
      }
   }

   /** Vertices a ring buffer of {@code bytes} bytes holds at this frame's stride (whole quads). */
   public static long maxVertices(long bytes) {
      return bytes / (36L + 4L * pad) & ~3L;
   }

   /** Bytes a vertex. */
   public static int stride() {
      return 36 + 4 * pad;
   }

   /** The static index buffer as the element array buffer. */
   public static void bindIndices() {
      if (ibo == 0) {
         ShortBuffer s = ByteBuffer.allocateDirect(QUADS * 6 * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
         for (int q = 0; q < QUADS; q++) {
            int v = q * 4;
            s.put((short)v).put((short)(v + 1)).put((short)(v + 2)).put((short)v).put((short)(v + 2)).put((short)(v + 3));
         }
         s.flip();
         ibo = GL15.glGenBuffers();
         GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
         GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, s, GL15.GL_STATIC_DRAW);
         Log.info("ring index: static index buffer " + ibo + " for " + QUADS + " quads");
         return;
      }
      GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ibo);
   }
}
