# Fan-out pass: cheaper frame-worker batches (gtw-fanout, 2026-12-04)

Build 42.23.0-RC1 (1abdfefce2). Worktree `~/pzopt-wt/gtw-fanout`, branch `gtw-fanout`, build `gtw-fanout-b5` (`b3` for the first part).

Every measured run is at **5120x2160** (headless gamescope wrap), in the standard configuration. The runs `gtw-fanout-stats-lou` and `gtw-fanout-stats-spin` were taken at 2400x1350; they are pilot data and carry no conclusion.

Comparisons are within-run alternations (GtAb, read with `harness/gtabsec.py`): group 1 alternates every 230 ms, group 2 every 370 ms.

## Result

| Item | Outcome |
|---|---|
| 1. Instrument | `devBatchStats` (pzopt.BatchStats). Per call site: tasks, the game thread's share, join wait, wake cost, first and last worker arrival, lateness (join return minus last task end), and sampled batch sequences. Output `pzopt-batches.out` and `fb_*` columns. |
| 2. Inline threshold | `batchInline` (adaptive rule) was measured on the spin and gained nothing. **Dead end.** |
| 3. Merge adjacent synchronous batches | No two synchronous batches are adjacent. **Dead end; no code.** |
| 4. Trim dispatch / apply / replay | The serial residue is 0.57 ms/f, but every item is under 0.06 ms. **Below the 0.2 ms bar; nothing built.** |
| Found on the way | `batchJoinWake`: a join returns when its last task ends, not at the next timer. **Exact, essentially free: -0.03 to -0.10 ms/f** in the sections. |
| Found on the way | `batchWakeDirect` (tree wake): no gain on top of `batchJoinWake`. Stays off. |
| 5. `entityUpdateAlerted` | Scheduler update -0.09 ms in the house-alarm scene, no change in plain Louisville. The brawl rig does not show the same behaviour. Stays off. |
| Follow-up: wait census | `devWaitStats` (pzopt.WaitStats). The game thread oversleeps 63 µs/f on the spin and 89 µs/f in Louisville in ShortWait slices. The frame hand-off is not a lever (6 µs wake latency). |
| Follow-up: fixes | `waitTimerSlackNs` (Linux prctl): over 63 → 7 µs/f; spin logic -0.048 ms. Little left on top of `batchJoinWake`. `waitWake`: nothing to take. `shortWait=yield`: the same as the slack. The 3+3 whole spin runs show no difference. |

## Census at 5120x2160 (devBatchStats)

| Scene | fps | batches/f | game thread in the pool | of which wake | waits after its own tasks | of which after the last task ended |
|---|---|---|---|---|---|---|
| Louisville | 149 | 7.73 | 1015 µs | 20 | 63 µs | 48 |
| Spin (S:450, turn 90, max zoom) | 418 | 6.74 | 73 µs | 8.5 | 37 µs | 24 |
| Town drive (120 km/h) | 609 | 6.11 | 42 µs | 9.1 | 31 µs | 22 |

The largest Louisville sites, as the game thread's own work + wait in µs/f:
- flight (`UpdateBatch.dispatchCombined`): 368 + 13
- postupdate prepass: 202 + 17
- separation: 163 + 2
- PuStream: 153
- `SchedulerClassify.runFill`: 41 + 15 (33 tasks)
- AnimBatch: 40 + 8

The wake is notifyAll on one monitor, so the workers arrive in a chain: first 5-11 µs, last 16-50 µs (p50).

Most of the wait is oversleep. A join that outlives its spin parks in `ShortWait.pause(20 µs)`, which sleeps about 60-80 µs on Linux.

## batchJoinWake (key, default off)

After its spin the joining thread registers itself and re-checks the batch. Whoever finishes the last task unparks it. Which tasks run, and in what order, is unchanged.

| Run | fb_wait off -> on (ms/f) | fb_gt | z_join | schedUpdate | paired wall |
|---|---|---|---|---|---|
| ab1-lou (g1) | 0.106 -> 0.022 | -0.087 | -0.011 | -0.012 | +0.27 ± 0.75 (26) |
| ab4-lou (g2, replication) | 0.125 -> 0.022 | -0.101 | -0.032 | -0.080 | -0.07 ± 0.84 (17) |
| ab2-spin | 0.055 -> 0.020 | -0.034 | -0.021 | -0.024 | -0.044 ± 0.089 (26) |
| ab3-drive | 0.048 -> 0.015 | -0.032 | -0.016 | -0.019 | -0.005 ± 0.106 (38) |

