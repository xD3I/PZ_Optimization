# simSlice: the capped step's zombies spread over the frames between (2026-12-15)

**2026-12-17: superseded by the whole-step form (`simSliceStep`, last section), which does reach the screen. The tables before it are the zombies-only form.**

Prototype, off by default, worktree `~/pzopt-wt/simslice` (branch `sim-slice` from 05e195ed, uncommitted). Needs `simRateHz` + `simInterp`.
Keys: `simSlice` (false), `simSliceNear` (5 tiles: nearer zombies stay in the step), `simSliceMin` (32 zombies a frame at least). Not in the menu.

**How.** A step classifies every zombie as before; those due and farther than `simSliceNear` from a player are held (`pzopt.SimSlice`). Each frame
without a step runs a share through the game's own scheduler (`update`, additions / removals, `postupdate`) with that step's multiplier, average
fps, frame lock and generator state. What is left when the next step is due runs first, with the old step's values. One update per zombie per step.

## Shooting horde (`horde-shoot`, 150 zombies, 4 v 4, alternating)

| mean of 4 | cap | cap + slice |
|---|---|---|
| clear time s | 49.5 | 49.4 |
| rounds / kill | 1.145 | 1.14 |
| headshots | 159.5 | 159.3 |
| reloads / left over / abnormal ragdolls | 5 / 0 / 0 | 5 / 0 / 0 |
| fps | 357.6 | 356.7 |
| frame sd / jitter / p99 ms | 1.59 / 1.37 / 8.8 | 1.33 / 1.10 / 7.9 |

`shotlog.py`: 687 v 684 rounds, 516 v 513 lethal, 34 v 33 overkill, 30 v 25 misses, 91 v 108 hit another zombie. `ragdoll-judge.py`: same_as_stock 1.00.
The zombies never attack there (`no_attack=true`); the brawl covers that.

## Brawl (`brawl=60`, 34 s, 10 v 10, exact permutation test)

| | cap (range) | slice (range) | p |
|---|---|---|---|
| distance at 10 s | 16.8 (15.4-18.2) | 17.2 (16.0-18.5) | 0.22 |
| distance at 20 s | 13.0 (10.7-15.6) | 13.8 (11.5-16.7) | 0.25 |
| distance at the end | 10.1 (7.1-13.4) | 11.2 (8.5-15.5) | 0.23 |
| targeting | 24.1 | 22.7 | 0.26 |
| hits / s | 3.98 | 3.73 | 0.27 |

The first 4 v 4 looked like a defect (two slice runs at 18.3 / 18.5 against caps of 16.6-16.8). It was not reproduced: a null control (`simSliceNear=100000`,
nothing held) gave 17.0-17.7, and 6 v 6 more runs (count fixed beforehand) gave 16.9 v 17.1, p 0.60, with caps from 15.4 to 18.2. Every difference of the
pooled set leans the same way (slice slightly less aggressive), none significant; an effect under ~1 tile is not excluded.
**Lesson: four brawl runs a side are too few; today's cap spread is far wider than the 2026-12-04 one.**

## Louisville (preset)

In-run alternation, 2 runs, 5 paired periods each (`devGtAlternateKeys=simSlice`):

| on - off ms | run 1 | run 2 |
|---|---|---|
| mean frame | +0.11 +- 0.18 | +0.27 +- 0.30 |
| frame-to-frame change | -0.47 +- 0.13 | -0.59 +- 0.13 |
| sd | -0.09 +- 0.21 | -0.71 +- 0.30 |
| p99 | -0.26 +- 1.07 | -0.17 +- 0.57 |

Separate runs (2 v 2): fps 389 / 366 v 343 / 365; step frame 7.1 / 7.2 v 6.2 / 5.6 ms; frames between 1.7 / 1.9 v 2.2 / 2.2 ms. The worst frames stay:
the p99 is the step's other work (player, scene cull, lighting, bakes) and render bursts, not zombies.

## Correction: the gain does not reach the screen

Every smoothness number above is game-thread frame time (`pzopt-simcap.out`). Presented frames (`pzopt-overlay.out`, swap to swap; `scratch/screen.py`) show no
significant gain: the render thread runs a frame behind and already absorbs part of the step.

