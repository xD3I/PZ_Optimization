# Findings: the merged tree of the game-thread wall pass (gtw-integ, 2026-12-04)

Build 42.23.0-RC1 (revision `1abdfefce2`), base `port-42.23` at `babd8c6f`. Worktree `~/pzopt-wt/gtw-integ`, branch
`gtw-integ`, nothing committed: every package sits in the index and working tree as a three-way merge. Final build
**b8**. Every run on the desktop (RTX 4090, 16 threads), wrapped in a headless gamescope at 5120x2160, no recording, the
pass's standard configuration (uncapped, `upscaler=off`, `enhancementsEnabled=false`, tiered zombie updates, G1, the
empty options file). From about 10:00 the maintainer was at the desk; outside load is reported per run.

## Summary

- **The tree holds all ten packages.** With every new key off it measures the same as the unchanged port build:
  four interleaved Louisville pairs, merged minus port +3.3 fps (95 % [-13.6, +20.2]); the update and draw-list
  sections and the console ERROR set match.
- **Every dual check reads 0 differences** on the final key set in Louisville, the spin (twice) and the town drive (b7,
  four runs).
- **The simulation-rate cap's leak check passes** with the cap alone and with E+Z beside it (b8, brawl, two runs). The
  nine fields the integration found in round 3a no longer change between steps.
- **E+Z on Louisville:** 160.3 → 212.2 fps (+32 %, five interleaved pairs, per pair +27 to +48 %). The game thread
  stays the wall at 97 % of a core.
- **E+Z plus `simRateHz=60 simInterp=true`:** 367.7 fps in Louisville (2 runs). That is ×2.26 over everything off. The
  GPU becomes the wall (88-90 %, the game thread waits 7 % on the render thread).
- **Elsewhere the cap and E add little:** the spin (+6 % E+Z, +2.5 % the cap) and the town drive (+2 %, cap ±0) are
  GPU-bound already.
- **Horde-shoot with Jev directing (6 runs):** every run cleared the horde and quit cleanly. 0 abnormal ragdolls, 0
  off-thread ragdoll calls. Jev rates EZ and EZC the same as off (0.97 / 0.95). EZC's clear times (40.9, 39.2 s) are
  inside both the 60 fps lock's and simcap's cap range.

## What the tree holds

Key sets used below:

- **E** (exact items): `tileRecordParallel animalLosSnapshot batchJoinWake waitTimerSlackNs=1000 luaSilentCombined`.
- **Z** (zombie tiers): `zombieOffscreenMin zombieOffscreenTier=2 zombieGroupTick` (`zombieTierLatch` left out).
- **C** (the cap): `simRateHz=60 simInterp=true`.
- **EZC** = E + Z + C.

| package | merged from | new keys (default) | left out |
|---|---|---|---|
| islands | worktree diff + files | `animalLosSnapshotExact` (off), `devAnimalLosSnapshotCheck` (off); gtab sections 49-58; `IslandsAb` | – |
| lua | worktree diff + files | `luaSilentCombined` (off), `devLuaSilentCheck` (off), `luaJitExclude` (""), `luaJitContain` (off), `devLuaCoverage` (off) | `.gtw-lua/` (scratch, "not for merging") |
| chars | worktree diff + files | `devCharDrawSkip` (off), `devCharDrawTiming` (0); `CharAb`, `CharRecord` | – |
| extract | worktree diff + files | `devExtractCheck` (0); gtab sections 59-68 (render map); `ExtractAb`, `ExtractCheck` | – |
| base | files only | none (`harness/gtgroups.py`) | `harness/gtw/{sub,chain}.sh` (gtw-base only) |
| lateapply | worktree diff + findings | `devStreamRace` (off), `devSettleOff` (off) | – |
| fanout | worktree diff + files | `batchInline` (off; sub-options `batchInlineUs` 50, `batchInlineTasks` 0, `batchInlineAsync` true), `batchWakeDirect` (off), `batchJoinWake` (off), `waitTimerSlackNs` (0), `waitWake` (off), `devBatchStats` (off; `devBatchStatsFrames` 30, `devBatchStatsEvery` 100), `devWaitStats` (off); `FanoutAb`, `BatchStats`, `WaitStats`, `TimerSlack` | `harness/asprof/` |
| record | r2 worktree diff, then the r2 → r4 snapshot difference | `devBakeRecordTrace` (off); fixes under the existing `tileRecordParallel` / `bakeRecordParallel` (both off); gtab sections 69-70; `BakeTrace` | – |
| simcap | r2 worktree diff, then the r2 → r4 snapshot difference + three files against the port | `simRateHz` (0), `simInterp` (off), `simLockFps` (true, acts only under the cap), `simStepNominal` (true, acts only under the cap), `devSimLeakCheck` (off), `devSimLeakRadius` (15), `devSimRateCycle` (""), `devSimRateCycleMs` (700), `devSimCapLog` (off), `devSimMotionLog` (off), `devShotLog` (off); `SimCap`, `SimCapAb`, `SimInterp`, `SimLeak`, `ShotLog` | – |
| ladder | worktree diff + files | `zombieLadder` (off; `zombieLadderTargetFps` 0, `zombieLadderNear` 8, `zombieLadderMaxDrop` 2), `zombieOffscreenMin` (off; `zombieOffscreenTier` 2), `zombieTierLatch` (off), `zombieRateFloor` (off; `zombieRateFloorHz` 60), `zombieSeparateScale` (off), `zombieGroupTick` (off), `devLadderCensus` (off), `devLadderTraceMod` (0), `devLadderForceTier` (-1 = off); `ZombieLadder`, `LadderAb` | – |

**Defaults.** No key's default changed. Every master key above is off. The non-zero values are tuning numbers under an
off master key, or sub-options that act only under the cap.

**Left out everywhere:**

- `harness/runs/`, `build/`, `harness/asprof/`, scratch folders;
- the two regenerated `src/lua/client/pzopt/pzopt_optimizations_{classes,dates}.lua` (build.sh rewrites them).

