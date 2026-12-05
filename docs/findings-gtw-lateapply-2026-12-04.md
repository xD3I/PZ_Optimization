# Late apply on 42.23: the stream task failure, a rig that reproduces it, and the two late keys (gtw-lateapply, 2026-12-04)

Work package `lateapply` of the game-thread wall pass. Worktree `~/pzopt-wt/gtw-lateapply` (branch `gtw-lateapply`, from port-42.23 `babd8c6f`), uncommitted. Game 42.23.0-RC1, revision `1abdfefce2`. Every number below is at 5120x2160 (headless gamescope wrapper, comparable only with wrapped runs) unless marked as 2400x1350 pilot data.

## Summary

- The "failure nobody understands" behind `zombieLateApply` was found and fixed on 2026-10-13 (worktree f8-streamfix; `docs/override-edits.md`, "The postupdate stream's task failures"). The fix shipped on 2026-10-14 and is in port-42.23. The research note `our_mod_offload_inventory.md` quoted the round-3 paragraph ("root cause not found") written a few hours before the fix.
- The default path has no live race today. The single failure without late apply (1 of 71 runs) was a different bug, fixed the same day.
- New: an in-game rig that makes the race certain whenever it is possible at all.
  - With the code shape from before the fix, it fails in every run: 169 task failures in one Louisville run, with October's stack.
  - The 42.23 code reads 0 task failures, 0 races and 0 overlapping writes in three runs with late apply on.
- `zombieLateApply` with `zombieDrawLate` saves about 0.18 ms of game-thread section time a frame on Louisville. Alone, late apply saves nothing and draw late about 0.05 ms. Whole runs cannot see either.
- The brawl rig's "more aggressive" reading is not reproducible: with five off runs it reads "same", and late apply alone reads the opposite way.

## 1. The evidence (old runs, consoles from cold storage)

| Run | Keys | Exception | Frame |
|---|---|---|---|
| zomb2-br-on4-20261013-073709 | round-2 stack, no late apply | `NPE: Cannot invoke "IsoZombie.getActionContext()" because "z" is null` (x3) | 253, 363, 493 |
| z3-ld2-20261013-200735 | late apply + draw late | `NPE: Cannot read field "transitions" because "this.currentState" is null` | 4887 |
| z3-prof1-20261013-202353 | same | same | 7326 |
| z3-anim3-20261013-215812 | same | same | 8094 |
| z3-all2-20261013-221232 | every round-3 key | same | 5439 |

Containment: the frame batch caught the exception per task and `PuStream.done` logged `postupdate stream: a task failed` (a warning). Nothing was switched off; the affected zombie's evaluation for that frame was lost.

The two bugs:
1. **The 1 in 71 without late apply:** a null task item. `ActionEval` released the stream's task list at the seal while tasks had not started yet. This was on that day's default path. It was fixed by keeping the list until the next frame's `begin()` joins the stream, and by stream tokens. It was never seen again.
2. **The 4 in 24 with late apply:** `currentState` null.
   - A zombie publishes its evaluation task, then its own `postUpdateInternal` removes it (`current == null`).
   - With late apply it stays held, and the population update resets it for reuse: `resetForReuse` → `ActionContext.setGroup` → `setCurrentState` → `nextActionStateContainer.clear()`. That clear hits the container the worker is evaluating.
   - Before the fix, the in-loop half of this race (the removal itself beside the evaluation) also existed on the default path. It never threw there.

## 2. On 42.23

- `IsoZombie.postUpdateInternal` still ends with the removal when `current == null`.
- `resetForReuse` still runs `setCrawler`, then `initializeStates` (it only registers states), then `setGroup` → `setDefaultState` → `setCurrentState` → `clear()`. The chain is unchanged.
- Every guard of the fix is present:
  - `ActionEval.settle` at `ActionContext.update`, `setPlaybackStateSnapshot`, `setCurrentState`, `clearActionContextEvents`, `reportEvent`;
  - `StateMachine.changeState`;
  - `IsoZombie.removeFromWorld`, `resetForReuse`, `Hit`;
  - the `ZombieLate` R_REUSE touch in `resetForReuse`.
- Context writers left without a guard:
  - `clearEvent`: its callers are `ThumpState.execute` and the character's own anim-finish code, both inside the zombie's own update, never beside its own task;
  - `popPreviousState`: no caller found.

## 3. The rig (dev keys, off)

