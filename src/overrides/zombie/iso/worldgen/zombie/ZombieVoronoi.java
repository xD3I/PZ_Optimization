package zombie.iso.worldgen.zombie;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import se.krka.kahlua.vm.KahluaTable;
import zombie.SandboxOptions;
import zombie.Lua.LuaManager;
import zombie.iso.worldgen.utils.CellCoord;

public class ZombieVoronoi {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.iso.worldgen.zombie.ZombieVoronoi"); // pzopt
   }

   private final long seed;
   private final int numberPoints;
   private final ClosestSelection closestPoint;
   private final double scale;
   private final double cutoff;
   public final Map<CellCoord, double[]> cellCache = new HashMap<>();

   public static List<ZombieVoronoi> getVoronois(long seed) {
      ZombieVoronoiReader reader = new ZombieVoronoiReader();
      KahluaTable voronoi = (KahluaTable)LuaManager.env.rawget("zombie_voronoi");
      List<ZombieVoronoiEntry> entries = reader.getEntries(voronoi);
      List<ZombieVoronoi> voronois = new ArrayList<>();

      for (int i = 0; i < entries.size(); i++) {
         voronois.add(new ZombieVoronoi(seed + i, entries.get(i)));
      }

      return voronois;
   }

   private ZombieVoronoi(long seed, ZombieVoronoiEntry entry) {
      this(seed, entry.numberPoints(), entry.closestPoint(), entry.scale(), entry.cutoff());
   }

   public ZombieVoronoi(long seed, int numberPoints, ClosestSelection closestPoint, double scale, double cutoff) {
      this.seed = seed;
      this.numberPoints = numberPoints;
      this.closestPoint = closestPoint;
      this.scale = scale;
      this.cutoff = cutoff;
   }

   private double evaluateNoise(double x, double y, Random rng, List<Coord> points) {
      points.clear();
      int iX = (int)Math.floor(x);
      int iY = (int)Math.floor(y);

      for (int xOffset = -1; xOffset <= 1; xOffset++) {
         int secX = iX + xOffset;

         for (int yOffset = -1; yOffset <= 1; yOffset++) {
            int secY = iY + yOffset;
            int hash = HashUtil.hash2D(this.seed, secX, secY);
            rng.setSeed(hash);

            for (int i = 0; i < this.numberPoints; i++) {
               points.add(new Coord(rng.nextDouble() + secX, rng.nextDouble() + secY));
            }
         }
      }

      return this.closestPoint.getClosest(x, y, points);
   }

   /** pzopt: loops=D19, the noise of a cell: the nine sectors' points drawn once per sector, the two nearest found in one pass. */
   private double[] pzoptCell(int wx, int wy) { // pzopt: loops=D19
      double[] noise = new double[1024]; // pzopt: loops=D19
      HashMap<CellCoord, double[]> sectors = new HashMap<>(); // pzopt: loops=D19
      Random rng = new Random(); // pzopt: loops=D19
      ClosestSelectionType type = (ClosestSelectionType)this.closestPoint; // pzopt: loops=D19
      double[] pts = null; // pzopt: loops=D19
      int lastX = 0, lastY = 0; // pzopt: loops=D19
      for (int cx = 0; cx < 32; cx++) { // pzopt: loops=D19
         double x = (cx + wx * 32) / this.scale; // pzopt: loops=D19
         int iX = (int)Math.floor(x); // pzopt: loops=D19
         for (int cy = 0; cy < 32; cy++) { // pzopt: loops=D19
            double y = (cy + wy * 32) / this.scale; // pzopt: loops=D19
            int iY = (int)Math.floor(y); // pzopt: loops=D19
            if (pts == null || iX != lastX || iY != lastY) { // pzopt: loops=D19
               lastX = iX; // pzopt: loops=D19
               lastY = iY; // pzopt: loops=D19
               CellCoord key = new CellCoord(iX, iY); // pzopt: loops=D19
               pts = sectors.get(key); // pzopt: loops=D19
               if (pts == null) sectors.put(key, pts = this.pzoptPoints(iX, iY, rng)); // pzopt: loops=D19
            } // pzopt: loops=D19
            double first = Double.POSITIVE_INFINITY, second = Double.POSITIVE_INFINITY; // pzopt: loops=D19
            for (int i = 0; i < pts.length; i += 2) { // pzopt: loops=D19
               double d = (x - pts[i]) * (x - pts[i]) + (y - pts[i + 1]) * (y - pts[i + 1]); // pzopt: loops=D19
               if (d < first) { // pzopt: loops=D19
                  second = first; // pzopt: loops=D19
                  first = d; // pzopt: loops=D19
               } else if (d < second) { // pzopt: loops=D19
                  second = d; // pzopt: loops=D19
               } // pzopt: loops=D19
            } // pzopt: loops=D19
            noise[cx + cy * 32] = type == ClosestSelectionType.FIRST ? first : type == ClosestSelectionType.SECOND ? second : second - first; // pzopt: loops=D19
         } // pzopt: loops=D19
      } // pzopt: loops=D19
      if (pzopt.LoopCheck.ON) { // pzopt: loops=D19
         List<Coord> points = new ArrayList<>(); // pzopt: loops=D19
         for (int cx = 0; cx < 32; cx++) { // pzopt: loops=D19
            for (int cy = 0; cy < 32; cy++) { // pzopt: loops=D19
               pzopt.LoopCheck.count(pzopt.LoopAb.I_D19, noise[cx + cy * 32] == this.evaluateNoise((cx + wx * 32) / this.scale, (cy + wy * 32) / this.scale, rng, points)); // pzopt: loops=D19
            } // pzopt: loops=D19
         } // pzopt: loops=D19
      } // pzopt: loops=D19
      return noise; // pzopt: loops=D19
   } // pzopt: loops=D19

   /** pzopt: loops=D19, the points of the 3 x 3 sectors around one, in the game's order. */
   private double[] pzoptPoints(int iX, int iY, Random rng) { // pzopt: loops=D19
      double[] pts = new double[18 * this.numberPoints]; // pzopt: loops=D19
      int n = 0; // pzopt: loops=D19
      for (int xOffset = -1; xOffset <= 1; xOffset++) { // pzopt: loops=D19
         int secX = iX + xOffset; // pzopt: loops=D19
         for (int yOffset = -1; yOffset <= 1; yOffset++) { // pzopt: loops=D19
            int secY = iY + yOffset; // pzopt: loops=D19
            rng.setSeed(HashUtil.hash2D(this.seed, secX, secY)); // pzopt: loops=D19
            for (int i = 0; i < this.numberPoints; i++) { // pzopt: loops=D19
               pts[n++] = rng.nextDouble() + secX; // pzopt: loops=D19
               pts[n++] = rng.nextDouble() + secY; // pzopt: loops=D19
            } // pzopt: loops=D19
         } // pzopt: loops=D19
      } // pzopt: loops=D19
      return pts; // pzopt: loops=D19
   } // pzopt: loops=D19

   public double[] evaluateCellNoise(int wx, int wy) {
      synchronized (this.cellCache) {
         if (this.cellCache.containsKey(new CellCoord(wx, wy))) {
            return this.cellCache.get(new CellCoord(wx, wy));
         }
      }

      boolean pzoptDone = pzopt.LoopAb.on(pzopt.LoopAb.I_D19) && this.closestPoint instanceof ClosestSelectionType && this.numberPoints > 0; // pzopt: loops=D19
      double[] chunkNoise = pzoptDone ? this.pzoptCell(wx, wy) : new double[1024]; // pzopt: loops=D19
      List<Coord> points = new ArrayList<>();
      Random rng = new Random();

      for (int x = 0; x < 32 && !pzoptDone; x++) { // pzopt: loops=D19
         for (int y = 0; y < 32; y++) {
            chunkNoise[x + y * 32] = this.evaluateNoise((x + wx * 32) / this.scale, (y + wy * 32) / this.scale, rng, points);
         }
      }

      synchronized (this.cellCache) {
         this.cellCache.put(new CellCoord(wx, wy), chunkNoise);
         return chunkNoise;
      }
   }

   public double[] evaluateCellCutoff(int wx, int wy) {
      double cutoff1 = SandboxOptions.instance.zombieVoronoiNoise.getValue() ? this.cutoff : 0.0;
      return this.evaluateCellCutoff(wx, wy, cutoff1);
   }

   public double[] evaluateCellCutoff(int wx, int wy, double cutoff) {
      double[] noise = this.evaluateCellNoise(wx, wy);
      return Arrays.stream(noise).map(x -> x < cutoff ? 0.0 : 1.0).toArray();
   }

   public void releaseCell(int cellX, int cellY) {
      synchronized (this.cellCache) {
         double[] var4 = this.cellCache.remove(new CellCoord(cellX, cellY));
      }
   }
}
