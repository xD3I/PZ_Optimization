package pzopt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import se.krka.kahlua.converter.KahluaConverterManager;
import se.krka.kahlua.integration.LuaCaller;
import se.krka.kahlua.j2se.J2SEPlatform;
import se.krka.kahlua.vm.KahluaThread;
import zombie.UpdateSchedulerSimulationLevel;
import zombie.iso.IsoMovingObject;

/** GitHub reports with a cause that can be checked without a world: #159 (which loading chunk a map shift finishes), #89, #95. */
public class IssueFixesTest {
   static final class Probe extends IsoMovingObject {
      Runnable onUpdate;

      Probe() {
         super(false);
      }

      @Override
      public void setCurrentSimulationLevel(UpdateSchedulerSimulationLevel level) {
      }

      @Override
      public void preupdate() {
      }

      @Override
      public void frameStep() {
      }

      @Override
      public void update() {
         this.onUpdate.run();
      }
   }

   public static void main(String[] args) throws Exception {
      zombie.core.random.RandStandard.INSTANCE.init(); // before 42.23 the random generators are empty until the game starts them
      leaves();
      luaArguments();
      // #95: no game state runs here, as on the loading screen before the world is entered
      Check.check(zombie.gameStates.IngameState.instance != null || !SlackWork.inWorld(), "no hand-off outside the game");
      System.out.println("IssueFixesTest ok");
   }

   /** #159: exactly the row or column IsoChunkMap.Left / Right / Up / Down removes, for every chunk in and around the map. */
   static void leaves() {
      int w = 13, cx = 1000, cy = -7, x0 = cx - w / 2, y0 = cy - w / 2;
      int[][] moves = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
      for (int[] m : moves) {
         int n = 0;
         for (int x = -2; x < w + 2; x++) {
            for (int y = -2; y < w + 2; y++) {
               boolean in = x >= 0 && x < w && y >= 0 && y < w;
               boolean want = in && (m[0] == -1 ? x == w - 1 : m[0] == 1 ? x == 0 : m[1] == -1 ? y == w - 1 : y == 0);
               boolean got = LuaStream.leaves(x0 + x, y0 + y, cx, cy, w, m[0], m[1]);
               Check.check(got == want, "shift " + m[0] + "," + m[1] + " slot " + x + "," + y + ": " + got);
               n += got ? 1 : 0;
            }
         }
         Check.check(n == w, "one row: " + n);
      }
   }

   /** #89: a worker's Lua call replayed after the join gets the arguments it was made with, though its caller cleared the array. */
   static void luaArguments() throws Exception {
      zombie.core.random.RandStandard.INSTANCE.Next(1);
      List<Object> seen = Collections.synchronizedList(new ArrayList<>());
      KahluaThread thread = new KahluaThread(new J2SEPlatform(), null) {
         @Override
         public void pcallvoid(Object function, Object[] a) {
            seen.add(a[0]);
         }
      };
      LuaCaller caller = new LuaCaller(new KahluaConverterManager());
      AtomicInteger onWorker = new AtomicInteger();
      UpdateBatch.clear();
      for (int i = 0; i < 64; i++) {
         Probe p = new Probe();
         int index = i;
         p.onUpdate = () -> {
            if ((index & 7) == 0) {
               try {
                  Thread.sleep(1); // the workers need a moment to wake (LuaEventReplayTest)
               } catch (InterruptedException e) {
                  Thread.currentThread().interrupt();
               }
            }
            if (UpdateBatch.onWorkerNow()) {
               Object[] a = {"zombie" + index};
               caller.pcallvoid(thread, "handler", a);
               a[0] = null; // LuaEventManager.triggerEvent's finally
               onWorker.incrementAndGet();
            }
         };
         UpdateBatch.add(p);
      }
      Check.check(UpdateBatch.run(UpdateSchedulerSimulationLevel.FULL), "the batch ran");
      Check.check(onWorker.get() > 0, "workers took part");
      Check.check(seen.size() == onWorker.get(), "every call ran: " + seen.size() + "/" + onWorker);
      Check.check(!seen.contains(null), "no argument lost: " + seen);
   }
}
