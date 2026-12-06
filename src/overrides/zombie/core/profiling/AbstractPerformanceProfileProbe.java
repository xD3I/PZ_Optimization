package zombie.core.profiling;

import zombie.GameProfiler;

public abstract class AbstractPerformanceProfileProbe implements IPerformanceProbe, AutoCloseable {
   public final String name;
   private boolean isEnabled = true;
   private boolean isRunning;
   private boolean isProfilerRunning;

   protected AbstractPerformanceProfileProbe(String name) {
      this.name = name;
   }

   public AbstractPerformanceProfileProbe profile() {
      this.start();
      return this;
   }

   @Override
   public void close() {
      this.end();
   }

   protected abstract void onStart();

   protected abstract void onEnd();

   // pzopt: profilerOffSkip (mc-world, 2026-12-05). While no thread has ever run the profiler, start() can only write
   // false into isProfilerRunning, which is already false, and end() can only return: both return at once, without the
   // valid-thread test and the two reads behind it. devProfilerOffCheck computes the stock decision too and counts any
   // start / end that would have done something. devWorldCensus times every probe on the game thread.
   private String pzoptCensusName; // pzopt

   private String pzoptCensusName() { // pzopt
      String n = this.pzoptCensusName; // pzopt
      if (n == null) { // pzopt
         n = this.pzoptCensusName = "probe " + this.name; // pzopt
      } // pzopt
      return n; // pzopt
   } // pzopt

   @Deprecated
   public void start() {
      if (pzopt.WorldCensus.ON) { // pzopt: devWorldCensus
         pzopt.WorldCensus.begin(this.pzoptCensusName()); // pzopt
      } // pzopt
      if (pzopt.ProfilerOff.skip()) { // pzopt: profilerOffSkip
         if (pzopt.ProfilerOff.CHECK) { // pzopt: devProfilerOffCheck, what the stock start would have done
            pzopt.ProfilerOff.checked(GameProfiler.isValidThread() && (this.isRunning || this.isProfilerRunning || this.isEnabled() && GameProfiler.isRunning())); // pzopt
         } // pzopt
         return; // pzopt
      } // pzopt
      if (GameProfiler.isValidThread()) {
         if (this.isRunning) {
            throw new RuntimeException("start() already called. " + this.getClass().getSimpleName() + " is Non-reentrant. Please call end() first.");
         }

         this.isProfilerRunning = this.isEnabled() && GameProfiler.isRunning();
         if (this.isProfilerRunning) {
            this.isRunning = true;
            this.onStart();
         }
      }
   }

   public boolean isEnabled() {
      return this.isEnabled;
   }

   public void setEnabled(boolean val) {
      this.isEnabled = val;
   }

   @Deprecated
   public void end() {
      if (pzopt.WorldCensus.ON) { // pzopt: devWorldCensus
         pzopt.WorldCensus.end(); // pzopt
      } // pzopt
      if (pzopt.ProfilerOff.skip()) { // pzopt: profilerOffSkip
         if (pzopt.ProfilerOff.CHECK) { // pzopt: devProfilerOffCheck, what the stock end would have done
            pzopt.ProfilerOff.checked(GameProfiler.isValidThread() && this.isProfilerRunning); // pzopt
         } // pzopt
         return; // pzopt
      } // pzopt
      if (GameProfiler.isValidThread()) {
         if (this.isProfilerRunning) {
            if (!this.isRunning) {
               throw new RuntimeException("end() called without calling start().");
            }

            this.onEnd();
            this.isRunning = false;
         }
      }
   }
}