**Size and markers.** 50 tracked files changed and about 50 new files. Every changed override line keeps its
`// pzopt:` marker; the audit fails the build otherwise.

**Conflicts and their resolutions** (all kept both sides):

- `GtAb.java` parse block: one line per helper.
- `docs/override-edits.md`: one section per package. Record's r4 bullets went to the end of record's own section.
- `FBORenderCell` chunk loop: extract's render-map timer and record's bake-loop timer are nested.
- `GameWindow` after `renderInternal`: simcap's `SimCap.renderDone` comes first, then extract's post-frame timer.
- Semantic overlaps with no text conflict, read and found coherent:
  - lateapply's settle wrapper around fanout's `ShortWait` in `ActionEval` / `ActionContext`;
  - ladder's cull hook inside `sceneCullZombies`, which simcap's cap gate now runs on step frames only, so the ladder's
    on-screen stamps also run once per step.

## Bits and sections

`devGtAlternateKeys` names map to GtAb bits 40-47. Those bits only switch GtAb's timers on; each `<Area>Ab` helper acts
on its own names only. No name is claimed by two helpers.

| bit | helpers |
|---|---|
| 40 | `ZombAb`, `LuaZombieAb`, `LuaStreamAb` (pre-existing) |
| 41 | `IslandsAb` |
| 42 | `CharAb` |
| 43 | `ExtractAb` |
| 44 | `FanoutAb` |
| 45 | `SimCapAb` |
| 46 | `LadderAb` |
| 47 | free |

In their own worktrees chars, extract, fanout, simcap and ladder all used bit 40. Their findings say so, and are right
for those runs.

**`pzopt-gtab.out` sections:**

- 0-48: pre-existing;
- 49-58: islands (`islRecalc` … `islOtherInPlace`);
- 59-68: extract (`x_world` … `x_rig`);
- 69-70: record (`bakeLoop`, `bakePrep`);
- `SECTIONS = 71`.

After the sections come ZombTiming's columns, then fanout's `fb_*` (BatchStats) and `w_*` (WaitStats). Islands and
extract both used 49-58 and record used 49-50; writers use the `S_*` constants only, and the scripts read columns by
header name, so the renumbering needed no script change.

## Builds

| build | content | audit (compared / edited / mismatches) | tests |
|---|---|---|---|
| b1 | islands + lua | 9628 / 999 / 0 | exit not captured (fixed from b2) |
| b2 | + chars, extract, base | 9627 / 1000 / 0 | exit 0 |
| b3 | + lateapply | 9627 / 1000 / 0 | exit 0 |
| b4 | + fanout, record (r2) | 9624 / 1003 / 0 | exit 0 |
| b5 | + simcap (r2) | 9624 / 1003 / 0 | exit 0 |
| b6 | + ladder | 9624 / 1003 / 0 | exit 1: `FrameBatchWakeTest` flaky (below); rerun exit 0 |
| b7 | + record r4, the deterministic `FrameBatchWakeTest` | 9623 / 1004 / 0 | exit 0 |
| b8 | + simcap r4 | 9623 / 1004 / 0 | exit 0 (SimCapTest, ZombieLadderTest, TileRecordFailuresTest, FrameBatchWakeTest ok) |

## Parity: every new key off against the unchanged port build

The reference is `~/pzopt-wt/gtw-base`: `babd8c6f`, no source change, its build/classes the port build. It ran through
its own queue script.

**Louisville, four interleaved pairs** (round 3b on b6: ref, merged, merged, ref; final on b8: ref1 / off1 and
off2 / ref2):

| pair | port fps | merged fps | Δ fps | Δ p99 ms | Δ update ms | Δ draw lists ms |
|---|---|---|---|---|---|---|
| 3b-1 | 150.1 | 153.7 | +3.6 | +2.3 | -0.52 | +0.39 |
| 3b-2 | 144.5 | 157.7 | +13.2 | +0.1 | -0.33 | -0.29 |
| final-1 | 160.6 | 168.6 | +8.0 | -0.4 | -0.01 | -0.28 |
| final-2 | 168.5 | 157.0 | -11.5 | +1.7 | +0.62 | -0.16 |
| **mean (n = 4), 95 % t** | 155.9 | 159.2 | **+3.3 [-13.6, +20.2]** | +0.9 [-1.1, +3.0] | -0.1 [-0.9, +0.7] | -0.1 [-0.6, +0.4] |

- **Validity:** all eight runs valid; bakes 6,607-7,250, strongPastBudget 0, see_all false, outside load 0.69-0.89 CPUs.
- **ERROR sets:** identical, the 19 stock lines. A 20th, the stock `ImportedSkeleton` "F_ALICE_PackODD" bone line,
  appears in either build depending on the outfits spawned.
- **Verdict:** parity holds within a spread of about ±11 fps per pair. A difference under about 10 % cannot be resolved
  with four pairs.
- **Round 1, for the record** (b3 against the night baseline, single runs, different session): Louisville 177.3 fps
  (baseline 165.9, 163.4-169.8), spin 386.1 (416.8, 409.7-428.2). Game-thread work per phase was equal in both
  (Louisville update 3.13 vs 3.10 ms; spin update 0.79 vs 0.78, draw lists 1.40 vs 1.41). These single runs also differ
  in opposite directions; read as spread.

## Dual checks

### Final set (b7)

Settings: E + Z, `bakeRecordParallel=true`, `devDrawListCheck=7`, `devBakeRecordCheck=4`, `devLuaSilentCheck`,
`devAnimalLosSnapshotCheck` with `animalLosSnapshotExact` alternating at 230 ms (so the plain snapshot of E is checked in
half the frames, the exact one in the other half). No light trace. One run each in Louisville and the town drive, two in
the spin; the four checks shared every run without disturbing each other.

Each cell is passes / entries / differences; "missed" counts checks not taken, not differences.

