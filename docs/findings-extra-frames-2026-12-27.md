# Extra frames between game steps: built, 1,160 -> 1,443 fps on the east drive

The goal (about 1,300) is passed. Everything is in `~/pzopt-wt/extra-frames` (branch extra-frames). It is off by default, nothing is committed, and none of my jobs are left in the queue. Final build: `build=0`, `stale=no`, bytecode audit 0 mismatches, full suite 264 tests, 0 failed.

## What was built
- **`extraFrames`** (off by default, live, gated by `catSmoothEnabled`; menu: Simulation rate, "Draw extra frames between game steps").
  - The game steps 240 times a second, using the existing step cap. A player's own `simRateHz` is used instead of 240 if set.
  - Every other frame is only drawn. `simInterp` is switched on with it.
- **Cars, the people in them and the camera** are drawn at the frame's own time between the 100 Hz physics steps (`VehicleSmooth`, `SimInterp`). On foot the camera follows the drawn player.
- **Vision cone:** a drawn-only frame reuses the walls found by the last step's frame and casts their shadows from the drawn position (`VisibilityPolygon2`, new `ExtraFrame.java`). The game thread had spent about 18 % of its time waiting for that calculation.
- **Smaller changes:**
  - `pzopt-simcap.out` is now written only in measured runs or with its dev keys.
  - Dev keys `devExtraFull` and `devExtraCheck=N`.
  - Tests in `SimCapTest` and `GtwLiveTest`, and an entry in `docs/override-edits.md`.
- `KeepPicture.java` was not touched.

## Numbers
Uncapped 120 km/h east drive, 5120x2160, `keepPicture` on both sides, three valid drives a side, interleaved. Runs `ef-off1..3` and `ef-on1..3`.

| | without | with |
|---|---|---|
| fps | 1,148 / 1,167 / 1,165 (mean 1,160) | 1,435 / 1,449 / 1,446 (mean 1,443, +24 %) |
| p99 ms | 3.1 / 3.1 / 3.1 | 2.4 / 2.3 / 2.3 |
| p99.9 ms | 5.5 / 5.4 / 5.4 | 5.2 / 4.6 / 4.8 |
| worst frame ms | 19.4 / 23.1 / 15.2 | 27.1 / 20.0 / 18.1 |
| 1 % low fps | 318 / 323 / 328 | 417 / 440 / 429 |
| **frame-to-frame jitter ms** | **0.3** | **0.5 (worse)** |
| GPU (sysmon) | 80-81 % | 90-91 % |
| game thread | 82 % | 63-65 % |
| render thread | 32-34 % | 37-38 % |

- **Why the jitter is worse:** a frame with a step takes about 0.94 ms, one without about 0.64 ms.
- **Most of the gain was already in the repo.** The old switches alone (`simRateHz=240 simInterp=true`) gave 1,395 fps in one run. I did not measure how evenly the car moves with them.
- **Other work on the machine:** machine CPU was 27-30 % in these runs, on both sides.

Other scenes:

| scene | without | with | note |
|---|---|---|---|
| Walking in a circle, one run a side | 989 fps | 1,028 fps | GPU-bound; game thread 68 -> 46 % |
| Louisville horde, two runs a side | 228 / 190 fps | 246 / 270 fps | runs too far apart for a firm figure; p99 alike; jitter 1.0-1.1 -> 1.6 ms |
| Horde fight, against the 240 lock | 237 fps | 368-414 fps | |

The Louisville runs were not recorded, so the frame check CLAUDE.md asks for was not done. Bake counters of the first pair look healthy.

## Picture
- **Kept ground:** 5,450 frames compared with a full redraw on the drive, none with a patch.
- **Vision cone, town at 120 km/h:** 5,500 cones, 594,000 walls. 0.5 % were not among the step's walls, the nearest 10 tiles away. This compares wall lists; I made no pixel comparison and nobody looked at it by eye.
- **Evenness of motion:** same as without (drive 0.63 against 0.64 px, walk 0.38 against 0.39 px).
- **Fixed on the way:** in my first version the car was drawn slightly backwards on 73 of 46,685 fast frames. Now 0 of 45,802.

## Added delay (arithmetic, not measured)
Compared with today's uncapped game: on foot, camera and character about **+6 ms**. Car and driving camera about **+1.7 ms**.

