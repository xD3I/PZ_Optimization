package pzopt;

import java.util.concurrent.atomic.AtomicInteger;
import zombie.iso.IsoGridSquare;
import zombie.iso.LightingJNI;

/**
 * devBakeRecordTrace (gtw-record, 2026-12-04): what the bake recorder's draws read of the squares' light on a
 * devBakeRecordCheck frame, to explain the check's differences.
 *
 * <p>A baked floor takes its four corner colours from the square's cached light (IsoGridSquare.getVertLight), which only
 * the lazy refresh {@code JNILighting.update} (the first light read of the square in a lighting pass, by whichever code
 * asks first) rewrites. The recorder moves a level's draws ahead of the chunk loop and the check's stock re-run comes
 * after the recording, so a square refreshed in between reads differently in the two. From the prediction to the end of
 * the chunk loop of a checked frame this logs every refresh (phase P prediction, R a bake recorder, I the check's info
 * re-run, S the check's stock re-run, G other game-thread code, W another frame worker, T a tile recorder) and every bake
 * floor / object draw with the colours it read; {@link #explain} classifies each difference by the refreshes of its
 * square between the recording's read and the re-run's.
 */
public final class BakeTrace {
   private BakeTrace() {
   }

   public static final boolean ON = Config.DEV_BAKE_RECORD_CHECK > 0 && Config.DEV_BAKE_RECORD_TRACE;
   /** This frame is traced (prediction to the end of the chunk loop). */
   public static volatile boolean on;
   /** The game thread's phase: 'P' prediction, 'I' the check's info re-run, 'S' its stock re-run, 'G' anything else. */
   public static volatile byte gamePhase = 'G';
   private static Thread gameThread;

   private static final int CAP = 1 << 16;
   private static final AtomicInteger n = new AtomicInteger();
   private static final byte[] kind = new byte[CAP]; // 'L' refresh, 'F' floor draw, 'O' object draw
   private static final byte[] phase = new byte[CAP];
   private static final int[] sx = new int[CAP], sy = new int[CAP], sz = new int[CAP];
   private static final int[] tickBefore = new int[CAP], tickAfter = new int[CAP], counter = new int[CAP];
   private static final int[] v0 = new int[CAP], v1 = new int[CAP], v2 = new int[CAP], v3 = new int[CAP];
   private static final int[] entry = new int[CAP], unit = new int[CAP];
   private static final byte[] dirty = new byte[CAP];
   private static final long[] time = new long[CAP];
   private static final String[] caller = new String[CAP];
   private static long t0;
   private static int logged;
   private static long callers0;

   // classification of the explained differences (since boot)
   static long explained, recAfter, otherAfter, rerunRefresh, noRefresh, noRecording, tracedFrames, events;
   static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.LongAdder> callers = new java.util.concurrent.ConcurrentHashMap<>();

   /** FBORenderCell, start of a checked frame's prediction (game thread). */
   public static void begin() {
      if (!ON || !BakeRecord.checkFrame()) {
         return;
      }
      gameThread = Thread.currentThread();
      n.set(0);
      t0 = System.nanoTime();
      gamePhase = 'G';
      tracedFrames++;
      on = true;
   }

   /** BakeRecord.endFrame (game thread). */
   public static void end() {
      if (on) {
         events += Math.min(n.get(), CAP);
      }
      on = false;
      gamePhase = 'G';
   }

   private static byte phaseOf() {
      DrawRecorder r = DrawRecorder.current();
      if (r != null) {
         return r.bakeUnit ? (byte)'R' : (byte)'T';
      }
      Thread t = Thread.currentThread();
      if (t == gameThread) {
         return gamePhase;
      }
      return t instanceof FrameBatch.Worker ? (byte)'W' : (byte)'X';
   }

   private static int slot() {
      int i = n.getAndIncrement();
      return i < CAP ? i : -1;
   }

   /** JNILighting.update on a traced frame, under the square's monitor, after the lazy refresh ran. */
   public static void light(LightingJNI.JNILighting jl, IsoGridSquare sq, int playerIndex, int before, int after) {
      int c = LightingJNI.getUpdateCounter(playerIndex);
      if (sq == null || before == c) {
         return; // read in this pass already: no refresh asked
      }
      int i = slot();
      if (i < 0) {
         return;
      }
      byte ph = phaseOf();
      phase[i] = ph;
      sx[i] = sq.x;
      sy[i] = sq.y;
      sz[i] = sq.z;
      tickBefore[i] = before;
      tickAfter[i] = after;
      counter[i] = c;
      v0[i] = jl.pzoptVert(0);
      v1[i] = jl.pzoptVert(1);
      v2[i] = jl.pzoptVert(2);
      v3[i] = jl.pzoptVert(3);
      entry[i] = -1;
      unit[i] = ph == 'R' ? DrawRecorder.current().bakeUnitIndex : -1;
      dirty[i] = after == c ? (byte)-1 : (byte)(LightingJNI.getSquareDirty(playerIndex, sq.x, sq.y, sq.z + 32) ? 1 : 0);
      caller[i] = after == c && ph != 'R' && callers0++ < 50_000 ? callerOf() : null; // (the re-run's too: what in stock refreshes it there)
      time[i] = System.nanoTime() - t0;
      kind[i] = 'L';
   }

