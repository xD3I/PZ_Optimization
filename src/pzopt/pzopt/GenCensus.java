package pzopt;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import zombie.ZomboidFileSystem;

/**
 * devGenCensus / devGenCheck (mc-gen, 2026-12-05): where first-visit chunk generation spends its time.
 *
 * One row per {@code IsoChunk.LoadBrandNew} in {@code pzopt-gen.out} (tab-separated, ns unless named otherwise):
 * the map-data load of the 2x2 block, the generation (per chunk kind: authored map / procedural ground, the
 * cleanChunk passes), basements, the biome-noise calls and their sampled time, the memo's hits, and with devGenCheck
 * the stock generation of the same block and the number of squares / chunk fields that differ. A {@code #} summary
 * line at the end has the disk loads, foraging, and the game thread's blending / attachments / procedural-zombie work.
 * Generation runs on the World Streamer thread only (stock's own caches assume one generator thread); the game-thread
 * counters are written by the game thread and read racily at flush.
 */
public final class GenCensus {
   private GenCensus() {
   }

   public static final boolean ON = Config.DEV_GEN_CENSUS || Config.DEV_GEN_CHECK;
   /** One noise call in SAMPLE is timed (two nanoTime reads per timed call). */
   public static final int SAMPLE = 16;

   private static final long T0 = System.nanoTime();
   private static final ArrayList<String> rows = new ArrayList<>();
   private static boolean headerWritten;

   /** True while devGenCheck's stock reference generates: its work stays out of the row. */
   public static boolean suspended;

   // per-chunk accumulators (World Streamer thread)
   public static long mapNs;
   public static long randomNs;
   public static long cleanNs;
   public static int mapChunks;
   public static int randomChunks;
   public static long noiseCalls;
   private static long noiseTick;
   public static long noiseSampledNs;
   public static long noiseSampled;

   // totals
   public static long diskLoads;
   public static long diskNs;
   public static long forageLoads;
   public static long forageNs;
   public static long newChunks;
   public static long checkChunks;
   public static long checkDiffChunks;
   public static long checkDiffSquares;

   // game thread
   public static volatile long blendCalls;
   public static volatile long blendNs;
   public static volatile long blendMaxNs;
   public static volatile long attachCalls;
   public static volatile long attachDone;
   public static volatile long attachNs;
   public static volatile long attachMaxNs;
   public static volatile long zedSquares;
   public static volatile long zedNs;
   public static volatile long zedMaxNs;

   public static void beginChunk() {
      mapNs = randomNs = cleanNs = 0L;
      mapChunks = randomChunks = 0;
      noiseCalls = noiseSampledNs = noiseSampled = 0L;
   }

   /** nanoTime for one call in SAMPLE, else 0. */
   public static long noiseStart() {
      if (suspended) {
         return 0L;
      }
      noiseCalls++;
      return ++noiseTick % SAMPLE == 0 ? System.nanoTime() : 0L;
   }

   public static void noiseEnd(long t0) {
      noiseSampledNs += System.nanoTime() - t0;
      noiseSampled++;
   }

   public static void genChunk(boolean random, long genNs, long cleanNsOfChunk) {
      if (suspended) {
         return;
      }
      if (random) {
         randomChunks++;
         randomNs += genNs;
      } else {
         mapChunks++;
         mapNs += genNs;
         cleanNs += cleanNsOfChunk;
      }
   }

   private static final com.sun.management.ThreadMXBean MX = threadBean();

   private static com.sun.management.ThreadMXBean threadBean() {
      try {
         java.lang.management.ThreadMXBean b = java.lang.management.ManagementFactory.getThreadMXBean();
         return b instanceof com.sun.management.ThreadMXBean ? (com.sun.management.ThreadMXBean)b : null;
      } catch (Throwable t) {
         return null;
      }
   }

   /** Bytes this thread has allocated so far (T5 census), -1 when the JVM cannot say. */
   public static long allocNow() {
      return MX == null ? -1L : MX.getCurrentThreadAllocatedBytes();
   }

