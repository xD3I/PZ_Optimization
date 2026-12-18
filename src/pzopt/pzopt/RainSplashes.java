package pzopt;

import zombie.core.PerformanceSettings;
import zombie.iso.IsoCamera;
import zombie.iso.IsoChunkLevel;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.fboRenderChunk.FBORenderCutaways;
import zombie.iso.objects.RainManager;
import zombie.network.GameServer;

/**
 * Rain splash update without the game's RNG (Config key {@code rainSplashesFast}).
 *
 * <p>Stock {@code IsoChunkLevel.updateRainSplashes} asks {@code Rand.NextBool(n)} once per idle square of every
 * on-screen chunk level every frame (64 x ~90 levels = ~6k calls a frame through the CellularAutomatonRNG,
 * 2.6 % of a thunderstorm frame on the laptop) to start a splash with probability 1/n. Here the idle squares
 * are walked with geometric skipping: one draw of a local xorshift generator per splash start gives the number
 * of idle squares to skip, which is the same Bernoulli(1/n)-per-square process (the gaps between successes of
 * independent trials are geometric). The advance of running splashes, the flags and the render call are the
 * stock ones, so the splash sprites, their timing and their random positions look the same; only the random
 * stream differs, as it does between two stock runs.
 */
public final class RainSplashes {
   private static long seed = 0x9E3779B97F4A7C15L;
   private static int cachedN = -1;
   private static double cachedLog1mP;
   private static long starts;
   private static long levels;

   public static boolean enabled() {
      return Overrides.enabled() && Config.RAIN_SPLASHES_FAST;
   }

   private static long next() {
      long x = seed;
      x ^= x << 13;
      x ^= x >>> 7;
      x ^= x << 17;
      seed = x;
      return x;
   }

   /** Number of idle squares to skip before the next start, Geometric(p) with p = 1/n. */
   private static int skip(int n) {
      if (n <= 1) {
         return 0;
      }
      if (n != cachedN) {
         cachedN = n;
         cachedLog1mP = Math.log(1.0 - 1.0 / n);
      }
      double u = ((next() >>> 11) + 1.0) * 0x1.0p-53; // (0, 1]
      double k = Math.log(u) / cachedLog1mP;
      return k >= 1.0e9 ? Integer.MAX_VALUE : (int)k;
   }

   // ---- loops=L6: the live slots of a level as a bit mask (IsoChunkLevel.pzoptSplashLive, bit i = rainSplashFrame[i] >= 0) ----
   // The frame's inputs (raining, the divisor, the advance) are the same for every level and read once. A level's new starts
   // come from the same draws as before: the skip counts idle slots, so the slot of the next start is the skip-th clear bit,
   // and only the live slots are advanced. The slots, frames, flags and random numbers are those of the 64-slot loop.
   private static int inputsFrame = Integer.MIN_VALUE;
   private static boolean inputsRaining;
   private static int inputsN;
   private static float inputsAdvance;
   private static int tableN = -1;
   private static final double[] NONE_BELOW = new double[65]; // u below this: no start among i idle slots, no logarithm needed

   private static void readInputs() {
      inputsFrame = IsoCamera.frameState.frameCount;
      int cell = IsoWorld.instance.currentCell.getRainIntensity();
      inputsRaining = cell > 0 || RainManager.isRaining() && RainManager.rainIntensity > 0.0F;
      if (inputsRaining) {
         int intensity = cell != 0 ? cell : Math.min((int)Math.floor(RainManager.rainIntensity / 0.2F) + 1, 5);
         inputsN = chanceDivisor(intensity);
         inputsAdvance = 0.08F * (30.0F / (float)PerformanceSettings.getLockFPS());
      }
   }

   /** skip(n) for a slot range of {@code idle}: the same draw; a result past the range may come back as MAX_VALUE. */
   private static int skipWithin(int n, int idle) {
      if (n <= 1) {
         return 0;
      }
      if (n != tableN) {
         tableN = n;
         double log = Math.log(1.0 - 1.0 / n);
         for (int i = 0; i <= 64; i++) {
            NONE_BELOW[i] = Math.exp(i * log) * (1.0 - 1.0E-9); // a margin far above the rounding of log / exp: near the edge the logarithm decides
         }
      }
      double u = ((next() >>> 11) + 1.0) * 0x1.0p-53; // (0, 1], as in skip
      if (u < NONE_BELOW[idle]) {
         return Integer.MAX_VALUE;
      }
      if (n != cachedN) {
         cachedN = n;
         cachedLog1mP = Math.log(1.0 - 1.0 / n);
      }
      double k = Math.log(u) / cachedLog1mP;
      return k >= 1.0e9 ? Integer.MAX_VALUE : (int)k;
   }

