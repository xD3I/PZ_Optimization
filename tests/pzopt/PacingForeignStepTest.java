package pzopt;

/**
 * Issue #124: a mod that runs GameWindow.frameStep from its own loop (Project Viewpoint 0.1.7's fixed tick skips
 * mainThreadStep, where the game's limiter calls Pacing.stepStart) froze every per-step state. A heavy step stayed heavy
 * and zombieModelAddHeavyEvery held every zombie's 3D model add for good. Pacing.frameStepEnter starts such a step
 * itself; a step the limiter started is left alone.
 */
public class PacingForeignStepTest {
   static final long MS = 1_000_000L;

   public static void main(String[] args) {
      long now = 5_000_000_000_000L, interval = 1_000_000_000L / 60;

      // the game's own loop: stepStart then frameStep, no extra step
      long f0 = Pacing.foreignSteps;
      for (int i = 0; i < 10; i++) {
         now += interval;
         Pacing.stepStart(now, interval, now);
         Pacing.frameStepEnter(now);
      }
      Check.check(Pacing.foreignSteps == f0, "limiter steps: frameStepEnter starts no step of its own");

      // a heavy limiter step (started 30 ms after its slot), then the limiter stops stepping and a mod's loop takes over
      now += interval;
      Pacing.stepStart(now, interval, now - 30 * MS);
      boolean exercised = Pacing.heavyStep();
      Pacing.frameStepEnter(now);
      boolean held = false;
      for (int i = 0; i < 20; i++) {
         now += interval;
         Pacing.frameStepEnter(now);
         held |= Pacing.heavyStep() || Pacing.heavyAddHold();
      }
      Check.check(Pacing.foreignSteps == f0 + 20, "a mod's loop: every frameStep starts its own step (" + (Pacing.foreignSteps - f0) + " of 20)");
      Check.check(!held, "a mod's loop: the heavy state of the last limiter step expires, no model add is held");
      Check.check(Pacing.stepStartNs() == now, "a mod's loop: stepStartNs follows the steps");
      System.out.println("PacingForeignStepTest ok (heavy limiter step " + (exercised ? "exercised" : "not exercised: burstGovernor off here") + ")");
   }
}