   /** FBORenderCell, a bake's floor ('F') or object ('O') draw on a traced frame, with the corner colours it reads. */
   public static void draw(char k, IsoGridSquare sq, int c0, int c1, int c2, int c3) {
      if (sq == null) {
         return;
      }
      int i = slot();
      if (i < 0) {
         return;
      }
      byte ph = phaseOf();
      int p = zombie.iso.IsoCamera.frameState.playerIndex;
      phase[i] = ph;
      sx[i] = sq.x;
      sy[i] = sq.y;
      sz[i] = sq.z;
      int tick = Integer.MIN_VALUE;
      if (sq.lighting[p] instanceof LightingJNI.JNILighting jl) {
         tick = jl.pzoptTick();
      }
      tickBefore[i] = tick;
      tickAfter[i] = tick;
      counter[i] = LightingJNI.getUpdateCounter(p);
      v0[i] = c0;
      v1[i] = c1;
      v2[i] = c2;
      v3[i] = c3;
      DrawRecorder r = DrawRecorder.current();
      entry[i] = r != null ? r.state.numSprites : DrawRecorder.real().numSprites;
      unit[i] = r != null && r.bakeUnit ? r.bakeUnitIndex : -1;
      dirty[i] = -1;
      caller[i] = null;
      time[i] = System.nanoTime() - t0;
      kind[i] = (byte)k;
   }

   /** The next event index (Check.begin / compare bound one stock re-run with it). */
   static int mark() {
      return Math.min(n.get(), CAP);
   }

   private static String callerOf() {
      return StackWalker.getInstance().walk(s -> s.skip(4).limit(8)
         .map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + "." + f.getMethodName())
         .collect(java.util.stream.Collectors.joining(" < ")));
   }

   /**
    * Check.compare: a difference at the real stream index {@code absEntry} of the stock re-run whose events are
    * [{@code from}, {@code to}): which draw it was, what the recording read, every refresh of the square, and a class.
    */
   static void explain(int from, int to, int absEntry, String what) {
      if (!ON || !on) {
         return;
      }
      int count = Math.min(n.get(), CAP);
      int s = -1;
      for (int i = from; i < Math.min(to, count); i++) {
         if ((kind[i] == 'F' || kind[i] == 'O') && phase[i] == 'S' && entry[i] <= absEntry && (s < 0 || entry[i] >= entry[s])) {
            s = i;
         }
      }
      explained++;
      if (s < 0) {
         noRecording++;
         log("bake trace: " + what + " (no stock draw before entry " + absEntry + ")");
         return;
      }
      int r = -1;
      for (int i = 0; i < count; i++) {
         if (kind[i] == kind[s] && phase[i] == 'R' && sx[i] == sx[s] && sy[i] == sy[s] && sz[i] == sz[s]) {
            r = i;
         }
      }
      String cls;
      if (r < 0) {
         noRecording++;
         cls = "no recorded draw of the square";
      } else {
         String by = null;
         boolean rec = false, rerun = false;
         for (int i = 0; i < count; i++) {
            if (kind[i] != 'L' || sx[i] != sx[s] || sy[i] != sy[s] || sz[i] != sz[s] || tickAfter[i] != counter[i]) {
               continue;
            }
            if (time[i] < time[r] || time[i] > time[s]) {
               continue;
            }
            if (phase[i] == 'R') {
               rec = true;
            } else if (phase[i] == 'S' || phase[i] == 'I') {
               rerun = true;
            } else if (by == null) {
               by = (char)phase[i] + " " + caller[i];
            }
         }
         if (by != null) {
            otherAfter++;
            callers.computeIfAbsent(by, x -> new java.util.concurrent.atomic.LongAdder()).increment();
            cls = "refreshed by other code after the recording read it: " + by;
         } else if (rec) {
            recAfter++;
            cls = "refreshed by a recorder after the recording read it";
         } else if (rerun) {
            rerunRefresh++;
            cls = "refreshed by the check's re-run itself";
         } else {
            noRefresh++;
            cls = "no refresh in between";
         }
      }
      StringBuilder b = new StringBuilder(512);
      b.append("bake trace: ").append(what).append(" at ").append(sx[s]).append(',').append(sy[s]).append(',').append(sz[s]).append(" [").append(cls)
         .append("] | stock read ").append(describe(s)).append(" | recording read ").append(r < 0 ? "none" : describe(r));
      for (int i = 0; i < count; i++) {
         if (kind[i] == 'L' && sx[i] == sx[s] && sy[i] == sy[s] && sz[i] == sz[s]) {
            b.append(" | refresh ").append(describe(i));
         }
      }
      log(b.toString());
   }

   private static String describe(int i) {
      String s = (char)kind[i] + "/" + (char)phase[i] + (unit[i] >= 0 ? " u" + unit[i] : "") + " t=" + String.format(java.util.Locale.ROOT, "%.3f", time[i] / 1e6)
         + "ms tick " + tickBefore[i] + (kind[i] == 'L' ? "->" + tickAfter[i] : "") + " counter " + counter[i] + " v " + Integer.toHexString(v0[i]) + ","
         + Integer.toHexString(v1[i]) + "," + Integer.toHexString(v2[i]) + "," + Integer.toHexString(v3[i]);
      if (kind[i] != 'L') {
         s += " entry " + entry[i];
      }
      if (dirty[i] >= 0) {
         s += dirty[i] == 1 ? " dirty-unreadable" : " not-dirty";
      }
      if (caller[i] != null) {
         s += " by " + caller[i];
      }
      return s;
   }

   private static void log(String s) {
      if (logged++ < 60) {
         Log.info(s);
      }
   }

   /** For the bake record line. */
   static String totals() {
      if (!ON) {
         return "";
      }
      StringBuilder sb = new StringBuilder(" trace: frames=" + tracedFrames + " events=" + events + " explained=" + explained + " recAfter=" + recAfter
         + " otherAfter=" + otherAfter + " rerunRefresh=" + rerunRefresh + " noRefresh=" + noRefresh + " noRecording=" + noRecording);
      callers.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue().sum(), a.getValue().sum())).limit(6)
         .forEach(e -> sb.append(" [").append(e.getKey()).append("]=").append(e.getValue().sum()));
      return sb.toString();
   }
}