   /** One frame of a level's 64 slots; returns the live mask after it. Package-private for the test. */
   static long step(float[] frames, byte[] flags, long live, int n, float advance) {
      long idle = ~live;
      int left = Long.bitCount(idle); // idle slots not passed yet
      int rank = 0; // of the next idle slot among them
      long now = live;
      int s = skipWithin(n, left);
      while (s < left) {
         rank += s;
         int slot = Long.numberOfTrailingZeros(Long.expand(1L << rank, idle));
         frames[slot] = 0.0F;
         flags[slot] = (byte)(flags[slot] | 2);
         now |= 1L << slot;
         starts++;
         rank++;
         left -= s + 1;
         s = skipWithin(n, left);
      }
      for (long m = live; m != 0L; m &= m - 1L) {
         int i = Long.numberOfTrailingZeros(m);
         float f = frames[i] + advance;
         if (f >= 1.0F) {
            frames[i] = -1.0F;
            now &= ~(1L << i);
         } else {
            frames[i] = f;
         }
      }
      return now;
   }

   /** The same frame by the 64-slot loop (the code of update below), for the test and devLoopCheck. */
   static void stepScan(float[] frames, byte[] flags, int n, float advance) {
      int skip = skip(n);
      for (int i = 0; i < frames.length; i++) {
         float f = frames[i];
         if (f < 0.0F) {
            if (skip == 0) {
               frames[i] = 0.0F;
               flags[i] = (byte)(flags[i] | 2);
               starts++;
               skip = skip(n);
            } else {
               skip--;
            }
         } else {
            f += advance;
            frames[i] = f >= 1.0F ? -1.0F : f;
         }
      }
   }

   static long liveOf(float[] frames) {
      long live = 0L;
      for (int i = 0; i < 64; i++) {
         if (frames[i] >= 0.0F) {
            live |= 1L << i;
         }
      }
      return live;
   }

   static long seed() {
      return seed;
   }

   static void seed(long s) {
      seed = s;
   }

   private static void updateLive(IsoChunkLevel lvl) {
      if (inputsFrame != IsoCamera.frameState.frameCount) {
         readInputs();
      }
      if (inputsRaining) {
         lvl.raining = true;
         if (IsoCamera.frameState.paused) {
            return;
         }
         levels++;
         if (LoopCheck.ON) {
            float[] f = lvl.rainSplashFrame.clone();
            byte[] b = lvl.rainFlags.clone();
            long from = seed, st = starts;
            boolean live = liveOf(f) == lvl.pzoptSplashLive;
            stepScan(f, b, inputsN, inputsAdvance);
            long after = seed;
            seed = from;
            starts = st;
            lvl.pzoptSplashLive = step(lvl.rainSplashFrame, lvl.rainFlags, lvl.pzoptSplashLive, inputsN, inputsAdvance);
            LoopCheck.count(LoopAb.I_L6, live && seed == after && java.util.Arrays.equals(f, lvl.rainSplashFrame) && java.util.Arrays.equals(b, lvl.rainFlags));
            return;
         }
         lvl.pzoptSplashLive = step(lvl.rainSplashFrame, lvl.rainFlags, lvl.pzoptSplashLive, inputsN, inputsAdvance);
      } else if (lvl.raining) {
         lvl.raining = false;
         java.util.Arrays.fill(lvl.rainSplashFrame, -1.0F);
         lvl.pzoptSplashLive = 0L;
      }
   }

   /** The stock chance divisor for one square and frame: AdjustForFramerate((5 / intensity) * 100). */
   private static int chanceDivisor(int intensity) {
      int chance = (int)(5.0F / (float)intensity) * 100;
      return GameServer.server ? (int)((float)chance * 0.33333334F) : (int)((float)chance * ((float)PerformanceSettings.getLockFPS() / 30.0F));
   }