| scene | tile check | bake check | Lua silent (ok / differences) | animal snapshot (walks plain + exact / stale) |
|---|---|---|---|---|
| Louisville | 6,714 / 3,036,035 / 0 | 1,204 / 151,966 / 0 (missed 54) | 2,907,009 / 0 | 7,528 + 7,472 / 0 (39.6 M entries) |
| spin 1 | 7,729 / 3,556,157 / 0 | 1,729 / 266,221 / 0 (18) | 27,508 / 0 | 7,638 + 7,362 / 0 |
| spin 2 | 7,676 / 3,550,583 / 0 | 1,757 / 262,220 / 0 (10) | 27,405 / 0 | 7,603 + 7,397 / 0 |
| town drive | 20,743 / 4,913,414 / 0 | 161 / 37,912 / 0 (0) | 43,218 / 0 | 4,951 + 5,049 / 0 |

In all four runs:

- **No failures:** late-light differences 0; tile units redone the stock way 0; failed frames 0; bake record failed 0,
  timeouts 0, unsure 0.
- **Deliberate stock-way bake units** (BakeRecord's `Skip`, no console line): 930 / 1,200 / 1,120 / 196.
- **Nothing swallowed:** 0 recorder-off or unit-failed lines, 0 task failures, 0 stale walks. The only "Exception" in
  the console is the `ExceptionLogger` override's load line.
- **Stale start chains** (found and cleared at the write): 144 / 252 / 267 / 545. Record's own b16 runs had 121 /
  241-274 / 468.
- **Water not ready:** 42,430 / 97,031 / 91,862 / 185,200, as in record's b16 runs.
- **Town drive:** the bake check's volume (161 checks) equals record's own drive check (165), with no fallback.

### Round 2 (b4, record r2)

Same checks with E (no Z), one run per scene:

| scene | tile check | bake check | Lua silent | animal snapshot |
|---|---|---|---|---|
| Louisville | 6,734 / 3,058,332 / 0 | 1,386 / 186,909 / 0 | 10.13 M / 0 | 15,258 + 14,742 / 0 |
| spin | 10,487 / 4,674,694 / **1** | 1,440 / 230,278 / 0 | 81 k / 0 | 7,595 + 7,405 / 0 |
| town | 23,611 / 5,625,230 / 0 | 189 / 36,855 / 0 | 64 k / 0 | 7,847 + 7,153 / 0 |

- **The spin's one difference:** a floor-decal colour (`trash_01_8`).
- **The town's bake check:** it stopped at f:12077, when `bakeRecordParallel` fell back to stock bakes after a
  NullPointerException (`IsoGridSquare.getWater()` racing on a worker).
- **Both were fixed in record r4** (water geometry under a lock / deferred, decal light order, stale uniform chains)
  and read 0 above.

### Round 1 (b3)

Louisville, one run: animal 52.3 M + 52.4 M entries / 0 stale; Lua 11.47 M / 0.

## The cap's leak check (b8, brawl, `devSimLeakCheck`)

**Pass criterion:** every field that changes on a frame without a step must be in simcap's r4 residual table.

| run | no-step frames | fields | outside the table |
|---|---|---|---|
| cap + interp | 891 | 20 | 0 |
| cap + interp + E+Z | 1,238 | 21 | 0 |

- **Fields seen:** the per-frame render state, written on every no-step frame in both runs:
  - `nameCoordFrame`, `stencilAreas`, `tempPlayerCutawayRoomIds`, `tempPrevPlayerCutawayRoomIds`;
  - `fpsMultiplier`, `averageFPS`, `currentTime`, `updateTime`, `alphaStep`;
  - `RandAbstract.id` (restored before each step) and `dirtyRecalcGridStackTime`.

  Then `shadowBm` / `shadowFm`, `visionConeLerp`, `JNILighting.updateTick` / `vis`, `pzoptSightWaitNs`,
  `readyModelData`, `textureCreator` and `pzoptClothedNs`.
- **What E+Z adds:** only `LightingJNI.pzoptNewDeferred` (1 frame, a stats counter, in the table). Two fields change on
  more frames: `pzoptClothedNs` 8 instead of 2, `updateTick` 28 instead of 14.
- **Round 3a's nine are gone between steps:** `isAddedToModelManager`, `isSceneCulled`, `persistentOutfitId` / `Init`,
  `runSpeedModifier`, `walkSpeedModifier`, `updateModelTextures`, `dressInRandomOutfit` and `itemVisuals` change on 0
  no-step frames in both runs. They now appear only right after a step (38-76 frames), where the scene cull runs as in
  a 60 fps game.
- **Random draws:** every outfit / dressing draw is on a step frame. Between steps the tracer shows only the three known
  draws (`FMODManager.tick`, the item-weight `CreateItem`, `AnimLayer.startLiveNodeTracks`), undone before each step.
- **Before simcap r4:** round 3a's leak run (b5) had those nine on 1-7 no-step frames. The cause was the render's scene
  cull dressing un-culled zombies between steps; simcap r4 runs that cull on step frames only.

## E × Z within-run alternation (Louisville, b6)

**Setup.**

- **Group 1 (E):** `devGtAlternate` 230 or 310 ms over the names `tileRecordParallel`, `animalLosSnapshot`,
  `batchJoinWake`, `waitTimerSlack` and `luaSilentSkip`.
  - `luaSilentCombined` has no alternation name of its own. It only arms `checkSilent()`, which tests `luaSilentSkip`,
    so `luaSilentCombined=true` was held in both halves.
  - `luaSilentSkip`'s other two paths are idle on 42.23's combined flight, so the off half equals the default.
- **Group 2 (Z):** 370 or 530 ms over `zombieOffscreenMin` and `zombieGroupTick`. `zombieOffscreenTier=2` is a number
  and was held.
- **Reading:** per-frame fit of e + z + e·z with 2 s block fixed effects, 95 % bootstrap over blocks. Checked with
  `harness/gtabsec.py` per group.

| effect (ms; zombie updates a frame) | run a1 (230 / 370 ms) | run a2 (310 / 530 ms) |
|---|---|---|
| E: wall | -1.10 [-1.65, -0.56] | -0.88 [-1.45, -0.11] |
| E: game-thread CPU | -1.04 | -0.83 |
| E: draw lists (tiles) | -0.83 (-0.69) | -0.53 (-0.59) |
| E: update | -0.26 | -0.32 |
| E: animal LOS | -0.18 | -0.15 |
| Z: wall | -0.38 [-1.25, +0.40] | +0.25 [-0.40, +1.07] |
| Z: scheduler update | -0.36 | -0.24 [-0.37, -0.08] |
| Z: zombie flight | -0.15 | -0.15 |
| Z: zombie updates a frame | 1,451 → 548 | 1,520 → 577 |
| E × Z: wall | -0.36 [-1.03, +0.17] | -0.34 [-1.30, +0.44] |
| E+Z vs neither: wall | -1.83 [-2.88, -1.07] | -0.96 [-1.62, -0.12] |

- **A/A placebo** (both groups alternate `bakePrepParallel`, which is off in Config; E+Z held on): no main effect excludes
  0 (wall +0.29 [-0.38, +1.08] and +0.18 [-0.74, +1.08]; gtabsec paired +0.40 ± 0.78). One interval of about 30
  excludes 0, the chance rate. One run resolves a main effect to about ±0.7 ms and the interaction to about ±1 ms.
- **Reading.** E saves about 1 ms of the frame, mostly in tile recording and animal sight. Z removes 60 % of the zombie
  updates and 0.3-0.5 ms of scheduler and flight time, but neither run shows a wall or game-thread change that clears
  its interval. No interaction is resolved.

## Whole runs

### Louisville, everything off against E+Z

Five interleaved pairs: three in round 3b (b6, order off, on, on, off, off, on) and two in the final round (b8).

| run | fps | p50 | p99 | p99.9 | 1 %-low | game thread | GPU (overlay / sysmon) | process cores | outside | update / draw lists ms |
|---|---|---|---|---|---|---|---|---|---|---|
| 3b off1 | 165.5 | 5.1 | 16.6 | 29.3 | 60 | 96 % | 43 / 51 % | 4.76 | 0.71 | 3.34 / 2.36 |
| 3b on1 | 219.3 | 3.7 | 14.2 | 27.0 | 70 | 97 % | 63 / 64 % | 5.93 | 0.68 | 2.30 / 1.89 |
| 3b on2 | 215.0 | 3.8 | 14.4 | 31.3 | 70 | 97 % | 58 / 62 % | 5.67 | 0.70 | 2.45 / 1.86 |
| 3b off2 | 145.5 | 6.0 | 16.4 | 38.8 | 61 | 96 % | 38 / 48 % | 4.56 | 0.59 | 3.96 / 2.49 |
| 3b off3 | 165.1 | 5.2 | 15.6 | 26.3 | 64 | 96 % | 43 / 53 % | 4.63 | 0.70 | 3.18 / 2.46 |
| 3b on3 | 213.5 | 3.7 | 14.4 | 26.2 | 69 | 97 % | 58 / 62 % | 5.69 | 0.81 | 2.39 / 1.88 |
| final off1 | 168.6 | 5.0 | 15.9 | 27.6 | 63 | 96 % | 43 / 47 % | 4.84 | 0.76 | 3.06 / 2.52 |
| final EZ1 | 213.4 | 3.8 | 13.4 | 29.3 | 75 | 97 % | 55 / 55 % | 5.51 | 0.73 | 2.30 / 1.98 |
| final EZ2 | 199.7 | 4.0 | 15.2 | 24.6 | 66 | 97 % | 57 / 54 % | 5.57 | 0.62 | 2.51 / 2.16 |
| final off2 | 157.0 | 5.5 | 16.3 | 27.2 | 62 | 97 % | 41 / 46 % | 4.62 | 0.69 | 3.55 / 2.46 |

- **Means:** off 160.3 fps (145.5-168.6), E+Z 212.2 (199.7-219.3).
- **Per pair:** +53.8 / +69.5 / +48.4 / +44.8 / +42.7 fps, mean +51.8 [+38.5, +65.2] (n = 5), ratio 1.27-1.48. Frame
  time 6.24 → 4.71 ms.
- **Tails, every pair moves the same way:** p50 -1.2 to -2.2 ms; p99 -0.7 to -2.5 ms; 1 %-low +4 to +12 fps.
- **Utilization:** GPU 41 % → 57 %, process 4.7 → 5.7 cores. The game thread stays at 96-97 % of a core: fps < 240 with
  the hardware not saturated, a game-thread wall.
- **Validity:** bakes 6,607-7,432 in every run, strongPastBudget 0. Outside load 0.59-0.81 CPUs.

### Louisville final arms (b8)

Order ref, off, EZ, EZC, EZC, EZ, off, ref:

| run | fps | p50 | p99 | p99.9 | 1 %-low | game thread | GPU (overlay / sysmon) | process cores | outside | update / draw lists ms | frames > 4.17 ms | bakes |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| ref1 | 160.6 | 5.4 | 16.3 | 30.5 | 61 | 96 % | 42 / 48 % | 4.76 | 0.83 | 3.07 / 2.80 | 84.7 % | 6,923 |
| off1 | 168.6 | 5.0 | 15.9 | 27.6 | 63 | 96 % | 43 / 47 % | 4.84 | 0.76 | 3.06 / 2.52 | 77.6 % | 6,607 |
| EZ1 | 213.4 | 3.8 | 13.4 | 29.3 | 75 | 97 % | 55 / 55 % | 5.51 | 0.73 | 2.30 / 1.98 | 41.4 % | 7,432 |
| EZC1 | 375.7 | 2.0 | 11.8 | 23.6 | 84 | 89 % | 90 / 78 % | 5.00 | 0.78 | 0.70 / 1.53 | 10.5 % | 7,040 |
| EZC2 | 359.6 | 2.1 | 11.9 | 21.5 | 84 | 89 % | 88 / 78 % | 5.11 | 0.77 | 0.70 / 1.62 | 12.4 % | 7,760 |
| EZ2 | 199.7 | 4.0 | 15.2 | 24.6 | 66 | 97 % | 57 / 54 % | 5.57 | 0.62 | 2.51 / 2.16 | 46.1 % | 7,399 |
| off2 | 157.0 | 5.5 | 16.3 | 27.2 | 62 | 97 % | 41 / 46 % | 4.62 | 0.69 | 3.55 / 2.46 | 90.8 % | 6,826 |
| ref2 | 168.5 | 5.1 | 14.6 | 26.7 | 68 | 97 % | 44 / 47 % | 4.79 | 0.69 | 2.93 / 2.62 | 79.1 % | 6,777 |

- **Arm means (2 runs each):** ref 164.6, off 162.8, EZ 206.6, EZC 367.7 fps.
- **Per pair:**
  - EZ - off: +44.8 / +42.7;
  - EZC - EZ: +162.3 / +159.9 (×1.76 / ×1.80);
  - EZC - off: +207.1 / +202.6 (×2.23 / ×2.29).
- **EZC's tails:** p50 2.0-2.1 ms, p99 11.8-11.9, 1 %-low 84. Frames over 4.17 ms (240 Hz) fall from 78-91 % (off) and
  41-46 % (EZ) to 10.5-12.4 %.
- **EZC's steps** (`harness/simcap.py`): 59.8 / 59.9 steps a second, one update 4.04 / 4.11 ms.

  | frames | wall mean | wall p99 |
  |---|---|---|
  | step frames | 7.05 / 7.22 ms | 17.45 / 17.17 ms |
  | between steps | 1.81 / 1.84 ms | 4.44 / 4.74 ms |

  simInterp costs 104-107 µs a frame.

  The remaining tail is the step frame (a full simulation update plus a render). Between steps the game holds 2 ms.
- **Errors:** 19 lines everywhere, 20 in ref1 and EZ2 (the stock ALICE line). All runs valid.

### Spin and town drive (b7 pairs, b8 cap)

| run | fps | p50 | p99 | p99.9 | 1 %-low | game thread | GPU (overlay / sysmon) | process cores | outside | update / draw lists ms | > 4.17 ms |
|---|---|---|---|---|---|---|---|---|---|---|---|
| spin off1 (b7) | 376.2 | 2.3 | 7.7 | 17.1 | 129 | 89 % | 91 / 91 % | 3.73 | 1.36 | | |
| spin EZ1 (b7) | 408.5 | 2.1 | 7.0 | 15.6 | 142 | 88 % | 92 / 94 % | 4.65 | 1.56 | | |
| spin EZ2 (b7) | 394.4 | 2.2 | 7.4 | 15.2 | 136 | 87 % | 92 / 95 % | 4.60 | 1.65 | | |
| spin off2 (b7) | 379.5 | 2.3 | 7.4 | 16.7 | 135 | 90 % | 91 / 92 % | 3.67 | 1.42 | | |
| spin EZ (b8) | 409.5 | 2.2 | 6.2 | 12.4 | 160 | 82 % | 94 / 87 % | 4.32 | 0.69 | 0.76 / 1.14 | 5.4 % |
| spin EZC (b8) | 419.7 | 2.2 | 6.4 | 12.8 | 157 | 69 % | 96 / 87 % | 4.14 | 0.86 | 0.43 / 1.11 | 3.8 % |
| town off (b7) | 553.3 | 1.3 | 7.9 | 13.4 | 127 | 81 % | 92 / 94 % | 3.18 | 0.76 | | |
| town EZ (b7) | 564.4 | 1.3 | 7.2 | 14.4 | 139 | 81 % | 93 / 96 % | 3.79 | 0.74 | | |
| town EZ (b8) | 566.7 | 1.3 | 7.0 | 13.9 | 143 | 81 % | 93 / 88 % | 3.81 | 0.74 | 0.57 / 0.78 | 4.2 % |
| town EZC (b8) | 566.2 | 1.4 | 6.8 | 14.1 | 146 | 60 % | 96 / 90 % | 3.56 | 0.77 | 0.26 / 0.71 | 3.4 % |

- **Spin, E+Z against off:** +32.3 / +14.9 fps (2 pairs, means 377.9 → 401.5, +6 %), p99.9 -1.5 ms in both.
- **Town, E+Z against off:** +11.1 fps (+2 %, 1 pair), 1 %-low +12.
- **The cap, one run per arm:**
  - spin +10.2 fps (+2.5 %), game thread 82 → 69 %; 60.0 steps a second, step frames 4.26 ms (p99 12.6), between
    steps 2.07 ms (p99 4.8);
  - town ±0 fps, game thread 81 → 60 %; step frames 3.90 ms (p99 12.2), between steps 1.53 ms (p99 4.3).
- **Both scenes are GPU-bound at 91-96 %.** E+Z and the cap free game-thread time there but cannot raise fps.
- **The spin's outside load** (1.36-1.65 CPUs in the b7 pairs, higher in the on arms) counts every process outside the
  game, gamescope included. It was not repeated.

## Game-thread profile and ceiling (Louisville)

From `harness/gtgroups.py`, ms per frame (share of samples × frame time). Round 3b: 3 runs per arm (about 1,945
samples). Final: 2 runs per arm (about 1,300 samples, ±0.5 pt at 5 %).

| | off (3b) | E+Z (3b) | off (final) | E+Z (final) | EZC (final) |
|---|---|---|---|---|---|
| frame time | 6.33 | 4.63 | 6.16 | 4.85 | 2.72 |
| update phase | 3.49 | 2.38 | 3.31 | 2.41 | 0.70 |
| draw-list building | 2.56 | 1.98 | 2.59 | 2.17 | 1.82 |
| zombie simulation | 1.70 | 1.23 | 1.54 | 1.27 | 0.30 |
| world and objects (animals) | 0.84 (8.0 %) | 0.47 (4.4 %) | 0.84 (8.2 %) | 0.53 (4.4 %) | 0.24 (1.3 %) |
| player | 0.41 | 0.34 | 0.30 | 0.34 | 0.09 |
| waiting for worker batches | 0.17 | 0.08 | 0.17 | 0.04 | 0.03 |
| waiting for the render thread | 0.03 | 0.01 | 0.02 | 0.03 | 0.19 |
| total game-thread work | 6.13 | 4.53 | 5.96 | 4.77 | 2.48 |
| work shared with frame batches | 0.69 | 0.50 | 0.74 | 0.40 | 0.09 |
| **strictly serial** | **5.44** | **4.03** | **5.22** | **4.38** | **2.40** |
| frame workers, cores | 1.43 | 2.05 | 1.50 | 1.88 | 1.22 |
| process, cores | 4.44 | 5.49 | 4.52 | 5.29 | 4.85 |
| ceiling 1000 / serial, fps | 184 | 248 | 192 | 229 | 417 |
| measured fps (same runs) | 158.7 | 215.9 | 162.8 | 206.6 | 367.7 |

- **E+Z** cuts the strictly serial time by 0.8-1.4 ms and raises the unlimited-worker ceiling from 184-192 to 229-248
  fps. The measured fps is 87-90 % of that ceiling in both arms.
- **Largest indivisible pieces with E+Z** (3b): on-screen character draw 4.5 % (0.21 ms), `UpdateStuff` 2.5 %,
  `IsoZombie.renderlast` 2.3 %, post-update compute 2.3 %, animation slot reads 2.1 %, `LuaStream.frame` 1.9 %. Animal
  sight (5.7 % in the baseline) is no longer on the list. Nothing is above 4.5 %: the frame is flat, and the next gain
  needs a structural change, not a hot spot.
- **Under the cap the per-frame ceiling is an average over step and no-step frames.** Per second the game thread pays
  60 updates of 4.07 ms (244 ms) plus about 1.82 ms of render-side work every frame, which gives
  (1000 - 244) / 1.82 ≈ 415 fps as its own limit, close to gtgroups' 417. The measured 367.7 fps sits below that
  because the GPU is the wall:
  - GPU 88-90 %;
  - the game thread waits 7.1 % (0.19 ms) for the render thread's ready slot;
  - the largest EZC pieces are that wait, `IsoZombie.renderlast` 3.9 % and `SimInterp.blend` 3.5 %.

## Horde-shoot (b8, Jev directing, 150 zombies)

**Setup.**

- **Flags:** simcap's b12 set (ladder's flags + `end=horde_dead end_cap=90 zoom=1`) + `devShotLog=true`, the standard
  configuration, wrapped, no `--record`.
