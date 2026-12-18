package zombie.core.random;

import java.util.Random;
import org.uncommons.maths.random.CellularAutomatonRNG;
import org.uncommons.maths.random.SeedException;

public abstract class RandAbstract implements RandInterface {
   private int id;
   protected Random rand;

   protected RandAbstract() {
   }

   protected static Random newCellularAutomatonRandom() {
      try {
         return new CellularAutomatonRNG(new PZSeedGenerator());
      } catch (SeedException e) {
         throw new IllegalStateException("Could not seed the random number generator", e);
      }
   }

   protected int Next(int max, Random randomizer) {
      if (max <= 0) {
         return 0;
      }

      this.id++;
      if (this.id >= 10000) {
         this.id = 0;
      }

      return randomizer.nextInt(max);
   }

   protected long Next(long max, Random randomizer) {
      return this.Next((int)max, randomizer);
   }

   protected int Next(int min, int max, Random randomizer) {
      if (max == min) {
         return min;
      }

      if (min > max) {
         int temp = min;
         min = max;
         max = temp;
      }

      this.id++;
      if (this.id >= 10000) {
         this.id = 0;
      }

      int n = randomizer.nextInt(max - min);
      return n + min;
   }

   protected long Next(long min, long max, Random randomizer) {
      if (max == min) {
         return min;
      }

      if (min > max) {
         long temp = min;
         min = max;
         max = temp;
      }

      this.id++;
      if (this.id >= 10000) {
         this.id = 0;
      }

      int n = randomizer.nextInt((int)(max - min));
      return n + min;
   }

   protected float Next(float min, float max, Random randomizer) {
      if (max == min) {
         return min;
      }

      if (min > max) {
         float temp = min;
         min = max;
         max = temp;
      }

      this.id++;
      if (this.id >= 10000) {
         this.id = 0;
      }

      return min + randomizer.nextFloat() * (max - min);
   }

   public int Next(int max) {
      return this.Next(max, this.rand);
   }

   public long Next(long max) {
      return this.Next(max, this.rand);
   }

   public int Next(int min, int max) {
      return this.Next(min, max, this.rand);
   }

   public long Next(long min, long max) {
      return this.Next(min, max, this.rand);
   }

   public float Next(float min, float max) {
      return this.Next(min, max, this.rand);
   }

   /** pzopt: B430, without the call counter no code reads; a number drawn twice differs, so only the random test compares this one. */
   private int pzoptBr430_Next(int max, Random randomizer) { // pzopt
      return max <= 0 ? 0 : randomizer.nextInt(max);
   }

   /** pzopt: B430, without the call counter no code reads; a number drawn twice differs, so only the random test compares this one. */
   private int pzoptBr430_Next(int min, int max, Random randomizer) { // pzopt
      if (max == min) {
         return min;
      }
      if (min > max) {
         int temp = min;
         min = max;
         max = temp;
      }
      return randomizer.nextInt(max - min) + min;
   }

   /** pzopt: B430, without the call counter no code reads; a number drawn twice differs, so only the random test compares this one. */
   private long pzoptBr430_Next(long min, long max, Random randomizer) { // pzopt
      if (max == min) {
         return min;
      }
      if (min > max) {
         long temp = min;
         min = max;
         max = temp;
      }
      return randomizer.nextInt((int)(max - min)) + min;
   }

   /** pzopt: B430, without the call counter no code reads; a number drawn twice differs, so only the random test compares this one. */
   private float pzoptBr430_Next(float min, float max, Random randomizer) { // pzopt
      if (max == min) {
         return min;
      }
      if (min > max) {
         float temp = min;
         min = max;
         max = temp;
      }
      return min + randomizer.nextFloat() * (max - min);
   }

}
