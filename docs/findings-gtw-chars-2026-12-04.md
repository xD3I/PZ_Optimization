# The characters' draw submission through recorders (charRecordParallel): profile and oracle, not built (2026-12-04)

Package chars of the game-thread wall pass (candidate 1 of the report "Game thread bottleneck solutions for Zomboid", stage
one). Worktree ~/pzopt-wt/gtw-chars, branch gtw-chars from port-42.23 (babd8c6f), Build 42.23.0-RC1 (1abdfefce2).

## Result

At 5120x2160 (headless gamescope, the pass's standard configuration), an oracle that removes every zombie from the
moving-objects loop (FBORenderCell.renderMovingObjects, the charDrawPrep path) saves 0.15-0.17 ms a frame over the standard
Louisville route and 0.34 ms with the player held inside the horde, against an A/A placebo within ±0.01 ms in the same runs.
The oracle is the most any recorder of that loop could take off the game thread. A recorder keeps on the game thread the
character-pool joins, the ordered shadow adds, the zombies drawn by the stock virtual chain, the texture-creator hoist,
dispatch and the splice, so its net gain would be about half the oracle (~0.08 ms route, ~0.17 ms hold). The decision rule
(build only if the oracle is >= 0.2 ms over the route or >= 0.4 ms in the hold) is not met: charRecordParallel and
devCharRecordCheck were not built.

The character pool's waits (CharDraw.start's wait for the walk task, CharDraw.join) are 0.02-0.04 ms a frame at 5K, under
the 0.1 ms threshold for trying a fix; not built either.

## Oracle

Paired: each "on" run of frames against the mean of its two "off" neighbours; ± = standard error; section
renderMovingObjects of pzopt-gtab.out; script harness/gtabwin.py.

| run | resolution | window | off -> on | paired | A/A placebo (bakePrepParallel, 370 ms) |
|---|---|---|---|---|---|
| gtw-chars-oracle1-5k | 5120x2160 | standard route 0-25 s | 0.149 -> 0.032 ms | -0.152 ± 0.022 (n=25) | -0.009 ± 0.008 (n=15) |
| gtw-chars-oracle2-5k | 5120x2160 | walk 0-25 s (= standard route) | 0.161 -> 0.034 ms | -0.166 ± 0.021 (n=27) | +0.010 ± 0.008 (n=16) |
| gtw-chars-oracle2-5k | 5120x2160 | hold 25-47 s | 0.440 -> 0.121 ms | -0.335 ± 0.017 (n=21) | -0.004 ± 0.021 (n=13) |
| gtw-chars-oracle1 (pilot) | 2400x1350 | standard route | 0.063 -> 0.027 ms | -0.051 ± 0.010 (n=25) | -0.003 ± 0.008 (n=15) |
| gtw-chars-oracle2 (pilot) | 2400x1350 | hold 25-47 s | 0.361 -> 0.176 ms | -0.224 ± 0.017 (n=23) | +0.021 ± 0.034 (n=14) |

devCharDrawSkip alternated every 230 ms, the placebo group every 370 ms, random phase start. The "on" half keeps
0.03 ms (route) / 0.12 ms (hold): the joins, CharDraw.finish releasing the skipped zombies' prepared data, RenderPrep and
the non-zombie objects. Whole-frame game-thread CPU moved more than the section (5K hold -0.81 ± 0.12 ms) because skipping
the zombies also takes their model draws off the render thread, and under the 230 ms alternation that shows as frame
hand-off wait (rt_handoff 0.35 -> 0.00 ms at 5K); a plain run of the same hold waits far less (2400x1350: 0.014 ms). Only the
section deltas are used.

## Per kind (devCharDrawTiming=2, gtw-chars-prof2-5k, 5120x2160, 154 fps)

The level-2 timers cost about 0.1 µs per object at 5K (the moving section reads 0.344 ms over the route timed against 0.149
untimed), so the µs below are inflated; use the counts and the shares. Per frame:

| | route, horde not yet seen (f1800-5399) | horde in view (f7200-8999) |
|---|---|---|
| objects on screen | 1,700-1,770 | 2,060 |
| zombies, flat atlas path | ~1,650, drawing nothing (unseen: alpha 0, 0 entries) | 1,526 (186 draw a sprite, 372 e) |
| zombies, flat model path | 0-80 | 221 (442 e: camera record + model) |
| zombies, stock virtual chain (unbatched, unseen) | 0-65, 0 e | 291, 0 e |
| vehicles / animals | 8-10 / 7-9 | 17 / 4 |
| shadow calls | 1,330-1,660 | 933 |
| joins before the loop | 0-5 µs | 22 µs |

Most of the route-window cost is the ~1,650 on-screen zombies the player does not see, at about 0.08 µs each untimed: tests
that end at the alpha return. Sampler at 250 Hz (prof2-5k route): renderMovingObjects 6.4 % of the game thread
(pzoptRenderOnScreenObject 5.8: own code 3.0, flat zombie path 1.5, renderShadow 0.6, BaseVehicle.render 0.4);
CharDraw.start 0.6 % (ModelInstanceTextureCreator.init 0.4). No Lua or events per character in this pass; the item-updaters
loop calls HandWeapon.render(), which is empty on 42.23.