   public static synchronized void brandNew(int wx, int wy, int idx, long binNs, long genNs, long basementsNs, long totalNs,
         long checkStockNs, int checkOrder, int diffSquares, int diffChunk, long allocBin, long allocGen) {
      newChunks++;
      GenNoise m = Gen.memo() ? GenNoise.get() : null;
      long noiseEst = noiseSampled > 0 ? noiseSampledNs * noiseCalls / noiseSampled : 0L;
      rows.add((System.nanoTime() - T0) / 1_000_000L + "\t" + wx + "\t" + wy + "\t" + idx + "\t"
            + Gen.bits() + "\t" + binNs + "\t" + genNs + "\t"
            + mapChunks + "\t" + mapNs + "\t" + randomChunks + "\t" + randomNs + "\t" + cleanNs + "\t" + basementsNs + "\t"
            + noiseCalls + "\t" + noiseEst + "\t" + (m == null ? -1 : m.hits) + "\t" + (m == null ? -1 : m.misses) + "\t"
            + totalNs + "\t" + checkStockNs + "\t" + checkOrder + "\t" + diffSquares + "\t" + diffChunk + "\t" + allocBin + "\t" + allocGen);
      if (diffSquares >= 0) {
         checkChunks++;
         if (diffSquares > 0 || diffChunk > 0) {
            checkDiffChunks++;
            checkDiffSquares += diffSquares;
         }
      }
      if (rows.size() >= 256) {
         write(false);
      }
   }

   public static synchronized void diskLoad(long ns) {
      diskLoads++;
      diskNs += ns;
   }

   public static synchronized void forage(long ns) {
      forageLoads++;
      forageNs += ns;
   }

   public static void blend(long ns) {
      blendCalls++;
      blendNs += ns;
      if (ns > blendMaxNs) {
         blendMaxNs = ns;
      }
   }

   public static void attach(long ns, boolean done) {
      attachCalls++;
      if (done) {
         attachDone++;
      }
      attachNs += ns;
      if (ns > attachMaxNs) {
         attachMaxNs = ns;
      }
   }

   public static void zeds(int squares, long ns) {
      zedSquares += squares;
      zedNs += ns;
      if (ns > zedMaxNs) {
         zedMaxNs = ns;
      }
   }

   /** From Stats.flush (streamer stop, quit). */
   public static void flush() {
      if (ON) {
         write(true);
      }
   }

   private static synchronized void write(boolean summary) {
      if (ZomboidFileSystem.instance == null) {
         return;
      }
      File f = new File(ZomboidFileSystem.instance.getCacheDir(), "pzopt-gen.out");
      try (BufferedWriter w = new BufferedWriter(new FileWriter(f, true))) {
         if (!headerWritten) {
            w.write("tMs\twx\twy\tidx\tkeys\tbinNs\tgenNs\tmapChunks\tmapNs\trandomChunks\trandomNs\tcleanNs\tbasementsNs\t"
                  + "noiseCalls\tnoiseEstNs\tmemoHits\tmemoMisses\ttotalNs\tcheckStockNs\tcheckOrder\tdiffSquares\tdiffChunk\tallocBin\tallocGen\n");
            headerWritten = true;
         }
         for (String r : rows) {
            w.write(r);
            w.write('\n');
         }
         rows.clear();
         if (summary) {
            String s = "# t=" + (System.nanoTime() - T0) / 1_000_000L + "ms newChunks=" + newChunks + " diskLoads=" + diskLoads
                  + " diskNs=" + diskNs + " forageLoads=" + forageLoads + " forageNs=" + forageNs + " checkChunks=" + checkChunks
                  + " checkDiffChunks=" + checkDiffChunks + " checkDiffSquares=" + checkDiffSquares + " blendCalls=" + blendCalls
                  + " blendNs=" + blendNs + " blendMaxNs=" + blendMaxNs + " attachCalls=" + attachCalls + " attachDone="
                  + attachDone + " attachNs=" + attachNs + " attachMaxNs=" + attachMaxNs + " zedSquares=" + zedSquares
                  + " zedNs=" + zedNs + " zedMaxNs=" + zedMaxNs + (GenGpu.on() ? " " + GenGpu.summary() : "");
            w.write(s);
            w.write('\n');
            Log.info("gen census: " + s.substring(2));
         }
      } catch (IOException e) {
         Log.info("gen census: write failed: " + e);
      }
   }
}
