# Minecraft-mods video pass, package budget (2026-12-11, worktree ~/pzopt-wt/vid-budget, offline only: no game run)

## Findings: package `budget` (GPUShift, ServerCore, Particle Core, Async, Entity View Distance)

### 1. Result
Only two of the six techniques were worth code: a quality governor and the lamps of burning characters. Reading the fire code also turned up a thread race in code that ships on by default. There are three new keys, all off, plus one harness flag; everything is built and tested but never run in the game, so no frame-time gain is claimed.

### 2. Techniques

The census is one Louisville run, `mc-entity-census-lou-20261205-164902`: 4,003 frames, 160 fps, 1 ms CPU sampling. The bar for building was 0.2 ms of game thread.

| Technique (mod) | Status | Offline number | Still open |
|---|---|---|---|
| Activation range for non-zombies (ServerCore) | Bounded, not built | Animals 0.26 ms a frame, 0.19 of it their sight pass; vehicles 0.14; world items 0.017; corpses 0.002 | The sight pass is just under the bar, and taking it would change behaviour |
| "Lobotomized" zombies (ServerCore) | Bounded, not built | Game thread: path state 0.015 ms, path engine 0.056 ms; the rest is on workers and the path thread | Nothing |
| Async cost model (Async) | Bounded, not built | An earlier pass tried an adaptive threshold (`batchInline`) without gain; every serial leftover is under 0.06 ms | Nothing |
| Entity View Distance | Bounded, not built | Item pass 41-49 µs, at most 4.6 quads under 8 px a frame (earlier findings) | Nothing |
| Fire and smoke (Particle Core) | Built: `fireLampShare`, `fireIgniteGuard`, flag `burn=N` | Simulation below | The real cost of a burning horde; no run on disk contains one |
| Dynamic settings, fps presets (ServerCore, GPUShift) | Built: `governor`, `governorFps` | Controller tests and replay below | Whether it holds a rate in the game |

**Fire lamps.**
- **The cost.** The game already caps fires at 75, so the fire grid itself is cheap. Burning characters are not capped. Each carries a lamp that is removed and re-added on every square it crosses, and at night each change re-bakes chunk textures.
- **The key.** `fireLampShare=1` gives one lamp per square. `2` to `4` let burning characters share a lamp up to 1-3 squares away. Single player only.

The simulation is 20 s at 100 fps, on one floor, with zombies walking in a knot. Lamps combine by the largest value, as an earlier lighting study found.

| Scene | Share | Lamp changes a second | Chunk re-bakes a frame | Light error (of full brightness) |
|---|---|---|---|---|
| 100 burning, 0.7 squares/s | stock | 103 | 1.09 | 0 |
| | 1 | 56 | 1.09 | 0 |
| | 2 | 4.3 | 0.18 | at most 0.18 |
| | 3 | 1.7 | 0.07 | at most 0.35 |
| 100 burning, 1.5 squares/s | stock | 214 | 2.35 | 0 |
| | 2 | 12 | 0.48 | at most 0.18 |
| 30 burning, 0.7 squares/s | stock | 30 | 0.41 | 0 |
| | 2 | 2.1 | 0.10 | at most 0.18 |

- **Share 1 saves no re-bakes.** It lights exactly what stock lights, so the same textures change. Only 2 and up matter, and those are a visible trade.
- **Estimate, not a measurement.** At 0.17-0.28 ms a re-bake (the earlier wet-blood runs), 100 slow burning zombies cost about 0.2-0.3 ms a frame, and 0.03-0.05 ms with share 2. The sharing code itself costs under 1 µs a frame for 100 characters.

**The race (`fireIgniteGuard`).** With `entityUpdateParallel` (on by default), a calm zombie standing on a burning square catches fire on a worker thread. That changes the game's unsynchronised burning list and starts a sound. An exception there would switch parallel updates off for the session. This comes from reading the code; nobody has reproduced it. The guard updates such a zombie on the game thread, so it may catch fire one update later.

**Governor.**
- **Signals.** It compares the frame step with the budget (the cap, or `governorFps` when uncapped). How busy the game thread was tells it which side is the wall.
- **Ladder.** For the game thread it turns on, in order, the off-screen zombie tier, the zombie ladder, and the 60 Hz simulation. For the GPU it turns on dynamic resolution. It gives them back when there is room.
- **Limits.** Nothing is saved. A key the player, a pin or a mod has set is left alone. Single player only.
- **Constant loads (synthetic).** At most 12 switches in 300 s, across loads of 0.4-2.5 times the budget, with expected gains set both too low and too high.
- **Swinging loads (synthetic).** At most 2.1 switches a minute.
- **Replay.** Seven recorded runs at targets of 60, 144 and 240 fps gave 0 to 2.9 switches a minute. How far the frame rate improves in that replay follows from gains I assumed, so it is not evidence.
- **Cost.** A switch re-reads the settings: 18 µs warm, 93 µs cold.

### 3. Files and last build

All in `/home/diegov/pzopt-wt/vid-budget` (branch `vid-budget`, nothing committed):
- **New:** `src/pzopt/pzopt/FireLamps.java`, `src/pzopt/pzopt/Governor.java`, `tests/pzopt/FireLampsTest.java`, `tests/pzopt/GovernorTest.java`
- **Game classes:** `IsoGameCharacter.java` (catching fire, the fire lamp) and `IsoZombie.java` (`pzoptBatchSafe`), under `src/overrides/zombie/characters/`
- **Helpers:** `Config.java`, `UpdateBatch.java`, `Pacing.java`, `Scene.java`, `Harness.java`, under `src/pzopt/pzopt/`
- **Other:** `docs/override-edits.md`; `pzopt_optimizations_classes.lua`, which the build regenerates

**Merge point:** `Config.raw()` now reads the governor's values last, below everything else.

**Last full build:** exit 0; audit 10,008 methods compared, 0 mismatches.

**Tests:** the full suite exited 1 with four failures:
- `GcChoiceTest` and `ActionEvalSettleTest` are the two known ones.
- `FrameBatchBackgroundTest` and `PipelineTest` are timing tests, and one join in that run took 185 s. The likely cause is the build wrapper, which freezes jobs while Monster Hunter runs. Both passed when run alone, twice each.

The full suite has not been repeated since.

### 4. Run commands

`/home/diegov/pzopt-wt/vid-shared/runs/budget.md` has five runs, shortest first: two for the burning horde at night (share 0 against 3), two for the governor in Louisville (targets 240 and 140), and one for the fire race. The log is `/home/diegov/pzopt-wt/vid-shared/notes/budget.md`.

### 5. Decisions for the maintainer

1. **`fireIgniteGuard` on by default?** I recommend yes: it is a correctness fix, and only zombies on fire squares leave the worker batch.
2. **`fireLampShare`:** keep it off until the two fire runs show that a burning horde costs something. If it does, 2 is the value to try; 1 saves no re-bakes.
3. **`governor`:** keep it off until the two Louisville runs. Is the ladder's order right? The 60 Hz simulation is the strongest step and the most noticeable one.
4. **Animal sight range:** worth 0.19 ms at most in Louisville, for animals that notice things later. I would skip it.
