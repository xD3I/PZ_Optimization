# Zombie fidelity under a time budget (gtw-ladder, 2026-12-04)

Build 42.23.0-RC1 (revision `1abdfefce2`), worktree `~/pzopt-wt/gtw-ladder` (branch `gtw-ladder` from port-42.23 `babd8c6f`), uncommitted.
Package `gtw-shared/packages/ladder.md`: tier census, re-measuring `zombieLodDynamic` / `zombieSimLodTiles`, a budget controller
for the update tiers and the 3D-model cap, a 60 Hz rate floor, behaviour evidence, Lua and multiplayer effects. Every new key is off by default.

**Follow-up (same day, 10:40-12:30):** a chase test of the off-screen rung, the mechanism of the tier's behaviour change
with a deterministic per-update trace, and two small fixes. 13 runs (three over the ~10 asked: a mechanism run, a brawl
control and a too-short chase pilot), builds `gtw-ladder-b11` to `-b13`, all wrapped 5K. The short answer:
- The off-screen rung at 1/4 does not delay off-screen chasers (a 10 % later arrival is excluded).
- Stock's 1/16 tier is slow because **`ZombieGroupManager` acts only on one frame a second**, which a 1/16 zombie hits once in
  16 s: idle zombies stay idle about twice as long. Zombies walk at full speed. `zombieGroupTick` (off by default) makes the
  1/16 tier neutral.
- The first report's -28..-60 % per-tier speeds were inflated by the alternation rig (a one-update movement lag at every
  tier switch). Steady-window numbers replace them below.
- The brawl's "1/4 aggression" was not reproduced within a run; the per-zombie 1/4 tier is neutral. A whole-run gap of ~2
  tiles remains and is left open.

## Resolution and validity

- **Every number below is at 5120x2160** (`--wrap "gamescope --backend headless -W 5120 -H 2160 -w 5120 -h 2160 -r 240 --"`,
  `resolution=5120x2160` checked in every run's `pzopt-bench.out`) unless it is marked **2400x1350 (pilot)**. The three runs
  before 05:10 (`gtw-ladder-census-20261204-043031`, `gtw-ladder-off-20261204-050410`, and the lost `...-041934`) are
  pilot data. Their conclusions were all repeated at 5K.
- Configuration: the pass standard (uncapped, `tieredZombieUpdates=true`, G1, enhancements off), census `devLadderCensus=true`
  in every run. Capped runs use `--prop frameCapFps=N`. The 144 cap holds inside gamescope: the median frame was 6.95 ms
  (`gtw-ladder-cap144`). Louisville does not sustain 144 fps at 5K, so the mean was 137 fps.
- Louisville runs were verified with `bake_counters=` (strongMarks 5.6k-6.0k, strongPastBudget 0), `see_all=false`, a completed
  route and fps within the range of the other runs. **The settle-frame check was not possible**: no `--record` tonight.
- A/B method: within-run alternation on GtAb bit 40 (`pzopt.LadderAb`, names `zombieLadder`, `zombieRateFloor`, `zombieTiers`,
  `zombieOffscreenMin`, `zombieTierLatch`, and since the follow-up `zombieForceTier`, `zombieSeparateScale`, `zombieGroupTick`). Group 1 runs at 230 ms and group 2 at 370 ms, ABBA. They are read with `harness/gtabsec.py`
  (paired = on-runs against their neighbours, ± SE) and `harness/ladder.py <run> [--group 2] [--quarters]` (census per phase).
  The first report's speed numbers came from short-phase alternations (with 2 s phases a class that never changed still
  ranged 0.40-0.66 tiles/s), and they carry the transition lag described below. The follow-up uses 3 / 4.7 s phases and
  counts only steady windows, plus whole-run comparisons for the chase and the brawl.
- **Noise floor**: A/A placebo (`bakePrepParallel`, group 2 of `gtw-ladder-off5k`): game-thread CPU +0.11 ms by phase means,
  paired +0.17 ± 0.42 ms. The paired SEs of the runs are 0.28-0.58 ms. A difference under ~0.5 ms is one or two SE, and the
  package's bar is 0.2 ms.

## Task 1: census of the tiers in Louisville on 42.23

The 42.23 rule, read in `decompiled/zombie/MovingObjectUpdateScheduler.java`:
- A zombie whose `doRender` is set and that is not scene-culled gets the full tier above 55 fps.
- Every other zombie gets `getMinimumSimulationLevel`, which is 1/16 unless the zombie is attacking, staggered, climbing,
  falling or in a ragdoll.
- **A zombie's `doRender` is never cleared**; only dead bodies use it. So the "not rendered" branch never sees a zombie
  that has never had a model.

Census at 5K, uncapped, keys off (`gtw-ladder-baseU-20261204-090921`, 159.2 fps):

| class (per frame) | zombies | tier | updates/frame |
|---|---|---|---|
| on screen, 3D model | 178 | full | 178 |
| on screen, flat sprite (past the 3D cap) | 127 | 1/16 | 8 |
| off screen, never modelled (doRender stays true) | 1,168 | full | 1,168 |
| off screen, scene-culled (walked off with a model) | 1,224 | 1/16 | 78 |
| all | 2,698 | | 1,433 |

- Capped at 240 (`gtw-ladder-base240`, 193.2 fps) the split was 96 3D / 223 sprites / 979 off screen full / 1,049 culled,
  1,156 updates a frame. Under pacing, `zombieModelAddBudgetUs` keeps more zombies as sprites.
- Game thread: 97 % of a core uncapped, process CPU 32 % of 16 cores, GPU 38 %. **The game thread is the bound; the
  hardware is not saturated.**
- Cost of an update: the off-screen rung removed ~1,070 updates a frame for -1.07 ms of game-thread CPU and -6.8 ms of
  process CPU by phase means (`gtw-ladder-off5k`). That is about **1.0 µs of game thread and 6.4 µs of process CPU per zombie
  update**, most of it on the entity-pipeline workers.
