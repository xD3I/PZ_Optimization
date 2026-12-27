# Report: kept picture on the Mac, the AMD handheld and the older NVIDIA laptop

**Result:** `keepPicture` now runs on all three machines. It gives +72 % fps on the flip and about +29 % on the Mac, and nothing on the Dell. It stays off by default. One picture fault, seen once on the desktop, is unexplained; I added a safety net that limits how long such a fault can last.

Work is in `~/pzopt-wt/handheld-mac` (branch `handheld-mac`), uncommitted, nothing pushed. The final build and full test suite pass: 264 tests, 0 failed, bytecode audit 0 mismatches.

## What was built
- **One drawing form for every machine.** `src/pzopt/pzopt/KeepDraw.java` uses plain GL 3.3. It replaces the GL 4.5 form, because it was as fast or faster on the 4090 (1,204-1,226 against 1,139-1,179 fps).
- **Fallback.** On any GL error the frame's state is put back and the full composite is used for the rest of the session. I forced an error on the Mac and the desktop: both carried on, at 191 and 863 fps. Not forced on the flip or the Dell.
- **Safety net (`devKeepRefresh`, 240).** Every 16th frame a band of the picture is redrawn whatever is known about it, so a wrong spot lasts at most 240 frames. A thin band every frame cost the Mac 6 %; every 16th frame costs nothing measurable there (232 and 235 against 233 fps).
- **State fix, which also touches the released `compositeMdi`.** After the composite the alpha test could be left at ALWAYS, so invisible sprite pixels wrote depth. `GlModern.restoreState` fixes it.
- **Keys.** Public: `keepPicture`. Development only: `devKeepRefresh`, `devKeepGuardPx`, `devKeepFail`, `devKeepPlain`, `devKeepModes`, `devKeepModeMs`, `devKeepCheck`, `devKeepAlternate`, `devKeepProbe`.
- `KeepPictureTest` runs the bookkeeping over 48,000 made-up frames against a full redraw. The menu text and `docs/override-edits.md` are updated.

## Numbers (120 km/h drive, uncapped, interleaved)
All flip figures here are at **15 W, power-saver**, taken after the shutdown.

| Machine | | fps | p99 ms | p99.9 ms | worst ms | game thread | GPU |
|---|---|---|---|---|---|---|---|
| Flip, 890M, 1920x1080 | on | 437 / 444 / 447 | 8.5 / 8.6 / 8.4 | 22.0 / 19.5 / 19.6 | 41 / 75 / 40 | 93 % | 59 % |
| | off | 253 / 247 / 272 | 11.6 / 12.0 / 10.7 | 31.5 / 33.8 / 30.0 | 43 / 115 / 42 | 79 % | 84 % |
| Mac, M1 Pro, 1920x1200 | on | 234 / 231 / 237 | 10.9 / 11.1 / 10.8 | 18.2 / 18.3 / 17.9 | 50 / 51 / 64 | 66 % | 71 % |
| | off | 182 / 184 / 181 | 11.4 / 11.2 / 11.0 | 23.3 / 19.0 / 17.5 | 41 / 41 / 49 | 59 % | 72 % |
| Dell, GTX 960M | on | 31.6 / 37.2 / 36.1 / 36.8 | 72 / 52 / 55 / 61 | 159 / 74 / 79 / 98 | 184 / 78 / 87 / 136 | 91 % | 28 % |
| | off | 36.9 / 36.8 / 36.8 / 35.0 | 52 / 55 / 53 / 60 | 75 / 79 / 78 / 93 | 88 / 84 / 88 / 322 | 91 % | 31 % |

- **Builds:** these rows predate the final band. The final build gives 434 and 452 fps on the flip and 232 and 235 on the Mac. The Dell's fourth pair used the thin band every frame.
- **Dell:** the game thread is the limit, so there is nothing to gain. Its first "on" drive had the CPU at 98 %, cause unknown.
- **Flip before the limit** (balanced, about 40 W): one pair only, 667 against 382 fps. Do not compare it with the table.
- **Flip at a 120 fps cap:** no saving I can prove. Driving 12.5 against 12.7 W (difference 0.2 ± 1.1 W), standing 10.7 against 11.3 W (0.3 ± 1.5 W). GPU load falls from 31 to 25 % and from 25 to 15 %, but the GPU already sits at its lowest clock. The brief's 26 to 18 W was not reproduced.
- **Mac at a 120 fps cap:** GPU power 2.82 to 1.77 W driving, 2.02 to 1.50 W standing. Whole-machine power was too noisy to tell.
- **`cloudFlatten` + `screenLean`:** no gain on the flip in separate drives (435 and 454 fps with, 434 and 452 without). An alternating run suggested 0.7 ms, but its switching disturbed it. No gain on the Mac. Not measured on the Dell, whose GPU is at 30 %.

## How close the picture is (kept against a full redraw, same frame)
- **Flip:** drive 900, night 450, storm 300 and zoom 600 frames, all bit-identical.
- **Mac:** night, storm, zoom and town walk: no patch in the current form, at most 1 colour step. An early form had one patch (1,519 px, one frame) in a night run.
- **Dell:** drive, storm and night bit-identical. Zoom had **one patch in 100 frames** (1,952 px, colour only) in the first second after the world appeared, gone at the next check. 250 more zoom frames did not show it.
- **Desktop:** drive, spin, night and zoom have no patch, at most 2 colour steps.

