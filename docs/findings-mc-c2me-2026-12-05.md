# C2ME techniques on the chunk hand-off (mc-c2me, 2026-12-05)

Package `c2me` of the Minecraft-mod techniques pass (docs/plan-minecraft-mod-techniques-2026-12-05.md). Game 42.23.0-RC2
(a394c913e1), worktree ~/pzopt-wt/mc-c2me from master 4a32f003, every run wrapped in a headless gamescope at 5120x2160,
uncapped, `--install opt`, driving at 120 km/h at max zoom. Routes: the town drive (path 8010,11204.5 / 8106,11204.5 /
8106,11965.5, 36 s) and the drive 120 east (8010,11204.5 / 9210,11204.5, 42 s). All runs drive-valid, 0 impacts.

## What the hand-off costs

The hand-off (`IsoChunk.doLoadGridsquare`) is time-sliced by `pzopt.LuaStream` since 2026-10-26: the pre step, one square
a step, the middle, one loot square a step, the end, each frame running steps until a 1 ms budget is used. A cheaper stage
therefore lowers the number of hand-off frames, not their length.

Census (`devC2meCensus=true`, `pzopt.C2meCensus`, per-stage timing into `pzopt-c2me.out` and GtAb columns 71-80):

| | town drive | drive 120 |
|---|---|---|
| chunks | 2,159 | 2,978 |
| per chunk | 347 us | 179 us |
| share of frame time | 2.07 % | 1.29 % |
| pre.recalc (border recalc) | 184 us mean, 53 % | 116 us, 64 % |
| lighting uploads (LightingJNI.updateChunk) | new 51 us + lit 57 us a call, ~206 us a chunk | 117 + 201 ms over the route |
| unload | 66 us a chunk, 114 shift frames at 1.25 ms mean | |

Upper bounds, "frames that would drop under the threshold if the part cost nothing" (town, of 826-924 / 60-73 / 6 frames
over 4.17 / 8.33 / 16.7 ms): whole hand-off 124 / 17 / 1, pre 79 / 10 / 0, recalc 66 / 8 / 0, squares 19 / 3 / 0,
mid 8 / 2 / 1, loot 4 / 0 / 0, unload+shift 32 / 6 / 0, lightingUpdate 140 / 16 / 1. On the drive 120 (127 / 24 / 2):
hand-off 48 / 3 / 0. The hand-off is not what makes the drive tail; most slow frames carry bakes, lighting and logic.

## The one real hand-off spike: the first animal

Every town run had one 19.9-24.8 ms middle step at chunk 1013,1440 (the drive 120: 12.0 ms at 1024,1400 and 7.2 at
1056,1400), and one town run had a 21 ms `sq.rats` step. Stack samples under `AnimalCell.load` (all runs): 12 of ~17 are
first-use XML parsing, `IsoAnimal.initType -> ActionGroup.getActionGroup -> ActionState.parse` and `IsoAnimal.init ->
AnimationSet.GetAnimationSet -> AnimState/AnimNode.Parse`; later animal cells cost ~1 ms. It is not world generation
(`checkAnimalZonesGenerated` measured 329 us over a whole route).

The existing key `animalPreload` (tail pass 2026-10-13, off) parses those caches on a background thread from the
loading screen. With it on (run mc-c2me-w-preload-on1): the step at 1013,1440 is 6.0 ms and the largest middle step of
the run is 6.4 ms in an 11.1 ms frame (off: 23.4 ms in a 30.4 ms frame, the run's worst). A loader-thread variant built
for this pass (animalWarmup) gave the same 5.9 ms town and 12.0 -> under 3 ms on the drive 120, and was removed as a
duplicate. The remaining ~6 ms: one stack sample in `AnimalClimbOverFenceState.<clinit>` (the animal AI states' static
initialisers) and the cell's own IsoAnimal construction, which is not worker-safe.

## Keys measured (in-run alternation, GtAb groups 1 / 2, `harness/c2me.py <run> --group N`)

The alternation on a deterministic drive is biased: two placebo runs (`c2meNoop`) read -0.87 +- 0.47 and -1.47 +- 0.71
frames/s over 8.33 ms, and tier-0 bake grants are lower in the "on" phase of every run (0.018-0.024 vs 0.028-0.035 a
frame). Noise floor of one 36 s alternation: about +-1.5 frames/s over 8.33 ms, +-2.5-4 over 4.17 ms.

| key (default off) | what it does | result (on - off, frames/s) |
|---|---|---|
| handoffRecalcParallel (existing) | border recalc's pair bits on the frame workers | recalc 13.4 vs 15.3 us/frame; >8.33 -0.53 +- 0.84: no gain |
| handoffChunkRand | per-chunk Random for the hand-off's game-RNG draws | 40,867 draws rerouted; >8.33 -0.41 +- 0.79, CPU -18 +- 75 us: neutral |
| handoffBudgetPct=10 | stream budget at least 10 % of the rest of the frame | >8.33 -1.42 +- 1.35; latency 28.5 vs 11.7 ms, holes 13.8 vs 7.8 %: no |
| handoffPreSplit | pre step split in two frames (PreA / PreB) | town -1.42, -1.60 (= placebo); drive 120 -0.07 +- 0.94: no gain |
| handoffMidSplit | middle split into its 9 parts | >8.33 +0.46 +- 0.83, latency 13.5 vs 11.4 ms: no gain |
| bakeAheadMs=750 | bake priority centred on the look-ahead chunk | >8.33 -0.33 +- 0.45; 0 deferred creations (bound 0): no gain |
| luaLoadNearestFirst | nearest chunk first | 50 reordered picks; >8.33 +0.13 +- 0.45: no gain |
| lightingRelitFarBudget=2 | at most 2 far lit-chunk re-uploads a frame | 2,068 held; >8.33 -0.26 +- 0.41: no gain |

Whole runs (no alternation): pre split on 659 fps / 47 frames over 8.33 ms vs all off 634 / 60, but outside load
differed (0.56 vs 1.41 CPUs) and across all runs the tail follows outside load; one pair cannot separate the key.

## Not built (bounded)

- Squares / loot / mid ahead of arrival: bounds 0.52 / 0.11 / 0.22 frames/s over 4.17 ms, below the floor.
- Hot save (T6): the game-thread part is one 4.5-6 ms frame per 30 s (metagrid 4-5 ms): at most 0.06 frames/s over
  4.17 ms and none over 8.33.
- Unload (T7): at most 31 / 5 / 0 frames of 924 / 60 / 6.
- The animal cell deserialisation ahead of arrival (animalCellAhead): needs an AnimalCell override; IsoAnimal
  construction is not worker-safe.

## Tools

`harness/c2me.py <run> [--group 1|2] [--no-stages] [--pool]`: census table, per-threshold "rescued if free" bounds,
paired ABBA tail rates, holes and chunk latency per phase, drive check, outside load.
