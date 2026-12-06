# Far level of detail: Voxy and C2ME's no-tick view distance (mc-lod, 2026-12-05)

Agent `mc-lod` of the Minecraft-mod techniques pass (`docs/plan-minecraft-mod-techniques-2026-12-05.md`). Worktree
`~/pzopt-wt/mc-lod`, branch `mc-lod` from master 4a32f003, game 42.23.0-RC2 (a394c913e1). Last green build `mc-lod-b5`
(queue job 16644: bytecode audit 9621 unedited methods, 0 mismatches; `scripts/test.sh` exit 0).

Every number is from a queued run on the desktop (RTX 4090) under headless gamescope at 5120x2160, with `--install opt`
and `instrument=true`. Runs are uncapped (`uncappedFps=true vrr=off vsync=false`), with no MangoHud, no dashboard, an empty
user options file and the Enhancements off. Drive = 120 km/h east (`path=8010,11204.5/9210,11204.5`) at zoom 2.5. Nothing
is committed; every new key is off by default.

**Result.** `farLod` (half-size chunk textures past zoom 2.0) on the max-zoom drive:
- +14.8 % fps (581.8 → 667.7 fps, 3 runs a side);
- composite −200 us GPU a frame;
- −2.0 GB VRAM;
- p99.9 8.0–8.3 ms on vs 9.2–9.6 off, every on run below every off run.

Persistent impostors (`lodImpostors` + `lodBeyond`):
- paired cost +0.035 ± 0.023 ms; A/A −0.014 ± 0.022;
- fill 96 % of the unlit-chunk holes and 49 % of the chunks beyond the grid on a road seen before;
- a picture change, not a frame-time gain.

`compositeMdi` on farLod's mixed sizes: −101 us GPU, −82 us render thread a frame. The quarter step is rejected (0.6
texels a pixel). The hierarchy and an instanced impostor draw were not built: they are bounded by the impostor pass's own
~7 us GPU and ~16 us game thread.

## Verdicts
Bars: 0.2 ms game thread, 0.1 ms GPU, 50 MB, or a tail gain over 3 runs a side.

| # | Technique (key) | Measured | Noise floor | Verdict |
|---|---|---|---|---|
| 1 | Census (`devLodCensus`, `pzopt-lod.out`, `harness/lod.py`) | max-zoom drive: 321 textures, 6.25 texels/px, overdraw 4.1, composite 0.70 ms GPU, live 4.0 GB + 1.3 GB stock store; holes: beyond the grid 6.44 % of the view, unlit 1.24 %, unloaded 0.03 %, bake / upper < 0.01 % | per-zoom rows over 2 s steps | done; set the order below |
| 2 | farLod on 42.23 | +14.8 % fps, composite −200 us GPU, live −2.0 GB, p99.9 8.0–8.3 vs 9.2–9.6 ms, p99 equal | run spread: off 11 fps, on 24 fps (on1 was b3) | **passes** (GPU, VRAM, tail); default candidate |
| 2b | Quarter step (`farLodMaxShift=2 farLodZoomPct=125`) | 705.7 fps (+5.7 % over half), composite 423 us, −320 MiB more, 0.60 texels/px | one run | **rejected**: under 1 texel a pixel (rule: another step only where texels/px > 4) |
| 2c | farLod, still scene (zoom cycle) | equal to stock at every zoom (2.5: 597 vs 592 fps): nothing re-bakes | per-zoom step | as designed |
| 2d | `farLodConvert` (zoom cycle) | at 2.5: 626 vs 592–597 fps, composite 623 vs 711–719 us, live 1080 vs 2879–3119 MiB; at 2.0 / 1.75 the re-bakes cost 672 vs 709, 695 vs 736 fps; whole run 715.7 vs 723.9 / 727.8 | one run | mixed; keep off (a low-VRAM option) |
| 3 | Persistent impostors (`lodImpostors`) | paired wall +0.035 ± 0.023 ms, game thread +0.039 ± 0.029; GPU 6.8 us draw + 2.2 us capture; ~120 MiB VRAM at 256 px; fills 96 % of unlit and 98 % of unloaded hole chunks (warm) | A/A (`lodNoop`) −0.014 ± 0.022 / −0.006 ± 0.031 ms | **works, under every bar**; a visible change (maintainer) |
| 3b | Cold vs warm | cold: fills only what is behind (9.1 of 17 beyond chunks); 3,313 writes / 242 MiB per 30 s route. Warm: 1,088 reads (0 misses, 319 ms of IO thread); 565 writes / 54 MiB | — | the 1 GiB cap (`lodDiskMb`) holds ~13,000 chunk pairs |
| 4 | Beyond the grid (`lodBeyond`) | paired +0.007 ± 0.027 ms; screen corners black 45.0 → 29.4 %, whole frame 15.2 → 11.9 % (in-game capture); 49 % of beyond chunks filled | same A/A | **works, free**; stands in for C2ME's no-tick ring |
| 5 | Hierarchy (2x2 / 4x4 merged impostors) | not built. Bound: impostor pass 6.8 us GPU + ~16 us game thread; merging cuts quad area 25 % / 38 % and draws 4x / 16x | — | **below the bars by construction** (≤ 2 us GPU, ≤ 15 us game thread) |
| 6 | GPU-driven composite (`compositeMdi` + farLod) | composite GPU 447 vs 548 us: −101 us [−105, −98]; render thread −82 us [−85, −76]; frame −0.095 ms [−0.109, −0.080] | bootstrap 95 % CI, ~15k composites a half | **passes** (just). Instanced impostor draw: bound ≤ 6.8 us, not built |
| – | C2ME no-tick ring (loaded, not simulated) | not built: PZ's grid is both loaded and simulated, clamped at 19 chunks; the pixels beyond it (0.94 % / 6 % of the view, only at zoom ≥ 2.25) are drawn from disk by `lodBeyond` | — | covered by #4 |

