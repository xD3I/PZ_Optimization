# Game-thread baseline on 42.23 in the player configuration (gtw-base, 2026-12-04)

The unchanged port build (port-42.23 babd8c6f, game 42.23.0-RC1) was measured on the desktop in the configuration
players run: zombie update tiers on, G1, visual enhancements off, uncapped. The research report's numbers were taken
with the tiers off and ZGC on 42.22. All figures below were taken inside a headless gamescope at 5120x2160 ("wrapped"):
the desktop monitor was disconnected, and without it the game opens a 2400x1350 window. Wrapped runs compare only
with wrapped runs. The full tables, exact arguments and run labels are in `~/pzopt-wt/gtw-shared/baseline.md`.

## Result

- **Louisville horde, player configuration: 165.9 fps (6.03 ms)**, three clean runs, stdev 2.1 %. The game thread is
  96-97 % busy and the GPU 41-44 %. The game thread is the limit, as in December.
- **The December profile reproduces on 42.23.** With the tiers off and ZGC, Louisville runs at 130.8 fps over four
  runs: an 8.49 ms frame, a 4.98 ms update, 7.32 ms strictly serial, a ceiling of 137 fps. The report had 8.78 ms,
  4.77 ms, 7.42 ms and 135 fps.
- **The player configuration is 27 % faster than the December one in the horde.** One update step costs 3.10 ms
  instead of 4.98 ms, and the zombie simulation costs 1.52 ms instead of 2.72 ms. Draw-list building is now the largest
  block in every scene: 42.5 % of the Louisville game thread, 58.6 % on the spin, 49.0 % on the town drive.
- **Spin, town drive and drive 120 are limited by the GPU first** (88-98 % busy):
  - spin 416.8 fps;
  - town drive 590.4 fps;
  - drive 120 665.1 fps.
  Removing game-thread work there runs into the GPU at about 460, 650 and 665 fps.
- **Stock on the same install:** Louisville 42.0 fps, spin 138.5, town drive 150.4, drive 120 227.0. Optimized over
  stock is 3.95x, 3.01x, 3.93x and 2.93x.
- **Noise floor of the paired method** (one A/A placebo run per scene, 230 ms, `harness/gtabsec.py`): ±0.53 ms in
  Louisville (±8 % of the frame), ±0.11 ms on the spin, ±0.10 ms on the town drive, ±0.02 ms on the drive 120 (95 % CI).
  - Pooled on/off differences of 1-2.5 % appeared with a placebo.
  - One of four placebo readings was "significant": treat a single run's CI as optimistic.
- **The players' tuned G1 flags were 7.5 % slower than plain G1 in the horde** (153.5 against 165.9 fps, two runs
  against three, ranges do not overlap), with a shorter worst frame (32-33 against 45-52 ms). This is suggestive, not
  settled.

## Configurations and collectors