- Game-thread time of the bucket loops themselves (`pzopt-ladder.out`): full 1.13 ms update collection + 0.25 ms postupdate,
  1/16 0.01 + 0.03 ms. The rest of a zombie update runs on the workers, and the game thread waits on it.
- Stock tiers against no tiers (`zombieTiers` alternation): updates 2,429 → 980 a frame, game thread **-1.04 ± 0.56 ms**
  paired (`gtw-ladder-walk`); replicated at -1.11 ± 0.46 ms (`gtw-ladder-quarter`).

## Finding: stock's 1/16 tier leaves idle zombies idle (ZombieGroupManager's once-a-second tick)

`devLadderCensus` samples every zombie's position every 16 frames, at its 1/16 slot, whatever its tier. It credits the
distance and wall time to the alternation phase, class, tier and action state at the first sample, and leaves out steps
over 3 tiles (zombie reuse). Since the follow-up it also keeps a **steady** table: only windows whose tier held from 32
frames before the window to its end. The time credit is checked separately (frames credited at each update against
frames elapsed).

**Result (follow-up, steady windows, Louisville 5K):** a zombie at stock's 1/16 tier walks as fast as a full one, but
spends about twice as long idle, so it covers ~20-35 % less ground. The cause is `ZombieGroupManager`, and a 15-line
catch-up (`zombieGroupTick`, off by default) makes the 1/16 tier neutral.

| run (all at 5K, Louisville) | tier | tiles/s | idle share | walk-state speed | path-state speed |
|---|---|---|---|---|---|
| `gtw-ladder-m2-steady` all full quarter | full | 0.435 | 28 % | 0.770 | 0.378 |
| `gtw-ladder-m2-steady` forced 1/16 quarters | 1/16 | 0.272 / 0.318 | 58 % / 49 % | 0.694 / 0.745 | 0.723 / 0.571 |
| `gtw-ladder-m2-steady` stock tiers, culled zombies | 1/16 | 0.213 | 60 % | 0.648 | 0.578 |
| `gtw-ladder-m3-group` forced 1/16, stock | 1/16 | 0.353 | 47 % | 0.785 | 0.635 |
| `gtw-ladder-m3-group` forced 1/16, `zombieGroupTick` | 1/16 | **0.425** | **32 %** | 0.782 | 0.445 |

- Per-update trace (`devLadderTraceMod=50`, 60 zombies, 108k updates in `gtw-ladder-m2-steady`; `trans.py` over steady
  update pairs): **an idle zombie leaves idle 0.434 times a second at full and 0.043 at 1/16** (10x less). Walking zombies
  stop at the same rate (0.097 against 0.104 a second). In `gtw-ladder-m3-group`, split by quarter: 0.056/s at 1/16 stock,
  **0.450/s at 1/16 with `zombieGroupTick`**, 0.14-0.30/s at full.
- The code (`decompiled/zombie/ai/ZombieGroupManager.java`): `preupdate` adds the frame's 30-fps multiplier to a global
  `tickCount` and resets it to 0 when it reaches 30, so it is 0 on **one frame a second**. `update(zombie)`, called from
  every zombie update once the zombie has not seen flesh or answered a sound for a while, returns at once unless
  `tickCount == 0`. Past the gate an idle zombie joins a group, a leader spreads out, and a member farther than
  `rallyGroupRadius` from its leader walks back. A full-rate zombie passes the gate every second. A zombie at 1/m is
  updated on that frame 1/m of the time: **once every 16 s at 1/16, every 4 s at 1/4**. Census of the gate in
  `gtw-ladder-m3-group`: 24,240 passes at 1/16, 21,643 of them `zombieGroupTick` catch-ups.
- **Correction to the first report's magnitudes.** The -28..-60 % of the first report (`gtw-ladder-walk`, `-quarter`, kept
  below for the record) came from 230 / 370 ms alternations that switch every zombie at once, and they are inflated by a
  second, purely transitional effect proven with the trace:
  - the movement an update applies is the animation root motion the **previous** update's animator step produced
    (`AnimationPlayer` accumulates it in `postUpdateAnimating`; `doDeferredMovement` / `PathFindBehavior2` read it at the
    next update and reset it);
  - so the first update after a tier change moves m_prev frames of animation while credited m_now: full → 1/16 moved
    0.0016 tiles per credited frame, 1/16 → full 0.0367, steady 0.0052-0.0071 (trace, walking states);
  - the movement waiting before the first update after a change belongs to the previous tier: before the first 1/16 update
    after full it is one full-rate step (0.033 per previous credited frame, as 0.037 between two full updates), before the
    first full update after 1/16 it holds 16 frames of motion (0.12 per credited frame against 0.004-0.036 otherwise), and
    the distance an update moves equals the movement it consumed (ratio 0.96-0.97 at full and at 1/16);
  - in normal play a zombie switches seldom and the loss at a drop is given back at the next rise (a one-update phase
    shift, no net slowdown). In a 230 ms alternation every 1/16 drop lost up to 15 frames out of ~37, and the census's
    attribution put the loss in the 1/16 phase and the gain in the other. The 1/4 tier looked neutral there because its
    first 1/4 update usually fell in the window credited to the previous phase.
- Not the cause:
  - `PathFindBehavior2` cutting a step at the next path node: 3.0-3.4 % of a 1/16 zombie's path distance is cut off against
    0.9-1.0 % at full (`pathcut` census, `gtw-ladder-m2-steady`, `-m3-group`), i.e. ~2 % of path walking. A remainder
    carry would fix that 2 %; not built.
  - The spotting roll (`1 - (1 - p)^multiplier`), the wander timer, `soundReactDelay`, `soundAttractTimeout`,
    `WalkingOnTheSpot`, `allowRepathDelay`, the path end step and the turn rate (`getMultiplierFromTimeDelta`) all scale
    with the multiplier.

The first report's numbers, for the record (alternation-based, inflated as above):

