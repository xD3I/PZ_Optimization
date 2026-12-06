package pzopt;

/** mc-c2me: the pass's A/B names, the travel look-ahead, the chunk generator's seed and the census's part map. */
public class C2meTest {
   public static void main(String[] args) {
      // A/B names: bit 47, no name shared with another pass, unknown names map to nothing
      Check.check(C2meAb.bit("handoffBudgetPct") == 1L << 47 && C2meAb.bit("c2meNoop") == 1L << 47 && C2meAb.bit("handoffChunkRand") == 1L << 47, "the pass's names alternate on GtAb bit 47");
      Check.check(C2meAb.bit("") == 0L && C2meAb.bit("nope") == 0L && C2meAb.bit("islandsNoop") == 0L, "unknown names and other passes' names map to nothing");
      Check.check(IslandsAb.bit("handoffMidSplit") == 0L && ZombAb.bit("bakeAhead") == 0L && LuaStreamAb.bit("handoffBudgetPct") == 0L, "no other pass takes these names");
      Check.check(C2meAb.on(C2meAb.BUDGET_PCT) && C2meAb.on(C2meAb.MID_SPLIT) && C2meAb.on(C2meAb.NOOP), "no alternation: every key reads on");

      // the look-ahead: a car at 33 squares a second going south, sampled every 2 ms
      TravelAhead t = new TravelAhead();
      long ns = 1_000_000_000L;
      double y = 11204.0;
      for (int i = 0; i < 500; i++) {
         t.update(8106.5, y, ns);
         ns += 2_000_000L;
         y += 33.0 * 0.002;
      }
      y -= 33.0 * 0.002;
      int here = (int)Math.floor(y / 8.0);
      Check.check(t.chunkX(750) == (int)Math.floor(8106.5 / 8.0), "no sideways drift in the look-ahead");
      int ahead = t.chunkY(750);
      Check.check(ahead == (int)Math.floor((y + 33.0 * 0.75) / 8.0), "750 ms ahead at 33 squares a second is 24.75 squares (" + (ahead - here) + " chunks)");
      Check.check(t.chunkY(0) == here, "0 ms ahead is the chunk it stands in");
      // a teleport is no motion
      t.update(8106.5, y + 5000.0, ns);
      Check.check(t.chunkY(750) == (int)Math.floor((y + 5000.0) / 8.0), "a teleport resets the velocity");
      // standing still: the velocity decays to nothing
      TravelAhead s = new TravelAhead();
      for (int i = 0; i < 100; i++) {
         s.update(100.5, 200.5, 1_000_000_000L + i * 4_000_000L);
      }
      Check.check(s.chunkX(2000) == 12 && s.chunkY(2000) == 25, "a standing character looks ahead of itself by nothing");

      // the chunk generator's seed: a function of the draw and the chunk, different for neighbours and for another draw
      long a = ChunkRand.seed(12345, 1013, 1440);
      Check.check(a == ChunkRand.seed(12345, 1013, 1440), "the seed is a pure function");
      Check.check(a != ChunkRand.seed(12345, 1014, 1440) && a != ChunkRand.seed(12345, 1013, 1441) && a != ChunkRand.seed(12346, 1013, 1440), "neighbours and another draw give another seed");
      java.util.HashSet<Long> seen = new java.util.HashSet<>();
      for (int wx = 1000; wx < 1032; wx++) {
         for (int wy = 1400; wy < 1432; wy++) {
            seen.add(ChunkRand.seed(7, wx, wy));
         }
      }
      Check.check(seen.size() == 1024, "one draw seeds 1,024 chunks differently");
      // the first numbers of neighbouring chunks' streams are spread (no visible stripes): mean of the first nextInt(100)
      long sum = 0L;
      for (long sd : seen) {
         sum += new java.util.Random(sd).nextInt(100);
      }
      Check.check(sum > 1024L * 44 && sum < 1024L * 55, "the first draw of 1,024 neighbouring chunks is uniform (mean " + sum / 1024.0 + ")");
      // with the key off (the test's defaults) the scope calls do nothing
      ChunkRand.begin(null, true);
      ChunkRand.end();
      Check.check(ChunkRand.active == null && ChunkRand.chunks == 0L, "key off: no generator");

      // the census's parts
      Check.check(C2meCensus.part(C2meCensus.RECALC) == 0 && C2meCensus.part(C2meCensus.VEHICLES_WORLD) == 0, "pre stages");
      Check.check(C2meCensus.part(C2meCensus.SQ_ADD_TO_WORLD) == 1 && C2meCensus.part(C2meCensus.SQ_STATIC) == 1, "square stages");
      Check.check(C2meCensus.part(C2meCensus.MID_EROSION_GLOBAL) == 2 && C2meCensus.part(C2meCensus.MID_VISPOLY) == 2, "middle stages");
      Check.check(C2meCensus.part(C2meCensus.LOOT) == 3 && C2meCensus.part(C2meCensus.END_ADJACENT) == 4 && C2meCensus.part(C2meCensus.END_LOAD_CHUNK) == 4, "loot and end stages");
      Check.check(C2meCensus.NAMES.length == C2meCensus.ANIMAL_ZONE_GEN + 1 && C2meCensus.part(C2meCensus.ANIMAL_ZONE_GEN) == 2 && C2meCensus.LIGHT_NEW == C2meCensus.END_LOAD_CHUNK + 1, "one name a stage");
      Check.check(C2meAb.bit("handoffPreSplit") == 1L << 47 && C2meAb.on(C2meAb.PRE_SPLIT) && C2meAb.bit("lightingRelitFarBudget") == 1L << 47 && C2meAb.on(C2meAb.LIGHT_COALESCE), "the pre split and the far re-upload budget alternate on bit 47");
      int sq = C2meCensus.square(5, 7, -3);
      Check.check((sq >> 4 & 15) == 5 && (sq & 15) == 7 && (sq >> 8) - 32 == -3, "a square packs and unpacks");
      System.out.println("C2meTest OK");
   }
}
