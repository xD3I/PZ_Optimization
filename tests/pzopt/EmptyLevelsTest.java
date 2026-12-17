package pzopt;

import static pzopt.Check.check;

import java.lang.reflect.Field;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;

/** emptyLevelSkip: the level-pair bits, the ground pair left out, and the "holds nothing" question on real squares. */
public class EmptyLevelsTest {
   static sun.misc.Unsafe unsafe;
   static long objectsOffset;

   static IsoGridSquare square(boolean object) throws Exception {
      IsoGridSquare s = (IsoGridSquare)unsafe.allocateInstance(IsoGridSquare.class);
      java.util.ArrayList<IsoObject> l = new java.util.ArrayList<>(2);
      if (object) {
         l.add((IsoObject)unsafe.allocateInstance(IsoObject.class));
      }
      unsafe.putObject(s, objectsOffset, l);
      return s;
   }

   public static void main(String[] args) throws Exception {
      Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      f.setAccessible(true);
      unsafe = (sun.misc.Unsafe)f.get(null);
      Field obj = null;
      for (Field g : IsoGridSquare.class.getDeclaredFields()) {
         if (g.getName().equals("objects")) {
            obj = g;
         }
      }
      objectsOffset = unsafe.objectFieldOffset(obj);

      check(EmptyLevels.bit(2) == EmptyLevels.bit(3) && EmptyLevels.bit(2) != EmptyLevels.bit(4), "two levels share a texture");
      check(EmptyLevels.bit(-1) == EmptyLevels.bit(-2) && EmptyLevels.bit(-1) != EmptyLevels.bit(0), "basement pairs");
      long all = 0;
      for (int z = -32; z < 32; z += 2) {
         check((all & EmptyLevels.bit(z)) == 0, "level " + z + " has its own bit");
         all |= EmptyLevels.bit(z);
      }
      check(!EmptyLevels.candidate(0) && !EmptyLevels.candidate(1), "never the ground pair");
      check(EmptyLevels.candidate(2) && EmptyLevels.candidate(3) && EmptyLevels.candidate(-1) && EmptyLevels.candidate(-2), "upper and basement pairs");
      check(EmptyLevels.within(2.9F, 2, 3) && EmptyLevels.within(3.0F, 2, 3) && !EmptyLevels.within(1.99F, 2, 3) && !EmptyLevels.within(4.0F, 2, 3), "a splat's level");
      check(EmptyLevels.within(-0.5F, -2, -1) && !EmptyLevels.within(0.0F, -2, -1), "a basement splat");

      IsoGridSquare[] sq = new IsoGridSquare[64];
      check(EmptyLevels.empty(sq), "no squares at all");
      for (int i = 0; i < 64; i++) {
         sq[i] = square(false);
      }
      check(EmptyLevels.empty(sq), "64 squares of air");
      for (int at : new int[] {0, 31, 63}) {
         IsoGridSquare keep = sq[at];
         sq[at] = square(true);
         check(!EmptyLevels.empty(sq), "one object at " + at);
         sq[at] = keep;
      }

      // what the question costs for a pair of levels that is empty (the longest walk), on chunks spread over the heap
      IsoGridSquare[][] many = new IsoGridSquare[400][64];
      for (IsoGridSquare[] m : many) {
         for (int i = 0; i < 64; i++) {
            m[i] = square(false);
         }
      }
      int n = 0;
      long best = Long.MAX_VALUE;
      for (int round = 0; round < 400; round++) {
         long t = System.nanoTime();
         for (int c = 0; c < 400; c += 2) {
            n += EmptyLevels.empty(many[c]) && EmptyLevels.empty(many[c + 1]) ? 1 : 0;
         }
         best = Math.min(best, System.nanoTime() - t);
      }
      check(n == 400 * 200, "all empty");
      System.out.println("EmptyLevelsTest: an empty pair of levels is checked in " + best / 200 + " ns (best of 400 rounds, 200 pairs a round)");
   }
}
