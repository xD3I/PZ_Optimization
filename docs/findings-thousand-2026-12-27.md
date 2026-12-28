# The finished jobs of the 1,000 fps plan in one build (2026-12-27)

Report of the joining agent; the fps, p99, p99.9 and worst-frame figures were checked by the coordinator against the raw results (they match).

The joined build is ready in ~/pzopt-wt/thousand** (branch `thousand`, nothing committed or installed). On the highway drive it goes from 826 to 1,480 fps, p99 3.0 -> 1.8 ms.

It holds extra-frames (with the finish pass and kept picture), shrink-ground, road-ahead and cheap-effects.
- **Final build:** `build=0`, audit passed, `stale=no`, 267 tests, 0 failed (Mac). Eight tests, including those the Mac skips for FMOD, bindless textures and GLFW, also ran on the desktop: 0 failed.
- **`randWorkerAhead` is on by default now:** Config.java, menu text and docs/override-edits.md changed; the gate for a switched-off category still sets it to false. It needs `randPerWorker`. Every other new key is off by default.
- The runs below were made before that default change. A to D also ran before cheap-effects and the vision cone fix joined; the last best-set drives (th-e1, th-e2) include both.

## Key sets to try
- **Best without Enhancements:** `keepPicture=true extraFrames=true rebakeSettleMs=60 animalPreload=true chunkShrink=true` (`randWorkerAhead` now default). `chunkShrink` is only for memory.
- **Best with the older visual effects:** `keepPicture=true keepEffects=true bakeSkipSame=true`. Add `extraFrames=true` for open roads; in town it gave no more fps and longer slow frames.
- With `grassReal` or `voxelLight` on, `keepEffects` does nothing. The full set is your co-full-* runs; I changed nothing there.

## Speed
Desktop, 5120x2160, uncapped, `overlay:` line, means. Load columns are percent.

**East drive, three valid drives a side, interleaved, same build**

| Step | fps | p99 | p99.9 | worst | jitter | 1 % low | GPU | game thr. | render thr. | VRAM | W |
|---|---|---|---|---|---|---|---|---|---|---|---|
| A nothing on | 826 | 3.0 | 5.6 | 20.5 | 0.6 | 329 | 98 | 63 | 24 | 8.7 GB | 377 |
| B kept picture + extra frames | 1,453 | 2.2 | 4.5 | 17.5 | 0.5 | 459 | 91 | 63 | 37 | 8.9 | 333 |
| C = B + half-size pictures | 1,462 | 2.2 | 4.4 | 16.8 | 0.5 | 460 | 90 | 62 | 38 | 7.6 | 331 |
| D = C + road ahead | 1,480 | 1.8 | 3.6 | 15.7 | 0.5 | 553 | 91 | 63 | 37 | 7.6 | 333 |

- **C brings no speed over B**, only 1.3 GB less graphics memory.
- **D brings little fps but a real gain in slow frames.** I did not measure road ahead without the half-size pictures.
- The final build with cheap-effects joined, D's keys, two drives: 1,463 and 1,474 fps, p99 1.9 / 1.8. No slower beyond the spread.

**A against D's keys, two runs a side (Louisville one)**

| Scene | fps | p99 | p99.9 | worst | jitter | 1 % low | GPU | game thr. | render thr. | VRAM | W |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Town | 698 -> 1,062 | 5.9 -> 4.4 | 10.8 -> 8.5 | 38 -> 20 | 0.5 -> 0.4 | 171 -> 228 | 95 -> 87 | 80 -> 80 | 32 -> 43 | 10.4 -> 7.6 GB | 341 -> 300 |
| Spin | 498 -> 633 | 5.8 -> 5.0 | 12.1 -> 7.9 | 35 -> 27 | 0.5 -> 0.4 | 175 -> 201 | 96 -> 88 | 84 -> 87 | 45 -> 57 | 9.2 -> 7.0 | 323 -> 290 |
| Zoom cycle | 705 -> 1,032 | 5.9 -> 4.6 | 13.7 -> 9.0 | 41 -> 28 | 0.7 -> 0.6 | 171 -> 218 | 92 -> 86 | 80 -> 66 | 28 -> 34 | 9.1 -> 7.6 | 326 -> 320 |
| Louisville | 215 -> 267 | 14.5 -> 13.0 | 26.3 -> 27.4 | 43 -> 55 | 1.1 -> 1.5 | 69 -> 77 | 51 -> 45 | 97 -> 98 | 37 -> 38 | 10.9 -> 8.5 | 260 -> 230 |

Louisville is limited by the game thread, and its slowest frames did not improve. Both recordings are clean, with about 5,900 strong marks and none past the budget.

**The older visual effects** (`all.ini`, 38 settings)
- It contains: ambient occlusion, per-pixel light, sun / cloud shadows, relief, reflections, mirrors, car glass and occupants, god rays, sway, sharp sprite filter, wet blood, colour grading, darkness floor, zombie outlines, torch light source.
- It lacks: real trees and plants, rendered grass, liquid blood / rain, hair, voxel light, torch shadows, ripples, ground settings, tracks, ragdolls.

| Scene | fps | p99 | p99.9 | worst | jitter | 1 % low | GPU | game thr. | render thr. | VRAM | W |
|---|---|---|---|---|---|---|---|---|---|---|---|
| Highway, off (3 runs) | 349 | 7.6 | 13.3 | 21.5 | 1.1 | 132 | 99 | 64 | 63 | 10.3 GB | 372 |
| Highway, B + `keepEffects` + `bakeSkipSame` (3) | 730 | 6.2 | 10.2 | 20.6 | 0.7 | 162 | 94 | 73 | 62 | 10.4 | 328 |
| Town, off (2) | 323 | 12.9 | 17.9 | 43 | 0.9 | 78 | 92 | 75 | 65 | 12.1 | 317 |
| Town, same keys (2) | 424 | 15.9 | 21.9 | 45 | 0.8 | 64 | 76 | 86 | 52 | 12.0 | 298 |
| Town, same keys without `extraFrames` (2) | 426 | 12.9 | 18.5 | 42 | 0.8 | 78 | 82 | 89 | 50 | 12.3 | 292 |