Pilot at 2400x1350 (gtw-chars-prof2, hold): 866 objects/frame; atlas 346 (113 drawing, 0.27 µs each), model 177 (0.64 µs
each), stock chain 332, shadows 515; joins 71-106 µs/frame.

## Character-pool waits

CharDraw log deltas per 1,800 frames, 5K: walk task 65-113 µs/frame on the worker; walk wait 0-1.1 µs/frame; join wait
0-22 µs/frame (prof2-5k), up to 41 µs/frame in oracle2-5k's last period; the sampler shows no wait under renderMovingObjects
above 0.2 %. Under the 0.1 ms threshold: no fix built. The ~0.1 ms seen at 2400x1350 came from the small window: less
bake / tile work between CharDraw.start and the join.

## Why a recorder stays under the bar (design worked through, not built)

A worker could record the flat zombie paths into a DrawRecorder-style private list (its GL-state cache and next-draw depth
carry fit). What stays on the game thread, and why:

- Shadows: IsoGameCharacter.renderShadow -> FBORenderShadows.addShadow takes an object from an unsynchronised pool and
  appends to one list whose order is the blobs' draw order: record the parameters, add them in stock order at the splice.
- The stock virtual chain (players, animals, vehicles, survivors, fake-dead and hand-model zombies, unbatched unseen model
  zombies): IsoGameCharacter.render writes shared statics; deferred whole.
- checkUpdateModelTextures (creates a ModelInstanceTextureCreator: game-thread work): hoisted for every recorded zombie, as
  CharDraw does for the ones it batches.
- Shared scratch to make per-thread: IsoGameCharacter's static inf, the static lastRendered / lastRenderedRendered (set to
  stock's final values after the splice), TextureDraw.nextZ written directly in renderTextureInsteadOfModel (must go through
  the recorder's depth), DeadBodyAtlas.getBodyTexture (creates and queues a render on a miss: a worker takes a hit, defers a
  miss). CharDraw's prepared / camera tables and slot.renderRefCount++ are per zombie / slot: safe.
- Dispatch, join and splice: ~10-30 µs fixed; ~800 entries a frame with the horde in view at 5K.
- The check would also have to roll back CharDraw's prepared-table takes, the slots' renderRefCount and the shadow pool.

## Where 42.23 differs from the notes

IsoGridSquare.getLightInfo is a plain field read (cacheLightInfo fills it), so the flat path's light reads are plain;
IsoGameCharacter.updateAlpha runs in updateInternal (alpha still during the render).

## Built (dev only, off by default)

| key | what |
|---|---|
| devCharDrawTiming (0/1/2) | the charDrawPrep loop timed per object and kind, entries written, shadow calls, joins, release ("char timing:" in the periodic log); 2 adds sub-timers in the flat zombie path |
| devCharDrawSkip | dev oracle: zombies left out of the loop in the "on" half of devGtAlternateKeys=devCharDrawSkip (not drawn there; never a setting) |

Classes pzopt.CharRecord, pzopt.CharAb (names charNoop / devCharDrawSkip / charRecordParallel on GtAb bit 40 in gtw-chars, bit 42 in the merged tree gtw-integ, one line in
GtAb.parse); hooks in FBORenderCell and IsoZombie (// pzopt:, docs/override-edits.md "Characters draw profile hooks"); test
tests/pzopt/CharAbTest; analysis script harness/gtabwin.py (paired A/B over a time window of pzopt-gtab.out). With the keys
off the pass is unchanged (static final guards).

## Runs

5120x2160 (wrapped in headless gamescope): gtw-chars-oracle2-5k (150 fps, strongMarks 5,710), gtw-chars-oracle1-5k (172 fps,
5,680), gtw-chars-prof2-5k (154 fps, 6,141); all see_all=false, route_complete=1, strongPastBudget=0.
2400x1350 pilot (monitor disconnected): gtw-chars-prof1 (data salvaged from ~/Zomboid after the recorder failure),
gtw-chars-oracle1, gtw-chars-oracle2, gtw-chars-prof2; all strongPastBudget=0. Wrapped runs are compared only with wrapped
runs. No run discarded; the settle-frame check of the Louisville rule was not possible (no recording); bake counters and fps
used instead.

## Open

1. Keeping the unseen zombies (alpha and target 0) out of the loop is exact and the largest part of the route-window cost,
   but bounded by the same oracle (0.15-0.17 ms over the route): under the bar on its own.
2. A recorder would only pay in a scene where the oracle is >= 0.4 ms in a sustained window (more zombies seen at once than
   the Louisville hold).

## Recommendation

charRecordParallel: drop (not built). devCharDrawTiming, devCharDrawSkip: keep as dev keys.
