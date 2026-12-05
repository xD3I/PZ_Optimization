package pzopt;

/** The serial-islands pass's A/B names (gtw-islands): they map to GtAb bit 41 and to no other pass's bit; unknown names to nothing. */
public class IslandsAbTest {
   public static void main(String[] args) {
      Check.check(IslandsAb.bit("animalLosSnapshotExact") == 1L << 41, "animalLosSnapshotExact alternates on GtAb bit 41");
      Check.check(IslandsAb.bit("islandsNoop") == 1L << 41, "the placebo name maps to bit 41 too");
      Check.check(IslandsAb.bit("animalLosSnapshot") == 0L, "the snapshot key itself keeps its own GtAb bit (ANIMAL_SNAP)");
      Check.check(IslandsAb.bit("separateAsync") == 0L && ZombAb.bit("animalLosSnapshotExact") == 0L, "no name is shared with the zombie pass");
      Check.check(IslandsAb.bit("") == 0L && IslandsAb.bit("nope") == 0L, "unknown names map to nothing");
      // with no alternation running (the test's Config defaults), every key reads as on
      Check.check(IslandsAb.on(IslandsAb.SNAPSHOT_EXACT) && IslandsAb.on(IslandsAb.NOOP), "no alternation: on");
      System.out.println("IslandsAbTest OK");
   }
}
