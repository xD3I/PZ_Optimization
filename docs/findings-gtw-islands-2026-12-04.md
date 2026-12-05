# Serial islands on the game thread (gtw-islands, 2026-12-04, Build 42.23 RC1 `1abdfefce2`)

Branch `gtw-islands` (from `port-42.23`), worktree `~/pzopt-wt/gtw-islands`. Four leftovers of the game thread were measured: the chunk hand-off's recalc phase, the animals' line of sight, the world and object updates outside the zombie flight, and chunk unloads. Each was measured with paired within-run alternation (GtAb, ABBA) against an A/A placebo in the same run, then judged by the pass's bar: a gain under 0.2 ms of game-thread time a frame in the target scene is a "no".

**Resolution.** The desktop monitor was off. Runs before 05:10 opened a 2400x1350 window: they are marked PILOT and are not compared with anything else here. Every other number comes from wrapped runs (`--wrap "gamescope --backend headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"`, with `resolution=5120x2160` in each run's pzopt-bench.out).

**Louisville verification.** `--record` cannot work without a monitor, so the settle-frame check was not possible. Every Louisville run was instead verified by:
- `see_all=false`;
- `bake_counters` not flooded (strongMarks 5,800-5,834, strongPastBudget 0);
- a complete route;
- an fps in range (175 fps plain, 147 with the checks on).

**Configuration:** the pass standard (brief.md "Config": uncapped, enhancements off, tiered zombie updates, G1, an empty menu file).

**Scenes:**
- Louisville: `--preset louisville`, 25 s route.
- Town drive: path `8010,11204.5/8106,11204.5/8106,11965.5`, 120 km/h, maximum zoom.
- Town loop: the Rosewood loop of `harness/CLAUDE.md`, once and twice.
- Cows: the steady scene with `--flag animals=40:cow`.

### Summary

| Item | Scene | Per frame now | Change | Paired A/B (placebo) | Slow frames it could rescue | Verdict |
|---|---|---|---|---|---|---|
| Animals' sight, `animalLosSnapshot` (existing, off) | Louisville | animalLos 0.348 ms | 0.348 → 0.141 ms | animalLos −226 ± 32 µs (+22 ± 11); scheduler update −212 ± 40 (+91 ± 55); logic −192 ± 122 (+158 ± 155) | removing all of animalLos: 58 of 451 frames over 9 ms, 1 of 16 over 16.7 ms | clears the bar; measured exact; maintainer decision |
| `animalLosSnapshotExact` (new, off) | Louisville, PILOT | — | +112 ± 19 µs over the plain snapshot | — | — | net about 0.11 ms: under the bar |
| Hand-off recalc, `handoffRecalcParallel` (existing, off) | town drive | islRecalc 0.016 ms | 159 → 168 µs a phase | −1.7 ± 3.2 µs a frame (+3.6 ± 3.0) | removing the whole phase: 18 of 81 over 9 ms, 0 of 8 over 16.7 ms | dead end |
| Hand-off recalc | Louisville | islRecalc 0.026 ms | — | — | removing it: 23 of 451 over 9 ms, 0 of 16 over 16.7 ms | dead end |
| World and object updates outside the flight | Louisville | about 0.27 ms over about 20 items | — | — | — | nothing reaches 0.2 ms |
| Chunk unloads | Louisville | islUnload 0.012 ms | — | — | removing them all: 7 of 451 over 9 ms, 4 of 16 over 16.7 ms | dead end (cannot be prepared off-thread) |
| Chunk unloads | town drive | islUnload 0.007 ms | — | — | removing them all: 1 of 81, 0 of 8 | dead end |

**Noise floor** (the placebo groups at 5120x2160):
- ±11-13 µs on the animal sections;
- ±3 µs on the hand-off recalc column (islRecalc);
- ±40-55 µs on the scheduler update;
- ±120-155 µs on the game-thread update (logic);
- ±180-310 µs on the whole game-thread CPU.

The share of frames over 9 ms differs by about 0.6 percentage points between the two halves of a placebo in Louisville.

### 1. Chunk hand-off recalc phase (`handoffRecalcParallel`)

**What exists.** `handoffRecalcParallel` (f8-handoff, 2026-10-14) is a read-only precompute: the frame workers compute the collide, path and vision bits of one chunk's border square pairs (fork-join), and the game thread writes them. It needs no colouring, because the workers write nothing shared.

**Colouring.** A colouring is only needed to run the *writing* phase concurrently. The phase writes:
- for each square: its matrices, its 10 neighbour pointers, nav, its properties and its solid-floor cache;
- for each recomputed square, its chunk object as well: `checkLightingLater_AllPlayers_OneLevel`, `checkPhysicsLater`, `collision.clear()` and `puddles.recalc`. For a border square that chunk is the neighbouring chunk.

Its reads reach 2-3 squares: the diagonal "between" squares, the level below, and sloped edges. So chunks handed off at the same time must be at least 3 chunks apart: a mod-3 colouring in x and y, 9 colours.

Handing off several chunks at once breaks this pass's Lua rule:
- Chunk B would become visible in the chunk map, and its squares reachable from Lua, before chunk A's `LoadGridsquare` / `LoadChunk` events ran.
- Today a handler always sees chunks in their stock order.

Colouring segments inside one chunk would first need the chunk-level writes above to be deferred.

**The numbers say it is not worth building.** What the whole phase costs:
- Town drive: 0.016 ms a frame (159 µs mean a phase, max 1.2 ms).
- Louisville: 0.026 ms a frame (0.47 ms in the 239 frames that have one, max 1.55 ms).

Even removing the phase *entirely* is a small upper bound:
- Town drive: 18 of the 81 frames over 9 ms would fall under 9 ms, and none of the 8 frames over 16.7 ms.
- Louisville: 23 of 451 and 0 of 16.
- A realistic parallel speed-up would rescue about half of that (halving the phase: 10 / 0 on the drive, 11 / 0 in Louisville).

**The existing parallel key on 42.23** (town drive, alternating against `islandsNoop`):
- 168 µs a phase with it (1,060 phases) against 159 µs serial (1,104 phases);
- the recalc column paired −1.7 ± 3.2 µs a frame (placebo +3.6 ± 3.0).

The check run's per-chunk timings show the fork costs 79-160 µs a chunk. Only chunks with 1,600 or more border pairs (10 % of chunks) could gain.

**Exactness on 42.23.** Settings: `devHandoffRecalcCheck=true`, `handoffRecalcParallel=true`, `handoffRecalcParallelMin=0`, so every chunk takes the parallel path. Each chunk then runs the stock path on the restored squares, and the two are compared field by field and as sets of recomputed squares.

| Run | Chunks checked | Mismatched squares | Recompute-set differences |
|---|---|---|---|
| Louisville (gtw-isl-lou-w2chk) | 751 | 0 | 0 |
| Town loop (gtw-isl-loop-w4chk) | 3,450 | 0 | 0 |
| Town loop twice (gtw-isl-loop2-w5chk) | 7,205 | 0 | 0 |
| **Total** | **11,406** | **0** | **0** |

**Verdict:** dead end. Leave `handoffRecalcParallel` off. No colouring was built: it would break the Lua event order, and it could not clear the bar even with a perfect speed-up.

### 2. Animals' line of sight (`animalLosSnapshot`)

**Setting.**
- IsoAnimal extends IsoPlayer, so with entityUpdatePlayerFirst every animal updates in place in the scheduler's bucket loop.
- Each animal's line-of-sight update (updateLOS) walks the whole cell object set, about 2,600 entries in Louisville.
- The snapshot (existing key, off) builds that walk's zombie positions and filters once per scheduler frame.
- It is an intended edit: an animal reads the zombies as they were at the frame's first animal update instead of at its own.

**Cost** (Louisville, run gtw-isl-lou-w1; the snapshot alternates every 230 ms, `islandsNoop` every 370 ms):

| Section | Off | On | Paired difference | Placebo paired |
|---|---|---|---|---|
| animalLos | 0.348 ms | 0.141 ms | −226 ± 32 µs | +22 ± 11 µs |
| In-place animal updates | 0.393 ms | 0.181 ms | −233 ± 33 µs | +24 ± 13 µs |
| Scheduler update | 1.397 ms | 1.199 ms | −212 ± 40 µs | +91 ± 55 µs |
| Logic (game-thread update) | 3.00 ms | 2.79 ms | −192 ± 122 µs | +158 ± 155 µs |
| Game-thread CPU | 5.63 ms | 5.40 ms | −277 ± 180 µs | +224 ± 314 µs |

The frame tails of the two halves are within the placebo's own spread:
- On vs off: frames over 9 ms 9.89 vs 10.77 %, over 16.7 ms 0.45 vs 0.28 %, p99 13.5 vs 13.7 ms, p99.9 27.9 vs 26.1 ms.
- The placebo's halves: 10.62 vs 10.03 % over 9 ms, 0.41 vs 0.32 % over 16.7 ms.

So the gain is in the mean. Removing animalLos entirely would bring 58 of the 451 frames over 9 ms under 9 ms. In the cows scene (PILOT) the animals' sight is only 0.029 ms and the snapshot saves 23 µs: there are few objects to walk.

**How stale can it be? Measured: never, in these scenes.** The new dev key `devAnimalLosSnapshotCheck` walks the live set at each animal's own moment and compares it with the snapshot:
- the membership and kind of every entry;
- each zombie's position;
- for a zombie whose values differ, the decisions the animal would take from it: the level filter and, for an animal that flees zombies, the 10-square test and the distance handed to `spotted()`.

| Run | Walks checked (plain snapshot) | Entries | Stale walks |
|---|---|---|---|
| Louisville (gtw-isl-lou-w2chk) | 17,547 | 45.0 M | 0 |
| Cows (gtw-isl-cows-w6chk) | 320,520 | 13.1 M | 0 |
| Louisville, PILOT (gtw-isl-lou-snapchk) | 10,180 | 28.4 M | 0 |

**Why it reads exactly.** In the 42.23 default frame (entityUpdatePipeline + playerFirst, a combined frame):
- The bucket loop only queues zombies: no zombie updates between two animals' sight walks.
- Players update before the first animal; animals and vehicles update in place.
- A zombie added or removed changes the set's size, and the snapshot already rebuilds on that.

So the only way an animal can read something different is an in-place update of another entity that writes a zombie.

**What can still differ (the statement for the approval).** An animal can read a zombie's position, level, square or grapple flag as it was before an in-place update earlier in the same frame's bucket loop.
- Today that update is a vehicle's (a car moving a seated character, or a vehicle part's Lua), or a zombie updating in place when the frame is not a combined one (entityUpdatePipeline off).
- The staleness is at most one frame's update order: the zombie as it stood at the frame's first animal.
- It only changes what that animal reacts to in that frame: whether a zombie within 10 squares makes it flee, and the distance that sets its alert.
- Players are always read live.
- 0 such cases were found in 338,067 checked walks at 5120x2160.

