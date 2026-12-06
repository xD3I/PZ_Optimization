package pzopt;

/** The mc-world pass's A/B names: they map to GtAb bit 47 and to no other pass's bit; unknown names to nothing. */
public class WorldAbTest {
   public static void main(String[] args) {
      Check.check(WorldAb.bit("worldNoop") == 1L << 47, "the placebo name maps to bit 47");
      Check.check(WorldAb.bit("profilerOffSkip") == 1L << 47, "profilerOffSkip alternates on GtAb bit 47");
      Check.check(WorldAb.bit("profilerIdleFast") == 0L, "profilerIdleFast keeps its own GtAb bit");
      Check.check(IslandsAb.bit("worldNoop") == 0L && ZombAb.bit("profilerOffSkip") == 0L && WorldAb.bit("islandsNoop") == 0L, "no name is shared with another pass");
      Check.check(WorldAb.bit("") == 0L && WorldAb.bit("nope") == 0L, "unknown names map to nothing");
      // with no alternation running (the test's Config defaults), every key reads as on
      Check.check(WorldAb.on(WorldAb.PROFILER_OFF_SKIP) && WorldAb.on(WorldAb.NOOP), "no alternation: on");
      // the dual-check counters
      long c0 = WorldCheck.checks(WorldCheck.PROFILER_OFF), d0 = WorldCheck.diffs(WorldCheck.PROFILER_OFF);
      WorldCheck.count(WorldCheck.PROFILER_OFF, false);
      WorldCheck.count(WorldCheck.PROFILER_OFF, true);
      Check.check(WorldCheck.checks(WorldCheck.PROFILER_OFF) == c0 + 2 && WorldCheck.diffs(WorldCheck.PROFILER_OFF) == d0 + 1, "a check and a difference are counted");
      // checkLightsSet: the identity set answers as List.contains does for objects without equals
      Object a = new Object(), b = new Object(), c = new Object();
      java.util.List<Object> lamps = new java.util.Stack<>();
      lamps.add(a);
      lamps.add(b);
      WorldPoll.fillLights(lamps);
      Check.check(WorldPoll.inLights(a, lamps) && WorldPoll.inLights(b, lamps) && !WorldPoll.inLights(c, lamps), "lamp set = contains");
      lamps.remove(a);
      WorldPoll.fillLights(lamps);
      Check.check(!WorldPoll.inLights(a, lamps) && WorldPoll.inLights(b, lamps), "the set is rebuilt each pass");
      Check.check(WorldAb.bit("checkLightsSet") == 1L << 47, "checkLightsSet alternates on GtAb bit 47");
      System.out.println("WorldAbTest OK");
   }
}