Noise floors (A/A placebo `fanoutNoop`):

| Scene (run) | Sections | Paired wall |
|---|---|---|
| Louisville (ab4-lou) | fb_gt +0.016, fb_wait +0.003, logic +0.078 | +0.55 ± 0.83 |
| Spin (w1-spin, group 2) | logic +0.014, schedUpdate +0.010, renderInternal -0.050 | +0.023 ± 0.150 |
| Drive | none run at 5120x2160 (the run meant for it alternated `shortWaitYield` instead) | — |

## batchInline (keys batchInline, batchInlineUs 50, batchInlineTasks 0, batchInlineAsync true; default off)

The rule: a batch runs inline when its estimated serial cost is under both `batchInlineUs` and the site's recent cost of fanning out. Every 32nd batch of an inlined site fans out to keep that cost current. Asynchronous batches may be deferred only for plain fork-join owners.

On the spin (ab2-spin, group 2):
- fb_inline +0.025, fb_wait -0.012, fb_notify -0.006
- z_flight_wall +0.021, logic +0.022
- paired wall +0.057 ± 0.112

What the small sites cost at 5120x2160 is about 10-15 µs/f in total. The expected 0.05-0.08 ms was the join oversleep. Inline cannot act in Louisville. **Dead end.**

## Merges (task 3)

Only asynchronous chains run back to back, each a per-zombie data dependency. The barrier a merge would remove costs about one notify plus the first arrival, under 10 µs/f.

| Pair | Gap |
|---|---|
| ActionEval join -> AnimParallel start | 0.8 µs (spin) |
| PuStream join -> AnimParallel start | 1.5 µs (Louisville) |
| AnimParallel join -> AnimBatch start | 1.1-2.0 µs |
| prepass -> PuStream | 4.4 µs (Louisville) |

No two synchronous batches are closer than 22 µs, and there is serial work between them. **Dead end.**

## Zombie batch residue (task 4)

From asprof (cpu, 1 ms interval, run ab1-lou): the game thread's serial work in the batch owners' code, outside tasks, is 0.57 ms/f.

