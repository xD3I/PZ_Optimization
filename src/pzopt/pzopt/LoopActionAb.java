package pzopt;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import zombie.ZomboidFileSystem;

/**
 * Per-action A/B of the loop items inside one run (loop pass, 2026-12-18, {@code devLoopActionKeys}). The bursts of rounds
 * 8 to 10 (crafting window, right click, world map, text wrap, inventory weight, a character's model) happen once per click
 * and vanish in a mean frame time; the time-based alternation of {@code devGtAlternate} cannot tell which half a click fell
 * into either. The harness Lua script {@code ui_script=loopab} ({@code pzopt_harness_loopab.lua}) repeats each action and
 * asks for the action's items off or on between repetitions ({@link #request}); the items listed in
 * {@code devLoopActionKeys} follow that state instead of their constant ({@link LoopAb}), from the next frame start on
 * ({@link #frame}, Pacing.stepStart), so no frame mixes both paths. Items not listed keep their constant.
 *
 * <p>Every repetition is a row of {@code Zomboid/pzopt-loopab.out} (copied into the run folder; {@code harness/loopab.py}):
 * {@code epoch_ms action rep state us frame_us gt_cpu_us}. A call row ({@link #call}) is the action's Lua call in
 * microseconds, with the wall time and the game thread's CPU time of the frame that held it (written at the next frame
 * start). A hold row ({@link #hold}) is one whole frame while the action's window stays open: {@code us} = {@code frame_us}
 * = the frame's wall time. {@code state} is what the script asked for: {@code on}, {@code off}, {@code warm} (the first
 * repetition, items on, left out of the comparison) or {@code fixed} (no devLoopActionKeys: the run's own constants, for
 * the two-run comparisons of things that happen once).
 *
 * <p>Threads: {@link #off} is read by any thread that asks LoopAb.on (game thread, render thread for the map items, loader
 * threads); it is one array published in one volatile write and never changed after. Everything else is the game thread's
 * (the Lua calls and Pacing.stepStart).
 */
public final class LoopActionAb {
   private LoopActionAb() {
   }

   /** The rig is configured: Pacing.stepStart calls {@link #frame}. */
   public static final boolean ON = !Config.DEV_LOOP_ACTION_KEYS.isEmpty();

   /** The listed items that are off this frame (bits as LoopAb's words); a new array per change, never written after. */
   static volatile long[] off = new long[LoopAb.ACT.length];

   private static long[] pending; // game thread: the state asked for, applied at the next frame start
   private static long frames, requestedAt = -1L; // game thread
   private static long frameStartNs, frameStartCpu; // game thread
   private static int holdFrames; // game thread: hold rows still to write
   private static String holdAction = "", holdState = "";
   private static int holdRep;
   private static final ArrayList<String> CALLS = new ArrayList<>(); // game thread: call rows waiting for their frame's times
   private static BufferedWriter out;
   private static boolean failed;
   private static long lastFlushMs;
   private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();

   /** The items the rig may switch, as a comma list ("" when devLoopActionKeys is unset). */
   public static String keys() {
      return ON ? LoopAb.names(LoopAb.ACT) : "";
   }

   /**
    * Lua (game thread): the items {@code ids} ("B1097,B1087", "all" = every listed one) on or off from the next frame start;
    * the other listed items on. Returns "" or why not (an id that is not listed in devLoopActionKeys, or not on in loops=).
    */
   public static String request(String ids, boolean on) {
      if (!ON) {
         return "devLoopActionKeys is not set";
      }
      long[] want = "all".equalsIgnoreCase(ids.trim()) ? LoopAb.ACT.clone() : LoopAb.parse(ids);
      StringBuilder why = new StringBuilder();
      for (int w = 0; w < want.length; w++) {
         long notListed = want[w] & ~LoopAb.ACT[w];
         for (int b = 0; b < 64; b++) {
            if ((notListed & 1L << b) != 0L) {
               why.append(why.isEmpty() ? "not in devLoopActionKeys: " : ",").append(LoopAb.name(w * 64 + b));
            } else if ((want[w] & 1L << b) != 0L && !LoopAb.inLoops(w * 64 + b)) {
               why.append(why.isEmpty() ? "not on in loops (switching does nothing): " : ",").append(LoopAb.name(w * 64 + b));
            }
         }
         want[w] &= LoopAb.ACT[w];
      }
      long[] offNow = new long[want.length];
      if (!on) {
         System.arraycopy(want, 0, offNow, 0, want.length);
      }
      pending = offNow;
      requestedAt = frames;
      return why.toString();
   }

