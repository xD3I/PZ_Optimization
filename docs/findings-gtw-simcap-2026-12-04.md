# Findings: a 60 Hz simulation cap (gtw-simcap, 2026-12-04)

Game-thread wall pass, package `simcap` (candidate 2 of the game-thread report: cap the simulation at 60 Hz, then draw between steps). Branch `gtw-simcap` (from `port-42.23`), Project Zomboid 42.23.0-RC1 (revision 1abdfefce2). Everything is off by default. This document holds the data for the maintainer's approval decision. Fourth version: it adds the per-shot log and the round-4 horde runs, with four lock runs against four capped runs.

**Result.**

- **Saving: passes.** In the Louisville horde at 5120x2160 the cap at 60 steps a second saves 78–80 % of the update time the arithmetic predicts. fps doubles: 163 → 324 in the paired in-run A/B, 166 → 305–331 in whole runs.
- **Leaks: fixed, each remaining field named.** Five ways that frames without a step changed the simulation were found and fixed behind the cap:
  - the shared random generator;
  - the lighting update;
  - the vision-cone lerp;
  - object fades;
  - the render's scene cull (b10).

  With interpolation on, the only fields still changing between steps are draw state and the frame's own values.
- **Shooting: the same as the 60 fps lock**, after one fix.
  - **The fix (b11).** The input poll's aim-hold timer counted frame time, so the first capped runs never raised the gun.
  - **Since then, against 4 lock runs, all measures overlap.** Shown as lock against cap, mean (range), exact permutation p:
    - rounds per kill: 1.11 (1.04–1.22) against 1.20 (1.11–1.35), p 0.29;
    - head-aimed rounds per kill: 1.04 against 1.10, p 0.43;
    - clear time: 38.9 against 42.0 s, p 0.29.
  - **Trigger and ragdolls.** One round per pull, no pull lost or doubled, pull length as at the lock. Reloads and the sidearm draw happen, ragdolls are the same, and the shot categories are the same.
  - **The earlier "slower kills" came from one lock run**, the fastest of the four.
- **Brawl: a lean remains.** Through 20 s the capped horde matches the 60 fps lock. At the end the capped zombies are about 0.8 tiles further and hit less (pooled 10 caps against 6 references: final distance p 0.13, hits p 0.061; Jev "less aggressive" 0.84). Neither the cull leak nor the step jitter caused it.
- **Step length.** The capped steps average 16.671 ms against 16.667 at the lock, with sd 0.73 against 0.28 and no clamped step. `simStepNominal` (default on under the cap) gives near-nominal steps the locked game's exact multiplier.
- **Crash test.** A ram registers its damage under the cap and with interpolation.
- **Stage B (`simInterp`).** It costs 75–80 µs a frame of game thread in the horde.
  - Driving camera: smoother than today's uncapped game.
  - Zombies: median judder equals the uncapped game; the worst 1 % of frames stays about 4x higher.
  - Delay: the world shows about 20 ms late, against about 25 ms for a 60 fps player and about 9 ms for today's uncapped game (modelled).
  - Horde shooting: two of three interpolated runs are inside the lock's range. The third (C1) did not clear because of two stragglers, which did not recur in C2 / C3.

## What was built