## Behaviour against the game locked at 240
- **Brawl, 60 zombies, 10 a side: no proven difference, but not proof of sameness.**
  - The first 4 v 4 looked bad: the horde ended closer, 12.0 -> 9.5 tiles (p 0.06), with more zombies near the player (p 0.03).
  - An earlier study had found 4 a side too few, so I added 6 pairs after seeing that. Those six alone show nothing: 9.9 -> 9.7 tiles (p 0.81).
  - All ten together still lean the same way: 10.8 -> 9.6 tiles (p 0.10).
- **Horde fight, 4 a side:** the ranges overlap. Rounds per kill 1.20 -> 1.16, clear time 37.2 -> 36.2 s, no hits on the player.
- **State leaks:** 6,760 drawn-only frames checked at 15 steps a second with `simSlice` off, because the detector is too slow for 240. Nearly all changed fields are on the earlier study's harmless list. New: `IsoObject.alpha` (a fade, 3 frames) and one zombie's pending outfit applied by the drawing code (1 frame). Two earlier attempts at this check were void.

## What falls back
- Every frame steps as before at or below 240 fps, while paused, in menus, in multiplayer and in split screen. This is from the code; none of it was run.
- **No gain for a player limited to 240 fps or less**, for example by variable refresh on the 165 Hz desktop.
- The vision cone is worked out in full if the look angle, zoom, floor or obstacles change, or the player moves over half a tile.

## Not checked
- Input delay on a real screen.
- Driving with zombies around: cars are drawn nearer to now than walking characters, by about one step.
- Night or storm with extra frames, the visual Enhancements, HDR and upscaling.
- Lua mods that count ticks: `OnTick` now runs 240 times a second.
- The laptops, Mac and Windows.

## What comes next
1. The maintainer decides on the 240 rate and tries it by hand, above all aiming on foot.
2. Even out step and drawn-only frames to win the jitter back.
3. The GPU is the next limit (90 %), so further gains must come from there.
4. A larger brawl series if "same behaviour" must be firmer.

## Text for the findings document
> **Extra frames between game steps (`extraFrames`, 2026-12-27).** Off by default, live. The world is stepped 240 times a second and every further frame is drawn from the last two steps. East drive at 120 km/h, 5K, kept picture on, 3 v 3: 1,160 -> 1,443 fps (+24 %), p99 3.1 -> 2.3 ms, 1 % low 323 -> 429 fps, game thread 82 -> 64 %, GPU 81 -> 90 %. Frame-to-frame jitter rises from 0.3 to 0.5 ms, because a frame with a step takes 0.94 ms and one without 0.64.
>
> The old switches (`simRateHz=240 simInterp=true`) gave 1,395 fps in one run. New here: cars and camera drawn at the frame's own time, and the vision cone's shadows cast from the last step's walls (0.5 % of walls differ in town at 120 km/h, none nearer than 10 tiles).
>
> Trap: the drawing clock must advance by the time a step really simulated, not by 1/240 s. With the even grid, 73 of 46,685 frames drew the car backwards; with `SimCap.simAtNext`, none of 45,802.
>
> Trap: the leak detector runs below 240 fps, so at the default rate it sees no drawn-only frame. Use `simRateHz=15 simSlice=false`.
>
> Behaviour against a 240 lock: brawl 10 v 10, final distance 10.8 -> 9.6 tiles (p 0.10); the first four pairs differed (p 0.03-0.06), the six added later did not (p 0.81). Four a side is too few. Horde fight 4 v 4: ranges overlap. Added delay by arithmetic: about 6 ms on foot, 1.7 ms in a car. No effect at or below 240 fps, paused, in split screen or multiplayer.

Run folders: `~/pzopt-wt/extra-frames/harness/runs/ef-*`. Helper scripts outside the repo: `~/.cache/ef/`.

## Checked by the coordinator
The fps above are frames put on the screen (`overlay:` line of the result, 1,435 / 1,449 / 1,446). **Trap:** the `frames:` line and the J/frame of the power line count game steps in such a run (239 fps, 1.38-1.40 J): the harness's Lua ticks once a step.
Read the `overlay:` line for every run with `extraFrames`, `simRateHz` or `simInterp`; Grafana and `compare.py` may show the wrong one. Energy per frame shown: about 0.23 J with, 0.27 J without (329-336 W at 1,443 fps, 310 W at 1,148).
