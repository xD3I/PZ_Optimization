# The joined build (2026-12-27)

Tree `final`: thousand, handheld-mac, tree-faults, full-effects, puddle-edges, master 7aa92c3e and bcc61e10, plus the step-aside rule and the torch fix below. Written by the join agent, figures checked against the raw results by the coordinator.

## Numbers of the finished build (desktop 5120x2160, uncapped; fps / p99 ms)
- East drive, best keys: 1,524 / 1.8, 1,540 / 1.8 (before the puddle merge 1,528 and 1,523; before full-effects 1,534 / 1,533 / 1,539).
- Highway, full-nv.ini + all new keys + simRateHz=60: 655 / 5.4, 658 / 5.2 (full-effects tree the same day 653 / 5.7).
- Walk at zoom 0.5, full-nv.ini: 897 / 3.3, 911 / 3.2; without the new keys 610 / 3.1, 611 / 3.1. Zoom 1: 686 / 3.9 against 442 / 4.6.
- Louisville, best keys + simRateHz=60: 514 / 7.6; with calmZombies 573 / 7.0 (CPU 38 and 46 %). With a film or motion log: calm 616, 643, 627, not calm 523. The 293 / 302 of the first part were without simRateHz=60: do not compare.
- Flip, all effects: east drive 56.9 against 39.9 (before the puddle merge 52.1 against 37.1), standing with a torch 311 against 133.

Thrown out: fin-z-best1 (Java compile beside it), fin-z-hw1 (438, CPU 52 %), fin-z-bestt (cut short by the building exception).

## A lit torch made the kept picture useless close up
`PixelLight.keepLight` put the frame's number into the mark of every texture a torch with a shadow reaches, so all of them counted as changed in every frame: the full-effects tree read 329 fps in the walk at zoom 0.5 against 564 without its keys. With `pplShadowMode=map` the mark now takes `TorchShadowMap.builds`, which only moves when the torch, a caster or its texture does. The step-aside rule alone gave 652, with this 897-911. The bench player carries a lit torch, by day too: `--flag torch=off` leaves it out.

## No darkening out of sight with the "All optimizations" preset (found before the release)
The preset switches `exactFramebuffers` on (an older key, off by default, nobody else does). The vision cone's pass scales by the world buffer's size while its depth texture is still rounded up to a power of two, so it read the depth of a shadow in the wrong place; with `memoryTint` everything out of sight looked like in sight. `ExactFbo.visionSize` gives the pass the rounded size. Films of the walk, night storm, U-turn, Louisville and the horde fight, whole preset with every visual setting against the visual settings alone: the same picture again; the walk without visual settings too. Runs `co-l-*` have the fault, `co-r-*` the fix. None of the jobs' own runs had the key on.

## The last run (release build, 27 December evening)
120 km/h east drive, RTX 4090, 5120x2160, uncapped, no upscaling, three drives a side (`co-rl-*`), route mean fps / p99 ms:

| | defaults | "All optimizations" (60 Hz simulation included) |
|---|---|---|
| no Enhancements | 848, 826, 858 / 3.0, 2.9, 3.0 | 1,512, 1,511, 1,512 / 2.1, 2.1, 2.1 |
| every Enhancement but voxel light, HDR, upscaling | 314, 302, 317 / 7.0, 7.9, 6.8 | 664, 622, 666 / 4.9, 5.2, 4.8 |

Without Enhancements the GPU is at 75 %: the frames themselves are the limit, not the picture. Clips for the Discord post: `harness/efficiency-anim.py drive120-no-enhancements drive120-with-enhancements --size 630`.

## How the parts meet
- Step-aside rule and keepHold: an aside frame returns before `KeepHold.resolve`; the return starts the picture whole, which renews keepHold's. Forced changes every 23 frames: at most 0.16 of 255 in mean brightness.
- KeepHold and PlantLayer call OpenGL 4.5: off under `CoreGl.active` (macOS), KeepHold also without OpenGL45. `keepEffects` never runs on macOS.
- `bakeSkipSame` and never-seen squares: a change of the lit corners comes with DIRTY_FIRST_SIGHT, which is not in `BakeSame.ALLOWED`, so that bake always runs. Storm walk: 325 skipped bakes against fresh ones, 4 with 1,180-5,195 different pixels; the two looked at were litter whose texture filter had changed since.