- **Director:** `harness/showcase-director.py --runs 6` started first. It exited after the sixth run; no director
  process is left.
- **Order:** off, EZ, EZC, EZC, EZ, off.
- **Clear time** = `horde_clear_s - horde_spawn_s`; bulk = 2-second status lines with more than 10 zombies left.

| run | end | clear s | bulk s | rounds | rounds / kill | head-aimed / kill | reloads | ragdoll episodes (deaths) | abnormal | off-thread | exceptions | quit |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| off1 | horde dead | 54.1 | 54 | 201 | 1.34 | 1.23 | 9 | 112 (108) | 0 | 0 | 2 ISE (stock LungeState) | clean |
| EZ1 | horde dead | 49.5 | 48 | 190 | 1.27 | 1.15 | 8 | 119 (117) | 0 | 0 | 3 ISE (same) | clean |
| EZC1 | horde dead | 40.9 | 40 | 180 | 1.20 | 1.09 | 5 | 78 (74) | 0 | 0 | 0 | clean |
| EZC2 | horde dead | 39.2 | 34 | 162 | 1.08 | 1.01 | 5 | 113 (108) | 0 | 0 | 0 | clean |
| EZ2 | horde dead | 40.2 | 40 | 179 | 1.19 | 1.09 | 6 | 115 (110) | 0 | 0 | 0 | clean |
| off2 | horde dead | 43.9 | 40 | 173 | 1.15 | 1.07 | 7 | 124 (119) | 0 | 0 | 0 | clean |