- Player configuration (the pass's standard): `--option tieredZombieUpdates=true --gc g1`. The JVM ran
  `-Xmx3072m -XX:+UseG1GC -XX:-OmitStackTraceInFastThrow -XX:-UseTypeSpeculation -XX:PerMethodTrapLimit=0
  -XX:PerBytecodeTrapLimit=0 -Xmx4096m`. That is plain G1: the harness's `--gc g1` only swaps the collector.
- December configuration (both options left out): the same flags with `-XX:+UseZGC` instead of G1, and the tiers off
  (the desktop's options.ini).
- A player's launcher (`pzopt.GcChoice`, `gcG1Tuned=true` by default) adds 13 flags to G1:
  - `-XX:MaxGCPauseMillis=5 -XX:+UnlockExperimentalVMOptions -XX:+IgnoreUnrecognizedVMOptions`;
  - `-XX:G1NewSizePercent=2 -XX:G1MaxNewSizePercent=4 -XX:MaxTenuringThreshold=0 -XX:ReservedCodeCacheSize=512m`;
  - `-XX:SweeperThreshold=50 -XX:-G1UseAdaptiveIHOP -XX:InitiatingHeapOccupancyPercent=70`;
  - `-XX:G1MixedGCCountTarget=24 -XX:G1MixedGCLiveThresholdPercent=50 -XX:G1HeapWastePercent=10`.

  The harness can pass them with one `--vmarg` each. The two `g1t` runs did, and the console line lists them.

## Numbers (wrapped 5120x2160, means)

| Scene | Optimized fps | p99 ms | game thread % / GPU % | update / draw-list ms | strictly serial ms, ceiling | Stock fps | Opt / stock |
|---|---|---|---|---|---|---|---|
| Louisville (3 clean runs) | 165.9 | 14.4-15.8 | 96-97 / 41-44 | 3.10 / 2.56 | 5.14, 194 fps | 42.0 | 3.95x |
| Rosewood spin (3) | 416.8 | 6.5-7.1 | 94-95 / 88-91 | 0.78 / 1.41 | 2.22, 451 (GPU ~460) | 138.5 | 3.01x |
| Town drive (3) | 590.4 | 8.1-8.4 | 88-90 / 91 | 0.60 / 0.83 | 1.51, 663 (GPU ~650) | 150.4 | 3.93x |
| Drive 120 (1) | 665.1 | 3.4 | 68 / 96 | 0.45 / 0.50 | 1.02, GPU-bound | 227.0 (at its limiter) | 2.93x |
| Louisville, December config (4) | 130.8 (bimodal 116-146) | 17.8-19.0 | 98-99 / 34-36 | 4.98 / 3.06 | 7.32, 137 | | |
| Louisville, player + tuned G1 (2) | 153.5 | 16.8-17.1 | 97 / 39-40 | | | | |

Wrapped against real desktop: the only same-configuration pair is December Louisville, at 1.04x (four wrapped runs
against one real one). The optimized spin, town drive and drive 120 compare at 1.14x, 1.22x and 1.24x against the
December suite, but the collector differs there. Use no single conversion factor.

## Louisville game thread, player configuration (runs w-lou-2/3/4 merged, 1,921 samples, 6.03 ms)

| Group | % | ms |
|---|---|---|
| Draw-list building | 42.5 | 2.56 |
| - per-frame tile walk | 17.5 | 1.06 |
| - characters | 11.8 | 0.71 |
| - chunk-texture bakes | 4.4 | 0.27 |
| - chunk checks, cutaways, occlusion | 3.1 | 0.19 |
| - weather, fog, water | 2.8 | 0.17 |
| - frame start / end, composite, other | 2.8 | 0.17 |
| Zombie simulation | 25.1 | 1.52 |
| World and object updates (animals 6.8 %) | 11.6 | 0.70 |
| Player | 6.0 | 0.36 |
| Lua events + Lua-drawn UI | 3.8 | 0.23 |
| Chunk streaming and hand-off | 3.5 | 0.21 |
| Vehicles, physics, pathfinding | 2.1 | 0.13 |
| Lighting and visibility | 2.0 | 0.12 |
| Waiting for worker batches | 2.9 | 0.17 |

- Amdahl split:
  - work 5.84 ms;
  - the game thread's own share of worker batches 0.70 ms (11.9 %);
  - strictly serial 5.14 ms (88.1 %);
  - serial residue around the fan-outs 0.73 ms;
  - join waits 0.17 ms.
- Workers: 9.1 ms of frame-worker CPU a frame (1.5 cores), and 1.0 ms on the character-draw pool.
- The largest indivisible piece is `IsoAnimal.updateLOS`, 5.7 % (0.35 ms). Next come on-screen character draw 3.5 %,
  player sight 2.4 %, post-update compute 2.3 % and separation compute 2.1 %. Nothing else is above 2 %.
- Zombies per update tier, per frame:

  | Part of the route | FULL | SIXTEENTH |
  |---|---|---|
  | First ~10 s | 1,800-2,140 | 40-800 |
  | Last ~10 s | 700-1,100 | 1,560-2,270 |

  - 0-20 zombies sit on 1/2 and none on 1/4 or 1/8.
  - The stock rule reads the rendered rate (`GameWindow.averageFPS`). Above 55 fps every on-screen zombie is FULL, and
    the tiers only thin out the off-screen ones.
  - The other scenes have 1-80 zombies.

## The report's arithmetic for the player configuration (Louisville, wrapped)

| Class | Time addressed | Frame if it vanished | Report |
|---|---|---|---|
| More or faster workers | 0.70 + 0.17 ms | 5.14 ms, 194 fps (+17 %) | 135 fps (+18 %) |
| Free dispatch / apply / replay | 0.73 ms | 189 fps | 133 fps |
| All draw-list building off the game thread | 2.56 ms | 3.47 ms, **288 fps** | 189 fps |
| 60 Hz simulation cap | update 3.10 ms paid 60 times a second | fixed point (1000 − 186) / 2.93 = **278 fps** | 178 fps |
| Cap plus draw-list off | both | GPU-bound (~395 fps at 42 % GPU) | GPU-bound near 360 |
| Zombie fidelity ladder | 1.52 + 0.71 ms | 263 fps if all of it went | |
| Lua + UI, no mods | 0.23 ms | 172 fps (+4 %) | +4 % |
| Animals | 0.41 ms | 178 fps (+7 %) | 0.30 ms |
| Chunk hand-off; lighting | 0.21; 0.12 ms | 172; 169 fps | |

**A locked 240 fps (4.17 ms):**
- With a 60 Hz cap, the per-frame part must be ≤ (1000 − 60 × 3.10) / 240 = 3.39 ms. It is 2.93 ms today, so the cap
  alone clears 240 as a bound, with 0.46 ms left for interpolation.
- Draw-list building alone also clears it: 3.47 ms, 0.70 ms to spare.
- In the report (tiers off) neither did, and both were needed.
- On the spin, the town drive and the drive 120, every class runs into the GPU first.

**Where the ranking changes:**
1. Draw-list building stays first and its lead grows: 42.5 % against 25.1 % for the zombies, where December had
   39.6 against 31.5.
2. The 60 Hz cap is no longer a required companion of candidate 1 in the player configuration. Either one alone is
   enough for 240 as a bound in the horde.
3. Animal sight moved up. `IsoAnimal.updateLOS` is now the largest indivisible piece (report: no piece above 3.4 %),
   which favours the animal-sight part of candidate 6 over the hand-off and the lighting pull.
4. Under a 60 Hz cap a SIXTEENTH zombie would be stepped 3.75 times a second instead of 10. This is a behaviour
   question for the simulation-cap package, not a cost question.

## Things found on the way (in pitfalls.md)

- **Without a monitor the game renders at 2400x1350.** At that size the character info window is open (≈0.38 ms of
  Lua UI a frame). The 2400x1350 runs are a pilot appendix in baseline.md.
- **`--record` fails without a monitor**, and run.sh exits 1 before copying the run's files. The files stay in
  `~/Zomboid` until the next launch.
- **Foreign load of 3-4.6 logical CPUs** cost Louisville runs 10-15 %. Check `other = sysmon cpu_pct × 16 / 100 −
  game_cpu_pct / 100` (clean ≈ 0.2-1.0).
- **A Louisville run can fail starved as well as flooded.** One December run baked 525 times instead of ~6,900,
  received half the chunks and ran 299.5 fps. Check `bakes=` as well as `strongMarks`. It was thrown away.
- **The December configuration is bimodal** (116-119 against 142-146 fps). It follows how many alerted zombies run
  inline on the game thread (`ZombieTurnAlerted` inline counts: 0.6-2.4 M in the slow runs, 0-0.12 M in the fast ones).
- **`harness/gtab.py` is wrong for alternation runs with the default `devGtAbba=true`.** It labels half the frames in
  the wrong half and crashes on pzopt-gtab.out (the phase column reads 2/3). Use `harness/gtabsec.py`.
- **The session scratchpad is shared by every agent:** another agent's helper overwrote one of ours mid-run.

## Thrown away

| Run | Why |
|---|---|
| Pilot lou-2, lou-4 | Foreign load |
| w-lou-1 | Foreign load of 3.2 CPUs: kept in the table, out of the mean |
| w-dec-lou-1 | Starved world |
| Pilot spin-3 | Cancelled when the wrapper was introduced |

## Files

- `harness/gtgroups.py` (new, analysis only): the grouping and Amdahl method of `current_game_thread_profile.md`
  sections 3-4 as a script.
- Usage: `gtgroups.py <run>... [--merge] [--name N] [--paths N] [--pieces N]`.

No game code was changed. No build was made: the runs used the coordinator's `gtw-coord-b0` build of this worktree.

## Maintainer's decisions to take

- Whether the players' tuned G1 default (`gcG1Tuned=true`) stays. In two runs against three it cost ~7 % mean fps in
  the horde for a shorter worst frame. Settling it needs more runs per side: JVM flags cannot alternate within a run.
- No other decision was asked for or taken in this package.