## Checks
272 tests, 1 failed on timing (`WorkerNowTest`: the workers finished before the game thread got a job, 2 failures in about 120 recorded runs; passed in a rerun of 8 tests on the desktop), audit 0 mismatches. Pictures right with every new key on the desktop, the flip (Mesa) and the Mac. Stills: `harness/runs/final-stills/`.

## Open
- Windows, AMD on Windows, split screen, multiplayer; the Dell since full-effects.
- Even motion of visible zombies with calmZombies and extraFrames.
- "building is null" in `RandomizedBuildingBase.ChunkLoaded`, rare, older than this work (also in a run of 24 December): the game drops to the menu.
- The All optimizations preset sets calmZombies (from bcc61e10), a behaviour change.
- Litter can stay slightly blurred after a skipped bake (`bakeSkipSame`).

## The first part of the join (before full-effects and puddle-edges)

`final` = `thousand` + the handheld / Mac work + the tree fixes + master bcc61e10. Uncommitted, HEAD 502838ca. Written by the join agent, saved by the coordinator.

### Speed (fps / p99 ms / CPU load)

| Scene | final | compared with |
|---|---|---|
| Desktop, 120 km/h east drive, best keys (before bcc61e10) | 1,534 / 1.8 / 22 %, 1,533 / 1.8, 1,539 / 1.8 | thousand 1,487 / 1.8, 1,482 / 1.8, 1,459 / 1.9 |
| Desktop, highway, older effects | 713, 674, 707, 705, 721, 715 (CPU 26, 31, 27, 28, 24, 25 %); 718 before the rule | thousand 715, 714, 736, 731 (28, 31, 23, 24 %) |
| Desktop, Louisville (before bcc61e10) | 293 / 11.4, 302 / 11.2 | thousand 253 / 13.3, 280 / 12.1 |
| Flip 15 W, east drive, best keys (first part of the join) | 562 / 8.0, 566 / 7.7 | keys off 275 / 10.1, 267 / 11.0; keepPicture alone 440 |
| Flip, east drive, all effects | 63.0, 65.1 | keepEffects off 50.4, 46.4 |
| Mac, east drive, one drive each | 246 / 10.5 | off 181 / 11.3; keepPicture alone 240 |

Thrown out for outside load: fin-ab-n1 1,415, fin-ab-t4 1,372. The highway is 1-2 % lower in the quiet drives; cause not found, not settled as real. Louisville: two pairs, too few to claim.
Dell, no partner drives: 35.8 fps with the best keys; with all effects 10 fps, `keepEffects` switches itself off there.

### Black picture on Mesa
`keepEffects` copied its light with glCopyImageSubData. The world texture has the unsized format GL_RGBA; Mesa refuses that copy (0x502), so the picture stayed black while the frame rate looked good (77.6 and 79.7 fps, both invalid). `KeepFx` now tries one texel, asks for the error and falls back to a framebuffer blit. Look at the picture before believing a gain.

### Stepping aside (`keepEffects` only)
`KeepPicture` averages over ~32 frames the share of the window that `plan()` wants redrawn: above 80 % the usual composite, back after a second under 60 %, at most one change a second. Flip, windy forest, zoom 1: 91.8 / 92.5 fps, 91.8 / 90.2 without `keepEffects`, 82.8 / 91.8 with the rule off. The loss it guards against was not significant within one walk (0.4 +- 1.3 ms). The change-over does not show (standing in wind 0.8 % of the pixels move > 8 steps at a change, 0.5 % otherwise).

### Checks
271 tests 0 failed, audit 16,495 methods 0 mismatches (only a dev switch added after). Before the rule and bcc61e10: best keys 0 differing patches on desktop, flip, Mac, Dell; with effects 0.05-0.08 % of the pixels > 8 steps on the drive, same as `thousand`; strong wind 1-2.5 %, outlines of swaying trees, by design.

