package pzopt;

import java.util.Arrays;
import zombie.iso.worldgen.WorldGenSimplexGenerator;
import zombie.iso.worldgen.biomes.BiomeNoise;

/**
 * genNoiseMemo (mc-gen, Fast Noise's "precalculated and cached data"): the biome noise of a square computed once.
 *
 * Stock {@code WorldGenChunk.getBiome} / {@code getMapBiome} evaluate seven 3D simplex noises (six BiomeNoise layers
 * and the selector) on every call, and the authored-map path calls {@code getMapBiome} for the same square up to about
 * seven times (lookup biome, ore biome, once per feature type and again after a pending feature), while the 2x2
 * generation block around a first-visit chunk is generated again for each of its chunks. Both values are pure
 * functions of the generator (seed) and the square: here they are kept per 16x16 generation block (the block of
 * {@code LoadBrandNew}), {@link #BLOCKS} blocks per thread, least recently used out. A miss calls the generator's own
 * methods with the same arguments, so the values are the stock doubles bit for bit.
 */
public final class GenNoise {
   public static final int BLOCKS = 32;

   private static final ThreadLocal<GenNoise> TL = ThreadLocal.withInitial(GenNoise::new);

   public static GenNoise get() {
      return TL.get();
   }

   private final long[] keys = new long[BLOCKS];
   private final long[] used = new long[BLOCKS];
   private final BiomeNoise[][] noise = new BiomeNoise[BLOCKS][256];
   private final double[][] sel = new double[BLOCKS][256];
   private final boolean[][] selSet = new boolean[BLOCKS][256];
   private WorldGenSimplexGenerator owner;
   private int last = -1;
   private long clock;
   public long hits;
   public long misses;

   GenNoise() {
      Arrays.fill(this.keys, Long.MIN_VALUE);
   }

   /** The key of the 16x16 generation block holding square (x, y). */
   public static long blockKey(int x, int y) {
      return ((long)Math.floorDiv(x, 16) << 32) ^ (Math.floorDiv(y, 16) & 0xFFFFFFFFL);
   }

   private int slot(WorldGenSimplexGenerator gen, int x, int y) {
      if (gen != this.owner) {
         this.owner = gen;
         Arrays.fill(this.keys, Long.MIN_VALUE);
         this.last = -1;
      }
      long k = blockKey(x, y);
      if (this.last >= 0 && this.keys[this.last] == k) {
         return this.last;
      }
      int victim = 0;
      for (int i = 0; i < BLOCKS; i++) {
         if (this.keys[i] == k) {
            this.used[i] = ++this.clock;
            this.last = i;
            return i;
         }
         if (this.used[i] < this.used[victim]) {
            victim = i;
         }
      }
      this.keys[victim] = k;
      this.used[victim] = ++this.clock;
      Arrays.fill(this.noise[victim], null);
      Arrays.fill(this.selSet[victim], false);
      this.last = victim;
      if (GenGpu.on()) {
         double[] v = GenGpu.take(k, gen);
         if (v != null) {
            this.fillFromGpu(victim, v, gen, Math.floorDiv(x, 16) * 16, Math.floorDiv(y, 16) * 16);
         }
      }
      return victim;
   }

   /** genNoiseGpu: a whole block from the compute shader (7 doubles a square: six layers, raw selector noise). */
   private void fillFromGpu(int s, double[] v, WorldGenSimplexGenerator gen, int bx, int by) {
      boolean check = Config.DEV_GEN_GPU_CHECK;
      for (int sq = 0; sq < 256; sq++) {
         int o = sq * 7;
         BiomeNoise n = new BiomeNoise(v[o], v[o + 1], v[o + 2], v[o + 3], v[o + 4], v[o + 5]);
         double sel = v[o + 6]; // already the selector (GenGpu applies stock's (n + 1) / 2 to the GPU's raw noise)
         if (check) {
            int x = bx + (sq & 15);
            int y = by + (sq >> 4);
            BiomeNoise c = gen.noise(x, y);
            long before = GenGpu.chkDiffValues;
            GenGpu.check(n.landscape(), c.landscape());
            GenGpu.check(n.plant(), c.plant());
            GenGpu.check(n.bush(), c.bush());
            GenGpu.check(n.temperature(), c.temperature());
            GenGpu.check(n.hygrometry(), c.hygrometry());
            GenGpu.check(n.ore(), c.ore());
            GenGpu.check(sel, gen.selector(x, y));
            if (GenGpu.chkDiffValues != before) {
               GenGpu.chkDiffSquares++;
            }
         }
         this.noise[s][sq] = n;
         this.sel[s][sq] = sel;
         this.selSet[s][sq] = true;
      }
   }

   private static int local(int x, int y) {
      return (Math.floorMod(y, 16) << 4) | Math.floorMod(x, 16);
   }

   /** gen.noise(x, y), computed once per square. */
   public BiomeNoise noise(WorldGenSimplexGenerator gen, int x, int y) {
      int s = this.slot(gen, x, y);
      int i = local(x, y);
      BiomeNoise n = this.noise[s][i];
      if (n == null) {
         this.misses++;
         n = Gen.fastSimplex() ? GenParams.biomeNoise(gen, x, y) : gen.noise(x, y);
         this.noise[s][i] = n;
      } else {
         this.hits++;
      }
      return n;
   }

   /** gen.selector(x, y), computed once per square. */
   public double selector(WorldGenSimplexGenerator gen, int x, int y) {
      int s = this.slot(gen, x, y);
      int i = local(x, y);
      if (!this.selSet[s][i]) {
         this.sel[s][i] = Gen.fastSimplex() ? GenParams.selector(gen, x, y) : gen.selector(x, y);
         this.selSet[s][i] = true;
      }
      return this.sel[s][i];
   }
}
