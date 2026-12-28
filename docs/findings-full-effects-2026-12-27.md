# Kept picture with every visual setting on: hand-back

With every visual setting except voxel light on, the 120 km/h highway drive goes from 311 to 659 fps. p99 improves from 7.7 to 5.7 ms, and card power falls from 312 to 245 W. The town drive doubles as well. The storm does not (167 to 204 fps), because the kept picture is never used there.

- Tree: `~/pzopt-wt/full-effects`. Nothing is committed, pushed or installed outside queue jobs.
- Last build is fe-b20: `build=0`, `stale=no`, 267 tests, 0 failed.
- All new keys are off by default. Each has a menu row, a category gate and an entry in `docs/override-edits.md`.

## For the maintainer to look at
`~/pzopt-wt/full-effects/harness/runs/fe-side-by-side.mp4` (27 s, AV1 HDR). Left is the released composite, right is the kept picture, from the same frames. It covers day, strong wind, walking, night with torch, night drive with headlights, and day at zoom 2.5.

## Numbers
Desktop, uncapped, vrr off, no GPU sections. "Off" is today's keys. "New" is keepPicture, extraFrames, keepEffects, bakeSkipSame, the new keys and `simRateHz=60`. The off side does not have the 60 steps.

| Scene | fps | p99 ms | p99.9 ms | worst ms | GPU % | game thread % |
|---|---|---|---|---|---|---|
| highway full-nv, off | 314 / 309 / 312 | 7.6 / 7.9 / 7.6 | 12.3 / 12.9 / 13.8 | 20 / 24 / 28 | 97 | 87-88 |
| highway full-nv, new without `keepHold` | 596 / 623 / 618 | 6.2 / 5.5 / 5.8 | 10.8 / 9.3 / 9.7 | 21 / 17 / 18 | 92-94 | 70-71 |
| highway full-nv, new | 662 / 651 / 663 | 5.7 / 5.8 / 5.7 | 9.6 / 9.6 / 9.4 | 19 / 24 / 26 | 92 | 71-72 |
| highway own-nv, off | 324 / 327 / 325 | 8.0 / 7.7 / 7.8 | 12.9 / 12.5 / 12.1 | 23 / 21 / 25 | 97 | 81-82 |
| highway own-nv, new | 640 / 633 / 632 | 6.5 / 6.5 / 6.5 | 10.1 / 10.5 / 10.1 | 22 / 21 / 22 | 88 | 72-73 |
| town full-nv, off | 239 / 250 | 15.4 / 15.3 | 22.4 / 22.3 | 48 / 34 | 90-91 | 88-90 |
| town full-nv, new | 470 / 476 | 13.0 / 12.8 | 20.5 / 18.9 | 33 / 30 | 88-89 | 86-87 |
| storm full-nv, off | 168 / 167 | 15.3 / 14.9 | 23.4 / 24.5 | 389 / 51 | 85-87 | 95-97 |
| storm full-nv, new | 204 / 205 | 13.1 / 12.7 | 23.0 / 23.1 | 59 / 41 | 89-90 | 93-94 |

- **All optimizations preset** (`allopt-full.ini`, voxel light and stand-ins off, new keys on): 607 and 605 fps, p99 6.6 / 6.5.
- **The 240 steps extraFrames takes by itself:** 629 fps, p99 6.0 (one run).
- **No Enhancements, only the four keys:** 1,462 fps, p99 2.3 (one run). The joined build had 1,463 / 1,474 fps at p99 1.9 / 1.8, so fps is kept and p99 is slightly higher.
- **Thrown out for outside CPU load:** fe-f-off3 (223 fps), fe-h-on1 (512), fe-i-off (558), fe-r-on1 (610), fe-t-new2 (323), fe-t-new3 (409).
- **Kept despite load:** fe-s-off2 had 38 % CPU but reads the same as its pair.

## What was built
Leave-one-out on the highway, one run each, against 659 fps with everything:

