package pzopt;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * The conditions pass (2026-12-17): the switches, the dual check and the call counts behind the method forms the agent builds
 * (src/agent/pzoptagent/Branches.java, -Dpzopt.branch=switch|solo|check|count|keep[:ideas]). Nothing in here runs without that property.
 * Loaded by classes the JVM touches before the game's logger: no Config, no Log in the static part.
 *
 * <p>switch mode: {@link #b0}..{@link #b7} hold one bit an idea, in the order of {@code pzopt.branch.ids}. They are plain static ints: a switched
 * method reads one, masks and jumps. All on, unless -Dpzopt.branchSlots is set:
 * <ul>
 * <li>{@code each:MS}: pairs of slots of MS ms, a random half of the ideas on and then exactly the other half. Also {@link #DUMMY} bits nobody
 * reads (the reader's noise) and three delays the reader has to find: 20 and 60 us a frame on the game thread, 20 us on the render thread.</li>
 * <li>{@code set:FRAMES}: all ideas on one switch in pairs of slots of that many frames, order drawn; bit 1 of the line = a delay of 500 us a frame.</li>
 * </ul>
 * pzopt-brslots.out: start ms, end ms, frames, bits (hex, idea 0 lowest). Written with the harness summary.
 */
public final class Br {
   private Br() {
   }

   public static int b0, b1, b2, b3, b4, b5, b6, b7; // pzopt.branch: 256 ideas (b4..b7 since batch 6: 133 forms)
   private static final String MODE = System.getProperty("pzopt.branch.mode", "");
   public static final boolean ON = !MODE.isEmpty();
   /** check mode: the game's answers stand, ours are computed beside them. */
   public static final boolean CHECK = MODE.equals("check");
   /** count mode: also counts the upkeep writes that run in every mode (upkeep()). */
   public static final boolean COUNT = MODE.equals("count");
   /** Upkeep kinds counted by upkeep(): 0 = B137 mask writes, 1 = B44 writer calls (each carries a compare), 2 = B44 version bumps, 3 = B40 square stamps, 4 = B40 object bits, 5 = B540 value-change bumps. */
   private static final int[] UPKEEP_IDS = {137, 44, 1044, 40, 1040, 540};
   private static final long[] UP = new long[64 * 8];
   private static long[] upAtRoute;

   /** count mode: one upkeep write of kind k (a write the idea's state needs in every mode, the slots cannot see it). */
   public static void upkeep(int k) {
      UP[((int)Thread.currentThread().threadId() & 63) << 3 | k]++;
   }
   /** Render thread: +1 after every swap (what a form asks once a render frame), and +1 for every shader source that is read (hooks patched into programs). */
   public static int renderFrames;
   public static volatile int shaderEpoch;
   private static final int[] IDS = ids();
   private static final int N = IDS.length;
   private static final int[] AT = at();
   private static final int DUMMY = 12;
   private static final String SLOTS = System.getProperty("pzopt.branchSlots", "");
   private static final boolean EACH = SLOTS.startsWith("each:");
   private static final boolean SET = SLOTS.startsWith("set:");
   private static final int LEN = EACH || SET ? Integer.parseInt(SLOTS.substring(SLOTS.indexOf(':') + 1).trim()) : 0;

   static {
      if (MODE.equals("switch")) {
         all(true);
      }
   }

   private static int[] ids() {
      String s = System.getProperty("pzopt.branch.ids", "");
      if (s.isEmpty()) {
         return new int[0];
      }
      String[] p = s.split(",");
      int[] v = new int[p.length];
      for (int i = 0; i < v.length; i++) {
         v[i] = Integer.parseInt(p[i]);
      }
      return v;
   }

   private static int[] at() {
      int[] v = new int[4096];
      java.util.Arrays.fill(v, 255);
      for (int i = 0; i < IDS.length; i++) {
         v[IDS[i]] = i;
      }
      return v;
   }

   /** Ds.setFrame with -Dpzopt.allSet=true: every switched idea on or off with the container pass's whole-set switch (merge-all). */
   static void setAll(boolean on) {
      if (ON) {
         all(on);
      }
   }

   private static void all(boolean on) {
      b0 = b1 = b2 = b3 = b4 = b5 = b6 = b7 = on ? -1 : 0;
   }

   // ---- check ----

   private static final AtomicLongArray CHECKED = new AtomicLongArray(256), DIFFS = new AtomicLongArray(256);
   private static final int LOG_MAX = 6;

   private static final java.util.concurrent.atomic.AtomicLong MOVED = new java.util.concurrent.atomic.AtomicLong();

   /** check mode: an object another thread wrote while one call worked on it (B569's vectors); not a difference between the forms. */
   public static void moved() {
      if (MOVED.incrementAndGet() <= 2L) {
         new Throwable("[pzopt] branch check: B569's vector was written by another thread during the call, on " + Thread.currentThread().getName()).printStackTrace(System.out);
      }
   }

   private static void note(int id, boolean same, Object stock, Object ours) {
      int i = AT[id];
      CHECKED.incrementAndGet(i);
      if (!same) {
         long n = DIFFS.incrementAndGet(i);
         if (n <= LOG_MAX) {
            String s = "[pzopt] branch check: B" + id + " differs: stock " + stock + ", ours " + ours + " on " + Thread.currentThread().getName();
            System.out.println(s);
            if (n == 1L) {
               new Throwable(s).printStackTrace(System.out);
            }
         }
      }
   }

   public static void check(int id, boolean stock, boolean ours) {
      if (stock == ours) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   public static void check(int id, int stock, int ours) {
      if (stock == ours) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   public static void check(int id, short stock, short ours) {
      check(id, (int)stock, (int)ours);
   }

   public static void check(int id, long stock, long ours) {
      if (stock == ours) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   /** Bit for bit, so 0.0 and -0.0 differ; two NaN are the same. */
   public static void check(int id, float stock, float ours) {
      if (Float.floatToIntBits(stock) == Float.floatToIntBits(ours)) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   public static void check(int id, double stock, double ours) {
      if (Double.doubleToLongBits(stock) == Double.doubleToLongBits(ours)) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   /** The same object, or equal boxes / strings. */
   public static void check(int id, Object stock, Object ours) {
      if (stock == ours || stock != null && (stock instanceof String || stock instanceof Number || stock instanceof Boolean) && stock.equals(ours)) {
         CHECKED.incrementAndGet(AT[id]);
      } else {
         note(id, false, stock, ours);
      }
   }

   public static long checked(int id) {
      return CHECKED.get(AT[id]);
   }

   public static long diffs(int id) {
      return DIFFS.get(AT[id]);
   }

   // ---- count ----

   /** Plain adds, one row a thread (by id & 63): threads that share a row may lose a few. */
   private static final long[] HITS = new long[64 * 256];
   private static long[] hitsAtRoute;
   private static long frames, framesAtRoute;

   public static void hit(int id) {
      Thread t = Thread.currentThread();
      int row = (int)t.threadId() & 63;
      if (HITS[row << 8 | AT[id]]++ == 0L) {
         NAMES[row].add(t.getName());
      }
   }

   /** Thread names seen in each row (a first call of an idea only), for pzopt-brthreads.out: who calls which idea, load included. */
   @SuppressWarnings("unchecked")
   private static final java.util.Set<String>[] NAMES = new java.util.Set[64];

   static {
      for (int i = 0; i < 64; i++) {
         NAMES[i] = java.util.concurrent.ConcurrentHashMap.newKeySet();
      }
   }

   /** Harness: the route starts. */
   public static void routeStart() {
      if (ON) {
         hitsAtRoute = HITS.clone();
         upAtRoute = UP.clone();
         framesAtRoute = frames;
      }
   }

   // ---- slots ----

   private static final StringBuilder LOG = new StringBuilder();
   private static long start;
   private static int slotFrames, slot = -1, setAt;
   private static final int[] W = new int[8];
   private static volatile boolean renderDelay;

   private static void spin(long ns) {
      long end = System.nanoTime() + ns;
      while (System.nanoTime() < end) {
      }
   }

   private static boolean bit(int i) {
      return (W[i >> 5] >>> (i & 31) & 1) != 0;
   }

   /** Game thread, a frame starts. */
   public static void frame() {
      if (!ON) {
         return;
      }
      frames++;
      BrOpts.refresh();
      if (EACH) {
         long now = System.currentTimeMillis();
         if (slot < 0) {
            draw();
            slot = 0;
            start = now;
         } else if (now - start >= LEN) {
            line(now);
            if ((++slot & 1) == 1) {
               for (int i = 0; i < 8; i++) {
                  W[i] = ~W[i];
               }
            } else {
               draw();
            }
         }
         slotFrames++;
         put();
         if (bit(N + DUMMY)) {
            spin(20000L);
         }
         if (bit(N + DUMMY + 1)) {
            spin(60000L);
         }
         renderDelay = bit(N + DUMMY + 2);
      } else if (SET) {
         long now = System.currentTimeMillis();
         if (setAt % LEN == 0) {
            if (slot >= 0) {
               line(now);
            }
            start = now;
            slot++;
            if (setAt % (2 * LEN) == 0) {
               int r = ThreadLocalRandom.current().nextInt(4);
               W[0] = r;
            } else {
               W[0] ^= 3;
            }
            all((W[0] & 1) != 0);
         }
         setAt++;
         slotFrames++;
         if ((W[0] & 2) != 0) {
            spin(500000L);
         }
      }
   }

   private static void draw() {
      for (int i = 0; i < 8; i++) {
         W[i] = ThreadLocalRandom.current().nextInt();
      }
   }

   private static void put() {
      b0 = W[0];
      b1 = W[1];
      b2 = W[2];
      b3 = W[3];
      b4 = W[4];
      b5 = W[5];
      b6 = W[6];
      b7 = W[7];
   }

   private static void line(long now) {
      LOG.append(start).append(' ').append(now).append(' ').append(slotFrames).append(' ');
      if (SET) {
         LOG.append(Integer.toHexString(W[0]));
      } else {
         LOG.append(String.format("%08x%08x%08x%08x%08x%08x%08x%08x", W[7], W[6], W[5], W[4], W[3], W[2], W[1], W[0]));
      }
      LOG.append('\n');
      start = now;
      slotFrames = 0;
   }

   /** Render thread, once a frame. */
   public static void renderFrame() {
      renderFrames++;
      if (renderDelay) {
         spin(20000L);
      }
   }

   // ---- report ----

   /** Harness: the route ended. */
   static void write(java.io.File dir) {
      if (!ON) {
         return;
      }
      try {
         if (EACH || SET) {
            StringBuilder h = new StringBuilder("# start_ms end_ms frames bits_hex mode ").append(SLOTS).append(" ids");
            for (int id : IDS) {
               h.append(' ').append(id);
            }
            h.append(" dummy ").append(DUMMY).append(" then game20 game60 render20\n");
            java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-brslots.out").toPath(), h.append(LOG).toString());
         }
         if (MODE.equals("count") && hitsAtRoute != null) {
            StringBuilder h = new StringBuilder("# calls in the route, one line an idea: idea, calls a frame; route frames ").append(frames - framesAtRoute).append('\n');
            for (int i = 0; i < N; i++) {
               long c = 0L;
               for (int t = 0; t < 64; t++) {
                  c += HITS[t << 8 | i] - hitsAtRoute[t << 8 | i];
               }
               h.append('B').append(IDS[i]).append('\t').append(String.format(java.util.Locale.ROOT, "%.2f", (double)c / Math.max(1L, frames - framesAtRoute))).append('\n');
            }
            for (int k = 0; k < UPKEEP_IDS.length; k++) {
               long c = 0L;
               long all = 0L;
               for (int t = 0; t < 64; t++) {
                  c += UP[t << 3 | k] - upAtRoute[t << 3 | k];
                  all += UP[t << 3 | k];
               }
               h.append("U").append(UPKEEP_IDS[k]).append('\t').append(String.format(java.util.Locale.ROOT, "%.2f", (double)c / Math.max(1L, frames - framesAtRoute)))
                  .append("\t(upkeep writes a frame; since the start ").append(all).append(")\n");
            }
            java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-brcalls.out").toPath(), h.toString());
            h = new StringBuilder("# calls since the start of the game (load included), one line an idea and thread row: idea, calls, names of the threads that share the row\n");
            for (int i = 0; i < N; i++) {
               for (int t = 0; t < 64; t++) {
                  if (HITS[t << 8 | i] != 0L) {
                     h.append('B').append(IDS[i]).append('\t').append(HITS[t << 8 | i]).append('\t').append(String.join(" / ", NAMES[t])).append('\n');
                  }
               }
            }
            java.nio.file.Files.writeString(new java.io.File(dir, "pzopt-brthreads.out").toPath(), h.toString());
         }
      } catch (java.io.IOException e) {
         Log.warn("br: could not write its files: " + e);
      }
   }

   /** pzopt-bench.out's br_check line. */
   static String describe() {
      if (!ON) {
         return "off";
      }
      StringBuilder b = new StringBuilder(MODE).append(", ideas ").append(N);
      if (MODE.equals("check")) {
         long d = 0L;
         for (int i = 0; i < N; i++) {
            d += DIFFS.get(i);
         }
         b.append(", diffs ").append(d).append(", moved ").append(MOVED.get());
         for (int i = 0; i < N; i++) {
            b.append(", B").append(IDS[i]).append(' ').append(CHECKED.get(i)).append('/').append(DIFFS.get(i));
         }
      }
      return b.toString();
   }
}