| Key | Default | What it does |
|---|---|---|
| `simRateHz` | 0 (off) | Runs the simulation step at most N times a second and at most once per frame (`pzopt.SimCap`). |
| `simLockFps` | true, acts only when `simRateHz` > 0 | During a capped step, `PerformanceSettings`' frame lock reads N, so stock's lock-scaled chances and frame counters run as on a stock machine locked at N. Put back after the step. |
| `simStepNominal` | true, acts only when `simRateHz` > 0 | A step whose measured gap is within ±25 % of 1/N gets the nominal multiplier 60/N and average fps N, as a game locked at N does. |
| `simInterp` | false, needs `simRateHz` | Draws characters, vehicles and the camera between the last two completed steps at the frame's time (`pzopt.SimInterp`). The simulation never reads a drawn value. |
| `devSimLeakCheck`, `devSimLeakRadius` | false, 15 | Dev: the leak detector (`pzopt.SimLeak`), output `pzopt-simleak.out`. |
| `devSimMotionLog` | false | Dev: per-frame motion log `pzopt-simmotion.out`, read by `harness/simmotion.py`. |
| `devSimRateCycle`, `devSimRateCycleMs` | empty, 700 | Dev: cycles the rate within one run. |
| `devSimCapLog` | false | Dev: writes `pzopt-simcap.out` without the cap (reference runs). |
| `devShotLog` | false | Dev: the showcase=horde rig writes one line per round (`pzopt.ShotLog`, `pzopt-shotlog.out`) and the last five zombies per step (`pzopt-straggle.out`); read by `harness/shotlog.py`. |
| `devGtAlternateKeys=simRateHz` / `=simInterp` | | Within-run A/B (`pzopt.SimCapAb`, GtAb's shared bit 40; bit 45 in the merged tree). For `simInterp` the off half is the cap alone. |

How the cap works:

- **Where it acts.** `GameWindow.frameStart` decides each frame with a debt-accumulator pacer (unit-tested in `tests/pzopt/SimCapTest`). On a frame without a step, `GameWindow.logic` skips:
  - the single-player loopback packets;
  - the input poll;
  - the controller activation check;
  - the collision-data update and `CombatManager.update`;
  - the in-game state update (physics, world, objects, managers, `OnTick`).

  On such frames `GameWindow.frameStep` also skips `LightingThread.update`, and `IsoWorld.renderInternal` skips the scene cull.
- **What still runs every frame:** UI update, sound, the render, `OnRenderTick`, `DoFrameReady`, `LuaEventManager.RunQueuedEvents`.
- **The step's own values.** A step runs with:
  - the multiplier of the time since the last step (the nominal one under `simStepNominal`), with stock's clamp at 5;
  - the step rate as `GameWindow.averageFPS`;
  - with `simLockFps`, the frame lock set to N.

  All three are put back after the step. The input poll runs with the step but before those values are in place, so its one timer (`Mouse.timeRightPressed`, the aim hold) takes the step's seconds through `SimCap.inputSeconds` (b11).
- **When the cap is inert** (every frame steps): multiplayer, menus, pause, the off half of an A/B, and a frame limiter at or below N.
- **Input goes with the step.** The player's update reads one-frame key edges (interact, crouch toggle, reload, rack, zoom), so polling them on a frame without a step would lose them.
- **The edits.** Four overrides are touched, each changed line with a `// pzopt:` marker, all described in `docs/override-edits.md`; the bytecode audit reports 0 mismatches:
  - `GameWindow.logic` and `GameWindow.frameStep`;
  - `IsoWorld.renderInternal` (the cull gate);
  - `Mouse.update` (one line).

## How it was measured

- **Environment.** All numbers come from the desktop, wrapped in a headless gamescope at 5120x2160 (`resolution=5120x2160` checked in every run), using the pass's standard configuration (uncapped, tiers on, G1, enhancements off, `--launcher direct`). The two 2400x1350 runs from before the wrapper are pilot data only.
- **Run validity.** No run could be recorded (no monitor), so the settle-frame image check of the Louisville runs was not possible. Louisville runs were checked by:
  - bake counters (strongMarks 5,573–6,105, strongPastBudget 0: not flooded);
  - `see_all=false`;
  - a complete route;
  - the console's ERROR set, which matches the baseline's;
  - an fps within the other runs' range.
- **Behaviour references.** These use the game's own lock: `--option frameRate=60 --option uncappedFPS=false` (lock 60). The harness limiter `frameCapFps=60` leaves the lock at 240 and is not a stock 60 fps player. Uncapped runs fire faster (a pull lasts 35 ms against 50), so their clear times are not a reference for a 60 Hz arm.

## Performance (Louisville horde, 5120x2160)

### Paired in-run A/B, simRateHz=60 (gtw-simcap-gs-ab60-20261204-051622)

| | cap off (every frame steps) | cap on (60 Hz) |
|---|---|---|
| fps | 163.0 | 324.0 (60.0 steps/s) |
| game-thread CPU per frame | 5.90 ms | 2.99 ms |
| one update | 3.09 ms (6.1 ms step) | 4.13 ms (16.7 ms step) |
| logic on a frame without a step | – | 0.05 ms |
| render (draw-list building) per frame | 2.78 ms | 2.13 ms |
| frame time p50 / p99 / p99.9 (overlay) | 5.35 / 16.8 / 38.4 ms | 1.94 / 12.9 / 19.0 ms |
| GPU busy | 43.8 % | 75.6 % |

- **Paired on−off over 26 periods:**
  - game-thread CPU −2.92 ± 0.22 ms a frame;
  - frame wall −3.05 ± 0.25 ms;
  - fps +162 ± 17.
- **A/A placebo** (group 2, 34 pairs): −0.06 ± 0.18 ms a frame.

### The saving against the arithmetic

- **Baseline** (`baseline.md`, wrapped): 165.9 fps = 6.03 ms a frame, of which the update is 3.10 ms.
- **Update time a second:** 514 ms uncapped against 60 × 3.10 = 186 ms capped, which saves 328 ms a second.
- **Fixed point:** 2.93 / (1 − 0.06 × 3.10) = 3.60 ms, which is **278 fps**.
- **Measured.** One update costs more at a longer step: 4.13–4.65 ms at 16.7 ms against 3.09 ms at 6.1 ms. Update time a second: off 503 ms, on 248 ms. That saves 255 of the arithmetic's 318 ms for that run (**80 %**), and 78 % against the baseline's 328 ms.
- **fps beats the fixed point** (305–331 against 278), because a frame without a step also builds its draw list for less (2.0–2.2 against 2.8 ms).

### Cost of one update against its step size (gtw-simcap-gs-cycle-20261204-053206)

| step rate | step length | one update | fps | logic per frame | render per frame | step-frame wall p99 |
|---|---|---|---|---|---|---|
| every frame | 6.4 ms | 3.43 ms | 156 | 3.43 ms | 2.75 ms | 13.2 ms |
| 60 Hz | 16.7 ms | 4.53 ms | 289 | 0.98 ms | 2.33 ms | 14.9 ms |
| 30 Hz | 33.1 ms | 5.23 ms | 322 | 0.55 ms | 2.41 ms | 17.6 ms |
| 20 Hz | 49.3 ms | 6.15 ms | 352 | 0.40 ms | 2.31 ms | 38.7 ms |
| 10 Hz | 96.6 ms | 6.32 ms | 472 | 0.18 ms | 1.85 ms | 46.6 ms |

At 10 Hz stock's multiplier clamp at 5 cuts the 96.6 ms step to 83.3 ms of game time, so the game clock runs about 15 % slow. 20 Hz is the lowest rate that keeps game time exact.

### Whole runs (b8; one run each; route window; overlay + sysmon)

| run | fps | p50 | p99 | p99.9 | max | jitter | 1 %-low | GPU (sysmon) | game thread | step frames mean / p99 | no-step frames mean / p99 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| uncapped, no cap (`gs-mo-uncapped`) | 170.6 | 4.9 | 15.5 | 27.5 | 39.6 | 1.1 | 64 | 53 % | 97 % | 5.8 / 13.8 (every frame) | – |
| cap 60 (`gs-mo-cap`) | 305.0 | 2.0 | 14.0 | 29.0 | 61.6 | 2.0 | 72 | 78 % | 96 % | 8.18 / 19.1 | 2.09 / 5.2 |
| cap + interp (`gs-mo-interp`) | 301.1 | 2.0 | 13.4 | 25.9 | 57.0 | 2.0 | 75 | 76 % | 96 % | 8.02 / 19.0 | 2.14 / 5.2 |
| cap, frameQueue=false (`gs-mo-cap-nofq`) | 312.5 | 2.0 | 14.4 | 26.3 | 57.9 | 1.9 | 69 | 85 % | 95 % | 8.11 / 19.1 | 2.04 / 5.2 |
| cap + interp, frameQueue=false (`gs-mo-interp-nofq`) | 297.6 | 2.1 | 13.9 | 26.7 | 40.6 | 2.0 | 72 | 79 % | 96 % | 8.05 / 18.8 | 2.14 / 5.0 |

Times in ms. CPU over all cores is 32–38 % in every run.

- **Utilization against the objective.** fps is above 240 in every capped run, but the game thread is the only saturated resource, and 19–22 % of frames still miss 4.17 ms. Those misses are the step frames: a frame-time consistency problem (step frames about 8 ms, frames between them about 2 ms), not a utilization one.
- **frameQueue.** It changes nothing measurable here (single runs; the max / p99.9 differences are single events).
- **Not re-measured on b10–b12.** The later fixes are per step or per step frame (the cull now runs once per step instead of every frame, which can only lower render cost); no whole Louisville run was repeated.

## Behaviour

### The leak detector (`devSimLeakCheck`, `pzopt.SimLeak`)

**What it hashes**, with the cap on: the state after each step, then the same state at the end of every frame without a step (category `noStepFrame`) and at the end of a step's own frame (`stepFrameAfter`, the render right after the step). The state covers:

- every object in the cell's object list, with nested body damage, stats, action context, path behaviour and generator (not the animation player's internals);
- the squares within 15 of the player at the player's level, with their per-player lighting;
- `GameTime`;
- the update scheduler;
- the world sounds;
- the static fields of the sprite, square, cell, window, player, zombie, character, moving-object, lighting, camera and utility classes;
- the shared generator.