## 1. Census
Every chunk level bakes into a 1024x1024 RGBA texture plus a DEPTH16 at 5K; mips are capped at level 3 (`bakeMipLevels`).
The composite is stock `FBORenderChunkManager.endFrame`.

`mc-lod-census-zoom` (b1, still scene, zoom cycle 0.25..2.5 every 2 s, farLod off):

| zoom | fps | textures | texels/px | overdraw | composite GPU us | live MiB | beyond holes % view |
|---|---|---|---|---|---|---|---|
| 0.25 | 726 | 21 | 0.06 | 5.85 | 548 | 3166 | 0 |
| 0.50 | 771 | 41 | 0.25 | 5.55 | 524 | 3166 | 0 |
| 1.00 | 774 | 107 | 1.00 | 5.39 | 519 | 3156 | 0 |
| 1.50 | 769 | 175 | 2.25 | 5.05 | 513 | 3129 | 0 |
| 2.00 | 709 | 268 | 4.00 | 4.77 | 545 | 3119 | 0 |
| 2.25 | 652 | 305 | 5.06 | 4.60 | 626 | 3119 | 0.94 |
| 2.50 | 592 | 335 | 6.25 | 4.35 | 719 | 3119 | 6.01 |

- The composite is flat (0.51–0.56 ms) up to zoom 2.0, then climbs with texels per pixel.
- zoomRetain keeps ~3.1 GB of live textures at every zoom, plus 0.6–3.5 GB idle in stock's store.

Holes on the drive (`mc-lod-census-drive`):

| kind | share of the view | chunks |
|---|---|---|
| beyond the grid | 6.44 % | 17, always |
| unlit (lighting never done) | 1.24 % | 3.3, mean life 136 ms |
| unloaded | 0.03 % | — |
| bake / upper | < 0.01 % | — |

So the impostors target "beyond" and "unlit".

## 2. farLod on 42.23
The November `far-lod` code, ported unchanged:
- new classes `pzopt.FarLod`, `FarLodPolicy`;
- hooks in FBORenderCell, TextureDraw, IsoPuddles;
- BakeMips cap keyed by texture.

| | on1 (b3) | on2 | on3 | off (census, b1) | off1 (b4) | off2 |
|---|---|---|---|---|---|---|
| fps | 651.8 | 675.4 | 676.0 | 576.8 | 588.0 | 580.7 |
| p99 ms | 3.8 | 3.8 | 3.7 | 3.7 | 3.7 | 3.7 |
| p99.9 ms | 8.3 | 8.0 | 8.2 | 9.6 | 9.2 | 9.3 |
| composite GPU us | 518 | 473 | 472 | 698 | 688 | 709 |
| live textures MiB | 1946 | 1932 | 1932 | 4004 | 3967 | 4013 |

Utilization: GPU 97 % in every run; game thread 64–74 % of a core.

