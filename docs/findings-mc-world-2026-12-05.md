# Lithium, world side: census, profiler off, lamp sweep (mc-world, 2026-12-05)

Build 42.23.0-RC2 (a394c913e1), branch `mc-world` from master 4a32f003. All runs wrapped (headless gamescope 5120x2160),
the pass's standard player configuration (uncapped, Enhancements off, tiers on, G1). The settle-frame check of the
Louisville runs was not possible (wrapped runs cannot record); they were verified by `see_all=false`, `bake_counters`
(strongMarks 5,805-5,858, strongPastBudget 0), route complete and fps in range. No run was discarded.

## Result

The world side that Lithium attacks is small in our scenes. The cell's process lists (`IsoObject`, `Static Updaters`,
`Items`) cost 10-23 us a frame together, the largest poll (`LightingJNI.checkLights`) 30-59 us, the largest per-frame area
scan (fish splashes) 10-12 us, and the disabled profiler about 7-12 us. The plan's "world and object updates 11.6 %" of the
Louisville game thread is almost all the moving-object scheduler and animals (packages entity / islands), not these lists.
Two exact keys were built and checked (0 differences in Louisville, the spin and the town drive); each saves under 30 us
a frame, below the 0.2 ms bar. Every technique not built is capped by a measured total under the bar.

## Census (us a frame, inclusive, census timers included, so upper bounds)

| Area | Louisville | Spin | Town drive |
|---|---|---|---|
| frame (game thread, census on) | 5,667 | 2,212 | 1,559 |
| IsoCell `IsoObject` list | 8.4 (73 objects) | 6.7 | 4.6 |
| IsoCell `Static Updaters` list | 6.7 (232) | 3.3 | 1.7 |
| IsoCell `Items` | 7.9 | 7.2 | 4.1 |
| `checkLights` (lamps / stale sweep / room lights / torches) | 54.8; 59.2 = 19.0 / 22.2* / 13.6 / 3.4 | 47.4 = 14.0 / 19.9* / 9.4 / 3.2 | 21.4; 30.7 = 9.1 / 14.6* / 5.1 / 1.2 |
| lamps / room lights a pass | 287 / 373 | 261 / 250 | 157 / 108 |
| Update Fish (Splashes) | 15.2 (12.3) | 14.3 (12.3) | 12.1 (10.4) |
| ZombieGroupManager.preupdate | 47 | | 0.7 |
| Zombie Vocals | 68 | | 1.0 |
| WorldSimulation.update (Bullet) | 80 | | 23.5 |
| UpdateStuff ("Stuff") | 159 (popman 70.6 mean, 27 ms max) | | 47 |
| profiler probes a frame, game thread | 2,196 start/end pairs + 527 named areas | 1,049 + 251 | 865 + 187 |

*with `checkLightsSet` and its dual check on (the set plus the stock `contains`).

No-op ticks (fields unchanged by the tick, sampled every 31st frame): IsoStove, IsoThumpable, IsoFeedingTrough, IsoRadio
100 %; IsoLightSwitch 99.9 % (69,901 of 69,921 in the spin); IsoTelevision 99.9 %; washers and dryers change `hasPowerTick`
every tick; Food changes `temperatureTimeAccum` every tick (not sleepable as written).

## Built

- `profilerOffSkip` (new override `zombie.core.profiling.AbstractPerformanceProfileProbe`, `pzopt.ProfilerOff`,
  `GameProfiler.pzoptNeverRan`): a probe's start / end return at once until some thread has ever run the game's profiler.
  Dual check `devProfilerOffCheck`: Louisville 177,467,232, town 101,511,252, spin 76,772,580 start / end, 0 different.
  In-game micro-benchmark (`devProfilerBench`, product code, the phase forced both ways): 2.12 ns vs 5.19 ns per pair with
  today's defaults (`profilerIdleFast`, `profilerThreadMemo` on) = 6.7 us a frame in Louisville, 2.7 us in the town drive,
  plus a similar amount on the frame workers. The disabled profiler's remaining cost: named area 1.69 ns, getInstance 1.90 ns.
