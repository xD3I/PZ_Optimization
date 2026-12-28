package pzopt;

import static pzopt.Check.check;

import zombie.iso.IsoChunk;

/**
 * rebakeSettleMs (pzopt.BakeScheduler.settle): a level whose only dirt comes from its neighbours waits the settle time and
 * is then baked in a batch; every other class bakes as before; strong light waits only on a level that just arrived.
 */
public class RebakeSettleTest {
   static { System.setProperty("pzopt.rebakeSettleMs", "40"); }

   public static void main(String[] args) throws Exception {
      java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
      uf.setAccessible(true);
      sun.misc.Unsafe unsafe = (sun.misc.Unsafe)uf.get(null);
      check(BakeScheduler.SETTLE, "the key is on");
      IsoChunk[] c = new IsoChunk[8];
      for (int i = 0; i < c.length; i++) {
         c[i] = (IsoChunk)unsafe.allocateInstance(IsoChunk.class);
      }
      BakeScheduler s = BakeScheduler.get(0);
      s.begin(1);
      check(!s.settle(c[0], 0, 0, BakeScheduler.MUST, false, 1), "an object change is not held");
      check(!s.settle(c[0], 0, 0, BakeScheduler.ARRIVAL, false, 1), "a first bake is not held");
      check(!s.settle(c[0], 0, 0, BakeScheduler.CUTAWAY, false, 1), "a cutaway is not held");
      check(!s.settle(c[0], 0, 0, BakeScheduler.REDRAW, false, 1), "dirt beyond the neighbours' is not held");
      check(!s.settle(c[1], 0, 0, BakeScheduler.STRONG, true, 1), "strong light on a level that has been there is not held");
      check(s.settle(c[0], 0, 0, BakeScheduler.STRONG, true, 1), "strong light on a level that just arrived waits");
      for (int i = 2; i < 8; i++) {
         check(s.settle(c[i], 0, 0, BakeScheduler.REDRAW, true, i), "a neighbour's redraw waits");
      }
      s.plan(8);
      for (int i = 0; i < 8; i++) {
         check(!s.granted(c[i], 0), "nothing held is baked");
      }

      // over the settle time: a batch, not all of them, and every one within a few plans
      Thread.sleep(50);
      boolean[] done = new boolean[8];
      int left = 6, most = 0, plans = 0;
      for (int f = 2; left > 0 && f < 400; f++) {
         s.begin(f);
         for (int i = 2; i < 8; i++) {
            if (!done[i]) {
               check(s.settle(c[i], 0, 0, BakeScheduler.REDRAW, true, i), "held or offered as settled");
            }
         }
         s.plan(8);
         int n = 0;
         for (int i = 2; i < 8; i++) {
            if (!done[i] && s.granted(c[i], 0)) {
               done[i] = true;
               s.baked(c[i], 0);
               n++;
            }
         }
         left -= n;
         most = Math.max(most, n);
         plans++;
         Thread.sleep(1);
      }
      check(left == 0, left + " settled levels never baked in " + plans + " plans");
      check(most <= 6, "most in one plan " + most);

      // dirty again after its bake: the wait starts anew
      s.begin(1000);
      check(s.settle(c[2], 0, 0, BakeScheduler.REDRAW, true, 1), "held again");
      s.plan(8);
      check(!s.granted(c[2], 0), "a new wait after a bake");
      System.out.println("RebakeSettleTest: ok");
   }
}