**`animalLosSnapshotExact`** (new key, off) closes that gap:
- How it works: the bucket loop marks the snapshot dirty after any in-place update of something that is not an animal, and the cell object set's add counter joins its size.
- Cost: +112 ± 19 µs a frame over the plain snapshot (PILOT Louisville), because vehicles between animals trigger a rebuild at about 60 % of the walks. Its net gain, about 0.11 ms, is under the bar.
- A narrower, cheaper trigger cannot be proven exact: `BaseVehicle.update` moves its seated characters and runs its parts' Lua.

The two exact alternatives from the October passes, `animalLosWalk` (0.39 → 0.25 ms) and `animalLosSkip` (0.57 → 0.49 ms), are both off and smaller.

**Verdict:** `animalLosSnapshot` is the only item of the package that clears the bar (−0.21 to −0.23 ms a frame in Louisville). It is a candidate for default on, but it is an intended behaviour difference, so it is the maintainer's decision.

### 3. World and object updates

New dev timers write per-frame columns to pzopt-gtab.out (only when GtAb.TIMING is on):
- islCellUpdate and islWorldRest, in IsoWorld.updateWorld;
- the bucket loop's in-place updates by kind (animals, players, vehicles, other).

Louisville, the snapshot-off half of gtw-isl-lou-w1, ms a frame:

| Part | ms a frame |
|---|---|
| IsoCell.update (islCellUpdate) | 1.83 |
| — scheduler update | 1.40 |
| —— in-place animals (their sight 0.35) | 0.39 |
| —— in-place players (their sight 0.14) | 0.25 |
| —— in-place vehicles | 0.06 |
| —— zombie collection / flight join / separation | 0.77 / 0.34 / 0.15 |
| — scheduler startFrame (classification) | 0.16 |
| — the rest of IsoCell.updateInternal (items, objects, static updaters, vocals, removals) | about 0.27 |
| Regions + halo text + collision contacts (islWorldRest) | 0.007 |
| Postupdate | 0.67 |
| Chunk map / population manager / lighting | 0.13 / 0.07 / 0.12 |

The 250 Hz stack profile (PILOT run gtw-isl-lou-prof1) splits the "rest" into many items, none above about 1 % of the game thread (about 0.05 ms):
- zombie vocals: 0.9 %;
- the batch-safety test: 1.1 %;
- IsoObject, item and dead-body updates: under 0.7 % together.

The serial residue of the zombie update (busy zombies inline 0.06 ms, the flight's join, the collection) belongs to the fanout package.

**Verdict:** apart from the animals' sight (section 2), no recomputation here reaches 0.2 ms, so nothing was made change-driven.

### 4. Chunk unloads

Timers: the existing dev timers (the "chunk removal" lines from IsoChunk.removeFromWorld, ChunkShiftTimer) plus the new per-frame column islUnload.

| | Louisville (w1) | Town drive (w3) |
|---|---|---|
| islUnload a frame | 0.012 ms | 0.0067 ms |
| Frames with a removal | 30 (mean 1.69 ms, max 4.60) | 114 |
| Removals logged (over the logging threshold) | 102, 33.2 ms | 64, 18.2 ms |
| Per-square clean-up | 20.4 ms (12,574 squares, 1.6 µs each) | 14.0 ms (11,553 squares, 1.2 µs each) |
| Zombies handed to the population manager | 7.3 ms | 0.9 ms |
| Vehicles and render / collision and animals / save and pathfind | 3.8 / 1.3 / 0.4 ms | 1.4 / 1.2 / 0.6 ms |
| Worst chunk shift | 5.05 ms (row removal 4.92) | 5.85 ms (row removal 5.65) |
| Removing all unloads: frames over 9 ms rescued | 7 of 451 | 1 of 81 |
| Removing all unloads: frames over 16.7 ms rescued | 4 of 16 | 0 of 8 |

**Can part of it be prepared off the game thread?** No. Every step of the per-square loop writes shared game state:
- the rain manager (`RainManager.RemoveAllOn`), water and puddles;
- the room's and the zone's square lists;
- each moving object's `removeFromWorld`: cell lists, the population manager, cancelling its pathfinding request, the vehicle database and meta;
- each object's `removeFromWorldToMeta`: global managers, some of which reach Lua;
- `disconnectFromAdjacentChunks`: the neighbours' pointers;
- `softClear`: the object pools.

The zombie part calls the native population manager under its save lock. The only read-only work (finding which squares hold objects) is trivial. Deferring the removal itself was ruled out earlier: the chunk's slot is reused by the shift.

**Verdict:** dead end with numbers.
- The mean is 0.007-0.012 ms a frame, and nothing that could leave the thread is exact.
- In Louisville, unloads do sit in 4 of the 16 frames over 16.7 ms (2.4 ms mean there), the one place they touch the tail.
- The real lever there would be the row removal of a chunk shift (up to 5-6 ms in one frame). Spreading that over frames is a behaviour change (chunks stay loaded longer), not a preparation.

### Changes in the worktree (none committed)

- `pzopt.Config`: `animalLosSnapshotExact` (off) and `devAnimalLosSnapshotCheck` (dev, off).
- `pzopt.AnimalLosSnapshot`: the exact mode (dirty flag + set version) and `check()` with its periodic census line.
- `pzopt.IslandsAb` (new): GtAb bit 41 with the names `islandsNoop` (placebo) and `animalLosSnapshotExact`.
- `pzopt.GtAb`: new columns islRecalc, islHandoffs, islUnload, islUnloads, islCellUpdate, islWorldRest, islAnimals, islPlayers, islVehicles, islOtherInPlace; its parse now asks IslandsAb.
- `pzopt.HandoffRecalc.stat`: adds each recalc phase to its columns.
- `pzopt.CellObjectSet`: now also installed for `animalLosSnapshot` + `animalLosSnapshotExact`.
- Overrides, every changed line marked `// pzopt:`:
  - `IsoAnimal`: the check hook;
  - `MovingObjectUpdateSchedulerUpdateBucket`: the in-place timers by kind and the exact mode's invalidation;
  - `IsoWorld.updateWorld`: timers;
  - `IsoChunk.removeFromWorld`: the unload column.
- `tests/pzopt/IslandsAbTest.java`.
- `docs/override-edits.md`: new section "Serial islands pass".
- Last build: gtw-islands-b4 (audit 0 mismatches over 9,628 unedited methods; `scripts/test.sh` passes).

### Runs (all in `~/pzopt-wt/gtw-islands/harness/runs/`)

| Run | Resolution | What it measured |
|---|---|---|
| gtw-isl-lou-prof1-20261204-040941 | 2400x1350, PILOT | Louisville, 250 Hz profile, snapshot vs the bakePrepParallel placebo |
| gtw-isl-lou-snapchk-20261204-045254 | PILOT | Louisville, snapshot check, exact mode alternating |
| gtw-isl-cows-snap-20261204-050915 | PILOT | cows, snapshot vs islandsNoop |
| gtw-isl-lou-w1-20261204-052327 | 5120x2160 | Louisville timing: snapshot vs islandsNoop; breakdown; recalc; unloads |
| gtw-isl-lou-w2chk-20261204-053730 | 5120x2160 | Louisville: snapshot check + hand-off check |
| gtw-isl-town-w3-20261204-055307 | 5120x2160 | town drive: handoffRecalcParallel vs islandsNoop; recalc; unloads |
| gtw-isl-loop-w4chk-20261204-060545 | 5120x2160 | town loop: hand-off check |
| gtw-isl-loop2-w5chk-20261204-061755 | 5120x2160 | town loop twice: hand-off check |
| gtw-isl-cows-w6chk-20261204-063239 | 5120x2160 | cows: snapshot check |

### Maintainer decisions

1. **Turn `animalLosSnapshot` on by default?** It saves 0.21-0.23 ms a frame in Louisville (5120x2160) and read 0 stale entries in 338,067 checked walks. The behaviour difference is the one stated in section 2: an animal may see a zombie where it stood before a vehicle's in-place update earlier in the same frame.
2. Nothing else asks for a decision. `handoffRecalcParallel` and `animalLosSnapshotExact` stay off; both are under the bar.