   /** Stock IsoChunkLevel.updateRainSplashes with the per-square RNG replaced by geometric skipping. */
   public static void update(IsoChunkLevel lvl) {
      if (lvl.rainSplashFrameNum == IsoCamera.frameState.frameCount) {
         return;
      }
      lvl.rainSplashFrameNum = IsoCamera.frameState.frameCount;
      if (LoopAb.on(LoopAb.I_L6)) {
         updateLive(lvl);
         return;
      }
      boolean raining = IsoWorld.instance.currentCell.getRainIntensity() > 0 || RainManager.isRaining() && RainManager.rainIntensity > 0.0F;
      float[] frames = lvl.rainSplashFrame;
      byte[] flags = lvl.rainFlags;
      if (raining) {
         lvl.raining = true;
         if (IsoCamera.frameState.paused) {
            return;
         }
         levels++;
         int intensity = IsoWorld.instance.currentCell.getRainIntensity();
         if (intensity == 0) {
            intensity = Math.min((int)Math.floor(RainManager.rainIntensity / 0.2F) + 1, 5);
         }
         int n = chanceDivisor(intensity);
         float advance = 0.08F * (30.0F / (float)PerformanceSettings.getLockFPS());
         int skip = skip(n);
         for (int i = 0; i < frames.length; i++) {
            float f = frames[i];
            if (f < 0.0F) {
               if (skip == 0) {
                  frames[i] = 0.0F;
                  flags[i] = (byte)(flags[i] | 2);
                  starts++;
                  skip = skip(n);
               } else {
                  skip--;
               }
            } else {
               f += advance;
               frames[i] = f >= 1.0F ? -1.0F : f;
            }
         }
         if (LoopAb.L6) {
            lvl.pzoptSplashLive = liveOf(frames); // the off half of an alternating run keeps the mask
         }
      } else if (lvl.raining) {
         lvl.raining = false;
         java.util.Arrays.fill(frames, -1.0F);
         lvl.pzoptSplashLive = 0L;
      }
   }

   /** Stock IsoChunkLevel.renderRainSplashes (public fields only). */
   public static void render(IsoChunkLevel lvl, int playerIndex) {
      if (!lvl.raining) {
         return;
      }
      float[] frames = lvl.rainSplashFrame;
      byte[] flags = lvl.rainFlags;
      if (LoopAb.on(LoopAb.I_L6)) {
         renderLive(lvl, playerIndex, frames, flags);
         return;
      }
      FBORenderCutaways.ChunkLevelData cutawayLevel = lvl.getChunk().getCutawayDataForLevel(lvl.getLevel());
      for (int i = 0; i < frames.length; i++) {
         if (frames[i] < 0.0F) {
            continue;
         }
         IsoGridSquare square = lvl.getChunk().getGridSquare(i % 8, i / 8, lvl.getLevel());
         if (!cutawayLevel.shouldRenderSquare(playerIndex, square)) {
            continue;
         }
         square.renderRainSplash(playerIndex, square.getLightInfo(playerIndex), frames[i], (flags[i] & 2) != 0);
         flags[i] = (byte)(flags[i] & ~2);
      }
   }

   /** render over the live slots, in the same order; a slot's square is asked for only when its render flag is set. */
   private static void renderLive(IsoChunkLevel lvl, int playerIndex, float[] frames, byte[] flags) {
      long live = lvl.pzoptSplashLive;
      if (live == 0L) {
         return;
      }
      FBORenderCutaways.ChunkLevelData cutawayLevel = lvl.getChunk().getCutawayDataForLevel(lvl.getLevel());
      byte[] shown = cutawayLevel.squareFlags[playerIndex];
      for (; live != 0L; live &= live - 1L) {
         int i = Long.numberOfTrailingZeros(live);
         if ((shown[i] & 1) == 0) {
            continue;
         }
         IsoGridSquare square = lvl.getChunk().getGridSquare(i & 7, i >> 3, lvl.getLevel());
         if (!cutawayLevel.shouldRenderSquare(playerIndex, square)) {
            continue;
         }
         square.renderRainSplash(playerIndex, square.getLightInfo(playerIndex), frames[i], (flags[i] & 2) != 0);
         flags[i] = (byte)(flags[i] & ~2);
      }
   }

   public static String stats() {
      return "rain splashes: level updates=" + levels + " starts=" + starts;
   }
}