All six runs: 150 killed, 0 jams, two sidearm switches each, 5120x2160, crashed=0.

**Against simcap's reference ranges:**

- **EZC** cleared in 40.9 and 39.2 s at 1.20 and 1.08 rounds a kill. That is inside the 60 fps lock (34.9-41.9 s,
  1.04-1.22) and inside simcap's cap (39.4-46.7 s, 1.11-1.35), except EZC2's 1.08, which is below the cap's range and
  inside the lock's.
- **The uncapped arms are slower than simcap's uncapped references** (34.2-37.0 s, 1.11-1.24): off 54.1 / 43.9 s, EZ
  49.5 / 40.2 s. The slow first pair (off1, EZ1) is the director:
  - its latency was the same in every run (163-166 ms);
  - it chose reload 23 times in runs 1 and 2 against 14-22 later;
  - reloads track clear time across all six runs: 9 → 54.1 s, 8 → 49.5, 7 → 43.9, 6 → 40.2, 5 → 40.9 / 39.2.
- **Within this session:** off mean 49.0 s, EZ 44.9 s, EZC 40.1 s. With two runs an arm and the director's reload
  spread, no arm difference is resolved.

**Ragdolls (`harness/ragdoll-judge.py`):**

- EZ against off: `same_as_stock`, confidence 0.97. Crash, new exception or off-thread ragdoll: p = 0.09.
- EZC against off: `same_as_stock`, confidence 0.95. Same probability 0.06.
- Ragdoll metrics (duration, pelvis speed, late travel, yaw, height, separation) overlap at p50 / p95.
- EZC1 had 78 ragdoll episodes for 150 kills (others 112-124); none abnormal.