| on screen | cap | cap + slice | p |
|---|---|---|---|
| horde (4 v 4) sd / jitter / p99 ms | 0.83 / 0.49 / 5.2 | 0.76 / 0.50 / 5.0 | 0.23 / 0.34 / 0.29 |
| Louisville (2 v 2) sd / jitter / p99 ms | 2.07 / 1.37 / 11.6 | 2.12 / 1.41 / 12.2 | 2 v 2 cannot show significance |
| Louisville in-run, on - off, jitter ms | +0.07 +- 0.17 | +0.03 +- 0.32 | |

So: not worth shipping as it stands. Judge frame pacing on presented frames, never on game-thread time alone.

Candles, Louisville, presented frames (`scratch/candles.py`, p1 / p25 / p50 / p75 / p99 ms): stock 4.4 / 17.3 / 21.6 / 30.3 / 84.6 (1 run, 38 fps, MangoHud log);
defaults 2.8 / 3.8 / 4.8 / 6.6 / 15.5 (2 runs, 180 fps); + cap 1.1 / 1.8 / 2.1 / 2.6 / 11.6 (371); + cap sliced 1.1 / 1.8 / 2.1 / 2.9 / 12.1 (350).

## Open

- Not run: driving, multiplayer, split screen, animals, long play, mods that update zombies. Motion smoothness not measured (`simmotion.py`).
- Left in the step: near zombies, player, vehicles, cull, sounds, lighting. Slicing those is the next gain, with more behaviour risk.

## Found on the way: `burn=false` rejects the horde scenes

`Scene.apply` read the flag `burn=N` (0da1859d, 2026-12-06) with `Integer.parseInt`; the horde scenes pass `burn=false`, so the scene set-up threw and the
harness rejected the run at world-ready (8 runs `ss-hs-*`). The built-in benchmark's Horde shooting scenario passes the same flag through the same call,
so the releases from b42.23.0-20261214 on carry it (read in the code, not run). Fixed here: `Scene.parseBurn`, check in `SimCapTest`.

Runs: `ss-hsb-*`, `ss-br-*`, `ss-b3-*`, `ss-b4-*`, `ss-lou-*`; scripts `scratch/`.

## 2026-12-17: the whole step spread (`simSliceStep`, default with `simSlice`)

The step runs in a continuation on the game thread (`pzopt.StepFiber`, `jdk.internal.vm.Continuation`) that pauses when the frame's time
budget is used and goes on in the next frame; what is left when the next step, a pause or a save comes runs to its end first. Arms below:
`simRateHz=60 simInterp=true` (cap) against the same plus `simSlice=true` (step). All numbers are presented frames (`pzopt-overlay.out`),
exact permutation test (`scratch/st.py`). Runs with more than one core of outside load over the route are left out (`scratch/clean.py`).

**Brawl, flip, 10 v 10, no outside load** (`flip-brawl`):

| | cap | step | p |
|---|---|---|---|
| p99 / p99.9 ms | 10.93 / 16.1 | 9.18 / 14.3 | 0.001 / 0.013 |
| sd / jitter ms | 1.55 / 1.04 | 1.22 / 0.76 | 0.001 / < 0.001 |
| frames over 10 ms per 1,000 | 15.7 | 7.85 | 0.002 |
| fps | 295 | 301 | 0.53 |
| hits/s, damage/s | 4.05, 13.3 | 4.06, 13.1 | none of 11 behaviour measures significant |

Only behaviour differences of about 10 % or more in hits and damage would have shown.

**Louisville, desktop, clean runs 3 v 3** (cap 1, 9, 12; step 2, 3, 6): p99 12.0 -> 10.6 ms, jitter 1.49 -> 1.08, frames over 10 ms 22.3 -> 12.3
per 1,000, fps 364 -> 360. Every step run beats every cap run in the first three; p = 0.1 is the smallest a 3 v 3 can give. All 7 v 5: p99 p 0.048,
jitter p 0.019. Left out: cap 4, 5, 8, 10 and step 7, 11. Recordings (6 frames each) show no flooded roofs; bake counters healthy.