Both town runs with `extraFrames` and one without had other work beside them (CPU 39-46 % against 28 %), so the size of that p99 difference is uncertain.

## What I changed where the jobs meet
Details in the last section of docs/override-edits.md.
- **Vision cone edge jumped from frame to frame** with `extraFrames` (found in a still capture): the cone's easing was undone at every spread step, so it never arrived. Fixed in `LightingJNI.calculateVisionCone` and `SimCap`: 8 different pictures in 25 frames before, 1 after. `simRateHz` alone goes through the same code; without either key nothing changes.
- A finished picture halved by `chunkShrink` now tells the kept picture that it changed.
- Trees from a neighbour chunk held by `rebakeSettleMs` may wait for the zoom plan, and `bakeSkipSame` recognises their flag.
- A pooled texture set given back to a chunk drops its `bakeSkipSame` record. Without that an old picture could have been taken for the right one; I never saw it happen.
- `roofHideDebounceFrames` and `bakeLevelChangeFrames` count game steps, not drawn frames.
- Dev rig: a negative `devKeepDump` writes out the frames in which a patch was found.

## Picture
- **Without Enhancements, D's keys:** kept against fully redrawn in the same frame. East, town, spin, night: no patch in 12,850 compared frames, at most 0.0006 % of the pixels more than 8 steps off. Storm: one small patch in 1,300.
- **Zooming:** one frame differed in three of the four checks with D's keys (18,450 frames compared). In the one I wrote out: scattered texels, up to 3 steps, no hole. The other two were at most 8 steps off.
- **Half-size against full pictures:** 0.42 % of the pixels more than 8 steps off in town (0.36 % alone).
- **With the older effects:** up to 7.0 % of the pixels above 8 steps on the wooded highway, 3.2 % in a storm, 0.2 % at night, in line with cheap-effects alone. In a still comparison at one spot the differences were tree crowns and one-pixel edges, no brightness patch.
- **`bakeSkipSame`:** 1,960 skipped redraws made after all. Depth never differed; colour did in 288 of them, in 1-5 pixels in the cases I read.
- **Recordings looked at (sampled frames):** highway (best set) and town (older effects). No seams, holes or late chunks, car steady. Enclosed black area on the highway is 0.85 % with and without the keys.
- Recordings run on after the game closes and show the desktop with other sessions' text. Do not publish them untrimmed.

## What falls back
- `chunkShrink` switches itself off with the older effects on (0 small pictures) and harms nothing.
- `keepEffects` goes back to the usual composite with HDR, upscaling, voxel light, 3D grass, reflections with water or puddles in sight, two players, macOS.
- `extraFrames` is off in split screen.

## Known, not fixed
- A strong light change in the same game step as a redraw can show up to 250 ms late (read in the code, not seen).
- The kept picture moves the camera in whole pixels; that still needs the maintainer's eye.

## Not checked
AMD, Intel, Windows, laptops, macOS in the game, multiplayer, split screen, leaving a world and loading another, basements, each key alone in this build, the complete Enhancement set (yours), why `extraFrames` lengthens slow frames in town with effects.

## Next
1. Maintainer tries both key sets, looking at the whole-pixel camera and 240 game updates a second.
2. `keepEffects` for rendered grass and voxel light, as its own job.
3. Slow frames in town and Louisville: the game thread is the limit there.
4. One run that leaves a world and loads another, before any of these keys becomes a default.

## Text for docs/findings-thousand-2026-12-27.md
> **The finished jobs together (2026-12-27).** Desktop, RTX 4090, 5120x2160, uncapped, no Enhancements. East drive at 120 km/h, three drives a side: 826 -> 1,480 fps, p99 3.0 -> 1.8 ms, p99.9 5.6 -> 3.6, 1 % low 329 -> 553, 377 -> 333 W. Town 698 -> 1,062, spin 498 -> 633, zoom cycle 705 -> 1,032 (two a side), Louisville 215 -> 267 fps (one a side).
> **What each brings.** Kept picture + extra frames: nearly all of the fps (1,453). Half-size pictures on top: no speed, 1.3 GB less graphics memory. Road ahead on top: p99 2.2 -> 1.8 ms, 1 % low 460 -> 553.
> **With the older visual effects** (38 settings, without real trees, rendered grass, voxel light and liquids): highway 349 -> 730 fps, p99 7.6 -> 6.2 ms. Town 323 -> 426 fps without extra frames at the same p99 (12.9 ms); with them no more fps and p99 14-17 ms, measured partly beside other work.
> **Found in the join.** With extra frames the vision cone never finished easing and its edge jumped between frames, because every step is spread over two frames and the cone's value was put back each time. It now eases in frames with a step and holds between them.
> **Picture.** Kept against full: no patch in 12,850 frames (east, town, spin, night), one small one in a storm, single frames with faint scattered texels while zooming.
> **Runs.** `th-a* th-b* th-c* th-d*` (steps), `th-t* th-s* th-z* th-l*` (scenes; `th-z-*` are checks), `th-e*` (final build), `th-f*` (older effects), `th-chk-* th2-* th3-*` (picture), `th-cone-*`, `th-half`, `th-rec*`.
