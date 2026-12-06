# Lithium's entity side and C2ME's SIMD math on the zombie simulation (mc-entity, 2026-12-05)

Package `entity` of the Minecraft-mod techniques pass. Build 42.23.0-RC2 (`a394c913e1`), branch `mc-entity` from master
`4a32f003`, worktree `~/pzopt-wt/mc-entity`. Every run is wrapped (headless gamescope, 5120x2160) in the pass's standard
configuration (uncapped, Enhancements off, tiered zombie updates, G1). Two new keys, both off by default, both exact:
`actionEvalChange` and `boneMathFast`. No default changed, no menu entry.

## Result

The census settles most of the package before any build. In Louisville (about 1,400 zombie updates a frame, game thread
5.8 ms) every code path this package attacks costs the game thread 0.17 ms a frame or less, because the earlier passes
already moved the zombie simulation onto the frame workers (`actionEvalParallel`, `separateParallel`, `animBonesParallel`,
the postupdate stream). No technique here can reach the 0.2 ms game-thread bar on the desktop. What they can save is worker
CPU, which becomes frame time only where the CPU is saturated (the laptops, not part of this pass).

Two techniques were built and measured by their own per-call timers inside one run each. The frame-time A/A of a Louisville
alternation run resolves about 0.4-0.5 ms, far above anything here.

