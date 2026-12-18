package pzopt;

import java.util.Arrays;
import java.util.Stack;
import zombie.iso.IsoLightSource;

/**
 * dsLampWalk: LightingJNI.checkLights over the cell's lamps. The list is a Stack, each size() and get() of the stock loop takes its lock; here one copy is
 * walked. The loop takes lamps out itself ({@link #removed}) and nothing else changes the Stack meanwhile: it runs on the game thread, the lamps are added and
 * removed there, and the loop's calls only ask switches for power and set numbers in the native (devDsCheck compares every step with the Stack).
 */
public final class LampWalk {
   private static final LampWalk ONE = new LampWalk(); // game thread
   private Object[] lamps = new Object[256];
   private Stack<IsoLightSource> list;
   private int size, out;

   private LampWalk() {
   }

   public static LampWalk over(Stack<IsoLightSource> list) {
      LampWalk w = ONE;
      int n;
      synchronized (list) {
         n = list.size();
         if (w.lamps.length < n) {
            w.lamps = new Object[n + n / 2];
         }
         list.copyInto(w.lamps);
      }
      if (n < w.size) {
         Arrays.fill(w.lamps, n, w.size, null);
      }
      w.size = n;
      w.out = 0;
      w.list = list;
      return w;
   }

   /** The Stack's size now. */
   public int size() {
      int n = size - out;
      if (Ds.CHECK) {
         Ds.check(Ds.F_LAMP_WALK, n == list.size(), "lamps", list.size(), n);
      }
      return n;
   }

   /** The Stack's element at {@code i}: {@code out} places on in the copy. */
   public IsoLightSource next(int i) {
      IsoLightSource l = (IsoLightSource)lamps[i + out];
      if (Ds.CHECK) {
         Ds.checkSame(Ds.F_LAMP_WALK, list.get(i), l, "lamp");
      }
      return l;
   }

   /** The lamp given last leaves the Stack. */
   public void removed() {
      out++;
   }
}