   /** Lua: the state asked for last is in force in this frame (a frame start has passed since the request). */
   public static boolean ready() {
      return pending == null && frames > requestedAt;
   }

   /** Lua: one timed call of an action; written at the next frame start with that frame's wall and game-thread CPU time. */
   public static void call(String action, int rep, String state, double us) {
      used = true;
      CALLS.add(clean(action) + ' ' + rep + ' ' + clean(state) + ' ' + Math.round(us));
   }

   /** Lua: the next {@code n} whole frames are rows of {@code action} (its window stays open meanwhile). */
   public static void hold(String action, int rep, String state, int n) {
      used = true;
      holdAction = clean(action);
      holdRep = rep;
      holdState = clean(state);
      holdFrames = Math.max(0, n);
      holdSkip = true; // the frame that asked is not whole: its row is dropped
   }

   /** Lua: hold rows are still being written. */
   public static boolean holding() {
      return holdFrames > 0;
   }

   private static String clean(String s) {
      return s == null || s.isBlank() ? "-" : s.trim().replace(' ', '_');
   }

   /** Pacing.stepStart (game thread): rows of the frame that just ended, then the state asked for. */
   public static void frame() {
      long now = System.nanoTime();
      long cpu = THREADS.getCurrentThreadCpuTime();
      if (frameStartNs == 0L && !CALLS.isEmpty()) { // the first frame() of a run without devLoopActionKeys: that frame's times are unknown
         long ms = System.currentTimeMillis();
         for (int i = 0; i < CALLS.size(); i++) {
            line(ms + " " + CALLS.get(i) + " -1 -1");
         }
         CALLS.clear();
      }
      if (frameStartNs != 0L && (!CALLS.isEmpty() || holdFrames > 0)) {
         long wallUs = (now - frameStartNs) / 1000L, cpuUs = (cpu - frameStartCpu) / 1000L;
         long ms = System.currentTimeMillis();
         for (int i = 0; i < CALLS.size(); i++) {
            line(ms + " " + CALLS.get(i) + ' ' + wallUs + ' ' + cpuUs);
         }
         CALLS.clear();
         if (holdFrames > 0) {
            if (holdSkip) {
               holdSkip = false;
            } else {
               holdFrames--;
               line(ms + " " + holdAction + ' ' + holdRep + ' ' + holdState + ' ' + wallUs + ' ' + wallUs + ' ' + cpuUs);
            }
         }
         if (ms - lastFlushMs > 1000L) {
            lastFlushMs = ms;
            flush();
         }
      }
      frameStartNs = now;
      frameStartCpu = cpu;
      frames++;
      long[] p = pending;
      if (p != null) {
         pending = null;
         off = p; // one volatile write of a finished array
      }
   }

   private static boolean holdSkip; // game thread

   /** A Lua call came (game thread): Pacing.stepStart calls {@link #frame} from now on also without devLoopActionKeys (state "fixed"). */
   public static boolean used;

   private static void line(String row) {
      if (failed) {
         return;
      }
      try {
         if (out == null) {
            File f = new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt-loopab.out");
            out = new BufferedWriter(new FileWriter(f, false), 1 << 16);
            out.write("# pzopt loop action A/B (devLoopActionKeys=" + Config.DEV_LOOP_ACTION_KEYS + ", loops=" + Config.LOOPS
               + "): epoch_ms action rep state(on|off|warm|fixed) us frame_us gt_cpu_us\n");
         }
         out.write(row);
         out.write('\n');
      } catch (Throwable t) {
         failed = true;
         Log.warn("loop action A/B: " + t);
      }
   }

   private static void flush() {
      try {
         if (out != null) {
            out.flush();
         }
      } catch (Throwable t) {
         failed = true;
         Log.warn("loop action A/B: " + t);
      }
   }

   /** Lua, end of the script: everything on disk. */
   public static void done() {
      flush();
   }
}
