package pzopt;

import static pzopt.Check.check;

/**
 * gtw-chars (2026-12-04): the characters-draw keys' within-run A/B names share GtAb bit 42, unknown names map to nothing, and
 * with no alternation and the dev keys at their defaults nothing changes the stock loop (no skip, no timing line).
 */
public class CharAbTest {
   public static void main(String[] args) {
      check(CharAb.bit("charNoop") == 1L << 42, "charNoop shares GtAb bit 42");
      check(CharAb.bit("devCharDrawSkip") == 1L << 42, "devCharDrawSkip shares GtAb bit 42");
      check(CharAb.bit("charRecordParallel") == 1L << 42, "charRecordParallel shares GtAb bit 42");
      check(CharAb.bit("bakePrepParallel") == 0L, "another pass's name is not this pass's");
      check(CharAb.bit("") == 0L, "an empty name maps to nothing");
      check(CharAb.on(CharAb.SKIP) && CharAb.on(CharAb.RECORD) && CharAb.on(CharAb.NOOP), "no alternation: every key reads its Config value");
      check(!CharRecord.skipZombies(), "devCharDrawSkip is off by default");
      check(CharRecord.TIMING == 0 && CharRecord.now() == 0L, "devCharDrawTiming is off by default and reads no clock");
      check(CharRecord.describe().isEmpty(), "no timing line when the timing is off");
      System.out.println("CharAbTest ok");
   }
}
