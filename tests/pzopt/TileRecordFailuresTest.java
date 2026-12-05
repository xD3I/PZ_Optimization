package pzopt;

/**
 * tileRecordParallel: what the splice does with units that threw (gtw-record, 2026-12-04). A unit that reached lazily
 * created state (DrawRecorder.NotReady) is drawn the stock way at its own place and the rest of the frame is spliced; any
 * other exception sends every unit of the frame the stock way (and the recorder off after the frame); the next frame starts
 * clean.
 */
public final class TileRecordFailuresTest {
   private static int failures;

   private static void check(boolean ok, String what) {
      if (!ok) {
         failures++;
         System.out.println("FAIL " + what);
      }
   }

   public static void main(String[] args) {
      TileRecord.Failures f = new TileRecord.Failures();
      f.begin(8);
      for (int k = 0; k < 8; k++) {
         check(f.usable(k), "clean frame: unit " + k + " is spliced");
      }
      check(f.failure() == null, "clean frame: no failure");

      f.thrown(3, new DrawRecorder.NotReady());
      check(!f.usable(3), "a not-ready unit goes the stock way");
      check(f.usable(2) && f.usable(4), "its neighbours are still spliced");
      check(f.failure() == null, "a not-ready unit does not fail the frame");

      RuntimeException bug = new IllegalStateException("bug");
      f.thrown(5, bug);
      f.thrown(6, new NullPointerException("second"));
      for (int k = 0; k < 8; k++) {
         check(!f.usable(k), "after an exception unit " + k + " goes the stock way");
      }
      check(f.failure() == bug, "the first exception is kept for the log");

      f.begin(8);
      for (int k = 0; k < 8; k++) {
         check(f.usable(k), "next frame: unit " + k + " is spliced again");
      }
      check(f.failure() == null, "next frame: no failure");

      f.begin(200); // more units than the arrays had
      f.thrown(150, new DrawRecorder.NotReady());
      check(!f.usable(150) && f.usable(149) && f.usable(199), "a grown frame keeps the per-unit marks");
      f.begin(4);
      check(f.usable(0) && f.usable(3), "a smaller frame starts clean");
      f.thrown(-1, new DrawRecorder.NotReady());
      check(f.failure() != null && !f.usable(0), "a not-ready throw without a unit index sends the whole frame the stock way");

      if (failures > 0) {
         System.out.println("TileRecordFailuresTest: " + failures + " failures");
         System.exit(1);
      }
      System.out.println("TileRecordFailuresTest: ok");
   }
}