**Louisville, flip, 4 v 4** (`flip-sf-lou-*`): nothing changes. 70 -> 72 fps, p99 30.3 -> 29.0 (p 0.14), jitter 4.58 -> 4.63. A frame takes about as long as a
step interval, so about 50 of 1,360 steps were spread. p99.9 43.6 -> 50.7 (p 0.029) rests on one or two frames a run, one of eight measures tested.

**120 km/h drive, desktop, 3 v 3 (cap 4 left out):** no gain (p99 3.15 / 3.14 v 3.31 / 3.39 / 3.24 ms, 562 v 555 fps).

**Horde fight, desktop, 4 v 4** (`st-hf-*`, `scratch/hfquiet.py`): not settled. Every fight killed 150 with no hit on the player, but seven of eight had 1.1-3.6 cores
of outside load, and the eighth (cap 8) is another kind of fight (116 s, 548 shots; the others 40-50 s, 139-157). Without cap 8: p99 5.51 -> 5.45 (p 1.00),
jitter 0.54 -> 0.49 (p 0.20), fps 367 -> 360 (p 0.34). The cap's tail is already short here, so a gain would be small.

**Motion** (one run a side, `devSimMotionLog`): median unevenness zombies 1.98 v 2.04 px, the drive's world 1.04 v 1.06 px. The zombie that moved unevenly with the
step spread (70 % still frames) is not the spreading: in both arms zombies switch from smooth (90-99 % of frames moving) to jumps (12-28 %) when they
move only every few steps; `SimInterp.MAX_GAP` blends over at most 4 steps, the jumps are up to 10 and more apart (`scratch/motseg.py`, `scratch/gaps.py`).

**Split screen, flip, 4 v 4** (`flip-sf-split-*`, two people in a car, 60 zombies round them, same build): slower with the step spread in every run. 239 -> 209 fps (p 0.027),
p99 12.2 -> 13.6 ms (p 0.015), p99.9 17.4 -> 19.4 (p 0.31), jitter 1.84 -> 1.66 (p 0.23). In two of the four spread runs half as many zombies again stood within 12 squares
(32.5 and 30.6 v 18-21 in the others; p 0.2, not explained). With that count taken out about 0.3 ms a frame remains. `SimSlice.allowed()`: more than one local player = the whole step in its frame.
Confirmed on the build with the rule (`flip-sf-splitoff-1/2-*`, option on): one step spread before the second person joined, none after; 252 and 208 fps, p99 13.1 and 14.6 ms.
The 208 shows how much the fight alone moves the number, so the size of the loss above is rough.

**Long play, flip** (`flip-sf-long-step-20261217-174707`, 500 s, 60 hostile zombies): 303-348 fps and p99 8.0-8.7 ms in every minute, no frame over 33 ms, no exception, no full GC, 29,651 steps spread.

**The interval alone, without `simInterp` (its default), flip brawls 4 v 4** (`flip-sf-noterp-*`, release candidate, all clean): p99 10.53 -> 9.59 ms (p 0.048), jitter 0.98 -> 0.81
(p 0.007), frames over 10 ms 12.5 -> 8.9 per 1,000 (p 0.065), fps 305 -> 302 (p 0.78), hits 140 v 146 (p 0.19), no exception. Not measured
there: how even the motion looks.

**Spread of the frame rate, all brawls of one player together** (14 v 14: `flip-sf-br-*` with `simInterp`, `flip-sf-noterp-*` without; stock game 4 runs, `flip-sf-stock-*`, `enabled=false`, limiter at 244,
our launcher JSON, so G1 and 4 GB): standard deviation of the frames' rates as a share of the average 28.7 % stock, 26.9 % whole steps, 22.7 % spread (whole v spread p 0.0001); in fps 37 / 80 / 69 at averages of
130 / 297 / 301 fps; 1 % lowest 64 / 95 / 110 fps; p99 15.7 / 10.6 / 9.2 ms; frames over 10 ms per 1,000 131 / 13.5 / 7.9. The deviation in fps alone flatters the slower game. Chart:
`docs/media/spread-steps-stock-candles.png` (`harness/step-spread-card.py`).

**Not covered:** mods; multiplayer has no cap. **Decision (maintainer, 2026-12-17):** on by default; acts only under the fixed interval, which stays off by default.