**Per-round categories (`harness/shotlog.py`, pooled per arm):**

| | off (374 rounds) | EZ (369) | EZC (342) |
|---|---|---|---|
| lethal | 70.9 % | 72.6 % | 74.9 % |
| overkill | 3.7 % | 3.8 % | 2.0 % |
| non-lethal hit on the target | 1.6 % | 2.2 % | 2.6 % |
| hit only another zombie | 20.6 % | 18.7 % | 12.9 % |
| miss | 3.2 % | 2.7 % | 7.6 % |
| zombies within 2 tiles at the press (mean) | 25.1 | 23.7 | 18.3 |
| lethal round → next press (median) | 44 ms | 43 ms | 51 ms |

- **"Hit only another zombie"** tracks the crowd at the player's feet, as in simcap's analysis.
- **The press interval** under the cap is the 60 Hz pull of simcap's arms (51-52 ms).
- **EZC1's 16 misses at 5-10 tiles** all fell in the first 10 s of the fight. They were head-aimed rounds at about 17 px
  error against zombies walking in at 7-8.5 tiles. EZC2 had 1 such miss and simcap's capped arms 1-3. One run, cause
  not established.

## The flaky test, fixed

**The old check.** `tests/pzopt/FrameBatchWakeTest`'s `batchJoinWake` check ("some joins armed the wake") passed only
when, in at least one of 50 rounds, a worker rather than the caller took the slow task (a 0.3 ms sleep on index 15).
Alone it failed 1 run in 20 on b6.