## Failures and open points
1. **Unexplained storm fault, desktop.** One event: about 17,500 px with wrong depth, visible in 104 checked frames until the textures were re-baked. It did not return in 24,900 more storm frames. I suspected the alpha test; forcing that state gave at most 20 px per tile against 1,231, so **that is not the cause**. The bookkeeping test passes too. The band limits the fault; it does not explain it.
2. **My builds ran on the flip during your hold.** `hm-t2` (167 s), `hm-t3` (171 s) and `hm-t4` (25 s) ran there between 11:35 and 12:10, because the queue also sends builds to the flip. I then pinned builds to the Mac. My flip runs restarted at 12:16, at 75 % battery; it stayed at 90 % on mains afterwards, and I did not touch the profile or the limit.
3. **Shutdown leftovers.** `hm-p-off2` also left the flip's `framecap.ini` changed. I did not edit it. No `.pzopt-orig` file was left in the user folder at 13:57.
4. Failed or refused: `hm-h-mlou`, `hm-j-mst1` and `hm-j-mst2` (bad launch arguments, repeated), `hm-p-off2` (shutdown), `hm-p-ws-on1` and `hm-p-ws-off1` (never started), and a few builds, all fixed.

**Not checked:** the final band build's picture on the desktop (queue full, withdrawn) and on the flip; flip standing still; Windows; Intel; mods; snow; motion by eye. By code only: split screen, HDR, upscaling, ambient occlusion, sun shadows, relief, per-pixel light, reflections, swaying foliage, god rays and sprite filtering all fall back to the full composite.

## Next
- Watch the Mac and the flip by eye: the camera now moves in whole pixels.
- Repeat the flip's cap runs at its normal power setting if the battery-life claim matters.
- If the storm fault returns, run with `devKeepRefresh=0 devKeepCheck=6`; the log then names the texture.
- **`chunkShrink` for these machines: not worth it for speed.** The composite is nearly free once the picture is kept, the Dell is limited by its game thread, and `chunkShrink` is off without GL 4.5, so off on the Mac. What remains is its memory saving (2.7 GB on the 4090), which could matter on the flip's shared memory. It conflicts with `keepPicture` in six files. I did not test it on AMD.

## Text for the findings document

> # Kept picture on the Mac, the AMD handheld and the older NVIDIA laptop (2026-12-27)
>
> `keepPicture` (off by default) keeps the composed ground from frame to frame and redraws only uncovered edges and changed chunk textures. It now has one GL 3.3 drawing form (`pzopt.KeepDraw`) for every machine, macOS included.
>
> **Speed, 120 km/h drive, uncapped, three interleaved drives a side.** Radeon 890M at 1920x1080, held to 15 W in power-saver: 257 to 442 fps, p99 11.4 to 8.5 ms, p99.9 31.8 to 20.4 ms, GPU load 84 to 59 %. M1 Pro at 1920x1200: 182 to 234 fps, slowest frames unchanged. GTX 960M: about 36.5 fps on both sides; the game thread is at 91 % and the GPU at 30 %.
>
> **Power at a 120 fps cap.** Flip at 15 W, power-saver: no provable saving (driving 12.5 against 12.7 W, standing 10.7 against 11.3 W); the GPU is at its lowest clock either way. M1 Pro: GPU power 2.82 to 1.77 W driving, 2.02 to 1.50 W standing.
>
> **`cloudFlatten` + `screenLean`** add nothing on the flip or the Mac.
>
> **Picture.** `devKeepCheck` compares the kept picture with a full redraw of the same frame. Flip: 2,250 frames bit-identical. Mac: at most 1 colour step. Desktop: at most 2. Single pixels can differ where a sample falls exactly between two texels (seen at zoom 1.75).
>
> **Open.** One storm event on the 4090: about 17,500 pixels with wrong depth until the textures were re-baked; not seen again in 24,900 storm frames. Ruled out: the strip and rectangle bookkeeping (48,000 made-up frames) and the alpha-test state (forced: at most 20 pixels per tile against 1,231). Single-frame patches: one on the Mac (early form) and one on the GTX 960M, right after the world appeared.
>
> **Safety net.** Every 16th frame redraws one band, so any wrong spot is gone within 240 frames. A thin band every frame cost the M1 Pro 6 %, because each extra pass loads and stores the whole picture.
>
> **Found on the way.** After `compositeMdi` the alpha test could stay at ALWAYS, so invisible sprite pixels wrote depth. `GlModern.restoreState` sets GREATER 0.
>
> **Fallback.** Any GL error returns the session to the full composite (forced on the M1 Pro and the 4090).

Run folders are in `~/pzopt-wt/handheld-mac/harness/runs`: `flip-hm-q-*` and `flip-hm-s-*` (15 W), `mac-hm-*`, `dell-hm-*`, and `hm-*` for the desktop.