| class | tiers on (1/16) | tiers off (full) | change | run |
|---|---|---|---|---|
| culled | 0.291 tiles/s | 0.537 | -46 % | `gtw-ladder-walk` |
| sprites | 0.256 | 0.637 | -60 % | `gtw-ladder-walk` |
| culled | 0.35-0.36 | 0.49-0.50 | -28 % | `gtw-ladder-quarter` |
| sprites | 0.27-0.28 | 0.49 | -44 % | `gtw-ladder-quarter` |

- Method check of the first report: the on-screen 3D class, full in every phase, read 0.516-0.522 tiles/s in all four
  quarters of `gtw-ladder-walk`.
- This is the speed-per-tier class of the bug fixed in 42.11.0, and **it is present in stock 42.23** with the player default
  `tieredZombieUpdates=true`. It is a behaviour difference (time spent idle), not a movement-scaling bug.
- **The 1/4 tier**: by the same gate an idle zombie at 1/4 gets its group step every 4 s. In the chase runs (below) the
  off-screen zombies at 1/4 were not slower (0.206-0.215 tiles/s against 0.175-0.204 at full) and idled 48-50 % against
  43-44 % at full (steady). In the brawl diagnostic the 1/4 tier was neutral per state.
- Consequences:
  - Any key that puts more zombies at 1/16 makes more of them stand idle: `zombieOffscreenMin` at its first tier,
    `zombieSimLodTiles` and the sprites of `zombieLodDynamic` (stock's 1/16 rule). With `zombieLodDynamic` uncapped, 322
    on-screen sprites read 0.356 against 0.421 tiles/s.
  - With `zombieGroupTick` on, 1/16 would be neutral in a wandering crowd. Not tested: chasing zombies at 1/16 (no key puts
    a visible chaser at 1/16).

The time credit itself is exact:
- In a natural stock frame stream, 1/16 updates were 0.2-1.1 % over-credited and 0.2-0.4 % under-credited.
- The 8.7 % over-credit of the pilot run came from the alternation itself, which switches every zombie at once. A
  correction is in `pitfalls.md`.

## The keys (all off by default; single player only)

The `adjust` path is `ZombieLadder.adjust` in `MovingObjectUpdateScheduler.getUpdateSchedulerSimulationLevelForObject`, both
branches. Details are in `docs/override-edits.md`, section "Zombie fidelity under a time budget".

| key (default) | what it does |
|---|---|
| `zombieOffscreenMin` (false) | Off-screen zombies (no on-screen stamp from the last `sceneCullZombies`) farther than `zombieLadderNear` get `zombieOffscreenTier`. |
| `zombieOffscreenTier` (2 = 1/4) | The tier of the off-screen rung and of the ladder's off-screen segment and its sprites. Values: 0 = 1/16, 1 = 1/8, 3 = 1/2. Never below the minimum tier. |
| `zombieLadder` (false) + `zombieLadderTargetFps` (0) | The budget controller, described below. |
| `zombieLadderNear` (8) | The exclusion radius in tiles: no drop within it of any player. |
| `zombieLadderMaxDrop` (2) | The deepest on-screen drop, in tiers. |
| `zombieRateFloor` (false) + `zombieRateFloorHz` (60) | On-screen 3D zombies beyond the radius drop by the most tiers that keep them at ≥ 60 updates a second at the p75 frame rate. |
| `zombieTierLatch` (false) | Every tier change, stock's included, becomes time-exact. |
| `zombieGroupTick` (false) | Follow-up fix: a zombie at a coarser tier also takes `ZombieGroupManager`'s once-a-second tick when it fell in the frames its update covers. |
| `zombieSeparateScale` (false) | Follow-up: a zombie at 1/m steps out of an overlap by 1 - (7/8)^m per update instead of 1/8. No measured effect; keep off. |
| `devLadderCensus` (false) | Writes `pzopt-ladder.out` (since the follow-up also per state, steady windows, path cuts, separation and group-gate counts). |
| `devLadderTraceMod` (0) | Dev: with the census, every update of the zombies whose id is a multiple of N goes to `pzopt-ladder-trace.out`. |
| `devLadderForceTier` (-1) | Dev rig: every zombie at this tier (≥ its minimum), through the exact latch; alternation name `zombieForceTier`. |

The `zombieLadder` controller:
- It is `ZombieLod.next` on the game-thread step, every 250 ms. It cuts when the median step is over 97 % of the budget and
  climbs when the p90 is under 85 %, with no climb for 2 s after a cut. The budget is the cap, or the target when uncapped.
- Its level runs 1 → 0 over four segments:
  1. off-screen zombies (a stable hashed share) to `zombieOffscreenTier`;
  2. on-screen 3D zombies beyond the radius one tier down: occluded first, then the farthest, keeping the cull pass's nearest-first order;
  3. the same zombies two tiers down;
  4. the 3D-model cap, through ZombieLod's model count down to `zombieLodMin3d`.
- Under it, on-screen sprites get `zombieOffscreenTier` instead of 1/16.
- Every rung is ≥ `getMinimumSimulationLevel`. A rung drops only while the frame misses its budget.

The latch works as follows:
- A coarser tier is taken only on the frame after an update aligned with its slot, so the next update is credited exactly
  the elapsed frames. This applies to every drop of these keys.
- With `zombieTierLatch`, a finer tier waits for the frame after the next coarse update, unless the minimum tier asks for it
  at once (a fight, a ragdoll, a climb). Stock's immediate switch drops up to m-1 frames of a 1/m zombie's time.
- Unit test `ZombieLadderTest`: no update is ever credited more or less than the frames since the last one, in both
  directions, over 16 ids.

## Numbers

Paired = within-run alternation, game-thread CPU, on minus off, ± SE. All at 5K.

| what | run | updates/frame off → on | game thread (paired) | by phase means | process CPU | speed effect |
|---|---|---|---|---|---|---|
| A/A placebo `bakePrepParallel` | gtw-ladder-off5k g2 | 892 → 870 | +0.17 ± 0.42 | +0.11 | -0.05 | none |
| stock tiers (`zombieTiers`) | gtw-ladder-walk g1 | 2,429 → 980 | **-1.04 ± 0.56** | -1.18 | -8.8 | 1/16 classes -46..-60 % |
| stock tiers (`zombieTiers`) | gtw-ladder-quarter g2 | 2,490 → 1,060 | **-1.11 ± 0.46** | -1.04 | -7.6 | -28..-44 % |
| `zombieOffscreenMin` at 1/16 | gtw-ladder-off5k g1 | 1,465 → 399 | -0.77 ± 0.44 | -1.07 | -6.8 | |
| `zombieOffscreenMin` at 1/16 | gtw-ladder-offspeed g1 | 1,454 → 404 | -0.69 ± 0.52 | -0.88 | -6.3 | off-screen -11 % |
| `zombieOffscreenMin` at 1/16, exact latch | gtw-ladder-exact | 1,328 → 414 | -0.53 ± 0.55 | -0.82 | -5.4 | off-screen -45 % |
| `zombieOffscreenMin` at 1/4 (default tier) | gtw-ladder-quarter, tiers-on quarters | 1,558 → 678 | n/a | **-0.89** (quarter means) | | **none** (0.388 vs 0.383) |
| `zombieLadder` tier drops, cap 144 | gtw-ladder-cap144 | 1,297 → 563 | -0.43 ± 0.33 | -0.47 | -4.1 | none at 1/4 |
| `zombieLadder` tier drops, cap 240 | gtw-ladder-cap240 | 1,115 → 397 | **-0.44 ± 0.28** (wall -0.38 ± 0.29) | -0.48 | -3.1 | sprites 0.227 → 0.408 |
| `zombieRateFloor` 60 Hz | gtw-ladder-floor5k g1 | 803 → 739 | +0.10 ± 0.54 | -0.08 | -0.95 | none (1/2) |
| `zombieSimLodTiles=10` `Steps=4` (existing) | gtw-ladder-floor5k g2 | 1,458 → 233 | **-1.20 ± 0.55** | -1.04 | -8.0 | on-screen 3D: 27 % of updates > 33 ms apart |
| `zombieTierLatch` (stock's switches) | gtw-ladder-offspeed g2 | 894 → 897 | +0.03 ± 0.54 | +0.08 | +0.4 | credit exact |

The "speed effect" column comes from 230 / 370 ms alternations and is inflated for 1/16 by the transition lag described
above; the steady-window table above replaces it. The game-thread numbers are unaffected.

Whole runs, Louisville 5K, frames from `pzopt-overlay.out`:

| run | config | fps | p99 ms | p99.9 ms | utilization |
|---|---|---|---|---|---|
| gtw-ladder-baseU-20261204-090921 | uncapped, keys off | 159.2 | 15.88 | 26.52 | game thread 97 %, CPU 32 %, GPU 38 % |
| gtw-ladder-lodU-20261204-091836 | `zombieLodDynamic`, `zombieLodUncappedFps=240`, `zombieLodMin3d=32` | **197.5** | 12.13 | 21.32 | game thread 97 %, CPU 31 %, GPU 45 % |
| gtw-ladder-base240-20261204-084422 | cap 240, keys off | 193.2 | 11.79 | 21.15 | game thread 94 %, CPU 30 %, GPU 42 % |
| gtw-ladder-lod240-20261204-090054 | cap 240, `zombieLodDynamic` (defaults) | 182.9 | 12.98 | 22.91 | game thread 95 %, CPU 32 %, GPU 43 % |
| gtw-ladder-cap240-20261204-083452 | cap 240, `zombieLadder` + latch (tier drops half the time) | 198.1 | 10.95 | 20.58 | |
| gtw-ladder-cap144-20261204-081148 | cap 144, `zombieLadder` + latch (tier drops half the time) | 137.0 (median frame 6.95 ms) | 13.89 | 22.87 | |

Whole-run spread: Louisville runs with no active key in common ranged 159-193 fps, mostly from capped against uncapped. A
whole-run difference under ~5 % is not a result.

## Task 2: the existing keys at 42.23

- `zombieLodDynamic`, uncapped with a 240 target and min3d 32: +24 % fps (159 → 198), p99 15.9 → 12.1 ms.
  - 3D on screen 178 → 39, sprites 127 → 322.
  - The sprites run at 1/16 by stock's rule and so cover less ground (they stand idle longer; `zombieGroupTick` removes that).
  - It is the biggest lever measured here.
- `zombieLodDynamic` at cap 240: no gain (182.9 against 193.2 fps).
  - Capped, `zombieModelAddBudgetUs` already keeps ~96 zombies in 3D.
  - The LOD sat at its floor of 128 3D and made 416 model/sprite switches.
- `zombieLodDynamic` at cap 144: not run as a whole run. The ladder run at 144 shows the same controller at that cap: it
  reaches model level 0 within seconds whenever the frame misses 6.94 ms.
- `zombieSimLodTiles=10 / Steps=4`: -1.20 ± 0.55 ms (updates 1,458 → 233).
  - It also coarsens the on-screen 3D zombies: 27 % of their updates are more than 33 ms apart.
  - It puts zombies at 1/16 and 1/8.

## Task 3: the budget controller (`zombieLadder`)

- At cap 240, the 240 target is never met in Louisville 5K, so the level sits at 0. The tier drops alone, paired, give
  **-0.44 ± 0.28 ms** of game thread and -0.38 ± 0.29 ms of wall time, updates 1,115 → 397.
  The whole run (drops half the time, model cap all the time) reached 198.1 fps against the keys-off 193.2, with p99 10.95
  against 11.79. That is within the whole-run spread.
- At cap 144 the drops alone gave -0.43 ± 0.33 ms. The controller moves fast: the level fell to 0 within ~1 s of a slow
  stretch and climbed back to 0.87-1.0 on easier stretches (console `zombie ladder: level` lines).
- Speed: with `zombieOffscreenTier=2` the off-screen and sprite zombies run at 1/4.
  - Sprites read 0.408 under the ladder against 0.227 at stock's 1/16.
  - Off-screen zombies read 0.394 against 0.378, and on-screen 3D zombies 0.592 against 0.583.
- "Rung changes happen out of sight where possible": the first segment is off-screen zombies only, and on screen the
  occluded zombies (alpha < 0.25) go first. Hysteresis comes from the controller (no climb for 2 s after a cut, the 97 % /
  85 % band) and ZombieLod's model hysteresis and fades.

## Task 4: the rate floor (`zombieRateFloor`, 60 Hz)

- Saving: none above the bar: +0.10 ± 0.54 ms paired, -0.08 ms by means, -88 updates a frame (`gtw-ladder-floor5k`).
  - At ~190 fps the floor can only halve the rate of the on-screen 3D zombies beyond the radius (~118 of 186).
  - That is ~90 updates, ~0.09 ms at 1 µs each.
- Stepping: the in-game capture was not done, because with no saving the key is a dead end, so no clip.
  - On-screen 3D update intervals: ≤ 16.7 ms for 92.9 % of updates with the floor against 98.7 % without; > 20 ms for
    3.4 % against 0.9 %.
  - At 0.45 tiles/s, the motion per update at the floor's 1/2 tier is ~0.005 tiles, below a pixel at zoom 1.
- Dead end: drop it.

## Task 5: behaviour

- Time credit: `zombieTierLatch` makes every switch exact. Full-tier ratio 1.0000 and 1/16 0.998-0.999 in
  `gtw-ladder-exact` and `-walk`, against 0.92-0.98 for the full tier without the latch in the alternation runs (frames lost when a zombie goes finer).
- Speed over ground per tier: see the finding above. At stock's 1/16 tier zombies walk at full speed but stand idle about
  twice as long (`ZombieGroupManager`'s gate), ~20-35 % less ground. The 1/4 and 1/2 tiers are neutral for chasers and
  wanderers as measured, which is why the default `zombieOffscreenTier` is 2.
- Brawl rig (`--flag brawl=60`, 4-30 tiles, keys on = `zombieLadder` with a 1000 fps target, so level 0 and model level 0,
  plus `zombieOffscreenMin` and `zombieTierLatch`; 31 of ~50 on-screen 3D zombies at 1/4):
  `harness/brawl.py` over three off and three on runs (`gtw-ladder-brawl-off1/2/3`, `-on1/2/3`, 2026-12-04 09:29-10:18;
  the on runs ran ~720 fps):

  | metric | off runs | on runs |
  |---|---|---|
  | hits / s | 2.35 / 3.03 / 2.66 | 2.83 / 2.80 / 2.54 |
  | damage / s | 7.0 / 9.5 / 6.0 | 8.2 / 7.5 / 8.0 |
  | mean distance at 20 s | 14.5 / 12.9 / 13.1 | 11.8 / 13.6 / 11.8 |
  | mean distance at the end | 12.5 / 11.0 / 10.7 | 8.5 / 11.3 / 8.8 |
  | idle share | 0.166 / 0.150 / 0.120 | 0.107 / 0.140 / 0.071 |
  | lunge share | 0.151 / 0.192 / 0.170 | 0.203 / 0.203 / 0.203 |
  | within 12 tiles | 22.8 / 24.7 / 26.1 | 27.4 / 26.7 / 27.7 |

  - Hits and damage are inside the spread. The approach was not: the on runs idled less, lunged more and ended ~2 tiles
    closer. **The follow-up (section B) did not reproduce this within a run, and a keys-off control on the later build read
    like the on runs; the gap is left open.**
  - Jev: `same` yes 0.11, `kind` more_aggressive (0.66).
  - A control, keys off capped at 180 fps so every zombie updates ~174 times a second as the dropped ones do in the on runs
    (`gtw-ladder-brawl-cap180-1/2`): idle 0.138 / 0.217, distance at the end 12.9 / 12.6, within 12 tiles 22.4 / 24.5, like
    the uncapped off runs.
  - The first report concluded that the 1/4 tier itself makes chasers more aggressive. The follow-up withdraws that
    conclusion: per zombie, 1/4 is neutral (brawl diagnostic), and the whole-run gap is not explained.
  - The off-screen rung was tested in a chase in the follow-up (section A): no delay.
- Horde-shoot bench with ragdoll parity:
  `gtw-ladder-horde-off-20261204-100733` against `gtw-ladder-horde-on-20261204-101229`: the bench args without `--record`,
  plus the standard config, with Jev directing (`showcase-director.py --runs 2`). The on run had the same keys as the brawl,
  with the ladder at level 0 and the model level at 0.

  | | off | on |
  |---|---|---|
  | crash / route | none, complete | none, complete |
  | exceptions | 1 IllegalStateException in `IsoGameCharacter.setForwardDirection` | 0 |
  | fps | 266 | 313 |
  | ragdoll episodes (deaths) | 97 (95) | 126 (122) |
  | abnormal | 0 % | 0 % |
  | pelvis speed p50 / p95 | 1.71 / 2.97 | 1.70 / 3.08 |
  | late travel p50 / p95 | 0.22 / 0.78 | 0.18 / 0.83 |
  | late yaw p50 / p95 | 8 / 98 | 7 / 85 |

  Jev (`ragdoll-judge.py`): ragdolls `same_as_stock` (0.69); crash / new exception / off-thread ragdoll p = 0.05. Ragdolls
  and dying zombies have `getMinimumSimulationLevel` = full, so no key touches them.

## Follow-up A: chase test of the off-screen rung (`zombieOffscreenMin`, tier 1/4)

Scene: the brawl rig with its 60 zombies spawned **off screen**, 30-42 tiles from the player at zoom 0.5 (the screen edge is
~12-17 tiles away there), called every 4 s by a noise of radius 70 (`--flag zoom=0.5 --flag brawl=60 --flag brawl_min=30
--flag brawl_max=42 --flag brawl_noise_radius=70 --flag route=S:1 --flag speed=0.011`, a 91 s route; spawn squares are
the same every run, seed 42). Keys off against `zombieOffscreenMin=true` (default tier 1/4, near radius 8), standard config
otherwise, wrapped 5K. Arrival from the rig's per-second line: the mean of the times at which the count within 12 tiles
first reached 1..15 (≈ arriving on screen), the same for within 4 tiles and 1..10, the mean distance from 20 to 90 s, and the
hits the player took.

| run (wrapped 5K) | keys | fps | outside load | first 15 within 12 tiles (mean s) | first 10 within 4 tiles (mean s) | mean distance 20-90 s | hits | off-screen class tiles/s |
|---|---|---|---|---|---|---|---|---|
| `gtw-ladder-chase-off-a-20261204-114040` | off | 874 | 0.64 | 32.6 | 35.0 | 22.65 | 254 | 0.175 (full) |
| `gtw-ladder-chase-off-b-20261204-115046` | off | 832 | 0.76 | 38.0 | 40.4 | 24.84 | 224 | 0.204 (full) |
| `gtw-ladder-chase-off-c-20261204-122154` | off | 838 | 0.73 | 39.4 | 42.0 | 26.01 | 223 | 0.197 (full) |
| `gtw-ladder-chase-on-a-20261204-114353` | `zombieOffscreenMin` | 835 | 1.35 | 34.5 | 36.8 | 22.87 | 244 | 0.210 (1/4) |
| `gtw-ladder-chase-on-b-20261204-115810` | `zombieOffscreenMin` | 828 | 0.71 | 29.6 | 33.6 | 22.90 | 263 | 0.215 (1/4) |
| `gtw-ladder-chase-on-c-20261204-121130` | `zombieOffscreenMin` | 852 | 2.08 | 31.5 | 35.0 | 20.53 | 207 | 0.206 (1/4) |
| **mean off / on** | | | | **36.7 / 31.9** (-13 %) | **39.1 / 35.1** (-10 %) | **24.5 / 22.1** | **234 / 238** | **0.192 / 0.210** |

- Outside load (other cores, clean 0.6-1.8): on-c was loaded (2.08) and kept: the metrics are behaviour, and its fps was
  in line. A pilot (`gtw-ladder-chase-off1-20261204-113514`) ended at 33 s because the route length is distance / speed;
  discarded.
- The census confirms the scene: in the on runs ~74 zombies a frame were off screen at 1/4 (18.6 updates a frame against
  ~87 at full in the off runs), ~16-19 on screen at full. Steady windows: walk-state speed 0.67-0.77 at 1/4 (off-screen zombies
  of the on runs) against 0.64-0.73 at full (every zombie of the off runs); idle 48-50 % against 43-44 %.
- **Arrival is not later with the rung.** The 1/4 runs reached 15 zombies on screen (within 12 tiles) 4.8 s *earlier* on
  average (31.9 against 36.7 s, -13 %, 1.9 standard errors), 10 zombies within 4 tiles 4.0 s earlier, and the mean distance
  was 2.4 tiles smaller. Hits are the same (238 against 234).
- Resolution: the spread is ~3 s a side (8-10 %), so the difference has an SE of ~2.5 s (7 %). A rung that made arrival 10 %
  later would have shown +3.7 s; the measured -4.8 s is 3.4 SE away from that, so **a 10 % slowdown is excluded**. A
  10 % speed-up is not excluded; with three runs a side it is within ~2 SE of chance (the off runs also drifted 32.6 →
  39.4 s over the hour).
- What a player would notice: nothing that marks the rung. Zombies called from off screen come into view within a few
  seconds of when they would anyway, in the same numbers, and hit as often. The one thing to watch is the brawl's open
  question below: if anything, the 1/4 runs are a little quicker, not slower.

## Follow-up B: the 1/4 "aggression" of the brawl

- **Not reproduced within a run.** `gtw-ladder-brawl-diag` forces every zombie to 1/4 in alternating 3 s phases (fighters
  are held at 1/2 by their minimum tier). Steady windows: full idle 36 %, walk 0.798, path 0.804 tiles/s; 1/4 idle 45 %,
  walk 0.799, path 0.843; overall 0.386 against 0.385. A 1/4 chaser walks as fast as a full one and idles a little more,
  not less.
- **The whole-run gap is smaller than the first report said.** A keys-off control on today's build
  (`gtw-ladder-brawl-off4`, census and trace on) read idle 0.110, distance at the end 9.98, within 4 tiles 16.2, inside or
  next to the on runs. Over all keys-off brawls (off1-3, cap180-1/2, off4) against the 1/4 ones (on1-3, fix1):

  | metric | keys off (6 runs) | 1/4 on screen (4 runs) |
  |---|---|---|
  | idle share | 0.166 / 0.150 / 0.120 / 0.138 / 0.217 / 0.110 | 0.107 / 0.140 / 0.071 / 0.075 |
  | distance at the end | 12.5 / 11.0 / 10.7 / 12.9 / 12.6 / 10.0 | 8.5 / 11.3 / 8.8 / 8.8 |
  | within 12 tiles | 22.8 / 24.7 / 26.1 / 22.4 / 24.5 / 26.7 | 27.4 / 26.7 / 27.7 / 28.8 |

  The on runs still end ~2 tiles closer on average (11.6 against 9.3, about three standard errors). The diagnostic run (half
  its time at 1/4) also read aggressive, **and its full-tier phases were as fast as its 1/4 phases** (on-screen 3D 0.627
  against 0.551 tiles/s; the keys-off runs read 0.425-0.530). So what differs is run-wide, not per zombie and tier.
- Per-update decisions that do not scale, checked for (b):
  - `ZombieGroupManager`'s gate (above): it only acts on zombies without a target, and at 1/4 it would make them idle
    more, not less.
  - Separation (`IsoMovingObject.separate`, pzopt's `IsoZombie.pzoptSeparateCompute`): a character steps out of an
    overlap by 1/8 of it **per update**, so a 1/4 zombie yields 4x more slowly in a crowd. Pushes per tier are in the
    census (full 0.0019-0.0061 tiles a push, 1/16 0.019).
  - `targetSeenTime += getRealworldSecondsSinceLastUpdate()` (`IsoZombie.spotted`): frame time, not the multiplier. It
    gates the attack's start (`AnimSets/zombie/attack/start.xml` `targetSeenTime > 0.5`, `gracePeriod.xml` `< 0.5`), so at 1/m
    the bite's grace period lasts m x 0.5 s. That makes a coarse zombie slower to bite, not more aggressive.
  - `updateZombieTripping` (sprinters only) rolls `Rand.AdjustForFramerate(750)` per update, scaled by the lock fps, not
    the multiplier; the sheet-rope damage roll (`Rand.Next(30)`) and the alarmed-car roll (`Rand.Next(10000) < 1`) are per
    update too. None of them applies to the brawl's shamblers.
- `gtw-ladder-brawl-fix1` (the on keys plus `zombieSeparateScale` and `zombieGroupTick`): idle 0.075, distance at the end
  8.75, within 12 tiles 28.8, like the on runs. Neither fix moves the brawl.
- **Verdict on (b): no per-zombie mechanism at 1/4 was found, and the in-run measurement says 1/4 is neutral.** The whole-run
  gap is either chance over few runs or something run-wide in the keys-on runs (every on run had `zombieTierLatch` and an
  active `ZombieLadder.adjust`; the keys-off runs had neither). It is left open. No large rewrite was attempted.

## Follow-up C: fixes (both off by default, single player only)

- **`zombieGroupTick`** (`ZombieGroupManager` override + `ZombieLadder.groupTick / groupCatchUp / groupPassed`, field
  `IsoZombie.pzoptGroupTick`): a zombie at a coarser tier also passes the gate when the latest tick fell in the m frames
  its update covers and it has not had that tick. A full-rate zombie takes the stock path unchanged.
  - Louisville, forced 1/16, steady (`gtw-ladder-m3-group`): 0.353 → **0.425 tiles/s** (full 0.435 in
    `gtw-ladder-m2-steady`), idle 47 → 32 % (full 28-33 %), walk 0.782 (full 0.770). Idle exits 0.056 → 0.450 a second
    (full 0.14-0.43). **The 1/16 tier becomes neutral within the noise.**
  - Brawl: one run with it (and `zombieSeparateScale`, `gtw-ladder-brawl-fix1`) read like the on runs. The brawl's
    zombies have a target, which the gate excludes, so the brawl cannot show its effect; the planned three brawl runs
    for it were not spent.
  - Cost: one field write per gate pass; game thread not measured separately (inside the noise of a per-zombie call).
- **`zombieSeparateScale`** (`ZombieLadder.separatePush`, both separation paths): a zombie at 1/m steps out of an overlap by
  1 - (7/8)^m instead of 1/8, what m full-rate steps take against a character that holds still. With the key off the push is
  `overlap * 0.125F`, bit-identical to stock's `/ 8.0F`. Unit test: m = 1 gives 0.125 exactly, m = 2..16 equals m
  sequential 1/8 steps. No measurable effect on the brawl (one run); keep it off, or drop it.
- No fix for the transition lag (the update after a tier change moves the previous tier's animation step): it is a
  one-update phase shift that cancels over a drop and a rise.
- No fix for the path-node cut: ~2 % of a 1/16 zombie's path distance.

## Task 6: Lua mods and multiplayer

- Lua:
  - `OnZombieUpdate` fires in `IsoZombie.updateInternal`, once per update. A zombie on a coarser tier raises it
    proportionally less often: an off-screen zombie at 1/4 raises a quarter as many events. Stock's own tiers do the same
    for its culled zombies and sprites.
  - A mod that counts calls rather than time (`getMultiplier`) sees those zombies age more slowly, as with stock's
    `tieredZombieUpdates`.
  - No Lua is called from a worker. `adjust` runs on the classifier workers but reads only fields and flags. Everything
    with Lua stays on the game thread.
  - `zombieGroupTick` calls no Lua; `ZombieGroupManager.update` stays where stock calls it.
- Multiplayer: `ZombieLadder.active()` is false on a server and on a client (`GameServer.server` / `GameClient.client`), so
  stock's rule applies there. A client that throttled the zombies it owns would change what the other clients see.

## Dead ends and open items

- Dead end: `zombieRateFloor` saves nothing worth having at these frame rates.
- `zombieOffscreenMin` at 1/16 (tier 0) is a dead end as a default: it saves about what 1/4 saves (-0.8..-1.07 ms against -0.89 ms) and slows off-screen zombies (11-45 % in the alternation runs; steady, 1/16 covers ~20-35 % less ground without `zombieGroupTick`).
- Closed: the cause of stock's 1/16 slowdown is `ZombieGroupManager`'s once-a-second gate (fix `zombieGroupTick`). Path-node
  truncation is ~2 % (not fixed). The first report's per-tier magnitudes were inflated by the alternation's transition lag.
- Open: the whole-run brawl gap (keys-on runs end ~2 tiles closer, 4 against 6 runs) with no per-zombie cause at 1/4. A next
  step, if wanted: three keys-off brawls with `zombieTierLatch=true` alone, to test the run-wide candidate.
- Dead end: `zombieSeparateScale` (no measured effect).
- Not measured: `zombieGroupTick` on chasing 1/16 zombies (no key puts a visible chaser at 1/16), and its game-thread cost
  as a paired number.
- Open: optionally give stock's own sprites and culled zombies 1/4 instead of 1/16 even without the ladder. That trades
  ~100-150 updates a frame (~0.1-0.15 ms) for vanilla-speed zombies. `zombieGroupTick` gets the same speed back at no
  update cost.
- Open: capped runs have ~half the 3D zombies of uncapped ones (`zombieModelAddBudgetUs` under pacing), and capped 240 ran
  faster than uncapped (193 against 159 fps). This is another package's area.
- Not done: the stepping clip (rate floor dropped); a whole-run `zombieLodDynamic` at cap 144; the settle-frame check.

## Recommendation per key (the maintainer's decision)

| key | recommendation |
|---|---|
| `zombieOffscreenMin` + `zombieOffscreenTier=2` | The best candidate: ~-0.9 ms of game thread and ~-5 ms of process CPU in Louisville, time-exact. The chase test passed: off-screen chasers arrive no later (a 10 % delay is excluded; the 1/4 runs were 13 % earlier, 1.9 SE). Idle off-screen zombies get their group step every 4 s instead of every second; pair it with `zombieGroupTick` if it goes on by default. |
| `zombieGroupTick` | Recommended with any key that coarsens zombies, and worth considering on its own: it makes stock's 1/16 tier neutral (0.353 → 0.425 tiles/s against 0.435 at full, idle 47 → 32 %). Full-rate zombies are untouched. Needs a paired cost run before a default change. |
| `zombieSeparateScale` | Drop (no measured effect). |
| `zombieLadder` | Keep off. Its on-screen tier drops save -0.44 ms when the budget is missed; the brawl's whole-run gap with them on is unexplained (not reproduced per zombie). If it is wanted, use `zombieLadderMaxDrop=0`: the off-screen segment and the model cap only. The model cap is the big frame lever, and it is visible as flat sprites. |
| `zombieTierLatch` | Free (+0.03 ± 0.54 ms). It fixes only a sub-percent credit error in a natural stream; optional. |
| `zombieRateFloor` | Drop. |
| `zombieLodDynamic` | Off by default as now. Uncapped with a target it is +24 % fps, but its sprites get stock's 1/16 tier and stand idle longer. If it is ever turned on, pair it with the ladder's sprite rule or `zombieGroupTick`. |
| `zombieSimLodTiles` | Off as now. Same saving as the rung, but it coarsens on-screen 3D zombies and uses 1/16. |
| stock `tieredZombieUpdates` | The 1/16 slowdown is a stock 42.23 behaviour (`ZombieGroupManager.update` gated on a global one-frame tick) worth reporting upstream; `zombieGroupTick` is the override fix. |

## Files

Worktree `~/pzopt-wt/gtw-ladder`, uncommitted (`git status --short`):

```
 M docs/override-edits.md                              (section "Zombie fidelity under a time budget", follow-up keys)
 M src/lua/client/pzopt/pzopt_optimizations_classes.lua (generated by build.sh: key -> class map)
 M src/overrides/zombie/MovingObjectUpdateScheduler.java
 M src/overrides/zombie/ai/ZombieGroupManager.java      (zombieGroupTick gate, groupTick)
 M src/overrides/zombie/characters/IsoZombie.java       (pzoptLadder* / pzoptGroupTick fields, separatePush in pzoptSeparateCompute)
 M src/overrides/zombie/iso/IsoMovingObject.java        (separatePush in separate)
 M src/overrides/zombie/iso/IsoWorld.java               (ZombieLadder.cull hook)
 M src/overrides/zombie/pathfind/PathFindBehavior2.java (census: path step and node cut)
 M src/pzopt/pzopt/Config.java                          (14 keys)
 M src/pzopt/pzopt/GtAb.java                            (LadderAb names on bit 40)
 M src/pzopt/pzopt/ZombieLod.java                       (active with zombieLadder; model level from the ladder)
?? docs/findings-gtw-ladder-2026-12-04.md             (this document, filed by the coordinator)
?? harness/ladder.py                                   (per-state and path-cut tables since b11)
?? src/pzopt/pzopt/LadderAb.java
?? src/pzopt/pzopt/ZombieLadder.java
?? tests/pzopt/ZombieLadderTest.java                   (+ separation share test)
```

Last build: `gtw-ladder-b13` (bytecode audit 9,628 methods, 0 mismatches; `scripts/test.sh` green incl. `ZombieLadderTest`). The
follow-up runs used b11 (M1) to b13. Analysis scripts of the follow-up (scratchpad, not in the worktree): `qstate2.py`
(per-state steady table from `pzopt-ladder.out`), `trace.py` / `trans.py` / `transq.py` (per-update trace: lag, idle exits,
split by alternation quarter), `chase.py` (arrival from the brawl lines), `load.py` (outside load). Runs are in
`~/pzopt-wt/gtw-ladder/harness/runs/gtw-ladder-*`, and the log is in `~/pzopt-wt/gtw-shared/notes/ladder.md`.

Follow-up runs (all wrapped 5K, `resolution=5120x2160` checked; Louisville ones bake-verified, strongMarks 5.8k-6.1k,
strongPastBudget 0, `see_all=false`; outside load = other cores busy, clean 0.6-1.8):

| run | what | fps | outside load |
|---|---|---|---|
| `gtw-ladder-m1-pipeoff-20261204-104905` | Louisville, entity pipeline off, `zombieTiers` 230 ms × forced 1/4 370 ms | 89.5 | 1.37 |
| `gtw-ladder-m2-steady-20261204-110319` | Louisville, pipeline off, forced 1/16 3 s × `zombieTiers` 4.7 s, trace | 121.7 | 2.04 (paired, kept) |
| `gtw-ladder-m3-group-20261204-111508` | Louisville, pipeline off, forced 1/16 3 s × `zombieGroupTick` 4.7 s, trace | 131.6 | 1.29 |
| `gtw-ladder-brawl-fix1-20261204-111818` | brawl, on keys + both fixes | 681 | 0.67 |
| `gtw-ladder-brawl-diag-20261204-112525` | brawl, forced 1/4 3 s alternation | 676 | 1.27 |
| `gtw-ladder-brawl-off4-20261204-113019` | brawl, keys off, b13 | 668 | 3.26 (behaviour only) |
| `gtw-ladder-chase-off1-20261204-113514` | chase pilot, 33 s, discarded | 858 | 1.44 |
| `gtw-ladder-chase-{off,on}-{a,b,c}-*` | chase test, table in section A | 828-874 | 0.64-2.08 |