**`devStreamRace`**
- `ActionEval.settle` is now a wrapper. After the normal settle, `raceAfterSettle` checks the fix's invariant: the written context's evaluation task of this generation is no longer out and unfinished. The thread running that task is exempt, because a stream task's fused tail writes its own context.
- A write that breaks the invariant is counted by reason, and its first five stacks are logged. The writer then waits (at most 2 ms) until the task holds inside its transitions loop.
- The hold is taken in `CharacterVariableCondition.resolveValue`, a method that already carries a pzopt edit, so no stock method loses its bytecode audit. It holds at most 2 ms, and a later write of the same sequence keeps it.
- `ActionContext.setCurrentState` releases the held task in the gap between its clear and its new state, then waits for it, so the task reads the cleared container.
  - The first version held the task before `ActionStateContainer.evaluateCurrentState`. That method returns at once on a null current state, so it never crashed.
  - The October crash needs the clear inside the transitions loop, which re-reads `currentState.transitions` after each condition.
- Independently, every evaluation compares the context's write counter before and after itself (`overlaps=`).

**`devSettleOff`**: the control arm. settle neither runs nor waits for an evaluation that is out, and neither settle nor `resetForReuse` finishes a held late apply first.

| Run (Louisville, late apply on) | Arm | Task failures | Race writes (context / remove / reuse) | Gaps | Overlaps |
|---|---|---|---|---|---|
| gtw-lateapply-rig-ctl1 (2400x1350 pilot, b1) | control, hold too early | 0 | 186 (0 / 121 / 65) | 0 | 118 |
| gtw-lateapply-rig-ctl2 (2400x1350 pilot, b2) | control, hold before the loop | 0 | 501 (161 / 179 / 161) | 161 | 172 |
| gtw-lateapply-rig-ctl3 (2400x1350 pilot, b3) | control | 246 | 607 (198 / 211 / 198) | 198 | 210 |
| gtw-lateapply-ctl-5k-20261204-051907 | control | 169 | 457 (149 / 159 / 149) | 149 | 158 |
| gtw-lateapply-fix-5k-1-20261204-053447 | fix, late + draw on | 0 | 0 | 0 | 0 |
| gtw-lateapply-fix-5k-2-20261204-055010 | fix, late + draw on | 0 | 0 | 0 | 0 |
| gtw-lateapply-fix-5k-3-20261204-060256 | fix, both keys alternated every 470 ms (half the frames are the default path) | 0 | 0 | 0 | 0 |

- In the fix runs, settle took care of 130–184 removals a run that met an evaluation still out: it ran 124–176 of them itself and waited for 5–12. Between 69 and 171 reuses a run finished the held apply first.
- Plain runs with late apply active and no task failure: gtw-lateapply-ab-late-5k, ab-both-5k, w-on1..4 (6 runs). All 11 brawl runs also had no task failure.
- No unit test was added for the rig: its keys are read once at class load from the game's properties, so the test JVM cannot switch them. The race itself is covered by `tests/pzopt/ActionEvalSettleTest`: unguarded, 20 failed frames in 150; guarded, 0 in 400.

## 4. Measurements of the two keys (Louisville, 5120x2160, build b3)

Standard pass configuration with the wrapper. In-run alternation every 470 ms; `gtabsec.py` (`gtab.py` crashes on these files, see pitfalls). Placebo key: `zombNoop`, which goes through the same alternation path. Values are on − off, in ms of game thread a frame.

| Run | GT CPU on−off (paired ± SE) | postupdate | pu_flush | FinishAnimation | popmanUpdate | Net on the touched sections, minus the A/A |
|---|---|---|---|---|---|---|
| aa-5k (placebo) | +0.412 (+0.435 ± 0.679) | +0.028 | +0.002 | +0.009 | +0.036 | — |
| ab-late-5k (`zombieLateApply`) | +0.193 (+0.205 ± 0.621) | −0.183 | −0.204 | +0.233 | +0.069 | about +0.05 |
| ab-draw-5k (`zombieDrawLate`) | +0.228 (+0.301 ± 0.874) | +0.043 | +0.010 | −0.039 | +0.055 | about −0.05 |
| ab-both-5k (both) | −0.072 (+0.090 ± 0.764) | −0.170 | −0.180 | +0.040 | +0.020 | about −0.18 |

- **Late apply alone** moves the apply wait out of the postupdate (pu_flush 0.21 → 0.005 ms) into FinishAnimation. There it adds the held apply (0.12–0.14 ms) and makes FinishAnimation wait for the bone batch, which now starts later. Population-update reuses finish the held apply inside the population update.
- **Draw late alone** removes FinishAnimation's bone join (0.04 ms on 42.23). The join at the next frame's start costs about 1 ms over a whole run.
- **Together** they save about 0.18 ms, at the pass's 0.2 ms bar.
- The placebo's whole-frame bias (+0.41 ms) is not stable: it moves with machine load between runs. Only section deltas are trustworthy at this size.