**Why the gain is larger than November's +4.6 %.** Inferred from the composite times, with no shader A/B run: the
composite samples the mip-less DEPTH16 at 6.25 texels a pixel at zoom 2.5, against 1.56 at half size.

**Picture.** Not re-captured on 42.23. November's video showed it equal to stock and slightly crisper.

Quarter step and `farLodConvert`: see the table.

## 3–4. Persistent impostors (`pzopt.Lod`, `LodStore`, `LodMap`, `LodPolicy`)

**Capture.**
- After a top-level bake, its mip level 2 (256x256) is copied into an impostor: one `glCopyImageSubData`, at most 8 a
  frame (`lodCapturePerFrame`).
- One impostor per chunk and level pair (8 sets), LRU-capped at `lodMemMax` 512 (~128 MiB).

**Disk.**
- Store: per save, `~/Zomboid/pzopt/lod/<mode>_<save>/r_<rx>_<ry>.lod`. Each log covers 16x16 chunks; records are
  deflated and appended, with compaction.
- Cap: `lodDiskMb` 1024 over all saves. Other saves' logs go first, then this save's oldest.
- Writes: coalesced over `lodWriteDelayMs` 3000 ms; PBO + fence read-back, then a worker thread.
- Rewrite rule: only on a content change or a light change of more than a quarter. A session's first capture checks the
  light only.

**Drawing.**
- Each hole chunk gets premultiplied quads under the live composite. Hole chunks are unlit, unloaded, or (with
  `lodBeyond`) beyond the grid.
- Quads are scaled by current / captured ambient, clamped to [1/4, 4].
- Off in multiplayer; needs GL 4.5.

**Runs.**

| run | store | mode |
|---|---|---|
| `mc-lod-imp-cold2` | cold (`devLodCold`) | always on |
| `mc-lod-imp-warm` | warm | 230 ms alternation |
| `mc-lod-imp-aa` | warm | A/A, `lodNoop` |
| `mc-lod-imp-shots` | warm | 1000 ms ABBA alternation + in-game capture |

**Cost.**
- GPU: `lod` section 6.8 us a frame; `lod.capture` 2.2 us.
- Game thread: 16.5 us a frame (walk + draw) plus 0.4 us for captures.
- Paired results: see the table.
- Render-thread load: 58–65 % in the always-on cold runs vs 53–55 % without; not paired. The read-back path is the
  suspect; these frames are GPU-bound.

**Build history.**
- b3 wrote 7,059 records, and the 256 MiB cap deleted the start of the route.
  - Fixed in b4: coalescing and a 1 GiB cap.
- b4's warm run rewrote 3,002 pairs, because load-time object adds counted as content.
  - Fixed in b5: the first-capture rule.

**Coverage** (`mc-lod-imp-shots`, census binned by ABBA phase; on vs off):
- unlit: 96 % vs 0 %;
- unloaded: 98 % vs 0 %;
- beyond the grid: 49 % vs 0 %. That is every chunk seen on an earlier drive.

**Pixels** (`harness/lodshots.py`, 59 frames at 1024x432):
- whole frame black: 11.9 % on vs 15.2 % off;
- four corner regions black: 29.4 % vs 45.0 %.

**What the player sees.** The last-seen image of that place, relit, instead of black. Changes since then (a car moved, a
door opened) show until the chunk loads and bakes.

## 5–6. Hierarchy and GPU-driven composite
**Hierarchy.** Its only target here is the impostor pass, so it is bounded as in the table.

A merged live bake (2x2 chunks in one texture) would attack the composite's 4.1 overdraw. Two reasons not to build it:
- it re-bakes four chunks per change;
- mc-cull's per-cell cull already removes the empty texels that make up most of that overdraw.

**compositeMdi + farLod** (`mc-lod-far-mdi`, `devGlAlternate=230`, `glab.py`): 668.7 fps overall; deltas in the table.
That combination's picture was not captured.

## Pitfalls
- GtAb alternation is ABBA (on, off, off, on); binning by `period % 2` mixes the halves.
- `gtab.py`'s 150 ms switch margin leaves no frames at 230 ms; use `gtabsec.py`.
- An arriving chunk re-bakes 3–4 times with content flags; persisting every bake writes ~3x the data.

## Open
- farLod picture A/B on 42.23 (`devFarLodAlternate` + `devCapture`).
- MDI + farLod picture.
- Impostor render-thread load, paired.
- flip / Mac / AMD: not run.