**The new check** (test only, `FrameBatch` untouched; in b7 and later, copied into the fanout worktree). In each of the
50 rounds:

- the caller's own tasks wait (2 s bound) on a latch that the first task a worker takes counts down;
- that task holds (2 s bound) until `FrameBatch.joinWakeArmed` moves;
- the round checks "a worker took a task" and "the join armed while a worker held its task";
- at the end, `joinWakeArmed >= 50`.

**Result:** 200 runs of the test alone in one queued job, 0 failures.

## Pitfalls (also in `gtw-shared/pitfalls.md`)

- **A Louisville run can start starved:** bakes about 1,900, strongMarks about 2,200, zombies kept on the full tier,
  `wornRestored=8`, a fps far above the arm (244.8 against about 165). Throw it out and re-run. One of about 30
  Louisville runs of this pass did it.
- **`git apply --3way` is atomic and checks the index:**
  - a file edited after `git add`, or an untracked file the patch touches, refuses the whole patch ("does not match
    index" / "does not exist in index");
  - stage first (`git add -u`, plus the copied untracked files).
  - A patch made with `git diff --no-index` between two snapshot folders needs the preimage blobs in the object store
    (`git hash-object -w` on the old folder's files) before `--3way` can merge.
  - Files that exist only in the newer snapshot come out as whole new files; take those against the port from the
    package's worktree instead.
- **Every package used GtAb bit 40 and sections 49+ in its own worktree.** A merge must give each helper its own bit and
  renumber the sections. Everything that reads the columns must do so by header name.
- **`luaSilentCombined` cannot alternate by its own name.** Alternate `luaSilentSkip` with it held on.
- **A check run is not a measurement** (fps 121-246 with every check on). Read checks and frame numbers from separate
  runs.
- **`FrameBatchWakeTest` was a 1-in-20 flake.** A `test.sh exit=1` naming only it on b6 was not a build failure. Fixed
  in b7.
- **Grepping the console for "Exception"** also matches the `ExceptionLogger` override's load line; filter it out.
- **The stock "F_ALICE_PackODD" ImportedSkeleton line** turns up in about one Louisville run in three, any build. The
  ERROR count of 19 or 20 is not a difference.
- **The horde-shoot clear time** depends on how often Jev chooses to reload (5-9 reloads → 39-54 s in this session).
  Compare arms from the same session and report the reload count beside the clear time.
- **The Bash tool runs zsh:** an unmatched glob aborts the whole command; pattern loops belong in a bash script.

## Not measured

- **Each E key alone and each Z key alone** inside the merged tree; the packages' own findings measured them on their
  branches.
- **The cap with E+Z by alternation inside one run.** EZC was measured as whole runs only: 2 in Louisville, 1 each in
  the spin and the drive.
- **The town drive's E+Z effect** rests on one pair; the cap in the spin and the drive on one run per arm.
- **Statistical power:** the parity's interval (±17 fps) is wide, so a difference under about 10 % is not excluded.
  Four Louisville pairs is all this pass ran.
- **Horde-shoot:** two runs an arm. The director's reload spread hides any arm difference; EZC1's early misses are not
  explained.
- **Outside the desktop:** no laptop, Mac, Windows or Steam Deck run; no multiplayer. Simcap's and ladder's keys are
  single-player only by their own rules.
- **Visuals:** no recording was made; the dual checks compare the draw lists, not pixels.
- **`zombieTierLatch`** (merged, off) was left out of Z as the suspect of an unexplained brawl gap; not run here.
- **Light trace:** `bakeRecordParallel` was run only with the checks; no light-trace run on the final tree.

## Rebuild and install

From `~/pzopt-wt/gtw-integ`, through the run queue with a session identity, never directly beside a running game.

Build and test:

```
export PZQ_SESSION=<id> PZQ_SESSION_NAME=<name>
harness/queue.sh submit cmd --label <name>-build --intent "build the merged gtw tree" --wait -- \
  bash -c 'scripts/build.sh 2>&1 | tail -25 && { scripts/test.sh > build/test.log 2>&1; echo "test.sh exit=$?"; grep FAILED build/test.log; }'
```

The build must print `bytecode audit: ... 0 mismatches` (b8: 9623 compared, 1004 edited skipped) and `test.sh exit=0`.

A run installs the tree's `build/classes` first with `--install opt`. Each run's `[pzopt]` console line count must
be > 0.

```
harness/queue.sh submit run --install opt --intent "..." --wait -- --label <x> --preset louisville <standard configuration> \
  [E: --prop tileRecordParallel=true --prop animalLosSnapshot=true --prop batchJoinWake=true --prop waitTimerSlackNs=1000 --prop luaSilentCombined=true] \
  [Z: --prop zombieOffscreenMin=true --prop zombieOffscreenTier=2 --prop zombieGroupTick=true] \
  [C: --prop simRateHz=60 --prop simInterp=true] \
  --wrap "gamescope --backend headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"
```

To install by hand, use `scripts/pzopt.sh reinstall` after a build. Check with `scripts/pzopt.sh status`.

To commit the tree:

- `git status` shows the merged files staged / modified and the copied files new.
- Leave out `harness/runs/`, `build/` and the two regenerated `pzopt_optimizations_*.lua` (build.sh rewrites them).
- Never stage `decompiled/`.

The run outputs behind every number are under `~/pzopt-wt/gtw-integ/harness/runs/gtw-integ-*`. The port-build
reference runs are under `~/pzopt-wt/gtw-base/harness/runs/gtw-integ-par3-ref*` and `gtw-integ-f-lou-ref*`. The full
log is `~/pzopt-wt/gtw-shared/notes/integ.md`.

## Addendum, 2026-12-04 evening: game update to 42.23.0-RC2, build b9, four runs on the monitor

Steam updated the game at 16:55 (42.23.0-RC2, revision `a394c913e1`). Among the 487 stock class files behind the
overrides only `MainScreenState` changed, and only in the inlined revision string (`docs/override-edits.md`, last
section). Build b9 is b8 with that string, rebuilt against the RC2 jar: audit 9,623 compared, 1,004 edited skipped,
0 mismatches; tests pass.

The maintainer then asked for the Louisville and horde-shoot runs of the recommended set (E+Z) and of E+Z with the cap
(EZC) on the monitor with the profiler shown. Flags as in the final round above, without the gamescope wrap, with
`overlay=true overlayStats=full overlayFlame=right` and `--record`. One run each, build b9, RC2, real display
(5120x2160 at 165 Hz, VRR off, uncapped). These runs are not comparable with the tables above: another game revision,
the real display instead of the headless one, the overlay drawn with its tree and flame graph, the recorder running.

| run | fps | p50 / p99 / p99.9 ms | 1 %-low | game thread | GPU (game's own / whole GPU) | notes |
|---|---|---|---|---|---|---|
| `gtw-vis-lou-ez` | 201.0 | 4.1 / 13.9 / 21.8 | 72 | 97 % | 56 / 70 % | bakes 6,898, strongPastBudget 0, `see_all=false`; verdict "game thread bound" |
| `gtw-vis-lou-ezc` | 318.8 | 2.6 / 11.6 / 20.4 | 87 | 83 % | 93 / 94 % | 59.8 steps a second; bakes 7,423, strongPastBudget 0; verdict "GPU bound"; 16 % of the game thread waits for the frame hand-off, `SimInterp.blend` 5 % |
| `gtw-vis-hs-ez` | 263.5 | 3.5 / 9.1 / 12.6 | 109 | 81 % | 87 / 92 % | 150 of 150 killed, clear 49.5 s, 185 rounds, 6 reloads, 170 headshots, 0 jams; ragdoll episodes 90, abnormal 0, off-thread 0; 2 exceptions (stock `setForwardDirection`) |
| `gtw-vis-hs-ezc` | 288.0 | 3.4 / 6.2 / 15.3 | 162 | 51 % | 97 / 99 % | 60.0 steps a second; 150 of 150 killed, clear 50.7 s, 174 rounds, 5 reloads, 159 headshots, 0 jams; ragdoll episodes 132, abnormal 0, off-thread 0; 0 exceptions |

Console ERROR lines: the same 18 load-time lines in all four, identical to the RC1 runs' set, plus the two
`StateMachine.stateExecute` lines of the stock exception in `gtw-vis-hs-ez`. Stills from all four recordings were
looked at (settle window and mid-route in Louisville, mid-fight in the horde): the world draws normally and the overlay
shows its stats, tree, verdict, frame graph and flame graph. A still cannot show a one-frame blink; the recordings are
`recording.mp4` in each run directory under `harness/runs/gtw-vis-*`.

Afterwards the game folder got the unchanged port build rebuilt for RC2 from `~/pzopt-wt/gtw-base` (the same revision
string; audit 9,628 compared, 999 skipped, 0 mismatches; 1,630 classes, all identical in the game folder).
`~/pzopt-wt/port-pre` and the `port-42.23` branch still hold the RC1 string and an RC1 build.

### Three-way video runs (same evening): stock, current, new, in one configuration

For a share video the maintainer asked for Louisville as stock / current / new optimizations, the in-game overlay off,
MangoHud at the top centre, recorded. These four runs share one configuration (RC2, real display, MangoHud on with
`gtw-shared/tools/mangohud-tri-topcenter.conf`, recorder on, uncapped; stock = `enabled=false` with the game's limiter
at 244, as in `baseline.md`), so they compare with each other, one run each:

| run | build | fps | p50 / p99 / p99.9 ms | 1 %-low | game thread | GPU (game's own) | bakes |
|---|---|---|---|---|---|---|---|
| `gtw-tri-stock` | port, `enabled=false` | 39.9 | 20.8 / 80.0 / 117.2 | 12 | 98 % | 30 % | - |
| `gtw-tri-current` | port (gtw-base), every new key off | 149.1 | 5.7 / 17.6 / 33.3 | 57 | 96 % | 41 % | 6,791 |
| `gtw-tri-ez` | merged b9, E+Z | 196.5 | 4.1 / 15.0 / 28.8 | 67 | 97 % | 56 % | 6,786 |
| `gtw-tri-ezc` | merged b9, E+Z + cap | 297.0 | 2.7 / 13.3 / 23.5 | 75 | 86 % | 87 % | 7,444 |

E+Z over current +32 % (the headless pairs above gave +32 % too); with the cap x1.99 over current and x7.4 over stock.
Current over stock x3.74. All four: route complete, `see_all=false`, strongPastBudget 0. Against the overlay runs above
the cap arm read 297 here for 319 there and the E+Z arm 196.5 for 201.0: one run each, inside the run-to-run spread, so
no cost of MangoHud is resolved.

The videos (centre 1,704 columns of each capture side by side, aligned at the route's motion onset, 25.5 s, no text,
no audio, AV1 10-bit PQ): `~/Desktop/pz-louisville-3way/louisville-3way-with-60hz-cap.mp4` (right panel E+Z + cap)
and `louisville-3way-set-only.mp4` (right panel E+Z), each with a `-1080` copy. Made by
`gtw-shared/tools/tri-run.sh` and `tri-stitch.sh`.