A tracer also wraps the game's `Rand` generators and records who draws from them between two steps (thread, caller stack).

**Leaks found and fixed** (all under the cap only):

| field(s) | how it leaked | fix |
|---|---|---|
| `RandAbstract.id` and the generator state | per-frame code draws from `Rand`. The tracer names `FMODManager.tick` < `SoundManager.Update` (about 2,000 draws), `Food.getActualWeight` → `getExtraItemsWeight` → `InventoryItemFactory.CreateItem` (temporary items for a shown weight, about 1,200 + 1,200), and a UI model's `AnimLayer.startLiveNodeTracks` (44). | The generator's state (`CellularAutomatonRNG` cells + index) and `RandAbstract.id` are saved at the end of each step frame and put back before the next step, so the roll sequence advances per step only. The console counts it: "generator restored before ~1,900 steps" of about 2,040 in a brawl. |
| `LightingJNI.updateCounter`, `JNILighting.updateTick` / `vis` | the per-frame `LightingThread.update` ran between steps (the player's vision, which the simulation reads) | `LightingThread.update` runs on step frames only. |
| `LightingJNI.visionConeLerp` | the vision cone lerps a fixed 0.033 per call with no time scaling, and render code calls it too | Saved and restored with the generator, so it advances once per step. |
| `IsoSprite.alphaStep` | set by the cell update from the step's 30 fps multiplier and applied once per drawn frame to object fades, so fades ran about 15x fast | Set from the frame's own multiplier before each render. |
| `IsoObject.isSceneCulled`, `isAddedToModelManager`, `persistentOutfitId` / `Init`, `runSpeedModifier`, `walkSpeedModifier`, `updateModelTextures`, `dressInRandomOutfit`, `itemVisuals`, and the cull's own `pzoptSightRank` / `pzoptSightPend` (b10) | `IsoWorld.renderInternal` → `sceneCullZombies` / `sceneCullAnimals` ran every frame. The culled flag picks a zombie's update tier (`MovingObjectUpdateScheduler`, culled → minimum rate) and feeds the player's visible-zombie counts. `setSceneCulled` → `ModelManager.Add` dresses a zombie entering view (outfit, speed modifiers, random draws). The cull also sets the animation player's blending and the model instance skip. All of this happened on frames without a step, under a per-frame model-add time budget, and under `simInterp` from blended positions. The integration agent's b9 leak run saw the same nine fields. | The scene cull runs on step frames only (`SimCap.skipCull()`), and under `simInterp` on the simulation's positions and camera (`SimInterp.simValuesForCull`). |

**What is drawn between two steps after the cull fix.**

- **Cap alone.** No position or camera changes between steps, so the culled set computed on the step frame is exactly the one the next frames draw. Nothing can enter the view between steps.
- **With `simInterp`.** The drawn positions lag the simulation by at most one step. A zombie the step brings into view is added on that step's frame and drawn from the next frame at its blended position. The cull keeps stock's off-screen margin, so a zombie at the edge is already added before it is drawn on screen.
- **Not split.** A split (cull every frame for drawing, apply only the flag and the model add on step frames) was not needed: nothing is drawn late.

**Residual fields.** Run leak4 (b10, cap alone, `gtw-simcap-gs-leak4-20261204-115643`, 1,111 frames without a step) and leak5 (b11, cap + `simInterp`, `gtw-simcap-gs-leak5-interp-20261204-124250`, 987 frames without a step). Both had 0–4 zombies a frame on the 1/16 update tier (the console's tier census), so the detector covered some objects at that tier. Writer is the code that changes the field on a frame without a step.

| field | writer on a frame without a step | readers | read inside the step? |
|---|---|---|---|
| `GameTime.fpsMultiplier`, `GameWindow.averageFPS` | the frame loop (frame's own values) | everything; the step puts its own values in (`enterStep`) and restores them after | the step reads its own values |
| `GameWindow.currentTime` / `updateTime` | the frame loop | the frame limiter, a getter | no |
| `IsoSprite.alphaStep` | `SimCap.beforeRender` (frame's own) | object fades in the render | no (fixed leak, above) |
| `RandAbstract.id`, generator state, `visionConeLerp` | render code (FMOD tick, item weights, UI model, cone) | the whole simulation | yes, but restored before each step: the step never sees a frame's draw |
| `JNILighting.updateTick` / `vis` (leak4: 14 / 2 frames; leak5: none) | the render's lazy per-square light refresh from the native snapshot | the step's lighting read | it reads them, but the native snapshot only changes in `LightingThread.update` (step frames only), so the refresh between steps writes the values the step's own refresh would |
| `LightingJNI.pzoptNewDeferred` (1 frame) | a counter in the lighting read | the stats line only | no |
| `IsoGameCharacter.shadowBm` / `shadowFm` | `renderShadow` | the render | no |
| `IsoCell.stencilAreas`, `tempPlayerCutawayRoomIds`, `tempPrevPlayerCutawayRoomIds` | render cutaway | render cutaway | no |
| `BaseVehicle.nameCoordFrame` | the render's name coordinates | the render | no |
| `IsoPlayer.dirtyRecalcGridStackTime` | a render decrement (`FBORenderCell`) and setters | no reader in 42.23 (dead field) | no |
| `readyModelData`, `textureCreator` (4 frames) | `checkUpdateModelTextures`, `ModelSlotRenderData` (render) | the render | no |
| `IsoZombie.pzoptSightRank` | `FirstSight.won` in the cull | `FirstSight.grant` (`CharDraw.start`, render) | no; the cull is now step-frame only |
| `pzoptSightPend`, `pzoptSightWaitNs` (leak5: 3 frames) | `FirstSight.grant` (`CharDraw.start`, render) | `FirstSight.waiting` / `deferred` → `ModelSlotRenderData`, the cull, `ZombieLod` light, `MeleeRig` (not active in these rigs) | no |
| `pzoptSightDefer`, `pzoptClothedNs` | `FirstSight` (render) | the render | no |

In leak5 the fields changing between steps are only `nameCoordFrame`, `fpsMultiplier`, `stencilAreas`, `tempPlayerCutawayRoomIds` (987 frames each, render-only) and `pzoptSightWaitNs` (3). None of the integration agent's nine appear between steps. They appear only in `stepFrameAfter`, where a 60 fps game's cull runs too.

### Step length

These numbers come from `pzopt-simcap.out` of the brawl runs (step frames after 8 s): the step's own time delta and its multiplier.

| | steps | mean | sd | p1 | p5 | p50 | p95 | p99 | max | multiplier p1 / p99 |
|---|---|---|---|---|---|---|---|---|---|---|
| lock-60 refs (fx-ref4–6) | 5,437 | 16.667 ms | 0.276 | 16.660 | – | – | – | 16.674 | 25.94 | 1.000 / 1.000 |
| lock-60 refs (b3 lk60 1–3) | 5,410 | 16.667 ms | 0.274 | – | – | – | – | – | – | 1.000 / 1.000 |
| caps (fx-cap1–6, b7) | 11,041 | 16.671 ms | 0.730 | 15.372 | 15.854 | 16.681 | 17.421 | 17.871 | 71.43 | 0.922 / 1.072 |

- **The locked game steps with the exact nominal multiplier.** Stock rounds its frame delta to the lock, so the multiplier is 1.000 on every step.
- **The cap measures the gap.** About 2 % of steps are more than 7 % off nominal.
- **No clamp.** No step hit stock's clamp at 5, and none was over 83.3 ms.
- **The fix, `simStepNominal`.** A step within ±25 % of 1/N uses the nominal multiplier and fps; a longer one (a hitch) uses the measured gap. The debt pacer keeps 60 steps a second over the long run, so the clock does not drift; the measured +0.02 % would be at most about 1 s an hour.
- **Cost.** Three lines, unit-tested (SimCapTest section 8). On since b10.
- **Effect on behaviour.** The b10 brawls include it and lean the same way, so the jitter was not the cause.

### Brawl rig (60 zombies, 34 s, 5120x2160, tiers on; `harness/brawl.py` + exact permutation test)

References: 6 runs at the stock 60 fps lock (`gtw-simcap-gs-brawl-lk60-ref1/2/3` on b3, `-fx-ref4/5/6` on b7). Caps (cap 60 uncapped):

- 6 runs with the first leak fixes (`-fx-cap1…6`, b7);
- 4 runs with the cull fix and `simStepNominal` (`-fx2-cap7…10`, b10).

| metric | ref mean (sd) | b7 caps (6) | b10 caps (4) | b10 − ref, p | pooled 10 caps − ref, p | before any fix (3 caps) |
|---|---|---|---|---|---|---|
| distance at 5 s | 18.62 (0.15) | 18.55 | 18.61 | −0.01, 0.91 | | 18.75 |
| distance at 10 s | 16.26 (0.25) | 16.36 | 16.35 | +0.09, 0.62 | | 16.94 |
| distance at 20 s | 12.48 (0.62) | 12.75 | 12.72 | +0.24, 0.67 | +0.26, 0.51 | 13.84 |
| final distance | 9.47 (0.66) | 10.27 | 10.33 | +0.85, 0.28 | +0.82, 0.13 | 11.30 |
| zombies targeting | 25.8 (2.1) | 25.2 | 24.3 | −1.5, 0.28 | | 22.8 |
| within 12 tiles | 27.2 (1.6) | 26.1 | 26.1 | −1.1, 0.37 | −1.0, 0.24 | 24.1 |
| within 4 tiles | 16.7 (2.1) | 15.3 | 15.8 | −0.9, 0.47 | | 14.8 |
| hits / s | 0.078 | 0.039 | 0.000 | −0.078, 0.043 | −0.055, 0.061 | 0.069 |
| damage / s | 0.28 | 0.13 | 0.000 | −0.28, 0.033 | | 0.15 |

- **Through 20 s the caps sit on the references** in both builds.
- **The end of the run leans the same way on b10 as on b7:** about 0.8 tiles further and fewer hits on the player. All four b10 caps had no hit; one of six references also had none.
- **Jev** (`brawl.py`): b10 caps "less_aggressive" 0.96, "same" 0.03; pooled 10 caps "less_aggressive" 0.84, "same" 0.15.
- **Not caused by** the cull leak or the step jitter.
- **Hits are rare** (0–5 a run). The lean is open: not significant at 5 % on distance, borderline on hits.

**30 Hz and 20 Hz** (b7, one run each, lock = rate through `simLockFps`):

| | 30 Hz | 20 Hz | ref range |
|---|---|---|---|
| distance at 10 s | 15.79 | 15.77 | 16.02–16.60 |
| distance at 20 s | 11.29 | 11.42 | 11.90–13.34 |
| final distance | 7.91 | 7.70 | 8.64–10.38 |
| targeting | 30.2 | 26.6 | 23.6–28.9 |

The horde closes in slightly faster than every reference at the low rates, the opposite sign to 60 Hz's late lean. Jev: "same 0.89".

### Horde-shoot bench (150 zombies, Jev directing, 5120x2160)

**Setup.**

- **Flags.** Bench `horde-shoot` with the ladder's flags (`gtw-ladder-horde-off-20261204-100733/run.opts`) minus `devLadderCensus`:
  - `--flag showcase=horde director=jev burn=false fire_line=false no_attack=true horde=150 mags=20 horde_when=ready sidearm=Base.Revolver_Long sidearm_rounds=60 end=horde_dead end_cap=90 zoom=1`;
  - `--option focusloss=false --option panCameraWhileAiming=false`;
  - the pass's standard configuration, wrapped, no `--record`.
- **Round-4 runs** add `--prop devShotLog=true`.
- **Arms:**
  - A: the game's 60 fps lock (`--option frameRate=60 --option uncappedFPS=false`, plus `simRateHz=60`, which stays inert under the lock);
  - B: `simRateHz=60`, uncapped;
  - C: B + `simInterp=true`;
  - D: uncapped, no cap.
- **Director.** `harness/showcase-director.py --runs 7` was started before each batch of seven. Both directors exited after their seventh run, and no director process is left.

**Code check before the runs.** What happens under the cap:

- **Director and showcase rig.** `Harness.onFrame` is called from `Stats.frameTick` ← `IsoChunk.update`, inside the step. So `Showcase.tick` (the director's command, the aim point, `fireDown`, `holdButtons`, held movement keys, reload, equip, sidearm draw) runs once per step on the simulation's values.
- **Input.** `Mouse.update` applies the buttons in the input poll (step frames only). `GameKeyboard.isKeyDown` answers held keys as levels to the player's update.
- **Firing.** `BallisticsController.update` and `BallisticsTarget.update` run in `IsoGameCharacter.updateInternal`. The camera targets come from `CombatManager` (step only). Character animation advances in `postUpdateAnimating` (step).
- **Measurement.** `RagdollWatch` samples inside the step over 50 ms windows on simulation values (its frame count is per step: 59.6 fps in A, B and C). `pzopt-horde.out` is written once at the end.
- **No harness change was needed.**

**The bug the first capped runs found (fixed in b11).**

- **Symptom.** B1 and C1 on b10 never fired (0 rounds in 90 s, "aiming false").
- **Cause.** `Mouse.update` accumulates the right-button hold with `getRealworldSecondsSinceLastUpdate()` = 1/60 × `fpsMultiplier`. Under the cap the poll runs once per step but before `enterStep`, so at 600 fps the 0.15 s aim hold took about 1.5 s, and the rig re-pressed before that.
- **Fix.** `timeRightPressed` now adds `SimCap.inputSeconds(...)`: the step's seconds under the cap, the game's value otherwise. One override line, plus SimCapTest section 9.
- **The rest of the poll is clean.** No other code in it reads frame time (`AimingMode`'s lerp is gamepad-only).
- **A real player would have hit it too.**

**All runs** (time from the horde's arrival to the last kill; bulk = time with more than 10 zombies left, 2 s resolution):

| arm | run | build | end | clear | bulk | rounds | rounds / kill | head-aimed / kill | reloads |
|---|---|---|---|---|---|---|---|---|---|
| A | `gtw-simcap-hs-A1-lk60-20261204-122017` | b10 | dead | 34.9 s | 34 | 156 | 1.04 | 0.97 | 4 |
| A | `gtw-simcap-hs-A2-lk60-b12-20261204-134257` | b12 | dead | 38.8 s | 36 | 159 | 1.06 | 0.98 | 5 |
| A | `gtw-simcap-hs-A3-lk60-b12-20261204-135209` | b12 | dead | 40.0 s | 36 | 170 | 1.13 | 1.06 | 5 |
| A | `gtw-simcap-hs-A4-lk60-b12-20261204-140106` | b12 | dead | 41.9 s | 42 | 183 | 1.22 | 1.15 | 5 |
| B | `gtw-simcap-hs-B1-cap-b11-20261204-124810` | b11 | dead | 41.0 s | 40 | 179 | 1.19 | 1.10 | 5 |
| B | `gtw-simcap-hs-B2-cap-b11-20261204-125752` | b11 | dead | 46.7 s | 46 | 202 | 1.35 | 1.23 | 6 |
| B | `gtw-simcap-hs-B3-cap-b12-20261204-134556` | b12 | dead | 39.4 s | 36 | 167 | 1.11 | 1.01 | 5 |
| B | `gtw-simcap-hs-B4-cap-b12-20261204-135508` | b12 | dead | 40.7 s | 40 | 172 | 1.15 | 1.05 | 5 |
| C | `gtw-simcap-hs-C1-interp-b11-20261204-125124` | b11 | **end cap, 1 left** | – | 40 | 350 | 2.35 | 1.08 | 11 |
| C | `gtw-simcap-hs-C2-interp-b12-20261204-134907` | b12 | dead | 39.4 s | 34 | 163 | 1.09 | 0.99 | 5 |
| C | `gtw-simcap-hs-C3-interp-b12-20261204-135808` | b12 | dead | 42.4 s | 42 | 161 | 1.07 | 0.97 | 5 |
| D | `gtw-simcap-hs-D1-uncapped-20261204-123303` | b10 | dead | 37.0 s | 34 | 186 | 1.24 | 1.16 | 5 |
| D | `gtw-ladder-horde-off-20261204-100733` | ladder | dead | 34.2 s | 34 | 167 | 1.11 | 1.02 | 5 |
| (ref) | `gtw-ladder-horde-on-20261204-101229` (keys on) | ladder | dead | 38.4 s | 34 | 163 | 1.09 | 1.05 | 6 |

Every run is at `resolution=5120x2160`.

- **Every run's sidearm** was drawn at the primary's second reload (equip action, 6 rounds) and switched back; no run jammed.
- **Ragdolls.** 0 abnormal episodes of any kind (fly, slide, drift, spin, under, above) and 0 off-thread ragdoll calls in every run.
- **Exceptions.** The only kind is the game's own `IllegalStateException` from `setForwardDirection` (LungeState), 0–4 a run in every arm including the lock and uncapped.
- **Quit.** Every run quit cleanly (`quit requested`, crashed=0).
- **The two capped runs on b10** that never fired (`-hs-B1-cap-20261204-122536`, `-hs-C1-interp-20261204-122922`) are the aim-hold bug and are excluded.

**Lock against cap** (A1–A4 against B1–B4, exact permutation test, two-sided):

| | lock (4) mean, range | cap (4) mean, range | diff | p |
|---|---|---|---|---|
| rounds per kill | 1.11 (1.04–1.22) | 1.20 (1.11–1.35) | +0.09 | 0.29 |
| head-aimed rounds per kill | 1.04 (0.97–1.15) | 1.10 (1.01–1.23) | +0.05 | 0.43 |
| clear time | 38.9 s (34.9–41.9) | 42.0 s (39.4–46.7) | +3.1 | 0.29 |
| bulk time | 37.0 s (34–42) | 40.5 s (36–46) | +3.5 | 0.34 |

Interp against lock: rounds per kill p 0.29 (C1's stragglers in it), head-aimed per kill p 0.66, clear time p 0.47 (two cleared runs), bulk p 0.69.

**The ranges overlap on every measure. The earlier "the horde dies slower under the cap" was one lock run (A1, the fastest of the four).** B2 is the slowest run of all fourteen. Without it the caps sit inside the lock's range.

**Per-shot log (round 4, b12; `harness/shotlog.py`).**

| | lock (A2–A4) | cap (B3, B4) | interp (C2, C3) |
|---|---|---|---|
| rounds | 512 | 339 | 324 |
| lethal (a zombie died within 300 ms) | 76.4 % | 75.8 % | 79.9 % |
| overkill (target already dying / dead, or hit in the last 300 ms) | 3.7 % | 2.9 % | 4.0 % |
| non-lethal hit on the target | 1.0 % | 1.5 % | 1.2 % |
| damaged only another zombie (the first in the line of fire) | 15.6 % | 16.2 % | 12.0 % |
| miss (<2 / 2–5 / 5–10 tiles) | 12 / 2 / 3 | 10 / 0 / 2 | 5 / 1 / 3 |
| zombies within 2 / 5 tiles at the press (mean) | 25.1 / 32.5 | 25.2 / 33.5 | 20.3 / 25.8 |
| aim error at the round, lethal rounds (median px) | 28 | 22 | 27 |
| lethal round → next trigger press (median / p90) | 51 / 83 ms | 52 / 85 ms | 52 / 85 ms |

- **No category differs between the arms.** The extra rounds of a slower run, in any arm, are mostly rounds that hit a zombie in front of the target, and they grow with the crowd at the player's feet. A4 at the lock (near2 30.4) needed 1.22 rounds a kill, and B4 under the cap (near2 31.1) 1.15. That is arrival with the same accuracy, not overkill, misses or non-lethal head hits.
- **No mechanism to fix.**
- **Attribution caveat.** The log credits damage within 300 ms of a round. 18–23 kills a run fall outside that window (deaths that complete later), so kill totals come from `pzopt-horde.out`.

**The trigger** (all arms).

- **One round per pull.** Pulls minus the pulls that timed out without a round equal the rounds within 1–4: A1 152/156, B1 177/179, B2 197/202, D1 182/186, D2 166/167.
- **No pull lost or doubled.**
- **Pull length.** A pull lasts three steps under the cap as at the lock (p50 50 ms), against 35 ms uncapped.
- **Rate of fire.** 4.33–4.37 rounds a second capped, 4.47 at the lock (A1).

**Jev (`harness/ragdoll-judge.py`, round 3).**

- B1 + B2 vs A1: `same_as_stock` 0.95.
- C1 vs A1: 0.82.
- A1 vs D1 + D2: 0.88.

Round-4 runs: 0 abnormal episodes and 0 off-thread calls everywhere.

**The interp arm's stragglers.**

- **They did not recur.** In C1 two zombies stayed 22–24 tiles out for the last 40 s (PathFind, TurnAlerted, idle), the run ended at the cap, and 175 blind rounds went at them. C2 and C3 cleared, as did every round-4 run. Their last five zombies (`pzopt-straggle.out`) were always within 11 tiles and always on the FULL update tier, and each moved whenever it was meant to.
- **C1 cannot be followed.** It ran before the log existed, so its stragglers' tier and state sequence are not recorded. C1's console tier census shows 28–45 zombies a frame on the 1/16 tier in that run.
- **A stale restore is ruled out by the code.** `SimInterp.beforeRender` saves each object's position immediately before writing the blended one, and `afterRender` writes exactly that back. A restore can never write an older position, whatever the object's tier.
- **The leak detector** ran on the brawl, with 0–4 zombies a frame on the 1/16 tier, and showed no simulation field of theirs changing between steps.
- **Count.** Stragglers so far: 1 of 3 interp runs, 0 of 11 other horde runs.

### Crash test (ram path at about 105 km/h, one run each, b7)

| run | crashes | condition | hp |
|---|---|---|---|
| lock-60 reference (`gs-crash-fx-ref`) | 108 → 109 | 3500 → 3266 | 81.2 |
| cap 60 (`gs-crash-fx-cap`) | 108 → 109 | 3500 → 3131 | 66.9 |
| cap + interp (`gs-crash-interp`) | 108 → 109 | 3410 → 3099 | 94.1 |

- The ram registers with damage in every variant. Interpolation reads no Bullet getter, so the collide latch is untouched.
- Damage size varies with the impact angle. Single runs cannot compare the amounts.

## Stage B: `simInterp`

**What it does.**

- **Recorded after each step:** `SimCap.exitStep` → `SimInterp.afterStep` records every character's position, every vehicle's position and Bullet transform, and the camera offsets.
- **Before each render:** `GameWindow.frameStep` calls `SimCap.beforeRender()` just before `VehicleSmooth.beforeRender()`. It draws the state of the frame's time minus one step interval, the blend of the last two steps:
  - **characters** (zombies, the player, animals): x/nx, y/ny, z/lz;
  - **vehicles:** origin lerp, rotation slerp, `updateTransform`, seated passengers at their seat;
  - **camera:** offX/offY.

  `SimCap.afterRender()`, after `VehicleSmooth.afterRender()`, and `frameEnd` put back the values saved just before the render.
- **The scene cull** runs on the simulation's positions and camera (`SimInterp.simValuesForCull`).
- **Tiered zombies (b9).** A character blends between its last two position changes over its own gap (at most 4 steps; longer counts as starting to move, one interval back).
- **Reset.** An object is drawn where the simulation has it when it is new, jumped more than 1.5 tiles, changed floor, is seated, or was moved after the step by something else. The camera is not blended across a jump of more than 400 px.
- **Poses stay at the step rate.** Only positions and the vehicle transform are blended.
- **What the render reads.** The CharDraw object walk starts inside `renderInternal`, after the swap, so it reads the drawn values. The bone / skin / shadow-prep workers run in the step on step values.
- **Vehicles.** VehicleSmooth's own blend between physics steps runs after this one, on the same frame clock.

### Cost (game thread)

- **In-run A/B** (`gs-interp-ab`, Louisville, cap 60 in both halves):
  - `simInterp` 80.3 µs a frame (timed inside the run);
  - frames without a step 1.95 → 2.06 ms CPU;
  - 297.5 → 291.3 fps.

  The paired test's noise (±0.27 ms) is far above the cost.
- **Whole runs:** 77.4 µs (Louisville, about 1,000 characters), 75.0 µs with frameQueue off, 3.9–4.6 µs on the brawl and drive (about 60 zombies). The cost scales with the characters in the cell.

### Motion (`devSimMotionLog` + `harness/simmotion.py`)

**Method.** Judder is a frame's distance from a local quadratic fit in time (±80 ms), in screen pixels. A stall is a frame that moved less than 10 % of the fitted step. The Louisville route teleports the player tile by tile, so motion was measured on the brawl (still camera) and a 60 km/h drive at zoom 1.

| rig, run | fps | tracked | judder median | p99 | stalled frames |
|---|---|---|---|---|---|
| brawl, uncapped, no cap (`gs-mb-uncapped`) | 813 | zombies | 0.04 px | 0.53 px | 23 % |
| brawl, cap alone (`gs-mb-cap`) | 838 | zombies | 0.26 px | 2.79 px | 95.5 % |
| brawl, cap + interp, b8 (`gs-mb-interp`) | 812 | zombies | 0.06 px | 2.60 px | 30 % |
| brawl, cap + interp, b9 gap blend (`gs-mb-interp9`) | 833 | zombies | 0.05 px | 1.96 px | 44 % |
| drive, uncapped, no cap (`gs-md-uncapped`) | 862 | camera | 2.80 px | 5.96 px | 88.5 % |
| drive, cap alone (`gs-md-cap`) | 872 | camera | 4.49 px | 12.97 px | 93.1 % |
| drive, cap + interp, b8 / b9 | 871 / 878 | camera | 1.53 / 1.52 px | 4.05 / 4.02 px | 0.3 % |

- **The cap alone** shows the world in 60 Hz steps: 93–96 % of frames repeat the last position.
- **The driving camera.** With interpolation it moves on every frame and is smoother than today's uncapped game.
- **Zombies.** With interpolation their median matches the uncapped game; the p99 stays about 4x higher (update tiers, stop-start motion).

### Added delay (modelled from the measured frame times, not measured)

- **Today's uncapped game** (171 fps): about **9 ms**.
- **Cap alone** (305 fps): about **13 ms**.
- **Cap + interp:** about **20 ms**, which is +11 ms against today's uncapped game.
- **A 60 fps player:** about **25 ms**.

Input is polled with the step in every variant: an input waits 8.3 ms on average for the next step, as a 60 fps player waits for its next frame.

### Input per frame: not done

Per-frame input with edges latched for the next step needs new overrides of `GameKeyboard`, `Mouse` and `GameInput`. Input stays with the step. Any timer in the input poll must count the step's time (the aim-hold bug).

### Clip

Not attempted. A 5120x2160 devCapture readback at these rates would change the frame times. The motion logs are the evidence.

## What a player would notice

- **Cap alone.** fps doubles in the horde, but the world and camera move in 60 Hz steps. Frame times alternate between step frames (about 8 ms) and the frames between them (about 2 ms), while p99 and the 1 %-low improve.
- **Cap + `simInterp`.**
  - Driving and the camera are smooth, smoother than today's uncapped game.
  - Walking zombies move on every frame; some lower-tier zombies show a slight unevenness.
  - The world shows about 11 ms later than today's uncapped game (about 5 ms sooner than at 60 fps).
  - Poses stay at 60 Hz.
- **Combat.** Aiming, the trigger, kills per round and ragdolls are as at the 60 fps lock. In the brawl the zombies hit the player slightly less at the end of the run (not settled).

## What changes for Lua mods and multiplayer

- **Lua mods.** `OnTick` and the other tick events fire at the step rate, as on a stock machine at 60 fps. `OnRenderTick`, UI draws and the UI update stay per frame. With `simInterp`, a render event sees the drawn position; a tick event sees the simulation's own.
- **Multiplayer.** The cap is inert there by an explicit check.

## Dead ends and pitfalls

- **gtab.py and short periods.** `harness/gtab.py` drops 150 ms at both ends of an alternation period; use `harness/simcap.py`.
- **The harness limiter is not a 60 fps player.** `frameCapFps=60` leaves the frame lock at 240.
- **The Louisville bench route teleports the player.** It is useless for motion; use the brawl or a drive.
- **The paired A/B is too noisy for small costs**; use the per-frame timing (`interp_ns`).
- **GtAb bit 40 is shared** (bit 45 in the merged tree).
- **The detector's own cost** drops fps to about 91.
- **The input poll runs before the step's values.** Time-based input code reads the frame's own multiplier there.
- **A single reference run is not a range.** The round-3 "slower kills" came from one lock run. Uncapped runs fire faster and are no clear-time reference for a 60 Hz arm.
- **`queue.sh submit run --bench horde-shoot` prepends the catalog's `--record`.** Without a monitor, submit the flags yourself.
- **A submit still waiting for its plan has no status.** `cancel` answers "unknown"; kill the submit by PID and mark the job cancelled.

## Recommendation

| Key | Recommendation |
|---|---|
| `simRateHz` | **Opt-in candidate; the brawl lean is still open.** Saving 78–80 % of the predicted update time and 2x fps in the horde. No leak into the step that the detector can see. Horde shooting is the same as the 60 fps lock (4 + 4 runs, every measure overlapping), and ragdolls are the same. Open: the brawl's end-of-run lean (final distance +0.8 tiles, p 0.13; hits p 0.061; Jev "less aggressive" 0.84). Keep off by default. |
| `simLockFps`, `simStepNominal` | Keep: they are part of `simRateHz`. |
| `simInterp` | Opt-in candidate with `simRateHz` (without it the cap shows 60 Hz motion). Open: one straggler run in three (C1), not recurring in C2 / C3. |
| `devSimLeakCheck`, `devSimMotionLog`, `devSimRateCycle*`, `devSimCapLog`, `devShotLog` | Keep as dev rigs. |

The maintainer decides:

1. **Whether the brawl lean must be settled first**, with 6–8 more brawl runs a side plus an attack log on the zombie side (the counterpart of the shot log), before the cap is offered as an option.
2. **Whether the cap with `simInterp` is acceptable** at about +11 ms of visual delay against today's uncapped game.
3. **Whether input should move to per-frame sampling** with a latched edge queue (three new overrides).

## Files

- **New:**
  - `src/pzopt/pzopt/SimCap.java`
  - `SimCapAb.java`
  - `SimInterp.java`
  - `SimLeak.java`
  - `ShotLog.java`
  - `tests/pzopt/SimCapTest.java` (pacer, rate cycle, interpolation alpha, gap blend, nominal step, input seconds)
  - `harness/simcap.py`
  - `harness/simmotion.py`
  - `harness/shotlog.py`
- **Changed:**
  - `src/overrides/zombie/GameWindow.java` (two methods)
  - `src/overrides/zombie/iso/IsoWorld.java` (`renderInternal`: the cull gate)
  - `src/overrides/zombie/input/Mouse.java` (`update`: one line)
  - `src/pzopt/pzopt/Config.java` (keys)
  - `src/pzopt/pzopt/GtAb.java` (one line)
  - `src/pzopt/pzopt/Showcase.java` (six `devShotLog` hook lines)
  - `docs/override-edits.md`
  - `src/lua/client/pzopt/pzopt_optimizations_classes.lua` (regenerated by the build)
- **Since snapshot `simcap-r3`:**
  - changed: `src/pzopt/pzopt/Config.java` (`devShotLog`), `src/pzopt/pzopt/Showcase.java` (6 hook lines; not in the r3 snapshot);
  - new: `src/pzopt/pzopt/ShotLog.java`, `harness/shotlog.py`;
  - regenerated by the build: `pzopt_optimizations_classes.lua`.
- **State.** Nothing is committed or pushed (worktree `/home/diegov/pzopt-wt/gtw-simcap`, branch `gtw-simcap`).
  - Last green build: `gtw-simcap-b12` (audit 9,628 unedited methods, 0 mismatches; `scripts/test.sh` exit 0, SimCapTest OK).
  - Run log: `/home/diegov/pzopt-wt/gtw-shared/notes/simcap.md`.
  - No director process is left.
- **To resume:**
  - the brawl lean (more runs a side and a zombie-attack log);
  - a straggler hunt with `devShotLog` on in more interp runs;
  - per-frame input;
  - a lower-cost interpolation walk (on-screen characters only) if 80 µs matters.