- `actionEvalChange=2` (Lithium's AI memory-change tracking, done with witnesses): 44 % of the worker-side transition
  evaluations skipped, 8 % less worker time per evaluation (-173 +- 167 ns of 2,164), -0.093 +- 0.060 ms of worker CPU a
  frame. Dual check: 0 mismatches in 3,225,517 checked contexts (Louisville 3,053,814, town drive 100,498, spin 71,205). The
  first draft, which re-read every variable of the state, saved only 1.5 %: the check cost what the skip saved.
- `boneMathFast` (C2ME's native math, scalar half: the skin palette stored in one bulk put): 547 -> 260 ns a palette store
  (-234 +- 38 ns, -52 %), -0.126 +- 0.060 ms of worker CPU a frame. Bit-identical (unit test).

The Vector API version of the bone matrix product (C2ME's SIMD math) is 47 % slower than stock as a drop-in on the game's
`Matrix4f` objects: copying 32 fields in and 16 out costs more than the 16 four-lane operations save. It is 41 % faster only
on `float[]` storage, which the skeleton does not use, so its in-game upper bound is about 0.08 ms of worker CPU a frame.

## Census

Louisville, async-profiler 1 ms CPU sampling over the 25 s route, run `mc-entity-census-lou-20261205-164902`.
Inclusive ms a frame (160 fps under the profiler; `harness/entcensus.py`). Game thread 5.81 ms CPU, frame workers 8.69
(8 x 1.09), character-draw pool 0.63, render thread 2.10.

| # | What the technique attacks | Game thread | Workers | Already there | Game-thread upper bound of the gain |
|---|---|---|---|---|---|
| 2 | action-state transition evaluation (`ActionStateContainer.evaluate*`) | 0.068 | 0.927 | `actionEvalParallel`, `actionConditionFast`, `actionSnapshotFilter`, `postupdateFuse` | ~0.14 (game-thread evaluations 0.068 + the stream join wait `z_join` 0.075; the apply, 0.215, is untouched) |
| 3 | separation's neighbour walk (`pzoptSeparateCompute`: edge mask 0.27 w, the walk itself 0.27 w, solid memo 0.14 w) | 0.152 | 0.754 | `separateFast`, `separateParallel`, `separateEdgeCache`, `SeparateMask`, `separateMemo` | 0.168 (the whole `z_sep` section) |
| 3 | vehicle neighbours (`getNearVehicle`, `isVehicleBetween`) | 0.074 | 0.138 | `nearVehicleGrid`, `vehicleCull` | 0.074 |
| 4 | `LosUtil.lineClear*` (every caller) | 0.004 | 0.002 | animal LOS snapshot, `playerLosFast` | 0.006 (all threads) |
| 5 | `getGridSquare` family (IsoCell / IsoChunkMap / IsoChunk) | 0.098 | 0.209 | `lookupMemo`, `mapCellFast` (neither is square access) | 0.098 |
| 6 | trig (Math / StrictMath / FdLibm sin, cos, atan2, acos; `IsoDirections.fromAngle`) | 0.011 | 0.056 | none | 0.015 (all threads 0.13 with the sqrt helpers) |
| 7 | per-update checks in `IsoGameCharacter.updateInternal`: `checkSCBADrain` (walks the worn items) 0.017 g / 0.022 w, `updateFalling` 0.017 / 0.040, a synchronized `Vector.isEmpty` 0.015 / 0.028, Moodles 0.016, BodyDamage 0.022 | ~0.09 | ~0.09 | `bodyModelCache`, `emitterIdleSkip`, `stateParamMemo`, `lightSwitchCheckFrames` | each check < 0.05; the largest one a dirty flag could replace (SCBA) 0.017 |
| 8 | network-only state in single player (`NetworkZombieAI`, `NetworkCharacterAI`, ...) | 0.010 | 0.015 | stock guards most with `GameClient.client` | 0.010 |
| 9 | bone math (`AnimationPlayer` update); of it `Matrix4f` operations 0.41 w (mul 0.19, palette store 0.13) | 0.154 | 1.680 | `animBonesParallel`, `lazyPose`, `skinTransformsPrecompute`, `skinPalettePrecompute`, `boneIndexCache` | ~0.2 (game-thread bone work 0.154 + the join in `finishAnimation` ~0.05) |

The inclusive time of a code path is a hard upper bound of what any rewrite of it can save. For techniques 4, 5, 6 and 8 it
is 0.006-0.10 ms on the game thread, below the bar by a factor of 2 to 30, so they were not built. Techniques 3 and 7 are
bounded at 0.17 and 0.017 ms.

Side finding: the frame workers spend about 0.3 ms a frame on inflated monitors. The collision lock
`UpdateBatch.collideLockNeeded` behind `PolygonalMap2.resolveCollision` takes 0.087, pool releases 0.08,
`WorldSoundManager.getBiggestSoundZomb` / `getSoundZomb` 0.04. These are not this package's techniques; they are listed for
whoever owns the zombie update stream.

## What was built

### `actionEvalChange` (int 0-3, default 0; `pzopt.EvalMemo`, `ActionContext`, `CharacterVariableCondition`)

Only the worker-side evaluation of `actionEvalParallel` (`ActionContext.pzoptEvaluateInner`) is touched; a game-thread
evaluation is stock. Single player only, like `actionEvalParallel`.

- Mode 1: one read per variable per evaluation. A state's conditions name the same variables again and again. The first
  operand naming a variable reads it as before (the game thread's snapshot value, else the typed slot read) into a
  per-thread table; later operands of the same evaluation take it from there. Louisville: 25.5 operands asked, 16.6-18.7
  read per evaluation.
- Mode 2: after an evaluation that changed nothing, the context keeps, per transition of its root state, the operand values
  of the first condition that transition failed at (its witness). The witness is found again through the table, so nothing
  is read twice. The next evaluation in the same root state reads only the witness operands and skips the transitions when
  all are equal: a condition's result is a function of its two operand values, so each transition still fails at its
  witness and nothing passes. These never skip:
  - states with an event condition, a Lua condition, or a `transitionOut` transition (its target is the previous state,
    which is not kept);
  - a context whose witnesses changed four evaluations running, for the next 32 evaluations.
- Mode 3: the first draft of mode 2, keeping every variable the state names. Kept for the record; no reason to use it.

Lithium versions the brain's memories at their writers. Here the operands are mostly callbacks computed from fields on
demand (distances, target tests), so there is no writer to version: the change signal has to be the value itself, read on
every evaluation. The witness makes that read cheaper than the evaluation it replaces: one condition a transition instead of
every condition up to the first failing one.

### `boneMathFast` (boolean, default false; `pzopt.BoneMath`, `AnimationPlayer.pzoptStorePalette`)

The worker-side palette store of `skinPalettePrecompute` wrote each bone matrix with `Matrix4f.store(FloatBuffer)`: sixteen
relative puts into a direct buffer, each with its bounds bookkeeping and a memory-session check. With the key on, the
matrices go into a per-thread `float[]` in the same column order and the buffer takes them in one `put`. The same floats land
at the same positions and the buffer ends at the same position (`tests/pzopt/BoneMathTest`, raw bits, including -0.0, NaN
payloads and infinities).

### Instruments

- `devEntCensus` + `pzopt.EntTiming`: `e_*` columns appended to `pzopt-gtab.out`. They read zero unless the key is on and a
  `devGtAlternate` run writes rows. They count worker evaluations and their ns, skips, operands asked / read, kept sets and
  operands, palette stores and their ns. `harness/entab.py <run> [--group 1|2]` prints them per alternation phase with the
  paired segment differences and 95 % intervals.
- `pzopt.EntityAb`: the pass's keys on GtAb bit 47 (`entNoop` is the A/A placebo, plus `actionEvalChange`,
  `boneMathFast`, and names reserved for the unbuilt techniques).
- `harness/entcensus.py <run>`: the census above from an `--asprof event=cpu,interval=1ms,threads` run (inclusive ms a
  frame per thread group, hottest leaves, `--callers`, `--match`).
- `tools/BoneMathBench.java`: the off-line micro-benchmark of the bone matrix variants on the game's JRE. It needs
  `--add-modules jdk.incubator.vector`, and the game's JRE has no source launcher, so compile it with javac 25+ first.

## Measurements

All are in-run alternation. Louisville and the dual checks are read with `harness/entab.py` (worker-side per-call timers)
and `harness/gtabsec.py` (frame).

| Run | Build | Arms | Result |
|---|---|---|---|
| `mc-entity-census-lou-20261205-164902` | b1 | asprof 1 ms; A/A `entNoop` 430 ms | census above; A/A paired wall +0.39 +- 0.85 ms, game-thread CPU +0.40 +- 0.81 (profiler on) |
| `mc-entity-ab1-lou-20261205-172953` | b2 | group 1 `actionEvalChange` (draft = mode 3) 230 ms; group 2 `boneMathFast` 370 ms | Draft: 3,089 -> 3,042 ns an evaluation (paired -49 +- 48), 43 % skipped, worker eval -0.040 +- 0.051 ms a frame. `boneMathFast`: 547 -> 260 ns a store (paired -234 +- 38), ~290 stores a frame, -0.126 +- 0.060 ms worker CPU a frame; game-thread CPU paired -0.22 +- 0.45 (noise). 195 fps |
| `mc-entity-ab2-lou-20261205-180544` | b3 | group 1 `actionEvalChange=2` (witness) 230 ms; group 2 `entNoop` A/A 370 ms; `devActionEvalCheck` on | 2,164 -> 1,963 ns an evaluation (paired -173 +- 167, -8 %), 44 % skipped, 20.3 witness operands a kept set, worker eval 0.893 -> 0.802 ms a frame (paired -0.093 +- 0.060). Game-thread CPU paired -0.018 +- 0.293 ms against the in-run A/A +0.079 +- 0.357 (gtabsec A/A +0.19 +- 0.49). Dual check: 3,053,814 contexts, 0 mismatches |
| `mc-entity-chk-town-20261205-185338` | b3 | town drive 120 km/h, both keys on, `devActionEvalCheck` | route complete; 100,498 contexts checked, 0 mismatches; ~4.3 worker evaluations a frame, 23 % skipped; 236 ns a palette store |
| `mc-entity-chk-spin-20261205-191029` | b3 | Rosewood spin, both keys on, `devActionEvalCheck` | route complete; 71,205 contexts checked, 0 mismatches; ~9 worker evaluations a frame, 28 % skipped |
| `mc-entity-simdbench2` (queue cmd) | - | micro-benchmark, game JRE (Zulu 25.0.5), CPU 2, 60 bones x 512 characters, warm best of 40 | `Matrix4f.mul` stock 7.15 ns; Vector API drop-in on the fields 10.50 (+47 %); Vector API on `float[]` 4.23 (-41 %); scalar `float[]` 10.47. Palette store: stock 4.73 ns a matrix, bulk 2.79 (-41 %), absolute puts 2.50 (-47 %). All bit-identical (mul then add in stock's order, no FMA) |

Every Louisville run was checked: 5120x2160, `see_all=false`, route complete, strongMarks 5,808-5,927 with
strongPastBudget 0 (not flooded), uncapped. The settle-frame picture check was not possible because wrapped runs cannot
record. No run was thrown away. The evaluation ns of ab2 (check on) are lower than ab1's (check off); compare inside a run
only.

## Verdicts

| # | Technique | Key | Verdict | Number (noise) |
|---|---|---|---|---|
| 1 | census | `devEntCensus` | done | table above |
| 2 | AI memory-change tracking | `actionEvalChange=2` | keep as an option (exact); no game-thread gain on the desktop; worth a laptop run | -8 % a worker evaluation (-173 +- 167 ns), -0.093 +- 0.060 ms worker CPU a frame; game thread -0.02 +- 0.29 ms (A/A +0.08 +- 0.36); census bound 0.14 ms; 0 mismatches in 3.23 M (three scenes) |
| 2 | (mode 1 alone) | `actionEvalChange=1` | not timed on its own (its effect is inside the mode-2 number) | reads 25.5 -> 16.6 an evaluation |
| 2 | (first draft) | `actionEvalChange=3` | no gain | -49 +- 48 ns an evaluation (-1.5 %) |
| 3 | typed / sectioned neighbour retrieval | (not built) | no gain possible at the bar | hard bound 0.168 ms game thread (whole `z_sep`), 0.074 for vehicles; worker side 0.75 ms. The squares' moving-object lists already are a one-square grid; the walk's cost is pointer chasing (0.27 ms w) and the edge test (0.27 ms w, already memoised) |
| 4 | ray casts | (not built) | no gain possible | hard bound 0.006 ms a frame, all threads (zombie sight reads the lighting engine's could-see bits, not `lineClear`) |
| 5 | square access | (not built) | no gain possible at the bar | hard bound 0.098 ms game thread (0.209 workers) |
| 6 | math tables | (not built) | no gain possible | hard bound 0.015 ms game thread, 0.13 ms all threads; a table cannot be bit-identical to `Math.sin` |
| 7 | change tracking of per-update checks | (not built) | no gain possible at the bar | largest replaceable check `checkSCBADrain` 0.017 ms game thread (0.039 all threads); all checks together ~0.09 |
| 8 | client-only skips | (not built) | no gain possible | hard bound 0.010 ms game thread (0.025 all threads) |
| 9 | bone math, scalar | `boneMathFast` | candidate for default on (exact, worker CPU only) | -52 % a palette store (-234 +- 38 ns), -0.13 +- 0.06 ms worker CPU a frame; game thread within noise |
| 9 | bone math, Vector API | (not built in game) | no gain as a drop-in; bounded otherwise | drop-in +47 % slower a matrix product; on `float[]` storage -41 %, at most ~0.08 ms worker CPU a frame. It needs the skeleton stored as `float[]` plus `--add-modules jdk.incubator.vector` in the launcher JSON (the game's Zulu 25.0.5 ships the module; it prints an incubator warning at start) |

## Exactness and behaviour

- `actionEvalChange=2`: `devActionEvalCheck` re-evaluates every batched context on the game thread without the table and
  compares the containers. 0 mismatches in Louisville (3,053,814; about half the frames ran the key, 44 % of those
  evaluations skipped), the town drive (100,498) and the Rosewood spin (71,205).
- `boneMathFast`: bit-identical by construction and by `BoneMathTest`.
- Neither key changes what the player sees or what Lua mods get. No callback is called more or less often on the game
  thread, because the snapshot of side-effecting callbacks is taken exactly as before. Multiplayer never takes the
  worker-side path.

## Open

- Laptop runs (flip, Mac): the only machines where the worker CPU these keys save is frame time. Not part of this pass.
- Mode 1 of `actionEvalChange` was not timed on its own.
- `devActionEvalCheck`'s `filterMisses` counter reads millions on master because it counts the `guardedCallbacks` names
  that `impureCallback` leaves out of the snapshot on purpose. `mismatches` is the number that matters (added to the pass's
  pitfalls).