| Item | ms/f |
|---|---|
| AnimParallel.apply > pzoptRestFinish | 0.053 |
| batchable > pzoptBatchSafe | 0.051 |
| runInlinePhase > IsoZombie.update (zombies kept inline) | 0.048 |
| runFill (self 0.037, addTail 0.023) | 0.060 |
| Lua replay (lua agent's `luaSilentCombined`; counted, not changed) | ~0.057 |
| ActionEval.submit > pzoptSnapshot | 0.032 |
| PlayerLosBatch.start | 0.037 |
| UpdateBatch.frozen | 0.024 |

No item reaches 0.2 ms; the largest are game logic, not fan-out overhead. **Nothing built.**

## batchWakeDirect (key, default off)

The tree wake through LockSupport:
- Alone in Louisville: fb_gt -0.065, waits flat; paired +0.36 ± 1.04.
- On top of `batchJoinWake`:

  | Run | Sections | Paired wall |
  |---|---|---|
  | w4-lou | schedUpdate -0.032, logic -0.130 (floor 0.078), z_join -0.013 | +0.093 ± 0.701 |
  | w5-drive | schedUpdate -0.005, logic -0.004, renderInternal +0.023 | +0.086 ± 0.109 |

- The stream workers took more slices with it: 312 against 206 µs/f slept in Louisville.

**Settled: no gain on top of `batchJoinWake`. Stays off.**

## entityUpdateAlerted (stays off; evidence for the maintainer)

House alarm (alert-house, group 1):
- inline phase 0.441 -> 0.127 ms
- flight join +0.242 ms (the inline phase no longer hides the flight)
- schedUpdate -0.092, logic -0.174, wall -0.221 (means); paired -0.005 ± 0.682

Plain Louisville (alert-lou): schedUpdate +0.016 against the A/A's +0.029. No difference.

Brawl rig, 3 runs off and 3 on:

| Metric | Off | On |
|---|---|---|
| damage/s | 6.73-8.24 | 8.67 / 7.99 / 9.83 (outside the off range) |
| mean distance at the end | 8.59-9.83 | 8.94 / 11.28 / 10.60 (outside) |
| idle share | 0.088-0.097 | 0.043 / 0.174 / 0.125 (outside) |
| thump share | 0.038-0.062 | 0.084 / 0.026 / 0.023 |
| turn-alerted share | 0.083-0.089 | 0.071 / 0.060 / 0.087 |

Jev: same yes 0.11; kind same 0.55 / less aggressive 0.30 / broken 0.08.

## Follow-up: what the waits ask for and what they get (ShortWait oversleep)

### Instrument (`devWaitStats`, dev only)

- Every `ShortWait.pause` slice is timed (asked and slept) and booked to its call site (`class.method:line`).
- The game thread and the other threads are booked separately, per phase of GtAb group 1. Output: `pzopt-waits.out` plus `w_*` columns.
- The frame hand-off (`SpriteRenderer.pushFrameDown` waiting for the render thread) is timed with its wake latency: the return from the wait minus the render thread's last notify (two marked override lines).
- The game thread takes no other timed sleep in a frame. Its other wait, the hand-off, is untimed.

### Census

| | Spin (w1, clean) | Louisville (w3) | Drive (w2, diluted*) |
|---|---|---|---|
| Game-thread slices / f | 1.20 | 1.68 | 0.82 |
| Asked / f | 22.1 µs | 32.9 µs | 15.1 µs |
| **Slept / f** | **85.0 µs** | **121.8 µs** | 19.8 µs |
| Oversleep / f | 62.9 µs | 88.9 µs | 4.6 µs |
| Largest site | FrameBatch.join 50.0, FrameBatch.run 27.9 | FrameBatch.run 81.6, join 35.3 | FrameBatch.join 12.5 |
| Per-item waits (AnimParallel waitDone / waitEval) | 5.4 / 1.3 µs/f | 0.25 / 1.7 µs/f | 1.0 / 0.5 |
| A 20 µs slice sleeps (p50) | 75 µs | 75 µs | — |
| Workers' `awaitPublished` (stream), each | — | 54 µs/f slept, 45 over | — |
| Hand-off | 9 % of frames, 44 µs/f, wake p50 6 µs | 18 µs/f | 0.36/f, 100 µs/f, wake p50 6 µs (2 µs/f) |

\* The drive run also alternated `shortWaitYield` in group 2, which mixed its yields into both phases; that is a design slip. The spin census is the clean one.

Readings:
- The whole oversleep budget is the ShortWait slices: 63-89 µs/f on the zombie scenes.
- The hand-off wakes 5-6 µs after its notify, so it cannot be improved by how the thread waits.
- The game thread's total time off the CPU on the spin is only about 0.1 ms/f: wall 2.43 against CPU 2.32 ms.

### Fixes (each key off by default; none changes what runs or in which order)

**(b) `waitTimerSlackNs`** (`pzopt.TimerSlack`). A thread taking ShortWait slices sets its own Linux timer slack once, with `prctl(PR_SET_TIMERSLACK, n)`. The default slack is 50 µs. In an in-run A/B the off half restores the thread's own value.
- On Windows there is no per-thread slack; a short park there costs about 1 ms, which is why ShortWait already yields on Windows.
- macOS coalesces timers by the thread's latency QoS tier (`THREAD_LATENCY_QOS_POLICY`), which is not touched. Both platforms: no-op.

| Run | Effect |
|---|---|
| w1-spin (g1) | slept 85.0 -> 31.0 µs/f (over 62.9 -> 6.9); p50 per slice 75 -> 26 µs; w_slept -0.054, logic -0.048, schedUpdate -0.025, z_join -0.027; **paired wall -0.092 ± 0.090** (26) |
| w3-lou (g1) | slept 121.8 -> 45.5 µs/f; w_slept -0.075, logic -0.065, renderInternal -0.055, postupdate -0.024; workers' over per slice 52 -> 13 µs; paired +0.034 ± 0.591 |
| w2-drive (g1, yield-mixed) | w_slept -0.007, sections flat; paired +0.077 ± 0.084 |
| w6-spin (g2, half yielded by g1) | w_slept -0.013, sections ± 0.02 (diluted replication) |
| on top of batchJoinWake: w4-lou / w5-drive | game thread slept only 16 / 11 µs/f; w_slept -0.002 / -0.008; logic -0.048 / -0.031 |

**(a) `waitWake`** (`ShortWait.arm` / `disarm` / `signal`). The `batchJoinWake` pattern carried to AnimParallel.waitEval / waitDone and ActionEval.settle. The completing writes (the eval-done stamps in ActionContext, the animator capture's `done`) unpark the registered waiter. The FrameBatch joins already have `batchJoinWake`.
- The census gives it 2 µs/f in Louisville and 7 µs/f on the spin.
- w3-lou (g2): w_slept +0.003, sections inside the floor.
- **Dead end by the census.** The worker-side `awaitPublished` waits are covered by the slack, not by a wake.

**(c) `shortWait=yield` on Linux** (reference; A/B name `shortWaitYield`). w6-spin (g1):
- w_slept 0.069 -> 0.004, z_join -0.039, schedUpdate -0.042, logic -0.055
- paired wall -0.074 ± 0.107
- game-thread CPU -0.004 on a frame 0.06 ms shorter (the slept time becomes CPU time); process CPU -0.001

A spin gives what the 1 µs slack gives, and it holds a core.

### Whole spin runs

The sections reached 0.05 ms, so I ran 3+3 plain runs: `batchJoinWake` + `waitTimerSlackNs=1000` against nothing, alternating.

| Off | fps | p99 | p99.9 | On | fps | p99 | p99.9 |
|---|---|---|---|---|---|---|---|
| off2 | 429.2 | 6.66 | 14.14 | on1 | 423.3 | 6.76 | 14.75 |
| off3 | 436.3 | 6.44 | 15.56 | on2 | 439.3 | 6.21 | 14.96 |
| off4 | 441.0 | 6.28 | 14.31 | on3 | 444.8 | 6.32 | 14.50 |
| **mean** | **435.5** | 6.46 | | **mean** | **435.8** | 6.43 | |

- off1 (366.7 fps) is **discarded**: it had 3.4 cores of other CPU load against 1.2-1.8 in the rest, and GPU 79 %. off4 replaced it.
- There is **no whole-run difference**: 2.296 against 2.295 ms.
- The run-to-run spread (±2 %) and a drift over the session (+15 fps across the runs) are several times the in-run gain.
- GPU is at 87-92 % on this route, so a shorter game-thread frame mostly waits elsewhere.

## Runs

All runs are in `harness/runs/` in the worktree. Every Louisville run was checked: see_all=false, route complete, strongMarks 5625-5829 with strongPastBudget 0, and fps; there was no `--record`. Discarded: `gtw-fanout-whole-off1` (other CPU load). Cancelled before it ran: job 16119 (a 2400x1350 run).

| Run | What it measured |
|---|---|
| `stats-lou`, `stats-spin` | 2400x1350 pilot data |
| `ab1-lou` | joinWake x wakeDirect, census, asprof |
| `ab2-spin` | joinWake x inline |
| `ab3-drive` | joinWake x wakeDirect |
| `ab4-lou` | A/A + joinWake |
| `alert-house` | entityUpdateAlerted + joinWake |
| `alert-lou` | entityUpdateAlerted + A/A |
| `brawl-{off,on}{1,2,3}` | entityUpdateAlerted behaviour |
| `w1-spin` | wait census + slack + spin A/A |
| `w2-drive` | slack + yield |
| `w3-lou` | wait census + slack + waitWake |
| `w4-lou` | joinWake on: wakeDirect + slack |
| `w5-drive` | joinWake on: wakeDirect + slack |
| `w6-spin` | yield + slack |
| `whole-{off1..4,on1..3}` | whole spin runs |

## New keys (all default off, no menu entries)

- **Batch instrument and rules:** `devBatchStats`, `devBatchStatsFrames` (30), `devBatchStatsEvery` (100), `batchInline`, `batchInlineUs` (50), `batchInlineTasks` (0), `batchInlineAsync` (true, read only with batchInline), `batchWakeDirect`, `batchJoinWake`.
- **Follow-up:** `devWaitStats`, `waitTimerSlackNs` (0 = untouched), `waitWake`. `shortWait=yield` already existed.
- **In-run A/B names** (FanoutAb, GtAb bit 40): `fanoutNoop`, `batchInline`, `batchMerge`, `batchWakeDirect`, `fanoutTrim1`-`3` (unused), `batchJoinWake`, `waitTimerSlack`, `shortWaitYield`, `waitWake`.
- **Override edits** (marked lines, described in `docs/override-edits.md`, section "Wait instrument and waitWake"): `SpriteRenderer` (hand-off timing, notify stamp), `ActionContext` and `IsoGameCharacter` (waitWake signals).