- `checkLightsSet` (`LightingJNI.checkLights`, `pzopt.WorldPoll`): the sweep that drops native lamps no longer in the cell's
  lamp list asked `lights.contains` once per native lamp, which is quadratic in lamps. Now an identity set is built once a pass
  (IsoLightSource has no `equals`). Dual check `devCheckLightsCheck`: Louisville 2,515,355, spin 3,327,715, town 3,994,499
  answers, 0 different. Micro-benchmark over Louisville's 233 lamps: 37.2 us vs 7.4 us a pass. The census puts the stock
  sweep at 15-20 us (the benchmark reads the lamp Stack through its synchronized get). At about 1,000 lamps the stock sweep
  would pass the bar; no scene here has more than 287.
- Dev tools: `devWorldCensus` (`pzopt.WorldCensus`: every `GameProfiler` area and probe timed on the game thread while the
  profiler is off, explicit pairs in `IsoWorld` and `checkLights`, the process lists object by object, the disabled
  profiler's calls a frame; `pzopt-worldcensus.out`), `devProfilerBench` (`pzopt-profbench.out`), `pzopt.WorldCheck`
  (`pzopt-worldcheck.out`), `pzopt.WorldAb` (in-run A/B names on GtAb bit 47, A/A placebo `worldNoop`).

## Measured, not built (the cap is the measured total)

- Sleeping objects: the IsoObject plus Static Updaters lists in full, 6-15 us. Items cannot sleep as written (Food).
- Notifications for the rest of `checkLights` (lamps, room lights, torches): 15-36 us. Exactness would need every writer of
  the lamp list (seven classes add to it directly).
- Section counters: fish splashes 10-12 us, already skipping chunks by stock's per-chunk water-tile count; no other
  per-frame world scan over 2 us.
- Chance before work: the splashes roll `Rand.Next` only after `isFishPoint` and the fish count, so moving the roll first
  changes how many game random numbers are drawn: not exact. The other gated systems (fire 0.4-1 us, rain 0.1, weather
  0.7-0.9, Meta 0.4-1.4) are smaller. Erosion does not appear in the per-frame census.
- Caches that do not pay: `soundZoneCache` (a few calls a frame) and the light switch's `hasElectricityAround` memo (at
  most one call per lamp) cost three or four compares a call: under 1 us a frame even at 0 % hits. Hit rates not counted.

## Measurement notes

- In-run A/B in Louisville (two groups, 230 / 310 ms): the A/A placebo read +0.52 +- 0.63 ms of game thread (paired, 95 %
  CI). `profilerOffSkip` read +0.12 +- 0.33 and +0.16 +- 0.39, `checkLightsSet` +0.29 +- 0.46. Effects of tens of us cannot
  be seen this way; the micro-benchmark times the two paths of the product code in one frame instead.
- Runs: mc-world-cen-lou, -cen-town, -cen-spin, -chk-lou, -chk-town, -ab-lou1, -ab-lou2. Builds: mc-world-b1, b2, b3
  (b3: audit 9,624 methods / 0 mismatches, tests pass).

## For other packages

Zombie Vocals (68 us Louisville, `updateVocalProperties` for every zombie, every frame), WorldSimulation (80 us, Bullet,
parked cars), ZombiePopulationManager.updateMain (70 us mean, one 27 ms frame at the preset's spawn), MapCollisionData
(2.2 ms max), Update DBs (0.8 ms max) are the larger world-side items, outside Lithium's world patches.

## Recommendation

`profilerOffSkip`, `checkLightsSet`: keep as options, off. Both are exact and cheap to keep, but their gain is under 30 us
a frame. Multiplayer: `profilerOffSkip` is exact on a server too; `checkLightsSet` is client-side lighting (single player and
MP client), exact. The dev keys stay dev-only. Open: storm and appliance-house census scenes, laptops (Mesa, Mac).
