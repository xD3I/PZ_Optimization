# Allocation rate and collector pauses (Lithium's allocation patches), 2026-12-05

Worktree `mc-alloc` (branch from master 4a32f003, game 42.23.0-RC2 `a394c913e1`). Every run: desktop, headless gamescope
5120x2160, the pass's standard config (uncapped, Enhancements off, tiered zombie updates, `--gc g1` = plain G1 4 GB unless
stated). Louisville runs verified by bake counters (bakes 6.6-7.6k, strongMarks 5.75-6.1k, strongPastBudget 0,
see_all=false, route complete); the settle-frame picture check was not possible (wrapped runs cannot record). No run was
thrown away.

## Result

Six keys (all off by default) remove the census's largest per-frame allocation sites. Players' allocation falls by about a
quarter: 24 MB/s of ~95 MB/s in Louisville, 26 MB/s of ~99 MB/s on the town drive. A further 2.8 / 9.7 MB/s were the
harness's own input recorder. Under the players' tuned G1 the Louisville young collections fell from 72 to 54 a minute
and the pause time from 126 to 98 ms per 25 s. No game-thread time gain and no frame-tail change could be resolved: the
collector causes only a small share of the late frames (below). The players' tuned G1 (`gcG1Tuned`, on by default) was
re-measured against plain G1 over four runs a side: same mean fps (193.2 against 189.6, spreads ±14) and a much lower
worst frame (31.6 against 52.0 ms mean max). The December "7.5 % slower" is not reproduced.

## Census (runs mc-alloc-c-lou, mc-alloc-c-town; JFR allocation samples 2000/s plus exact per-thread counters)

| | Louisville (198 fps) | Town drive (660 fps) |
|---|---|---|
| all threads | 95.9 MB/s (459 KB a frame) | 102.7 MB/s (152 KB a frame) |
| game thread | 33.2 | 55.4 |
| World Streamer (chunk arrival) | 28.3 | 29.6 |
| render thread | 15.1 | 11.5 |
| character draw workers | 8.5 | 0.6 |
| frame workers | 6.9 | 1.9 |
| G1 pauses (plain G1) | 14.4 a minute, p50 19.7, max 25.3 ms | 13.2 a minute, p50 10.0, max 16.6 ms |

By cause (Louisville / town): scratch objects 24.9 / 15.9, JDK internals 20.9 / 23.5, strings 15.3 / 29.5, boxing
11.6 / 3.1, fresh arrays 10.8 / 10.1, streams / lambdas / iterators 7.9 / 15.6, array growth 3.5 / 1.9, Kahlua
0.8 / 2.5, `Enum.values()` 0.74 / 0.68.

The World Streamer's 28 MB/s (new squares with their lighting and property objects, tile objects, entity component maps;
the generator's per-call regular expressions) belongs to the packages ferrite (what arriving chunks keep) and gen
(generation), and is listed in their notes.

Harness-only allocation inflates every harness measurement: the input recorder (2.8 / 10.3 MB/s, fixed under
`allocOwn`), the translucent-pass counter, the bake log and the drive rig's senses (together about 2.5 MB/s on the
drive).

## How much of the tail the collector causes

A frame counts as hit by the collector when its interval overlaps a gc.log pause.

| Collector | Pauses a minute (p50 / max ms) | Frames > 8.33 ms hit | Frames > 16.7 ms hit |
|---|---|---|---|
| plain G1, Louisville (6 runs) | 12-19 (11-21 / 25-41) | 4-8 of 350-494 | 4-7 of 15-43 |
| plain G1, town drive | 10-13 (10-13 / 17) | 5-7 of 80 | 1-3 of 5-6 |
| players' tuned G1, Louisville (4 runs) | 50-75 (3.7-4.6 / 6.6-14) | 22-32 of 356-562 | 4-8 of 13-32 |

Removing allocation can only remove these hits, in proportion to the rate removed. Pause length follows the surviving
objects, not the rate. With plain G1 that is at most ~1 % of the frames over 8.33 ms; with tuned G1 about 4-7 %. This
bound is why the small sites below were not built.

## What was built

Each key is read per frame through `pzopt.AllocAb`, so it alternates inside a run (`devGtAlternateKeys=<key>`;
`allocNoop` is a placebo). Override edits are described in `docs/override-edits.md`, section "Allocation pass".