Whole runs (pass configuration, uncapped):

| Run | fps | p50 | p99 | p99.9 | max | 1 %-low |
|---|---|---|---|---|---|---|
| w-off1 | 175.5 | 4.8 | 15.8 | 26.2 | 41.2 | 63 |
| w-off2 | 162.3 | 5.3 | 15.0 | 30.3 | 43.5 | 67 |
| w-off3 | 150.0 | 5.8 | 16.6 | 34.5 | 45.6 | 60 |
| w-on1 (both) | 173.9 | 5.0 | 14.6 | 23.9 | 58.8 | 69 |
| w-on2 | 180.2 | 4.5 | 17.2 | 32.5 | 50.5 | 58 |
| w-on3 | 184.1 | 4.6 | 14.8 | 23.9 | 45.9 | 68 |
| w-on4 | 146.2 | 5.7 | 18.9 | 46.1 | 103.6 | 53 |

Off mean 162.6 fps, on mean 171.1. Each side spans 25–38 fps, so the difference is noise. Game thread load is 96–97 % in all runs; strongMarks 5,700–6,150.

## 5. Behaviour: brawl rig

`--mode bench --flag start=8170,11500 --flag zoom=1 --flag brawl=60 --flag route=S:1 --flag speed=0.03 --route-seconds 30 --quit-after 120`, pass configuration with the wrapper, no recording.

| Arm | Runs | Damage per second | Hits per second | Share of seconds with a hit |
|---|---|---|---|---|
| Off | br-off1..5 | 7.75 / 8.65 / 7.18 / 8.68 / 8.55 | 2.80 / 3.03 / 2.74 / 2.83 / 3.17 | .714–.800 |
| Both keys | br-on1..3 | 7.22 / 8.31 / 9.30 | 3.23 / 2.97 / 3.34 | .800–.829 |
| Late apply alone | br-late1..3 | 5.90 / 7.45 / 7.67 | 2.51 / 2.80 / 3.17 | .771–.857 |

What Jev (`brawl.py`) says:
- 3 off vs 3 both: "more aggressive" 0.52. This is the October reading again, but against a thin off spread.
- 5 off vs 3 both: "same" 0.52. The only flagged metric, within-4, is flagged by on-run 1 standing farther away.
- 5 off vs 3 late alone: "less aggressive" 0.55.
- 5 off vs all 6 on: "same" 0.48.

The direction flips with the arm and metric. Draw late changes no simulation input: the render reads a pose copy, and the bones are joined before the next update. So "more aggressive" is not real at this resolution of the rig. A firmer "same" would need many more runs per arm.

## 6. What each key changes for the player

**`zombieLateApply`**
- The state changes, anim events and animator step of zombies with a queued evaluation run at FinishAnimation instead of the end of the postupdate.
- Every game-thread step in between sees such a zombie before this frame's state change, its footsteps, vocal sounds, attack-hit check and thump strikes. Those steps are the world update thread, entity and animal updates, the radio, the population update with zombie reuse, fire, world sounds, `OnTick` and the `Every*` events, ambience, the model manager and the UI update.
- Lua mods: no vanilla Lua event fires from inside the held apply except through the states' anim-event hooks. A Lua read of a zombie's variables or current action state in that window sees the pre-apply value.
- Writes that would collide (a state change, removal, model changes, animation-player access, reuse, any context write) finish the held apply first.

**`zombieDrawLate`**
- Zombies are drawn with the pose and facing of their previous bone update: at most one frame of animation old.
- Position, alpha, outline, lighting and cull are current.

**Multiplayer:** neither key applies; multiplayer takes the stock path.

## 7. Recommendation per key

| Key | Recommendation | Why |
|---|---|---|
| `zombieLateApply` | Keep as an option (off); not useful alone | about +0.05 ms alone; its value is only together with draw late |
| `zombieDrawLate` | Keep as an option (off) | about −0.05 ms alone, about −0.18 ms with late apply; under the bar, invisible in whole runs |
| `devStreamRace`, `devSettleOff` | Keep as dev rigs | they prove the October race reproduces and that 42.23 is free of it |

Neither key is a candidate for default on.

## 8. Open

- A firmer behavioural "same" for late apply needs about 8–10 brawl runs per arm.
- `harness/gtab.py` fails on phase values 2/3 in `pzopt-gtab.out`; `gtabsec.py` reads them correctly.