| Key | What it does | fps without it |
|---|---|---|
| `plantHold` | The game goes through the 3D plants 60 times a second; frames between draw the same list. `plantLayer` needs it, so this run lacks both | 441 (game thread at 98 %) |
| `plantLayer` | The held plants are drawn once into a picture, then moved by whole pixels | 559 |
| `keepHold` | The kept picture's last full-screen pass (sway, clouds, haze) runs 120 times a second. Uncovered strips and changed places are redone every frame | 612 (three runs) |
| `visConeMemory` | Remembered places drawn from the cheap vision-cone tiles | 627 |
| `screenLeanGraded` | The last screen pass with colour grading reads the world once and takes the clouds | 635 |
| `swayOneTarget` (from gl-m2) | Fewer target switches while ground is baked, about 5-7 us a bake | not run alone |

Without a key of their own:
- The kept picture now works with rendered grass and with `lodImpostors`.
- `bakeSkipSame` also recognises unchanged ground, grass and tracks. Bakes on the drive went from about 34,800 to 18,551.

## Grass: my solution against SwayCopy
- **The kept picture won on the highway.** Composite GPU time is 524 us a frame, against about 970 for SwayCopy with its passes and 1,460 for the released way.
- **Frame rates of that comparison** were 319 / 245 / 268, but CPU load was 47-52 %, so I decided on GPU time.
- **Standing on a lawn at zoom 1 they are equal** (922 against 911 fps).
- **Taken from gl-m2:** only `swayOneTarget`. SwayCopy, ChunkTrim, DepthHandle and bakeBlend are not in; I did not measure the last three beside the kept picture.
- `ticks.py` was not run, because SwayCopy is not used. My film check measures the same thing: the lawn rests and jumps as often in both pictures.

## Is it today's picture?
It looks the same in every pair I viewed, but it is not pixel-identical. Single blades land about a pixel apart. The table compares a 640x720 crop of the same frame over 240 pairs. Nearly all crop pixels are lit, so the lit share equals the total.

| Scene | over 8 steps | brightness | sharpness | frame-to-frame change |
|---|---|---|---|---|
| day, zoom 1 | 9.0 % | 0.997 | 1.04 | 1.03 |
| strong wind, zoom 1 | 10.9 % | 0.996 | 1.05 | 1.04 |
| walking, zoom 1 | 6.4 % | 0.999 | 1.02 | 1.01 |
| night with torch, zoom 1 | 12.9 % | 0.992 | 0.99 | 1.16 |
| night with torch, zoom 2.5 | 3.5 % | 0.999 | **0.95** | **0.82** |
| day, zoom 2.5 | 9.8 % | 0.999 | **0.95** | **0.82** |
| night drive, headlights | 0.9 % | 1.000 | 0.97 | 0.99 |
| zoom steps | 1.8 % | 1.000 | 1.00 | 1.01 |
| highway woods, strong wind | 3.8 % | 1.000 | 0.98 | 0.99 |

- **Visible difference:** standing at zoom 2.5 the lawn is about 5 % softer and shimmers about 18 % less.
- **`visConeMemory`:** old against new differs no more than two frames of the same way.
- **`screenLeanGraded`:** about 5 % of pixels differ, by 1-2 steps at most.
- **`plantLayer`:** at most 0.005 % of plant pixels differ by more than 8 steps.
- **`bakeSkipSame`:** most skipped bakes would have differed in 1-36 of a million pixels, with equal depth. In the first check 3 of 40 differed in 1,583-4,240 pixels, and I did not find out why. A later check of 76 had none over 100.
- **`keepHold`:** seen in use while walking, on the headlight drive and at day zoom 2.5, at 60 instead of 120 a second (the harder case). It was not in use in the wind pair, because the check itself is too slow.

## Decisions
- **`lodImpostors` stays in ALL_SKIP.** With the kept picture it gives 592 / 609 fps, against 596 / 623 / 618 without. The comment and the edit log now give these numbers.
- **The other new switches join "All optimizations" by themselves.**
- **`rebakeSettleMs=60` with `animalPreload`** brought nothing here (650 fps).