- `allocOwn` (pzopt only):
  - The horde batch's palette compare reads both buffers through one address-space segment made once. Before, it made a
    duplicate buffer and a memory segment per side per compare.
  - The input recorder (harness only) reads pad state at absolute addresses.
  - The pool statistics flush walks a list instead of an identity-map iterator.
- `allocStreams`:
  - The tree pass's stencil-rectangle test and pzopt's tree rule use indexed loops: same float tests, same order, same
    early return.
  - The character property copy runs the stock loop body through `HashMap.forEach` with a per-thread visitor: same
    table order, no iterator.
- `allocStrings`: the vehicle draw's two GL error checks are skipped. They return at once in this game; only their
  varargs arrays were made.
- `allocBoxing`: the zombie states' tick counter (WalkToward, ZombieIdle, PathFind) is boxed from a table of the Longs
  0-16383. Same values, shared objects.
- `allocScratch`: the clothing alternate-model test passes a constant tag array instead of building a varargs array per
  call.
- `allocItemWeight`: a composed food's ingredient weights come from a per-type cache. Stock created a whole item per
  ingredient on every weight read (constructor, translation formatting, script copies), and the inventory weight is read
  every frame. The sum runs in the same order with the same float operations.
- New overrides: Food, Clothing, ZombieIdleState, PathFindState. One decompiler fix in ZombieIdleState: a fully
  qualified class name was shadowed by a local variable named `zombie`.
- Tools:
  - `pzopt.AllocStats` (`devAllocCensus`): exact bytes a frame per thread group, and per thread each second.
  - `harness/allocsum.py`: MB/s by thread, paired bytes, gc.log pauses, and the frames hit by a pause.
  - `harness/jfr-alloc.java`: sites by cause; `--group N --phase 0|1` splits the samples by alternation phase.

## Measurements

### Allocation removed, by site

JFR samples split by the alternation phase of each site's own group: runs mc-alloc-abj-lou-20261205-184210 (Louisville)
and mc-alloc-ab-town-20261205-182439 (town). Group 1 = own / streams / strings / scratch at 230 ms; group 2 =
boxing / itemWeight at 370 ms. MB/s off → on:

