package pzopt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Random;
import java.util.Set;
import org.lwjgl.util.vector.Matrix4f;
import zombie.core.skinnedmodel.HelperFunctions;

/** loops=L15: no matrix is ever in two hands, also when one thread takes it and another gives it back. */
public class LoopMatrixPoolTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L15");
      Check.check(LoopAb.on(LoopAb.I_L15), "loops=L15 is on");
      Set<Matrix4f> held = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
      java.util.concurrent.LinkedBlockingQueue<Matrix4f> passed = new java.util.concurrent.LinkedBlockingQueue<>();
      ArrayList<Thread> threads = new ArrayList<>();
      String[] bad = new String[1];
      for (int t = 0; t < 6; t++) {
         int seed = t;
         Thread w = new Thread(() -> {
            Random r = new Random(seed);
            ArrayList<Matrix4f> mine = new ArrayList<>();
            for (int i = 0; i < 60000; i++) {
               if (mine.size() < 60 && r.nextInt(100) < 52) {
                  Matrix4f m = HelperFunctions.getMatrix();
                  if (m == null || !held.add(m)) bad[0] = "a matrix handed out twice";
                  if (r.nextInt(5) == 0) passed.add(m);
                  else mine.add(m);
               } else {
                  Matrix4f m = r.nextInt(4) == 0 ? passed.poll() : mine.isEmpty() ? null : mine.remove(r.nextInt(mine.size()));
                  if (m != null) {
                     held.remove(m);
                     HelperFunctions.returnMatrix(m);
                  }
               }
            }
         });
         threads.add(w);
         w.start();
      }
      for (Thread w : threads) w.join();
      Check.check(bad[0] == null, bad[0]);
      System.out.println("LoopMatrixPoolTest: ok");
   }
}
