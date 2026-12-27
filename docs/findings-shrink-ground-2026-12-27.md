# Half-size chunk pictures while zoomed out (2026-12-27)

Job 8 of the 1,000 fps plan. Branch `shrink-ground` (on top of the finish pass, without the kept picture). RTX 4090, 5120x2160, uncapped, no `-Ddebug`.

**Result.** `chunkShrink` (off by default): east drive 840 -> 1,002 fps (3 runs a side), town drive 692 -> 741, spin 497 -> 510, zoom cycle 713 -> 716 (2 a side each); 2.7-3.7 GB less graphics memory.

| Route (runs a side) | | fps | p99 ms | p99.9 ms | worst ms | GPU % | game thread % | graphics memory MiB |
|---|---|---|---|---|---|---|---|---|
| East drive (3) | off | 840 | 3.3 | 5.6 | 16.6 | 92 | 65 | 8,522 |
| | on | 1,002 | 3.1 | 5.0 | 20.2 | 91 | 73 | 5,814 |
| Town, `drive-120-south` (2) | off | 692 | 6.0 | 10.1 | 42.5 | 91 | 81 | 9,972 |
| | on | 741 | 5.6 | 9.1 | 30.8 | 90 | 85 | 6,321 |
| Spin (2) | off | 497 | 6.0 | 12.1 | 27.1 | 93 | 84 | 8,756 |
| | on | 510 | 5.9 | 12.5 | 38.6 | 92 | 88 | 5,876 |
| Zoom cycle (2) | off | 713 | 5.6 | 14.0 | 29.6 | 92 | 78 | 8,675 |
| | on | 716 | 5.5 | 11.1 | 32.6 | 92 | 80 | 5,913 |

East drive, single runs: off 844 / 837 / 838, on 998 / 1,006 / 1,001; `sg-e-on3` (929) had 37 % CPU load from other work, was repeated and left out. The spin and zoom-cycle differences are small: read them as "no slower".
The worst frame on the spin was 38.6 ms in one of the two "on" runs, 26.0 in the other; not explained.

GPU time, one split run a side (off / on / `farLod`): composite 727 / 556 / 566 us; one bake, mean 98 / 74 / 71 us (the median bake is dearer: 45 -> 56 us). `farLod` in the same setting: 953 fps, so nothing more is to be had here.

**Why it can be nearly exact.** The composite reads chunk textures trilinearly over a box-filtered mip chain. From zoom 2 on it reads level 1 and up, so level 0 is only memory. Keeping levels 1 and 2 as a half-size texture
gives the same colours. `farLod` is grainy because it draws the tiles small with nearest sampling: one of four texels instead of their mean.

**How.** Bakes draw into one shared full-size target per texture size. One draw halves it: colour by a bilinear read at the corner of four texels (premultiplied, so no rims), depth one of the four. Trees that reach into a finished
picture are drawn into the small one with a linear sampler. Zooming in under 2 re-bakes the pictures on screen, nearest first, three in line at a time.

**Keys.** `chunkShrink`; `chunkShrinkDepth` half (default) or full (exact picture, no speed gained, 2.1 GB less); `chunkShrinkPerFrame` 4; `chunkShrinkGrowPerFrame` 3; `chunkShrinkPool` 24; dev `devChunkShrinkAlternate`, `devChunkShrinkBlit`.

**What did not work.**
- Shrinking finished pictures by copy after a delay: the full-size sets churned (2,325 textures made in one drive, up to 13.8 ms each) and p99.9 rose from 6.1 to 9.3 ms. The shared target brought that to about 430.
- Copies and framebuffer blits instead of a draw: a bake cost 132 us with blits against 74 drawn; composite 616 us copied, 572 blitted, 556 drawn (one run each). Texture compression in the driver is the likely reason; not checked.
- Eight pictures at once when zooming in: 9-11 ms frames, and hardly sooner sharp than three (295 against 318 ms).
- Nearest or farthest of the four depths: no better than a fixed one (pixels more than 8 steps off: 0.36 % fixed, 0.36 % nearest, 0.57 % farthest).
- Full-size depth: exact picture, no gain in speed (803 against 796 fps, one split run).

**Picture.** Same run, camera still, small and full pictures in turn; pixels more than 8 of 255 steps off: 0.36 % in town at zoom 2.5, 0.45 % at 2.0, 0.006 % at night (only 3.9 % of that screen shows anything: 0.11 % of the lit pixels), 0.38 % with zombies and a car, about 0.5 % added in a storm;
`farLod` 7.9 % in the same town (a separate run). Only edges differ (trees, wires, chain-link fences, walls). Motion: same residual as full size (0.546), over only 9 camera steps.

Coordinator's checks, share of the lit pixels more than 8 steps off: Rosewood road 8106,11620 at 8:00 0.43 % (87 % of the screen lit; most of it a dumpster and bodies behind a chain-link fence), Riverside road 6200,5283 at 13:00
0.43 % (33 % lit; tree crowns, road markings), Riverside 6480,5320 at 8:00 0.58 % (16 % lit). Side by side at 1:1 no difference to be seen. Two more places (Muldraugh 10620,9760, Louisville 12450,1280) were indoors and nearly black: they say nothing.
Tool: `~/pzopt-wt/big-bets/coordinator-only/lit.py`.

**Limits.** Off while a feature that reads chunk pictures by texel is on (ambient occlusion, sun shadows, per-pixel and voxel light, relief, reflections, mirrors, god rays, sway, ground features, real grass, sprite filtering, wet blood),
with `compositeCull` / `compositeMasked` / `compositeMesh` / `glNoSync` / `bakeMipLevels=1`, on macOS and without GL 4.5. Zooming in past 2 costs about 0.3 s of 4-5 ms frames.

**Not checked.** AMD, Intel, Windows, split screen, multiplayer, leaving a world and loading another, basements, blood landing on a small picture, characters behind fences or trees. Together with `keepPicture` (the two branches
conflict in six files, and go for the same GPU time).

**Rigs.** `devChunkShrinkAlternate=N` with `devCapture`, `harness/shrink/capcmp.py`. Runs: `sg-e-*`, `sg-s-*`, `sg-u-*`, `sg-z-*` (speed), `sg-g-*` (GPU split), `sg-q-*`, `sg-r-*` (picture), `sg-m-*` (motion), `sg-i-*` (zooming in).
Full test suite: 264 tests, 0 failed.