| Site | Louisville | Town |
|---|---|---|
| horde palette compare (`allocOwn`) | 6.54 → 0 | 0.89 → 0 |
| composed-food weight (`allocItemWeight`) | 7.01 → 0 | 12.78 → 0 |
| zombie tick counters (`allocBoxing`) | 5.27 → 0.01 | 0.11 → 0 |
| input recorder (`allocOwn`, harness only) | 2.75 → 0 | 9.73 → 0 |
| character property copy (`allocStreams`) | 1.85 → 0 | 0.91 → 0 |
| stencil tests (`allocStreams`) | 1.89 → 0 | 5.91 → 0 |
| clothing tag array (`allocScratch`) | 1.00 → 0 | 3.15 → 0 |
| pool statistics flush (`allocOwn`) | 0.38 → 0 | 1.32 → 0 |
| vehicle GL checks (`allocStrings`) | 0 | 0.52 → 0 |
| whole process, group 1 | 94.8 → 70.3 | 99.1 → 71.4 |
| whole process, group 2 | 88.5 → 76.8 (includes the dev check's own items) | 92.3 → 78.3 |

### Exactness

- `devItemWeightCheck` compares the cached weight with the stock computation in the same call: 16,852 calls, 0
  differences, in Louisville.
- `AllocOwnTest`: 20,000 palette compares, the pad reads and the boxes are identical to the stock answers.
- The other groups are exact by construction (same operations, same order). No in-game dual check was built for them.

### Game-thread time

Paired, 95 % CI:

| Run | Group 1 | Group 2 |
|---|---|---|
| Louisville (mc-alloc-ab-lou-20261205-181136) | +0.080 ± 0.311 ms | +0.047 ± 0.377 ms |
| Louisville with JFR (mc-alloc-abj-lou) | +0.226 ± 0.380 ms | +0.104 ± 0.417 ms |
| Town drive (mc-alloc-ab-town) | +0.028 ± 0.042 ms | −0.073 ± 0.078 ms |

None is resolvable. Per-frame allocated bytes are too bursty in Louisville to pair: the CI is ±150 KB a frame.

### Collector × allocation factorial

Louisville, 2 runs per cell, interleaved: mc-alloc-gc-{p,t}-{off,on}-{1,2}. p = plain G1, t = players' tuned G1
(13 flags, among them a 5 ms pause goal, young generation 2-4 %, MaxTenuringThreshold 0); on = all six keys.

| Cell | fps | p99.9 ms | max ms | frames > 16.7 ms | pauses a minute | pause ms in 25 s |
|---|---|---|---|---|---|---|
| plain, keys off | 186.9 / 199.6 | 30.4 / 26.5 | 52.0 / 60.6 | 43 / 15 | 19.2 / 12.0 | 103 / 86 |
| plain, keys on | 184.8 / 186.9 | 28.8 / 26.5 | 48.3 / 46.8 | 30 / 20 | 12.0 / 12.0 | 97 / 101 |
| tuned, keys off | 191.8 / 202.0 | 22.4 / 22.7 | 26.2 / 30.6 | 27 / 27 | 74.4 / 69.6 | 129 / 124 |
| tuned, keys on | 203.7 / 175.3 | 20.0 / 32.7 | 31.2 / 38.3 | 13 / 32 | 50.4 / 57.6 | 88 / 109 |

- **Collector, 4 runs a side.** Tuned 193.2 fps against plain 189.6. The max frame is lower in every tuned run (mean 31.6
  against 52.0 ms) and p99.9 is 24.4 against 28.0. Tuned pauses peak at 6.6-14 ms, plain ones at 35-41 ms.
- **Keys, 4 runs a side pooled.** Frames over 16.7 ms 28.0 → 23.8, p99.9 25.5 → 27.0, fps 195.1 → 187.7. All inside the
  run-to-run spread.
- **Keys under tuned G1.** 72 → 54 pauses a minute (−25 %), and frames over 8.33 ms hit by a pause 29.5 → 24.

### Existing key `renderPoolMax=16384`

Run mc-alloc-pool-lou-20261205-203110, against the census run: the 60-bone palette site fell from 1.91 to 1.29 MB/s and
the character-draw thread from 8.5 to 7.0 MB/s.

## Not built, and why

| Site | MB/s (Louisville / town) | Reason |
|---|---|---|
| `Enum.values()` clones (blending, character mask, generator) | 0.74 / 0.68 | Hard bound below the bar: ≤ 0.8 % of the rate, ≤ 0.002 ms a frame |
| ShaderParameter Float boxing | 2.6 / 0.5 | The parameter keeps its value as a boxed Float. Removing it needs an override of the parameter's value representation |
| sprite slot re-creation (released 8 a frame past the used count, then made again) | 0.67 / 2.6 | Needs a new override; ≤ 2.5 % of the rate |
| our near-vehicle grid | 0.25 / 0.49 | A per-frame immutable grid shared with worker threads; reusing it needs a lifetime guarantee |
| `gcSlack` | n/a | Not re-measured: it only acts at a frame cap, and every run here is uncapped |

## What changes for players, Lua mods and multiplayer

- All keys are exact in what the game computes, except one difference under `allocItemWeight`: stock drew one random
  number per ingredient per weight read (the thrown-away item's id), and with the key on those draws do not happen.
- A mod that changes an item script's weight after the first weight read would see the old weight until restart. A guard
  against this is not built.
- No Lua path is touched.
- Multiplayer computes the same weights and tick values.

## Recommendations

- `allocItemWeight`, `allocOwn`: candidates for default on. `allocItemWeight` is the maintainer's call because of the
  random-draw difference.
- `allocStreams`, `allocScratch`, `allocBoxing`, `allocStrings`: exact options. Their measured value is the allocation
  rate and, under tuned G1, the collection count, not frame time.
- `renderPoolMax`: no gain, stays 0.
- `gcG1Tuned` (players' default): keep. Same fps, much lower worst frames.
- Future tail measurements should pass the tuned G1 flags. The standard `--gc g1` is plain G1 and overstates the
  collector's worst frames.

## Open

- In-game dual checks for the by-construction groups.
- A guard for runtime weight changes in the item-weight cache.
- Town drive tails 3 runs a side.
- The flip and the Mac (laptops were not part of this pass).