## What still falls back
- **Rain with puddles or water in sight, with reflections on.** The reflections are written during the full composite, so the storm never uses the kept picture. Its gain comes from the other keys and the 60 steps.
- Voxel light (as agreed), HDR, upscaling, two players, relief lit in the composite, `pplEaseMs`, macOS.

## The wall now
- **Highway:** the card, at 92 %. The slowest 1 % are bursts of chunk bakes in the game step.
- **Storm:** the game thread, at 93-94 %. Translucent tiles take 20 % and chunk bakes 14 %.

## Not checked
- Pictures: standing at zoom 0.5, walking at zoom 2.5, the storm.
- Laptops, Mac, Windows, AMD.
- The two tree faults handled in `tree-faults`.

## For the final join
- **KeepPicture, two lines:**
  - `attach` allows `Lod.UNDER`, so stand-ins work.
  - `KeepFx.resolve(...)` became `KeepHold.resolve(...)`, with `full`, the changed rectangles, the target and the size.
- **KeepFx:**
  - `now()` allows rendered grass and stand-ins.
  - The resolve shader moves the lawn as the released code does, including the trail tint, so it has one more sampler (8 units).
  - `resolve` takes an optional rectangle list; null means the whole screen.
- **KeepCheck:** three lines for the film rig. **GlModern:** unchanged; I did not touch the alpha-test fault.
- **New files:** `KeepHold.java`, `PlantLayer.java`, `KeepFilm.java`. KeepHold and PlantLayer call OpenGL 4.5 directly, so they need a guard or a port beside the GL 3.3 `KeepDraw`. Both use `KeepPicture.COPY_VERT`; KeepFx also calls `KeepPicture.scissorBack`.
- **Game classes changed against `thousand`:** `IsoChunk`, `FBORenderCell`, `IsoObject`, `IsoTree`.

## Next
1. Write the reflections from the finished picture instead of the composite, so rain can use the kept picture. Surfaces hidden behind others would then no longer be reflected, so it needs its own picture check.
2. Spread the game-step bursts, which set p99.

## Findings text (for `docs/findings-full-effects-2026-12-27.md`)
> **Kept picture with every Enhancement but voxel light and HDR.** RTX 4090, 5120x2160, uncapped, 120 km/h highway, three drives a side: 311 -> 659 fps, p99 7.7 -> 5.7 ms, p99.9 13.0 -> 9.5, card 312 -> 245 W. The maintainer's settings without voxel light 325 -> 635, town 244 -> 473 (two a side), storm 167 -> 204 (two a side; kept picture not used). No Enhancements: 1,462 fps, unchanged.
> **What brings it.** Rendered grass moved in the kept picture's last pass (composite 1,460 -> 524 us; SwayCopy about 970). 3D plants gone through 60 times a second (`plantHold`) and shown as a picture (`plantLayer`): 441 fps without both, 559 without the picture. Last pass held at 120 a second (`keepHold`): 612 -> 659. Remembered places from tiles (`visConeMemory`) about +31 fps, lean graded screen pass (`screenLeanGraded`) about +24 (one run each).
> **Picture.** The same by eye; blades differ by about a pixel (1-13 % of lit pixels over 8 steps); at zoom 2.5 the standing lawn is 5 % softer and 18 % calmer.
> **Falls back.** Reflections with water or puddles in sight, voxel light, HDR, upscaling, two players, macOS.
> **Rigs.** `harness/finish/full.sh`, `keepfilm.py`, `keepfilm.sh`; `devKeepFilm`, `devKeepHoldHz`, `devPlantLayerCheck`, `devKeepWithout`; `devVisConeAlternate` / `devFinishAlternate` = 20 with `harness/vispoly/parity.py` (at 1 the capture only ever saw one side).

My raw captures are deleted. The run folders (`harness/runs/fe-*`, 745 MB) are kept for your check. My batch runner has ended, and I have no queue job left.
