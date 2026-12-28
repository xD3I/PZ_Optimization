package pzopt;

import java.util.concurrent.atomic.LongAdder;
import zombie.iso.LightingJNI;

/**
 * {@code lightEngine=check}: the library and pzopt.JavaLight run side by side on the same calls; the game gets the library's answers, and every
 * answer it asks for is compared with the Java one. Sums go to the console every ten seconds. A lamp or torch the game changes while an update
 * runs can reach the two in different updates: such a difference lasts one update.
 */
final class LightCheck {
   private static final LongAdder squares = new LongAdder(), differ = new LongAdder(), dirtyAsked = new LongAdder(), dirtyMissed = new LongAdder(), dirtyExtra = new LongAdder(),
      chunkAsked = new LongAdder(), chunkMissed = new LongAdder(), chunkExtra = new LongAdder(), absent = new LongAdder(), repeats = new LongAdder(), stale = new LongAdder(), staleLamps = new LongAdder();
   /** Per square: what a game that listens to the Java engine's flags alone would hold now. */
   private static final java.util.concurrent.ConcurrentHashMap<Long, int[]> held = new java.util.concurrent.ConcurrentHashMap<>();
   private static final LongAdder[] field = new LongAdder[14];
   private static final ThreadLocal<int[]> scratch = ThreadLocal.withInitial(() -> new int[49]);
   private static long nativeNanos, javaNanos, updates, last = System.nanoTime();
   private static int shown, shownStale, shownLamps;

   static {
      for (int k = 0; k < field.length; k++) field[k] = new LongAdder();
   }

   static void update(long t, boolean global) {
      boolean idle = !LightingJNI.WaitingForMain(0);
      long a = System.nanoTime();
      LightingJNI.DoLightingUpdateNew(t, global, 0);
      long b = System.nanoTime();
      JavaLight.DoLightingUpdateNew(t, global);
      long c = System.nanoTime();
      if (idle && LightingJNI.WaitingForMain(0)) { nativeNanos += b - a; javaNanos += c - b; updates++; }
   }

   static boolean getSquareLighting(int p, int x, int y, int z, int[] to) {
      boolean got = LightingJNI.getSquareLighting(p, x, y, z, to, 0);
      if (!got) return false;
      if (!JavaLight.exists(p, x, y, z)) { absent.increment(); return true; }
      int[] mine = scratch.get();
      boolean flagged = JavaLight.getSquareDirty(p, x, y, z);
      JavaLight.getSquareLighting(p, x, y, z, mine);
      int used = 14 + 6 * mine[13];
      long key = ((long)p << 62) ^ ((long)z << 48) ^ ((long)x << 24) ^ y;
      if (flagged) held.put(key, java.util.Arrays.copyOf(mine, used));
      else { // the library flagged a square the Java engine did not: the values must be the ones handed over last
         int[] had = held.get(key);
         if (had != null && java.util.Arrays.equals(had, 0, had.length, mine, 0, used)) repeats.increment();
         else {
            int at = -1;
            if (had != null) { // values 0..12 are what is drawn (sight, darkness, colours); from 13 on it is the list of lamps and torches
               at = java.util.Arrays.mismatch(had, 0, Math.min(had.length, 13), mine, 0, 13);
               if (at < 0) at = 13;
            }
            if (at == 13) {
               staleLamps.increment();
               if (shownLamps++ < 8) Log.info("[pzopt] light check: square " + x + "," + y + "," + (z - 32) + " other lamps without a flag: " + lamps(had) + " then " + lamps(mine));
            } else {
               stale.increment();
               if (shownStale++ < 20) Log.warn("[pzopt] light check: square " + x + "," + y + "," + (z - 32) + " changed without a flag" + (had == null ? " (never read)" : ", value " + at + ": " + Integer.toHexString(had[at]) + " then " + Integer.toHexString(mine[at])));
            }
         }
      }
      squares.increment();
      int bad = -1;
      for (int k = 0, n = 14 + 6 * Math.min(5, to[13]); k < n; k++) if (to[k] != mine[k]) { bad = k; field[Math.min(k, 13)].increment(); }
      if (bad >= 0) {
         differ.increment();
         if (shown++ < 20) Log.warn("[pzopt] light check: update " + JavaLight.stateUpdateCounter(p) + ", square " + x + "," + y + "," + (z - 32) + " value " + bad + ": library " + Integer.toHexString(to[bad]) + ", java " + Integer.toHexString(mine[bad]) + (bad < 13 ? "" : "; lamps, library " + lamps(to) + ", java " + lamps(mine)));
      }
      return true;
   }

   /** The lamps and torches of a square: id@x,y,z radius rgb. */
   private static String lamps(int[] v) {
      StringBuilder sb = new StringBuilder("[");
      for (int k = 0, a = 14; k < v[13] && k < 5; k++, a += 6) sb.append(k == 0 ? "" : "; ").append(v[a]).append('@').append(v[a + 1]).append(',').append(v[a + 2]).append(',').append(v[a + 3] - 32).append(" r").append(v[a + 4]).append(' ').append(Integer.toHexString(v[a + 5]));
      return sb.append(']').toString();
   }

   static boolean getSquareDirty(int p, int x, int y, int z) {
      boolean d = LightingJNI.getSquareDirty(p, x, y, z, 0);
      if (JavaLight.exists(p, x, y, z)) {
         dirtyAsked.increment();
         boolean mine = JavaLight.getSquareDirty(p, x, y, z);
         if (d && !mine) dirtyMissed.increment();
         if (mine && !d) dirtyExtra.increment();
      }
      return d;
   }

   static boolean getChunkDirty(int p, int wx, int wy, int z) {
      boolean d = LightingJNI.getChunkDirty(p, wx, wy, z, 0), mine = JavaLight.getChunkDirty(p, wx, wy, z);
      chunkAsked.increment();
      if (d && !mine) chunkMissed.increment();
      if (mine && !d) chunkExtra.increment();
      return d;
   }

   static void swapped() {
      long now = System.nanoTime();
      if (now - last < 10_000_000_000L || updates == 0) return;
      last = now;
      StringBuilder sb = new StringBuilder("[pzopt] light check: ");
      sb.append(updates).append(" updates, library ").append(String.format(java.util.Locale.ROOT, "%.2f ms, java %.2f ms; ", nativeNanos / 1e6 / updates, javaNanos / 1e6 / updates));
      sb.append(squares).append(" squares read, ").append(differ).append(" differ, ").append(absent).append(" read where no square is; read without a Java flag: ").append(repeats).append(" unchanged, ").append(staleLamps).append(" other lamps only, ").append(stale).append(" changed; changed flags asked ").append(dirtyAsked).append(", missing ").append(dirtyMissed)
         .append(", extra ").append(dirtyExtra).append("; chunk flags asked ").append(chunkAsked).append(", missing ").append(chunkMissed).append(", extra ").append(chunkExtra);
      if (differ.sum() > 0) sb.append("; by value ").append(java.util.Arrays.toString(field));
      Log.info(sb.toString());
   }
}
