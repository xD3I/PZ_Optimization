package pzopt;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoThumpable;

/**
 * Loop item G17, approx: a sink without a water source looks for one once a frame, not at every question. Shown here: a barrel
 * that turns up between two questions of one frame is seen in the next frame, where the game sees it at once; a source that is
 * there and has water is never in doubt.
 */
public class LoopWaterSourceTest {
   static class Barrel extends IsoThumpable {
      boolean water;

      Barrel() {
         super((IsoCell)null);
      }

      @Override
      public boolean getUsesExternalWaterSource() {
         return false;
      }

      @Override
      public float getFluidCapacity() {
         return 100.0F;
      }

      @Override
      public boolean hasFluid() {
         return this.water;
      }

      @Override
      public boolean isExistInTheWorld() {
         return true;
      }
   }

   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "G17");
      System.setProperty("pzopt.devGtAlternate", "1000");
      System.setProperty("pzopt.devGtAlternateKeys", "loop:all");
      LoopWorld w = new LoopWorld(0, 1);
      IsoGridSquare above = w.square(3, 3, 1);
      Barrel barrel = LoopWorld.make(Barrel.class);
      barrel.water = true;
      Method ask = IsoObject.class.getDeclaredMethod("checkExternalFluidSource");
      ask.setAccessible(true);
      Field uses = IsoObject.class.getDeclaredField("usesExternalWaterSource");
      uses.setAccessible(true);
      for (int half = 0; half < 2; half++) {
         boolean ours = half == 1;
         GtAb.benchPhase(!ours, !ours);
         Check.check(LoopAb.on(LoopAb.I_G17) == ours, "half");
         IsoObject sink = LoopWorld.make(IsoObject.class);
         sink.square = w.square(3, 3, 0);
         uses.set(sink, true);
         above.getObjects().clear();
         IsoCamera.frameState.frameCount = 100 + 10 * half;
         Check.check(ask.invoke(sink) == null, "no source yet");
         above.getObjects().add(barrel);
         Object same = ask.invoke(sink);
         Check.check(ours ? same == null : same == barrel, "the same frame: " + (ours ? "the kept answer" : "the game looks again"));
         IsoCamera.frameState.frameCount++;
         Check.check(ask.invoke(sink) == barrel, "one frame later");
         above.getObjects().clear();
         Check.check(ask.invoke(sink) == barrel, "a source with water is not sought again");
         barrel.water = false;
         IsoCamera.frameState.frameCount++;
         Check.check(ask.invoke(sink) == null, "gone and empty: sought again");
         barrel.water = true;
      }
      System.out.println("LoopWaterSourceTest: ok");
   }
}
